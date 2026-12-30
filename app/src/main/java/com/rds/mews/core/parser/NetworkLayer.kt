package com.rds.mews.core.parser

import com.rds.mews.core.SharedHttpClient
import com.rds.mews.core.TelegramRssClient
import com.rds.mews.core.gateway.GatewayAuthManager
import com.rds.mews.localcore.SourceType
import com.rds.mews.localcore.defineSourceType
import com.rds.mews.repositories.MewsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

@Serializable
data class GatewayFeedAddRequest(
    val feed_url: String
)

@Serializable
data class GatewayFeedSyncRequest(
    val feed_url: String,
    val published_after: Long,
    val limit: Int = 500,
    val auto_create: Boolean = true
)

@Serializable
data class MinifluxFeedCreationResponse(
    val feed_id: Long
)

@Serializable
data class MinifluxEntry(
    val id: Long,
    val feed_id: Long,
    val title: String,
    val url: String,
    val content: String,
    val author: String? = null,
    val published_at: String
)

@Serializable
data class MinifluxEntriesResponse(
    val total: Int,
    val entries: List<MinifluxEntry>
)

class MinifluxClient(
    private val httpClient: SharedHttpClient.JdkClient
) {
    val isConfigured: Boolean
        get() = MewsRepository.GATEWAY_ADDRESS.isNotBlank()

    private val gatewayBaseUrl: String
        get() = GatewayAuthManager.normalizeGatewayBaseUrl(MewsRepository.GATEWAY_ADDRESS)

    suspend fun createFeed(feedUrl: String): Long = withContext(Dispatchers.IO) {
        if (!isConfigured) throw RuntimeException("Gateway address is not configured")
        val url = "$gatewayBaseUrl/v1/feeds/add"

        val requestBody = SharedHttpClient.jsonParser.encodeToString(
            GatewayFeedAddRequest(feed_url = feedUrl.trim())
        )

        val headers = mapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json"
        )

        val response = httpClient.post(url, requestBody, headers)

        if (response.status !in 200..299 || response.error != null) {
            throw RuntimeException("Failed to create feed via gateway: HTTP ${response.status}. Body: ${response.body}")
        }

        val creationResponse = SharedHttpClient.jsonParser.decodeFromString<MinifluxFeedCreationResponse>(response.body)
        return@withContext creationResponse.feed_id
    }

    suspend fun syncEntries(
        feedUrl: String,
        afterTimeMs: Long,
        limit: Int = 500,
        autoCreate: Boolean = true
    ): List<MinifluxEntry> = withContext(Dispatchers.IO) {
        if (!isConfigured) throw RuntimeException("Gateway address is not configured")
        val afterSeconds = afterTimeMs / 1000
        val url = "$gatewayBaseUrl/v1/feeds/sync"

        val requestBody = SharedHttpClient.jsonParser.encodeToString(
            GatewayFeedSyncRequest(
                feed_url = feedUrl.trim(),
                published_after = afterSeconds,
                limit = limit,
                auto_create = autoCreate
            )
        )

        val headers = mapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json",
            "Cache-Control" to "no-cache, no-store, must-revalidate"
        )

        val response = httpClient.post(url, requestBody, headers)

        if (response.status !in 200..299 || response.error != null) {
            throw RuntimeException("Failed to sync entries via gateway: HTTP ${response.status}. Error: ${response.error?.message ?: response.body}")
        }

        val entriesResponse = SharedHttpClient.jsonParser.decodeFromString<MinifluxEntriesResponse>(response.body)
        return@withContext entriesResponse.entries
    }
}

object SourceResolver {
    data class ResolvedSource(
        val name: String,
        val websiteUrl: String,
        val feedUrl: String,
        val type: SourceType,
        val avatarUrl: String? = null
    )

    suspend fun resolveSourceDetails(strLink: String): ResolvedSource? {
        val httpClient = SharedHttpClient.createInstance()

        try {
            val rawLink = strLink.trim()
            var websiteUrl = rawLink
            var feedUrlToSave = rawLink
            var urlToPing = rawLink

            val sourceType = defineSourceType(rawLink)
            if (sourceType == SourceType.TELEGRAM) {
                val username = when {
                    rawLink.startsWith("@") -> rawLink.drop(1)
                    else -> rawLink.trimEnd('/').split("/").last().substringBefore("?")
                }
                websiteUrl = "https://t.me/s/$username"
                feedUrlToSave = websiteUrl
                urlToPing = buildTelegramRssUrl(username, limit = 1)

                if (urlToPing.isNotBlank()) {
                    val response = httpClient.get(urlToPing)
                    if (response.status in 200..299 && response.body.isNotBlank()) {
                        val doc = Jsoup.parse(response.body, urlToPing, Parser.xmlParser())
                        if (doc.selectFirst("rss, feed, channel") != null) {
                            val name = doc.select("title").firstOrNull()?.text()
                            if (name != null && name.lowercase() != "welcome to rsshub!") {
                                val finalName = if (name.lowercase().contains("telegram")) {
                                    if (name.contains("-")) name.substringBeforeLast("-").trim() else name.trim()
                                } else {
                                    name
                                }
                                val xmlAvatarUrl = doc.selectFirst("channel > image > url, logo, icon")?.text()?.takeIf { it.isNotBlank() }
                                val avatarUrl = xmlAvatarUrl ?: if (TelegramRssClient.isTelegramDirectlyReachable()) {
                                    findAvatarUrl(websiteUrl, httpClient, sourceType)
                                } else {
                                    null
                                }
                                return ResolvedSource(
                                    name = finalName,
                                    websiteUrl = websiteUrl,
                                    feedUrl = feedUrlToSave,
                                    type = sourceType,
                                    avatarUrl = avatarUrl
                                )
                            }
                        }
                    }
                }

                if (!TelegramRssClient.isTelegramDirectlyReachable()) {
                    return null
                }

                val tgResponse = httpClient.get(websiteUrl)
                if (tgResponse.status in 200..299 && tgResponse.body.isNotBlank()) {
                    val doc = Jsoup.parse(tgResponse.body, websiteUrl)
                    val titleEl = doc.selectFirst(".tgme_channel_info_header_title, .tgme_page_title, meta[property=\"og:title\"]")
                    val name = when {
                        titleEl?.tagName() == "meta" -> titleEl.attr("content")
                        else -> titleEl?.text().orEmpty()
                    }.trim().ifBlank { username }

                    val avatarUrl = doc.selectFirst("meta[property=\"og:image\"], .tgme_page_photo_image img, .tgme_header_avatar img")?.let { el ->
                        if (el.tagName() == "meta") el.attr("content") else el.absUrl("src").ifBlank { el.attr("src") }
                    }

                    return ResolvedSource(
                        name = name,
                        websiteUrl = websiteUrl,
                        feedUrl = feedUrlToSave,
                        type = sourceType,
                        avatarUrl = avatarUrl
                    )
                } else if (TelegramRssClient.isUnreachableError(tgResponse.error)) {
                    TelegramRssClient.markUnreachable()
                }
                return null
            } else {
                if (!websiteUrl.startsWith("http")) {
                    websiteUrl = "https://$websiteUrl"
                    feedUrlToSave = websiteUrl
                }

                val discoveredFeed = findRssLink(websiteUrl, httpClient)
                if (discoveredFeed != null) {
                    feedUrlToSave = discoveredFeed
                }
                urlToPing = feedUrlToSave

                val response = httpClient.get(urlToPing)

                if (response.status !in 200..299) {
                    return null
                }

                val xmlContent = response.body
                if (xmlContent.isBlank()) return null

                val doc = Jsoup.parse(xmlContent, urlToPing, Parser.xmlParser())

                if (doc.selectFirst("rss, feed, channel") == null) return null

                val name = doc.select("title").firstOrNull()?.text() ?: return null

                if (name.lowercase() == "welcome to rsshub!") return null

                val xmlAvatarUrl = doc.selectFirst("channel > image > url, logo, icon")?.text()?.takeIf { it.isNotBlank() }
                val avatarUrl = xmlAvatarUrl ?: findAvatarUrl(websiteUrl, httpClient, sourceType)

                return ResolvedSource(
                    name = name,
                    websiteUrl = websiteUrl,
                    feedUrl = feedUrlToSave,
                    type = sourceType,
                    avatarUrl = avatarUrl
                )
            }

        } catch (_: Exception) {
            return null
        } finally {
            httpClient.close()
        }
    }

    private suspend fun findRssLink(url: String, httpClient: SharedHttpClient.JdkClient): String? = withContext(Dispatchers.IO) {
        val response = httpClient.get(url)
        if (response.status !in 200..299 || response.body.isBlank()) {
            return@withContext null
        }

        try {
            val doc = Jsoup.parse(response.body, url)
            val linkElement = doc.selectFirst(
                "link[rel=alternate][type=application/rss+xml], " +
                        "link[rel=alternate][type=application/atom+xml]"
            )
            linkElement?.attr("abs:href")?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun findAvatarUrl(url: String, httpClient: SharedHttpClient.JdkClient, type: SourceType): String? = withContext(Dispatchers.IO) {
        try {
            val response = httpClient.get(url)
            if (response.status !in 200..299 || response.body.isBlank()) {
                if (type == SourceType.TELEGRAM && TelegramRssClient.isUnreachableError(response.error)) {
                    TelegramRssClient.markUnreachable()
                }
                return@withContext null
            }

            val doc = Jsoup.parse(response.body, url)

            if (type == SourceType.TELEGRAM) {
                val tgOg = doc.selectFirst("meta[property=\"og:image\"], meta[name=\"twitter:image\"]")?.attr("abs:content")
                if (!tgOg.isNullOrBlank()) return@withContext tgOg

                val imgElement = doc.selectFirst("img.tgme_page_photo_image")
                return@withContext imgElement?.attr("abs:src")?.takeIf { it.isNotBlank() }
            } else {
                val appleIcon = doc.select("link[rel*=\"apple-touch-icon\"]").lastOrNull()?.attr("abs:href")
                if (!appleIcon.isNullOrBlank()) return@withContext appleIcon

                val icon = doc.select("link[rel*=\"icon\"]").lastOrNull()?.attr("abs:href")
                if (!icon.isNullOrBlank()) return@withContext icon

                val uri = java.net.URI(url)
                val host = uri.host ?: return@withContext null
                val scheme = uri.scheme ?: "https"
                return@withContext "$scheme://$host/favicon.ico"
            }
        } catch (_: Exception) {
        }
        return@withContext null
    }

}
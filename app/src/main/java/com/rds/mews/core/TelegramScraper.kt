package com.rds.mews.core

import android.util.Log
import com.rds.mews.core.config.RemoteConfigManager
import com.rds.mews.core.parser.MinifluxClient
import com.rds.mews.core.parser.MinifluxEntry
import com.rds.mews.database.main.SourceEntity
import com.rds.mews.localcore.TooltipOptions
import com.rds.mews.repositories.MewsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.jsoup.Jsoup
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLException
import kotlin.time.Duration.Companion.milliseconds

class TelegramRssClient {

    companion object {
        private const val TAG = "TelegramRssClient"
        private const val PROBE_URL = "https://t.me/"
        private const val PROBE_TIMEOUT_SEC = 3L
        private const val REACHABILITY_CACHE_TTL_MS = 60_000L

        private val probeMutex = Mutex()

        private data class ReachabilityState(
            val reachable: Boolean? = null,
            val checkedAtMs: Long = 0L,
            val generation: Long = 0L
        )

        private val reachabilityState = AtomicReference(ReachabilityState())

        private val probeOkHttpClient by lazy {
            SharedHttpClient.sharedOkHttpClient.newBuilder()
                .connectTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
                .readTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
                .writeTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }

        internal fun isUnreachableError(error: Throwable?): Boolean {
            if (error == null) return false
            return when (error) {
                is ConnectException,
                is UnknownHostException,
                is NoRouteToHostException,
                is SSLException -> true
                is SocketTimeoutException -> {
                    val msg = error.message.orEmpty()
                    msg.contains("failed to connect", ignoreCase = true) ||
                        msg.contains("connect timed out", ignoreCase = true)
                }
                else -> false
            }
        }

        fun isTelegramUrl(url: String): Boolean {
            return try {
                val host = java.net.URI(url).host?.lowercase().orEmpty()
                host == "t.me" || host.endsWith(".t.me") || host == "telegram.me" || host.endsWith(".telegram.me")
            } catch (_: Exception) {
                url.contains("t.me/", ignoreCase = true) || url.contains("telegram.me/", ignoreCase = true)
            }
        }

        fun markUnreachable() {
            val prev = reachabilityState.getAndUpdate { current ->
                ReachabilityState(
                    reachable = false,
                    checkedAtMs = System.currentTimeMillis(),
                    generation = current.generation + 1
                )
            }
            if (prev.reachable != false) {
                Log.w(TAG, "t.me marked unreachable; skipping direct t.me requests and using server only")
            }
        }

        suspend fun isTelegramDirectlyReachable(forceRefresh: Boolean = false): Boolean {
            val now = System.currentTimeMillis()
            if (!forceRefresh) {
                val state = reachabilityState.get()
                if (state.reachable != null && now - state.checkedAtMs < REACHABILITY_CACHE_TTL_MS) {
                    return state.reachable
                }
            }

            return probeMutex.withLock {
                val lockedNow = System.currentTimeMillis()
                val initialState = reachabilityState.get()
                if (!forceRefresh) {
                    if (initialState.reachable != null && lockedNow - initialState.checkedAtMs < REACHABILITY_CACHE_TTL_MS) {
                        return@withLock initialState.reachable
                    }
                }
                val probeGeneration = initialState.generation

                val reachable = withContext(Dispatchers.IO) {
                    try {
                        val request = Request.Builder()
                            .url(PROBE_URL)
                            .head()
                            .build()
                        probeOkHttpClient.newCall(request).execute().use { response ->
                            response.code in 100..599
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Direct t.me probe failed: ${e.javaClass.simpleName} - ${e.message}; using server only")
                        false
                    }
                }

                val checkedAtMs = System.currentTimeMillis()
                val committed = reachabilityState.compareAndSet(
                    initialState,
                    ReachabilityState(
                        reachable = reachable,
                        checkedAtMs = checkedAtMs,
                        generation = probeGeneration + 1
                    )
                )
                val effectiveReachable = if (committed) {
                    reachable
                } else {
                    reachabilityState.get().reachable ?: reachable
                }
                Log.d(TAG, "Direct t.me reachability: $effectiveReachable (committed=$committed)")
                effectiveReachable
            }
        }
    }

    data class RssItem(
        val title: String,
        val link: String,
        val pubDate: String,
        val description: String
    )

    suspend fun fetchChannelMessages(
        channelUrl: String,
        lastSyncTimeMs: Long = 0L,
        maxPagesLimit: Int = 30
    ): List<RssItem> = withContext(Dispatchers.IO) {
        if (!isTelegramDirectlyReachable()) return@withContext emptyList()
        val cleanBaseUrl = when {
            channelUrl.contains("/s/") -> channelUrl.substringBefore("?")
            channelUrl.startsWith("http") -> {
                val parts = channelUrl.trimEnd('/').split("/")
                val username = parts.last().substringBefore("?")
                "https://t.me/s/$username"
            }
            channelUrl.startsWith("@") -> "https://t.me/s/${channelUrl.drop(1)}"
            else -> "https://t.me/s/${channelUrl.trim()}"
        }

        val messages = mutableListOf<RssItem>()
        val seenLinks = mutableSetOf<String>()
        var currentUrl = cleanBaseUrl
        var pageCount = 0

        while (pageCount < maxPagesLimit) {
            pageCount++
            val html = downloadHtml(currentUrl)
            if (html.isBlank()) break

            val doc = Jsoup.parse(html, currentUrl)
            val messageElements = doc.select(".tgme_widget_message")
            if (messageElements.isEmpty()) break

            var minPostIdOnPage: Long? = null
            var maxMsgTimeOnPage: Long? = null

            for (msgEl in messageElements) {
                val dataPost = msgEl.attr("data-post")
                val postIdNum = dataPost.split("/").lastOrNull()?.toLongOrNull()
                if (postIdNum != null) {
                    minPostIdOnPage = if (minPostIdOnPage == null) postIdNum else minOf(minPostIdOnPage, postIdNum)
                }

                val messageUrl = when {
                    dataPost.isNotBlank() -> "https://t.me/$dataPost"
                    else -> msgEl.selectFirst("a.tgme_widget_message_date")?.absUrl("href").orEmpty().ifBlank {
                        msgEl.selectFirst("a.tgme_widget_message_date")?.attr("href").orEmpty()
                    }
                }

                if (messageUrl.isBlank() || seenLinks.contains(messageUrl)) continue

                val timeEl = msgEl.selectFirst("time[datetime]")
                val datetime = timeEl?.attr("datetime").orEmpty()
                val msgTime = if (datetime.isNotBlank()) parseIsoDate(datetime) else 0L

                if (msgTime > 0L) {
                    maxMsgTimeOnPage = if (maxMsgTimeOnPage == null) msgTime else maxOf(maxMsgTimeOnPage, msgTime)
                }

                if (lastSyncTimeMs > 0L && msgTime > 0L && msgTime <= lastSyncTimeMs) {
                    continue
                }

                val textEl = msgEl.selectFirst(".tgme_widget_message_text")
                var text = textEl?.text()?.trim().orEmpty()
                if (text.isBlank()) {
                    val photoEl = msgEl.selectFirst(".tgme_widget_message_photo_wrap")
                    val videoEl = msgEl.selectFirst(".tgme_widget_message_video_wrap, .tgme_widget_message_roundvideo_wrap")
                    if (photoEl != null || videoEl != null) {
                        text = "[Медиасообщение]"
                    }
                }

                if (text.isNotEmpty()) {
                    val title = if (text.length > 50) text.substring(0, 47) + "..." else text
                    seenLinks.add(messageUrl)
                    messages.add(RssItem(title, messageUrl, datetime, text))
                }
            }

            if (minPostIdOnPage == null) break

            if (lastSyncTimeMs > 0L && maxMsgTimeOnPage != null && maxMsgTimeOnPage <= lastSyncTimeMs) {
                break
            }

            currentUrl = "$cleanBaseUrl?before=$minPostIdOnPage"
        }

        return@withContext messages
    }

    private fun parseIsoDate(isoStr: String): Long {
        return try {
            java.time.ZonedDateTime.parse(isoStr, java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli()
        } catch (_: Exception) {
            try {
                java.time.Instant.parse(isoStr).toEpochMilli()
            } catch (_: Exception) {
                0L
            }
        }
    }

    private suspend fun downloadHtml(url: String): String = withContext(Dispatchers.IO) {
        if (!isTelegramDirectlyReachable()) return@withContext ""
        val parserCfg = RemoteConfigManager.current.parser
        var attempt = 0
        val maxAttempts = parserCfg.tgMaxAttempts
        var backoffMs = parserCfg.tgBackoffMs
        val maxBackoffMs = parserCfg.tgMaxBackoffMs

        while (attempt < maxAttempts) {
            attempt++
            try {
                SharedHttpClient.createInstance().use { httpClient ->
                    val response = httpClient.get(url)
                    if (response.status in 200..299 && response.body.isNotBlank()) {
                        return@withContext response.body
                    } else {
                        if (isUnreachableError(response.error)) {
                            markUnreachable()
                            return@withContext ""
                        }
                        Log.w(TAG, "HTTP ${response.status} downloading $url (attempt $attempt/$maxAttempts)")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isUnreachableError(e)) {
                    markUnreachable()
                    return@withContext ""
                }
                Log.w(TAG, "Attempt $attempt/$maxAttempts failed downloading $url: ${e.javaClass.simpleName} (${e.message})")
            }

            if (attempt < maxAttempts) {
                delay(backoffMs.milliseconds)
                backoffMs = minOf(backoffMs * 2, maxBackoffMs)
            }
        }
        return@withContext ""
    }

    suspend fun buildRss(channelUrl: String, feedId: Long, lastSyncTimeMs: Long = 0L): List<MinifluxEntry> = withContext(Dispatchers.IO) {
        val items = fetchChannelMessages(channelUrl, lastSyncTimeMs)

        return@withContext items.map { item ->
            MinifluxEntry(
                id = UUID.nameUUIDFromBytes(item.link.toByteArray()).mostSignificantBits,
                feed_id = feedId,
                title = item.title,
                url = item.link,
                content = item.description,
                published_at = item.pubDate
            )
        }
    }

    suspend fun auditAndSyncFeed(
        source: SourceEntity,
        minifluxClient: MinifluxClient,
        sinceTimeMs: Long
    ): Boolean = withContext(Dispatchers.IO) {
        val remoteCfg = RemoteConfigManager.current
        if (!remoteCfg.flags.auditEnabled) return@withContext false
        if (!isTelegramDirectlyReachable()) return@withContext false
        val parserCfg = remoteCfg.parser

        val channelUrl = source.feedUrl.ifBlank { source.websiteUrl }
        val localItems = fetchChannelMessages(channelUrl, lastSyncTimeMs = 0L, maxPagesLimit = 1)
        if (localItems.isEmpty()) return@withContext false

        val localTimes = localItems.mapNotNull {
            val t = parseIsoDate(it.pubDate)
            if (t > 0L) t to it else null
        }.sortedByDescending { it.first }

        if (localTimes.isEmpty()) return@withContext false

        val lagThresholdMs = parserCfg.auditLagHours.toLong() * 3600_000L
        val windowItems = localTimes.take(parserCfg.auditWindowSize)
        val (latestLocalTime, _) = windowItems.first()
        val oldestLocalTime = windowItems.last().first
        val auditAfterMs = (minOf(oldestLocalTime, latestLocalTime - lagThresholdMs) - parserCfg.auditTimeBufferMs)
            .coerceAtLeast(0L)

        val auditEntries = minifluxClient.syncEntries(
            feedUrl = source.feedUrl,
            afterTimeMs = auditAfterMs,
            limit = parserCfg.syncLimit,
            autoCreate = false
        )

        val latestMinifluxTime = auditEntries.maxOfOrNull { entry ->
            parseIsoDate(entry.published_at)
        } ?: 0L

        if (latestLocalTime - latestMinifluxTime > lagThresholdMs) {
            val minifluxLinks = auditEntries.map { it.url }.toSet()
            val missingCount = windowItems.count { (_, item) -> !minifluxLinks.contains(item.link) }
            val missingRatio = missingCount.toFloat() / windowItems.size.toFloat()

            if (missingRatio >= parserCfg.auditMissingRatio) {
                MewsRepository.setTooltipState(TooltipOptions.ServerFeedLag(source.originalName))

                for ((pubTime, item) in windowItems) {
                    if (pubTime >= sinceTimeMs && !minifluxLinks.contains(item.link)) {
                        MewsRepository.addMessage(
                            sourceId = source.id,
                            messageTime = pubTime,
                            link = item.link,
                            messageText = item.description,
                            title = item.title
                        )
                    }
                }
                return@withContext true
            }
        }
        return@withContext false
    }

    data class ScrapedMedia(
        val url: String,
        val thumbnailUrl: String? = null
    )

    suspend fun scrapeEmbedMedia(postLink: String): List<String> =
        scrapeEmbedMediaWithThumbnails(postLink).map { it.url }

    suspend fun scrapeEmbedMediaWithThumbnails(postLink: String): List<ScrapedMedia> = withContext(Dispatchers.IO) {
        if (!isTelegramDirectlyReachable()) return@withContext emptyList()
        val embedUrl = if (postLink.contains("?")) {
            "$postLink&embed=1"
        } else {
            "$postLink?embed=1"
        }

        try {
            SharedHttpClient.createInstance().use { httpClient ->
                val response = httpClient.get(embedUrl)
                if (response.status !in 200..299) {
                    if (isUnreachableError(response.error)) markUnreachable()
                    return@withContext emptyList()
                }

                val document = Jsoup.parse(response.body, embedUrl)
                val elements = document.select(
                    ".tgme_widget_message_photo_wrap, .tgme_widget_message_video_wrap, .tgme_widget_message_roundvideo_wrap"
                )
                val regex = Regex("""url\(['"]?([^'")]+)['"]?\)""")

                val byUrl = LinkedHashMap<String, ScrapedMedia>()
                for (element in elements) {
                    val scraped = if (
                        element.hasClass("tgme_widget_message_video_wrap") ||
                        element.hasClass("tgme_widget_message_roundvideo_wrap")
                    ) {
                        val videoElement = element.selectFirst("video[src], video source[src]")
                        val videoSrc = videoElement?.absUrl("src")?.ifBlank { videoElement.attr("src") }.orEmpty()
                        val thumbStyle = element.selectFirst(
                            ".tgme_widget_message_video_thumb, .tgme_widget_message_roundvideo_thumb"
                        )?.attr("style").orEmpty()
                        val thumbUrl = regex.find(thumbStyle)?.groupValues?.get(1)
                            ?.let { if (it.startsWith("//")) "https:$it" else it }
                            ?.takeIf { it.isNotBlank() }

                        if (videoSrc.isNotBlank()) {
                            val normalizedVideo = if (videoSrc.startsWith("//")) "https:$videoSrc" else videoSrc
                            ScrapedMedia(url = normalizedVideo, thumbnailUrl = thumbUrl)
                        } else if (thumbUrl != null) {
                            ScrapedMedia(url = thumbUrl, thumbnailUrl = null)
                        } else {
                            null
                        }
                    } else {
                        val style = element.attr("style")
                        val rawUrl = regex.find(style)?.groupValues?.get(1)
                            ?.let { if (it.startsWith("//")) "https:$it" else it }
                            ?.takeIf { it.isNotBlank() }
                        rawUrl?.let { ScrapedMedia(url = it, thumbnailUrl = null) }
                    }

                    if (scraped != null && scraped.url.isNotBlank()) {
                        val existing = byUrl[scraped.url]
                        if (existing == null || (existing.thumbnailUrl == null && scraped.thumbnailUrl != null)) {
                            byUrl[scraped.url] = scraped
                        }
                    }
                }
                byUrl.values.toList()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isUnreachableError(e)) markUnreachable()
            emptyList()
        }
    }
}

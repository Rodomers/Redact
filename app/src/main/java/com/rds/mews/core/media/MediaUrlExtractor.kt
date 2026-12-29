package com.rds.mews.core.media

import com.rds.mews.localcore.MediaWithSource
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI
import java.util.Locale

object MediaUrlExtractor {

    private val MEDIA_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp",
        "mp4", "webm", "mkv", "mov", "m4v", "3gp", "m3u8", "ts"
    )

    fun resolveMediaUrl(baseUrl: String, rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank() || trimmed.startsWith("data:", ignoreCase = true) || trimmed.startsWith("javascript:", ignoreCase = true)) {
            return ""
        }
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return trimmed
        }
        if (trimmed.startsWith("//")) {
            return "https:$trimmed"
        }
        return try {
            if (baseUrl.isNotBlank()) {
                val baseUri = URI(baseUrl)
                val resolved = baseUri.resolve(trimmed).toString()
                if (resolved.startsWith("http://", ignoreCase = true) || resolved.startsWith("https://", ignoreCase = true)) {
                    resolved
                } else {
                    ""
                }
            } else {
                trimmed
            }
        } catch (_: Exception) {
            if (baseUrl.startsWith("http", ignoreCase = true)) {
                val host = Regex("""^(https?://[^/?#]+)""", RegexOption.IGNORE_CASE)
                    .find(baseUrl)?.value ?: baseUrl
                if (trimmed.startsWith("/")) "$host$trimmed" else "$host/$trimmed"
            } else {
                ""
            }
        }
    }

    private val VIDEO_EXTENSIONS = setOf("mp4", "webm", "mkv", "mov", "m4v", "3gp", "m3u8")

    fun isGifUrl(url: String): Boolean {
        if (url.isBlank()) return false
        val cleanUrl = url.substringBefore("?").substringBefore("#").lowercase(Locale.ROOT)
        return cleanUrl.substringAfterLast('.', "") == "gif"
    }

    private fun isVideoUrlLocal(url: String): Boolean {
        if (url.isBlank()) return false
        val cleanUrl = url.substringBefore("?").substringBefore("#").lowercase(Locale.ROOT)
        return cleanUrl.substringAfterLast('.', "") in VIDEO_EXTENSIONS
    }

    fun isMediaEnclosure(type: String, url: String): Boolean {
        if (url.isBlank()) return false
        val lowerType = type.lowercase(Locale.ROOT)
        if (lowerType.contains("svg")) return false
        if (lowerType.startsWith("image/") || lowerType.startsWith("video/")) {
            return true
        }
        val cleanUrl = url.substringBefore("?").substringBefore("#").lowercase(Locale.ROOT)
        val ext = cleanUrl.substringAfterLast('.', "")
        return ext in MEDIA_EXTENSIONS
    }

    private val HAS_RESIZE_SUFFIX_REGEX = Regex("""[_-]\d{2,4}x\d{2,4}\.""", RegexOption.IGNORE_CASE)
    private val DISCARD_QUERY_PARAMS = setOf(
        "w", "h", "width", "height", "resize", "fit", "crop", "quality", "q", "ssl", "size",
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "ref", "t", "token", "fbclid", "amp", "maxwidth", "maxheight", "max_w", "max_h",
        "scale", "format", "auto", "dpr", "s", "cx", "cy", "cw", "ch", "img", "url", "src",
        "width_auto", "compress", "lossy", "output", "v", "ver", "version", "random", "rnd", "cache"
    )

    private val RESIZE_DIMENSIONS_REGEX = Regex("""[_-]\d{2,4}[x_]\d{2,4}(\.[a-zA-Z0-9]+)$""", RegexOption.IGNORE_CASE)
    private val RESIZE_SINGLE_DIM_REGEX = Regex("""[_-]\d{3,5}(\.[a-zA-Z0-9]+)$""", RegexOption.IGNORE_CASE)
    private val VARIANT_TAGS_REGEX = Regex("""[_-](thumb|preview|large|medium|small|og|main|cropped|scaled|desktop|mobile|tablet|rect|pic|original)(\.[a-zA-Z0-9]+)$""", RegexOption.IGNORE_CASE)
    private val KOMMERSANT_VARIANT_REGEX = Regex("""_t\d+(_\d+)?(\.[a-zA-Z0-9]+)$""", RegexOption.IGNORE_CASE)
    private val RIA_NOVOSTI_PATH_REGEX = Regex("""(/images/\w+/\w+/\w+/\d+)(_[^.]+)?(\.[a-zA-Z0-9]+)$""", RegexOption.IGNORE_CASE)
    private val TASS_THUMBS_REGEX = Regex("""/(width/\d+|thumbs/v2/\d+x\d+)/""", RegexOption.IGNORE_CASE)
    private val SUBDOMAIN_CDN_REGEX = Regex("""^(https?://)(cdnn?\d*|s\d*|icdn\d*|phototass\d*)\.""", RegexOption.IGNORE_CASE)

    fun getCanonicalKey(url: String): String {
        if (url.isBlank()) return ""
        var cleanUrl = url.trim().replace(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
            .substringBefore("#")

        if (cleanUrl.contains("cdnvideo.ru") || cleanUrl.contains("phototass")) {
            cleanUrl = cleanUrl.replace(Regex("""https://[^/]*cdnvideo\.ru"""), "https://tass.ru")
                .replace(Regex("""https://[^/]*phototass\.ru"""), "https://tass.ru")
        }

        cleanUrl = SUBDOMAIN_CDN_REGEX.replace(cleanUrl, "$1")
        cleanUrl = TASS_THUMBS_REGEX.replace(cleanUrl, "/")

        val pathPart = cleanUrl.substringBefore("?")
        val queryPart = if (cleanUrl.contains("?")) cleanUrl.substringAfter("?") else ""

        var normalizedPath = pathPart
        normalizedPath = RIA_NOVOSTI_PATH_REGEX.replace(normalizedPath, "$1$3")
        normalizedPath = KOMMERSANT_VARIANT_REGEX.replace(normalizedPath, "$2")
        normalizedPath = RESIZE_DIMENSIONS_REGEX.replace(normalizedPath, "$1")
        normalizedPath = VARIANT_TAGS_REGEX.replace(normalizedPath, "$2")
        normalizedPath = RESIZE_SINGLE_DIM_REGEX.replace(normalizedPath, "$1")
        normalizedPath = Regex("""[/-_-](pic|original|rect|thumb|preview|large|medium|small|og|main|cropped|scaled)(\.[a-zA-Z0-9]+)$""", RegexOption.IGNORE_CASE).replace(normalizedPath, "$2")

        val filteredQueryParams = if (queryPart.isNotBlank()) {
            queryPart.split("&")
                .filterNot { param ->
                    val key = param.substringBefore("=").lowercase(Locale.ROOT)
                    key in DISCARD_QUERY_PARAMS
                }
                .sorted()
                .joinToString("&")
        } else ""

        return if (filteredQueryParams.isNotBlank()) {
            "$normalizedPath?$filteredQueryParams"
        } else {
            normalizedPath
        }
    }

    fun deduplicateUrls(urls: List<String>): List<String> {
        if (urls.isEmpty()) return emptyList()
        val groups = LinkedHashMap<String, MutableList<String>>()

        for (url in urls) {
            val key = getCanonicalKey(url)
            if (key.isNotBlank()) {
                groups.getOrPut(key) { mutableListOf() }.add(url)
            }
        }

        val result = mutableListOf<String>()
        for ((_, candidateUrls) in groups) {
            val bestUrl = candidateUrls.maxByOrNull { url ->
                var score = 0
                if (url.startsWith("https://", ignoreCase = true)) score += 100
                if (!url.contains(HAS_RESIZE_SUFFIX_REGEX)) score += 200
                if (!url.contains("?")) score += 10
                score
            } ?: candidateUrls.first()
            result.add(bestUrl)
        }

        return result
    }

    fun deduplicateMediaWithSource(items: List<MediaWithSource>): List<MediaWithSource> {
        if (items.isEmpty()) return emptyList()
        val groups = LinkedHashMap<String, MutableList<MediaWithSource>>()

        for (item in items) {
            val baseUrl = item.message?.link.orEmpty()
            val resolvedUrl = resolveMediaUrl(baseUrl, item.mediaLink)
            if (resolvedUrl.isBlank()) continue
            val resolvedThumb = item.thumbnailUrl
                ?.let { resolveMediaUrl(baseUrl, it) }
                ?.takeIf { it.isNotBlank() }
            val key = getCanonicalKey(resolvedUrl)
            if (key.isNotBlank()) {
                groups.getOrPut(key) { mutableListOf() }.add(
                    item.copy(mediaLink = resolvedUrl, thumbnailUrl = resolvedThumb)
                )
            }
        }

        val result = mutableListOf<MediaWithSource>()
        for ((_, candidateItems) in groups) {
            val bestItem = candidateItems.maxByOrNull { item ->
                val url = item.mediaLink
                var score = 0
                if (isVideoUrlLocal(url)) score += 1000
                else if (isGifUrl(url)) score += 500
                if (!item.thumbnailUrl.isNullOrBlank()) score += 50
                if (url.startsWith("https://", ignoreCase = true)) score += 100
                if (!url.contains(HAS_RESIZE_SUFFIX_REGEX)) score += 200
                if (!url.contains("?")) score += 10
                score
            } ?: candidateItems.first()
            val mergedThumb = bestItem.thumbnailUrl
                ?: candidateItems.firstNotNullOfOrNull { it.thumbnailUrl }
            result.add(
                if (mergedThumb != bestItem.thumbnailUrl) bestItem.copy(thumbnailUrl = mergedThumb) else bestItem
            )
        }

        return result
    }

    fun extractMediaThumbnailsFromHtml(htmlContent: String, baseUrl: String): Map<String, String> {
        if (htmlContent.isBlank()) return emptyMap()
        val doc = Jsoup.parse(htmlContent, baseUrl)
        val result = LinkedHashMap<String, String>()

        for (videoEl in doc.select("video")) {
            val posterRaw = videoEl.attr("poster")
            val poster = resolveMediaUrl(baseUrl, posterRaw)
            if (poster.isBlank() || !isFilterableMedia(poster)) continue

            val directSrc = resolveMediaUrl(baseUrl, extractCandidateUrl(videoEl))
            if (directSrc.isNotBlank() && isFilterableMedia(directSrc)) {
                val key = getCanonicalKey(directSrc)
                if (key.isNotBlank()) result[key] = poster
            }

            for (sourceEl in videoEl.select("source")) {
                val sourceSrc = resolveMediaUrl(baseUrl, extractCandidateUrl(sourceEl))
                if (sourceSrc.isNotBlank() && isFilterableMedia(sourceSrc)) {
                    val key = getCanonicalKey(sourceSrc)
                    if (key.isNotBlank()) result[key] = poster
                }
            }
        }

        val ogImage = doc.select(
            "meta[property=\"og:image\"], meta[property=\"og:image:url\"], meta[property=\"og:image:secure_url\"], " +
                "meta[name=\"twitter:image\"], meta[name=\"twitter:image:src\"]"
        ).firstNotNullOfOrNull { meta ->
            val content = meta.attr("content").ifBlank { meta.attr("value") }
            resolveMediaUrl(baseUrl, content).takeIf { it.isNotBlank() && isFilterableMedia(it) }
        }

        if (ogImage != null) {
            val ogVideos = doc.select(
                "meta[property=\"og:video\"], meta[property=\"og:video:url\"], meta[property=\"og:video:secure_url\"], " +
                    "meta[name=\"twitter:player:stream\"]"
            )
            for (meta in ogVideos) {
                val content = meta.attr("content").ifBlank { meta.attr("value") }
                val videoUrl = resolveMediaUrl(baseUrl, content)
                if (videoUrl.isNotBlank() && isFilterableMedia(videoUrl)) {
                    val key = getCanonicalKey(videoUrl)
                    if (key.isNotBlank() && !result.containsKey(key)) {
                        result[key] = ogImage
                    }
                }
            }
        }

        return result
    }

    fun extractMediaFromHtml(htmlContent: String, baseUrl: String): List<String> {
        if (htmlContent.isBlank()) return emptyList()
        val doc = Jsoup.parse(htmlContent, baseUrl)
        val rawList = mutableListOf<String>()

        val metaTags = doc.select(
            "meta[property=\"og:image\"], meta[property=\"og:image:url\"], meta[property=\"og:image:secure_url\"], " +
            "meta[property=\"og:video\"], meta[property=\"og:video:url\"], meta[property=\"og:video:secure_url\"], " +
            "meta[name=\"twitter:image\"], meta[name=\"twitter:image:src\"], meta[name=\"twitter:player:stream\"]"
        )
        for (meta in metaTags) {
            val content = meta.attr("content").ifBlank { meta.attr("value") }
            val resolved = resolveMediaUrl(baseUrl, content)
            if (resolved.isNotBlank() && isFilterableMedia(resolved)) {
                rawList.add(resolved)
            }
        }

        val elements = doc.select("img, video, source")
        for (el in elements) {
            val candidate = extractCandidateUrl(el)
            val resolved = resolveMediaUrl(baseUrl, candidate)
            if (resolved.isNotBlank() && isFilterableMedia(resolved)) {
                rawList.add(resolved)
            }
        }

        return deduplicateUrls(rawList)
    }

    private fun extractCandidateUrl(el: Element): String {
        val dataSrc = el.attr("data-src")
            .ifBlank { el.attr("data-original") }
            .ifBlank { el.attr("data-lazy-src") }
            .ifBlank { el.attr("data-actualsrc") }
        if (dataSrc.isNotBlank()) return dataSrc

        val src = el.attr("src")
        if (src.isNotBlank() && !src.startsWith("data:", ignoreCase = true)) return src

        val srcset = el.attr("srcset").ifBlank { el.attr("data-srcset") }
        if (srcset.isNotBlank()) {
            val bestCandidate = srcset.split(",")
                .mapNotNull { entry ->
                    val parts = entry.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                    val candidateUrl = parts.firstOrNull()?.takeIf {
                        it.isNotBlank() && !it.startsWith("data:", ignoreCase = true)
                    } ?: return@mapNotNull null
                    val descriptor = parts.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty()
                    val weight = when {
                        descriptor.endsWith("w") -> descriptor.removeSuffix("w").toFloatOrNull() ?: 0f
                        descriptor.endsWith("x") -> (descriptor.removeSuffix("x").toFloatOrNull() ?: 0f) * 1000f
                        else -> 0f
                    }
                    candidateUrl to weight
                }
                .maxByOrNull { it.second }
                ?.first
            if (!bestCandidate.isNullOrBlank()) {
                return bestCandidate
            }
        }

        return if (src.isNotBlank() && !src.startsWith("data:", ignoreCase = true)) src else ""
    }

    private fun isFilterableMedia(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        if (lower.endsWith(".svg") || lower.contains(".svg?") || lower.contains(".svg#")) return false
        if (lower.contains("1x1") || lower.contains("pixel.gif") || lower.contains("spacer.gif") || lower.contains("blank.gif")) return false

        val lowerClean = lower.substringBefore("?").substringBefore("#")
        val fileName = lowerClean.substringAfterLast("/")
        if (fileName.contains("logo") || fileName.contains("favicon") || fileName.contains("avatar") ||
            fileName.contains("badge") || fileName.contains("icon_") || fileName.startsWith("icon") ||
            fileName.contains("share") || fileName.contains("widget") || fileName.contains("spinner") ||
            fileName.contains("loader") || fileName.contains("ad_") || fileName.contains("banner")
        ) {
            return false
        }
        return true
    }
}

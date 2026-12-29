package com.rds.mews.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.rds.mews.localcore.MediaWithSource
import com.rds.mews.ui.custom_elements.image_viewer.VideoCacheManager
import com.rds.mews.ui.custom_elements.image_viewer.VideoThumbnailFetcher
import com.rds.mews.ui.custom_elements.image_viewer.isVideoUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

object MediaDeduplicator {

    private const val DHASH_THRESHOLD = 6
    private const val DURATION_TOLERANCE_MS = 1000L
    private const val PREVIEW_TIMEOUT_MS = 3000L
    private const val VIDEO_FRAME_TIMEOUT_MS = 8000L
    private val videoExtractionSemaphore = Semaphore(2)

    private data class ProcessedMedia(
        val item: MediaWithSource,
        val canonicalKey: String,
        val isVideo: Boolean,
        val isGif: Boolean,
        val explicitPreviewUrl: String?,
        val hash: Long?,
        val centerHash: Long?,
        val width: Int,
        val height: Int,
        val durationMs: Long?,
        val fromExtractedFrame: Boolean = false,
        val hadBlacklistedPreview: Boolean = false
    )

    suspend fun filterAndDeduplicateMedia(
        context: Context,
        items: List<MediaWithSource>,
        sourceOccurrenceInHighlighted: Map<Long, Int> = emptyMap(),
        fetchSampledHistoricalMedia: (suspend (sourceId: Long) -> List<List<String>>)? = null,
        onProgress: ((List<MediaWithSource>) -> Unit)? = null
    ): List<MediaWithSource> = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext emptyList()
        val appContext = context.applicationContext
        DHashBlacklistManager.init(appContext)

        val preliminaryList = MediaUrlExtractor.deduplicateMediaWithSource(items)
            .filter { it.mediaLink.isNotBlank() && !it.mediaLink.lowercase().contains(".svg") }
        if (preliminaryList.isEmpty()) return@withContext emptyList()

        val stage1Items = preliminaryList.map { item ->
            async {
                val url = item.mediaLink
                val isVideo = isVideoUrl(url)
                val isGif = MediaUrlExtractor.isGifUrl(url)
                val canonicalKey = MediaUrlExtractor.getCanonicalKey(url)
                val explicitPreviewUrl = when {
                    isVideo -> item.thumbnailUrl
                        ?.takeIf { it.isNotBlank() && !it.lowercase().contains(".svg") }
                    else -> url
                }
                val cachedDurationMs = if (isVideo) VideoCacheManager.getMediaDuration(url) else null

                if (explicitPreviewUrl != null) {
                    val bitmap = loadBitmapForHash(appContext, explicitPreviewUrl)
                    if (bitmap != null) {
                        val w = bitmap.width
                        val h = bitmap.height
                        val hash = PerceptualHashUtils.calculateDHash(bitmap)
                        val centerHash = PerceptualHashUtils.calculateCenterDHash(bitmap)

                        var blacklisted = DHashBlacklistManager.isBlacklisted(hash, threshold = DHASH_THRESHOLD) ||
                            (centerHash != null && DHashBlacklistManager.isBlacklisted(centerHash, threshold = DHASH_THRESHOLD))

                        if (!blacklisted && !isVideo) {
                            val sourceId = item.message?.source?.id ?: 0L
                            if (sourceId > 0L && fetchSampledHistoricalMedia != null) {
                                val occurrence = sourceOccurrenceInHighlighted[sourceId] ?: 0
                                if (occurrence < 3) {
                                    checkAndBlacklistIfRecurring(appContext, sourceId, hash, w, h, fetchSampledHistoricalMedia)
                                    blacklisted = DHashBlacklistManager.isBlacklisted(hash, threshold = DHASH_THRESHOLD)
                                }
                            }
                        }

                        if (blacklisted) {
                            if (isVideo) {
                                return@async ProcessedMedia(
                                    item = item,
                                    canonicalKey = canonicalKey,
                                    isVideo = true,
                                    isGif = false,
                                    explicitPreviewUrl = explicitPreviewUrl,
                                    hash = null,
                                    centerHash = null,
                                    width = 0,
                                    height = 0,
                                    durationMs = cachedDurationMs,
                                    hadBlacklistedPreview = true
                                )
                            } else {
                                return@async null
                            }
                        }

                        ProcessedMedia(
                            item = item,
                            canonicalKey = canonicalKey,
                            isVideo = isVideo,
                            isGif = isGif,
                            explicitPreviewUrl = explicitPreviewUrl,
                            hash = hash,
                            centerHash = centerHash,
                            width = w,
                            height = h,
                            durationMs = cachedDurationMs
                        )
                    } else {
                        ProcessedMedia(
                            item = item,
                            canonicalKey = canonicalKey,
                            isVideo = isVideo,
                            isGif = isGif,
                            explicitPreviewUrl = explicitPreviewUrl,
                            hash = null,
                            centerHash = null,
                            width = 0,
                            height = 0,
                            durationMs = cachedDurationMs
                        )
                    }
                } else {
                    ProcessedMedia(
                        item = item,
                        canonicalKey = canonicalKey,
                        isVideo = isVideo,
                        isGif = isGif,
                        explicitPreviewUrl = null,
                        hash = null,
                        centerHash = null,
                        width = 0,
                        height = 0,
                        durationMs = cachedDurationMs
                    )
                }
            }
        }.awaitAll().filterNotNull()

        val stage1Result = mergeDuplicates(stage1Items)
        var lastEmittedUrls = items.map { it.mediaLink }
        val stage1Urls = stage1Result.map { it.item.mediaLink }
        if (onProgress != null && coroutineContext.isActive && stage1Urls != lastEmittedUrls) {
            onProgress(stage1Result.map { it.item })
            lastEmittedUrls = stage1Urls
        }

        val totalRemainingCount = stage1Result.size
        val remainingVideoCount = stage1Result.count { it.isVideo }
        if (totalRemainingCount <= 1 || remainingVideoCount == 0) {
            return@withContext stage1Result.map { it.item }
        }

        val indicesNeedingFrame = stage1Result.mapIndexedNotNull { index, media ->
            if (!media.isVideo) return@mapIndexedNotNull null
            val missingHash = media.hash == null || media.hadBlacklistedPreview
            val couldMatchAnotherVideo = remainingVideoCount >= 2 &&
                !isDefinitelyDistinctByDuration(media, stage1Result)
            if (missingHash || couldMatchAnotherVideo) index else null
        }

        if (indicesNeedingFrame.isEmpty()) {
            return@withContext stage1Result.map { it.item }
        }

        val stateMutex = Mutex()
        val updatesByIndex = mutableMapOf<Int, ProcessedMedia>()
        indicesNeedingFrame.map { index ->
            val current = stage1Result[index]
            async {
                videoExtractionSemaphore.withPermit {
                    val updated = try {
                        enrichVideoWithFrameAndDuration(appContext, current)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        current
                    }
                    val liveSnapshot = stateMutex.withLock {
                        updatesByIndex[index] = updated
                        val merged = mergeDuplicates(
                            stage1Result.mapIndexed { i, media -> updatesByIndex[i] ?: media }
                        )
                        val mergedUrls = merged.map { it.item.mediaLink }
                        if (onProgress != null && mergedUrls != lastEmittedUrls) {
                            lastEmittedUrls = mergedUrls
                            merged.map { it.item }
                        } else {
                            null
                        }
                    }
                    if (liveSnapshot != null && onProgress != null && coroutineContext.isActive) {
                        onProgress(liveSnapshot)
                    }
                }
            }
        }.awaitAll()

        val stage2Input = stage1Result.mapIndexed { index, media ->
            updatesByIndex[index] ?: media
        }

        val stage2WithDurations = resolveMissingDurationsForSimilarVideos(appContext, stage2Input)

        val finalResult = mergeDuplicates(stage2WithDurations)
        val finalItems = finalResult.map { it.item }
        val finalUrls = finalItems.map { it.mediaLink }
        if (onProgress != null && coroutineContext.isActive && finalUrls != lastEmittedUrls) {
            onProgress(finalItems)
        }
        finalItems
    }

    private fun isDefinitelyDistinctByDuration(
        target: ProcessedMedia,
        candidates: List<ProcessedMedia>
    ): Boolean {
        val targetDuration = target.durationMs ?: return false
        return candidates.none { other ->
            other !== target &&
                other.isVideo &&
                (other.durationMs == null || abs(targetDuration - other.durationMs) <= DURATION_TOLERANCE_MS)
        }
    }

    private suspend fun enrichVideoWithFrameAndDuration(
        context: Context,
        media: ProcessedMedia
    ): ProcessedMedia {
        val frameData = withTimeoutOrNull(VIDEO_FRAME_TIMEOUT_MS.milliseconds) {
            VideoThumbnailFetcher.fetchFrameAndDuration(context, media.item.mediaLink)
        } ?: return media

        val bitmap = frameData.bitmap
        val w = bitmap.width
        val h = bitmap.height
        val frameHash = PerceptualHashUtils.calculateDHash(bitmap)
        val frameCenterHash = PerceptualHashUtils.calculateCenterDHash(bitmap)

        return media.copy(
            hash = frameHash,
            centerHash = frameCenterHash,
            width = if (w > 0) w else media.width,
            height = if (h > 0) h else media.height,
            durationMs = frameData.durationMs ?: media.durationMs,
            fromExtractedFrame = true,
            hadBlacklistedPreview = false
        )
    }

    private suspend fun resolveMissingDurationsForSimilarVideos(
        context: Context,
        items: List<ProcessedMedia>
    ): List<ProcessedMedia> {
        val indicesNeedingDuration = mutableSetOf<Int>()
        for (i in items.indices) {
            val a = items[i]
            if (!a.isVideo || a.hash == null) continue
            for (j in (i + 1) until items.size) {
                val b = items[j]
                if (!b.isVideo || b.hash == null) continue
                val visualMatch = PerceptualHashUtils.isVisuallySimilar(
                    a.hash, a.centerHash,
                    b.hash, b.centerHash,
                    threshold = DHASH_THRESHOLD
                )
                if (visualMatch) {
                    if (a.durationMs == null) indicesNeedingDuration.add(i)
                    if (b.durationMs == null) indicesNeedingDuration.add(j)
                }
            }
        }
        if (indicesNeedingDuration.isEmpty()) return items

        val fetchedDurations = indicesNeedingDuration.map { index ->
            val media = items[index]
            val durationMs = withTimeoutOrNull(VIDEO_FRAME_TIMEOUT_MS.milliseconds) {
                VideoThumbnailFetcher.fetchVideoDurationMs(context, media.item.mediaLink)
            }
            index to durationMs
        }.toMap()

        return items.mapIndexed { index, media ->
            val duration = fetchedDurations[index]
            if (duration != null) media.copy(durationMs = duration) else media
        }
    }

    private fun mergeDuplicates(items: List<ProcessedMedia>): List<ProcessedMedia> {
        val result = mutableListOf<ProcessedMedia>()
        for (current in items) {
            val existingIndex = result.indexOfFirst { existing ->
                areDuplicates(existing, current)
            }
            if (existingIndex >= 0) {
                val existing = result[existingIndex]
                result[existingIndex] = mergeWinnerAndLoser(existing, current)
            } else {
                result.add(current)
            }
        }
        return result
    }

    private fun areDuplicates(a: ProcessedMedia, b: ProcessedMedia): Boolean {
        val urlMatch = a.canonicalKey.isNotBlank() && a.canonicalKey == b.canonicalKey
        if (urlMatch) return true

        val visualMatch = PerceptualHashUtils.isVisuallySimilar(
            a.hash, a.centerHash,
            b.hash, b.centerHash,
            threshold = DHASH_THRESHOLD
        )
        if (!visualMatch) return false

        if (a.isVideo && b.isVideo) {
            val d1 = a.durationMs ?: return false
            val d2 = b.durationMs ?: return false
            return abs(d1 - d2) <= DURATION_TOLERANCE_MS
        }

        return true
    }

    private fun mergeWinnerAndLoser(a: ProcessedMedia, b: ProcessedMedia): ProcessedMedia {
        val winner = selectBestMedia(a, b)
        val loser = if (winner === a) b else a

        val mergedThumb = winner.item.thumbnailUrl ?: loser.item.thumbnailUrl
        val mergedItem = if (mergedThumb != winner.item.thumbnailUrl) {
            winner.item.copy(thumbnailUrl = mergedThumb)
        } else {
            winner.item
        }
        val mergedDuration = winner.durationMs ?: loser.durationMs
        return if (mergedItem !== winner.item || mergedDuration != winner.durationMs) {
            winner.copy(item = mergedItem, durationMs = mergedDuration)
        } else {
            winner
        }
    }

    private fun selectBestMedia(a: ProcessedMedia, b: ProcessedMedia): ProcessedMedia {
        val rankA = mediaTypeRank(a)
        val rankB = mediaTypeRank(b)
        if (rankA != rankB) {
            return if (rankA > rankB) a else b
        }

        val hasHashA = a.hash != null
        val hasHashB = b.hash != null
        if (hasHashA != hasHashB) {
            return if (hasHashA) a else b
        }

        val areaA = a.width.toLong() * a.height.toLong()
        val areaB = b.width.toLong() * b.height.toLong()
        if (areaA != areaB) {
            return if (areaA > areaB) a else b
        }

        val textLenA = a.item.message?.cleanText?.length ?: 0
        val textLenB = b.item.message?.cleanText?.length ?: 0
        return if (textLenA >= textLenB) a else b
    }

    private fun mediaTypeRank(media: ProcessedMedia): Int = when {
        media.isVideo -> 2
        media.isGif -> 1
        else -> 0
    }

    private suspend fun loadBitmapForHash(context: Context, url: String): Bitmap? = withTimeoutOrNull(
        PREVIEW_TIMEOUT_MS.milliseconds
    ) {
        try {
            val request = ImageRequest.Builder(context)
                .data(url)
                .addHeader(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                )
                .addHeader("Accept", "image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")
                .allowHardware(false)
                .build()
            val result = (context.imageLoader.execute(request) as? SuccessResult)?.drawable
            val bitmap = (result as? BitmapDrawable)?.bitmap
            if (bitmap != null && !bitmap.isRecycled) bitmap else null
        } catch (_: Exception) {
            null
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    private suspend fun checkAndBlacklistIfRecurring(
        context: Context,
        sourceId: Long,
        targetHash: Long,
        width: Int,
        height: Int,
        fetchSampledHistoricalMedia: suspend (Long) -> List<List<String>>
    ) {
        try {
            val sampledMessagesMedia = fetchSampledHistoricalMedia(sourceId)
            if (sampledMessagesMedia.isEmpty()) return

            var matchCount = 0
            var exactResolutionMatchCount = 0
            val totalSampled = sampledMessagesMedia.size

            for (urls in sampledMessagesMedia) {
                var foundInMessage = false
                for (url in urls) {
                    if (!url.startsWith("file://") && context.imageLoader.diskCache?.openSnapshot(url) == null) {
                        continue
                    }
                    val bmp = loadBitmapForHash(context, url) ?: continue
                    val h = PerceptualHashUtils.calculateDHash(bmp)
                    val isSimilar = PerceptualHashUtils.isVisuallySimilar(targetHash, h, threshold = DHASH_THRESHOLD)
                    val sameSize = bmp.width == width && bmp.height == height
                    if (isSimilar) {
                        foundInMessage = true
                        if (sameSize) {
                            exactResolutionMatchCount++
                        }
                        break
                    }
                }
                if (foundInMessage) {
                    matchCount++
                }
            }

            val ratio = matchCount.toFloat() / totalSampled.toFloat()
            val isSquare = PerceptualHashUtils.isSquareOrNearSquare(width, height)
            val isFixedResolution = exactResolutionMatchCount >= 2 && matchCount >= 2

            if (ratio > 0.15f && (isSquare || isFixedResolution)) {
                DHashBlacklistManager.addToBlacklist(context, targetHash)
            }
        } catch (_: Exception) {
        }
    }
}

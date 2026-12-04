package com.rds.mews.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.rds.mews.localcore.MediaWithSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

object MediaDeduplicator {

    private data class ProcessedMedia(
        val item: MediaWithSource,
        val hash: Long?,
        val centerHash: Long?,
        val width: Int,
        val height: Int,
    )

    suspend fun filterAndDeduplicateMedia(
        context: Context,
        items: List<MediaWithSource>,
        sourceOccurrenceInHighlighted: Map<Long, Int> = emptyMap(),
        fetchSampledHistoricalMedia: (suspend (sourceId: Long) -> List<List<String>>)? = null
    ): List<MediaWithSource> = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext emptyList()
        val appContext = context.applicationContext
        DHashBlacklistManager.init(appContext)

        val preliminaryList = MediaUrlExtractor.deduplicateMediaWithSource(items)
        if (preliminaryList.isEmpty()) return@withContext emptyList()

        val processedItems = preliminaryList.map { item ->
            async {
                val url = item.mediaLink
                if (url.isBlank() || url.lowercase().contains(".svg")) return@async null

                val bitmap = loadBitmapForHash(appContext, url)
                if (bitmap != null) {
                    val w = bitmap.width
                    val h = bitmap.height
                    val hash = PerceptualHashUtils.calculateDHash(bitmap)
                    val centerHash = PerceptualHashUtils.calculateCenterDHash(bitmap)

                    if (DHashBlacklistManager.isBlacklisted(hash, threshold = 6) ||
                        (centerHash != null && DHashBlacklistManager.isBlacklisted(centerHash, threshold = 6))
                    ) {
                        return@async null
                    }

                    val sourceId = item.message?.source?.id ?: 0L
                    if ((sourceId > 0L) && (fetchSampledHistoricalMedia != null)) {
                        val occurrence = sourceOccurrenceInHighlighted[sourceId] ?: 0
                        if (occurrence < 3) {
                            checkAndBlacklistIfRecurring(appContext, sourceId, hash, w, h, fetchSampledHistoricalMedia)
                            if (DHashBlacklistManager.isBlacklisted(hash, threshold = 6)) {
                                return@async null
                            }
                        }
                    }

                    ProcessedMedia(item, hash, centerHash, w, h)
                } else {
                    ProcessedMedia(item, null, null, 0, 0)
                }
            }
        }.awaitAll().filterNotNull()

        val result = mutableListOf<ProcessedMedia>()
        for (current in processedItems) {
            val currentCanonicalKey = MediaUrlExtractor.getCanonicalKey(current.item.mediaLink)

            val existingIndex = result.indexOfFirst { existing ->
                val existingCanonicalKey = MediaUrlExtractor.getCanonicalKey(existing.item.mediaLink)
                val urlMatch = currentCanonicalKey.isNotBlank() && currentCanonicalKey == existingCanonicalKey

                val visualMatch = PerceptualHashUtils.isVisuallySimilar(
                    existing.hash, existing.centerHash,
                    current.hash, current.centerHash,
                    threshold = 6
                )

                urlMatch || visualMatch
            }

            if (existingIndex >= 0) {
                val existing = result[existingIndex]
                val currentArea = current.width * current.height
                val existingArea = existing.width * existing.height
                if (currentArea > existingArea || (existing.hash == null && current.hash != null)) {
                    result[existingIndex] = current
                }
            } else {
                result.add(current)
            }
        }

        result.map { it.item }
    }

    private suspend fun loadBitmapForHash(context: Context, url: String): Bitmap? = withTimeoutOrNull(
        3000L.milliseconds
    ) {
        try {
            val request = ImageRequest.Builder(context)
                .data(url)
                .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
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
                    val isSimilar = PerceptualHashUtils.isVisuallySimilar(targetHash, h, threshold = 6)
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

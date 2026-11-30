package com.rds.mews.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.rds.mews.localcore.MediaWithSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object MediaDeduplicator {

    private data class ProcessedMedia(
        val item: MediaWithSource,
        val hash: Long?,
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

        val processedItems = mutableListOf<ProcessedMedia>()

        for (item in preliminaryList) {
            val url = item.mediaLink
            if (url.isBlank()) continue

            if (url.lowercase().contains(".svg")) continue

            val bitmap = loadBitmapForHash(appContext, url)
            if (bitmap != null) {
                val w = bitmap.width
                val h = bitmap.height
                val hash = PerceptualHashUtils.calculateDHash(bitmap)

                if (DHashBlacklistManager.isBlacklisted(hash, threshold = 2)) {
                    continue
                }

                val sourceId = item.message?.source?.id ?: 0L
                if ((sourceId > 0L) && (fetchSampledHistoricalMedia != null)) {
                    val occurrence = sourceOccurrenceInHighlighted[sourceId] ?: 0
                    if (occurrence < 3) {
                        checkAndBlacklistIfRecurring(appContext, sourceId, hash, w, h, fetchSampledHistoricalMedia)
                        if (DHashBlacklistManager.isBlacklisted(hash, threshold = 2)) {
                            continue
                        }
                    }
                }

                processedItems.add(ProcessedMedia(item, hash, w, h))
            } else {
                processedItems.add(ProcessedMedia(item, null, 0, 0))
            }
        }

        val result = mutableListOf<ProcessedMedia>()
        for (current in processedItems) {
            val currentHash = current.hash
            if (currentHash != null) {
                val existingIndex = result.indexOfFirst { existing ->
                    existing.hash != null && PerceptualHashUtils.isVisuallySimilar(existing.hash, currentHash, threshold = 2)
                }

                if (existingIndex >= 0) {
                    val existing = result[existingIndex]
                    val currentArea = current.width * current.height
                    val existingArea = existing.width * existing.height
                    if (currentArea > existingArea) {
                        result[existingIndex] = current
                    }
                } else {
                    result.add(current)
                }
            } else {
                result.add(current)
            }
        }

        result.map { it.item }
    }

    private suspend fun loadBitmapForHash(context: Context, url: String): Bitmap? {
        return try {
            val request = ImageRequest.Builder(context)
                .data(url)
                .allowHardware(false)
                .build()
            val result = (context.imageLoader.execute(request) as? SuccessResult)?.drawable
            (result as? BitmapDrawable)?.bitmap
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
                    val isSimilar = PerceptualHashUtils.isVisuallySimilar(targetHash, h, threshold = 2)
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

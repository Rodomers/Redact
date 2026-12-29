package com.rds.mews.core.media

import android.graphics.Bitmap
import androidx.annotation.WorkerThread
import androidx.core.graphics.scale
import kotlin.math.abs

object PerceptualHashUtils {

    @WorkerThread
    fun calculateDHash(bitmap: Bitmap): Long {
        val resized = bitmap.scale(9, 8)
        var hash = 0L

        val pixels = IntArray(72)
        resized.getPixels(pixels, 0, 9, 0, 0, 9, 8)

        var bitIndex = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                val leftPixel = pixels[(y * 9) + x]
                val rightPixel = pixels[(y * 9) + x + 1]

                val leftLuma = getLuminance(leftPixel)
                val rightLuma = getLuminance(rightPixel)

                if (leftLuma > rightLuma) {
                    hash = hash or (1L shl bitIndex)
                }
                bitIndex++
            }
        }

        return hash
    }

    @WorkerThread
    fun calculateCenterDHash(bitmap: Bitmap): Long? {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 20 || h < 20) return null

        val cropMarginX = (w * 0.15f).toInt()
        val cropMarginY = (h * 0.15f).toInt()
        val cropWidth = w - (cropMarginX * 2)
        val cropHeight = h - (cropMarginY * 2)

        if (cropWidth <= 0 || cropHeight <= 0) return null

        return try {
            val centerBitmap = Bitmap.createBitmap(bitmap, cropMarginX, cropMarginY, cropWidth, cropHeight)
            val centerHash = calculateDHash(centerBitmap)
            centerHash
        } catch (_: Exception) {
            null
        }
    }

    private fun getLuminance(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    fun hammingDistance(hash1: Long, hash2: Long): Int {
        return java.lang.Long.bitCount(hash1 xor hash2)
    }

    fun isVisuallySimilar(hash1: Long, hash2: Long, threshold: Int = 6): Boolean {
        return hammingDistance(hash1, hash2) <= threshold
    }

    fun isVisuallySimilar(
        hash1: Long?,
        centerHash1: Long?,
        hash2: Long?,
        centerHash2: Long?,
        threshold: Int = 6
    ): Boolean {
        if (hash1 != null && hash2 != null) {
            if (hammingDistance(hash1, hash2) <= threshold) return true
        }
        if (centerHash1 != null && centerHash2 != null) {
            if (hammingDistance(centerHash1, centerHash2) <= threshold) return true
        }
        return false
    }

    fun isSquareOrNearSquare(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val maxDim = maxOf(width, height).toFloat()
        val minDim = minOf(width, height).toFloat()
        val ratio = minDim / maxDim
        return ratio >= 0.85f || (minDim >= 100f && abs(width - height) <= 30)
    }

    @WorkerThread
    fun isBlackOrFlatFrame(bitmap: Bitmap): Boolean {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return true
        val sample = bitmap.scale(16, 16)
        return try {
            val pixels = IntArray(256)
            sample.getPixels(pixels, 0, 16, 0, 0, 16, 16)
            var sum = 0.0
            var sumSq = 0.0
            for (pixel in pixels) {
                val luma = getLuminance(pixel).toDouble()
                sum += luma
                sumSq += luma * luma
            }
            val mean = sum / pixels.size
            val variance = (sumSq / pixels.size) - (mean * mean)
            val stdDev = kotlin.math.sqrt(variance.coerceAtLeast(0.0))
            mean < 18.0 || stdDev < 6.0
        } finally {
            if (sample !== bitmap && !sample.isRecycled) {
                sample.recycle()
            }
        }
    }
}

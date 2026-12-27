package com.rds.mews.core.text.stats

import com.rds.mews.core.config.RemoteConfigManager
import com.rds.mews.repositories.KeywordStatsRepository
import kotlin.math.sqrt

class BurstDetector {
    companion object {
        private const val EPSILON = 1e-6
        private val repository = KeywordStatsRepository
    }

    data class WordWindowData(
        val word: String,
        val count: Int,
        val uniqueDomainsCount: Int
    )

    data class BurstResult(
        val word: String,
        val baseIdf: Float,
        val finalIdf: Float,
        val isBurst: Boolean,
        val zScore: Double
    )

    suspend fun processWindow(
        windowData: List<WordWindowData>,
        totalWindowWords: Long,
        totalNews: Double
    ): List<BurstResult> {
        val cfg = RemoteConfigManager.current.burst
        val minWindowTokens = cfg.minWindowTokens
        val burstZThreshold = cfg.zThreshold
        val burstIdfMultiplier = cfg.idfMultiplier
        val coldStartThreshold = cfg.coldStartAbsoluteThreshold

        if (totalWindowWords < minWindowTokens) {
            return windowData.map { item ->
                val baseIdf = try { repository.getSmoothedIdf(item.word, totalNews) } catch (_: Throwable) { 1.0f }
                BurstResult(
                    word = item.word,
                    baseIdf = baseIdf,
                    finalIdf = baseIdf,
                    isBurst = false,
                    zScore = 0.0
                )
            }
        }

        val results = mutableListOf<BurstResult>()
        for (item in windowData) {
            val baseIdf = try { repository.getSmoothedIdf(item.word, totalNews) } catch (_: Throwable) { 1.0f }

            val sourceFactor = calculateSourceDiversification(item.uniqueDomainsCount)

            val adjustedFreq = item.count.toDouble() * sourceFactor

            val stat = try { repository.getWordStat(item.word) } catch (_: Throwable) { null }
            val isBurst: Boolean
            val zScore: Double

            if (stat == null || stat.historicalMean == 0.0) {
                isBurst = adjustedFreq >= coldStartThreshold
                zScore = if (isBurst) burstZThreshold else 0.0
            } else {
                val stdDev = sqrt(stat.historicalVar + EPSILON)
                zScore = (adjustedFreq - stat.historicalMean) / stdDev
                isBurst = zScore > burstZThreshold
            }

            val finalIdf = if (isBurst) baseIdf * burstIdfMultiplier else baseIdf
            results.add(
                BurstResult(
                    word = item.word,
                    baseIdf = baseIdf,
                    finalIdf = finalIdf,
                    isBurst = isBurst,
                    zScore = zScore
                )
            )
        }

        return results
    }

    private fun calculateSourceDiversification(uniqueDomainsCount: Int): Double {
        if (uniqueDomainsCount <= 1) return 0.0
        return 1.0 - (1.0 / uniqueDomainsCount.toDouble())
    }
}
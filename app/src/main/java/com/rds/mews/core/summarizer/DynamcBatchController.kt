package com.rds.mews.core.summarizer

import com.rds.mews.core.config.DynamicModelBatchConfig
import com.rds.mews.core.config.RemoteConfigManager
import com.rds.mews.core.config.RemoteSummarizerConfig
import com.rds.mews.core.text.TokenEstimator
import com.rds.mews.repositories.MewsRepository
import kotlin.math.max
import kotlin.math.sqrt

enum class BatchMode {
    RAW_ITEMS,
    SMART_MERGE,
    BLITZ_TOPICS,
    BASE_TOPICS;

    fun maxItems(cfg: RemoteSummarizerConfig = RemoteConfigManager.current.summarizer): Int = when (this) {
        RAW_ITEMS -> cfg.batchRawMaxItems
        SMART_MERGE -> cfg.batchSmartMergeMaxItems
        BLITZ_TOPICS -> cfg.batchBlitzMaxItems
        BASE_TOPICS -> cfg.batchBaseMaxItems
    }
}

open class BatchController {
    private var consecutiveFailures: Int = 0
    private var successfulBatchesCount: Int = 0

    open fun <T> buildBatches(
        items: List<T>,
        modelId: String,
        isProbeFlag: Boolean = false,
        textExtractor: (T) -> String,
        batchMode: BatchMode
    ): List<List<T>> {
        if (items.isEmpty()) return emptyList()

        val modelConfig = MewsRepository.getDynamicModelBatchConfig(modelId)
        val summarizerCfg = RemoteConfigManager.current.summarizer
        val refCharLength = summarizerCfg.batchReferenceCharLength

        val resultBatches = mutableListOf<List<T>>()
        if (batchMode == BatchMode.RAW_ITEMS) {
            val shortItems = items.filter { textExtractor(it).length <= refCharLength }.sortedBy { textExtractor(it).length }
            val longItems = items.filter { textExtractor(it).length > refCharLength }.sortedBy { textExtractor(it).length }

            resultBatches.addAll(processGroup(shortItems, modelConfig, summarizerCfg, isProbeFlag, textExtractor))
            resultBatches.addAll(processGroup(longItems, modelConfig, summarizerCfg, isProbeFlag, textExtractor))
        } else {
            resultBatches.addAll(processGroup(items, modelConfig, summarizerCfg, isProbeFlag, textExtractor, batchMode))
        }

        return resultBatches
    }

    private fun <T> processGroup(
        items: List<T>,
        config: DynamicModelBatchConfig,
        summarizerCfg: RemoteSummarizerConfig,
        isProbeFlag: Boolean,
        textExtractor: (T) -> String,
        batchMode: BatchMode = BatchMode.RAW_ITEMS
    ): List<List<T>> {
        val maxK = summarizerCfg.batchMaxK
        val refCharLength = summarizerCfg.batchReferenceCharLength
        val modeMaxTokens = summarizerCfg.batchMaxTokens
        val modeMaxItems = batchMode.maxItems(summarizerCfg)

        val batches = mutableListOf<List<T>>()
        var currentBatch = mutableListOf<T>()
        var currentBatchTokens = 0
        var currentBatchCharSum = 0

        val effectiveSafetyTokens = if (isProbeFlag) (config.kSafeTokens * 1.15).coerceAtMost(maxK) else config.kSafeTokens
        val effectiveSafetyMessages = if (isProbeFlag) (config.kSafeMessages * 1.15).coerceAtMost(maxK) else config.kSafeMessages
        val effectiveSafetyBlitz = if (isProbeFlag) (config.kSafeBlitz * 1.15).coerceAtMost(maxK) else config.kSafeBlitz
        val effectiveSafetyTopics = if (isProbeFlag) (config.kSafeTopics * 1.15).coerceAtMost(maxK) else config.kSafeTopics

        for (item in items) {
            val text = textExtractor(item)
            val itemTokens = try {
                TokenEstimator.estimate(text)
            } catch (_: Exception) {
                max(1, text.length / 3)
            }

            val newCharSum = currentBatchCharSum + text.length
            val newCount = currentBatch.size + 1
            val avgLen = (newCharSum.toDouble() / newCount).coerceAtLeast(1.0)

            val kScale = sqrt(refCharLength.toDouble() / avgLen)

            val dynamicTokenLimit = (modeMaxTokens * kScale * effectiveSafetyTokens).toInt()
            val multiplier = when (batchMode) {
                BatchMode.RAW_ITEMS, BatchMode.SMART_MERGE -> effectiveSafetyMessages
                BatchMode.BLITZ_TOPICS -> effectiveSafetyBlitz
                BatchMode.BASE_TOPICS -> effectiveSafetyTopics
            }
            val dynamicMaxCount = (modeMaxItems * multiplier).toInt().coerceAtLeast(1)

            if (((currentBatchTokens + itemTokens) > dynamicTokenLimit || currentBatch.size >= dynamicMaxCount) && currentBatch.isNotEmpty()) {
                batches.add(currentBatch)
                currentBatch = mutableListOf()
                currentBatchTokens = 0
                currentBatchCharSum = 0
            }

            currentBatch.add(item)
            currentBatchTokens += itemTokens
            currentBatchCharSum += text.length
        }

        if (currentBatch.isNotEmpty()) {
            batches.add(currentBatch)
        }

        return batches
    }

    @Synchronized
    open fun onBatchSuccess(modelId: String, isProbe: Boolean, batchMode: BatchMode, kSafeTokens: Boolean) {
        val additional = if (isProbe) 0.15 else 0.02
        val maxK = RemoteConfigManager.current.summarizer.batchMaxK

        consecutiveFailures = 0
        successfulBatchesCount++
        MewsRepository.modifyDynamicModelBatchConfig(modelId) { currentConfig ->
            var updatedTokensSafety = currentConfig.kSafeTokens
            var updatedMessagesSafety = currentConfig.kSafeMessages
            var updatedBlitzSafety = currentConfig.kSafeBlitz
            var updatedTopicsSafety = currentConfig.kSafeTopics
            when (batchMode) {
                BatchMode.RAW_ITEMS, BatchMode.SMART_MERGE -> {
                    if (!kSafeTokens) {
                        updatedMessagesSafety += additional
                    } else updatedTokensSafety += additional
                }

                BatchMode.BLITZ_TOPICS -> updatedBlitzSafety += additional
                BatchMode.BASE_TOPICS -> updatedTopicsSafety += additional
            }
            currentConfig.copy(
                kSafeTokens = updatedTokensSafety.coerceAtMost(maxK),
                kSafeMessages = updatedMessagesSafety.coerceAtMost(maxK),
                kSafeBlitz = updatedBlitzSafety.coerceAtMost(maxK),
                kSafeTopics = updatedTopicsSafety.coerceAtMost(maxK),
                successTokensCount = currentConfig.successTokensCount + 1,
                successMessagesCount = currentConfig.successMessagesCount + 1
            )
        }
    }

    @Synchronized
    open fun onBatchFailure(modelId: String, isProbe: Boolean, batchMode: BatchMode, kSafeTokens: Boolean, savedRatio: Double = 0.0) {
        if (isProbe) return

        val minK = RemoteConfigManager.current.summarizer.batchMinK
        consecutiveFailures++
        if (consecutiveFailures >= 2) {
            MewsRepository.modifyDynamicModelBatchConfig(modelId) { currentConfig ->
                var targetDecreaseMessages: Double = currentConfig.kSafeMessages
                var targetDecreaseTokens: Double = currentConfig.kSafeTokens
                var targetDecreaseBlitz: Double = currentConfig.kSafeBlitz
                var targetDecreaseTopics: Double = currentConfig.kSafeTopics
                val multiplier = if (savedRatio in minK..1.0) savedRatio else 0.7

                when (batchMode) {
                    BatchMode.RAW_ITEMS, BatchMode.SMART_MERGE -> {
                        if (!kSafeTokens) {
                            targetDecreaseMessages *= multiplier
                        } else {
                            targetDecreaseTokens *= multiplier
                        }
                    }

                    BatchMode.BLITZ_TOPICS -> targetDecreaseBlitz *= multiplier
                    BatchMode.BASE_TOPICS -> targetDecreaseTopics *= multiplier
                }

                currentConfig.copy(
                    kSafeTokens = targetDecreaseTokens.coerceAtLeast(minK),
                    kSafeMessages = targetDecreaseMessages.coerceAtLeast(minK),
                    kSafeBlitz = targetDecreaseBlitz.coerceAtLeast(minK),
                    kSafeTopics = targetDecreaseTopics.coerceAtLeast(minK)
                )
            }
            consecutiveFailures = 0
        }
    }

    @Synchronized
    open fun shouldProbe(): Boolean {
        return successfulBatchesCount > 0 && successfulBatchesCount % 15 == 0
    }
}

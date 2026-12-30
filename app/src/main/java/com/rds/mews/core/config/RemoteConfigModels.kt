package com.rds.mews.core.config

import androidx.compose.runtime.Immutable
import com.rds.mews.localcore.GeminiModelOption
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

object ConcurrencyLimits {
    fun parserParallelism(): Int =
        Runtime.getRuntime().availableProcessors().coerceIn(2, 8)

    fun avatarResolverParallelism(): Int =
        (Runtime.getRuntime().availableProcessors() * 2).coerceIn(4, 16)
}

fun String.isValidHttpUrl(): Boolean {
    val trimmed = trim()
    val schemeEnd = when {
        trimmed.startsWith("https://", ignoreCase = true) -> 8
        trimmed.startsWith("http://", ignoreCase = true) -> 7
        else -> return false
    }
    val host = trimmed.substring(schemeEnd)
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .substringAfterLast('@')
        .substringBefore(':')
    return host.isNotBlank() && !host.any { it.isWhitespace() }
}

private fun Double.safeCoerceIn(min: Double, max: Double, default: Double): Double =
    if (isFinite()) coerceIn(min, max) else default

private fun Float.safeCoerceIn(min: Float, max: Float, default: Float): Float =
    if (isFinite()) coerceIn(min, max) else default

@Immutable
@Serializable
data class LlmModelOption(
    val id: String,
    val displayName: String,
    val isPro: Boolean = false,
    val isDefault: Boolean = false,
    val fallbackOrder: Int = 0
)

data class EffectiveLlmParams(
    val temperature: Double,
    val maxOutputTokens: Int,
    val minIntervalMs: Long,
    val rateLimitPenaltyMs: Long,
    val maxRetries: Int,
    val readTimeoutSec: Long,
    val thinkingLevel: String? = null,
    val supportedThinkingLevels: List<String> = emptyList(),
    val thinkingLevelLabels: Map<String, String> = emptyMap()
)

private fun Map<String, String>.sanitizeThinkingLabels(): Map<String, String> =
    entries.mapNotNull { (key, value) ->
        val k = key.trim().lowercase()
        val v = value.trim()
        if (k.isNotEmpty() && v.isNotEmpty()) k to v else null
    }.toMap()

@Serializable
data class DynamicModelBatchConfig(
    val modelId: String,
    val kSafeMessages: Double = 1.0,
    val kSafeTokens: Double = 1.0,
    val kSafeTopics: Double = 1.0,
    val kSafeBlitz: Double = 1.0,
    val successMessagesCount: Int = 0,
    val successTokensCount: Int = 0
)

@Serializable
data class RemoteConfig(
    @SerialName("config_version") val configVersion: Int = 0,
    @SerialName("llm_defaults") val llmDefaults: RemoteLlmDefaults = RemoteLlmDefaults(),
    @SerialName("models") val models: List<RemoteModelConfig> = defaultModels(),
    @SerialName("client_limits") val clientLimits: RemoteClientLimits = RemoteClientLimits(),
    @SerialName("flags") val flags: RemoteFlags = RemoteFlags(),
    @SerialName("feedback") val feedback: RemoteFeedback = RemoteFeedback(),
    @SerialName("update") val update: RemoteUpdateConfig = RemoteUpdateConfig(),
    @SerialName("broadcasts") val broadcasts: List<RemoteBroadcast> = emptyList(),
    @SerialName("summarizer") val summarizer: RemoteSummarizerConfig = RemoteSummarizerConfig(),
    @SerialName("burst") val burst: RemoteBurstConfig = RemoteBurstConfig(),
    @SerialName("graph") val graph: RemoteGraphConfig = RemoteGraphConfig(),
    @SerialName("parser") val parser: RemoteParserConfig = RemoteParserConfig(),
    @SerialName("prompts") val prompts: RemotePromptsConfig = RemotePromptsConfig(),
    @SerialName("cleaner") val cleaner: RemoteCleanerConfig = RemoteCleanerConfig()
) {
    fun sanitized(): RemoteConfig {
        val safeDefaults = llmDefaults.sanitized()
        val safeModels = models
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id.trim() }
            .map { it.sanitized() }
            .ifEmpty { defaultModels() }

        return copy(
            configVersion = configVersion.coerceAtLeast(0),
            llmDefaults = safeDefaults,
            models = safeModels,
            clientLimits = clientLimits.sanitized(),
            flags = flags,
            feedback = feedback,
            update = update.sanitized(),
            broadcasts = broadcasts.filter { it.id.isNotBlank() && it.title.isNotBlank() },
            summarizer = summarizer.sanitized(),
            burst = burst.sanitized(),
            graph = graph.sanitized(),
            parser = parser.sanitized(),
            prompts = prompts,
            cleaner = cleaner
        )
    }

    fun enabledModelOptions(): List<LlmModelOption> {
        val enabled = models.filter { it.enabled && it.id.isNotBlank() }
        val effective = enabled.ifEmpty { defaultModels() }
        return effective.map { model ->
            LlmModelOption(
                id = model.id,
                displayName = model.displayName.ifBlank { model.id },
                isPro = model.isPro,
                isDefault = model.isDefault,
                fallbackOrder = model.fallbackOrder
            )
        }
    }

    fun defaultModelOption(): LlmModelOption {
        val options = enabledModelOptions()
        return options.firstOrNull { it.isDefault }
            ?: options.firstOrNull { it.id == GeminiModelOption.FLASH_LITE_LATEST.apiModelName }
            ?: options.first()
    }

    fun fallbackModelIds(): List<String> {
        val configuredModels = models.filter { it.id.isNotBlank() }
        val enabledNonPro = configuredModels
            .filter { it.enabled && !it.isPro && !it.id.lowercase().contains("pro") }
            .sortedBy { it.fallbackOrder }
        return if (configuredModels.isNotEmpty()) {
            enabledNonPro.map { it.id }
        } else {
            GeminiModelOption.entries
                .filter { it !in OFFLINE_PRO_MODELS && !it.apiModelName.lowercase().contains("pro") }
                .map { it.apiModelName }
        }
    }

    fun nextFallbackModelId(
        currentModelId: String,
        unavailableModelIds: Set<String> = emptySet()
    ): String? {
        val orderedModels = models
            .filter { it.id.isNotBlank() }
            .ifEmpty { defaultModels() }
            .sortedBy { it.fallbackOrder }

        val isEligibleFallback: (RemoteModelConfig) -> Boolean = { model ->
            model.enabled &&
                !model.isPro &&
                !model.id.lowercase().contains("pro") &&
                model.id !in unavailableModelIds
        }

        val currentIndex = orderedModels.indexOfFirst { it.id == currentModelId }
        if (currentIndex > 0) {
            return ((currentIndex - 1) downTo 0)
                .map { orderedModels[it] }
                .firstOrNull(isEligibleFallback)
                ?.id
        }
        if (currentIndex == 0) {
            return null
        }

        return orderedModels.lastOrNull(isEligibleFallback)?.id
    }

    fun effectiveLlmParams(modelId: String): EffectiveLlmParams {
        val model = models.firstOrNull { it.id == modelId }
        val d = llmDefaults.sanitized()
        val supported = model?.supportedThinkingLevels
            ?.map { it.trim().lowercase() }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            .orEmpty()
        val thinking = model?.thinkingLevel
            ?.trim()
            ?.lowercase()
            ?.takeIf { candidate ->
                candidate.isNotBlank() && (supported.isEmpty() || supported.any { it.equals(candidate, ignoreCase = true) })
            }
            ?: supported.firstOrNull()
        val labels = d.thinkingLevelLabels + model?.thinkingLevelLabels.orEmpty().sanitizeThinkingLabels()
        return EffectiveLlmParams(
            temperature = (model?.temperature ?: d.temperature).safeCoerceIn(0.0, 2.0, d.temperature),
            maxOutputTokens = (model?.maxOutputTokens ?: d.maxOutputTokens).coerceIn(1024, 131072),
            minIntervalMs = (model?.minIntervalMs ?: d.minIntervalMs).coerceIn(200L, 60_000L),
            rateLimitPenaltyMs = (model?.rateLimitPenaltyMs ?: d.rateLimitPenaltyMs).coerceIn(1_000L, 120_000L),
            maxRetries = (model?.maxRetries ?: d.maxRetries).coerceIn(0, 10),
            readTimeoutSec = (model?.readTimeoutSec ?: d.readTimeoutSec).coerceIn(15L, 300L),
            thinkingLevel = thinking,
            supportedThinkingLevels = supported,
            thinkingLevelLabels = labels
        )
    }

    companion object {
        const val SUPPORTED_PROMPT_SCHEMA_VERSION = 1

        private val OFFLINE_PRO_MODELS = setOf(
            GeminiModelOption.PRO_3_PREVIEW,
            GeminiModelOption.PRO_LATEST,
            GeminiModelOption.ARGON_4_0,
            GeminiModelOption.NEON,
            GeminiModelOption.CARBON_4_0
        )

        val DEFAULT: RemoteConfig = RemoteConfig().sanitized()

        fun defaultModels(): List<RemoteModelConfig> =
            GeminiModelOption.entries.mapIndexed { index, option ->
                RemoteModelConfig(
                    id = option.apiModelName,
                    displayName = option.displayedName,
                    enabled = true,
                    isDefault = option == GeminiModelOption.FLASH_LITE_LATEST,
                    isPro = option in OFFLINE_PRO_MODELS || option.apiModelName.lowercase().contains("pro"),
                    fallbackOrder = index
                )
            }
    }
}

@Serializable
data class RemoteLlmDefaults(
    @SerialName("temperature") val temperature: Double = 0.5,
    @SerialName("max_output_tokens") val maxOutputTokens: Int = 32768,
    @SerialName("min_interval_ms") val minIntervalMs: Long = 4500L,
    @SerialName("rate_limit_penalty_ms") val rateLimitPenaltyMs: Long = 15_000L,
    @SerialName("max_retries") val maxRetries: Int = 3,
    @SerialName("read_timeout_sec") val readTimeoutSec: Long = 90L,
    @SerialName("thinking_level_labels") val thinkingLevelLabels: Map<String, String> = emptyMap()
) {
    fun sanitized() = copy(
        temperature = temperature.safeCoerceIn(0.0, 2.0, 0.5),
        maxOutputTokens = maxOutputTokens.coerceIn(1024, 131072),
        minIntervalMs = minIntervalMs.coerceIn(200L, 60_000L),
        rateLimitPenaltyMs = rateLimitPenaltyMs.coerceIn(1_000L, 120_000L),
        maxRetries = maxRetries.coerceIn(0, 10),
        readTimeoutSec = readTimeoutSec.coerceIn(15L, 300L),
        thinkingLevelLabels = thinkingLevelLabels.sanitizeThinkingLabels()
    )
}

@Serializable
data class RemoteModelConfig(
    @SerialName("id") val id: String,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("enabled") val enabled: Boolean = true,
    @SerialName("is_default") val isDefault: Boolean = false,
    @SerialName("is_pro") val isPro: Boolean = false,
    @SerialName("fallback_order") val fallbackOrder: Int = 0,
    @SerialName("temperature") val temperature: Double? = null,
    @SerialName("max_output_tokens") val maxOutputTokens: Int? = null,
    @SerialName("min_interval_ms") val minIntervalMs: Long? = null,
    @SerialName("rate_limit_penalty_ms") val rateLimitPenaltyMs: Long? = null,
    @SerialName("max_retries") val maxRetries: Int? = null,
    @SerialName("read_timeout_sec") val readTimeoutSec: Long? = null,
    @SerialName("thinking_level") val thinkingLevel: String? = null,
    @SerialName("supported_thinking_levels") val supportedThinkingLevels: List<String>? = null,
    @SerialName("thinking_level_labels") val thinkingLevelLabels: Map<String, String>? = null
) {
    fun sanitized(): RemoteModelConfig {
        val safeSupported = supportedThinkingLevels
            ?.map { it.trim().lowercase() }
            ?.filter { it.isNotBlank() }
            ?.distinct()
        val safeThinking = thinkingLevel?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        val safeLabels = thinkingLevelLabels?.sanitizeThinkingLabels()
        return copy(
            id = id.trim(),
            displayName = displayName.trim().ifBlank { id.trim() },
            temperature = temperature?.takeIf { it.isFinite() }?.coerceIn(0.0, 2.0),
            maxOutputTokens = maxOutputTokens?.coerceIn(1024, 131072),
            minIntervalMs = minIntervalMs?.coerceIn(200L, 60_000L),
            rateLimitPenaltyMs = rateLimitPenaltyMs?.coerceIn(1_000L, 120_000L),
            maxRetries = maxRetries?.coerceIn(0, 10),
            readTimeoutSec = readTimeoutSec?.coerceIn(15L, 300L),
            thinkingLevel = safeThinking,
            supportedThinkingLevels = safeSupported,
            thinkingLevelLabels = safeLabels
        )
    }
}

@Serializable
data class RemoteClientLimits(
    @SerialName("max_titles_server_pool") val maxTitlesServerPool: Int = 20,
    @SerialName("max_user_keys") val maxUserKeys: Int = 5
) {
    fun sanitized() = copy(
        maxTitlesServerPool = maxTitlesServerPool.coerceIn(5, 50),
        maxUserKeys = maxUserKeys.coerceIn(1, 20)
    )
}

@Serializable
data class RemoteFlags(
    @SerialName("server_pool_enabled") val serverPoolEnabled: Boolean = true,
    @SerialName("audit_enabled") val auditEnabled: Boolean = true
)

@Immutable
@Serializable
data class RemoteFeedback(
    @SerialName("text") val text: String? = null,
    @SerialName("text_ru") val textRu: String? = null,
    @SerialName("text_en") val textEn: String? = null,
    @SerialName("url") val url: String? = null
) {
    fun resolveText(isRussian: Boolean, fallback: String): String {
        val direct = text?.trim()?.takeIf { it.isNotEmpty() }
        if (direct != null) return direct
        val localized = if (isRussian) {
            textRu?.trim()?.takeIf { it.isNotEmpty() } ?: textEn?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            textEn?.trim()?.takeIf { it.isNotEmpty() } ?: textRu?.trim()?.takeIf { it.isNotEmpty() }
        }
        return localized ?: fallback
    }
}

@Immutable
@Serializable
data class RemoteUpdateConfig(
    @SerialName("id") val id: String = "",
    @SerialName("enabled") val enabled: Boolean = false,
    @SerialName("latest_version_code") val latestVersionCode: Long = 0L,
    @SerialName("latest_version_name") val latestVersionName: String = "",
    @SerialName("min_supported_version_code") val minSupportedVersionCode: Long = 0L,
    @SerialName("download_url") val downloadUrl: String = "",
    @SerialName("changelog_md") val changelogMd: String = ""
) {
    fun sanitized() = copy(
        id = id.trim(),
        latestVersionCode = latestVersionCode.coerceAtLeast(0L),
        minSupportedVersionCode = minSupportedVersionCode.coerceAtLeast(0L),
        latestVersionName = latestVersionName.trim(),
        downloadUrl = downloadUrl.trim(),
        changelogMd = changelogMd.trim()
    )

    fun isUpdateAvailable(currentVersionCode: Long): Boolean {
        return enabled &&
            latestVersionCode > currentVersionCode &&
            downloadUrl.isValidHttpUrl()
    }

    fun isVersionUnsupported(currentVersionCode: Long): Boolean {
        return enabled &&
            minSupportedVersionCode > 0L &&
            currentVersionCode < minSupportedVersionCode
    }
}

@Serializable
data class RemoteNotifications(
    @SerialName("update") val update: RemoteUpdateConfig? = null,
    @SerialName("broadcasts") val broadcasts: List<RemoteBroadcast> = emptyList()
) {
    fun sanitized(): RemoteNotifications = copy(
        update = update?.sanitized(),
        broadcasts = broadcasts.filter { it.id.isNotBlank() && it.title.isNotBlank() }
    )

    companion object {
        val EMPTY: RemoteNotifications = RemoteNotifications()
    }
}

@Immutable
@Serializable
data class RemoteBroadcast(
    @SerialName("id") val id: String = "",
    @SerialName("enabled") val enabled: Boolean = false,
    @SerialName("title") val title: String = "",
    @SerialName("body_md") val bodyMd: String = "",
    @SerialName("action_label") val actionLabel: String? = null,
    @SerialName("action_url") val actionUrl: String? = null,
    @SerialName("min_version_code") val minVersionCode: Long? = null,
    @SerialName("max_version_code") val maxVersionCode: Long? = null,
    @SerialName("expires_at") val expiresAt: Long? = null
) {
    fun isActiveFor(currentVersionCode: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!enabled || id.isBlank() || title.isBlank()) return false
        if (minVersionCode != null && currentVersionCode < minVersionCode) return false
        if (maxVersionCode != null && currentVersionCode > maxVersionCode) return false
        val exp = expiresAt
        if (exp != null && exp > 0L) {
            val expMs = if (exp < 10_000_000_000L) exp * 1000L else exp
            if (nowMs > expMs) return false
        }
        return true
    }
}

@Serializable
data class RemoteSummarizerConfig(
    @SerialName("match_rate") val matchRate: Float = 0.45f,
    @SerialName("dedup_keyword_weight") val dedupKeywordWeight: Double = 1.0,
    @SerialName("dedup_title_weight") val dedupTitleWeight: Double = 3.0,
    @SerialName("dedup_summary_weight") val dedupSummaryWeight: Double = 2.0,
    @SerialName("dedup_entity_weight") val dedupEntityWeight: Double = 2.0,
    @SerialName("dedup_min_kw_score") val dedupMinKwScore: Double = 0.20,
    @SerialName("dedup_min_kw_matches") val dedupMinKwMatches: Int = 2,
    @SerialName("dedup_min_title_threshold") val dedupMinTitleThreshold: Float = 0.40f,
    @SerialName("dedup_auto_match_title_high") val dedupAutoMatchTitleHigh: Double = 0.80,
    @SerialName("dedup_auto_match_kw_mid") val dedupAutoMatchKwMid: Double = 0.50,
    @SerialName("dedup_auto_match_summary_high") val dedupAutoMatchSummaryHigh: Double = 0.75,
    @SerialName("rank_length_weight") val rankLengthWeight: Double = 0.20,
    @SerialName("rank_volume_weight") val rankVolumeWeight: Double = 0.45,
    @SerialName("rank_llm_weight") val rankLlmWeight: Double = 0.25,
    @SerialName("rank_burst_share") val rankBurstShare: Double = 0.10,
    @SerialName("rank_burst_weight") val rankBurstWeight: Double = 1.5,
    @SerialName("rank_msg_char_cap") val rankMsgCharCap: Int = 1500,
    @SerialName("pre_merge_min_kw_overlap") val preMergeMinKwOverlap: Double = 0.60,
    @SerialName("pre_merge_max_time_diff_ms") val preMergeMaxTimeDiffMs: Long = 24 * 3600_000L,
    @SerialName("storyline_min_shared_kw") val storylineMinSharedKw: Int = 2,
    @SerialName("topic_token_limit") val topicTokenLimit: Int = 6000,
    @SerialName("topic_max_messages_limit") val topicMaxMessagesLimit: Int = 30,
    @SerialName("signal_similarity_threshold") val signalSimilarityThreshold: Float = 0.80f,
    @SerialName("max_summarization_attempts") val maxSummarizationAttempts: Int = 10,
    @SerialName("single_news_char_limit") val singleNewsCharLimit: Int = 3000,
    @SerialName("batch_reference_char_length") val batchReferenceCharLength: Int = 1000,
    @SerialName("batch_min_k") val batchMinK: Double = 0.5,
    @SerialName("batch_max_k") val batchMaxK: Double = 1.5,
    @SerialName("batch_max_tokens") val batchMaxTokens: Int = 150000,
    @SerialName("batch_raw_max_items") val batchRawMaxItems: Int = 60,
    @SerialName("batch_smart_merge_max_items") val batchSmartMergeMaxItems: Int = 60,
    @SerialName("batch_blitz_max_items") val batchBlitzMaxItems: Int = 20,
    @SerialName("batch_base_max_items") val batchBaseMaxItems: Int = 10,
    @SerialName("execution_split_ratio") val executionSplitRatio: Double = 0.618
) {
    fun sanitized(): RemoteSummarizerConfig {
        val safeMinK = batchMinK.safeCoerceIn(0.1, 1.0, 0.5)
        val safeMaxK = batchMaxK.safeCoerceIn(safeMinK, 3.0, 1.5).coerceAtLeast(safeMinK)
        return copy(
            matchRate = matchRate.safeCoerceIn(0.1f, 0.95f, 0.45f),
            dedupKeywordWeight = dedupKeywordWeight.safeCoerceIn(0.0, 10.0, 1.0),
            dedupTitleWeight = dedupTitleWeight.safeCoerceIn(0.0, 10.0, 3.0),
            dedupSummaryWeight = dedupSummaryWeight.safeCoerceIn(0.0, 10.0, 2.0),
            dedupEntityWeight = dedupEntityWeight.safeCoerceIn(0.0, 10.0, 2.0),
            dedupMinKwScore = dedupMinKwScore.safeCoerceIn(0.0, 1.0, 0.20),
            dedupMinKwMatches = dedupMinKwMatches.coerceIn(1, 10),
            dedupMinTitleThreshold = dedupMinTitleThreshold.safeCoerceIn(0.05f, 0.95f, 0.40f),
            dedupAutoMatchTitleHigh = dedupAutoMatchTitleHigh.safeCoerceIn(0.3, 1.0, 0.80),
            dedupAutoMatchKwMid = dedupAutoMatchKwMid.safeCoerceIn(0.1, 1.0, 0.50),
            dedupAutoMatchSummaryHigh = dedupAutoMatchSummaryHigh.safeCoerceIn(0.3, 1.0, 0.75),
            rankLengthWeight = rankLengthWeight.safeCoerceIn(0.0, 2.0, 0.20),
            rankVolumeWeight = rankVolumeWeight.safeCoerceIn(0.0, 2.0, 0.45),
            rankLlmWeight = rankLlmWeight.safeCoerceIn(0.0, 2.0, 0.25),
            rankBurstShare = rankBurstShare.safeCoerceIn(0.0, 2.0, 0.10),
            rankBurstWeight = rankBurstWeight.safeCoerceIn(0.0, 10.0, 1.5),
            rankMsgCharCap = rankMsgCharCap.coerceIn(200, 10_000),
            preMergeMinKwOverlap = preMergeMinKwOverlap.safeCoerceIn(0.2, 1.0, 0.60),
            preMergeMaxTimeDiffMs = preMergeMaxTimeDiffMs.coerceIn(3600_000L, 14L * 86_400_000L),
            storylineMinSharedKw = storylineMinSharedKw.coerceIn(1, 10),
            topicTokenLimit = topicTokenLimit.coerceIn(1000, 100_000),
            topicMaxMessagesLimit = topicMaxMessagesLimit.coerceIn(3, 200),
            signalSimilarityThreshold = signalSimilarityThreshold.safeCoerceIn(0.5f, 1.0f, 0.80f),
            maxSummarizationAttempts = maxSummarizationAttempts.coerceIn(1, 25),
            singleNewsCharLimit = singleNewsCharLimit.coerceIn(500, 20_000),
            batchReferenceCharLength = batchReferenceCharLength.coerceIn(200, 10_000),
            batchMinK = safeMinK,
            batchMaxK = safeMaxK,
            batchMaxTokens = batchMaxTokens.coerceIn(10_000, 1_000_000),
            batchRawMaxItems = batchRawMaxItems.coerceIn(5, 300),
            batchSmartMergeMaxItems = batchSmartMergeMaxItems.coerceIn(5, 300),
            batchBlitzMaxItems = batchBlitzMaxItems.coerceIn(3, 100),
            batchBaseMaxItems = batchBaseMaxItems.coerceIn(2, 100),
            executionSplitRatio = executionSplitRatio.safeCoerceIn(0.2, 0.8, 0.618)
        )
    }
}

@Serializable
data class RemoteBurstConfig(
    @SerialName("min_window_tokens") val minWindowTokens: Int = 100,
    @SerialName("z_threshold") val zThreshold: Double = 3.1,
    @SerialName("idf_multiplier") val idfMultiplier: Float = 1.5f,
    @SerialName("cold_start_absolute_threshold") val coldStartAbsoluteThreshold: Double = 4.0
) {
    fun sanitized() = copy(
        minWindowTokens = minWindowTokens.coerceIn(10, 10_000),
        zThreshold = zThreshold.safeCoerceIn(1.0, 10.0, 3.1),
        idfMultiplier = idfMultiplier.safeCoerceIn(1.0f, 5.0f, 1.5f),
        coldStartAbsoluteThreshold = coldStartAbsoluteThreshold.safeCoerceIn(1.0, 50.0, 4.0)
    )
}

@Serializable
data class RemoteGraphConfig(
    @SerialName("decay_factor") val decayFactor: Double = 0.98,
    @SerialName("cutoff_threshold") val cutoffThreshold: Double = 0.5,
    @SerialName("expansion_threshold") val expansionThreshold: Double = 0.3
) {
    fun sanitized() = copy(
        decayFactor = decayFactor.safeCoerceIn(0.5, 0.9999, 0.98),
        cutoffThreshold = cutoffThreshold.safeCoerceIn(0.01, 5.0, 0.5),
        expansionThreshold = expansionThreshold.safeCoerceIn(0.05, 0.99, 0.3)
    )
}

@Serializable
data class RemoteParserConfig(
    @SerialName("max_source_errors") val maxSourceErrors: Int = 10,
    @SerialName("audit_window_size") val auditWindowSize: Int = 10,
    @SerialName("audit_lag_hours") val auditLagHours: Int = 2,
    @SerialName("audit_missing_ratio") val auditMissingRatio: Float = 0.40f,
    @SerialName("audit_time_buffer_ms") val auditTimeBufferMs: Long = 60_000L,
    @SerialName("tg_max_attempts") val tgMaxAttempts: Int = 5,
    @SerialName("tg_backoff_ms") val tgBackoffMs: Long = 1000L,
    @SerialName("tg_max_backoff_ms") val tgMaxBackoffMs: Long = 10_000L,
    @SerialName("sync_limit") val syncLimit: Int = 500,
    @SerialName("fallback_min_text_len") val fallbackMinTextLen: Int = 300,
    @SerialName("source_sync_interval_ms") val sourceSyncIntervalMs: Long = 1_800_000L,
    @SerialName("message_ttl_sec") val messageTtlSec: Long = 864_000L
) {
    fun sanitized(): RemoteParserConfig {
        val safeBackoff = tgBackoffMs.coerceIn(200L, 30_000L)
        val safeMaxBackoff = tgMaxBackoffMs.coerceIn(safeBackoff, 120_000L)
        return copy(
            maxSourceErrors = maxSourceErrors.coerceIn(1, 100),
            auditWindowSize = auditWindowSize.coerceIn(3, 50),
            auditLagHours = auditLagHours.coerceIn(1, 48),
            auditMissingRatio = auditMissingRatio.safeCoerceIn(0.1f, 1.0f, 0.40f),
            auditTimeBufferMs = auditTimeBufferMs.coerceIn(0L, 3_600_000L),
            tgMaxAttempts = tgMaxAttempts.coerceIn(1, 15),
            tgBackoffMs = safeBackoff,
            tgMaxBackoffMs = safeMaxBackoff,
            syncLimit = syncLimit.coerceIn(20, 2000),
            fallbackMinTextLen = fallbackMinTextLen.coerceIn(50, 5000),
            sourceSyncIntervalMs = sourceSyncIntervalMs.coerceIn(60_000L, 86_400_000L),
            messageTtlSec = messageTtlSec.coerceIn(86_400L, 30L * 86_400L)
        )
    }
}

@Serializable
data class RemotePromptsConfig(
    @SerialName("schema_version") val schemaVersion: Int = RemoteConfig.SUPPORTED_PROMPT_SCHEMA_VERSION,
    @SerialName("smart_merge") val smartMerge: String? = null,
    @SerialName("macro_tags") val macroTags: String? = null,
    @SerialName("extraction") val extraction: String? = null,
    @SerialName("summary_blitz") val summaryBlitz: String? = null,
    @SerialName("summary_full") val summaryFull: String? = null
) {
    fun isCompatible(): Boolean = schemaVersion == RemoteConfig.SUPPORTED_PROMPT_SCHEMA_VERSION
}

@Serializable
data class RemoteCleanerConfig(
    @SerialName("ad_tail_regex") val adTailRegex: String? = null,
    @SerialName("ad_phrases_regex") val adPhrasesRegex: String? = null,
    @SerialName("web_ui_garbage_regex") val webUiGarbageRegex: String? = null,
    @SerialName("publish_date_regex") val publishDateRegex: String? = null,
    @SerialName("extra_strip_regexes") val extraStripRegexes: List<String> = emptyList()
)

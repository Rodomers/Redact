package com.rds.mews.core.summarizer

import android.util.Log
import com.rds.mews.core.SharedHttpClient
import com.rds.mews.core.config.RemoteConfig
import com.rds.mews.core.config.RemoteConfigManager
import com.rds.mews.core.gateway.GatewayAuthManager
import com.rds.mews.localcore.GeminiModelOption
import com.rds.mews.localcore.TooltipOptions
import com.rds.mews.repositories.MewsRepository
import com.rds.mews.settings_manager.GeminiException
import com.rds.mews.settings_manager.SummarizationErrorType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow
import kotlin.time.Duration.Companion.milliseconds

class SmartRateLimiter(
    @Volatile var minIntervalMs: Long = 4500L,
    @Volatile var penaltyMs: Long = 15000L
) {
    private val mutex = Mutex()
    private var nextAllowedTime = 0L

    suspend fun waitIfNeeded() {
        mutex.withLock {
            val now = System.nanoTime() / 1_000_000
            if (now < nextAllowedTime) {
                delay((nextAllowedTime - now).milliseconds)
            }
            nextAllowedTime = (System.nanoTime() / 1_000_000) + minIntervalMs
        }
    }

    suspend fun penalize() {
        mutex.withLock {
            val now = System.nanoTime() / 1_000_000
            val penaltyTarget = now + penaltyMs
            if (penaltyTarget > nextAllowedTime) {
                nextAllowedTime = penaltyTarget
            }
        }
    }
}

open class LLMClient(
    val apiKey: String = "",
    val MODEL: String = MewsRepository.defaultModelOption.id,
    private val URL_TEMPLATE: String = "https://generativelanguage.googleapis.com/v1beta/models/%MODEL%:generateContent",
    private val enableProxy: Boolean = false,
    private val remoteConfigProvider: () -> RemoteConfig = { RemoteConfigManager.current },
    private val keysProvider: () -> List<String> = {
        try {
            MewsRepository.userApiKeys.value
        } catch (_: Exception) {
            emptyList()
        }
    },
    private val onModelHighDemandTooltip: (String, Int?) -> Unit = { displayModel, keyNumber ->
        try {
            if (MewsRepository.isInitialized) {
                MewsRepository.setTooltipState(
                    TooltipOptions.ModelHighDemand(displayModel, keyNumber)
                )
            }
        } catch (_: Exception) {
        }
    },
    private val onModelQuotaExceededTooltip: (String, Int?) -> Unit = { displayModel, keyNumber ->
        try {
            if (MewsRepository.isInitialized) {
                MewsRepository.setTooltipState(
                    TooltipOptions.ModelQuotaExceeded(displayModel, keyNumber)
                )
            }
        } catch (_: Exception) {
        }
    },
    private val httpPostExecutor: (suspend (timeoutSec: Long, url: String, body: String, headers: Map<String, String>) -> SharedHttpClient.HttpResponse)? = null
) : Closeable {
    private val initialModelApiName = MODEL.ifBlank { MewsRepository.defaultModelOption.id }
    var currentModelApiName = initialModelApiName
    var currentUrl = URL_TEMPLATE.replace("%MODEL%", currentModelApiName)

    private val rateLimiters = ConcurrentHashMap<String, SmartRateLimiter>()
    private val keyModels = ConcurrentHashMap<String, String>()
    private val exhaustedKeys = ConcurrentHashMap.newKeySet<String>()
    private val unavailableModelsByKey = ConcurrentHashMap<String, MutableSet<String>>()
    private val consecutiveFailuresByKeyModel = ConcurrentHashMap<Pair<String, String>, Int>()
    private val failureReasonsByKeyModel = ConcurrentHashMap<Pair<String, String>, MutableList<SummarizationErrorType>>()
    private val tripReasonsByKeyModel = ConcurrentHashMap<Pair<String, String>, SummarizationErrorType>()
    private val notifiedModelSwitchKeyModels = ConcurrentHashMap.newKeySet<Pair<String, String>>()
    @Volatile
    private var lastExhaustionException: GeminiException? = null
    private val modelStateLock = Any()
    private val thinkingUnsupportedModels = ConcurrentHashMap.newKeySet<String>()
    private val rejectedThinkingConfigsByModel = ConcurrentHashMap<String, MutableSet<ThinkingConfig>>()

    private val httpClientsByTimeout = ConcurrentHashMap<Long, SharedHttpClient.JdkClient>()
    private val jsonParser = SharedHttpClient.jsonParser
    private val TAG = "LLMClient"

    private fun logD(msg: String) {
        try { Log.d(TAG, msg) } catch (_: Throwable) {}
    }

    private fun logI(msg: String) {
        try { Log.i(TAG, msg) } catch (_: Throwable) {}
    }

    private fun logW(msg: String) {
        try { Log.w(TAG, msg) } catch (_: Throwable) {}
    }

    private fun getHttpClient(readTimeoutSec: Long): SharedHttpClient.JdkClient {
        return httpClientsByTimeout.computeIfAbsent(readTimeoutSec) { timeout ->
            SharedHttpClient.createInstance(readTimeoutSeconds = timeout)
        }
    }

    private fun getConfiguredKeys(): List<String> {
        val repoKeys = keysProvider()
        val baseKeys = repoKeys.ifEmpty {
            listOf(apiKey.ifBlank { MewsRepository.DEFAULT_GEMINI_API_KEY })
        }
        return baseKeys.filter { it.isNotBlank() }
    }

    private fun resolveKeyNumber(effectiveKey: String): Int? {
        if (isServerPoolKey(effectiveKey)) return null
        val configuredKeys = getConfiguredKeys()
        if (configuredKeys.size <= 1) return null
        val index = configuredKeys.indexOf(effectiveKey)
        return if (index >= 0) index + 1 else null
    }

    open fun getAvailableKeys(): List<String> {
        return getConfiguredKeys().filter { !exhaustedKeys.contains(it) }
    }

    open fun getLastExhaustionException(): GeminiException? = lastExhaustionException

    open fun markKeyExhausted(targetKey: String, cause: GeminiException? = null) {
        val effectiveKey = targetKey.ifBlank { apiKey }
        val oldModel: String
        val shouldNotifyHighDemand: Boolean
        synchronized(modelStateLock) {
            oldModel = getModelForKey(effectiveKey)
            exhaustedKeys.add(effectiveKey)
            if (cause != null) {
                lastExhaustionException = cause
            }
            val remainingKeys = getAvailableKeys()
            val dominantReason = dominantFailureReason(
                failureReasonsByKeyModel[effectiveKey to oldModel].orEmpty(),
                cause?.errorType
            )
            shouldNotifyHighDemand = dominantReason == SummarizationErrorType.HIGH_DEMAND &&
                remainingKeys.isNotEmpty() &&
                notifiedModelSwitchKeyModels.add(effectiveKey to oldModel)
        }
        if (shouldNotifyHighDemand) {
            onModelHighDemandTooltip(
                resolveModelDisplayName(oldModel, remoteConfigProvider()),
                resolveKeyNumber(effectiveKey)
            )
        }
    }

    private fun isServerPoolKey(targetKey: String): Boolean {
        return targetKey.isBlank() || targetKey == MewsRepository.DEFAULT_GEMINI_API_KEY
    }

    open fun getModelForKey(targetKey: String): String {
        val effectiveKey = targetKey.ifBlank { apiKey }
        return keyModels.getOrPut(effectiveKey) {
            if (isServerPoolKey(effectiveKey)) {
                remoteConfigProvider().defaultModelOption().id
            } else {
                initialModelApiName
            }
        }
    }

    open fun isModelUnavailableForKey(targetKey: String, modelId: String): Boolean {
        val effectiveKey = targetKey.ifBlank { apiKey }
        synchronized(modelStateLock) {
            return unavailableModelsByKey[effectiveKey]?.contains(modelId) == true
        }
    }

    private fun dominantFailureReason(
        reasons: List<SummarizationErrorType>,
        fallback: SummarizationErrorType?
    ): SummarizationErrorType? {
        if (reasons.isEmpty()) return fallback
        val counts = mutableMapOf<SummarizationErrorType, Int>()
        var bestReason: SummarizationErrorType? = null
        var bestCount = 0
        for (entry in reasons) {
            val newCount = (counts[entry] ?: 0) + 1
            counts[entry] = newCount
            if (newCount >= bestCount) {
                bestCount = newCount
                bestReason = entry
            }
        }
        return bestReason ?: fallback
    }

    private fun recordFailureReason(targetKey: String, modelId: String, reason: SummarizationErrorType) {
        synchronized(modelStateLock) {
            failureReasonsByKeyModel.getOrPut(targetKey to modelId) { mutableListOf() }.add(reason)
        }
    }

    private fun recordKeyModelSuccess(targetKey: String, modelId: String) {
        synchronized(modelStateLock) {
            val keyModel = targetKey to modelId
            consecutiveFailuresByKeyModel.remove(keyModel)
            failureReasonsByKeyModel.remove(keyModel)
        }
    }

    private fun recordKeyModelFailure(
        targetKey: String,
        modelId: String,
        threshold: Int,
        reason: SummarizationErrorType,
        immediateBan: Boolean = false
    ): Pair<Int, Boolean> {
        synchronized(modelStateLock) {
            val safeThreshold = threshold.coerceAtLeast(1)
            val keyModel = targetKey to modelId
            val keyUnavailable = unavailableModelsByKey.getOrPut(targetKey) { mutableSetOf() }
            if (immediateBan) {
                failureReasonsByKeyModel.getOrPut(keyModel) { mutableListOf() }.add(reason)
                consecutiveFailuresByKeyModel[keyModel] = safeThreshold
                tripReasonsByKeyModel[keyModel] = reason
                keyUnavailable.add(modelId)
                return safeThreshold to true
            }
            if (modelId in keyUnavailable) {
                val existingCount = consecutiveFailuresByKeyModel[keyModel] ?: safeThreshold
                return existingCount to true
            }
            failureReasonsByKeyModel.getOrPut(keyModel) { mutableListOf() }.add(reason)
            val count = (consecutiveFailuresByKeyModel[keyModel] ?: 0) + 1
            consecutiveFailuresByKeyModel[keyModel] = count
            if (count >= safeThreshold) {
                tripReasonsByKeyModel[keyModel] = reason
                keyUnavailable.add(modelId)
                return count to true
            }
            return count to false
        }
    }

    open fun switchToFallbackModel(
        targetKey: String = apiKey,
        reason: SummarizationErrorType? = null,
        expectedModel: String? = null
    ): Boolean {
        val effectiveKey = targetKey.ifBlank { apiKey }

        val activeModel: String
        val nextModel: String?
        val tooltipReason: SummarizationErrorType?

        val remoteCfg = remoteConfigProvider()
        synchronized(modelStateLock) {
            activeModel = getModelForKey(effectiveKey)
            if (expectedModel != null && activeModel != expectedModel) {
                logD(
                    "Skipping stale fallback for key on $activeModel (already moved from $expectedModel, reason=$reason)"
                )
                return true
            }
            val keyModel = effectiveKey to activeModel
            val keyUnavailable = unavailableModelsByKey.getOrPut(effectiveKey) { mutableSetOf() }
            keyUnavailable.add(activeModel)
            if (reason != null) {
                tripReasonsByKeyModel.putIfAbsent(keyModel, reason)
            }
            nextModel = remoteCfg.nextFallbackModelId(
                currentModelId = activeModel,
                unavailableModelIds = keyUnavailable.toSet()
            )

            if (nextModel != null) {
                val nextCfg = remoteCfg.models.firstOrNull { it.id == nextModel }
                val dominantReason = dominantFailureReason(
                    failureReasonsByKeyModel[keyModel].orEmpty(),
                    reason
                )
                logI(
                    "Switching model from $activeModel to $nextModel for key #${resolveKeyNumber(effectiveKey) ?: 1} (reason=$reason, dominantReason=$dominantReason, configV=${remoteCfg.configVersion}, nextIsPro=${nextCfg?.isPro}, nextOrder=${nextCfg?.fallbackOrder})"
                )
                keyModels[effectiveKey] = nextModel
                if (effectiveKey == apiKey) {
                    currentModelApiName = nextModel
                    currentUrl = URL_TEMPLATE.replace("%MODEL%", currentModelApiName)
                }
                tooltipReason = if (
                    (dominantReason == SummarizationErrorType.HIGH_DEMAND ||
                        dominantReason == SummarizationErrorType.QUOTA_EXCEEDED) &&
                    notifiedModelSwitchKeyModels.add(keyModel)
                ) {
                    dominantReason
                } else {
                    null
                }
            } else {
                tooltipReason = null
            }
        }

        val displayModel = if (tooltipReason != null) {
            resolveModelDisplayName(activeModel, remoteConfigProvider())
        } else {
            "mew mew mew"
        }
        val keyNumber = if (tooltipReason != null) resolveKeyNumber(effectiveKey) else null
        when (tooltipReason) {
            SummarizationErrorType.HIGH_DEMAND -> onModelHighDemandTooltip(displayModel, keyNumber)
            SummarizationErrorType.QUOTA_EXCEEDED -> onModelQuotaExceededTooltip(displayModel, keyNumber)
            else -> {}
        }
        return nextModel != null
    }

    open suspend fun sendPrompt(
        prompt: String,
        customConfig: GenerationConfig? = null,
        targetApiKey: String = apiKey
    ): String {
        val remoteCfg = remoteConfigProvider()
        val effectiveKey = targetApiKey.ifBlank { apiKey }
        val isServerPool = isServerPoolKey(effectiveKey)
        if (isServerPool && !remoteCfg.flags.serverPoolEnabled) {
            throw GeminiException(
                SummarizationErrorType.API_KEY_INVALID,
                "Server key pool is temporarily disabled. Please configure your own Gemini API key."
            )
        }

        val useGateway = isServerPool || enableProxy
        val activeModel = getModelForKey(effectiveKey)
        val llmParams = remoteCfg.effectiveLlmParams(activeModel)
        val maxRetries = llmParams.maxRetries

        val limiter = rateLimiters.getOrPut(effectiveKey) {
            SmartRateLimiter(
                minIntervalMs = llmParams.minIntervalMs,
                penaltyMs = llmParams.rateLimitPenaltyMs
            )
        }.apply {
            minIntervalMs = llmParams.minIntervalMs
            penaltyMs = llmParams.rateLimitPenaltyMs
        }

        val httpClient = if (httpPostExecutor == null) getHttpClient(llmParams.readTimeoutSec) else null

        val targetUrl = if (useGateway) {
            val gatewayBase = GatewayAuthManager.normalizeGatewayBaseUrl(MewsRepository.GATEWAY_ADDRESS)
            if (gatewayBase.isBlank()) {
                throw GeminiException(SummarizationErrorType.NO_NETWORK, "Gateway address is not configured")
            }
            "$gatewayBase/v1/gemini/$activeModel"
        } else {
            URL_TEMPLATE.replace("%MODEL%", activeModel)
        }

        val requestHeaders = buildMap {
            put("Content-Type", "application/json")
            put("Accept", "application/json")
            if (!isServerPool) {
                put("x-goog-api-key", effectiveKey)
            }
        }

        val activeThinkingLevel = if (isServerPool || !MewsRepository.isInitialized) {
            llmParams.thinkingLevel
        } else {
            try {
                MewsRepository.getThinkingLevelForModel(activeModel) ?: llmParams.thinkingLevel
            } catch (_: Exception) {
                llmParams.thinkingLevel
            }
        }

        val modelFailureThreshold = maxRetries.coerceAtLeast(1)

        val requestedThinkingConfig = if (customConfig != null || activeModel in thinkingUnsupportedModels) {
            null
        } else {
            resolveThinkingConfig(activeThinkingLevel)
        }

        val initialThinkingConfig = if (requestedThinkingConfig != null) {
            val rejectedForModel = rejectedThinkingConfigsByModel[activeModel].orEmpty()
            if (requestedThinkingConfig in rejectedForModel) {
                val fallback = nextFallbackThinkingConfig(
                    requested = requestedThinkingConfig,
                    supportedLevels = llmParams.supportedThinkingLevels,
                    tried = rejectedForModel + requestedThinkingConfig
                )
                if (fallback == null) {
                    recordKeyModelFailure(
                        targetKey = effectiveKey,
                        modelId = activeModel,
                        threshold = modelFailureThreshold,
                        reason = SummarizationErrorType.UNKNOWN_ERROR,
                        immediateBan = true
                    )
                    throw GeminiException(
                        SummarizationErrorType.UNKNOWN_ERROR,
                        "All allowed thinking levels rejected for $activeModel"
                    )
                }
                fallback
            } else {
                requestedThinkingConfig
            }
        } else {
            null
        }

        var currentConfig = customConfig ?: GenerationConfig(
            temperature = llmParams.temperature,
            maxOutputTokens = llmParams.maxOutputTokens,
            responseMimeType = "application/json",
            thinkingConfig = initialThinkingConfig
        )

        fun encodeRequestBody(config: GenerationConfig): String {
            val requestBodyObj = GeminiRequest(
                contents = listOf(ContentInput(parts = listOf(PartInput(prompt)))),
                generationConfig = config
            )
            return try {
                jsonParser.encodeToString(requestBodyObj)
            } catch (e: Exception) {
                throw GeminiException(
                    SummarizationErrorType.JSON_PARSING_FAILED,
                    "Request serialization failed: ${e.message}"
                )
            }
        }

        var requestBodyString = encodeRequestBody(currentConfig)
        val triedThinkingConfigs = mutableSetOf(currentConfig.thinkingConfig)
        logD(
            "Sending prompt to model=$activeModel requestedThinking=$activeThinkingLevel effectiveThinkingConfig=${currentConfig.thinkingConfig}"
        )

        var attempt = 0
        var lastException: Exception? = null

        while (attempt <= maxRetries) {
            if (isModelUnavailableForKey(effectiveKey, activeModel)) {
                val tripReason = tripReasonsByKeyModel[effectiveKey to activeModel] ?: SummarizationErrorType.HIGH_DEMAND
                throw GeminiException(
                    tripReason,
                    "Model $activeModel is unavailable for this key in this update cycle"
                )
            }
            try {
                limiter.waitIfNeeded()

                val response = httpPostExecutor?.invoke(
                    llmParams.readTimeoutSec,
                    targetUrl,
                    requestBodyString,
                    requestHeaders
                ) ?: httpClient!!.post(
                    url = targetUrl,
                    body = requestBodyString,
                    headers = requestHeaders
                )

                val responseString = response.body
                val responseStatus = response.status

                if (responseStatus != 200) {
                    when (responseStatus) {
                        0 -> {
                            val networkError = response.error
                            if (networkError is CancellationException) throw networkError
                            lastException = networkError
                            if (networkError is java.net.SocketTimeoutException) {
                                val (failures, tripped) = recordKeyModelFailure(
                                    targetKey = effectiveKey,
                                    modelId = activeModel,
                                    threshold = modelFailureThreshold,
                                    reason = SummarizationErrorType.NETWORK_TIMEOUT
                                )
                                logW(
                                    "SocketTimeoutException from $activeModel (attempt $attempt/$maxRetries, modelFailures $failures/$modelFailureThreshold, tripped=$tripped)"
                                )
                                if (tripped || attempt >= maxRetries) {
                                    throw GeminiException(
                                        SummarizationErrorType.NETWORK_TIMEOUT,
                                        "Network timeout during Gemini call: ${networkError.message}"
                                    )
                                }
                                attempt++
                                delay(1000L.milliseconds)
                                continue
                            }
                            if (attempt >= maxRetries) {
                                throw GeminiException(
                                    SummarizationErrorType.NO_NETWORK,
                                    networkError?.message ?: "Network error during Gemini call"
                                )
                            }
                            attempt++
                            delay(1000L.milliseconds)
                            continue
                        }
                        429 -> {
                            logW("HTTP 429 from $activeModel (attempt $attempt/$maxRetries): ${responseString.take(500)}")
                            try {
                                handle429Error(responseString, attempt, maxRetries, llmParams.rateLimitPenaltyMs, limiter)
                            } catch (e: GeminiException) {
                                recordFailureReason(effectiveKey, activeModel, e.errorType)
                                throw e
                            }
                            attempt++
                            continue
                        }
                        401, 403 -> {
                            if (isServerPool) {
                                throw GeminiException(
                                    SummarizationErrorType.UNKNOWN_ERROR,
                                    "Gateway/Pool HTTP $responseStatus: ${responseString.take(200)}",
                                    abortWave = true
                                )
                            } else {
                                throw GeminiException(
                                    SummarizationErrorType.API_KEY_INVALID,
                                    "HTTP $responseStatus: ${responseString.take(200)}"
                                )
                            }
                        }
                        400 -> {
                            logW("HTTP 400 from $activeModel (thinkingConfig=${currentConfig.thinkingConfig}): ${responseString.take(500)}")
                            val failedThinking = currentConfig.thinkingConfig
                            if (customConfig == null &&
                                failedThinking != null &&
                                isThinkingConfigError(responseString)
                            ) {
                                if (
                                    isThinkingFieldUnsupportedError(responseString) ||
                                    (failedThinking.thinkingBudget == null &&
                                        isThinkingConfigUnsupportedError(responseString))
                                ) {
                                    thinkingUnsupportedModels.add(activeModel)
                                    if (triedThinkingConfigs.add(null)) {
                                        logW(
                                            "ThinkingConfig $failedThinking unsupported by $activeModel; retrying without thinkingConfig"
                                        )
                                        currentConfig = currentConfig.copy(thinkingConfig = null)
                                        requestBodyString = encodeRequestBody(currentConfig)
                                        continue
                                    }
                                } else {
                                    val rejectedForModel = rejectedThinkingConfigsByModel
                                        .computeIfAbsent(activeModel) { ConcurrentHashMap.newKeySet() }
                                    rejectedForModel.add(failedThinking)
                                    val fallbackThinking = nextFallbackThinkingConfig(
                                        requested = requestedThinkingConfig ?: failedThinking,
                                        supportedLevels = llmParams.supportedThinkingLevels,
                                        tried = triedThinkingConfigs + rejectedForModel
                                    )
                                    if (fallbackThinking != null && triedThinkingConfigs.add(fallbackThinking)) {
                                        logW(
                                            "ThinkingConfig $failedThinking rejected by $activeModel; retrying with fallback=$fallbackThinking"
                                        )
                                        currentConfig = currentConfig.copy(thinkingConfig = fallbackThinking)
                                        requestBodyString = encodeRequestBody(currentConfig)
                                        continue
                                    }
                                    logW(
                                        "All allowed thinking fallbacks exhausted for $activeModel (requested=$activeThinkingLevel); switching key #${resolveKeyNumber(effectiveKey) ?: 1} to fallback model"
                                    )
                                    recordKeyModelFailure(
                                        targetKey = effectiveKey,
                                        modelId = activeModel,
                                        threshold = modelFailureThreshold,
                                        reason = SummarizationErrorType.UNKNOWN_ERROR,
                                        immediateBan = true
                                    )
                                    throw GeminiException(
                                        SummarizationErrorType.UNKNOWN_ERROR,
                                        "HTTP 400: Thinking level unsupported on $activeModel: ${responseString.take(200)}"
                                    )
                                }
                            }
                            throw GeminiException(
                                SummarizationErrorType.UNKNOWN_ERROR,
                                "HTTP 400: ${responseString.take(200).ifBlank { "Content too large or malformed request" }}",
                                abortWave = isGeoBlockedError(responseString)
                            )
                        }
                        404 -> {
                            logW("HTTP 404 from $activeModel (model unavailable): ${responseString.take(500)}")
                            recordKeyModelFailure(
                                targetKey = effectiveKey,
                                modelId = activeModel,
                                threshold = modelFailureThreshold,
                                reason = SummarizationErrorType.UNKNOWN_ERROR,
                                immediateBan = true
                            )
                            throw GeminiException(
                                SummarizationErrorType.UNKNOWN_ERROR,
                                "HTTP 404: ${responseString.take(200).ifBlank { "Model not found" }}"
                            )
                        }
                        504 -> {
                            val (failures, tripped) = recordKeyModelFailure(
                                targetKey = effectiveKey,
                                modelId = activeModel,
                                threshold = modelFailureThreshold,
                                reason = SummarizationErrorType.NETWORK_TIMEOUT
                            )
                            logW(
                                "HTTP 504 from $activeModel (attempt $attempt/$maxRetries, modelFailures $failures/$modelFailureThreshold, tripped=$tripped): ${responseString.take(500)}"
                            )
                            if (tripped || attempt >= maxRetries) {
                                throw GeminiException(
                                    SummarizationErrorType.NETWORK_TIMEOUT,
                                    "HTTP 504: ${responseString.take(200).ifBlank { "Gateway timeout" }}"
                                )
                            }
                            attempt++
                            delay(1000L.milliseconds)
                            continue
                        }
                        else -> {
                            logW(
                                "HTTP $responseStatus from $activeModel (attempt $attempt/$maxRetries, thinkingConfig=${currentConfig.thinkingConfig}): ${responseString.take(500)}"
                            )
                            val isHighDemand = isHighDemandError(responseStatus, responseString)
                            if (responseStatus == 502 || responseStatus == 503) {
                                val failureReason = when {
                                    isHighDemand -> SummarizationErrorType.HIGH_DEMAND
                                    responseStatus == 502 -> SummarizationErrorType.NETWORK_TIMEOUT
                                    else -> SummarizationErrorType.UNKNOWN_ERROR
                                }
                                val (failures, tripped) = recordKeyModelFailure(
                                    targetKey = effectiveKey,
                                    modelId = activeModel,
                                    threshold = modelFailureThreshold,
                                    reason = failureReason
                                )
                                logW(
                                    "HTTP $responseStatus error $failures/$modelFailureThreshold for model=$activeModel (highDemand=$isHighDemand, tripped=$tripped)"
                                )
                                if (tripped) {
                                    throw GeminiException(
                                        failureReason,
                                        "HTTP $responseStatus ($failures/$modelFailureThreshold failures): ${responseString.take(200)}"
                                    )
                                }
                            }
                            val isTransient = responseStatus == 408 || responseStatus in 500..599
                            if (!isTransient || attempt >= maxRetries) {
                                val errorType = when {
                                    isHighDemand -> SummarizationErrorType.HIGH_DEMAND
                                    responseStatus == 502 -> SummarizationErrorType.NETWORK_TIMEOUT
                                    else -> SummarizationErrorType.UNKNOWN_ERROR
                                }
                                throw GeminiException(
                                    errorType,
                                    "HTTP $responseStatus: ${responseString.take(200)}"
                                )
                            }
                            attempt++
                            delay(2000L.milliseconds)
                            continue
                        }
                    }
                }

                val geminiResponse = try {
                    jsonParser.decodeFromString<GeminiResponse>(responseString)
                } catch (e: Exception) {
                    throw GeminiException(SummarizationErrorType.JSON_PARSING_FAILED, "Response deserialization failed: ${e.message}")
                }

                if (geminiResponse.error != null) {
                    val msg = geminiResponse.error.message ?: ""

                    if (isDailyQuotaError(msg) || isDailyQuotaError(responseString)) {
                        throw GeminiException(SummarizationErrorType.QUOTA_EXCEEDED, msg)
                    }

                    if (geminiResponse.error.code == 429 || msg.contains("quota", true)) {
                        handle429Error(responseString.ifBlank { msg }, attempt, maxRetries, llmParams.rateLimitPenaltyMs, limiter)
                        attempt++
                        continue
                    }

                    if (msg.contains("key", true) || geminiResponse.error.code == 400) {
                        throw GeminiException(SummarizationErrorType.API_KEY_INVALID, msg)
                    }

                    if (attempt >= maxRetries) throw GeminiException(SummarizationErrorType.UNKNOWN_ERROR, msg)
                    attempt++
                    delay(5000L.milliseconds)
                    continue
                }

                if (geminiResponse.promptFeedback?.blockReason != null) {
                    val reason = geminiResponse.promptFeedback.blockReason
                    throw GeminiException(SummarizationErrorType.CONTENT_BLOCKED, "Content blocked due to: $reason")
                }

                val resultText = geminiResponse.candidates?.takeIf { it.isNotEmpty() }
                    ?.flatMap { it.content?.parts ?: emptyList() }
                    ?.filter { it.thought != true }
                    ?.mapNotNull { it.text?.takeIf { t -> t.isNotBlank() } }
                    ?.joinToString("\n")

                if (resultText.isNullOrBlank()) {
                    throw GeminiException(SummarizationErrorType.EMPTY_ANSWER, "LLM returned empty or null answer")
                }
                recordKeyModelSuccess(effectiveKey, activeModel)
                return resultText

            } catch (e: GeminiException) {
                throw e
            } catch (e: TimeoutCancellationException) {
                throw GeminiException(
                    SummarizationErrorType.NETWORK_TIMEOUT,
                    "Network timeout during Gemini call: ${e.message}"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
                attempt++
                if (attempt <= maxRetries) delay(1000L.milliseconds)
            }
        }

        val errorMsg = lastException?.message ?: "Unknown connection error"
        throw GeminiException(SummarizationErrorType.NO_NETWORK, errorMsg)
    }


    private suspend fun handle429Error(
        responseString: String,
        attempt: Int,
        maxRetries: Int,
        basePenaltyMs: Long,
        limiter: SmartRateLimiter
    ) {
        if (isDailyQuotaError(responseString)) {
            throw GeminiException(
                SummarizationErrorType.QUOTA_EXCEEDED,
                "Daily/zero quota limit reached: ${responseString.take(200)}"
            )
        }

        if (attempt >= maxRetries) {
            throw GeminiException(
                SummarizationErrorType.QUOTA_EXCEEDED,
                "Rate/quota limit exceeded after ${attempt + 1} attempts: ${responseString.take(200)}"
            )
        }

        val waitTime = extractRetryTimeMs(responseString)
        if (waitTime > MAX_429_RETRY_WAIT_MS) {
            throw GeminiException(
                SummarizationErrorType.QUOTA_EXCEEDED,
                "Quota retry delay too long (${waitTime}ms): ${responseString.take(200)}"
            )
        }

        limiter.penalize()

        val delayMs = if (waitTime > 0) {
            waitTime + 1000L
        } else {
            val exponentialMultiplier = 2.0.pow(attempt.toDouble()).toLong()
            (basePenaltyMs * exponentialMultiplier).coerceAtMost(MAX_429_RETRY_WAIT_MS)
        }
        delay(delayMs.milliseconds)
    }

    fun safeParseJsonArray(str: String): Pair<JSONArray, Boolean> = Companion.safeParseJsonArray(str)

    fun safeParseJsonObject(str: String): JSONObject? = Companion.safeParseJsonObject(str)

    companion object {
        private const val MAX_429_RETRY_WAIT_MS = 65_000L
        private val ZERO_LIMIT_REGEX = Regex(
            """\blimit\s*:\s*0\b|"quotavalue"\s*:\s*"?0"?""",
            RegexOption.IGNORE_CASE
        )
        private val RETRY_DELAY_REGEX = Regex(
            """(?:retry\s+in|retrydelay["']?\s*:\s*["']?)\s*(\d+(?:\.\d+)?)s\b""",
            RegexOption.IGNORE_CASE
        )
        private val FALLBACK_SECONDS_REGEX = Regex("""\b(\d+(?:\.\d+)?)s\b""")

        internal fun isHighDemandError(status: Int, responseBody: String): Boolean {
            return status == 503 && (responseBody.contains("high demand", ignoreCase = true) ||
                    responseBody.contains("overloaded", ignoreCase = true))
        }

        internal fun isDailyQuotaError(responseBody: String): Boolean {
            if (responseBody.isBlank()) return false
            val lower = responseBody.lowercase()
            if (lower.contains("per day") ||
                lower.contains("perday") ||
                lower.contains("per_day") ||
                lower.contains("daily limit") ||
                lower.contains("daily quota")
            ) {
                return true
            }
            return ZERO_LIMIT_REGEX.containsMatchIn(lower)
        }

        internal fun extractRetryTimeMs(message: String): Long {
            val match = RETRY_DELAY_REGEX.find(message) ?: FALLBACK_SECONDS_REGEX.find(message)
            return match?.groupValues?.get(1)?.let { numStr ->
                try {
                    (numStr.toDouble() * 1000).toLong().coerceAtLeast(0L)
                } catch (_: Exception) {
                    0L
                }
            } ?: 0L
        }

        private fun resolveModelDisplayName(
            modelId: String,
            remoteConfig: RemoteConfig = RemoteConfigManager.current
        ): String {
            return remoteConfig.models
                .firstOrNull { it.id == modelId }
                ?.displayName
                ?.takeIf { it.isNotBlank() }
                ?: GeminiModelOption.entries.firstOrNull { it.apiModelName == modelId }?.displayedName
                ?: modelId
        }

        internal fun isGeoBlockedError(responseBody: String): Boolean {
            if (responseBody.isBlank()) return false
            val lower = responseBody.lowercase()
            return lower.contains("location is not supported") ||
                lower.contains("user location is not supported")
        }

        fun safeParseJsonArray(str: String): Pair<JSONArray, Boolean> {
            val len = str.length
            var cursor = 0

            while (cursor < len) {
                val start = str.indexOf('[', cursor)
                if (start == -1) break

                val end = findMatchingCloseBracket(str, start)

                if (end != -1) {
                    val candidate = str.substring(start, end + 1)
                    try {
                        val json = JSONArray(candidate)
                        return Pair(json, candidate.length != str.length)
                    } catch (_: JSONException) {
                    }
                }
                cursor = start + 1
            }

            return Pair(JSONArray(), true)
        }

        fun safeParseJsonObject(str: String): JSONObject? {
            val len = str.length
            var cursor = 0

            while (cursor < len) {
                val start = str.indexOf('{', cursor)
                if (start == -1) break

                val end = findMatchingCloseBracket(str, start, '{', '}')

                if (end != -1) {
                    val candidate = str.substring(start, end + 1)
                    try {
                        return JSONObject(candidate)
                    } catch (_: JSONException) {
                    }
                }
                cursor = start + 1
            }
            return null
        }

        private fun findMatchingCloseBracket(str: String, start: Int, openChar: Char = '[', closeChar: Char = ']'): Int {
            var balance = 0
            var inString = false
            var isEscaped = false

            for (i in start until str.length) {
                val c = str[i]
                if (isEscaped) {
                    isEscaped = false
                    continue
                }
                if (c == '\\') {
                    isEscaped = true
                    continue
                }
                if (c == '"') {
                    inString = !inString
                    continue
                }
                if (!inString) {
                    if (c == openChar) {
                        balance++
                    } else if (c == closeChar) {
                        balance--
                        if (balance == 0) return i
                    }
                }
            }
            return -1
        }
        private val DEFAULT_THINKING_SCALE = listOf("off", "minimal", "low", "medium", "high", "xhigh")

        internal fun resolveThinkingConfig(level: String?): ThinkingConfig? {
            val normalized = level?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return when (normalized) {
                "off" -> ThinkingConfig(thinkingBudget = 0)
                "none", "disabled" -> null
                else -> ThinkingConfig(thinkingLevel = normalized.uppercase())
            }
        }

        internal fun isThinkingConfigError(responseBody: String): Boolean {
            if (responseBody.isBlank()) return false
            val lower = responseBody.lowercase()
            return lower.contains("thinking_level") ||
                lower.contains("thinkinglevel") ||
                lower.contains("thinking_config") ||
                lower.contains("thinkingconfig") ||
                lower.contains("thinking_budget") ||
                lower.contains("thinkingbudget") ||
                lower.contains("thinking level") ||
                lower.contains("thinking budget") ||
                lower.contains("thinking is not supported") ||
                lower.contains("does not support thinking") ||
                lower.contains("thinking mode is not enabled")
        }

        internal fun isThinkingFieldUnsupportedError(responseBody: String): Boolean {
            if (!isThinkingConfigError(responseBody)) return false
            val lower = responseBody.lowercase()
            return lower.contains("unknown name") ||
                lower.contains("cannot find field") ||
                lower.contains("unrecognized") ||
                lower.contains("thinking is not supported") ||
                lower.contains("does not support thinking") ||
                lower.contains("unsupported field")
        }

        internal fun isThinkingConfigUnsupportedError(responseBody: String): Boolean {
            if (!isThinkingConfigError(responseBody)) return false
            val lower = responseBody.lowercase()
            return isThinkingFieldUnsupportedError(responseBody) ||
                lower.contains("thinking mode is not enabled") ||
                lower.contains("not supported for this model")
        }

        internal fun nextFallbackThinkingConfig(
            requested: ThinkingConfig?,
            supportedLevels: List<String> = emptyList(),
            tried: Set<ThinkingConfig?> = emptySet()
        ): ThinkingConfig? {
            if (requested == null) return null
            val requestedLevel = when {
                requested.thinkingBudget == 0 -> "off"
                else -> requested.thinkingLevel?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            } ?: return null

            val scale = supportedLevels
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
                .ifEmpty { DEFAULT_THINKING_SCALE }

            val selectedIdx = scale.indexOf(requestedLevel)
            val candidateLevels = buildList {
                if (selectedIdx >= 0) {
                    for (i in (selectedIdx - 1) downTo 0) {
                        add(scale[i])
                    }
                    if (selectedIdx + 1 < scale.size) {
                        add(scale[selectedIdx + 1])
                    }
                } else {
                    val reqRank = DEFAULT_THINKING_SCALE.indexOf(requestedLevel)
                    if (reqRank >= 0) {
                        val rankedScale = scale.map { lvl -> lvl to DEFAULT_THINKING_SCALE.indexOf(lvl) }
                        val lower = rankedScale
                            .filter { (_, rank) -> rank in 0 until reqRank }
                            .sortedByDescending { it.second }
                            .map { it.first }
                        addAll(lower)
                        val nextHigher = rankedScale
                            .filter { (_, rank) -> rank > reqRank }
                            .minByOrNull { it.second }
                            ?.first
                        if (nextHigher != null) add(nextHigher)
                    }
                }
            }

            for (candidate in candidateLevels) {
                val config = resolveThinkingConfig(candidate) ?: continue
                if (config != requested && config !in tried) {
                    return config
                }
            }
            return null
        }
    }

    override fun close() {
        httpClientsByTimeout.values.forEach {
            try { it.close() } catch (_: Exception) {}
        }
        httpClientsByTimeout.clear()
    }

    @Serializable
    data class GeminiRequest(
        val contents: List<ContentInput>,
        val generationConfig: GenerationConfig? = null
    )

    @Serializable
    data class ThinkingConfig(
        val thinkingLevel: String? = null,
        val thinkingBudget: Int? = null
    )

    @Serializable
    data class GenerationConfig(
        val temperature: Double = 0.5,
        val maxOutputTokens: Int? = null,
        val responseMimeType: String? = null,
        val thinkingConfig: ThinkingConfig? = null
    )

    @Serializable
    data class ContentInput(val parts: List<PartInput>)

    @Serializable
    data class PartInput(val text: String)

    @Serializable
    data class GeminiResponse(
        val candidates: List<Candidate>? = null,
        val error: GeminiError? = null,
        val promptFeedback: PromptFeedback? = null
    )

    @Serializable
    data class GeminiError(
        val code: Int? = null,
        val message: String? = null,
        val status: String? = null
    )

    @Serializable
    data class PromptFeedback(val blockReason: String? = null)

    @Serializable
    data class Candidate(
        val content: Content?,
        val finishReason: String? = null
    )

    @Serializable
    data class Content(val parts: List<Part> = emptyList())

    @Serializable
    data class Part(
        val text: String? = null,
        val thought: Boolean? = null
    )
}

suspend fun validateGeminiKey(apiKey: String, enableProxy: Boolean): Boolean {
    return withContext(Dispatchers.IO) {
        val client = SharedHttpClient.createInstance()
        try {
            suspend fun validateViaGateway(): Boolean {
                val gatewayBase = GatewayAuthManager.normalizeGatewayBaseUrl(MewsRepository.GATEWAY_ADDRESS)
                if (gatewayBase.isBlank()) return false
                val res = client.get(
                    url = "$gatewayBase/v1/gemini/validate",
                    headers = mapOf(
                        "x-goog-api-key" to apiKey,
                        "Accept" to "application/json"
                    )
                )
                return res.status == 200
            }

            if (enableProxy) {
                return@withContext validateViaGateway()
            }

            val directRes = client.get(
                url = "https://generativelanguage.googleapis.com/v1beta/models",
                headers = mapOf(
                    "x-goog-api-key" to apiKey,
                    "Accept" to "application/json"
                )
            )
            if (directRes.status == 200) return@withContext true

            val isGeoOrNetworkIssue = directRes.status == 0 ||
                directRes.body.contains("location", ignoreCase = true)
            if (isGeoOrNetworkIssue) {
                return@withContext validateViaGateway()
            }
            false
        } catch (e: Exception) {
            Log.e("LLMClientValidation", "Validation failed: ${e.message}")
            false
        } finally {
            client.close()
        }
    }
}
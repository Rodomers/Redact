package com.rds.mews.core.summarizer

import android.util.Log
import com.rds.mews.core.SharedHttpClient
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
import java.util.concurrent.atomic.AtomicInteger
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

class LLMClient(
    val apiKey: String = "",
    val MODEL: String = MewsRepository.defaultModelOption.id,
    private val URL_TEMPLATE: String = "https://generativelanguage.googleapis.com/v1beta/models/%MODEL%:generateContent",
    private val enableProxy: Boolean = false
) : Closeable {
    var currentModelApiName = MODEL.ifBlank { MewsRepository.defaultModelOption.id }
    var currentUrl = URL_TEMPLATE.replace("%MODEL%", currentModelApiName)

    private val rateLimiters = ConcurrentHashMap<String, SmartRateLimiter>()
    private val keyModels = ConcurrentHashMap<String, String>()
    private val exhaustedKeys = ConcurrentHashMap.newKeySet<String>()
    private val unavailableModels = ConcurrentHashMap.newKeySet<String>()
    private val highDemandFailuresByModel = ConcurrentHashMap<String, AtomicInteger>()
    private val thinkingUnsupportedModels = ConcurrentHashMap.newKeySet<String>()
    private val rejectedThinkingConfigsByModel = ConcurrentHashMap<String, MutableSet<ThinkingConfig>>()

    private val httpClientsByTimeout = ConcurrentHashMap<Long, SharedHttpClient.JdkClient>()
    private val jsonParser = SharedHttpClient.jsonParser
    private val TAG = "LLMClient"

    private fun getHttpClient(readTimeoutSec: Long): SharedHttpClient.JdkClient {
        return httpClientsByTimeout.computeIfAbsent(readTimeoutSec) { timeout ->
            SharedHttpClient.createInstance(readTimeoutSeconds = timeout)
        }
    }

    fun getAvailableKeys(): List<String> {
        val repoKeys = try {
            MewsRepository.userApiKeys.value
        } catch (_: Exception) {
            emptyList()
        }
        val baseKeys = repoKeys.ifEmpty {
            listOf(apiKey.ifBlank { MewsRepository.DEFAULT_GEMINI_API_KEY })
        }
        return baseKeys.filter { it.isNotBlank() && !exhaustedKeys.contains(it) }
    }

    fun markKeyExhausted(targetKey: String) {
        exhaustedKeys.add(targetKey)
    }

    private fun isServerPoolKey(targetKey: String): Boolean {
        return targetKey.isBlank() || targetKey == MewsRepository.DEFAULT_GEMINI_API_KEY
    }

    fun getModelForKey(targetKey: String): String {
        val effectiveKey = targetKey.ifBlank { apiKey }
        if (isServerPoolKey(effectiveKey)) {
            return RemoteConfigManager.current.defaultModelOption().id
        }
        return keyModels.getOrPut(effectiveKey) { currentModelApiName }
    }

    fun switchToFallbackModel(targetKey: String = apiKey): Boolean {
        val effectiveKey = targetKey.ifBlank { apiKey }
        if (isServerPoolKey(effectiveKey)) {
            return false
        }

        val models = RemoteConfigManager.current.fallbackModelIds()
        val activeModel = getModelForKey(effectiveKey)
        val currentIndex = models.indexOfFirst { it == activeModel }

        val nextModel = when {
            currentIndex > 0 -> {
                ((currentIndex - 1) downTo 0)
                    .map { models[it] }
                    .firstOrNull { it !in unavailableModels }
            }
            currentIndex == -1 && models.isNotEmpty() -> {
                models.firstOrNull { it !in unavailableModels }
            }
            else -> null
        }

        if (nextModel != null) {
            Log.i(TAG, "Switching model from $activeModel to $nextModel")
            keyModels[effectiveKey] = nextModel
            if (effectiveKey == apiKey) {
                currentModelApiName = nextModel
                currentUrl = URL_TEMPLATE.replace("%MODEL%", currentModelApiName)
            }
            return true
        }
        return false
    }

    suspend fun sendPrompt(
        prompt: String,
        customConfig: GenerationConfig? = null,
        targetApiKey: String = apiKey
    ): String {
        val remoteCfg = RemoteConfigManager.current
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

        val httpClient = getHttpClient(llmParams.readTimeoutSec)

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

        val activeThinkingLevel = if (isServerPool) {
            llmParams.thinkingLevel
        } else {
            try {
                MewsRepository.getThinkingLevelForModel(activeModel)
            } catch (_: Exception) {
                llmParams.thinkingLevel
            }
        }

        val initialThinkingConfig = if (customConfig != null || activeModel in thinkingUnsupportedModels) {
            null
        } else {
            val requested = resolveThinkingConfig(activeThinkingLevel)
            val rejectedForModel = rejectedThinkingConfigsByModel[activeModel].orEmpty()
            if (requested != null && requested in rejectedForModel) {
                nextFallbackThinkingConfig(
                    failed = requested,
                    supportedLevels = llmParams.supportedThinkingLevels,
                    tried = rejectedForModel + requested
                )
            } else {
                requested
            }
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
        Log.d(
            TAG,
            "Sending prompt to model=$activeModel requestedThinking=$activeThinkingLevel effectiveThinkingConfig=${currentConfig.thinkingConfig}"
        )

        var attempt = 0
        var lastException: Exception? = null

        while (attempt <= maxRetries) {
            if (activeModel in unavailableModels) {
                throw GeminiException(
                    SummarizationErrorType.HIGH_DEMAND,
                    "Model $activeModel is temporarily unavailable due to high demand"
                )
            }
            try {
                limiter.waitIfNeeded()

                val response = httpClient.post(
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
                            if (attempt >= maxRetries) {
                                if (networkError is java.net.SocketTimeoutException) {
                                    throw GeminiException(
                                        SummarizationErrorType.NETWORK_TIMEOUT,
                                        "Network timeout during Gemini call: ${networkError.message}"
                                    )
                                }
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
                            Log.w(TAG, "HTTP 429 from $activeModel (attempt $attempt/$maxRetries): ${responseString.take(500)}")
                            handle429Error(responseString, attempt, maxRetries, llmParams.rateLimitPenaltyMs, limiter)
                            attempt++
                            continue
                        }
                        401, 403 -> {
                            if (isServerPool) {
                                throw GeminiException(
                                    SummarizationErrorType.UNKNOWN_ERROR,
                                    "Gateway/Pool HTTP $responseStatus: ${responseString.take(200)}"
                                )
                            } else {
                                throw GeminiException(
                                    SummarizationErrorType.API_KEY_INVALID,
                                    "HTTP $responseStatus: ${responseString.take(200)}"
                                )
                            }
                        }
                        400 -> {
                            Log.w(TAG, "HTTP 400 from $activeModel (thinkingConfig=${currentConfig.thinkingConfig}): ${responseString.take(500)}")
                            val failedThinking = currentConfig.thinkingConfig
                            if (customConfig == null &&
                                failedThinking != null &&
                                isThinkingConfigError(responseString)
                            ) {
                                val fallbackThinking = if (isThinkingConfigUnsupportedError(responseString)) {
                                    thinkingUnsupportedModels.add(activeModel)
                                    null
                                } else {
                                    val rejectedForModel = rejectedThinkingConfigsByModel
                                        .computeIfAbsent(activeModel) { ConcurrentHashMap.newKeySet() }
                                    rejectedForModel.add(failedThinking)
                                    nextFallbackThinkingConfig(
                                        failed = failedThinking,
                                        supportedLevels = llmParams.supportedThinkingLevels,
                                        tried = triedThinkingConfigs + rejectedForModel
                                    )
                                }
                                if (triedThinkingConfigs.add(fallbackThinking)) {
                                    Log.w(
                                        TAG,
                                        "ThinkingConfig $failedThinking rejected by $activeModel; retrying with fallback=$fallbackThinking"
                                    )
                                    currentConfig = currentConfig.copy(thinkingConfig = fallbackThinking)
                                    requestBodyString = encodeRequestBody(currentConfig)
                                    continue
                                }
                            }
                            throw GeminiException(
                                SummarizationErrorType.UNKNOWN_ERROR,
                                "HTTP 400: ${responseString.take(200).ifBlank { "Content too large or malformed request" }}"
                            )
                        }
                        else -> {
                            Log.w(
                                TAG,
                                "HTTP $responseStatus from $activeModel (attempt $attempt/$maxRetries, thinkingConfig=${currentConfig.thinkingConfig}): ${responseString.take(500)}"
                            )
                            val isHighDemand = isHighDemandError(responseStatus, responseString)
                            if (isHighDemand) {
                                val highDemandThreshold = maxRetries.coerceAtLeast(1)
                                val failures = highDemandFailuresByModel
                                    .computeIfAbsent(activeModel) { AtomicInteger(0) }
                                    .incrementAndGet()
                                Log.w(
                                    TAG,
                                    "High demand error $failures/$highDemandThreshold for model=$activeModel"
                                )
                                if (failures >= highDemandThreshold || activeModel in unavailableModels) {
                                    if (unavailableModels.add(activeModel)) {
                                        val displayModel = resolveModelDisplayName(activeModel)
                                        try {
                                            if (MewsRepository.isInitialized) {
                                                MewsRepository.setTooltipState(
                                                    TooltipOptions.ModelHighDemand(displayModel)
                                                )
                                            }
                                        } catch (_: Exception) {
                                        }
                                    }
                                    throw GeminiException(
                                        SummarizationErrorType.HIGH_DEMAND,
                                        "HTTP 503 high demand ($failures failures): ${responseString.take(200)}"
                                    )
                                }
                            }
                            val isTransient = responseStatus == 408 || responseStatus in 500..599
                            if (!isTransient || attempt >= maxRetries) {
                                throw GeminiException(
                                    if (isHighDemand) SummarizationErrorType.HIGH_DEMAND else SummarizationErrorType.UNKNOWN_ERROR,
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

                    if (msg.contains("Requests per day", true) || msg.contains("RequestsPerDay", true) || msg.contains("FreeTier", true)) {
                        throw GeminiException(SummarizationErrorType.QUOTA_EXCEEDED, msg)
                    }

                    if (geminiResponse.error.code == 429 || msg.contains("quota", true)) {
                        handle429Error(msg, attempt, maxRetries, llmParams.rateLimitPenaltyMs, limiter)
                        attempt++
                        continue
                    }

                    if (msg.contains("key", true) || geminiResponse.error.code == 400) {
                        throw GeminiException(SummarizationErrorType.API_KEY_INVALID, msg)
                    }

                    attempt++
                    if (attempt > maxRetries) throw GeminiException(SummarizationErrorType.UNKNOWN_ERROR, msg)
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
                highDemandFailuresByModel[activeModel]?.set(0)
                return resultText

            } catch (e: GeminiException) {
                throw e
            } catch (_: TimeoutCancellationException) {
                throw GeminiException(SummarizationErrorType.NETWORK_TIMEOUT, "Network timeout during Gemini call")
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
        limiter.penalize()

        val waitTime = extractRetryTime(responseString)

        if (waitTime > 0) {
            delay((waitTime + 1000L).milliseconds)
        } else {
            val exponentialMultiplier = 2.0.pow(attempt.toDouble()).toLong()
            val calcDelay = basePenaltyMs * exponentialMultiplier
            delay(calcDelay.milliseconds)
        }

        if (attempt > maxRetries) {
            throw GeminiException(SummarizationErrorType.QUOTA_EXCEEDED, "Daily quota limit reached (empirical timeout)")
        }
    }

    private fun extractRetryTime(message: String): Long {
        val regex = """(\d+(?:\.\d+)?)s""".toRegex()
        val match = regex.find(message)
        return match?.groupValues?.get(1)?.let { numStr ->
            try {
                val seconds = numStr.toDouble()
                (seconds * 1000).toLong()
            } catch (_: Exception) {
                0L
            }
        } ?: 0L
    }

    fun safeParseJsonArray(str: String): Pair<JSONArray, Boolean> = Companion.safeParseJsonArray(str)

    fun safeParseJsonObject(str: String): JSONObject? = Companion.safeParseJsonObject(str)

    companion object {
        internal fun isHighDemandError(status: Int, responseBody: String): Boolean {
            return status == 503 && (responseBody.contains("high demand", ignoreCase = true) ||
                    responseBody.contains("overloaded", ignoreCase = true))
        }

        private fun resolveModelDisplayName(modelId: String): String {
            return RemoteConfigManager.current.enabledModelOptions()
                .firstOrNull { it.id == modelId }?.displayName
                ?: GeminiModelOption.entries.firstOrNull { it.apiModelName == modelId }?.displayedName
                ?: modelId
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
        private val THINKING_LEVEL_DESC = listOf("XHIGH", "HIGH", "MEDIUM", "LOW", "MINIMAL")

        internal fun resolveThinkingConfig(level: String?): ThinkingConfig? {
            val normalized = level?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return when (normalized) {
                "off", "none", "disabled" -> null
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

        internal fun isThinkingConfigUnsupportedError(responseBody: String): Boolean {
            if (!isThinkingConfigError(responseBody)) return false
            val lower = responseBody.lowercase()
            return lower.contains("unknown name") ||
                lower.contains("cannot find field") ||
                lower.contains("unrecognized") ||
                lower.contains("thinking is not supported") ||
                lower.contains("does not support thinking") ||
                lower.contains("thinking mode is not enabled") ||
                lower.contains("not supported for this model") ||
                lower.contains("unsupported field")
        }

        internal fun nextFallbackThinkingConfig(
            failed: ThinkingConfig?,
            supportedLevels: List<String> = emptyList(),
            tried: Set<ThinkingConfig?> = emptySet()
        ): ThinkingConfig? {
            if (failed == null) return null
            val currentLevel = failed.thinkingLevel?.trim()?.uppercase()
            val candidates = buildList {
                val serverDesc = supportedLevels
                    .map { it.trim().uppercase() }
                    .filter { it.isNotEmpty() && it != "OFF" && it != "NONE" && it != "DISABLED" }
                    .distinct()
                    .sortedBy { lvl ->
                        val idx = THINKING_LEVEL_DESC.indexOf(lvl)
                        if (idx == -1) THINKING_LEVEL_DESC.size else idx
                    }

                val currentIdx = currentLevel?.let { THINKING_LEVEL_DESC.indexOf(it) } ?: -1
                if (currentIdx >= 0) {
                    addAll(serverDesc.filter { lvl ->
                        val idx = THINKING_LEVEL_DESC.indexOf(lvl)
                        idx > currentIdx
                    })
                    addAll(THINKING_LEVEL_DESC.drop(currentIdx + 1))
                } else {
                    addAll(serverDesc)
                    addAll(THINKING_LEVEL_DESC)
                }
                add("LOW")
            }.distinct()

            for (candidate in candidates) {
                val config = ThinkingConfig(thinkingLevel = candidate)
                if (config != failed && config !in tried) {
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
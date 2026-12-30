package com.rds.mews.core.summarizer

import com.rds.mews.core.config.RemoteConfigManager
import com.rds.mews.settings_manager.GeminiException
import com.rds.mews.settings_manager.SummarizationErrorType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield

class LLMExecutionManager(
    private val llmClient: LLMClient,
    private val batchController: BatchController
) {
    private data class PendingBatch<T>(val data: List<T>, val attemptsLeft: Int)

    suspend fun <T, R> execute(
        items: List<T>,
        idExtractor: (T) -> Any,
        textExtractor: (T) -> String,
        batchMode: BatchMode,
        promptBuilder: suspend (List<T>) -> String,
        responseParser: suspend (String, List<T>) -> R,
        onBatchSuccess: (suspend (processedBatch: List<T>, remainingItems: List<T>, result: R) -> Unit)? = null,
        onBatchFailure: (suspend (failedBatch: List<T>, error: GeminiException) -> Unit)? = null
    ): List<R> {
        if (items.isEmpty()) return emptyList()

        val results = mutableListOf<R>()
        val remainingItems = items.toMutableList()
        val stateMutex = Mutex()
        var lastFatalKeyException: GeminiException? = null

        while (remainingItems.isNotEmpty()) {
            val activeKeys = llmClient.getAvailableKeys()
            if (activeKeys.isEmpty()) {
                val fatalError = lastFatalKeyException
                    ?: llmClient.getLastExhaustionException()
                    ?: GeminiException(
                        SummarizationErrorType.QUOTA_EXCEEDED,
                        "All configured API keys exhausted or invalid"
                    )
                onBatchFailure?.invoke(remainingItems.toList(), fatalError)
                remainingItems.clear()
                throw fatalError
            }

            val primaryModelId = llmClient.getModelForKey(activeKeys.first())
            val isProbe = batchController.shouldProbe()

            val batches = batchController.buildBatches(
                items = remainingItems,
                modelId = primaryModelId,
                isProbeFlag = isProbe,
                textExtractor = textExtractor,
                batchMode = batchMode
            )

            if (batches.isEmpty()) break

            val queue = ArrayDeque<PendingBatch<T>>()
            batches.forEach { queue.addLast(PendingBatch(it, 3)) }

            var abortWaveException: GeminiException? = null
            var inFlightCount = 0
            var stateChanged = CompletableDeferred<Unit>()

            fun notifyStateChangedLocked() {
                val currentSignal = stateChanged
                stateChanged = CompletableDeferred()
                currentSignal.complete(Unit)
            }

            val refCharLength = RemoteConfigManager.current.summarizer.batchReferenceCharLength
            val splitRatio = RemoteConfigManager.current.summarizer.executionSplitRatio

            coroutineScope {
                for (workerKey in activeKeys) {
                    launch {
                        while (true) {
                            var acquiredBatch: PendingBatch<T>? = null
                            while (acquiredBatch == null) {
                                val waitSignal = stateMutex.withLock {
                                    when {
                                        abortWaveException != null -> return@launch
                                        queue.isNotEmpty() -> {
                                            acquiredBatch = queue.removeFirst()
                                            inFlightCount++
                                            null
                                        }
                                        inFlightCount == 0 -> return@launch
                                        else -> stateChanged
                                    }
                                }
                                waitSignal?.await()
                            }

                            val current = acquiredBatch
                            val batch = current.data
                            val workerModelId = llmClient.getModelForKey(workerKey)
                            val kSafeTokens = batch.firstOrNull()?.let { textExtractor(it).length > refCharLength } ?: false

                            try {
                                val prompt = promptBuilder(batch)
                                val response = llmClient.sendPrompt(prompt, targetApiKey = workerKey)
                                println("LLM Response:\n$response")
                                val parsedResult = responseParser(response, batch)

                                stateMutex.withLock {
                                    inFlightCount--
                                    results.add(parsedResult)
                                    batchController.onBatchSuccess(workerModelId, isProbe, batchMode, kSafeTokens)

                                    val processedIds = batch.map(idExtractor).toSet()
                                    remainingItems.removeAll { item -> idExtractor(item) in processedIds }

                                    onBatchSuccess?.invoke(batch, remainingItems.toList(), parsedResult)
                                    notifyStateChangedLocked()
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: GeminiException) {
                                val modelTripped = (
                                    e.errorType == SummarizationErrorType.NETWORK_TIMEOUT ||
                                        e.errorType == SummarizationErrorType.UNKNOWN_ERROR
                                    ) && llmClient.isModelUnavailableForKey(workerKey, workerModelId)
                                val isFatal = e.abortWave || modelTripped || e.errorType in listOf(
                                    SummarizationErrorType.QUOTA_EXCEEDED,
                                    SummarizationErrorType.HIGH_DEMAND,
                                    SummarizationErrorType.API_KEY_INVALID,
                                    SummarizationErrorType.NO_NETWORK,
                                    SummarizationErrorType.NO_NEWS_TO_ANALYZE,
                                    SummarizationErrorType.JOB_CANCELLED
                                )

                                if (isFatal) {
                                    when {
                                        !e.abortWave && (
                                            modelTripped ||
                                                e.errorType == SummarizationErrorType.QUOTA_EXCEEDED ||
                                                e.errorType == SummarizationErrorType.HIGH_DEMAND
                                            ) -> {
                                            val switched = stateMutex.withLock {
                                                inFlightCount--
                                                val didSwitch = llmClient.switchToFallbackModel(
                                                    workerKey,
                                                    e.errorType,
                                                    expectedModel = workerModelId
                                                )
                                                queue.addFirst(current)
                                                if (!didSwitch) {
                                                    llmClient.markKeyExhausted(workerKey, e)
                                                    lastFatalKeyException = e
                                                }
                                                notifyStateChangedLocked()
                                                didSwitch
                                            }
                                            if (!switched) return@launch
                                            yield()
                                        }
                                        !e.abortWave && (
                                            e.errorType == SummarizationErrorType.API_KEY_INVALID ||
                                                e.errorType == SummarizationErrorType.NO_NETWORK
                                            ) -> {
                                            stateMutex.withLock {
                                                inFlightCount--
                                                queue.addFirst(current)
                                                llmClient.markKeyExhausted(workerKey, e)
                                                lastFatalKeyException = e
                                                notifyStateChangedLocked()
                                                return@launch
                                            }
                                        }
                                        else -> {
                                            stateMutex.withLock {
                                                inFlightCount--
                                                if (abortWaveException == null) {
                                                    abortWaveException = e
                                                }
                                                queue.addFirst(current)
                                                notifyStateChangedLocked()
                                                return@launch
                                            }
                                        }
                                    }
                                } else {
                                    stateMutex.withLock {
                                        inFlightCount--
                                        if (e.errorType != SummarizationErrorType.NETWORK_TIMEOUT) {
                                            batchController.onBatchFailure(workerModelId, isProbe, batchMode, kSafeTokens)
                                        }

                                        if (current.attemptsLeft > 1) {
                                            if (batch.size > 1) {
                                                val splitIndex = (batch.size * splitRatio).toInt().coerceIn(1, batch.size - 1)
                                                val left = batch.subList(0, splitIndex)
                                                val right = batch.subList(splitIndex, batch.size)
                                                queue.addFirst(PendingBatch(right, current.attemptsLeft - 1))
                                                queue.addFirst(PendingBatch(left, current.attemptsLeft - 1))
                                            } else {
                                                queue.addFirst(PendingBatch(batch, current.attemptsLeft - 1))
                                            }
                                        } else {
                                            onBatchFailure?.invoke(batch, e)
                                            val failedIds = batch.map(idExtractor).toSet()
                                            remainingItems.removeAll { item -> idExtractor(item) in failedIds }
                                        }
                                        notifyStateChangedLocked()
                                    }
                                    yield()
                                }
                            }
                        }
                    }
                }
            }

            abortWaveException?.let { fatal ->
                val unprocessed = queue.flatMap { it.data }
                if (unprocessed.isNotEmpty()) {
                    onBatchFailure?.invoke(unprocessed, fatal)
                }
                throw fatal
            }

            if (queue.isNotEmpty() && llmClient.getAvailableKeys().isEmpty()) {
                val fatalError = lastFatalKeyException
                    ?: llmClient.getLastExhaustionException()
                    ?: GeminiException(
                        SummarizationErrorType.QUOTA_EXCEEDED,
                        "All API keys failed during batch execution"
                    )
                val unprocessed = queue.flatMap { it.data }
                onBatchFailure?.invoke(unprocessed, fatalError)
                val failedIds = unprocessed.map(idExtractor).toSet()
                remainingItems.removeAll { item -> idExtractor(item) in failedIds }
                throw fatalError
            }
        }

        return results
    }
}

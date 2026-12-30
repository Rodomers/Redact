package com.rds.mews.workers

import android.util.Log
import com.rds.mews.core.summarizer.LLMClient
import com.rds.mews.core.summarizer.NewsSummarizer
import com.rds.mews.core.parser.RssFetcher
import com.rds.mews.localcore.SummarizationResult
import com.rds.mews.localcore.TitlesPeriod
import com.rds.mews.localcore.TooltipOptions
import com.rds.mews.localcore.UpdatingState
import com.rds.mews.repositories.MewsRepository
import com.rds.mews.settings_manager.GeminiException
import com.rds.mews.settings_manager.SummarizationErrorType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

class TitlesUpdater() {
    suspend fun performUpdate(isOneTime: Boolean): SummarizationResult {
        if (!MewsRepository.isInitialized) {
            return SummarizationResult.Failure(
                SummarizationErrorType.UNKNOWN_ERROR,
                Exception("Repository not initialized")
            )
        }

        var llmClient: LLMClient? = null
        var finalResult: SummarizationResult = SummarizationResult.Failure(SummarizationErrorType.UNKNOWN_ERROR)

        try {
            val lastUpdate = MewsRepository.lastTitlesUpdate.first()
            val updateDeltaMills = System.currentTimeMillis() - lastUpdate
            val enableProxy = MewsRepository.proxyEnabled.first()
            val currentLLM = MewsRepository.selectedLlmModel.first().id
            val llmApiKey = MewsRepository.userApiKey.first()
            val titlesUpdatePeriodSetting = MewsRepository.titlesPeriod.first().num

            val titlesPeriod = if (!isOneTime || titlesUpdatePeriodSetting == null) {
                if (lastUpdate == 0L) TitlesPeriod.HRS_24.num ?: 24
                else (updateDeltaMills / 3600000L + 1).coerceIn(12, 120)
            } else {
                titlesUpdatePeriodSetting
            }

            val titlesNum = MewsRepository.titlesNum.first().num

            val fetcher = RssFetcher()

            llmClient = LLMClient(MODEL = currentLLM, apiKey = llmApiKey, enableProxy = enableProxy)
            val summarizer = NewsSummarizer(llmClient)

            MewsRepository.setUpdatingTitles(true)
            MewsRepository.setUpdatingState(UpdatingState.UPDATING)

            if (MewsRepository.DEFAULT_GEMINI_API_KEY == llmApiKey) MewsRepository.setTooltipState(
                TooltipOptions.DefaultKeyTooltip)

            currentCoroutineContext().ensureActive()

            MewsRepository.setUpdatingProgress(0.1f)

            val lastRssTime = MewsRepository.lastRssUpdate.first()
            if (System.currentTimeMillis() - lastRssTime > 30*60*1000L) {
                MewsRepository.setUpdatingState(UpdatingState.PARSING)
                fetcher.fetchAndStoreAll()
                MewsRepository.setLastRssUpdate(System.currentTimeMillis())
            }

            currentCoroutineContext().ensureActive()

            if (isOneTime || updateDeltaMills >= 7200000L) {
                var iter = 0

                var continueUpdate = true

                while (continueUpdate && iter <= 1) {
                    currentCoroutineContext().ensureActive()

                    finalResult = summarizer.summarizeTopics(
                        maxTopics = titlesNum,
                        messageSeconds = titlesPeriod.toLong() * 3600,
                        readyFunc = {
                            continueUpdate = false
                            MewsRepository.setUpdatingTitles(false)
                        },
                        adaptive = MewsRepository.titlesPeriod.first() == TitlesPeriod.ADAPTIVE
                    )

                    if (finalResult is SummarizationResult.Success ||
                        (finalResult is SummarizationResult.Failure &&
                            (finalResult.type == SummarizationErrorType.NO_NEWS_TO_ANALYZE ||
                                (finalResult.cause as? GeminiException)?.abortWave == true ||
                                llmClient.getAvailableKeys().isEmpty()))
                    ) break
                    iter++
                }

                if (finalResult is SummarizationResult.Success) {
                    MewsRepository.delTitles(System.currentTimeMillis() - MewsRepository.titlesKeeping.value.ms,
                        MewsRepository.saveUnreadTitles.first())
                    MewsRepository.clearError()
                } else if (finalResult is SummarizationResult.Failure) {
                    MewsRepository.saveLastError(finalResult)
                }
            } else {
                finalResult = SummarizationResult.Failure(SummarizationErrorType.SMALL_INTERVAL)
            }

        } catch (e: Exception) {
            val error = if (e is kotlinx.coroutines.CancellationException) {
                Log.d("TitlesUpdater", "Задача отменена")
                SummarizationResult.Failure(SummarizationErrorType.JOB_CANCELLED)
            } else {
                Log.e("TitlesUpdater", "Критическая ошибка обновления: ${e.message}", e)
                SummarizationResult.Failure(SummarizationErrorType.UNKNOWN_ERROR, e)
            }

            MewsRepository.saveLastError(error)
            finalResult = error

            if (e is kotlinx.coroutines.CancellationException) throw e

        } finally {
            Log.d("TitlesUpdater", "FINALLY block executed")

            try {
                llmClient?.close()
            } catch (e: Exception) {
                Log.e("TitlesUpdater", "Error closing LLMClient", e)
            }

            MewsRepository.setUpdatingProgress(1f)
            MewsRepository.setUpdatingTitles(false)
            MewsRepository.setShowSummaryTooltip(false)
            MewsRepository.clearSummarizationTooltips()

            withContext(Dispatchers.IO) { delay(500L.milliseconds) }

            MewsRepository.setUpdatingState(UpdatingState.DEFAULT)
            MewsRepository.setUpdatingProgress(0f)
        }

        if (finalResult is SummarizationResult.Success && MewsRepository.enableUpdateNotification.first())
            MewsRepository.getAppContext().sendSuccessNotification()

        return finalResult
    }
}
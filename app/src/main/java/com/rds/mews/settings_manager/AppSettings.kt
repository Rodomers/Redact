package com.rds.mews.settings_manager

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import androidx.datastore.core.Serializer
import com.rds.mews.core.config.DynamicModelBatchConfig
import com.rds.mews.localcore.AppTheme
import com.rds.mews.localcore.AutoUpdateFrequency
import com.rds.mews.localcore.CacheSizeOption
import com.rds.mews.localcore.DarkTheme
import com.rds.mews.localcore.GeminiModelOption
import com.rds.mews.localcore.HeadersNum
import com.rds.mews.localcore.ModelBatchConfig
import com.rds.mews.localcore.TitleSorting
import com.rds.mews.localcore.TitlesKeeping
import com.rds.mews.localcore.TitlesPeriod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

@Serializable
enum class SummarizationErrorType {
    EXTRACT_TOPICS_FAILED,
    SUMMARIZE_TOPICS_FAILED,
    JSON_PARSING_FAILED,
    NETWORK_TIMEOUT,
    EMPTY_ANSWER,
    NO_NEWS_TO_ANALYZE,
    UNPROCESSED_ITEMS,
    FILTER_FAILED,
    JOB_CANCELLED,
    RATE_LIMIT_EXCEEDED,
    NO_NETWORK,
    API_KEY_INVALID,
    QUOTA_EXCEEDED,
    HIGH_DEMAND,
    CONTENT_BLOCKED,
    SMALL_INTERVAL,
    UNKNOWN_ERROR
}

class GeminiException(
    val errorType: SummarizationErrorType,
    message: String? = null,
    val abortWave: Boolean = false
) : Exception(message)

@Serializable
data class SavedError(
    val type: SummarizationErrorType,
    val message: String
)

@Serializable
data class AppSettings(
    // Theme
    val darkTheme: DarkTheme = DarkTheme.SYSTEM,
    val appTheme: AppTheme = AppTheme.DEFAULT,

    // Content
    val titlesSorting: TitleSorting = TitleSorting.OLDEST,
    val titlesNum: HeadersNum = HeadersNum.NUM_10,
    val titlesPeriod: TitlesPeriod = TitlesPeriod.ADAPTIVE,
    val titlesKeeping: TitlesKeeping = TitlesKeeping.DAYS_1,
    val sanitizeCopiedText: Boolean = false,

    // Network & AI
    val userApiKey: String = "",
    val additionalApiKeys: List<String> = emptyList(),
    val llmModel: GeminiModelOption = GeminiModelOption.FLASH_LITE_LATEST,
    val selectedModelId: String = "",
    val enableProxy: Boolean = false,
    val doNotBlockSources: Boolean = false,

    // Updates
    val saveOnCancel: Boolean = false,
    val titlesAutoUpdate: Boolean = false,
    val titlesAutoUpdateFrequency: AutoUpdateFrequency = AutoUpdateFrequency.FREQ_24,
    val titlesAlarmTimeMins: Int = 540,
    val alarmsAllowed: Boolean = false,
    val notificationsGranted: Boolean = false,
    val rssUpdateInterval: Int = 30,
    val lastRssUpdate: Long = 0L,
    val saveUnreadTitles: Boolean = false,
    val enableUpdateNotification: Boolean = false,
    val enableBurstNotification: Boolean = false,

    // UI Toggles
    val compactTabBar: Boolean = false,
    val leftHandedMode: Boolean = false,
    val filterTopics: Boolean = false,
    val innerTimestamps: Boolean = false,
    val showSnippets: Boolean = false,
    val showDates: Boolean = false,
    val expandSources: Boolean = false,
    val currentLanguage: String = "English",

    // Technical State
    val parserBatchSize: Int = 50,
    val updatingState: String = "off",
    val updatingProgress: Float = 0f,
    val lastTitlesUpdate: Long = 0L,
    val useThemesPriority: Boolean = false,
    val bannedNews: Set<String> = emptySet(),
    val lastError: SavedError? = null,

    val imageCacheSize: CacheSizeOption = CacheSizeOption.MB_100,
    val videoCacheSize: CacheSizeOption = CacheSizeOption.MB_150,
    val videoThumbCacheSize: CacheSizeOption = CacheSizeOption.MB_50,

    // Summarizer info
    val modelBatchInfo: Set<ModelBatchConfig> = GeminiModelOption.entries.map { entry ->
        ModelBatchConfig(
            model = GeminiModelOption.fromKey(entry.name),
            kSafeMessages = 1.0,
            kSafeTokens = 1.0,
            successMessagesCount = 0,
            successTokensCount = 0
        )
    }.toSet(),
    val dynamicModelBatchInfo: Map<String, DynamicModelBatchConfig> = emptyMap(),
    val modelThinkingLevels: Map<String, String> = emptyMap()
)

object AppSettingsSerializer : Serializer<AppSettings> {
    override val defaultValue: AppSettings = AppSettings()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun readFrom(input: InputStream): AppSettings {
        return try {
            json.decodeFromString(AppSettings.serializer(), input.readBytes().decodeToString())
        } catch (exception: SerializationException) {
            exception.printStackTrace()
            defaultValue
        }
    }

    override suspend fun writeTo(t: AppSettings, output: OutputStream) {
        withContext(Dispatchers.IO) {
            output.write(json.encodeToString(AppSettings.serializer(), t).encodeToByteArray())
        }
    }
}
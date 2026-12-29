package com.rds.mews.localcore

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.rds.mews.core.config.LlmModelOption
import com.rds.mews.core.config.RemoteFeedback
import com.rds.mews.core.config.RemoteUpdateConfig
import com.rds.mews.database.main.ThemeEntity
import com.rds.mews.settings_manager.SummarizationErrorType

data class Message(
    var id: Long,
    var time: Long,
    var link: String,
    var source: RSS?,
    var originalText: String,
    var cleanText: String
)

data class RSS(
    var id: Long,
    var currentName: String?,
    var originalName: String,
    var feedUrl: String,
    var websiteUrl: String,
    val sourceType: SourceType,
    val inBurst: Boolean,
    val errCount: Int,
    val lastUpdated: Long?,
    val avatarUrl: String?,
    val showMedia: Boolean
)
data class Title(
    var id: Long,
    var title: String,
    var summary: String,
    var eventTime: Long,
    var updateTime: Long? = null,
    val status: Int? = null,
    val isRead: Boolean = false,
    val isPinned: Boolean = false,
    val isBlitz: Boolean = false,
    var sources: String,
    var ids: String,
    var keywords: List<String> = emptyList(),
    var parentId: Long? = null,
    var childId: Long? = null,
    var relatedTitle: String? = null,
    var relatedSnippet: String? = null,
    var storyDepth: Int = 0,
    var mediaUrls: List<MediaWithSource> = emptyList()
)

data class TitleCardStates(
    var id: Long,
    var expanded: Boolean = false,
    var currentPage: Int = 0,
    var sources: List<SourceMessages>? = null,
    val read: Boolean = false,
    val currentImage: Int = 0,
    val fullscreenImage: Boolean = false
)

enum class ArrowPosition {
    TopLeft, TopCenter, TopRight,
    BottomLeft, BottomCenter, BottomRight,
    LeftTop, LeftCenter, LeftBottom,
    RightTop, RightCenter, RightBottom,
    None
}

enum class ScreenQuadrant {
    TopLeft, TopRight, BottomLeft, BottomRight
}

sealed interface SummarizationResult {
    data object Success : SummarizationResult
    data class Failure(
        val type: SummarizationErrorType,
        val cause: Throwable? = null
    ) : SummarizationResult
}

@Immutable
data class SettingsUiState(
    val themes: List<ThemeEntity>,
    val useThemesPriority: Boolean,
    val autoUpdateScreenOpened: Boolean,
    val bannedNewsScreenOpened: Boolean,
    val geminiKeyScreenOpened: Boolean,
    val showDates: Boolean,
    val expandSources: Boolean,
    val compactTab: Boolean,
    val leftHandedMode: Boolean,
    val darkTheme: DarkTheme,
    val appTheme: AppTheme,
    val saveOnCancel: Boolean,
    val filterTopics: Boolean,
    val titlesSorting: TitleSorting,
    val headersNum: HeadersNum,
    val geminiApiText: String,
    val currentLlmModel: LlmModelOption,
    val titlesPeriod: TitlesPeriod,
    val titlesKeeping: TitlesKeeping,
    val rssUpdateInterval: Int,
    val doNotBlockSources: Boolean,
    val innerTime: Boolean,
    val showSnippets: Boolean,
    val titlesAlarmUpdate: Boolean,
    val alarmMins: Int,
    val alarmFrequency: AutoUpdateFrequency,
    val bannedNews: Set<String>,
    val proxyEnabled: Boolean,
    val maxTitlesServerPool: Int,
    val showAlarmsSheet: Boolean,
    val showNotificationsSheet: Boolean,
    val defaultApiCheck: Boolean,
    val defaultGeminiModel: LlmModelOption,
    val geminiApiBuffer: List<String>,
    val isApiKeyCorrect: List<Boolean>,
    val copyPlainText: Boolean,
    val keepUnreadTitles: Boolean,
    val enableUpdateNotifications: Boolean,
    val enableEventsNotification: Boolean,
    val geminiModels: List<LlmModelOption>,
    val darkThemes: List<DarkTheme>,
    val appThemes: List<AppTheme>,
    val titleSortingList: List<TitleSorting>,
    val headersNumList: List<HeadersNum>,
    val titlesPeriods: List<TitlesPeriod>,
    val titlesKeepings: List<TitlesKeeping>,
    val autoUpdateFrequencies: List<AutoUpdateFrequency>,
    val imageCacheSize: CacheSizeOption,
    val videoCacheSize: CacheSizeOption,
    val videoThumbCacheSize: CacheSizeOption,
    val cacheSizes: List<CacheSizeOption>,
    val remoteFeedback: RemoteFeedback,
    val updateConfig: RemoteUpdateConfig,
    val isUpdateAvailable: Boolean,
    val hasCustomApiKeys: Boolean = false,
    val currentThinkingLevel: String? = null,
    val supportedThinkingLevels: List<String> = emptyList(),
    val thinkingLevelLabels: Map<String, String> = emptyMap()
)

@Immutable
data class SettingsUiFunctions(
    val setThemePlace: (String, Int) -> Unit,
    val setUseThemesPriority: (Boolean) -> Unit,
    val setAutoupdateScreen: (Boolean) -> Unit,
    val setBannedNewsScreen: (Boolean) -> Unit,
    val setGeminiScreenOpened: (Boolean) -> Unit,
    val setCompactTab: (Boolean) -> Unit,
    val setLeftHandedMode: (Boolean) -> Unit,
    val setAppTheme: (AppTheme) -> Unit,
    val setDarkTheme: (DarkTheme) -> Unit,
    val setShowDates: (Boolean) -> Unit,
    val setDoNotBlockSources: (Boolean) -> Unit,
    val setExpandSources: (Boolean) -> Unit,
    val setInnerTime: (Boolean) -> Unit,
    val setShowSnippets: (Boolean) -> Unit,
    val setTitlesSorting: (TitleSorting) -> Unit,
    val setTitlesNum: (HeadersNum) -> Unit,
    val setTitlesPeriod: (TitlesPeriod) -> Unit,
    val setTitlesKeeping: (TitlesKeeping) -> Unit,
    val setRssUpdateInterval: (Context, Int) -> Unit,
    val setSaveOnCancel: (Boolean) -> Unit,
    val setFilterTopics: (Boolean) -> Unit,
    val setBannedNews: (Set<String>) -> Unit,
    val setPlainText: (Boolean) -> Unit,
    val setKeepUnread: (Boolean) -> Unit,
    val setUpdateNotifications: (Boolean) -> Unit,
    val setEventsNotification: (Boolean) -> Unit,
    val delBannedNews: (String) -> Unit,
    val setCurrentLlm: (LlmModelOption) -> Unit,
    val setUserGeminiApi: (List<String>) -> Unit,
    val resetUserGeminiApi: () -> Unit,
    val setProxyEnabled: (Boolean) -> Unit,
    val setTitlesAlarmUpdate: (Context, Boolean) -> Unit,
    val setTitlesAlarmMins: (Context, Int) -> Unit,
    val setTitlesUpdFrequency: (Context, AutoUpdateFrequency) -> Unit,
    val setAlarmsAllowed: (Boolean) -> Unit,
    val planTitlesAutoUpdate: (Context) -> Unit,
    val setShowAlarmsSheet: (Boolean) -> Unit,
    val setShowNotificationsSheet: (Boolean) -> Unit,
    val addGroupState: (Int, Boolean) -> Unit,
    val changeGroupState: (Int) -> Unit,
    val setGeminiBuffer: (Int, String) -> Unit,
    val clearFeed: () -> Unit,
    val setImageCacheSize: (CacheSizeOption) -> Unit,
    val setVideoCacheSize: (CacheSizeOption) -> Unit,
    val setVideoThumbCacheSize: (CacheSizeOption) -> Unit,
    val openUpdateSheet: () -> Unit,
    val setThinkingLevel: (String) -> Unit
)

data class SourcesGroupState(val group: SourceType, val expanded: Boolean)
data class TitlesGroupState(val group: TimeDate, val expanded: Boolean)
data class SettingsGroupState(val group: Int, val expanded: Boolean)

data class SourceMessages(val source: RSS?, val state: Boolean, val messages: List<Message>)
data class TimeDate(val number: Int? = null, val date: Int, val time: String)

data class TextButtonInputs(
    val text: String,
    override val action: () -> Unit,
    override val toast: String? = null
) : ButtonInputs
data class IconButtonInputs(
    val icon: ImageVector,
    override val action: () -> Unit,
    override val toast: String? = null
) : ButtonInputs

data class MediaWithSource(
    val mediaLink: String,
    val message: Message?,
    val thumbnailUrl: String? = null
)

data class SelectionState(
    val selectedCount: Int,
    val totalCount: Int,
    val isFirstPinned: Boolean,
    val isFirstRead: Boolean,
    val onToggleSelectAll: () -> Unit,
    val onPinToggle: () -> Unit,
    val onReadToggle: () -> Unit
)
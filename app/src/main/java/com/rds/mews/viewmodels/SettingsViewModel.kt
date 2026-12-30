package com.rds.mews.viewmodels

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.rds.mews.core.config.LlmModelOption
import com.rds.mews.core.config.RemoteConfig
import com.rds.mews.core.config.RemoteConfigManager
import com.rds.mews.core.config.RemoteNotifications
import com.rds.mews.localcore.*
import com.rds.mews.repositories.MewsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

class SettingsViewModel(private val repository: MewsRepository) : ViewModel() {
    private val _scrollEvents = MutableSharedFlow<SettingsScrollEvent>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val scrollEvents = _scrollEvents.asSharedFlow()

    private val _uiEffects = Channel<SettingsUiEffect>(Channel.BUFFERED)
    val uiEffects = _uiEffects.receiveAsFlow()

    private val _showAlarmsSheet = MutableStateFlow(false)
    val showAlarmsSheet: StateFlow<Boolean> = _showAlarmsSheet

    private val _showNotificationSheet = MutableStateFlow(false)
    val showNotificationSheet: StateFlow<Boolean> = _showNotificationSheet

    private val _groupStates = MutableStateFlow<List<SettingsGroupState>>(emptyList())
    val groupStates = _groupStates.asStateFlow()

    private val _autoUpdateScreenOpened = MutableStateFlow(false)
    val autoUpdateScreenOpened: StateFlow<Boolean> = _autoUpdateScreenOpened

    private val _bannedNewsScreenOpened = MutableStateFlow(false)
    val bannedNewsScreenOpened: StateFlow<Boolean> = _bannedNewsScreenOpened

    private val _geminiKeyScreenOpened = MutableStateFlow(false)
    val geminiScreenOpened = _geminiKeyScreenOpened

    private val _geminiKeyBuffer = MutableStateFlow<List<String>>(listOf(""))
    val geminiKeyBuffer = _geminiKeyBuffer.asStateFlow()

    private val _isApiKeyCorrect = MutableStateFlow<List<Boolean>>(listOf(false))
    val isApiKeyCorrect = _isApiKeyCorrect.asStateFlow()

    private val validationJobs = mutableMapOf<Int, Job>()
    private val validationCache = ConcurrentHashMap<String, Boolean>()

    private val _currentThemes = repository.themes
    val currentThemes = _currentThemes.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val darkThemes: List<DarkTheme> = repository.darkThemeList
    val appThemes: List<AppTheme> = repository.appThemeList
    val titleSortingList: List<TitleSorting> = repository.titleSortingList
    val headersNumList: List<HeadersNum> = repository.headersNumList
    val titlesPeriods: List<TitlesPeriod> = repository.titlesPeriodList
    val titlesKeepings: List<TitlesKeeping> = repository.titlesKeepingList
    val autoUpdateFrequencies: List<AutoUpdateFrequency> = repository.autoUpdateFrequencyList
    val cacheSizes: List<CacheSizeOption> = repository.cacheSizeList
    val remoteConfig: StateFlow<RemoteConfig> = RemoteConfigManager.config
    val remoteNotifications: StateFlow<RemoteNotifications> = RemoteConfigManager.notifications
    val geminiModels: StateFlow<List<LlmModelOption>> = RemoteConfigManager.config
        .map { it.enabledModelOptions() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), repository.geminiModelsList)
    val defaultGeminiModel: StateFlow<LlmModelOption> = RemoteConfigManager.config
        .map { it.defaultModelOption() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), repository.defaultModelOption)

    val compactTabBar: StateFlow<Boolean> = repository.compactTabBar
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val leftHandedMode: StateFlow<Boolean> = repository.leftHandedMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val appTheme: StateFlow<AppTheme> = repository.appTheme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppTheme.DEFAULT)

    val darkTheme: StateFlow<DarkTheme> = repository.darkTheme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DarkTheme.SYSTEM)

    val showDates: StateFlow<Boolean> = repository.showDates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val doNotBlockSources: StateFlow<Boolean> = repository.doNotBlockSources
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val expandSources: StateFlow<Boolean> = repository.expandSources
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val titlesSorting: StateFlow<TitleSorting> = repository.titleSorting
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TitleSorting.OLDEST)
    val titlesNum: StateFlow<HeadersNum> = repository.titlesNum
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HeadersNum.NUM_10)

    val titlesPeriod: StateFlow<TitlesPeriod> = repository.titlesPeriod
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TitlesPeriod.HRS_24)
    val titlesKeeping: StateFlow<TitlesKeeping> = repository.titlesKeeping
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TitlesKeeping.DAYS_1)

    val rssUpdateInterval: StateFlow<Int> = repository.rssUpdateInterval
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 15)

    val saveOnCancel: StateFlow<Boolean> = repository.saveOnCancel
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val filterTopics: StateFlow<Boolean> = repository.filterTopics
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    
    val useThemesPriority: StateFlow<Boolean> = repository.useThemesPriority
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val currentLlm: StateFlow<LlmModelOption> = repository.selectedLlmModel
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), repository.defaultModelOption)

    val userApi: StateFlow<String> = repository.userApiKey
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val innerTime: StateFlow<Boolean> = repository.innerTimestamps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val showSnippets: StateFlow<Boolean> = repository.showSnippets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val titlesAlarmUpdate: StateFlow<Boolean> = repository.titlesAlarmUpdate
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val titlesAlarmMins: StateFlow<Int> = repository.titlesAlarmTimeMins
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 540)

    val titlesUpdateFrequency: StateFlow<AutoUpdateFrequency> = repository.titlesAutoUpdateFrequency
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AutoUpdateFrequency.FREQ_24)

    val exactAlarmsAllowed: StateFlow<Boolean> = repository.exactAlarmsAllowed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val proxyEnabled: StateFlow<Boolean> = repository.proxyEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val copyPlainText: StateFlow<Boolean> = repository.sanitizeCopiedText
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val keepUnreadTitles: StateFlow<Boolean> = repository.saveUnreadTitles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val enableUpdateNotifications: StateFlow<Boolean> = repository.enableUpdateNotification
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val enableEventsNotifications: StateFlow<Boolean> = repository.enableEventsNotification
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val imageCacheSize: StateFlow<CacheSizeOption> = repository.imageCacheSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CacheSizeOption.MB_100)
    val videoCacheSize: StateFlow<CacheSizeOption> = repository.videoCacheSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CacheSizeOption.MB_150)
    val videoThumbCacheSize: StateFlow<CacheSizeOption> = repository.videoThumbCacheSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CacheSizeOption.MB_50)

    private val _defaultApiKey = repository.DEFAULT_GEMINI_API_KEY

    val isKeyDefault: StateFlow<Boolean> = userApi.map { apiKey ->
        apiKey == _defaultApiKey
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = isApiKeyDefault(repository.userApiKey.value)
    )

    val hasCustomApiKeys: StateFlow<Boolean> = repository.userApiKeys.map { keys ->
        keys.any { it.isNotBlank() && it != repository.DEFAULT_GEMINI_API_KEY && !repository.isLegacyDefaultGeminiKey(it) }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = repository.userApiKeys.value.any { it.isNotBlank() && it != repository.DEFAULT_GEMINI_API_KEY && !repository.isLegacyDefaultGeminiKey(it) }
    )

    val currentThinkingLevel: StateFlow<String?> = combine(
        currentLlm,
        repository.modelThinkingLevels,
        remoteConfig
    ) { modelOption, userMap, cfg ->
        val modelId = modelOption.id
        val params = cfg.effectiveLlmParams(modelId)
        val userSaved = userMap[modelId]
        if (!userSaved.isNullOrBlank() && params.supportedThinkingLevels.any { it.equals(userSaved, ignoreCase = true) }) {
            userSaved.trim().lowercase()
        } else {
            params.thinkingLevel?.lowercase()
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = repository.getThinkingLevelForModel(repository.selectedLlmModel.value.id)
    )

    val supportedThinkingLevels: StateFlow<List<String>> = combine(
        currentLlm,
        remoteConfig
    ) { modelOption, cfg ->
        cfg.effectiveLlmParams(modelOption.id).supportedThinkingLevels
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = RemoteConfigManager.current.effectiveLlmParams(repository.selectedLlmModel.value.id).supportedThinkingLevels
    )

    val thinkingLevelLabels: StateFlow<Map<String, String>> = combine(
        currentLlm,
        remoteConfig
    ) { modelOption, cfg ->
        cfg.effectiveLlmParams(modelOption.id).thinkingLevelLabels
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = RemoteConfigManager.current.effectiveLlmParams(repository.selectedLlmModel.value.id).thinkingLevelLabels
    )

    fun setThinkingLevelForCurrentModel(level: String) {
        val modelId = repository.selectedLlmModel.value.id
        repository.setThinkingLevelForModel(modelId, level.trim().lowercase())
    }

    val bannedNews = repository.bannedNewsFlow

    fun setGeminiKeyBuffer(index: Int, value: String) {
        val currentList = _geminiKeyBuffer.value.toMutableList()
        if (index !in currentList.indices) return
        val maxKeys = RemoteConfigManager.current.clientLimits.maxUserKeys

        currentList[index] = value

        if (currentList.last().isNotBlank() && currentList.size < maxKeys) {
            currentList.add("")
        }
        while (currentList.size > 1 && currentList.last().isBlank() && currentList[currentList.size - 2].isBlank()) {
            currentList.removeAt(currentList.lastIndex)
        }

        _geminiKeyBuffer.value = currentList
        recalculateValidates(currentList)

        val trimmed = value.trim()
        validationJobs[index]?.cancel()

        if (trimmed.isEmpty() || trimmed == _defaultApiKey || repository.isLegacyDefaultGeminiKey(trimmed) || validationCache.containsKey(trimmed)) {
            return
        }

        validationJobs[index] = viewModelScope.launch {
            kotlinx.coroutines.delay(350L.milliseconds)
            val isValid = repository.checkGeminiApiKey(trimmed)
            validationCache[trimmed] = isValid
            recalculateValidates(_geminiKeyBuffer.value)
        }
    }

    private fun recalculateValidates(keys: List<String>) {
        val seen = mutableSetOf<String>()
        val validates = keys.map { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed == _defaultApiKey || repository.isLegacyDefaultGeminiKey(trimmed)) {
                false
            } else if (!seen.add(trimmed)) {
                false
            } else {
                validationCache[trimmed] == true
            }
        }
        _isApiKeyCorrect.value = validates
    }

    private fun initGeminiBufferFromRepo() {
        validationJobs.values.forEach { it.cancel() }
        validationJobs.clear()
        val maxKeys = RemoteConfigManager.current.clientLimits.maxUserKeys

        val savedKeys = repository.userApiKeys.value
            .filter { it.isNotBlank() && it != _defaultApiKey }
            .take(maxKeys)

        savedKeys.forEach { validationCache[it] = true }

        val initialSlots = if (savedKeys.size < maxKeys) savedKeys + "" else savedKeys
        _geminiKeyBuffer.value = initialSlots
        _isApiKeyCorrect.value = initialSlots.map { it.isNotBlank() && validationCache[it] == true }
    }

    fun addGroupState(group: Int, initState: Boolean = true) {
        if (_groupStates.value.indexOfFirst { it.group == group } == -1)
            _groupStates.value += SettingsGroupState(group, initState)
    }

    fun changeGroupState(group: Int) {
        val current = _groupStates.value.map {
            if (it.group == group) it.copy(expanded = !it.expanded)
            else it
        }
        _groupStates.value = current
    }

    fun setAutoupdateScreen(value: Boolean) {
        _autoUpdateScreenOpened.value = value
    }

    fun setBannedNewsScreen(value: Boolean) {
        _bannedNewsScreenOpened.value = value
    }

    fun setGeminiScreen(value: Boolean) {
        if (value) {
            initGeminiBufferFromRepo()
        }
        _geminiKeyScreenOpened.value = value
    }

    fun setCompactTab(value: Boolean) = viewModelScope.launch { repository.setCompactTab(value) }
    fun setLeftHandedMode(value: Boolean) = viewModelScope.launch { repository.setLeftHandedMode(value) }

    fun setAppTheme(value: AppTheme) = viewModelScope.launch { repository.setAppTheme(value) }

    fun setDarkTheme(value: DarkTheme) = viewModelScope.launch { repository.setDarkTheme(value) }

    fun setDoNotBlockSources(value: Boolean) = viewModelScope.launch { repository.setDoNotBlockSources(value) }

    fun setShowDates(value: Boolean) = viewModelScope.launch { repository.setShowDates(value) }
    fun setExpandSources(value: Boolean) = viewModelScope.launch { repository.setExpandSources(value) }

    fun setTitlesSorting(value: TitleSorting) = viewModelScope.launch { repository.setTitleSorting(value) }
    fun setTitlesNum(value: HeadersNum) = viewModelScope.launch { repository.setTitlesNum(value) }

    fun setTitlesPeriod(value: TitlesPeriod) = viewModelScope.launch { repository.setTitlesPeriod(value) }
    fun setTitlesKeeping(value: TitlesKeeping) = viewModelScope.launch { repository.setTitlesKeeping(value) }

    fun setThemePlace(theme: String, newPlace: Int) = viewModelScope.launch { repository.setThemePlace(theme, newPlace) }

    fun setUseThemesPriority(value: Boolean) = viewModelScope.launch { repository.setUseThemesPriority(value) }

    fun setRssUpdateInterval(context: Context, value: Int) {
        viewModelScope.launch {
            repository.setRssUpdateInterval(context, value)
        }
    }

    fun setSaveOnCancel(value: Boolean) = viewModelScope.launch { repository.setSaveOnCancel(value) }

    fun setFilterTopics(value: Boolean) = viewModelScope.launch { repository.setFilterTopics(value) }

    fun setCurrentLlm(value: LlmModelOption) = viewModelScope.launch { repository.setLlmModel(value) }

    fun setUserGeminiApi(values: List<String>) = viewModelScope.launch {
        repository.setUserApiKeys(values)
    }

    fun resetApiKey() = viewModelScope.launch {
        repository.setUserApiKeys(emptyList())
        repository.setLlmModel(repository.defaultModelOption)
        repository.setFilterTopics(false)
        val maxServerTitles = RemoteConfigManager.current.clientLimits.maxTitlesServerPool
        if (repository.titlesNum.value.num > maxServerTitles) {
            val fallbackNum = HeadersNum.entries.lastOrNull { it.num <= maxServerTitles } ?: HeadersNum.NUM_10
            repository.setTitlesNum(fallbackNum)
        }
    }

    fun openUpdateSheet() {
        RemoteConfigManager.openUpdateSheetExplicitly()
    }

    fun setInnerTime(value: Boolean) = viewModelScope.launch { repository.setInnerTimestamps(value) }
    fun setShowSnippets(value: Boolean) = viewModelScope.launch { repository.setShowSnippets(value) }
    fun setBannedNews(value: Set<String>) = viewModelScope.launch { repository.setBannedNews(value) }
    fun delBannedNews(value: String) = viewModelScope.launch { repository.delBannedNew(value) }
    fun setPlainText(value: Boolean) = viewModelScope.launch { repository.setSanitizeCopiedText(value) }
    fun setKeepUnread(value: Boolean) = viewModelScope.launch { repository.setSaveUnreadTitles(value) }
    fun setUpdateNotifications(value: Boolean) = viewModelScope.launch {
        val granted = repository.notificationsGranted.value
        if (granted == value || granted) repository.setEnableUpdateNotification(value)
        if (!granted && value) setShowNotificationsSheet(true)
    }
    fun setEventsNotifications(value: Boolean) = viewModelScope.launch {
        val granted = repository.notificationsGranted.value
        if (granted == value || granted) repository.setEnableEventsNotification(value)
        if (!granted && value) setShowNotificationsSheet(true)
    }

    fun setTitlesAlarmUpdate(
        context: Context,
        value: Boolean
    ) = viewModelScope.launch {
        when {
            !isNotificationPermissionGranted(context) -> {
                _uiEffects.trySend(SettingsUiEffect.RequestNotificationPermission)
            }
            !isScheduleExactAlarm(context) -> _showAlarmsSheet.value = true
            else -> {
                repository.setTitlesAlarmUpdate(value)
                repository.planTitlesUpdate(context, alarmUpdateValue = value)
            }
        }
    }

    fun setTitlesAlarmMins(context: Context, value: Int) = viewModelScope.launch {
        repository.setTitlesAlarmMins(value)
        repository.planTitlesUpdate(context, explicitTimeMins = value)
    }

    fun setTitlesUpdFrequency(context: Context, value: AutoUpdateFrequency) = viewModelScope.launch {
        repository.setTitlesAutoUpdateFrequency(value)
        repository.planTitlesUpdate(context)
    }

    fun setAlarmsAllowed(value: Boolean) = viewModelScope.launch { repository.setExactAlarmsAllowed(value) }
    fun planTitlesAutoUpdate(context: Context) = viewModelScope.launch { repository.planTitlesUpdate(context) }
    fun setProxyEnabled(value: Boolean) = viewModelScope.launch {
        validationCache.clear()
        repository.setProxyEnabled(value)
    }

    fun isApiKeyDefault(apiKey: String): Boolean {
        return apiKey == _defaultApiKey
    }

    fun clearFeed() {
        repository.delTitles()
    }

    fun setShowAlarmsSheet(value: Boolean) {
        _showAlarmsSheet.value = value
    }

    fun setShowNotificationsSheet(value: Boolean) {
        _showNotificationSheet.value = value
    }

    fun setImageCacheSize(value: CacheSizeOption) = viewModelScope.launch { repository.setImageCacheSize(value) }
    fun setVideoCacheSize(value: CacheSizeOption) = viewModelScope.launch { repository.setVideoCacheSize(value) }
    fun setVideoThumbCacheSize(value: CacheSizeOption) = viewModelScope.launch { repository.setVideoThumbCacheSize(value) }

    fun scrollToTop() {
        _scrollEvents.tryEmit(SettingsScrollEvent.ScrollToTop)
    }
}

sealed interface SettingsScrollEvent {
    data object ScrollToTop : SettingsScrollEvent
}

sealed interface SettingsUiEffect {
    data object RequestNotificationPermission : SettingsUiEffect
}

class SettingsViewModelFactory : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return SettingsViewModel(MewsRepository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
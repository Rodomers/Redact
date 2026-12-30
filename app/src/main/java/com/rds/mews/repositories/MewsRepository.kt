package com.rds.mews.repositories

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.room.RoomDatabase
import coil.Coil
import com.rds.mews.GatewayAddressProvider
import com.rds.mews.R
import com.rds.mews.core.GatewayHealthStatus
import com.rds.mews.core.MewsImageLoaderFactory
import com.rds.mews.core.NetworkMonitor
import com.rds.mews.core.SharedHttpClient
import com.rds.mews.core.config.ConcurrencyLimits
import com.rds.mews.core.config.DynamicModelBatchConfig
import com.rds.mews.core.config.LlmModelOption
import com.rds.mews.core.config.RemoteConfigManager
import com.rds.mews.core.gateway.GatewayAuthManager
import com.rds.mews.core.media.MediaCacheManager
import com.rds.mews.core.media.MediaUrlExtractor
import com.rds.mews.core.parser.SourceResolver
import com.rds.mews.core.summarizer.NewsSummarizer
import com.rds.mews.database.main.AppDatabase
import com.rds.mews.core.summarizer.validateGeminiKey
import com.rds.mews.core.text.TextCleaner
import com.rds.mews.ui.custom_elements.image_viewer.VideoCacheManager
import com.rds.mews.database.main.MessageDao
import com.rds.mews.database.main.MessageEntity
import com.rds.mews.database.main.SourceDao
import com.rds.mews.database.main.SourceEntity
import com.rds.mews.database.main.TitleDao
import com.rds.mews.database.main.TitleEntity
import com.rds.mews.database.main.TitleMessageMap
import com.rds.mews.localcore.*
import com.rds.mews.settings_manager.AppSettings
import com.rds.mews.settings_manager.SettingsManager
import com.rds.mews.settings_manager.SummarizationErrorType
import com.rds.mews.core.text.TextSanitizer
import com.rds.mews.database.main.ThemeEntity
import com.rds.mews.database.main.ThemesDao
import com.rds.mews.ui.custom_elements.TabScreen
import com.rds.mews.workers.AlarmScheduler
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import java.util.Calendar
import java.util.Date
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlin.time.Duration.Companion.milliseconds

object MewsRepository {
    private lateinit var networkMonitor: NetworkMonitor

    private lateinit var database: AppDatabase
    private lateinit var sourceDao: SourceDao
    private lateinit var messageDao: MessageDao
    private lateinit var titleDao: TitleDao
    private lateinit var themesDao: ThemesDao

    @SuppressLint("StaticFieldLeak")
    private lateinit var settingsManager: SettingsManager
    private lateinit var externalScope: CoroutineScope
    private const val TAG = "MewsRepository"

    private val resolvedAvatars = MutableStateFlow<Map<Long, String>>(emptyMap())

    lateinit var lastError: StateFlow<SummarizationResult.Failure?>
    lateinit var lastTitlesUpdate: StateFlow<Long>
//    lateinit var updatingState: StateFlow<String?>
//    lateinit var updatingProgress: StateFlow<Float>
    lateinit var bannedNewsFlow: StateFlow<Set<String>>

    lateinit var darkTheme: StateFlow<DarkTheme>
    lateinit var appTheme: StateFlow<AppTheme>
    lateinit var expandSources: StateFlow<Boolean>
    lateinit var titleSorting: StateFlow<TitleSorting>
    lateinit var titlesNum: StateFlow<HeadersNum>
    lateinit var titlesPeriod: StateFlow<TitlesPeriod>
    lateinit var titlesKeeping: StateFlow<TitlesKeeping>
    lateinit var llmModel: StateFlow<GeminiModelOption>
    lateinit var selectedLlmModel: StateFlow<LlmModelOption>
    lateinit var modelThinkingLevels: StateFlow<Map<String, String>>
    lateinit var titlesAutoUpdateFrequency: StateFlow<AutoUpdateFrequency>

    lateinit var userApiKey: StateFlow<String>
    lateinit var additionalApiKeys: StateFlow<List<String>>
    lateinit var userApiKeys: StateFlow<List<String>>
    lateinit var showDates: StateFlow<Boolean>
    lateinit var rssUpdateInterval: StateFlow<Int>
    lateinit var lastRssUpdate: StateFlow<Long>
    lateinit var proxyEnabled: StateFlow<Boolean>
    lateinit var compactTabBar: StateFlow<Boolean>
    lateinit var leftHandedMode: StateFlow<Boolean>
    lateinit var saveOnCancel: StateFlow<Boolean>
    lateinit var filterTopics: StateFlow<Boolean>
    lateinit var innerTimestamps: StateFlow<Boolean>
    lateinit var showSnippets: StateFlow<Boolean>
    lateinit var titlesAlarmUpdate: StateFlow<Boolean>
    lateinit var titlesAlarmTimeMins: StateFlow<Int>
    lateinit var exactAlarmsAllowed: StateFlow<Boolean>
    lateinit var notificationsGranted: StateFlow<Boolean>
    lateinit var currentLanguage: StateFlow<String?>
    lateinit var parserBatchSize: StateFlow<Int>
    lateinit var sanitizeCopiedText: StateFlow<Boolean>
    lateinit var saveUnreadTitles: StateFlow<Boolean>
    lateinit var enableUpdateNotification: StateFlow<Boolean>
    lateinit var enableEventsNotification: StateFlow<Boolean>
    lateinit var useThemesPriority: StateFlow<Boolean>

    lateinit var doNotBlockSources: StateFlow<Boolean>

    lateinit var imageCacheSize: StateFlow<CacheSizeOption>
    lateinit var videoCacheSize: StateFlow<CacheSizeOption>
    lateinit var videoThumbCacheSize: StateFlow<CacheSizeOption>

    lateinit var modelBatchInfo: StateFlow<Set<ModelBatchConfig>>
    lateinit var dynamicModelBatchInfo: StateFlow<Map<String, DynamicModelBatchConfig>>

    lateinit var isOnline: StateFlow<Boolean?>
    private var _previousIsOnline: Boolean? = null

    private val _context = MutableStateFlow<Context?>(null)
    private val _selectedTab = MutableStateFlow<TabScreen>(TabScreen.Sources)
    var selectedTab: StateFlow<TabScreen> = _selectedTab.asStateFlow()

    var isInitialized = false
        private set
    const val SERVER_POOL_KEY_SENTINEL = "__MEWS_SERVER_POOL__"
    // костыль
    private const val LEGACY_HARDCODED_GEMINI_KEY_SHA256 =
        "d33c5043bb969731cdd08ae6c2d769fae33fee3d632a08ddb5b5030370aecc58"

    fun isLegacyDefaultGeminiKey(key: String): Boolean {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return false
        return GatewayAuthManager.sha256Hex(trimmed.toByteArray(Charsets.UTF_8)) == LEGACY_HARDCODED_GEMINI_KEY_SHA256
    }

    var DEFAULT_GEMINI_API_KEY: String = SERVER_POOL_KEY_SENTINEL
    var GATEWAY_ADDRESS: String = ""

    private val _updatingTitles = MutableStateFlow(false)
    val updatingTitles = _updatingTitles.asStateFlow()

    private val _updatingState = MutableStateFlow(UpdatingState.DEFAULT)
    val updatingState = _updatingState.asStateFlow()

    private val _updatingProgress = MutableStateFlow(0f)
    val updatingProgress = _updatingProgress.asStateFlow()

    private val _showSummaryTooltip = MutableStateFlow(false)
    val showSummaryTooltip = _showSummaryTooltip.asStateFlow()

    private val _tooltipQueue = MutableStateFlow<List<TooltipOptions>>(emptyList())
    val tooltipEvents: Flow<TooltipOptions> = _tooltipQueue
        .map { it.firstOrNull() }
        .distinctUntilChanged()
        .filterNotNull()

    private val tooltipQueueLock = Any()

    private val TooltipOptions.isServerError: Boolean
        get() = this is TooltipOptions.ServerUnavailable || this is TooltipOptions.ServerFeedLag

    private val TooltipOptions.isNetworkStatus: Boolean
        get() = this is TooltipOptions.IsOffline || this is TooltipOptions.IsOnline

    private val TooltipOptions.isModelNotice: Boolean
        get() = this is TooltipOptions.ModelHighDemand || this is TooltipOptions.ModelQuotaExceeded

    private val TooltipOptions.modelNoticeKeyNumber: Int?
        get() = when (this) {
            is TooltipOptions.ModelHighDemand -> keyNumber
            is TooltipOptions.ModelQuotaExceeded -> keyNumber
            else -> null
        }

    const val CURRENT_THEME = "current_theme"
    const val IS_MONET = "is_monet"
    const val TITLES_NUM = "titles_num"
    const val TITLES_PERIOD = "titles_period"
    const val USER_API_KEY = "user_api"
    const val CURRENT_LLM_MODEL = "current_model"
    const val SHOW_DATES = "show_dates"
    const val RSS_UPDATE_INTERVAL = "rss_update_interval"
    const val LAST_RSS_UPDATE = "last_rss_update"
    const val LAST_TITLES_UPDATE = "last_titles_update"
    const val UPDATING_STATE = "updating_state"
    const val UPDATING_PROGRESS = "updating_progress"
    const val COMPACT_TAB_BAR = "compact_tab_bar"
    const val FILTER_TOPICS = "filter_topics"
    const val INNER_TIMESTAMPS = "inner_timestamps"
    const val SHOW_SNIPPETS = "show_snippets"
    const val TITLES_AUTO_UPDATE = "auto_update_titles"
    const val TITLES_AUTO_UPDATE_FREQUENCY = "auto_update_titles_frequency"
    const val ALARMS_ALLOWED = "exact_alarms_allowed"
    const val TITLES_ALARM_MINS = "titles_alarm_time"
    const val NOTIFICATIONS_GRANTED = "notifications_granted"
    const val CURRENT_LANGUAGE = "current_language"
    const val BANNED_NEWS_SET = "banned_news_set"
    const val ENABLE_PROXY = "enable_proxy"
    const val PARSER_BATCH_SIZE = "parser_batch_size"
    val MAX_SOURCE_ERRORS: Int
        get() = RemoteConfigManager.current.parser.maxSourceErrors

    lateinit var sources: Flow<List<RSS>>
    lateinit var titles: Flow<List<Title>>

    lateinit var themes: Flow<List<ThemeEntity>>

    fun initialize(context: Context, externalScope: CoroutineScope) {
        if (isInitialized) return
        val appContext = context.applicationContext

        this.database = Room.databaseBuilder(appContext, AppDatabase::class.java, "MainDB")
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7,
                AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10)
            .build()
        this.sourceDao = database.sourceDao()
        this.messageDao = database.messageDao()
        this.titleDao = database.titleDao()
        this.themesDao = database.themesDao()

        this.settingsManager = SettingsManager(appContext)
        this.networkMonitor = NetworkMonitor(appContext)
        this.externalScope = externalScope

        this.DEFAULT_GEMINI_API_KEY = SERVER_POOL_KEY_SENTINEL
        this.GATEWAY_ADDRESS = GatewayAddressProvider().getKey()
        GatewayAuthManager.init(appContext)

        setContext(appContext)

        val settingsFlow = settingsManager.settings

        fun <T> createSettingFlow(mapBlock: (AppSettings) -> T, default: T): StateFlow<T> {
            return settingsFlow
                .map {
                    try {
                        mapBlock(it)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error mapping setting, using default: $default", e)
                        default
                    }
                }
                .catch { e ->
                    Log.e(TAG, "Critical error in settings flow, emitting default: $default", e)
                    emit(default)
                }
                .stateIn(externalScope, SharingStarted.Eagerly, default)
        }

        lastTitlesUpdate = createSettingFlow({ it.lastTitlesUpdate }, 0L)
        bannedNewsFlow = createSettingFlow({ it.bannedNews }, emptySet())

        darkTheme = createSettingFlow({ it.darkTheme }, DarkTheme.SYSTEM)
        appTheme = createSettingFlow({ it.appTheme }, AppTheme.DEFAULT)
        expandSources = createSettingFlow({ it.expandSources }, false)
        titleSorting = createSettingFlow({ it.titlesSorting }, TitleSorting.OLDEST)
        titlesNum = createSettingFlow({ it.titlesNum }, HeadersNum.NUM_10)
        titlesPeriod = createSettingFlow({ it.titlesPeriod }, TitlesPeriod.HRS_24)
        titlesKeeping = createSettingFlow({ it.titlesKeeping }, TitlesKeeping.DAYS_1)
        titlesAutoUpdateFrequency = createSettingFlow({ it.titlesAutoUpdateFrequency }, AutoUpdateFrequency.FREQ_24)
        sanitizeCopiedText = createSettingFlow( { it.sanitizeCopiedText }, false)
        saveUnreadTitles = createSettingFlow( { it.saveUnreadTitles }, false)
        useThemesPriority = createSettingFlow( { it.useThemesPriority }, false)
        enableUpdateNotification = createSettingFlow( { it.enableUpdateNotification }, false)
        enableEventsNotification = createSettingFlow( { it.enableBurstNotification }, false )
        modelThinkingLevels = createSettingFlow({ it.modelThinkingLevels }, emptyMap())
        llmModel = createSettingFlow({ it.llmModel }, defaultModel)
        selectedLlmModel = combine(settingsFlow, RemoteConfigManager.config) { settings, cfg ->
            val desiredId = settings.selectedModelId.ifBlank { settings.llmModel.apiModelName }
            val enabled = cfg.enabledModelOptions()
            enabled.firstOrNull { it.id == desiredId } ?: cfg.defaultModelOption()
        }
            .catch { e ->
                Log.e(TAG, "Error resolving selected LLM model", e)
                emit(RemoteConfigManager.current.defaultModelOption())
            }
            .stateIn(externalScope, SharingStarted.Eagerly, RemoteConfigManager.current.defaultModelOption())

        val normalizedPersonalKeysFlow = combine(
            settingsFlow.map { it.userApiKey to it.additionalApiKeys }.distinctUntilChanged(),
            RemoteConfigManager.config.map { it.clientLimits.maxUserKeys }.distinctUntilChanged()
        ) { (primaryKey, extraKeys), maxUserKeys ->
            (listOf(primaryKey) + extraKeys)
                .map { it.trim() }
                .filter { it.isNotBlank() && it != DEFAULT_GEMINI_API_KEY && !isLegacyDefaultGeminiKey(it) }
                .distinct()
                .take(maxUserKeys)
        }
            .catch { e ->
                Log.e(TAG, "Critical error in normalized keys flow", e)
                emit(emptyList())
            }
            .stateIn(externalScope, SharingStarted.Eagerly, emptyList())

        userApiKey = normalizedPersonalKeysFlow
            .map { it.firstOrNull() ?: DEFAULT_GEMINI_API_KEY }
            .stateIn(externalScope, SharingStarted.Eagerly, DEFAULT_GEMINI_API_KEY)

        additionalApiKeys = normalizedPersonalKeysFlow
            .map { it.drop(1) }
            .stateIn(externalScope, SharingStarted.Eagerly, emptyList())

        userApiKeys = normalizedPersonalKeysFlow
            .map { it.ifEmpty { listOf(DEFAULT_GEMINI_API_KEY) } }
            .stateIn(externalScope, SharingStarted.Eagerly, listOf(DEFAULT_GEMINI_API_KEY))

        doNotBlockSources = createSettingFlow({ it.doNotBlockSources }, false)

        imageCacheSize = createSettingFlow({ it.imageCacheSize }, CacheSizeOption.MB_100)
        videoCacheSize = createSettingFlow({ it.videoCacheSize }, CacheSizeOption.MB_150)
        videoThumbCacheSize = createSettingFlow({ it.videoThumbCacheSize }, CacheSizeOption.MB_50)

        settingsFlow
            .map { it.imageCacheSize }
            .distinctUntilChanged()
            .onEach { option ->
                if (MewsImageLoaderFactory.appliedDiskCacheBytes != option.bytes) {
                    withContext(Dispatchers.IO) {
                        Coil.setImageLoader(MewsImageLoaderFactory(appContext, option.bytes).newImageLoader())
                    }
                }
            }
            .launchIn(externalScope)

        settingsFlow
            .map { it.videoCacheSize }
            .distinctUntilChanged()
            .onEach { option ->
                withContext(Dispatchers.IO) {
                    VideoCacheManager.updateMaxCacheBytes(option.bytes)
                }
            }
            .launchIn(externalScope)

        settingsFlow
            .map { it.videoThumbCacheSize }
            .distinctUntilChanged()
            .onEach { option ->
                MediaCacheManager.updateMaxThumbCacheBytes(appContext, option.bytes)
            }
            .launchIn(externalScope)

        showDates = createSettingFlow({ it.showDates }, false)
        rssUpdateInterval = createSettingFlow({ it.rssUpdateInterval }, 30)
        lastRssUpdate = createSettingFlow({ it.lastRssUpdate }, 0L)
        proxyEnabled = createSettingFlow({ it.enableProxy }, false)
        compactTabBar = createSettingFlow({ it.compactTabBar }, false)
        leftHandedMode = createSettingFlow({ it.leftHandedMode }, false)
        saveOnCancel = createSettingFlow({ it.saveOnCancel }, false)
        filterTopics = createSettingFlow({ it.filterTopics }, false)
        innerTimestamps = createSettingFlow({ it.innerTimestamps }, false)
        showSnippets = createSettingFlow({ it.showSnippets }, false)
        titlesAlarmUpdate = createSettingFlow({ it.titlesAutoUpdate }, false)
        titlesAlarmTimeMins = createSettingFlow({ it.titlesAlarmTimeMins }, 540)
        exactAlarmsAllowed = createSettingFlow({ it.alarmsAllowed }, false)
        notificationsGranted = createSettingFlow({ it.notificationsGranted }, false)

        modelBatchInfo = createSettingFlow( { it.modelBatchInfo }, emptySet() )
        dynamicModelBatchInfo = createSettingFlow( { it.dynamicModelBatchInfo }, emptyMap() )

        parserBatchSize = createSettingFlow({ it.parserBatchSize }, 50)

        val defaultLang = getStringResource(R.string.current_language)
        currentLanguage = createSettingFlow({ it.currentLanguage }, defaultLang)

        isOnline = networkMonitor.isOnline
            .stateIn(
                scope = MewsRepository.externalScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = null
            )

        isOnline.onEach { state ->
            when (state) {
                true -> {
                    if (_previousIsOnline != null) setTooltipState(TooltipOptions.IsOnline)
                    MewsRepository.externalScope.launch(Dispatchers.IO) {
                        SharedHttpClient.probeGatewayIpFamily()
                    }
                }
                false -> {
                    SharedHttpClient.resetPreferredIpFamily()
                    setTooltipState(TooltipOptions.IsOffline)
                }
                null -> {}
            }
            _previousIsOnline = isOnline.value
        }.launchIn(MewsRepository.externalScope)

        showSummaryTooltip.onEach { state ->
            if (state) setTooltipState(TooltipOptions.SummaryTooltip)
        }.launchIn(MewsRepository.externalScope)

        lastError = settingsFlow.map { settings ->
            val saved = settings.lastError
            if (saved != null) {
                try {
                    val msg = saved.message.takeIf { it.isNotBlank() } ?: "Unknown saved error"
                    val type = saved.type
                    SummarizationResult.Failure(type = type, cause = Exception(msg))
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to restore lastError: ${e.message}")
                    null
                }
            } else {
                null
            }
        }
            .catch { e ->
                Log.e(TAG, "Critical error in lastError flow", e)
                emit(null)
            }
            .flowOn(Dispatchers.IO)
            .stateIn(externalScope, SharingStarted.Eagerly, null)

        sources = sourceDao.getAllSourcesFlow()
            .map { entities ->
                entities.map {
                    RSS(
                        it.id, it.customName ?: it.originalName, it.originalName,
                        feedUrl = it.feedUrl,
                        websiteUrl = formatWebsiteUrl(it.websiteUrl),
                        sourceType = SourceType.fromId(it.sourceType),
                        inBurst = it.inBurst,
                        errCount = it.errCount,
                        lastUpdated = it.lastSyncTime,
                        avatarUrl = null,
                        showMedia = it.showMedia
                    ) }
            }
            .flowOn(Dispatchers.IO)

        titles = titleDao.getAllTitlesFlow()
            .map { entities ->
                coroutineScope {
                    entities.map { entity ->
                        async {
                            val sourcesList = titleDao.getSourcesForTitleFlow(entity.id).first()
                            val messagesList = titleDao.getMessagesForTitleFlow(entity.id).first()
                            val sourcesStr = sourcesList.distinct().joinToString(", ") { it.customName ?: it.originalName }
                            val idsStr = messagesList.joinToString(", ") { it.id.toString() }

                            val parent = titleDao.getParentTitle(entity.id)
                            val child = titleDao.getChildTitle(entity.id)
                            val depth = calculateDepth(entity)
                            val rawMediaList = messagesList.flatMap { message ->
                                message.mediaUrls.map { url ->
                                    MediaWithSource(
                                        mediaLink = url,
                                        message = Message(
                                            id = message.id,
                                            time = message.pubTime,
                                            link = message.link,
                                            source = getSource(message.sourceId),
                                            originalText = "",
                                            cleanText = ""
                                        )
                                    )
                                }
                            }
                            val mediaUrlsList = MediaUrlExtractor.deduplicateMediaWithSource(rawMediaList)

                            Title(
                                id = entity.id,
                                title = entity.title,
                                summary = entity.summary,
                                eventTime = entity.eventTime,
                                updateTime = entity.updateTime,
                                status = entity.status,
                                isRead = entity.isRead,
                                isPinned = entity.isPinned,
                                isBlitz = entity.isBlitz,
                                sources = sourcesStr,
                                ids = idsStr,
                                keywords = entity.keywords,
                                parentId = parent?.id,
                                childId = child?.id,
                                storyDepth = depth,
                                mediaUrls = mediaUrlsList
                            )
                        }
                    }.awaitAll()
                }
            }
            .flowOn(Dispatchers.Default)

        themes = themesDao.getAllThemesFlow().flowOn(Dispatchers.IO)

        isInitialized = true
    }

    private suspend fun calculateDepth(entity: TitleEntity): Int {
        var current: TitleEntity? = entity
        var depth = 0
        while (depth < 5) {
            val parent = current?.let { titleDao.getParentTitle(it.id) }
            if (parent == null) break
            current = parent
            depth++
        }
        return depth
    }

    val darkThemeList: List<DarkTheme> get() = DarkTheme.entries
    val appThemeList: List<AppTheme> get() = AppTheme.entries
    val titleSortingList: List<TitleSorting> get() = TitleSorting.entries
    val headersNumList: List<HeadersNum> get() = HeadersNum.entries
    val titlesPeriodList: List<TitlesPeriod> get() = TitlesPeriod.entries
    val titlesKeepingList: List<TitlesKeeping> get() = TitlesKeeping.entries
    val autoUpdateFrequencyList: List<AutoUpdateFrequency> get() = AutoUpdateFrequency.entries
    val cacheSizeList: List<CacheSizeOption> get() = CacheSizeOption.entries

    val geminiModelsList: List<LlmModelOption> get() = RemoteConfigManager.current.enabledModelOptions()
    val defaultModelOption: LlmModelOption get() = RemoteConfigManager.current.defaultModelOption()
    val defaultModel: GeminiModelOption get() = GeminiModelOption.fromKey(defaultModelOption.id)

    private val _stoppedManually = MutableStateFlow(false)
    var stoppedManually: StateFlow<Boolean> = _stoppedManually.asStateFlow()

    private val _failedTitles = MutableStateFlow(0)
    val failedTitles: StateFlow<Int> = _failedTitles.asStateFlow()

    suspend fun checkGeminiApiKey(key: String): Boolean {
        return validateGeminiKey(key, proxyEnabled.value)
    }

    fun addSource(context: Context, name: String, link: String) {
        externalScope.launch(Dispatchers.IO) {
            SourceResolver.resolveSourceDetails(link).let { source ->
                when (source) {
                    null -> return@let
                    else -> {
                        val entity = SourceEntity(
                            originalName = source.name,
                            customName = if (source.name != name) name else null,
                            websiteUrl = source.websiteUrl,
                            feedUrl = source.feedUrl,
                            sourceType = source.type.id,
                            lastSyncTime = 0,
                            errCount = 0,
                            lastErrMsg = null
                        )
                        sourceDao.insert(entity)
                    }
                }
            }
        }

        AlarmScheduler.cancel(context, true)
        setParserUpdate(context, intervalMin = rssUpdateInterval.value.toLong(), isImmediateSetup = true)
    }

    suspend fun getSource(id: Long): RSS? = withContext(Dispatchers.IO) {
        val source = sourceDao.getSourceById(id)
        if (source != null) RSS(
            source.id,
            source.customName ?: source.originalName,
            source.originalName,
            source.feedUrl,
            source.websiteUrl,
            SourceType.fromId(source.sourceType),
            errCount = source.errCount,
            lastUpdated = source.lastSyncTime,
            avatarUrl = null,
            inBurst = source.inBurst,
            showMedia = source.showMedia
        ) else null
    }

    suspend fun getBurstSources(inBurst: Boolean = true): List<RSS> = withContext(Dispatchers.IO) {
        sourceDao.getBurstSources(inBurst).map { source ->
            RSS(
                id = source.id,
                currentName = source.customName ?: source.originalName,
                originalName = source.originalName,
                feedUrl = source.feedUrl,
                websiteUrl = source.websiteUrl,
                sourceType = SourceType.fromId(source.sourceType),
                inBurst = source.inBurst,
                errCount = source.errCount,
                lastUpdated = source.lastSyncTime,
                avatarUrl = null,
                showMedia = source.showMedia
            )
        }
    }

    fun getSourcesWithAvatars(): Flow<List<RSS>> = channelFlow {
        val semaphore = Semaphore(ConcurrencyLimits.avatarResolverParallelism())

        sourceDao.getAllSourcesFlow()
            .combine(resolvedAvatars) { entities, avatars ->
                entities.map { entity ->
                    val fetchedAvatar = avatars[entity.id]?.takeIf { it.isNotEmpty() }
                    RSS(
                        id = entity.id,
                        currentName = entity.customName ?: entity.originalName,
                        originalName = entity.originalName,
                        feedUrl = entity.feedUrl,
                        websiteUrl = formatWebsiteUrl(entity.websiteUrl),
                        sourceType = SourceType.fromId(entity.sourceType),
                        errCount = entity.errCount,
                        lastUpdated = entity.lastSyncTime,
                        avatarUrl = fetchedAvatar,
                        inBurst = entity.inBurst,
                        showMedia = entity.showMedia
                    )
                }
            }
            .collect { currentList ->
                send(currentList)

                currentList.forEach { item ->
                    if (!resolvedAvatars.value.containsKey(item.id)) {
                        resolvedAvatars.update { it + (item.id to "") }

                        launch(Dispatchers.IO) {
                            semaphore.withPermit {
                                val avatar = SourceResolver.resolveSourceDetails(item.websiteUrl)?.avatarUrl
                                if (avatar != null) {
                                    resolvedAvatars.update { it + (item.id to avatar) }
                                }
                                delay(100L.milliseconds)
                            }
                        }
                    }
                }
            }
    }

    fun deleteSource(id: Long) {
        externalScope.launch(Dispatchers.IO) {
            sourceDao.deleteById(id)
            resolvedAvatars.update { it - id }
        }
    }

    fun changeSource(id: Long, newName: String) {
        externalScope.launch(Dispatchers.IO) {
            sourceDao.updateCustomName(id, newName)
        }
    }

    fun setSourceSummarizingSyncTime(sourceId: Long? = null) {
        externalScope.launch(Dispatchers.IO) {
            if (sourceId == null) sourceDao.updateAllSummarizingSyncToLastSync()
            else sourceDao.updateSummarizingSyncToLastSync(sourceId)
        }
    }

    fun setSourceInBurst(sourceId: Long, value: Boolean) {
        externalScope.launch(Dispatchers.IO) {
            sourceDao.setInBurst(sourceId, value)
        }
    }

    fun setShowSourceMedia(sourceId: Long, value: Boolean) {
        externalScope.launch(Dispatchers.IO) {
            sourceDao.setShowMedia(sourceId, value)
        }
    }

    fun startTitlesUpdate(context: Context) {
        setTitlesUpdate(context)
    }

    private val linkMutex = Mutex()

    fun linkTopics(childId: Long, parentId: Long) {
        externalScope.launch(Dispatchers.IO) {
            linkMutex.withLock {
                try {
                    val linkId = titleDao.getLatestChild(parentId)?.id ?: parentId
                    if (childId > linkId && titleDao.getParentTitle(linkId) == null && titleDao.getChildTitle(childId) == null) {
                        titleDao.insertRelatedMapSafe(childId, linkId)
                        Log.d("Mews", "Успешно связали новость $childId с родителем $linkId")
                    }
                } catch (e: Exception) {
                    Log.e("Mews", "Ошибка при связывании", e)
                }
            }
        }
    }

    fun markTitleAsRead(id: Long, read: Boolean = true) {
        val statusInt = if (read) 1 else 0
        externalScope.launch(Dispatchers.IO) {
            titleDao.updateReadStatus(id, statusInt)
        }
    }

    fun markTitlesAsRead(ids: Collection<Long>, read: Boolean = true) {
        if (ids.isEmpty()) return
        val statusInt = if (read) 1 else 0
        externalScope.launch(Dispatchers.IO) {
            titleDao.updateReadStatusForIds(ids.toList(), statusInt)
        }
    }

    fun markTitleAsPinned(id: Long, pinned: Boolean) {
        val statusInt = if (pinned) 1 else 0
        externalScope.launch(Dispatchers.IO) {
            titleDao.updatePinnedStatus(id, statusInt)
        }
    }

    fun markTitlesAsPinned(ids: Collection<Long>, pinned: Boolean) {
        if (ids.isEmpty()) return
        val statusInt = if (pinned) 1 else 0
        externalScope.launch(Dispatchers.IO) {
            titleDao.updatePinnedStatusForIds(ids.toList(), statusInt)
        }
    }

    fun delTitles(time: Long? = null, onlyRead: Boolean = false) {
        externalScope.launch(Dispatchers.IO) {
            if (!onlyRead) titleDao.deleteBeforeUpdateTime(time ?: 0)
            else titleDao.deleteReadItemsBeforeUpdateTime(time ?: 0)
        }
    }

    suspend fun addMessage(
        sourceId: Long,
        messageTime: Long,
        link: String,
        messageText: String,
        title: String = "",
        mediaUrls: List<String> = emptyList()
    ): Long = withContext(Dispatchers.IO) {
        val existing = messageDao.getMessageByLink(link)
        if (existing != null) {
            return@withContext existing.id
        }

        val entity = MessageEntity(
            sourceId = sourceId,
            link = link,
            pubTime = messageTime,
            title = title,
            originalText = messageText.take(200_000),
            cleanText = TextSanitizer.sanitize(TextCleaner.clean(messageText)).take(200_000),
            isDuplicate = false,
            isRead = false,
            factCheck = null,
            mediaUrls = mediaUrls
        )
        messageDao.insert(entity)
    }

    suspend fun messageTimeKill(timeSeconds: Long): Int = withContext(Dispatchers.IO) {
        val killTimeMs = System.currentTimeMillis() - (timeSeconds * 1000)
        messageDao.deleteBeforeTime(killTimeMs)
    }

    suspend fun getMessages(strIds: String = "", ids: List<Long>? = null): List<Message>? = withContext(Dispatchers.IO) {
        val idList = ids ?: strIds.split(",").mapNotNull { it.trim().toLongOrNull() }
        if (idList.isEmpty()) return@withContext null

        val targetMsgs = messageDao.getMessagesByIds(idList)

        val result = targetMsgs.map { msg ->
            val source = getSource(msg.sourceId)
            Message(msg.id, msg.pubTime, msg.link, source, msg.originalText, msg.cleanText)
        }
        result.ifEmpty { null }
    }

    suspend fun getMessagesList(timeSeconds: Long? = null): List<Message> = withContext(Dispatchers.IO) {
        val entities = if (timeSeconds != null) {
            val timeMs = System.currentTimeMillis() - (timeSeconds * 1000)
            messageDao.getMessagesAfterTimeOneShot(timeMs)
        } else {
            messageDao.getAllMessagesOneShot()
        }

        entities.map { msg ->
            val source = getSource(msg.sourceId)
            Message(msg.id, msg.pubTime, msg.link, source, msg.originalText, msg.cleanText)
        }
    }

    suspend fun getUniqueMessagesList(timeMs: Long? = null): List<Message> = withContext(Dispatchers.IO) {
        val entities = if (timeMs != null) {
            messageDao.getUniqueMessagesAfterTimeOneShot(timeMs)
        } else {
            messageDao.getUniqueMessagesForSummarizing(lastTitlesUpdate.first())
        }

        entities.map { msg ->
            val source = getSource(msg.sourceId)
            Message(msg.id, msg.pubTime, msg.link, source, "", msg.cleanText)
        }
    }

    suspend fun getAllUniqueMessages(): List<Message> = withContext(Dispatchers.IO) {
        val entities = messageDao.getAllUniqueMessagesOneShot()

        entities.map { msg ->
            val source = getSource(msg.sourceId)
            Message(msg.id, msg.pubTime, msg.link, source, "", msg.cleanText)
        }
    }

    suspend fun getTitlesUpdateTimeMarks(): List<Long> = withContext(Dispatchers.IO) {
        return@withContext titleDao.getAllUpdateTimes().distinct().sortedDescending()
    }

    suspend fun getTargetWindowTimeMark(windowMs: Long = 4 * 3600 * 1000L): Long? = withContext(
        Dispatchers.IO) {
        val currentTime = System.currentTimeMillis()
        if ((currentTime - lastTitlesUpdate.first()) >= windowMs) return@withContext null
        return@withContext getTitlesUpdateTimeMarks().firstOrNull { currentTime - it >= windowMs }
    }

    suspend fun getAllUsedMessageIds(windowMs: Long? = null, targetMs: Long? = null): List<Long> = withContext(Dispatchers.IO) {
        val time = when (windowMs) {
            null -> targetMs
            else -> System.currentTimeMillis() - windowMs
        }
        return@withContext messageDao.getAllUsedMessages(time).distinct()
    }

//    suspend fun findLastChild(titleId: Long): Long = withContext(Dispatchers.IO) {
//        var selectedTopic = titleId
//        var childTopic = titleDao.getChildTitle(selectedTopic)?.id
//        var depth = 0
//        val maxDepth = 15
//        while (childTopic != null && depth <= maxDepth) {
//            depth++
//            selectedTopic = childTopic
//            childTopic = titleDao.getChildTitle(selectedTopic)?.id
//        }
//        return@withContext selectedTopic
//    }
//
//    suspend fun getCleanTextsInWindow(timeStart: Long, timeEnd: Long): List<String> = withContext(Dispatchers.IO) {
//        messageDao.getCleanTextsInWindow(timeStart, timeEnd)
//    }

    suspend fun getMessagesInWindow(timeStart: Long, timeEnd: Long): List<MessageEntity> = withContext(
        Dispatchers.IO) {
        messageDao.getMessagesInWindow(timeStart, timeEnd)
    }

    suspend fun getMessageByLink(link: String): Message? = withContext(Dispatchers.IO) {
        when (val mess = messageDao.getMessageByLink(link)) {
            null -> return@withContext null
            else -> {
                Message(
                    mess.id,
                    mess.pubTime,
                    mess.link,
                    getSource(mess.sourceId),
                    mess.originalText,
                    mess.cleanText
                )
            }
        }
    }

//    suspend fun getProcessedMessageIds(sinceMs: Long): Set<Long> = withContext(Dispatchers.IO) {
//        val recentTitles = titleDao.getChildfreeTitlesFlow().first()
//            .filter { titleDao.getChildTitle(it.id) == null && it.eventTime >= sinceMs && it.status != TitleStatus.PROCESSING.statusId }
//        val ids = mutableSetOf<Long>()
//        for (title in recentTitles) {
//            ids.addAll(titleDao.getMessageIdsForTitle(title.id))
//        }
//        ids
//    }

    suspend fun addTitle(
        newTimeVal: Long,
        newTitle: String,
        summary: String,
        messageIds: List<Long>,
        status: TitleStatus = TitleStatus.DEFAULT,
        keywords: List<String> = emptyList(),
        isBlitz: Boolean = false,
        parentId: Long? = null
    ): Long = withContext(Dispatchers.IO) {
        val titleEntity = TitleEntity(
            title = newTitle,
            summary = summary,
            eventTime = newTimeVal,
            updateTime = newTimeVal,
            status = status.statusId,
            isRead = false,
            isPinned = false,
            importanceWeight = 0,
            keywords = keywords,
            isBlitz = isBlitz
        )
        val titleId = titleDao.insert(titleEntity)

        val existing = getMessages(ids = messageIds)?.map { it.id }?.distinct() ?: emptyList()

        messageIds.distinct().forEach { msgId ->
            if (existing.contains(msgId)) { titleDao.insertTitleMessageMap(TitleMessageMap(titleId, msgId)) }
        }

        if (parentId != null) {
            try {
                titleDao.insertRelatedMapSafe(titleId, parentId)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to insert title relation", e)
            }
        }

        titleId
    }

    suspend fun updateTitle(
        id: Long,
        newTitle: String,
        summary: String,
        status: Int = 0,
        newEventTime: Long? = null,
        parentId: Long? = null,
        macroTag: String? = null,
        isBlitz: Boolean = false,
        newMessageIds: List<Long>? = null,
        newWeight: Int? = null
    ) = withContext(Dispatchers.IO) {
        val existing = titleDao.getTitleById(id) ?: return@withContext
        val updatedEntity = existing.copy(
            title = newTitle,
            summary = summary,
            eventTime = newEventTime ?: existing.eventTime,
            status = status,
            keywords = if (macroTag != null) (listOf(macroTag) + existing.keywords).distinctBy { it.lowercase() } else existing.keywords,
            isBlitz = isBlitz,
            importanceWeight = newWeight ?: existing.importanceWeight
        )
        titleDao.update(updatedEntity)

        if (parentId != null) {
            try {
                titleDao.insertRelatedMapSafe(id, parentId)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to insert title relation", e)
            }
        }

        if (!newMessageIds.isNullOrEmpty()) {
            val existing = getMessages(ids = newMessageIds)?.map { it.id }?.distinct() ?: emptyList()

            newMessageIds.distinct().forEach { msgId ->
                if (existing.contains(msgId)) { titleDao.insertTitleMessageMap(TitleMessageMap(id, msgId)) }
            }
        }
    }

    suspend fun getTitlesWithStatus(processingStatusId: Int): List<NewsSummarizer.Topics> = withContext(Dispatchers.IO) {
        val validTitles = titleDao.getTitlesNotProcessing(processingStatusId)

        validTitles.map { entity ->
            val messageIds = titleDao.getMessageIdsForTitle(entity.id)
            NewsSummarizer.Topics(
                title = entity.title,
                ids = messageIds,
                id = entity.id
            )
        }
    }

    suspend fun getTitleById(id: Long): TitleEntity? {
        return titleDao.getTitleById(id)
    }

    suspend fun getRecentTitlesForStorylines(sinceMs: Long): List<TitleEntity> = withContext(Dispatchers.IO) {
        titleDao.getChildfreeTitlesFlow().first()
            .filter { it.eventTime >= sinceMs && it.status != TitleStatus.PROCESSING.statusId }
    }

    suspend fun getTitlesCount(): Int = withContext(Dispatchers.IO) {
        titleDao.getAllTitlesFlow().first().size
    }

    suspend fun deleteTitleById(id: Long) = withContext(Dispatchers.IO) {
        titleDao.deleteById(id)
    }

    suspend fun deleteTitlesWithStatus(status: TitleStatus)  = withContext(Dispatchers.IO) {
        titleDao.deleteWithStatus(status.statusId)
    }

    suspend fun getRssName(link: String): String? {
        return SourceResolver.resolveSourceDetails(link)?.name
    }

    fun setCurrentTab(newTab: TabScreen) { _selectedTab.value = newTab }

    fun setDarkTheme(newValue: DarkTheme) = updateSetting { it.copy(darkTheme = newValue) }
    fun setAppTheme(newValue: AppTheme) = updateSetting { it.copy(appTheme = newValue) }
    fun setExpandSources(newValue: Boolean) = updateSetting { it.copy(expandSources = newValue) }
    fun setTitleSorting(newValue: TitleSorting) = updateSetting { it.copy(titlesSorting = newValue) }
    fun setTitlesNum(newValue: HeadersNum) = updateSetting { it.copy(titlesNum = newValue) }
    fun setTitlesPeriod(newValue: TitlesPeriod) = updateSetting { it.copy(titlesPeriod = newValue) }
    fun setTitlesKeeping(newValue: TitlesKeeping) = updateSetting { it.copy(titlesKeeping = newValue) }
    fun setLlmModel(newValue: LlmModelOption) = updateSetting {
        it.copy(
            selectedModelId = newValue.id,
            llmModel = GeminiModelOption.fromKey(newValue.id)
        )
    }
    fun setLlmModel(newValue: GeminiModelOption) = updateSetting {
        it.copy(
            selectedModelId = newValue.apiModelName,
            llmModel = newValue
        )
    }
    fun getThinkingLevelForModel(modelId: String): String? {
        val params = RemoteConfigManager.current.effectiveLlmParams(modelId)
        val userSaved = if (::modelThinkingLevels.isInitialized) modelThinkingLevels.value[modelId] else null
        if (!userSaved.isNullOrBlank() && params.supportedThinkingLevels.any { it.equals(userSaved, ignoreCase = true) }) {
            return userSaved.trim().lowercase()
        }
        return params.thinkingLevel?.lowercase()
    }
    fun setThinkingLevelForModel(modelId: String, level: String) = updateSetting { settings ->
        val normalizedModelId = modelId.trim()
        val normalizedLevel = level.trim().lowercase()
        if (normalizedModelId.isBlank() || normalizedLevel.isBlank()) {
            settings
        } else {
            val currentMap = settings.modelThinkingLevels.toMutableMap()
            currentMap[normalizedModelId] = normalizedLevel
            settings.copy(modelThinkingLevels = currentMap)
        }
    }
    fun setTitlesAutoUpdateFrequency(newValue: AutoUpdateFrequency) = updateSetting { it.copy(titlesAutoUpdateFrequency = newValue) }
    fun setUserApiKeys(keys: List<String>) = updateSetting { current ->
        val limits = RemoteConfigManager.current.clientLimits
        val cleaned = keys
            .map { it.trim() }
            .filter { it.isNotBlank() && it != DEFAULT_GEMINI_API_KEY && !isLegacyDefaultGeminiKey(it) }
            .distinct()
            .take(limits.maxUserKeys)

        if (cleaned.isEmpty()) {
            val maxServerTitles = limits.maxTitlesServerPool
            val clampedTitlesNum = if (current.titlesNum.num > maxServerTitles) {
                HeadersNum.entries.lastOrNull { it.num <= maxServerTitles } ?: HeadersNum.NUM_10
            } else {
                current.titlesNum
            }
            current.copy(
                userApiKey = "",
                additionalApiKeys = emptyList(),
                selectedModelId = defaultModelOption.id,
                llmModel = defaultModel,
                filterTopics = false,
                titlesNum = clampedTitlesNum
            )
        } else {
            current.copy(
                userApiKey = cleaned.first(),
                additionalApiKeys = cleaned.drop(1)
            )
        }
    }
    fun setShowDates(newValue: Boolean) = updateSetting { it.copy(showDates = newValue) }
    fun setSanitizeCopiedText(newValue: Boolean) = updateSetting { it.copy(sanitizeCopiedText = newValue) }
    fun setSaveUnreadTitles(newValue: Boolean) = updateSetting { it.copy(saveUnreadTitles = newValue) }
    fun setEnableUpdateNotification(newValue: Boolean) = updateSetting { it.copy(enableUpdateNotification = newValue) }
    fun setEnableEventsNotification(newValue: Boolean) = updateSetting { it.copy(enableBurstNotification = newValue) }

    fun setDoNotBlockSources(newValue: Boolean) = updateSetting { it.copy(doNotBlockSources = newValue) }
    fun setImageCacheSize(newValue: CacheSizeOption) = updateSetting { it.copy(imageCacheSize = newValue) }
    fun setVideoCacheSize(newValue: CacheSizeOption) = updateSetting { it.copy(videoCacheSize = newValue) }
    fun setVideoThumbCacheSize(newValue: CacheSizeOption) = updateSetting { it.copy(videoThumbCacheSize = newValue) }

    fun setRssUpdateInterval(context: Context, newValue: Int) {
        externalScope.launch {
            settingsManager.updateSettings { it.copy(rssUpdateInterval = newValue) }
            AlarmScheduler.cancel(context, true)
            setParserUpdate(context, intervalMin = newValue.toLong())
        }
    }

    fun setLastRssUpdate(newValue: Long) = updateSetting { it.copy(lastRssUpdate = newValue) }
    fun setProxyEnabled(newValue: Boolean) = updateSetting { it.copy(enableProxy = newValue) }
    fun setLastTitlesUpdate(newValue: Long) = updateSetting { it.copy(lastTitlesUpdate = newValue) }
    fun setUpdatingTitles(newValue: Boolean) { _updatingTitles.value = newValue }
    fun setUpdatingState(newValue: UpdatingState) { _updatingState.value = newValue }
    fun setUpdatingProgress(newValue: Float) { _updatingProgress.value = newValue.coerceIn(0f, 1f) }
    fun setBannedNews(newValue: Set<String>) = updateSetting { it.copy(bannedNews = newValue) }

    fun addBannedNew(newValue: String) {
        if (!bannedNewsFlow.value.contains(newValue) && bannedNewsFlow.value.size <= 40) {
            updateSetting { it.copy(bannedNews = it.bannedNews + newValue) }
        }
    }

    fun delBannedNew(value: String) {
        if (bannedNewsFlow.value.contains(value)) {
            updateSetting { it.copy(bannedNews = it.bannedNews - value) }
            externalScope.launch {
                val found = themes.first().find { it.theme == value }
                if (found != null) deleteTheme(value)
            }
        }
    }

    fun setCompactTab(newValue: Boolean) = updateSetting { it.copy(compactTabBar = newValue) }
    fun setLeftHandedMode(newValue: Boolean) = updateSetting { it.copy(leftHandedMode = newValue) }
    fun setSaveOnCancel(newValue: Boolean) = updateSetting { it.copy(saveOnCancel = newValue) }
    fun setFilterTopics(newValue: Boolean) = updateSetting { it.copy(filterTopics = newValue) }
    fun setInnerTimestamps(newValue: Boolean) = updateSetting { it.copy(innerTimestamps = newValue) }
    fun setShowSnippets(newValue: Boolean) = updateSetting { it.copy(showSnippets = newValue) }
    fun setTitlesAlarmUpdate(newValue: Boolean) = updateSetting { it.copy(titlesAutoUpdate = newValue) }
    fun setTitlesAlarmMins(newValue: Int) = updateSetting { it.copy(titlesAlarmTimeMins = newValue) }

    fun setExactAlarmsAllowed(newValue: Boolean) {
        externalScope.launch {
            settingsManager.updateSettings { it.copy(alarmsAllowed = newValue, titlesAutoUpdate = if(!newValue) false else it.titlesAutoUpdate) }
        }
    }

    fun setNotificationsGranted(newValue: Boolean) {
        externalScope.launch {
            settingsManager.updateSettings { it.copy(notificationsGranted = newValue, titlesAutoUpdate = if (!newValue) false else it.titlesAutoUpdate,
            enableUpdateNotification = if (!newValue) false else it.enableUpdateNotification) }
        }
    }

    fun setCurrentLanguage(newValue: String) = updateSetting { it.copy(currentLanguage = newValue) }
    fun setParserBatchSize(newValue: Int) = updateSetting { it.copy(parserBatchSize = newValue) }

    fun setStoppedManually(value: Boolean) {
        _stoppedManually.value = value
        _updatingProgress.value = 0f
    }

    fun setShowSummaryTooltip(value: Boolean) {
        _showSummaryTooltip.value = value
    }

    fun setTooltipState(value: TooltipOptions) {
        if (value == TooltipOptions.Default) return

        synchronized(tooltipQueueLock) {
            if (::isOnline.isInitialized && isOnline.value == false && value.isServerError) {
                return
            }

            val currentList = _tooltipQueue.value.toMutableList()

            val existingIndex = when {
                value.isNetworkStatus -> currentList.indexOfFirst { it.isNetworkStatus }
                value.isServerError -> currentList.indexOfFirst { it.isServerError }
                value.isModelNotice -> currentList.indexOfFirst {
                    it.isModelNotice && it.modelNoticeKeyNumber == value.modelNoticeKeyNumber
                }
                value == TooltipOptions.SummaryTooltip -> currentList.indexOfFirst {
                    it == TooltipOptions.SummaryTooltip || it.isModelNotice
                }
                else -> -1
            }

            if (value.isServerError) {
                currentList.removeAll { it.isServerError }
            }

            if (value.isNetworkStatus) {
                currentList.removeAll { it.isNetworkStatus }
            }

            if (value.isModelNotice) {
                currentList.removeAll {
                    it.isModelNotice && it.modelNoticeKeyNumber == value.modelNoticeKeyNumber
                }
            }

            if (value == TooltipOptions.SummaryTooltip) {
                currentList.removeAll { it == TooltipOptions.SummaryTooltip || it.isModelNotice }
            }

            if (existingIndex >= 0) {
                currentList.add(existingIndex.coerceAtMost(currentList.size), value)
            } else {
                currentList.add(value)
            }
            _tooltipQueue.value = currentList
        }
    }

    fun clearSummarizationTooltips() {
        synchronized(tooltipQueueLock) {
            val currentList = _tooltipQueue.value
            val filtered = currentList.filterNot { it == TooltipOptions.SummaryTooltip || it.isModelNotice }
            if (filtered.size != currentList.size) {
                _tooltipQueue.value = filtered
            }
        }
    }

    fun consumeTooltip(value: TooltipOptions) {
        synchronized(tooltipQueueLock) {
            val currentList = _tooltipQueue.value.toMutableList()
            currentList.remove(value)
            _tooltipQueue.value = currentList
        }
    }

    suspend fun checkGatewayHealthStatus(): GatewayHealthStatus {
        if (GATEWAY_ADDRESS.isBlank()) {
            setTooltipState(TooltipOptions.ServerUnavailable)
            return GatewayHealthStatus()
        }
        val status = networkMonitor.checkGatewayHealth(GATEWAY_ADDRESS)
        if (!status.isAllHealthy) {
            setTooltipState(TooltipOptions.ServerUnavailable)
        }
        return status
    }

    suspend fun checkHubHealth(): Boolean {
        return networkMonitor.checkHubHealth(GATEWAY_ADDRESS)
    }

    suspend fun checkParserHealth(): Boolean {
        return networkMonitor.checkParserHealth(GATEWAY_ADDRESS)
    }

    suspend fun checkServersHealth(): Boolean {
        return checkGatewayHealthStatus().isAllHealthy
    }

    fun saveLastError(failure: SummarizationResult.Failure) {
        if (failure.type == SummarizationErrorType.JOB_CANCELLED && _stoppedManually.value) {
            _stoppedManually.value = false
        } else {
            externalScope.launch { settingsManager.saveLastError(failure) }
        }
    }

    fun clearError() {
        externalScope.launch { settingsManager.clearLastError() }
    }

    fun setFailedTitles(count: Int) {
        _failedTitles.value = count
    }

    fun updateModelBatchConfig(config: ModelBatchConfig) {
        externalScope.launch(Dispatchers.IO) {
            settingsManager.updateModelBatchConfig(config)
        }
    }

    fun modifyModelBatchConfig(
        model: GeminiModelOption,
        transform: (ModelBatchConfig) -> ModelBatchConfig
    ) {
        externalScope.launch(Dispatchers.IO) {
            settingsManager.modifyModelBatchConfig(model, transform)
        }
    }

    fun getDynamicModelBatchConfig(modelId: String): DynamicModelBatchConfig {
        val dynamic = dynamicModelBatchInfo.value[modelId]
        if (dynamic != null) return dynamic
        val legacy = modelBatchInfo.value.find { it.model.apiModelName == modelId }
        return legacy?.let {
            DynamicModelBatchConfig(
                modelId = modelId,
                kSafeMessages = it.kSafeMessages,
                kSafeTokens = it.kSafeTokens,
                kSafeTopics = it.kSafeTopics,
                kSafeBlitz = it.kSafeBlitz,
                successMessagesCount = it.successMessagesCount,
                successTokensCount = it.successTokensCount
            )
        } ?: DynamicModelBatchConfig(modelId = modelId)
    }

    fun modifyDynamicModelBatchConfig(
        modelId: String,
        transform: (DynamicModelBatchConfig) -> DynamicModelBatchConfig
    ) {
        externalScope.launch(Dispatchers.IO) {
            settingsManager.modifyDynamicModelBatchConfig(modelId, transform)
        }
    }

    fun cancelTitlesAutoUpdates(context: Context) {
        AlarmScheduler.cancel(context)
    }

    fun getAppContext(): Context {
        return _context.value ?: throw IllegalStateException("MewsRepository not initialized via initialize()")
    }

    fun planTitlesUpdate(context: Context, explicitTimeMins: Int? = null, alarmUpdateValue: Boolean? = null) {
        val alarmUpdatePlanned = alarmUpdateValue ?: titlesAlarmUpdate.value
        if (alarmUpdatePlanned) {
            val updateFrequencyHours = titlesAutoUpdateFrequency.value.num

            val updateTimeMins = explicitTimeMins ?: titlesAlarmTimeMins.value

            val nextRunTime = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, updateTimeMins / 60)
                set(Calendar.MINUTE, updateTimeMins % 60)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            while (nextRunTime.before(Calendar.getInstance())) {
                nextRunTime.add(Calendar.HOUR_OF_DAY, updateFrequencyHours)
            }

            val nextRunTimeMillis = nextRunTime.timeInMillis
            AlarmScheduler.schedule(context, nextRunTimeMillis)

            println("MewsRepository: Следующее обновление запланировано на ${Date(nextRunTimeMillis)}")

        } else {
            AlarmScheduler.cancel(context)
            println("MewsRepository: Автообновление отключено, запланированные задачи отменены.")
        }
    }

    private fun updateSetting(transform: (AppSettings) -> AppSettings) {
        externalScope.launch {
            settingsManager.updateSettings(transform)
        }
    }

    private fun setContext(context: Context) {
        _context.value = context
    }

    fun getStringResource(id: Int): String? {
        return _context.value?.getString(id)
    }

    suspend fun getSourcesQueue(): List<SourceEntity> = withContext(Dispatchers.IO) {
        val doNotBlock = doNotBlockSources.first()
        sourceDao.getAllSourcesFlow().first()
            .filter { it.errCount < MAX_SOURCE_ERRORS || doNotBlock }
            .sortedBy { it.lastSyncTime }
    }

    suspend fun getMaxPubTimeForSource(sourceId: Long): Long? = withContext(Dispatchers.IO) {
        messageDao.getMaxPubTimeForSource(sourceId)
    }

    suspend fun getAllSourceEntities(): List<SourceEntity> = withContext(Dispatchers.IO) {
        sourceDao.getAllSourcesFlow().first()
    }

    suspend fun updateSourceEtag(sourceId: Long, etag: String?) = withContext(Dispatchers.IO) {
        sourceDao.updateEtag(sourceId, etag)
    }

    suspend fun updateSourceLastSyncTime(sourceId: Long, syncTime: Long) = withContext(Dispatchers.IO) {
        sourceDao.updateLastSyncTime(sourceId, syncTime)
    }

    suspend fun insertBatchAndUpdateSourceTime(
        messages: List<MessageEntity>,
        sourceId: Long,
        syncTime: Long
    ): List<Long> = withContext(Dispatchers.IO) {
        database.insertBatchAndUpdateSourceTime(messages, sourceId, syncTime)
    }

    suspend fun incrementErrorCount(sourceId: Long) = withContext(Dispatchers.IO) {
        sourceDao.incrementErrorCount(sourceId)
    }

    suspend fun resetErrorCount(sourceId: Long) = withContext(Dispatchers.IO) {
        sourceDao.resetErrorCount(sourceId)
    }

    fun resetAllSourceErrors() {
        externalScope.launch(Dispatchers.IO) {
            sourceDao.resetAllErrorCounts()
        }
    }

    fun upsertTheme(theme: ThemeEntity) {
        externalScope.launch(Dispatchers.IO) {
            themesDao.upsertTheme(theme)
        }
    }

    fun addThemeTimesSeen(theme: String, additionalTimes: Long) {
        externalScope.launch(Dispatchers.IO) {
            themesDao.addTimesSeen(theme, additionalTimes)
        }
    }

    private val themeMutex = Mutex()

    suspend fun addTheme(theme: String) = themeMutex.withLock {
        withContext(Dispatchers.IO) {
            val existing = themesDao.getTheme(theme)
            if (existing == null) {
                themesDao.upsertTheme(
                    ThemeEntity(
                        theme = theme,
                        place = 0,
                        timesSeen = 1
                    )
                )
            } else {
                themesDao.addTimesSeen(theme, 1)
            }
        }
    }

    fun setThemePlace(theme: String, newPlace: Int) {
        externalScope.launch(Dispatchers.IO) {
            themesDao.setPlace(theme, newPlace)
        }
    }

    fun deleteTheme(theme: String) {
        externalScope.launch(Dispatchers.IO) {
            themesDao.deleteTheme(theme)
        }
    }

    fun setUseThemesPriority(value: Boolean) {
        externalScope.launch(Dispatchers.IO) {
            settingsManager.updateSettings { it.copy(useThemesPriority = value) }
        }
    }

    fun deleteMessageById(id: Long) {
        externalScope.launch {
            messageDao.deleteById(id)
        }
    }

    suspend fun fetchAndCacheMediaForMessages(
        messages: List<Message>,
        sourceOccurrenceMap: Map<Long, Int> = emptyMap(),
        onProgress: ((List<MediaWithSource>) -> Unit)? = null
    ): List<MediaWithSource> = coroutineScope {
        val telegramLinks = messages.filter { it.link.contains("t.me") }
        val websiteLinks = messages.filter { !it.link.contains("t.me") }

        val telegramDeferreds = if (telegramLinks.isNotEmpty()) {
            val scraper = com.rds.mews.core.TelegramRssClient()
            telegramLinks.map { message ->
                async(Dispatchers.IO) {
                    try {
                        withTimeoutOrNull(3000L.milliseconds) {
                            val scraped = scraper.scrapeEmbedMediaWithThumbnails(message.link)
                            if (scraped.isNotEmpty()) {
                                val raw = scraped.map { media ->
                                    MediaWithSource(
                                        mediaLink = media.url,
                                        message = message,
                                        thumbnailUrl = media.thumbnailUrl
                                    )
                                }
                                MediaUrlExtractor.deduplicateMediaWithSource(raw)
                            } else emptyList()
                        } ?: emptyList()
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        emptyList()
                    }
                }
            }
        } else emptyList()

        val websiteHttpClient = if (websiteLinks.isNotEmpty()) {
            SharedHttpClient.createInstance()
        } else null

        val websiteDeferreds = if (websiteLinks.isNotEmpty() && websiteHttpClient != null) {
            websiteLinks.map { message ->
                async(Dispatchers.IO) {
                    try {
                        withTimeoutOrNull(3500L.milliseconds) {
                            val pageDetails = com.rds.mews.core.parser.HtmlExtractorFallback.fetchPageDetails(getAppContext(), message.link, websiteHttpClient)
                            if (pageDetails != null && pageDetails.mediaUrls.isNotEmpty()) {
                                val mediaUrls = pageDetails.mediaUrls
                                val mediaThumbs = pageDetails.mediaThumbnails
                                messageDao.updateMediaUrls(message.id, mediaUrls)
                                mediaUrls.map { url ->
                                    val key = MediaUrlExtractor.getCanonicalKey(url)
                                    MediaWithSource(
                                        mediaLink = url,
                                        message = message,
                                        thumbnailUrl = mediaThumbs[key]
                                    )
                                }
                            } else emptyList()
                        } ?: emptyList()
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        emptyList()
                    }
                }
            }
        } else emptyList()

        val scrapedMedia = try {
            (telegramDeferreds + websiteDeferreds).awaitAll().flatten()
        } finally {
            websiteHttpClient?.close()
        }

        val dedupedUrlMedia = MediaUrlExtractor.deduplicateMediaWithSource(scrapedMedia)
        if (onProgress != null && dedupedUrlMedia.isNotEmpty()) {
            onProgress(dedupedUrlMedia)
        }
        try {
            deduplicateMediaWithDHash(
                items = dedupedUrlMedia,
                sourceOccurrenceMap = sourceOccurrenceMap,
                onProgress = onProgress
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            dedupedUrlMedia
        }
    }

    suspend fun fetchSampledHistoricalMediaForSource(sourceId: Long): List<List<String>> = withContext(Dispatchers.IO) {
        val messages = messageDao.getMediaMessagesForSource(sourceId)
        if (messages.isEmpty()) return@withContext emptyList()
        if (messages.size <= 10) {
            return@withContext messages.map { it.mediaUrls }
        }

        val minTime = messages.minOfOrNull { it.pubTime } ?: 0L
        val maxTime = messages.maxOfOrNull { it.pubTime } ?: 0L
        val timeSpan = maxTime - minTime

        if (timeSpan <= 0L) {
            return@withContext messages.take(10).map { it.mediaUrls }
        }

        val bucketDuration = timeSpan.toDouble() / 10.0
        val sampled = mutableListOf<List<String>>()
        val usedMessageIds = mutableSetOf<Long>()

        for (i in 0 until 10) {
            val targetTime = minTime + (i * bucketDuration) + (bucketDuration / 2.0)
            val closestMessage = messages
                .filterNot { it.id in usedMessageIds }
                .minByOrNull { kotlin.math.abs(it.pubTime - targetTime) }

            if (closestMessage != null) {
                usedMessageIds.add(closestMessage.id)
                sampled.add(closestMessage.mediaUrls)
            }
        }

        if (sampled.isEmpty()) {
            messages.take(10).map { it.mediaUrls }
        } else {
            sampled
        }
    }

    suspend fun deduplicateMediaWithDHash(
        items: List<MediaWithSource>,
        sourceOccurrenceMap: Map<Long, Int> = emptyMap(),
        onProgress: ((List<MediaWithSource>) -> Unit)? = null
    ): List<MediaWithSource> = withContext(Dispatchers.IO) {
        com.rds.mews.core.media.MediaDeduplicator.filterAndDeduplicateMedia(
            context = getAppContext(),
            items = items,
            sourceOccurrenceInHighlighted = sourceOccurrenceMap,
            fetchSampledHistoricalMedia = { sourceId -> fetchSampledHistoricalMediaForSource(sourceId) },
            onProgress = onProgress
        )
    }

    private fun formatWebsiteUrl(url: String): String {
        return if (!url.startsWith("http://") && !url.startsWith("https://")) {
            "https://$url"
        } else {
            url
        }
    }
}
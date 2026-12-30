package com.rds.mews.ui.grids

import com.rds.mews.ui.custom_elements.bottom_sheet.ApiKeyBottomSheet
import com.rds.mews.ui.custom_elements.bottom_sheet.CustomErrorBottomSheet
import com.rds.mews.ui.custom_elements.bottom_sheet.SettingsListBottomSheet
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.net.toUri
import com.rds.mews.core.config.RemoteUpdateConfig
import com.rds.mews.core.config.isValidHttpUrl
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rds.mews.R
import com.rds.mews.localcore.*
import com.rds.mews.ui.adaptive.LocalAdaptiveLayoutInfo
import com.rds.mews.ui.custom_elements.AnimatedKeywordItem
import com.rds.mews.ui.custom_elements.CustomBottomFootnote
import com.rds.mews.ui.custom_elements.CustomSwitch
import com.rds.mews.ui.custom_elements.CustomTextButton
import com.rds.mews.ui.custom_elements.DropdownButton
import com.rds.mews.ui.custom_elements.ExpandableContainer
import com.rds.mews.ui.custom_elements.SettingsItem
import com.rds.mews.ui.custom_elements.bottom_sheet.ReorderableButtonsBottomSheet
import com.rds.mews.ui.custom_elements.customHeader
import com.rds.mews.ui.theme.Shapes
import com.rds.mews.viewmodels.SettingsUiEffect
import com.rds.mews.viewmodels.SettingsViewModel

@Composable
fun SettingsScreen(
    gridState: LazyGridState,
    modifier: Modifier,
    viewModel: SettingsViewModel,
    bottomSpacer: Dp
) {
    val density = LocalDensity.current
    val context = LocalContext.current

    LaunchedEffect(viewModel, context) {
        viewModel.uiEffects.collect { effect ->
            when (effect) {
                SettingsUiEffect.RequestNotificationPermission -> {
                    context.findActivityOrNull()?.let { activity ->
                        handleNotificationsPermissionRequest(
                            activity = activity,
                            onShouldShowDialog = { viewModel.setShowNotificationsSheet(true) }
                        )
                    }
                }
            }
        }
    }

    val autoupdateScreenOpened by viewModel.autoUpdateScreenOpened.collectAsStateWithLifecycle()
    val bannedNewsScreenOpened by viewModel.bannedNewsScreenOpened.collectAsStateWithLifecycle()
    val geminiScreenOpened by viewModel.geminiScreenOpened.collectAsStateWithLifecycle()

    val remoteConfig by viewModel.remoteConfig.collectAsStateWithLifecycle()
    val remoteNotifications by viewModel.remoteNotifications.collectAsStateWithLifecycle()
    val geminiModels by viewModel.geminiModels.collectAsStateWithLifecycle()
    val defaultGeminiModel by viewModel.defaultGeminiModel.collectAsStateWithLifecycle()

    val geminiBuffer by viewModel.geminiKeyBuffer.collectAsStateWithLifecycle()
    val isApiKeyValid by viewModel.isApiKeyCorrect.collectAsStateWithLifecycle()

    val groupStates by viewModel.groupStates.collectAsStateWithLifecycle()

    val themes by viewModel.currentThemes.collectAsStateWithLifecycle()
    val useThemesPriority by viewModel.useThemesPriority.collectAsStateWithLifecycle()

    val showDates by viewModel.showDates.collectAsStateWithLifecycle()
    val compactTab by viewModel.compactTabBar.collectAsStateWithLifecycle()
    val leftHandedMode by viewModel.leftHandedMode.collectAsStateWithLifecycle()
    val appTheme by viewModel.appTheme.collectAsStateWithLifecycle()
    val saveOnCancel by viewModel.saveOnCancel.collectAsStateWithLifecycle()
    val filterTopics by viewModel.filterTopics.collectAsStateWithLifecycle()
    val titlesSorting by viewModel.titlesSorting.collectAsStateWithLifecycle()
    val titlesNum by viewModel.titlesNum.collectAsStateWithLifecycle()
    val geminiApiText by viewModel.userApi.collectAsStateWithLifecycle()
    val currentLlmModel by viewModel.currentLlm.collectAsStateWithLifecycle()
    val titlesPeriod by viewModel.titlesPeriod.collectAsStateWithLifecycle()
    val titlesKeeping by viewModel.titlesKeeping.collectAsStateWithLifecycle()
    val rssUpdateInterval by viewModel.rssUpdateInterval.collectAsStateWithLifecycle()
    val innerTime by viewModel.innerTime.collectAsStateWithLifecycle()
    val showSnippets by viewModel.showSnippets.collectAsStateWithLifecycle()
    val titlesAlarmUpdate by viewModel.titlesAlarmUpdate.collectAsStateWithLifecycle()
    val alarmMins by viewModel.titlesAlarmMins.collectAsStateWithLifecycle()
    val alarmFrequency by viewModel.titlesUpdateFrequency.collectAsStateWithLifecycle()
    val bannedNews by viewModel.bannedNews.collectAsStateWithLifecycle()
    val proxyEnabled by viewModel.proxyEnabled.collectAsStateWithLifecycle()
    val showAlarmsSheet by viewModel.showAlarmsSheet.collectAsStateWithLifecycle()
    val showNotificationsSheet by viewModel.showNotificationSheet.collectAsStateWithLifecycle()
    val isApiKeyDefault by viewModel.isKeyDefault.collectAsStateWithLifecycle()
    val darkTheme by viewModel.darkTheme.collectAsStateWithLifecycle()
    val expandSources by viewModel.expandSources.collectAsStateWithLifecycle()
    val copyPlainText by viewModel.copyPlainText.collectAsStateWithLifecycle()
    val keepUnreadTitles by viewModel.keepUnreadTitles.collectAsStateWithLifecycle()
    val updateNotifications by viewModel.enableUpdateNotifications.collectAsStateWithLifecycle()
    val eventsNotifications by viewModel.enableEventsNotifications.collectAsStateWithLifecycle()
    val doNotBlockSources by viewModel.doNotBlockSources.collectAsStateWithLifecycle()
    val imageCacheSize by viewModel.imageCacheSize.collectAsStateWithLifecycle()
    val videoCacheSize by viewModel.videoCacheSize.collectAsStateWithLifecycle()
    val videoThumbCacheSize by viewModel.videoThumbCacheSize.collectAsStateWithLifecycle()
    val hasCustomApiKeys by viewModel.hasCustomApiKeys.collectAsStateWithLifecycle()
    val currentThinkingLevel by viewModel.currentThinkingLevel.collectAsStateWithLifecycle()
    val supportedThinkingLevels by viewModel.supportedThinkingLevels.collectAsStateWithLifecycle()
    val thinkingLevelLabels by viewModel.thinkingLevelLabels.collectAsStateWithLifecycle()

    val state = SettingsUiState(
        themes = themes,
        useThemesPriority = useThemesPriority,
        autoUpdateScreenOpened = autoupdateScreenOpened,
        bannedNewsScreenOpened = bannedNewsScreenOpened,
        geminiKeyScreenOpened = geminiScreenOpened,
        showDates = showDates,
        expandSources = expandSources,
        compactTab = compactTab,
        leftHandedMode = leftHandedMode,
        darkTheme = darkTheme,
        appTheme = appTheme,
        saveOnCancel = saveOnCancel,
        filterTopics = filterTopics,
        titlesSorting = titlesSorting,
        headersNum = titlesNum,
        geminiApiText = geminiApiText,
        currentLlmModel = currentLlmModel,
        titlesPeriod = titlesPeriod,
        titlesKeeping = titlesKeeping,
        rssUpdateInterval = rssUpdateInterval,
        doNotBlockSources = doNotBlockSources,
        innerTime = innerTime,
        showSnippets = showSnippets,
        titlesAlarmUpdate = titlesAlarmUpdate,
        alarmMins = alarmMins,
        alarmFrequency = alarmFrequency,
        bannedNews = bannedNews,
        proxyEnabled = proxyEnabled,
        maxTitlesServerPool = remoteConfig.clientLimits.maxTitlesServerPool,
        showAlarmsSheet = showAlarmsSheet,
        showNotificationsSheet = showNotificationsSheet,
        defaultApiCheck = isApiKeyDefault,
        geminiModels = geminiModels,
        defaultGeminiModel = defaultGeminiModel,
        geminiApiBuffer = geminiBuffer,
        isApiKeyCorrect = isApiKeyValid,
        copyPlainText = copyPlainText,
        keepUnreadTitles = keepUnreadTitles,
        enableUpdateNotifications = updateNotifications,
        enableEventsNotification = eventsNotifications,
        darkThemes = viewModel.darkThemes,
        appThemes = viewModel.appThemes,
        titleSortingList = viewModel.titleSortingList,
        headersNumList = viewModel.headersNumList,
        titlesPeriods = viewModel.titlesPeriods,
        titlesKeepings = viewModel.titlesKeepings,
        autoUpdateFrequencies = viewModel.autoUpdateFrequencies,
        imageCacheSize = imageCacheSize,
        videoCacheSize = videoCacheSize,
        videoThumbCacheSize = videoThumbCacheSize,
        cacheSizes = viewModel.cacheSizes,
        remoteFeedback = remoteConfig.feedback,
        updateConfig = remoteNotifications.update ?: RemoteUpdateConfig(),
        isUpdateAvailable = com.rds.mews.core.config.RemoteConfigManager.isUpdateAvailable(remoteNotifications),
        hasCustomApiKeys = hasCustomApiKeys,
        currentThinkingLevel = currentThinkingLevel,
        supportedThinkingLevels = supportedThinkingLevels,
        thinkingLevelLabels = thinkingLevelLabels
    )

    val functions = remember {
        SettingsUiFunctions(
            setThemePlace = viewModel::setThemePlace,
            setUseThemesPriority = viewModel::setUseThemesPriority,
            setAutoupdateScreen = viewModel::setAutoupdateScreen,
            setBannedNewsScreen = viewModel::setBannedNewsScreen,
            setGeminiScreenOpened = viewModel::setGeminiScreen,
            setCompactTab = viewModel::setCompactTab,
            setLeftHandedMode = viewModel::setLeftHandedMode,
            setAppTheme = viewModel::setAppTheme,
            setDarkTheme = viewModel::setDarkTheme,
            setDoNotBlockSources = viewModel::setDoNotBlockSources,
            setShowDates = viewModel::setShowDates,
            setExpandSources = viewModel::setExpandSources,
            setInnerTime = viewModel::setInnerTime,
            setShowSnippets = viewModel::setShowSnippets,
            setTitlesSorting = viewModel::setTitlesSorting,
            setTitlesNum = viewModel::setTitlesNum,
            setTitlesKeeping = viewModel::setTitlesKeeping,
            setTitlesPeriod = viewModel::setTitlesPeriod,
            setRssUpdateInterval = viewModel::setRssUpdateInterval,
            setSaveOnCancel = viewModel::setSaveOnCancel,
            setFilterTopics = viewModel::setFilterTopics,
            setBannedNews = viewModel::setBannedNews,
            delBannedNews = viewModel::delBannedNews,
            setCurrentLlm = viewModel::setCurrentLlm,
            setUserGeminiApi = viewModel::setUserGeminiApi,
            resetUserGeminiApi = viewModel::resetApiKey,
            setProxyEnabled = viewModel::setProxyEnabled,
            setTitlesAlarmUpdate = viewModel::setTitlesAlarmUpdate,
            setTitlesAlarmMins = viewModel::setTitlesAlarmMins,
            setTitlesUpdFrequency = viewModel::setTitlesUpdFrequency,
            setAlarmsAllowed = viewModel::setAlarmsAllowed,
            planTitlesAutoUpdate = viewModel::planTitlesAutoUpdate,
            setShowAlarmsSheet = viewModel::setShowAlarmsSheet,
            setShowNotificationsSheet = viewModel::setShowNotificationsSheet,
            addGroupState = viewModel::addGroupState,
            changeGroupState = viewModel::changeGroupState,
            setGeminiBuffer = viewModel::setGeminiKeyBuffer,
            clearFeed = viewModel::clearFeed,
            setPlainText = viewModel::setPlainText,
            setKeepUnread = viewModel::setKeepUnread,
            setUpdateNotifications = viewModel::setUpdateNotifications,
            setEventsNotification = viewModel::setEventsNotifications,
            setImageCacheSize = viewModel::setImageCacheSize,
            setVideoCacheSize = viewModel::setVideoCacheSize,
            setVideoThumbCacheSize = viewModel::setVideoThumbCacheSize,
            openUpdateSheet = viewModel::openUpdateSheet,
            setThinkingLevel = viewModel::setThinkingLevelForCurrentModel
        )
    }

    SettingsGrid(
        gridState = gridState,
        groupStates = groupStates,
        modifier = modifier,
        density = density,
        state = state,
        functions = functions,
        bottomSpacer = bottomSpacer
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsGrid(
    gridState: LazyGridState,
    groupStates: List<SettingsGroupState>,
    modifier: Modifier,
    density: Density,
    state: SettingsUiState,
    functions: SettingsUiFunctions,
    bottomSpacer: Dp
) {
    val verticalArrangement by remember { mutableStateOf(8.dp) }
    val appearanceChapterId by remember { mutableIntStateOf(R.string.settings_chapter_appearance) }
    val sourcesChapterId by remember { mutableIntStateOf(R.string.settings_chapter_sources) }
    val titlesChapterId by remember { mutableIntStateOf(R.string.settings_chapter_titles) }
    val llmChapterId by remember { mutableIntStateOf(R.string.settings_chapter_llm) }
    val dataAndStorageChapterId by remember { mutableIntStateOf(R.string.settings_chapter_data_storage) }
    val updateChapterId by remember { mutableIntStateOf(R.string.settings_chapter_update) }

    val autoUpdateBtnState = remember { MutableTransitionState(state.autoUpdateScreenOpened) }
    val autoUpdateBtnText = stringResource(R.string.setup)
    val autoUpdateButtonInputs = remember(autoUpdateBtnText, functions) {
        TextButtonInputs(
            autoUpdateBtnText,
            action = {
                functions.setAutoupdateScreen(true)
                autoUpdateBtnState.targetState = true
            }
        )
    }

    val filterBtnState = remember { MutableTransitionState(state.bannedNewsScreenOpened) }
    val filterBtnText = stringResource(R.string.setup)
    val filterButtonInputs = remember(filterBtnText, functions) {
        TextButtonInputs(
            filterBtnText,
            action = {
                functions.setBannedNewsScreen(true)
                filterBtnState.targetState = true
            }
        )
    }

    val apiBtnState = remember { MutableTransitionState(state.geminiKeyScreenOpened) }
    val apiBtnText = stringResource(R.string.change)
    val apiButtonInputs = remember(apiBtnText, functions) {
        TextButtonInputs(
            apiBtnText,
            action = {
                functions.setGeminiScreenOpened(true)
                apiBtnState.targetState = true
            }
        )
    }

    var themesScreenOpened by rememberSaveable { mutableStateOf(false) }
    val themesBtnState = remember { MutableTransitionState(themesScreenOpened) }
    val themesBtnText = stringResource(R.string.setup)
    val themesButtonInputs = remember(themesBtnText) {
        TextButtonInputs(
            themesBtnText,
            action = {
                themesScreenOpened = true
                themesBtnState.targetState = true
            }
        )
    }

    LaunchedEffect(state.autoUpdateScreenOpened) {
        autoUpdateBtnState.targetState = state.autoUpdateScreenOpened
    }
    LaunchedEffect(state.bannedNewsScreenOpened) {
        filterBtnState.targetState = state.bannedNewsScreenOpened
    }
    LaunchedEffect(state.geminiKeyScreenOpened) {
        apiBtnState.targetState = state.geminiKeyScreenOpened
    }
    LaunchedEffect(themesScreenOpened) {
        themesBtnState.targetState = themesScreenOpened
    }

    var alarmHrsText by remember { mutableIntStateOf(state.alarmMins / 60) }
    var alarmMinsText by remember { mutableIntStateOf(state.alarmMins % 60) }
    val bottomSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val screensState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val screenScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        functions.addGroupState(appearanceChapterId, true)
        functions.addGroupState(sourcesChapterId, true)
        functions.addGroupState(titlesChapterId, true)
        functions.addGroupState(llmChapterId, true)
        functions.addGroupState(dataAndStorageChapterId, true)
        functions.addGroupState(updateChapterId, true)
    }

    LaunchedEffect(state.alarmMins) {
        alarmHrsText = state.alarmMins / 60
        alarmMinsText = state.alarmMins % 60
    }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val themesDropdownItems = state.appThemes
        .filter { theme ->
            !(theme == AppTheme.MATERIAL && Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
        }
        .map { theme ->
            stringResource(theme.themeName) to { functions.setAppTheme(theme) }
        }

    val colorSchemeDropdownItems = state.darkThemes.map { theme ->
        stringResource(theme.displayedName) to { functions.setDarkTheme(theme) }
    }

    val sortingDropdownItems = state.titleSortingList.map { sorting ->
        stringResource(sorting.stringId) to { functions.setTitlesSorting(sorting) }
    }

    LaunchedEffect(state.defaultApiCheck, state.headersNum, state.maxTitlesServerPool) {
        if (state.defaultApiCheck && state.headersNum.num > state.maxTitlesServerPool) {
            val maxAllowed = state.headersNumList.lastOrNull { it.num <= state.maxTitlesServerPool } ?: HeadersNum.NUM_10
            functions.setTitlesNum(maxAllowed)
        }
    }

    val effectiveHeadersList = if (state.defaultApiCheck) {
        state.headersNumList.filter { it.num <= state.maxTitlesServerPool }.ifEmpty { listOf(HeadersNum.NUM_10) }
    } else {
        state.headersNumList
    }
    val titlesDropdownItems = effectiveHeadersList.map { num ->
        pluralStringResource(num.stringId, num.num, num.num) to { functions.setTitlesNum(num) }
    }

    val limitationDropdownItems = state.titlesPeriods.map { period ->
        val text = when (period) {
            TitlesPeriod.ADAPTIVE -> stringResource(R.string.adaptive)
            else -> pluralStringResource(period.stringId, period.num ?: 0, period.num ?: 0)
        }
        text to { functions.setTitlesPeriod(period) }
    }
    val keepingsDropdownItems = state.titlesKeepings.map { keeping ->
        val text = pluralStringResource(keeping.stringId, count = keeping.num, keeping.num)
        text to { functions.setTitlesKeeping(keeping) }
    }

    val geminiModelDropdownItems = remember(state.geminiModels, functions) {
        state.geminiModels.map { model ->
            model.displayName to { functions.setCurrentLlm(model) }
        }
    }

    val imageCacheDropdownItems = state.cacheSizes.map { option ->
        stringResource(R.string.cache_size_mb, option.mb) to { functions.setImageCacheSize(option) }
    }
    val videoCacheDropdownItems = state.cacheSizes.map { option ->
        stringResource(R.string.cache_size_mb, option.mb) to { functions.setVideoCacheSize(option) }
    }
    val videoThumbCacheDropdownItems = state.cacheSizes.map { option ->
        stringResource(R.string.cache_size_mb, option.mb) to { functions.setVideoThumbCacheSize(option) }
    }

    val alarmHrsItems = (0..23).toList().map { num ->
        intTimeToStr(num) to {
            alarmHrsText = num
            functions.setTitlesAlarmMins(context, alarmHrsText * 60 + alarmMinsText)
        }
    }
    val alarmMinsItems = (0..59).toList().map {num ->
        intTimeToStr(num) to {
            alarmMinsText = num
            functions.setTitlesAlarmMins(context, alarmHrsText * 60 + alarmMinsText)
        }
    }

    val titlesFrequencyItems = state.autoUpdateFrequencies.map { freq ->
        pluralStringResource(freq.stringId, freq.num, freq.num) to { functions.setTitlesUpdFrequency(context, freq) }
    }

    val autoUpdateItems: List<@Composable () -> Unit> = listOf(
        {
            SettingsItem(text = stringResource(R.string.settings_titles_update_time), modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)) {
                Box {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DropdownButton(
                            buttons = alarmHrsItems.mapNotNull { (text, action) ->
                                if (!(state.alarmFrequency.num == 12 && text.toInt() > 12)) text to { action() } else null
                            },
                            density = density,
                            cornerShape = Shapes.large,
                            width = 75.dp,
                            initialSelectedIndex = alarmHrsItems.mapNotNull { (text, action) ->
                                if (!(state.alarmFrequency.num == 12 && text.toInt() > 12)) text to { action() } else null
                            }.indexOfFirst { it.first.contains(alarmHrsText.toString()) }
                        )
                        Text(
                            text = ":",
                            fontSize = 22.sp,
                            modifier = Modifier.padding(horizontal = 2.dp)
                        )
                        DropdownButton(
                            buttons = alarmMinsItems.map { (text, action) ->
                                text to { action() }
                            },
                            density = density,
                            cornerShape = Shapes.large,
                            width = 75.dp,
                            initialSelectedIndex = alarmMinsItems.indexOfFirst { it.first.contains(alarmMinsText.toString()) }
                        )
                    }
                }
            }
        },
        {
            SettingsItem(text = stringResource(R.string.settings_titles_update_frequency), modifier = Modifier.padding(vertical = 8.dp)) {
                DropdownButton(
                    buttons = titlesFrequencyItems,
                    density = density,
                    cornerShape = Shapes.large,
                    initialSelectedIndex = state.autoUpdateFrequencies.indexOfFirst(state.alarmFrequency::equals),
                    width = 160.dp
                )
            }
        },
        {
            SettingsItem(
                text = stringResource(R.string.settings_titles_alarm_update),
                modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)
            ) {
                CustomSwitch(
                    checked = state.titlesAlarmUpdate,
                    onCheckedChange = {
                        functions.setTitlesAlarmUpdate(context, it)
                    }
                )
            }
        }
    )

    if (state.autoUpdateScreenOpened) {
        val itemsToShow = if (state.titlesAlarmUpdate) {
            autoUpdateItems
        } else {
            autoUpdateItems.subList(2, autoUpdateItems.size)
        }

        SettingsListBottomSheet(
            title = stringResource(R.string.settings_titles_auto_update),
            items = itemsToShow,
            onDismissRequest = {
                functions.setAutoupdateScreen(false)
                autoUpdateBtnState.targetState = false
            },
            sheetState = screensState,
            scope = screenScope
        )
    }

    if (state.bannedNewsScreenOpened) {
        val bannedItems = remember(state.bannedNews) {
            val list = mutableListOf<@Composable () -> Unit>()

            list.add {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.bannedNews.forEach { keyword ->
                        if (keyword.isNotBlank()) {
                            key(keyword) {
                                AnimatedKeywordItem(
                                    keyword = keyword,
                                    onDelete = { functions.delBannedNews(it) }
                                )
                            }
                        }
                    }
                }
            }
            list
        }

        SettingsListBottomSheet(
            title = stringResource(R.string.settings_banned_news),
            items = bannedItems,
            onDismissRequest = {
                functions.setBannedNewsScreen(false)
                filterBtnState.targetState = false
            },
            sheetState = screensState,
            scope = screenScope,
            dismissRequested = state.bannedNews.none { it.isNotBlank() }
        )
    }

    val apiPagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { state.geminiApiBuffer.size.coerceIn(1, 5) }
    )

    if (state.geminiKeyScreenOpened) {
        ApiKeyBottomSheet(
            apiKeys = state.geminiApiBuffer,
            onApiKeyChange = functions.setGeminiBuffer,
            confirmBtnInputs = TextButtonInputs(
                text = stringResource(R.string.settings_sheet_api_save),
                action = {
                    functions.setUserGeminiApi(state.geminiApiBuffer)
                }
            ),
            cancelBtnInputs = TextButtonInputs(
                text = stringResource(R.string.settings_sheet_api_cancel),
                action = {
                    apiBtnState.targetState = false
                    functions.setGeminiScreenOpened(false)
                }
            ),
            resetBtnInputs = TextButtonInputs(
                text = stringResource(R.string.settings_reset),
                action = {
                    functions.resetUserGeminiApi()
                }
            ),
            sheetState = screensState,
            scope = screenScope,
            isApiKeysCorrect = state.isApiKeyCorrect,
            pagerState = apiPagerState
        )
    }

    if (themesScreenOpened) {
        ReorderableButtonsBottomSheet(
            items = state.themes.map { it.theme to it.place },
            onSavePositions = functions.setThemePlace,
            onDismissRequest = {
                themesScreenOpened = false
                themesBtnState.targetState = false
            },
            sheetState = screensState,
            scope = screenScope,
            additionalFooterItem = {
                SettingsItem(
                    text = stringResource(R.string.settings_use_themes_priority)
                ) {
                    CustomSwitch(state.useThemesPriority, { functions.setUseThemesPriority(it) })
                }
            },
            title = stringResource(R.string.settings_themes)
        )
    }

    if (state.showAlarmsSheet) {
        CustomErrorBottomSheet(
            title = stringResource(R.string.settings_alarms_sheet_title),
            text = stringResource(R.string.settings_alarms_sheet_text),
            confBtnText = stringResource(R.string.settings_alarms_sheet_conf),
            cancelBtnText = stringResource(R.string.settings_alarms_sheet_cancel),
            onDismissRequest = { functions.setShowAlarmsSheet(false) },
            onConfirm = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val packageIntent = Intent(
                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.fromParts("package", context.packageName, null)
                    )
                    runCatching {
                        context.startActivity(packageIntent)
                    }.onFailure {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
                        }
                    }
                }
            },
            scope = scope,
            sheetState = bottomSheetState
        )
    }

    if (state.showNotificationsSheet) {
        CustomErrorBottomSheet(
            title = stringResource(R.string.settings_notification_sheet_title),
            text = stringResource(R.string.settings_notification_sheet_text),
            confBtnText = stringResource(R.string.settings_notification_sheet_conf),
            cancelBtnText = stringResource(R.string.settings_notification_sheet_cancel),
            onDismissRequest = { functions.setShowNotificationsSheet(false) },
            onConfirm = {
                context.findActivityOrNull()?.let { activity ->
                    requestNotificationPermission(activity)
                }
            },
            scope = scope,
            sheetState = bottomSheetState
        )
    }

    val adaptiveInfo = LocalAdaptiveLayoutInfo.current
    val appearanceExpanded = groupStates.find { it.group == appearanceChapterId }?.expanded ?: true
    val sourcesExpanded = groupStates.find { it.group == sourcesChapterId }?.expanded ?: true
    val titlesExpanded = groupStates.find { it.group == titlesChapterId }?.expanded ?: true
    val llmExpanded = groupStates.find { it.group == llmChapterId }?.expanded ?: true
    val dataAndStorageExpanded = groupStates.find { it.group == dataAndStorageChapterId }?.expanded ?: true
    val updateExpanded = groupStates.find { it.group == updateChapterId }?.expanded ?: true

    val appearanceEntries: List<@Composable () -> Unit> = listOf(
        {
            SettingsItem(
                text = stringResource(R.string.settings_compact_tab),
                modifier = Modifier.padding(vertical = verticalArrangement),
            ) {
                CustomSwitch(
                    checked = state.compactTab,
                    onCheckedChange = { functions.setCompactTab(it) }
                )
            }
        },
        {
            SettingsItem(
                text = stringResource(R.string.settings_left_handed_mode),
                modifier = Modifier.padding(vertical = verticalArrangement),
            ) {
                CustomSwitch(
                    checked = state.leftHandedMode,
                    onCheckedChange = { functions.setLeftHandedMode(it) }
                )
            }
        },
        {
            SettingsItem(
                text = stringResource(R.string.settings_show_snippets),
                modifier = Modifier.padding(vertical = verticalArrangement),
            ) {
                CustomSwitch(
                    checked = state.showSnippets,
                    onCheckedChange = { functions.setShowSnippets(it) }
                )
            }
        },
        {
            SettingsItem(
                text = stringResource(R.string.settings_expand_sources),
                modifier = Modifier.padding(vertical = verticalArrangement),
            ) {
                CustomSwitch(
                    checked = state.expandSources,
                    onCheckedChange = { functions.setExpandSources(it) }
                )
            }
        },
        {
            SettingsItem(
                text = stringResource(R.string.settings_endure_time),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                CustomSwitch(
                    checked = state.innerTime,
                    onCheckedChange = { functions.setInnerTime(it) }
                )
            }
        },
        {
            SettingsItem(
                text = stringResource(R.string.settings_app_themes),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                DropdownButton(
                    buttons = themesDropdownItems,
                    density = density,
                    cornerShape = Shapes.large,
                    initialSelectedIndex = themesDropdownItems.indexOfFirst { it.first == stringResource(state.appTheme.themeName) }
                )
            }
        },
        {
            SettingsItem(
                text = stringResource(R.string.settings_color_scheme),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                DropdownButton(
                    buttons = colorSchemeDropdownItems,
                    density = density,
                    cornerShape = Shapes.large,
                    initialSelectedIndex = state.darkThemes.indexOfFirst(state.darkTheme::equals)
                )
            }
        }
    )

    val sourcesEntries: List<@Composable () -> Unit> = listOf(
        {
            SettingsItem(
                text = stringResource(R.string.settings_event_notifications),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                CustomSwitch(
                    checked = state.enableEventsNotification,
                    onCheckedChange = { functions.setEventsNotification(it) }
                )
            }
        },
        {
            SettingsItem(
                text = stringResource(R.string.settings_do_not_block_sources),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                CustomSwitch(
                    checked = state.doNotBlockSources,
                    onCheckedChange = { functions.setDoNotBlockSources(it) }
                )
            }
        }
    )

    val titlesEntries: List<@Composable () -> Unit> = buildList {
        add {
            SettingsItem(
                text = stringResource(R.string.settings_update_notifications),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                CustomSwitch(
                    checked = state.enableUpdateNotifications,
                    onCheckedChange = { functions.setUpdateNotifications(it) }
                )
            }
        }
        add {
            SettingsItem(
                text = stringResource(R.string.settings_save_on_cancel),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                CustomSwitch(
                    checked = state.saveOnCancel,
                    onCheckedChange = { functions.setSaveOnCancel(it) }
                )
            }
        }
        add {
            SettingsItem(
                text = stringResource(R.string.settings_keep_unread),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                CustomSwitch(
                    checked = state.keepUnreadTitles,
                    onCheckedChange = { functions.setKeepUnread(it) }
                )
            }
        }
        add {
            SettingsItem(
                text = stringResource(R.string.settings_titles_copy_plain_text),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                CustomSwitch(
                    checked = state.copyPlainText,
                    onCheckedChange = { functions.setPlainText(it) }
                )
            }
        }
        add {
            SettingsItem(
                text = stringResource(R.string.settings_titles_sorting),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                DropdownButton(
                    buttons = sortingDropdownItems,
                    density = density,
                    cornerShape = Shapes.large,
                    initialSelectedIndex = state.titleSortingList.indexOfFirst(state.titlesSorting::equals)
                )
            }
        }
        add {
            SettingsItem(
                text = stringResource(R.string.settings_maximum_headers),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                DropdownButton(
                    buttons = titlesDropdownItems,
                    density = density,
                    cornerShape = Shapes.large,
                    initialSelectedIndex = effectiveHeadersList.indexOfFirst(state.headersNum::equals).coerceAtLeast(0)
                )
            }
        }
        add {
            SettingsItem(
                text = stringResource(R.string.settings_news_period),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                DropdownButton(
                    buttons = limitationDropdownItems,
                    density = density,
                    cornerShape = Shapes.large,
                    initialSelectedIndex = state.titlesPeriods.indexOfFirst(state.titlesPeriod::equals)
                )
            }
        }
        add {
            SettingsItem(
                text = stringResource(R.string.settings_news_keeping),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                DropdownButton(
                    buttons = keepingsDropdownItems,
                    density = density,
                    cornerShape = Shapes.large,
                    initialSelectedIndex = state.titlesKeepings.indexOfFirst(state.titlesKeeping::equals)
                )
            }
        }
        if (state.themes.isNotEmpty()) {
            add {
                SettingsItem(
                    text = stringResource(R.string.settings_themes),
                    modifier = Modifier.padding(vertical = verticalArrangement)
                ) {
                    CustomTextButton(
                        inputs = themesButtonInputs,
                        modifier = Modifier
                            .wrapContentSize()
                            .widthIn(min = 150.dp, max = 250.dp),
                        shape = Shapes.large,
                        defaultBackgroundColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(
                            alpha = 0.98f
                        ),
                        transitionBackgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                        transitionState = themesBtnState,
                        textColor = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
        add {
            SettingsItem(
                text = stringResource(R.string.settings_titles_auto_update),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                CustomTextButton(
                    inputs = autoUpdateButtonInputs,
                    modifier = Modifier
                        .wrapContentSize()
                        .widthIn(min = 150.dp, max = 250.dp),
                    shape = Shapes.large,
                    defaultBackgroundColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(
                        alpha = 0.98f
                    ),
                    transitionBackgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                    transitionState = autoUpdateBtnState,
                    textColor = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }

    val llmEntries: List<@Composable () -> Unit> = buildList {
        if (!state.defaultApiCheck) {
            add {
                SettingsItem(
                    text = stringResource(R.string.settings_enable_proxy),
                    modifier = Modifier.padding(vertical = verticalArrangement)
                ) {
                    CustomSwitch(
                        checked = state.proxyEnabled,
                        onCheckedChange = { functions.setProxyEnabled(it) }
                    )
                }
            }
            add {
                SettingsItem(
                    text = stringResource(R.string.settings_filter_topics),
                    modifier = Modifier.padding(vertical = verticalArrangement)
                ) {
                    CustomSwitch(
                        checked = state.filterTopics,
                        onCheckedChange = { functions.setFilterTopics(it) }
                    )
                }
            }
            add {
                SettingsItem(
                    text = stringResource(R.string.settings_gemini_model),
                    modifier = Modifier.padding(vertical = verticalArrangement)
                ) {
                    DropdownButton(
                        buttons = geminiModelDropdownItems.map { (text, action) ->
                            text to { action() }
                        },
                        density = density,
                        cornerShape = Shapes.large,
                        initialSelectedIndex = state.geminiModels.indexOfFirst {
                            it.id == state.currentLlmModel.id
                        }.coerceAtLeast(0)
                    )
                }
            }
            if (state.hasCustomApiKeys && state.supportedThinkingLevels.isNotEmpty()) {
                add {
                    SettingsItem(
                        text = stringResource(R.string.settings_thinking_mode),
                        modifier = Modifier.padding(vertical = verticalArrangement)
                    ) {
                        val supported = state.supportedThinkingLevels
                        val labels = state.thinkingLevelLabels
                        val currentIndex = supported.indexOfFirst {
                            it.equals(state.currentThinkingLevel, ignoreCase = true)
                        }.coerceAtLeast(0)
                        val thinkingButtons = remember(supported, labels, functions) {
                            supported.map { level ->
                                val label = labels[level.lowercase()]?.takeIf { it.isNotBlank() } ?: level
                                label to { functions.setThinkingLevel(level) }
                            }
                        }
                        key(state.currentLlmModel.id, supported, labels) {
                            DropdownButton(
                                buttons = thinkingButtons,
                                density = density,
                                cornerShape = Shapes.large,
                                initialSelectedIndex = currentIndex
                            )
                        }
                    }
                }
            }
        }
        add {
            SettingsItem(
                text = stringResource(R.string.settings_gemini_api_key),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                CustomTextButton(
                    inputs = apiButtonInputs,
                    modifier = Modifier
                        .wrapContentSize()
                        .widthIn(min = 150.dp, max = 250.dp),
                    shape = Shapes.large,
                    defaultBackgroundColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(
                        alpha = 0.98f
                    ),
                    transitionBackgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                    transitionState = apiBtnState,
                    textColor = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        if (state.bannedNews.any { it.isNotBlank() }) {
            add {
                SettingsItem(
                    text = stringResource(R.string.settings_banned_news),
                    modifier = Modifier.padding(vertical = verticalArrangement)
                ) {
                    CustomTextButton(
                        inputs = filterButtonInputs,
                        modifier = Modifier
                            .wrapContentSize()
                            .widthIn(min = 150.dp, max = 250.dp),
                        shape = Shapes.large,
                        defaultBackgroundColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(
                            alpha = 0.98f
                        ),
                        transitionBackgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                        transitionState = filterBtnState,
                        textColor = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }

    val dataAndStorageEntries: List<@Composable () -> Unit> = listOf(
        {
            SettingsItem(
                text = stringResource(R.string.settings_image_cache_size),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                DropdownButton(
                    buttons = imageCacheDropdownItems,
                    density = density,
                    cornerShape = Shapes.large,
                    initialSelectedIndex = state.cacheSizes.indexOfFirst(state.imageCacheSize::equals).coerceAtLeast(0)
                )
            }
        },
        {
            SettingsItem(
                text = stringResource(R.string.settings_video_cache_size),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                DropdownButton(
                    buttons = videoCacheDropdownItems,
                    density = density,
                    cornerShape = Shapes.large,
                    initialSelectedIndex = state.cacheSizes.indexOfFirst(state.videoCacheSize::equals).coerceAtLeast(0)
                )
            }
        },
        {
            SettingsItem(
                text = stringResource(R.string.settings_video_thumb_cache_size),
                modifier = Modifier.padding(vertical = verticalArrangement)
            ) {
                DropdownButton(
                    buttons = videoThumbCacheDropdownItems,
                    density = density,
                    cornerShape = Shapes.large,
                    initialSelectedIndex = state.cacheSizes.indexOfFirst(state.videoThumbCacheSize::equals).coerceAtLeast(0)
                )
            }
        }
    )

    val updateEntries: List<@Composable () -> Unit> = listOf(
        {
            val updateLabel = if (state.updateConfig.latestVersionName.isNotBlank()) {
                stringResource(
                    R.string.settings_update_available_version,
                    state.updateConfig.latestVersionName
                )
            } else {
                stringResource(R.string.settings_update_available)
            }
            val downloadLabel = stringResource(R.string.download)
            val downloadBtnInputs = remember(downloadLabel, state.updateConfig.downloadUrl) {
                TextButtonInputs(
                    text = downloadLabel,
                    action = {
                        try {
                            val uri = state.updateConfig.downloadUrl.toUri()
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, uri).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                            )
                        } catch (e: Exception) {
                            Log.w("SettingsGrid", "Failed to open update download URL", e)
                            functions.openUpdateSheet()
                        }
                    }
                )
            }
            SettingsItem(
                text = updateLabel,
                modifier = Modifier
                    .clickable { functions.openUpdateSheet() }
                    .padding(vertical = verticalArrangement)
            ) {
                CustomTextButton(
                    inputs = downloadBtnInputs,
                    modifier = Modifier
                        .wrapContentSize()
                        .widthIn(min = 150.dp, max = 250.dp),
                    shape = Shapes.large,
                    defaultBackgroundColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(
                        alpha = 0.98f
                    ),
                    textColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    )

    val gridColumns = if (adaptiveInfo.isExpanded) GridCells.Fixed(2) else GridCells.Fixed(1)
    val targetSettingsBias = if (adaptiveInfo.leftHandedMode) -1f else 1f
    val settingsBias by animateFloatAsState(
        targetValue = targetSettingsBias,
        animationSpec = spring(
            dampingRatio = 0.92f,
            stiffness = 260f
        ),
        label = "SettingsHorizontalBias"
    )
    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = BiasAlignment(horizontalBias = settingsBias, verticalBias = -1f)
    ) {
        val hingeBounds = adaptiveInfo.verticalHingeBounds
        val targetMediumMaxWidth = if (adaptiveInfo.isMedium) {
            if (hingeBounds != null) {
                val activeHalfWidth = if (adaptiveInfo.leftHandedMode) {
                    with(density) { (hingeBounds.left - adaptiveInfo.containerWindowLeftPx).toDp() }
                } else {
                    maxWidth - with(density) { (hingeBounds.right - adaptiveInfo.containerWindowLeftPx).toDp() }
                }
                minOf(520.dp, activeHalfWidth.coerceAtLeast(260.dp))
            } else {
                520.dp
            }
        } else {
            maxWidth
        }
        val animatedMediumMaxWidth by animateDpAsState(
            targetValue = targetMediumMaxWidth,
            animationSpec = spring(
                dampingRatio = 0.88f,
                stiffness = 340f
            ),
            label = "SettingsColumnWidth"
        )
        val gridContainerModifier = when {
            adaptiveInfo.isMedium -> Modifier
                .widthIn(max = animatedMediumMaxWidth)
                .fillMaxSize()
            else -> Modifier.fillMaxSize()
        }

        val expandedHorizontalSpacing = if (adaptiveInfo.isExpanded && hingeBounds != null) {
            val hingeWidthDp = with(density) { hingeBounds.width.toDp() }
            maxOf(20.dp, hingeWidthDp + 16.dp)
        } else {
            20.dp
        }
        val animatedHorizontalSpacing by animateDpAsState(
            targetValue = expandedHorizontalSpacing,
            animationSpec = spring(
                dampingRatio = 0.88f,
                stiffness = 340f
            ),
            label = "SettingsHorizontalSpacing"
        )

        LazyVerticalGrid(
            columns = gridColumns,
            modifier = gridContainerModifier
                .padding(horizontal = if (adaptiveInfo.isWideScreen) 16.dp else 10.dp),
            contentPadding = PaddingValues(top = 56.dp),
            horizontalArrangement = Arrangement.spacedBy(animatedHorizontalSpacing),
            state = gridState
        ) {
            customHeader(
                textId = appearanceChapterId,
                isExpanded = appearanceExpanded,
                onHeaderClick = { functions.changeGroupState(appearanceChapterId) }
            )
            if (adaptiveInfo.isExpanded) {
                items(
                    count = appearanceEntries.size,
                    key = { index -> "appearance_$index" }
                ) { index ->
                    ExpandableContainer(visible = appearanceExpanded) {
                        appearanceEntries[index]()
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ExpandableContainer(visible = appearanceExpanded) {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            } else {
                item {
                    ExpandableContainer(visible = appearanceExpanded) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            appearanceEntries.forEach { entry -> entry() }
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }
                }
            }

            customHeader(
                textId = sourcesChapterId,
                isExpanded = sourcesExpanded,
                onHeaderClick = { functions.changeGroupState(sourcesChapterId) }
            )
            if (adaptiveInfo.isExpanded) {
                items(
                    count = sourcesEntries.size,
                    key = { index -> "sources_$index" }
                ) { index ->
                    ExpandableContainer(visible = sourcesExpanded) {
                        sourcesEntries[index]()
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ExpandableContainer(visible = sourcesExpanded) {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            } else {
                item {
                    ExpandableContainer(visible = sourcesExpanded) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            sourcesEntries.forEach { entry -> entry() }
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }
                }
            }

            customHeader(
                textId = titlesChapterId,
                isExpanded = titlesExpanded,
                onHeaderClick = { functions.changeGroupState(titlesChapterId) }
            )
            if (adaptiveInfo.isExpanded) {
                items(
                    count = titlesEntries.size,
                    key = { index -> "titles_$index" }
                ) { index ->
                    ExpandableContainer(visible = titlesExpanded) {
                        titlesEntries[index]()
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ExpandableContainer(visible = titlesExpanded) {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            } else {
                item {
                    ExpandableContainer(visible = titlesExpanded) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            titlesEntries.forEach { entry -> entry() }
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }
                }
            }

            customHeader(
                textId = llmChapterId,
                isExpanded = llmExpanded,
                onHeaderClick = { functions.changeGroupState(llmChapterId) }
            )
            if (adaptiveInfo.isExpanded) {
                items(
                    count = llmEntries.size,
                    key = { index -> "llm_$index" }
                ) { index ->
                    ExpandableContainer(visible = llmExpanded) {
                        llmEntries[index]()
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ExpandableContainer(visible = llmExpanded) {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            } else {
                item {
                    ExpandableContainer(visible = llmExpanded) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            llmEntries.forEach { entry -> entry() }
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }
                }
            }

            customHeader(
                textId = dataAndStorageChapterId,
                isExpanded = dataAndStorageExpanded,
                onHeaderClick = { functions.changeGroupState(dataAndStorageChapterId) }
            )
            if (adaptiveInfo.isExpanded) {
                items(
                    count = dataAndStorageEntries.size,
                    key = { index -> "data_storage_$index" }
                ) { index ->
                    ExpandableContainer(visible = dataAndStorageExpanded) {
                        dataAndStorageEntries[index]()
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ExpandableContainer(visible = dataAndStorageExpanded) {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            } else {
                item {
                    ExpandableContainer(visible = dataAndStorageExpanded) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            dataAndStorageEntries.forEach { entry -> entry() }
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }
                }
            }

            if (state.isUpdateAvailable) {
                customHeader(
                    textId = updateChapterId,
                    isExpanded = updateExpanded,
                    onHeaderClick = { functions.changeGroupState(updateChapterId) }
                )
                if (adaptiveInfo.isExpanded) {
                    items(
                        count = updateEntries.size,
                        key = { index -> "update_$index" }
                    ) { index ->
                        ExpandableContainer(visible = updateExpanded) {
                            updateEntries[index]()
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        ExpandableContainer(visible = updateExpanded) {
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }
                } else {
                    item {
                        ExpandableContainer(visible = updateExpanded) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                updateEntries.forEach { entry -> entry() }
                                Spacer(modifier = Modifier.height(16.dp))
                            }
                        }
                    }
                }
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                val configuration = LocalConfiguration.current
                val isRussian = configuration.locales[0]?.language.equals("ru", ignoreCase = true)
                val defaultFeedback = stringResource(R.string.settings_footnote_feedback_default)
                val feedbackLine = state.remoteFeedback.resolveText(isRussian, defaultFeedback)
                val versionLine = stringResource(
                    R.string.settings_footnote_version,
                    stringResource(R.string.app_version)
                )
                val feedbackUrl = state.remoteFeedback.url?.trim()?.takeIf { it.isValidHttpUrl() }
                CustomBottomFootnote(
                    text = "$feedbackLine\n$versionLine",
                    modifier = Modifier.padding(vertical = verticalArrangement),
                    onClick = feedbackUrl?.let { url ->
                        {
                            try {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                )
                            } catch (e: Exception) {
                                Log.w("SettingsGrid", "Failed to open feedback URL", e)
                            }
                        }
                    }
                )
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                Spacer(modifier = Modifier.height(bottomSpacer))
            }
        }
    }
}
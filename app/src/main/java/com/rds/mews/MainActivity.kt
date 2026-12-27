package com.rds.mews

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rds.mews.core.config.RemoteConfigManager
import com.rds.mews.core.config.RemoteSheetRequest
import com.rds.mews.localcore.isNotificationPermissionGranted
import com.rds.mews.localcore.isScheduleExactAlarm
import com.rds.mews.repositories.MewsRepository
import com.rds.mews.ui.adaptive.LocalAdaptiveLayoutInfo
import com.rds.mews.ui.adaptive.rememberAdaptiveLayoutInfo
import com.rds.mews.ui.custom_elements.MainContentPager
import com.rds.mews.ui.custom_elements.MyBottomBar
import com.rds.mews.ui.custom_elements.TabScreen
import com.rds.mews.ui.custom_elements.bottom_sheet.BroadcastBottomSheet
import com.rds.mews.ui.custom_elements.bottom_sheet.UpdateBottomSheet
import com.rds.mews.ui.theme.MewsTheme
import com.rds.mews.workers.EXTRA_OPEN_BROADCAST_ID
import com.rds.mews.workers.EXTRA_OPEN_UPDATE_SHEET
import com.rds.mews.viewmodels.SettingsScrollEvent
import com.rds.mews.viewmodels.SettingsViewModel
import com.rds.mews.viewmodels.SettingsViewModelFactory
import com.rds.mews.viewmodels.SourcesScrollEvent
import com.rds.mews.viewmodels.SourcesViewModel
import com.rds.mews.viewmodels.SourcesViewModelFactory
import com.rds.mews.viewmodels.TitlesScrollEvent
import com.rds.mews.viewmodels.TitlesViewModel
import com.rds.mews.viewmodels.TitlesViewModelFactory
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.core.net.toUri

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        handleIntent(intent)
        setContent {
            MainScreen()
        }
    }

    override fun onResume() {
        super.onResume()
        val alarmsAllowed = isScheduleExactAlarm(this)
        if (alarmsAllowed != MewsRepository.exactAlarmsAllowed.value) {
            MewsRepository.setExactAlarmsAllowed(alarmsAllowed)
        }
        val notificationsAllowed = isNotificationPermissionGranted(this)
        if (notificationsAllowed != MewsRepository.notificationsGranted.value) {
            MewsRepository.setNotificationsGranted(notificationsAllowed)
        }
        val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(1)
        RemoteConfigManager.evaluatePendingSheetIfIdle()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.hasExtra("selected_tab")) {
            val tabIndex = intent.getIntExtra("selected_tab", 0)
            MewsRepository.setCurrentTab(
                when (tabIndex) {
                    1 -> TabScreen.Titles
                    2 -> TabScreen.Settings
                    else -> TabScreen.Sources
                }
            )
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_UPDATE_SHEET, false)) {
            intent.removeExtra(EXTRA_OPEN_UPDATE_SHEET)
            RemoteConfigManager.openUpdateSheetExplicitly()
        }
        val broadcastId = intent.getStringExtra(EXTRA_OPEN_BROADCAST_ID)
        if (!broadcastId.isNullOrBlank()) {
            intent.removeExtra(EXTRA_OPEN_BROADCAST_ID)
            RemoteConfigManager.openBroadcastExplicitly(broadcastId)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModelFactory())
    val titlesViewModel: TitlesViewModel = viewModel(factory = TitlesViewModelFactory(LocalContext.current.applicationContext as Application))
    val sourcesViewModel: SourcesViewModel = viewModel(factory = SourcesViewModelFactory())

    val currentTheme by settingsViewModel.darkTheme.collectAsStateWithLifecycle()
    val appTheme by settingsViewModel.appTheme.collectAsStateWithLifecycle()

    val currentLangResource = stringResource(R.string.current_language)
    LaunchedEffect(currentLangResource) {
        MewsRepository.setCurrentLanguage(currentLangResource)
    }

    MewsTheme(settingsTheme = currentTheme, appTheme = appTheme) {
        val selectedTab by MewsRepository.selectedTab.collectAsStateWithLifecycle()
        val compactTab by settingsViewModel.compactTabBar.collectAsStateWithLifecycle()
        val leftHandedMode by settingsViewModel.leftHandedMode.collectAsStateWithLifecycle()
        val adaptiveInfo = rememberAdaptiveLayoutInfo(leftHandedMode = leftHandedMode)
        val latestIsWideScreen by rememberUpdatedState(adaptiveInfo.isWideScreen)
        val scope = rememberCoroutineScope()

        val sourcesGridState = rememberLazyGridState()
        val titlesGridState = rememberLazyGridState(
            initialFirstVisibleItemIndex = titlesViewModel.savedScrollIndex,
            initialFirstVisibleItemScrollOffset = titlesViewModel.savedScrollOffset
        )
        val settingsGridState = rememberLazyGridState()

        LaunchedEffect(titlesGridState) {
            snapshotFlow {
                Triple(
                    titlesGridState.layoutInfo.totalItemsCount,
                    titlesGridState.firstVisibleItemIndex,
                    titlesGridState.firstVisibleItemScrollOffset
                )
            }
                .distinctUntilChanged()
                .collect { (totalCount, index, offset) ->
                    if (totalCount > 0) {
                        titlesViewModel.saveFeedScrollPosition(index, offset)
                    }
                }
        }

        val tabs = remember { listOf(TabScreen.Sources, TabScreen.Titles, TabScreen.Settings) }
        val initialIndex = remember {
            val idx = tabs.indexOf(MewsRepository.selectedTab.value)
            if (idx >= 0) idx else 0
        }

        val pagerState = rememberPagerState(
            initialPage = initialIndex,
            pageCount = { tabs.size }
        )

        var isTabClick by remember { mutableStateOf(false) }

        LaunchedEffect(selectedTab) {
            val targetIndex = tabs.indexOf(selectedTab)
            if (targetIndex >= 0 && pagerState.currentPage != targetIndex) {
                isTabClick = true
                try {
                    pagerState.animateScrollToPage(targetIndex)
                } finally {
                    isTabClick = false
                }
            }
        }

        LaunchedEffect(pagerState) {
            snapshotFlow { pagerState.currentPage }.collect { page ->
                if (!isTabClick) {
                    val currentTabFromPager = tabs.getOrNull(page)
                    if (currentTabFromPager != null && MewsRepository.selectedTab.value != currentTabFromPager) {
                        MewsRepository.setCurrentTab(currentTabFromPager)
                    }
                }
            }
        }

        LaunchedEffect(sourcesViewModel, sourcesGridState) {
            val effectScope = this
            var scrollJob: Job? = null
            sourcesViewModel.scrollEvents.collect { event ->
                scrollJob?.cancel()
                scrollJob = effectScope.launch {
                    when (event) {
                        SourcesScrollEvent.ScrollToTop -> sourcesGridState.animateScrollToItem(0, 0)
                    }
                }
            }
        }
        LaunchedEffect(titlesViewModel, titlesGridState) {
            val effectScope = this
            var scrollJob: Job? = null
            titlesViewModel.scrollEvents.collect { event ->
                scrollJob?.cancel()
                scrollJob = effectScope.launch {
                    when (event) {
                        TitlesScrollEvent.ScrollToTop -> {
                            val isAtTop = titlesGridState.firstVisibleItemIndex == 0 &&
                                titlesGridState.firstVisibleItemScrollOffset == 0
                            if (isAtTop) {
                                if (!latestIsWideScreen) {
                                    titlesViewModel.toggleTitleExpanded(null)
                                }
                            } else {
                                if (titlesGridState.firstVisibleItemIndex > 15) {
                                    titlesGridState.scrollToItem(15)
                                }
                                titlesGridState.animateScrollToItem(0, 0)
                            }
                        }
                        is TitlesScrollEvent.ScrollToItem -> {
                            val targetIndex = event.id.coerceAtLeast(0)
                            if (event.animated) {
                                val currentIndex = titlesGridState.firstVisibleItemIndex
                                val distance = kotlin.math.abs(targetIndex - currentIndex)

                                if (distance > 10) {
                                    val preTargetIndex = if (targetIndex > currentIndex) {
                                        (targetIndex - 5).coerceAtLeast(0)
                                    } else {
                                        targetIndex + 5
                                    }
                                    titlesGridState.scrollToItem(preTargetIndex)
                                }

                                titlesGridState.animateScrollToItem(
                                    index = targetIndex,
                                    scrollOffset = -200
                                )
                            } else {
                                titlesGridState.scrollToItem(targetIndex)
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(settingsViewModel, settingsGridState) {
            val effectScope = this
            var scrollJob: Job? = null
            settingsViewModel.scrollEvents.collect { event ->
                scrollJob?.cancel()
                scrollJob = effectScope.launch {
                    when (event) {
                        SettingsScrollEvent.ScrollToTop -> settingsGridState.animateScrollToItem(0, 0)
                    }
                }
            }
        }

        val targetTabBarBias = when {
            !adaptiveInfo.isWideScreen -> 0f
            adaptiveInfo.leftHandedMode -> -1f
            else -> 1f
        }
        val tabBarBias by animateFloatAsState(
            targetValue = targetTabBarBias,
            animationSpec = spring(
                dampingRatio = 0.92f,
                stiffness = 260f
            ),
            label = "TabBarHorizontalBias"
        )

        val density = LocalDensity.current
        var rootOffsetX by remember { mutableFloatStateOf(0f) }

        Scaffold { paddingValues ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { rootOffsetX = it.positionInWindow().x }
            ) {
                val effectiveAdaptiveInfo = adaptiveInfo.copy(containerWindowLeftPx = rootOffsetX)
                CompositionLocalProvider(LocalAdaptiveLayoutInfo provides effectiveAdaptiveInfo) {
                    val onTabSelected = remember(selectedTab, sourcesViewModel, titlesViewModel, settingsViewModel) {
                        { newTab: TabScreen ->
                            if (selectedTab == newTab) {
                                when (selectedTab) {
                                    TabScreen.Sources -> sourcesViewModel.scrollToTop()
                                    TabScreen.Titles -> titlesViewModel.scrollToTop()
                                    TabScreen.Settings -> settingsViewModel.scrollToTop()
                                }
                            } else {
                                MewsRepository.setCurrentTab(newTab)
                            }
                        }
                    }

                    val targetTabBarMaxWidth = if (effectiveAdaptiveInfo.isWideScreen) {
                        val hingeBounds = effectiveAdaptiveInfo.verticalHingeBounds
                        if (hingeBounds != null) {
                            val activeHalfWidth = if (effectiveAdaptiveInfo.leftHandedMode) {
                                with(density) { (hingeBounds.left - rootOffsetX).toDp() }
                            } else {
                                maxWidth - with(density) { (hingeBounds.right - rootOffsetX).toDp() }
                            }
                            if (activeHalfWidth > 0.dp) minOf(390.dp, activeHalfWidth) else 390.dp
                        } else {
                            390.dp
                        }
                    } else {
                        maxWidth
                    }
                    val tabBarMaxWidth by animateDpAsState(
                        targetValue = targetTabBarMaxWidth,
                        animationSpec = spring(
                            dampingRatio = 0.92f,
                            stiffness = 260f
                        ),
                        label = "TabBarMaxWidth"
                    )

                    val selectedTitleIds by titlesViewModel.selectedTitleIds.collectAsStateWithLifecycle()
                    val initialAnchorTitleId by titlesViewModel.initialAnchorTitleId.collectAsStateWithLifecycle()
                    val allTitles by titlesViewModel.titles.collectAsStateWithLifecycle()
                    val groupedTitles by titlesViewModel.groupedTitles.collectAsStateWithLifecycle()

                    val selectionState = remember(selectedTab, selectedTitleIds, initialAnchorTitleId, allTitles, groupedTitles) {
                        if (selectedTab == TabScreen.Titles && selectedTitleIds.isNotEmpty()) {
                            val regularTitles = groupedTitles.values.flatten().filter { !it.isBlitz }
                            val anchorId = initialAnchorTitleId ?: selectedTitleIds.firstOrNull()
                            val anchorTitle = allTitles.firstOrNull { it.id == anchorId }
                                ?: regularTitles.firstOrNull { it.id == anchorId }
                            com.rds.mews.localcore.SelectionState(
                                selectedCount = selectedTitleIds.size,
                                totalCount = regularTitles.size,
                                isFirstPinned = anchorTitle?.isPinned ?: false,
                                isFirstRead = anchorTitle?.isRead ?: false,
                                onToggleSelectAll = {
                                    titlesViewModel.selectAllTitles(regularTitles.map { it.id }.toSet())
                                },
                                onPinToggle = {
                                    val isPinned = anchorTitle?.isPinned ?: false
                                    titlesViewModel.markSelectedTitlesAsPinned(!isPinned)
                                },
                                onReadToggle = {
                                    val isRead = anchorTitle?.isRead ?: false
                                    titlesViewModel.markSelectedTitlesAsRead(!isRead)
                                }
                            )
                        } else null
                    }

                    MainContentPager(
                        pagerState = pagerState,
                        tabs = tabs,
                        paddingValues = paddingValues,
                        compactTab = compactTab,
                        sourcesViewModel = sourcesViewModel,
                        titlesViewModel = titlesViewModel,
                        settingsViewModel = settingsViewModel,
                        sourcesGridState = sourcesGridState,
                        titlesGridState = titlesGridState,
                        settingsGridState = settingsGridState,
                        scope = scope
                    )

                    MyBottomBar(
                        selectedTab = selectedTab,
                        onTabSelected = onTabSelected,
                        compact = compactTab,
                        modifier = Modifier
                            .align(BiasAlignment(horizontalBias = tabBarBias, verticalBias = 1f))
                            .widthIn(max = tabBarMaxWidth),
                        tooltipEvents = MewsRepository.tooltipEvents,
                        selectionState = selectionState
                    )

                    val activeRemoteSheet by RemoteConfigManager.activeSheet.collectAsStateWithLifecycle()
                    val sheetContext = LocalContext.current

                    activeRemoteSheet?.let { sheet ->
                        val sheetKey = when (sheet) {
                            is RemoteSheetRequest.Update -> "update_${sheet.update.latestVersionCode}"
                            is RemoteSheetRequest.Broadcast -> "broadcast_${sheet.broadcast.id}"
                        }
                        key(sheetKey) {
                            val remoteSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                            when (sheet) {
                                is RemoteSheetRequest.Update -> {
                                    UpdateBottomSheet(
                                        update = sheet.update,
                                        isUnsupported = sheet.isUnsupported,
                                        onDownload = {
                                            try {
                                                val uri = sheet.update.downloadUrl.toUri()
                                                sheetContext.startActivity(
                                                    Intent(Intent.ACTION_VIEW, uri).apply {
                                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    }
                                                )
                                            } catch (e: Exception) {
                                                Log.w("MainActivity", "Failed to open update download URL", e)
                                            }
                                        },
                                        onLater = {
                                            RemoteConfigManager.deferUpdateForSession()
                                        },
                                        sheetState = remoteSheetState,
                                        scope = scope
                                    )
                                }
                                is RemoteSheetRequest.Broadcast -> {
                                    BroadcastBottomSheet(
                                        broadcast = sheet.broadcast,
                                        onDismiss = {
                                            RemoteConfigManager.dismissBroadcast(sheet.broadcast.id)
                                        },
                                        onActionClick = { url ->
                                            try {
                                                val uri = url.toUri()
                                                sheetContext.startActivity(
                                                    Intent(Intent.ACTION_VIEW, uri).apply {
                                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    }
                                                )
                                            } catch (e: Exception) {
                                                Log.w("MainActivity", "Failed to open broadcast action URL", e)
                                            }
                                        },
                                        sheetState = remoteSheetState,
                                        scope = scope
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

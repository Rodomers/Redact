package com.rds.mews.ui.custom_elements.titles_card

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import com.rds.mews.localcore.MediaWithSource
import com.rds.mews.localcore.SourceMessages
import com.rds.mews.localcore.TimeDate
import com.rds.mews.localcore.Title
import com.rds.mews.localcore.TitleCardStates
import com.rds.mews.localcore.TitleSorting
import com.rds.mews.ui.custom_elements.image_viewer.RootViewOverlay
import com.rds.mews.ui.theme.Shapes
import dev.jeziellago.compose.markdowntext.MarkdownText
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private data class StorylineSwitchSnapshot(
    val outgoingTitle: Title,
    val outgoingIsRead: Boolean,
    val outgoingStartTop: Float,
    val outgoingHeight: Float,
    val incomingStartTop: Float,
    val incomingStartHeight: Float,
    val direction: Int
)

private data class DynamicRoundedRectShape(
    val width: Float,
    val height: Float,
    val radiusPx: Float
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        return Outline.Rounded(
            RoundRect(
                rect = Rect(0f, 0f, width, height),
                cornerRadius = CornerRadius(radiusPx)
            )
        )
    }
}

@SuppressLint("LocalContextResourcesRead", "InternalInsetResource", "DiscouragedApi")
@Composable
fun CompactTitlesOverlay(
    activeTitle: Title?,
    titlesById: Map<Long, Title>,
    titlesCardStates: Set<TitleCardStates>,
    cardBoundsMap: Map<Long, Rect>,
    titleSorting: TitleSorting,
    dynamicMediaUrls: Map<Long, List<MediaWithSource>>,
    mediaPages: Map<Long, Int>,
    fullscreenTitleId: Long?,
    fullscreenPage: Int?,
    innerTime: Boolean,
    showSnippets: Boolean,
    sanitizeCopiedText: Boolean,
    getDateFromUnix: (Long) -> TimeDate,
    onHiddenCardIdChanged: (Long?) -> Unit,
    onDismissRequest: () -> Unit,
    onSwitchStoryline: (Long) -> Unit,
    onBanTheme: (String) -> Unit,
    changeSourceState: (Long, String) -> Unit,
    rememberCardPage: (Long, Int) -> Unit,
    onMarkAsUnread: (Long) -> Unit,
    onMarkAsPinned: (Long, Boolean) -> Unit,
    onLoadMediaUrls: (Long) -> Unit,
    onImageChanged: (Long, Int) -> Unit,
    onImageClicked: (Long, Int) -> Unit,
    onMediaItemBoundsChanged: (Long, Int, Rect) -> Unit,
    onMediaContainerBoundsChanged: (Long, Rect) -> Unit,
    getCardScrollPosition: (Long) -> Int,
    saveCardScrollPosition: (Long, Int) -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val safeActiveTitle = activeTitle?.takeIf { !it.isBlitz }

    var retainedTitle by remember { mutableStateOf<Title?>(null) }
    var isPopupReady by remember { mutableStateOf(false) }
    var isSettledExpanded by remember { mutableStateOf(false) }
    val expansionAnim = remember { Animatable(0f) }

    var switchSnapshot by remember { mutableStateOf<StorylineSwitchSnapshot?>(null) }
    val switchAnim = remember { Animatable(1f) }
    var switchAnimJob by remember { mutableStateOf<Job?>(null) }

    val statesById = remember(titlesCardStates) {
        titlesCardStates.associateBy { it.id }
    }
    val measuredHeights = remember { mutableStateMapOf<Long, Float>() }
    val plaqueHeights = remember { mutableStateMapOf<Pair<Long, RelatedPlaquePosition>, Float>() }
    var lastMeasureWidth by remember { mutableFloatStateOf(0f) }

    val shownTitle = safeActiveTitle ?: retainedTitle

    LaunchedEffect(safeActiveTitle?.id) {
        if (safeActiveTitle != null) {
            val previousId = retainedTitle?.id
            val wasClosed = previousId == null
            val isStorylineSwitch = switchSnapshot != null && previousId != null && previousId != safeActiveTitle.id
            val isSameCardReopen = previousId == safeActiveTitle.id
            retainedTitle = safeActiveTitle

            if (isStorylineSwitch) {
                isPopupReady = true
                onHiddenCardIdChanged(safeActiveTitle.id)
                if (expansionAnim.value < 1f) {
                    isSettledExpanded = false
                    expansionAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
                    )
                    isSettledExpanded = true
                }
            } else if (wasClosed || !isSameCardReopen) {
                switchAnimJob?.cancel()
                switchSnapshot = null
                switchAnim.snapTo(1f)
                isSettledExpanded = false
                if (!wasClosed) {
                    isPopupReady = false
                    expansionAnim.snapTo(0f)
                }
                snapshotFlow { isPopupReady }.first { it }
                onHiddenCardIdChanged(safeActiveTitle.id)
                expansionAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
                )
                isSettledExpanded = true
            } else {
                isPopupReady = true
                isSettledExpanded = false
                onHiddenCardIdChanged(safeActiveTitle.id)
                expansionAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
                )
                isSettledExpanded = true
            }
        } else if (retainedTitle != null) {
            switchAnimJob?.cancel()
            switchSnapshot = null
            switchAnim.snapTo(1f)
            isSettledExpanded = false
            expansionAnim.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 1f, stiffness = 750f)
            )
            onHiddenCardIdChanged(null)
            withFrameNanos { }
            retainedTitle = null
            isPopupReady = false
        }
    }

    LaunchedEffect(safeActiveTitle) {
        if (safeActiveTitle != null && retainedTitle?.id == safeActiveTitle.id) {
            retainedTitle = safeActiveTitle
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onHiddenCardIdChanged(null)
        }
    }

    val activeShownTitle = shownTitle ?: return

    RootViewOverlay {
        val context = LocalContext.current
        val density = LocalDensity.current
        val verticalMarginDp = 50.dp
        val horizontalMarginDp = 10.dp
        val horizontalMarginPx = with(density) { horizontalMarginDp.toPx() }
        val verticalMarginPx = with(density) { verticalMarginDp.toPx() }

        val statusBarResId = remember {
            context.resources.getIdentifier("status_bar_height", "dimen", "android")
        }
        val fallbackStatusBarTopPx = remember(statusBarResId) {
            if (statusBarResId > 0) context.resources.getDimensionPixelSize(statusBarResId).toFloat() else 0f
        }
        val insetsStatusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
        val statusBarTopPx = if (insetsStatusBarTopPx > 0f) insetsStatusBarTopPx else fallbackStatusBarTopPx
        val navBarBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()

        val clickedImageIndex = if (fullscreenTitleId == activeShownTitle.id) fullscreenPage else null
        BackHandler(enabled = clickedImageIndex == null) { onDismissRequest() }

        val scrimColor = MaterialTheme.colorScheme.scrim
        val containerColor = MaterialTheme.colorScheme.surface
        val cardHeaderBgColor = MaterialTheme.colorScheme.secondaryContainer

        val (topRelated, bottomRelated) = remember(activeShownTitle, titleSorting, titlesById, statesById) {
            resolveRelatedTitles(
                currentTitle = activeShownTitle,
                titleSorting = titleSorting,
                titlesById = titlesById,
                statesById = statesById
            )
        }

        val expansionProgressProvider = remember(expansionAnim) { { expansionAnim.value } }
        val switchProgressProvider = remember(switchAnim) { { switchAnim.value } }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val scrimAlpha = expansionProgressProvider().coerceIn(0f, 1f) * 0.6f
                    drawRect(scrimColor.copy(alpha = scrimAlpha))
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = true
                ) { onDismissRequest() }
        ) {
            val screenWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val screenHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val maxAvailableWidth = (screenWidthPx - (horizontalMarginPx * 2)).coerceAtLeast(1f)
            val maxAvailableHeight = (screenHeightPx - (verticalMarginPx * 2)).coerceAtLeast(1f)
            val maxAvailableHeightDp = with(density) { maxAvailableHeight.toDp() }
            val targetWidthDp = with(density) { maxAvailableWidth.toDp() }

            LaunchedEffect(maxAvailableWidth) {
                if (lastMeasureWidth > 0f && abs(lastMeasureWidth - maxAvailableWidth) > 1f) {
                    measuredHeights.clear()
                    plaqueHeights.clear()
                }
                lastMeasureWidth = maxAvailableWidth
            }

            if (!measuredHeights.containsKey(activeShownTitle.id)) {
                key("measure_card_${activeShownTitle.id}") {
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    horizontalMarginPx.roundToInt(),
                                    verticalMarginPx.roundToInt()
                                )
                            }
                            .width(targetWidthDp)
                            .alpha(0f)
                            .onGloballyPositioned { coordinates ->
                                val h = coordinates.size.height.toFloat()
                                if (h > 0f) {
                                    measuredHeights[activeShownTitle.id] = h
                                    isPopupReady = true
                                }
                            }
                    ) {
                        val candidateMedia = remember(dynamicMediaUrls[activeShownTitle.id]) {
                            dynamicMediaUrls[activeShownTitle.id]?.filter {
                                (it.message?.source?.showMedia ?: false) && it.mediaLink.isNotBlank()
                            }
                        }
                        MeasureCardCompleteStructure(
                            title = activeShownTitle,
                            isRead = statesById[activeShownTitle.id]?.read ?: activeShownTitle.isRead,
                            titleSorting = titleSorting,
                            dynamicMediaUrls = candidateMedia
                        )
                    }
                }
            }

            val isShownTitleMeasured = measuredHeights.containsKey(activeShownTitle.id)

            LaunchedEffect(activeShownTitle.id, isShownTitleMeasured) {
                if (isShownTitleMeasured) {
                    isPopupReady = true
                }
            }

            val rawCardBounds = cardBoundsMap[activeShownTitle.id]
            val hasVisibleFeedBounds = rawCardBounds != null &&
                rawCardBounds.width > 0f &&
                rawCardBounds.height > 0f &&
                rawCardBounds.bottom > 0f &&
                rawCardBounds.top < screenHeightPx

            val fallbackCollapsedBounds = remember(screenWidthPx, screenHeightPx, horizontalMarginPx, maxAvailableWidth) {
                val h = with(density) { 104.dp.toPx() }
                val top = (screenHeightPx - h) / 2f
                Rect(
                    left = horizontalMarginPx,
                    top = top,
                    right = horizontalMarginPx + maxAvailableWidth,
                    bottom = top + h
                )
            }
            val effectiveCollapsedBounds = if (hasVisibleFeedBounds) rawCardBounds else fallbackCollapsedBounds

            val measuredContentHeight = measuredHeights[activeShownTitle.id]
            val activeSwitch = switchSnapshot
            val currentContentHeight = measuredContentHeight ?: effectiveCollapsedBounds.height

            if (activeSwitch != null) {
                val offscreenMarginPx = with(density) { 48.dp.toPx() }
                val outgoingEndTop = if (activeSwitch.direction > 0) {
                    -activeSwitch.outgoingHeight - offscreenMarginPx
                } else {
                    screenHeightPx + offscreenMarginPx
                }

                Surface(
                    modifier = Modifier
                        .zIndex(0f)
                        .width(targetWidthDp)
                        .height(with(density) { activeSwitch.outgoingHeight.toDp() })
                        .graphicsLayer {
                            val t = switchProgressProvider().coerceIn(0f, 1f)
                            translationX = horizontalMarginPx
                            translationY = lerp(activeSwitch.outgoingStartTop, outgoingEndTop, t)
                            val outgoingScale = 1f - 0.04f * t
                            scaleX = outgoingScale
                            scaleY = outgoingScale
                            alpha = (1f - t * 1.35f).coerceIn(0f, 1f)
                            shape = Shapes.large
                            clip = true
                        },
                    shape = Shapes.large,
                    color = containerColor,
                    shadowElevation = 0.dp
                ) {
                    val outgoingMedia = remember(dynamicMediaUrls[activeSwitch.outgoingTitle.id]) {
                        dynamicMediaUrls[activeSwitch.outgoingTitle.id]?.filter {
                            (it.message?.source?.showMedia ?: false) && it.mediaLink.isNotBlank()
                        }
                    }
                    MeasureCardCompleteStructure(
                        title = activeSwitch.outgoingTitle,
                        isRead = activeSwitch.outgoingIsRead,
                        titleSorting = titleSorting,
                        dynamicMediaUrls = outgoingMedia
                    )
                }
            }

            key(activeShownTitle.id) {
                val statesItem = statesById[activeShownTitle.id]
                val filteredMedia = remember(dynamicMediaUrls[activeShownTitle.id]) {
                    dynamicMediaUrls[activeShownTitle.id]?.filter {
                        (it.message?.source?.showMedia ?: false) && it.mediaLink.isNotBlank()
                    }
                }
                val currentImg = mediaPages[activeShownTitle.id] ?: statesItem?.currentImage ?: 0
                val isRead = statesItem?.read ?: activeShownTitle.isRead
                val initialScrollPosition = remember(activeShownTitle.id) {
                    getCardScrollPosition(activeShownTitle.id)
                }

                ActiveOverlayCardWithPlaques(
                    title = activeShownTitle,
                    isRead = isRead,
                    isReadyToDisplay = isPopupReady || activeSwitch != null,
                    isSettledExpanded = isSettledExpanded,
                    titleSorting = titleSorting,
                    sources = statesItem?.sources,
                    topRelated = topRelated,
                    bottomRelated = bottomRelated,
                    plaqueHeights = plaqueHeights,
                    measuredContentHeight = currentContentHeight,
                    maxAvailableWidth = maxAvailableWidth,
                    maxAvailableHeight = maxAvailableHeight,
                    maxAvailableHeightDp = maxAvailableHeightDp,
                    targetWidthDp = targetWidthDp,
                    horizontalMarginPx = horizontalMarginPx,
                    screenHeightPx = screenHeightPx,
                    statusBarTopPx = statusBarTopPx,
                    navBarBottomPx = navBarBottomPx,
                    expansionProgressProvider = expansionProgressProvider,
                    hasVisibleFeedBounds = hasVisibleFeedBounds,
                    collapsedBounds = effectiveCollapsedBounds,
                    switchSnapshot = activeSwitch,
                    switchProgressProvider = switchProgressProvider,
                    initialPagerPage = statesItem?.currentPage ?: 0,
                    initialScrollPosition = initialScrollPosition,
                    onSaveScrollPosition = { offset -> saveCardScrollPosition(activeShownTitle.id, offset) },
                    originalNoTime = !innerTime,
                    showSnippet = showSnippets,
                    headerStartColor = cardHeaderBgColor,
                    containerColor = containerColor,
                    dynamicMediaUrls = filteredMedia,
                    currentImage = currentImg,
                    sanitizeCopiedText = sanitizeCopiedText,
                    clickedImageIndex = clickedImageIndex,
                    getDateFromUnix = getDateFromUnix,
                    onCollapse = onDismissRequest,
                    onTriggerStorylineSwitch = { snapshot, targetId ->
                        switchAnimJob?.cancel()
                        isSettledExpanded = false
                        switchSnapshot = snapshot
                        switchAnimJob = coroutineScope.launch {
                            switchAnim.snapTo(0f)
                            onSwitchStoryline(targetId)
                            if (!measuredHeights.containsKey(targetId)) {
                                withTimeoutOrNull(120.milliseconds) {
                                    snapshotFlow { measuredHeights.containsKey(targetId) }.first { it }
                                }
                            }
                            switchAnim.animateTo(
                                targetValue = 1f,
                                animationSpec = spring(
                                    dampingRatio = 0.9f,
                                    stiffness = 340f
                                )
                            )
                            switchSnapshot = null
                            isSettledExpanded = true
                        }
                    },
                    onBanTheme = onBanTheme,
                    changeSourceState = changeSourceState,
                    rememberPage = { page -> rememberCardPage(activeShownTitle.id, page) },
                    onMarkAsUnread = {
                        onDismissRequest()
                        onMarkAsUnread(activeShownTitle.id)
                    },
                    onMarkAsPinned = { pinned -> onMarkAsPinned(activeShownTitle.id, pinned) },
                    onLoadMediaUrls = { onLoadMediaUrls(activeShownTitle.id) },
                    onImageChanged = { page -> onImageChanged(activeShownTitle.id, page) },
                    onImageClicked = { page -> onImageClicked(activeShownTitle.id, page) },
                    onMediaItemBoundsChanged = { page, bounds ->
                        onMediaItemBoundsChanged(activeShownTitle.id, page, bounds)
                    },
                    onMediaContainerBoundsChanged = { bounds ->
                        onMediaContainerBoundsChanged(activeShownTitle.id, bounds)
                    }
                )
            }
        }
    }
}

@Composable
private fun ActiveOverlayCardWithPlaques(
    title: Title,
    isRead: Boolean,
    isReadyToDisplay: Boolean,
    isSettledExpanded: Boolean,
    titleSorting: TitleSorting,
    sources: List<SourceMessages>?,
    topRelated: ResolvedRelatedTitle?,
    bottomRelated: ResolvedRelatedTitle?,
    plaqueHeights: MutableMap<Pair<Long, RelatedPlaquePosition>, Float>,
    measuredContentHeight: Float,
    maxAvailableWidth: Float,
    maxAvailableHeight: Float,
    maxAvailableHeightDp: Dp,
    targetWidthDp: Dp,
    horizontalMarginPx: Float,
    screenHeightPx: Float,
    statusBarTopPx: Float,
    navBarBottomPx: Float,
    expansionProgressProvider: () -> Float,
    hasVisibleFeedBounds: Boolean,
    collapsedBounds: Rect,
    switchSnapshot: StorylineSwitchSnapshot?,
    switchProgressProvider: () -> Float,
    initialPagerPage: Int,
    initialScrollPosition: Int,
    onSaveScrollPosition: (Int) -> Unit,
    originalNoTime: Boolean,
    showSnippet: Boolean,
    headerStartColor: Color,
    containerColor: Color,
    dynamicMediaUrls: List<MediaWithSource>?,
    currentImage: Int,
    sanitizeCopiedText: Boolean,
    clickedImageIndex: Int?,
    getDateFromUnix: (Long) -> TimeDate,
    onCollapse: () -> Unit,
    onTriggerStorylineSwitch: (StorylineSwitchSnapshot, Long) -> Unit,
    onBanTheme: (String) -> Unit,
    changeSourceState: (Long, String) -> Unit,
    rememberPage: (Int) -> Unit,
    onMarkAsUnread: () -> Unit,
    onMarkAsPinned: (Boolean) -> Unit,
    onLoadMediaUrls: () -> Unit,
    onImageChanged: (Int) -> Unit,
    onImageClicked: (Int) -> Unit,
    onMediaItemBoundsChanged: (Int, Rect) -> Unit,
    onMediaContainerBoundsChanged: (Rect) -> Unit
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val scrollState = rememberScrollState(initial = initialScrollPosition)
    val pagerState = rememberPagerState(
        initialPage = initialPagerPage,
        pageCount = { 2 }
    )

    DisposableEffect(title.id, scrollState) {
        onDispose {
            onSaveScrollPosition(scrollState.value)
        }
    }

    LaunchedEffect(scrollState) {
        snapshotFlow { scrollState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) {
                onSaveScrollPosition(scrollState.value)
            }
        }
    }

    var pullOffset by remember { mutableFloatStateOf(0f) }
    var hasTriggeredHaptic by remember { mutableStateOf(false) }
    var pullReturnJob by remember { mutableStateOf<Job?>(null) }

    val cornerRadiusPx = with(density) { 16.dp.toPx() }
    val switchThresholdPx = with(density) { 90.dp.toPx() }
    val maxPullPx = with(density) { 135.dp.toPx() }
    val plaqueGapPx = with(density) { 10.dp.toPx() }
    val edgeTolerancePx = with(density) { 4.dp.toPx() }

    val safeTopPx = statusBarTopPx + with(density) { 8.dp.toPx() }
    val safeBottomPx = screenHeightPx - navBarBottomPx - with(density) { 12.dp.toPx() }
    val safeAvailableHeight = (safeBottomPx - safeTopPx).coerceAtLeast(1f)

    val defaultPlaqueHeightPx = plaqueHeights.values.firstOrNull() ?: with(density) { 141.dp.toPx() }
    val topPlaqueHeight = topRelated?.let { plaqueHeights[it.title.id to RelatedPlaquePosition.TOP] } ?: defaultPlaqueHeightPx
    val bottomPlaqueHeight = bottomRelated?.let { plaqueHeights[it.title.id to RelatedPlaquePosition.BOTTOM] } ?: defaultPlaqueHeightPx

    var liveHeaderHeightPx by remember(title.id) { mutableIntStateOf(0) }
    var cachedPage0ContentHeightPx by remember(title.id) { mutableIntStateOf(0) }

    val livePage0ContentHeightPx by remember(scrollState) {
        derivedStateOf {
            if (scrollState.maxValue != Int.MAX_VALUE && scrollState.viewportSize > 0) {
                scrollState.viewportSize + scrollState.maxValue
            } else {
                0
            }
        }
    }
    LaunchedEffect(livePage0ContentHeightPx) {
        if (livePage0ContentHeightPx > 0 && cachedPage0ContentHeightPx != livePage0ContentHeightPx) {
            cachedPage0ContentHeightPx = livePage0ContentHeightPx
        }
    }
    val effectivePage0ContentHeightPx = if (livePage0ContentHeightPx > 0) {
        livePage0ContentHeightPx
    } else {
        cachedPage0ContentHeightPx
    }

    val naturalHeight = if (liveHeaderHeightPx > 0 && effectivePage0ContentHeightPx > 0) {
        (liveHeaderHeightPx + effectivePage0ContentHeightPx).toFloat()
    } else {
        measuredContentHeight
    }
    val fullTargetHeight = min(naturalHeight, maxAvailableHeight)
    val fullMaxScrollPx = (naturalHeight - maxAvailableHeight).coerceAtLeast(0f)
    val isScrollableAtFullHeight = fullMaxScrollPx > edgeTolerancePx * 2f

    val isTextPage = pagerState.currentPage == 0
    val isPullingTop by remember { derivedStateOf { pullOffset > 2f } }
    val isPullingBottom by remember { derivedStateOf { pullOffset < -2f } }

    val isAtTop by remember(scrollState, isScrollableAtFullHeight, edgeTolerancePx) {
        derivedStateOf {
            !isScrollableAtFullHeight || scrollState.value <= edgeTolerancePx
        }
    }
    val isAtBottom by remember(scrollState, isScrollableAtFullHeight, fullMaxScrollPx, edgeTolerancePx, initialScrollPosition) {
        derivedStateOf {
            if (!isScrollableAtFullHeight) {
                true
            } else if (scrollState.maxValue == Int.MAX_VALUE) {
                initialScrollPosition > 0 && initialScrollPosition >= (fullMaxScrollPx - edgeTolerancePx * 2f)
            } else {
                val threshold = min(fullMaxScrollPx, scrollState.maxValue.toFloat()) - edgeTolerancePx
                scrollState.value >= threshold
            }
        }
    }

    val bothPlaquesFit = topRelated != null && bottomRelated != null &&
        (topPlaqueHeight + plaqueGapPx + fullTargetHeight + plaqueGapPx + bottomPlaqueHeight) <= safeAvailableHeight

    val preferTopWhenNonScrollableSinglePlaque by remember(scrollState, isScrollableAtFullHeight) {
        derivedStateOf {
            !isScrollableAtFullHeight &&
                scrollState.maxValue != Int.MAX_VALUE &&
                scrollState.maxValue > 0 &&
                scrollState.value <= scrollState.maxValue / 2
        }
    }

    val showTopPlaque = isTextPage && topRelated != null && (
        isPullingTop ||
        (!isPullingBottom && isAtTop && (
            bottomRelated == null ||
            bothPlaquesFit ||
            isScrollableAtFullHeight ||
            preferTopWhenNonScrollableSinglePlaque
        ))
    )
    val showBottomPlaque = isTextPage && bottomRelated != null && (
        isPullingBottom ||
        (!isPullingTop && isAtBottom && (
            topRelated == null ||
            bothPlaquesFit ||
            isScrollableAtFullHeight ||
            !preferTopWhenNonScrollableSinglePlaque
        ))
    )

    val minShrunkCardHeightPx = with(density) { 220.dp.toPx() }
    val activePlaqueSpace = (if (showTopPlaque) topPlaqueHeight + plaqueGapPx else 0f) +
        (if (showBottomPlaque) bottomPlaqueHeight + plaqueGapPx else 0f)
    val desiredCardHeight = if (activePlaqueSpace > 0f) {
        min(fullTargetHeight, (safeAvailableHeight - activePlaqueSpace).coerceAtLeast(minShrunkCardHeightPx))
    } else {
        fullTargetHeight
    }

    val centeredTop = (screenHeightPx - desiredCardHeight) / 2f
    val targetRestingTop = when {
        showTopPlaque && showBottomPlaque -> {
            val stackH = topPlaqueHeight + plaqueGapPx + desiredCardHeight + plaqueGapPx + bottomPlaqueHeight
            val stackTop = safeTopPx + ((safeAvailableHeight - stackH) / 2f)
            stackTop + topPlaqueHeight + plaqueGapPx
        }
        showBottomPlaque -> {
            val stackH = desiredCardHeight + plaqueGapPx + bottomPlaqueHeight
            val idealTop = (screenHeightPx - stackH) / 2f
            val maxTop = safeBottomPx - bottomPlaqueHeight - plaqueGapPx - desiredCardHeight
            min(idealTop, maxTop)
        }
        showTopPlaque -> {
            val stackH = topPlaqueHeight + plaqueGapPx + desiredCardHeight
            val idealStackTop = (screenHeightPx - stackH) / 2f
            val actualStackTop = max(idealStackTop, safeTopPx)
            actualStackTop + topPlaqueHeight + plaqueGapPx
        }
        else -> centeredTop
    }

    val isSwitching = switchSnapshot != null

    var hasSettledOnce by remember(title.id) { mutableStateOf(false) }
    var wasSwitching by remember(title.id) { mutableStateOf(false) }
    val openLockedBounds = remember(title.id) { floatArrayOf(desiredCardHeight, targetRestingTop) }
    val cardHeightAnim = remember(title.id) { Animatable(desiredCardHeight) }
    val restingTopAnim = remember(title.id) { Animatable(targetRestingTop) }

    if (isSwitching) {
        wasSwitching = true
        openLockedBounds[0] = desiredCardHeight
        openLockedBounds[1] = targetRestingTop
    } else if (!hasSettledOnce && !isSettledExpanded) {
        openLockedBounds[0] = desiredCardHeight
        openLockedBounds[1] = targetRestingTop
    }

    LaunchedEffect(isSettledExpanded) {
        if (isSettledExpanded && !hasSettledOnce) {
            val snapHeight = if (wasSwitching) desiredCardHeight else openLockedBounds[0]
            val snapTop = if (wasSwitching) targetRestingTop else openLockedBounds[1]
            cardHeightAnim.snapTo(snapHeight)
            restingTopAnim.snapTo(snapTop)
            hasSettledOnce = true
        }
    }

    LaunchedEffect(desiredCardHeight, isSettledExpanded, hasSettledOnce) {
        if (hasSettledOnce && isSettledExpanded && abs(cardHeightAnim.value - desiredCardHeight) > 0.5f) {
            cardHeightAnim.animateTo(
                targetValue = desiredCardHeight,
                animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
            )
        }
    }

    LaunchedEffect(targetRestingTop, isSettledExpanded, hasSettledOnce) {
        if (hasSettledOnce && isSettledExpanded && abs(restingTopAnim.value - targetRestingTop) > 0.5f) {
            restingTopAnim.animateTo(
                targetValue = targetRestingTop,
                animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
            )
        }
    }

    val effectiveCardHeight = when {
        isSwitching -> desiredCardHeight
        !hasSettledOnce -> openLockedBounds[0]
        else -> cardHeightAnim.value
    }
    val effectiveRestingTop = when {
        isSwitching -> targetRestingTop
        !hasSettledOnce -> openLockedBounds[1]
        else -> restingTopAnim.value
    }

    val topPlaqueVisibility by animateFloatAsState(
        targetValue = if (showTopPlaque) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
        label = "topPlaqueVisibility"
    )
    val bottomPlaqueVisibility by animateFloatAsState(
        targetValue = if (showBottomPlaque) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
        label = "bottomPlaqueVisibility"
    )

    val expandedRect = Rect(
        left = horizontalMarginPx,
        top = effectiveRestingTop,
        right = horizontalMarginPx + maxAvailableWidth,
        bottom = effectiveRestingTop + effectiveCardHeight
    )

    val bodyContentAlphaProvider = remember(switchSnapshot, switchProgressProvider, expansionProgressProvider) {
        {
            if (switchSnapshot != null) {
                val s = switchProgressProvider().coerceIn(0f, 1f)
                ((s - 0.15f) / 0.85f).coerceIn(0f, 1f)
            } else {
                val e = expansionProgressProvider().coerceIn(0f, 1f)
                ((e - 0.2f) / 0.8f).coerceIn(0f, 1f)
            }
        }
    }

    val headerExpansionProvider = remember(switchSnapshot, expansionProgressProvider) {
        {
            if (switchSnapshot != null) 1f else expansionProgressProvider().coerceIn(0f, 1f)
        }
    }

    fun computeCurrentCardRect(): Rect {
        return if (switchSnapshot != null) {
            val s = switchProgressProvider().coerceIn(0f, 1f)
            val top = lerp(switchSnapshot.incomingStartTop, targetRestingTop, s)
            val height = lerp(switchSnapshot.incomingStartHeight, desiredCardHeight, s)
            Rect(horizontalMarginPx, top, horizontalMarginPx + maxAvailableWidth, top + height)
        } else if (hasVisibleFeedBounds) {
            lerp(collapsedBounds, expandedRect, expansionProgressProvider())
        } else {
            expandedRect
        }
    }

    fun computeOverlayPlaqueAlphaFactor(): Float {
        return if (isSwitching) {
            val s = switchProgressProvider().coerceIn(0f, 1f)
            ((s - 0.72f) / 0.28f).coerceIn(0f, 1f)
        } else {
            val e = expansionProgressProvider().coerceIn(0f, 1f)
            ((e - 0.65f) / 0.35f).coerceIn(0f, 1f)
        }
    }

    fun springPullBack() {
        pullReturnJob?.cancel()
        pullReturnJob = coroutineScope.launch {
            hasTriggeredHaptic = false
            animate(
                initialValue = pullOffset,
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium)
            ) { value, _ -> pullOffset = value }
        }
    }

    fun updatePull(newValue: Float) {
        pullReturnJob?.cancel()
        pullOffset = newValue
        val crossed = abs(pullOffset) >= switchThresholdPx
        if (crossed && !hasTriggeredHaptic) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            hasTriggeredHaptic = true
        } else if (!crossed) {
            hasTriggeredHaptic = false
        }
    }

    fun finishPull() {
        val currentRect = computeCurrentCardRect()
        val topPlaqueBaseTop = lerp(
            currentRect.top - topPlaqueHeight * 0.65f,
            currentRect.top - plaqueGapPx - topPlaqueHeight,
            topPlaqueVisibility
        )
        val bottomPlaqueBaseTop = lerp(
            currentRect.bottom - bottomPlaqueHeight * 0.35f,
            currentRect.bottom + plaqueGapPx,
            bottomPlaqueVisibility
        )
        if (topRelated != null && pullOffset >= switchThresholdPx) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val snapshot = StorylineSwitchSnapshot(
                outgoingTitle = title,
                outgoingIsRead = isRead,
                outgoingStartTop = currentRect.top + pullOffset * 0.85f,
                outgoingHeight = currentRect.height,
                incomingStartTop = topPlaqueBaseTop + pullOffset.coerceAtLeast(0f),
                incomingStartHeight = topPlaqueHeight,
                direction = -1
            )
            pullOffset = 0f
            hasTriggeredHaptic = false
            onTriggerStorylineSwitch(snapshot, topRelated.title.id)
        } else if (bottomRelated != null && pullOffset <= -switchThresholdPx) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val snapshot = StorylineSwitchSnapshot(
                outgoingTitle = title,
                outgoingIsRead = isRead,
                outgoingStartTop = currentRect.top + pullOffset * 0.85f,
                outgoingHeight = currentRect.height,
                incomingStartTop = bottomPlaqueBaseTop + pullOffset.coerceAtMost(0f),
                incomingStartHeight = bottomPlaqueHeight,
                direction = 1
            )
            pullOffset = 0f
            hasTriggeredHaptic = false
            onTriggerStorylineSwitch(snapshot, bottomRelated.title.id)
        } else if (pullOffset != 0f) {
            springPullBack()
        }
    }

    val nestedScrollConnection = remember(topRelated?.title?.id, bottomRelated?.title?.id) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (topRelated == null && bottomRelated == null) return Offset.Zero

                if (pullOffset > 0f && available.y < 0f) {
                    val consumed = available.y.coerceAtLeast(-pullOffset)
                    updatePull(pullOffset + consumed)
                    return Offset(0f, consumed)
                }
                if (pullOffset < 0f && available.y > 0f) {
                    val consumed = available.y.coerceAtMost(-pullOffset)
                    updatePull(pullOffset + consumed)
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero

                if (available.y > 0f && topRelated != null) {
                    val next = (pullOffset + available.y * 0.4f).coerceAtMost(maxPullPx)
                    updatePull(next)
                    return Offset(0f, available.y)
                }
                if (available.y < 0f && bottomRelated != null) {
                    val next = (pullOffset + available.y * 0.4f).coerceAtLeast(-maxPullPx)
                    updatePull(next)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pullOffset != 0f) {
                    finishPull()
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    if (isReadyToDisplay && topRelated != null && topPlaqueVisibility > 0.01f) {
        val scale = 0.96f + 0.04f * topPlaqueVisibility
        RelatedStoryPlaque(
            related = topRelated,
            position = RelatedPlaquePosition.TOP,
            getDateFromUnix = getDateFromUnix,
            pullProgressProvider = { (pullOffset / switchThresholdPx).coerceAtLeast(0f) },
            onDragDelta = { delta ->
                val next = (pullOffset + delta * 0.5f).coerceIn(0f, maxPullPx)
                updatePull(next)
            },
            onDragStopped = { _ -> finishPull() },
            modifier = Modifier
                .zIndex(if (isPullingTop) 2f else 0.5f)
                .width(targetWidthDp)
                .onSizeChanged { size ->
                    if (size.height > 0) {
                        val keyPair = topRelated.title.id to RelatedPlaquePosition.TOP
                        val h = size.height.toFloat()
                        val prev = plaqueHeights[keyPair]
                        if (prev == null || abs(prev - h) > 1f) {
                            plaqueHeights[keyPair] = h
                        }
                    }
                }
                .graphicsLayer {
                    val currentRect = computeCurrentCardRect()
                    val baseTop = lerp(
                        currentRect.top - topPlaqueHeight * 0.65f,
                        currentRect.top - plaqueGapPx - topPlaqueHeight,
                        topPlaqueVisibility
                    )
                    translationX = horizontalMarginPx
                    translationY = baseTop + pullOffset.coerceAtLeast(0f)
                    scaleX = scale
                    scaleY = scale
                    alpha = (topPlaqueVisibility * computeOverlayPlaqueAlphaFactor()).coerceIn(0f, 1f)
                }
        )
    }

    if (isReadyToDisplay && bottomRelated != null && bottomPlaqueVisibility > 0.01f) {
        val scale = 0.96f + 0.04f * bottomPlaqueVisibility
        RelatedStoryPlaque(
            related = bottomRelated,
            position = RelatedPlaquePosition.BOTTOM,
            getDateFromUnix = getDateFromUnix,
            pullProgressProvider = { (-pullOffset / switchThresholdPx).coerceAtLeast(0f) },
            onDragDelta = { delta ->
                val next = (pullOffset + delta * 0.5f).coerceIn(-maxPullPx, 0f)
                updatePull(next)
            },
            onDragStopped = { _ -> finishPull() },
            modifier = Modifier
                .zIndex(if (isPullingBottom) 2f else 0.5f)
                .width(targetWidthDp)
                .onSizeChanged { size ->
                    if (size.height > 0) {
                        val keyPair = bottomRelated.title.id to RelatedPlaquePosition.BOTTOM
                        val h = size.height.toFloat()
                        val prev = plaqueHeights[keyPair]
                        if (prev == null || abs(prev - h) > 1f) {
                            plaqueHeights[keyPair] = h
                        }
                    }
                }
                .graphicsLayer {
                    val currentRect = computeCurrentCardRect()
                    val baseTop = lerp(
                        currentRect.bottom - bottomPlaqueHeight * 0.35f,
                        currentRect.bottom + plaqueGapPx,
                        bottomPlaqueVisibility
                    )
                    translationX = horizontalMarginPx
                    translationY = baseTop + pullOffset.coerceAtMost(0f)
                    scaleX = scale
                    scaleY = scale
                    alpha = (bottomPlaqueVisibility * computeOverlayPlaqueAlphaFactor()).coerceIn(0f, 1f)
                }
        )
    }

    val stableOnHeaderHeightChanged = remember(title.id) {
        { h: Int -> if (h > 0 && liveHeaderHeightPx != h) liveHeaderHeightPx = h }
    }

    Surface(
        modifier = Modifier
            .zIndex(1f)
            .width(targetWidthDp)
            .height(with(density) { effectiveCardHeight.toDp() })
            .graphicsLayer {
                val currentRect = computeCurrentCardRect()
                val clampedExpansion = expansionProgressProvider().coerceIn(0f, 1f)
                val baseAlpha = if (switchSnapshot != null || hasVisibleFeedBounds) 1f else clampedExpansion
                val baseScale = if (switchSnapshot != null || hasVisibleFeedBounds) 1f else 0.92f + 0.08f * clampedExpansion
                val dragFraction = (abs(pullOffset) / switchThresholdPx).coerceIn(0f, 1f)
                val visualScale = baseScale * (1f - 0.025f * dragFraction)
                translationX = currentRect.left
                translationY = currentRect.top + pullOffset * 0.85f
                scaleX = visualScale
                scaleY = visualScale
                alpha = if (isReadyToDisplay) baseAlpha else 0f
                shape = DynamicRoundedRectShape(
                    width = currentRect.width,
                    height = currentRect.height,
                    radiusPx = cornerRadiusPx
                )
                clip = true
                compositingStrategy = if (baseAlpha < 0.999f) {
                    CompositingStrategy.Offscreen
                } else {
                    CompositingStrategy.Auto
                }
            }
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                enabled = true
            ) {},
        shape = Shapes.large,
        color = containerColor,
        shadowElevation = 0.dp
    ) {
        Box(
            modifier = Modifier
                .width(targetWidthDp)
                .fillMaxHeight()
        ) {
            ExpandedCardContent(
                title = title,
                titleSorting = titleSorting,
                sources = sources,
                changeSourceState = changeSourceState,
                onBanTheme = onBanTheme,
                onMarkAsUnread = onMarkAsUnread,
                onMarkAsPinned = onMarkAsPinned,
                pagerState = pagerState,
                rememberPage = rememberPage,
                onCollapse = onCollapse,
                maxHeight = maxAvailableHeightDp,
                contentAlpha = 1f,
                targetWidth = targetWidthDp,
                expansionProgress = 1f,
                originalNoTime = originalNoTime,
                showSnippet = showSnippet,
                isRead = isRead,
                headerStartColor = headerStartColor,
                dynamicMediaUrls = dynamicMediaUrls,
                onLoadMediaUrls = onLoadMediaUrls,
                sanitizeCopiedText = sanitizeCopiedText,
                scrollState = scrollState,
                currentImage = currentImage,
                onImageChanged = onImageChanged,
                clickedImageIndex = clickedImageIndex,
                onImageClicked = onImageClicked,
                collapsedBounds = collapsedBounds,
                onMediaItemBoundsChanged = onMediaItemBoundsChanged,
                onMediaContainerBoundsChanged = onMediaContainerBoundsChanged,
                externalNestedScrollConnection = nestedScrollConnection,
                onHeaderHeightChanged = stableOnHeaderHeightChanged,
                surfaceColor = containerColor,
                contentAlphaProvider = bodyContentAlphaProvider,
                expansionProgressProvider = headerExpansionProvider
            )
        }
    }
}

@Composable
private fun MeasureCardCompleteStructure(
    title: Title,
    isRead: Boolean,
    titleSorting: TitleSorting,
    dynamicMediaUrls: List<MediaWithSource>? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentHeight()
    ) {
        Surface(
            shape = Shapes.large,
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            TitlesHeaderContent(
                title = title,
                titleSorting = titleSorting,
                noTime = false,
                isRead = isRead,
                onClicked = {},
                clickableEnabled = false,
                expansionFraction = 1f
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))
            MarkdownText(
                markdown = title.summary.trim(),
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 14.2.sp,
                    lineHeight = 22.2.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            )
            if (dynamicMediaUrls == null) {
                Spacer(modifier = Modifier.height(16.dp))
                Spacer(modifier = Modifier.height(MEDIA_LOADING_PLACEHOLDER_HEIGHT))
            } else if (dynamicMediaUrls.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                Spacer(modifier = Modifier.height(MEDIA_VIEWER_HEIGHT))
            }
            if (title.keywords.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    title.keywords.forEach { keyword ->
                        Text(
                            text = keyword,
                            maxLines = 2,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(54.dp))
        }
    }
}

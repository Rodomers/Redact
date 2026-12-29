package com.rds.mews.ui.custom_elements.titles_card

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import com.rds.mews.localcore.MediaWithSource
import com.rds.mews.localcore.TimeDate
import com.rds.mews.localcore.Title
import com.rds.mews.localcore.TitleCardStates
import com.rds.mews.localcore.TitleSorting
import com.rds.mews.ui.theme.Shapes
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun SideTitleDetailPane(
    activeTitle: Title?,
    titlesById: Map<Long, Title>,
    orderedTitleIds: List<Long>,
    paneBoundsInParent: Rect,
    leftHandedMode: Boolean,
    titlesCardStates: Set<TitleCardStates>,
    dynamicMediaUrls: Map<Long, List<MediaWithSource>>,
    mediaPages: Map<Long, Int>,
    fullscreenTitleId: Long?,
    fullscreenPage: Int?,
    titleSorting: TitleSorting,
    innerTime: Boolean,
    showSnippets: Boolean,
    sanitizeCopiedText: Boolean,
    getDateFromUnix: (Long) -> TimeDate,
    hasPrevious: Boolean,
    hasNext: Boolean,
    hasAnimatedOpen: Boolean,
    onOpenAnimated: () -> Unit,
    onExitCompleted: () -> Unit = {},
    onNavigatePrevious: () -> Unit,
    onNavigateNext: () -> Unit,
    onBanTheme: (String) -> Unit,
    changeSourceState: (Long, String) -> Unit,
    rememberCardPage: (Long, Int) -> Unit,
    onMarkAsUnread: (Long) -> Unit,
    onMarkAsPinned: (Long, Boolean) -> Unit,
    onSwitchStoryline: (Long) -> Unit,
    onLoadMediaUrls: (Long) -> Unit,
    onImageChanged: (Long, Int) -> Unit,
    onImageClicked: (Long, Int) -> Unit,
    onMediaItemBoundsChanged: (Long, Int, Rect) -> Unit,
    onMediaContainerBoundsChanged: (Long, Rect) -> Unit
) {
    val density = LocalDensity.current
    var displayedTitle by remember { mutableStateOf(activeTitle?.takeIf { !it.isBlitz }) }
    val enterFraction = remember {
        Animatable(if (displayedTitle != null || hasAnimatedOpen) 0f else 1f)
    }

    val safeActiveTitle = activeTitle?.takeIf { !it.isBlitz }

    LaunchedEffect(safeActiveTitle?.id) {
        if (safeActiveTitle != null) {
            val wasClosed = displayedTitle == null
            displayedTitle = safeActiveTitle
            if (wasClosed && !hasAnimatedOpen) {
                onOpenAnimated()
                enterFraction.snapTo(1f)
                withFrameNanos { }
                withFrameNanos { }
                enterFraction.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.88f,
                        stiffness = 280f
                    )
                )
            } else if (wasClosed) {
                enterFraction.snapTo(0f)
            } else if (enterFraction.value > 0f) {
                enterFraction.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.88f,
                        stiffness = 280f
                    )
                )
            }
        } else if (displayedTitle != null) {
            enterFraction.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 240,
                    easing = FastOutSlowInEasing
                )
            )
            displayedTitle = null
            onExitCompleted()
        }
    }

    LaunchedEffect(safeActiveTitle) {
        if (safeActiveTitle != null && displayedTitle?.id == safeActiveTitle.id) {
            displayedTitle = safeActiveTitle
        }
    }

    val shownTitle = displayedTitle ?: return
    if (paneBoundsInParent.width <= 0f || paneBoundsInParent.height <= 0f) return

    val statesById = remember(titlesCardStates) {
        titlesCardStates.associateBy { it.id }
    }

    val breadcrumbWidthDp = 48.dp
    val breadcrumbGapDp = 10.dp
    val breadcrumbReserveDp = breadcrumbWidthDp + breadcrumbGapDp
    val breadcrumbWidthPx = with(density) { breadcrumbWidthDp.toPx() }
    val breadcrumbReservePx = with(density) { breadcrumbReserveDp.toPx() }

    val paneWidthDp = with(density) { paneBoundsInParent.width.toDp() }
    val maxCardHeightDp = with(density) { paneBoundsInParent.height.toDp() }
    val cardWidthDp = (paneWidthDp - breadcrumbReserveDp).coerceAtLeast(1.dp)
    val cardWidthPx = with(density) { cardWidthDp.toPx() }

    val cardLeftPx = if (leftHandedMode) {
        paneBoundsInParent.left + breadcrumbReservePx
    } else {
        paneBoundsInParent.left
    }
    val cardTopPx = paneBoundsInParent.top
    val edgeSign = if (leftHandedMode) -1f else 1f
    val cardBounds = Rect(
        left = 0f,
        top = cardTopPx,
        right = cardWidthPx,
        bottom = paneBoundsInParent.bottom
    )
    val cardSurfaceColor = MaterialTheme.colorScheme.surfaceContainerLow

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenWidthPx = constraints.maxWidth.toFloat()
        val screenHeightPx = constraints.maxHeight.toFloat()
        val extraMarginPx = with(density) { 48.dp.toPx() }
        val paneHeightPx = paneBoundsInParent.height
        val sideTravelPx = if (leftHandedMode) {
            cardLeftPx + cardWidthPx + extraMarginPx
        } else {
            (screenWidthPx - cardLeftPx + extraMarginPx).coerceAtLeast(cardWidthPx + extraMarginPx)
        }

        Box(
            modifier = Modifier
                .offset { IntOffset(cardLeftPx.roundToInt(), cardTopPx.roundToInt()) }
                .width(cardWidthDp)
                .height(maxCardHeightDp)
                .graphicsLayer {
                    translationX = enterFraction.value * sideTravelPx * edgeSign
                },
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = shownTitle,
                contentKey = { it.id },
                contentAlignment = Alignment.Center,
                transitionSpec = {
                    val oldIndex = orderedTitleIds.indexOf(initialState.id)
                    val newIndex = orderedTitleIds.indexOf(targetState.id)
                    val movingToHigherItem = newIndex != -1 && oldIndex != -1 && newIndex < oldIndex

                    val enterSpec = spring<IntOffset>(
                        dampingRatio = 0.88f,
                        stiffness = 400f
                    )
                    val exitSpec = tween<IntOffset>(
                        durationMillis = 280,
                        easing = FastOutSlowInEasing
                    )

                    val topTravelForHeight: (Int) -> Int = { fullHeight ->
                        val centeredPad = (paneHeightPx - fullHeight).coerceAtLeast(0f) / 2f
                        -(fullHeight + cardTopPx + extraMarginPx + centeredPad).roundToInt()
                    }
                    val bottomTravelForHeight: (Int) -> Int = { fullHeight ->
                        val centeredPad = (paneHeightPx - fullHeight).coerceAtLeast(0f) / 2f
                        (screenHeightPx - cardTopPx + extraMarginPx - centeredPad).roundToInt()
                    }

                    val enter = if (movingToHigherItem) {
                        slideInVertically(
                            initialOffsetY = topTravelForHeight,
                            animationSpec = enterSpec
                        )
                    } else {
                        slideInVertically(
                            initialOffsetY = bottomTravelForHeight,
                            animationSpec = enterSpec
                        )
                    }

                    val exit = if (movingToHigherItem) {
                        slideOutVertically(
                            targetOffsetY = bottomTravelForHeight,
                            animationSpec = exitSpec
                        )
                    } else {
                        slideOutVertically(
                            targetOffsetY = topTravelForHeight,
                            animationSpec = exitSpec
                        )
                    }

                    (enter togetherWith exit).apply {
                        targetContentZIndex = 1f
                    }.using(
                        SizeTransform(clip = false) { _, _ -> snap() }
                    )
                },
                label = "SideTitleSwitch"
            ) { title ->
                val statesItem = statesById[title.id]
                val filteredMedia = remember(dynamicMediaUrls[title.id]) {
                    dynamicMediaUrls[title.id]?.filter {
                        (it.message?.source?.showMedia ?: false) && it.mediaLink.isNotBlank()
                    }
                }
                val currentImg = mediaPages[title.id] ?: statesItem?.currentImage ?: 0
                val clickedImageIndex = if (fullscreenTitleId == title.id) fullscreenPage else null
                val pagerState = rememberPagerState(
                    initialPage = statesItem?.currentPage ?: 0,
                    pageCount = { 2 }
                )
                val scrollState = rememberScrollState()
                val haptics = LocalHapticFeedback.current
                val coroutineScope = rememberCoroutineScope()

                val (topRelated, bottomRelated) = remember(title, titleSorting, titlesById, statesById) {
                    resolveRelatedTitles(
                        currentTitle = title,
                        titleSorting = titleSorting,
                        titlesById = titlesById,
                        statesById = statesById
                    )
                }

                var pullOffset by remember(title.id) { mutableFloatStateOf(0f) }
                var hasTriggeredHaptic by remember(title.id) { mutableStateOf(false) }
                var pullReturnJob by remember(title.id) { mutableStateOf<Job?>(null) }

                val defaultPlaqueHeightPx = with(density) { 132.dp.toPx() }
                var cardHeightPx by remember(title.id) { mutableFloatStateOf(paneHeightPx * 0.65f) }
                var topPlaqueHeightPx by remember(title.id, topRelated?.title?.id) {
                    mutableFloatStateOf(defaultPlaqueHeightPx)
                }
                var bottomPlaqueHeightPx by remember(title.id, bottomRelated?.title?.id) {
                    mutableFloatStateOf(defaultPlaqueHeightPx)
                }

                val switchThresholdPx = with(density) { 90.dp.toPx() }
                val maxPullPx = with(density) { 135.dp.toPx() }
                val plaqueGapPx = with(density) { 10.dp.toPx() }
                val edgeTolerancePx = with(density) { 4.dp.toPx() }

                val isTextPage = pagerState.currentPage == 0
                val isPullingTop by remember { derivedStateOf { pullOffset > 2f } }
                val isPullingBottom by remember { derivedStateOf { pullOffset < -2f } }

                val isScrollable by remember(scrollState) {
                    derivedStateOf {
                        scrollState.maxValue != Int.MAX_VALUE && scrollState.maxValue > edgeTolerancePx * 2f
                    }
                }
                val isAtTop by remember(scrollState, isScrollable, edgeTolerancePx) {
                    derivedStateOf {
                        !isScrollable || scrollState.value <= edgeTolerancePx
                    }
                }
                val isAtBottom by remember(scrollState, isScrollable, edgeTolerancePx) {
                    derivedStateOf {
                        if (!isScrollable) true
                        else scrollState.maxValue != Int.MAX_VALUE &&
                            (scrollState.maxValue - scrollState.value) <= edgeTolerancePx
                    }
                }

                val bothPlaquesFit = topRelated != null && bottomRelated != null &&
                    (topPlaqueHeightPx + plaqueGapPx + cardHeightPx + plaqueGapPx + bottomPlaqueHeightPx) <= paneHeightPx

                val showTopPlaque = isTextPage && topRelated != null && (
                    isPullingTop ||
                    (!isPullingBottom && isAtTop && (bothPlaquesFit || isScrollable || bottomRelated == null))
                )
                val showBottomPlaque = isTextPage && bottomRelated != null && (
                    isPullingBottom ||
                    (!isPullingTop && isAtBottom)
                )

                val centeredCardTop = (paneHeightPx - cardHeightPx) / 2f
                val targetCardTop = when {
                    showTopPlaque && showBottomPlaque -> {
                        val stackH = topPlaqueHeightPx + plaqueGapPx + cardHeightPx + plaqueGapPx + bottomPlaqueHeightPx
                        val stackTop = (paneHeightPx - stackH) / 2f
                        stackTop + topPlaqueHeightPx + plaqueGapPx
                    }
                    showBottomPlaque -> {
                        val stackH = cardHeightPx + plaqueGapPx + bottomPlaqueHeightPx
                        val idealTop = (paneHeightPx - stackH) / 2f
                        val maxTop = paneHeightPx - bottomPlaqueHeightPx - plaqueGapPx - cardHeightPx
                        min(idealTop, maxTop)
                    }
                    showTopPlaque -> {
                        val stackH = topPlaqueHeightPx + plaqueGapPx + cardHeightPx
                        val idealStackTop = (paneHeightPx - stackH) / 2f
                        val actualStackTop = max(idealStackTop, 0f)
                        actualStackTop + topPlaqueHeightPx + plaqueGapPx
                    }
                    else -> centeredCardTop
                }

                val animatedCardTop by animateFloatAsState(
                    targetValue = targetCardTop,
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
                    label = "sideCardTop"
                )
                val topPlaqueVisibility by animateFloatAsState(
                    targetValue = if (showTopPlaque) 1f else 0f,
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
                    label = "sideTopPlaqueVis"
                )
                val bottomPlaqueVisibility by animateFloatAsState(
                    targetValue = if (showBottomPlaque) 1f else 0f,
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
                    label = "sideBottomPlaqueVis"
                )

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
                    if (topRelated != null && pullOffset >= switchThresholdPx) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        pullOffset = 0f
                        hasTriggeredHaptic = false
                        onSwitchStoryline(topRelated.title.id)
                    } else if (bottomRelated != null && pullOffset <= -switchThresholdPx) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        pullOffset = 0f
                        hasTriggeredHaptic = false
                        onSwitchStoryline(bottomRelated.title.id)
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
                                updatePull((pullOffset + available.y * 0.4f).coerceAtMost(maxPullPx))
                                return Offset(0f, available.y)
                            }
                            if (available.y < 0f && bottomRelated != null) {
                                updatePull((pullOffset + available.y * 0.4f).coerceAtLeast(-maxPullPx))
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

                val topPlaqueRestingTop = animatedCardTop - plaqueGapPx - topPlaqueHeightPx
                val topPlaqueBaseTop = lerp(
                    animatedCardTop - topPlaqueHeightPx * 0.65f,
                    topPlaqueRestingTop,
                    topPlaqueVisibility
                )

                val bottomPlaqueRestingTop = animatedCardTop + cardHeightPx + plaqueGapPx
                val bottomPlaqueBaseTop = lerp(
                    animatedCardTop + cardHeightPx - bottomPlaqueHeightPx * 0.35f,
                    bottomPlaqueRestingTop,
                    bottomPlaqueVisibility
                )

                Box(
                    modifier = Modifier
                        .width(cardWidthDp)
                        .height(maxCardHeightDp)
                ) {
                    if (topRelated != null && topPlaqueVisibility > 0.01f) {
                        val scale = 0.96f + 0.04f * topPlaqueVisibility
                        RelatedStoryPlaque(
                            related = topRelated,
                            position = RelatedPlaquePosition.TOP,
                            getDateFromUnix = getDateFromUnix,
                            pullProgressProvider = { (pullOffset / switchThresholdPx).coerceAtLeast(0f) },
                            onDragDelta = { delta ->
                                updatePull((pullOffset + delta * 0.5f).coerceIn(0f, maxPullPx))
                            },
                            onDragStopped = { _ -> finishPull() },
                            modifier = Modifier
                                .zIndex(if (isPullingTop) 2f else 0.5f)
                                .width(cardWidthDp)
                                .onSizeChanged { size ->
                                    if (size.height > 0) topPlaqueHeightPx = size.height.toFloat()
                                }
                                .graphicsLayer {
                                    translationY = topPlaqueBaseTop + pullOffset.coerceAtLeast(0f)
                                    scaleX = scale
                                    scaleY = scale
                                    alpha = topPlaqueVisibility
                                }
                        )
                    }

                    if (bottomRelated != null && bottomPlaqueVisibility > 0.01f) {
                        val scale = 0.96f + 0.04f * bottomPlaqueVisibility
                        RelatedStoryPlaque(
                            related = bottomRelated,
                            position = RelatedPlaquePosition.BOTTOM,
                            getDateFromUnix = getDateFromUnix,
                            pullProgressProvider = { (-pullOffset / switchThresholdPx).coerceAtLeast(0f) },
                            onDragDelta = { delta ->
                                updatePull((pullOffset + delta * 0.5f).coerceIn(-maxPullPx, 0f))
                            },
                            onDragStopped = { _ -> finishPull() },
                            modifier = Modifier
                                .zIndex(if (isPullingBottom) 2f else 0.5f)
                                .width(cardWidthDp)
                                .onSizeChanged { size ->
                                    if (size.height > 0) bottomPlaqueHeightPx = size.height.toFloat()
                                }
                                .graphicsLayer {
                                    translationY = bottomPlaqueBaseTop + pullOffset.coerceAtMost(0f)
                                    scaleX = scale
                                    scaleY = scale
                                    alpha = bottomPlaqueVisibility
                                }
                        )
                    }

                    Surface(
                        modifier = Modifier
                            .zIndex(1f)
                            .width(cardWidthDp)
                            .heightIn(max = maxCardHeightDp)
                            .wrapContentHeight()
                            .onSizeChanged { size ->
                                if (size.height > 0) cardHeightPx = size.height.toFloat()
                            }
                            .graphicsLayer {
                                val dragFraction = (abs(pullOffset) / switchThresholdPx).coerceIn(0f, 1f)
                                val visualScale = 1f - 0.025f * dragFraction
                                translationY = animatedCardTop + pullOffset * 0.85f
                                scaleX = visualScale
                                scaleY = visualScale
                            }
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() },
                                enabled = true
                            ) {},
                        shape = Shapes.large,
                        color = cardSurfaceColor,
                        shadowElevation = 0.dp
                    ) {
                        ExpandedCardContent(
                            title = title,
                            titleSorting = titleSorting,
                            sources = statesItem?.sources,
                            changeSourceState = changeSourceState,
                            onBanTheme = onBanTheme,
                            onMarkAsUnread = { onMarkAsUnread(title.id) },
                            onMarkAsPinned = { isPinned -> onMarkAsPinned(title.id, isPinned) },
                            pagerState = pagerState,
                            rememberPage = { page -> rememberCardPage(title.id, page) },
                            onCollapse = {},
                            maxHeight = maxCardHeightDp,
                            contentAlpha = 1f,
                            targetWidth = cardWidthDp,
                            expansionProgress = 1f,
                            originalNoTime = !innerTime,
                            showSnippet = showSnippets,
                            isRead = statesItem?.read ?: title.isRead,
                            headerStartColor = MaterialTheme.colorScheme.secondaryContainer,
                            dynamicMediaUrls = filteredMedia,
                            onLoadMediaUrls = { onLoadMediaUrls(title.id) },
                            currentImage = currentImg,
                            onImageChanged = { page -> onImageChanged(title.id, page) },
                            sanitizeCopiedText = sanitizeCopiedText,
                            scrollState = scrollState,
                            collapsedBounds = cardBounds,
                            clickedImageIndex = clickedImageIndex,
                            onImageClicked = { page -> onImageClicked(title.id, page) },
                            onMediaItemBoundsChanged = { page, bounds ->
                                onMediaItemBoundsChanged(title.id, page, bounds)
                            },
                            onMediaContainerBoundsChanged = { bounds ->
                                onMediaContainerBoundsChanged(title.id, bounds)
                            },
                            externalNestedScrollConnection = nestedScrollConnection,
                            wrapContentHeight = true,
                            allowCollapseOnHeaderClick = false,
                            animateContentEntrance = false,
                            surfaceColor = cardSurfaceColor
                        )
                    }
                }
            }
        }

        if (hasPrevious || hasNext) {
            val breadcrumbLeftPx = if (leftHandedMode) {
                paneBoundsInParent.left
            } else {
                paneBoundsInParent.right - breadcrumbWidthPx
            }
            Box(
                modifier = Modifier
                    .offset { IntOffset(breadcrumbLeftPx.roundToInt(), cardTopPx.roundToInt()) }
                    .width(breadcrumbWidthDp)
                    .height(maxCardHeightDp)
                    .graphicsLayer {
                        translationX = enterFraction.value * sideTravelPx * edgeSign
                    },
                contentAlignment = Alignment.BottomCenter
            ) {
                SideCardNavigationBreadcrumb(
                    hasPrevious = hasPrevious,
                    hasNext = hasNext,
                    onPrevious = onNavigatePrevious,
                    onNext = onNavigateNext
                )
            }
        }
    }
}

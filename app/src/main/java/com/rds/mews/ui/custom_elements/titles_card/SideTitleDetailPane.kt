package com.rds.mews.ui.custom_elements.titles_card

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.rds.mews.localcore.MediaWithSource
import com.rds.mews.localcore.Title
import com.rds.mews.localcore.TitleCardStates
import com.rds.mews.localcore.TitleSorting
import com.rds.mews.ui.theme.Shapes
import kotlin.math.roundToInt

@Composable
fun SideTitleDetailPane(
    activeTitle: Title?,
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

                Surface(
                    modifier = Modifier
                        .width(cardWidthDp)
                        .heightIn(max = maxCardHeightDp)
                        .wrapContentHeight()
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
                        onSwitchStoryline = onSwitchStoryline,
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
                        wrapContentHeight = true,
                        allowCollapseOnHeaderClick = false,
                        animateContentEntrance = false,
                        surfaceColor = cardSurfaceColor
                    )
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

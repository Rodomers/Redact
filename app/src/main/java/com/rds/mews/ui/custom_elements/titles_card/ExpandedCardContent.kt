package com.rds.mews.ui.custom_elements.titles_card

import android.annotation.SuppressLint
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.sp
import coil.annotation.ExperimentalCoilApi
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.rds.mews.R
import com.rds.mews.core.text.TextSanitizer
import com.rds.mews.localcore.ArrowPosition
import com.rds.mews.localcore.IconButtonInputs
import com.rds.mews.localcore.MediaWithSource
import com.rds.mews.localcore.SourceMessages
import com.rds.mews.localcore.TextButtonInputs
import com.rds.mews.localcore.Title
import com.rds.mews.localcore.TitleSorting
import com.rds.mews.localcore.copyTextToClipboard
import com.rds.mews.localcore.getFormattedTimeUnix
import com.rds.mews.localcore.safeOpenExternalUrl
import com.rds.mews.ui.custom_elements.AnimatedSegmentedControl
import com.rds.mews.ui.custom_elements.CustomDropdown
import com.rds.mews.ui.custom_elements.CustomHeaderContent
import com.rds.mews.ui.custom_elements.CustomIconButton
import com.rds.mews.ui.custom_elements.CustomTextButton
import com.rds.mews.ui.custom_elements.ExpandableContainer
import com.rds.mews.ui.custom_elements.customHeader
import com.rds.mews.ui.custom_elements.image_viewer.DynamicPagerIndicator
import com.rds.mews.ui.custom_elements.image_viewer.VideoThumbnailFetcher
import com.rds.mews.ui.custom_elements.image_viewer.isVideoUrl
import com.rds.mews.ui.theme.Shapes
import dev.jeziellago.compose.markdowntext.MarkdownText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

internal val MEDIA_LOADING_PLACEHOLDER_HEIGHT = 150.dp
internal val MEDIA_VIEWER_HEIGHT = 250.dp

@OptIn(ExperimentalCoilApi::class)
@SuppressLint("ConfigurationScreenWidthHeight", "AutoboxingStateCreation")
@Composable
internal fun ExpandedCardContent(
    title: Title,
    titleSorting: TitleSorting,
    sources: List<SourceMessages>?,
    changeSourceState: (Long, String) -> Unit,
    onBanTheme: (String) -> Unit,
    onMarkAsUnread: () -> Unit,
    onMarkAsPinned: (Boolean) -> Unit,
    pagerState: PagerState,
    rememberPage: (Int) -> Unit,
    onCollapse: () -> Unit,
    maxHeight: Dp,
    contentAlpha: Float,
    targetWidth: Dp,
    expansionProgress: Float,
    originalNoTime: Boolean,
    showSnippet: Boolean,
    isRead: Boolean,
    headerStartColor: Color,
    dynamicMediaUrls: List<MediaWithSource>?,
    onLoadMediaUrls: () -> Unit,
    currentImage: Int,
    onImageChanged: (Int) -> Unit,
    sanitizeCopiedText: Boolean,
    scrollState: ScrollState,
    collapsedBounds: Rect,
    clickedImageIndex: Int?,
    onImageClicked: (Int) -> Unit,
    onMediaItemBoundsChanged: (Int, Rect) -> Unit,
    onMediaContainerBoundsChanged: (Rect) -> Unit,
    externalNestedScrollConnection: NestedScrollConnection? = null,
    onHeaderHeightChanged: (Int) -> Unit = {},
    wrapContentHeight: Boolean = false,
    allowCollapseOnHeaderClick: Boolean = true,
    animateContentEntrance: Boolean = true,
    surfaceColor: Color = MaterialTheme.colorScheme.surface,
    contentAlphaProvider: (() -> Float)? = null,
    expansionProgressProvider: (() -> Float)? = null
) {
    val effectiveExpansionProgressProvider = remember(expansionProgressProvider, expansionProgress) {
        expansionProgressProvider ?: { expansionProgress }
    }
    val effectiveContentAlphaProvider = remember(contentAlphaProvider, contentAlpha) {
        contentAlphaProvider ?: { contentAlpha }
    }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val handler = LocalUriHandler.current
    val currentOnHeaderHeightChanged by rememberUpdatedState(onHeaderHeightChanged)
    val haptics = LocalHapticFeedback.current

    val shouldAnimate = remember(isRead, animateContentEntrance) { animateContentEntrance && !isRead }

    val dropdownTransitionState = remember { MutableTransitionState(false) }
    var buttonBounds by remember { mutableStateOf<IntRect?>(null) }
    val bottomPanelHeight = 50.dp
    val bottomPanelItemsColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.8f)
    val headerEndColor = MaterialTheme.colorScheme.secondaryContainer
    val shouldAnimateHeader = headerStartColor != headerEndColor

    val mediaCount = dynamicMediaUrls?.size ?: 0
    val targetImagePage = if (mediaCount > 0) currentImage.coerceIn(0, mediaCount - 1) else 0
    val imagePagerState = rememberPagerState(
        initialPage = targetImagePage,
        pageCount = { mediaCount }
    )
    val latestTargetImagePage by rememberUpdatedState(targetImagePage)
    var isProgrammaticImageScroll by remember(title.id) { mutableStateOf(false) }
    var wasUserImageScrolling by remember(title.id) { mutableStateOf(false) }

    LaunchedEffect(title.id, sources) {
        onLoadMediaUrls()
    }

    LaunchedEffect(targetImagePage, mediaCount) {
        if (mediaCount > 0 && !imagePagerState.isScrollInProgress && imagePagerState.currentPage != targetImagePage) {
            isProgrammaticImageScroll = true
            try {
                imagePagerState.scrollToPage(targetImagePage)
            } finally {
                isProgrammaticImageScroll = false
            }
        }
    }

    LaunchedEffect(imagePagerState, mediaCount) {
        if (mediaCount <= 0) {
            wasUserImageScrolling = false
            return@LaunchedEffect
        }
        snapshotFlow { imagePagerState.isScrollInProgress to imagePagerState.currentPage }
            .collect { (scrolling, page) ->
                if (scrolling && !isProgrammaticImageScroll) {
                    wasUserImageScrolling = true
                } else if (!scrolling && wasUserImageScrolling) {
                    wasUserImageScrolling = false
                    if (!isProgrammaticImageScroll) {
                        val safePage = page.coerceIn(0, mediaCount - 1)
                        if (safePage != latestTargetImagePage) {
                            onImageChanged(safePage)
                        }
                    }
                }
            }
    }

    val summary = if (sanitizeCopiedText) TextSanitizer.sanitize(title.summary, saveWhitespace = true) else title.summary
    val boldTitle = if (sanitizeCopiedText) "" else "**"
    val copiedText =
        "$boldTitle${title.title}$boldTitle\n\n$summary\n\n${stringResource(R.string.titles_card_source)}: ${stringResource(R.string.app_name)}, ${title.sources}"
    fun copyText() { copyTextToClipboard(context, copiedText) }
    fun shareText() {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, copiedText)
        }
        context.startActivity(Intent.createChooser(sendIntent, null))
    }
    val isPinned = title.isPinned
    val buttons = listOf(
        TextButtonInputs(stringResource(R.string.share_btn_desc), ::shareText),
        TextButtonInputs(stringResource(if (!isPinned) R.string.pin_btn_desc else R.string.unpin_btn_desc), { onMarkAsPinned(!isPinned) }),
        TextButtonInputs(stringResource(R.string.mark_as_unread_btn_desc), onMarkAsUnread)
    )

    val nudgeOffset = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        if (shouldAnimate && sources?.isNotEmpty() == true) {
            delay(500.milliseconds)
            nudgeOffset.animateTo(
                targetValue = if (pagerState.targetPage == 0) -36f else 36f,
                animationSpec = tween(durationMillis = 200)
            )
            nudgeOffset.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy)
            )
        }
    }
    LaunchedEffect(pagerState.targetPage) { rememberPage(pagerState.targetPage) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .wrapContentHeight()
    ) {
        val snippetWidthDp = with(density) { collapsedBounds.width.toDp() }
        val headerClickModifier = if (allowCollapseOnHeaderClick) {
            Modifier.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onCollapse() }
        } else {
            Modifier
        }

        Surface(
            shape = Shapes.large,
            color = Color.Transparent,
            modifier = Modifier
                .fillMaxWidth()
                .clip(Shapes.large)
                .then(headerClickModifier)
                .drawBehind {
                    if (!shouldAnimateHeader) drawRect(headerEndColor)
                    else {
                        drawRect(headerStartColor)
                        val progress = effectiveExpansionProgressProvider().coerceIn(0f, 1f)
                        if (progress > 0f) {
                            drawRect(
                                color = headerEndColor,
                                topLeft = Offset.Zero,
                                size = Size(
                                    width = size.width * progress,
                                    height = size.height
                                )
                            )
                        }
                    }
                }
        ) {
            val targetWidthPx = with(density) { targetWidth.toPx() }
            val hasWidthChange = abs(collapsedBounds.width - targetWidthPx) > 1f

            Column {
                val headerBoxModifier = (if (expansionProgressProvider != null && !hasWidthChange) {
                    Modifier.fillMaxWidth()
                } else if (expansionProgressProvider != null) {
                    Modifier.layout { measurable, constraints ->
                        val p = effectiveExpansionProgressProvider().coerceIn(0f, 1f)
                        val w = (collapsedBounds.width + (targetWidthPx - collapsedBounds.width) * p)
                            .roundToInt()
                            .coerceIn(0, constraints.maxWidth)
                        val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
                        layout(constraints.maxWidth, placeable.height) {
                            placeable.place(0, 0)
                        }
                    }
                } else {
                    val currentHeaderWidthDp = with(density) {
                        (collapsedBounds.width + (targetWidthPx - collapsedBounds.width) * expansionProgress).toDp()
                    }
                    Modifier.width(currentHeaderWidthDp)
                }).onSizeChanged(remember {
                    { size ->
                        if (size.height > 0) currentOnHeaderHeightChanged(size.height)
                    }
                })

                Box(modifier = headerBoxModifier) {
                    TitlesHeaderContent(
                        title = title,
                        titleSorting = titleSorting,
                        noTime = false,
                        isRead = isRead,
                        onClicked = {},
                        clickableEnabled = false,
                        expansionFraction = expansionProgress,
                        originalNoTime = originalNoTime,
                        expansionFractionProvider = expansionProgressProvider,
                        isOverlayHeader = expansionProgressProvider != null
                    )
                }

                if (showSnippet && expansionProgressProvider != null) {
                    Box(
                        modifier = Modifier
                            .width(snippetWidthDp)
                            .clipToBounds()
                            .layout { measurable, constraints ->
                                val p = effectiveExpansionProgressProvider().coerceIn(0f, 1f)
                                val factor = (1f - p * 2.5f).coerceIn(0f, 1f)
                                if (factor <= 0f) {
                                    layout(0, 0) {}
                                } else {
                                    val placeable = measurable.measure(constraints)
                                    val targetHeight = (placeable.height * factor).roundToInt()
                                    layout(placeable.width, targetHeight) {
                                        placeable.place(0, 0)
                                    }
                                }
                            }
                            .graphicsLayer {
                                val p = effectiveExpansionProgressProvider().coerceIn(0f, 1f)
                                alpha = (1f - p * 2.5f).coerceIn(0f, 1f)
                                translationY = -(10.dp.toPx() * p)
                            }
                    ) {
                        SnippetText(
                            text = title.summary,
                            modifier = Modifier.padding(bottom = 12.dp),
                            alpha = if (isRead) 0.6f else 1f
                        )
                    }
                } else if (showSnippet) {
                    val snippetAlpha = (1f - expansionProgress * 2.5f).coerceIn(0f, 1f)
                    if (snippetAlpha > 0f) {
                        Box(modifier = Modifier.width(snippetWidthDp)) {
                            SnippetText(
                                text = title.summary,
                                modifier = Modifier.graphicsLayer {
                                    alpha = snippetAlpha * if (isRead) 0.6f else 1f
                                    translationY = -(10.dp.toPx() * expansionProgress)
                                }
                            )
                        }
                    }
                }
            }
        }

        var page0HeightPx by remember(title.id, wrapContentHeight) { mutableIntStateOf(0) }
        var scrollViewportBounds by remember { mutableStateOf<Rect?>(null) }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .clipToBounds()
                .onGloballyPositioned { coordinates ->
                    scrollViewportBounds = coordinates.boundsInWindow()
                }
        ) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = if (wrapContentHeight) 1 else 0,
                userScrollEnabled = sources?.isNotEmpty() ?: false,
                verticalAlignment = Alignment.Top,
                modifier = Modifier
                    .requiredWidth(targetWidth)
                    .then(if (wrapContentHeight) Modifier.wrapContentHeight() else Modifier.fillMaxHeight())
                    .graphicsLayer {
                        alpha = effectiveContentAlphaProvider()
                        translationX = nudgeOffset.value
                    }
            ) { page ->
                when (page) {
                    0 -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { size ->
                                    if (wrapContentHeight && size.height > 0 && page0HeightPx != size.height) {
                                        page0HeightPx = size.height
                                    }
                                }
                                .then(
                                    if (externalNestedScrollConnection != null) {
                                        Modifier.nestedScroll(externalNestedScrollConnection)
                                    } else Modifier
                                )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(scrollState)
                                    .padding(horizontal = 16.dp)
                            ) {
                                Spacer(modifier = Modifier.height(8.dp))

                                Box(modifier = Modifier.fillMaxWidth()) {
                                    val textColor = MaterialTheme.colorScheme.onSurface
                                    key(title.id, textColor) {
                                        MarkdownText(
                                            markdown = title.summary.trim(),
                                            modifier = Modifier.fillMaxWidth(),
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontSize = 14.2.sp,
                                                lineHeight = 22.2.sp,
                                                color = textColor
                                            )
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .combinedClickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = {},
                                                onLongClick = {
                                                    copyText()
                                                    Toast.makeText(
                                                        context,
                                                        R.string.titles_card_copied,
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                }
                                            )
                                    )
                                }

                                if (dynamicMediaUrls == null) {
                                    if (!wrapContentHeight) {
                                        Spacer(modifier = Modifier.height(16.dp))
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(MEDIA_LOADING_PLACEHOLDER_HEIGHT),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator()
                                        }
                                    }
                                } else if (dynamicMediaUrls.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(16.dp))
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(MEDIA_VIEWER_HEIGHT)
                                            .onGloballyPositioned { coordinates ->
                                                onMediaContainerBoundsChanged(coordinates.boundsInWindow())
                                            }
                                            .clip(Shapes.large)
                                    ) {
                                        HorizontalPager(
                                            state = imagePagerState,
                                            modifier = Modifier.fillMaxSize(),
                                        ) { pageIndex ->
                                            val mediaItem = dynamicMediaUrls.getOrNull(pageIndex) ?: return@HorizontalPager
                                            val mediaUrl = mediaItem.mediaLink
                                            val isVideo = remember(mediaUrl) { isVideoUrl(mediaUrl) }
                                            val isImageFullOpened = clickedImageIndex == pageIndex
                                            val imageAlpha by animateFloatAsState(
                                                targetValue = if (isImageFullOpened) 0f else 1f,
                                                animationSpec = tween(durationMillis = 200),
                                                label = "titlesCardImageAlpha"
                                            )
                                            var retryCount by remember(mediaUrl) { mutableStateOf(0) }
                                            var lastRetryTime by remember(mediaUrl) { mutableStateOf(0L) }
                                            var isLoadError by remember(mediaUrl) { mutableStateOf(false) }
                                            var mediaCoordinates by remember(pageIndex, mediaUrl) { mutableStateOf<LayoutCoordinates?>(null) }
                                            var isMediaVisibleEnough by remember(pageIndex, mediaUrl) { mutableStateOf(true) }

                                            val imageRequest = remember(mediaUrl, retryCount, isVideo) {
                                                ImageRequest.Builder(context)
                                                    .data(mediaUrl)
                                                    .precision(coil.size.Precision.EXACT)
                                                    .apply {
                                                        if (isVideo) {
                                                            fetcherFactory(VideoThumbnailFetcher.Factory())
                                                            memoryCacheKey("video_thumb_${mediaUrl}_$retryCount")
                                                        }
                                                    }
                                                    .diskCachePolicy(CachePolicy.ENABLED)
                                                    .memoryCachePolicy(CachePolicy.ENABLED)
                                                    .setParameter("retry_token", retryCount, memoryCacheKey = null)
                                                    .listener(
                                                        onError = { _, _ -> isLoadError = true },
                                                        onSuccess = { _, _ -> isLoadError = false }
                                                    )
                                                    .build()
                                            }

                                            val canRetry = retryCount < 3 && (System.currentTimeMillis() - lastRetryTime > 2000L)
                                            val onRetryClick: () -> Unit = {
                                                if (canRetry) {
                                                    lastRetryTime = System.currentTimeMillis()
                                                    retryCount++
                                                    isLoadError = false
                                                    if (isVideo) {
                                                        VideoThumbnailFetcher.clearCachedThumbnail(context, mediaUrl)
                                                        coil.Coil.imageLoader(context).memoryCache?.remove(
                                                            coil.memory.MemoryCache.Key("video_thumb_${mediaUrl}_${retryCount - 1}")
                                                        )
                                                    } else {
                                                        coil.Coil.imageLoader(context).diskCache?.remove(mediaUrl)
                                                        coil.Coil.imageLoader(context).memoryCache?.remove(coil.memory.MemoryCache.Key(mediaUrl))
                                                    }
                                                }
                                            }

                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                                    .onGloballyPositioned { coordinates ->
                                                        mediaCoordinates = coordinates
                                                        val visibleBounds = coordinates.boundsInWindow()
                                                        onMediaItemBoundsChanged(pageIndex, visibleBounds)
                                                        isMediaVisibleEnough = isMediaVisibleFractionAtLeast(
                                                            coordinates = coordinates,
                                                            viewportBounds = scrollViewportBounds,
                                                            bottomOcclusionPx = with(density) { bottomPanelHeight.toPx() }
                                                        )
                                                    }
                                                    .clickable(
                                                        enabled = !isImageFullOpened && (!isLoadError || isVideo) && isMediaVisibleEnough
                                                    ) {
                                                        val canOpen = isMediaVisibleFractionAtLeast(
                                                            coordinates = mediaCoordinates,
                                                            viewportBounds = scrollViewportBounds,
                                                            bottomOcclusionPx = with(density) { bottomPanelHeight.toPx() }
                                                        )
                                                        if (canOpen) {
                                                            onImageClicked(pageIndex)
                                                        }
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (isLoadError && !isVideo) {
                                                    Column(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(MaterialTheme.colorScheme.surfaceVariant),
                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                        verticalArrangement = Arrangement.Center
                                                    ) {
                                                        CustomIconButton(
                                                            inputs = IconButtonInputs(
                                                                icon = Icons.Default.Refresh,
                                                                action = onRetryClick
                                                            ),
                                                            defaultBackgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                                                            modifier = Modifier
                                                                .size(40.dp)
                                                                .alpha(if (canRetry) 1f else 0.4f),
                                                            iconModifier = Modifier.size(20.dp),
                                                            shape = Shapes.large
                                                        )
                                                    }
                                                } else {
                                                    if (!isLoadError) {
                                                        AsyncImage(
                                                            model = imageRequest,
                                                            contentDescription = null,
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .blur(24.dp)
                                                                .alpha(0.6f),
                                                            contentScale = ContentScale.Crop
                                                        )

                                                        AsyncImage(
                                                            model = imageRequest,
                                                            contentDescription = null,
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .graphicsLayer {
                                                                    alpha = imageAlpha
                                                                },
                                                            contentScale = ContentScale.Fit
                                                        )
                                                    }

                                                    if (isVideo && !isImageFullOpened) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(44.dp)
                                                                .clip(CircleShape)
                                                                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f)),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.PlayArrow,
                                                                contentDescription = null,
                                                                tint = Color.White,
                                                                modifier = Modifier.size(26.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        DynamicPagerIndicator(
                                            currentPage = imagePagerState.currentPage,
                                            pageCount = dynamicMediaUrls.size,
                                            modifier = Modifier
                                                .align(Alignment.BottomCenter)
                                                .padding(bottom = 8.dp)
                                        )
                                    }
                                }

                                if (title.keywords.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(16.dp))
                                    val maxVisibleYPx = with(density) {
                                        (collapsedBounds.top + maxHeight.toPx())
                                    }

                                    val keywordBgColor = if (surfaceColor == MaterialTheme.colorScheme.surfaceContainerLow) {
                                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    }

                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        title.keywords.forEachIndexed { index, keyword ->
                                            AnimatedKeywordTag(
                                                keyword = keyword,
                                                index = index,
                                                isExpanded = expansionProgress > 0.5f,
                                                maxVisibleYPx = maxVisibleYPx,
                                                onBanTheme = onBanTheme,
                                                haptics = haptics,
                                                shouldAnimate = shouldAnimate,
                                                backgroundColor = keywordBgColor
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(bottomPanelHeight + 4.dp))
                            }
                        }
                    }
                    1 -> {
                        val page1Modifier = if (wrapContentHeight) {
                            if (page0HeightPx > 0) {
                                Modifier
                                    .fillMaxWidth()
                                    .height(with(density) { page0HeightPx.toDp() })
                            } else if (pagerState.currentPage == 0) {
                                Modifier
                                    .fillMaxWidth()
                                    .height(0.dp)
                            } else {
                                Modifier.fillMaxWidth()
                            }
                        } else {
                            Modifier.fillMaxWidth()
                        }
                        Box(modifier = page1Modifier) {
                            if (sources == null) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = title.sources,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 8.dp),
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = title.ids,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp)
                                    )
                                    Spacer(modifier = Modifier.height(bottomPanelHeight + 4.dp))
                                }
                            } else {
                                val allMessages = remember(sources) { sources.flatMap { it.messages } }
                                val minLength = remember(allMessages) { allMessages.minOfOrNull { it.originalText.length } ?: 0 }
                                val maxLength = remember(allMessages) { allMessages.maxOfOrNull { it.originalText.length } ?: 1 }
                                val headerColor = MaterialTheme.colorScheme.secondaryContainer
                                if (wrapContentHeight) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(horizontal = 8.dp)
                                    ) {
                                        sources.forEach { pack ->
                                            val source = pack.source
                                            val state = pack.state
                                            val messages = pack.messages
                                            val sourceName = if (source != null) source.currentName ?: source.originalName else "null"
                                            CustomHeaderContent(
                                                text = sourceName,
                                                isExpanded = state,
                                                onHeaderClick = { changeSourceState(title.id, sourceName) },
                                                onTextClick = { source?.let { safeOpenExternalUrl(handler, it.websiteUrl) } },
                                                fontSize = 16.sp,
                                                buttonsColor = headerColor,
                                                showBackground = false,
                                                modifier = Modifier.height(55.dp)
                                            )
                                            ExpandableContainer(visible = state) {
                                                Box(modifier = Modifier.padding(start = 16.dp, bottom = 16.dp)) {
                                                    FlowRow(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                                        maxItemsInEachRow = 5
                                                    ) {
                                                        messages.forEach { item ->
                                                            val padding = remember(
                                                                item.originalText.length,
                                                                minLength,
                                                                maxLength
                                                            ) {
                                                                if (maxLength == minLength) 12.dp + (48.dp * (item.originalText.length / 200f).coerceIn(
                                                                    0f,
                                                                    1f
                                                                ))
                                                                else 12.dp + (48.dp * ((item.originalText.length - minLength).toFloat() / (maxLength - minLength)))
                                                            }
                                                            CustomTextButton(
                                                                inputs = TextButtonInputs(
                                                                    getFormattedTimeUnix(item.time),
                                                                    { safeOpenExternalUrl(handler, item.link) }),
                                                                horizontalPadding = padding,
                                                                defaultBackgroundColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.9f),
                                                                shape = Shapes.large
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        Spacer(
                                            modifier = Modifier
                                                .height(bottomPanelHeight + 4.dp)
                                                .fillMaxWidth()
                                        )
                                    }
                                } else {
                                    LazyVerticalGrid(modifier = Modifier
                                        .padding(horizontal = 8.dp)
                                        .fillMaxWidth(), columns = GridCells.Fixed(1)) {
                                        sources.forEach { pack ->
                                            val source = pack.source
                                            val state = pack.state
                                            val messages = pack.messages
                                            val sourceName = if (source != null) source.currentName ?: source.originalName else "null"
                                            customHeader(
                                                text = sourceName,
                                                isExpanded = state,
                                                onHeaderClick = { changeSourceState(title.id, sourceName) },
                                                onTextClick = { source?.let { safeOpenExternalUrl(handler, it.websiteUrl) } },
                                                fontSize = 16.sp,
                                                buttonsColor = headerColor,
                                                modifier = Modifier.height(55.dp)
                                            )
                                            item(key = "${title.id}_$source") {
                                                Column(modifier = Modifier.fillMaxWidth()) {
                                                    ExpandableContainer(visible = state) {
                                                        Box(modifier = Modifier.padding(start = 16.dp, bottom = 16.dp)) {
                                                            FlowRow(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.spacedBy(
                                                                    8.dp
                                                                ),
                                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                                                maxItemsInEachRow = 5
                                                            ) {
                                                                messages.forEach { item ->
                                                                    val padding = remember(
                                                                        item.originalText.length,
                                                                        minLength,
                                                                        maxLength
                                                                    ) {
                                                                        if (maxLength == minLength) 12.dp + (48.dp * (item.originalText.length / 200f).coerceIn(
                                                                            0f,
                                                                            1f
                                                                        ))
                                                                        else 12.dp + (48.dp * ((item.originalText.length - minLength).toFloat() / (maxLength - minLength)))
                                                                    }
                                                                    CustomTextButton(
                                                                        inputs = TextButtonInputs(
                                                                            getFormattedTimeUnix(item.time),
                                                                            { safeOpenExternalUrl(handler, item.link) }),
                                                                        horizontalPadding = padding,
                                                                        defaultBackgroundColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha=0.9f),
                                                                        shape = Shapes.large
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        item(span = { GridItemSpan(maxLineSpan) }) { Spacer(modifier = Modifier
                                            .height(bottomPanelHeight - 8.dp)
                                            .fillMaxWidth()) }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                surfaceColor.copy(0.7f),
                                surfaceColor
                            )
                        )
                    )
                    .graphicsLayer { alpha = effectiveContentAlphaProvider() }
            ) {
                Row(modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    val messageCount = remember(title.sources, sources) { sources?.flatMap { it.messages }?.size ?: title.sources.split(" ").size }

                    AnimatedSegmentedControl(
                        items = listOf(
                            stringResource(R.string.titles_card_text) to {
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(
                                        0
                                    )
                                }
                            },
                            pluralStringResource(R.plurals.titles_card_sources, messageCount, messageCount) to {
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(1)
                                }
                            }),
                        selectedIndex = pagerState.currentPage,
                        modifier = Modifier.padding(bottom = 8.dp),
                        backgroundColor = bottomPanelItemsColor,
                        enabled = sources?.isNotEmpty() ?: false,
                        indicatorColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        itemPadding = 2.dp
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    CustomIconButton(
                        inputs = IconButtonInputs(
                            Icons.Default.MoreVert,
                            {
                                dropdownTransitionState.targetState =
                                    !dropdownTransitionState.currentState
                            }),
                        modifier = Modifier
                            .size(40.dp)
                            .padding(bottom = 6.dp)
                            .align(Alignment.CenterVertically)
                            .onGloballyPositioned {
                                buttonBounds = it.boundsInWindow().roundToIntRect()
                            },
                        iconModifier = Modifier.size(18.dp),
                        defaultBackgroundColor = bottomPanelItemsColor,
                        transitionBackgroundColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(
                            alpha = 0.7f
                        ),
                        transitionState = dropdownTransitionState,
                        shape = Shapes.large
                    )
                    if (dropdownTransitionState.currentState || dropdownTransitionState.targetState) {
                        CustomDropdown(
                            transitionState = dropdownTransitionState,
                            buttons = buttons,
                            inputBounds = buttonBounds,
                            density = density,
                            onDismissRequest = { dropdownTransitionState.targetState = false },
                            arrowPosition = ArrowPosition.BottomRight,
                            backgroundColor = MaterialTheme.colorScheme.secondaryContainer
                        )
                    }
                }
            }
        }
    }
}

internal fun isMediaVisibleFractionAtLeast(
    coordinates: LayoutCoordinates?,
    viewportBounds: Rect? = null,
    bottomOcclusionPx: Float = 0f,
    minFraction: Float = 0.30f
): Boolean {
    if (coordinates == null || !coordinates.isAttached) return false
    val fullRect = coordinates.boundsInWindow(clipBounds = false)
    val totalArea = fullRect.width * fullRect.height
    if (totalArea <= 0f) return false
    var visibleRect = coordinates.boundsInWindow(clipBounds = true)
    if (visibleRect.isEmpty) return false
    if (viewportBounds != null && !viewportBounds.isEmpty) {
        val clampedOcclusion = bottomOcclusionPx.coerceAtMost(viewportBounds.height * 0.25f)
        val effectiveViewport = Rect(
            left = viewportBounds.left,
            top = viewportBounds.top,
            right = viewportBounds.right,
            bottom = (viewportBounds.bottom - clampedOcclusion).coerceAtLeast(viewportBounds.top)
        )
        visibleRect = visibleRect.intersect(effectiveViewport)
    }
    if (visibleRect.isEmpty || visibleRect.width <= 0f || visibleRect.height <= 0f) return false
    val visibleArea = visibleRect.width * visibleRect.height
    return (visibleArea / totalArea) >= minFraction
}

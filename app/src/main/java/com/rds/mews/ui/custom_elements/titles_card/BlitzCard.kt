package com.rds.mews.ui.custom_elements.titles_card

import android.annotation.SuppressLint
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.toSize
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
import com.rds.mews.localcore.TitleCardStates
import com.rds.mews.localcore.copyTextToClipboard
import com.rds.mews.localcore.getFormattedTimeUnix
import com.rds.mews.localcore.safeOpenExternalUrl
import com.rds.mews.ui.adaptive.LocalAdaptiveLayoutInfo
import com.rds.mews.ui.custom_elements.CustomDropdown
import com.rds.mews.ui.custom_elements.CustomIconButton
import com.rds.mews.ui.custom_elements.CustomTextButton
import com.rds.mews.ui.custom_elements.DetachableOverlayCard
import com.rds.mews.ui.custom_elements.image_viewer.DynamicPagerIndicator
import com.rds.mews.ui.custom_elements.image_viewer.VideoThumbnailFetcher
import com.rds.mews.ui.custom_elements.image_viewer.isVideoUrl
import com.rds.mews.ui.theme.Shapes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.time.Duration.Companion.milliseconds

private data class IconParams(
    val defaultIconColor: Color,
    val transitionIconColor: Color,
    val iconSize: Dp
)

@SuppressLint("ConfigurationScreenWidthHeight")
@Composable
fun BlitzCard(
    title: Title,
    isExpanded: Boolean,
    onToggleExpanded: (Rect?) -> Unit,
    onTogglePin: (Boolean) -> Unit,
    sources: List<SourceMessages>?,
    sanitizeCopiedText: Boolean,
    dynamicMediaUrls: List<MediaWithSource>? = null,
    onLoadMediaUrls: () -> Unit = {},
    clickedImageIndex: Int? = null,
    currentImage: Int = 0,
    onImageChanged: (Int) -> Unit,
    onImageClicked: (Int) -> Unit,
    onMediaItemBoundsChanged: (Int, Rect) -> Unit = { _, _ -> },
    onMediaContainerBoundsChanged: (Rect) -> Unit = {},
    customWidth: Dp? = null,
    @SuppressLint("ModifierParameter") modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val adaptiveInfo = LocalAdaptiveLayoutInfo.current
    val haptics = LocalHapticFeedback.current

    val filteredMediaUrls = remember(dynamicMediaUrls) {
        dynamicMediaUrls?.filter { (it.message?.source?.showMedia ?: false) && it.mediaLink.isNotBlank() }
    }
    val hasMedia = filteredMediaUrls?.isNotEmpty() == true

    val maxCardWidth = (config.screenWidthDp - 36).dp.coerceIn(240.dp, 420.dp)
    val defaultWidth = if (hasMedia) maxCardWidth else (config.screenWidthDp * 0.7f).dp.coerceIn(220.dp, 320.dp)
    val cardWidth = customWidth ?: defaultWidth

    var cardBounds by remember { mutableStateOf<Rect?>(null) }

    val sourceLabel = stringResource(R.string.titles_card_source)
    val appNameLabel = stringResource(R.string.app_name)
    val copiedToastText = stringResource(R.string.titles_card_copied)

    val copiedText = remember(title.summary, title.sources, sanitizeCopiedText, sourceLabel, appNameLabel) {
        val summary = if (sanitizeCopiedText) TextSanitizer.sanitize(title.summary, saveWhitespace = true) else title.summary
        val sourcesFormatted = title.sources
        "$summary\n\n$sourceLabel: $appNameLabel, $sourcesFormatted"
    }

    val onShareAction: () -> Unit = {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, copiedText)
        }
        context.startActivity(Intent.createChooser(sendIntent, null))
    }

    val onCopyAction: () -> Unit = {
        copyTextToClipboard(context, copiedText)
        Toast.makeText(context, copiedToastText, Toast.LENGTH_SHORT).show()
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    LaunchedEffect(title.id, sources) {
        onLoadMediaUrls()
    }

    Surface(
        modifier = modifier
            .width(cardWidth)
            .wrapContentHeight()
            .onGloballyPositioned { coordinates ->
                cardBounds = Rect(
                    offset = coordinates.positionInWindow(),
                    size = coordinates.size.toSize()
                )
            }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { onToggleExpanded(cardBounds) },
                onLongClick = onCopyAction
            ),
        shape = Shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        border = if (isExpanded && adaptiveInfo.isWideScreen) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f))
        } else null,
        shadowElevation = 0.dp
    ) {
        BlitzCardInnerContent(
            title = title,
            validMedia = filteredMediaUrls ?: emptyList(),
            clickedImageIndex = clickedImageIndex,
            currentImage = currentImage,
            isOverlayMode = false,
            isExpanded = isExpanded,
            onTogglePin = onTogglePin,
            onShare = onShareAction,
            onLongClick = onCopyAction,
            onCardClick = { onToggleExpanded(cardBounds) },
            onImageChanged = onImageChanged,
            onImageClicked = onImageClicked,
            onMediaItemBoundsChanged = onMediaItemBoundsChanged,
            onMediaContainerBoundsChanged = onMediaContainerBoundsChanged
        )
    }
}

@OptIn(ExperimentalCoilApi::class)
@Composable
internal fun BlitzCardInnerContent(
    title: Title,
    validMedia: List<MediaWithSource>,
    clickedImageIndex: Int?,
    currentImage: Int = 0,
    isOverlayMode: Boolean,
    isExpanded: Boolean,
    onTogglePin: (Boolean) -> Unit,
    onShare: () -> Unit,
    onLongClick: () -> Unit,
    onCardClick: () -> Unit,
    onImageChanged: (Int) -> Unit,
    onImageClicked: (Int) -> Unit,
    onMediaItemBoundsChanged: (Int, Rect) -> Unit,
    onMediaContainerBoundsChanged: (Rect) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val windowContainerSize = LocalWindowInfo.current.containerSize
    val windowViewportBounds = remember(windowContainerSize) {
        Rect(0f, 0f, windowContainerSize.width.toFloat(), windowContainerSize.height.toFloat())
    }
    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val mediaBottomOcclusionPx = if (isOverlayMode) {
        0f
    } else {
        with(density) { (86.dp + navBottomPadding).toPx() }
    }

    val dropdownTransitionState = remember { MutableTransitionState(false) }
    var buttonBounds by remember { mutableStateOf<IntRect?>(null) }

    val isPinned = title.isPinned
    val isRead = title.isRead
    val hasMedia = validMedia.isNotEmpty()
    val isActiveMediaHost = isOverlayMode || !isExpanded

    val mediaCount = validMedia.size
    val targetPage = if (mediaCount > 0) currentImage.coerceIn(0, mediaCount - 1) else 0
    val imagePagerState = rememberPagerState(
        initialPage = targetPage,
        pageCount = { mediaCount }
    )
    val latestTargetPage by rememberUpdatedState(targetPage)
    var isProgrammaticScroll by remember(title.id, isOverlayMode) { mutableStateOf(false) }
    var wasUserScrolling by remember(title.id, isOverlayMode) { mutableStateOf(false) }

    val currentWeight = if (isRead) FontWeight.Normal else FontWeight.Bold

    val targetAlpha = if (isRead) 0.65f else 1.0f
    val currentAlpha by animateFloatAsState(targetValue = targetAlpha, label = "contentAlpha")

    val iconParams = IconParams(
        MaterialTheme.colorScheme.surface,
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.17f),
        28.dp
    )
    var sharedMediaBounds by remember { mutableStateOf<Rect?>(null) }

    LaunchedEffect(targetPage, mediaCount, isActiveMediaHost) {
        if (isActiveMediaHost && mediaCount > 0 && !imagePagerState.isScrollInProgress && imagePagerState.currentPage != targetPage) {
            isProgrammaticScroll = true
            try {
                imagePagerState.scrollToPage(targetPage)
            } finally {
                isProgrammaticScroll = false
            }
        }
    }

    LaunchedEffect(imagePagerState, mediaCount, isActiveMediaHost) {
        if (!isActiveMediaHost || mediaCount <= 0) {
            wasUserScrolling = false
            return@LaunchedEffect
        }
        snapshotFlow { imagePagerState.isScrollInProgress to imagePagerState.currentPage }
            .collect { (scrolling, page) ->
                if (scrolling && !isProgrammaticScroll) {
                    wasUserScrolling = true
                } else if (!scrolling && wasUserScrolling) {
                    wasUserScrolling = false
                    if (!isProgrammaticScroll) {
                        val safePage = page.coerceIn(0, mediaCount - 1)
                        if (safePage != latestTargetPage) {
                            onImageChanged(safePage)
                        }
                    }
                }
            }
    }

    LaunchedEffect(isActiveMediaHost, sharedMediaBounds) {
        val bounds = sharedMediaBounds
        if (isActiveMediaHost && bounds != null) {
            onMediaContainerBoundsChanged(bounds)
        }
    }

    val dropdownButtons = listOf(
        TextButtonInputs(
            text = stringResource(R.string.share_btn_desc),
            action = onShare
        ),
        TextButtonInputs(
            text = stringResource(if (isPinned) R.string.unpin_btn_desc else R.string.pin_btn_desc),
            action = { onTogglePin(!isPinned) }
        )
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentHeight()
    ) {
        Layout(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 14.dp,
                    top = 12.dp,
                    end = if (hasMedia) 10.dp else 14.dp,
                    bottom = 10.dp
                ),
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        contentAlignment = Alignment.TopStart
                    ) {
                        Text(
                            text = title.summary.ifBlank { title.title },
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = currentWeight,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = currentAlpha)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onCardClick,
                                    onLongClick = onLongClick
                                )
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusTimeBadge(
                            eventTime = title.eventTime,
                            isRead = isRead,
                            isPinned = isPinned,
                            modifier = Modifier.heightIn(min = iconParams.iconSize)
                        )

                        if (!hasMedia) {
                            Spacer(modifier = Modifier.width(6.dp))
                            CustomIconButton(
                                inputs = IconButtonInputs(
                                    icon = Icons.Default.MoreVert,
                                    action = {
                                        dropdownTransitionState.targetState =
                                            !dropdownTransitionState.currentState
                                    }
                                ),
                                modifier = Modifier
                                    .requiredSize(iconParams.iconSize)
                                    .aspectRatio(1f)
                                    .onGloballyPositioned { coordinates ->
                                        buttonBounds = coordinates.boundsInWindow().roundToIntRect()
                                    },
                                iconModifier = Modifier.size(16.dp),
                                defaultBackgroundColor = iconParams.defaultIconColor,
                                transitionBackgroundColor = iconParams.transitionIconColor,
                                transitionState = dropdownTransitionState,
                                shape = Shapes.large
                            )
                        }
                    }
                }

                if (hasMedia) {
                    val isAnyImageFullOpened = clickedImageIndex != null && isActiveMediaHost
                    val anyImageAlpha by animateFloatAsState(
                        targetValue = if (isAnyImageFullOpened) 0f else 1f,
                        animationSpec = tween(durationMillis = 200),
                        label = "blitzAnyImageAlpha"
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { coordinates ->
                                sharedMediaBounds = coordinates.boundsInWindow()
                            }
                            .clip(Shapes.large)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        HorizontalPager(
                            state = imagePagerState,
                            userScrollEnabled = isOverlayMode && validMedia.size > 1,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxSize()
                        ) { page ->
                            val mediaItem = validMedia.getOrNull(page) ?: return@HorizontalPager
                            val mediaUrl = mediaItem.mediaLink
                            val isVideo = remember(mediaUrl) { isVideoUrl(mediaUrl) }
                            val isImageFullOpened = clickedImageIndex == page && isActiveMediaHost
                            val imageAlpha by animateFloatAsState(
                                targetValue = if (isImageFullOpened) 0f else 1f,
                                animationSpec = tween(durationMillis = 200),
                                label = "blitzImageAlpha"
                            )
                            var retryCount by remember(mediaUrl) { mutableIntStateOf(0) }
                            var lastRetryTime by remember(mediaUrl) { mutableLongStateOf(0L) }
                            var isLoadError by remember(mediaUrl) { mutableStateOf(false) }
                            var pageBounds by remember { mutableStateOf<Rect?>(null) }
                            var mediaCoordinates by remember(page, mediaUrl) { mutableStateOf<LayoutCoordinates?>(null) }
                            var isMediaVisibleEnough by remember(page, mediaUrl) { mutableStateOf(true) }

                            LaunchedEffect(isActiveMediaHost, pageBounds, page) {
                                val bounds = pageBounds
                                if (isActiveMediaHost && bounds != null) {
                                    onMediaItemBoundsChanged(page, bounds)
                                }
                            }

                            val imageRequest = remember(mediaUrl, retryCount, isVideo) {
                                ImageRequest.Builder(context)
                                    .data(mediaUrl)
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

                            val canRetry =
                                retryCount < 3 && (System.currentTimeMillis() - lastRetryTime > 2000L)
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
                                        coil.Coil.imageLoader(context).memoryCache?.remove(
                                            coil.memory.MemoryCache.Key(
                                                mediaUrl
                                            )
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { coordinates ->
                                        mediaCoordinates = coordinates
                                        pageBounds = coordinates.boundsInWindow()
                                        isMediaVisibleEnough = isMediaVisibleFractionAtLeast(
                                            coordinates = coordinates,
                                            viewportBounds = windowViewportBounds,
                                            bottomOcclusionPx = mediaBottomOcclusionPx
                                        )
                                    }
                                    .combinedClickable(
                                        enabled = !isImageFullOpened && (!isLoadError || isVideo) && isMediaVisibleEnough,
                                        onClick = {
                                            if (isMediaVisibleFractionAtLeast(
                                                    coordinates = mediaCoordinates,
                                                    viewportBounds = windowViewportBounds,
                                                    bottomOcclusionPx = mediaBottomOcclusionPx
                                                )
                                            ) {
                                                onImageClicked(page)
                                            }
                                        },
                                        onLongClick = onLongClick
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isLoadError && !isVideo) {
                                    CustomIconButton(
                                        inputs = IconButtonInputs(
                                            icon = Icons.Default.Refresh,
                                            action = onRetryClick
                                        ),
                                        defaultBackgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                                        modifier = Modifier
                                            .size(36.dp)
                                            .alpha(if (canRetry) 1f else 0.4f),
                                        iconModifier = Modifier.size(18.dp),
                                        shape = Shapes.large
                                    )
                                } else {
                                    if (!isLoadError) {
                                        AsyncImage(
                                            model = imageRequest,
                                            contentDescription = null,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .blur(24.dp)
                                                .alpha(0.6f)
                                                .clip(Shapes.large),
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
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PlayArrow,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(6.dp)
                                .graphicsLayer {
                                    alpha = anyImageAlpha
                                }
                        ) {
                            if (isOverlayMode && validMedia.size > 1) {
                                DynamicPagerIndicator(
                                    currentPage = imagePagerState.currentPage,
                                    pageCount = validMedia.size,
                                    modifier = Modifier.align(Alignment.CenterStart)
                                )
                            } else if (!isOverlayMode && validMedia.size > 1) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterStart)
                                        .background(
                                            color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.7f),
                                            shape = CircleShape
                                        )
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "+${validMedia.size - 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            CustomIconButton(
                                inputs = IconButtonInputs(
                                    icon = Icons.Default.MoreVert,
                                    action = {
                                        dropdownTransitionState.targetState =
                                            !dropdownTransitionState.currentState
                                    }
                                ),
                                modifier = Modifier
                                    .requiredSize(iconParams.iconSize)
                                    .aspectRatio(1f)
                                    .align(Alignment.CenterEnd)
                                    .onGloballyPositioned { coordinates ->
                                        buttonBounds = coordinates.boundsInWindow().roundToIntRect()
                                    },
                                iconModifier = Modifier.size(14.dp),
                                defaultBackgroundColor = iconParams.defaultIconColor.copy(alpha = 0.85f),
                                transitionBackgroundColor = iconParams.transitionIconColor,
                                transitionState = dropdownTransitionState,
                                shape = Shapes.large
                            )
                        }
                    }
                }
            }
        ) { measurables, constraints ->
            val totalWidth = constraints.maxWidth
            val textMeasurable = measurables[0]
            val mediaMeasurable = measurables.getOrNull(1)

            if (mediaMeasurable == null) {
                val textPlaceable = textMeasurable.measure(
                    Constraints(
                        minWidth = totalWidth,
                        maxWidth = totalWidth,
                        minHeight = 0,
                        maxHeight = Constraints.Infinity
                    )
                )
                layout(totalWidth, textPlaceable.height) {
                    textPlaceable.placeRelative(0, 0)
                }
            } else {
                val spacingPx = 10.dp.roundToPx()
                val availableForBoth = (totalWidth - spacingPx).coerceAtLeast(1)

                var lowWidth = (availableForBoth * 0.45f).toInt().coerceAtLeast(1)
                var highWidth = (availableForBoth * 0.75f).toInt().coerceAtLeast(lowWidth)
                var bestTextWidth = (lowWidth + highWidth) / 2

                repeat(6) {
                    val midWidth = (lowWidth + highWidth) / 2
                    val requiredTextHeight = textMeasurable.maxIntrinsicHeight(midWidth)
                    val squareSide = availableForBoth - midWidth
                    if (requiredTextHeight > squareSide) {
                        lowWidth = midWidth + 1
                    } else {
                        bestTextWidth = midWidth
                        highWidth = midWidth - 1
                    }
                }

                val mediaSide = availableForBoth - bestTextWidth
                val textHeight = textMeasurable.maxIntrinsicHeight(bestTextWidth)
                val finalHeight = maxOf(textHeight, mediaSide)

                val textPlaceable = textMeasurable.measure(
                    Constraints.fixed(bestTextWidth, finalHeight)
                )
                val mediaPlaceable = mediaMeasurable.measure(
                    Constraints.fixed(mediaSide, finalHeight)
                )

                layout(totalWidth, finalHeight) {
                    textPlaceable.placeRelative(0, 0)
                    mediaPlaceable.placeRelative(bestTextWidth + spacingPx, 0)
                }
            }
        }

        if (dropdownTransitionState.currentState || dropdownTransitionState.targetState) {
            CustomDropdown(
                transitionState = dropdownTransitionState,
                buttons = dropdownButtons,
                inputBounds = buttonBounds,
                density = density,
                onDismissRequest = { dropdownTransitionState.targetState = false },
                arrowPosition = ArrowPosition.BottomRight,
                backgroundColor = iconParams.defaultIconColor
            )
        }
    }
}


@SuppressLint("ConfigurationScreenWidthHeight")
@Composable
fun BlitzCarouselRow(
    items: List<Title>,
    expandedTitleId: Long? = null,
    titlesCardStates: Set<TitleCardStates>,
    dynamicMediaUrls: Map<Long, List<MediaWithSource>>,
    sanitizeCopiedText: Boolean,
    onToggleExpanded: (Title, Rect?) -> Unit,
    onTogglePin: (Long, Boolean) -> Unit,
    onLoadMediaUrls: (Long) -> Unit,
    onImageChanged: (Long, Int) -> Unit,
    onImageClicked: (Long, Int) -> Unit,
    onMediaItemBoundsChanged: (Long, Int, Rect) -> Unit = { _, _, _ -> },
    onMediaContainerBoundsChanged: (Long, Rect) -> Unit = { _, _ -> },
    markTitleAsRead: (Long, Boolean) -> Unit,
    carouselState: LazyListState = rememberLazyListState(),
    cardImagePages: Map<Long, Int> = emptyMap(),
    fullscreenTitleId: Long? = null,
    fullscreenPage: Int? = null,
    @SuppressLint("ModifierParameter") modifier: Modifier = Modifier
) {
    val isolateHorizontalGestures = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                return Offset(x = available.x, y = 0f)
            }
        }
    }

    LaunchedEffect(carouselState) {
        snapshotFlow { carouselState.layoutInfo.visibleItemsInfo }
            .map { visibleItems -> visibleItems.mapNotNull { it.key as? Long } }
            .distinctUntilChanged()
            .collect { visibleIds ->
                delay(1500.milliseconds)
                visibleIds.forEach { id ->
                    markTitleAsRead(id, true)
                }
            }
    }

    LaunchedEffect(items) {
        items.forEach { onLoadMediaUrls(it.id) }
    }

    var isReady by remember {
        mutableStateOf(items.all { dynamicMediaUrls.containsKey(it.id) })
    }

    LaunchedEffect(items, dynamicMediaUrls) {
        val allLoaded = items.all { dynamicMediaUrls.containsKey(it.id) }
        if (allLoaded) {
            isReady = true
        }
    }

    LaunchedEffect(Unit) {
        delay(5000.milliseconds)
        isReady = true
    }

    if (!isReady) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(160.dp),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(32.dp),
                color = MaterialTheme.colorScheme.primary
            )
        }
    } else {
        val adaptiveInfo = LocalAdaptiveLayoutInfo.current
        val carouselMediaSignature = remember(items, dynamicMediaUrls) {
            items.map { it.id to dynamicMediaUrls[it.id] }
        }
        val statesById = remember(titlesCardStates) {
            titlesCardStates.associateBy { it.id }
        }
        var cachedHeights by remember(items, carouselMediaSignature, adaptiveInfo.widthClass) {
            mutableStateOf<Pair<Int, Map<Long, Int>>?>(null)
        }

        SubcomposeLayout(modifier = modifier.fillMaxWidth()) { constraints ->
            val availableWidthDp = constraints.maxWidth.toDp()
            val defaultCardWidthDp = if (adaptiveInfo.isWideScreen) {
                (availableWidthDp * 0.78f).coerceIn(200.dp, 300.dp)
            } else {
                (availableWidthDp * 0.7f).coerceIn(220.dp, 320.dp)
            }
            val maxCardWidthDp = if (adaptiveInfo.isWideScreen) {
                (availableWidthDp - 24.dp).coerceIn(220.dp, 360.dp)
            } else {
                (availableWidthDp - 48.dp).coerceIn(240.dp, 420.dp)
            }

            val defaultHeights = cachedHeights?.takeIf { it.first == constraints.maxWidth }?.second ?: run {
                val computed = items.associate { title ->
                    val mediaForTitle = dynamicMediaUrls[title.id]
                    val filteredMedia = mediaForTitle?.filter { (it.message?.source?.showMedia ?: false) && it.mediaLink.isNotBlank() } ?: emptyList()
                    val hasMedia = filteredMedia.isNotEmpty()
                    val initialWidth = if (hasMedia) maxCardWidthDp else defaultCardWidthDp

                    val measuredHeight = subcompose("measure_def_${title.id}") {
                        BlitzCard(
                            title = title,
                            isExpanded = false,
                            onToggleExpanded = {},
                            onTogglePin = {},
                            sources = null,
                            sanitizeCopiedText = sanitizeCopiedText,
                            dynamicMediaUrls = mediaForTitle,
                            clickedImageIndex = null,
                            currentImage = 0,
                            onImageChanged = {},
                            onImageClicked = {},
                            customWidth = initialWidth
                        )
                    }.firstOrNull()?.measure(Constraints(maxWidth = constraints.maxWidth))?.height ?: 0

                    title.id to measuredHeight
                }
                cachedHeights = constraints.maxWidth to computed
                computed
            }

            val maxItemHeightPx = defaultHeights.values.maxOrNull() ?: 0

            val cardWidths = items.associate { title ->
                val mediaForTitle = dynamicMediaUrls[title.id]
                val filteredMedia = mediaForTitle?.filter {
                    (it.message?.source?.showMedia ?: false) && it.mediaLink.isNotBlank()
                } ?: emptyList()
                val hasMedia = filteredMedia.isNotEmpty()
                title.id to if (hasMedia) maxCardWidthDp else defaultCardWidthDp
            }

            val rowHeightDp = maxItemHeightPx.toDp() + 16.dp

            val rowPlaceable = subcompose("carousel_content") {
                LazyRow(
                    state = carouselState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rowHeightDp)
                        .clip(Shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .nestedScroll(isolateHorizontalGestures),
                    verticalAlignment = Alignment.Top,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = if (items.size == 1) {
                        if (adaptiveInfo.leftHandedMode) Arrangement.Start else Arrangement.End
                    } else {
                        Arrangement.spacedBy(8.dp, Alignment.Start)
                    }
                ) {
                    items(
                        items = items,
                        key = { it.id }
                    ) { title ->
                        val statesItem = statesById[title.id]
                        val isExpanded = (expandedTitleId == title.id) || (statesItem?.expanded ?: false)
                        val sources = statesItem?.sources
                        val mediaForTitle = dynamicMediaUrls[title.id]

                        val currentImg = cardImagePages[title.id] ?: statesItem?.currentImage ?: 0
                        val clickedImageIndex = if (fullscreenTitleId == title.id) fullscreenPage else null

                        BlitzCard(
                            title = title,
                            isExpanded = isExpanded,
                            onToggleExpanded = { bounds ->
                                onToggleExpanded(title, bounds)
                                markTitleAsRead(title.id, true)
                            },
                            onTogglePin = { isPinned -> onTogglePin(title.id, isPinned) },
                            sources = sources,
                            sanitizeCopiedText = sanitizeCopiedText,
                            dynamicMediaUrls = mediaForTitle,
                            onLoadMediaUrls = { onLoadMediaUrls(title.id) },
                            clickedImageIndex = clickedImageIndex,
                            currentImage = currentImg,
                            onImageChanged = { page -> onImageChanged(title.id, page) },
                            onImageClicked = { page -> onImageClicked(title.id, page) },
                            onMediaItemBoundsChanged = { page, bounds ->
                                onMediaItemBoundsChanged(title.id, page, bounds)
                            },
                            onMediaContainerBoundsChanged = { bounds ->
                                onMediaContainerBoundsChanged(title.id, bounds)
                            },
                            customWidth = cardWidths[title.id]
                        )
                    }
                }
            }.first().measure(constraints)

            layout(rowPlaceable.width, rowPlaceable.height) {
                rowPlaceable.placeRelative(0, 0)
            }
        }
    }
}

@Composable
fun BlitzCardSourceExpansionOverlay(
    title: Title,
    sources: List<SourceMessages>?,
    collapsedBounds: Rect,
    onDismissRequest: () -> Unit,
    onTogglePin: (Boolean) -> Unit = {},
    onShare: () -> Unit = {},
    onLongClick: () -> Unit = {},
    dynamicMediaUrls: List<MediaWithSource>? = null,
    currentImage: Int = 0,
    clickedImageIndex: Int? = null,
    onImageChanged: (Int) -> Unit,
    onImageClicked: (Int) -> Unit,
    onMediaItemBoundsChanged: (Int, Rect) -> Unit = { _, _ -> },
    onMediaContainerBoundsChanged: (Rect) -> Unit = {},
    onBanTheme: (String) -> Unit = {},
    @SuppressLint("ModifierParameter") modifier: Modifier = Modifier
) {
    val filteredMediaUrls = remember(dynamicMediaUrls) {
        dynamicMediaUrls?.filter { (it.message?.source?.showMedia ?: false) && it.mediaLink.isNotBlank() } ?: emptyList()
    }

    DetachableOverlayCard(
        collapsedBounds = collapsedBounds,
        onDismissRequest = onDismissRequest,
        actionsMaxHeight = 160.dp,
        modifier = modifier,
        mainContent = {
            BlitzCardInnerContent(
                title = title,
                validMedia = filteredMediaUrls,
                clickedImageIndex = clickedImageIndex,
                currentImage = currentImage,
                isOverlayMode = true,
                isExpanded = false,
                onTogglePin = onTogglePin,
                onShare = onShare,
                onLongClick = onLongClick,
                onCardClick = {},
                onImageChanged = onImageChanged,
                onImageClicked = onImageClicked,
                onMediaItemBoundsChanged = onMediaItemBoundsChanged,
                onMediaContainerBoundsChanged = onMediaContainerBoundsChanged
            )
        },
        actionsContent = {
            BlitzCardActionsContent(
                sources = sources,
                titleSources = title.sources,
                keywords = title.keywords,
                onBanTheme = onBanTheme
            )
        }
    )
}

@Composable
fun BlitzCardActionsContent(
    sources: List<SourceMessages>?,
    titleSources: String,
    keywords: List<String>,
    onBanTheme: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val handler = LocalUriHandler.current
    val haptics = LocalHapticFeedback.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(10.dp)
    ) {
        val sourcesList = sources ?: emptyList()
        val allValidMessages = remember(sourcesList) {
            sourcesList.flatMap { it.messages }
        }

        if (allValidMessages.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                sourcesList.forEach { pack ->
                    val sourceObj = pack.source
                    val sourceName = if (sourceObj != null) sourceObj.currentName ?: sourceObj.originalName else "null"

                    pack.messages.filter { it.time > 1000L && it.link.isNotBlank() && it.originalText.trim().length > 3 }.forEach { item ->
                        val timeStr = getFormattedTimeUnix(item.time)
                        val buttonText = if (timeStr.isNotBlank()) "$sourceName $timeStr" else sourceName

                        CustomTextButton(
                            inputs = TextButtonInputs(
                                text = buttonText,
                                action = { safeOpenExternalUrl(handler, item.link) }
                            ),
                            defaultBackgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                            shape = Shapes.large,
                            maxLines = 3
                        )
                    }
                }
            }
        } else if (titleSources.isNotEmpty()) {
            Text(
                text = titleSources,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(vertical = 4.dp),
                fontWeight = FontWeight.Bold
            )
        }

        if (keywords.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            ) {
                keywords.forEach { keyword ->
                    CustomTextButton(
                        inputs = TextButtonInputs(
                            text = keyword,
                            action = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onBanTheme(keyword)
                            },
                            toast = stringResource(R.string.titles_card_banned)
                        ),
                        defaultBackgroundColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = Shapes.large,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
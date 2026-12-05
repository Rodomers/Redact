package com.rds.mews.ui.custom_elements.bottom_sheet

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rds.mews.ui.adaptive.LocalAdaptiveLayoutInfo
import com.rds.mews.ui.custom_elements.customHeader
import com.rds.mews.ui.custom_elements.image_viewer.RootViewOverlay
import com.rds.mews.ui.theme.Shapes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BaseFloatingBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState,
    scope: CoroutineScope,
    maxHeight: Dp = 500.dp,
    stickyHeaderText: String? = null,
    dismissRequested: Boolean = false,
    footer: (@Composable (closeSheet: () -> Unit) -> Unit)? = null,
    content: (closeSheet: () -> Unit) -> List<@Composable () -> Unit>
) {
    val adaptiveInfo = LocalAdaptiveLayoutInfo.current

    if (adaptiveInfo.isWideScreen) {
        SideFloatingSheet(
            onDismissRequest = onDismissRequest,
            maxHeight = maxHeight,
            stickyHeaderText = stickyHeaderText,
            leftHandedMode = adaptiveInfo.leftHandedMode,
            dismissRequested = dismissRequested,
            footer = footer,
            content = content
        )
        return
    }

    val closeSheet: () -> Unit = {
        scope.launch { sheetState.hide() }
            .invokeOnCompletion { if (!sheetState.isVisible) onDismissRequest() }
    }

    LaunchedEffect(dismissRequested) {
        if (dismissRequested) {
            closeSheet()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = Color.Transparent,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(vertical = 24.dp, horizontal = 8.dp)
                .animateContentSize(),
            contentAlignment = Alignment.BottomCenter
        ) {
            SheetSurfaceContent(
                maxHeight = maxHeight,
                stickyHeaderText = stickyHeaderText,
                showTopDragHandle = true,
                sideHandleLeftHanded = null,
                closeSheet = closeSheet,
                footer = footer,
                content = content
            )
        }
    }
}

@Composable
private fun SideFloatingSheet(
    onDismissRequest: () -> Unit,
    maxHeight: Dp,
    stickyHeaderText: String?,
    leftHandedMode: Boolean,
    dismissRequested: Boolean,
    footer: (@Composable (closeSheet: () -> Unit) -> Unit)?,
    content: (closeSheet: () -> Unit) -> List<@Composable () -> Unit>
) {
    RootViewOverlay {
        val sheetScope = rememberCoroutineScope()
        val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
        val offsetFraction = remember { Animatable(1f) }
        var measuredWidthPx by remember { mutableFloatStateOf(0f) }
        var isDismissing by remember { mutableStateOf(false) }
        var dismissCompleted by remember { mutableStateOf(false) }

        DisposableEffect(Unit) {
            onDispose {
                if (isDismissing && !dismissCompleted) {
                    dismissCompleted = true
                    currentOnDismissRequest()
                }
            }
        }

        val enterSpring = remember {
            spring<Float>(
                dampingRatio = 0.78f,
                stiffness = 420f
            )
        }

        val dismissAnimated: () -> Unit = {
            if (!isDismissing) {
                isDismissing = true
                sheetScope.launch {
                    val remaining = (1f - offsetFraction.value).coerceIn(0f, 1f)
                    val durationMs = (200f * remaining).toInt().coerceIn(80, 200)
                    offsetFraction.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing)
                    )
                    if (!dismissCompleted) {
                        dismissCompleted = true
                        currentOnDismissRequest()
                    }
                }
            }
        }

        LaunchedEffect(Unit) {
            offsetFraction.animateTo(
                targetValue = 0f,
                animationSpec = enterSpring
            )
        }

        LaunchedEffect(dismissRequested) {
            if (dismissRequested) {
                dismissAnimated()
            }
        }

        BackHandler(enabled = true) {
            dismissAnimated()
        }

        val edgeSign = if (leftHandedMode) -1f else 1f
        val visibleFraction = (1f - offsetFraction.value).coerceIn(0f, 1f)
        val scrimAlpha = (visibleFraction * 0.45f).coerceIn(0f, 0.45f)

        val adaptiveInfo = LocalAdaptiveLayoutInfo.current
        val density = LocalDensity.current
        var rootOffsetX by remember { mutableFloatStateOf(0f) }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = scrimAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = dismissAnimated
                )
                .onGloballyPositioned { rootOffsetX = it.positionInWindow().x }
                .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.navigationBars).union(WindowInsets.ime))
                .padding(16.dp),
            contentAlignment = if (leftHandedMode) Alignment.BottomStart else Alignment.BottomEnd
        ) {
            val hingeBounds = adaptiveInfo.verticalHingeBounds
            val targetSheetMaxWidth = if (hingeBounds != null) {
                val activeHalfWidth = if (leftHandedMode) {
                    with(density) { (hingeBounds.left - rootOffsetX).toDp() } - 8.dp
                } else {
                    maxWidth - with(density) { (hingeBounds.right - rootOffsetX).toDp() } - 8.dp
                }
                if (activeHalfWidth > 0.dp) minOf(460.dp, activeHalfWidth) else 460.dp
            } else {
                460.dp
            }
            val animatedSheetMaxWidth by animateDpAsState(
                targetValue = targetSheetMaxWidth,
                animationSpec = spring(
                    dampingRatio = 0.88f,
                    stiffness = 340f
                ),
                label = "SideSheetMaxWidth"
            )

            Box(
                modifier = Modifier
                    .widthIn(max = animatedSheetMaxWidth)
                    .fillMaxWidth()
                    .onSizeChanged { measuredWidthPx = it.width.toFloat() }
                    .graphicsLayer {
                        val travelPx = size.width + 64.dp.toPx()
                        translationX = offsetFraction.value * travelPx * edgeSign
                    }
                    .pointerInput(leftHandedMode) {
                        val velocityTracker = VelocityTracker()
                        detectHorizontalDragGestures(
                            onDragStart = {
                                velocityTracker.resetTracking()
                            },
                            onDragEnd = {
                                if (isDismissing) return@detectHorizontalDragGestures
                                val outwardVelocity = velocityTracker.calculateVelocity().x * edgeSign
                                if (offsetFraction.value > 0.28f || outwardVelocity > 900f) {
                                    dismissAnimated()
                                } else {
                                    sheetScope.launch {
                                        offsetFraction.animateTo(
                                            targetValue = 0f,
                                            animationSpec = enterSpring
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                if (!isDismissing) {
                                    sheetScope.launch {
                                        offsetFraction.animateTo(
                                            targetValue = 0f,
                                            animationSpec = enterSpring
                                        )
                                    }
                                }
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                if (isDismissing) return@detectHorizontalDragGestures
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                val width = measuredWidthPx.coerceAtLeast(1f)
                                val deltaFraction = (dragAmount * edgeSign) / width
                                val nextFraction = (offsetFraction.value + deltaFraction).coerceIn(0f, 1f)
                                sheetScope.launch {
                                    offsetFraction.snapTo(nextFraction)
                                }
                            }
                        )
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .animateContentSize()
            ) {
                SheetSurfaceContent(
                    maxHeight = maxHeight,
                    stickyHeaderText = stickyHeaderText,
                    showTopDragHandle = false,
                    sideHandleLeftHanded = leftHandedMode,
                    closeSheet = dismissAnimated,
                    footer = footer,
                    content = content
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetSurfaceContent(
    maxHeight: Dp,
    stickyHeaderText: String?,
    showTopDragHandle: Boolean,
    sideHandleLeftHanded: Boolean?,
    closeSheet: () -> Unit,
    footer: (@Composable (closeSheet: () -> Unit) -> Unit)?,
    content: (closeSheet: () -> Unit) -> List<@Composable () -> Unit>
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight),
        shape = Shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.97f)
    ) {
        val innerBody: @Composable (Modifier) -> Unit = { bodyModifier ->
            Column(
                modifier = bodyModifier,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (showTopDragHandle) {
                    BottomSheetDefaults.DragHandle()
                } else {
                    Spacer(modifier = Modifier.height(12.dp))
                }

                val contentList = content(closeSheet)

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (stickyHeaderText != null) {
                        customHeader(
                            text = stickyHeaderText,
                            fontSize = 20.sp,
                            expandable = false,
                            modifier = Modifier.padding(horizontal = 10.dp),
                            showBackground = false
                        )
                    }

                    items(contentList) { itemContent ->
                        Box(modifier = Modifier.padding(horizontal = 10.dp)) {
                            itemContent()
                        }
                    }
                    item { Spacer(modifier = Modifier.height(16.dp)) }
                }

                if (footer != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                    ) {
                        footer(closeSheet)
                    }
                }
            }
        }

        if (sideHandleLeftHanded == null) {
            innerBody(Modifier.fillMaxWidth())
        } else {
            val handleBar: @Composable () -> Unit = {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .width(4.dp)
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!sideHandleLeftHanded) {
                    handleBar()
                    innerBody(Modifier.weight(1f))
                } else {
                    innerBody(Modifier.weight(1f))
                    handleBar()
                }
            }
        }
    }
}

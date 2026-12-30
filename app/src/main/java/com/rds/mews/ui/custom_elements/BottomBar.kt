package com.rds.mews.ui.custom_elements

import android.annotation.SuppressLint
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rds.mews.R
import com.rds.mews.localcore.IconButtonInputs
import com.rds.mews.localcore.SelectionState
import com.rds.mews.localcore.TextButtonInputs
import com.rds.mews.ui.adaptive.LocalAdaptiveLayoutInfo
import com.rds.mews.ui.theme.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.rds.mews.localcore.TooltipOptions
import com.rds.mews.repositories.MewsRepository
import com.rds.mews.ui.theme.Shapes
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

sealed class TabScreen(@StringRes val titleResId: Int, val icon: ImageVector) {
    data object Sources: TabScreen(titleResId = R.string.tabscreen_sources, Icons.Default.Favorite)
    data object Titles: TabScreen(titleResId = R.string.tabscreen_titles, Icons.Rounded.Menu)
    data object Settings: TabScreen(titleResId = R.string.tabscreen_settings, Icons.Default.Settings)
}

private data class TooltipMessage(
    @StringRes @PluralsRes val textRes: Int,
    val durationMs: Long = 3000L,
    val pluralCount: Int? = null,
    val formatArgs: List<Any> = emptyList()
)

private fun resolveTooltipMessage(option: TooltipOptions): TooltipMessage? = when (option) {
    TooltipOptions.IsOnline -> TooltipMessage(R.string.tooltip_network_restored, option.duration)
    TooltipOptions.IsOffline -> TooltipMessage(R.string.tooltip_no_network, option.duration)
    TooltipOptions.SummaryTooltip -> TooltipMessage(R.string.summary_tooltip, option.duration)
    TooltipOptions.BlitzTooltip -> TooltipMessage(R.string.tabscreen_tooltip_blitz, option.duration)
    TooltipOptions.DefaultKeyTooltip -> TooltipMessage(R.string.default_api_key_tooltip, option.duration)
    is TooltipOptions.MessageQuantity -> TooltipMessage(
        textRes = R.plurals.message_quantity_tooltip,
        durationMs = option.duration,
        pluralCount = option.count,
        formatArgs = listOf(option.count)
    )
    TooltipOptions.ServerUnavailable -> TooltipMessage(R.string.tooltip_server_unavailable, option.duration)
    is TooltipOptions.ServerFeedLag -> TooltipMessage(
        textRes = R.string.tooltip_server_feed_lag,
        durationMs = option.duration,
        formatArgs = listOf(option.sourceName)
    )
    is TooltipOptions.ModelHighDemand -> if (option.keyNumber != null) {
        TooltipMessage(
            textRes = R.string.tooltip_model_high_demand_key,
            durationMs = option.duration,
            formatArgs = listOf(option.keyNumber, option.modelName)
        )
    } else {
        TooltipMessage(
            textRes = R.string.tooltip_model_high_demand,
            durationMs = option.duration,
            formatArgs = listOf(option.modelName)
        )
    }
    is TooltipOptions.ModelQuotaExceeded -> if (option.keyNumber != null) {
        TooltipMessage(
            textRes = R.string.tooltip_model_quota_exceeded_key,
            durationMs = option.duration,
            formatArgs = listOf(option.keyNumber, option.modelName)
        )
    } else {
        TooltipMessage(
            textRes = R.string.tooltip_model_quota_exceeded,
            durationMs = option.duration,
            formatArgs = listOf(option.modelName)
        )
    }
    TooltipOptions.Default -> null
}

@Composable
private fun formatTooltipMessage(message: TooltipMessage): String = when {
    message.pluralCount != null -> pluralStringResource(
        id = message.textRes,
        count = message.pluralCount,
        *message.formatArgs.toTypedArray()
    )
    message.formatArgs.isNotEmpty() -> stringResource(
        id = message.textRes,
        *message.formatArgs.toTypedArray()
    )
    else -> stringResource(id = message.textRes)
}

@SuppressLint("UseOfNonLambdaOffsetOverload")
@Composable
fun MyBottomBar(
    selectedTab: TabScreen,
    onTabSelected: (TabScreen) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    containerShape: CornerBasedShape = Shapes.large,
    indicatorShape: CornerBasedShape = Shapes.large,
    backgroundColor: Color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.97f),
    indicatorColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    isBlitzActive: Boolean = false,
    tooltipEvents: Flow<TooltipOptions>,
    selectionState: SelectionState? = null
) {
    var currentTooltipMessage by remember { mutableStateOf<TooltipMessage?>(null) }

    val tabs = remember { listOf(TabScreen.Sources, TabScreen.Titles, TabScreen.Settings) }
    val currentOnTabSelected by rememberUpdatedState(onTabSelected)

    val selectedIndex = tabs.indexOf(selectedTab)
    val density = LocalDensity.current

    var pressedIndex by remember { mutableIntStateOf(-1) }
    var totalWidthPx by remember { mutableFloatStateOf(1f) }

    val buttonCenters = remember { mutableStateMapOf<Int, Offset>() }

    val containerHeight by animateDpAsState(
        targetValue = if (compact) 50.dp else 70.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "ContainerHeight"
    )

    val itemWidths = remember { mutableStateListOf<Dp>().apply { addAll(List(tabs.size) { 0.dp }) } }

    fun getIndexForOffset(x: Float): Int {
        val rawIndex = (x / totalWidthPx * tabs.size).toInt()
        return rawIndex.coerceIn(0, tabs.lastIndex)
    }

    val targetIndicatorWidth = if (itemWidths.isNotEmpty() && selectedIndex in itemWidths.indices) {
        itemWidths[selectedIndex]
    } else {
        0.dp
    }

    val targetIndicatorOffset = if (itemWidths.isNotEmpty() && selectedIndex in itemWidths.indices) {
        itemWidths.take(selectedIndex).fold(0.dp) { acc, dp -> acc + dp }
    } else {
        0.dp
    }

    val springSpec = spring<Dp>(
        stiffness = Spring.StiffnessMediumLow,
        dampingRatio = Spring.DampingRatioLowBouncy
    )

    val indicatorWidth by animateDpAsState(targetIndicatorWidth, animationSpec = springSpec, label = "IndW")
    val indicatorOffset by animateDpAsState(targetIndicatorOffset, animationSpec = springSpec, label = "IndOff")

    val tabStretch = remember { Animatable(0f) }
    val tooltipReveal = remember { Animatable(0f) }

    suspend fun showTooltip() = coroutineScope {
        tabStretch.animateTo(1f, tween(150, easing = FastOutSlowInEasing))
        launch {
            tabStretch.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow))
        }
        launch {
            tooltipReveal.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow))
        }
    }

    suspend fun hideTooltip() = coroutineScope {
        launch {
            tabStretch.animateTo(1f, tween(150, easing = FastOutSlowInEasing))
            tabStretch.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium))
        }
        launch {
            tooltipReveal.animateTo(0f, tween(150, easing = FastOutSlowInEasing))
        }
    }

    var displayedSelectionState by remember { mutableStateOf<SelectionState?>(null) }
    val isSelectionActive = selectionState != null

    LaunchedEffect(selectionState) {
        if (selectionState != null) {
            displayedSelectionState = selectionState
        }
    }

    LaunchedEffect(isSelectionActive) {
        if (isSelectionActive) {
            showTooltip()
        } else if (displayedSelectionState != null) {
            hideTooltip()
            delay(200.milliseconds)
            displayedSelectionState = null
        }
    }

    LaunchedEffect(tooltipEvents) {
        tooltipEvents.collectLatest { option ->
            val message = resolveTooltipMessage(option) ?: run {
                MewsRepository.consumeTooltip(option)
                return@collectLatest
            }

            currentTooltipMessage = message
            showTooltip()

            delay(message.durationMs.milliseconds)

            hideTooltip()
            delay(200.milliseconds)
            currentTooltipMessage = null
            MewsRepository.consumeTooltip(option)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = 16.dp, start = 16.dp, end = 16.dp)
            .height(containerHeight),
        contentAlignment = Alignment.Center
    ) {
        val a = if (compact) -12 else -32
        val tooltipOffset = a.dp - (40.dp * tooltipReveal.value)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .offset(y = tooltipOffset),
            contentAlignment = Alignment.BottomCenter
        ) {
            val currentMessage = currentTooltipMessage
            val currentSelectionState = displayedSelectionState ?: selectionState
            val adaptiveInfo = LocalAdaptiveLayoutInfo.current

            if (currentSelectionState != null) {
                MassActionsTooltip(
                    selectionState = currentSelectionState,
                    revealProgress = tooltipReveal.value,
                    backgroundColor = backgroundColor,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    shape = containerShape,
                    leftHandedMode = adaptiveInfo.leftHandedMode,
                    density = density
                )
            } else if (currentMessage != null) {
                TextTooltip(
                    text = formatTooltipMessage(currentMessage),
                    revealProgress = tooltipReveal.value,
                    backgroundColor = backgroundColor,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                    shape = containerShape
                )
            }
        }

        val baseHeight = containerHeight * 0.72f
        val animatedHeight = baseHeight + (tabStretch.value * 45).dp
        val scaleXValue = 1f + (tabStretch.value * 0.04f)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(bottom = containerHeight * 0.14f)
                .height(animatedHeight)
                .graphicsLayer {
                    scaleX = scaleXValue
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .clip(containerShape)
                .background(backgroundColor)
        )

        Box(
            modifier = Modifier
                .fillMaxHeight(0.82f)
                .width(indicatorWidth)
                .align(Alignment.CenterStart)
                .offset(x = indicatorOffset)
                .padding(vertical = 1.dp)
                .clip(indicatorShape)
                .background(indicatorColor)
        )

        Row(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { totalWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downIndex = getIndexForOffset(down.position.x)
                        val targetTab = tabs.getOrNull(downIndex)

                        if (targetTab != null) {
                            pressedIndex = downIndex
                            currentOnTabSelected(targetTab)
                            var lastSentIndex = downIndex

                            var pointer = down
                            while (pointer.pressed) {
                                val event = awaitPointerEvent()
                                pointer = event.changes.firstOrNull() ?: break
                                val newIndex = getIndexForOffset(pointer.position.x)

                                if (pressedIndex != newIndex) {
                                    pressedIndex = newIndex
                                }

                                if (newIndex != lastSentIndex) {
                                    currentOnTabSelected(tabs[newIndex])
                                    lastSentIndex = newIndex
                                }
                            }
                            pressedIndex = -1
                        }
                    }
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, tab ->
                val isBlitzTab = tab == TabScreen.Titles && isBlitzActive
                val displayLabel = if (isBlitzTab) stringResource(R.string.tabscreen_blitz) else stringResource(id = tab.titleResId)
                val displayIcon = if (isBlitzTab) Icons.Rounded.Alarm else tab.icon

                BottomBarButton(
                    icon = displayIcon,
                    label = displayLabel,
                    isSelected = index == selectedIndex,
                    isPressed = index == pressedIndex,
                    compact = compact,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .onGloballyPositioned { coordinates ->
                            val bounds = coordinates.boundsInRoot()
                            buttonCenters[index] = bounds.center
                        }
                        .onSizeChanged { size ->
                            val widthDp = with(density) { size.width.toDp() }
                            if (index < itemWidths.size) itemWidths[index] = widthDp
                        }
                )
            }
        }
    }
}

@Composable
fun BottomBarButton(
    icon: ImageVector,
    label: String,
    isSelected: Boolean,
    isPressed: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val contentColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.onSurface
        else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(300),
        label = "ContentColor"
    )

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.9f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "ButtonPressScale"
    )

    val iconSelectionScale by animateFloatAsState(
        targetValue = if (isSelected && !compact) 1.15f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "IconSelectionScale"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .padding(horizontal = 2.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
    ) {
        if (compact) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = contentColor,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier
                        .size(24.dp)
                        .scale(iconSelectionScale)
                )

                AnimatedVisibility(
                    visible = isSelected,
                    enter = fadeIn(tween(150)) + expandVertically(expandFrom = Alignment.Top),
                    exit = fadeOut(tween(100)) + shrinkVertically(shrinkTowards = Alignment.Top)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
    }
}





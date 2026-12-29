package com.rds.mews.ui.custom_elements.titles_card

import android.annotation.SuppressLint
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rds.mews.core.text.SnippetExtractor
import com.rds.mews.localcore.Title
import com.rds.mews.localcore.TitleSorting
import com.rds.mews.ui.theme.Shapes
import kotlin.math.roundToInt

@Composable
fun TitlesCard(
    title: Title,
    titleSorting: TitleSorting = TitleSorting.NEWEST,
    onToggleExpanded: () -> Unit,
    noTime: Boolean = false,
    showSnippet: Boolean = false,
    backgroundColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    expandable: Boolean = true,
    isHiddenForOverlay: Boolean = false,
    isSelectedInPane: Boolean = false,
    onBoundsChanged: (Rect) -> Unit = {},
    isSelected: Boolean = false,
    isSelectionMode: Boolean = false,
    onSelectionToggle: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    @SuppressLint("ModifierParameter") modifier: Modifier = Modifier
) {
    val isRead = title.isRead

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.9f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "cardPressScale"
    )

    val selectedScale by animateFloatAsState(
        targetValue = if (isSelectedInPane) 0.965f else 1f,
        animationSpec = spring(
            dampingRatio = 0.85f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "selectedCardScale"
    )
    val animatedCardColor by animateColorAsState(
        targetValue = if (isSelectedInPane) MaterialTheme.colorScheme.surfaceContainerLow else backgroundColor,
        animationSpec = tween(durationMillis = 220),
        label = "selectedCardColor"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .wrapContentHeight()
            .padding(vertical = 4.dp)
            .onGloballyPositioned { coordinates ->
                onBoundsChanged(coordinates.boundsInWindow())
            }
            .graphicsLayer {
                scaleX = selectedScale * pressScale
                scaleY = selectedScale * pressScale
            }
            .alpha(if (isHiddenForOverlay) 0f else 1f)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    if (isSelectionMode) {
                        onSelectionToggle()
                    } else if (expandable) {
                        onToggleExpanded()
                    }
                },
                onLongClick = {
                    onLongClick?.invoke()
                }
            ),
        shape = Shapes.large,
        color = animatedCardColor,
        border = if (isSelectedInPane) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.35f))
        } else null,
        shadowElevation = 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            TitlesHeaderContent(
                title = title,
                titleSorting = titleSorting,
                noTime = noTime,
                isRead = isRead,
                isSelected = isSelected,
                onClicked = {},
                clickableEnabled = false,
                expansionFraction = 0f
            )

            if (showSnippet && expandable) {
                SnippetText(
                    text = title.summary,
                    modifier = Modifier.padding(bottom = 12.dp),
                    alpha = if (isRead) 0.6f else 1f
                )
            }
        }
    }
}

@Composable
internal fun SnippetText(
    text: String,
    modifier: Modifier = Modifier,
    alpha: Float = 1f
) {
    val context = LocalContext.current
    val cleanText = remember(text) {
        SnippetExtractor.extractSnippet(context, text)
            .replace(Regex("\\[(.*?)]\\(.*?\\)"), "$1")
            .replace(Regex("[*_~#>`]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    Text(
        text = cleanText,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .alpha(alpha),
        style = MaterialTheme.typography.bodySmall,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun StorylineBreadcrumb(depth: Int, hasChild: Boolean, isOldest: Boolean, modifier: Modifier = Modifier) {
    val totalDots = depth + (if (hasChild) 2 else 1)
    Column(
        modifier = modifier.padding(top = 4.dp, end = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        repeat(totalDots) { index ->
            val displayDepth = if (isOldest) (totalDots - 1 - depth) else depth
            val isActive = index == displayDepth
            val size = if (isActive) 8.dp else 5.dp
            val color = if (isActive) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

@Composable
internal fun TitlesHeaderContent(
    modifier: Modifier = Modifier,
    title: Title,
    titleSorting: TitleSorting,
    noTime: Boolean,
    isRead: Boolean,
    isSelected: Boolean = false,
    onClicked: () -> Unit,
    clickableEnabled: Boolean = true,
    expansionFraction: Float = 0f,
    originalNoTime: Boolean = false,
    expansionFractionProvider: (() -> Float)? = null,
    isOverlayHeader: Boolean = false
) {
    val baseTitleWeight = if (isRead) 400 else 800
    val expandedTitleWeight = 800
    val currentBaseTitleWeight by animateIntAsState(targetValue = baseTitleWeight, label = "titleWeight")
    val finalTitleWeight = if (isOverlayHeader) {
        expandedTitleWeight
    } else {
        currentBaseTitleWeight + ((expandedTitleWeight - currentBaseTitleWeight) * expansionFraction).roundToInt()
    }

    val baseAlpha = if (isRead) 0.6f else 1.0f
    val currentBaseAlpha by animateFloatAsState(targetValue = baseAlpha, label = "contentAlpha")
    val finalAlpha = currentBaseAlpha + ((1.0f - currentBaseAlpha) * expansionFraction)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (clickableEnabled) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onClicked() } else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        if (title.storyDepth > 0 || title.childId != null) {
            StorylineBreadcrumb(
                depth = title.storyDepth,
                hasChild = title.childId != null,
                isOldest = titleSorting == TitleSorting.OLDEST
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            if (!noTime) {
                val badgeModifier = if (expansionFractionProvider != null && originalNoTime) {
                    Modifier
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            val p = expansionFractionProvider().coerceIn(0f, 1f)
                            val bottomPad = (6.dp.toPx() * p).roundToInt()
                            val targetHeight = (placeable.height * p).roundToInt()
                            layout(placeable.width, targetHeight + bottomPad) {
                                placeable.place(0, targetHeight - placeable.height)
                            }
                        }
                        .graphicsLayer {
                            alpha = (expansionFractionProvider().coerceIn(0f, 1f) * 2f).coerceIn(0f, 1f)
                        }
                } else if (originalNoTime) {
                    val heightFactor = expansionFraction
                    val timeAlpha = (expansionFraction * 2f).coerceIn(0f, 1f)
                    Modifier
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            val targetHeight = (placeable.height * heightFactor).roundToInt()
                            layout(placeable.width, targetHeight) {
                                placeable.place(0, targetHeight - placeable.height)
                            }
                        }
                        .alpha(timeAlpha)
                        .padding(bottom = (6 * heightFactor).dp)
                } else {
                    Modifier.padding(bottom = 6.dp)
                }

                Box(modifier = badgeModifier) {
                    StatusTimeBadge(
                        eventTime = title.eventTime,
                        isRead = isRead,
                        isPinned = title.isPinned,
                        isSelected = isSelected
                    )
                }
            }
            val textModifier = if (expansionFractionProvider != null) {
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val p = expansionFractionProvider().coerceIn(0f, 1f)
                        alpha = currentBaseAlpha + ((1.0f - currentBaseAlpha) * p)
                    }
            } else {
                Modifier.fillMaxWidth()
            }
            Text(
                text = title.title,
                textAlign = TextAlign.Left,
                color = if (expansionFractionProvider != null) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = finalAlpha)
                },
                modifier = textModifier,
                fontWeight = FontWeight(finalTitleWeight)
            )
        }
    }
}

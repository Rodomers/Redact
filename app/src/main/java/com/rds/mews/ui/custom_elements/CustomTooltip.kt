package com.rds.mews.ui.custom_elements

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rds.mews.R
import com.rds.mews.localcore.IconButtonInputs
import com.rds.mews.localcore.SelectionState
import com.rds.mews.localcore.TextButtonInputs
import com.rds.mews.ui.theme.Shapes
import kotlin.math.abs

@Composable
fun BaseTooltip(
    revealProgress: Float,
    modifier: Modifier = Modifier,
    backgroundColor: Color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.97f),
    shape: Shape = Shapes.large,
    verticalPadding: Dp = 6.dp,
    horizontalPadding: Dp = 16.dp,
    content: @Composable () -> Unit
) {
    if (revealProgress > 0f) {
        Surface(
            shape = shape,
            color = backgroundColor,
            shadowElevation = 0.dp,
            modifier = modifier
                .graphicsLayer {
                    alpha = (revealProgress * 1.5f).coerceIn(0f, 1f)
                    scaleX = 0.85f + (0.15f * revealProgress)
                    scaleY = 0.85f + (0.15f * revealProgress)
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
        ) {
            Box(
                modifier = Modifier
                    .wrapContentHeight()
                    .padding(horizontal = horizontalPadding, vertical = verticalPadding),
                contentAlignment = Alignment.Center
            ) {
                content()
            }
        }
    }
}

@Composable
fun TextTooltip(
    text: String,
    revealProgress: Float,
    modifier: Modifier = Modifier,
    backgroundColor: Color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.97f),
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    shape: Shape = Shapes.large
) {
    BaseTooltip(
        revealProgress = revealProgress,
        modifier = modifier,
        backgroundColor = backgroundColor,
        shape = shape
    ) {
        Text(
            text = text,
            modifier = Modifier.wrapContentHeight(),
            style = MaterialTheme.typography.bodyMedium,
            color = textColor,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun OdometerDigitReel(
    targetPos: Int,
    maxPos: Int,
    modifier: Modifier = Modifier
) {
    val animatedPosFloat by animateFloatAsState(
        targetValue = targetPos.toFloat(),
        animationSpec = spring(
            stiffness = Spring.StiffnessLow,
            dampingRatio = Spring.DampingRatioMediumBouncy
        ),
        label = "OdometerReelAnim"
    )

    val stepDp = 22.dp
    val density = LocalDensity.current

    Box(
        modifier = modifier
            .width(18.dp)
            .clipToBounds(),
        contentAlignment = Alignment.Center
    ) {
        val currentCenter = animatedPosFloat
        val lowerBound = (currentCenter - 1.25f).toInt().coerceAtLeast(0)
        val upperBound = (currentCenter + 1.25f).toInt().coerceAtMost(maxPos)

        for (k in lowerBound..upperBound) {
            val dist = k - currentCenter
            val yOffset = with(density) { (-dist * stepDp.toPx()).toDp() }
            val absDist = abs(dist)

            val scale = (1f - 0.35f * absDist).coerceIn(0.6f, 1f)
            val alpha = (1f - 0.55f * absDist).coerceIn(0f, 1f)

            val digitChar = ((k % 10 + 10) % 10).toString()

            Text(
                text = digitChar,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = FontFamily.Default,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp
                ),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .offset(y = yOffset)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    }
            )
        }
    }
}

@Composable
fun OdometerCounter(
    selectedCount: Int,
    totalCount: Int,
    modifier: Modifier = Modifier
) {
    val numDigits = remember(totalCount) {
        when {
            totalCount < 10 -> 1
            totalCount < 100 -> 2
            totalCount < 1000 -> 3
            totalCount < 10000 -> 4
            else -> 5
        }
    }

    val placeValues = remember(numDigits) {
        IntArray(numDigits) { i ->
            var p = 1
            repeat(numDigits - 1 - i) { p *= 10 }
            p
        }
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        for (i in 0 until numDigits) {
            val p = placeValues[i]
            val targetPos = selectedCount / p
            val maxPos = totalCount / p

            OdometerDigitReel(
                targetPos = targetPos,
                maxPos = maxPos,
                modifier = Modifier.fillMaxHeight()
            )
        }
    }
}

@Composable
fun MassActionsAccentGroup(
    selectionState: SelectionState,
    allSelected: Boolean,
    leftHandedMode: Boolean,
    modifier: Modifier = Modifier
) {
    val containerBg = MaterialTheme.colorScheme.secondaryContainer
    val contentColor = MaterialTheme.colorScheme.onSecondaryContainer

    val accentShape = if (leftHandedMode) {
        RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp, topEnd = 0.dp, bottomEnd = 0.dp)
    } else {
        RoundedCornerShape(topStart = 0.dp, bottomStart = 0.dp, topEnd = 22.dp, bottomEnd = 22.dp)
    }

    val selectAllBgColor = if (allSelected) {
        containerBg
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }

    Row(
        modifier = modifier
            .fillMaxHeight()
            .clip(accentShape)
            .background(containerBg)
            .padding(
                start = if (leftHandedMode) 6.dp else 12.dp,
                end = if (leftHandedMode) 12.dp else 6.dp,
                top = 0.dp,
                bottom = 0.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (leftHandedMode) {
            CustomIconButton(
                inputs = IconButtonInputs(
                    icon = if (allSelected) Icons.Outlined.DoneAll else Icons.Filled.DoneAll,
                    action = selectionState.onToggleSelectAll
                ),
                modifier = Modifier.size(32.dp),
                iconModifier = Modifier.size(18.dp),
                defaultBackgroundColor = selectAllBgColor,
                defaultContentColor = contentColor,
                shape = CircleShape,
                customIconContent = { tintColor ->
                    AnimatedContent(
                        targetState = allSelected,
                        transitionSpec = {
                            (fadeIn(tween(180)) + scaleIn(initialScale = 0.75f, animationSpec = spring(dampingRatio = 0.7f)))
                                .togetherWith(fadeOut(tween(150)) + scaleOut(targetScale = 0.75f, animationSpec = tween(150)))
                        },
                        label = "SelectAllIconAnim"
                    ) { isAll ->
                        Icon(
                            imageVector = if (isAll) Icons.Outlined.DoneAll else Icons.Filled.DoneAll,
                            contentDescription = null,
                            tint = tintColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            )

            OdometerCounter(
                selectedCount = selectionState.selectedCount,
                totalCount = selectionState.totalCount,
                modifier = Modifier.fillMaxHeight()
            )
        } else {
            OdometerCounter(
                selectedCount = selectionState.selectedCount,
                totalCount = selectionState.totalCount,
                modifier = Modifier.fillMaxHeight()
            )

            CustomIconButton(
                inputs = IconButtonInputs(
                    icon = if (allSelected) Icons.Outlined.DoneAll else Icons.Filled.DoneAll,
                    action = selectionState.onToggleSelectAll
                ),
                modifier = Modifier.size(32.dp),
                iconModifier = Modifier.size(18.dp),
                defaultBackgroundColor = selectAllBgColor,
                defaultContentColor = contentColor,
                shape = CircleShape,
                customIconContent = { tintColor ->
                    AnimatedContent(
                        targetState = allSelected,
                        transitionSpec = {
                            (fadeIn(tween(180)) + scaleIn(initialScale = 0.75f, animationSpec = spring(dampingRatio = 0.7f)))
                                .togetherWith(fadeOut(tween(150)) + scaleOut(targetScale = 0.75f, animationSpec = tween(150)))
                        },
                        label = "SelectAllIconAnim"
                    ) { isAll ->
                        Icon(
                            imageVector = if (isAll) Icons.Outlined.DoneAll else Icons.Filled.DoneAll,
                            contentDescription = null,
                            tint = tintColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            )
        }
    }
}

@Composable
fun MassActionsTooltip(
    selectionState: SelectionState,
    revealProgress: Float,
    backgroundColor: Color,
    textColor: Color,
    shape: CornerBasedShape,
    leftHandedMode: Boolean,
    density: Density,
    modifier: Modifier = Modifier
) {
    val isFirstPinned = selectionState.isFirstPinned
    val isFirstRead = selectionState.isFirstRead
    val allSelected = selectionState.selectedCount > 0 && selectionState.selectedCount == selectionState.totalCount

    val pinText = stringResource(if (isFirstPinned) R.string.unpin_btn_desc else R.string.pin_btn_desc)
    val readText = stringResource(if (isFirstRead) R.string.mark_as_unread_btn_desc else R.string.mark_as_read_btn_desc)

    val buttonBgColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.8f)

    Box(modifier = modifier.fillMaxWidth()) {
        BaseTooltip(
            revealProgress = revealProgress,
            backgroundColor = backgroundColor,
            shape = shape,
            verticalPadding = 0.dp,
            horizontalPadding = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val accentGroup = @Composable {
                    MassActionsAccentGroup(
                        selectionState = selectionState,
                        allSelected = allSelected,
                        leftHandedMode = leftHandedMode
                    )
                }

                val actionsRow = @Composable {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CustomTextButton(
                            inputs = TextButtonInputs(
                                text = pinText,
                                action = selectionState.onPinToggle
                            ),
                            shape = CircleShape,
                            defaultBackgroundColor = buttonBgColor,
                            textColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            verticalPadding = 6.dp,
                            horizontalPadding = 12.dp
                        )

                        CustomTextButton(
                            inputs = TextButtonInputs(
                                text = readText,
                                action = selectionState.onReadToggle
                            ),
                            shape = CircleShape,
                            defaultBackgroundColor = buttonBgColor,
                            textColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            verticalPadding = 6.dp,
                            horizontalPadding = 12.dp
                        )
                    }
                }

                if (leftHandedMode) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        actionsRow()
                    }
                    accentGroup()
                } else {
                    accentGroup()
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        actionsRow()
                    }
                }
            }
        }
    }
}

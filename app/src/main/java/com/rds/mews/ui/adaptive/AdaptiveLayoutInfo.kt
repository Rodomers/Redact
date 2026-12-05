package com.rds.mews.ui.adaptive

import androidx.compose.material3.adaptive.collectFoldingFeaturesAsState
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toComposeRect
import androidx.window.core.layout.WindowSizeClass
import androidx.window.layout.FoldingFeature

enum class AdaptiveWidthClass {
    COMPACT,
    MEDIUM,
    EXPANDED
}

@Immutable
data class AdaptiveLayoutInfo(
    val widthClass: AdaptiveWidthClass = AdaptiveWidthClass.COMPACT,
    val leftHandedMode: Boolean = false,
    val isTabletop: Boolean = false,
    val isBookPosture: Boolean = false,
    val verticalHingeBounds: Rect? = null,
    val horizontalHingeBounds: Rect? = null,
    val containerWindowLeftPx: Float = 0f
) {
    val isCompact: Boolean
        get() = widthClass == AdaptiveWidthClass.COMPACT && !isBookPosture

    val isMedium: Boolean
        get() = widthClass == AdaptiveWidthClass.MEDIUM

    val isExpanded: Boolean
        get() = widthClass == AdaptiveWidthClass.EXPANDED

    val isWideScreen: Boolean
        get() = !isCompact
}

val LocalAdaptiveLayoutInfo = compositionLocalOf { AdaptiveLayoutInfo() }

@Composable
fun rememberAdaptiveLayoutInfo(leftHandedMode: Boolean): AdaptiveLayoutInfo {
    val windowAdaptiveInfo = currentWindowAdaptiveInfoV2()
    val windowSizeClass = windowAdaptiveInfo.windowSizeClass
    val foldingFeatures by collectFoldingFeaturesAsState()

    val widthClass = when {
        windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) -> {
            AdaptiveWidthClass.EXPANDED
        }
        windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> {
            AdaptiveWidthClass.MEDIUM
        }
        else -> {
            AdaptiveWidthClass.COMPACT
        }
    }

    val foldFeature = foldingFeatures.firstOrNull()
    val isTabletop = foldFeature != null &&
        foldFeature.state == FoldingFeature.State.HALF_OPENED &&
        foldFeature.orientation == FoldingFeature.Orientation.HORIZONTAL
    val isBookPosture = foldFeature != null &&
        foldFeature.orientation == FoldingFeature.Orientation.VERTICAL &&
        (foldFeature.state == FoldingFeature.State.HALF_OPENED || foldFeature.isSeparating)

    val verticalHingeBounds = foldFeature
        ?.takeIf { it.orientation == FoldingFeature.Orientation.VERTICAL && it.isSeparating }
        ?.bounds
        ?.toComposeRect()

    val horizontalHingeBounds = foldFeature
        ?.takeIf { it.orientation == FoldingFeature.Orientation.HORIZONTAL && it.isSeparating }
        ?.bounds
        ?.toComposeRect()

    return remember(
        widthClass,
        leftHandedMode,
        isTabletop,
        isBookPosture,
        verticalHingeBounds,
        horizontalHingeBounds
    ) {
        AdaptiveLayoutInfo(
            widthClass = widthClass,
            leftHandedMode = leftHandedMode,
            isTabletop = isTabletop,
            isBookPosture = isBookPosture,
            verticalHingeBounds = verticalHingeBounds,
            horizontalHingeBounds = horizontalHingeBounds
        )
    }
}

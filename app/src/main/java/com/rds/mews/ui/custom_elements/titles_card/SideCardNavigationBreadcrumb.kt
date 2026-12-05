package com.rds.mews.ui.custom_elements.titles_card

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rds.mews.localcore.IconButtonInputs
import com.rds.mews.ui.custom_elements.CustomIconButton
import com.rds.mews.ui.theme.Shapes

@Composable
fun SideCardNavigationBreadcrumb(
    hasPrevious: Boolean,
    hasNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    previousIcon: ImageVector = Icons.Default.KeyboardArrowUp,
    nextIcon: ImageVector = Icons.Default.KeyboardArrowDown,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f),
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    width: Dp = 48.dp,
    buttonSize: Dp = 42.dp,
    iconSize: Dp = 26.dp,
    dotSize: Dp = 10.dp
) {
    Surface(
        modifier = modifier.width(width),
        shape = Shapes.large,
        color = containerColor,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CustomIconButton(
                inputs = IconButtonInputs(
                    icon = previousIcon,
                    action = onPrevious
                ),
                enabled = hasPrevious,
                defaultBackgroundColor = Color.Transparent,
                defaultContentColor = contentColor,
                modifier = Modifier.size(buttonSize),
                iconModifier = Modifier.size(iconSize),
                shape = CircleShape
            )

            Box(
                modifier = Modifier
                    .padding(vertical = 4.dp)
                    .size(dotSize)
                    .clip(CircleShape)
                    .background(contentColor)
            )

            CustomIconButton(
                inputs = IconButtonInputs(
                    icon = nextIcon,
                    action = onNext
                ),
                enabled = hasNext,
                defaultBackgroundColor = Color.Transparent,
                defaultContentColor = contentColor,
                modifier = Modifier.size(buttonSize),
                iconModifier = Modifier.size(iconSize),
                shape = CircleShape
            )
        }
    }
}

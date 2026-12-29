package com.rds.mews.ui.custom_elements.titles_card

import android.annotation.SuppressLint
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rds.mews.localcore.getFormattedTimeUnix
import com.rds.mews.ui.theme.Shapes

@Composable
fun StatusTimeBadge(
    eventTime: Long,
    isRead: Boolean,
    isPinned: Boolean,
    isSelected: Boolean = false,
    dateString: String? = null,
    prefixText: String? = null,
    prefixIcon: ImageVector? = null,
    @SuppressLint("ModifierParameter") modifier: Modifier = Modifier
) {
    val targetTimeWeight = if (isRead) 400 else 700
    val targetAlpha = if (isRead) 0.6f else 1.0f
    val targetDotSize = if (isRead) 0.dp else 8.dp
    val targetDotAlpha = if (isRead) 0f else 1f
    val targetSpacerWidth = if (isRead) 0.dp else 6.dp

    val showIcon = isPinned || isSelected
    val targetPinSize = if (showIcon) 14.dp else 0.dp
    val targetPinAlpha = if (showIcon) 1f else 0f
    val targetPinSpacerWidth = if (showIcon) 4.dp else 0.dp

    val timeWeight by animateIntAsState(
        targetValue = targetTimeWeight,
        label = "statusTimeBadgeTimeWeight"
    )
    val contentAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        label = "statusTimeBadgeContentAlpha"
    )
    val dotSize by animateDpAsState(
        targetValue = targetDotSize,
        label = "statusTimeBadgeDotSize"
    )
    val dotAlpha by animateFloatAsState(
        targetValue = targetDotAlpha,
        label = "statusTimeBadgeDotAlpha"
    )
    val spacerWidth by animateDpAsState(
        targetValue = targetSpacerWidth,
        label = "statusTimeBadgeSpacerWidth"
    )
    val pinSize by animateDpAsState(
        targetValue = targetPinSize,
        label = "statusTimeBadgePinSize"
    )
    val pinAlpha by animateFloatAsState(
        targetValue = targetPinAlpha,
        label = "statusTimeBadgePinAlpha"
    )
    val pinSpacerWidth by animateDpAsState(
        targetValue = targetPinSpacerWidth,
        label = "statusTimeBadgePinSpacerWidth"
    )

    val formattedTime = if (dateString != null) {
        "$dateString ${getFormattedTimeUnix(eventTime)}"
    } else {
        getFormattedTimeUnix(eventTime)
    }
    val textSize = if (prefixText != null) 13.sp else 14.sp

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface, Shapes.large)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        if (!isRead || dotSize > 0.dp) {
            Box(
                modifier = Modifier
                    .size(dotSize)
                    .alpha(dotAlpha)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSecondaryContainer)
            )
            Spacer(modifier = Modifier.width(spacerWidth))
        }

        if (showIcon || pinSize > 0.dp) {
            val iconVector = if (isSelected) Icons.Default.Check else if (isPinned) Icons.Default.PushPin else Icons.Default.Check
            Icon(
                imageVector = iconVector,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                modifier = Modifier
                    .size(pinSize)
                    .alpha(pinAlpha)
            )
            Spacer(modifier = Modifier.width(pinSpacerWidth))
        }

        if (prefixIcon != null) {
            Icon(
                imageVector = prefixIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
        }

        if (prefixText != null) {
            Text(
                text = prefixText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                fontSize = textSize,
                fontWeight = FontWeight(timeWeight),
                textAlign = TextAlign.Left,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Text(
                text = " • $formattedTime",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha * 0.72f),
                fontSize = textSize,
                fontWeight = FontWeight(timeWeight),
                textAlign = TextAlign.Left,
                maxLines = 1,
                softWrap = false
            )
        } else {
            Text(
                text = formattedTime,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                fontSize = textSize,
                fontWeight = FontWeight(timeWeight),
                textAlign = TextAlign.Left,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
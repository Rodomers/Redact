package com.rds.mews.ui.custom_elements.titles_card

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rds.mews.R
import com.rds.mews.localcore.TimeDate
import com.rds.mews.localcore.Title
import com.rds.mews.localcore.TitleCardStates
import com.rds.mews.localcore.TitleSorting
import com.rds.mews.ui.theme.Shapes
import kotlin.math.roundToInt

enum class RelatedPlaquePosition {
    TOP,
    BOTTOM
}

data class ResolvedRelatedTitle(
    val title: Title,
    val isContinuation: Boolean,
    val isRead: Boolean
)

internal fun resolveRelatedTitles(
    currentTitle: Title,
    titleSorting: TitleSorting,
    titlesById: Map<Long, Title>,
    statesById: Map<Long, TitleCardStates>
): Pair<ResolvedRelatedTitle?, ResolvedRelatedTitle?> {
    val isOldest = titleSorting == TitleSorting.OLDEST
    val topId = if (isOldest) currentTitle.childId else currentTitle.parentId
    val bottomId = if (isOldest) currentTitle.parentId else currentTitle.childId

    val top = topId?.let { id ->
        titlesById[id]?.let { found ->
            ResolvedRelatedTitle(
                title = found,
                isContinuation = id == currentTitle.parentId,
                isRead = statesById[id]?.read ?: found.isRead
            )
        }
    }
    val bottom = bottomId?.let { id ->
        titlesById[id]?.let { found ->
            ResolvedRelatedTitle(
                title = found,
                isContinuation = id == currentTitle.parentId,
                isRead = statesById[id]?.read ?: found.isRead
            )
        }
    }

    return top to bottom
}

internal fun formatRelatedDateString(context: Context, timeDate: TimeDate): String {
    return if (timeDate.number != null) {
        context.getString(timeDate.date, timeDate.number)
    } else {
        context.getString(timeDate.date)
    }
}

@Composable
internal fun RelatedStoryPlaque(
    related: ResolvedRelatedTitle,
    position: RelatedPlaquePosition,
    getDateFromUnix: (Long) -> TimeDate,
    pullProgressProvider: () -> Float,
    onDragDelta: (Float) -> Unit,
    onDragStopped: (Float) -> Unit,
    modifier: Modifier = Modifier,
    surfaceColor: Color = MaterialTheme.colorScheme.secondaryContainer
) {
    val context = LocalContext.current
    val pullProgress = pullProgressProvider()
    val clampedProgress = pullProgress.coerceIn(0f, 1f)
    val isReadyToRelease = pullProgress >= 1f

    val dateString = remember(related.title.eventTime) {
        formatRelatedDateString(context, getDateFromUnix(related.title.eventTime))
    }

    val prefixLabel = stringResource(
        if (related.isContinuation) R.string.titles_card_continued
        else R.string.titles_card_background
    )
    val prefixIcon = if (related.isContinuation) {
        Icons.AutoMirrored.Filled.ArrowForward
    } else {
        Icons.AutoMirrored.Filled.ArrowBack
    }

    val hintText = if (isReadyToRelease) {
        stringResource(R.string.titles_card_release)
    } else {
        when (position) {
            RelatedPlaquePosition.BOTTOM -> stringResource(
                if (related.isContinuation) R.string.titles_card_swipe_up_continued
                else R.string.titles_card_swipe_up_background
            )
            RelatedPlaquePosition.TOP -> stringResource(
                if (related.isContinuation) R.string.titles_card_swipe_down_continued
                else R.string.titles_card_swipe_down_background
            )
        }
    }
    val hintIcon = when (position) {
        RelatedPlaquePosition.BOTTOM -> Icons.Default.ArrowUpward
        RelatedPlaquePosition.TOP -> Icons.Default.ArrowDownward
    }

    val baseWeight = if (related.isRead) 400 else 800
    val finalWeight = baseWeight + ((800 - baseWeight) * clampedProgress).roundToInt()
    val baseAlpha = if (related.isRead) 0.6f else 1.0f
    val finalAlpha = baseAlpha + ((1.0f - baseAlpha) * clampedProgress)

    val hintColor = if (isReadyToRelease) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
    }

    val draggableState = rememberDraggableState { delta ->
        onDragDelta(delta)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .draggable(
                orientation = Orientation.Vertical,
                state = draggableState,
                onDragStopped = { velocity -> onDragStopped(velocity) }
            ),
        shape = Shapes.large,
        color = surfaceColor,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            StatusTimeBadge(
                eventTime = related.title.eventTime,
                isRead = related.isRead,
                isPinned = related.title.isPinned,
                dateString = dateString,
                prefixText = prefixLabel,
                prefixIcon = prefixIcon,
                modifier = Modifier.padding(bottom = 6.dp)
            )

            Text(
                text = related.title.title,
                textAlign = TextAlign.Left,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = finalAlpha),
                fontWeight = FontWeight(finalWeight),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(
                            alpha = if (isReadyToRelease) 0.65f else 0.32f
                        )
                    )
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = hintIcon,
                    contentDescription = null,
                    tint = hintColor,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = hintText,
                    style = MaterialTheme.typography.labelSmall,
                    color = hintColor,
                    fontWeight = if (isReadyToRelease) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

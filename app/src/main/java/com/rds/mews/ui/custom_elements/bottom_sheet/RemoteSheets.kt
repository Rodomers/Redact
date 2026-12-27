package com.rds.mews.ui.custom_elements.bottom_sheet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rds.mews.R
import com.rds.mews.core.config.RemoteBroadcast
import com.rds.mews.core.config.RemoteUpdateConfig
import com.rds.mews.core.config.isValidHttpUrl
import com.rds.mews.localcore.TextButtonInputs
import com.rds.mews.ui.custom_elements.CustomTextButton
import com.rds.mews.ui.theme.Shapes
import dev.jeziellago.compose.markdowntext.MarkdownText
import kotlinx.coroutines.CoroutineScope

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateBottomSheet(
    update: RemoteUpdateConfig,
    isUnsupported: Boolean,
    onDownload: () -> Unit,
    onLater: () -> Unit,
    sheetState: SheetState,
    scope: CoroutineScope
) {
    val headerTitle = if (update.latestVersionName.isNotBlank()) {
        stringResource(R.string.update_sheet_title_version, update.latestVersionName)
    } else {
        stringResource(R.string.update_sheet_title)
    }
    val laterText = stringResource(R.string.update_sheet_later)
    val downloadText = stringResource(R.string.download)
    val fallbackBody = stringResource(R.string.update_sheet_default_body)

    BaseFloatingBottomSheet(
        onDismissRequest = onLater,
        sheetState = sheetState,
        scope = scope,
        stickyHeaderText = headerTitle,
        footer = { closeSheet ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                CustomTextButton(
                    inputs = TextButtonInputs(
                        text = laterText,
                        action = {
                            closeSheet()
                        }
                    )
                )

                Spacer(modifier = Modifier.width(8.dp))

                CustomTextButton(
                    inputs = TextButtonInputs(
                        text = downloadText,
                        action = {
                            onDownload()
                            closeSheet()
                        }
                    ),
                    shape = Shapes.large,
                    defaultBackgroundColor = MaterialTheme.colorScheme.secondaryContainer
                )
            }
        }
    ) { _ ->
        buildList {
            if (isUnsupported) {
                add {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .clip(Shapes.medium)
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .padding(12.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.update_sheet_unsupported_warning),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            )
                        )
                    }
                }
            }

            add {
                MarkdownText(
                    markdown = update.changelogMd.ifBlank { fallbackBody },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 14.sp,
                        lineHeight = 21.sp
                    )
                )
            }

            add {
                Spacer(modifier = Modifier.height(4.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BroadcastBottomSheet(
    broadcast: RemoteBroadcast,
    onDismiss: () -> Unit,
    onActionClick: ((String) -> Unit)? = null,
    sheetState: SheetState,
    scope: CoroutineScope
) {
    val closeText = stringResource(R.string.settings_close)
    val actionLabel = broadcast.actionLabel?.trim().orEmpty()
    val actionUrl = broadcast.actionUrl?.trim().orEmpty()
    val hasAction = actionLabel.isNotEmpty() && actionUrl.isValidHttpUrl()

    BaseFloatingBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        scope = scope,
        stickyHeaderText = broadcast.title,
        footer = { closeSheet ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                CustomTextButton(
                    inputs = TextButtonInputs(
                        text = closeText,
                        action = {
                            closeSheet()
                        }
                    )
                )

                if (hasAction && onActionClick != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    CustomTextButton(
                        inputs = TextButtonInputs(
                            text = actionLabel,
                            action = {
                                onActionClick(actionUrl)
                                closeSheet()
                            }
                        ),
                        shape = Shapes.large,
                        defaultBackgroundColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                }
            }
        }
    ) { _ ->
        listOf(
            {
                if (broadcast.bodyMd.isNotBlank()) {
                    MarkdownText(
                        markdown = broadcast.bodyMd,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 14.sp,
                            lineHeight = 21.sp
                        )
                    )
                }
            }
        )
    }
}

package com.rds.mews.ui.grids

import android.content.Context
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rds.mews.R
import com.rds.mews.localcore.RSS
import com.rds.mews.localcore.SourceType
import com.rds.mews.localcore.SourcesGroupState
import com.rds.mews.localcore.TextButtonInputs
import com.rds.mews.localcore.getFormattedTimeUnix
import com.rds.mews.localcore.safeOpenExternalUrl
import com.rds.mews.localcore.sourcesTypeInterpreter
import com.rds.mews.ui.adaptive.LocalAdaptiveLayoutInfo
import com.rds.mews.ui.custom_elements.ExpandableContainer
import com.rds.mews.ui.custom_elements.SourcesAddCard
import com.rds.mews.ui.custom_elements.SourcesCard
import com.rds.mews.ui.custom_elements.SourcesCardExpansionOverlay
import com.rds.mews.ui.custom_elements.bottom_sheet.AddSourceBottomSheet
import com.rds.mews.ui.custom_elements.bottom_sheet.CustomErrorBottomSheet
import com.rds.mews.ui.custom_elements.bottom_sheet.EditSourceBottomSheet
import com.rds.mews.ui.custom_elements.customHeader
import com.rds.mews.ui.custom_elements.image_viewer.RootViewOverlay
import com.rds.mews.viewmodels.SourcesViewModel
import kotlinx.coroutines.launch

@Composable
fun SourcesScreen(
    context: Context,
    gridState: LazyGridState,
    modifier: Modifier,
    viewModel: SourcesViewModel,
    bottomSpacer: Dp
) {
    val groupedTitles by viewModel.groupedSources.collectAsStateWithLifecycle()
    val groupStates by viewModel.groupStates.collectAsStateWithLifecycle()
    val newSourcesPermitted by viewModel.newSourcesPermitted.collectAsStateWithLifecycle()
    val delSource by viewModel.delSource.collectAsStateWithLifecycle()
    val changedSource by viewModel.changedSource.collectAsStateWithLifecycle()
    val showAddDialog by viewModel.showAddDialog.collectAsStateWithLifecycle()

    val sourceNameBuffer by viewModel.sourceNameBuffer.collectAsStateWithLifecycle()
    val rssLinkBuffer by viewModel.rssLinkBuffer.collectAsStateWithLifecycle()
    val isCorrectLink by viewModel.isLinkCorrect.collectAsStateWithLifecycle()

    val onAddSource = remember(viewModel, context) {
        { name: String, link: String -> viewModel.addSource(context, name, link) }
    }

    SourcesGrid(
        gridState = gridState,
        groupedItems = groupedTitles,
        groupStates = groupStates,
        modifier = modifier,
        onSourceAdd = onAddSource,
        onSourceDelete = viewModel::deleteSource,
        onSourceChange = viewModel::changeSource,
        setShowAddDialog = viewModel::setShowAddDialog,
        setDelSource = viewModel::setDelSource,
        setChangeSource = viewModel::setChangeSource,
        changeGroupState = viewModel::changeGroupState,
        newSourcesPermitted = newSourcesPermitted,
        deletedSource = delSource,
        changedSource = changedSource,
        showAddDialog = showAddDialog,
        sourceNameBuffer = sourceNameBuffer,
        rssLinkBuffer = rssLinkBuffer,
        isCorrectLink = isCorrectLink,
        bottomSpacer = bottomSpacer,
        setSourceNameBuffer = viewModel::setSourceNameBuffer,
        setRssLinkBuffer = viewModel::setRssLinkBuffer,
        resetErrCount = viewModel::resetErrCount,
        setInBurst = viewModel::setInBurst,
        setShowMedia = viewModel::setShowMedia
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesGrid(
    gridState: LazyGridState,
    groupedItems: Map<SourceType, List<RSS>>,
    groupStates: List<SourcesGroupState>,
    modifier: Modifier,
    onSourceAdd: (String, String) -> Unit,
    onSourceDelete: (Long) -> Unit,
    onSourceChange: (Long, String) -> Unit,
    setShowAddDialog: (Boolean) -> Unit,
    setDelSource: (RSS?) -> Unit,
    setChangeSource: (RSS?) -> Unit,
    changeGroupState: (SourceType) -> Unit,
    newSourcesPermitted: Boolean,
    deletedSource: RSS?,
    changedSource: RSS?,
    showAddDialog: Boolean,
    sourceNameBuffer: String,
    rssLinkBuffer: String,
    isCorrectLink: Boolean,
    bottomSpacer: Dp,
    setSourceNameBuffer: (String) -> Unit,
    setRssLinkBuffer: (String) -> Unit,
    resetErrCount: (Long) -> Unit,
    setInBurst: (Long, Boolean) -> Unit,
    setShowMedia: (Long, Boolean) -> Unit
) {
    val handler = LocalUriHandler.current
    val adaptiveInfo = LocalAdaptiveLayoutInfo.current

    val verticalArrangement by remember { mutableStateOf(8.dp) }

    val bottomSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    LaunchedEffect(changedSource) {
        if (sourceNameBuffer == "") setSourceNameBuffer(changedSource?.currentName ?: "")
    }

    if (showAddDialog) {
        AddSourceBottomSheet(
            rssLinkValue = rssLinkBuffer,
            onRssLinkChange = setRssLinkBuffer,
            sourceNameValue = sourceNameBuffer,
            onSourceNameChange = setSourceNameBuffer,
            isRssValid = isCorrectLink,
            onConfirm = { onSourceAdd(sourceNameBuffer, rssLinkBuffer) },
            onDismissRequest = {
                setShowAddDialog(false)
                setSourceNameBuffer("")
                setRssLinkBuffer("")
            },
            sheetState = bottomSheetState,
            scope = scope
        )
    }
    if (deletedSource != null) {
        CustomErrorBottomSheet(
            title = stringResource(R.string.delsource_title),
            text = stringResource(R.string.delsource_text, deletedSource.currentName ?: deletedSource.originalName),
            onDismissRequest = { setDelSource(null) },
            cancelBtnText = stringResource(R.string.cancel),
            confBtnText = stringResource(R.string.delsource_btntext),
            onConfirm = {
                onSourceDelete(deletedSource.id)
            },
            scope = scope,
            sheetState = bottomSheetState
        )
    }
    if (changedSource != null) {
        EditSourceBottomSheet(
            sourceNameValue = sourceNameBuffer,
            onSourceNameChange = setSourceNameBuffer,
            originalSourceName = changedSource.originalName,
            onConfirm = {
                scope.launch {
                    onSourceChange(changedSource.id, sourceNameBuffer.ifBlank { changedSource.originalName })
                }
            },
            onLinkClick = {
                safeOpenExternalUrl(handler, changedSource.websiteUrl)
            },
            onDismissRequest = {
                setChangeSource(null)
                setSourceNameBuffer("")
            },
            sheetState = bottomSheetState,
            scope = scope
        )
    }

    var expandedBounds by remember { mutableStateOf<Rect?>(null) }
    var selectedRssId by rememberSaveable { mutableStateOf<Long?>(null) }

    LaunchedEffect(adaptiveInfo.widthClass, adaptiveInfo.leftHandedMode) {
        expandedBounds = null
        selectedRssId = null
    }

    val selectedRss = remember(groupedItems, selectedRssId) {
        if (selectedRssId == null) null
        else groupedItems.values.asSequence().flatten().firstOrNull { it.id == selectedRssId }
    }

    val density = LocalDensity.current
    val targetCardsBias = if (adaptiveInfo.leftHandedMode) -1f else 1f
    val cardsBias by animateFloatAsState(
        targetValue = targetCardsBias,
        animationSpec = spring(
            dampingRatio = 0.92f,
            stiffness = 260f
        ),
        label = "SourcesCardsHorizontalBias"
    )
    val horizontalPadding = if (adaptiveInfo.isWideScreen) 16.dp else 10.dp
    val cardSpacing = 16.dp

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val hingeBounds = adaptiveInfo.verticalHingeBounds
        val innerFullWidth = (maxWidth - horizontalPadding * 2).coerceAtLeast(155.dp)
        val targetCardsAreaMaxWidth = if (adaptiveInfo.isWideScreen && hingeBounds != null) {
            val activeHalfWidth = if (adaptiveInfo.leftHandedMode) {
                with(density) { (hingeBounds.left - adaptiveInfo.containerWindowLeftPx).toDp() }
            } else {
                maxWidth - with(density) { (hingeBounds.right - adaptiveInfo.containerWindowLeftPx).toDp() }
            }
            (activeHalfWidth - horizontalPadding).coerceAtLeast(155.dp)
        } else {
            innerFullWidth
        }
        val animatedCardsAreaMaxWidth by animateDpAsState(
            targetValue = targetCardsAreaMaxWidth,
            animationSpec = spring(
                dampingRatio = 0.88f,
                stiffness = 340f
            ),
            label = "SourcesCardsAreaWidth"
        )

        val columnsCount = ((animatedCardsAreaMaxWidth + cardSpacing) / (155.dp + cardSpacing)).toInt().coerceAtLeast(1)
        val cardWidth = ((animatedCardsAreaMaxWidth - cardSpacing * (columnsCount - 1)) / columnsCount).coerceAtLeast(140.dp)
        val cardsAlignment = if (adaptiveInfo.leftHandedMode) {
            Alignment.Start
        } else {
            Alignment.End
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(1),
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = horizontalPadding)
                .then(
                    if (selectedRssId != null && expandedBounds != null) {
                        Modifier.blur(radius = 16.dp)
                    } else Modifier
                ),
            contentPadding = PaddingValues(top = 56.dp),
            state = gridState
        ) {
            if (groupedItems.isEmpty()) {
                customHeader(
                    textId = R.string.no_sources,
                    expandable = false
                )
            }

            groupedItems.toSortedMap().forEach { (source, itemsForSource) ->
                val isExpanded = groupStates.find { it.group == source }?.expanded ?: false

                customHeader(
                    textId = sourcesTypeInterpreter(source),
                    isExpanded = isExpanded,
                    onHeaderClick = { changeGroupState(source) },
                    modifier = Modifier.padding(bottom = 6.dp)
                )

                item(
                    key = "sources_group_${source.name}",
                    span = { GridItemSpan(maxLineSpan) }
                ) {
                    ExpandableContainer(
                        visible = isExpanded
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = verticalArrangement * 2),
                            contentAlignment = BiasAlignment(horizontalBias = cardsBias, verticalBias = 0f)
                        ) {
                            FlowRow(
                                modifier = Modifier.widthIn(max = animatedCardsAreaMaxWidth),
                                horizontalArrangement = Arrangement.spacedBy(cardSpacing, alignment = cardsAlignment),
                                verticalArrangement = Arrangement.spacedBy(cardSpacing)
                            ) {
                                itemsForSource.forEach { item ->
                                    key(item.id) {
                                        Box(modifier = Modifier.width(cardWidth)) {
                                            SourcesCard(
                                                rss = item,
                                                avatarUrl = item.avatarUrl,
                                                timeText = when (item.lastUpdated) {
                                                    in listOf(0L, null) -> "-"
                                                    else -> getFormattedTimeUnix(item.lastUpdated ?: 0L)
                                                },
                                                isExpanded = selectedRssId == item.id && expandedBounds != null,
                                                onClick = { bounds ->
                                                    expandedBounds = bounds
                                                    selectedRssId = item.id
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (newSourcesPermitted) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Spacer(modifier = Modifier.height(8.dp))
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    val addCardBias by animateFloatAsState(
                        targetValue = if (adaptiveInfo.leftHandedMode) -1f else 1f,
                        animationSpec = spring(
                            dampingRatio = 0.92f,
                            stiffness = 260f
                        ),
                        label = "AddCardHorizontalBias"
                    )
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = BiasAlignment(horizontalBias = addCardBias, verticalBias = 0f)
                    ) {
                        Box(
                            modifier = Modifier.width(cardWidth)
                        ) {
                            SourcesAddCard({ setShowAddDialog(true) }, transitionState = showAddDialog)
                        }
                    }
                }
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                Spacer(modifier = Modifier.height(bottomSpacer + verticalArrangement))
            }
        }

        if (selectedRss != null && expandedBounds != null) {
            val buttons = listOf(
                TextButtonInputs(stringResource(R.string.source_change), {
                    setChangeSource(selectedRss)
                }),
                TextButtonInputs(stringResource(R.string.source_delete), {
                    setDelSource(selectedRss)
                })
            )

            RootViewOverlay {
                SourcesCardExpansionOverlay(
                    rss = selectedRss,
                    buttons = buttons,
                    avatarUrl = selectedRss.avatarUrl,
                    timeText = when (selectedRss.lastUpdated) {
                        in listOf(0L, null) -> "-"
                        else -> getFormattedTimeUnix(selectedRss.lastUpdated ?: 0L)
                    },
                    collapsedBounds = expandedBounds!!,
                    onDismissRequest = {
                        expandedBounds = null
                        selectedRssId = null
                    },
                    onResetErrors = resetErrCount,
                    setInBurst = { inBurst -> setInBurst(selectedRss.id, inBurst) },
                    setShowMedia = { showMedia -> setShowMedia(selectedRss.id, showMedia) }
                )
            }
        }
    }
}

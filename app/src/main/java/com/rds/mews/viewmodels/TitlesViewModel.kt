package com.rds.mews.viewmodels

import android.annotation.SuppressLint
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.collection.intListOf
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.rds.mews.R
import com.rds.mews.core.media.MediaUrlExtractor
import com.rds.mews.localcore.MediaWithSource
import com.rds.mews.localcore.SourceMessages
import com.rds.mews.localcore.SummarizationResult
import com.rds.mews.localcore.TimeDate
import com.rds.mews.localcore.Title
import com.rds.mews.localcore.TitleCardStates
import com.rds.mews.localcore.TitleSorting
import com.rds.mews.localcore.TitleStatus
import com.rds.mews.localcore.TitlesGroupState
import com.rds.mews.localcore.UpdatingState
import com.rds.mews.localcore.cancelTitlesUpdate
import com.rds.mews.localcore.formatUpdateTime
import com.rds.mews.localcore.getStringsFromDate
import com.rds.mews.repositories.MewsRepository
import com.rds.mews.settings_manager.SummarizationErrorType
import com.rds.mews.ui.custom_elements.image_viewer.SharedVideoPlayerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

class TitlesViewModel(
    private val application: Application,
    private val repository: MewsRepository
): AndroidViewModel(application) {
    data class FullscreenMediaState(
        val titleId: Long,
        val initialPage: Int,
        val currentPage: Int,
        val hasOpened: Boolean = false,
        val isClosing: Boolean = false
    )

    val videoPlayerController = SharedVideoPlayerController(application.applicationContext)

    private val _scrollEvents = MutableSharedFlow<TitlesScrollEvent>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val scrollEvents = _scrollEvents.asSharedFlow()

    private val _uiEffects = Channel<TitlesUiEffect>(Channel.BUFFERED)
    val uiEffects = _uiEffects.receiveAsFlow()

    private val todayDateFlow = callbackFlow {
        trySend(LocalDate.now())

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                trySend(LocalDate.now())
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }

        ContextCompat.registerReceiver(
            application.applicationContext,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        awaitClose {
            application.applicationContext.unregisterReceiver(receiver)
        }
    }.shareIn(viewModelScope, SharingStarted.WhileSubscribed(), replay = 1)

    private val _greetingMessages = MutableStateFlow<List<Title>>(emptyList())

    private val _titles = MutableStateFlow<List<Title>>(emptyList())
    val titles = _titles.asStateFlow()

    private val _allTitlesById = MutableStateFlow<Map<Long, Title>>(emptyMap())
    val allTitlesById: StateFlow<Map<Long, Title>> = _allTitlesById.asStateFlow()

    private val _failedMediaTitleIds = MutableStateFlow<Set<Long>>(emptySet())

    private val activeScrapeJobs = ConcurrentHashMap<Long, Job>()
    private var prioritizedMediaJob: Job? = null

    val isRefreshing: StateFlow<Boolean> = repository.updatingTitles
    val expandSources: StateFlow<Boolean> = repository.expandSources
    val copyPlainText: StateFlow<Boolean> = repository.sanitizeCopiedText
    val titleSorting: StateFlow<TitleSorting> = repository.titleSorting
    val updatingState: StateFlow<UpdatingState> = repository.updatingState
    val updatingProgress: StateFlow<Float> = repository.updatingProgress

    val innerTimestamps: StateFlow<Boolean> = repository.innerTimestamps
    val showSnippets: StateFlow<Boolean> = repository.showSnippets
    val lastUpdated: StateFlow<Long> = repository.lastTitlesUpdate

    private val _errState = MutableStateFlow<SummarizationResult.Failure?>(null)
    val errState = _errState.asStateFlow()

    val failedTitles: StateFlow<Int> = repository.failedTitles

    val groupedTitles = combine(
        titles,
        todayDateFlow,
        titleSorting
    ) { titles, today, titleSorting ->
        val greetings = titles.filter { it.id < 0L }
        val actuals = titles.filter { it.id >= 0L }

        val filteredActuals = when (titleSorting) {
            TitleSorting.NEWEST -> actuals.reversed().filter { it.status == TitleStatus.DEFAULT.statusId }
            else -> actuals.filter { it.status == TitleStatus.DEFAULT.statusId }
        }

        val finalFiltered = if (filteredActuals.isNotEmpty()) filteredActuals else greetings

        finalFiltered.groupBy { title ->
            getDateFromUnix(title.eventTime, today).copy(time = "00:00")
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyMap()
    )

    private val _groupStates = MutableStateFlow<Map<TimeDate, Boolean>>(emptyMap())
    val groupStates: StateFlow<List<TitlesGroupState>> = combine(
        groupedTitles,
        _groupStates
    ) { titleMap, groupMap  ->
        titleMap.map { (key, _) ->
            TitlesGroupState(key, groupMap[key] ?: true)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _showEmptyMessage = MutableStateFlow(false)
    val showEmptyMess: StateFlow<Boolean> = _showEmptyMessage

    private val _isIndicatorCollapsed = MutableStateFlow(false)
    val isIndicatorCollapsed: StateFlow<Boolean> = _isIndicatorCollapsed

    private val _titleCardStates = MutableStateFlow<Set<TitleCardStates>>(emptySet())
    val titleCardStates: StateFlow<Set<TitleCardStates>> = _titleCardStates.asStateFlow()

    private val _expandedBlitzId = MutableStateFlow<Long?>(null)
    val expandedBlitzId: StateFlow<Long?> = _expandedBlitzId.asStateFlow()

    private val _blitzCarouselPositions = MutableStateFlow<Map<String, Pair<Int, Int>>>(emptyMap())
    val blitzCarouselPositions: StateFlow<Map<String, Pair<Int, Int>>> = _blitzCarouselPositions.asStateFlow()

    private val _mediaPages = MutableStateFlow<Map<Long, Int>>(emptyMap())
    val mediaPages: StateFlow<Map<Long, Int>> = _mediaPages.asStateFlow()

    private val _fullscreenMediaState = MutableStateFlow<FullscreenMediaState?>(null)
    val fullscreenMediaState: StateFlow<FullscreenMediaState?> = _fullscreenMediaState.asStateFlow()

    private val _sidePaneOpenAnimated = MutableStateFlow(false)
    val sidePaneOpenAnimated: StateFlow<Boolean> = _sidePaneOpenAnimated.asStateFlow()

    private val _mediaItemBounds = MutableStateFlow<Map<Pair<Long, Int>, ComposeRect>>(emptyMap())
    val mediaItemBounds: StateFlow<Map<Pair<Long, Int>, ComposeRect>> = _mediaItemBounds.asStateFlow()

    private val _mediaContainerBounds = MutableStateFlow<Map<Long, ComposeRect>>(emptyMap())
    val mediaContainerBounds: StateFlow<Map<Long, ComposeRect>> = _mediaContainerBounds.asStateFlow()

    private val _dynamicMediaUrls = MutableStateFlow<Map<Long, List<MediaWithSource>>>(emptyMap())
    val dynamicMediaUrls: StateFlow<Map<Long, List<MediaWithSource>>> = _dynamicMediaUrls.asStateFlow()

    var savedScrollIndex: Int = 0
        private set
    var savedScrollOffset: Int = 0
        private set

    private val cardScrollPositions = mutableMapOf<Long, Int>()

    fun getCardScrollPosition(id: Long): Int = cardScrollPositions[id] ?: 0

    fun saveCardScrollPosition(id: Long, offset: Int) {
        if (offset > 0) {
            cardScrollPositions[id] = offset
        } else {
            cardScrollPositions.remove(id)
        }
    }

    fun saveFeedScrollPosition(index: Int, offset: Int) {
        savedScrollIndex = index
        savedScrollOffset = offset
    }

    fun markSidePaneOpenAnimated() {
        _sidePaneOpenAnimated.value = true
    }

    fun resetSidePaneOpenAnimated() {
        _sidePaneOpenAnimated.value = false
    }

    fun toggleEmptyMess(newValue: Boolean) {
        _showEmptyMessage.value = newValue
    }

    fun refreshTitles() {
        repository.startTitlesUpdate(application)
    }

    fun changeIndicatorCollapsed() {
        _isIndicatorCollapsed.value = !_isIndicatorCollapsed.value
    }

    fun scrollToTop() {
        _scrollEvents.tryEmit(TitlesScrollEvent.ScrollToTop)
    }

    fun scrollToItem(index: Int) {
        val targetIndex = index.coerceAtLeast(0)
        _scrollEvents.tryEmit(TitlesScrollEvent.ScrollToItem(targetIndex, animated = true))
    }

    fun switchStoryline(targetTitleId: Long) {
        selectTitleExpanded(targetTitleId)
        val target = _allTitlesById.value[targetTitleId] ?: _titles.value.find { it.id == targetTitleId }
        preloadMediaPrioritized(
            primaryId = targetTitleId,
            relatedIds = listOfNotNull(target?.parentId, target?.childId)
        )
    }

    fun preloadMediaPrioritized(
        primaryId: Long,
        relatedIds: List<Long>,
        secondaryIds: List<Long> = emptyList()
    ) {
        prioritizedMediaJob?.cancel()
        prioritizedMediaJob = viewModelScope.launch {
            startLoadDynamicMediaUrls(primaryId)?.join()
            val distinctRelated = relatedIds.distinct().filter { it != primaryId }
            val relatedJobs = distinctRelated.mapNotNull { startLoadDynamicMediaUrls(it) }
            relatedJobs.joinAll()
            secondaryIds
                .distinct()
                .filter { it != primaryId && it !in distinctRelated }
                .forEach { startLoadDynamicMediaUrls(it) }
        }
    }

    fun onBanTheme(value: String) {
        viewModelScope.launch { repository.addBannedNew(value) }
    }

    fun showGreeting(context: Context) {
        viewModelScope.launch {
            val list = emptyList<Title>().toMutableList()
            list += Title(
                id = -1L,
                eventTime = System.currentTimeMillis(),
                title = context.getString(R.string.greeting_1),
                summary = "",
                sources = "",
                ids = ""
            )
            delay(300L.milliseconds)
            _greetingMessages.value = list.toList()
            delay(800L.milliseconds)
            list += Title(
                id = -2L,
                eventTime = System.currentTimeMillis(),
                title = context.getString(R.string.greeting_2),
                summary = "",
                sources = "",
                ids = ""
            )
            _greetingMessages.value = list.toList()
            delay(800L.milliseconds)
            list += Title(
                id = -3L,
                eventTime = System.currentTimeMillis(),
                title = context.getString(R.string.greeting_3),
                summary = "",
                sources = "",
                ids = ""
            )
            _greetingMessages.value = list.toList()
        }
    }

    fun handleErrorAction() {
        val err = errState.value ?: return

        when (err.type) {
            in listOf(
                SummarizationErrorType.EXTRACT_TOPICS_FAILED,
                SummarizationErrorType.SUMMARIZE_TOPICS_FAILED,
                SummarizationErrorType.EMPTY_ANSWER,
                SummarizationErrorType.NETWORK_TIMEOUT,
                SummarizationErrorType.FILTER_FAILED,
                SummarizationErrorType.UNPROCESSED_ITEMS
            ) -> refreshTitles()
            SummarizationErrorType.JOB_CANCELLED -> _uiEffects.trySend(TitlesUiEffect.RequestNotificationPermission)
            SummarizationErrorType.UNKNOWN_ERROR -> _uiEffects.trySend(TitlesUiEffect.CopyToClipboard("${err.cause}"))
            else -> { }
        }
    }

    fun toggleTitleExpanded(id: Long?) {
        _expandedBlitzId.value = null
        var anyExpanded = false
        _titleCardStates.update { currentSet ->
            val updated = currentSet.map {
                when (id) {
                    null -> it.copy(expanded = false)
                    else -> {
                        if (it.id == id) {
                            it.copy(expanded = !it.expanded, read = true)
                        } else if (it.expanded) {
                            it.copy(expanded = false)
                        } else it
                    }
                }
            }
            anyExpanded = updated.any { it.expanded }
            updated.toSet()
        }
        if (!anyExpanded) {
            _sidePaneOpenAnimated.value = false
        }
    }

    fun selectTitleExpanded(id: Long) {
        val target = _allTitlesById.value[id] ?: _titles.value.find { it.id == id }
        if (target?.isBlitz == true) return
        _expandedBlitzId.value = null
        _titleCardStates.update { currentSet ->
            currentSet.map {
                when (it.id) {
                    id -> it.copy(expanded = true, read = true)
                    else -> if (it.expanded) it.copy(expanded = false) else it
                }
            }.toSet()
        }
        loadDynamicMediaUrls(id)
        markTitleAsRead(id, true)
    }

    fun setExpandedBlitzId(id: Long?, collapseRegular: Boolean = true) {
        _expandedBlitzId.value = id
        if (id != null && collapseRegular) {
            _titleCardStates.update { currentSet ->
                currentSet.map {
                    if (it.expanded) it.copy(expanded = false) else it
                }.toSet()
            }
            _sidePaneOpenAnimated.value = false
        }
    }

    fun changeTitleCurrentPage(id: Long, newPage: Int) {
        _titleCardStates.update { currentSet ->
            currentSet.map {
                if (it.id == id) { it.copy(currentPage = newPage) }
                else it
            }.toSet()
        }
    }

    fun saveBlitzCarouselScroll(key: String, index: Int, offset: Int) {
        _blitzCarouselPositions.update { it + (key to (index to offset)) }
    }

    fun markTitleAsRead(id: Long, read: Boolean = true) {
        repository.markTitleAsRead(id, read)
        _titleCardStates.update { currentSet ->
            currentSet.map {
                if (it.id == id) { it.copy(read = read) }
                else it
            }.toSet()
        }
    }

    fun markTitlesAsRead(ids: Collection<Long>, read: Boolean = true) {
        if (ids.isEmpty()) return
        repository.markTitlesAsRead(ids, read)
        val idSet = ids.toSet()
        _titleCardStates.update { currentSet ->
            currentSet.map {
                if (idSet.contains(it.id)) { it.copy(read = read) }
                else it
            }.toSet()
        }
    }

    fun markTitleAsPinned(id: Long, pinned: Boolean) {
        repository.markTitleAsPinned(id, pinned)
    }

    fun markTitlesAsPinned(ids: Collection<Long>, pinned: Boolean) {
        if (ids.isEmpty()) return
        repository.markTitlesAsPinned(ids, pinned)
    }

    private val _selectedTitleIds = MutableStateFlow<List<Long>>(emptyList())
    val selectedTitleIds = _selectedTitleIds.asStateFlow()

    private val _initialAnchorTitleId = MutableStateFlow<Long?>(null)
    val initialAnchorTitleId = _initialAnchorTitleId.asStateFlow()

    fun toggleTitleSelection(id: Long) {
        _selectedTitleIds.update { list ->
            if (list.contains(id)) list - id else list + id
        }
        val currentList = _selectedTitleIds.value
        if (currentList.isEmpty()) {
            _initialAnchorTitleId.value = null
        } else if (_initialAnchorTitleId.value == null || !currentList.contains(_initialAnchorTitleId.value)) {
            _initialAnchorTitleId.value = currentList.firstOrNull()
        }
    }

    fun clearTitleSelection() {
        _selectedTitleIds.value = emptyList()
        _initialAnchorTitleId.value = null
    }

    fun selectAllTitles(allIds: Set<Long>) {
        if (allIds.isNotEmpty() && _selectedTitleIds.value.toSet().containsAll(allIds)) {
            clearTitleSelection()
        } else {
            if (_initialAnchorTitleId.value == null) {
                _initialAnchorTitleId.value = allIds.firstOrNull()
            }
            _selectedTitleIds.value = allIds.toList()
        }
    }

    fun markSelectedTitlesAsPinned(pinned: Boolean) {
        val ids = _selectedTitleIds.value
        if (ids.isNotEmpty()) {
            markTitlesAsPinned(ids, pinned)
            clearTitleSelection()
        }
    }

    fun markSelectedTitlesAsRead(read: Boolean) {
        val ids = _selectedTitleIds.value
        if (ids.isNotEmpty()) {
            markTitlesAsRead(ids, read)
            clearTitleSelection()
        }
    }

    fun setCurrentTitleImage(id: Long, image: Int) {
        val safeImage = image.coerceAtLeast(0)
        if (_mediaPages.value[id] != safeImage) {
            _mediaPages.update { it + (id to safeImage) }
        }

        _titleCardStates.update { currentSet ->
            var changed = false
            val updated = currentSet.map {
                if (it.id == id && it.currentImage != safeImage) {
                    changed = true
                    it.copy(currentImage = safeImage)
                } else it
            }
            if (changed) updated.toSet() else currentSet
        }
    }

    fun openFullscreenMedia(titleId: Long, page: Int) {
        val safePage = page.coerceAtLeast(0)
        setCurrentTitleImage(titleId, safePage)
        _fullscreenMediaState.value = FullscreenMediaState(
            titleId = titleId,
            initialPage = safePage,
            currentPage = safePage,
            hasOpened = false
        )
        _titleCardStates.update { currentSet ->
            currentSet.map {
                if (it.id == titleId) {
                    it.copy(currentImage = safePage, fullscreenImage = true)
                } else {
                    it.copy(fullscreenImage = false)
                }
            }.toSet()
        }
    }

    fun updateFullscreenMediaPage(page: Int) {
        val safePage = page.coerceAtLeast(0)
        val current = _fullscreenMediaState.value ?: return
        if (current.currentPage != safePage) {
            _fullscreenMediaState.value = current.copy(currentPage = safePage)
        }
        setCurrentTitleImage(current.titleId, safePage)
    }

    fun markFullscreenMediaOpened() {
        _fullscreenMediaState.update { state ->
            if (state == null || state.hasOpened) state else state.copy(hasOpened = true)
        }
    }

    fun startClosingFullscreenMedia() {
        _fullscreenMediaState.update { state ->
            state?.copy(isClosing = true)
        }
    }

    fun closeFullscreenMedia() {
        videoPlayerController.clearPage()
        val activeTitleId = _fullscreenMediaState.value?.titleId
        _fullscreenMediaState.value = null
        if (activeTitleId != null) {
            _titleCardStates.update { currentSet ->
                currentSet.map {
                    if (it.id == activeTitleId) it.copy(fullscreenImage = false) else it
                }.toSet()
            }
        }
    }

    fun updateMediaItemBounds(titleId: Long, pageIndex: Int, bounds: ComposeRect) {
        val key = titleId to pageIndex
        if (_mediaItemBounds.value[key] != bounds) {
            _mediaItemBounds.update { it + (key to bounds) }
        }
    }

    fun updateMediaContainerBounds(titleId: Long, bounds: ComposeRect) {
        if (_mediaContainerBounds.value[titleId] != bounds) {
            _mediaContainerBounds.update { it + (titleId to bounds) }
        }
    }

    fun setShowMedia(id: Long, value: Boolean) {
        repository.setShowSourceMedia(id, value)
    }

    fun changeTitleSourceState(id: Long, source: String) {
        _titleCardStates.update { currentSet ->
            currentSet.map {
                if (it.id == id && it.sources != null) {
                    it.copy(
                        sources = (it.sources as Iterable<SourceMessages>).map { currentItem ->
                            val sourceName = if (currentItem.source != null) currentItem.source.currentName ?: currentItem.source.originalName else "null"
                            SourceMessages(
                                source = currentItem.source,
                                state = if (sourceName == source) !currentItem.state else currentItem.state,
                                messages = currentItem.messages
                            )
                        }.toList()
                    )
                }
                else it
            }.toSet()
        }
    }

    fun stopTitlesUpdate(context: Context) {
        viewModelScope.launch { cancelTitlesUpdate(context) }
    }

    fun loadDynamicMediaUrls(titleId: Long, fromZero: Boolean = false) {
        startLoadDynamicMediaUrls(titleId, fromZero)
    }

    private fun startLoadDynamicMediaUrls(titleId: Long, fromZero: Boolean = false): Job? {
        if (fromZero) {
            activeScrapeJobs.remove(titleId)?.cancel()
            _dynamicMediaUrls.update { it - titleId }
            _failedMediaTitleIds.update { it - titleId }
        }

        val targetTitle = _allTitlesById.value[titleId] ?: _titles.value.find { it.id == titleId } ?: return null
        val targetState = _titleCardStates.value.find { it.id == titleId }
        val sources = targetState?.sources
        val allMessages = sources?.flatMap { it.messages } ?: emptyList()

        val currentMedia = _dynamicMediaUrls.value[titleId]
        val alreadyLoaded = currentMedia != null && !_failedMediaTitleIds.value.contains(titleId)

        val mediaObjects = targetTitle.mediaUrls
        val messagesById = allMessages.associateBy { it.id }
        val validOriginals = MediaUrlExtractor.deduplicateMediaWithSource(
            mediaObjects.map { media ->
                val enrichedMessage = media.message?.let { msg ->
                    if (msg.cleanText.isBlank()) messagesById[msg.id] ?: msg else msg
                }
                MediaWithSource(
                    mediaLink = MediaUrlExtractor.resolveMediaUrl(enrichedMessage?.link.orEmpty(), media.mediaLink),
                    message = enrichedMessage,
                    thumbnailUrl = media.thumbnailUrl
                )
            }.filter { it.mediaLink.isNotBlank() }
        )

        if (!fromZero && alreadyLoaded) {
            return activeScrapeJobs[titleId]
        }

        val messagesNeedingScrape = if (validOriginals.isNotEmpty()) {
            emptyList()
        } else {
            allMessages.filter { msg -> msg.link.isNotBlank() && (msg.source?.showMedia ?: false) }
        }

        val statesById = _titleCardStates.value.associateBy { it.id }
        val sourceOccurrenceMap = _titles.value.flatMap { title ->
            statesById[title.id]?.sources?.mapNotNull { it.source?.id } ?: emptyList()
        }.groupingBy { it }.eachCount()

        if (validOriginals.isNotEmpty() || messagesNeedingScrape.isEmpty()) {
            _dynamicMediaUrls.update { currentMap ->
                if (!currentMap.containsKey(titleId)) {
                    currentMap + (titleId to validOriginals)
                } else {
                    currentMap
                }
            }
        }

        activeScrapeJobs[titleId]?.takeIf { it.isActive }?.let { activeJob ->
            return activeJob
        }

        if (messagesNeedingScrape.isEmpty()) {
            val job = viewModelScope.launch {
                try {
                    val deduped = try {
                        repository.deduplicateMediaWithDHash(
                            items = validOriginals,
                            sourceOccurrenceMap = sourceOccurrenceMap,
                            onProgress = { liveList ->
                                _dynamicMediaUrls.update { it + (titleId to liveList) }
                            }
                        )
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        validOriginals
                    }
                    _dynamicMediaUrls.update { it + (titleId to deduped) }
                    _failedMediaTitleIds.update { it - titleId }
                } finally {
                    activeScrapeJobs.remove(titleId, coroutineContext[Job])
                }
            }
            activeScrapeJobs[titleId] = job
            return job
        }

        val job = viewModelScope.launch {
            try {
                val dedupedCombined = repository.fetchAndCacheMediaForMessages(
                    messages = messagesNeedingScrape,
                    sourceOccurrenceMap = sourceOccurrenceMap,
                    onProgress = { liveList ->
                        _dynamicMediaUrls.update { it + (titleId to liveList) }
                    }
                )
                _dynamicMediaUrls.update { currentMap ->
                    currentMap + (titleId to dedupedCombined)
                }
                _failedMediaTitleIds.update { it - titleId }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                val dedupedFallback = try {
                    repository.deduplicateMediaWithDHash(
                        items = validOriginals,
                        sourceOccurrenceMap = sourceOccurrenceMap,
                        onProgress = { liveList ->
                            _dynamicMediaUrls.update { it + (titleId to liveList) }
                        }
                    )
                } catch (e2: Exception) {
                    if (e2 is CancellationException) throw e2
                    validOriginals
                }
                _dynamicMediaUrls.update { currentMap ->
                    if (!currentMap.containsKey(titleId)) {
                        currentMap + (titleId to dedupedFallback)
                    } else {
                        currentMap
                    }
                }
                _failedMediaTitleIds.update { it + titleId }
            } finally {
                activeScrapeJobs.remove(titleId, coroutineContext[Job])
            }
        }
        activeScrapeJobs[titleId] = job
        return job
    }

    fun clearErr() {
        repository.clearError()
    }

    fun changeGroupState(date: TimeDate) {
        val currentMap = _groupStates.value.toMutableMap()
        currentMap[date] = !(currentMap[date] ?: true)
        _groupStates.value = currentMap
    }

    fun lastTitlesUpdateExists(): Boolean {
        return repository.lastTitlesUpdate.value != 0L
    }

    fun getDateFromUnix(timeUnix: Long, today: LocalDate = LocalDate.now()): TimeDate {
        val fPair = formatUpdateTime(timeUnix, today = today)

        return when (fPair.first) {
            0 -> {
                val instant = Instant.ofEpochMilli(timeUnix)
                val dateTime = LocalDateTime.ofInstant(instant, ZoneId.systemDefault())
                val dateFormatter = DateTimeFormatter.ofPattern("d.M")
                val dateString = dateTime.format(dateFormatter)

                val ints = getStringsFromDate(dateString) ?: intListOf(1, 1)

                TimeDate(
                    number = ints[1],
                    date = ints[0],
                    time = fPair.second
                )
            }
            else -> TimeDate(
                date = fPair.first,
                time = fPair.second
            )
        }
    }

    init {
        viewModelScope.launch {
            var lastExpandSources = expandSources.value
            val cachedMessagesByTitleId = mutableMapOf<Long, Pair<String, List<com.rds.mews.localcore.Message>?>>()

            combine(
                repository.titles.distinctUntilChanged(),
                expandSources,
                _greetingMessages
            ) { titles, expand, greetings ->
                Triple(titles, expand, greetings)
            }.collect { (titleListFromDb, currentExpandSources, greetingList) ->
                val actualTitles = titleListFromDb.filter { it.status == TitleStatus.DEFAULT.statusId }
                val hasHiddenItems = actualTitles.size != titleListFromDb.size

                val currentErr = _errState.value

                if (hasHiddenItems) {
                    if (currentErr == null) {
                        repository.saveLastError(SummarizationResult.Failure(SummarizationErrorType.UNPROCESSED_ITEMS))
                    }
                } else {
                    if (currentErr?.type == SummarizationErrorType.UNPROCESSED_ITEMS) {
                        repository.clearError()
                    }
                }

                val combinedTitles = if (actualTitles.isNotEmpty()) {
                    if (_greetingMessages.value.isNotEmpty()) {
                        _greetingMessages.value = emptyList()
                    }
                    actualTitles
                } else {
                    greetingList + actualTitles
                }
                _titles.value = combinedTitles

                val storylineCandidates = titleListFromDb
                    .filter { it.status == TitleStatus.DEFAULT.statusId || it.status == TitleStatus.ARCHIVED.statusId }
                    .associateBy { it.id }
                val visitedIds = combinedTitles.mapTo(HashSet()) { it.id }
                val storylineExtras = mutableListOf<Title>()
                val pending = ArrayDeque(combinedTitles)
                while (pending.isNotEmpty()) {
                    val current = pending.removeFirst()
                    for (relatedId in listOfNotNull(current.parentId, current.childId)) {
                        if (!visitedIds.add(relatedId)) continue
                        val related = storylineCandidates[relatedId] ?: continue
                        storylineExtras += related
                        pending += related
                    }
                }
                val stateTitles = combinedTitles + storylineExtras
                _allTitlesById.value = stateTitles.associateBy { it.id }

                val activeIds = stateTitles.mapTo(HashSet()) { it.id }
                cachedMessagesByTitleId.keys.retainAll(activeIds)

                val isExpandChanged = lastExpandSources != currentExpandSources
                lastExpandSources = currentExpandSources

                val resolvedMessagesMap = HashMap<Long, List<com.rds.mews.localcore.Message>?>(stateTitles.size)
                for (title in stateTitles) {
                    val cached = cachedMessagesByTitleId[title.id]
                    val messages = if (cached != null && cached.first == title.ids) {
                        cached.second
                    } else {
                        val fetched = if (title.ids.isBlank()) null else repository.getMessages(title.ids)
                        cachedMessagesByTitleId[title.id] = title.ids to fetched
                        fetched
                    }
                    resolvedMessagesMap[title.id] = messages
                }

                _titleCardStates.update { currentStates ->
                    val oldStatesMap = currentStates.associateBy { it.id }

                    stateTitles.map { title ->
                        val oldState = oldStatesMap[title.id]
                        val messages = resolvedMessagesMap[title.id]

                        val newSources = if (messages == null) null else {
                            val groupedMessages = messages.groupBy { it.source }
                            val sourceMessages = mutableListOf<SourceMessages>()

                            groupedMessages.forEach { (source, msgs) ->
                                val sourceState = if (isExpandChanged) {
                                    currentExpandSources
                                } else {
                                    oldState?.sources?.find { it.source == source }?.state ?: currentExpandSources
                                }

                                sourceMessages.add(SourceMessages(source, sourceState, msgs))
                            }
                            sourceMessages.toList()
                        }

                        TitleCardStates(
                            id = title.id,
                            expanded = oldState?.expanded ?: false,
                            read = title.isRead,
                            currentPage = oldState?.currentPage ?: 0,
                            sources = newSources,
                            currentImage = _mediaPages.value[title.id] ?: oldState?.currentImage ?: 0,
                            fullscreenImage = _fullscreenMediaState.value?.titleId == title.id
                        )
                    }.toSet()
                }
            }
        }

        viewModelScope.launch {
            repository.lastError.collect { error ->
                _errState.value = error
            }
        }
    }

    @SuppressLint("EmptySuperCall")
    override fun onCleared() {
        videoPlayerController.release()
        super.onCleared()
    }
}

sealed interface TitlesScrollEvent {
    data object ScrollToTop : TitlesScrollEvent
    data class ScrollToItem(val id: Int, val animated: Boolean = false) : TitlesScrollEvent
}

sealed interface TitlesUiEffect {
    data object RequestNotificationPermission : TitlesUiEffect
    data class CopyToClipboard(val text: String) : TitlesUiEffect
}

class TitlesViewModelFactory(private val application: Application) :
    ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(TitlesViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return TitlesViewModel(application, MewsRepository) as T
        }

        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
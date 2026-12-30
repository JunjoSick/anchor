package dev.junjo.anchor.ui

import android.Manifest
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.junjo.anchor.AppPrefs
import dev.junjo.anchor.Links
import dev.junjo.anchor.QuickAddActivity
import dev.junjo.anchor.R
import dev.junjo.anchor.anchor.AnchorPhase
import dev.junjo.anchor.anchor.AnchorPolicy
import dev.junjo.anchor.anchor.AnchorState
import dev.junjo.anchor.anchor.AnchorThumbnail
import dev.junjo.anchor.anchor.Anchors
import dev.junjo.anchor.calendar.Briefings
import dev.junjo.anchor.calendar.CalendarChangeJobService
import dev.junjo.anchor.calendar.DeviceCalendars
import dev.junjo.anchor.calendar.DeviceEvent
import dev.junjo.anchor.calendar.EventStore
import dev.junjo.anchor.calendar.Schedule
import dev.junjo.anchor.calendar.ScheduleItem
import dev.junjo.anchor.calendar.ScheduleKind
import dev.junjo.anchor.calendar.TomorrowPending
import dev.junjo.anchor.calendar.WakeAlarmStatus
import dev.junjo.anchor.clockTime
import dev.junjo.anchor.data.Checklist
import dev.junjo.anchor.data.Counter
import dev.junjo.anchor.data.CounterStore
import dev.junjo.anchor.data.CounterTransitions
import dev.junjo.anchor.data.NoteStore
import dev.junjo.anchor.data.Reminder
import dev.junjo.anchor.data.ReminderStore
import dev.junjo.anchor.data.Todo
import dev.junjo.anchor.data.TodoStore
import dev.junjo.anchor.data.active
import dev.junjo.anchor.data.activeCounters
import dev.junjo.anchor.data.doneToday
import dev.junjo.anchor.data.lowStockCounters
import dev.junjo.anchor.data.sinceLabel
import dev.junjo.anchor.data.stale
import dev.junjo.anchor.data.today
import dev.junjo.anchor.data.visible
import dev.junjo.anchor.data.whenever
import dev.junjo.anchor.notify.GoalsNotification
import dev.junjo.anchor.notify.Notifications
import dev.junjo.anchor.overlay.FloatingGoals
import dev.junjo.anchor.reminders.Reminders
import dev.junjo.anchor.timer.FocusTimer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Past this many open to-dos, suggest trimming: working memory holds only a handful of things. */
private const val SOFT_LIMIT = 5

/** How many notes show on the main screen before "All notes". */
private const val HOME_NOTES_LIMIT = 3

private val DONE_MESSAGES = listOf("Done ✓", "Nice, that's done", "Ticked off ✓", "One less thing to hold in your head")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HomeScreen(onOpenReminders: () -> Unit = {}, onOpenNotes: () -> Unit = {}) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val todos by TodoStore.todos.collectAsStateWithLifecycle()
    val allCounters by CounterStore.counters.collectAsStateWithLifecycle()
    val allNotes by NoteStore.notes.collectAsStateWithLifecycle()
    val allReminders by ReminderStore.reminders.collectAsStateWithLifecycle()
    val allEvents by EventStore.events.collectAsStateWithLifecycle()
    val hiddenCals by AppPrefs.hiddenCalendarsFlow.collectAsStateWithLifecycle()
    val timer by FocusTimer.state.collectAsStateWithLifecycle()
    val anchor by Anchors.state.collectAsStateWithLifecycle()
    val tomorrowPending by Briefings.tomorrowPending.collectAsStateWithLifecycle()
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var editingTodoId by rememberSaveable { mutableStateOf<String?>(null) }
    var remindTodoId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingNoteId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingReminderId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingEventId by rememberSaveable { mutableStateOf<String?>(null) }
    var counterSheetOpen by rememberSaveable { mutableStateOf(false) }
    var editingCounterId by rememberSaveable { mutableStateOf<String?>(null) }
    var externalAlertTarget by remember { mutableStateOf<DeviceEvent?>(null) }
    var showDone by rememberSaveable { mutableStateOf(false) }
    var showWhenever by rememberSaveable { mutableStateOf(false) }
    var showCounters by rememberSaveable { mutableStateOf(false) }
    var autoExpandedLowCounters by rememberSaveable { mutableStateOf(false) }
    var todayAckSerial by rememberSaveable { mutableIntStateOf(0) }
    // Ephemeral in-memory spoiler peek set (0 disk IO, auto-clears on app-leave / screen-off).
    var revealedIds by remember { mutableStateOf(emptySet<String>()) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // Re-checked each time the app comes back to the front: the day may have changed, or a
    // permission may have been granted in Settings.
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        resumes++
        Notifications.syncGoalsChannelDnd(ctx)
        GoalsNotification.update(ctx)
        FloatingGoals.sync(ctx)
        CalendarChangeJobService.sync(ctx)
        Reminders.restoreNudges(ctx, fireOverdue = true)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        revealedIds = emptySet()
    }
    val zone = remember { ZoneId.systemDefault() }
    val nowTick = rememberNow(active = true, periodMs = 60_000L)
    val today = remember(resumes, nowTick) { today() }
    val todayDate = remember(today) { LocalDate.now(zone) }
    val date = remember(today) { todayDate.format(DateTimeFormatter.ofPattern("EEE d MMM")) }

    var deviceEvents by remember { mutableStateOf<List<DeviceEvent>>(emptyList()) }
    LaunchedEffect(resumes, hiddenCals, today) {
        val fetched = withContext(Dispatchers.IO) {
            DeviceCalendars.queryInstances(ctx, todayDate, todayDate.plusDays(7), zone)
        }
        deviceEvents = fetched
        withContext(Dispatchers.IO) {
            Briefings.evaluateAll(ctx, prefetchedDeviceEvents = fetched)
        }
    }
    LaunchedEffect(nowTick) {
        withContext(Dispatchers.IO) {
            Briefings.evaluateAll(ctx, prefetchedDeviceEvents = deviceEvents.takeIf { it.isNotEmpty() })
        }
    }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        GoalsNotification.update(ctx)
        resumes++
    }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !Notifications.canPost(ctx) && !AppPrefs.askedNotifications(ctx)) {
            AppPrefs.setAskedNotifications(ctx)
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun offerUndo(message: String, undo: () -> Unit) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) undo()
        }
    }

    fun complete(todo: Todo) {
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        val changes = TodoStore.setDone(todo.id, true)
        val summary = CounterTransitions.formatSummary(changes, revealed = true)
        val refillCounter = todo.refillCounterId?.let { CounterStore.findActive(it) }
        if (summary != null) {
            offerUndo("Done · $summary") { TodoStore.setDone(todo.id, false) }
        } else if (refillCounter != null && refillCounter.isLow && refillCounter.refillAmount != null) {
            val amt = refillCounter.refillAmount
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val res = snackbar.showSnackbar(
                    "Done · Add +$amt to ${refillCounter.name}?",
                    actionLabel = "+$amt",
                    duration = SnackbarDuration.Short,
                )
                if (res == SnackbarResult.ActionPerformed) CounterStore.refill(refillCounter.id)
            }
        } else {
            offerUndo(DONE_MESSAGES.random()) { TodoStore.setDone(todo.id, false) }
        }
    }

    fun remove(todo: Todo) {
        TodoStore.delete(todo.id)
        offerUndo("Deleted") { TodoStore.restore(todo.id) }
    }

    // Derived lists are rebuilt only when the data behind them changes, not on every redraw.
    val active = remember(todos) { todos.active() }
    val allWhenever = remember(todos) { todos.whenever() }
    val activeCounters = remember(allCounters) { allCounters.activeCounters() }
    val countersById = remember(activeCounters) { activeCounters.associateBy { it.id } }
    val lowCounters = remember(allCounters) { allCounters.lowStockCounters() }
    LaunchedEffect(lowCounters.isNotEmpty()) {
        if (lowCounters.isNotEmpty() && !autoExpandedLowCounters) {
            showCounters = true
            autoExpandedLowCounters = true
        } else if (lowCounters.isEmpty()) {
            autoExpandedLowCounters = false
        }
    }
    val stale = remember(todos, resumes) { todos.stale() }
    val staleIds = remember(stale) { stale.map { it.id }.toSet() }
    val current = remember(active, staleIds) { active.filterNot { it.id in staleIds } }
    val currentWhenever = remember(allWhenever, staleIds) { allWhenever.filterNot { it.id in staleIds } }
    val nowMs = remember(resumes, nowTick, allEvents, allReminders, deviceEvents) { System.currentTimeMillis() }
    val todaySchedule = remember(todayDate, allEvents, deviceEvents, allReminders, nowMs) {
        Schedule.forDay(
            date = todayDate,
            today = todayDate,
            localEvents = EventStore.active(allEvents),
            deviceEvents = deviceEvents,
            reminders = allReminders,
            zone = zone,
            nowMs = nowMs,
            includeRoutines = true,
        )
    }
    val remainingAllToday = remember(todaySchedule, nowMs) {
        Schedule.remainingToday(todaySchedule, nowMs)
    }
    val remainingToday = remember(remainingAllToday) {
        remainingAllToday.filter { it.kind != ScheduleKind.ROUTINE }
    }
    val remainingRoutinesToday = remember(remainingAllToday) {
        remainingAllToday.filter { it.kind == ScheduleKind.ROUTINE }
    }
    val imminent = remember(todaySchedule, nowMs) { Schedule.imminentItem(todaySchedule, nowMs) }
    val horizon = remember(todaySchedule) { todaySchedule.horizonHeadsUps.take(4) }
    val showMorningBriefing = remember(todayDate, resumes, nowTick, todayAckSerial) {
        Briefings.shouldShowMorningCard(ctx, todayDate, nowMs, zone)
    }
    val done = remember(todos, today) { todos.doneToday() }
    val notes = remember(allNotes) { allNotes.visible() }
    val shownNotes = remember(notes) { notes.take(HOME_NOTES_LIMIT) }

    fun openScheduleItem(item: ScheduleItem) {
        when {
            item.sourceEventId != null -> editingEventId = item.sourceEventId
            item.sourceReminderId != null -> editingReminderId = item.sourceReminderId
            item.externalKey != null -> externalAlertTarget = deviceEvents.firstOrNull { it.externalKey == item.externalKey }
            else -> onOpenReminders()
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val listState = rememberLazyListState()

    // In-app long-press-and-drag manual sorting for active to-dos (commits one write on drop).
    var draggedId by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var dragOrder by remember { mutableStateOf<List<Todo>?>(null) }
    val latestCurrent by rememberUpdatedState(current)
    val displayedCurrent = dragOrder ?: current

    // Dedicated 1-tap Sort mode: O(K)/O(N) forward Tap-to-Rank (1, 2, 3...) + 0ms instant ≡ drag.
    var sortMode by rememberSaveable { mutableStateOf(false) }
    var sortList by remember { mutableStateOf<List<Todo>>(emptyList()) }
    var rankedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var sortTouchedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sortDraggedId by remember { mutableStateOf<String?>(null) }
    var sortDragOffsetY by remember { mutableFloatStateOf(0f) }
    val isSorting by rememberUpdatedState(sortMode)
    val latestSortList by rememberUpdatedState(sortList)
    val latestRankedIds by rememberUpdatedState(rankedIds)
    val density = LocalDensity.current

    fun enterSort() {
        if (current.size <= 1) return
        sortList = current
        rankedIds = emptyList()
        sortTouchedIds = emptySet()
        sortDraggedId = null
        sortDragOffsetY = 0f
        sortMode = true
        scope.launch { listState.scrollToItem(0) }
    }

    fun exitSort() {
        sortMode = false
        sortList = emptyList()
        rankedIds = emptyList()
        sortTouchedIds = emptySet()
        sortDraggedId = null
        sortDragOffsetY = 0f
    }

    LaunchedEffect(sortMode, current) {
        if (!sortMode) return@LaunchedEffect
        if (current.size <= 1) {
            exitSort()
        } else if (sortList.isEmpty()) {
            sortList = current
        } else {
            val currentById = current.associateBy { it.id }
            val kept = sortList.mapNotNull { currentById[it.id] }
            val keptIds = kept.map { it.id }.toSet()
            val added = current.filterNot { it.id in keptIds }
            val synced = kept + added
            if (synced != sortList) sortList = synced
            val validRanked = rankedIds.filter { it in currentById }
            if (validRanked.size != rankedIds.size) rankedIds = validRanked
        }
    }

    BackHandler(enabled = sortMode) { exitSort() }

    val sortFinalOrder = remember(sortList, rankedIds) {
        val picked = rankedIds.toSet()
        rankedIds + sortList.map { it.id }.filterNot { it in picked }
    }
    val currentIds = remember(current) { current.map { it.id } }
    val sortDirty = sortMode && sortFinalOrder != currentIds

    fun applySort() {
        if (!sortMode) return
        val beforeIds = active.map { it.id }
        val finalIds = sortFinalOrder
        val touched = rankedIds.toSet() + sortTouchedIds
        val changed = finalIds != currentIds
        exitSort()
        if (changed) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            TodoStore.reorderAll(finalIds, touched)
            offerUndo("Order updated") { TodoStore.reorderAll(beforeIds) }
        }
    }

    fun checkNormalDragSwap(id: String): Float {
        val local = dragOrder ?: return 0f
        val layout = listState.layoutInfo
        val visible = layout.visibleItemsInfo.mapNotNull { item ->
            val key = item.key as? String ?: return@mapNotNull null
            DragItemLayout(key = key, listIndex = item.index, offset = item.offset, size = item.size)
        }
        val step = computeDragSwap(
            localIds = local.map { it.id },
            draggedId = id,
            dragOffsetY = dragOffsetY,
            visibleItems = visible,
            spacing = layout.mainAxisItemSpacing,
            firstVisibleItemIndex = listState.firstVisibleItemIndex,
        ) ?: return 0f
        val idx = local.indexOfFirst { it.id == id }
        if (idx < 0) return 0f
        val firstIdx = listState.firstVisibleItemIndex
        val firstOff = listState.firstVisibleItemScrollOffset
        dragOrder = local.toMutableList().apply { add(step.targetIndex, removeAt(idx)) }
        dragOffsetY += step.offsetDelta
        if (step.touchesFirstVisible) listState.requestScrollToItem(firstIdx, firstOff)
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        return step.offsetDelta
    }

    fun checkSortSwap(id: String): Float {
        val local = sortList
        val layout = listState.layoutInfo
        val visible = layout.visibleItemsInfo.mapNotNull { item ->
            val key = item.key as? String ?: return@mapNotNull null
            DragItemLayout(key = key, listIndex = item.index, offset = item.offset, size = item.size)
        }
        val step = computeDragSwap(
            localIds = local.map { it.id },
            draggedId = id,
            dragOffsetY = sortDragOffsetY,
            visibleItems = visible,
            spacing = layout.mainAxisItemSpacing,
            firstVisibleItemIndex = listState.firstVisibleItemIndex,
        ) ?: return 0f
        val idx = local.indexOfFirst { it.id == id }
        if (idx < 0) return 0f
        val firstIdx = listState.firstVisibleItemIndex
        val firstOff = listState.firstVisibleItemScrollOffset
        sortList = local.toMutableList().apply { add(step.targetIndex, removeAt(idx)) }
        sortDragOffsetY += step.offsetDelta
        sortTouchedIds = sortTouchedIds + id
        if (step.touchesFirstVisible) listState.requestScrollToItem(firstIdx, firstOff)
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        return step.offsetDelta
    }

    // Frame-synced proportional edge auto-scroll anchored to visible content edges (right below
    // the TopAppBar, never requiring dragging over the bar) with viewport-safe clamping.
    LaunchedEffect(draggedId) {
        val id = draggedId ?: return@LaunchedEffect
        val edgePx = with(density) { 88.dp.toPx() }
        val minSpeedPx = with(density) { 180.dp.toPx() }
        val maxSpeedPx = with(density) { 680.dp.toPx() }
        var lastFrameNanos = 0L
        while (draggedId == id) {
            val frameNanos = withFrameNanos { it }
            val dtSec = if (lastFrameNanos == 0L) 1f / 60f else ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastFrameNanos = frameNanos
            val pendingDelta = checkNormalDragSwap(id)
            val local = dragOrder ?: continue
            val idx = local.indexOfFirst { it.id == id }
            if (idx < 0) continue
            val layout = listState.layoutInfo
            val draggedInfo = layout.visibleItemsInfo.firstOrNull { it.key == id } ?: continue
            val visibleTop = 0f
            val visibleBottom = (layout.viewportEndOffset - layout.afterContentPadding).toFloat()
            val itemTop = draggedInfo.offset + dragOffsetY - pendingDelta
            val itemBottom = itemTop + draggedInfo.size
            val canScrollUp = idx > 0 || draggedInfo.offset < 0
            val canScrollDown = idx < local.lastIndex || (draggedInfo.offset + draggedInfo.size) > visibleBottom
            val speed = computeAutoScrollPxPerSec(
                itemTop = itemTop,
                itemBottom = itemBottom,
                visibleTop = visibleTop,
                visibleBottom = visibleBottom,
                edgePx = edgePx,
                minSpeedPxPerSec = minSpeedPx,
                maxSpeedPxPerSec = maxSpeedPx,
                canScrollUp = canScrollUp,
                canScrollDown = canScrollDown,
            )
            if (speed != 0f) {
                val rawStep = speed * dtSec
                val safeStep = when {
                    rawStep < 0f -> {
                        val room = (layout.viewportEndOffset - draggedInfo.offset - 8).coerceAtLeast(0).toFloat()
                        -minOf(-rawStep, room)
                    }
                    rawStep > 0f -> {
                        val room = (draggedInfo.offset + draggedInfo.size - layout.viewportStartOffset - 8).coerceAtLeast(0).toFloat()
                        minOf(rawStep, room)
                    }
                    else -> 0f
                }
                if (safeStep != 0f) {
                    val consumed = listState.scrollBy(safeStep)
                    if (consumed != 0f) {
                        dragOffsetY += consumed
                        checkNormalDragSwap(id)
                    }
                }
            }
        }
    }

    LaunchedEffect(sortDraggedId) {
        val id = sortDraggedId ?: return@LaunchedEffect
        val edgePx = with(density) { 88.dp.toPx() }
        val minSpeedPx = with(density) { 180.dp.toPx() }
        val maxSpeedPx = with(density) { 680.dp.toPx() }
        var lastFrameNanos = 0L
        while (sortDraggedId == id) {
            val frameNanos = withFrameNanos { it }
            val dtSec = if (lastFrameNanos == 0L) 1f / 60f else ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastFrameNanos = frameNanos
            val pendingDelta = checkSortSwap(id)
            val local = sortList
            val idx = local.indexOfFirst { it.id == id }
            if (idx < 0) continue
            val layout = listState.layoutInfo
            val draggedInfo = layout.visibleItemsInfo.firstOrNull { it.key == id } ?: continue
            val visibleTop = 0f
            val visibleBottom = (layout.viewportEndOffset - layout.afterContentPadding).toFloat()
            val itemTop = draggedInfo.offset + sortDragOffsetY - pendingDelta
            val itemBottom = itemTop + draggedInfo.size
            val canScrollUp = idx > 0 || draggedInfo.offset < 0
            val canScrollDown = idx < local.lastIndex || (draggedInfo.offset + draggedInfo.size) > visibleBottom
            val speed = computeAutoScrollPxPerSec(
                itemTop = itemTop,
                itemBottom = itemBottom,
                visibleTop = visibleTop,
                visibleBottom = visibleBottom,
                edgePx = edgePx,
                minSpeedPxPerSec = minSpeedPx,
                maxSpeedPxPerSec = maxSpeedPx,
                canScrollUp = canScrollUp,
                canScrollDown = canScrollDown,
            )
            if (speed != 0f) {
                val rawStep = speed * dtSec
                val safeStep = when {
                    rawStep < 0f -> {
                        val room = (layout.viewportEndOffset - draggedInfo.offset - 8).coerceAtLeast(0).toFloat()
                        -minOf(-rawStep, room)
                    }
                    rawStep > 0f -> {
                        val room = (draggedInfo.offset + draggedInfo.size - layout.viewportStartOffset - 8).coerceAtLeast(0).toFloat()
                        minOf(rawStep, room)
                    }
                    else -> 0f
                }
                if (safeStep != 0f) {
                    val consumed = listState.scrollBy(safeStep)
                    if (consumed != 0f) {
                        sortDragOffsetY += consumed
                        checkSortSwap(id)
                    }
                }
            }
        }
    }

    // A list keeps its first visible row in place when one is added above it, which would put a
    // timer started from the focus sheet just out of sight. Bring it into view instead.
    LaunchedEffect(timer.isActive) {
        if (timer.isActive && !sortMode) listState.animateScrollToItem(0)
    }
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                navigationIcon = {
                    if (sortMode) {
                        IconButton(onClick = ::exitSort, shapes = IconButtonDefaults.shapes()) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = "Cancel sorting")
                        }
                    }
                },
                title = { Text(if (sortMode) "Sort to-dos" else "To-do") },
                subtitle = {
                    if (sortMode) {
                        Text(
                            when {
                                rankedIds.isNotEmpty() && rankedIds.size == sortList.size -> "All ${sortList.size} ranked · tap Apply"
                                rankedIds.isNotEmpty() -> "${rankedIds.size} picked · unpicked stay below"
                                sortDirty -> "Order changed · tap Apply"
                                else -> "Tap in order (1, 2, 3…) or drag ≡"
                            },
                        )
                    } else {
                        Text(
                            when {
                                active.isEmpty() && done.isEmpty() -> date
                                active.isEmpty() -> "$date · all clear"
                                else -> "$date · ${active.size} to do"
                            },
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onOpenReminders),
                        )
                    }
                },
                actions = {
                    if (sortMode) {
                        if (rankedIds.isNotEmpty()) {
                            TextButton(
                                onClick = { rankedIds = emptyList() },
                                shapes = ButtonDefaults.shapes(),
                            ) { Text("Clear") }
                        }
                        TextButton(
                            onClick = ::applySort,
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(if (sortDirty) "Apply" else "Done") }
                    } else {
                        if (current.size > 1) {
                            IconButton(onClick = ::enterSort, shapes = IconButtonDefaults.shapes()) {
                                Icon(painterResource(R.drawable.ic_sort), contentDescription = "Sort to-dos")
                            }
                        }
                        IconButton(onClick = onOpenReminders, shapes = IconButtonDefaults.shapes()) {
                            Icon(painterResource(R.drawable.ic_calendar), contentDescription = "Schedule & reminders")
                        }
                        IconButton(onClick = { settingsOpen = true }, shapes = IconButtonDefaults.shapes()) {
                            Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings")
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            if (sortMode) {
                ExtendedFloatingActionButton(
                    onClick = ::applySort,
                    icon = { Icon(painterResource(R.drawable.ic_check), contentDescription = null) },
                    text = { Text(if (sortDirty) "Apply" else "Done") },
                )
            } else {
                FloatingActionButton(onClick = { QuickAddActivity.open(ctx, QuickAddActivity.Kind.TODO) }) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = "Add")
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                // Sort mode: 0 ms right-edge ≡ handle drag kept on the LazyColumn itself so
                // rapid scrolling or swapping never disposes the active gesture mid-drag.
                .pointerInput(Unit) {
                    val handleZonePx = 72.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (!isSorting || latestRankedIds.isNotEmpty()) return@awaitEachGesture
                        if (down.position.x < size.width - handleZonePx) return@awaitEachGesture
                        val local = latestSortList
                        if (local.size <= 1) return@awaitEachGesture
                        val ids = local.map { it.id }.toSet()
                        val info = listState.layoutInfo
                        val y = down.position.y.toInt() - info.beforeContentPadding
                        val hit = info.visibleItemsInfo.firstOrNull { item ->
                            item.key is String && item.key in ids && y in item.offset..(item.offset + item.size)
                        } ?: return@awaitEachGesture
                        down.consume()
                        val id = hit.key as String
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        sortDraggedId = id
                        sortDragOffsetY = 0f
                        var lastY = down.position.y
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                val dy = change.position.y - lastY
                                lastY = change.position.y
                                if (dy != 0f && sortDraggedId == id) {
                                    sortDragOffsetY += dy
                                    checkSortSwap(id)
                                }
                                change.consume()
                            }
                        } finally {
                            if (sortDraggedId == id) {
                                sortDraggedId = null
                                sortDragOffsetY = 0f
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { startOffset ->
                            if (isSorting) return@detectDragGesturesAfterLongPress
                            val list = latestCurrent
                            if (list.size <= 1) return@detectDragGesturesAfterLongPress
                            val ids = list.map { it.id }.toSet()
                            val info = listState.layoutInfo
                            val y = startOffset.y.toInt() - info.beforeContentPadding
                            val hit = info.visibleItemsInfo.firstOrNull { item ->
                                item.key is String && item.key in ids && y in item.offset..(item.offset + item.size)
                            } ?: return@detectDragGesturesAfterLongPress
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            draggedId = hit.key as String
                            dragOrder = list
                            dragOffsetY = 0f
                        },
                        onDrag = { change, dragAmount ->
                            val id = draggedId ?: return@detectDragGesturesAfterLongPress
                            change.consume()
                            dragOffsetY += dragAmount.y
                            checkNormalDragSwap(id)
                        },
                        onDragEnd = {
                            val id = draggedId
                            val local = dragOrder
                            draggedId = null
                            dragOffsetY = 0f
                            dragOrder = null
                            if (id != null && local != null && local.map { it.id } != latestCurrent.map { it.id }) {
                                val pos = local.indexOfFirst { it.id == id }
                                if (pos >= 0) {
                                    TodoStore.reorder(
                                        movedId = id,
                                        beforeId = local.getOrNull(pos - 1)?.id,
                                        afterId = local.getOrNull(pos + 1)?.id,
                                    )
                                }
                            }
                        },
                        onDragCancel = {
                            draggedId = null
                            dragOffsetY = 0f
                            dragOrder = null
                        },
                    )
                },
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 32.dp,
            ),
            // Rows in a group sit 2dp apart; sections add their own space around them.
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (sortMode) {
                itemsIndexed(sortList, key = { _, t -> t.id }) { i, todo ->
                    val rankIndex = rankedIds.indexOf(todo.id)
                    val rank = if (rankIndex >= 0) rankIndex + 1 else null
                    val isDragging = todo.id == sortDraggedId
                    val rowModifier = if (isDragging) {
                        Modifier
                            .zIndex(1f)
                            .graphicsLayer {
                                translationY = sortDragOffsetY
                                scaleX = 1.02f
                                scaleY = 1.02f
                            }
                    } else {
                        Modifier.animateItem()
                    }
                    SortTodoRow(
                        todo = todo,
                        rank = rank,
                        showHandle = rankedIds.isEmpty(),
                        refresh = resumes,
                        shape = segmentShape(i, sortList.size),
                        elevated = isDragging,
                        modifier = rowModifier,
                        onTapRank = {
                            val next = if (todo.id in rankedIds) rankedIds - todo.id else rankedIds + todo.id
                            rankedIds = next
                            val haptic = if (next.size == sortList.size) {
                                HapticFeedbackConstants.CONFIRM
                            } else {
                                HapticFeedbackConstants.CLOCK_TICK
                            }
                            view.performHapticFeedback(haptic)
                        },
                    )
                }
                item(key = "fab-space") { Spacer(Modifier.height(80.dp)) }
                return@LazyColumn
            }

            if (timer.isActive) {
                item(key = "timer") { TimerCard(timer, Modifier.animateItem().padding(bottom = 16.dp)) }
            }

            if (anchor.isActive) {
                item(key = "anchor") {
                    AnchorHomeCard(
                        state = anchor,
                        modifier = Modifier.animateItem().padding(bottom = 16.dp),
                        onReturn = { Anchors.returnToTop(ctx) },
                        onDone = { Anchors.doneTop() },
                        onMoveToTodo = { Anchors.moveTopToTodo() },
                    )
                }
            }

            item(key = "setup") {
                SetupCard(
                    refresh = resumes,
                    modifier = Modifier.animateItem(),
                    onWidgetUnsupported = {
                        scope.launch { snackbar.showSnackbar("Long-press your home screen, tap Widgets and find Anchor") }
                    },
                )
            }

            if (stale.isNotEmpty()) {
                item(key = "stale") {
                    StillOnCard(
                        stale,
                        modifier = Modifier.animateItem().padding(bottom = 16.dp),
                        onKeep = { TodoStore.keep(it.id) },
                        onLater = {
                            TodoStore.setLater(it.id, true)
                            offerUndo("Moved to Whenever") { TodoStore.setLater(it.id, false) }
                        },
                        onDrop = { remove(it) },
                        onKeepAll = { TodoStore.keepAll() },
                    )
                }
            }

            val evening = tomorrowPending
            if (evening != null) {
                item(key = "evening-tomorrow") {
                    EveningTomorrowCard(
                        pending = evening,
                        modifier = Modifier.animateItem().padding(bottom = 14.dp),
                        onOpenSchedule = onOpenReminders,
                        onSetAlarm = { h, m, label -> Briefings.openSetWakeAlarm(ctx, h, m, label) },
                        onCheckAlarms = { Briefings.openShowAlarms(ctx) },
                        onPrepTodo = {
                            Briefings.addPrepTodo(ctx)
                            Briefings.acknowledgeTomorrow(ctx, evening.date)
                        },
                        onGotIt = { Briefings.acknowledgeTomorrow(ctx, evening.date) },
                    )
                }
            }

            if (showMorningBriefing) {
                item(key = "morning-today") {
                    MorningTodayCard(
                        todayItems = remainingToday,
                        routineItems = remainingRoutinesToday,
                        openTodoCount = active.size,
                        lowCounters = lowCounters,
                        freeGap = todaySchedule.gaps.firstOrNull()?.let { Schedule.formatGap(it, zone) },
                        horizon = horizon.take(2),
                        modifier = Modifier.animateItem().padding(bottom = 14.dp),
                        onOpenSchedule = onOpenReminders,
                        onGotIt = {
                            Briefings.acknowledgeToday(ctx, todayDate)
                            todayAckSerial++
                        },
                    )
                }
            } else if (evening == null && imminent != null) {
                item(key = "imminent") {
                    ImminentStrip(
                        item = imminent,
                        nowMs = nowMs,
                        modifier = Modifier.animateItem().padding(bottom = 12.dp),
                        onClick = { openScheduleItem(imminent) },
                    )
                }
            }

            if (displayedCurrent.isEmpty() && currentWhenever.isEmpty() && stale.isEmpty() && remainingToday.isEmpty() && horizon.isEmpty() && notes.isEmpty() && activeCounters.isEmpty()) {
                item(key = "empty") { EmptyState(Modifier.animateItem()) }
            }

            itemsIndexed(displayedCurrent, key = { _, t -> t.id }) { i, todo ->
                val isDragging = todo.id == draggedId
                val isRevealed = todo.id in revealedIds
                val rowModifier = if (isDragging) {
                    Modifier
                        .zIndex(1f)
                        .graphicsLayer {
                            translationY = dragOffsetY
                            scaleX = 1.02f
                            scaleY = 1.02f
                        }
                } else {
                    Modifier.animateItem()
                }
                TodoRow(
                    todo = todo,
                    countersById = countersById,
                    revealed = isRevealed,
                    refresh = resumes,
                    shape = segmentShape(i, displayedCurrent.size),
                    elevated = isDragging,
                    modifier = rowModifier,
                    onDone = { complete(todo) },
                    onFocus = { QuickAddActivity.open(ctx, QuickAddActivity.Kind.FOCUS, todo.displayText(revealed = false), todo.id) },
                    onPeekToggle = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        revealedIds = if (isRevealed) revealedIds - todo.id else revealedIds + todo.id
                    },
                    onEdit = { editingTodoId = todo.id },
                    onToggleStep = { stepIdx ->
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        val res = TodoStore.toggleStep(todo.id, stepIdx)
                        if (res?.completedParent == true) {
                            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            val summary = CounterTransitions.formatSummary(res.counterChanges, revealed = true)
                            offerUndo(if (summary != null) "Done · $summary" else DONE_MESSAGES.random()) {
                                TodoStore.restoreSteps(todo.id, res.previousSteps, markActive = true)
                            }
                        }
                    },
                    onToggleCounterSkip = { counterId ->
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        TodoStore.toggleCounterSkip(todo.id, counterId)
                    },
                    onCycleCounterDelta = { counterId, currentDelta ->
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        val next = when {
                            currentDelta == -1 -> -2
                            currentDelta == -2 -> -3
                            currentDelta < -2 -> -1
                            currentDelta == 1 -> 2
                            currentDelta == 2 -> 3
                            else -> 1
                        }
                        TodoStore.setCounterDelta(todo.id, counterId, next)
                    },
                    onRefillCounter = { counterId ->
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        val change = CounterStore.refill(counterId)
                        if (change != null) {
                            offerUndo("Refilled ${change.after.name} → ${change.after.count}") {
                                CounterStore.adjust(counterId, -change.actualDelta, isUndo = true)
                                TodoStore.setDone(todo.id, false)
                            }
                        }
                    },
                )
            }

            if (active.size > SOFT_LIMIT) {
                item(key = "limit") {
                    Text(
                        "That's ${active.size} things for today. Which 3 matter most? Move the rest to Whenever or drop them.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.animateItem().padding(horizontal = 8.dp, vertical = 12.dp),
                    )
                }
            }

            // Quiet "Whenever" tier right below Today (excluded from Bubble, Widget, Lock screen).
            // Surfaces top 2 picks automatically when Today is clear or today has a >= 60m open gap.
            if (currentWhenever.isNotEmpty()) {
                val hasBigGap = todaySchedule.gaps.any { it.durationMinutes >= 60 }
                val autoSuggest = !showWhenever && (displayedCurrent.isEmpty() || hasBigGap)
                item(key = "whenever-header") {
                    SectionHeader(
                        "Whenever · ${currentWhenever.size}",
                        Modifier.animateItem(),
                        expanded = showWhenever,
                        onClick = { showWhenever = !showWhenever },
                    )
                }
                val visibleWhenever = when {
                    showWhenever -> currentWhenever
                    autoSuggest -> currentWhenever.take(2)
                    else -> emptyList()
                }
                if (autoSuggest) {
                    item(key = "whenever-hint") {
                        Text(
                            if (displayedCurrent.isEmpty()) "All clear for today — promote one if you have energy"
                            else "Open gap today — quick picks from Whenever",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.animateItem().padding(start = 10.dp, end = 10.dp, bottom = 6.dp),
                        )
                    }
                }
                itemsIndexed(visibleWhenever, key = { _, t -> "when-${t.id}" }) { i, todo ->
                    val isRevealed = todo.id in revealedIds
                    WheneverRow(
                        todo = todo,
                        revealed = isRevealed,
                        shape = segmentShape(i, visibleWhenever.size),
                        modifier = Modifier.animateItem(),
                        onDone = { complete(todo) },
                        onPromote = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            TodoStore.setLater(todo.id, false)
                            offerUndo("Moved to Today") { TodoStore.setLater(todo.id, true) }
                        },
                        onPeekToggle = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            revealedIds = if (isRevealed) revealedIds - todo.id else revealedIds + todo.id
                        },
                        onEdit = { editingTodoId = todo.id },
                    )
                }
            }

            if (remainingToday.isNotEmpty() || horizon.isNotEmpty()) {
                item(key = "coming-up-header") {
                    Row(Modifier.fillMaxWidth().animateItem(), verticalAlignment = Alignment.CenterVertically) {
                        SectionHeader(
                            if (remainingToday.isNotEmpty()) "Today" else "On the horizon",
                            Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = onOpenReminders,
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.padding(top = 14.dp),
                        ) { Text("Schedule") }
                    }
                }
                if (remainingToday.isNotEmpty()) {
                    itemsIndexed(remainingToday, key = { _, it -> "today-${it.id}" }) { i, item ->
                        HomeScheduleRow(
                            item = item,
                            quieter = false,
                            shape = segmentShape(i, remainingToday.size),
                            modifier = Modifier.animateItem(),
                            onOpen = { openScheduleItem(item) },
                        )
                    }
                    todaySchedule.gaps.firstOrNull()?.let { gap ->
                        item(key = "today-gap") {
                            Text(
                                "Open: ${Schedule.formatGap(gap, zone)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.animateItem().padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                if (horizon.isNotEmpty()) {
                    if (remainingToday.isNotEmpty()) {
                        item(key = "horizon-sub") {
                            SectionHeader("On the horizon", Modifier.animateItem(), topPadding = 10.dp)
                        }
                    }
                    itemsIndexed(horizon, key = { _, it -> "hor-${it.id}" }) { i, item ->
                        HomeScheduleRow(
                            item = item,
                            quieter = true,
                            shape = segmentShape(i, horizon.size),
                            modifier = Modifier.animateItem(),
                            onOpen = { openScheduleItem(item) },
                        )
                    }
                }
            }

            if (activeCounters.isNotEmpty()) {
                val headerLabel = when {
                    lowCounters.isNotEmpty() -> {
                        val first = lowCounters.first()
                        val extra = if (lowCounters.size > 1) " +${lowCounters.size - 1}" else ""
                        "Counters · ${lowCounters.size} low (${first.name} ${first.count}$extra)"
                    }
                    !showCounters -> {
                        val preview = activeCounters.take(2).joinToString(" · ") { "${it.name} ${it.count}" }
                        "Counters · $preview"
                    }
                    else -> "Counters · ${activeCounters.size}"
                }
                item(key = "counters-header") {
                    Row(Modifier.fillMaxWidth().animateItem(), verticalAlignment = Alignment.CenterVertically) {
                        SectionHeader(
                            headerLabel,
                            Modifier.weight(1f),
                            expanded = showCounters,
                            onClick = { showCounters = !showCounters },
                        )
                        if (showCounters) {
                            TextButton(
                                onClick = { editingCounterId = null; counterSheetOpen = true },
                                shapes = ButtonDefaults.shapes(),
                                modifier = Modifier.padding(top = 14.dp),
                            ) { Text("+ Counter") }
                        }
                    }
                }
                if (showCounters) {
                    itemsIndexed(activeCounters, key = { _, c -> "home-counter-${c.id}" }) { i, counter ->
                        CounterRowCard(
                            counter = counter,
                            shape = segmentShape(i, activeCounters.size),
                            modifier = Modifier.animateItem(),
                            onEdit = { editingCounterId = counter.id; counterSheetOpen = true },
                            onAdjust = { delta ->
                                val change = CounterStore.adjust(counter.id, delta) ?: return@CounterRowCard
                                if (change.actualDelta != 0) {
                                    offerUndo("${counter.name}: ${change.before.count} → ${change.after.count}") {
                                        CounterStore.adjust(counter.id, -change.actualDelta, isUndo = true)
                                    }
                                }
                            },
                            onRefill = {
                                val change = CounterStore.refill(counter.id) ?: return@CounterRowCard
                                offerUndo("Refilled ${counter.name} → ${change.after.count}") {
                                    CounterStore.adjust(counter.id, -change.actualDelta, isUndo = true)
                                }
                            },
                        )
                    }
                }
            }

            if (notes.isNotEmpty()) {
                item(key = "notes-header") {
                    Row(
                        Modifier.fillMaxWidth().animateItem(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionHeader("Notes", Modifier.weight(1f))
                        if (notes.size > HOME_NOTES_LIMIT) {
                            TextButton(
                                onClick = onOpenNotes,
                                shapes = ButtonDefaults.shapes(),
                                modifier = Modifier.padding(top = 14.dp),
                            ) { Text("All notes (${notes.size})") }
                        }
                    }
                }
                itemsIndexed(shownNotes, key = { _, n -> n.id }) { i, note ->
                    NoteRow(note, segmentShape(i, shownNotes.size), Modifier.animateItem()) { editingNoteId = note.id }
                }
            }

            if (done.isNotEmpty()) {
                item(key = "done-header") {
                    SectionHeader(
                        "Done today · ${done.size}",
                        Modifier.animateItem(),
                        expanded = showDone,
                        onClick = { showDone = !showDone },
                    )
                }
                if (showDone) {
                    itemsIndexed(done, key = { _, t -> t.id }) { i, todo ->
                        DoneRow(
                            todo,
                            countersById = countersById,
                            shape = segmentShape(i, done.size),
                            modifier = Modifier.animateItem(),
                            onUndo = { TodoStore.setDone(todo.id, false) },
                            onRefundCounter = { counterId ->
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                val change = TodoStore.refundDoneCounter(todo.id, counterId)
                                if (change != null) {
                                    offerUndo("Refunded ${change.after.name} → ${change.after.count} (task still done)") {
                                        CounterStore.adjust(counterId, -change.actualDelta)
                                    }
                                }
                            },
                        )
                    }
                }
            }

            // Room for the + button, so it never covers the last row.
            item(key = "fab-space") { Spacer(Modifier.height(72.dp)) }
        }
    }

    val editingTodo = editingTodoId?.let { id -> todos.firstOrNull { it.id == id && it.isActive } }
    editingTodo?.let { todo ->
        val canPutFirst = !todo.later && active.size > 1 && active.firstOrNull()?.id != todo.id
        fun saveIfChanged(text: String, steps: String?) {
            if (text.trim() != todo.text || steps != todo.steps) TodoStore.updateContent(todo.id, text, steps)
        }
        val extras = buildList {
            if (canPutFirst) {
                add(
                    SheetAction("Put first") { text, steps ->
                        saveIfChanged(text, steps)
                        TodoStore.putFirst(todo.id)
                        editingTodoId = null
                    },
                )
            }
            add(
                SheetAction(if (todo.later) "Move to Today" else "Move to Whenever") { text, steps ->
                    saveIfChanged(text, steps)
                    TodoStore.setLater(todo.id, !todo.later)
                    editingTodoId = null
                    offerUndo(if (todo.later) "Moved to Today" else "Moved to Whenever") {
                        TodoStore.setLater(todo.id, todo.later)
                    }
                },
            )
            add(
                SheetAction("In&Out") { text, steps ->
                    saveIfChanged(text, steps)
                    editingTodoId = null
                    QuickAddActivity.open(ctx, QuickAddActivity.Kind.TRIP, todo.displayText(revealed = false))
                },
            )
            add(
                SheetAction("Save as routine") { text, steps ->
                    saveIfChanged(text, steps)
                    val fresh = TodoStore.find(todo.id) ?: todo
                    val saved = Reminder.onDemand(text, steps, fresh.counters)
                    ReminderStore.save(saved)
                    editingTodoId = null
                    offerUndo("Saved routine “${saved.text}”") { ReminderStore.delete(saved.id) }
                },
            )
        }
        key(todo.id) {
            EditSheet(
                initial = todo.text,
                multiLine = false,
                otherLabel = "Remind me…",
                initialSteps = todo.steps,
                allowSteps = true,
                initialSpoiler = todo.spoiler,
                allowSpoiler = true,
                onSpoilerChange = { TodoStore.setSpoiler(todo.id, it) },
                initialCounters = todo.counters,
                allowCounters = true,
                onCountersChange = { nextCounters ->
                    TodoStore.updateContent(todo.id, todo.text, todo.steps, counters = nextCounters)
                },
                onOther = { text, steps ->
                    saveIfChanged(text, steps)
                    editingTodoId = null
                    remindTodoId = todo.id
                },
                extraActions = extras,
                onDelete = { editingTodoId = null; remove(todo) },
                onClose = { text, steps ->
                    saveIfChanged(text, steps)
                    editingTodoId = null
                },
            )
        }
    }

    val remindTodo = remindTodoId?.let { id -> todos.firstOrNull { it.id == id && it.isActive } }
    remindTodo?.let { todo ->
        key(todo.id) {
            HideAndRemindSheet(
                todo = todo,
                onDismiss = { remindTodoId = null },
                onSaved = { reminder, keepOnList ->
                    remindTodoId = null
                    if (keepOnList) {
                        offerUndo("Reminder set for ${whenText(reminder.startAt)}") {
                            ReminderStore.delete(reminder.id)
                        }
                    } else {
                        TodoStore.delete(todo.id)
                        val timeText = comingUpTimeText(reminder.startAt)
                        val backLabel = if (timeText.startsWith("tomorrow")) "Back $timeText" else "Back at $timeText"
                        offerUndo(backLabel) {
                            TodoStore.restore(todo.id)
                            ReminderStore.delete(reminder.id)
                        }
                    }
                },
            )
        }
    }

    val editingNote = editingNoteId?.let { id -> allNotes.firstOrNull { it.id == id && !it.deleted } }
    editingNote?.let { note ->
        key(note.id) {
            NoteEditorSheet(
                note = note,
                onMakeTodo = { text ->
                    // Save any edit, keep the note intact, and copy it (including checklist steps) onto the list.
                    if (text.trim() != note.text) NoteStore.edit(note.id, text)
                    val split = Checklist.splitForTodo(text)
                    val todo = split?.let { (title, subSteps) -> TodoStore.add(title, steps = subSteps) }
                    editingNoteId = null
                    offerUndo("Added to your list") {
                        todo?.let { TodoStore.delete(it.id) }
                    }
                },
                onDelete = {
                    NoteStore.delete(note.id)
                    editingNoteId = null
                    offerUndo("Note deleted") { NoteStore.restore(note.id) }
                },
                onClose = { text ->
                    if (text.trim() != note.text) NoteStore.edit(note.id, text)
                    editingNoteId = null
                },
            )
        }
    }

    val editingReminder = editingReminderId?.let { id -> allReminders.firstOrNull { it.id == id && !it.deleted } }
    editingReminder?.let { reminder ->
        key(reminder.id) {
            ReminderSheet(initial = reminder, onDismiss = { editingReminderId = null })
        }
    }

    val editingEvent = editingEventId?.let { id -> allEvents.firstOrNull { it.id == id && !it.deleted } }
    editingEvent?.let { event ->
        key(event.id) {
            EventSheet(initial = event, onDismiss = { editingEventId = null })
        }
    }

    if (counterSheetOpen) {
        val editingCounter = editingCounterId?.let { id -> allCounters.firstOrNull { it.id == id && it.isActive } }
        key(editingCounter?.id) {
            CounterSheet(initial = editingCounter, onDismiss = { counterSheetOpen = false })
        }
    }

    externalAlertTarget?.let { ext ->
        key(ext.externalKey) {
            ExternalEventAlertSheet(event = ext, onDismiss = { externalAlertTarget = null })
        }
    }

    if (settingsOpen) {
        ModalBottomSheet(onDismissRequest = { settingsOpen = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
                SettingsSection(
                    refresh = resumes,
                    onShowSetup = { resumes++; settingsOpen = false },
                    onMessage = { msg ->
                        settingsOpen = false
                        scope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(msg)
                        }
                    },
                )
            }
        }
    }
}

/** A quiet heading over a group of rows; with [onClick] it folds the group away. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    expanded: Boolean = true,
    topPadding: Dp = 20.dp,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier
            .padding(top = topPadding, bottom = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.titleSmallEmphasized, color = MaterialTheme.colorScheme.primary)
        if (onClick != null) {
            Icon(
                painterResource(R.drawable.ic_expand_more),
                contentDescription = if (expanded) "Hide" else "Show",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp).rotate(if (expanded) 180f else 0f),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(96.dp)
                .clip(MaterialShapes.Cookie9Sided.toShape())
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(40.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text("Nothing on your list", style = MaterialTheme.typography.titleLargeEmphasized)
        Text(
            "Tap + to add something.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** Tap ○ to tick off, tap text to peek (if private) or edit, long-press and drag to sort, ▶ to focus. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun TodoRow(
    todo: Todo,
    countersById: Map<String, Counter>,
    revealed: Boolean,
    refresh: Int,
    shape: androidx.compose.ui.graphics.Shape,
    elevated: Boolean,
    modifier: Modifier,
    onDone: () -> Unit,
    onFocus: () -> Unit,
    onPeekToggle: () -> Unit,
    onEdit: () -> Unit,
    onToggleStep: (Int) -> Unit,
    onToggleCounterSkip: (String) -> Unit,
    onCycleCounterDelta: (String, Int) -> Unit,
    onRefillCounter: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val masked = todo.isMaskedByDefault && !revealed
    val visibleText = remember(todo.text, todo.spoiler, masked) { todo.displayText(revealed = !masked) }
    val link = remember(visibleText, masked) { if (masked) null else Links.firstUrl(visibleText) }
    val routineLabel = remember(todo.reminderId, todo.firedAt, refresh) {
        if (todo.reminderId != null && todo.firedAt != null) sinceLabel(todo.firedAt) else null
    }
    val items = remember(todo.steps) { todo.checklistItems }
    val progress = remember(todo.steps) { todo.stepsProgress }
    val validLinks = remember(todo.counters, countersById) {
        todo.counters.filter { it.counterId in countersById }
    }
    val refillCounter = todo.refillCounterId?.let { countersById[it] }
    val hasFooter = !masked && (items.isNotEmpty() || validLinks.isNotEmpty() || refillCounter != null)
    Surface(
        shape = shape,
        color = if (elevated) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = if (elevated) 8.dp else 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDone),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_circle),
                        contentDescription = "Mark done",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { if (masked) onPeekToggle() else onEdit() }
                        .padding(
                            start = 4.dp,
                            end = 6.dp,
                            top = if (routineLabel != null || hasFooter) 12.dp else 16.dp,
                            bottom = if (hasFooter) 6.dp else if (routineLabel != null) 12.dp else 16.dp,
                        ),
                ) {
                    LinkableText(
                        visibleText,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (masked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        enabled = !masked,
                    )
                    if (routineLabel != null || (!masked && progress != null) || masked || (!masked && refillCounter != null)) {
                        val overdue = routineLabel?.startsWith("since ") == true
                        val meta = listOfNotNull(
                            routineLabel?.let { "🔁 $it" },
                            if (!masked) progress?.let { "$it done" } else null,
                            if (!masked) refillCounter?.let { "${it.countLabel()} left" } else null,
                            if (masked) "Tap to reveal" else null,
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(
                                meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = when {
                                    !masked && refillCounter?.isLow == true -> MaterialTheme.colorScheme.error
                                    overdue -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
                if (todo.isMaskedByDefault && revealed) {
                    IconButton(onClick = onPeekToggle, shapes = IconButtonDefaults.shapes()) {
                        Icon(
                            painterResource(R.drawable.ic_visibility_off),
                            contentDescription = "Hide again",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (link != null) {
                    IconButton(onClick = { Links.open(ctx, link) }, shapes = IconButtonDefaults.shapes()) {
                        Icon(
                            painterResource(R.drawable.ic_open_in_new),
                            contentDescription = "Open link",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                IconButton(onClick = onFocus, shapes = IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_play), "Focus on this", tint = MaterialTheme.colorScheme.primary)
                }
            }
            if (!masked && validLinks.isNotEmpty()) {
                FlowRow(
                    Modifier.fillMaxWidth().padding(start = 52.dp, end = 14.dp, bottom = if (items.isEmpty()) 10.dp else 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    validLinks.forEach { link ->
                        val c = countersById[link.counterId] ?: return@forEach
                        val skipped = link.skipped
                        val low = !skipped && c.isLow
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = when {
                                skipped -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f)
                                low -> MaterialTheme.colorScheme.errorContainer
                                else -> MaterialTheme.colorScheme.secondaryContainer
                            },
                            contentColor = when {
                                skipped -> MaterialTheme.colorScheme.onSurfaceVariant
                                low -> MaterialTheme.colorScheme.onErrorContainer
                                else -> MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            border = if (skipped) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .combinedClickable(
                                    onClick = { onToggleCounterSkip(link.counterId) },
                                    onLongClick = { onCycleCounterDelta(link.counterId, link.delta) },
                                ),
                        ) {
                            val label = if (skipped) {
                                "${c.displayName(revealed = revealed || !c.spoiler)} · skip"
                            } else {
                                val warn = if (low) " ⚠" else ""
                                "${c.displayName(revealed = revealed || !c.spoiler)} ${c.deltaLabel(link.delta)} · ${c.count}$warn"
                            }
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                textDecoration = if (skipped) TextDecoration.LineThrough else TextDecoration.None,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
            if (!masked && refillCounter != null && refillCounter.refillAmount != null) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 52.dp, end = 14.dp, bottom = if (items.isEmpty()) 10.dp else 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = { onRefillCounter(refillCounter.id) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.heightIn(min = 34.dp),
                    ) {
                        Text("+${refillCounter.refillAmount} Refilled", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (!masked && items.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().padding(start = 46.dp, end = 14.dp, bottom = 10.dp)) {
                    items.forEachIndexed { idx, step ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onToggleStep(idx) }
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painterResource(if (step.checked) R.drawable.ic_check_circle else R.drawable.ic_circle),
                                contentDescription = if (step.checked) "Step done" else "Mark step done",
                                tint = if (step.checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                step.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (step.checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                textDecoration = if (step.checked) TextDecoration.LineThrough else TextDecoration.None,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Quieter row for "Whenever" ("appena hai tempo e modo") items with 1-tap ↑ promote to Today. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WheneverRow(
    todo: Todo,
    revealed: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
    modifier: Modifier,
    onDone: () -> Unit,
    onPromote: () -> Unit,
    onPeekToggle: () -> Unit,
    onEdit: () -> Unit,
) {
    val ctx = LocalContext.current
    val masked = todo.isMaskedByDefault && !revealed
    val visibleText = remember(todo.text, todo.spoiler, masked) { todo.displayText(revealed = !masked) }
    val link = remember(visibleText, masked) { if (masked) null else Links.firstUrl(visibleText) }
    val progress = remember(todo.steps) { todo.stepsProgress }
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDone),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_circle),
                    contentDescription = "Mark done",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { if (masked) onPeekToggle() else onEdit() }
                    .padding(horizontal = 4.dp, vertical = 12.dp),
            ) {
                LinkableText(
                    visibleText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (masked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    enabled = !masked,
                )
                val sub = when {
                    masked -> "Tap to reveal"
                    progress != null -> "$progress steps"
                    else -> null
                }
                if (sub != null) {
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (todo.isMaskedByDefault && revealed) {
                IconButton(onClick = onPeekToggle, shapes = IconButtonDefaults.shapes()) {
                    Icon(
                        painterResource(R.drawable.ic_visibility_off),
                        contentDescription = "Hide again",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (link != null) {
                IconButton(onClick = { Links.open(ctx, link) }, shapes = IconButtonDefaults.shapes()) {
                    Icon(
                        painterResource(R.drawable.ic_open_in_new),
                        contentDescription = "Open link",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            IconButton(onClick = onPromote, shapes = IconButtonDefaults.shapes()) {
                Icon(
                    painterResource(R.drawable.ic_arrow_upward),
                    contentDescription = "Move to Today",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/**
 * Compact priority row shown inside Sort mode:
 * - Tap the row to pick/unpick its rank (1, 2, 3…) in forward order.
 * - While no ranks are picked, grab the right-edge handle (≡) for instant 0 ms drag reordering.
 */
@Composable
private fun SortTodoRow(
    todo: Todo,
    rank: Int?,
    showHandle: Boolean,
    refresh: Int,
    shape: androidx.compose.ui.graphics.Shape,
    elevated: Boolean,
    modifier: Modifier,
    onTapRank: () -> Unit,
) {
    val routineLabel = remember(todo.reminderId, todo.firedAt, refresh) {
        if (todo.reminderId != null && todo.firedAt != null) sinceLabel(todo.firedAt) else null
    }
    val progress = remember(todo.steps) { todo.stepsProgress }
    val meta = remember(routineLabel, progress) {
        listOfNotNull(
            routineLabel?.let { "🔁 $it" },
            progress?.let { "$it steps" },
        ).joinToString(" · ").takeIf { it.isNotEmpty() }
    }

    val containerColor = when {
        elevated -> MaterialTheme.colorScheme.surfaceContainerHigh
        rank != null -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val contentColor = if (rank != null && !elevated) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val subtleColor = if (rank != null && !elevated) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = if (elevated) 8.dp else 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = if (showHandle) 4.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onTapRank)
                    .padding(end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    if (rank != null) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    "$rank",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    } else {
                        Surface(
                            shape = CircleShape,
                            color = androidx.compose.ui.graphics.Color.Transparent,
                            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.size(26.dp),
                        ) {}
                    }
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(
                            start = 4.dp,
                            top = if (meta != null) 11.dp else 15.dp,
                            bottom = if (meta != null) 11.dp else 15.dp,
                        ),
                ) {
                    Text(
                        todo.displayText(revealed = false),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (meta != null) {
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = subtleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (showHandle) {
                Box(
                    Modifier.size(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_drag_handle),
                        contentDescription = "Drag to reorder",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

/** Silent morning Today overview card: sits above To-dos until the user taps Got it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MorningTodayCard(
    todayItems: List<ScheduleItem>,
    routineItems: List<ScheduleItem>,
    openTodoCount: Int,
    lowCounters: List<Counter>,
    freeGap: String?,
    horizon: List<ScheduleItem>,
    modifier: Modifier,
    onOpenSchedule: () -> Unit,
    onGotIt: () -> Unit,
) {
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_calendar), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Morning · Today", style = MaterialTheme.typography.titleLargeEmphasized, modifier = Modifier.weight(1f))
                TextButton(onClick = onOpenSchedule, shapes = ButtonDefaults.shapes()) { Text("Schedule") }
            }
            val shown = if (todayItems.isNotEmpty()) todayItems else routineItems.take(3)
            if (shown.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                shown.take(4).forEach { item ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (item.allDay) "All day" else item.startAt?.let { clockTime(it) }.orEmpty(),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.width(68.dp),
                        )
                        Text(
                            if (item.kind == ScheduleKind.ROUTINE) "🔁 ${item.title}" else item.title,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            } else {
                Text(
                    if (openTodoCount > 0) "No events scheduled · $openTodoCount ${if (openTodoCount == 1) "to-do" else "to-dos"} for today."
                    else "Your day is open — no events or to-dos scheduled yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (freeGap != null) {
                Text(
                    "Open: $freeGap",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (lowCounters.isNotEmpty()) {
                val lowText = lowCounters.joinToString(", ") { "${it.name} (${it.count} left)" }
                Text(
                    "⚠ Low stock: $lowText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (horizon.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                horizon.forEach { h ->
                    Text(
                        "${h.subtitle}: ${h.title}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FilledTonalButton(onClick = onGotIt, shapes = ButtonDefaults.shapes()) { Text("Got it") }
            }
        }
    }
}

/** Evening Tomorrow report card shown on Home so the evening check is always reachable even without the overlay. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EveningTomorrowCard(
    pending: TomorrowPending,
    modifier: Modifier,
    onOpenSchedule: () -> Unit,
    onSetAlarm: (hour: Int, minute: Int, label: String) -> Unit,
    onCheckAlarms: () -> Unit,
    onPrepTodo: () -> Unit,
    onGotIt: () -> Unit,
) {
    val earliest = pending.earliest
    val earliestTime = earliest?.startAt?.let { clockTime(it) }.orEmpty()
    val alarmMissing = pending.wakeAlarm is WakeAlarmStatus.MissingOrLate
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = if (alarmMissing) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = if (alarmMissing) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🌙", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (earliest != null) "Evening · Earliest $earliestTime" else "Evening · Tomorrow",
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onOpenSchedule, shapes = ButtonDefaults.shapes()) { Text("Schedule") }
            }
            if (pending.schedule.items.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                pending.schedule.items.take(4).forEach { item ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (item.allDay) "All day" else item.startAt?.let { clockTime(it) }.orEmpty(),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.width(68.dp),
                        )
                        Text(
                            if (item.kind == ScheduleKind.ROUTINE) "🔁 ${item.title}" else item.title,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (pending.schedule.items.size > 4) {
                    Text(
                        "+${pending.schedule.items.size - 4} more tomorrow",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            } else {
                Text(
                    "Tomorrow is clear — nothing scheduled yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (pending.lowCounters.isNotEmpty()) {
                val lowText = pending.lowCounters.joinToString(", ") { "${it.name} (${it.count} left)" }
                Text(
                    "⚠ Low stock: $lowText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            when (val wake = pending.wakeAlarm) {
                is WakeAlarmStatus.SetBefore -> {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "✓ Morning alarm detected (~${clockTime(wake.triggerMs)})",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onCheckAlarms, shapes = ButtonDefaults.shapes()) { Text("Check") }
                    }
                }
                is WakeAlarmStatus.MaskedByAnchor -> {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Check morning alarm (an Anchor alarm is earlier)",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onCheckAlarms, shapes = ButtonDefaults.shapes()) { Text("Check") }
                    }
                }
                is WakeAlarmStatus.MissingOrLate -> {
                    val suggested = clockTime(wake.suggestedHour, wake.suggestedMinute)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "⚠ No morning alarm before $earliestTime",
                        style = MaterialTheme.typography.titleSmallEmphasized,
                    )
                    Spacer(Modifier.height(6.dp))
                    FilledTonalButton(
                        onClick = { onSetAlarm(wake.suggestedHour, wake.suggestedMinute, earliest?.title ?: "Morning") },
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Set $suggested alarm") }
                }
                null -> Unit
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (earliest != null || pending.schedule.items.isNotEmpty()) {
                    TextButton(onClick = onPrepTodo, shapes = ButtonDefaults.shapes()) { Text("+ Prep to-do") }
                }
                FilledTonalButton(onClick = onGotIt, shapes = ButtonDefaults.shapes()) { Text("Got it") }
            }
        }
    }
}

/** High-salience 1-line strip surfaced above To-dos whenever a timed event starts within 90 min (or is live). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ImminentStrip(
    item: ScheduleItem,
    nowMs: Long,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val start = item.startAt ?: return
    val minsUntil = ((start - nowMs) / 60_000L).toInt()
    val lead = when {
        minsUntil <= 0 -> "Now"
        minsUntil < 60 -> "in ${minsUntil}m"
        else -> "in ${minsUntil / 60}h ${minsUntil % 60}m"
    }
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Row(
            Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_calendar), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                "${clockTime(start)} ${item.title}",
                style = MaterialTheme.typography.titleSmallEmphasized,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(lead, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Unified Today & Horizon rows below active To-dos: visually subordinate to "things to do shortly". */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HomeScheduleRow(
    item: ScheduleItem,
    quieter: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
    modifier: Modifier,
    onOpen: () -> Unit,
) {
    val ctx = LocalContext.current
    val link = remember(item.title) { Links.firstUrl(item.title) }
    val rightLabel = when {
        quieter -> item.subtitle.orEmpty()
        item.allDay -> "All day"
        item.startAt != null -> clockTime(item.startAt)
        else -> item.subtitle.orEmpty()
    }
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.clickable(onClick = onOpen).padding(horizontal = 18.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(
                    when (item.kind) {
                        ScheduleKind.REMINDER_ONCE -> if (item.alarm) R.drawable.ic_bell_ring else R.drawable.ic_bell
                        else -> R.drawable.ic_calendar
                    },
                ),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(12.dp))
            LinkableText(
                item.title,
                style = if (quieter) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                color = if (quieter) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (link != null) {
                IconButton(
                    onClick = { Links.open(ctx, link) },
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_open_in_new),
                        contentDescription = "Open link",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            if (rightLabel.isNotEmpty()) {
                Spacer(Modifier.width(12.dp))
                Text(
                    rightLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun DoneRow(
    todo: Todo,
    countersById: Map<String, Counter>,
    shape: androidx.compose.ui.graphics.Shape,
    modifier: Modifier,
    onUndo: () -> Unit,
    onRefundCounter: (String) -> Unit,
) {
    val appliedLinks = remember(todo.counters, countersById) {
        todo.counters.filter { it.appliedDelta != 0 && it.counterId in countersById }
    }
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onUndo).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(MaterialShapes.Cookie9Sided.toShape())
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        contentDescription = "Done, tap to undo",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    todo.displayText(revealed = false),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textDecoration = TextDecoration.LineThrough,
                )
            }
            if (appliedLinks.isNotEmpty() && !todo.isMaskedByDefault) {
                FlowRow(
                    Modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    appliedLinks.forEach { link ->
                        val c = countersById[link.counterId] ?: return@forEach
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { onRefundCounter(link.counterId) },
                        ) {
                            Text(
                                "${c.displayName(revealed = !c.spoiler)} ${c.deltaLabel(link.appliedDelta)} ↩",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Compact card showing an active Anchor / Checkpoint stack on Home. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AnchorHomeCard(
    state: AnchorState,
    modifier: Modifier,
    onReturn: () -> Unit,
    onDone: () -> Unit,
    onMoveToTodo: () -> Unit,
) {
    val top = state.top ?: return
    val away = state.phase != AnchorPhase.ON_APP
    val now = rememberNow(active = away, periodMs = 60_000L)
    val awayLabel = if (away) AnchorPolicy.formatAwayMinutes(top.leftAt ?: top.createdAt, now) else "active"

    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_anchor), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (state.depth > 1) "Anchored · ${state.depth} layers" else "Anchored · $awayLabel",
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onMoveToTodo, shapes = ButtonDefaults.shapes()) { Text("To-do") }
            }
            Text(
                top.displayTitle,
                style = MaterialTheme.typography.titleLargeEmphasized,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (state.stack.size > 1) {
                Text(
                    state.stack.joinToString(" → ") { it.label },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (top.isImageUri && !top.uri.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                AnchorThumbnail(top.uri, Modifier.fillMaxWidth().height(120.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onReturn, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) {
                    Icon(painterResource(R.drawable.ic_return), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (top.packageName != null || !top.uri.isNullOrBlank()) "Back" else "Done",
                        maxLines = 1,
                    )
                }
                FilledTonalButton(onClick = onDone, shapes = ButtonDefaults.shapes()) {
                    Text("✓ Done")
                }
            }
        }
    }
}

/** Untouched to-dos (3+ days for Today, 14+ days for Whenever) asking for a keep, demote, or drop decision. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StillOnCard(
    todos: List<Todo>,
    modifier: Modifier,
    onKeep: (Todo) -> Unit,
    onLater: (Todo) -> Unit,
    onDrop: (Todo) -> Unit,
    onKeepAll: () -> Unit,
) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
        Column(Modifier.padding(20.dp)) {
            Text("Still on?", style = MaterialTheme.typography.titleLargeEmphasized)
            Text(
                "Keep what still matters. Moving to Whenever or dropping is a decision, not a failure.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            todos.forEach { todo ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        todo.displayText(revealed = false),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { onDrop(todo) }, contentPadding = PaddingValues(horizontal = 8.dp), shapes = ButtonDefaults.shapes()) {
                        Text("Drop")
                    }
                    if (!todo.later) {
                        TextButton(onClick = { onLater(todo) }, contentPadding = PaddingValues(horizontal = 8.dp), shapes = ButtonDefaults.shapes()) {
                            Text("Later")
                        }
                    }
                    TextButton(onClick = { onKeep(todo) }, contentPadding = PaddingValues(horizontal = 8.dp), shapes = ButtonDefaults.shapes()) {
                        Text("Keep")
                    }
                }
            }
            if (todos.size > 1) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    FilledTonalButton(onClick = onKeepAll, shapes = ButtonDefaults.shapes()) { Text("Keep all") }
                }
            }
        }
    }
}

/**
 * "Remind me…" from a to-do: picks when it should come back and hides the to-do until then
 * (moving it down into Coming up) unless "Keep it on my list too" is switched on.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HideAndRemindSheet(
    todo: Todo,
    onDismiss: () -> Unit,
    onSaved: (reminder: Reminder, keepOnList: Boolean) -> Unit,
) {
    var reminderTime by rememberSaveable { mutableStateOf(ReminderTime()) }
    var alarm by rememberSaveable { mutableStateOf(true) }
    var keepOnList by rememberSaveable { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                todo.displayText(revealed = false),
                style = MaterialTheme.typography.titleLargeEmphasized,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(14.dp))
            ReminderTimePicker(reminderTime) { reminderTime = it }
            FormSwitch("Keep it on my list too", keepOnList, "When off, it waits in Coming up until the reminder.") {
                keepOnList = it
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ReminderAlarmToggle(alarm) { alarm = it }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = {
                        val reminder = Reminder.once(todo.text, reminderTime.target(), alarm, steps = todo.steps)
                        ReminderStore.save(reminder)
                        onSaved(reminder, keepOnList)
                    },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Save")
                }
            }
        }
    }
}

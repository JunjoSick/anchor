package dev.junjo.anchor.ui

import android.Manifest
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconToggleButton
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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.junjo.anchor.AppPrefs
import dev.junjo.anchor.QuickAddActivity
import dev.junjo.anchor.R
import dev.junjo.anchor.anchor.AnchorPhase
import dev.junjo.anchor.anchor.AnchorPolicy
import dev.junjo.anchor.anchor.AnchorState
import dev.junjo.anchor.anchor.AnchorThumbnail
import dev.junjo.anchor.anchor.Anchors
import dev.junjo.anchor.clockTime
import dev.junjo.anchor.data.Checklist
import dev.junjo.anchor.data.NoteStore
import dev.junjo.anchor.data.Reminder
import dev.junjo.anchor.data.ReminderStore
import dev.junjo.anchor.data.Todo
import dev.junjo.anchor.data.TodoStore
import dev.junjo.anchor.data.active
import dev.junjo.anchor.data.doneToday
import dev.junjo.anchor.data.sinceLabel
import dev.junjo.anchor.data.stale
import dev.junjo.anchor.data.today
import dev.junjo.anchor.data.visible
import dev.junjo.anchor.notify.GoalsNotification
import dev.junjo.anchor.notify.Notifications
import dev.junjo.anchor.overlay.FloatingGoals
import dev.junjo.anchor.timer.FocusTimer
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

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
    val allNotes by NoteStore.notes.collectAsStateWithLifecycle()
    val allReminders by ReminderStore.reminders.collectAsStateWithLifecycle()
    val timer by FocusTimer.state.collectAsStateWithLifecycle()
    val anchor by Anchors.state.collectAsStateWithLifecycle()
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var editingTodoId by rememberSaveable { mutableStateOf<String?>(null) }
    var remindTodoId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingNoteId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingReminderId by rememberSaveable { mutableStateOf<String?>(null) }
    var showDone by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // Re-checked each time the app comes back to the front: the day may have changed, or a
    // permission may have been granted in Settings.
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        resumes++
        GoalsNotification.update(ctx)
        FloatingGoals.sync(ctx)
    }
    val today = remember(resumes) { today() }
    val date = remember(today) { LocalDate.now().format(DateTimeFormatter.ofPattern("EEE d MMM")) }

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
        TodoStore.setDone(todo.id, true)
        offerUndo(DONE_MESSAGES.random()) { TodoStore.setDone(todo.id, false) }
    }

    fun remove(todo: Todo) {
        TodoStore.delete(todo.id)
        offerUndo("Deleted") { TodoStore.restore(todo.id) }
    }

    // Derived lists are rebuilt only when the data behind them changes, not on every redraw.
    val active = remember(todos) { todos.active() }
    val stale = remember(active, resumes) { active.stale() }
    val staleIds = remember(stale) { stale.map { it.id }.toSet() }
    val current = remember(active, staleIds) { active.filterNot { it.id in staleIds } }
    val comingUp = remember(allReminders, resumes) { ReminderStore.comingUp(allReminders) }
    val done = remember(todos, today) { todos.doneToday() }
    val notes = remember(allNotes) { allNotes.visible() }
    val shownNotes = remember(notes) { notes.take(HOME_NOTES_LIMIT) }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val listState = rememberLazyListState()

    // In-app long-press-and-drag manual sorting for active to-dos (commits one write on drop).
    var draggedId by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var dragOrder by remember { mutableStateOf<List<Todo>?>(null) }
    val latestCurrent by rememberUpdatedState(current)
    val displayedCurrent = dragOrder ?: current

    // A list keeps its first visible row in place when one is added above it, which would put a
    // timer started from the focus sheet just out of sight. Bring it into view instead.
    LaunchedEffect(timer.isActive) {
        if (timer.isActive) listState.animateScrollToItem(0)
    }
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("To-do") },
                subtitle = {
                    Text(
                        when {
                            active.isEmpty() && done.isEmpty() -> date
                            active.isEmpty() -> "$date · all clear"
                            else -> "$date · ${active.size} to do"
                        },
                    )
                },
                actions = {
                    IconButton(onClick = onOpenReminders, shapes = IconButtonDefaults.shapes()) {
                        Icon(painterResource(R.drawable.ic_bell), contentDescription = "Reminders")
                    }
                    IconButton(onClick = { settingsOpen = true }, shapes = IconButtonDefaults.shapes()) {
                        Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings")
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { QuickAddActivity.open(ctx, QuickAddActivity.Kind.TODO) }) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = "Add")
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { startOffset ->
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
                            val local = dragOrder ?: return@detectDragGesturesAfterLongPress
                            change.consume()
                            dragOffsetY += dragAmount.y
                            val layout = listState.layoutInfo
                            val draggedInfo = layout.visibleItemsInfo.firstOrNull { it.key == id }
                                ?: return@detectDragGesturesAfterLongPress
                            val idx = local.indexOfFirst { it.id == id }
                            if (idx < 0) return@detectDragGesturesAfterLongPress
                            val spacing = layout.mainAxisItemSpacing
                            val draggedCenter = draggedInfo.offset + dragOffsetY + draggedInfo.size / 2f

                            val nextIdx = (idx + 1).takeIf { it < local.size }
                            val prevIdx = (idx - 1).takeIf { it >= 0 }
                            val nextInfo = nextIdx?.let { ni -> layout.visibleItemsInfo.firstOrNull { it.key == local[ni].id } }
                            val prevInfo = prevIdx?.let { pi -> layout.visibleItemsInfo.firstOrNull { it.key == local[pi].id } }

                            if (nextInfo != null && draggedCenter > nextInfo.offset + nextInfo.size / 2f) {
                                dragOrder = local.toMutableList().apply { add(nextIdx, removeAt(idx)) }
                                dragOffsetY -= (nextInfo.size + spacing)
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            } else if (prevInfo != null && draggedCenter < prevInfo.offset + prevInfo.size / 2f) {
                                dragOrder = local.toMutableList().apply { add(prevIdx, removeAt(idx)) }
                                dragOffsetY += (prevInfo.size + spacing)
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }

                            // Gentle edge auto-scroll when dragging near viewport top or bottom.
                            val itemTop = draggedInfo.offset + dragOffsetY
                            val itemBottom = itemTop + draggedInfo.size
                            val edge = 96f
                            if (itemBottom > layout.viewportEndOffset - edge) {
                                scope.launch { listState.scrollBy(18f) }
                            } else if (itemTop < layout.viewportStartOffset + edge) {
                                scope.launch { listState.scrollBy(-18f) }
                            }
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
                        onDrop = { remove(it) },
                        onKeepAll = { TodoStore.keepAll() },
                    )
                }
            }

            if (displayedCurrent.isEmpty() && stale.isEmpty() && comingUp.isEmpty() && notes.isEmpty()) {
                item(key = "empty") { EmptyState(Modifier.animateItem()) }
            }

            itemsIndexed(displayedCurrent, key = { _, t -> t.id }) { i, todo ->
                val isDragging = todo.id == draggedId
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
                    refresh = resumes,
                    shape = segmentShape(i, displayedCurrent.size),
                    elevated = isDragging,
                    modifier = rowModifier,
                    onDone = { complete(todo) },
                    onFocus = { QuickAddActivity.open(ctx, QuickAddActivity.Kind.FOCUS, todo.text, todo.id) },
                    onEdit = { editingTodoId = todo.id },
                    onToggleStep = { stepIdx ->
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        val res = TodoStore.toggleStep(todo.id, stepIdx)
                        if (res?.completedParent == true) {
                            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            offerUndo(DONE_MESSAGES.random()) {
                                TodoStore.restoreSteps(todo.id, res.previousSteps, markActive = true)
                            }
                        }
                    },
                )
            }

            if (active.size > SOFT_LIMIT) {
                item(key = "limit") {
                    Text(
                        "That's ${active.size} things to keep in mind. Which 3 matter most? The rest can go.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.animateItem().padding(horizontal = 8.dp, vertical = 12.dp),
                    )
                }
            }

            if (comingUp.isNotEmpty()) {
                item(key = "coming-up-header") { SectionHeader("Coming up", Modifier.animateItem()) }
                itemsIndexed(comingUp, key = { _, r -> "coming-${r.id}" }) { i, r ->
                    ComingUpRow(r, segmentShape(i, comingUp.size), Modifier.animateItem()) {
                        editingReminderId = r.id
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
                            shape = segmentShape(i, done.size),
                            modifier = Modifier.animateItem(),
                            onUndo = { TodoStore.setDone(todo.id, false) },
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
        val canPutFirst = active.size > 1 && active.firstOrNull()?.id != todo.id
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
                SheetAction("In&Out") { text, steps ->
                    saveIfChanged(text, steps)
                    editingTodoId = null
                    QuickAddActivity.open(ctx, QuickAddActivity.Kind.TRIP, text.trim())
                },
            )
            add(
                SheetAction("Save as routine") { text, steps ->
                    saveIfChanged(text, steps)
                    val saved = Reminder.onDemand(text, steps)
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

/** Tap ○ to tick off, tap text to edit, long-press and drag to sort, ▶ to focus. Always expanded on Home. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TodoRow(
    todo: Todo,
    refresh: Int,
    shape: androidx.compose.ui.graphics.Shape,
    elevated: Boolean,
    modifier: Modifier,
    onDone: () -> Unit,
    onFocus: () -> Unit,
    onEdit: () -> Unit,
    onToggleStep: (Int) -> Unit,
) {
    val routineLabel = remember(todo.reminderId, todo.firedAt, refresh) {
        if (todo.reminderId != null && todo.firedAt != null) sinceLabel(todo.firedAt) else null
    }
    val items = remember(todo.steps) { todo.checklistItems }
    val progress = remember(todo.steps) { todo.stepsProgress }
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
                        .clickable(onClick = onEdit)
                        .padding(
                            start = 4.dp,
                            end = 6.dp,
                            top = if (routineLabel != null || items.isNotEmpty()) 12.dp else 16.dp,
                            bottom = if (items.isNotEmpty()) 6.dp else if (routineLabel != null) 12.dp else 16.dp,
                        ),
                ) {
                    Text(todo.text, style = MaterialTheme.typography.bodyLarge)
                    if (routineLabel != null || progress != null) {
                        val overdue = routineLabel?.startsWith("since ") == true
                        val meta = listOfNotNull(
                            routineLabel?.let { "🔁 $it" },
                            progress?.let { "$it done" },
                        ).joinToString(" · ")
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (overdue) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onFocus, shapes = IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_play), "Focus on this", tint = MaterialTheme.colorScheme.primary)
                }
            }
            if (items.isNotEmpty()) {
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

/** One-off reminders due in the next 24 hours: quieter than active to-dos, tap to edit. */
@Composable
private fun ComingUpRow(reminder: Reminder, shape: androidx.compose.ui.graphics.Shape, modifier: Modifier, onOpen: () -> Unit) {
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.clickable(onClick = onOpen).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (reminder.alarm) R.drawable.ic_bell_ring else R.drawable.ic_bell),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                reminder.text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                comingUpTimeText(reminder.startAt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DoneRow(todo: Todo, shape: androidx.compose.ui.graphics.Shape, modifier: Modifier, onUndo: () -> Unit) {
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.clickable(onClick = onUndo).padding(horizontal = 16.dp, vertical = 12.dp),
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
                todo.text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textDecoration = TextDecoration.LineThrough,
            )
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

/** Untouched to-dos (3+ days) asking for a keep-or-drop decision. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StillOnCard(
    todos: List<Todo>,
    modifier: Modifier,
    onKeep: (Todo) -> Unit,
    onDrop: (Todo) -> Unit,
    onKeepAll: () -> Unit,
) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
        Column(Modifier.padding(20.dp)) {
            Text("Still on?", style = MaterialTheme.typography.titleLargeEmphasized)
            Text(
                "Keep what still matters. Dropping one is a decision, not a failure.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            todos.forEach { todo ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(todo.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onDrop(todo) }, shapes = ButtonDefaults.shapes()) { Text("Drop") }
                    TextButton(onClick = { onKeep(todo) }, shapes = ButtonDefaults.shapes()) { Text("Keep") }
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

private val HIDE_REMIND_PRESETS = listOf(10, 30, 60, 120)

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
    var inMinutes by rememberSaveable { mutableIntStateOf(30) }
    var atHour by rememberSaveable { mutableIntStateOf(-1) }
    var atMinute by rememberSaveable { mutableIntStateOf(0) }
    var alarm by rememberSaveable { mutableStateOf(true) }
    var keepOnList by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val now = rememberNow(active = true, periodMs = 15_000L)

    fun targetAt(base: Long = System.currentTimeMillis()): Long =
        if (atHour >= 0) Reminder.nextOccurrence(atHour, atMinute, Instant.ofEpochMilli(base).atZone(ZoneId.systemDefault()))
        else base + inMinutes * 60_000L

    if (picking) {
        RemindWhenDialog(
            initialMinutes = inMinutes,
            initialHour = atHour.takeIf { it >= 0 },
            initialMinute = atMinute,
            defaultToClock = atHour >= 0 || inMinutes in HIDE_REMIND_PRESETS,
            onDismiss = { picking = false },
            onPickClock = { h, m -> atHour = h; atMinute = m; picking = false },
            onPickDuration = { m -> atHour = -1; inMinutes = m; picking = false },
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                todo.text,
                style = MaterialTheme.typography.titleLargeEmphasized,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(14.dp))
            val pickedClockLabel = if (atHour >= 0) {
                LocalTime.of(atHour, atMinute).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
            } else null
            DurationRow(
                HIDE_REMIND_PRESETS,
                inMinutes,
                onSelect = { atHour = -1; inMinutes = it },
                onOther = { picking = true },
                prefix = "In ",
                customLabel = pickedClockLabel,
                otherIcon = R.drawable.ic_schedule,
                otherDescription = "Pick a time",
            )
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth().clickable { keepOnList = !keepOnList }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Keep it on my list too", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Off: hides it until then (it waits under Coming up).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = keepOnList, onCheckedChange = { keepOnList = it })
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconToggleButton(
                    checked = !alarm,
                    onCheckedChange = { muted -> alarm = !muted },
                    shapes = IconButtonDefaults.toggleableShapes(),
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_bell_off),
                        contentDescription = if (alarm) "Silence reminder" else "Ring like an alarm",
                    )
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = {
                        val reminder = Reminder.once(todo.text, targetAt(), alarm, steps = todo.steps)
                        ReminderStore.save(reminder)
                        onSaved(reminder, keepOnList)
                    },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    val target = targetAt(now)
                    val isTomorrow = Instant.ofEpochMilli(target).atZone(ZoneId.systemDefault()).toLocalDate()
                        .isAfter(LocalDate.now(ZoneId.systemDefault()))
                    val whenLabel = if (isTomorrow) "tomorrow ${clockTime(target)}" else "at ${clockTime(target)}"
                    Text(if (alarm) "Ring $whenLabel" else "Remind $whenLabel")
                }
            }
        }
    }
}

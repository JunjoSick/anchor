package dev.junjo.anchor.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.junjo.anchor.AppPrefs
import dev.junjo.anchor.Links
import dev.junjo.anchor.R
import dev.junjo.anchor.calendar.DeviceCalendars
import dev.junjo.anchor.calendar.DeviceEvent
import dev.junjo.anchor.calendar.EventStore
import dev.junjo.anchor.calendar.FreeGap
import dev.junjo.anchor.calendar.Schedule
import dev.junjo.anchor.calendar.ScheduleItem
import dev.junjo.anchor.calendar.ScheduleKind
import dev.junjo.anchor.clockTime
import dev.junjo.anchor.data.Counter
import dev.junjo.anchor.data.CounterStore
import dev.junjo.anchor.data.Reminder
import dev.junjo.anchor.data.ReminderStore
import dev.junjo.anchor.data.TodoStore
import dev.junjo.anchor.data.activeCounters
import dev.junjo.anchor.reminders.Reminders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ScheduleTab { AGENDA, ROUTINES }

private val AGENDA_DAY_FMT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val MONTH_FMT = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val SHORT_MONTH_FMT = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)

/**
 * Unified Schedule screen (evolving RemindersScreen in place):
 * - **Agenda**: compact expandable month/date-jumper strip + chronological upcoming stream
 *   (Anchor events + offline Android Calendar + one-off reminders + free-time gaps; routines
 *   appear on Today/Tomorrow only so future days never drown in wallpaper).
 * - **Routines**: repeating habits/alarms + On-demand reusable checklist templates (`▶`).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RemindersScreen(
    onBack: () -> Unit,
    initialTab: ScheduleTab = ScheduleTab.AGENDA,
) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val allReminders by ReminderStore.reminders.collectAsStateWithLifecycle()
    val allEvents by EventStore.events.collectAsStateWithLifecycle()
    val allCounters by CounterStore.counters.collectAsStateWithLifecycle()
    val externalAlerts by EventStore.externalAlerts.collectAsStateWithLifecycle()
    val hiddenCals by AppPrefs.hiddenCalendarsFlow.collectAsStateWithLifecycle()

    var resumes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumes++ }

    var tab by rememberSaveable { mutableStateOf(initialTab) }
    val zone = remember { ZoneId.systemDefault() }
    val today = remember(resumes) { LocalDate.now(zone) }
    var monthIso by rememberSaveable { mutableStateOf(YearMonth.from(today).toString()) }
    var selectedDateIso by rememberSaveable { mutableStateOf<String?>(null) }
    var monthExpanded by rememberSaveable { mutableStateOf(false) }

    val shownMonth = remember(monthIso) { runCatching { YearMonth.parse(monthIso) }.getOrDefault(YearMonth.from(today)) }
    val selectedDate = remember(selectedDateIso) { selectedDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() } }

    var deviceEvents by remember { mutableStateOf<List<DeviceEvent>>(emptyList()) }
    LaunchedEffect(resumes, shownMonth, hiddenCals) {
        val start = minOf(today, shownMonth.atDay(1))
        val end = maxOf(today.plusDays(35), shownMonth.atEndOfMonth())
        deviceEvents = withContext(Dispatchers.IO) {
            DeviceCalendars.queryInstances(ctx, start, end, zone)
        }
    }

    val visibleReminders = remember(allReminders, resumes) { ReminderStore.visible(allReminders) }
    val routines = remember(visibleReminders, resumes) {
        visibleReminders.filter { !it.once && !it.onDemand }
            .sortedWith(compareBy({ !it.enabled }, { Reminders.next(it) ?: Long.MAX_VALUE }))
    }
    val onDemand = remember(visibleReminders) { visibleReminders.filter { it.onDemand }.sortedBy { it.createdAt } }
    val activeCounters = remember(allCounters) { allCounters.activeCounters() }
    val activeEvents = remember(allEvents) { EventStore.active(allEvents) }
    val alertKeys = remember(externalAlerts) { externalAlerts.map { it.key }.toSet() }

    // The seven-day strip can span two months, even while browsing a different month.
    val busyDates = remember(today, shownMonth, monthExpanded, activeEvents, deviceEvents, visibleReminders) {
        val first = if (monthExpanded) shownMonth.atDay(1) else today
        val last = if (monthExpanded) shownMonth.atEndOfMonth() else today.plusDays(6)
        buildSet {
            for (day in 0L..Schedule.daysBetween(first, last)) {
                val date = first.plusDays(day)
                if (activeEvents.any { Schedule.occursOn(it, date) }) add(date)
            }
            deviceEvents.forEach { if (it.date in first..last) add(it.date) }
            visibleReminders.filter { it.once && it.enabled }.forEach { r ->
                val date = java.time.Instant.ofEpochMilli(r.startAt).atZone(zone).toLocalDate()
                if (date in first..last) add(date)
            }
        }
    }

    var reminderSheetOpen by rememberSaveable { mutableStateOf(false) }
    var editingReminderId by rememberSaveable { mutableStateOf<String?>(null) }
    var eventSheetOpen by rememberSaveable { mutableStateOf(false) }
    var editingEventId by rememberSaveable { mutableStateOf<String?>(null) }
    var counterSheetOpen by rememberSaveable { mutableStateOf(false) }
    var editingCounterId by rememberSaveable { mutableStateOf<String?>(null) }
    var newEventDateIso by rememberSaveable { mutableStateOf(today.toString()) }
    var externalAlertTarget by remember { mutableStateOf<DeviceEvent?>(null) }

    val editingReminder = editingReminderId?.let { id -> allReminders.firstOrNull { it.id == id && !it.deleted } }
    val editingEvent = editingEventId?.let { id -> allEvents.firstOrNull { it.id == id && !it.deleted } }
    val editingCounter = editingCounterId?.let { id -> allCounters.firstOrNull { it.id == id && it.isActive } }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun startRoutine(r: Reminder) {
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        val created = TodoStore.startRoutine(r) ?: return
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(
                "Added “${r.text}” to your list",
                actionLabel = "Undo",
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) TodoStore.delete(created.id)
        }
    }

    fun openScheduleItem(item: ScheduleItem) {
        when {
            item.sourceEventId != null -> {
                editingEventId = item.sourceEventId
                eventSheetOpen = true
            }
            item.sourceReminderId != null -> {
                editingReminderId = item.sourceReminderId
                reminderSheetOpen = true
            }
            item.externalKey != null -> {
                externalAlertTarget = deviceEvents.firstOrNull { it.externalKey == item.externalKey }
            }
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Schedule") },
                subtitle = {
                    Text(
                        if (tab == ScheduleTab.AGENDA) {
                            selectedDate?.format(AGENDA_DAY_FMT) ?: today.format(AGENDA_DAY_FMT)
                        } else {
                            val total = routines.size + onDemand.size
                            if (total == 0) "No routines set" else "$total routines"
                        },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (tab == ScheduleTab.AGENDA) {
                        editingEventId = null
                        newEventDateIso = (selectedDate ?: today).toString()
                        eventSheetOpen = true
                    } else {
                        editingReminderId = null
                        reminderSheetOpen = true
                    }
                },
            ) {
                Icon(
                    painterResource(R.drawable.ic_add),
                    contentDescription = if (tab == ScheduleTab.AGENDA) "New event" else "New routine",
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val nowMs = remember(resumes, allEvents, allReminders, deviceEvents) { System.currentTimeMillis() }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 88.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item(key = "schedule-tabs") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                    SegmentedButton(
                        selected = tab == ScheduleTab.AGENDA,
                        onClick = { tab = ScheduleTab.AGENDA },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                    ) { Text("Agenda") }
                    SegmentedButton(
                        selected = tab == ScheduleTab.ROUTINES,
                        onClick = { tab = ScheduleTab.ROUTINES },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                    ) { Text("Routines") }
                }
            }

            if (tab == ScheduleTab.AGENDA) {
                item(key = "calendar-strip") {
                    CalendarJumperCard(
                        month = shownMonth,
                        today = today,
                        selectedDate = selectedDate,
                        expanded = monthExpanded,
                        busyDates = busyDates,
                        onToggleExpanded = {
                            if (!monthExpanded) monthIso = YearMonth.from(selectedDate ?: today).toString()
                            monthExpanded = !monthExpanded
                        },
                        onPrevMonth = { monthIso = shownMonth.minusMonths(1).toString() },
                        onNextMonth = { monthIso = shownMonth.plusMonths(1).toString() },
                        onPickDate = { picked ->
                            selectedDateIso = if (picked == selectedDate) null else picked.toString()
                        },
                        onClearSelection = {
                            selectedDateIso = null
                            monthIso = YearMonth.from(today).toString()
                        },
                    )
                }

                if (selectedDate != null) {
                    val daySchedule = Schedule.forDay(
                        date = selectedDate,
                        today = today,
                        localEvents = activeEvents,
                        deviceEvents = deviceEvents,
                        reminders = allReminders,
                        zone = zone,
                        nowMs = nowMs,
                    )
                    item(key = "focused-header") {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val rel = when (Schedule.daysBetween(today, selectedDate)) {
                                0L -> "Today · ${selectedDate.format(AGENDA_DAY_FMT)}"
                                1L -> "Tomorrow · ${selectedDate.format(AGENDA_DAY_FMT)}"
                                else -> selectedDate.format(AGENDA_DAY_FMT)
                            }
                            SectionHeader(rel, Modifier.weight(1f), topPadding = 12.dp)
                            TextButton(
                                onClick = {
                                    editingEventId = null
                                    newEventDateIso = selectedDate.toString()
                                    eventSheetOpen = true
                                },
                                shapes = ButtonDefaults.shapes(),
                                modifier = Modifier.padding(top = 8.dp),
                            ) { Text("+ Event") }
                        }
                    }
                    if (daySchedule.items.isEmpty()) {
                        item(key = "focused-empty") {
                            Text(
                                "Day is completely open.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                            )
                        }
                    } else {
                        itemsIndexed(daySchedule.items, key = { _, it -> it.id }) { i, item ->
                            ScheduleItemRow(
                                item = item,
                                hasLocalAlerts = item.externalKey != null && item.externalKey in alertKeys,
                                shape = segmentShape(i, daySchedule.items.size),
                                onClick = { openScheduleItem(item) },
                            )
                        }
                    }
                    if (daySchedule.gaps.isNotEmpty()) {
                        item(key = "focused-gaps") {
                            FreeGapsStrip(daySchedule.gaps, zone)
                        }
                    }
                } else {
                    // Continuous Upcoming Agenda: Today -> Tomorrow -> Next 30 days (anti-noise: no daily routines past Tomorrow).
                    val todaySched = Schedule.forDay(today, today, activeEvents, deviceEvents, allReminders, zone, nowMs, includeRoutines = true)
                    val tomorrow = today.plusDays(1)
                    val tomorrowSched = Schedule.forDay(tomorrow, today, activeEvents, deviceEvents, allReminders, zone, nowMs, includeRoutines = true)

                    item(key = "agenda-today-hdr") { SectionHeader("Today", topPadding = 12.dp) }
                    if (todaySched.items.isEmpty()) {
                        item(key = "agenda-today-empty") {
                            Text(
                                "Nothing else scheduled today.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                    } else {
                        itemsIndexed(todaySched.items, key = { _, it -> "t-${it.id}" }) { i, item ->
                            ScheduleItemRow(
                                item = item,
                                hasLocalAlerts = item.externalKey != null && item.externalKey in alertKeys,
                                shape = segmentShape(i, todaySched.items.size),
                                onClick = { openScheduleItem(item) },
                            )
                        }
                        if (todaySched.gaps.isNotEmpty()) {
                            item(key = "agenda-today-gaps") { FreeGapsStrip(todaySched.gaps, zone) }
                        }
                    }

                    item(key = "agenda-tomorrow-hdr") {
                        SectionHeader("Tomorrow · ${tomorrow.format(AGENDA_DAY_FMT)}", topPadding = 16.dp)
                    }
                    if (tomorrowSched.items.isEmpty()) {
                        item(key = "agenda-tomorrow-empty") {
                            Text(
                                "Tomorrow is clear.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                    } else {
                        itemsIndexed(tomorrowSched.items, key = { _, it -> "tm-${it.id}" }) { i, item ->
                            ScheduleItemRow(
                                item = item,
                                hasLocalAlerts = item.externalKey != null && item.externalKey in alertKeys,
                                shape = segmentShape(i, tomorrowSched.items.size),
                                onClick = { openScheduleItem(item) },
                            )
                        }
                        if (tomorrowSched.gaps.isNotEmpty()) {
                            item(key = "agenda-tomorrow-gaps") { FreeGapsStrip(tomorrowSched.gaps, zone) }
                        }
                    }

                    // Future days (+2..+30): Events + One-off reminders ONLY (zero daily routine flooding!).
                    val futureDays = (2L..30L).mapNotNull { offset ->
                        val d = today.plusDays(offset)
                        val sched = Schedule.forDay(d, today, activeEvents, deviceEvents, allReminders, zone, nowMs, includeRoutines = false)
                        if (sched.items.isEmpty()) null else offset to sched
                    }
                    if (futureDays.isNotEmpty()) {
                        futureDays.forEach { (offset, sched) ->
                            item(key = "fut-hdr-${sched.date}") {
                                SectionHeader("${sched.date.format(AGENDA_DAY_FMT)} · in $offset days", topPadding = 16.dp)
                            }
                            itemsIndexed(sched.items, key = { _, it -> "f-${it.id}" }) { i, item ->
                                ScheduleItemRow(
                                    item = item,
                                    hasLocalAlerts = item.externalKey != null && item.externalKey in alertKeys,
                                    shape = segmentShape(i, sched.items.size),
                                    onClick = { openScheduleItem(item) },
                                )
                            }
                        }
                    }
                }
            } else {
                // Routines tab: repeating schedules + on-demand reusable checklist templates.
                if (routines.isEmpty() && onDemand.isEmpty()) {
                    item(key = "routines-empty") {
                        Text(
                            "Routines repeat on set days or intervals (meds, water, bedtime) — or save reusable Anytime checklists like “Leaving for the night” to launch with ▶.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.animateItem().padding(horizontal = 8.dp, vertical = 12.dp),
                        )
                    }
                }
                if (routines.isNotEmpty()) {
                    item(key = "routines-header") { SectionHeader("Repeating", topPadding = 4.dp) }
                    reminderGroup(
                        reminders = routines,
                        refresh = resumes,
                        onEdit = { editingReminderId = it.id; reminderSheetOpen = true },
                        onStart = ::startRoutine,
                    )
                }
                if (onDemand.isNotEmpty()) {
                    item(key = "ondemand-header") {
                        SectionHeader("On demand", topPadding = if (routines.isEmpty()) 4.dp else 20.dp)
                    }
                    reminderGroup(
                        reminders = onDemand,
                        refresh = resumes,
                        onEdit = { editingReminderId = it.id; reminderSheetOpen = true },
                        onStart = ::startRoutine,
                    )
                }
                item(key = "counters-header") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        SectionHeader(
                            if (activeCounters.isEmpty()) "Counters" else "Counters · ${activeCounters.size}",
                            Modifier.weight(1f),
                            topPadding = if (routines.isEmpty() && onDemand.isEmpty()) 8.dp else 20.dp,
                        )
                        TextButton(
                            onClick = { editingCounterId = null; counterSheetOpen = true },
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.padding(top = 12.dp),
                        ) { Text("+ Counter") }
                    }
                }
                if (activeCounters.isEmpty()) {
                    item(key = "counters-empty") {
                        Text(
                            "Track pill bottles or supplies manually or link them to routines — get reminded when stock drops below your limit.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                } else {
                    itemsIndexed(activeCounters, key = { _, c -> "counter-${c.id}" }) { i, counter ->
                        CounterRowCard(
                            counter = counter,
                            shape = segmentShape(i, activeCounters.size),
                            modifier = Modifier.animateItem(),
                            onEdit = { editingCounterId = counter.id; counterSheetOpen = true },
                            onAdjust = { delta ->
                                val change = CounterStore.adjust(counter.id, delta) ?: return@CounterRowCard
                                if (change.actualDelta != 0) {
                                    scope.launch {
                                        snackbar.currentSnackbarData?.dismiss()
                                        val res = snackbar.showSnackbar(
                                            "${counter.name}: ${change.before.count} → ${change.after.count}",
                                            actionLabel = "Undo",
                                            duration = SnackbarDuration.Short,
                                        )
                                        if (res == SnackbarResult.ActionPerformed) {
                                            CounterStore.adjust(counter.id, -change.actualDelta, isUndo = true)
                                        }
                                    }
                                }
                            },
                            onRefill = {
                                val change = CounterStore.refill(counter.id) ?: return@CounterRowCard
                                scope.launch {
                                    snackbar.currentSnackbarData?.dismiss()
                                    val res = snackbar.showSnackbar(
                                        "Refilled ${counter.name} → ${change.after.count}",
                                        actionLabel = "Undo",
                                        duration = SnackbarDuration.Short,
                                    )
                                    if (res == SnackbarResult.ActionPerformed) {
                                        CounterStore.adjust(counter.id, -change.actualDelta, isUndo = true)
                                    }
                                }
                            },
                        )
                    }
                }
            }
            item(key = "end") { Spacer(Modifier.height(8.dp)) }
        }
    }

    if (reminderSheetOpen) {
        key(editingReminder?.id) {
            ReminderSheet(
                initial = editingReminder,
                startOnRepeat = editingReminder == null && tab == ScheduleTab.ROUTINES,
                onDismiss = { reminderSheetOpen = false },
            )
        }
    }
    if (eventSheetOpen) {
        key(editingEvent?.id, newEventDateIso) {
            EventSheet(
                initial = editingEvent,
                initialDate = runCatching { LocalDate.parse(newEventDateIso) }.getOrDefault(today),
                onDismiss = { eventSheetOpen = false },
            )
        }
    }
    if (counterSheetOpen) {
        key(editingCounter?.id) {
            CounterSheet(
                initial = editingCounter,
                onDismiss = { counterSheetOpen = false },
            )
        }
    }
    externalAlertTarget?.let { ext ->
        key(ext.externalKey) {
            ExternalEventAlertSheet(event = ext, onDismiss = { externalAlertTarget = null })
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CalendarJumperCard(
    month: YearMonth,
    today: LocalDate,
    selectedDate: LocalDate?,
    expanded: Boolean,
    busyDates: Set<LocalDate>,
    onToggleExpanded: () -> Unit,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onPickDate: (LocalDate) -> Unit,
    onClearSelection: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onToggleExpanded,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    val displayed = if (expanded) month else YearMonth.from(today)
                    val fullMonth = displayed.format(MONTH_FMT)
                    val style = MaterialTheme.typography.titleMediumEmphasized
                    val measurer = rememberTextMeasurer()
                    BoxWithConstraints(Modifier.weight(1f)) {
                        val fits = measurer.measure(fullMonth, style).size.width <= constraints.maxWidth
                        Text(
                            if (fits) fullMonth else displayed.format(SHORT_MONTH_FMT),
                            style = style,
                            modifier = Modifier.semantics { contentDescription = fullMonth },
                        )
                    }
                    if (!expanded) Text("Month")
                    Icon(
                        painterResource(R.drawable.ic_expand_more),
                        contentDescription = if (expanded) "Show next 7 days" else "Show month",
                        modifier = Modifier.rotate(if (expanded) 180f else 0f),
                    )
                }
                if (selectedDate != null) {
                    TextButton(
                        onClick = onClearSelection,
                        shapes = ButtonDefaults.shapes(),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) { Text("All days") }
                }
                if (expanded) {
                    IconButton(onClick = onPrevMonth, shapes = IconButtonDefaults.shapes()) {
                        Icon(painterResource(R.drawable.ic_chevron), contentDescription = "Previous month", modifier = Modifier.size(18.dp).rotate(180f))
                    }
                    IconButton(onClick = onNextMonth, shapes = IconButtonDefaults.shapes()) {
                        Icon(painterResource(R.drawable.ic_chevron), contentDescription = "Next month", modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Compact 7-day horizon strip when collapsed, or full month grid when expanded.
            if (!expanded) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (offset in 0L..6L) {
                        val d = today.plusDays(offset)
                        DayCell(
                            date = d,
                            showDow = true,
                            isToday = d == today,
                            isSelected = d == selectedDate,
                            hasDot = d in busyDates,
                            onClick = { onPickDate(d) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                    listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su").forEach { dow ->
                        Text(
                            dow,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                val firstDay = month.atDay(1)
                val leadingEmpty = (firstDay.dayOfWeek.value - DayOfWeek.MONDAY.value)
                val totalDays = month.lengthOfMonth()
                val rows = (leadingEmpty + totalDays + 6) / 7
                for (r in 0 until rows) {
                    Row(Modifier.fillMaxWidth()) {
                        for (c in 0 until 7) {
                            val dayNum = r * 7 + c - leadingEmpty + 1
                            if (dayNum in 1..totalDays) {
                                val d = month.atDay(dayNum)
                                DayCell(
                                    date = d,
                                    showDow = false,
                                    isToday = d == today,
                                    isSelected = d == selectedDate,
                                    hasDot = d in busyDates,
                                    onClick = { onPickDate(d) },
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                Spacer(Modifier.weight(1f).height(40.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    showDow: Boolean,
    isToday: Boolean,
    isSelected: Boolean,
    hasDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = when {
        isSelected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val fg = when {
        isSelected -> MaterialTheme.colorScheme.onPrimary
        isToday -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .then(if (isToday && !isSelected) Modifier.border(1.dp, fg, RoundedCornerShape(14.dp)) else Modifier)
            .semantics {
                selected = isSelected
                contentDescription = buildString {
                    if (isToday) append("Today, ")
                    append(date.format(AGENDA_DAY_FMT))
                    if (hasDot) append(", has events or reminders")
                }
            }
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (showDow) {
            Text(
                date.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.labelSmall,
                color = fg.copy(alpha = 0.78f),
            )
        }
        Text("${date.dayOfMonth}", style = MaterialTheme.typography.labelLarge, color = fg)
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(if (hasDot) (if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary) else androidx.compose.ui.graphics.Color.Transparent),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ScheduleItemRow(
    item: ScheduleItem,
    hasLocalAlerts: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
    onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    val link = remember(item.title) { Links.firstUrl(item.title) }
    val zone = ZoneId.systemDefault()
    val timeLabel = when {
        item.allDay -> "All day"
        item.startAt != null && item.endAt != null -> {
            val startDate = java.time.Instant.ofEpochMilli(item.startAt).atZone(zone).toLocalDate()
            val endDate = java.time.Instant.ofEpochMilli(item.endAt).atZone(zone).toLocalDate()
            val suffix = if (endDate.isAfter(startDate)) " (+1d)" else ""
            "${clockTime(item.startAt)}–${clockTime(item.endAt)}$suffix"
        }
        item.startAt != null -> clockTime(item.startAt)
        else -> ""
    }
    val quiet = item.kind == ScheduleKind.ROUTINE
    Surface(
        shape = shape,
        color = if (quiet) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(
                    when (item.kind) {
                        ScheduleKind.EVENT, ScheduleKind.DEVICE_EVENT -> R.drawable.ic_calendar
                        ScheduleKind.REMINDER_ONCE -> if (item.alarm) R.drawable.ic_bell_ring else R.drawable.ic_bell
                        ScheduleKind.ROUTINE -> R.drawable.ic_schedule
                        ScheduleKind.ADVANCE_HEADSUP -> R.drawable.ic_calendar
                    },
                ),
                contentDescription = null,
                tint = if (quiet) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                LinkableText(
                    item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = buildList {
                    if (!item.subtitle.isNullOrBlank()) add(item.subtitle)
                    if (hasLocalAlerts) add("🔔 Anchor alerts")
                }.joinToString(" · ")
                if (sub.isNotEmpty()) {
                    Text(
                        sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (link != null) {
                IconButton(
                    onClick = { Links.open(ctx, link) },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_open_in_new),
                        contentDescription = "Open link",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (timeLabel.isNotEmpty()) {
                Spacer(Modifier.width(10.dp))
                Text(
                    timeLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun FreeGapsStrip(gaps: List<FreeGap>, zone: ZoneId) {
    val summary = gaps.take(2).joinToString("  ·  ") { Schedule.formatGap(it, zone) }
    Text(
        "Open: $summary",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

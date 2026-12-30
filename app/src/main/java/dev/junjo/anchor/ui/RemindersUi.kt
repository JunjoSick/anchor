package dev.junjo.anchor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.junjo.anchor.CLOCK_24H
import dev.junjo.anchor.Links
import dev.junjo.anchor.R
import dev.junjo.anchor.clockTime
import dev.junjo.anchor.data.Checklist
import dev.junjo.anchor.data.CounterLink
import dev.junjo.anchor.data.Reminder
import dev.junjo.anchor.data.ReminderStore
import dev.junjo.anchor.reminders.Reminders
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class ScheduleMode(val label: String) {
    ONCE("Once"), DAYS("Days"), EVERY("Interval"), ANYTIME("Anytime")
}

/** Renders one section of reminders (Once, Routines, or On demand). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun LazyListScope.reminderGroup(
    reminders: List<Reminder>,
    refresh: Int = 0,
    onEdit: (Reminder) -> Unit,
    onStart: ((Reminder) -> Unit)? = null,
) {
    itemsIndexed(reminders, key = { _, r -> "reminder-${r.id}" }) { i, r ->
        ReminderRow(
            r,
            segmentShape(i, reminders.size),
            refresh,
            Modifier.animateItem(),
            onEdit = { onEdit(r) },
            onStart = if (onStart != null && (r.onDemand || r.hasSteps)) { { onStart(r) } } else null,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReminderRow(
    r: Reminder,
    shape: androidx.compose.ui.graphics.Shape,
    refresh: Int,
    modifier: Modifier,
    onEdit: () -> Unit,
    onStart: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val link = remember(r.text) { Links.firstUrl(r.text) }
    val dim = if (r.enabled || r.onDemand) 1f else 0.5f
    val subtitle = remember(r, refresh) {
        val base = when {
            r.onDemand -> "On demand"
            r.once -> whenText(r.startAt)
            else -> {
                val next = Reminders.next(r)?.let { "Next ${whenText(it)}" } ?: r.timeText
                "$next · ${r.daysText}"
            }
        }
        val count = r.stepCount
        val withSteps = if (count > 0) "$base · $count ${if (count == 1) "step" else "steps"}" else base
        val cCount = r.counters.size
        val withCounters = if (cCount > 0) "$withSteps · $cCount ${if (cCount == 1) "counter" else "counters"}" else withSteps
        val withPin = if (r.addAsGoal && r.pinPill && !r.onDemand) "$withCounters · pinned" else withCounters
        if (r.addAsGoal && r.nudgeMinutes > 0 && !r.onDemand) "$withPin · nudge ${shortDuration(r.nudgeMinutes)}" else withPin
    }
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.clickable(onClick = onEdit).padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinkableText(
                        r.text,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = dim),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (r.alarm && !r.onDemand) {
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            painterResource(R.drawable.ic_bell_ring),
                            contentDescription = "Rings like an alarm",
                            tint = MaterialTheme.colorScheme.tertiary.copy(alpha = dim),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = dim),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (link != null) {
                IconButton(
                    onClick = { Links.open(ctx, link) },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_open_in_new),
                        contentDescription = "Open link",
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = dim),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (onStart != null) {
                FilledTonalIconButton(onClick = onStart, shapes = IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_play), contentDescription = "Put on list now")
                }
            }
            if (r.once) {
                TextButton(onClick = { ReminderStore.delete(r.id) }, shapes = ButtonDefaults.shapes()) { Text("Cancel") }
            } else if (!r.onDemand) {
                if (onStart != null) Spacer(Modifier.width(4.dp))
                Switch(checked = r.enabled, onCheckedChange = { ReminderStore.save(r.copy(enabled = it)) })
            }
        }
    }
}

/**
 * One sheet for creating or editing any reminder or reusable routine: Once, Days, Interval, or Anytime.
 * [initial] is null for a new reminder; [initialText] optionally prefills the name.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ReminderSheet(
    initial: Reminder?,
    onDismiss: () -> Unit,
    initialText: String = "",
    startOnRepeat: Boolean = false,
    initialTime: ReminderTime? = null,
    initialAlarm: Boolean? = null,
    onSaved: () -> Unit = onDismiss,
) {
    val ctx = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val initialMode = when {
        initial == null -> if (startOnRepeat) ScheduleMode.DAYS else ScheduleMode.ONCE
        initial.onDemand -> ScheduleMode.ANYTIME
        initial.once -> ScheduleMode.ONCE
        initial.repeatsByInterval -> ScheduleMode.EVERY
        else -> ScheduleMode.DAYS
    }
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    var text by rememberSaveable { mutableStateOf(initial?.text ?: initialText) }
    var days by rememberSaveable {
        mutableIntStateOf(initial?.takeIf { !it.once && !it.onDemand && !it.repeatsByInterval }?.days ?: Reminder.ALL_DAYS)
    }
    var addAsGoal by rememberSaveable { mutableStateOf(initial?.addAsGoal ?: true) }
    var pinPill by rememberSaveable { mutableStateOf(initial?.pinPill ?: false) }
    var nudgeMinutes by rememberSaveable { mutableIntStateOf(initial?.nudgeMinutes ?: 0) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    var keyboardTimeInput by rememberSaveable { mutableStateOf(false) }
    // Per-day time overrides (only for DAYS mode): day -> minutes since midnight.
    var dayTimes by rememberSaveable(initial?.id) { mutableStateOf(initial?.dayTimes.orEmpty()) }
    // When non-null, shows a compact TimePicker dialog for editing/creating an override time group.
    // Pair(oldMinutesOrNull, targetDaysMask).
    var editingOverride by rememberSaveable { mutableStateOf<Pair<Int?, Int>?>(null) }
    // New one-offs ring by default; new routines default quiet; existing reminders keep their setting.
    var alarm by rememberSaveable { mutableStateOf(initial?.alarm ?: initialAlarm ?: (initialMode == ScheduleMode.ONCE)) }
    var everyDays by rememberSaveable {
        mutableIntStateOf(initial?.takeIf { it.repeatsByInterval }?.let { it.everyMinutes / Reminder.DAY_MINUTES } ?: 2)
    }
    var everyHours by rememberSaveable {
        mutableIntStateOf(initial?.takeIf { it.repeatsByInterval }?.let { (it.everyMinutes % Reminder.DAY_MINUTES) / 60 } ?: 0)
    }
    var stepsOn by rememberSaveable { mutableStateOf(!initial?.steps.isNullOrBlank() || initialMode == ScheduleMode.ANYTIME) }
    var steps by rememberSaveable { mutableStateOf(initial?.steps.orEmpty()) }
    var pendingStep by rememberSaveable { mutableStateOf("") }
    var counterLinks by remember(initial?.id) { mutableStateOf(initial?.counters.orEmpty()) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }

    var pickedTime by rememberSaveable {
        val savedTime = initial?.takeUnless { it.onDemand }?.let {
            val clock = if (it.once) Instant.ofEpochMilli(it.startAt).atZone(ZoneId.systemDefault()).toLocalTime()
                else LocalTime.of(it.hour, it.minute)
            ReminderTime(clock = clock)
        }
        mutableStateOf(savedTime ?: initialTime)
    }
    val reminderTime = pickedTime ?: ReminderTime()
    // A delay keeps moving in Once. Freeze its clock time on entering Days or Interval.
    val time = rememberSaveable(pickedTime, mode == ScheduleMode.ONCE) {
        pickedTime?.let { it.clock ?: it.localTarget().toLocalTime() }
            ?: LocalTime.now().plusHours(1).withMinute(0)
    }
    if (pickingTime) {
        val picker = rememberTimePickerState(time.hour, time.minute, true)
        ClockTimeDialog(
            title = if (mode == ScheduleMode.DAYS) "Reminder time" else "Starting at",
            state = picker,
            initialKeyboardMode = keyboardTimeInput,
            onDismiss = { pickingTime = false },
            onConfirm = {
                pickedTime = reminderTime.copy(clock = LocalTime.of(picker.hour, picker.minute))
                pickingTime = false
            },
        )
    }

    fun resolvedSteps(): String? {
        if (!stepsOn && mode != ScheduleMode.ANYTIME) return null
        val lines = Checklist.parse(steps)
        val combined = if (pendingStep.isNotBlank()) Checklist.addItem(lines, pendingStep) else lines
        return Checklist.resetAll(Checklist.format(combined))
    }

    val everyMinutes = if (mode == ScheduleMode.EVERY) everyDays * Reminder.DAY_MINUTES + everyHours * 60 else 0
    val canSave = text.isNotBlank() && when (mode) {
        ScheduleMode.ONCE -> true
        ScheduleMode.DAYS -> days != 0
        ScheduleMode.EVERY -> everyMinutes > 0
        ScheduleMode.ANYTIME -> true
    }

    /** The reminder as it would be saved now. */
    fun draft(base: Long = System.currentTimeMillis()): Reminder {
        val cleanSteps = resolvedSteps()
        val cleanCounters = if (mode == ScheduleMode.ANYTIME || addAsGoal) counterLinks.map { it.fresh() } else emptyList()
        if (mode == ScheduleMode.ANYTIME) {
            val baseReminder = initial ?: Reminder.onDemand(text, cleanSteps, cleanCounters)
            return baseReminder.copy(
                text = text,
                days = 0,
                enabled = true,
                addAsGoal = true,
                alarm = false,
                everyMinutes = 0,
                startAt = 0,
                once = false,
                steps = cleanSteps,
                onDemand = true,
                counters = cleanCounters,
            )
        }
        if (mode == ScheduleMode.ONCE) {
            val target = reminderTime.target(base)
            val zdt = Instant.ofEpochMilli(target).atZone(ZoneId.systemDefault())
            val baseReminder = initial ?: Reminder.once(text, target, alarm, cleanSteps, cleanCounters)
            return baseReminder.copy(
                text = text,
                hour = zdt.hour,
                minute = zdt.minute,
                days = 0,
                enabled = true,
                addAsGoal = addAsGoal,
                alarm = alarm,
                everyMinutes = 0,
                startAt = target,
                once = true,
                steps = cleanSteps,
                onDemand = false,
                nudgeMinutes = if (addAsGoal) nudgeMinutes else 0,
                pinPill = if (addAsGoal) pinPill else false,
                dayTimes = emptyMap(),
                counters = cleanCounters,
            )
        }
        val (normH, normM, normDayTimes) = if (mode == ScheduleMode.DAYS) {
            Reminder.normalizeDayTimes(time.hour, time.minute, days, dayTimes)
        } else Triple(time.hour, time.minute, emptyMap())
        val baseReminder = initial ?: Reminder.new(text, normH, normM, days, addAsGoal, cleanSteps, cleanCounters)
        val sameCycle = initial != null && !initial.once && !initial.onDemand && initial.everyMinutes == everyMinutes &&
            initial.hour == normH && initial.minute == normM
        return baseReminder.copy(
            text = text,
            hour = normH,
            minute = normM,
            days = if (mode == ScheduleMode.DAYS) days else 0,
            addAsGoal = addAsGoal,
            enabled = initial?.enabled ?: true,
            alarm = alarm,
            everyMinutes = everyMinutes,
            startAt = when {
                everyMinutes == 0 -> 0
                sameCycle -> initial.startAt
                else -> Reminder.intervalStart(normH, normM, everyMinutes)
            },
            once = false,
            steps = cleanSteps,
            onDemand = false,
            nudgeMinutes = if (addAsGoal) nudgeMinutes else 0,
            pinPill = if (addAsGoal) pinPill else false,
            dayTimes = normDayTimes,
            counters = cleanCounters,
        )
    }

    editingOverride?.let { (oldMins, targetMask) ->
        val baseMins = time.hour * 60 + time.minute
        val initMins = oldMins ?: ((baseMins + 120) % Reminder.DAY_MINUTES)
        val overridePicker = rememberTimePickerState(
            initialHour = initMins / 60,
            initialMinute = initMins % 60,
            is24Hour = true,
        )
        ClockTimeDialog(
            title = if (oldMins == null) "Other time" else "Change time",
            state = overridePicker,
            onDismiss = { editingOverride = null },
            onConfirm = {
                val pickedMins = overridePicker.hour * 60 + overridePicker.minute
                val next = dayTimes.toMutableMap()
                // Remove old group entries if editing an existing group.
                if (oldMins != null) {
                    dayTimes.filterValues { it == oldMins }.keys.forEach { next.remove(it) }
                }
                DayOfWeek.entries.forEach { dow ->
                    if (targetMask and (1 shl (dow.value - 1)) != 0) {
                        if (pickedMins == baseMins) next.remove(dow) else next[dow] = pickedMins
                    }
                }
                dayTimes = next
                editingOverride = null
            },
        )
    }

    if (confirmingDelete && initial != null) {
        val isRoutine = !initial.once
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text(if (isRoutine) "Delete routine?" else "Delete reminder?") },
            text = {
                Text(
                    if (isRoutine) "Remove “${initial.text}” from your routines?"
                    else "Remove “${initial.text}”?",
                )
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }, shapes = ButtonDefaults.shapes()) {
                    Text("Cancel")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        ReminderStore.delete(initial.id)
                        onDismiss()
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 8.dp),
        ) {
            Text(
                if (initial == null) "New reminder" else "Edit reminder",
                style = MaterialTheme.typography.headlineSmallEmphasized,
            )
            Spacer(Modifier.height(16.dp))
            val titleLink = remember(text) { Links.firstUrl(text) }
            TextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(if (mode == ScheduleMode.ANYTIME) "e.g. Leaving for the night" else "What to do, e.g. Take meds") },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                trailingIcon = if (titleLink != null) {
                    {
                        IconButton(
                            onClick = { Links.open(ctx, titleLink) },
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_open_in_new),
                                contentDescription = "Open link",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                } else null,
            )
            Spacer(Modifier.height(16.dp))
            ChoiceRow(ScheduleMode.entries, mode, { it.label }) {
                mode = it
                if (it == ScheduleMode.ANYTIME) stepsOn = true
            }
            Spacer(Modifier.height(12.dp))

            if (mode == ScheduleMode.EVERY) {
                Stepper("Every", everyDays, if (everyDays == 1) "day" else "days", 0..60) { everyDays = it }
                Stepper("and", everyHours, if (everyHours == 1) "hour" else "hours", 0..23) { everyHours = it }
                Spacer(Modifier.height(8.dp))
            }
            if (mode == ScheduleMode.DAYS || mode == ScheduleMode.EVERY) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    PickerField(
                        if (mode == ScheduleMode.DAYS) "Reminder time" else "Starting at",
                        time.format(CLOCK_24H),
                        R.drawable.ic_schedule,
                        onClick = { keyboardTimeInput = false; pickingTime = true },
                        modifier = Modifier.weight(1f),
                    )
                    TimePickerModeToggle(keyboardMode = false) { keyboardTimeInput = true; pickingTime = true }
                }
            }

            when (mode) {
                ScheduleMode.ONCE -> ReminderTimePicker(reminderTime) { pickedTime = it }
                ScheduleMode.EVERY -> if (everyMinutes == 0) {
                    Text("Choose at least one hour.", color = MaterialTheme.colorScheme.error)
                }
                ScheduleMode.DAYS -> {
                    Text("Repeat on", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                    fun selectDays(next: Int) {
                        days = next
                        dayTimes = dayTimes.filterKeys { next and (1 shl (it.value - 1)) != 0 }
                    }
                    DayPicker(days, onChange = ::selectDays)
                    PickerShortcuts(
                        listOf("Every day" to Reminder.ALL_DAYS, "Weekdays" to Reminder.WEEKDAYS, "Weekends" to Reminder.WEEKEND),
                        label = { it.first },
                        onPick = { selectDays(it.second) },
                    )
                    if (days == 0) Text("Choose at least one day.", color = MaterialTheme.colorScheme.error)

                    // Compact per-day time override groups (zero bloat when unused; 1 tap defaults to Sat–Sun).
                    val baseMins = time.hour * 60 + time.minute
                    val activeOverrides = dayTimes.filter { (dow, mins) ->
                        (days and (1 shl (dow.value - 1)) != 0) && mins != baseMins
                    }
                    val overrideGroups = activeOverrides.entries
                        .groupBy({ it.value }, { it.key })
                        .entries
                        .sortedBy { it.value.minOf { d -> d.value } }
                    val baseDaysRemaining = DayOfWeek.entries.filter { dow ->
                        (days and (1 shl (dow.value - 1)) != 0) && dow !in activeOverrides
                    }

                    overrideGroups.forEach { (overrideMins, groupDays) ->
                        var groupMask = 0
                        groupDays.forEach { groupMask = groupMask or (1 shl (it.value - 1)) }
                        val overrideTime = LocalTime.of(overrideMins / 60, overrideMins % 60).format(CLOCK_24H)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            PickerField(
                                "Instead of ${time.format(CLOCK_24H)}", overrideTime, R.drawable.ic_schedule,
                                action = "Change time for selected days",
                                onClick = { editingOverride = overrideMins to groupMask },
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { dayTimes = dayTimes.filterValues { it != overrideMins } }) {
                                Icon(painterResource(R.drawable.ic_close), "Remove $overrideTime override")
                            }
                        }
                        DayPicker(groupMask, available = days, overrideTime = overrideTime) { nextMask ->
                            val next = dayTimes.toMutableMap()
                            DayOfWeek.entries.forEach { day ->
                                val bit = 1 shl (day.value - 1)
                                if (nextMask and bit != 0) next[day] = overrideMins
                                else if (groupMask and bit != 0) next.remove(day)
                            }
                            dayTimes = next
                        }
                    }

                    if (Integer.bitCount(days) > 1 && baseDaysRemaining.size > 1) {
                        TextButton(
                            onClick = {
                                val freeWeekend = baseDaysRemaining.filter {
                                    it == DayOfWeek.SATURDAY || it == DayOfWeek.SUNDAY
                                }
                                val seedDays = if (freeWeekend.isNotEmpty() && freeWeekend.size < baseDaysRemaining.size) {
                                    freeWeekend
                                } else {
                                    listOf(baseDaysRemaining.last())
                                }
                                var seedMask = 0
                                seedDays.forEach { seedMask = seedMask or (1 shl (it.value - 1)) }
                                editingOverride = null to seedMask
                            },
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.padding(top = 2.dp),
                        ) { Text("+ Other time on some days") }
                    }
                }
                ScheduleMode.ANYTIME -> {
                    Text(
                        "Tap ▶ to add a fresh copy to your list whenever you need it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp, start = 4.dp),
                    )
                }
            }

            if (mode == ScheduleMode.ANYTIME) {
                Text("Checklist steps", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                StepsEditor(
                    steps = steps,
                    onStepsChange = { steps = it },
                    pendingItem = pendingStep,
                    onPendingItemChange = { pendingStep = it },
                    interactiveChecks = false,
                )
                CounterLinksSection(links = counterLinks, onLinksChange = { counterLinks = it })
            } else {
                FormSwitch("Checklist steps", stepsOn) { stepsOn = it }
                if (stepsOn) {
                    Spacer(Modifier.height(4.dp))
                    StepsEditor(
                        steps = steps,
                        onStepsChange = { steps = it },
                        pendingItem = pendingStep,
                        onPendingItemChange = { pendingStep = it },
                        interactiveChecks = false,
                    )
                }

                FormSwitch("Ring like an alarm", alarm, "Ring for up to 5 minutes, with snooze.") { alarm = it }
                FormSwitch("Put it on my list", addAsGoal) { addAsGoal = it }
                if (addAsGoal) {
                    CounterLinksSection(links = counterLinks, onLinksChange = { counterLinks = it })
                    FormSwitch("Pin pill until done", pinPill, "Keep it on screen until done or snoozed.") { pinPill = it }
                    Text("Keep nudging until done", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 2.dp))
                    Text(
                        "Flashes the floating pill until you tick it off (silent, max 4×).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    ChoiceRow(Reminders.NUDGE_PRESETS, nudgeMinutes, { if (it == 0) "Off" else shortDuration(it) }) {
                        nudgeMinutes = it
                    }
                }
            }
            if (initial != null) {
                TextButton(onClick = { confirmingDelete = true }) {
                    Text(
                        if (initial.once) "Delete reminder" else "Delete routine",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        val next = when {
            mode == ScheduleMode.ANYTIME || mode == ScheduleMode.ONCE -> null
            mode == ScheduleMode.DAYS && days == 0 -> null
            mode == ScheduleMode.EVERY && everyMinutes == 0 -> null
            initial?.enabled == false -> "Paused"
            else -> {
                val now = rememberNow(active = true, periodMs = 60_000L)
                remember(now, mode, days, time, dayTimes, everyMinutes, initial) {
                    Reminders.next(draft(now), Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()))
                        ?.let { "Next ${whenText(it)}" }
                }
            }
        }
        ScheduleActions(enabled = canSave, summary = next) {
            ReminderStore.save(draft())
            onSaved()
        }
    }
}

/** A number with - and + buttons, like "Every [-] 2 [+] days". */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Stepper(before: String, value: Int, after: String, range: IntRange, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(before, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(56.dp))
        FilledTonalIconButton(
            onClick = { onChange(value - 1) },
            enabled = value > range.first,
            shapes = IconButtonDefaults.shapes(),
        ) { Icon(painterResource(R.drawable.ic_remove), "Fewer") }
        Text(
            "$value",
            style = MaterialTheme.typography.headlineSmallEmphasized,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(48.dp),
        )
        FilledTonalIconButton(
            onClick = { onChange(value + 1) },
            enabled = value < range.last,
            shapes = IconButtonDefaults.shapes(),
        ) { Icon(painterResource(R.drawable.ic_add), "More") }
        Spacer(Modifier.width(12.dp))
        Text(after, style = MaterialTheme.typography.bodyLarge)
    }
}

/** "today 14:00", "tomorrow 9:00" or "Thu 20 Nov 9:00". */
fun whenText(epochMs: Long): String {
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    val day = when (date) {
        today -> "today"
        today.plusDays(1) -> "tomorrow"
        else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM"))
    }
    return "$day ${clockTime(epochMs)}"
}

/** Compact label for Coming up rows: "18:00" if today, otherwise "tomorrow 8:00". */
fun comingUpTimeText(epochMs: Long): String {
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return if (date == today) clockTime(epochMs) else "tomorrow ${clockTime(epochMs)}"
}

/** Seven day buttons, Monday first. A picked day turns into a filled cookie. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DayPicker(days: Int, available: Int = Reminder.ALL_DAYS, overrideTime: String? = null, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        DayOfWeek.entries.forEach { day ->
            val bit = 1 shl (day.value - 1)
            val enabled = available and bit != 0
            val on = days and bit != 0
            val name = day.name.lowercase().replaceFirstChar { it.uppercase() }
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp)
                    .semantics { contentDescription = if (overrideTime == null) name else "$name at $overrideTime" }
                    .toggleable(on, enabled = enabled, role = Role.Checkbox) { onChange(days xor bit) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(40.dp)
                        .clip(if (on) MaterialShapes.Cookie4Sided.toShape() else MaterialShapes.Circle.toShape())
                        .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        name.take(2),
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            on -> MaterialTheme.colorScheme.onPrimary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

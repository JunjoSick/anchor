package dev.junjo.anchor.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.junjo.anchor.AppPrefs
import dev.junjo.anchor.R
import dev.junjo.anchor.calendar.AdvanceAlert
import dev.junjo.anchor.calendar.CalendarEvent
import dev.junjo.anchor.calendar.DeviceEvent
import dev.junjo.anchor.calendar.EventRepeat
import dev.junjo.anchor.calendar.EventStore
import dev.junjo.anchor.calendar.ExternalEventAlerts
import dev.junjo.anchor.calendar.Schedule
import dev.junjo.anchor.clockTime
import dev.junjo.anchor.clockTimeMinutes
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val EVENT_DATE_FMT = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)

/**
 * Create or edit a dated Anchor calendar event with optional time-blocking, recurrence, and
 * multi-stage ADHD advance heads-up presets (1w, 2d, day before 10:00, morning of, 30m, at time).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun EventSheet(
    initial: CalendarEvent?,
    onDismiss: () -> Unit,
    initialTitle: String = "",
    initialDate: LocalDate = LocalDate.now(),
    onSaved: () -> Unit = onDismiss,
    initialReminderTime: LocalTime? = null,
    initialAlarm: Boolean = false,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val now = rememberNow(active = true, periodMs = 60_000L)
    val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()

    var title by rememberSaveable { mutableStateOf(initial?.title ?: initialTitle) }
    var dateIso by rememberSaveable { mutableStateOf(initial?.date ?: initialDate.toString()) }
    var allDay by rememberSaveable { mutableStateOf(initial?.isAllDay ?: false) }
    var startMinute by rememberSaveable {
        mutableIntStateOf(initial?.startMinute ?: initialReminderTime?.let { it.hour * 60 + it.minute } ?: (9 * 60))
    }
    var hasEnd by rememberSaveable { mutableStateOf(initial?.endMinute != null) }
    var endMinute by rememberSaveable { mutableIntStateOf(initial?.endMinute ?: (10 * 60)) }
    var repeat by rememberSaveable { mutableStateOf(initial?.repeat ?: EventRepeat.NONE) }
    // Quick Add already has a time. Keep that alert when moving it onto the calendar.
    var alerts by rememberSaveable {
        val defaults = if (initialReminderTime != null) setOf(AdvanceAlert.AT_START) else CalendarEvent.DEFAULT_ALERTS
        mutableStateOf(initial?.alerts ?: defaults)
    }
    var alarm by rememberSaveable { mutableStateOf(initial?.alarm ?: initialAlarm) }
    var addAsGoal by rememberSaveable { mutableStateOf(initial?.addAsGoal ?: true) }
    var notes by rememberSaveable { mutableStateOf(initial?.notes.orEmpty()) }

    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var pickingTime by rememberSaveable { mutableStateOf<String?>(null) }

    val pickedDate = remember(dateIso) { runCatching { LocalDate.parse(dateIso) }.getOrDefault(today) }

    if (pickingDate) {
        val initialMillis = pickedDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val dpState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(
                    enabled = dpState.selectedDateMillis != null,
                    onClick = {
                        dpState.selectedDateMillis?.let { ms ->
                            dateIso = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()
                        }
                        pickingDate = false
                    },
                    shapes = ButtonDefaults.shapes(),
                ) { Text("Set") }
            },
            dismissButton = {
                TextButton(onClick = { pickingDate = false }, shapes = ButtonDefaults.shapes()) { Text("Cancel") }
            },
        ) {
            DatePicker(state = dpState)
        }
    }

    pickingTime?.let { which ->
        val cur = when {
            which == "start" -> startMinute
            hasEnd -> endMinute
            else -> (startMinute + 60) % 1440
        }
        val tpState = rememberTimePickerState(
            initialHour = (cur / 60).coerceIn(0, 23),
            initialMinute = cur % 60,
            is24Hour = true,
        )
        val pickedMinutes = tpState.hour * 60 + tpState.minute
        ClockTimeDialog(
            title = if (which == "start") "Start time" else "End time",
            state = tpState,
            onDismiss = { pickingTime = null },
            error = if (which == "end" && pickedMinutes == startMinute) {
                "End time must differ from start (${clockTimeMinutes(startMinute)})."
            } else null,
            hint = if (which == "end" && pickedMinutes < startMinute) {
                "Ends next day (${clockTimeMinutes(pickedMinutes)})"
            } else null,
            onConfirm = {
                if (which == "start") {
                    startMinute = pickedMinutes
                    if (hasEnd && endMinute == pickedMinutes) endMinute = (pickedMinutes + 60) % 1440
                } else {
                    endMinute = pickedMinutes
                    hasEnd = true
                }
                pickingTime = null
            },
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
        ) {
            Text(
                when {
                    initial != null -> "Edit event"
                    initialReminderTime != null -> "Dated reminder"
                    else -> "New event"
                },
                style = MaterialTheme.typography.headlineSmallEmphasized,
            )
            Spacer(Modifier.height(8.dp))
            TextField(
                value = title,
                onValueChange = { title = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("e.g. Dentist, Lab exam") },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )

            Spacer(Modifier.height(8.dp))
            val dateLabel = when (pickedDate) {
                today -> "Date · Today"
                today.plusDays(1) -> "Date · Tomorrow"
                else -> "Date"
            }
            PickerField(
                dateLabel, pickedDate.format(EVENT_DATE_FMT), R.drawable.ic_calendar,
                onClick = { pickingDate = true }, action = "Choose date",
            )
            PickerShortcuts(
                options = listOf("Today" to 0L, "Tomorrow" to 1L, "In 1 week" to 7L),
                label = { it.first },
                onPick = { dateIso = today.plusDays(it.second).toString() },
            )

            FormSwitch("All day", allDay) { allDay = it }
            if (!allDay) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    PickerField(
                        "Start", formatMinute(startMinute), R.drawable.ic_schedule,
                        onClick = { pickingTime = "start" }, modifier = Modifier.weight(1f),
                    )
                    if (!hasEnd) {
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { pickingTime = "end" }) { Text("+ End time") }
                    }
                }
                if (hasEnd) {
                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        PickerField(
                            if (endMinute < startMinute) "End · next day" else "End",
                            formatMinute(endMinute),
                            R.drawable.ic_schedule,
                            onClick = { pickingTime = "end" },
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { hasEnd = false }) {
                            Icon(painterResource(R.drawable.ic_close), "Remove end time")
                        }
                    }
                    if (endMinute == startMinute) {
                        Text("Change the end time or remove it.", color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text("Repeat", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            ChoiceRow(EventRepeat.entries, repeat, { it.label }) { repeat = it }

            Spacer(Modifier.height(8.dp))
            EventAlerts(
                allDay = allDay,
                alerts = alerts,
                onChange = { alerts = it },
                addAsGoal = addAsGoal,
                onGoalChange = { addAsGoal = it },
                alarm = alarm,
                onAlarmChange = { alarm = it },
            )

            Spacer(Modifier.height(4.dp))
            TextField(
                value = notes,
                onValueChange = { notes = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Notes / location (optional)") },
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            if (initial != null) {
                TextButton(onClick = { EventStore.delete(initial.id); onDismiss() }) {
                    Text("Delete event", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        val startAt = if (allDay) null else pickedDate.atTime(startMinute / 60, startMinute % 60)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        EventActions(
            enabled = title.isNotBlank() && (allDay || !hasEnd || endMinute != startMinute),
            date = pickedDate,
            startAt = startAt,
            alerts = alerts,
            repeats = repeat != EventRepeat.NONE,
            now = now,
        ) {
            val effectiveAlerts = alerts.filter { !allDay || !it.requiresTimed }.toSet()
            val saved = (initial ?: CalendarEvent.new(title, pickedDate)).copy(
                title = title.trim(),
                date = pickedDate.toString(),
                startMinute = if (allDay) null else startMinute,
                endMinute = if (allDay || !hasEnd || endMinute == startMinute) null else endMinute,
                repeat = repeat,
                alerts = effectiveAlerts,
                alarm = if (allDay) false else alarm,
                addAsGoal = addAsGoal,
                notes = notes.trim().takeIf { it.isNotEmpty() },
            )
            EventStore.save(saved)
            onSaved()
        }
    }
}

/**
 * Lets the user attach Anchor's local multi-stage advance presets onto any read-only Android
 * Calendar (`CalendarContract`) event without writing back to Google Calendar.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExternalEventAlertSheet(
    event: DeviceEvent,
    onDismiss: () -> Unit,
) {
    val existing = remember(event.externalKey) { EventStore.findExternalAlerts(event.externalKey) }
    var alerts by rememberSaveable { mutableStateOf(existing?.alerts ?: emptySet()) }
    var alarm by rememberSaveable { mutableStateOf(existing?.alarm ?: false) }
    var addAsGoal by rememberSaveable { mutableStateOf(existing?.addAsGoal ?: true) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 8.dp),
        ) {
            Text(event.title, style = MaterialTheme.typography.headlineSmallEmphasized)
            val whenText = buildString {
                append(event.date.format(EVENT_DATE_FMT))
                if (!event.allDay) append(" · ${clockTime(event.startAt)}")
                if (event.calendarName.isNotBlank()) append(" · ${event.calendarName}")
            }
            Text(
                whenText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
            )
            Text(
                "These reminders stay in Anchor. Your calendar won’t change.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            EventAlerts(
                allDay = event.allDay,
                alerts = alerts,
                onChange = { alerts = it },
                addAsGoal = addAsGoal,
                onGoalChange = { addAsGoal = it },
                alarm = alarm,
                onAlarmChange = { alarm = it },
            )
        }
        EventActions(
            enabled = true,
            date = event.date,
            startAt = event.startAt.takeUnless { event.allDay },
            alerts = alerts,
            repeats = false,
            now = rememberNow(active = true, periodMs = 60_000L),
        ) {
            EventStore.saveExternalAlerts(
                ExternalEventAlerts(
                    key = event.externalKey,
                    title = event.title,
                    eventDate = event.date.toString(),
                    startAt = event.startAt,
                    allDay = event.allDay,
                    alerts = alerts,
                    alarm = alarm,
                    addAsGoal = addAsGoal,
                ),
            )
            onDismiss()
        }
    }
}

@Composable
private fun EventAlerts(
    allDay: Boolean,
    alerts: Set<AdvanceAlert>,
    onChange: (Set<AdvanceAlert>) -> Unit,
    addAsGoal: Boolean,
    onGoalChange: (Boolean) -> Unit,
    alarm: Boolean,
    onAlarmChange: (Boolean) -> Unit,
) {
    val available = AdvanceAlert.entries.filter { !allDay || !it.requiresTimed }
    val sameDay = available.any { it in alerts && !it.isAdvanceDay }
    Text("Remind me", style = MaterialTheme.typography.titleSmall)
    // Keep every target in place when checking several alerts in succession.
    available.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            pair.forEach { preset ->
                val checked = preset in alerts
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp)
                        .toggleable(checked, role = Role.Checkbox) {
                            onChange(if (it) alerts + preset else alerts - preset)
                        }.padding(end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked, onCheckedChange = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (preset == AdvanceAlert.AT_START) preset.shortLabel else preset.label,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
    FormSwitch("Put on my list", sameDay && addAsGoal, enabled = sameDay, onChange = onGoalChange)
    if (!allDay) {
        FormSwitch("Use alarm sound", sameDay && alarm, enabled = sameDay, onChange = onAlarmChange)
    }
}

@Composable
private fun EventActions(
    enabled: Boolean,
    date: LocalDate,
    startAt: Long?,
    alerts: Set<AdvanceAlert>,
    repeats: Boolean,
    now: Long,
    onSave: () -> Unit,
) {
    val chosen = alerts.filter { startAt != null || !it.requiresTimed }
    val next = Schedule.firstAlertOnDate(
        chosen, date, startAt, AppPrefs.morningBriefingMinutes(LocalContext.current), ZoneId.systemDefault(), now,
    )
    val summary = when {
        chosen.isEmpty() -> "No reminders"
        repeats -> "Reminders repeat with this event"
        next != null -> "Next reminder ${whenText(next)}"
        else -> "No upcoming reminder. Choose a later date or alert."
    }
    ScheduleActions(
        enabled = enabled,
        summary = summary,
        warning = chosen.isNotEmpty() && next == null && !repeats,
        onSave = onSave,
    )
}

private fun formatMinute(totalMinutes: Int): String = clockTimeMinutes(totalMinutes)

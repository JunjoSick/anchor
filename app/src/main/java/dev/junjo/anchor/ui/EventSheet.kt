package dev.junjo.anchor.ui

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TimePicker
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.junjo.anchor.calendar.AdvanceAlert
import dev.junjo.anchor.calendar.CalendarEvent
import dev.junjo.anchor.calendar.DeviceEvent
import dev.junjo.anchor.calendar.EventRepeat
import dev.junjo.anchor.calendar.EventStore
import dev.junjo.anchor.calendar.ExternalEventAlerts
import dev.junjo.anchor.clockTime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private val EVENT_DATE_FMT = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)

/**
 * Create or edit a dated Anchor calendar event with optional time-blocking, recurrence, and
 * multi-stage ADHD advance heads-up presets (1w, 2d, day before 10:00, morning of, 30m, at time).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun EventSheet(
    initial: CalendarEvent?,
    onDismiss: () -> Unit,
    initialTitle: String = "",
    initialDate: LocalDate = LocalDate.now(),
) {
    val ctx = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val today = remember { LocalDate.now() }

    var title by rememberSaveable { mutableStateOf(initial?.title ?: initialTitle) }
    var dateIso by rememberSaveable { mutableStateOf(initial?.date ?: initialDate.toString()) }
    var allDay by rememberSaveable { mutableStateOf(initial?.isAllDay ?: false) }
    var startMinute by rememberSaveable { mutableIntStateOf(initial?.startMinute ?: (9 * 60)) }
    var hasEnd by rememberSaveable { mutableStateOf(initial?.endMinute != null) }
    var endMinute by rememberSaveable { mutableIntStateOf(initial?.endMinute ?: (10 * 60)) }
    var repeat by rememberSaveable { mutableStateOf(initial?.repeat ?: EventRepeat.NONE) }
    var alerts by remember { mutableStateOf(initial?.alerts ?: CalendarEvent.DEFAULT_ALERTS) }
    var alarm by rememberSaveable { mutableStateOf(initial?.alarm ?: false) }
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
        val cur = if (which == "start") startMinute else endMinute
        val tpState = rememberTimePickerState(
            initialHour = (cur / 60).coerceIn(0, 23),
            initialMinute = cur % 60,
            is24Hour = DateFormat.is24HourFormat(ctx),
        )
        AlertDialog(
            onDismissRequest = { pickingTime = null },
            title = { Text(if (which == "start") "Start time" else "End time") },
            text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TimePicker(state = tpState) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        val m = tpState.hour * 60 + tpState.minute
                        if (which == "start") {
                            startMinute = m
                            if (hasEnd && endMinute <= m) endMinute = (m + 60).coerceAtMost(23 * 60 + 55)
                        } else {
                            endMinute = m
                            hasEnd = m > startMinute
                        }
                        pickingTime = null
                    },
                    shapes = ButtonDefaults.shapes(),
                ) { Text("Set") }
            },
            dismissButton = {
                TextButton(onClick = { pickingTime = null }, shapes = ButtonDefaults.shapes()) { Text("Cancel") }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Text(
                if (initial == null) "New event" else "Edit event",
                style = MaterialTheme.typography.headlineSmallEmphasized,
            )
            Spacer(Modifier.height(14.dp))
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

            Spacer(Modifier.height(14.dp))
            Text("Date", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FilterChip(
                    selected = pickedDate == today,
                    onClick = { dateIso = today.toString() },
                    label = { Text("Today") },
                )
                FilterChip(
                    selected = pickedDate == today.plusDays(1),
                    onClick = { dateIso = today.plusDays(1).toString() },
                    label = { Text("Tomorrow") },
                )
                FilterChip(
                    selected = pickedDate == today.plusDays(7),
                    onClick = { dateIso = today.plusDays(7).toString() },
                    label = { Text("+1 week") },
                )
                FilterChip(
                    selected = pickedDate != today && pickedDate != today.plusDays(1) && pickedDate != today.plusDays(7),
                    onClick = { pickingDate = true },
                    label = { Text(pickedDate.format(EVENT_DATE_FMT)) },
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clickable { allDay = !allDay }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("All day", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Switch(checked = allDay, onCheckedChange = { allDay = it })
            }

            if (!allDay) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = true,
                        onClick = { pickingTime = "start" },
                        label = { Text("Start ${formatMinute(startMinute)}") },
                    )
                    if (hasEnd) {
                        FilterChip(
                            selected = true,
                            onClick = { pickingTime = "end" },
                            label = { Text("End ${formatMinute(endMinute)}") },
                        )
                        TextButton(onClick = { hasEnd = false }, shapes = ButtonDefaults.shapes()) { Text("Clear") }
                    } else {
                        FilterChip(
                            selected = false,
                            onClick = {
                                endMinute = (startMinute + 60).coerceAtMost(23 * 60 + 55)
                                hasEnd = true
                                pickingTime = "end"
                            },
                            label = { Text("+ End time") },
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("Repeat", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                EventRepeat.entries.forEach { r ->
                    FilterChip(
                        selected = repeat == r,
                        onClick = { repeat = r },
                        label = { Text(r.label) },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("Remind me", style = MaterialTheme.typography.titleSmall)
            Text(
                "Advance day reminders fire at 10:00 AM so future events never blindside you.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
            )
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AdvanceAlert.entries
                    .filter { !allDay || !it.requiresTimed }
                    .forEach { preset ->
                        val selected = preset in alerts
                        FilterChip(
                            selected = selected,
                            onClick = { alerts = if (selected) alerts - preset else alerts + preset },
                            label = { Text(preset.shortLabel) },
                        )
                    }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().clickable { addAsGoal = !addAsGoal }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Put on my list (day of)", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Same-day alerts add this event to your active To-dos.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = addAsGoal, onCheckedChange = { addAsGoal = it })
            }
            if (!allDay) {
                Row(
                    Modifier.fillMaxWidth().clickable { alarm = !alarm }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Ring like an alarm", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "For 30m / At start alerts on appointments you cannot miss.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = alarm, onCheckedChange = { alarm = it })
                }
            }

            Spacer(Modifier.height(8.dp))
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

            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (initial != null) {
                    TextButton(
                        onClick = { EventStore.delete(initial.id); onDismiss() },
                        shapes = ButtonDefaults.shapes(),
                    ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = {
                        val effectiveAlerts = alerts.filter { !allDay || !it.requiresTimed }.toSet()
                        val saved = (initial ?: CalendarEvent.new(title, pickedDate)).copy(
                            title = title.trim(),
                            date = pickedDate.toString(),
                            startMinute = if (allDay) null else startMinute,
                            endMinute = if (allDay || !hasEnd || endMinute <= startMinute) null else endMinute,
                            repeat = repeat,
                            alerts = effectiveAlerts,
                            alarm = if (allDay) false else alarm,
                            addAsGoal = addAsGoal,
                            notes = notes.trim().takeIf { it.isNotEmpty() },
                        )
                        EventStore.save(saved)
                        onDismiss()
                    },
                    enabled = title.isNotBlank(),
                    shapes = ButtonDefaults.shapes(),
                ) { Text("Save") }
            }
        }
    }
}

/**
 * Lets the user attach Anchor's local multi-stage advance presets onto any read-only Android
 * Calendar (`CalendarContract`) event without writing back to Google Calendar.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun ExternalEventAlertSheet(
    event: DeviceEvent,
    onDismiss: () -> Unit,
) {
    val existing = remember(event.externalKey) { EventStore.findExternalAlerts(event.externalKey) }
    var alerts by remember { mutableStateOf(existing?.alerts ?: emptySet()) }
    var alarm by rememberSaveable { mutableStateOf(existing?.alarm ?: false) }
    var addAsGoal by rememberSaveable { mutableStateOf(existing?.addAsGoal ?: true) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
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
            Text("Anchor advance reminders", style = MaterialTheme.typography.titleSmall)
            Text(
                "Stored locally on your phone — adds reliable Anchor heads-ups on top of your calendar.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AdvanceAlert.entries
                    .filter { !event.allDay || !it.requiresTimed }
                    .forEach { preset ->
                        val selected = preset in alerts
                        FilterChip(
                            selected = selected,
                            onClick = { alerts = if (selected) alerts - preset else alerts + preset },
                            label = { Text(preset.shortLabel) },
                        )
                    }
            }
            if (alerts.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().clickable { addAsGoal = !addAsGoal }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Put on my list (day of)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Switch(checked = addAsGoal, onCheckedChange = { addAsGoal = it })
                }
                if (!event.allDay) {
                    Row(
                        Modifier.fillMaxWidth().clickable { alarm = !alarm }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Ring like an alarm", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Switch(checked = alarm, onCheckedChange = { alarm = it })
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = {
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
                    },
                    shapes = ButtonDefaults.shapes(),
                ) { Text("Save") }
            }
        }
    }
}

private fun formatMinute(totalMinutes: Int): String =
    LocalTime.of((totalMinutes / 60).coerceIn(0, 23), (totalMinutes % 60).coerceIn(0, 59))
        .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

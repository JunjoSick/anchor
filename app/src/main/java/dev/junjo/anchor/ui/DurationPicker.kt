package dev.junjo.anchor.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerSelectionMode
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.junjo.anchor.R
import dev.junjo.anchor.data.Reminder
import dev.junjo.anchor.durationText
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** "1 h 20" rather than "1 h 20 min", so any length fits in one button. */
fun shortDuration(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60}"
}

/** A one-off is either relative to Save or the next occurrence of a clock time. */
internal data class ReminderTime(val minutes: Int = 30, val clock: LocalTime? = null) : java.io.Serializable {
    fun target(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Long =
        if (clock == null) now + minutes * 60_000L
        else Reminder.nextOccurrence(clock.hour, clock.minute, Instant.ofEpochMilli(now).atZone(zone))

    /** Snapshot the displayed minute when moving from a delay to a date or repeating clock. */
    fun localTarget(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): LocalDateTime =
        Instant.ofEpochMilli(target(now, zone)).atZone(zone).toLocalDateTime().withSecond(0).withNano(0)
}

private val reminderPresets = listOf(10, 30, 60, 120)

@Composable
internal fun ReminderTimePicker(time: ReminderTime, onChange: (ReminderTime) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val now = rememberNow(active = true, periodMs = 60_000L)
    val target = time.target(now)
    if (picking) {
        val displayed = Instant.ofEpochMilli(target).atZone(ZoneId.systemDefault())
        RemindWhenDialog(
            initialMinutes = time.minutes,
            initialHour = time.clock?.hour ?: displayed.hour,
            initialMinute = time.clock?.minute ?: displayed.minute,
            defaultToClock = time.clock != null || time.minutes in reminderPresets,
            onDismiss = { picking = false },
            onPickClock = { h, m -> onChange(time.copy(clock = LocalTime.of(h, m))); picking = false },
            onPickDuration = { onChange(ReminderTime(it)); picking = false },
        )
    }
    Column(Modifier.fillMaxWidth()) {
        PickerField(
            label = if (time.clock == null) "In ${durationText(time.minutes)}" else "Reminder time",
            value = whenText(target).replaceFirstChar { it.uppercase() },
            icon = R.drawable.ic_schedule,
            onClick = { picking = true },
            action = "Change reminder time",
        )
        PickerShortcuts(reminderPresets, ::durationText) { onChange(ReminderTime(it)) }
    }
}

@Composable
internal fun DurationRow(
    presets: List<Int>,
    selected: Int,
    onSelect: (Int) -> Unit,
    onOther: () -> Unit,
    label: String = "Delay",
) {
    Column(Modifier.fillMaxWidth()) {
        PickerField(label, durationText(selected), R.drawable.ic_timer, onOther)
        PickerShortcuts(presets, ::durationText, onSelect)
    }
}

/** Any length of time, typed as hours and minutes. The quick picks live in [DurationRow]. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DurationDialog(
    title: String,
    initialMinutes: Int,
    onDismiss: () -> Unit,
    onPick: (minutes: Int) -> Unit,
    maxMinutes: Int = 1439,
) {
    // A 24-hour time input doubles as an hours-and-minutes field: 0-23 h, 0-59 min.
    val input = rememberTimePickerState(
        initialHour = (initialMinutes / 60).coerceIn(0, 23),
        initialMinute = initialMinutes % 60,
        is24Hour = true,
    )
    val total = input.hour * 60 + input.minute
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                TimeInput(state = input)
                if (total > maxMinutes) Text("Maximum delay is ${durationText(maxMinutes)}.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(total) }, enabled = total in 1..maxMinutes, shapes = ButtonDefaults.shapes()) {
                Text(if (total in 1..maxMinutes) "Set ${durationText(total)}" else "Set")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text("Cancel") } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

/**
 * Renders either the circular clock dial ([TimePicker]) or compact numeric keyboard boxes
 * ([TimeInput]) backed by the same [TimePickerState]. Like Google Clock, tapping directly on
 * the `HH : MM` display boxes switches straight into keyboard input and focuses the tapped
 * hour or minute box so the numeric keypad opens in one tap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdaptiveTimePicker(
    state: TimePickerState,
    keyboardMode: Boolean,
    onKeyboardModeChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    val inputFocus = remember { FocusRequester() }
    var focusTarget by remember { mutableStateOf<TimePickerSelectionMode?>(null) }

    LaunchedEffect(keyboardMode) {
        if (keyboardMode) {
            val target = focusTarget ?: TimePickerSelectionMode.Hour
            focusTarget = null
            // Let TimeInput finish its first layout pass before focusing the box + popping numpad.
            withFrameNanos { }
            runCatching {
                inputFocus.requestFocus()
                if (target == TimePickerSelectionMode.Minute) {
                    focusManager.moveFocus(FocusDirection.Next)
                }
            }
        }
    }

    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (keyboardMode) {
            Box(Modifier.focusRequester(inputFocus).focusGroup()) {
                TimeInput(state = state)
            }
        } else {
            // Tight wrapper around TimePicker so coordinates match the top HH : MM display
            // (80dp tall; dial sits below a 36dp gap, AM/PM pill sits in the trailing 64dp in 12h mode).
            Box(
                Modifier.pointerInput(state.is24hour) {
                    val displayHeightPx = 84.dp.toPx()
                    val amPmWidthPx = if (state.is24hour) 0f else 64.dp.toPx()
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val numbersWidth = (size.width - amPmWidthPx).coerceAtLeast(1f)
                        val inTimeBoxes = down.position.y <= displayHeightPx && down.position.x < numbersWidth
                        if (!inTimeBoxes) return@awaitEachGesture
                        var moved = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (!moved) {
                                    change.consume()
                                    val tappedMinute = down.position.x > numbersWidth / 2f
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    focusTarget = if (tappedMinute) TimePickerSelectionMode.Minute else TimePickerSelectionMode.Hour
                                    onKeyboardModeChange(true)
                                }
                                break
                            }
                            if ((change.position - down.position).getDistance() > slop) {
                                moved = true
                            }
                        }
                    }
                },
            ) {
                TimePicker(state = state)
            }
        }
    }
}

/** 1-tap toggle between circular clock dial and numeric keyboard input. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TimePickerModeToggle(
    keyboardMode: Boolean,
    onToggle: () -> Unit,
) {
    IconButton(onClick = onToggle, shapes = IconButtonDefaults.shapes()) {
        Icon(
            painterResource(if (keyboardMode) R.drawable.ic_schedule else R.drawable.ic_keyboard),
            contentDescription = if (keyboardMode) "Switch to clock dial" else "Type time with keyboard",
        )
    }
}

/**
 * Shared clock-time picker dialog: starts on the clock dial; tap directly on the `HH : MM` time
 * (or the keyboard icon) to type with the numeric keypad, and tap the clock icon to return.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ClockTimeDialog(
    title: String,
    state: TimePickerState,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmLabel: String = "Set",
    error: String? = null,
    hint: String? = null,
    initialKeyboardMode: Boolean = false,
) {
    var keyboardMode by rememberSaveable { mutableStateOf(initialKeyboardMode) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f))
                TimePickerModeToggle(keyboardMode) { keyboardMode = !keyboardMode }
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AdaptiveTimePicker(
                    state = state,
                    keyboardMode = keyboardMode,
                    onKeyboardModeChange = { keyboardMode = it },
                )
                if (error != null) {
                    Text(error, color = MaterialTheme.colorScheme.error)
                } else if (hint != null) {
                    Text(hint, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = error == null, shapes = ButtonDefaults.shapes()) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text("Cancel") }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

/**
 * Picks when a one-off reminder should fire: either a clock time (today if still ahead, otherwise
 * tomorrow — e.g. "tomorrow 8:00") or a custom relative length ("in 45 min").
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RemindWhenDialog(
    initialMinutes: Int,
    initialHour: Int?,
    initialMinute: Int,
    defaultToClock: Boolean,
    onDismiss: () -> Unit,
    onPickClock: (hour: Int, minute: Int) -> Unit,
    onPickDuration: (minutes: Int) -> Unit,
    title: String = "Remind me",
) {
    var byClock by rememberSaveable { mutableStateOf(defaultToClock) }
    var keyboardMode by rememberSaveable { mutableStateOf(false) }
    val defaultClock = remember { LocalTime.now().plusHours(1).withMinute(0) }
    val clockState = rememberTimePickerState(
        initialHour = initialHour ?: defaultClock.hour,
        initialMinute = if (initialHour != null) initialMinute else defaultClock.minute,
        is24Hour = true,
    )
    val durationState = rememberTimePickerState(
        initialHour = (initialMinutes / 60).coerceIn(0, 23),
        initialMinute = initialMinutes % 60,
        is24Hour = true,
    )
    val totalMinutes = durationState.hour * 60 + durationState.minute

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f))
                if (byClock) {
                    TimePickerModeToggle(keyboardMode) { keyboardMode = !keyboardMode }
                }
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = byClock,
                        onClick = { byClock = true },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                    ) { Text("At time") }
                    SegmentedButton(
                        selected = !byClock,
                        onClick = { byClock = false },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                    ) { Text("Delay") }
                }
                Spacer(Modifier.height(16.dp))
                if (byClock) {
                    val now = rememberNow(active = true, periodMs = 60_000L)
                    val preview = whenText(Reminder.nextOccurrence(
                        clockState.hour, clockState.minute, Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()),
                    ))
                    AdaptiveTimePicker(
                        state = clockState,
                        keyboardMode = keyboardMode,
                        onKeyboardModeChange = { keyboardMode = it },
                    )
                    Text(
                        preview.replaceFirstChar { it.uppercase() },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    TimeInput(state = durationState)
                }
            }
        },
        confirmButton = {
            if (byClock) {
                TextButton(
                    onClick = { onPickClock(clockState.hour, clockState.minute) },
                    shapes = ButtonDefaults.shapes(),
                ) { Text("Set") }
            } else {
                TextButton(
                    onClick = { onPickDuration(totalMinutes) },
                    enabled = totalMinutes > 0,
                    shapes = ButtonDefaults.shapes(),
                ) { Text(if (totalMinutes > 0) "Set ${durationText(totalMinutes)}" else "Set") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text("Cancel") } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

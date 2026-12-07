package dev.junjo.anchor.calendar

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.junjo.anchor.R
import dev.junjo.anchor.clockTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Warm, untuckable amber pill shown at evening briefing time when tomorrow has timed commitments
 * (catches users who are already unlocked and scrolling at 21:00 without making a sound).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TomorrowPill(
    pending: TomorrowPending,
    touch: Modifier,
) {
    val time = pending.earliest.startAt?.let { clockTime(it) }.orEmpty()
    val alarmMissing = pending.wakeAlarm is WakeAlarmStatus.MissingOrLate
    Surface(
        shape = RoundedCornerShape(50),
        color = if (alarmMissing) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = if (alarmMissing) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
        shadowElevation = 6.dp,
        modifier = touch,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_calendar), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
            Text(
                "🌙 Tomorrow $time · ${pending.earliest.title}",
                style = MaterialTheme.typography.titleSmallEmphasized,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp),
            )
            if (alarmMissing) {
                Text(" ⚠", style = MaterialTheme.typography.titleSmallEmphasized)
            }
        }
    }
}

/**
 * Silent, Back-blocking evening Tomorrow check overlay triggered on unlock or charger plug-in.
 * Calls out tomorrow's earliest commitment in large type and verifies Android's wake-up alarm.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TomorrowStopCard(
    pending: TomorrowPending,
    onGotIt: () -> Unit,
    onSnooze: () -> Unit,
    onSetAlarm: (hour: Int, minute: Int, label: String) -> Unit,
    onCheckAlarms: () -> Unit,
    onPrepTodo: () -> Unit,
) {
    val view = LocalView.current
    val timeStr = pending.earliest.startAt?.let { clockTime(it) }.orEmpty()
    val big = Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.LargeContainerHeight)
    val bigPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.LargeContainerHeight)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.86f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .safeDrawingPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 12.dp,
            modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
        ) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "🌙 Tomorrow · Earliest $timeStr",
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    pending.earliest.title,
                    style = MaterialTheme.typography.headlineMediumEmphasized,
                    textAlign = TextAlign.Center,
                )

                val others = pending.schedule.items.filter { it.id != pending.earliest.id }
                if (others.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            others.take(4).forEach { item ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (item.allDay) "All day" else item.startAt?.let { clockTime(it) }.orEmpty(),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.width(68.dp),
                                    )
                                    Text(
                                        item.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                            if (others.size > 4) {
                                Text(
                                    "+${others.size - 4} more tomorrow",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                when (val wake = pending.wakeAlarm) {
                    is WakeAlarmStatus.SetBefore -> {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "✓ Morning alarm detected (~${clockTime(wake.triggerMs)})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = onCheckAlarms, shapes = ButtonDefaults.shapes()) {
                                    Text("Check")
                                }
                            }
                        }
                    }
                    is WakeAlarmStatus.MaskedByAnchor -> {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Can't verify morning alarm — an Anchor alarm/timer is earlier",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = onCheckAlarms, shapes = ButtonDefaults.shapes()) {
                                    Text("Check")
                                }
                            }
                        }
                    }
                    is WakeAlarmStatus.MissingOrLate -> {
                        val suggestedLabel = LocalTime.of(wake.suggestedHour, wake.suggestedMinute)
                            .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    "⚠ No morning alarm before $timeStr",
                                    style = MaterialTheme.typography.titleSmallEmphasized,
                                )
                                Spacer(Modifier.height(8.dp))
                                FilledTonalButton(
                                    onClick = { onSetAlarm(wake.suggestedHour, wake.suggestedMinute, pending.earliest.title) },
                                    shapes = ButtonDefaults.shapes(),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Set $suggestedLabel alarm")
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(22.dp))
                Button(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        onGotIt()
                    },
                    shapes = ButtonDefaults.shapes(),
                    modifier = big,
                    contentPadding = bigPadding,
                ) { Text("Got it", style = MaterialTheme.typography.titleLarge) }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onSnooze, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) {
                        Text("Snooze 1 h", maxLines = 1)
                    }
                    TextButton(onClick = onPrepTodo, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) {
                        Text("+ Prep to-do", maxLines = 1)
                    }
                }
            }
        }
    }
}

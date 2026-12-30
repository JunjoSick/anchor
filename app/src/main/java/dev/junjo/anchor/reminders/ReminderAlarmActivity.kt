package dev.junjo.anchor.reminders

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.junjo.anchor.AppPrefs
import dev.junjo.anchor.Links
import dev.junjo.anchor.R
import dev.junjo.anchor.data.Reminder
import dev.junjo.anchor.data.ReminderStore
import dev.junjo.anchor.ui.AnchorTheme
import dev.junjo.anchor.ui.RemindWhenDialog
import dev.junjo.anchor.durationText

/**
 * Full-screen page for a reminder set to ring like an alarm, shown over the lock screen.
 *
 * When the reminder landed on the to-do list, dismissing the ring keeps it active at #1 instead of
 * ticking it off: silencing an alarm is a reflex, and actually doing the task happens afterwards.
 */
class ReminderAlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(Reminders.EXTRA_ID)
        val reminder = id?.let { ReminderStore.find(it) }
        val goal = intent.getStringExtra(Reminders.EXTRA_GOAL)
        val link = Links.firstUrl(reminder?.text)

        fun send(action: String, extras: Intent.() -> Unit = {}) {
            val remId = reminder?.id ?: return
            sendBroadcast(
                Intent(this, ReminderReceiver::class.java)
                    .setAction(action)
                    .putExtra(Reminders.EXTRA_ID, remId)
                    .apply { if (goal != null) putExtra(Reminders.EXTRA_GOAL, goal) }
                    .apply(extras),
            )
            finish()
        }

        if (reminder != null && intent.getBooleanExtra(Reminders.EXTRA_OPEN_LINK, false) && link != null) {
            send(Reminders.ACTION_DISMISS)
            Links.open(this, link)
            return
        }

        // Opened late (e.g. from an old notification) for a reminder that's already been answered.
        if (reminder == null || !Reminders.isShowing(this, reminder.id)) {
            finish()
            return
        }
        Reminders.markRinging(reminder.id)

        enableEdgeToEdge()
        val defaultSnooze = AppPrefs.snoozeMinutes(this)
        setContent {
            AnchorTheme {
                val ringing by Reminders.ringing.collectAsStateWithLifecycle()
                // Answered from the notification instead: nothing left to show.
                LaunchedEffect(ringing) { if (reminder.id !in ringing) finish() }
                ReminderAlarmScreen(
                    text = reminder.text,
                    about = if (goal != null) "Added to the top of your list" else reminder.daysText,
                    dismissLabel = if (goal != null) "Got it · On my list" else "OK",
                    hasLink = link != null,
                    defaultSnoozeMinutes = defaultSnooze,
                    onDismiss = { send(Reminders.ACTION_DISMISS) },
                    onOpenLink = {
                        send(Reminders.ACTION_DISMISS)
                        link?.let { Links.open(this@ReminderAlarmActivity, it) }
                    },
                    onSnoozeMinutes = { mins ->
                        send(Reminders.ACTION_SNOOZE) { putExtra(Reminders.EXTRA_SNOOZE_MINUTES, mins) }
                    },
                    onSnoozeAt = { atMs ->
                        send(Reminders.ACTION_SNOOZE) { putExtra(Reminders.EXTRA_SNOOZE_AT, atMs) }
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReminderAlarmScreen(
    text: String,
    about: String,
    dismissLabel: String,
    hasLink: Boolean,
    defaultSnoozeMinutes: Int,
    onDismiss: () -> Unit,
    onOpenLink: () -> Unit,
    onSnoozeMinutes: (Int) -> Unit,
    onSnoozeAt: (Long) -> Unit,
) {
    val big = Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.LargeContainerHeight)
    val bigPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.LargeContainerHeight)
    val bigText = MaterialTheme.typography.titleLarge
    var pickingSnooze by rememberSaveable { mutableStateOf(false) }

    if (pickingSnooze) {
        RemindWhenDialog(
            title = "Snooze",
            initialMinutes = defaultSnoozeMinutes,
            initialHour = null,
            initialMinute = 0,
            defaultToClock = false,
            onDismiss = { pickingSnooze = false },
            onPickClock = { h, m ->
                pickingSnooze = false
                onSnoozeAt(Reminder.nextOccurrence(h, m))
            },
            onPickDuration = { mins ->
                pickingSnooze = false
                onSnoozeMinutes(mins)
            },
        )
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.tertiaryContainer) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LoadingIndicator(Modifier.size(160.dp), color = MaterialTheme.colorScheme.tertiary)
            Spacer(Modifier.height(24.dp))
            Text(text, style = MaterialTheme.typography.displaySmallEmphasized, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(about, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(48.dp))
            Button(onClick = onDismiss, shapes = ButtonDefaults.shapes(), modifier = big, contentPadding = bigPadding) {
                Text(dismissLabel, style = bigText)
            }
            if (hasLink) {
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(
                    onClick = onOpenLink,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_open_in_new), null, modifier = Modifier.size(20.dp))
                    Text("Open link", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
            OutlinedButton(
                onClick = { pickingSnooze = true },
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                Icon(painterResource(R.drawable.ic_schedule), null, modifier = Modifier.size(20.dp))
                Text("Snooze until…", modifier = Modifier.padding(start = 8.dp))
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Reminders.snoozePresets(defaultSnoozeMinutes).forEach { mins ->
                    OutlinedButton(
                        onClick = { onSnoozeMinutes(mins) },
                        shapes = ButtonDefaults.shapes(),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    ) {
                        Text("+${durationText(mins)}")
                    }
                }
            }
        }
    }
}

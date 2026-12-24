package dev.junjo.anchor.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon as SystemIcon
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import dev.junjo.anchor.AnchorTileService
import dev.junjo.anchor.AppPrefs
import dev.junjo.anchor.NoteTileService
import dev.junjo.anchor.QuickAddTileService
import dev.junjo.anchor.R
import dev.junjo.anchor.clockTimeMinutes
import dev.junjo.anchor.durationText
import dev.junjo.anchor.TripTileService
import dev.junjo.anchor.anchor.Anchors
import dev.junjo.anchor.anchor.UsageTracker
import dev.junjo.anchor.calendar.Briefings
import dev.junjo.anchor.calendar.CalendarAlerts
import dev.junjo.anchor.calendar.CalendarChangeJobService
import dev.junjo.anchor.calendar.DeviceCalendars
import dev.junjo.anchor.data.Backup
import dev.junjo.anchor.data.today
import dev.junjo.anchor.notify.Notifications
import dev.junjo.anchor.overlay.FloatingGoals
import dev.junjo.anchor.widget.DayRollover
import dev.junjo.anchor.widget.Widgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class SetupItem(val title: String, val why: String, val button: String, val fix: () -> Unit)

/** One-time checklist for the Android settings the app needs to work well. Disappears when done. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SetupCard(refresh: Int, modifier: Modifier, onWidgetUnsupported: () -> Unit) {
    val ctx = LocalContext.current
    var hidden by remember(refresh) { mutableStateOf(AppPrefs.setupHidden(ctx)) }
    val items = remember(refresh) { setupItems(ctx, onWidgetUnsupported) }
    if (hidden || items.isEmpty()) return

    Surface(
        modifier.fillMaxWidth().padding(bottom = 16.dp),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Setup", style = MaterialTheme.typography.titleLargeEmphasized, modifier = Modifier.weight(1f))
                TextButton(onClick = { AppPrefs.setSetupHidden(ctx, true); hidden = true }, shapes = ButtonDefaults.shapes()) {
                    Text("Hide")
                }
            }
            items.forEach { item ->
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.titleSmall)
                        Text(item.why, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.width(12.dp))
                    FilledTonalButton(onClick = item.fix, shapes = ButtonDefaults.shapes()) { Text(item.button) }
                }
            }
        }
    }
}

@SuppressLint("BatteryLife")
private fun setupItems(ctx: Context, onWidgetUnsupported: () -> Unit): List<SetupItem> = buildList {
    val pkg = ctx.packageName
    fun open(intent: Intent) = runCatching { ctx.startActivity(intent) }

    if (!Notifications.canPost(ctx)) add(
        SetupItem("Allow notifications", "Timers, alarms and your list on the lock screen need them.", "Allow") {
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg))
        },
    )
    if (Build.VERSION.SDK_INT >= 34 && !ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()) add(
        SetupItem("Allow full-screen alarms", "So “time's up” fills the screen even when the phone is locked.", "Allow") {
            open(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$pkg")))
        },
    )
    if (Build.VERSION.SDK_INT >= 36 && Notifications.canPost(ctx) &&
        !NotificationManagerCompat.from(ctx).canPostPromotedNotifications()
    ) add(
        SetupItem("Show timers as Live Updates", "The countdown sits in the status bar and on top of your notifications.", "Allow") {
            open(Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg))
        },
    )
    if (!FloatingGoals.isOn(ctx)) add(
        SetupItem("Keep your list floating on screen", "A small bubble over every app shows your top to-do and the timer.", "Turn on") {
            FloatingGoals.enable(ctx)
        },
    )
    if (!Widgets.isPlaced(ctx)) add(
        SetupItem("Put your list on the home screen", "A widget keeps them in sight, so you don't have to remember to look.", "Add") {
            if (!Widgets.requestPin(ctx)) onWidgetUnsupported()
        },
    )
    if (!ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(pkg)) add(
        SetupItem("Keep timers on time", "Lets timers and the bubble keep running when the phone tries to save battery.", "Allow") {
            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg")))
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SettingsSection(refresh: Int, onShowSetup: () -> Unit, onMessage: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var goalsNotification by remember { mutableStateOf(AppPrefs.goalsNotification(ctx)) }
    val goalsBypassDnd = remember(refresh) { Notifications.goalsBypassDnd(ctx) }
    var bubble by remember(refresh) { mutableStateOf(FloatingGoals.isOn(ctx)) }
    var bubbleNudge by remember { mutableStateOf(AppPrefs.bubbleNudge(ctx)) }
    val usageAccess = remember(refresh) { UsageTracker.hasPermission(ctx) }
    val antiDriftPref by AppPrefs.antiDriftFlow.collectAsState()
    val antiDriftOn = usageAccess && antiDriftPref
    val newTodoAtTop by AppPrefs.newTodoAtTopFlow.collectAsState()
    val snoozeMins by AppPrefs.snoozeMinutesFlow.collectAsState()
    val delayDescription = "Default Focus start delay and snooze time for reminders and pinned pills."
    var pickingSnooze by rememberSaveable { mutableStateOf(false) }
    var pickingSnoozeCustom by rememberSaveable { mutableStateOf(false) }
    var calendarGranted by remember(refresh) { mutableStateOf(DeviceCalendars.hasPermission(ctx)) }
    var calendarsExpanded by remember { mutableStateOf(false) }
    val hiddenCalendars by AppPrefs.hiddenCalendarsFlow.collectAsState()
    var deviceCalendars by remember { mutableStateOf<List<dev.junjo.anchor.calendar.DeviceCalendar>>(emptyList()) }
    LaunchedEffect(calendarGranted, refresh) {
        deviceCalendars = if (calendarGranted) {
            withContext(Dispatchers.IO) { DeviceCalendars.listCalendars(ctx) }
        } else emptyList()
    }
    var morningMins by remember { mutableIntStateOf(AppPrefs.morningBriefingMinutes(ctx)) }
    var eveningMins by remember { mutableIntStateOf(AppPrefs.eveningBriefingMinutes(ctx)) }
    var pickingBriefing by rememberSaveable { mutableStateOf<String?>(null) }

    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        calendarGranted = ok || DeviceCalendars.hasPermission(ctx)
        if (calendarGranted) {
            CalendarChangeJobService.sync(ctx)
            Widgets.refresh(ctx, scheduleBoundary = true)
            scope.launch(Dispatchers.IO) { Briefings.evaluateAll(ctx) }
        }
    }

    if (pickingSnooze) {
        AlertDialog(
            onDismissRequest = { pickingSnooze = false },
            title = { Text("Start in / snooze") },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Text(
                        delayDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(14.dp))
                    DurationRow(
                        presets = AppPrefs.SNOOZE_PRESETS,
                        selected = snoozeMins,
                        onSelect = {
                            AppPrefs.setSnoozeMinutes(ctx, it)
                            pickingSnooze = false
                        },
                        onOther = {
                            pickingSnooze = false
                            pickingSnoozeCustom = true
                        },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { pickingSnooze = false }, shapes = ButtonDefaults.shapes()) { Text("Done") }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        )
    }

    if (pickingSnoozeCustom) {
        DurationDialog(
            title = "Start in / snooze",
            initialMinutes = snoozeMins,
            maxMinutes = AppPrefs.MAX_SNOOZE_MINUTES,
            onDismiss = { pickingSnoozeCustom = false },
            onPick = { mins ->
                AppPrefs.setSnoozeMinutes(ctx, mins)
                pickingSnoozeCustom = false
            },
        )
    }

    pickingBriefing?.let { which ->
        val cur = if (which == "morning") morningMins else eveningMins
        val tp = rememberTimePickerState(
            initialHour = (cur / 60).coerceIn(0, 23),
            initialMinute = cur % 60,
            is24Hour = true,
        )
        ClockTimeDialog(
            title = if (which == "morning") "Morning briefing" else "Evening check",
            state = tp,
            onDismiss = { pickingBriefing = null },
            onConfirm = {
                val m = tp.hour * 60 + tp.minute
                if (which == "morning") {
                    morningMins = m
                    AppPrefs.setMorningBriefingMinutes(ctx, m)
                    CalendarAlerts.scheduleAll(ctx)
                    Briefings.scheduleMorning(ctx)
                    scope.launch(Dispatchers.IO) { Briefings.evaluateMorning(ctx) }
                } else {
                    eveningMins = m
                    AppPrefs.setEveningBriefingMinutes(ctx, m)
                    Briefings.scheduleEvening(ctx)
                    DayRollover.schedule(ctx, force = true)
                    scope.launch(Dispatchers.IO) { Briefings.evaluateEvening(ctx) }
                }
                pickingBriefing = null
            },
        )
    }

    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val json = Backup.exportJson()
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                        ?: error("Could not open destination")
                }.isSuccess
            }
            onMessage(if (ok) "Backup saved" else "Couldn't save backup")
        }
    }

    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                        ?: error("Could not read file")
                    Backup.importJson(raw)
                }
            }
            onMessage(result.fold(onSuccess = { it.message() }, onFailure = { "Couldn't read that backup file" }))
        }
    }

    Column(Modifier.padding(top = 8.dp)) {
        Text(
            "Always in sight",
            style = MaterialTheme.typography.titleMediumEmphasized,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
        )
        val alwaysCount = if (goalsNotification || bubble) 7 else 6
        var idx = 0
        SettingRow(
            title = "Floating bubble",
            about = "A small pill over every app with your top to-do, or the countdown while a timer runs. Tap it for your list; drag it anywhere, or push it off the side to tuck it into the edge. Long-press to 1-tap Anchor.",
            checked = bubble,
            shape = segmentShape(idx++, alwaysCount),
        ) {
            bubble = it
            if (it) FloatingGoals.enable(ctx) else FloatingGoals.disable(ctx)
        }
        Spacer(Modifier.height(2.dp))
        SettingRow(
            title = "Nudge tucked bubble",
            about = "Briefly flashes the tucked edge tab red every few minutes while you still have open to-dos.",
            checked = bubbleNudge,
            shape = segmentShape(idx++, alwaysCount),
        ) {
            bubbleNudge = it
            AppPrefs.setBubbleNudge(ctx, it)
        }
        Spacer(Modifier.height(2.dp))
        SettingRow(
            title = "Your list in notifications",
            about = "Shows your list on the lock screen and lets you add a to-do from the notification shade.",
            checked = goalsNotification,
            shape = segmentShape(idx++, alwaysCount),
        ) {
            goalsNotification = it
            AppPrefs.setGoalsNotification(ctx, it)
        }
        if (goalsNotification || bubble) {
            Spacer(Modifier.height(2.dp))
            Surface(shape = segmentShape(idx++, alwaysCount), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .clickable(role = Role.Button, onClickLabel = "Open notification channel settings") {
                            Notifications.openGoalsChannelSettings(ctx)
                        }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Stay visible in DND & Bedtime", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (goalsBypassDnd) {
                                "Override Do Not Disturb is on. Silent alarm category keeps your list pinned through DND and Bedtime mode."
                            } else {
                                "Silent alarm category is on. Tap to enable “Override Do Not Disturb” on the To-do list channel so Android never hides it."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    FilledTonalButton(
                        onClick = { Notifications.openGoalsChannelSettings(ctx) },
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(if (goalsBypassDnd) "On" else "Allow") }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        SettingRow(
            title = "Anchor anti-drift",
            about = when {
                antiDriftOn -> "Captures your app on 1-tap Anchor and catches chain-hop drift locally (zero polling when idle)."
                usageAccess -> "Off — Anchor still saves manual or shared checkpoints without watching app switches."
                else -> "Needs Usage Access (100% local) to capture your current app and stop chain-hop drift. On Android 15+ sideloads, allow restricted settings in App info first if greyed out."
            },
            checked = antiDriftOn,
            shape = segmentShape(idx++, alwaysCount),
        ) { on ->
            if (on) {
                AppPrefs.setAntiDrift(ctx, true)
                Anchors.onAntiDriftChanged()
                if (!usageAccess) UsageTracker.openPermissionSettings(ctx)
            } else {
                AppPrefs.setAntiDrift(ctx, false)
                Anchors.onAntiDriftChanged()
            }
        }
        Spacer(Modifier.height(2.dp))
        SettingRow(
            title = "New to-dos at top",
            about = "Quick Add defaults to the ${if (newTodoAtTop) "top" else "bottom"} of Today. You can change it for each to-do.",
            checked = newTodoAtTop,
            shape = segmentShape(idx++, alwaysCount),
        ) { AppPrefs.setNewTodoAtTop(ctx, it) }
        Spacer(Modifier.height(2.dp))
        Surface(shape = segmentShape(idx, alwaysCount), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .clickable(role = Role.Button, onClickLabel = "Change delay") { pickingSnooze = true }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Start in / snooze", style = MaterialTheme.typography.titleMedium)
                    Text(
                        delayDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                EditableSettingValue(durationText(snoozeMins))
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "Calendar & briefings",
            style = MaterialTheme.typography.titleMediumEmphasized,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
        )
        Surface(shape = segmentShape(0, 3), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (calendarGranted) calendarsExpanded = !calendarsExpanded
                            else calendarPermission.launch(Manifest.permission.READ_CALENDAR)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Phone calendars (offline)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (calendarGranted) {
                                "${deviceCalendars.count { it.id !in hiddenCalendars }} of ${deviceCalendars.size} shown · tap to pick"
                            } else {
                                "Read-only local access to your Google / work calendars already on this phone (zero internet)."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    FilledTonalButton(
                        onClick = {
                            if (calendarGranted) calendarsExpanded = !calendarsExpanded
                            else calendarPermission.launch(Manifest.permission.READ_CALENDAR)
                        },
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(if (calendarGranted) (if (calendarsExpanded) "Hide" else "Choose") else "Allow") }
                }
                if (calendarGranted && calendarsExpanded && deviceCalendars.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    deviceCalendars.forEach { cal ->
                        val shown = cal.id !in hiddenCalendars
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .toggleable(shown, role = Role.Switch) {
                                    AppPrefs.setCalendarVisible(ctx, cal.id, it)
                                    Widgets.refresh(ctx, scheduleBoundary = true)
                                    scope.launch(Dispatchers.IO) { Briefings.evaluateAll(ctx) }
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(cal.name, style = MaterialTheme.typography.bodyMedium)
                                if (cal.accountName.isNotBlank() && cal.accountName != cal.name) {
                                    Text(
                                        cal.accountName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Switch(checked = shown, onCheckedChange = null)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Surface(shape = segmentShape(1, 3), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .clickable(role = Role.Button, onClickLabel = "Change time") { pickingBriefing = "morning" }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Morning briefing", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Quiet daily notification & Home card with today’s events, to-dos, and low counters.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                EditableSettingValue(formatBriefingTime(morningMins))
            }
        }
        Spacer(Modifier.height(2.dp))
        Surface(shape = segmentShape(2, 3), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .clickable(role = Role.Button, onClickLabel = "Change time") { pickingBriefing = "evening" }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Evening check", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Quiet evening notification, Home card & pill previewing tomorrow’s plans and wake-up alarm.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                EditableSettingValue(formatBriefingTime(eveningMins))
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "Backup",
            style = MaterialTheme.typography.titleMediumEmphasized,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = { exportBackup.launch("anchor-${today()}.json") },
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.weight(1f),
            ) { Text("Export") }
            FilledTonalButton(
                onClick = { importBackup.launch(arrayOf("application/json", "text/plain", "*/*")) },
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.weight(1f),
            ) { Text("Import") }
        }
        Spacer(Modifier.height(8.dp))
        if (Build.VERSION.SDK_INT >= 33) {
            TextButton(onClick = { requestTile(ctx, QuickAddTileService::class.java, R.string.tile_label, R.drawable.ic_add) }, shapes = ButtonDefaults.shapes()) {
                Text("Add an “Add” button to Quick Settings")
            }
            TextButton(onClick = { requestTile(ctx, NoteTileService::class.java, R.string.note_tile_label, R.drawable.ic_note) }, shapes = ButtonDefaults.shapes()) {
                Text("Add a “Note” button to Quick Settings")
            }
            TextButton(onClick = { requestTile(ctx, TripTileService::class.java, R.string.trip_tile_label, R.drawable.ic_trip) }, shapes = ButtonDefaults.shapes()) {
                Text("Add an “In&Out” button to Quick Settings")
            }
            TextButton(onClick = { requestTile(ctx, AnchorTileService::class.java, R.string.anchor_tile_label, R.drawable.ic_anchor) }, shapes = ButtonDefaults.shapes()) {
                Text("Add an “Anchor” button to Quick Settings")
            }
        }
        if (AppPrefs.setupHidden(ctx)) {
            TextButton(onClick = { AppPrefs.setSetupHidden(ctx, false); onShowSetup() }, shapes = ButtonDefaults.shapes()) {
                Text("Show setup checklist")
            }
        }
    }
}

@Composable
private fun EditableSettingValue(value: String) {
    Text(value, style = MaterialTheme.typography.titleSmallEmphasized, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.width(6.dp))
    Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
}

@Composable
private fun SettingRow(
    title: String,
    about: String,
    checked: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
    onChange: (Boolean) -> Unit,
) {
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(16.dp))
            Switch(checked = checked, onCheckedChange = null)
        }
    }
}

@RequiresApi(33)
private fun requestTile(ctx: Context, tile: Class<*>, label: Int, icon: Int) {
    ctx.getSystemService(StatusBarManager::class.java).requestAddTileService(
        ComponentName(ctx, tile),
        ctx.getString(label),
        SystemIcon.createWithResource(ctx, icon),
        ctx.mainExecutor,
    ) { }
}

private fun formatBriefingTime(minutesSinceMidnight: Int): String =
    clockTimeMinutes(minutesSinceMidnight)

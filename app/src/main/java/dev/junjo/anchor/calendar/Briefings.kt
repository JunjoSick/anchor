package dev.junjo.anchor.calendar

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import androidx.core.app.NotificationCompat
import dev.junjo.anchor.AnchorApp
import dev.junjo.anchor.AppPrefs
import dev.junjo.anchor.R
import dev.junjo.anchor.clockTime
import dev.junjo.anchor.data.Counter
import dev.junjo.anchor.data.CounterStore
import dev.junjo.anchor.data.ReminderStore
import dev.junjo.anchor.data.TodoStore
import dev.junjo.anchor.data.active
import dev.junjo.anchor.notify.Notifications
import dev.junjo.anchor.overlay.FloatingGoals
import dev.junjo.anchor.reminders.Reminders
import dev.junjo.anchor.timer.FocusTimer
import dev.junjo.anchor.widget.Widgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Active silent Morning `Today` briefing state (notification + Home card). */
data class MorningPending(
    val date: LocalDate,
    val todayItems: List<ScheduleItem>,
    val routineItems: List<ScheduleItem>,
    val freeGap: String?,
    val horizon: List<ScheduleItem>,
    val openTodoCount: Int,
    val lowCounters: List<Counter>,
)

/** Active silent Evening `Tomorrow` briefing state (notification + Home card + overlay pill/card). */
data class TomorrowPending(
    val date: LocalDate,
    val earliest: ScheduleItem?,
    val schedule: DaySchedule,
    val wakeAlarm: WakeAlarmStatus?,
    val openTodoCount: Int = 0,
    val lowCounters: List<Counter> = emptyList(),
    val snoozedUntil: Long = 0L,
    val showOverlayNow: Boolean = false,
) {
    fun isSnoozed(nowMs: Long = System.currentTimeMillis()): Boolean = snoozedUntil > nowMs
}

/**
 * Manages both scheduled daily reports:
 * - **Morning (`Today`)**: scheduled exact alarm -> quiet notification + Home card covering
 *   today's events, reminders/routines, open to-dos, horizon heads-ups, and low-stock counters.
 * - **Evening (`Tomorrow`)**: scheduled exact alarm -> quiet notification + Home card +
 *   optional untuckable amber pill / unlock-or-charger overlay covering tomorrow's events,
 *   reminders, routines, open to-dos, low-stock counters, and automatic wake-alarm verification.
 */
object Briefings {
    const val ACTION_MORNING = "dev.junjo.anchor.briefing.MORNING"
    const val ACTION_EVENING = "dev.junjo.anchor.briefing.EVENING"
    const val ACTION_ACK_MORNING = "dev.junjo.anchor.briefing.ACK_MORNING"
    const val ACTION_ACK_EVENING = "dev.junjo.anchor.briefing.ACK_EVENING"

    /**
     * Tolerance for early AlarmManager delivery jitter: if an alarm fires up to 60 s before the
     * exact scheduled millisecond, we still accept it as due and schedule the next day cleanly.
     */
    internal const val EARLY_TOLERANCE_MS = 60_000L

    private val _morningPending = MutableStateFlow<MorningPending?>(null)
    val morningPending: StateFlow<MorningPending?> = _morningPending.asStateFlow()

    private val _tomorrowPending = MutableStateFlow<TomorrowPending?>(null)
    val tomorrowPending: StateFlow<TomorrowPending?> = _tomorrowPending.asStateFlow()

    val isPending: Boolean get() = _tomorrowPending.value != null

    /** Pure helper: next daily trigger instant, ensuring at least [minLeadSeconds] ahead of [now]. */
    internal fun nextDailyRun(
        minutesSinceMidnight: Int,
        now: ZonedDateTime = ZonedDateTime.now(),
        minLeadSeconds: Long = 0L,
    ): Long {
        val clamped = minutesSinceMidnight.coerceIn(0, 23 * 60 + 59)
        val targetTime = LocalTime.of(clamped / 60, clamped % 60)
        val cutoff = now.plusSeconds(minLeadSeconds)
        val todayAt = now.toLocalDate().atTime(targetTime).atZone(now.zone)
        val target = if (todayAt.isAfter(cutoff)) {
            todayAt
        } else {
            now.toLocalDate().plusDays(1).atTime(targetTime).atZone(now.zone)
        }
        return target.toInstant().toEpochMilli()
    }

    /** True once [nowMs] has reached [targetAtMs] (allowing small early-delivery AlarmManager jitter). */
    internal fun isDueAt(nowMs: Long, targetAtMs: Long): Boolean =
        nowMs + EARLY_TOLERANCE_MS >= targetAtMs

    fun todayMorningAt(ctx: Context, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): Long {
        val mins = AppPrefs.morningBriefingMinutes(ctx)
        return today.atTime(LocalTime.of(mins / 60, mins % 60)).atZone(zone).toInstant().toEpochMilli()
    }

    fun todayEveningAt(ctx: Context, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): Long {
        val mins = AppPrefs.eveningBriefingMinutes(ctx)
        return today.atTime(LocalTime.of(mins / 60, mins % 60)).atZone(zone).toInstant().toEpochMilli()
    }

    /** True when today's Morning `Today` briefing card should appear above To-dos on Home. */
    fun shouldShowMorningCard(
        ctx: Context,
        today: LocalDate,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (AppPrefs.todayAckDate(ctx) == today.toString()) return false
        return isDueAt(nowMs, todayMorningAt(ctx, today, zone))
    }

    fun scheduleAll(ctx: Context) {
        scheduleMorning(ctx)
        scheduleEvening(ctx)
    }

    fun scheduleMorning(ctx: Context, minLeadSeconds: Long = 0L) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = morningBroadcast(ctx)
        am.cancel(pi)
        val at = nextDailyRun(AppPrefs.morningBriefingMinutes(ctx), minLeadSeconds = minLeadSeconds)
        scheduleExact(am, at, pi)
    }

    fun scheduleEvening(ctx: Context, minLeadSeconds: Long = 0L) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = eveningBroadcast(ctx)
        am.cancel(pi)
        val at = nextDailyRun(AppPrefs.eveningBriefingMinutes(ctx), minLeadSeconds = minLeadSeconds)
        scheduleExact(am, at, pi)
    }

    fun nextEveningRun(ctx: Context, now: ZonedDateTime = ZonedDateTime.now()): Long =
        nextDailyRun(AppPrefs.eveningBriefingMinutes(ctx), now = now)

    fun evaluateAll(ctx: Context, prefetchedDeviceEvents: List<DeviceEvent>? = null) {
        evaluateMorning(ctx, prefetchedDeviceEvents = prefetchedDeviceEvents)
        evaluateEvening(ctx, prefetchedDeviceEvents = prefetchedDeviceEvents)
    }

    /**
     * Evaluates today's Morning briefing at/after the configured morning hour.
     * Always posts a quiet notification and surfaces the Home card until acknowledged for [today],
     * even on days with no calendar events (summarizing routines, open to-dos, and low counters).
     */
    fun evaluateMorning(
        ctx: Context,
        prefetchedDeviceEvents: List<DeviceEvent>? = null,
    ) {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val today = LocalDate.now(zone)
        if (AppPrefs.todayAckDate(ctx) == today.toString()) {
            clearMorning(ctx)
            return
        }
        val morningAt = todayMorningAt(ctx, today, zone)
        if (!isDueAt(now, morningAt)) {
            if (_morningPending.value != null && _morningPending.value?.date != today) clearMorning(ctx)
            return
        }

        val deviceEvents = prefetchedDeviceEvents ?: DeviceCalendars.queryInstances(ctx, today, today.plusDays(7), zone)
        val schedule = Schedule.forDay(
            date = today,
            today = today,
            localEvents = EventStore.active(),
            deviceEvents = deviceEvents,
            reminders = ReminderStore.reminders.value,
            zone = zone,
            nowMs = now,
            includeRoutines = true,
        )
        val remaining = Schedule.remainingToday(schedule, now)
        val todayItems = remaining.filter { it.kind != ScheduleKind.ROUTINE }
        val routineItems = remaining.filter { it.kind == ScheduleKind.ROUTINE }
        val next = MorningPending(
            date = today,
            todayItems = todayItems,
            routineItems = routineItems,
            freeGap = schedule.gaps.firstOrNull()?.let { Schedule.formatGap(it, zone) },
            horizon = schedule.horizonHeadsUps.take(4),
            openTodoCount = TodoStore.todos.value.active().size,
            lowCounters = CounterStore.lowStock(),
        )
        if (next == _morningPending.value) return
        _morningPending.value = next
        postMorningNotification(ctx, next)
    }

    fun acknowledgeToday(ctx: Context, today: LocalDate = LocalDate.now()) {
        AppPrefs.setTodayAckDate(ctx, today.toString())
        clearMorning(ctx)
    }

    /**
     * Evaluates tomorrow's Evening briefing at/after the configured evening hour.
     * Always delivers via quiet notification + Home card (plus untuckable overlay pill &
     * unlock/charger gate when overlay is available), even if tomorrow has only all-day items,
     * reminders/routines, open to-dos, or is completely open.
     */
    fun evaluateEvening(
        ctx: Context,
        forceOverlay: Boolean = false,
        prefetchedDeviceEvents: List<DeviceEvent>? = null,
    ) {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val today = LocalDate.now(zone)
        val tomorrow = today.plusDays(1)
        if (AppPrefs.tomorrowAckDate(ctx) == tomorrow.toString()) {
            clearEvening(ctx)
            return
        }
        val eveningAt = todayEveningAt(ctx, today, zone)
        if (!forceOverlay && !isDueAt(now, eveningAt)) {
            if (_tomorrowPending.value != null && _tomorrowPending.value?.date != tomorrow) clearEvening(ctx)
            return
        }

        val deviceEvents = prefetchedDeviceEvents ?: DeviceCalendars.queryInstances(ctx, tomorrow, tomorrow, zone)
        val schedule = Schedule.forDay(
            date = tomorrow,
            today = today,
            localEvents = EventStore.active(),
            deviceEvents = deviceEvents,
            reminders = ReminderStore.reminders.value,
            zone = zone,
            nowMs = now,
            includeRoutines = true,
        )
        // Wake-alarm verification prioritizes timed calendar events, falling back to timed one-off reminders.
        val earliest = Schedule.earliestTimedItem(schedule)
            ?: schedule.items
                .filter { !it.allDay && it.startAt != null && it.kind == ScheduleKind.REMINDER_ONCE }
                .minByOrNull { it.startAt!! }
        val wakeStatus = earliest?.startAt?.let { checkWakeAlarm(ctx, tomorrow, it, zone) }
        val existing = _tomorrowPending.value
        val persistedSnooze = AppPrefs.tomorrowSnoozedUntil(ctx).takeIf { it > now } ?: 0L
        val snoozedUntil = maxOf(
            existing?.takeIf { it.date == tomorrow }?.snoozedUntil ?: 0L,
            persistedSnooze,
        )
        val next = TomorrowPending(
            date = tomorrow,
            earliest = earliest,
            schedule = schedule,
            wakeAlarm = wakeStatus,
            openTodoCount = TodoStore.todos.value.active().size,
            lowCounters = CounterStore.lowStock(),
            snoozedUntil = snoozedUntil,
            showOverlayNow = forceOverlay || (existing?.takeIf { it.date == tomorrow }?.showOverlayNow == true),
        )
        if (next == existing) return
        _tomorrowPending.value = next
        postEveningNotification(ctx, next)
        FloatingGoals.sync(ctx)
        Widgets.refresh(ctx)
    }

    /** Called by `FloatingGoalsService` on `ACTION_USER_PRESENT` or `ACTION_POWER_CONNECTED` while pending. */
    fun triggerOverlayOnInteraction(ctx: Context) {
        val cur = _tomorrowPending.value ?: return
        val now = System.currentTimeMillis()
        if (cur.isSnoozed(now)) return
        val zone = ZoneId.systemDefault()
        if (LocalDate.now(zone).plusDays(1) != cur.date) {
            clearEvening(ctx)
            return
        }
        val freshWake = cur.earliest?.startAt?.let { checkWakeAlarm(ctx, cur.date, it, zone) }
        _tomorrowPending.value = cur.copy(
            wakeAlarm = freshWake,
            openTodoCount = TodoStore.todos.value.active().size,
            lowCounters = CounterStore.lowStock(),
            showOverlayNow = true,
        )
    }

    /** Opens the Tomorrow card immediately (e.g. tapping the amber pill). */
    fun openOverlay(ctx: Context) {
        val cur = _tomorrowPending.value ?: return
        val zone = ZoneId.systemDefault()
        val freshWake = cur.earliest?.startAt?.let { checkWakeAlarm(ctx, cur.date, it, zone) }
        AppPrefs.setTomorrowSnoozedUntil(ctx, 0L)
        _tomorrowPending.value = cur.copy(
            wakeAlarm = freshWake,
            openTodoCount = TodoStore.todos.value.active().size,
            lowCounters = CounterStore.lowStock(),
            snoozedUntil = 0L,
            showOverlayNow = true,
        )
    }

    fun acknowledgeTomorrow(ctx: Context, tomorrow: LocalDate = LocalDate.now().plusDays(1)) {
        val targetDate = _tomorrowPending.value?.date ?: tomorrow
        AppPrefs.setTomorrowAckDate(ctx, targetDate.toString())
        AppPrefs.setTomorrowSnoozedUntil(ctx, 0L)
        clearEvening(ctx)
    }

    fun snoozeTomorrow(ctx: Context, minutes: Int = 60) {
        val cur = _tomorrowPending.value ?: return
        val until = System.currentTimeMillis() + minutes * 60_000L
        AppPrefs.setTomorrowSnoozedUntil(ctx, until)
        _tomorrowPending.value = cur.copy(
            snoozedUntil = until,
            showOverlayNow = false,
        )
    }

    fun addPrepTodo(ctx: Context) {
        val cur = _tomorrowPending.value ?: return
        val target = cur.earliest ?: cur.schedule.items.firstOrNull() ?: return
        val time = target.startAt?.let { clockTime(it) }.orEmpty()
        val text = if (time.isNotEmpty()) "Prep for ${target.title} ($time)" else "Prep for ${target.title}"
        TodoStore.add(text, putFirst = true)
    }

    fun openSetWakeAlarm(ctx: Context, hour: Int, minute: Int, label: String) {
        val setIntent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(setIntent) }
            .onFailure { openShowAlarms(ctx) }
    }

    fun openShowAlarms(ctx: Context) {
        runCatching {
            ctx.startActivity(
                Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private fun checkWakeAlarm(ctx: Context, tomorrow: LocalDate, earliestStartAt: Long, zone: ZoneId): WakeAlarmStatus {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val nextClock = am.nextAlarmClock
        val ownAlarms = buildList {
            val timer = FocusTimer.state.value
            if (timer.status == FocusTimer.Status.RUNNING && timer.endAt > 0L) add(timer.endAt)
            ReminderStore.reminders.value
                .filter { !it.deleted && it.enabled && it.alarm && !it.onDemand }
                .forEach { r -> Reminders.next(r)?.let(::add) }
            CalendarAlerts.nextOwnAlarmTime(ctx)?.let(::add)
        }
        return Schedule.verifyWakeAlarm(
            nextAlarmTriggerMs = nextClock?.triggerTime,
            creatorPackage = nextClock?.showIntent?.creatorPackage,
            ownPackage = ctx.packageName,
            ownAlarmTimesMs = ownAlarms,
            tomorrowDate = tomorrow,
            earliestEventStartAt = earliestStartAt,
            zone = zone,
        )
    }

    private fun postMorningNotification(ctx: Context, pending: MorningPending) {
        val parts = buildList {
            if (pending.todayItems.isNotEmpty()) {
                add(if (pending.todayItems.size == 1) "1 event" else "${pending.todayItems.size} events")
            }
            if (pending.openTodoCount > 0) {
                add(if (pending.openTodoCount == 1) "1 to-do" else "${pending.openTodoCount} to-dos")
            }
            if (pending.lowCounters.isNotEmpty()) {
                add("${pending.lowCounters.size} low")
            }
        }
        val title = if (parts.isEmpty()) "Today · Day is open" else "Today · ${parts.joinToString(" · ")}"
        val lines = buildList {
            pending.todayItems.take(3).forEach { item ->
                val t = if (item.allDay) "All day" else item.startAt?.let { clockTime(it) }.orEmpty()
                add("$t ${item.title}".trim())
            }
            if (pending.todayItems.isEmpty() && pending.routineItems.isNotEmpty()) {
                pending.routineItems.take(2).forEach { item ->
                    val t = item.startAt?.let { clockTime(it) }.orEmpty()
                    add("🔁 $t ${item.title}".trim())
                }
            }
            if (pending.lowCounters.isNotEmpty()) {
                val lowText = pending.lowCounters.take(2).joinToString(", ") {
                    "${it.displayName(revealed = false)} (${it.count})"
                }
                add("⚠ Low stock: $lowText")
            }
            if (pending.freeGap != null) add("Open: ${pending.freeGap}")
            if (isEmpty()) {
                add(
                    if (pending.openTodoCount > 0) "${pending.openTodoCount} open on your list"
                    else "No events or to-dos scheduled yet",
                )
            }
        }
        val style = NotificationCompat.InboxStyle().also { s -> lines.forEach { s.addLine(it) } }
        val notif = NotificationCompat.Builder(ctx, Notifications.CH_MORNING)
            .setSmallIcon(R.drawable.ic_calendar)
            .setContentTitle(title)
            .setContentText(lines.first())
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(Notifications.openApp(ctx))
            .addAction(R.drawable.ic_check, "Got it", ackBroadcast(ctx, ACTION_ACK_MORNING, 21_002))
            .build()
        Notifications.post(ctx, Notifications.ID_MORNING, notif)
    }

    private fun postEveningNotification(ctx: Context, pending: TomorrowPending) {
        val earliest = pending.earliest
        val title = when {
            earliest != null -> {
                val time = earliest.startAt?.let { clockTime(it) }.orEmpty()
                "Tomorrow · Earliest $time — ${earliest.title}"
            }
            pending.schedule.items.isNotEmpty() -> {
                val count = pending.schedule.items.size
                "Tomorrow · $count ${if (count == 1) "item" else "items"} planned"
            }
            else -> "Tomorrow · Schedule is open"
        }
        val lines = buildList {
            when (val w = pending.wakeAlarm) {
                is WakeAlarmStatus.SetBefore -> add("✓ Morning alarm detected (~${clockTime(w.triggerMs)})")
                is WakeAlarmStatus.MaskedByAnchor -> add("Check your morning alarm (an Anchor alarm is earlier)")
                is WakeAlarmStatus.MissingOrLate -> {
                    val time = earliest?.startAt?.let { clockTime(it) }.orEmpty()
                    add("⚠ No morning alarm before $time")
                }
                null -> Unit
            }
            pending.schedule.items.take(3).forEach { item ->
                val t = if (item.allDay) "All day" else item.startAt?.let { clockTime(it) }.orEmpty()
                add("$t ${item.title}".trim())
            }
            if (pending.lowCounters.isNotEmpty()) {
                val lowText = pending.lowCounters.take(2).joinToString(", ") {
                    "${it.displayName(revealed = false)} (${it.count})"
                }
                add("⚠ Low stock: $lowText")
            }
            if (pending.openTodoCount > 0) {
                add("${pending.openTodoCount} still open from today")
            }
            if (isEmpty()) add("Nothing scheduled for tomorrow")
        }
        val style = NotificationCompat.InboxStyle().also { s -> lines.forEach { s.addLine(it) } }
        val notif = NotificationCompat.Builder(ctx, Notifications.CH_TOMORROW)
            .setSmallIcon(R.drawable.ic_calendar)
            .setContentTitle(title)
            .setContentText(lines.first())
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(pending.wakeAlarm is WakeAlarmStatus.MissingOrLate)
            .setOnlyAlertOnce(true)
            .setAutoCancel(pending.wakeAlarm !is WakeAlarmStatus.MissingOrLate)
            .setContentIntent(Notifications.openApp(ctx))
            .addAction(R.drawable.ic_check, "Got it", ackBroadcast(ctx, ACTION_ACK_EVENING, 21_003))
            .build()
        Notifications.post(ctx, Notifications.ID_TOMORROW, notif)
    }

    private fun clearMorning(ctx: Context) {
        _morningPending.value = null
        Notifications.cancel(ctx, Notifications.ID_MORNING)
    }

    private fun clearEvening(ctx: Context) {
        val hadPending = _tomorrowPending.value != null
        _tomorrowPending.value = null
        Notifications.cancel(ctx, Notifications.ID_TOMORROW)
        if (hadPending) {
            FloatingGoals.sync(ctx)
            Widgets.refresh(ctx)
        }
    }

    private fun scheduleExact(am: AlarmManager, at: Long, pi: PendingIntent) {
        if (am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun morningBroadcast(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(
            ctx,
            21_001,
            Intent(ctx, BriefingReceiver::class.java).setAction(ACTION_MORNING),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun eveningBroadcast(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(
            ctx,
            21_000,
            Intent(ctx, BriefingReceiver::class.java).setAction(ACTION_EVENING),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun ackBroadcast(ctx: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            ctx,
            requestCode,
            Intent(ctx, BriefingReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}

class BriefingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            Briefings.ACTION_MORNING -> {
                // Schedule tomorrow cleanly (>= 2 min ahead) so early delivery jitter never re-fires today.
                Briefings.scheduleMorning(app, minLeadSeconds = 120L)
                val pending = goAsync()
                AnchorApp.scope.launch(Dispatchers.IO) {
                    try {
                        Briefings.evaluateMorning(app)
                    } finally {
                        pending.finish()
                    }
                }
            }
            Briefings.ACTION_EVENING -> {
                Briefings.scheduleEvening(app, minLeadSeconds = 120L)
                val pending = goAsync()
                AnchorApp.scope.launch(Dispatchers.IO) {
                    try {
                        Briefings.evaluateEvening(app)
                    } finally {
                        pending.finish()
                    }
                }
            }
            Briefings.ACTION_ACK_MORNING -> Briefings.acknowledgeToday(app)
            Briefings.ACTION_ACK_EVENING -> Briefings.acknowledgeTomorrow(app)
        }
    }
}

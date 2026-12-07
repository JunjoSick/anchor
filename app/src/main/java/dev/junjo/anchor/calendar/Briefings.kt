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
import dev.junjo.anchor.data.ReminderStore
import dev.junjo.anchor.data.TodoStore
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

/** Armed silent evening briefing state when tomorrow has one or more timed commitments. */
data class TomorrowPending(
    val date: LocalDate,
    val earliest: ScheduleItem,
    val schedule: DaySchedule,
    val wakeAlarm: WakeAlarmStatus,
    val snoozedUntil: Long = 0L,
    val showOverlayNow: Boolean = false,
) {
    fun isSnoozed(nowMs: Long = System.currentTimeMillis()): Boolean = snoozedUntil > nowMs
}

/**
 * Manages the silent Morning `Today` briefing (Home card) and the silent-but-unmissable Evening
 * `Tomorrow` check (amber untuckable pill + `USER_PRESENT`/`POWER_CONNECTED` silent gate +
 * automatic Android `getNextAlarmClock()` wake-alarm verification).
 */
object Briefings {
    const val ACTION_EVENING = "dev.junjo.anchor.briefing.EVENING"

    private val _tomorrowPending = MutableStateFlow<TomorrowPending?>(null)
    val tomorrowPending: StateFlow<TomorrowPending?> = _tomorrowPending.asStateFlow()

    val isPending: Boolean get() = _tomorrowPending.value != null

    /** True when today's silent Morning `Today` briefing card should appear above To-dos on Home. */
    fun shouldShowMorningCard(ctx: Context, today: LocalDate, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (AppPrefs.todayAckDate(ctx) == today.toString()) return false
        val mins = AppPrefs.morningBriefingMinutes(ctx)
        val morningAt = today.atTime(LocalTime.of(mins / 60, mins % 60)).atZone(zone).toInstant().toEpochMilli()
        return nowMs >= morningAt
    }

    fun acknowledgeToday(ctx: Context, today: LocalDate = LocalDate.now()) {
        AppPrefs.setTodayAckDate(ctx, today.toString())
    }

    /** Schedules the single daily AlarmManager trigger for the user's evening Tomorrow check time. */
    fun scheduleEvening(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = eveningBroadcast(ctx)
        am.cancel(pi)
        val at = nextEveningRun(ctx)
        if (am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    fun nextEveningRun(ctx: Context, now: ZonedDateTime = ZonedDateTime.now()): Long {
        val mins = AppPrefs.eveningBriefingMinutes(ctx)
        val targetTime = LocalTime.of(mins / 60, mins % 60)
        val todayAt = now.toLocalDate().atTime(targetTime).atZone(now.zone)
        val target = if (todayAt.isAfter(now)) todayAt else now.toLocalDate().plusDays(1).atTime(targetTime).atZone(now.zone)
        return target.toInstant().toEpochMilli()
    }

    fun todayEveningAt(ctx: Context, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): Long {
        val mins = AppPrefs.eveningBriefingMinutes(ctx)
        return today.atTime(LocalTime.of(mins / 60, mins % 60)).atZone(zone).toInstant().toEpochMilli()
    }

    /**
     * Evaluates tomorrow's schedule at/after the evening briefing hour.
     * Smart-escalation: stays completely silent if tomorrow has NO timed events; otherwise arms
     * the amber untuckable pill, lock-screen silent card, and unlock/charger gate.
     * Pass [prefetchedDeviceEvents] when the caller already queried CalendarContract off the main thread.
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
            clearPending(ctx)
            return
        }
        val eveningAt = todayEveningAt(ctx, today, zone)
        if (now < eveningAt && !forceOverlay) return

        val deviceEvents = prefetchedDeviceEvents ?: DeviceCalendars.queryInstances(ctx, tomorrow, tomorrow, zone)
        val schedule = Schedule.forDay(
            date = tomorrow,
            today = today,
            localEvents = EventStore.active(),
            deviceEvents = deviceEvents,
            reminders = ReminderStore.reminders.value,
            zone = zone,
            nowMs = now,
            includeRoutines = false,
        )
        val earliest = Schedule.earliestTimedItem(schedule)
        val earliestStartAt = earliest?.startAt
        if (earliest == null || earliestStartAt == null) {
            clearPending(ctx)
            return
        }
        val wakeStatus = checkWakeAlarm(ctx, tomorrow, earliestStartAt, zone)
        val existing = _tomorrowPending.value
        val next = TomorrowPending(
            date = tomorrow,
            earliest = earliest,
            schedule = schedule,
            wakeAlarm = wakeStatus,
            snoozedUntil = existing?.takeIf { it.date == tomorrow }?.snoozedUntil ?: 0L,
            showOverlayNow = forceOverlay || (existing?.takeIf { it.date == tomorrow }?.showOverlayNow == true),
        )
        if (next == existing) return
        _tomorrowPending.value = next
        postSilentNotification(ctx, next)
        FloatingGoals.sync(ctx)
        Widgets.refresh(ctx)
    }

    /** Called by `FloatingGoalsService` on `ACTION_USER_PRESENT` or `ACTION_POWER_CONNECTED` while pending. */
    fun triggerOverlayOnInteraction(ctx: Context) {
        val cur = _tomorrowPending.value ?: return
        val now = System.currentTimeMillis()
        if (cur.isSnoozed(now)) return
        // Re-check tomorrow date and live wake alarm right before showing.
        val zone = ZoneId.systemDefault()
        if (LocalDate.now(zone).plusDays(1) != cur.date) {
            clearPending(ctx)
            return
        }
        val earliestStartAt = cur.earliest.startAt ?: return
        val freshWake = checkWakeAlarm(ctx, cur.date, earliestStartAt, zone)
        _tomorrowPending.value = cur.copy(wakeAlarm = freshWake, showOverlayNow = true)
    }

    /** Opens the Tomorrow card immediately (e.g. tapping the amber pill). */
    fun openOverlay(ctx: Context) {
        val cur = _tomorrowPending.value ?: return
        val zone = ZoneId.systemDefault()
        val earliestStartAt = cur.earliest.startAt ?: return
        val freshWake = checkWakeAlarm(ctx, cur.date, earliestStartAt, zone)
        _tomorrowPending.value = cur.copy(wakeAlarm = freshWake, snoozedUntil = 0L, showOverlayNow = true)
    }

    fun acknowledgeTomorrow(ctx: Context) {
        val cur = _tomorrowPending.value
        if (cur != null) AppPrefs.setTomorrowAckDate(ctx, cur.date.toString())
        clearPending(ctx)
    }

    fun snoozeTomorrow(ctx: Context, minutes: Int = 60) {
        val cur = _tomorrowPending.value ?: return
        _tomorrowPending.value = cur.copy(
            snoozedUntil = System.currentTimeMillis() + minutes * 60_000L,
            showOverlayNow = false,
        )
    }

    fun addPrepTodo(ctx: Context) {
        val cur = _tomorrowPending.value ?: return
        val time = cur.earliest.startAt?.let { clockTime(it) }.orEmpty()
        val text = if (time.isNotEmpty()) "Prep for ${cur.earliest.title} ($time)" else "Prep for ${cur.earliest.title}"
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

    private fun postSilentNotification(ctx: Context, pending: TomorrowPending) {
        val time = pending.earliest.startAt?.let { clockTime(it) }.orEmpty()
        val alarmHint = when (val w = pending.wakeAlarm) {
            is WakeAlarmStatus.SetBefore -> "Wake alarm detected (~${clockTime(w.triggerMs)})"
            is WakeAlarmStatus.MaskedByAnchor -> "Check your morning alarm (an Anchor alarm is earlier)"
            is WakeAlarmStatus.MissingOrLate -> "⚠ No morning alarm before $time"
        }
        val notif = NotificationCompat.Builder(ctx, Notifications.CH_TOMORROW)
            .setSmallIcon(R.drawable.ic_calendar)
            .setContentTitle("Tomorrow · Earliest $time — ${pending.earliest.title}")
            .setContentText(alarmHint)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(Notifications.openApp(ctx))
            .build()
        Notifications.post(ctx, Notifications.ID_TOMORROW, notif)
    }

    private fun clearPending(ctx: Context) {
        val hadPending = _tomorrowPending.value != null
        _tomorrowPending.value = null
        Notifications.cancel(ctx, Notifications.ID_TOMORROW)
        if (hadPending) {
            FloatingGoals.sync(ctx)
            Widgets.refresh(ctx)
        }
    }

    private fun eveningBroadcast(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(
            ctx,
            21_000,
            Intent(ctx, BriefingReceiver::class.java).setAction(ACTION_EVENING),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}

class BriefingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Briefings.ACTION_EVENING) {
            val app = context.applicationContext
            Briefings.scheduleEvening(app)
            val pending = goAsync()
            AnchorApp.scope.launch(Dispatchers.IO) {
                try {
                    Briefings.evaluateEvening(app)
                } finally {
                    pending.finish()
                }
            }
        }
    }
}

package dev.junjo.anchor.calendar

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import dev.junjo.anchor.AppPrefs
import dev.junjo.anchor.Links
import dev.junjo.anchor.R
import dev.junjo.anchor.data.TodoStore
import dev.junjo.anchor.data.allOpen
import dev.junjo.anchor.notify.Notifications
import java.time.LocalDate
import java.time.ZoneId

/**
 * Schedules the next advance or same-day alert for local [CalendarEvent]s and attached
 * [ExternalEventAlerts]. Uses a single rolling alarm for the soonest upcoming alert so AlarmManager
 * stays lean even with dozens of multi-stage presets.
 */
object CalendarAlerts {
    const val ACTION_FIRE = "dev.junjo.anchor.event.ALERT_FIRE"
    private const val EXTRA_TRIGGER_AT = "trigger_at"

    private const val HORIZON_DAYS = 45

    internal fun collectUpcoming(
        events: List<CalendarEvent>,
        external: List<ExternalEventAlerts>,
        today: LocalDate,
        horizonDays: Int,
        morningHour: Int,
        morningMinute: Int,
        zone: ZoneId,
        afterMs: Long,
    ): List<PlannedEventAlert> = buildList {
        events.forEach { e ->
            addAll(Schedule.computeAlertInstants(e, today, horizonDays, morningHour, morningMinute, zone, afterMs))
        }
        external.forEach { ext ->
            addAll(Schedule.computeExternalAlertInstants(ext, morningHour, morningMinute, zone, afterMs))
        }
    }

    /** Picks every alert due in the same trigger batch so simultaneous 10:00 AM / morning alerts are never dropped. */
    internal fun dueBatch(alerts: List<PlannedEventAlert>, targetTriggerAt: Long, nowMs: Long): List<PlannedEventAlert> {
        val cutoff = maxOf(targetTriggerAt, nowMs) + 2_000L
        return alerts.filter { it.triggerAt in (targetTriggerAt - 2_000L)..cutoff }
    }

    /** Finds the soonest future alert batch across all local events & external alert overrides and schedules it. */
    fun scheduleAll(ctx: Context, afterMs: Long = System.currentTimeMillis()) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val morningMin = AppPrefs.morningBriefingMinutes(ctx)
        val mh = morningMin / 60
        val mm = morningMin % 60

        val all = collectUpcoming(
            events = EventStore.active(),
            external = EventStore.externalAlerts.value,
            today = today,
            horizonDays = HORIZON_DAYS,
            morningHour = mh,
            morningMinute = mm,
            zone = zone,
            afterMs = afterMs,
        )
        val minTrigger = all.minOfOrNull { it.triggerAt }
        val basePi = broadcast(ctx, null)
        am.cancel(basePi)
        if (minTrigger == null) return

        val pi = broadcast(ctx, minTrigger)
        // Use setExactAndAllowWhileIdle (not setAlarmClock) so event alerts never mask the user's Clock wake alarm.
        if (am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, minTrigger, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, minTrigger, pi)
        }
    }

    /** Returns the next Anchor-owned alarm-clock timestamp for events, if any (for wake-alarm filtering). */
    fun nextOwnAlarmTime(ctx: Context): Long? {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val morningMin = AppPrefs.morningBriefingMinutes(ctx)
        val mh = morningMin / 60
        val mm = morningMin % 60
        return collectUpcoming(
            events = EventStore.active(),
            external = EventStore.externalAlerts.value,
            today = today,
            horizonDays = 3,
            morningHour = mh,
            morningMinute = mm,
            zone = zone,
            afterMs = now,
        ).filter { it.alarm }.minOfOrNull { it.triggerAt }
    }

    fun handle(ctx: Context, intent: Intent) {
        if (intent.action != ACTION_FIRE) return
        val now = System.currentTimeMillis()
        val triggerAt = intent.getLongExtra(EXTRA_TRIGGER_AT, now)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val morningMin = AppPrefs.morningBriefingMinutes(ctx)
        val mh = morningMin / 60
        val mm = morningMin % 60

        val all = collectUpcoming(
            events = EventStore.active(),
            external = EventStore.externalAlerts.value,
            today = today.minusDays(1),
            horizonDays = 10,
            morningHour = mh,
            morningMinute = mm,
            zone = zone,
            afterMs = triggerAt - 2_001L,
        )
        val batch = dueBatch(all, targetTriggerAt = triggerAt, nowMs = now)

        // Schedule the subsequent batch strictly after this window so nothing is dropped or double-fired.
        scheduleAll(ctx, afterMs = maxOf(triggerAt, now) + 2_000L)

        batch.forEach { alert -> postAlert(ctx, alert) }
    }

    private fun postAlert(ctx: Context, planned: PlannedEventAlert) {
        val isAdvance = planned.alert.isAdvanceDay
        // Same-day alerts put the event on the active To-do list (deduping if already open);
        // multi-day advance alerts stay informational so they don't pollute today's "do shortly" list.
        if (planned.addAsGoal && !isAdvance) {
            val open = TodoStore.todos.value.allOpen()
            val existing = open.firstOrNull { it.text.equals(planned.title, ignoreCase = true) }
            if (existing != null) TodoStore.putFirst(existing.id)
            else TodoStore.add(planned.title, putFirst = true, later = false)
        }

        val alertId = 20_000 + (planned.id.hashCode() and 0xFFFF)
        val link = Links.firstUrl(planned.title)
        val channel = if (planned.alarm) Notifications.CH_REMINDER_ALARM else Notifications.CH_REMINDER
        val notif = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_calendar)
            .setContentTitle(if (isAdvance) "${planned.whenPhrase}: ${planned.title}" else planned.title)
            .setContentText(
                when {
                    isAdvance -> "Heads-up · upcoming event"
                    link != null && planned.addAsGoal -> "Tap to open link · added to your list"
                    link != null -> "Tap to open link"
                    planned.addAsGoal -> "${planned.whenPhrase} · added to your list"
                    else -> planned.whenPhrase
                },
            )
            .setCategory(if (planned.alarm) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(if (link != null) Links.openPendingIntent(ctx, link, alertId) else Notifications.openApp(ctx))
            .build()
        Notifications.post(ctx, alertId, notif)
    }

    private fun broadcast(ctx: Context, triggerAt: Long?): PendingIntent =
        PendingIntent.getBroadcast(
            ctx,
            20_001,
            Intent(ctx, EventAlertReceiver::class.java)
                .setAction(ACTION_FIRE)
                .setData(Uri.parse("anchor://event/next"))
                .apply {
                    if (triggerAt != null) putExtra(EXTRA_TRIGGER_AT, triggerAt)
                },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}

class EventAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = CalendarAlerts.handle(context, intent)
}

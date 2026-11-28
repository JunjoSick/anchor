package dev.junjo.anchor.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.glance.appwidget.updateAll
import dev.junjo.anchor.AnchorApp
import dev.junjo.anchor.BootReceiver
import dev.junjo.anchor.calendar.Briefings
import dev.junjo.anchor.calendar.CalendarChangeJobService
import dev.junjo.anchor.calendar.DeviceCalendars
import dev.junjo.anchor.calendar.EventStore
import dev.junjo.anchor.calendar.Schedule
import dev.junjo.anchor.data.ReminderStore
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

object Widgets {
    /** Redraws every goals widget on the home screen. Does nothing if there isn't one. */
    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        // Starting a Glance update is not free; skip it when no widget has been placed.
        if (!isPlaced(app)) {
            CalendarChangeJobService.sync(app)
            return
        }
        CalendarChangeJobService.sync(app)
        DayRollover.schedule(app)
        AnchorApp.scope.launch {
            runCatching { GoalsWidget().updateAll(app) }
                .onFailure { Log.w("Widgets", "Widget refresh failed", it) }
        }
    }

    fun isPlaced(ctx: Context): Boolean =
        AppWidgetManager.getInstance(ctx).getAppWidgetIds(component(ctx)).isNotEmpty()

    /** Asks the launcher to add the widget for you. Returns false if the launcher can't. */
    fun requestPin(ctx: Context): Boolean {
        val manager = AppWidgetManager.getInstance(ctx)
        if (!manager.isRequestPinAppWidgetSupported) return false
        return manager.requestPinAppWidget(component(ctx), null, null)
    }

    private fun component(ctx: Context) = ComponentName(ctx, GoalsWidgetReceiver::class.java)
}

/**
 * One non-waking `AlarmManager.RTC` alarm for the soonest widget boundary: next event start/end,
 * evening Tomorrow transition, or midnight + 5 s (replacing Android's 30-min periodic updates).
 * If the phone is asleep it simply waits until the next wake, costing 0 Doze wakeups.
 */
object DayRollover {
    const val ACTION = "dev.junjo.anchor.DAY_ROLLOVER"

    /** 5 s after the next local midnight (or the first moment of tomorrow, if a clock change skips midnight). */
    fun nextRun(now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())): Long =
        now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli() + 5_000

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            ctx,
            0,
            Intent(ctx, BootReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        am.cancel(intent)
        if (!Widgets.isPlaced(ctx)) return
        val zone = ZoneId.systemDefault()
        val nowZdt = ZonedDateTime.now(zone)
        val nowMs = nowZdt.toInstant().toEpochMilli()
        val today = nowZdt.toLocalDate()
        val todaySchedule = Schedule.forDay(
            date = today,
            today = today,
            localEvents = EventStore.active(),
            deviceEvents = DeviceCalendars.queryInstances(ctx, today, today, zone),
            reminders = ReminderStore.reminders.value,
            zone = zone,
            nowMs = nowMs,
            includeRoutines = false,
        )
        val at = Schedule.nextWidgetBoundary(
            todaySchedule = todaySchedule,
            eveningAtMs = Briefings.todayEveningAt(ctx, today, zone),
            nextMidnightMs = nextRun(nowZdt),
            nowMs = nowMs,
        )
        am.set(AlarmManager.RTC, at, intent)
    }
}

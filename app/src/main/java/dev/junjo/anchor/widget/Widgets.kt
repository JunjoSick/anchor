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
import dev.junjo.anchor.AppPrefs
import dev.junjo.anchor.BootReceiver
import dev.junjo.anchor.calendar.Briefings
import dev.junjo.anchor.calendar.CalendarChangeJobService
import dev.junjo.anchor.calendar.DeviceCalendars
import dev.junjo.anchor.calendar.EventStore
import dev.junjo.anchor.calendar.Schedule
import dev.junjo.anchor.data.ReminderStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId
import java.time.ZonedDateTime

object Widgets {
    private val refreshLock = Any()
    private var pendingRefresh: Job? = null
    private val upgradeMutex = Mutex()

    /**
     * Redraws every goals widget on the home screen (coalescing rapid bursts like checklist ticks
     * into one Glance IPC). Does nothing if no widget is placed.
     */
    fun refresh(ctx: Context, scheduleBoundary: Boolean = false) {
        val app = ctx.applicationContext
        // Starting a Glance update is not free; skip it when no widget has been placed.
        if (!isPlaced(app)) {
            CalendarChangeJobService.sync(app)
            return
        }
        CalendarChangeJobService.sync(app)
        if (scheduleBoundary) DayRollover.schedule(app)
        synchronized(refreshLock) {
            pendingRefresh?.cancel()
            pendingRefresh = AnchorApp.scope.launch {
                delay(80L)
                runCatching { GoalsWidget().updateAll(app) }
                    .onFailure { Log.w("Widgets", "Widget refresh failed", it) }
            }
        }
    }

    /**
     * Suspending widget refresh for BroadcastReceivers (`goAsync`) and upgrade recovery so the
     * broadcast finishes only after Glance has actually pushed fresh RemoteViews. When
     * [resetHostCache] is true, pushes a `null` update first so the launcher's `AppWidgetHostView`
     * discards any stale pre-update view hierarchy / `mRemoteContext` before re-inflating.
     */
    suspend fun refreshNow(ctx: Context, resetHostCache: Boolean = false): Boolean {
        val app = ctx.applicationContext
        synchronized(refreshLock) {
            pendingRefresh?.cancel()
            pendingRefresh = null
        }
        val manager = AppWidgetManager.getInstance(app)
        val ids = manager.getAppWidgetIds(component(app))
        if (ids.isEmpty()) {
            CalendarChangeJobService.sync(app)
            return true
        }
        CalendarChangeJobService.sync(app)
        if (resetHostCache) {
            ids.forEach { id ->
                runCatching { manager.updateAppWidget(id, null) }
            }
            delay(150L)
        }
        return runCatching { GoalsWidget().updateAll(app) }
            .onFailure { Log.w("Widgets", "Widget refreshNow failed", it) }
            .isSuccess
    }

    /**
     * Flushes stale launcher host views once per installed `versionCode` (idempotent across
     * concurrent `AnchorApp.onCreate` and `MY_PACKAGE_REPLACED` callers). Costs 0 IPC on normal runs.
     */
    suspend fun refreshOnUpgradeIfNeeded(ctx: Context, alwaysRefreshIfCurrent: Boolean = false) {
        val app = ctx.applicationContext
        upgradeMutex.withLock {
            val current = runCatching {
                app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode
            }.getOrDefault(0L)
            if (current > 0L && current != AppPrefs.lastWidgetVersionCode(app)) {
                if (refreshNow(app, resetHostCache = true)) {
                    AppPrefs.setLastWidgetVersionCode(app, current)
                }
            } else if (alwaysRefreshIfCurrent) {
                refreshNow(app, resetHostCache = false)
            }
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
    @Volatile private var lastScheduledAt: Long = 0L

    /** 5 s after the next local midnight (or the first moment of tomorrow, if a clock change skips midnight). */
    fun nextRun(now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())): Long =
        now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli() + 5_000

    /** Computes the next widget boundary on a background IO thread so callers never block the UI thread. */
    fun schedule(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        AnchorApp.scope.launch(Dispatchers.IO) { scheduleNow(app, force) }
    }

    /** Synchronous version for callers already running on a background thread (boot/rollover/cold start). */
    fun scheduleNow(ctx: Context, force: Boolean = false) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            ctx,
            0,
            Intent(ctx, BootReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (!Widgets.isPlaced(ctx)) {
            if (lastScheduledAt != 0L || force) {
                am.cancel(intent)
                lastScheduledAt = 0L
            }
            return
        }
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
        if (!force && at == lastScheduledAt && at > nowMs) return
        am.cancel(intent)
        am.set(AlarmManager.RTC, at, intent)
        lastScheduledAt = at
    }
}

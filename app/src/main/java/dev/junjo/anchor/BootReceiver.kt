package dev.junjo.anchor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.junjo.anchor.anchor.Anchors
import dev.junjo.anchor.calendar.Briefings
import dev.junjo.anchor.calendar.CalendarAlerts
import dev.junjo.anchor.calendar.CalendarChangeJobService
import dev.junjo.anchor.notify.GoalsNotification
import dev.junjo.anchor.overlay.FloatingGoals
import dev.junjo.anchor.reminders.Reminders
import dev.junjo.anchor.timer.FocusTimer
import dev.junjo.anchor.timer.TimerNotifications
import dev.junjo.anchor.trip.Trips
import dev.junjo.anchor.widget.DayRollover
import dev.junjo.anchor.widget.Widgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Puts back what a reboot or app update clears (alarms, the pinned notification, the bubble),
 * and re-times reminders when the clock or time zone changes.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                FocusTimer.restore()
                Trips.catchUp()
                Anchors.catchUp()
                Reminders.scheduleAll(app)
                CalendarAlerts.scheduleAll(app)
                Briefings.scheduleAll(app)
                GoalsNotification.update(app)
                FloatingGoals.sync(app)
                val isUpgrade = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
                val pending = goAsync()
                AnchorApp.scope.launch(Dispatchers.IO) {
                    try {
                        Briefings.evaluateAll(app)
                        CalendarChangeJobService.sync(app, force = true)
                        DayRollover.scheduleNow(app, force = true)
                        if (isUpgrade) {
                            Widgets.refreshOnUpgradeIfNeeded(app, alwaysRefreshIfCurrent = true)
                        } else {
                            Widgets.refreshNow(app)
                        }
                    } finally {
                        pending.finish()
                    }
                }
            }
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                Reminders.scheduleAll(app)
                CalendarAlerts.scheduleAll(app)
                Briefings.scheduleAll(app)
                val timer = FocusTimer.state.value
                if (timer.status == FocusTimer.Status.RUNNING || timer.status == FocusTimer.Status.PAUSED) {
                    TimerNotifications.showRunning(app, timer)
                }
                val pending = goAsync()
                AnchorApp.scope.launch(Dispatchers.IO) {
                    try {
                        Briefings.evaluateAll(app)
                        DayRollover.scheduleNow(app, force = true)
                        Widgets.refreshNow(app)
                    } finally {
                        pending.finish()
                    }
                }
            }
            DayRollover.ACTION -> {
                val pending = goAsync()
                AnchorApp.scope.launch(Dispatchers.IO) {
                    try {
                        Briefings.evaluateAll(app)
                        DayRollover.scheduleNow(app, force = true)
                        Widgets.refreshNow(app)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}

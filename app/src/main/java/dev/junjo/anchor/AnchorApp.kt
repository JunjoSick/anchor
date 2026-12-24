package dev.junjo.anchor

import android.app.Application
import dev.junjo.anchor.anchor.Anchors
import dev.junjo.anchor.calendar.Briefings
import dev.junjo.anchor.calendar.CalendarAlerts
import dev.junjo.anchor.calendar.CalendarChangeJobService
import dev.junjo.anchor.calendar.EventStore
import dev.junjo.anchor.data.CounterStore
import dev.junjo.anchor.data.TodoStore
import dev.junjo.anchor.data.NoteStore
import dev.junjo.anchor.data.ReminderStore
import dev.junjo.anchor.reminders.Reminders
import dev.junjo.anchor.notify.Notifications
import dev.junjo.anchor.timer.FocusTimer
import dev.junjo.anchor.trip.Trips
import dev.junjo.anchor.widget.DayRollover
import dev.junjo.anchor.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AnchorApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Everything (screens, widget, receivers, tile) runs in this one process, so loading the
        // stores here means every entry point sees the same goals and timer.
        Notifications.createChannels(this)
        AppPrefs.init(this)
        TodoStore.init(this)
        CounterStore.init(this)
        FocusTimer.init(this)
        FocusTimer.catchUp()
        Trips.init(this)
        Trips.catchUp()
        Anchors.init(this)
        Anchors.catchUp()
        ReminderStore.init(this)
        NoteStore.init(this)
        EventStore.init(this)
        // Cheap, and makes sure no reminder or event alert is ever left without its alarm.
        Reminders.scheduleAll(this)
        CalendarAlerts.scheduleAll(this)
        Briefings.scheduleAll(this)
        // Keep CalendarContract & JobScheduler IPC off the cold-start main thread.
        scope.launch(Dispatchers.IO) {
            Briefings.evaluateAll(this@AnchorApp)
            DayRollover.scheduleNow(this@AnchorApp, force = true)
            CalendarChangeJobService.sync(this@AnchorApp)
            Widgets.refreshOnUpgradeIfNeeded(this@AnchorApp)
        }
    }

    companion object {
        /** Work that must outlive the screen or receiver that started it, like widget refreshes. */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}

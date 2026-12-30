package dev.junjo.anchor.reminders

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import dev.junjo.anchor.AppPrefs
import dev.junjo.anchor.Links
import dev.junjo.anchor.R
import dev.junjo.anchor.data.Todo
import dev.junjo.anchor.data.TodoStore
import dev.junjo.anchor.data.Reminder
import dev.junjo.anchor.data.ReminderStore
import dev.junjo.anchor.data.allOpen
import dev.junjo.anchor.notify.Notifications
import dev.junjo.anchor.overlay.FloatingGoals
import dev.junjo.anchor.ui.shortDuration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * Schedules reminders and shows them.
 *
 * Each reminder has one system alarm for its next time. When it goes off, the next one is
 * scheduled straight away, so a missed tap never stops the next one. By default it also puts the
 * task on today's goal list: a notification is easy to swipe away and forget, a goal stays in
 * the bubble and widget until it's actually done.
 *
 * A reminder is either a normal notification, or an alarm that rings and fills the screen
 * until it's answered, for the things that can't be missed.
 */
/** Active non-tuckable pill state for a fired pinned routine or overdue nagging reminder. */
data class ActiveReminderNudge(
    val reminderId: String,
    val todoId: String,
    val label: String,
    val count: Int,
    val sinceMs: Long,
    val flashPending: Boolean = false,
    val pinned: Boolean = false,
)

object Reminders {
    const val ACTION_FIRE = "dev.junjo.anchor.reminder.FIRE"
    const val ACTION_SNOOZED = "dev.junjo.anchor.reminder.SNOOZED"
    const val ACTION_SNOOZE = "dev.junjo.anchor.reminder.SNOOZE"
    const val ACTION_DISMISS = "dev.junjo.anchor.reminder.DISMISS"
    const val ACTION_DONE = "dev.junjo.anchor.reminder.DONE"
    const val ACTION_SILENCE = "dev.junjo.anchor.reminder.SILENCE"
    const val ACTION_NUDGE = "dev.junjo.anchor.reminder.NUDGE"
    const val EXTRA_ID = "reminder_id"
    const val EXTRA_GOAL = "goal_id"
    const val EXTRA_SNOOZE_MINUTES = "snooze_minutes"
    const val EXTRA_SNOOZE_AT = "snooze_at"
    const val EXTRA_OPEN_LINK = "open_link"
    const val SNOOZE_MINUTES = 10
    val SNOOZE_PRESETS = listOf(10, 30, 60)
    val NUDGE_PRESETS = listOf(0, 15, 30, 60)
    const val MAX_NUDGES = 4

    /** Builds 3 ascending snooze preset buttons anchored at the user's cross-app default. */
    fun snoozePresets(defaultMinutes: Int): List<Int> {
        val d = defaultMinutes.coerceAtLeast(1)
        val candidates = listOf(15, 30, 60, 120)
        val larger = candidates.filter { it >= (d * 2).coerceAtLeast(15) }.take(2)
        val smaller = candidates.filter { it < d }.takeLast(2 - larger.size)
        return (smaller + d + larger).distinct().sorted()
    }

    /** Like a clock app, an alarm stops ringing after a while if nobody is there to hear it. */
    private const val RING_FOR_MS = 5 * 60_000L

    /** Alarm reminders ringing right now, so their full-screen page can close when answered elsewhere. */
    private val _ringing = MutableStateFlow<Set<String>>(emptySet())
    val ringing: StateFlow<Set<String>> = _ringing.asStateFlow()

    /** Active non-tuckable visual nudges shown on the floating pill (cycles smoothly when >1 are active). */
    private val _activeNudges = MutableStateFlow<List<ActiveReminderNudge>>(emptyList())
    val activeNudges: StateFlow<List<ActiveReminderNudge>> = _activeNudges.asStateFlow()

    val hasActiveNudge: Boolean get() = _activeNudges.value.isNotEmpty()

    /** Pure helper: inserts or refreshes [nudge] at index 0 without dropping other active sticky reminders. */
    internal fun upsertActiveNudge(
        current: List<ActiveReminderNudge>,
        nudge: ActiveReminderNudge,
    ): List<ActiveReminderNudge> = listOf(nudge) + current.filterNot {
        it.reminderId == nudge.reminderId || it.todoId == nudge.todoId
    }

    /** Pure helper: advances the pill display index cyclically across [size] sticky reminders. */
    internal fun nextCycleIndex(currentIndex: Int, size: Int): Int =
        if (size <= 1) 0 else (currentIndex + 1) % size

    /** Incremented when the floating pill should run `flashThreeTimes()` for an overdue reminder nudge. */
    private val _nudgeFlashSerial = MutableStateFlow(0)
    val nudgeFlashSerial: StateFlow<Int> = _nudgeFlashSerial.asStateFlow()

    fun scheduleAll(ctx: Context) {
        ReminderStore.reminders.value.forEach { schedule(ctx, it) }
        restoreSnoozes(ctx)
        restoreNudges(ctx)
    }

    fun schedule(ctx: Context, r: Reminder) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = broadcast(ctx, ACTION_FIRE, r.id, null)
        am.cancel(pi)
        if (r.deleted || !r.enabled || r.onDemand) {
            answered(ctx, r.id)
            cancelNudgeForReminder(ctx, r.id)
            return
        }
        if (!r.addAsGoal || (!r.pinPill && r.nudgeMinutes <= 0)) {
            cancelNudgeForReminder(ctx, r.id)
        }
        val at = next(r) ?: return
        scheduleAlarm(ctx, am, r.alarm, at, pi)
    }

    /** The next time this reminder is due, or null if it never is (on-demand or no days picked). */
    fun next(r: Reminder, now: ZonedDateTime = ZonedDateTime.now()): Long? = when {
        r.onDemand -> null
        r.once -> r.startAt.takeIf { it > now.toInstant().toEpochMilli() }
        r.repeatsByInterval -> nextByInterval(r, now)
        else -> nextByDays(r, now)
    }

    private fun nextByDays(r: Reminder, now: ZonedDateTime): Long? {
        for (i in 0..7L) {
            val date = now.toLocalDate().plusDays(i)
            if (!r.isOn(date.dayOfWeek)) continue
            val time = date.atTime(r.timeOn(date.dayOfWeek)).atZone(now.zone)
            if (time.isAfter(now)) return time.toInstant().toEpochMilli()
        }
        return null
    }

    /**
     * Every few whole days: counted in calendar days, so it stays at the same clock time across
     * clock changes. Anything with hours in it: counted in real time, like a medicine every 8
     * hours, which must not move when the clocks do.
     */
    private fun nextByInterval(r: Reminder, now: ZonedDateTime): Long {
        val nowMs = now.toInstant().toEpochMilli()
        if (r.everyMinutes % Reminder.DAY_MINUTES == 0) {
            val days = (r.everyMinutes / Reminder.DAY_MINUTES).toLong()
            val start = Instant.ofEpochMilli(r.startAt).atZone(now.zone).toLocalDate()
            var k = Math.floorDiv(ChronoUnit.DAYS.between(start, now.toLocalDate()), days).coerceAtLeast(0)
            while (true) {
                val time = start.plusDays(k * days).atTime(r.hour, r.minute).atZone(now.zone)
                if (time.isAfter(now)) return time.toInstant().toEpochMilli()
                k++
            }
        }
        val step = r.everyMinutes * 60_000L
        if (r.startAt > nowMs) return r.startAt
        return r.startAt + ((nowMs - r.startAt) / step + 1) * step
    }

    fun handle(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val goalId = intent.getStringExtra(EXTRA_GOAL)
        when (intent.action) {
            ACTION_FIRE -> fire(ctx, id, snoozed = false, goalId = null)
            ACTION_SNOOZED -> fire(ctx, id, snoozed = true, goalId = goalId)
            ACTION_NUDGE -> onNudgeFired(ctx, id, goalId)
            ACTION_SNOOZE -> {
                answered(ctx, id)
                cancelNudgeForReminder(ctx, id)
                val r = ReminderStore.find(id)
                if (r == null || r.deleted || !r.enabled) return
                val explicitAt = intent.getLongExtra(EXTRA_SNOOZE_AT, 0L)
                val defaultSnooze = AppPrefs.snoozeMinutes(ctx)
                val mins = intent.getIntExtra(EXTRA_SNOOZE_MINUTES, defaultSnooze).coerceAtLeast(1)
                val now = System.currentTimeMillis()
                val at = if (explicitAt > now) explicitAt else now + mins * 60_000L
                saveSnooze(ctx, id, at, goalId)
                scheduleAlarm(ctx, ctx.getSystemService(AlarmManager::class.java), r.alarm, at, broadcast(ctx, ACTION_SNOOZED, id, goalId))
            }
            ACTION_DISMISS -> {
                // Silences the alarm/notification while keeping the newly added to-do active on the list.
                answered(ctx, id)
                val r = ReminderStore.find(id)
                if (r != null && !r.deleted && r.enabled && r.addAsGoal && !goalId.isNullOrBlank()) {
                    val todo = TodoStore.find(goalId)
                    if (todo != null && todo.isActive && !todo.later) {
                        if (r.pinPill) {
                            activatePill(ctx, r.id, todo, count = 0, pinned = true, flash = false)
                            if (r.nudgeMinutes > 0) armNudge(ctx, r, goalId, count = 0)
                            else savePinnedOnly(ctx, r.id, goalId, count = 0)
                        } else if (r.nudgeMinutes > 0) {
                            armNudge(ctx, r, goalId, count = 0)
                        }
                    }
                }
            }
            ACTION_DONE -> {
                answered(ctx, id)
                cancelNudgeForReminder(ctx, id)
                goalId?.let { TodoStore.setDone(it, true) }
            }
            ACTION_SILENCE -> {
                val r = ReminderStore.find(id) ?: return
                if (isShowing(ctx, id)) post(ctx, r, goalId, loud = false)
            }
        }
    }

    /** Whether this reminder's notification is still up, i.e. it hasn't been answered yet. */
    fun isShowing(ctx: Context, id: String): Boolean =
        ctx.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == notificationId(id) }

    /** For the full-screen page: it was opened for a reminder that is still waiting for an answer. */
    fun markRinging(id: String) = _ringing.update { it + id }

    private fun answered(ctx: Context, id: String) {
        Notifications.cancel(ctx, notificationId(id))
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.cancel(broadcast(ctx, ACTION_SILENCE, id, null))
        am.cancel(broadcast(ctx, ACTION_SNOOZED, id, null))
        clearSnooze(ctx, id)
        clearFiredTodo(ctx, id)
        _ringing.update { it - id }
    }

    /** What to do with the to-do list when a routine reminder goes off. */
    internal sealed class Occurrence {
        data class Create(val reminderId: String, val firedAt: Long) : Occurrence()
        data class Reuse(val todoId: String, val attachReminderId: String?, val attachFiredAt: Long?) : Occurrence()
    }

    /**
     * Pure decision for a routine firing at [now]:
     * - An open to-do already tied to [reminderId] is reused, keeping its original (oldest) [firedAt].
     * - Otherwise an open to-do with matching text and no [reminderId] is reused and tagged.
     * - Otherwise a new to-do is created with [reminderId] and [firedAt] = [now].
     */
    internal fun resolveOccurrence(active: List<Todo>, reminderId: String, text: String, now: Long): Occurrence {
        val byId = active.firstOrNull { it.reminderId == reminderId }
        if (byId != null) return Occurrence.Reuse(byId.id, attachReminderId = null, attachFiredAt = null)
        // Also reuse an open to-do with matching title even if linked to another routine (prevents duplicates).
        val byText = active.firstOrNull { it.text.equals(text, ignoreCase = true) }
        if (byText != null) {
            return Occurrence.Reuse(
                byText.id,
                attachReminderId = if (byText.reminderId == null) reminderId else null,
                attachFiredAt = if (byText.firedAt == null) now else null,
            )
        }
        return Occurrence.Create(reminderId, firedAt = now)
    }

    private fun fire(ctx: Context, id: String, snoozed: Boolean, goalId: String?) {
        if (snoozed) clearSnooze(ctx, id)
        val r = ReminderStore.find(id) ?: return
        if (r.deleted || !r.enabled) return
        var todoId = goalId
        if (!snoozed) {
            schedule(ctx, r) // The next one.
            if (r.addAsGoal) {
                val now = System.currentTimeMillis()
                val open = TodoStore.todos.value.allOpen()
                todoId = if (!r.once) {
                    when (val decision = resolveOccurrence(open, r.id, r.text, now)) {
                        is Occurrence.Create -> TodoStore.addFromRoutine(
                            r.text,
                            decision.reminderId,
                            decision.firedAt,
                            steps = r.steps,
                            counters = r.counters,
                        )?.id
                        is Occurrence.Reuse -> {
                            if (decision.attachReminderId != null && decision.attachFiredAt != null) {
                                TodoStore.attachRoutine(
                                    decision.todoId,
                                    decision.attachReminderId,
                                    decision.attachFiredAt,
                                    steps = r.steps,
                                    counters = r.counters,
                                )
                            } else {
                                TodoStore.syncRoutineCounters(decision.todoId, r.counters)
                                TodoStore.putFirst(decision.todoId)
                            }
                            decision.todoId
                        }
                    }
                } else {
                    val existing = open.firstOrNull { it.text.equals(r.text, ignoreCase = true) }
                    if (existing != null) {
                        TodoStore.putFirst(existing.id)
                        existing.id
                    } else {
                        TodoStore.add(r.text, putFirst = true, steps = r.steps, later = false, counters = r.counters)?.id
                    }
                }
            }
        }
        // The to-do may have been ticked off during a snooze; then there is nothing left to remind.
        if (snoozed && todoId != null && TodoStore.find(todoId)?.isActive == false) return

        if (todoId != null) saveFiredTodo(ctx, r.id, todoId)

        // Pin the non-tuckable pill immediately when opted in, and/or arm visual follow-up nudges.
        if (r.addAsGoal && todoId != null) {
            val todo = TodoStore.find(todoId)
            if (r.pinPill && todo != null && todo.isActive && !todo.later) {
                activatePill(ctx, r.id, todo, count = 0, pinned = true, flash = true)
                if (r.nudgeMinutes > 0) armNudge(ctx, r, todoId, count = 0)
                else savePinnedOnly(ctx, r.id, todoId, count = 0)
            } else if (r.nudgeMinutes > 0) {
                armNudge(ctx, r, todoId, count = 0)
            }
        }

        post(ctx, r, todoId, loud = r.alarm)
        if (r.alarm) {
            _ringing.update { it + id }
            exact(
                ctx.getSystemService(AlarmManager::class.java),
                System.currentTimeMillis() + RING_FOR_MS,
                broadcast(ctx, ACTION_SILENCE, id, todoId),
            )
        }
    }

    /** [loud]: rings on repeat and fills the screen. Otherwise a normal (or, once silenced, quiet) notification. */
    private fun post(ctx: Context, r: Reminder, goal: String?, loud: Boolean) {
        val snoozeMins = AppPrefs.snoozeMinutes(ctx)
        val link = Links.firstUrl(r.text)
        val contentText = when {
            link != null && goal != null -> "Tap to open link · on your list"
            link != null -> "Tap to open link"
            goal != null -> "On your list until you tick it off"
            else -> r.daysText
        }
        val builder = NotificationCompat.Builder(ctx, if (r.alarm) Notifications.CH_REMINDER_ALARM else Notifications.CH_REMINDER)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(r.text)
            .setContentText(contentText)
            .setCategory(if (r.alarm) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(if (r.alarm) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(R.drawable.ic_check, if (goal != null) "Got it" else "OK", broadcast(ctx, ACTION_DISMISS, r.id, goal))
            .addAction(R.drawable.ic_timer, "Snooze ${shortDuration(snoozeMins)}", broadcast(ctx, ACTION_SNOOZE, r.id, goal))

        if (r.alarm) {
            val page = PendingIntent.getActivity(
                ctx,
                0,
                Intent(ctx, ReminderAlarmActivity::class.java)
                    .setData(Uri.parse("anchor://reminder/${r.id}/ring"))
                    .putExtra(EXTRA_ID, r.id)
                    .apply { if (goal != null) putExtra(EXTRA_GOAL, goal) }
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            if (link != null) {
                val openLink = PendingIntent.getActivity(
                    ctx,
                    0,
                    Intent(ctx, ReminderAlarmActivity::class.java)
                        .setData(Uri.parse("anchor://reminder/${r.id}/openlink"))
                        .putExtra(EXTRA_ID, r.id)
                        .putExtra(EXTRA_OPEN_LINK, true)
                        .apply { if (goal != null) putExtra(EXTRA_GOAL, goal) }
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                builder.addAction(R.drawable.ic_open_in_new, "Open link", openLink)
            }
            // An alarm stays until it's answered with Done or Snooze.
            builder.setOngoing(true).setContentIntent(page)
            if (loud) builder.setFullScreenIntent(page, true) else builder.setSilent(true).setOnlyAlertOnce(true)
        } else {
            val tapIntent = if (link != null) Links.openPendingIntent(ctx, link, notificationId(r.id)) else Notifications.openApp(ctx)
            builder.setAutoCancel(true).setContentIntent(tapIntent)
        }

        val n = builder.build()
        if (loud) n.flags = n.flags or Notification.FLAG_INSISTENT
        Notifications.post(ctx, notificationId(r.id), n)
    }

    private fun scheduleAlarm(ctx: Context, am: AlarmManager, alarm: Boolean, at: Long, pi: PendingIntent) {
        val pm = ctx.getSystemService(PowerManager::class.java)
        val exempt = pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
        if (alarm && !exempt && am.canScheduleExactAlarms()) {
            // Only use setAlarmClock when battery optimization exemption is missing; otherwise
            // setExactAndAllowWhileIdle fires on time without masking Android's next wake alarm.
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, Notifications.openApp(ctx)), pi)
        } else {
            exact(am, at, pi)
        }
    }

    // --- Non-tuckable pinned pills & visual follow-up nudges (non-waking RTC, 0 Doze wakeups) ---

    private const val MODE_NUDGE = "NUDGE"
    private const val MODE_PIN = "PIN"
    private const val MODE_SNOOZE = "SNOOZE"

    private fun nudgePrefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("reminder_nudges", Context.MODE_PRIVATE)

    private fun savePinnedOnly(ctx: Context, reminderId: String, todoId: String, count: Int) {
        nudgePrefs(ctx).edit { putString(reminderId, "0|$todoId|$count|$MODE_PIN") }
        ctx.getSystemService(AlarmManager::class.java).cancel(broadcast(ctx, ACTION_NUDGE, reminderId, null))
    }

    private fun armNudge(ctx: Context, r: Reminder, todoId: String, count: Int) {
        if (r.nudgeMinutes <= 0 || count >= MAX_NUDGES) {
            if (r.pinPill) savePinnedOnly(ctx, r.id, todoId, count)
            else clearStoredNudge(ctx, r.id)
            return
        }
        val at = System.currentTimeMillis() + r.nudgeMinutes * 60_000L
        nudgePrefs(ctx).edit { putString(r.id, "$at|$todoId|$count|$MODE_NUDGE") }
        scheduleNonWakingExact(ctx.getSystemService(AlarmManager::class.java), at, broadcast(ctx, ACTION_NUDGE, r.id, todoId))
    }

    private fun activatePill(
        ctx: Context,
        reminderId: String,
        todo: Todo,
        count: Int,
        pinned: Boolean,
        flash: Boolean,
    ) {
        if (!FloatingGoals.isOn(ctx)) return
        val label = todo.displayText(revealed = false)
        val isInteractive = ctx.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        val next = ActiveReminderNudge(
            reminderId = reminderId,
            todoId = todo.id,
            label = label,
            count = count,
            sinceMs = todo.firedAt ?: todo.createdAt,
            flashPending = flash && !isInteractive,
            pinned = pinned,
        )
        _activeNudges.update { upsertActiveNudge(it, next) }
        if (flash && isInteractive) _nudgeFlashSerial.update { it + 1 }
        FloatingGoals.sync(ctx)
    }

    private fun onNudgeFired(ctx: Context, reminderId: String, intentGoalId: String?) {
        val raw = nudgePrefs(ctx).getString(reminderId, null)
        val parts = raw?.split("|")
        val storedTodoId = parts?.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: intentGoalId
        val prevCount = parts?.getOrNull(2)?.toIntOrNull() ?: 0
        val mode = parts?.getOrNull(3)?.takeIf { it.isNotEmpty() } ?: MODE_NUDGE
        val r = ReminderStore.find(reminderId)
        val todo = storedTodoId?.let { TodoStore.find(it) }
        if (r == null || r.deleted || !r.enabled || !r.addAsGoal || (!r.pinPill && r.nudgeMinutes <= 0) || todo == null || !todo.isActive || todo.later) {
            cancelNudgeForReminder(ctx, reminderId)
            return
        }
        val fromSnooze = mode == MODE_SNOOZE
        val nextCount = if (fromSnooze) prevCount else prevCount + 1
        TodoStore.putFirst(todo.id)
        val fresh = TodoStore.find(todo.id) ?: todo
        val label = fresh.displayText(revealed = false)

        if (FloatingGoals.isOn(ctx)) {
            activatePill(ctx, reminderId, fresh, count = nextCount, pinned = r.pinPill, flash = true)
        } else {
            val link = if (fresh.isMaskedByDefault) null else Links.firstUrl(r.text)
            val tapIntent = if (link != null) Links.openPendingIntent(ctx, link, notificationId(reminderId)) else Notifications.openApp(ctx)
            val quiet = NotificationCompat.Builder(ctx, Notifications.CH_REMINDER)
                .setSmallIcon(R.drawable.ic_bell)
                .setContentTitle(label)
                .setContentText(if (link != null) "Tap to open link · still on your list" else "Still on your list")
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setContentIntent(tapIntent)
                .build()
            Notifications.post(ctx, notificationId(reminderId), quiet)
        }

        if (r.nudgeMinutes > 0 && nextCount < MAX_NUDGES) {
            armNudge(ctx, r, fresh.id, nextCount)
        } else if (r.pinPill) {
            savePinnedOnly(ctx, reminderId, fresh.id, nextCount)
        } else {
            clearStoredNudge(ctx, reminderId)
        }
    }

    /** Called by `FloatingGoalsService` on `SCREEN_ON` / `RESUMED` so pocket-fired nudges flash visibly. */
    fun consumePendingNudgeFlash() {
        val cur = _activeNudges.value
        if (cur.any { it.flashPending }) {
            _activeNudges.value = cur.map { if (it.flashPending) it.copy(flashPending = false) else it }
            _nudgeFlashSerial.update { it + 1 }
        }
    }

    /**
     * Temporarily hides/unpins all active sticky pills for [minutes] (non-waking RTC), then pops
     * them back non-tuckable with a flash unless ticked off in the meantime.
     */
    fun snoozeActiveNudges(ctx: Context, minutes: Int): List<ActiveReminderNudge> {
        val cur = _activeNudges.value
        if (cur.isEmpty()) return emptyList()
        _activeNudges.value = emptyList()
        val mins = minutes.coerceAtLeast(1)
        val at = System.currentTimeMillis() + mins * 60_000L
        val am = ctx.getSystemService(AlarmManager::class.java)
        nudgePrefs(ctx).edit {
            cur.forEach { n ->
                putString(n.reminderId, "$at|${n.todoId}|${n.count}|$MODE_SNOOZE")
            }
        }
        cur.forEach { n ->
            scheduleNonWakingExact(am, at, broadcast(ctx, ACTION_NUDGE, n.reminderId, n.todoId))
        }
        return cur
    }

    /** Lossless 1-tap Undo for [snoozeActiveNudges]. */
    fun restoreSnoozedNudges(ctx: Context, prev: List<ActiveReminderNudge>) {
        // Restore in reverse order so index 0 stays at index 0.
        prev.asReversed().forEach { item ->
            val r = ReminderStore.find(item.reminderId) ?: return@forEach
            val todo = TodoStore.find(item.todoId) ?: return@forEach
            if (!todo.isActive || todo.later || r.deleted || !r.enabled) return@forEach
            activatePill(ctx, r.id, todo, count = item.count, pinned = r.pinPill || item.pinned, flash = false)
            if (r.nudgeMinutes > 0 && item.count < MAX_NUDGES) {
                armNudge(ctx, r, todo.id, item.count)
            } else if (r.pinPill) {
                savePinnedOnly(ctx, r.id, todo.id, item.count)
            } else {
                clearStoredNudge(ctx, r.id)
                ctx.getSystemService(AlarmManager::class.java).cancel(broadcast(ctx, ACTION_NUDGE, r.id, null))
            }
        }
    }

    /**
     * Pure helper: collects every reminder ID whose notification, snooze, or nudge belongs to [todoId].
     */
    internal fun linkedReminderIds(
        todoId: String,
        todoReminderId: String?,
        nudgeEntries: Map<String, *>,
        snoozeEntries: Map<String, *>,
        firedTodoEntries: Map<String, *>,
    ): Set<String> = buildSet {
        if (!todoReminderId.isNullOrBlank()) add(todoReminderId)
        nudgeEntries.forEach { (remId, raw) ->
            val storedTodo = (raw as? String)?.split("|")?.getOrNull(1)
            if (storedTodo == todoId) add(remId)
        }
        snoozeEntries.forEach { (remId, raw) ->
            val storedGoal = (raw as? String)?.split("|", limit = 2)?.getOrNull(1)
            if (storedGoal == todoId) add(remId)
        }
        firedTodoEntries.forEach { (remId, raw) ->
            if (raw == todoId) add(remId)
        }
    }

    /**
     * Called when [todoId] is ticked Done or deleted: removes any active reminder notification
     * (including ringing alarm / pending snooze) AND cancels any pinned pill or follow-up nudge.
     */
    fun onTodoCompleted(ctx: Context, todoId: String, reminderId: String? = null) {
        val ids = linkedReminderIds(
            todoId = todoId,
            todoReminderId = reminderId,
            nudgeEntries = nudgePrefs(ctx).all,
            snoozeEntries = snoozePrefs(ctx).all,
            firedTodoEntries = firedTodoPrefs(ctx).all,
        )
        ids.forEach { remId ->
            answered(ctx, remId)
            cancelNudgeForReminder(ctx, remId)
        }
        _activeNudges.update { list -> list.filterNot { it.todoId == todoId } }
        promotePinnedFromPrefs(ctx)
    }

    /** Cancels any armed/active pill or follow-up nudge immediately when its to-do is moved to Whenever. */
    fun cancelNudgeForTodo(ctx: Context, todoId: String) {
        val prefs = nudgePrefs(ctx)
        val matching = prefs.all.entries.mapNotNull { (remId, value) ->
            val storedTodo = (value as? String)?.split("|")?.getOrNull(1)
            if (storedTodo == todoId) remId else null
        }
        matching.forEach { cancelNudgeForReminder(ctx, it) }
        _activeNudges.update { list -> list.filterNot { it.todoId == todoId } }
        promotePinnedFromPrefs(ctx)
    }

    private fun cancelNudgeForReminder(ctx: Context, reminderId: String) {
        clearStoredNudge(ctx, reminderId)
        ctx.getSystemService(AlarmManager::class.java).cancel(broadcast(ctx, ACTION_NUDGE, reminderId, null))
        _activeNudges.update { list -> list.filterNot { it.reminderId == reminderId } }
        promotePinnedFromPrefs(ctx)
    }

    /** Ensures every non-snoozed pinned routine stored in prefs is represented in [_activeNudges]. */
    private fun promotePinnedFromPrefs(ctx: Context) {
        if (!FloatingGoals.isOn(ctx)) return
        val existingIds = _activeNudges.value.map { it.reminderId }.toSet()
        val entries = nudgePrefs(ctx).all
        for ((remId, raw) in entries) {
            if (remId in existingIds) continue
            val parts = (raw as? String)?.split("|") ?: continue
            val todoId = parts.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: continue
            val count = parts.getOrNull(2)?.toIntOrNull() ?: 0
            val mode = parts.getOrNull(3)?.takeIf { it.isNotEmpty() } ?: MODE_NUDGE
            if (mode == MODE_SNOOZE) continue
            val r = ReminderStore.find(remId) ?: continue
            val todo = TodoStore.find(todoId) ?: continue
            if (!r.deleted && r.enabled && r.addAsGoal && r.pinPill && todo.isActive && !todo.later) {
                activatePill(ctx, remId, todo, count = count, pinned = true, flash = false)
            }
        }
    }

    private fun clearStoredNudge(ctx: Context, reminderId: String) {
        nudgePrefs(ctx).edit { remove(reminderId) }
    }

    /** Restores all pinned pills & pending nudges/snoozes after reboot or fires any overdue non-waking alarm on wake. */
    fun restoreNudges(ctx: Context, fireOverdue: Boolean = false) {
        val prefs = nudgePrefs(ctx)
        val entries = prefs.all
        if (entries.isEmpty()) return
        val now = System.currentTimeMillis()
        val am = ctx.getSystemService(AlarmManager::class.java)
        val drop = mutableListOf<String>()
        val overdue = mutableListOf<Pair<String, String>>()
        val alreadyActive = _activeNudges.value.map { it.reminderId }.toSet()
        entries.forEach { (remId, raw) ->
            val parts = (raw as? String)?.split("|")
            val at = parts?.getOrNull(0)?.toLongOrNull()
            val todoId = parts?.getOrNull(1)?.takeIf { it.isNotEmpty() }
            val count = parts?.getOrNull(2)?.toIntOrNull() ?: 0
            val mode = parts?.getOrNull(3)?.takeIf { it.isNotEmpty() } ?: MODE_NUDGE
            val r = ReminderStore.find(remId)
            val todo = todoId?.let { TodoStore.find(it) }
            val validTarget = r != null && !r.deleted && r.enabled && r.addAsGoal && todo != null && todo.isActive && !todo.later
            when {
                at == null || todoId == null || !validTarget -> drop += remId
                mode == MODE_PIN -> {
                    if (!r.pinPill) drop += remId
                    else if (remId !in alreadyActive) activatePill(ctx, remId, todo, count = count, pinned = true, flash = false)
                }
                mode == MODE_SNOOZE -> {
                    if (!r.pinPill && r.nudgeMinutes <= 0) drop += remId
                    else if (at <= now) {
                        if (fireOverdue) overdue += remId to todoId
                        else scheduleNonWakingExact(am, now + 5_000L, broadcast(ctx, ACTION_NUDGE, remId, todoId))
                    } else {
                        scheduleNonWakingExact(am, at, broadcast(ctx, ACTION_NUDGE, remId, todoId))
                    }
                }
                else -> {
                    if (r.nudgeMinutes <= 0 || count >= MAX_NUDGES) {
                        if (r.pinPill) {
                            savePinnedOnly(ctx, remId, todoId, count)
                            if (remId !in alreadyActive) activatePill(ctx, remId, todo, count = count, pinned = true, flash = false)
                        } else drop += remId
                    } else {
                        if (r.pinPill && remId !in alreadyActive) {
                            activatePill(ctx, remId, todo, count = count, pinned = true, flash = false)
                        }
                        if (at <= now) {
                            if (fireOverdue) overdue += remId to todoId
                            else scheduleNonWakingExact(am, now + 5_000L, broadcast(ctx, ACTION_NUDGE, remId, todoId))
                        } else {
                            scheduleNonWakingExact(am, at, broadcast(ctx, ACTION_NUDGE, remId, todoId))
                        }
                    }
                }
            }
        }
        if (drop.isNotEmpty()) prefs.edit { drop.forEach { remove(it) } }
        overdue.forEach { (remId, todoId) -> onNudgeFired(ctx, remId, todoId) }
    }

    /** Exact while awake, zero Doze wakeups while asleep (`AlarmManager.RTC`). */
    private fun scheduleNonWakingExact(am: AlarmManager, at: Long, pi: PendingIntent) {
        if (am.canScheduleExactAlarms()) am.setExact(AlarmManager.RTC, at, pi)
        else am.set(AlarmManager.RTC, at, pi)
    }

    private fun firedTodoPrefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("reminder_active_todos", Context.MODE_PRIVATE)

    private fun saveFiredTodo(ctx: Context, reminderId: String, todoId: String) {
        firedTodoPrefs(ctx).edit { putString(reminderId, todoId) }
    }

    private fun clearFiredTodo(ctx: Context, reminderId: String) {
        firedTodoPrefs(ctx).edit { remove(reminderId) }
    }

    private fun snoozePrefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("reminder_snoozes", Context.MODE_PRIVATE)

    private fun saveSnooze(ctx: Context, id: String, at: Long, goalId: String?) {
        snoozePrefs(ctx).edit { putString(id, "$at|${goalId.orEmpty()}") }
    }

    private fun clearSnooze(ctx: Context, id: String) {
        snoozePrefs(ctx).edit { remove(id) }
    }

    /** Re-schedules any pending snoozes after a reboot or app update, dropping expired ones. */
    private fun restoreSnoozes(ctx: Context) {
        val prefs = snoozePrefs(ctx)
        val entries = prefs.all
        if (entries.isEmpty()) return
        val now = System.currentTimeMillis()
        val am = ctx.getSystemService(AlarmManager::class.java)
        val drop = mutableListOf<String>()
        entries.forEach { (id, raw) ->
            val parts = (raw as? String)?.split("|", limit = 2)
            val at = parts?.getOrNull(0)?.toLongOrNull()
            val goalId = parts?.getOrNull(1)?.takeIf { it.isNotEmpty() }
            val r = ReminderStore.find(id)
            if (at == null || at <= now || r == null || r.deleted || !r.enabled) {
                drop += id
            } else {
                scheduleAlarm(ctx, am, r.alarm, at, broadcast(ctx, ACTION_SNOOZED, id, goalId))
            }
        }
        if (drop.isNotEmpty()) prefs.edit { drop.forEach { remove(it) } }
    }

    private fun exact(am: AlarmManager, at: Long, pi: PendingIntent) {
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** One PendingIntent per reminder and action; the data URI keeps them apart. */
    fun broadcast(ctx: Context, action: String, id: String, goalId: String?): PendingIntent =
        PendingIntent.getBroadcast(
            ctx,
            0,
            Intent(ctx, ReminderReceiver::class.java)
                .setAction(action)
                .setData(Uri.parse("anchor://reminder/$id/${action.substringAfterLast('.')}"))
                .putExtra(EXTRA_ID, id)
                .apply { if (goalId != null) putExtra(EXTRA_GOAL, goalId) },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun notificationId(id: String) = 10_000 + (id.hashCode() and 0xFFFF)
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Reminders.handle(context, intent)
}

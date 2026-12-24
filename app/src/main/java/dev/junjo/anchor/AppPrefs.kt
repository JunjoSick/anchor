package dev.junjo.anchor

import android.content.Context
import androidx.core.content.edit
import dev.junjo.anchor.notify.GoalsNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The few settings the app has. Kept deliberately small: tweaking settings is not doing tasks. */
object AppPrefs {
    private const val GOALS_NOTIFICATION = "goals_notification"
    private const val ASKED_NOTIFICATIONS = "asked_notifications"
    private const val SETUP_HIDDEN = "setup_hidden"
    private const val FOCUS_MINUTES = "focus_minutes"
    private const val READY_MINUTES = "ready_minutes"
    private const val SNOOZE_MINUTES = "snooze_minutes"
    private const val BUBBLE_NUDGE = "bubble_nudge"
    private const val ANTI_DRIFT = "anti_drift"
    private const val NEW_TODO_AT_TOP = "new_todo_at_top"
    private const val MORNING_BRIEFING_MINUTES = "morning_briefing_minutes"
    private const val EVENING_BRIEFING_MINUTES = "evening_briefing_minutes"
    private const val TODAY_ACK_DATE = "today_ack_date"
    private const val TOMORROW_ACK_DATE = "tomorrow_ack_date"
    private const val TOMORROW_SNOOZED_UNTIL = "tomorrow_snoozed_until"
    private const val HIDDEN_CALENDAR_IDS = "hidden_calendar_ids"
    private const val LAST_WIDGET_VERSION_CODE = "last_widget_version_code"

    private val _bubbleNudge = MutableStateFlow(false)
    val bubbleNudgeFlow: StateFlow<Boolean> = _bubbleNudge.asStateFlow()

    private val _antiDrift = MutableStateFlow(true)
    val antiDriftFlow: StateFlow<Boolean> = _antiDrift.asStateFlow()

    private val _newTodoAtTop = MutableStateFlow(false)
    val newTodoAtTopFlow: StateFlow<Boolean> = _newTodoAtTop.asStateFlow()

    private val _hiddenCalendars = MutableStateFlow<Set<Long>>(emptySet())
    val hiddenCalendarsFlow: StateFlow<Set<Long>> = _hiddenCalendars.asStateFlow()

    private val _snoozeMinutes = MutableStateFlow(10)
    val snoozeMinutesFlow: StateFlow<Int> = _snoozeMinutes.asStateFlow()

    fun init(ctx: Context) {
        val p = prefs(ctx)
        _bubbleNudge.value = p.getBoolean(BUBBLE_NUDGE, false)
        _antiDrift.value = p.getBoolean(ANTI_DRIFT, true)
        _newTodoAtTop.value = p.getBoolean(NEW_TODO_AT_TOP, false)
        _hiddenCalendars.value = p.getStringSet(HIDDEN_CALENDAR_IDS, emptySet())
            ?.mapNotNull { it.toLongOrNull() }?.toSet().orEmpty()
        val savedDelay = if (p.contains(SNOOZE_MINUTES)) p.getInt(SNOOZE_MINUTES, 10) else p.getInt(READY_MINUTES, 10)
        _snoozeMinutes.value = savedDelay.coerceIn(1, MAX_SNOOZE_MINUTES)
    }

    /** Quick picks in the focus sheet, in minutes. */
    val FOCUS_PRESETS = listOf(5, 15, 25, 45)
    val FOCUS_RANGE = 1..(23 * 60 + 59)
    val READY_CHOICES = listOf(2, 5, 10, 15, 30)
    const val MAX_SNOOZE_MINUTES = 240
    val SNOOZE_PRESETS = listOf(5, 10, 15, 30)

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun goalsNotification(ctx: Context) = prefs(ctx).getBoolean(GOALS_NOTIFICATION, true)

    fun setGoalsNotification(ctx: Context, on: Boolean) {
        prefs(ctx).edit { putBoolean(GOALS_NOTIFICATION, on) }
        GoalsNotification.update(ctx)
    }

    fun bubbleNudge(ctx: Context) = prefs(ctx).getBoolean(BUBBLE_NUDGE, false)

    fun setBubbleNudge(ctx: Context, on: Boolean) {
        prefs(ctx).edit { putBoolean(BUBBLE_NUDGE, on) }
        _bubbleNudge.value = on
    }

    /** Whether Anchor anti-drift / automatic app capture is enabled (also requires Usage Access). */
    fun antiDrift(ctx: Context) = prefs(ctx).getBoolean(ANTI_DRIFT, true)

    fun setAntiDrift(ctx: Context, on: Boolean) {
        prefs(ctx).edit { putBoolean(ANTI_DRIFT, on) }
        _antiDrift.value = on
    }

    /** Whether newly added Today to-dos default to the top (true) or bottom (false) of the list. */
    fun newTodoAtTop(ctx: Context) = prefs(ctx).getBoolean(NEW_TODO_AT_TOP, false)

    fun setNewTodoAtTop(ctx: Context, atTop: Boolean) {
        prefs(ctx).edit { putBoolean(NEW_TODO_AT_TOP, atTop) }
        _newTodoAtTop.value = atTop
    }

    fun askedNotifications(ctx: Context) = prefs(ctx).getBoolean(ASKED_NOTIFICATIONS, false)
    fun setAskedNotifications(ctx: Context) = prefs(ctx).edit { putBoolean(ASKED_NOTIFICATIONS, true) }

    /** How long a focus block lasts. 25 is the classic; people with ADHD often do better shorter. */
    fun focusMinutes(ctx: Context) = prefs(ctx).getInt(FOCUS_MINUTES, 25)
    fun setFocusMinutes(ctx: Context, minutes: Int) = prefs(ctx).edit { putInt(FOCUS_MINUTES, minutes) }

    /** Shared cross-app default for Focus "Start in", reminder snooze, and snoozing pinned pills. */
    fun snoozeMinutes(ctx: Context): Int {
        val p = prefs(ctx)
        val raw = if (p.contains(SNOOZE_MINUTES)) p.getInt(SNOOZE_MINUTES, 10) else p.getInt(READY_MINUTES, 10)
        return raw.coerceIn(1, MAX_SNOOZE_MINUTES)
    }

    fun setSnoozeMinutes(ctx: Context, minutes: Int) {
        val clamped = minutes.coerceIn(1, MAX_SNOOZE_MINUTES)
        prefs(ctx).edit {
            putInt(SNOOZE_MINUTES, clamped)
            putInt(READY_MINUTES, clamped)
        }
        _snoozeMinutes.value = clamped
    }

    /** The "get ready" countdown before a focus block (kept in sync with [snoozeMinutes]). */
    fun readyMinutes(ctx: Context) = snoozeMinutes(ctx)
    fun setReadyMinutes(ctx: Context, minutes: Int) = setSnoozeMinutes(ctx, minutes)

    fun setupHidden(ctx: Context) = prefs(ctx).getBoolean(SETUP_HIDDEN, false)
    fun setSetupHidden(ctx: Context, hidden: Boolean) = prefs(ctx).edit { putBoolean(SETUP_HIDDEN, hidden) }

    /** Minutes since midnight when the silent Morning Today card surfaces (default 08:00). */
    fun morningBriefingMinutes(ctx: Context) = prefs(ctx).getInt(MORNING_BRIEFING_MINUTES, 8 * 60)
    fun setMorningBriefingMinutes(ctx: Context, minutes: Int) =
        prefs(ctx).edit { putInt(MORNING_BRIEFING_MINUTES, minutes.coerceIn(0, 23 * 60 + 59)) }

    /** Minutes since midnight when the silent Evening Tomorrow check arms (default 21:00). */
    fun eveningBriefingMinutes(ctx: Context) = prefs(ctx).getInt(EVENING_BRIEFING_MINUTES, 21 * 60)
    fun setEveningBriefingMinutes(ctx: Context, minutes: Int) =
        prefs(ctx).edit { putInt(EVENING_BRIEFING_MINUTES, minutes.coerceIn(0, 23 * 60 + 59)) }

    fun todayAckDate(ctx: Context): String? = prefs(ctx).getString(TODAY_ACK_DATE, null)
    fun setTodayAckDate(ctx: Context, isoDate: String) = prefs(ctx).edit { putString(TODAY_ACK_DATE, isoDate) }

    fun tomorrowAckDate(ctx: Context): String? = prefs(ctx).getString(TOMORROW_ACK_DATE, null)
    fun setTomorrowAckDate(ctx: Context, isoDate: String) = prefs(ctx).edit { putString(TOMORROW_ACK_DATE, isoDate) }

    fun tomorrowSnoozedUntil(ctx: Context): Long = prefs(ctx).getLong(TOMORROW_SNOOZED_UNTIL, 0L)
    fun setTomorrowSnoozedUntil(ctx: Context, epochMs: Long) = prefs(ctx).edit { putLong(TOMORROW_SNOOZED_UNTIL, epochMs) }

    fun hiddenCalendarIds(ctx: Context): Set<Long> = _hiddenCalendars.value

    fun setCalendarVisible(ctx: Context, calendarId: Long, visible: Boolean) {
        val next = if (visible) _hiddenCalendars.value - calendarId else _hiddenCalendars.value + calendarId
        _hiddenCalendars.value = next
        prefs(ctx).edit { putStringSet(HIDDEN_CALENDAR_IDS, next.map { it.toString() }.toSet()) }
    }

    /** Last app versionCode that flushed & redrew home-screen widgets (prevents stale launcher RemoteViews). */
    fun lastWidgetVersionCode(ctx: Context): Long = prefs(ctx).getLong(LAST_WIDGET_VERSION_CODE, 0L)
    fun setLastWidgetVersionCode(ctx: Context, versionCode: Long) =
        prefs(ctx).edit { putLong(LAST_WIDGET_VERSION_CODE, versionCode) }
}

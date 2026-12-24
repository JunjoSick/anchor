package dev.junjo.anchor.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import dev.junjo.anchor.CLOCK_24H
import dev.junjo.anchor.clockTime
import dev.junjo.anchor.reminders.Reminders
import dev.junjo.anchor.widget.Widgets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.UUID
import java.util.concurrent.Executors

/**
 * A reminder that repeats at the same time on chosen days. Same sync-ready fields as [Todo]:
 * random id, updatedAt and soft delete.
 */
data class Reminder(
    val id: String,
    val text: String,
    val hour: Int,
    val minute: Int,
    /** Bit 0 = Monday … bit 6 = Sunday. */
    val days: Int = ALL_DAYS,
    val enabled: Boolean = true,
    /** When it goes off, also put it on today's goal list so it stays in sight until ticked off. */
    val addAsGoal: Boolean = true,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
    /** Rings and fills the screen like an alarm clock, instead of a normal notification. */
    val alarm: Boolean = false,
    /**
     * 0: repeats at [hour]:[minute] on the picked [days]. Otherwise repeats every this many
     * minutes (a whole number of days and/or hours), counted from [startAt]; [days] is unused.
     */
    val everyMinutes: Int = 0,
    /** For a repeat every few days or hours: the first time it goes off. For a one-off: when. */
    val startAt: Long = 0,
    /** Goes off once, at [startAt] ("remind me in 40 minutes"), instead of repeating. */
    val once: Boolean = false,
    /** Optional checklist sub-steps stamped fresh (unchecked) onto the to-do when this routine fires or starts. */
    val steps: String? = null,
    /** On-demand routine template (no clock schedule; started manually with ▶). */
    val onDemand: Boolean = false,
    /** Optional follow-up visual nudge interval in minutes while open (0 = off; 15 / 30 / 60). */
    val nudgeMinutes: Int = 0,
    /** Keeps a non-tuckable pill on screen as soon as this reminder fires, until ticked off or snoozed. */
    val pinPill: Boolean = false,
    /** Optional per-day time overrides (minutes since midnight 0..1439) for [days]-scheduled routines. */
    val dayTimes: Map<DayOfWeek, Int> = emptyMap(),
    /** Optional linked counters stamped onto each created to-do when this reminder fires or starts. */
    val counters: List<CounterLink> = emptyList(),
) {
    val repeatsByInterval: Boolean get() = !once && !onDemand && everyMinutes > 0

    val stepCount: Int
        get() = steps?.let {
            Checklist.parse(it).filterIsInstance<NoteLine.Item>().count { item -> item.text.isNotBlank() }
        } ?: 0

    val hasSteps: Boolean get() = stepCount > 0

    /** A one-off that has already gone off: no longer shown in the list. */
    fun isPast(now: Long = System.currentTimeMillis()) = once && startAt <= now

    fun isOn(day: DayOfWeek) = days and (1 shl (day.value - 1)) != 0

    /** Effective minutes-since-midnight on [day], falling back to [hour]:[minute]. */
    fun minutesOn(day: DayOfWeek): Int =
        dayTimes[day]?.coerceIn(0, DAY_MINUTES - 1) ?: (hour * 60 + minute)

    /** Effective local clock time on [day]. */
    fun timeOn(day: DayOfWeek): LocalTime =
        minutesOn(day).let { LocalTime.of(it / 60, it % 60) }

    val hasDayTimeOverrides: Boolean
        get() = !once && !onDemand && !repeatsByInterval && dayTimes.entries.any { (d, mins) ->
            isOn(d) && mins != hour * 60 + minute
        }

    val timeText: String
        get() = clockTime(hour, minute)

    val daysText: String
        get() = when {
            onDemand -> "On demand"
            once -> "Once"
            repeatsByInterval -> "${intervalText(everyMinutes)}, from $timeText"
            hasDayTimeOverrides -> {
                val baseMins = hour * 60 + minute
                val grouped = LinkedHashMap<Int, MutableList<DayOfWeek>>()
                val enabledDays = DayOfWeek.entries.filter { isOn(it) }
                // Put the base time group first if any enabled day uses it.
                val baseDays = enabledDays.filter { minutesOn(it) == baseMins }
                if (baseDays.isNotEmpty()) grouped[baseMins] = baseDays.toMutableList()
                enabledDays.forEach { d ->
                    val m = minutesOn(d)
                    if (m != baseMins) grouped.getOrPut(m) { mutableListOf() }.add(d)
                }
                grouped.entries.joinToString(" · ") { (mins, group) ->
                    val t = LocalTime.of(mins / 60, mins % 60).format(CLOCK_24H)
                    "${formatDayGroup(group)} $t"
                }
            }
            else -> when (days) {
                ALL_DAYS -> "Every day"
                WEEKDAYS -> "Weekdays"
                WEEKEND -> "Weekends"
                0 -> "No days picked"
                else -> DayOfWeek.entries.filter { isOn(it) }.joinToString(", ") { SHORT_NAMES[it.value - 1] }
            }
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("text", text)
        put("hour", hour)
        put("minute", minute)
        put("days", days)
        put("enabled", enabled)
        put("addAsGoal", addAsGoal)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("deleted", deleted)
        put("alarm", alarm)
        put("everyMinutes", everyMinutes)
        put("startAt", startAt)
        put("once", once)
        if (!steps.isNullOrBlank()) put("steps", steps)
        if (onDemand) put("onDemand", true)
        if (nudgeMinutes > 0) put("nudgeMinutes", nudgeMinutes)
        if (pinPill) put("pinPill", true)
        if (dayTimes.isNotEmpty()) {
            put(
                "dayTimes",
                JSONObject().apply {
                    dayTimes.forEach { (d, mins) -> put(d.value.toString(), mins) }
                },
            )
        }
        if (counters.isNotEmpty()) put("counters", CounterLink.listToJson(counters))
    }

    companion object {
        const val ALL_DAYS = 0b1111111
        const val WEEKDAYS = 0b0011111
        const val WEEKEND = 0b1100000
        val SHORT_NAMES = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

        fun new(
            text: String,
            hour: Int,
            minute: Int,
            days: Int,
            addAsGoal: Boolean,
            steps: String? = null,
            counters: List<CounterLink> = emptyList(),
        ): Reminder {
            val now = System.currentTimeMillis()
            return Reminder(
                UUID.randomUUID().toString(), text, hour, minute, days, true, addAsGoal, now, now,
                steps = Checklist.resetAll(steps),
                counters = counters.map { it.fresh() },
            )
        }

        /** An unscheduled reusable checklist/routine template started on demand with ▶. */
        fun onDemand(text: String, steps: String? = null, counters: List<CounterLink> = emptyList()): Reminder {
            val now = System.currentTimeMillis()
            return Reminder(
                id = UUID.randomUUID().toString(),
                text = text.trim(),
                hour = 9,
                minute = 0,
                days = 0,
                enabled = true,
                addAsGoal = true,
                createdAt = now,
                updatedAt = now,
                steps = Checklist.resetAll(steps),
                onDemand = true,
                counters = counters.map { it.fresh() },
            )
        }

        /** A one-off reminder at [at]. It still lands on the goal list when it goes off. */
        fun once(text: String, at: Long, alarm: Boolean, steps: String? = null, counters: List<CounterLink> = emptyList()): Reminder {
            val now = System.currentTimeMillis()
            val time = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
            return Reminder(
                UUID.randomUUID().toString(), text.trim(), time.hour, time.minute, days = 0,
                createdAt = now, updatedAt = now, alarm = alarm, startAt = at, once = true,
                steps = Checklist.normalizeSteps(steps),
                counters = counters.map { it.fresh() },
            )
        }

        /** The next time [hour]:[minute] comes round — later today if still ahead, otherwise tomorrow. */
        fun nextOccurrence(hour: Int, minute: Int, now: ZonedDateTime = ZonedDateTime.now()): Long {
            val today = now.toLocalDate().atTime(hour, minute).atZone(now.zone)
            val target = if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(hour, minute).atZone(now.zone)
            return target.toInstant().toEpochMilli()
        }

        /**
         * Where a repeat every few days or hours starts, from the time of day picked for it.
         * Whole days: the next time that clock time comes round, so "every 2 days at 9:00" set at
         * 10:00 starts tomorrow, not in two days. With hours: today at that time, even if it has
         * passed, so "every 3 hours from 8:00" set at 10:00 next goes off at 11:00.
         */
        fun intervalStart(hour: Int, minute: Int, everyMinutes: Int, now: ZonedDateTime = ZonedDateTime.now()): Long {
            val today = now.toLocalDate().atTime(hour, minute).atZone(now.zone)
            val start = if (everyMinutes % DAY_MINUTES == 0 && !today.isAfter(now)) {
                now.toLocalDate().plusDays(1).atTime(hour, minute).atZone(now.zone)
            } else today
            return start.toInstant().toEpochMilli()
        }

        fun fromJson(o: JSONObject): Reminder {
            val rawDayTimes = o.optJSONObject("dayTimes")
            val parsedDayTimes = if (rawDayTimes != null) {
                buildMap {
                    val keys = rawDayTimes.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val dow = k.toIntOrNull()?.takeIf { it in 1..7 }?.let { DayOfWeek.of(it) } ?: continue
                        val mins = rawDayTimes.optInt(k, -1)
                        if (mins in 0 until DAY_MINUTES) put(dow, mins)
                    }
                }
            } else emptyMap()
            return Reminder(
                id = o.getString("id"),
                text = o.getString("text"),
                hour = o.getInt("hour"),
                minute = o.getInt("minute"),
                days = o.optInt("days", ALL_DAYS),
                enabled = o.optBoolean("enabled", true),
                addAsGoal = o.optBoolean("addAsGoal", true),
                createdAt = o.getLong("createdAt"),
                updatedAt = o.getLong("updatedAt"),
                deleted = o.optBoolean("deleted", false),
                alarm = o.optBoolean("alarm", false),
                everyMinutes = o.optInt("everyMinutes", 0),
                startAt = o.optLong("startAt", 0),
                once = o.optBoolean("once", false),
                steps = if (o.has("steps") && !o.isNull("steps")) o.getString("steps").takeIf { it.isNotBlank() } else null,
                onDemand = o.optBoolean("onDemand", false),
                nudgeMinutes = o.optInt("nudgeMinutes", 0).coerceAtLeast(0),
                pinPill = o.optBoolean("pinPill", false),
                dayTimes = parsedDayTimes,
                counters = CounterLink.listFromJson(o.optJSONArray("counters")).map { it.fresh() },
            )
        }

        /**
         * Normalizes per-day overrides: drops disabled days and redundant base-time entries, and if
         * every enabled day shares one override time, promotes that time to the base clock.
         */
        fun normalizeDayTimes(
            baseHour: Int,
            baseMinute: Int,
            days: Int,
            overrides: Map<DayOfWeek, Int>,
        ): Triple<Int, Int, Map<DayOfWeek, Int>> {
            val enabled = DayOfWeek.entries.filter { days and (1 shl (it.value - 1)) != 0 }
            if (enabled.isEmpty() || overrides.isEmpty()) return Triple(baseHour, baseMinute, emptyMap())
            val baseMins = baseHour * 60 + baseMinute
            val filtered = overrides.filter { (d, mins) ->
                (days and (1 shl (d.value - 1)) != 0) && mins in 0 until DAY_MINUTES && mins != baseMins
            }
            if (filtered.isEmpty()) return Triple(baseHour, baseMinute, emptyMap())
            val distinctEffective = enabled.map { filtered[it] ?: baseMins }.distinct()
            if (distinctEffective.size == 1) {
                val single = distinctEffective.first()
                return Triple(single / 60, single % 60, emptyMap())
            }
            return Triple(baseHour, baseMinute, filtered)
        }

        private fun formatDayGroup(days: List<DayOfWeek>): String {
            var mask = 0
            days.forEach { mask = mask or (1 shl (it.value - 1)) }
            return when (mask) {
                ALL_DAYS -> "Every day"
                WEEKDAYS -> "Mon–Fri"
                WEEKEND -> "Sat–Sun"
                else -> days.joinToString(", ") { SHORT_NAMES[it.value - 1] }
            }
        }

        const val DAY_MINUTES = 24 * 60

        /** "Every 2 days", "Every 3 hours", "Every day and 6 hours". */
        fun intervalText(minutes: Int): String {
            val d = minutes / DAY_MINUTES
            val h = (minutes % DAY_MINUTES) / 60
            val days = when (d) { 0 -> null; 1 -> "day"; else -> "$d days" }
            val hours = when (h) { 0 -> null; 1 -> "hour"; else -> "$h hours" }
            return "Every " + listOfNotNull(days, hours).joinToString(" and ")
        }
    }
}

/** All reminders, saved to a JSON file. Every change reschedules the alarms. */
object ReminderStore {
    private const val TAG = "ReminderStore"

    /** Deleted repeating reminders are kept this long before pruning, matching [TodoStore]. */
    internal const val HISTORY_MS = 90L * 24 * 60 * 60 * 1000
    internal const val ONCE_KEEP_MS = 24L * 60 * 60 * 1000
    internal const val COMING_UP_WINDOW_MS = 24L * 60 * 60 * 1000
    internal const val COMING_UP_LIMIT = 3

    private lateinit var appContext: Context
    private lateinit var file: AtomicFile
    private val lock = Any()
    private val disk = Executors.newSingleThreadExecutor { Thread(it, "reminder-store") }

    private val _reminders = MutableStateFlow<List<Reminder>>(emptyList())
    val reminders: StateFlow<List<Reminder>> = _reminders.asStateFlow()

    fun init(context: Context) = synchronized(lock) {
        if (::file.isInitialized) return
        appContext = context.applicationContext
        file = AtomicFile(File(appContext.filesDir, "reminders.json"))
        _reminders.value = prune(read())
    }

    internal fun prune(reminders: List<Reminder>, now: Long = System.currentTimeMillis()): List<Reminder> {
        // One-offs that went off over a day ago are finished with (a snooze is long over);
        // deleted repeating reminders drop out after the history window.
        val onceCutoff = now - ONCE_KEEP_MS
        val deletedCutoff = now - HISTORY_MS
        return reminders.filter { !(it.once && it.startAt < onceCutoff) && (!it.deleted || it.updatedAt >= deletedCutoff) }
    }

    fun find(id: String): Reminder? = _reminders.value.firstOrNull { it.id == id }

    /** Visible reminders: one-offs still to come, soonest first, then the repeating ones by time of day. */
    fun visible(list: List<Reminder> = _reminders.value, now: Long = System.currentTimeMillis()): List<Reminder> =
        list.filter { !it.deleted && !it.isPast(now) }
            .sortedWith(compareBy({ !it.once }, { if (it.once) it.startAt else 0L }, { it.hour }, { it.minute }))

    /** One-off reminders due in the next 24 hours, soonest first, at most 3. */
    fun comingUp(list: List<Reminder> = _reminders.value, now: Long = System.currentTimeMillis()): List<Reminder> =
        list.filter { !it.deleted && it.enabled && it.once && it.startAt > now && it.startAt <= now + COMING_UP_WINDOW_MS }
            .sortedBy { it.startAt }
            .take(COMING_UP_LIMIT)

    /** Reusable on-demand routine templates (no clock schedule), oldest first. */
    fun onDemandRoutines(list: List<Reminder> = _reminders.value): List<Reminder> =
        list.filter { !it.deleted && it.onDemand }.sortedBy { it.createdAt }

    /** Adds the reminder, or replaces the one with the same id. */
    fun save(reminder: Reminder) {
        val changed = reminder.copy(text = reminder.text.trim(), updatedAt = System.currentTimeMillis())
        synchronized(lock) {
            val list = _reminders.value
            val next = if (list.any { it.id == changed.id }) list.map { if (it.id == changed.id) changed else it } else list + changed
            _reminders.value = next
            disk.execute { write(next) } // Off the main thread, in order; see TodoStore.
        }
        Reminders.schedule(appContext, changed)
        if (changed.once) Widgets.refresh(appContext, scheduleBoundary = true)
    }

    fun delete(id: String) {
        find(id)?.let { save(it.copy(deleted = true)) }
    }

    fun merge(incoming: List<Reminder>) {
        if (incoming.isEmpty()) return
        synchronized(lock) {
            val next = prune(Backup.mergeById(_reminders.value, incoming, Reminder::id, Reminder::updatedAt))
            _reminders.value = next
            disk.execute { write(next) }
        }
        Reminders.scheduleAll(appContext)
        Widgets.refresh(appContext, scheduleBoundary = true)
    }

    private fun read(): List<Reminder> = try {
        val array = JSONArray(file.readFully().toString(Charsets.UTF_8))
        List(array.length()) { Reminder.fromJson(array.getJSONObject(it)) }
    } catch (e: FileNotFoundException) {
        emptyList()
    } catch (e: Exception) {
        Log.e(TAG, "Could not read reminders; keeping a copy and starting empty", e)
        runCatching {
            file.baseFile.copyTo(File(appContext.filesDir, "reminders-unreadable-${System.currentTimeMillis()}.json"))
        }
        emptyList()
    }

    private fun write(list: List<Reminder>) {
        val array = JSONArray()
        list.forEach { array.put(it.toJson()) }
        val out = try {
            file.startWrite()
        } catch (e: IOException) {
            Log.e(TAG, "Could not save reminders", e)
            return
        }
        try {
            out.write(array.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            Log.e(TAG, "Could not save reminders", e)
        }
    }
}

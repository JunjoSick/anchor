package dev.junjo.anchor.calendar

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import dev.junjo.anchor.AnchorApp
import dev.junjo.anchor.data.Backup
import dev.junjo.anchor.widget.Widgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.Executors

/** Simple calendar recurrence matching Anchor's functional minimalism; complex Google RRULEs come from CalendarContract. */
enum class EventRepeat(val label: String) {
    NONE("Once"),
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
    YEARLY("Yearly"),
}

/** Multi-stage advance reminder presets tailored for ADHD time blindness ("now vs not-now"). */
enum class AdvanceAlert(val label: String, val shortLabel: String, val requiresTimed: Boolean) {
    ONE_WEEK("1 week before", "1w before", false),
    TWO_DAYS("2 days before", "2d before", false),
    DAY_BEFORE_10AM("Day before · 10:00", "Day before 10:00", false),
    MORNING_OF("Morning of", "Morning of", false),
    THIRTY_MIN("30 min before", "30m before", true),
    AT_START("At time", "At start", true);

    val isAdvanceDay: Boolean
        get() = this == ONE_WEEK || this == TWO_DAYS || this == DAY_BEFORE_10AM
}

/**
 * One local Anchor calendar event, stored in `events.json` with sync-ready id/updatedAt/soft-delete.
 */
data class CalendarEvent(
    val id: String,
    val title: String,
    /** ISO LocalDate string (`YYYY-MM-DD`). For repeating events, the start/anchor date. */
    val date: String,
    /** Minutes since midnight (`0..1439`), or null for an all-day event. */
    val startMinute: Int? = null,
    /** Optional time-block end in minutes since midnight (`!= startMinute`; `< startMinute` ends the next day). */
    val endMinute: Int? = null,
    val repeat: EventRepeat = EventRepeat.NONE,
    val alerts: Set<AdvanceAlert> = DEFAULT_ALERTS,
    /** Whether same-day `AT_START` / `THIRTY_MIN` alerts ring like an alarm. */
    val alarm: Boolean = false,
    /** Whether same-day alerts also place the event onto the active To-do list. */
    val addAsGoal: Boolean = true,
    val notes: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
) {
    val isAllDay: Boolean get() = startMinute == null
    val endsNextDay: Boolean get() = startMinute != null && endMinute != null && endMinute < startMinute
    val localDate: LocalDate get() = LocalDate.parse(date)

    fun startAt(onDate: LocalDate, zone: ZoneId): Long? {
        val m = startMinute ?: return null
        return onDate.atTime(LocalTime.of(m / 60, m % 60)).atZone(zone).toInstant().toEpochMilli()
    }

    fun endAt(onDate: LocalDate, zone: ZoneId): Long? {
        val start = startMinute ?: return null
        val end = endMinute?.takeIf { it != start } ?: return null
        val endDate = if (end < start) onDate.plusDays(1) else onDate
        return endDate.atTime(LocalTime.of(end / 60, end % 60)).atZone(zone).toInstant().toEpochMilli()
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("date", date)
        if (startMinute != null) put("startMinute", startMinute)
        if (endMinute != null) put("endMinute", endMinute)
        if (repeat != EventRepeat.NONE) put("repeat", repeat.name)
        put("alerts", JSONArray().apply { alerts.forEach { put(it.name) } })
        put("alarm", alarm)
        put("addAsGoal", addAsGoal)
        if (!notes.isNullOrBlank()) put("notes", notes)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("deleted", deleted)
    }

    companion object {
        val DEFAULT_ALERTS: Set<AdvanceAlert> = setOf(AdvanceAlert.DAY_BEFORE_10AM, AdvanceAlert.MORNING_OF)

        fun new(
            title: String,
            date: LocalDate,
            startMinute: Int? = null,
            endMinute: Int? = null,
            repeat: EventRepeat = EventRepeat.NONE,
            alerts: Set<AdvanceAlert> = DEFAULT_ALERTS,
            alarm: Boolean = false,
            addAsGoal: Boolean = true,
            notes: String? = null,
        ): CalendarEvent {
            val now = System.currentTimeMillis()
            return CalendarEvent(
                id = UUID.randomUUID().toString(),
                title = title.trim(),
                date = date.toString(),
                startMinute = startMinute,
                endMinute = endMinute?.takeIf { startMinute != null && it != startMinute },
                repeat = repeat,
                alerts = alerts,
                alarm = alarm,
                addAsGoal = addAsGoal,
                notes = notes?.trim()?.takeIf { it.isNotEmpty() },
                createdAt = now,
                updatedAt = now,
            )
        }

        fun fromJson(o: JSONObject): CalendarEvent {
            val alertArr = o.optJSONArray("alerts")
            val parsedAlerts = if (alertArr != null) {
                buildSet {
                    for (i in 0 until alertArr.length()) {
                        runCatching { AdvanceAlert.valueOf(alertArr.getString(i)) }.getOrNull()?.let(::add)
                    }
                }
            } else DEFAULT_ALERTS
            return CalendarEvent(
                id = o.getString("id"),
                title = o.getString("title"),
                date = o.getString("date"),
                startMinute = if (o.has("startMinute") && !o.isNull("startMinute")) o.getInt("startMinute") else null,
                endMinute = if (o.has("endMinute") && !o.isNull("endMinute")) o.getInt("endMinute") else null,
                repeat = runCatching { EventRepeat.valueOf(o.optString("repeat", "NONE")) }.getOrDefault(EventRepeat.NONE),
                alerts = parsedAlerts,
                alarm = o.optBoolean("alarm", false),
                addAsGoal = o.optBoolean("addAsGoal", true),
                notes = if (o.has("notes") && !o.isNull("notes")) o.getString("notes").takeIf { it.isNotBlank() } else null,
                createdAt = o.getLong("createdAt"),
                updatedAt = o.getLong("updatedAt"),
                deleted = o.optBoolean("deleted", false),
            )
        }
    }
}

/**
 * Local Anchor advance-alert presets attached to a read-only Android Calendar (`CalendarContract`)
 * event, so Google/work invites get Anchor's reliable multi-stage heads-ups without writing back.
 */
data class ExternalEventAlerts(
    val key: String,
    val title: String,
    val eventDate: String,
    val startAt: Long,
    val allDay: Boolean,
    val alerts: Set<AdvanceAlert>,
    val alarm: Boolean = false,
    val addAsGoal: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("title", title)
        put("eventDate", eventDate)
        put("startAt", startAt)
        put("allDay", allDay)
        put("alerts", JSONArray().apply { alerts.forEach { put(it.name) } })
        put("alarm", alarm)
        put("addAsGoal", addAsGoal)
        put("updatedAt", updatedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): ExternalEventAlerts {
            val arr = o.optJSONArray("alerts")
            val set = buildSet {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        runCatching { AdvanceAlert.valueOf(arr.getString(i)) }.getOrNull()?.let(::add)
                    }
                }
            }
            return ExternalEventAlerts(
                key = o.getString("key"),
                title = o.getString("title"),
                eventDate = o.getString("eventDate"),
                startAt = o.getLong("startAt"),
                allDay = o.optBoolean("allDay", false),
                alerts = set,
                alarm = o.optBoolean("alarm", false),
                addAsGoal = o.optBoolean("addAsGoal", true),
                updatedAt = o.optLong("updatedAt", 0L),
            )
        }
    }
}

/** Local JSON persistence for Anchor calendar events (`events.json`) and external alert attachments. */
object EventStore {
    private const val TAG = "EventStore"
    internal const val HISTORY_MS = 90L * 24 * 60 * 60 * 1000
    internal const val EXTERNAL_PAST_KEEP_MS = 7L * 24 * 60 * 60 * 1000

    private lateinit var appContext: Context
    private lateinit var eventsFile: AtomicFile
    private lateinit var externalFile: AtomicFile
    private val lock = Any()
    private val disk = Executors.newSingleThreadExecutor { Thread(it, "event-store") }

    private val _events = MutableStateFlow<List<CalendarEvent>>(emptyList())
    val events: StateFlow<List<CalendarEvent>> = _events.asStateFlow()

    private val _externalAlerts = MutableStateFlow<List<ExternalEventAlerts>>(emptyList())
    val externalAlerts: StateFlow<List<ExternalEventAlerts>> = _externalAlerts.asStateFlow()

    fun init(context: Context) = synchronized(lock) {
        if (::eventsFile.isInitialized) return
        appContext = context.applicationContext
        eventsFile = AtomicFile(File(appContext.filesDir, "events.json"))
        externalFile = AtomicFile(File(appContext.filesDir, "external_alerts.json"))
        _events.value = prune(readEvents())
        _externalAlerts.value = pruneExternal(readExternal())
    }

    internal fun prune(list: List<CalendarEvent>, now: Long = System.currentTimeMillis()): List<CalendarEvent> {
        val cutoff = now - HISTORY_MS
        return list.filter { !it.deleted || it.updatedAt >= cutoff }
    }

    internal fun pruneExternal(list: List<ExternalEventAlerts>, now: Long = System.currentTimeMillis()): List<ExternalEventAlerts> {
        val cutoff = now - EXTERNAL_PAST_KEEP_MS
        return list.filter { it.alerts.isNotEmpty() && it.startAt >= cutoff }
    }

    fun find(id: String): CalendarEvent? = _events.value.firstOrNull { it.id == id }

    fun findExternalAlerts(key: String): ExternalEventAlerts? = _externalAlerts.value.firstOrNull { it.key == key }

    fun active(list: List<CalendarEvent> = _events.value): List<CalendarEvent> =
        list.filter { !it.deleted }

    fun save(event: CalendarEvent) {
        val clean = event.copy(
            title = event.title.trim(),
            notes = event.notes?.trim()?.takeIf { it.isNotEmpty() },
            endMinute = event.endMinute?.takeIf { event.startMinute != null && it != event.startMinute },
            updatedAt = System.currentTimeMillis(),
        )
        if (clean.title.isEmpty() && !clean.deleted) return
        synchronized(lock) {
            val list = _events.value
            val next = if (list.any { it.id == clean.id }) list.map { if (it.id == clean.id) clean else it } else list + clean
            _events.value = next
            disk.execute { writeJson(eventsFile, next.map { it.toJson() }) }
        }
        CalendarAlerts.scheduleAll(appContext)
        Widgets.refresh(appContext, scheduleBoundary = true)
        AnchorApp.scope.launch(Dispatchers.IO) { Briefings.evaluateAll(appContext) }
    }

    fun delete(id: String) {
        find(id)?.let { save(it.copy(deleted = true)) }
    }

    fun saveExternalAlerts(override: ExternalEventAlerts) {
        val updated = override.copy(updatedAt = System.currentTimeMillis())
        synchronized(lock) {
            val without = _externalAlerts.value.filterNot { it.key == updated.key }
            val next = if (updated.alerts.isEmpty()) without else without + updated
            _externalAlerts.value = next
            disk.execute { writeJson(externalFile, next.map { it.toJson() }) }
        }
        CalendarAlerts.scheduleAll(appContext)
    }

    fun merge(incoming: List<CalendarEvent>) {
        if (incoming.isEmpty()) return
        synchronized(lock) {
            val next = prune(Backup.mergeById(_events.value, incoming, CalendarEvent::id, CalendarEvent::updatedAt))
            _events.value = next
            disk.execute { writeJson(eventsFile, next.map { it.toJson() }) }
        }
        CalendarAlerts.scheduleAll(appContext)
        Widgets.refresh(appContext, scheduleBoundary = true)
        AnchorApp.scope.launch(Dispatchers.IO) { Briefings.evaluateAll(appContext) }
    }

    private fun readEvents(): List<CalendarEvent> = try {
        val array = JSONArray(eventsFile.readFully().toString(Charsets.UTF_8))
        List(array.length()) { CalendarEvent.fromJson(array.getJSONObject(it)) }
    } catch (_: FileNotFoundException) {
        emptyList()
    } catch (e: Exception) {
        Log.e(TAG, "Could not read events; keeping a copy and starting empty", e)
        runCatching {
            eventsFile.baseFile.copyTo(File(appContext.filesDir, "events-unreadable-${System.currentTimeMillis()}.json"))
        }
        emptyList()
    }

    private fun readExternal(): List<ExternalEventAlerts> = try {
        val array = JSONArray(externalFile.readFully().toString(Charsets.UTF_8))
        List(array.length()) { ExternalEventAlerts.fromJson(array.getJSONObject(it)) }
    } catch (_: FileNotFoundException) {
        emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    private fun writeJson(target: AtomicFile, items: List<JSONObject>) {
        val array = JSONArray()
        items.forEach { array.put(it) }
        val out = try {
            target.startWrite()
        } catch (e: IOException) {
            Log.e(TAG, "Could not save ${target.baseFile.name}", e)
            return
        }
        try {
            out.write(array.toString().toByteArray(Charsets.UTF_8))
            target.finishWrite(out)
        } catch (e: IOException) {
            target.failWrite(out)
            Log.e(TAG, "Could not save ${target.baseFile.name}", e)
        }
    }
}

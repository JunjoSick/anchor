package dev.junjo.anchor.data

import dev.junjo.anchor.calendar.CalendarEvent
import dev.junjo.anchor.calendar.EventStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Plain JSON backup of all to-dos, notes, reminders and calendar events, for switching phones or reinstalling.
 *
 * Importing merges by id and keeps the newest [updatedAt], so importing onto a fresh install
 * restores everything and importing onto an existing one never wipes newer changes or duplicates
 * items. The JSON top-level key stays "goals" (version 1) for compatibility with v0.5 backups.
 */
object Backup {
    private const val VERSION = 1

    data class Snapshot(
        val todos: List<Todo>,
        val notes: List<Note>,
        val reminders: List<Reminder>,
        val events: List<CalendarEvent> = emptyList(),
        val counters: List<Counter> = emptyList(),
    )

    data class Summary(
        val todos: Int,
        val notes: Int,
        val reminders: Int,
        val events: Int = 0,
        val counters: Int = 0,
    ) {
        fun message(): String {
            val parts = buildList {
                if (todos > 0) add(if (todos == 1) "1 to-do" else "$todos to-dos")
                if (notes > 0) add(if (notes == 1) "1 note" else "$notes notes")
                if (reminders > 0) add(if (reminders == 1) "1 reminder" else "$reminders reminders")
                if (events > 0) add(if (events == 1) "1 event" else "$events events")
                if (counters > 0) add(if (counters == 1) "1 counter" else "$counters counters")
            }
            return if (parts.isEmpty()) "Backup imported (nothing active to restore)"
            else "Restored ${parts.joinToString(", ")}"
        }
    }

    fun toJson(snapshot: Snapshot, exportedAt: Long = System.currentTimeMillis()): String = JSONObject().apply {
        put("version", VERSION)
        put("exportedAt", exportedAt)
        put("goals", JSONArray().apply { snapshot.todos.forEach { put(it.toJson()) } })
        put("notes", JSONArray().apply { snapshot.notes.forEach { put(it.toJson()) } })
        put("reminders", JSONArray().apply { snapshot.reminders.forEach { put(it.toJson()) } })
        if (snapshot.events.isNotEmpty()) {
            put("events", JSONArray().apply { snapshot.events.forEach { put(it.toJson()) } })
        }
        if (snapshot.counters.isNotEmpty()) {
            put("counters", JSONArray().apply { snapshot.counters.forEach { put(it.toJson()) } })
        }
    }.toString(2)

    fun fromJson(raw: String): Snapshot {
        val root = JSONObject(raw)
        require(root.has("goals") || root.has("notes") || root.has("reminders") || root.has("events") || root.has("counters")) {
            "Not an Anchor backup file"
        }
        val todos = root.optJSONArray("goals")?.let { a ->
            List(a.length()) { Todo.fromJson(a.getJSONObject(it)) }
        } ?: emptyList()
        val notes = root.optJSONArray("notes")?.let { a ->
            List(a.length()) { Note.fromJson(a.getJSONObject(it)) }
        } ?: emptyList()
        val reminders = root.optJSONArray("reminders")?.let { a ->
            List(a.length()) { Reminder.fromJson(a.getJSONObject(it)) }
        } ?: emptyList()
        val events = root.optJSONArray("events")?.let { a ->
            List(a.length()) { CalendarEvent.fromJson(a.getJSONObject(it)) }
        } ?: emptyList()
        val counters = root.optJSONArray("counters")?.let { a ->
            List(a.length()) { Counter.fromJson(a.getJSONObject(it)) }
        } ?: emptyList()
        return Snapshot(todos, notes, reminders, events, counters)
    }

    /** Merges two sync-ready lists by id, keeping whichever copy has the newer [updatedAt]. */
    fun <T> mergeById(
        existing: List<T>,
        incoming: List<T>,
        id: (T) -> String,
        updatedAt: (T) -> Long,
    ): List<T> {
        val merged = LinkedHashMap<String, T>(existing.size + incoming.size)
        existing.forEach { merged[id(it)] = it }
        incoming.forEach { item ->
            val key = id(item)
            val current = merged[key]
            if (current == null || updatedAt(item) > updatedAt(current)) {
                merged[key] = item
            }
        }
        return merged.values.toList()
    }

    fun exportJson(): String = toJson(
        Snapshot(
            todos = TodoStore.todos.value,
            notes = NoteStore.notes.value,
            reminders = ReminderStore.reminders.value,
            events = EventStore.events.value,
            counters = CounterStore.counters.value,
        ),
    )

    fun importJson(raw: String, now: Long = System.currentTimeMillis()): Summary {
        val snapshot = fromJson(raw)
        TodoStore.merge(snapshot.todos)
        NoteStore.merge(snapshot.notes)
        ReminderStore.merge(snapshot.reminders)
        EventStore.merge(snapshot.events)
        CounterStore.merge(snapshot.counters)
        return Summary(
            todos = snapshot.todos.allOpen().size,
            notes = snapshot.notes.visible().size,
            reminders = ReminderStore.visible(snapshot.reminders, now).size,
            events = EventStore.active(snapshot.events).size,
            counters = snapshot.counters.activeCounters().size,
        )
    }
}

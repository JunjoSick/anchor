package dev.junjo.anchor.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import dev.junjo.anchor.AppPrefs
import dev.junjo.anchor.notify.GoalsNotification
import dev.junjo.anchor.reminders.Reminders
import dev.junjo.anchor.widget.Widgets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/**
 * All to-dos, kept in memory and saved to a small JSON file on every change.
 *
 * A list of a few dozen to-dos doesn't need a database; a JSON file is simple to read, back up
 * and later sync. Every change also refreshes the widget and the lock-screen notification, so
 * what's on screen never falls out of step with the app.
 */
object TodoStore {
    private const val TAG = "TodoStore"

    /** Kept as "goals.json" so upgrades from v0.5.x keep their saved to-dos untouched. */
    private const val FILE_NAME = "goals.json"

    /** Finished and deleted to-dos are kept this long before pruning. */
    private const val HISTORY_MS = 90L * 24 * 60 * 60 * 1000

    private lateinit var appContext: Context
    private lateinit var file: AtomicFile
    private val lock = Any()
    private val disk = Executors.newSingleThreadExecutor { Thread(it, "todo-store") }

    private val _todos = MutableStateFlow<List<Todo>>(emptyList())
    val todos: StateFlow<List<Todo>> = _todos.asStateFlow()

    fun init(context: Context) = synchronized(lock) {
        if (::file.isInitialized) return
        appContext = context.applicationContext
        file = AtomicFile(File(appContext.filesDir, FILE_NAME))
        _todos.value = prune(read())
    }

    data class StepToggleResult(
        val previousSteps: String?,
        val completedParent: Boolean,
        val counterChanges: List<CounterChange> = emptyList(),
    )

    private fun topOrder(list: List<Todo>, later: Boolean = false): Double {
        val bucket = if (later) list.whenever() else list.active()
        return (bucket.minOfOrNull { it.effectiveOrder() } ?: ORDER_STEP) - ORDER_STEP
    }

    private fun bottomOrder(list: List<Todo>, later: Boolean = false): Double {
        val bucket = if (later) list.whenever() else list.active()
        return (bucket.maxOfOrNull { it.effectiveOrder() } ?: 0.0) + ORDER_STEP
    }

    /**
     * Adds a to-do. Returns null if the text was blank.
     * When [putFirst] is null, follows Settings' `newTodoAtTop` preference for Today items (Whenever appends).
     */
    fun add(
        text: String,
        putFirst: Boolean? = null,
        steps: String? = null,
        later: Boolean = false,
        spoiler: Boolean = false,
        counters: List<CounterLink> = emptyList(),
        refillCounterId: String? = null,
    ): Todo? {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return null
        val cleanSteps = Checklist.normalizeSteps(steps)
        val now = System.currentTimeMillis()
        val atTop = putFirst ?: (!later && ::appContext.isInitialized && AppPrefs.newTodoAtTop(appContext))
        var created: Todo? = null
        update { list ->
            val order = if (atTop) topOrder(list, later) else bottomOrder(list, later)
            val todo = Todo(
                id = UUID.randomUUID().toString(),
                text = clean,
                day = today(),
                createdAt = now,
                updatedAt = now,
                order = order,
                steps = cleanSteps,
                later = later,
                spoiler = spoiler,
                counters = counters.map { it.fresh() },
                refillCounterId = refillCounterId,
            )
            created = todo
            list + todo
        }
        return created
    }

    fun find(id: String): Todo? = _todos.value.firstOrNull { it.id == id }

    /** Changes a to-do's text. Blank text leaves it as it was. */
    fun rename(id: String, text: String) {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        if (clean.isNotEmpty()) edit(id) { it.copy(text = clean, updatedAt = System.currentTimeMillis()) }
    }

    /** Updates a to-do's title, optional checklist sub-steps, optional privacy spoiler flag, and linked counters. */
    fun updateContent(
        id: String,
        text: String,
        steps: String?,
        spoiler: Boolean? = null,
        counters: List<CounterLink>? = null,
    ) {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        val cleanSteps = Checklist.normalizeSteps(steps)
        edit(id) {
            it.copy(
                text = clean.ifEmpty { it.text },
                steps = cleanSteps,
                spoiler = spoiler ?: it.spoiler,
                counters = counters ?: it.counters,
            )
        }
    }

    /** Toggles per-occurrence skip for one linked counter on an active to-do ("not taking this pill today"). */
    fun toggleCounterSkip(todoId: String, counterId: String) = edit(todoId) { todo ->
        todo.copy(
            counters = todo.counters.map { link ->
                if (link.counterId == counterId) link.copy(skipped = !link.skipped) else link
            },
        )
    }

    /** Adjusts the per-occurrence delta for one linked counter on an active to-do (e.g. -1 -> -2). */
    fun setCounterDelta(todoId: String, counterId: String, delta: Int) {
        if (delta == 0) return
        edit(todoId) { todo ->
            todo.copy(
                counters = todo.counters.map { link ->
                    if (link.counterId == counterId) link.copy(delta = delta, skipped = false) else link
                },
            )
        }
    }

    /** Refunds one counter that was applied when [todoId] was completed, keeping the to-do Done. */
    fun refundDoneCounter(todoId: String, counterId: String): CounterChange? {
        val todo = find(todoId) ?: return null
        val link = todo.counters.firstOrNull { it.counterId == counterId && it.appliedDelta != 0 } ?: return null
        val change = CounterStore.revertSingleLink(link)
        edit(todoId) { cur ->
            cur.copy(
                counters = cur.counters.map { l ->
                    if (l.counterId == counterId) l.copy(appliedDelta = 0, skipped = true) else l
                },
            )
        }
        return change
    }

    /** Finds an existing open "Refill <counter>" to-do linked to [counterId]. */
    fun findOpenRefillTodo(counterId: String): Todo? =
        _todos.value.allOpen().firstOrNull { it.refillCounterId == counterId }

    /**
     * Ensures one open "Refill <name>" to-do sits at the top of Today for a low-stock [counter].
     * Returns `(todoId, createdNew)` so Undo can cleanly remove freshly auto-created ghosts.
     */
    fun ensureRefillTodo(counter: Counter): Pair<String?, Boolean> {
        val existing = findOpenRefillTodo(counter.id)
        if (existing != null) {
            putFirst(existing.id)
            return existing.id to false
        }
        val created = add(
            text = "Refill ${counter.name}",
            putFirst = true,
            later = false,
            spoiler = counter.spoiler,
            refillCounterId = counter.id,
        )
        return created?.id to (created != null)
    }

    /** Toggles whole-item privacy spoiler masking on [id]. */
    fun setSpoiler(id: String, spoiler: Boolean) = edit(id) { it.copy(spoiler = spoiler) }

    /** Moves a to-do between Today ([later] = false) and Whenever ([later] = true), keeping clean ordering. */
    fun setLater(id: String, later: Boolean, putFirst: Boolean = false) {
        val now = System.currentTimeMillis()
        update { list ->
            val atTop = later || putFirst || (::appContext.isInitialized && AppPrefs.newTodoAtTop(appContext))
            val order = if (atTop) topOrder(list, later) else bottomOrder(list, later)
            list.map {
                if (it.id == id) it.copy(later = later, order = order, pinnedAt = null, day = today(), updatedAt = now)
                else it
            }
        }
        if (later && ::appContext.isInitialized) Reminders.cancelNudgeForTodo(appContext, id)
    }

    /**
     * Toggles one checklist sub-step on [id], dropping ticked sub-steps to the bottom.
     * When the final sub-step is ticked off, completes the parent to-do automatically.
     */
    fun toggleStep(id: String, stepIndex: Int): StepToggleResult? {
        var result: StepToggleResult? = null
        var completedTodoLinks: List<CounterLink> = emptyList()
        var completedReminderId: String? = null
        val now = System.currentTimeMillis()
        update { list ->
            list.map { todo ->
                if (todo.id != id) return@map todo
                val raw = todo.steps ?: return@map todo
                val lines = Checklist.parse(raw)
                // Map the visible item index among NoteLine.Item entries to its position in lines.
                var seen = 0
                val lineIdx = lines.indexOfFirst { line ->
                    if (line is NoteLine.Item && line.text.isNotBlank()) {
                        val match = seen == stepIndex
                        seen++
                        match
                    } else false
                }
                if (lineIdx < 0) return@map todo
                val toggled = Checklist.toggle(lines, lineIdx)
                val formatted = Checklist.format(toggled).takeIf { it.isNotBlank() }
                val items = toggled.filterIsInstance<NoteLine.Item>().filter { it.text.isNotBlank() }
                val allDone = items.isNotEmpty() && items.all { it.checked }
                val becameDone = allDone && todo.doneAt == null
                if (becameDone) {
                    completedReminderId = todo.reminderId
                    if (todo.counters.isNotEmpty()) completedTodoLinks = todo.counters
                }
                result = StepToggleResult(previousSteps = todo.steps, completedParent = allDone)
                todo.copy(
                    steps = formatted,
                    doneAt = if (allDone) todo.doneAt ?: now else null,
                    updatedAt = now,
                )
            }
        }
        if (completedTodoLinks.isNotEmpty()) {
            val (updatedLinks, changes) = CounterStore.applyTodoLinks(completedTodoLinks)
            edit(id) { it.copy(counters = updatedLinks) }
            result = result?.copy(counterChanges = changes)
        }
        if (result?.completedParent == true && ::appContext.isInitialized) {
            Reminders.onTodoCompleted(appContext, id, completedReminderId)
        }
        return result
    }

    /** Restores a to-do's exact prior steps (and optionally re-opens it, refunding applied counters) for lossless Undo. */
    fun restoreSteps(id: String, steps: String?, markActive: Boolean = false) {
        val current = find(id)
        val revertedLinks = if (markActive && current != null && current.counters.any { it.appliedDelta != 0 }) {
            CounterStore.revertTodoLinks(current.counters).first
        } else null
        edit(id) {
            it.copy(
                steps = steps,
                doneAt = if (markActive) null else it.doneAt,
                counters = revertedLinks ?: it.counters,
            )
        }
    }

    fun setDone(id: String, done: Boolean): List<CounterChange> {
        val current = find(id) ?: return emptyList()
        if (done && current.doneAt != null) return emptyList()
        if (!done && current.doneAt == null) return emptyList()
        val (updatedLinks, changes) = when {
            done && current.counters.isNotEmpty() -> CounterStore.applyTodoLinks(current.counters)
            !done && current.counters.any { it.appliedDelta != 0 } -> CounterStore.revertTodoLinks(current.counters)
            else -> current.counters to emptyList()
        }
        edit(id) {
            it.copy(
                doneAt = if (done) it.doneAt ?: System.currentTimeMillis() else null,
                counters = updatedLinks,
            )
        }
        if (done && ::appContext.isInitialized) Reminders.onTodoCompleted(appContext, id, current.reminderId)
        return changes
    }

    fun toggle(id: String): List<CounterChange> {
        val current = find(id) ?: return emptyList()
        return setDone(id, current.doneAt == null)
    }

    fun delete(id: String) {
        val reminderId = find(id)?.reminderId
        edit(id) { it.copy(deleted = true) }
        if (::appContext.isInitialized) Reminders.onTodoCompleted(appContext, id, reminderId)
    }

    fun restore(id: String) = edit(id) { it.copy(deleted = false) }

    /** Adds a to-do created by a routine reminder, at the top with its occurrence metadata, fresh steps and linked counters. */
    fun addFromRoutine(
        text: String,
        reminderId: String,
        firedAt: Long,
        steps: String? = null,
        counters: List<CounterLink> = emptyList(),
    ): Todo? {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return null
        val freshSteps = Checklist.resetAll(steps)
        val now = System.currentTimeMillis()
        var created: Todo? = null
        update { list ->
            val todo = Todo(
                id = UUID.randomUUID().toString(),
                text = clean,
                day = today(),
                createdAt = now,
                updatedAt = now,
                reminderId = reminderId,
                firedAt = firedAt,
                order = topOrder(list),
                steps = freshSteps,
                counters = counters.map { it.fresh() },
            )
            created = todo
            list + todo
        }
        return created
    }

    /** Attaches routine metadata to a reused open to-do (keeping any older [firedAt]) and promotes it to Today #1. */
    fun attachRoutine(
        id: String,
        reminderId: String,
        firedAt: Long,
        steps: String? = null,
        counters: List<CounterLink> = emptyList(),
    ) {
        val freshSteps = Checklist.resetAll(steps)
        val freshCounters = counters.map { it.fresh() }
        val now = System.currentTimeMillis()
        update { list ->
            val top = topOrder(list, later = false)
            list.map {
                if (it.id == id) {
                    it.copy(
                        later = false,
                        order = top,
                        pinnedAt = null,
                        reminderId = it.reminderId ?: reminderId,
                        firedAt = it.firedAt ?: firedAt,
                        steps = it.steps ?: freshSteps,
                        counters = it.counters.ifEmpty { freshCounters },
                        updatedAt = now,
                    )
                } else it
            }
        }
    }

    /**
     * Reconciles a reused open routine to-do with the routine's current linked counters without
     * ever double-stacking deltas across missed days.
     */
    fun syncRoutineCounters(id: String, counters: List<CounterLink>) {
        if (counters.isEmpty()) return
        val fresh = counters.map { it.fresh() }
        edit(id) { it.copy(counters = fresh) }
    }

    /** Stamps a fresh unchecked copy of an on-demand or scheduled routine onto the top of Today. */
    fun startRoutine(reminder: Reminder): Todo? =
        add(
            reminder.text,
            putFirst = true,
            steps = Checklist.resetAll(reminder.steps),
            later = false,
            counters = reminder.counters.map { it.fresh() },
        )

    /** Resets the staleness timer on a to-do. */
    fun keep(id: String) = edit(id) { it.copy(day = today()) }

    /** Resets the staleness timer on every currently stale to-do. */
    fun keepAll(now: Long = System.currentTimeMillis()) {
        val day = today()
        val staleIds = _todos.value.stale(now).map { it.id }.toSet()
        if (staleIds.isEmpty()) return
        update { list -> list.map { if (it.id in staleIds) it.copy(day = day, updatedAt = now) else it } }
    }

    /** Moves a to-do to the top of Today (and onto the floating pill and notification). */
    fun putFirst(id: String) {
        val now = System.currentTimeMillis()
        update { list ->
            val top = topOrder(list, later = false)
            list.map { if (it.id == id) it.copy(later = false, order = top, pinnedAt = null, updatedAt = now) else it }
        }
    }

    /** Manually places [movedId] between [beforeId] and [afterId] without disturbing neighbors' staleness. */
    fun reorder(movedId: String, beforeId: String?, afterId: String?) {
        val now = System.currentTimeMillis()
        update { list -> reorderBetween(list, movedId, beforeId, afterId, now) }
    }

    /**
     * Atomically applies a full or partial top-K order from Sort mode. Untouched items keep their
     * existing relative order underneath and retain their 3-day staleness timestamps.
     */
    fun reorderAll(orderedIds: List<String>, touchedIds: Set<String> = emptySet()) {
        val now = System.currentTimeMillis()
        var changed = false
        synchronized(lock) {
            val before = _todos.value
            val next = reorderAll(before, orderedIds, touchedIds, now)
            if (next !== before) {
                changed = true
                _todos.value = next
                disk.execute { write(next) }
            }
        }
        if (changed) {
            GoalsNotification.update(appContext)
            Widgets.refresh(appContext)
        }
    }

    fun merge(incoming: List<Todo>) {
        if (incoming.isEmpty()) return
        update { prune(Backup.mergeById(it, incoming, Todo::id, Todo::updatedAt)) }
    }

    private fun edit(id: String, change: (Todo) -> Todo) {
        val now = System.currentTimeMillis()
        update { list -> list.map { if (it.id == id) change(it).copy(updatedAt = now) else it } }
    }

    private fun update(change: (List<Todo>) -> List<Todo>) {
        synchronized(lock) {
            val next = change(_todos.value)
            _todos.value = next
            // The screen gets the new list at once; the disk write (which waits for the storage
            // to confirm) happens off the main thread so ticking a to-do never drops a frame.
            // One thread, so saves reach the disk in the order they were made.
            disk.execute { write(next) }
        }
        GoalsNotification.update(appContext)
        Widgets.refresh(appContext)
    }

    private fun prune(todos: List<Todo>): List<Todo> {
        val cutoff = System.currentTimeMillis() - HISTORY_MS
        return todos.filter { it.isActive || it.updatedAt >= cutoff }
    }

    private fun read(): List<Todo> = try {
        val array = JSONArray(file.readFully().toString(Charsets.UTF_8))
        List(array.length()) { Todo.fromJson(array.getJSONObject(it)) }
    } catch (e: FileNotFoundException) {
        emptyList()
    } catch (e: Exception) {
        // Never silently lose to-dos: set the unreadable file aside before starting fresh.
        Log.e(TAG, "Could not read to-dos; keeping a copy and starting empty", e)
        runCatching {
            file.baseFile.copyTo(File(appContext.filesDir, "goals-unreadable-${System.currentTimeMillis()}.json"))
        }
        emptyList()
    }

    private fun write(todos: List<Todo>) {
        val array = JSONArray()
        todos.forEach { array.put(it.toJson()) }
        val out = try {
            file.startWrite()
        } catch (e: IOException) {
            Log.e(TAG, "Could not save to-dos", e)
            return
        }
        try {
            out.write(array.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            Log.e(TAG, "Could not save to-dos", e)
        }
    }
}

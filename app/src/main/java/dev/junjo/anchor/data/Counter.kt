package dev.junjo.anchor.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import android.util.Log
import androidx.core.app.NotificationCompat
import dev.junjo.anchor.R
import dev.junjo.anchor.notify.CounterActionReceiver
import dev.junjo.anchor.notify.Notifications
import dev.junjo.anchor.widget.Widgets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Link from a [Reminder] (reusable routine template) or [Todo] (single occurrence) to a [Counter].
 * On a [Reminder], [skipped] stays false and [appliedDelta] stays 0.
 * On a [Todo], [skipped] lets the user opt out of updating one specific counter today, and
 * [appliedDelta] records the exact change applied on completion so Undo or per-counter refund is lossless.
 */
data class CounterLink(
    val counterId: String,
    val delta: Int = -1,
    val skipped: Boolean = false,
    val appliedDelta: Int = 0,
) {
    fun fresh(): CounterLink = copy(skipped = false, appliedDelta = 0)

    fun toJson(): JSONObject = JSONObject().apply {
        put("counterId", counterId)
        if (delta != -1) put("delta", delta)
        if (skipped) put("skipped", true)
        if (appliedDelta != 0) put("appliedDelta", appliedDelta)
    }

    companion object {
        fun fromJson(o: JSONObject): CounterLink = CounterLink(
            counterId = o.getString("counterId"),
            delta = o.optInt("delta", -1).takeIf { it != 0 } ?: -1,
            skipped = o.optBoolean("skipped", false),
            appliedDelta = o.optInt("appliedDelta", 0),
        )

        fun listToJson(links: List<CounterLink>): JSONArray = JSONArray().apply {
            links.forEach { put(it.toJson()) }
        }

        fun listFromJson(arr: JSONArray?): List<CounterLink> {
            if (arr == null) return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    runCatching { fromJson(arr.getJSONObject(i)) }.getOrNull()?.let(::add)
                }
            }
        }
    }
}

/**
 * Standalone inventory or tally counter (e.g. medication pills left, lenses, doses, sessions),
 * persisted in `counters.json` with sync-ready id / updatedAt / soft-delete.
 */
data class Counter(
    val id: String,
    val name: String,
    val count: Int,
    val unit: String? = null,
    /** Default delta when linked to a task: negative (-1) for stock, positive (+1) for tally. */
    val defaultDelta: Int = -1,
    /** Optional 1-tap refill step (e.g. +30). Null hides the quick refill button. */
    val refillAmount: Int? = 30,
    /** Strictly-below alert threshold (`count < belowThreshold`, e.g. 10 alerts at 9 or fewer). */
    val belowThreshold: Int? = 10,
    /** When crossing below [belowThreshold], automatically add/reuse a "Refill <name>" to-do on Today. */
    val lowAddTodo: Boolean = true,
    /** When true, low-stock alert uses the alarm channel instead of a normal reminder notification. */
    val lowAlarm: Boolean = false,
    /** Hysteresis latch: stays true while below threshold so 9 -> 8 -> 7 doesn't re-spam; resets when >= threshold. */
    val lowAlerted: Boolean = false,
    /** Id of the currently tracked auto-created "Refill <name>" to-do, if any. */
    val lowTodoId: String? = null,
    /** Privacy spoiler: masks the counter name on public surfaces (Bubble, Widget, notifications) until peeked. */
    val spoiler: Boolean = false,
    val order: Double? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
) {
    val isActive: Boolean get() = !deleted
    val isLow: Boolean get() = isActive && belowThreshold != null && count < belowThreshold
    val isDepleted: Boolean get() = isActive && belowThreshold != null && count <= 0

    fun displayName(revealed: Boolean = false): String =
        if (spoiler && !revealed) Todo.MASKED_INLINE else name

    fun countLabel(): String = if (unit.isNullOrBlank()) "$count" else "$count $unit"

    fun deltaLabel(delta: Int = defaultDelta): String = if (delta > 0) "+$delta" else "$delta"

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("count", count)
        if (!unit.isNullOrBlank()) put("unit", unit)
        if (defaultDelta != -1) put("defaultDelta", defaultDelta)
        if (refillAmount != null) put("refillAmount", refillAmount)
        if (belowThreshold != null) put("belowThreshold", belowThreshold)
        if (!lowAddTodo) put("lowAddTodo", false)
        if (lowAlarm) put("lowAlarm", true)
        if (lowAlerted) put("lowAlerted", true)
        if (!lowTodoId.isNullOrBlank()) put("lowTodoId", lowTodoId)
        if (spoiler) put("spoiler", true)
        if (order != null) put("order", order)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        if (deleted) put("deleted", true)
    }

    companion object {
        fun new(
            name: String,
            count: Int,
            unit: String? = null,
            defaultDelta: Int = -1,
            refillAmount: Int? = if (defaultDelta < 0) 30 else null,
            belowThreshold: Int? = if (defaultDelta < 0) 10 else null,
            lowAddTodo: Boolean = true,
            lowAlarm: Boolean = false,
            spoiler: Boolean = false,
        ): Counter {
            val now = System.currentTimeMillis()
            val cleanCount = count.coerceAtLeast(0)
            val cleanThreshold = belowThreshold?.takeIf { it > 0 }
            return Counter(
                id = UUID.randomUUID().toString(),
                name = name.trim(),
                count = cleanCount,
                unit = unit?.trim()?.takeIf { it.isNotEmpty() },
                defaultDelta = defaultDelta.takeIf { it != 0 } ?: -1,
                refillAmount = refillAmount?.takeIf { it > 0 },
                belowThreshold = cleanThreshold,
                lowAddTodo = lowAddTodo,
                lowAlarm = lowAlarm,
                lowAlerted = cleanThreshold != null && cleanCount < cleanThreshold,
                spoiler = spoiler,
                createdAt = now,
                updatedAt = now,
            )
        }

        fun fromJson(o: JSONObject): Counter = Counter(
            id = o.getString("id"),
            name = o.getString("name"),
            count = o.getInt("count"),
            unit = if (o.has("unit") && !o.isNull("unit")) o.getString("unit").takeIf { it.isNotBlank() } else null,
            defaultDelta = o.optInt("defaultDelta", -1).takeIf { it != 0 } ?: -1,
            refillAmount = if (o.has("refillAmount") && !o.isNull("refillAmount")) o.getInt("refillAmount").takeIf { it > 0 } else null,
            belowThreshold = if (o.has("belowThreshold") && !o.isNull("belowThreshold")) o.getInt("belowThreshold").takeIf { it > 0 } else null,
            lowAddTodo = o.optBoolean("lowAddTodo", true),
            lowAlarm = o.optBoolean("lowAlarm", false),
            lowAlerted = o.optBoolean("lowAlerted", false),
            lowTodoId = if (o.has("lowTodoId") && !o.isNull("lowTodoId")) o.getString("lowTodoId").takeIf { it.isNotBlank() } else null,
            spoiler = o.optBoolean("spoiler", false),
            order = if (o.has("order") && !o.isNull("order")) o.getDouble("order") else null,
            createdAt = o.getLong("createdAt"),
            updatedAt = o.getLong("updatedAt"),
            deleted = o.optBoolean("deleted", false),
        )
    }
}

/** Pure, JVM-testable result of mutating a [Counter] by a signed delta. */
data class CounterChange(
    val before: Counter,
    val after: Counter,
    val actualDelta: Int,
    val shouldNotifyLow: Boolean,
    val shouldNotifyZero: Boolean,
    val shouldEnsureRefillTodo: Boolean,
    val shouldCancelNotification: Boolean,
    val clearedLow: Boolean,
)

/** Pure threshold & clamping engine shared by [CounterStore] and JVM unit tests. */
object CounterTransitions {
    fun applyDelta(
        counter: Counter,
        delta: Int,
        now: Long = System.currentTimeMillis(),
        isUndo: Boolean = false,
    ): CounterChange {
        val oldCount = counter.count
        val newCount = if (delta < 0) (oldCount + delta).coerceAtLeast(0) else (oldCount + delta).coerceAtLeast(0)
        val actual = newCount - oldCount
        val threshold = counter.belowThreshold

        if (threshold == null) {
            val next = counter.copy(count = newCount, lowAlerted = false, updatedAt = now)
            return CounterChange(
                before = counter,
                after = next,
                actualDelta = actual,
                shouldNotifyLow = false,
                shouldNotifyZero = false,
                shouldEnsureRefillTodo = false,
                shouldCancelNotification = counter.lowAlerted,
                clearedLow = counter.lowAlerted,
            )
        }

        return if (newCount < threshold) {
            val crossedLow = !counter.lowAlerted
            val hitZero = oldCount > 0 && newCount == 0 && counter.lowAlerted
            val next = counter.copy(count = newCount, lowAlerted = true, updatedAt = now)
            CounterChange(
                before = counter,
                after = next,
                actualDelta = actual,
                shouldNotifyLow = !isUndo && crossedLow,
                shouldNotifyZero = !isUndo && hitZero,
                shouldEnsureRefillTodo = !isUndo && counter.lowAddTodo && (crossedLow || hitZero),
                shouldCancelNotification = false,
                clearedLow = false,
            )
        } else {
            val cleared = counter.lowAlerted || oldCount < threshold
            val next = counter.copy(
                count = newCount,
                lowAlerted = false,
                lowTodoId = if (cleared) null else counter.lowTodoId,
                updatedAt = now,
            )
            CounterChange(
                before = counter,
                after = next,
                actualDelta = actual,
                shouldNotifyLow = false,
                shouldNotifyZero = false,
                shouldEnsureRefillTodo = false,
                shouldCancelNotification = cleared,
                clearedLow = cleared,
            )
        }
    }

    /** Formats a compact summary of applied counter updates for Undo snackbars / toasts. */
    fun formatSummary(changes: List<CounterChange>, revealed: Boolean = true): String? {
        val applied = changes.filter { it.actualDelta != 0 }
        if (applied.isEmpty()) return null
        return applied.joinToString(", ") { c -> "${c.after.displayName(revealed)} → ${c.after.count}" }
    }
}

/** Active counters in stable display order (low-stock first is handled by callers where appropriate). */
fun List<Counter>.activeCounters(): List<Counter> =
    filter { it.isActive }.sortedWith(compareBy<Counter> { it.order ?: it.createdAt.toDouble() }.thenBy { it.createdAt }.thenBy { it.id })

fun List<Counter>.lowStockCounters(): List<Counter> = activeCounters().filter { it.isLow }

/**
 * Local JSON persistence for standalone [Counter]s (`counters.json`).
 * Strictly lock-isolated from [TodoStore]: never acquires [TodoStore]'s lock inside [CounterStore]'s lock.
 */
object CounterStore {
    private const val TAG = "CounterStore"
    private const val FILE_NAME = "counters.json"
    internal const val HISTORY_MS = 90L * 24 * 60 * 60 * 1000

    const val ACTION_REFILL = "dev.junjo.anchor.counter.REFILL"
    const val ACTION_DISMISS = "dev.junjo.anchor.counter.DISMISS"
    const val EXTRA_COUNTER_ID = "counter_id"

    private lateinit var appContext: Context
    private lateinit var file: AtomicFile
    private val lock = Any()
    private val disk = Executors.newSingleThreadExecutor { Thread(it, "counter-store") }

    /** Tracks freshly auto-created refill to-dos (counterId -> todoId) so immediate Undo leaves zero ghosts. */
    private val recentAutoRefills = mutableMapOf<String, String>()

    private val _counters = MutableStateFlow<List<Counter>>(emptyList())
    val counters: StateFlow<List<Counter>> = _counters.asStateFlow()

    fun init(context: Context) = synchronized(lock) {
        if (::file.isInitialized) return
        appContext = context.applicationContext
        file = AtomicFile(File(appContext.filesDir, FILE_NAME))
        _counters.value = prune(read())
    }

    internal fun prune(list: List<Counter>, now: Long = System.currentTimeMillis()): List<Counter> {
        val cutoff = now - HISTORY_MS
        return list.filter { !it.deleted || it.updatedAt >= cutoff }
    }

    fun find(id: String): Counter? = _counters.value.firstOrNull { it.id == id }
    fun findActive(id: String): Counter? = _counters.value.firstOrNull { it.id == id && it.isActive }
    fun active(): List<Counter> = _counters.value.activeCounters()
    fun lowStock(): List<Counter> = _counters.value.lowStockCounters()

    fun save(counter: Counter) {
        val now = System.currentTimeMillis()
        val threshold = counter.belowThreshold?.takeIf { it > 0 }
        val cleanCount = counter.count.coerceAtLeast(0)
        val existing = find(counter.id)
        val shouldResetAlerted = threshold == null || cleanCount >= threshold
        val crossedLowOnEdit = existing != null &&
            threshold != null &&
            cleanCount < threshold &&
            !existing.lowAlerted
        val clean = counter.copy(
            name = counter.name.trim(),
            count = cleanCount,
            unit = counter.unit?.trim()?.takeIf { it.isNotEmpty() },
            defaultDelta = counter.defaultDelta.takeIf { it != 0 } ?: -1,
            refillAmount = counter.refillAmount?.takeIf { it > 0 },
            belowThreshold = threshold,
            lowAlerted = when {
                shouldResetAlerted -> false
                crossedLowOnEdit -> true
                else -> counter.lowAlerted
            },
            lowTodoId = if (shouldResetAlerted) null else counter.lowTodoId,
            updatedAt = now,
        )
        if (clean.name.isEmpty() && !clean.deleted) return
        synchronized(lock) {
            val list = _counters.value
            val next = if (list.any { it.id == clean.id }) list.map { if (it.id == clean.id) clean else it } else list + clean
            _counters.value = next
            disk.execute { write(next) }
        }
        if (::appContext.isInitialized) {
            if (clean.deleted || shouldResetAlerted) {
                cancelNotification(appContext, clean.id)
                if (!clean.deleted && shouldResetAlerted) {
                    existing?.lowTodoId?.let { oldTodoId ->
                        val todo = TodoStore.find(oldTodoId)
                        if (todo != null && todo.isActive) TodoStore.setDone(oldTodoId, true)
                    }
                }
            } else if (crossedLowOnEdit) {
                val change = CounterChange(
                    before = existing,
                    after = clean,
                    actualDelta = clean.count - existing.count,
                    shouldNotifyLow = true,
                    shouldNotifyZero = false,
                    shouldEnsureRefillTodo = clean.lowAddTodo,
                    shouldCancelNotification = false,
                    clearedLow = false,
                )
                dispatchSideEffects(listOf(change), isUndo = false)
            }
            Widgets.refresh(appContext)
        }
    }

    fun delete(id: String) {
        find(id)?.let { save(it.copy(deleted = true)) }
    }

    fun restore(id: String) {
        find(id)?.let { save(it.copy(deleted = false)) }
    }

    /**
     * Adjusts one counter by [delta] (manual +/-, Undo, or quick adjustment).
     * Returns the [CounterChange] so callers can display accurate feedback and lossless Undo.
     */
    fun adjust(id: String, delta: Int, isUndo: Boolean = false): CounterChange? {
        if (delta == 0) return null
        val now = System.currentTimeMillis()
        var change: CounterChange? = null
        synchronized(lock) {
            val list = _counters.value
            val current = list.firstOrNull { it.id == id && it.isActive } ?: return null
            val res = CounterTransitions.applyDelta(current, delta, now = now, isUndo = isUndo)
            change = res
            val next = list.map { if (it.id == id) res.after else it }
            _counters.value = next
            disk.execute { write(next) }
        }
        val applied = change ?: return null
        dispatchSideEffects(listOf(applied), isUndo = isUndo)
        if (::appContext.isInitialized) Widgets.refresh(appContext)
        return applied
    }

    /**
     * 1-tap refill by [amount] (defaulting to [Counter.refillAmount]).
     * Cancels any low-stock alert and completes the linked open "Refill <name>" to-do if present.
     */
    fun refill(id: String, amount: Int? = null): CounterChange? {
        val current = findActive(id) ?: return null
        val add = (amount ?: current.refillAmount)?.takeIf { it > 0 } ?: return null
        val oldLowTodoId = current.lowTodoId
        val change = adjust(id, add, isUndo = false) ?: return null
        if (change.clearedLow) {
            val todoId = oldLowTodoId ?: TodoStore.findOpenRefillTodo(id)?.id
            if (todoId != null) {
                val todo = TodoStore.find(todoId)
                if (todo != null && todo.isActive) TodoStore.setDone(todoId, true)
            }
        }
        return change
    }

    /**
     * Applies all non-skipped, not-yet-applied [CounterLink]s for a completing [Todo].
     * Returns the updated link list (recording exact [CounterLink.appliedDelta]) and the changes applied.
     */
    fun applyTodoLinks(links: List<CounterLink>): Pair<List<CounterLink>, List<CounterChange>> {
        if (links.isEmpty()) return links to emptyList()
        val now = System.currentTimeMillis()
        val changes = mutableListOf<CounterChange>()
        val updatedLinks = mutableListOf<CounterLink>()
        synchronized(lock) {
            val map = _counters.value.associateBy { it.id }.toMutableMap()
            var mutated = false
            for (link in links) {
                if (link.skipped || link.appliedDelta != 0) {
                    updatedLinks += link
                    continue
                }
                val counter = map[link.counterId]?.takeIf { it.isActive }
                if (counter == null) {
                    updatedLinks += link
                    continue
                }
                val change = CounterTransitions.applyDelta(counter, link.delta, now = now, isUndo = false)
                map[counter.id] = change.after
                changes += change
                updatedLinks += link.copy(appliedDelta = change.actualDelta)
                mutated = true
            }
            if (mutated) {
                val next = _counters.value.map { map[it.id] ?: it }
                _counters.value = next
                disk.execute { write(next) }
            }
        }
        if (changes.isNotEmpty()) {
            dispatchSideEffects(changes, isUndo = false)
            if (::appContext.isInitialized) Widgets.refresh(appContext)
        }
        return updatedLinks to changes
    }

    /**
     * Reverts every link with a non-zero [CounterLink.appliedDelta] (on Undo or un-checking Done).
     */
    fun revertTodoLinks(links: List<CounterLink>): Pair<List<CounterLink>, List<CounterChange>> {
        if (links.none { it.appliedDelta != 0 }) return links to emptyList()
        val now = System.currentTimeMillis()
        val changes = mutableListOf<CounterChange>()
        val updatedLinks = mutableListOf<CounterLink>()
        synchronized(lock) {
            val map = _counters.value.associateBy { it.id }.toMutableMap()
            var mutated = false
            for (link in links) {
                if (link.appliedDelta == 0) {
                    updatedLinks += link
                    continue
                }
                val counter = map[link.counterId]?.takeIf { it.isActive }
                if (counter != null) {
                    val change = CounterTransitions.applyDelta(counter, -link.appliedDelta, now = now, isUndo = true)
                    map[counter.id] = change.after
                    changes += change
                    mutated = true
                }
                updatedLinks += link.copy(appliedDelta = 0)
            }
            if (mutated) {
                val next = _counters.value.map { map[it.id] ?: it }
                _counters.value = next
                disk.execute { write(next) }
            }
        }
        if (changes.isNotEmpty()) {
            dispatchSideEffects(changes, isUndo = true)
            if (::appContext.isInitialized) Widgets.refresh(appContext)
        }
        return updatedLinks to changes
    }

    /** Refunds a single applied link (e.g. tapping a pill chip on Done today while keeping the task Done). */
    fun revertSingleLink(link: CounterLink): CounterChange? {
        if (link.appliedDelta == 0) return null
        return adjust(link.counterId, -link.appliedDelta, isUndo = true)
    }

    private fun dispatchSideEffects(changes: List<CounterChange>, isUndo: Boolean) {
        if (!::appContext.isInitialized) return
        val ctx = appContext
        for (change in changes) {
            val c = change.after
            if (change.shouldCancelNotification) {
                cancelNotification(ctx, c.id)
                if (isUndo && change.clearedLow) {
                    val ghostId = synchronized(lock) { recentAutoRefills.remove(c.id) } ?: change.before.lowTodoId
                    if (ghostId != null) {
                        val ghost = TodoStore.find(ghostId)
                        if (ghost != null && ghost.isActive && ghost.updatedAt == ghost.createdAt) {
                            TodoStore.delete(ghostId)
                        }
                    }
                } else if (change.clearedLow) {
                    synchronized(lock) { recentAutoRefills.remove(c.id) }
                }
            }
            if (change.shouldEnsureRefillTodo) {
                val (todoId, createdNew) = TodoStore.ensureRefillTodo(c)
                if (todoId != null) {
                    setLowTodoId(c.id, todoId)
                    if (createdNew) {
                        synchronized(lock) { recentAutoRefills[c.id] = todoId }
                    }
                }
            }
            if (change.shouldNotifyLow || change.shouldNotifyZero) {
                postLowNotification(ctx, c, depleted = change.shouldNotifyZero || c.count <= 0)
            }
        }
    }

    private fun setLowTodoId(counterId: String, todoId: String) {
        synchronized(lock) {
            val list = _counters.value
            val cur = list.firstOrNull { it.id == counterId } ?: return
            if (cur.lowTodoId == todoId) return
            val next = list.map { if (it.id == counterId) it.copy(lowTodoId = todoId) else it }
            _counters.value = next
            disk.execute { write(next) }
        }
    }

    fun postLowNotification(ctx: Context, counter: Counter, depleted: Boolean) {
        val safeName = counter.displayName(revealed = false)
        val title = if (depleted) "$safeName is out" else "$safeName running low"
        val body = buildString {
            append("${counter.countLabel()} left")
            if (counter.lowAddTodo) append(" · refill added to your list")
        }
        val channel = if (counter.lowAlarm) Notifications.CH_REMINDER_ALARM else Notifications.CH_REMINDER
        val builder = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_bell_ring)
            .setContentTitle(title)
            .setContentText(body)
            .setCategory(if (counter.lowAlarm) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(Notifications.openApp(ctx))
            .addAction(R.drawable.ic_check, "Got it", broadcast(ctx, ACTION_DISMISS, counter.id))

        counter.refillAmount?.let { amt ->
            builder.addAction(R.drawable.ic_add, "+$amt Refilled", broadcast(ctx, ACTION_REFILL, counter.id))
        }
        Notifications.post(ctx, notificationId(counter.id), builder.build())
    }

    fun cancelNotification(ctx: Context, counterId: String) {
        Notifications.cancel(ctx, notificationId(counterId))
    }

    private fun broadcast(ctx: Context, action: String, counterId: String): PendingIntent =
        PendingIntent.getBroadcast(
            ctx,
            0,
            Intent(ctx, CounterActionReceiver::class.java)
                .setAction(action)
                .setData(Uri.parse("anchor://counter/$counterId/${action.substringAfterLast('.')}"))
                .putExtra(EXTRA_COUNTER_ID, counterId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun notificationId(counterId: String): Int = 30_000 + (counterId.hashCode() and 0xFFFF)

    fun merge(incoming: List<Counter>) {
        if (incoming.isEmpty()) return
        synchronized(lock) {
            val next = prune(Backup.mergeById(_counters.value, incoming, Counter::id, Counter::updatedAt))
            _counters.value = next
            disk.execute { write(next) }
        }
        if (::appContext.isInitialized) Widgets.refresh(appContext)
    }

    private fun read(): List<Counter> = try {
        val array = JSONArray(file.readFully().toString(Charsets.UTF_8))
        List(array.length()) { Counter.fromJson(array.getJSONObject(it)) }
    } catch (_: FileNotFoundException) {
        emptyList()
    } catch (e: Exception) {
        Log.e(TAG, "Could not read counters; keeping a copy and starting empty", e)
        runCatching {
            file.baseFile.copyTo(File(appContext.filesDir, "counters-unreadable-${System.currentTimeMillis()}.json"))
        }
        emptyList()
    }

    private fun write(list: List<Counter>) {
        val array = JSONArray()
        list.forEach { array.put(it.toJson()) }
        val out = try {
            file.startWrite()
        } catch (e: IOException) {
            Log.e(TAG, "Could not save counters", e)
            return
        }
        try {
            out.write(array.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            Log.e(TAG, "Could not save counters", e)
        }
    }
}

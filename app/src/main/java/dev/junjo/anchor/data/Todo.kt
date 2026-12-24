package dev.junjo.anchor.data

import dev.junjo.anchor.CLOCK_24H
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * One to-do item.
 *
 * The random id, updatedAt and soft delete are there so a later version can sync between phones
 * by merging on id and keeping the newest change, without changing how items are stored.
 */
data class Todo(
    val id: String,
    val text: String,
    /** Kept for compatibility with older versions; staleness now uses [updatedAt]. */
    val day: String,
    val createdAt: Long,
    val updatedAt: Long,
    val doneAt: Long? = null,
    val deleted: Boolean = false,
    /** Legacy pin timestamp kept for compatibility with older backups; new ordering uses [order]. */
    val pinnedAt: Long? = null,
    /** The routine reminder that created (or matched) this to-do, if any. */
    val reminderId: String? = null,
    /** When the oldest still-open occurrence of [reminderId] went off. */
    val firedAt: Long? = null,
    /** Explicit manual sort position (smaller comes first). Null on legacy items falls back to pinnedAt/createdAt. */
    val order: Double? = null,
    /** Optional inline checklist sub-steps stored in [Checklist] format (`☐ ` / `☑ ` lines). */
    val steps: String? = null,
    /** False = Today (shown in Bubble, Widget, Lock screen). True = Whenever (quiet Home section only). */
    val later: Boolean = false,
    /** Whole-item privacy spoiler: masked as •••••• on public surfaces until ephemerally peeked. */
    val spoiler: Boolean = false,
    /** Linked counters adjusted when this to-do is ticked done (reverted on undo / un-done). */
    val counters: List<CounterLink> = emptyList(),
    /** Set when this to-do was auto-created (or linked) to refill a low-stock [Counter]. */
    val refillCounterId: String? = null,
) {
    val isActive: Boolean get() = !deleted && doneAt == null

    /** True when the title embeds Discord-style inline `||secret||` segments. */
    val hasInlineSpoiler: Boolean get() = SPOILER_REGEX.containsMatchIn(text)

    /** True when this to-do should render masked on public surfaces (Bubble pill, Widget, Lock screen, unpeeked rows). */
    val isMaskedByDefault: Boolean get() = spoiler || hasInlineSpoiler

    /**
     * Privacy-safe display title:
     * - [revealed] == true: shows full text with any `||` delimiters stripped cleanly.
     * - [revealed] == false && [spoiler]: masks the entire title as `••••••`.
     * - [revealed] == false && inline `||secret||`: keeps the visible cue and masks only the secret (`••••`).
     */
    fun displayText(revealed: Boolean = false): String = when {
        revealed -> text.replace(SPOILER_REGEX, "$1").replace(Regex("\\s{2,}"), " ").trim()
        spoiler -> MASKED_FULL
        hasInlineSpoiler -> text.replace(SPOILER_REGEX, MASKED_INLINE).replace(Regex("\\s{2,}"), " ").trim()
        else -> text
    }

    /** Parsed non-blank checklist sub-steps attached to this to-do. */
    val checklistItems: List<NoteLine.Item>
        get() = steps?.let {
            Checklist.parse(it).filterIsInstance<NoteLine.Item>().filter { item -> item.text.isNotBlank() }
        }.orEmpty()

    val hasSteps: Boolean get() = checklistItems.isNotEmpty()

    /** Compact progress like "2/5" (done/total), or null when there are no sub-steps. */
    val stepsProgress: String?
        get() {
            val items = checklistItems
            if (items.isEmpty()) return null
            return "${items.count { it.checked }}/${items.size}"
        }

    /** Deterministic sort key unifying explicit [order] with pre-Wave-1 [pinnedAt]/[createdAt]. */
    internal fun effectiveOrder(): Double = when {
        order != null -> order
        pinnedAt != null -> -pinnedAt.toDouble()
        else -> createdAt.toDouble()
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("text", text)
        put("day", day)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        if (doneAt != null) put("doneAt", doneAt)
        put("deleted", deleted)
        if (pinnedAt != null) put("pinnedAt", pinnedAt)
        if (reminderId != null) put("reminderId", reminderId)
        if (firedAt != null) put("firedAt", firedAt)
        if (order != null) put("order", order)
        if (!steps.isNullOrBlank()) put("steps", steps)
        if (later) put("later", true)
        if (spoiler) put("spoiler", true)
        if (counters.isNotEmpty()) put("counters", CounterLink.listToJson(counters))
        if (!refillCounterId.isNullOrBlank()) put("refillCounterId", refillCounterId)
    }

    companion object {
        internal val SPOILER_REGEX = Regex("\\|\\|(.+?)\\|\\|")
        const val MASKED_FULL = "••••••"
        const val MASKED_INLINE = "••••"

        fun fromJson(o: JSONObject) = Todo(
            id = o.getString("id"),
            text = o.getString("text"),
            day = o.getString("day"),
            createdAt = o.getLong("createdAt"),
            updatedAt = o.getLong("updatedAt"),
            doneAt = if (o.has("doneAt") && !o.isNull("doneAt")) o.getLong("doneAt") else null,
            deleted = o.optBoolean("deleted", false),
            pinnedAt = if (o.has("pinnedAt") && !o.isNull("pinnedAt")) o.getLong("pinnedAt") else null,
            reminderId = if (o.has("reminderId") && !o.isNull("reminderId")) o.getString("reminderId") else null,
            firedAt = if (o.has("firedAt") && !o.isNull("firedAt")) o.getLong("firedAt") else null,
            order = if (o.has("order") && !o.isNull("order")) o.getDouble("order") else null,
            steps = if (o.has("steps") && !o.isNull("steps")) o.getString("steps").takeIf { it.isNotBlank() } else null,
            later = o.optBoolean("later", false),
            spoiler = o.optBoolean("spoiler", false),
            counters = CounterLink.listFromJson(o.optJSONArray("counters")),
            refillCounterId = if (o.has("refillCounterId") && !o.isNull("refillCounterId")) {
                o.getString("refillCounterId").takeIf { it.isNotBlank() }
            } else null,
        )
    }
}

/** Untouched Today to-dos ask "Still on?" after three days. */
const val STALE_MS = 3L * 24 * 60 * 60 * 1000

/** Untouched Whenever to-dos get a relaxed 14-day window before asking "Still on?". */
const val WHENEVER_STALE_MS = 14L * 24 * 60 * 60 * 1000

/** Spacing between fractional sort positions; wide enough to allow dozens of bisections without rebalancing. */
const val ORDER_STEP = 1000.0
internal const val ORDER_MIN_GAP = 1e-6

fun today(): String = LocalDate.now().toString()

fun startOfToday(): Long =
    LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

// The views of the list that the screen, widget and notification all share.

/** Every open to-do (both Today and Whenever), in manual sort order. */
fun List<Todo>.allOpen(): List<Todo> =
    filter { it.isActive }.sortedWith(compareBy<Todo> { it.effectiveOrder() }.thenBy { it.createdAt }.thenBy { it.id })

/** Open Today to-dos (the focused set shown in Bubble, Widget, Lock screen, and Sort mode). */
fun List<Todo>.active(): List<Todo> =
    filter { it.isActive && !it.later }.sortedWith(compareBy<Todo> { it.effectiveOrder() }.thenBy { it.createdAt }.thenBy { it.id })

/** Open Whenever ("appena hai tempo e modo") to-dos shown quietly below Today on Home. */
fun List<Todo>.whenever(): List<Todo> =
    filter { it.isActive && it.later }.sortedWith(compareBy<Todo> { it.effectiveOrder() }.thenBy { it.createdAt }.thenBy { it.id })

/** To-dos untouched past their tier window (3d for Today, 14d for Whenever). Never routine to-dos. */
fun List<Todo>.stale(now: Long = System.currentTimeMillis()): List<Todo> =
    allOpen().filter {
        it.reminderId == null && now - it.updatedAt >= if (it.later) WHENEVER_STALE_MS else STALE_MS
    }

/**
 * Pure fractional-index reorder: moves [movedId] between [beforeId] and [afterId].
 * Only [movedId]'s [Todo.updatedAt] is updated; if a gap shrinks below [ORDER_MIN_GAP] (or IEEE-754
 * precision collapses), active items are rebalanced to multiples of [ORDER_STEP] without touching
 * neighbors' [Todo.updatedAt] so their 3-day staleness timers stay intact.
 */
internal fun reorderBetween(
    all: List<Todo>,
    movedId: String,
    beforeId: String?,
    afterId: String?,
    now: Long = System.currentTimeMillis(),
): List<Todo> {
    val moved = all.firstOrNull { it.id == movedId && it.isActive } ?: return all
    if (beforeId == movedId || afterId == movedId) return all
    val before = beforeId?.let { id -> all.firstOrNull { it.id == id && it.isActive } }
    val after = afterId?.let { id -> all.firstOrNull { it.id == id && it.isActive } }
    if (before == null && after == null) return all

    val candidate: Double? = when {
        before == null && after != null -> after.effectiveOrder() - ORDER_STEP
        before != null && after == null -> before.effectiveOrder() + ORDER_STEP
        before != null && after != null -> {
            val b = before.effectiveOrder()
            val a = after.effectiveOrder()
            val gap = a - b
            val mid = b + gap / 2.0
            if (gap >= ORDER_MIN_GAP && mid > b && mid < a) mid else null
        }
        else -> null
    }

    if (candidate != null) {
        return all.map { t ->
            if (t.id == moved.id) t.copy(order = candidate, pinnedAt = null, updatedAt = now) else t
        }
    }

    // Precision gap collapsed or equal keys: place moved in the desired active slot and re-space cleanly.
    val others = all.active().filterNot { it.id == moved.id }.toMutableList()
    val insertAt = when {
        before != null -> (others.indexOfFirst { it.id == before.id } + 1).coerceIn(0, others.size)
        after != null -> others.indexOfFirst { it.id == after.id }.coerceAtLeast(0)
        else -> others.size
    }
    others.add(insertAt, moved)
    val newOrders = others.mapIndexed { idx, t -> t.id to (idx + 1) * ORDER_STEP }.toMap()
    return all.map { t ->
        val assigned = newOrders[t.id]
        when {
            assigned == null -> t
            t.id == moved.id -> t.copy(order = assigned, pinnedAt = null, updatedAt = now)
            else -> t.copy(order = assigned, pinnedAt = null)
        }
    }
}

/**
 * Pure batch reorder: places active to-dos in [orderedIds] first (in that exact order), keeping any
 * remaining active to-dos (such as stale items or unpicked items) in their existing relative order
 * right underneath. Only items in [touchedIds] have their [Todo.updatedAt] refreshed so untouched
 * items preserve their 3-day staleness timers. Returns [all] unchanged if the active order is identical.
 */
internal fun reorderAll(
    all: List<Todo>,
    orderedIds: List<String>,
    touchedIds: Set<String> = emptySet(),
    now: Long = System.currentTimeMillis(),
): List<Todo> {
    val activeBefore = all.active()
    if (activeBefore.size <= 1) return all
    val activeIds = activeBefore.map { it.id }.toSet()
    val validOrdered = orderedIds.distinct().filter { it in activeIds }
    if (validOrdered.isEmpty()) return all
    val orderedSet = validOrdered.toSet()
    val finalIds = validOrdered + activeBefore.map { it.id }.filterNot { it in orderedSet }
    if (finalIds == activeBefore.map { it.id }) return all

    val newOrders = finalIds.mapIndexed { idx, id -> id to (idx + 1) * ORDER_STEP }.toMap()
    return all.map { t ->
        val assigned = newOrders[t.id]
        when {
            assigned == null -> t
            t.id in touchedIds -> t.copy(order = assigned, pinnedAt = null, updatedAt = now)
            else -> t.copy(order = assigned, pinnedAt = null)
        }
    }
}

/** Older day-based helper retained for unit tests and compatibility. */
fun List<Todo>.carriedOver(today: String = today()): List<Todo> = active().filter { it.day < today }

/** To-dos ticked off since midnight, newest first. */
fun List<Todo>.doneToday(startOfDay: Long = startOfToday()): List<Todo> =
    filter { !it.deleted && (it.doneAt ?: 0L) >= startOfDay }.sortedByDescending { it.doneAt }

/**
 * Label for a routine to-do's oldest still-open occurrence:
 * today → "8:00", yesterday → "since yesterday 8:00", 2–6 days ago → "since Mon 8:00",
 * older → "since 17 Nov".
 */
fun sinceLabel(
    firedAt: Long,
    now: ZonedDateTime = ZonedDateTime.now(),
    timeFormat: DateTimeFormatter = CLOCK_24H,
): String {
    val fired = Instant.ofEpochMilli(firedAt).atZone(now.zone)
    val days = ChronoUnit.DAYS.between(fired.toLocalDate(), now.toLocalDate())
    val time = fired.toLocalTime().format(timeFormat)
    return when {
        days <= 0L -> time
        days == 1L -> "since yesterday $time"
        days in 2L..6L -> "since ${fired.toLocalDate().format(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH))} $time"
        else -> "since ${fired.toLocalDate().format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))}"
    }
}

package dev.junjo.anchor.anchor

import org.json.JSONArray
import org.json.JSONObject

/** Lifecycle of the active top anchor. */
enum class AnchorPhase {
    /** User is currently inside the anchored app (quiet badge, sparse polling). */
    ON_APP,
    /** User left the anchored app for a detour (warm breadcrumb pill counting up whole minutes). */
    AWAY,
    /** Chain-hop detected (App A → App B → App C) or fallback timeout: show STOP wall. */
    DRIFT_STOP,
}

/** One foreground app resume event from UsageStatsManager. */
data class AppEvent(val packageName: String, val timestampMs: Long)

/** Recent external apps resolved for 1-tap and "5-seconds-too-late" capture. */
data class RecentApps(
    val current: AppEvent?,
    val previous: AppEvent?,
    val switchedAgoMs: Long,
) {
    /** True when the user just jumped into [current] recently enough that [previous] is likely what they meant to save. */
    val suggestPrevious: Boolean
        get() = previous != null && current != null && switchedAgoMs in 0L..AnchorPolicy.RECENT_SWITCH_WINDOW_MS
}

/**
 * One saved place-holder / context checkpoint ("reading in Kindle", shared article URL, or screenshot).
 * Kept completely free of Android so all state, stack, and chain-hop rules are plain JVM unit tested.
 */
data class AnchorItem(
    val id: String,
    val label: String,
    val packageName: String? = null,
    val note: String? = null,
    val uri: String? = null,
    val isImageUri: Boolean = false,
    val createdAt: Long,
    val leftAt: Long? = null,
    val detourPackage: String? = null,
    val detourLabel: String? = null,
    val lastDriftPackage: String? = null,
    val lastDriftLabel: String? = null,
    val driftCount: Int = 0,
) {
    /** Compact display label combining app/title with any short user note. */
    val displayTitle: String
        get() = if (note.isNullOrBlank()) label else "$label · $note"

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("label", label)
        if (packageName != null) put("packageName", packageName)
        if (!note.isNullOrBlank()) put("note", note)
        if (!uri.isNullOrBlank()) put("uri", uri)
        if (isImageUri) put("isImageUri", true)
        put("createdAt", createdAt)
        if (leftAt != null) put("leftAt", leftAt)
        if (detourPackage != null) put("detourPackage", detourPackage)
        if (detourLabel != null) put("detourLabel", detourLabel)
        if (lastDriftPackage != null) put("lastDriftPackage", lastDriftPackage)
        if (lastDriftLabel != null) put("lastDriftLabel", lastDriftLabel)
        if (driftCount > 0) put("driftCount", driftCount)
    }

    companion object {
        fun fromJson(o: JSONObject) = AnchorItem(
            id = o.getString("id"),
            label = o.getString("label"),
            packageName = if (o.has("packageName") && !o.isNull("packageName")) o.getString("packageName") else null,
            note = if (o.has("note") && !o.isNull("note")) o.getString("note").takeIf { it.isNotBlank() } else null,
            uri = if (o.has("uri") && !o.isNull("uri")) o.getString("uri").takeIf { it.isNotBlank() } else null,
            isImageUri = o.optBoolean("isImageUri", false),
            createdAt = o.getLong("createdAt"),
            leftAt = if (o.has("leftAt") && !o.isNull("leftAt")) o.getLong("leftAt") else null,
            detourPackage = if (o.has("detourPackage") && !o.isNull("detourPackage")) o.getString("detourPackage") else null,
            detourLabel = if (o.has("detourLabel") && !o.isNull("detourLabel")) o.getString("detourLabel") else null,
            lastDriftPackage = if (o.has("lastDriftPackage") && !o.isNull("lastDriftPackage")) o.getString("lastDriftPackage") else null,
            lastDriftLabel = if (o.has("lastDriftLabel") && !o.isNull("lastDriftLabel")) o.getString("lastDriftLabel") else null,
            driftCount = o.optInt("driftCount", 0),
        )
    }
}

/**
 * Unified Anchor / Checkpoint stack state (LIFO: [stack].last() is the active anchor).
 * Capped at [AnchorPolicy.MAX_STACK] (3) with a depth-3 circuit-breaker alert and non-wakeup long-away prompt.
 */
data class AnchorState(
    val stack: List<AnchorItem> = emptyList(),
    val phase: AnchorPhase = AnchorPhase.ON_APP,
    val depthWarning: Boolean = false,
    val longAwayPrompt: Boolean = false,
    val driftAt: Long = 0L,
    /** Earliest epoch ms when the next long-away RTC nudge may fire (pushed out on snooze). */
    val nextNudgeAt: Long = 0L,
) {
    val isActive: Boolean get() = stack.isNotEmpty()
    val top: AnchorItem? get() = stack.lastOrNull()
    val depth: Int get() = stack.size
    val needsStopWall: Boolean get() = isActive && (phase == AnchorPhase.DRIFT_STOP || depthWarning || longAwayPrompt)
}

/** Pure transition, cadence, stack, and anti-chain-hop rules for Unified Anchor. */
object AnchorPolicy {
    const val MINUTE = 60_000L
    const val MAX_STACK = 3

    /** If you switched apps within this window before tapping Anchor, suggest anchoring the app you just left. */
    const val RECENT_SWITCH_WINDOW_MS = 25_000L

    /** Sparse battery-friendly polling cadences (active screen-on ONLY; 0 when idle or screen off). */
    const val POLL_ON_APP_MS = 10_000L
    const val POLL_AWAY_FAST_MS = 5_000L
    const val POLL_AWAY_SLOW_MS = 30_000L
    const val AWAY_BACKOFF_AFTER_MS = 10 * MINUTE

    /** Non-wakeup RTC nudge thresholds so stale or forgotten anchors resurface without waking Doze. */
    const val LONG_AWAY_MS = 20 * MINUTE
    const val STALE_ANCHOR_MS = 2 * 60 * MINUTE
    const val NO_USAGE_STOP_MS = 5 * MINUTE

    data class TransitionResult(val state: AnchorState, val driftTriggered: Boolean)
    data class PushResult(val state: AnchorState, val evictedOldest: AnchorItem?)
    data class PopResult(val state: AnchorState, val popped: AnchorItem?)

    /**
     * Resolves the current external app and the immediately preceding distinct external app from
     * chronological [events], ignoring Anchor, the Home launcher, and SystemUI.
     */
    fun recentCandidate(
        events: List<AppEvent>,
        ignoredPackages: Set<String>,
        now: Long,
    ): RecentApps {
        var current: AppEvent? = null
        var previous: AppEvent? = null
        for (e in events) {
            if (e.packageName in ignoredPackages) continue
            if (current == null) {
                current = e
            } else if (e.packageName != current.packageName) {
                previous = current
                current = e
            }
        }
        val switchedAgo = if (current != null) (now - current.timestampMs).coerceAtLeast(0L) else Long.MAX_VALUE
        return RecentApps(current = current, previous = previous, switchedAgoMs = switchedAgo)
    }

    /**
     * Walks a rolling-cursor batch of ordered foreground [events] (filtering [ignoredPackages]):
     * - Returning to `top.packageName` calms straight back to [AnchorPhase.ON_APP].
     * - Leaving `top.packageName` into a first external app B (e.g. WhatsApp) moves to [AnchorPhase.AWAY].
     * - Hopping from B into a different external app C (e.g. Instagram) fires [AnchorPhase.DRIFT_STOP],
     *   even if `A → B → C` happened rapidly inside a single sparse polling interval.
     */
    fun processTransitions(
        initial: AnchorState,
        events: List<AppEvent>,
        ignoredPackages: Set<String>,
        labelOf: (String) -> String,
        now: Long,
    ): TransitionResult {
        if (!initial.isActive || initial.needsStopWall) return TransitionResult(initial, driftTriggered = false)
        var s = initial
        for (e in events) {
            if (e.packageName in ignoredPackages) continue
            val top = s.top ?: break
            val anchoredPkg = top.packageName ?: break

            when {
                e.packageName == anchoredPkg -> {
                    val updatedTop = top.copy(
                        leftAt = null,
                        detourPackage = null,
                        detourLabel = null,
                        lastDriftPackage = null,
                        lastDriftLabel = null,
                    )
                    s = s.copy(
                        stack = s.stack.dropLast(1) + updatedTop,
                        phase = AnchorPhase.ON_APP,
                        longAwayPrompt = false,
                        nextNudgeAt = updatedTop.createdAt + STALE_ANCHOR_MS,
                    )
                }
                s.phase == AnchorPhase.ON_APP -> {
                    val left = e.timestampMs.coerceAtMost(now)
                    val updatedTop = top.copy(
                        leftAt = left,
                        detourPackage = e.packageName,
                        detourLabel = labelOf(e.packageName),
                        lastDriftPackage = null,
                        lastDriftLabel = null,
                    )
                    s = s.copy(
                        stack = s.stack.dropLast(1) + updatedTop,
                        phase = AnchorPhase.AWAY,
                        nextNudgeAt = left + LONG_AWAY_MS,
                    )
                }
                s.phase == AnchorPhase.AWAY -> {
                    val detour = top.detourPackage
                    when {
                        detour == null -> {
                            val left = top.leftAt ?: e.timestampMs.coerceAtMost(now)
                            val updatedTop = top.copy(
                                leftAt = left,
                                detourPackage = e.packageName,
                                detourLabel = labelOf(e.packageName),
                            )
                            s = s.copy(
                                stack = s.stack.dropLast(1) + updatedTop,
                                nextNudgeAt = if (s.nextNudgeAt > 0L) s.nextNudgeAt else left + LONG_AWAY_MS,
                            )
                        }
                        e.packageName == detour -> {
                            // Still in the single allowed detour app (e.g. returned after pulling down shade).
                        }
                        else -> {
                            // Chain-hop detected: App A -> App B (detour) -> App C (drift)!
                            val updatedTop = top.copy(
                                lastDriftPackage = e.packageName,
                                lastDriftLabel = labelOf(e.packageName),
                                driftCount = top.driftCount + 1,
                            )
                            s = s.copy(
                                stack = s.stack.dropLast(1) + updatedTop,
                                phase = AnchorPhase.DRIFT_STOP,
                                driftAt = e.timestampMs.coerceAtMost(now),
                            )
                            return TransitionResult(s, driftTriggered = true)
                        }
                    }
                }
                else -> break
            }
        }
        return TransitionResult(s, driftTriggered = false)
    }

    /**
     * How long the foreground service should sleep before its next `queryEvents` check.
     * Returns 0 when polling should be completely stopped (idle, stop card up, or no package tracked).
     */
    fun pollIntervalMs(state: AnchorState, now: Long): Long {
        if (!state.isActive || state.needsStopWall) return 0L
        val top = state.top ?: return 0L
        if (top.packageName == null) return 0L
        return when (state.phase) {
            AnchorPhase.ON_APP -> POLL_ON_APP_MS
            AnchorPhase.AWAY -> {
                val awayFor = top.leftAt?.let { (now - it).coerceAtLeast(0L) } ?: 0L
                if (awayFor >= AWAY_BACKOFF_AFTER_MS) POLL_AWAY_SLOW_MS else POLL_AWAY_FAST_MS
            }
            AnchorPhase.DRIFT_STOP -> 0L
        }
    }

    /** Next non-wakeup `AlarmManager.RTC` nudge timestamp, or null when no nudge should be scheduled. */
    fun plannedNudgeAt(state: AnchorState, hasUsageAccess: Boolean, now: Long): Long? {
        if (!state.isActive || state.needsStopWall) return null
        val top = state.top ?: return null
        if (state.nextNudgeAt > now) return state.nextNudgeAt
        return when {
            !hasUsageAccess || top.packageName == null -> (top.leftAt ?: top.createdAt) + NO_USAGE_STOP_MS
            state.phase == AnchorPhase.AWAY -> (top.leftAt ?: now) + LONG_AWAY_MS
            state.phase == AnchorPhase.ON_APP -> top.createdAt + STALE_ANCHOR_MS
            else -> null
        }
    }

    /**
     * Pushes a new anchor onto the LIFO stack.
     * - If the top anchor already tracks the same package, updates its note/uri in place.
     * - If the stack is already at [MAX_STACK] (3), evicts the oldest item so the caller can park it on To-do.
     * - Reaching depth [MAX_STACK] raises [AnchorState.depthWarning] as a working-memory circuit breaker.
     */
    fun push(
        state: AnchorState,
        item: AnchorItem,
        startAway: Boolean,
        hasUsageAccess: Boolean,
        now: Long,
    ): PushResult {
        val currentTop = state.top
        if (currentTop != null && item.packageName != null && currentTop.packageName == item.packageName) {
            val merged = currentTop.copy(
                label = item.label.ifBlank { currentTop.label },
                note = item.note ?: currentTop.note,
                uri = item.uri ?: currentTop.uri,
                isImageUri = if (item.uri != null) item.isImageUri else currentTop.isImageUri,
                leftAt = if (startAway) (item.leftAt ?: currentTop.leftAt ?: now) else null,
                detourPackage = if (startAway) (item.detourPackage ?: currentTop.detourPackage) else null,
                detourLabel = if (startAway) (item.detourLabel ?: currentTop.detourLabel) else null,
            )
            val phase = if (startAway) AnchorPhase.AWAY else AnchorPhase.ON_APP
            val nudge = if (phase == AnchorPhase.AWAY) {
                (merged.leftAt ?: now) + if (hasUsageAccess && merged.packageName != null) LONG_AWAY_MS else NO_USAGE_STOP_MS
            } else {
                merged.createdAt + STALE_ANCHOR_MS
            }
            return PushResult(
                state.copy(
                    stack = state.stack.dropLast(1) + merged,
                    phase = phase,
                    longAwayPrompt = false,
                    nextNudgeAt = nudge,
                ),
                evictedOldest = null,
            )
        }

        // Remove any deeper duplicate of the same package before pushing it fresh on top.
        val deduped = if (item.packageName != null) {
            state.stack.filterNot { it.packageName == item.packageName }
        } else {
            state.stack
        }
        var evicted: AnchorItem? = null
        val base = if (deduped.size >= MAX_STACK) {
            evicted = deduped.first()
            deduped.drop(1)
        } else {
            deduped
        }
        val phase = if (startAway || !hasUsageAccess || item.packageName == null) AnchorPhase.AWAY else AnchorPhase.ON_APP
        val placed = if (phase == AnchorPhase.AWAY && item.leftAt == null) item.copy(leftAt = now) else item
        val nextStack = base + placed
        val nudge = if (phase == AnchorPhase.AWAY) {
            (placed.leftAt ?: now) + if (hasUsageAccess && placed.packageName != null) LONG_AWAY_MS else NO_USAGE_STOP_MS
        } else {
            placed.createdAt + STALE_ANCHOR_MS
        }
        return PushResult(
            AnchorState(
                stack = nextStack,
                phase = phase,
                depthWarning = nextStack.size >= MAX_STACK,
                longAwayPrompt = false,
                driftAt = 0L,
                nextNudgeAt = nudge,
            ),
            evictedOldest = evicted,
        )
    }

    /** Pops the top anchor; if an earlier layer remains underneath, surfaces it in [AnchorPhase.AWAY]. */
    fun pop(state: AnchorState, hasUsageAccess: Boolean, now: Long): PopResult {
        val popped = state.top ?: return PopResult(state, popped = null)
        val remaining = state.stack.dropLast(1)
        if (remaining.isEmpty()) return PopResult(AnchorState(), popped = popped)
        val newTop = remaining.last().copy(
            leftAt = remaining.last().leftAt ?: now,
            detourPackage = null,
            detourLabel = null,
            lastDriftPackage = null,
            lastDriftLabel = null,
        )
        val nudge = (newTop.leftAt ?: now) + if (hasUsageAccess && newTop.packageName != null) LONG_AWAY_MS else NO_USAGE_STOP_MS
        return PopResult(
            AnchorState(
                stack = remaining.dropLast(1) + newTop,
                phase = AnchorPhase.AWAY,
                depthWarning = false,
                longAwayPrompt = false,
                nextNudgeAt = nudge,
            ),
            popped = popped,
        )
    }

    /**
     * Promotes the current detour app (e.g. WhatsApp) onto the stack above the original anchor (Kindle),
     * treating the newly opened app (e.g. Calendar) as the detour for that nested layer.
     */
    fun anchorDetour(state: AnchorState, newId: String, hasUsageAccess: Boolean, now: Long): PushResult {
        val top = state.top ?: return PushResult(state, null)
        val detourPkg = top.detourPackage ?: return PushResult(stayInCurrentApp(state, hasUsageAccess, now), null)
        val detourItem = AnchorItem(
            id = newId,
            label = top.detourLabel ?: detourPkg.substringAfterLast('.'),
            packageName = detourPkg,
            createdAt = now,
            leftAt = now,
            detourPackage = top.lastDriftPackage,
            detourLabel = top.lastDriftLabel,
        )
        val clearedTop = top.copy(lastDriftPackage = null, lastDriftLabel = null)
        val baseState = state.copy(
            stack = state.stack.dropLast(1) + clearedTop,
            phase = AnchorPhase.AWAY,
            depthWarning = false,
            longAwayPrompt = false,
        )
        return push(baseState, detourItem, startAway = true, hasUsageAccess = hasUsageAccess, now = now)
    }

    /** Acknowledges a chain-hop or long-away prompt while consciously staying in the current app. */
    fun stayInCurrentApp(state: AnchorState, hasUsageAccess: Boolean, now: Long): AnchorState {
        val top = state.top ?: return state
        val updatedTop = top.copy(
            leftAt = top.leftAt ?: now,
            detourPackage = top.lastDriftPackage ?: top.detourPackage,
            detourLabel = top.lastDriftLabel ?: top.detourLabel,
            lastDriftPackage = null,
            lastDriftLabel = null,
        )
        val nudge = now + if (hasUsageAccess && updatedTop.packageName != null) LONG_AWAY_MS else NO_USAGE_STOP_MS
        return state.copy(
            stack = state.stack.dropLast(1) + updatedTop,
            phase = AnchorPhase.AWAY,
            depthWarning = false,
            longAwayPrompt = false,
            nextNudgeAt = nudge,
        )
    }

    /** Marks the top anchor as returned to (`ON_APP`), clearing drift & long-away flags. */
    fun markReturned(state: AnchorState, now: Long): AnchorState {
        val top = state.top ?: return state
        val updatedTop = top.copy(
            leftAt = null,
            detourPackage = null,
            detourLabel = null,
            lastDriftPackage = null,
            lastDriftLabel = null,
        )
        return state.copy(
            stack = state.stack.dropLast(1) + updatedTop,
            phase = AnchorPhase.ON_APP,
            depthWarning = false,
            longAwayPrompt = false,
            nextNudgeAt = now + STALE_ANCHOR_MS,
        )
    }

    /** Removes the oldest anchor (bottom of the stack) so the caller can park it on To-dos. */
    fun popOldest(state: AnchorState): PopResult {
        if (state.stack.isEmpty()) return PopResult(state, null)
        val oldest = state.stack.first()
        val remaining = state.stack.drop(1)
        return if (remaining.isEmpty()) {
            PopResult(AnchorState(), oldest)
        } else {
            PopResult(state.copy(stack = remaining, depthWarning = false), oldest)
        }
    }

    /** Whole-minute away formatter ("<1m", "4m", "1h 12m") so the pill recomposes at most once per minute. */
    fun formatAwayMinutes(leftAt: Long?, now: Long): String {
        if (leftAt == null) return ""
        val mins = ((now - leftAt).coerceAtLeast(0L) / MINUTE).toInt()
        return when {
            mins < 1 -> "<1m"
            mins < 60 -> "${mins}m"
            mins % 60 == 0 -> "${mins / 60}h"
            else -> "${mins / 60}h ${mins % 60}m"
        }
    }

    private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

    /** Extracts `(cleanLabel, url?)` from Android `ACTION_SEND` shared text + optional subject. */
    fun extractSharedText(subject: String?, body: String?): Pair<String, String?> {
        val rawBody = body?.trim().orEmpty()
        val url = URL_REGEX.find(rawBody)?.value?.trimEnd('.', ',', ')', ']', '"', '\'')
        val stripped = if (url != null) rawBody.replace(url, "").trim() else rawBody
        val cleanSubject = subject?.trim().orEmpty()
        val label = when {
            cleanSubject.isNotEmpty() -> cleanSubject
            stripped.isNotEmpty() -> stripped.lineSequence().first().trim()
            url != null -> url.removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('/')
            else -> "Saved link"
        }.replace(Regex("\\s+"), " ").take(80)
        return label to url
    }

    fun toJson(state: AnchorState): String = JSONObject().apply {
        put("phase", state.phase.name)
        put("depthWarning", state.depthWarning)
        put("longAwayPrompt", state.longAwayPrompt)
        put("driftAt", state.driftAt)
        put("nextNudgeAt", state.nextNudgeAt)
        put("stack", JSONArray().apply { state.stack.forEach { put(it.toJson()) } })
    }.toString()

    fun fromJson(raw: String?): AnchorState {
        if (raw.isNullOrBlank()) return AnchorState()
        return runCatching {
            val o = JSONObject(raw)
            val arr = o.optJSONArray("stack") ?: JSONArray()
            val items = List(arr.length()) { AnchorItem.fromJson(arr.getJSONObject(it)) }.takeLast(MAX_STACK)
            if (items.isEmpty()) return AnchorState()
            AnchorState(
                stack = items,
                phase = runCatching { AnchorPhase.valueOf(o.optString("phase", "ON_APP")) }.getOrDefault(AnchorPhase.ON_APP),
                depthWarning = o.optBoolean("depthWarning", false),
                longAwayPrompt = o.optBoolean("longAwayPrompt", false),
                driftAt = o.optLong("driftAt", 0L),
                nextNudgeAt = o.optLong("nextNudgeAt", 0L),
            )
        }.getOrDefault(AnchorState())
    }
}

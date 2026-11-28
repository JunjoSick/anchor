package dev.junjo.anchor.anchor

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.core.content.edit
import dev.junjo.anchor.QuickAddActivity
import dev.junjo.anchor.data.TodoStore
import dev.junjo.anchor.overlay.FloatingGoals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/** Short non-blocking confirmation toast shown beside the floating pill right after 1-tap Anchor. */
data class AnchorToast(
    val id: Long,
    val anchorId: String,
    val title: String,
    val subtitle: String? = null,
    val altPackage: String? = null,
    val altLabel: String? = null,
)

/**
 * Active Unified Anchor / Checkpoint stack, persistence, non-wakeup RTC long-away nudge,
 * screenshot cache hygiene, and silent-piercing haptic cues.
 */
object Anchors {
    private const val PREFS = "anchor_state"
    private const val KEY_JSON = "state_json"
    const val ACTION_NUDGE = "dev.junjo.anchor.anchor.NUDGE"

    private lateinit var appContext: Context
    private lateinit var prefs: SharedPreferences

    private val _state = MutableStateFlow(AnchorState())
    val state: StateFlow<AnchorState> = _state.asStateFlow()

    /** Incremented when the anchor pill should flash 3× (nudge / drift cue). */
    private val _flashSerial = MutableStateFlow(0)
    val flashSerial: StateFlow<Int> = _flashSerial.asStateFlow()

    /** Brief 3-second floating toast after 1-tap capture (lets user add an optional note or undo). */
    private val _toast = MutableStateFlow<AnchorToast?>(null)
    val toast: StateFlow<AnchorToast?> = _toast.asStateFlow()

    val isActive: Boolean get() = _state.value.isActive

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        appContext = context.applicationContext
        prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _state.value = AnchorPolicy.fromJson(prefs.getString(KEY_JSON, null))
        scheduleNudge(_state.value)
    }

    /**
     * Screenshot-fast 1-tap Anchor:
     * - With Usage Access: inspects the last 60s of foreground transitions. If you impulsively
     *   switched apps within the last 25s ("5-seconds-too-late"), anchors the app you just left
     *   and registers the current app as detour #1; otherwise anchors the current app quietly.
     * - Without Usage Access: opens the compact Anchor capture sheet.
     */
    fun quickAnchor(ctx: Context): Boolean {
        val now = System.currentTimeMillis()
        if (!UsageTracker.isEnabled(ctx)) {
            QuickAddActivity.open(ctx, QuickAddActivity.Kind.ANCHOR)
            return false
        }
        val ignored = UsageTracker.ignoredPackages(ctx)
        val events = UsageTracker.queryTransitions(ctx, now - 60_000L, now)
        val recent = AnchorPolicy.recentCandidate(events, ignored, now)
        val target = if (recent.suggestPrevious) recent.previous else recent.current
        if (target == null) {
            QuickAddActivity.open(ctx, QuickAddActivity.Kind.ANCHOR)
            return false
        }
        val label = UsageTracker.appLabel(ctx, target.packageName)
        val startAway = recent.suggestPrevious
        val currentPkg = if (startAway) recent.current?.packageName else null
        val currentLabel = currentPkg?.let { UsageTracker.appLabel(ctx, it) }
        val item = AnchorItem(
            id = UUID.randomUUID().toString(),
            label = label,
            packageName = target.packageName,
            createdAt = now,
            leftAt = if (startAway) recent.current?.timestampMs ?: now else null,
            detourPackage = currentPkg,
            detourLabel = currentLabel,
        )
        val pushed = pushItem(item, startAway = startAway, now = now)
        val secs = ((recent.switchedAgoMs + 500) / 1000).coerceAtLeast(1)
        _toast.value = AnchorToast(
            id = now,
            anchorId = item.id,
            title = if (startAway) "Anchored $label (left ${secs}s ago)" else "Anchored $label",
            subtitle = if (pushed.evictedOldest != null) "Moved “${pushed.evictedOldest.label}” to To-do" else null,
            altPackage = currentPkg,
            altLabel = currentLabel,
        )
        return true
    }

    /** Swaps a "5s-too-late" capture to the current app instead if the user meant the current app. */
    fun switchAnchorTarget(anchorId: String, packageName: String, label: String) {
        val now = System.currentTimeMillis()
        val s = _state.value
        val idx = s.stack.indexOfFirst { it.id == anchorId }
        if (idx < 0) return
        val updated = s.stack[idx].copy(
            label = label,
            packageName = packageName,
            leftAt = null,
            detourPackage = null,
            detourLabel = null,
            lastDriftPackage = null,
            lastDriftLabel = null,
        )
        val nextStack = s.stack.toMutableList().apply { set(idx, updated) }
        val next = s.copy(
            stack = nextStack,
            phase = if (idx == nextStack.lastIndex) AnchorPhase.ON_APP else s.phase,
            nextNudgeAt = now + AnchorPolicy.STALE_ANCHOR_MS,
        )
        setState(next)
        _toast.value = AnchorToast(id = now, anchorId = anchorId, title = "Anchored $label")
    }

    /** Manual or Share-sheet anchor push (title/note/optional URL or locally cached screenshot URI). */
    fun pushManual(
        label: String,
        note: String? = null,
        packageName: String? = null,
        uri: String? = null,
        isImageUri: Boolean = false,
        startAway: Boolean = packageName == null,
    ): AnchorItem? {
        val clean = label.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return null
        val now = System.currentTimeMillis()
        val item = AnchorItem(
            id = UUID.randomUUID().toString(),
            label = clean,
            packageName = packageName,
            note = note?.trim()?.takeIf { it.isNotEmpty() },
            uri = uri?.takeIf { it.isNotBlank() },
            isImageUri = isImageUri,
            createdAt = now,
            leftAt = if (startAway) now else null,
        )
        val res = pushItem(item, startAway = startAway, now = now)
        _toast.value = AnchorToast(
            id = now,
            anchorId = item.id,
            title = "Anchored $clean",
            subtitle = if (res.evictedOldest != null) "Moved “${res.evictedOldest.label}” to To-do" else null,
        )
        return item
    }

    /** Updates the optional short cue note on an existing anchor item. */
    fun updateNote(anchorId: String, note: String?) {
        val clean = note?.trim()?.takeIf { it.isNotEmpty() }
        val s = _state.value
        val next = s.copy(stack = s.stack.map { if (it.id == anchorId) it.copy(note = clean) else it })
        setState(next)
    }

    fun dismissToast() {
        _toast.value = null
    }

    /** Feeds rolling-cursor foreground transitions from `FloatingGoalsService`. */
    fun onForegroundEvents(ctx: Context, events: List<AppEvent>) {
        if (events.isEmpty() || !_state.value.isActive) return
        val now = System.currentTimeMillis()
        val res = AnchorPolicy.processTransitions(
            initial = _state.value,
            events = events,
            ignoredPackages = UsageTracker.ignoredPackages(ctx),
            labelOf = { UsageTracker.appLabel(ctx, it) },
            now = now,
        )
        if (res.state != _state.value) {
            setState(res.state)
            if (res.driftTriggered) {
                _flashSerial.update { it + 1 }
                buzzDrift()
            }
        }
    }

    /** Triggered by the non-wakeup RTC nudge alarm or catchUp when away/stale threshold passes. */
    fun onLongAwayNudge() {
        val s = _state.value
        if (!s.isActive || s.needsStopWall) return
        val now = System.currentTimeMillis()
        val hasUsage = UsageTracker.isEnabled(appContext)
        val top = s.top ?: return
        val triggerAt = AnchorPolicy.plannedNudgeAt(s, hasUsage, now - 1) ?: return
        if (now + 5_000L < triggerAt) {
            scheduleNudge(s)
            return
        }
        val next = if (!hasUsage || top.packageName == null) {
            s.copy(phase = AnchorPhase.DRIFT_STOP, driftAt = now)
        } else {
            s.copy(longAwayPrompt = true)
        }
        setState(next)
        _flashSerial.update { it + 1 }
        buzzSoft()
    }

    /** Checks on screen-on / app resume whether a non-wakeup nudge became due while screen was off. */
    fun catchUp() {
        val s = _state.value
        if (!s.isActive || s.needsStopWall) return
        val now = System.currentTimeMillis()
        if (s.nextNudgeAt in 1L..now) onLongAwayNudge()
    }

    /** Jumps back to the top anchor (keeping package anchors active on ON_APP; popping URL-only/manual anchors). */
    fun returnToTop(ctx: Context) {
        val top = _state.value.top ?: return
        val now = System.currentTimeMillis()
        UsageTracker.launchReturn(ctx, top)
        if (top.packageName != null) {
            setState(AnchorPolicy.markReturned(_state.value, now))
        } else {
            doneTop()
        }
    }

    /** Marks the top anchor finished and pops it off the stack (surfacing any layer underneath). */
    fun doneTop() {
        val now = System.currentTimeMillis()
        val res = AnchorPolicy.pop(_state.value, UsageTracker.isEnabled(appContext), now)
        res.popped?.let(::cleanupImage)
        _toast.value = null
        setState(res.state)
        FloatingGoals.sync(appContext)
    }

    /** Removes a specific anchor by ID (e.g. from the stack menu or undo toast). */
    fun dropById(id: String) {
        val s = _state.value
        val target = s.stack.firstOrNull { it.id == id } ?: return
        cleanupImage(target)
        val remaining = s.stack.filterNot { it.id == id }
        _toast.value = null
        if (remaining.isEmpty()) {
            setState(AnchorState())
        } else {
            val now = System.currentTimeMillis()
            val top = remaining.last()
            setState(
                s.copy(
                    stack = remaining,
                    phase = if (top.leftAt != null) AnchorPhase.AWAY else AnchorPhase.ON_APP,
                    depthWarning = false,
                    longAwayPrompt = false,
                    nextNudgeAt = now + AnchorPolicy.LONG_AWAY_MS,
                ),
            )
        }
        FloatingGoals.sync(appContext)
    }

    /** Parks the top anchor onto the To-do list (with note/link) and pops it. */
    fun moveTopToTodo() {
        val top = _state.value.top ?: return
        addAnchorToTodos(top)
        doneTop()
    }

    /** Parks the oldest anchor (bottom of stack) onto the To-do list and clears depth-3 warning. */
    fun moveOldestToTodo() {
        val res = AnchorPolicy.popOldest(_state.value)
        res.popped?.let {
            addAnchorToTodos(it)
            cleanupImage(it)
        }
        setState(res.state)
        FloatingGoals.sync(appContext)
    }

    /** Promotes the detour app (e.g. WhatsApp) onto the stack above the original anchor (Kindle). */
    fun anchorDetour() {
        val now = System.currentTimeMillis()
        val res = AnchorPolicy.anchorDetour(_state.value, UUID.randomUUID().toString(), UsageTracker.isEnabled(appContext), now)
        res.evictedOldest?.let {
            addAnchorToTodos(it)
            cleanupImage(it)
        }
        setState(res.state)
        if (res.state.depthWarning) buzzSoft()
    }

    /** Consciously stays in the current app while keeping the breadcrumb pill active (+20m snooze). */
    fun stayForNow() {
        val now = System.currentTimeMillis()
        setState(AnchorPolicy.stayInCurrentApp(_state.value, UsageTracker.isEnabled(appContext), now))
    }

    /** Clears the depth-3 warning so the user can proceed with all 3 layers intentionally. */
    fun acknowledgeDepthWarning() {
        setState(_state.value.copy(depthWarning = false))
    }

    /** Hands off the current detour to a timed In&Out trip while keeping the anchor underneath calm. */
    fun detourToInAndOut(ctx: Context) {
        val top = _state.value.top
        val prefill = top?.lastDriftLabel ?: top?.detourLabel ?: top?.label
        stayForNow()
        QuickAddActivity.open(ctx, QuickAddActivity.Kind.TRIP, text = prefill)
    }

    /** Drops every layer on the stack. */
    fun dropAll() {
        _state.value.stack.forEach(::cleanupImage)
        _toast.value = null
        setState(AnchorState())
        FloatingGoals.sync(appContext)
    }

    /** Re-syncs active nudge timing (and clears any live drift wall) when the user flips Anti-drift in Settings. */
    fun onAntiDriftChanged() {
        if (!::appContext.isInitialized) return
        val s = _state.value
        if (!s.isActive) return
        if (!UsageTracker.isEnabled(appContext) && s.phase == AnchorPhase.DRIFT_STOP) {
            setState(s.copy(phase = AnchorPhase.AWAY, driftAt = 0L))
        } else {
            scheduleNudge(s)
        }
    }

    /** Copies a shared screenshot/image URI into app-private cache (downscaled for fast thumbnailing). */
    fun cacheSharedImage(ctx: Context, source: Uri): String? = runCatching {
        val dir = File(ctx.cacheDir, "anchor_shots").apply { mkdirs() }
        val target = File(dir, "${UUID.randomUUID()}.jpg")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        val sample = (maxDim / 720).coerceAtLeast(1)
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = ctx.contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return null
        FileOutputStream(target).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 82, out) }
        bmp.recycle()
        target.absolutePath
    }.getOrNull()

    private fun pushItem(item: AnchorItem, startAway: Boolean, now: Long): AnchorPolicy.PushResult {
        val hasUsage = UsageTracker.isEnabled(appContext)
        val res = AnchorPolicy.push(_state.value, item, startAway = startAway, hasUsageAccess = hasUsage, now = now)
        res.evictedOldest?.let {
            addAnchorToTodos(it)
            cleanupImage(it)
        }
        setState(res.state)
        if (res.state.depthWarning) buzzSoft()
        FloatingGoals.sync(appContext)
        return res
    }

    private fun addAnchorToTodos(item: AnchorItem) {
        val text = buildString {
            append(item.displayTitle)
            if (!item.uri.isNullOrBlank() && !item.isImageUri && item.uri !in item.displayTitle) {
                append(" · ")
                append(item.uri)
            }
        }
        TodoStore.add(text)
    }

    private fun cleanupImage(item: AnchorItem) {
        if (item.isImageUri && !item.uri.isNullOrBlank()) {
            runCatching { File(item.uri).delete() }
        }
    }

    private fun setState(next: AnchorState) {
        _state.value = next
        if (next.isActive) {
            prefs.edit { putString(KEY_JSON, AnchorPolicy.toJson(next)) }
        } else {
            prefs.edit { remove(KEY_JSON) }
        }
        scheduleNudge(next)
    }

    /** Schedules ONE non-waking `AlarmManager.RTC` alarm so Doze is never disturbed while asleep. */
    private fun scheduleNudge(state: AnchorState) {
        if (!::appContext.isInitialized) return
        val am = appContext.getSystemService(AlarmManager::class.java)
        val pi = nudgePendingIntent(appContext)
        am.cancel(pi)
        val at = AnchorPolicy.plannedNudgeAt(state, UsageTracker.isEnabled(appContext), System.currentTimeMillis())
            ?: return
        am.set(AlarmManager.RTC, at, pi)
    }

    private fun nudgePendingIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx,
        42_001,
        Intent(ctx, AnchorNudgeReceiver::class.java).setAction(ACTION_NUDGE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun buzzSoft() = buzz(VibrationEffect.createOneShot(140, VibrationEffect.DEFAULT_AMPLITUDE))

    private fun buzzDrift() = buzz(VibrationEffect.createWaveform(longArrayOf(0, 180, 100, 220), -1))

    private fun buzz(effect: VibrationEffect) {
        runCatching {
            val vibrator = appContext.getSystemService(VibratorManager::class.java).defaultVibrator
            if (!vibrator.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= 33) {
                val attrs = VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_ALARM).build()
                vibrator.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect, attrs)
            }
        }
    }
}

class AnchorNudgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Anchors.ACTION_NUDGE) Anchors.onLongAwayNudge()
    }
}

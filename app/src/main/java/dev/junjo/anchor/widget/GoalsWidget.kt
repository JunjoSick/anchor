package dev.junjo.anchor.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import dev.junjo.anchor.MainActivity
import dev.junjo.anchor.QuickAddActivity
import dev.junjo.anchor.R
import dev.junjo.anchor.calendar.Briefings
import dev.junjo.anchor.calendar.CalendarEvent
import dev.junjo.anchor.calendar.DeviceCalendars
import dev.junjo.anchor.calendar.DeviceEvent
import dev.junjo.anchor.calendar.EventStore
import dev.junjo.anchor.calendar.Schedule
import dev.junjo.anchor.calendar.ScheduleItem
import dev.junjo.anchor.calendar.ScheduleKind
import dev.junjo.anchor.calendar.TomorrowPending
import dev.junjo.anchor.clockTime
import dev.junjo.anchor.data.Counter
import dev.junjo.anchor.data.CounterLink
import dev.junjo.anchor.data.CounterStore
import dev.junjo.anchor.data.NoteLine
import dev.junjo.anchor.data.Reminder
import dev.junjo.anchor.data.ReminderStore
import dev.junjo.anchor.data.Todo
import dev.junjo.anchor.data.TodoStore
import dev.junjo.anchor.data.active
import dev.junjo.anchor.data.activeCounters
import dev.junjo.anchor.data.doneToday
import dev.junjo.anchor.timer.FocusTimer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * The home-screen Today -> To-Dos widget: always in sight, with no need to remember to open
 * anything. Shows upcoming Today events above active To-dos (adapting cleanly to 4x2 or 4x3+),
 * with 40dp dot-only completion and inline expandable checklists.
 *
 * Class names [GoalsWidgetReceiver], [GoalsWidget] and [ToggleGoalAction] stay as they are so
 * existing pinned home-screen widgets survive app updates without disappearing.
 */
class GoalsWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        // Query offline Android Calendar on Dispatchers.IO before Compose UI composition.
        val deviceEvents = withContext(Dispatchers.IO) {
            DeviceCalendars.queryInstances(context, today, today.plusDays(3), zone)
        }
        provideContent {
            val todos by TodoStore.todos.collectAsState()
            val counters by CounterStore.counters.collectAsState()
            val events by EventStore.events.collectAsState()
            val reminders by ReminderStore.reminders.collectAsState()
            val timer by FocusTimer.state.collectAsState()
            val tomorrowPending by Briefings.tomorrowPending.collectAsState()
            val expandedIds by expandedTodoIds.collectAsState()
            GlanceTheme {
                WidgetContent(
                    todos = todos,
                    counters = counters,
                    events = events,
                    reminders = reminders,
                    deviceEvents = deviceEvents,
                    timer = timer,
                    tomorrowPending = tomorrowPending,
                    expandedIds = expandedIds,
                )
            }
        }
    }

    companion object {
        internal val expandedTodoIds = MutableStateFlow<Set<String>>(emptySet())
    }
}

class GoalsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GoalsWidget()
}

private val GoalIdKey = ActionParameters.Key<String>("goal_id")
private val StepIndexKey = ActionParameters.Key<Int>("step_index")
private val CounterIdKey = ActionParameters.Key<String>("counter_id")

class ToggleGoalAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        parameters[GoalIdKey]?.let { TodoStore.toggle(it) }
    }
}

class ToggleExpandTodoAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[GoalIdKey] ?: return
        GoalsWidget.expandedTodoIds.update { set -> if (id in set) set - id else set + id }
        GoalsWidget().update(context, glanceId)
    }
}

class ToggleStepAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[GoalIdKey] ?: return
        val idx = parameters[StepIndexKey] ?: return
        TodoStore.toggleStep(id, idx)
    }
}

class ToggleCounterSkipAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[GoalIdKey] ?: return
        val counterId = parameters[CounterIdKey] ?: return
        TodoStore.toggleCounterSkip(id, counterId)
    }
}

/** How many ticked-off to-dos stay visible on the widget, as a small win and an easy undo. */
private const val DONE_SHOWN = 3
private val WIDGET_DATE_FMT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

/**
 * Rasterizes the 4 small monochrome widget vectors inside Anchor's own process into ~400 B PNG
 * [Icon]s (cached once per process lifetime). Because no raw `R.drawable.*` integer crosses IPC,
 * a launcher's stale `AppWidgetHostView` resource table after an app update can never substitute
 * shifted icons (e.g. `ic_close` X for `ic_circle`, or `ic_open_in_new` for `ic_note`).
 */
private object WidgetIcons {
    private val cache = ConcurrentHashMap<Int, Icon>()

    fun provider(ctx: Context, @DrawableRes resId: Int): ImageProvider {
        val icon = cache[resId] ?: rasterize(ctx, resId)?.also { cache.putIfAbsent(resId, it) }
        return if (icon != null) ImageProvider(icon) else ImageProvider(resId)
    }

    private fun rasterize(ctx: Context, @DrawableRes resId: Int): Icon? {
        val drawable = ContextCompat.getDrawable(ctx, resId)?.mutate() ?: return null
        val px = (24f * ctx.resources.displayMetrics.density).roundToInt().coerceIn(48, 96)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, px, px)
            drawable.draw(canvas)
            val out = ByteArrayOutputStream(512)
            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) return null
            val bytes = out.toByteArray()
            Icon.createWithData(bytes, 0, bytes.size)
        } finally {
            bmp.recycle()
        }
    }
}

private sealed class WidgetRow(val itemId: Long) {
    class TodayCapsule(val text: String, val urgent: Boolean) : WidgetRow(stableId(1, text))
    class TodayHeader(val label: String) : WidgetRow(stableId(2, label))
    class TodayEntry(val item: ScheduleItem, val isHorizon: Boolean = false) : WidgetRow(stableId(3, item.id))
    class Active(val todo: Todo, val expanded: Boolean, val counterSummary: String?, val expandable: Boolean) : WidgetRow(stableId(4, todo.id))
    class SubStep(val todoId: String, val index: Int, val item: NoteLine.Item) : WidgetRow(stableId(5, "$todoId#$index"))
    class CounterEntry(val todoId: String, val link: CounterLink, val counter: Counter) : WidgetRow(stableId(7, "$todoId#${link.counterId}"))
    class Done(val todo: Todo) : WidgetRow(stableId(6, todo.id))
}

/**
 * Small row-kind tag in the high 32 bits, key hash in the low 32 bits. Always non-negative:
 * Glance's LazyColumn rejects ids at or below -2^62 (reserved for implicit ids) with an
 * IllegalArgumentException, which turns the whole widget into "Can't show content".
 * The old `prefix.hashCode() shl 32` put "today-cap" and "today-hdr" in that range.
 */
internal fun stableId(kind: Int, key: String): Long =
    (kind.toLong() shl 32) or (key.hashCode().toLong() and 0xffffffffL)

@Composable
private fun WidgetContent(
    todos: List<Todo>,
    counters: List<Counter>,
    events: List<CalendarEvent>,
    reminders: List<Reminder>,
    deviceEvents: List<DeviceEvent>,
    timer: FocusTimer.State,
    tomorrowPending: TomorrowPending?,
    expandedIds: Set<String>,
) {
    val ctx = LocalContext.current
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val nowMs = System.currentTimeMillis()
    val active = todos.active()
    val done = todos.doneToday().take(DONE_SHOWN)
    val countersById = counters.activeCounters().associateBy { it.id }

    val todaySchedule = Schedule.forDay(
        date = today,
        today = today,
        localEvents = EventStore.active(events),
        deviceEvents = deviceEvents,
        reminders = reminders,
        zone = zone,
        nowMs = nowMs,
        includeRoutines = false,
    )
    val remainingToday = Schedule.remainingToday(todaySchedule, nowMs)
    val nearHorizon = todaySchedule.horizonHeadsUps.take(1)

    // Narrow widgets move TimerChip onto its own line; short widgets (<180dp) collapse Today to a 1-line capsule.
    val size = LocalSize.current
    val compact = size.width < 250.dp
    val short = size.height < 180.dp
    val btnSize = if (compact) 34.dp else 36.dp
    val btnRadius = if (compact) 17.dp else 18.dp
    val dateLabel = today.format(WIDGET_DATE_FMT)
    val headerText = if (active.isEmpty()) dateLabel else "$dateLabel · ${active.size}"

    val rows = buildList {
        when {
            remainingToday.isNotEmpty() -> {
                if (short) {
                    val first = remainingToday.first()
                    val t = if (first.allDay) "All day" else first.startAt?.let { clockTime(it) }.orEmpty()
                    val extra = if (remainingToday.size > 1) " · +${remainingToday.size - 1}" else ""
                    add(WidgetRow.TodayCapsule("📅 $t ${first.title}$extra".trim(), urgent = false))
                } else {
                    add(WidgetRow.TodayHeader(if (remainingToday.size > 3) "Today (+${remainingToday.size - 3} more)" else "Today"))
                    remainingToday.take(3).forEach { add(WidgetRow.TodayEntry(it)) }
                }
            }
            tomorrowPending != null -> {
                val lead = tomorrowPending.earliest ?: tomorrowPending.schedule.items.firstOrNull()
                val text = if (lead != null) {
                    val t = if (lead.allDay) "All day" else lead.startAt?.let { clockTime(it) }.orEmpty()
                    "🌙 Tomorrow $t · ${lead.title}".replace("  ", " ")
                } else {
                    "🌙 Tomorrow is open"
                }
                add(WidgetRow.TodayCapsule(text, urgent = tomorrowPending.earliest != null))
            }
            !short && nearHorizon.isNotEmpty() -> {
                add(WidgetRow.TodayEntry(nearHorizon.first(), isHorizon = true))
            }
        }

        active.forEach { todo ->
            val validLinks = todo.counters.filter { it.counterId in countersById }
            val refillCounter = todo.refillCounterId?.let { countersById[it] }
            val expandable = !todo.isMaskedByDefault && (todo.hasSteps || validLinks.isNotEmpty())
            val expanded = expandable && todo.id in expandedIds
            val counterSummary = if (todo.isMaskedByDefault) null else when {
                validLinks.isNotEmpty() -> validLinks.joinToString(" · ") { link ->
                    val c = countersById[link.counterId]!!
                    val name = c.displayName(revealed = false)
                    if (link.skipped) "$name skip" else "$name ${c.count}"
                }
                refillCounter != null -> "${refillCounter.countLabel()} left"
                else -> null
            }
            add(WidgetRow.Active(todo, expanded, counterSummary, expandable))
            if (expanded) {
                todo.checklistItems.forEachIndexed { idx, step ->
                    add(WidgetRow.SubStep(todo.id, idx, step))
                }
                validLinks.forEach { link ->
                    val c = countersById[link.counterId] ?: return@forEach
                    add(WidgetRow.CounterEntry(todo.id, link, c))
                }
            }
        }
        done.forEach { add(WidgetRow.Done(it)) }
    }

    val openScheduleIntent = Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_SCHEDULE)

    Column(
        GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.widgetBackground)
            // The launcher's own widget corner radius, so it sits right next to the system's widgets.
            .cornerRadius(android.R.dimen.system_app_widget_background_radius)
            .padding(12.dp),
    ) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                headerText,
                maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity(openScheduleIntent)),
            )
            if (!compact) TimerChip(timer)
            Spacer(GlanceModifier.width(if (compact) 4.dp else 8.dp))
            Box(
                GlanceModifier
                    .size(btnSize)
                    .cornerRadius(btnRadius)
                    .background(GlanceTheme.colors.secondaryContainer)
                    .clickable(
                        actionStartActivity(
                            Intent(ctx, QuickAddActivity::class.java).setAction(QuickAddActivity.ACTION_NEW_NOTE),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    WidgetIcons.provider(ctx, R.drawable.ic_note),
                    contentDescription = "Write something down",
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.onSecondaryContainer),
                    modifier = GlanceModifier.size(19.dp),
                )
            }
            Spacer(GlanceModifier.width(6.dp))
            Box(
                GlanceModifier
                    .size(btnSize)
                    .cornerRadius(btnRadius)
                    .background(GlanceTheme.colors.primary)
                    .clickable(
                        actionStartActivity(
                            Intent(ctx, QuickAddActivity::class.java).setAction(QuickAddActivity.ACTION_ADD_GOAL),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    WidgetIcons.provider(ctx, R.drawable.ic_add),
                    contentDescription = "Add",
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimary),
                    modifier = GlanceModifier.size(21.dp),
                )
            }
        }
        if (compact && timer.isActive) {
            Spacer(GlanceModifier.height(6.dp))
            TimerChip(timer, compact = true)
        }
        Spacer(GlanceModifier.height(6.dp))

        if (rows.isEmpty()) {
            Text(
                "Nothing on your list. Tap + to add something.",
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp),
                modifier = GlanceModifier.padding(vertical = 8.dp),
            )
        } else {
            LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                items(rows, itemId = { it.itemId }) { row ->
                    when (row) {
                        is WidgetRow.TodayCapsule -> TodayCapsuleLine(row.text, row.urgent, openScheduleIntent)
                        is WidgetRow.TodayHeader -> TodaySectionLabel(row.label, openScheduleIntent)
                        is WidgetRow.TodayEntry -> TodayEntryLine(row.item, row.isHorizon, openScheduleIntent)
                        is WidgetRow.Active -> ActiveTodoLine(row.todo, row.expanded, row.counterSummary, row.expandable)
                        is WidgetRow.SubStep -> SubStepLine(row.todoId, row.index, row.item)
                        is WidgetRow.CounterEntry -> CounterEntryLine(row.todoId, row.link, row.counter)
                        is WidgetRow.Done -> DoneTodoLine(row.todo)
                    }
                }
            }
        }
    }
}

@Composable
private fun TodayCapsuleLine(text: String, urgent: Boolean, openSchedule: Intent) {
    Box(
        GlanceModifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .cornerRadius(12.dp)
            .background(if (urgent) GlanceTheme.colors.tertiaryContainer else GlanceTheme.colors.secondaryContainer)
            .clickable(actionStartActivity(openSchedule))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text,
            maxLines = 1,
            style = TextStyle(
                color = if (urgent) GlanceTheme.colors.onTertiaryContainer else GlanceTheme.colors.onSecondaryContainer,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            ),
        )
    }
}

@Composable
private fun TodaySectionLabel(label: String, openSchedule: Intent) {
    Text(
        label,
        maxLines = 1,
        style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 12.sp, fontWeight = FontWeight.Bold),
        modifier = GlanceModifier
            .fillMaxWidth()
            .clickable(actionStartActivity(openSchedule))
            .padding(start = 4.dp, bottom = 2.dp),
    )
}

@Composable
private fun TodayEntryLine(item: ScheduleItem, isHorizon: Boolean, openSchedule: Intent) {
    val timeText = when {
        isHorizon -> item.subtitle.orEmpty()
        item.allDay -> "All day"
        item.startAt != null -> clockTime(item.startAt)
        else -> ""
    }
    Row(
        GlanceModifier
            .fillMaxWidth()
            .padding(bottom = 3.dp)
            .cornerRadius(10.dp)
            .background(if (isHorizon) GlanceTheme.colors.widgetBackground else GlanceTheme.colors.secondaryContainer)
            .clickable(actionStartActivity(openSchedule))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            item.title,
            maxLines = 1,
            style = TextStyle(
                color = if (isHorizon) GlanceTheme.colors.onSurfaceVariant else GlanceTheme.colors.onSecondaryContainer,
                fontSize = 13.sp,
                fontWeight = if (isHorizon) FontWeight.Normal else FontWeight.Medium,
            ),
            modifier = GlanceModifier.defaultWeight(),
        )
        if (timeText.isNotEmpty()) {
            Spacer(GlanceModifier.width(8.dp))
            Text(
                timeText,
                maxLines = 1,
                style = TextStyle(
                    color = if (isHorizon) GlanceTheme.colors.onSurfaceVariant else GlanceTheme.colors.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
            )
        }
    }
}

@Composable
private fun TimerChip(timer: FocusTimer.State, compact: Boolean = false) {
    val text = when (timer.status) {
        FocusTimer.Status.RUNNING ->
            if (timer.isGettingReady) "▶ focus at ${clockTime(timer.endAt)}" else "⏱ until ${clockTime(timer.endAt)}"
        FocusTimer.Status.PAUSED -> "⏸ paused"
        FocusTimer.Status.RINGING -> if (timer.isReadyRinging) "▶ time to start" else "⏰ time's up"
        FocusTimer.Status.IDLE -> return
    }
    if (compact) {
        val warm = timer.status == FocusTimer.Status.RINGING || timer.phase == FocusTimer.Phase.READY
        Box(
            GlanceModifier
                .fillMaxWidth()
                .cornerRadius(12.dp)
                .background(if (warm) GlanceTheme.colors.tertiaryContainer else GlanceTheme.colors.primaryContainer)
                .clickable(actionStartActivity<MainActivity>())
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text,
                maxLines = 1,
                style = TextStyle(
                    color = if (warm) GlanceTheme.colors.onTertiaryContainer else GlanceTheme.colors.onPrimaryContainer,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
            )
        }
    } else {
        Text(
            text,
            maxLines = 1,
            style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 13.sp, fontWeight = FontWeight.Medium),
            modifier = GlanceModifier.padding(horizontal = 4.dp).clickable(actionStartActivity<MainActivity>()),
        )
    }
}

@Composable
private fun ActiveTodoLine(todo: Todo, expanded: Boolean, counterSummary: String?, expandable: Boolean) {
    val ctx = LocalContext.current
    val masked = todo.isMaskedByDefault
    val progress = if (masked) null else todo.stepsProgress
    val textAction = if (expandable) {
        actionRunCallback<ToggleExpandTodoAction>(actionParametersOf(GoalIdKey to todo.id))
    } else {
        actionStartActivity<MainActivity>()
    }
    val subLine = when {
        masked -> null
        progress != null && counterSummary != null -> "$progress · $counterSummary"
        progress != null -> if (expanded) "$progress done · tap to fold" else "$progress done · tap for steps"
        counterSummary != null -> if (expanded) "$counterSummary · tap to fold" else "$counterSummary · tap to adjust"
        else -> null
    }
    Row(
        GlanceModifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Dot-only 40dp hit target prevents accidental completions when tapping or scrolling.
        Box(
            GlanceModifier
                .size(40.dp)
                .cornerRadius(20.dp)
                .clickable(actionRunCallback<ToggleGoalAction>(actionParametersOf(GoalIdKey to todo.id))),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                WidgetIcons.provider(ctx, R.drawable.ic_circle),
                contentDescription = "Mark done",
                colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
                modifier = GlanceModifier.size(22.dp),
            )
        }
        Spacer(GlanceModifier.width(4.dp))
        Column(
            GlanceModifier
                .defaultWeight()
                .clickable(textAction)
                .padding(vertical = 4.dp),
        ) {
            Text(
                todo.displayText(revealed = false),
                maxLines = if (expanded) 4 else 2,
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 15.sp),
            )
            if (subLine != null) {
                Text(
                    subLine,
                    maxLines = 1,
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                )
            }
        }
    }
}

@Composable
private fun CounterEntryLine(todoId: String, link: CounterLink, counter: Counter) {
    val label = if (link.skipped) {
        "${counter.displayName(revealed = false)} · skipped today (tap to include)"
    } else {
        "${counter.displayName(revealed = false)} ${counter.deltaLabel(link.delta)} (${counter.count} left) · tap to skip"
    }
    Row(
        GlanceModifier
            .fillMaxWidth()
            .padding(start = 36.dp, top = 2.dp, bottom = 2.dp)
            .clickable(
                actionRunCallback<ToggleCounterSkipAction>(
                    actionParametersOf(GoalIdKey to todoId, CounterIdKey to link.counterId),
                ),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            maxLines = 1,
            style = TextStyle(
                color = if (link.skipped) GlanceTheme.colors.onSurfaceVariant else GlanceTheme.colors.primary,
                fontSize = 12.sp,
                textDecoration = if (link.skipped) TextDecoration.LineThrough else TextDecoration.None,
            ),
        )
    }
}

@Composable
private fun SubStepLine(todoId: String, index: Int, item: NoteLine.Item) {
    val ctx = LocalContext.current
    Row(
        GlanceModifier
            .fillMaxWidth()
            .padding(start = 36.dp, top = 2.dp, bottom = 2.dp)
            .clickable(actionRunCallback<ToggleStepAction>(actionParametersOf(GoalIdKey to todoId, StepIndexKey to index))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            WidgetIcons.provider(ctx, if (item.checked) R.drawable.ic_check_circle else R.drawable.ic_circle),
            contentDescription = if (item.checked) "Step done" else "Mark step done",
            colorFilter = ColorFilter.tint(if (item.checked) GlanceTheme.colors.onSurfaceVariant else GlanceTheme.colors.primary),
            modifier = GlanceModifier.size(16.dp),
        )
        Spacer(GlanceModifier.width(8.dp))
        Text(
            item.text,
            maxLines = 2,
            style = TextStyle(
                color = if (item.checked) GlanceTheme.colors.onSurfaceVariant else GlanceTheme.colors.onSurface,
                fontSize = 13.sp,
                textDecoration = if (item.checked) TextDecoration.LineThrough else TextDecoration.None,
            ),
        )
    }
}

@Composable
private fun DoneTodoLine(todo: Todo) {
    val ctx = LocalContext.current
    Row(
        GlanceModifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 9.dp)
            .clickable(actionRunCallback<ToggleGoalAction>(actionParametersOf(GoalIdKey to todo.id))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            WidgetIcons.provider(ctx, R.drawable.ic_check_circle),
            contentDescription = "Done, tap to undo",
            colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
            modifier = GlanceModifier.size(22.dp),
        )
        Spacer(GlanceModifier.width(12.dp))
        Text(
            todo.displayText(revealed = false),
            maxLines = 2,
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 15.sp,
                textDecoration = TextDecoration.LineThrough,
            ),
        )
    }
}

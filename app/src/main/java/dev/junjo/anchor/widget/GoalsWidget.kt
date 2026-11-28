package dev.junjo.anchor.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import android.content.Intent
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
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
import dev.junjo.anchor.clockTime
import dev.junjo.anchor.data.NoteLine
import dev.junjo.anchor.data.Todo
import dev.junjo.anchor.data.TodoStore
import dev.junjo.anchor.data.active
import dev.junjo.anchor.data.doneToday
import dev.junjo.anchor.timer.FocusTimer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The home-screen widget, the main way to see to-dos: always in sight, with no need to remember
 * to open anything. Tap the circle to tick a to-do off; tap a checklist to-do's text to expand
 * and tick its sub-steps right from the home screen; tap + to add one.
 *
 * Class names [GoalsWidgetReceiver], [GoalsWidget] and [ToggleGoalAction] stay as they are so
 * existing pinned home-screen widgets survive app updates without disappearing.
 */
class GoalsWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val todos by TodoStore.todos.collectAsState()
            val timer by FocusTimer.state.collectAsState()
            val expandedIds by expandedTodoIds.collectAsState()
            GlanceTheme { WidgetContent(todos, timer, expandedIds) }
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

class ToggleGoalAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        parameters[GoalIdKey]?.let { TodoStore.toggle(it) }
    }
}

class ToggleExpandTodoAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[GoalIdKey] ?: return
        GoalsWidget.expandedTodoIds.update { set -> if (id in set) set - id else set + id }
        Widgets.refresh(context)
    }
}

class ToggleStepAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[GoalIdKey] ?: return
        val idx = parameters[StepIndexKey] ?: return
        TodoStore.toggleStep(id, idx)
    }
}

/** How many ticked-off to-dos stay visible on the widget, as a small win and an easy undo. */
private const val DONE_SHOWN = 3

private sealed class WidgetRow(val itemId: Long) {
    class Active(val todo: Todo, val expanded: Boolean) : WidgetRow(stableId("todo", todo.id))
    class SubStep(val todoId: String, val index: Int, val item: NoteLine.Item) : WidgetRow(stableId("sub", "$todoId#$index"))
    class Done(val todo: Todo) : WidgetRow(stableId("done", todo.id))
}

private fun stableId(prefix: String, key: String): Long =
    (prefix.hashCode().toLong() shl 32) or (key.hashCode().toLong() and 0xffffffffL)

@Composable
private fun WidgetContent(todos: List<Todo>, timer: FocusTimer.State, expandedIds: Set<String>) {
    val active = todos.active()
    val done = todos.doneToday().take(DONE_SHOWN)
    val rows = buildList {
        active.forEach { todo ->
            val expanded = todo.hasSteps && todo.id in expandedIds
            add(WidgetRow.Active(todo, expanded))
            if (expanded) {
                todo.checklistItems.forEachIndexed { idx, step ->
                    add(WidgetRow.SubStep(todo.id, idx, step))
                }
            }
        }
        done.forEach { add(WidgetRow.Done(it)) }
    }
    // Narrow widgets (like 2×2) move the timer chip onto its own line so the title and + never clip.
    val compact = LocalSize.current.width < 250.dp
    val btnSize = if (compact) 34.dp else 36.dp
    val btnRadius = if (compact) 17.dp else 18.dp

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
                if (active.isEmpty()) "To-do" else "To-do · ${active.size}",
                maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>()),
            )
            if (!compact) TimerChip(timer)
            Spacer(GlanceModifier.width(if (compact) 4.dp else 8.dp))
            val ctx = LocalContext.current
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
                    ImageProvider(R.drawable.ic_note),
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
                    ImageProvider(R.drawable.ic_add),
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

        if (active.isEmpty() && done.isEmpty()) {
            Text(
                "Nothing on your list. Tap + to add something.",
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp),
                modifier = GlanceModifier.padding(vertical = 8.dp),
            )
        } else {
            LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                items(rows, itemId = { it.itemId }) { row ->
                    when (row) {
                        is WidgetRow.Active -> ActiveTodoLine(row.todo, row.expanded)
                        is WidgetRow.SubStep -> SubStepLine(row.todoId, row.index, row.item)
                        is WidgetRow.Done -> DoneTodoLine(row.todo)
                    }
                }
            }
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
private fun ActiveTodoLine(todo: Todo, expanded: Boolean) {
    val progress = todo.stepsProgress
    val textAction = if (todo.hasSteps) {
        actionRunCallback<ToggleExpandTodoAction>(actionParametersOf(GoalIdKey to todo.id))
    } else {
        actionStartActivity<MainActivity>()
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
                ImageProvider(R.drawable.ic_circle),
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
                todo.text,
                maxLines = if (expanded) 4 else 2,
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 15.sp),
            )
            if (progress != null) {
                Text(
                    if (expanded) "$progress done · tap to fold" else "$progress done · tap for steps",
                    maxLines = 1,
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                )
            }
        }
    }
}

@Composable
private fun SubStepLine(todoId: String, index: Int, item: NoteLine.Item) {
    Row(
        GlanceModifier
            .fillMaxWidth()
            .padding(start = 36.dp, top = 2.dp, bottom = 2.dp)
            .clickable(actionRunCallback<ToggleStepAction>(actionParametersOf(GoalIdKey to todoId, StepIndexKey to index))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            ImageProvider(if (item.checked) R.drawable.ic_check_circle else R.drawable.ic_circle),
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
    Row(
        GlanceModifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 9.dp)
            .clickable(actionRunCallback<ToggleGoalAction>(actionParametersOf(GoalIdKey to todo.id))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            ImageProvider(R.drawable.ic_check_circle),
            contentDescription = "Done, tap to undo",
            colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
            modifier = GlanceModifier.size(22.dp),
        )
        Spacer(GlanceModifier.width(12.dp))
        Text(
            todo.text,
            maxLines = 2,
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 15.sp,
                textDecoration = TextDecoration.LineThrough,
            ),
        )
    }
}

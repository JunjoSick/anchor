package dev.junjo.anchor.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.junjo.anchor.R
import dev.junjo.anchor.data.Counter
import dev.junjo.anchor.data.CounterLink
import dev.junjo.anchor.data.CounterStore
import dev.junjo.anchor.data.activeCounters

private enum class CounterDirection(val label: String, val delta: Int) {
    DOWN("Count down (−1)", -1),
    UP("Count up (+1)", 1),
}

/**
 * Create or edit a standalone [Counter] (e.g. medication stock with low-stock threshold,
 * or an upward tally). Keeps everything on one clean scrollable sheet.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CounterSheet(
    initial: Counter?,
    onDismiss: () -> Unit,
    onSaved: (Counter) -> Unit = { onDismiss() },
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var countText by rememberSaveable { mutableStateOf((initial?.count ?: 30).toString()) }
    var unit by rememberSaveable { mutableStateOf(initial?.unit.orEmpty()) }
    var direction by rememberSaveable {
        mutableStateOf(if ((initial?.defaultDelta ?: -1) > 0) CounterDirection.UP else CounterDirection.DOWN)
    }
    var lowAlertOn by rememberSaveable {
        mutableStateOf(if (initial != null) initial.belowThreshold != null else true)
    }
    var thresholdText by rememberSaveable {
        mutableStateOf((initial?.belowThreshold ?: 10).toString())
    }
    var refillText by rememberSaveable {
        mutableStateOf((initial?.refillAmount ?: 30).toString())
    }
    var lowAddTodo by rememberSaveable { mutableStateOf(initial?.lowAddTodo ?: true) }
    var lowAlarm by rememberSaveable { mutableStateOf(initial?.lowAlarm ?: false) }
    var spoiler by rememberSaveable { mutableStateOf(initial?.spoiler ?: false) }

    val parsedCount = countText.toIntOrNull()?.coerceAtLeast(0) ?: 0
    val parsedThreshold = thresholdText.toIntOrNull()?.takeIf { it > 0 }
    val parsedRefill = refillText.toIntOrNull()?.takeIf { it > 0 }
    val isStock = direction == CounterDirection.DOWN
    val canSave = name.isNotBlank() && (!isStock || !lowAlertOn || parsedThreshold != null)

    val fieldColors = TextFieldDefaults.colors(
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
    )

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .imePadding()
                .padding(bottom = 8.dp),
        ) {
            Text(
                if (initial == null) "New counter" else "Edit counter",
                style = MaterialTheme.typography.headlineSmallEmphasized,
            )
            Spacer(Modifier.height(14.dp))
            TextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("e.g. Meds A, Vitamin D, Contact lenses") },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = fieldColors,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            Spacer(Modifier.height(12.dp))

            // Current count: direct keyboard typing + quick -/+ buttons.
            Text("Current count", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalIconButton(
                    onClick = { countText = (parsedCount - 1).coerceAtLeast(0).toString() },
                    enabled = parsedCount > 0,
                    shapes = IconButtonDefaults.shapes(),
                ) { Icon(painterResource(R.drawable.ic_remove), "Decrease count") }
                TextField(
                    value = countText,
                    onValueChange = { raw -> countText = raw.filter { it.isDigit() }.take(6) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.headlineSmallEmphasized.copy(textAlign = TextAlign.Center),
                    shape = RoundedCornerShape(20.dp),
                    colors = fieldColors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                FilledTonalIconButton(
                    onClick = { countText = (parsedCount + 1).toString() },
                    shapes = IconButtonDefaults.shapes(),
                ) { Icon(painterResource(R.drawable.ic_add), "Increase count") }
            }

            Spacer(Modifier.height(10.dp))
            TextField(
                value = unit,
                onValueChange = { unit = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Unit (optional, e.g. pills, doses)") },
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                colors = fieldColors,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
            )

            Spacer(Modifier.height(12.dp))
            Text("Default task change", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            ChoiceRow(CounterDirection.entries, direction, { it.label }) {
                direction = it
                if (it == CounterDirection.UP) lowAlertOn = false
            }

            if (isStock) {
                Spacer(Modifier.height(12.dp))
                Text("Quick refill amount", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                TextField(
                    value = refillText,
                    onValueChange = { raw -> refillText = raw.filter { it.isDigit() }.take(5) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Optional, e.g. 30") },
                    prefix = { Text("+") },
                    singleLine = true,
                    shape = RoundedCornerShape(22.dp),
                    colors = fieldColors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                PickerShortcuts(listOf(14, 28, 30, 60, 90), { "+$it" }) { refillText = it.toString() }

                FormSwitch("Remind when low", lowAlertOn) { lowAlertOn = it }
                if (lowAlertOn) {
                    TextField(
                        value = thresholdText,
                        onValueChange = { raw -> thresholdText = raw.filter { it.isDigit() }.take(5) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Remind when below") },
                        singleLine = true,
                        shape = RoundedCornerShape(22.dp),
                        colors = fieldColors,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    val helper = if (parsedThreshold != null) {
                        val triggerAt = (parsedThreshold - 1).coerceAtLeast(0)
                        "Alerts when $triggerAt or fewer${unit.trim().takeIf { it.isNotEmpty() }?.let { " $it" }.orEmpty()} are left."
                    } else {
                        "Enter a number greater than 0."
                    }
                    Text(
                        helper,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (parsedThreshold != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
                    )
                    PickerShortcuts(listOf(5, 7, 10, 14), { "< $it" }) { thresholdText = it.toString() }

                    FormSwitch("Put “Refill” on my list", lowAddTodo, "Adds a Refill task on Today with a 1-tap refill button.") {
                        lowAddTodo = it
                    }
                    FormSwitch("Ring like an alarm", lowAlarm, "Uses the alarm channel when stock drops below threshold.") {
                        lowAlarm = it
                    }
                }
            }

            FormSwitch("Hide name (private)", spoiler, "Masks this counter's name on the bubble, widget & notifications.") {
                spoiler = it
            }

            if (initial != null) {
                TextButton(onClick = { CounterStore.delete(initial.id); onDismiss() }) {
                    Text("Delete counter", color = MaterialTheme.colorScheme.error)
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text("Cancel") }
            Spacer(Modifier.width(8.dp))
            Button(
                enabled = canSave,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = {
                    val effectiveThreshold = if (isStock && lowAlertOn) parsedThreshold else null
                    val effectiveRefill = if (isStock) parsedRefill else null
                    val saved = if (initial != null) {
                        initial.copy(
                            name = name.trim(),
                            count = parsedCount,
                            unit = unit.trim().takeIf { it.isNotEmpty() },
                            defaultDelta = direction.delta,
                            refillAmount = effectiveRefill,
                            belowThreshold = effectiveThreshold,
                            lowAddTodo = lowAddTodo,
                            lowAlarm = lowAlarm,
                            spoiler = spoiler,
                        )
                    } else {
                        Counter.new(
                            name = name.trim(),
                            count = parsedCount,
                            unit = unit.trim().takeIf { it.isNotEmpty() },
                            defaultDelta = direction.delta,
                            refillAmount = effectiveRefill,
                            belowThreshold = effectiveThreshold,
                            lowAddTodo = lowAddTodo,
                            lowAlarm = lowAlarm,
                            spoiler = spoiler,
                        )
                    }
                    CounterStore.save(saved)
                    onSaved(saved)
                },
            ) { Text("Save") }
        }
    }
}

/**
 * Reusable counter-linking section inside [EditSheet] (for a to-do) and [ReminderSheet] (for a routine).
 * Supports connecting multiple counters to the same task, customizing per-link delta (e.g. -1, -2, +1),
 * optional per-day skipping (on a to-do), and creating a new counter inline without leaving the sheet.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun CounterLinksSection(
    links: List<CounterLink>,
    onLinksChange: (List<CounterLink>) -> Unit,
    allowSkipToday: Boolean = false,
) {
    val view = LocalView.current
    val allCounters by CounterStore.counters.collectAsState()
    val activeCounters = remember(allCounters) { allCounters.activeCounters() }
    val byId = remember(activeCounters) { activeCounters.associateBy { it.id } }
    val validLinks = remember(links, byId) { links.filter { it.counterId in byId } }
    val linkedIds = remember(validLinks) { validLinks.map { it.counterId }.toSet() }
    val available = remember(activeCounters, linkedIds) { activeCounters.filterNot { it.id in linkedIds } }
    var creatingCounter by rememberSaveable { mutableStateOf(false) }

    if (creatingCounter) {
        CounterSheet(
            initial = null,
            onDismiss = { creatingCounter = false },
            onSaved = { created ->
                creatingCounter = false
                if (links.none { it.counterId == created.id }) {
                    onLinksChange(links + CounterLink(counterId = created.id, delta = created.defaultDelta))
                }
            },
        )
    }

    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text("Linked counters", style = MaterialTheme.typography.titleSmall)
        Text(
            if (allowSkipToday) "Updated automatically when ticked done. Tap Skip if you don't need one today."
            else "Updated automatically each time this task is ticked done (you can skip any single one per day).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
        )

        validLinks.forEach { link ->
            val counter = byId[link.counterId] ?: return@forEach
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (link.skipped) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            counter.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (link.skipped) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (link.skipped) "Skipped today · ${counter.countLabel()} left"
                            else "${counter.countLabel()} now",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (counter.isLow && !link.skipped) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (allowSkipToday) {
                        TextButton(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onLinksChange(links.map { if (it.counterId == link.counterId) it.copy(skipped = !it.skipped) else it })
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(if (link.skipped) "Include" else "Skip") }
                    }
                    if (!link.skipped) {
                        IconButton(
                            onClick = {
                                val next = if (link.delta == 1) -1 else (link.delta - 1).coerceAtLeast(-20)
                                onLinksChange(links.map { if (it.counterId == link.counterId) it.copy(delta = next) else it })
                            },
                            modifier = Modifier.size(34.dp),
                            shapes = IconButtonDefaults.shapes(),
                        ) { Icon(painterResource(R.drawable.ic_remove), "Less", modifier = Modifier.size(16.dp)) }
                        Text(
                            counter.deltaLabel(link.delta),
                            style = MaterialTheme.typography.titleSmallEmphasized,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.width(30.dp),
                        )
                        IconButton(
                            onClick = {
                                val next = if (link.delta == -1) 1 else (link.delta + 1).coerceAtMost(20)
                                onLinksChange(links.map { if (it.counterId == link.counterId) it.copy(delta = next) else it })
                            },
                            modifier = Modifier.size(34.dp),
                            shapes = IconButtonDefaults.shapes(),
                        ) { Icon(painterResource(R.drawable.ic_add), "More", modifier = Modifier.size(16.dp)) }
                    }
                    IconButton(
                        onClick = { onLinksChange(links.filterNot { it.counterId == link.counterId }) },
                        modifier = Modifier.size(34.dp),
                        shapes = IconButtonDefaults.shapes(),
                    ) { Icon(painterResource(R.drawable.ic_close), "Unlink counter", modifier = Modifier.size(16.dp)) }
                }
            }
        }

        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            available.forEach { c ->
                AssistChip(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onLinksChange(links + CounterLink(counterId = c.id, delta = c.defaultDelta))
                    },
                    label = { Text("+ ${c.name} (${c.count})") },
                )
            }
            AssistChip(
                onClick = { creatingCounter = true },
                leadingIcon = { Icon(painterResource(R.drawable.ic_add), null, modifier = Modifier.size(16.dp)) },
                label = { Text("New counter") },
            )
        }
    }
}

/** One standalone Counter row shared by Home's Counters section and Schedule -> Routines. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CounterRowCard(
    counter: Counter,
    shape: Shape,
    modifier: Modifier = Modifier,
    onEdit: () -> Unit,
    onAdjust: (Int) -> Unit,
    onRefill: () -> Unit,
) {
    val view = LocalView.current
    val low = counter.isLow
    Surface(
        shape = shape,
        color = if (low) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onEdit)
                .padding(start = 18.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    counter.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = buildString {
                    append(counter.countLabel())
                    if (counter.belowThreshold != null) {
                        if (counter.count <= 0) append(" · out of stock")
                        else if (low) append(" · low (< ${counter.belowThreshold})")
                    }
                }
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (low && counter.refillAmount != null) {
                FilledTonalButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        onRefill()
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.heightIn(min = 38.dp),
                ) { Text("+${counter.refillAmount}") }
                Spacer(Modifier.width(6.dp))
            }
            FilledTonalIconButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onAdjust(-1)
                },
                enabled = counter.count > 0,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.size(40.dp),
            ) { Icon(painterResource(R.drawable.ic_remove), "Decrease ${counter.name}", modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(4.dp))
            FilledTonalIconButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onAdjust(1)
                },
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.size(40.dp),
            ) { Icon(painterResource(R.drawable.ic_add), "Increase ${counter.name}", modifier = Modifier.size(18.dp)) }
        }
    }
}

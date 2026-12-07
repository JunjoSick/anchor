package dev.junjo.anchor.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.junjo.anchor.R
import dev.junjo.anchor.data.Checklist
import dev.junjo.anchor.data.NoteLine

/** One tonal action button inside [EditSheet] (e.g. Put first, Remind me…, In&Out). */
class SheetAction(val label: String, val onClick: (text: String, steps: String?) -> Unit)

/**
 * Reusable inline checklist sub-step editor shared by [EditSheet] (for to-dos) and [ReminderSheet]
 * (for reusable routines). Keeps ticked items drop-to-bottom when [interactiveChecks] is true.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StepsEditor(
    steps: String,
    onStepsChange: (String) -> Unit,
    pendingItem: String,
    onPendingItemChange: (String) -> Unit,
    interactiveChecks: Boolean = true,
) {
    val view = LocalView.current
    val lines = remember(steps) { Checklist.parse(steps) }
    val hasTicked = interactiveChecks && lines.any { it is NoteLine.Item && it.checked }

    fun commitPending() {
        if (pendingItem.isBlank()) return
        onStepsChange(Checklist.format(Checklist.addItem(lines, pendingItem)))
        onPendingItemChange("")
    }

    Column(Modifier.fillMaxWidth()) {
        lines.forEachIndexed { idx, line ->
            val item = when (line) {
                is NoteLine.Item -> line
                is NoteLine.Plain -> NoteLine.Item(line.text, checked = false)
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (interactiveChecks) {
                    Checkbox(
                        checked = item.checked,
                        onCheckedChange = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onStepsChange(Checklist.format(Checklist.toggle(lines, idx)))
                        },
                    )
                } else {
                    Icon(
                        painterResource(R.drawable.ic_circle),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 10.dp, end = 12.dp).size(18.dp),
                    )
                }
                BasicTextField(
                    value = item.text,
                    onValueChange = { updated ->
                        val copy = lines.toMutableList()
                        copy[idx] = item.copy(text = updated.replace('\n', ' '))
                        onStepsChange(Checklist.formatEditing(copy))
                    },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = if (interactiveChecks && item.checked) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.onSurface,
                        textDecoration = if (interactiveChecks && item.checked) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                )
                IconButton(
                    onClick = {
                        val copy = lines.toMutableList().apply { removeAt(idx) }
                        onStepsChange(Checklist.formatEditing(copy))
                    },
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        contentDescription = "Remove step",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        TextField(
            value = pendingItem,
            onValueChange = onPendingItemChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Add step") },
            singleLine = true,
            shape = RoundedCornerShape(24.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { commitPending() }),
            trailingIcon = {
                if (pendingItem.isNotBlank()) {
                    IconButton(onClick = ::commitPending, shapes = IconButtonDefaults.shapes()) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = "Add step")
                    }
                }
            },
        )

        if (hasTicked) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = { onStepsChange(Checklist.format(Checklist.clearTicked(lines))) },
                    shapes = ButtonDefaults.shapes(),
                ) { Text("Clear ticked") }
            }
        }
    }
}

/**
 * One sheet for changing a to-do: the title, optional inline checklist steps, Delete, contextual
 * actions, and Done. Closing it any way keeps the edit, so there is no Save to forget.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun EditSheet(
    initial: String,
    multiLine: Boolean,
    otherLabel: String,
    onOther: (text: String, steps: String?) -> Unit,
    onDelete: () -> Unit,
    onClose: (text: String, steps: String?) -> Unit,
    initialSteps: String? = null,
    allowSteps: Boolean = false,
    initialSpoiler: Boolean = false,
    allowSpoiler: Boolean = false,
    onSpoilerChange: ((Boolean) -> Unit)? = null,
    extraActions: List<SheetAction> = emptyList(),
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    var stepsOn by rememberSaveable { mutableStateOf(!initialSteps.isNullOrBlank()) }
    var steps by rememberSaveable { mutableStateOf(initialSteps.orEmpty()) }
    var pendingStep by rememberSaveable { mutableStateOf("") }
    var spoiler by rememberSaveable { mutableStateOf(initialSpoiler) }

    fun resolvedSteps(): String? {
        if (!allowSteps || !stepsOn) return null
        val lines = Checklist.parse(steps)
        val combined = if (pendingStep.isNotBlank()) Checklist.addItem(lines, pendingStep) else lines
        return Checklist.normalizeSteps(Checklist.format(combined))
    }

    ModalBottomSheet(
        onDismissRequest = { onClose(text, resolvedSteps()) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 16.dp),
        ) {
            TextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = !multiLine,
                minLines = if (multiLine) 3 else 1,
                maxLines = if (multiLine) 14 else 2,
                shape = RoundedCornerShape(24.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = if (multiLine || stepsOn) ImeAction.Default else ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { onClose(text, resolvedSteps()) }),
            )

            if (allowSteps) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { stepsOn = !stepsOn }
                        .padding(top = 10.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Checklist steps", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = stepsOn, onCheckedChange = { stepsOn = it })
                }
                if (stepsOn) {
                    StepsEditor(
                        steps = steps,
                        onStepsChange = { steps = it },
                        pendingItem = pendingStep,
                        onPendingItemChange = { pendingStep = it },
                        interactiveChecks = true,
                    )
                }
            }

            if (allowSpoiler) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            spoiler = !spoiler
                            onSpoilerChange?.invoke(spoiler)
                        }
                        .padding(top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Hide (private)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Masks on bubble, widget & lock screen. Or wrap words in ||secret||.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = spoiler,
                        onCheckedChange = {
                            spoiler = it
                            onSpoilerChange?.invoke(it)
                        },
                    )
                }
            }

            if (extraActions.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    extraActions.forEach { action ->
                        FilledTonalButton(
                            onClick = { action.onClick(text, resolvedSteps()) },
                            enabled = text.isNotBlank(),
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(action.label) }
                    }
                    FilledTonalButton(
                        onClick = { onOther(text, resolvedSteps()) },
                        enabled = text.isNotBlank(),
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(otherLabel) }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDelete, shapes = ButtonDefaults.shapes()) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = { onClose(text, resolvedSteps()) }, shapes = ButtonDefaults.shapes()) { Text("Done") }
                }
            } else {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDelete, shapes = ButtonDefaults.shapes()) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.weight(1f))
                    FilledTonalButton(
                        onClick = { onOther(text, resolvedSteps()) },
                        enabled = text.isNotBlank(),
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(otherLabel) }
                    Spacer(Modifier.size(8.dp))
                    Button(onClick = { onClose(text, resolvedSteps()) }, shapes = ButtonDefaults.shapes()) { Text("Done") }
                }
            }
        }
    }
}

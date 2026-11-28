package dev.junjo.anchor.anchor

import android.graphics.BitmapFactory
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.junjo.anchor.R
import dev.junjo.anchor.trip.flashThreeTimes
import dev.junjo.anchor.ui.rememberNow
import kotlinx.coroutines.delay

/**
 * Floating pill while an Anchor is active:
 * - ON_APP: calm badge (0 recompositions/min).
 * - AWAY: warm breadcrumb counting up whole minutes (1 recomposition/min) + 1-tap ↩ return button.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AnchorPill(
    state: AnchorState,
    flashSerial: Int,
    touch: Modifier,
    onReturn: () -> Unit,
) {
    val top = state.top ?: return
    val view = LocalView.current
    val away = state.phase != AnchorPhase.ON_APP
    // Whole-minute cadence while away; completely paused while inside the anchored app.
    val now = rememberNow(active = away, periodMs = 60_000L)
    val awayLabel = if (away) AnchorPolicy.formatAwayMinutes(top.leftAt ?: top.createdAt, now) else ""

    val flash = remember { Animatable(0f) }
    var seenFlash by remember { mutableIntStateOf(flashSerial) }
    LaunchedEffect(flashSerial) {
        if (flashSerial != seenFlash) {
            seenFlash = flashSerial
            flash.snapTo(0f)
            flash.flashThreeTimes()
        }
    }

    val baseBg = if (away) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer
    val baseFg = if (away) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer

    Surface(
        shape = RoundedCornerShape(50),
        color = lerp(baseBg, MaterialTheme.colorScheme.error, flash.value),
        contentColor = lerp(baseFg, MaterialTheme.colorScheme.onError, flash.value),
        shadowElevation = 6.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                touch.padding(start = 12.dp, end = if (away) 4.dp else 14.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(R.drawable.ic_anchor),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    top.displayTitle,
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 155.dp),
                )
                if (awayLabel.isNotEmpty()) {
                    Text(
                        " · $awayLabel",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
                if (state.depth > 1) {
                    Text(
                        " +${state.depth - 1}",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
            if (away) {
                IconButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        onReturn()
                    },
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.padding(end = 2.dp).size(38.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_return),
                        contentDescription = "Back to ${top.label}",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/** 3.5-second non-blocking floating toast right after 1-tap Anchor capture. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AnchorToastBar(
    toast: AnchorToast,
    onAddNote: (anchorId: String) -> Unit,
    onSwitchTarget: (anchorId: String, pkg: String, label: String) -> Unit,
    onUndo: (anchorId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(toast.id) {
        delay(4_000L)
        onDismiss()
    }
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
        modifier = Modifier.widthIn(max = 310.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(toast.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!toast.subtitle.isNullOrBlank()) {
                Text(
                    toast.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.8f),
                )
            }
            Row(
                Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val pad = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                TextButton(onClick = { onAddNote(toast.anchorId) }, contentPadding = pad, shapes = ButtonDefaults.shapes()) {
                    Text("Note", color = MaterialTheme.colorScheme.inversePrimary)
                }
                if (toast.altPackage != null && toast.altLabel != null) {
                    TextButton(
                        onClick = { onSwitchTarget(toast.anchorId, toast.altPackage, toast.altLabel) },
                        contentPadding = pad,
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(toast.altLabel, color = MaterialTheme.colorScheme.inversePrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(onClick = { onUndo(toast.anchorId) }, contentPadding = pad, shapes = ButtonDefaults.shapes()) {
                    Text("Undo", color = MaterialTheme.colorScheme.inversePrimary)
                }
            }
        }
    }
}

/** Compact overlay menu opened by tapping the Anchor pill. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AnchorMenu(
    state: AnchorState,
    drag: Modifier,
    onReturn: () -> Unit,
    onDone: () -> Unit,
    onAddNote: (String) -> Unit,
    onMoveToTodo: () -> Unit,
    onAnchorNew: () -> Unit,
    onShowTodos: () -> Unit,
    onDropAll: () -> Unit,
) {
    val top = state.top ?: return
    val view = LocalView.current
    val now = rememberNow(active = state.phase != AnchorPhase.ON_APP, periodMs = 60_000L)
    val awayLabel = if (state.phase != AnchorPhase.ON_APP) AnchorPolicy.formatAwayMinutes(top.leftAt ?: top.createdAt, now) else "here"

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp,
        modifier = Modifier.width(292.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                drag.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(R.drawable.ic_anchor),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        top.label,
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!top.note.isNullOrBlank()) {
                        Text(
                            top.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(awayLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }

            if (top.isImageUri && !top.uri.isNullOrBlank()) {
                AnchorThumbnail(top.uri, Modifier.fillMaxWidth().height(110.dp))
            }

            if (state.stack.size > 1) {
                Text(
                    state.stack.joinToString(" → ") { it.label },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            Button(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    onReturn()
                },
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(painterResource(R.drawable.ic_return), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (top.packageName != null || !top.uri.isNullOrBlank()) "Back to ${top.label}" else "Done",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        onDone()
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f),
                ) { Text("✓ Done", maxLines = 1) }
                FilledTonalButton(
                    onClick = { onAddNote(top.id) },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f),
                ) { Text(if (top.note.isNullOrBlank()) "+ Note" else "Edit note", maxLines = 1) }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onMoveToTodo,
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f),
                ) { Text("To-do", maxLines = 1) }
                TextButton(
                    onClick = onAnchorNew,
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f),
                ) { Text("+ Layer", maxLines = 1) }
                TextButton(
                    onClick = onShowTodos,
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f),
                ) { Text("List", maxLines = 1) }
                if (state.depth > 1) {
                    TextButton(
                        onClick = onDropAll,
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        shapes = ButtonDefaults.shapes(),
                    ) { Text("Clear", color = MaterialTheme.colorScheme.error, maxLines = 1) }
                }
            }
        }
    }
}

/**
 * Full-screen Back-blocking STOP wall for Unified Anchor:
 * - Depth-3 warning ("3 layers deep — finish or park the oldest")
 * - Anti-Chain-Hop drift stop ("You left Kindle · hopped WhatsApp → Instagram")
 * - Long-time-away triage ("Still going back to Kindle?")
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AnchorStopCard(
    state: AnchorState,
    onReturn: () -> Unit,
    onAnchorDetour: () -> Unit,
    onInAndOut: () -> Unit,
    onStay: () -> Unit,
    onMoveOldestToTodo: () -> Unit,
    onAckDepth: () -> Unit,
    onMoveToTodo: () -> Unit,
    onDrop: () -> Unit,
) {
    val top = state.top ?: return
    val view = LocalView.current
    val now = rememberNow(active = true, periodMs = 60_000L)
    val flash = remember { Animatable(0f) }
    LaunchedEffect(state.driftAt, state.depthWarning, state.longAwayPrompt) {
        flash.snapTo(0f)
        flash.flashThreeTimes()
    }

    val cardBg = lerp(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.error, flash.value)
    val cardFg = lerp(MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.onError, flash.value)
    val big = Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.LargeContainerHeight)
    val bigPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.LargeContainerHeight)
    val medium = Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.MediumContainerHeight)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.88f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .safeDrawingPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = cardBg,
            contentColor = cardFg,
            shadowElevation = 12.dp,
            modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
        ) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when {
                    state.depthWarning -> {
                        val oldest = state.stack.first()
                        Text(
                            "${state.depth} layers deep",
                            style = MaterialTheme.typography.titleMedium,
                            color = cardFg.copy(alpha = 0.82f),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            state.stack.joinToString(" → ") { it.label },
                            style = MaterialTheme.typography.headlineSmallEmphasized,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Juggling 3 nested interruptions drains working memory fast. Park the oldest on To-do or go back?",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cardFg.copy(alpha = 0.82f),
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(24.dp))
                        Button(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                onMoveOldestToTodo()
                            },
                            shapes = ButtonDefaults.shapes(),
                            modifier = big,
                            contentPadding = bigPadding,
                        ) {
                            Text("Park “${oldest.label}” on To-do", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(12.dp))
                        FilledTonalButton(
                            onClick = onAckDepth,
                            shapes = ButtonDefaults.shapes(),
                            modifier = medium,
                        ) { Text("Keep all ${state.depth} for now") }
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onReturn, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) {
                            Text("↩ Back to ${top.label}")
                        }
                    }

                    state.longAwayPrompt -> {
                        val awayText = AnchorPolicy.formatAwayMinutes(top.leftAt ?: top.createdAt, now)
                        Text(
                            "Still going back to:",
                            style = MaterialTheme.typography.titleMedium,
                            color = cardFg.copy(alpha = 0.78f),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            top.displayTitle,
                            style = MaterialTheme.typography.headlineMediumEmphasized,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Anchored $awayText ago",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cardFg.copy(alpha = 0.78f),
                        )
                        if (top.isImageUri && !top.uri.isNullOrBlank()) {
                            Spacer(Modifier.height(14.dp))
                            AnchorThumbnail(top.uri, Modifier.fillMaxWidth().height(150.dp))
                        }
                        Spacer(Modifier.height(24.dp))
                        Button(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                onReturn()
                            },
                            shapes = ButtonDefaults.shapes(),
                            modifier = big,
                            contentPadding = bigPadding,
                        ) {
                            Text("↩ Back to ${top.label}", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(12.dp))
                        FilledTonalButton(onClick = onMoveToTodo, shapes = ButtonDefaults.shapes(), modifier = medium) {
                            Text("Move to To-do")
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onStay, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) {
                                Text("Keep (+20m)")
                            }
                            TextButton(onClick = onDrop, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) {
                                Text("Drop", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    else -> {
                        // Chain-hop DRIFT_STOP (App A -> App B -> App C) or no-usage fallback stop.
                        val awayText = AnchorPolicy.formatAwayMinutes(top.leftAt ?: top.createdAt, now)
                        val hopNote = if (top.detourLabel != null && top.lastDriftLabel != null) {
                            "Away $awayText · hopped ${top.detourLabel} → ${top.lastDriftLabel}"
                        } else {
                            "Away $awayText"
                        }
                        Text(
                            "You anchored:",
                            style = MaterialTheme.typography.titleMedium,
                            color = cardFg.copy(alpha = 0.78f),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            top.displayTitle,
                            style = MaterialTheme.typography.headlineMediumEmphasized,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            hopNote,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cardFg.copy(alpha = 0.82f),
                            textAlign = TextAlign.Center,
                        )
                        if (top.isImageUri && !top.uri.isNullOrBlank()) {
                            Spacer(Modifier.height(14.dp))
                            AnchorThumbnail(top.uri, Modifier.fillMaxWidth().height(150.dp))
                        }
                        Spacer(Modifier.height(24.dp))
                        Button(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                onReturn()
                            },
                            shapes = ButtonDefaults.shapes(),
                            modifier = big,
                            contentPadding = bigPadding,
                        ) {
                            Text("↩ Back to ${top.label}", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (top.detourPackage != null && top.detourLabel != null) {
                            Spacer(Modifier.height(12.dp))
                            FilledTonalButton(
                                onClick = onAnchorDetour,
                                shapes = ButtonDefaults.shapes(),
                                modifier = medium,
                            ) {
                                Text("Anchor ${top.detourLabel} too", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = onInAndOut,
                            shapes = ButtonDefaults.shapes(),
                            modifier = medium,
                        ) { Text("2 min In&Out detour") }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = onStay, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) {
                                Text("Stay here", maxLines = 1)
                            }
                            TextButton(onClick = onMoveToTodo, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) {
                                Text("To-do", maxLines = 1)
                            }
                            TextButton(onClick = onDrop, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) {
                                Text("Drop", color = MaterialTheme.colorScheme.error, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AnchorThumbnail(path: String, modifier: Modifier = Modifier) {
    val bmp = remember(path) { runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull() }
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = "Saved screenshot",
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(RoundedCornerShape(18.dp)),
        )
    }
}

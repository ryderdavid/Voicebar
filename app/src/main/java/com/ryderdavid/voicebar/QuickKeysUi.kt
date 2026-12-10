package com.ryderdavid.voicebar

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

/**
 * voicebar-55y: the voice bar's shortcut row settings: on or off, and which keys in which order.
 * voicebar-cjht: the chosen keys are a list you drag to reorder (by the handle, or a long press
 * anywhere on a key); the others are chips that add themselves.
 */
@Composable
fun QuickKeyRows(): List<@Composable () -> Unit> {
    val context = LocalContext.current
    val prefs = remember { Prefs.get(context) }
    var on by remember { mutableStateOf(prefs.getBoolean(Prefs.QUICK_ROW, Prefs.DEFAULT_QUICK_ROW)) }
    var chosen by remember { mutableStateOf(QuickKey.parse(prefs.getString(Prefs.QUICK_KEYS, null))) }
    fun save(keys: List<QuickKey>) { chosen = keys; prefs.edit { putString(Prefs.QUICK_KEYS, QuickKey.save(keys)) } }
    return listOf(
        {
            SwitchRow(stringResource(R.string.quick_row), stringResource(R.string.quick_row_summary), on) { v ->
                on = v; prefs.edit { putBoolean(Prefs.QUICK_ROW, v) }
            }
        },
        { QuickKeyOrder(chosen, enabled = on, onChange = ::save) },
        { QuickKeyAdd(QuickKey.entries.filter { it !in chosen }, full = chosen.size >= QuickKey.MAX, enabled = on) { save(chosen + it) } },
    )
}

private val ROW_DP = 56.dp

/** The chosen keys in their order: drag one up or down to move it, ✕ takes it off the row. */
@Composable
private fun QuickKeyOrder(keys: List<QuickKey>, enabled: Boolean, onChange: (List<QuickKey>) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val rowPx = with(LocalDensity.current) { ROW_DP.toPx() }
    var dragging by remember { mutableIntStateOf(-1) }
    var offset by remember { mutableFloatStateOf(0f) }
    // the list as it is mid-drag; saved when the finger lifts
    var live by remember(keys) { mutableStateOf(keys) }
    fun move(from: Int, to: Int) { live = live.toMutableList().apply { add(to, removeAt(from)) } }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).alpha(if (enabled) 1f else 0.45f)) {
        Text(stringResource(R.string.quick_keys_title) + " · " + stringResource(R.string.quick_keys_count, live.size, QuickKey.MAX),
            style = MaterialTheme.typography.bodyLarge, color = cs.onSurface, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        live.forEachIndexed { i, k ->
            val drag = Modifier.pointerInput(enabled, live) {
                if (!enabled) return@pointerInput
                detectDragGesturesAfterLongPress(
                    onDragStart = { dragging = i; offset = 0f },
                    onDragEnd = { dragging = -1; offset = 0f; onChange(live) },
                    onDragCancel = { dragging = -1; offset = 0f; live = keys },
                ) { change, amount ->
                    change.consume()
                    offset += amount.y
                    val at = dragging
                    if (offset > rowPx / 2 && at < live.lastIndex) { move(at, at + 1); dragging = at + 1; offset -= rowPx }
                    else if (offset < -rowPx / 2 && at > 0) { move(at, at - 1); dragging = at - 1; offset += rowPx }
                }
            }
            val handle = Modifier.pointerInput(enabled, live) {
                if (!enabled) return@pointerInput
                detectVerticalDragGestures(
                    onDragStart = { dragging = i; offset = 0f },
                    onDragEnd = { dragging = -1; offset = 0f; onChange(live) },
                    onDragCancel = { dragging = -1; offset = 0f; live = keys },
                ) { change, dy ->
                    change.consume()
                    offset += dy
                    val at = dragging
                    if (offset > rowPx / 2 && at < live.lastIndex) { move(at, at + 1); dragging = at + 1; offset -= rowPx }
                    else if (offset < -rowPx / 2 && at > 0) { move(at, at - 1); dragging = at - 1; offset += rowPx }
                }
            }
            val lifted = i == dragging
            // picked up and put down on a spring, not a snap
            val lift by androidx.compose.animation.core.animateFloatAsState(if (lifted) 1f else 0f, ExpressiveMotion.fastSpatial(), label = "lift")
            val tint by androidx.compose.animation.animateColorAsState(if (lifted) cs.secondaryContainer else cs.secondaryContainer.copy(alpha = 0f), ExpressiveMotion.effects(), label = "tint")
            val up = stringResource(R.string.quick_move_up, stringResource(k.label))
            val down = stringResource(R.string.quick_move_down, stringResource(k.label))
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = tint,
                shadowElevation = (6f * lift.coerceIn(0f, 1f)).dp,
                modifier = Modifier.fillMaxWidth().height(ROW_DP).padding(horizontal = 8.dp)
                    .graphicsLayer { translationY = if (lifted) offset else 0f; scaleX = 1f + 0.03f * lift; scaleY = 1f + 0.03f * lift }
                    .then(drag)
                    // the same moves without dragging, for a screen reader
                    .semantics {
                        customActions = listOfNotNull(
                            if (i > 0) CustomAccessibilityAction(up) { move(i, i - 1); onChange(live); true } else null,
                            if (i < live.lastIndex) CustomAccessibilityAction(down) { move(i, i + 1); onChange(live); true } else null,
                        )
                    },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp)) {
                    Box(handle.size(40.dp), contentAlignment = Alignment.Center) {
                        Icon(FluentIcons.DragHandle, null, tint = cs.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(4.dp))
                    QuickGlyph(k, cs.onSurface.toArgb())
                    Spacer(Modifier.width(16.dp))
                    Text(stringResource(k.label), style = MaterialTheme.typography.bodyLarge, color = cs.onSurface, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onChange(live - k) }, enabled = enabled) {
                        Icon(FluentIcons.Close, stringResource(R.string.quick_remove, stringResource(k.label)), tint = cs.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** The keys not on the row, as chips: tap one to add it at the end (none while the row is full). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickKeyAdd(rest: List<QuickKey>, full: Boolean, enabled: Boolean, onAdd: (QuickKey) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(16.dp).alpha(if (enabled) 1f else 0.45f)) {
        Text(stringResource(if (full) R.string.quick_add_full else R.string.quick_add), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        if (rest.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (k in rest) AssistChip(
                    onClick = { onAdd(k) },
                    enabled = enabled && !full,
                    label = { Text(stringResource(k.label)) },
                    leadingIcon = { Icon(FluentIcons.Add, null, Modifier.size(18.dp)) },
                )
            }
        }
    }
}

/** A shortcut key's own glyph, as the bar draws it. */
@Composable
private fun QuickGlyph(key: QuickKey, ink: Int) {
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    Canvas(Modifier.size(24.dp)) {
        paint.color = ink
        drawIntoCanvas { Icons.draw(it.nativeCanvas, key.glyph, center.x, center.y, size.minDimension, paint) }
    }
}


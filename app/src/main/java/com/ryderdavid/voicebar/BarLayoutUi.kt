package com.ryderdavid.voicebar

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs

private val LAYOUT_ROW_DP = 104.dp
private val WIDTH_LABELS = listOf(R.string.bar_layout_slim, R.string.bar_layout_regular, R.string.bar_layout_wide, R.string.bar_layout_widest)

/**
 * voicebar-h1rk: the docked bar's row, laid out by hand: drag a button by its handle to move it,
 * pick how wide it is, take an own key off (✕) or put it back (the chips underneath).
 * [name] and [icon] say what each place holds now (an own key is whatever it was set to).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BarLayoutEditor(
    layout: List<BarLayout.Entry>,
    name: @Composable (BarLayout.Slot) -> String,
    icon: (BarLayout.Slot) -> ImageVector,
    onChange: (List<BarLayout.Entry>) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val rowPx = with(LocalDensity.current) { LAYOUT_ROW_DP.toPx() }
    var dragging by remember { mutableIntStateOf(-1) }
    var offset by remember { mutableFloatStateOf(0f) }
    var live by remember(layout) { mutableStateOf(layout) }
    fun move(from: Int, to: Int) { live = BarLayout.move(live, from, to) }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(stringResource(R.string.bar_layout_hint), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        live.forEachIndexed { i, e ->
            val label = name(e.slot)
            val handle = Modifier.pointerInput(live) {
                detectVerticalDragGestures(
                    onDragStart = { dragging = i; offset = 0f },
                    onDragEnd = { dragging = -1; offset = 0f; onChange(live) },
                    onDragCancel = { dragging = -1; offset = 0f; live = layout },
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
            val up = stringResource(R.string.quick_move_up, label)
            val down = stringResource(R.string.quick_move_down, label)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = tint,
                shadowElevation = (6f * lift.coerceIn(0f, 1f)).dp,
                modifier = Modifier.fillMaxWidth().height(LAYOUT_ROW_DP).padding(horizontal = 8.dp)
                    .graphicsLayer { translationY = if (lifted) offset else 0f; scaleX = 1f + 0.03f * lift; scaleY = 1f + 0.03f * lift }
                    .semantics {
                        customActions = listOfNotNull(
                            if (i > 0) CustomAccessibilityAction(up) { move(i, i - 1); onChange(live); true } else null,
                            if (i < live.lastIndex) CustomAccessibilityAction(down) { move(i, i + 1); onChange(live); true } else null,
                        )
                    },
            ) {
                Column(Modifier.padding(start = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp)) {
                        Box(handle.size(40.dp), contentAlignment = Alignment.Center) { Icon(FluentIcons.DragHandle, null, tint = cs.onSurfaceVariant) }
                        Spacer(Modifier.width(4.dp))
                        Icon(icon(e.slot), null, tint = cs.onSurface, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(16.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface, modifier = Modifier.weight(1f))
                        if (!e.slot.required) IconButton(onClick = { onChange(BarLayout.remove(live, e.slot)) }) {
                            Icon(FluentIcons.Close, stringResource(R.string.quick_remove, label), tint = cs.onSurfaceVariant)
                        }
                    }
                    // how wide: the nearest of the four sizes is the chosen one
                    val chosen = BarLayout.WIDTHS.indices.minByOrNull { abs(BarLayout.WIDTHS[it] - e.weight) } ?: 1
                    Row(Modifier.padding(start = 44.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((n, w) in BarLayout.WIDTHS.withIndex()) FilterChip(
                            selected = n == chosen,
                            onClick = { onChange(BarLayout.resize(live, e.slot, w)) },
                            label = { Text(stringResource(WIDTH_LABELS[n]), style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
            }
        }
        val off = BarLayout.Slot.entries.filter { s -> live.none { it.slot == s } }
        if (off.isNotEmpty() || !BarLayout.isDefault(live)) {
            FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
                for (s in off) AssistChip(
                    onClick = { onChange(BarLayout.add(live, s)) },
                    label = { Text(name(s)) },
                    leadingIcon = { Icon(FluentIcons.Add, null, Modifier.size(18.dp)) },
                )
                if (!BarLayout.isDefault(live)) TextButton(onClick = { onChange(BarLayout.DEFAULT) }) { Text(stringResource(R.string.bar_layout_reset)) }
            }
        }
    }
}

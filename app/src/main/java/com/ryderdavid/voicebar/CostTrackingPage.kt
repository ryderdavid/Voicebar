package com.ryderdavid.voicebar

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.ryderdavid.voicebar.voice.PerfLog
import com.ryderdavid.voicebar.voice.LiveSpeech
import com.ryderdavid.voicebar.voice.Pricing
import com.ryderdavid.voicebar.voice.UsageLog
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class SpendRange(val hours: Int, val label: Int) {
    DAY(24, R.string.usage_day), WEEK(7 * 24, R.string.usage_week), MONTH(30 * 24, R.string.usage_month),
}

@Composable
internal fun CostTrackingPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val log = remember(context) { UsageLog.of(context) }
    var history by remember(log) { mutableStateOf(log.recent(UsageLog.KEEP_HOURS)) }
    LifecycleResumeEffect(log) {
        history = log.recent(UsageLog.KEEP_HOURS)
        onPauseOrDispose { }
    }
    val perfLog = remember(context) { PerfLog.of(context) }
    var perfStats by remember(perfLog) { mutableStateOf(perfLog.stats()) }
    LifecycleResumeEffect(perfLog) {
        perfStats = perfLog.stats()
        onPauseOrDispose { }
    }
    var confirmClearPerf by rememberSaveable { mutableStateOf(false) }
    var range by rememberSaveable { mutableStateOf(SpendRange.WEEK) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    val hourly = range == SpendRange.DAY
    val hours = remember(history, range) { history.takeLast(range.hours) }
    val buckets = remember(hours, zone, hourly) {
        if (hourly) hours else hours.groupBy { it.start.atZone(zone).toLocalDate() }.values.map { day ->
            UsageLog.Hour(day.first().start, day.fold(UsageLog.Totals()) { sum, hour -> sum + hour.totals })
        }
    }
    val total = remember(buckets) { buckets.fold(UsageLog.Totals()) { sum, bucket -> sum + bucket.totals } }
    val tokens = total.inputTokens + total.outputTokens
    val cs = MaterialTheme.colorScheme
    val speechColor = cs.primary
    val modelColor = cs.tertiary

    SettingsPage(stringResource(R.string.page_cost_tracking), onBack) {
        item {
            Surface(shape = RoundedCornerShape(24.dp), color = rowColor(), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SpendRange.entries.forEachIndexed { index, option ->
                            SegmentedButton(
                                selected = range == option,
                                onClick = { range = option },
                                shape = SegmentedButtonDefaults.itemShape(index, SpendRange.entries.size),
                                icon = {},
                                label = { Text(stringResource(option.label)) },
                            )
                        }
                    }
                    Column {
                        Text(stringResource(R.string.usage_estimate), style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant)
                        Text(UsageLog.formatUsd(total.totalUsd), style = MaterialTheme.typography.displaySmall)
                    }
                    if (total.totalUsd > 0.0) {
                        SpendChart(buckets, hourly, zone, speechColor, modelColor)
                    } else {
                        Text(
                            stringResource(if (total.unpricedTokens > 0) R.string.usage_no_priced_spend else R.string.usage_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(24.dp), color = rowColor(), modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.usage_breakdown), style = MaterialTheme.typography.titleMedium)
                    if (total.totalUsd > 0) {
                        val speechShare = (total.scribeUsd / total.totalUsd).toFloat()
                        Row(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)) {
                            if (speechShare > 0f) Box(Modifier.weight(speechShare).fillMaxHeight().background(speechColor))
                            if (speechShare < 1f) Box(Modifier.weight(1f - speechShare).fillMaxHeight().background(modelColor))
                        }
                    }
                    SpendCategory(
                        speechColor, stringResource(R.string.usage_speech),
                        stringResource(R.string.usage_speech_detail, UsageLog.formatAudio(total.audioMs)), total.scribeUsd,
                    )
                    SpendCategory(
                        modelColor, stringResource(R.string.usage_models),
                        stringResource(R.string.usage_tokens, UsageLog.formatTokens(tokens)), total.claudeUsd,
                    )
                    if (total.unpricedTokens > 0) {
                        Text(
                            stringResource(R.string.usage_unpriced, UsageLog.formatTokens(total.unpricedTokens)),
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        group(R.string.usage_rates, listOf<@Composable () -> Unit>({
            SettingRow(stringResource(R.string.usage_scribe_name), stringResource(R.string.usage_audio_rate, Pricing.SCRIBE_REALTIME_PER_HOUR))
        }, {
            SettingRow(stringResource(R.string.usage_gemini_transcribe_name), stringResource(R.string.usage_audio_rate, Pricing.GEMINI_TRANSCRIBE_PER_HOUR))
        }) + LiveSpeech.entries.map { engine ->
            val row: @Composable () -> Unit = {
                val format = if (engine == LiveSpeech.FISH) R.string.usage_session_rate else R.string.usage_audio_rate
                SettingRow(engine.title, stringResource(format, engine.hourly(System.currentTimeMillis())))
            }
            row
        } + CleanupModels.IDS.mapNotNull { model ->
            val rate = Pricing.claude(model) ?: return@mapNotNull null
            val row: @Composable () -> Unit = {
                SettingRow(CleanupModels.label(context, model), stringResource(R.string.model_price, rate.input, rate.output))
            }
            row
        }, footnote = R.string.usage_footnote)
        group(R.string.perf_title, if (perfStats.isEmpty()) listOf<@Composable () -> Unit>({
            SettingRow(stringResource(R.string.perf_none))
        }) else perfStats.map { p ->
            val row: @Composable () -> Unit = {
                val errors = String.format(java.util.Locale.US, if (p.errorRate in 0.0001..0.0999) "%.1f%%" else "%.0f%%", p.errorRate * 100)
                SettingRow(
                    if (p.model in CleanupModels.IDS) CleanupModels.label(context, p.model) else p.model,
                    if (p.medianMs == 0L) stringResource(R.string.perf_row_no_good, errors, p.errors, p.calls)
                    else stringResource(R.string.perf_row, PerfLog.formatSeconds(p.medianMs), PerfLog.formatSeconds(p.slowMs),
                        PerfLog.formatSeconds(p.msPer100Chars), errors, p.errors, p.calls),
                )
            }
            row
        } + listOf<@Composable () -> Unit>({
            SettingRow(
                stringResource(R.string.perf_clear),
                leading = { RowIcon(FluentIcons.DeleteSweep, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                onClick = { confirmClearPerf = true },
            )
        }), footnote = R.string.perf_footnote)
        group(rows = listOf({
            SettingRow(
                stringResource(R.string.usage_clear),
                leading = { RowIcon(FluentIcons.DeleteSweep, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                onClick = { confirmClear = true },
            )
        }))
    }

    if (confirmClearPerf) {
        AlertDialog(
            onDismissRequest = { confirmClearPerf = false },
            title = { Text(stringResource(R.string.perf_clear)) },
            text = { Text(stringResource(R.string.perf_clear_message)) },
            dismissButton = { TextButton(onClick = { confirmClearPerf = false }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    perfLog.clear()
                    perfStats = perfLog.stats()
                    confirmClearPerf = false
                }) { Text(stringResource(R.string.usage_clear_confirm)) }
            },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.usage_clear)) },
            text = { Text(stringResource(R.string.usage_clear_message)) },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    log.clear()
                    history = log.recent(UsageLog.KEEP_HOURS)
                    confirmClear = false
                }) { Text(stringResource(R.string.usage_clear_confirm)) }
            },
        )
    }
}

@Composable
private fun SpendCategory(color: Color, title: String, detail: String, usd: Double) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).background(color, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(UsageLog.formatUsd(usd), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun SpendChart(buckets: List<UsageLog.Hour>, hourly: Boolean, zone: ZoneId, speechColor: Color, modelColor: Color) {
    val cs = MaterialTheme.colorScheme
    val locale = LocalLocale.current.platformLocale
    val clockPattern = if (DateFormat.is24HourFormat(LocalContext.current)) "Hm" else "hm"
    val format = remember(zone, locale, clockPattern) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, clockPattern), locale).withZone(zone)
    }
    val dateFormat = remember(zone, locale) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale).withZone(zone)
    }
    val title = stringResource(if (hourly) R.string.usage_hourly_spend else R.string.usage_daily_spend)
    val peak = remember(buckets) { buckets.indices.maxBy { buckets[it].totals.totalUsd } }
    var selection by remember(buckets) { mutableStateOf<Int?>(null) }
    val selected = selection ?: peak
    val bucket = buckets[selected]
    val date = dateFormat.format(bucket.start)
    val bucketLabel = if (hourly) stringResource(R.string.usage_hour_label, date, format.format(bucket.start)) else date
    val detail = if (selection == null) stringResource(R.string.usage_peak, bucketLabel) else bucketLabel
    val value = UsageLog.formatUsd(bucket.totals.totalUsd)
    val max = buckets[peak].totals.totalUsd.coerceAtLeast(0.0002)
    val previous = stringResource(R.string.usage_previous_bucket)
    val next = stringResource(R.string.usage_next_bucket)
    val axisStyle = MaterialTheme.typography.labelSmall

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.height(124.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                for (tick in listOf(max, max / 2, 0.0)) {
                    Text(UsageLog.formatUsd(tick), style = axisStyle, color = cs.onSurfaceVariant)
                }
            }
            Column(Modifier.weight(1f)) {
                Canvas(
                    Modifier.fillMaxWidth().height(124.dp)
                        .semantics {
                            contentDescription = title
                            stateDescription = "$detail, $value"
                            customActions = buildList {
                                if (selected > 0) add(CustomAccessibilityAction(previous) { selection = selected - 1; true })
                                if (selected < buckets.lastIndex) add(CustomAccessibilityAction(next) { selection = selected + 1; true })
                            }
                        }
                        .pointerInput(buckets) {
                            detectTapGestures { point ->
                                selection = (point.x / size.width * buckets.size).toInt().coerceIn(buckets.indices)
                            }
                        },
                ) {
                    val inset = 8.dp.toPx()
                    val height = size.height - 2 * inset
                    val bottom = size.height - inset
                    for (step in 0..2) {
                        val y = inset + height * step / 2f
                        drawLine(cs.outlineVariant, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                    }
                    val slot = size.width / buckets.size
                    val width = (slot * 0.72f).coerceAtMost(36.dp.toPx())
                    buckets.forEachIndexed { index, hour ->
                        val center = (index + 0.5f) * slot
                        val left = center - width / 2f
                        val speech = (height * hour.totals.scribeUsd / max).toFloat()
                        val models = (height * hour.totals.claudeUsd / max).toFloat()
                        if (index == selection) drawLine(cs.outline, Offset(center, inset), Offset(center, bottom), strokeWidth = 1.dp.toPx())
                        drawRect(speechColor, Offset(left, bottom - speech), Size(width, speech))
                        drawRect(modelColor, Offset(left, bottom - speech - models), Size(width, models))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    val axisFormat = if (hourly) format else dateFormat
                    Text(axisFormat.format(buckets.first().start), style = axisStyle, color = cs.onSurfaceVariant)
                    Text(axisFormat.format(buckets.last().start), style = axisStyle, color = cs.onSurfaceVariant)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(detail, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleSmall)
        }
    }
}

package com.ryderdavid.voicebar

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import com.ryderdavid.voicebar.tuning.TuneAssistant
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.ryderdavid.voicebar.tuning.TapStats
import com.ryderdavid.voicebar.tuning.Tuning
import com.ryderdavid.voicebar.tuning.TuningBoot
import com.ryderdavid.voicebar.tuning.TuningStore
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs

/**
 * Settings ▸ Tuning: the way into the feedback sheet, the saved versions (one in use), and what
 * the tap log has noticed about your typing.
 */
@Composable
fun TuningPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val store = remember { TuningBoot.store(context) }
    var revision by remember { mutableIntStateOf(0) }
    // the sheet may have saved a version while this page was behind it
    LifecycleResumeEffect(Unit) { revision++; onPauseOrDispose { } }
    val versions = remember(revision) { store.list() }
    val active = remember(revision) { store.activeId() }
    val stats = remember(revision) { TapStats.read(File(context.filesDir, "taplog.jsonl")) }
    var open by remember { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf<TuningStore.Profile?>(null) }

    // the tap log as it is on the phone, to a file you choose: for looking into autocorrect's misses
    val exportTaps = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-ndjson")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            // first line: the settings (as Export settings has them, without the voiceprint) and the tuning in force
            val settings = org.json.JSONObject(Backup.export(context)).apply { remove("voiceprint") }
            val header = org.json.JSONObject().put("header", "voicebar-taps").put("app", runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull())
                .put("exported", System.currentTimeMillis()).put("settings", settings)
                .put("tuning_in_force", org.json.JSONObject(com.ryderdavid.voicebar.tuning.Tuning.overrides()))
            context.contentResolver.openOutputStream(uri, "wt")!!.use { out ->
                out.write((header.toString() + "\n").toByteArray())
                File(context.filesDir, "taplog.jsonl").takeIf { it.exists() }?.inputStream()?.use { it.copyTo(out) }
            }
        }.isSuccess
        Toast.makeText(context, if (ok) R.string.tuning_noticed_exported else R.string.tuning_noticed_export_failed, Toast.LENGTH_SHORT).show()
    }
    val shareFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val p = sharing; sharing = null
        if (uri == null || p == null) return@rememberLauncherForActivityResult
        val ok = runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(p.toJson().toString(2).toByteArray()) } }.isSuccess
        if (ok) Toast.makeText(context, R.string.tuning_shared, Toast.LENGTH_SHORT).show()
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val got = runCatching { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()?.let(store::import)
        Toast.makeText(context, got?.let { context.getString(R.string.tuning_imported, it.id) } ?: context.getString(R.string.tuning_import_failed), Toast.LENGTH_LONG).show()
        revision++
    }
    fun use(id: String) { store.activate(id); AppLog.log("tuning", "switched to $id"); revision++ }

    SettingsPage(stringResource(R.string.page_tuning), onBack) {
        item {
            Surface(shape = RoundedCornerShape(28.dp), color = cs.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp)) {
                    Text(stringResource(R.string.tuning_hero_title), style = MaterialTheme.typography.headlineSmall, color = cs.onPrimaryContainer)
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.tuning_hero_text), style = MaterialTheme.typography.bodyMedium, color = cs.onPrimaryContainer)
                    Spacer(Modifier.height(16.dp))
                    PillButton(stringResource(R.string.tuning_hero_button), filled = true, icon = FluentIcons.AutoAwesome, modifier = Modifier.fillMaxWidth()) {
                        context.startActivity(TuneActivity.intent(context))
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
        item { ThinkingModelPicker(); Spacer(Modifier.height(24.dp)) }

        val rows = ArrayList<@Composable () -> Unit>()
        for (p in versions) rows += {
            VersionRow(
                title = "${p.id} · ${p.name}",
                line = stringResource(R.string.tuning_version_line, DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(p.created)), p.summary.ifBlank { p.request }).trimEnd(' ', '·'),
                selected = p.id == active, expanded = open == p.id,
                onSelect = { use(p.id) }, onExpand = { open = if (open == p.id) null else p.id },
            ) {
                Text(stringResource(R.string.tuning_changed_here), style = MaterialTheme.typography.labelLarge, color = cs.primary)
                Spacer(Modifier.height(4.dp))
                for (c in p.changes) {
                    val spec = Tuning.spec(c.id) ?: continue
                    Text(c.note.ifBlank { spec.label }, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, modifier = Modifier.padding(top = 4.dp))
                    Text(changeLine(spec, c.from, c.to), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                if (p.values.size != p.changes.size) Text(stringResource(R.string.tuning_all_changes, p.values.size),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { sharing = p; shareFile.launch("voicebar-tuning-${p.id}.json") }) { Text(stringResource(R.string.tuning_share)) }
                    TextButton(onClick = { store.delete(p.id); open = null; revision++ }) { Text(stringResource(R.string.tuning_delete), color = cs.error) }
                }
            }
        }
        rows += {
            VersionRow(stringResource(R.string.tune_built_in), stringResource(R.string.tuning_built_in_summary),
                selected = active == TuningStore.BUILT_IN, expanded = false, onSelect = { use(TuningStore.BUILT_IN) }, onExpand = null) {}
        }
        group(R.string.tuning_versions, rows, footnote = R.string.tuning_versions_footnote)

        group(rows = listOf({
            SettingRow(stringResource(R.string.tuning_import), stringResource(R.string.tuning_import_summary),
                leading = { RowIcon(FluentIcons.Download, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                onClick = { importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
        }))

        val noticed = ArrayList<@Composable () -> Unit>()
        if (stats.words == 0) noticed += { SettingRow(stringResource(R.string.tuning_noticed_none)) }
        else {
            noticed += {
                SettingRow(stringResource(R.string.tuning_noticed_words, stats.words),
                    stringResource(R.string.tuning_noticed_fixes, percent(stats.fixed, stats.words), percent(stats.undone, stats.fixed)),
                    leading = { RowIcon(FluentIcons.Spellcheck, cs.secondaryContainer, cs.onSecondaryContainer) })
            }
            noticed += {
                val aim = stats.suggestedAim()
                val summary = when {
                    !stats.enoughToJudge -> stringResource(R.string.tuning_noticed_aim_few, stats.taps, TapStats.MIN_TAPS)
                    else -> leanWords(stats.meanX, stats.meanY)?.let { stringResource(R.string.tuning_noticed_aim_off, it) } ?: stringResource(R.string.tuning_noticed_aim_centred)
                }
                Column {
                    SettingRow(stringResource(R.string.tuning_noticed_aim), summary,
                        leading = { RowIcon(FluentIcons.TouchApp, cs.secondaryContainer, cs.onSecondaryContainer) })
                    // offered only while it would change something: once adopted, the taps are judged from the corrected spot
                    val already = Tuning.current("tap.aim_x") != 0f || Tuning.current("tap.aim_y") != 0f
                    if (aim != null && !already) {
                        val name = stringResource(R.string.tuning_aim_name)
                        val text = stringResource(R.string.tuning_aim_summary, leanWords(aim.first, aim.second).orEmpty())
                        val note = stringResource(R.string.tuning_aim_note)
                        PillButton(stringResource(R.string.tuning_aim_button), filled = false, modifier = Modifier.padding(start = 72.dp, end = 16.dp, bottom = 16.dp)) {
                            store.adopt(name, text, mapOf("tap.aim_x" to aim.first, "tap.aim_y" to aim.second), mapOf("tap.aim_x" to note, "tap.aim_y" to note), "")
                            revision++
                        }
                    }
                }
            }
        }
        if (stats.words > 0) noticed += {
            SettingRow(stringResource(R.string.tuning_noticed_export), stringResource(R.string.tuning_noticed_export_summary),
                leading = { RowIcon(FluentIcons.Download, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                onClick = { exportTaps.launch("voicebar-taps-${java.time.LocalDate.now()}.jsonl") })
        }
        if (stats.words > 0) noticed += {
            SettingRow(stringResource(R.string.tuning_noticed_forget), stringResource(R.string.tuning_noticed_forget_summary),
                leading = { RowIcon(FluentIcons.DeleteSweep, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                onClick = { java.io.File(context.filesDir, "taplog.jsonl").delete(); revision++ })
        }
        group(R.string.tuning_noticed, noticed, footnote = R.string.tuning_noticed_footnote)
    }
}

private fun percent(part: Int, whole: Int) = if (whole == 0) "0%" else "${Math.round(part * 100f / whole)}%"

/** "right and low", for a lean worth mentioning; null when the taps are centred. */
@Composable
private fun leanWords(x: Float, y: Float): String? {
    val h = if (abs(x) < 0.04f) null else stringResource(if (x > 0) R.string.tuning_aim_right else R.string.tuning_aim_left)
    val v = if (abs(y) < 0.04f) null else stringResource(if (y > 0) R.string.tuning_aim_low else R.string.tuning_aim_high)
    return if (h != null && v != null) stringResource(R.string.tuning_aim_and, h, v) else h ?: v
}

/** One saved version: a radio button to put it in use, and its details behind the chevron. */
@Composable
private fun VersionRow(title: String, line: String, selected: Boolean, expanded: Boolean, onSelect: () -> Unit, onExpand: (() -> Unit)?, details: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.animateContentSize(ExpressiveMotion.spatial())) {
        SettingRow(title, line.ifBlank { null },
            leading = { RadioButton(selected = selected, onClick = null) },
            trailing = if (onExpand == null) null else ({
                IconButton(onClick = onExpand, modifier = Modifier.size(40.dp)) {
                    Icon(if (expanded) FluentIcons.ExpandLess else FluentIcons.ExpandMore, null, tint = cs.onSurfaceVariant)
                }
            }),
            onClick = onSelect, role = Role.RadioButton)
        if (expanded) Column(Modifier.fillMaxWidth().padding(start = 72.dp, end = 16.dp, bottom = 12.dp)) { details() }
    }
}


/** Which thinking model the assistant asks first; the others with a key stand behind it. */
@Composable
private fun ThinkingModelPicker() {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val prefs = remember { Prefs.get(context) }
    var chosen by remember { mutableStateOf(TuneAssistant.Brain.of(prefs.getString(Prefs.TUNE_MODEL, null))) }
    Surface(shape = RoundedCornerShape(28.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Text(stringResource(R.string.tuning_model_title), style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.tuning_model_summary), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (b in TuneAssistant.Brain.entries) {
                    val has = com.ryderdavid.voicebar.voice.Secrets.has(context, b.secret)
                    androidx.compose.material3.FilterChip(
                        selected = b == chosen,
                        onClick = { chosen = b; prefs.edit().putString(Prefs.TUNE_MODEL, b.id).apply() },
                        label = { Text(if (has) b.label else stringResource(R.string.tuning_model_no_key, b.label)) },
                    )
                }
            }
        }
    }
}

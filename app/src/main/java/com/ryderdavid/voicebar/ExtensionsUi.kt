package com.ryderdavid.voicebar

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ryderdavid.voicebar.extensions.AppFacts
import com.ryderdavid.voicebar.extensions.ContactCard
import com.ryderdavid.voicebar.extensions.Extensions
import com.ryderdavid.voicebar.extensions.Lookups
import com.ryderdavid.voicebar.extensions.Manifest
import com.ryderdavid.voicebar.extensions.ModelAsker
import com.ryderdavid.voicebar.extensions.PasscodeListener
import com.ryderdavid.voicebar.extensions.ZipPlugin
import com.ryderdavid.voicebar.voice.Secrets

/** Summary for the home page's row: how many are on. */
fun extensionsSummary(context: android.content.Context): String =
    context.getString(R.string.page_extensions_summary, Extensions.of(context).active().size)

/** Every extension, each with its switch; adding one from a zip (openspec/changes/extensions). */
@Composable
fun ExtensionsPage(onBack: () -> Unit, open: (String) -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val ext = remember { Extensions.of(context) }
    var version by remember { mutableIntStateOf(0) }
    var problems by remember { mutableStateOf<List<String>?>(null) }
    val all = remember(version) { ext.all() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            ext.install(bytes)
        }.onSuccess {
            version++
            Toast.makeText(context, context.getString(R.string.ext_installed_toast, it.manifest.name), Toast.LENGTH_LONG).show()
            open(it.manifest.id)
        }.onFailure {
            problems = when (it) {
                is Manifest.Invalid -> it.problems
                is ZipPlugin.Unreadable -> listOf(it.message.orEmpty())
                else -> listOf(it.message ?: it.javaClass.simpleName)
            }
        }
    }
    SettingsPage(stringResource(R.string.page_extensions), onBack) {
        fun rows(entries: List<Extensions.Entry>) = entries.map { e ->
            @Composable {
                val on = remember(version) { ext.enabled(e.manifest.id) }
                val missing = remember(version) { ext.missing(e.manifest.id) }
                val blank = remember(version) { ext.blank(e.manifest.id) }
                SettingRow(
                    e.manifest.name,
                    when {
                        on && missing.isNotEmpty() -> stringResource(R.string.ext_needs, missing.joinToString { it.label })
                        on && blank -> stringResource(R.string.ext_needs_any)
                        else -> e.manifest.description.ifBlank { null }
                    },
                    leading = { RowIcon(iconFor(e), cs.primaryContainer, cs.onPrimaryContainer) },
                    trailing = {
                        androidx.compose.material3.Switch(checked = on, onCheckedChange = {
                            ext.setEnabled(e.manifest.id, it); version++
                            // switched on but not set up: straight to where it's set up
                            val passcodes = e.manifest.id == Manifest.PASSCODES && !(PasscodeListener.allowed(context) && PasscodeListener.seesCodes(context))
                            if (it && (ext.missing(e.manifest.id).isNotEmpty() || ext.blank(e.manifest.id) || passcodes)) open(e.manifest.id)
                        })
                    },
                    onClick = { open(e.manifest.id) },
                )
            }
        }
        group(R.string.ext_builtin, rows(all.filter { it.builtIn }))
        group(R.string.ext_installed, rows(all.filter { !it.builtIn }) + listOf<@Composable () -> Unit>({
            SettingRow(
                stringResource(R.string.ext_add), stringResource(R.string.ext_add_summary),
                leading = { RowIcon(FluentIcons.Add, cs.secondaryContainer, cs.onSecondaryContainer) },
                onClick = { pick.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
            )
        }), footnote = R.string.ext_footnote)
    }
    problems?.let { list ->
        AlertDialog(
            onDismissRequest = { problems = null },
            title = { Text(stringResource(R.string.ext_install_failed)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { list.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) } } },
            confirmButton = { TextButton(onClick = { problems = null }) { Text(stringResource(android.R.string.ok)) } },
        )
    }
}

private fun iconFor(e: Extensions.Entry) = when (e.manifest.id) {
    "reverse-domain-email" -> FluentIcons.AlternateEmail
    "contact-details" -> FluentIcons.ContactPage
    "inline-autofill" -> FluentIcons.Password
    Manifest.PASSCODES -> FluentIcons.Key
    else -> FluentIcons.Extension
}

/** voicebar-f11u: what the phone still has to allow before codes can be caught; checked again on coming back to the page. */
private fun passcodeSetup(context: android.content.Context): List<@Composable () -> Unit> = listOf({
    var resumed by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { resumed++; onPauseOrDispose {} }
    val cs = MaterialTheme.colorScheme
    val allowed = remember(resumed) { PasscodeListener.allowed(context) }
    SettingRow(stringResource(R.string.passcodes_access), stringResource(if (allowed) R.string.passcodes_access_on else R.string.passcodes_access_off),
        leading = { RowIcon(if (allowed) FluentIcons.CheckCircle else FluentIcons.Info, cs.primaryContainer, cs.onPrimaryContainer) },
        onClick = { PasscodeListener.openAccess(context) })
}, {
    var resumed by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { resumed++; onPauseOrDispose {} }
    val cs = MaterialTheme.colorScheme
    val sees = remember(resumed) { PasscodeListener.seesCodes(context) }
    val command = PasscodeListener.command(context)
    SettingRow(stringResource(if (sees) R.string.passcodes_visible else R.string.passcodes_hidden),
        if (sees) stringResource(R.string.passcodes_visible_on) else stringResource(R.string.passcodes_hidden_off, command),
        leading = { RowIcon(if (sees) FluentIcons.CheckCircle else FluentIcons.Info, cs.primaryContainer, cs.onPrimaryContainer) },
        onClick = if (sees) null else ({
            context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("adb", command))
            Toast.makeText(context, R.string.passcodes_copied, Toast.LENGTH_SHORT).show()
        }))
})

/** One extension: its switch, description, settings, what it asks a model, what it has kept, removal. */
@Composable
fun ExtensionPage(id: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val ext = remember { Extensions.of(context) }
    var version by remember { mutableIntStateOf(0) }
    val entry = remember(version) { ext.get(id) }
    if (entry == null) { androidx.compose.runtime.LaunchedEffect(Unit) { onBack() }; return }
    val m = entry.manifest
    var editingSetting by remember { mutableStateOf<Manifest.Setting?>(null) }
    var editingAnswer by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var removing by remember { mutableStateOf(false) }
    fun importCard() {
        val n = ext.fillFromCard(id, ContactCard.read(context))
        version++
        Toast.makeText(context, if (n == 0) context.getString(R.string.ext_import_none)
            else context.resources.getQuantityString(R.plurals.ext_imported, n, n), Toast.LENGTH_SHORT).show()
    }
    val askContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) importCard() else Toast.makeText(context, R.string.ext_import_denied, Toast.LENGTH_SHORT).show()
    }
    val keptByLookup = remember(version) { m.lookups.values.associate { l -> l.name to ext.answers(id, l.name).entries.sortedBy { it.key } } }
    SettingsPage(m.name, onBack) {
        group(rows = listOf({
            SwitchRow(stringResource(R.string.ext_on), stringResource(R.string.ext_version, m.version), remember(version) { ext.enabled(id) }) { ext.setEnabled(id, it); version++ }
        }))
        item {
            // the README's few marks of Markdown, without the marks
            Text((entry.readme ?: m.description).trim().replace("`", "").replace("**", ""), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp))
        }
        if (id == Manifest.PASSCODES) group(R.string.passcodes_setup, passcodeSetup(context))
        // voicebar-3629: settings that can come from the phone's own card, copied once on a tap
        val importRow: List<@Composable () -> Unit> = if (!m.fromContactCard) emptyList() else listOf({
            SettingRow(stringResource(R.string.ext_import), stringResource(R.string.ext_import_summary),
                leading = { RowIcon(FluentIcons.ContactPage, cs.primaryContainer, cs.onPrimaryContainer) },
                onClick = {
                    if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == android.content.pm.PackageManager.PERMISSION_GRANTED) importCard()
                    else askContacts.launch(android.Manifest.permission.READ_CONTACTS)
                })
        })
        if (m.settings.isNotEmpty()) group(R.string.ext_settings, importRow + m.settings.map { s ->
            @Composable {
                val value = remember(version) { ext.setting(id, s.key) }
                val needed = s in m.needed
                SettingRow(s.label, value.ifBlank { stringResource(if (needed) R.string.ext_not_set_needed else R.string.ext_not_set) },
                    leading = { RowIcon(FluentIcons.Edit, cs.secondaryContainer, cs.onSecondaryContainer) },
                    onClick = { editingSetting = s })
            }
        })
        val asking = m.lookups.values.filter { it.ask != null }
        if (asking.isNotEmpty()) group(R.string.ext_asks, asking.map { l ->
            @Composable {
                val keys = Secrets.has(context, Secrets.OPENAI) || Secrets.has(context, Secrets.ANTHROPIC)
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (keys) stringResource(R.string.ext_asks_summary, ModelAsker.service(l.model)) else stringResource(R.string.ext_no_key),
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                    Text(l.ask!!, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = cs.onSurfaceVariant)
                }
            }
        })
        for (l in m.lookups.values) {
            val kept = keptByLookup[l.name].orEmpty()
            group(R.string.ext_remembered, if (kept.isEmpty()) listOf<@Composable () -> Unit>({
                SettingRow(stringResource(R.string.ext_remembered_none))
            }) else kept.map { (app, a) ->
                @Composable {
                    val name = remember(app) { AppFacts.of(context, app).name }
                    val how = stringResource(when {
                        a.from == Lookups.EDITED -> R.string.ext_edited
                        a.locked -> R.string.ext_locked
                        else -> R.string.ext_from_model
                    })
                    SettingRow("$name: ${a.value}", "$app · $how",
                        leading = { RowIcon(if (a.locked) FluentIcons.Lock else FluentIcons.Extension, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                        trailing = {
                            IconButton(onClick = { ext.forget(id, l.name, app); version++ }) {
                                Icon(FluentIcons.Close, stringResource(R.string.ext_forget), tint = cs.onSurfaceVariant)
                            }
                        },
                        onClick = { editingAnswer = Triple(l.name, app, a.value) })
                }
            })
        }
        if (!entry.builtIn) group(rows = listOf({
            SettingRow(stringResource(R.string.ext_remove), null,
                leading = { RowIcon(FluentIcons.Delete, cs.errorContainer, cs.onErrorContainer) },
                onClick = { removing = true })
        }))
    }
    editingSetting?.let { s ->
        TextDialog(s.label, ext.setting(id, s.key), s.hint, onDismiss = { editingSetting = null }) {
            ext.setSetting(id, s.key, it); editingSetting = null; version++
        }
    }
    editingAnswer?.let { (lookup, app, value) ->
        TextDialog(stringResource(R.string.ext_edit_answer, app), value, "", onDismiss = { editingAnswer = null }) {
            if (it.isNotBlank()) ext.putAnswer(id, lookup, app, Extensions.Answer(it.trim(), Lookups.EDITED, locked = true), force = true)
            editingAnswer = null; version++
        }
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        text = { Text(stringResource(R.string.ext_remove_confirm, m.name)) },
        confirmButton = { TextButton(onClick = { removing = false; ext.remove(id); onBack() }) { Text(stringResource(R.string.ext_remove), color = cs.error) } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun TextDialog(title: String, initial: String, hint: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true,
                placeholder = { if (hint.isNotEmpty()) Text(hint) }, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.ext_save)) } },
        dismissButton = { Row { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } } },
    )
}

package com.ryderdavid.voicebar

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Settings › Apps: which apps open the tap keyboard and which open listening mode (and whether it
 * listens at once). Apps with a suggestion are sorted already; a tap on any app changes it.
 */

/** An app that can have a rule: something you can launch, or a home screen. */
private data class AppEntry(val pkg: String, val label: String, val home: Boolean)

private fun loadApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    val home = AppModes.homeApps(context)
    val launchable = runCatching {
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
    }.getOrDefault(emptyList())
    val homes = runCatching {
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
    }.getOrDefault(emptyList())
    val byPkg = LinkedHashMap<String, AppEntry>()
    for (r in launchable + homes) {
        val pkg = r.activityInfo?.packageName ?: continue
        if (pkg == context.packageName || pkg in byPkg) continue
        // the app's own name (a launcher activity can be called "Search"), or the activity's
        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
            ?.takeIf { it.isNotBlank() && it != pkg } ?: r.loadLabel(pm).toString()
        byPkg[pkg] = AppEntry(pkg, label, pkg in home)
    }
    // the phone's own search apps without a launcher icon (Settings' search page) aren't listed: Settings is
    return byPkg.values.sortedBy { it.label.lowercase() }
}

@Composable
private fun modeLabel(mode: AppModes.Mode): String = stringResource(when (mode) {
    AppModes.Mode.USUAL -> R.string.apps_mode_usual
    AppModes.Mode.KEYS -> R.string.apps_mode_keys
    AppModes.Mode.LISTEN -> R.string.apps_mode_listen
    AppModes.Mode.LISTEN_NOW -> R.string.apps_mode_listen_now
})

@Composable
fun AppsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs.get(context) }
    val instantListen = Prefs.instantListen(prefs)
    val apps by produceState<List<AppEntry>?>(null) { value = withContext(Dispatchers.IO) { loadApps(context) } }
    var version by remember { mutableIntStateOf(0) } // re-reads the choices after one changes
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<AppEntry?>(null) }
    val icons = remember { mutableStateMapOf<String, ImageBitmap>() }

    // the suggestion picked again stays a suggestion; anything else is the user's own choice
    fun pickMode(app: AppEntry, mode: AppModes.Mode) {
        if (mode == (AppModes.suggested(app.pkg, app.home, instantListen) ?: AppModes.Mode.USUAL)) AppModes.clear(prefs, app.pkg)
        else AppModes.set(prefs, app.pkg, mode)
        version++
    }

    @Suppress("UNUSED_EXPRESSION") version
    val list = apps
    val shown = list?.filter { query.isBlank() || it.label.contains(query.trim(), ignoreCase = true) || it.pkg.contains(query.trim(), ignoreCase = true) }
    val modes = shown?.associate { it.pkg to AppModes.of(prefs, it.pkg, it.home) }.orEmpty()
    val anyChosen = list?.any { AppModes.chosen(prefs, it.pkg) != null } == true

    SettingsPage(stringResource(R.string.page_apps), onBack) {
        item {
            Text(
                stringResource(R.string.apps_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            )
        }
        item {
            TextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.apps_search)) },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, stringResource(R.string.apps_search_clear)) } },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = rowColor(), unfocusedContainerColor = rowColor(),
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(24.dp))
        }
        if (shown == null) {
            item { Footnote(stringResource(R.string.apps_loading)) }
            return@SettingsPage
        }
        val row: (AppEntry) -> @Composable () -> Unit = { app ->
            {
                val mode = modes[app.pkg] ?: AppModes.Mode.USUAL
                val suggested = AppModes.chosen(prefs, app.pkg) == null && AppModes.suggested(app.pkg, app.home) != null
                val icon by produceState(icons[app.pkg], app.pkg) {
                    if (value == null) value = withContext(Dispatchers.IO) {
                        runCatching { context.packageManager.getApplicationIcon(app.pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
                    }?.also { icons[app.pkg] = it }
                }
                // listening apps carry their "Listen immediately" check on the row itself
                val shownMode = if (mode.listens) AppModes.Mode.LISTEN else mode
                SettingRow(
                    app.label,
                    if (suggested) stringResource(R.string.apps_suggested, modeLabel(shownMode)) else modeLabel(shownMode),
                    leading = {
                        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                            icon?.let { Image(it, null, Modifier.size(40.dp)) }
                        }
                    },
                    trailing = if (!mode.listens) null else ({
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Checkbox(
                                checked = mode == AppModes.Mode.LISTEN_NOW,
                                onCheckedChange = { on -> pickMode(app, if (on) AppModes.Mode.LISTEN_NOW else AppModes.Mode.LISTEN) },
                                modifier = Modifier.size(40.dp),
                            )
                            Text(stringResource(R.string.apps_listen_now_short), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }),
                    onClick = { editing = app },
                )
            }
        }
        val keys = shown.filter { modes[it.pkg] == AppModes.Mode.KEYS }
        val listen = shown.filter { modes[it.pkg]?.listens == true }
        val usual = shown.filter { modes[it.pkg] == AppModes.Mode.USUAL }
        if (listen.isNotEmpty()) group(R.string.apps_group_listen, listen.map(row))
        if (keys.isNotEmpty()) group(R.string.apps_group_keys, keys.map(row))
        if (usual.isNotEmpty()) group(R.string.apps_group_usual, usual.map(row))
        if (shown.isEmpty()) item { Footnote(stringResource(R.string.apps_none)) }
        if (anyChosen && query.isBlank()) group(rows = listOf({
            val cs = MaterialTheme.colorScheme
            SettingRow(
                stringResource(R.string.apps_reset), stringResource(R.string.apps_reset_summary),
                leading = { RowIcon(Icons.Rounded.RestartAlt, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                onClick = { AppModes.clearAll(prefs); version++ },
            )
        }))
        item { Footnote(stringResource(R.string.apps_footnote)) }
    }

    editing?.let { app ->
        AppModeDialog(
            label = app.label,
            current = AppModes.of(prefs, app.pkg, app.home),
            suggestion = AppModes.suggested(app.pkg, app.home, instantListen),
            tapToListen = instantListen == Prefs.InstantListen.TAP,
            onPick = { mode -> pickMode(app, mode) },
            onDismiss = { editing = null },
        )
    }
}

/** Usual, the tap keyboard, or listening mode with its "Listen immediately" check. Each tap takes effect. */
@Composable
private fun AppModeDialog(
    label: String,
    current: AppModes.Mode,
    suggestion: AppModes.Mode?,
    tapToListen: Boolean,
    onPick: (AppModes.Mode) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by remember { mutableStateOf(current) }
    // what "Listen immediately" goes back to when listening is picked again
    var now by remember { mutableStateOf(current == AppModes.Mode.LISTEN_NOW) }
    fun pick(m: AppModes.Mode) { mode = m; onPick(m) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(label) },
        text = {
            Column {
                ModeOption(stringResource(R.string.apps_mode_keys), stringResource(R.string.apps_mode_keys_summary), mode == AppModes.Mode.KEYS) {
                    pick(AppModes.Mode.KEYS)
                }
                ModeOption(stringResource(R.string.apps_mode_listen), stringResource(R.string.apps_mode_listen_summary), mode.listens) {
                    pick(if (now) AppModes.Mode.LISTEN_NOW else AppModes.Mode.LISTEN)
                }
                // indented under listening mode: it only means something there
                Row(
                    Modifier.fillMaxWidth().padding(start = 40.dp).alpha(if (mode.listens) 1f else 0.45f)
                        .clickable(enabled = mode.listens, role = Role.Checkbox) {
                            now = !now; pick(if (now) AppModes.Mode.LISTEN_NOW else AppModes.Mode.LISTEN)
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = mode == AppModes.Mode.LISTEN_NOW, onCheckedChange = null, enabled = mode.listens)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.apps_listen_now), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(if (tapToListen) R.string.apps_listen_tap_summary else R.string.apps_listen_now_summary), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                ModeOption(stringResource(R.string.apps_mode_usual), stringResource(R.string.apps_mode_usual_summary), mode == AppModes.Mode.USUAL) {
                    pick(AppModes.Mode.USUAL)
                }
                if (suggestion != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.apps_suggestion_is, modeLabel(suggestion)), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.apps_done)) } },
    )
}

@Composable
private fun ModeOption(title: String, summary: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.RadioButton, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

package com.ryderdavid.voicebar

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit

/** voicebar-55y: the shortcut row's settings: on or off, suggestions, and which keys in which order. */
@Composable
fun QuickKeyRows(): List<@Composable () -> Unit> {
    val context = LocalContext.current
    val prefs = remember { Prefs.get(context) }
    var on by remember { mutableStateOf(prefs.getBoolean(Prefs.QUICK_ROW, Prefs.DEFAULT_QUICK_ROW)) }
    var suggestions by remember { mutableStateOf(prefs.getBoolean(Prefs.SHOW_SUGGESTIONS, Prefs.DEFAULT_SHOW_SUGGESTIONS)) }
    var chosen by remember { mutableStateOf(QuickKey.parse(prefs.getString(Prefs.QUICK_KEYS, null))) }
    fun save(keys: List<QuickKey>) { chosen = keys; prefs.edit { putString(Prefs.QUICK_KEYS, QuickKey.save(keys)) } }
    val rest = QuickKey.entries.filter { it !in chosen }
    val head: List<@Composable () -> Unit> = listOf(
        {
            SwitchRow(stringResource(R.string.quick_row), stringResource(R.string.quick_row_summary), on) { v ->
                on = v; prefs.edit { putBoolean(Prefs.QUICK_ROW, v) }
            }
        },
        {
            SwitchRow(stringResource(R.string.quick_suggestions), stringResource(R.string.quick_suggestions_summary), suggestions) { v ->
                suggestions = v; prefs.edit { putBoolean(Prefs.SHOW_SUGGESTIONS, v) }
            }
        },
        { SettingRow(stringResource(R.string.quick_keys_title), stringResource(R.string.quick_keys_summary, chosen.size, QuickKey.MAX), enabled = on) },
    )
    val keys: List<@Composable () -> Unit> = (chosen + rest).map { k ->
        @Composable {
            val picked = k in chosen
            val index = chosen.indexOf(k)
            SettingRow(
                stringResource(k.label),
                enabled = on && (picked || chosen.size < QuickKey.MAX),
                leading = {
                    Checkbox(checked = picked, enabled = on && (picked || chosen.size < QuickKey.MAX), onCheckedChange = null)
                },
                trailing = if (picked && index > 0) ({
                    IconButton(onClick = { save(chosen.toMutableList().apply { add(index - 1, removeAt(index)) }) }, enabled = on) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.quick_move_left, stringResource(k.label)))
                    }
                }) else null,
                onClick = { if (picked) save(chosen - k) else if (chosen.size < QuickKey.MAX) save(chosen + k) },
            )
        }
    }
    return head + keys
}

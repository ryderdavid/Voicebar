package com.ryderdavid.voicebar

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import com.ryderdavid.voicebar.voice.VoiceCorpus

/** "1 h 20 min", "14 min". */
fun hoursMinutes(seconds: Long): String {
    val m = seconds / 60
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}

/** voicebar-332: the voice isolation experiments, on the Voice page. */
@Composable
fun VoiceExperimentRows(): List<@Composable () -> Unit> {
    val context = LocalContext.current
    val prefs = remember { Prefs.get(context) }
    var save by remember { mutableStateOf(VoiceCorpus.enabled(context)) }
    var saved by remember { mutableStateOf(VoiceCorpus.seconds(context)) }
    var files by remember { mutableStateOf(VoiceCorpus.count(context)) }
    var call by remember { mutableStateOf(prefs.getBoolean(Prefs.MIC_CALL_PROCESSING, false)) }
    var confirm by remember { mutableStateOf(false) }
    var check by remember { mutableStateOf(prefs.getBoolean(Prefs.SPEAKER_CHECK, false)) }
    val sample = remember { com.ryderdavid.voicebar.voice.VoiceReference.has(context) }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.corpus_delete_title)) },
        text = { Text(stringResource(R.string.corpus_delete_text, hoursMinutes(saved), files)) },
        confirmButton = {
            TextButton(onClick = { VoiceCorpus.clear(context); saved = 0; files = 0; confirm = false }) { Text(stringResource(R.string.corpus_delete_yes)) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
    return listOf(
        {
            SwitchRow(stringResource(R.string.corpus_switch),
                stringResource(R.string.corpus_switch_summary, hoursMinutes(saved), (VoiceCorpus.CAP_SECONDS / 3600).toInt()), save) { v ->
                save = v; prefs.edit { putBoolean(Prefs.SAVE_AUDIO, v) }
            }
        },
        {
            SettingRow(stringResource(R.string.corpus_delete), stringResource(R.string.corpus_delete_summary, files), enabled = files > 0,
                onClick = { confirm = true })
        },
        {
            SwitchRow(stringResource(R.string.speaker_check),
                stringResource(if (sample) R.string.speaker_check_summary else R.string.speaker_check_no_sample), check) { v ->
                check = v; prefs.edit { putBoolean(Prefs.SPEAKER_CHECK, v) }
            }
        },
        {
            SwitchRow(stringResource(R.string.mic_call), stringResource(R.string.mic_call_summary), call) { v ->
                call = v; prefs.edit { putBoolean(Prefs.MIC_CALL_PROCESSING, v) }
            }
        },
    )
}

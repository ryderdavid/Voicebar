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
    var vox by remember { mutableStateOf(com.ryderdavid.voicebar.voice.VoxLock.enabled(context)) }
    val voxPack = rememberPack(com.ryderdavid.voicebar.voice.VoxLock.pack)
    var voxAlways by remember { mutableStateOf(com.ryderdavid.voicebar.voice.VoxLock.mode(context) == com.ryderdavid.voicebar.voice.VoxLock.Mode.ALWAYS) }
    var voxHot by remember { mutableStateOf(com.ryderdavid.voicebar.voice.VoxLock.hotPause(context)) }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.corpus_delete_title)) },
        text = { Text(stringResource(R.string.corpus_delete_text, hoursMinutes(saved), files)) },
        confirmButton = {
            TextButton(onClick = { VoiceCorpus.clear(context); saved = 0; files = 0; confirm = false }) { Text(stringResource(R.string.corpus_delete_yes)) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
    val voxState = when (val st = voxPack) {
        is com.ryderdavid.voicebar.voice.ModelPack.State.Downloading -> stringResource(R.string.voxlock_downloading, (st.done * 100 / st.total.coerceAtLeast(1)).toInt())
        is com.ryderdavid.voicebar.voice.ModelPack.State.Failed -> stringResource(R.string.voxlock_failed, st.why)
        com.ryderdavid.voicebar.voice.ModelPack.State.Checking -> stringResource(R.string.voxlock_checking)
        else -> null
    }
    var colorMode by remember { mutableStateOf(prefs.getInt(Prefs.APP_COLOR_MODE, 0)) }
    var tapLogOn by remember { mutableStateOf(prefs.getBoolean(Prefs.TAP_LOG, true)) }
    var iconOn by remember { mutableStateOf(prefs.getBoolean(Prefs.APP_COLOR_ICON, false)) }
    var accentOn by remember { mutableStateOf(prefs.getBoolean(Prefs.APP_COLOR_ACCENT, false)) }
    var snapOn by remember { mutableStateOf(prefs.getBoolean(Prefs.APP_COLOR_SNAP, false)) }
    var follow by remember { mutableStateOf(prefs.getBoolean(Prefs.APP_COLOR_FOLLOW, false)) }
    return listOf(
        {
            ChoiceRow(stringResource(R.string.color_mode_title), listOf(
                stringResource(R.string.color_mode_edge) to stringResource(R.string.color_mode_edge_d),
                stringResource(R.string.color_mode_average) to stringResource(R.string.color_mode_average_d),
                stringResource(R.string.color_mode_median) to stringResource(R.string.color_mode_median_d),
                stringResource(R.string.color_mode_mode) to stringResource(R.string.color_mode_mode_d),
            ), colorMode) { colorMode = it; prefs.edit { putInt(Prefs.APP_COLOR_MODE, it) } }
        },
        {
            SwitchRow(stringResource(R.string.tap_log), stringResource(R.string.tap_log_summary), tapLogOn) { v ->
                tapLogOn = v; prefs.edit { putBoolean(Prefs.TAP_LOG, v) }
            }
        },
        {
            SwitchRow(stringResource(R.string.color_icon), stringResource(R.string.color_icon_summary), iconOn) { v ->
                iconOn = v; prefs.edit { putBoolean(Prefs.APP_COLOR_ICON, v) }
            }
        },
        {
            SwitchRow(stringResource(R.string.color_accent), stringResource(R.string.color_accent_summary), accentOn) { v ->
                accentOn = v; prefs.edit { putBoolean(Prefs.APP_COLOR_ACCENT, v) }
            }
        },
        {
            SwitchRow(stringResource(R.string.color_snap), stringResource(R.string.color_snap_summary), snapOn) { v ->
                snapOn = v; prefs.edit { putBoolean(Prefs.APP_COLOR_SNAP, v) }
            }
        },
        {
            SwitchRow(stringResource(R.string.color_follow), stringResource(R.string.color_follow_summary), follow) { v ->
                follow = v; prefs.edit { putBoolean(Prefs.APP_COLOR_FOLLOW, v) }
            }
        },
        {
            SwitchRow(stringResource(R.string.voxlock),
                (voxState?.let { "$it. " } ?: "") + stringResource(if (sample) R.string.voxlock_summary else R.string.voxlock_summary_no_sample), vox) { v ->
                vox = v; prefs.edit { putBoolean(Prefs.VOXLOCK, v) }
                if (v) com.ryderdavid.voicebar.voice.VoxLock.pack.download(context)
            }
        },
        {
            // voicebar-495c: VoxLock costs about a core while it runs: by default only when it's needed
            ChoiceRow(stringResource(R.string.voxlock_mode), listOf(
                stringResource(R.string.voxlock_mode_auto) to stringResource(R.string.voxlock_mode_auto_d),
                stringResource(R.string.voxlock_mode_always) to stringResource(R.string.voxlock_mode_always_d),
            ), if (voxAlways) 1 else 0, enabled = vox) { i ->
                voxAlways = i == 1
                prefs.edit { putString(Prefs.VOXLOCK_MODE, if (i == 1) Prefs.VOXLOCK_MODE_ALWAYS else Prefs.VOXLOCK_MODE_AUTOMATIC) }
            }
        },
        {
            SwitchRow(stringResource(R.string.voxlock_hot), stringResource(R.string.voxlock_hot_summary), voxHot, enabled = vox) { v ->
                voxHot = v; prefs.edit { putBoolean(Prefs.VOXLOCK_HOT_PAUSE, v) }
            }
        },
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

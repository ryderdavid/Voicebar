package com.ryderdavid.voicebar

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.ryderdavid.voicebar.voice.ModelPack
import com.ryderdavid.voicebar.voice.SmolLm
import com.ryderdavid.voicebar.voice.WordModels

/**
 * The words around, as one switch: on, the keyboard picks the model itself (SmolLM2 once it's here,
 * downloaded by itself on Wi-Fi; FUTO's built-in model until then). The row under it says which is
 * in use and how the download's going, with a button to download now or remove it.
 */
@Composable
fun WordModelRows(): List<@Composable () -> Unit> {
    val context = LocalContext.current
    val prefs = remember { Prefs.get(context) }
    var on by remember { mutableStateOf(WordModels.on(context)) }
    var dl by remember { mutableStateOf(SmolLm.pack.state) }
    var tick by remember { mutableStateOf(0) }
    DisposableEffect(Unit) {
        val stop = SmolLm.pack.observe { dl = it }
        if (dl == ModelPack.State.Idle && SmolLm.ready(context)) dl = ModelPack.State.Ready
        onDispose { stop() }
    }
    val mb = SmolLm.pack.total / 1_000_000
    val switch: @Composable () -> Unit = {
        SwitchRow(
            stringResource(R.string.word_model_switch),
            stringResource(if (on) R.string.word_model_switch_on else R.string.word_model_switch_off),
            checked = on,
        ) { v -> on = v; WordModels.setOn(context, v); if (v) WordModels.fetchIfDue(context) }
    }
    val status: @Composable () -> Unit = {
        @Suppress("UNUSED_EXPRESSION") tick
        val broken = prefs.getBoolean(Prefs.SMOL_BROKEN, false)
        val declined = prefs.getBoolean(Prefs.SMOL_DECLINED, false)
        val ready = dl == ModelPack.State.Ready
        Column {
            SettingRow(
                stringResource(R.string.word_model_status_title),
                when (val d = dl) {
                    ModelPack.State.Ready -> if (broken) stringResource(R.string.word_model_status_broken) else stringResource(R.string.word_model_status_smol, mb)
                    is ModelPack.State.Downloading -> stringResource(R.string.word_model_status_downloading, d.done / 1_000_000, d.total / 1_000_000)
                    ModelPack.State.Checking -> stringResource(R.string.word_model_status_checking)
                    is ModelPack.State.Failed -> stringResource(R.string.word_model_status_failed, d.why)
                    ModelPack.State.Idle -> if (declined) stringResource(R.string.word_model_status_declined) else stringResource(R.string.word_model_status_waiting, mb)
                },
                enabled = on,
                trailing = {
                    when {
                        ready && broken -> TextButton(onClick = { prefs.edit { remove(Prefs.SMOL_BROKEN) }; tick++ }, enabled = on) { Text(stringResource(R.string.word_model_try_again)) }
                        ready -> {}
                        dl is ModelPack.State.Downloading -> TextButton(onClick = { SmolLm.pack.cancel() }) { Text(stringResource(R.string.engine_pause)) }
                        dl == ModelPack.State.Checking -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        else -> FilledTonalButton(onClick = { WordModels.download(context); tick++ }, enabled = on) {
                            Text(stringResource(if (dl is ModelPack.State.Failed) R.string.engine_retry else R.string.word_model_download_now))
                        }
                    }
                },
            )
            (dl as? ModelPack.State.Downloading)?.let { d ->
                LinearProgressIndicator(
                    progress = { (d.done.toFloat() / d.total).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp),
                )
                Spacer(Modifier.height(14.dp))
            }
            if (ready) TextButton(
                onClick = { WordModels.remove(context); tick++ },
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            ) { Text(stringResource(R.string.word_model_smol_remove, mb)) }
        }
    }
    return listOf(switch, status)
}

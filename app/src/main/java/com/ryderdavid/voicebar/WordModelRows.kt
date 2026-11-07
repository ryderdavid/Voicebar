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
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.ryderdavid.voicebar.voice.ModelPack
import com.ryderdavid.voicebar.voice.SmolLm

/**
 * Which language model autocorrect and swipe typing weigh the words before with: none, FUTO's
 * small built-in one, or SmolLM2 (downloaded once, like Parakeet).
 */
@Composable
fun WordModelRows(): List<@Composable () -> Unit> {
    val context = LocalContext.current
    val prefs = remember { Prefs.get(context) }
    var model by remember { mutableStateOf(prefs.getString(Prefs.WORD_MODEL, Prefs.DEFAULT_WORD_MODEL) ?: Prefs.DEFAULT_WORD_MODEL) }
    var dl by remember { mutableStateOf(SmolLm.pack.state) }
    DisposableEffect(Unit) {
        val stop = SmolLm.pack.observe { dl = it }
        if (dl == ModelPack.State.Idle && SmolLm.ready(context)) dl = ModelPack.State.Ready
        onDispose { stop() }
    }
    fun choose(m: String) { model = m; prefs.edit { putString(Prefs.WORD_MODEL, m) } }
    val mb = SmolLm.pack.total / 1_000_000
    fun radio(m: String, title: Int, summary: Int): @Composable () -> Unit = {
        SettingRow(
            stringResource(title), stringResource(summary),
            leading = { RadioButton(selected = model == m, onClick = null) },
            onClick = { choose(m) }, role = Role.RadioButton,
        )
    }
    return listOf(
        radio(Prefs.WORD_MODEL_OFF, R.string.word_model_off, R.string.word_model_off_summary),
        // FUTO's model license asks for "Powered by FUTO Swipe" where people can see it: in the summary
        radio(Prefs.WORD_MODEL_FUTO, R.string.word_model_futo, R.string.word_model_futo_summary),
        {
            Column {
                val ready = dl == ModelPack.State.Ready
                SettingRow(
                    stringResource(R.string.word_model_smol),
                    when (val d = dl) {
                        ModelPack.State.Ready -> stringResource(R.string.word_model_smol_ready)
                        is ModelPack.State.Downloading -> stringResource(R.string.engine_parakeet_downloading, d.done / 1_000_000, d.total / 1_000_000)
                        ModelPack.State.Checking -> stringResource(R.string.engine_parakeet_checking)
                        is ModelPack.State.Failed -> d.why
                        ModelPack.State.Idle -> stringResource(R.string.word_model_smol_summary, mb)
                    },
                    leading = { RadioButton(selected = ready && model == Prefs.WORD_MODEL_SMOL, onClick = null, enabled = ready) },
                    trailing = {
                        when (dl) {
                            ModelPack.State.Ready -> {}
                            is ModelPack.State.Downloading -> TextButton(onClick = { SmolLm.pack.cancel() }) { Text(stringResource(R.string.engine_pause)) }
                            ModelPack.State.Checking -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                            else -> FilledTonalButton(onClick = { choose(Prefs.WORD_MODEL_SMOL); SmolLm.pack.download(context) }) {
                                Text(stringResource(if (dl is ModelPack.State.Failed) R.string.engine_retry else R.string.engine_download))
                            }
                        }
                    },
                    onClick = if (ready) ({ choose(Prefs.WORD_MODEL_SMOL) }) else null,
                    role = if (ready) Role.RadioButton else null,
                )
                (dl as? ModelPack.State.Downloading)?.let { d ->
                    LinearProgressIndicator(
                        progress = { (d.done.toFloat() / d.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(start = 72.dp, end = 16.dp),
                    )
                    Spacer(Modifier.height(14.dp))
                }
                if (ready) TextButton(
                    onClick = { SmolLm.pack.remove(context); if (model == Prefs.WORD_MODEL_SMOL) choose(Prefs.WORD_MODEL_FUTO) },
                    modifier = Modifier.padding(start = 60.dp, bottom = 6.dp),
                ) { Text(stringResource(R.string.word_model_smol_remove, mb)) }
            }
        },
    )
}

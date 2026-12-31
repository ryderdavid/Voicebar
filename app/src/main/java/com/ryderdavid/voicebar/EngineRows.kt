package com.ryderdavid.voicebar

import com.ryderdavid.voicebar.voice.LiveSpeech

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import com.ryderdavid.voicebar.voice.Parakeet

/** Parakeet's download as Compose state, following the shared downloader. */
@Composable
fun rememberParakeet(): com.ryderdavid.voicebar.voice.ModelPack.State {
    var s by remember { mutableStateOf(Parakeet.state) }
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val stop = Parakeet.observe { s = it }
        if (s == com.ryderdavid.voicebar.voice.ModelPack.State.Idle && Parakeet.ready(context)) s = com.ryderdavid.voicebar.voice.ModelPack.State.Ready
        onDispose { stop() }
    }
    return s
}

/** "Where speech becomes text": ElevenLabs or Gemini in the cloud, or Parakeet on the phone (downloaded once). */
@Composable
fun EngineRows(): List<@Composable () -> Unit> {
    val context = LocalContext.current
    val prefs = remember { Prefs.get(context) }
    var engine by remember { mutableStateOf(prefs.getString(Prefs.SPEECH_ENGINE, Prefs.ENGINE_ELEVENLABS) ?: Prefs.ENGINE_ELEVENLABS) }
    val dl = rememberParakeet()
    val cs = MaterialTheme.colorScheme
    fun choose(e: String) { engine = e; prefs.edit { putString(Prefs.SPEECH_ENGINE, e) } }
    val mb = Parakeet.TOTAL / 1_000_000
    return listOf<@Composable () -> Unit>(
        {
            SettingRow(
                stringResource(R.string.engine_eleven), stringResource(R.string.engine_eleven_summary),
                leading = { RowIcon(FluentIcons.Cloud, cs.tertiaryContainer, cs.onTertiaryContainer) },
                trailing = { RadioButton(selected = engine == Prefs.ENGINE_ELEVENLABS, onClick = null) },
                onClick = { choose(Prefs.ENGINE_ELEVENLABS) }, role = Role.RadioButton,
            )
        },
        {
            val hasKey = remember { com.ryderdavid.voicebar.voice.Secrets.has(context, com.ryderdavid.voicebar.voice.Secrets.GEMINI) }
            SettingRow(
                stringResource(R.string.engine_gemini),
                stringResource(if (hasKey) R.string.engine_gemini_summary else R.string.engine_gemini_needs_key),
                leading = { RowIcon(FluentIcons.Cloud, cs.secondaryContainer, cs.onSecondaryContainer) },
                trailing = { RadioButton(selected = engine == Prefs.ENGINE_GEMINI, onClick = null, enabled = hasKey) },
                onClick = if (hasKey) ({ choose(Prefs.ENGINE_GEMINI) }) else null, role = if (hasKey) Role.RadioButton else null,
            )
        },
    ) + LiveSpeech.entries.map { provider ->
        val row: @Composable () -> Unit = {
            val saved = com.ryderdavid.voicebar.voice.Secrets.has(context, provider.keyName)
            SettingRow(
                provider.title,
                if (saved) stringResource(R.string.live_cloud, provider.label) else stringResource(R.string.live_missing, provider.label),
                leading = { RowIcon(FluentIcons.Cloud, cs.secondaryContainer, cs.onSecondaryContainer) },
                trailing = { RadioButton(selected = engine == provider.id, onClick = null, enabled = saved) },
                onClick = if (saved) ({ choose(provider.id) }) else null, role = if (saved) Role.RadioButton else null,
            )
        }
        row
    } + listOf<@Composable () -> Unit>(
        {
            Column {
                val ready = dl == com.ryderdavid.voicebar.voice.ModelPack.State.Ready
                SettingRow(
                    stringResource(R.string.engine_parakeet),
                    when (dl) {
                        com.ryderdavid.voicebar.voice.ModelPack.State.Ready -> stringResource(R.string.engine_parakeet_ready)
                        is com.ryderdavid.voicebar.voice.ModelPack.State.Downloading -> stringResource(R.string.engine_parakeet_downloading, dl.done / 1_000_000, dl.total / 1_000_000)
                        com.ryderdavid.voicebar.voice.ModelPack.State.Checking -> stringResource(R.string.engine_parakeet_checking)
                        is com.ryderdavid.voicebar.voice.ModelPack.State.Failed -> dl.why
                        com.ryderdavid.voicebar.voice.ModelPack.State.Idle -> stringResource(R.string.engine_parakeet_summary, mb)
                    },
                    leading = { RowIcon(FluentIcons.Smartphone, cs.primaryContainer, cs.onPrimaryContainer) },
                    trailing = {
                        when (dl) {
                            com.ryderdavid.voicebar.voice.ModelPack.State.Ready -> RadioButton(selected = engine == Prefs.ENGINE_PARAKEET, onClick = null)
                            is com.ryderdavid.voicebar.voice.ModelPack.State.Downloading -> TextButton(onClick = { Parakeet.cancel() }) { Text(stringResource(R.string.engine_pause)) }
                            com.ryderdavid.voicebar.voice.ModelPack.State.Checking -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                            else -> FilledTonalButton(onClick = { choose(Prefs.ENGINE_PARAKEET); Parakeet.download(context) }) {
                                Text(stringResource(if (dl is com.ryderdavid.voicebar.voice.ModelPack.State.Failed) R.string.engine_retry else R.string.engine_download))
                            }
                        }
                    },
                    onClick = if (ready) ({ choose(Prefs.ENGINE_PARAKEET) }) else null,
                    role = if (ready) Role.RadioButton else null,
                )
                if (dl is com.ryderdavid.voicebar.voice.ModelPack.State.Downloading) {
                    LinearProgressIndicator(
                        progress = { (dl.done.toFloat() / dl.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(start = 72.dp, end = 16.dp),
                    )
                    Spacer(Modifier.height(14.dp))
                }
                if (ready) TextButton(
                    onClick = { Parakeet.remove(context); if (engine == Prefs.ENGINE_PARAKEET) choose(Prefs.ENGINE_ELEVENLABS) },
                    modifier = Modifier.padding(start = 60.dp, bottom = 6.dp),
                ) { Text(stringResource(R.string.engine_remove, mb)) }
            }
        },
    )
}


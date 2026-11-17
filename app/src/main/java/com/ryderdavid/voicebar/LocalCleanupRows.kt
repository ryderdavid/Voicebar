package com.ryderdavid.voicebar

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhoneAndroid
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
import com.ryderdavid.voicebar.voice.LocalLm
import com.ryderdavid.voicebar.voice.ModelPack
import com.ryderdavid.voicebar.voice.OfflineCleanup

/** What "Try it" cleans: filler, a spoken correction and a pause in the middle. */
private const val TRY_SAMPLE = "um so I was thinking we could meet on Tuesday no wait Wednesday. At like three if that works for you"

/**
 * Cleanup on this phone: Gemma 4 E2B, downloaded once (like Parakeet), and when to use it: only when
 * there's no connection or key, always, or never.
 */
@Composable
fun LocalCleanupRows(enabled: Boolean): List<@Composable () -> Unit> {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val prefs = remember { Prefs.get(context) }
    val cs = MaterialTheme.colorScheme
    var mode by remember { mutableStateOf(OfflineCleanup.mode(context)) }
    var dl by remember { mutableStateOf(LocalLm.pack.state) }
    DisposableEffect(Unit) {
        val stop = LocalLm.pack.observe { dl = it }
        if (dl == ModelPack.State.Idle && LocalLm.ready(context)) dl = ModelPack.State.Ready
        onDispose { stop() }
    }
    val ready = dl == ModelPack.State.Ready
    // "Try it": a sample cleaned on the phone, with how long it took (the first one includes loading)
    var trial by remember { mutableStateOf<String?>(null) }
    val trying = stringResource(R.string.local_cleanup_trying)
    fun tryIt() {
        trial = trying
        Thread({
            val t0 = android.os.SystemClock.uptimeMillis()
            val c = com.ryderdavid.voicebar.voice.LocalCleaner(context)
            val out = runCatching { c.clean(TRY_SAMPLE) }.getOrNull()
            val s = (android.os.SystemClock.uptimeMillis() - t0) / 100 / 10.0
            val line = if (out != null) resources.getString(R.string.local_cleanup_tried, out, s, com.ryderdavid.voicebar.voice.LocalLm.backend ?: "?")
                else resources.getString(R.string.local_cleanup_try_failed, c.problem ?: "no reply")
            android.os.Handler(android.os.Looper.getMainLooper()).post { trial = line }
        }, "voicebar-local-try").start()
    }
    val mb = LocalLm.pack.total / 1_000_000
    fun choose(m: String) { mode = m; prefs.edit { putString(Prefs.LOCAL_CLEANUP, m) } }
    fun radio(m: String, title: Int, summary: Int): @Composable () -> Unit = {
        SettingRow(
            stringResource(title), stringResource(summary), enabled = enabled && ready,
            leading = { RadioButton(selected = mode == m, onClick = null, enabled = enabled && ready) },
            onClick = if (enabled && ready) ({ choose(m) }) else null, role = Role.RadioButton,
        )
    }
    return listOf(
        {
            Column {
                SettingRow(
                    stringResource(R.string.local_cleanup_model),
                    when (val d = dl) {
                        ModelPack.State.Ready -> trial ?: stringResource(R.string.local_cleanup_ready)
                        is ModelPack.State.Downloading -> stringResource(R.string.engine_parakeet_downloading, d.done / 1_000_000, d.total / 1_000_000)
                        ModelPack.State.Checking -> stringResource(R.string.engine_parakeet_checking)
                        is ModelPack.State.Failed -> d.why
                        ModelPack.State.Idle -> stringResource(R.string.local_cleanup_summary, mb)
                    },
                    enabled = enabled,
                    leading = { RowIcon(Icons.Rounded.PhoneAndroid, cs.surfaceContainerHighest, cs.onSurfaceVariant) },
                    trailing = {
                        when (dl) {
                            ModelPack.State.Ready -> {}
                            is ModelPack.State.Downloading -> TextButton(onClick = { LocalLm.pack.cancel() }) { Text(stringResource(R.string.engine_pause)) }
                            ModelPack.State.Checking -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                            else -> FilledTonalButton(onClick = { LocalLm.pack.download(context) }, enabled = enabled) {
                                Text(stringResource(if (dl is ModelPack.State.Failed) R.string.engine_retry else R.string.engine_download))
                            }
                        }
                    },
                )
                (dl as? ModelPack.State.Downloading)?.let { d ->
                    LinearProgressIndicator(
                        progress = { (d.done.toFloat() / d.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(start = 72.dp, end = 16.dp),
                    )
                    Spacer(Modifier.height(14.dp))
                }
                if (ready) androidx.compose.foundation.layout.Row(Modifier.padding(start = 60.dp, bottom = 6.dp)) {
                    TextButton(onClick = { tryIt() }, enabled = trial != trying) { Text(stringResource(R.string.local_cleanup_try)) }
                    TextButton(onClick = { LocalLm.release(); LocalLm.pack.remove(context); trial = null }) { Text(stringResource(R.string.local_cleanup_remove, mb)) }
                }
            }
        },
        radio(Prefs.LOCAL_CLEANUP_FALLBACK, R.string.local_cleanup_fallback, R.string.local_cleanup_fallback_summary),
        radio(Prefs.LOCAL_CLEANUP_ALWAYS, R.string.local_cleanup_always, R.string.local_cleanup_always_summary),
        radio(Prefs.LOCAL_CLEANUP_OFF, R.string.local_cleanup_off, R.string.local_cleanup_off_summary),
    )
}

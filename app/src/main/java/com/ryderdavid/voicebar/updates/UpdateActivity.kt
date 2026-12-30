package com.ryderdavid.voicebar.updates

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ryderdavid.voicebar.FluentIcons
import com.ryderdavid.voicebar.PillButton
import com.ryderdavid.voicebar.R
import com.ryderdavid.voicebar.RisingSheet
import com.ryderdavid.voicebar.VoicebarTheme

/** Asks whether to update, and does it. Opened by the notification, or from Settings to look for a release. */
class UpdateActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) take(intent)
        val installed = UpdateNotice.installed(this)
        setContent { VoicebarTheme { UpdateSheet(Updater.state, installed, { Updater.start(this, it) }, { Updater.look(this) }, ::finish,
            confirm = { Updater.confirm(this) }, later = { Updater.later(this); finish() }) } }
    }

    override fun onStart() { super.onStart(); Updater.visible = true }
    override fun onStop() { Updater.visible = false; super.onStop() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent) {
        val release = Release.of(intent.getStringExtra(VERSION), intent.getStringExtra(NOTE))?.takeIf { it.newerThan(UpdateNotice.installed(this)) }
        if (release == null) return Updater.look(this)
        Updater.offer(release)
        if (intent.getBooleanExtra(GO, false)) { if (Updater.state is Updater.State.Asking) Updater.confirm(this) else Updater.start(this, release) }
    }

    companion object {
        const val VERSION = "version"
        const val NOTE = "note"
        /** "Update" was already tapped in the notification. */
        const val GO = "go"
        fun intent(context: Context, release: Release? = null): Intent = Intent(context, UpdateActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(VERSION, release?.version).putExtra(NOTE, release?.note)
    }
}

@Composable
internal fun UpdateSheet(state: Updater.State, installed: String, update: (Release) -> Unit, look: () -> Unit, close: () -> Unit, confirm: () -> Unit = {}, later: () -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    val release = when (state) {
        is Updater.State.Ready -> state.release
        is Updater.State.Loading -> state.release
        is Updater.State.Installing -> state.release
        is Updater.State.Asking -> state.release
        is Updater.State.Failed -> state.release
        else -> null
    }
    val title = if (release != null) stringResource(R.string.update_offer, release.version) else stringResource(R.string.update_title)
    RisingSheet(FluentIcons.Download, title, stringResource(R.string.update_installed, installed), close) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 16.dp)) {
            val text = when (state) {
                is Updater.State.Looking -> stringResource(R.string.update_looking)
                is Updater.State.Current -> stringResource(R.string.update_current)
                is Updater.State.Ready -> state.release.note.ifBlank { stringResource(R.string.update_offer_text) }
                is Updater.State.Loading -> stringResource(R.string.update_loading, (state.share * 100).toInt())
                is Updater.State.Installing -> stringResource(R.string.update_installing)
                is Updater.State.Asking -> stringResource(R.string.update_asking)
                is Updater.State.Failed -> stringResource(R.string.update_failed)
            }
            Text(text, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
            if (state is Updater.State.Loading) {
                Spacer(Modifier.height(14.dp))
                LinearProgressIndicator(progress = { state.share }, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when (state) {
                    is Updater.State.Ready -> {
                        PillButton(stringResource(R.string.update_now), filled = true, modifier = Modifier.weight(1.6f)) { update(state.release) }
                        PillButton(stringResource(R.string.update_later), filled = false, modifier = Modifier.weight(1f), onClick = close)
                    }
                    is Updater.State.Asking -> {
                        PillButton(stringResource(R.string.update_continue), filled = true, modifier = Modifier.weight(1.6f), onClick = confirm)
                        PillButton(stringResource(R.string.update_later), filled = false, modifier = Modifier.weight(1f), onClick = later)
                    }
                    is Updater.State.Failed -> PillButton(stringResource(R.string.update_again), filled = true, modifier = Modifier.weight(1f)) {
                        state.release?.let(update) ?: look()
                    }
                    else -> PillButton(stringResource(R.string.tune_close), filled = false, modifier = Modifier.weight(1f), onClick = close)
                }
            }
        }
    }
}

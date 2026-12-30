package com.ryderdavid.voicebar.report

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.ryderdavid.voicebar.FluentIcons
import com.ryderdavid.voicebar.PillButton
import com.ryderdavid.voicebar.R
import com.ryderdavid.voicebar.RisingSheet
import com.ryderdavid.voicebar.VoicebarTheme
import com.ryderdavid.voicebar.extensions.ContactCard
import com.ryderdavid.voicebar.updates.Push
import kotlinx.coroutines.delay

/**
 * "File an issue" (comma held, up): say or type what's wrong. Below the text it shows what will be published
 * once personal details are out, since the issue is public.
 */
class ReportActivity : ComponentActivity() {
    private var draft = ""
    private var sent = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Reports.connect(this)
        val own = ContactCard.read(this)
        val connected = Reports.connected(this)
        val facts = Reports.facts(this).entries.joinToString(" · ") { "${it.key} ${it.value}" }
        draft = Reports.draft(this)
        setContent { VoicebarTheme { ReportSheet(connected, facts, { Redactor.redact(it, own) }, ::send, ::finish, draft) { draft = it } } }
    }

    /** Every way of closing the sheet comes through here, and before a new one reads the draft (onStop may be later). */
    override fun onPause() {
        super.onPause()
        if (!sent) Reports.keepDraft(this, draft)
    }

    private fun send(text: String) {
        if (Reports.connected(this)) {
            Reports.file(this, text)
            Push.start(this)
            Toast.makeText(this, R.string.report_sent, Toast.LENGTH_LONG).show()
        } else {
            runCatching { startActivity(Reports.browser(this, text)) }
                .onFailure { Toast.makeText(this, R.string.report_no_browser, Toast.LENGTH_LONG).show(); return }
        }
        sent = true // the keyboard may still finish a word on the way out: that mustn't bring the text back
        Reports.keepDraft(this, "")
        finish()
    }

    companion object {
        fun intent(context: Context) = Intent(context, ReportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

@Composable
internal fun ReportSheet(connected: Boolean, facts: String, redact: (String) -> String, send: (String) -> Unit, close: () -> Unit,
    start: String = "", changed: (String) -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    // with the cursor, which would otherwise be in front of a text the sheet opens with
    var draft by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    val typed = draft.text.trim()
    val published = remember(typed) { redact(typed) }
    val focus = remember { FocusRequester() }
    // the answer comes as a notification, so ask for those the first time; the report goes out either way
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { send(published) }
    val context = androidx.compose.ui.platform.LocalContext.current
    RisingSheet(FluentIcons.Bug, stringResource(R.string.report_title), stringResource(R.string.report_public), close) {
        // in here, since the field exists only once the sheet rises; and the window needs a moment to take the keyboard
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(Unit) { delay(250); runCatching { focus.requestFocus() }; keyboard?.show() }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp)) {
            // what's above the button scrolls, so the button stays in reach on a short screen with the keyboard open
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                TextField(
                    value = draft, onValueChange = { draft = if (it.text.length <= 4000) it else it.copy(text = it.text.take(4000)); changed(draft.text) },
                    placeholder = { Text(stringResource(R.string.report_hint)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp).focusRequester(focus),
                    shape = RoundedCornerShape(20.dp), minLines = 3, maxLines = 8,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = cs.surfaceContainerHighest, unfocusedContainerColor = cs.surfaceContainerHighest),
                )
                if (published != typed) {
                    Spacer(Modifier.height(12.dp))
                    Surface(shape = RoundedCornerShape(16.dp), color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer) {
                        Column(Modifier.fillMaxWidth().heightIn(max = 140.dp).verticalScroll(rememberScrollState()).padding(14.dp)) {
                            Text(stringResource(R.string.report_published_as), style = MaterialTheme.typography.labelMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(published, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.report_facts, facts), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(if (connected) R.string.report_note else R.string.report_note_browser),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            Row {
                PillButton(stringResource(if (connected) R.string.report_send else R.string.report_open_github), filled = true,
                    modifier = Modifier.weight(1f), enabled = typed.length >= 3) {
                    val notices = Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                    if (connected && !notices) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else send(published)
                }
            }
        }
    }
}

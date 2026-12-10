package com.ryderdavid.voicebar

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.ryderdavid.voicebar.tuning.TapStats
import com.ryderdavid.voicebar.tuning.TuneAssistant
import com.ryderdavid.voicebar.tuning.Tuning
import com.ryderdavid.voicebar.tuning.TuningBoot
import com.ryderdavid.voicebar.tuning.TuningStore
import com.ryderdavid.voicebar.voice.ElevenLabsTranscriber
import com.ryderdavid.voicebar.voice.MicRecorder
import com.ryderdavid.voicebar.voice.Secrets
import com.ryderdavid.voicebar.voice.Transcriber
import com.ryderdavid.voicebar.voice.UsageLog
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * "Tune Voicebar": a sheet that rises over whatever app you're in. Say or type what isn't working;
 * the assistant answers in plain words with the change it would make, and a check or a cross
 * decides it. An accepted change is saved as a new tuning version and used at once.
 */
class TuneActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        @Suppress("DEPRECATION")
        val session = lastCustomNonConfigurationInstance as? TuneSession ?: TuneSession(applicationContext)
        this.session = session
        setContent { VoicebarTheme { TuneSheet(session, onClose = { finish() }) } }
    }

    private var session: TuneSession? = null
    @Deprecated("Deprecated in Java")
    override fun onRetainCustomNonConfigurationInstance(): Any? = session

    override fun onDestroy() {
        if (isFinishing) session?.close()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out)
    }

    companion object {
        fun intent(context: Context) = Intent(context, TuneActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** The conversation and its work, kept across a rotation. */
class TuneSession(
    private val context: Context,
    /** Other addresses for the thinking models (tests). */
    private val assistantUrls: Map<TuneAssistant.Brain, String> = emptyMap(),
    /** The recognizer for a spoken request; swapped in tests. */
    private val recognizer: ((key: String, client: OkHttpClient) -> Transcriber)? = null,
    private val microphone: (() -> com.ryderdavid.voicebar.voice.AudioSource)? = null,
) {
    enum class State { PENDING, ACCEPTED, DECLINED, UNDONE }

    sealed class Msg {
        class User(val text: String) : Msg()
        /** [note]: a quiet line under the answer (another model stepped in). */
        class Assistant(val text: String, val proposal: TuneAssistant.Proposal?, val note: String? = null) : Msg() {
            var state by mutableStateOf(State.PENDING)
            var savedAs: TuningStore.Profile? = null
        }
        class Problem(val text: String) : Msg()
    }

    val messages = mutableStateListOf<Msg>()
    var busy by mutableStateOf(false); private set
    var listening by mutableStateOf(false); private set
    var level by mutableFloatStateOf(0f); private set
    /** What's being heard, while listening. */
    var heard by mutableStateOf(""); private set
    var profileName by mutableStateOf(""); private set

    val store = TuningBoot.store(context)
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(150, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS).build()
    private var closed = false

    val hasKey get() = TuneAssistant.Brain.entries.any { Secrets.has(context, it.secret) }
    val canListen get() = Secrets.has(context, Secrets.ELEVENLABS)

    init { refreshProfile() }

    private fun refreshProfile() {
        profileName = store.get(store.activeId())?.let { "${it.id} · ${it.name}" } ?: context.getString(R.string.tune_built_in)
    }

    fun send(text: String) {
        val said = text.trim()
        if (said.isEmpty() || busy) return
        messages += Msg.User(said)
        busy = true
        val turns = turns()
        // the model picked in Settings first, then the others there's a key for
        val keys = TuneAssistant.Brain.order(TuneAssistant.Brain.of(Prefs.get(context).getString(Prefs.TUNE_MODEL, null)))
            .mapNotNull { b -> Secrets.get(context, b.secret)?.takeIf { it.isNotBlank() }?.let { b to it } }
        work.execute {
            val inUse = store.activeValues()
            val evidence = if (Prefs.get(context).getBoolean(Prefs.TAP_LOG, true)) TapStats.read(File(context.filesDir, "taplog.jsonl")).evidence() else ""
            val situation = TuneAssistant.situation(store.get(store.activeId())?.name ?: "built-in", inUse, evidence)
            val result = TuneAssistant.ask(client, keys, turns, situation, inUse, assistantUrls)
            if (result is TuneAssistant.Result.Ok) UsageLog.of(context).addClaude(result.brain.model, result.inputTokens, result.outputTokens)
            main.post {
                if (closed) return@post
                busy = false
                when (result) {
                    is TuneAssistant.Result.Ok -> {
                        AppLog.log("tuning", "assistant: " + (result.reply.proposal?.let { p -> "proposed \"${p.name}\": " + p.changes.joinToString { "${it.id}=${Tuning.show(it.value).take(40)}" } } ?: "no proposal") +
                            " (${result.brain.id}" + (result.instead?.let { " after ${it.id} failed" } ?: "") + ", ${result.inputTokens} in, ${result.outputTokens} out)")
                        messages += Msg.Assistant(result.reply.text, result.reply.proposal,
                            result.instead?.let { context.getString(R.string.tune_answered_by, result.brain.label, it.label) })
                    }
                    is TuneAssistant.Result.Failed -> { AppLog.log("tuning", "assistant failed: ${result.message}" + if (result.detail.isEmpty()) "" else " (${result.detail.take(300)})"); messages += Msg.Problem(result.message) }
                }
            }
        }
    }

    /** The conversation as the model is told it: its own proposals spelled out, and what became of each. */
    private fun turns(): List<TuneAssistant.Turn> = messages.flatMap { m ->
        when (m) {
            is Msg.User -> listOf(TuneAssistant.Turn(true, m.text))
            is Msg.Problem -> emptyList()
            is Msg.Assistant -> {
                val p = m.proposal
                val said = m.text + (p?.let { "\n[You proposed \"${it.name}\": " + it.changes.joinToString("; ") { c -> "${c.id} = ${Tuning.show(c.value)}" } + "]" } ?: "")
                val outcome = when {
                    p == null -> null
                    m.state == State.ACCEPTED -> "[The person accepted that proposal. It is saved and in use.]"
                    m.state == State.DECLINED -> "[The person declined that proposal. Nothing changed.]"
                    m.state == State.UNDONE -> "[The person accepted that proposal, then undid it. The earlier values are back in use.]"
                    else -> "[The person hasn't decided on that proposal yet.]"
                }
                listOfNotNull(TuneAssistant.Turn(false, said), outcome?.let { TuneAssistant.Turn(true, it) })
            }
        }
    }

    fun accept(m: Msg.Assistant) {
        val p = m.proposal ?: return
        if (m.state != State.PENDING) return
        val request = messages.take(messages.indexOf(m)).filterIsInstance<Msg.User>().lastOrNull()?.text.orEmpty()
        val saved = store.adopt(p.name, p.summary, p.values, p.notes, request)
        m.savedAs = saved
        m.state = State.ACCEPTED
        AppLog.log("tuning", if (saved != null) "accepted: saved as ${saved.id} \"${saved.name}\"" else "accepted, but nothing differed from the values in use")
        refreshProfile()
    }

    fun decline(m: Msg.Assistant) { if (m.state == State.PENDING) m.state = State.DECLINED }

    /** Back to the version this one was made from; the undone version stays in the list. */
    fun undo(m: Msg.Assistant) {
        val saved = m.savedAs ?: return
        if (m.state != State.ACCEPTED) return
        store.activate(saved.parent)
        m.state = State.UNDONE
        AppLog.log("tuning", "undone: back to ${saved.parent}")
        refreshProfile()
    }

    // ---- speaking instead of typing

    private var mic: com.ryderdavid.voicebar.voice.AudioSource? = null
    private var transcriber: Transcriber? = null
    private var committed = ""

    fun startListening() {
        if (listening || busy) return
        val key = Secrets.get(context, Secrets.ELEVENLABS) ?: return
        committed = ""; heard = ""
        val t = recognizer?.invoke(key, client) ?: ElevenLabsTranscriber(key, client, onAudio = { ms -> UsageLog.of(context).addAudio(ms) })
        t.start(object : Transcriber.Listener {
            override fun onPartial(text: String) { main.post { if (listening) heard = join(committed, text) } }
            override fun onCommitted(text: String) { main.post { committed = join(committed, text); heard = committed } }
            override fun onError(message: String) { main.post { if (listening) { stopCapture(); messages += Msg.Problem(message) } } }
        })
        val recorder = microphone?.invoke() ?: MicRecorder.forSettings(context)
        if (!recorder.start({ pcm -> t.send(pcm) }, { l -> main.post { level = l } })) {
            t.cancel(); messages += Msg.Problem(context.getString(R.string.tune_mic_busy)); return
        }
        mic = recorder; transcriber = t; listening = true
    }

    /** Stops listening; what was said is sent once the last words are in. */
    fun finishListening(send: Boolean = true) {
        if (!listening) return
        val t = transcriber
        stopCapture()
        if (!send) { t?.cancel(); return }
        busy = true
        t?.finish { main.post { busy = false; val said = heard.ifBlank { committed }; heard = ""; if (!closed) send(said) } }
    }

    private fun stopCapture() {
        mic?.stop(); mic = null; transcriber = null
        listening = false; level = 0f
    }

    private fun join(a: String, b: String) = listOf(a.trim(), b.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    fun close() {
        closed = true
        mic?.stop(); transcriber?.cancel()
        work.shutdownNow()
    }
}

@Composable
private fun TuneSheet(session: TuneSession, onClose: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val scrim by animateFloatAsState(if (shown) 0.38f else 0f, ExpressiveMotion.effects(), label = "scrim")
    var draft by remember { mutableStateOf(TextFieldValue("")) }
    val focus = remember { FocusRequester() }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) session.startListening() }
    fun listen() {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) session.startListening()
        else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }
    fun send() { val text = draft.text; if (text.isNotBlank() && !session.busy) { session.send(text); draft = TextFieldValue("") } }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = scrim))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(shown, enter = slideInVertically(ExpressiveMotion.spatial()) { it / 3 } + fadeIn(ExpressiveMotion.effects())) {
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = cs.surfaceContainerLow,
                modifier = Modifier.statusBarsPadding().padding(top = 24.dp).imePadding().widthIn(max = 640.dp).fillMaxWidth()
                    .clickable(remember { MutableInteractionSource() }, indication = null) {},
            ) {
                Column(Modifier.navigationBarsPadding().animateContentSize(ExpressiveMotion.spatial())) {
                    Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(width = 32.dp, height = 4.dp).clip(CircleShape).background(cs.outlineVariant))
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
                            Icon(FluentIcons.AutoAwesome, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.tune_title), style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                            Text(stringResource(R.string.tune_using, session.profileName), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1)
                        }
                        IconButton(onClick = onClose) { Icon(FluentIcons.Close, stringResource(R.string.tune_close), tint = cs.onSurfaceVariant) }
                    }
                    when {
                        !session.hasKey -> NoKey(onClose)
                        else -> {
                            Conversation(session, Modifier.weight(1f, fill = false)) { example -> session.send(example) }
                            Mentions(draft) { draft = it }
                            Composer(session, draft, { draft = it }, focus, ::send, ::listen)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoKey(onClose: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
        Text(stringResource(R.string.tune_no_key), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(12.dp))
        PillButton(stringResource(R.string.tune_open_keys), filled = true) {
            context.startActivity(Intent(context, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_PAGE, Page.KEYS.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            onClose()
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Conversation(session: TuneSession, modifier: Modifier, onExample: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val count = session.messages.size + if (session.busy) 1 else 0
    LaunchedEffect(count) { if (count > 0) list.animateScrollToItem(count - 1) }
    if (session.messages.isEmpty() && !session.busy) {
        Column(modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text(stringResource(R.string.tune_intro), style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
            Spacer(Modifier.height(12.dp))
            val examples = listOf(R.string.tune_example_1, R.string.tune_example_2, R.string.tune_example_3, R.string.tune_example_4)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (e in examples) { val text = stringResource(e); AssistChip(onClick = { onExample(text) }, label = { Text(text) }) }
            }
        }
        return
    }
    LazyColumn(modifier.fillMaxWidth().heightIn(max = 460.dp), state = list,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(session.messages) { _, m ->
            when (m) {
                is TuneSession.Msg.User -> Bubble(m.text, mine = true)
                is TuneSession.Msg.Problem -> Bubble(m.text, mine = false, problem = true)
                is TuneSession.Msg.Assistant -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Bubble(m.text, mine = false)
                    m.note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp)) }
                    m.proposal?.let { ProposalCard(session, m, it) }
                }
            }
        }
        if (session.busy) item { Thinking() }
    }
}

@Composable
private fun Bubble(text: String, mine: Boolean, problem: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val enter = remember { Animatable(0.92f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, ExpressiveMotion.fastSpatial()) }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        val shape = if (mine) RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp) else RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)
        Surface(
            shape = shape,
            color = when { problem -> cs.errorContainer; mine -> cs.primary; else -> cs.surfaceContainerHighest },
            modifier = Modifier.widthIn(max = 480.dp).padding(start = if (mine) 40.dp else 0.dp, end = if (mine) 0.dp else 24.dp)
                .graphicsLayer { scaleX = enter.value; scaleY = enter.value; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (mine) 1f else 0f, 1f) },
        ) {
            Text(text, style = MaterialTheme.typography.bodyLarge,
                color = when { problem -> cs.onErrorContainer; mine -> cs.onPrimary; else -> cs.onSurface },
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
        }
    }
}

/** What would change, in plain words, with the check and the cross. */
@Composable
private fun ProposalCard(session: TuneSession, m: TuneSession.Msg.Assistant, p: TuneAssistant.Proposal) {
    val cs = MaterialTheme.colorScheme
    var numbers by remember { mutableStateOf(false) }
    val decided = m.state != TuneSession.State.PENDING
    Surface(shape = RoundedCornerShape(24.dp), color = if (m.state == TuneSession.State.ACCEPTED) cs.secondaryContainer else cs.surfaceBright,
        modifier = Modifier.fillMaxWidth().animateContentSize(ExpressiveMotion.spatial())) {
        Column(Modifier.padding(16.dp)) {
            Text(p.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
            if (p.summary.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(p.summary, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
            Spacer(Modifier.height(10.dp))
            for (c in p.changes) {
                val spec = Tuning.spec(c.id) ?: continue
                Row(Modifier.padding(vertical = 4.dp)) {
                    Box(Modifier.padding(top = 7.dp).size(6.dp).clip(CircleShape).background(cs.primary))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(c.note.ifBlank { spec.label }, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                        if (numbers) Text(changeLine(spec, session.store.activeValues()[c.id].takeIf { !decided } ?: m.savedAs?.changes?.firstOrNull { it.id == c.id }?.from ?: spec.default, c.value),
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            }
            TextButton(onClick = { numbers = !numbers }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) {
                Text(stringResource(if (numbers) R.string.tune_hide_details else R.string.tune_show_details), style = MaterialTheme.typography.labelMedium)
            }
            when (m.state) {
                TuneSession.State.PENDING -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(stringResource(R.string.tune_apply), filled = true, icon = FluentIcons.Check, modifier = Modifier.weight(1.6f)) { session.accept(m) }
                    PillButton(stringResource(R.string.tune_decline), filled = false, icon = FluentIcons.Close, modifier = Modifier.weight(1f)) { session.decline(m) }
                }
                TuneSession.State.ACCEPTED -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(FluentIcons.CheckCircle, null, tint = cs.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(m.savedAs?.let { stringResource(R.string.tune_saved_as, it.id) } ?: stringResource(R.string.tune_nothing_new),
                        style = MaterialTheme.typography.labelLarge, color = cs.onSecondaryContainer, modifier = Modifier.weight(1f))
                    if (m.savedAs != null) TextButton(onClick = { session.undo(m) }) { Text(stringResource(R.string.tune_undo)) }
                }
                TuneSession.State.DECLINED -> Text(stringResource(R.string.tune_declined), style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                TuneSession.State.UNDONE -> Text(stringResource(R.string.tune_undone), style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
            }
        }
    }
}

/** "Label: was → now" for people who want the numbers. */
internal fun changeLine(spec: Tuning.Spec, from: Any?, to: Any?): String =
    if (spec.kind == Tuning.Kind.TEXT) spec.label + ": " + (to as? String).orEmpty().ifBlank { "(none)" }
    else "${spec.label}: ${Tuning.show(from)} → ${Tuning.show(to)}"

/** A pill that squares its corners a little and sinks under the finger, on Expressive's fast spring. */
@Composable
internal fun PillButton(text: String, filled: Boolean, modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val corner by animateDpAsState(if (pressed) 12.dp else 24.dp, ExpressiveMotion.fastSpatial(), label = "pill corner")
    val size by animateFloatAsState(if (pressed) 0.97f else 1f, ExpressiveMotion.fastSpatial(), label = "pill size")
    Surface(
        shape = RoundedCornerShape(corner),
        color = if (filled) cs.primary else cs.surfaceContainerHighest,
        contentColor = if (filled) cs.onPrimary else cs.onSurface,
        modifier = modifier.height(48.dp).scale(size).clip(RoundedCornerShape(corner))
            .clickable(interaction, androidx.compose.material3.ripple(), enabled = enabled, onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) { Icon(icon, null, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/** Three dots that swell in turn while the assistant thinks. */
@Composable
private fun Thinking() {
    val cs = MaterialTheme.colorScheme
    val t = rememberInfiniteTransition(label = "thinking")
    val label = stringResource(R.string.tune_thinking)
    Surface(shape = RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp), color = cs.surfaceContainerHighest, modifier = Modifier.semantics { contentDescription = label }) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            for (i in 0..2) {
                val s by t.animateFloat(0.6f, 1.15f, infiniteRepeatable(tween(520, delayMillis = i * 140), RepeatMode.Reverse), label = "dot$i")
                Box(Modifier.size(8.dp).scale(s).clip(CircleShape).background(cs.primary.copy(alpha = 0.35f + 0.55f * (s - 0.6f) / 0.55f)))
            }
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
    }
}

/** Typing "@" offers the areas to point the assistant at: "@Swipe typing picks odd words". */
@Composable
private fun Mentions(draft: TextFieldValue, onChange: (TextFieldValue) -> Unit) {
    val cursor = draft.selection.end.coerceIn(0, draft.text.length)
    val at = draft.text.lastIndexOf('@', (cursor - 1).coerceAtLeast(0)).takeIf { it >= 0 && it < cursor && (it == 0 || draft.text[it - 1].isWhitespace()) }
    val typed = at?.let { draft.text.substring(it + 1, cursor) }?.takeIf { '\n' !in it && it.length <= 24 }
    val matches = if (typed == null) emptyList() else Tuning.areas.filter { a -> typed.isBlank() || a.label.startsWith(typed, ignoreCase = true) || a.label.split(' ').any { it.startsWith(typed, ignoreCase = true) } }
        .filter { !it.label.equals(typed, ignoreCase = true) }
    AnimatedVisibility(matches.isNotEmpty(), enter = fadeIn(ExpressiveMotion.effects()) + scaleIn(ExpressiveMotion.fastSpatial(), initialScale = 0.9f), exit = fadeOut(ExpressiveMotion.effects())) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (a in matches) AssistChip(
                onClick = {
                    val start = at ?: return@AssistChip
                    val text = draft.text.substring(0, start) + "@" + a.label + " " + draft.text.substring(cursor)
                    onChange(TextFieldValue(text, TextRange(start + a.label.length + 2)))
                },
                label = { Text(a.label) },
                leadingIcon = { Icon(FluentIcons.AlternateEmail, null, modifier = Modifier.size(18.dp)) },
            )
        }
    }
}

@Composable
private fun Composer(session: TuneSession, draft: TextFieldValue, onDraft: (TextFieldValue) -> Unit, focus: FocusRequester, send: () -> Unit, listen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    DisposableEffect(Unit) { onDispose { session.finishListening(send = false) } }
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
        TextField(
            value = if (session.listening) TextFieldValue(session.heard) else draft,
            onValueChange = { if (!session.listening) onDraft(it) },
            readOnly = session.listening,
            placeholder = { Text(stringResource(if (session.listening) R.string.tune_listening else R.string.tune_hint)) },
            modifier = Modifier.weight(1f).focusRequester(focus),
            shape = RoundedCornerShape(28.dp),
            maxLines = 5,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent, focusedContainerColor = cs.surfaceContainerHighest, unfocusedContainerColor = cs.surfaceContainerHighest),
        )
        Spacer(Modifier.width(8.dp))
        val typing = draft.text.isNotBlank() && !session.listening
        // one hero button: the microphone, which becomes Send once there are words, and Stop while listening
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val corner by animateDpAsState(if (session.listening) 18.dp else if (pressed) 20.dp else 28.dp, ExpressiveMotion.fastSpatial(), label = "hero corner")
        val swell by animateFloatAsState(if (session.listening) 1f + 0.18f * session.level else if (pressed) 0.94f else 1f, ExpressiveMotion.fastSpatial(), label = "hero size")
        val enabled = !session.busy && (typing || session.listening || session.canListen)
        val label = stringResource(when { session.listening -> R.string.tune_stop; typing || !session.canListen -> R.string.tune_send; else -> R.string.tune_speak })
        Surface(
            shape = RoundedCornerShape(corner),
            color = if (session.listening) cs.tertiary else if (enabled) cs.primary else cs.surfaceContainerHighest,
            contentColor = if (session.listening) cs.onTertiary else if (enabled) cs.onPrimary else cs.onSurfaceVariant,
            modifier = Modifier.size(56.dp).scale(swell).clip(RoundedCornerShape(corner)).semantics { contentDescription = label }
                .clickable(interaction, androidx.compose.material3.ripple(), enabled = enabled) {
                    when { session.listening -> session.finishListening(); typing -> send(); else -> listen() }
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(when { session.listening -> FluentIcons.Stop; typing || !session.canListen -> Icons.Rounded.ArrowUpward; else -> FluentIcons.Mic }, null, modifier = Modifier.size(24.dp))
            }
        }
    }
}

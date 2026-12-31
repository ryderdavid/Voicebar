package com.ryderdavid.voicebar

import com.ryderdavid.voicebar.tuning.T

import android.Manifest
import com.ryderdavid.voicebar.voice.ScreenContext
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.ryderdavid.voicebar.voice.ChatApps
import com.ryderdavid.voicebar.voice.ClaudeCleaner
import com.ryderdavid.voicebar.voice.CorrectionWatch
import com.ryderdavid.voicebar.voice.Corrections
import com.ryderdavid.voicebar.voice.Dictionary
import com.ryderdavid.voicebar.voice.LearnerRequest
import com.ryderdavid.voicebar.voice.ClaudeCleanupRequest
import com.ryderdavid.voicebar.voice.DictationController
import com.ryderdavid.voicebar.voice.LiveSpeech
import com.ryderdavid.voicebar.voice.LiveTranscriber
import com.ryderdavid.voicebar.voice.ElevenLabsTranscriber
import com.ryderdavid.voicebar.voice.Transcriber
import com.ryderdavid.voicebar.voice.LiveField
import com.ryderdavid.voicebar.voice.LiveTyper
import com.ryderdavid.voicebar.voice.MicRecorder
import com.ryderdavid.voicebar.voice.LazyMic
import com.ryderdavid.voicebar.voice.Infill
import com.ryderdavid.voicebar.voice.CloudTypingSentenceModel
import com.ryderdavid.voicebar.voice.ContextTypingCheck
import com.ryderdavid.voicebar.voice.TapDecoder
import com.ryderdavid.voicebar.voice.TapEvidence
import com.ryderdavid.voicebar.voice.TapWindow
import com.ryderdavid.voicebar.voice.TypingCleanup
import com.ryderdavid.voicebar.voice.TypingDiagnostics
import com.ryderdavid.voicebar.voice.TypingPhrase
import com.ryderdavid.voicebar.voice.TypingSentenceModel
import com.ryderdavid.voicebar.voice.Millennial
import com.ryderdavid.voicebar.voice.Secrets
import com.ryderdavid.voicebar.voice.VoiceCommands
import com.ryderdavid.voicebar.voice.UsageLog
import com.ryderdavid.voicebar.voice.WordSuggester
import okhttp3.OkHttpClient
import com.ryderdavid.voicebar.extensions.AppFacts
import com.ryderdavid.voicebar.extensions.Extensions
import com.ryderdavid.voicebar.extensions.FieldKind
import com.ryderdavid.voicebar.extensions.Lookups
import com.ryderdavid.voicebar.extensions.ModelAsker
import com.ryderdavid.voicebar.extensions.Offers
import com.ryderdavid.voicebar.extensions.PasscodeFinder
import com.ryderdavid.voicebar.extensions.Passcodes
import java.util.concurrent.TimeUnit

/**
 * The input method: Voicebar's one-row voice bar ([DockView]), docked like any keyboard.
 * Typing is handed to Gboard (ABC); the bar is for dictation, the cursor pad and editing.
 */
class VoicebarService : InputMethodService(), Bar.Listener {

    // Android's service dump is protected by the system DUMP permission. Only fixed corpus
    // requests can be started here; this path never reads or writes the active editor.
    override fun dump(fd: java.io.FileDescriptor, writer: java.io.PrintWriter, args: Array<out String>?) {
        if (args?.firstOrNull() == "typing-diagnostics") {
            if (typingDiagnostics.enabled) writer.println(typingDiagnostics.totals())
            return
        }
        if (args?.firstOrNull() == "semantic-self-test") {
            when (args.getOrNull(1)) {
                "start" -> com.ryderdavid.voicebar.voice.SemanticSelfTest.start(applicationContext)
                "smoke" -> com.ryderdavid.voicebar.voice.SemanticSelfTest.start(applicationContext, smoke = true)
            }
            writer.println(com.ryderdavid.voicebar.voice.SemanticSelfTest.status())
            return
        }
        super.dump(fd, writer, args)
    }

    /** The voice bar. */
    private var bar: KeyboardSurface? = null

    private val http by lazy {
        OkHttpClient.Builder()
            // a dead route fails over to the next quickly (OkHttp tries them one at a time)
            .connectTimeout(3, TimeUnit.SECONDS)
            // the cleanup call is short; never leave the user waiting long for it
            .callTimeout(8, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }

    private val usage by lazy { UsageLog.of(this) }
    private val perf by lazy { com.ryderdavid.voicebar.voice.PerfLog.of(this) }

    // ---------------------------------------------------------------- extensions (openspec/changes/extensions)

    private val extensions by lazy { Extensions.of(this) }
    private val extensionLookups by lazy {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Lookups(extensions, ModelAsker(this, http, usage::addClaude), onAnswer = { main.post { lastKeyState = null; updateKeys() } })
    }
    private val extensionOffers by lazy { Offers(extensions, extensionLookups) }
    /** What the strip's extension choices stand for, by their text. */
    private var shownOffers: Map<String, Offers.Offer> = emptyMap()

    /** The enabled extensions' suggestions for this box, as strip choices (none in a selection or another app's IME box). */
    private fun extensionChoices(state: EditorSnapshot): List<StripChoice> {
        shownOffers = emptyMap()
        val info = currentInputEditorInfo ?: return emptyList()
        val pkg = info.packageName ?: return emptyList()
        if (state.selected || state.start < 0 || pkg == packageName || extensions.active().isEmpty()) return emptyList()
        passcodeChoice(info, pkg, state)?.let { return it }
        val kinds = FieldKind.of(info.inputType, info.hintText?.toString(), info.fieldName)
        if (kinds.isEmpty()) return emptyList()
        var facts = AppFacts.of(this, pkg)
        if (facts.browser) {
            // the site, not the browser, is who the box is for: read from the address bar, off the main thread
            val site = siteHosts[pkg]
            if (site != null) AppFacts.site(site)?.let { facts = it } else findSite(pkg)
        }
        val offers = extensionOffers.of(Offers.Field(facts, kinds, state.before, state.after))
        shownOffers = offers.associateBy { it.text }
        fun choice(text: String, label: String? = null, glyph: Icons.Glyph? = null, passwords: Boolean = false) =
            StripChoice(text, state.before, state.start - state.before.length, state.start, typingSession, editorRevision, suggester.revision,
                StripChoice.Role.EXTENSION, label, glyph, passwords)
        // email and username boxes get the labeled login strip: Main, Site, and the password manager's key
        val login = kinds.any { it == FieldKind.EMAIL || it == FieldKind.USERNAME }
        backChip?.visibility = if (login && offers.isNotEmpty()) View.VISIBLE else View.GONE
        if (!login || offers.isEmpty()) return offers.map { choice(it.text) }
        val chips = offers.sortedBy { if (it.extension.id == "contact-details") 0 else if (it.extension.id == "reverse-domain-email") 1 else 2 }.map {
            when (it.extension.id) {
                "contact-details" -> choice(it.text, getString(R.string.login_main), Icons.Glyph.AT)
                "reverse-domain-email" -> choice(it.text, getString(R.string.login_site), Icons.Glyph.GLOBE)
                else -> choice(it.text, it.extension.name)
            }
        }
        val passwords = inlineAutofillOn() && (inlineStrip?.chips ?: 0) > 0
        return if (passwords) chips + choice("1password", getString(R.string.login_passwords), Icons.Glyph.KEY, passwords = true) else chips
    }

    // ---------------------------------------------------------------- passcodes (voicebar-f11u)

    private var shownPasscode: Passcodes.Code? = null
    private val passcodeHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val passcodesChanged: () -> Unit = { passcodeHandler.post(refreshPasscode) }
    private val refreshPasscode = Runnable { if (!destroyed) { lastKeyState = null; updateKeys() } }

    /** The newest caught code, for a box that's empty or holds its start; null when there's none for this box. */
    private fun passcodeChoice(info: EditorInfo, pkg: String, state: EditorSnapshot): List<StripChoice>? {
        shownPasscode = null
        if (!extensions.enabled(com.ryderdavid.voicebar.extensions.Manifest.PASSCODES)) return null
        val code = Passcodes.newest() ?: return null
        if (state.after.isNotEmpty() || !code.text.startsWith(state.before, ignoreCase = true) || state.before.length >= code.text.length) return null
        // a message or mail box isn't waiting for a code, unless it says so; the app it came from never is
        val asks = PasscodeFinder.asksFor("${info.hintText ?: ""} ${info.fieldName ?: ""}")
        if (!asks && (pkg == code.app || com.ryderdavid.voicebar.voice.ChatApps.isChat(info) ||
                pkg in com.ryderdavid.voicebar.voice.AutoListenGuard.EMAIL_PACKAGES)) return null
        shownPasscode = code
        passcodeHandler.removeCallbacks(refreshPasscode)
        passcodeHandler.postDelayed(refreshPasscode, (code.at + Passcodes.KEEP_MS - System.currentTimeMillis()).coerceIn(0, Passcodes.KEEP_MS) + 50)
        fun choice(text: String, label: String, glyph: Icons.Glyph, passwords: Boolean = false) =
            StripChoice(text, state.before, state.start - state.before.length, state.start, typingSession, editorRevision, suggester.revision,
                StripChoice.Role.EXTENSION, label, glyph, passwords)
        val chip = listOf(choice(code.text, code.appName, Icons.Glyph.KEY))
        // the password manager may have a code of its own: its key stays beside this one
        val passwords = inlineAutofillOn() && (inlineStrip?.chips ?: 0) > 0 && bar?.numberPad == null
        if (passwords) backChip?.visibility = View.VISIBLE
        return if (passwords) chip + choice("1password", getString(R.string.login_passwords), Icons.Glyph.KEY, passwords = true) else chip
    }

    private var passcodeTyping: Runnable? = null

    private fun stopPasscode() { passcodeTyping?.let(passcodeHandler::removeCallbacks); passcodeTyping = null }

    /**
     * Types [code] a character at a time into whichever box has the cursor, so a form with a box for
     * each digit fills as it moves the cursor on. It stops if the app changes or a key is pressed.
     */
    private fun typePasscode(code: Passcodes.Code, typed: Int) {
        stopPasscode()
        val pkg = currentInputEditorInfo?.packageName
        AppLog.log("passcodes", "code put in ($pkg)")
        Passcodes.used(code)
        var at = typed
        val step = object : Runnable {
            override fun run() {
                if (destroyed || currentInputEditorInfo?.packageName != pkg) { stopPasscode(); return }
                cancelSemanticCheck(keepCompleted = true)
                typingEdit = true
                try { ownEdit(); keyDuringDictation(); commitTyping(code.text[at++].toString()) } finally { typingEdit = false }
                if (at < code.text.length) passcodeHandler.postDelayed(this, PASSCODE_KEY_MS) else { passcodeTyping = null; updateKeys() }
            }
        }
        passcodeTyping = step
        step.run()
    }

    /** The way back from the password manager's chips to the login strip. */
    private var backChip: View? = null

    private fun makeBackChip(): View = android.widget.TextView(this).apply {
        text = getString(R.string.login_back)
        textSize = 15f
        gravity = android.view.Gravity.CENTER
        val d = resources.displayMetrics.density
        setPadding((16 * d).toInt(), (8 * d).toInt(), (16 * d).toInt(), (8 * d).toInt())
        setTextColor(0xFF1F1F1F.toInt())
        background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 14 * d; setColor(0x33808080) }
        setOnClickListener { bar?.passwordsOpen = false; lastKeyState = null; updateKeys() }
    }

    /** The site last seen in each browser's address bar; dropped when the box changes so a new page is read again. */
    private val siteHosts = HashMap<String, String>()
    private var siteLooking = false

    private fun findSite(pkg: String) {
        val svc = GboardButtonService.running ?: return
        if (siteLooking) return
        siteLooking = true
        Thread {
            val host = svc.siteHost(pkg)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                siteLooking = false
                if (host != null) { siteHosts[pkg] = host; AppLog.log("ext", "site in $pkg: $host"); lastKeyState = null; updateKeys() }
            }
        }.start()
    }

    private fun insertExtensionOffer(choice: StripChoice) {
        shownPasscode?.takeIf { it.text == choice.text }?.let { typePasscode(it, choice.source.length); return }
        val offer = shownOffers[choice.text] ?: return
        AppLog.log("ext", "${offer.extension.id}: suggestion put in (${offer.app.id})")
        cancelSemanticCheck(keepCompleted = true)
        typingEdit = true
        try {
            ownEdit()
            keyDuringDictation()
            commitTyping(choice.text, remove = choice.source.length)
            extensionOffers.used(offer)
            // the next step is often a password manager: the address is there to paste
            if (offer.copy) runCatching {
                getSystemService(android.content.ClipboardManager::class.java)
                    ?.setPrimaryClip(android.content.ClipData.newPlainText(offer.extension.name, choice.text))
            }
        } finally { typingEdit = false; updateKeys() }
    }

    private fun pickTranscriber(): Transcriber? = run {
        val live = LiveSpeech.selected(this)
        val gemini = Prefs.get(this).getString(Prefs.SPEECH_ENGINE, null) == Prefs.ENGINE_GEMINI && Secrets.has(this, Secrets.GEMINI)
        val cloudKey = live?.keyName ?: if (gemini) Secrets.GEMINI else Secrets.ELEVENLABS
        val cloudName = live?.label ?: if (gemini) "Gemini" else "ElevenLabs"
                // on the phone when Parakeet is chosen and downloaded (the screen is still read, for the cleanup)
                if (com.ryderdavid.voicebar.voice.Parakeet.inUse(this)) { readScreen(); com.ryderdavid.voicebar.voice.ParakeetTranscriber(this) }
                // no connection (or no key): Parakeet, if it's downloaded, rather than a speech service that can't be reached
                else if (com.ryderdavid.voicebar.voice.Parakeet.standsBy(this) &&
                    (!com.ryderdavid.voicebar.voice.OfflineCleanup.online(this) || !Secrets.has(this, cloudKey))) {
                    AppLog.log("dictation", if (Secrets.has(this, cloudKey)) "no connection: speech on Parakeet" else "no $cloudName key: speech on Parakeet")
                    readScreen(); com.ryderdavid.voicebar.voice.ParakeetTranscriber(this)
                }
                else Secrets.get(this, cloudKey)?.let {
                    val useTerms = Prefs.get(this).getBoolean(Prefs.DICT_KEYTERMS, Prefs.DEFAULT_DICT_KEYTERMS)
                    val terms = if (useTerms) Dictionary.of(this).keyterms() else emptyList()
                    // the screen is read for the cleanup only: given to the recognizer (as names to listen
                    // for or as words "just said") it made it hear things that were never said and keep
                    // rewriting its live text. The recognizer gets the dictionary and, at most, the last
                    // sentence you typed in this box.
                    readScreen()
                    val lead = aroundCursor?.before?.let { ScreenContext.leadIn(it) }
                    // all the audio goes, pauses and all, with no commit at each pause: the old way. Cutting pauses
                    // lost words (voicebar-495c.18), and a commit at each pause cut sentences in two ("Why did you do
                    // that? As ASCII, ..."): ElevenLabs reads each committed piece as a sentence of its own. With the
                    // quiet sent, it writes the last word during the pause by itself (voicebar-495c.8 came from the
                    // cutting). The pause button still opens a new connection.
                    fun stream(useGemini: Boolean, key: String) = com.ryderdavid.voicebar.voice.CloudStream(
                        open = {
                            if (live != null) LiveTranscriber(live, key, http) { audio, session -> usage.addLive(live, audio, session) }
                            else if (useGemini) com.ryderdavid.voicebar.voice.GeminiLiveTranscriber(key, http, vocabulary = terms, onAudio = usage::addGeminiAudio)
                            else ElevenLabsTranscriber(key, http, onAudio = usage::addAudio, keyterms = terms,
                                context = if (lead == null) null else ({ ElevenLabsTranscriber.Context(terms, lead) }))
                        },
                        speech = { null },
                        sessionLimitMs = if (useGemini) com.ryderdavid.voicebar.voice.GeminiLiveTranscriber.SESSION_LIMIT_MS else null,
                    )
                    // Parakeet downloaded: it takes over if the connection is slow, drops, or loses the last words
                    fun withParakeet(t: Transcriber, name: String): Transcriber =
                        if (!com.ryderdavid.voicebar.voice.Parakeet.standsBy(this)) t
                        else com.ryderdavid.voicebar.voice.FallbackTranscriber(
                            t,
                            backup = { com.ryderdavid.voicebar.voice.ParakeetTranscriber(this) },
                            warmBackup = { com.ryderdavid.voicebar.voice.Parakeet.Engine.warm(this, evenIfStandingBy = true) },
                            primaryName = name,
                            onSwitch = { why ->
                                if (live != null) android.os.Handler(mainLooper).post {
                                    android.widget.Toast.makeText(this@VoicebarService, "$why · Using Parakeet", android.widget.Toast.LENGTH_LONG).show()
                                }
                            },
                        )
                    AppLog.log("dictation", "speech on $cloudName")
                    ProviderIcons.listening = live?.icon ?: if (gemini) ProviderIcons.GEMINI else ProviderIcons.ELEVENLABS
                    val scribeKey = if (gemini) Secrets.get(this, Secrets.ELEVENLABS) else null
                    if (scribeKey == null) withParakeet(stream(gemini, it), cloudName)
                    // Gemini refused ("high demand") or failed: ElevenLabs Scribe reads on, and Parakeet
                    // behind it when there's no connection at all (voicebar-495c.9)
                    else com.ryderdavid.voicebar.voice.FallbackTranscriber(
                        stream(true, it),
                        backup = { withParakeet(stream(false, scribeKey), "ElevenLabs") },
                        primaryName = "Gemini",
                        backupName = "ElevenLabs",
                    )
                }
    }

    private val dictation: DictationController by lazy {
        DictationController(
            // a WAV pushed for measuring replaces the microphone, and isn't saved to the corpus
            audio = com.ryderdavid.voicebar.voice.ReplayOrMic(this, com.ryderdavid.voicebar.voice.CorpusAudioSource(this, LazyMic(this))),
            transcriberFactory = { pickTranscriber()?.let { com.ryderdavid.voicebar.voice.VoiceFilterTranscriber.wrap(this, it) } },
            cleanerFactory = {
                val polish = forcePolish
                forcePolish = false
                newCleaner(polish, forField = true)
            },
            speakerCheckFactory = { newSpeakerCheck() },
            missingSpeechKey = { LiveSpeech.selected(this)?.let { getString(R.string.live_missing, it.label) } },
            keepsCapital = { w -> suggester.properCase(w.lowercase()) != null },
            ui = object : DictationController.Ui {
                override fun onListening() {
                    // Gemma takes a few seconds to load: start now, so it's ready when the talking stops
                    if (com.ryderdavid.voicebar.voice.OfflineCleanup.plan(this@VoicebarService) == com.ryderdavid.voicebar.voice.OfflineCleanup.Plan.LOCAL)
                        com.ryderdavid.voicebar.voice.LocalLm.warm(this@VoicebarService)
                    micChunks = 0
                    micPeak = 0f
                    dismissedWords = 0
                    // a new dictation starts empty: the last one's words must never be typed again
                    lastLiveText = ""
                    restorePeriodIfFollowingUp()
                    if (liveTyping) liveTyper.begin()
                    bar?.showListening()
                }
                override fun onLevel(level: Float) {
                    bar?.showLevel(level)
                    // the first 2 s (20 chunks), for the log: did the microphone hear anything at all?
                    if (micChunks < MIC_CHECK_CHUNKS) {
                        micPeak = maxOf(micPeak, level)
                        if (++micChunks == MIC_CHECK_CHUNKS) AppLog.log("mic", "first 2 s: peak level ${"%.2f".format(micPeak)}" +
                            if (micPeak <= 0f) " (nothing above -50 dBFS: the mic may be muted or taken)" else "")
                    }
                    if (!guard.auto) { if (manualLevels.size < 4000) manualLevels += level }
                    // talked at the phone: what was heard so far goes into the field now
                    else if (guard.level(level, SystemClock.uptimeMillis())) {
                        AppLog.log("guard", "engaged (talking at the phone): " + AppLog.excerpt(lastLiveText))
                        // the words the pill was keeping go into the field now; the pill goes back to the waveform
                        bar?.voiceInField = guard.typesLive(liveTyping)
                        if (liveTyping && lastLiveText.isNotBlank()) liveTyper.live(livePending(lastLiveText)?.before ?: lastLiveText)
                    }
                }
                // only a newly recognized word counts as speech for the silence countdown, never mere
                // noise (the controller counts raw words, so a pause cleanup changing the text doesn't count)
                override fun onHeard() { bar?.heardSpeech() }
                // a slow first connection (or Parakeet loading) mustn't use up the silence countdown:
                // it starts once the recognizer can actually hear
                override fun onRecognizerReady() { bar?.heardSpeech(); bar?.showReady() }
                override fun onLiveText(text: String) {
                    // "voice bar …": what follows goes in the pill, not the field
                    lastLiveText = text
                    val pending = livePending(text)
                    pendingCommand = pending
                    val shown = pending?.before ?: text
                    if (guard.typesLive(liveTyping)) liveTyper.live(shown) else bar?.showLiveText(shown)
                    bar?.showCommand(pending?.said, pending?.command != null)
                    watchCommands(text)
                }
                override fun onCleaning(raw: String) {
                    if (liveTyping) liveTyper.live(raw) // the draft holds the raw words while they're polished
                    bar?.showCleaning(raw)
                }
                override fun onHeardAll(raw: String) { heardAll = raw }
                override fun onResult(text: String) {
                    delivered = true
                    // every dictation goes in the history, as heard and as cleaned, wherever it ends up
                    val app = currentInputEditorInfo?.packageName?.let { pkg ->
                        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
                    }.orEmpty()
                    val heard = heardAll ?: text
                    heardAll = null
                    com.ryderdavid.voicebar.voice.VoiceCorpus.note(heard, text)
                    DictationHistory.of(this@VoicebarService).add(heard, Dictionary.of(this@VoicebarService).applySure(text).trim(), app)
                    bar?.dictations = DictationHistory.of(this@VoicebarService).all()
                    // what was heard, logged before it's cleared (it used to log the result twice)
                    AppLog.log("result", "heard " + AppLog.excerpt(heard) + " → " + AppLog.excerpt(text) +
                        " toClipboard=$toClipboard field=${hasTextField()} live=$liveTyping")
                    if (!hasTextField()) {
                        // nowhere to type it right now: try to get back to the text box, and only then
                        // put the words on the clipboard, to paste wherever they're wanted
                        val words = Dictionary.of(this@VoicebarService).applySure(text).trim()
                        val toBox = { toClipboard = false; deliver(text) }
                        val toClip = {
                            sendAfterTalk = false
                            if (words.isNotEmpty() && copyDictation(words)) bar?.showMessage(getString(R.string.dictation_copied))
                        }
                        if (askForField()) awaitField(REGAIN_FINISH_MS, toBox, toClip) else toClip()
                        return
                    }
                    deliver(text)
                }

                /** The finished dictation into the text box (there is one). */
                private fun deliver(text: String) {
                    // fitted to its spot when it goes into the middle of text: capitals, the closing mark, leftover words
                    val fit = Infill.fit(Dictionary.of(this@VoicebarService).applySure(text), aroundCursor, fieldCleaner?.seam ?: Infill.Seam())
                    if (fit.notes.isNotEmpty()) AppLog.log("infill", fit.notes.joinToString("; "))
                    // millennial mode is for the end of a message, not a fix in the middle of one
                    val final = if (aroundCursor?.inside == true) fit.text else finishMessage(fit.text)
                    // watch for hand corrections to it (never in password fields)
                    if (learnOn && fieldTakesLiveText(currentInputEditorInfo))
                        CorrectionWatch.start(final, currentInputEditorInfo?.packageName, fieldKey)
                    lastDelivered = final
                    lastDeliveredAt = SystemClock.uptimeMillis()
                    if (liveTyping) liveTyper.result(final) else typeDictation(final)
                    removeLeftovers(final, fit)
                    if (aroundCursor?.inside == true) spaceAfterInsert(final)
                    rememberStripped(final)
                }
                override fun onFormatting(open: Set<com.ryderdavid.voicebar.voice.SpokenFormat.Kind>) {
                    bar?.showTitleCase(com.ryderdavid.voicebar.voice.SpokenFormat.Kind.TITLE in open)
                }
                override fun onNotCleaned(why: String) {
                    CleanupProblem.save(this@VoicebarService, why)
                    // the words go in as heard: no leftover words come out of the field for a reply not used
                    fieldCleaner = null
                    // swiped to send: an uncleaned message isn't sent; it's typed for a look first
                    val held = sendAfterTalk
                    if (held) { sendAfterTalk = false; AppLog.log("send", "not sent: the cleanup failed ($why)") }
                    bar?.showMessage(getString(if (held) R.string.not_cleaned_not_sent else R.string.not_cleaned, why))
                }
                override fun onIdle() {
                    if (!guard.auto && manualLevels.isNotEmpty()) {
                        val p = Prefs.get(this@VoicebarService)
                        val old = p.getFloat(Prefs.NEAR_LEVEL, com.ryderdavid.voicebar.voice.AutoListenGuard.DEFAULT_TYPICAL)
                        p.edit().putFloat(Prefs.NEAR_LEVEL, com.ryderdavid.voicebar.voice.AutoListenGuard.learnTypical(old, manualLevels)).apply()
                        manualLevels.clear()
                    }
                    if (sendAfterTalk) {
                        sendAfterTalk = false
                        // once the text is in (after the rest of this): Send goes a moment later, when the app has seen it
                        (bar as? View)?.post { send(settleMs = SEND_DELAY_MS) }
                    }
                    if (hideAfterTalk) {
                        hideAfterTalk = false
                        (bar as? View)?.postDelayed({ requestHideSelf(0) }, SEND_DELAY_MS)
                    }
                    if (gboardAfterTalk) {
                        gboardAfterTalk = false
                        // after the text is in: let the field settle, then hand over
                        (bar as? View)?.post { onSwitchToGboard() }
                    }
                    if (liveTyping) liveTyper.end()
                    if (!delivered) takeBackRestoredPeriod()
                    bar?.talkEnded()
                    if (bar?.voice != Bar.Voice.MESSAGE) bar?.hideVoice()
                }
                override fun onError(message: String) {
                    AppLog.log("error", message)
                    hideAfterTalk = false
                    gboardAfterTalk = false
                    sendAfterTalk = false
                    if (liveTyping) liveTyper.end() // keep what was typed so far
                    takeBackRestoredPeriod()
                    bar?.talkEnded()
                    bar?.showMessage(message)
                }
            },
        )
    }

    // ---------------------------------------------------------------- millennial mode

    /** The end of the last message we typed without its final period, to recognize a follow-up. */
    private var strippedTail: String? = null
    /** This dictation put the previous message's period back (taken back if nothing gets typed). */
    private var restoredPeriod = false
    /** This dictation typed its result. */
    private var delivered = false

    /** Millennial mode, for this field: everywhere, or where it's checked (search boxes, chats). */
    private val millennial get() = Prefs.millennial(this).let { m ->
        m.everywhere || (m.chats && ChatApps.isMessaging(currentInputEditorInfo)) || (m.search && ChatApps.isSearch(currentInputEditorInfo))
    }

    // ---------------------------------------------------------------- learning from hand corrections

    private val learnOn get() = Prefs.get(this).getBoolean(Prefs.LEARN, Prefs.DEFAULT_LEARN)

    /** A "Learned …" note waiting for the bar to show again (the correction was made in Gboard). */
    private var learnedNote: Pair<String, () -> Unit>? = null

    /** The current field's text, through the keyboard if it's active, else what accessibility sees. */
    /** The screen's text for the dictation under way, being read in the background. */
    private var screenNow: java.util.concurrent.Future<ScreenContext.Snapshot?>? = null

    /**
     * Starts reading the screen for a dictation that's starting: the app's text through the Gboard
     * companion (accessibility) when it's on, otherwise just the text box. Null when it's off.
     */
    private fun readScreen(): java.util.concurrent.Future<ScreenContext.Snapshot?>? {
        screenNow = null
        if (!Prefs.get(this).getBoolean(Prefs.SCREEN_CONTEXT, Prefs.DEFAULT_SCREEN_CONTEXT)) return null
        val companion = GboardButtonService.running
        // without the companion, the field is all there is (read here: the connection is ours)
        val field = if (companion == null) readField()?.trim() else null
        val task = java.util.concurrent.FutureTask {
            companion?.screenText() ?: field?.takeIf { it.isNotEmpty() }?.let { ScreenContext.build(listOf(ScreenContext.Piece(it, 0, 0, field = true))) }
        }
        Thread(task, "voicebar-screen").apply { isDaemon = true }.start()
        return task.also { screenNow = it }
    }

    private var speechWarmedAt = 0L
    /** This keyboard connection's "not listening by itself" note has been shown. */
    private var keyboardNoted = false
    private val heldProbe by lazy { HeldProbe(this) }
    /** The microphone's first moments in this dictation: how many chunks, and the loudest. */
    private var micChunks = 0
    private var micPeak = 0f

    /**
     * The keyboard opened: reach ElevenLabs now (a free request), so the phone's radio is awake and
     * the address and secure connection are sorted before Voice is tapped. After a while idle, the
     * first connection can stall on a dead route; this takes that wait (and OkHttp remembers the
     * route that failed), not the dictation. At most once a minute.
     */
    private fun warmSpeechService() {
        if (LiveSpeech.selected(this) != null || com.ryderdavid.voicebar.voice.Parakeet.inUse(this) || !Secrets.has(this, Secrets.ELEVENLABS)) return
        val now = SystemClock.uptimeMillis()
        if (now - speechWarmedAt < SPEECH_WARM_EVERY_MS) return
        speechWarmedAt = now
        val request = okhttp3.Request.Builder().url("https://api.elevenlabs.io/").head().build()
        http.newCall(request).enqueue(object : okhttp3.Callback {
            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                response.close()
                val ms = SystemClock.uptimeMillis() - now
                if (ms > SPEECH_WARM_SLOW_MS) AppLog.log("speech", "warm-up reached ElevenLabs in $ms ms (slow network)")
            }
            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                AppLog.log("speech", "warm-up couldn't reach ElevenLabs after ${SystemClock.uptimeMillis() - now} ms: ${e.javaClass.simpleName}")
            }
        })
    }

    private fun readField(): String? =
        runCatching { currentInputConnection?.getExtractedText(android.view.inputmethod.ExtractedTextRequest().apply { hintMaxChars = 5000 }, 0)?.text?.toString() }.getOrNull()
            ?: GboardButtonService.running?.focusedText()

    /** Compares the field with what was typed; corrections go to Claude to judge, in the background. */
    /** voicebar-495c.10: what the dictation was left as after the user's fixes: kept beside the saved audio, and as a cleanup example. */
    private fun noteKept(p: CorrectionWatch.Pending, field: String) {
        val kept = Corrections.kept(p.text, field) ?: return
        com.ryderdavid.voicebar.voice.VoiceCorpus.kept(kept)
        if (learnOn && cleanupExamples.note(p.text, kept)) AppLog.log("learn", "cleanup example: " + AppLog.excerpt(p.text) + " → " + AppLog.excerpt(kept))
    }

    private val cleanupExamples by lazy { com.ryderdavid.voicebar.voice.CleanupExamples(java.io.File(filesDir, "cleanup-examples.json")) }

    private fun checkCorrections(p: CorrectionWatch.Pending, field: String): Boolean {
        // re-capitalized words need no judging: how the user writes them, kept once it's happened twice
        val casings = Corrections.casings(p.text, field).take(3)
        casings.forEach { (typed, fixed) -> learnedCasing(typed, fixed) }
        val changes = Corrections.find(p.text, field).take(3)
        if (changes.isEmpty()) return casings.isNotEmpty()
        val key = Secrets.get(this, Secrets.ANTHROPIC)?.takeIf { it.isNotBlank() } ?: return true
        // learning from fixes is Claude's job (Haiku), whichever model does cleanup
        val model = ClaudeCleanupRequest.DEFAULT_MODEL
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread({
            for (c in changes) {
                val r = LearnerRequest.judge(c, key, model, http, usage::addClaude) ?: continue
                if (r.verdict == LearnerRequest.Verdict.NONE) continue
                main.post { learned(r) }
            }
        }, "voicebar-learn").start()
        return true
    }

    private fun learned(r: LearnerRequest.Result) {
        val dict = Dictionary.of(this)
        val before = dict.find(r.term)
        val heard = if (r.verdict == LearnerRequest.Verdict.VOCABULARY) null else r.heard
        dict.add(r.term, heard, vocabulary = r.verdict != LearnerRequest.Verdict.REPLACEMENT)
        val note = getString(R.string.learned_note, r.term)
        val undo = { dict.restore(r.term, before) }
        if (inputShown && !dictation.dictating) bar?.showNote(note, undo) else learnedNote = note to undo
    }

    /** [typed] was re-capitalized to [fixed] by hand: counted, and from the second time on, kept. */
    private fun learnedCasing(typed: String, fixed: String) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        main.post {
            val dict = Dictionary.of(this)
            val before = dict.find(fixed)
            val e = dict.add(fixed, typed, vocabulary = before?.vocabulary ?: false)
            AppLog.log("learn", "“$typed” written “$fixed” (${e.count}×)")
            // a note once, when it starts being kept
            fun kept(x: Dictionary.Entry) = Dictionary.keepsCase(x) && (!x.learned || x.count >= 2)
            if (!kept(e) || (before != null && kept(before))) return@post
            val note = getString(R.string.learned_casing_note, fixed)
            val undo = { dict.restore(fixed, before) }
            if (inputShown && !dictation.dictating) bar?.showNote(note, undo) else learnedNote = note to undo
        }
    }

    private fun showLearnedNote() {
        val (note, undo) = learnedNote ?: return
        learnedNote = null
        bar?.showNote(note, undo)
    }

    /** The bar is up (between onStartInputView and onFinishInputView). */
    /** A tuning profile was switched or changed: the next key reads the new values; some need the word lists rebuilt. */
    private val tuningListener = com.ryderdavid.voicebar.tuning.Tuning.Listener { rebuild ->
        pauseHandler.post {
            if (destroyed) return@post
            AppLog.log("tuning", "settings changed" + if (rebuild) "; rebuilding the word lists" else "")
            clearCorrectionPreview(); lastKeyState = null
            if (rebuild && lexiconReady) {
                if (mayLearnTyping()) Prefs.get(this).edit().putString(Prefs.TYPED_WORDS, suggester.save()).commit()
                loadLexicon()
            } else if (keysOpen) updateKeys()
        }
    }

    private var inputShown = false
    private var inputViewSession = 0L

    override fun onCreate() {
        super.onCreate()
        AppFont.init(this)
        NativeHeapLog.event("ime.create")
        Prefs.retireSettings(this)
        learnedFixes.load(Prefs.get(this).getString(Prefs.LEARNED_FIXES, null))
        com.ryderdavid.voicebar.voice.ClaudeCleanupRequest.extensionInstructions = { extensions.cleanupInstructions() }
        com.ryderdavid.voicebar.voice.CleanupGuard.rewording = { extensions.cleanupInstructions().isNotBlank() }
        typingDiagnostics.enabled = Prefs.get(this).getBoolean("typing_diagnostics", false)
        tapDecodingEnabled = Prefs.get(this).getBoolean("tap_accuracy_decoding", true)
        loadLexicon()
        com.ryderdavid.voicebar.tuning.Tuning.addListener(tuningListener)
        Passcodes.listen(passcodesChanged)
        Prefs.get(this).registerOnSharedPreferenceChangeListener(typingPrefsListener)
        // the clipboard history is gone (1.7): what an earlier version kept goes too
        runCatching { deleteSharedPreferences("clip_history") }
        CorrectionWatch.onCheck = { p, field -> noteKept(p, field); learnOn && checkCorrections(p, field) }
    }

    override fun onDestroy() {
        destroyed = true
        com.ryderdavid.voicebar.tuning.Tuning.removeListener(tuningListener)
        Passcodes.unlisten(passcodesChanged)
        passcodeHandler.removeCallbacksAndMessages(null)
        cancelSemanticCheck()
        clearCorrectionPreview()
        contextWork.cancelPending()
        finishedWordWork.cancelPending()
        runCatching { ngram.save(); tapLog.flush() }
        lexicalWork.shutdown()
        sentenceExecutor.shutdown()
        // voicebar-495c: every worker goes with the service (each recreated service used to leave its threads,
        // and the word model the swipe worker holds, behind); queued work still runs, later work is dropped
        swipeWork.execute { releaseWordModel("keyboard service ended") }
        swipeWork.shutdown()
        fixWork.shutdown()
        sendWork.shutdown()
        Prefs.get(this).unregisterOnSharedPreferenceChangeListener(typingPrefsListener)
        NativeHeapLog.event("ime.destroy")
        CorrectionWatch.onCheck = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- spoken commands

    private val commandHandler = android.os.Handler(android.os.Looper.getMainLooper())
    /** The live text when it last ended with a command. */
    private var commandText = ""
    private val commandRunnable = Runnable { runSpokenCommand() }

    /** "Voice bar" heard near the end of the live text, and what's followed it. */
    private var pendingCommand: VoiceCommands.Pending? = null

    /** The live text as last heard (with any "voice bar …" still in it). */
    private var lastLiveText = ""
    /**
     * "Voice bar" waved off with a swipe up: how many words it was from "voice" to the end then.
     * That one stays plain text as it grows; a later "voice bar" (fewer words from the end) counts.
     */
    private var dismissedWords = 0

    private fun livePending(text: String): VoiceCommands.Pending? {
        if (!commandsOn || dictation.state != DictationController.State.LISTENING) return null
        val p = VoiceCommands.pending(text) ?: run { dismissedWords = 0; return null }
        if (dismissedWords > 0) { if (p.words >= dismissedWords) return null else dismissedWords = 0 }
        return p
    }

    override fun onDismissCommand() {
        if (!dictation.dictating) {
            // at rest: just settle back down
            bar?.showCommand(null)
            return
        }
        val p = pendingCommand ?: return
        dismissedWords = p.words
        pendingCommand = null
        commandHandler.removeCallbacks(commandRunnable)
        // the words go back where they were said
        if (liveTyping) liveTyper.live(lastLiveText) else bar?.showLiveText(lastLiveText)
        bar?.showCommand(null)
    }

    /** Finishing some other way with "voice bar …" half said: those words don't get typed. */
    private fun dropPendingCommand() {
        val p = pendingCommand ?: return
        pendingCommand = null
        dictation.cutLast(p.words)
    }

    private val commandsOn get() = Prefs.get(this).getBoolean(Prefs.VOICE_COMMANDS, Prefs.DEFAULT_VOICE_COMMANDS)

    /**
     * New live text: when it ends with "voice bar" and a command, wait a moment; if nothing more is
     * said (the text is unchanged), the command runs and its words come out of the text.
     */
    private fun watchCommands(text: String) {
        commandHandler.removeCallbacks(commandRunnable)
        if (dictation.state != DictationController.State.LISTENING || !commandsOn) return
        commandText = text
        if (commandAt(text) != null) commandHandler.postDelayed(commandRunnable, COMMAND_HOLD_MS)
    }

    /** The command [text] ends with, unless it's the "voice bar" that was waved off. */
    private fun commandAt(text: String): VoiceCommands.Heard? {
        val h = VoiceCommands.atEnd(text) ?: return null
        return if (dismissedWords > 0 && h.words >= dismissedWords) null else h
    }

    private fun runSpokenCommand() {
        if (dictation.state != DictationController.State.LISTENING) return
        val heard = commandAt(commandText) ?: return
        (bar as? View)?.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
        AppLog.log("command", "heard ${heard.command} in the last ${heard.words} words: " + AppLog.excerpt(commandText.takeLast(60)))
        if (!dictation.cutLast(heard.words)) return
        tipUsed("voicebar")
        when (heard.command) {
            VoiceCommands.Command.CLEANUP -> {
                // polish what's been said so far and keep listening
                forcePolish = true
                dictation.pause()
                return
            }
            VoiceCommands.Command.CANCEL -> {
                bar?.talkEnded()
                onTalkEnd(cancel = true)
                return
            }
            VoiceCommands.Command.SEND -> sendAfterTalk = true
            VoiceCommands.Command.KEYBOARD -> gboardAfterTalk = true
            // what's been said is typed (polished), then the keyboard goes away
            VoiceCommands.Command.HIDE -> hideAfterTalk = true
            VoiceCommands.Command.DONE -> Unit
        }
        bar?.talkEnded()
        forcePolish = true // like tapping the pill: always polished
        dictation.stop(cancel = false)
    }

    /** The finished text, minus its final period when millennial mode applies here. */
    private fun finishMessage(text: String): String = if (millennial) Millennial.strip(text).first else text

    private fun rememberStripped(final: String) {
        strippedTail = if (millennial && final.isNotEmpty() && final.last().isLetterOrDigit()) Millennial.tail(final) else null
    }

    /**
     * Dictating more right after a message we left without its period: it was the end of a
     * sentence after all, so the period goes back before the new words.
     */
    private fun restorePeriodIfFollowingUp() {
        delivered = false
        restoredPeriod = false
        val tail = strippedTail ?: return
        strippedTail = null
        val ic = currentInputConnection ?: return
        if (!millennial || !Millennial.needsPeriodBack(tail, ic.getTextBeforeCursor(tail.length, 0))) return
        ic.commitText(".", 1)
        restoredPeriod = true
    }

    /** The follow-up was thrown away or heard nothing: the message ends without its period again. */
    private fun takeBackRestoredPeriod() {
        if (!restoredPeriod) return
        restoredPeriod = false
        val ic = currentInputConnection ?: return
        if (ic.getTextBeforeCursor(1, 0)?.toString() == ".") {
            ic.deleteSurroundingText(1, 0)
            strippedTail = ic.getTextBeforeCursor(Millennial.TAIL_LENGTH, 0)?.toString()
        }
    }

    /** Words recognized so far in this dictation, so the silence countdown resets only on new ones. */

    /** This dictation types into the field as you speak (rather than previewing above the bubble). */
    private var liveTyping = false

    private val liveField = object : LiveField {
        override fun setComposing(text: String) { lastOwnEditAt = SystemClock.uptimeMillis(); currentInputConnection?.setComposingText(text, 1) }
        override fun finishComposing() { lastOwnEditAt = SystemClock.uptimeMillis(); currentInputConnection?.finishComposingText() }
        override fun commit(text: String) { lastOwnEditAt = SystemClock.uptimeMillis(); currentInputConnection?.commitText(text, 1) }
        override fun textBefore(n: Int): CharSequence? = currentInputConnection?.getTextBeforeCursor(n, 0)
        override fun deleteBefore(n: Int) { currentInputConnection?.deleteSurroundingText(n, 0) }
        override fun textAfter(n: Int): CharSequence? = currentInputConnection?.getTextAfterCursor(n, 0)
        override fun deleteAfter(n: Int) { lastOwnEditAt = SystemClock.uptimeMillis(); currentInputConnection?.deleteSurroundingText(0, n) }
        override fun setSelection(start: Int, end: Int) { currentInputConnection?.setSelection(start, end) }
        override fun beginBatch() { currentInputConnection?.beginBatchEdit() }
        override fun endBatch() { currentInputConnection?.endBatchEdit() }
    }

    private val liveTyper: LiveTyper by lazy {
        // the app ended our draft mid-speech: what's typed stays, the next words start a new draft
        // the user took over the field mid-dictation (moved the cursor, selected text): stop listening
        // and finish in place, so the dictation never fights them for the cursor
        LiveTyper({ if (currentInputConnection != null) liveField else null }, onUserEdit = { userTookOver() })
    }

    /**
     * Live typing needs a real text editor: not a password (spoken passwords shouldn't appear as
     * you say them) and not a raw-key field like a terminal, which can't hold a draft.
     */
    private fun fieldTakesLiveText(info: EditorInfo?): Boolean {
        val type = info?.inputType ?: return false
        if (type == InputType.TYPE_NULL) return false
        val cls = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) return false
        if (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return false
        return true
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        selStart = newSelStart
        selEnd = newSelEnd
        // the cursor went somewhere other than the end of the swiped word: ⌫ is one letter again
        if (swipeEnd >= 0 && (newSelStart != swipeEnd || newSelEnd != swipeEnd)) swipeAdded = null
        // and away from the mark the period or comma put in: a tap on it again is a new one
        if (smartMark?.let { it.end >= 0 && (newSelStart != it.end || newSelEnd != it.end) } == true) smartMark = null
        if (stick.active && stick.onSelection(newSelStart, newSelEnd)) return // the joystick's own marker
        bar?.hasSelection = newSelStart >= 0 && newSelEnd >= 0 && newSelStart != newSelEnd
        // the cursor back at the very start mid-dictation: the app may have sent the message itself
        if (newSelStart == 0 && newSelEnd == 0 && sentByApp()) return
        if (liveTyping) liveTyper.onSelection(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (typingEdit) return
        val cached = editorSnapshot
        if (cached != null && cached.start == newSelStart && cached.end == newSelEnd) {
            val actual = currentInputConnection?.getTextBeforeCursor(LM_CONTEXT_CHARS, 0)?.toString()
            if (actual == cached.before) return
        }
        val resumeSemantic = semanticRequested
        editorSnapshot = null; lastKeyState = null; editorRevision++
        tapWindow.clear()
        cancelSemanticCheck(keepCompleted = newSelStart == newSelEnd)
        clearCorrectionPreview(); predictedFor = null; predicted = emptyList()
        updateKeys()
        if (resumeSemantic) scheduleSemanticCheck()
    }

    // ---------------------------------------------------------------- Voicebar's keyboard

    /** The keyboard is up: its suggestions and capitals follow the cursor. */
    @Volatile private var keysOpen = false

    @Volatile private var suggester = com.ryderdavid.voicebar.voice.WordSuggester(emptyList())
    @Volatile private var lexiconReady = false
    private var dictionaryRevision = -1L
    private var destroyed = false
    private val typingDiagnostics = TypingDiagnostics()
    private data class TapTiming(val started: Long, var editorNanos: Long = 0L, var allowed: Boolean = false)
    private var tapTiming: TapTiming? = null
    private var pendingTapFrame = 0L

    private inline fun <T> editorRoundTrip(block: () -> T): T {
        val timing = tapTiming ?: return block()
        val start = SystemClock.elapsedRealtimeNanos()
        try { return block() } finally { timing.editorNanos += SystemClock.elapsedRealtimeNanos() - start }
    }
    private val lexicalWork = singleWorker("voicebar-lexicon")
    private val finishedWordWork = com.ryderdavid.voicebar.voice.LatestContextWork(lexicalWork)

    /** Which words follow which in what the user types: habits beside the language model, learned here only. */
    private val ngram by lazy { com.ryderdavid.voicebar.voice.NGram(java.io.File(filesDir, "ngram_en.txt")).also { n -> lexicalWork.execute { n.load() } } }

    private val tapLog by lazy { com.ryderdavid.voicebar.voice.TapLog(java.io.File(filesDir, "taplog.jsonl")) }

    private fun loadLexicon() {
        ngram
        lexicalWork.execute {
            val loaded = runCatching {
                val lines = usageLines()
                val words = lines.map { it.first }
                val freqs = IntArray(lines.size) { lines[it].second }
                val spelling = assets.open("spelling_en.txt").bufferedReader().use { it.readLines() }
                val casing = assets.open("casing_en.txt").bufferedReader().use { it.readLines() }
                com.ryderdavid.voicebar.voice.WordSuggester(words,
                    extra = { Dictionary.of(this).all().map { it.term } }, freqs = freqs, spelling = spelling,
                    fastLocal = Prefs.get(this).getBoolean("fast_local_correction", true), casing = casing).also {
                    it.load(Prefs.get(this).getString(Prefs.TYPED_WORDS, null))
                    // once: a single ⌫ after a fix used to keep the word for good, slips too ("roght")
                    if (!Prefs.get(this).getBoolean(Prefs.SLIP_KEEPS_DROPPED, false)) {
                        val dropped = it.dropSlipKeeps()
                        Prefs.get(this).edit().putString(Prefs.TYPED_WORDS, it.save()).putBoolean(Prefs.SLIP_KEEPS_DROPPED, true).apply()
                        if (dropped.isNotEmpty()) AppLog.log("keys", "no longer kept as typed (slips of common words): " + dropped.joinToString(", "))
                    }
                }
            }.onFailure { AppLog.log("keys", "spelling lexicon unavailable", it) }.getOrNull()
            pauseHandler.post {
                if (!destroyed && loaded != null) {
                    suggester = loaded; lexiconReady = true
                    dictionaryRevision = Dictionary.of(this).revision
                    clearCorrectionPreview(); lastKeyState = null; updateKeys()
                    if (semanticRequested) scheduleSemanticCheck()
                }
            }
        }
    }

    /**
     * The usage list: words_en (dated in places) with words_modern_en on top, a modern word's
     * frequency the higher of the two and its spelling ("iPhone", "TikTok") the supplement's.
     */
    private fun usageLines(): List<Pair<String, Int>> {
        fun read(name: String) = assets.open(name).bufferedReader().use { r -> r.readLines() }
            .mapNotNull { l -> l.substringBefore('\t').takeIf { it.isNotBlank() }?.let { it to (l.substringAfter('\t', "").trim().toIntOrNull() ?: 1) } }
        val modern = read("words_modern_en.txt").associateBy { it.first.lowercase() }
        val base = read("words_en.txt")
        val seen = HashSet<String>()
        val merged = base.map { (w, f) -> val m = modern[w.lowercase()]; seen += w.lowercase(); if (m == null) w to f else m.first to maxOf(f, m.second) }
        return merged + modern.values.filter { it.first.lowercase() !in seen }
    }

    /** Bounded editor state; keyboard edits advance it, app edits invalidate it. */
    private data class EditorSnapshot(val before: String, val after: String, val start: Int, val end: Int, val selected: Boolean)
    private var editorSnapshot: EditorSnapshot? = null
    private var typingEdit = false
    private var editorRevision = 0L
    private data class KeyState(val snapshot: EditorSnapshot, val policy: TypingPolicy.Decision, val lexical: Long,
        val session: Long, val preview: CorrectionPreview?, val predictions: List<String>, val swipe: Pair<String, List<String>>?)
    private var lastKeyState: KeyState? = null

    private fun snapshot(fresh: Boolean = false): EditorSnapshot? {
        if (!fresh) editorSnapshot?.let { return it }
        val ic = currentInputConnection ?: return null
        val before = editorRoundTrip { ic.getTextBeforeCursor(LM_CONTEXT_CHARS, 0) }?.toString() ?: return null
        val after = editorRoundTrip { ic.getTextAfterCursor(TypingPolicy.MAX_QUERY_CHARS + 1, 0) }?.toString() ?: return null
        val cached = editorSnapshot
        val selected = !editorRoundTrip { ic.getSelectedText(0) }.isNullOrEmpty()
        // Selection callbacks may lag our successful commit. Keep its predicted cursor when text agrees.
        val start = if (!selected && cached?.before == before && cached.after == after) cached.start else selStart
        val end = if (!selected && cached?.before == before && cached.after == after) cached.end else selEnd
        val next = EditorSnapshot(before, after, start, end, selected)
        if (next != editorSnapshot) editorRevision++
        editorSnapshot = next
        return next
    }

    /** Advance only after a successful known edit; unsupported/selected edits are re-read. */
    private fun commitTyping(text: String, remove: Int = 0, contact: TapEvidence? = null) {
        val ic = currentInputConnection ?: return
        val old = editorSnapshot
        val ok = editorRoundTrip {
            ic.beginBatchEdit()
            try { (remove == 0 || ic.deleteSurroundingText(remove, 0)) && ic.commitText(text, 1) }
            finally { ic.endBatchEdit() }
        }
        if (ok && old != null && !old.selected && remove <= old.before.length) {
            val cursor = if (old.start >= 0) old.start - remove + text.length else -1
            editorSnapshot = old.copy(before = (old.before.dropLast(remove) + text).takeLast(LM_CONTEXT_CHARS), start = cursor, end = cursor)
        } else editorSnapshot = null
        val from = editorRevision++
        if (tapDecodingEnabled && ok && old != null && !old.selected && remove == 0) {
            tapWindow.committed(old.before, text, contact, from, editorRevision)
        } else tapWindow.clear()
        lastKeyState = null
    }

    /** When the last space was typed: a second one this soon after a word is a period. */
    private var lastSpaceAt = 0L
    private data class SpaceDecision(val snapshot: EditorSnapshot?, val session: Long, val revision: Long, val center: String?,
        val preview: CorrectionPreview?, val choice: StripChoice?, val predictionFor: String?)
    private var spaceDecision: SpaceDecision? = null
    override fun onSpacePressed() {
        cancelSemanticCheck(keepCompleted = true)
        spaceDecision = SpaceDecision(editorSnapshot, typingSession, editorRevision,
            bar?.keySuggestions?.firstOrNull().takeIf { bar?.keyOffer == null }, correctionPreview, visibleAutomaticChoice(), predictedFor)
    }
    override fun onSpaceReleased() { spaceDecision = null }

    /** The last fix made on a space ("i" to "I"): ⌫ right after puts back what was typed. */
    private var lastFix: Pair<String, String>? = null
    /** [lastFix] was autocorrect's (not a [KeyFixes] one): put back with ⌫, the word is yours from then on. */
    private var lastFixCorrected = false

    /** The tap behind the letter about to be typed (and the keys it was among), until it is. */
    private var pendingTap: Pair<com.ryderdavid.voicebar.voice.Tap, com.ryderdavid.voicebar.voice.KeyGrid>? = null
    /** Where the letters are on Voicebar's keyboard, as the last tap had them. */
    private var keyGrid: com.ryderdavid.voicebar.voice.KeyGrid? = null
    /** The taps behind the word at the cursor, for autocorrect. */
    private val tapTrail = com.ryderdavid.voicebar.voice.TapTrail()
    private val tapWindow = TapWindow()
    private var tapDecodingEnabled = true

    override fun onLetterTap(tap: com.ryderdavid.voicebar.voice.Tap, grid: com.ryderdavid.voicebar.voice.KeyGrid) { pendingTap = tap to grid }
    override fun onTapLayoutChanged() = tapWindow.clear()

    /** In-flight checks belong to an input session, even when two fields have identical text. */
    private var typingSession = 0L

    private fun typingPolicy(allowPartialLast: Boolean = false): TypingPolicy.Decision {
        val info = currentInputEditorInfo
        val type = TypingPolicy.fieldType(info?.inputType ?: 0, info?.packageName)
        val contents = if (!TypingPolicy.needsQuery(type, info?.imeOptions ?: 0)) "" else
            snapshot()?.let { it.before + it.after } ?: "\u0000"
        return TypingPolicy.decide(type, info?.imeOptions ?: 0, contents,
            Prefs.get(this).getBoolean(Prefs.AUTOCORRECT, Prefs.DEFAULT_AUTOCORRECT), allowPartialLast,
            trailing = !Prefs.get(this).getBoolean(Prefs.INSTANT_ONLY, Prefs.DEFAULT_INSTANT_ONLY)) { suggester.known(it) }
    }

    private fun mayLearnTyping(): Boolean = currentInputEditorInfo?.let { TypingPolicy.mayLearn(TypingPolicy.fieldType(it.inputType, it.packageName), it.imeOptions) } == true

    private fun learnTyped(word: String) { if (lexiconReady && mayLearnTyping()) suggester.learn(word) }

    /** [fixed] replaces the last [remove] characters before the cursor ([typed]: the word, or two pieces a join puts together). */
    private data class CorrectionPreview(val context: String, val word: String, val fixed: String?, val remove: Int = word.length,
        val typed: String = word, val ranked: TapDecoder.Decision? = null)
    /** The end of the text right after the last plain space tapped after a word: a join looks back across it. */
    private var lastBreak: String? = null
    private var correctionPreview: CorrectionPreview? = null
    @Volatile private var previewGeneration = 0L
    private var previewCheck: Runnable? = null

    private fun clearCorrectionPreview() {
        previewGeneration++
        previewCheck?.let { pauseHandler.removeCallbacks(it) }
        previewCheck = null
        correctionPreview = null
        contextWork.cancelPending()
        bar?.keyCorrectionPending = false
    }

    private fun canCorrectTypedWord(word: String, before: String): Boolean {
        if (word.isEmpty() || word.drop(1).any(Char::isUpperCase)) return false
        val previous = before.dropLast(word.length).trimEnd().lastOrNull()
        return !(word[0].isUpperCase() && previous != null && (previous.isLetterOrDigit() || previous == ','))
    }

    /** Run the local search without the preview debounce; the space is already in the editor. */
    private fun checkFinishedWord(word: String) {
        val grid = keyGrid ?: return
        val taps = tapTrail.forWord(word) ?: return
        val expected = editorSnapshot?.takeIf { it.start >= 0 && it.before.endsWith("$word ") } ?: return
        val dictionary = suggester
        val lexicalRevision = dictionary.revision
        val session = typingSession
        val revision = editorRevision
        val wordStart = expected.before.length - word.length - 1
        val submitted = SystemClock.uptimeMillis()
        val expires = submitted + TypingPhrase.PAUSE_MS
        finishedWordWork.submit {
            val started = SystemClock.uptimeMillis()
            if (ContextTypingCheck.protectedSpan(expected.before, wordStart, wordStart + word.length)) return@submit
            val expanded = dictionary.expandedCandidates(word)
            val candidate = dictionary.correct(word, taps, grid, expanded = expanded) ?: return@submit
            val fixed = learnedSpellingAlternative(candidate) ?: candidate
            if (fixed == word || learnedFixes.refused(word, fixed)) return@submit
            val done = SystemClock.uptimeMillis()
            pauseHandler.post {
                // for finding a slow fix: how long it waited for the worker, how long the search took, how long the main thread then took
                val applied = SystemClock.uptimeMillis()
                if (applied - submitted > 150) AppLog.log("keys", "slow autocorrect: waited ${started - submitted} ms, searched ${done - started} ms, then ${applied - done} ms to reach the main thread")
                if (destroyed || !keysOpen || SystemClock.uptimeMillis() >= expires ||
                    typingSession != session || editorRevision != revision ||
                    suggester !== dictionary || dictionary.revision != lexicalRevision ||
                    bar?.typingTouchActive == true || spaceDecision != null ||
                    typingPolicy().automatic != TypingPolicy.Automatic.FULL || snapshot(fresh = true) != expected) return@post
                val target = ContextTypingCheck.Target(expected.before, wordStart, wordStart + word.length, emptyList())
                val ic = currentInputConnection ?: return@post
                cancelSemanticCheck(keepCompleted = true)
                typingEdit = true
                val change = try {
                    ownEdit()
                    SemanticEdit.applyContext(ic, ContextTypingCheck.Proposal(target, fixed), suggester::known)
                } finally { typingEdit = false }
                if (change != null) {
                    val after = expected.before.replaceRange(wordStart, wordStart + word.length, fixed)
                    val cursor = expected.start + fixed.length - word.length
                    editorSnapshot = expected.copy(before = after.takeLast(LM_CONTEXT_CHARS), start = cursor, end = cursor)
                    editorRevision++
                    lastKeyState = null; predictedFor = null; predicted = emptyList()
                    lastBreak = null; pendingWord = null; tapTrail.clear()
                    lastFix = word to fixed
                    lastFixCorrected = true
                    learnTyped(fixed)
                    if (mayLearnTyping()) learnedFixes.made(fixed, change.left, SystemClock.uptimeMillis())
                    updateKeys()
                    showTypingHighlight(expected.copy(before = after, start = cursor, end = cursor),
                        listOf(wordStart until wordStart + fixed.length), corrected = true)
                }
                scheduleSemanticCheck(continuation = true)
            }
        }
    }

    /** Preview first, then Space accepts exactly that word. Model work never holds up a key tap. */
    private fun previewCorrection(word: String, context: String, diagnosticsAllowed: Boolean): String? {
        correctionPreview?.takeIf { it.context == context && it.word == word }?.let { return it.fixed }
        if (!lexiconReady) return null
        val lexical = suggester.revision
        val generation = ++previewGeneration
        previewCheck?.let { pauseHandler.removeCallbacks(it) }
        contextWork.cancelPending()
        // the fixed fixes ("i", "dont"), then how a name or abbreviation is written ("english", "fyi")
        // then what the word before settles ("ill be" as "I'll be"), then a contraction or possessive
        // typed without its apostrophe ("wheres", "todays")
        val keyFix = KeyFixes.fix(word) ?: KeyFixes.inContext(word, context.dropLast(word.length))
            ?: if (lexiconReady) suggester.contraction(word) ?: suggester.properCase(word) else null
        val grid = keyGrid
        val taps = tapTrail.forWord(word)
        val eligible = canCorrectTypedWord(word, context)
        fun personal(f: String?) = f?.let { learnedSpellingAlternative(it) ?: it }?.takeIf { it != word }
        val localStart = typingDiagnostics.begin(diagnosticsAllowed)
        val single = keyFix ?: if (eligible && grid != null && taps != null) personal(suggester.correct(word, taps, grid)) else null
        // space slips: a run-together word split ("thebtyped"), or a word a stray space broke joined ("ig noring")
        val split = if (keyFix == null && eligible) suggester.splitSlip(word) else null
        val active = if (tapDecodingEnabled && eligible && keyFix == null) tapWindow.active(context, editorRevision) else null
        // the piece before the space: as the taps saw it (typed "ai", though put as "AI"), else as the text has it
        val join = if (tapDecodingEnabled) active?.boundary?.takeIf { word.isNotEmpty() }?.let { b ->
            suggester.joinSlip(b.typed, word, grid)?.let { CorrectionPreview(context, word, it, b.word.length + 1 + word.length, "${b.word} $word") to b.typed }
        } else lastBreak?.takeIf { keyFix == null && eligible && word.isNotEmpty() && context.endsWith(it + word) }?.let { brk ->
            val first = com.ryderdavid.voicebar.voice.WordSuggester.currentWord(brk.dropLast(1))
            suggester.joinSlip(first, word, grid)?.let { CorrectionPreview(context, word, it, first.length + 1 + word.length, "$first $word") to first }
        }
        // a join wins when the piece before wasn't a word; otherwise the word's own fix does
        fun choose(f: String?): CorrectionPreview = join?.takeIf { (j, first) -> f == null || !suggester.known(first) }?.first
            ?: CorrectionPreview(context, word, f ?: split)
        correctionPreview = choose(single)
        if (active != null) {
            val baseline = correctionPreview
            val ordinary = baseline?.fixed?.let { TapDecoder.Edit(baseline.typed, it) }
            val protected = active.boundary?.let { context.length - it.word.length - 1 - word.length }?.let {
                ContextTypingCheck.protectedSpan(context, it, context.length)
            } ?: false
            val ranked = TapDecoder(suggester).decode(active, ordinary, protectedBoundary = protected)
            recordTapDecision(diagnosticsAllowed, active, ranked)
            correctionPreview = tapPreview(context, word, ranked)
            val expected = editorSnapshot
            val modelOn = wordModelWanted() != Prefs.WORD_MODEL_OFF
            // no fix found for a word that isn't one: the wider search (two slips anywhere) runs
            // off the input thread, in the same pause the model's check waits for
            val widen = ranked.automatic == null && grid != null && taps != null && word.length >= WIDER_MIN_LENGTH &&
                !suggester.known(word)
            if (expected != null && !ranked.capped && (modelOn && ranked.ranked.size > 1 || widen)) {
                val request = TapPreviewRequest(expected, editorRevision, typingSession, generation, suggester, lexical,
                    typingPolicy(), word, ordinary, ranked, diagnosticsAllowed, active, protected, modelOn,
                    if (widen) taps else null, grid)
                scheduleTapPreview(request)
            }
            typingDiagnostics.end(localStart, diagnosticsAllowed, TypingDiagnostics.Timing.LOCAL_CORRECTION, suggester.lastReason)
            return correctionPreview?.fixed
        }
        typingDiagnostics.end(localStart, diagnosticsAllowed, TypingDiagnostics.Timing.LOCAL_CORRECTION, suggester.lastReason)
        val plain = correctionPreview?.fixed
        if (keyFix == null && eligible && !suggester.known(word) && grid != null && taps != null) {
            val session = typingSession
            val check = Runnable { contextWork.submit {
                if (previewGeneration != generation || suggester.revision != lexical) return@submit
                val expanded = suggester.expandedCandidates(word)
                if (previewGeneration != generation) return@submit
                fun publish(fixed: String?) {
                    (bar as? android.view.View)?.post {
                        if (previewGeneration != generation || suggester.revision != lexical || typingSession != session || !keysOpen || spaceDecision != null || !typingPolicy().suggestions ||
                            typingPolicy().automatic != TypingPolicy.Automatic.FULL) return@post
                        val current = snapshot(fresh = true)
                        if (current?.before != context || current.selected || current.after.firstOrNull()?.isLetter() == true) return@post
                        correctionPreview = choose(personal(fixed))
                        lastKeyState = null
                        updateKeys()
                    }
                }
                // Show the indexed result before loading or running a language model. Neither
                // candidate expansion nor native inference holds the UI's dictionary lock.
                var asked = emptyList<String>()
                val local = suggester.correct(word, taps, grid, { asked = it; null }, expanded = expanded)
                if (previewGeneration != generation || suggester.revision != lexical) return@submit
                if (local != single) publish(local)
                if (asked.isEmpty() || wordModelWanted() == Prefs.WORD_MODEL_OFF) return@submit
                val model = wordModel() ?: return@submit
                if (previewGeneration != generation) return@submit
                val scores = runCatching { model.score(context.dropLast(word.length), asked) }.getOrNull()
                if (previewGeneration != generation || suggester.revision != lexical) return@submit
                val fixed = suggester.correct(word, taps, grid, { candidates -> scores.takeIf { candidates == asked } }, expanded = expanded)
                if (fixed != local) publish(fixed)
            } }
            previewCheck = check
            pauseHandler.postDelayed(check, 60)
        }
        return plain
    }

    private data class TapPreviewRequest(
        val snapshot: EditorSnapshot,
        val revision: Long,
        val session: Long,
        val generation: Long,
        val dictionary: WordSuggester,
        val lexicalRevision: Long,
        val policy: TypingPolicy.Decision,
        val word: String,
        val existingAutomatic: TapDecoder.Edit?,
        val local: TapDecoder.Decision,
        val diagnostics: Boolean,
        val active: TapWindow.Active,
        val protectedBoundary: Boolean,
        val modelWanted: Boolean,
        /** The word's taps when the wider search should run (no fix was found), else null. */
        val widerTaps: List<com.ryderdavid.voicebar.voice.Tap?>?,
        val grid: com.ryderdavid.voicebar.voice.KeyGrid?,
    )

    private fun tapPreview(before: String, word: String, ranked: TapDecoder.Decision): CorrectionPreview {
        val winner = ranked.automatic
        return CorrectionPreview(before, word, winner?.replacement, winner?.source?.length ?: word.length,
            winner?.source ?: word, ranked)
    }

    private fun recordTapDecision(allowed: Boolean, active: TapWindow.Active, decision: TapDecoder.Decision) {
        if (!allowed) return
        typingDiagnostics.record(true, when (active.boundary?.space?.center) {
            true -> TypingDiagnostics.Event.BOUNDARY_CENTER
            false -> TypingDiagnostics.Event.BOUNDARY_EDGE
            null -> TypingDiagnostics.Event.BOUNDARY_MISSING
        })
        decision.ranked.mapNotNull { choice -> when (choice.family) {
            TapDecoder.Family.LITERAL -> null
            TapDecoder.Family.TWO_NEIGHBORS -> TypingDiagnostics.Event.TWO_NEIGHBORS
            TapDecoder.Family.SPLIT -> TypingDiagnostics.Event.SPLIT
            TapDecoder.Family.JOIN -> TypingDiagnostics.Event.JOIN
            TapDecoder.Family.JOIN_PLUS_EDIT -> TypingDiagnostics.Event.JOIN_PLUS_EDIT
            else -> TypingDiagnostics.Event.ONE_EDIT
        } }.distinct().forEach { typingDiagnostics.record(true, it) }
        if (decision.capped) typingDiagnostics.record(true, TypingDiagnostics.Event.CAP_REACHED)
        val runner = decision.ranked.getOrNull(1) ?: return
        typingDiagnostics.record(true, if (decision.ranked.first().score - runner.score < .9f) TypingDiagnostics.Event.MARGIN_LOW
            else TypingDiagnostics.Event.MARGIN_HIGH)
    }

    /** The model's say on [local]'s choices (on [contextWork]), or null when it has none to give. */
    private fun contextual(request: TapPreviewRequest, local: TapDecoder.Decision, existing: TapDecoder.Edit?,
        before: String): TapDecoder.Decision? {
        if (!request.modelWanted || local.capped) return null
        val model = wordModel() ?: return null
        val all = local.forModel()
        val choices = if (model.jointScores) all else {
            if (local.strip().any { it.source != request.word }) return null
            all.filter { it.source == request.word && ' ' !in it.replacement }
        }
        if (choices.size < 2) return null
        val spanLength = choices.maxOf { it.source.length }
        val source = before.takeLast(spanLength)
        val completions = choices.map { source.dropLast(it.source.length) + it.replacement }
        val started = typingDiagnostics.begin(request.diagnostics)
        val scores = runCatching { model.score(before.dropLast(spanLength), completions) }.getOrNull()
        typingDiagnostics.end(started, request.diagnostics, TypingDiagnostics.Timing.MODEL)
        if (scores == null || scores.size != choices.size || !scores.all(Float::isFinite)) return null
        val context = choices.indices.associate { choices[it].edit to scores[it] }
        return TapDecoder(request.dictionary).withContext(local, existing, context)
    }

    private fun scheduleTapPreview(request: TapPreviewRequest) {
        fun stale() = previewGeneration != request.generation || suggester !== request.dictionary ||
            request.dictionary.revision != request.lexicalRevision
        val check = Runnable { contextWork.submit {
            if (stale()) return@submit
            val before = request.snapshot.before
            var local = request.local
            var existing = request.existingAutomatic
            val taps = request.widerTaps
            val grid = request.grid
            if (taps != null && grid != null) {
                // the old corrector's wider search: one clear winner becomes the automatic fix,
                // which the decoder still weighs against its own two-slip words and the context
                val expanded = request.dictionary.expandedCandidates(request.word)
                if (stale()) return@submit
                val fixed = request.dictionary.correct(request.word, taps, grid, expanded = expanded)
                    ?.takeIf { it != request.word && it != existing?.replacement && !learnedFixes.refused(request.word, it) }
                    ?.let { TapDecoder.Edit(request.word, it) }?.takeIf { TapDecoder.widerMayFix(local, it) }
                if (fixed != null) {
                    existing = fixed
                    local = TapDecoder(request.dictionary).decode(request.active, existing,
                        protectedBoundary = request.protectedBoundary, wider = listOf(fixed.replacement))
                }
            }
            // the wider search's fix shows at once; the model may still change it before Space
            if (local !== request.local) publishTapPreview(request, before, local, ::stale)
            val next = contextual(request, local, existing, before) ?: return@submit
            if (stale()) return@submit
            publishTapPreview(request, before, next, ::stale)
        } }
        previewCheck = check
        pauseHandler.postDelayed(check, 60L)
    }

    /** Show [decision] as the word's preview, unless the field, word or lexicon moved on meanwhile. */
    private fun publishTapPreview(request: TapPreviewRequest, before: String, decision: TapDecoder.Decision, stale: () -> Boolean) {
        (bar as? View)?.post {
            val reason = when {
                stale() -> TypingDiagnostics.Event.STALE_LEXICON
                destroyed || !keysOpen || request.session != typingSession || request.revision != editorRevision ||
                    request.policy != typingPolicy() -> TypingDiagnostics.Event.STALE_EDITOR
                spaceDecision != null || bar?.typingTouchActive == true -> TypingDiagnostics.Event.TOUCH_ACTIVE
                snapshot(fresh = true) != request.snapshot || request.revision != editorRevision -> TypingDiagnostics.Event.STALE_EDITOR
                else -> null
            }
            if (reason != null) {
                typingDiagnostics.record(request.diagnostics, reason)
                return@post
            }
            correctionPreview = tapPreview(before, request.word, decision)
            lastKeyState = null
            updateKeys()
        }
    }

    // ---------------------------------------------------------------- the word model (context for autocorrect and swipes)

    /** The language model in use, and which it is ([Prefs.WORD_MODEL]'s value); touched only on [swipeWork]. */
    private var wordLm: com.ryderdavid.voicebar.voice.WordLm? = null
    private var wordLmKind: String? = null
    /** Which model is loaded and ready, for the main thread (so a space never waits on a load). */
    @Volatile private var wordLmReady: String? = null

    /** The model to use now (one switch in Settings): SmolLM2 once it's on the phone, FUTO's until then, or off. */
    @Volatile private var cachedModelWanted = Prefs.WORD_MODEL_OFF
    private fun wordModelWanted(): String = cachedModelWanted
    private val typingPrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in setOf(Prefs.WORD_MODEL, Prefs.SMOL_BROKEN, Prefs.AUTOCORRECT, Prefs.CLOUD_TYPING, Prefs.INSTANT_ONLY, Prefs.CLEANUP_MODEL)) pauseHandler.post {
            cancelSemanticCheck()
            cleanedSegments.clear()
            if (key == Prefs.AUTOCORRECT) tapWindow.clear()
            clearCorrectionPreview(); lastKeyState = null; predictedFor = null; predicted = emptyList()
            swipeWork.execute {
                cachedModelWanted = com.ryderdavid.voicebar.voice.WordModels.wanted(this)
                wordModel()
                pauseHandler.post { if (!destroyed && keysOpen) { lastKeyState = null; updateKeys() } }
            }
            updateKeys()
        }
    }

    /** The chosen model, loaded (or swapped for another) if need be: on [swipeWork] only. Null when off or it couldn't load. */
    private fun wordModel(): com.ryderdavid.voicebar.voice.WordLm? {
        val want = cachedModelWanted
        if (want == wordLmKind) return wordLm
        wordLmReady = null
        wordLm?.close()
        NativeHeapLog.event("word_model.release.end")
        wordLm = null
        wordLmKind = want
        if (want == Prefs.WORD_MODEL_OFF) return null
        val prefs = Prefs.get(this)
        // a native crash can't be caught: if the last load of this model never finished, it took the
        // keyboard down with it, so the next model down is used instead (SmolLM2, then FUTO's, then none)
        if (prefs.getString(Prefs.WORD_MODEL_LOADING, null) == want) {
            val e = prefs.edit().remove(Prefs.WORD_MODEL_LOADING)
            if (want == Prefs.WORD_MODEL_SMOL) e.putBoolean(Prefs.SMOL_BROKEN, true) else e.putString(Prefs.WORD_MODEL, Prefs.WORD_MODEL_OFF)
            e.commit()
            AppLog.log("keys", "the last $want load crashed the keyboard: the next model down from now on")
            wordLmKind = null
            cachedModelWanted = com.ryderdavid.voicebar.voice.WordModels.wanted(this)
            return wordModel()
        }
        prefs.edit().putString(Prefs.WORD_MODEL_LOADING, want).commit()
        val t0 = SystemClock.uptimeMillis()
        NativeHeapLog.event("word_model.$want.load.begin")
        wordLm = runCatching {
            if (want == Prefs.WORD_MODEL_SMOL) com.ryderdavid.voicebar.voice.SmolLm.load(this) else com.ryderdavid.voicebar.voice.FutoContextLm.load(this)
        }.map { com.ryderdavid.voicebar.voice.BlendedLm(it, ngram) }.onFailure { AppLog.log("keys", "word model $want couldn't load", it) }.getOrNull()
        prefs.edit().remove(Prefs.WORD_MODEL_LOADING).apply()
        NativeHeapLog.event("word_model.$want.load.end")
        wordLm?.let {
            AppLog.log("keys", "word model ${it.name} ready in ${SystemClock.uptimeMillis() - t0} ms")
            wordLmReady = want
            pauseHandler.post { if (!destroyed && semanticRequested) scheduleSemanticCheck() }
        }
        return wordLm
    }

    /**
     * voicebar-4vf: let the word model go, on [swipeWork]. SmolLM2 holds about 960 MB of native
     * memory once loaded, and the keyboard service lives for days, so a model kept for good is
     * swapped out and churns the phone. It loads again when the tap keyboard opens.
     */
    private fun releaseWordModel(why: String) {
        val m = wordLm ?: return
        wordLmReady = null
        wordLm = null
        wordLmKind = null
        runCatching { m.close() }.onFailure { AppLog.log("keys", "word model close failed", it) }
        NativeHeapLog.event("word_model.idle_release")
        AppLog.log("keys", "word model ${m.name} let go ($why)")
    }

    /** The tap keyboard closed: the word model goes after [WORD_MODEL_IDLE_MS] unless it opens again. */
    private val wordModelIdle = Runnable {
        if (!destroyed && !keysOpen) swipeWork.execute { if (!keysOpen) releaseWordModel("tap keyboard closed"); ngram.save(); tapLog.flush(); AppLog.log("keys", "taps: " + tapLog.summary()) }
    }

    private fun wordModelIdleAfterClose(open: Boolean) {
        pauseHandler.removeCallbacks(wordModelIdle)
        if (!open) pauseHandler.postDelayed(wordModelIdle, WORD_MODEL_IDLE_MS)
    }

    /**
     * Android is short of memory: the word model goes now if the tap keyboard isn't open. Not on
     * TRIM_MEMORY_UI_HIDDEN, which comes every time the keyboard hides or apps switch: then the
     * minute-long [wordModelIdle] timer decides, so a quick return doesn't reload the model.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        NativeHeapLog.event("trim_memory.$level")
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && !keysOpen && !destroyed)
            swipeWork.execute { if (!keysOpen) releaseWordModel("Android asked for memory, level $level") }
    }

    /** A suggestion just went in with a space after it: punctuation next takes the space's place. */
    private var suggestionSpace = false

    // ---------------------------------------------------------------- the app's color behind the bar

    /** The colors read so far, by app, orientation and day or night, so a field in a known app opens in its color at once. */
    private val appColors = HashMap<String, Int>()
    /** The accents read with them (experiment): absent where none was found. */
    private val appAccents = HashMap<String, Int>()
    /** The app (and orientation) the bar's colors are for now. */
    private var appColorFor: String? = null
    private var appColorReads = 0
    /** The accent from this app's icon (experiment), or null: the screen's, then the theme's, decide. */
    private var iconAccent: Int? = null
    private val appColorRead = Runnable { readAppColor() }

    /**
     * The keyboard's colors from the app behind it: a known app's at once, then read off the screen
     * once the app has made room for the bar (twice, for apps that settle late). The theme's own
     * when it's switched off, or without the way-back service (only it can read the screen).
     */
    private fun matchAppColor() {
        val b = bar ?: return
        val v = b as? View ?: return
        v.removeCallbacks(appColorRead)
        if (!Prefs.get(this).getBoolean(Prefs.MATCH_APP_COLOR, Prefs.DEFAULT_MATCH_APP_COLOR) || GboardButtonService.running == null) {
            appColorFor = null
            b.setAppColor(null)
            return
        }
        // per app, orientation and day or night: an app's colors (and its accent) change wildly between them
        val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val key = "${currentInputEditorInfo?.packageName}/${resources.configuration.orientation}/$night"
        iconAccent = if (Prefs.get(this).getBoolean(Prefs.APP_COLOR_ICON, false)) AppIconAccent.of(this, currentInputEditorInfo?.packageName) else null
        if (key != appColorFor) { appColorFor = key; b.setAppColor(appColors[key], iconAccent ?: appAccents[key]) }
        appColorReads = 2
        v.postDelayed(appColorRead, APP_COLOR_FIRST_MS)
    }

    private fun readAppColor() {
        val svc = GboardButtonService.running ?: return
        val key = appColorFor ?: return
        val line = bar?.appColorLine() ?: return
        if (--appColorReads > 0) (bar as? View)?.postDelayed(appColorRead, APP_COLOR_AGAIN_MS)
        svc.sampleAppColor(line.first, line.second, line.third, Prefs.get(this).getInt(Prefs.APP_COLOR_MODE, 0), Prefs.get(this).getBoolean(Prefs.APP_COLOR_ACCENT, false)) { c ->
            if (key != appColorFor || !inputShown) return@sampleAppColor
            // pure black is what an app that blocks screenshots shows: its colors aren't known
            val color = c?.takeIf { it != 0xFF000000.toInt() }
            if (color == null) appColors.remove(key) else appColors[key] = color
            AppLog.log("look", "app color: " + (color?.let { String.format("#%06X", it and 0xFFFFFF) } ?: "none (the screen couldn't be read)"))
            // the app's icon first, when it has a color; else what the screen showed
            // an app that blocks screenshots: nothing on screen to go by, so its icon's color stands in
            // (whether or not icons are otherwise used), on the theme's own surface
            val blocked = color == null
            val fromIcon = iconAccent ?: if (blocked) AppIconAccent.of(this, currentInputEditorInfo?.packageName) else null
            var accent = fromIcon ?: svc.lastAccent.takeIf { color != null }
            // too little color on this screen at this moment (not a photo screen): keep what this app showed before
            val remembered = fromIcon == null && accent == null && color != null && svc.lastAccentWhy.startsWith("no vivid") && appAccents[key] != null
            if (remembered) accent = appAccents[key]
            if (accent == null) appAccents.remove(key) else appAccents[key] = accent
            if (fromIcon != null) AppLog.log("look", "app accent: " + String.format("#%06X", fromIcon and 0xFFFFFF) + " from the app's icon" + if (blocked) " (its screen can't be read)" else "")
            else if (Prefs.get(this).getBoolean(Prefs.APP_COLOR_ACCENT, false))
                AppLog.log("look", when {
                    remembered -> "app accent: " + String.format("#%06X", (accent ?: 0) and 0xFFFFFF) + " kept from before (${svc.lastAccentWhy})"
                    accent != null -> "app accent: " + String.format("#%06X", accent and 0xFFFFFF)
                    else -> "app accent: none, theme's kept (${svc.lastAccentWhy})"
                })
            bar?.setAppColor(color, accent)
        }
    }

    override fun onHideKeyboard() = requestHideSelf(0)

    override fun onKeysShown(open: Boolean) {
        keysOpen = open
        wordModelIdleAfterClose(open)
        if (!open) { cancelSemanticCheck(); hideCleanKey() }
        if (!open) {
            clearCorrectionPreview(); spaceDecision = null; editorSnapshot = null; lastKeyState = null
            tapWindow.clear(); pendingTapFrame = 0L
        }
        // what's just above the bar moves with the keyboard: read it again
        matchAppColor()
        if (open) {
            if (lexiconReady && dictionaryRevision != Dictionary.of(this).revision) {
                suggester.refreshPersonal(); dictionaryRevision = Dictionary.of(this).revision; clearCorrectionPreview()
            }
            editorSnapshot = null; lastKeyState = null; predictedFor = null; predicted = emptyList()
            updateKeys()
            // the swipe models take a moment to load: now, so the first swipe doesn't wait
            if (Prefs.get(this).getBoolean(Prefs.SWIPE_TYPING, Prefs.DEFAULT_SWIPE_TYPING)) { swipeWork.execute { swiper }; refreshSwipeWords() }
            // SmolLM2 fetched by itself on Wi-Fi when it isn't here yet
            swipeWork.execute { com.ryderdavid.voicebar.voice.WordModels.fetchIfDue(this) }
            // and the word model too, so the first space doesn't wait for it
            if (Prefs.get(this).getBoolean(Prefs.AUTOCORRECT, Prefs.DEFAULT_AUTOCORRECT) || Prefs.get(this).getBoolean(Prefs.SWIPE_TYPING, Prefs.DEFAULT_SWIPE_TYPING))
                swipeWork.execute {
                    cachedModelWanted = com.ryderdavid.voicebar.voice.WordModels.wanted(this); wordModel()
                    pauseHandler.post { if (!destroyed && keysOpen) { lastKeyState = null; updateKeys() } }
                }
        } else if (lexiconReady && mayLearnTyping()) Prefs.get(this).edit().putString(Prefs.TYPED_WORDS, suggester.save()).apply()
    }

    // ---------------------------------------------------------------- the words around a word

    /** Corrections you've made to the keyboard's own words, learned the second time. */
    private val learnedFixes = com.ryderdavid.voicebar.voice.LearnedFixes()
    private fun saveLearned() {
        if (mayLearnTyping()) Prefs.get(this).edit().putString(Prefs.LEARNED_FIXES, learnedFixes.save()).apply()
    }

    /** The last word finished, waiting for the next one so it can be weighed with both sides. */
    private var pendingWord: com.ryderdavid.voicebar.voice.NextWordCheck.Pending? = null

    /** A word just changed for the one after it: what it was and is, the text after it, and the text before it. */
    private val contextUndo = ArrayDeque<SemanticEdit.Change>()
    private var contextFix: SemanticEdit.Change?
        get() = contextUndo.lastOrNull()
        set(value) { contextUndo.clear(); if (value != null) contextUndo.addLast(value) }

    // Phrase and sentence passes share one flight. Only a completed sentence can survive append-only typing.
    private val semanticKeptChoices = LinkedHashSet<String>()
    private val cleanupWord = Regex("[\\p{L}]+(?:['’][\\p{L}]+)*")
    private fun keptChoiceKey(left: String, word: String) = left.takeLast(64) + "|" + word.lowercase()
    private fun rememberKeptChoice(left: String, word: String) {
        semanticKeptChoices += keptChoiceKey(left, word)
        while (semanticKeptChoices.size > 32) semanticKeptChoices.remove(semanticKeptChoices.first())
    }
    private fun keptChoiceRanges(text: String) = cleanupWord.findAll(text)
        .filter { keptChoiceKey(text.substring(0, it.range.first), it.value) in semanticKeptChoices }.map { it.range }.toList()
    private val semanticCheck = Runnable { checkTypingContext() }
    private var semanticRequested = false
    private var lastCleanupInputAt = 0L
    private var sentenceModel: TypingSentenceModel = CloudTypingSentenceModel()
    private var phraseModel: TypingSentenceModel = CloudTypingSentenceModel(phrase = true)
    private val sentenceExecutor by lazy { java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "voicebar-typing-cleanup").apply { isDaemon = true }
    } }
    private val sentenceWork by lazy { com.ryderdavid.voicebar.voice.LatestContextWork(sentenceExecutor) }
    private data class CleanupFlight(val target: TypingCleanup.Segment, val session: Long,
        val after: String, val model: TypingSentenceModel, val phrase: Boolean, val diagnostics: Boolean,
        /** Asked for with the cleanup key (voicebar-bw3): no retry, and the key says how it went. */
        val manual: Boolean = false) {
        fun key(text: String = target.text): String =
            (if (phrase) "phrase|" else "") + target.copy(text = text).key
    }
    @Volatile private var cleanupFlight: CleanupFlight? = null
    private val cleanedSegments = LinkedHashSet<String>()
    private var sentenceFailures = 0
    private val typingCheckHighlight = TypingCheckHighlight()
    private val clearTypingHighlight = Runnable { typingCheckHighlight.clear() }
    private fun showTypingHighlight(state: EditorSnapshot, ranges: List<IntRange>, corrected: Boolean = false) {
        val ic = currentInputConnection ?: return
        typingEdit = true
        try { typingCheckHighlight.show(ic, state.before, state.start, ranges, corrected) }
        finally { typingEdit = false }
        pauseHandler.removeCallbacks(clearTypingHighlight)
        pauseHandler.postDelayed(clearTypingHighlight, if (corrected) 850L else 12_000L)
    }

    private fun cancelSemanticCheck(keepCompleted: Boolean = false) {
        semanticRequested = false
        pauseHandler.removeCallbacks(semanticCheck)
        if (!keepCompleted || cleanupFlight?.target?.complete != true) {
            if (cleanupFlight?.manual == true) cleanKey = PopKeys.Clean.OFF
            cleanupFlight = null
            sentenceWork.cancelPending()
        }
        pauseHandler.removeCallbacks(clearTypingHighlight)
        typingCheckHighlight.clear()
    }

    private fun scheduleSemanticCheck(continuation: Boolean = false) {
        if (!keysOpen || destroyed || Prefs.get(this).getBoolean(Prefs.INSTANT_ONLY, Prefs.DEFAULT_INSTANT_ONLY)) return
        val state = snapshot() ?: return
        val flight = cleanupFlight
        if (flight != null && (state.start < flight.target.end || state.after != flight.after))
            cancelSemanticCheck()
        if (!continuation) lastCleanupInputAt = SystemClock.uptimeMillis()
        semanticRequested = true
        val hasBoundary = TypingCleanup.segments(state.before, state.start)
            .any { it.complete && it.key !in cleanedSegments } || state.before.lastOrNull()?.let { it in ".!?;:,\n" } == true
        val elapsed = SystemClock.uptimeMillis() - lastCleanupInputAt
        val wait = when {
            hasBoundary -> 150L
            lexiconReady && state.before.endsWith(' ') -> (TypingPhrase.PAUSE_MS - elapsed).coerceAtLeast(0)
            else -> (TypingCleanup.IDLE_MS - elapsed).coerceAtLeast(0)
        }
        pauseHandler.removeCallbacks(semanticCheck)
        pauseHandler.postDelayed(semanticCheck, wait)
    }

    /** Read the wider cleanup window only at a check or result, never on each keystroke. */
    private fun cleanupSnapshot(): EditorSnapshot? {
        val state = snapshot(fresh = true) ?: return null
        val before = currentInputConnection?.getTextBeforeCursor(TypingCleanup.MAX_INPUT, 0)?.toString() ?: return null
        return state.copy(before = before)
    }

    private fun checkTypingContext() {
        val policy = typingPolicy()
        if (destroyed || !keysOpen || policy.automatic != TypingPolicy.Automatic.FULL || !policy.trailing) return
        if (bar?.typingTouchActive == true || spaceDecision != null) {
            pauseHandler.postDelayed(semanticCheck, 100); return
        }
        if (cleanupFlight != null) return
        val state = cleanupSnapshot() ?: return
        if (state.start < 0 || state.selected || state.after.firstOrNull()?.isLetter() == true) return
        val elapsed = SystemClock.uptimeMillis() - lastCleanupInputAt
        val idle = elapsed >= TypingCleanup.IDLE_MS
        val sentence = TypingCleanup.segments(state.before, state.start)
            .firstOrNull { it.key !in cleanedSegments && (it.complete || idle) }
        val phrase = sentence == null && !idle && lexiconReady && elapsed >= TypingPhrase.PAUSE_MS &&
            mayLearnTyping() && phraseModel.available(this)
        val target = sentence ?: (if (phrase) TypingPhrase.target(state.before, state.start, suggester::known)
            ?.takeUnless { "phrase|" + it.key in cleanedSegments } else null)
        if (target == null) {
            if (idle) semanticRequested = false
            else pauseHandler.postDelayed(semanticCheck, TypingCleanup.IDLE_MS - elapsed)
            return
        }
        val model = if (phrase) phraseModel else sentenceModel
        if (!model.available(this) || model.remote(this) && !mayLearnTyping()) return
        val range = target.range(state.before, state.start) ?: return
        val preserved = cleanupWord.findAll(target.text).map { it.value }
            .filter { suggester.explicitlyKept(it) }.toMutableSet()
        for (picked in keptChoiceRanges(state.before)) if (picked.first >= range.first && picked.last <= range.last)
            preserved += state.before.substring(picked)
        val before = if (phrase) "" else state.before.take(range.first).takeLast(160)
        val diagnostics = typingDiagnostics.enabled && mayLearnTyping() &&
            !ContextTypingCheck.protectedSpan(state.before, range.first, range.last + 1)
        val flight = CleanupFlight(target, typingSession, state.after, model, phrase, diagnostics)
        if (phrase) rememberChecked(flight.key())
        cleanupFlight = flight
        showTypingHighlight(state, listOf(range))
        runCleanupFlight(flight, preserved, before)
    }

    /** Ask [flight]'s model, then put its answer in on the main thread ([finishTypingCleanup]). */
    private fun runCleanupFlight(flight: CleanupFlight, preserved: Set<String>, before: String) {
        val target = flight.target; val model = flight.model; val phrase = flight.phrase
        sentenceWork.submit {
            fun active() = !destroyed && cleanupFlight === flight
            if (!active()) return@submit
            val start = typingDiagnostics.begin(flight.diagnostics)
            val reply = runCatching { model.check(applicationContext, target.text, preserved, before, ::active) }.getOrNull()
            typingDiagnostics.end(start, flight.diagnostics, TypingDiagnostics.Timing.CLEANUP)
            if (!active()) { typingDiagnostics.record(flight.diagnostics, TypingDiagnostics.Event.CLEANUP_STALE); return@submit }
            val response = reply?.text
            val phraseResult = if (phrase && response != null) TypingPhrase.parse(target.text, response, preserved) else null
            val cleaned = if (!phrase && response != null) TypingCleanup.cleaned(response) else null
            val plan = if (phrase) phraseResult?.plan else response?.let { TypingCleanup.parse(target.text, it, before) }
                ?.takeIf { edit ->
                    val original = cleanupWord.findAll(edit.before).map { it.value }.groupingBy { it }.eachCount()
                    val revised = cleanupWord.findAll(edit.after).map { it.value }.groupingBy { it }.eachCount()
                    preserved.all { revised.getOrDefault(it, 0) >= original.getOrDefault(it, 0) }
                }
            val completed = reply?.completed == true && (if (phrase) phraseResult != null else cleaned != null)
            pauseHandler.post { finishTypingCleanup(flight, completed, plan) }
        }
    }

    private fun rememberChecked(key: String) {
        cleanedSegments += key
        while (cleanedSegments.size > 64) cleanedSegments.remove(cleanedSegments.first())
    }

    private fun finishTypingCleanup(flight: CleanupFlight, completed: Boolean, plan: TypingCleanup.Plan?) {
        if (cleanupFlight !== flight) return
        if (destroyed || !keysOpen || typingSession != flight.session ||
            (when { flight.manual -> manualModel; flight.phrase -> phraseModel; else -> sentenceModel }) !== flight.model ||
            typingPolicy().automatic != TypingPolicy.Automatic.FULL || flight.model.remote(this) && !mayLearnTyping()) {
            if (flight.manual) { cleanupFlight = null; typingCheckHighlight.clear(); endCleanKey(null) }
            return
        }
        if (bar?.typingTouchActive == true || spaceDecision != null) {
            pauseHandler.postDelayed({ finishTypingCleanup(flight, completed, plan) }, 50); return
        }
        val current = cleanupSnapshot() ?: run { cancelSemanticCheck(); return }
        val range = flight.target.range(current.before, current.start)
        if (range == null || current.selected || current.after != flight.after) {
            typingDiagnostics.record(flight.diagnostics, TypingDiagnostics.Event.CLEANUP_STALE)
            if (flight.manual) AppLog.log("keys", "cleanup key: the text changed before the answer came")
            cancelSemanticCheck(); return
        }
        cleanupFlight = null
        typingCheckHighlight.clear()
        if (flight.manual && !completed) {
            AppLog.log("keys", "cleanup key: no answer")
            endCleanKey(getString(R.string.clean_key_failed), warn = true, done = false); return
        }
        if (!completed) {
            if (flight.phrase) scheduleSemanticCheck(continuation = true)
            else if (++sentenceFailures <= 2) pauseHandler.postDelayed(semanticCheck, 2000L * sentenceFailures)
            return
        }
        if (!flight.phrase) sentenceFailures = 0
        rememberChecked(flight.key())
        if (plan != null) {
            val key = "cleanup|" + flight.key()
            // a cleanup that would make a plural possessive ("30 years" to "30 year's") isn't put in at all
            val pluralKept = WordSuggester.keepPlurals(current.before.substring(range.first, range.last + 1), plan.after, suggester::known) == plan.after
            if (!pluralKept) AppLog.log("keys", "typing cleanup left out: it would make a plural possessive")
            if (pluralKept && !learnedFixes.refusedContext(key, plan.after)) {
                val proposal = ContextTypingCheck.Proposal(
                    ContextTypingCheck.Target(current.before, range.first, range.last + 1,
                        emptyList(), contextKeyOverride = key), plan.after)
                val ic = currentInputConnection ?: return
                typingEdit = true
                val change = try { SemanticEdit.applyContext(ic, proposal, suggester::known) } finally { typingEdit = false }
                if (change != null) {
                    contextUndo.addLast(change)
                    while (contextUndo.size > 6) contextUndo.removeFirst()
                    val after = current.before.replaceRange(range, plan.after)
                    val delta = plan.after.length - flight.target.text.length
                    editorSnapshot = current.copy(before = after.takeLast(LM_CONTEXT_CHARS),
                        start = current.start + delta, end = current.end + delta)
                    rememberChecked(flight.key(plan.after))
                    pendingWord = null; pausedOn = null; lastKeyState = null; editorRevision++
                    predictedFor = null; predicted = emptyList(); tapTrail.clear()
                    updateKeys()
                    val shown = current.copy(before = after, start = current.start + delta, end = current.end + delta)
                    showTypingHighlight(shown, plan.ranges.map { (it.first + range.first)..(it.last + range.first) }, corrected = true)
                    typingDiagnostics.record(flight.diagnostics, TypingDiagnostics.Event.CLEANUP_APPLIED)
                    AppLog.log("keys", "typing cleanup applied")
                    if (flight.manual) { endCleanKey(null); return }
                }
            }
        }
        if (flight.manual) { AppLog.log("keys", "cleanup key: nothing to change"); endCleanKey(getString(R.string.clean_key_nothing)); return }
        scheduleSemanticCheck(continuation = true)
    }

    // ---------------------------------------------------------------- the cleanup key (voicebar-bw3)

    /**
     * With "Correct only as you type" on, nothing is cleaned up behind you on its own. Instead, once
     * typing pauses, the space bar gives up its right end to a cleanup key: a tap sends what's been
     * typed to the same cloud cleanup (the sentence prompt) and puts its answer in.
     */
    private var manualModel: TypingSentenceModel = CloudTypingSentenceModel(manual = true)
    private var cleanKey = PopKeys.Clean.OFF
        set(v) { field = v; bar?.keyClean = v }
    /** The text and cursor the key's pause timer last started from. */
    private var cleanKeyState: EditorSnapshot? = null
    /** When Voicebar's keyboard last changed the text (a key, a swipe, ⌫), and when the key last finished. */
    private var cleanKeyTypedAt = 0L
    private var cleanKeySince = 0L
    private val cleanKeyCheck = Runnable { offerCleanKey() }

    private fun cleanKeyWanted(): Boolean {
        val policy = typingPolicy()
        return !policy.trailing && policy.automatic == TypingPolicy.Automatic.FULL && mayLearnTyping() && manualModel.available(this)
    }

    /** The text or cursor moved ([state]): the key steps back, and comes again after the next pause. */
    private fun scheduleCleanKey(state: EditorSnapshot) {
        val last = cleanKeyState
        if (last != null && last.before == state.before && last.after == state.after && last.start == state.start && last.end == state.end) return
        cleanKeyState = state
        if (cleanKey == PopKeys.Clean.READY) cleanKey = PopKeys.Clean.OFF
        pauseHandler.removeCallbacks(cleanKeyCheck)
        pauseHandler.removeCallbacks(markCheck)
        if (!keysOpen || destroyed) return
        if (cleanKey == PopKeys.Clean.OFF) pauseHandler.postDelayed(cleanKeyCheck, CLEAN_KEY_PAUSE_MS)
        pauseHandler.postDelayed(markCheck, MARK_PAUSE_MS)
    }

    private fun hideCleanKey() {
        pauseHandler.removeCallbacks(cleanKeyCheck)
        pauseHandler.removeCallbacks(markCheck)
        cleanKeyState = null
        if (cleanKey != PopKeys.Clean.OFF) cleanKey = PopKeys.Clean.OFF
    }

    private fun offerCleanKey() {
        if (destroyed || !keysOpen || cleanKey != PopKeys.Clean.OFF || cleanupFlight != null) return
        // only for what was typed on the keyboard since the field opened or the key last ran
        if (cleanKeyTypedAt <= cleanKeySince || !cleanKeyWanted()) return
        if (bar?.typingTouchActive == true || spaceDecision != null) { pauseHandler.postDelayed(cleanKeyCheck, 150); return }
        val state = snapshot(fresh = true) ?: return
        if (state.selected || state.start < 0 || state.after.firstOrNull()?.isLetter() == true) return
        if (TypingCleanup.whole(state.before, state.start) == null) return
        cleanKey = PopKeys.Clean.READY
    }

    override fun onCleanupKey() {
        if (cleanKey != PopKeys.Clean.READY || cleanupFlight != null || !cleanKeyWanted()) return
        val state = cleanupSnapshot() ?: return
        if (state.selected || state.start < 0) return
        val target = TypingCleanup.whole(state.before, state.start) ?: run { hideCleanKey(); return }
        val range = target.range(state.before, state.start) ?: return
        cancelSemanticCheck()
        val preserved = cleanupWord.findAll(target.text).map { it.value }.filter { suggester.explicitlyKept(it) }.toMutableSet()
        for (picked in keptChoiceRanges(state.before)) if (picked.first >= range.first && picked.last <= range.last)
            preserved += state.before.substring(picked)
        val before = state.before.take(range.first).takeLast(160)
        val flight = CleanupFlight(target, typingSession, state.after, manualModel, phrase = false, diagnostics = false, manual = true)
        cleanupFlight = flight
        cleanKey = PopKeys.Clean.BUSY
        AppLog.log("keys", "cleanup key: cleaning ${cleanupWord.findAll(target.text).count()} words")
        showTypingHighlight(state, listOf(range))
        runCleanupFlight(flight, preserved, before)
    }

    /** The key's cleanup is over: it goes until more is typed; [message] says how it went, if it needs saying. */
    private fun endCleanKey(message: String?, warn: Boolean = false, done: Boolean = true) {
        // done: it waits for more typing; not (no answer): it comes back after a pause, to try again
        if (done) cleanKeySince = SystemClock.uptimeMillis()
        hideCleanKey()
        if (!done && keysOpen) pauseHandler.postDelayed(cleanKeyCheck, CLEAN_KEY_PAUSE_MS)
        if (message != null) { if (warn) bar?.showMessage(message) else bar?.showNote(message) }
    }

    // ---------------------------------------------------------------- red underlines (voicebar-bw3)

    /**
     * With "Correct only as you type", a word not in the dictionary gets a red underline (a misspelled
     * SuggestionSpan, which the app's field draws) when typing pauses, instead of being changed. Your
     * own fix of the word clears it at the next pause, and with the cursor in the word the strip
     * offers fixes. The underlines put in this field: where each word starts, and the word then.
     */
    private val misspellMarks = LinkedHashMap<Int, String>()
    private val spellingCache = LinkedHashMap<String, List<String>>()
    private val markCheck = Runnable { sweepMarks() }

    private fun marksWanted(): Boolean {
        val policy = typingPolicy()
        return lexiconReady && !policy.trailing && policy.suggestions && policy.automatic == TypingPolicy.Automatic.FULL && mayLearnTyping()
    }

    private fun sweepMarks() {
        if (destroyed || !keysOpen || liveTyping || cleanupFlight != null || !marksWanted()) return
        if (bar?.typingTouchActive == true || spaceDecision != null) { pauseHandler.postDelayed(markCheck, 150); return }
        val ic = currentInputConnection ?: return
        val state = snapshot(fresh = true) ?: return
        if (state.selected || state.start < 0) return
        // the whole text with its styles, to place each word exactly and see the underlines already there
        val ex = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest().apply {
            flags = android.view.inputmethod.InputConnection.GET_TEXT_WITH_STYLES }, 0) ?: return
        val contents = ex.text ?: return
        val at = ex.selectionEnd
        if (ex.selectionStart != at || at !in 0..contents.length || ex.startOffset + at != state.start) return
        val from = maxOf(0, at - MisspellMarks.WINDOW)
        val styled = contents.subSequence(from, at)
        val before = styled.toString()
        // nothing to go on if the app's text and the cursor's text disagree
        if (!state.before.endsWith(before.takeLast(state.before.length)) || !before.endsWith(state.before.takeLast(before.length))) return
        val after = contents.subSequence(at, minOf(contents.length, at + 64)).toString()
        val base = state.start - before.length
        val spanned = styled as? android.text.Spanned
        fun spans(r: IntRange) = spanned?.getSpans(r.first, r.last + 1, android.text.style.CharacterStyle::class.java).orEmpty()
        fun misspelledSpan(o: Any) = o is android.text.style.SuggestionSpan && o.flags and android.text.style.SuggestionSpan.FLAG_MISSPELLED != 0
        val plan = MisspellMarks.plan(before, after,
            marked = { r -> misspellMarks.containsKey(base + r.first) || spans(r).any(::misspelledSpan) },
            doubtful = { w, r -> MisspellMarks.wordDoubtful(w, before, r.first, suggester::known) && !suggester.explicitlyKept(w) &&
                !ContextTypingCheck.protectedSpan(before, r.first, r.last + 1) },
            styled = { r -> spans(r).any { it !is android.text.style.SuggestionSpan } })
        // forget underlines whose words have scrolled out of reach
        misspellMarks.keys.removeAll { it < base || it >= state.start }
        if (plan.empty) return
        val edits = (plan.mark.map { it to true } + plan.clear.map { it to false }).sortedByDescending { it.first.first }
        typingEdit = true
        ic.beginBatchEdit()
        try {
            for ((r, on) in edits) {
                val w = before.substring(r)
                val start = base + r.first
                // the word written again over itself: the text doesn't change, only its underline
                if (!ic.setComposingRegion(start, start + w.length)) break
                val text: CharSequence = if (!on) w else android.text.SpannableString(w).apply {
                    setSpan(android.text.style.SuggestionSpan(this@VoicebarService, null, arrayOf(),
                        android.text.style.SuggestionSpan.FLAG_MISSPELLED, null), 0, w.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (!ic.commitText(text, 1)) break
                if (on) misspellMarks[start] = w else misspellMarks.remove(start)
            }
            ic.setSelection(state.start, state.end)
        } finally { ic.endBatchEdit(); typingEdit = false }
        while (misspellMarks.size > 200) misspellMarks.remove(misspellMarks.keys.first())
        AppLog.log("keys", "underlines: ${plan.mark.size} put in, ${plan.clear.size} cleared")
        lastKeyState = null
        updateKeys()
    }

    /** With the cursor in an underlined word: fixes for it in the strip, each replacing the whole word. */
    private fun spellingChoices(state: EditorSnapshot): List<StripChoice> {
        if (state.selected || state.start < 0 || misspellMarks.isEmpty() || !marksWanted()) return emptyList()
        fun part(c: Char) = c.isLetter() || c == '\'' || c == '’'
        var i = state.before.length
        while (i > 0 && part(state.before[i - 1])) i--
        var j = 0
        while (j < state.after.length && part(state.after[j])) j++
        val tail = state.before.substring(i)
        val w = tail + state.after.substring(0, j)
        val start = state.start - tail.length
        if (w.length < 2 || !misspellMarks.containsKey(start) || suggester.known(w)) return emptyList()
        val fixes = spellingCache.getOrPut(w) { MisspellMarks.fixes(w, suggester.contextCandidates(w, emptyList())) }
        while (spellingCache.size > 32) spellingCache.remove(spellingCache.keys.first())
        return fixes.map { StripChoice(it, w, start, start + w.length, typingSession, editorRevision, suggester.revision, StripChoice.Role.SPELLING) }
    }

    /** A fix picked from the strip goes in over the whole underlined word, the cursor after it. */
    private fun applySpellingFix(choice: StripChoice, state: EditorSnapshot) {
        if (choice.session != typingSession || choice.revision != editorRevision || state.selected) return
        val tail = state.start - choice.start
        val head = choice.end - state.start
        if (tail < 0 || head < 0 || !state.before.endsWith(choice.source.take(tail)) ||
            !state.after.startsWith(choice.source.drop(tail))) return
        val ic = currentInputConnection ?: return
        AppLog.log("keys", "strip: an underlined word fixed")
        typingEdit = true
        try {
            ownEdit()
            ic.beginBatchEdit()
            try { if (ic.setComposingRegion(choice.start, choice.end)) ic.commitText(choice.text, 1) } finally { ic.endBatchEdit() }
        } finally { typingEdit = false }
        misspellMarks.remove(choice.start)
        editorSnapshot = null; lastKeyState = null
        updateKeys()
    }

    /** What the strip offers to learn, while it's up. */
    private var offerUp: com.ryderdavid.voicebar.voice.LearnedFixes.Offer? = null

    /** Next-word predictions: the text they're for, and the words. */
    private var predictedFor: String? = null
    private var predicted: List<String> = emptyList()

    private fun showOffer(o: com.ryderdavid.voicebar.voice.LearnedFixes.Offer?) {
        if (o == null || !mayLearnTyping() || !typingPolicy().suggestions) return
        if (suggester.known(o.from) && suggester.known(o.to)) return
        offerUp = o
        bar?.keyOffer = getString(R.string.keys_offer_learn, o.to, o.from)
        AppLog.log("keys", "offering to learn a correction made twice")
    }

    private fun clearOffer() {
        if (offerUp == null) return
        offerUp = null
        bar?.keyOffer = null
    }

    /** Real words such as okay/play remain choices made from this sentence, never a global swap. */
    private fun learnedSpellingAlternative(word: String): String? = learnedFixes.instead(word)?.takeUnless {
        suggester.known(word) && suggester.known(it)
    }

    override fun onOffer(yes: Boolean) {
        val o = offerUp ?: return
        clearOffer()
        if (yes) learnedFixes.accept(o) else learnedFixes.decline(o)
        saveLearned()
        AppLog.log("keys", if (yes) "a correction learned" else "a correction not learned")
        if (yes) bar?.showNote(getString(R.string.keys_offer_learned, o.to, o.from))
    }

    /**
     * A word was finished ([word], in the field after [left]; a swipe's other words with [swipe]):
     * the word before it is weighed again now it has a word after it ([check]), and this one waits
     * for its own.
     */
    private fun wordFinished(word: String, left: String, swipe: List<Pair<String, Double>>? = null, check: Boolean = true) {
        learnHabit(word, left)
        val prev = pendingWord
        pendingWord = com.ryderdavid.voicebar.voice.NextWordCheck.Pending(word, left, swipe).takeIf { it.open }
        // (unless a pause already weighed it with this same word)
        if (check && prev != null && pausedOn != prev to word) weighAgain(prev, word)
        pausedOn = null
    }

    /** The habit behind [word]: it followed the two words before it, which [ngram] counts (never in fields where nothing is learned). */
    private fun learnHabit(word: String, left: String) {
        if (!lexiconReady || !mayLearnTyping() || word.length < 2 || !suggester.known(word)) return
        val prev = com.ryderdavid.voicebar.voice.WordLm.lastWords(left.substringAfterLastSentenceEndOf(), 2)
        if (prev.isEmpty()) return
        ngram.learn(prev.getOrNull(prev.size - 2), prev.last(), word)
    }
    private fun String.substringAfterLastSentenceEndOf(): String {
        val i = indexOfLast { it == '.' || it == '!' || it == '?' || it == '\n' }
        return if (i < 0) this else substring(i + 1)
    }

    /**
     * Typing paused with a whole word at the cursor: the word before is weighed with it now, without
     * waiting for a space. The last word of a message often never gets one (Send comes next), and
     * "what were doing" should still become "what we're doing".
     */
    private val pauseCheck = Runnable { weighAtPause() }
    /** What a pause last weighed: the waiting word and the word after it. */
    private var pausedOn: Pair<com.ryderdavid.voicebar.voice.NextWordCheck.Pending, String>? = null
    private val pauseHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    private fun weighAtPause() {
        val p = pendingWord ?: return
        val ic = currentInputConnection ?: return
        if (selStart >= 0 && selStart != selEnd) return
        // the cursor at a word's end, not in the middle of one
        if (ic.getTextAfterCursor(1, 0)?.firstOrNull()?.isLetter() == true) return
        val before = ic.getTextBeforeCursor(LM_CONTEXT_CHARS, 0)?.toString() ?: return
        val word = com.ryderdavid.voicebar.voice.WordSuggester.currentWord(before)
        if (word.isEmpty() || !(suggester.known(word) || word in setOf("a", "A", "I"))) return
        if (pausedOn == p to word) return
        pausedOn = p to word
        weighAgain(p, word)
    }

    /**
     * [p] weighed again with [next] after it, by the word model, off the main thread; changed in the
     * field when another of its words clearly fits better (and it still reads the same).
     */
    private fun weighAgain(p: com.ryderdavid.voicebar.voice.NextWordCheck.Pending, next: String) {
        if (wordLmReady == null || wordLmReady != wordModelWanted()) return
        val policy = typingPolicy()
        if (!policy.rechecks(p.bySwipe)) return
        // Tapped prose gets one sentence-wide authority after enough context has arrived.
        if (!p.bySwipe && policy.automatic == TypingPolicy.Automatic.FULL) return
        if (p.bySwipe && !Prefs.get(this).getBoolean(Prefs.SWIPE_TYPING, Prefs.DEFAULT_SWIPE_TYPING)) return
        val session = typingSession
        val search = policy.automatic == TypingPolicy.Automatic.SEMANTIC_SEARCH
        swipeWork.execute {
            val m = wordModel() ?: return@execute
            val t0 = SystemClock.uptimeMillis()
            val words = p.words
            val chosen = runCatching {
                var guard: com.ryderdavid.voicebar.voice.FutoContextLm? = null
                try {
                    val confirm: ((String, List<String>) -> FloatArray?)? =
                        if (m is com.ryderdavid.voicebar.voice.SmolLm) { before, candidates ->
                            val g = guard ?: com.ryderdavid.voicebar.voice.FutoContextLm.load(this).also { guard = it }
                            g.score(before, candidates)
                        } else null
                    val swipeWeight = if (p.bySwipe) swiper?.models?.lmAlpha ?: T.swipeNextWordWeight.v.toDouble() else T.swipeNextWordWeight.v.toDouble()
                    com.ryderdavid.voicebar.voice.NextWordCheck.choose(p, next, m::score, confirm, swipeWeight, corroborate = search)
                } finally {
                    // The corroborating model is needed only for a proposed initial contraction.
                    guard?.close()
                }
            }.onFailure { AppLog.log("keys", "next-word check failed", it) }.getOrNull()
            val winner = chosen
                ?.let { w -> if (search) w else learnedSpellingAlternative(w) ?: w }?.takeIf { it != p.word && !learnedFixes.refused(p.word, it) }
            AppLog.log("keys", "${m.name}: ${words.size} words weighed with the next in ${SystemClock.uptimeMillis() - t0} ms" + if (winner != null) ", changed" else "")
            if (winner != null) (bar as? android.view.View)?.post { changeForNext(p, next, winner, session, search) }
        }
    }

    /** [p]'s word changed only in the original field while its checked next word remains intact. */
    private fun changeForNext(p: com.ryderdavid.voicebar.voice.NextWordCheck.Pending, next: String, winner: String, session: Long, search: Boolean) {
        // A previously checked complete pair may acquire a partly typed final word meanwhile.
        // Literal syntax is still rejected; SemanticEdit verifies the original pair independently.
        if (session != typingSession || !typingPolicy(allowPartialLast = search).rechecks(p.bySwipe)) return
        if (!p.bySwipe && !search) return
        if (p.bySwipe && !Prefs.get(this).getBoolean(Prefs.SWIPE_TYPING, Prefs.DEFAULT_SWIPE_TYPING)) return
        val ic = currentInputConnection ?: return
        if (selStart >= 0 && selStart != selEnd) return
        cancelSemanticCheck()
        ownEdit()
        val change = SemanticEdit.apply(ic, p, next, winner, suggester::known) ?: return
        contextFix = change
        val word = change.now
        if (mayLearnTyping()) learnedFixes.made(word, p.left, SystemClock.uptimeMillis())
        // changed at a pause, the word after may not be finished ("do" on the way to "doing"): it's
        // weighed again, as it now reads, when that word is
        if (pendingWord === p) pendingWord = com.ryderdavid.voicebar.voice.NextWordCheck.Pending(word, p.left, p.swipe).takeIf { it.open }
        AppLog.log("keys", "a word changed for the one after it (${p.word.length} letters to ${word.length})")
    }

    /** ⌫ right after a word was changed for the one after it: it's put back, and never changed that way again. */
    private fun undoContextFix(): Boolean {
        val f = contextFix ?: return false
        contextUndo.removeLast()
        val ic = currentInputConnection ?: return false
        val state = snapshot(fresh = true)
        cancelSemanticCheck()
        typingEdit = true
        val restored = try {
            ownEdit()
            SemanticEdit.undo(ic, f)
        } finally { typingEdit = false }
        if (!restored) return false
        if (f.contextKey?.startsWith("cleanup|") == true) {
            val changed = TypingCleanup.changedWords(f.now, f.was)
            for (word in cleanupWord.findAll(f.was)) {
                if (changed.any { word.range.first in it }) {
                    rememberKeptChoice(f.left + f.was.substring(0, word.range.first), word.value)
                }
            }
        }
        if (mayLearnTyping()) {
            if (f.contextKey != null) learnedFixes.refuseContext(f.contextKey, f.now)
            else learnedFixes.refuse(f.was, f.now)
            learnedFixes.forget(f.left)
            saveLearned()
        }
        AppLog.log("keys", "⌫ put back the word changed for the next")
        val replaced = f.now.length + f.after.length
        editorSnapshot = state?.takeIf { it.start >= 0 && replaced <= it.before.length }?.let {
            val cursor = it.start + f.was.length - f.now.length
            it.copy(before = (it.before.dropLast(replaced) + f.was + f.after).takeLast(LM_CONTEXT_CHARS),
                start = cursor, end = cursor)
        }
        lastKeyState = null; editorRevision++
        updateKeys()
        return true
    }

    /**
     * The words likeliest next, for the strip when no word is started: from the word model, once
     * it's loaded, off the main thread (an empty strip until they come, then [updateKeys] again).
     */
    private fun predictions(state: EditorSnapshot, policy: TypingPolicy.Decision): List<String> {
        val modelReady = wordLmReady != null && wordLmReady == wordModelWanted()
        if (!policy.suggestions) return emptyList()
        if (state.selected) return emptyList()
        val ctx = state.before
        // No next-word context: BOS-only predictions can surface chat-role words such as System.
        if (ctx.isBlank()) return emptyList()
        if (ctx.isNotEmpty() && !ctx.last().isWhitespace() && ctx.last() !in "([{\"“‘") return emptyList()
        if (ctx == predictedFor) return predicted
        if (!modelReady) {
            // the habits answer at once, before the model has loaded
            val words = com.ryderdavid.voicebar.voice.WordLm.lastWords(ctx.substringAfterLastSentenceEndOf(), 2)
            val cap = capitalize(state)
            return ngram.predict(words.getOrNull(words.size - 2), words.lastOrNull(), 3).map { KeyFixes.fix(it.first) ?: it.first }
                .filter { suggester.known(it) }.map { w -> if (cap) w.replaceFirstChar { it.uppercaseChar() } else w }.distinctBy { it.lowercase() }
        }
        predictedFor = ctx
        predicted = emptyList()
        val cap = capitalize(state)
        val session = typingSession
        val generation = previewGeneration
        val lexical = suggester.revision
        contextWork.submit {
            if (previewGeneration != generation || typingSession != session || !keysOpen) return@submit
            val m = wordModel() ?: return@submit
            val t0 = SystemClock.uptimeMillis()
            val raw = runCatching { m.predict(ctx, PREDICT_ASK) }.onFailure { AppLog.log("keys", "next words failed", it) }.getOrNull() ?: return@submit
            val ms = SystemClock.uptimeMillis() - t0
            (bar as? android.view.View)?.post {
                if (predictedFor != ctx || typingSession != session || !keysOpen || previewGeneration != generation ||
                    spaceDecision != null || !typingPolicy().suggestions || suggester.revision != lexical) return@post
                val current = snapshot(fresh = true)
                if (current?.before != ctx || current.selected) return@post
                predicted = raw.asSequence().map { KeyFixes.fix(it.first) ?: it.first }.filter { suggester.known(it) }
                    .map { w -> if (cap) w.replaceFirstChar { it.uppercaseChar() } else w }
                    .distinctBy { it.lowercase() }.take(3).toList()
                AppLog.log("keys", "${m.name}: next words in $ms ms")
                lastKeyState = null
                updateKeys()
            }
        }
        return emptyList()
    }

    // ---------------------------------------------------------------- swipe typing (FUTO Swipe)

    /** Swipes are decoded one at a time, off the main thread. */
    private val swipeWork = singleWorker("voicebar-swipe")

    private val contextWork = com.ryderdavid.voicebar.voice.LatestContextWork(swipeWork)

    /**
     * The swipe models and the dictionary's tree, built again ([lexicon]) when your dictionary changes.
     * [built] is the dictionary's and the learned words' revisions it was built from.
     */
    private class Swiper(val models: com.ryderdavid.voicebar.swipe.SwipeModels, @Volatile var lexicon: com.ryderdavid.voicebar.swipe.SwipeDecoder.Lexicon, var built: Pair<Long, Long>)

    /** Swiping's words learned from you: a word typed in place of a swipe's (voicebar-acvo). Touched on [swipeWork]. */
    private val swipeLearner by lazy { com.ryderdavid.voicebar.swipe.SwipeLearner.of(this) }

    private fun swipeRevisions() = Dictionary.of(this).revision to swipeLearner.revision

    /** The swipe dictionary: the word lists, your dictionary, and the words swiping learned from you. */
    private fun swipeLexicon(): com.ryderdavid.voicebar.swipe.SwipeDecoder.Lexicon {
        val lexicon = com.ryderdavid.voicebar.swipe.SwipeDecoder.Lexicon(usageLines().asSequence())
        Dictionary.of(this).all().forEach { lexicon.add(it.term, PERSONAL_WORD_FREQ) }
        swipeLearner.cap = PERSONAL_WORD_FREQ
        swipeLearner.words().forEach { lexicon.put(it.word, it.freq ?: return@forEach) }
        return lexicon
    }

    /** The models and the dictionary's tree; null when they couldn't load. Touched only on [swipeWork]. */
    private val swiperLoad = lazy<Swiper?> {
        val prefs = Prefs.get(this)
        // a native crash can't be caught: if the last load never finished, it took the keyboard down
        // with it, so swipe typing goes off rather than crash the keyboard every time it opens
        if (prefs.getBoolean(Prefs.SWIPE_LOADING, false)) {
            prefs.edit().putBoolean(Prefs.SWIPE_LOADING, false).putBoolean(Prefs.SWIPE_TYPING, false).commit()
            AppLog.log("swipe", "the last load crashed the keyboard: swipe typing turned off")
            (bar as? android.view.View)?.post { bar?.reloadSettings(); bar?.showMessage(getString(R.string.swipe_crashed)) }
            return@lazy null
        }
        prefs.edit().putBoolean(Prefs.SWIPE_LOADING, true).commit()
        runCatching {
            val t0 = SystemClock.uptimeMillis()
            val built = swipeRevisions()
            val lexicon = swipeLexicon()
            NativeHeapLog.event("swipe.load.begin")
            val models = com.ryderdavid.voicebar.swipe.SwipeModels.load(this)
            NativeHeapLog.event("swipe.load.end")
            AppLog.log("swipe", "ready in ${SystemClock.uptimeMillis() - t0} ms (${lexicon.nodes} dictionary nodes)")
            Swiper(models, lexicon, built)
        }.onFailure { AppLog.log("swipe", "couldn't load", it) }.getOrNull()
            .also { prefs.edit().putBoolean(Prefs.SWIPE_LOADING, false).apply() }
    }
    private val swiper: Swiper? get() = swiperLoad.value

    /**
     * On [swipeWork]: the swipe dictionary built again if your dictionary changed or a learned word
     * was taken out since, and learned words unused for weeks faded. Only once swiping has loaded.
     */
    private fun refreshSwipeWords() {
        if (!swiperLoad.isInitialized()) return
        swipeWork.execute {
            val s = swiper ?: return@execute
            val now = swipeRevisions()
            if (now != s.built) {
                val t0 = SystemClock.uptimeMillis()
                s.lexicon = swipeLexicon(); s.built = now
                AppLog.log("swipe", "dictionary built again in ${SystemClock.uptimeMillis() - t0} ms")
            }
            applySwipeLearned(s, swipeLearner.fade(System.currentTimeMillis()))
        }
    }

    /** On [swipeWork]: [changes] the learner made, put into the swipe dictionary and saved. */
    private fun applySwipeLearned(s: Swiper, changes: List<com.ryderdavid.voicebar.swipe.SwipeLearner.Change>) {
        if (changes.isEmpty()) return
        for (c in changes) {
            val f = c.freq
            if (f == null) s.lexicon.remove(c.word) else s.lexicon.put(c.word, f)
            AppLog.log("swipe", if (f == null) "forgot a learned word (${c.word.length} letters)" else "learned word (${c.word.length} letters) now counts $f")
        }
        if (mayLearnTyping()) com.ryderdavid.voicebar.swipe.SwipeLearner.save(this)
    }

    /**
     * Tells the swipe learner about a word, on [swipeWork] where the swipe dictionary lives. Nothing
     * when swiping isn't loaded or typing isn't learned from (a private field).
     */
    private fun swipeLearn(event: (com.ryderdavid.voicebar.swipe.SwipeLearner, com.ryderdavid.voicebar.swipe.SwipeDecoder.Lexicon) -> List<com.ryderdavid.voicebar.swipe.SwipeLearner.Change>) {
        if (!swiperLoad.isInitialized() || !mayLearnTyping()) return
        swipeWork.execute {
            val s = swiper ?: return@execute
            applySwipeLearned(s, event(swipeLearner, s.lexicon))
        }
    }

    /** You finished [word] after [left]: the swipe learner hears of it (a retake of a swipe's word, or not). */
    private fun swipeFinished(word: String, left: String) {
        val now = System.currentTimeMillis()
        swipeLearn { l, lex -> l.finished(word, left, now, lex::freqOf) }
    }

    /** The word a swipe just typed, and the other words it might have been (shown over the keyboard). */
    private var lastSwipe: Pair<String, List<String>>? = null

    /**
     * The cycle key's round (⋮ with a word entered): the word as it was and its suggestions, in
     * order, and which of them is in now. Kept while that word is still the one at the cursor.
     */
    private data class CycleRound(val words: List<String>, val at: Int)
    private var cycleRound: CycleRound? = null
    /**
     * The mark the period or comma key just put in (voicebar-67q), leaving the cursor at [end].
     * While the cursor is still right after it, its key tapped again cycles it through [cycle]
     * (. ! ? or , ; :).
     */
    private data class SmartMark(val mark: Char, val end: Int, val session: Long, val cycle: String)
    private var smartMark: SmartMark? = null

    /** [smartMark], while the cursor is still right after it (moving the cursor away forgets it: [onUpdateSelection]). */
    private fun smartMarkAt(state: EditorSnapshot): SmartMark? {
        val m = smartMark?.takeIf { it.session == typingSession && !state.selected } ?: return null
        // the mark as it is now (the typing check may have swapped it)
        val now = state.before.lastOrNull()?.takeIf { it in m.cycle } ?: return null
        return m.copy(mark = now)
    }

    /**
     * What the last swipe put in (its space and the word) while nothing else has happened since:
     * ⌫ takes all of it back at once, as in Gboard. Anything else (a key, a suggestion, the cursor
     * moving) and ⌫ deletes letter by letter again.
     */
    private var swipeAdded: String? = null
    /** Where the cursor was left after [swipeAdded], when known (-1 otherwise). */
    private var swipeEnd = -1

    override fun onSwipe(points: List<com.ryderdavid.voicebar.swipe.SwipeDecoder.Point>, keys: FloatArray, caps: Int, apostrophe: Boolean) {
        cleanKeyTypedAt = SystemClock.uptimeMillis()
        cancelSemanticCheck()
        clearCorrectionPreview()
        tapWindow.clear()
        // the words before, for the word model to weigh the swipe's words in (with the space it'll put first)
        val context = currentInputConnection?.getTextBeforeCursor(LM_CONTEXT_CHARS, 0)?.toString().orEmpty()
            .let { if (it.isEmpty() || it.last().isWhitespace() || it.last() in "([{\"“‘") it else "$it " }
        // at a sentence's start too: SmolLM2 reads what a sentence starts with (FUTO's says nothing there, and is left out)
        val useLm = wordModelWanted() != Prefs.WORD_MODEL_OFF && typingPolicy().swipeContext
        val session = typingSession
        swipeWork.execute {
            val s = swiper
            val t0 = SystemClock.uptimeMillis()
            val lm = if (useLm) wordModel() else null
            val weigh = lm?.let { m -> { cands: List<String> -> runCatching { m.score(context, cands) }.onFailure { AppLog.log("swipe", "word model failed", it) }.getOrNull() } }
            val found = s?.let { sw -> runCatching { sw.models.decode(points, keys, sw.lexicon, SWIPE_WORDS, weigh, apostrophe) }.onFailure { AppLog.log("swipe", "decode failed", it) }.getOrNull() }
                .orEmpty()
            val words = found.map { it.word }
            val ms = SystemClock.uptimeMillis() - t0
            (bar as? android.view.View)?.post {
                if (session != typingSession) return@post
                if (s == null) { bar?.showMessage(getString(R.string.swipe_unavailable)); return@post }
                AppLog.log("swipe", "${points.size} points${if (apostrophe) ", through the apostrophe" else ""}, ${ms} ms${lm?.let { " (${it.name})" } ?: ""}: " + words.joinToString(" · ").ifEmpty { "nothing" })
                val top = words.firstOrNull() ?: return@post
                // a correction you taught it wins over its own word; a name or abbreviation is written as it is
                val taught = if (typingPolicy().automatic == TypingPolicy.Automatic.FULL) learnedSpellingAlternative(top) ?: top else top
                val named = (if (lexiconReady) suggester.properCase(taught) else null) ?: taught
                // after a count ("30", "thirty", "several") a plural is meant, even through the apostrophe
                val best = if (lexiconReady) pluralAfterCount(named, context) else named
                fun cased(w: String) = when (caps) { 2 -> w.uppercase(); 1 -> w.replaceFirstChar { it.uppercaseChar() }; else -> w }
                val ic = currentInputConnection ?: return@post
                ownEdit()
                keyDuringDictation()
                clearOffer()
                contextFix = null
                // a space before it, unless it starts the field, a line, or follows a space or an opening bracket or quote
                val before = ic.getTextBeforeCursor(1, 0)
                val sep = if (before.isNullOrEmpty() || before.last().isWhitespace() || before.last() in "([{\"“‘") "" else " "
                val left = ic.getTextBeforeCursor(LM_CONTEXT_CHARS, 0)?.toString().orEmpty() + sep
                val word = cased(best)
                val atCursor = if (selStart >= 0 && selStart == selEnd) selStart else -1
                ic.commitText(sep + word, 1)
                swipeAdded = sep + word
                swipeEnd = if (atCursor >= 0) atCursor + (sep + word).length else -1
                learnTyped(best)
                lastFix = null
                suggestionSpace = false
                val others = (listOf(top) + words.drop(1)).filter { it != best }.map { cased(it) }
                lastSwipe = word to others
                // a swipe again in the same place replaces the keyboard's word there: a correction too
                val t = SystemClock.uptimeMillis()
                if (mayLearnTyping()) {
                    showOffer(learnedFixes.finished(word, left, t))
                    learnedFixes.made(word, left, t)
                }
                val wall = System.currentTimeMillis()
                swipeLearn { l, lex -> l.finished(word, left, wall, lex::freqOf) + l.swiped(word, left, wall) }
                val scored = found.map { cased(it.word) to it.score }.let { l -> if (l.none { it.first == word }) listOf(word to (found.firstOrNull()?.score ?: 0.0)) + l else l }
                wordFinished(word, left, swipe = scored)
                updateKeys()
                scheduleSemanticCheck()
            }
        }
    }

    /**
     * [word] as the plural it was meant to be, after a count in [left] ("30 year's" is "30 years"),
     * when that plural is a word; [word] as it is otherwise.
     */
    private fun pluralAfterCount(word: String, left: String): String {
        val plural = when {
            word.endsWith("'s") || word.endsWith("’s") -> word.dropLast(2) + "s"
            word.endsWith("s'") || word.endsWith("s’") -> word.dropLast(1)
            else -> return word
        }
        return if (WordSuggester.afterACount(left) && WordSuggester.pluralMadePossessive(plural, word) && suggester.known(plural)) plural else word
    }

    /** Suggestions for the word at the cursor, and whether a capital is due there. */
    private fun capitalize(state: EditorSnapshot): Boolean {
        val type = currentInputEditorInfo?.inputType ?: return false
        // A truncated prefix still includes the punctuation immediately preceding the cursor.
        return android.text.TextUtils.getCapsMode(state.before, state.before.length, type) != 0
    }

    private fun stripChoices(state: EditorSnapshot, word: String, fixed: String?, fallback: List<String>): List<StripChoice> {
        if (state.selected || state.start < 0) return emptyList()
        fun choice(text: String, source: String, role: StripChoice.Role): StripChoice =
            StripChoice(text, source, state.start - source.length, state.start, typingSession, editorRevision, suggester.revision, role)
        val preview = correctionPreview
        val ranked = preview?.ranked
        val repairs = when {
            ranked != null -> ranked.strip().map { candidate ->
                val role = when {
                    candidate == ranked.automatic -> StripChoice.Role.AUTOMATIC
                    candidate.family == TapDecoder.Family.LITERAL -> StripChoice.Role.LITERAL
                    else -> StripChoice.Role.MANUAL
                }
                choice(candidate.replacement, candidate.source, role)
            }
            fixed != null && preview != null -> listOf(choice(fixed, preview.typed, StripChoice.Role.AUTOMATIC),
                choice(word, word, StripChoice.Role.LITERAL))
            else -> emptyList()
        }
        val role = if (word.isEmpty()) StripChoice.Role.PREDICTION else StripChoice.Role.COMPLETION
        // nothing typed: the shortcut keys have the strip to themselves
        shortcuts(state).takeIf { it.isNotEmpty() && repairs.isEmpty() }?.let { return it }
        return (repairs + fallback.map { choice(it, word, role) }).distinctBy { it.text }.take(3)
    }

    /**
     * An empty field's strip: the voice bar's shortcut row keys (voicebar-vnp1), the ones chosen in
     * settings in the bar's order. The bar acts on a tap itself.
     */
    private fun shortcuts(state: EditorSnapshot): List<StripChoice> {
        if (state.before.isNotEmpty() || state.after.isNotEmpty() || state.selected) return emptyList()
        return QuickKey.forStrip(Prefs.get(this)).map {
            StripChoice(it.pref, "", state.start, state.start, typingSession, editorRevision, suggester.revision, StripChoice.Role.QUICK)
        }
    }

    private fun visibleAutomaticChoice(): StripChoice? = bar?.keyStripChoices?.firstOrNull()?.takeIf {
        it.role == StripChoice.Role.AUTOMATIC && bar?.keyOffer == null
    }

    private fun currentChoice(choice: StripChoice, state: EditorSnapshot): Boolean = !state.selected && choice.start >= 0 &&
        state.start == state.end && choice.end == state.start && choice.end - choice.start == choice.source.length &&
        choice.session == typingSession && choice.revision == editorRevision && choice.lexicalRevision == suggester.revision &&
        state.before.endsWith(choice.source)

    private fun updateKeys() {
        if (!keysOpen || typingEdit) return
        val b = bar ?: return
        val state = snapshot() ?: return
        val policy = typingPolicy()
        val cacheKey = KeyState(state, policy, suggester.revision, typingSession, correctionPreview, predicted, lastSwipe)
        if (lastKeyState == cacheKey) return
        val before = state.before
        b.keyAutoCap = capitalize(state)
        val word = com.ryderdavid.voicebar.voice.WordSuggester.currentWord(before)
        val swiped = lastSwipe?.takeIf { it.first == word }
        if (swiped == null) lastSwipe = null
        val protected = (tapDecodingEnabled || typingDiagnostics.enabled) &&
            ContextTypingCheck.protectedSpan(before + state.after, before.length - word.length, before.length)
        val canCorrect = policy.automatic == TypingPolicy.Automatic.FULL && swiped == null && word.isNotEmpty() &&
            !state.selected && state.after.firstOrNull()?.isLetter() != true && (!tapDecodingEnabled || !protected)
        val diagnosticsAllowed = typingDiagnostics.enabled && policy.learn && policy.automatic == TypingPolicy.Automatic.FULL && !state.selected && !protected
        val fixed = if (canCorrect) previewCorrection(word, before, diagnosticsAllowed) else {
            if (correctionPreview != null || previewCheck != null) clearCorrectionPreview()
            null
        }
        val lookupStart = typingDiagnostics.begin(diagnosticsAllowed)
        val suggestions = if (!policy.suggestions) emptyList() else swiped?.second ?: if (word.isEmpty()) predictions(state, policy) else suggester.suggest(word)
        val odds = if (policy.suggestions) suggester.nextLetters(if (swiped != null) "" else word) else null
        typingDiagnostics.end(lookupStart, diagnosticsAllowed, TypingDiagnostics.Timing.PREFIX)
        val spelling = if (policy.suggestions) spellingChoices(state) else emptyList()
        val extension = extensionChoices(state)
        if (extension.isNotEmpty()) {
            b.keyStripChoices = extension
            b.keyCorrectionPending = false
        } else if (spelling.isNotEmpty()) {
            b.keyStripChoices = spelling
            b.keyCorrectionPending = false
        } else if (tapDecodingEnabled) {
            val choices = if (policy.suggestions) stripChoices(state, word, fixed, suggestions) else emptyList()
            b.keyStripChoices = choices
            b.keyCorrectionPending = choices.firstOrNull()?.role == StripChoice.Role.AUTOMATIC
            if (diagnosticsAllowed && b.keyOffer == null) for (choice in choices.filterNot { it.shortcut }) {
                typingDiagnostics.record(true, when (choice.role) {
                    StripChoice.Role.AUTOMATIC -> TypingDiagnostics.Event.STRIP_AUTOMATIC
                    StripChoice.Role.MANUAL -> TypingDiagnostics.Event.STRIP_MANUAL
                    StripChoice.Role.LITERAL -> TypingDiagnostics.Event.STRIP_LITERAL
                    StripChoice.Role.COMPLETION -> TypingDiagnostics.Event.STRIP_COMPLETION
                    StripChoice.Role.PREDICTION -> TypingDiagnostics.Event.STRIP_PREDICTION
                    StripChoice.Role.QUICK, StripChoice.Role.SPELLING, StripChoice.Role.EXTENSION -> continue
                })
            }
        } else {
            b.keySuggestions = if (fixed != null) (listOf(fixed, word) + suggestions).distinct().take(3) else suggestions
            b.keyCorrectionPending = fixed != null
        }
        if (!policy.suggestions) clearOffer()
        // a word entered with others it could be: ⋮ cycles through them
        b.keyCycle = policy.suggestions && cycleWords(state, word).size > 1
        b.keyOdds = odds
        b.keySpaceOdds = if (policy.suggestions && swiped == null && !state.selected) suggester.endOdds(word) else null
        lastKeyState = KeyState(state, policy, suggester.revision, typingSession, correctionPreview, predicted, lastSwipe)
        scheduleCleanKey(state)
    }

    override fun onTapText(text: String, evidence: TapEvidence) {
        if (evidence.emitted != ' ') onLetterTap(evidence.measured, evidence.layout)
        val start = typingDiagnostics.begin(typingDiagnostics.enabled && mayLearnTyping())
        if (start == 0L) { keyboardText(text, evidence); return }
        val timing = TapTiming(start)
        tapTiming = timing
        try { keyboardText(text, evidence) } finally { tapTiming = null }
        if (timing.allowed) {
            typingDiagnostics.duration(true, TypingDiagnostics.Timing.KEYBOARD, SystemClock.elapsedRealtimeNanos() - timing.started - timing.editorNanos)
            typingDiagnostics.duration(true, TypingDiagnostics.Timing.EDITOR, timing.editorNanos)
            if (pendingTapFrame == 0L) pendingTapFrame = timing.started
        }
    }

    override fun onKeyboardFrame() {
        if (pendingTapFrame == 0L) return
        typingDiagnostics.end(pendingTapFrame, mayLearnTyping(), TypingDiagnostics.Timing.FRAME)
        pendingTapFrame = 0L
    }

    override fun onText(text: String) { stopPasscode(); keyboardText(text, null) }

    private fun keyboardText(text: String, contact: TapEvidence?) {
        cleanKeyTypedAt = SystemClock.uptimeMillis()
        // the period or comma again, right after the mark its key put in: the next mark instead (. ! ? or , ; :)
        val cycle = MARK_CYCLES[text.singleOrNull()]
        if (cycle != null) snapshot(fresh = true)?.let { smartMarkAt(it) }?.takeIf { it.cycle == cycle }?.let { m -> cycleMark(m); return }
        cancelSemanticCheck(keepCompleted = true)
        // Space always reconciles against the app before consuming a visible, frozen decision.
        snapshot(fresh = text == " ")
        typingEdit = true
        try { typeText(text, contact) } finally {
            typingEdit = false
            // a period or comma from its key: a tap on it again cycles it; anything else moves on
            smartMark = if (cycle != null) snapshot()?.takeIf { it.before.endsWith(text) }?.let { SmartMark(text[0], it.start, typingSession, cycle) } else null
            updateKeys(); scheduleSemanticCheck()
        }
    }

    private fun typeText(text: String, contact: TapEvidence?) {
        val press = spaceDecision
        val displayedCenter = if (press != null) press.center else bar?.keySuggestions?.firstOrNull().takeIf { bar?.keyOffer == null }
        val ic = currentInputConnection ?: return
        ownEdit()
        keyDuringDictation()
        val state = snapshot() ?: return
        val before = state.before
        val policyAtTap = if (tapDecodingEnabled || typingDiagnostics.enabled) typingPolicy() else null
        val protected = policyAtTap?.automatic == TypingPolicy.Automatic.FULL &&
            ContextTypingCheck.protectedSpan(before + state.after, before.length - WordSuggester.currentWord(before).length, before.length)
        val measured = contact?.takeIf {
            !state.selected && !protected && policyAtTap?.automatic == TypingPolicy.Automatic.FULL && policyAtTap.learn
        }
        if (measured != null && typingDiagnostics.enabled) {
            tapTiming?.allowed = true
            typingDiagnostics.record(true, if (measured.base == measured.emitted)
                TypingDiagnostics.Event.GEOMETRIC_MATCH else TypingDiagnostics.Event.GEOMETRIC_OVERRIDE)
            typingDiagnostics.record(true, if (measured.center) TypingDiagnostics.Event.CENTER else TypingDiagnostics.Event.EDGE)
            if (measured.kind != TapEvidence.Kind.DIRECT) typingDiagnostics.record(true, TypingDiagnostics.Event.ROLLOVER)
        }
        val now = SystemClock.uptimeMillis()
        // typing speed (smoothed gap between keys): a number tapped fast, inside a word, is probably the letter under it
        val keyGap = now - lastTextKeyAt
        lastTextKeyAt = now
        keyGapEma = if (keyGap > 1500) 1000L else (keyGapEma * 0.6 + keyGap * 0.4).toLong()
        if (before.isEmpty() || !before.last().isLetterOrDigit()) tokenAllFast = true
        if (text.length == 1 && text[0] in '0'..'9') tokenAllFast = tokenAllFast && keyGapEma < DIGIT_SLIP_GAP_MS
        lastFix = null
        swipeAdded = null
        val trackClassic = !tapDecodingEnabled || (policyAtTap?.automatic == TypingPolicy.Automatic.FULL && !protected)
        val tap = pendingTap.takeIf { trackClassic }
        pendingTap = null
        if (!trackClassic) { tapTrail.clear(); keyGrid = null }
        tap?.let { keyGrid = it.second }
        val afterSuggestion = suggestionSpace
        suggestionSpace = false
        clearOffer()
        contextFix = null
        // a letter straight after a swiped word is the next word: a space between them
        if (com.ryderdavid.voicebar.voice.WordSuggester.spaceAfterSwipe(before, lastSwipe?.first, text)) {
            lastSwipe = null
            if (trackClassic) tapTrail.typed("", text[0], tap?.first)
            commitTyping(" $text")
            atPauseLater()
            return
        }
        if (trackClassic && text.length == 1 && text[0].isLetter()) tapTrail.typed(WordSuggester.currentWord(before), text[0], tap?.first)
        when {
            text == " " -> {
                val policy = typingPolicy()
                val context = before
                val pressMatches = press == null || press.session == typingSession && press.revision == editorRevision && press.snapshot?.let {
                    it.before == state.before && it.after == state.after && !state.selected &&
                        (it.start < 0 || it.start == state.start)
                } == true
                // two spaces after a word: a period and a space (the next predicted word is a flick right on space)
                if (now - lastSpaceAt < DOUBLE_SPACE_MS && policy.smartPunctuation && !state.selected && before.length >= 2 && before.endsWith(" ") && before[before.length - 2].isLetterOrDigit()) {
                    lastSpaceAt = 0L
                    clearCorrectionPreview()
                    commitTyping(". ", 1)
                    return
                }
                lastSpaceAt = now
                if (digitSlipFix(before, state, policy)) return
                val word = com.ryderdavid.voicebar.voice.WordSuggester.currentWord(before)
                val shown = displayedCenter
                val preview = (if (press != null) press.preview else correctionPreview)?.takeIf { pressMatches && it.context == context && it.word == word }
                val chosen = (if (press != null) press.choice else visibleAutomaticChoice())?.takeIf {
                    bar?.keyOffer == null && currentChoice(it, state) && it.source == preview?.typed && it.text == preview.fixed
                }
                val fixed = preview?.fixed?.takeIf { policy.automatic == TypingPolicy.Automatic.FULL &&
                    it == shown && (!tapDecodingEnabled || chosen != null) && !state.selected && state.after.firstOrNull()?.isLetter() != true }
                if (tapDecodingEnabled && chosen != null && fixed != null) {
                    // logged too: what the decoder put in is what later tuning most needs to see
                    if (word.length >= 2 && mayLearnTyping() && Prefs.get(this).getBoolean(Prefs.TAP_LOG, true)) {
                        val key = (KeyFixes.fix(word) ?: KeyFixes.inContext(word, before.dropLast(word.length))) == fixed
                        tapLog.record(word, if (key) null else fixed, tapTrail.forWord(word), keyGrid, keyGapEma)
                    }
                    if (!applyStripRepair(chosen, state, explicit = false, space = measured) && snapshot(fresh = true)?.let {
                            it.before == state.before && it.after == state.after && !it.selected
                        } == true) commitTyping(" ")
                    return
                }
                val keyFix = (KeyFixes.fix(word) ?: KeyFixes.inContext(word, before.dropLast(word.length))).takeIf { it == fixed }
                // a split or join replaces more than the word: [remove] characters, put back by ⌫ as [typed]
                val remove = if (fixed != null) preview?.remove ?: word.length else word.length
                val typed = if (fixed != null) preview?.typed ?: word else word
                if (word.length >= 2 && mayLearnTyping() && Prefs.get(this).getBoolean(Prefs.TAP_LOG, true))
                    tapLog.record(word, if (keyFix == null) fixed else null, tapTrail.forWord(word), keyGrid, keyGapEma)
                clearCorrectionPreview()
                lastBreak = null
                // what's learned is the word meant: the correction, not the slip (each word of a split)
                (if (keyFix == null && fixed != null) fixed else word).split(' ').forEach { learnTyped(it) }
                if (word.isNotEmpty()) {
                    val left = before.dropLast(remove)
                    // autocorrect's word is the keyboard's own (yours replacing it later is a correction); yours is yours
                    if (mayLearnTyping()) {
                        if (keyFix == null && fixed != null) learnedFixes.made(fixed, left, now)
                        else showOffer(learnedFixes.finished(fixed ?: word, left, now))
                    }
                    // as typed, it may be a swipe's word retyped (autocorrect's own word waits for ⌫: [undoFix])
                    if (fixed == null) swipeFinished(word, left)
                    val meant = fixed ?: word
                    wordFinished(meant.substringAfterLast(' '), left + meant.substringBeforeLast(' ', "").let { if (it.isEmpty()) "" else "$it " })
                }
                if (fixed != null) {
                    commitTyping("$fixed ", remove)
                    lastFix = typed to fixed
                    lastFixCorrected = keyFix == null
                    return
                }
                if (word.isNotEmpty() && !state.selected) {
                    commitTyping(" ", contact = measured)
                    lastBreak = editorSnapshot?.before?.takeLast(BREAK_TAIL)
                    val protectedChoice = preview?.ranked?.let { it.capped || it.alternatives.isNotEmpty() } == true
                    // a fix that wasn't showing at Space never changes the word behind you where
                    // misspellings are underlined (voicebar-c3y): the underline offers it instead
                    if (lexiconReady && pressMatches && !protectedChoice && !marksWanted() && policy.automatic == TypingPolicy.Automatic.FULL &&
                        state.after.firstOrNull()?.isLetter() != true && lastSwipe?.first != word &&
                        word.length >= 2 && canCorrectTypedWord(word, before) && !suggester.known(word)) {
                        checkFinishedWord(word)
                    }
                    return
                }
            }
            // a suggestion's space: the punctuation goes right after the word
            text.length == 1 && text[0] in ".,?!;:" && afterSuggestion && before.endsWith(" ") -> {
                commitTyping("$text ", 1)
                return
            }
            text.length == 1 && text[0] in ".,?!;:" -> {
                pauseHandler.removeCallbacks(pauseCheck)
                val word = com.ryderdavid.voicebar.voice.WordSuggester.currentWord(before)
                learnTyped(word)
                // the word before this one is weighed with it; nothing after a sentence's end is weighed with it
                if (word.isNotEmpty()) {
                    val left = before.dropLast(word.length)
                    if (mayLearnTyping()) showOffer(learnedFixes.finished(word, left, now))
                    swipeFinished(word, left)
                    wordFinished(word, left)
                }
                pendingWord = null
            }
        }
        commitTyping(text, contact = measured)
        if (text.length == 1 && (text[0].isLetter() || text[0] == '\'')) atPauseLater()
    }

    private var lastTextKeyAt = 0L
    private var keyGapEma = 1000L
    /** Every number tapped in the word being typed came in fast typing. */
    private var tokenAllFast = true

    /**
     * Space after a word with a number tapped inside it, fast ("lo9knat"): the digit is read as the letter key under
     * it and the word put right, when that makes a clear word or words. Slow taps keep their numbers.
     */
    private fun digitSlipFix(before: String, state: EditorSnapshot, policy: TypingPolicy.Decision): Boolean {
        if (!tokenAllFast || !lexiconReady || state.selected || policy.automatic != TypingPolicy.Automatic.FULL) return false
        if (state.after.firstOrNull()?.isLetter() == true) return false
        var i = before.length
        while (i > 0 && (before[i - 1].isLetterOrDigit() || before[i - 1] == '\'' || before[i - 1] == '’')) i--
        val token = before.substring(i)
        if (token.none { it in '0'..'9' }) return false
        val fixed = suggester.digitSlip(token, keyGrid) ?: return false
        clearCorrectionPreview()
        lastBreak = null
        fixed.split(' ').forEach { learnTyped(it) }
        val left = before.dropLast(token.length)
        wordFinished(fixed.substringAfterLast(' '), left + fixed.substringBeforeLast(' ', "").let { if (it.isEmpty()) "" else "$it " })
        commitTyping("$fixed ", token.length)
        lastFix = token to fixed
        lastFixCorrected = true
        AppLog.log("keys", "number slip: '$token' read as '$fixed'")
        return true
    }

    /** Weighs the word before at a pause in typing ([weighAtPause]), unless another key comes first. */
    private fun atPauseLater() {
        pauseHandler.removeCallbacks(pauseCheck)
        pauseHandler.postDelayed(pauseCheck, PAUSE_CHECK_MS)
    }

    override fun onMark(mark: String) {
        clearCorrectionPreview()
        val ic = currentInputConnection ?: return
        ownEdit()
        keyDuringDictation()
        swipeAdded = null
        lastSwipe = null
        lastFix = null
        suggestionSpace = false
        pendingWord = null
        contextFix = null
        clearOffer()
        val (back, typed) = Marks.insertion(ic.getTextBeforeCursor(8, 0), mark)
        ic.beginBatchEdit()
        if (back > 0) ic.deleteSurroundingText(back, 0)
        ic.commitText(typed, 1)
        ic.endBatchEdit()
        scheduleSemanticCheck()
    }

    override fun onSuggestion(word: String) {
        clearCorrectionPreview()
        if (!typingPolicy().suggestions) return
        val ic = currentInputConnection ?: return
        ownEdit()
        keyDuringDictation()
        val typed = com.ryderdavid.voicebar.voice.WordSuggester.currentWord(ic.getTextBeforeCursor(48, 0))
        val left = (ic.getTextBeforeCursor(LM_CONTEXT_CHARS, 0)?.toString() ?: "").dropLast(typed.length)
        val replacingSwipe = typed.isNotEmpty() && lastSwipe?.first == typed
        swipeAdded = null
        clearOffer()
        contextFix = null
        ic.beginBatchEdit()
        if (typed.isNotEmpty()) ic.deleteSurroundingText(typed.length, 0)
        ic.commitText("$word ", 1)
        ic.endBatchEdit()
        editorSnapshot = null; lastKeyState = null; editorRevision++
        learnTyped(word)
        suggestionSpace = true
        lastFix = null
        // another of the swipe's words, or a word typed over the keyboard's own: a correction
        if (typed.isNotEmpty() && mayLearnTyping()) showOffer(learnedFixes.finished(word, left, SystemClock.uptimeMillis()))
        if (typed.isNotEmpty()) swipeFinished(word, left)
        // the word before is weighed with this one (a swipe's word already was); a word picked isn't second-guessed
        wordFinished(word, left, check = !replacingSwipe)
        pendingWord = null
        rememberKeptChoice(left, word)
        updateKeys()
        scheduleSemanticCheck()
    }

    /**
     * The words the cycle key goes round for [word] at the cursor: the word itself, then the strip's
     * other words, best first. Empty when there's no word right at the cursor (or it's mid-word, or
     * a selection), or nothing else to offer.
     */
    private fun cycleWords(state: EditorSnapshot, word: String): List<String> {
        if (word.isEmpty() || state.selected || state.after.firstOrNull()?.isLetter() == true || bar?.keyOffer != null) return emptyList()
        cycleRound?.let { r -> if (r.words.getOrNull(r.at) == word && lastSwipe?.first == word) return r.words }
        val b = bar ?: return emptyList()
        val shown = if (tapDecodingEnabled) b.keyStripChoices.map { it.text } else b.keySuggestions
        val words = (listOf(word) + shown.filter { it != word && it.isNotBlank() && ' ' !in it }).distinct()
        return if (words.size > 1) words else emptyList()
    }

    /**
     * ⋮ as the cycle key: the word at the cursor becomes the next of its suggestions, then the next,
     * and back round to the word as it was. Nothing else changes: no space, and the strip goes on
     * showing the round's other words. ⌫ after a swipe still takes the whole (new) word back.
     */
    override fun onKeyCycle() {
        if (!typingPolicy().suggestions) return
        val state = snapshot(fresh = true) ?: return
        val word = com.ryderdavid.voicebar.voice.WordSuggester.currentWord(state.before)
        val words = cycleWords(state, word)
        if (words.size < 2) return
        val at = cycleRound?.takeIf { it.words === words }?.at ?: 0
        val next = (at + 1) % words.size
        val now = words[next]
        val ic = currentInputConnection ?: return
        cancelSemanticCheck()
        clearCorrectionPreview()
        ownEdit()
        keyDuringDictation()
        clearOffer()
        contextFix = null
        lastFix = null
        pendingWord = null
        tapWindow.clear()
        ic.beginBatchEdit()
        ic.deleteSurroundingText(word.length, 0)
        ic.commitText(now, 1)
        ic.endBatchEdit()
        // a swipe's word swapped: ⌫ still takes all of it (and the swipe's space) back
        swipeAdded = swipeAdded?.takeIf { it.endsWith(word) }?.let { it.dropLast(word.length) + now }
        if (swipeAdded != null && swipeEnd >= 0) swipeEnd += now.length - word.length
        cycleRound = CycleRound(words, next)
        // to the swipe learner, the word swapped for another of its words is a retake, and the new one a swipe
        if (lastSwipe?.first == word) {
            val left = state.before.dropLast(word.length); val wall = System.currentTimeMillis()
            swipeLearn { l, lex -> l.finished(now, left, wall, lex::freqOf) + l.swiped(now, left, wall) }
        }
        lastSwipe = now to words.filter { it != now }
        editorSnapshot = null; lastKeyState = null; editorRevision++
        AppLog.log("swipe", "cycle key: ${next + 1} of ${words.size}")
        updateKeys()
        scheduleSemanticCheck()
    }

    /** The period or comma tapped again: the mark becomes the next of . ! ? or , ; : (and back round). */
    private fun cycleMark(m: SmartMark) {
        val cycle = m.cycle
        val next = cycle[(cycle.indexOf(m.mark) + 1) % cycle.length]
        cancelSemanticCheck()
        clearCorrectionPreview()
        ownEdit()
        keyDuringDictation()
        // through commitTyping, which keeps the cursor it predicts until the editor's own report catches up
        commitTyping(next.toString(), remove = 1)
        smartMark = m.copy(mark = next)
        // the mark is the writer's own choice now: the typing check leaves this sentence be
        snapshot()?.let { st -> TypingCleanup.segments(st.before, st.start).lastOrNull { it.complete }?.let { rememberChecked(it.key) } }
        AppLog.log("keys", "mark cycled: $next")
        updateKeys()
    }

    override fun onStripChoice(choice: StripChoice) {
        val state = snapshot(fresh = true) ?: return
        if (choice.role == StripChoice.Role.SPELLING) {
            if (bar?.keyOffer == null && choice in bar?.keyStripChoices.orEmpty()) applySpellingFix(choice, state)
            return
        }
        // an extension's suggestion: wherever it showed (email boxes too, where word suggestions are off)
        if (choice.passwords) { bar?.passwordsOpen = true; return }
        if (choice.role == StripChoice.Role.EXTENSION) {
            if (bar?.keyOffer == null && choice in bar?.keyStripChoices.orEmpty() && currentChoice(choice, state)) insertExtensionOffer(choice)
            return
        }
        if (bar?.keyOffer != null || choice !in bar?.keyStripChoices.orEmpty() || !currentChoice(choice, state) ||
            !typingPolicy().suggestions) return
        when (choice.role) {
            StripChoice.Role.QUICK, StripChoice.Role.SPELLING, StripChoice.Role.EXTENSION -> Unit // the bar acts on its shortcut keys itself (fixes and extensions went in above)
            StripChoice.Role.COMPLETION, StripChoice.Role.PREDICTION, StripChoice.Role.LITERAL -> onSuggestion(choice.text)
            StripChoice.Role.AUTOMATIC, StripChoice.Role.MANUAL -> {
                cancelSemanticCheck(keepCompleted = true)
                typingEdit = true
                try {
                    ownEdit()
                    keyDuringDictation()
                    applyStripRepair(choice, state, explicit = true)
                } finally { typingEdit = false; updateKeys(); scheduleSemanticCheck() }
            }
        }
    }

    private fun applyStripRepair(choice: StripChoice, state: EditorSnapshot, explicit: Boolean, space: TapEvidence? = null): Boolean {
        if (!currentChoice(choice, state) || bar?.keyOffer != null || state.after.firstOrNull()?.isLetter() == true ||
            typingPolicy().automatic != TypingPolicy.Automatic.FULL ||
            ContextTypingCheck.protectedSpan(state.before + state.after, state.before.length - choice.source.length, state.before.length)) return false
        val ic = currentInputConnection ?: return false
        val left = state.before.dropLast(choice.source.length)
        val typed = "${choice.text} "
        val rank = correctionPreview?.ranked?.ranked?.indexOfFirst { it.source == choice.source && it.replacement == choice.text }
        lastFix = null
        clearCorrectionPreview()
        lastBreak = null
        // only other capitals ("ai" as "AI"), put in by the space: its taps still spell it, for a join after
        val recased = space != null && tapDecodingEnabled && choice.text != choice.source && choice.text.equals(choice.source, ignoreCase = true)
        if (!recased) tapWindow.clear()
        tapTrail.clear()
        lastKeyState = null
        val applied = editorRoundTrip { SemanticEdit.replaceTail(ic, choice.source, typed) }
        editorRevision++
        if (recased && applied) tapWindow.recased(state.before, choice.text, space!!, editorRevision) else tapWindow.clear()
        if (!applied) {
            editorSnapshot = null
            typingDiagnostics.record(mayLearnTyping(), TypingDiagnostics.Event.EDIT_REJECTED)
            return false
        }
        val cursor = choice.start + typed.length
        editorSnapshot = state.copy(before = (left + typed).takeLast(LM_CONTEXT_CHARS), start = cursor, end = cursor)
        val keyFix = (KeyFixes.fix(choice.source) ?: KeyFixes.inContext(choice.source, left)) == choice.text
        lastFix = choice.source to choice.text
        lastFixCorrected = !keyFix
        swipeAdded = null
        contextFix = null
        suggestionSpace = explicit
        if (!keyFix) choice.text.split(' ').forEach(::learnTyped)
        if (mayLearnTyping() && !keyFix) learnedFixes.made(choice.text, left, SystemClock.uptimeMillis())
        val previous = choice.text.substringBeforeLast(' ', "")
        wordFinished(choice.text.substringAfterLast(' '), left + if (previous.isEmpty()) "" else "$previous ", check = !explicit)
        if (explicit) {
            pendingWord = null
            rememberKeptChoice(left, choice.text)
        }
        typingDiagnostics.record(mayLearnTyping(), if (explicit) TypingDiagnostics.Event.ACCEPTED_MANUAL else TypingDiagnostics.Event.ACCEPTED_SPACE)
        if (rank != null && rank >= 0) typingDiagnostics.record(mayLearnTyping(), when (rank) {
            0 -> TypingDiagnostics.Event.RANK_ONE
            1, 2 -> TypingDiagnostics.Event.RANK_TWO_OR_THREE
            else -> TypingDiagnostics.Event.RANK_LOWER
        })
        return true
    }

    /** ⌫ right after a swipe: the whole word goes, and the space the swipe put before it. */
    private fun deleteSwipe(): Boolean {
        val added = swipeAdded ?: return false
        swipeAdded = null
        if (selStart >= 0 && selStart != selEnd) return false // a selection: ⌫ deletes that, as always
        val ic = currentInputConnection ?: return false
        val n = com.ryderdavid.voicebar.voice.WordSuggester.swipeToDelete(ic.getTextBeforeCursor(added.length, 0), added)
        if (n == 0) return false
        ownEdit()
        keyDuringDictation()
        ic.deleteSurroundingText(n, 0)
        lastFix = null
        suggestionSpace = false
        lastSwipe = null
        AppLog.log("swipe", "⌫ took back the swiped word")
        return true
    }

    /** ⌫ right after a fix on a space: back to what was typed, without the space. */
    private fun undoFix(): Boolean {
        val (typed, fixed) = lastFix ?: return false
        lastFix = null
        if (lastFixCorrected && Prefs.get(this).getBoolean(Prefs.TAP_LOG, true)) tapLog.undone(typed, fixed)
        // autocorrect got it wrong: the word as typed is meant, and stays as typed from now on
        val ic = currentInputConnection ?: return false
        val state = snapshot(fresh = true) ?: return false
        val before = state.before
        if (!before.endsWith("$fixed ") || !SemanticEdit.replaceTail(ic, "$fixed ", typed)) return false
        ownEdit()
        val cursor = if (state.start < 0) -1 else state.start - fixed.length - 1 + typed.length
        editorSnapshot = state.copy(before = (before.dropLast(fixed.length + 1) + typed).takeLast(LM_CONTEXT_CHARS), start = cursor, end = cursor)
        if (mayLearnTyping()) learnedFixes.forget(before.dropLast(fixed.length + 1))
        // the word you typed, put back: maybe a swipe's word retyped (a name autocorrect didn't know)
        swipeFinished(typed, before.dropLast(fixed.length + 1))
        // once is left as typed for now (⌫ is often just the start of deleting it); twice, kept for good
        if (lastFixCorrected && lexiconReady && mayLearnTyping() && suggester.undone(typed, fixed))
            AppLog.log("keys", "\"$typed\" put back twice after a fix: kept as typed")
        typingDiagnostics.record(mayLearnTyping(), TypingDiagnostics.Event.UNDONE)
        return true
    }

    /** The field's selection as last reported. */
    private var selStart = -1
    private var selEnd = -1

    /**
     * The cursor joystick's side of things. An IME can't draw inside the app's text, so the
     * target marker is shown as a one-character selection at the target (the field highlights
     * it); a tap collapses it to a cursor there. Left and right move the target by characters
     * directly; up and down ask the app to move a cursor by a line (so wrapped lines work) and
     * read where it landed. Selecting keeps the anchor at the cursor and moves the other end.
     */
    private inner class Stick {
        var active = false
        /** Where the blinking cursor is (or the selection's fixed end), and where the stick is aimed. */
        var cursor = 0
        var target = 0
        /** The one-character highlight standing in for the marker, while it's up. */
        var markStart = -1
        var markEnd = -1
        var selecting = false
        var anchor = 0
        /** A real selection that was up when aiming began: it comes back if the aim isn't taken. */
        private var keptStart = -1
        private var keptEnd = -1

        /** Puts back what aiming covered up: the selection that was there, or the cursor. */
        private fun restore() {
            if (keptStart >= 0) setSel(keptStart, keptEnd) else setSel(cursor, cursor)
            keptStart = -1; keptEnd = -1
        }
        /** A line move is out with the app; the next collapsed cursor report is where it landed. */
        var awaitingLine = false
        private var awaitingSince = 0L
        /** Where the line move started from: reports of the cursor still there aren't its answer. */
        private var lineFrom = -1
        private var length = 0

        /** A line move that never answered (the first or last line): give up on it. */
        private fun lineTimedOut(): Boolean {
            if (awaitingLine && SystemClock.uptimeMillis() - awaitingSince > LINE_MOVE_TIMEOUT_MS) {
                awaitingLine = false
                if (!selecting) mark()
            }
            return !awaitingLine
        }

        fun start() {
            active = true
            selecting = false
            awaitingLine = false
            cursor = if (selStart >= 0) selEnd else 0
            target = cursor
            clearMark()
            refreshLength()
        }

        fun end() {
            if (!active) return
            // aimed but never tapped: the cursor (or selection) stays where it was
            if (markStart >= 0 || awaitingLine) restore()
            active = false
            clearMark()
        }

        private fun refreshLength() {
            val et = currentInputConnection?.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)
            length = if (et?.text != null) et.startOffset + et.text.length else Int.MAX_VALUE / 2
        }

        private fun clearMark() { markStart = -1; markEnd = -1 }

        private fun setSel(a: Int, b: Int) {
            lastOwnEditAt = SystemClock.uptimeMillis()
            currentInputConnection?.setSelection(a, b)
        }

        /** Moves the blinking cursor to the target, between characters, as it's aimed. */
        private fun mark() {
            keptStart = -1; keptEnd = -1
            clearMark()
            cursor = target
            setSel(target, target)
        }

        fun step(cols: Int, lines: Int) {
            if (selecting) { stepSelecting(cols, lines); return }
            if (!lineTimedOut()) return
            if (lines != 0) {
                // at the very start or end an arrow would move focus out of the field instead
                if ((lines < 0 && target == 0) || (lines > 0 && target >= length)) return
                if (markStart < 0 && keptStart < 0 && selStart != selEnd && selStart >= 0) { keptStart = selStart; keptEnd = selEnd }
                awaitingLine = true
                awaitingSince = SystemClock.uptimeMillis()
                lineFrom = target
                // let the app move a real cursor a line, so wrapping is respected
                clearMark()
                setSel(target, target)
                repeat(kotlin.math.abs(lines)) { sendDownUpKeyEvents(if (lines > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP) }
                return
            }
            target = (target + cols).coerceIn(0, length)
            mark()
        }

        private fun stepSelecting(cols: Int, lines: Int) {
            if (!lineTimedOut()) return
            if (lines != 0) {
                if ((lines < 0 && target == 0) || (lines > 0 && target >= length)) return
                awaitingLine = true
                awaitingSince = SystemClock.uptimeMillis()
                lineFrom = target
                val code = if (lines > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                val ic = currentInputConnection ?: return
                lastOwnEditAt = SystemClock.uptimeMillis()
                val meta = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
                repeat(kotlin.math.abs(lines)) {
                    val now = SystemClock.uptimeMillis()
                    ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta))
                    ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta))
                }
                return
            }
            target = (target + cols).coerceIn(0, length)
            setSel(anchor, target)
        }

        /** Takes the marker down, putting the cursor back where it was. */
        fun dropMark() {
            if (markStart < 0) return
            clearMark()
            target = cursor
            restore()
        }

        /** The knob was held still: select from the cursor. */
        fun select() {
            keptStart = -1; keptEnd = -1
            selecting = true
            awaitingLine = false
            anchor = cursor
            target = cursor
            clearMark()
            setSel(cursor, cursor)
        }

        /** A tap: the cursor jumps to the target. */
        fun tap() {
            keptStart = -1; keptEnd = -1
            awaitingLine = false
            selecting = false
            cursor = target
            clearMark()
            setSel(cursor, cursor)
        }

        /**
         * A selection report while the joystick is up. True when it's our own marker (so the
         * keyboard shouldn't treat it as the user's selection).
         */
        /**
         * The end of a reported selection that the stick is moving. Apps report selections
         * normalized (start <= end), so a selection grown leftward of the anchor comes back with the
         * moving end first: taking "end" there snapped the target back to the anchor every step, and
         * a leftward drag just rattled one or two characters from it.
         */
        private fun movingEnd(start: Int, end: Int): Int = stickMovingEnd(anchor, target, start, end)

        fun onSelection(start: Int, end: Int): Boolean {
            if (awaitingLine) {
                if (selecting) {
                    val moved = movingEnd(start, end)
                    if (moved == lineFrom) return false
                    awaitingLine = false
                    target = moved
                    return false // a real selection, grown a line
                }
                if (start != end || start == lineFrom) return true // not the line move's answer yet
                awaitingLine = false
                target = start
                mark()
                return true
            }
            if (start == markStart && end == markEnd && markStart >= 0) return true
            if (!selecting && start == end && markStart < 0) {
                // the cursor moved some other way (an edit button, the app): follow it
                cursor = start
                target = start
            }
            if (selecting) target = movingEnd(start, end)
            refreshLength()
            return false
        }
    }
    private val stick = Stick()

    override fun onStickStart() {
        stick.start()
    }

    override fun onStickStep(cols: Int, lines: Int, selecting: Boolean) = stick.step(cols, lines)
    override fun onStickTap() = stick.tap()
    override fun onStickSelect() = stick.select()
    override fun onStickEnd() = stick.end()

    /** When we last typed or edited, so our own cursor moves aren't mistaken for the user's taps. */
    private var lastOwnEditAt = 0L

    private fun ownEdit() {
        finishedWordWork.cancelPending()
        if (!typingEdit) { cancelSemanticCheck(); editorSnapshot = null; lastKeyState = null; editorRevision++; clearCorrectionPreview(); tapWindow.clear() }
        lastOwnEditAt = SystemClock.uptimeMillis()
    }

    /** Whether the clipboard holds something pasteable as text, from its description only. */
    private fun clipHasText(): Boolean {
        val clip = getSystemService(ClipboardManager::class.java) ?: return false
        if (!clip.hasPrimaryClip()) return false
        val desc = clip.primaryClipDescription ?: return true
        return desc.mimeTypeCount == 0 || (0 until desc.mimeTypeCount).any {
            desc.getMimeType(it).startsWith("text/") || desc.getMimeType(it) == android.content.ClipDescription.MIMETYPE_TEXT_URILIST
        }
    }

    /** [copied]: the clipboard just changed (so it was copied now, where the system keeps no time). */
    private fun refreshCanPaste(copied: Boolean = false) {
        val can = runCatching { clipHasText() }.getOrDefault(false)
        bar?.canPaste = can
        val start = if (can) runCatching { clipStart() }.getOrNull() else null
        bar?.clipPreview = start
        bar?.dictations = DictationHistory.of(this).all()
        lastKeyState = null
        // a copy while the keys are up shows at once; otherwise the field's own start brings the strip up to date
        if (copied && keysOpen && !typingEdit) updateKeys()
    }

    /** The dictation just finished, as heard (before cleanup). */
    private var heardAll: String? = null

    override fun onDictation(action: Bar.DictationAction, time: Long) {
        AppLog.log("menu", "dictation $action")
        val h = DictationHistory.of(this)
        val e = h.all().firstOrNull { it.time == time } ?: return
        when (action) {
            Bar.DictationAction.PASTE_TYPED, Bar.DictationAction.PASTE_HEARD -> {
                val t = if (action == Bar.DictationAction.PASTE_HEARD) e.heard else e.typed.ifBlank { e.heard }
                ownEdit()
                keyDuringDictation()
                typeDictation(t)
            }
            Bar.DictationAction.DELETE -> h.remove(time)
            Bar.DictationAction.RECLEAN -> reclean(e)
        }
        bar?.dictations = h.all()
    }

    override fun onRepeatDictation() {
        val last = DictationHistory.of(this).all().firstOrNull()
        AppLog.log("menu", "last dictation key: " + (last?.let { AppLog.excerpt(it.typed.ifBlank { it.heard }) } ?: "none yet"))
        last?.let { onDictation(Bar.DictationAction.PASTE_TYPED, it.time) }
    }

    /** The first few dozen characters on the clipboard, for the paste button while dictating. */
    private fun clipStart(): String? {
        val clip = getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(this)?.toString()?.replace(Regex("\\s+"), " ")?.trim()?.take(80)?.ifBlank { null }
    }

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { refreshCanPaste(copied = true) }

    /**
     * The app's own Send was pressed mid-dictation: the message went, with the words typed live in
     * it, and the box is empty. What's been said is dropped and listening stops; otherwise the
     * words would be typed straight back in (some apps never report our draft, so its ending isn't
     * noticed otherwise). Also for a box wiped by hand: the words are gone either way.
     */
    private fun sentByApp(): Boolean {
        if (!dictation.dictating || !liveTyping || liveTyper.typedWords() == 0) return false
        // unreadable isn't empty
        if ((readField() ?: return false).isNotBlank()) return false
        AppLog.log("dictation", "the box emptied mid-dictation (sent by the app): stopped, dropped " + AppLog.excerpt(lastLiveText))
        sendAfterTalk = false
        hideAfterTalk = false
        gboardAfterTalk = false
        dropPendingCommand()
        liveTyper.end()
        dictation.abort()
        lastLiveText = ""
        return true
    }

    /**
     * The same box restarted its connection to the keyboard mid-dictation. Apps do that when they set
     * the box's text themselves, most often when their own Send empties it: the cursor never reports
     * moving back to the start, so [onUpdateSelection] doesn't see it. Looked at once the new
     * connection is up: empty means the message went. Otherwise our draft is gone from the new
     * connection (typing it again would double it), so what's typed stays and later words follow.
     */
    private fun boxRestarted() {
        val key = fieldKey
        sendHandler.post {
            if (fieldKey != key || !dictation.dictating) return@post
            if (sentByApp()) return@post
            if (liveTyper.typedWords() == 0) return@post
            if (liveTyper.readopt()) { AppLog.log("dictation", "the box restarted mid-dictation and kept our words: carrying on as one piece"); return@post }
            AppLog.log("dictation", "the box restarted mid-dictation with text in it: what's typed stays, later words follow")
            // not keyDuringDictation: that counts as the user touching the bar (the auto-listen guard)
            liveTyper.interrupt(newSegment = dictation.markBoundary(liveTyper.typedWords()))
        }
    }

    private fun userTookOver() {
        if (sentByApp()) return
        if (dictation.state != DictationController.State.LISTENING) return
        AppLog.log("dictation", "stopped: the box changed under it (taken as you typing)")
        bar?.talkEnded()
        dictation.stop(cancel = false)
    }

    /** A key typed mid-dictation: what's spoken so far stays as typed, and later words follow the key. */
    private fun keyDuringDictation() {
        if (dictation.dictating) guard.touch()
        if (!liveTyping || !dictation.dictating) return
        liveTyper.interrupt(newSegment = dictation.markBoundary(liveTyper.typedWords()))
    }

    // ---------------------------------------------------------------- first-run tips

    /** What the tips bubble shows now, if anything. */
    private var tipShowing: Tips.Showing? = null
    /** The tour already came up since the keyboard opened. */
    private var tipShownThisOpen = false

    /** When the keyboard opens: the tour, from where it was left, if it isn't finished (and tips are on). */
    private fun maybeTip() {
        if (!inputShown || tipShowing != null || tipShownThisOpen || dictation.dictating) return
        val step = Tips.resume(this) ?: return
        tipShownThisOpen = true
        showTip(Tips.Showing.Step(step))
    }

    private fun showTip(s: Tips.Showing?) {
        tipShowing = s
        val dock = bar as? DockView ?: return
        val of = Tips.Id.entries.size
        dock.tip = when (s) {
            null -> null
            is Tips.Showing.Step -> DockView.Tip(s.id.anchor, getString(s.id.title), getString(s.id.body), s.index + 1, of)
            is Tips.Showing.Ask -> DockView.Tip(Tips.Id.entries[s.index].anchor, getString(R.string.tip_ask_title), getString(R.string.tip_ask), s.index + 1, of, ask = true)
        }
    }

    /** Puts the bubble away for now (the tour resumes there next time). */
    private fun hideTip() = showTip(null)

    /** The bar reports a feature used: starting to talk puts the tour away for now. */
    private fun tipUsed(key: String) {
        if (key == "voice" && tipShowing != null) hideTip()
    }

    private fun tipAnswered(a: Tips.Answer) {
        val now = tipShowing ?: return
        val (next, resume) = Tips.answer(now, a)
        Tips.save(this, resume)
        showTip(next)
    }

    override fun onCreateInputView(): View {
        val view = DockView(this, null).apply {
            listener = this@VoicebarService
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            onUsed = { key -> tipUsed(key) }
            onTipAnswer = { a -> tipAnswered(a) }
        }
        bar = view as KeyboardSurface
        // the password manager's chips are views of their own, laid over the bar's drawn strip (voicebar-c1w)
        val chips = InlineStrip(this)
        inlineStrip = chips
        view.inlineStrip = chips
        return FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            clipChildren = false
            addView(view)
            addView(chips)
        }
    }

    private var inlineStrip: InlineStrip? = null

    /** Whether to ask the autofill service for inline suggestions: the Password manager extension on, Android 11+. */
    private fun inlineAutofillOn() = android.os.Build.VERSION.SDK_INT >= 30 &&
        extensions.enabled(com.ryderdavid.voicebar.extensions.Manifest.INLINE_AUTOFILL)

    override fun onCreateInlineSuggestionsRequest(uiExtras: android.os.Bundle): android.view.inputmethod.InlineSuggestionsRequest? {
        if (!inlineAutofillOn() || android.os.Build.VERSION.SDK_INT < 30) return null
        val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        return runCatching { InlineAutofill.request(this, dark) }.onFailure { AppLog.log("autofill", "inline request failed: $it") }.getOrNull()
    }

    /** The autofill service's chips for this box: inflated (the service draws them) and laid over the strip; none clears it. */
    override fun onInlineSuggestionsResponse(response: android.view.inputmethod.InlineSuggestionsResponse): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 30) return false
        val strip = inlineStrip ?: return false
        val suggestions = response.inlineSuggestions
        val generation = ++inlineGeneration
        AppLog.log("autofill", "${suggestions.size} inline suggestion(s)")
        if (suggestions.isEmpty() || !inlineAutofillOn()) { strip.clear(); bar?.passwordsOpen = false; lastKeyState = null; updateKeys(); (bar as? View)?.invalidate(); return suggestions.isNotEmpty() }
        val views = arrayOfNulls<View>(suggestions.size)
        var left = suggestions.size
        val size = android.util.Size(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        for ((i, s) in suggestions.withIndex()) {
            val done = { v: View? ->
                views[i] = v
                if (--left == 0 && generation == inlineGeneration) {
                    // pinned ones (the service's own button, say) go last, as Gboard has them
                    val ordered = suggestions.indices.sortedBy { if (suggestions[it].info.isPinned) 1 else 0 }.mapNotNull { views[it] }
                    strip.show(listOf(backChip ?: makeBackChip().also { backChip = it }) + ordered)
                    lastKeyState = null; updateKeys()
                    (bar as? View)?.invalidate()
                }
            }
            runCatching { s.inflate(this, size, mainExecutor) { v -> done(v) } }.onFailure { AppLog.log("autofill", "inflate failed: $it"); done(null) }
        }
        return true
    }

    private var inlineGeneration = 0

    override fun setInputView(view: View) {
        super.setInputView(view)
        dockWindow(view)
    }

    /** Ends any dictation now, leaving whatever it typed (the field is going away or changing). */
    private fun stopDictationKeepingText() {
        if (liveTyping) liveTyper.end()
        dictation.abort()
    }

    private var fieldKey: String? = null
    /** The last real text box's app and hint, to focus it again when Voice is tapped without one. */
    private var lastField: Pair<String, String?>? = null
    /** Voice was tapped with no text box: the box was asked back, and this is the deadline to start anyway. */
    private var regainUntil = 0L

    /**
     * No text box to type into: ask the app (through the accessibility service) to focus its text box
     * again, the last one Voicebar was in if it's on screen. True when it was asked.
     */
    private fun askForField(): Boolean {
        val pkg = currentInputEditorInfo?.packageName ?: lastField?.first
        val hint = lastField?.takeIf { it.first == pkg }?.second
        val asked = GboardButtonService.running?.refocusField(pkg, hint) == true
        AppLog.log("field", "no text box to type into (in $pkg): " +
            if (asked) "asked the app to focus its text box again" else "nothing to focus (no text box on screen, or the accessibility service is off)")
        return asked
    }

    /** Waits (up to [ms]) for a text box to come back, then [then]; [otherwise] if none does. */
    private fun awaitField(ms: Long, then: () -> Unit, otherwise: () -> Unit) {
        val until = SystemClock.uptimeMillis() + ms
        sendHandler.post(object : Runnable {
            override fun run() = when {
                hasTextField() -> { AppLog.log("field", "back in the text box"); then() }
                SystemClock.uptimeMillis() >= until -> { AppLog.log("field", "no text box came back"); otherwise() }
                else -> { sendHandler.postDelayed(this, 80); Unit }
            }
        })
    }

    /**
     * Some apps (browsers especially) move between fields by restarting input on the same view,
     * without finishing the input view: a dictation still finishing must not land in the new field.
     */
    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        if (!restarting) { siteHosts.clear(); bar?.passwordsOpen = false }
        super.onStartInput(attribute, restarting)
        // a new box: the last box's chips aren't for it (its own come in their own response)
        if (!restarting) { inlineGeneration++; inlineStrip?.clear() }
        editorConnectedAt = if (restarting) null else SystemClock.uptimeMillis()
        editorTap = editorTap?.takeIf {
            it.awaitingFocus && !restarting && it.packageName == attribute?.packageName && it.isRecent()
        }?.copy(awaitingFocus = false)
        cancelSemanticCheck()
        semanticKeptChoices.clear()
        cleanedSegments.clear()
        sentenceFailures = 0
        editorSnapshot = null; lastKeyState = null; spaceDecision = null; lastBreak = null; editorRevision++
        selStart = attribute?.initialSelStart ?: -1; selEnd = attribute?.initialSelEnd ?: -1
        clearCorrectionPreview()
        tapTrail.clear()
        tapWindow.clear()
        pendingTapFrame = 0L
        predictedFor = null
        predicted = emptyList()
        typingSession++
        misspellMarks.clear()
        pendingWord = null
        pausedOn = null
        contextFix = null
        lastFix = null
        lastSwipe = null
        suggestionSpace = false
        pauseHandler.removeCallbacks(pauseCheck)
        clearOffer()
        val key = attribute?.let { "${it.packageName}/${it.fieldId}/${it.fieldName}" }
        if (key != fieldKey) {
            // left the field: one last look at what was typed there (as accessibility last saw it)
            if (CorrectionWatch.pending != null) CorrectionWatch.finish(null)
            stopDictationKeepingText()
            strippedTail = null
        } else if (key != null && dictation.dictating && liveTyping) boxRestarted()
        fieldKey = key
        // the last real text box: what to get back to when the keyboard finds itself without one
        if (attribute != null && attribute.inputType != InputType.TYPE_NULL && attribute.packageName != null)
            lastField = attribute.packageName to attribute.hintText?.toString()
        // switched here from Gboard's Voicebar button: make sure the bar actually shows. With a
        // physical keyboard attached, Android switches keyboards but doesn't re-show the new one,
        // which would leave the field with no keyboard at all
        if (SystemClock.uptimeMillis() < GboardReturn.voiceUntil && android.os.Build.VERSION.SDK_INT >= 28) {
            window?.window?.decorView?.post { if (!isInputViewShown) runCatching { requestShowSelf(0) } }
        }
    }

    /**
     * Show the bar even with a physical keyboard attached (Android hides on-screen keyboards then,
     * unless "Show on-screen keyboard" is on): it's one row, and voice is still a tap away.
     */
    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        cleanKeySince = SystemClock.uptimeMillis()
        refreshCanPaste()
        bar?.hasSelection = info != null && info.initialSelStart >= 0 && info.initialSelStart != info.initialSelEnd
        // the keyboard's ↵ shows what this field's Enter does (send, search, go…), unless Enter is a new line here
        bar?.enterAction = if (info == null || (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) EditorInfo.IME_ACTION_UNSPECIFIED
            else info.imeOptions and EditorInfo.IME_MASK_ACTION
        // a box for numbers: Voicebar's keyboard opens on its number pad (before reset, which picks the page)
        val pad = info?.let { PopKeys.padFor(it.inputType) }
        bar?.numberPad = pad
        lastFix = null
        suggestionSpace = false
        swipeAdded = null
        if (!restarting) {
            stopDictationKeepingText()
            bar?.reloadSettings()
            bar?.reset()
        }
        getSystemService(ClipboardManager::class.java)?.let { it.removePrimaryClipChangedListener(clipListener); it.addPrimaryClipChangedListener(clipListener) }
        matchAppColor()
        // Gboard's return button is an explicit Voice request.
        val fromGboard = SystemClock.uptimeMillis() < GboardReturn.voiceUntil
        // …but not with a physical keyboard attached: you're about to type, so the bar just opens
        val config = resources.configuration
        val keyboard = HardKeyboard.attached(config)
        // the mode last chosen opens again, whatever the app: the keyboard if you were typing (then no
        // listening by itself)
        val prefs = Prefs.get(this)
        val instantListen = Prefs.instantListen(prefs)
        val opening = FieldOpening.of(instantListen,
            prefs.getBoolean(Prefs.LAST_MODE_KEYS, false), restarting, fromGboard, keyboard, fieldTakesLiveText(info), numbers = pad != null)
        val keysFirst = opening.keys
        val skip = opening.skip
        val autoListen = skip == null
        // a box for numbers opening the pad isn't a choice of mode: the next box still opens in the last one chosen
        if (keysFirst) (bar as? android.view.View)?.post { if (inputShown && !dictation.dictating) bar?.openKeys(remember = pad == null) }
        inputShown = true
        AppLog.log("field", "opened ${info?.packageName} type=0x${Integer.toHexString(info?.inputType ?: 0)} restarting=$restarting keys=$keysFirst${pad?.let { " pad=" + it.name.lowercase() } ?: ""} auto=$autoListen fromGboard=$fromGboard" +
            (skip?.let { " (not listening by itself: $it" + (if (keyboard) ", keyboard=${config.keyboard} hidden=${config.hardKeyboardHidden}" else "") + ")" } ?: ""))
        if (!keyboard) keyboardNoted = false
        // Parakeet takes a moment to load: start now, so it's ready when you talk
        com.ryderdavid.voicebar.voice.Parakeet.Engine.warm(this)
        warmSpeechService()
        // back in the field (from Gboard, say): see whether what we typed was corrected
        if (CorrectionWatch.pending?.field == fieldKey) CorrectionWatch.check(readField())
        (bar as? android.view.View)?.post { showLearnedNote() }
        if (fromGboard) {
            GboardReturn.voiceUntil = 0L
            editorTap = null
            (bar as? View)?.post { bar?.startVoice() }
        } else if (instantListen == Prefs.InstantListen.TAP) {
            maybeStartInstantListenFromTap()
        } else {
            startAutomaticVoice(skip)
        }
        if (!restarting) {
            tipShownThisOpen = false
            hideTip()
            (bar as? android.view.View)?.postDelayed({ maybeTip() }, 450)
            (bar as? android.view.View)?.postDelayed({ if (inputShown && !dictation.dictating) warnIfWayBackSwitchedOff() }, 700)
        }
    }

    private data class EditorTap(val packageName: String, val time: Long, val awaitingFocus: Boolean) {
        fun isRecent() = SystemClock.uptimeMillis() - time <= 500L
    }

    private var editorTap: EditorTap? = null
    private var editorConnectedAt: Long? = null

    // This callback reports a click on the served editor. The tool type can also describe a
    // previous touch elsewhere in the app window, so it cannot confirm a tap for microphone use.
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onViewClicked(focusChanged: Boolean) {
        if (Prefs.instantListen(Prefs.get(this)) != Prefs.InstantListen.TAP) return
        val pkg = currentInputEditorInfo?.packageName ?: return
        val tap = EditorTap(pkg, SystemClock.uptimeMillis(), awaitingFocus = focusChanged)
        editorTap = tap
        if (!focusChanged) {
            maybeStartInstantListenFromTap()
            return
        }
        // The click and the new connection can arrive in either order. Give a pending
        // connection time to arrive before using an editor that was just connected.
        if (editorConnectedAt?.let { tap.time - it <= EDITOR_CLICK_SETTLE_MS } == true) {
            sendHandler.postDelayed({
                if (editorTap === tap) {
                    editorTap = tap.copy(awaitingFocus = false)
                    maybeStartInstantListenFromTap()
                }
            }, EDITOR_CLICK_SETTLE_MS)
        }
    }

    private fun maybeStartInstantListenFromTap() {
        if (!inputShown) return
        val tap = editorTap ?: return
        if (tap.awaitingFocus) return
        editorTap = null
        if (!tap.isRecent() || dictation.dictating) return
        val info = currentInputEditorInfo ?: return
        val prefs = Prefs.get(this)
        val opening = FieldOpening.of(Prefs.InstantListen.TAP, prefs.getBoolean(Prefs.LAST_MODE_KEYS, false),
            restarting = false, fromGboard = false, keyboard = HardKeyboard.attached(resources.configuration),
            takesText = fieldTakesLiveText(info), numbers = PopKeys.padFor(info.inputType) != null, editorTapped = true)
        AppLog.log("field", "editor tapped in ${info.packageName}; " + (opening.skip ?: "starting Instant Listen"))
        startAutomaticVoice(opening.skip)
    }

    private fun startAutomaticVoice(skip: String?) {
        val session = typingSession
        val viewSession = inputViewSession
        fun stillInField() = inputShown && typingSession == session && inputViewSession == viewSession &&
            !dictation.dictating && hasTextField()
        fun start() {
            if (!stillInField()) return
            autoStartPending = true
            try { bar?.startVoice() } finally { autoStartPending = false }
            if (!dictation.dictating) AppLog.log("field", "auto-listen didn't start (no mic permission, or the last dictation still finishing)")
        }
        when (skip) {
            null -> sendHandler.post { start() }
            // With a physical keyboard, permit automatic listening when the phone is being held.
            com.ryderdavid.voicebar.voice.AutoListenGuard.SKIP_KEYBOARD -> heldProbe.check { held, motion, sensor ->
                AppLog.log("field", "keyboard connected; phone ${when (held) { true -> "in hand"; false -> "still"; null -> "unknown" }} ($sensor motion ${"%.4f".format(motion)})")
                if (!stillInField()) return@check
                if (held == true) start()
                else if (!keyboardNoted) {
                    keyboardNoted = true
                    bar?.showNote(getString(R.string.auto_listen_keyboard_note))
                }
            }
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        cancelSemanticCheck()
        hideCleanKey()
        keysOpen = false; spaceDecision = null; editorSnapshot = null; lastKeyState = null
        wordModelIdleAfterClose(false)
        clearCorrectionPreview()
        inputShown = false
        inputViewSession++
        if (!finishingInput || editorTap?.awaitingFocus != true) editorTap = null
        (bar as? View)?.removeCallbacks(appColorRead)
        hideTip()
        getSystemService(ClipboardManager::class.java)?.removePrimaryClipChangedListener(clipListener)
        // keep what's been typed, before the view's reset would throw out a dictation in progress
        stopDictationKeepingText()
        bar?.reset()
        super.onFinishInputView(finishingInput)
    }

    override fun onUnbindInput() {
        editorTap = null
        super.onUnbindInput()
    }

    /** Report the visible controls in IME-window coordinates. Transparent space has its own hit region. */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val v = bar as? DockView ?: return
        if (!v.isShown || !v.isLaidOut) return
        val loc = IntArray(2).also { v.getLocationInWindow(it) }
        val floating = v.floatingInsets()
        val top = loc[1] + (floating?.first ?: v.dockedContentTop())
        outInsets.contentTopInsets = top
        outInsets.visibleTopInsets = top
        if (floating != null) {
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            outInsets.touchableRegion.setEmpty()
            for (r in floating.second) outInsets.touchableRegion.op(android.graphics.Rect(r.left.toInt() + loc[0], r.top.toInt() + loc[1], r.right.toInt() + loc[0], r.bottom.toInt() + loc[1]),
                android.graphics.Region.Op.UNION)
            return
        }
        val room = v.floatRoom()
        // Open menus take the tap from anywhere in the window.
        if (v.catchesEveryTouch()) { outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_FRAME; return }
        if (room <= 0) return
        val h = window.window?.decorView?.height ?: return
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(loc[0], loc[1] + room, loc[0] + v.width, h)
        // A tip's bubble takes taps; the rest of the room stays the app's.
        v.tipRect()?.let { r ->
            outInsets.touchableRegion.op(android.graphics.Rect(r.left.toInt() + loc[0], r.top.toInt() + loc[1], r.right.toInt() + loc[0], r.bottom.toInt() + loc[1]),
                android.graphics.Region.Op.UNION)
        }
    }

    /** Never an extract (fullscreen) editor: the bar sits under the app. */
    override fun onEvaluateFullscreenMode() = false

    // Android configures the window again when input reopens, even when it reuses the same DockView.
    override fun onConfigureWindow(win: android.view.Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        super.onConfigureWindow(win, isFullscreen, isCandidatesOnly)
        if (!isCandidatesOnly) win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    /**
     * The docked bar is an ordinary bottom keyboard in a screen-high, see-through window, and it draws its own
     * surface under the navigation area. On Android 15+ the system's ⌄/switcher band is hidden so
     * the bar sits right on the gesture area (back still closes the keyboard; switching lives in ⋮).
     */
    private fun dockWindow(view: View) {
        window.window?.let { w ->
            @Suppress("DEPRECATION")
            w.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (android.os.Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
            val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            androidx.core.view.WindowCompat.getInsetsController(w, view).isAppearanceLightNavigationBars = !night
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                runCatching { w.insetsController?.hide(android.view.WindowInsets.Type.captionBar()) }
            }
        }
        val inputArea = window.window?.findViewById<View>(android.R.id.inputArea)
        inputArea?.layoutParams?.let {
            it.height = ViewGroup.LayoutParams.WRAP_CONTENT
            inputArea.layoutParams = it
        }
        // the screen-high window stacks its contents from the top: the bar goes to the bottom
        (inputArea?.parent as? android.widget.LinearLayout)?.gravity = android.view.Gravity.BOTTOM
        view.requestApplyInsets()
    }

    private companion object {
        const val EDITOR_CLICK_SETTLE_MS = 120L
        /** How long recognition and cleanup wait for the screen's text before going without it. */
        const val SCREEN_WAIT_MS = 400L
        /** How long the word model stays loaded after the tap keyboard closes (voicebar-4vf). */
        const val WORD_MODEL_IDLE_MS = 60_000L
        /** Cursor moves this soon after our own typing are ours, not the user's. */
        /** How long the joystick waits for the app to report a line move before giving up on it. */
        const val LINE_MOVE_TIMEOUT_MS = 300L
    }

    // ---------------------------------------------------------------- Bar.Listener

    override fun onKey(key: Bar.Key, repeat: Boolean) {
        stopPasscode()
        if (keysOpen) cleanKeyTypedAt = SystemClock.uptimeMillis()
        val sessionAtPress = typingSession
        smartMark = null // ⌫, ↵ or the cursor moving: the period tapped next is a new one
        cancelSemanticCheck()
        clearCorrectionPreview()
        // ⌫ straight after the keyboard changed something by itself: put back what it was
        if (key == Bar.Key.DELETE && !repeat && keysOpen && undoContextFix()) return
        contextFix = null
        pendingWord = null
        clearOffer()
        if (key == Bar.Key.DELETE && !repeat && deleteSwipe()) return
        swipeAdded = null
        if (key == Bar.Key.DELETE && !repeat && keysOpen && undoFix()) return
        if (key != Bar.Key.LEFT && key != Bar.Key.RIGHT) { lastFix = null; suggestionSpace = false }
        ownEdit()
        // ↵ while dictating is a line break, never the field's Send/Search action
        val lineBreak = key == Bar.Key.ENTER && dictation.dictating
        keyDuringDictation()
        if (lineBreak) { currentInputConnection?.commitText("\n", 1); return }
        when (key) {
            Bar.Key.UP -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_UP)
            Bar.Key.DOWN -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_DOWN)
            // at either end of the text a d-pad arrow moves focus to another view, which closes the
            // keyboard mid-repeat; stop at the end instead
            Bar.Key.LEFT -> if (canMove(before = true)) sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT)
            Bar.Key.RIGHT -> if (canMove(before = false)) sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
            Bar.Key.DELETE -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            Bar.Key.SPACE -> currentInputConnection?.commitText(" ", 1)
            // Ctrl+Z: the undo every text field, web page and Compose field understands
            Bar.Key.UNDO -> currentInputConnection?.let { ic ->
                val t = SystemClock.uptimeMillis()
                ic.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_Z, 0, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
                ic.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_Z, 0, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
            }
            // runs the field's action (search, send, next...) when it has one, else a newline
            Bar.Key.ENTER -> sendKeyChar('\n')
        }
        if (keysOpen && key in setOf(Bar.Key.ENTER, Bar.Key.SPACE, Bar.Key.DELETE)) pauseHandler.post {
            if (typingSession == sessionAtPress &&
                (key != Bar.Key.ENTER || currentInputConnection?.getTextBeforeCursor(1, 0)?.toString() == "\n")) {
                editorSnapshot = null
                scheduleSemanticCheck()
            }
        }
    }

    /** Whether the cursor has room to move left ([before]) or right, or a selection to collapse. */
    private fun canMove(before: Boolean): Boolean {
        val ic = currentInputConnection ?: return false
        if (!ic.getSelectedText(0).isNullOrEmpty()) return true
        val next = if (before) ic.getTextBeforeCursor(1, 0) else ic.getTextAfterCursor(1, 0)
        return next == null || next.isNotEmpty() // null: the app won't say, so let the key through
    }

    /** Cut, copy and paste are done by the app itself, so the keyboard never reads the clipboard. */
    override fun onEdit(action: Bar.EditAction) {
        ownEdit()
        // an aimed-at marker is only a highlight: edits act on the real cursor or selection
        if (stick.active) stick.dropMark()

        keyDuringDictation()
        val ic = currentInputConnection ?: return
        when (action) {
            Bar.EditAction.CUT -> ic.performContextMenuAction(android.R.id.cut)
            Bar.EditAction.COPY -> ic.performContextMenuAction(android.R.id.copy)
            Bar.EditAction.PASTE -> ic.performContextMenuAction(android.R.id.paste)
            Bar.EditAction.SELECT_ALL -> ic.performContextMenuAction(android.R.id.selectAll)
            // a backspace with text selected deletes the selection, like any keyboard's
            Bar.EditAction.DELETE -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
    }

    override fun onOpenSettings() {
        startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onReport() = startActivity(com.ryderdavid.voicebar.report.ReportActivity.intent(this))

    override fun onOpenSettingsPage(page: String) {
        if (page == Bar.TUNE_PAGE) { startActivity(TuneActivity.intent(this)); return }
        startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_PAGE, page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** The shortcut row's voice filter key (voicebar-55y): VoxLock on for the day, off at night so a whisper comes through. */
    override fun onToggleFilter() {
        val prefs = Prefs.get(this)
        val on = !prefs.getBoolean(Prefs.VOXLOCK, false)
        prefs.edit().putBoolean(Prefs.VOXLOCK, on).apply()
        AppLog.log("keys", "voice filter ${if (on) "on" else "off"} from the shortcut row")
        val ready = com.ryderdavid.voicebar.voice.VoxLock.pack.ready(this)
        if (on && !ready) com.ryderdavid.voicebar.voice.VoxLock.pack.download(this)
        bar?.showNote(getString(when {
            !on -> R.string.quick_filter_off
            ready -> R.string.quick_filter_on
            else -> R.string.quick_filter_downloading
        }))
    }

    /** ABC: hands the field to Gboard; the way-back button over it (GboardButtonService) brings us back. */
    /** When the "way back is off" warning was shown: ABC again soon after switches anyway. */
    private var wayBackWarnedAt = 0L
    /** ABC was tapped mid-dictation: switch to Gboard once the dictation has been typed. */
    private var gboardAfterTalk = false

    /** "Voice bar, close" mid-dictation: put the keyboard away once the text is in. */
    private var hideAfterTalk = false

    /** A swipe on the voice pill (or "voice bar, send"): send once the dictation has been typed. Read by the cleanup's thread. */
    @Volatile private var sendAfterTalk = false

    override fun onSendAfterTalk() {
        AppLog.log("send", "asked for by the pill " + if (dictation.dictating) "(once it's typed)" else "(now)")
        dropPendingCommand()
        guard.touch()
        startSendFinder()
        if (dictation.dictating) sendAfterTalk = true else send(settleMs = SEND_DELAY_MS)
    }

    /**
     * Sends the message: the field's own Send (or Go/Search) action when it offers one to
     * keyboards; otherwise the app's Send button, pressed through the accessibility service.
     */
    private fun send(settleMs: Long = 0L) {
        // voicebar-495c.1: no last look before sending ("Check the message before sending" was removed)
        sendHandler.postDelayed({ sendNow() }, settleMs)
    }

    /** Fixes by voice ([runFix]) run here, one at a time. */
    private val fixWork = singleWorker("voicebar-fix")

    private fun sendNow() {
        // what's about to be sent, in case Send can't be found: it's kept and copied, never lost
        // (the last dictation only if it was just now: never an old message brought back)
        messageBeforeSend = readField()?.takeIf { it.isNotBlank() }
            ?: lastDelivered?.takeIf { SystemClock.uptimeMillis() - lastDeliveredAt < 15_000L }
        val info = currentInputEditorInfo
        val ic = currentInputConnection
        val opts = info?.imeOptions ?: 0
        val action = opts and EditorInfo.IME_MASK_ACTION
        val noEnterAction = (opts and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (ic != null && !noEnterAction && action in SEND_ACTIONS && ic.performEditorAction(action)) { AppLog.log("send", "editor action $action"); messageBeforeSend = null; dropSendFinder(); return }
        pressSend(SEND_TRIES)
    }

    /**
     * The app's own Send button. Many apps only show or enable it once they've caught up with the
     * new text (a mic button turning into Send), which can take longer than the moment we wait
     * after typing: so look again a few times before saying it isn't there.
     */
    private fun pressSend(triesLeft: Int) {
        if (GboardButtonService.running?.clickSend() == true) { AppLog.log("send", "pressed the app's Send"); messageBeforeSend = null; lastDelivered = null; dropSendFinder(); return }
        if (triesLeft > 1 && GboardButtonService.running != null) {
            (bar as? View)?.postDelayed({ pressSend(triesLeft - 1) }, SEND_RETRY_MS) ?: sendFailed()
            return
        }
        if (!guessSend()) sendFailed()
    }

    // ---------------------------------------------------------------- the send finder

    private val sendHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val sendWork = singleWorker("voicebar-send")
    private val finderHttp by lazy { http.newBuilder().callTimeout(SEND_FINDER_WAIT_MS, TimeUnit.MILLISECONDS).build() }
    /** The send finder's answer for the send under way, asked for when it was swiped (alongside the cleanup). */
    private var sendGuess: java.util.concurrent.Future<SendFinder.Pick?>? = null

    private fun sendSpot(app: String) = Prefs.get(this).getString(Prefs.SEND_SPOT_PREFIX + app, null)
    private fun rememberSpot(app: String, spot: String) { Prefs.get(this).edit().putString(Prefs.SEND_SPOT_PREFIX + app, spot).apply() }
    private fun forgetSpot(app: String) { Prefs.get(this).edit().remove(Prefs.SEND_SPOT_PREFIX + app).apply() }

    private fun dropSendFinder() { sendGuess?.cancel(true); sendGuess = null }

    /**
     * Swiped to send: with the setting on, the cleanup's model is asked now, while the cleanup runs,
     * which of the buttons beside the message box is Send, in case the usual search finds none.
     * Not asked when the field sends by itself, Send is labeled, or this app's Send is remembered.
     */
    private fun startSendFinder(late: Boolean = false) {
        dropSendFinder()
        if (!Prefs.get(this).getBoolean(Prefs.SEND_FINDER, Prefs.DEFAULT_SEND_FINDER)) return
        val svc = GboardButtonService.running ?: return
        val choice = CleanupModels.resolve(this) ?: return
        val info = currentInputEditorInfo ?: return
        val app = info.packageName ?: return
        if (sendSpot(app) != null) return
        // asked late, the usual search has already come up empty: whatever the field or a label says
        if (!late) {
            val opts = info.imeOptions
            if ((opts and EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0 && (opts and EditorInfo.IME_MASK_ACTION) in SEND_ACTIONS) return
        }
        AppLog.log("send", if (late) "finder asked now (not when sending began)" else "finder asked alongside the cleanup")
        sendGuess = sendWork.submit<SendFinder.Pick?> {
            if (!late && svc.hasLabeledSend()) return@submit null
            val row = svc.sendRow(shot = true) ?: return@submit null
            if (row.buttons.isEmpty()) { AppLog.log("send", "finder: no buttons beside the message box"); return@submit null }
            AppLog.log("send", "finder asking ${choice.model} about ${row.buttons.size} buttons" + if (row.jpegBase64 == null) " (no picture)" else "")
            SendFinder.ask(row, choice, finderHttp, usage::addClaude)?.let { SendFinder.Pick(it, row.buttons) }
        }
    }

    /**
     * The usual search found no Send: this app's remembered one, or the finder's pick (waited for a
     * moment if it isn't back yet). False when there's neither, for [sendFailed].
     */
    private fun guessSend(): Boolean {
        val svc = GboardButtonService.running ?: return false
        val app = currentInputEditorInfo?.packageName ?: return false
        sendSpot(app)?.let { spot ->
            val button = svc.sendRow(shot = false)?.let { SendFinder.at(spot, it.buttons) }
            if (button != null && svc.pressButton(button)) { AppLog.log("send", "pressed the remembered Send ($spot)"); confirmSent(app, null); return true }
            // not there any more (the app changed): forget it, and look afresh
            AppLog.log("send", "remembered Send ($spot) not found: forgotten")
            forgetSpot(app)
        }
        // not asked yet (a spoken "send", say), or it saw a labeled Send that wouldn't press: ask now
        if (sendGuess?.let { it.isDone && runCatching { it.get() }.getOrNull() == null } != false) startSendFinder(late = true)
        val f = sendGuess ?: return false
        awaitGuess(f, app, SystemClock.uptimeMillis() + SEND_FINDER_WAIT_MS)
        return true
    }

    private fun awaitGuess(f: java.util.concurrent.Future<SendFinder.Pick?>, app: String, deadline: Long) {
        if (sendGuess !== f) return
        if (!f.isDone) {
            if (SystemClock.uptimeMillis() < deadline) sendHandler.postDelayed({ awaitGuess(f, app, deadline) }, SEND_FINDER_POLL_MS)
            else { AppLog.log("send", "finder too slow"); dropSendFinder(); sendFailed() }
            return
        }
        sendGuess = null
        val pick = runCatching { f.get() }.getOrNull()
        val svc = GboardButtonService.running
        if (pick == null || svc == null || !svc.pressButton(pick.button)) { AppLog.log("send", "finder found no Send"); sendFailed(); return }
        val spot = SendFinder.spot(pick.button, pick.among)
        AppLog.log("send", "pressed the finder's pick ($spot)")
        confirmSent(app, spot)
    }

    /**
     * A guessed Send was pressed: it worked if the message has left the box. Then a new pick is
     * remembered for the app; if not, the app's memory is dropped (its layout may have changed)
     * and the message is kept, as for any Send not found.
     */
    private fun confirmSent(app: String, newSpot: String?) {
        val before = messageBeforeSend?.trim()?.takeIf { it.isNotEmpty() }
        sendHandler.postDelayed({
            val sent = before == null || !readField().orEmpty().contains(before)
            if (sent) {
                if (newSpot != null && before != null) { rememberSpot(app, newSpot); AppLog.log("send", "remembered Send for $app ($newSpot)") }
                messageBeforeSend = null
                lastDelivered = null
            } else {
                AppLog.log("send", "the pressed button didn't send: forgot $app's Send")
                forgetSpot(app)
                sendFailed()
            }
        }, SEND_CONFIRM_MS)
    }

    /** The message box's text when Send was asked for (or the last dictation's), for [sendFailed]. */
    private var messageBeforeSend: String? = null
    /** The last dictation typed into a field, and when. */
    private var lastDelivered: String? = null
    private var lastDeliveredAt = 0L

    /**
     * Send isn't there: whatever was in the message stays in the box (put back if it went
     * missing) and goes on the clipboard too, so it's never lost.
     */
    private fun sendFailed() {
        AppLog.log("send", "Send not found; service=${GboardButtonService.running != null} kept=" + AppLog.excerpt(messageBeforeSend))
        val text = messageBeforeSend?.takeIf { it.isNotBlank() }
        messageBeforeSend = null
        var copied = false
        if (text != null) {
            val now = readField().orEmpty()
            if (!now.contains(text.trim())) typeDictation(text)
            copied = copyDictation(text)
        }
        // the Gboard button's service is what presses an app's own Send: off, say so, with a tap to fix it
        if (GboardButtonService.running == null) { bar?.showMessage(getString(R.string.send_needs_service)) { openAccessibility() }; return }
        bar?.showMessage(getString(if (copied) R.string.send_not_found_kept else R.string.send_not_found))
    }

    private fun openAccessibility() {
        startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * Android sometimes switches the Gboard button's service off by itself (after the app's
     * process crashes or is killed a few times in a row, or a battery saver steps in). When it was
     * on before and isn't now, say so on the bar, at most once a day, with a tap to fix it.
     */
    private fun warnIfWayBackSwitchedOff() {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        val p = Prefs.get(this)
        if (!p.getBoolean(Prefs.WAY_BACK_WAS_ON, false) || GboardButtonService.running != null) return
        val now = System.currentTimeMillis()
        if (now - p.getLong(Prefs.WAY_BACK_WARNED_AT, 0) < 24 * 3600_000L) return
        p.edit().putLong(Prefs.WAY_BACK_WARNED_AT, now).apply()
        val msg = if (GboardButtonService.isEnabled(this)) R.string.way_back_stopped else R.string.way_back_switched_off
        bar?.showMessage(getString(msg)) { openAccessibility() }
    }

    override fun onTypeAfterTalk() {
        dropPendingCommand()
        guard.touch()
        if (dictation.dictating) gboardAfterTalk = true else onSwitchToGboard()
    }

    override fun onSwitchToGboard() {
        val imm = getSystemService(InputMethodManager::class.java) ?: return
        val id = Prefs.gboardImeId(this)
        if (id == null) { bar?.showMessage(getString(R.string.gboard_not_enabled)); return }
        // without the way-back service there'd be no button on Gboard to come back with: say so first
        val now = SystemClock.uptimeMillis()
        if (android.os.Build.VERSION.SDK_INT >= 30 && !GboardButtonService.isEnabled(this) && now - wayBackWarnedAt > WAY_BACK_WARNING_MS) {
            wayBackWarnedAt = now
            bar?.showMessage(getString(R.string.way_back_off)) {
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return
        }
        wayBackWarnedAt = 0L
        val ok = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 28) switchInputMethod(id)
            else @Suppress("DEPRECATION") window.window?.attributes?.token?.let { imm.setInputMethod(it, id) }
        }.isSuccess
        if (!ok) bar?.showMessage(getString(R.string.gboard_not_enabled))
    }

    override fun onSwitchKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java) ?: return
        imm.showInputMethodPicker()
    }

    override fun shouldCapitalize(): Boolean {
        val ic = currentInputConnection ?: return false
        val inputType = currentInputEditorInfo?.inputType ?: return false
        return ic.getCursorCapsMode(inputType) != 0
    }

    override fun onTalkStart(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            bar?.showMessage(getString(R.string.voice_need_mic))
            return false
        }
        if (dictation.dictating) return false // still finishing the last one
        // no text box (the app hasn't connected its box to the keyboard, or it went): get back to it
        // first, then start listening into it; if it doesn't come back, listen anyway (to the clipboard)
        val now = SystemClock.uptimeMillis()
        if (!hasTextField() && now >= regainUntil + 2_000L && askForField()) {
            regainUntil = now + REGAIN_MS
            awaitField(REGAIN_MS, then = { bar?.startVoice() }, otherwise = { bar?.startVoice() })
            return false
        }
        // a new dictation: the last one's corrections, if any, are in by now
        if (CorrectionWatch.pending?.field == fieldKey) CorrectionWatch.check(readField())
        bar?.showCommand(null)
        refreshCanPaste() // the paste button beside the voice pill shows what's on the clipboard
        forcePolish = false
        ownEdit()
        toClipboard = !hasTextField()
        lastLiveText = ""
        val info = currentInputEditorInfo
        val chatOrEmail = com.ryderdavid.voicebar.voice.ChatApps.isChat(info) ||
            info?.packageName in com.ryderdavid.voicebar.voice.AutoListenGuard.EMAIL_PACKAGES
        guard.start(autoStartPending, chatOrEmail, Prefs.get(this).getFloat(Prefs.NEAR_LEVEL, com.ryderdavid.voicebar.voice.AutoListenGuard.DEFAULT_TYPICAL))
        manualLevels.clear()
        liveTyping = !toClipboard && Prefs.get(this).getBoolean(Prefs.VOICE_LIVE, Prefs.DEFAULT_VOICE_LIVE) &&
            fieldTakesLiveText(currentInputEditorInfo)
        AppLog.log("dictation", "start auto=${guard.auto} chatOrEmail=$chatOrEmail live=$liveTyping toClipboard=$toClipboard in ${info?.packageName}")
        (bar as? View)?.let { v ->
            v.removeCallbacks(guardWindow)
            if (guard.auto) v.postDelayed(guardWindow, com.ryderdavid.voicebar.voice.AutoListenGuard.START_WINDOW_MS)
        }
        // nothing reaches the field until the guard engages, so until then the pill keeps the words
        bar?.voiceInField = guard.typesLive(liveTyping)
        aroundCursor = readAround()
        fieldCleaner = null
        return dictation.start()
    }

    /** This dictation began with no text field to type into: it goes on the clipboard instead. */
    private var toClipboard = false

    // ---------------------------------------------------------------- fixing what's in the box

    /** Everything in the box when "Fix last dictation" started listening: what it fixes, hand edits and all. */
    private var fixTarget: String? = null
    /** The fix request is out. */
    private var fixRunning = false
    private val fixHttp by lazy { http.newBuilder().callTimeout(15, TimeUnit.SECONDS).build() }

    /** Listens for what to fix: shown in the pill, never typed, never cleaned. */
    private val fixer: DictationController by lazy {
        DictationController(
            audio = LazyMic(this),
            transcriberFactory = { pickTranscriber()?.let { com.ryderdavid.voicebar.voice.VoiceFilterTranscriber.wrap(this, it) } },
            cleanerFactory = { null },
            keepsCapital = { w -> suggester.properCase(w.lowercase()) != null },
            ui = object : DictationController.Ui {
                override fun onListening() { bar?.showListening() }
                override fun onRecognizerReady() { bar?.heardSpeech(); bar?.showReady() }
                override fun onLevel(level: Float) { bar?.showLevel(level) }
                override fun onHeard() { bar?.heardSpeech() }
                override fun onLiveText(text: String) { bar?.showLiveText(text) }
                override fun onCleaning(raw: String) {}
                override fun onResult(text: String) { runFix(text) }
                override fun onIdle() {
                    bar?.talkEnded()
                    // nothing said: the cleanup just takes another, closer look
                    if (fixTarget != null && !fixRunning) runFix("")
                    if (!fixRunning) bar?.hideVoice()
                }
                override fun onError(message: String) {
                    AppLog.log("error", "fix: $message")
                    fixTarget = null
                    bar?.talkEnded()
                    bar?.showMessage(message)
                }
            },
        )
    }

    override fun onFixStart(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            bar?.showMessage(getString(R.string.voice_need_mic))
            return false
        }
        if (dictation.dictating || fixer.dictating || fixRunning) return false
        // the whole box as it is now, not the last dictation as it was typed: edits by hand are fine
        val ext = if (hasTextField() && fieldTakesLiveText(currentInputEditorInfo)) boxExtract() else null
        val box = ext?.text?.toString()
        when {
            ext == null || box == null -> { bar?.showNote(getString(R.string.fix_no_box)); return false }
            ext.startOffset != 0 || box.length > FIX_MAX -> { bar?.showNote(getString(R.string.fix_too_long)); return false }
            box.isBlank() -> { bar?.showNote(getString(R.string.fix_nothing_yet)); return false }
        }
        if (CleanupModels.resolve(this) == null) { bar?.showMessage(getString(R.string.dictation_reclean_no_key)); return false }
        bar?.showCommand(null)
        bar?.voiceInField = false
        fixTarget = box
        AppLog.log("fix", "listening for what to fix in: " + AppLog.excerpt(box))
        return fixer.start().also { if (!it) fixTarget = null }
    }

    /** The box's text, fixed with what the user said was wrong ([instructions]; blank for "look again"). */
    private fun runFix(instructions: String) {
        val inBox = fixTarget ?: return
        val choice = CleanupModels.resolve(this) ?: run { fixTarget = null; bar?.showMessage(getString(R.string.dictation_reclean_no_key)); return }
        fixRunning = true
        ProviderIcons.current = ProviderIcons.of(choice)
        bar?.showCleaning(inBox)
        AppLog.log("fix", "with ${choice.model}: " + if (instructions.isBlank()) "no instructions, look again" else "“" + AppLog.excerpt(instructions) + "”")
        val dictionary = Dictionary.of(this).promptSection()
        fixWork.execute {
            val t0 = SystemClock.uptimeMillis()
            // the box's own leading and trailing space (a trailing space before the next word, a final newline) is kept
            val fixed = runCatching { DictationFix.fix(inBox.trim(), instructions, choice, fixHttp, usage::addClaude, dictionary) }.getOrNull()
                ?.let { inBox.takeWhile(Char::isWhitespace) + it + inBox.takeLastWhile(Char::isWhitespace).takeIf { _ -> inBox.isNotBlank() }.orEmpty() }
            sendHandler.post {
                fixRunning = false
                fixTarget = null
                bar?.hideVoice()
                AppLog.log("fix", (fixed?.let { "→ " + AppLog.excerpt(it) } ?: "failed") + " in ${SystemClock.uptimeMillis() - t0} ms")
                when {
                    fixed == null -> bar?.showMessage(getString(R.string.fix_failed, choice.model))
                    fixed == inBox -> bar?.showMessage(getString(R.string.fix_unchanged))
                    replaceBox(inBox, fixed) -> Unit
                    // the box changed (or went) while the fix was out: it's on the clipboard instead
                    copyDictation(fixed) -> bar?.showMessage(getString(R.string.fix_not_in_box))
                }
            }
        }
    }

    /**
     * The box's text, asked for up to one character more than [FIX_MAX]: a longer box comes back
     * longer than that, or only around the cursor (not from its start). Null when it can't be read.
     */
    private fun boxExtract() = runCatching {
        currentInputConnection?.getExtractedText(android.view.inputmethod.ExtractedTextRequest().apply { hintMaxChars = FIX_MAX + 1 }, 0)
    }.getOrNull()

    /** The box's text, still [old], becomes [new]; false when the box has changed since (or is gone). */
    private fun replaceBox(old: String, new: String): Boolean {
        val ic = currentInputConnection ?: return false
        if (boxExtract()?.takeIf { it.startOffset == 0 }?.text?.toString() != old) return false
        ownEdit()
        ic.beginBatchEdit(); ic.setSelection(0, old.length); ic.commitText(new, 1); ic.endBatchEdit()
        return true
    }

    /** The next dictation is being started by a field opening (auto-listen), not a tap. */
    private var autoStartPending = false
    private val guard = com.ryderdavid.voicebar.voice.AutoListenGuard()
    /** Levels of a dictation started by hand, to learn how loud the user talks at the phone. */
    private val manualLevels = ArrayList<Float>()
    /** The guard is stopping this dictation itself (not the user's ✕). */
    private var guardStopping = false
    /** Nobody talked at the phone in the start window: stop, quietly, with nothing typed. */
    private val guardWindow = Runnable {
        if (!dictation.dictating || !guard.expired()) return@Runnable
        AppLog.log("guard", "start window passed with nobody talking at the phone: stopped" +
            " (loudest ${"%.2f".format(guard.peak)}, needs ${"%.2f".format(guard.nearLevel)})" +
            if (lastLiveText.isBlank()) "" else ", though it had heard " + AppLog.excerpt(lastLiveText))
        guardStopping = true
        bar?.reset()
        guardStopping = false
        bar?.hideVoice()
    }

    /** A text field is focused and connected (not a raw-key view or nothing at all). */
    private fun hasTextField(): Boolean {
        val info = currentInputEditorInfo ?: return false
        return currentInputConnection != null && info.inputType != InputType.TYPE_NULL
    }

    /** Puts dictated [text] on the clipboard; false if the system wouldn't take it. */
    private fun copyDictation(text: String): Boolean = runCatching {
        val cm = getSystemService(ClipboardManager::class.java) ?: return false
        cm.setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.dictation_clip_label), text))
        true
    }.getOrDefault(false)

    /** ✓ on the docked bar: always polish, whatever the cleanup setting says. */
    private var forcePolish = false

    /**
     * Claude Haiku, GPT-6 Luna, Gemini 3.5 Flash-Lite or an OpenRouter model (the one chosen, or whichever has a key), or Gemma on this phone when
     * there's no connection or key (or always, if chosen; see [OfflineCleanup]); with both, the online
     * model first and Gemma if it gives nothing back. Null when cleanup is off (unless [polish] forces
     * it) or there's nothing to clean with. [forField]: it's for the field being typed in, so it gets
     * the screen's text and the text around the cursor; a retry from the ⋮ menu gets neither.
     */
    private fun newCleaner(polish: Boolean, forField: Boolean): com.ryderdavid.voicebar.voice.Cleaner? {
        val prefs = Prefs.get(this)
        val choice = CleanupModels.resolve(this)
        val plan = com.ryderdavid.voicebar.voice.OfflineCleanup.plan(this)
        AppLog.log("cleanup", "model ${choice?.model ?: "none (no key)"} plan=$plan cleanupOn=${prefs.getBoolean(Prefs.CLEANUP, Prefs.DEFAULT_CLEANUP)} forced=$polish")
        if ((!polish && !prefs.getBoolean(Prefs.CLEANUP, Prefs.DEFAULT_CLEANUP)) || plan == com.ryderdavid.voicebar.voice.OfflineCleanup.Plan.NONE) return null
        // the polishing pill shows whose model is cleaning
        ProviderIcons.current = ProviderIcons.of(choice, local = plan == com.ryderdavid.voicebar.voice.OfflineCleanup.Plan.LOCAL)
        val screen = { if (!forField) "" else runCatching { screenNow?.get(SCREEN_WAIT_MS, TimeUnit.MILLISECONDS) }.getOrNull()?.prompt ?: "" }
        val around = { if (forField) aroundCursor else null }
        // the dictionary, and the latest dictations as the user fixed them by hand (voicebar-495c.10)
        val dictionary = { listOf(Dictionary.of(this).promptSection(), cleanupExamples.promptSection()).filter { it.isNotEmpty() }.joinToString("\n\n") }
        // the phone's own model gets the dictionary only: examples would make its prompt much longer, and it slower
        val dictionaryOnly = { Dictionary.of(this).promptSection() }
        // read when the last cleanup is asked for: by then a swipe to send has been seen
        val sending = { forField && sendAfterTalk }
        val online = choice?.let { c ->
            if (c.provider == CleanupModels.Provider.GOOGLE) com.ryderdavid.voicebar.voice.GeminiCleaner(
                // Luna's room
                c.key, c.model, http.newBuilder().callTimeout(12, TimeUnit.SECONDS).build(),
                dictionary = dictionary,
                screen = screen,
                around = around,
                sending = sending,
                onUsage = usage::addClaude,
            )
            else if (c.provider == CleanupModels.Provider.OPENROUTER) com.ryderdavid.voicebar.voice.OpenRouterCleaner(
                // some models answer slowly: Luna's room
                c.key, c.model, http.newBuilder().callTimeout(12, TimeUnit.SECONDS).build(),
                dictionary = dictionary,
                screen = screen,
                around = around,
                sending = sending,
                onUsage = usage::addClaude,
            )
            else if (c.provider == CleanupModels.Provider.OPENAI) com.ryderdavid.voicebar.voice.OpenAICleaner(
                // a little more room than Claude gets: a slow first reply shouldn't lose the cleanup
                c.key, c.model, http.newBuilder().callTimeout(12, TimeUnit.SECONDS).build(),
                dictionary = dictionary,
                screen = screen,
                around = around,
                sending = sending,
                onUsage = usage::addClaude,
            )
            else ClaudeCleaner(
                c.key, c.model, http,
                dictionary = dictionary,
                screen = screen,
                around = around,
                sending = sending,
                onUsage = usage::addClaude,
            )
        }
        val local = { com.ryderdavid.voicebar.voice.LocalCleaner(this, dictionaryOnly, screen, sending = sending) }
        // each online cleanup is timed, for the speed and error stats (Usage page)
        val timed = online?.let { com.ryderdavid.voicebar.voice.TimedCleaner(it, choice?.model ?: "", perf::record) }
        val cleaner = when (plan) {
            com.ryderdavid.voicebar.voice.OfflineCleanup.Plan.LOCAL -> local()
            com.ryderdavid.voicebar.voice.OfflineCleanup.Plan.ONLINE_THEN_LOCAL -> com.ryderdavid.voicebar.voice.FallbackCleaner(timed ?: return null, local()) { service, why ->
                // voicebar-h1rk: say so in the pill while the phone's model takes over, as a failure is said at the end
                android.os.Handler(mainLooper).post { bar?.showWarning(getString(R.string.cleanup_fell_back, service, why)) }
            }
            else -> timed ?: return null
        }
        if (forField) fieldCleaner = cleaner
        return cleaner
    }

    /** voicebar-332: the speaker check, when it's on and has what it needs. */
    private fun newSpeakerCheck(): com.ryderdavid.voicebar.voice.SpeakerCheck? {
        if (!Prefs.get(this).getBoolean(Prefs.SPEAKER_CHECK, false)) return null
        val key = Secrets.get(this, Secrets.ELEVENLABS)?.takeIf { it.isNotBlank() }
            ?: return null.also { AppLog.log("speaker", "not used: no ElevenLabs key") }
        val sample = com.ryderdavid.voicebar.voice.VoiceReference.pcm(this)
            ?: return null.also { AppLog.log("speaker", "not used: no voice sample (record the voiceprint again)") }
        if (!com.ryderdavid.voicebar.voice.OfflineCleanup.online(this)) return null.also { AppLog.log("speaker", "not used: no connection") }
        return com.ryderdavid.voicebar.voice.SpeakerCheck(key, sample, http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build())
    }

    /**
     * A dictation tapped in the ⋮ menu: what was said goes to the cleanup model again, and the new
     * cleanup goes on the clipboard (and becomes that dictation's typed text). For a bad cleanup.
     */
    private fun reclean(e: DictationHistory.Entry) {
        val b = bar ?: return
        if (b.recleaning != null) return
        val raw = e.heard.ifBlank { e.typed }
        val cleaner = newCleaner(polish = true, forField = false)
            ?: return b.showMessage(getString(R.string.dictation_reclean_no_key))
        b.recleaning = e.time
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread({
            val t0 = System.currentTimeMillis()
            AppLog.log("cleanup", "again from the menu, start with ${cleaner.service}: " + AppLog.excerpt(raw))
            // the spoken formatting ("title case … end title case") the same way as when it was said
            val marked = com.ryderdavid.voicebar.voice.SpokenFormat.mark(raw)
            val attempt = runCatching { cleaner.clean(marked) }
            val text = attempt.getOrNull()?.takeIf { it.isNotBlank() }
            // the same check as a dictation's: a cleanup that left words out isn't put anywhere (voicebar-16o)
            val rejected = text?.let { com.ryderdavid.voicebar.voice.ClaudeCleanupRequest.rejection(it, "", marked, cleaner.service) }
            val result = text?.takeIf { rejected == null }?.let { com.ryderdavid.voicebar.voice.SpokenFormat.render(it) }
            val why = if (result != null) null
                else rejected ?: attempt.exceptionOrNull()?.let { com.ryderdavid.voicebar.voice.cleanupFailure(it, cleaner.service) } ?: cleaner.problem ?: "no reply from ${cleaner.service}"
            AppLog.log("cleanup", "again from the menu, " + (if (why == null) "ok" else "failed ($why)") + " in ${System.currentTimeMillis() - t0} ms" +
                (result?.let { ": " + AppLog.excerpt(it) } ?: ""))
            main.post {
                val bar = bar
                bar?.recleaning = null
                if (result == null) { bar?.showMessage(getString(R.string.dictation_reclean_failed, why)); return@post }
                if (!copyDictation(result)) { bar?.showMessage(getString(R.string.dictation_reclean_failed, "the clipboard wouldn't take it")); return@post }
                DictationHistory.of(this).retype(e.time, result)
                bar?.dictations = DictationHistory.of(this).all()
                bar?.showRecleaned(e.time)
            }
        }, "voicebar-reclean").start()
    }
    /** This dictation ended by itself (silence or the cap), not by the user. */
    private var endedBySilence = false

    override fun onTalkFinish(polish: Boolean) {
        if (fixer.dictating) { fixer.stop(false); return }
        dropPendingCommand()
        // ✓ or the pill polishes: the user ended it, so it's theirs; the silence timeout and the cap don't
        if (polish) guard.touch()
        endedBySilence = !polish
        forcePolish = polish
        onTalkEnd(false)
    }

    override fun onDeleteAll() {
        val ic = currentInputConnection ?: return
        ownEdit()
        keyDuringDictation()
        ic.beginBatchEdit()
        val before = ic.getTextBeforeCursor(100_000, 0)?.length ?: 0
        val after = ic.getTextAfterCursor(100_000, 0)?.length ?: 0
        val sel = ic.getSelectedText(0)?.length ?: 0
        if (sel > 0) ic.commitText("", 1)
        if (before > 0 || after > 0) ic.deleteSurroundingText(before, after)
        ic.endBatchEdit()
    }

    /** A pause in hands-free dictation: polish what's been said so far, keep listening. */
    override fun onQuiet() { if (!fixer.dictating) dictation.pause() }
    override fun onTalkHold(held: Boolean) {
        AppLog.log("dictation", if (held) "paused by hand" else "going on after a pause")
        if (fixer.dictating) fixer.hold(held) else dictation.hold(held)
    }

    override fun onTalkEnd(cancel: Boolean) {
        if (fixer.dictating) {
            // what to fix, thrown away: nothing is fixed
            if (cancel) { AppLog.log("fix", "cancelled"); fixTarget = null }
            fixer.stop(cancel)
            return
        }
        if (cancel && !guardStopping) guard.touch()
        (bar as? View)?.let { it.removeCallbacks(guardWindow) }
        if (cancel && liveTyping) liveTyper.cancel()
        if (cancel) takeBackRestoredPeriod()
        dictation.stop(cancel)
    }

    /**
     * The field's text either side of the cursor as this dictation began (never a password), so the
     * cleanup fits the new words into that spot: capitals, punctuation, the right sound-alike.
     */
    @Volatile private var aroundCursor: com.ryderdavid.voicebar.voice.Around? = null

    private fun readAround(): com.ryderdavid.voicebar.voice.Around? {
        if (!fieldTakesLiveText(currentInputEditorInfo)) return null
        val ic = currentInputConnection ?: return null
        return runCatching {
            com.ryderdavid.voicebar.voice.Around.of(
                ic.getTextBeforeCursor(com.ryderdavid.voicebar.voice.Around.BEFORE_CHARS, 0),
                ic.getTextAfterCursor(com.ryderdavid.voicebar.voice.Around.AFTER_CHARS, 0),
                ic.getSelectedText(0))
        }.getOrNull()
    }

    /**
     * The cleaner this dictation's text came from (the last one made for the field), to read the
     * leftover words its reply named; null without cleanup.
     */
    @Volatile private var fieldCleaner: com.ryderdavid.voicebar.voice.Cleaner? = null

    /** Takes out the leftover words [fit] found at either side of [typed], now right before the cursor. */
    private fun removeLeftovers(typed: String, fit: Infill.Fit) {
        if (fit.removeBefore.isEmpty() && fit.removeAfter.isEmpty()) return
        ownEdit()
        val done = Infill.removeLeftovers(liveField, typed, fit)
        AppLog.log("infill", if (done) "took leftovers out of the field" else "leftovers weren't where expected: left alone")
    }

    /** Dictated into the middle of text: a space between the new words and a word right after them. */
    private fun spaceAfterInsert(text: String) {
        val ic = currentInputConnection ?: return
        if (text.isEmpty() || text.last().isWhitespace()) return
        val next = ic.getTextAfterCursor(1, 0)?.firstOrNull() ?: return
        if (next.isLetterOrDigit()) { ownEdit(); ic.commitText(" ", 0) } // the cursor stays before the space
    }

    /** Types the dictated text, with a space before it when it would otherwise run into a word. */
    private fun typeDictation(text: String) {
        ownEdit()
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)
        val sep = if (before.isNullOrEmpty() || before.last().isWhitespace()) "" else " "
        ic.commitText(sep + text, 1)
    }
}

/** The end of a normalized selection report [start]..[end] that isn't [anchor] (see Stick.movingEnd). */
internal fun stickMovingEnd(anchor: Int, target: Int, start: Int, end: Int): Int = when (anchor) {
    start -> end
    end -> start
    else -> if (kotlin.math.abs(start - target) < kotlin.math.abs(end - target)) start else end
}

/** Your personal dictionary's words, in the swipe dictionary: as common as a fairly common word (of 255). */
private val PERSONAL_WORD_FREQ get() = T.swipePersonalWordFreq.v
/** How much text before the word the word model gets (it reads a few sentences at most). */
private const val LM_CONTEXT_CHARS = 400
/** How long typing rests before the cleanup key takes the space bar's right end (voicebar-bw3). */
/** The wider (two-slip) search's shortest word: [com.ryderdavid.voicebar.voice.PrefixIndex.near]'s for two edits. */
private val WIDER_MIN_LENGTH get() = T.autocorrectWiderMinLength.v
private val CLEAN_KEY_PAUSE_MS get() = T.typingAiCleanKeyPauseMs.v.toLong()
/** How long typing rests before words not in the dictionary are underlined (voicebar-bw3). */
private val MARK_PAUSE_MS get() = T.typingAiMarkPauseMs.v.toLong()
/** What a repeat tap on the period and the comma goes round (voicebar-67q). */
private val MARK_CYCLES = mapOf('.' to ".!?", ',' to ",;:")
/** A swipe's words kept: the one typed and the others it might have been (the strip shows three). */
private const val SWIPE_WORDS = 6
/** Typing paused this long with a whole word at the cursor: the word before is weighed with it. */
private val PAUSE_CHECK_MS get() = T.contextPauseCheckMs.v.toLong()
/** A number tapped inside a word at a smoothed gap under this many ms is read as a slip (about 3 keys a second). */
private val DIGIT_SLIP_GAP_MS get() = T.spaceDigitSlipGapMs.v.toLong()
/** Next words asked of the model, before the ones that aren't words are left out. */
private const val PREDICT_ASK = 12

/** Two taps on space this close together type a period. */
private val DOUBLE_SPACE_MS get() = T.spaceDoubleSpaceMs.v.toLong()
/** An empty field offers what was copied this recently, and the last dictation this recently. */

/** How much of the text before a tapped space a join compares (enough to be sure it's the same spot). */
private const val BREAK_TAIL = 48

/** How long after the way-back warning a second ABC tap switches anyway. */
private const val WAY_BACK_WARNING_MS = 6_000L

/** How long a spoken command must stay the last thing said before it runs. */
private const val COMMAND_HOLD_MS = 700L

/** Looking for the app's Send button: this many times, this far apart (about 1.5 s in all). */
private const val SEND_TRIES = 8
private const val SEND_RETRY_MS = 200L

/** After the dictation lands, a moment for the app to see the text before Send is pressed. */
private const val SEND_DELAY_MS = 200L
/** The app's color is read this long after a field opens or the keyboard moves (the app has made room by then)… */
private const val APP_COLOR_FIRST_MS = 450L
/** …and once more this much later, for apps that settle late. */
private const val APP_COLOR_AGAIN_MS = 1200L
/** Reaching ElevenLabs ahead of a dictation: at most this often, and logged when slower than this. */
private const val SPEECH_WARM_EVERY_MS = 60_000L
private const val MIC_CHECK_CHUNKS = 20
private const val SPEECH_WARM_SLOW_MS = 1_500L
/** How long the send finder may still take once the usual search has given up, checked this often. */
private const val SEND_FINDER_WAIT_MS = 4_000L
/** Voice tapped with no text box: how long to wait for the box to come back before listening anyway. */
private const val REGAIN_MS = 1_000L
/** Between a passcode's characters: time for a form with a box per digit to move the cursor on. */
private const val PASSCODE_KEY_MS = 60L

/** A dictation finished with no text box: how long to wait for it before the clipboard. */
private const val REGAIN_FINISH_MS = 1_500L
/** The most text a fix by voice sends: a long email, not a document. */
private const val FIX_MAX = 8_000
private const val SEND_FINDER_POLL_MS = 120L
/** After pressing a guessed Send, how long the app gets to empty the message box. */
private const val SEND_CONFIRM_MS = 900L
/** Field actions that mean "send this": the field's own Send, Go or Search. */
private val SEND_ACTIONS = setOf(EditorInfo.IME_ACTION_SEND, EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_SEARCH)

package com.ryderdavid.voicebar.voice

import android.os.Handler
import android.os.Looper

/**
 * Hold-to-talk dictation: microphone -> streaming transcriber (live text) -> optional cleanup
 * model on the whole utterance -> one block of text to type.
 *
 * Cleanup runs in two stages. At a pause ([pause], from the silence countdown) what's been said so
 * far is committed and cleaned while listening goes on; the cleaned text replaces the raw words.
 * Later cleanups send the cleaned text and the raw words since, marked apart, so the model has the
 * whole context and spoken corrections that span the pause ("...on Tuesday. No, make that
 * Wednesday") still resolve. If nothing new was said after the last cleanup, finishing types the
 * cleaned text without another request.
 *
 * All [Ui] calls happen on the main thread.
 */
class DictationController(
    private val audio: AudioSource,
    /** A fresh transcriber per utterance, or null when no API key is set. */
    private val transcriberFactory: () -> Transcriber?,
    /** The cleanup model, or null to type the raw transcript. */
    private val cleanerFactory: () -> Cleaner?,
    private val ui: Ui,
    private val main: (Runnable) -> Unit = { Handler(Looper.getMainLooper()).post(it) },
    private val background: (Runnable) -> Unit = { Thread(it, "bubble-cleanup").start() },
    /**
     * Opt-in: finishes a dictation from its recording ([AudioFinalizer]), asked once as listening
     * starts; null (the default) keeps no audio and changes nothing. Its text is used only when it
     * passes the checks against what was heard live; otherwise Finish goes the usual way.
     */
    private val finalizerFactory: () -> AudioFinalizer? = { null },
    /**
     * voicebar-332, opt-in: at the end, keeps only the user's words ([SpeakerCheck]) before the
     * cleanup. Asked once as listening starts; while it's on, nothing is cleaned at a pause, so
     * the whole dictation is checked together.
     */
    private val speakerCheckFactory: () -> SpeakerCheck? = { null },
) {
    interface Ui {
        fun onListening()
        fun onLevel(level: Float)
        fun onLiveText(text: String)
        fun onCleaning(raw: String)
        fun onResult(text: String)
        fun onIdle()
        fun onError(message: String)
        /** New words were recognized (speech, not noise): the silence countdown starts over. */
        fun onHeard() {}
        /** Just before [onResult]: the whole dictation as it was heard, before any cleanup. */
        fun onHeardAll(raw: String) {}
        /** The cleanup failed, so the words went in as spoken: [why] in a few words. */
        fun onNotCleaned(why: String) {}
        /** Spoken formatting still open as the words come in ("title case" said, not yet ended). */
        fun onFormatting(open: Set<SpokenFormat.Kind>) {}
        /** The recognizer is connected (or loaded) and hearing: the silence countdown starts from here. */
        fun onRecognizerReady() {}
        /** Just before [onResult]: [service] finished it from the recording, not the cleanup model (no seam from it). */
        fun onFinishedBy(service: String) {}
    }

    enum class State { IDLE, LISTENING, FINISHING, CLEANING }

    var state = State.IDLE
        private set

    private var session = 0
    /** Paused ([hold]): the microphone's audio goes on to the recognizer as silence, so nothing more is heard. */
    @Volatile private var held = false
    private var transcriber: Transcriber? = null
    /** This dictation's opt-in finalizer and its recording (memory only), or null. */
    private var finalizer: AudioFinalizer? = null
    private var recording: RecordingBuffer? = null
    private var speakerCheck: SpeakerCheck? = null
    private val committed = ArrayList<String>()
    private var partial = ""

    private fun fullText() = (committed + partial).filter { it.isNotBlank() }.joinToString(" ") { it.trim() }.trim()

    /** Words already typed for good (before a key press mid-dictation); what follows starts fresh. */
    private var skipWords = 0
    private fun words(s: String) = s.split(WHITESPACE).filter { it.isNotEmpty() }

    /** Text cleaned at a pause, and how many heard words (after [skipWords]) it stands for. */
    private var cleaned = ""
    private var cleanedWords = 0
    /** A pause asked for a commit; the cleanup runs when the committed text arrives. */
    private var pauseWaiting = false
    private var pauseCleaning = false
    private var pauseCleaner: Cleaner? = null
    /** Bumped when a boundary or a new dictation makes an in-flight pause cleanup stale. */
    private var generation = 0
    private var heardCount = 0

    /** Heard words (by position) taken out of the text: spoken commands. */
    private val cut = HashSet<Int>()

    private fun heard() = words(fullText()).withIndex().filter { it.index >= skipWords && it.index !in cut }.map { it.value }

    /**
     * Takes the last [n] heard words out of the text (a spoken command), and shows what's left.
     * False when not listening.
     */
    fun cutLast(n: Int): Boolean {
        if (state != State.LISTENING) return false
        val all = words(fullText()).indices.filter { it >= skipWords && it !in cut }
        all.takeLast(n).forEach { cut.add(it) }
        ui.onLiveText(liveText())
        return true
    }
    private fun rawTail() = heard().drop(cleanedWords).joinToString(" ")
    /** What's been said, with spoken formatting as tags ([SpokenFormat]): cleaned text keeps its tags until the end. */
    private fun taggedText(): String = listOf(cleaned, SpokenFormat.mark(rawTail())).filter { it.isNotBlank() }.joinToString(" ")
    /** What the field shows as you talk: the formatting as said so far. */
    private fun liveText(): String {
        val tagged = taggedText()
        ui.onFormatting(SpokenFormat.open(tagged))
        return SpokenFormat.render(tagged, final = false)
    }

    private fun noteHeard() {
        val n = words(fullText()).size
        if (n > heardCount) ui.onHeard()
        heardCount = n
    }

    /**
     * [typedWords] more words are typed for good (the user pressed a key, or the draft ended):
     * from here, live text and the cleanup cover only what follows them. False once finishing.
     */
    @Suppress("UNUSED_PARAMETER")
    fun markBoundary(typedWords: Int): Boolean {
        if (state != State.LISTENING) return false
        // everything heard so far is in the field now, cleaned or not
        skipWords = words(fullText()).size
        cleaned = ""
        cleanedWords = 0
        pauseWaiting = false
        generation++
        return true
    }

    /**
     * Paused by hand ([on]) or going on again: while paused, nothing more is heard (the recognizer
     * gets silence), and what's been said is committed and cleaned as at any pause. The dictation
     * stays the same one, so finishing cleans it all together.
     */
    fun hold(on: Boolean) {
        if (state != State.LISTENING || held == on) return
        held = on
        if (on) pause()
    }

    val isHeld get() = held

    /**
     * A pause while listening: commit what's been said and clean it now, keeping the microphone
     * open. Does nothing without cleanup, or when there's nothing new since the last cleanup.
     */
    fun pause() {
        if (state != State.LISTENING || pauseWaiting || pauseCleaning) return
        // the speaker check looks at the whole dictation at the end: nothing is cleaned before then
        if (speakerCheck != null) return
        if (heard().size <= cleanedWords && partial.isBlank()) return
        // no cleanup (off, or no key): leave the transcript alone, and don't commit for nothing
        pauseCleaner = cleanerFactory() ?: return
        if (partial.isNotBlank()) {
            pauseWaiting = true
            transcriber?.commit()
            // the commit's text arrives through onCommitted, which runs the cleanup
        } else cleanAtPause()
    }

    private fun cleanAtPause() {
        pauseWaiting = false
        if (state != State.LISTENING) return
        val all = heard()
        val upTo = all.size
        val raw = SpokenFormat.mark(joined(cleaned, all.drop(cleanedWords).joinToString(" ")))
        if (raw.isBlank()) return
        val cleaner = pauseCleaner ?: return
        val id = session
        val gen = generation
        val before = cleaned
        pauseCleaning = true
        background(Runnable {
            val t0 = System.currentTimeMillis()
            com.ryderdavid.voicebar.AppLog.log("cleanup", "at a pause, start with ${cleaner.service}: " + com.ryderdavid.voicebar.AppLog.excerpt(raw))
            val attempt = runCatching { cleaner.cleanAtPause(before, raw) }
            val (result, why) = checked(attempt, cleaner, before, raw)
            com.ryderdavid.voicebar.AppLog.log("cleanup", "at a pause, " + (if (why == null) "ok" else "failed ($why)") + " in ${System.currentTimeMillis() - t0} ms" +
                (result?.let { ": " + com.ryderdavid.voicebar.AppLog.excerpt(it) } ?: ""))
            main(Runnable {
                if (id != session) return@Runnable
                pauseCleaning = false
                if (result != null && (gen != generation || state != State.LISTENING))
                    com.ryderdavid.voicebar.AppLog.log("cleanup", "at a pause, not used: the dictation had moved on")
                if (gen != generation || result == null || state != State.LISTENING) return@Runnable
                cleaned = result
                cleanedWords = upTo
                ui.onLiveText(liveText())
            })
        })
    }

    /** Starts listening; false when it couldn't (busy finishing the last one, no key, no mic). */
    fun start(): Boolean {
        if (state != State.IDLE) return false
        val t = transcriberFactory() ?: return false.also { ui.onError("Set up speech recognition in Voicebar settings: an ElevenLabs key, or Parakeet on the phone") }
        val id = ++session
        com.ryderdavid.voicebar.NativeHeapLog.event("dictation.start")
        RecordLoad.watch(t.javaClass.simpleName) { state != State.IDLE }
        committed.clear()
        partial = ""
        cut.clear()
        skipWords = 0
        cleaned = ""
        cleanedWords = 0
        pauseWaiting = false
        pauseCleaning = false
        heardCount = 0
        held = false
        generation++
        transcriber = t
        recording?.drop()
        finalizer = runCatching { finalizerFactory() }.getOrNull()
        speakerCheck = runCatching { speakerCheckFactory() }.getOrNull()
        val rec = if (finalizer != null || speakerCheck != null) RecordingBuffer() else null
        recording = rec
        t.start(object : Transcriber.Listener {
            override fun onPartial(text: String) = main(Runnable {
                if (id != session || (state != State.LISTENING && state != State.FINISHING)) return@Runnable
                partial = text
                noteHeard()
                ui.onLiveText(liveText())
            })

            override fun onCommitted(text: String) = main(Runnable {
                if (id != session || (state != State.LISTENING && state != State.FINISHING)) return@Runnable
                committed.add(text)
                partial = ""
                noteHeard()
                ui.onLiveText(liveText())
                if (pauseWaiting && state == State.LISTENING) cleanAtPause()
            })

            override fun onReady() = main(Runnable { if (id == session && state == State.LISTENING) ui.onRecognizerReady() })

            override fun onError(message: String) = main(Runnable {
                if (id != session || state == State.IDLE) return@Runnable
                audio.stop()
                transcriber?.cancel()
                dropRecording()
                state = State.IDLE
                ui.onError(message)
            })
        })
        val ok = audio.start(
            // paused: silence in the microphone's place, so the recognizer's connection stays open
            onChunk = { pcm -> if (id == session) { val out = if (held) ByteArray(pcm.size) else pcm; rec?.add(out); t.send(out) } },
            onLevel = { level -> main(Runnable { if (id == session && state == State.LISTENING) ui.onLevel(if (held) 0f else level) }) },
        )
        if (!ok) {
            t.cancel()
            dropRecording()
            ui.onError("Couldn't open the microphone")
            return false
        }
        state = State.LISTENING
        ui.onListening()
        return true
    }

    /** The finger lifted: finish and type the text, or throw it away when [cancel]. */
    fun stop(cancel: Boolean) {
        if (state != State.LISTENING) return
        com.ryderdavid.voicebar.NativeHeapLog.event(if (cancel) "dictation.cancel" else "dictation.finish")
        audio.stop()
        val t = transcriber ?: return
        if (cancel) {
            session++
            t.cancel()
            dropRecording()
            state = State.IDLE
            ui.onIdle()
            return
        }
        val id = session
        state = State.FINISHING
        t.finish {
            main(Runnable {
                if (id != session || state != State.FINISHING) return@Runnable
                val before = cleaned
                // a spoken command cut from the end can leave the comma that led into it
                val raw = SpokenFormat.mark(joined(before, rawTail().trimEnd { it.isWhitespace() || it in LEAD_IN }))
                val all = listOf(before, raw).filter { it.isNotBlank() }.joinToString(" ")
                // the recording, taken now (the microphone has stopped) and let go of whatever happens next
                val pcm = recording?.take()
                val fin = finalizer
                val check = speakerCheck
                recording = null
                finalizer = null
                speakerCheck = null
                if (all.isBlank()) {
                    state = State.IDLE
                    ui.onIdle()
                    return@Runnable
                }
                // cleaned at the last pause and nothing said since: that's the result already
                if (raw.isBlank()) {
                    deliver(before)
                    return@Runnable
                }
                val heardAll = heard().joinToString(" ")
                val why = when {
                    fin == null -> null
                    pcm == null -> "the recording was too long to send"
                    // words already typed, commands cut out or spoken formatting: the recording says more than this
                    // dictation's text, or the provider can't apply it, so it goes the usual way
                    skipWords > 0 || cut.isNotEmpty() || SpokenFormat.hasFormatting(heardAll) -> "not this dictation (part typed, a command or formatting)"
                    else -> null
                }
                if (fin != null) com.ryderdavid.voicebar.AppLog.log("cleanup", "${fin.service}: " + (why?.let { "not asked ($it)" } ?: "asked with ${(pcm?.size ?: 0) / (MicRecorder.SAMPLE_RATE * 2)} s of audio"))
                if (fin == null && check != null) {
                    val skip = when {
                        pcm == null -> "the recording was too long"
                        skipWords > 0 || cut.isNotEmpty() || SpokenFormat.hasFormatting(heardAll) -> "not this dictation (part typed, a command or formatting)"
                        else -> null
                    }
                    if (skip != null || pcm == null) {
                        com.ryderdavid.voicebar.AppLog.log("speaker", "not checked: $skip")
                        finishWithCleaner(id, before, raw, all, null)
                    } else checkSpeaker(id, check, pcm, before, raw, all)
                    return@Runnable
                }
                if (fin == null || pcm == null || why != null) { finishWithCleaner(id, before, raw, all, null); return@Runnable }
                state = State.CLEANING
                ui.onCleaning(SpokenFormat.render(all, final = false))
                background(Runnable {
                    val t0 = System.currentTimeMillis()
                    val attempt = runCatching { fin.finish(pcm, heardAll) }
                    val text = attempt.getOrNull()?.takeIf { it.isNotBlank() }
                    val failed = if (text != null) null else attempt.exceptionOrNull()?.let { cleanupFailure(it, fin.service) } ?: fin.problem ?: "no reply from ${fin.service}"
                    com.ryderdavid.voicebar.AppLog.log("cleanup", "${fin.service} " + (if (failed == null) "ok" else "not used ($failed)") + " in ${System.currentTimeMillis() - t0} ms" +
                        (text?.let { ": " + com.ryderdavid.voicebar.AppLog.excerpt(it) } ?: ""))
                    main(Runnable {
                        if (id != session || state != State.CLEANING) return@Runnable
                        if (text != null) {
                            ui.onFinishedBy(fin.service)
                            deliver(text)
                        } else finishWithCleaner(id, before, raw, all, failed)
                    })
                })
            })
        }
    }

    /**
     * Finish the usual way: the cleanup model on [before] + [raw], or [all] as heard without one.
     * [earlier]: why the opt-in finalizer's text wasn't used, if it was asked; with no cleanup model
     * to fall back on, the words go in as heard and that counts as not cleaned (a send waits).
     */
    private fun finishWithCleaner(id: Int, before: String, raw: String, all: String, earlier: String?) {
        val cleaner = cleanerFactory()
        if (cleaner == null) {
            com.ryderdavid.voicebar.AppLog.log("dictation", "no cleanup (off or no key): " + com.ryderdavid.voicebar.AppLog.excerpt(all))
            earlier?.let(ui::onNotCleaned)
            deliver(all)
            return
        }
        state = State.CLEANING
        ui.onCleaning(SpokenFormat.render(all, final = false))
        background(Runnable {
            // any failure or timeout falls back to what we have (cleaned part + raw words); nothing is lost
            val t0 = System.currentTimeMillis()
            com.ryderdavid.voicebar.AppLog.log("cleanup", "start with ${cleaner.service}: " + com.ryderdavid.voicebar.AppLog.excerpt(all))
            val attempt = runCatching { cleaner.clean(before, raw) }
            val (cleanedText, why) = checked(attempt, cleaner, before, raw)
            com.ryderdavid.voicebar.AppLog.log("cleanup", (if (why == null) "ok" else "failed ($why)") + " in ${System.currentTimeMillis() - t0} ms" +
                (cleanedText?.let { ": " + com.ryderdavid.voicebar.AppLog.excerpt(it) } ?: ""))
            main(Runnable {
                if (id == session && state == State.CLEANING) {
                    // first, so a send waiting on this dictation knows not to go
                    why?.let(ui::onNotCleaned)
                    deliver(cleanedText ?: all)
                }
            })
        })
    }

    private fun dropRecording() {
        recording?.drop()
        recording = null
        finalizer = null
        speakerCheck = null
    }

    /** The speaker check, then the cleanup on the user's words (or on everything heard, if the check gave nothing). */
    private fun checkSpeaker(id: Int, check: SpeakerCheck, pcm: ByteArray, before: String, raw: String, all: String) {
        state = State.CLEANING
        ui.onCleaning(SpokenFormat.render(all, final = false))
        background(Runnable {
            val t0 = System.currentTimeMillis()
            val mine = runCatching { check.filter(pcm) }.getOrNull()?.takeIf { it.isNotBlank() }
            com.ryderdavid.voicebar.AppLog.log("speaker", (if (mine == null) "not used (${check.problem ?: "no answer"})" else "kept: " + com.ryderdavid.voicebar.AppLog.excerpt(mine)) +
                (if (check.dropped.isNotBlank()) "; dropped as another voice: " + com.ryderdavid.voicebar.AppLog.excerpt(check.dropped) else "") +
                " in ${System.currentTimeMillis() - t0} ms")
            main(Runnable {
                if (id != session || state != State.CLEANING) return@Runnable
                if (mine == null) finishWithCleaner(id, before, raw, all, null)
                else {
                    val tagged = SpokenFormat.mark(mine)
                    finishWithCleaner(id, "", tagged, tagged, null)
                }
            })
        })
    }

    /**
     * A cleanup's text, or null and why not: it failed, gave nothing, or (whichever cleaner it was)
     * left out part of what was said ([ClaudeCleanupRequest.rejection]). A rejected text is never
     * used, at a pause or at the end: what was said goes on as heard (voicebar-16o).
     */
    private fun checked(attempt: Result<String?>, cleaner: Cleaner, before: String, raw: String): Pair<String?, String?> {
        val text = attempt.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return null to (attempt.exceptionOrNull()?.let { cleanupFailure(it, cleaner.service) } ?: cleaner.problem ?: "no reply from ${cleaner.service}")
        val rejected = ClaudeCleanupRequest.rejection(text, before, raw, cleaner.service) ?: return text to null
        com.ryderdavid.voicebar.AppLog.log("cleanup", "${cleaner.service}'s text not used ($rejected): " + com.ryderdavid.voicebar.AppLog.excerpt(text))
        return null to rejected
    }

    private fun deliver(tagged: String) {
        com.ryderdavid.voicebar.NativeHeapLog.event("dictation.result")
        runCatching { ui.onHeardAll(heard().joinToString(" ")) }
        state = State.IDLE
        ui.onFormatting(emptySet())
        // the spoken formatting, made real: quotes and parentheses that never closed go back to words
        ui.onResult(SpokenFormat.render(tagged, final = true))
        ui.onIdle()
    }

    val dictating get() = state != State.IDLE

    /** Drops anything in flight, e.g. when the text field goes away. */
    fun abort() {
        if (state == State.IDLE) return
        com.ryderdavid.voicebar.NativeHeapLog.event("dictation.abort")
        session++
        audio.stop()
        transcriber?.cancel()
        dropRecording()
        state = State.IDLE
        ui.onIdle()
    }

    internal companion object {
        val WHITESPACE = Regex("\\s+")
        const val LEAD_IN = ",;:-–—"

        /**
         * What's been said since [cleaned], ready to follow it: the recognizer capitalizes the first
         * word after every pause, which means nothing (the speaker paused to think), so it goes to
         * the cleanup in lowercase and the cleanup capitalizes it if it starts a sentence or is a
         * name. "I" (and "I'm"…) and acronyms keep theirs.
         */
        fun joined(cleaned: String, raw: String): String {
            if (cleaned.isBlank()) return raw
            val start = raw.indexOfFirst { !it.isWhitespace() }
            if (start < 0) return raw
            val word = raw.drop(start).takeWhile { it.isLetter() || it == '\'' || it == '’' }
            if (word.isEmpty() || !word[0].isUpperCase()) return raw
            if (word == "I" || word.startsWith("I'") || word.startsWith("I’")) return raw
            if (word.drop(1).any { it.isUpperCase() }) return raw
            return raw.substring(0, start) + raw[start].lowercaseChar() + raw.substring(start + 1)
        }
    }
}

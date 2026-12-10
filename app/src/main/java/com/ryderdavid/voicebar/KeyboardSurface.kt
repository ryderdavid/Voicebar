package com.ryderdavid.voicebar

/** The choice visible in one strip slot, bound to the editor revision that produced it. */
data class StripChoice(
    val text: String,
    val source: String,
    val start: Int,
    val end: Int,
    val session: Long,
    val revision: Long,
    val lexicalRevision: Long,
    val role: Role,
    /** A labeled chip (the login strip): its name, its glyph, and whether it is the password manager's button. */
    val label: String? = null,
    val glyph: Icons.Glyph? = null,
    val passwords: Boolean = false,
) {
    /**
     * [SPELLING]: a fix for the underlined word the cursor is in ([start] to [end], voicebar-bw3).
     * [EXTENSION]: an extension's suggestion ([text] the whole of it, replacing what was typed of it;
     * openspec/changes/extensions). Only a tap puts it in.
     * [QUICK]: a key of the voice bar's shortcut row, shown in an empty field's strip ([text] is the
     * key's [QuickKey.pref]; voicebar-vnp1). A tap does what the bar's key does.
     */
    enum class Role { AUTOMATIC, MANUAL, LITERAL, COMPLETION, PREDICTION, SPELLING, EXTENSION, QUICK }

    val shortcut get() = role == Role.EXTENSION || role == Role.QUICK

    /** The shortcut row key this choice stands for, or null. */
    val quickKey get() = if (role == Role.QUICK) QuickKey.of(text) else null
}

/**
 * What the service drives on screen: the voice bar ([DockView]), which reports touches
 * through [Bar.Listener].
 */
interface KeyboardSurface {
    val typingTouchActive: Boolean get() = false
    var hasSelection: Boolean
    var canPaste: Boolean
    /** The start of what's on the clipboard, for the paste button while dictating; null when nothing. */
    var clipPreview: String?
    /** The last few dictations, newest first, for the ⋮ menu. */
    var dictations: List<DictationHistory.Entry>
    /** Over Voicebar's keyboard: words that finish the one being typed, best first. */
    var keySuggestions: List<String>
    var keyStripChoices: List<StripChoice>
        get() = emptyList()
        set(@Suppress("UNUSED_PARAMETER") choices) {}
    /** A word is entered with other suggestions for it: the keyboard's ⋮ is the cycle key. */
    var keyCycle: Boolean
        get() = false
        set(@Suppress("UNUSED_PARAMETER") v) {}
    /** voicebar-bw3: the cleanup key at the space bar's right end (after a pause), and its state. */
    var keyClean: PopKeys.Clean
        get() = PopKeys.Clean.OFF
        set(@Suppress("UNUSED_PARAMETER") v) {}
    /** The center suggestion will replace the highlighted typo on Space. */
    var keyCorrectionPending: Boolean
    /** Over Voicebar's keyboard, in the suggestions' place: something to accept with a tap ("Always “words”?"), or null. */
    var keyOffer: String?
    /** The login strip's key was tapped: the password manager's chips are showing instead of the strip. */
    var passwordsOpen: Boolean get() = false; set(_) {}
    /** Over Voicebar's keyboard: how likely each letter, a to z, is next in the word; null when unknown. */
    var keyOdds: FloatArray?
    /** How likely the word being typed ends here (space against the letters above it); null with none. */
    var keySpaceOdds: Float?
    /** The field wants a capital at the cursor (the start of a sentence). */
    var keyAutoCap: Boolean
    /** The field's action (EditorInfo.IME_ACTION_*), for the keyboard's ↵. */
    var enterAction: Int
    /** The field takes numbers: Voicebar's keyboard opens on this number pad (null: letters). */
    var numberPad: PopKeys.Pad?
        get() = null
        set(@Suppress("UNUSED_PARAMETER") v) {}
    /** The dictation (by its time) being cleaned again from the ⋮ menu, or null. */
    var recleaning: Long?
    /** "Title case" was said and not yet ended: the recording pill says so. */
    fun showTitleCase(on: Boolean) {}
    /** That dictation's new cleanup is on the clipboard: its card says so for a moment. */
    fun showRecleaned(time: Long) {}
    var voiceInField: Boolean
    val voice: Bar.Voice

    /** Listening has started: the pill says "Connecting…" until [showReady]. */
    fun showListening()
    /** The recognizer is connected (or loaded) and hearing: "Connecting…" gives way to listening. */
    fun showReady() {}
    fun showLevel(level: Float)
    fun showLiveText(text: String)
    fun showCleaning(text: String)
    /**
     * "Voice bar" was heard: the pill turns purple and shows what's said after it ([said], maybe
     * empty), bold once it's a command ([understood]). Null puts the pill back.
     */
    fun showCommand(said: String?, understood: Boolean = false)
    /** A short note in the voice pill; with [onTap], tapping it runs that (and it stays up longer). */
    fun showMessage(message: String, onTap: (() -> Unit)? = null)
    /** Good news (something learned), in the calm primary tone rather than the warning one. */
    fun showNote(message: String, onTap: (() -> Unit)? = null) = showMessage(message, onTap)
    /** Something went wrong and is being worked around: shown like a message, in a calmer color. */
    fun showWarning(message: String) = showMessage(message)
    fun hideVoice()
    fun heardSpeech()
    fun talkEnded()
    /** Start dictating as if the mic were tapped (used when coming back from Gboard). */
    fun startVoice()
    /**
     * Voicebar's keyboard up, as if ABC were tapped (a field opening in typing mode). [remember]
     * false: an app's rule opened it, so it isn't the mode the next field opens in.
     */
    fun openKeys(remember: Boolean = true) {}
    /** End the dictation as the silence timeout would (no polish forced). */
    fun finishVoice() {}
    /** Finished words waiting for a tap to go in ([onTap] types them); stays up a while. */
    fun showHeld(message: String, onTap: () -> Unit) = showMessage(message, onTap)
    fun reset()
    fun reloadSettings()
    /** The app's color behind the bar, to build the keyboard's colors from; null for the theme's own. */
    fun setAppColor(color: Int?, accent: Int? = null) {}
    /**
     * Where to read the app's color: a line just above what Voicebar shows, in screen coordinates
     * (y, and the span across); null when nothing is showing.
     */
    fun appColorLine(): Triple<Int, Int, Int>? = null
}

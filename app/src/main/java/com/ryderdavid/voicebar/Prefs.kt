package com.ryderdavid.voicebar

import android.content.Context
import android.content.SharedPreferences

/** Settings keys and defaults, shared by the keyboard and its settings screen. */
object Prefs {
    /** The settings file's name on the phone (Backup refers to it by role, so it can change). */
    const val FILE = "voicebar"

    const val VOICE_LIVE = "voice_live"
    /** Legacy switch, also present in older settings backups. */
    const val AUTO_LISTEN = "auto_listen"
    internal const val INSTANT_LISTEN = "instant_listen"

    enum class InstantListen(val key: String) {
        OFF("off"), TAP("tap"), FOCUS("focus")
    }

    fun instantListen(prefs: SharedPreferences): InstantListen =
        InstantListen.entries.firstOrNull { it.key == prefs.getString(INSTANT_LISTEN, null) }
            ?: if (prefs.getBoolean(AUTO_LISTEN, false)) InstantListen.FOCUS else InstantListen.OFF

    fun setInstantListen(prefs: SharedPreferences, mode: InstantListen) {
        prefs.edit().putString(INSTANT_LISTEN, mode.key)
            .putBoolean(AUTO_LISTEN, mode == InstantListen.FOCUS).apply()
    }

    /** How loud the user's own dictation usually is (0..1 mic level), learned: auto-listen starts only at about this level. */
    const val NEAR_LEVEL = "near_level"
    /** Auto-listen in messaging and email apps: preview in the pill, hold what ends by itself, stop after a minute. */
    const val CHAT_CARE = "auto_listen_chat_care"
    const val DEFAULT_CHAT_CARE = false
    /** When Send isn't labeled, the cleanup's model picks it out of the buttons beside the message box. */
    const val SEND_FINDER = "send_finder"
    /** Before a dictation is sent, the cleanup's model gives the whole message one last look ([SendCheck]). */
    const val SEND_CHECK = "send_check"
    /** Swipe to send (or cancel) needs a hold at the mark until it thunks; off, reaching the mark (or a flick toward it) is enough. */
    const val SEND_HOLD = "send_hold"
    const val DEFAULT_SEND_HOLD = true
    /** The keyboard and bar take their colors from the app behind them (needs the way-back service, which can read the screen). */
    /** voicebar-h1rk: the sparkling wash where a finger lands on a key or bar button ([TouchTexture]). */
    const val TOUCH_TEXTURE = "touch_texture"
    const val DEFAULT_TOUCH_TEXTURE = true
    /** The same on the tap keyboard's keys. Off unless asked for: it redraws the keyboard for half a second after each tap. */
    const val TOUCH_TEXTURE_KEYS = "touch_texture_keys"
    /** The thinking model the tuning assistant asks first: "opus", "sol" or "neon". */
    const val TUNE_MODEL = "tune_model"
    const val DEFAULT_TOUCH_TEXTURE_KEYS = false
    const val GOOGLE_FONT = "google_font"
    const val DEFAULT_GOOGLE_FONT = false
    const val MATCH_APP_COLOR = "match_app_color"
    const val DEFAULT_MATCH_APP_COLOR = true
    /** Experiment: how the app's color is picked: 0 the line above the bar, 1 average, 2 median, 3 most common (of the whole screen above the keyboard). */
    const val APP_COLOR_MODE = "app_color_mode"
    /** Experiment: light or dark follows the app behind the bar instead of the phone's setting. */
    const val APP_COLOR_FOLLOW = "app_color_follow"
    /** Experiment: the accent hue from the flat colors on the screen. */
    const val APP_COLOR_ACCENT = "app_color_accent"
    /** Experiment: the accent hue from the app's launcher icon (first), before the screen's flat colors. */
    const val APP_COLOR_ICON = "app_color_icon"
    const val APP_COLOR_SNAP = "app_color_snap"
    /** Keep each typed word with where the taps landed (on the phone), to tune autocorrect from. */
    const val TAP_LOG = "tap_log"
    const val DEFAULT_SEND_CHECK = true
    const val DEFAULT_SEND_FINDER = true
    /** The Send button the finder found for an app, by package ([SendFinder.spot]); dropped when it stops sending. */
    const val SEND_SPOT_PREFIX = "send_spot."
    /** The old on/off switch for millennial mode; read once to carry it over to [MILLENNIAL_WHERE]. */
    const val MILLENNIAL = "millennial_mode"
    /** Where millennial mode applied before it had a check for each place: "off", "chats" or "everywhere". Read once to carry it over. */
    const val MILLENNIAL_WHERE = "millennial_where"
    const val MILLENNIAL_OFF = "off"
    const val MILLENNIAL_CHATS = "chats"
    const val MILLENNIAL_EVERYWHERE = "everywhere"
    /** Millennial mode's checks: search boxes, chats (messaging apps and message boxes), and everywhere (which covers both). */
    const val MILLENNIAL_IN_SEARCH = "millennial_in_search"
    const val MILLENNIAL_IN_CHATS = "millennial_in_chats"
    const val MILLENNIAL_IN_ALL = "millennial_in_all"
    /** "Voice bar, send" and friends: spoken commands while dictating. */
    const val VOICE_COMMANDS = "voice_commands"
    const val DEFAULT_VOICE_COMMANDS = true
    /** Learn names and terms from the user's hand corrections to dictated text. */
    const val LEARN = "learn_corrections"
    const val DEFAULT_LEARN = true
    /** Send the personal dictionary to the speech model as keyterms (ElevenLabs charges a little extra). */
    const val DICT_KEYTERMS = "dictionary_keyterms"
    const val DEFAULT_DICT_KEYTERMS = true
    /** Speech recognition: ElevenLabs Scribe (cloud, the default) or Parakeet on the phone. */
    const val SPEECH_ENGINE = "speech_engine"
    const val ENGINE_ELEVENLABS = "elevenlabs"
    const val ENGINE_PARAKEET = "parakeet"
    /** With ElevenLabs chosen and Parakeet downloaded: Parakeet takes over when the connection is slow or drops. */
    const val SPEECH_FALLBACK = "speech_fallback"
    const val DEFAULT_SPEECH_FALLBACK = true
    /** First-run tips on the bar ("Skip tips" turns them off; Settings › How to use it turns them back on). */
    const val CHILD_FILTER_STRENGTH = "child_filter_strength"
    const val VOICEPRINT = "voiceprint_on"
    const val VOICEPRINT_STRENGTH = "voiceprint_strength"
    /** voicebar-332 experiments: save each dictation's audio on the phone (VoiceCorpus). */
    const val SAVE_AUDIO = "save_dictation_audio"
    /** voicebar-332: record from the voice call input (the phone's noise suppression) instead of the raw one. */
    const val MIC_CALL_PROCESSING = "mic_call_processing"
    /** voicebar-332: VoxLock pulls the user's voice out of the audio before recognition. */
    const val VOXLOCK = "voxlock_on"
    /** voicebar-495c: when VoxLock runs: [VOXLOCK_MODE_AUTOMATIC] (unset) or [VOXLOCK_MODE_ALWAYS]. */
    const val VOXLOCK_MODE = "voxlock_mode"
    const val VOXLOCK_MODE_AUTOMATIC = "automatic"
    const val VOXLOCK_MODE_ALWAYS = "always"
    /** voicebar-495c: VoxLock doesn't run while the phone is hot (off by default). */
    const val VOXLOCK_HOT_PAUSE = "voxlock_hot_pause"
    /** voicebar-332: at the end, the recording goes to ElevenLabs with the voice sample, and only the user's words are kept. */
    const val SPEAKER_CHECK = "speaker_check_on"

    /** voicebar-55y: the shortcut row on the docked voice bar, and its keys (QuickKey prefs, comma-separated). */
    const val QUICK_ROW = "quick_row"
    const val DEFAULT_QUICK_ROW = true
    const val QUICK_KEYS = "quick_keys"

    const val TIPS = "tips_on"
    const val DEFAULT_TIPS = true
    /** Where the tips tour picks up (its length when finished). */
    const val TIPS_STEP = "tips_step"

    /** The welcome video has played (it plays once, the first time settings open). */
    const val WELCOME_SEEN = "welcome_seen"

    /** The Gboard button service has run at least once (so its being off now means it was switched off). */
    const val WAY_BACK_WAS_ON = "way_back_was_on"
    /** When the bar last said the Gboard button had been switched off (once a day at most). */
    const val WAY_BACK_WARNED_AT = "way_back_warned_at"

    const val SETUP_DONE = "setup_done"
    /** Read the screen's text when dictation starts, as context for recognition and cleanup. */
    const val SCREEN_CONTEXT = "screen_context"
    const val DEFAULT_SCREEN_CONTEXT = true
    const val GBOARD_BUBBLE_X = "gboard_bubble_x"
    const val GBOARD_BUBBLE_GAP = "gboard_bubble_gap"
    /** How the way back from Gboard looks: a bar on top of Gboard, a button in its voice-key spot, or a floating bubble. */
    const val GBOARD_RETURN = "gboard_return"
    const val GBOARD_RETURN_BAR = "bar"
    const val GBOARD_RETURN_MIC_KEY = "mic_key"
    const val GBOARD_RETURN_BUBBLE = "bubble"
    const val DEFAULT_GBOARD_RETURN = GBOARD_RETURN_BAR
    /** The bar's style: "docked" across the bottom, or "floating" in a pill over the app that collapses to its record button. */
    const val BAR_STYLE = "bar_style"
    const val BAR_STYLE_DOCKED = "docked"
    const val BAR_STYLE_FLOATING = "floating"
    const val DEFAULT_BAR_STYLE = BAR_STYLE_DOCKED
    /** The floating bar stands upright against a side edge (a column of round keys) instead of lying across. */
    const val BAR_UPRIGHT = "bar_upright"
    /** The floating bar is collapsed to its record pill. */
    const val BAR_COLLAPSED = "bar_collapsed"
    /** Where the open floating pill was left (its center, as fractions, like [PILL_X]), unless it's parked at the bottom. */
    const val FLOAT_X = "float_x"
    const val FLOAT_Y = "float_y"
    /** The open floating pill sits at the bottom with the app above it (the default); dragged off, it floats over the app. */
    const val FLOAT_PARKED = "float_parked"
    /** Where the collapsed pill was left: its center, as fractions of the screen's width and of the height above the navigation area. */
    const val PILL_X = "pill_x"
    const val PILL_Y = "pill_y"
    /** What a tap on ABC does: "keys" (Voicebar's keyboard; hold for Gboard) or "gboard" (Gboard; hold for Voicebar's keyboard). */
    const val ABC_TAP = "abc_tap"
    const val ABC_TAP_KEYS = "keys"
    const val ABC_TAP_GBOARD = "gboard"
    const val DEFAULT_ABC_TAP = ABC_TAP_KEYS
    /** Voicebar's keyboard's height above the bar, in dp (set by holding its handle), upright and sideways. */
    const val KEYS_HEIGHT_PORTRAIT = "keys_height_portrait"
    const val KEYS_HEIGHT_LANDSCAPE = "keys_height_landscape"
    /** Sliding across the keyboard's letters types a word (FUTO Swipe). */
    const val SWIPE_TYPING = "swipe_typing"
    const val DEFAULT_SWIPE_TYPING = true
    /** voicebar-abm: Voicebar's keyboard shows Gboard's number row, 1 to 0, over the letters. */
    const val NUMBER_ROW = "number_row"
    const val DEFAULT_NUMBER_ROW = false
    /** Voicebar's keyboard puts a word right on space when it was clearly a slip (⌫ puts it back). */
    const val AUTOCORRECT = "autocorrect"
    const val DEFAULT_AUTOCORRECT = true
    /** Done once: kept words that were slips of common words, kept by one ⌫ under the old rule, dropped. */
    const val SLIP_KEEPS_DROPPED = "slip_keeps_dropped"
    /** Ryder explicitly enabled sentence checks through the already configured cleanup provider. */
    const val CLOUD_TYPING = "cloud_typing_semantics"
    const val DEFAULT_CLOUD_TYPING = true
    /**
     * voicebar-hbj: a typed or swiped word is settled when you move past it. No sentence or phrase
     * check (cloud), no word changed for the one after it; only the correction space makes.
     */
    const val INSTANT_ONLY = "typing_instant_only"
    const val DEFAULT_INSTANT_ONLY = true
    /**
     * The language model autocorrect (and swipe typing) weighs the words before with: FUTO's small
     * built-in one, SmolLM2 (downloaded when chosen), or none (taps and how common a word is only).
     */
    const val WORD_MODEL = "word_model"
    const val WORD_MODEL_FUTO = "futo"
    const val WORD_MODEL_SMOL = "smollm2"
    const val WORD_MODEL_OFF = "off"
    const val DEFAULT_WORD_MODEL = WORD_MODEL_FUTO
    /** The word model being loaded (set before, cleared after): still set at the next start means that load crashed. */
    const val WORD_MODEL_LOADING = "word_model_loading"
    /** SmolLM2 was removed by hand: it isn't downloaded again by itself. */
    const val SMOL_DECLINED = "smol_declined"
    /** SmolLM2's load once took the keyboard down: FUTO's model is used until it's downloaded again. */
    const val SMOL_BROKEN = "smol_broken"
    /** When SmolLM2's download was last started by itself. */
    const val SMOL_TRIED_AT = "smol_tried_at"
    /** The swipe models are being loaded (set before, cleared after): still set at the next start means the load crashed. */
    const val SWIPE_LOADING = "swipe_loading"
    /** The words typed on Voicebar's keyboard and how often (JSON), for its suggestions. */
    const val TYPED_WORDS = "typed_words"
    /** The last mode chosen was typing on Voicebar's keyboard (not the voice bar): fields open in it. */
    const val LAST_MODE_KEYS = "last_mode_keys"
    /** Corrections to the keyboard's own words, learned once made twice (LearnedFixes' JSON). */
    const val LEARNED_FIXES = "learned_fixes"
    /** The seven-button bar's own key between ⋮ and Cursor: a [Bar.ExtraKey]'s pref ("space", "paste", "enter", "menu", …). */
    /** voicebar-h1rk: the docked bar's row, as laid out in settings ([BarLayout]); unset is the usual seven. */
    const val BAR_LAYOUT = "bar_layout"
    const val BAR_KEY = "bar_key"
    const val DEFAULT_BAR_KEY = "space"
    /** The seven-button bar's second own key, right of Voice (⌫ unless changed): same choices as [BAR_KEY]. */
    const val BAR_KEY_RIGHT = "bar_key_right"
    const val DEFAULT_BAR_KEY_RIGHT = "backspace"
    /** The floating pill's one own key, right of Voice (⌫ unless changed): same choices as [BAR_KEY]. */
    const val BAR_KEY_FLOAT = "bar_key_float"
    const val DEFAULT_BAR_KEY_FLOAT = "backspace"
    /** The punctuation palette's recent marks, newest first, one per line. */
    const val MARKS_RECENT = "marks_recent"
    /** The seven-button bar's far-right key (↵ unless changed): same choices as [BAR_KEY]. */
    const val BAR_KEY_ENTER = "bar_key_enter"
    const val DEFAULT_BAR_KEY_ENTER = "enter"
    /** On wide screens (tablets, unfolded phones): where the bar's buttons sit. */
    /** Voicebar's keyboard one-handed, on narrow screens and on wide ones (a Fold's cover and inner screens), and to which side. */
    const val ONE_HAND_NARROW = "one_hand_narrow"
    const val ONE_HAND_WIDE = "one_hand_wide"
    const val ONE_HAND_SIDE = "one_hand_side"
    const val ONE_HAND_LEFT = "left"
    const val ONE_HAND_RIGHT = "right"
    const val BAR_SIDE = "bar_side"
    const val BAR_SIDE_FULL = "full"
    const val BAR_SIDE_LEFT = "left"
    const val BAR_SIDE_CENTER = "center"
    const val BAR_SIDE_RIGHT = "right"
    const val DEFAULT_BAR_SIDE = BAR_SIDE_FULL

    const val GBOARD_PACKAGE = "com.google.android.inputmethod.latin"
    const val SILENCE_TIMEOUT = "silence_timeout_s"
    const val CLEANUP = "voice_cleanup"
    const val CLEANUP_MODEL = "voice_cleanup_model"
    /** The OpenRouter model to clean with, as OpenRouter names it (vendor/model); used when "OpenRouter" is the cleanup model. */
    const val OPENROUTER_MODEL = "voice_cleanup_openrouter_model"
    /** The cleanup on this phone (Gemma 4 E2B, once downloaded): off, when there's no connection or key, or always. */
    const val LOCAL_CLEANUP = "local_cleanup"
    const val LOCAL_CLEANUP_OFF = "off"
    const val LOCAL_CLEANUP_FALLBACK = "fallback"
    const val LOCAL_CLEANUP_ALWAYS = "always"
    val LOCAL_CLEANUP_MODES = listOf(LOCAL_CLEANUP_OFF, LOCAL_CLEANUP_FALLBACK, LOCAL_CLEANUP_ALWAYS)
    const val DEFAULT_LOCAL_CLEANUP = LOCAL_CLEANUP_FALLBACK

    const val DEFAULT_CLEANUP = true
    /** Opt-in: send each dictation's recording to AssemblyAI Dictation at Finish (audio leaves the phone). Off by default. */
    const val ASSEMBLYAI_DICTATION = "assemblyai_dictation"
    const val DEFAULT_ASSEMBLYAI_DICTATION = false
    const val DEFAULT_VOICE_LIVE = true
    const val DEFAULT_MILLENNIAL = false
    const val DEFAULT_SILENCE_TIMEOUT = 10 // seconds of quiet before hands-free dictation finishes

    val SILENCE_TIMEOUT_RANGE = 3..60

    /**
     * Gboard's input-method id if it's turned on as a keyboard, else null. Asks the input-method
     * service first, then falls back to the system's enabled-keyboards setting, which isn't filtered
     * by Android's package-visibility rules.
     */
    fun gboardImeId(context: Context): String? {
        val imm = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        imm?.enabledInputMethodList?.firstOrNull { it.packageName == GBOARD_PACKAGE }?.id?.let { return it }
        val enabled = android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ENABLED_INPUT_METHODS)
            ?: return null
        return enabled.split(':').map { it.substringBefore(';') }.firstOrNull { it.startsWith("$GBOARD_PACKAGE/") }
    }

    /** Where millennial mode applies. Nowhere is all three off. */
    data class MillennialPlaces(val search: Boolean = false, val chats: Boolean = false, val everywhere: Boolean = false) {
        val nowhere get() = !search && !chats && !everywhere
    }

    /** Millennial mode's checks; before there were checks, the one choice (or the older switch's "on", as chats) carries over. */
    fun millennial(context: Context): MillennialPlaces {
        val p = get(context)
        if (p.contains(MILLENNIAL_IN_ALL)) return MillennialPlaces(
            p.getBoolean(MILLENNIAL_IN_SEARCH, false), p.getBoolean(MILLENNIAL_IN_CHATS, false), p.getBoolean(MILLENNIAL_IN_ALL, false))
        val old = p.getString(MILLENNIAL_WHERE, null) ?: if (p.getBoolean(MILLENNIAL, DEFAULT_MILLENNIAL)) MILLENNIAL_CHATS else MILLENNIAL_OFF
        return MillennialPlaces(chats = old == MILLENNIAL_CHATS, everywhere = old == MILLENNIAL_EVERYWHERE)
    }

    fun setMillennial(context: Context, m: MillennialPlaces) = get(context).edit()
        .putBoolean(MILLENNIAL_IN_SEARCH, m.search).putBoolean(MILLENNIAL_IN_CHATS, m.chats).putBoolean(MILLENNIAL_IN_ALL, m.everywhere).apply()

    /**
     * voicebar-cjht: how the keyboard corrects what's typed, one choice in place of two switches.
     * [AS_YOU_TYPE]: a word is settled once you move past it. [SENTENCE]: words can still be fixed once the
     * sentence makes their meaning clear, on the phone. [CLOUD]: the same, checked by the cloud model too.
     */
    enum class Correction { AS_YOU_TYPE, SENTENCE, CLOUD }

    fun correction(p: SharedPreferences): Correction = when {
        p.getBoolean(INSTANT_ONLY, DEFAULT_INSTANT_ONLY) -> Correction.AS_YOU_TYPE
        p.getBoolean(CLOUD_TYPING, DEFAULT_CLOUD_TYPING) -> Correction.CLOUD
        else -> Correction.SENTENCE
    }

    fun setCorrection(p: SharedPreferences, c: Correction) = p.edit()
        .putBoolean(INSTANT_ONLY, c == Correction.AS_YOU_TYPE).putBoolean(CLOUD_TYPING, c == Correction.CLOUD).apply()

    /** Settings that left the settings screen (voicebar-cjht): always their default now, so a stored "off" can't strand them. */
    private val RETIRED = listOf(SPEECH_FALLBACK, SCREEN_CONTEXT, LEARN, DICT_KEYTERMS, CHILD_FILTER_STRENGTH, VOICEPRINT_STRENGTH, SEND_FINDER)
    private const val RETIRED_DONE = "retired_settings_1"
    /** Features taken out (voicebar-495c: the children's voice filter): what they stored is forgotten, once. */
    private val REMOVED = listOf("child_filter_on")
    private const val REMOVED_DONE = "retired_settings_2"

    /** Once: forgets what was stored for the [RETIRED] settings, so their defaults apply. */
    fun retireSettings(context: Context) {
        val p = get(context)
        if (!p.getBoolean(REMOVED_DONE, false)) p.edit().apply { REMOVED.forEach { remove(it) } }.putBoolean(REMOVED_DONE, true).apply()
        if (p.getBoolean(RETIRED_DONE, false)) return
        p.edit().apply { RETIRED.forEach { remove(it) } }.putBoolean(RETIRED_DONE, true).apply()
    }

    fun get(context: Context): SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

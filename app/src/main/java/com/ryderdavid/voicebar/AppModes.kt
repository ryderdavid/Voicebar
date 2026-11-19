package com.ryderdavid.voicebar

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import com.ryderdavid.voicebar.Prefs.InstantListen
import com.ryderdavid.voicebar.voice.AutoListenGuard
import com.ryderdavid.voicebar.voice.ChatApps

/**
 * How a text box opens, app by app: Voicebar's tap keyboard, listening mode (the voice bar), or
 * listening mode that starts listening at once. An app the user hasn't set gets a suggestion if
 * it has one (search surfaces type, messaging and notes talk), and otherwise does what it always
 * did: the mode last chosen and the global Instant Listen setting.
 *
 * Each choice is a pref, [PREFIX] + package, so backups carry it. [Mode.USUAL] is stored too, so
 * "follow my usual" can override a suggestion.
 */
object AppModes {
    const val PREFIX = "app_mode."

    enum class Mode(val key: String) {
        /** The mode last chosen, and the global auto-listen setting: as before there were rules. */
        USUAL("usual"),
        /** Voicebar's tap keyboard opens; never listens by itself. */
        KEYS("keys"),
        /** The voice bar opens (not the keyboard, whatever was last used), waiting for a tap. */
        LISTEN("listen"),
        /** The voice bar opens and starts listening, with the auto-listen safeguards. */
        LISTEN_NOW("listen_now");

        val listens get() = this == LISTEN || this == LISTEN_NOW

        companion object {
            fun of(key: String?): Mode? = entries.firstOrNull { it.key == key }
        }
    }

    /**
     * Search boxes that belong to the phone itself: the Google search bar and its widget, Samsung's
     * Finder, Settings' search. Every home-screen app (launcher) counts too, found at run time ([homeApps]):
     * what you type on the home screen is a search.
     */
    val SEARCH_PACKAGES = setOf(
        "com.google.android.googlequicksearchbox", // the Google search widget, and the Google app
        "com.google.android.apps.searchlite",      // Google Go
        "com.samsung.android.app.galaxyfinder",    // Samsung Finder (the home screen's search on older One UI)
        "com.android.settings",
        "com.android.settings.intelligence",       // Settings' search page
        "com.google.android.settings.intelligence",
    )

    /** Notes and AI assistants: places you mostly say something, so they open ready to listen. */
    val TALK_PACKAGES = setOf(
        "com.google.android.keep",
        "com.samsung.android.app.notes",
        "md.obsidian",
        "com.logseq.app",
        "notion.id",
        "com.microsoft.office.onenote",
        "com.evernote",
        "com.automattic.simplenote",
        "com.standardnotes",
        "com.anthropic.claude",
        "com.openai.chatgpt",
        "com.google.android.apps.bard",            // Gemini
        "ai.perplexity.app.android",
        "ai.mistral.chat",
        "com.microsoft.copilot",
        "ai.x.grok",
        "com.deepseek.chat",
    )

    /** Messaging apps whose text boxes are mostly searches and captions, not messages. */
    private val NOT_TALK = setOf("com.instagram.android", "com.snapchat.android")

    /** What an app opens in before the user sets it (null: nothing suggested, so [Mode.USUAL]). */
    fun suggested(pkg: String, home: Boolean, instantListen: InstantListen = InstantListen.OFF): Mode? = when {
        home || pkg in SEARCH_PACKAGES -> Mode.KEYS
        pkg in NOT_TALK -> null
        pkg in TALK_PACKAGES || pkg in ChatApps.PACKAGES || pkg in AutoListenGuard.EMAIL_PACKAGES ->
            if (instantListen == InstantListen.TAP) Mode.LISTEN_NOW else Mode.LISTEN
        else -> null
    }

    /** The user's own choice for [pkg], if they made one. */
    fun chosen(prefs: SharedPreferences, pkg: String): Mode? = Mode.of(prefs.getString(PREFIX + pkg, null))

    fun of(prefs: SharedPreferences, pkg: String?, home: Boolean, instantListen: InstantListen = Prefs.instantListen(prefs)): Mode {
        if (pkg == null) return Mode.USUAL
        return chosen(prefs, pkg) ?: suggested(pkg, home, instantListen) ?: Mode.USUAL
    }

    fun set(prefs: SharedPreferences, pkg: String, mode: Mode) = prefs.edit().putString(PREFIX + pkg, mode.key).apply()

    /** Back to the suggestion (or the usual, without one). */
    fun clear(prefs: SharedPreferences, pkg: String) = prefs.edit().remove(PREFIX + pkg).apply()

    /** Every choice the user has made: back to the suggestions. */
    fun clearAll(prefs: SharedPreferences) = prefs.edit().apply { prefs.all.keys.filter { it.startsWith(PREFIX) }.forEach { remove(it) } }.apply()

    /** Home-screen apps (launchers), whose text boxes are searches. */
    fun homeApps(context: Context): Set<String> = runCatching {
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .mapNotNull { it.activityInfo?.packageName }.toSet()
    }.getOrDefault(emptySet())

    /** How a text box opens: the keyboard up or not, and why it doesn't listen by itself (null: it does). */
    data class Opening(val keys: Boolean, val skip: String?)

    const val SKIP_KEYS_APP = "this app opens the keyboard"
    const val SKIP_LISTEN_APP = "this app opens listening mode without listening at once"
    const val SKIP_LAST_KEYS = "typing on the keyboard last"
    const val SKIP_NUMBERS = "a box for numbers opens the number pad"
    const val SKIP_WAITING_FOR_TAP = "waiting for a tap on the text box"

    /**
     * What a text box opening does, in [mode]. Input restarting on the same box, a switch back from
     * Gboard's button (that's a tap on Voice), and a physical keyboard (the keyboard's pointless)
     * never open the keys; otherwise [Mode.KEYS] always does, the listening modes never do, and
     * [Mode.USUAL] does when typing was last. Listening by itself then follows the mode (the global
     * setting for [Mode.USUAL]) and [AutoListenGuard.skipReason]'s checks.
     *
     * A box for [numbers] (a quantity, a phone number, a code, a date) opens the number pad in every
     * mode, and never listens by itself: a code or a phone number is quicker tapped than said.
     */
    fun opening(
        mode: Mode, instantListen: InstantListen, lastKeys: Boolean,
        restarting: Boolean, fromGboard: Boolean, keyboard: Boolean, takesText: Boolean,
        numbers: Boolean = false, editorTapped: Boolean = false,
    ): Opening {
        if (numbers && !fromGboard) return Opening(!restarting && !keyboard, SKIP_NUMBERS)
        val wantsKeys = when (mode) { Mode.KEYS -> true; Mode.USUAL -> lastKeys; else -> false }
        val keys = wantsKeys && !restarting && !fromGboard && !keyboard
        if (keys) return Opening(true, if (mode == Mode.KEYS) SKIP_KEYS_APP else SKIP_LAST_KEYS)
        val skip = when (mode) {
            Mode.KEYS -> SKIP_KEYS_APP
            Mode.LISTEN -> SKIP_LISTEN_APP
            Mode.LISTEN_NOW, Mode.USUAL -> when {
                instantListen == InstantListen.TAP && !editorTapped -> SKIP_WAITING_FOR_TAP
                else -> AutoListenGuard.skipReason(mode == Mode.LISTEN_NOW || instantListen != InstantListen.OFF,
                    restarting, takesText, keyboard)
            }
        }
        return Opening(false, skip)
    }
}

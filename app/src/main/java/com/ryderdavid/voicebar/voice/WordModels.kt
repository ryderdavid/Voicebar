package com.ryderdavid.voicebar.voice

import android.content.Context
import com.ryderdavid.voicebar.Prefs

/**
 * Which word model reads the words around, without asking: one switch. SmolLM2 when it's on the
 * phone (it reads the sentence, so next words, swipes and mix-ups come out far better); FUTO's
 * small built-in model until then, or if SmolLM2 was removed or ever took the keyboard down. SmolLM2
 * downloads by itself on an unmetered connection ([fetchIfDue]), as a keyboard's language pack does.
 */
object WordModels {
    fun on(context: Context) = Prefs.get(context).getString(Prefs.WORD_MODEL, Prefs.DEFAULT_WORD_MODEL) != Prefs.WORD_MODEL_OFF

    fun setOn(context: Context, on: Boolean) =
        Prefs.get(context).edit().putString(Prefs.WORD_MODEL, if (on) Prefs.WORD_MODEL_FUTO else Prefs.WORD_MODEL_OFF).apply()

    /** SmolLM2 is on the phone and hasn't taken the keyboard down. */
    fun smolUsable(context: Context) = SmolLm.ready(context) && !Prefs.get(context).getBoolean(Prefs.SMOL_BROKEN, false)

    /** The model to use now: [Prefs.WORD_MODEL_OFF], [Prefs.WORD_MODEL_SMOL] or [Prefs.WORD_MODEL_FUTO]. */
    fun wanted(context: Context): String = when {
        !on(context) -> Prefs.WORD_MODEL_OFF
        smolUsable(context) -> Prefs.WORD_MODEL_SMOL
        else -> Prefs.WORD_MODEL_FUTO
    }

    /**
     * Starts SmolLM2's download when it's due: the models are on, it isn't here yet, it wasn't
     * removed by hand, nothing's downloading, the last try was a while ago, and the connection is
     * unmetered (Wi-Fi, not mobile data).
     */
    fun fetchIfDue(context: Context, now: Long = System.currentTimeMillis()) {
        val p = Prefs.get(context)
        if (!on(context) || SmolLm.ready(context) || p.getBoolean(Prefs.SMOL_DECLINED, false)) return
        val s = SmolLm.pack.state
        if (s is ModelPack.State.Downloading || s == ModelPack.State.Checking) return
        if (now - p.getLong(Prefs.SMOL_TRIED_AT, 0L) < RETRY_MS) return
        if (!unmetered(context)) return
        p.edit().putLong(Prefs.SMOL_TRIED_AT, now).apply()
        com.ryderdavid.voicebar.AppLog.log("keys", "SmolLM2 isn't here yet: downloading it on Wi-Fi")
        SmolLm.pack.download(context)
    }

    /** Downloaded by hand from Settings (on any connection). */
    fun download(context: Context) {
        Prefs.get(context).edit().remove(Prefs.SMOL_DECLINED).remove(Prefs.SMOL_BROKEN).apply()
        SmolLm.pack.download(context)
    }

    /** Removed by hand: FUTO's model from now on, and it isn't downloaded again by itself. */
    fun remove(context: Context) {
        Prefs.get(context).edit().putBoolean(Prefs.SMOL_DECLINED, true).apply()
        SmolLm.pack.remove(context)
    }

    /** A working, unmetered connection. */
    fun unmetered(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }.getOrDefault(false)

    /** A failed or interrupted download is tried again by itself after this long. */
    const val RETRY_MS = 60 * 60_000L
}

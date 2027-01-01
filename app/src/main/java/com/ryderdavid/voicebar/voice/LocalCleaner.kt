package com.ryderdavid.voicebar.voice

import android.content.Context
import com.ryderdavid.voicebar.AppLog

/**
 * The cleanup on this phone, with Gemma 4 E2B ([LocalLm]): the same instructions and the same checks
 * on the reply as the online models, so it behaves like them, only nothing leaves the phone and no
 * connection is needed.
 *
 * Not given the field's text around the cursor: a model this small tends to repeat it in its reply
 * (tried on "I'll see you at the | tomorrow."). The dictation is cleaned as it stands, and [Infill.fit]
 * fits it in afterwards, as it does for every dictation (no capital mid-sentence, no period when the
 * sentence goes on).
 */
class LocalCleaner(
    context: Context,
    private val dictionary: () -> String = { "" },
    private val screen: () -> String = { "" },
    private val sending: () -> Boolean = { false },
    private val generate: (system: String, user: String, maxOutput: Int, timeoutMs: Long) -> LocalLm.Reply =
        { system, user, maxOutput, timeoutMs -> LocalLm.generate(context, system, user, maxOutput, timeoutMs) },
) : Cleaner {
    override val service: String get() = SERVICE

    @Volatile override var problem: String? = null
        private set

    override fun clean(raw: String): String? = clean("", raw)
    override fun clean(cleaned: String, raw: String): String? = run(cleaned, raw, paused = false)
    override fun cleanAtPause(cleaned: String, raw: String): String? = run(cleaned, raw, paused = true)

    private fun run(cleaned: String, raw: String, paused: Boolean): String? {
        val screenNow = screen()
        problem = null
        val r = generate(
            ClaudeCleanupRequest.system(dictionary(), screenNow, sending = !paused && sending()),
            ClaudeCleanupRequest.user(cleaned, raw, screenNow, paused = paused),
            maxOutput(cleaned, raw),
            TIMEOUT_MS,
        )
        val reply = r.text
        if (reply == null) { problem = r.problem; return null }
        val parsed = ClaudeCleanupRequest.cleanedReply(reply, cleaned, raw)
            ?.let { ClaudeCleanupRequest.keepSpoken(it, cleaned, raw, screenNow, null, SERVICE) }
            ?.let { ClaudeCleanupRequest.restoreCleaned(it, cleaned, raw, SERVICE) }
        // no finish reason from the phone's model: a reply cut at maxOutput is caught by what it left out
        val rejected = parsed?.let { ClaudeCleanupRequest.rejection(it, cleaned, raw, SERVICE) }
        val said = if (parsed == null) ClaudeCleanupRequest.saidIfEmptied(reply, cleaned, raw, SERVICE)
                else if (rejected == null) ClaudeCleanupRequest.saidIfAdded(parsed, cleaned, raw, dictionary(), SERVICE) else null
        return when {
            said != null -> said
            parsed == null -> { problem = "$SERVICE's reply wasn't the cleaned text"; notUsed(reply); null }
            rejected != null -> { problem = rejected; notUsed(reply); null }
            else -> {
                AppLog.log("cleanup", "$SERVICE (${LocalLm.backend ?: "?"}) answered in ${r.ms} ms")
                parsed
            }
        }
    }

    private fun notUsed(reply: String) = AppLog.log("cleanup", "$SERVICE's reply, not used: " + AppLog.excerpt(reply, 160))

    companion object {
        const val SERVICE = "Gemma"
        /** Including a first load (a few seconds): past this, what was said is typed as heard. */
        const val TIMEOUT_MS = 20_000L

        /** Room for the reply: about a token per three characters of what's cleaned, and some over. */
        fun maxOutput(cleaned: String, raw: String) = ((cleaned.length + raw.length) / 3 + 96).coerceAtMost(1024)
    }
}

/**
 * The online model first; if it gives nothing back (no connection after all, a timeout, an error),
 * the model on the phone has a go, so a dropped connection doesn't cost the cleanup.
 */
class FallbackCleaner(
    private val first: Cleaner, private val second: Cleaner,
    /**
     * Told when the online model let a finished dictation down and the phone's is taking over, with
     * who and why, so the bar can say so while it waits. Not for a cleanup at a pause mid-dictation.
     */
    private val onFallback: ((service: String, why: String) -> Unit)? = null,
) : Cleaner {
    @Volatile private var used: Cleaner = first

    override val service: String get() = used.service
    override val problem: String? get() = used.problem
    override val seam: Infill.Seam get() = used.seam

    override fun clean(raw: String): String? = attempt({ it.clean(raw) }, tell = true)
    override fun clean(cleaned: String, raw: String): String? = attempt({ it.clean(cleaned, raw) }, tell = true)
    override fun cleanAtPause(cleaned: String, raw: String): String? = attempt({ it.cleanAtPause(cleaned, raw) })

    private fun attempt(job: (Cleaner) -> String?, tell: Boolean = false): String? {
        used = first
        val a = runCatching { job(first) }
        a.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        val why = a.exceptionOrNull()?.let { cleanupFailure(it, first.service) } ?: first.problem ?: "no reply"
        AppLog.log("cleanup", "${first.service} didn't clean it ($why): trying ${second.service} on the phone")
        used = second
        if (tell) runCatching { onFallback?.invoke(first.service, why) }
        return job(second)
    }
}

/**
 * Whether a cleanup goes to the online model, the model on the phone, or the online one with the
 * phone's as a fallback. Pure, so it can be tested.
 */
object OfflineCleanup {
    enum class Plan { NONE, ONLINE, LOCAL, ONLINE_THEN_LOCAL }

    fun plan(mode: String, localReady: Boolean, hasKey: Boolean, online: Boolean): Plan = when {
        !localReady || mode == com.ryderdavid.voicebar.Prefs.LOCAL_CLEANUP_OFF -> if (hasKey) Plan.ONLINE else Plan.NONE
        mode == com.ryderdavid.voicebar.Prefs.LOCAL_CLEANUP_ALWAYS -> Plan.LOCAL
        !hasKey || !online -> Plan.LOCAL
        else -> Plan.ONLINE_THEN_LOCAL
    }

    fun mode(context: Context): String =
        com.ryderdavid.voicebar.Prefs.get(context).getString(com.ryderdavid.voicebar.Prefs.LOCAL_CLEANUP, null)
            ?.takeIf { it in com.ryderdavid.voicebar.Prefs.LOCAL_CLEANUP_MODES } ?: com.ryderdavid.voicebar.Prefs.DEFAULT_LOCAL_CLEANUP

    /** The plan now, on this phone. */
    fun plan(context: Context): Plan =
        plan(mode(context), LocalLm.ready(context), com.ryderdavid.voicebar.CleanupModels.resolve(context) != null, online(context))

    /** A working connection (validated: not just Wi-Fi with no internet behind it). */
    fun online(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(true)
}

package com.ryderdavid.voicebar.voice

import android.content.Context

/** Light typing cleanup with request-owned cancellation. */
interface TypingSentenceModel {
    fun available(context: Context): Boolean
    fun remote(context: Context): Boolean = false
    data class Reply(val text: String?, val completed: Boolean)
    fun check(context: Context, text: String, preserved: Collection<String>, before: String = "", active: () -> Boolean): Reply
}

class LocalTypingSentenceModel : TypingSentenceModel {
    override fun available(context: Context) = LocalLm.ready(context)
    override fun check(context: Context, text: String, preserved: Collection<String>, before: String, active: () -> Boolean): TypingSentenceModel.Reply {
        val reply = LocalLm.generate(context, TypingCleanup.system(),
            TypingCleanup.user(text, preserved, before), 512, 12_000, active)
        return TypingSentenceModel.Reply(reply.text, reply.text != null)
    }
}

package com.ryderdavid.voicebar.voice

import java.util.concurrent.Executor

/** One running native call plus one replaceable pending request, on the existing model owner. */
class LatestContextWork(private val owner: Executor) {
    private var pending: (() -> Unit)? = null
    private var scheduled = false
    @Synchronized fun submit(work: () -> Unit) {
        pending = work
        if (!scheduled) { scheduled = true; owner.execute(::runLatest) }
    }
    @Synchronized fun cancelPending() { pending = null }
    private fun runLatest() {
        val work = synchronized(this) { pending.also { pending = null } }
        try { work?.invoke() } finally {
            synchronized(this) {
                if (pending != null) owner.execute(::runLatest) else scheduled = false
            }
        }
    }
}

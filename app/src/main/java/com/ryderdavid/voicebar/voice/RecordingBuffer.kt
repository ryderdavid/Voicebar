package com.ryderdavid.voicebar.voice

import java.io.ByteArrayOutputStream

/**
 * The recording of one dictation, held in memory only while it's spoken and finished, and capped:
 * past [maxBytes] it's dropped (the speaker check must never get part of what was said) and nothing more
 * is kept. Never written anywhere. Thread-safe: the microphone thread adds, the main thread takes.
 */
class RecordingBuffer(private val maxBytes: Int = MAX_BYTES) {
    private var out: ByteArrayOutputStream? = ByteArrayOutputStream()
    @Volatile var overflowed = false
        private set

    @Synchronized fun add(pcm: ByteArray) {
        val o = out ?: return
        if (o.size() + pcm.size > maxBytes) { overflowed = true; out = null; return }
        o.write(pcm)
    }

    /** The whole recording, or null when it overflowed or was dropped; the buffer is emptied either way. */
    @Synchronized fun take(): ByteArray? {
        val o = out
        out = null
        return if (overflowed) null else o?.toByteArray()
    }

    @Synchronized fun drop() { out = null }

    companion object {
        /** 120 s of 16 kHz 16-bit mono: ~3.8 MB, the longest dictation sent (longer goes the usual way). */
        const val MAX_BYTES = 120 * MicRecorder.SAMPLE_RATE * 2
    }
}

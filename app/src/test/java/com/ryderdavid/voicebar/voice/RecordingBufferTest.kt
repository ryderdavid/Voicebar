package com.ryderdavid.voicebar.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordingBufferTest {
    @Test fun theRecordingIsCappedAndLetGo() {
        val b = RecordingBuffer(maxBytes = 10)
        b.add(ByteArray(6)); b.add(ByteArray(4))
        assertEquals(10, b.take()!!.size)
        assertNull(b.take(), "taken once: nothing kept")
        val over = RecordingBuffer(maxBytes = 10)
        over.add(ByteArray(6)); over.add(ByteArray(6)); over.add(ByteArray(1))
        assertTrue(over.overflowed)
        assertNull(over.take(), "part of a recording is never sent")
        val dropped = RecordingBuffer(maxBytes = 10)
        dropped.add(ByteArray(3)); dropped.drop()
        assertNull(dropped.take())
        assertEquals(120 * 16000 * 2, RecordingBuffer.MAX_BYTES)
    }
}

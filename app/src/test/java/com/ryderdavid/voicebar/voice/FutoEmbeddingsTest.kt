package com.ryderdavid.voicebar.voice

import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals

class FutoEmbeddingsTest {
    @Test fun scoresBecomeLogProbabilities() {
        // two words, two dimensions, no hash buckets in play
        val e = FutoContextLm.Embeddings(2, floatArrayOf(1f, 0f, 0f, 1f), floatArrayOf(0f, 0.5f), FloatArray(2), FloatArray(1))
        val h = floatArrayOf(2f, 1f)
        val all = e.scoreAll(h)
        assertEquals(2f, all[0], 1e-6f)
        assertEquals(1.5f, all[1], 1e-6f)
        val z = e.logSum(h)
        assertEquals(1.0, exp((all[0] - z).toDouble()) + exp((all[1] - z).toDouble()), 1e-5)
    }
}

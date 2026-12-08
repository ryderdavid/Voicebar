package com.ryderdavid.voicebar.voice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * How each cleanup model has done, kept on the phone so models can be compared as time goes on:
 * how often a cleanup failed, and how long the good ones took. Only counts and times are kept (the
 * last [KEEP_SAMPLES] timings of each model), never any text. A call is the whole cleanup as you
 * waited for it, a second try after a failure included.
 */
class PerfLog(private val store: UsageLog.Store) {
    data class ModelPerf(
        val model: String,
        val calls: Int,
        val errors: Int,
        /** Typical (median) and slow (90th percentile) time of the good cleanups, in ms; 0 with none. */
        val medianMs: Long,
        val slowMs: Long,
        /** The median time per 100 characters of reply, so a long dictation isn't held against a model; 0 with none. */
        val msPer100Chars: Long,
    ) {
        val errorRate get() = if (calls == 0) 0.0 else errors.toDouble() / calls
    }

    /** One finished cleanup by [model]: [ok] or failed; for a good one, how long it took ([ms]) and how long its reply was ([chars]). */
    fun record(model: String, ok: Boolean, ms: Long, chars: Int) = synchronized(lock) {
        if (model.isBlank()) return@synchronized
        val all = load()
        val m = all.optJSONObject(model) ?: JSONObject().put("c", 0).put("e", 0).put("s", JSONArray())
        m.put("c", m.optInt("c") + 1)
        if (!ok) m.put("e", m.optInt("e") + 1)
        if (ok) {
            val old = m.optJSONArray("s") ?: JSONArray()
            val keep = JSONArray()
            for (i in maxOf(0, old.length() - KEEP_SAMPLES + 1) until old.length()) keep.put(old.get(i))
            keep.put(JSONArray().put(ms).put(chars))
            m.put("s", keep)
        }
        all.put(model, m)
        // the busiest models stay if there are ever too many
        if (all.length() > KEEP_MODELS) {
            val drop = all.keys().asSequence().toList().minByOrNull { all.getJSONObject(it).optInt("c") }
            if (drop != null) all.remove(drop)
        }
        store.write(all.toString())
    }

    /** Every model with a record, the most used first. */
    fun stats(): List<ModelPerf> = synchronized(lock) {
        val all = load()
        all.keys().asSequence().toList().map { model ->
            val m = all.getJSONObject(model)
            val s = m.optJSONArray("s") ?: JSONArray()
            val samples = (0 until s.length()).mapNotNull { s.optJSONArray(it) }.map { it.optLong(0) to it.optInt(1) }
            ModelPerf(
                model, m.optInt("c"), m.optInt("e"),
                percentile(samples.map { it.first }, 0.5), percentile(samples.map { it.first }, 0.9),
                percentile(samples.map { it.first * 100 / maxOf(it.second, MIN_CHARS) }, 0.5),
            )
        }.sortedByDescending { it.calls }
    }

    fun clear() = synchronized(lock) { store.write("{}") }

    private fun load(): JSONObject = runCatching { JSONObject(store.read() ?: "{}") }.getOrElse { JSONObject() }

    companion object {
        const val KEEP_SAMPLES = 200
        const val KEEP_MODELS = 40
        /** Replies shorter than this count as this long, so a two-word reply doesn't look absurdly slow per character. */
        const val MIN_CHARS = 20

        private const val PREFS = "perf"
        private const val KEY = "models"
        private val lock = Any()

        fun of(context: Context): PerfLog {
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return PerfLog(object : UsageLog.Store {
                override fun read() = p.getString(KEY, null)
                override fun write(json: String) { p.edit().putString(KEY, json).apply() }
            })
        }

        /** The value [p] (0..1) of the way up the sorted list; 0 for an empty list. */
        internal fun percentile(values: List<Long>, p: Double): Long {
            if (values.isEmpty()) return 0
            val sorted = values.sorted()
            return sorted[((sorted.size - 1) * p + 0.5).toInt().coerceIn(0, sorted.size - 1)]
        }

        /** "1.2 s". */
        fun formatSeconds(ms: Long): String = String.format(Locale.US, "%.1f s", ms / 1000.0)
    }
}

/**
 * Times each cleanup of [inner], as you wait for it, and notes it in the [PerfLog]: a failure is
 * an exception or no text back for a reason ([Cleaner.problem]); no text and no reason is nothing
 * to clean, and isn't counted.
 */
class TimedCleaner(
    private val inner: Cleaner,
    private val model: String,
    private val record: (model: String, ok: Boolean, ms: Long, chars: Int) -> Unit,
    private val clock: () -> Long = System::nanoTime,
) : Cleaner by inner {
    override fun clean(raw: String): String? = timed { inner.clean(raw) }
    override fun clean(cleaned: String, raw: String): String? = timed { inner.clean(cleaned, raw) }
    override fun cleanAtPause(cleaned: String, raw: String): String? = timed { inner.cleanAtPause(cleaned, raw) }

    private fun timed(call: () -> String?): String? {
        val start = clock()
        val ms = { (clock() - start) / 1_000_000 }
        val out = try { call() } catch (t: Throwable) {
            record(model, false, ms(), 0)
            throw t
        }
        when {
            out != null -> record(model, true, ms(), out.length)
            inner.problem != null -> record(model, false, ms(), 0)
        }
        return out
    }
}

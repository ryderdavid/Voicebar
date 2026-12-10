package com.ryderdavid.voicebar.tuning

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Every number and prompt that shapes typing and cleanup, kept out of the code: the built-in
 * values, their limits and their plain descriptions live in `tuning/defaults.json` (a resource
 * beside the classes), and a tuning profile ([TuningStore]) lays its own values over them while
 * the keyboard runs.
 *
 * Code reads a setting through a handle it takes once ([num], [whole], [text]); reading a handle
 * is one field read, so the scoring loops cost what they did with constants.
 */
object Tuning {
    enum class Kind { NUMBER, WHOLE, TEXT }

    /** One setting as the file describes it. [default] is a Float, an Int or a String by [kind]. */
    class Spec(
        val id: String,
        val area: String,
        val kind: Kind,
        val label: String,
        /** What it does and what raising it does, in plain words: shown to people and to the model. */
        val help: String,
        val default: Any,
        val min: Float,
        val max: Float,
        /** Takes effect only when the word lists are rebuilt (see [Listener]). */
        val rebuild: Boolean,
    ) {
        /** [value] as this setting can hold it (the right type, inside its limits), or null. */
        fun coerce(value: Any?): Any? = when (kind) {
            Kind.NUMBER -> (value as? Number)?.toFloat()?.takeIf { it.isFinite() }?.coerceIn(min, max)
                ?: (value as? String)?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(min, max)
            Kind.WHOLE -> ((value as? Number)?.toDouble() ?: (value as? String)?.toDoubleOrNull())
                ?.takeIf { it.isFinite() }?.let { Math.round(it).toInt().coerceIn(min.toInt(), max.toInt()) }
            Kind.TEXT -> (value as? String)?.takeIf { it.length <= max.toInt() }
        }
    }

    class Area(val id: String, val label: String, val about: String)

    class Num internal constructor(val id: String, @Volatile @JvmField var v: Float)
    class Whole internal constructor(val id: String, @Volatile @JvmField var v: Int)
    class Text internal constructor(val id: String, @Volatile @JvmField var v: String)

    /** Told after [apply] changes anything; [rebuild] when a changed setting needs the word lists rebuilt. */
    fun interface Listener { fun onTuningChanged(rebuild: Boolean) }

    private val lock = Any()
    private val nums = HashMap<String, Num>()
    private val wholes = HashMap<String, Whole>()
    private val texts = HashMap<String, Text>()
    private var overlay: Map<String, Any> = emptyMap()
    private val listeners = CopyOnWriteArrayList<Listener>()

    val areas: List<Area>
    val specs: List<Spec>
    private val byId: Map<String, Spec>

    init {
        val stream = Tuning::class.java.getResourceAsStream("/tuning/defaults.json")
            ?: error("tuning/defaults.json is missing from the build")
        val root = JSONObject(stream.use { it.readBytes().toString(Charsets.UTF_8) })
        areas = root.getJSONArray("areas").objects().map { Area(it.getString("id"), it.getString("label"), it.optString("about")) }
        specs = root.getJSONArray("settings").objects().map { o ->
            val kind = when (o.getString("type")) { "number" -> Kind.NUMBER; "whole" -> Kind.WHOLE; else -> Kind.TEXT }
            val default: Any = when (kind) {
                Kind.NUMBER -> o.getDouble("default").toFloat()
                Kind.WHOLE -> o.getInt("default")
                // long prompts are written as an array of lines, to stay readable in the file
                Kind.TEXT -> o.optJSONArray("default")?.let { a -> (0 until a.length()).joinToString("\n") { a.getString(it) } } ?: o.getString("default")
            }
            Spec(o.getString("id"), o.getString("area"), kind, o.getString("label"), o.getString("help"), default,
                if (kind == Kind.TEXT) 0f else o.getDouble("min").toFloat(),
                if (kind == Kind.TEXT) o.optInt("max", 8000).toFloat() else o.getDouble("max").toFloat(),
                o.optBoolean("rebuild", false))
        }
        byId = specs.associateBy { it.id }
        check(byId.size == specs.size) { "tuning/defaults.json names a setting twice" }
    }

    fun spec(id: String): Spec? = byId[id]

    fun num(id: String): Num = synchronized(lock) { nums.getOrPut(id) { Num(id, value(id, Kind.NUMBER) as Float) } }
    fun whole(id: String): Whole = synchronized(lock) { wholes.getOrPut(id) { Whole(id, value(id, Kind.WHOLE) as Int) } }
    fun text(id: String): Text = synchronized(lock) { texts.getOrPut(id) { Text(id, value(id, Kind.TEXT) as String) } }

    private fun value(id: String, kind: Kind): Any {
        val spec = byId[id] ?: error("tuning/defaults.json has no setting \"$id\"")
        check(spec.kind == kind) { "\"$id\" is a ${spec.kind} in tuning/defaults.json, read as a $kind" }
        return overlay[id] ?: spec.default
    }

    /** The value [id] has now: the profile's, or the built-in one. */
    fun current(id: String): Any? = synchronized(lock) { byId[id]?.let { overlay[id] ?: it.default } }

    /** Only what differs from the built-in values. */
    fun overrides(): Map<String, Any> = synchronized(lock) { overlay }

    /**
     * Lays [values] over the built-in ones (replacing whatever was laid before). Unknown names and
     * values of the wrong type are dropped, numbers are held to their limits, and a value equal to
     * the built-in one isn't kept. Returns what was kept.
     */
    fun apply(values: Map<String, Any?>): Map<String, Any> {
        val clean = clean(values)
        val rebuild: Boolean
        val changed: Boolean
        synchronized(lock) {
            val touched = (overlay.keys + clean.keys).filter { overlay[it] != clean[it] }
            changed = touched.isNotEmpty()
            rebuild = touched.any { byId[it]?.rebuild == true }
            overlay = clean
            for (id in touched) {
                val v = clean[id] ?: byId.getValue(id).default
                nums[id]?.v = v as Float
                wholes[id]?.v = v as Int
                texts[id]?.v = v as String
            }
        }
        if (changed) for (l in listeners) l.onTuningChanged(rebuild)
        return clean
    }

    /** [values] as [apply] would keep them, without applying. */
    fun clean(values: Map<String, Any?>): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        for ((id, raw) in values) {
            val spec = byId[id] ?: continue
            val v = spec.coerce(raw) ?: continue
            if (!same(v, spec.default)) out[id] = v
        }
        return out
    }

    fun same(a: Any?, b: Any?): Boolean =
        if (a is Float && b is Float) Math.abs(a - b) < 1e-6f else a == b

    fun addListener(l: Listener) { listeners.addIfAbsent(l) }
    fun removeListener(l: Listener) { listeners.remove(l) }

    /** A number the way people read it: no trailing zeros, at most three decimals. */
    fun show(v: Any?): String = when (v) {
        is Float -> java.math.BigDecimal(v.toString()).setScale(3, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        null -> ""
        else -> v.toString()
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
}

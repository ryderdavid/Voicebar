package com.ryderdavid.voicebar

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.sin

/**
 * voicebar-h1rk: the textured touch of Material 3 Expressive. Where a finger lands on a key or a
 * bar button, a soft wash spreads from the touch point with a ring of fine sparkles riding its
 * edge; it holds while the finger's down and fades when it lifts. Drawn inside the control's own
 * shape, in its ink color. Pure drawing: the owner calls [touch] on a press and [draw] each frame.
 */
class TouchTexture(private val invalidate: () -> Unit) {
    private class Burst(val key: Any, val x: Float, val y: Float, val reach: Float, val at: Long, val seed: Int) { var releasedAt = 0L; var ripple: Any? = null }

    /** The system ripple's shaders, kept for the next touch (Android 13+; null entries never go in). */
    private val spare = ArrayList<Any>()
    /** False once the shader couldn't be made here: the drawn sparkles stand in from then on. */
    private var shaderWorks = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU

    var enabled = true
    private val bursts = ArrayList<Burst>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private var seeds = 1

    /** A finger landed on [key] at ([x], [y]); [reach] is how far the wash has to spread to cover it. */
    fun touch(key: Any, x: Float, y: Float, reach: Float, now: Long) {
        if (!enabled) return
        if (bursts.size >= MAX_BURSTS) bursts.removeAt(0)
        seeds = seeds * 1103515245 + 12345
        bursts += Burst(key, x, y, reach, now, seeds)
        invalidate()
    }

    fun clear() { for (b in bursts) b.ripple?.let { spare += it }; bursts.clear() }

    /** Whether anything's still spreading or fading (for a test). */
    val active get() = bursts.isNotEmpty()

    /**
     * [key]'s texture inside [bounds] rounded by [radii] (eight corner radii, or null for [radius]
     * all round), in [ink]; [held] while the finger's still on it. [d] is the screen's density.
     */
    fun draw(canvas: Canvas, key: Any, bounds: RectF, radius: Float, radii: FloatArray?, ink: Int, held: Boolean, now: Long, d: Float, alpha: Float = 1f) {
        if (bursts.isEmpty()) return
        var clipped = false
        var saved = 0
        val it = bursts.iterator()
        while (it.hasNext()) {
            val b = it.next()
            if (b.key != key) continue
            val age = (now - b.at).toFloat()
            if (!held && b.releasedAt == 0L) b.releasedAt = now
            // Android 13+, on a hardware canvas: the system's own ripple shader (RippleSparkle), so a touch
            // looks as it does in Google's apps. Elsewhere, the drawn wash and sparkles below.
            if (shaderWorks && canvas.isHardwareAccelerated && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                val ripple = (b.ripple ?: (spare.removeLastOrNull() ?: runCatching { RippleSparkle() }.getOrNull())?.also { b.ripple = it }) as RippleSparkle?
                if (ripple == null) { shaderWorks = false; AppLog.log("touch", "the system ripple shader couldn't be made here: drawing sparkles instead") }
                else {
                    val since = if (b.releasedAt == 0L) -1f else (now - b.releasedAt).toFloat()
                    val live = age <= MAX_MS && ripple.set(b.x, b.y, bounds.centerX(), bounds.centerY(), bounds.width(), bounds.height(),
                        hypot(bounds.width() / 2f, bounds.height() / 2f), withAlpha(ink, RIPPLE * alpha), withAlpha(RippleSparkle.SPARKLE, alpha),
                        age, since, (b.seed ushr 8 and 0x3fff).toFloat())
                    if (!live) { spare += ripple; it.remove(); continue }
                    if (!clipped) {
                        saved = canvas.save()
                        clip.rewind()
                        if (radii != null) clip.addRoundRect(bounds, radii, Path.Direction.CW) else clip.addRoundRect(bounds, radius, radius, Path.Direction.CW)
                        canvas.clipPath(clip)
                        clipped = true
                    }
                    paint.color = Color.WHITE
                    paint.shader = ripple.shader
                    canvas.drawRect(bounds, paint)
                    paint.shader = null
                    continue
                }
            }
            // a press held for a long time settles to the wash alone
            val fade = if (b.releasedAt == 0L) 1f else 1f - ((now - b.releasedAt) / FADE_MS).coerceIn(0f, 1f)
            if (fade <= 0f || age > MAX_MS) { it.remove(); continue }
            if (!clipped) {
                saved = canvas.save()
                clip.rewind()
                if (radii != null) clip.addRoundRect(bounds, radii, Path.Direction.CW) else clip.addRoundRect(bounds, radius, radius, Path.Direction.CW)
                canvas.clipPath(clip)
                clipped = true
            }
            // spreads fast, then eases to its reach (the spatial spring's shape, without the overshoot)
            val grow = 1f - exp(-age / SPREAD_MS)
            val r = b.reach * (0.18f + 0.82f * grow)
            val a = alpha * fade
            paint.color = withAlpha(ink, WASH * a * (0.55f + 0.45f * grow))
            canvas.drawCircle(b.x, b.y, r, paint)
            // the sparkles: fine dots scattered over the control. Each lights as the wash's edge
            // passes it, twinkles at its own pace, and dies away, so a glittering ring rides outward
            val dots = (bounds.width() * bounds.height() / (d * d) / DP2_PER_DOT).toInt().coerceIn(MIN_DOTS, MAX_DOTS)
            var h = b.seed
            for (i in 0 until dots) {
                h = h * 1664525 + 1013904223
                val px = bounds.left + bounds.width() * ((h ushr 8 and 0xffff) / 65535f)
                h = h * 1664525 + 1013904223
                val py = bounds.top + bounds.height() * ((h ushr 8 and 0xffff) / 65535f)
                h = h * 1664525 + 1013904223
                val phase = (h ushr 8 and 0xffff) / 65535f * TWO_PI
                val size = d * (0.4f + 0.75f * ((h ushr 24 and 0xff) / 255f))
                // when the edge reaches this dot
                val g = ((hypot(px - b.x, py - b.y) / b.reach - 0.18f) / 0.82f).coerceIn(0f, 0.98f)
                val since = age + SPREAD_MS * ln(1f - g)
                if (since < 0f || since > SPARKLE_MS) continue
                val twinkle = 0.45f + 0.55f * sin(age * 0.022f + phase)
                paint.color = withAlpha(ink, SPARK * a * (1f - since / SPARKLE_MS) * twinkle)
                canvas.drawCircle(px, py, size, paint)
            }
        }
        if (clipped) { canvas.restoreToCount(saved); invalidate() }
    }

    private fun withAlpha(c: Int, a: Float) = Color.argb((Color.alpha(c) * a.coerceIn(0f, 1f)).toInt(), Color.red(c), Color.green(c), Color.blue(c))

    companion object {
        const val MAX_BURSTS = 12
        /** One sparkle for about this much of the control (dp²), within these counts. */
        const val DP2_PER_DOT = 30f
        const val MIN_DOTS = 40
        const val MAX_DOTS = 170
        const val SPREAD_MS = 110f
        const val SPARKLE_MS = 420f
        const val FADE_MS = 260f
        const val MAX_MS = 6_000f
        /** How strong the system ripple's wash is, of the ink (the platform's highlight is about this). */
        const val RIPPLE = 0.2f
        const val WASH = 0.13f
        const val SPARK = 0.9f
        private const val TWO_PI = 6.2831855f
    }
}

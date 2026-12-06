package com.ryderdavid.voicebar

import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.graphics.ColorUtils

/**
 * The one pull handle every panel uses (ABC keyboard, cursor pad, and any later page).
 * Material 3 drag handle: a 32 x 4 dp fully rounded bar in onSurfaceVariant at 0.4 opacity.
 * The touch zone around it is the panel's own; only the drawing is shared here.
 */
object DragHandle {
    const val WIDTH_DP = 32f
    const val HEIGHT_DP = 4f
    const val ALPHA = 0.4f

    /** The bar's color: [ink] (onSurfaceVariant) at the M3 opacity, scaled by the panel's fade [al]. */
    fun color(ink: Int, al: Float): Int =
        ColorUtils.setAlphaComponent(ink, (android.graphics.Color.alpha(ink) * ALPHA * al.coerceIn(0f, 1f)).toInt())

    fun draw(canvas: Canvas, paint: Paint, cx: Float, cy: Float, ink: Int, al: Float, dp: (Float) -> Float) {
        val hw = dp(WIDTH_DP) / 2
        val hh = dp(HEIGHT_DP) / 2
        paint.color = color(ink, al)
        canvas.drawRoundRect(cx - hw, cy - hh, cx + hw, cy + hh, hh, hh, paint)
    }
}

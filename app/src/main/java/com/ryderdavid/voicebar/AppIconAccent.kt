package com.ryderdavid.voicebar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.graphics.ColorUtils

/**
 * Experiment: an app's accent from its launcher icon, which is its brand color in a small flat image.
 * The icon's vivid colors vote by hue, weighted by area and chroma (white and gray count for
 * nothing); the winning hue's average comes back. Null when the icon has no color worth the name
 * (a white-and-gray icon, or none readable), so the screen or the theme decides instead.
 */
object AppIconAccent {
    private val cache = HashMap<String, Int?>()
    private const val SIZE = 96

    fun of(context: Context, pkg: String?): Int? {
        if (pkg.isNullOrEmpty()) return null
        synchronized(cache) { if (cache.containsKey(pkg)) return cache[pkg] }
        val found = runCatching {
            val icon = context.packageManager.getApplicationIcon(pkg)
            val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
            icon.setBounds(0, 0, SIZE, SIZE)
            icon.draw(Canvas(bmp))
            val px = IntArray(SIZE * SIZE).also { bmp.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE) }
            bmp.recycle()
            vote(px)
        }.getOrNull()
        synchronized(cache) { cache[pkg] = found }
        return found
    }

    /** The accent in [pixels] (ARGB), or null; pure so it can be tested without an icon. */
    internal fun vote(pixels: IntArray): Int? {
        val bins = DoubleArray(24); val sumA = DoubleArray(24); val sumB = DoubleArray(24)
        var opaque = 0; var vivid = 0
        val lab = DoubleArray(3)
        for (p in pixels) {
            if ((p ushr 24) < 200) continue
            opaque++
            ColorUtils.colorToLAB(p or 0xFF000000.toInt(), lab)
            val chroma = Math.hypot(lab[1], lab[2])
            if (chroma < 28.0 || lab[0] < 20.0 || lab[0] > 92.0) continue
            vivid++
            val hue = (Math.atan2(lab[2], lab[1]) + 2 * Math.PI) % (2 * Math.PI)
            val bin = (hue / (2 * Math.PI) * 24).toInt().coerceIn(0, 23)
            bins[bin] += chroma; sumA[bin] += lab[1]; sumB[bin] += lab[2]
        }
        // an icon with under a twentieth of its area in color has no accent
        if (opaque == 0 || vivid < opaque * 0.05) return null
        val best = bins.indices.maxByOrNull { bins[it] } ?: return null
        val hue = Math.atan2(sumB[best], sumA[best])
        return ColorUtils.LABToColor(60.0, 50.0 * Math.cos(hue), 50.0 * Math.sin(hue)) or 0xFF000000.toInt()
    }
}

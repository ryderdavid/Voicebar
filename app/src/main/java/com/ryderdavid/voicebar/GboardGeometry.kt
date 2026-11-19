package com.ryderdavid.voicebar

import android.graphics.Rect
import kotlin.math.abs

/** Distinguishes the keyboard body from transient Gboard rows and panels. */
internal object GboardGeometry {
    data class Frame(val touchable: Rect, val holder: Rect?) {
        val body: Rect get() = holder ?: touchable

        /** The docked Resize controls take over touch across the app while the key grid stays below. */
        fun dockedResize(screen: Rect, slop: Int): Boolean = holder != null &&
            body.width() >= screen.width() - 2 * slop && touchable.width() >= screen.width() - slop &&
            touchable.height() >= screen.height() * 4 / 5 && touchable.height() - body.height() >= 12 * slop
    }

    /** The touch region can translate while Gboard still reports the old key positions. */
    fun floatingRegionMoved(before: Rect, now: Rect, screenWidth: Int, slop: Int): Boolean =
        maxOf(before.width(), now.width()) < screenWidth - 2 * slop &&
            abs(before.width() - now.width()) < 2 * slop &&
            abs(before.height() - now.height()) < 2 * slop &&
            (shifted(before.left, before.right, now.left, now.right, slop) ||
                shifted(before.top, before.bottom, now.top, now.bottom, slop))

    fun moved(before: Frame, now: Frame, screenWidth: Int, slop: Int): Boolean {
        // Compare like with like if either tree is temporarily incomplete.
        val bothHolders = before.holder != null && now.holder != null
        val a = if (bothHolders) before.body else before.touchable
        val b = if (bothHolders) now.body else now.touchable
        val floating = minOf(a.width(), b.width()) < screenWidth - 2 * slop
        if (abs(a.width() - b.width()) >= slop || shifted(a.left, a.right, b.left, b.right, slop)) return true
        if (floating) return shifted(a.top, a.bottom, b.top, b.bottom, slop)
        return bothHolders && abs(a.height() - b.height()) >= slop &&
            abs(before.touchable.height() - now.touchable.height()) >= slop
    }

    private fun shifted(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int, slop: Int): Boolean {
        val start = newStart - oldStart
        val end = newEnd - oldEnd
        return (start >= slop && end >= slop) || (start <= -slop && end <= -slop)
    }
}

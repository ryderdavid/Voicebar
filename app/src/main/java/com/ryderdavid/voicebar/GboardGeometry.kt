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

    /**
     * Whether a button placed early, while Gboard may still have been sliding in, is in the wrong
     * place now. A row that only swapped its toolbar for suggestions moves an inferred spot but not
     * the keyboard, so it doesn't count; Gboard's own mic turning up elsewhere does.
     */
    fun placedWrong(bodyThen: Rect, spotThen: Rect?, bodyNow: Rect, spotNow: Rect?, nativeNow: Boolean, tolerance: Int): Boolean {
        val bodyMoved = !near(bodyThen, bodyNow, tolerance)
        if (spotThen == null) return spotNow != null || bodyMoved
        if (spotNow == null || near(spotThen, spotNow, tolerance)) return false
        return nativeNow || bodyMoved
    }

    fun near(a: Rect, b: Rect, tolerance: Int): Boolean =
        abs(a.left - b.left) <= tolerance && abs(a.top - b.top) <= tolerance &&
            abs(a.right - b.right) <= tolerance && abs(a.bottom - b.bottom) <= tolerance

    private fun shifted(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int, slop: Int): Boolean {
        val start = newStart - oldStart
        val end = newEnd - oldEnd
        return (start >= slop && end >= slop) || (start <= -slop && end <= -slop)
    }
}

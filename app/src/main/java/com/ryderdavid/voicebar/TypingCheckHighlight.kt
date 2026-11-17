package com.ryderdavid.voicebar

import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection

/** Temporary composing decoration. Never changes characters or selection, including when cleared. */
class TypingCheckHighlight {
    private var owner: InputConnection? = null
    val active get() = owner != null
    fun clear() {
        val previous = owner
        owner = null
        previous?.finishComposingText()
    }
    fun show(ic: InputConnection, before: String, cursor: Int, ranges: List<IntRange>, corrected: Boolean): Boolean {
        clear()
        if (cursor < before.length || before.isEmpty() || ranges.isEmpty()) return false
        val extracted = ic.getExtractedText(ExtractedTextRequest().apply { flags = InputConnection.GET_TEXT_WITH_STYLES }, 0) ?: return false
        val contents = extracted.text ?: return false
        val end = extracted.selectionEnd
        if (extracted.selectionStart != end || extracted.startOffset + end != cursor ||
            end !in before.length..contents.length || contents.subSequence(end - before.length, end).toString() != before) return false
        // Android marks copied styles as composing and would remove them on clear. In a rich
        // text span, abstain from decoration rather than damaging the app's formatting.
        if (contents is Spanned && contents.getSpans(end - before.length, end, android.text.style.CharacterStyle::class.java).isNotEmpty()) return false
        val marked = SpannableString(contents.subSequence(end - before.length, end))
        for (range in ranges) {
            val start = range.first.coerceIn(0, marked.length)
            val stop = (range.last + 1).coerceIn(start, marked.length)
            if (start < stop) marked.setSpan(BackgroundColorSpan(if (corrected) CORRECTED else CHECKING), start, stop, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        ic.beginBatchEdit()
        try {
            if (!ic.setComposingRegion(cursor - before.length, cursor)) return false
            owner = ic
            if (!ic.setComposingText(marked, 1)) { clear(); return false }
        } finally { ic.endBatchEdit() }
        return true
    }
    companion object {
        const val CHECKING = 0x223F8CFF
        const val CORRECTED = 0x8846B8FF.toInt()
    }
}

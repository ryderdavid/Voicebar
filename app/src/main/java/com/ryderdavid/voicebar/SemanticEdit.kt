package com.ryderdavid.voicebar

import android.view.inputmethod.InputConnection
import com.ryderdavid.voicebar.voice.NextWordCheck
import com.ryderdavid.voicebar.voice.WordSuggester

/** An editor transaction shared by the IME and the isolated native Android input-flow check. */
object SemanticEdit {
    data class Change(val was: String, val now: String, val after: String, val left: String, val contextKey: String? = null)

    /**
     * Exact snapshot match: no delayed edit against text the user has since changed. A plural that is
     * a word ([known]) is never made possessive ("years" to "year's"): that word is left as it was.
     */
    fun applyContext(ic: InputConnection, proposal: com.ryderdavid.voicebar.voice.ContextTypingCheck.Proposal,
                     known: (String) -> Boolean = { true }): Change? {
        val t = proposal.target
        val replacement = WordSuggester.keepPlurals(t.word, proposal.replacement, known)
        if (replacement == t.word) return null
        if (!ic.getSelectedText(0).isNullOrEmpty() || ic.getTextBeforeCursor(t.before.length, 0)?.toString() != t.before) return null
        val old = t.word + t.after
        ic.beginBatchEdit()
        try {
            if (!ic.deleteSurroundingText(old.length, 0)) return null
            if (!ic.commitText(replacement + t.after, 1)) {
                ic.commitText(old, 1)
                return null
            }
        } finally { ic.endBatchEdit() }
        return Change(t.word, replacement, t.after, t.left, t.checkKey)
    }

    /** Replace the exact text immediately before a collapsed cursor. Restore it on a rejected commit. */
    fun replaceTail(ic: InputConnection, expected: String, replacement: String): Boolean {
        if (expected.isEmpty() || !ic.getSelectedText(0).isNullOrEmpty() ||
            ic.getTextBeforeCursor(expected.length, 0)?.toString() != expected) return false
        ic.beginBatchEdit()
        try {
            if (!ic.deleteSurroundingText(expected.length, 0)) return false
            if (ic.commitText(replacement, 1)) return true
            ic.commitText(expected, 1)
            return false
        } finally { ic.endBatchEdit() }
    }

    fun apply(ic: InputConnection, p: NextWordCheck.Pending, next: String, winner: String, known: (String) -> Boolean = { true }): Change? {
        if (WordSuggester.pluralMadePossessive(p.word, winner) && known(p.word)) return null
        val expected = p.expected(next)
        val now = ic.getTextBeforeCursor(expected.length + if (p.sentenceStart) 80 else 3, 0)?.toString() ?: return null
        val trailing = NextWordCheck.trailing(now, expected, followingWords = p.sentenceStart) ?: return null
        val after = " $next$trailing"
        val word = WordSuggester.caseLike(p.word, winner)
        if (!com.ryderdavid.voicebar.voice.SentenceIntent.preserves(p.left + p.word + after, p.left + word + after)) return null
        ic.beginBatchEdit()
        try {
            if (!ic.deleteSurroundingText(p.word.length + after.length, 0)) return null
            if (!ic.commitText(word + after, 1)) {
                ic.commitText(p.word + after, 1)
                return null
            }
        } finally { ic.endBatchEdit() }
        return Change(p.word, word, after, p.left)
    }

    fun undo(ic: InputConnection, change: Change): Boolean {
        if (!ic.getSelectedText(0).isNullOrEmpty() ||
            ic.getTextBeforeCursor(change.now.length + change.after.length, 0)?.toString() != change.now + change.after) return false
        ic.beginBatchEdit()
        try {
            if (!ic.deleteSurroundingText(change.now.length + change.after.length, 0)) return false
            if (!ic.commitText(change.was + change.after, 1)) {
                ic.commitText(change.now + change.after, 1)
                return false
            }
        } finally { ic.endBatchEdit() }
        return true
    }
}

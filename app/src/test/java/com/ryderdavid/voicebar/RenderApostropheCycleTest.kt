package com.ryderdavid.voicebar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.Test

/**
 * Not a check: renders Voicebar's keyboard mid-swipe (the comma as the apostrophe, lit once swiped
 * through) and with a word entered (⋮ as the cycle key) into app/build/previews/apostrophe/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderApostropheCycleTest {
    private val s = 3f

    private fun keyboard(): PopKeys = PopKeys(object : PopKeys.Host {
        override fun dp(v: Float) = v * s
        override fun post(r: Runnable, delayMs: Long) {}
        override fun cancel(r: Runnable) {}
        override fun invalidate() {}
        override fun haptic(type: Int) {}
        override fun type(text: String) {}
        override fun key(key: Bar.Key, repeat: Boolean) {}
        override fun suggest(word: String) {}
        override fun close() {}
        override fun menu(anchor: RectF) {}
        override fun gboard() {}
        override fun string(res: Int): String = ApplicationProvider.getApplicationContext<android.content.Context>().getString(res)
        override fun emoji() = emojiSet
        override fun emojiMemory() = memory
    }).also { it.layout(RectF(0f, 0f, 411 * s, 280 * s)) }

    private val emojiSet by lazy { EmojiSet.parse(File("src/main/assets/emoji/emoji.tsv").readLines().asSequence()) }
    private val memory = EmojiMemory({ k -> if (k == EmojiMemory.RECENT) "😂\n👍\n❤️\n🙏\n😅\n🔥\n👀\n🎉" else null }, { _, _ -> })

    private fun shot(keys: PopKeys, name: String) {
        val source = Palette(ApplicationProvider.getApplicationContext())
        val bmp = Bitmap.createBitmap((411 * s).toInt(), (280 * s).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(PopKeys(keysHostStub()).cardColor(source))
        keys.draw(c, source, 1f)
        val out = File("build/previews/apostrophe").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun keysHostStub() = object : PopKeys.Host {
        override fun dp(v: Float) = v
        override fun post(r: Runnable, delayMs: Long) {}
        override fun cancel(r: Runnable) {}
        override fun invalidate() {}
        override fun haptic(type: Int) {}
        override fun type(text: String) {}
        override fun key(key: Bar.Key, repeat: Boolean) {}
        override fun suggest(word: String) {}
        override fun close() {}
        override fun menu(anchor: RectF) {}
        override fun gboard() {}
    }

    /** Down on [word]'s first letter and through the rest (' is the comma), still held. */
    private fun swipeHeld(keys: PopKeys, word: String) {
        val pts = word.map { ch -> keys.testKey(if (ch == '\'') "," else ch.toString())!!.let { it.centerX() to it.centerY() } }
        keys.down(0, pts[0].first, pts[0].second)
        var t = 1000L
        for ((a, b) in pts.zipWithNext()) for (i in 1..6) { t += 16; keys.move(0, a.first + (b.first - a.first) * i / 6, a.second + (b.second - a.second) * i / 6, t) }
    }

    @Test fun midSwipe() {
        val keys = keyboard()
        swipeHeld(keys, "don")
        shot(keys, "1-swiping")
        val keys2 = keyboard()
        swipeHeld(keys2, "don'")
        shot(keys2, "2-through-apostrophe")
    }

    @org.robolectric.annotation.Config(qualifiers = "night")
    @Test fun midSwipeDark() {
        val keys = keyboard()
        swipeHeld(keys, "don")
        shot(keys, "4-swiping-dark")
        val keys2 = keyboard()
        swipeHeld(keys2, "don'")
        shot(keys2, "5-through-apostrophe-dark")
    }

    private fun cursorPad(name: String) {
        val keys = keyboard()
        val sp = keys.testKind(PopKeys.Kind.SPACE)!!
        // the pad waits on a real hold; here, the hold fires through the test hook
        keys.down(0, sp.centerX(), sp.centerY())
        keys.testHoldNow(0)
        keys.move(0, sp.centerX() + 30 * s, sp.centerY() - 20 * s)
        shot(keys, name)
    }

    @Test fun cursorPadLight() = cursorPad("6-cursor-pad")

    @org.robolectric.annotation.Config(qualifiers = "night")
    @Test fun cursorPadDark() = cursorPad("7-cursor-pad-dark")

    @Test fun emojiPanel() {
        val keys = keyboard()
        val c = keys.testKey(",")!!
        keys.down(0, c.centerX(), c.centerY()); keys.testHoldNow(0); keys.move(0, c.centerX() - 30 * s, c.centerY()); keys.up(0, c.centerX() - 30 * s, c.centerY())
        shot(keys, "8-emoji")
    }

    private fun shortcuts(name: String) {
        val keys = keyboard()
        keys.showStripChoices(QuickKey.DEFAULT.map { StripChoice(it.pref, "", 0, 0, 0, 0, 0, StripChoice.Role.QUICK) })
        shot(keys, name)
    }

    @Test fun emptyFieldShortcuts() = shortcuts("9-shortcuts")

    @org.robolectric.annotation.Config(qualifiers = "night")
    @Test fun emptyFieldShortcutsDark() = shortcuts("10-shortcuts-dark")

    @Test fun emojiSearch() {
        val keys = keyboard()
        val c = keys.testKey(",")!!
        keys.down(0, c.centerX(), c.centerY()); keys.testHoldNow(0); keys.move(0, c.centerX() - 30 * s, c.centerY()); keys.up(0, c.centerX() - 30 * s, c.centerY())
        shot(keys, "11-emoji-with-search")
        val bar = keys.testEmojiSearch()
        keys.down(0, bar.centerX(), bar.centerY()); keys.up(0, bar.centerX(), bar.centerY())
        for (ch in "heart") keys.testKey(ch.toString())!!.let { keys.down(0, it.centerX(), it.centerY()); keys.up(0, it.centerX(), it.centerY()) }
        shot(keys, "12-emoji-searching")
    }

    @Test fun cornerHints() = shot(keyboard(), "13-corner-hints")

    @org.robolectric.annotation.Config(qualifiers = "night")
    @Test fun cornerHintsDark() = shot(keyboard(), "14-corner-hints-dark")

    @Test fun cornerHintsInCapitals() {
        shot(keyboard().apply { autoCap = true }, "15-corner-hints-capitals")
        shot(keyboard().apply { autoCap = true; numberRow = true }, "16-corner-hints-capitals-number-row")
    }

    /** The comma held: as it opens (the menu lit), slid left to the smiley, and with Cycle on the right. */
    @Test fun commaHold() {
        fun held(cycle: Boolean, dx: Float = 0f, dy: Float = 0f, name: String) {
            val keys = keyboard()
            if (cycle) { keys.suggestions = listOf("well", "wall", "will"); keys.cycleReady = true }
            val comma = keys.testKey(",")!!
            keys.down(0, comma.centerX(), comma.centerY())
            keys.testHoldNow(0)
            if (dx != 0f || dy != 0f) keys.move(0, comma.centerX() + dx, comma.centerY() + dy)
            shot(keys, name)
        }
        held(false, name = "4-comma-hold")
        held(false, dx = -30 * s, name = "5-comma-hold-emoji")
        held(true, name = "6-comma-hold-cycle")
        held(true, dy = -40 * s, name = "7-comma-hold-issue")
    }

    @Test fun cycleKey() {
        val keys = keyboard()
        keys.suggestions = listOf("well", "wall", "will")
        keys.cycleReady = true
        val comma = keys.testKey(",")!!
        keys.down(0, comma.centerX(), comma.centerY())
        keys.testHoldNow(0)
        shot(keys, "3-cycle-key")
    }
}

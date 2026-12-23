package com.ryderdavid.voicebar

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ComponentName
import com.ryderdavid.voicebar.voice.CorrectionWatch
import com.ryderdavid.voicebar.voice.ScreenContext
import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.RegionIterator
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.animation.PathInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * ABC on the voice bar hands the field to Gboard. While Gboard is
 * up, this service draws a way back to Bubble Keyboard on top of it, in one of three styles
 * (Settings ▸ Look ▸ Way back from Gboard):
 *
 *  - **Bar** ([Prefs.GBOARD_RETURN_BAR]): a full-width strip fused to Gboard's top edge in Gboard's
 *    own background color (sampled from the screen), rounded top corners, no shadow, with a tonal
 *    "Tap to return" pill. It reads as a taller Gboard.
 *  - **Voice key** ([Prefs.GBOARD_RETURN_MIC_KEY]): a mic button in the spot of Gboard's voice key.
 *    With Gboard's voice key on, it covers that key and takes its taps; with the voice key turned off
 *    in Gboard, it sits at the right end of Gboard's top row, mirroring the ⊞ button, whether the row
 *    shows the toolbar or suggestions. A move or resize of the keyboard itself takes a new anchor
 *    after it settles. If the keyboard layout can't be read, the bubble stands in.
 *  - **Bubble** ([Prefs.GBOARD_RETURN_BUBBLE]): the draggable mic bubble floating above Gboard.
 *
 * Tapping any of them switches back (Android 11+, via the accessibility keyboard controller).
 * It reads only Gboard's window: its position, its key layout, and its background color.
 */
class GboardButtonService : AccessibilityService() {

    private var wm: WindowManager? = null
    private val main = Handler(Looper.getMainLooper())
    private val imeBounds = Rect()
    private var imeWindowId = -1

    private var bubble: MicBubble? = null
    private var bar: ReturnBar? = null
    private var slot: MicSlot? = null
    /** Captured when the keyboard settles; changing toolbar contents keeps this anchor. */
    private var initialMicSpot: Rect? = null
    private data class MicPlacement(val bounds: Rect, val nativeMic: Boolean)
    private data class MicObservation(val geometry: GboardGeometry.Frame, val placement: MicPlacement?)
    private var nativeOrigin = false
    private var micAnchored = false
    private var settledKeyboard: GboardGeometry.Frame? = null
    private var movingKeyboard = false
    private var movingRegion: Rect? = null
    private var lastRegionChange = 0L
    private var retiringMicReturn: View? = null
    private var appearanceStart = -1L
    private var appearanceGeneration = 0L
    private var observation: MicObservation? = null
    private var observedAt = 0L
    private var settlingCallback: Runnable? = null
    private var displayGeometry: String? = null

    private fun geometryKey(): String {
        val c = resources.configuration
        val m = resources.displayMetrics
        return "${c.orientation}/${m.widthPixels}/${m.heightPixels}/${c.densityDpi}"
    }

    /** Dedicated timer: color/content refreshes cannot postpone the settling gate. */
    private fun observeLater(delay: Long) {
        if (settlingCallback != null) return
        val generation = appearanceGeneration
        val callback = Runnable {
            settlingCallback = null
            if (generation == appearanceGeneration) update(fromSettling = true)
        }
        settlingCallback = callback
        main.postDelayed(callback, delay)
    }

    private fun stable(a: Rect, b: Rect): Boolean = GboardGeometry.near(a, b, dp(1f).toInt().coerceAtLeast(1))

    /** The button's position has been checked again since Gboard finished sliding in. */
    private var placementChecked = false

    private fun settleMic(ime: AccessibilityWindowInfo, fromSettling: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (appearanceStart < 0L) { appearanceStart = now; displayGeometry = geometryKey() }
        val age = now - appearanceStart
        if (!movingKeyboard && age < MIC_HOLD_MS) { observeLater(MIC_HOLD_MS - age); return }
        val display = Rect(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        val slop = dp(4f).toInt().coerceAtLeast(1)
        val touchable = keyboardRegion(ime)
        val baseline = settledKeyboard
        if (baseline != null && GboardGeometry.Frame(touchable, baseline.holder).dockedResize(display, slop)) {
            if (micAnchored) beginKeyboardMove(touchable, now)
            movingRegion = null
            return
        }
        // Retire the old overlay before querying Gboard's moving accessibility tree. The
        // scrollable view hierarchy and its reported touch region can update on different frames.
        if (micAnchored && baseline != null && display.contains(touchable) &&
            GboardGeometry.floatingRegionMoved(baseline.touchable, touchable, display.width(), slop)) {
            beginKeyboardMove(touchable, now)
            observeLater(MIC_STABLE_MS)
            return
        }
        // Queries into the moving IME can block the UI thread and freeze the exit animation.
        // Observe its window region first; only read the keys after it holds still.
        if (movingKeyboard) {
            val previous = movingRegion
            if (previous == null || !stable(previous, touchable)) {
                movingRegion = touchable
                lastRegionChange = now
                observation = null
            }
            val remaining = MIC_MOVE_SETTLE_MS - (now - lastRegionChange)
            if (remaining > 0) { observeLater(min(remaining, MIC_STABLE_MS)); return }
        }
        val nodes = runCatching { ime.root?.let(::flatten) }.getOrNull().orEmpty()
        val holder = nodes.firstOrNull { it.viewIdResourceName == "${Prefs.GBOARD_PACKAGE}:id/keyboard_holder" }
        val geometry = GboardGeometry.Frame(touchable, holderBounds(holder, refresh = movingKeyboard))
        val bounds = geometry.body
        val resizingDocked = geometry.dockedResize(display, slop)
        val validBounds = !bounds.isEmpty && display.contains(bounds)
        val moved = validBounds && baseline != null && GboardGeometry.moved(baseline, geometry, display.width(), slop)
        if (micAnchored && (resizingDocked || moved)) {
            beginKeyboardMove(touchable, now)
            observeLater(MIC_STABLE_MS)
            return
        }
        if (resizingDocked) { observation = null; return }
        if (micAnchored) {
            val anchoredBounds = baseline?.body ?: bounds
            if (!placementChecked && validBounds) {
                val spot = micKeySpot(nodes, bounds)
                if (GboardGeometry.placedWrong(anchoredBounds, initialMicSpot, bounds, spot?.bounds, spot?.nativeMic == true, slop)) {
                    micAnchored = false
                    settledKeyboard = null
                    observation = null
                    retireMicReturn()
                    observeLater(MIC_STABLE_MS)
                    return
                }
                if (age >= MIC_CHECK_MS) placementChecked = true else observeLater(MIC_CHECK_MS - age)
            }
            // Floating resize handles briefly claim the whole screen. Once the regular touch
            // region returns at the same position, use it for detection on the next drag.
            if (baseline?.holder != null && anchoredBounds.width() < display.width() - 2 * slop &&
                stable(anchoredBounds, bounds) && abs(touchable.top - bounds.top) < slop &&
                abs(touchable.width() - bounds.width()) < slop) {
                settledKeyboard = baseline.copy(touchable = touchable)
            }
            initialMicSpot?.let { showSlot(it, nativeOrigin) } ?: run {
                if (bubble == null) { showBubble(); placeBubble(anchoredBounds) }
            }
            return
        }
        val placement = if (movingKeyboard && !moved && baseline != null && stable(baseline.body, bounds)) {
            initialMicSpot?.let { MicPlacement(it, nativeOrigin) }
        } else micKeySpot(nodes, bounds)
        val valid = validBounds && (placement == null || bounds.contains(placement.bounds) && !placement.bounds.isEmpty)
        val old = observation
        val sameSpot = old != null && when {
            old.placement == null && placement == null -> true
            old.placement != null && placement != null -> old.placement.nativeMic == placement.nativeMic && stable(old.placement.bounds, placement.bounds)
            else -> false
        }
        val sameGeometry = old != null && stable(old.geometry.body, bounds) &&
            (!movingKeyboard || stable(old.geometry.touchable, geometry.touchable))
        // no key to sit on may only mean the keys aren't listed yet: the bubble waits longer
        val ready = placement != null || movingKeyboard || age >= MIC_BUBBLE_HOLD_MS
        if (valid && ready && sameGeometry && sameSpot && now - observedAt >= MIC_STABLE_MS) {
            micAnchored = true
            movingKeyboard = false
            movingRegion = null
            settledKeyboard = geometry
            initialMicSpot = placement?.bounds?.let(::Rect)
            nativeOrigin = placement?.nativeMic == true
            settlingCallback?.let(main::removeCallbacks); settlingCallback = null
            placementChecked = age >= MIC_CHECK_MS
            if (!placementChecked) observeLater(MIC_CHECK_MS - age)
            if (placement != null) showSlot(placement.bounds, placement.nativeMic)
            else { showBubble(); placeBubble(bounds) }
            return
        }
        if (!valid) observation = null
        else if (!sameGeometry || !sameSpot) {
            observation = MicObservation(geometry, placement)
            observedAt = now
        }
        // After the initial bounded attempt only a relevant event starts another observation pair.
        if (movingKeyboard && valid || age < MIC_POLL_LIMIT_MS || !fromSettling && valid && (!sameGeometry || !sameSpot))
            observeLater(MIC_STABLE_MS)
    }

    private fun beginKeyboardMove(touchable: Rect, now: Long) {
        micAnchored = false
        movingKeyboard = true
        movingRegion = touchable
        lastRegionChange = now
        observation = null
        retireMicReturn()
    }

    /** Gboard's background, read off the screen; null until the first sample (or if it fails). */
    private var gboardSurface: Int? = null
    private var sampledFor = Rect()
    private var lastSample = 0L

    private var refreshPending = false
    private val refresh = Runnable { refreshPending = false; update() }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.GBOARD_RETURN) main.post { hideAll(); update() }
    }

    /** Gboard is the keyboard Android would show: kept up to date, so window changes don't each read Settings. */
    private var gboardCurrent = false
    private val imeObserver = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) { gboardCurrent = readGboardCurrent(); schedule(0) }
    }

    override fun onServiceConnected() {
        AppFont.init(this)
        super.onServiceConnected()
        running = this
        // remembered, so the keyboard can tell when Android has switched it off since
        Prefs.get(this).edit().putBoolean(Prefs.WAY_BACK_WAS_ON, true).apply()
        wm = getSystemService(WindowManager::class.java)
        Prefs.get(this).registerOnSharedPreferenceChangeListener(prefsListener)
        gboardCurrent = readGboardCurrent()
        contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, imeObserver)
        update()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                if (Build.VERSION.SDK_INT >= 33 && event.windowId == imeWindowId &&
                    event.windowChanges and AccessibilityEvent.WINDOWS_CHANGE_BOUNDS != 0 &&
                    style() == Prefs.GBOARD_RETURN_MIC_KEY) clearCache()
                schedule(0)
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> schedule(0)
            // the user editing what Voicebar typed (in Gboard): pass the field's text along to learn from
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> if (CorrectionWatch.pending != null && !event.isPassword) {
                val text = runCatching { event.source?.text?.toString() }.getOrNull() ?: event.text.joinToString("")
                CorrectionWatch.seen(event.packageName?.toString(), text)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ->
                if (event.packageName == Prefs.GBOARD_PACKAGE && style() == Prefs.GBOARD_RETURN_MIC_KEY && !refreshPending)
                    schedule(MIC_STABLE_MS)
        }
    }

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Geometry invalidates the anchor; theme-only changes recolor the existing view.
        if (style() != Prefs.GBOARD_RETURN_MIC_KEY || displayGeometry != null && displayGeometry != geometryKey()) hideAll()
        slot?.refreshPalette()
        bubble?.refreshPalette()
        gboardSurface = null
        sampledFor.setEmpty()
        schedule(0)
    }

    override fun onDestroy() {
        if (running === this) running = null
        contentResolver.unregisterContentObserver(imeObserver)
        Prefs.get(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        main.removeCallbacksAndMessages(null)
        hideAll()
        super.onDestroy()
    }

    private fun schedule(delay: Long) {
        main.removeCallbacks(refresh)
        refreshPending = true
        main.postDelayed(refresh, delay)
    }

    private fun style(): String =
        Prefs.get(this).getString(Prefs.GBOARD_RETURN, Prefs.DEFAULT_GBOARD_RETURN) ?: Prefs.DEFAULT_GBOARD_RETURN

    private fun readGboardCurrent(): Boolean =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("${Prefs.GBOARD_PACKAGE}/") == true

    /**
     * The events this service asks Android for, set to what's needed right now. Window changes
     * always (to see Gboard come and go). Only while Gboard is up: its content changes in the
     * voice-key style to observe the key grid, and text changes while corrections are
     * being watched. Asking for every app's content and text changes all the time would wake this
     * process for every animation, scroll and clock tick on screen.
     */
    private fun subscribe(gboardUp: Boolean) {
        var types = AccessibilityEvent.TYPE_WINDOWS_CHANGED or AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val trackGeometry = gboardUp && style() == Prefs.GBOARD_RETURN_MIC_KEY
        if (trackGeometry) types = types or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        if (gboardUp && CorrectionWatch.pending != null) types = types or AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        if (types == subscribed) return
        val info = serviceInfo ?: return
        info.eventTypes = types
        // While Gboard moves it can send bounds events faster than Android's normal coalescing
        // interval. Receive the first change, so the old overlay leaves while the drag is underway.
        info.notificationTimeout = if (trackGeometry) 0L else 50L
        serviceInfo = info
        subscribed = types
    }
    private var subscribed = -1

    /** Show the chosen way back when the setting is on and Gboard's window is on screen; otherwise hide. */
    private fun update(fromSettling: Boolean = false) {
        if (displayGeometry != null && displayGeometry != geometryKey()) hideAll()
        val on = Build.VERSION.SDK_INT >= 30 && gboardCurrent
        val ime = if (on) runCatching { windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } }.getOrNull() else null
        imeWindowId = ime?.id ?: -1
        if (ime != null) ime.getBoundsInScreen(imeBounds)
        val gboardUp = ime != null && imeBounds.height() > 0
        subscribe(gboardUp)
        if (ime == null || !gboardUp) { hideAll(); return }
        // with a physical keyboard, Gboard often shows only its small floating toolbar (which keeps
        // changing size): nothing to sit on, so nothing to add. Its full keyboard still gets the button.
        if (HardKeyboard.attached(resources.configuration) && toolbarOnly(imeBounds)) { hideAll(); return }

        when (style()) {
            Prefs.GBOARD_RETURN_BAR -> {
                hideBubble(); hideSlot()
                sampleSurface()
                showBar()
            }
            Prefs.GBOARD_RETURN_MIC_KEY -> {
                hideBar()
                settleMic(ime, fromSettling)
            }
            else -> {
                hideBar(); hideSlot()
                showBubble(); placeBubble(keyboardRegion(ime))
            }
        }
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    /** Gboard's floating toolbar rather than its keyboard: a short row or a narrow column. */
    private fun toolbarOnly(b: Rect): Boolean =
        b.height() < dp(TOOLBAR_MAX_DP) || b.width() < dp(TOOLBAR_MAX_DP)

    private fun overlayParams(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
    }

    private fun move(v: View, x: Int, y: Int, w: Int, h: Int) {
        val p = v.layoutParams as? WindowManager.LayoutParams ?: return
        if (p.x == x && p.y == y && p.width == w && p.height == h) return
        p.x = x; p.y = y; p.width = w; p.height = h
        runCatching { wm?.updateViewLayout(v, p) }
    }

    private fun add(v: View, x: Int, y: Int, w: Int, h: Int): Boolean {
        val p = overlayParams(w, h).apply { this.x = x; this.y = y }
        return runCatching { wm?.addView(v, p) }.isSuccess
    }

    private fun remove(v: View?) {
        if (v != null) runCatching { wm?.removeViewImmediate(v) }
    }

    private fun hideAll() {
        appearanceGeneration++
        settlingCallback?.let(main::removeCallbacks); settlingCallback = null
        appearanceStart = -1L; observation = null; micAnchored = false; settledKeyboard = null; movingKeyboard = false
        movingRegion = null
        displayGeometry = null; initialMicSpot = null; nativeOrigin = false
        remove(retiringMicReturn); retiringMicReturn = null
        hideBubble(); hideBar(); hideSlot()
    }

    private fun switchBack() {
        if (Build.VERSION.SDK_INT < 30) return
        val id = ComponentName(this, VoicebarService::class.java).flattenToShortString()
        // Bubble Keyboard starts listening as soon as it opens
        GboardReturn.voiceUntil = SystemClock.uptimeMillis() + 3000
        val ok = runCatching { softKeyboardController.switchToInputMethod(id) }.getOrDefault(false)
        if (ok) hideAll()
    }

    /**
     * The text field the keyboard was meant for, focused again: a tap on it, which also brings back
     * its connection to the keyboard. In [pkg]'s windows only: the field with [hint] if there is one,
     * else the focused one, else the lowest on screen (a chat's message box). Never a password field.
     * False when there's none to focus. Blocking IPC, but short.
     */
    fun refocusField(pkg: String?, hint: String?): Boolean = runCatching {
        val fields = ArrayList<AccessibilityNodeInfo>()
        for (w in windows) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val r = w.root ?: continue
            val p = r.packageName?.toString()
            if (p == packageName || (pkg != null && p != pkg)) continue
            flatten(r, cap = 2000).filterTo(fields) { it.isEditable && it.isVisibleToUser && !it.isPassword }
        }
        val bounds = Rect()
        val i = FieldPick.choose(fields.map { it.getBoundsInScreen(bounds); FieldPick.Box(it.hintText?.toString(), it.isFocused, bounds.bottom) }, hint)
        if (i < 0) return@runCatching false
        val target = fields[i]
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        target.performAction(AccessibilityNodeInfo.ACTION_CLICK) || target.isFocused
    }.getOrDefault(false)

    /** The focused text field's text, or null (none, or a password). */
    fun focusedText(): String? = runCatching {
        val n = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return null
        // an empty box reports its hint ("Message…") as its text on some apps
        if (n.isPassword) null else if (android.os.Build.VERSION.SDK_INT >= 26 && n.isShowingHintText) "" else n.text?.toString()
    }.getOrNull()

    /**
     * The site open in the browser being typed into, from its address bar (Chrome and the browsers
     * built on it, Firefox, Samsung Internet): just the host, or null when it can't be read (an
     * editing bar, a browser that hides it). Blocking IPC: call it off the main thread.
     */
    fun siteHost(pkg: String): String? = runCatching {
        val root = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == pkg } ?: return null
        for (id in URL_BAR_IDS) {
            val text = root.findAccessibilityNodeInfosByViewId("$pkg:id/$id").firstOrNull()?.text?.toString()
            hostOf(text)?.let { return it }
        }
        null
    }.getOrNull()

    /**
     * The text on screen in the app being typed into (every app window: split screen counts), in
     * reading order, for dictation context. Never the keyboards, the status bar or overlays, and
     * never password fields. Blocking IPC: call it off the main thread.
     */
    fun screenText(): ScreenContext.Snapshot? = runCatching {
        val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val pieces = ArrayList<ScreenContext.Piece>()
        val r = Rect()
        var budget = SCREEN_NODES
        fun walk(n: AccessibilityNodeInfo) {
            if (budget-- <= 0 || !n.isVisibleToUser) return
            if (!n.isPassword) {
                val text = n.text?.toString()?.trim().orEmpty()
                val label = n.contentDescription?.toString()?.trim().orEmpty()
                val said = text.ifEmpty { label.takeIf { it.length in 2..40 } ?: "" }
                if (said.isNotEmpty() && (!n.isEditable || n.isFocused)) {
                    n.getBoundsInScreen(r)
                    pieces += ScreenContext.Piece(said, r.top, r.left, field = n.isEditable)
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let(::walk)
        }
        // only the app being typed into: other windows (a chat bubble's app behind it, split
        // screen, Voicebar's own settings) would feed the recognizer someone else's words
        val roots = apps.mapNotNull { w -> w.root?.let { w to it } }
            .filter { (_, root) -> root.packageName?.toString() != packageName }
        val target = roots.firstOrNull { (w, _) -> w.isFocused } ?: roots.firstOrNull { (_, root) -> root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) != null }
        (target?.let { listOf(it) } ?: emptyList()).forEach { walk(it.second) }
        val app = target?.second?.packageName?.toString()?.let { pkg ->
            runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault("")
        }.orEmpty()
        ScreenContext.build(pieces, app)
    }.getOrNull()

    /* ---------------------------------------------------------------- send */

    /**
     * Presses the app's own Send button, for fields that don't offer a Send action to keyboards
     * (most chat apps' multi-line message boxes): a clickable control labeled or named "send",
     * the one closest to the focused text field. False when there's none (yet).
     *
     * The search starts at the text field and widens through its parents, so the composer row is
     * looked at first: a long conversation above it can run to more nodes than a whole-window
     * search would ever reach. And it looks in the window holding the text field, which isn't
     * always the "active" one (a chat bubble or pop-up over another app).
     */
    fun clickSend(): Boolean {
        val (root, focus) = typingWindow() ?: return false
        val anchor = Rect().also { r -> focus?.getBoundsInScreen(r) }
        val seen = HashSet<AccessibilityNodeInfo>()
        var scope: AccessibilityNodeInfo? = focus?.parent
        repeat(6) {
            val sc = scope ?: return@repeat
            pressNearest(sendButtons(flatten(sc, cap = 400), seen), anchor)?.let { return it }
            scope = sc.parent
        }
        return pressNearest(sendButtons(flatten(root, cap = 4000), seen), anchor) ?: false
    }

    /** The app window with the focused text field in it (and that field), or the active window. */
    private fun typingWindow(): Pair<AccessibilityNodeInfo, AccessibilityNodeInfo?>? = runCatching {
        for (w in windows) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val r = w.root ?: continue
            if (r.packageName?.toString() == packageName) continue
            val f = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (f != null) return@runCatching r to f
        }
        val r = rootInActiveWindow ?: return@runCatching null
        r.refresh()
        r to r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
    }.getOrNull()

    private fun sendButtons(nodes: List<AccessibilityNodeInfo>, seen: MutableSet<AccessibilityNodeInfo>): List<AccessibilityNodeInfo> =
        nodes.filter { n ->
            if (!seen.add(n) || !n.isVisibleToUser || !n.isEnabled) return@filter false
            val label = listOfNotNull(n.contentDescription, n.text).joinToString(" ")
            val id = n.viewIdResourceName?.substringAfter(":id/") ?: ""
            (SEND_LABEL.containsMatchIn(label) && label.length <= 40) || SEND_ID.containsMatchIn(id)
        }.mapNotNull { n -> clickableSelfOrParent(n)?.takeIf { it.isEnabled } }.distinct()

    /** Clicks the candidate nearest [anchor]; null when there are none. */
    private fun pressNearest(candidates: List<AccessibilityNodeInfo>, anchor: Rect): Boolean? {
        if (candidates.isEmpty()) return null
        val b = Rect()
        val best = candidates.minBy { n ->
            n.getBoundsInScreen(b)
            if (anchor.isEmpty) 0.0 else Math.hypot((b.exactCenterX() - anchor.exactCenterX()).toDouble(), (b.exactCenterY() - anchor.exactCenterY()).toDouble())
        }
        return best.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun clickableSelfOrParent(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = n
        repeat(4) {
            val c = cur ?: return null
            if (c.isClickable) return c
            cur = c.parent
        }
        return null
    }

    /** Whether a button labeled or named "send" is there now, without pressing it. */
    fun hasLabeledSend(): Boolean {
        val (root, focus) = typingWindow() ?: return false
        val scope = focus?.parent?.parent?.parent ?: root
        return sendButtons(flatten(scope, cap = 600), HashSet()).isNotEmpty()
    }

    /**
     * The composer row for [SendFinder]: the message box and the clickable controls to its right,
     * with a numbered picture of the row when [shot] (Android 11+). Blocking: not on the main
     * thread (the screenshot comes back on it).
     */
    fun sendRow(shot: Boolean): SendFinder.Row? {
        val (root, focus) = typingWindow() ?: return null
        focus ?: return null
        val fr = Rect().also { focus.getBoundsInScreen(it) }
        if (fr.isEmpty) return null
        val field = SendFinder.Box(fr.left, fr.top, fr.right, fr.bottom)
        val slack = dp(24f).toInt()
        val b = Rect()
        // only the message box's row: a long conversation above it is never walked (it could use up the
        // walk before the composer at the bottom is reached)
        val found = mutableListOf<SendFinder.Button>()
        var walked = 0
        fun walk(n: AccessibilityNodeInfo) {
            if (walked++ > ROW_NODES) return
            n.getBoundsInScreen(b)
            if (b.bottom < fr.top - slack || b.top > fr.bottom + slack) return
            if (n.isClickable && n.isVisibleToUser && n.isEnabled && n != focus && !n.isEditable &&
                // the composer itself, around the box, isn't a button
                !b.contains(fr.centerX(), fr.centerY())) {
                found += SendFinder.Button(SendFinder.Box(b.left, b.top, b.right, b.bottom), listOfNotNull(n.contentDescription, n.text).joinToString(" ").trim(),
                    n.viewIdResourceName?.substringAfter(":id/") ?: "", n.className?.toString() ?: "")
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it) }
        }
        walk(root)
        val buttons = SendFinder.candidates(field, found, slack)
        val app = root.packageName?.toString() ?: ""
        AppLog.log("send", "finder: box at ${fr.toShortString()}, ${found.size} buttons on its row, ${buttons.size} to its right: " +
            buttons.joinToString(" · ") { listOf(it.kind.substringAfterLast('.'), it.id, it.label).filter { s -> s.isNotBlank() }.joinToString(" ") + " @" + it.box.cx })
        val jpeg = if (shot && buttons.isNotEmpty()) rowPicture(field, buttons) else null
        return SendFinder.Row(app, field, buttons, jpeg)
    }

    /** The composer row cut from a screenshot, each button outlined and numbered, as base64 JPEG. API 30+. */
    private fun rowPicture(field: SendFinder.Box, buttons: List<SendFinder.Button>): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        val latch = java.util.concurrent.CountDownLatch(1)
        var screen: Bitmap? = null
        runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    runCatching {
                        val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        screen = hw?.copy(Bitmap.Config.ARGB_8888, true)
                        hw?.recycle()
                        result.hardwareBuffer.close()
                    }
                    latch.countDown()
                }
                override fun onFailure(errorCode: Int) { AppLog.log("send", "finder screenshot failed: $errorCode"); latch.countDown() }
            })
        }.onFailure { latch.countDown() }
        latch.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
        val full = screen ?: return null
        return runCatching {
            val pad = dp(12f).toInt()
            val top = (minOf(field.top, buttons.minOf { it.box.top }) - pad).coerceIn(0, full.height - 1)
            val bottom = (maxOf(field.bottom, buttons.maxOf { it.box.bottom }) + pad).coerceIn(top + 1, full.height)
            val left = (field.left - pad).coerceIn(0, full.width - 1)
            val row = Bitmap.createBitmap(full, left, top, full.width - left, bottom - top)
            val c = Canvas(row)
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2f); color = MARK }
            val badge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MARK }
            val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = dp(11f); typeface = AppFont.bold(); textAlign = Paint.Align.CENTER }
            buttons.forEachIndexed { i, btn ->
                val r = RectF((btn.box.left - left).toFloat(), (btn.box.top - top).toFloat(), (btn.box.right - left).toFloat(), (btn.box.bottom - top).toFloat())
                c.drawRect(r, line)
                val br = dp(8f)
                c.drawCircle(r.left + br, r.top + br, br, badge)
                c.drawText("${i + 1}", r.left + br, r.top + br - (num.ascent() + num.descent()) / 2, num)
            }
            val scale = min(1f, ROW_WIDTH / row.width.toFloat())
            val small = if (scale < 1f) Bitmap.createScaledBitmap(row, (row.width * scale).toInt(), (row.height * scale).toInt().coerceAtLeast(1), true) else row
            val out = java.io.ByteArrayOutputStream()
            small.compress(Bitmap.CompressFormat.JPEG, 80, out)
            android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
        }.onFailure { AppLog.log("send", "finder picture failed: ${it.javaClass.simpleName}") }.getOrNull().also { full.recycle() }
    }

    /**
     * Presses [button] as it is now: the clickable control with its view id there, else the
     * smallest clickable one under its middle (an app may have swapped a mic for Send since).
     */
    fun pressButton(button: SendFinder.Button): Boolean {
        val (root, _) = typingWindow() ?: return false
        val b = Rect()
        val under = flatten(root, cap = 4000).filter { n ->
            if (!n.isClickable || !n.isVisibleToUser || !n.isEnabled) return@filter false
            n.getBoundsInScreen(b)
            b.contains(button.box.cx, button.box.cy)
        }
        val byId = button.id.takeIf { it.isNotBlank() }?.let { id -> under.firstOrNull { it.viewIdResourceName?.substringAfter(":id/") == id } }
        val target = byId ?: under.minByOrNull { n -> n.getBoundsInScreen(b); b.width().toLong() * b.height() } ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /* ---------------------------------------------------------------- bar */

    private fun showBar() {
        val h = dp(BAR_DP).toInt()
        // 1 px into Gboard, so there's no seam between the bar and the keyboard
        val x = imeBounds.left
        val y = imeBounds.top - h + 1
        val w = imeBounds.width()
        val v = bar
        if (v != null) {
            v.surface = gboardSurface
            move(v, x, y, w, h)
            return
        }
        val nv = ReturnBar(this, getString(R.string.gboard_return_label)) { switchBack() }
        nv.surface = gboardSurface
        if (!add(nv, x, y, w, h)) return
        bar = nv
        // rise into place with Material's emphasized-decelerate curve
        nv.alpha = 0f
        nv.translationY = dp(10f)
        nv.animate().alpha(1f).translationY(0f).setDuration(250).setInterpolator(EMPHASIZED_DECELERATE).start()
    }

    private fun hideBar() { remove(bar); bar = null }

    /* ---------------------------------------------------------------- voice key */

    /**
     * Where Gboard's voice key is, or would be. Gboard labels its keys for screen readers, so the
     * voice key is found by its description. With the voice key turned off, the spot is the empty
     * space at the right end of the top toolbar row; null if that row is full.
     */
    private fun micKeySpot(nodes: List<AccessibilityNodeInfo>, bounds: Rect): MicPlacement? {
        val b = Rect()

        // 1. Gboard's own voice key showing: cover it exactly.
        nodes.firstOrNull { it.isVisibleToUser && VOICE_KEY.containsMatchIn(it.contentDescription ?: "") }?.let {
            it.getBoundsInScreen(b)
            if (!b.isEmpty) return MicPlacement(Rect(b), true)
        }
        // 2. Otherwise the mirror of Gboard's ⊞ button (the row's first key) at the right end, when
        // nothing's there. 3. Failing that, the right end, stepping aside for round buttons. It stays put whether the row shows the toolbar or suggestions (a suggestion
        // in the middle must not pull it inward). Key size and edge margin are learned from the
        // toolbar's evenly sized icons and remembered for when suggestions take the row.
        val band = bounds.top + dp(72f)
        val row = nodes.mapNotNull { n ->
            if (!n.isVisibleToUser || !n.isClickable) return@mapNotNull null
            n.getBoundsInScreen(b)
            if (b.height() in 1..dp(64f).toInt() && b.top < band && b.width() < bounds.width() / 2) Rect(b) else null
        }
        if (row.isEmpty()) return null
        val rowTop = row.minOf { it.top }
        val sameRow = row.filter { it.top <= rowTop + dp(8f) }.sortedBy { it.left }
        val rowBottom = sameRow.maxOf { it.bottom }
        val widths = sameRow.map { it.width() }.sorted()
        val toolbar = sameRow.size >= 3 && widths.last() - widths.first() <= dp(6f)
        if (toolbar && bounds.width() != learnedFor) {
            learnedFor = bounds.width()
            learnedKey = widths[widths.size / 2]
            learnedEdge = sameRow.first().left - bounds.left
        }
        sameRow.firstOrNull()?.takeIf { toolbar || learnedFor == bounds.width() }?.let { g ->
            val mirror = Rect(bounds.right - (g.right - bounds.left), g.top, bounds.right - (g.left - bounds.left), g.bottom)
            if (mirror.left > g.right && sameRow.none { Rect.intersects(it, mirror) }) return MicPlacement(mirror, false)
        }
        val key = if (learnedFor == bounds.width()) learnedKey else min(rowBottom - rowTop, dp(48f).toInt())
        val edge = if (learnedFor == bounds.width()) learnedEdge else dp(8f).toInt()
        val cy = (rowTop + rowBottom) / 2
        val size = min(key, rowBottom - rowTop)
        return voiceSlot(sameRow, bounds, key, size, edge, cy, dp(4f).toInt())?.let { MicPlacement(it, false) }
    }

    private fun holderBounds(node: AccessibilityNodeInfo?, refresh: Boolean): Rect? {
        if (node == null || refresh && !runCatching { node.refresh() }.getOrDefault(false) || !node.isVisibleToUser) return null
        return Rect().apply { node.getBoundsInScreen(this) }.takeUnless(Rect::isEmpty)
    }

    /** The IME window's outer bounds can also include the navigation bar or a tooltip. */
    private fun keyboardRegion(ime: AccessibilityWindowInfo): Rect {
        if (Build.VERSION.SDK_INT < 30) return Rect(imeBounds)
        val region = Region().also(ime::getRegionInScreen)
        val rect = Rect()
        val largest = Rect(imeBounds)
        var largestArea = 0L
        val pieces = RegionIterator(region)
        while (pieces.next(rect)) {
            val area = rect.width().toLong() * rect.height()
            if (area > largestArea) { largest.set(rect); largestArea = area }
        }
        return largest
    }

    /** The toolbar's icon width and left margin, for the keyboard width they were measured at. */
    private var learnedFor = -1
    private var learnedKey = 0
    private var learnedEdge = 0

    private fun showSlot(r: Rect, nativeMic: Boolean) {
        val v = slot
        if (v != null) {
            move(v, r.left, r.top, r.width(), r.height())
            return
        }
        val nv = MicSlot(this, nativeMic) { switchBack() }
        if (add(nv, r.left, r.top, r.width(), r.height())) { slot = nv; nv.startEntrance() }
    }

    private fun hideSlot() { remove(slot); slot = null }

    private fun retireMicReturn() {
        val retiring = slot ?: bubble ?: return
        slot = null
        bubble = null
        draggingBubble = false
        remove(retiringMicReturn)
        retiringMicReturn = retiring
        retiring.isClickable = false
        (retiring.layoutParams as? WindowManager.LayoutParams)?.let { params ->
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { wm?.updateViewLayout(retiring, params) }
        }
        val done = { if (retiringMicReturn === retiring) { retiringMicReturn = null; remove(retiring) } }
        when (retiring) {
            is MicSlot -> retiring.startExit(done)
            is MicBubble -> retiring.startExit(done)
        }
    }

    private fun flatten(root: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo> = mutableListOf(), cap: Int = 600): List<AccessibilityNodeInfo> {
        if (out.size > cap) return out
        out += root
        for (i in 0 until root.childCount) root.getChild(i)?.let { flatten(it, out, cap) }
        return out
    }

    /* ---------------------------------------------------------------- Gboard's color */

    /**
     * Read Gboard's background off the screen: the most common color along a line just inside its
     * top edge (the most common, so a toolbar icon under one sample point doesn't win). Done once per
     * keyboard position; the platform allows about three screenshots a second.
     */
    private fun sampleSurface(bounds: Rect = imeBounds) {
        if (Build.VERSION.SDK_INT < 30) return
        if (sampledFor == bounds) return
        val now = SystemClock.uptimeMillis()
        if (now - lastSample < 400) { schedule(420); return }
        lastSample = now
        val at = Rect(bounds)
        runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val buffer = result.hardwareBuffer
                    val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                    val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    hw?.recycle()
                    buffer.close()
                    if (bmp == null) return
                    val y = (at.top + dp(3f).toInt()).coerceIn(0, bmp.height - 1)
                    val samples = (1..12).map { i ->
                        bmp.getPixel((at.left + at.width() * i / 13).coerceIn(0, bmp.width - 1), y) or 0xFF000000.toInt()
                    }
                    bmp.recycle()
                    val color = samples.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return
                    sampledFor = at
                    if (color != gboardSurface) {
                        gboardSurface = color
                        schedule(0)
                    }
                }

                override fun onFailure(errorCode: Int) {
                    sampledFor = at  // keep the theme's surface color rather than retrying forever
                }
            })
        }
    }

    /**
     * The app's color just above Voicebar's bar, for the keyboard to match: the most common color
     * along two lines a few pixels apart, [y] and a little above, from [x0] to [x1] (screen
     * coordinates), so a chat bubble or an icon there doesn't win. [done] gets null when the screen
     * can't be read (an app that blocks screenshots, or too old an Android).
     */
    private fun statusBarPx(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    /** The accent found by the last [sampleAppColor] that asked for one (null: none found, use the theme's). */
    @Volatile var lastAccent: Int? = null
    /** Why the last accent search found nothing (for the log). */
    @Volatile var lastAccentWhy = ""

    /**
     * Experiment: the brand-like accent on the screen above [bottom]. Flat colors only (one that covers many pixels, near-exactly the
     * same, is interface; photo pixels are mostly one-offs), so a screen that is mostly
     * photograph gives null and the theme's accent stays. Then the vivid flat colors vote by hue,
     * weighted by area and chroma, and the winning hue's average color is returned.
     */
    private fun findAccent(bmp: Bitmap, top: Int, bottom: Int): Int? {
        val step = 3
        val counts = HashMap<Int, Int>()
        var n = 0
        // near-white is negative space, or a screenshot's page: it says nothing about interface or photo
        var white = 0
        var yy = top
        while (yy < bottom) {
            var xx = 0
            while (xx < bmp.width) {
                val px = bmp.getPixel(xx, yy)
                if (((px shr 16) and 0xFF) >= 0xF0 && ((px shr 8) and 0xFF) >= 0xF0 && (px and 0xFF) >= 0xF0) white++
                else counts.merge(px and 0xFEFEFE, 1, Int::plus)
                n++; xx += step
            }
            yy += step
        }
        if (n < 200) { lastAccentWhy = "too small an area"; return null }
        // interface fills repeat exactly, thousands of times; photo pixels, even smooth ones, carry noise
        val flatMin = maxOf(16, n / 8000)
        val flat = counts.filter { it.value >= flatMin }
        val colored = n - white
        // a screen that is nearly all white has nothing to read; otherwise, of what isn't white,
        // mostly photograph means nothing here is interface, so no accent
        val flatShare = flat.values.sum().toDouble() / maxOf(1, colored)
        if (colored < n * 0.03 || flatShare < 0.4) { lastAccentWhy = "mostly photo (flat share ${(flatShare * 100).toInt()}% of what isn't white)"; return null }
        val bins = DoubleArray(24); val sumA = DoubleArray(24); val sumB = DoubleArray(24); var vivid = 0
        val lab = DoubleArray(3)
        for ((c, k) in flat) {
            androidx.core.graphics.ColorUtils.colorToLAB(c or 0xFF000000.toInt() or 0x010101, lab)
            val chroma = Math.hypot(lab[1], lab[2])
            if (chroma < 28.0 || lab[0] < 25.0 || lab[0] > 92.0) continue
            vivid += k
            val hue = (Math.atan2(lab[2], lab[1]) + 2 * Math.PI) % (2 * Math.PI)
            val bin = (hue / (2 * Math.PI) * 24).toInt().coerceIn(0, 23)
            val w = k * chroma
            bins[bin] += w; sumA[bin] += w * lab[1] / chroma; sumB[bin] += w * lab[2] / chroma
        }
        // no interface color worth the name: under a tenth of a percent of the screen
        if (vivid < n * 0.001) { lastAccentWhy = "no vivid flat color (${vivid * 1000 / n} per thousand)"; return null }
        val best = bins.indices.maxByOrNull { bins[it] }!!
        val hue = Math.atan2(sumB[best], sumA[best])
        return androidx.core.graphics.ColorUtils.LABToColor(60.0, 50.0 * Math.cos(hue), 50.0 * Math.sin(hue)) or 0xFF000000.toInt()
    }

    fun sampleAppColor(y: Int, x0: Int, x1: Int, mode: Int = 0, accent: Boolean = false, done: (Int?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { done(null); return }
        val now = SystemClock.uptimeMillis()
        // the platform allows about three screenshots a second, shared with Gboard's color
        val wait = 400 - (now - lastSample)
        if (wait > 0) { main.postDelayed({ sampleAppColor(y, x0, x1, mode, accent, done) }, wait + 20); return }
        lastSample = now
        val ok = runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val buffer = result.hardwareBuffer
                    val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                    val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    hw?.recycle()
                    buffer.close()
                    if (bmp == null) { done(null); return }
                    lastAccent = if (accent) findAccent(bmp, statusBarPx().coerceAtMost(y - 1).coerceAtLeast(0), y.coerceIn(1, bmp.height)) else null
                    if (mode in 1..3) {
                        // experiment: the whole screen above the keyboard (not the bar or keyboard itself)
                        val bottom = y.coerceIn(1, bmp.height)
                        val top = (statusBarPx()).coerceAtMost(bottom - 1)
                        val cols = 24; val rows = 36
                        val px = ArrayList<Int>(cols * rows)
                        for (r in 0 until rows) for (c in 0 until cols)
                            px += bmp.getPixel(((c + 0.5f) * bmp.width / cols).toInt().coerceIn(0, bmp.width - 1),
                                (top + (r + 0.5f) * (bottom - top) / rows).toInt().coerceIn(0, bmp.height - 1)) or 0xFF000000.toInt()
                        bmp.recycle()
                        done(when (mode) {
                            1 -> { fun m(s: Int) = px.sumOf { (it shr s) and 0xFF } / px.size
                                0xFF000000.toInt() or (m(16) shl 16) or (m(8) shl 8) or m(0) }
                            2 -> { fun m(s: Int) = px.map { (it shr s) and 0xFF }.sorted()[px.size / 2]
                                0xFF000000.toInt() or (m(16) shl 16) or (m(8) shl 8) or m(0) }
                            else -> { val k = px.groupingBy { it and 0xFFF8F8F8.toInt() }.eachCount().maxByOrNull { it.value }!!.key
                                px.first { (it and 0xFFF8F8F8.toInt()) == k } }
                        })
                        return
                    }
                    val left = x0.coerceIn(0, bmp.width - 1)
                    val right = x1.coerceIn(left + 1, bmp.width)
                    val span = right - left
                    val samples = ArrayList<Int>(32)
                    for (row in listOf(y, y - dp(4f).toInt())) {
                        val yy = row.coerceIn(0, bmp.height - 1)
                        for (i in 1..16) samples += bmp.getPixel((left + span * i / 17).coerceIn(0, bmp.width - 1), yy) or 0xFF000000.toInt()
                    }
                    bmp.recycle()
                    // near-identical shades count together (anti-aliasing, gradients a step apart)
                    val color = samples.groupingBy { it and 0xFFF8F8F8.toInt() }.eachCount().maxByOrNull { it.value }?.key
                    done(color?.let { c -> samples.first { (it and 0xFFF8F8F8.toInt()) == c } })
                }

                override fun onFailure(errorCode: Int) { done(null) }
            })
        }.isSuccess
        if (!ok) done(null)
    }

    /* ---------------------------------------------------------------- floating bubble */

    private val bubbleSize get() = dp(BUBBLE_DP).toInt()
    private var bubbleKeyboardTop = 0
    private var draggingBubble = false

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (bubble != null) return
        val v = MicBubble(this, ::switchBack)
        v.setOnTouchListener(DragOrTap())
        if (add(v, 0, 0, bubbleSize, bubbleSize)) { bubble = v; v.startEntrance() }
    }

    private fun hideBubble() { remove(bubble); bubble = null; draggingBubble = false }

    /** Where the bubble sits: its saved x, and its saved gap above the keyboard's top edge. */
    private fun placeBubble(above: Rect = imeBounds) {
        val v = bubble ?: return
        if (draggingBubble) return
        val prefs = Prefs.get(this)
        val screenW = resources.displayMetrics.widthPixels
        val size = bubbleSize
        val x = prefs.getInt(Prefs.GBOARD_BUBBLE_X, -1).let { if (it < 0) screenW - size - dp(12f).toInt() else it }
        val gap = prefs.getInt(Prefs.GBOARD_BUBBLE_GAP, dp(12f).toInt())
        bubbleKeyboardTop = above.top
        move(v, x.coerceIn(0, (screenW - size).coerceAtLeast(0)), (above.top - gap - size).coerceAtLeast(0), size, size)
    }

    /** A tap switches back; a drag moves the bubble and remembers where it was left. */
    private inner class DragOrTap : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val p = v.layoutParams as? WindowManager.LayoutParams ?: return false
            val size = bubbleSize
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = p.x; startY = p.y; draggingBubble = false
                    (v as MicBubble).setHeld(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!draggingBubble && hypot(dx, dy) > ViewConfiguration.get(v.context).scaledTouchSlop) draggingBubble = true
                    if (draggingBubble) {
                        p.x = (startX + dx).toInt().coerceIn(0, (resources.displayMetrics.widthPixels - size).coerceAtLeast(0))
                        p.y = (startY + dy).toInt().coerceIn(0, (bubbleKeyboardTop - size).coerceAtLeast(0))
                        runCatching { wm?.updateViewLayout(v, p) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    (v as MicBubble).setHeld(false)
                    if (draggingBubble) {
                        draggingBubble = false
                        Prefs.get(this@GboardButtonService).edit {
                            putInt(Prefs.GBOARD_BUBBLE_X, p.x)
                            putInt(Prefs.GBOARD_BUBBLE_GAP, (bubbleKeyboardTop - p.y - size).coerceAtLeast(0))
                        }
                    } else if (abs(e.rawX - downX) < dp(24f)) {
                        v.performClick()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    draggingBubble = false
                    (v as MicBubble).setHeld(false)
                }
            }
            return true
        }
    }

    /* ---------------------------------------------------------------- views */

    /** Shared press handling for the bar and the voice-key button: a tonal press state and a tap. */
    private abstract class Pressable(context: Context, private val onTap: () -> Unit) : View(context) {
        var down = false
            private set
        var pal = Palette(context)
        fun refreshPalette() { pal = Palette(context); invalidate() }
        val d = resources.displayMetrics.density

        init {
            isClickable = true
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onTap()
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { down = true; invalidate() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { down = false; invalidate() }
            }
            return super.onTouchEvent(event)
        }
    }

    /** The bar: Gboard's surface with rounded top corners and a tonal "Tap to return" pill. */
    private class ReturnBar(context: Context, private val label: String, onTap: () -> Unit) : Pressable(context, onTap) {
        var surface: Int? = null
            set(v) { if (field != v) { field = v; invalidate() } }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 14f, resources.displayMetrics)  // M3 label large
            typeface = AppFont.medium()
            letterSpacing = 0.00714f
        }
        private val sheet = Path()
        private val r = RectF()

        init { contentDescription = label }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val c = 20f * d
            sheet.reset()
            sheet.addRoundRect(0f, 0f, w, h + c, floatArrayOf(c, c, c, c, 0f, 0f, 0f, 0f), Path.Direction.CW)
            canvas.save()
            canvas.clipRect(0f, 0f, w, h)
            fill.color = surface ?: pal.disc
            canvas.drawPath(sheet, fill)
            canvas.restore()

            // the pill: mic + label, centered
            val icon = 18f * d
            val gap = 8f * d
            val padH = 16f * d
            val tw = text.measureText(label)
            val pw = padH + icon + gap + tw + padH
            val ph = 32f * d
            val left = (w - pw) / 2f
            val top = (h - ph) / 2f
            r.set(left, top, left + pw, top + ph)
            val bg = pal.diagonal
            val fg = pal.onDiagonal
            fill.color = if (down) ColorUtils.blendARGB(bg, fg, 0.12f) else bg
            canvas.drawRoundRect(r, ph / 2f, ph / 2f, fill)
            drawMic(canvas, left + padH + icon / 2f, h / 2f, icon / 2f * 1.1f, fg)
            text.color = fg
            canvas.drawText(label,
                left + padH + icon + gap, h / 2f - (text.ascent() + text.descent()) / 2f, text)
        }
    }

    private class ReturnMorph(private val view: View) {
        var progress = 0f
            private set
        var leaving = false
            private set
        private var animator: ValueAnimator? = null

        fun show() = transition(1f, 180L)
        fun hide(done: () -> Unit) = transition(0f, 140L, done)

        fun cancel() {
            animator?.removeAllListeners()
            animator?.cancel()
            animator = null
        }

        private fun transition(target: Float, durationMs: Long, done: () -> Unit = {}) {
            cancel()
            leaving = target == 0f
            if (!ValueAnimator.areAnimatorsEnabled() || progress == target) {
                progress = target
                view.invalidate()
                done()
                return
            }
            animator = ValueAnimator.ofFloat(progress, target).apply {
                duration = durationMs
                // coming in, the drawing eases itself (bloom, then settle); going out it gathers speed, as Material's emphasized exit does
                interpolator = if (leaving) android.view.animation.PathInterpolator(0.3f, 0f, 0.8f, 0.15f) else LinearInterpolator()
                addUpdateListener { progress = it.animatedValue as Float; view.invalidate() }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        animator = null
                        done()
                    }
                })
                start()
            }
        }
    }

    /**
     * The voice-key button: Voicebar's mic on a primary disc, large enough to hide Gboard's own mic.
     * Nothing is drawn around it, so any Gboard theme (a gradient, a photo) shows up to its edge;
     * the window still covers the whole key and takes its taps.
     */
    private class MicSlot(context: Context, private val nativeOrigin: Boolean, onTap: () -> Unit) : Pressable(context, onTap) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val reveal = Path()
        private val morph = ReturnMorph(this)
        init { contentDescription = context.getString(R.string.gboard_return_label) }

        fun startEntrance() = morph.show()
        fun startExit(done: () -> Unit) = morph.hide(done)
        override fun onDetachedFromWindow() {
            morph.cancel()
            super.onDetachedFromWindow()
        }
        override fun onDraw(canvas: Canvas) {
            val progress = morph.progress
            if (progress <= 0f) return
            val cx = width / 2f; val cy = height / 2f
            val rad = min(min(width, height) / 2f - 2f * d, 18f * d)
            val bloom = (progress / 0.6f).coerceIn(0f, 1f)
            val eased = if (morph.leaving) progress else 1f - (1f - bloom) * (1f - bloom) * (1f - bloom)
            val settle = ((progress - 0.6f) / 0.4f).coerceIn(0f, 1f)
            val pulse = 1f + 0.04f * kotlin.math.sin(settle * Math.PI).toFloat()
            canvas.save()
            canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
            if (nativeOrigin && progress < 1f) {
                // Only the expanding circle obscures the live native control. No initial blank.
                reveal.reset(); reveal.addCircle(cx, cy, hypot(cx, cy) * eased, Path.Direction.CW)
                canvas.clipPath(reveal)
            }
            val alpha = if (nativeOrigin && !morph.leaving) 255 else (255 * eased).toInt()
            val bg = pal.pressed
            fill.color = if (down) ColorUtils.blendARGB(bg, Color.BLACK, 0.15f) else bg
            fill.alpha = alpha
            val face = rad * pulse * when {
                morph.leaving -> 0.55f + 0.45f * eased
                nativeOrigin -> 1f
                else -> eased
            }
            val halfHeight = face * (0.55f + 0.45f * eased)
            canvas.drawRoundRect(cx - face, cy - halfHeight, cx + face, cy + halfHeight, halfHeight, halfHeight, fill)
            // The native glyph is already covered before the replacement glyph fades in.
            val icon = ((progress - 0.35f) / 0.45f).coerceIn(0f, 1f)
            if (icon > 0f) drawMic(canvas, cx, cy, rad * 0.62f * (0.9f + 0.1f * icon),
                ColorUtils.setAlphaComponent(pal.onPressed, (255 * icon).toInt()))
            canvas.restore()
        }
    }

    /** An elevated tonal button that rounds and compresses as it is picked up. */
    private class MicBubble(context: Context, onTap: () -> Unit) : Pressable(context, onTap) {
        private val morph = ReturnMorph(this)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private var held = 0f
        private var press: ValueAnimator? = null

        init { contentDescription = context.getString(R.string.gboard_return_label) }

        fun startEntrance() = morph.show()
        fun startExit(done: () -> Unit) = morph.hide(done)

        fun setHeld(pressed: Boolean) {
            press?.cancel()
            val target = if (pressed) 1f else 0f
            if (!ValueAnimator.areAnimatorsEnabled()) { held = target; invalidate(); return }
            press = ValueAnimator.ofFloat(held, target).apply {
                duration = if (pressed) 115L else 220L
                interpolator = if (pressed) EMPHASIZED_DECELERATE else RETURN_SPRING
                addUpdateListener { held = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            morph.cancel()
            press?.cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val progress = morph.progress
            if (progress <= 0f) return
            val cx = width / 2f
            val cy = height / 2f
            val reveal = (progress * 1.6f).coerceAtMost(1f)
            val shape = RETURN_SPRING.getInterpolation(progress)
            val halfWidth = (cx - 3.5f * d) * (0.45f + 0.55f * shape + 0.035f * held)
            val halfHeight = (cy - 4.5f * d) * (0.20f + 0.80f * shape - 0.075f * held)
            val corner = min(halfHeight, (14f + 7f * held) * d)
            for (i in 3 downTo 1) {
                val spread = i * 0.8f * d
                fill.color = ColorUtils.setAlphaComponent(Color.BLACK, ((9 + 5 * (3 - i)) * reveal).toInt())
                canvas.drawRoundRect(cx - halfWidth - spread, cy - halfHeight + d - spread,
                    cx + halfWidth + spread, cy + halfHeight + d + spread, corner + spread, corner + spread, fill)
            }
            val tone = held.coerceIn(0f, 1f)
            fill.color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(pal.center, pal.pressed, tone), (255 * reveal).toInt())
            canvas.drawRoundRect(cx - halfWidth, cy - halfHeight, cx + halfWidth, cy + halfHeight, corner, corner, fill)
            val ink = if (tone < 0.5f) pal.onCenter else pal.onPressed
            drawMic(canvas, cx, cy, d * (13f + 1.5f * held) * reveal, ColorUtils.setAlphaComponent(ink, (255 * reveal).toInt()))
        }
    }

    companion object {
        private val URL_BAR_IDS = listOf("url_bar", "mozac_browser_toolbar_url_view", "location_bar_edit_text", "url_edit_text")

        /** "https://www.theverge.com/auth/login" or "theverge.com/x" → theverge.com; null for text that isn't an address. */
        internal fun hostOf(text: String?): String? {
            val t = text?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && ' ' !in it } ?: return null
            val host = t.removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('/').substringBefore('?').substringBefore(':')
            return host.takeIf { Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+").matches(it) }
        }
        /** Before the first look at Gboard's keys; two matching looks [MIC_STABLE_MS] apart then place the button. */
        private const val MIC_HOLD_MS = 150L
        private const val MIC_BUBBLE_HOLD_MS = 500L
        /** By now Gboard has finished sliding in: the button's place is checked once more. */
        private const val MIC_CHECK_MS = 650L
        private const val MIC_STABLE_MS = 100L
        private const val MIC_MOVE_SETTLE_MS = 350L
        private const val MIC_POLL_LIMIT_MS = 1500L
        /** Gboard's keyboard is taller than this; its hardware-keyboard toolbar isn't. */
        const val TOOLBAR_MAX_DP = 140f
        const val BUBBLE_DP = 52f
        const val BAR_DP = 44f
        /** Nodes read at most for the screen's text (a long chat has many). */
        private const val SCREEN_NODES = 1500

        /** How Gboard names its voice key for screen readers ("Voice typing", "Use voice typing", …). */
        private val VOICE_KEY = Regex("""voice|microphone|\bmic\b|dictat""", RegexOption.IGNORE_CASE)
        private val EMPHASIZED_DECELERATE = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
        private val RETURN_SPRING = OvershootInterpolator(0.65f)

        private val micPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val micRect = RectF()

        /** The voice pill's mic, centered on (cx, cy), fitting a circle of radius [half]. */
        fun drawMic(canvas: Canvas, cx: Float, cy: Float, half: Float, color: Int) {
            val u = half / 12f
            micPaint.color = color
            micPaint.style = Paint.Style.FILL
            micRect.set(cx - 3.2f * u, cy - 9f * u, cx + 3.2f * u, cy + 3f * u)
            canvas.drawRoundRect(micRect, 3.2f * u, 3.2f * u, micPaint)
            micPaint.style = Paint.Style.STROKE
            micPaint.strokeCap = Paint.Cap.ROUND
            micPaint.strokeWidth = 2f * u
            micRect.set(cx - 6.5f * u, cy - 5f * u, cx + 6.5f * u, cy + 6f * u)
            canvas.drawArc(micRect, 0f, 180f, false, micPaint)
            canvas.drawLine(cx, cy + 6f * u, cx, cy + 9.5f * u, micPaint)
        }

        /**
         * The spot for the voice button with Gboard's voice key off: the right end of the top row,
         * [edge] in from the keyboard's edge. It never covers another round button (Gboard's AI
         * writing key and the like appear there): if one is in the way, the spot slides to its left,
         * as many times as needed. Wide items (suggestions) may be covered. Null if it runs out of room.
         */
        internal fun voiceSlot(row: List<Rect>, ime: Rect, key: Int, size: Int, edge: Int, cy: Int, gap: Int): Rect? {
            val r = Rect(ime.right - edge - key, cy - size / 2, ime.right - edge, cy + size / 2)
            fun round(b: Rect) = b.height() > 0 && kotlin.math.abs(b.width() - b.height()) <= b.height() * 0.35f
            repeat(4) {
                val hit = row.filter { round(it) && Rect.intersects(it, r) }.minByOrNull { it.left } ?: return r
                r.offsetTo(hit.left - gap - key, r.top)
            }
            return if (r.left > ime.left + edge && row.none { round(it) && Rect.intersects(it, r) }) r else null
        }

        /** The connected service, to press an app's Send button for the keyboard. */
        @Volatile var running: GboardButtonService? = null
            private set
        private val SEND_LABEL = Regex("""^\s*send\b|\bsend (message|sms|text|now|email|reply)\b|^\s*submit\s*$""", RegexOption.IGNORE_CASE)
        /** The send finder's outlines and numbers: a magenta no app's composer is likely to use. */
        private const val MARK = 0xFFE5007E.toInt()
        /** The most elements the send finder walks looking for the composer row. */
        private const val ROW_NODES = 3000
        /** The send finder's picture is scaled down to this width at most. */
        private const val ROW_WIDTH = 720f
        private val SEND_ID = Regex("""(^|_)send(_|btn|button|$)""", RegexOption.IGNORE_CASE)

        /** Whether the user has turned this service on in Accessibility settings. */
        fun isEnabled(context: Context): Boolean {
            val me = ComponentName(context, GboardButtonService::class.java)
            val list = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return list.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}

/** Hand-off from the way-back button to the keyboard: if the keyboard opens before [voiceUntil], it starts listening. */
internal object GboardReturn {
    @Volatile var voiceUntil = 0L
}

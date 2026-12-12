// SPDX-License-Identifier: AGPL-3.0-or-later

/*
 * NFR-14: smooth while anything moves, low at rest. While something moves, the window asks Android for the highest refresh rate of the screen it is on; about half a second after the last movement it asks for
 * nothing again, so that a still page may drop to the phone's lowest rate. A request only: the person's own limit, battery saver, heat and the phone maker's rules still win.
 *
 * One place for the whole app, no per-screen code. What counts as movement: touches on the Activity's window (not a resting finger's), keys and the mouse wheel; every scroll of a Compose scroll container or lazy list, in any window
 * (sheets, menus and dialogs too), through the app's overscroll factory; an accessibility service's scroll. Frames drawn one after another keep the request, shortly after any of these.
 */

package com.tworabbitssoftware.foldmark

import android.app.Activity
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs

/** The request stays this long after the last movement. */
internal const val HOLD_MILLIS = 500L

/** Frames keep the request on only this long after the last input: a fling's run-out or a sheet opening, never an endless progress bar or spinner. */
internal const val FRAMES_COUNT_MILLIS = 2_000L

/** Frames no further apart than this, [FRAMES_IN_A_ROW] of them, are an animation; one or two alone (a cursor's blink, the window's own relayout) are not. */
internal const val FRAME_GAP_MILLIS = 100L
internal const val FRAMES_IN_A_ROW = 3

/** One mode of a display, as much of it as the choice needs. */
internal data class ScreenMode(val width: Int, val height: Int, val rate: Float)

/** The refresh rates of the modes that have the resolution the display uses now ([current]), the one in use among them. */
internal fun ratesAt(current: ScreenMode, modes: List<ScreenMode>): List<Float> =
    listOf(current.rate) + modes.filter { it.width == current.width && it.height == current.height }.map { it.rate }

/** The highest refresh rate of the modes that have the resolution the display uses now. */
internal fun highestRate(current: ScreenMode, modes: List<ScreenMode>): Float = ratesAt(current, modes).max()

/** Whether the screen runs at one rate only (rates less than 1 Hz apart are one: 59.94 and 60). */
internal fun isOneRate(rates: List<Float>): Boolean = rates.max() - rates.min() < 1f

/** The volume and power keys move nothing on the screen; every other key counts. */
internal fun keyCounts(keyCode: Int): Boolean = keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN &&
    keyCode != KeyEvent.KEYCODE_VOLUME_MUTE && keyCode != KeyEvent.KEYCODE_POWER

/** Tests only: the screen's rates are passed through this. Our emulators have one rate, on which the window is not written; a test adds a second one to see the writing. */
@Volatile internal var ratesForTests: ((List<Float>) -> List<Float>)? = null

/** How far a finger or pen must be from where it last counted for a move to count, in dp (ESTIMATE): more than a resting thumb's jitter, less than the smallest step of a slow drag. */
internal const val MOVED_DP = 1f

/**
 * Which touch events are movement (NFR-14): every one, but a move that leaves every finger within [slop] pixels of where it last counted. A resting thumb sends such moves for as long as it rests, and they
 * must not hold the rate up.
 */
internal class TouchMovement(private val slop: Float) {
    private val countedAt = HashMap<Int, Pair<Float, Float>>()

    /** [move] for ACTION_MOVE; the [pointers] fingers of the event, each with its id and place. */
    fun counts(move: Boolean, pointers: Int, id: (Int) -> Int, x: (Int) -> Float, y: (Int) -> Float): Boolean {
        var counted = !move
        for (i in 0 until pointers) {
            val last = countedAt[id(i)]
            if (!move || last == null || abs(x(i) - last.first) >= slop || abs(y(i) - last.second) >= slop) {
                countedAt[id(i)] = x(i) to y(i)
                counted = true
            }
        }
        return counted
    }
}

/**
 * When to ask, and for what. No Android types: the clock, the screen's highest rate ([screenRate]), the window ([ask]; 0 asks for nothing) and the timer ([later], which calls [check] after that many
 * milliseconds) are given. The rate is read when the request switches on and when the screen changes ([displayChanged]), never for each move or frame: reading it asks the system, in the middle of the very
 * scroll it is to smooth. One thread only.
 */
internal class RefreshAsk(private val now: () -> Long, private val screenRate: () -> Float, private val ask: (Float) -> Unit, private val later: (Long) -> Unit) {
    private var until = 0L
    private var inputAt: Long? = null
    private var frameAt: Long? = null
    private var frames = 0
    private var timerSet = false

    /** What the window asks for now. */
    var asked = 0f
        private set

    /** A finger or a pen touching, moving or lifting ([TouchMovement]), a key, a wheel, a scroll. */
    fun input() {
        inputAt = now()
        hold()
    }

    /** The window's screen changed (a fold, a new set of modes): while asking, the new screen's rate is asked. The next switch-on reads it anyway. */
    fun displayChanged() {
        if (asked == 0f) return
        asked = screenRate()
        ask(asked) // also when the number is the same: whether the window is written depends on the screen
    }

    /**
     * The window drew a frame. Frames only keep a request, they never start one (NFR-14: it is set by an input): so it changes at most twice for a gesture, also on a slow phone whose next frames come after the
     * request has ended.
     */
    fun frame() {
        val at = now()
        val last = frameAt
        frames = if (last != null && at - last <= FRAME_GAP_MILLIS) frames + 1 else 1
        frameAt = at
        val input = inputAt ?: return
        if (asked != 0f && frames >= FRAMES_IN_A_ROW && at - input <= FRAMES_COUNT_MILLIS) hold()
    }

    /** The timer's call. */
    fun check() {
        timerSet = false
        if (asked == 0f) return
        val left = until - now()
        if (left <= 0) set(0f) else setTimer(left)
    }

    /** The window is no longer in front: nothing is asked, and nothing that happened before counts. */
    fun stop() {
        inputAt = null
        set(0f)
    }

    private fun hold() {
        until = now() + HOLD_MILLIS
        if (asked == 0f) set(screenRate())
        if (!timerSet) setTimer(HOLD_MILLIS)
    }

    private fun setTimer(millis: Long) {
        timerSet = true
        later(millis)
    }

    private fun set(rate: Float) {
        if (rate == asked) return
        asked = rate
        ask(rate)
    }
}

/** [RefreshAsk] for [activity]'s window: the window attribute `preferredRefreshRate` (public, Android 10 and later). Main thread only. */
internal class RefreshRateController(private val activity: Activity) {
    private val handler = Handler(Looper.getMainLooper())
    private val check: Runnable = Runnable { request.check() }
    private val drawn = Runnable { request.frame() }
    private val scrolled = Runnable { request.input() }
    private val otherWindows = ArrayList<View>()
    private val movement = TouchMovement(MOVED_DP * activity.resources.displayMetrics.density)
    private val displays = activity.getSystemService(DisplayManager::class.java)
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == display().displayId) request.displayChanged()
        }
    }

    /** Whether the screen, as last read, has one rate only. */
    private var oneRate = false

    val request: RefreshAsk = RefreshAsk(SystemClock::uptimeMillis, ::screenRate, ::write, { handler.postDelayed(check, it) })

    /** Told every change of what is asked (0 for nothing) and whether the screen has one rate only: the test APK's diagnostic line. */
    var onAsked: ((asked: Float, oneRate: Boolean) -> Unit)? = null

    /** An input told from inside the content: a scroll ([ReportingScrolls]) or a keyboard's own action (LocalRefreshInput). */
    val onInput: () -> Unit = { request.input() }

    /** [alsoOn], as the content is given it (LocalRefreshWindow). */
    val onWindow: (View) -> () -> Unit = { alsoOn(it) }

    /** Watches the window's frames, its screen and an accessibility service's scrolls (it moves a list without a touch). After `setContent`; [detach] when the Activity goes. */
    fun attach() {
        // a fold or a turn rebuilds the Activity (it declares no configChanges); this is for a change of the screen that does not
        displays.registerDisplayListener(displayListener, handler)
        // posted: the window's attributes are not changed in the middle of a draw
        activity.window.decorView.viewTreeObserver.addOnDrawListener { handler.post(drawn) }
        activity.findViewById<View>(android.R.id.content).accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onRequestSendAccessibilityEvent(host: ViewGroup, child: View, event: AccessibilityEvent): Boolean {
                if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) handler.post(scrolled)
                return super.onRequestSendAccessibilityEvent(host, child, event)
            }
        }
    }

    fun detach() = displays.unregisterDisplayListener(displayListener)

    fun key(event: KeyEvent) {
        if (keyCounts(event.keyCode)) request.input()
    }

    fun touch(event: MotionEvent) {
        if (movement.counts(event.actionMasked == MotionEvent.ACTION_MOVE, event.pointerCount, event::getPointerId, event::getX, event::getY)) request.input()
    }

    /**
     * Asks the same on another window of the app, a sheet's, a dialog's or a menu's ([viewInIt] is any view in it), until the returned function is called. The menus use it (LocalRefreshWindow, K5): a menu
     * draws in its own window. The sheets do not: on a real phone their scroll took the rate of the Activity's request (NFR-14's measurement).
     */
    fun alsoOn(viewInIt: View): () -> Unit {
        val root = viewInIt.rootView
        otherWindows += root
        write(root, forTheWindow(request.asked))
        return {
            write(root, 0f)
            otherWindows -= root
        }
    }

    @Suppress("DEPRECATION") // the only way on Android 10
    private fun display(): Display = (if (Build.VERSION.SDK_INT >= 30) activity.display else null) ?: activity.windowManager.defaultDisplay

    private fun screenRate(): Float {
        val screen = display()
        fun Display.Mode.read() = ScreenMode(physicalWidth, physicalHeight, refreshRate)
        val own = ratesAt(screen.mode.read(), screen.supportedModes.map { it.read() })
        val rates = ratesForTests?.invoke(own) ?: own
        oneRate = isOneRate(rates)
        return rates.max()
    }

    /** What goes into a window's attribute: nothing on a screen with one rate, where asking changes nothing and would lay the window out twice in every gesture. */
    private fun forTheWindow(asked: Float): Float = if (oneRate) 0f else asked

    private fun write(asked: Float) {
        val rate = forTheWindow(asked)
        val attributes = activity.window.attributes
        if (attributes.preferredRefreshRate != rate) {
            attributes.preferredRefreshRate = rate
            activity.window.attributes = attributes
        }
        otherWindows.forEach { write(it, rate) }
        onAsked?.invoke(asked, oneRate)
    }

    private fun write(root: View, rate: Float) {
        val attributes = root.layoutParams as? WindowManager.LayoutParams ?: return
        if (!root.isAttachedToWindow || attributes.preferredRefreshRate == rate) return
        attributes.preferredRefreshRate = rate
        root.context.getSystemService(WindowManager::class.java).updateViewLayout(root, attributes)
    }
}

/**
 * Every scroll and fling of every scroll container and lazy list below [content], in any window (a CompositionLocal reaches sheets, menus and dialogs), calls [report]. The phone's own overscroll does the work
 * and keeps its look; this only notices the calls. A plain `Modifier.scrollable`, a drag or a gesture of our own does not pass here: touches and frames cover those.
 */
@Composable
internal fun ReportingScrolls(report: () -> Unit, content: @Composable () -> Unit) {
    val platform = LocalOverscrollFactory.current
    val reporting = remember(platform, report) { platform?.let { ReportingOverscrollFactory(it, report) } }
    CompositionLocalProvider(LocalOverscrollFactory provides reporting, content = content)
}

/** A data class: the factory's `equals` tells Compose whether the effects it made are still good. */
internal data class ReportingOverscrollFactory(private val platform: OverscrollFactory, private val report: () -> Unit) : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = ReportingOverscrollEffect(platform.createOverscrollEffect(), report)
}

internal class ReportingOverscrollEffect(private val platform: OverscrollEffect, private val report: () -> Unit) : OverscrollEffect {
    override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
        report()
        return platform.applyToScroll(delta, source, performScroll)
    }

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        report()
        platform.applyToFling(velocity, performFling)
        report()
    }

    override val isInProgress: Boolean get() = platform.isInProgress

    override val node: DelegatableNode get() = platform.node
}

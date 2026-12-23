// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * "Volume keys turn pages" (F-24, 0.9.3): the decision, the memory of a press, and the step. Nothing here touches Android: the phone's state is [VolumeKeyFacts], the viewer is a [VolumeKeyTarget], and the key
 * is given as three numbers, so all of it is tested on the JVM.
 *
 * **Where it lives:** `MainActivity.dispatchKeyEvent` offers the two volume keys to one [VolumeKeyGate]; the viewer registers itself with the gate while it is in front (as `KeepScreenOn` sets the window flag), so the
 * gate does not depend on which element holds the focus.
 */

/** What the gate asks of the phone and the window at each press. Each is read fresh; none needs a permission. */
interface VolumeKeyFacts {
    /** The setting "Volume keys turn pages", from the settings in memory. Only an explicitly stored "on" is true. */
    fun settingOn(): Boolean

    /** `AudioManager.getActivePlaybackConfigurations()` is not empty: media, an alarm, a navigation voice, a screen reader's voice, anything playing (other apps' entries come anonymised). */
    fun somethingPlaying(): Boolean

    /** `AudioManager.getMode() != MODE_NORMAL`: a call, ringing, a call app. */
    fun inCallOrRinging(): Boolean

    /** `AccessibilityManager.isTouchExplorationEnabled`: TalkBack and the like. */
    fun touchExplorationOn(): Boolean

    /** The keyboard is up, or a text field has the focus. */
    fun typing(): Boolean
}

/** The viewer, as the gate sees it while it is in front. */
interface VolumeKeyTarget {
    /**
     * True when a document's pages are shown in plain reading: not loading, no error card, no sheet, dialog, menu, selection card, mark card, search bar, Go to page, navigation sheet; not annotate mode. A side panel
     * beside the page, the non-modal bars (the save status, "Back to page", the form bar) and fill mode without the keyboard do not count against it.
     */
    fun showsPlainReading(): Boolean

    /** Shows the next screen ([forward]) or the previous one. Returns at once; the move itself is the page list's. */
    fun turn(forward: Boolean)
}

/**
 * Decides, at each press, whether Foldmark takes a volume key, and remembers what it took so that **a press is taken whole or not at all**.
 *
 * - The decision is made at the key's down (repeat count 0). If the down is taken, that key's repeats and its up are taken too, **whatever the viewer's registration is by then** (it can be unregistered between the down
 *   and the up: the viewer leaves the front, a fold or a turn rebuilds the Activity). An up whose down this gate never saw goes to Android.
 * - **While one volume key is held, the other one is left to Android** and turns nothing. Android itself decides the accessibility shortcut (both keys held) and the screenshot chord (volume down with power) before an
 *   app sees the keys.
 * - With the setting off nothing is remembered and nothing is taken.
 *
 * Used from the main thread only.
 */
class VolumeKeyGate(private val facts: VolumeKeyFacts) {
    private var target: VolumeKeyTarget? = null

    /** The volume keys that are down now: their key code, and whether their down was taken. */
    private val down = HashMap<Int, Boolean>()

    /** The viewer is in front. */
    fun register(viewer: VolumeKeyTarget) {
        target = viewer
    }

    /** The viewer left the front; a later registration of another viewer is not undone by this one's late call. */
    fun unregister(viewer: VolumeKeyTarget) {
        if (target === viewer) target = null
    }

    /**
     * Forgets the keys that are down: the window lost the focus, or stopped, so the ups of those keys will not come here.
     *
     * Known edge (NIT-1 of rq-cc202c3baade): if the focus moves while a taken key is still held, its cancelled up can arrive after this and finds no mark, so it goes to Android. At worst the volume panel
     * shows for a moment; the volume does not change, because Android changes it on the down and its repeats, which this key's mark took. The reset stays, because without it a lost up of one key would keep
     * the OTHER key from being taken until the first is pressed again.
     */
    fun reset() {
        down.clear()
    }

    /** Whether any press is remembered (tests). */
    internal val remembers: Boolean get() = down.isNotEmpty()

    /**
     * What to do with a key event: true when Foldmark takes it (the caller returns true and Android does nothing with it), false when it goes on as usual.
     * [action] is `KeyEvent.ACTION_DOWN` or `ACTION_UP`; an up with `FLAG_CANCELED` is an up here too. A key that is not a volume key is never taken.
     */
    fun onKey(keyCode: Int, action: Int, repeatCount: Int): Boolean {
        if (keyCode != VOLUME_DOWN && keyCode != VOLUME_UP) return false
        when (action) {
            ACTION_UP -> return down.remove(keyCode) ?: false // an up whose down was not seen is Android's
            ACTION_DOWN -> {
                // the repeats of a held key: taken if its down was, left to Android if it was
                if (repeatCount > 0) return down[keyCode] ?: false
                if (!facts.settingOn()) {
                    down.remove(keyCode) // a press that was taken before the setting went off is over (its up has not come: it was never going to be taken)
                    return false
                }
                down.remove(keyCode) // a down without the up of the last press: that one is lost
                val other = if (keyCode == VOLUME_DOWN) VOLUME_UP else VOLUME_DOWN
                val taken = !down.containsKey(other) && takes()
                down[keyCode] = taken
                if (taken) target?.turn(forward = keyCode == VOLUME_DOWN)
                return taken
            }
            else -> return false
        }
    }

    /** All of F-24's conditions, checked now. Each one on its own leaves the key to Android. */
    internal fun takes(): Boolean {
        val viewer = target ?: return false
        return facts.settingOn() && !facts.touchExplorationOn() && !facts.somethingPlaying() && !facts.inCallOrRinging() && !facts.typing() && viewer.showsPlainReading()
    }

    companion object {
        // android.view.KeyEvent's own values, kept here so that the gate runs on the JVM without Android
        const val VOLUME_UP = 24
        const val VOLUME_DOWN = 25
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
    }
}

/** The gate of this window, provided by the Activity. Null where the app provides nothing (previews, a screen shown alone): the viewer then registers nothing. */
val LocalVolumeKeys = staticCompositionLocalOf<VolumeKeyGate?> { null }

/** One page of the list as the step sees it. [top] and [bottom] are in pixels from the top of the page area, downwards. */
class StepPage(val index: Int, val top: Int, val bottom: Int)

/**
 * The step of one press (F-24): how far the pages move.
 *
 * Down: **the page area's height less 48 dp**, so the last lines read stay in view, **but it stops at the top of the next page** when that comes first. Up mirrors it and stops where a page's top reaches the top
 * of the page area. A page top within 1 dp of the page area's top counts as being at the top, so a press never sticks.
 *
 * One reading of "when that comes first": **a press never skips what has not been seen.** When the rest of the page is already in the page area (the next page's top is no further than the area's height and the
 * gap), the press goes to the next page's top, so a whole page that fits (Fit page, or a short page at Fit width) takes one press, as F-24 says. Otherwise a press moves by the full step.
 */
object VolumeKeyStep {
    /**
     * The move, in pixels, for one press: positive when the pages go up (the reader goes on), negative when they come down. [visible] are the pages the list has laid out, in order; [pageCount] is the document's;
     * [heightOf] is the height of a page the list has not laid out (the one before the first visible page); [gap] is the space between two pages; [overlap] is the 48 dp and [tolerance] the 1 dp, in pixels.
     * 0 when nothing is laid out.
     */
    fun move(
        visible: List<StepPage>,
        pageCount: Int,
        areaHeight: Int,
        overlap: Int,
        tolerance: Int,
        gap: Int,
        forward: Boolean,
        heightOf: (Int) -> Int,
    ): Int {
        if (visible.isEmpty() || areaHeight <= 0) return 0
        val full = (areaHeight - overlap).coerceAtLeast(1)
        if (forward) {
            val tops = visible.map { it.top }.toMutableList()
            val last = visible.last()
            if (last.index < pageCount - 1) tops += last.bottom + gap // the next page's top, also when it is not laid out yet
            val next = tops.filter { it > tolerance }.minOrNull() ?: return full
            return if (next <= areaHeight + gap) next else full
        }
        val tops = visible.map { it.top }.toMutableList()
        val first = visible.first()
        if (first.index > 0) tops += first.top - gap - heightOf(first.index - 1) // the page before's top
        val before = tops.filter { it < -tolerance }.maxOrNull() ?: return -full
        val distance = -before
        return -(if (distance <= areaHeight + gap) distance else full)
    }
}

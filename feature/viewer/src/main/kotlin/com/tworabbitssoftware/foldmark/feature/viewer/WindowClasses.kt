// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize

/** The width class of a window (06, "The windows we design for"). Large and Extra-large windows (1,200 dp and up) are **Expanded** too: tablets are not designed for separately (OD-10). */
enum class WidthClass { Compact, Medium, Expanded }

/** The height class of a window (06): Compact under 480 dp, Medium 480 to 899 dp, Expanded 900 dp and up. */
enum class HeightClass { Compact, Medium, Expanded }

/**
 * What a window is, and what the layout rules of 06 make of it. Everything here is a function of the window's size in dp, never of "is this a foldable" (06 rule 1), and there is
 * **no cliff**: the open `pdf-fold` (852 x 883 dp) and the Honor Magic V5 unfolded (about 863 x 934 dp) are a few dp from the lines, and nothing here depends on more than the
 * class the size falls in.
 *
 * (The window library's `currentWindowAdaptiveInfoV2()` gives the same classes from the same lines; it is not a dependency of the app, because Gradle's dependency verification
 * pins what the app uses, and a window's size in dp is all the layout needs. The fold itself is read with `androidx.window`: [FoldSplits].)
 */
class WindowClass(val widthDp: Float, val heightDp: Float) {
    val width: WidthClass = when {
        widthDp < WindowClasses.MEDIUM_MIN_WIDTH_DP -> WidthClass.Compact
        widthDp < WindowClasses.EXPANDED_MIN_WIDTH_DP -> WidthClass.Medium
        else -> WidthClass.Expanded
    }
    val height: HeightClass = when {
        heightDp < WindowClasses.MEDIUM_MIN_HEIGHT_DP -> HeightClass.Compact
        heightDp < WindowClasses.EXPANDED_MIN_HEIGHT_DP -> HeightClass.Medium
        else -> HeightClass.Expanded
    }

    /** **The compact-height rule** (06): any width, height under 480 dp. One pane only, panels become sheets, no automatic spread, the bars hide while reading and only the page indicator stays. */
    val compactHeight: Boolean get() = height == HeightClass.Compact

    /** Contents (SH-01) is a side panel beside the page: a Medium or Expanded window that is not of compact height; anything else gets a sheet over the page. */
    val sidePanel: Boolean get() = width != WidthClass.Compact && !compactHeight

    /** The bars (the top bar, the scrubber, the Document menu button) are off by default while reading, and only the page indicator stays. */
    val barsHiddenWhileReading: Boolean get() = compactHeight

    /**
     * Tasks that cannot reflow (here the password field of D-01; later the signing pad and the annotate tools) pause **below 280 dp in either direction**: nothing is lost, and the
     * window says "Make the window larger to continue" (06 rule 2, Q-14). Reading itself works down to 220 dp, so this is false for a reader.
     */
    val pausesTasksThatCannotReflow: Boolean get() = widthDp < WindowClasses.PAUSE_BELOW_DP || heightDp < WindowClasses.PAUSE_BELOW_DP

    override fun toString(): String = "${widthDp.toInt()} x ${heightDp.toInt()} dp: width $width, height $height"
}

object WindowClasses {
    const val MEDIUM_MIN_WIDTH_DP = 600f
    const val EXPANDED_MIN_WIDTH_DP = 840f
    const val MEDIUM_MIN_HEIGHT_DP = 480f
    const val EXPANDED_MIN_HEIGHT_DP = 900f

    /** Below this (in either direction) a task that cannot reflow pauses (06 rule 2). Android's smallest split-screen window is 220 dp by default: reading works down to there. */
    const val PAUSE_BELOW_DP = 280f

    /** The smallest window reading is designed for. */
    const val SMALLEST_READING_DP = 220f

    fun of(widthDp: Float, heightDp: Float): WindowClass = WindowClass(widthDp, heightDp)
}

/**
 * The size of the window in pixels **as it is laid out** (the root view's, followed with a layout listener), not the window info's `containerSize`, which was seen to stay at the old
 * size when the display was made larger than the emulator's own screen. Until the first layout the window info's size is used. Shared by [rememberWindowClass] and the fold's pane
 * ([avoidingFold]), so the two are in step.
 */
@Composable
internal fun rememberWindowSizePx(): IntSize {
    val reported = LocalWindowInfo.current.containerSize
    val view = LocalView.current
    var laidOut by remember(view) { mutableStateOf(IntSize(view.rootView.width, view.rootView.height)) }
    DisposableEffect(view) {
        val root = view.rootView
        val listener = View.OnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ -> laidOut = IntSize(right - left, bottom - top) }
        root.addOnLayoutChangeListener(listener)
        laidOut = IntSize(root.width, root.height)
        onDispose { root.removeOnLayoutChangeListener(listener) }
    }
    return if (laidOut.width > 0 && laidOut.height > 0) laidOut else reported
}

/**
 * The class of the window this screen is in; it changes as the window does (a fold, a rotation, split screen, a resize).
 *
 * **The size is the one the window is laid out at** (the root view's), followed with a layout listener: on the device the window info's `containerSize` was seen to stay at the old
 * size when the display was made larger than the emulator's own screen (a stand-in for the Honor Magic V5's inner screen), and the layout then kept the Compact class in an Expanded
 * window. Until the first layout the window info's size is used.
 */
@Composable
fun rememberWindowClass(): WindowClass {
    val density = LocalDensity.current.density
    val size = rememberWindowSizePx()
    return remember(size, density) {
        WindowClasses.of(size.width / density, size.height / density).also { android.util.Log.i("WindowClass", "$it (container ${size.width} x ${size.height} px at density $density)") }
    }
}

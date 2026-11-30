// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker

/**
 * The two sides of a fold that separates the window (06 rule 1: **nothing important across a half-open fold**; a half-opened fold always separates, and Android reports its bounds
 * and not its angle). All the numbers are along one axis, in the same unit (pixels, or dp), measured from the start of the area the screen occupies: [vertical] is a vertical fold
 * (book posture, the sides are left and right), otherwise a horizontal one (tabletop, top and bottom). The **page pane** is the larger side (the start side when they are as large);
 * the other pane is where the Contents panel goes. The hinge between them (`hingeStart` to `hingeEnd`) is never drawn on.
 */
class FoldSplit(val vertical: Boolean, val extent: Float, val hingeStart: Float, val hingeEnd: Float) {
    private val startLength: Float get() = hingeStart
    private val endLength: Float get() = extent - hingeEnd

    /** True when the page pane is the start side (left or top). */
    val pageIsStart: Boolean get() = startLength >= endLength

    val pageStart: Float get() = if (pageIsStart) 0f else hingeEnd
    val pageEnd: Float get() = if (pageIsStart) hingeStart else extent
    val otherStart: Float get() = if (pageIsStart) hingeEnd else 0f
    val otherEnd: Float get() = if (pageIsStart) extent else hingeStart

    val pageLength: Float get() = pageEnd - pageStart
    val otherLength: Float get() = otherEnd - otherStart

    override fun toString(): String = "${if (vertical) "vertical" else "horizontal"} fold $hingeStart..$hingeEnd of $extent: page pane $pageStart..$pageEnd"

    override fun equals(other: Any?): Boolean = other is FoldSplit && other.vertical == vertical && other.extent == extent && other.hingeStart == hingeStart && other.hingeEnd == hingeEnd

    override fun hashCode(): Int = ((vertical.hashCode() * 31 + extent.hashCode()) * 31 + hingeStart.hashCode()) * 31 + hingeEnd.hashCode()
}

object FoldSplits {
    /**
     * The split for a fold at [hingeStart]..[hingeEnd] of an area [extent] long, or null when there is nothing to split: a fold that does not lie inside the area, or one so near an edge
     * that a side would be empty.
     */
    fun of(vertical: Boolean, extent: Float, hingeStart: Float, hingeEnd: Float): FoldSplit? {
        if (!(extent > 0f) || !hingeStart.isFinite() || !hingeEnd.isFinite()) return null
        val start = minOf(hingeStart, hingeEnd).coerceAtLeast(0f)
        val end = maxOf(hingeStart, hingeEnd).coerceAtMost(extent)
        if (start <= 0f && end >= extent) return null
        if (start <= 0f || end >= extent) return null // the fold lies along an edge: one side only, nothing across it
        return FoldSplit(vertical, extent, start, end)
    }
}

/** What Android reports of a fold that separates the window: its bounds in the window's own pixels, and which way it runs. Null when there is none. */
class ReportedFold(val vertical: Boolean, val left: Int, val top: Int, val right: Int, val bottom: Int)

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * The fold that separates this window now, from `androidx.window` (it changes with the posture: **a posture change is not a configuration change** and rebuilds nothing, 06 rule 7).
 * Null on a window with no fold, and on one whose fold does not separate it. The hinge is the library's `bounds`, and the app's own split (see [FoldSplits]) is what keeps content
 * off it (`HingePolicy` and `excludedBounds` belong to the adaptive scaffolds, which the app does not use: the split is explicit).
 */
@Composable
fun rememberReportedFold(): ReportedFold? {
    val activity = LocalContext.current.findActivity() ?: return null
    var fold by remember(activity) { mutableStateOf<ReportedFold?>(null) }
    LaunchedEffect(activity) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect { info ->
            val feature = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull { it.isSeparating }
            fold = feature?.let {
                val b = it.bounds
                ReportedFold(it.orientation == FoldingFeature.Orientation.VERTICAL, b.left, b.top, b.right, b.bottom)
            }
        }
    }
    return fold
}

/**
 * A modifier that keeps a bar that runs the window's whole width (the top bar, the save status line) **inside the page pane** of a vertical fold: with the window's width and the hinge
 * in the window's own pixels it leaves the hinge and the other pane empty. With no fold, or a horizontal one, it does nothing.
 */
@Composable
fun Modifier.avoidingFold(): Modifier {
    val fold = rememberReportedFold() ?: return this
    if (!fold.vertical) return this
    val width = rememberWindowSizePx().width.toFloat() // the laid-out width, as the window class uses it (the window info's size can be stale)
    val split = FoldSplits.of(true, width, fold.left.toFloat(), fold.right.toFloat()) ?: return this
    val density = LocalDensity.current
    return with(density) { this@avoidingFold.padding(start = split.pageStart.toDp(), end = (split.extent - split.pageEnd).toDp()) }
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity

/** The Activity behind [context], or null when there is none. */
internal fun activityOf(context: Context): Activity? {
    var c: Context? = context
    while (c is ContextWrapper && c !is Activity) c = c.baseContext
    return c as? Activity
}

/**
 * The view that holds the framework's title bar: the sibling of the content frame inside the window's overlay layout (no resource id is looked up by name).
 * Null when the window has no such view.
 */
internal fun titleBarContainer(context: Context): View? {
    val content = activityOf(context)?.findViewById<View>(android.R.id.content) ?: return null
    val siblings = content.parent as? ViewGroup ?: return null
    return (0 until siblings.childCount).map { siblings.getChildAt(it) }.firstOrNull { it !== content && it.javaClass.name.endsWith("ActionBarContainer") }
}

/**
 * Calls [onLayout] each time [view] is laid out (its position or size may have changed), and returns the function that stops it. The viewer uses it
 * on the title bar's container: the page list can be laid out while the bar is still 0 high, and nothing in Compose changes when the bar is laid out
 * after that, so only the bar's own layout tells the viewer where the page area starts.
 */
fun watchLayout(view: View, onLayout: () -> Unit): () -> Unit {
    val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> onLayout() }
    view.addOnLayoutChangeListener(listener)
    return { view.removeOnLayoutChangeListener(listener) }
}

/**
 * Where the bars (the status bar and the framework's title bar) end on the screen, in pixels: whatever the app draws from the top of the window must start
 * below this, or the bars cover it and a touch there reaches the bar, not the content. It follows the bar's own layout. Before the bar has a height it is
 * the status bar's inset.
 */
@Composable
fun rememberBarsBottomPx(): Int {
    val context = LocalContext.current
    val statusBar = WindowInsets.statusBars.getTop(LocalDensity.current)
    var bottom by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        fun measure() {
            bottom = titleBarBottomPx(context) ?: 0
        }
        measure()
        val container = titleBarContainer(context)
        val stopWatching = if (container == null) ({}) else watchLayout(container, ::measure)
        onDispose(stopWatching)
    }
    return if (bottom > 0) bottom else statusBar
}

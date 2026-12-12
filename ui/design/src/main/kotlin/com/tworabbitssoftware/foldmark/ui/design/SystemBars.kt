// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.ui.design

import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/** The sides a control near the bottom or the side of the window keeps clear: the bottom and both sides (a side bar in landscape, a cutout). */
val BottomAndSides: WindowInsetsSides = WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom

/**
 * Keeps what the user taps or must read clear of the system bars and the display cutouts on [sides] (spec 04, "System bars and insets"): the navigation
 * bar, with gesture or 3-button navigation, at the bottom or, in landscape, at a side; a cutout; the keyboard. **Pages may scroll under the bars; a control
 * may not.** The app is drawn edge to edge (Android 15 and later), so nothing else moves a control out from under a bar.
 *
 * The top is not covered by this rule's default: the status bar and the title bar there are measured by the viewer from the bar itself (it pads below
 * whichever is lower), so a control near the top passes [sides] without [WindowInsetsSides.Top].
 */
@Composable
fun Modifier.clearOfSystemBars(sides: WindowInsetsSides = BottomAndSides): Modifier = windowInsetsPadding(WindowInsets.safeDrawing.only(sides))

/**
 * What the pages must not stay under: the bars and the cutouts, without the keyboard (the viewer has no text field, and a keyboard from elsewhere
 * must not move the reader's place), **counting only the part of each bar that lies inside the window**. Pages scroll under the bars, but the page area starts and
 * ends inside these: the sides are cut off, so "Fit width" fits the safe width, and the bottom is the list's end padding, so the last page can be scrolled clear of
 * the bar.
 *
 * Edge to edge (Android 15 and later, and Android 10 in portrait) the window is the whole display and this is exactly the bars. On Android 10 in 3-button
 * landscape the system places the window beside the bar, yet the insets still name it: cut by them as they are, the page area is cut twice (132 px empty on each
 * side, 12 percent too narrow). So each side is reduced by how far the window already is from that edge of the display.
 */
val pageAreaInsets: WindowInsets
    @Composable get() {
        val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        val view = LocalView.current
        val frame = remember(view) { mutableStateOf(WindowFrame.of(view)) }
        DisposableEffect(view) {
            val listener = ViewTreeObserver.OnGlobalLayoutListener {
                val now = WindowFrame.of(view)
                if (now != frame.value) frame.value = now
            }
            view.viewTreeObserver.addOnGlobalLayoutListener(listener)
            onDispose { if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
        }
        return remember(bars, frame) { InsideTheWindow(bars) { frame.value } }
    }

/** Where the window is on the screen, and how big the display is; all in pixels. [known] is false until the window has been laid out. */
internal data class WindowFrame(val left: Int, val top: Int, val right: Int, val bottom: Int, val displayWidth: Int, val displayHeight: Int) {
    val known get() = right > left && bottom > top && displayWidth > 0 && displayHeight > 0

    companion object {
        val Unknown = WindowFrame(0, 0, 0, 0, 0, 0)

        fun of(view: View): WindowFrame {
            val root = view.rootView ?: return Unknown
            if (root.width == 0 || root.height == 0) return Unknown
            val at = IntArray(2).also { root.getLocationOnScreen(it) }
            val windowManager = view.context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return Unknown
            val display: Rect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowManager.maximumWindowMetrics.bounds
            } else {
                val size = Point()
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay.getRealSize(size)
                Rect(0, 0, size.x, size.y)
            }
            return WindowFrame(at[0], at[1], at[0] + root.width, at[1] + root.height, display.width(), display.height())
        }
    }
}

/** [base] reduced, side by side, by the distance of the window from that edge of the display: only a bar that reaches into the window counts. */
internal class InsideTheWindow(private val base: WindowInsets, private val frame: () -> WindowFrame) : WindowInsets {
    private fun inside(inset: Int, distanceFromEdge: (WindowFrame) -> Int): Int {
        val f = frame()
        return if (f.known) (inset - distanceFromEdge(f)).coerceAtLeast(0) else inset
    }

    override fun getLeft(density: Density, layoutDirection: LayoutDirection) = inside(base.getLeft(density, layoutDirection)) { it.left }

    override fun getTop(density: Density) = inside(base.getTop(density)) { it.top }

    override fun getRight(density: Density, layoutDirection: LayoutDirection) = inside(base.getRight(density, layoutDirection)) { it.displayWidth - it.right }

    override fun getBottom(density: Density) = inside(base.getBottom(density)) { it.displayHeight - it.bottom }
}

/**
 * Makes the system's own bars match the app's light or dark (S-06 "Light or dark"): the status bar takes the top bar's colour and the navigation bar the screen's, their icons are dark on a light app and light on a dark one, and the framework's title bar
 * (the "Foldmark" bar that Home shows) takes the bar's colour and the text's colour. Without it a dark app chosen on a light phone would have light icons on a light bar, and a light title bar over dark colours.
 */
@Composable
fun SystemBarsLook(dark: Boolean) {
    val view = LocalView.current
    val colors = FoldmarkTheme.colors
    if (view.isInEditMode) return
    androidx.compose.runtime.SideEffect {
        val activity = generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull() ?: return@SideEffect
        setLightBars(activity.window, light = !dark)
        // Android 14 and older paint the status bar with the theme's own colour (Samsung's is a strong blue); Android 15 and later draw the app under it and ignore this.
        @Suppress("DEPRECATION")
        activity.window.statusBarColor = colors.bar.toArgb()
        // The same for the navigation bar: its buttons follow the app's light or dark above, so its colour must too, not the phone's (dark buttons on a dark bar, or light on light).
        @Suppress("DEPRECATION")
        activity.window.navigationBarColor = colors.bg.toArgb()
        activity.actionBar?.let { bar ->
            bar.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(colors.bar.toArgb()))
            val title = activity.title?.toString().orEmpty()
            bar.title = android.text.SpannableString(title).apply { setSpan(android.text.style.ForegroundColorSpan(colors.text.toArgb()), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        }
    }
}

/** Dark icons on light bars, or light icons on dark ones, for the status bar and the navigation bar (Android 11 and later through the window's controller, before that through the view's flags). */
@Suppress("DEPRECATION")
private fun setLightBars(window: android.view.Window, light: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
    } else {
        val flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val decor = window.decorView
        decor.systemUiVisibility = if (light) decor.systemUiVisibility or flags else decor.systemUiVisibility and flags.inv()
    }
}

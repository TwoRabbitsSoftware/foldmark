// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.ui.design

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView

/**
 * Tells the app of an input that its window never sees (NFR-14: the screen's highest refresh rate while anything moves). A soft keyboard is another window: its own action (Search, Go) reaches the text field,
 * not the window, and the jump it starts would run without the request. The field's keyboard action calls this. It does nothing where the app provides nothing (previews, a screen shown alone).
 */
val LocalRefreshInput = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * Asks the same screen refresh rate on a window of the app's own besides the Activity's (NFR-14): given any view of that window, it returns what undoes it. A menu is such a window: what it draws while it
 * scrolls is its own, and nothing wrote the request on it (K5, tk-dba565736472). It does nothing where the app provides nothing.
 */
val LocalRefreshWindow = staticCompositionLocalOf<(View) -> () -> Unit> { { {} } }

/** Put inside the content of a menu or another pop-up window: that window gets the request while it is shown. */
@Composable
fun RefreshOnThisWindow() {
    val askOn = LocalRefreshWindow.current
    val view = LocalView.current
    DisposableEffect(askOn, view) {
        val stop = askOn(view)
        onDispose { stop() }
    }
}

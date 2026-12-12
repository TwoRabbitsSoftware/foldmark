// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import android.graphics.Rect
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The margin a Material menu keeps from the top and the bottom of the area it places itself in. */
private val MENU_MARGIN = 48.dp

/** The least a menu is cut to, in a window too short for its margins: one row of 48 dp and the menu's 8 dp above and below. */
private val MENU_LEAST = 64.dp

/**
 * How tall a menu may be and still stand clear of the system bars. **Every menu that can be taller than the window takes this as its greatest height** and scrolls inside it.
 *
 * A menu places itself in the window's visible area (the window without the bars) and keeps [MENU_MARGIN] from both ends. One taller than that is centred or put at the very top, and on Android 10 held
 * sideways that is under the status bar (tk-0572897195e6). The visible area is asked from the view, as the menu itself does: the Compose insets read zero there.
 *
 * **Call it outside the popup it limits:** inside, the view and the window are the popup's own, still small, and the popup stays a sliver.
 */
@Composable
internal fun menuMaxHeight(): Dp {
    val window = LocalWindowInfo.current.containerSize.height // read first: a turned or resized window composes the caller again
    val visible = Rect().also { LocalView.current.getWindowVisibleDisplayFrame(it) }.height()
    return with(LocalDensity.current) { (minOf(window, visible) - 2 * MENU_MARGIN.roundToPx()).coerceAtLeast(MENU_LEAST.roundToPx()).toDp() }
}

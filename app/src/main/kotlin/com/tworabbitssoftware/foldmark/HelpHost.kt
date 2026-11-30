// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpScreens
import com.tworabbitssoftware.foldmark.feature.viewer.rememberBarsBottomPx
import kotlin.math.roundToInt

/**
 * S-09 Help and about, wired to the app (WO-14). It takes the place of Home, of Settings or of the document's screen while it is shown (the document stays open in its session). System Back goes one page
 * back, and from the first page out to the screen S-09 was opened from.
 */
@Composable
fun HelpHost(app: FoldmarkApp) {
    BackHandler { app.help.back() }
    // the framework's title bar lies over the top of the window (as for Home and Settings): the top bar starts below it
    val barsBottom = rememberBarsBottomPx()
    var screenTop by remember { mutableIntStateOf(0) }
    val topInset = with(LocalDensity.current) { (barsBottom - screenTop).coerceAtLeast(0).toDp() }
    HelpScreens(
        navigation = app.help, environment = app.helpEnvironment, topInset = topInset,
        modifier = Modifier.fillMaxSize().onGloballyPositioned { screenTop = it.positionOnScreen().y.roundToInt() }.pointerInput(Unit) {},
    )
}

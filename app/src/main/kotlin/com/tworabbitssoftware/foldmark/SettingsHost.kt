// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tworabbitssoftware.foldmark.feature.settings.SettingsScreen
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpRoute
import com.tworabbitssoftware.foldmark.feature.viewer.rememberBarsBottomPx
import kotlin.math.roundToInt

/**
 * S-06 Settings, wired to the app (WO-13). It takes the place of Home or of the document's screen while it is shown (the document stays open in its session, and Back returns to it). System Back goes from
 * the per-file list of drafts to Settings, and from Settings out.
 */
@Composable
fun SettingsHost(app: FoldmarkApp) {
    val settings = app.settings
    val state by settings.state.collectAsStateWithLifecycle()
    var showDrafts by rememberSaveable { mutableStateOf(false) }
    val showSignatures by settings.signaturesShown.collectAsStateWithLifecycle()
    BackHandler { if (showSignatures) settings.showSignatures(false) else if (showDrafts) showDrafts = false else settings.close() }
    LaunchedEffect(Unit) { settings.refreshDrafts() }
    // the framework's title bar lies over the top of the window (as for Home): the top bar starts below it
    val barsBottom = rememberBarsBottomPx()
    var screenTop by remember { mutableIntStateOf(0) }
    val topInset = with(LocalDensity.current) { (barsBottom - screenTop).coerceAtLeast(0).toDp() }
    val modifier = Modifier.fillMaxSize().onGloballyPositioned { screenTop = it.positionOnScreen().y.roundToInt() }.pointerInput(Unit) {}
    if (showSignatures) {
        // S-06's page for the saved signatures; "Add" opens S-07 over it, from Settings
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            com.tworabbitssoftware.foldmark.feature.sign.ManageSignaturesPage(app.signing, onBack = { settings.showSignatures(false) }, topInset = topInset, modifier = modifier)
            com.tworabbitssoftware.foldmark.feature.sign.SigningHost(app.signing, onManage = {}, Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
        }
        return
    }
    SettingsScreen(
        state = state, actions = settings, onBack = settings::close,
        showDrafts = showDrafts, onShowDrafts = { showDrafts = it },
        onHelp = { app.help.open() }, onAbout = { app.help.open(HelpRoute.About) }, // WO-14: S-09 takes the window's place; Back returns here
        modifier = modifier,
        topInset = topInset,
        onOpenSignatures = { settings.showSignatures(true) },
    )
}

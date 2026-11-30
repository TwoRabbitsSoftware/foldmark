// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.tworabbitssoftware.foldmark.data.save.SaveStatus
import com.tworabbitssoftware.foldmark.feature.recovery.SaveStatusLine
import com.tworabbitssoftware.foldmark.feature.recovery.ShareSheet
import com.tworabbitssoftware.foldmark.feature.recovery.ShareState
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

/**
 * Debug-build-only hosts for the "Remove animations" tests (`AnimationsOnM7bTest`, `AnimationsRemovedM7bTest`, spec 08). **Each runs in a process of its own** (see the manifest): Compose reads
 * the phone's animator scale once for a process and keeps it, so a process that has drawn something with the scale at 0 cannot show the scale at 1 later. One process per value, started by the
 * test that sets the value first, lets a whole suite prove both. The test says what to show with the intent's [WHAT] ("checking": the thin bar of the save status; "preparing": the spinner of SH-05),
 * and ends the host with [FINISH]; a new intent replaces what is shown.
 */
abstract class MotionHostActivity : ComponentActivity() {
    private val what = mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        what.value = intent.getStringExtra(WHAT).orEmpty()
        setContent {
            FoldmarkTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    when (what.value) {
                        "checking" -> SaveStatusLine(SaveStatus.Checking, onSave = {}, onResolve = {})
                        "preparing" -> ShareSheet(ShareState.Preparing, onShareWithChanges = {}, onShareOriginal = {}, onDismiss = {})
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(FINISH, false)) finish() else what.value = intent.getStringExtra(WHAT).orEmpty()
    }

    companion object {
        const val WHAT = "what"
        const val FINISH = "finish"
    }
}

/** The host of the tests that run with the animations on (the process `:motion_on`). */
class MotionOnActivity : MotionHostActivity()

/** The host of the tests that run with the animations removed (the process `:motion_removed`). */
class MotionRemovedActivity : MotionHostActivity()

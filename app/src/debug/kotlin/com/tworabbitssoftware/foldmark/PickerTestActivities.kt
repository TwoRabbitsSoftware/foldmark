// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.net.toUri
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.DisposableEffect
import com.tworabbitssoftware.foldmark.feature.recovery.PickerRequests

/**
 * An Activity that wires a [PickerRequests] to the REAL `ActivityResultRegistry` the way `MainActivity` does (`rememberLauncherForActivityResult`, `attach`
 * and `detach` in a `DisposableEffect`), so a test can rebuild it with `ActivityScenario.recreate()` while a request waits.
 */
class PickerHostActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pickers = requests ?: error("no PickerRequests set by the test")
        instances += 1
        current = this
        setContent {
            val copyPicker = rememberLauncherForActivityResult(StandInContract) { uri -> pickers.deliverCopy(uri?.toString()) }
            DisposableEffect(copyPicker) {
                val token = pickers.attach(launchCopy = { suggested -> copyPicker.launch(suggested) }, launchFind = {})
                onDispose { pickers.detach(token) }
            }
        }
    }

    companion object {
        @Volatile var requests: PickerRequests? = null
        @Volatile var current: PickerHostActivity? = null
        @Volatile var instances = 0
    }
}

/** Starts [PickerEchoActivity] instead of the system's "Save as" screen (which differs between Android versions and cannot be driven from a test). */
object StandInContract : ActivityResultContract<String, Uri?>() {
    override fun createIntent(context: Context, input: String): Intent = Intent(context, PickerEchoActivity::class.java).putExtra("name", input)
    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = if (resultCode == Activity.RESULT_OK) intent?.data else null
}

/** Stands in for the system picker: it stays on top (with nothing to see) until the test says what the user picked. */
class PickerEchoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        started += 1
    }

    /** The user picks [address] (null: cancels). The result goes back through the system to whichever instance of the host Activity exists now. */
    fun finishWith(address: String?) {
        runOnUiThread {
            if (address != null) setResult(RESULT_OK, Intent().setData(address.toUri())) else setResult(RESULT_CANCELED)
            finish()
        }
    }

    companion object {
        @Volatile var current: PickerEchoActivity? = null
        @Volatile var started = 0
    }
}

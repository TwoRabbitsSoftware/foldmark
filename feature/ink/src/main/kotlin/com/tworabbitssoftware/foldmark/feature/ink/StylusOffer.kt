// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.ink

import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.tworabbitssoftware.foldmark.core.model.StylusPrefs

/** Remembers that the stylus offer was shown (F-84: "It is shown once"), across restarts of the app. */
interface StylusOfferMemory {
    var shown: Boolean
}

/** A [StylusOfferMemory] kept in memory: a test, or a window with no store. */
class InMemoryStylusOfferMemory(override var shown: Boolean = false) : StylusOfferMemory

/** A [StylusOfferMemory] kept in the app's own private preferences file (nothing leaves the phone). */
class SharedPreferencesStylusOfferMemory(context: Context) : StylusOfferMemory {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override var shown: Boolean
        get() = prefs.getBoolean(KEY, false)
        set(value) {
            prefs.edit().putBoolean(KEY, value).apply()
        }

    private companion object {
        const val FILE = "foldmark_ink"
        const val KEY = "stylus_offer_shown"
    }
}

/**
 * **The stylus offer** (F-84, designer addition 5): the first time a stylus draws, once, "Draw with the stylus only?", with **Not now** and **Turn on**; Back or a tap outside means Not now.
 * [stylusDrew] is called by ink when a stroke by a stylus has ended; the offer is shown after the stroke, never in the middle of it. It is marked shown **when it appears**, so a restart does not
 * show it again, and it never appears while the setting is already on. [StylusOfferDialog] shows it.
 */
class StylusOffer(private val memory: StylusOfferMemory, private val prefs: StylusPrefs) {
    /** True while the offer is on the screen. */
    var visible by mutableStateOf(false)
        private set

    /** A stroke by a stylus has ended: offer, if it was never offered and the setting is off. */
    fun stylusDrew() {
        if (visible || memory.shown || prefs.drawWithStylusOnly) return
        memory.shown = true
        visible = true
    }

    /** **Turn on**: only the stylus draws from now on, fingers scroll and zoom. */
    fun turnOn() {
        prefs.drawWithStylusOnly = true
        visible = false
    }

    /** **Not now**, Back, or a tap outside. */
    fun notNow() {
        visible = false
    }
}

/** The offer's dialog: nothing while the offer is not [StylusOffer.visible]. Put it once in the screen of a document. */
@Composable
fun StylusOfferDialog(offer: StylusOffer) {
    if (!offer.visible) return
    AlertDialog(
        onDismissRequest = offer::notNow, // Back and a tap outside: Not now
        title = { Text(stringResource(R.string.stylus_offer_title)) },
        text = { Text(stringResource(R.string.stylus_offer_text)) },
        confirmButton = { TextButton(onClick = offer::turnOn) { Text(stringResource(R.string.stylus_offer_turn_on)) } },
        dismissButton = { TextButton(onClick = offer::notNow) { Text(stringResource(R.string.stylus_offer_not_now)) } },
    )
}

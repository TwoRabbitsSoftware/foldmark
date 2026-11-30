// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.ink

import com.tworabbitssoftware.foldmark.core.model.InMemoryStylusPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F-84's offer: once, the first time a stylus draws; Not now and Back leave the setting off; Turn on sets it; never while it is already on. */
class StylusOfferTest {
    private val prefs = InMemoryStylusPrefs()
    private val memory = InMemoryStylusOfferMemory()
    private val offer = StylusOffer(memory, prefs)

    @Test fun theFirstStylusStrokeShowsTheOfferAndItIsMarkedShownAtOnce() {
        assertFalse(offer.visible)
        offer.stylusDrew()
        assertTrue(offer.visible)
        assertTrue("marked shown when it appears, so a restart does not show it again", memory.shown)
    }

    @Test fun notNowClosesItLeavesTheSettingOffAndItNeverComesAgain() {
        offer.stylusDrew()
        offer.notNow()
        assertFalse(offer.visible)
        assertFalse(prefs.drawWithStylusOnly)
        offer.stylusDrew()
        assertFalse("shown once", offer.visible)
    }

    @Test fun turnOnSetsDrawWithStylusOnlyAndClosesIt() {
        offer.stylusDrew()
        offer.turnOn()
        assertFalse(offer.visible)
        assertTrue(prefs.drawWithStylusOnly)
    }

    @Test fun anOfferShownInAnEarlierRunIsNotShownAgain() {
        val later = StylusOffer(InMemoryStylusOfferMemory(shown = true), prefs)
        later.stylusDrew()
        assertFalse(later.visible)
    }

    @Test fun withTheSettingAlreadyOnThereIsNothingToOffer() {
        prefs.drawWithStylusOnly = true
        offer.stylusDrew()
        assertFalse(offer.visible)
        assertEquals("and it was not used up", false, memory.shown)
    }

    @Test fun aSecondStrokeWhileItIsOnTheScreenChangesNothing() {
        offer.stylusDrew()
        offer.stylusDrew()
        assertTrue(offer.visible)
        offer.notNow()
        assertFalse(offer.visible)
    }
}

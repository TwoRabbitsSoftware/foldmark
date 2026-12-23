// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.feature.viewer.VolumeKeyGate.Companion.ACTION_DOWN
import com.tworabbitssoftware.foldmark.feature.viewer.VolumeKeyGate.Companion.ACTION_UP
import com.tworabbitssoftware.foldmark.feature.viewer.VolumeKeyGate.Companion.VOLUME_DOWN
import com.tworabbitssoftware.foldmark.feature.viewer.VolumeKeyGate.Companion.VOLUME_UP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F-24's decision (each condition on its own), the press taken whole, both keys, and the step. */
class VolumeKeysTest {
    // android.media.AudioAttributes usages and AudioManager modes, as numbers (this runs on the JVM)
    private companion object {
        const val USAGE_MEDIA = 1
        const val USAGE_ALARM = 4
        const val USAGE_ASSISTANCE_NAVIGATION_GUIDANCE = 12
        const val MODE_NORMAL = 0
        const val MODE_RINGTONE = 1
        const val MODE_IN_CALL = 2
        const val MODE_IN_COMMUNICATION = 3
        const val KEY_OTHER = 29 // KEYCODE_A
    }

    /** The phone's state, as the tests set it: [playing] is the usage of each active playback (the list `getActivePlaybackConfigurations()` returns). */
    private class FakePhone : VolumeKeyFacts {
        var setting = true
        var playing: List<Int> = emptyList()
        var mode = MODE_NORMAL
        var touchExploration = false
        var keyboard = false
        override fun settingOn() = setting
        override fun somethingPlaying() = playing.isNotEmpty()
        override fun inCallOrRinging() = mode != MODE_NORMAL
        override fun touchExplorationOn() = touchExploration
        override fun typing() = keyboard
    }

    private class FakeViewer : VolumeKeyTarget {
        var plain = true
        val turns = mutableListOf<Boolean>()
        override fun showsPlainReading() = plain
        override fun turn(forward: Boolean) {
            turns += forward
        }
    }

    private val phone = FakePhone()
    private val viewer = FakeViewer()
    private val gate = VolumeKeyGate(phone).also { it.register(viewer) }

    private fun down(key: Int, repeat: Int = 0) = gate.onKey(key, ACTION_DOWN, repeat)
    private fun up(key: Int) = gate.onKey(key, ACTION_UP, 0)

    // ---- the decision: all of the conditions, and each one alone leaves the key to Android

    @Test fun `with every condition met volume down shows the next screen and volume up the previous one`() {
        assertTrue(down(VOLUME_DOWN)); up(VOLUME_DOWN)
        assertTrue(down(VOLUME_UP)); up(VOLUME_UP)
        assertEquals(listOf(true, false), viewer.turns)
    }

    @Test fun `the setting off leaves the key to Android and remembers nothing`() {
        phone.setting = false
        assertFalse(down(VOLUME_DOWN))
        assertFalse(down(VOLUME_DOWN, repeat = 1))
        assertFalse(up(VOLUME_DOWN))
        assertFalse(down(VOLUME_UP)); assertFalse(up(VOLUME_UP))
        assertTrue("nothing turned", viewer.turns.isEmpty())
        assertFalse("nothing is remembered with the setting off", gate.remembers)
    }

    @Test fun `no viewer in front leaves the key to Android`() {
        gate.unregister(viewer)
        assertFalse(down(VOLUME_DOWN))
    }

    @Test fun `the viewer not showing plain reading leaves the key to Android`() {
        viewer.plain = false // loading, an error card, a sheet, a dialog, a menu, a card, the search bar, Go to page, annotate mode
        assertFalse(down(VOLUME_DOWN))
        assertTrue(viewer.turns.isEmpty())
    }

    @Test fun `typing leaves the key to Android`() {
        phone.keyboard = true
        assertFalse(down(VOLUME_DOWN))
    }

    @Test fun `touch exploration on leaves the key to Android`() {
        phone.touchExploration = true
        assertFalse(down(VOLUME_DOWN))
    }

    @Test fun `music playing leaves the key to Android`() {
        phone.playing = listOf(USAGE_MEDIA)
        assertFalse(down(VOLUME_DOWN))
    }

    @Test fun `an alarm playing leaves the key to Android, which the music stream alone would miss`() {
        phone.playing = listOf(USAGE_ALARM)
        assertFalse(down(VOLUME_DOWN))
        phone.playing = listOf(USAGE_ASSISTANCE_NAVIGATION_GUIDANCE) // a navigation voice
        assertFalse(down(VOLUME_UP))
        assertTrue(viewer.turns.isEmpty())
    }

    @Test fun `a call, ringing and a call app leave the key to Android`() {
        for (mode in listOf(MODE_RINGTONE, MODE_IN_CALL, MODE_IN_COMMUNICATION)) {
            phone.mode = mode
            assertFalse("mode $mode", down(VOLUME_DOWN))
            up(VOLUME_DOWN)
        }
        assertTrue(viewer.turns.isEmpty())
    }

    @Test fun `the conditions are checked at each press, not once`() {
        assertTrue(down(VOLUME_DOWN)); up(VOLUME_DOWN)
        phone.playing = listOf(USAGE_MEDIA)
        assertFalse(down(VOLUME_DOWN)); up(VOLUME_DOWN)
        phone.playing = emptyList()
        assertTrue(down(VOLUME_DOWN)); up(VOLUME_DOWN)
        assertEquals(2, viewer.turns.size)
    }

    @Test fun `a key that is not a volume key is never taken`() {
        assertFalse(gate.onKey(KEY_OTHER, ACTION_DOWN, 0))
        assertFalse(gate.onKey(KEY_OTHER, ACTION_UP, 0))
        assertTrue(viewer.turns.isEmpty())
    }

    // ---- a press is taken whole or not at all

    @Test fun `a held key is one press, its repeats and its up are taken and do nothing`() {
        assertTrue(down(VOLUME_DOWN))
        for (n in 1..40) assertTrue("repeat $n", down(VOLUME_DOWN, repeat = n))
        assertTrue(up(VOLUME_DOWN))
        assertEquals("one step", listOf(true), viewer.turns)
    }

    @Test fun `a down left to Android leaves its repeats and its up to Android too`() {
        phone.playing = listOf(USAGE_MEDIA)
        assertFalse(down(VOLUME_DOWN))
        phone.playing = emptyList() // the music stopped while the key was held: the press is still Android's, whole
        assertFalse(down(VOLUME_DOWN, repeat = 1))
        assertFalse(up(VOLUME_DOWN))
        assertTrue(viewer.turns.isEmpty())
    }

    @Test fun `a down that was taken has its up taken though the viewer is no longer registered`() {
        assertTrue(down(VOLUME_DOWN))
        gate.unregister(viewer) // the viewer left the front, or a fold rebuilt the Activity
        assertTrue(down(VOLUME_DOWN, repeat = 1))
        assertTrue("the up is still taken", up(VOLUME_DOWN))
        assertEquals(1, viewer.turns.size)
    }

    @Test fun `a down that was taken has its up taken though the setting went off meanwhile`() {
        assertTrue(down(VOLUME_UP))
        phone.setting = false
        assertTrue(down(VOLUME_UP, repeat = 1))
        assertTrue(up(VOLUME_UP))
        assertFalse("the next press is Android's", down(VOLUME_UP))
    }

    @Test fun `an up whose down this activity never saw goes to Android`() {
        assertFalse(up(VOLUME_DOWN)) // the Activity was rebuilt between the down and the up
        assertFalse(down(VOLUME_DOWN, repeat = 3))
    }

    @Test fun `the mark is cleared by the up, so the next press is decided again`() {
        assertTrue(down(VOLUME_DOWN)); assertTrue(up(VOLUME_DOWN))
        phone.playing = listOf(USAGE_MEDIA)
        assertFalse(down(VOLUME_DOWN)); assertFalse(up(VOLUME_DOWN))
        assertFalse("nothing is left", gate.remembers)
    }

    @Test fun `a down whose up was lost is decided again at the next down`() {
        assertTrue(down(VOLUME_DOWN))
        phone.playing = listOf(USAGE_MEDIA)
        assertFalse("a new press, and music is playing", down(VOLUME_DOWN))
        assertFalse(up(VOLUME_DOWN))
    }

    @Test fun `the keys that were down are forgotten when the window loses the focus`() {
        assertTrue(down(VOLUME_DOWN))
        gate.reset()
        assertFalse(gate.remembers)
        assertTrue("the other key is not held back by a key whose up cannot come", down(VOLUME_UP))
    }

    // ---- both keys

    @Test fun `while one volume key is held the other one is left to Android and turns nothing`() {
        assertTrue(down(VOLUME_DOWN))
        assertFalse("the second key", down(VOLUME_UP))
        assertFalse(down(VOLUME_UP, repeat = 1))
        assertEquals("only the first turned a page", listOf(true), viewer.turns)
        assertFalse(up(VOLUME_UP))
        assertTrue(up(VOLUME_DOWN))
    }

    @Test fun `one after the other each key is taken`() {
        assertTrue(down(VOLUME_DOWN)); assertTrue(up(VOLUME_DOWN))
        assertTrue(down(VOLUME_UP)); assertTrue(up(VOLUME_UP))
        assertEquals(listOf(true, false), viewer.turns)
    }

    @Test fun `a key let through still holds the other one back while it is down`() {
        phone.playing = listOf(USAGE_MEDIA)
        assertFalse(down(VOLUME_DOWN))
        phone.playing = emptyList()
        assertFalse("the other key while the first is held", down(VOLUME_UP))
        assertTrue(viewer.turns.isEmpty())
    }

    // ---- the step: 1000 px of page area, 100 px of overlap (the 48 dp), 3 px of tolerance (the 1 dp), 24 px between pages

    private fun move(forward: Boolean, vararg pages: StepPage, count: Int = 10, heights: (Int) -> Int = { 400 }) =
        VolumeKeyStep.move(pages.toList(), count, 1000, 100, 3, 24, forward, heights)

    @Test fun `short pages, a press shows the next page from its top`() {
        // pages of 400 px: the next page's top is 424 px down, before a full step (900) would end
        assertEquals(424, move(true, StepPage(0, 0, 400), StepPage(1, 424, 824), StepPage(2, 848, 1248)))
    }

    @Test fun `a page that fits the page area exactly takes one press, not two`() {
        // Fit page: the page is the area's height; its next page's top is 1000 + 24 down
        assertEquals(1024, move(true, StepPage(0, 0, 1000), StepPage(1, 1024, 2024)))
    }

    @Test fun `a zoomed page goes down one screen at a time, less the overlap`() {
        // a page 3000 px tall, at its top: the page area's height less 48 dp = 900
        assertEquals(900, move(true, StepPage(0, 0, 3000)))
        assertEquals(900, move(true, StepPage(0, -1000, 2000)))
    }

    @Test fun `the press that would pass the next page's top stops there`() {
        assertEquals(624, move(true, StepPage(0, -2400, 600), StepPage(1, 624, 1024))) // 2400 px down a page of 3000
        assertEquals(824, move(true, StepPage(0, -2200, 800), StepPage(1, 824, 1224)))
    }

    @Test fun `the next page's top that is not laid out yet is known from the gap`() {
        assertEquals(1000, move(true, StepPage(0, -2024, 976), StepPage(1, 1000, 1000 + 400))) // laid out
        assertEquals(1000, move(true, StepPage(0, -2024, 976))) // not laid out: the same, from the bottom of the last page and the gap
    }

    @Test fun `a page top within the tolerance counts as the top, so a press never sticks`() {
        assertEquals(426, move(true, StepPage(0, 2, 402), StepPage(1, 426, 826)))
        assertEquals(-426, move(false, StepPage(1, -2, 398), StepPage(2, 422, 822)))
    }

    @Test fun `in the last page a press is a full step and the list stops it at its end`() {
        assertEquals(900, move(true, StepPage(9, -500, 2500), count = 10))
    }

    @Test fun `up from a page's top shows the previous page from its top`() {
        assertEquals(-424, move(false, StepPage(1, 0, 400), StepPage(2, 424, 824)))
    }

    @Test fun `up mirrors down in a zoomed page and stops at the top of that page`() {
        assertEquals(-900, move(false, StepPage(0, -2000, 1000)))
        assertEquals(-300, move(false, StepPage(0, -300, 2700)))
        assertEquals("a previous page taller than the area: one full step into it", -900, move(false, StepPage(1, 0, 3000), heights = { 3000 }))
    }

    @Test fun `nothing laid out moves nothing`() {
        assertEquals(0, move(true))
        assertEquals(0, VolumeKeyStep.move(listOf(StepPage(0, 0, 100)), 1, 0, 100, 3, 24, true) { 100 })
    }
}

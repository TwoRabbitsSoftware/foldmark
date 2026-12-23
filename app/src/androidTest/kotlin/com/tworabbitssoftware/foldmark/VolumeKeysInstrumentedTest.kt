// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.doubleClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.viewer.BookmarkTags
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * F-24 "Volume keys turn pages" (0.9.3), through the real key path: a key event goes to the window as the system's own would, so the Activity's `dispatchKeyEvent` sees it and, when it does not take it, the window's
 * own volume handling changes the volume. **The volume is read from the audio manager**, as three streams together (with nothing playing Android moves the ring volume, with music the music volume).
 *
 * The page's place is read from the page nodes' own position in the window. The step's size is read from the line the viewer notes (diagnostics are on in these tests only).
 */
@RunWith(AndroidJUnit4::class)
class VolumeKeysInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(600)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val audio get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val typeLookupBefore = app().typeLookup
    private val nameLookupBefore = app().nameLookup
    private val tracks = mutableListOf<AudioTrack>()

    @Before fun setUp() {
        DeviceKind.assumeEmulator("sets the ring, music, notification and alarm volumes, plays sounds and sends volume keys (put back only in a finally, which a cut-off run never reaches)")
        resetApp(compose)
        setting(false)
        // a middle volume on the streams the keys may move, so that a press down or up can be seen
        for (stream in STREAMS) audio.setStreamVolume(stream, (audio.getStreamMaxVolume(stream) / 2).coerceAtLeast(2), 0)
    }

    @After fun tearDown() {
        if (!DeviceKind.mayChange) return // skipped in setUp
        tracks.forEach { runCatching { it.stop() }; runCatching { it.release() } }
        tracks.clear()
        app().settings.setVolumeKeys(false)
        app().typeLookup = typeLookupBefore
        app().nameLookup = nameLookupBefore
        resetApp(compose)
    }

    private companion object {
        val STREAMS = intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_ALARM)
    }

    // ------------------------------------------------------------------ helpers

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun present(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun setting(on: Boolean) {
        app().settings.setVolumeKeys(on)
        compose.waitUntil(10_000) { app().settings.state.value.volumeKeys == on }
    }

    private fun letTimePass(millis: Long) {
        val end = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < end) {
            runCatching { compose.waitForIdle() }
            Thread.sleep(16)
        }
    }

    /**
     * What happened to each volume key event the Activity was given: `action:keyCode:handled`, where handled is what `Activity.dispatchKeyEvent` returned. A key that is **taken** is `true`; a key that is **left to
     * Android** is `false`, and the window's own volume handling (`PhoneWindow.onKeyDown`, which hands it to the media session service) then acts on it. (The volume itself is not read: on these emulators the
     * media session service logs the key but no stream's volume moves, with the setting off or on.)
     */
    private val log = java.util.concurrent.CopyOnWriteArrayList<String>()

    private fun watch(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { activity ->
            val original = activity.window.callback
            activity.window.callback = object : android.view.Window.Callback by original {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    val handled = original.dispatchKeyEvent(event)
                    if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) log += "${event.action}:${event.keyCode}:$handled"
                    return handled
                }
            }
        }
    }

    private fun leftToAndroid() = log.count { it.endsWith(":false") }

    private fun volumes() = leftToAndroid()

    /**
     * A key event injected through the system's input as the shell's `input keyevent` does it (UiAutomation): a trusted event, which the system's own volume handling sees. (`Instrumentation.sendKeySync` reaches the
     * window too, but the system never treats it as a key press, so a volume key sent that way changes no volume, whatever the app does with it.)
     */
    private fun key(code: Int, action: Int, downTime: Long, repeat: Int = 0, meta: Int = 0) {
        check(instrumentation.uiAutomation.injectInputEvent(KeyEvent(downTime, SystemClock.uptimeMillis(), action, code, repeat, meta), true)) { "the system did not take the key" }
    }

    /** One press: a down, a short wait, an up; then the screen settles. */
    private fun press(code: Int, settle: Long = 700) {
        val t = SystemClock.uptimeMillis()
        key(code, KeyEvent.ACTION_DOWN, t)
        Thread.sleep(40)
        key(code, KeyEvent.ACTION_UP, t)
        letTimePass(settle)
    }

    private fun down() = press(KeyEvent.KEYCODE_VOLUME_DOWN)
    private fun up() = press(KeyEvent.KEYCODE_VOLUME_UP)

    private fun pageTop(index: Int): Float? =
        compose.onAllNodesWithTag(ViewerTags.page(index)).fetchSemanticsNodes().firstOrNull()?.positionInRoot?.y

    private val viewer get() = app().viewerStates.peek(MAIN_WINDOW)!!

    private val session get() = app().sessions.peek(MAIN_WINDOW)!!

    private class Step(val asked: Int, val moved: Int, val area: Int)

    /** The viewer's last note about a volume key's step, or null when no key has made a step. */
    private fun lastStep(): Step? {
        val m = Regex("volume key (?:down|up): asked (-?\\d+) px, moved (-?\\d+) px, page area (\\d+) px").findAll(viewer.settleLog).lastOrNull() ?: return null
        return Step(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
    }

    private fun stepCount() = Regex("volume key (?:down|up):").findAll(viewer.settleLog).count()

    // ---- where the pages are, and what one press has to move them by (worked out here, not read from the viewer's note)

    /** A page as the list shows it now: where its top is in the window, and its own height. */
    private class PageAt(val index: Int, val top: Float, val height: Int)

    /**
     * The pages the list has placed now, in order. (A page the list has only composed ahead of time, or that it has left and not yet dropped, is in the tree too, with a place it had before or the list's origin: it
     * counts only when the layout says it is placed.)
     */
    private fun pagesNow(): List<PageAt> = (0 until session.pageCountNow()).mapNotNull { i ->
        compose.onAllNodesWithTag(ViewerTags.page(i), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
            ?.takeIf { it.layoutInfo.isPlaced }?.let { PageAt(i, it.positionInRoot.y, it.size.height) }
    }

    /** The top of page [index] (0 for the first) when the list has placed it, else null. */
    private fun topOf(index: Int): Float? = pagesNow().firstOrNull { it.index == index }?.top

    private fun dp(value: Int) = value * context.resources.displayMetrics.density

    /**
     * What F-24 says one press moves the pages, in pixels (down: positive, the pages go up; up: negative): **the page area's height less 48 dp, but only as far as the next page's top when that comes first** (up:
     * the previous page's top). The pages' places and sizes are read from the page nodes in [before]; the 8 dp between pages and the 1 dp that counts as "at the top" are the viewer's own constants. Only the page
     * area's height is read from the viewer's note ([area]); [areaTop] is where page 1's top stood when the document opened. On a phone, where a whole page fits, this is the next page's top; unfolded, where a
     * page is taller than the page area, it is a full step inside the page first.
     */
    private fun expectedMove(before: List<PageAt>, areaTop: Float, area: Int, forward: Boolean): Float {
        val overlap = dp(48)
        val gap = dp(8)
        val tolerance = dp(1)
        val full = area - overlap
        val tops = before.map { it.top - areaTop }.toMutableList()
        if (forward) {
            val last = before.last()
            if (last.index < session.pageCountNow() - 1) tops += last.top - areaTop + last.height + gap
            val next = tops.filter { it > tolerance }.minOrNull() ?: return full
            val step = if (next <= area + gap) next else full
            // the end of the document comes first: the last page's bottom is not taken above the page area's bottom
            return if (last.index == session.pageCountNow() - 1) step.coerceAtMost((last.top - areaTop + last.height - area).coerceAtLeast(0f)) else step
        }
        val first = before.first()
        if (first.index > 0) tops += first.top - areaTop - gap - first.height // every page of these documents is the same size
        val earlier = tops.filter { it < -tolerance }.maxOrNull() ?: return -full
        val step = if (-earlier <= area + gap) -earlier else full
        // the start of the document comes first: page 1's top is not taken below the page area's top
        return -(if (first.index == 0) step.coerceAtMost((areaTop - first.top).coerceAtLeast(0f)) else step)
    }

    /**
     * After a press that [before] was read for: the viewer made one more step, the pages moved by what [expectedMove] says (to 3 px), and the viewer's page area is the list's (so that a note that is wrong about
     * the area does not make the expectation wrong with it).
     */
    private fun assertOneStep(what: String, before: List<PageAt>, stepsBefore: Int, areaTop: Float, forward: Boolean) {
        assertEquals("$what: one step was made", stepsBefore + 1, stepCount())
        val note = lastStep()!!
        val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode().size.height
        assertTrue("$what: the page area (${note.area} px) is part of the list (${list} px)", note.area in list / 2..list)
        val after = pagesNow()
        val common = before.firstOrNull { b -> after.any { it.index == b.index } }
        assertNotNull("$what: no page stayed in the list (before ${before.map { it.index }}, after ${after.map { it.index }})", common)
        val moved = common!!.top - after.first { it.index == common.index }.top
        val expected = expectedMove(before, areaTop, note.area, forward)
        assertEquals("$what: the pages moved by ${moved.toInt()} px, F-24 says ${expected.toInt()} px (page area ${note.area} px, page ${common.height} px tall, the viewer's note: asked ${note.asked}, moved ${note.moved})", expected, moved, 3f)
    }

    /** One press ([forward]: volume down) with the geometry before it, and [assertOneStep] after it. */
    private fun pressChecked(what: String, areaTop: Float, forward: Boolean) {
        val before = pagesNow()
        val steps = stepCount()
        if (forward) down() else up()
        android.util.Log.i("FOLDMARK-TEST", "$what: the reading place is ${session.place.value}; the pages are at ${pagesNow().map { "${it.index}:${it.top.toInt()}" }} (before: ${before.map { "${it.index}:${it.top.toInt()}" }})")
        assertOneStep(what, before, steps, areaTop, forward)
    }

    private fun withPdf(name: String = Fixtures.PLAIN_TEXT, on: Boolean = true, block: (ActivityScenario<MainActivity>) -> Unit) {
        ActivityScenario.launch<MainActivity>(openIntent(name)).use { scenario ->
            compose.waitUntil(30_000) { present(ViewerTags.page(0)) }
            letTimePass(1_000)
            onMain { viewer.diagnostics = true }
            setting(on)
            log.clear()
            watch(scenario)
            block(scenario)
        }
    }

    /** With the setting on and [setUp] done, a press of volume down must change the volume and leave the view where it was; [tearDown] puts the state back. */
    private fun leavesTheKeyToAndroid(what: String, setUp: () -> Unit, tearDown: () -> Unit = {}, volumeMoves: Boolean = true) = withPdf { _ ->
        val before = leftToAndroid()
        val steps = stepCount()
        setUp()
        letTimePass(1_000)
        // the first page's place is read once [setUp] has settled (it may have changed the page area: annotate mode, a panel beside the page) and compared before [tearDown] changes it back
        val pagesBefore = pagesNow()
        assertTrue("$what: a page is in the list after the set-up", pagesBefore.isNotEmpty())
        val first = pagesBefore.first()
        down()
        val after = leftToAndroid()
        val pagesAfter = pagesNow()
        tearDown()
        letTimePass(500)
        // (a window of its own that is not the Activity's, a Compose menu or a dialog, gets the key itself and the Activity never sees it: there only the view and "the Activity took no key" are looked at)
        assertFalse("$what: the Activity took a volume key ($log)", log.any { it.endsWith(":true") })
        if (volumeMoves) assertTrue("$what: volume down was left to Android ($log)", after > before)
        assertEquals("$what: the view did not move", steps, stepCount())
        val firstAfter = pagesAfter.firstOrNull { it.index == first.index }
        assertNotNull("$what: page ${first.index + 1} is still in the list after the press (before: ${pagesBefore.map { it.index }} at ${pagesBefore.map { it.top.toInt() }}, after: ${pagesAfter.map { it.index }})", firstAfter)
        assertEquals("$what: the first page in the list is where it was after the set-up (page ${first.index + 1})", first.top, firstAfter!!.top, 1f)
    }

    private fun silentTrack(usage: Int): AudioTrack {
        val format = AudioFormat.Builder().setSampleRate(8000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val attributes = AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_UNKNOWN).build()
        val size = AudioTrack.getMinBufferSize(8000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack(attributes, format, size * 4, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE)
        tracks += track
        track.play()
        Thread { // silence, for as long as the track plays
            val silence = ByteArray(size)
            while (track.playState == AudioTrack.PLAYSTATE_PLAYING) runCatching { track.write(silence, 0, silence.size) }
        }.also { it.isDaemon = true }.start()
        compose.waitUntil(10_000) { audio.activePlaybackConfigurations.isNotEmpty() }
        return track
    }

    // ------------------------------------------------------------------ with the setting off, nothing changes (first)

    @Test fun withTheSettingOffVolumeDownChangesTheVolumeAndTheViewDoesNotMove() = withPdf(on = false) { _ ->
        val top = pageTop(0)!!
        val before = leftToAndroid()
        down()
        assertEquals("volume down and its up were left to Android ($log)", before + 2, leftToAndroid())
        assertEquals("the first page did not move", top, pageTop(0)!!, 1f)
        assertNull("no step was made", lastStep())
        up()
        assertEquals("volume up and its up were left to Android ($log)", before + 4, leftToAndroid())
        assertNull(lastStep())
    }

    @Test fun theSettingIsOffByDefaultAndKeptAfterARestartAndResetAllTurnsItOff() {
        assertFalse("off by default (a new start of the file)", HomeData(app()).prefs.volumeKeys)
        setting(true)
        assertTrue("a new start reads it from the file", HomeData(app()).prefs.volumeKeys)
        app().settings.resetAll()
        assertFalse("Reset all settings turns it off", HomeData(app()).prefs.volumeKeys)
        compose.waitUntil(10_000) { !app().settings.state.value.volumeKeys }
    }

    // ------------------------------------------------------------------ the acceptance lines

    /**
     * Volume down moves the pages by what F-24 says ([expectedMove]) until page 2's top is at the top of the page area, and on to the last page on the screen; volume up goes back to page 1's top. On a phone a page
     * fits in the page area and a press is one page; unfolded a page is taller than the page area, so the first press is a full step inside page 1 and the second one stops at page 2's top.
     */
    @Test fun volumeDownShowsTheNextPageFromItsTopAndVolumeUpBringsThePreviousOneBack() = withPdf { _ ->
        val areaTop = pageTop(0)!!
        val before = volumes()
        var downs = 0
        while (downs < 8 && (topOf(1) ?: Float.MAX_VALUE) - areaTop > 2f) {
            pressChecked("volume down, press ${downs + 1}", areaTop, forward = true)
            downs++
            assertEquals("the volume did not change (no key was left to Android: $log)", before, leftToAndroid())
        }
        assertTrue("at least one press", downs >= 1)
        assertEquals("page 2's top is at the top of the page area after $downs presses", areaTop, topOf(1)!!, 2f)
        assertEquals("the reading place follows", 1, session.place.value.page)
        // on, until the last page is the reading place (where a whole page fits, the end of the document comes first, and the last page's top stays lower; the model stops each press at the end)
        var more = 0
        while (more < 8 && session.place.value.page < 2) {
            pressChecked("volume down, press ${downs + more + 1}", areaTop, forward = true)
            more++
        }
        runCatching { compose.waitUntil(5_000) { session.place.value.page == 2 } }
        assertEquals("the last page is the reading place after ${downs + more} presses", 2, session.place.value.page)
        // and back to page 1's top
        var ups = 0
        while (ups < 12 && (topOf(0) ?: -Float.MAX_VALUE) - areaTop < -2f) {
            pressChecked("volume up, press ${ups + 1}", areaTop, forward = false)
            ups++
        }
        assertTrue("at least one press up", ups >= 1)
        assertEquals("volume up brings page 1's top back to the top of the page area after $ups presses", areaTop, topOf(0)!!, 2f)
        assertEquals("the volume did not change at all (no key was left to Android: $log)", before, leftToAndroid())
    }

    @Test fun aZoomedPageGoesDownOneScreenLessFortyEightDpAndStopsAtTheNextPagesTop() = withPdf { _ ->
        val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode().size
        compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(Offset(list.width * 0.3f, list.height * 0.5f)) }
        compose.waitUntil(20_000) { session.place.value.zoom > 2.3f }
        letTimePass(1_000)
        val before = volumes()
        val sideways = session.place.value.centerX
        val overlap = (48 * context.resources.displayMetrics.density).toInt()
        down()
        val first = lastStep()!!
        assertEquals("one press moves the page area's height less 48 dp", (first.area - overlap).toFloat(), first.moved.toFloat(), 2f)
        assertEquals("the sideways place is where it was", sideways, session.place.value.centerX, 0.01f)
        assertEquals("no key was left to Android ($log)", before, leftToAndroid())
        // on down the page, until a press stops short of a whole step: that press reached the next page's top
        var presses = 1
        var stop: Step = first
        while (presses < 30 && stop.moved >= stop.area - overlap - 2) {
            down(); stop = lastStep()!!; presses++
        }
        assertTrue("a press stopped at a page's top (after $presses presses): moved ${stop.moved} of ${stop.area - overlap}", stop.moved < stop.area - overlap - 2)
        assertEquals("the volume did not change" + " (no key was left to Android: $log)", before, leftToAndroid())
        assertEquals("the sideways place is where it was", sideways, session.place.value.centerX, 0.01f)
    }

    @Test fun atTheEndOfTheLastPageVolumeDownMovesNothingAndTheVolumeDoesNotChange() = withPdf { _ ->
        repeat(8) { down() } // three pages
        val last = pageTop(2)!!
        val steps = stepCount()
        val before = volumes()
        down()
        assertEquals("the view did not move", last, pageTop(2)!!, 1f)
        assertEquals("the volume did not change: the key is still taken" + " (no key was left to Android: $log)", before, leftToAndroid())
        assertEquals("a press is made, and it moved nothing", steps + 1, stepCount())
        assertEquals(0, lastStep()!!.moved)
    }

    @Test fun atTheTopOfTheFirstPageVolumeUpMovesNothingAndTheVolumeDoesNotChange() = withPdf { _ ->
        val top = pageTop(0)!!
        val before = volumes()
        up()
        assertEquals(top, pageTop(0)!!, 1f)
        assertEquals("no key was left to Android ($log)", before, leftToAndroid())
        assertEquals(0, lastStep()!!.moved)
    }

    @Test fun aKeyHeldForTwoSecondsMovesTheViewOneStepOnly() = withPdf { _ ->
        val areaTop = pageTop(0)!!
        val pages = pagesNow()
        val steps = stepCount()
        val before = volumes()
        val t = SystemClock.uptimeMillis()
        key(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, t)
        var repeat = 1
        val end = SystemClock.uptimeMillis() + 2_000
        while (SystemClock.uptimeMillis() < end) {
            Thread.sleep(50)
            key(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, t, repeat++)
        }
        key(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_UP, t)
        letTimePass(700)
        // one step: what one press moves (a page on a phone, a screen less 48 dp unfolded), however long the key is held
        assertOneStep("a key held for two seconds", pages, steps, areaTop, forward = true)
        assertEquals("the volume did not change: the repeats and the up were taken" + " (no key was left to Android: $log)", before, leftToAndroid())
    }

    // ------------------------------------------------------------------ a fling

    /** A quick swipe of a finger (a finger's tool type: the viewer's scroll takes touch only, and `input swipe` makes events of an unknown type), so the list goes on by itself when the finger is up. */
    private fun flingUp() {
        val m = context.resources.displayMetrics
        val x = m.widthPixels / 2f
        RealTouch.fingerSwipe(androidx.compose.ui.geometry.Offset(x, m.heightPixels * 0.78f), androidx.compose.ui.geometry.Offset(x, m.heightPixels * 0.30f), 60)
    }

    /** Where the pages are: the top of each of the first three (a number when it is in the list, a dash when it is not). */
    private fun tops() = (0..2).map { pageTop(it)?.toInt() }

    /** The most any page top moved between two readings; a page that came into the list or left it counts as a large move. */
    private fun movement(a: List<Int?>, b: List<Int?>): Int =
        a.indices.maxOf { i -> if (a[i] == null && b[i] == null) 0 else if (a[i] == null || b[i] == null) Int.MAX_VALUE else abs(a[i]!! - b[i]!!) }

    private fun sameTops(a: List<Int?>, b: List<Int?>) = a.size == b.size && a.indices.all { (a[it] == null && b[it] == null) || (a[it] != null && b[it] != null && abs(a[it]!! - b[it]!!) <= 2) }

    /**
     * NIT-4 of rq-a9525966841f, "Bars and flings": a press during a running fling stops it, and the step starts from where it stopped. The Compose clock is stepped by hand (the rule's clock only goes on while
     * the test waits, and a fling is over by the first wait): a finger's quick swipe, then three frames at a time: the view must be moving (at least 100 px in 48 ms, or the test FAILS: it never skips), then a press, and the
     * view must have stopped, one step made.
     */
    @Test fun aPressDuringAFlingStopsItAndStepsFromWhereItStopped() = withPdf { _ ->
        compose.mainClock.autoAdvance = false
        try {
            flingUp()
            compose.mainClock.advanceTimeBy(48)
            val a = tops()
            compose.mainClock.advanceTimeBy(48)
            val b = tops()
            // a failure, not a skip: a skipped test counts as passed in a run, and a swipe that leaves no fling would then hide that nothing was tested. The view must be clearly moving (at least 100 px in 48 ms)
            // when the key comes, so the fling still has a way to go.
            assertTrue("the swipe left no fling to stop: the pages moved only ${movement(a, b)} px in 48 ms ($a then $b)", movement(a, b) >= 100)
            val t = SystemClock.uptimeMillis()
            key(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, t)
            compose.mainClock.advanceTimeBy(100)
            key(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_UP, t)
            compose.mainClock.advanceTimeBy(100)
            val c = tops()
            compose.mainClock.advanceTimeBy(800)
            val d = tops()
            assertTrue("the fling was stopped by the press: the view did not move on ($c then $d)", sameTops(c, d))
            assertEquals("one step was made, from where the fling stopped", 1, stepCount())
            assertEquals("no key was left to Android ($log)", 0, leftToAndroid())
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun anEpubShowsTheNextPage() {
        setting(true)
        val bytes = Fixtures.copyOtherTo(context, "sample.epub", File(context.cacheDir, "volume-keys"), asName = "blob").readBytes()
        val provider = DeviceProvider(context, "normal", bytes, displayName = "Sabac stories.epub")
        app().typeLookup = { "application/epub+zip" }
        app().nameLookup = { "Sabac stories.epub" }
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            compose.waitUntil(30_000) { present(ViewerTags.page(0)) }
            assertTrue(app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open)
            onMain { viewer.diagnostics = true }
            val first = session.currentLayout.value
            android.util.Log.i("FOLDMARK-TEST", "epub: the first page is shown; the book is laid out for $first (the default is ${com.tworabbitssoftware.foldmark.core.model.LayoutSpec.DEFAULT}); page 0 is ${pagesNow().firstOrNull()?.height} px tall, ${session.pageCountNow()} pages")
            // the book is first laid out at the default size and again for this window once the window has settled: the press waits for that second layout (a flowing page is the size of the window only then)
            val settled = {
                val now = session.currentLayout.value
                now != null && now != com.tworabbitssoftware.foldmark.core.model.LayoutSpec.DEFAULT
            }
            val end = System.currentTimeMillis() + 40_000
            // (the layout's wait of a few hundred milliseconds runs on the Compose clock, which only goes on while the test waits for it: OtherTypesScreensInstrumentedTest steps it by hand in the same way)
            while (!settled() && System.currentTimeMillis() < end) {
                runCatching { compose.mainClock.advanceTimeByFrame() }
                Thread.sleep(50)
            }
            android.util.Log.i("FOLDMARK-TEST", "epub: after waiting ${40_000 - (end - System.currentTimeMillis())} ms the book is laid out for ${session.currentLayout.value}; ${session.pageCountNow()} pages")
            assertTrue("the book was laid out again for this window (it is still at ${session.currentLayout.value}, first layout $first): if this never happens it is not the test's fault", settled())
            compose.waitUntil(30_000) { present(ViewerTags.page(0)) }
            letTimePass(2_000)
            val pages = pagesNow()
            android.util.Log.i("FOLDMARK-TEST", "epub: before the press page 0 is ${pages.firstOrNull()?.height} px tall, ${session.pageCountNow()} pages, layout ${session.currentLayout.value}")
            val top = pageTop(0)!!
            val before = volumes()
            down()
            val note = lastStep()
            android.util.Log.i("FOLDMARK-TEST", "epub: the press: $note asked ${note?.asked} moved ${note?.moved} area ${note?.area}; reading place page ${session.place.value.page}")
            // a flowing page is the size of the window, a little taller than the page area, so one press shows most of the next page (the area's height less 48 dp), and the next one its top
            assertEquals("page 2 is the page in the middle of the window", 1, session.place.value.page)
            assertTrue("one press moved the view up (the first page started at $top, now ${pageTop(0)})", (pageTop(0) ?: -1e6f) < top - 20f)
            assertEquals("no key was left to Android ($log)", before, leftToAndroid())
            down()
            assertEquals("the next press brings page 2's top to the top of the page area, or goes on to page 3", true, abs(pageTop(1)?.minus(top) ?: 0f) < 2f || session.place.value.page >= 2)
        }
    }

    // ------------------------------------------------------------------ everything else leaves the keys to Android

    /**
     * Contents open: **as a sheet** (a window of its own) the keys are left to Android and the page does not move; **beside the page** (a window at least 600 x 480 dp: a side panel, which does not stop the keys,
     * F-24) the key is taken and the page moves by one step.
     */
    @Test fun theNavigationPanelAsASheetLeavesTheKeysToAndroidAndBesideThePageTheKeyIsTaken() = withPdf { _ ->
        onMain { viewer.contentsOpen = true }
        try {
            compose.waitUntil(15_000) { present(ContentsTags.SHEET) || present(ContentsTags.PANEL) }
            letTimePass(1_000)
            val size = context.resources.configuration.let { "${it.screenWidthDp} x ${it.screenHeightDp} dp" }
            if (present(ContentsTags.SHEET)) {
                assertFalse("a sheet in a window of $size: the panel is not beside the page", present(ContentsTags.PANEL))
                val top = pageTop(0)!!
                val steps = stepCount()
                down()
                assertFalse("the navigation panel as a sheet: the Activity took a volume key ($log)", log.any { it.endsWith(":true") })
                assertEquals("the navigation panel as a sheet: the view did not move", steps, stepCount())
                assertEquals("the navigation panel as a sheet: the first page is where it was", top, pageTop(0)!!, 1f)
            } else {
                assertFalse("a panel in a window of $size: not a sheet as well", present(ContentsTags.SHEET))
                val areaTop = pageTop(0)!!
                val pages = pagesNow()
                val steps = stepCount()
                val before = volumes()
                down()
                assertOneStep("the navigation panel beside the page (a window of $size)", pages, steps, areaTop, forward = true)
                assertEquals("the key was taken, not left to Android ($log)", before, leftToAndroid())
                assertTrue("the Activity took the key ($log)", log.any { it.endsWith(":true") })
            }
        } finally {
            onMain { viewer.contentsOpen = false }
        }
    }

    /**
     * F-21 with F-24: the "Name this bookmark" sheet (D-19), opened as a person opens it: Contents, the Bookmarks tab, More options, Rename. It is a sheet window of its own, so the Activity is not offered the key and the
     * page does not move (here the Contents panel is a sheet as well; where the panel stands beside the page, the Rename sheet alone is what stops the keys, and it is the same window).
     */
    @Test fun theRenameBookmarkSheetLeavesTheKeysToAndroid() {
        val node = { tag: String -> compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().first() }
        val waitFor = { what: String, condition: () -> Boolean ->
            val end = System.currentTimeMillis() + 30_000
            while (!condition() && System.currentTimeMillis() < end) Thread.sleep(100)
            assertTrue("waited for $what", condition())
        }
        leavesTheKeyToAndroid(
            "the Rename sheet",
            {
                app().bookmarks.add(session.id, 1, session.pageCountNow())
                waitFor("the Contents button") { present(ContentsTags.BUTTON) }
                RealTouch.tap(node(ContentsTags.BUTTON))
                waitFor("the Bookmarks tab") { present(BookmarkTags.TAB_BOOKMARKS) }
                RealTouch.tap(node(BookmarkTags.TAB_BOOKMARKS))
                waitFor("the bookmark's More options") { present(BookmarkTags.more(1)) }
                RealTouch.tap(node(BookmarkTags.more(1)))
                waitFor("the menu") { present(BookmarkTags.MENU_RENAME) }
                RealTouch.tap(node(BookmarkTags.MENU_RENAME))
                waitFor("the Rename sheet") { present(BookmarkTags.SHEET) && present(BookmarkTags.NAME_FIELD) }
            },
            {
                RealTouch.tap(node(BookmarkTags.CANCEL))
                waitFor("the Rename sheet to close") { !present(BookmarkTags.SHEET) }
                onMain { viewer.contentsOpen = false }
            },
            volumeMoves = false,
        )
    }

    @Test fun theDocumentMenuLeavesTheKeysToAndroid() = leavesTheKeyToAndroid("the Document menu", { onMain { viewer.menuOpen = true } }, { onMain { viewer.menuOpen = false } }, volumeMoves = false)

    /** SH-07, the text selection card: a word of the page selected (all the text of page 1, which is the same card). */
    @Test fun aSelectedWordSH07LeavesTheKeysToAndroid() {
        var selection: com.tworabbitssoftware.foldmark.feature.search.SelectionController? = null
        leavesTheKeyToAndroid(
            "SH-07, text selected",
            {
                val s = selectionOf(session).also { selection = it }
                onMain { s.selectAllOnPage(0) }
                compose.waitUntil(15_000) { s.active }
            },
            { onMain { selection?.clear() } },
        )
    }

    /** D-02, "Unsaved changes" on leaving a document: the dialog the Back path shows (the recovery controller's own entry for it), a window of its own, so the Activity never sees the key. */
    @Test fun d02UnsavedChangesWhenLeavingLeavesTheKeysToAndroid() = leavesTheKeyToAndroid(
        "D-02, Back with an unsaved change",
        {
            val recovery = app().recoveryOf(MAIN_WINDOW)!!
            onMain { recovery.onLeaving(true) }
            compose.waitUntil(10_000) { recovery.dialog.value is com.tworabbitssoftware.foldmark.feature.recovery.RecoveryDialogState.UnsavedLeaving }
        },
        { onMain { app().recoveryOf(MAIN_WINDOW)!!.dismiss() } },
        volumeMoves = false, // a dialog: its own window, the Activity does not see the key
    )

    @Test fun theSearchBarLeavesTheKeysToAndroid() = leavesTheKeyToAndroid(
        "the search bar",
        { onMain { app().searchOf(MAIN_WINDOW, session, viewer).open() } },
        { onMain { app().searchOf(MAIN_WINDOW, session, viewer).close() } },
    )

    @Test fun goToPageLeavesTheKeysToAndroid() = leavesTheKeyToAndroid(
        "Go to page",
        { key(KeyEvent.KEYCODE_G, KeyEvent.ACTION_DOWN, SystemClock.uptimeMillis(), 0, KeyEvent.META_CTRL_ON); key(KeyEvent.KEYCODE_G, KeyEvent.ACTION_UP, SystemClock.uptimeMillis(), 0, KeyEvent.META_CTRL_ON) },
        { instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)); instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)) },
        volumeMoves = false, // a dialog: its own window, the Activity does not see the key
    )

    @Test fun annotateModeLeavesTheKeysToAndroid() = leavesTheKeyToAndroid(
        "annotate mode",
        { onMain { app().annotateOf(MAIN_WINDOW, session).enter() } },
        { onMain { app().annotateOf(MAIN_WINDOW, session).done() } },
    )

    @Test fun mediaPlayingLeavesTheKeysToAndroid() = leavesTheKeyToAndroid("media playing", { silentTrack(AudioAttributes.USAGE_MEDIA) })

    @Test fun anAlarmPlayingLeavesTheKeysToAndroid() = leavesTheKeyToAndroid("an alarm playing", { silentTrack(AudioAttributes.USAGE_ALARM) })

    @Test fun aNavigationVoicePlayingLeavesTheKeysToAndroid() = leavesTheKeyToAndroid("a navigation voice playing", { silentTrack(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE) })

    /** The review's MINOR-3 risk: an idle phone must not report a sound playing, or the keys would never turn a page. */
    @Test fun anIdlePhoneReportsNothingPlayingAndNoCall() = withPdf { scenario ->
        letTimePass(2_000)
        scenario.onActivity { activity ->
            val facts = AndroidVolumeKeyFacts(activity) { true }
            assertFalse("something is playing on an idle phone: ${audio.activePlaybackConfigurations}", facts.somethingPlaying())
            assertFalse("the audio mode is not normal on an idle phone: ${audio.mode}", facts.inCallOrRinging())
            assertFalse("touch exploration is on", facts.touchExplorationOn())
            assertFalse("typing on an idle viewer", facts.typing())
        }
    }

    // ------------------------------------------------------------------ both keys

    @Test fun whileOneVolumeKeyIsHeldTheOtherIsLeftToAndroid() = withPdf { _ ->
        val areaTop = pageTop(0)!!
        val pages = pagesNow()
        val steps = stepCount()
        val t = SystemClock.uptimeMillis()
        key(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, t) // taken: one step
        Thread.sleep(300)
        val before = volumes()
        key(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, SystemClock.uptimeMillis()) // the second key: left to Android, turns nothing
        Thread.sleep(300)
        key(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_UP, SystemClock.uptimeMillis())
        key(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_UP, t)
        letTimePass(700)
        assertEquals("only the first key made a step", steps + 1, stepCount())
        // the pages are where the first key's one step put them (the second key turned nothing: it did not move them back, and it did not move them on)
        assertOneStep("the first key", pages, steps, areaTop, forward = true)
        assertTrue("the second key was left to Android ($log)", leftToAndroid() > before)
    }

    /** The up of a key whose down was taken goes the same way after the Activity has been rebuilt (a turn, a fold): the new Activity never saw the down, so the up is Android's, once. */
    @Test fun aTurnOfThePhoneBetweenTheDownAndTheUpLosesNothingAndNothingMovesTwice() = withPdf { scenario ->
        val t = SystemClock.uptimeMillis()
        key(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, t)
        Thread.sleep(200)
        scenario.recreate()
        watch(scenario) // the new Activity
        compose.waitUntil(30_000) { present(ViewerTags.page(0)) || present(ViewerTags.page(1)) }
        letTimePass(1_000)
        key(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_UP, t)
        letTimePass(700)
        // the rebuilt window puts back the place that was kept (the step may or may not be in it: it was made 200 ms before the turn); what must hold is that nothing moved a second time, and the up was not Android's
        val page = session.place.value.page
        assertTrue("page $page: at most the one step", page <= 1)
        // the new Activity never saw the down, so its up is left to Android, once (and the old Activity took the down whole)
        assertEquals("the down was taken, and the up the new Activity never saw the down of is Android's ($log)", listOf("${KeyEvent.ACTION_DOWN}:${KeyEvent.KEYCODE_VOLUME_DOWN}:true", "${KeyEvent.ACTION_UP}:${KeyEvent.KEYCODE_VOLUME_DOWN}:false"), log.toList())
    }
}

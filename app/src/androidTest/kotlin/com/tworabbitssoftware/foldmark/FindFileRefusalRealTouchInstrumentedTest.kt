// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryDialogState
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import com.tworabbitssoftware.foldmark.testing.scenarios.Crash
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

/**
 * D-17's Find file when the new place already has a document with unfinished work (cycle 38, F-03 "One document per file"): it is refused, in 04's words, and the
 * refusal's OK is reached with a real touch (plan section 5), under 3-button navigation, in portrait and in landscape. Home's own refusal is in
 * [HomeRealTouchInstrumentedTest].
 */
@RunWith(AndroidJUnit4::class)
class FindFileRefusalRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s, not after the guard (tk-f42c2aa7c944; a display turn can leave Espresso.onIdle waiting for ever). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val plain: ByteArray by lazy { context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() } }

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun waitUntil(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            runCatching { compose.mainClock.advanceTimeByFrame() } // the v2 rule: the screen's coroutines run only while the test moves the Compose clock
            Thread.sleep(100)
        }
    }

    private fun idOf(address: String) = DocumentIdentity.idOf(DocumentIdentity.of(address))

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun node(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().first()

    private fun closeSession() = compose.blockingWithClock {
        app().sessions.peek(MAIN_WINDOW)?.let {
            it.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().viewerStates.release(MAIN_WINDOW)
    }

    private fun openedSession() = run {
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        app().sessions.peek(MAIN_WINDOW)!!
    }

    /** A file with a pending save (a Save killed right after its journal was written), closed again. */
    private fun fileWithAPendingSave(): Pair<DeviceProvider, DocumentId> {
        val armed = AtomicBoolean(false)
        app().saveObserver = object : SaveObserver {
            override fun step(name: String) {
                if (armed.get() && name == "after-journal") throw Crash("killed after the journal")
            }
        }
        val provider = DeviceProvider(context, "normal", plain)
        val id = idOf(provider.address)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        val session = openedSession()
        waitUntil("the recent list knows the file") { app().home.store.entry(id)?.pageCount == 3 }
        compose.blockingWithClock { app().editLedgers.forDocument(id).append(EditOp.AddHighlight(0, emptyList(), 0xFFFFFF00.toInt())) }
        armed.set(true)
        try {
            compose.blockingWithClock { app().saverOf(MAIN_WINDOW)!!.save() }
            fail("expected a kill")
        } catch (_: Crash) {
        }
        armed.set(false)
        check(session.id == id)
        closeSession()
        return provider to id
    }

    private fun refusal(landscape: Boolean) {
        // U: a pending save whose file is gone. V: another file with a document of its own with an unsaved change.
        val (a, idU) = fileWithAPendingSave()
        val b = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(b.address))
        val idV = idOf(b.address)
        waitUntil("V is open and listed") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open && app().home.store.entry(idV)?.pageCount == 3 }
        compose.blockingWithClock { app().editLedgers.forDocument(idV).append(EditOp.AddHighlight(0, emptyList(), 0xFFFFFF00.toInt())) }
        closeSession()
        a.setGone(true)
        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                RealTouch.awaitOrientation(scenario) // the display must really be in the orientation asked for (lesson landscape-tests-must-check-the-activity-is-landscape)
                compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
                app().openDocument(MAIN_WINDOW, Uri.parse(a.address), documentId = idU)
                openedSession()
                waitUntil("D-17 shows (the \"Not available\" form)") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Pending }
                compose.waitUntil(30_000) { exists(RecoveryTags.button("find")) }
                compose.waitForIdle()
                Thread.sleep(500)
                val safe = RealTouch.safeArea(scenario)
                // the dialog scrolls (landscape is short): Find file is scrolled to, as the user would, and then it must be clear of the bars
                runCatching { compose.onAllNodesWithTag(RecoveryTags.button("find"), useUnmergedTree = true).onFirst().performScrollTo() }
                compose.waitForIdle()
                RealTouch.assertClear("Find file in D-17", node(RecoveryTags.button("find")), safe)

                // a real touch on Find file: the system picker comes; the file V is "found" in it
                RealTouch.tap(node(RecoveryTags.button("find")))
                waitUntil("a system picker is in front") { RealTouch.foregroundPackage().let { it != null && it != context.packageName } }
                app().pickerRequests(MAIN_WINDOW).deliverFind(b.address)
                waitUntil("D-17 says Find file was refused") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.FindFileRefused }
                RealTouch.back() // out of the picker
                waitUntil("the app is in front again") { RealTouch.foregroundPackage() == context.packageName }
                compose.waitUntil(30_000) { exists(RecoveryTags.button("ok")) }
                compose.waitForIdle()
                Thread.sleep(500)
                RealTouch.assertClear("OK on the refusal", node(RecoveryTags.button("ok")), safe)
                assertTrue(
                    "04's sentence",
                    compose.onAllNodes(hasText("This file already has unsaved changes or an unfinished save in Foldmark. Open it from Home to finish them first."), useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty(),
                )
                RealTouch.tap(node(RecoveryTags.button("ok")))
                waitUntil("D-17 is back") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Pending }
                assertEquals("nothing moved", a.address, app().registry.entry(idU)!!.address)
                assertEquals(b.address, app().registry.entry(idV)!!.address)
            }
        }
    }

    @Test fun d17sFindFileRefusalHasAnOkARealTouchReachesWithThreeButtonNavigationInPortrait() = refusal(landscape = false)

    @Test fun d17sFindFileRefusalHasAnOkARealTouchReachesWithThreeButtonNavigationInLandscape() = refusal(landscape = true)
}

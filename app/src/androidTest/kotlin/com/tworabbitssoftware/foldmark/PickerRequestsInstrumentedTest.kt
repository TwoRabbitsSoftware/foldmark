// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.data.save.SaveOutcome
import com.tworabbitssoftware.foldmark.feature.recovery.PickerRequests
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryController
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryDialogState
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import com.tworabbitssoftware.foldmark.testing.scenarios.Harness
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * MAJ-6: a fold or a rotation while a picker is open. The Activity is rebuilt; the request that waits for the picker's result must not be lost, must not be
 * started twice, must end when no result can come any more, and must never hold the saver's lock while it waits.
 */
class PickerRequestsInstrumentedTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val original = TestPdf.build(pages = 3, padBytes = 4_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var harness: Harness? = null

    @After fun tearDown() {
        scope.cancel()
        harness?.close()
    }

    private fun waitFor(what: String, millis: Long = 20_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("timed out waiting for $what")
            Thread.sleep(20)
        }
    }

    private fun rig(timeoutMillis: Long = 60_000, copyDisplayName: suspend (String) -> String? = { null }): Triple<Harness, PickerRequests, RecoveryController> = runBlocking {
        val provider = DeviceProvider(context, "normal", original)
        val h = Harness(tmp.newFolder(), provider, original, patience = com.tworabbitssoftware.foldmark.data.save.Patience(quietMillis = 1_800, timeoutMillis = 40_000, pollMillis = 100), realLedger = true)
        harness = h
        h.openDocument()
        h.edit(1)
        val pickers = PickerRequests(timeoutMillis)
        val controller = RecoveryController(h.saver, h.session, scope, pickCopyTarget = { pickers.pickCopyTarget("Cacak (copy).pdf") }, findFile = { if (pickers.pickFile() != null) com.tworabbitssoftware.foldmark.feature.recovery.FindFileOutcome.Moved else com.tworabbitssoftware.foldmark.feature.recovery.FindFileOutcome.NotMoved }, copyDisplayName = copyDisplayName)
        Triple(h, pickers, controller)
    }

    @Test fun saveACopyStartedBeforeARotationCompletesAfterIt() {
        val (h, pickers, controller) = rig()
        val firstActivity = mutableListOf<String>()
        val token = pickers.attach(launchCopy = { firstActivity += it }, launchFind = {})
        controller.onSaveACopy()
        waitFor("the picker to be launched") { firstActivity.size == 1 }
        assertEquals("the name offered", "Cacak (copy).pdf", firstActivity[0])

        // the rotation: the first Activity is destroyed, a new one is built and attaches
        pickers.detach(token)
        val secondActivity = mutableListOf<String>()
        pickers.attach(launchCopy = { secondActivity += it }, launchFind = {})
        assertTrue("the request is still waiting", pickers.isWaiting())
        assertEquals("and the picker is not opened a second time", 0, secondActivity.size)

        // the user picks; the result reaches the new Activity's callback, which hands it to the request
        val target = h.provider.newDocument("Copy")
        pickers.deliverCopy(target)
        waitFor("the copy to be written") { h.provider.bytesOf(target).isNotEmpty() }
        waitFor("the request to end") { !pickers.isWaiting() }
        assertTrue("the copy is a complete PDF", TestPdf.looksComplete(h.provider.bytesOf(target)))
        assertEquals(RecoveryDialogState.None, controller.dialog.value)
        assertEquals("the user's file was not touched", 0, h.provider.writeSessions())
    }

    @Test fun aPickerRequestMadeWhileNoActivityIsThereLaunchesWhenOneArrives() {
        val (h, pickers, controller) = rig()
        controller.onSaveACopy() // no Activity at this moment (mid-rotation)
        waitFor("the request to wait") { pickers.isWaiting() }
        val launched = mutableListOf<String>()
        pickers.attach(launchCopy = { launched += it }, launchFind = {})
        assertEquals(listOf("Cacak (copy).pdf"), launched)
        pickers.deliverCopy(null) // cancelled
        waitFor("the request to end") { !pickers.isWaiting() }
        assertEquals(RecoveryDialogState.None, controller.dialog.value)
        assertEquals(0, h.provider.writeSessions())
    }

    @Test fun aRequestThatNeverGetsAResultEndsWhenTheActivityIsGone() {
        val (_, pickers, controller) = rig()
        pickers.attach(launchCopy = {}, launchFind = {})
        controller.onSaveACopy()
        waitFor("the request to wait") { pickers.isWaiting() }
        pickers.cancelAll() // the Activity is finishing for good
        waitFor("the request to end") { !pickers.isWaiting() }
    }

    @Test fun aRequestThatNeverGetsAResultEndsAfterTheTimeout() {
        val (_, pickers, controller) = rig(timeoutMillis = 500)
        pickers.attach(launchCopy = {}, launchFind = {})
        controller.onSaveACopy()
        waitFor("the request to wait") { pickers.isWaiting() }
        waitFor("the request to time out", millis = 10_000) { !pickers.isWaiting() }
    }

    /** MIN-8: Remove is given the address of the copy the user made, so it can check it; before, it was given nothing and could never work. */
    @Test fun removeUsesTheAddressOfTheCopyTheUserMade() {
        removeFlow(copyDisplayName = { null })
    }

    /** D-17 / F-70: the Remove confirmation names the copy the user made by ITS name (the provider's), not "the copy". */
    @Test fun theRemoveConfirmationNamesTheCopyTheUserMade() {
        val shown = removeFlow(copyDisplayName = { "Cacak copy.pdf" })
        assertEquals("“Cacak copy.pdf”", shown)
    }

    /** Without a name from the provider, the confirmation still says where the work is: "the copy". */
    @Test fun theRemoveConfirmationSaysTheCopyOnlyWhenTheProviderGivesNoName() {
        assertEquals("the copy", removeFlow(copyDisplayName = { null }))
    }

    @Test fun aBlankNameFromTheProviderIsNoName() {
        assertEquals("the copy", removeFlow(copyDisplayName = { "  " }))
    }

    /** Runs the whole Remove flow of the Not-available form and returns the copy name the confirmation showed. */
    private fun removeFlow(copyDisplayName: suspend (String) -> String?): String {
        val (h, pickers, controller) = rig(copyDisplayName = copyDisplayName)
        pickers.attach(launchCopy = {}, launchFind = {})
        runBlocking {
            h.observer.crashAt = "after-journal"
            try {
                h.saver.save()
                error("expected a kill")
            } catch (_: com.tworabbitssoftware.foldmark.testing.scenarios.Crash) {
            }
            h.provider.setGone(true)
            h.startUp()
        }
        val copy = h.provider.newDocument("Copy")
        // "Save the new version as a copy" from the Not-available form: the picker answers with the address
        controller.onSaveNewVersionAsCopy()
        waitFor("the picker") { pickers.isWaiting() }
        pickers.deliverCopy(copy)
        waitFor("the copy to be confirmed") { controller.lastCopyAddress == copy }
        waitFor("the Not-available form to show again") { controller.dialog.value is RecoveryDialogState.Pending }
        controller.onRemoveTapped("the copy", controller.lastCopyAddress!!)
        waitFor("the Remove confirmation") { controller.dialog.value is RecoveryDialogState.ConfirmRemove }
        val shown = (controller.dialog.value as RecoveryDialogState.ConfirmRemove).copyName
        controller.onRemoveConfirmed(controller.lastCopyAddress!!)
        waitFor("the unfinished save to be removed") { !h.journalExists() }
        assertFalse(h.backupExists())
        assertTrue("the copy is the complete new version", TestPdf.looksComplete(h.provider.bytesOf(copy)))
        return shown
    }

    // ---------------------------------------------------------------- MIN-A (delta review): launches on Main, a failed launch ends the request, a real rebuild

    /** MIN-A: a launcher may only be used on the main thread; the requests run in the app scope, off it. */
    @Test fun aPickerIsLaunchedOnTheMainThread() {
        val (_, pickers, controller) = rig()
        val launchedOnMain = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        pickers.attach(launchCopy = { launchedOnMain.set(android.os.Looper.myLooper() === android.os.Looper.getMainLooper()) }, launchFind = {})
        controller.onSaveACopy()
        waitFor("the picker to be launched") { launchedOnMain.get() != null }
        assertEquals("the launch ran on the main thread", true, launchedOnMain.get())
        pickers.cancelAll()
    }

    /** MIN-A: the launcher was disposed between reading it and calling it: the request ends at once as cancelled, not after the timeout. */
    @Test fun aLaunchThatFailsEndsTheRequestAtOnce() {
        val (h, pickers, controller) = rig(timeoutMillis = 60_000)
        pickers.attach(launchCopy = { throw IllegalStateException("the launcher was disposed") }, launchFind = { throw IllegalStateException("the launcher was disposed") })
        val started = System.currentTimeMillis()
        controller.onSaveACopy()
        waitFor("the request to end", millis = 10_000) { !pickers.isWaiting() }
        assertTrue("it ended long before the 60 s timeout", System.currentTimeMillis() - started < 10_000)
        assertEquals(RecoveryDialogState.None, controller.dialog.value)
        assertEquals("nothing was written", 0, h.provider.writeSessions())
        val found = java.util.concurrent.atomic.AtomicReference<String?>("unset")
        scope.launch { found.set(pickers.pickFile()) }
        waitFor("the find request to end", millis = 10_000) { found.get() != "unset" }
        assertEquals(null, found.get())
    }

    /** A launch that fails once (the launcher was disposed as the Activity was rebuilt) is tried again with the launcher that is there; a second failure ends the request. */
    @Test fun aLaunchThatFailsOnceIsTriedAgain() {
        val (_, pickers, controller) = rig()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val launched = java.util.concurrent.CopyOnWriteArrayList<String>()
        pickers.attach(launchCopy = { name -> if (calls.incrementAndGet() == 1) throw IllegalStateException("the launcher was disposed") else launched += name }, launchFind = {})
        controller.onSaveACopy()
        waitFor("the second try to launch") { launched.size == 1 }
        assertEquals(2, calls.get())
        assertTrue("the request still waits for the user", pickers.isWaiting())
        pickers.cancelAll()
    }

    /** The Activity is rebuilt at the moment of the launch: the old launcher fails and is gone, so the request waits and the NEW Activity's attach launches it. */
    @Test fun aLaunchThatFailsDuringARebuildIsLaunchedByTheNextActivity() {
        val (_, pickers, controller) = rig()
        var token: Any? = null
        token = pickers.attach(launchCopy = { pickers.detach(token!!); throw IllegalStateException("the Activity was rebuilt") }, launchFind = {})
        controller.onSaveACopy()
        waitFor("the failed launch to be seen") { !pickers.isAttached() }
        Thread.sleep(300)
        assertTrue("the request is not cancelled", pickers.isWaiting())
        val second = java.util.concurrent.CopyOnWriteArrayList<String>()
        pickers.attach(launchCopy = { second += it }, launchFind = {})
        waitFor("the new Activity to launch it") { second.size == 1 }
        pickers.cancelAll()
    }

    /** Last add-on, item 4 (reviewer NIT-1): a launch that fails INSIDE attach() (the Activity's launcher was disposed as it attached) is tried once more, like the others. */
    @Test fun aLaunchThatFailsInsideAttachIsTriedAgain() {
        val (_, pickers, controller) = rig()
        controller.onSaveACopy() // no Activity yet: the request waits
        waitFor("the request to wait") { pickers.isWaiting() }
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val launched = java.util.concurrent.CopyOnWriteArrayList<String>()
        pickers.attach(launchCopy = { name -> if (calls.incrementAndGet() == 1) throw IllegalStateException("the launcher was disposed") else launched += name }, launchFind = {})
        assertEquals("tried twice: the failure and the retry", 2, calls.get())
        assertEquals(listOf("Cacak (copy).pdf"), launched.toList())
        assertTrue("the request still waits for the user", pickers.isWaiting())
        pickers.cancelAll()
    }

    /** A launcher that fails inside attach() twice ends the request at once as cancelled, not after the timeout. */
    @Test fun aLaunchThatFailsTwiceInsideAttachEndsTheRequest() {
        val (h, pickers, controller) = rig(timeoutMillis = 60_000)
        controller.onSaveACopy()
        waitFor("the request to wait") { pickers.isWaiting() }
        pickers.attach(launchCopy = { throw IllegalStateException("the launcher was disposed") }, launchFind = {})
        waitFor("the request to end", millis = 10_000) { !pickers.isWaiting() }
        assertEquals(RecoveryDialogState.None, controller.dialog.value)
        assertEquals("nothing was written", 0, h.provider.writeSessions())
    }

    /** Nit: a "Save as" result that arrives after the request timed out names an empty file the picker made; the app is told so it can delete it. */
    @Test fun aSaveAsResultThatArrivesAfterTheTimeoutIsReportedAsLate() {
        val late = java.util.concurrent.CopyOnWriteArrayList<String>()
        val lateAt = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val pickers = PickerRequests(timeoutMillis = 300, onLateCopyResult = { address, at -> late += address; lateAt += at }, clock = { 123_456L })
        pickers.attach(launchCopy = {}, launchFind = {})
        val result = java.util.concurrent.atomic.AtomicReference<String?>("unset")
        scope.launch { result.set(pickers.pickCopyTarget("Cacak.pdf")) }
        waitFor("the request to time out") { result.get() != "unset" }
        assertEquals(null, result.get())
        pickers.deliverCopy("content://example/document/late")
        assertEquals(listOf("content://example/document/late"), late.toList())
        assertEquals("the app is told when the request was made, so it deletes only a file made in it", listOf(123_456L), lateAt.toList())
        pickers.deliverCopy(null) // a cancelled picker made no file
        assertEquals(1, late.size)
    }

    /**
     * MIN-A: the real thing. A host Activity wired like MainActivity (real ActivityResultRegistry), a stand-in picker on top, the host rebuilt with
     * `recreate()` (as `ActivityScenario.recreate()` does) while the Save-a-copy request waits. The picked address must still reach the same request, which writes the copy.
     */
    @Test(timeout = 180_000) fun aSaveACopyRequestSurvivesTheActivityBeingRecreatedWithTheRealRegistry() {
        val (h, pickers, controller) = rig()
        PickerHostActivity.requests = pickers
        PickerHostActivity.instances = 0
        PickerEchoActivity.started = 0
        ActivityScenario.launch(PickerHostActivity::class.java).use { scenario ->
            waitFor("the host to attach") { pickers.isAttached() }
            val first = PickerHostActivity.current
            controller.onSaveACopy()
            waitFor("the stand-in picker to open on top") { PickerEchoActivity.started == 1 }
            assertTrue(pickers.isWaiting())

            // the fold or rotation: the host is rebuilt behind the picker. (ActivityScenario.recreate() waits for RESUMED, which a host behind a picker never
            // reaches, so the Activity's own recreate() is called: the same call the scenario makes.)
            scenario.onActivity { it.recreate() }
            waitFor("a new host instance") { PickerHostActivity.current !== first && PickerHostActivity.current != null }
            assertTrue("the request still waits", pickers.isWaiting())
            assertEquals("the picker was opened once, not again by the new Activity", 1, PickerEchoActivity.started)

            val target = h.provider.newDocument("Copy")
            PickerEchoActivity.current!!.finishWith(target) // the user picks: the result goes through the system to the NEW Activity's registry
            waitFor("the copy to be written") { h.provider.bytesOf(target).isNotEmpty() }
            waitFor("the request to end") { !pickers.isWaiting() }
            assertTrue("the copy is a complete PDF", TestPdf.looksComplete(h.provider.bytesOf(target)))
            assertEquals(RecoveryDialogState.None, controller.dialog.value)
            assertEquals("the user's file was not touched", 0, h.provider.writeSessions())
        }
        PickerHostActivity.requests = null
    }

    /** The saver's lock is not held while the picker waits: a Save runs at once. */
    @Test fun theSaverIsNotLockedWhileAPickerWaits() = runBlocking {
        val (h, pickers, controller) = rig()
        pickers.attach(launchCopy = {}, launchFind = {})
        controller.onSaveACopy()
        waitFor("the request to wait") { pickers.isWaiting() }
        val outcome = withTimeout(30_000) { h.saver.save() }
        assertEquals(SaveOutcome.Saved, outcome)
        assertTrue("the picker is still waiting", pickers.isWaiting())
        pickers.cancelAll()
        assertFalse(false)
    }
}

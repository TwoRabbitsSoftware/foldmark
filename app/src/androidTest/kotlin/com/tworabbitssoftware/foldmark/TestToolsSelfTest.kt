// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import android.os.Looper
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FakeDocs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import kotlin.concurrent.thread

/**
 * Tests of the test tools and of the one small lookup the tools lean on (rq-320f49953a54, rq-8c597f1877ea NIT-2): a detector that never fires would be a rule that
 * checks nothing, so it is shown to fire on a background write and to stay quiet on a main-thread write.
 */
@RunWith(AndroidJUnit4::class)
class TestToolsSelfTest {
    private var counter by mutableIntStateOf(0)

    /** Runs [body] under a fresh detector, the way JUnit runs a rule, and returns what the detector says (null: it let the test pass). */
    private fun runUnderDetector(detector: OffMainWriteDetector, body: () -> Unit): Throwable? = try {
        detector.apply(object : Statement() { override fun evaluate() = body() }, Description.EMPTY).evaluate()
        null
    } catch (t: Throwable) {
        t
    }

    /** A write made inside Snapshot.sendApplyNotifications' reach: the detector listens to the global snapshot, so the write is made to the global state. */
    private fun write() {
        counter++
        Snapshot.sendApplyNotifications()
    }

    @Test fun aWriteOnABackgroundThreadFailsTheTest() {
        val detector = OffMainWriteDetector()
        val failure = runUnderDetector(detector) {
            val worker = thread(name = "self-test-worker") { write() }
            worker.join()
        }
        assertTrue("the detector failed the test: $failure", failure is AssertionError)
        assertTrue("it names the thread: ${failure!!.message}", failure.message!!.contains("self-test-worker"))
        assertEquals(1, detector.seen.size.coerceAtMost(1))
    }

    @Test fun aWriteOnTheMainThreadPasses() {
        val detector = OffMainWriteDetector()
        val failure = runUnderDetector(detector) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                assertTrue(Looper.myLooper() === Looper.getMainLooper())
                write()
            }
        }
        assertNull("a write on the main thread is fine, but the detector said: $failure", failure)
        assertTrue(detector.seen.isEmpty())
    }

    @Test fun theDetectorStopsListeningWhenTheTestIsOver() {
        val detector = OffMainWriteDetector()
        runUnderDetector(detector) { }
        thread(name = "after-the-test") { write() }.join()
        assertTrue("a write after the test is not counted", detector.seen.isEmpty())
    }

    @Test fun aTestThatFailedKeepsItsOwnFailureEvenWhenAWriteWasSeen() {
        val failure = runUnderDetector(OffMainWriteDetector()) {
            thread(name = "writer") { write() }.join()
            fail("the test's own failure")
        }
        assertTrue("the test's own failure comes through: $failure", failure!!.message!!.contains("the test's own failure"))
    }

    // ---- providerNameOf (the copy card's "Copying from Drive")

    private val app get() = app()

    @Test fun aProviderWithNoLabelOfItsOwnCountsAsUnknown() {
        // the app's own file provider and the test document provider are declared without a label: the app's name would be no name for a provider
        val own = Uri.parse("content://${app.packageName}.share/shared/x.pdf")
        assertNull("Foldmark's own provider has no label of its own", app.providerNameOf(own))
        val fake = DocumentsContract.buildDocumentUri(FakeDocs.authority(app.packageName), "doc-1")
        assertNull("the test provider has no label of its own", app.providerNameOf(fake))
    }

    @Test fun aProviderThatDoesNotExistOrAnAddressWithNoAuthorityCountsAsUnknown() {
        assertNull(app.providerNameOf(Uri.parse("content://no.such.provider.example/doc/1")))
        assertNull(app.providerNameOf(Uri.parse("file:///no-authority.pdf")))
    }
}

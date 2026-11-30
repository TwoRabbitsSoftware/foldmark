// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The reviewer's NIT-2: [MuPdfWorker] is never used on the main thread (its answer comes on it), and says so at once instead of waiting out its limit (180 s). */
@RunWith(AndroidJUnit4::class)
class MuPdfWorkerGuardTest {
    @Test fun theWorkerFailsAtOnceWhenItIsStartedOnTheMainThread() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var failure: IllegalStateException? = null
        val started = System.currentTimeMillis()
        instrumentation.runOnMainSync {
            try {
                MuPdfWorker(instrumentation.targetContext).close()
            } catch (e: IllegalStateException) {
                failure = e
            }
        }
        assertNotNull("starting the worker on the main thread must fail", failure)
        assertTrue("it says why: ${failure?.message}", failure?.message?.contains("must not be called on the main thread") == true)
        assertTrue("and at once, not after a wait (${System.currentTimeMillis() - started} ms)", System.currentTimeMillis() - started < 5_000)
    }

    @Test fun theWorkerStillWorksFromTheTestsOwnThread() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = java.io.File(context.cacheDir, "guard.html").also { it.writeText("<html><body><p>Cacak Sabac</p></body></html>") }
        MuPdfWorker(context).use { worker ->
            val result = worker.render(file.path, layoutW = 200f, layoutH = 200f, em = 12f)
            assertEquals(1, result.shown.size)
            assertTrue("something is drawn (ink ${result.shown[0].ink})", result.shown[0].ink > 20)
        }
    }
}

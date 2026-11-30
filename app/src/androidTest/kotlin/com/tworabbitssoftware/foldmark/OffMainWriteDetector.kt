// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Fails a UI test when Compose state was written **off the main thread** while it ran (the architect's finding, tk-3628e1277813): the v1 Compose test rules run
 * effects on an unconfined dispatcher, so a continuation of a tap (the Highlight button's) wrote state on a worker thread while the main thread drew, and Compose
 * crashed rarely inside its own bookkeeping. The app is not wrong there (on a real phone effects run on the main thread); the test rule was. This rule makes such a
 * write visible on every run instead of once in a few hundred: it listens to the global snapshot's writes for the length of the test, and the test fails with the
 * writing thread and the stack of the first writes.
 *
 * Use it as a rule next to the Compose rule: `@get:Rule val offMainWrites = OffMainWriteDetector()`. It only sees writes to the global snapshot (the ones that
 * matter here: a write made inside a snapshot of its own is applied by whoever applies it).
 */
class OffMainWriteDetector : TestRule {
    /** One write made off the main thread: the thread's name and where it happened. */
    class Write(val thread: String, val stack: List<String>) {
        override fun toString() = "thread '$thread':\n    " + stack.joinToString("\n    ")
    }

    private val writes = CopyOnWriteArrayList<Write>()

    /** The writes seen so far (for a test of the detector itself). */
    val seen: List<Write> get() = writes.toList()

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            writes.clear()
            val main = Looper.getMainLooper()
            val handle = Snapshot.registerGlobalWriteObserver {
                if (Looper.myLooper() !== main && writes.size < MAX_KEPT) {
                    // the frames of this observer and of Compose's own write path are cut off; what is left names the code that wrote
                    val frames = Throwable().stackTrace.map { it.toString() }.filterNot { it.contains("OffMainWriteDetector") || it.startsWith("androidx.compose.runtime.snapshots.") }.take(14)
                    writes += Write(Thread.currentThread().name, frames)
                }
            }
            var failure: Throwable? = null
            try {
                base.evaluate()
            } catch (t: Throwable) {
                failure = t
            } finally {
                handle.dispose()
            }
            if (failure != null) throw failure
            if (writes.isNotEmpty()) {
                throw AssertionError(
                    "Compose state was written off the main thread ${writes.size} time(s) (kept: ${writes.size}); the first:\n" + writes.take(3).joinToString("\n") +
                        "\nThe v1 test rules run effects on an unconfined dispatcher; use androidx.compose.ui.test.junit4.v2.",
                )
            }
        }
    }

    private companion object {
        const val MAX_KEPT = 50
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The client of [MuPdfWorkerService]: a test that has to use MuPDF itself asks the worker (its own process, which ends when the test is done) instead of loading MuPDF in the app's process,
 * which `MemoryBudgetInstrumentedTest` measures. `MuPdfWorker(context).use { it.render(...) }`.
 */
internal class MuPdfWorker(private val context: Context) : AutoCloseable {
    /** What the worker found on one page. */
    class Page(val ink: Int, val sha: String, val png: String?)

    /** What the worker found in one document. */
    class Result(val pages: Int, val shown: List<Page>)

    private val bound = CountDownLatch(1)
    private var service: Messenger? = null
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = Messenger(binder)
            bound.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
        }
    }

    init {
        mustNotBeOnTheMainThread("start")
        check(context.bindService(Intent(context, MuPdfWorkerService::class.java), connection, Context.BIND_AUTO_CREATE)) { "the MuPDF worker could not be bound" }
        check(bound.await(60, TimeUnit.SECONDS)) { "the MuPDF worker did not start within 60 s" }
    }

    /** **Never on the main thread** (it fails at once if it is: see [mustNotBeOnTheMainThread]). Opens [path], lays a flowing document out at [layoutW] x [layoutH] points and [em] points per em ([em] 0: no layout), and draws up to [maxPages] pages at [scale]. Throws with the worker's reason when it fails. */
    fun render(
        path: String, layoutW: Float = 420f, layoutH: Float = 720f, em: Float = 0f, scale: Float = 1f, maxPages: Int = 1, inkBelow: Int = 245, pngPrefix: String? = null,
    ): Result {
        mustNotBeOnTheMainThread("render")
        val request = Bundle().apply {
            putString(MuPdfWorkerService.KEY_PATH, path)
            putFloat(MuPdfWorkerService.KEY_LAYOUT_W, layoutW)
            putFloat(MuPdfWorkerService.KEY_LAYOUT_H, layoutH)
            putFloat(MuPdfWorkerService.KEY_EM, em)
            putFloat(MuPdfWorkerService.KEY_SCALE, scale)
            putInt(MuPdfWorkerService.KEY_MAX_PAGES, maxPages)
            putInt(MuPdfWorkerService.KEY_INK_BELOW, inkBelow)
            if (pngPrefix != null) putString(MuPdfWorkerService.KEY_PNG_PREFIX, pngPrefix)
        }
        val answered = CountDownLatch(1)
        var data: Bundle? = null
        val reply = Messenger(object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(message: Message) {
                data = message.data
                answered.countDown()
            }
        })
        val message = Message.obtain(null, MuPdfWorkerService.RENDER).also {
            it.data = request
            it.replyTo = reply
        }
        (service ?: error("the MuPDF worker is not connected")).send(message)
        check(answered.await(180, TimeUnit.SECONDS)) { "the MuPDF worker did not answer within 180 s ($path)" }
        val answer = data!!
        answer.getString(MuPdfWorkerService.KEY_ERROR)?.let { throw AssertionError("the MuPDF worker could not open $path: $it") }
        val pages = answer.getInt(MuPdfWorkerService.KEY_PAGES)
        return Result(pages, (0 until minOf(pages, maxPages)).map { Page(answer.getInt("ink$it"), answer.getString("sha$it") ?: "", answer.getString("png$it")) })
    }

    /** The worker answers on the main thread, and the test waits for the answer: called ON the main thread this would wait out its limit (180 s) for an answer that cannot come. It fails at once instead. */
    private fun mustNotBeOnTheMainThread(what: String) {
        check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { "MuPdfWorker.$what must not be called on the main thread (the answer comes on it and would never be read): call it from the test's own thread" }
    }

    override fun close() {
        runCatching { context.unbindService(connection) }
    }
}

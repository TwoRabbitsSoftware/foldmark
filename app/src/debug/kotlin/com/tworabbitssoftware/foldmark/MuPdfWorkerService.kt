// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import com.artifex.mupdf.fitz.ColorSpace
import com.artifex.mupdf.fitz.Context
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Matrix
import java.io.File
import java.security.MessageDigest

/**
 * **MuPDF for the tests that must use the library themselves, in a process of its own** (debug builds only; process `:mupdf_worker`). The instrumented tests run in the app's process, and
 * `MemoryBudgetInstrumentedTest` measures that process against the NFR's lines: a test that loads MuPDF there leaves what MuPDF keeps for itself in the measured process, and the font check
 * (WO-29: it makes MuPDF load the phone's own fonts for twelve scripts) left 120 MB of native memory in it, which no `shrinkStore` and no collection gives back (the fonts are held by the loader):
 * in a whole suite on Android 10 the budget test saw 275 MB against its 255 MB line, and 168 MB when it ran alone. A test sends a [RENDER] request here and reads the answer; when the last
 * client lets go the process ends, with everything MuPDF held.
 *
 * [RENDER] opens [KEY_PATH], lays a flowing document out at [KEY_LAYOUT_W] by [KEY_LAYOUT_H] points and [KEY_EM] points per em when [KEY_EM] is above 0, and draws up to [KEY_MAX_PAGES] pages at
 * [KEY_SCALE]. For each page `i` the answer holds `ink<i>` (pixels darker than [KEY_INK_BELOW] on one of the three colour samples), `sha<i>` (the SHA-256 of the page's samples, hex: two pictures are
 * the same when their digests are) and, when [KEY_PNG_PREFIX] is set, `png<i>` (the file it saved the picture to, `<prefix><i + 1>.png`).
 */
class MuPdfWorkerService : Service() {
    private val thread = HandlerThread("mupdf-worker").also { it.start() }
    private val messenger = Messenger(object : Handler(thread.looper) {
        override fun handleMessage(message: Message) {
            if (message.what != RENDER) return super.handleMessage(message)
            val answer = Message.obtain(null, RENDER)
            answer.data = try {
                render(message.data)
            } catch (e: Throwable) {
                Bundle().apply { putString(KEY_ERROR, "${e.javaClass.simpleName}: ${e.message?.take(200)}") }
            }
            message.replyTo?.send(answer)
        }
    })

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        // the process goes with its last client: what MuPDF holds must not stay in the device's memory after a test
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun render(request: Bundle): Bundle {
        Context.init()
        val answer = Bundle()
        val document = Document.openDocument(request.getString(KEY_PATH))
        document.asPDF()?.disableJs() // the rule of check M9 for every open (the samples are not PDFs: nothing to do, and the line is the rule's)
        try {
            val em = request.getFloat(KEY_EM, 0f)
            if (document.isReflowable && em > 0f) document.layout(request.getFloat(KEY_LAYOUT_W, 420f), request.getFloat(KEY_LAYOUT_H, 720f), em)
            val pages = document.countPages()
            answer.putInt(KEY_PAGES, pages)
            val scale = request.getFloat(KEY_SCALE, 1f)
            val below = request.getInt(KEY_INK_BELOW, 245)
            val prefix = request.getString(KEY_PNG_PREFIX)
            for (p in 0 until minOf(pages, request.getInt(KEY_MAX_PAGES, 1))) {
                val page = document.loadPage(p)
                val pixmap = page.toPixmap(Matrix(scale), ColorSpace.DeviceRGB, false)
                try {
                    val samples = pixmap.samples
                    val n = pixmap.numberOfComponents
                    var ink = 0
                    var i = 0
                    while (i + 2 < samples.size) {
                        if ((samples[i].toInt() and 0xFF) < below || (samples[i + 1].toInt() and 0xFF) < below || (samples[i + 2].toInt() and 0xFF) < below) ink++
                        i += n
                    }
                    answer.putInt("ink$p", ink)
                    answer.putString("sha$p", MessageDigest.getInstance("SHA-256").digest(samples).joinToString("") { "%02x".format(it) })
                    if (prefix != null) {
                        val file = File("$prefix${p + 1}.png")
                        file.parentFile?.mkdirs()
                        pixmap.saveAsPNG(file.path)
                        answer.putString("png$p", file.path)
                    }
                } finally {
                    pixmap.destroy()
                    page.destroy()
                }
            }
        } finally {
            document.destroy()
        }
        return answer
    }

    companion object {
        const val RENDER = 1
        const val KEY_PATH = "path"
        const val KEY_LAYOUT_W = "layoutW"
        const val KEY_LAYOUT_H = "layoutH"
        const val KEY_EM = "em"
        const val KEY_SCALE = "scale"
        const val KEY_MAX_PAGES = "maxPages"
        const val KEY_INK_BELOW = "inkBelow"
        const val KEY_PNG_PREFIX = "pngPrefix"
        const val KEY_PAGES = "pages"
        const val KEY_ERROR = "error"
    }
}

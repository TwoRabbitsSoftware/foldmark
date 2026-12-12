// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Debug
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SharedMemory
import android.util.Log
import com.tworabbitssoftware.foldmark.core.model.DocumentKind
import com.tworabbitssoftware.foldmark.core.model.FailureLog
import com.tworabbitssoftware.foldmark.core.model.LayoutSpec
import com.artifex.mupdf.fitz.Cookie
import com.artifex.mupdf.fitz.Location
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Font
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.PDFAnnotation
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.PDFObject
import com.artifex.mupdf.fitz.PDFPage
import com.artifex.mupdf.fitz.Page
import com.artifex.mupdf.fitz.Point
import com.artifex.mupdf.fitz.Quad
import com.artifex.mupdf.fitz.Rect
import com.artifex.mupdf.fitz.StructuredTextWalker
import com.artifex.mupdf.fitz.android.AndroidDrawDevice
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.AuthorName
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.OtherAnnotationKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.Quad as ModelQuad
import com.tworabbitssoftware.foldmark.engine.api.PageSearch
import com.tworabbitssoftware.foldmark.engine.api.TextSelection
import com.tworabbitssoftware.foldmark.engine.api.WriteFailedException
import com.tworabbitssoftware.foldmark.engine.api.WriteFailure
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * The PDF engine, in its own process (`android:process=":engine"`, declared in this module's manifest).
 *
 * Rules kept here:
 * - **One thread owns every MuPDF call** (technical-approach section 4). Binder threads hand their work to that thread and wait.
 *   Only [IEngineService.getPid] and [IEngineService.cancelRender] answer on the binder thread, because they must not wait behind a long call.
 * - **Several documents can be open at once**, each named by a handle. A new process knows no handle: the app reopens its documents.
 * - **The file comes as a descriptor**; no path of the user's file and no `content://` address ever reaches this process.
 * - **Every document is opened by [DocumentOpener]**, which turns PDF scripts off (check M9) and reads "was repaired".
 * - **A render can be aborted**: it runs with a MuPDF `Cookie` that [IEngineService.cancelRender] aborts, so a tile that is no longer needed
 *   stops early and the next call is not held up.
 */
class EngineService : Service() {
    private val mupdf: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "mupdf-thread") }
    private val budget = NativeCacheBudget()
    private val opener = DocumentOpener()
    private val writer = NewVersionWriter()
    private val signatures by lazy { TypedSignatures(applicationContext) }

    /**
     * One open document. [repaired] is what MuPDF said at open; [writtenBefore] turns true after the first write (the next write is a full rewrite).
     *
     * [password] is what the open was given (null for a file with none). **The engine process holds an open protected document's password in its MEMORY for as long as the document is open**, as the app's
     * session already does (WO-7, F-04), because the check of every new version opens that version again and a protected one asks for it (A-12). It is never written anywhere and is dropped with this record when
     * the document is closed ([closeDocument] removes it from `documents`).
     */
    private class OpenDocument(val document: Document, var pageCount: Int, val descriptor: ParcelFileDescriptor, val repaired: Boolean, val password: String?) {
        var page: Page? = null
        var pageIndex = -1
        var writtenBefore = false

    }

    // Touched only on the mupdf thread.
    private val documents = HashMap<Long, OpenDocument>()
    private var nextHandle = 1L
    private var tileBuffer: ByteBuffer? = null
    private var tileMemory: SharedMemory? = null
    private var scratch: Bitmap? = null

    /** The cookies of renders that were asked for and not finished, by render id. Filled on the binder thread, so cancelRender can reach them. */
    private val cookies = ConcurrentHashMap<Long, Cookie>()

    override fun onCreate() {
        super.onCreate()
        mupdf.submit { com.artifex.mupdf.fitz.Context.init() }
        mupdf.scheduleWithFixedDelay(
            {
                if (budget.shouldShrink(Debug.getNativeHeapAllocatedSize())) {
                    com.artifex.mupdf.fitz.Context.shrinkStore(budget.shrinkToPercent)
                }
            },
            NativeCacheBudget.CHECK_INTERVAL_MILLIS,
            NativeCacheBudget.CHECK_INTERVAL_MILLIS,
            TimeUnit.MILLISECONDS,
        )
    }

    override fun onBind(intent: Intent?): IBinder = binder

    /**
     * Nothing in this process has a screen, and **Android sends the "UI hidden" level to the app's own process only, never to this one** (measured in WO-9 round 2: no log line
     * from here in six runs; the AIDL's note on `trimMemory` is right). So it is the app that tells the engine (the one-way `trimMemory` call, which runs [emptyStore]). This callback
     * stays as a safety for a system that does send the level here: emptying the store twice costs nothing. The store (MuPDF's cache of decoded fonts, images and pages) is
     * emptied on the MuPDF thread; the open documents stay open and the cache fills again as pages are drawn (rq-6ad33d9895b2 MIN-3: the engine kept 130 to 181 MB in the background).
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) emptyStore("onTrimMemory($level)")
    }

    /**
     * Empties MuPDF's store on the MuPDF thread, logs what it freed, and then **asks the allocator to give that memory back to the system at once** ([NativeHeapPurge]): on a low-memory phone the allocator
     * (jemalloc) otherwise keeps it while the engine is idle (tk-25b25158485c). The second log line, with the resident memory before and after the purge, is written by the debug and phoneTest builds only.
     */
    private fun emptyStore(why: String) {
        try {
            mupdf.execute {
                val before = Debug.getNativeHeapAllocatedSize()
                com.artifex.mupdf.fitz.Context.shrinkStore(0)
                Log.i("EngineService", "$why: MuPDF's store emptied; native heap allocated ${before / 1024} KB -> ${Debug.getNativeHeapAllocatedSize() / 1024} KB")
                val residentBefore = if (FailureLog.whole) NativeHeapPurge.residentAnonymousKb() else null
                val purged = NativeHeapPurge.run()
                if (FailureLog.whole) {
                    Log.i(
                        "EngineService",
                        "$why: allocator purge (mallopt M_PURGE) ${purged?.let { "returned $it" } ?: "skipped, no library"}; " +
                            "resident anonymous memory ${residentBefore ?: "?"} KB -> ${NativeHeapPurge.residentAnonymousKb() ?: "?"} KB",
                    )
                }
            }
        } catch (_: RejectedExecutionException) {
            // the service is going away
        }
    }

    override fun onDestroy() {
        try {
            mupdf.submit { closeAll() }.get(2, TimeUnit.SECONDS)
        } catch (_: Exception) {
            // the process is going away anyway
        }
        mupdf.shutdownNow()
        super.onDestroy()
    }

    private fun <T> onMupdfThread(block: () -> T): T {
        try {
            return mupdf.submit(Callable { block() }).get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    private val binder = object : IEngineService.Stub() {
        override fun getPid(): Int = Process.myPid()

        override fun trimMemory() = emptyStore("the app's UI is hidden")

        override fun setAuthorName(name: String) = onMupdfThread { authorName = AuthorName.clean(name) }

        override fun carryDeletedAuthors(from: Long, to: Long) = onMupdfThread { carryDeletedAuthorsOf(from, to) }

        override fun open(file: ParcelFileDescriptor, password: String?, magic: String?, layoutWidth: Float, layoutHeight: Float, layoutEm: Float): Bundle =
            onMupdfThread { openDocument(file, password, magic, layoutOf(layoutWidth, layoutHeight, layoutEm)) }

        override fun layout(handle: Long, width: Float, height: Float, em: Float): Bundle = onMupdfThread { layoutDocument(handle, width, height, em) }

        override fun flowPosition(handle: Long, page: Int): IntArray? = onMupdfThread { flowPositionOf(handle, page) }

        override fun pageOf(handle: Long, chapter: Int, pageInChapter: Int, chapterPages: Int): Int = onMupdfThread { flowPageOf(handle, chapter, pageInChapter, chapterPages) }

        override fun pageSize(handle: Long, page: Int): FloatArray? = onMupdfThread { loadPageSize(handle, page) }

        override fun setTileBuffer(buffer: SharedMemory) {
            onMupdfThread {
                tileBuffer?.let { SharedMemory.unmap(it) }
                tileMemory?.close()
                tileMemory = buffer
                tileBuffer = buffer.mapReadWrite()
            }
        }

        override fun renderTile(handle: Long, page: Int, scale: Float, left: Int, top: Int, width: Int, height: Int, renderId: Long): Boolean {
            // The cookie is made here, before the render waits for the MuPDF thread, so a cancel that arrives early still reaches it.
            val cookie = Cookie()
            cookies[renderId] = cookie
            try {
                return onMupdfThread { drawTile(handle, page, scale, left, top, width, height, cookie) }
            } finally {
                cookies.remove(renderId)
                cookie.destroy()
            }
        }

        override fun cancelRender(renderId: Long) {
            cookies[renderId]?.abort()
        }

        override fun close(handle: Long) {
            onMupdfThread { closeDocument(handle) }
        }

        override fun wordAt(handle: Long, page: Int, x: Float, y: Float): Bundle = onMupdfThread { findWord(handle, page, x, y) }

        override fun pageText(handle: Long, page: Int, maxBytes: Int): Bundle = onMupdfThread { readPageText(handle, page, maxBytes) }

        override fun addHighlight(handle: Long, page: Int, quads: FloatArray, colorArgb: Int, createdAtMillis: Long): Boolean =
            onMupdfThread { putHighlight(handle, page, quads, colorArgb, createdAtMillis) }

        override fun outline(handle: Long): Bundle = onMupdfThread { readOutline(handle) }

        override fun links(handle: Long, page: Int): Bundle = onMupdfThread { readLinks(handle, page) }

        override fun resolveLink(handle: Long, uri: String): Int = onMupdfThread { resolveLinkOf(handle, uri) }

        override fun search(handle: Long, page: Int, query: String, flags: Int, maxHits: Int, maxBytes: Int): Bundle =
            onMupdfThread { searchPage(handle, page, query, flags, maxHits, maxBytes) }

        override fun textBetween(handle: Long, fromPage: Int, fromX: Float, fromY: Float, toPage: Int, toX: Float, toY: Float, maxBytes: Int): Bundle =
            onMupdfThread { readTextBetween(handle, fromPage, fromX, fromY, toPage, toX, toY, maxBytes) }

        override fun copyAllowed(handle: Long): Boolean = onMupdfThread { readCopyAllowed(handle) }

        override fun annotateAllowed(handle: Long): Boolean = onMupdfThread { readAnnotateAllowed(handle) }

        override fun fillFormsAllowed(handle: Long): Boolean = onMupdfThread { readFillFormsAllowed(handle) }

        override fun addMarkup(handle: Long, page: Int, kind: Int, quads: FloatArray, colorArgb: Int, opacity: Float, id: String, createdAtMillis: Long): Boolean =
            onMupdfThread { putMarkup(handle, page, kind, quads, colorArgb, opacity, id, createdAtMillis) }

        override fun addInk(handle: Long, page: Int, points: FloatArray, strokeLengths: IntArray, colorArgb: Int, thicknessPt: Float, opacity: Float, id: String, createdAtMillis: Long): Boolean =
            onMupdfThread { putInk(handle, page, points, strokeLengths, colorArgb, thicknessPt, opacity, id, createdAtMillis) }

        override fun addTypedSignature(handle: Long, page: Int, left: Float, top: Float, right: Float, bottom: Float, text: String, styleKey: String, colorArgb: Int, id: String): Bundle =
            onMupdfThread { putTypedSignature(handle, page, Rect(left, top, right, bottom), text, styleKey, colorArgb, id) }

        override fun annotationsAt(handle: Long, page: Int, x: Float, y: Float): Bundle = onMupdfThread { readAnnotationsAt(handle, page, x, y) }

        override fun annotationById(handle: Long, id: String): Bundle = onMupdfThread { readAnnotationById(handle, id) }

        override fun annotationsOn(handle: Long, page: Int): Bundle = onMupdfThread { readAnnotationsOn(handle, page) }

        override fun changeAnnotation(handle: Long, id: String, what: Int, a: Float, b: Float, c: Float, d: Float, colorArgb: Int): Int =
            onMupdfThread { changeAnnotationOf(handle, id, what, a, b, c, d, colorArgb) }

        override fun deleteAnnotation(handle: Long, page: Int, id: String, obj: Int): Int = onMupdfThread { deleteAnnotationOf(handle, page, id, obj) }

        override fun restoreAnnotation(handle: Long, page: Int, id: String, obj: Int, at: Int): Int = onMupdfThread { restoreAnnotationOf(handle, page, id, obj, at) }

        override fun formInfo(handle: Long): Bundle = onMupdfThread { readFormInfo(handle) }

        override fun formFields(handle: Long, page: Int): Bundle = onMupdfThread { readFormFields(handle, page) }

        override fun setFieldValue(handle: Long, page: Int, name: String, value: String): Int = onMupdfThread { putFieldValue(handle, page, name, value) }

        override fun lastFailure(): String = lastFailureText

        override fun writeNewVersion(handle: Long, path: String): Bundle = onMupdfThread { writeVersion(handle, path) }
    }

    private fun readOutline(handle: Long): Bundle {
        val flat = try {
            val doc = documents[handle]?.document
            if (doc == null) {
                ContentsMapping.outline(null) { null }
            } else {
                // loadOutline can return null (no outline) or throw on a damaged one: both are "no contents"
                ContentsMapping.outline(doc.loadOutline()) { entry -> doc.pageNumberFromLocation(doc.resolveLink(entry)).takeIf { it >= 0 } }
            }
        } catch (_: Throwable) {
            ContentsMapping.outline(null) { null }
        }
        return Bundle().apply {
            putIntArray("depths", flat.depths)
            putStringArray("titles", flat.titles)
            putIntArray("pages", flat.pages)
            putBoolean("truncated", flat.truncated)
        }
    }

    /** The page of an internal destination in the layout the document is in now, or -1 (an address outside the document, a destination that is not there, no such document, any failure). */
    private fun resolveLinkOf(handle: Long, uri: String): Int = try {
        val doc = documents[handle]?.document
        if (doc == null || ContentsMapping.isExternal(uri)) -1 else doc.pageNumberFromLocation(doc.resolveLink(uri))
    } catch (_: Throwable) {
        -1
    }

    private fun readLinks(handle: Long, index: Int): Bundle {
        val flat = try {
            val doc = documents[handle]
            val page = if (doc == null) null else loadPage(doc, index)
            // getLinks() returns null, not an empty list, for a page with no links (A1)
            val raw = page?.links?.map { link ->
                val b = link.bounds
                val uri = link.uri
                RawLink(b.x0, b.y0, b.x1, b.y1, uri, uri != null && ContentsMapping.isExternal(uri)) {
                    val d = checkNotNull(doc).document
                    d.pageNumberFromLocation(d.resolveLink(link)).takeIf { it >= 0 }
                }
            }
            ContentsMapping.links(raw)
        } catch (_: Throwable) {
            ContentsMapping.links(null)
        }
        return Bundle().apply {
            putFloatArray("bounds", flat.bounds)
            putIntArray("pages", flat.pages)
            putStringArray("uris", flat.uris)
        }
    }

    private fun findWord(handle: Long, index: Int, x: Float, y: Float): Bundle {
        val none = Bundle().apply { putBoolean("found", false) }
        return try {
            val doc = documents[handle] ?: return none
            val page = loadPage(doc, index) ?: return none
            val text = page.toStructuredText()
            try {
                val lines = ArrayList<List<Glyph>>()
                for (block in text.blocks) {
                    for (line in block.lines ?: continue) {
                        lines += (line.chars ?: continue).map { c ->
                            Glyph(c.c, floatArrayOf(c.quad.ul_x, c.quad.ul_y, c.quad.ur_x, c.quad.ur_y, c.quad.ll_x, c.quad.ll_y, c.quad.lr_x, c.quad.lr_y))
                        }
                    }
                }
                val hit = WordSelection.wordAt(lines, x, y) ?: return none
                Bundle().apply {
                    putBoolean("found", true)
                    putString("text", hit.text)
                    putFloatArray("quad", hit.corners)
                }
            } finally {
                text.destroy()
            }
        } catch (_: Throwable) {
            none
        }
    }

    /** Thrown from the walk's callbacks to stop reading a page's text (a cap or the time budget was reached). It has no stack: it is thrown on purpose, up to once per page. */
    private class StopReading : RuntimeException(null, null, false, false)

    /** The letters of a page as lines, and whether the read was stopped (the letter cap or the time budget) before the end of the page. */
    private class GlyphLines(val lines: List<List<Glyph>>, val cutShort: Boolean)

    /**
     * The letters of [page] as lines, in MuPDF's order, for the search and the selection (WO-15). They are read **one at a time with a time budget** ([budgetNanos]), as the page text is:
     * the walk is stopped by an exception the moment the cap of [limit] letters or the budget is reached, so a page that is slow to read costs about the budget and never the call's
     * deadline, which would kill the engine (a too-slow reply is never an engine death; WO-15 round 2, rq-3ff9c59d41a2 MIN-3). What was read is kept and the result says it was cut short.
     * [Glyph]s are what [WordSelection] reads too, so the word under a finger and the words a search finds are the same words.
     */
    private fun glyphLinesOf(page: Page, limit: Int, budgetNanos: Long): GlyphLines {
        val started = System.nanoTime()
        val lines = ArrayList<List<Glyph>>()
        var current: ArrayList<Glyph>? = null
        var count = 0
        var cutShort = false
        fun stop(): Nothing {
            cutShort = true
            throw StopReading()
        }
        val text = page.toStructuredText()
        try {
            try {
                text.walk(object : StructuredTextWalker {
                    override fun onImageBlock(bbox: Rect?, transform: Matrix?, image: Image?) = Unit
                    override fun beginTextBlock(bbox: Rect?, flags: Int) = Unit
                    override fun endTextBlock() = Unit
                    override fun beginLine(bbox: Rect?, wmode: Int, dir: Point?) {
                        current = ArrayList()
                    }
                    override fun endLine() {
                        current?.takeIf { it.isNotEmpty() }?.let { lines += it }
                        current = null
                        if (System.nanoTime() - started > budgetNanos) stop()
                    }
                    override fun onChar(c: Int, origin: Point?, font: Font?, size: Float, quad: Quad?, argb: Int, flags: Int, bidi: Int) {
                        if (quad == null) return
                        if (count >= limit) stop()
                        current?.add(Glyph(c, floatArrayOf(quad.ul_x, quad.ul_y, quad.ur_x, quad.ur_y, quad.ll_x, quad.ll_y, quad.lr_x, quad.lr_y)))
                        count++
                        // a very long line is checked too, not only at its end
                        if (count and 1023 == 0 && System.nanoTime() - started > budgetNanos) stop()
                    }
                    override fun beginStruct(standard: String?, raw: String?, index: Int) = Unit
                    override fun endStruct() = Unit
                    override fun onVector(bbox: Rect?, info: StructuredTextWalker.VectorInfo?, argb: Int) = Unit
                })
            } catch (_: StopReading) {
                // what was read is kept, a half line included
                current?.takeIf { it.isNotEmpty() }?.let { lines += it }
            }
        } finally {
            text.destroy()
        }
        return GlyphLines(lines, cutShort)
    }

    private fun emptySearch(hadText: Boolean = false, truncated: Boolean = false): Bundle = Bundle().apply {
        putBoolean("hadText", hadText)
        putBoolean("truncated", truncated)
        putIntArray("quadCounts", IntArray(0))
        putFloatArray("quads", FloatArray(0))
        putStringArray("before", emptyArray())
        putStringArray("matches", emptyArray())
        putStringArray("after", emptyArray())
    }

    /** The hits of [query] on one page (WO-15). A page that cannot be read is a page with no hits; the app asks again with a smaller budget only when a reply does not arrive. */
    private fun searchPage(handle: Long, index: Int, query: String, flags: Int, maxHits: Int, maxBytes: Int): Bundle = try {
        val doc = documents[handle]
        val page = if (doc == null) null else loadPage(doc, index)
        if (page == null) {
            emptySearch()
        } else {
            val read = glyphLinesOf(page, TextSearch.MAX_GLYPHS + 1, PageTextMapping.TIME_BUDGET_NANOS)
            val outcome = TextSearch.search(read.lines, query, flags and 1 != 0, flags and 2 != 0, maxHits.coerceIn(1, PageSearch.MAX_HITS_PER_PAGE))
            // the reply has a byte budget of its own (the binder's buffer is shared by every reply in flight): the hits that fit are sent, and it says so when more were found
            val budget = maxBytes.coerceIn(1024, TextSelection.MAX_BYTES)
            var bytes = 0
            var sent = 0
            for (hit in outcome.hits) {
                bytes += 2 * (hit.before.length + hit.match.length + hit.after.length) + 32 * hit.quads.size + 24
                if (bytes > budget && sent > 0) break
                sent++
            }
            val kept = outcome.hits.subList(0, sent)
            val flat = FloatArray(kept.sumOf { it.quads.size } * 8)
            var at = 0
            for (hit in kept) {
                for (q in hit.quads) {
                    q.copyInto(flat, at)
                    at += 8
                }
            }
            Bundle().apply {
                putBoolean("hadText", outcome.hadText)
                putBoolean("truncated", outcome.truncated || read.cutShort || sent < outcome.hits.size)
                putIntArray("quadCounts", IntArray(kept.size) { kept[it].quads.size })
                putFloatArray("quads", flat)
                putStringArray("before", Array(kept.size) { kept[it].before })
                putStringArray("matches", Array(kept.size) { kept[it].match })
                putStringArray("after", Array(kept.size) { kept[it].after })
            }
        }
    } catch (_: Throwable) {
        emptySearch()
    }

    private fun emptySelection(truncated: Boolean = false): Bundle = Bundle().apply {
        putIntArray("pages", IntArray(0))
        putStringArray("texts", emptyArray())
        putIntArray("quadCounts", IntArray(0))
        putFloatArray("quads", FloatArray(0))
        putBoolean("truncated", truncated)
    }

    /**
     * The text and shapes between two points (WO-15): the page of the earlier point from its letter to the end of the page, the pages between whole, and the page of the later one from
     * its start to its letter. At most [TextSelection.MAX_PAGES] pages and [maxBytes] in one call; past that the selection ends there and says it was cut short. A page that cannot
     * be read counts as a page with no text.
     */
    private fun readTextBetween(handle: Long, fromPage: Int, fromX: Float, fromY: Float, toPage: Int, toX: Float, toY: Float, maxBytes: Int): Bundle = try {
        val doc = documents[handle]
        if (doc == null || doc.pageCount <= 0) {
            emptySelection()
        } else {
            // the earlier point first
            val swap = fromPage > toPage
            val aPage = (if (swap) toPage else fromPage).coerceIn(0, doc.pageCount - 1)
            val bPage = (if (swap) fromPage else toPage).coerceIn(0, doc.pageCount - 1)
            val ax = if (swap) toX else fromX
            val ay = if (swap) toY else fromY
            val bx = if (swap) fromX else toX
            val by = if (swap) fromY else toY
            val budget = maxBytes.coerceIn(1024, TextSelection.MAX_BYTES)
            val pages = ArrayList<Int>()
            val texts = ArrayList<String>()
            val quads = ArrayList<FloatArray>()
            val counts = ArrayList<Int>()
            var bytes = 0
            var truncated = false
            var p = aPage
            val callStarted = System.nanoTime()
            while (p <= bPage) {
                // the call as a whole has three pages' worth of budget and each later page gets only what is left of it (at most one page's worth), so the call answers well before its
                // deadline however many dense pages it reads (WO-15 round 3, rq-06386fb13a40 NIT-2: ten dense pages took 6.7 s when only the start of a page was checked)
                val timeLeft = 3 * PageTextMapping.TIME_BUDGET_NANOS - (System.nanoTime() - callStarted)
                if (p - aPage >= TextSelection.MAX_PAGES || (p > aPage && timeLeft <= 0L)) {
                    truncated = true
                    break
                }
                val page = loadPage(doc, p)
                val read = if (page == null) null else glyphLinesOf(page, TextSearch.MAX_GLYPHS, minOf(PageTextMapping.TIME_BUDGET_NANOS, timeLeft.coerceAtLeast(1L)))
                val lines = read?.lines ?: emptyList()
                if (read?.cutShort == true) truncated = true
                val slice = if (aPage == bPage) {
                    val one = TextBetween.locate(lines, ax, ay)
                    val two = TextBetween.locate(lines, bx, by)
                    if (one == null || two == null) SelectionSlice("", emptyList()) else TextBetween.slice(lines, minOf(one, two), maxOf(one, two))
                } else if (p == aPage) {
                    TextBetween.slice(lines, TextBetween.locate(lines, ax, ay), null)
                } else if (p == bPage) {
                    TextBetween.slice(lines, null, TextBetween.locate(lines, bx, by))
                } else {
                    TextBetween.slice(lines, null, null)
                }
                if (slice.text.isNotEmpty()) {
                    var text = slice.text
                    var partQuads = slice.quads
                    var cost = 2 * text.length + 32 * partQuads.size + 16
                    if (bytes + cost > budget) {
                        truncated = true
                        if (pages.isNotEmpty()) break
                        // the first part alone is over the budget: the text that fits is sent, with the shapes of the lines it reaches
                        val room = budget - 16
                        text = text.take((room / 3).coerceAtLeast(1))
                        partQuads = partQuads.take(((room / 3) / 32).coerceIn(1, partQuads.size))
                        cost = 2 * text.length + 32 * partQuads.size + 16
                    }
                    bytes += cost
                    pages += p
                    texts += text
                    counts += partQuads.size
                    quads += partQuads
                }
                p++
            }
            val flat = FloatArray(quads.size * 8)
            quads.forEachIndexed { i, q -> q.copyInto(flat, i * 8) }
            Bundle().apply {
                putIntArray("pages", pages.toIntArray())
                putStringArray("texts", texts.toTypedArray())
                putIntArray("quadCounts", counts.toIntArray())
                putFloatArray("quads", flat)
                putBoolean("truncated", truncated)
            }
        }
    } catch (_: Throwable) {
        emptySelection()
    }

    /** Whether annotating is allowed (the author's restriction, F-04). A document or a handle that cannot say is not restricted. */
    private fun readAnnotateAllowed(handle: Long): Boolean = try {
        documents[handle]?.document?.hasPermission(Document.PERMISSION_ANNOTATE) ?: true
    } catch (_: Throwable) {
        true
    }

    /**
     * Whether filling in form fields is allowed (the author's restriction, F-04, F-50): **the file allows annotating or filling forms** (PDF's bit 6 allows both, bit 9 allows filling alone). **It fails closed:** a handle that is
     * not known, or MuPDF failing to answer, is "no" (the app then keeps the fields unavailable and asks again on a tap), unlike [readAnnotateAllowed].
     */
    private fun readFillFormsAllowed(handle: Long): Boolean = try {
        val document = documents[handle]?.document
        // MuPDF 1.28.5 answers "no" to PERMISSION_FORM (and to accessibility, assemble and high-quality print) for every file that is encrypted, whatever its /P says (device probe 2026-11-29: a file with form filling allowed
        // and annotating not answered false), so the form bit is read from the file's own /P: bit 9 (0x100) is "fill in form fields". Annotating allowed (bit 6) allows filling too, as the owner's own password does.
        document != null && (document.hasPermission(Document.PERMISSION_ANNOTATE) || document.hasPermission(Document.PERMISSION_FORM) || formBitOfP(document))
    } catch (_: Throwable) {
        false
    }

    /**
     * Bit 9 of the /P of the file's /Encrypt dictionary, **only for a security handler of revision 3 or later** (/R >= 3); true for a file that is not
     * encrypted (no restriction), false when an entry cannot be read. **Revision 2 has no form bit** (the reviewer's MAJ-1 in rq-bf7e0427c004): its
     * filling falls under bit 6 (annotate) alone, and writers set the unused high bits (qpdf writes P = -64 for "nothing allowed", bit 9 set), so an R=2
     * file answers false here and MuPDF's annotate permission alone decides. An encrypted file with no readable /R fails closed (false).
     */
    private fun formBitOfP(document: Document): Boolean {
        val pdf = document as? PDFDocument ?: return true
        val wrappers = ArrayList<PDFObject>()
        try {
            fun <T : PDFObject> keep(w: T?): T? = w?.also { wrappers.add(it) }
            val trailer = keep(pdf.trailer) ?: return false
            val encrypt = keep(trailer.get("Encrypt"))?.let { keep(it.resolve()) }
            if (encrypt == null || encrypt.isNull) return true
            val r = keep(encrypt.get("R"))?.let { keep(it.resolve()) }
            if (r == null || !r.isNumber || r.asInteger() < 3) return false
            val p = keep(encrypt.get("P"))?.let { keep(it.resolve()) }
            return p != null && p.isNumber && (p.asInteger() and 0x100) != 0
        } finally {
            wrappers.forEach { runCatching { it.destroy() } }
        }
    }

    /** Whether copying is allowed (the author's restriction, F-31). A document or a handle that cannot say is not restricted: searching and reading stay allowed in any case. */
    private fun readCopyAllowed(handle: Long): Boolean = try {
        documents[handle]?.document?.hasPermission(Document.PERMISSION_COPY) ?: true
    } catch (_: Throwable) {
        true
    }

    /**
     * The page's text, read **one letter at a time and with a time budget** ([PageTextMapping.TIME_BUDGET_NANOS]): MuPDF's structured text is walked with a callback, and the
     * walk is stopped by an exception the moment a cap or the budget is reached, so a dense page costs about a second and no more (reading all of it into objects first took 13 to
     * 23 s for a page at the old caps, which killed the engine: WO-9 round 2, rq-6ad33d9895b2 MAJ-2). A page that was stopped is marked cut short.
     */
    private fun readPageText(handle: Long, index: Int, maxBytes: Int): Bundle {
        val builder = PageTextBuilder(PageTextMapping.TIME_BUDGET_NANOS, maxBytes = maxBytes)
        var stopped = false
        fun stop(): Nothing {
            stopped = true
            throw StopReading()
        }
        val flat = try {
            val doc = documents[handle]
            val page = if (doc == null) null else loadPage(doc, index)
            val text = page?.toStructuredText()
            try {
                text?.walk(object : StructuredTextWalker {
                    override fun onImageBlock(bbox: Rect?, transform: Matrix?, image: Image?) = Unit
                    override fun beginTextBlock(bbox: Rect?, flags: Int) {
                        if (!builder.beginBlock()) stop()
                    }
                    override fun endTextBlock() = Unit
                    override fun beginLine(bbox: Rect?, wmode: Int, dir: Point?) {
                        if (!builder.beginLine()) stop()
                    }
                    override fun endLine() {
                        if (!builder.endLine()) stop()
                    }
                    override fun onChar(c: Int, origin: Point?, font: Font?, size: Float, quad: Quad?, argb: Int, flags: Int, bidi: Int) {
                        if (quad == null) return
                        if (!builder.addChar(c, minOf(quad.ul_x, quad.ll_x), minOf(quad.ul_y, quad.ur_y), maxOf(quad.ur_x, quad.lr_x), maxOf(quad.ll_y, quad.lr_y))) stop()
                    }
                    override fun beginStruct(standard: String?, raw: String?, index: Int) = Unit
                    override fun endStruct() = Unit
                    override fun onVector(bbox: Rect?, info: StructuredTextWalker.VectorInfo?, argb: Int) = Unit
                })
            } finally {
                text?.destroy()
            }
            builder.result()
        } catch (e: Throwable) {
            // a stop of our own keeps what was read (the builder marked the page cut short); any other failure is a page with no text
            if (!stopped) {
                Log.d("EngineService", "page text of page $index could not be read")
                Log.w("EngineService", "a page's text could not be read: ${FailureLog.brief(e)}")
            }
            if (stopped) builder.result() else PageTextMapping.flatten(null)
        }
        if (flat.truncated) Log.i("EngineService", "page text of page $index cut short: ${builder.describe()}")
        return Bundle().apply {
            putIntArray("blocks", flat.blocks)
            putIntArray("lines", flat.lines)
            putStringArray("texts", flat.texts)
            putFloatArray("bounds", flat.bounds)
            putBoolean("truncated", flat.truncated)
        }
    }

    // ---------------------------------------------------------------- the forms (WO-21)

    private val forms = FormEngine()

    private fun readFormInfo(handle: Long): Bundle = try {
        val info = forms.info(documents[handle]?.document?.asPDF())
        Bundle().apply {
            putBoolean("acro", info.acro)
            putInt("xfa", info.xfa)
            putBoolean("scripts", info.scripts)
        }
    } catch (_: Throwable) {
        Bundle().apply {
            putBoolean("acro", false)
            putInt("xfa", 0)
        }
    }

    private fun readFormFields(handle: Long, index: Int): Bundle {
        val fields = try {
            val doc = documents[handle]
            val page = if (doc == null) null else loadPage(doc, index) as? PDFPage
            if (page == null) emptyList() else forms.fields(page, index)
        } catch (_: Throwable) {
            emptyList()
        }
        val flat = FormMapping.flatten(fields)
        return Bundle().apply {
            putStringArray("ids", flat.ids)
            putIntArray("kinds", flat.kinds)
            putStringArray("labels", flat.labels)
            putStringArray("values", flat.values)
            putIntArray("flags", flat.flags)
            putIntArray("maxLengths", flat.maxLengths)
            putIntArray("widgetCounts", flat.widgetCounts)
            putFloatArray("widgetRects", flat.widgetRects)
            putStringArray("widgetValues", flat.widgetValues)
            putIntArray("optionCounts", flat.optionCounts)
            putStringArray("optionValues", flat.optionValues)
            putStringArray("optionLabels", flat.optionLabels)
        }
    }

    private fun putFieldValue(handle: Long, index: Int, name: String, value: String): Int = try {
        lastFailureText = ""
        val doc = documents[handle]
        val page = if (doc == null) null else loadPage(doc, index) as? PDFPage
        if (page == null) {
            FormEngine.NO_SUCH_FIELD
        } else {
            val result = forms.setValue(documents[handle]?.document?.asPDF(), page, index, name, value)
            if (result >= FormEngine.REFUSED) {
                lastFailureText = forms.lastFailure
                // the kept warning names no field and no value (09 Privacy); the debug line, stripped from the release build, does
                Log.d(TAG_DIAG, "set of field $name on page $index: ${forms.lastFailure}")
                Log.w(TAG_DIAG, "a form field was not set: ${if (result == FormEngine.REFUSED) "refused" else "failed"}")
            }
            result
        }
    } catch (e: Throwable) {
        lastFailureText = "set of field $name threw $e"
        Log.d(TAG_DIAG, lastFailureText)
        FailureLog.warn(TAG_DIAG, "setting a form field threw", e)
        FormEngine.FAILED
    }

    // ---------------------------------------------------------------- the annotation core (WO-17)

    /**
     * The author name for the marks this process makes (F-43, 10 Settings), set by the app ([IEngineService.setAuthorName]) and **empty until it says so**. [writeAuthor] puts it on a new mark as its `/T`, and puts
     * **nothing** while it is empty: a mark has no author, never a name from anywhere else (09 Privacy). Touched only on the mupdf thread.
     */
    private var authorName: String = ""

    /**
     * Puts the author on a new mark: the name this process has now ([authorName]), **the same for a mark made now and one made again by a replay of the journal** (the lead's decision, F-43: the name is a choice the person
     * can change, so a replayed mark comes back with the name set at that moment, or none if it was taken away, and the journal holds no copy of it).
     */
    private fun writeAuthor(annotation: PDFAnnotation) {
        AuthorName.toWrite(authorName)?.let { annotation.setAuthor(it) }
    }

    /** Where each annotation this process has seen lives, by "handle/id": the next call looks at that page first, and only then at the others. */
    private val annotationPages = ConcurrentHashMap<String, Int>()

    /** The id an annotation answers to: the Foldmark id it carries as its name, or one made from its object number (other apps' annotations are not renamed). */
    private fun idOf(annotation: PDFAnnotation): AnnotationId? {
        val name = try {
            annotation.name
        } catch (_: Throwable) {
            null
        }
        if (name != null && name.startsWith("fm-")) {
            try {
                return AnnotationId(name)
            } catch (_: IllegalArgumentException) {
                // a name with characters the journal cannot hold: the object number names it
            }
        }
        val number = objectNumberOf(annotation)
        return if (number > 0) AnnotationId.ofObject(number) else null
    }

    private fun kindOf(type: Int): AnnotationKind = when (type) {
        PDFAnnotation.TYPE_HIGHLIGHT -> AnnotationKind.Highlight
        PDFAnnotation.TYPE_UNDERLINE -> AnnotationKind.Underline
        PDFAnnotation.TYPE_STRIKE_OUT -> AnnotationKind.StrikeOut
        PDFAnnotation.TYPE_SQUIGGLY -> AnnotationKind.Squiggly
        PDFAnnotation.TYPE_INK -> AnnotationKind.Ink
        else -> AnnotationKind.Other
    }

    /** Links, widgets and popups are not annotations the user edits. */
    private fun isEditable(type: Int): Boolean = type != PDFAnnotation.TYPE_LINK && type != PDFAnnotation.TYPE_WIDGET && type != PDFAnnotation.TYPE_POPUP

    /**
     * The PDF object wrappers made in one step, **destroyed on the MuPDF thread when the step ends**. A wrapper left to the finalizer is dropped on the finalizer's thread while MuPDF works on
     * this one, and the document's objects are not safe for that: a device run of cycle 55 found an entry of a hand-edited `/Annots` array broken now and then, which is what such a race looks like.
     */
    private class Wrappers {
        private val all = ArrayList<PDFObject>()

        fun <T : PDFObject> keep(wrapper: T?): T? {
            if (wrapper != null) all.add(wrapper)
            return wrapper
        }

        fun close() {
            all.forEach { runCatching { it.destroy() } }
            all.clear()
        }
    }

    private inline fun <T> withWrappers(block: (Wrappers) -> T): T {
        val wrappers = Wrappers()
        try {
            return block(wrappers)
        } finally {
            wrappers.close()
        }
    }

    /** The object number of an annotation, or 0. */
    private fun objectNumberOf(annotation: PDFAnnotation): Int = try {
        withWrappers { w -> w.keep(annotation.getObject())?.asIndirect() ?: 0 }
    } catch (_: Throwable) {
        0
    }

    /** The page's `/Annots` array, or null when the page has none; its wrappers belong to [w]. */
    private fun annotsOf(page: PDFPage, w: Wrappers): PDFObject? = try {
        val entry = w.keep(w.keep(page.getObject())?.get("Annots"))
        w.keep(entry?.resolve())?.takeIf { it.isArray }
    } catch (_: Throwable) {
        null
    }

    /** The index of object [obj] in the array [annots] (the position in the PDF array, counted from 0), or -1. */
    private fun indexOfObject(annots: PDFObject?, obj: Int): Int {
        if (annots == null || obj <= 0) return -1
        for (i in 0 until annots.size()) {
            val entry = annots.get(i) ?: continue
            val number = try {
                if (entry.isIndirect) entry.asIndirect() else 0
            } catch (_: Throwable) {
                0
            } finally {
                entry.destroy()
            }
            if (number == obj) return i
        }
        return -1
    }

    private fun infoOf(page: Int, annotation: PDFAnnotation, pdfPage: PDFPage? = null): AnnotationInfo? {
        val type = annotation.type
        if (!isEditable(type)) return null
        val id = idOf(annotation) ?: return null
        val number = objectNumberOf(annotation)
        val kind = kindOf(type)
        val bounds = annotation.bounds
        val author = if (annotation.hasAuthor()) annotation.author?.takeIf { it.isNotBlank() } else null
        val date = try {
            annotation.modificationDate?.time?.takeIf { it > 0L } // a mark with no date reads as 0: no date, not 1 January 1970
        } catch (_: Throwable) {
            null
        }
        val quads = if (kind.markup != null && annotation.hasQuadPoints()) {
            annotation.quadPoints.map { ModelQuad(it.ul_x, it.ul_y, it.ur_x, it.ur_y, it.ll_x, it.ll_y, it.lr_x, it.lr_y) }
        } else {
            emptyList()
        }
        val strokes = if (kind == AnnotationKind.Ink && annotation.hasInkList()) {
            annotation.inkList.map { stroke -> stroke.map { InkPoint(it.x, it.y) } }
        } else {
            emptyList()
        }
        return AnnotationInfo(
            id = id, page = page, kind = kind, colorArgb = AnnotationMapping.argbOf(annotation.color), opacity = annotation.opacity, author = author, dateMillis = date,
            bounds = PageRect(bounds.x0, bounds.y0, bounds.x1, bounds.y1), movable = kind.canMove, quads = quads, strokes = strokes,
            strokeWidthPt = if (kind == AnnotationKind.Ink) annotation.borderWidth else null,
            objectNumber = number, indexOnPage = if (pdfPage == null) -1 else withWrappers { w -> indexOfObject(annotsOf(pdfPage, w), number) },
            otherKind = if (kind == AnnotationKind.Other) otherKindOf(type, annotation) else null,
            noteText = if (type == PDFAnnotation.TYPE_TEXT) AnnotationMapping.noteTextOf(runCatching { annotation.contents }.getOrNull()) else null,
        )
    }

    /** What another kind of mark is, in plain words (F-43, "Marks on this page"): a typed signature of ours is a signature whatever its PDF type. */
    private fun otherKindOf(type: Int, annotation: PDFAnnotation): OtherAnnotationKind = when {
        runCatching { signatures.isOurs(annotation) }.getOrDefault(false) -> OtherAnnotationKind.Signature
        type == PDFAnnotation.TYPE_TEXT -> OtherAnnotationKind.Note
        type == PDFAnnotation.TYPE_STAMP -> OtherAnnotationKind.Stamp
        type == PDFAnnotation.TYPE_FREE_TEXT -> OtherAnnotationKind.TextBox
        type == PDFAnnotation.TYPE_SQUARE || type == PDFAnnotation.TYPE_CIRCLE || type == PDFAnnotation.TYPE_LINE || type == PDFAnnotation.TYPE_POLYGON || type == PDFAnnotation.TYPE_POLY_LINE -> OtherAnnotationKind.Shape
        else -> OtherAnnotationKind.Other
    }

    private fun flatBundle(list: List<AnnotationInfo>): Bundle {
        val flat = AnnotationMapping.flatten(list)
        return Bundle().apply {
            putStringArray("ids", flat.ids)
            putIntArray("pages", flat.pages)
            putIntArray("kinds", flat.kinds)
            putIntArray("colors", flat.colors)
            putFloatArray("opacities", flat.opacities)
            putStringArray("authors", flat.authors)
            putLongArray("dates", flat.dates)
            putFloatArray("bounds", flat.bounds)
            putIntArray("movable", flat.movable)
            putIntArray("quadCounts", flat.quadCounts)
            putFloatArray("quads", flat.quads)
            putIntArray("strokeCounts", flat.strokeCounts)
            putIntArray("strokeLengths", flat.strokeLengths)
            putFloatArray("points", flat.points)
            putFloatArray("widths", flat.widths)
            putIntArray("objects", flat.objects)
            putIntArray("indexes", flat.indexes)
            putIntArray("otherKinds", flat.otherKinds)
            putStringArray("noteTexts", flat.noteTexts)
        }
    }

    /** The annotations of one page as MuPDF holds them, in the order they are drawn (the last is on top); they must be destroyed by the caller. */
    private fun annotationsOf(page: Page?): Array<PDFAnnotation> = ((page as? PDFPage)?.annotations) ?: emptyArray()

    private fun readAnnotationsAt(handle: Long, index: Int, x: Float, y: Float): Bundle = try {
        val doc = documents[handle]
        val page = if (doc == null) null else loadPage(doc, index)
        val annotations = annotationsOf(page)
        try {
            val found = ArrayList<AnnotationInfo>()
            for (a in annotations.reversed()) {
                val info = infoOf(index, a, page as? PDFPage) ?: continue
                if (AnnotationMapping.hits(info, x, y)) {
                    found += info
                    annotationPages["$handle/${info.id.value}"] = index
                }
            }
            flatBundle(found)
        } finally {
            annotations.forEach { runCatching { it.destroy() } }
        }
    } catch (_: Throwable) {
        flatBundle(emptyList())
    }

    /** Every mark of the page [index], in the order the page draws them (the last on top), other apps' too; links, widgets and pop-ups are left out (F-43, "Marks on this page"). */
    private fun readAnnotationsOn(handle: Long, index: Int): Bundle = try {
        val doc = documents[handle]
        val page = if (doc == null) null else loadPage(doc, index)
        val annotations = annotationsOf(page)
        try {
            val found = ArrayList<AnnotationInfo>()
            for (a in annotations) {
                val info = infoOf(index, a, page as? PDFPage) ?: continue
                found += info
                annotationPages["$handle/${info.id.value}"] = index
            }
            flatBundle(found)
        } finally {
            annotations.forEach { runCatching { it.destroy() } }
        }
    } catch (_: Throwable) {
        flatBundle(emptyList())
    }

    /** Runs [block] on the annotation named [id], looking on the page it was last seen on first and then on the others; null when there is none. The annotations are let go afterwards. */
    private fun <T> withAnnotation(handle: Long, id: AnnotationId, block: (PDFPage, Int, PDFAnnotation) -> T): T? {
        val doc = documents[handle] ?: return null
        val hint = annotationPages["$handle/${id.value}"]
        val order = (listOfNotNull(hint) + (0 until doc.pageCount)).distinct()
        for (index in order) {
            val page = loadPage(doc, index) as? PDFPage ?: continue
            val annotations = annotationsOf(page)
            try {
                val found = annotations.firstOrNull { it.type.let { t -> isEditable(t) } && idOf(it) == id } ?: continue
                annotationPages["$handle/${id.value}"] = index
                return block(page, index, found)
            } finally {
                annotations.forEach { runCatching { it.destroy() } }
            }
        }
        return null
    }

    private fun readAnnotationById(handle: Long, idValue: String): Bundle = try {
        val id = AnnotationId(idValue)
        val info = withAnnotation(handle, id) { page, index, annotation -> infoOf(index, annotation, page) }
        flatBundle(listOfNotNull(info))
    } catch (_: Throwable) {
        flatBundle(emptyList())
    }

    private fun putMarkup(handle: Long, index: Int, kind: Int, quads: FloatArray, colorArgb: Int, opacity: Float, idValue: String, createdAtMillis: Long): Boolean {
        if (quads.isEmpty() || quads.size % 8 != 0) return false
        val type = when (kind) {
            0 -> PDFAnnotation.TYPE_HIGHLIGHT
            1 -> PDFAnnotation.TYPE_UNDERLINE
            2 -> PDFAnnotation.TYPE_STRIKE_OUT
            3 -> PDFAnnotation.TYPE_SQUIGGLY
            else -> return false
        }
        return try {
            val doc = documents[handle] ?: return false
            val page = loadPage(doc, index) as? PDFPage ?: return false
            val annotation = page.createAnnotation(type)
            writeAuthor(annotation)
            var added = false
            try {
                annotation.setQuadPoints(Array(quads.size / 8) { i ->
                    val o = i * 8
                    Quad(quads[o], quads[o + 1], quads[o + 2], quads[o + 3], quads[o + 4], quads[o + 5], quads[o + 6], quads[o + 7])
                })
                annotation.setColor(AnnotationMapping.rgbOf(colorArgb))
                annotation.setOpacity(opacity.coerceIn(0f, 1f))
                annotation.setName(idValue)
                stampDates(annotation, created = true, atMillis = createdAtMillis) // the time it was first made: a replay keeps it
                annotation.update() // MuPDF draws the appearance, so other readers show the markup too
                added = true
            } finally {
                if (!added) runCatching { page.deleteAnnotation(annotation) }
                annotation.destroy()
            }
            page.update()
            annotationPages["$handle/$idValue"] = index
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun putInk(handle: Long, index: Int, points: FloatArray, strokeLengths: IntArray, colorArgb: Int, thicknessPt: Float, opacity: Float, idValue: String, createdAtMillis: Long): Boolean {
        if (points.isEmpty() || strokeLengths.isEmpty() || strokeLengths.sum() * 2 != points.size || strokeLengths.any { it <= 0 }) return false
        return try {
            val doc = documents[handle] ?: return false
            val page = loadPage(doc, index) as? PDFPage ?: return false
            val annotation = page.createAnnotation(PDFAnnotation.TYPE_INK)
            writeAuthor(annotation)
            var added = false
            try {
                var at = 0
                val strokes = Array(strokeLengths.size) { s -> Array(strokeLengths[s]) { Point(points[(at) * 2], points[(at++) * 2 + 1]) } }
                annotation.setInkList(strokes)
                annotation.setBorderWidth(thicknessPt)
                annotation.setColor(AnnotationMapping.rgbOf(colorArgb))
                annotation.setOpacity(opacity.coerceIn(0f, 1f))
                annotation.setName(idValue)
                stampDates(annotation, created = true, atMillis = createdAtMillis) // the time it was first made: a replay keeps it
                annotation.update()
                added = true
            } finally {
                if (!added) runCatching { page.deleteAnnotation(annotation) }
                annotation.destroy()
            }
            page.update()
            annotationPages["$handle/$idValue"] = index
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Places a typed signature (WO-22): see [TypedSignatures]. "ok", and "missing" when a letter is in no bundled font. */
    private fun putTypedSignature(handle: Long, index: Int, rect: Rect, text: String, styleKey: String, colorArgb: Int, idValue: String): Bundle {
        fun reply(ok: Boolean, missing: String? = null) = Bundle().apply {
            putBoolean("ok", ok)
            if (missing != null) putString("missing", missing)
        }
        if (text.isBlank() || rect.x1 <= rect.x0 || rect.y1 <= rect.y0 || styleKey.isEmpty()) return reply(false)
        return try {
            val doc = documents[handle] ?: return reply(false)
            val pdf = doc.document.asPDF() ?: return reply(false)
            val page = loadPage(doc, index) as? PDFPage ?: return reply(false)
            signatures.place(pdf, page, rect, text, styleKey, AnnotationMapping.rgbOf(colorArgb), idValue, AuthorName.toWrite(authorName))
            page.update()
            annotationPages["$handle/$idValue"] = index
            reply(true)
        } catch (e: MissingLetters) {
            reply(false, e.letters.joinToString(" "))
        } catch (_: Throwable) {
            reply(false)
        }
    }

    /**
     * The dates of a mark the app makes (/CreationDate and /M) or changes (/M): the time of the change, as in any PDF editor (cycle 64 round 2). A date is not personal data (09); the author is another matter and is not written here.
     * A failure to write a date never fails the change.
     */
    private fun stampDates(annotation: PDFAnnotation, created: Boolean, atMillis: Long = 0L) {
        // a mark that is put back from the journal keeps the time it was first made (atMillis); 0 is now
        val now = if (atMillis > 0L) java.util.Date(atMillis) else java.util.Date()
        runCatching { if (created) annotation.setCreationDate(now) }
        runCatching { annotation.setModificationDate(now) }
    }

    /** Delete, move, resize or recolour one annotation: 0 done, 1 no such annotation, 2 could not be done. */
    private fun changeAnnotationOf(handle: Long, idValue: String, what: Int, a: Float, b: Float, c: Float, d: Float, colorArgb: Int): Int = try {
        val id = AnnotationId(idValue)
        val result = withAnnotation(handle, id) { page, index, annotation ->
            val kind = kindOf(annotation.type)
            // a typed signature of ours: its appearance is written again from its text and style (MuPDF would draw a FreeText in its own font, and a stretched box would stretch the letters)
            val pdf = documents[handle]?.document?.asPDF()
            val ours = kind == AnnotationKind.Other && pdf != null && signatures.isOurs(annotation)
            val done = when (what) {
                CHANGE_MOVE -> {
                    when {
                        ours -> {
                            val r = annotation.rect
                            signatures.rewrite(pdf, annotation, Rect(r.x0 + a, r.y0 + b, r.x1 + a, r.y1 + b), null)
                        }
                        kind == AnnotationKind.Ink && annotation.hasInkList() -> {
                            val strokes = annotation.inkList.map { stroke -> stroke.map { InkPoint(it.x, it.y) } }
                            setInk(annotation, AnnotationMapping.translated(strokes, a, b))
                            true
                        }
                        kind == AnnotationKind.Other -> {
                            // another app's annotation: its own appearance stays, and is drawn into the moved rectangle (it is never rebuilt)
                            val r = annotation.rect
                            annotation.setRect(Rect(r.x0 + a, r.y0 + b, r.x1 + a, r.y1 + b))
                            true
                        }
                        else -> false // text markup cannot be moved (F-43)
                    }
                }
                CHANGE_RESIZE -> {
                    when {
                        kind == AnnotationKind.Ink && annotation.hasInkList() -> {
                            val strokes = annotation.inkList.map { stroke -> stroke.map { InkPoint(it.x, it.y) } }
                            setInk(annotation, AnnotationMapping.scaled(strokes, PageRect(a, b, c, d)))
                            true
                        }
                        ours -> signatures.rewrite(pdf, annotation, Rect(a, b, c, d), null)
                        kind == AnnotationKind.Other -> {
                            annotation.setRect(Rect(a, b, c, d))
                            true
                        }
                        else -> false
                    }
                }
                CHANGE_RECOLOUR -> {
                    if (ours) {
                        signatures.rewrite(pdf, annotation, null, AnnotationMapping.rgbOf(colorArgb), a)
                    } else if (kind == AnnotationKind.Other) {
                        false
                    } else {
                        annotation.setColor(AnnotationMapping.rgbOf(colorArgb))
                        annotation.setOpacity(a.coerceIn(0f, 1f))
                        annotation.update()
                        true
                    }
                }
                else -> false
            }
            // moved, resized or recoloured: its modification date is now. **Not for a typed signature of ours and not for another app's mark**: setting /M makes MuPDF draw the appearance again, in its own font,
            // where ours is written by us and the other app's is never rebuilt (the signature tests of WO-22 found it)
            if (done && !ours && kind != AnnotationKind.Other) stampDates(annotation, created = false)
            if (done) page.update()
            if (done) 0 else 2
        }
        result ?: 1
    } catch (_: Throwable) {
        2
    }

    /**
     * Deletes the annotation [idValue] on page [index] (cycle 55): it is looked for among the page's `/Annots` only, its object must be [obj], and MuPDF takes it (and its pop-up) out of the
     * list. **The object stays in the file**, as MuPDF's own delete leaves it: [restoreAnnotationOf] puts it back. 0 done, 1 no such annotation or another object, 2 failed.
     */
    private fun deleteAnnotationOf(handle: Long, index: Int, idValue: String, obj: Int): Int = try {
        val id = AnnotationId(idValue)
        val doc = documents[handle]
        val page = if (doc == null) null else loadPage(doc, index) as? PDFPage
        if (page == null) {
            1
        } else {
            val annotations = annotationsOf(page)
            try {
                val found = annotations.firstOrNull { isEditable(it.type) && idOf(it) == id }
                if (found == null || objectNumberOf(found) != obj) {
                    1
                } else {
                    clearAuthorForDelete(handle, obj, found)
                    page.deleteAnnotation(found)
                    annotationPages.remove("$handle/$idValue")
                    page.update()
                    0
                }
            } finally {
                annotations.forEach { runCatching { it.destroy() } }
            }
        }
    } catch (e: Throwable) {
        lastFailureText = "delete of $idValue (object $obj) threw $e"
        Log.d(TAG_DIAG, "delete of $idValue (object $obj)")
        FailureLog.warn(TAG_DIAG, "deleting a mark threw", e)
        2
    }

    /**
     * **A deleted mark must not keep the person's name in the saved file** (the author setting, OD-33, 09 Privacy): MuPDF's delete only takes the mark out of the page's `/Annots` and leaves its object in the file
     * (that is what makes Undo work), so the object would still hold its `/T`. The author is taken off the object when the mark is deleted and **kept here, in this process, for the Undo**; [restoreIn] puts it back.
     * After a kill the journal replays the add (which writes the name set now: the journal has no author field, the lead's decision (a)) and the delete (which takes it off and keeps it again), so an Undo after a replay finds it here too. A mark with no author
     * has nothing to take off. Touched only on the mupdf thread.
     */
    private val deletedAuthors = HashMap<String, String>()

    private fun clearAuthorForDelete(handle: Long, obj: Int, annotation: PDFAnnotation) {
        val dict = annotation.getObject()
        try {
            val t = dict.get("T")
            try {
                if (t != null && !t.isNull) {
                    deletedAuthors["$handle/$obj"] = t.asString()
                    dict.delete("T")
                }
            } finally {
                t?.let { runCatching { it.destroy() } }
            }
        } finally {
            runCatching { dict.destroy() }
        }
    }

    /**
     * Puts object [obj] back into the `/Annots` of page [index] at [at] (clamped to the list's length), its pop-up right after it, and loads the page again so the annotation is drawn and found
     * (cycle 55). Checks first: object [obj] is an annotation [idValue] names (a `fm-` id by its `/NM`, an `obj-<n>` id by n == obj) and it is not in the list now. 0 done, 1 a check failed, 2 failed.
     */
    private fun restoreAnnotationOf(handle: Long, index: Int, idValue: String, obj: Int, at: Int): Int = try {
        lastFailureText = ""
        withWrappers { w -> restoreIn(w, handle, index, idValue, obj, at) }
    } catch (e: Throwable) {
        lastFailureText = "restore of $idValue (object $obj) threw $e"
        Log.d(TAG_DIAG, "restore of $idValue (object $obj)")
        FailureLog.warn(TAG_DIAG, "restoring a mark threw", e)
        2
    }

    /** Why the last delete or restore failed with 2, for the message of the exception the client throws. */
    @Volatile private var lastFailureText = ""

    private fun restoreIn(w: Wrappers, handle: Long, index: Int, idValue: String, obj: Int, at: Int): Int {
        val id = AnnotationId(idValue)
        val doc = documents[handle]
        val pdf = doc?.document as? PDFDocument
        val page = if (doc == null) null else loadPage(doc, index) as? PDFPage
        val annots = page?.let { annotsOf(it, w) }
        if (doc == null || pdf == null || page == null || annots == null || obj <= 0) return 1
        // the object's own generation, as the file has it: a reference with another generation is a dangling one for a strict reader (MIN-1 of rq-a62393eb35bb)
        val generation = generationInFile(doc, obj)
        if (generation == null) {
            lastFailureText = "restore of $idValue (object $obj): the file could not be read for the object's generation"
            Log.d(TAG_DIAG, lastFailureText)
            Log.w(TAG_DIAG, "a mark was not restored: the file could not be read for its object's generation")
            return 2
        }
        val reference = w.keep(pdf.newIndirect(obj, generation)) ?: return 1
        val dict = w.keep(reference.resolve())
        val isDictionary = dict != null && dict.isDictionary
        val named = if (isDictionary) w.keep(dict!!.get("NM"))?.takeIf { !it.isNull }?.asString() else null
        val subtype = if (isDictionary) w.keep(dict!!.get("Subtype")) else null
        val isAnnotation = subtype != null && !subtype.isNull
        val identityOk = if (id.isOurs) named == id.value else id.value == AnnotationId.ofObject(obj).value
        if (!isAnnotation || !identityOk || indexOfObject(annots, obj) >= 0) return 1
        val popupEntry = w.keep(dict!!.get("Popup"))
        val popupReference = if (popupEntry != null && popupEntry.isIndirect) referenceOf(popupEntry) else null
        val popup = popupReference?.first ?: 0
        // the author that was taken off when the mark was deleted (see [clearAuthorForDelete]) goes back with it
        deletedAuthors.remove("$handle/$obj")?.let { author -> w.keep(pdf.newString(author))?.let { dict!!.put("T", it) } }
        insertAt(pdf, annots, at.coerceIn(0, annots.size()), obj, generation)
        if (popup > 0 && indexOfObject(annots, popup) < 0) insertAt(pdf, annots, indexOfObject(annots, obj) + 1, popup, popupReference!!.second)
        // MuPDF reads a page's `/Annots` when the page is loaded: drop the page and load it again, and check that the page now holds the object
        reloadPage(doc, index)
        if (!pageHolds(doc, index, obj)) {
            lastFailureText = "restore of $idValue (object $obj): the page's annotation list did not take the object"
            Log.d(TAG_DIAG, lastFailureText)
            Log.w(TAG_DIAG, "a mark was not restored: the page's annotation list did not take it")
            insertedButNotLoaded(annots, obj)
            return 2
        }
        annotationPages["$handle/$idValue"] = index
        return 0
    }

    /**
     * Inserts a reference to object [number] into the PDF array [array] at [position] (0 to its length). **Only `delete` and `push` of fresh references are used**: the device probe of cycle 55
     * found that `put(i, ...)` on an array of references left a broken entry after the page was loaded again, and a run after it showed that pushing back the very objects read from the array
     * can leave a broken entry too (an object read from the array may not be kept by the wrapper). So the numbers are read first, the array is emptied, and a new reference is pushed for each
     * number in the new order. **Each reference keeps its generation** (`n g R`, read from the entry's text; the new one has [generation], the file's own): a reference with another generation
     * than the object's own is a dangling one for a strict reader, which drops the annotation, and the rebuild touches every entry of the page (MIN-1 of rq-a62393eb35bb). An array with an entry
     * that is not a reference (or whose text is not `n g R`) is not rebuilt: the new reference goes at its end.
     */
    private fun insertAt(pdf: PDFDocument, array: PDFObject, position: Int, number: Int, generation: Int) {
        val references = (0 until array.size()).map { i ->
            val entry = array.get(i)
            try {
                if (entry != null && entry.isIndirect) referenceOf(entry) else null
            } finally {
                entry?.destroy()
            }
        }
        if (references.any { it == null || it.first <= 0 }) {
            pushReference(pdf, array, number, generation)
            return
        }
        val order = references.filterNotNull().toMutableList()
        order.add(position.coerceIn(0, order.size), number to generation)
        for (i in references.size - 1 downTo 0) array.delete(i)
        for ((n, g) in order) pushReference(pdf, array, n, g)
    }

    /** The object number and the generation of an indirect reference, read from its text (`n g R`), or null when the text is not that. */
    private fun referenceOf(reference: PDFObject): Pair<Int, Int>? = try {
        REFERENCE_TEXT.matchEntire(reference.toString().trim())?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
    } catch (_: Throwable) {
        null
    }

    /**
     * The generation object [number] has in the file the document was opened from: the number in front of `obj` in the object's last definition in the file (a file has an `n g obj` line for every
     * object that is not inside an object stream, whose objects always have generation 0), or 0 when the file has none (an object made in memory since, or one in an object stream). **Read
     * from the file because nothing else survives what a restore must survive**: a Save swaps the document (a new handle), and a kill starts a new engine, so a number remembered when the
     * annotation was deleted is gone; the journalled number is all a replay has. Null when the file cannot be read. Scans from the end in 1 MiB steps (an object updated by an incremental
     * save has its last definition near the end); a restore is a user's undo, so a scan of a very large file is acceptable.
     */
    private fun generationInFile(doc: OpenDocument, number: Int): Int? = try {
        val fd = doc.descriptor.fileDescriptor
        val size = android.system.Os.fstat(fd).st_size
        val pattern = Regex("(?<![0-9])$number[ \\t\\r\\n]+([0-9]{1,5})[ \\t\\r\\n]+obj")
        val chunk = 1 shl 20
        val overlap = 64
        val buffer = ByteArray(chunk + overlap)
        var end = size
        var found: Int? = 0
        var matched = false
        while (end > 0 && !matched) {
            val start = maxOf(0L, end - chunk)
            val length = (minOf(end + overlap, size) - start).toInt()
            var read = 0
            while (read < length) {
                val n = android.system.Os.pread(fd, buffer, read, length - read, start + read)
                if (n <= 0) break
                read += n
            }
            val text = String(buffer, 0, read, Charsets.ISO_8859_1)
            val last = pattern.findAll(text).lastOrNull { start + it.range.first < end } // a match that starts in the overlap belongs to the next chunk, already looked at
            if (last != null) {
                found = last.groupValues[1].toInt()
                matched = true
            }
            end = start
        }
        found
    } catch (_: Throwable) {
        null
    }

    /**
     * Pushes a new reference to object [number] onto [array]. **The wrapper is kept for ever, never destroyed and never left to the finalizer.** MuPDF's Java binding drops the object it is
     * given after `pdf_array_push` without a matching keep (`PDFObject_pushPDFObject`: the push takes over the wrapper's reference), so a wrapper that is finalized afterwards drops the same
     * reference a second time and frees an object the array still holds: that was the entry that was wrong now and then in the device runs of cycle 55 (a destroy right after the push made it
     * wrong every time). A kept wrapper costs a few dozen bytes.
     */
    private fun pushReference(pdf: PDFDocument, array: PDFObject, number: Int, generation: Int) {
        val reference = pdf.newIndirect(number, generation)
        array.push(reference)
        synchronized(pushedReferences) { pushedReferences.add(reference) }
    }

    /** The wrappers [pushReference] has pushed: their reference now belongs to an array, so they must never be finalized. **This list must never be cleared or trimmed.** */
    private val pushedReferences = ArrayList<PDFObject>()

    /** Drops the cached page [index] and loads it again. */
    private fun reloadPage(doc: OpenDocument, index: Int) {
        doc.page?.destroy()
        doc.page = null
        doc.pageIndex = -1
        loadPage(doc, index)
    }

    /** True when the page [index] as loaded now holds an annotation whose object is [obj]. */
    private fun pageHolds(doc: OpenDocument, index: Int, obj: Int): Boolean {
        val loaded = loadPage(doc, index) as? PDFPage ?: return false
        val seen = annotationsOf(loaded)
        try {
            return seen.any { objectNumberOf(it) == obj }
        } finally {
            seen.forEach { runCatching { it.destroy() } }
        }
    }

    /** The object is in the `/Annots` array but the page would not take it: take it out again, so the file is as it was. */
    private fun insertedButNotLoaded(annots: PDFObject, obj: Int) {
        runCatching {
            val at = indexOfObject(annots, obj)
            if (at >= 0) annots.delete(at)
        }
    }

    /** Puts new strokes into an ink annotation and lets MuPDF draw it again. */
    private fun setInk(annotation: PDFAnnotation, strokes: List<List<InkPoint>>) {
        annotation.setInkList(Array(strokes.size) { s -> Array(strokes[s].size) { p -> Point(strokes[s][p].x, strokes[s][p].y) } })
        annotation.update()
    }

    private fun putHighlight(handle: Long, index: Int, quads: FloatArray, colorArgb: Int, createdAtMillis: Long): Boolean {
        if (quads.isEmpty() || quads.size % 8 != 0) return false
        return try {
            val doc = documents[handle] ?: return false
            val page = loadPage(doc, index) as? PDFPage ?: return false
            val annotation = page.createAnnotation(PDFAnnotation.TYPE_HIGHLIGHT)
            writeAuthor(annotation)
            var added = false
            try {
                annotation.setQuadPoints(Array(quads.size / 8) { i ->
                    val o = i * 8
                    Quad(quads[o], quads[o + 1], quads[o + 2], quads[o + 3], quads[o + 4], quads[o + 5], quads[o + 6], quads[o + 7])
                })
                annotation.setColor(
                    floatArrayOf(
                        ((colorArgb shr 16) and 0xFF) / 255f,
                        ((colorArgb shr 8) and 0xFF) / 255f,
                        (colorArgb and 0xFF) / 255f,
                    ),
                )
                stampDates(annotation, created = true, atMillis = createdAtMillis) // /CreationDate and /M, as annotate mode's marks have them (F-43)
                annotation.update() // MuPDF draws the appearance, so other readers show the highlight too
                added = true
            } finally {
                // A highlight that could not be finished must not stay on the page: a later Save would write an empty annotation.
                if (!added) runCatching { page.deleteAnnotation(annotation) }
                annotation.destroy()
            }
            page.update()
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun writeVersion(handle: Long, path: String): Bundle {
        val doc = documents[handle] ?: return writeFailed(WriteFailure.Unknown)
        return try {
            val written = writer.write(doc.document, doc.descriptor.fileDescriptor, doc.repaired, doc.writtenBefore, doc.pageCount, File(path), doc.password)
            doc.writtenBefore = true
            Bundle().apply {
                putInt("code", WRITE_OK)
                putLong("size", written.sizeBytes)
                putString("sha256", written.sha256)
                putBoolean("incremental", written.incremental)
                putBoolean("reopened", written.reopenedOk)
            }
        } catch (e: WriteFailedException) {
            writeFailed(e.reason)
        } catch (e: Throwable) {
            writeFailed(NewVersionWriter.failureOf(e))
        }
    }

    private fun writeFailed(reason: WriteFailure) = Bundle().apply {
        putInt("code", WRITE_FAILED)
        putInt("failure", reason.ordinal)
    }

    private fun opened(handle: Long, pages: Int, repaired: Boolean, kind: DocumentKind, engineFormat: String?) = Bundle().apply {
        putInt("code", CODE_OPENED)
        putLong("handle", handle)
        putInt("pages", pages)
        putBoolean("repaired", repaired)
        putInt("kind", kind.ordinal)
        putString("engineFormat", engineFormat)
    }

    /** The layout the app asked for; all zeros means none was asked for (the document is laid out at the default). */
    private fun layoutOf(width: Float, height: Float, em: Float): LayoutSpec? = if (width <= 0f || height <= 0f || em <= 0f) null else runCatching { LayoutSpec(width, height, em) }.getOrNull()

    /** F-98: lays a flowing document out again. The page the service kept loaded belongs to the old layout and is dropped. */
    private fun layoutDocument(handle: Long, width: Float, height: Float, em: Float): Bundle {
        val reply = Bundle()
        val doc = documents[handle]
        try {
            if (doc == null) {
                reply.putInt("pages", -1)
            } else if (!doc.document.isReflowable) {
                reply.putInt("pages", doc.pageCount)
            } else {
                val spec = LayoutSpec(width, height, em)
                doc.page?.destroy()
                doc.page = null
                doc.pageIndex = -1
                doc.document.layout(spec.widthPt, spec.heightPt, spec.emPt)
                doc.pageCount = doc.document.countPages()
                reply.putInt("pages", doc.pageCount)
            }
        } catch (_: Throwable) {
            reply.putInt("pages", -1)
        }
        return reply
    }

    /** F-98 (cycle 59): where a page is in a flowing document, as plain numbers {chapter, page in the chapter, pages in the chapter}: no MuPDF pointer leaves this process. Null for a document that does not flow or a page that is not there. */
    private fun flowPositionOf(handle: Long, page: Int): IntArray? = try {
        val doc = documents[handle]
        if (doc == null || !doc.document.isReflowable || page < 0 || page >= doc.pageCount) {
            null
        } else {
            val location = doc.document.locationFromPageNumber(page)
            intArrayOf(location.chapter, location.page, doc.document.countPages(location.chapter))
        }
    } catch (e: Throwable) {
        Log.d("EngineService", "the place of page $page could not be read")
        Log.w("EngineService", "the place of a page could not be read: ${FailureLog.brief(e)}")
        null
    }

    /** The page of the layout now at the place {chapter, page in it, pages in it} of another layout: the chapter's first page plus the same proportion of its pages; -1 when the document does not flow. */
    private fun flowPageOf(handle: Long, chapter: Int, pageInChapter: Int, chapterPages: Int): Int = try {
        val doc = documents[handle]
        if (doc == null || !doc.document.isReflowable) {
            -1
        } else {
            val shown = chapter.coerceIn(0, (doc.document.countChapters() - 1).coerceAtLeast(0))
            val pages = doc.document.countPages(shown).coerceAtLeast(1)
            val first = doc.document.pageNumberFromLocation(Location(shown, 0))
            val inside = if (chapterPages <= 0) 0 else (pageInChapter.toLong().coerceAtLeast(0L) * pages / chapterPages).toInt().coerceIn(0, pages - 1)
            (first + inside).coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0))
        }
    } catch (e: Throwable) {
        Log.d("EngineService", "the place of chapter $chapter could not be found")
        Log.w("EngineService", "the place of a chapter could not be found: ${FailureLog.brief(e)}")
        -1
    }

    private fun refused(code: Int, reason: Int = 0) = Bundle().apply {
        putInt("code", code)
        putInt("reason", reason)
    }

    private fun openDocument(file: ParcelFileDescriptor, password: String?, magic: String?, layout: LayoutSpec?): Bundle {
        return when (val outcome = opener.open(file, password, magic, layout)) {
            is DocumentOpener.Outcome.Opened -> {
                val handle = nextHandle++
                documents[handle] = OpenDocument(outcome.document, outcome.pageCount, file, outcome.wasRepaired, password)
                opened(handle, outcome.pageCount, outcome.wasRepaired, outcome.kind, outcome.engineFormat)
            }
            DocumentOpener.Outcome.NeedsPassword -> refusedAndClosed(file, CODE_NEEDS_PASSWORD)
            DocumentOpener.Outcome.WrongPassword -> refusedAndClosed(file, CODE_WRONG_PASSWORD)
            is DocumentOpener.Outcome.Failed -> refusedAndClosed(file, CODE_FAILED, outcome.reason.ordinal)
        }
    }

    private fun refusedAndClosed(file: ParcelFileDescriptor, code: Int, reason: Int = 0): Bundle {
        closeQuietly(file)
        return refused(code, reason)
    }

    private fun closeQuietly(file: ParcelFileDescriptor) {
        try {
            file.close()
        } catch (_: java.io.IOException) {
            // nothing more to do for a descriptor that will not close
        }
    }

    private fun loadPage(doc: OpenDocument, index: Int): Page? {
        if (doc.page == null || doc.pageIndex != index) {
            doc.page?.destroy()
            doc.page = null
            doc.pageIndex = -1
            if (index < 0 || index >= doc.pageCount) return null
            doc.page = doc.document.loadPage(index)
            doc.pageIndex = index
            // before anything is drawn from it: a list whose choices MuPDF does not see gets its rows (K19)
            (doc.page as? PDFPage)?.let { page ->
                try {
                    forms.drawListsLeftEmpty(doc.document.asPDF(), page, index)
                } catch (e: Throwable) {
                    FailureLog.warn("EngineService", "a list's rows could not be drawn as its page was loaded", e)
                }
            }
        }
        return doc.page
    }

    private fun loadPageSize(handle: Long, index: Int): FloatArray? = try {
        val doc = documents[handle] ?: return null
        loadPage(doc, index)?.bounds?.let { floatArrayOf(it.x1 - it.x0, it.y1 - it.y0) }
    } catch (_: Throwable) {
        null
    }

    /**
     * Draws a tile and then **looks at MuPDF's native cache against its budget** (the same check as the timer's, see [onCreate]). **Why here and not only on the timer:** the peak follows the check interval on a fast phone.
     * MuPDF's own store limit is 256 MB and the timer runs once a second, on this same thread, so between two checks a phone that draws fast fills the store far past the 100 MB budget (a Galaxy Z Fold6 reached 349 MB
     * of native memory on the 330 MB test file; on the pdf-fold emulator the peak was 177 MB with the check every 1 s, 257 MB every 4 s and 130 MB after every tile). The timer stays as the safety (it also catches
     * what is not drawn by a tile). Both run on the MuPDF thread, so they never run together. **At most every [NativeCacheBudget.TILE_CHECK_INTERVAL_MILLIS]:** reading the native heap asks the allocator for its
     * statistics, which is not free on a newer Android (about 3 ms a tile on the pdf-fold emulator), so it is not done after every single tile; 100 ms still bounds the peak by what a phone draws in a tenth of a second.
     */
    private fun drawTile(handle: Long, index: Int, scale: Float, left: Int, top: Int, width: Int, height: Int, cookie: Cookie): Boolean {
        try {
            return drawTileOnly(handle, index, scale, left, top, width, height, cookie)
        } finally {
            val now = System.nanoTime()
            if (now - lastTileCheckNanos >= NativeCacheBudget.TILE_CHECK_INTERVAL_MILLIS * 1_000_000L) {
                lastTileCheckNanos = now
                if (budget.shouldShrink(Debug.getNativeHeapAllocatedSize())) com.artifex.mupdf.fitz.Context.shrinkStore(budget.shrinkToPercent)
            }
        }
    }

    /** When the budget was last looked at after a tile ([drawTile]); touched only on the MuPDF thread. */
    private var lastTileCheckNanos = 0L

    private fun drawTileOnly(handle: Long, index: Int, scale: Float, left: Int, top: Int, width: Int, height: Int, cookie: Cookie): Boolean {
        val out = tileBuffer ?: return false
        if (width <= 0 || height <= 0 || width * height * 4 > out.capacity()) return false
        return try {
            val doc = documents[handle] ?: return false
            val p = loadPage(doc, index) ?: return false
            var bmp = scratch
            if (bmp == null || bmp.width != width || bmp.height != height) {
                bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                scratch = bmp
            }
            bmp.eraseColor(WHITE)
            val device = AndroidDrawDevice(bmp, left, top)
            try {
                p.run(device, Matrix(scale), cookie)
                device.close()
            } finally {
                device.destroy()
            }
            // An aborted render is partly drawn: do not hand it out.
            if (cookie.incomplete) return false
            out.position(0)
            bmp.copyPixelsToBuffer(out)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * A save ended in a swap of the base: the authors kept for the deleted marks of [from] now belong to [to], the handle of the saved file (object numbers are the same in both), so an Undo after a Save still puts the
     * author back. Called before [from] is closed ([closeDocument] drops what is left under it). Touched only on the mupdf thread.
     */
    private fun carryDeletedAuthorsOf(from: Long, to: Long) {
        if (from == to) return
        val moved = deletedAuthors.keys.filter { it.startsWith("$from/") }
        for (key in moved) deletedAuthors.remove(key)?.let { author -> deletedAuthors["$to/" + key.substring("$from/".length)] = author }
    }

    private fun closeDocument(handle: Long) {
        val doc = documents.remove(handle) ?: return
        deletedAuthors.keys.removeAll { it.startsWith("$handle/") }
        doc.page?.destroy()
        doc.document.destroy()
        closeQuietly(doc.descriptor)
    }

    private fun closeAll() {
        for (handle in documents.keys.toList()) closeDocument(handle)
    }

    internal companion object {
        /** The log tag of the delete and restore diagnostics (cycle 55, the device probe). */
        const val TAG_DIAG = "FoldmarkRestore"
        private val REFERENCE_TEXT = Regex("([0-9]+)[ \t\r\n]+([0-9]+)[ \t\r\n]+R")
        const val CHANGE_MOVE = 1
        const val CHANGE_RESIZE = 2
        const val CHANGE_RECOLOUR = 3
        const val CODE_OPENED = 0
        const val CODE_NEEDS_PASSWORD = 1
        const val CODE_WRONG_PASSWORD = 2
        const val CODE_FAILED = 3
        const val WRITE_OK = 0
        const val WRITE_FAILED = 1
        const val TILE_BUFFER_BYTES = 512 * 512 * 4
        private const val WHITE = 0xFFFFFFFF.toInt()
    }
}

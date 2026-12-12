// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.system.Os
import android.os.RemoteException
import android.os.SharedMemory
import android.util.Log
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AuthorName
import com.tworabbitssoftware.foldmark.core.model.FailureLog
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormInfo
import com.tworabbitssoftware.foldmark.core.model.XfaKind
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.SearchHit
import com.tworabbitssoftware.foldmark.core.model.SearchOptions
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import com.tworabbitssoftware.foldmark.engine.api.AnnotationNotFoundException
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineDiedException
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.DocumentKind
import com.tworabbitssoftware.foldmark.core.model.FileFormats
import com.tworabbitssoftware.foldmark.core.model.FlowPosition
import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.core.model.LayoutSpec
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.LinkTarget
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.OutlineList
import com.tworabbitssoftware.foldmark.engine.api.OutlineTree
import com.tworabbitssoftware.foldmark.engine.api.PageLink
import com.tworabbitssoftware.foldmark.engine.api.PageSearch
import com.tworabbitssoftware.foldmark.engine.api.PageText
import com.tworabbitssoftware.foldmark.engine.api.PageTextTree
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextPoint
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TextSelection
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteFailedException
import com.tworabbitssoftware.foldmark.engine.api.WriteFailure
import com.tworabbitssoftware.foldmark.engine.api.WriteResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [PdfEngine] over MuPDF, with MuPDF running in the `:engine` process behind a bound service (check M10).
 *
 * - The app hands over a seekable file descriptor; the service reads the PDF from it.
 * - Tiles come back through one shared-memory buffer that is registered once per connection (the way M10 measured fastest:
 *   about 1.4 ms of crossing overhead for a 512 by 512 tile on an emulator); the pixels are then copied into a bitmap the caller owns.
 * - **Several documents** can be open; each is named by a [DocumentHandle]. A handle carries the number of the engine process that issued
 *   it (its epoch), so a handle from a process that died is recognised and refused with [EngineDiedException].
 * - If the engine process dies, a running call throws [EngineDiedException], [events] emits [EngineEvent.Died], and the next call starts
 *   a new engine process. The new process does not know the documents; each session reopens its own.
 * - **Every call has a deadline** ([Deadlines]) that starts when the call starts running. A call that passes it kills the engine process
 *   (`Process.killProcess`, same app user) and counts as a death, so a hung engine is recovered by the normal Reloading path.
 * - One call runs at a time; the service has one MuPDF thread anyway. A tile whose caller is cancelled is aborted in the engine.
 */
class MuPdfEngine(
    context: Context,
    private val deadlines: Deadlines = Deadlines(),
    /**
     * For tests only: runs on the call's worker thread at the start of every guarded call, before the engine is asked. A test passes one that blocks, to
     * make a call that never returns before its deadline, which no real render can do reliably (a small tile can finish in a millisecond).
     */
    private val beforeEachCall: (() -> Unit)? = null,
    /**
     * What the author name is when the engine has not been told one in this run ([setAuthorName]): asked when an engine process starts. The app passes the stored setting (F-43), so a mark made in a new run
     * carries the name that was set earlier. Blank means no author is written.
     */
    private val authorProvider: () -> String = { "" },
) : PdfEngine {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val guard = CallGuard(scope, Dispatchers.IO)
    private val connectLock = Mutex()
    private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 8)
    override val events: Flow<EngineEvent> = _events

    @Volatile private var current: Connection? = null

    @Volatile private var shutDown = false
    private val epochs = AtomicLong(0)
    private val renderIds = AtomicLong(0)

    /** The size of each open document's file in bytes, by handle id: a write gets a deadline that grows with it. */
    private val documentSizes = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    /** The epoch of the engine process that was killed because a call passed its deadline (for the exception that follows). */
    @Volatile private var killedEpoch = 0L

    /** One live connection to one engine process. */
    private inner class Connection(
        val service: IEngineService,
        val binder: IBinder,
        val serviceConnection: ServiceConnection,
    ) {
        val epoch: Long = epochs.incrementAndGet()
        val dead = AtomicBoolean(false)
        var pid: Int = 0
        var memory: SharedMemory? = null
        var view: ByteBuffer? = null
    }

    override suspend fun open(source: FdProvider, password: String?): OpenResult = openWith(source, password, null, null, null)

    override suspend fun open(source: FdProvider, password: String?, hint: FormatHint, layout: LayoutSpec?): OpenResult = openWith(source, password, hint, FileFormats.magicOf(hint), layout)

    /** The one open. [hint] is null for the old two-argument open (no word about the type: MuPDF is told nothing). */
    private suspend fun openWith(source: FdProvider, password: String?, hint: FormatHint?, magic: String?, layout: LayoutSpec?): OpenResult {
        check(!shutDown) { "The engine was shut down" }
        return guarded(deadlines.openMillis, handle = null) { connection ->
            val descriptor = source.open()
            val sizeBytes = runCatching { Os.fstat(descriptor.fileDescriptor).st_size }.getOrDefault(0L)
            try {
                val reply = connection.service.open(descriptor, password, magic, layout?.widthPt ?: 0f, layout?.heightPt ?: 0f, layout?.emPt ?: 0f)
                when (reply.getInt("code")) {
                    EngineService.CODE_OPENED -> {
                        val handle = handleOf(connection.epoch, reply.getLong("handle"))
                        documentSizes[handle.id] = sizeBytes // a write of this document gets a deadline that grows with its size
                        val kind = DocumentKind.entries.getOrElse(reply.getInt("kind")) { DocumentKind.Pdf }
                        OpenResult.Opened(
                            handle = handle,
                            pageCount = reply.getInt("pages"),
                            wasRepaired = repairedFlag(reply),
                            epoch = connection.epoch,
                            kind = kind,
                            format = formatOf(hint, kind, reply.getString("engineFormat")),
                        )
                    }
                    EngineService.CODE_NEEDS_PASSWORD -> OpenResult.NeedsPassword
                    EngineService.CODE_WRONG_PASSWORD -> OpenResult.WrongPassword
                    else -> OpenResult.Failed(CannotOpenReason.entries.getOrElse(reply.getInt("reason")) { CannotOpenReason.Unknown })
                }
            } finally {
                descriptor.close() // the engine process has its own copy
            }
        }
    }

    /** The format of a document that opened: **what MuPDF says it is wins**; the hint tells apart what one handler reads and names what MuPDF does not ([FileFormats.resolve], cycle 59). */
    private fun formatOf(hint: FormatHint?, kind: DocumentKind, engineName: String?): DocumentFormat = FileFormats.resolve(hint, kind, engineName)

    override suspend fun layout(handle: DocumentHandle, spec: LayoutSpec): Int =
        guarded(deadlines.openMillis, handle) { connection ->
            val pages = connection.service.layout(serviceHandle(handle), spec.widthPt, spec.heightPt, spec.emPt).getInt("pages", -1)
            if (pages < 0) throw IOException("The document could not be laid out")
            pages
        }

    override suspend fun flowPosition(handle: DocumentHandle, page: Int): FlowPosition? =
        guarded(deadlines.quickMillis, handle) { connection ->
            connection.service.flowPosition(serviceHandle(handle), page)?.takeIf { it.size == 3 && it[2] >= 1 && it[1] in 0 until it[2] && it[0] >= 0 }?.let { FlowPosition(it[0], it[1], it[2]) }
        }

    override suspend fun pageOf(handle: DocumentHandle, position: FlowPosition): Int =
        guarded(deadlines.quickMillis, handle) { connection ->
            val page = connection.service.pageOf(serviceHandle(handle), position.chapter, position.pageInChapter, position.chapterPages)
            if (page < 0) throw IOException("The document does not flow")
            page
        }

    private fun repairedFlag(reply: android.os.Bundle): Boolean = repairedFrom(reply.containsKey("repaired"), reply.getBoolean("repaired"))

    override suspend fun pageSize(handle: DocumentHandle, page: Int): PageSize =
        guarded(deadlines.quickMillis, handle) { connection ->
            val size = connection.service.pageSize(serviceHandle(handle), page) ?: throw IOException("Page $page could not be loaded")
            PageSize(size[0], size[1])
        }

    override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap {
        val renderId = renderIds.incrementAndGet()
        return guarded(deadlines.tileMillis, handle, onCancel = { abortRender(renderId) }) { connection ->
            val ok = connection.service.renderTile(
                serviceHandle(handle), request.page, request.scale, request.left, request.top, request.width, request.height, renderId,
            )
            if (!ok) throw IOException("The tile of page ${request.page} could not be drawn")
            val bitmap = Bitmap.createBitmap(request.width, request.height, Bitmap.Config.ARGB_8888)
            val pixels = checkNotNull(connection.view).duplicate()
            pixels.position(0)
            pixels.limit(request.width * request.height * BYTES_PER_PIXEL)
            bitmap.copyPixelsFromBuffer(pixels)
            bitmap
        }
    }

    override suspend fun close(handle: DocumentHandle) {
        try {
            guard.call(deadlines.quickMillis, onDeadline = { killCurrent() }) {
                val connection = current
                if (connection != null && !connection.dead.get() && epochOf(handle) == connection.epoch) {
                    try {
                        connection.service.close(serviceHandle(handle))
                        documentSizes.remove(handle.id)
                    } catch (_: RemoteException) {
                        died(connection)
                    }
                }
            }
        } catch (_: DeadlinePassed) {
            // the engine was killed; the document went with it
        }
    }

    /**
     * Writes the complete new version straight to [pendingFile] from the engine process ([NewVersionWriter]). It runs under the call lock with the
     * write deadline for the size of this document ([Deadlines.forWrite]); past it the engine is killed. A cancelled write gets the full deadline to
     * end, not the short wait of a tile. A failed write throws [WriteFailedException] with its reason.
     */
    override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult {
        val deadline = deadlines.forWrite(documentSizes[handle.id] ?: 0L)
        return guarded(deadline, handle, cancelWaitMillis = deadline) { connection ->
            val reply = connection.service.writeNewVersion(serviceHandle(handle), pendingFile.absolutePath)
            if (reply.getInt("code") != EngineService.WRITE_OK) {
                throw WriteFailedException(WriteFailure.entries.getOrElse(reply.getInt("failure")) { WriteFailure.Unknown })
            }
            WriteResult(
                sizeBytes = reply.getLong("size"),
                sha256 = checkNotNull(reply.getString("sha256")) { "The engine's write reply has no checksum" },
                incremental = reply.getBoolean("incremental"),
                reopenedOk = reply.getBoolean("reopened"),
            )
        }
    }

    override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? =
        guarded(deadlines.quickMillis, handle) { connection ->
            val reply = connection.service.wordAt(serviceHandle(handle), page, x, y)
            if (!reply.getBoolean("found")) {
                null
            } else {
                val q = checkNotNull(reply.getFloatArray("quad")) { "The engine's word reply has no shape" }
                TextRange(page, checkNotNull(reply.getString("text")), listOf(Quad(q[0], q[1], q[2], q[3], q[4], q[5], q[6], q[7])))
            }
        }

    override suspend fun pageText(handle: DocumentHandle, page: Int): PageText =
        guarded(deadlines.quickMillis, handle) { connection ->
            // A reply that a live engine could not send is asked for once more with half the budget; only if that fails too is the page a page with no readable text, cut short
            // (WO-6 round 2, rq-7b6b812bd8a4; WO-9 round 3, rq-58bd39b4f4ab: the binder's buffer is shared by every reply in flight).
            PageTextRetry.read { maxBytes ->
                orWhenTooLarge(connection, null) { readPageTextOf(connection, handle, page, maxBytes) }
            }
        }

    private fun readPageTextOf(connection: Connection, handle: DocumentHandle, page: Int, maxBytes: Int): PageText {
        val reply = connection.service.pageText(serviceHandle(handle), page, maxBytes)
        val blocks = reply.getIntArray("blocks") ?: IntArray(0)
        val lines = reply.getIntArray("lines") ?: IntArray(0)
        val texts = reply.getStringArray("texts") ?: emptyArray()
        val bounds = reply.getFloatArray("bounds") ?: FloatArray(0)
        val n = minOf(blocks.size, lines.size, texts.size, bounds.size / 4)
        val tree = PageTextTree.build(List(n) { i -> PageTextTree.Row(blocks[i], lines[i], texts[i], bounds[i * 4], bounds[i * 4 + 1], bounds[i * 4 + 2], bounds[i * 4 + 3]) }, maxBytes)
        return if (reply.getBoolean("truncated") && !tree.truncated) PageText(tree.blocks, truncated = true) else tree
    }

    override suspend fun addHighlight(handle: DocumentHandle, page: Int, quads: List<Quad>, colorArgb: Int, createdAtMillis: Long) {
        val flat = FloatArray(quads.size * 8)
        quads.forEachIndexed { i, q ->
            floatArrayOf(q.ulX, q.ulY, q.urX, q.urY, q.llX, q.llY, q.lrX, q.lrY).copyInto(flat, i * 8)
        }
        guarded(deadlines.quickMillis, handle) { connection ->
            if (!connection.service.addHighlight(serviceHandle(handle), page, flat, colorArgb, createdAtMillis)) throw IOException("The highlight could not be added to page $page")
        }
    }

    // ---------------------------------------------------------------- the annotation core (WO-17)

    override suspend fun addMarkup(handle: DocumentHandle, page: Int, kind: MarkupKind, quads: List<Quad>, colorArgb: Int, opacity: Float, id: AnnotationId, createdAtMillis: Long) {
        val flat = FloatArray(quads.size * 8)
        quads.forEachIndexed { i, q -> floatArrayOf(q.ulX, q.ulY, q.urX, q.urY, q.llX, q.llY, q.lrX, q.lrY).copyInto(flat, i * 8) }
        guarded(deadlines.quickMillis, handle) { connection ->
            if (!connection.service.addMarkup(serviceHandle(handle), page, kind.ordinal, flat, colorArgb, opacity, id.value, createdAtMillis)) throw IOException("The $kind could not be added to page $page")
        }
    }

    override suspend fun addInk(handle: DocumentHandle, page: Int, strokes: List<List<InkPoint>>, colorArgb: Int, thicknessPt: Float, opacity: Float, id: AnnotationId, createdAtMillis: Long) {
        val points = FloatArray(strokes.sumOf { it.size } * 2)
        var at = 0
        for (stroke in strokes) for (p in stroke) {
            points[at++] = p.x
            points[at++] = p.y
        }
        val lengths = IntArray(strokes.size) { strokes[it].size }
        guarded(deadlines.quickMillis, handle) { connection ->
            if (!connection.service.addInk(serviceHandle(handle), page, points, lengths, colorArgb, thicknessPt, opacity, id.value, createdAtMillis)) throw IOException("The ink could not be added to page $page")
        }
    }

    override suspend fun addTypedSignature(handle: DocumentHandle, page: Int, rect: PageRect, text: String, style: TypeStyle, colorArgb: Int, id: AnnotationId) {
        guarded(deadlines.quickMillis, handle) { connection ->
            val reply = connection.service.addTypedSignature(serviceHandle(handle), page, rect.left, rect.top, rect.right, rect.bottom, text, style.key, colorArgb, id.value)
            if (!reply.getBoolean("ok")) {
                val missing = reply.getString("missing").orEmpty()
                throw IOException(if (missing.isNotEmpty()) "No bundled font has: $missing" else "The typed signature could not be added to page $page")
            }
        }
    }

    /** The author name for the marks the engine makes (F-43): kept here, given to the engine now if it runs and to every new engine process when it starts ([connect]). Blank means no author is written. */
    @Volatile private var authorName: String? = null

    override suspend fun setAuthorName(name: String) {
        val cleaned = AuthorName.clean(name)
        authorName = cleaned
        if (current?.takeIf { !it.dead.get() } == null) return // no engine process yet: it is told when it starts
        guarded(deadlines.quickMillis, null) { connection -> connection.service.setAuthorName(cleaned) }
    }

    override suspend fun carryDeletedAuthors(from: DocumentHandle, to: DocumentHandle) {
        guarded(deadlines.quickMillis, from) { connection -> connection.service.carryDeletedAuthors(serviceHandle(from), serviceHandle(to)) }
    }

    override suspend fun annotationsAt(handle: DocumentHandle, page: Int, x: Float, y: Float): List<AnnotationInfo> =
        guarded(deadlines.quickMillis, handle) { connection ->
            orWhenTooLarge(connection, emptyList<AnnotationInfo>()) { AnnotationMapping.unflatten(flatOf(connection.service.annotationsAt(serviceHandle(handle), page, x, y))) }
        }

    override suspend fun annotationsOn(handle: DocumentHandle, page: Int): List<AnnotationInfo> =
        guarded(deadlines.quickMillis, handle) { connection ->
            orWhenTooLarge(connection, emptyList<AnnotationInfo>()) { AnnotationMapping.unflatten(flatOf(connection.service.annotationsOn(serviceHandle(handle), page))) }
        }

    override suspend fun annotation(handle: DocumentHandle, id: AnnotationId): AnnotationInfo? =
        guarded(deadlines.quickMillis, handle) { connection ->
            orWhenTooLarge(connection, null) { AnnotationMapping.unflatten(flatOf(connection.service.annotationById(serviceHandle(handle), id.value))).firstOrNull() }
        }

    override suspend fun deleteAnnotation(handle: DocumentHandle, page: Int, id: AnnotationId, obj: Int) {
        val (result, why) = guarded(deadlines.quickMillis, handle) { connection ->
            val r = connection.service.deleteAnnotation(serviceHandle(handle), page, id.value, obj)
            r to (if (r >= 2) connection.service.lastFailure() else "")
        }
        interpret(result, id, "delete", why)
    }

    override suspend fun restoreAnnotation(handle: DocumentHandle, page: Int, id: AnnotationId, obj: Int, at: Int) {
        val (result, why) = guarded(deadlines.quickMillis, handle) { connection ->
            val r = connection.service.restoreAnnotation(serviceHandle(handle), page, id.value, obj, at)
            r to (if (r >= 2) connection.service.lastFailure() else "")
        }
        interpret(result, id, "restore", why)
    }

    override suspend fun formInfo(handle: DocumentHandle): FormInfo =
        guarded(deadlines.quickMillis, handle) { connection ->
            val reply = connection.service.formInfo(serviceHandle(handle))
            FormInfo(reply.getBoolean("acro"), XfaKind.entries.getOrNull(reply.getInt("xfa")) ?: XfaKind.None, reply.getBoolean("scripts"))
        }

    override suspend fun formFields(handle: DocumentHandle, page: Int): List<FormField> =
        guarded(deadlines.quickMillis, handle) { connection ->
            orWhenTooLarge(connection, emptyList<FormField>()) { FormMapping.unflatten(page, flatFieldsOf(connection.service.formFields(serviceHandle(handle), page))) }
        }

    override suspend fun setFieldValue(handle: DocumentHandle, page: Int, field: FormFieldId, value: String) {
        val (result, why) = guarded(deadlines.quickMillis, handle) { connection ->
            val r = connection.service.setFieldValue(serviceHandle(handle), page, field.value, value)
            r to (if (r >= 2) connection.service.lastFailure() else "")
        }
        when (result) {
            0 -> Unit
            1 -> throw IOException("There is no field $field on page ${page + 1}")
            else -> throw IOException("The field $field could not be set" + if (why.isEmpty()) "" else ": $why")
        }
    }

    private fun flatFieldsOf(reply: Bundle): FlatFields = FlatFields(
        ids = reply.getStringArray("ids") ?: emptyArray(),
        kinds = reply.getIntArray("kinds") ?: IntArray(0),
        labels = reply.getStringArray("labels") ?: emptyArray(),
        values = reply.getStringArray("values") ?: emptyArray(),
        flags = reply.getIntArray("flags") ?: IntArray(0),
        maxLengths = reply.getIntArray("maxLengths") ?: IntArray(0),
        widgetCounts = reply.getIntArray("widgetCounts") ?: IntArray(0),
        widgetRects = reply.getFloatArray("widgetRects") ?: FloatArray(0),
        widgetValues = reply.getStringArray("widgetValues") ?: emptyArray(),
        optionCounts = reply.getIntArray("optionCounts") ?: IntArray(0),
        optionValues = reply.getStringArray("optionValues") ?: emptyArray(),
        optionLabels = reply.getStringArray("optionLabels") ?: emptyArray(),
    )

    override suspend fun moveAnnotation(handle: DocumentHandle, id: AnnotationId, dx: Float, dy: Float) = change(handle, id, EngineService.CHANGE_MOVE, dx, dy, 0f, 0f, 0, "move")

    override suspend fun resizeAnnotation(handle: DocumentHandle, id: AnnotationId, to: PageRect) =
        change(handle, id, EngineService.CHANGE_RESIZE, to.left, to.top, to.right, to.bottom, 0, "resize")

    override suspend fun recolourAnnotation(handle: DocumentHandle, id: AnnotationId, colorArgb: Int, opacity: Float) =
        change(handle, id, EngineService.CHANGE_RECOLOUR, opacity, 0f, 0f, 0f, colorArgb, "recolour")

    private suspend fun change(handle: DocumentHandle, id: AnnotationId, what: Int, a: Float, b: Float, c: Float, d: Float, colorArgb: Int, name: String) {
        val result = guarded(deadlines.quickMillis, handle) { connection -> connection.service.changeAnnotation(serviceHandle(handle), id.value, what, a, b, c, d, colorArgb) }
        interpret(result, id, name)
    }

    /** The engine's answer to a change: 0 done, 1 no such annotation (a failed check), anything else a failure of the engine. */
    private fun interpret(result: Int, id: AnnotationId, name: String, why: String = "") {
        when (result) {
            0 -> Unit
            1 -> throw AnnotationNotFoundException(id)
            else -> throw IOException("The engine could not $name the annotation $id" + if (why.isEmpty()) "" else ": $why")
        }
    }

    private fun flatOf(reply: Bundle): FlatAnnotations = FlatAnnotations(
        ids = reply.getStringArray("ids") ?: emptyArray(),
        pages = reply.getIntArray("pages") ?: IntArray(0),
        kinds = reply.getIntArray("kinds") ?: IntArray(0),
        colors = reply.getIntArray("colors") ?: IntArray(0),
        opacities = reply.getFloatArray("opacities") ?: FloatArray(0),
        authors = reply.getStringArray("authors")?.let { a -> Array<String?>(a.size) { a[it] } } ?: emptyArray(),
        dates = reply.getLongArray("dates") ?: LongArray(0),
        bounds = reply.getFloatArray("bounds") ?: FloatArray(0),
        movable = reply.getIntArray("movable") ?: IntArray(0),
        quadCounts = reply.getIntArray("quadCounts") ?: IntArray(0),
        quads = reply.getFloatArray("quads") ?: FloatArray(0),
        strokeCounts = reply.getIntArray("strokeCounts") ?: IntArray(0),
        strokeLengths = reply.getIntArray("strokeLengths") ?: IntArray(0),
        points = reply.getFloatArray("points") ?: FloatArray(0),
        widths = reply.getFloatArray("widths") ?: FloatArray(0),
        objects = reply.getIntArray("objects") ?: IntArray(0),
        indexes = reply.getIntArray("indexes") ?: IntArray(0),
        otherKinds = reply.getIntArray("otherKinds") ?: IntArray(0),
        noteTexts = reply.getStringArray("noteTexts")?.let { a -> Array<String?>(a.size) { a[it] } } ?: emptyArray(),
    )

    /**
     * A reply that did not arrive although the engine process is **alive** was too large for the binder: the driver fails the reply and the caller is told the object
     * is dead. That is no death (nothing is restarted, nothing reopened): [whenTooLarge] stands in for the reply. A process that really died answers no ping, and the
     * exception goes on to [guarded] as a death (WO-6 round 2).
     */
    private inline fun <T> orWhenTooLarge(connection: Connection, whenTooLarge: T, call: () -> T): T =
        try {
            call()
        } catch (e: RemoteException) {
            if (connection.binder.pingBinder()) {
                FailureLog.warn(TAG, "the engine's reply was too large for the binder; the engine is alive and is not restarted", e)
                whenTooLarge
            } else {
                throw e
            }
        }

    override suspend fun outline(handle: DocumentHandle): OutlineList =
        guarded(deadlines.quickMillis, handle) { connection ->
            // an outline that cannot be sent is a list cut short to nothing, which the screen says in so many words
            orWhenTooLarge(connection, OutlineList(emptyList(), truncated = true)) {
                val reply = connection.service.outline(serviceHandle(handle))
                val depths = reply.getIntArray("depths") ?: IntArray(0)
                val titles = reply.getStringArray("titles") ?: emptyArray()
                val pages = reply.getIntArray("pages") ?: IntArray(0)
                val n = minOf(depths.size, titles.size, pages.size)
                OutlineList(OutlineTree.build(List(n) { OutlineTree.Row(depths[it], titles[it], pages[it]) }), truncated = reply.getBoolean("truncated"))
            }
        }

    override suspend fun links(handle: DocumentHandle, page: Int): List<PageLink> =
        guarded(deadlines.quickMillis, handle) { connection ->
            orWhenTooLarge(connection, emptyList<PageLink>()) { readLinksOf(connection, handle, page) }
        }

    private fun readLinksOf(connection: Connection, handle: DocumentHandle, page: Int): List<PageLink> {
        val reply = connection.service.links(serviceHandle(handle), page)
        val bounds = reply.getFloatArray("bounds") ?: FloatArray(0)
        val pages = reply.getIntArray("pages") ?: IntArray(0)
        val uris = reply.getStringArray("uris") ?: emptyArray()
        val n = minOf(bounds.size / 4, pages.size, uris.size)
        return List(n) { i ->
            val target = if (pages[i] >= 0) LinkTarget.InDocument(pages[i], uris[i]?.takeIf { it.isNotEmpty() }) else LinkTarget.Address(uris[i].orEmpty())
            PageLink(bounds[i * 4], bounds[i * 4 + 1], bounds[i * 4 + 2], bounds[i * 4 + 3], target)
        }
    }

    override suspend fun resolveLink(handle: DocumentHandle, destination: String): Int? =
        guarded(deadlines.quickMillis, handle) { connection -> connection.service.resolveLink(serviceHandle(handle), destination).takeIf { it >= 0 } }

    override suspend fun search(handle: DocumentHandle, page: Int, query: String, options: SearchOptions): PageSearch =
        guarded(deadlines.quickMillis, handle) { connection ->
            val flags = (if (options.matchCase) 1 else 0) or (if (options.wholeWords) 2 else 0)
            // like the page text: a reply a live engine could not send is asked for once more with half the budget; only then is the page "searched, but cut short"
            // (the binder's buffer is shared by every reply in flight, WO-9 round 3). Text was there if the engine said so: a lost reply never makes a page "no text".
            for (budget in PageTextRetry.budgets) {
                val found = orWhenTooLarge(connection, null) { readSearchOf(connection, handle, page, query.take(MAX_QUERY_CHARS), flags, budget) }
                if (found != null) return@guarded found
            }
            PageSearch(emptyList(), hadText = true, truncated = true)
        }

    private fun readSearchOf(connection: Connection, handle: DocumentHandle, page: Int, query: String, flags: Int, maxBytes: Int): PageSearch {
        val reply = connection.service.search(serviceHandle(handle), page, query, flags, PageSearch.MAX_HITS_PER_PAGE, maxBytes)
        val counts = reply.getIntArray("quadCounts") ?: IntArray(0)
        val quads = reply.getFloatArray("quads") ?: FloatArray(0)
        val before = reply.getStringArray("before") ?: emptyArray()
        val matches = reply.getStringArray("matches") ?: emptyArray()
        val after = reply.getStringArray("after") ?: emptyArray()
        val n = minOf(counts.size, before.size, matches.size, after.size)
        val hits = ArrayList<SearchHit>(n)
        var at = 0
        for (i in 0 until n) {
            val c = counts[i]
            if (c < 0 || (at + c) * 8 > quads.size) break
            val shapes = List(c) { k -> quadAt(quads, (at + k) * 8) }
            at += c
            hits += SearchHit(page, i, shapes, before[i].orEmpty(), matches[i].orEmpty(), after[i].orEmpty())
        }
        return PageSearch(hits, hadText = reply.getBoolean("hadText"), truncated = reply.getBoolean("truncated"))
    }

    private fun quadAt(flat: FloatArray, o: Int) = Quad(flat[o], flat[o + 1], flat[o + 2], flat[o + 3], flat[o + 4], flat[o + 5], flat[o + 6], flat[o + 7])

    override suspend fun textBetween(handle: DocumentHandle, from: TextPoint, to: TextPoint): TextSelection =
        guarded(deadlines.quickMillis, handle) { connection ->
            for (budget in PageTextRetry.budgets) {
                val found = orWhenTooLarge(connection, null) { readSelectionOf(connection, handle, from, to, budget) }
                if (found != null) return@guarded found
            }
            TextSelection("", emptyList(), truncated = true)
        }

    private fun readSelectionOf(connection: Connection, handle: DocumentHandle, from: TextPoint, to: TextPoint, maxBytes: Int): TextSelection {
        val reply = connection.service.textBetween(serviceHandle(handle), from.page, from.x, from.y, to.page, to.x, to.y, maxBytes)
        val pages = reply.getIntArray("pages") ?: IntArray(0)
        val texts = reply.getStringArray("texts") ?: emptyArray()
        val counts = reply.getIntArray("quadCounts") ?: IntArray(0)
        val quads = reply.getFloatArray("quads") ?: FloatArray(0)
        val n = minOf(pages.size, texts.size, counts.size)
        val parts = ArrayList<TextRange>(n)
        var at = 0
        for (i in 0 until n) {
            val c = counts[i]
            if (c < 0 || (at + c) * 8 > quads.size) break
            parts += TextRange(pages[i], texts[i].orEmpty(), List(c) { k -> quadAt(quads, (at + k) * 8) })
            at += c
        }
        return TextSelection(parts.joinToString("\n") { it.text }, parts, truncated = reply.getBoolean("truncated"))
    }

    override suspend fun copyAllowed(handle: DocumentHandle): Boolean =
        guarded(deadlines.quickMillis, handle) { connection -> connection.service.copyAllowed(serviceHandle(handle)) }

    override suspend fun annotateAllowed(handle: DocumentHandle): Boolean =
        guarded(deadlines.quickMillis, handle) { connection -> connection.service.annotateAllowed(serviceHandle(handle)) }

    override suspend fun fillFormsAllowed(handle: DocumentHandle): Boolean =
        guarded(deadlines.quickMillis, handle) { connection -> connection.service.fillFormsAllowed(serviceHandle(handle)) }

    /** Tells the engine process that the app's UI is hidden, so that it empties MuPDF's store (the system never sends that level to a process with no screen). Fire and forget. */
    override fun trimMemory() {
        val connection = current ?: return
        scope.launch { runCatching { connection.service.trimMemory() } }
    }

    /** Lets go of the engine process once no call is running, then stops this engine's own work. The engine cannot be used afterwards. */
    override fun shutdown() {
        shutDown = true
        scope.launch {
            guard.whenIdle {
                current?.let { release(it) }
                current = null
            }
            scope.cancel()
        }
    }

    // ---------------------------------------------------------------- calls

    /**
     * Runs one call with its deadline. [handle] null means "no document yet" (an open), which may start the engine process; otherwise the
     * handle must belong to the live process. A call that passes its [deadlineMillis] kills the engine process and throws [EngineDiedException].
     *
     * **A [RemoteException] from a live engine is a failed call, for every guarded call and not only the ones with a big reply** (WO-9 round 2): if the engine process still answers a
     * ping, the call throws an ordinary [IOException], nothing is restarted and no document is reloaded. That includes `open` and `writeNewVersion`: a failed open or write is handled
     * as any failed call (a failed write is already handled under INV-1), not as a death. Only a process that answers no ping is a death.
     */
    private suspend fun <T> guarded(
        deadlineMillis: Long,
        handle: DocumentHandle?,
        onCancel: () -> Unit = {},
        cancelWaitMillis: Long = minOf(deadlineMillis, deadlines.cancelWaitMillis),
        body: (Connection) -> T,
    ): T {
        try {
            return guard.call(deadlineMillis, onDeadline = { killCurrent() }, onCancel = onCancel, cancelWaitMillis = cancelWaitMillis) {
                beforeEachCall?.invoke()
                val connection = if (handle == null) connect() else liveConnection(handle)
                try {
                    body(connection)
                } catch (e: RemoteException) {
                    // A RemoteException is not always a death: a reply too large for the binder fails the same way (WO-6 round 2, WO-9 round 2). If the engine process still
                    // answers a ping, only this call failed: an ordinary IOException, nothing is restarted and no document is reloaded. A process that really died answers no
                    // ping (and its death is seen by the link to death in any case).
                    if (connection.binder.pingBinder()) throw IOException("The engine's reply to this call failed, but the engine is alive", e)
                    died(connection)
                    throw EngineDiedException(connection.epoch, e)
                }
            }
        } catch (e: DeadlinePassed) {
            throw EngineDiedException(killedEpoch, e)
        }
    }

    /** Asks the engine to stop the render [renderId]. Fire and forget, off the caller's thread. */
    private fun abortRender(renderId: Long) {
        val connection = current ?: return
        scope.launch { runCatching { connection.service.cancelRender(renderId) } }
    }

    /** Kills the engine process that holds the call which passed its deadline; the normal death path takes over. */
    private fun killCurrent() {
        val connection = current ?: return
        Log.w(TAG, "An engine call passed its deadline; killing the engine process (epoch ${connection.epoch})")
        killedEpoch = connection.epoch
        if (connection.pid != 0) Process.killProcess(connection.pid)
        died(connection)
    }

    // ---------------------------------------------------------------- handles

    private fun handleOf(epoch: Long, serviceHandle: Long) = DocumentHandle((epoch shl EPOCH_SHIFT) or serviceHandle)
    private fun epochOf(handle: DocumentHandle) = handle.id ushr EPOCH_SHIFT
    private fun serviceHandle(handle: DocumentHandle) = handle.id and SERVICE_HANDLE_MASK

    // ---------------------------------------------------------------- connection

    /** The live connection for [handle], or [EngineDiedException] if the process that issued the handle is gone. */
    private fun liveConnection(handle: DocumentHandle): Connection {
        val connection = current
        if (connection == null || connection.dead.get()) throw EngineDiedException(epochOf(handle))
        if (connection.epoch != epochOf(handle)) throw EngineDiedException(epochOf(handle))
        return connection
    }

    /** Returns the live connection, starting a new engine process if there is none. */
    private suspend fun connect(): Connection = connectLock.withLock {
        current?.takeIf { !it.dead.get() }?.let { return it }
        val connection = bindWithRetries()
        val memory = SharedMemory.create("foldmark-tile", EngineService.TILE_BUFFER_BYTES)
        connection.memory = memory
        connection.view = memory.mapReadOnly()
        try {
            connection.pid = connection.service.pid
            connection.service.setTileBuffer(memory)
            connection.service.setAuthorName(authorName ?: AuthorName.clean(authorProvider())) // a new engine process is told the author name again (F-43)
        } catch (e: RemoteException) {
            died(connection)
            throw EngineDiedException(connection.epoch, e)
        }
        current = connection
        connection
    }

    /**
     * Starts the engine process, trying again if the system does not answer in time. After an engine process was killed a few times in a
     * row, Android can hold a new bind back (it delays the restart of a service whose process keeps dying); letting go of the bind and
     * asking again ends that wait, which turned a 15-second hang into a short pause in the tests on Android 10.
     */
    private suspend fun bindWithRetries(): Connection {
        repeat(BIND_ATTEMPTS - 1) { attempt ->
            try {
                return bind()
            } catch (_: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive() // an outer deadline or cancellation is not this try timing out
                Log.w(TAG, "The engine process did not answer within $BIND_ATTEMPT_MILLIS ms (try ${attempt + 1} of $BIND_ATTEMPTS); asking again")
            }
        }
        try {
            return bind()
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            throw IOException("The engine process did not start", e)
        }
    }

    private suspend fun bind(): Connection = withTimeout(BIND_ATTEMPT_MILLIS) {
        suspendCancellableCoroutine { continuation ->
            val serviceConnection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    val connection = Connection(IEngineService.Stub.asInterface(binder), binder, this)
                    try {
                        binder.linkToDeath({ died(connection) }, 0)
                    } catch (e: RemoteException) {
                        if (continuation.isActive) continuation.resumeWithException(EngineDiedException(cause = e))
                        return
                    }
                    if (continuation.isActive) continuation.resume(connection)
                }

                override fun onServiceDisconnected(name: ComponentName) {
                    current?.takeIf { it.serviceConnection === this }?.let { died(it) }
                }
            }
            val started = appContext.bindService(Intent(appContext, EngineService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
            if (!started) {
                // Android expects an unbind even when the bind was refused.
                runCatching { appContext.unbindService(serviceConnection) }
                continuation.resumeWithException(IOException("The engine service could not be started"))
            }
            continuation.invokeOnCancellation { runCatching { appContext.unbindService(serviceConnection) } }
        }
    }

    /** Called when the engine process is gone. Says so once per connection and lets go of it, so the next call starts a new process. */
    private fun died(connection: Connection) {
        if (!connection.dead.compareAndSet(false, true)) return
        if (current === connection) current = null
        documentSizes.keys.removeAll { epochOf(DocumentHandle(it)) == connection.epoch }
        release(connection)
        _events.tryEmit(EngineEvent.Died(connection.epoch))
    }

    private fun release(connection: Connection) {
        runCatching { appContext.unbindService(connection.serviceConnection) }
        connection.view?.let { runCatching { SharedMemory.unmap(it) } }
        connection.memory?.close()
    }

    private companion object {
        const val BYTES_PER_PIXEL = 4
        const val BIND_ATTEMPT_MILLIS = 5_000L
        const val BIND_ATTEMPTS = 3
        const val TAG = "FoldmarkEngine"

        /** A search query longer than this is cut (nobody types more; a hostile caller cannot send a huge string over the process boundary). */
        const val MAX_QUERY_CHARS = 500

        /** The engine process number sits in the top bits of a handle, the service's own number in the low 32 bits. */
        const val EPOCH_SHIFT = 32
        const val SERVICE_HANDLE_MASK = 0xFFFFFFFFL
    }
}

/**
 * The "repaired" answer of the engine service. A reply that does not say it is an error, never "not repaired": a forgotten answer on the
 * unsafe side could let a save write over a repaired file (see `OpenResult.Opened.wasRepaired`).
 */
internal fun repairedFrom(hasKey: Boolean, value: Boolean): Boolean {
    require(hasKey) { "The engine's open reply does not say whether the file was repaired" }
    return value
}

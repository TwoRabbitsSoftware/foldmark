// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import android.graphics.Bitmap
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.DocumentKind
import com.tworabbitssoftware.foldmark.core.model.FileFormats
import com.tworabbitssoftware.foldmark.core.model.FlowPosition
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormFieldKind
import com.tworabbitssoftware.foldmark.core.model.FormFields
import com.tworabbitssoftware.foldmark.core.model.FormInfo
import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.core.model.LayoutSpec
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.engine.api.AnnotationNotFoundException
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenException
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineDiedException
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.io.File
import java.io.IOException

/** A Bitmap object for tests that never look at pixels (the Android stubs cannot make one). */
internal fun fakeBitmap(): Bitmap {
    val field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
    field.isAccessible = true
    val unsafe = field.get(null) as sun.misc.Unsafe
    return unsafe.allocateInstance(Bitmap::class.java) as Bitmap
}

/** A "file" for the fake engine: it only says how many pages the document has, and whether the engine will say it had to repair it. */
internal class FakeFile(val pages: Int, val repaired: Boolean = false) : FdProvider {
    override fun open() = throw IOException("the fake engine never opens a descriptor")
}

/**
 * An engine that holds several documents by handle and can be told to die, to fail to reopen, to need a password, or to wait.
 * Like the real one, a handle is only good for the "process" that issued it.
 */
internal class FakeEngine(
    private val pages: Int = 3,
    private val needsPassword: String? = null,
) : PdfEngine {
    private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 16)
    override val events: Flow<EngineEvent> = _events

    /** Names the fake "process": changes each time the engine is opened after it died. */
    private var epoch = 0L
    private var nextHandle = 1L
    var openCalls = 0
    var openedWithPasswords = mutableListOf<String?>()
    var renderCalls = 0
    var closeCalls = 0
    var writeCalls = 0

    /** The documents that are open now: handle to page count. */
    val openDocuments = LinkedHashMap<DocumentHandle, Int>()

    /** When true, the next render call finds the engine dead: it marks it dead and throws [EngineDiedException] (the process died during the call). */
    var dieOnNextRender = false

    /** Like [dieOnNextRender], but the engine does not announce its death: no Died event, only the failing call (the session must find out itself). */
    var dieSilentlyOnNextRender = false

    /** The source of the most recent open call. */
    var lastOpenedSource: FdProvider? = null

    /** Number of upcoming open calls that fail with an IOException (the new process does not start yet). */
    var failNextOpens = 0

    /** What the next opens say about "repaired", first in first out; when empty, the file decides ([FakeFile.repaired]). */
    val repairedAnswers = ArrayDeque<Boolean>()

    /** Number of upcoming open calls during which the engine process dies ([EngineDiedException]). */
    var dieOnNextOpens = 0

    /** The reason the next open fails with, as an [FdProvider] would say it ([CannotOpenException]); null for none. */
    var cannotOpenBecause: CannotOpenReason? = null

    /** When set, a close call finds the engine dead. */
    var dieOnClose = false

    /** When set, every open call waits for this before it answers. */
    @Volatile var openGate: CompletableDeferred<Unit>? = null

    /** When set, a write waits for this and then finds the engine dead. */
    @Volatile var writeGate: CompletableDeferred<Unit>? = null

    /** When set, a render waits for this before it looks at its handle. */
    @Volatile var renderGate: CompletableDeferred<Unit>? = null
    private var dead = false

    /** The engine process dies while idle: calls fail until a document is opened again. */
    suspend fun emitDied() {
        openDocuments.clear()
        dead = true
        _events.emit(EngineEvent.Died(epoch))
    }

    private fun handleOf(n: Long) = DocumentHandle((epoch shl 32) or n)

    private fun checkHandle(handle: DocumentHandle) {
        if (dead || (handle.id ushr 32) != epoch) throw EngineDiedException(handle.id ushr 32)
        // like the real engine: a handle of this process that was closed is "no such document", a plain failure, not a death
        if (handle !in openDocuments) throw IOException("no such document")
    }

    override suspend fun open(source: FdProvider, password: String?): OpenResult {
        openCalls++
        openedWithPasswords += password
        lastOpenedSource = source
        openGate?.await()
        cannotOpenBecause?.let { throw CannotOpenException(it, "cannot open") }
        if (dieOnNextOpens > 0) {
            dieOnNextOpens--
            dead = true
            openDocuments.clear()
            _events.tryEmit(EngineEvent.Died(epoch))
            throw EngineDiedException(epoch)
        }
        if (failNextOpens > 0) {
            failNextOpens--
            throw IOException("no engine yet")
        }
        if (dead || epoch == 0L) epoch++ // a new process starts on open
        dead = false
        if (needsPassword != null) {
            if (password == null) return OpenResult.NeedsPassword
            if (password != needsPassword) return OpenResult.WrongPassword
        }
        val handle = handleOf(nextHandle++)
        val count = (source as? FakeFile)?.pages ?: pages
        openDocuments[handle] = count
        annotations[handle] = mutableListOf() // a newly opened document holds no annotations until the replay adds them
        val repaired = repairedAnswers.removeFirstOrNull() ?: (source as? FakeFile)?.repaired ?: false
        return OpenResult.Opened(handle, count, wasRepaired = repaired, epoch = epoch)
    }

    override suspend fun pageSize(handle: DocumentHandle, page: Int): PageSize {
        checkHandle(handle)
        return PageSize(595f, 842f)
    }

    // ---------------------------------------------------------------- other file types (WO-27): a flowing book of chapters; how its words fall on pages is up to the layout (and, for a test, to [book])

    /** The hint and the layout of the latest open (a reload must pass the same ones). */
    var lastHint: FormatHint? = null
    var lastLayout: LayoutSpec? = null
    var layoutCalls = 0
    private val layouts = HashMap<DocumentHandle, LayoutSpec>()

    /** The flowing book every flowing open of this engine gets (the default: one chapter of 1,000 words, as many to a page as the layout allows). */
    var book: FlowBook = FlowBook(listOf(FLOW_LINES))

    /** The pages of the book in [spec]: for each, its chapter and the range of its words in that chapter. */
    private fun pagesOf(spec: LayoutSpec): List<Triple<Int, Int, Int>> = book.chapterWords.flatMapIndexed { chapter, words ->
        val starts = book.pageStarts(spec, chapter, words)
        starts.mapIndexed { i, start -> Triple(chapter, start, if (i + 1 < starts.size) starts[i + 1] else words) }
    }

    private fun pagesFor(spec: LayoutSpec) = pagesOf(spec).size

    override suspend fun open(source: FdProvider, password: String?, hint: FormatHint, layout: LayoutSpec?): OpenResult {
        lastHint = hint
        lastLayout = layout
        val opened = open(source, password)
        if (opened !is OpenResult.Opened) return opened
        val format = FileFormats.formatOf(hint) ?: DocumentFormat.Pdf
        return when (format.kind) {
            DocumentKind.Flowing -> {
                val spec = layout ?: LayoutSpec.DEFAULT
                layouts[opened.handle] = spec
                openDocuments[opened.handle] = pagesFor(spec)
                opened.copy(pageCount = pagesFor(spec), kind = DocumentKind.Flowing, format = format)
            }
            DocumentKind.Fixed -> opened.copy(kind = DocumentKind.Fixed, format = format)
            DocumentKind.Pdf -> opened
        }
    }

    /** When set, the next layout call finds the engine dead (the process died during it). */
    var dieOnNextLayout = false

    override suspend fun layout(handle: DocumentHandle, spec: LayoutSpec): Int {
        if (dieOnNextLayout) {
            dieOnNextLayout = false
            dead = true
            openDocuments.clear()
            _events.tryEmit(EngineEvent.Died(epoch))
            throw EngineDiedException(epoch)
        }
        checkHandle(handle)
        layoutCalls++
        if (handle !in layouts) return openDocuments.getValue(handle)
        layouts[handle] = spec
        openDocuments[handle] = pagesFor(spec)
        return pagesFor(spec)
    }

    /** The words of a page of a flowing fake document; null for a document that does not flow. */
    private fun flowWords(handle: DocumentHandle, page: Int): List<String>? {
        val spec = layouts[handle] ?: return null
        val (chapter, start, end) = pagesOf(spec).getOrNull(page) ?: return emptyList()
        return (start until end).map { book.wordOf(chapter, it) }
    }

    /** Where a page is: its chapter, its place in the chapter and the chapter's pages (plain numbers, as the real engine says them). */
    override suspend fun flowPosition(handle: DocumentHandle, page: Int): FlowPosition? {
        checkHandle(handle)
        val spec = layouts[handle] ?: return null
        val pages = pagesOf(spec)
        val (chapter, _, _) = pages.getOrNull(page) ?: return null
        val inChapter = pages.withIndex().filter { it.value.first == chapter }
        return FlowPosition(chapter, page - inChapter.first().index, inChapter.size)
    }

    /** The page now at a place of another layout: the chapter's first page plus the same proportion of the chapter's pages (what the real engine does). */
    override suspend fun pageOf(handle: DocumentHandle, position: FlowPosition): Int {
        checkHandle(handle)
        val spec = layouts[handle] ?: throw IOException("the document does not flow")
        val pages = pagesOf(spec)
        val chapter = position.chapter.coerceIn(0, book.chapterWords.size - 1)
        val inChapter = pages.withIndex().filter { it.value.first == chapter }
        val inside = (position.pageInChapter.toLong() * inChapter.size / position.chapterPages).toInt().coerceIn(0, inChapter.size - 1)
        return inChapter.first().index + inside
    }

    /** When set, every draw throws it (a page that cannot be drawn). */
    var renderFailure: Exception? = null

    override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap {
        renderCalls++
        renderFailure?.let { throw it }
        renderGate?.await()
        if (dieSilentlyOnNextRender) {
            dieSilentlyOnNextRender = false
            dead = true
            openDocuments.clear()
        }
        if (dieOnNextRender) {
            dieOnNextRender = false
            dead = true
            openDocuments.clear()
            _events.tryEmit(EngineEvent.Died(epoch))
        }
        checkHandle(handle)
        return fakeBitmap()
    }

    /** The carries of what the engine keeps for a handle (the author of a deleted mark): [from], [to] and whether [from] was still open when the call came. */
    val carriedAuthors = mutableListOf<Triple<DocumentHandle, DocumentHandle, Boolean>>()

    override suspend fun carryDeletedAuthors(from: DocumentHandle, to: DocumentHandle) {
        carriedAuthors += Triple(from, to, from in openDocuments.keys)
    }

    override suspend fun close(handle: DocumentHandle) {
        closeCalls++
        if (dieOnClose) {
            dieOnClose = false
            dead = true
            openDocuments.clear()
            _events.tryEmit(EngineEvent.Died(epoch))
            throw EngineDiedException(epoch)
        }
        openDocuments.remove(handle)
    }

    override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult {
        writeCalls++
        val gate = writeGate
        if (gate != null) {
            gate.await()
            dead = true
            openDocuments.clear()
            _events.tryEmit(EngineEvent.Died(epoch))
        }
        checkHandle(handle)
        if (!writeSucceeds) throw NotImplementedYet("writeNewVersion: WO-3")
        writeHold?.await() // a slow write: the snapshot is taken when it ends, like the real engine's file at the end of the call
        writtenSnapshots += highlights[handle].orEmpty().toList()
        return WriteResult(sizeBytes = 1_000L, sha256 = "00", incremental = true, reopenedOk = true)
    }

    /** When true, a write works and takes a snapshot of the document's highlights in [writtenSnapshots]. */
    var writeSucceeds = false

    /** When set, a working write waits for this before it takes its snapshot. */
    @Volatile var writeHold: CompletableDeferred<Unit>? = null

    override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? {
        checkHandle(handle)
        throw NotImplementedYet("wordAt: WO-3")
    }

    /** What [pageText] returns per page; a page that is not in the map has no text. A null value makes the call throw [NotImplementedYet]. */
    val textByPage = HashMap<Int, com.tworabbitssoftware.foldmark.engine.api.PageText?>()

    /** When set, [pageText] throws it (an engine that died, or a reply that failed). */
    @Volatile var pageTextFailure: java.io.IOException? = null

    override suspend fun pageText(handle: DocumentHandle, page: Int): com.tworabbitssoftware.foldmark.engine.api.PageText {
        pageTextFailure?.let { throw it }
        checkHandle(handle)
        flowWords(handle, page)?.let { words ->
            return com.tworabbitssoftware.foldmark.engine.api.PageText(listOf(com.tworabbitssoftware.foldmark.engine.api.TextBlock(listOf(com.tworabbitssoftware.foldmark.engine.api.TextLine(words.mapIndexed { i, w -> com.tworabbitssoftware.foldmark.engine.api.TextWord(w, i * 10f, 0f, i * 10f + 8f, 10f) })))))
        }
        if (page in textByPage) return textByPage[page] ?: throw NotImplementedYet("pageText")
        return com.tworabbitssoftware.foldmark.engine.api.PageText(emptyList())
    }

    /** What [search] answers per page; a page that is not in the map has no text. A call is recorded in [searchedPages] before it answers. */
    val searchByPage = HashMap<Int, com.tworabbitssoftware.foldmark.engine.api.PageSearch>()

    /** The pages the engine was asked to search, in order. */
    val searchedPages = mutableListOf<Int>()

    /** Pages whose search fails with the exception (an engine that died during it, or a reply that failed). */
    val searchFailures = HashMap<Int, java.io.IOException>()

    /** Runs after the answer for a page is chosen and before it is returned: a test uses it to look at the state of the search at that moment. */
    @Volatile var onSearch: ((Int) -> Unit)? = null

    /** False makes [search] throw [NotImplementedYet]. */
    var canSearch = true

    override suspend fun search(handle: DocumentHandle, page: Int, query: String, options: com.tworabbitssoftware.foldmark.core.model.SearchOptions): com.tworabbitssoftware.foldmark.engine.api.PageSearch {
        checkHandle(handle)
        if (!canSearch) throw NotImplementedYet("search")
        flowWords(handle, page)?.let { words ->
            searchedPages += page
            val hit = words.joinToString(" ").contains(query)
            return com.tworabbitssoftware.foldmark.engine.api.PageSearch(if (hit) listOf(com.tworabbitssoftware.foldmark.core.model.SearchHit(page, 0, emptyList(), "", query, "")) else emptyList(), hadText = true)
        }
        searchedPages += page
        onSearch?.invoke(page)
        searchFailures[page]?.let { throw it }
        return searchByPage[page] ?: com.tworabbitssoftware.foldmark.engine.api.PageSearch.NONE
    }

    /** What [annotateAllowed] answers (the author's annotate permission). */
    var annotateAllowedAnswer: Boolean = true

    override suspend fun annotateAllowed(handle: DocumentHandle): Boolean = annotateAllowedAnswer

    /** What [copyAllowed] answers; null makes it throw [NotImplementedYet]. */
    var copyAllowedAnswer: Boolean? = true

    override suspend fun copyAllowed(handle: DocumentHandle): Boolean {
        checkHandle(handle)
        return copyAllowedAnswer ?: throw NotImplementedYet("copyAllowed")
    }

    /** What [textBetween] answers. */
    var selectionAnswer: com.tworabbitssoftware.foldmark.engine.api.TextSelection? = com.tworabbitssoftware.foldmark.engine.api.TextSelection.EMPTY

    override suspend fun textBetween(
        handle: DocumentHandle,
        from: com.tworabbitssoftware.foldmark.engine.api.TextPoint,
        to: com.tworabbitssoftware.foldmark.engine.api.TextPoint,
    ): com.tworabbitssoftware.foldmark.engine.api.TextSelection {
        checkHandle(handle)
        return selectionAnswer ?: throw NotImplementedYet("textBetween")
    }

    /** The highlights each open document holds, in the order they were added: what the fake "document" shows. */
    val highlights = HashMap<DocumentHandle, MutableList<Pair<Int, Int>>>()

    /** When set, an add waits for this before it looks at its handle. */
    @Volatile var addGate: CompletableDeferred<Unit>? = null

    /** When set, the next add fails with an IOException (nothing is added). */
    var failNextAdd = false

    /** The creation time each add was given (the last one for an id; "highlight" for the M1 highlight): what a replay must keep (F-43). */
    val createdAtOf = HashMap<String, Long>()

    /** What a write took: the highlights of the document at that moment, per write call (the fake "snapshot"). */
    val writtenSnapshots = mutableListOf<List<Pair<Int, Int>>>()

    override suspend fun addHighlight(handle: DocumentHandle, page: Int, quads: List<com.tworabbitssoftware.foldmark.core.model.Quad>, colorArgb: Int, createdAtMillis: Long) {
        createdAtOf["highlight"] = createdAtMillis
        addGate?.await()
        checkHandle(handle)
        if (failNextAdd) {
            failNextAdd = false
            throw IOException("the highlight could not be added")
        }
        highlights.getOrPut(handle) { mutableListOf() } += page to colorArgb
    }

    // ---------------------------------------------------------------- the annotation core (WO-17): an in-memory store per open document

    /** The annotations each open document holds, in the order they were added: what the fake "document" shows. A reload opens a new handle, which starts empty (the replay fills it). */
    val annotations = HashMap<DocumentHandle, MutableList<AnnotationInfo>>()

    /** Every annotation call that worked, in order, as "kind id" (for example "add fm-1"): what a test reads to see that something was applied. */
    val annotationCalls = mutableListOf<String>()

    /** When set, the next add of a markup or ink fails with an IOException (nothing is added). */
    var failNextAnnotationAdd = false

    /** The objects a delete took out of the list, by object number: they stay in the "file", so a restore can put them back (cycle 55). */
    val deletedObjects = HashMap<DocumentHandle, MutableMap<Int, AnnotationInfo>>()

    private val nextObject = HashMap<DocumentHandle, Int>()

    private fun store(handle: DocumentHandle) = annotations.getOrPut(handle) { mutableListOf() }

    /**
     * The next object number of the document [handle]. **Each document numbers its objects from its own base** (the first from 100, the next from 1100...): a reload replays the journal into a
     * document that gives the annotations other numbers than the live run did, as MuPDF does when it makes an appearance only when a page is loaded (cycle 55, round 3).
     */
    private fun newObject(handle: DocumentHandle): Int =
        nextObject.getOrDefault(handle, 100 + 1000 * ((handle.id and 0xFFFFFFFFL).toInt() - 1)).also { nextObject[handle] = it + 1 }

    /** An entry of the list as the engine reports it: with the index it stands at. */
    private fun reported(handle: DocumentHandle, a: AnnotationInfo): AnnotationInfo = a.copy(indexOnPage = store(handle).indexOf(a))

    private fun find(handle: DocumentHandle, id: AnnotationId): AnnotationInfo {
        checkHandle(handle)
        return store(handle).firstOrNull { it.id == id } ?: throw AnnotationNotFoundException(id)
    }

    private fun replace(handle: DocumentHandle, was: AnnotationInfo, now: AnnotationInfo) {
        val list = store(handle)
        list[list.indexOf(was)] = now
    }

    private fun boundsOfQuads(quads: List<Quad>) = PageRect(
        quads.minOf { minOf(it.ulX, it.urX, it.llX, it.lrX) }, quads.minOf { minOf(it.ulY, it.urY, it.llY, it.lrY) },
        quads.maxOf { maxOf(it.ulX, it.urX, it.llX, it.lrX) }, quads.maxOf { maxOf(it.ulY, it.urY, it.llY, it.lrY) },
    )

    override suspend fun addMarkup(handle: DocumentHandle, page: Int, kind: MarkupKind, quads: List<Quad>, colorArgb: Int, opacity: Float, id: AnnotationId, createdAtMillis: Long) {
        createdAtOf[id.value] = createdAtMillis
        addGate?.await()
        checkHandle(handle)
        if (failNextAnnotationAdd) {
            failNextAnnotationAdd = false
            throw IOException("the markup could not be added")
        }
        val k = AnnotationKind.entries.first { it.markup == kind }
        store(handle) += AnnotationInfo(id, page, k, colorArgb, opacity, null, null, boundsOfQuads(quads), movable = false, quads = quads, objectNumber = newObject(handle))
        annotationCalls += "add ${id.value}"
    }

    override suspend fun addInk(handle: DocumentHandle, page: Int, strokes: List<List<InkPoint>>, colorArgb: Int, thicknessPt: Float, opacity: Float, id: AnnotationId, createdAtMillis: Long) {
        createdAtOf[id.value] = createdAtMillis
        addGate?.await()
        checkHandle(handle)
        if (failNextAnnotationAdd) {
            failNextAnnotationAdd = false
            throw IOException("the ink could not be added")
        }
        val points = strokes.flatten()
        val bounds = PageRect(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
        store(handle) += AnnotationInfo(id, page, AnnotationKind.Ink, colorArgb, opacity, null, null, bounds, movable = true, strokes = strokes, strokeWidthPt = thicknessPt, objectNumber = newObject(handle))
        annotationCalls += "add ${id.value}"
    }

    override suspend fun addTypedSignature(handle: DocumentHandle, page: Int, rect: PageRect, text: String, style: com.tworabbitssoftware.foldmark.core.model.TypeStyle, colorArgb: Int, id: AnnotationId) {
        addGate?.await()
        checkHandle(handle)
        if (failNextAnnotationAdd) {
            failNextAnnotationAdd = false
            throw IOException("the typed signature could not be added")
        }
        store(handle) += AnnotationInfo(id, page, AnnotationKind.Other, colorArgb, 1f, null, null, rect, movable = true, objectNumber = newObject(handle))
        annotationCalls += "add ${id.value}"
    }

    // ---------------------------------------------------------------- forms (WO-21)

    /** The fields every newly opened document has (a reload starts again from these, as a reopened file starts from its base). */
    var formTemplate: List<FormField> = emptyList()

    var formInfoOfDocuments: FormInfo = FormInfo.NONE

    /** What the author allows (F-04): this stand-in fills forms, so it says yes unless a test says no; the interface's own default is no. */
    var fillFormsAllowedAnswer: Boolean = true

    /** True: the engine does not have the call at all (it throws [NotImplementedYet], as an engine that cannot say). */
    var fillFormsAllowedMissing: Boolean = false

    override suspend fun fillFormsAllowed(handle: DocumentHandle): Boolean = if (fillFormsAllowedMissing) throw NotImplementedYet("fillFormsAllowed") else fillFormsAllowedAnswer

    private val formStores = HashMap<DocumentHandle, MutableList<FormField>>()

    val fieldCalls = mutableListOf<String>()

    private fun forms(handle: DocumentHandle) = formStores.getOrPut(handle) { formTemplate.toMutableList() }

    override suspend fun formInfo(handle: DocumentHandle): FormInfo {
        checkHandle(handle)
        return formInfoOfDocuments
    }

    override suspend fun formFields(handle: DocumentHandle, page: Int): List<FormField> {
        checkHandle(handle)
        return forms(handle).filter { it.page == page }
    }

    override suspend fun setFieldValue(handle: DocumentHandle, page: Int, field: FormFieldId, value: String) {
        addGate?.await()
        checkHandle(handle)
        val list = forms(handle)
        val index = list.indexOfFirst { it.page == page && it.id == field }
        if (index < 0) throw IOException("There is no field $field on page $page")
        val f = list[index]
        if (f.readOnly) throw IOException("The field $field is read-only")
        if (f.kind == FormFieldKind.Text && f.maxLength > 0 && value.codePointCount(0, value.length) > f.maxLength) throw IOException("The field $field holds up to ${f.maxLength} characters")
        if ((f.kind == FormFieldKind.Radio || f.kind == FormFieldKind.CheckBox || f.kind == FormFieldKind.List || (f.kind == FormFieldKind.DropDown && !f.editable)) && value.isNotEmpty() && value != FormFields.OFF) {
            val allowed = if (f.kind == FormFieldKind.CheckBox) f.widgets.map { it.value } else if (f.kind == FormFieldKind.Radio) f.widgets.map { it.value } else f.options.map { it.value }
            if (FormFields.chosen(value).any { it !in allowed }) throw IOException("$value is not a choice of $field")
        }
        list[index] = f.copy(value = value)
        fieldCalls += "set ${field.value} = $value"
    }

    override suspend fun annotationsAt(handle: DocumentHandle, page: Int, x: Float, y: Float): List<AnnotationInfo> {
        checkHandle(handle)
        return store(handle).filter { it.page == page && x >= it.bounds.left && x <= it.bounds.right && y >= it.bounds.top && y <= it.bounds.bottom }.reversed().map { reported(handle, it) }
    }

    override suspend fun annotationsOn(handle: DocumentHandle, page: Int): List<AnnotationInfo> {
        checkHandle(handle)
        return store(handle).filter { it.page == page }.map { reported(handle, it) }
    }

    override suspend fun annotation(handle: DocumentHandle, id: AnnotationId): AnnotationInfo? {
        checkHandle(handle)
        return store(handle).firstOrNull { it.id == id }?.let { reported(handle, it) }
    }

    override suspend fun deleteAnnotation(handle: DocumentHandle, page: Int, id: AnnotationId, obj: Int) {
        checkHandle(handle)
        val a = store(handle).firstOrNull { it.id == id && it.page == page && it.objectNumber == obj } ?: throw AnnotationNotFoundException(id)
        store(handle).remove(a)
        deletedObjects.getOrPut(handle) { HashMap() }[obj] = a
        annotationCalls += "delete ${id.value} $obj"
    }

    /** When set, the next restore fails with an IOException (nothing is restored). */
    var failNextRestore = false

    override suspend fun restoreAnnotation(handle: DocumentHandle, page: Int, id: AnnotationId, obj: Int, at: Int) {
        checkHandle(handle)
        if (failNextRestore) {
            failNextRestore = false
            throw IOException("the annotation could not be restored")
        }
        val a = deletedObjects[handle]?.get(obj)?.takeIf { it.id == id && it.page == page } ?: throw AnnotationNotFoundException(id)
        if (store(handle).any { it.objectNumber == obj }) throw AnnotationNotFoundException(id) // it is in the list already
        deletedObjects.getValue(handle).remove(obj)
        store(handle).add(at.coerceIn(0, store(handle).size), a)
        annotationCalls += "restore ${id.value} $obj $at"
    }

    override suspend fun moveAnnotation(handle: DocumentHandle, id: AnnotationId, dx: Float, dy: Float) {
        val a = find(handle, id)
        if (!a.movable) throw IOException("text markup cannot be moved")
        val b = a.bounds
        replace(
            handle, a,
            a.copy(
                bounds = PageRect(b.left + dx, b.top + dy, b.right + dx, b.bottom + dy),
                strokes = a.strokes.map { s -> s.map { InkPoint(it.x + dx, it.y + dy) } },
            ),
        )
        annotationCalls += "move ${id.value}"
    }

    override suspend fun resizeAnnotation(handle: DocumentHandle, id: AnnotationId, to: PageRect) {
        val a = find(handle, id)
        if (!a.movable) throw IOException("text markup cannot be resized")
        replace(handle, a, a.copy(bounds = to))
        annotationCalls += "resize ${id.value}"
    }

    override suspend fun recolourAnnotation(handle: DocumentHandle, id: AnnotationId, colorArgb: Int, opacity: Float) {
        val a = find(handle, id)
        replace(handle, a, a.copy(colorArgb = colorArgb, opacity = opacity))
        annotationCalls += "recolour ${id.value}"
    }

    /** What [outline] returns; null makes the call throw [NotImplementedYet], like an engine that does not know contents. */
    @Volatile var outlineToReturn: com.tworabbitssoftware.foldmark.engine.api.OutlineList? = com.tworabbitssoftware.foldmark.engine.api.OutlineList.EMPTY

    /** What [links] returns per page; a page that is not in the map has no links. A null value makes the call throw [NotImplementedYet]. */
    val linksByPage = HashMap<Int, List<com.tworabbitssoftware.foldmark.engine.api.PageLink>?>()

    /** What [resolveLink] answers for a destination (null: the engine cannot find it). */
    val destinationPages = HashMap<String, Int>()

    override suspend fun resolveLink(handle: DocumentHandle, destination: String): Int? {
        checkHandle(handle)
        return destinationPages[destination]
    }

    /** How many times [links] ran, to show the session remembers its answer. */
    @Volatile var linkCalls = 0

    override suspend fun outline(handle: DocumentHandle): com.tworabbitssoftware.foldmark.engine.api.OutlineList {
        checkHandle(handle)
        return outlineToReturn ?: throw NotImplementedYet("outline")
    }

    override suspend fun links(handle: DocumentHandle, page: Int): List<com.tworabbitssoftware.foldmark.engine.api.PageLink> {
        checkHandle(handle)
        linkCalls++
        if (page in linksByPage) return linksByPage[page] ?: throw NotImplementedYet("links")
        return emptyList()
    }

    override fun shutdown() = Unit

    companion object {
        const val FLOW_LINES = 1_000
    }
}

/**
 * A flowing book for the fake engine: [chapterWords] words in each chapter, the word at an index ([wordOf], "c0l0880" by default: unique in the book), and where the pages of a chapter start in a layout ([pageStarts]: the
 * index of the first word of each page; by default as many words to a page as the layout allows, so a page's share of its chapter is the same in every layout). A test gives its own [pageStarts] to make the pages of two
 * layouts fall differently (a chapter with short lines first and long paragraphs after, pictures that take a page).
 */
internal class FlowBook(
    val chapterWords: List<Int>,
    val wordOf: (chapter: Int, index: Int) -> String = { chapter, index -> "c${chapter}l${index.toString().padStart(4, '0')}" },
    val pageStarts: (spec: LayoutSpec, chapter: Int, words: Int) -> List<Int> = { spec, _, words -> uniformStarts(spec, words) },
) {
    companion object {
        fun wordsPerPage(spec: LayoutSpec) = maxOf(1, (spec.heightPt / (spec.emPt * 1.2f)).toInt())

        fun uniformStarts(spec: LayoutSpec, words: Int): List<Int> = (0 until words step wordsPerPage(spec)).toList()
    }
}

/** A provider that is never opened by these tests (the fake engine ignores it). */
internal val noFile: FdProvider = FakeFile(pages = 3)

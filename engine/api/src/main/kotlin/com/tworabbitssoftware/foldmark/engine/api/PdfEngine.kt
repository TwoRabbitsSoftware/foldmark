// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.api

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.DocumentKind
import com.tworabbitssoftware.foldmark.core.model.FlowPosition
import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormInfo
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.LayoutSpec
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.SearchOptions
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.io.IOException

/**
 * The PDF engine, as the rest of the app sees it. No engine types appear here, so the engine can be changed
 * (technical-approach section 2).
 *
 * The engine runs in its own process. The app owns every file: it passes a seekable file descriptor, never a
 * `content://` address (technical-approach section 4).
 *
 * **Several documents at once.** [open] returns a [DocumentHandle] and every other call takes it. The engine process still has one thread
 * for all MuPDF calls, so calls run one at a time, but two windows can each keep their own document open.
 *
 * **When the engine process dies** (or is killed because a call hung, see below) every handle is invalid. A running call throws
 * [EngineDiedException], [events] emits [EngineEvent.Died], and a call with an old handle throws [EngineDiedException] too. Each session
 * then reopens its own document and gets a new handle; the next [open] starts a new engine process.
 *
 * **Deadlines.** Every call has a deadline that starts when the call starts running, never while it waits behind another call. A call that
 * passes it is treated like a death: the engine process is killed and [EngineDiedException] is thrown. The deadlines are chosen by the
 * implementation (technical-approach section 4: a tile 10 s, an open 30 s, a write longer and growing with the file size).
 *
 * All calls are suspending and safe to call from any coroutine; cancelling a call that draws a tile makes the engine abort that render.
 */
interface PdfEngine {
    /** Things that happen to the engine process while no call is running (it died, was killed or restarted). */
    val events: Flow<EngineEvent>

    /**
     * Opens a document and returns its handle in [OpenResult.Opened]. Documents already open stay open. [source] is asked for a **new**
     * descriptor each time; the engine closes it. [password] is only used if the file needs one; the engine never stores it.
     */
    suspend fun open(source: FdProvider, password: String?): OpenResult

    /**
     * [open] for any of F-98's formats (WO-27). [hint] is what the app knows of the file's type (the MIME type its provider gave and its display name): the engine tells MuPDF the type it names ([com.tworabbitssoftware.foldmark.core.model.FileFormats]),
     * so a plain text file is read as text. With a hint that names nothing the engine passes nothing and MuPDF recognises the file from its content (every format but plain text, which then cannot be opened). A document that flows (an e-book,
     * text, an Office file) is laid out at [layout] (or [LayoutSpec.DEFAULT] when it is null) before its pages are counted, and the result says its [OpenResult.Opened.kind] and [OpenResult.Opened.format].
     * **Added in WO-27 (m9a-other-types-engine); additions only.** The default body ignores the hint and the layout and opens as [open] does, so an engine that knows only PDF still compiles unchanged.
     */
    suspend fun open(source: FdProvider, password: String?, hint: FormatHint, layout: LayoutSpec?): OpenResult = open(source, password)

    /**
     * Lays a **flowing** document out again at [spec] and returns the new page count (F-98). The pages' sizes and pictures are all new; a caller that wants to keep the reader's place takes [makeBookmark] before and [findBookmark] after.
     * For a document that is not flowing (a PDF, a fixed format) nothing changes and the current page count is returned. Throws [EngineDiedException] on a death. **Added in WO-27.** Default body: [NotImplementedYet].
     */
    suspend fun layout(handle: DocumentHandle, spec: LayoutSpec): Int = throw NotImplementedYet("layout: this engine cannot lay a document out")

    /**
     * Where [page] (zero-based) is in a flowing document: its chapter, the page within it and that chapter's page count in the layout the document has now (F-98, cycle 59). **Plain numbers**, valid in any engine
     * process and after any layout: no MuPDF pointer leaves the engine (a bookmark does not survive a reopen and can go stale in an open document). Null for a document that does not flow or a page that is not there.
     * Throws [EngineDiedException] on a death. **Added in WO-27 round 2.** Default body: [NotImplementedYet].
     */
    suspend fun flowPosition(handle: DocumentHandle, page: Int): FlowPosition? = throw NotImplementedYet("flowPosition: this engine cannot say where a page is in a flowing document")

    /**
     * The page of the layout the document has now that is at [position]'s place: **the chapter's first page plus the same proportion of the chapter's pages** (exact to the chapter; the estimate that a search for the words
     * sharpens). A position from another layout is the point. A chapter the document does not have, or a document that does not flow, gives the first or the last page that exists. Throws [EngineDiedException] on a death.
     * **Added in WO-27 round 2.** Default body: [NotImplementedYet].
     */
    suspend fun pageOf(handle: DocumentHandle, position: FlowPosition): Int = throw NotImplementedYet("pageOf: this engine cannot find a place in a flowing document")

    /** The size of [page] (zero-based) as shown. */
    suspend fun pageSize(handle: DocumentHandle, page: Int): PageSize

    /**
     * Draws one tile. The caller owns the returned bitmap (ARGB_8888, [TileRequest.width] by [TileRequest.height]).
     * If the calling coroutine is cancelled while the engine draws, the engine aborts the render.
     */
    suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap

    /** Closes the document of [handle]. Other documents stay open. Does nothing for a handle that is already invalid. Does not stop the engine process. */
    suspend fun close(handle: DocumentHandle)

    /**
     * Writes the complete new version of the document to [pendingFile], a path in the app's private files folder, and never to the user's file.
     *
     * - The engine process writes **straight to that path**. It is the same app user, so no descriptor is passed.
     * - It writes incrementally when MuPDF allows it; a full rewrite when that is refused or the file was repaired
     *   ([OpenResult.Opened.wasRepaired]).
     * - It checks the result **inside this call**: it opens the written file with a second `Document` object and reports
     *   [WriteResult.reopenedOk]. **The session never calls [open] on the new file to check it**, because opening a document for a session
     *   would also have to be closed again, and a failed check must not touch the document the reader is looking at.
     *
     * **Failures are typed.** It throws [WriteFailedException] when the write fails (not enough space, a read-only place, an I/O error), and
     * [EngineDiedException] when the engine process dies or the call passes its deadline (a write has a longer deadline that grows with the size
     * of the document). It never throws a bare [IOException] for a failed write, so a screen can say why.
     *
     * WO-3 implements this.
     */
    suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult

    /** The word under a point of [page] (zero-based; [x] and [y] in PDF points), for long-press selection, or null if there is none. WO-3 implements this. */
    suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange?

    /**
     * The text of [page] (zero-based) as MuPDF's structured text gives it, in MuPDF's own order: blocks, lines and words with boxes in PDF points from the
     * page's top-left corner (WO-9, 08 "Page content"). An empty [PageText] for a page with no text. MuPDF's nulls are an empty result, in one place in the engine,
     * and the amount is capped ([PageTextTree]) so a hostile page cannot overflow the process boundary. **Added in WO-9 (m2f-text-memory), outside the frozen
     * interface, with the lead's approval; additions only.** Throws [EngineDiedException] on a death. It has a default body that throws [NotImplementedYet].
     */
    suspend fun pageText(handle: DocumentHandle, page: Int): PageText = throw NotImplementedYet("pageText: this engine cannot read page text")

    /**
     * Adds one highlight to [page] (zero-based) over [quads] in colour [colorArgb], with its appearance (so other readers draw it too), to the open
     * document only: nothing is written to disk until [writeNewVersion]. **Added in WO-3 (m1c-highlight), outside the frozen interface, pending the lead's approval:**
     * the highlight tool needs it, and so does the replay of the edit journal after an engine restart. Throws [EngineDiedException] on a death and
     * [java.io.IOException] if the engine could not add it (nothing is changed then).
     *
     * It has a default body that throws [NotImplementedYet], so another engine (a test stand-in, for example WO-2's) still compiles unchanged; only
     * the real engine and fakes that edit documents override it.
     */
    suspend fun addHighlight(handle: DocumentHandle, page: Int, quads: List<Quad>, colorArgb: Int, createdAtMillis: Long = 0L): Unit =
        throw NotImplementedYet("addHighlight: this engine cannot add a highlight")

    /**
     * The document's contents (its outline) as a tree, empty when it has none (F-14), and whether the list was cut short ([OutlineList.truncated]: the reply has a byte
     * budget). **Added in WO-6 (m2c-contents-links), outside the frozen interface, with the lead's approval; additions only.** Throws [EngineDiedException] on a death,
     * **and only on a real one**: a reply that was too large for the process boundary while the engine is alive is an empty, cut-short list, never a restart. It never
     * returns null: a file whose outline the engine cannot read has no contents. Like [addHighlight] it has a default body that throws [NotImplementedYet].
     */
    suspend fun outline(handle: DocumentHandle): OutlineList = throw NotImplementedYet("outline: this engine cannot read the contents")

    /**
     * The links on [page] (zero-based), empty when there are none (F-15). **Added in WO-6 as [outline] was.** MuPDF's `getLinks()` can return null instead of an
     * empty list (technical-approach section 2, A1): the engine turns that into an empty list, so no caller ever sees null. The engine **only reports** links; it never
     * follows or opens one. Throws [EngineDiedException] on a real death only (a reply that was too large for the process boundary is an empty list, as in [outline]).
     */
    suspend fun links(handle: DocumentHandle, page: Int): List<PageLink> = throw NotImplementedYet("links: this engine cannot read links")

    /**
     * The page (from 0) that [destination] (a [LinkTarget.InDocument.destination]) is on **in the layout the document is in now**, or null when the engine cannot find it (an address outside the document,
     * or a destination that does not exist). A flowing document's page of a destination changes with every layout; this finds it again (F-98, cycle 66). The default says "cannot find".
     */
    suspend fun resolveLink(handle: DocumentHandle, destination: String): Int? = null

    /**
     * The hits of [query] on [page] (zero-based), each with its shapes (F-30). Case and accents never matter unless [SearchOptions.matchCase] is on; [SearchOptions.wholeWords]
     * keeps only matches that start and end at the edge of a word. A query is words separated by spaces; a line break on the page counts as a space. A page with no text gives
     * no hits ([PageSearch.hadText] false), a blank query gives none either. The engine reads the page's structured text and matches it in our own code (one path for every option,
     * with the folding the same on every phone), and the amount is capped ([PageSearch.MAX_HITS_PER_PAGE]). **Added in WO-15 (m3a-search-engine), outside the frozen interface; additions
     * only.** Throws [EngineDiedException] on a death. Like [pageText] it has a default body that throws [NotImplementedYet].
     */
    suspend fun search(handle: DocumentHandle, page: Int, query: String, options: SearchOptions): PageSearch =
        throw NotImplementedYet("search: this engine cannot search")

    /**
     * The text and the shapes between two points, over several pages if the points are on different pages (F-31). The points may come in either order. A point that is on
     * no letter is taken to the nearest letter of its page (the nearest line, then the nearest letter in it). **Added in WO-15.** Throws [EngineDiedException] on a death; a
     * reply that was too large for the process boundary while the engine is alive is an empty, cut-short selection, never a restart. Default body: throws [NotImplementedYet].
     */
    suspend fun textBetween(handle: DocumentHandle, from: TextPoint, to: TextPoint): TextSelection =
        throw NotImplementedYet("textBetween: this engine cannot read the text between two points")

    /**
     * Whether the document's author allows copying text (F-31): false for a file whose permissions forbid it (searching stays allowed). **Added in WO-15.** A file with no
     * restrictions is true. Throws [EngineDiedException] on a death. Default body: throws [NotImplementedYet].
     */
    suspend fun copyAllowed(handle: DocumentHandle): Boolean = throw NotImplementedYet("copyAllowed: this engine cannot say what the author allows")

    /**
     * Whether the document's author allows annotating it (F-04, 04 S-03 "Restricted"): false for a file whose permissions forbid adding or changing annotations; true for a file with no restrictions. **Added in WO-18
     * (fix round 1).** Throws [EngineDiedException] on a death. Default body: true (an engine that cannot say does not restrict; the restriction is the author's, and none is known).
     */
    suspend fun annotateAllowed(handle: DocumentHandle): Boolean = true

    /**
     * Whether the document's author allows filling in its form fields (F-04, F-50, WO-21 fix round 1): true when the file allows annotating **or** filling forms. **The real engine fails closed** (a handle it does not know, or a
     * failure to read the permissions, is false). Throws [EngineDiedException] on a death. Default body: **false** (an engine that cannot say fails closed, like the real one; a stand-in that fills forms overrides it).
     */
    suspend fun fillFormsAllowed(handle: DocumentHandle): Boolean = false

    // ---------------------------------------------------------------- the annotation core (WO-17 m4a-annotation-core; added in its interface commit, frozen until WO-18, WO-19 and WO-20 are merged)

    /**
     * Adds a text markup of [kind] over [quads] on [page] (zero-based) in colour [colorArgb] and [opacity], to the open document only (nothing is written to disk until [writeNewVersion]).
     * The annotation carries [id] as its name, so a later call finds it after a reload. The engine writes the annotation's appearance (`update()`), so other readers draw it too.
     * Throws [EngineDiedException] on a death and [IOException] when it could not add it (nothing is changed then). Default body: [NotImplementedYet].
     * **[createdAtMillis]** is when the mark was first made (milliseconds since 1970; 0 means now): it is written as the mark's /CreationDate and /M, so that putting the mark back from the journal keeps its first date. The same for [addInk] and [addHighlight].
     */
    suspend fun addMarkup(handle: DocumentHandle, page: Int, kind: MarkupKind, quads: List<Quad>, colorArgb: Int, opacity: Float, id: AnnotationId, createdAtMillis: Long = 0L): Unit =
        throw NotImplementedYet("addMarkup: this engine cannot add a markup")

    /** Adds one ink annotation of [strokes] on [page], [thicknessPt] wide, in colour [colorArgb] and [opacity], named [id]. Same rules as [addMarkup]. */
    suspend fun addInk(handle: DocumentHandle, page: Int, strokes: List<List<InkPoint>>, colorArgb: Int, thicknessPt: Float, opacity: Float, id: AnnotationId, createdAtMillis: Long = 0L): Unit =
        throw NotImplementedYet("addInk: this engine cannot add ink")

    /**
     * Adds a **typed signature** (F-55): a FreeText annotation named [id] in [rect] on [page] with **the engine's own appearance**: [text] in the handwriting font of [style] (Open Sans for a letter the style
     * lacks and it has), in colour [colorArgb], fitted into [rect] and centred, the fonts embedded in the document and subset before it is saved, named plainly (no path of the app in the file). The text is kept
     * as the annotation's contents and the style as a key of the annotation's own, so [moveAnnotation], [resizeAnnotation] and [recolourAnnotation] write the appearance again. **Added by WO-22; additions
     * only.** Throws [IOException] when it could not (and **always** when a letter of [text] is in no bundled font: nothing is changed, nothing is dropped) and [EngineDiedException] on a death. Default body:
     * [NotImplementedYet].
     */
    suspend fun addTypedSignature(handle: DocumentHandle, page: Int, rect: PageRect, text: String, style: TypeStyle, colorArgb: Int, id: AnnotationId): Unit =
        throw NotImplementedYet("addTypedSignature: this engine cannot place a typed signature")

    /**
     * What the document says about its forms (F-50, WO-21): whether it has an AcroForm and its XFA kind ([FormInfo]; a hybrid XFA file has both, a pure one is reported by MuPDF's `wasPureXFA()`). **Scripts
     * in forms are never run** (check M9: JavaScript stays off, whatever the file says). **Added by WO-21; additions only.** Default body: [NotImplementedYet].
     */
    suspend fun formInfo(handle: DocumentHandle): FormInfo = throw NotImplementedYet("formInfo: this engine cannot read forms")

    /**
     * The fillable fields of [page] (zero-based), as the document has them now, **in the page's own order** (the order of its annotations, which is the order Next and Previous follow): text, check box,
     * radio group, drop-down and list ([FormField]; push buttons and signature fields are left out). A radio group or a field shown twice on the page is **one** entry with several widgets. Empty when the
     * page has none. Throws [EngineDiedException] on a death. Default body: [NotImplementedYet].
     */
    suspend fun formFields(handle: DocumentHandle, page: Int): List<FormField> = throw NotImplementedYet("formFields: this engine cannot read forms")

    /**
     * Sets the field [field] of [page] to [value] (the form of [FormField.value] for its kind) and writes its appearance, so a viewer that draws only the appearance shows it and a save keeps it. Throws
     * [IOException] and changes nothing when the field is not on the page, is read-only, the text is longer than its limit, or [value] is not one of its choices (a drop-down that takes its own value
     * accepts any text). **No script runs** (M9). Default body: [NotImplementedYet].
     */
    suspend fun setFieldValue(handle: DocumentHandle, page: Int, field: FormFieldId, value: String): Unit = throw NotImplementedYet("setFieldValue: this engine cannot fill forms")

    /**
     * The annotations on [page] that lie under the point ([x], [y]) in PDF points, **topmost first**, other apps' annotations too (F-43). Links and widgets are not annotations of the
     * kind the user edits and are left out. An annotation made elsewhere gets its [AnnotationId] from its object number ([AnnotationId.ofObject]). Empty when there is none.
     */
    suspend fun annotationsAt(handle: DocumentHandle, page: Int, x: Float, y: Float): List<AnnotationInfo> =
        throw NotImplementedYet("annotationsAt: this engine cannot read annotations")

    /**
     * **Every** annotation of [page] (F-43, "Marks on this page"), in the order the page draws them (the last on top), other apps' too; links and widgets are left out, as in [annotationsAt]. Empty when
     * the page has none. Default body: [NotImplementedYet].
     */
    suspend fun annotationsOn(handle: DocumentHandle, page: Int): List<AnnotationInfo> = throw NotImplementedYet("annotationsOn: this engine cannot read annotations")

    /** The annotation named [id] (on any page, among the pages' `/Annots` only), or null when the document has none by that id. Its [AnnotationInfo.objectNumber] and [AnnotationInfo.indexOnPage] are filled. */
    suspend fun annotation(handle: DocumentHandle, id: AnnotationId): AnnotationInfo? = throw NotImplementedYet("annotation: this engine cannot read annotations")

    /**
     * Deletes the annotation [id] on [page]: it is found among the page's `/Annots` (**only there**: a deleted annotation keeps its object, and its name, in the file, and no lookup finds it), its
     * object number must be [obj], and it is taken out of the list with its pop-up. **Its object stays in the file** (cycle 55), so [restoreAnnotation] can put it back. Throws
     * [AnnotationNotFoundException] when there is no such annotation or its object is not [obj] (a replay that meets it fails like any failed replay: the document opens read-only).
     */
    suspend fun deleteAnnotation(handle: DocumentHandle, page: Int, id: AnnotationId, obj: Int): Unit = throw NotImplementedYet("deleteAnnotation: this engine cannot delete an annotation")

    /**
     * Puts the annotation [id], object number [obj], back into the page's `/Annots` list at index [at] (its pop-up right after it), and has the page read its list again, so the annotation is
     * drawn and found again. If the list is shorter than [at], it goes at the end. Before it acts it checks that object [obj] is an annotation that [id] names (a `fm-` id by its `/NM`, an
     * `obj-<n>` id by [n] == [obj]) and that it is not in the list now. Throws [AnnotationNotFoundException] when a check fails.
     */
    suspend fun restoreAnnotation(handle: DocumentHandle, page: Int, id: AnnotationId, obj: Int, at: Int): Unit =
        throw NotImplementedYet("restoreAnnotation: this engine cannot restore an annotation")

    /** Moves the annotation [id] by ([dx], [dy]) points. Not for text markup (F-43): throws [IOException]. Throws [AnnotationNotFoundException] when there is none. */
    suspend fun moveAnnotation(handle: DocumentHandle, id: AnnotationId, dx: Float, dy: Float): Unit = throw NotImplementedYet("moveAnnotation: this engine cannot move an annotation")

    /** Resizes the annotation [id] to [to] (its shape scales into the new rectangle). Not for text markup (F-43). Throws [AnnotationNotFoundException] when there is none. */
    suspend fun resizeAnnotation(handle: DocumentHandle, id: AnnotationId, to: PageRect): Unit = throw NotImplementedYet("resizeAnnotation: this engine cannot resize an annotation")

    /** Recolours the annotation [id] to [colorArgb] and [opacity]. Throws [AnnotationNotFoundException] when there is none. */
    suspend fun recolourAnnotation(handle: DocumentHandle, id: AnnotationId, colorArgb: Int, opacity: Float): Unit =
        throw NotImplementedYet("recolourAnnotation: this engine cannot recolour an annotation")

    /**
     * The author name the engine writes on the marks the app makes from now on (F-43, 10 Settings): [name] cleaned as [com.tworabbitssoftware.foldmark.core.model.AuthorName] does; **blank means no author is written
     * at all (no `/T`)**, and the engine never takes a name from anywhere else. Kept by the engine client and given again to a new engine process after a death. Does nothing for an engine that makes no marks.
     * **Added by the author-name setting; additions only.**
     */
    suspend fun setAuthorName(name: String) {}

    /**
     * A save ended in a swap of the base ([from] is the handle that is about to be closed, [to] the handle of the saved file): the engine carries what it keeps in memory for [from] over to [to]. **Today that is the author
     * a deleted mark had** (F-43: Delete takes the mark's /T off, Undo puts it back), which is kept in memory only, so that an Undo after a Save still gives the mark its author. Object numbers are the same in both. Best
     * effort: the session ignores a failure here. Does nothing for an engine that keeps nothing. **Added by the author-name setting; additions only.**
     */
    suspend fun carryDeletedAuthors(from: DocumentHandle, to: DocumentHandle) {}

    /**
     * The app went to the background: the engine lets go of what it can (MuPDF's cache) without closing any document. Fire and forget; does nothing if there is no engine
     * process or the engine cannot. **Added in WO-9 round 2 (MIN-3); additions only.**
     */
    fun trimMemory() {}

    /** Stops using the engine process. The engine cannot be used afterwards. */
    fun shutdown()
}

/**
 * One document that is open in the engine. Opaque: the number means nothing to the caller and is only good for the engine process that
 * issued it. After that process dies, every handle it issued is invalid.
 */
@JvmInline
value class DocumentHandle(val id: Long)

/** Gives a **new** seekable descriptor for the same file every time it is called (a picker file or a private working copy). */
fun interface FdProvider {
    @Throws(IOException::class)
    fun open(): ParcelFileDescriptor
}

/**
 * One tile of a page.
 *
 * @property page zero-based page number.
 * @property scale pixels per PDF point.
 * @property left the tile's left edge, in pixels from the page's left edge at [scale].
 * @property top the tile's top edge, in pixels from the page's top edge at [scale].
 * @property width tile width in pixels, 1 to [MAX_SIDE].
 * @property height tile height in pixels, 1 to [MAX_SIDE].
 */
data class TileRequest(
    val page: Int,
    val scale: Float,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
) {
    init {
        require(page >= 0) { "page must not be negative: $page" }
        require(scale.isFinite() && scale > 0f) { "scale must be positive: $scale" }
        require(width in 1..MAX_SIDE) { "width must be 1..$MAX_SIDE: $width" }
        require(height in 1..MAX_SIDE) { "height must be 1..$MAX_SIDE: $height" }
    }

    companion object {
        /** The largest tile side the engine accepts (the tiles are 512 pixels, technical-approach section 4). */
        const val MAX_SIDE = 512
    }
}

/** Why a file could not be opened. These are D-04's reasons, in plain words on the screen: not a PDF, damaged, empty, not found, no access. */
enum class CannotOpenReason {
    NotAPdf,
    Damaged,
    Empty,
    NotFound,
    NoAccess,

    /** None of the above is known (for example the file provider failed in a way that says nothing more). */
    Unknown,

    /**
     * The file is not a PDF and the app was told it is another format (a name or a type), or told nothing (F-98 "Opening", WO-28): D-04 says "Foldmark can't open this EPUB file." with the type named, or the general
     * "Foldmark can't open this file.". **The engine never says this**: it says [NotAPdf] and the session turns it into this one by what the app was told (`FileFormats.toldAbout`). Last in the list: the ordinals
     * cross the engine's process boundary.
     */
    NotSupported,
}

/** Thrown by an [FdProvider] when it knows why the file cannot be read, so the session can show the right reason. */
class CannotOpenException(val reason: CannotOpenReason, message: String, cause: Throwable? = null) : IOException(message, cause)

sealed interface OpenResult {
    /**
     * @property handle the open document; every other call takes it.
     * @property wasRepaired true when MuPDF had to repair the file to read it. **No default**: every producer must say it, because a forgotten value
     * would read as "not repaired", which is the unsafe side (the save step never saves over a repaired file). Saving over such a file would damage it for other
     * apps, so the save step turns Save into Save a copy (technical-approach section 5, step 3.1).
     * @property epoch which engine process opened the document; a [EngineEvent.Died] with a different epoch is about an older process. **No default**:
     * a forgotten 0 would never match a real `Died(epoch)` (epochs start at 1), so the session's watcher would never reload.
     */
    data class Opened(
        val handle: DocumentHandle,
        val pageCount: Int,
        val wasRepaired: Boolean,
        val epoch: Long,
        /** What the pages are like (WO-27): a PDF, a flowing document or a fixed one. Only a PDF can be edited and saved. */
        val kind: DocumentKind = DocumentKind.Pdf,
        /** The format, named from the hint or from MuPDF's own name for it (WO-27). */
        val format: DocumentFormat = DocumentFormat.Pdf,
    ) : OpenResult
    data object NeedsPassword : OpenResult
    data object WrongPassword : OpenResult
    data class Failed(val reason: CannotOpenReason) : OpenResult
}

sealed interface EngineEvent {
    /**
     * An engine process died. The documents it had open are gone; the app must reopen them. [epoch] names the process (the same
     * number [OpenResult.Opened.epoch] reported), so a late message about an old process does not cause another reload.
     */
    data class Died(val epoch: Long) : EngineEvent
}

/** The engine process died during a call, or a call passed its deadline and the process was killed, or the handle belongs to a process that died. [epoch] names the process (0 if unknown). */
class EngineDiedException(val epoch: Long = 0, cause: Throwable? = null) : IOException("The PDF engine process stopped", cause)

/**
 * What [PdfEngine.writeNewVersion] wrote.
 *
 * @property sha256 the checksum of the written file, as lower-case hexadecimal.
 * @property incremental true exactly when the new version starts with the old file's bytes (the old file, byte for byte, then the new part), false when the whole file was rewritten. The save's prefix rule relies on this meaning and on nothing else, so an engine must not set it for any other reason.
 * @property reopenedOk true if the engine opened the written file again (with a second `Document`, inside the call) and found the right page count.
 */
data class WriteResult(val sizeBytes: Long, val sha256: String, val incremental: Boolean, val reopenedOk: Boolean)

/** A piece of text on one page: its letters and the shapes it covers (one per line), for selection and highlight. */
data class TextRange(val page: Int, val text: String, val quads: List<Quad>)

/**
 * An operation named an annotation that is not in the document (WO-17): a delete, move, resize or recolour of one that is gone, or a replay that meets one. A journal replay that throws it
 * fails like any failed replay: the document opens read-only with the entries kept (technical-approach section 4). An [IOException], so the session's failure paths handle it.
 */
class AnnotationNotFoundException(val id: AnnotationId) : IOException("There is no annotation named $id in the document")

/** A part of the engine that is declared but not built yet. A stub that throws this is not an implementation, and no test counts it as done. */
class NotImplementedYet(what: String) : UnsupportedOperationException("Not implemented yet: $what")

/** Why [PdfEngine.writeNewVersion] failed, so a screen can say it in plain words ("Not enough space to save", "read only", "failed"). */
enum class WriteFailure {
    /** The phone has not enough free space for the new version. */
    NoSpace,

    /** The place the new version is written to cannot be written. */
    ReadOnly,

    /** Another input/output error while writing or checking the new version. */
    Io,

    /** None of the above is known. */
    Unknown,
}

/** Thrown by [PdfEngine.writeNewVersion] when a write fails; [reason] says why. A dead engine is [EngineDiedException] instead. */
class WriteFailedException(val reason: WriteFailure, message: String = "The new version could not be written: $reason", cause: Throwable? = null) :
    IOException(message, cause)

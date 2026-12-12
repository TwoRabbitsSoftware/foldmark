// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.annotate

import com.tworabbitssoftware.foldmark.core.model.ActiveTool
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolStyles
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason
import com.tworabbitssoftware.foldmark.engine.api.TextPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException

/** What the annotate screen tells the person that is not a control (S-03): shown in a line above the tool row, and gone after a few seconds or on the next action. */
enum class AnnotateNotice {
    /** The page has no text to mark: the Highlight drew a rectangle where the finger went (F-40), said once. */
    ScannedPageRectangle,

    /** The mark, move or change could not be made: the engine failed, or the file is read-only. Nothing changed. */
    ChangeFailed,

    /** SH-06's Delete was done (cycle 64): "Mark deleted" with Undo, as well as the top bar's Undo. */
    MarkDeleted,

    /** The reason for an Options button that is unavailable (Select and the Eraser have none, cycle 64): "This tool has no options", shown when it is tapped. */
    NoOptions,
}

/**
 * What S-02's "Annotate" row is (04 S-03 "States", cycle 64): [Available] (also for a file that is read-only: the tools work, Save becomes Save a copy); [HeldBack] (earlier unsaved changes are held back: unavailable, with its reason);
 * [Restricted] (the author does not allow annotating, F-04: unavailable, with the author's restriction as the reason); [Hidden] (another file type, F-98: not shown); **[Checking]**: the engine has not yet said what\n * the author allows, so the button is unavailable **with no reason** (it fails closed; the reason appears only once the engine has said no, cycle 64 round 2, the lead's decision).
 */
enum class AnnotateAvailability { Available, HeldBack, Restricted, Hidden, Checking }

/** The state of S-02's Annotate (a row of the Document menu) for a document: the order is the file's type first, then the held-back changes, then the author's restriction. */
fun annotateAvailability(readOnlyReason: ReadOnlyReason, annotateAllowed: Boolean?): AnnotateAvailability = when {
    readOnlyReason == ReadOnlyReason.Format -> AnnotateAvailability.Hidden
    readOnlyReason == ReadOnlyReason.HeldBack -> AnnotateAvailability.HeldBack
    annotateAllowed == null -> AnnotateAvailability.Checking
    !annotateAllowed -> AnnotateAvailability.Restricted
    else -> AnnotateAvailability.Available
}

/**
 * **S-03, annotate mode (F-40, F-43), without any drawing:** whether annotate mode is on, which annotation is selected, and what each action does. The screen ([feature/viewer]'s annotate UI) reads
 * [active], [selected] and [notice] and calls the actions; every change to the document is an [EditOp] given to the session (WO-17's frozen operations), which journals it, so it can be undone and
 * survives a kill. The controller never builds a [EditOp.DeleteAnnotation] itself: [DocumentSession.deleteAnnotation] does, from what the engine reports.
 *
 * It is kept per window by `:app` (a fold or a rotation rebuilds the Activity, not this).
 *
 * @property tools the tool switch ([ActiveTool]): the tool row sets it, WO-20's input reads it.
 */
class AnnotateController(
    val session: DocumentSession,
    val tools: ActiveTool,
    val styles: ToolStyles,
    /**
     * Where the drag of a markup tool makes its mark ([markInBackground]): **a scope that outlives the screen** (the app's, kept with the window), as the ink overlay's. A turn or a fold rebuilds the Activity and ends the
     * screen's own scope; a mark that is being made then (a system cancel completes the drag, F-40) must still be made.
     */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val _active = MutableStateFlow(false)
    private val _selected = MutableStateFlow<AnnotationInfo?>(null)
    private val _notice = MutableStateFlow<AnnotateNotice?>(null)
    private val _annotateAllowed = MutableStateFlow<Boolean?>(null)
    private var scannedRectangleSaid = false

    /** True while annotate mode is on (S-03). */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    /** The selected annotation (SH-06), or null. Read from the engine after every change, so its colour and place are what the document has now. */
    val selected: StateFlow<AnnotationInfo?> = _selected.asStateFlow()

    /** What to tell the person now, or null. */
    val notice: StateFlow<AnnotateNotice?> = _notice.asStateFlow()

    /** Whether the author allows annotating the document (F-04): **null until [refreshAnnotateAllowed] has had the engine's answer**, then true or false (the button fails closed meanwhile). */
    val annotateAllowed: StateFlow<Boolean?> = _annotateAllowed.asStateFlow()

    /**
     * Asks the engine what the author allows (the permission can change with the document that is open: a reload, a password). **A failed answer counts as no answer** (spec cycles 68 and 69): the value goes back to
     * null, the button stays unavailable with no reason, and a tap on it asks again. (An engine that has no such call, a stand-in, is not restricting: the session says true then.)
     */
    suspend fun refreshAnnotateAllowed() {
        _annotateAllowed.value = try {
            session.annotateAllowed()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // the engine could not say: not "allowed"; the button asks again when it is tapped
        }
    }

    /** What S-02's Annotate row is for this document now ([annotateAvailability]). */
    fun availability(): AnnotateAvailability = annotateAvailability(session.readOnlyReason.value, _annotateAllowed.value)

    /** Annotate mode is entered from S-02's "Annotate": the page and the zoom stay; the tool is Select until another is chosen. **Not when the button is unavailable or hidden** ([availability]). */
    fun enter() {
        // **fails closed by itself** (the reviewer's NIT-1 of rq-7c289615a9db): only an engine that said yes lets the mode begin; while it has not answered or its answer failed ([AnnotateAvailability.Checking]), and for a
        // refusal (held back, restricted, another type), nothing happens, whoever calls (the button, a shortcut)
        if (availability() != AnnotateAvailability.Available) return
        _active.value = true
        tools.tool = ToolKind.Select
    }

    /** Done, or system Back with no sheet open: leaves annotate mode at the same place. The selection and the tool go; the changes stay (unsaved until saved). */
    fun done() {
        _active.value = false
        _selected.value = null
        _notice.value = null
        tools.tool = ToolKind.Select
    }

    /**
     * Told when a tool is picked **from the tool row** (or its keyboard shortcut), after it is set: the app clears the text selection there for a drawing or marking tool (F-31, cycle 58). **Not for every
     * change of the tool switch**: another contribution that sets the tool (a test, WO-20) is not a person choosing from the row.
     */
    var onToolChosen: (ToolKind) -> Unit = {}

    /** Picks [tool] from the tool row. A tool other than Select lets go of the selected annotation (its handles are for Select). */
    fun chooseTool(tool: ToolKind) {
        if (tool != ToolKind.Select) _selected.value = null
        tools.tool = tool
        onToolChosen(tool)
    }

    /** The notice was read (or its time was up). */
    fun clearNotice() {
        _notice.value = null
    }

    /** Options of a tool that has none was tapped (Select, the Eraser): says why (04 S-03, cycle 64). */
    fun sayNoOptions() {
        _notice.value = AnnotateNotice.NoOptions
    }

    /** Lets go of the selected annotation (a tap elsewhere, Back, an action done). */
    fun deselect() {
        _selected.value = null
    }

    // ---------------------------------------------------------------- the markup tools (F-40)

    /**
     * A drag with a markup tool from [from] to [to] (points of the page as shown): the text between them, **snapped to the lines** by the engine ([DocumentSession.textBetween], WO-15), is marked
     * in the tool's colour with one [EditOp.AddMarkup] per page it touches. Highlight on a page with no text draws a rectangle where the finger went and says so once (F-40).
     *
     * @return the ids of the marks made, empty when the drag found nothing to mark.
     */
    suspend fun markBetween(tool: ToolKind, from: TextPoint, to: TextPoint): List<AnnotationId> {
        val kind = tool.markup ?: return emptyList()
        return guarded(emptyList()) {
            val selection = session.textBetween(from, to)
            if (!selection.isEmpty) {
                TextMarkup.add(session, styles, kind, selection.parts.map { it.page to it.quads })
            } else if (kind == MarkupKind.Highlight && from.page == to.page && session.pageText(from.page).isEmpty) {
                // a scanned page: a rectangle where the finger went
                val rectangle = rectangleOf(from, to) ?: return@guarded emptyList()
                val made = TextMarkup.add(session, styles, kind, listOf(from.page to listOf(rectangle)))
                if (made.isNotEmpty() && !scannedRectangleSaid) {
                    scannedRectangleSaid = true
                    _notice.value = AnnotateNotice.ScannedPageRectangle
                }
                made
            } else {
                emptyList()
            }
        }
    }

    /**
     * [markBetween] on the controller's own scope, for a gesture that must not depend on the screen being alive (the lift and the system cancel of a markup drag): the mark is made even when the Activity is rebuilt
     * meanwhile (F-40: a drag cut by a turn or a fold marks the text up to the last point).
     */
    fun markInBackground(tool: ToolKind, from: TextPoint, to: TextPoint) {
        scope.launch { markBetween(tool, from, to) }
    }

    // ---------------------------------------------------------------- select and edit (F-43, SH-06)

    /**
     * A tap at ([x], [y]) of [page] with Select: selects the annotation under it. **A second tap on the same spot selects the next one underneath** (F-43): when the selected annotation is among
     * the ones under the point, the next of them (the first again after the last) is selected. A tap on nothing lets go of the selection.
     *
     * @return the annotation now selected, or null.
     */
    suspend fun tapAt(page: Int, x: Float, y: Float): AnnotationInfo? {
        val under = try {
            session.annotationsAt(page, x, y).filter { it.kind != AnnotationKind.Other || isSelectable(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        if (under.isEmpty()) {
            _selected.value = null
            return null
        }
        val now = _selected.value
        val at = if (now == null) -1 else under.indexOfFirst { it.id == now.id }
        val next = under[(at + 1) % under.size]
        _selected.value = next
        return next
    }

    /**
     * **A tap in reading mode (S-02) that no control, overlay or link took** (F-43, cycle marks-in-reading, rules 7 and 8): it selects the mark under it (a second tap on the same spot the next one
     * underneath, as in S-03), or lets go of a selected mark. It is the viewer's own tap chain that asks, once the double-tap time has passed, so a double-tap on a mark still zooms.
     *
     * @return true when the tap was the marks' (one selected, or one let go): the bars then stay as they are. False in annotate mode (its overlay decides there), for a file type with no marks (F-98),
     * and when there is no mark under the finger and none was selected: the tap then shows or hides the bars.
     */
    suspend fun readingTap(page: Int, x: Float, y: Float): Boolean {
        if (_active.value || availability() == AnnotateAvailability.Hidden) return false
        val had = _selected.value != null
        return tapAt(page, x, y) != null || had
    }

    /**
     * Selects [info] (F-43): a mark chosen from "Marks on this page", or SH-07's "Change mark". It is read again first, so its colour and place are the document's now; one that is gone selects nothing.
     * **In annotate mode with a drawing tool chosen the tool becomes Select**, so the mark's handles can be used.
     *
     * @return the mark now selected, or null.
     */
    suspend fun select(info: AnnotationInfo): AnnotationInfo? {
        val now = readAgain(info.id)
        if (now != null && _active.value && tools.tool != ToolKind.Select) tools.tool = ToolKind.Select
        _selected.value = now
        return now
    }

    /**
     * SH-06's **"Edit in annotate mode"** in reading mode (F-43, cycle marks-in-reading): S-03 opens with the selected mark selected and its handles shown, the tool Select. The mark is read again: one that is
     * gone by then (undone, or deleted elsewhere) opens S-03 with nothing selected. **Only when annotate mode is available** ([availability]); otherwise nothing happens.
     */
    suspend fun editInAnnotateMode() {
        if (availability() != AnnotateAvailability.Available) return
        val now = _selected.value?.let { readAgain(it.id) }
        _selected.value = now
        enter()
    }

    /**
     * **The marks of [page] for "Marks on this page"** (F-43): every mark a tap could select, **in reading order**: by the mark's top, then its left; marks with the same top and left in the engine's order.
     * Empty when there is none, and when the engine cannot say (the list then says "No marks on this page").
     */
    suspend fun marksOn(page: Int): List<AnnotationInfo> = try {
        readingOrder(session.annotationsOn(page).filter { it.kind != AnnotationKind.Other || isSelectable(it) })
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    /** The text a text markup [info] covers (its first words name it in the list, and SH-06's Copy copies it), or null for any other mark or when it cannot be read. */
    suspend fun textOf(info: AnnotationInfo): String? {
        if (info.kind.markup == null || info.quads.isEmpty()) return null
        val first = info.quads.first()
        val last = info.quads.last()
        return try {
            val text = session.textBetween(
                TextPoint(info.page, first.ulX + 0.5f, (first.ulY + first.llY) / 2f),
                TextPoint(info.page, last.lrX - 0.5f, (last.urY + last.lrY) / 2f),
            ).text
            text.ifBlank { null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Whether a tap may select [info]: every annotation the engine reports is selectable (links, pop-ups and widgets are not reported). Kept as one place to change. */
    private fun isSelectable(info: AnnotationInfo): Boolean = info.bounds.width > 0f && info.bounds.height > 0f

    /** Moves the selected annotation by ([dx], [dy]) points (F-43: ink and other movable ones; text markup is refused here too, as the engine refuses it). */
    suspend fun moveSelected(dx: Float, dy: Float): Boolean {
        val info = _selected.value ?: return false
        if (!info.movable || (dx == 0f && dy == 0f)) return false
        return change(info) { session.perform(EditOp.MoveAnnotation(info.page, info.id, dx, dy)) }
    }

    /**
     * Resizes the selected annotation so that its frame ([AnnotationInfo.bounds]) becomes [to]. **For ink the operation names the rectangle the stroke's points fill, not the annotation's own rectangle**
     * (WO-17's contract: the rectangle is a little wider than the stroke, by the pen's width), so the frame is turned into the points' rectangle by the margin the stroke has now: `from` is what the points
     * fill now and `to` is what they will fill, and the undo (the opposite, `to` back to `from`) puts the points back exactly. Another movable annotation is a plain rectangle: its bounds are both.
     */
    suspend fun resizeSelected(to: PageRect): Boolean {
        val info = _selected.value ?: return false
        if (!info.movable || to.width < MIN_SIZE_PT || to.height < MIN_SIZE_PT || to == info.bounds) return false
        val (from, target) = fillRectangles(info, to)
        return change(info) { session.perform(EditOp.ResizeAnnotation(info.page, info.id, from, target)) }
    }

    /** The `from` and the `to` of a resize of [info] to the frame [to]: the rectangles of the stroke's points for ink, the frames themselves otherwise. */
    private fun fillRectangles(info: AnnotationInfo, to: PageRect): Pair<PageRect, PageRect> {
        val points = info.strokes.flatten()
        if (info.kind != AnnotationKind.Ink || points.isEmpty()) return info.bounds to to
        val fill = PageRect(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
        val marginX = ((info.bounds.width - fill.width) / 2f).coerceAtLeast(0f)
        val marginY = ((info.bounds.height - fill.height) / 2f).coerceAtLeast(0f)
        val left = to.left + marginX
        val top = to.top + marginY
        return fill to PageRect(left, top, maxOf(to.right - marginX, left + 1f), maxOf(to.bottom - marginY, top + 1f))
    }

    /** Gives the selected annotation another colour (SH-06 Colour), keeping its opacity. */
    suspend fun recolourSelected(argb: Int): Boolean {
        val info = _selected.value ?: return false
        if (info.colorArgb == argb) return false
        return change(info) { session.perform(EditOp.RecolourAnnotation(info.page, info.id, info.colorArgb, argb, info.opacity, info.opacity)) }
    }

    /** SH-06 Delete: no question; the annotation goes and Undo brings it back. The selection ends. */
    suspend fun deleteSelected(): Boolean {
        val info = _selected.value ?: return false
        val done = guarded(false) {
            session.deleteAnnotation(info.id)
            true
        }
        if (done) {
            _selected.value = null
            _notice.value = AnnotateNotice.MarkDeleted // "Mark deleted" with Undo (cycle 64)
        }
        return done
    }

    /** SH-06 Copy: true when the author of the document allows copying its text (D-12), false when not, **null when the engine failed to say** (a failed answer counts as no: Copy is unavailable with no reason, and a tap asks again). */
    suspend fun copyAllowed(): Boolean? = try {
        session.copyAllowed()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * SH-06 Copy: the text a selected **text markup** covers, read between the first and the last of its shapes, or null for any other annotation (ink and other apps' marks cover no text we know) or when
     * the text cannot be read. The caller puts it on the clipboard.
     */
    suspend fun textOfSelected(): String? = _selected.value?.let { textOf(it) }

    /** Undo (F-45) and redo: the session does them (the opposite operation, journaled). The selected annotation is read again (it may be gone or changed). */
    suspend fun undo(): Boolean = history { session.undo() != null }

    suspend fun redo(): Boolean = history { session.redo() != null }

    private suspend fun history(step: suspend () -> Boolean): Boolean {
        // the session marks the pages an undo or a redo changed (per page, also when it fails): nothing is told to the pictures from here
        val done = guarded(false) { step() }
        refreshSelected()
        return done
    }

    /** Runs one change of [info] and reads the annotation again (the session tells the pictures which page changed). False (and a notice) when it failed: nothing changed. */
    private suspend fun change(info: AnnotationInfo, block: suspend () -> Unit): Boolean {
        val done = guarded(false) {
            block()
            true
        }
        if (done) _selected.value = readAgain(info.id) else refreshSelected()
        return done
    }

    private suspend fun refreshSelected() {
        val now = _selected.value ?: return
        _selected.value = readAgain(now.id)
    }

    private suspend fun readAgain(id: AnnotationId): AnnotationInfo? = try {
        session.annotation(id)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Runs an action on the session; an [IOException] or a refusal (read-only, no document) is a [AnnotateNotice.ChangeFailed] and gives [onFailure]. */
    private suspend fun <T> guarded(onFailure: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        _notice.value = AnnotateNotice.ChangeFailed
        onFailure
    } catch (_: IllegalStateException) {
        _notice.value = AnnotateNotice.ChangeFailed
        onFailure
    }

    companion object {
        /** The smallest an annotation can be resized to, in points, so a handle dragged across the other side cannot flip it or make it vanish. */
        const val MIN_SIZE_PT = 8f

        /** [marks] in reading order (F-43, "Marks on this page"): by the top, then the left; the same top and left keep the engine's order (the sort is stable). */
        fun readingOrder(marks: List<AnnotationInfo>): List<AnnotationInfo> = marks.sortedWith(compareBy<AnnotationInfo>({ it.bounds.top }, { it.bounds.left }))

        /** The rectangle the finger drew from [from] to [to] on one page, as a quad, or null when it has no area. */
        fun rectangleOf(from: TextPoint, to: TextPoint): Quad? {
            val left = minOf(from.x, to.x)
            val right = maxOf(from.x, to.x)
            val top = minOf(from.y, to.y)
            val bottom = maxOf(from.y, to.y)
            if (right - left < 2f || bottom - top < 2f) return null
            return Quad(left, top, right, top, left, bottom, right, bottom)
        }
    }
}

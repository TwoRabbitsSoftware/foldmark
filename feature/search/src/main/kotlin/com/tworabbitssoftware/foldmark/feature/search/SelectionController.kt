// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tworabbitssoftware.foldmark.core.model.SelectedPart
import com.tworabbitssoftware.foldmark.core.model.SelectionAction
import com.tworabbitssoftware.foldmark.core.model.SelectedText
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.engine.api.TextPoint
import com.tworabbitssoftware.foldmark.engine.api.TextSelection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * The text selection of one open document (SH-07, F-31): a long press on a word selects it, the two handles are dragged to select more (across pages), and the actions of the menu work on what is
 * selected. **The engine finds the text and the shapes** ([DocumentSession.textBetween]: the plain text and, for each page the selection touches, the text on it and one shape per line); this keeps the two
 * ends and asks again when one moves, so the shapes follow the handles. **While a handle is dragged one question is asked at a time, and when it is answered the next one asks about where the finger is NOW**
 * (moves that came meanwhile are skipped): the engine takes tens of milliseconds over a page of real text and a finger moves every few, so a question that the next move took back was never answered and the
 * selection did not follow the finger until it was lifted (the operator's report, 2026-11-21).
 *
 * - [selection] is what is selected now, or null: the overlay draws it and the menu is shown while it is not null.
 * - [copyAllowed] is the author's restriction (F-31), read when a selection starts: with it false Copy is unavailable with the reason (D-12) and **search stays allowed**. **A failed answer counts as no**
 *   (spec cycles 68 and 69): it is null, and Copy and Share are unavailable with no reason; the next selection asks again.
 * - [menuAtBottom] says which edge of the viewer the menu is docked to, so it does not lie on the selection (a heuristic from where the selection is on the page and where the reader is).
 *
 * Run it with a main-thread [scope] (its state is Compose state).
 */
class SelectionController(private val scope: CoroutineScope, val session: DocumentSession) {
    var selection by mutableStateOf<TextSelection?>(null)
        private set

    /** True when the author allows copying, false when they do not (the reason is shown), null when the engine has not said or failed to (unavailable, no reason). */
    var copyAllowed by mutableStateOf<Boolean?>(null)
        private set

    var menuAtBottom by mutableStateOf(false)
        private set

    /** True while a handle is being dragged: the card stays where it is meanwhile. */
    var dragging by mutableStateOf(false)
        private set

    /**
     * The two handles in the page area's pixels, as [pointInViewer] (the viewer's `pointInViewer`) turns a point of a page into one: the start handle's, then the end handle's; a handle on a page
     * that is not on the screen is left out. **Each is its whole vertical extent**, from the top of its line's end to the middle of its knob (the whole handle takes a touch, so the card keeps
     * clear of all of it): [density] is the screen's (a knob hangs 8 dp under the corner of its line). A caller inside a composition is asked again when the page moves.
     */
    fun handleSpansInViewer(pointInViewer: ((Int, Float, Float) -> androidx.compose.ui.geometry.Offset?)?, density: Float): List<HandleSpan> {
        val sel = selection ?: return emptyList()
        val point = pointInViewer ?: return emptyList()
        val first = sel.parts.firstOrNull { it.quads.isNotEmpty() } ?: return emptyList()
        val last = sel.parts.lastOrNull { it.quads.isNotEmpty() } ?: return emptyList()
        val q1 = first.quads.first()
        val q2 = last.quads.last()
        fun span(page: Int, topX: Float, topY: Float, cornerX: Float, cornerY: Float): HandleSpan? {
            val top = point(page, topX, topY) ?: return null
            val corner = point(page, cornerX, cornerY) ?: return null
            return HandleSpan(top = minOf(top.y, corner.y), bottom = maxOf(top.y, corner.y) + KNOB_DROP_DP * density)
        }
        return listOfNotNull(span(first.page, q1.ulX, q1.ulY, q1.llX, q1.llY), span(last.page, q2.urX, q2.urY, q2.lrX, q2.lrY))
    }

    /** The unavailable action D-12 is explaining (its name and its reason): while it is not null the dialog is shown. */
    var restrictedAction by mutableStateOf<SelectionAction?>(null)

    /** A failure the person should hear of (the highlight could not be added); the menu says it and it goes with the next selection. */
    var failure by mutableStateOf<String?>(null)

    /** The selection's part of the page overlay (the viewer's input order gives it the handles' touches and the long press). */
    val overlay: SelectionOverlay by lazy { SelectionOverlay(this) }

    private var from: TextPoint? = null
    private var to: TextPoint? = null
    private var job: Job? = null

    /** The question of a handle's drag that is asked one at a time (see the comment of the class); a long press or "select all" replaces it. */
    private var dragJob: Job? = null
    private var askAgain = false

    /** True while a selection is shown. */
    val active: Boolean get() = selection != null

    /** What an action works on: the plain text and the text and shapes of each page, or null when nothing is selected. */
    val selected: SelectedText?
        get() = selection?.let { sel -> SelectedText(sel.text, sel.parts.map { SelectedPart(it.page, it.text, it.quads) }) }

    /** A long press at ([x], [y]) of [page] (PDF points): the word there is selected, with its handles. A press on no word selects nothing. */
    fun startAt(page: Int, x: Float, y: Float) {
        stopDragReads()
        job?.cancel()
        job = scope.launch {
            val word = try {
                session.wordAt(page, x, y)
            } catch (_: IllegalStateException) {
                null
            } catch (_: IOException) {
                null
            } ?: return@launch
            val first = word.quads.firstOrNull() ?: return@launch
            val last = word.quads.last()
            copyAllowed = askCopyAllowed()
            failure = null
            from = TextPoint(word.page, first.ulX + INSIDE, (first.ulY + first.llY) / 2f)
            to = TextPoint(word.page, last.lrX - INSIDE, (last.urY + last.lrY) / 2f)
            read()
        }
    }

    /** "Select all on page": every letter of [page]. */
    fun selectAllOnPage(page: Int) {
        stopDragReads()
        job?.cancel()
        job = scope.launch {
            val size = try {
                session.pageSize(page)
            } catch (_: IllegalStateException) {
                return@launch
            } catch (_: IOException) {
                return@launch
            }
            copyAllowed = askCopyAllowed()
            from = TextPoint(page, 0.5f, 0.5f)
            to = TextPoint(page, size.widthPt - 0.5f, size.heightPt - 0.5f)
            read()
        }
    }

    /** What the author allows for copying, or null when the engine failed to say (a failed answer is not an allowance). */
    private suspend fun askCopyAllowed(): Boolean? = try {
        session.copyAllowed()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** A handle was taken: returns the end that stays where it is (the other end of the selection), or null when nothing is selected. [startHandle] is true for the handle at the start of the text. */
    fun beginDrag(startHandle: Boolean): TextPoint? {
        val sel = selection ?: return null
        val (start, end) = endsOf(sel) ?: return null
        dragging = true
        val stays = if (startHandle) end else start
        val still = from
        val lifted = to
        if (dragJob?.isActive != true || still == null || lifted == null) return stays
        // The last answer of an earlier drag is still on its way (the finger was lifted a moment ago), so the shapes shown are one answer old: of their two ends, the one near [still] is the end that did not
        // move, and the other is where the lifted handle was before; the lifted handle is at [lifted] by now. A person who takes the handle at the end that did not move leaves the lifted one where it is.
        val grabbed = if (startHandle) start else end
        return if (distance(grabbed, still) < distance(stays, still)) lifted else still
    }

    private fun distance(a: TextPoint, b: TextPoint): Float = if (a.page != b.page) Float.MAX_VALUE else kotlin.math.hypot(a.x - b.x, a.y - b.y)

    /** The dragged handle is at ([x], [y]) of [page]: the selection runs from the end that stays ([fixed]) to there. The shapes follow when the engine has answered. */
    fun dragTo(fixed: TextPoint, page: Int, x: Float, y: Float) {
        val point = TextPoint(page, x, y)
        if (from == fixed && to == point) return // the finger has not moved
        from = fixed
        to = point
        job?.cancel()
        askAgain = true
        if (dragJob?.isActive == true) return // the running question is answered first; then the next one asks about where the finger is by then
        dragJob = scope.launch {
            while (askAgain) {
                askAgain = false
                read()
            }
        }
    }

    private fun stopDragReads() {
        askAgain = false
        dragJob?.cancel()
        dragJob = null
    }

    /**
     * The handle was let go. The last question is still being answered or waits its turn and is not taken back: the selection ends where the finger was lifted. The next drag starts from the ends of the
     * selection as it is then ([beginDrag]), whichever way the finger went.
     */
    fun endDrag() {
        dragging = false
    }

    /** A tap away from the selection, Back, or an action: the selection goes and the menu with it. */
    fun clear() {
        dragging = false
        stopDragReads()
        job?.cancel()
        job = null
        selection = null
        from = null
        to = null
        failure = null
        restrictedAction = null
    }

    private suspend fun read() {
        val a = from ?: return
        val b = to ?: return
        val found = try {
            session.textBetween(a, b)
        } catch (_: IllegalStateException) {
            return // the document closed
        } catch (_: IOException) {
            return // the engine could not read it: what was selected stays
        }
        if (found.isEmpty) return
        selection = found
        menuAtBottom = decideMenuSide(found)
    }

    /** The menu goes to the edge that is farther from the selection: at the bottom when the selection is above the middle of the window. */
    private suspend fun decideMenuSide(sel: TextSelection): Boolean {
        val part = sel.parts.firstOrNull() ?: return false
        val place = session.place.value
        if (part.page < place.page) return true
        if (part.page > place.page) return false
        val middle = part.quads.map { (it.ulY + it.llY) / 2f }.average().toFloat()
        val height = try {
            session.pageSize(part.page).heightPt
        } catch (_: IllegalStateException) {
            return false
        } catch (_: IOException) {
            return false
        }
        return height > 0f && middle / height < place.centerY
    }

    private fun endsOf(sel: TextSelection): Pair<TextPoint, TextPoint>? {
        val firstPart = sel.parts.firstOrNull { it.quads.isNotEmpty() } ?: return null
        val lastPart = sel.parts.lastOrNull { it.quads.isNotEmpty() } ?: return null
        val q1 = firstPart.quads.first()
        val q2 = lastPart.quads.last()
        return TextPoint(firstPart.page, q1.ulX + INSIDE, (q1.ulY + q1.llY) / 2f) to TextPoint(lastPart.page, q2.lrX - INSIDE, (q2.urY + q2.lrY) / 2f)
    }

    private companion object {
        /** How far inside the first and the last letter the ends are put, in PDF points, so that the engine takes those letters and not the ones beside them. */
        const val INSIDE = 0.5f

        /** How far under the corner of its line a handle's knob hangs, in dp (the overlay draws it there). */
        const val KNOB_DROP_DP = 8f
    }
}

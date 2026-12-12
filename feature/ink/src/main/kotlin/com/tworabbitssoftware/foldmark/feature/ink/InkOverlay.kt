// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.ink

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.tworabbitssoftware.foldmark.core.model.ActiveTool
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.StylusPrefs
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolStyle
import com.tworabbitssoftware.foldmark.core.model.ToolStyles
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.viewer.OverlayLayer
import com.tworabbitssoftware.foldmark.feature.viewer.PageGesture
import com.tworabbitssoftware.foldmark.feature.viewer.PageOverlay
import com.tworabbitssoftware.foldmark.feature.viewer.PageSpace
import com.tworabbitssoftware.foldmark.feature.viewer.PageTouch
import com.tworabbitssoftware.foldmark.feature.viewer.TouchKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot
import kotlin.math.max

/**
 * **Ink, the eraser and the stylus** (WO-20: F-41, F-84), as one contribution to the viewer's page overlay (WO-15) in the [OverlayLayer.Ink] layer: the first to be offered a touch.
 *
 * - **Pen and highlighter pen:** with one of them chosen, one finger or the stylus draws and the page does not scroll under it; a gesture of two fingers is the viewer's (scroll and zoom).
 *   The stroke being drawn is painted in the page overlay's own draw pass; when it ends it becomes WO-17's [EditOp.AddInk] with the tool's style ([ToolStyles], the defaults until WO-19).
 * - **Eraser:** a touch on a stroke removes the **whole stroke** through [DocumentSession.deleteAnnotation] (one undo step each; Undo brings it back). Only ink is erased: never a highlight.
 * - **Stylus** (F-84): with [StylusPrefs.drawWithStylusOnly] on, a finger is not ours (it scrolls and zooms); the eraser end or the held button erases; a stroke Android cancels is dropped and
 *   the page redrawn; the pressure changes the width ([PressureWidth]); the first stylus stroke asks the [offer].
 *
 * A stroke is never saved while the document is read-only: the session refuses the edit and [onFailed] is told.
 *
 * @param sessionOf the document session of this window now, or null when none is open.
 * @param scope where the saving runs (the app's scope: it outlives the screen, so a stroke is not lost when the screen turns).
 * @param onFailed told when a stroke or an erase could not be saved (the caller shows the failure).
 * @param onStrokeStart called on the main thread when the first touch of a stroke (or of an erase) is taken: the app closes SH-02, the tool options, there (WO-19's controller asks for it).
 */
class InkOverlay(
    private val activeTool: ActiveTool,
    private val styles: ToolStyles,
    private val stylusPrefs: StylusPrefs,
    private val sessionOf: () -> DocumentSession?,
    private val scope: CoroutineScope,
    val offer: StylusOffer,
    private val onFailed: (Throwable) -> Unit = {},
    private val onStrokeStart: () -> Unit = {},
) : PageOverlay {
    override val layer: OverlayLayer = OverlayLayer.Ink

    /** True while a stroke is being drawn (the finger or the stylus is down and the stroke has not ended or been cancelled). */
    val hasLiveStroke: Boolean get() = live != null

    /** How many touches this overlay has taken (drawing or erasing) since it was made: a test that sends a touch can tell a touch the system lost from one the app dropped. */
    @Volatile var touchesTaken: Int = 0
        private set

    /** How many saved strokes this overlay still paints itself, waiting for the page's own picture to show them (a test reads it; the answer is 0 when the picture is there). */
    val strokesHeldForPicture: Int get() = pending.size

    /** **Tests only** (NFR-08): told each time the stroke being drawn is painted, with how many points it has and the time ([SystemClock.uptimeMillis]). */
    @Volatile var paintProbe: ((points: Int, uptimeMillis: Long) -> Unit)? = null

    /** A stroke on the page, drawn by the overlay until the page's own picture shows it. */
    private class Drawn(val page: Int, val points: List<InkPoint>, val colorArgb: Int, val widthPt: Float, val opacity: Float)

    /** Bumped whenever what is drawn changes, so a read of it in [draw] redraws the page. */
    private var drawVersion by mutableLongStateOf(0L)
    private var live: LiveStroke? = null
    private val pending = java.util.concurrent.CopyOnWriteArrayList<Drawn>()

    /** The points per dp of each page as last drawn: the eraser's reach is a size on the screen, so it is a number of points that depends on the zoom. */
    private val pointsPerDp = HashMap<Int, Float>()

    private inner class LiveStroke(val builder: StrokeBuilder, val style: ToolStyle, val tool: ToolKind, val byStylus: Boolean)

    // ------------------------------------------------------------------------------------------------------------ the touch

    /**
     * Whether ink takes [touch]: **the one predicate that both [wouldTake] and [touch] answer by**, so they cannot differ (the handle fix asks [wouldTake] before another contribution's claim, so a touch that ink would
     * refuse must not block a handle's claim). Ink takes it when a drawing tool is chosen, a document is open and is not read-only (a stroke on it would be refused by the session, and a line that is painted and then vanishes
     * is worse than none: the touch is the viewer's, it scrolls), and a finger is ours unless the stylus-only setting is on.
     */
    private fun takes(touch: PageTouch): Boolean {
        val tool = activeTool.tool
        if (tool != ToolKind.Pen && tool != ToolKind.HighlighterPen && tool != ToolKind.Eraser) return false
        val session = sessionOf()
        if (session == null || session.readOnly.value) return false
        // "Draw with stylus only": a finger is the viewer's (it scrolls and zooms); the stylus, and a mouse, are ours
        return !(touch.kind == TouchKind.Finger && stylusPrefs.drawWithStylusOnly)
    }

    /** What [touch] would do, with no effect: ink takes it exactly when [touch] would return a gesture ([takes]). */
    override fun wouldTake(touch: PageTouch): Boolean = takes(touch)

    override fun touch(touch: PageTouch): PageGesture? {
        // the one test of what ink takes (a drawing tool is chosen; "Draw with stylus only": a finger is the viewer's, it scrolls and zooms; the stylus, and a mouse, are ours): the selection asks the same
        if (!wouldTake(touch)) return null
        val tool = activeTool.tool
        // the eraser end, or the button held while the pen's tip is down, erases whichever tool is chosen
        val erases = tool == ToolKind.Eraser || touch.eraser
        touchesTaken++
        // the tool's style and the stylus setting are read here, once for the whole stroke, never on a move (the settings are read from a file by the store)
        onStrokeStart()
        return if (erases) EraseGesture(touch) else DrawGesture(touch, tool)
    }

    /**
     * A stroke stays on its page: a point outside the page (the gap between two pages, which a stroke that began there belongs to the page above for, or the margin a zoomed page is panned past) is put on the page's
     * edge, so the saved line never lies off the page. When the page's size is not known (it always is for a page the viewer has drawn) the point is kept as it is.
     */
    private fun clampedX(page: Int, x: Float): Float = sessionOf()?.knownPageSize(page)?.let { x.coerceIn(0f, it.widthPt) } ?: x

    /** True when ([x], [y]) is beyond the edge of [page]. A page whose size is not known has no edge to be beyond (it always is known for a page the viewer has drawn). */
    private fun offThePage(page: Int, x: Float, y: Float): Boolean = sessionOf()?.knownPageSize(page)?.let { x < 0f || x > it.widthPt || y < 0f || y > it.heightPt } ?: false

    private fun clampedY(page: Int, y: Float): Float = sessionOf()?.knownPageSize(page)?.let { y.coerceIn(0f, it.heightPt) } ?: y

    private inner class DrawGesture(first: PageTouch, tool: ToolKind) : PageGesture {
        override val takesDrags: Boolean = true

        private val stroke = LiveStroke(StrokeBuilder(first.page), styles.styleOf(tool), tool, first.kind == TouchKind.Stylus)

        init {
            stroke.builder.add(clampedX(first.page, first.x), clampedY(first.page, first.y), pressureOf(first.pressure))
            live = stroke
            drawVersion++
        }

        private fun pressureOf(pressure: Float?): Float? = if (stroke.byStylus && stroke.tool == ToolKind.Pen) pressure else null // a finger reports none; the highlighter pen ignores it (07)

        override fun moved(page: Int, x: Float, y: Float) = moved(page, x, y, null)

        override fun moved(page: Int, x: Float, y: Float, pressure: Float?) {
            if (page != stroke.builder.page) return // a stroke belongs to the page it began on
            if (stroke.builder.add(clampedX(page, x), clampedY(page, y), pressureOf(pressure))) drawVersion++
        }

        override fun ended(page: Int, x: Float, y: Float) {
            if (page == stroke.builder.page) stroke.builder.add(clampedX(page, x), clampedY(page, y), pressureOf(null))
            live = null
            commit(stroke)
            if (stroke.byStylus && stroke.tool != ToolKind.Eraser) offer.stylusDrew()
            drawVersion++
        }

        /** The touch was taken away by a second finger or a palm (or a finger's Android cancel, which may be palm rejection): nothing is saved and the page is drawn without it. */
        override fun cancelled() {
            live = null
            drawVersion++
        }

        /**
         * **The system took the touch away** (the screen under it left in a fold, an unfold or a recreation, or Android cancelled a stylus touch): the stroke in progress is **completed** with the points it has (06 S-03; a palm is
         * the other case, and it is dropped by [cancelled]).
         */
        override fun cancelledBySystem() {
            live = null
            commit(stroke)
            if (stroke.byStylus && stroke.tool != ToolKind.Eraser) offer.stylusDrew()
            drawVersion++
        }
    }

    /**
     * The eraser: a touch on a stroke, and a drag across strokes, remove each whole stroke touched. **One touch removes one stroke**: a place is tried again only after the finger has moved
     * half the eraser's reach from the last place tried. (The first version tried the place of the touch again at the lift, and at every tiny move: a tap on two strokes that cross there removed both,
     * and a late second try removed a stroke that Undo had just brought back.)
     */
    private inner class EraseGesture(first: PageTouch) : PageGesture {
        override val takesDrags: Boolean = true

        private var lastPage = -1
        private var lastX = 0f
        private var lastY = 0f

        init {
            tryAt(first.page, first.x, first.y)
        }

        private fun tryAt(page: Int, x: Float, y: Float) {
            // a point beyond the page's edge (the gap between two pages, the margin a zoomed page is panned past) erases nothing: dropped, not put on the edge (a drawn stroke is clamped, and the stroke that lies along an edge must not
            // be erased by an eraser that is off the page; F-84, cycle 61)
            if (offThePage(page, x, y)) return
            val reach = reachPt(page)
            if (page == lastPage && hypot(x - lastX, y - lastY) < reach / 2f) return
            lastPage = page
            lastX = x
            lastY = y
            erase(page, x, y, reach)
        }

        override fun moved(page: Int, x: Float, y: Float) = tryAt(page, x, y)

        override fun ended(page: Int, x: Float, y: Float) = tryAt(page, x, y)
    }

    /** The eraser's reach on [page] in PDF points: a fingertip's radius on the screen as the page is drawn now. */
    private fun reachPt(page: Int): Float = (ERASER_REACH_DP * (pointsPerDp[page] ?: DEFAULT_POINTS_PER_DP)).coerceAtLeast(MIN_REACH_PT)

    // ------------------------------------------------------------------------------------------------------------ saving

    /** The saved strokes arrive in the order they were drawn, one at a time. */
    private val saving = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (job in saving) {
                try {
                    job()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    onFailed(e)
                }
            }
        }
    }

    private fun commit(stroke: LiveStroke) {
        val points = StrokeFinish.simplified(stroke.builder.points)
        if (points.isEmpty()) return
        val isPen = stroke.tool == ToolKind.Pen
        val width = PressureWidth.widthPt(stroke.style.thicknessPt, points, followsPressure = isPen)
        val drawn = Drawn(stroke.builder.page, points, stroke.style.colorArgb, width, stroke.style.opacity)
        pending += drawn
        // an Undo, a Redo or a Save made now waits for this stroke to be in the document (the session asks us through [drain])
        sessionOf()?.registerEditDrain(this) { drain() }
        saving.trySend {
            val session = sessionOf()
            try {
                if (session == null) error("No document is open")
                session.perform(EditOp.AddInk(drawn.page, listOf(points), drawn.colorArgb, width, drawn.opacity, AnnotationId.newId()))
            } finally {
                // the session has told the viewer that this page changed (every edit does, in its own finally, also after a failure): the viewer draws the page again and says when it is done.
                // The stroke stays painted here until then, not for a fixed time, and goes **on its own, not in the queue**: a stroke that waited in the queue held every later stroke
                // back (strokes drawn faster than two a second piled up unsaved, and an Undo then took back the wrong one)
                val revision = session?.pageRevisions?.value?.get(drawn.page) ?: 0
                val documentRevision = session?.revision?.value ?: 0
                scope.launch {
                    // the wait ends when the page's new picture is drawn, **or when the document itself changed** (a Discard, a reload, a new open: the counts the viewer reports start over then, so the one waited for
                    // would never come, and the copy would stay the whole limit: round 4, NIT-1 of the round 3 review)
                    if (session != null) withTimeoutOrNull(HOLD_LIMIT_MILLIS) { combine(session.pageRevisionsDrawn, session.revision) { drawnNow, now -> now != documentRevision || (drawnNow[drawn.page] ?: 0) >= revision }.first { it } } else delay(HOLD_LIMIT_MILLIS)
                    withContext(Dispatchers.Main.immediate) { // Compose state is written on the main thread
                        pending.remove(drawn)
                        drawVersion++
                    }
                }
            }
        }
    }

    /**
     * Returns when every stroke and every erase handed to the queue so far is in the document (applied and journaled, or failed). The queue is in order, so a marker put at its end is reached
     * after them. Registered with the session ([DocumentSession.registerEditDrain]), which asks before an Undo, a Redo and a Save.
     */
    suspend fun drain() {
        val reached = kotlinx.coroutines.CompletableDeferred<Unit>()
        saving.trySend { reached.complete(Unit) }
        reached.await()
    }

    private fun erase(page: Int, x: Float, y: Float, reach: Float) {
        sessionOf()?.registerEditDrain(this) { drain() }
        saving.trySend {
            val session = sessionOf() ?: error("No document is open")
            val hit = inkAt(session, page, x, y, reach)
            if (hit != null) {
                session.deleteAnnotation(hit) // the session tells the viewer which page changed
            }
        }
    }

    /** The topmost ink annotation within [reach] points of ([x], [y]): the engine tests the point itself, so a ring of points around it widens the touch to a fingertip. */
    private suspend fun inkAt(session: DocumentSession, page: Int, x: Float, y: Float, reach: Float): AnnotationId? {
        fun ink(list: List<com.tworabbitssoftware.foldmark.core.model.AnnotationInfo>) = list.firstOrNull { it.kind == AnnotationKind.Ink }?.id
        ink(session.annotationsAt(page, x, y))?.let { return it }
        val inner = max(reach - 4f, 0f) // the engine already allows 4 points
        if (inner <= 0f) return null
        for (i in 0 until RING) {
            val angle = 2.0 * Math.PI * i / RING
            ink(session.annotationsAt(page, x + (inner * Math.cos(angle)).toFloat(), y + (inner * Math.sin(angle)).toFloat()))?.let { return it }
        }
        return null
    }

    // ------------------------------------------------------------------------------------------------------------ drawing

    override fun draw(scope: DrawScope, page: Int, space: PageSpace) {
        drawVersion // read: a change of what is drawn redraws the page
        pointsPerDp[page] = scope.density / space.scaleX
        for (stroke in pending) if (stroke.page == page) paint(scope, space, stroke.points, stroke.colorArgb, stroke.widthPt, stroke.opacity)
        val l = live ?: return
        if (l.builder.page != page) return
        val points = l.builder.points
        val width = PressureWidth.widthPt(l.style.thicknessPt, points, followsPressure = l.tool == ToolKind.Pen)
        paint(scope, space, points, l.style.colorArgb, width, l.style.opacity)
        paintProbe?.invoke(points.size, SystemClock.uptimeMillis())
    }

    private fun paint(scope: DrawScope, space: PageSpace, points: List<InkPoint>, colorArgb: Int, widthPt: Float, opacity: Float) {
        if (points.isEmpty()) return
        val color = Color(colorArgb).copy(alpha = opacity)
        val widthPx = widthPt * space.scaleX
        val first = space.toPixels(points[0].x, points[0].y)
        if (points.size == 1 || points.all { it.x == points[0].x && it.y == points[0].y }) {
            // F-20: the stroke is about to become page content, so it is drawn in the page colours (it does not change colour when it is committed)
            scope.drawCircle(color, radius = widthPx / 2f, center = first, colorFilter = space.pageFilter)
            return
        }
        scope.drawPath(smoothPath(points, space), color, style = Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round), colorFilter = space.pageFilter)
    }

    /** One path through the points, smoothed with quadratic curves through the middles of the segments, so a drawn line has no corners at the samples. One path, so a translucent stroke does not darken where it crosses itself. */
    private fun smoothPath(points: List<InkPoint>, space: PageSpace): Path {
        val path = Path()
        val first = space.toPixels(points[0].x, points[0].y)
        path.moveTo(first.x, first.y)
        if (points.size == 2) {
            val p = space.toPixels(points[1].x, points[1].y)
            path.lineTo(p.x, p.y)
            return path
        }
        for (i in 1 until points.size - 1) {
            val a = space.toPixels(points[i].x, points[i].y)
            val b = space.toPixels(points[i + 1].x, points[i + 1].y)
            path.quadraticTo(a.x, a.y, (a.x + b.x) / 2f, (a.y + b.y) / 2f)
        }
        val last = space.toPixels(points.last().x, points.last().y)
        path.lineTo(last.x, last.y)
        return path
    }

    private companion object {
        /** The longest a saved stroke stays painted here while it waits for the page's own picture (a page the viewer is not drawing never says it is done). */
        const val HOLD_LIMIT_MILLIS = 2_000L

        /** The eraser's reach: about a fingertip's radius. */
        const val ERASER_REACH_DP = 14f

        /** Never less than this many points (a very zoomed page still has an eraser a few points wide). */
        const val MIN_REACH_PT = 2f

        /** Before a page is drawn once nothing is known of its zoom: half a point per dp, the viewer's fit-width on a phone. */
        const val DEFAULT_POINTS_PER_DP = 0.5f

        /** The points on the ring around a touch that are asked to the engine. */
        const val RING = 8
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import java.util.concurrent.ConcurrentHashMap

/**
 * What the viewer keeps for one window across Activity rebuilds (a fold, a rotation): the picture cache, and what the person has already dealt with, so that
 * a rebuilt screen does not bring it back. It goes with the document (the state is released when the document closes).
 */
class ViewerState(val cache: PictureCache) {
    /** How many touches on a page were not offered to the page overlay because the page's size was not known at all yet (neither in the viewer's table nor in the session). A diagnostic; a test asserts it stays 0. */
    @Volatile var touchesWithoutPageSize: Int = 0
    /** The repaired file's notice was closed with OK. */
    var repairedNoticeClosed by mutableStateOf(false)

    /** The read-only note was closed with OK. */
    var readOnlyNoteClosed by mutableStateOf(false)

    /** The document (its id) whose Office notice was put on screen (F-98: once for each file). Kept here so a fold or a rotation, which rebuilds the Activity, still shows it until it is closed. */
    var officeNoticeFor by mutableStateOf<String?>(null)

    /** The Office notice of [officeNoticeFor] was closed with OK. */
    var officeNoticeClosed by mutableStateOf(false)

    /**
     * F-20 "Page colours" **as shown for this document**: the setting, with Night shown as Dim for a picture file or a comic archive ([com.tworabbitssoftware.foldmark.core.model.PageColors.shownFor]). The app sets it;
     * the pages, the ink stroke being drawn and the form editor read it. Display only.
     */
    var pageColors by mutableStateOf(com.tworabbitssoftware.foldmark.core.model.PageColors.Normal)

    /** The first picture of the document was drawn (or its first page failed): the card of a large file that is still loading is shown only until then, once. */
    var firstPictureDone by mutableStateOf(false)

    /** The top bar (and, in a window that has one, the bars) is shown. A tap on a page turns it off and on; the page pill stays either way (F-12). */
    var barsShown by mutableStateOf(true)

    /**
     * The same, in a window of **compact height** (06): there the bars are off while reading (only the page indicator stays) and a tap on the page shows them, so this one starts
     * false. The two are kept apart, so turning a phone sideways and back does not lose what the person chose in either.
     */
    var barsShownInCompactHeight by mutableStateOf(false)

    /** Are the bars shown in a window of this class? */
    fun barsVisible(window: WindowClass): Boolean = if (window.barsHiddenWhileReading) barsShownInCompactHeight else barsShown

    /** A tap on a page: the bars of a window of this class go off, or come back. */
    fun toggleBars(window: WindowClass) {
        if (window.barsHiddenWhileReading) barsShownInCompactHeight = !barsShownInCompactHeight else barsShown = !barsShown
    }

    /** The selected word (S-03 highlight): kept with the window, so a fold or a rotation (the Activity is rebuilt) does not lose it (06, the continuity checklist). */
    var selection by mutableStateOf<com.tworabbitssoftware.foldmark.engine.api.TextRange?>(null)

    /** The Document menu (SH-04) is open: kept with the window, so it stays open through a fold (06). */
    var menuOpen by mutableStateOf(false)

    /** "Marks on this page" (F-43, cycle marks-in-reading) is open for this page, or null: set by the page's accessibility action and by Menu or Shift+F10. */
    var marksListPage by mutableStateOf<Int?>(null)

    /**
     * Where a point of a page is in the page area, in pixels of that area (null while the page is not shown or the viewer is not on the screen). Set by the page list; **it reads the list's layout, so a
     * caller inside a composition is asked again when the page moves.** The selection's menu uses it to keep clear of the handles' knobs (the operator's intermittent handle report, 2026-11-22).
     */
    var pointInViewer: ((page: Int, xPt: Float, yPt: Float) -> androidx.compose.ui.geometry.Offset?)? by mutableStateOf(null)

    /**
     * The reading place as the page list has it on the screen now, or null while there is no list or the stored place is not yet put back. It reads the list's layout, so what asks is asked again when the page
     * moves. Asked through [placeShown].
     */
    var placeOnScreen: (() -> Place?)? by mutableStateOf(null)

    /**
     * **Where the reader is, for what is shown or asked of "this page"** (the scrubber's handle, the page number, Go to page's "You are on", Contents' current entry, "Marks on this page"): what is on the
     * screen, and [stored] while that cannot be told. The stored place is not written when only the page area changes height ("Reading place": the old scroll position seen through a new window is not where
     * the reader is), so what was drawn from it stood off, or named the page before, until the next scroll (K17).
     */
    fun placeShown(stored: Place): Place = placeOnScreen?.invoke() ?: stored

    /** Where the page list's box starts in the window's root, in pixels (set by the page list; a state, so what reads [pointInRoot] is asked again when the list moves: a notice above the pages, a fold). */
    var listOriginInRoot by mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)

    /**
     * Where a point of a page is in the window's root, in pixels, or null while the page is not shown: [pointInViewer] in the list's own box plus where that box starts. A caller that works in the
     * page area's own pixels (the selection's card) subtracts the area's origin, so a notice above the pages or a fold that moves the list is counted (the architect's open question, round 3).
     */
    fun pointInRoot(page: Int, xPt: Float, yPt: Float): androidx.compose.ui.geometry.Offset? = pointInViewer?.invoke(page, xPt, yPt)?.plus(listOriginInRoot)

    /** The fold that separates the page area now, in the area's own pixels (the larger side is the page pane), or null: the selection's card stays inside the page pane (06 rule 1). Set by the viewer. */
    var foldSplit by mutableStateOf<FoldSplit?>(null)

    /** What the viewer's root needs of the page list to take a claimed touch before a floating control can (see `claimOverlayTouches`). */
    internal val overlayTouch = OverlayTouchHost()

    /** A drawing or marking stroke is in progress (a gesture that takes drags is going): what stands above the pages does not change the page area's layout until it ends (spec 04 "Reading place"). */
    val strokeInProgress: Boolean get() = overlayTouch.stroke.on

    /**
     * How tall the stack at the bottom of the page area is, in pixels, as it is drawn now: the page pill, the jump-back chip and the link notice above it, their margin and the system bar under them;
     * 0 while none is drawn. What else stands at the bottom centre (annotate mode's notice) stands above it, whatever is in it (WO-24, MIN-1: a fixed pill height put the notice on the chip).
     */
    var bottomStackPx: Int by mutableIntStateOf(0)

    /**
     * How tall what has the bottom centre for itself is, in pixels (annotate mode's card of a selected mark; 0 when none stands there). The page pill stays under it, as it always did, but the jump-back chip and the
     * link notice, whose touch targets would be half under the card, make the stack stand above it (WO-24, MIN-1: the card lay on the chip's lower 17 dp).
     */
    var bottomReservePx: Int by mutableIntStateOf(0)

    /** How wide the page scrubber's column at the end edge is, in pixels; 0 while no scrubber stands there. With S-04 open the selection's card keeps it clear (K6: on a short window it lay on the scrubber's handle). */
    var scrubberColumnPx: Int by mutableIntStateOf(0)

    /**
     * Where the top edge of the form bar (with its tick button, its message or its choice list) is in the window, in pixels; infinity when none stands there (WO-24 phase B). The pill's stack stands above it, so the
     * bar never lies on the pill or the "Back to page N" chip: [pillStackLiftPx] is how far the stack has to go up.
     */
    var bottomBarTopPx: Float by androidx.compose.runtime.mutableFloatStateOf(Float.POSITIVE_INFINITY)

    /** Where the top edge of S-04's bottom bar is in the window, in pixels; infinity when none stands there. The bar covers the page pill's place, so the "Back to page N" chip stands above it, without the pill. */
    var resultsBarTopPx: Float by androidx.compose.runtime.mutableFloatStateOf(Float.POSITIVE_INFINITY)

    /**
     * One of S-04's panels (the recent searches, "No results", no searchable text, a search that stopped) or its list of results lies over the whole page area. Nothing of the viewer floats there then (the page
     * pill, "Back to page N", a notice, the scrubber), and the page list leaves the accessibility tree: nobody can see them, and a screen reader must not land on them.
     */
    var underSearchPanel: Boolean by androidx.compose.runtime.mutableStateOf(false)

    /**
     * The selection's card (SH-07) has come down over the page pill (it may use the pill's room when a handle takes every docked place). The pill stays where it is, but a screen reader must not land on it:
     * what is left of it beside or under the card is a touch target a few dp high.
     */
    var pillUnderCard: Boolean by androidx.compose.runtime.mutableStateOf(false)

    /** How tall that bar stack is, in pixels (0 when none): the field being filled in is centred in what it leaves, and the page list has this much more room at its end, so the last field can come out from under it. */
    var bottomBarCoverPx: Float by androidx.compose.runtime.mutableFloatStateOf(0f)

    /**
     * **A switch for a test, off in the app** (WO-24 phase B fix round, MIN-1): while it is on, the forms and the viewer keep [settleLog] and a [scrollDebug] reading and write `FOLDMARK-FORMS` lines, which name the
     * fields of the document. The app never turns it on, so no text of a document reaches a log and none of those strings is built; only an instrumented test sets it.
     */
    @Volatile var diagnostics: Boolean = false

    /** How often the viewer's composables are composed (a guard test reads it); debug and phoneTest builds only, the release build's R8 removes the calls. */
    val recompositions = RecompositionProbe()

    /** What the page list says about its scroll now, for a log line of a test: set by the viewer only while [diagnostics] is on. */
    var scrollDebug: (() -> String)? = null

    /** The last lines of what the forms did to bring a field clear of their bar, for a test to print: kept only while [diagnostics] is on. */
    var settleLog: String = ""
        private set

    /** Adds a line to [settleLog] and to the log; [text] is built only while [diagnostics] is on. */
    fun note(text: () -> String) {
        if (!diagnostics) return
        val line = text()
        settleLog = (settleLog + " | " + line).takeLast(900)
        android.util.Log.i("FOLDMARK-FORMS", line)
    }

    /**
     * The bar stack's own layout (set by the forms): its top edge is read from it WHEN IT IS NEEDED ([barTopNow]), because the logs of WO-24 phase B round 3 showed [bottomBarTopPx], which only changes when the
     * layout callback runs, standing at the place of the bar before the keyboard came (y=2298) while the bar was at y=1415.
     */
    var barCoordinates: androidx.compose.ui.layout.LayoutCoordinates? = null

    /** Where the top edge of the bar stack is in the window now, in pixels; infinity when none stands there. */
    fun barTopNow(): Float = barCoordinates?.takeIf { it.isAttached && it.size.height > 0 }?.positionInRoot()?.y ?: Float.POSITIVE_INFINITY

    /**
     * True while a text field of a form is being typed into (WO-24 phase B): the keyboard, the editor and the form bar have the bottom of the screen, as the Highlight button has it while a word is selected, so the
     * page pill, the jump-back chip **and the link notice above it (they are one stack)** are not drawn. At 200% text on a phone the page area that is left above the keyboard is 300 px high (the hint alone is 700), and the pill's stack, put above the bar, lay on the editor.
     */
    var formsEditing: Boolean by mutableStateOf(false)

    private val columns = ConcurrentHashMap<Int, List<ColumnBox>>()

    /** The columns found on page [index] (from 0) while it is on screen, or empty when its text is not loaded or it has no clear columns. Read by the double tap. */
    fun columnsOf(index: Int): List<ColumnBox> = columns[index] ?: emptyList()

    internal fun setColumns(index: Int, found: List<ColumnBox>) {
        if (found.isEmpty()) columns.remove(index) else columns[index] = found
    }

    /** One re-layout of a flowing document at a time (see the page list's effect), and the jumps that wait for it. */
    internal val relayout = RelayoutGate()

    internal val relayoutLock: kotlinx.coroutines.sync.Mutex get() = relayout.lock

    /** The jump-back control's steps (F-12): kept with the window, so a fold or a rotation does not lose them. */
    val jumps = JumpHistory()

    /** The step back of the jump-back control: waits for a running re-layout (F-98, cycle 66). */
    val jumpBack = JumpBack(jumps, relayout)

    private val backScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)

    /**
     * Brings a rectangle of [page] (zero-based; [left], [top], [right], [bottom] in PDF points from the page's top-left corner as shown) to the centre of the window, at the zoom the
     * reader has now (F-30: the first match is centred), and records a jump-back step when it goes to another page, as a jump from Contents does ("Back to page 3"). **Added in WO-15
     * for the search (WO-16).** It asks the session for the page's size (remembered after the first time), so it can throw what [DocumentSession.pageSize] throws when the
     * document is closed or the engine cannot answer; the caller leaves the reader where they are then.
     */
    suspend fun centerOn(session: DocumentSession, page: Int, left: Float, top: Float, right: Float, bottom: Float) {
        val size = session.pageSize(page)
        val here = session.place.value
        val place = Place(
            page = page,
            centerX = (((left + right) / 2f) / size.widthPt).coerceIn(0f, 1f),
            centerY = (((top + bottom) / 2f) / size.heightPt).coerceIn(0f, 1f),
            zoom = here.zoom,
        )
        // the jump history and the request are the screen's state: written on the main thread, whoever calls
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            jumps.recordJump(here, page)
            navigator.toPlaceCentred(place)
        }
    }

    /**
     * Brings a rectangle of [page] into the middle of the page area at the zoom the reader has now, **without a jump-back step** (WO-21: the form bar's Next goes from field to field, also across pages, and
     * the keyboard must never cover the field being filled in; a step "Back to page 3" for each would be noise). The page area is what the viewer has now, so with the keyboard up (the area made smaller by
     * it) the field is brought to the middle of the part that is left. It asks the session for the page's size, like [centerOn].
     */
    suspend fun revealRect(session: DocumentSession, page: Int, left: Float, top: Float, right: Float, bottom: Float) {
        val size = session.pageSize(page)
        val here = session.place.value
        val place = Place(
            page = page,
            centerX = (((left + right) / 2f) / size.widthPt).coerceIn(0f, 1f),
            centerY = (((top + bottom) / 2f) / size.heightPt).coerceIn(0f, 1f),
            zoom = here.zoom,
        )
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { navigator.toPlaceCentred(place) }
    }

    /** What the page list is asked to do (go to a page or to a place). One per window, so the app's own handlers (the mouse's back button) can ask it too. */
    internal val navigator = PageNavigator()

    /** Moves the page list by [px] pixels (positive: the pages go up): the forms bring the field they are on clear of their bar with it (WO-24 phase B). */
    fun scrollByPx(px: Float) = navigator.scrollBy(px)

    private val mouseBack = MouseBackSwallow()

    /**
     * The mouse's back button was pressed (F-12, 07): while a jump can be undone it acts as the jump-back control. Returns true when it did (the press is then taken);
     * false when there is nothing to undo, and the button stays system Back.
     *
     * **Why a press and not the Back key:** Android also makes a Back key out of the button, but an app that handles Back through the system's back callback never
     * sees that key in its views, and the key has no mouse in it by the time the callback runs. The press itself (a pointer event with the back button down) is the one
     * thing that tells a mouse's button from the phone's Back, so it is taken here and [swallowsBack] makes the Back that follows it do nothing.
     */
    fun mouseBackPressed(): Boolean {
        if (!jumpBack.step(backScope, requireVisible = true) { navigator.toPlace(it) }) return false
        mouseBack.pressed()
        return true
    }

    /** The mouse's back button was let go: the Back that Android makes from it comes now, and only now (see [MouseBackSwallow]). */
    fun mouseBackReleased() = mouseBack.released()

    /** True while the Back Android makes from a mouse's back button, which has just acted as the jump-back control, is on its way: it must not also close the document. */
    fun swallowsBack(): Boolean = mouseBack.swallows()

    /** SH-01 Contents is open (a sheet or a side panel): kept with the window, so a fold turns the sheet into the panel and back (06) without closing it. */
    var contentsOpen by mutableStateOf(false)

    /** The entries of the contents the reader folded (their paths), kept across a fold or a rotation. */
    val contentsCollapsed = mutableStateSetOf<String>()

    /**
     * Reads "Ask before opening web links" (S-06, on by default) at the moment a link is tapped, so the switch takes effect at once and the stored setting is the only copy. The app
     * sets it to read its stored setting; until then it says "ask". While it is on a web link asks (D-06) before it opens; mail and phone links always ask.
     */
    var askBeforeOpeningWebLinks: () -> Boolean = { true }

    /** The link D-06 is asking about, or null. */
    var pendingLink by mutableStateOf<PendingLink?>(null)

    /** The short note a link raised ("This link type is not supported for your safety"), or null. */
    var linkNotice by mutableStateOf<LinkNotice?>(null)

    /** The keep line was closed for this document (F-71, cycle keep-a-copy); it is back when the document is opened again. */
    var keepLineClosed by mutableStateOf(false)

    /** The message after a copy was saved ("Saved to Downloads as *name*"), or null. It goes by itself ([SavedCopyMessage]). */
    var savedMessage by mutableStateOf<String?>(null)

    /**
     * What opens a link in another app. Null means the real thing ([openLinkInAnotherApp]); a test sets its own, so that it can see what would have been opened
     * without a browser coming up. It returns false when nothing could take the link.
     */
    var linkOpener: ((uri: String, kind: com.tworabbitssoftware.foldmark.engine.api.LinkKind) -> Boolean)? = null
}

/** The process-level holder of [ViewerState], keyed per window like the document sessions. */
class ViewerStates {
    private val states = ConcurrentHashMap<String, ViewerState>()

    fun getOrCreate(windowKey: String, screenWidthPx: Int, screenHeightPx: Int): ViewerState =
        states.computeIfAbsent(windowKey) { ViewerState(PictureCache(PictureCache.budgetBytes(screenWidthPx, screenHeightPx))) }
            .also { state -> pendingMessages.remove(windowKey)?.let { state.savedMessage = it } }

    /** Messages said before the state of the window they are for exists (a copy was saved and the copy is opening in its place): shown as soon as it does. */
    private val pendingMessages = ConcurrentHashMap<String, String>()

    /** Says [text] on the screen of [windowKey] ("Saved to Downloads as *name*"); kept until that window's state exists when it does not yet. */
    fun say(windowKey: String, text: String) {
        val state = states[windowKey]
        if (state != null) state.savedMessage = text else pendingMessages[windowKey] = text
    }

    fun peek(windowKey: String): ViewerState? = states[windowKey]

    /** Forgets the viewer state of [windowKey] (its cache is released). */
    fun release(windowKey: String) {
        states.remove(windowKey)?.cache?.trimMemory()
    }

    /** Drops every picture cache (`TRIM_MEMORY_UI_HIDDEN`). Must run on the main thread, where the caches live. */
    fun trimAll() {
        for (state in states.values) state.cache.trimMemory()
    }
}

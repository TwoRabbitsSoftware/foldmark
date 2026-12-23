// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRow
import com.tworabbitssoftware.foldmark.core.model.TextSize
import com.tworabbitssoftware.foldmark.core.model.LayoutSpec
import com.tworabbitssoftware.foldmark.core.model.DocumentKind
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.OPENING_PICTURE_WIDTH_PX
import com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.EngineDiedException
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.LinkTarget
import com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController
import com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool
import com.tworabbitssoftware.foldmark.ui.design.LocalRefreshInput
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.clearOfSystemBars
import com.tworabbitssoftware.foldmark.ui.design.pageAreaInsets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.runtime.produceState
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import androidx.compose.foundation.gestures.scrollBy
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** The page count of a session state that shows pages, 0 otherwise. */
private fun pages(state: SessionState): Int = when (state) {
    is SessionState.Open -> state.pageCount
    is SessionState.Reloading -> state.pageCount
    else -> 0
}

/** A point on a page, in PDF points from the page's top-left corner as shown: where a touch of the list is on the pages (it can lie outside the page when a drag leaves it). */
internal class OverlayPoint(val page: Int, val x: Float, val y: Float)

/** A request to move the page list: to the top of [page], or to a stored [place] (the jump-back control). Carried out by the page list, which knows the layout. */
internal class NavRequest(val id: Long, val page: Int, val place: Place?, val pan: Boolean = false)

/** What the screen asks of the page list: go to a page, go to a place. */
internal class PageNavigator {
    var request by mutableStateOf<NavRequest?>(null)
    private var nextId = 1L

    /** The id of the last request the page list has taken up: one request is carried out once, also when the page list leaves the composition and comes back. */
    var handled = 0L

    fun toPage(page: Int) {
        request = NavRequest(nextId++, page, null)
    }

    fun toPlace(place: Place) {
        request = NavRequest(nextId++, place.page, place)
    }

    /** Like [toPlace], and the page is also moved sideways so that [place]'s horizontal middle is in the middle of the window (a zoomed page: the match must be seen, WO-15). */
    fun toPlaceCentred(place: Place) {
        request = NavRequest(nextId++, place.page, place, pan = true)
    }

    /** A move of the page list by [px] pixels (positive: the pages go up, the reader goes on), asked by the forms to bring a field clear of their bar (WO-24 phase B). */
    class ScrollByRequest(val id: Long, val px: Float)

    var scrollByRequest by mutableStateOf<ScrollByRequest?>(null)
    var scrollByHandled = 0L

    fun scrollBy(px: Float) {
        scrollByRequest = ScrollByRequest(nextId++, px)
    }

    /** F-24: what the page list does for one volume key press (set while it is composed); null while there is no page list. */
    var stepper: ((forward: Boolean) -> Unit)? = null

    /** One press of a volume key: the next screen ([forward]) or the previous one. Nothing while there is no page list. */
    fun step(forward: Boolean) {
        stepper?.invoke(forward)
    }
}

/** Test tags, so the instrumented tests can find the parts of the viewer. */
object ViewerTags {
    const val LIST = "page-list"
    const val RELOADING = "reloading"
    const val HIGHLIGHT = "highlight-button"
    const val HIGHLIGHT_FAILED = "highlight-failed"
    const val READ_ONLY = "read-only-note"
    fun page(index: Int) = "page-$index"

    /** The placeholder of a page that cannot be drawn, and its Try again button ([index] counts from 0). */
    fun pageFailed(index: Int) = "page-failed-$index"
    fun tryAgain(index: Int) = "try-again-$index"
}

/**
 * The viewer: continuous vertical pages, each drawn in 512-pixel tiles, with **zoom** (F-11): pinch around the fingers, double tap into the page and
 * again to go back, the Zoom row of the Document menu, and Ctrl+= / Ctrl+- / Ctrl+0. The zoom is a fraction of fit width ([ZoomMath]); it is kept in the
 * session's place, so a fold, a resize or Android closing the app keeps it. While a pinch is on, the picture is scaled; **when the fingers lift the pages
 * are laid out and drawn at the new zoom, and sharp tiles replace the scaled picture** (NFR-07).
 *
 * The content starts below the status bar and the title bar when they cover the window's top (edge to edge), and may scroll under them.
 *
 * While the engine process restarts, the pages stay on screen (their tiles are cached) and "Reloading document" is shown.
 *
 * With a [highlightTool], a long press on a word selects it (shown in blue) and a Highlight button appears; a tap on a page clears the selection.
 * There are no drag handles: selecting more than one word is M3.
 *
 * The Document menu (SH-04) draws [menuRows], the rows other modules contribute, in the fixed order of 04, hides a row nobody contributed, and draws the
 * Zoom row itself.
 */
@Composable
fun ViewerScreen(
    session: DocumentSession,
    state: ViewerState,
    modifier: Modifier = Modifier,
    highlightTool: HighlightTool? = null,
    menuRows: List<DocumentMenuRow> = emptyList(),
    /** What Cancel does on the card of a large file that is still loading (it closes the document). Null: Cancel does nothing. */
    onCancelLoading: (() -> Unit)? = null,
    /**
     * False while something above the pages is still to appear (the app's open has not finished its last steps: the save status line is not known yet): the reader's
     * place is not put back until it is true, and then until the viewer's top and height have stopped moving. So nothing that settles late moves the reader
     * (the reviewer's MIN-1, WO-7 round 3; spec 04, the reading-place rule). A screen with nothing above the viewer leaves it true.
     */
    aboveSettled: Boolean = true,
    /** The zoom of this screen; the app passes its own when the Document menu button is drawn in the top bar ([showMenuButton] false), which needs it. */
    zoom: ZoomState = remember(session) { ZoomState() },
    /** False when the app draws the Document menu button in the top bar. */
    showMenuButton: Boolean = true,
    /**
     * What other modules draw on the pages and take touches on (the page overlay, [PageOverlay]): search marks, the selection and ink. Assembled in `:app`; the viewer draws them in the order of
     * their [OverlayLayer] and offers each new touch to them in the fixed input order. Empty: the viewer alone.
     */
    overlays: List<PageOverlay> = emptyList(),
    /** Annotate mode (S-03, WO-18): when given, the viewer adds annotate mode's own page overlay (the markup tools' drag, selecting and editing an annotation) to [overlays]. Null: no annotate mode. */
    annotate: AnnotateController? = null,
    /** The text size of a flowing file (F-98): the Text size row of the Document menu, and the `em` the document is laid out at. Null: the default size and no row. */
    textSize: TextSizeSetting? = null,
    /** "Page colours" (F-20): the Document menu's row. Null: no row (the pages are drawn in [ViewerState.pageColors] either way). */
    pageColors: PageColorsSetting? = null,
    /** Which Office files showed their notice already (F-98); null: no notice. */
    officeNotices: OfficeNoticeMemory? = null,
    /** The keep line (F-71, cycle keep-a-copy): for a file without lasting access, "From *source* · Save a copy" under the top bar while the bars show. Null: none. */
    keepLine: KeepLine? = null,
    /**
     * F-24 ("Volume keys turn pages", 0.9.3): true while something of the app's own lies over the pages, which the viewer cannot see: the search bar (S-04), annotate mode (S-03), a text selection (SH-07) or a mark (SH-06) selected,
     * the form's pick list. Read at each press. The default says nothing is.
     */
    volumeKeysBlocked: () -> Boolean = { false },
    /** F-21: the bookmarks of this document (the menu's row, Ctrl+D, the live region that announces a change). Null: none (a flowing file has no bookmarks yet). */
    bookmarks: BookmarkController? = null,
) {
    val navigator = state.navigator
    state.recompositions.hit("ViewerScreen")
    val placeState = session.place.collectAsStateWithLifecycle()
    val contentsPage by remember(placeState, state) { androidx.compose.runtime.derivedStateOf { state.placeShown(placeState.value).page } }
    // SH-01 Contents: a side panel beside the page on a Medium or Expanded window that is also tall enough, a sheet over the page otherwise (06, the compact-height
    // rule). The panel narrows the page area, so the reading-place rules keep the reader where they were; a jump from the panel leaves it open.
    val sidePanel = rememberSidePanel()
    val pagesNow = when (val s = session.state.collectAsStateWithLifecycle().value) { is SessionState.Open -> s.pageCount; is SessionState.Reloading -> s.pageCount; else -> 0 }
    // **A jump made while a re-layout runs waits for it** (F-98, cycle 65): it is then made in the new layout, and its jump-back step is the new layout's place
    val jumpScope = rememberCoroutineScope()
    val refreshInput = LocalRefreshInput.current
    val jump: (JumpTarget) -> Unit = { target ->
        refreshInput() // a jump asked in a window of its own (the Go to page or Contents sheet, the keyboard) is an input the app's window never sees (NFR-14)
        state.relayout.whenLaidOut(
            jumpScope, target, pagesNow = { session.pageCountNow() },
            exactPage = { t ->
                when (t) {
                    is JumpTarget.Entry -> session.outline().let { ContentsLogic.pageOfPath(it.entries, t.path) }
                    is JumpTarget.Link -> t.destination?.let { session.resolveLink(it) }
                    else -> null
                }
            },
        ) { page ->
            state.jumps.recordJump(session.place.value, page)
            navigator.toPage(page)
        }
    }
    // the scrubber's drag is not a jump (no step), but it waits in the same way
    val scrub: (Int) -> Unit = { page ->
        state.relayout.whenLaidOut(jumpScope, JumpTarget.Share(page), pagesNow = { session.pageCountNow() }, exactPage = { null }) { landed -> navigator.toPage(landed) }
    }
    // (Back closes the side panel first, 04 SH-01: the app's Back handler does it, which knows [ContentsLayout.isSidePanel]; the sheet is a window of its own and closes itself.)
    // A fold that separates the window (book or tabletop posture, 06 rule 1): the page is in the larger pane and Contents, when open, in the other; nothing is drawn on the hinge
    val reported = rememberReportedFold()
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var area by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val split = reported?.let { f ->
        val extent = if (f.vertical) area.width else area.height
        val from = if (f.vertical) origin.x else origin.y
        FoldSplits.of(f.vertical, extent.toFloat(), (if (f.vertical) f.left else f.top) - from, (if (f.vertical) f.right else f.bottom) - from)
    }
    SideEffect { if (state.foldSplit != split) state.foldSplit = split }
    DisposableEffect(state) { onDispose { state.foldSplit = null } }
    Box(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow(); area = it.size }) {
        if (split == null) {
            Row(Modifier.fillMaxSize()) {
                if (state.contentsOpen && sidePanel) {
                    ContentsSidePanel(session, state, contentsPage, onJump = jump, onClose = { state.contentsOpen = false }, bookmarks = bookmarks, pageCount = pagesNow)
                }
                ViewerBody(
                    session, state, Modifier.weight(1f).fillMaxHeight(), highlightTool, menuRows, onCancelLoading, aboveSettled, zoom, showMenuButton,
                    navigator = navigator, contentsAsSheet = !sidePanel, pageCountNow = pagesNow, onJump = jump, onScrub = scrub, overlays = overlays, annotate = annotate, textSize = textSize, pageColors = pageColors, officeNotices = officeNotices, keepLine = keepLine, bookmarks = bookmarks, volumeKeysBlocked = volumeKeysBlocked,
                )
            }
        } else {
            FoldPanes(
                split,
                page = {
                    ViewerBody(
                        session, state, Modifier.fillMaxSize(), highlightTool, menuRows, onCancelLoading, aboveSettled, zoom, showMenuButton,
                        navigator = navigator, contentsAsSheet = false, pageCountNow = pagesNow, onJump = jump, onScrub = scrub, overlays = overlays, annotate = annotate, textSize = textSize, pageColors = pageColors, officeNotices = officeNotices, keepLine = keepLine, bookmarks = bookmarks, volumeKeysBlocked = volumeKeysBlocked,
                    )
                },
                other = {
                    if (state.contentsOpen) {
                        ContentsSidePanel(
                            session, state, contentsPage, onJump = jump, onClose = { state.contentsOpen = false }, bookmarks = bookmarks, pageCount = pagesNow,
                            modifier = if (split.vertical) Modifier.width(with(LocalDensity.current) { split.otherLength.toDp() }) else Modifier,
                        )
                    }
                },
            )
        }
    }
}

/** The two panes of a [FoldSplit]: [page] in the page pane and [other] in the other one, with the hinge between them left empty. */
@Composable
private fun FoldPanes(split: FoldSplit, page: @Composable () -> Unit, other: @Composable () -> Unit) {
    val density = LocalDensity.current
    fun dp(px: Float) = with(density) { px.toDp() }
    Box(Modifier.fillMaxSize()) {
        Box(
            if (split.vertical) Modifier.fillMaxSize().padding(start = dp(split.pageStart), end = dp(split.extent - split.pageEnd))
            else Modifier.fillMaxSize().padding(top = dp(split.pageStart), bottom = dp(split.extent - split.pageEnd)),
        ) { page() }
        Box(
            if (split.vertical) Modifier.fillMaxSize().padding(start = dp(split.otherStart), end = dp(split.extent - split.otherEnd))
            else Modifier.fillMaxSize().padding(top = dp(split.otherStart), bottom = dp(split.extent - split.otherEnd)),
        ) { other() }
    }
}

@Composable
private fun ViewerBody(
    session: DocumentSession,
    state: ViewerState,
    modifier: Modifier,
    highlightTool: HighlightTool?,
    menuRows: List<DocumentMenuRow>,
    onCancelLoading: (() -> Unit)?,
    aboveSettled: Boolean,
    zoom: ZoomState,
    showMenuButton: Boolean,
    navigator: PageNavigator,
    contentsAsSheet: Boolean,
    pageCountNow: Int,
    onJump: (JumpTarget) -> Unit,
    onScrub: (Int) -> Unit,
    overlays: List<PageOverlay>,
    annotate: AnnotateController?,
    textSize: TextSizeSetting?,
    pageColors: PageColorsSetting?,
    officeNotices: OfficeNoticeMemory?,
    keepLine: KeepLine?,
    volumeKeysBlocked: () -> Boolean,
    bookmarks: BookmarkController?,
) {
    val sessionState by session.state.collectAsStateWithLifecycle()
    val wasRepaired by session.wasRepaired.collectAsStateWithLifecycle()
    val readOnly by session.readOnly.collectAsStateWithLifecycle() // no editing, whatever the reason
    val readOnlyReason by session.readOnlyReason.collectAsStateWithLifecycle() // the held-back note is for "the journal could not be put into this file" only, not for another file type (04, cycle 59)
    val awaitingAnswer by session.awaitingAnswer.collectAsStateWithLifecycle() // D-03 holds the earlier changes until it is answered: that is its own question, not this note
    val colors = FoldmarkTheme.colors
    // The selected word and the open Document menu are the window's (kept through a fold or a rotation, 06), not this composition's
    var selection by state::selection
    var highlightFailed by remember(session) { mutableStateOf(false) }
    var goToOpen by rememberSaveable(session) { mutableStateOf(false) } // SH-09 stays open through a turn or a fold (06)
    val goToOpenNow by rememberUpdatedState(goToOpen)
    state.recompositions.hit("ViewerBody")
    val refreshInput = LocalRefreshInput.current
    val placeState = session.place.collectAsStateWithLifecycle()
    // the place changes at every scroll frame (the point on the page): only its page number may be read while composing
    val currentPage by remember(placeState, state) { androidx.compose.runtime.derivedStateOf { state.placeShown(placeState.value).page } }
    // The jump-back control asks the stored place whether the reader has scrolled on: what the screen shows while its shape is changing must not throw the step away
    val storedPage by remember(placeState) { androidx.compose.runtime.derivedStateOf { placeState.value.page } }
    var menuOpen by state::menuOpen
    val windowClass = rememberWindowClass()
    val barsVisible = state.barsVisible(windowClass)
    var highlighting by remember(session) { mutableStateOf(false) } // one highlight at a time: a second tap must not add the same word twice
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val density = LocalDensity.current
    // annotate mode's own overlay (WO-18), added after the others: the Annotations layer is asked before the selection and the search marks whatever its place in the list
    val othersNow by rememberUpdatedState(overlays)
    // the log of annotate mode's touches (`FOLDMARK-ANNOTATE`) is written by a debuggable build only (the reviewer's NIT-1, the architect's NIT-6)
    val debuggable = LocalContext.current.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
    val annotateOverlay = remember(annotate) {
        annotate?.let { controller ->
            AnnotateOverlay(controller, scope, yieldsTo = { touch -> othersNow.any { it.layer.ordinal < OverlayLayer.Annotations.ordinal && it.claims(touch) } }, logTouches = debuggable) { density.density }
        }
    }
    val allOverlays = remember(overlays, annotateOverlay) { if (annotateOverlay == null) overlays else overlays + annotateOverlay }
    // How far the bars cover the top of the window: the content starts below them.
    var rootTopOnScreen by remember { mutableIntStateOf(0) }
    // The bars are measured once the window has been laid out; until then the padding is not known and the place is not restored (a restore with a
    // wrong padding would put the reader off by the difference once the padding settled: found by the fold test).
    // [titleBarBottomPx] is where the title bar ends on the screen (it already contains the status bar), measured from the bar itself: adding the status
    // bar's inset to the bar's height counted the status bar twice (the menu button sat one bar-height too low, WO-4 round 2, NIT-1).
    var titleBarBottomPx by remember { mutableIntStateOf(0) }
    var padReady by remember { mutableStateOf(false) }
    val activityContext = LocalContext.current
    // a finger's cancel while the Activity is being rebuilt (or is finishing) is the screen leaving under it, not a palm (OverlayGestures.kt)
    state.overlayTouch.windowLeaving = { activityOf(activityContext)?.let { it.isChangingConfigurations || it.isFinishing || it.isDestroyed } ?: false }
    // Hands a link to another app (the app never loads web content itself); when nothing can take it, a short note says so.
    fun openLink(uri: String, kind: com.tworabbitssoftware.foldmark.engine.api.LinkKind) {
        val opened = state.linkOpener?.invoke(uri, kind) ?: openLinkInAnotherApp(activityContext, uri, kind)
        if (!opened) state.linkNotice = LinkNotice.NoApp
    }
    val viewerDescription = stringResource(R.string.viewer_root_description)
    // The status bar's height as the window itself reports it, read here and at every layout (narrow-360, finding G): Compose's own insets reach a window that is new (a file opened, a turn of the phone)
    // only after its first frame, and say 0 until then, so that first frame drew the notices under the status bar, their words across the clock (a test that holds the screen's clock kept that frame on the
    // screen, which is how it was seen). The window's own insets are there from the first frame: they count while Compose's say 0, read fresh each time (round 2, NIT-1: a remembered value would keep a
    // notice one bar too low once the status bar went). [windowStatusBarTop] is set at every layout only so that a change of it composes this again.
    val hostView = androidx.compose.ui.platform.LocalView.current
    var windowStatusBarTop by remember { mutableIntStateOf(0) }
    val statusBarTop = WindowInsets.statusBars.getTop(density).takeIf { it > 0 } ?: windowStatusBarTop.let { _ -> statusBarTopOf(hostView) } // the state is read for the recomposition, the value fresh
    val barsBottom = if (titleBarBottomPx > 0) titleBarBottomPx else statusBarTop
    val barsPadPx = max(0, barsBottom - rootTopOnScreen)
    val barsPadDp = with(density) { barsPadPx.toDp() }
    // A notice never covers page text (spec 04, "Notices"): while one shows, the pages start below it, and every notice can be closed. One notice at a time,
    // the most serious first: the read-only note, then the repaired hint. They are kept with the window's viewer state, so a fold or a rotation (the Activity
    // is rebuilt) does not bring back a notice that was closed.
    val documentOpen = sessionState is SessionState.Open
    // **Not while a stroke is in progress** (spec 04 "Reading place", cycle 60): a notice that would come or go waits until the stroke ends, so the pages do not move under the pen
    val strokeOn = state.strokeInProgress
    val readOnlyNoteDue = documentOpen && readOnlyReason == ReadOnlyReason.HeldBack && !awaitingAnswer && !state.readOnlyNoteClosed
    val showReadOnlyNote = heldWhile(strokeOn, readOnlyNoteDue)
    val showRepairedNotice = heldWhile(strokeOn, documentOpen && !readOnlyNoteDue && wasRepaired && !state.repairedNoticeClosed) && !showReadOnlyNote
    // **The Office notice** (F-98): the first time each Office file is opened, the approximate-layout notice stands above the pages until it is closed. Whether it is due is asked of the app's memory off the main thread, once for
    // each document; the answer (shown, or never due) is kept with the window's viewer state, so a fold or a rotation neither brings it back after OK nor takes it away before.
    val format by session.format.collectAsStateWithLifecycle()
    val kind by session.kind.collectAsStateWithLifecycle()
    LaunchedEffect(documentOpen, format, session.id) {
        val memory = officeNotices ?: return@LaunchedEffect
        if (!documentOpen || !format.isOffice || state.officeNoticeFor == session.id.value) return@LaunchedEffect
        val alreadyShown = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { memory.wasShown(session.id) }.getOrDefault(false) }
        if (alreadyShown) return@LaunchedEffect
        state.officeNoticeFor = session.id.value
        state.officeNoticeClosed = false
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { memory.markShown(session.id) } }
    }
    val showOfficeNotice = documentOpen && !showReadOnlyNote && !showRepairedNotice && format.isOffice && state.officeNoticeFor == session.id.value && !state.officeNoticeClosed
    var noticeHeightPx by remember { mutableIntStateOf(0) }
    val topPadPx = barsPadPx + noticeHeightPx
    val topPadDp = with(density) { topPadPx.toDp() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // F-24: while this is in front the volume keys are offered to it (MainActivity.dispatchKeyEvent). Everything the gate asks is read at the press, from the state of that moment.
    val volumeKeys = LocalVolumeKeys.current
    if (volumeKeys != null) {
        val blockedNow by rememberUpdatedState(volumeKeysBlocked)
        val contentsSheetNow by rememberUpdatedState(contentsAsSheet)
        val target = remember(volumeKeys, session, state, navigator) {
            object : VolumeKeyTarget {
                override fun showsPlainReading(): Boolean =
                    session.state.value.let { it is SessionState.Open && it.pageCount > 0 } &&
                        !state.menuOpen && !goToOpenNow && state.selection == null && state.marksListPage == null && state.pendingLink == null &&
                        !(state.contentsOpen && contentsSheetNow) && !state.underSearchPanel && !blockedNow()

                override fun turn(forward: Boolean) {
                    navigator.step(forward)
                }
            }
        }
        DisposableEffect(volumeKeys, target) {
            volumeKeys.register(target)
            onDispose { volumeKeys.unregister(target) }
        }
    }
    // The bar is measured again whenever its own container is laid out. Compose's layout callback alone is not enough: on Android 10 the container is
    // often still 0 high when the page list is first laid out and nothing in Compose changes afterwards, so the callback never came again, the pad
    // never became ready, and the place (page, point, zoom) was never followed or restored (found with the zoom tests on the Android 10 emulator).
    fun measureBars() {
        val bottom = titleBarBottomPx(activityContext) // null: no title bar; 0: there is one that is not laid out yet
        titleBarBottomPx = bottom ?: 0
        padReady = bottom != 0
    }
    DisposableEffect(activityContext) {
        val container = titleBarContainer(activityContext)
        val stopWatching = if (container == null) ({}) else watchLayout(container, ::measureBars)
        onDispose(stopWatching)
    }
    Box(
        modifier
            .fillMaxSize()
            .background(state.pageColors.surround ?: colors.bg) // F-20: dark around the pages in Dim and Night
            .onGloballyPositioned {
                measureBars()
                windowStatusBarTop = statusBarTopOf(hostView)
                rootTopOnScreen = it.positionOnScreen().y.roundToInt()
                state.overlayTouch.rootOrigin = it.positionInRoot()
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                // Alt+Left is the jump-back control (F-12), while there is one; it is not system Back
                if (event.isAltPressed && event.key == Key.DirectionLeft) {
                    return@onPreviewKeyEvent state.jumpBack.step(scope, requireVisible = true) { navigator.toPlace(it) }
                }
                if (!event.isCtrlPressed) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.G -> if (pages(sessionState) > 0) goToOpen = true
                    // F-21: Ctrl+D bookmarks the page the page indicator shows, or removes its bookmark
                    Key.D -> {
                        val count = pages(sessionState)
                        if (bookmarks == null || count <= 0) return@onPreviewKeyEvent false
                        // a held key repeats: only the first press toggles (it would add, remove, add...)
                        if (event.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                        bookmarks.toggle(currentPage.coerceIn(0, count - 1), count)
                    }
                    Key.Equals, Key.Plus, Key.NumPadAdd -> zoom.zoomIn()
                    Key.Minus, Key.NumPadSubtract -> zoom.zoomOut()
                    Key.Zero, Key.NumPad0 -> zoom.fitWidth()
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
            .claimOverlayTouches(state.overlayTouch)
            .focusRequester(focus)
            .focusable()
            // The root takes the focus so that the Ctrl keys arrive: it must not be an unlabeled focusable element for a screen reader.
            .semantics { contentDescription = viewerDescription },
    ) {
        val pages = when (val s = sessionState) {
            is SessionState.Open -> s.pageCount
            is SessionState.Reloading -> s.pageCount
            else -> 0
        }
        val revision by session.revision.collectAsStateWithLifecycle()
        val pageRevisions by session.pageRevisions.collectAsStateWithLifecycle()
        BookmarkNoteRegion(bookmarks, Modifier.align(Alignment.BottomCenter)) // F-21: "Page 30 bookmarked", for a screen reader
        // F-21: a change that failed or was refused (the file is full) is shown too, in the window's ordinary short notice
        bookmarks?.note?.takeIf { it.visible }?.let { note ->
            val text = bookmarkNoteText(note)
            LaunchedEffect(note.serial) { if (bookmarks.claimShown(note.serial)) state.savedMessage = text }
        }
        if (pages > 0) {
            PageList(
                session, state, zoom, pages, revision, pageRevisions, selection, topPadPx, padReady, aboveSettled, { rootTopOnScreen },
                flowEm = if (kind == DocumentKind.Flowing && textSize != null) TextSize.emPt(textSize.percent, density.fontScale) else null,
                onSelect = { range ->
                    highlightFailed = false
                    selection = range
                },
                selectable = highlightTool != null && !readOnly,
                navigator = navigator,
                overlays = allOverlays,
                compactHeight = windowClass.compactHeight,
                onLink = { target ->
                    when (val decision = LinkDecisions.of(target, pages, state.askBeforeOpeningWebLinks())) {
                        is LinkDecision.Jump -> onJump(JumpTarget.Link(decision.page, decision.destination))
                        is LinkDecision.Ask -> state.pendingLink = PendingLink(decision.uri, decision.kind)
                        is LinkDecision.OpenNow -> openLink(decision.uri, com.tworabbitssoftware.foldmark.engine.api.LinkKind.Web)
                        LinkDecision.Unsupported -> state.linkNotice = LinkNotice.Unsupported
                        LinkDecision.None -> Unit
                    }
                },
                // a tap on a page clears a selection; with none, it turns the bars off and on (the page pill stays either way)
                markTap = annotate?.let { controller -> { page, x, y -> controller.readingTap(page, x, y) } },
                letGoOfMark = annotate?.let { controller -> { if (!controller.active.value) controller.deselect() } },
                onMarksAction = annotate?.takeIf { it.availability() != com.tworabbitssoftware.foldmark.feature.annotate.AnnotateAvailability.Hidden }?.let { { page -> state.marksListPage = page } },
                onPageTap = {
                    if (selection != null) {
                        highlightFailed = false
                        selection = null
                    } else {
                        state.toggleBars(windowClass)
                    }
                },
            )
            // F-43: "Marks on this page", opened by a page's accessibility action or by Menu / Shift+F10
            val marksPage = state.marksListPage
            if (annotate != null && marksPage != null) MarksOnPageDialog(annotate, marksPage, onDismiss = { state.marksListPage = null })
            if (showMenuButton) {
                DocumentMenuButton(
                    expanded = menuOpen,
                    onExpandedChange = { menuOpen = it },
                    rows = menuRows,
                    zoom = zoom,
                    textSize = textSize.takeIf { kind == DocumentKind.Flowing },
                    pageColors = pageColors,
                    // a side bar in landscape or a cutout must not cover it: the end side is kept clear
                    modifier = Modifier.align(Alignment.TopEnd).clearOfSystemBars(WindowInsetsSides.Horizontal).padding(top = topPadDp + 4.dp, end = 8.dp),
                )
            }
        }
        // The notices: below the bars, above the pages (the page list's top padding includes their height).
        Column(Modifier.align(Alignment.TopCenter).clearOfSystemBars(WindowInsetsSides.Horizontal).padding(top = barsPadDp).onSizeChanged { noticeHeightPx = it.height }) {
            if (showReadOnlyNote) ReadOnlyNote(onOk = { state.readOnlyNoteClosed = true })
            if (showRepairedNotice) RepairedNotice(onOk = { state.repairedNoticeClosed = true })
            if (showOfficeNotice) OfficeNotice(onOk = { state.officeNoticeClosed = true })
            // the keep line (F-71): one of the notices, below the others; it shows and hides with the bars (06's compact-height rule), and can be closed for this document
            // in annotate mode the top bar shows except under 480 dp tall (06 rule 6: there is no top bar there, so no line)
            val annotating by (annotate?.active ?: remember { kotlinx.coroutines.flow.MutableStateFlow(false) }).collectAsStateWithLifecycle()
            val topBarShown = if (annotating) !windowClass.compactHeight else barsVisible
            if (keepLine != null && !state.keepLineClosed && topBarShown) KeepLineBar(keepLine, onClose = { state.keepLineClosed = true })
        }
        Box(Modifier.fillMaxSize().padding(top = topPadDp)) {
            when (sessionState) {
                is SessionState.Reloading -> StatusBanner(stringResource(R.string.viewer_reloading), ViewerTags.RELOADING, showProgress = true)
                is SessionState.Opening -> StatusBanner(stringResource(R.string.viewer_opening), "opening", showProgress = true)
                is SessionState.Failed -> StatusBanner(stringResource(R.string.viewer_failed), "failed", showProgress = false)
                else -> Unit
            }
            if (highlightFailed) StatusBanner(stringResource(R.string.viewer_highlight_failed), ViewerTags.HIGHLIGHT_FAILED, showProgress = false)
        }
        // A large file: its card shows until the first picture is drawn (the pages that are ready can be read meanwhile). The engine gives no percent.
        // It goes away once, when the first picture is drawn (or the first page failed), and stays away: a cache that is dropped later brings no card back.
        val openPages = (sessionState as? SessionState.Open)?.pageCount ?: 0
        LaunchedEffect(state) {
            androidx.compose.runtime.snapshotFlow { state.cache.let { it.version; it.tileCount } }.first { it > 0 }
            state.firstPictureDone = true
        }
        if (openPages >= LARGE_FILE_PAGES && !state.firstPictureDone) {
            LoadingCard(
                title = stringResource(R.string.large_title, java.text.NumberFormat.getIntegerInstance().format(openPages)), progress = null, detail = stringResource(R.string.large_detail), percentLabel = null, progressName = stringResource(R.string.loading_bar_name),
                onCancel = onCancelLoading ?: {}, modifier = Modifier.align(Alignment.BottomCenter).clearOfSystemBars().testTag(OpeningTags.OPENING_CARD),
            )
        }
        // Page navigation (F-12): the scrubber on the end edge, and the page pill with the jump-back control at the bottom, clear of the bars. While a word is
        // selected the Highlight button has the bottom centre, and while a large file's card shows, the card has it.
        if (pages > 0) {
            val loadingCardUp = openPages >= LARGE_FILE_PAGES && !state.firstPictureDone
            // in a window of compact height the scrubber is one of the bars: off while reading, back with the bars (06); the page pill stays either way
            if (pages > 1 && (!windowClass.compactHeight || barsVisible) && !state.underSearchPanel) {
                DisposableEffect(state) { onDispose { state.scrubberColumnPx = 0 } }
                Scrubber(
                    page = currentPage.coerceIn(0, pages - 1), pageCount = pages,
                    progress = {
                        val at = state.placeShown(placeState.value) // K17: where the pages are, also just after the page area changed height
                        ScrubberMath.progress(at.page, at.centerY, pages)
                    },
                    onScrub = onScrub,
                    // the track starts below the Document menu button when the viewer draws it (with the bars hidden), so the two never lie on each other
                    modifier = Modifier.align(Alignment.TopEnd).clearOfSystemBars(WindowInsetsSides.Horizontal)
                        .padding(top = topPadDp + (if (showMenuButton) 56.dp else 0.dp), bottom = 120.dp)
                        .onSizeChanged { state.scrubberColumnPx = it.width },
                )
            }
            if (selection == null && !loadingCardUp && !state.formsEditing && !state.underSearchPanel) {
                // what stands above this stack is told its height ([ViewerState.bottomStackPx]), and 0 when it goes
                DisposableEffect(state) { onDispose { state.bottomStackPx = 0 } }
                // the form bar (F-50) is at the bottom too: the stack stands above its top edge, 8 dp clear of it (the stack's own place is read before the shift, so there is no loop)
                var stackBottomPx by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
                // S-04's bottom bar is at the bottom too, over the pill's place: then there is no pill, and the chip or a notice stands 8 dp above that bar (the chip lay on its top edge)
                val underResultsBar = state.resultsBarTopPx != Float.POSITIVE_INFINITY
                val stackLiftPx = with(density) {
                    val over = if (underResultsBar) stackBottomPx - state.resultsBarTopPx - (PAGE_PILL_BOTTOM_MARGIN - 8.dp).toPx() else stackBottomPx - state.bottomBarTopPx + 8.dp.toPx()
                    over.coerceAtLeast(0f).roundToInt()
                }
                // with the chip or the link notice on the screen the stack stands above what has the bottom centre (annotate mode's card): a touch target half under it is not one
                val stackAboveTheCard = if ((state.jumps.visible && state.jumps.top != null) || state.linkNotice != null || state.savedMessage != null) with(density) { state.bottomReservePx.toDp() } else 0.dp
                // at the bottom centre; in a window of compact height, at the bottom end as the design has it (S-02 compact height, bars hidden)
                Column(
                    Modifier.align(if (windowClass.compactHeight) Alignment.BottomEnd else Alignment.BottomCenter).onSizeChanged { state.bottomStackPx = it.height }.clearOfSystemBars()
                        .onGloballyPositioned { stackBottomPx = it.positionInRoot().y + it.size.height }
                        .offset { IntOffset(0, -stackLiftPx) }
                        .padding(bottom = PAGE_PILL_BOTTOM_MARGIN + stackAboveTheCard, end = if (windowClass.compactHeight) 12.dp else 0.dp),
                    horizontalAlignment = if (windowClass.compactHeight) Alignment.End else Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    state.linkNotice?.let { notice -> LinkNoticeBar(notice, onGone = { state.linkNotice = null }) }
                    state.savedMessage?.let { text -> SavedCopyMessage(text, onGone = { state.savedMessage = null }) }
                    val back = state.jumps.top
                    if (state.jumps.visible && back != null) {
                        JumpBackChip(
                            page = back.page + 1,
                            onBack = { state.jumpBack.step(scope, requireVisible = false) { navigator.toPlace(it) } },
                            onDismiss = { state.jumps.clear() },
                        )
                    }
                    if (!underResultsBar) PagePill(
                        page = currentPage.coerceIn(0, pages - 1) + 1, pageCount = pages, onClick = { goToOpen = true },
                        modifier = if (state.pillUnderCard) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier,
                    )
                }
            }
            state.pendingLink?.let { link ->
                LinkDialog(
                    link,
                    onOpen = {
                        state.pendingLink = null
                        openLink(link.uri, link.kind)
                    },
                    onCancel = { state.pendingLink = null },
                )
            }
            if (state.contentsOpen && contentsAsSheet) {
                ContentsSheet(session, state, currentPage, onJump = onJump, onDismiss = { state.contentsOpen = false }, bookmarks = bookmarks, pageCount = pageCountNow)
            }
            if (goToOpen && pages > 0) {
                val jump = onJump
                GoToPageSheet(
                    currentPage = currentPage.coerceIn(0, pages - 1),
                    pageCount = pages,
                    backPage = state.jumps.top?.page,
                    onGo = {
                        jump(JumpTarget.Number(it))
                        goToOpen = false
                    },
                    onFirst = {
                        jump(JumpTarget.Number(0))
                        goToOpen = false
                    },
                    onLast = {
                        jump(JumpTarget.Last)
                        goToOpen = false
                    },
                    onBack = {
                        refreshInput() // as in jump(): a step back is not a jump, so it says so here
                        state.jumpBack.step(scope, requireVisible = false) { navigator.toPlace(it) }
                        goToOpen = false
                    },
                    onDismiss = { goToOpen = false },
                )
            }
            // the reader has scrolled on: far from the target of the jump, the control goes away
            LaunchedEffect(storedPage) { state.jumps.scrolledTo(storedPage) }
        }
        val chosen = selection
        if (chosen != null && highlightTool != null && !readOnly) {
            // the Highlight button sits at the bottom: clear of the navigation bar (gesture or 3-button), of a side bar in landscape and of a cutout
            Box(Modifier.fillMaxSize().clearOfSystemBars().padding(24.dp), contentAlignment = Alignment.BottomCenter) {
                Button(
                    enabled = !highlighting,
                    onClick = {
                        if (highlighting) return@Button
                        highlighting = true
                        scope.launch {
                            try {
                                highlightTool.highlight(session, chosen)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: IOException) {
                                highlightFailed = true
                            } catch (_: IllegalStateException) {
                                highlightFailed = true
                            } finally {
                                highlighting = false
                            }
                            selection = null
                        }
                    },
                    modifier = Modifier.testTag(ViewerTags.HIGHLIGHT),
                ) { Text(stringResource(R.string.viewer_highlight)) }
            }
        }
    }
}

/** The status bar's height as the window reports it, 0 before the window has insets (narrow-360, finding G). */
@Suppress("DEPRECATION") // before Android 11 a window has only its system window insets; their top is the status bar
private fun statusBarTopOf(view: android.view.View): Int {
    val insets = view.rootWindowInsets ?: return 0
    return if (android.os.Build.VERSION.SDK_INT >= 30) insets.getInsets(android.view.WindowInsets.Type.statusBars()).top else insets.systemWindowInsetTop
}

/**
 * Where the title bar (the framework's action bar) ends on the screen, status bar included, when the Activity shows one; 0 while it is shown but not laid
 * out yet; null when there is none. It is read from the bar's own container: the bar's height may or may not contain the status bar, depending on how the
 * window passes its insets, so neither "height" nor "status bar + height" is right everywhere.
 */
internal fun titleBarBottomPx(context: Context): Int? {
    val activity = activityOf(context) ?: return null
    val bar = activity.actionBar ?: return null
    if (!bar.isShowing) return null
    val container = titleBarContainer(context)
    if (container != null) {
        if (container.height == 0) return 0
        val location = IntArray(2)
        container.getLocationOnScreen(location)
        return location[1] + container.height
    }
    // No such container (another framework): the bar's own height, which is where it ends when it reaches up to the top of the window.
    return bar.height
}

@Composable
private fun StatusBanner(text: String, tag: String, showProgress: Boolean) {
    val colors = FoldmarkTheme.colors
    Box(Modifier.fillMaxSize().clearOfSystemBars(WindowInsetsSides.Horizontal).padding(16.dp), contentAlignment = Alignment.TopCenter) {
        androidx.compose.foundation.layout.Row(
            Modifier
                .background(colors.chip, androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .testTag(tag)
                // read out when it appears, without moving the focus
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (showProgress) CircularProgressIndicator(Modifier.height(20.dp), color = colors.onChip, strokeWidth = 2.dp)
            Text(text, color = colors.onChip)
        }
    }
}

/** How long the window must have stood still before a flowing document is laid out again (a fold or a resize passes through many sizes). */
private const val RELAYOUT_SETTLE_MILLIS = 400L

/** The margin on each side of a laid-out page, in dp (F-98, ESTIMATE; 1 dp = 1 pt). */
private const val FLOW_MARGIN_DP = 16f

private fun pageWidthPx(widthPx: Int, zoom: Float): Int = (widthPx * zoom).roundToInt().coerceAtLeast(1)

/** The item of [info] that covers window y [y] (or the nearest one), with its top in window coordinates. */
private fun itemAt(info: LazyListLayoutInfo, y: Float): LazyListItemInfo? {
    val items = info.visibleItemsInfo
    if (items.isEmpty()) return null
    return items.firstOrNull { y >= it.offset - info.viewportStartOffset && y < it.offset - info.viewportStartOffset + it.size }
        ?: items.minByOrNull { abs(it.offset - info.viewportStartOffset + it.size / 2f - y) }
}

/**
 * The page a touch at window y [y] is on, for the page overlay: **in the gap between two pages it is the page above**, because a handle's knob hangs below the last line of its page and, for a line near
 * the bottom edge, below the page itself, in the gap: a finger on that knob must be a touch on its page (the operator's intermittent "the handle cannot be dragged"; the nearest page by its middle
 * would give the next page to a finger in the lower half of the gap, which has no handle). Above the first page and below the last, the nearest page.
 */
private fun itemForTouch(info: LazyListLayoutInfo, y: Float): LazyListItemInfo? {
    val items = info.visibleItemsInfo
    if (items.isEmpty()) return null
    items.firstOrNull { y >= it.offset - info.viewportStartOffset && y < it.offset - info.viewportStartOffset + it.size }?.let { return it }
    return items.lastOrNull { it.offset - info.viewportStartOffset + it.size <= y } ?: items.first()
}

@Composable
private fun PageList(
    session: DocumentSession,
    state: ViewerState,
    zoom: ZoomState,
    pageCount: Int,
    revision: Int,
    pageRevisions: Map<Int, Int>,
    selection: TextRange?,
    topPadPx: Int,
    padReady: Boolean,
    aboveSettled: Boolean,
    viewerTop: () -> Int,
    /** The `em` a flowing document is laid out at (the text size and the phone's font size), or null for a document that is not laid out here. */
    flowEm: Float?,
    onSelect: (TextRange?) -> Unit,
    selectable: Boolean,
    navigator: PageNavigator,
    overlays: List<PageOverlay>,
    /** True in a window of compact height (06): the bars come and go with the window's class, so the reader's place is put back from the stored one when it changes. */
    compactHeight: Boolean,
    onLink: (LinkTarget) -> Unit,
    onPageTap: () -> Unit,
    /** F-43 (cycle marks-in-reading): a tap that no link took, offered to the marks before the bars; true when it was theirs ([AnnotateController.readingTap]). Null: no marks (no annotate mode). */
    markTap: (suspend (Int, Float, Float) -> Boolean)? = null,
    /** F-43: each page's "Marks on this page" action; null for a file with no marks. */
    onMarksAction: ((Int) -> Unit)? = null,
    /** F-43: lets go of a mark selected in reading mode (a link's tap does it before the link is followed). */
    letGoOfMark: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    // The page area ends inside the bars: a side bar (3-button navigation in landscape) or a cutout cuts the sides off, so a page at "Fit width" is as wide
    // as the safe width and its text is never under the bar; the bottom bar is the end padding of the list, so the last page scrolls clear of it. The
    // bottom is a key of the restore below, so it is known before a place is put back (a restore with a padding that settled later would be off by it).
    val areaInsets = pageAreaInsets
    val bottomPadPx = areaInsets.getBottom(density)
    state.recompositions.hit("PageList")
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(areaInsets.only(WindowInsetsSides.Horizontal))) {
        state.recompositions.hit("PageListContent")
        val widthPx = with(density) { maxWidth.roundToPx() }
        val heightPx = with(density) { maxHeight.roundToPx() }
        SideEffect { state.cache.setBudget(PictureCache.budgetBytes(widthPx, heightPx)) }

        val listState = rememberLazyListState()
        // The pages' sizes the session already knows go in at once: an edit (a mark, a move) makes a new revision and so a new map, and a map that began empty laid every page out at the A4 estimate until
        // each page had asked the session again, so the pages jumped (and the reader's place moved) after each edit of a document whose pages are not A4 (found by WO-18's tests, 300 x 150 pt pages)
        val sizes = remember(session, revision) {
            mutableStateMapOf<Int, PageSize>().also { known -> for (i in 0 until pageCount) session.knownPageSize(i)?.let { known[i] = it } }
        }
        // Pictures of an older revision (another document, or the same one before a save or an edit) are dropped and never drawn.
        LaunchedEffect(revision) { state.cache.keepOnlyRevision(revision) }
        val estimate = sizes[0]?.let { PageMath.layoutAspect(it) } ?: A4_ASPECT
        // the three effects below live on while the first page's shape becomes known: they must read the estimate of the moment, not the one they started with
        val estimateNow by rememberUpdatedState(estimate)
        val pagesDescription = stringResource(R.string.viewer_pages_list)
        val scope = rememberCoroutineScope()
        val committedZoom = zoom.zoom
        val pageW = pageWidthPx(widthPx, committedZoom)
        val panX = { ZoomMath.clampPan(zoom.panX, pageW.toFloat(), widthPx.toFloat()) }
        // the page overlay's contributions as of now (the router and the long press live on past one composition)
        val overlaysNow by rememberUpdatedState(overlays)

        // A tap looks for a link under the finger first (F-15): the point is turned into PDF points, and the page's links are asked for (the session remembers them).
        // A link is followed; a tap on anything else keeps its old meaning (it clears a selection, or turns the bars off and on).
        // [onTapAtPoint] is the same for a tap whose place is already in PDF points (a tap that an overlay's gesture handed back, WO-18)
        val onTapAtPoint: (Int, Float, Float) -> Unit = { page, px, py ->
            scope.launch {
                val hit = try {
                    session.links(page).firstOrNull { it.contains(px, py) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    null // the engine is restarting: the tap is an ordinary tap
                } catch (_: IllegalStateException) {
                    null
                }
                // F-43 (cycle marks-in-reading): a link first, then a mark (it is selected, or a selected one is let go: the bars stay), else the bars. This tap comes after the double-tap time has passed, so a
                // double-tap on a mark still zooms; text selected, a search hit, a form field and the controls over the page took their touches before this (the overlays, the root).
                when {
                    hit != null -> {
                        letGoOfMark?.invoke() // marks-in-reading round 2, NIT-3: a link tap lets go of a selected mark first
                        onLink(hit.target)
                    }
                    selection == null && markTap != null && markTap(page, px, py) -> Unit
                    else -> onPageTap()
                }
            }
        }
        val onTapAt: (Int, Offset) -> Unit = { page, offset ->
            scope.launch {
                val point = try {
                    val size = sizes[page] ?: session.pageSize(page).also { sizes[page] = it }
                    PageMath.toPagePoint(offset.x, offset.y, pageW, size)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    null
                } catch (_: IllegalStateException) {
                    null
                }
                if (point == null) onPageTap() else onTapAtPoint(page, point.first, point.second)
            }
        }
        // A long press finds the word under the finger: the point is turned from pixels of the page as drawn into PDF points. A contribution (the selection, WO-16) is offered it first;
        // while none takes it the viewer's own word selection stays, so nothing the reader has is lost.
        val onLongPress: (Int, Offset) -> Unit = { page, offset ->
            scope.launch {
                try {
                    val size = sizes[page] ?: session.pageSize(page).also { sizes[page] = it }
                    val point = PageMath.toPagePoint(offset.x, offset.y, pageW, size)
                    if (point != null && TouchRouter.longPress(overlaysNow, PageTouch(page, point.first, point.second, TouchKind.Finger))) return@launch
                    if (!selectable) return@launch
                    onSelect(if (point == null) null else session.wordAt(page, point.first, point.second))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    onSelect(null)
                } catch (_: IllegalStateException) {
                    onSelect(null)
                }
            }
        }

        /**
         * Makes [newZoomRaw] the real zoom, with the page point now at window [anchor] ending at window [focal] (a pinch's fingers, the window's middle for a
         * button). The pages are laid out at the new width and the list is scrolled so the anchor point is where the reader looks.
         */
        suspend fun commitZoom(newZoomRaw: Float, anchor: Offset, focal: Offset) {
            try {
                val newZoom = ZoomMath.clamp(newZoomRaw, zoom.minZoom)
                val info = listState.layoutInfo
                val item = itemAt(info, anchor.y)
                if (item == null) {
                    zoom.zoom = newZoom
                    return
                }
                val size = sizes[item.index] ?: PageSize(1f, estimate)
                val oldW = pageWidthPx(widthPx, zoom.zoom).toFloat()
                val fracX = ZoomMath.fractionAt(anchor.x, ZoomMath.clampPan(zoom.panX, oldW, widthPx.toFloat()), oldW)
                val itemTop = item.offset - info.viewportStartOffset
                val fracY = ((anchor.y - itemTop) / item.size.coerceAtLeast(1)).coerceIn(0f, 1f)
                val newW = pageWidthPx(widthPx, newZoom)
                val newH = PageMath.heightPx(newW, size)
                zoom.zoom = newZoom
                zoom.panX = ZoomMath.panThatKeeps(focal.x, fracX, newW.toFloat(), widthPx.toFloat())
                zoom.pinch = ZoomMath.Pinch.None
                // The scroll waits for the layout at the new width (it must not run inside a layout pass).
                withFrameNanos { }
                listState.scrollToItem(item.index, ZoomMath.scrollOffsetThatKeeps(focal.y, fracY, newH, topPadPx))
            } catch (_: IllegalArgumentException) {
                // still inside a layout pass: the zoom is set, the position is corrected by the next scroll
            } finally {
                zoom.pinch = ZoomMath.Pinch.None
            }
        }

        // **Re-layout of a flowing document** (F-98, technical-approach section 3): the page the text is laid out into is the page area less a margin, so after a fold, an unfold, a rotation, a resize or a change of the text size,
        // **once the window has settled** (the effect restarts at every change and waits), the session lays the document out again. The reader's place is kept by the restore rule (chapter place, the words, the estimate), and so
        // is each jump-back step: they are asked about before the layout and put back after it. A layout that has begun is finished (NonCancellable); the next change starts another.
        // the layout's log lines (sizes and page numbers, never text or a name) are for a debug build only: a release does not write them
        val debugLog = (LocalContext.current.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        LaunchedEffect(widthPx, heightPx, topPadPx, bottomPadPx, padReady, aboveSettled, flowEm) {
            val em = flowEm ?: return@LaunchedEffect
            if (!padReady || !aboveSettled) return@LaunchedEffect
            kotlinx.coroutines.delay(RELAYOUT_SETTLE_MILLIS)
            val spec = runCatching {
                LayoutSpec(
                    (widthPx / density.density - 2 * FLOW_MARGIN_DP).coerceIn(LayoutSpec.MIN_SIDE, LayoutSpec.MAX_SIDE),
                    ((heightPx - topPadPx - bottomPadPx) / density.density - 2 * FLOW_MARGIN_DP).coerceIn(LayoutSpec.MIN_SIDE, LayoutSpec.MAX_SIDE),
                    em,
                )
            }.getOrNull() ?: return@LaunchedEffect
            if (spec == session.currentLayout.value) return@LaunchedEffect
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                // one re-layout at a time, and the steps are asked about only when it is this one's turn: a window that passes through several sizes starts several, and a second one that asked before the first had put its
                // answers in would put the old pages back over them
                state.relayoutLock.withLock {
                try {
                    if (spec == session.currentLayout.value) return@withLock
                    val asked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        state.jumps.beginRelayout() // the place is published before the steps are re-mapped: the control must not read that as the reader scrolling far from the target
                        state.jumps.pages()
                    }
                    val reader = session.place.value.page
                    val done = session.layOutRemapping(spec, asked)
                    if (debugLog) android.util.Log.i("FOLDMARK-LAYOUT", "laid out at $spec: ${done.pageCount} pages; the reader's page $reader -> ${done.readerPage}; the steps $asked -> ${done.pages}")
                    // the list still shows the old layout's page (and reports it as the reader's place): it is taken to the page that holds what the reader was reading
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        state.jumps.remap(done.pages)
                        navigator.toPage(done.readerPage)
                    }
                } catch (e: Exception) {
                    if (debugLog) android.util.Log.d("FOLDMARK-LAYOUT", "the document could not be laid out again", e) // the reader stays on the layout it has
                }
                }
            }
        }

        // The fit-page zoom and the lowest zoom follow the page in the middle of the window.
        LaunchedEffect(widthPx, heightPx, topPadPx, bottomPadPx) {
            snapshotFlow {
                val info = listState.layoutInfo
                val item = itemAt(info, info.viewportSize.height / 2f)
                sizes[item?.index ?: 0]?.let { PageMath.layoutAspect(it) } ?: estimateNow
            }.distinctUntilChanged().collect { aspect ->
                val fit = ZoomMath.fitPage(heightPx - topPadPx - bottomPadPx, (widthPx * aspect).roundToInt())
                zoom.fitPage = fit
                zoom.minZoom = ZoomMath.minZoom(fit)
            }
        }

        // A button, a key or a double tap asked for a zoom.
        val request = zoom.request
        LaunchedEffect(request) {
            if (request == null) return@LaunchedEffect
            val focal = request.focal ?: Offset(widthPx / 2f, heightPx / 2f)
            // The request is cleared AFTER the commit, not before: this effect is keyed on the request, so clearing it first changed the key in the next composition and CANCELLED this coroutine while
            // commitZoom waited for a frame. The zoom is set at the start of commitZoom, but the scroll that keeps the point under the finger comes after that wait and was cut off: the zoom changed and
            // the list did not scroll, so after a double tap the point under the finger moved (y from 0.447 to 0.179 of the page: NIT-2 of rq-02459f75b933, found with a test).
            try {
                commitZoom(request.zoom, request.anchor ?: focal, focal)
            } finally {
                if (zoom.request === request) zoom.request = null
            }
        }

        // Go back to where the reader was (after the window changed size or the Activity was rebuilt), then start following the reader.
        var restored by remember { mutableStateOf(false) }
        val heightNow by rememberUpdatedState(heightPx)
        LaunchedEffect(widthPx, pageCount, padReady, topPadPx, bottomPadPx, aboveSettled, compactHeight) {
            restored = false
            if (!padReady) return@LaunchedEffect
            if (!aboveSettled) return@LaunchedEffect
            // Something above the viewer (the save status line, a bar that is laid out late) can still change where the viewer starts and how high it is, and the place is
            // the point at the centre of it: restored too early, it moves by half of the change. Wait until the top and the height have stopped moving.
            // Something that never stops changing (a header that animates for ever) must not keep the reader away from their place: after RESTORE_SETTLE_CAP_FRAMES
            // frames the place is put back with the layout as it is, and a later change of the effect's keys puts it back again.
            var last = viewerTop() to heightNow
            var still = 0
            var frames = 0
            while (still < RESTORE_SETTLE_FRAMES && frames < RESTORE_SETTLE_CAP_FRAMES) {
                withFrameNanos { }
                frames++
                val now = viewerTop() to heightNow
                if (now == last) {
                    still++
                } else {
                    still = 0
                    last = now
                }
            }
            val place = session.place.value
            if (place != Place.START && place.page < pageCount) {
                // Like the page effect below, this must not throw: an engine that cannot answer leaves the reader at the top, not a closed app.
                try {
                    val size = sizes[place.page] ?: session.pageSize(place.page).also { sizes[place.page] = it }
                    val restoredZoom = place.zoom.coerceIn(ZoomMath.minZoom(0f), ZoomMath.MAX_ZOOM)
                    val w = pageWidthPx(widthPx, restoredZoom)
                    val pagePx = PageMath.heightPx(w, size)
                    zoom.zoom = restoredZoom
                    zoom.endReturn()
                    zoom.panX = ZoomMath.panThatKeeps(widthPx / 2f, place.centerX, w.toFloat(), widthPx.toFloat())
                    // This effect can start while the window is being measured (a fold or a resize changes the width, and BoxWithConstraints composes
                    // its content during the layout pass); a scroll then asks the list to measure inside a measure and fails ("performMeasureAndLayout
                    // called during measure layout", found by the fold test). Waiting for the next frame puts the scroll after the layout pass.
                    withFrameNanos { }
                    listState.scrollToItem(place.page, PageMath.scrollOffsetPx(place, pagePx, heightNow, topPadPx))
                } catch (e: CancellationException) {
                    // first, because it is an IllegalStateException too: a restore that is cut off (the window changed again) must not go on to say the place is back, while the restore that took its place
                    // is still at work (a waiting jump would run and be scrolled away)
                    throw e
                } catch (_: IllegalArgumentException) {
                    // still inside a layout pass: the place is kept and is tried again when the window changes
                } catch (_: IOException) {
                    // the page stays where it is; the place is kept and is tried again when the window changes
                } catch (_: IllegalStateException) {
                    // the document was closed meanwhile
                }
            }
            restored = true
        }
        // The scrubber, Go to page or the jump-back control asked to move to a page or to a place. A page goes to the top of the page area; a place (the place before a
        // jump) is put back at the window's centre the way the restore does it, so "Back to page 3" lands at the same spot.
        SideEffect {
            state.scrollDebug = if (!state.diagnostics) null else ({
                val info = listState.layoutInfo
                "canScrollForward=${listState.canScrollForward} first=${listState.firstVisibleItemIndex}+${listState.firstVisibleItemScrollOffset} items=${info.totalItemsCount} viewport=${info.viewportStartOffset}..${info.viewportEndOffset} " +
                    "beforePadding=${info.beforeContentPadding} afterPadding=${info.afterContentPadding} lastItemEnd=${info.visibleItemsInfo.lastOrNull()?.let { it.offset + it.size }}"
            })
        }
        val scrollByAsked = navigator.scrollByRequest
        LaunchedEffect(scrollByAsked) {
            val asked = scrollByAsked ?: return@LaunchedEffect
            if (asked.id <= navigator.scrollByHandled) {
                state.note { "scrollBy ${asked.px.toInt()} (id ${asked.id}) NOT taken: handled up to ${navigator.scrollByHandled}" }
                return@LaunchedEffect
            }
            navigator.scrollByHandled = asked.id
            val consumed = listState.scrollBy(asked.px)
            state.note { "scrollBy ${asked.px.toInt()} (id ${asked.id}): the list consumed ${consumed.toInt()}" }
        }
        // F-24: one press of a volume key moves the list by [VolumeKeyStep] at once (no animation). It is made inside a scroll of its own, which first stops a fling that is still running, and the step
        // starts from where the view stopped. A move that changed nothing (an end of the document) makes no refresh request; one that moved counts as input (NFR-14), as a jump does.
        val pageWidthNow by rememberUpdatedState(pageW)
        val refreshForKey = LocalRefreshInput.current
        val refreshForKeyNow by rememberUpdatedState(refreshForKey)
        DisposableEffect(navigator, listState) {
            val stepper: (Boolean) -> Unit = { forward ->
                scope.launch {
                    try {
                        listState.scroll {
                            val info = listState.layoutInfo
                            val areaTop = info.viewportStartOffset + info.beforeContentPadding
                            val areaBottom = info.viewportEndOffset - info.afterContentPadding
                            val pagesNow = info.visibleItemsInfo.map { StepPage(it.index, it.offset - areaTop, it.offset - areaTop + it.size) }
                            val px = VolumeKeyStep.move(
                                pagesNow, info.totalItemsCount, areaBottom - areaTop, with(density) { VOLUME_KEY_OVERLAP_DP.dp.roundToPx() }, with(density) { 1.dp.roundToPx() },
                                with(density) { PAGE_GAP_DP.dp.roundToPx() }, forward,
                            ) { index -> PageMath.heightPx(pageWidthNow, sizes[index] ?: PageSize(1f, estimateNow)) }
                            val moved = if (px != 0 && (if (px > 0) listState.canScrollForward else listState.canScrollBackward)) scrollBy(px.toFloat()) else 0f
                            if (moved != 0f) refreshForKeyNow()
                            state.note { "volume key ${if (forward) "down" else "up"}: asked ${px} px, moved ${moved.toInt()} px, page area ${areaBottom - areaTop} px" }
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: IllegalStateException) {
                        // the list left the composition while the press was made: the press is over, nothing moves
                    }
                }
            }
            navigator.stepper = stepper
            onDispose { if (navigator.stepper === stepper) navigator.stepper = null }
        }
        val navRequest = navigator.request
        val widthNow by rememberUpdatedState(widthPx)
        val topPadNow by rememberUpdatedState(topPadPx)
        val countNow by rememberUpdatedState(pageCount)
        // **A move that is asked while the place is being put back waits for it, then runs** (tk-700f94efd195): on a wide window the list of results comes beside the page at the moment of the first match, the page
        // area changes width, and the jump was thrown away. A newer request takes the waiting one's place (this effect starts again), and a request is handled only once the list has moved. The new place is noted at
        // once: a restore that comes next (the window changes right after the move) puts the reader there, not where they were before.
        LaunchedEffect(navRequest) {
            val asked = navRequest ?: return@LaunchedEffect
            // (the request is not cleared here: that would change this effect's key and cancel it half-way)
            if (asked.id <= navigator.handled) return@LaunchedEffect
            try {
                val target = asked.place
                // asked of the engine before the waiting: nothing may come between "the place is back" and the move
                val size = target?.let { sizes[it.page] ?: session.pageSize(it.page).also { size -> sizes[it.page] = size } }
                do {
                    snapshotFlow { restored }.first { it }
                    withFrameNanos { }
                } while (!restored) // the window changed again while this waited for the frame
                if (target == null || size == null) {
                    listState.scrollToItem(asked.page.coerceIn(0, countNow - 1), 0)
                } else {
                    val w = pageWidthPx(widthNow, zoom.zoom)
                    if (asked.pan) zoom.panX = ZoomMath.panThatKeeps(widthNow / 2f, target.centerX, w.toFloat(), widthNow.toFloat())
                    listState.scrollToItem(target.page, PageMath.scrollOffsetPx(target, PageMath.heightPx(w, size), heightNow, topPadNow))
                }
                navigator.handled = asked.id
                currentPlace(listState, sizes, widthNow, estimateNow, zoom)?.let(session::updatePlace)
                withFrameNanos { }
                state.jumps.landed()
            } catch (e: kotlinx.coroutines.CancellationException) {
                // first, because it is an IllegalStateException too: a move cut off while it waits (the page list leaves) is not done with and runs when the list is back
                throw e
            } catch (_: IllegalArgumentException) {
                // still inside a layout pass. A move that failed is done with, the reader is where they were: kept, it would run at the next entry of the page list, long after it was asked (tk-f740e152811b)
                navigator.handled = asked.id
            } catch (_: IOException) {
                navigator.handled = asked.id // the engine could not say how big the page is
            } catch (_: IllegalStateException) {
                navigator.handled = asked.id // the document closed
            }
        }

        // A fold or a rotation to a narrower window raises the lowest zoom (Fit page of the new window); a committed zoom below it (set in the wide window, or
        // restored from the place) is raised to it, through the same request path as a button, so the next pinch and "-" start from a zoom the window allows.
        LaunchedEffect(restored) {
            if (!restored) return@LaunchedEffect
            snapshotFlow { zoom.zoom < zoom.minZoom - BELOW_MIN_SLACK && ZoomMath.same(zoom.pinch.scale, 1f) }
                .distinctUntilChanged()
                .collect { below -> if (below) zoom.ask(zoom.minZoom, null) }
        }
        LaunchedEffect(restored, widthPx) {
            if (!restored) return@LaunchedEffect
            // A place read in the same moment as a change of the window's geometry (its height, where the list starts: a bar that goes away with the window's class) is the old scroll
            // position seen through the new geometry, not where the reader is: it is not stored. The restore puts the list back from the place that was stored before the change (the
            // reviewer's MAJ-1: on Android 10 the stored place moved by two lines when a window turned short).
            var geometry = Triple(widthPx, heightNow, viewerTop())
            snapshotFlow { currentPlace(listState, sizes, widthPx, estimateNow, zoom) to Triple(widthPx, heightNow, viewerTop()) }
                .distinctUntilChanged()
                .collect { (place, now) ->
                    val unchanged = now == geometry
                    geometry = now
                    if (place != null && unchanged) session.updatePlace(place)
                }
        }
        // The tiles on screen are not evicted from the picture cache: the cells that touch the window, of every page in view, and the previews.
        LaunchedEffect(widthPx, revision, pageRevisions) {
            snapshotFlow {
                val info = listState.layoutInfo
                val z = zoom.zoom
                val w = pageWidthPx(widthPx, z)
                val keys = HashSet<TileKey>()
                for (item in info.visibleItemsInfo) {
                    val h = PageMath.heightPx(w, sizes[item.index] ?: PageSize(1f, estimateNow))
                    for (c in visibleCells(info, item, ZoomMath.clampPan(zoom.panX, w.toFloat(), widthPx.toFloat()), widthPx, w, h)) {
                        keys += TileKey(revision, item.index, w, c.column, c.row, pageRevisions[item.index] ?: 0)
                    }
                    keys += TileKey(revision, item.index, TileKey.PREVIEW, 0, 0, pageRevisions[item.index] ?: 0)
                }
                keys
            }.distinctUntilChanged().collect { state.cache.setOnScreen(it) }
        }

        val pinchEnd by rememberUpdatedState<(Offset) -> Unit> { centroid ->
            val pinch = zoom.pinch
            if (!ZoomMath.same(pinch.scale, 1f)) {
                val anchor = Offset(pinch.contentX(centroid.x), pinch.contentY(centroid.y))
                zoom.endReturn() // a pinch is a change of zoom of its own: a double tap after it does not go back to a zoom from before it
                scope.launch { commitZoom(zoom.zoom * pinch.scale, anchor, centroid) }
            } else {
                // Two fingers that moved together without a change of size are a scroll (F-41, WO-15: a two-finger drag always goes to the viewer, whatever a contribution had): the page
                // list is moved by what the fingers moved, and the page sideways when it is wider than the window. Before, that movement was only shown during the gesture and dropped at its end.
                val moveX = pinch.translationX
                val moveY = pinch.translationY
                zoom.pinch = ZoomMath.Pinch.None
                if (abs(moveX) > 0.5f || abs(moveY) > 0.5f) {
                    zoom.panX = ZoomMath.clampPan(zoom.panX + moveX, pageW.toFloat(), widthPx.toFloat())
                    scope.launch { listState.scrollBy(-moveY) }
                }
            }
        }
        val onDoubleTap: (Int, Offset) -> Unit = { page, offset ->
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == page }
            if (item != null) {
                val focal = Offset(offset.x + panX(), offset.y + item.offset - info.viewportStartOffset)
                // With the page's columns known (the text is loaded), the double tap zooms into the column under the finger (cycle 26); otherwise it keeps its fixed factor.
                val size = sizes[page]
                val column = if (size == null) null else ColumnZoom.under(state.columnsOf(page), (PageMath.toPagePoint(offset.x, offset.y, pageW, size)?.first ?: -1f))
                val gain = if (column == null || size == null) null else ColumnZoom.zoomFor(column, size.widthPt, zoom.zoom)
                if (column != null && size != null && gain != null) {
                    val fit = PageMath.fit(pageW, size)
                    val scale = fit?.scale ?: (pageW / size.widthPt)
                    val centreX = panX() + (fit?.offsetX ?: 0) + (column.left + column.right) / 2f * scale
                    zoom.doubleTap(focal, ColumnTarget(gain, Offset(centreX, focal.y)), widthPx / 2f)
                } else {
                    zoom.doubleTap(focal)
                }
            }
        }
        // The page overlay (WO-15): where a touch of the list is on a page, in PDF points (not held inside the page: a drag may leave it), for the contributions' touches
        val pageUnder: (Offset) -> OverlayPoint? = { position ->
            val info = listState.layoutInfo
            val item = itemForTouch(info, position.y)
            // the viewer's own table first, then what the session already knows of the page (the table is filled by the page's own effect, a moment after the page is composed; the session's
            // answer is the same number): a touch is never turned away only because the table is a moment behind (WO-20, the reviewer's lead on D)
            val size = item?.let { sizes[it.index] ?: session.knownPageSize(it.index) }
            if (item == null || size == null) {
                null
            } else {
                val fit = PageMath.fit(pageW, size)
                val sx = fit?.scale ?: (pageW / size.widthPt)
                val sy = fit?.scale ?: (PageMath.heightPx(pageW, size) / size.heightPt)
                val localX = position.x - panX() - (fit?.offsetX ?: 0)
                val localY = position.y - (item.offset - info.viewportStartOffset) - (fit?.offsetY ?: 0)
                OverlayPoint(item.index, localX / sx, localY / sy)
            }
        }
        // The other way round (for the selection's menu, which must not lie on a handle's knob): where a point of a page is in this box, in pixels, or null while the page is not on the screen.
        // It reads the list's layout, so what asks inside a composition is asked again when the page moves.
        val pointInViewer: (Int, Float, Float) -> Offset? = { page, xPt, yPt ->
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == page }
            val size = sizes[page]
            if (item == null || size == null) {
                null
            } else {
                val fit = PageMath.fit(pageW, size)
                val sx = fit?.scale ?: (pageW / size.widthPt)
                val sy = fit?.scale ?: (PageMath.heightPx(pageW, size) / size.heightPt)
                Offset(panX() + (fit?.offsetX ?: 0) + xPt * sx, (item.offset - info.viewportStartOffset) + (fit?.offsetY ?: 0) + yPt * sy)
            }
        }
        // **The list's own touch handler lives on (its key is Unit) and must not keep the `pageUnder` of the composition it began in**: that one knows the page width, the zoom and the sizes of that moment, and a page area that
        // changes width (the rail of annotate mode comes and goes, a side panel opens, the window is resized or folded) made every tap that the root did not claim land at the wrong point of the page (on the open fold, after Done, a tap aimed at
        // y = 33 pt was read as 37 pt, and 12% of the way across; found by the reading-mode tap test, tk-436aa8663cef). The handler asks the latest one.
        val pageUnderNow by rememberUpdatedState(pageUnder)
        val placeOnScreen = { if (restored) currentPlace(listState, sizes, widthPx, estimateNow, zoom) else null }
        SideEffect {
            state.placeOnScreen = placeOnScreen
            state.pointInViewer = pointInViewer
            state.overlayTouch.pageUnder = pageUnder
            state.overlayTouch.overlays = overlays
        }
        DisposableEffect(state) {
            onDispose {
                state.pointInViewer = null
                state.placeOnScreen = null
            }
        }
        // A raw `Modifier.scrollable` (no reverseDirection) hands over the finger's own movement: a drag to the right is a positive delta. The page is held by its left edge [ZoomState.panX]
        // (the pages are placed at panX), so it moves by +delta: it follows the finger, like paper under it (the operator's report, 2026-11-20; the old `before - delta` moved it against the finger).
        // The two-finger path (pinchEnd) already adds its movement. A fling feeds the same state and goes on the same way.
        val scrollSideways = rememberScrollableState { delta ->
            val before = panX()
            zoom.panX = ZoomMath.clampPan(before + delta, pageW.toFloat(), widthPx.toFloat())
            // the part of the movement that was used
            zoom.panX - before
        }
        // Free panning (F-11): while the page is wider than the window one finger moves it in both directions at once (FreePan.kt); every flinging stops at its own end.
        val zoomedNow by rememberUpdatedState(pageW > widthPx)
        val panFling = androidx.compose.foundation.gestures.ScrollableDefaults.flingBehavior()

        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned {
                    state.overlayTouch.listOrigin = it.positionInRoot()
                    if (state.listOriginInRoot != it.positionInRoot()) state.listOriginInRoot = it.positionInRoot()
                }
                .pointerInput(Unit) {
                    // The page overlay's input order (WO-15): each new touch is offered to the contributions (ink, then the selection's handles, then the search marks) and the first that takes it
                    // owns the whole gesture; otherwise the viewer has it. This runs before the pages and the list see the touch (the Initial pass), so a gesture taken here does not scroll.
                    // A second finger always ends it: two fingers are the viewer's (scroll and zoom, F-41).
                    awaitEachGesture {
                        val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val current = overlaysNow
                        if (current.isEmpty()) return@awaitEachGesture
                        // the one driver of both the viewer's root and this list (OverlayGestures.kt): a touch the root already took (a handle's knob: its change is consumed) is not begun again here
                        followOverlayTouches(
                            first, { position -> pageUnderNow(position) },
                            own = { down, start -> if (down.isConsumed) null else TouchRouter.begin(current, pageTouchOf(down, start)) },
                            touchSlop = viewConfiguration.touchSlop, longPressTimeoutMillis = viewConfiguration.longPressTimeoutMillis,
                            stroke = state.overlayTouch.stroke, windowLeaving = state.overlayTouch.windowLeaving,
                            onNoPage = { down ->
                                // a touch on a page whose size is not known at all yet cannot be given to a contribution (its points are in the page's own units), so the viewer has it; counted, so a test can fail on it
                                if (itemForTouch(listState.layoutInfo, down.position.y) != null) state.touchesWithoutPageSize++
                                // written only while a selection is shown (the handle add-ons: PageOverlay.logsTouches), as the router's own line
                                if (current.any { it.logsTouches }) android.util.Log.i("FOLDMARK-HANDLE", "router: touch at pixel (${down.position.x.toInt()},${down.position.y.toInt()}) is on no page (the viewer has it)")
                            },
                            // a tap-only gesture that must ask the engine (annotate mode, WO-18): if the tap is not its own it goes on to the contributions below it, then to the viewer's own tap
                            atLift = { ownedNow, end, kindNow ->
                                val owner = ownedNow.overlay
                                val decider = ownedNow.gesture
                                scope.launch {
                                    if (decider.owns(end.page, end.x, end.y)) {
                                        decider.ended(end.page, end.x, end.y)
                                    } else {
                                        val next = TouchRouter.beginAfter(overlaysNow, owner, PageTouch(end.page, end.x, end.y, kindNow))
                                        if (next != null && !next.gesture.takesDrags) next.gesture.ended(end.page, end.x, end.y)
                                        else onTapAtPoint(end.page, end.x, end.y)
                                    }
                                }
                            },
                        )
                    }
                }
                .pointerInput(Unit) {
                    // A pinch is watched before the pages see it (the Initial pass), so the list's own scrolling does not take the fingers.
                    awaitEachGesture {
                        val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var pinching = false
                        var last = Offset.Zero
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            // only pointers of the kind that touched first make a pinch: a finger or a palm resting on the screen while the stylus draws is not a second finger of a pinch (WO-20, F-84)
                            val down = event.changes.count { it.pressed && it.type == first.type }
                            // An event in which a finger lands or lifts is not part of the pinch: its centroid (and its zoom) count only the fingers that were down before it (at the first landing, the first finger alone), so
                            // taking a step from it would jump by about half the distance between the fingers (a two-finger pan of a zoomed page lost that much of its sideways movement: 145 of 280 px on the phone, 20 of 280 on
                            // the fold; and a pinch did not keep the content under the fingers' centre; tk-f6af30b3d5cc). The pinch begins at the next event, when every finger was down before it; and a finger that lands or lifts
                            // DURING a pinch (a third finger, a finger put back) only takes a new baseline: where the fingers stand now, without moving the pinch (tk-71d8745234d0).
                            val changed = event.changes.any { it.type == first.type && it.pressed != it.previousPressed }
                            if (down >= 2 && changed) {
                                if (pinching) {
                                    val now = event.changes.filter { it.pressed && it.type == first.type }
                                    last = Offset(now.map { it.position.x }.average().toFloat(), now.map { it.position.y }.average().toFloat())
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } else if (down >= 2) {
                                val centroid = event.calculateCentroid(useCurrent = true)
                                if (!pinching) {
                                    pinching = true
                                    last = event.calculateCentroid(useCurrent = false).takeIf { it.isSpecified } ?: centroid
                                }
                                val change = event.calculateZoom()
                                val z0 = zoom.zoom
                                zoom.pinch = zoom.pinch.moved(
                                    last.x, last.y, centroid.x, centroid.y, change,
                                    zoom.minZoom / z0, ZoomMath.MAX_ZOOM / z0,
                                )
                                last = centroid
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (pinching) {
                                event.changes.forEach { it.consume() } // one finger is left: it does not scroll until all are up
                            }
                        } while (event.changes.any { it.pressed })
                        if (pinching) pinchEnd(last)
                    }
                }
                .freePan(listState, scrollSideways, panFling) { zoomedNow }
                .scrollable(scrollSideways, Orientation.Horizontal, enabled = pageW > widthPx),
        ) {
            LazyColumn(
                state = listState,
                // the end: the system bar, and the room of the page pill (the last page scrolls clear of it). Only the list's end: the page's size and the reader's place are worked out from [bottomPadPx] alone.
                contentPadding = PaddingValues(top = with(density) { topPadPx.toDp() }, bottom = with(density) { bottomPadPx.toDp() + state.bottomBarCoverPx.toDp() } + pagePillRoom(density)),
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = zoom.pinch
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = p.scale
                        scaleY = p.scale
                        translationX = p.translationX
                        translationY = p.translationY
                    }
                    // under a panel of S-04 nobody sees the pages: a screen reader must not walk into their text (the list and everything in it leave the accessibility tree)
                    .then(if (state.underSearchPanel) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier)
                    .testTag(ViewerTags.LIST)
                    .semantics { contentDescription = pagesDescription },
                verticalArrangement = Arrangement.spacedBy(PAGE_GAP_DP.dp),
            ) {
                items(pageCount) { index ->
                    PageItem(
                        index, pageCount, widthPx, pageW, revision, pageRevisions[index] ?: 0, estimate, sizes, session, state, listState, panX,
                        selection = selection?.takeIf { it.page == index },
                        overlays = overlays,
                        onLongPress = if (selectable || overlays.isNotEmpty()) onLongPress else null,
                        onTap = onTapAt,
                        onDoubleTap = onDoubleTap,
                        onMarksAction = onMarksAction,
                    )
                }
            }
        }
    }
}

private val SELECTION_COLOR = Color(0x663B82F6)
private const val A4_ASPECT = 1.4142f

/** A committed zoom this far below the lowest zoom of the window is raised to it (smaller differences are only the estimate of the page shape). */
private const val BELOW_MIN_SLACK = 0.005f
private const val PAGE_GAP_DP = 8

/** F-24: the last lines read stay in view after a volume key's press: the step is the page area's height less this. */
private const val VOLUME_KEY_OVERLAP_DP = 48

/** How many frames in a row the viewer's top and height must not change before the reader's place is put back (about a tenth of a second). */
private const val RESTORE_SETTLE_FRAMES = 8

/** The most frames the restore waits for the layout to settle (about a second): then it restores anyway. */
private const val RESTORE_SETTLE_CAP_FRAMES = 60
private const val PREVIEW_WIDTH_PX = OPENING_PICTURE_WIDTH_PX

/** How far beyond the window tiles are drawn ahead, in page pixels. */
private const val PREFETCH_PX = 256

/** The cells of page [item] that touch the window (with a margin), from the list's layout and the pages' left edge [panX]. */
private fun visibleCells(info: LazyListLayoutInfo, item: LazyListItemInfo, panX: Float, widthPx: Int, pageW: Int, pageH: Int): List<TileCell> {
    val top = info.viewportStartOffset - item.offset
    val bottom = top + info.viewportSize.height
    val left = -panX
    val right = left + widthPx
    if (bottom <= 0 || top >= pageH || right <= 0 || left >= pageW) return emptyList()
    return TileGrid.cellsIn(
        pageW, pageH,
        (left - PREFETCH_PX).toInt(), top - PREFETCH_PX, (right + PREFETCH_PX).toInt(), bottom + PREFETCH_PX,
    )
}

@Composable
private fun PageItem(
    index: Int,
    pageCount: Int,
    widthPx: Int,
    pageW: Int,
    revision: Int,
    pageRevision: Int,
    estimateAspect: Float,
    sizes: MutableMap<Int, PageSize>,
    session: DocumentSession,
    state: ViewerState,
    listState: LazyListState,
    panX: () -> Float,
    selection: TextRange?,
    overlays: List<PageOverlay>,
    onLongPress: ((Int, Offset) -> Unit)?,
    onTap: (Int, Offset) -> Unit,
    onDoubleTap: (Int, Offset) -> Unit,
    /** F-43: the page's accessibility action "Marks on this page" (every page of a file that can have marks; the list says when there are none). Null: no such action. */
    onMarksAction: ((Int) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val colors = FoldmarkTheme.colors
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnDoubleTap by rememberUpdatedState(onDoubleTap)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val size = sizes[index]
    val heightPx = PageMath.heightPx(pageW, size ?: PageSize(1f, estimateAspect))
    val description = stringResource(R.string.viewer_page_description, index + 1, pageCount)
    val marksLabel = stringResource(R.string.marks_on_this_page)
    // The selected word is part of what a screen reader says for the page.
    val selectedDescription = selection?.let { stringResource(R.string.viewer_selected_word, it.text) }
    val cache = state.cache
    // The page's text in reading order (08 "Page content"): asked for when the page comes on screen and let go when it leaves (a page item lives only while the page is on
    // or near the screen), read and ordered off the main thread. Null while it loads, or when the engine could not read it: the page is then just "Page N of M".
    val reading by produceState<PageReading?>(initialValue = null, index, revision) {
        value = try {
            withContext(Dispatchers.Default) { ReadingOrder.of(session.pageText(index)) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
    }
    DisposableEffect(index, reading) {
        state.setColumns(index, reading?.columns ?: emptyList())
        onDispose { state.setColumns(index, emptyList()) }
    }
    val scannedDescription = stringResource(R.string.viewer_page_description_scanned, index + 1, pageCount)
    val cutDescription = stringResource(R.string.viewer_page_description_cut, index + 1, pageCount)
    // A page that cannot be drawn shows its own placeholder; Try again asks for it again. The other pages are not touched.
    var failed by remember(index, revision) { mutableStateOf(false) }
    var attempt by remember(index, revision) { mutableIntStateOf(0) }

    // Ask for the page size, then for a small preview, then for the tiles that touch the window. The effect is cancelled when the page scrolls far away,
    // and the tiles that are asked for follow the window: at a high zoom a page has hundreds of cells and only a few are seen.
    // The effect starts again when the cache was dropped (the app went to the background and came back), so the page is drawn again.
    LaunchedEffect(index, pageW, revision, pageRevision, cache.generation, attempt) {
        failed = false
        try {
            val pageSize = sizes[index] ?: session.pageSize(index).also { sizes[index] = it }
            val previewKey = TileKey(revision, index, TileKey.PREVIEW, 0, 0, pageRevision)
            // A page that does not fill its layout box (an extreme shape) is drawn inside it, tile by tile, and has no preview.
            val fit = PageMath.fit(pageW, pageSize)
            if (fit == null && !cache.contains(previewKey)) {
                val pw = PREVIEW_WIDTH_PX
                val ph = PageMath.heightPx(pw, pageSize).coerceAtMost(TileRequest.MAX_SIDE)
                val request = TileRequest(index, PageMath.scale(pw, pageSize), 0, 0, pw, ph)
                // a picture was drawn at this size as it opened (the check that it can be drawn): its first page's preview is that picture
                val opened = if (index == 0) session.takeOpeningPicture()?.takeIf { it.request == request } else null
                cache.put(previewKey, opened?.bitmap ?: session.renderTile(request))
                cache.dropSuperseded(previewKey)
            }
            val scale = fit?.scale ?: PageMath.scale(pageW, pageSize)
            snapshotFlow {
                val info = listState.layoutInfo
                val item = info.visibleItemsInfo.firstOrNull { it.index == index }
                if (item == null) emptyList() else visibleCells(info, item, panX(), widthPx, pageW, PageMath.heightPx(pageW, pageSize))
            }.distinctUntilChanged().collectLatest { cells ->
                for (cell in cells) {
                    val key = TileKey(revision, index, pageW, cell.column, cell.row, pageRevision)
                    if (cache.contains(key)) continue
                    if (fit == null) {
                        cache.put(key, session.renderTile(TileRequest(index, scale, cell.left, cell.top, cell.width, cell.height)))
                    } else {
                        val part = cellInsidePage(cell, fit) ?: continue // this cell lies outside the drawn page: nothing to ask for
                        cache.put(key, session.renderTile(TileRequest(index, scale, part.left - fit.offsetX, part.top - fit.offsetY, part.width, part.height)))
                    }
                    cache.dropSuperseded(key) // the new picture is there: the one it replaces (the page before its last edit) goes
                }
                cache.dropOlderThan(index, pageRevision) // every visible cell is new: the old pictures of cells out of view go too
                if (cells.isNotEmpty()) session.pageDrawn(index, pageRevision) // ink waits for this to take its own copy of a fresh stroke away
            }
        } catch (e: IOException) {
            // An engine that died is the reload's business (the pages are asked for again after it); any other failure is this page's: it shows its placeholder.
            if (e !is EngineDiedException) {
                failed = true
                state.firstPictureDone = true // a page that failed counts as the first picture: the large-file card must not wait for it for ever
            }
        } catch (_: IllegalStateException) {
            // The document was closed meanwhile.
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(with(density) { heightPx.toDp() })
            .clipToBounds()
            // The page is [pageW] wide whatever the window's width: the part beyond the window is placed off screen, by the pages' left edge.
            .layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints.fixed(pageW, heightPx))
                layout(constraints.maxWidth, heightPx) { placeable.place(IntOffset(panX().roundToInt(), 0)) }
            }
            .background(state.pageColors.paper(colors.page)) // F-20: a page whose pictures have not arrived is the colour of a drawn blank page, never white in Night
            .testTag(ViewerTags.page(index))
            .semantics {
                // the page is a node "Page N of M" whose children are its paragraphs, read in the order they are numbered (a page with no text says so)
                isTraversalGroup = true
                // a page whose text was cut short, or could not be sent at all, says that some text is missing; one with no text at all is a scanned image
                val read = reading
                contentDescription = when {
                    read == null -> description
                    read.truncated -> cutDescription
                    read.paragraphs.isEmpty() -> scannedDescription
                    else -> description
                }
                if (selectedDescription != null) stateDescription = selectedDescription
                // F-43 (cycle marks-in-reading): every page offers its marks as a list, without asking the engine ahead (TalkBack, Switch Access); a page with none says so
                if (onMarksAction != null) customActions = listOf(CustomAccessibilityAction(marksLabel) { onMarksAction(index); true })
            }
            // This block starts at the FIRST touch on the page and then lives on (its keys are only the page and whether it can be selected): what it reads of THIS composition must be read when a
            // gesture ends, not when the block started. The three handlers close over the page width and the pan of their own composition, so a plain capture kept the handlers of the first touch
            // and a long press or a tap after a zoom looked for the word or the link at the old zoom (found on the device by the review of the scrubber fix).
            .pointerInput(index, onLongPress != null) {
                detectTapGestures(
                    onTap = { offset -> currentOnTap(index, offset) },
                    onDoubleTap = { offset -> currentOnDoubleTap(index, offset) },
                    // A press that is held long is not a tap, selecting or not (a held press on a page that cannot be selected must not turn the bars off); with no
                    // handler detectTapGestures would call it a tap when the finger lifts.
                    onLongPress = { offset: Offset -> currentOnLongPress?.invoke(index, offset) },
                )
            },
    ) {
        if (failed) {
            PageFailed(index + 1, onTryAgain = { attempt++ }, onlyPage = pageCount == 1, modifier = Modifier.align(Alignment.Center))
            return@Box
        }
        // One invisible node per paragraph, over the paragraph's box, with its text and an explicit place in the reading order. Nothing is drawn and nothing takes a touch.
        val paragraphs = reading?.paragraphs
        val knownSize = sizes[index]
        if (!paragraphs.isNullOrEmpty() && knownSize != null) {
            val fit = PageMath.fit(pageW, knownSize)
            val scaleX = fit?.scale ?: (pageW / knownSize.widthPt)
            val scaleY = fit?.scale ?: (heightPx / knownSize.heightPt)
            val originX = fit?.offsetX?.toFloat() ?: 0f
            val originY = fit?.offsetY?.toFloat() ?: 0f
            paragraphs.forEachIndexed { i, p ->
                Box(
                    Modifier
                        .offset { IntOffset((originX + p.left * scaleX).roundToInt(), (originY + p.top * scaleY).roundToInt()) }
                        .size(with(density) { (p.width * scaleX).toDp() }.coerceAtLeast(1.dp), with(density) { (p.height * scaleY).toDp() }.coerceAtLeast(1.dp))
                        .semantics {
                            traversalIndex = i.toFloat()
                            text = AnnotatedString(p.text)
                        },
                )
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            cache.version // read, so a new tile redraws this page
            // F-20: the page colours, given to each draw of the page's own pixels (no layer, no second render)
            val pageFilter = state.pageColors.colorFilter
            val fit = sizes[index]?.let { PageMath.fit(pageW, it) }
            val previewImage = if (fit == null) cache.getOrStale(TileKey(revision, index, TileKey.PREVIEW, 0, 0, pageRevision)) else null
            if (previewImage != null) {
                drawImage(previewImage, dstSize = IntSize(pageW, heightPx), dstOffset = IntOffset.Zero, colorFilter = pageFilter)
            }
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == index }
            if (item != null) {
                for (cell in visibleCells(info, item, panX(), widthPx, pageW, heightPx)) {
                    val image = cache.getOrStale(TileKey(revision, index, pageW, cell.column, cell.row, pageRevision)) ?: continue
                    val at = if (fit == null) cell else (cellInsidePage(cell, fit) ?: continue)
                    drawImage(image, topLeft = Offset(at.left.toFloat(), at.top.toFloat()), colorFilter = pageFilter)
                }
            }
            // The selected word: a blue wash over its shape, from PDF points to the pixels of this page as drawn.
            val knownSize = sizes[index]
            if (selection != null && knownSize != null) {
                val sx = fit?.scale ?: (pageW / knownSize.widthPt)
                val sy = fit?.scale ?: (heightPx / knownSize.heightPt)
                val ox = fit?.offsetX?.toFloat() ?: 0f
                val oy = fit?.offsetY?.toFloat() ?: 0f
                for (q in selection.quads) {
                    val shape = Path().apply {
                        moveTo(ox + q.ulX * sx, oy + q.ulY * sy)
                        lineTo(ox + q.urX * sx, oy + q.urY * sy)
                        lineTo(ox + q.lrX * sx, oy + q.lrY * sy)
                        lineTo(ox + q.llX * sx, oy + q.llY * sy)
                        close()
                    }
                    drawPath(shape, SELECTION_COLOR)
                }
            }
            // The contributions of other modules, in the drawing order: search marks, then the selection, then ink. In page points, so they stay on their words at every zoom.
            if (overlays.isNotEmpty() && knownSize != null) {
                val space = PageSpace(fit?.scale ?: (pageW / knownSize.widthPt), fit?.scale ?: (heightPx / knownSize.heightPt), fit?.offsetX?.toFloat() ?: 0f, fit?.offsetY?.toFloat() ?: 0f, pageFilter, state.pageColors)
                for (overlay in overlays.sortedBy { it.layer.ordinal }) overlay.draw(this, index, space)
            }
        }
    }
}

/** The part of [cell] (a cell of the layout box) that lies on the drawn page [fit], as a cell of its own; null when it lies outside. */
private fun cellInsidePage(cell: TileCell, fit: PageFit): TileCell? {
    val left = maxOf(cell.left, fit.offsetX)
    val top = maxOf(cell.top, fit.offsetY)
    val right = minOf(cell.left + cell.width, fit.offsetX + fit.drawWidth)
    val bottom = minOf(cell.top + cell.height, fit.offsetY + fit.drawHeight)
    if (right <= left || bottom <= top) return null
    return TileCell(cell.column, cell.row, left, top, right - left, bottom - top)
}

/** The place at the centre of the window, from what the list shows now: the page, the point on it, and the zoom. Null while nothing is laid out. */
private fun currentPlace(list: LazyListState, sizes: Map<Int, PageSize>, widthPx: Int, estimateAspect: Float, zoom: ZoomState): Place? {
    val info = list.layoutInfo
    val items = info.visibleItemsInfo
    if (items.isEmpty()) return null
    val centre = info.viewportStartOffset + info.viewportSize.height / 2f
    val item = items.firstOrNull { centre >= it.offset && centre < it.offset + it.size } ?: items.minByOrNull { kotlin.math.abs(it.offset + it.size / 2f - centre) } ?: return null
    val z = zoom.zoom
    val w = pageWidthPx(widthPx, z)
    val pagePx = PageMath.heightPx(w, sizes[item.index] ?: PageSize(1f, estimateAspect))
    val centerY = ((centre - item.offset) * pagePx / item.size.coerceAtLeast(1) / pagePx).coerceIn(0f, 1f)
    val centerX = ZoomMath.fractionAt(widthPx / 2f, ZoomMath.clampPan(zoom.panX, w.toFloat(), widthPx.toFloat()), w.toFloat())
    return if (centerY.isNaN() || centerX.isNaN()) null else Place(item.index, centerX, centerY, z)
}

/** [value], except that while [hold] is true the value it had when [hold] began is kept (what stands above the pages waits for the end of a stroke). */
@Composable
private fun <T> heldWhile(hold: Boolean, value: T): T {
    // a plain holder, not state: nothing is written to a state object while composing (the reviewer's NIT-3 of page-still)
    val kept = remember { HeldValue(value) }
    if (!hold) kept.value = value
    return kept.value
}

private class HeldValue<T>(var value: T)

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.annotation.RestrictTo
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Constraints
import com.tworabbitssoftware.foldmark.ui.design.rememberKeyboardAcrossTurns
import kotlinx.coroutines.delay
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.HeldKeyboard
import com.tworabbitssoftware.foldmark.ui.design.clearOfSystemBars
import kotlin.math.roundToInt

/** Test tags of the page-navigation controls and the top bar. */
object NavigationTags {
    const val PILL = "page-pill"
    const val SCRUBBER = "page-scrubber"
    const val SCRUBBER_BUBBLE = "page-scrubber-bubble"
    const val JUMP_BACK = "jump-back"
    const val JUMP_BACK_DISMISS = "jump-back-dismiss"
    const val GO_SHEET = "go-to-page-sheet"
    const val GO_FIELD = "go-to-page-field"
    const val GO_BUTTON = "go-to-page-go"
    const val GO_ERROR = "go-to-page-error"
    const val GO_FIRST = "go-to-first"
    const val GO_LAST = "go-to-last"
    const val GO_BACK = "go-to-back"
    const val GO_CLOSE = "go-to-close"

    /** The jump buttons one under the other (a narrow window at a large font size, narrow-360 finding A). */
    const val GO_JUMPS_STACKED = "go-to-jumps-stacked"
    const val TOP_BAR = "top-bar"
    const val TOP_BAR_BACK = "top-bar-back"
    const val TOP_BAR_NAME = "top-bar-name"
    const val READ_ONLY_SIGN = "top-bar-read-only-sign"
}

/** The size of the scrubber handle's touch area, which is excluded from the Back gesture (F-12): 48 dp wide, 64 dp high. */
internal val SCRUBBER_AREA_WIDTH = 48.dp
internal val SCRUBBER_AREA_HEIGHT = 64.dp

private fun formatted(n: Int): String = java.text.NumberFormat.getIntegerInstance().format(n)

/** "4 / 12": the text of the page pill and of the scrubber's bubble, in one place, so that the two always say a page the same way (the page counter, F-12). */
@Composable
private fun pageCounterText(page: Int, pageCount: Int): String = stringResource(R.string.pill_text, formatted(page), formatted(pageCount))

/**
 * The two-tone focus ring of a control that floats over the page (design `state.focusRingOnPage`, 08): 3 dp of the bar colour inside, 2 dp of the text colour
 * outside, so that one of the two is seen against a light page and against a dark one. Drawn only while the control has the focus (keys, a switch, TalkBack). It
 * must be placed before whatever makes the control focusable (`clickable`).
 */
@Composable
internal fun Modifier.focusRingOnPage(cornerRadius: Dp): Modifier {
    val colors = FoldmarkTheme.colors
    var focused by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { focused = it.hasFocus }
        .drawWithContent {
            drawContent()
            if (focused) {
                val inside = 3.dp.toPx()
                val outside = 2.dp.toPx()
                val radius = cornerRadius.toPx()
                // the bar colour ring, just inside the edge
                drawRoundRect(
                    colors.bar, topLeft = Offset(inside / 2, inside / 2), size = Size(size.width - inside, size.height - inside),
                    cornerRadius = CornerRadius((radius - inside / 2).coerceAtLeast(0f)), style = Stroke(inside),
                )
                // the text colour ring, just outside it
                drawRoundRect(
                    colors.text, topLeft = Offset(-outside / 2, -outside / 2), size = Size(size.width + outside, size.height + outside),
                    cornerRadius = CornerRadius(radius + outside / 2), style = Stroke(outside),
                )
            }
        }
}

// ------------------------------------------------------------------------------------------------------------------------------- the page pill

/** How far the page pill stands above the bottom of the page area (the system bar is outside it): the column that holds the pill, the jump-back chip and the link notice ends this far up. */
internal val PAGE_PILL_BOTTOM_MARGIN = 12.dp

/**
 * **The room the page pill takes at the bottom of the page list** (the reviewer's NIT-1, rq-decb7d907422): the list ends this far above the system bar's end padding, so that the last page can be
 * scrolled clear of the pill and its bottom strip (a "Try again" button, a mark) can be reached. It is the pill's margin, its height (at least 48 dp, and the 24 sp its text takes at 200% text size
 * when that is more) and a gap of 8 dp. A constant for the list, so that the chip that comes and goes above the pill does not move the page.
 */
internal fun pagePillRoom(density: Density): Dp = with(density) { PAGE_PILL_BOTTOM_MARGIN + maxOf(48.dp, 24.sp.toDp()) + 8.dp }

/**
 * The page indicator ("4 / 12"): at least 32 dp high (it grows with its text: at 200% text size its 16 sp text is 32 sp), with a 48 dp touch area; a tap opens Go to page. Spoken name "Page 4 of 12. Go to page" (C4). It stays when the bars are
 * hidden.
 */
@Composable
internal fun PagePill(page: Int, pageCount: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val spoken = stringResource(R.string.pill_spoken, formatted(page), formatted(pageCount))
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .minimumInteractiveComponentSize() // 48 dp touch area around the pill
            .heightIn(min = 32.dp) // a minimum, not a fixed height: at 200% text size a fixed 32 dp clipped the text (the reviewer's MIN-1, rq-b39a12c659cd)
            .widthIn(min = 64.dp)
            .focusRingOnPage(16.dp)
            .background(colors.bar, shape)
            .border(1.dp, colors.border, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = spoken }
            .testTag(NavigationTags.PILL)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            pageCounterText(page, pageCount), color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}

/**
 * How long the scrubber's bubble stays after the drag has ended ([BUBBLE_STAYS_MILLIS]), and how long its fade takes ([BUBBLE_FADE_MILLIS]). With Remove animations (animator scale 0) Compose ends the fade at once, as
 * F-12 asks; [animationsRemoved] makes the fade 0 ms here too, so that it holds even where the composition's own scale is not read from the setting.
 */
internal const val BUBBLE_STAYS_MILLIS = 600L
internal const val BUBBLE_FADE_MILLIS = 150

/**
 * True when the phone's "Remove animations" setting is on (the animator duration scale is 0, 08): nothing decorative moves then, so the bubble goes without its fade. Read when the bubble starts to go, so a
 * change of the setting applies at once.
 */
private fun animationsRemoved(context: android.content.Context): Boolean =
    android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** The space between the handle's touch area and the bubble to its start side. */
private val BUBBLE_GAP = 4.dp

/**
 * The bubble beside the scrubber's handle while it is dragged: the page pill's looks (the bar colour, the border, 16 dp corners, 16 sp semibold text in Inter) and its format ("12 / 80"), saying the page the
 * drag would land on. **It takes no touches and TalkBack does not see it** (the handle is already a slider whose value is "Page N of M"; the bubble would only say it twice). Its height is a minimum, not a fixed
 * height, so at 200% text it grows with its text.
 */
@Composable
private fun ScrubberBubble(page: Int, pageCount: Int, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val shape = RoundedCornerShape(16.dp)
    val label = pageCounterText(page, pageCount)
    Box(
        modifier
            .heightIn(min = 32.dp)
            .widthIn(min = 64.dp)
            .background(colors.bar, shape)
            .border(1.dp, colors.border, shape)
            // one node that carries its text for a test, is hidden from accessibility (TalkBack and the other services do not get it) and has no action
            .clearAndSetSemantics {
                testTag = NavigationTags.SCRUBBER_BUBBLE
                text = AnnotatedString(label)
                hideFromAccessibility()
            }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ------------------------------------------------------------------------------------------------------------------------ the jump-back control

/** "Back to page 3" with a cross to dismiss it (F-12): shows only after a jump. Both parts have a 48 dp touch area and the two-tone focus ring. */
@Composable
internal fun JumpBackChip(page: Int, onBack: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val label = stringResource(R.string.jump_back, formatted(page))
    val dismissLabel = stringResource(R.string.jump_back_dismiss)
    val shape = RoundedCornerShape(24.dp)
    Row(modifier.background(colors.chip, shape), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .minimumInteractiveComponentSize()
                .heightIn(min = 40.dp)
                .focusRingOnPage(24.dp)
                .clickable(role = Role.Button, onClick = onBack)
                .semantics { contentDescription = label }
                .testTag(NavigationTags.JUMP_BACK)
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Canvas(Modifier.size(20.dp)) { undoArrow(colors.onChip) }
            Text(label, color = colors.onChip, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clearAndSetSemantics { })
        }
        Box(
            Modifier
                .minimumInteractiveComponentSize()
                .focusRingOnPage(24.dp)
                .clickable(role = Role.Button, onClick = onDismiss)
                .semantics { contentDescription = dismissLabel }
                .testTag(NavigationTags.JUMP_BACK_DISMISS)
                .padding(end = 8.dp),
            contentAlignment = Alignment.Center,
        ) { Canvas(Modifier.size(18.dp)) { cross(colors.onChip) } }
    }
}

// --------------------------------------------------------------------------------------------------------------------------------- the scrubber

/**
 * The scrubber (F-12): a handle on the end edge that is dragged to move through the document. **Its 48 × 64 dp touch area is excluded from the system Back gesture**, so
 * that a drag that starts at the screen edge never goes back; TalkBack sees a slider (adjustable) whose value is the page ("Page 12 of 80").
 *
 * [progress] is where the handle is when it is not being dragged (0 to 1 over the document); [onScrub] is told the page (0-based) under the handle while it is dragged,
 * and by TalkBack's adjust actions.
 *
 * While the scrubber is dragged, a bubble beside the handle shows the page it would go to (operator request, 2026-11-19). The bubble is to the handle's start side (to its left, or to its right in a
 * right-to-left language), centred on the handle and kept inside the track at the top and the bottom; it stays for [BUBBLE_STAYS_MILLIS] after the drag has ended and then fades out. The handle's
 * own touch area and its exclusion from the Back gesture are not changed by it. The bubble **takes no touches** (a tap where it shows goes to what is beneath it), and with the phone's "Remove animations"
 * setting on it goes without the fade.
 *
 * Restricted to this module (`RestrictTo(LIBRARY)`: Lint refuses a call from another module's code). It is public in the bytecode only so that the app's instrumented test
 * ([com.tworabbitssoftware.foldmark.ScrubberDragTest]) can show the handle alone, where the progress is the one thing that changes (this module has no instrumented tests of its own).
 */
@RestrictTo(RestrictTo.Scope.LIBRARY)
@Composable
fun Scrubber(page: Int, pageCount: Int, progress: () -> Float, onScrub: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val density = LocalDensity.current
    val handleHeight = SCRUBBER_AREA_HEIGHT
    val spoken = stringResource(R.string.scrubber_spoken, formatted(page + 1), formatted(pageCount))
    val stateText = stringResource(R.string.scrubber_state, formatted(page + 1), formatted(pageCount))
    BoxWithConstraints(modifier.fillMaxHeight().width(SCRUBBER_AREA_WIDTH)) {
        val travelPx = with(density) { (maxHeight - handleHeight).toPx() }.coerceAtLeast(1f)
        var dragging by remember { mutableStateOf(false) }
        var dragProgress by remember { mutableStateOf(0f) }
        // The drag's coroutine is started once (its keys are only the page count and the travel) and then lives on while the reader scrolls: what it reads of THIS composition must be read when it is
        // used, not when it started. A plain `progress` captured at the start is the progress of the moment the document opened (usually 0), and the handle jumped to the top as soon as a press passed
        // the touch slop (the operator's report on APK 11). `onScrub` is the same: a lambda of an older composition.
        val currentProgress by rememberUpdatedState(progress)
        val currentOnScrub by rememberUpdatedState(onScrub)
        val shown = { if (dragging) dragProgress else currentProgress() }
        // the bubble: up while dragging and for a moment after, then it fades; its page is the one the drag would land on (what the drag leaves, until it is gone)
        var bubbleUp by remember { mutableStateOf(false) }
        LaunchedEffect(dragging) {
            if (dragging) bubbleUp = true else if (bubbleUp) {
                delay(BUBBLE_STAYS_MILLIS)
                bubbleUp = false
            }
        }
        val context = LocalContext.current
        // with "Remove animations" on the bubble goes at once (after the same 0.6 s), not with a fade
        val fadeMillis = remember(bubbleUp) { if (bubbleUp || animationsRemoved(context)) 0 else BUBBLE_FADE_MILLIS }
        val bubbleAlpha by animateFloatAsState(if (bubbleUp) 1f else 0f, tween(fadeMillis), label = "scrubber bubble")
        Box(
            Modifier
                .offset { IntOffset(0, (shown() * travelPx).roundToInt()) }
                .size(SCRUBBER_AREA_WIDTH, handleHeight)
                // the area Android must not take for the Back gesture: the handle's own 48 x 64 dp, wherever it is
                .systemGestureExclusion()
                .focusRingOnPage(12.dp)
                .pointerInput(pageCount, travelPx) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragging = true
                            dragProgress = currentProgress()
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, amount ->
                        change.consume()
                        dragProgress = (dragProgress + amount / travelPx).coerceIn(0f, 1f)
                        currentOnScrub(ScrubberMath.pageAt(dragProgress, pageCount))
                    }
                }
                .semantics {
                    contentDescription = spoken
                    stateDescription = stateText
                    // a slider for TalkBack: adjustable, its value the page
                    progressBarRangeInfo = ProgressBarRangeInfo(current = (page + 1).toFloat(), range = 1f..pageCount.toFloat().coerceAtLeast(1f), steps = (pageCount - 2).coerceAtLeast(0))
                    setProgress { value ->
                        onScrub((value.roundToInt() - 1).coerceIn(0, pageCount - 1))
                        true
                    }
                }
                .testTag(NavigationTags.SCRUBBER),
            contentAlignment = Alignment.CenterEnd,
        ) {
            // the tab drawn at the edge (design S-02): 24 dp wide, 56 dp high, with an up and a down chevron
            Canvas(Modifier.size(width = 28.dp, height = 56.dp)) {
                drawRoundRect(colors.bar, cornerRadius = CornerRadius(16.dp.toPx()))
                drawRoundRect(colors.outline, cornerRadius = CornerRadius(16.dp.toPx()), style = Stroke(1.dp.toPx()))
                chevron(colors.text, up = true, centreY = size.height * 0.34f)
                chevron(colors.text, up = false, centreY = size.height * 0.66f)
            }
        }
        if (bubbleUp || bubbleAlpha > 0f) {
            val gapPx = with(density) { BUBBLE_GAP.roundToPx() }
            ScrubberBubble(
                page = ScrubberMath.pageAt(dragProgress, pageCount) + 1, pageCount = pageCount,
                // the layout of this box is the whole track; the bubble is measured with room enough and put to the handle's start side, centred on the handle and inside the track
                modifier = Modifier.graphicsLayer { alpha = bubbleAlpha }.layout { measurable, constraints ->
                    val placeable = measurable.measure(Constraints())
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val handleCentrePx = shown() * travelPx + handleHeight.toPx() / 2f
                        val y = (handleCentrePx - placeable.height / 2f).roundToInt().coerceIn(0, (constraints.maxHeight - placeable.height).coerceAtLeast(0))
                        placeable.placeRelative(-gapPx - placeable.width, y)
                    }
                },
            )
        }
    }
}

// --------------------------------------------------------------------------------------------------------------------------------- Go to page

/**
 * SH-09 Go to page: a number field with the page count, Go, First page, "Back to page N" (while there is a step to go back) and Last page. An out-of-range number shows
 * "There's no page 15. This document has pages 1 to 12." and the sheet **stays open** with the view where it was. [onGo] gets a page (0-based).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GoToPageSheet(
    currentPage: Int,
    pageCount: Int,
    backPage: Int?,
    onGo: (Int) -> Unit,
    onFirst: () -> Unit,
    onLast: () -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FoldmarkTheme.colors
    val title = stringResource(R.string.go_title)
    // SH-09: the typed number is kept through a turn or a fold (06), with the cursor
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var outOfRange by remember { mutableStateOf<GoToPageInput.OutOfRange?>(null) }
    val focus = remember { FocusRequester() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    fun go() {
        when (val input = GoToPage.parse(field.text, pageCount)) {
            is GoToPageInput.Valid -> onGo(input.page)
            is GoToPageInput.OutOfRange -> outOfRange = input
            GoToPageInput.Empty -> Unit
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.bar,
        contentColor = colors.text,
        // the drag handle is 48 dp wide (Material's own is 32 dp, a touch target the Accessibility Test Framework refuses: WO-24, F-86)
        dragHandle = { BottomSheetDefaults.DragHandle(width = 48.dp) },
        // only the status bar is kept clear of at the top: the sheet itself reaches the window's bottom edge and its content keeps above the navigation bar (navigationBarsPadding below). With Material's default
        // bottom inset the sheet ended 24 dp above the screen's edge at 200% text on a phone, and the scrim, a full-width button, showed there as a strip 24 dp high (WO-24 fix round 2, FIX-1)
        contentWindowInsets = { WindowInsets.statusBars },
        modifier = Modifier.testTag(NavigationTags.GO_SHEET).semantics { paneTitle = title },
    ) {
        // The content scrolls: in landscape with the keyboard up the sheet has little height left (half the window), and a column that does not scroll gives its
        // children zero height (rq-99bded273f0f MAJ-1). On a wide sheet the field, Go and the jump buttons share one row, so the field and Go stay above the keyboard
        // without any scrolling; the message and the rest are reached by scrolling, and the message is brought into view when it appears.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
        // At a large font size (the lead's 200 % check) the labels no longer fit in one row beside the field and Go: they get a row of their own.
        val wide = maxWidth >= WIDE_SHEET && androidx.compose.ui.platform.LocalDensity.current.fontScale < LARGE_TEXT_SCALE
        val sheetWidth = maxWidth
        Column(
            // the keyboard first (imePadding takes the navigation bar's share when it is up), then the scroll, then the navigation bar: the sheet's own insets no longer hold the keyboard (WO-24 fix round 3)
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val closeLabel = stringResource(R.string.go_close)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f, fill = false)) {
                    Text(title, color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                    Text(stringResource(R.string.go_you_are_on, formatted(currentPage + 1), formatted(pageCount)), color = colors.muted, fontSize = 14.sp)
                }
                Box(
                    Modifier
                        .minimumInteractiveComponentSize()
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .semantics { contentDescription = closeLabel }
                        .testTag(NavigationTags.GO_CLOSE),
                    contentAlignment = Alignment.Center,
                ) { Canvas(Modifier.size(20.dp)) { cross(colors.text) } }
            }
            val fieldName = stringResource(R.string.go_field_label)
            Text(fieldName, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clearAndSetSemantics { })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                val across = rememberKeyboardAcrossTurns() // here, in the sheet's own window (K10)
                HeldKeyboard(across) {
                    OutlinedTextField(
                        value = field,
                        onValueChange = {
                            // digits only; a new entry takes the old message away
                            val digits = it.text.filter { c -> c in '0'..'9' }.take(9)
                            if (digits != field.text) outOfRange = null
                            field = if (digits == it.text) it else it.copy(text = digits)
                        },
                        singleLine = true,
                        isError = outOfRange != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { go() }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colors.field, unfocusedContainerColor = colors.field, errorContainerColor = colors.field,
                            focusedBorderColor = colors.accent, unfocusedBorderColor = colors.outline, errorBorderColor = colors.danger,
                            focusedTextColor = colors.text, unfocusedTextColor = colors.text, errorTextColor = colors.text,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(if (wide) 1.3f else 1f).focusRequester(focus).then(across.modifier).testTag(NavigationTags.GO_FIELD).semantics { contentDescription = fieldName },
                    )
                }
                Button(onClick = { go() }, modifier = Modifier.heightIn(min = 56.dp).testTag(NavigationTags.GO_BUTTON)) { Text(stringResource(R.string.go_go)) }
                if (wide) JumpButtons(backPage, onFirst, onBack, onLast)
            }
            outOfRange?.let { bad ->
                val message = stringResource(R.string.go_out_of_range, formatted(bad.entered.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()), formatted(bad.pages))
                val visible = remember { BringIntoViewRequester() }
                LaunchedEffect(bad) { visible.bringIntoView() }
                Row(
                    Modifier.bringIntoViewRequester(visible).testTag(NavigationTags.GO_ERROR).semantics {
                        liveRegion = LiveRegionMode.Assertive
                        error(message)
                    },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(message, color = colors.danger, fontSize = 14.sp)
                }
            }
            // the labels wrap and the three buttons stand as tall as the tallest (spec 08: layouts reflow, nothing is cut off); when side by side a label would break inside a word or need more than two
            // lines (a 360 dp phone at 200% text: "Firs|t", "Bac|k to|pag|e 21"), the buttons stand one under the other, full width (narrow-360, finding A)
            if (!wide) {
                val labels = listOfNotNull(stringResource(R.string.go_first_page), backPage?.let { stringResource(R.string.jump_back, formatted(it + 1)) }, stringResource(R.string.go_last_page))
                if (jumpButtonsFitInARow(sheetWidth - 40.dp, labels)) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) { JumpButtons(backPage, onFirst, onBack, onLast, stretch = true) }
                } else {
                    Column(Modifier.fillMaxWidth().testTag(NavigationTags.GO_JUMPS_STACKED), verticalArrangement = Arrangement.spacedBy(8.dp)) { StackedJumpButtons(backPage, onFirst, onBack, onLast) }
                }
            }
            if (backPage != null) Text(stringResource(R.string.go_footer, formatted(backPage + 1)), color = colors.muted, fontSize = 14.sp)
        }
        }
    }
}

/** A sheet at least this wide (a phone in landscape, an unfolded one) puts the field, Go and the jump buttons in one row. */
private val WIDE_SHEET = 520.dp

/** From this font scale on, the jump buttons leave the field's row. */
private const val LARGE_TEXT_SCALE = 1.3f

/** The gap between two jump buttons side by side. */
private val JUMP_GAP = 8.dp

/**
 * Whether the jump buttons can share a row [rowWidth] wide: each label, in its equal share less the button's own side padding, keeps every word whole and needs at most two lines. Measured with the
 * buttons' own text style, so it follows the font size.
 */
@Composable
private fun jumpButtonsFitInARow(rowWidth: Dp, labels: List<String>): Boolean {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
    val sides = ButtonDefaults.ContentPadding.calculateLeftPadding(direction) + ButtonDefaults.ContentPadding.calculateRightPadding(direction)
    val textPx = with(density) { ((rowWidth - JUMP_GAP * (labels.size - 1)) / labels.size - sides).toPx() }.toInt()
    return remember(labels, textPx, style, density) {
        textPx > 0 && labels.all { label ->
            label.split(' ').filter { it.isNotEmpty() }.all { word -> measurer.measure(word, style, softWrap = false, maxLines = 1).size.width <= textPx } &&
                measurer.measure(label, style, constraints = Constraints(maxWidth = textPx)).lineCount <= 2
        }
    }
}

/** The jump buttons one under the other, full width, at least 48 dp high (a narrow window at a large font size). */
@Composable
private fun StackedJumpButtons(backPage: Int?, onFirst: () -> Unit, onBack: () -> Unit, onLast: () -> Unit) {
    val each = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    OutlinedButton(onClick = onFirst, modifier = each.testTag(NavigationTags.GO_FIRST)) { Text(stringResource(R.string.go_first_page)) }
    if (backPage != null) {
        OutlinedButton(onClick = onBack, modifier = each.testTag(NavigationTags.GO_BACK)) { Text(stringResource(R.string.jump_back, formatted(backPage + 1))) }
    }
    OutlinedButton(onClick = onLast, modifier = each.testTag(NavigationTags.GO_LAST)) { Text(stringResource(R.string.go_last_page)) }
}

/** First page, "Back to page N" (while there is a step) and Last page: equal shares of the row they are in. */
@Composable
private fun RowScope.JumpButtons(backPage: Int?, onFirst: () -> Unit, onBack: () -> Unit, onLast: () -> Unit, stretch: Boolean = false) {
    val tall = if (stretch) Modifier.fillMaxHeight() else Modifier
    OutlinedButton(onClick = onFirst, modifier = Modifier.weight(1f).then(tall).heightIn(min = 56.dp).testTag(NavigationTags.GO_FIRST)) {
        Text(stringResource(R.string.go_first_page), maxLines = 2)
    }
    if (backPage != null) {
        OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f).then(tall).heightIn(min = 56.dp).testTag(NavigationTags.GO_BACK)) {
            Text(stringResource(R.string.jump_back, formatted(backPage + 1)))
        }
    }
    OutlinedButton(onClick = onLast, modifier = Modifier.weight(1f).then(tall).heightIn(min = 56.dp).testTag(NavigationTags.GO_LAST)) {
        Text(stringResource(R.string.go_last_page), maxLines = 2)
    }
}

// -------------------------------------------------------------------------------------------------------------------------------- the top bar

/**
 * The top bar of the reading screen (S-02): Back to files, the document's name, and, **while the document is read-only, the lasting "Read-only" sign** (04,
 * "Notices": it stays after the read-only note is closed; spoken as "Read-only document. Changes can't be saved into this file."). The Document menu button goes in
 * [trailing]. The bar lies under the status bar's inset and keeps clear of a side bar or a cutout; above the pages, it follows the reading-place rule: the pages move by
 * exactly its height when it appears or goes.
 *
 * **From 130 % text the name gets its own row** under Back and the actions (08, "Text size": "the file name gets its own row", Q-15): at 200 % on a 360 dp phone the actions take the whole row and the name
 * was left with ".." (tk-e45fe52fbcbd). The name keeps one line there, cut with an ellipsis only when it is longer than the whole bar; TalkBack still reads Back, then the name, then the actions.
 */
@Composable
fun DocumentTopBar(
    name: String,
    readOnly: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    val colors = FoldmarkTheme.colors
    val backLabel = stringResource(R.string.topbar_back)
    val signText = stringResource(R.string.topbar_read_only)
    val signSpoken = stringResource(R.string.topbar_read_only_spoken)
    val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
    // the name and the "Read-only" sign: beside Back and the actions, or (large text) on a row of their own
    val nameAndSign: @Composable (Modifier) -> Unit = { rowModifier ->
        Row(rowModifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                name, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).testTag(NavigationTags.TOP_BAR_NAME).semantics { heading() },
            )
            if (readOnly) {
                // a separate text node with its own spoken name: TalkBack reaches it on its own and says what the sign means
                Text(
                    signText, color = colors.onChip, fontSize = 13.sp,
                    modifier = Modifier
                        .background(colors.chip, RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .testTag(NavigationTags.READ_ONLY_SIGN)
                        .semantics { contentDescription = signSpoken },
                )
            }
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(colors.bar)
            .statusBarsPadding()
            .clearOfSystemBars(WindowInsetsSides.Horizontal)
            .testTag(NavigationTags.TOP_BAR)
            .semantics { isTraversalGroup = true },
    ) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(56.dp)
                    .clickable(role = Role.Button, onClick = onBack)
                    .semantics { contentDescription = backLabel; if (largeText) traversalIndex = -2f }
                    .testTag(NavigationTags.TOP_BAR_BACK),
                contentAlignment = Alignment.Center,
            ) { Canvas(Modifier.size(24.dp)) { backChevron(colors.text) } }
            if (largeText) Spacer(Modifier.weight(1f)) else nameAndSign(Modifier.weight(1f))
            Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) { trailing() }
        }
        // the name's row is a traversal group, so that its index orders it as one unit: Compose ignores an index on a plain Row (it is left out of the order and its children keep their own, 0), and TalkBack
        // then read the name after the actions (the review's MINOR-1, rq-b10004fcaf39)
        if (largeText) nameAndSign(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).semantics { isTraversalGroup = true; traversalIndex = -1f })
    }
}

// ------------------------------------------------------------------------------------------------------------------------------------- icons

private fun DrawScope.line(@Suppress("UNUSED_PARAMETER") color: Color, width: Float = 2.dp.toPx()) = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.backChevron(color: Color) {
    val w = size.width
    val h = size.height
    val path = Path().apply {
        moveTo(w * 0.62f, h * 0.2f)
        lineTo(w * 0.3f, h * 0.5f)
        lineTo(w * 0.62f, h * 0.8f)
    }
    drawPath(path, color, style = line(color))
}

internal fun DrawScope.cross(color: Color) {
    val w = size.width
    val h = size.height
    drawLine(color, Offset(w * 0.2f, h * 0.2f), Offset(w * 0.8f, h * 0.8f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.8f, h * 0.2f), Offset(w * 0.2f, h * 0.8f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
}

private fun DrawScope.undoArrow(color: Color) {
    val w = size.width
    val h = size.height
    val path = Path().apply {
        moveTo(w * 0.25f, h * 0.38f)
        lineTo(w * 0.25f, h * 0.12f)
        moveTo(w * 0.25f, h * 0.38f)
        lineTo(w * 0.5f, h * 0.38f)
        moveTo(w * 0.25f, h * 0.38f)
        cubicTo(w * 0.45f, h * 0.2f, w * 0.85f, h * 0.3f, w * 0.85f, h * 0.62f)
        cubicTo(w * 0.85f, h * 0.85f, w * 0.6f, h * 0.9f, w * 0.45f, h * 0.88f)
    }
    drawPath(path, color, style = line(color))
}

private fun DrawScope.chevron(color: Color, up: Boolean, centreY: Float) {
    val w = size.width
    val d = 4.dp.toPx()
    val path = Path().apply {
        moveTo(w * 0.5f - 5.dp.toPx(), centreY + if (up) d / 2 else -d / 2)
        lineTo(w * 0.5f, centreY + if (up) -d / 2 else d / 2)
        lineTo(w * 0.5f + 5.dp.toPx(), centreY + if (up) d / 2 else -d / 2)
    }
    drawPath(path, color, style = line(color))
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.HeldKeyboard
import com.tworabbitssoftware.foldmark.ui.design.clearOfSystemBars
import com.tworabbitssoftware.foldmark.ui.design.rememberKeyboardAcrossTurns
import kotlinx.coroutines.flow.collectLatest

/** Test tags of the opening dialogs (D-01, D-04). */
object OpeningTags {
    const val PASSWORD_DIALOG = "password-dialog"
    const val PASSWORD_FIELD = "password-field"
    const val PASSWORD_SHOW = "password-show"
    const val PASSWORD_OPEN = "password-open"
    const val PASSWORD_CANCEL = "password-cancel"
    const val PASSWORD_WRONG = "password-wrong"
    /** The short "Wrong password" in the field of a short layout (hidden from accessibility: the field's error and the live note say it); a tag so a test can still find where it is. */
    const val PASSWORD_WRONG_SHORT = "password-wrong-short"
    const val PASSWORD_RESTORE_NOTE = "password-restore-note"
    const val CANNOT_OPEN ="cannot-open-dialog"
    const val CANNOT_OPEN_CLOSE = "cannot-open-close"
    const val CANNOT_OPEN_PICK = "cannot-open-pick-another"
    const val REPAIRED_NOTICE = "repaired-notice"
    const val REPAIRED_OK = "repaired-ok"
    const val READ_ONLY_OK = "read-only-ok"
    const val OFFICE_NOTICE = "office-notice"
    const val OFFICE_OK = "office-ok"
    const val OFFICE_TEXT = "office-notice-text"
    /** D-04's reason text (the words, for a test that reads them). */
    const val CANNOT_OPEN_REASON = "cannot-open-reason"
    const val OPENING_CARD = "opening-card"
    const val OPENING_CANCEL = "opening-cancel"
    const val OPENING_COPYING = "opening-copying"
    /** The file's name at the top of the "Opening…" screen. */
    const val OPENING_NAME = "opening-name"
    /** The first page's placeholder on the "Opening…" screen (while a copy is made: the empty room where it will be). */
    const val OPENING_PAGE = "opening-page"
    /** The progress bar of a loading card. */
    const val PROGRESS = "loading-progress"
}

/**
 * True while the room above the keyboard is too short for a dialog's card to stand whole (a phone held sideways with the keyboard up: about 70 to 110 dp are left). A dialog with a field then lays its field
 * and its buttons out in one row, so both are in view (D-01 round 2, landscape).
 */
internal val LocalShortDialog = compositionLocalOf { false }

/**
 * What a dialog with a field asks the scaffold to keep in view once the keyboard has settled: where [whole] (the field, its note and its buttons) is when the room is enough, where the [field] row is when it
 * is short. Set by the dialog that has them (their layout coordinates, from which the scaffold scrolls the card).
 */
internal class DialogKeyPart {
    var whole: androidx.compose.ui.layout.LayoutCoordinates? = null
    var field: androidx.compose.ui.layout.LayoutCoordinates? = null
}

internal val LocalDialogKeyPart = compositionLocalOf<DialogKeyPart?> { null }

/** Under this much room above the keyboard (and below the bars) the card is "short" ([LocalShortDialog]): the stacked field, hint and buttons need about 160 dp. */
private val ShortDialogRoom = 220.dp

/**
 * A window under this height (06's "compact height": a phone held sideways) gives the field the room first: the title bar gives way, the field is scrolled to the top of the room before the keyboard
 * comes, and D-01's explanation goes under its field (still read right after the title). All of this applies on every Android version, Android 10 included; only the wait for a settled keyboard
 * (see [KEYBOARD_SETTLED_MILLIS]) is Android 11 and later.
 */
private val SHORT_WINDOW = 480.dp

private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** The keyboard has not changed for this long: it has settled (its slide takes about 300 ms on Android 11 and later). Only then is the card moved, so a touch never meets a button that is still moving. */
private const val KEYBOARD_SETTLED_MILLIS = 250L

/** The empty space around a dialog's card, on every side. */
private val CARD_PADDING = 24.dp

/**
 * How much of the window's height the soft keyboard takes when it is up and upright, for the life of the process: before the card knows it, a typical keyboard (the one of pdf-phone-360, 41 %, with a little
 * over); after the first time a keyboard has stood settled under a dialog, what it measured ([DialogScaffold]).
 */
private object KeyboardShare {
    @Volatile var share = 0.42f
}

/**
 * The dim layer and the white card of a dialog over an empty viewer (the file's name sits behind it, as in the design). [hasField] is true for a dialog with a text field (the password form): the keyboard comes
 * under it, and the card then keeps its field clear of the keyboard and of the status bar (below).
 */
@Composable
private fun DialogScaffold(fileName: String, tag: String, title: String, hasField: Boolean = false, content: @Composable () -> Unit) {
    val colors = FoldmarkTheme.colors
    val density = androidx.compose.ui.platform.LocalDensity.current
    val shortWindow = with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() } < SHORT_WINDOW
    // In a taller window the framework's title bar stays and lies over the top of the window (as over the "Opening…" screen): the file's name and the card keep below it
    val barsBottom = rememberBarsBottomPx()
    var screenTop by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val barsPx = if (shortWindow) 0 else (barsBottom - screenTop).coerceAtLeast(0)
    Box(Modifier.fillMaxSize().background(colors.bg).onGloballyPositioned { screenTop = it.positionOnScreen().y.toInt() }) {
        // In a short window the title bar gives way (below), so the top of this Box is the top of the screen: the name then keeps below the status bar and clear of a side bar or a cutout (it lay over the
        // status bar's clock on a 360 dp phone held sideways, tk-f0b950741934).
        Text(
            fileName, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .then(if (shortWindow) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)) else Modifier.padding(top = with(density) { barsPx.toDp() }))
                .padding(start = 20.dp, top = 16.dp),
        )
        // The keyboard must not cover the buttons and the wrong-password message: the card moves up with it and scrolls when the window is too small. The
        // navigation bar (at the bottom, or at a side in landscape) and a cutout are kept clear too: the dim layer is under them, the card is not.
        // Below Android 11 `imePadding` gets nothing (the window is not resized for the keyboard, it only pans): the card is lifted by the keyboard's height measured from the window's visible area
        // ([rememberLegacyKeyboardPadding]), for this dialog only; no window-wide soft-input change (it once made the password never arrive, D-01 on Android 10)
        val legacyKeyboard = rememberLegacyKeyboardPadding()
        val scroll = rememberScrollState()
        // A phone held sideways (tk-35fd466e3ad3, a 360 dp phone: about 97 dp between the status bar and the keyboard) had no room left for the field:
        // (1) the framework's title bar ("Foldmark") stays over the top of the window: in a short window it gives way while this dialog shows, as it does while a document shows;
        // (2) when the keyboard comes, Android lifts the whole window until the focused field clears it (whatever the window's soft-input mode: measured on pdf-phone-360), and the lift
        //     stays while the keyboard is up. This card brings the field into view only once the keyboard has settled, so the lift came on top of it and the field ended above the top of the
        //     screen. In a short window the field is therefore put at the top of the room BEFORE the keyboard comes, which keeps any lift small; a lift that still comes is undone once the keyboard has settled (below).
        // This short-window part (the title bar giving way, the scroll before the keyboard, the explanation under the field) applies on Android 10 as well; only the change to the keyboard-settled
        // wait below (a height already seen counts as settled) is Android 11 and later, since Android 10's keyboard does not slide and is never waited for.
        val context = androidx.compose.ui.platform.LocalContext.current
        val view = androidx.compose.ui.platform.LocalView.current
        val activity = remember(context) { context.findActivity() }
        if (activity != null) {
            DisposableEffect(activity, shortWindow) {
                val bar = activity.actionBar
                val hidden = shortWindow && bar != null && bar.isShowing
                if (hidden) bar?.hide()
                onDispose { if (hidden) bar?.show() }
            }
        }
        val topInset = androidx.compose.runtime.rememberUpdatedState(WindowInsets.safeDrawing.getTop(density))
        // how much room the scrolling area has (what is left above the keyboard, below the bars): a short one makes the card "short" (see [LocalShortDialog])
        var roomPx by remember { androidx.compose.runtime.mutableIntStateOf(Int.MAX_VALUE) }
        val short = roomPx < with(density) { ShortDialogRoom.roundToPx() }
        // Is the card taller than the room the keyboard will leave? Then the field is put at the top of the room BEFORE the keyboard comes, as in a short window (3): at a large text size the explanation is long,
        // the field sits low in the card, the keyboard would cover it, and Android lifted the whole window until the field cleared the keyboard, which left the field half under the status bar and the explanation
        // cut by it (200 % text on a 360 dp phone, tk-e45fe52fbcbd; lesson kn-199802e50f2b). The room the keyboard leaves is the window's height less the keyboard's share of it ([KeyboardShare]) less where the scrolling
        // area starts. A card that fits (normal text size) is not moved at all.
        var cardPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
        var rootHeightPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
        var viewportTopPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
        val keyboardGuessPx = (rootHeightPx * KeyboardShare.share).toInt()
        // the card with the 24 dp of padding above and below it, which must fit too: a card that misses fitting by less than those 48 dp is scrolled before the keyboard as well
        val cardAndPaddingPx = cardPx + with(density) { (CARD_PADDING * 2).roundToPx() }
        val tallerThanRoom = hasField && rootHeightPx > 0 && cardAndPaddingPx > rootHeightPx - keyboardGuessPx - viewportTopPx
        val preScroll = shortWindow || tallerThanRoom
        // Scrolling needs room to scroll: the card still fits the area while the keyboard is down, so it gets the keyboard's height as empty space under it, and the field can go to the top
        val spaceUnder = if (tallerThanRoom && !shortWindow) with(density) { keyboardGuessPx.toDp() } else 0.dp
        // The card is taller than what is left above the keyboard, so it scrolls. Once the keyboard has SETTLED (not on every frame of its slide: a touch during the slide met a moving button), the
        // field and the buttons are scrolled into the scrolling area (a touch outside it does not reach the button), at once and in the card's own coordinates: the window's pan on Android 10 moves what is
        // on the screen without a layout, so the screen's coordinates are not used. A dialog with no field has no key part.
        val keyPart = remember { DialogKeyPart() }
        var viewport by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
        val keyboardNow = androidx.compose.runtime.rememberUpdatedState(with(density) { legacyKeyboard.roundToPx() } + WindowInsets.ime.getBottom(density))
        val broughtFor = remember { IntArray(1) } // the keyboard's height when the key part was last brought into view
        val seenFor = remember { IntArray(1) } // the keyboard's height the last time it was looked at (a height seen twice has settled)
        val slides = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R // the keyboard slides in (and its height is animated) from Android 11
        LaunchedEffect(short, preScroll, scroll.maxValue) {
            androidx.compose.runtime.snapshotFlow { keyboardNow.value }.collectLatest { keyboard ->
                if (keyboard > 0) {
                    // A keyboard that slides in (Android 11 and later: its height changes on every frame) is waited for; one that stands still (the card only changed: a wrong-password message made it taller)
                    // is not, and neither is the keyboard of Android 10, which has no slide: its height is known at once, and the card is put right at once (a tap soon after the keyboard came, as a
                    // retry after a wrong password does, met a button that was still out of the scrolling area).
                    // a height already seen is a keyboard that has settled: the card only changed (the wrong-password message), and it is put right AT ONCE (tk-35fd466e3ad3: the
                    // wait for a settled keyboard was taken again after the message, and in a test, whose clock moves only when the test looks, Open stayed behind the keyboard)
                    val settled = keyboard == seenFor[0]
                    seenFor[0] = keyboard
                    if (slides && !settled && keyboard != broughtFor[0]) kotlinx.coroutines.delay(KEYBOARD_SETTLED_MILLIS)
                    broughtFor[0] = keyboard
                    // what the keyboard really took of the window (upright, settled): the next dialog guesses with it
                    val rootHeight = viewport?.findRootCoordinates()?.size?.height ?: 0
                    if (hasField && !shortWindow && rootHeight > 0) KeyboardShare.share = (keyboard.toFloat() / rootHeight).coerceIn(0.2f, 0.6f)
                    // with room under it (the card's own padding; none when short, where every pixel counts and the field row must clear the bar above it): a note that grows (the wrong-password message) pushes the buttons down, and a tap at once after it must still meet them
                    scroll.scrollIntoView(viewport, if (short) keyPart.field else keyPart.whole, with(density) { (if (short) 0.dp else 24.dp).toPx() })
                    // Android lifts the whole window to show a focused field the keyboard would cover as it comes (edge to edge, whatever the soft-input mode) and keeps the lift, with the file's name under the status
                    // bar. The field is clear of the keyboard now, so the window is asked to look again, and comes back down (tk-881d76297bdb)
                    if (hasField) {
                        androidx.compose.runtime.withFrameNanos { } // the scroll is laid out
                        keyPart.field?.takeIf { it.isAttached }?.let { field ->
                            val at = field.positionInRoot()
                            view.requestRectangleOnScreen(android.graphics.Rect(at.x.toInt(), at.y.toInt(), at.x.toInt() + field.size.width, at.y.toInt() + field.size.height), true)
                        }
                    }
                } else {
                    broughtFor[0] = 0
                    seenFor[0] = 0
                    // a short window, or a card taller than the room the keyboard will leave: the field to the top of the room, below the status bar, before the keyboard comes (see above). The status bar is
                    // only as far into the area as it reaches: with the title bar showing, the area starts below it already
                    if (preScroll) scroll.scrollToTopOfView(viewport, keyPart.field, (topInset.value - (viewport?.positionInRoot()?.y ?: 0f)).coerceAtLeast(0f))
                }
            }
        }
        Box(
            Modifier.fillMaxSize().background(Color(0x66000000)).imePadding().clearOfSystemBars().padding(top = with(density) { (barsPx - topInset.value).coerceAtLeast(0).toDp() }, bottom = legacyKeyboard)
                .onGloballyPositioned {
                    viewport = it
                    roomPx = it.size.height
                    rootHeightPx = it.findRootCoordinates().size.height
                    viewportTopPx = it.positionInRoot().y.toInt()
                }.verticalScroll(scroll),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .padding(start = CARD_PADDING, top = CARD_PADDING, end = CARD_PADDING, bottom = CARD_PADDING + spaceUnder)
                    .onSizeChanged { cardPx = it.height }
                    .widthIn(max = if (short) 640.dp else 360.dp)
                    .fillMaxWidth()
                    .background(colors.bar, RoundedCornerShape(28.dp))
                    .padding(24.dp)
                    .testTag(tag)
                    .semantics {
                        paneTitle = title
                        isTraversalGroup = true
                    },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { CompositionLocalProvider(LocalShortDialog provides short, LocalDialogKeyPart provides keyPart) { content() } }
        }
    }
}

/**
 * Scrolls the card **at once** (no glide: a touch in the time of a glide met a button that was still moving) by the least that puts [part] and [room] pixels under it inside the [viewport]; when it is
 * taller than the viewport, its top is put at the viewport's top. All positions are in the Compose root's coordinates, which the system's pan of the window on Android 10 does not change.
 */
private suspend fun androidx.compose.foundation.ScrollState.scrollIntoView(
    viewport: androidx.compose.ui.layout.LayoutCoordinates?, part: androidx.compose.ui.layout.LayoutCoordinates?, room: Float,
) {
    if (viewport == null || part == null || !viewport.isAttached || !part.isAttached) return
    val viewTop = viewport.positionInRoot().y
    val viewBottom = viewTop + viewport.size.height
    val top = part.positionInRoot().y
    val bottom = top + part.size.height + room
    val by = when {
        bottom > viewBottom -> minOf(bottom - viewBottom, (top - viewTop).coerceAtLeast(0f)) // down by what is hidden, but never past the part's own top
        top < viewTop -> top - viewTop // up
        else -> 0f
    }
    if (by != 0f) scrollBy(by)
}

/** Scrolls the card at once so that [part]'s top is [inset] pixels below the [viewport]'s top (no further than the card can go). Root coordinates, as in [scrollIntoView]. */
private suspend fun androidx.compose.foundation.ScrollState.scrollToTopOfView(
    viewport: androidx.compose.ui.layout.LayoutCoordinates?, part: androidx.compose.ui.layout.LayoutCoordinates?, inset: Float,
) {
    if (viewport == null || part == null || !viewport.isAttached || !part.isAttached) return
    val by = part.positionInRoot().y - (viewport.positionInRoot().y + inset)
    if (by != 0f) scrollBy(by)
}

/**
 * A field, its note (the hint or the wrong-password message) and its buttons, in this order as three children, laid out by the room: **stacked** (the field, the note under it, the buttons at the right) or,
 * when [short], the note first and **the field and the buttons in one row** below it. The children are the same ones in both, so a change of the room (the keyboard coming) moves them without making them
 * again: the field keeps its focus and its typed text.
 */
@Composable
private fun FieldNoteAndButtons(short: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content = content, modifier = modifier) { measurables, constraints ->
        val gap = 12.dp.roundToPx()
        val beside = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val loose = androidx.compose.ui.unit.Constraints(maxWidth = width)
        val (field, note, buttons) = measurables
        val noteBox = note.measure(loose)
        val buttonsBox = buttons.measure(loose)
        if (short) {
            val fieldBox = field.measure(androidx.compose.ui.unit.Constraints.fixedWidth((width - buttonsBox.width - beside).coerceAtLeast(0)))
            val row = maxOf(fieldBox.height, buttonsBox.height)
            val top = noteBox.height + gap
            layout(width, top + row) {
                noteBox.placeRelative(0, 0)
                fieldBox.placeRelative(0, top + (row - fieldBox.height) / 2)
                buttonsBox.placeRelative(width - buttonsBox.width, top + (row - buttonsBox.height) / 2)
            }
        } else {
            val fieldBox = field.measure(androidx.compose.ui.unit.Constraints.fixedWidth(width))
            layout(width, fieldBox.height + gap + noteBox.height + gap + buttonsBox.height) {
                fieldBox.placeRelative(0, 0)
                noteBox.placeRelative(0, fieldBox.height + gap)
                buttonsBox.placeRelative(width - buttonsBox.width, fieldBox.height + gap + noteBox.height + gap)
            }
        }
    }
}

/**
 * How high the soft keyboard stands over the bottom of the window, **below Android 11 only** (0 from Android 11, where `imePadding` does it): the part of it that the system bars do not already
 * account for, read from the window's visible display frame, which the keyboard cuts into on every Android version before 11 whether the window pans or is resized. D-01's card is padded by it, so its
 * field and its Open button stay above the keyboard on Android 10 without a window-wide soft-input mode (that once broke the password tests). The window pans first and settles after our padding: each
 * layout reads the frame again, so it follows the keyboard coming, going and changing size.
 */
@Composable
internal fun rememberLegacyKeyboardPadding(): androidx.compose.ui.unit.Dp {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) return 0.dp
    val view = androidx.compose.ui.platform.LocalView.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    var keyboardPx by remember(view) { androidx.compose.runtime.mutableIntStateOf(0) }
    // what the system bars take of the bottom (read in the composition, where the window's insets are known; the listener reads the latest)
    val barsNow by androidx.compose.runtime.rememberUpdatedState(WindowInsets.systemBars.getBottom(density))
    DisposableEffect(view) {
        val root = view.rootView
        val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            val frame = android.graphics.Rect()
            root.getWindowVisibleDisplayFrame(frame) // in screen coordinates
            val bars = barsNow
            // The bottom of THIS view on the screen, not the window's height: the window may sit above the display's edge (Android 10, an action bar, a window in the lower half of a split screen), and
            // the two are different coordinates (D-01 round 2: the card was 44 px too high in landscape). What is below the keyboard's top is what the system bars and the keyboard take of it.
            val onScreen = IntArray(2)
            view.getLocationOnScreen(onScreen)
            val covered = onScreen[1] + view.height - frame.bottom
            // a keyboard is far taller than a navigation bar: only more than a tenth of the window counts as one
            keyboardPx = if (covered > bars + view.height / 10) covered - bars else 0
        }
        root.viewTreeObserver.addOnGlobalLayoutListener(listener)
        listener.onGlobalLayout()
        onDispose { root.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
    }
    return with(density) { keyboardPx.toDp() }
}

@Composable
private fun RoundIcon(tint: Color, background: Color, draw: DrawScope.(Color) -> Unit) {
    Box(Modifier.size(48.dp).background(background, CircleShape), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(24.dp)) { draw(tint) }
    }
}

private fun DrawScope.lock(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
    drawRoundRect(color, Offset(w * 0.18f, h * 0.45f), androidx.compose.ui.geometry.Size(w * 0.64f, h * 0.45f), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()), stroke)
    val shackle = Path().apply {
        moveTo(w * 0.3f, h * 0.45f)
        lineTo(w * 0.3f, h * 0.3f)
        cubicTo(w * 0.3f, h * 0.05f, w * 0.7f, h * 0.05f, w * 0.7f, h * 0.3f)
        lineTo(w * 0.7f, h * 0.45f)
    }
    drawPath(shackle, color, style = stroke)
}

private fun DrawScope.warning(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
    val triangle = Path().apply {
        moveTo(w * 0.5f, h * 0.1f)
        lineTo(w * 0.93f, h * 0.88f)
        lineTo(w * 0.07f, h * 0.88f)
        close()
    }
    drawPath(triangle, color, style = stroke)
    drawLine(color, Offset(w * 0.5f, h * 0.4f), Offset(w * 0.5f, h * 0.62f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
    drawCircle(color, 1.2.dp.toPx(), Offset(w * 0.5f, h * 0.76f))
}

private fun DrawScope.eye(color: Color, slashed: Boolean) {
    val w = size.width
    val h = size.height
    val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
    val outline = Path().apply {
        moveTo(w * 0.05f, h * 0.5f)
        cubicTo(w * 0.25f, h * 0.15f, w * 0.75f, h * 0.15f, w * 0.95f, h * 0.5f)
        cubicTo(w * 0.75f, h * 0.85f, w * 0.25f, h * 0.85f, w * 0.05f, h * 0.5f)
    }
    drawPath(outline, color, style = stroke)
    drawCircle(color, w * 0.14f, Offset(w * 0.5f, h * 0.5f), style = stroke)
    if (slashed) drawLine(color, Offset(w * 0.15f, h * 0.9f), Offset(w * 0.85f, h * 0.1f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
}

/** A text button of at least 48 dp. */
@Composable
private fun TextAction(label: String, tag: String, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 64.dp)
            .testTag(tag)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = colors.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

/** A filled pill of at least 48 dp. */
@Composable
private fun FilledAction(label: String, tag: String, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .testTag(tag)
            .background(colors.accent, RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = colors.onAccent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

/**
 * D-01: a protected file asks for its password before anything of it shows (no page, no page count). [restoring] is the form after Android closed the whole
 * app ("Enter the password to continue where you left off"). **A wrong password clears the field and keeps the focus in it**; the message says so. The
 * typed text lives in this composition only: nothing here saves it, and it is gone when the dialog is.
 *
 * [onSubmit] hands the typed password on (the caller opens the file, in a scope that outlives this dialog: the dialog is not composed while the file is
 * opening, and must not cancel the opening with it). [busy] is true while the file is being opened with it; [failedAttempts] goes up each time the answer was
 * wrong, and the field is then cleared and the focus put back in it. [onCancel] returns home; the draft stays.
 */
@Composable
fun PasswordDialog(
    fileName: String,
    wrong: Boolean,
    restoring: Boolean,
    busy: Boolean,
    failedAttempts: Int,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
    /** What has been typed, kept in the app's **memory** (never written anywhere) while the dialog is open, so a fold or a rotation (the Activity is rebuilt) does not lose it (06). */
    draft: PasswordDraft = remember { PasswordDraft() },
) {
    val colors = FoldmarkTheme.colors
    val focus = remember { FocusRequester() }
    val across = rememberKeyboardAcrossTurns() // K10: a turn or a fold gives the keyboard back
    // The field's value WITH its selection (D-01 round 3, found by a test that turns the phone while the password is typed): a plain String value starts a restored draft with the cursor at its START, and what
    // was typed after the turn went in front of it (a wrong password). The draft stays the memory that outlives the Activity; the cursor starts at its end.
    var field by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(draft.text, androidx.compose.ui.text.TextRange(draft.text.length))) }
    // The dialog going away for good (not a rebuild of the Activity) forgets what was typed.
    val activity = LocalContext.current as? android.app.Activity
    DisposableEffect(draft) { onDispose { if (activity?.isChangingConfigurations != true) draft.text = "" } }
    val window = rememberWindowClass()
    var visible by remember { mutableStateOf(false) }
    val showError = wrong || failedAttempts > 0
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(failedAttempts) {
        if (failedAttempts > 0) {
            field = androidx.compose.ui.text.input.TextFieldValue("") // cleared (R5-4)
            draft.text = ""
            runCatching { focus.requestFocus() } // and the focus stays in the field for the next try
        }
    }
    val submit: () -> Unit = {
        if (!busy && field.text.isNotEmpty()) onSubmit(field.text)
    }
    val title = stringResource(if (restoring) R.string.restore_title else R.string.password_title)
    val wrongText = stringResource(R.string.password_wrong)
    val showHideLabel = stringResource(if (visible) R.string.password_hide else R.string.password_show)
    // The field cannot reflow: below 280 dp in either direction the dialog pauses (06 rule 2); what was typed is kept, and the dialog is back when the window is larger
    if (window.pausesTasksThatCannotReflow) {
        PausedForSize()
        return
    }
    DialogScaffold(fileName, OpeningTags.PASSWORD_DIALOG, title, hasField = true) {
        RoundIcon(if (restoring) colors.accent else colors.accent, colors.soft) { lock(it) }
        // The reading order is the title, the explanation, then the field and its buttons, wherever the explanation is drawn: in a short window it is drawn last (below), and without these
        // indexes TalkBack read it after Open and Cancel (review NIT-3 of tk-35fd466e3ad3). The card is a traversal group, so the indexes order only its own parts; the rest keep 0, in drawing order.
        Text(title, color = colors.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { traversalIndex = -2f })
        val explanation: @Composable () -> Unit = {
            Text(
                if (restoring) stringResource(R.string.restore_body) else stringResource(R.string.password_body, fileName),
                color = colors.muted, fontSize = 16.sp,
                modifier = Modifier.semantics { traversalIndex = -1f },
            )
        }
        // in a short window (a phone held sideways) the long explanation goes UNDER the field and its buttons, so the field comes first in the little room there is (tk-35fd466e3ad3)
        val explanationUnder = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() } < SHORT_WINDOW
        if (!explanationUnder) explanation()
        val fieldName = stringResource(R.string.password_label)
        // the visible label is read as the name of the field below (its own spoken name), not on its own as well
        Text(fieldName, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clearAndSetSemantics { })
        val keyPart = LocalDialogKeyPart.current
        // the field, its note and its buttons: stacked, or (when the room above the keyboard is short) the field and the buttons in one row (D-01 round 2)
        val short = LocalShortDialog.current
        // D-01 round 3: where the room is short (sideways with the keyboard up: 70 to 110 dp) the full note stands above the row and out of sight, and only the row is brought into view; the red, emptied field must still
        // say why. The field is cleared after a wrong password, so its PLACEHOLDER shows: "Wrong password" in the danger colour, in the field's own line (no extra height, where a supporting text would not fit).
        // The full message stays in the tree (the note above) for TalkBack; the stacked layout shows the full note under the field as before.
        val shortError: (@Composable () -> Unit)? = if (short && showError) {
            { Text(stringResource(R.string.password_wrong_short), color = colors.danger, fontSize = 16.sp, modifier = Modifier.testTag(OpeningTags.PASSWORD_WRONG_SHORT).clearAndSetSemantics { }) } // NIT-1: heard once (the field's error, the live note), not a third time
        } else null
        FieldNoteAndButtons(short, if (keyPart != null) Modifier.onGloballyPositioned { keyPart.whole = it } else Modifier) {
        HeldKeyboard(across) {
            OutlinedTextField(
                value = field,
                onValueChange = { field = it; draft.text = it.text },
                singleLine = true,
                isError = showError,
                placeholder = shortError,
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                trailingIcon = {
                    Box(
                        Modifier
                            .size(48.dp)
                            .testTag(OpeningTags.PASSWORD_SHOW)
                            .clickable(role = Role.Button) { visible = !visible }
                            .semantics { contentDescription = showHideLabel },
                        contentAlignment = Alignment.Center,
                    ) { Canvas(Modifier.size(24.dp)) { eye(colors.muted, slashed = visible) } }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.field, unfocusedContainerColor = colors.field, errorContainerColor = colors.field,
                    focusedBorderColor = colors.accent, unfocusedBorderColor = colors.outline, errorBorderColor = colors.danger,
                    focusedTextColor = colors.text, unfocusedTextColor = colors.text, errorTextColor = colors.text,
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().then(if (keyPart != null) Modifier.onGloballyPositioned { keyPart.field = it } else Modifier)
                    .focusRequester(focus).then(across.modifier).testTag(OpeningTags.PASSWORD_FIELD).semantics {
                        contentDescription = fieldName
                        // the field's own error is the full reason (the text field's default is the generic "Invalid input"); the note below is the live announcement, so it carries no error of its own
                        if (showError) error(wrongText)
                    },
            )
        }
        if (showError) {
            Row(
                Modifier.testTag(OpeningTags.PASSWORD_WRONG).semantics {
                    liveRegion = LiveRegionMode.Assertive
                },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Canvas(Modifier.size(20.dp)) { warning(colors.danger) }
                Text(wrongText, color = colors.danger, fontSize = 14.sp)
            }
        } else {
            Text(
                stringResource(if (restoring) R.string.restore_hint else R.string.password_hint),
                color = colors.muted, fontSize = 14.sp, modifier = Modifier.testTag(OpeningTags.PASSWORD_RESTORE_NOTE),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextAction(stringResource(R.string.password_cancel), OpeningTags.PASSWORD_CANCEL, onCancel)
            FilledAction(stringResource(R.string.password_open), OpeningTags.PASSWORD_OPEN, submit)
        }
        }
        if (explanationUnder) explanation()
    }
}

/**
 * D-04: a file cannot be opened. The reason is in plain words and nothing was changed. **Close** always shows; **Pick another file** is the main action when the
 * file was opened from Home ([openedFromHome], lead decision, design round 2).
 */
@Composable
fun CannotOpenDialog(fileName: String, reason: CannotOpenReason, openedFromHome: Boolean, onClose: () -> Unit, onPickAnother: () -> Unit, typeName: String? = null) {
    val colors = FoldmarkTheme.colors
    val title = stringResource(R.string.cannot_open_title)
    DialogScaffold(fileName, OpeningTags.CANNOT_OPEN, title) {
        RoundIcon(colors.danger, colors.field) { warning(it) }
        Text(title, color = colors.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(reasonText(reason, fileName, typeName), color = colors.muted, fontSize = 16.sp, modifier = Modifier.testTag(OpeningTags.CANNOT_OPEN_REASON))
        if (reason == CannotOpenReason.Damaged) {
            Text(
                stringResource(R.string.cannot_open_damaged_tip), color = colors.muted, fontSize = 14.sp,
                modifier = Modifier.fillMaxWidth().background(colors.field, RoundedCornerShape(12.dp)).padding(16.dp),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextAction(stringResource(R.string.cannot_open_close), OpeningTags.CANNOT_OPEN_CLOSE, onClose)
            if (openedFromHome) FilledAction(stringResource(R.string.cannot_open_pick_another), OpeningTags.CANNOT_OPEN_PICK, onPickAnother)
        }
    }
}

@Composable
private fun reasonText(reason: CannotOpenReason, fileName: String, typeName: String?): String = when (reason) {
    CannotOpenReason.NotAPdf -> stringResource(R.string.cannot_open_not_a_pdf)
    CannotOpenReason.Empty -> stringResource(R.string.cannot_open_empty)
    CannotOpenReason.Damaged -> stringResource(R.string.cannot_open_damaged, fileName)
    CannotOpenReason.NotFound -> stringResource(R.string.cannot_open_not_found)
    CannotOpenReason.NoAccess -> stringResource(R.string.cannot_open_no_access)
    CannotOpenReason.Unknown -> stringResource(R.string.cannot_open_unknown)
    // what the app was told the file is (F-98 "Opening", D-04): "Foldmark can’t open this EPUB file.", or the general words when no type is known
    // a picture reads "this picture", not "this Image file" (04, cycle 65)
    CannotOpenReason.NotSupported -> when (typeName) {
        null -> stringResource(R.string.cannot_open_not_supported)
        com.tworabbitssoftware.foldmark.core.model.DocumentFormat.Image.badge -> stringResource(R.string.cannot_open_not_supported_picture)
        com.tworabbitssoftware.foldmark.core.model.DocumentFormat.Office.badge -> stringResource(R.string.cannot_open_not_supported_named, stringResource(R.string.file_type_office))
        else -> stringResource(R.string.cannot_open_not_supported_named, typeName)
    }
}

/** The lasting hint of a repaired file (F-05; WO-2 owns the save side, where Save becomes Save a copy). Shown until dismissed with OK. */
@Composable
fun RepairedNotice(onOk: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .padding(16.dp)
            .background(colors.bar, RoundedCornerShape(16.dp))
            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
            .padding(16.dp)
            .testTag(OpeningTags.REPAIRED_NOTICE)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Canvas(Modifier.size(24.dp)) { warning(colors.accent) }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.repaired_title), color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.repaired_body), color = colors.muted, fontSize = 14.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(stringResource(R.string.repaired_ok), OpeningTags.REPAIRED_OK, onOk)
        }
    }
}

/**
 * **The approximate-layout notice of an Office file** (F-98): shown the first time each Office file is opened, above the pages, dismissible with OK like every notice (04 "Notices"). MuPDF turns the file into HTML first,
 * so fonts, tables and page breaks can differ from the original.
 */
@Composable
fun OfficeNotice(onOk: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .padding(16.dp)
            .background(colors.bar, RoundedCornerShape(16.dp))
            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
            .padding(16.dp)
            .testTag(OpeningTags.OFFICE_NOTICE)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.office_notice), color = colors.text, fontSize = 15.sp, modifier = Modifier.testTag(OpeningTags.OFFICE_TEXT))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(stringResource(R.string.repaired_ok), OpeningTags.OFFICE_OK, onOk)
        }
    }
}

/**
 * The note of a document that is read-only (the journal's earlier unsaved changes cannot be put into this file). It never covers page text: the viewer starts
 * the pages below it, and it can be closed with OK like every notice.
 */
@Composable
fun ReadOnlyNote(onOk: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .padding(16.dp)
            .background(colors.bar, RoundedCornerShape(16.dp))
            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
            .padding(16.dp)
            .testTag(ViewerTags.READ_ONLY)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.viewer_read_only), color = colors.text, fontSize = 15.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(stringResource(R.string.repaired_ok), OpeningTags.READ_ONLY_OK, onOk)
        }
    }
}

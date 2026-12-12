// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.ui.design

import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.flow.first

/**
 * K10: **a text field that had the focus with the keyboard showing gets the keyboard back after the screen is turned, folded or unfolded** (the Activity is built again), and **a keyboard that was put away
 * stays away**. Without this, at a large text size on a phone held sideways, the system sometimes took the carried-over keyboard into its full-screen mode while the new window had no text field yet, and
 * the keyboard then closed itself (tk-6462d28dae85).
 *
 * Put [KeyboardAcrossTurns.modifier] on the field and the field inside [HeldKeyboard]. A screen that calls for the keyboard itself (`show()`) asks [KeyboardAcrossTurns.held] first.
 */
@Composable
fun rememberKeyboardAcrossTurns(): KeyboardAcrossTurns {
    val view = LocalView.current
    val keyboard = LocalSoftwareKeyboardController.current
    val field = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    // Android 10 and older do not say whether the keyboard is up, and by the time the state is saved for a turn the window is half turned: there it is noted at every layout, and the note is asked
    val noted = remember { booleanArrayOf(false) }
    // what the field had at the moment the screen's state was saved, which is just before a turn or a fold builds it again: asked then, not tracked
    val memory = rememberSaveable(
        saver = Saver<FieldMemory, Int>(
            save = {
                when {
                    it.held -> KEYBOARD_AWAY // nobody has asked for it since the last turn: it stays away through the next one too
                    !focused -> NOT_FOCUSED
                    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) isKeyboardUp(view) == true else noted[0]) -> WITH_KEYBOARD
                    else -> KEYBOARD_AWAY
                }
            },
            restore = { FieldMemory(it) },
        ),
    ) { FieldMemory(NOT_FOCUSED) }
    DisposableEffect(view) {
        val note = ViewTreeObserver.OnGlobalLayoutListener { isKeyboardUp(view)?.let { noted[0] = it } }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) view.viewTreeObserver.addOnGlobalLayoutListener(note)
        // In real time, on the view's own queue, once the new window has the focus: the field that had the focus gets it again (something else may take it while the window settles), and where the keyboard
        // was showing it is asked for until it stays.
        var looks = 0
        var settled = 0
        var down = 0
        val look = object : Runnable {
            override fun run() {
                if (memory.settled) return // a key has been pressed meanwhile: the person is moving, and nothing is taken back from them
                if (view.hasWindowFocus()) {
                    if (!focused) {
                        settled = 0
                        runCatching { field.requestFocus() }
                    } else if (memory.had == WITH_KEYBOARD && isKeyboardUp(view) != true) {
                        // It stood and then went: the person put it away (a Back goes to the keyboard, the app gets no key from it), and it is not asked for again. One that goes sooner is the old window's
                        // late "hide": the carried-over keyboard was seen up for one look and then taken away (Android 10).
                        if (settled >= STOOD && isKeyboardUp(view) == false) {
                            memory.settled = true
                            return
                        }
                        settled = 0
                        // Asked, then given time to come up. A late "hide" meant for the old window can take it away while the system still counts it as asked for: it is then put away and asked again.
                        when (down++ % ASK_AGAIN_EVERY) {
                            0 -> keyboard?.show()
                            ASK_AGAIN_EVERY - 1 -> keyboard?.hide()
                        }
                    } else {
                        settled++
                    }
                }
                if (++looks < MOST_LOOKS && settled < SETTLED) {
                    view.postDelayed(this, LOOK_EVERY_MILLIS)
                } else {
                    memory.settled = true
                }
            }
        }
        if (!memory.settled) view.postDelayed(look, LOOK_EVERY_MILLIS)
        onDispose {
            view.removeCallbacks(look)
            view.viewTreeObserver.removeOnGlobalLayoutListener(note)
        }
    }
    // a tap (or a screen reader's activation) asks for the keyboard: from then on the field is like any other
    val release = {
        memory.held = false
        view.postDelayed({ if (focused) keyboard?.show() }, SHOW_AFTER_RELEASE_MILLIS)
    }
    val modifier = Modifier
        .focusRequester(field)
        .onFocusChanged {
            if (focused && !it.hasFocus && memory.settled) memory.held = false // left by the person: a later focus is an ordinary one
            focused = it.hasFocus
        }
        .onPreviewKeyEvent {
            memory.settled = true // a key is the person's own doing (Tab out of the box must stay out); the key itself goes on its way
            false
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (memory.held) release()
            }
        }
        .then(
            if (memory.held) {
                Modifier.semantics {
                    onClick {
                        field.requestFocus()
                        release()
                        true
                    }
                }
            } else {
                Modifier
            },
        )
    return KeyboardAcrossTurns(modifier, memory)
}

/** [held] is true where the screen was turned or folded with the keyboard put away, until the field is tapped or left: the field may have the focus, but the keyboard is not to be called. */
class KeyboardAcrossTurns internal constructor(val modifier: Modifier, internal val memory: FieldMemory) {
    val held: Boolean get() = memory.held

    /** The field had the focus when the screen was turned or folded, and gets it again: a screen that would give the focus to something else as it is built leaves it. */
    val takesFocusBack: Boolean get() = memory.had != NOT_FOCUSED

    /** The field now stands for something else (the next field of a form, a search opened again): its keyboard is called as always. */
    fun release() {
        memory.held = false
    }
}

/** [had]: what the field had before the window was built. */
internal class FieldMemory(val had: Int) {
    var held by mutableStateOf(had == KEYBOARD_AWAY)

    /** The window built after a turn has settled: from here on, a change of focus is the person's own. */
    var settled = had == NOT_FOCUSED
}

/**
 * The field inside takes the focus as it always does, and typing on a real keyboard works, but **the on-screen keyboard is not started while it is held** ([KeyboardAcrossTurns.held]): focusing a text field
 * brings it up otherwise, and a keyboard put away before a turn must stay away.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HeldKeyboard(across: KeyboardAcrossTurns, content: @Composable () -> Unit) {
    val memory = across.memory
    // one and the same for as long as the field lives: handed a new one, the input is started over, at every redraw
    val interceptor = remember(memory) {
        PlatformTextInputInterceptor { request, next ->
            snapshotFlow { memory.held }.first { !it }
            next.startInputMethod(request)
        }
    }
    InterceptPlatformTextInput(interceptor = interceptor, content = content)
}

/**
 * The value of a text field whose words belong to [text]'s owner, **with its cursor kept through a turn or a fold**: a field given a plain `String` is built again with the cursor at its start, and what is
 * typed next goes in front of what is there. Returns the value to show and what to call with each change. A change from outside keeps the cursor where it was (or at the end of a shorter text), as the
 * `String` field does. A new [of] starts again, with the cursor at the end.
 */
@Composable
fun rememberFieldValue(text: String, of: Any? = null): Pair<TextFieldValue, (TextFieldValue) -> Unit> {
    var kept by rememberSaveable(of, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val shown = kept.copy(text = text)
    SideEffect { if (shown.selection != kept.selection || shown.composition != kept.composition) kept = shown }
    return shown to { kept = it }
}

private const val NOT_FOCUSED = 0
private const val WITH_KEYBOARD = 1
private const val KEYBOARD_AWAY = 2

private const val LOOK_EVERY_MILLIS = 200L

/** The input has to start before the keyboard can be shown. */
private const val SHOW_AFTER_RELEASE_MILLIS = 100L

/** The field has had the focus, and the keyboard where wanted, for this many looks in a row (about 1.6 s): the new window has settled. */
private const val SETTLED = 8

/** A keyboard that was up, with the field focused, for this many looks in a row (about 0.4 s) and then is down was put away by the person. */
private const val STOOD = 3

/** A keyboard asked for and still not up after this many looks (about 1.4 s) is asked for afresh. */
private const val ASK_AGAIN_EVERY = 7

/** At most this many looks (about 8 s): neither the focus nor the keyboard is fought for longer. */
private const val MOST_LOOKS = 40

/**
 * Whether the soft keyboard stands over [view]'s window. Android 11 and later say so. Before that it is read from the part of the screen the window can see, and **null is "cannot tell"**: the window is
 * not laid out yet, or what it sees already has the size of the turned screen and the window does not.
 */
private fun isKeyboardUp(view: View): Boolean? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return view.rootWindowInsets?.isVisible(WindowInsets.Type.ime())
    val window = view.rootView
    val visible = Rect().also(view::getWindowVisibleDisplayFrame)
    val bottom = IntArray(2).also(window::getLocationOnScreen)[1] + window.height
    if (window.height == 0 || visible.width() > window.width || visible.bottom > bottom) return null
    return bottom - visible.bottom > window.height / 6
}

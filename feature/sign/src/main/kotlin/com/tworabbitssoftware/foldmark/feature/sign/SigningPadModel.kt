// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.SignatureKind
import com.tworabbitssoftware.foldmark.core.model.StrokePoint
import com.tworabbitssoftware.foldmark.core.model.TypeStyle

/** The two ways to make a signature on S-07: **Draw** with a finger or a stylus, or **Type** a name in one of the three handwriting styles (F-51, F-55). */
enum class PadMode { Draw, Type }

/**
 * What S-07 holds while the person makes a signature or initials (F-51, F-55). **State only, no drawing code**: the screen turns a touch into [beginStroke], [extendStroke] and [endStroke] in the pad's own
 * units ([SignatureArt.Drawn.PAD_WIDTH] by [SignatureArt.Drawn.PAD_HEIGHT]), and shows [typed] (the checks of the name against the fonts' letters).
 *
 * - **Draw:** [strokes] (Undo stroke takes the last one off, Clear takes all), [canFinish] once there is a stroke.
 * - **Type:** [name], the style the person [choice]d, and [typed] worked out from the fonts: which style is available, which letters fall back to Open Sans, which no font has. [canFinish] only when the
 *   name can be placed whole (a letter no font has must be removed first, or the person draws instead).
 * - **[saveForNextTime]** is on at first (the frames show it ticked) and is the person's to turn off.
 * - [art] is what Done hands on: the drawing, or the typed name in the style that is selected.
 *
 * Main-thread use: the state is Compose state.
 */
class SigningPadModel(
    val kind: SignatureKind,
    private val styles: Map<TypeStyle, FontCoverage>,
    private val fallback: FontCoverage,
    initialMode: PadMode = PadMode.Draw,
) {
    var mode by mutableStateOf(initialMode)
        private set

    /** The finished strokes. */
    val strokes = mutableStateListOf<List<StrokePoint>>()

    /** The stroke being drawn now, or empty. */
    var current by mutableStateOf<List<StrokePoint>>(emptyList())
        private set

    var name by mutableStateOf("")
        private set

    /** The style the person picked, or null for none yet. */
    var choice by mutableStateOf<TypeStyle?>(null)
        private set

    var saveForNextTime by mutableStateOf(true)

    fun switchTo(newMode: PadMode) {
        endStroke()
        mode = newMode
    }

    // ---------------------------------------------------------------- Draw

    fun beginStroke(x: Float, y: Float) {
        endStroke()
        current = listOf(clamped(x, y))
    }

    fun extendStroke(x: Float, y: Float) {
        if (current.isEmpty()) return
        val point = clamped(x, y)
        // a point that did not move is not kept: a slow finger does not fill the stroke with the same place
        if (current.last() == point) return
        current = current + point
    }

    /** Lifts the finger: the stroke is kept (a single touch is a dot). */
    fun endStroke() {
        if (current.isEmpty()) return
        strokes += current
        current = emptyList()
    }

    /** "Undo stroke": takes the last stroke off (the one being drawn first). */
    fun undoStroke() {
        if (current.isNotEmpty()) current = emptyList() else if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
    }

    /** "Clear": every stroke goes. */
    fun clear() {
        current = emptyList()
        strokes.clear()
    }

    val hasDrawing: Boolean get() = strokes.isNotEmpty() || current.isNotEmpty()

    private fun clamped(x: Float, y: Float) = StrokePoint(x.coerceIn(0f, SignatureArt.Drawn.PAD_WIDTH), y.coerceIn(0f, SignatureArt.Drawn.PAD_HEIGHT))

    // ---------------------------------------------------------------- Type

    fun typeName(text: String) {
        // one line: a typed signature is a name, and a new line would not be drawn
        // NFC: a letter typed as c and a combining mark (U+030C) is the letter č, in the check of the fonts' letters and in what is drawn and placed
        name = cutAtLetterBoundary(java.text.Normalizer.normalize(text.replace('\n', ' '), java.text.Normalizer.Form.NFC), MAX_NAME)
    }

    /**
     * [text] cut to at most [limit] UTF-16 units **at the last whole letter** (a grapheme boundary): a letter outside the BMP (two units), an emoji with its joiners, or a letter with a mark that has no
     * composed form is never cut in half.
     */
    private fun cutAtLetterBoundary(text: String, limit: Int): String {
        if (text.length <= limit) return text
        val letters = java.text.BreakIterator.getCharacterInstance()
        letters.setText(text)
        val end = letters.preceding(limit + 1) // the last boundary at or before the limit
        if (end > 0) return text.substring(0, end)
        // one letter longer than the limit (a stack of marks): cut between two code points at least
        return text.substring(0, if (Character.isHighSurrogate(text[limit - 1])) limit - 1 else limit)
    }

    fun chooseStyle(style: TypeStyle) {
        if (typed.offers.first { it.style == style }.selectable) choice = style
    }

    /** "Remove 丽江": the name without the letters no font has. */
    fun removeUnknownLetters() {
        name = typed.withoutUnknown()
    }

    /** What the name is, checked against the fonts' letters (F-55). Worked out again when the name or the choice changes. */
    val typed: TypedAnalysis get() = TypedSignature.analyse(name, choice, styles, fallback)

    // ---------------------------------------------------------------- Done

    /** Done may be pressed: a drawing with a stroke, or a typed name that can be placed whole. */
    val canFinish: Boolean
        get() = when (mode) {
            PadMode.Draw -> hasDrawing
            PadMode.Type -> typed.canPlace
        }

    /** What Done hands on, or null while [canFinish] is false. */
    fun art(): SignatureArt? {
        if (!canFinish) return null
        return when (mode) {
            PadMode.Draw -> SignatureArt.Drawn(strokes.toList() + listOfNotNull(current.takeIf { it.isNotEmpty() }))
            PadMode.Type -> SignatureArt.Typed(name.trim(), typed.selected)
        }
    }

    companion object {
        /** A name is at most this long (a signature of two hundred letters would not fit anywhere). */
        const val MAX_NAME = 60
    }
}

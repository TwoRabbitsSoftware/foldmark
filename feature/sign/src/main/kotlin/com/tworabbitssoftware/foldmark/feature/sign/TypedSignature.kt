// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

import com.tworabbitssoftware.foldmark.core.model.TypeStyle

/**
 * One of the three handwriting styles as the pad offers it for the name typed so far (F-55): [missing] are the letters it lacks (in the order the name first has them, each once), and it is
 * [available] when none is missing. When **no** style has every letter, all of them are [selectable] anyway (the chosen one draws what it has and Open Sans draws the rest); otherwise only an
 * available one is.
 */
data class StyleOffer(val style: TypeStyle, val missing: List<String>, val available: Boolean, val selectable: Boolean)

/**
 * What the pad shows for a typed name (F-55, S-07), worked out from the fonts' own letters:
 *
 * - [offers]: the three styles, each with the letters it lacks. "A style is offered only for names it can write whole".
 * - [selected]: the style the signature is drawn in. The person's choice when it can be selected; otherwise the first style that has every letter ([movedFromChoice] then says the selection moved, and the
 *   reason under the unavailable style stays visible); with no style that has every letter, the choice stands (the first style when there is none).
 * - [noStyleHasEveryLetter]: no handwriting style has every letter: the note appears, and [fallbackLetters] (Latin, Cyrillic and Greek ones that the selected style lacks, which Open Sans has) are drawn in Open Sans.
 * - [unknown]: letters that **no** bundled font has (a Chinese, Japanese or Korean letter): listed with the offer to remove them, **never silently dropped**. The signature cannot be placed while
 *   there are any ([canPlace]).
 * - An empty name has nothing to check: every style is available and nothing is wrong, but there is nothing to place ([hasName] is false).
 */
data class TypedAnalysis(
    val name: String,
    val offers: List<StyleOffer>,
    val selected: TypeStyle,
    val movedFromChoice: Boolean,
    val noStyleHasEveryLetter: Boolean,
    val fallbackLetters: List<String>,
    val unknown: List<String>,
) {
    val hasName: Boolean get() = name.isNotBlank()

    val canPlace: Boolean get() = hasName && unknown.isEmpty()

    /** The name without the letters no font has ("Remove 丽江"). */
    fun withoutUnknown(): String {
        if (unknown.isEmpty()) return name
        val drop = unknown.map { it.codePointAt(0) }.toSet()
        val out = StringBuilder()
        name.codePoints().forEach { if (it !in drop) out.appendCodePoint(it) }
        return out.toString().replace(Regex(" {2,}"), " ").trim()
    }
}

/** F-55's rules for which style a name can be written in, over the fonts' real letters ([FontCoverage]). */
object TypedSignature {
    /** Latin, Greek and Cyrillic: the scripts that Open Sans may draw when no handwriting style has every letter (cycle 44). */
    fun isFallbackScript(codePoint: Int): Boolean = codePoint in 0x0020..0x024F || codePoint in 0x1E00..0x1EFF || codePoint in 0x0370..0x03FF || codePoint in 0x1F00..0x1FFF || codePoint in 0x0400..0x052F

    /**
     * Checks [name] against [styles] (the letters of each handwriting style) and [fallback] (Open Sans). [choice] is the style the person picked, or null for none yet.
     * Spaces and control characters are not letters to check.
     */
    fun analyse(name: String, choice: TypeStyle?, styles: Map<TypeStyle, FontCoverage>, fallback: FontCoverage): TypedAnalysis {
        val letters = LinkedHashSet<Int>()
        name.codePoints().forEach { if (!Character.isWhitespace(it) && !Character.isISOControl(it)) letters += it }
        val offers = TypeStyle.entries.map { style ->
            val coverage = styles[style] ?: FontCoverage.NONE
            val missing = letters.filter { !coverage.has(it) }.map { String(Character.toChars(it)) }
            StyleOffer(style, missing, available = missing.isEmpty(), selectable = false)
        }
        val noneHasEvery = letters.isNotEmpty() && offers.none { it.available }
        val withSelectable = offers.map { it.copy(selectable = noneHasEvery || it.available) }
        val wanted = choice ?: TypeStyle.entries.first()
        val chosenOffer = withSelectable.first { it.style == wanted }
        val selected = if (chosenOffer.selectable) wanted else withSelectable.first { it.available }.style
        val moved = choice != null && selected != choice
        var fallbackLetters = emptyList<String>()
        var unknown = emptyList<String>()
        if (noneHasEvery) {
            val chosenCoverage = styles[selected] ?: FontCoverage.NONE
            val lacking = letters.filter { !chosenCoverage.has(it) }
            fallbackLetters = lacking.filter { isFallbackScript(it) && fallback.has(it) }.map { String(Character.toChars(it)) }
            // a letter that the chosen style lacks and Open Sans cannot draw is one no font has: listed, never dropped. (A letter another style has is not drawn in it: one style only.)
            unknown = lacking.filter { !(isFallbackScript(it) && fallback.has(it)) }.map { String(Character.toChars(it)) }
        }
        return TypedAnalysis(name, withSelectable, selected, moved, noneHasEvery, fallbackLetters, unknown)
    }
}

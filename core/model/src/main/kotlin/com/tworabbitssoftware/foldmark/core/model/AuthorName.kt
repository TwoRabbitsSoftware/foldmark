// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/**
 * The author name for annotations (F-43, 10 Settings, 09 Privacy): **free text, blank by default, never taken from an account**. A mark Foldmark makes carries the name that is set here, and carries no author
 * at all (no `/T`) while it is blank. Pure, so the Settings row, the store and the engine all use the same rule and a test needs no phone.
 */
object AuthorName {
    /** The longest name kept, in characters (code points). A name is a line in a mark's pop-up, not a document. */
    const val MAX_CHARS = 100

    /**
     * What is kept of what the person typed: line breaks and tabs become one space, the ends are trimmed, and the name is cut to [MAX_CHARS] characters (never in the middle of a surrogate pair).
     * Blank in, blank out: **an empty text means "no author"**, and so does a text of only spaces.
     */
    fun clean(raw: String?): String {
        if (raw == null) return ""
        val oneLine = raw.replace(Regex("[\r\n\t\u2028\u2029]+"), " ").trim()
        if (oneLine.codePointCount(0, oneLine.length) <= MAX_CHARS) return oneLine
        return oneLine.substring(0, oneLine.offsetByCodePoints(0, MAX_CHARS)).trimEnd()
    }

    /** What a mark gets written as its author: the cleaned [raw], or **null when it is blank, which means nothing is written**. */
    fun toWrite(raw: String?): String? = clean(raw).ifEmpty { null }
}

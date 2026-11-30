// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/**
 * **The text size of a flowing file** (F-98, SH-04's Text size row): one setting for the whole app, in the steps F-98 names. 100% is the default and **follows the phone's own font-size setting**: `em` = 12 points times the
 * system font scale (ESTIMATE, WO-27 tunes it); the other steps are that much more or less.
 */
object TextSize {
    /** The steps, in percent: 80, 90, 100 (the default), 115, 130, 150, 175 and 200. */
    val STEPS: List<Int> = listOf(80, 90, 100, 115, 130, 150, 175, 200)

    const val DEFAULT_PERCENT = 100

    /** The text height at 100% before the phone's font scale, in points (ESTIMATE, F-98). */
    const val BASE_EM_PT = 12f

    /** [percent] when it is one of the steps; otherwise the default (a value from a damaged or edited file is not believed). */
    fun valid(percent: Int?): Int = if (percent != null && percent in STEPS) percent else DEFAULT_PERCENT

    /** The next step larger than [percent], or [percent] itself at the largest (A+). */
    fun larger(percent: Int): Int = STEPS.firstOrNull { it > valid(percent) } ?: STEPS.last()

    /** False at the smallest step: A− is unavailable there (SH-04, cycle 65). */
    fun canSmaller(percent: Int): Boolean = valid(percent) > STEPS.first()

    /** False at the largest step: A+ is unavailable there. */
    fun canLarger(percent: Int): Boolean = valid(percent) < STEPS.last()

    /** The next step smaller than [percent], or [percent] itself at the smallest (A−). */
    fun smaller(percent: Int): Int = STEPS.lastOrNull { it < valid(percent) } ?: STEPS.first()

    /**
     * The `em` for a layout: [BASE_EM_PT] times the phone's [fontScale] times [percent] (at 100% it follows the phone's font size), kept inside what a [LayoutSpec] accepts. A scale that is not a number or not
     * positive counts as 1.
     */
    fun emPt(percent: Int, fontScale: Float): Float {
        val scale = if (fontScale.isFinite() && fontScale > 0f) fontScale else 1f
        return (BASE_EM_PT * scale * valid(percent) / 100f).coerceIn(LayoutSpec.MIN_EM, LayoutSpec.MAX_EM)
    }
}

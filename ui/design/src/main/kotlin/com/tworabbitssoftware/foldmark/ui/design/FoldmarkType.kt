// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.ui.design

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * The type roles of `tokens.json` (design handoff round 3, section 6), as text styles.
 *
 * Sizes are in sp and line heights are the token's multiple of the size. The token file names Inter as the interface font: every role carries Inter itself ([FoldmarkFonts.family], WO-26), so a role passed alone as
 * `Text(style = role)` is in Inter too (it is not merged with the theme's style, so a role with no family would have drawn in the phone's font). Overline text must be shown in capitals: use
 * [FoldmarkType.OVERLINE_UPPERCASE] with `uppercase()` (a text style cannot change the letters itself).
 */
object FoldmarkType {
    private fun role(size: Float, weight: Int, lineHeight: Float, letterSpacingEm: Float = 0f) = TextStyle(
        fontFamily = FoldmarkFonts.family,
        fontSize = size.sp,
        fontWeight = FontWeight(weight),
        lineHeight = (size * lineHeight).sp,
        letterSpacing = letterSpacingEm.em,
    )

    val emptyHeadline = role(26f, 700, 1.3f)
    val dialogTitle = role(22f, 600, 1.25f)
    val screenTitle = role(18f, 600, 1.3f)
    val viewerFileName = role(16f, 600, 1.3f)
    val listTitle = role(15f, 500, 1.3f)

    /** Button labels: 15 / 600. */
    val buttonLabel = role(15f, 600, 1.25f)

    /** Small button labels: 14 / 600. */
    val buttonLabelSmall = role(14f, 600, 1.25f)
    val body = role(14f, 400, 1.5f)
    val secondary = role(13f, 400, 1.5f)
    val caption = role(12f, 500, 1.3f)
    val railLabel = role(11f, 600, 1.15f)

    /** Overline: 11 / 700, letter spacing 0.06 em, shown in capitals ([OVERLINE_UPPERCASE]). */
    val overline = role(11f, 700, 1.3f, letterSpacingEm = 0.06f)

    /** The overline role is the only one set in capitals. */
    const val OVERLINE_UPPERCASE = true
}

/** The three easing curves of `tokens.json` (`easing`), as constants. */
object FoldmarkEasing {
    /** For things that enter: (0, 0, 0, 1). */
    val Decelerate: Easing = CubicBezierEasing(0f, 0f, 0f, 1f)

    /** For things that leave: (0.3, 0, 1, 1). */
    val Accelerate: Easing = CubicBezierEasing(0.3f, 0f, 1f, 1f)

    /** For things that move within the screen: (0.2, 0, 0, 1). */
    val Standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
}

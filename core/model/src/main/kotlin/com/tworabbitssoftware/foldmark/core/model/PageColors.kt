// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/**
 * F-20 "Page colours": how the pages are shown, one setting for every document (S-06 Reading, SH-04). **On screen only:** the file never changes. [Normal] is the default and the fallback.
 *
 * The colours come from **one 4 x 5 colour matrix** ([matrix], Android's `ColorMatrix` layout: four rows of R, G, B, A, offset, the offsets in 0..255), applied to each piece of the page as it is drawn, never by
 * rendering the page again.
 */
enum class PageColors(val key: String) {
    /** The page as the file draws it. */
    Normal("normal"),

    /** The same colours, darker: every colour at [DIM_FACTOR] of its brightness. Photos keep their look. */
    Dim("dim"),

    /**
     * Light on dark with the hues kept: the brightness is inverted into [NIGHT_DARKEST]..[NIGHT_LIGHTEST] (white paper becomes about #1E1E1E, black text about #E6E6E6), then the hues are turned by 180° with the
     * W3C/CSS luminance-preserving hue rotation (not Android's `ColorMatrix.setRotate`, which turns around an RGB axis). So a yellow highlight stays yellowish (a dark amber) and red ink reddish.
     */
    Night("night"),
    ;

    /** The matrix of this choice, or null for [Normal] (nothing to apply). */
    val matrix: FloatArray? get() = when (this) {
        Normal -> null
        Dim -> DIM_MATRIX
        Night -> NIGHT_MATRIX
    }

    /** [argb] as this choice shows it (the alpha kept). Used for the colours drawn under or next to the page (its paper, the form editor's text) so they match the filtered page exactly. */
    fun apply(argb: Int): Int {
        val m = matrix ?: return argb
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        fun channel(row: Int): Int = (m[row * 5] * r + m[row * 5 + 1] * g + m[row * 5 + 2] * b + m[row * 5 + 4]).let { Math.round(it).coerceIn(0, 255) }
        return (argb and 0xFF000000.toInt()) or (channel(0) shl 16) or (channel(1) shl 8) or channel(2)
    }

    /** White paper as this choice shows it: the colour of a page box before its pictures arrive (no white flash). */
    val paper: Int get() = apply(0xFFFFFFFF.toInt())

    /** Black ink as this choice shows it: the text colour of the form field being typed in, so it looks the same before and after Done. */
    val ink: Int get() = apply(0xFF000000.toInt())

    /**
     * What a document of [format] shows for this choice: **a picture file or a comic archive shows [Night] as [Dim]** (F-20: it is all photo, and an inverted photo is a negative). Keyed on the format F-98
     * recognised, not on the file's name.
     */
    fun shownFor(format: DocumentFormat): PageColors = if (this == Night && format.isPicture) Dim else this

    companion object {
        /** The choice a stored key names; anything else (a missing or damaged value) is [Normal]. */
        fun of(key: String?): PageColors = entries.firstOrNull { it.key == key } ?: Normal

        /** Dim's brightness, about 60 % (ESTIMATE, to be tuned on a phone). */
        const val DIM_FACTOR = 0.6f

        /** The darkest and the lightest grey of [Night] (white becomes the first, black the second), 0..255. */
        const val NIGHT_DARKEST = 30f
        const val NIGHT_LIGHTEST = 230f

        private val DIM_MATRIX = floatArrayOf(
            DIM_FACTOR, 0f, 0f, 0f, 0f,
            0f, DIM_FACTOR, 0f, 0f, 0f,
            0f, 0f, DIM_FACTOR, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )

        /**
         * Night = hueRotate180 x invert, where invert maps every channel c to LIGHTEST - c * (LIGHTEST - DARKEST) / 255. Each row of the hue rotation sums to 1, so the rotation leaves a grey (and the
         * inverted offset) as it is: the product is the hue rotation scaled by -(LIGHTEST - DARKEST) / 255, with the offset LIGHTEST.
         */
        private val NIGHT_MATRIX: FloatArray = run {
            // the W3C hue-rotate matrix at 180 degrees (cos = -1, sin = 0)
            val hue = floatArrayOf(
                0.213f - 0.787f, 0.715f + 0.715f, 0.072f + 0.072f,
                0.213f + 0.213f, 0.715f - 0.285f, 0.072f + 0.072f,
                0.213f + 0.213f, 0.715f + 0.715f, 0.072f - 0.928f,
            )
            val scale = -(NIGHT_LIGHTEST - NIGHT_DARKEST) / 255f
            floatArrayOf(
                hue[0] * scale, hue[1] * scale, hue[2] * scale, 0f, NIGHT_LIGHTEST,
                hue[3] * scale, hue[4] * scale, hue[5] * scale, 0f, NIGHT_LIGHTEST,
                hue[6] * scale, hue[7] * scale, hue[8] * scale, 0f, NIGHT_LIGHTEST,
                0f, 0f, 0f, 1f, 0f,
            )
        }
    }
}

/** True for a picture file or a comic archive (F-98): what [PageColors.shownFor] shows Night as Dim for. */
val DocumentFormat.isPicture: Boolean get() = this == DocumentFormat.Image || this == DocumentFormat.ComicArchive

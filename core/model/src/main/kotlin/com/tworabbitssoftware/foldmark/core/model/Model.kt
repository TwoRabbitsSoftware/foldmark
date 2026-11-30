// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/**
 * An opaque name for one open document, the same across windows and restarts of the same file.
 * It is never shown to the user and never a path.
 */
@JvmInline
value class DocumentId(val value: String) {
    init {
        require(value.isNotBlank()) { "A document id must not be blank" }
    }

    override fun toString(): String = "DocumentId($value)"
}

/**
 * The size of one page in PDF points, as the page is shown (rotation applied).
 * Both sides are positive and finite.
 */
data class PageSize(val widthPt: Float, val heightPt: Float) {
    init {
        require(widthPt.isFinite() && widthPt > 0f) { "Page width must be positive: $widthPt" }
        require(heightPt.isFinite() && heightPt > 0f) { "Page height must be positive: $heightPt" }
    }

    /** Height divided by width. At fit width, a page that is [widthPx] wide is `widthPx * aspect` high. */
    val aspect: Float get() = heightPt / widthPt
}

/**
 * Where the reader is in a document (technical-approach section 6).
 *
 * @property page zero-based page number.
 * @property centerX the point of the page that is in the centre of the window, as a fraction of the page width (0 to 1).
 * @property centerY the same, as a fraction of the page height (0 to 1).
 * @property zoom the zoom as a fraction of the fit-width zoom of the current layout; 1 means "page width fills the window".
 */
data class Place(
    val page: Int,
    val centerX: Float,
    val centerY: Float,
    val zoom: Float,
) {
    init {
        require(page >= 0) { "Page must not be negative: $page" }
        require(centerX in 0f..1f) { "centerX must be between 0 and 1: $centerX" }
        require(centerY in 0f..1f) { "centerY must be between 0 and 1: $centerY" }
        require(zoom.isFinite() && zoom > 0f) { "Zoom must be positive: $zoom" }
    }

    companion object {
        /** The top of the first page at fit width. A list that cannot scroll above its start shows the page top at the window top. */
        val START = Place(page = 0, centerX = 0.5f, centerY = 0f, zoom = 1f)

        /** Builds a place from untrusted numbers (for example a note read from disk); out-of-range values are clamped. Never throws. */
        fun clamped(page: Int, centerX: Float, centerY: Float, zoom: Float): Place = Place(
            page = page.coerceAtLeast(0),
            centerX = if (centerX.isNaN()) 0.5f else centerX.coerceIn(0f, 1f),
            centerY = if (centerY.isNaN()) 0f else centerY.coerceIn(0f, 1f),
            zoom = if (zoom.isFinite() && zoom > 0f) zoom else 1f,
        )
    }
}

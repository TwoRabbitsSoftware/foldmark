// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/**
 * A four-cornered shape on a page, in PDF points from the top-left corner of the page as shown: the upper-left, upper-right,
 * lower-left and lower-right corners. A highlight over one line of text is one quad; a highlight over several lines is a list of them.
 * (MuPDF's `Quad` has the same four corners.)
 */
data class Quad(
    val ulX: Float, val ulY: Float,
    val urX: Float, val urY: Float,
    val llX: Float, val llY: Float,
    val lrX: Float, val lrY: Float,
)

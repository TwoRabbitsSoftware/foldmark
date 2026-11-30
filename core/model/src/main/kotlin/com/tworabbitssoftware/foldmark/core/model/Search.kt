// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/**
 * What a search asks for besides the words (F-30): case and accents do not matter by default. **Added in WO-15 (m3a-search-engine), additions only.**
 *
 * @property matchCase when true, "Art" does not find "art" (accents still do not matter: "café" finds "cafe" with or without it).
 * @property wholeWords when true, "art" does not find "part": a match must start and end at the edge of a word.
 */
data class SearchOptions(val matchCase: Boolean = false, val wholeWords: Boolean = false)

/**
 * One place on a page where the search words were found (F-30). **Added in WO-15, additions only.**
 *
 * @property page the page, counted from 0.
 * @property indexOnPage the number of this hit among the hits of its page, counted from 0, in reading order.
 * @property quads the shapes that cover the match, in PDF points from the page's top-left corner as shown (one per line when the match runs over a line break).
 * @property before the few words before the match, for the results list; [match] is the match as the page spells it; [after] the few words after it.
 */
data class SearchHit(
    val page: Int,
    val indexOnPage: Int,
    val quads: List<Quad>,
    val before: String,
    val match: String,
    val after: String,
)

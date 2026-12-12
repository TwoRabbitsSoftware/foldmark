// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

/**
 * The budget for MuPDF's own native cache (decoded images and fonts) in the engine process (technical-approach section 4).
 *
 * MuPDF's default lets it grow to about 256 MB. When the process's native memory passes [capBytes], the engine asks MuPDF to
 * shrink its store to [shrinkToPercent] percent. The check runs about once a second. The cap starts near 100 MB (ESTIMATE:
 * a real phone must confirm it, OD-21).
 */
internal class NativeCacheBudget(
    val capBytes: Long = DEFAULT_CAP_BYTES,
    val shrinkToPercent: Int = DEFAULT_SHRINK_PERCENT,
) {
    init {
        require(capBytes > 0) { "cap must be positive" }
        require(shrinkToPercent in 1..99) { "shrink percent must be 1..99" }
    }

    /** True when native memory is over the cap and the cache should be shrunk. */
    fun shouldShrink(nativeBytes: Long): Boolean = nativeBytes > capBytes

    companion object {
        const val DEFAULT_CAP_BYTES = 100L * 1024 * 1024
        const val DEFAULT_SHRINK_PERCENT = 40
        const val CHECK_INTERVAL_MILLIS = 1000L

        /** After a tile is drawn the budget is looked at again when this long has passed since the last look (the Fold6 finding: the timer alone lets a fast phone run far past the budget between two looks). */
        const val TILE_CHECK_INTERVAL_MILLIS = 100L
    }
}

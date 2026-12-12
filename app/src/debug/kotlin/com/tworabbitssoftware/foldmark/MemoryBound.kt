// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

/**
 * **The real-phone design bound of `MemoryBudgetInstrumentedTest`'s peak**: both processes together (PSS) at their peak may reach **550 MB + 120 bytes x the display's pixels** (tk-960beab2fa14,
 * tk-2add137dbcec). It replaces a fixed 750 MB, which a Lenovo Tab M11 (1200 x 1920) passed by -15 MB with a debuggable build: the part of the peak that grows with the screen is not the app's.
 *
 * - **48 bytes a pixel:** Android's renderer (HWUI) keeps GPU copies of the bitmaps it drew (here the page tiles, also those the app has already dropped) in a cache that Android itself sizes at 48 bytes a pixel of
 *   the display ("Max resource usage ... (x48)" in `dumpsys gfxinfo`; 214 MB on pdf-fold, 126 MB on pdf-phone). The app cannot set it.
 * - **12 bytes a pixel:** the window's 3 buffers (triple buffering), 4 bytes a pixel each.
 * - **Doubled (x 2):** some phones' GPU drivers count that memory about twice in `meminfo`'s graphics (the Lenovo showed 273 MB where 48 + 12 bytes a pixel make about 132; the Sony and the Nothing Phone
 *   showed about what the rule gives).
 * - **550 MB:** everything else (the two processes' heaps, code and the engine), the worst non-graphics part seen on a real phone (the Sony XQ-DC54, debuggable: 680 - 160 = 520 MB) plus about 6 %. A
 *   build that is not debuggable has about a quarter more room (-23 % on pdf-fold, kn-3d80c8f4f8b6).
 *
 * Megabytes are the test's own: 1 MB = 1,024 KB, the unit of `meminfo`. The bound of some displays: 720 x 1600 681 MB, 1200 x 1920 (the Lenovo) 813 MB, 1080 x 2400 846 MB, 1224 x 2720 931 MB,
 * 2560 x 1600 1,018 MB. Pure, so it is unit tested (`MemoryBoundTest`).
 */
object MemoryBound {
    const val BASE_MB = 550
    const val HWUI_CACHE_BYTES_PER_PIXEL = 48
    const val WINDOW_BUFFER_BYTES_PER_PIXEL = 12
    const val DRIVER_FACTOR = 2

    /** 2 x (48 + 12) = 120 bytes a pixel of the display. */
    const val BYTES_PER_PIXEL = DRIVER_FACTOR * (HWUI_CACHE_BYTES_PER_PIXEL + WINDOW_BUFFER_BYTES_PER_PIXEL)

    /** The bound in KB for a display of [widthPx] x [heightPx] pixels. */
    fun totalPeakKb(widthPx: Int, heightPx: Int): Int {
        require(widthPx > 0 && heightPx > 0) { "a display has a size" }
        return (BASE_MB * 1024L + BYTES_PER_PIXEL.toLong() * widthPx * heightPx / 1024).toInt()
    }

    /** How the bound was computed, for the failure message and the report: "550 MB + 120 B x 1200 x 1920 = 813 MB". */
    fun describe(widthPx: Int, heightPx: Int): String = "$BASE_MB MB + $BYTES_PER_PIXEL B x $widthPx x $heightPx = ${totalPeakKb(widthPx, heightPx) / 1024} MB"
}

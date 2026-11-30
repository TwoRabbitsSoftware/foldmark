// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** SH-06's one line, as the frame has it: "Highlight · Yellow · today, 21:30" (the architect's NIT-5). Sample text uses place names. */
class AnnotationLineTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val made = 1_700_000_000_000L // 2023-11-14 22:13 UTC

    @Test fun `the line has the type, the colour and the date, and the author last only when there is one`() {
        assertEquals("Highlight · Yellow · today, 22:13", annotationLine("Highlight", "Yellow", "today, 22:13", null))
        assertEquals("a blank author is none", "Highlight · Yellow · today, 22:13", annotationLine("Highlight", "Yellow", "today, 22:13", "  "))
        assertEquals("Mark from another app · Teal · today, 22:13 · Zrenjanin", annotationLine("Mark from another app", "Teal", "today, 22:13", "Zrenjanin"))
        assertEquals("a mark with no date has no date part", "Drawing · Red", annotationLine("Drawing", "Red", null, null))
    }

    @Test fun `a mark made today says today and the time, any other day gives the date`() {
        val sameDay = annotationDateText(made, made + 3_600_000L / 2, utc) { time -> "today, $time" }
        assertTrue("today with a time: $sameDay", sameDay.startsWith("today, ") && sameDay.length > "today, ".length)
        val threeDaysLater = annotationDateText(made, made + 3L * 86_400_000L, utc) { time -> "today, $time" }
        assertFalse("another day is not today: $threeDaysLater", threeDaysLater.startsWith("today"))
        assertTrue("it has the date in it: $threeDaysLater", threeDaysLater.contains("2023") || threeDaysLater.contains("23"))
    }
}

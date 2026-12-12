// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [ListAppearance]: the shaded rows go behind MuPDF's text, where its rows are. */
class ListAppearanceTest {
    /** MuPDF's appearance of a 150 x 70 list box with four towns at 11 pt (taken from a saved file). */
    private val mupdf = "/Tx BMC\nq\n1 w\n0 G\n.5 .5 149 69 re\ns\n1 1 148 68 re\nW\nn\nBT\n0 g\n2 68 Td\n" +
        listOf("Valjevo", "Sabac", "Kragujevac", "Nis", "Cacak", "Uzice", "Zabalj").joinToString("") { "0 -12.276001 Td\n/Helv 11 Tf\n($it) Tj\n" } + "ET\nQ\nEMC\n"

    /** MuPDF's appearance of the same box when an option has a letter its simple font lacks (č): a composite font, the box turned upside down, no step before the first row. */
    private val turned = "/Tx BMC\nq\n1 1 148 68 re\nW\nn\n1 0 0 -1 -0 70 cm\nq\n2 2 144 90 re\nW n\n0 0 0 rg\nBT\n/F0 11 Tf\n1 0 0 -1 2 11.900001 Tm\n[<00370042>]TJ\n" +
        (1..11).joinToString("") { "0 -13.200001 Td\n[<002f004a00dd>]TJ\n" } + "ET\nQ\nQ\nEMC\n"

    private fun rects(content: String) = Regex("""(?m)^1 (-?[0-9.]+) 148\.000 12\.276 re$""").findAll(content).map { "%.3f".format(java.util.Locale.US, it.groupValues[1].toFloat()) }.toList()

    private fun turnedRects(content: String) = Regex("""(?m)^1 (-?[0-9.]+) 148\.000 13\.200 re$""").findAll(content).map { "%.3f".format(java.util.Locale.US, it.groupValues[1].toFloat()) }.toList()

    /** What [ListAppearance.shade] added: taken out again, the stream must be MuPDF's own, to the byte (no text is moved). */
    private fun without(shaded: String) = shaded.replace(Regex("""(?s)q\n0\.600006 0\.756866 0\.854904 rg\n.*?Q\n(?=BT\n)"""), "")

    @Test fun thePickedRowsAreShadedBehindTheTextAtTheirRows() {
        val shaded = ListAppearance.shade(mupdf, 150f, listOf(0, 2))!!
        assertTrue("the shade comes before the text", shaded.indexOf("re\nf\n") < shaded.indexOf("BT\n"))
        // row 0's baseline is 68 - 12.276; its shade starts a quarter row below it; row 2's is two rows lower
        assertEquals(listOf("52.655", "28.103"), rects(shaded))
        assertEquals("nothing of MuPDF's is changed", mupdf, without(shaded))
    }

    @Test fun picksBelowTheBoxSayWhereTheListMustBegin() {
        // five rows fit in the box
        assertEquals(0, ListAppearance.topFor(mupdf, 70f, listOf(0, 4)))
        assertEquals(2, ListAppearance.topFor(mupdf, 70f, listOf(5, 6)))
        assertEquals("picks too far apart: from the first of them", 1, ListAppearance.topFor(mupdf, 70f, listOf(1, 6)))
        assertEquals(6, ListAppearance.topFor(turned, 70f, listOf(8, 10)))
    }

    @Test fun inAnUpsideDownBoxTheShadeIsAtTheRowsToo() {
        val shaded = ListAppearance.shade(turned, 150f, listOf(0, 2))!!
        // y goes down: row 0's baseline is 11.9, its shade starts three quarters of a row above it; row 2's is two rows lower
        assertEquals(listOf("2.000", "28.400"), turnedRects(shaded))
        assertEquals("nothing of MuPDF's is changed", turned, without(shaded))
    }

    @Test fun aPickBeforeTheFirstRowDrawnIsLeftOut() {
        assertEquals(listOf("15.200"), turnedRects(ListAppearance.shade(turned, 150f, listOf(-2, 1))!!))
    }

    @Test fun aStreamThatIsNotAListsIsLeftAlone() {
        val textField = "/Tx BMC\nBT\n2 3 Td\n(x) Tj\nET\nEMC\n"
        assertNull(ListAppearance.shade(textField, 150f, listOf(0)))
        assertNull(ListAppearance.topFor(textField, 20f, listOf(0)))
        assertNull(ListAppearance.shade(mupdf, 150f, emptyList()))
    }
}

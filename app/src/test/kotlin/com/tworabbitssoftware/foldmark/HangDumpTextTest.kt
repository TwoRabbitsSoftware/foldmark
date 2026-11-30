// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A hang dump must survive Android's log: pieces under the limit, the main thread first, nothing lost (the Settings hang of 2026-11-27 lost its main thread to the cut). */
class HangDumpTextTest {
    private fun thread(name: String, frames: Int = 30, width: Int = 150) =
        HangDumpText.ThreadStack(name, "RUNNABLE", (1..frames).map { i -> "com.tworabbitssoftware.foldmark.Frame$i.method${"x".repeat(width)}(File.kt:$i)" })

    /** 40 threads of 30 long frames: about 250 KB, the main thread last in the list (Thread.getAllStackTraces has no order). */
    private fun longDump() = HangDumpText.render((1..39).map { thread("worker-$it") } + thread("main"), mainName = "main")

    @Test fun everyPieceOfALongDumpIsUnderTheLimit() {
        val dump = longDump()
        assertTrue("the dump is long (${dump.length} chars)", dump.length > 100_000)
        val pieces = HangDumpText.pieces(dump)
        assertTrue("there are several pieces (${pieces.size})", pieces.size > 20)
        for ((i, p) in pieces.withIndex()) assertTrue("piece $i is ${p.toByteArray(Charsets.UTF_8).size} bytes, over ${HangDumpText.PIECE_LIMIT_BYTES}", p.toByteArray(Charsets.UTF_8).size <= HangDumpText.PIECE_LIMIT_BYTES)
    }

    @Test fun theMainThreadIsFirst() {
        val dump = longDump()
        assertTrue("the dump starts with the main thread, not '${dump.lineSequence().first()}'", dump.startsWith("main ("))
        assertTrue("so does the first piece", HangDumpText.pieces(dump).first().startsWith("main ("))
    }

    @Test fun noLineIsLost() {
        val dump = longDump()
        assertEquals("the pieces together are the dump", dump, HangDumpText.pieces(dump).joinToString(""))
    }

    @Test fun aLineLongerThanThePieceIsCutAndStillNotLost() {
        val text = "short\n" + "y".repeat(10_000) + "\nend\n"
        val pieces = HangDumpText.pieces(text, limitBytes = 1_000)
        assertTrue(pieces.all { it.toByteArray(Charsets.UTF_8).size <= 1_000 })
        assertEquals(text, pieces.joinToString(""))
    }

    @Test fun lettersOfMoreThanOneByteAreCountedInBytesAndNotSplit() {
        val text = ("Čačak Ćuprija Đurđevdan Šabac Žabalj ".repeat(40) + "\n").repeat(30)
        val pieces = HangDumpText.pieces(text, limitBytes = 700)
        assertTrue(pieces.all { it.toByteArray(Charsets.UTF_8).size <= 700 })
        assertEquals(text, pieces.joinToString(""))
        assertTrue("no piece ends in the middle of a letter", pieces.all { String(it.toByteArray(Charsets.UTF_8), Charsets.UTF_8) == it })
    }

    @Test fun anEmptyDumpIsOneEmptyPieceOrNone() {
        assertEquals("", HangDumpText.pieces("").joinToString(""))
    }
}

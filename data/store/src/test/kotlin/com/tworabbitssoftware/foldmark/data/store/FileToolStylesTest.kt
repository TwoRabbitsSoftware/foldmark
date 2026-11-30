// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolPalette
import com.tworabbitssoftware.foldmark.core.model.ToolStyle
import com.tworabbitssoftware.foldmark.core.model.ToolStyleDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** F-44 (each tool remembers its colour, thickness and opacity, also after a restart) and F-84 (the "Draw with stylus only" setting), in the store (WO-19). */
class FileToolStylesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file() = File(tmp.root, "prefs.kv")

    private val thirdPenColour = ToolPalette.penColours[2] // F-44's acceptance line: "the pen set to the 3rd colour"

    @Test fun aToolThatWasNeverChosenForHasItsDefault() {
        val styles = FileToolStyles(RecentPrefs(file()))
        for (tool in ToolKind.entries) assertEquals(tool.name, ToolStyleDefaults.of(tool), styles.styleOf(tool))
        assertEquals("Highlight starts at 40 %", 0.4f, styles.styleOf(ToolKind.Highlight).opacity)
        assertEquals("Highlighter pen starts at 50 %", 0.5f, styles.styleOf(ToolKind.HighlighterPen).opacity)
    }

    @Test fun thePenSetToItsThirdColourStillHasItAfterARestart() {
        val prefs = RecentPrefs(file())
        val styles = FileToolStyles(prefs)
        val chosen = styles.styleOf(ToolKind.Pen).copy(colorArgb = thirdPenColour.argb)
        styles.setStyle(ToolKind.Pen, chosen)
        val restarted = FileToolStyles(RecentPrefs(file())) // what the next start reads
        assertEquals(chosen, restarted.styleOf(ToolKind.Pen))
        assertEquals("red, the third of the pen's colours", "red", ToolPalette.penColours.first { it.argb == restarted.styleOf(ToolKind.Pen).colorArgb }.key)
        assertEquals("the other tools were not touched", ToolStyleDefaults.of(ToolKind.HighlighterPen), restarted.styleOf(ToolKind.HighlighterPen))
    }

    @Test fun everyToolKeepsItsOwnColourThicknessAndOpacity() {
        val styles = FileToolStyles(RecentPrefs(file()))
        val highlight = ToolStyle(ToolPalette.markupColours[4].argb, 1f, 0.7f)
        val pen = ToolStyle(ToolPalette.penColours[6].argb, 3.5f, 1f)
        val squiggly = ToolStyle(ToolPalette.markupColours[7].argb, 2f, 1f)
        styles.setStyle(ToolKind.Highlight, highlight)
        styles.setStyle(ToolKind.Pen, pen)
        styles.setStyle(ToolKind.Squiggly, squiggly)
        val restarted = FileToolStyles(RecentPrefs(file()))
        assertEquals(highlight, restarted.styleOf(ToolKind.Highlight))
        assertEquals(pen, restarted.styleOf(ToolKind.Pen))
        assertEquals(squiggly, restarted.styleOf(ToolKind.Squiggly))
        assertEquals(ToolStyleDefaults.of(ToolKind.Underline), restarted.styleOf(ToolKind.Underline))
    }

    @Test fun theVersionRisesWithEachChangeAndNotWithAnUnchangedWrite() {
        val styles = FileToolStyles(RecentPrefs(file()))
        assertEquals(0L, styles.styleVersion.value)
        val chosen = ToolStyle(ToolPalette.markupColours[1].argb, 1f, 1f)
        styles.setStyle(ToolKind.Underline, chosen)
        assertEquals(1L, styles.styleVersion.value)
        styles.setStyle(ToolKind.Underline, chosen) // the same again: nobody is told
        assertEquals(1L, styles.styleVersion.value)
        styles.setStyle(ToolKind.Underline, chosen.copy(thicknessPt = 2f))
        assertEquals(2L, styles.styleVersion.value)
    }

    @Test fun aDamagedValueReadsAsTheDefaultOfTheTool() {
        val prefs = RecentPrefs(file())
        for (bad in listOf("", "nonsense", "FFE53935 2.0", "FFE53935 -1 1.0", "FFE53935 0 1.0", "FFE53935 2.0 1.5", "FFE53935 2.0 -0.1", "FFE53935 NaN 1.0", "XYZ 2.0 1.0", "E53935 2.0 1.0", "FFE53935 2.0 1.0 9")) {
            prefs.putToolStyleText(ToolKind.Pen, bad)
            assertEquals("'$bad' reads as the default", ToolStyleDefaults.of(ToolKind.Pen), FileToolStyles(prefs).styleOf(ToolKind.Pen))
        }
    }

    @Test fun aMissingOrUnreadableFileReadsAsTheDefaults() {
        file().writeBytes(byteArrayOf(0, 1, 2, 3, 0x7F))
        assertEquals(ToolStyleDefaults.of(ToolKind.Pen), FileToolStyles(RecentPrefs(file())).styleOf(ToolKind.Pen))
    }

    @Test fun resetAllSettingsResetsTheToolStylesAndTheStylusSettingToo() {
        val prefs = RecentPrefs(file())
        val styles = FileToolStyles(prefs)
        styles.setStyle(ToolKind.Pen, ToolStyle(thirdPenColour.argb, 6f, 1f))
        prefs.drawWithStylusOnly = true
        val before = styles.styleVersion.value
        prefs.resetAll()
        assertEquals(ToolStyleDefaults.of(ToolKind.Pen), styles.styleOf(ToolKind.Pen))
        assertFalse(prefs.drawWithStylusOnly)
        assertTrue("a screen that shows a style is told", styles.styleVersion.value > before)
        assertEquals("and a restart reads the defaults too", ToolStyleDefaults.of(ToolKind.Pen), FileToolStyles(RecentPrefs(file())).styleOf(ToolKind.Pen))
    }

    @Test fun aWriteThatFailsKeepsTheChoiceInMemoryForThisRun() {
        val prefs = RecentPrefs(file())
        val styles = FileToolStyles(prefs)
        File(tmp.root, "prefs.kv.tmp").mkdirs() // what the file is replaced through is a folder: every write fails
        File(tmp.root, "prefs.kv.tmp/block").writeText("x")
        val chosen = ToolStyle(thirdPenColour.argb, 2f, 1f)
        styles.setStyle(ToolKind.Pen, chosen)
        assertEquals("the sheet answers the touch", chosen, styles.styleOf(ToolKind.Pen))
        assertTrue("and readers are told", styles.styleVersion.value > 0L)
        assertEquals("a restart does not have it: nothing could be written", ToolStyleDefaults.of(ToolKind.Pen), FileToolStyles(RecentPrefs(file())).styleOf(ToolKind.Pen))
    }

    // ---------------------------------------------------------------- the stylus setting (F-84, S-06)

    @Test fun drawWithStylusOnlyIsOffByDefaultAndTheChoiceSurvivesARestart() {
        val prefs = RecentPrefs(file())
        assertFalse("off by default", prefs.drawWithStylusOnly)
        prefs.drawWithStylusOnly = true
        assertTrue(RecentPrefs(file()).drawWithStylusOnly)
        prefs.drawWithStylusOnly = false
        assertFalse(RecentPrefs(file()).drawWithStylusOnly)
    }

    @Test fun onlyAnExplicitTrueTurnsTheStylusSettingOn() {
        file().writeText("# Foldmark key=value\ndraw_with_stylus_only=yes\n")
        assertFalse(RecentPrefs(file()).drawWithStylusOnly)
        file().writeBytes(byteArrayOf(0, 1, 2, 3))
        assertFalse("a damaged file reads as off", RecentPrefs(file()).drawWithStylusOnly)
    }

    @Test fun theStylusSettingMovesTheSettingsVersionButNotTheStyleVersion() {
        val prefs = RecentPrefs(file())
        val settings = prefs.version.value
        prefs.drawWithStylusOnly = true
        assertTrue(prefs.version.value > settings)
        assertEquals(0L, prefs.toolStyleVersion.value)
        assertNull(prefs.toolStyleText(ToolKind.Pen))
    }

    // ---------------------------------------------------------------- from memory, not from the file (the review's MIN-1 and NIT-1 of WO-19)

    /** A file that counts how often the store looks at it: every read of the settings starts with `isFile` (KeyValueFile.read). */
    private class CountingFile(path: File) : File(path.path) {
        @Volatile var looks = 0

        override fun isFile(): Boolean {
            looks++
            return super.isFile()
        }
    }

    /** WO-20 asks for the style and for the stylus setting on every touch: after the first answer a touch reads and parses no file, however many there are. */
    @Test fun aTouchReadsNoFileAfterTheFirstAnswer() {
        val counted = CountingFile(file())
        RecentPrefs(counted).also { FileToolStyles(it).setStyle(ToolKind.Pen, ToolStyle(thirdPenColour.argb, 6f, 1f)); it.drawWithStylusOnly = true }
        val prefs = RecentPrefs(counted) // a new start
        val styles = FileToolStyles(prefs)
        assertTrue("the first answer reads what the file says", prefs.drawWithStylusOnly)
        assertEquals(6f, styles.styleOf(ToolKind.Pen).thicknessPt)
        val after = counted.looks
        repeat(5_000) {
            assertTrue(prefs.drawWithStylusOnly)
            assertEquals(6f, styles.styleOf(ToolKind.Pen).thicknessPt)
            styles.styleOf(ToolKind.HighlighterPen)
        }
        assertEquals("5 000 touches looked at the file", after, counted.looks)
    }

    @Test fun aWriteIsSeenAtOnceAndNeedsNoReadOfTheFile() {
        val counted = CountingFile(file())
        val prefs = RecentPrefs(counted)
        val styles = FileToolStyles(prefs)
        assertFalse(prefs.drawWithStylusOnly)
        val chosen = ToolStyle(thirdPenColour.argb, 3f, 0.5f)
        styles.setStyle(ToolKind.Pen, chosen)
        prefs.drawWithStylusOnly = true
        val after = counted.looks // a write reads the file once, to keep the other settings; that is not a touch
        assertEquals(chosen, styles.styleOf(ToolKind.Pen))
        assertTrue(prefs.drawWithStylusOnly)
        assertEquals(after, counted.looks)
        prefs.drawWithStylusOnly = false
        assertFalse("a change applies at once", prefs.drawWithStylusOnly)
    }

    @Test fun aValueWrittenByAnotherInstanceIsSeenAfterTheCacheIsReloaded() {
        val mine = RecentPrefs(file())
        val styles = FileToolStyles(mine)
        assertFalse(mine.drawWithStylusOnly)
        assertEquals(ToolStyleDefaults.of(ToolKind.Pen), styles.styleOf(ToolKind.Pen))
        val other = RecentPrefs(file()) // another object over the same file (a test, or a second process of the app)
        val chosen = ToolStyle(thirdPenColour.argb, 9f, 1f)
        FileToolStyles(other).setStyle(ToolKind.Pen, chosen)
        other.drawWithStylusOnly = true
        assertFalse("kept in memory until it is read again", mine.drawWithStylusOnly)
        mine.reloadCache() // what HomeData does, off the main thread, when the version moves
        assertTrue(mine.drawWithStylusOnly)
        assertEquals(chosen, styles.styleOf(ToolKind.Pen))
    }

    @Test fun aFileThatCannotBeReadReadsAsTheDefaultsAfterTheReload() {
        val prefs = RecentPrefs(file())
        FileToolStyles(prefs).setStyle(ToolKind.Pen, ToolStyle(thirdPenColour.argb, 6f, 1f))
        prefs.drawWithStylusOnly = true
        file().delete()
        assertTrue("a touch does not look: the value in memory", prefs.drawWithStylusOnly)
        prefs.reloadCache()
        assertFalse(prefs.drawWithStylusOnly)
        assertEquals(ToolStyleDefaults.of(ToolKind.Pen), FileToolStyles(prefs).styleOf(ToolKind.Pen))
    }

    /** NIT-1: a style kept only in memory (a write that failed) must not outlive "Reset all settings". */
    @Test fun resetAllSettingsAlsoForgetsAStyleKeptOnlyInMemoryAfterAFailedWrite() {
        val prefs = RecentPrefs(file())
        val styles = FileToolStyles(prefs)
        val block = File(tmp.root, "prefs.kv.tmp")
        block.mkdirs() // what the file is replaced through is a folder: every write fails
        File(block, "block").writeText("x")
        val chosen = ToolStyle(thirdPenColour.argb, 2f, 1f)
        styles.setStyle(ToolKind.Pen, chosen)
        assertEquals("kept for this run", chosen, styles.styleOf(ToolKind.Pen))
        block.deleteRecursively() // the storage works again
        val before = styles.styleVersion.value
        prefs.resetAll()
        assertEquals("the reset took it too", ToolStyleDefaults.of(ToolKind.Pen), styles.styleOf(ToolKind.Pen))
        assertTrue("a screen that shows it is told", styles.styleVersion.value > before)
    }

    @Test fun aResetThatFailsLeavesAStyleKeptOnlyInMemoryAsItWas() {
        val prefs = RecentPrefs(file())
        val styles = FileToolStyles(prefs)
        val block = File(tmp.root, "prefs.kv.tmp")
        block.mkdirs()
        File(block, "block").writeText("x")
        val chosen = ToolStyle(thirdPenColour.argb, 2f, 1f)
        styles.setStyle(ToolKind.Pen, chosen)
        try {
            prefs.resetAll()
            org.junit.Assert.fail("the reset must fail while the storage does")
        } catch (_: java.io.IOException) {
        }
        assertEquals("nothing was reset", chosen, styles.styleOf(ToolKind.Pen))
    }

    // ---------------------------------------------------------------- written on another thread (the review's NIT-3), one lock (NIT-1)

    /** A file that remembers the threads that write it: `KeyValueFile.write` starts with `parentFile`, and every read with `isFile`. */
    private class ThreadFile(path: File) : File(path.path) {
        val writers = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        @Volatile var writes = 0

        override fun getParentFile(): File? {
            writers += Thread.currentThread().name
            writes++
            return super.getParentFile()
        }
    }

    private fun writerThread() = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "style-writer") }

    /** SH-02 chooses on the main thread, once per step of the opacity slider: the style is in force at once, and no write is made on the caller's thread. */
    @Test fun draggingTheOpacitySliderWritesNothingOnTheCallersThread() {
        val onDisk = ThreadFile(file())
        val executor = writerThread()
        val prefs = RecentPrefs(onDisk)
        val styles = FileToolStyles(prefs, executor)
        styles.styleOf(ToolKind.HighlighterPen) // the first read of the file, before the drag
        val caller = Thread.currentThread().name
        val told = styles.styleVersion.value
        for (step in 1..50) {
            val style = styles.styleOf(ToolKind.HighlighterPen).copy(opacity = step / 100f)
            styles.setStyle(ToolKind.HighlighterPen, style)
            assertEquals("in force at once, before any write", step / 100f, styles.styleOf(ToolKind.HighlighterPen).opacity)
        }
        assertTrue("readers were told", styles.styleVersion.value > told)
        styles.flush()
        assertFalse("no write was made on the thread that chose (it is '$caller'); the writers: ${onDisk.writers}", caller in onDisk.writers)
        assertEquals(setOf("style-writer"), onDisk.writers)
        assertTrue("a step the next one overtook is not written: ${onDisk.writes} writes for 50 steps", onDisk.writes <= 50)
        assertEquals("the file has the last step", 0.5f, FileToolStyles(RecentPrefs(file())).styleOf(ToolKind.HighlighterPen).opacity)
        executor.shutdown()
    }

    /** The review's NIT-1: a style chosen after Home was closed (its writer thread ended, the executor refuses) is still written, on the caller's thread, and nothing is thrown at the caller. */
    @Test fun aChoiceMadeAfterTheWriterEndedIsWrittenOnTheCallersThread() {
        val onDisk = ThreadFile(file())
        val executor = writerThread()
        val styles = FileToolStyles(RecentPrefs(onDisk), executor)
        executor.shutdown() // Home was closed: the writer thread has ended with it
        val chosen = ToolStyle(thirdPenColour.argb, 4f, 1f)
        styles.setStyle(ToolKind.Pen, chosen) // must not throw RejectedExecutionException
        assertEquals("in force", chosen, styles.styleOf(ToolKind.Pen))
        assertEquals("and in the file, written here", chosen, FileToolStyles(RecentPrefs(file())).styleOf(ToolKind.Pen))
        assertTrue("on the caller's thread: ${onDisk.writers}", Thread.currentThread().name in onDisk.writers)
        styles.flush() // a closed executor has nothing to wait for
    }

    @Test fun aWriteThatFailsOnTheWriterThreadKeepsTheChoiceInMemoryAndAResetTakesItAway() {
        val executor = writerThread()
        val prefs = RecentPrefs(file())
        val styles = FileToolStyles(prefs, executor)
        val block = File(tmp.root, "prefs.kv.tmp")
        block.mkdirs()
        File(block, "block").writeText("x")
        val chosen = ToolStyle(thirdPenColour.argb, 2f, 1f)
        styles.setStyle(ToolKind.Pen, chosen)
        styles.flush()
        assertEquals("still in force after the failed write", chosen, styles.styleOf(ToolKind.Pen))
        block.deleteRecursively()
        prefs.resetAll()
        assertEquals(ToolStyleDefaults.of(ToolKind.Pen), styles.styleOf(ToolKind.Pen))
        styles.flush()
        assertEquals("and no late write brings it back", ToolStyleDefaults.of(ToolKind.Pen), FileToolStyles(RecentPrefs(file())).styleOf(ToolKind.Pen))
        executor.shutdown()
    }

    @Test fun aChoiceOfOneToolDoesNotUndoAChoiceOfAnotherWhileTheirWritesAreOnTheirWay() {
        val executor = writerThread()
        val styles = FileToolStyles(RecentPrefs(file()), executor)
        val pen = ToolStyle(thirdPenColour.argb, 6f, 1f)
        val marker = ToolStyle(ToolStyleDefaults.of(ToolKind.HighlighterPen).colorArgb, 22f, 0.7f)
        styles.setStyle(ToolKind.Pen, pen)
        styles.setStyle(ToolKind.HighlighterPen, marker)
        styles.flush()
        val restarted = FileToolStyles(RecentPrefs(file()))
        assertEquals(pen, restarted.styleOf(ToolKind.Pen))
        assertEquals(marker, restarted.styleOf(ToolKind.HighlighterPen))
        executor.shutdown()
    }

    /** NIT-1: a reload and a write are each one step under the lock, so a reload that started earlier cannot store older text over a newer write. */
    @Test fun aReloadRacingWithWritesNeverLeavesOlderTextInMemory() {
        val prefs = RecentPrefs(file())
        prefs.drawWithStylusOnly = false
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val reloader = Thread { while (!stop.get()) prefs.reloadCache() }
        reloader.start()
        repeat(1_500) { prefs.drawWithStylusOnly = it % 2 == 0 }
        prefs.drawWithStylusOnly = true // the last write
        stop.set(true)
        reloader.join()
        assertTrue("memory has the last write", prefs.drawWithStylusOnly)
        assertTrue("and so has the file", RecentPrefs(file()).drawWithStylusOnly)
    }

    /**
     * MIN-1 of the review of the cache NITs: a "Reset all settings" that comes while the writer thread is **already writing** a style (it has taken the style from memory and waits for the settings' lock)
     * must not have that style land in the file after the reset. (The reviewer's probe, kept as a test.)
     */
    @Test fun aResetDuringAWriteThatIsAlreadyUnderWayIsNotUndone() {
        val prefs = RecentPrefs(file())
        var writer: Thread? = null
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "probe-writer").also { writer = it } }
        val styles = FileToolStyles(prefs, executor)
        styles.styleOf(ToolKind.Pen) // the first read: the snapshot is in memory, no lock is needed to read it again
        val red = ToolStyle(thirdPenColour.argb, 6f, 1f)
        synchronized(prefs) {
            styles.setStyle(ToolKind.Pen, red) // in memory at once; the write is queued
            val until = System.nanoTime() + 10_000_000_000L
            while (writer?.state != Thread.State.BLOCKED && System.nanoTime() < until) Thread.yield() // the writer waits for the settings' lock, style in hand
            assertEquals("the writer is in the middle of its write", Thread.State.BLOCKED, writer?.state)
            prefs.resetAll() // the same lock: it runs now, before the writer's file write
        }
        styles.flush()
        executor.shutdown()
        assertEquals("after the reset the pen is the default in memory", ToolStyleDefaults.of(ToolKind.Pen), styles.styleOf(ToolKind.Pen))
        assertEquals("and in the file (a restart)", ToolStyleDefaults.of(ToolKind.Pen), FileToolStyles(RecentPrefs(file())).styleOf(ToolKind.Pen))
    }

    @Test fun aWriteWithNoResetSinceStillLands() {
        val prefs = RecentPrefs(file())
        assertTrue(prefs.putToolStyleText(ToolKind.Pen, FileToolStyles.format(ToolStyle(thirdPenColour.argb, 2f, 1f)), unlessResetSince = prefs.resets))
        assertFalse("a reset since: not written", prefs.also { it.resetAll() }.putToolStyleText(ToolKind.Pen, "x", unlessResetSince = 0L))
    }

    /**
     * NIT-2 of the review of the NIT batch (round 2): the writer is in the middle of writing style A when Home closes (the executor is shut down); the reader picks B, which the executor refuses and which
     * is written inline. **The inline write must come after the writer's**, or the file ends up with A and memory has forgotten B. The executor here records when it is waited for and what the file held then.
     */
    @Test fun aRefusedWriteWaitsForTheEndingWriterBeforeItWritesInline() {
        val prefs = RecentPrefs(file())
        val real = java.util.concurrent.Executors.newSingleThreadExecutor()
        var waited = 0
        var fileThen: String? = null
        val shutDown = object : java.util.concurrent.AbstractExecutorService() {
            override fun execute(command: Runnable) = throw java.util.concurrent.RejectedExecutionException("Home is closed")
            override fun shutdown() = real.shutdown()
            override fun shutdownNow(): MutableList<Runnable> = real.shutdownNow()
            override fun isShutdown() = true
            override fun isTerminated() = real.isTerminated
            override fun awaitTermination(timeout: Long, unit: java.util.concurrent.TimeUnit): Boolean {
                waited++
                fileThen = RecentPrefs(file()).toolStyleText(ToolKind.Pen)
                return real.awaitTermination(timeout, unit)
            }
        }
        real.shutdown()
        val styles = FileToolStyles(prefs, shutDown)
        val blue = ToolStyle(ToolPalette.penColours[4].argb, 3f, 1f)
        styles.setStyle(ToolKind.Pen, blue)
        assertEquals("the refused write waited for the writer to end", 1, waited)
        assertNull("and had not written yet when it waited (the writer's write comes first)", fileThen)
        assertEquals("then it wrote inline: a restart has the choice", blue, FileToolStyles(RecentPrefs(file())).styleOf(ToolKind.Pen))
    }

    /** The same race with the real executor: the writer waits for the settings' lock with style A in hand, Home closes, B is chosen. The lock is let go while the refused write waits: B is the last write. **A guard only: it can pass without the wait** (two threads waiting for one lock wake in no fixed order); `aRefusedWriteWaitsForTheEndingWriterBeforeItWritesInline` is the proof. */
    @Test fun theLastChoiceIsTheOneInTheFileWhenHomeClosesInTheMiddleOfAWrite() {
        val prefs = RecentPrefs(file())
        var writer: Thread? = null
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "race-writer").also { writer = it } }
        val styles = FileToolStyles(prefs, executor)
        styles.styleOf(ToolKind.Pen)
        val a = ToolStyle(thirdPenColour.argb, 6f, 1f)
        val b = ToolStyle(ToolPalette.penColours[4].argb, 3f, 1f)
        val holding = java.util.concurrent.CountDownLatch(1)
        val letGo = java.util.concurrent.CountDownLatch(1)
        val holder = Thread { synchronized(prefs) { holding.countDown(); letGo.await() } }
        holder.start()
        holding.await()
        styles.setStyle(ToolKind.Pen, a) // the writer takes A and waits for the lock
        val until = System.nanoTime() + 10_000_000_000L
        while (writer?.state != Thread.State.BLOCKED && System.nanoTime() < until) Thread.yield()
        assertEquals("the writer is in the middle of its write", Thread.State.BLOCKED, writer?.state)
        executor.shutdown() // Home closes
        java.util.Timer(true).schedule(object : java.util.TimerTask() { override fun run() = letGo.countDown() }, 150L) // the lock is let go while B waits
        styles.setStyle(ToolKind.Pen, b) // refused: it waits for the writer, then writes
        holder.join()
        assertEquals("memory has B", b, styles.styleOf(ToolKind.Pen))
        assertEquals("and the file has B, not the older A", b, FileToolStyles(RecentPrefs(file())).styleOf(ToolKind.Pen))
    }
}

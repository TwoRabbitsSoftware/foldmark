// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolStyle
import com.tworabbitssoftware.foldmark.core.model.ToolStyleDefaults
import com.tworabbitssoftware.foldmark.core.model.ToolStyles
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.util.Locale

/**
 * Each tool's remembered style (F-44, WO-19): **implements WO-17's [ToolStyles]** over the settings file ([RecentPrefs]), so a choice survives a restart and "Reset all settings" resets it too
 * (10-settings). The text kept for a tool is `<AARRGGBB hex> <thickness in points> <opacity>`.
 *
 * - **A tool nobody chose for, or a value that is damaged** (not three parts, a colour or a number that does not read, a thickness not above 0, an opacity outside 0 to 1), **reads as the tool's default**
 *   ([ToolStyleDefaults]): the file is never trusted over the rules of [ToolStyle].
 * - **A write that fails** (the phone's storage is full) keeps the choice **in memory for this run** and tells readers as usual, so the sheet answers the touch; it is then lost at the next start,
 *   which is the honest outcome of a store that cannot be written.
 * - **Reads come from memory** (the settings object keeps the file's text, see [RecentPrefs]): a touch of WO-20 asks for the style on every move and never reads or parses the file.
 * - **"Reset all settings" forgets a style kept only in memory too**, not only the file's.
 * - **A choice is kept in memory at once and written by [background]** (the review's NIT-3 of the cache follow-up): SH-02 calls [setStyle] on the main thread, once per step of the opacity slider, and a write of
 *   the settings file there would stall the touch, inside this object's lock. The new style is in force and readers are told before [setStyle] returns; the write follows on the executor's thread (one at a time,
 *   in order, and a step the next one overtook is never written: the latest style of the tool is). With no [background] (tests) the write is done inline. [flush] waits for the writes asked for so far.
 * - [styleVersion] is the settings file's own counter of tool-style writes: it rises with each change and with a reset that took styles away, and a version is never reused.
 */
class FileToolStyles(private val prefs: RecentPrefs, private val background: java.util.concurrent.Executor? = null) : ToolStyles {
    private val inMemory = HashMap<ToolKind, ToolStyle>()
    private var resetsSeen = prefs.resets

    /** "Reset all settings" ran since the last call: a style that was kept only in memory (a write that failed) goes with the reset, as the file's styles do (the review's NIT-1). */
    private fun forgetWhatWasResetAway() {
        val resets = prefs.resets
        if (resets != resetsSeen) {
            resetsSeen = resets
            inMemory.clear()
        }
    }

    override val styleVersion: StateFlow<Long> get() = prefs.toolStyleVersion

    @Synchronized override fun styleOf(tool: ToolKind): ToolStyle {
        forgetWhatWasResetAway()
        // a style that is not in the file yet (its write is on its way, or it failed) is in force
        inMemory[tool]?.let { return it }
        val text = prefs.toolStyleText(tool) ?: return ToolStyleDefaults.of(tool)
        return parse(text) ?: ToolStyleDefaults.of(tool)
    }

    override fun setStyle(tool: ToolKind, style: ToolStyle) {
        synchronized(this) {
            forgetWhatWasResetAway()
            if (styleOf(tool) == style) return // nothing changed: nobody is told
            inMemory[tool] = style
        }
        prefs.noteToolStyleChangedInMemory() // in force, and readers are told, before anything is written
        val write = Runnable { writeLatest(tool) }
        if (background == null) write.run() else runInBackground(background, write)
    }

    /**
     * Hands [write] to the writer thread; **when that thread has ended with its Home (a closed Home: the executor refuses), the write is made here, on the caller's thread**, so the choice is still
     * written (the review's NIT-1 on the tool styles). A refusal is an [java.util.concurrent.RejectedExecutionException].
     *
     * **The inline write waits first for the writer to end** (briefly, [TERMINATION_WAIT_MILLIS]; the review's NIT-2 of round 2): a writer that was in the middle of writing an older style when it was
     * shut down would otherwise write it AFTER this one, and the file would hold the older choice while memory has forgotten the newer. An executor that is not an [java.util.concurrent.ExecutorService]
     * cannot be waited for; the wait is then skipped.
     */
    private fun runInBackground(executor: java.util.concurrent.Executor, write: Runnable) {
        try {
            executor.execute(write)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            val service = executor as? java.util.concurrent.ExecutorService
            if (service != null) {
                try {
                    service.awaitTermination(TERMINATION_WAIT_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt() // the caller is leaving: write what we have
                }
            }
            write.run()
        }
    }

    /** Writes the latest style of [tool] that is not in the file yet, outside this object's lock (the file may be slow); a failure leaves it in memory for this run. */
    private fun writeLatest(tool: ToolKind) {
        var resets = 0L
        val style = synchronized(this) {
            forgetWhatWasResetAway()
            resets = prefs.resets // read with the style: a reset after this point is seen by the write itself
            inMemory[tool]
        } ?: return // already written by an earlier call, or forgotten by a reset
        try {
            // the readers were told when the choice was made; a reset that came since stops the write (it is checked under the settings' lock)
            if (!prefs.putToolStyleText(tool, format(style), tellReaders = false, unlessResetSince = resets)) return
        } catch (_: IOException) {
            return // the choice stays in memory; the next start does not have it: the honest outcome of a store that cannot be written
        }
        synchronized(this) { if (inMemory[tool] == style) inMemory.remove(tool) }
    }

    /** Waits until the writes asked for so far are done (a test seam: what a restart would read is then in the file). */
    fun flush() {
        val executor = background ?: return
        val done = java.util.concurrent.CountDownLatch(1)
        try {
            executor.execute { done.countDown() }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            return // the writer has ended: nothing is waiting to be written (a refused write was made inline)
        }
        check(done.await(30, java.util.concurrent.TimeUnit.SECONDS)) { "the tool-style writes did not finish" }
    }

    internal companion object {
        /** How long a refused write waits for the writer thread that is ending: a write in the middle of its file is a few milliseconds; this is the most the caller (the main thread) is ever held. */
        const val TERMINATION_WAIT_MILLIS = 500L

        fun format(style: ToolStyle): String = String.format(Locale.ROOT, "%08X %s %s", style.colorArgb, style.thicknessPt, style.opacity)

        fun parse(text: String): ToolStyle? {
            val parts = text.trim().split(' ')
            if (parts.size != 3) return null
            val colour = parts[0].takeIf { it.length == 8 }?.toLongOrNull(16)?.toInt() ?: return null
            val thickness = parts[1].toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: return null
            val opacity = parts[2].toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f } ?: return null
            return ToolStyle(colour, thickness, opacity)
        }
    }
}

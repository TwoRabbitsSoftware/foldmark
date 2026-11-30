// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.scenarios

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PendingState
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.data.files.Digest
import com.tworabbitssoftware.foldmark.data.files.Hashing
import com.tworabbitssoftware.foldmark.data.save.OpenPlan
import com.tworabbitssoftware.foldmark.data.save.SaveOutcome
import com.tworabbitssoftware.foldmark.data.save.SaveStore
import com.tworabbitssoftware.foldmark.data.save.StartupFinding
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import java.io.File

/**
 * INV-1 row 10, "a kill, and the next start", with a REAL kill: the host starts a scenario in the app, the app stops at an exact step, the host kills the
 * process with `kill -9`, and a new run of the app checks what the files left behind. [start] runs in the first process, [verify] in the second.
 */
object KillScenarios {
    val saveSteps = listOf(
        "after-pending-file", "after-changed-check", "after-backup", "after-journal", "before-copy",
        "after-copy-attempt", "after-mark", "before-delete", "after-delete",
    )
    val all = saveSteps + listOf("mid-copy", "auto-mid-copy", "restore-after-decision", "restore-after-ledger-reset", ANNOTATIONS_MID_COPY)

    /** WO-17: an ink operation and a markup operation, and (WO-22) a typed signature, killed in the middle of the copy of a Save; the next start finds the unfinished save, and Finish saving writes all three. */
    const val ANNOTATIONS_MID_COPY = "annotations-mid-copy"

    private val inkOp = EditOp.AddInk(0, listOf(listOf(InkPoint(10f, 10f), InkPoint(40f, 30f), InkPoint(80f, 12f))), 0xFF1E88E5.toInt(), 3f, 1f, AnnotationId("fm-kill-ink"))
    private val typedOp = EditOp.AddTypedSignature(0, com.tworabbitssoftware.foldmark.core.model.PageRect(20f, 80f, 140f, 120f), "čačak Ćuprija", com.tworabbitssoftware.foldmark.core.model.TypeStyle.Caveat, 0xFF14213D.toInt(), AnnotationId("fm-kill-signature"))
    private val markupOp = EditOp.AddMarkup(0, MarkupKind.Squiggly, listOf(Quad(10f, 50f, 90f, 50f, 10f, 62f, 90f, 62f)), 0xFFE53935.toInt(), 1f, AnnotationId("fm-kill-markup"))

    /** The user's file for a scenario: a big one for the cut-off copy, so the process can be stopped in the middle of the copy. */
    fun originalFor(name: String): ByteArray = TestPdf.build(pages = 3, padBytes = if (name == "mid-copy" || name == "auto-mid-copy" || name == ANNOTATIONS_MID_COPY) 300_000 else 4_000)

    /** Runs the scenario in the first process until it reaches its step and calls [hang] (which does not return: the host kills the process there). */
    suspend fun start(h: Harness, name: String, hang: () -> Unit) {
        h.openDocument()
        if (name == ANNOTATIONS_MID_COPY) {
            h.editWith(inkOp)
            h.editWith(markupOp)
            h.editWith(typedOp)
        } else {
            h.edit(2)
        }
        when (name) {
            in saveSteps -> {
                h.observer.onStep = { if (it == name) hang() }
                h.saver.save()
            }
            "mid-copy", ANNOTATIONS_MID_COPY -> {
                h.observer.onProgress = { done -> if (done >= 100_000) hang() }
                h.saver.save()
            }
            "auto-mid-copy" -> {
                // an AUTOMATIC save (WO-11, F-70): a third edit is made while it runs (right after the new version was written, before its mark), and the process is killed in the middle of the copy
                var madeDuring = false
                h.observer.onStep = {
                    if (it == "after-backup" && !madeDuring) {
                        madeDuring = true
                        kotlinx.coroutines.runBlocking { h.edit(1) }
                    }
                }
                h.observer.onProgress = { done -> if (done >= 100_000) hang() }
                h.saver.save(automatic = true)
            }
            else -> {
                // a save that was cut off before the copy, then the next run starts the Restore
                h.observer.crashAt = "before-copy"
                try {
                    h.saver.save()
                } catch (_: Crash) {
                }
                h.restart()
                h.observer.onStep = { if (it == (if (name == "restore-after-decision") "after-restore-decision" else "after-ledger-reset")) hang() }
                h.saver.restoreOldVersion()
            }
        }
    }

    /** Runs in the new process after the kill. Returns what is wrong; an empty list means the scenario passed. */
    suspend fun verify(h: Harness, name: String): List<String> {
        val problems = ArrayList<String>()
        val original = Hashing.of(h.original.inputStream())

        fun target(): Digest = Hashing.of(h.provider.bytes().inputStream())

        fun completeVersionExists(stage: String) {
            val t = target()
            val journal = SaveStore(h.dirs).readJournal()
            val savedSha = try {
                kotlinx.coroutines.runBlocking { h.ledger.openRecord() }?.sha256
            } catch (_: Exception) {
                null
            }
            val ok = t == original || t.sha256 == savedSha ||
                (journal != null && File(journal.backupFile).isFile && Hashing.of(File(journal.backupFile)) == original && File(journal.pendingFile).isFile)
            if (!ok) problems += "$stage: no complete version is left (file ${t.sizeBytes} bytes, journal ${journal != null})"
        }

        completeVersionExists("right after the kill")
        h.restart(open = false)
        val finding = h.saver.recoverAtStart()
        val expected: Any = when (name) {
            "after-pending-file", "after-changed-check", "after-backup", "after-delete" -> StartupFinding.None
            "after-journal", "before-copy" -> StartupFinding.Unfinished(PendingState.Interrupted, copyStarted = false)
            "mid-copy", "auto-mid-copy", ANNOTATIONS_MID_COPY -> StartupFinding.Unfinished(PendingState.Interrupted, copyStarted = true)
            "after-copy-attempt", "after-mark", "before-delete" -> StartupFinding.FinishedNow
            else -> StartupFinding.RestoreFinished
        }
        if (finding != expected) problems += "the next start found $finding, expected $expected"
        completeVersionExists("after the next start")
        if (name == ANNOTATIONS_MID_COPY) {
            // the two operations are still in the journal, whole, in order (the journal was read by a new process), and neither is counted as saved
            val ops = kotlinx.coroutines.runBlocking { h.ledger.entriesAfterBase() }.map { it.op }
            if (ops != listOf(inkOp, markupOp, typedOp)) problems += "after the kill the journal holds $ops, expected the ink, the markup and then the typed signature operation"
            if (h.ledger.unsavedCount.value != 3) problems += "after the kill the edits still unsaved are ${h.ledger.unsavedCount.value}, expected 3"
        }
        if (name == "auto-mid-copy") {
            // the same recovery as a manual save's kill, and the edit made DURING the automatic save is still after the mark: nothing was marked saved by a save that never finished
            val unsaved = h.ledger.unsavedCount.value
            if (unsaved != 3) problems += "after the kill of an automatic save the edits still unsaved are $unsaved, expected 3 (two before, one made during the save)"
            val after = kotlinx.coroutines.runBlocking { h.ledger.entriesAfter(h.ledger.savedUpToSeq.value) }.map { it.seq }
            if (after != listOf(1L, 2L, 3L)) problems += "the entries after the saved mark are $after, expected 1, 2 and 3 (the one made during the save is after the mark)"
        }

        when (finding) {
            is StartupFinding.Unfinished -> {
                // Finish saving works from here, with no new backup
                h.restart()
                val out = h.saver.save()
                if (out != SaveOutcome.Saved) problems += "Finish saving gave $out"
                if (!TestPdf.looksComplete(h.provider.bytes())) problems += "after Finish saving the file is not a complete PDF"
                if (h.journalExists()) problems += "the journal is still there after Finish saving"
                if (name == ANNOTATIONS_MID_COPY && h.ledger.unsavedCount.value != 0) problems += "after Finish saving both operations should be saved, ${h.ledger.unsavedCount.value} still count as unsaved"
                if (name == ANNOTATIONS_MID_COPY && h.ledger.savedUpToSeq.value != 3L) problems += "after Finish saving the saved mark is ${h.ledger.savedUpToSeq.value}, expected 3 (all three operations)"
            }
            StartupFinding.FinishedNow -> {
                if (h.journalExists() || h.backupExists()) problems += "Match was applied but the journal or the backup is still there"
                if (!TestPdf.looksComplete(h.provider.bytes())) problems += "the file is not a complete PDF"
                h.restart()
                // the document opens from the confirmed new version, or from the old copy with the saved edits replayed; either way nothing is lost
                if (h.ledger.unsavedCount.value != 0) problems += "the saved edits still count as unsaved (${h.ledger.unsavedCount.value})"
            }
            StartupFinding.RestoreFinished -> {
                if (h.journalExists() || h.backupExists()) problems += "Restore was finished but the journal or the backup is still there"
                if (target() != original) problems += "after Restore the file is not the old version"
                if (h.ledger.unsavedCount.value != 0) problems += "after Restore the change count is ${h.ledger.unsavedCount.value}, not 0"
            }
            else -> Unit
        }
        return problems
    }
}

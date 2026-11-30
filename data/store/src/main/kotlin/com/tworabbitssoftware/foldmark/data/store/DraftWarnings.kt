// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.data.files.KeyValueFile
import java.io.File
import java.io.IOException

/** What the 30-day rule says about one draft (F-72). */
sealed interface DraftDecision {
    /** Nothing to do: the draft is young, or it is not a draft the rule may touch. */
    data object Keep : DraftDecision

    /** Home warns about it. [days] is how old the draft is. */
    data class Warn(val days: Int) : DraftDecision

    /** The warning was shown at least [DraftRules.REMOVE_AFTER_WARNING_DAYS] days ago: the draft goes. */
    data object Remove : DraftDecision
}

/**
 * The 30-day draft rule (F-72, INV-1, technical-approach section 5, the audit row "The 30-day draft removal"):
 * - a draft is only a draft while its work state is **Unsaved**; **a pending save is never removed by age** (and a clean file has nothing to remove);
 * - from [WARN_AFTER_DAYS] days after its last change Home warns about it;
 * - it is removed only when at least [REMOVE_AFTER_WARNING_DAYS] days (ESTIMATE) have passed **since the warning was first shown on Home**, and **never while the warning has not been
 *   shown** (an app that was not opened for months finds the draft still there, and warns first);
 * - **a showing counts only for the draft it was shown for**: a record older than the draft's last change (the draft was saved, then a new edit made a new draft) is no showing of this one
 *   (the architect's MAJ-1: a stale record from an earlier draft would have let a new draft go without its warning).
 */
object DraftRules {
    const val WARN_AFTER_DAYS = 30
    const val REMOVE_AFTER_WARNING_DAYS = 3
    private const val DAY_MILLIS = 24L * 60 * 60 * 1000

    /** [changedAtMillis] is when the draft last changed (0 when unknown: nothing is ever removed then); [shownAtMillis] is when its warning was first shown, or null. */
    fun decide(work: WorkState, changedAtMillis: Long, shownAtMillis: Long?, nowMillis: Long): DraftDecision {
        if (work != WorkState.Unsaved || changedAtMillis <= 0L) return DraftDecision.Keep
        val days = ((nowMillis - changedAtMillis) / DAY_MILLIS).toInt()
        if (days < WARN_AFTER_DAYS) return DraftDecision.Keep
        if (shownAtMillis != null && shownAtMillis >= changedAtMillis && nowMillis - shownAtMillis >= REMOVE_AFTER_WARNING_DAYS * DAY_MILLIS) return DraftDecision.Remove
        return DraftDecision.Warn(days)
    }
}

/**
 * When the 30-day warning of each draft was first shown on Home. One small file, replaced whole. A file that is missing or damaged reads as "never shown", which is the safe side: it
 * only delays a removal (the draft is warned about again, and removed three days after that).
 */
class DraftWarnings(private val file: File) {
    private fun read(): Map<String, String> = KeyValueFile.read(file) ?: emptyMap()

    /** When the warning for [id] was first shown, or null when it never was. */
    fun shownAt(id: DocumentId): Long? = read()["shown.${id.value}"]?.toLongOrNull()

    /**
     * Records that the warning for [id] is being shown now. Does nothing when it was shown before FOR THIS DRAFT: the clock runs from the FIRST time. A record older than [changedAtMillis]
     * (the draft's last change) belongs to an earlier draft and is replaced.
     */
    @Throws(IOException::class)
    fun markShown(id: DocumentId, nowMillis: Long, changedAtMillis: Long = 0L) {
        val values = LinkedHashMap(read())
        val before = values["shown.${id.value}"]?.toLongOrNull()
        if (before != null && before >= changedAtMillis) return
        values["shown.${id.value}"] = nowMillis.toString()
        KeyValueFile.write(file, values)
    }

    /** The draft is gone, saved or young again: its record goes (a later old draft starts a new clock). */
    @Throws(IOException::class)
    fun forget(id: DocumentId) {
        val values = LinkedHashMap(read())
        if (values.remove("shown.${id.value}") == null) return
        KeyValueFile.write(file, values)
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.home

import com.tworabbitssoftware.foldmark.data.store.RecentEntry
import com.tworabbitssoftware.foldmark.data.store.WorkState
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The one marker an entry wears on Home (S-01), most serious first. */
enum class HomeMarker {
    None,

    /** "Password needed": the file is protected; no picture. */
    PasswordNeeded,

    /** "Couldn't open last time". */
    CouldntOpenLastTime,

    /** "Unsaved changes": edits are kept safe on this phone and not saved into the file yet. */
    UnsavedChanges,

    /** "Unsaved changes, 30 days old" (F-72): a draft old enough for the warning. */
    UnsavedChangesOld,

    /** A folder the app found that nothing names any more (SH-11, WO-11): it holds a copy of a file, kept. */
    Recovered,

    /** The same, and its edit journal holds changes that are not in that copy yet. */
    RecoveredWithChanges,

    /** "The last save did not finish": a pending save (INV-1). Opening shows D-17. */
    SaveDidNotFinish,

    /** "Not available": the file is gone or access was lost. A pending save whose file is gone says this too, and D-17 opens in its "Not available" form. */
    NotAvailable,
}

/**
 * One line of Home as the screen draws it: the stored entry, what must be protected ([work], asked of the journals just now), and whether the file can still be
 * reached ([available]). [markerOf] is the one place that decides which marker shows.
 */
data class HomeItem(
    val entry: RecentEntry,
    val work: WorkState,
    val available: Boolean = true,
    /** Set for a recovered entry (a folder with a working copy that no registry entry, list entry or save journal names): it has no file of its own to open. */
    val recovered: Recovered? = null,
    /** How old the draft is in whole days, or 0 when it is younger than the warning's age (F-72). */
    val draftDays: Int = 0,
) {
    val marker: HomeMarker
        get() = when {
            recovered != null -> if (recovered.unsavedChanges > 0) HomeMarker.RecoveredWithChanges else HomeMarker.Recovered
            !available -> HomeMarker.NotAvailable
            work == WorkState.Pending -> HomeMarker.SaveDidNotFinish
            work == WorkState.Unsaved -> if (draftDays > 0) HomeMarker.UnsavedChangesOld else HomeMarker.UnsavedChanges
            entry.openFailed -> HomeMarker.CouldntOpenLastTime
            entry.passwordProtected -> HomeMarker.PasswordNeeded
            else -> HomeMarker.None
        }

    /** A pending save: "Remove from list" is not offered (INV-1). */
    val removeNotOffered: Boolean get() = work == WorkState.Pending

    /** Unsaved changes: "Remove from list" asks first, because the draft goes too. A recovered entry always asks first (it is the app's only copy). */
    val removeAsksFirst: Boolean get() = work == WorkState.Unsaved || recovered != null

    /** SH-11 for a "Not available" entry offers only Find file and Remove from list. */
    val offersFindFile: Boolean get() = !available
}

/**
 * A recovered entry (SH-11, 04): a folder the app found with a copy of a file in it that nothing names. It offers **Save a copy** and **Remove**, which asks first.
 * [unsavedChanges] counts the edits in its journal that its copy does not hold (after the copy's own seq); Save a copy applies exactly those, and Remove's question names them.
 * [canRemove] is false while the app could not read all of its notes ([unreadableNotes]) and no copy was saved and read back yet: then only Save a copy is offered.
 */
data class Recovered(
    val unsavedChanges: Int,
    val canRemove: Boolean = true,
    /** The app could not read all of its notes (the ledger's state or a save note is damaged): Remove is offered only after a copy was saved and read back, and its question says so. */
    val unreadableNotes: Boolean = false,
    /** The size of Foldmark's copy, for the Remove question. */
    val sizeBytes: Long = 0L,
    /** The name of the copy that was saved and read back as intact (kept beside the folder, so it is still known after a restart), or null when none was. The Remove question names it. */
    val copyName: String? = null,
)

/** The 30-day warning (F-72) for one draft: shown on Home with Open it and OK. [daysOld] is the age of the draft. */
data class DraftWarning(val item: HomeItem, val daysOld: Int)

/** Everything Home shows. [remember] is the "Remember recent files" setting: off, the list holds only the unfinished work, under its own header. */
data class HomeState(
    val items: List<HomeItem> = emptyList(),
    val remember: Boolean = true,
    val loading: Boolean = true,
    /** The drafts that the 30-day warning is shown for now (F-72). */
    val warnings: List<DraftWarning> = emptyList(),
) {
    /** First run (or the list was cleared): nothing to show and nothing hidden by the setting. */
    val isEmpty: Boolean get() = items.isEmpty() && remember && !loading
}

/** The words of a row's second line (F-03): source, last opened, progress. Pure, so it is tested without a screen. */
object HomeFormat {
    /** "Today, 21:12", "Yesterday", or the day and month ("10 Nov"); the year only when it is another year. */
    fun lastOpened(openedMillis: Long, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault(), words: Words = Words.English): String {
        val opened = Instant.ofEpochMilli(openedMillis).atZone(zone)
        val today: LocalDate = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val day = opened.toLocalDate()
        return when {
            day == today -> words.today(DateTimeFormatter.ofPattern("HH:mm", locale).format(opened))
            day == today.minusDays(1) -> words.yesterday
            day.year == today.year -> DateTimeFormatter.ofPattern("d MMM", locale).format(day)
            else -> DateTimeFormatter.ofPattern("d MMM yyyy", locale).format(day)
        }
    }

    /** "page 4 of 12", or null when the page count is not known (a protected file, or one that never opened). [page] is 0-based. */
    fun progress(page: Int, pageCount: Int, locale: Locale = Locale.getDefault(), words: Words = Words.English): String? {
        if (pageCount <= 0 || page < 0) return null
        val nf = NumberFormat.getIntegerInstance(locale)
        return words.progress(nf.format((page + 1).coerceAtMost(pageCount)), nf.format(pageCount))
    }

    /** The words that depend on the language; the screen fills them from string resources. */
    class Words(val yesterday: String, val today: (time: String) -> String, val progress: (page: String, of: String) -> String) {
        companion object {
            val English = Words("Yesterday", { "Today, $it" }, { page, of -> "page $page of $of" })
        }
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.settings

import com.tworabbitssoftware.foldmark.core.model.ColourMode
import com.tworabbitssoftware.foldmark.core.model.ColourTheme
import com.tworabbitssoftware.foldmark.core.model.DefaultZoom
import com.tworabbitssoftware.foldmark.core.model.PageColors

/** What S-06 shows (10-settings, F-80): every MVP setting's current value, and the small summaries of the two actions that touch files. */
data class SettingsState(
    val rememberPosition: Boolean = true,
    val defaultZoom: DefaultZoom = DefaultZoom.FitWidth,
    val askBeforeLinks: Boolean = true,
    /** "Page colours" (F-20; Normal by default): how the pages are shown, on screen only. The same setting as SH-04's row. */
    val pageColors: PageColors = PageColors.Normal,
    /** "Keep screen on while reading" (F-99; off by default): while the viewer is shown, the window does not let the screen time out. */
    val keepScreenOn: Boolean = false,
    /** "Volume keys turn pages" (F-24, 0.9.3; off by default): while the viewer shows pages in plain reading, volume down shows the next screen and volume up the previous one. */
    val volumeKeys: Boolean = false,
    /** How many saved signatures and initials are kept (F-51; up to five in all): the row "Saved signatures" says so. */
    val savedSignatures: Int = 0,
    val savedInitials: Int = 0,
    /** "Author name for annotations" (F-43; blank by default): the name a mark Foldmark makes carries; blank writes no author. Never taken from an account. */
    val authorName: String = "",
    /** "Draw with stylus only" (F-84; off by default): a finger scrolls and zooms, only a stylus draws. */
    val drawWithStylusOnly: Boolean = false,
    val saveAutomatically: Boolean = false,
    val rememberRecent: Boolean = true,
    val colourMode: ColourMode = ColourMode.System,
    val colourTheme: ColourTheme = ColourTheme.Ink,
    /** Match wallpaper can be chosen on this phone (Android 12 or later); otherwise it is shown as unavailable, with the reason. */
    val wallpaperAvailable: Boolean = true,
    /** The files that have unsaved changes the app could delete ("Delete drafts": the real total), and the room those changes take. */
    val draftFiles: Int = 0,
    val draftBytes: Long = 0L,
    /** The version the build says, for the About row of Help and about (S-09). */
    val appVersion: String = "",
    /** How many bookmarks there are in all, and in how many files ("Delete all bookmarks", F-21). */
    val bookmarks: Int = 0,
    val bookmarkFiles: Int = 0,
    /** Damaged bookmarks files set aside: not bookmarks, but "Delete all bookmarks" is available for them too. */
    val bookmarkUnreadable: Int = 0,
)

/** Why a file is on the list of drafts (S-06, F-72). */
enum class DraftKind {
    /** Unsaved changes of a file that is not open: "Delete all drafts" deletes them. */
    Deletable,

    /** A save that did not finish: listed, never deleted here ("Finish saving or restore the old version first", INV-1). */
    Pending,

    /** The document is open right now: its changes are discarded from its own menu (Discard changes), not behind its back. */
    OpenNow,

    /** A recovered document (WO-11): it is removed from Home, after the question that names what is lost. */
    Recovered,
}

/** One line of the per-file list: the file's name, what its unsaved changes take, and what "Delete all drafts" does with it. */
data class DraftRow(val id: String, val name: String, val sizeBytes: Long, val kind: DraftKind)

/** The per-file list, and what its total is: the files that would be deleted and the room their changes take. */
data class DraftsReport(val rows: List<DraftRow>) {
    val deletable: List<DraftRow> get() = rows.filter { it.kind == DraftKind.Deletable }
    val deletableFiles: Int get() = deletable.size
    val deletableBytes: Long get() = deletable.sumOf { it.sizeBytes }
    val keptFiles: Int get() = rows.size - deletableFiles
}

/** What "Clear recent files" would do now: how many entries go and how many stay because they have unsaved changes or a pending save (the confirmation says so). */
data class ClearPreview(val clearable: Int, val staying: Int)

/** What "Clear recent files" did. [failed]: the list could not be written and nothing changed. */
data class ClearOutcome(val removed: Int, val staying: Int, val failed: Boolean = false)

/** What "Delete all drafts" did: how many drafts went, how many could not be deleted (they stay), and how many files were not touched (pending, open, recovered). */
data class DeleteDraftsOutcome(val deleted: Int, val failed: Int, val kept: Int)

/**
 * What S-06 asks of the app. The screen decides nothing about files: the app does the work, by the paths that keep INV-1 (a pending save is never touched), and answers with the numbers the
 * confirmations and the result say.
 */
interface SettingsActions {
    fun setRememberPosition(on: Boolean)
    fun setDefaultZoom(zoom: DefaultZoom)
    fun setAskBeforeLinks(on: Boolean)

    /** "Page colours" (F-20). The default does nothing, for a stand-in that has no such setting. */
    fun setPageColors(colors: PageColors) {}
    fun setKeepScreenOn(on: Boolean)

    /** "Volume keys turn pages" (F-24). The default does nothing, for a stand-in that has no such setting. */
    fun setVolumeKeys(on: Boolean) {}
    /** Keeps the author name (the app cleans it: one line, at most 100 characters; blank means no author). */
    fun setAuthorName(text: String)
    fun setDrawWithStylusOnly(on: Boolean)
    fun setSaveAutomatically(on: Boolean)
    fun setRememberRecent(on: Boolean)
    fun setColourMode(mode: ColourMode)
    fun setColourTheme(theme: ColourTheme)

    /** The numbers for the question before "Clear recent files". */
    suspend fun clearPreview(): ClearPreview

    /** "Clear recent files", after the question. */
    suspend fun clearRecent(): ClearOutcome

    /** The per-file list of drafts (and the files that are listed but never deleted). */
    suspend fun drafts(): DraftsReport

    /** "Delete all drafts", after the question that named what is lost. */
    suspend fun deleteAllDrafts(): DeleteDraftsOutcome

    /** "Delete saved signatures", after the question: every saved signature and initials goes (F-51). False when one could not be deleted. */
    suspend fun deleteSavedSignatures(): Boolean

    /** "Delete all bookmarks", after the question (F-21): every bookmark of every file goes. False when one could not be deleted. The default does nothing, for a stand-in that has none. */
    suspend fun deleteAllBookmarks(): Boolean = true

    /** "Reset all settings", after the question: every setting goes back to its default; recent files, drafts and signatures are not touched. */
    fun resetAll()
}

/** Test tags of S-06 (real-touch and screen tests find the controls by them). */
object SettingsTags {
    const val SCREEN = "settings-screen"
    const val BACK = "settings-back"
    const val TITLE = "settings-title"

    fun choice(key: String, value: String) = "settings-choice-$key-$value"

    const val REMEMBER_POSITION = "settings-row-remember-position"
    const val ASK_LINKS = "settings-row-ask-links"
    const val KEEP_SCREEN_ON = "settings-row-keep-screen-on"
    const val VOLUME_KEYS = "settings-row-volume-keys"
    const val SIGNATURES = "settings-row-saved-signatures"
    const val DELETE_SIGNATURES = "settings-row-delete-signatures"
    const val DELETE_SIGNATURES_DIALOG = "settings-delete-signatures-dialog"
    const val DELETE_SIGNATURES_CONFIRM = "settings-delete-signatures-confirm"
    const val DELETE_SIGNATURES_CANCEL = "settings-delete-signatures-cancel"
    const val DELETE_SIGNATURES_RESULT = "settings-delete-signatures-result"
    const val STYLUS_ONLY = "settings-row-stylus-only"
    const val AUTHOR_NAME = "settings-row-author-name"
    const val AUTHOR_NAME_INPUT = "settings-row-author-name-input"
    const val SAVE_AUTOMATICALLY = "settings-row-save-automatically"
    const val REMEMBER_RECENT = "settings-row-remember-recent"
    const val CLEAR_RECENT = "settings-row-clear-recent"
    const val DELETE_DRAFTS = "settings-row-delete-drafts"
    const val DELETE_BOOKMARKS = "settings-row-delete-bookmarks"
    const val DELETE_BOOKMARKS_DIALOG = "settings-delete-bookmarks-dialog"
    const val DELETE_BOOKMARKS_CONFIRM = "settings-delete-bookmarks-confirm"
    const val DELETE_BOOKMARKS_CANCEL = "settings-delete-bookmarks-cancel"
    const val DELETE_BOOKMARKS_RESULT = "settings-delete-bookmarks-result"
    const val RESET_ALL = "settings-row-reset-all"
    const val HELP = "settings-row-help"
    const val ABOUT = "settings-row-about"
    const val WALLPAPER_REASON = "settings-wallpaper-reason"
    const val WALLPAPER_FELL_BACK = "settings-wallpaper-fell-back"

    const val CLEAR_DIALOG = "settings-clear-dialog"
    const val CLEAR_CONFIRM = "settings-clear-confirm"
    const val CLEAR_CANCEL = "settings-clear-cancel"
    const val CLEAR_RESULT = "settings-clear-result"
    const val CLEAR_RESULT_OK = "settings-clear-result-ok"

    const val DRAFTS_SCREEN = "settings-drafts-screen"
    const val DRAFTS_BACK = "settings-drafts-back"
    const val DRAFTS_TOTAL = "settings-drafts-total"
    const val DRAFTS_EMPTY = "settings-drafts-empty"
    const val DRAFTS_DELETE = "settings-drafts-delete"

    fun draftRow(id: String) = "settings-draft-$id"

    const val DRAFTS_DIALOG = "settings-drafts-dialog"
    const val DRAFTS_CONFIRM = "settings-drafts-confirm"
    const val DRAFTS_CANCEL = "settings-drafts-cancel"
    const val DRAFTS_RESULT = "settings-drafts-result"
    const val DRAFTS_RESULT_OK = "settings-drafts-result-ok"

    const val RESET_DIALOG = "settings-reset-dialog"
    const val RESET_CONFIRM = "settings-reset-confirm"
    const val RESET_CANCEL = "settings-reset-cancel"
}

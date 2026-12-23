// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import com.tworabbitssoftware.foldmark.core.model.ColourMode
import com.tworabbitssoftware.foldmark.core.model.ColourTheme
import com.tworabbitssoftware.foldmark.core.model.DefaultZoom
import com.tworabbitssoftware.foldmark.core.model.FailureLog
import com.tworabbitssoftware.foldmark.feature.settings.ClearOutcome
import com.tworabbitssoftware.foldmark.feature.settings.ClearPreview
import com.tworabbitssoftware.foldmark.feature.settings.DeleteDraftsOutcome
import com.tworabbitssoftware.foldmark.feature.settings.DraftsReport
import com.tworabbitssoftware.foldmark.feature.settings.SettingsActions
import com.tworabbitssoftware.foldmark.feature.settings.SettingsState
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

private const val TAG = "SettingsData"

/**
 * S-06 Settings wired to the app (WO-13): every setting is written to [com.tworabbitssoftware.foldmark.data.store.RecentPrefs] at once and read back from it, so a restart keeps it and a test that
 * sets a preference directly is seen by the screen too. The two actions that touch files (Clear recent files, Delete all drafts) go to [HomeData], which owns the paths that keep INV-1.
 *
 * [shown] says whether S-06 is on the screen for the window (it is the app's, so a turn of the phone keeps the page).
 */
class SettingsData(private val app: FoldmarkApp) : SettingsActions {
    private val prefs get() = app.home.prefs
    private val shownFlow = MutableStateFlow(false)
    private val draftsFlow = MutableStateFlow(0 to 0L)
    private val signaturesShownFlow = MutableStateFlow(false)
    @Volatile private var signatureCounts = 0 to 0
    @Volatile private var bookmarkTotals = com.tworabbitssoftware.foldmark.core.model.BookmarkTotals(0, 0)

    /** True while S-06's page for the saved signatures (Manage) is the page shown; the app keeps it, so a turn of the phone keeps the page. */
    val signaturesShown: StateFlow<Boolean> = signaturesShownFlow.asStateFlow()

    fun showSignatures(shown: Boolean) {
        signaturesShownFlow.value = shown
    }

    /** True while Settings is the screen of the window (opened from Home or from the document's menu). */
    val shown: StateFlow<Boolean> = shownFlow.asStateFlow()

    fun open() {
        shownFlow.value = true
    }

    fun close() {
        shownFlow.value = false
    }

    private fun read(): SettingsState {
        val (files, bytes) = draftsFlow.value
        return SettingsState(
            authorName = prefs.authorName, rememberPosition = prefs.rememberPosition, defaultZoom = prefs.defaultZoom, askBeforeLinks = prefs.askBeforeLinks, pageColors = prefs.pageColors, keepScreenOn = prefs.keepScreenOn, volumeKeys = prefs.volumeKeys, drawWithStylusOnly = prefs.drawWithStylusOnly, saveAutomatically = prefs.saveAutomatically,
            savedSignatures = signatureCounts.first, savedInitials = signatureCounts.second, rememberRecent = prefs.remember, colourMode = prefs.colourMode, colourTheme = prefs.colourTheme,
            wallpaperAvailable = FoldmarkTheme.wallpaperAvailable, draftFiles = files, draftBytes = bytes, appVersion = app.helpEnvironment.version,
            bookmarks = bookmarkTotals.bookmarks, bookmarkFiles = bookmarkTotals.files, bookmarkUnreadable = bookmarkTotals.setAside,
        )
    }

    private val stateFlow = MutableStateFlow(read())

    /** What the screen shows: the settings as the file holds them, and the total of the drafts as last looked at. */
    val state: StateFlow<SettingsState> = stateFlow.asStateFlow()

    private var watching: kotlinx.coroutines.Job? = null

    private fun watch() {
        watching?.cancel()
        // a setting changed anywhere (the screen, a test) is read again from its file
        watching = app.appScope.launch(Dispatchers.IO) { prefs.version.collect { stateFlow.value = read() } }
    }

    init {
        watch()
    }

    /** Home was reset (tests only): the settings are read from the new file, and the screen is closed. */
    fun homeWasReset() {
        shownFlow.value = false
        signaturesShownFlow.value = false
        draftsFlow.value = 0 to 0L
        stateFlow.value = read()
        watch()
    }

    private fun write(what: String, change: () -> Unit) {
        try {
            change()
        } catch (e: IOException) {
            FailureLog.warn(TAG, "The setting could not be kept: $what", e)
            stateFlow.value = read() // the screen shows what the file holds
        }
    }

    override fun setRememberPosition(on: Boolean) = write("remember position") { prefs.rememberPosition = on }
    override fun setKeepScreenOn(on: Boolean) = write("keep screen on") { prefs.keepScreenOn = on }
    override fun setVolumeKeys(on: Boolean) = write("volume keys") { prefs.volumeKeys = on }
    override fun setDefaultZoom(zoom: DefaultZoom) = write("default zoom") { prefs.defaultZoom = zoom }
    override fun setAskBeforeLinks(on: Boolean) = write("ask before links") { prefs.askBeforeLinks = on }
    override fun setPageColors(colors: com.tworabbitssoftware.foldmark.core.model.PageColors) = write("page colours") { prefs.pageColors = colors }

    /** The writes a tap in the Document menu starts off the main thread, in the order of the taps (F-20, NIT-2 of rq-625a6a3fce5f). */
    private val tapWrites = OrderedWrites(app.appScope)

    /** "Page colours" chosen in the Document menu (SH-04): written off the main thread, behind every choice made before it, so the last tap wins. */
    fun setPageColorsFromMenu(colors: com.tworabbitssoftware.foldmark.core.model.PageColors) {
        tapWrites.write { setPageColors(colors) }
    }
    override fun setAuthorName(text: String) {
        write("author name") { prefs.authorName = text }
        pushAuthorName()
    }

    private val authorPush = Mutex()

    /**
     * Tells the engine the author name now (F-43): the marks made from here on carry it, or no author while it is blank. A new engine process asks for it itself when it starts.
     * **The pushes keep their order** (the reviewer's NIT-1, rq-ea1228d47cd5): each one reads the stored name and sends it **inside one lock**, so a change followed at once by "Reset all settings" cannot leave the engine on the
     * older name (two launches on the thread pool could swap places); the last push to get the lock always reads the last stored name.
     */
    private fun pushAuthorName() {
        app.appScope.launch { authorPush.withLock { runCatching { app.engine.setAuthorName(prefs.authorName) } } }
    }

    override fun setDrawWithStylusOnly(on: Boolean) = write("draw with stylus only") { prefs.drawWithStylusOnly = on }
    override fun setSaveAutomatically(on: Boolean) = write("save automatically") { prefs.saveAutomatically = on }
    override fun setColourMode(mode: ColourMode) = write("light or dark") { prefs.colourMode = mode }
    override fun setColourTheme(theme: ColourTheme) = write("colour theme") { prefs.colourTheme = theme }

    override fun setRememberRecent(on: Boolean) {
        write("remember recent files") { prefs.remember = on }
        app.appScope.launch { app.home.refresh() } // off: Home drops the ordinary entries at once and shows only the unfinished work
    }

    override suspend fun clearPreview(): ClearPreview = app.home.clearRecentPreview()

    override suspend fun clearRecent(): ClearOutcome = app.home.clearRecentFiles()

    override suspend fun drafts(): DraftsReport = app.home.draftsReport()

    override suspend fun deleteAllDrafts(): DeleteDraftsOutcome = app.home.deleteAllDrafts().also { refreshDrafts() }

    override suspend fun deleteSavedSignatures(): Boolean = app.signing.deleteAll().also { refreshSignatures() }

    override suspend fun deleteAllBookmarks(): Boolean = withContext(Dispatchers.IO) {
        val done = try {
            app.bookmarks.deleteAll()
            true
        } catch (e: IOException) {
            FailureLog.warn(TAG, "Delete all bookmarks failed", e)
            false
        }
        refreshBookmarks()
        done
    }

    /** Counts the bookmarks again for the row "Delete all bookmarks" (F-21). Reads small files: off the main thread. */
    suspend fun refreshBookmarks() = withContext(Dispatchers.IO) {
        bookmarkTotals = app.bookmarks.totals()
        stateFlow.value = read()
    }

    /** Counts the saved signatures again for the row "Saved signatures". Reads files: off the main thread. */
    suspend fun refreshSignatures() = withContext(Dispatchers.IO) {
        val list = app.signatureStore.list()
        signatureCounts = list.count { it.kind == com.tworabbitssoftware.foldmark.core.model.SignatureKind.Signature } to list.count { it.kind == com.tworabbitssoftware.foldmark.core.model.SignatureKind.Initials }
        stateFlow.value = read()
    }

    override fun resetAll() {
        write("reset all settings") { prefs.resetAll() }
        write("forget the Office notices") { app.home.officeNotices.clear() } // the approximate-layout notice comes again for a file seen before (F-98, cycle 65)
        pushAuthorName() // "Reset all settings" makes the author name blank: the marks made from now on carry none
        write("forget the form notices") { app.home.formNotices.clear() } // the Adobe and scripts notices of a form come again for a file seen before (F-50, cycle 70)
        app.appScope.launch { app.home.refresh() } // "Remember recent files" is on again
    }

    /** Looks at the drafts again for the total on the main page ("3 files · 412 MB"). */
    suspend fun refreshDrafts() = withContext(Dispatchers.IO) {
        val report = app.home.draftsReport()
        draftsFlow.value = report.deletableFiles to report.deletableBytes
        refreshBookmarks()
        refreshSignatures()
    }
}

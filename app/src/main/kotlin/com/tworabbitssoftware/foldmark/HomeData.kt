// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.net.toUri
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.FailureLog
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.FileEditLedgers
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.files.PersistableGrant
import com.tworabbitssoftware.foldmark.data.files.KeyValueFile
import com.tworabbitssoftware.foldmark.data.files.PdfTitle
import com.tworabbitssoftware.foldmark.data.files.RetiredFolder
import com.tworabbitssoftware.foldmark.core.model.SaveJournalEntry
import com.tworabbitssoftware.foldmark.data.save.SaveOutcome
import com.tworabbitssoftware.foldmark.data.store.DraftDecision
import com.tworabbitssoftware.foldmark.data.store.DraftRules
import com.tworabbitssoftware.foldmark.data.store.DraftWarnings
import com.tworabbitssoftware.foldmark.feature.home.DraftWarning
import com.tworabbitssoftware.foldmark.feature.home.Recovered
import com.tworabbitssoftware.foldmark.data.save.SaveStore
import com.tworabbitssoftware.foldmark.data.store.DraftKeeper
import com.tworabbitssoftware.foldmark.data.store.GrantKeeper
import com.tworabbitssoftware.foldmark.data.store.RecentEntry
import com.tworabbitssoftware.foldmark.data.store.RecentPrefs
import com.tworabbitssoftware.foldmark.data.store.RecentStore
import com.tworabbitssoftware.foldmark.data.store.RemoveResult
import com.tworabbitssoftware.foldmark.data.store.SourceLabels
import com.tworabbitssoftware.foldmark.data.store.WorkProbe
import com.tworabbitssoftware.foldmark.data.store.WorkState
import com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.feature.home.HomeItem
import com.tworabbitssoftware.foldmark.feature.home.HomeState
import com.tworabbitssoftware.foldmark.feature.settings.ClearOutcome
import com.tworabbitssoftware.foldmark.feature.settings.ClearPreview
import com.tworabbitssoftware.foldmark.feature.settings.DeleteDraftsOutcome
import com.tworabbitssoftware.foldmark.feature.settings.DraftKind
import com.tworabbitssoftware.foldmark.feature.settings.DraftRow
import com.tworabbitssoftware.foldmark.feature.settings.DraftsReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** The app's persistable access grants: the list of them, the release of one, and taking one. */
interface PersistedGrants {
    fun list(): List<String>

    fun release(address: String)

    /** Takes the persistable access to [address]; false when the provider gives none (the file then works for this run only). */
    fun take(address: String): Boolean = true

    /** When the grant for [address] was taken (milliseconds since 1970). The sweep leaves alone a grant taken after the app started: 0 means "long ago". */
    fun takenAt(address: String): Long = 0L
}

/**
 * What Home needs from the app (S-01, SH-11, F-03, F-16): the recent list, the "Remember recent files" setting, the first-page pictures, and the
 * glue that lets the list look at the app's own journals before it decides anything (INV-1: the rules are in `data/store`; this only answers its questions).
 *
 * It lives in the files of `noBackupFilesDir/home`: the list (`recent.kv`), the setting (`prefs.kv`) and the pictures (`thumbs/`). Phone backups do not
 * keep them (OD-27).
 */
class HomeData(private val app: FoldmarkApp) {
    private val folder = File(app.noBackupFilesDir, "home")
    private val thumbs = File(folder, "thumbs")

    val prefs = RecentPrefs(File(folder, "prefs.kv"))

    /** Which Office files already showed their approximate-layout notice (F-98). */
    val officeNotices = com.tworabbitssoftware.foldmark.data.store.OfficeNotices(File(folder, "office-notices.kv"))

    /** Which forms already showed their one-time notices (the Adobe one and the scripts one, F-50, cycle 70). */
    val formNotices = com.tworabbitssoftware.foldmark.data.store.FormNotices(File(folder, "form-notices.kv"))

    /**
     * Each tool's remembered colour, thickness and opacity (F-44, WO-19): in the settings file, so a restart keeps them and "Reset all settings" resets them. They are kept in memory at once and written on a thread
     * of their own (SH-02 chooses on the main thread, once per step of the opacity slider).
     */
    private val styleWriter = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "tool-style-writes").also { thread -> thread.isDaemon = true } }
    val toolStyles: com.tworabbitssoftware.foldmark.data.store.FileToolStyles = com.tworabbitssoftware.foldmark.data.store.FileToolStyles(prefs, styleWriter)

    /** Ends this Home's writer thread once the writes asked for are done (a test's reset makes a new Home for every test: an idle thread each would stay for the whole run). */
    fun close() {
        runCatching { toolStyles.flush() }
        styleWriter.shutdown()
    }

    /** The searches made in each file (Q-17, F-30): "Recent in this file". Kept only for the files of the recent list: [forgetSearchesOfFilesNotListed] runs after every change of the list. */
    val recentSearches: com.tworabbitssoftware.foldmark.core.model.RecentSearchStore = com.tworabbitssoftware.foldmark.data.store.FileRecentSearches(File(folder, "recent-searches.kv"))

    /** Forgets the searches of every file that is no longer in the recent list ("Clear recent files", "Remove from list", the purge when "Remember recent files" is off). Off the main thread. */
    private fun forgetSearchesOfFilesNotListed() {
        try {
            recentSearches.retainOnly(store.entries().map { it.id })
        } catch (e: IOException) {
            FailureLog.warn(TAG, "The searches of files that left the list could not be forgotten", e)
        }
    }

    init {
        // the tap on a link asks `prefs.askBeforeLinksNow`, which is in memory: this reads the file once at the start and again after every change (off the main thread), so no disk read happens on a tap
        app.appScope.launch(Dispatchers.IO) { prefs.version.collect { prefs.reloadCache() } }
    }

    /** Which of a file's journals say its work is unfinished: a save journal beats the edit journal; neither is a clean file. */
    private val work = WorkProbe { id ->
        when {
            try { SaveStore(DocumentDirs.of(app.appRoot, id)).mayBePending() } catch (_: Exception) { true } -> WorkState.Pending // when in doubt, keep it
            hasUnsavedEdits(id) -> WorkState.Unsaved
            else -> WorkState.Clean
        }
    }

    /**
     * F-03: Android keeps only a limited number of persistable grants. After a lost or damaged list file the clean entries are forgotten, but their grants
     * would stay for ever. Once per run of the app, any persisted grant that no list entry, no unfinished document (unsaved changes or a pending save, which
     * Finish saving and Restore need) and no open or remembered document names is released.
     */
    private var swept = false

    private fun releaseStrayGrants() {
        if (swept) return
        swept = true
        try {
            val keep = HashSet<String>()
            store.entries().forEach { keep += it.address }
            for (id in app.registry.ids()) {
                // the registry guard: an unfinished document's address is kept even when putting it back on the list failed (a full disk)
                if (work.stateOf(id) != WorkState.Clean) app.registry.entry(id)?.let { keep += it.address }
            }
            // the address a pending save's journal names: Finish saving writes to it, whatever happened to the registry entry and the list entry
            File(app.appRoot, "docs").listFiles().orEmpty().forEach { dir ->
                try {
                    SaveStore(DocumentDirs(dir)).readJournal()?.let { keep += it.targetUri }
                } catch (_: Exception) {
                    // a journal that cannot be read names nothing; the unfinished document is kept by the guards above
                }
            }
            app.sessions.peek(MainActivity.WINDOW_KEY)?.let { session -> app.registry.entry(session.id)?.let { keep += it.address } }
            app.lastDocuments.load(MainActivity.WINDOW_KEY)?.let { keep += it }
            val before = startedMillis
            for (grant in persisted.list()) if (grant !in keep && persisted.takenAt(grant) < before) persisted.release(grant)
        } catch (e: Exception) {
            FailureLog.warn(TAG, "Stray grants could not be released", e)
        }
    }

    private fun hasUnsavedEdits(id: DocumentId): Boolean = try {
        app.editLedgers.forDocument(id).unsavedCount.value > 0
    } catch (_: NotImplementedYet) {
        false
    }

    /**
     * When this run of the app began. The sweep of stray grants only looks at grants taken BEFORE it: one taken since (a file picked while the first refresh
     * is still running, before the list records it) is never "stray". A seam for the test.
     */
    @Volatile var startedMillis: Long = System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime())

    /** The app's persistable access grants (a seam: a test cannot make real ones for the fake provider). */
    @Volatile var persisted: PersistedGrants = object : PersistedGrants {
        override fun list(): List<String> = app.contentResolver.persistedUriPermissions.map { it.uri.toString() }

        override fun takenAt(address: String): Long = app.contentResolver.persistedUriPermissions.firstOrNull { it.uri.toString() == address }?.persistedTime ?: 0L

        override fun take(address: String): Boolean = PersistableGrant.take(app.contentResolver, address.toUri())

        /** A temporary grant (Open with, share) has none to release: that is fine. */
        override fun release(address: String) {
            try {
                app.contentResolver.releasePersistableUriPermission(address.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (_: Exception) {
                // no persistable grant was held for it
            }
        }
    }

    /** Lets go of the app's persistable access to one file; never throws. */
    private val grants = GrantKeeper { address -> if (address != keptGrant) persisted.release(address) }

    /**
     * The address whose grant must not be let go while a clean document is being retired (cycle 40): the file the MOVED document now uses. The retired document
     * names the same address, and the ordinary clean removal would release it, so the moved document would be without access to its file until the grant was
     * taken again, and a kill in between would leave it so.
     */
    @Volatile private var keptGrant: String? = null

    /** The draft of a document: the edits after the last save, thrown away through its ledger (which keeps the saved ones and any pending save). */
    private val drafts = DraftKeeper { id ->
        try {
            runBlocking { app.editLedgers.forDocument(id).discardUnsaved() }
            true
        } catch (e: Exception) {
            FailureLog.warn(TAG, "The draft could not be discarded", e)
            false
        }
    }

    val store = RecentStore(File(folder, "recent.kv"), grants, work, drafts)

    private val flow = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = flow.asStateFlow()

    /** Looks at the list and every file's state again (off the main thread). With "Remember recent files" off, the ordinary entries go first. */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        try {
            val remember = prefs.remember
            if (!remember) {
                store.purgeOrdinary()
                forgetSearchesOfFilesNotListed()
            }
            retireLock.withLock {
                repairAndTidy() // retirements that a kill cut are put right first (cycles 40 to 42)
                sweepFolders() // then the folders that nothing names (WO-11): only the noted ones go, the rest is put back or shown as recovered
            }
            listUnfinishedMissingFromTheList()
            releaseStrayGrants()
            app.share.sweep() // the temporary copies of Share older than 24 hours are removed (about a day, F-73): also at every look at Home
            val (listed, warned) = applyDraftRules(store.visible(remember).map { entry -> HomeItem(entry, work.stateOf(entry.id), available = isAvailable(entry)) })
            flow.value = HomeState(withRecovered(listed, recoveredItems()), remember, loading = false, warnings = warned)
        } catch (e: Exception) {
            FailureLog.warn(TAG, "Home's list could not be read", e)
            flow.value = flow.value.copy(loading = false)
        }
    }

    /**
     * INV-1: a file with unsaved changes or a pending save must always be on Home, even if the list file was lost or was never written (for example the app was
     * killed before the first open was recorded). The app's own registry knows every document it made a working copy of: any that is unfinished and not listed is
     * added back, so the way back to D-03 or D-17 is never hidden.
     */
    private fun listUnfinishedMissingFromTheList() {
        val listed = store.entries().map { it.id }.toSet()
        for (id in app.registry.ids()) {
            if (id in listed || work.stateOf(id) == WorkState.Clean) continue
            val entry = app.registry.entry(id) ?: continue
            try {
                // put back with the time it was last worked on (its working copy's), so it goes where F-03's "newest first" puts it, not "just now"
                store.addBack(
                    RecentEntry(
                        id = id,
                        address = entry.address,
                        name = entry.displayName ?: entry.address.substringAfterLast('/'),
                        source = SourceLabels.of(entry.address, entry.arrival, ::providerName),
                        lastOpenedMillis = entry.workingCopy?.let { File(it).lastModified() } ?: 0L,
                        page = app.placeNotes.load(id)?.page ?: -1,
                        arrival = entry.arrival,
                    ),
                )
            } catch (e: IOException) {
                FailureLog.warn(TAG, "An unfinished file could not be added back to the list", e)
            }
        }
    }

    /** True when the file can still be reached. An entry that came through Open with has only its private copy, which is enough to open it. */
    private fun isAvailable(entry: RecentEntry): Boolean {
        val reachable = try {
            app.targetIo.meta(entry.address) != null
        } catch (_: Exception) {
            false
        }
        if (reachable) return true
        val copy = app.registry.entry(entry.id)?.workingCopy
        return entry.arrival && copy != null && File(copy).isFile
    }

    private fun providerName(authority: String): String? = try {
        app.packageManager.resolveContentProvider(authority, 0)?.loadLabel(app.packageManager)?.toString()
    } catch (_: Exception) {
        null
    }

    // ---------------------------------------------------------------- what the app tells the list

    /**
     * Follows a window's session for as long as it lives and keeps the list right (F-03, F-16): the first time it is open the file moves to the top with its
     * name, source and page count; a password question marks it protected; a failed open marks it "Couldn't open last time"; later page counts update it in place.
     * The first-page picture is made when the document first opens.
     *
     * **It ends with the session** (`takeWhile` once the session has begun to open, the review NIT-2 of the Home follow-ups; a new session is `Closed` before that): a watcher that went on collecting a closed session's flow for ever held the
     * session, and a late `record` could land after the app had been reset and add a Home entry nobody asked for.
     */
    fun watch(session: DocumentSession, address: String) {
        val job = app.appScope.launch(Dispatchers.IO) {
            var recorded = false
            // a session that was just made is Closed until its open begins: only a Closed AFTER it has been something else is its end
            var begun = false
            session.state.takeWhile { s ->
                if (s !is SessionState.Closed) begun = true
                !(begun && s is SessionState.Closed)
            }.collect { s ->
                try {
                    when (s) {
                        is SessionState.Open -> {
                            if (!recorded) {
                                recorded = true
                                record(session.id, address) { it.copy(pageCount = s.pageCount, openFailed = false, format = session.format.value) }
                                renderThumbnail(session)
                            } else {
                                store.update(session.id) { if (it.passwordProtected) it else it.copy(pageCount = s.pageCount, format = session.format.value) }
                            }
                        }
                        is SessionState.NeedsPassword -> if (!recorded) {
                            recorded = true
                            record(session.id, address) { it.copy(passwordProtected = true, openFailed = false) }
                        }
                        is SessionState.Failed -> if (!recorded) {
                            recorded = true
                            record(session.id, address) { it.copy(openFailed = true) }
                        }
                        else -> Unit
                    }
                } catch (e: Exception) {
                    FailureLog.warn(TAG, "The recent list could not be updated", e)
                }
            }
        }
        watchers += job
        job.invokeOnCompletion { watchers -= job }
    }

    /** The watchers that are still collecting a session's state (see [watch]); a test reads it to see that a closed session's watcher has ended. */
    private val watchers: MutableSet<kotlinx.coroutines.Job> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** How many watchers are still running: one per open document, none after it is closed. */
    val activeWatchers: Int get() = watchers.size

    private fun record(id: DocumentId, address: String, change: (RecentEntry) -> RecentEntry) {
        val before = store.entry(id)
        val registered = app.registry.entry(id)
        val arrival = registered?.arrival ?: before?.arrival ?: false
        // the registry's address is the newest one (Find file moves it); a late record from an open that began at the old address must not put the old one back
        val address = registered?.address ?: address
        val name = registered?.displayName ?: before?.name ?: try { app.targetIo.meta(address)?.displayName } catch (_: Exception) { null } ?: address.substringAfterLast('/')
        val fresh = before ?: RecentEntry(id, address, name, null, 0L, page = app.placeNotes.load(id)?.page ?: -1)
        store.record(change(fresh).copy(address = address, name = name, source = SourceLabels.of(address, arrival, ::providerName), arrival = arrival))
    }

    /**
     * The list entry of a document that was saved as a copy follows it (F-71, cycle keep-a-copy), as it follows Find file: what the registry says of the document now (its address, name, place and whether it is from
     * another app). Called once when the address has moved and again when the move is over. No file is touched.
     */
    suspend fun followCopy(id: DocumentId, address: String) {
        withContext(Dispatchers.IO) {
            try {
                record(id, address) { it.copy(openFailed = false) }
            } catch (e: IOException) {
                FailureLog.warn(TAG, "The list could not follow the saved copy", e)
            }
        }
        refresh()
    }

    /** The reader's page, kept when the app goes to the background and when the document closes (F-16 shows it as "page 4 of 12"). */
    fun progress(id: DocumentId, page: Int) {
        try {
            store.update(id) { if (it.passwordProtected) it else it.copy(page = page) } // F-04: a protected file shows no page count and no progress
        } catch (e: IOException) {
            FailureLog.warn(TAG, "The reading position could not be kept in the list", e)
        }
    }

    // ---------------------------------------------------------------- what Home does

    /** SH-11 "Remove from list" (see [RecentStore.remove] for the rules). Also takes the picture away. */
    suspend fun remove(item: HomeItem, confirmed: Boolean): RemoveResult {
        if (item.recovered != null) return removeRecovered(item, confirmed)
        val result = withContext(Dispatchers.IO) {
            try {
                store.remove(item.entry.id, confirmed)
            } catch (e: IOException) {
                FailureLog.warn(TAG, "Remove from list failed", e)
                RemoveResult.Failed
            }
        }
        if (result == RemoveResult.Removed) {
            File(thumbs, thumbName(item.entry.id)).delete()
            withContext(Dispatchers.IO) { forgetSearchesOfFilesNotListed() }
        }
        refresh()
        return result
    }

    // ---------------------------------------------------------------- S-06: Clear recent files and Delete all drafts (INV-1 rows)

    /** The numbers for the question before "Clear recent files": how many entries go and how many stay (unsaved changes or a pending save), read now. Nothing changes. */
    suspend fun clearRecentPreview(): ClearPreview = withContext(Dispatchers.IO) {
        val preview = store.clearPreview()
        ClearPreview(clearable = preview.removed.size, staying = preview.staying)
    }

    /**
     * "Clear recent files" (S-06, F-03): the ordinary entries go with their grants and their pictures, **the ones with unsaved changes or a pending save stay with their grants**. Every file's state is
     * read again here, when the action runs, not when the question was asked ([RecentStore.clearRecent]).
     */
    suspend fun clearRecentFiles(): ClearOutcome = withContext(Dispatchers.IO) {
        val result = try {
            store.clearRecent()
        } catch (e: IOException) {
            FailureLog.warn(TAG, "Clear recent files failed", e)
            return@withContext ClearOutcome(removed = 0, staying = store.entries().size, failed = true)
        }
        result.removed.forEach { File(thumbs, thumbName(it.id)).delete() }
        forgetSearchesOfFilesNotListed()
        refresh()
        ClearOutcome(removed = result.removed.size, staying = result.staying)
    }

    /**
     * The per-file list of "Delete drafts" (S-06, F-72, Q-06): every file with unsaved changes or an unfinished save, what its draft takes, and what the action does with it. **Only the unsaved changes of a file
     * that is not open are deletable**: a pending save is listed and never deleted ("Finish saving or restore the old version first"), an open document keeps its changes (its own Discard changes asks), and a
     * recovered document is removed from Home, after its own question.
     */
    suspend fun draftsReport(): DraftsReport = withContext(Dispatchers.IO) {
        val ledgers = app.editLedgers as? FileEditLedgers
        val rows = ArrayList<DraftRow>()
        for (entry in store.entries()) {
            val kind = when (work.stateOf(entry.id)) {
                WorkState.Clean -> continue
                WorkState.Pending -> DraftKind.Pending
                WorkState.Unsaved -> if (isOpenOrRemembered(entry.id)) DraftKind.OpenNow else DraftKind.Deletable
            }
            rows += DraftRow(entry.id.value, entry.name, ledgers?.sizeBytes(entry.id) ?: 0L, kind)
        }
        for (item in recoveredItems()) {
            val recovered = item.recovered ?: continue
            if (recovered.unsavedChanges > 0) rows += DraftRow(item.entry.id.value, item.entry.name, ledgers?.sizeBytes(item.entry.id) ?: recovered.sizeBytes, DraftKind.Recovered)
        }
        DraftsReport(rows.sortedWith(compareBy({ it.kind != DraftKind.Deletable }, { it.name.lowercase() })))
    }

    /**
     * "Delete all drafts" (S-06, F-72), after the question that named what is lost. It goes by the same safe path as the 30-day removal and Remove from list: the draft is thrown away through its ledger
     * ([DraftKeeper], which keeps every saved entry and any pending save), **never by deleting a folder in place**, and **every file's state is read again here, at the moment of the action**:
     * - a pending save is never touched (it is counted as kept);
     * - an open or remembered document keeps its changes (its own Discard changes asks);
     * - a recovered document is not touched (its Remove asks).
     * The file itself is never touched, and its entry stays on Home as a clean file.
     */
    suspend fun deleteAllDrafts(): DeleteDraftsOutcome = withContext(Dispatchers.IO) {
        var deleted = 0
        var failed = 0
        var kept = 0
        for (entry in store.entries()) {
            when (work.stateOf(entry.id)) {
                WorkState.Clean -> Unit
                WorkState.Pending -> kept++
                WorkState.Unsaved -> when {
                    isOpenOrRemembered(entry.id) -> kept++
                    drafts.discardDraft(entry.id) -> {
                        deleted++
                        try { warnings.forget(entry.id) } catch (e: IOException) { FailureLog.warn(TAG, "A draft's warning record could not be cleared", e) }
                    }
                    else -> failed++
                }
            }
        }
        kept += recoveredItems().count { (it.recovered?.unsavedChanges ?: 0) > 0 }
        refresh()
        DeleteDraftsOutcome(deleted = deleted, failed = failed, kept = kept)
    }

    private val findRefusedFlow = MutableStateFlow(false)

    /** True while Home shows why a Find file was refused (cycle 38): the picked file already has a document with unfinished work. */
    val findRefused: StateFlow<Boolean> = findRefusedFlow.asStateFlow()

    fun dismissFindRefused() {
        findRefusedFlow.value = false
    }

    /** True when the file's document has unsaved changes, a pending save or a save note that cannot be read: anything that makes Home show it as unfinished. */
    fun isUnfinished(id: DocumentId): Boolean = work.stateOf(id) != WorkState.Clean

    /** Lets go of the access to [address] unless a list entry or a registry entry names it (a picker took it for a Find file that was then refused). */
    fun releaseIfNothingNames(address: String) {
        val named = store.entries().any { it.address == address } || app.registry.ids().any { app.registry.entry(it)?.address == address }
        if (!named) persisted.release(address)
    }

    /**
     * Retires a CLEAN document that "Find file" found another document moved onto (cycle 38, F-03 "One document per file"). Does nothing when the document is not
     * clean after all. The user's file is never touched. **In this order** (§5 step 4 rule 4; cycles 41 and 42):
     * 1. the "retired" note is written in the document's folder FIRST (if that fails, nothing is retired);
     * 2. then its Home entry (and that entry's grant, the ordinary clean removal), the grant of the address its registry entry names, its picture and its registry
     *    entry go;
     * 3. then its folder is cleared in one step: renamed out of `docs/` into `docs-trash/` (an atomic rename, never a delete in place), so the note leaves with it.
     *
     * A kill at any point leaves either a folder that a registry entry still names (the next Home refresh puts it right, see [repairAndTidy]) or a folder with the
     * note (WO-11's sweep removes it), never an un-noted folder that nothing names (that would show as a stray recovered entry).
     *
     * **The grant of [keepGrantOf] is never let go** (cycle 40, the reviewer's MIN-2 and the architect's LOW-1): it is the address the moved document uses now, and
     * the retired document names the same one. Nothing has to be taken again afterwards, and a kill cannot fall between a release and a take.
     */
    suspend fun retireClean(id: DocumentId, keepGrantOf: String? = null, giveBookmarksTo: DocumentId? = null) {
        retireLock.withLock { withContext(Dispatchers.IO) { retireCleanLocked(id, keepGrantOf, giveBookmarksTo) } }
        refresh()
    }

    /** A retirement is one piece of work: a Home refresh that puts retirements right must not run in the middle of one. */
    private val retireLock = Mutex()

    /** A test seam, called with "after-note", "after-entries" and "before-clear" as the retirement reaches those points (a kill there must leave nothing stray). */
    @Volatile var retireHook: (String) -> Unit = {}

    private fun retireCleanLocked(id: DocumentId, keepGrantOf: String?, giveBookmarksTo: DocumentId? = null) {
        if (isUnfinished(id)) return
        val dirs = DocumentDirs.of(app.appRoot, id)
        // (1) the note first
        try {
            RetiredFolder.writeNote(dirs)
        } catch (e: IOException) {
            FailureLog.warn(TAG, "The retired note could not be written: nothing is retired", e)
            return
        }
        retireHook("after-note")
        // (2) the entries
        val registryAddress = app.registry.entry(id)?.address
        val listed = store.entry(id) != null
        keptGrant = keepGrantOf
        try {
            store.remove(id, confirmed = false)
        } catch (e: IOException) {
            FailureLog.warn(TAG, "The retired document's entry could not be removed from the list", e)
        } finally {
            keptGrant = null
        }
        if (!listed && registryAddress != null && registryAddress != keepGrantOf) persisted.release(registryAddress) // no list entry to release it with
        File(thumbs, thumbName(id)).delete()
        app.registry.remove(id)
        // F-21: nobody can reach the bookmarks of a retired document, and Settings would still count them
        // [giveBookmarksTo] is the document that keeps the same file (Find file: both are that file, so the bookmarks are as good there); it gets them when it has none. A copy saved over another file passes none: the old bookmarks point into the old content.
        try {
            if (giveBookmarksTo != null) app.bookmarks.handOver(id, giveBookmarksTo) else app.bookmarks.forget(id)
        } catch (e: IOException) {
            FailureLog.warn(TAG, "The retired document's bookmarks could not be removed", e)
        }
        retireHook("after-entries")
        // (3) the clearing, in one step
        clearRetiredDocument(id, checkOpenAndRemembered = true) { retireHook("before-clear") }
    }

    /**
     * The clearing of a retired document, under the conditions of [canClearRetired]: **its edit ledger first, then its folder** (the note leaves with the folder, so it is still
     * deleted last). The ledger lives OUTSIDE the folder (`noBackupFilesDir/edit-ledger/<sha256(id)>`) and names the folder's working copy and its marks; left behind it would
     * make the next open of the same id find "the copy is missing" and open READ-ONLY (the reviewer's MAJ-1 on 9c906b7b). A ledger that holds anything to keep (a state
     * that cannot be trusted, or an entry after its latest mark) is not forgotten, and then the folder stays too: rule 4, keep everything.
     *
     * A kill between the two moves leaves a noted folder whose ledger is gone: the next open of that id finishes the clearing ([clearRetiredFolderForOpen]) and starts fresh.
     * ([retireHook] "after-ledger" is the test seam between them.)
     */
    private fun clearRetiredDocument(id: DocumentId, checkOpenAndRemembered: Boolean, beforeClear: () -> Unit = {}) {
        if (!canClearRetired(id, checkOpenAndRemembered)) return
        val ledgers = app.editLedgers as? FileEditLedgers
        if (ledgers != null && !ledgers.forget(id)) return
        retireHook("after-ledger")
        RetiredFolder.clear(app.appRoot, id, beforeClear)
    }

    /**
     * The conditions under which a noted folder may be cleared, read at this moment (§5 step 4 rule 4): no registry entry FILE names it (readable or not); nothing
     * of an unfinished save or of unsaved edits is in it; no list entry names its id; and, unless [checkOpenAndRemembered] is false (an open that reached it
     * clears it for itself), it is neither the open document's nor the remembered one's.
     */
    private fun canClearRetired(id: DocumentId, checkOpenAndRemembered: Boolean): Boolean =
        !app.registry.hasEntryFile(id) && store.entry(id) == null && !isUnfinished(id) && !(checkOpenAndRemembered && isOpenOrRemembered(id))

    /** The document is open in a window, or is the one the next start would open again: the remembered address gives it either as the moved document or as the file's own. */
    private fun isOpenOrRemembered(id: DocumentId): Boolean {
        if (app.sessions.peek(MainActivity.WINDOW_KEY)?.id == id || id in app.openingIds) return true
        val remembered = app.lastDocuments.load(MainActivity.WINDOW_KEY) ?: return false
        return id == app.registry.idFor(remembered) || id == app.registry.ownIdFor(remembered)
    }

    /**
     * An open that reaches a folder with the "retired" note (a clearing that failed or was cut) clears it first and starts fresh (cycle 41): the stale working copy
     * of a retired document must not come back when the file's own id is given again. Only under the conditions of [canClearRetired] (the open itself is not
     * counted as "open or remembered").
     */
    suspend fun clearRetiredFolderForOpen(id: DocumentId) {
        retireLock.withLock {
            withContext(Dispatchers.IO) {
                if (RetiredFolder.isNoted(DocumentDirs.of(app.appRoot, id))) clearRetiredDocument(id, checkOpenAndRemembered = false)
            }
        }
    }

    /**
     * What a Home refresh puts right about retirements (cycles 40 to 42), in this order:
     * 1. **two documents naming one file** (a kill between Find file's two writes, or between a retirement's steps; the file's documents are `documentsFor`, so a document whose pending save's journal names the file counts too): a clean one is retired as Find file retires one
     *    (if all are clean, ONE keeps the file: the one an open would choose, `movedTo`'s pick; the file's own and every other moved one go); if both have unfinished work, nothing happens; **a document that is
     *    open in a window or remembered is never retired here**, the repair waits until it is neither;
     * 2. **a note in a folder that a registry entry file still names is an unfinished retirement of a document that stays** (nothing took its file, or the repair
     *    could not retire it yet): the note is removed, so that a later loss of that entry can never let the sweep take a live folder (the reviewer's MIN-1). A
     *    retirement that step 1 completed has no registry entry any more and is not touched.
     */
    private fun repairAndTidy() {
        // every file that a registry entry names or a pending save's journal names (a kill between Find file's two writes leaves the journal naming the new place while
        // the entry still names the old one: that document is a document of the new file too), with an address that names it
        val files = LinkedHashMap<String, String>()
        for (id in app.registry.ids()) app.registry.entry(id)?.address?.let { files.putIfAbsent(DocumentIdentity.of(it), it) }
        for (folder in File(app.appRoot, "docs").listFiles().orEmpty()) {
            val target = try { SaveStore(DocumentDirs(folder)).readJournal()?.targetUri } catch (_: Exception) { null } ?: continue
            files.putIfAbsent(DocumentIdentity.of(target), target)
        }
        for ((_, address) in files) {
            val docs = app.registry.documentsFor(address) // the file's own document, and EVERY document moved there
            if (docs.size < 2) continue
            val allClean = docs.none { isUnfinished(it) }
            val retirable = docs.filter { !isUnfinished(it) && !isOpenOrRemembered(it) }
            // all clean: ONE document keeps the file, the one an open of the file would choose (`movedTo`: the moved document, not the file's own); every other one goes.
            // Otherwise every clean one goes, and the documents with unfinished work stay.
            val keep = if (allClean) (app.registry.movedTo(address) ?: docs.first()) else null
            for (id in retirable) {
                if (id == keep) continue
                retireCleanLocked(id, keepGrantOf = address) // the bookmarks are not handed on here: this repair cannot tell Find file from a copy saved over a file
            }
        }
        for (id in app.registry.ids()) {
            val dirs = DocumentDirs.of(app.appRoot, id)
            if (RetiredFolder.isNoted(dirs)) RetiredFolder.removeNote(dirs)
        }
    }

    // ---------------------------------------------------------------- the sweep, recovered entries and the 30-day rule (WO-11)

    /** The time Home counts the age of drafts with (a seam for the test; the 30-day rule reads it, nothing else). */
    @Volatile var nowMillis: () -> Long = System::currentTimeMillis

    private val warnings = DraftWarnings(File(folder, "draft-warnings.kv"))

    /** The warnings the user answered "OK" to in this run (the warning goes away until the next run; the draft's clock is not touched). */
    private val dismissedWarnings = HashSet<DocumentId>()

    private fun docsFolders(): List<File> = File(app.appRoot, "docs").listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }

    private fun journalOf(dirs: DocumentDirs) = try { SaveStore(dirs).readJournal() } catch (_: Exception) { null }

    private fun mayBePending(dirs: DocumentDirs) = try { SaveStore(dirs).mayBePending() } catch (_: Exception) { true }

    private var sweptAtStart = false

    /**
     * The sweep at start-up, before the first open (technical-approach section 5 step 4, rule 4; cycles 40 and 41). Once per run; every Home refresh sweeps again.
     * [sweepAtStartDone] says whether it has run (a seam for the test).
     */
    suspend fun sweepAtStart() {
        if (sweptAtStart) return
        sweptAtStart = true
        withContext(Dispatchers.IO) { retireLock.withLock { sweepFolders() } }
    }

    val sweepAtStartDone: Boolean get() = sweptAtStart

    /**
     * **The sweep of the document folders that no registry entry file names, readable or not** (WO-11 Do 6), under [retireLock]. It removes **only folders that carry the "retired" note**
     * (the tombstone a retirement writes, whole), and only under all of rule 4's conditions read now ([canClearRetired], then the ledger's own: nothing after its latest mark, a state that
     * can be trusted): the folder goes by one atomic rename into `docs-trash/`, never deleted in place. Then `docs-trash/` is emptied.
     *
     * **Every other folder that nothing names is kept, because it may hold the app's only copy of a file:** one whose save journal can be read goes back on Home as an ordinary unfinished
     * entry (it names its file); the others that hold a working copy are shown as recovered entries ([recoveredItems]). The open document's folder and the remembered one's are never touched.
     */
    private fun sweepFolders() {
        for (folder in docsFolders()) {
            val id = DocumentId(folder.name)
            val dirs = DocumentDirs(folder)
            if (app.registry.hasEntryFile(id)) continue // named by an entry file, readable or not: kept, and the repair put its note right
            if (isOpenOrRemembered(id)) continue
            val journal = journalOf(dirs)
            if (journal != null) {
                putBackOnTheList(id, dirs, journal)
                continue
            }
            if (RetiredFolder.noteIsIntact(dirs)) clearRetiredDocument(id, checkOpenAndRemembered = true)
        }
        emptyTrash()
    }

    /** A pending save whose entries are lost: its journal names the file, so it is an ordinary unfinished entry again (never hidden, never removed). */
    private fun putBackOnTheList(id: DocumentId, dirs: DocumentDirs, journal: SaveJournalEntry) {
        if (store.entry(id) != null) return
        try {
            val address = journal.targetUri
            val name = try { app.targetIo.meta(address)?.displayName } catch (_: Exception) { null } ?: address.substringAfterLast('/')
            store.addBack(RecentEntry(id = id, address = address, name = name, source = SourceLabels.of(address, false, ::providerName), lastOpenedMillis = dirs.journalFile.lastModified()))
        } catch (e: IOException) {
            FailureLog.warn(TAG, "A pending save could not be put back on the list", e)
        }
    }

    /** `docs-trash/` holds folders that were retired under rule 4's conditions; they are deleted here, but never one that still holds a save journal (nothing is deleted on a doubt). `edit-ledger-trash/` goes with it. */
    private fun emptyTrash() {
        for (dir in File(app.appRoot, RetiredFolder.TRASH).listFiles().orEmpty()) {
            if (!dir.isDirectory) continue
            // a folder that may hold an unfinished save (a journal, a damaged one, or its leftover temp file) is kept, whatever else is true of it, unless it carries the intact mark "removed by the user after
            // a confirmed copy" that a confirmed Remove writes before it moves the folder here (cycle 47). A damaged mark is no mark.
            if (mayBePending(DocumentDirs(dir)) && !RetiredFolder.removedByUserMarkIsIntact(DocumentDirs(dir))) continue
            dir.deleteRecursively()
        }
        // the temporary versions a Save a copy of a recovered entry writes (outside the recovered folder): what a kill left, older than an hour, goes. A folder whose copy is STILL BEING WRITTEN in this
        // process stays, whatever its age (the review NIT-1 of WO-11): a slow provider can keep a copy running for more than an hour, and the folder's own time does not change while its files are written.
        // Only this process writes them, so a folder that no running copy names is a leftover of a process that died.
        val old = System.currentTimeMillis() - 60 * 60 * 1000L
        File(app.noBackupFilesDir, RecoveredCopies.TEMP).listFiles().orEmpty().filter { it.lastModified() < old && !RecoveredCopies.isRunning(it) }.forEach { it.deleteRecursively() }
        // the ledgers that were forgotten with their folders (rule 4: forgotten only with nothing to keep, or after the user confirmed) are deleted with them
        (app.editLedgers as? FileEditLedgers)?.emptyTrash()
    }

    /** The recovered entries: a folder with a working copy that no registry entry file, list entry or readable save journal names, and that is not open or remembered. */
    private fun recoveredItems(): List<HomeItem> {
        val out = ArrayList<HomeItem>()
        for (folder in docsFolders()) {
            val id = DocumentId(folder.name)
            if (app.registry.hasEntryFile(id) || store.entry(id) != null || isOpenOrRemembered(id)) continue
            val copy = try { RecoveredCopy.of(app, id) } catch (e: Exception) { FailureLog.warn(TAG, "A folder could not be looked at", e); null } ?: continue
            val unsaved = copy.unsavedChanges()
            val unreadable = copy.ledger?.isTrusted == false || mayBePending(copy.dirs) // the app could not read all of its notes
            val changedAt = lastChangeOf(copy)
            out += HomeItem(
                entry = RecentEntry(id = id, address = "", name = recoveredName(copy, changedAt), source = null, lastOpenedMillis = changedAt),
                work = if (unsaved > 0) WorkState.Unsaved else WorkState.Clean,
                // Remove is offered when every note could be read, or after a Save a copy of it was read back as intact (MIN-1: the way out); until then only Save a copy
                recovered = Recovered(unsavedChanges = unsaved, canRemove = !unreadable || isCopied(id), unreadableNotes = unreadable, sizeBytes = copy.file.length(), copyName = confirmedCopyName(id)),
            )
        }
        return out
    }

    /**
     * The name of the copy a Save a copy of this recovered entry made and read back as intact, or null: what opens Remove for one the app could not read all of. It is kept in a note INSIDE the
     * folder (cycle 47), so it is still there after a restart, and it goes with the folder to `docs-trash/`: a later folder with the same id never finds an old confirmed copy.
     */
    private fun confirmedCopyName(id: DocumentId): String? = KeyValueFile.read(DocumentDirs.of(app.appRoot, id).confirmedCopyNote)?.takeIf { it["confirmed"] == "1" }?.get("name")

    private fun isCopied(id: DocumentId) = confirmedCopyName(id) != null

    private fun rememberConfirmedCopy(id: DocumentId, targetAddress: String) {
        val name = try { app.targetIo.meta(targetAddress)?.displayName } catch (_: Exception) { null } ?: targetAddress.substringAfterLast('/')
        try {
            KeyValueFile.write(DocumentDirs.of(app.appRoot, id).confirmedCopyNote, linkedMapOf("confirmed" to "1", "name" to name))
        } catch (e: IOException) {
            FailureLog.warn(TAG, "The confirmed copy could not be remembered (Remove stays unavailable until the next Save a copy)", e)
        }
    }

    /** SH-11: the PDF's own title, else "Recovered document" and its date. */
    private fun recoveredName(copy: RecoveredCopy, changedAt: Long): String {
        PdfTitle.read(copy.file)?.let { return it }
        val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(changedAt))
        return app.getString(R.string.recovered_name_dated, date)
    }

    private fun lastChangeOf(copy: RecoveredCopy): Long = maxOf(copy.file.lastModified(), (app.editLedgers as? FileEditLedgers)?.lastChangeMillis(copy.id) ?: 0L)

    private fun withRecovered(items: List<HomeItem>, recovered: List<HomeItem>): List<HomeItem> {
        val merged = items.toMutableList()
        for (r in recovered) {
            val at = merged.indexOfFirst { it.entry.lastOpenedMillis < r.entry.lastOpenedMillis }
            merged.add(if (at < 0) merged.size else at, r)
        }
        return merged
    }

    /**
     * The 30-day rule (F-72, [DraftRules]) applied to the list: a draft that old is warned about on Home, and removed only when at least three days have passed since the warning was
     * FIRST shown ([draftWarningShown]); a pending save and a file that is open or remembered are never touched. Returns the items (with the age of the old drafts) and the warnings to show.
     */
    private fun applyDraftRules(items: List<HomeItem>): Pair<List<HomeItem>, List<DraftWarning>> {
        val ledgers = app.editLedgers as? FileEditLedgers ?: return items to emptyList()
        val now = nowMillis()
        val out = ArrayList<HomeItem>()
        val shown = ArrayList<DraftWarning>()
        for (item in items) {
            val id = item.entry.id
            if (item.work != WorkState.Unsaved) {
                // not a draft (clean, or a pending save): a showing it kept from an earlier draft goes (the architect's MAJ-1)
                try { warnings.forget(id) } catch (e: IOException) { FailureLog.warn(TAG, "A draft's warning record could not be cleared", e) }
                out += item
                continue
            }
            val changedAt = ledgers.lastChangeMillis(id)
            var decision = DraftRules.decide(item.work, changedAt, warnings.shownAt(id), now)
            if (decision is DraftDecision.Remove) {
                if (!isOpenOrRemembered(id) && work.stateOf(id) == WorkState.Unsaved && drafts.discardDraft(id)) {
                    try { warnings.forget(id) } catch (e: IOException) { FailureLog.warn(TAG, "A draft's warning record could not be cleared", e) }
                    out += item.copy(work = work.stateOf(id))
                    continue
                }
                decision = DraftDecision.Warn(((now - changedAt) / DAY_MILLIS).toInt()) // not removable now: it stays, with its warning
            }
            if (decision is DraftDecision.Warn) {
                val aged = item.copy(draftDays = decision.days)
                if (synchronized(dismissedWarnings) { id !in dismissedWarnings }) shown += DraftWarning(aged, decision.days)
                out += aged
            } else {
                try { warnings.forget(id) } catch (e: IOException) { FailureLog.warn(TAG, "A draft's warning record could not be cleared", e) } // young again: a later old draft starts a new clock
                out += item
            }
        }
        return out to shown
    }

    /** The warning for [id] is on the screen now: its clock starts, if it had not (the removal needs three days from the FIRST time it was shown). */
    suspend fun draftWarningShown(id: DocumentId) = withContext(Dispatchers.IO) {
        try {
            warnings.markShown(id, nowMillis(), (app.editLedgers as? FileEditLedgers)?.lastChangeMillis(id) ?: 0L)
        } catch (e: IOException) {
            FailureLog.warn(TAG, "The warning's first showing could not be recorded", e)
        }
    }

    /** "OK" on a warning: it goes away for this run. The draft stays, and its clock keeps running from when it was first shown. */
    suspend fun dismissDraftWarning(id: DocumentId) {
        synchronized(dismissedWarnings) { dismissedWarnings += id }
        refresh()
    }

    /** The kind of end of a Save a copy that did not finish, in fixed words. */
    private fun endedIn(result: RecoveredCopyResult): String = when (result) {
        RecoveredCopyResult.Saved -> "saved"
        RecoveredCopyResult.NeedsPassword -> "it needs the password"
        RecoveredCopyResult.WrongPassword -> "the password was refused"
        is RecoveredCopyResult.Failed -> when (val outcome = result.outcome) {
            null -> "the copy could not be opened"
            is SaveOutcome.LowStorage -> "not enough room"
            is SaveOutcome.Failed -> "failed (${outcome.reason.name})"
            else -> "the copy was not written"
        }
    }

    /**
     * Save a copy of a recovered entry (SH-11, F-70): its working copy with exactly the entries it lacks applied, to [targetAddress] only, read back before it counts. Nothing of the
     * recovered folder changes. True when the copy was confirmed intact.
     */
    suspend fun saveRecoveredCopy(item: HomeItem, targetAddress: String, password: String? = null): Boolean = withContext(Dispatchers.IO) {
        if (item.recovered == null) return@withContext false
        val copy = RecoveredCopy.of(app, item.entry.id) ?: return@withContext false
        val result = RecoveredCopies.saveACopy(app, copy, targetAddress, password)
        if (result != RecoveredCopyResult.Saved) {
            Log.d(TAG, "Save a copy of a recovered entry ended in $result")
            // what it ended in, never the password, and no number of the document's ("not enough room" carries its size)
            Log.w(TAG, "Save a copy of a recovered entry did not finish: ${endedIn(result)}")
        }
        (result == RecoveredCopyResult.Saved).also { saved ->
            if (saved) rememberConfirmedCopy(item.entry.id, targetAddress) // read back as intact: the way out of an entry whose notes could not be read, kept after a restart
        }
    }

    // ---------------------------------------------------------------- Save a copy of a recovered entry, across a rebuild (the review's MIN-1)

    /** D-01 over Home for a protected recovered copy: [target] is null before the "Save as" picker, and the picked file's address when the password was lost after the picker (see [finishRecoveredCopy]). */
    internal class AskPassword(val item: HomeItem, val target: String?)

    private class PendingCopy(val id: DocumentId, val password: String?)

    // One question and one pending copy for the whole app (one HomeData). With two windows that both show Home (split screen) both would show the same D-01, and a picker result in one window would take the
    // copy that the other started. A person starts one copy at a time, so this is very rare; keying the ask and the pending copy by the window key would make it exact (the review's NIT-1: noted, not changed).
    private val askFlow = MutableStateFlow<AskPassword?>(null)

    /** The question that is open, or null. It lives HERE and not in the screen: a turn or a fold rebuilds the Activity while D-01 or the "Save as" picker is open, and nothing may be lost to it. */
    internal val recoveredCopyAsk: StateFlow<AskPassword?> = askFlow.asStateFlow()

    /**
     * The copy the picker is being asked for: which entry, and the password if it is protected. **In memory only, in this object: never in the Activity's saved state** (that can reach the disk when the
     * process dies, F-04). A rebuild keeps it; a process death loses it, and a picker result that then arrives finds nothing pending (it deletes the empty file the picker made and says the copy was not saved).
     */
    @Volatile private var pendingCopy: PendingCopy? = null

    /**
     * The timer that drops the password of [pendingCopy] ([pendingPasswordMillis]). **Its [kotlinx.coroutines.Job] is kept and cancelled whenever the pending copy is replaced, taken or cancelled** (the review's
     * NIT-1): a timer left running would hold the password in its closure for the rest of the ten minutes after the copy was written or cancelled. Only [hold] and [take] change the pending copy and this timer.
     */
    private var passwordTimer: kotlinx.coroutines.Job? = null

    /** True while a timer is waiting to drop a password: a test seam, so that a test can see that the timer does not outlive the copy. */
    internal val passwordTimerRunning: Boolean
        @Synchronized get() = passwordTimer?.isActive == true

    /** Makes [copy] the pending one (or none), stopping the timer of the one before; with [dropPasswordAfterMillis] a new timer drops [copy]'s password after that time and leaves the copy pending. */
    @Synchronized private fun hold(copy: PendingCopy?, dropPasswordAfterMillis: Long? = null) {
        passwordTimer?.cancel()
        passwordTimer = null
        pendingCopy = copy
        if (copy != null && dropPasswordAfterMillis != null) {
            passwordTimer = app.appScope.launch {
                kotlinx.coroutines.delay(dropPasswordAfterMillis)
                synchronized(this@HomeData) { if (pendingCopy === copy) pendingCopy = PendingCopy(copy.id, null) } // the password goes, the copy stays pending
            }
        }
    }

    /** The pending copy, taken: nothing is pending afterwards and no timer holds its password. */
    @Synchronized private fun take(): PendingCopy? = pendingCopy.also { hold(null) }

    /**
     * How long a pending protected copy keeps its password while the picker is up (the review's NIT-2): a picker result that never arrives (the picker app crashed, the result was lost) must not leave the
     * password in memory until the process ends. After this time the password is dropped and the copy is still pending: its result then asks for the password again (D-01) and writes to the same file.
     */
    @Volatile internal var pendingPasswordMillis: Long = 10 * 60_000L

    /** A test seam: holds a copy as pending with a given (or no) password, as a rebuild that lost the password would leave it. */
    internal fun holdRecoveredCopyForTest(item: HomeItem, password: String?) {
        hold(PendingCopy(item.entry.id, password))
    }

    internal enum class Start { Picker, AskedForPassword, Failed }

    /** The tap on Save a copy of a recovered entry: is it protected? Not: the picker may open ([Start.Picker], the copy is pending). Protected: D-01 is asked ([Start.AskedForPassword]). */
    internal suspend fun startRecoveredCopy(item: HomeItem): Start = when (recoveredCopyPassword(item, null)) {
        RecoveredCopies.PasswordCheck.NotProtected -> Start.Picker.also { hold(PendingCopy(item.entry.id, null)) }
        RecoveredCopies.PasswordCheck.NeedsPassword -> Start.AskedForPassword.also { askFlow.value = AskPassword(item, null) }
        else -> Start.Failed
    }

    internal enum class Answer { Wrong, Picker, Saved, NotSaved }

    /**
     * D-01's answer. A wrong one is [Answer.Wrong] (the person may try again). The right one before the picker holds the password (memory only) and lets the picker open ([Answer.Picker]); the right one after the picker
     * (the password was lost to a rebuild's cousin, a process death that kept the question) writes the copy to the file the picker made.
     */
    internal suspend fun answerRecoveredCopyPassword(ask: AskPassword, password: String): Answer {
        val check = recoveredCopyPassword(ask.item, password)
        if (check == RecoveredCopies.PasswordCheck.Wrong || check == RecoveredCopies.PasswordCheck.NeedsPassword) return Answer.Wrong
        if (check != RecoveredCopies.PasswordCheck.Right) {
            askFlow.value = null
            ask.target?.let { discardEmptyTarget(it) }
            return Answer.NotSaved
        }
        askFlow.value = null
        if (ask.target == null) {
            hold(PendingCopy(ask.item.entry.id, password), dropPasswordAfterMillis = pendingPasswordMillis)
            return Answer.Picker
        }
        return if (writePending(ask.item, ask.target, password)) Answer.Saved else Answer.NotSaved
    }

    /** D-01 was cancelled (Cancel or Back): nothing is written; the empty file the picker made, if the question came after it, is deleted. */
    internal suspend fun cancelRecoveredCopyAsk() {
        val ask = askFlow.value ?: return
        askFlow.value = null
        hold(null) // nothing is pending, and no timer keeps the password
        ask.target?.let { discardEmptyTarget(it) }
    }

    internal enum class Finish { Cancelled, Saved, NotSaved, AskedForPassword }

    /**
     * The "Save as" picker came back with [target] (null: the person cancelled it). It finds the copy that was pending, **even though the Activity was rebuilt meanwhile**, and writes it. With nothing pending (the
     * process died meanwhile) or a copy that cannot be written, the empty file the picker made is deleted and the answer is [Finish.NotSaved] ("The copy was not saved"). A protected copy whose password is no
     * longer held (it was dropped after [pendingPasswordMillis] because the picker took very long) asks for it again ([Finish.AskedForPassword]) and then writes to the same file.
     */
    internal suspend fun finishRecoveredCopy(target: String?): Finish {
        val pending = take() // taken: the timer that would drop its password is stopped with it
        if (target == null) return Finish.Cancelled
        val item = pending?.let { p -> state.value.items.firstOrNull { it.entry.id == p.id && it.recovered != null } }
        if (pending == null || item == null) {
            discardEmptyTarget(target)
            return Finish.NotSaved
        }
        return when (recoveredCopyPassword(item, pending.password)) {
            RecoveredCopies.PasswordCheck.NotProtected, RecoveredCopies.PasswordCheck.Right -> if (writePending(item, target, pending.password)) Finish.Saved else Finish.NotSaved
            RecoveredCopies.PasswordCheck.NeedsPassword, RecoveredCopies.PasswordCheck.Wrong -> Finish.AskedForPassword.also { askFlow.value = AskPassword(item, target) }
            else -> Finish.NotSaved.also { discardEmptyTarget(target) }
        }
    }

    private suspend fun writePending(item: HomeItem, target: String, password: String?): Boolean {
        val saved = saveRecoveredCopy(item, target, password)
        if (!saved) discardEmptyTarget(target)
        return saved
    }

    /**
     * Deletes the file the picker made when it is still EMPTY (a copy that was not written leaves nothing behind); a provider that cannot delete leaves it. A file with content is never touched.
     * **Empty means the REAL bytes** (the review's MIN-1): the provider's reported size must be 0 AND one byte is read from the file and none is found. The picker can return an EXISTING file the person chose to
     * replace, and some cloud providers report size 0 for a file that is not downloaded yet: trusting the reported size alone would delete the person's real file after a failed copy. An unknown size, or a
     * file that cannot be opened for reading, is never deleted.
     * **The look has a time limit** ([emptyCheckMillis], the review's NIT-2): a provider that waits for the network can hold the size query or the one-byte read for ever, and "The copy was not saved" would not
     * come. A look that is not finished in time is not "known to be empty": the file is left alone, and the caller's answer is the same as for any copy that was not written.
     */
    internal suspend fun discardEmptyTarget(address: String) {
        try {
            // the look runs in the app's scope, not in this call: a read blocked in the provider cannot be interrupted, so the caller stops WAITING for it and the stuck thread ends when the provider lets go
            val look = app.appScope.async(Dispatchers.IO) { app.targetIo.meta(address)?.sizeBytes == 0L && readsNothing(address) }
            val empty = kotlinx.coroutines.withTimeoutOrNull(emptyCheckMillis) { look.await() }
            if (empty == null) {
                look.cancel()
                Log.w(TAG, "The look at the empty file of a Save a copy that was not written took longer than $emptyCheckMillis ms: it is left alone")
            } else if (empty) {
                withContext(Dispatchers.IO) { android.provider.DocumentsContract.deleteDocument(app.contentResolver, address.toUri()) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            FailureLog.warn(TAG, "The empty file of a Save a copy that was not written could not be deleted", e)
        }
    }

    /** How long [discardEmptyTarget] looks at a file before it gives up and leaves it. */
    @Volatile internal var emptyCheckMillis: Long = 3_000L

    /** True when the file at [address] really has no byte: it is opened and one byte is read (end of file at once). A file that cannot be opened is not "nothing". */
    private fun readsNothing(address: String): Boolean = app.contentResolver.openInputStream(address.toUri())?.use { it.read() == -1 } ?: false

    /**
     * A protected recovered copy (04 SH-11, A-12): is the working copy of this recovered entry protected, and does [password] open it? Asked BEFORE the "Save as" picker, so that Cancel at the password
     * (D-01) leaves nothing behind (the picker would already have made an empty file). Nothing is written. The password is not kept: the caller holds it only until the copy is written.
     */
    internal suspend fun recoveredCopyPassword(item: HomeItem, password: String?): RecoveredCopies.PasswordCheck = withContext(Dispatchers.IO) {
        if (item.recovered == null) return@withContext RecoveredCopies.PasswordCheck.Failed
        val copy = RecoveredCopy.of(app, item.entry.id) ?: return@withContext RecoveredCopies.PasswordCheck.Failed
        RecoveredCopies.checkPassword(app, copy, password)
    }

    /**
     * Remove of a recovered entry (SH-11): **asks first** (`NeedsConfirmation` until [confirmed]; the question names the unsaved changes), then **the note is written first and the
     * folder goes last** (the same order as a retirement): note, then the ledger (moved away whole, with the changes the user confirmed), then the folder in one atomic rename into
     * `docs-trash/`. Looked at again now: what a registry entry, a list entry, a save journal or an open document names since is not removed. A ledger whose state cannot be trusted is
     * never removed (only Save a copy is offered for it).
     */
    private suspend fun removeRecovered(item: HomeItem, confirmed: Boolean): RemoveResult {
        val result = retireLock.withLock {
            withContext(Dispatchers.IO) {
                val id = item.entry.id
                val dirs = DocumentDirs.of(app.appRoot, id)
                if (!dirs.root.isDirectory) return@withContext RemoveResult.Unknown
                if (app.registry.hasEntryFile(id) || store.entry(id) != null || isOpenOrRemembered(id)) return@withContext RemoveResult.Unknown // something names it now: not a recovered entry
                val ledgers = app.editLedgers as? FileEditLedgers ?: return@withContext RemoveResult.Failed
                // the app could not read all of its notes: only after a copy was saved and read back (and then the user is asked, and the note says so)
                val unreadable = mayBePending(dirs) || !ledgers.fileLedger(id).isTrusted
                if (unreadable && !isCopied(id)) return@withContext RemoveResult.NotOffered
                if (!confirmed) return@withContext RemoveResult.NeedsConfirmation
                try {
                    // an entry the app could not read all of: the mark "removed by the user after a confirmed copy" goes into the folder first (only a folder with it intact is emptied from the trash with a doubt)
                    if (unreadable) RetiredFolder.writeRemovedByUserMark(dirs)
                    RetiredFolder.writeNote(dirs) // (1) the note first
                } catch (e: IOException) {
                    FailureLog.warn(TAG, "The retired note of a recovered entry could not be written: nothing is removed", e)
                    return@withContext RemoveResult.Failed
                }
                retireHook("recovered-after-note")
                if (!ledgers.forget(id, confirmedByTheUser = true, evenIfItCannotBeRead = unreadable)) { // (2) the ledger, with the changes the user was told about
                    dirs.removedByUserMark.delete() // nothing was removed: no mark stays in a folder that stays
                    RetiredFolder.removeNote(dirs)
                    return@withContext RemoveResult.Failed
                }
                retireHook("recovered-after-ledger")
                if (!RetiredFolder.clear(app.appRoot, id) { retireHook("recovered-before-clear") }) return@withContext RemoveResult.Failed // (3) the folder, last
                File(thumbs, thumbName(id)).delete()
                RemoveResult.Removed
            }
        }
        refresh()
        return result
    }

    /**
     * Find file on a "Not available" entry (SH-11, F-03): the user picked [uri].
     * - **An entry with nothing unfinished moves nothing** (cycle 40, the lead's decision on the architect's NIT-1): the picked file opens as an ordinary open, its
     *   own document whatever that is (even one with unsaved work), and the old entry goes, through the ordinary clean removal, unless the picked file gives that
     *   same document (picking the same file again gives the same document and the grant the open just took, and releasing "the old entry's" grant would release
     *   that one). **It is never refused.**
     * - **An entry with unfinished work is moved**, and only then can Find file be refused (F-03, "One document per file"): a file that already has another document
     *   with unfinished work (unsaved changes, a pending save, a save note that cannot be read, a ledger that holds edits) makes it [FindFileResult.Refused] before
     *   anything is taken, opened or written; both documents stay as they were. The same refusal at the moment of the move (the other document became unfinished
     *   after the first look) is the same refusal: the document that was opened for the move is closed again, nothing opens, nothing moves.
     * - **Unsaved or pending:** the entry keeps its identity, its journal and its edits. The document is opened from its own working copy (the same open a tap
     *   makes), then WO-2's Find-file path (`FoldmarkApp.relocate`, the one D-17 uses) moves the address: in the registry and in a pending save's journal. A
     *   clean document that already had that file is retired by it. The list entry follows. Nothing is a new document.
     */
    suspend fun findFile(windowKey: String, old: HomeItem, uri: Uri): FindFileResult {
        val newAddress = uri.toString()
        if (old.work.isUnfinished) {
            if (withContext(Dispatchers.IO) { app.findFileBlocker(old.entry.id, newAddress) } != null) {
                findRefusedFlow.value = true // Home says why (HomeHost's dialog)
                return FindFileResult.Refused
            }
            afterFindFilePreCheck() // a test seam: the other document can become unfinished right here
        }
        withContext(Dispatchers.IO) { if (!persisted.take(newAddress)) Log.w(TAG, "Find file: the provider gave no lasting access to the picked file") }
        if (old.work.isUnfinished) {
            app.openDocument(windowKey, old.entry.address.toUri(), openedFromHome = true, documentId = old.entry.id).join()
            when (app.relocateChecked(windowKey, uri)) {
                RelocateOutcome.Moved -> {
                    val oldAddress = old.entry.address
                    try {
                        store.update(old.entry.id) { it.copy(address = newAddress, arrival = false, openFailed = false) }
                    } catch (e: IOException) {
                        FailureLog.warn(TAG, "The list could not follow Find file", e)
                    }
                    if (oldAddress != newAddress) persisted.release(oldAddress) // the lost file's grant: the entry names the new address now
                    refresh()
                    return FindFileResult.Done
                }
                RelocateOutcome.Refused -> {
                    // refused at the moment of the move: the same refusal as the first look, and NOT a way into the other document
                    app.closeDocument(windowKey).join()
                    withContext(Dispatchers.IO) { releaseIfNothingNames(newAddress) }
                    findRefusedFlow.value = true
                    refresh()
                    return FindFileResult.Refused
                }
                RelocateOutcome.NotMoved -> Unit // the document could not be opened from its copy: the picked file opens as a new entry below, and the old one stays with its edits
            }
        }
        app.openDocument(windowKey, uri, openedFromHome = true, picked = true).join()
        val sameFile = app.sessions.peek(windowKey)?.id == old.entry.id
        if (old.work == WorkState.Clean && !sameFile) remove(old, confirmed = false)
        refresh()
        return FindFileResult.Done
    }

    /** A test seam: called in [findFile] after Home's first look at the other document of the picked file, before anything is taken, opened or moved. */
    @Volatile var afterFindFilePreCheck: () -> Unit = {}

    // ---------------------------------------------------------------- the first-page picture


    private fun thumbName(id: DocumentId) = id.value.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("").take(80) + ".png"

    /** The picture of an entry, or null. Read from disk, off the main thread. */
    suspend fun thumbnail(id: DocumentId): ImageBitmap? = withContext(Dispatchers.IO) {
        val f = File(thumbs, thumbName(id))
        if (f.isFile) BitmapFactory.decodeFile(f.path)?.asImageBitmap() else null
    }

    private suspend fun renderThumbnail(session: DocumentSession) {
        try {
            val size = session.pageSize(0)
            val width = 132
            val scale = width / size.widthPt
            val height = (size.heightPt * scale).toInt().coerceIn(1, 400)
            val bitmap = session.renderTile(TileRequest(0, scale, 0, 0, width, height))
            thumbs.mkdirs()
            val target = File(thumbs, thumbName(session.id))
            val temp = File(thumbs, target.name + ".tmp")
            FileOutputStream(temp).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 90, out) }
            if (!temp.renameTo(target)) temp.delete()
        } catch (e: Exception) {
            FailureLog.warn(TAG, "The first-page picture could not be made", e)
        }
    }

    private companion object {
        const val DAY_MILLIS = 24L * 60 * 60 * 1000

        const val TAG = "HomeData"
    }
}

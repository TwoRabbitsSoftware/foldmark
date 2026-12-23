// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.FailureLog
import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.core.session.CopyProgress
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.DocumentSessions
import com.tworabbitssoftware.foldmark.core.session.EditLedgers
import com.tworabbitssoftware.foldmark.core.session.FileEditLedgers
import com.tworabbitssoftware.foldmark.core.session.PlaceNoteStore
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.files.UriFdProvider
import com.tworabbitssoftware.foldmark.data.save.workingCopyIsMissing
import com.tworabbitssoftware.foldmark.data.files.DocumentOpener
import com.tworabbitssoftware.foldmark.data.files.DownloadsStore
import com.tworabbitssoftware.foldmark.data.files.FileRegistry
import com.tworabbitssoftware.foldmark.data.files.isSameFile
import com.tworabbitssoftware.foldmark.data.files.FileSource
import com.tworabbitssoftware.foldmark.data.files.OpenOutcome
import com.tworabbitssoftware.foldmark.data.files.PdfMime
import com.tworabbitssoftware.foldmark.data.files.RegistryEntry
import com.tworabbitssoftware.foldmark.data.files.ResolverTargetIo
import com.tworabbitssoftware.foldmark.data.files.TargetIo
import com.tworabbitssoftware.foldmark.data.save.AutoSaver
import com.tworabbitssoftware.foldmark.data.save.DocumentSaver
import com.tworabbitssoftware.foldmark.data.save.DraftFile
import com.tworabbitssoftware.foldmark.data.save.FreeSpace
import com.tworabbitssoftware.foldmark.data.save.Patience
import com.tworabbitssoftware.foldmark.data.save.SaveEnv
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.data.save.StatFsFreeSpace
import com.tworabbitssoftware.foldmark.core.session.EditLedger
import com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.data.files.isAllowedOpenScheme
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.mupdf.MuPdfEngine
import com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool
import com.tworabbitssoftware.foldmark.feature.annotate.JournalReplay
import com.tworabbitssoftware.foldmark.feature.recovery.PickerRequests
import com.tworabbitssoftware.foldmark.feature.recovery.FindFileOutcome
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryController
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpNavigation
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerStates
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Names the window a launched coroutine works for, so the last line of defence can mark that window's session as failed. */
private class WindowKey(val window: String) : AbstractCoroutineContextElement(WindowKey) {
    companion object Key : CoroutineContext.Key<WindowKey>
}

/**
 * The app process: it owns the things that must outlive an Activity (technical-approach section 6): the engine connection,
 * the document sessions, the picture caches and a scope for work that must not stop when the Activity is rebuilt.
 *
 * **Every process of the app gets its own Application.** This one is also created in the `:engine` process, so [onCreate] does nothing but the
 * minimum there: app start-up work (and later the recovery of unfinished saves) runs only in the main process.
 */
class FoldmarkApp : Application() {
    /**
     * True in the process the user sees; false in the `:engine` process. [onCreate] must do nothing but the minimum when this is false. That is a
     * **code-review rule**, not a tested one: any start-up work added to [onCreate] goes after the `isMainProcess` check, and recovery of unfinished
     * saves does not live in [onCreate] at all (the first window of the main process starts it).
     */
    val isMainProcess: Boolean by lazy { getProcessName() == packageName }

    /**
     * The last line of defence: an error that reaches here is logged and becomes an error state of the window's session, never a closed app.
     * (Every coroutine here should already catch what it can foresee.)
     */
    private val lastLineOfDefence = CoroutineExceptionHandler { context, error ->
        FailureLog.error(TAG, "An error reached the app scope; the window shows an error instead of the app closing", error)
        val key = context[WindowKey]?.window
        val affected = if (key != null) listOfNotNull(sessions.peek(key)) else sessions.windowKeys.mapNotNull { sessions.peek(it) }
        for (session in affected) {
            val state = session.state.value
            if (key != null || state is SessionState.Opening || state is SessionState.Reloading) session.markFailed(CannotOpenReason.Unknown)
        }
    }

    /** For work that must outlive the Activity, such as opening a document and reloading the engine. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + lastLineOfDefence)

    // ---- Test seams (WO-2, F9). Production leaves the defaults. A test sets them before the first document is opened. ----

    /** Makes the engine. Tests put a stand-in engine here (one with a working `writeNewVersion`). */
    @Volatile var engineFactory: () -> PdfEngine = { MuPdfEngine(this, authorProvider = { runCatching { home.prefs.authorName }.getOrDefault("") }) }

    /** Sees every step of every save (and can end one with an Error to simulate the app being killed there). */
    @Volatile var saveObserver: SaveObserver = object : SaveObserver {
        // what a save does not fail for (a registry write after a good swap) still reaches the log
        override fun note(message: String, error: Throwable?) {
            FailureLog.warn(TAG, message, error)
        }
    }

    /**
     * What other modules draw on the pages and take touches on (the viewer's page overlay, WO-15), assembled here like the Document menu's rows: the search marks and the selection
     * (WO-16) and ink (WO-17) are added to this list by their owners, and the viewer only draws them in the order of their layer and offers each touch to them in the fixed
     * input order. Empty now. A test puts stand-in contributions here before it opens a document.
     */
    var pageOverlays: List<com.tworabbitssoftware.foldmark.feature.viewer.PageOverlay> by androidx.compose.runtime.mutableStateOf(emptyList())

    /** How much room the phone has; a test can make it small. */
    @Volatile var freeSpace: FreeSpace = StatFsFreeSpace()

    /** The phone's Downloads, written through the media store: where Save a copy puts a copy (F-71, cycle keep-a-copy). No permission. */
    val downloads: DownloadsStore by lazy { DownloadsStore(contentResolver) }

    /** How long the read-back after a write waits for a provider that is still writing. */
    @Volatile var patience: Patience = Patience()

    @Volatile private var engineInstance: PdfEngine? = null // read without the lock first ([engine], [highlightTool])

    /** The engine, made on first use with [engineFactory]. */
    val engine: PdfEngine
        get() = engineInstance ?: synchronized(this) { engineInstance ?: engineFactory().also { engineInstance = it } }

    /** Lets go of the engine so that the next use makes a new one (tests only). */
    fun resetEngine() {
        synchronized(this) {
            engineInstance?.shutdown()
            engineInstance = null
        }
    }
    val sessions = DocumentSessions()
    val viewerStates = ViewerStates()
    val placeNotes: PlaceNoteStore by lazy { PlaceNoteStore(File(noBackupFilesDir, "place-notes")) }

    /** The bookmarks of every file (F-21): small files of their own, in the no-backup folder like the place notes, never inside a PDF. */
    val bookmarks: com.tworabbitssoftware.foldmark.core.model.BookmarkStore by lazy { com.tworabbitssoftware.foldmark.data.store.FileBookmarks(File(noBackupFilesDir, "bookmarks")) }

    /**
     * The edit ledger of each document. **The same id always gives the same ledger**: a session gets its ledger from here when it is made, and the
     * start-up recovery (WO-2) asks here too, so both work on one journal and one set of marks.
     */
    private var ledgersField: EditLedgers? = null

    /** The real ledgers (files under `noBackupFilesDir`). A test may put another set here before it opens a document. */
    var editLedgers: EditLedgers
        get() = ledgersField ?: synchronized(this) { ledgersField ?: FileEditLedgers(File(noBackupFilesDir, "edit-ledger")).also { ledgersField = it } }
        set(value) {
            synchronized(this) { ledgersField = value }
        }

    /** Puts the app's own real ledgers back (tests only). */
    fun resetEditLedgers() {
        synchronized(this) { ledgersField = null }
    }

    /**
     * The one highlight of M1 (the tool the viewer offers on a long press), **for the engine the app has now**: it was made once with the first engine, and a test that swapped the engine ([resetEngine], the page
     * colours tests that hold the pictures back) left it holding one that was shut down, so every later Highlight in the same run recorded no edit (found while night reading was brought into vc1,
     * tk-f0b950741934: ControlsClearOfSystemBarsTest after PageColorsInstrumentedTest). The app's engine never changes outside the tests, so it is one tool for the app's life.
     *
     * Read at every composition of the reading screen, so the tool that is already made is answered without the Application's lock, as [engine] is; the lock is taken only to make one.
     */
    val highlightTool: HighlightTool
        get() {
            val current = engine
            highlightToolOf?.let { (madeWith, tool) -> if (madeWith === current) return tool }
            return synchronized(this) {
                val now = engine
                highlightToolOf?.takeIf { it.first === now }?.second ?: HighlightTool(now).also { highlightToolOf = now to it }
            }
        }
    @Volatile private var highlightToolOf: Pair<PdfEngine, HighlightTool>? = null

    /**
     * The stylus setting as the app has it **now**: Home's store is replaced by a test's reset ([resetHome]) and the store keeps its settings in memory, so an object made once (the offer, which lives as
     * long as the app) must not keep the first store: "Turn on" then wrote into a store nobody read any more.
     */
    private val currentStylusPrefs = object : com.tworabbitssoftware.foldmark.core.model.StylusPrefs {
        override var drawWithStylusOnly: Boolean
            get() = stylusPrefs.drawWithStylusOnly
            set(value) {
                stylusPrefs.drawWithStylusOnly = value
            }
    }

    /** The stylus offer (F-84), shown once; what it remembers is in the app's private preferences. */
    val stylusOffer: com.tworabbitssoftware.foldmark.feature.ink.StylusOffer by lazy {
        com.tworabbitssoftware.foldmark.feature.ink.StylusOffer(com.tworabbitssoftware.foldmark.feature.ink.SharedPreferencesStylusOfferMemory(this), currentStylusPrefs)
    }

    /** The ink contribution of one window (WO-20): its strokes go into the document that window has open. */
    fun inkOverlayFor(windowKey: String): com.tworabbitssoftware.foldmark.feature.ink.InkOverlay = com.tworabbitssoftware.foldmark.feature.ink.InkOverlay(
        activeTool, toolStyles, currentStylusPrefs, sessionOf = { sessions.peek(windowKey) }, scope = appScope, offer = stylusOffer,
        onStrokeStart = { toolOptions.close() }, // WO-19's SH-02 goes when the first touch of a stroke begins (the controller's own words)
        onFailed = { FailureLog.warn(TAG, "Ink could not be saved", it) },
    ).also { inkOverlays[windowKey] = it }

    /** The ink contribution each window made last (a test reads its state and timing). */
    val inkOverlays = java.util.concurrent.ConcurrentHashMap<String, com.tworabbitssoftware.foldmark.feature.ink.InkOverlay>()

    /** Home (S-01): the recent list, the "Remember recent files" setting and the first-page pictures. */
    @Volatile private var homeField: HomeData? = null

    val home: HomeData get() = homeField ?: synchronized(this) { homeField ?: HomeData(this).also { homeField = it } }

    /**
     * **Signing (WO-23, F-51, F-55):** the saved signatures (`files/signatures`, app-private, **named in the backup rules so they are never backed up**), the one-time note's preference, and the
     * signing flow (SH-08, S-07, D-16). **Placing is one seam:** [signaturePlacer] (WO-22's engine call, behind the session).
     */
    val signatureStore: com.tworabbitssoftware.foldmark.core.model.SignatureStore by lazy { com.tworabbitssoftware.foldmark.data.store.FileSignatureStore(File(filesDir, "signatures")) }

    /** **Placing** (WO-22): into the open document of the window, through its session (journalled, saved with the file, undone by Undo). Tests may put another placer here. */
    @Volatile var signaturePlacer: com.tworabbitssoftware.foldmark.feature.sign.SignaturePlacer = com.tworabbitssoftware.foldmark.feature.sign.SessionSignaturePlacer(
        { sessions.peek(MainActivity.WINDOW_KEY) },
        com.tworabbitssoftware.foldmark.feature.sign.ResourceTextWidth(this),
    )

    val signing: com.tworabbitssoftware.foldmark.feature.sign.SigningController by lazy {
        com.tworabbitssoftware.foldmark.feature.sign.SigningController(
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate),
            store = signatureStore,
            // Home's settings file is replaced by a test's reset: the note is always asked of the current one
            prefs = object : com.tworabbitssoftware.foldmark.core.model.SigningPrefs {
                override var drawnSignatureNoteSeen: Boolean
                    get() = home.prefs.drawnSignatureNoteSeen
                    set(value) { home.prefs.drawnSignatureNoteSeen = value }
            },
            fonts = com.tworabbitssoftware.foldmark.feature.sign.ResourceFontSource(this),
            placer = { signaturePlacer },
            openHelp = { help.open(com.tworabbitssoftware.foldmark.feature.settings.help.HelpRoute.Topic(com.tworabbitssoftware.foldmark.feature.settings.help.HelpTopicId.Sign)) },
        )
    }

    /**
     * **The tool switch and the tools' styles** (WO-17's interface, WO-19's store): [activeTool] is the chosen tool (WO-18's tool row sets it, WO-20 reads it); [toolStyles] and [stylusPrefs] are kept in the
     * settings file; [toolOptions] is SH-02 (F-44), which S-03's Options button opens (WO-18) and the first touch of a stroke closes (WO-20). A window with no tool row yet keeps Select.
     */
    val activeTool: com.tworabbitssoftware.foldmark.core.model.ActiveTool = com.tworabbitssoftware.foldmark.core.model.SimpleActiveTool()
    val toolStyles: com.tworabbitssoftware.foldmark.core.model.ToolStyles by lazy { object : com.tworabbitssoftware.foldmark.core.model.ToolStyles {
        // Home's store is replaced by a test's reset: the styles are always the current one's
        override fun styleOf(tool: com.tworabbitssoftware.foldmark.core.model.ToolKind) = home.toolStyles.styleOf(tool)
        override fun setStyle(tool: com.tworabbitssoftware.foldmark.core.model.ToolKind, style: com.tworabbitssoftware.foldmark.core.model.ToolStyle) = home.toolStyles.setStyle(tool, style)
        override val styleVersion get() = home.toolStyles.styleVersion
    } }
    val stylusPrefs: com.tworabbitssoftware.foldmark.core.model.StylusPrefs get() = home.prefs
    val toolOptions: com.tworabbitssoftware.foldmark.feature.tooloptions.ToolOptionsController by lazy { com.tworabbitssoftware.foldmark.feature.tooloptions.ToolOptionsController(activeTool, toolStyles) }

    /** Share (WO-12, F-73): the temporary copies, the file provider's authority, the SH-05 controllers and Home's Share. */
    val share: AppShare by lazy { AppShare(this) }

    /** S-06 Settings (WO-13): the settings, their screen's state, and the actions behind it. */
    private val settingsLazy = lazy { SettingsData(this) }
    val settings: SettingsData get() = settingsLazy.value

    /** Help and about (S-09, WO-14): where the reader is in it, and what it asks of the app (version, licence texts, the browser). */
    val help = HelpNavigation()
    val helpEnvironment: AppHelp by lazy { AppHelp(this) }

    /** For tests: what a new process would hold. Home's list and settings are read from their files again; nothing is deleted. */
    fun resetHomeKeepingItsFiles() {
        synchronized(this) {
            homeField?.close()
            homeField = null
        }
    }

    /** Forgets Home's list, setting and pictures, and starts with an empty one (tests only). */
    fun resetHome() {
        synchronized(this) {
            help.close()
            homeField?.close()
            homeField = null
            File(noBackupFilesDir, "home").deleteRecursively()
            if (settingsLazy.isInitialized()) settingsLazy.value.homeWasReset()
        }
    }

    /** Which document each window had open: what the Activity reopens after Android closed the app (kept next to the place notes). */
    val lastDocuments: LastDocumentStore by lazy { LastDocumentStore(File(noBackupFilesDir, "last-document")) }

    /** Everything the app keeps for documents (working copies, journals, backups, the registry) lives here, in the files folder, never the cache. */
    val appRoot: File by lazy { File(filesDir, "foldmark") }
    val registry: FileRegistry by lazy { FileRegistry(appRoot) }
    val targetIo: TargetIo by lazy { ResolverTargetIo(contentResolver, packageName) }
    val opener: DocumentOpener by lazy { DocumentOpener(targetIo, registry, appRoot) }

    private val savers = ConcurrentHashMap<String, DocumentSaver>()

    /** The documents whose open is running now: their folders may exist before any registry entry names them (WO-11's sweep skips them). */
    internal val openingIds: MutableSet<DocumentId> = ConcurrentHashMap.newKeySet()

    /** The save logic of the document in [windowKey], or null if none is open. */
    fun saverOf(windowKey: String): DocumentSaver? = savers[windowKey]

    // The save screens' state lives here, not in the Activity: a fold or a rotation rebuilds the Activity while a dialog or a picker is open (MAJ-6).
    private val pickers = ConcurrentHashMap<String, PickerRequests>()
    private val recoveries = ConcurrentHashMap<String, RecoveryController>()

    /** The pickers of the window: the Activity says how to launch them and hands their results back; the waiting requests live in the app. */
    fun pickerRequests(windowKey: String): PickerRequests = pickers.getOrPut(windowKey) { PickerRequests(onLateCopyResult = ::deleteEmptyDocument) }

    /**
     * A "Save as" result came too late (after the timeout): the picker already made an empty file for it. It is deleted only if it is empty AND the picker
     * made it in this request: its modified time is not older than the request (a file the user already had, even an empty one, is never deleted). A provider
     * that gives no time leaves the empty file alone.
     */
    private fun deleteEmptyDocument(address: String, requestedAtMillis: Long) {
        appScope.launch(Dispatchers.IO) {
            try {
                val meta = targetIo.meta(address)
                val made = meta?.modifiedMillis
                if (meta?.sizeBytes == 0L && made != null && made >= requestedAtMillis - LATE_FILE_SLACK_MILLIS) android.provider.DocumentsContract.deleteDocument(contentResolver, address.toUri())
            } catch (e: Exception) {
                FailureLog.warn(TAG, "The empty file of a late Save as could not be deleted", e)
            }
        }
    }

    /** The rows other modules contribute to SH-07's menu (WO-18's markups, later the other apps' text actions), added to the ones the text selection itself has (WO-16). Empty now. */
    var selectionActions: List<com.tworabbitssoftware.foldmark.core.model.SelectionAction> by androidx.compose.runtime.mutableStateOf(emptyList())

    /** A test seam (F-35): the apps that take text and the call that sends words to one, instead of the phone's; null in the app, which asks Android. A test sets a fake (no app at all, an app that cannot be started). */
    @Volatile var lookUpAppsOverride: com.tworabbitssoftware.foldmark.feature.search.LookUpApps? = null

    /** A test seam: what runs a search instead of the session's (a search that is cut short, or one that fails). Read when a window's search is made; null in the app. */
    @Volatile var searchOverride: ((String, com.tworabbitssoftware.foldmark.core.model.SearchOptions) -> kotlinx.coroutines.flow.Flow<com.tworabbitssoftware.foldmark.core.session.SearchUpdate>)? = null

    private val selections = HashMap<String, Pair<com.tworabbitssoftware.foldmark.feature.search.SelectionController, kotlinx.coroutines.CoroutineScope>>()

    /** The text selection of the document in [windowKey] (SH-07, F-31): the same one every time for the same session. **Main thread only.** */
    fun selectionOf(windowKey: String, session: com.tworabbitssoftware.foldmark.core.session.DocumentSession): com.tworabbitssoftware.foldmark.feature.search.SelectionController {
        selections[windowKey]?.let { (controller, scope) ->
            if (controller.session === session) return controller
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            selections.remove(windowKey)
        }
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
        val controller = com.tworabbitssoftware.foldmark.feature.search.SelectionController(scope, session)
        selections[windowKey] = controller to scope
        return controller
    }

    /** The forms of a window's document (F-50, WO-21): the controller, the overlay that takes the taps, and the scope they run in. */
    class FormsOfWindow(val session: com.tworabbitssoftware.foldmark.core.session.DocumentSession, val controller: com.tworabbitssoftware.foldmark.feature.forms.FormsController, val overlay: com.tworabbitssoftware.foldmark.feature.forms.FormsOverlay, val scope: kotlinx.coroutines.CoroutineScope)

    private val formsByWindow = HashMap<String, FormsOfWindow>()

    /**
     * The forms of the document in [windowKey] (F-50): the same ones every time for the same session, so a fold or a rotation (the Activity is rebuilt) keeps the field being filled in, the text typed so far and the
     * notices that were closed. It reads the fields once when it is made and follows the session's page revisions after. The overlay takes no tap while annotate mode is on. **Main thread only.**
     */
    fun formsOf(windowKey: String, session: com.tworabbitssoftware.foldmark.core.session.DocumentSession): FormsOfWindow {
        formsByWindow[windowKey]?.let { if (it.session === session) return it; it.scope.coroutineContext[kotlinx.coroutines.Job]?.cancel(); formsByWindow.remove(windowKey) }
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
        val controller = com.tworabbitssoftware.foldmark.feature.forms.FormsController(com.tworabbitssoftware.foldmark.feature.forms.SessionFormsPort(
            session,
            // the Adobe and the scripts notices are remembered per document (F-50, cycle 70); the pure XFA one is not, it shows at every open. The record is read when the form is read and written when OK is touched.
            shown = { notice -> noticeKindOf(notice)?.let { kind -> kotlinx.coroutines.withContext(Dispatchers.IO) { home.formNotices.wasShown(session.id, kind) } } ?: false },
            remember = { notice -> noticeKindOf(notice)?.let { kind -> kotlinx.coroutines.withContext(Dispatchers.IO) { home.formNotices.markShown(session.id, kind) } } },
        ))
        val overlay = com.tworabbitssoftware.foldmark.feature.forms.FormsOverlay(controller, scope) { annotates[windowKey]?.active?.value != true }
        scope.launch { controller.load() }
        scope.launch { controller.follow(session.pageRevisions) }
        scope.launch { controller.followDocument() }
        return FormsOfWindow(session, controller, overlay, scope).also { formsByWindow[windowKey] = it }
    }

    /** Drops the forms of every window and stops their scopes: the next test starts with none of the last one's (tests only). **Main thread only.** */
    fun resetForms() {
        formsByWindow.values.forEach { it.scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
        formsByWindow.clear()
    }

    private fun noticeKindOf(notice: com.tworabbitssoftware.foldmark.feature.forms.FormNotice): com.tworabbitssoftware.foldmark.data.store.FormNoticeKind? = when (notice) {
        com.tworabbitssoftware.foldmark.feature.forms.FormNotice.XfaHybrid -> com.tworabbitssoftware.foldmark.data.store.FormNoticeKind.Hybrid
        com.tworabbitssoftware.foldmark.feature.forms.FormNotice.ScriptsNotRun -> com.tworabbitssoftware.foldmark.data.store.FormNoticeKind.Scripts
        com.tworabbitssoftware.foldmark.feature.forms.FormNotice.XfaPure -> null
    }

    private val annotates = HashMap<String, com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController>()

    /**
     * Annotate mode of the document in [windowKey] (S-03, WO-18): the same one every time for the same session, so a fold or a rotation (the Activity is rebuilt) keeps the mode, the tool and the selected
     * annotation. It reads and sets the tool switch ([activeTool]) and reads the tools' styles ([toolStyles]). **Main thread only.**
     */
    fun annotateOf(windowKey: String, session: com.tworabbitssoftware.foldmark.core.session.DocumentSession): com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController {
        annotates[windowKey]?.let { if (it.session === session) return it }
        val controller = com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController(session, activeTool, toolStyles, appScope)
        annotates[windowKey] = controller
        return controller
    }

    /** S-04 of the document in each window (F-30), with the scope its model runs in: main thread only. One per window and document; it goes with the document ([closeExisting]). */
    private val searches = HashMap<String, Pair<com.tworabbitssoftware.foldmark.feature.search.SearchController, kotlinx.coroutines.CoroutineScope>>()

    /**
     * The search of the document in [windowKey] (S-04, F-30): the same one every time for the same session, so a fold or a rotation (the Activity is rebuilt) keeps the words, the matches and whether S-04
     * is open. **Main thread only** (its state is Compose state).
     */
    fun searchOf(windowKey: String, session: com.tworabbitssoftware.foldmark.core.session.DocumentSession, viewer: com.tworabbitssoftware.foldmark.feature.viewer.ViewerState): com.tworabbitssoftware.foldmark.feature.search.SearchController {
        searches[windowKey]?.let { (controller, scope) ->
            if (controller.session === session) return controller
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            searches.remove(windowKey)
        }
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
        val controller = com.tworabbitssoftware.foldmark.feature.search.SearchController(scope, session, viewer, home.recentSearches, remembering = { home.prefs.remember }, search = searchOverride ?: { query, options -> session.search(query, options) })
        searches[windowKey] = controller to scope
        return controller
    }

    /**
     * The controller of the save screens of the document in [windowKey]. One per saver, kept in the app, so the dialog that is open and the picker that
     * waits survive the Activity being rebuilt. Null if no document is open there.
     */
    fun recoveryOf(windowKey: String): RecoveryController? {
        val saver = savers[windowKey] ?: return null
        val session = sessions.peek(windowKey) ?: return null
        return recoveries.getOrPut(windowKey) {
            RecoveryController(
                saver = saver,
                session = session,
                scope = appScope,
                pickCopyTarget = { pickerRequests(windowKey).pickCopyTarget(copyFileName(session.id)) },
                findFile = {
                    val address = pickerRequests(windowKey).pickFile()
                    if (address == null) {
                        FindFileOutcome.NotMoved
                    } else {
                        when (relocateChecked(windowKey, address.toUri())) {
                            RelocateOutcome.Moved -> FindFileOutcome.Moved
                            RelocateOutcome.NotMoved -> FindFileOutcome.NotMoved
                            // the picker already took access to the file; a refusal changes nothing, so access nothing else names goes again
                            RelocateOutcome.Refused -> FindFileOutcome.Refused.also { withContext(Dispatchers.IO) { home.releaseIfNothingNames(address) } }
                        }
                    }
                },
                // the Remove confirmations name the copy the user made by the name its provider gives it (04 D-17, F-70)
                copyDisplayName = { address -> withContext(Dispatchers.IO) { targetIo.meta(address)?.displayName } },
                // the Save a copy sheet (F-71, F-98; cycle keep-a-copy): what it offers, Change's picker, Downloads, and what happens once a copy is saved
                copyPlan = { copyPlanOf(session, saver) },
                pickCopyPlace = { name, mime -> pickerRequests(windowKey).pickCopyTarget(name, mime) },
                // a copy is never written over the document's own file, nor over a file that another document with unfinished work uses
                copyPlaceProblem = { address ->
                    withContext(Dispatchers.IO) {
                        when {
                            isTheDocumentsOwnFile(session.id, saver, address) -> com.tworabbitssoftware.foldmark.feature.recovery.CopyProblem.OwnFile
                            findFileBlocker(session.id, address) != null -> com.tworabbitssoftware.foldmark.feature.recovery.CopyProblem.InUse
                            else -> null
                        }
                    }
                },
                downloads = downloads,
                onCopySaved = { saved -> afterCopySaved(windowKey, session.id, saved) },
                closeDocument = { closeDocument(windowKey) }, // D-03's Cancel: the draft is kept, nothing is opened
                reopenFromFile = { reopenFromFile(windowKey, session.id) }, // D-03's Discard in the changed form: the file as it is now
            )
        }
    }

    /**
     * D-03's Discard in the changed form (F-72): the draft is gone, so the document is opened again from the user's file as it is now. The open looks at the file against the open-time record in the ledger,
     * finds it changed with nothing unsaved, and makes a fresh working copy ([OpenOutcome.Ready.reloaded]); the other app's version shows and a later Save does not meet D-07. A file that came from another app
     * ("Open with", share) has only its private copy, which cannot have changed: nothing is reopened.
     */
    private fun reopenFromFile(windowKey: String, id: DocumentId) {
        appScope.launch {
            val entry = withContext(Dispatchers.IO) { registry.entry(id) } ?: return@launch
            // a file from another app has only its private copy (nothing to reload), unless the address is already Foldmark's own file in Downloads (a copy not yet taken over)
            val ownCopy = withContext(Dispatchers.IO) { DownloadsStore.isDownloadsAddress(entry.address) && targetIo.meta(entry.address)?.supportsWrite == true }
            if (entry.arrival && !ownCopy) return@launch
            openDocument(windowKey, entry.address.toUri(), openedFromHome = isOpenedFromHome(windowKey), documentId = id)
        }
    }

    /**
     * What the Save a copy sheet offers for [session] (F-71, F-98; cycle keep-a-copy). **A PDF:** its own name when nothing was changed, F-71's default name ("name (copy).pdf") when the copy carries changes, as `application/pdf`.
     * **Any other file type:** its own name (with its ending, given the one of its type when it has none) and the exact type it was recognised as, the one Share sends. While a save is pending (INV-1) the copy is written and nothing else changes.
     * Read off the main thread.
     */
    private suspend fun copyPlanOf(session: com.tworabbitssoftware.foldmark.core.session.DocumentSession, saver: DocumentSaver): com.tworabbitssoftware.foldmark.feature.recovery.CopyPlan = withContext(Dispatchers.IO) {
        val shown = registry.entry(session.id)?.displayName?.takeIf { it.isNotBlank() } ?: getString(R.string.file_name_fallback)
        val format = session.format.value
        val unsaved = try { session.edits.unsavedCount.value } catch (_: NotImplementedYet) { 0 }
        val pending = saver.hasLeftoverJournal()
        if (format == com.tworabbitssoftware.foldmark.core.model.DocumentFormat.Pdf) {
            val changes = unsaved > 0 || pending
            val name = if (changes) copyFileName(session.id) else if (shown.endsWith(".pdf", ignoreCase = true)) shown else "$shown.pdf"
            com.tworabbitssoftware.foldmark.feature.recovery.CopyPlan(name, PdfMime.PDF, withChanges = unsaved > 0, becomesOpenDocument = !pending)
        } else {
            val working = session.workingCopy.value
            val type = if (working != null) share.shareTypeOf(format, session.formatHint, shown, working) else com.tworabbitssoftware.foldmark.core.model.FileFormats.OCTET_STREAM
            val formats = com.tworabbitssoftware.foldmark.core.model.FileFormats
            val ending = formats.extensionForType(type)
            val own = formats.extensionOf(shown)
            val name = if (ending != null && (own == null || own !in formats.acceptedExtensions)) "$shown.$ending" else shown
            com.tworabbitssoftware.foldmark.feature.recovery.CopyPlan(name, type, withChanges = false, becomesOpenDocument = !pending)
        }
    }

    /**
     * A copy was written and read back (F-71; cycle keep-a-copy). **It becomes the open document** ([moveToCopy]), and "Saved to Downloads as *name*" ("Saved as *name*" after Change) is said. While a save is pending
     * ([SavedCopy.becomesOpenDocument] false) the copy is only written and said: nothing of the document changes (INV-1).
     */
    internal suspend fun afterCopySaved(windowKey: String, originalId: DocumentId, saved: com.tworabbitssoftware.foldmark.feature.recovery.SavedCopy) {
        if (saved.becomesOpenDocument) moveToCopy(windowKey, originalId, saved)
        val text = getString(if (saved.inDownloads) R.string.copy_saved_to_downloads else R.string.copy_saved_as, saved.displayName)
        withContext(Dispatchers.Main) { viewerStates.say(windowKey, text) } // the screen's state is written on the main thread
    }

    /**
     * The document moves to the copy, **in an order that a kill at any point survives** (review rq-cf86c8344dbc):
     * 1. the address, the way Find file moves one ([relocateChecked]). The identity and "from another app" stay: the file it came from still finds this document, and Save still cannot write into another app's file;
     * 2. Recent files, and the document a restart reopens, name the copy; **then** the identity and the name become the copy's, so the file it came from, opened again, is a document of its own and is never reloaded over this one;
     * 3. the document takes the copy over as at the end of a Save ([DocumentSaver.adoptCopy]), and the registry keeps the copy's record;
     * 4. **last:** it is no longer from another app (the keep line goes), and the access to the file it came from is let go.
     * When step 3 takes nothing over, step 4 does not run: the document stays as it was, now at the copy, and can be saved as a copy again.
     */
    private suspend fun moveToCopy(windowKey: String, id: DocumentId, saved: com.tworabbitssoftware.foldmark.feature.recovery.SavedCopy) {
        if (sessions.peek(windowKey)?.id != id) return
        val saver = savers[windowKey] ?: return
        val oldAddress = withContext(Dispatchers.IO) { registry.entry(id)?.address } ?: return
        // 1 (refused only when another document with unfinished work has the picked file: Change checks that before it writes)
        if (relocateChecked(windowKey, saved.address.toUri(), forCopy = true) != RelocateOutcome.Moved) return
        // 2
        withContext(Dispatchers.IO) { lastDocuments.save(windowKey, saved.address, fromHome = isOpenedFromHome(windowKey)) }
        home.followCopy(id, saved.address)
        // only after both name the copy: with the identity moved, an open of the file it came from finds no document of ours
        updateEntry(id, "the copy's identity and name") { it.copy(identity = DocumentIdentity.of(saved.address), displayName = saved.displayName) }
        displayNames[windowKey] = saved.displayName // the window says the copy's name from here, also when the take-over below takes nothing
        // F-21: the open document is now the copy and keeps its id, so its bookmarks stay with it; the file it came from, opened again, is a new document under the next id and gets the same bookmarks as its own.
        // A bookmark is small and kept apart from the document, so a failure here is logged and does not stop the move.
        withContext(Dispatchers.IO) {
            try {
                bookmarks.copy(id, registry.ownIdFor(oldAddress))
            } catch (e: java.io.IOException) {
                FailureLog.warn(TAG, "The bookmarks could not be copied to the file the copy came from", e)
            }
        }
        movedFlow.update { it + 1 }
        // 3
        val record = saver.adoptCopy(saved.address) ?: return
        withContext(Dispatchers.IO) {
            try {
                registry.entry(id)?.let { registry.put(it.copy(openRecord = record)) }
            } catch (e: java.io.IOException) {
                FailureLog.warn(TAG, "The copy's record could not be written into the registry", e) // the ledger holds it, and that one is compared first
            }
        }
        // 4
        updateEntry(id, "that it is no longer from another app") { it.copy(arrival = false) } // if this cannot be written it stays one, at the copy
        home.followCopy(id, saved.address)
        withContext(Dispatchers.IO) { if (oldAddress != saved.address) home.releaseIfNothingNames(oldAddress) }
        providerNames.remove(windowKey)
        movedFlow.update { it + 1 } // the keep line goes
    }

    /** Writes one change into the document's registry entry; a failure is logged ([what] says what was not written). */
    private suspend fun updateEntry(id: DocumentId, what: String, change: (RegistryEntry) -> RegistryEntry) = withContext(Dispatchers.IO) {
        try {
            registry.entry(id)?.let { registry.put(change(it)) }
        } catch (e: java.io.IOException) {
            FailureLog.warn(TAG, "The registry could not take $what", e)
        }
    }

    /**
     * True when [picked] is the file the document works on: its current file, or the file a pending save writes into. Writing a copy there would be a Save without Save's journal and backup (review rq-30eddf19892f, MINOR-B).
     */
    private fun isTheDocumentsOwnFile(id: DocumentId, saver: DocumentSaver, picked: String): Boolean =
        listOfNotNull(registry.entry(id)?.address, saver.journal()?.targetUri).distinct().any { targetIo.isSameFile(picked, it) }

    private val movedFlow = MutableStateFlow(0)

    /** Counts the times a document moved to another file (a saved copy): the screens read its name and whether it arrived from another app again. */
    val documentMoves: StateFlow<Int> = movedFlow

    /** The name offered for a copy: the file's name without ".pdf", then " (copy).pdf". Read off the main thread. */
    private suspend fun copyFileName(id: DocumentId): String {
        val shown = withContext(Dispatchers.IO) { registry.entry(id)?.displayName }
        val base = (shown ?: getString(R.string.file_name_fallback)).let { if (it.endsWith(".pdf", ignoreCase = true)) it.dropLast(4) else it }
        return getString(com.tworabbitssoftware.foldmark.feature.recovery.R.string.copy_file_name, base)
    }

    private val windowSessions = ConcurrentHashMap<String, MutableStateFlow<DocumentSession?>>()

    /** One lock per window: opening a file and closing the one before it never overlap, however the requests arrive. */
    private val windowLocks = ConcurrentHashMap<String, Mutex>()

    private val openSettledFlows = ConcurrentHashMap<String, MutableStateFlow<Boolean>>()

    private fun openSettledFlow(windowKey: String) = openSettledFlows.getOrPut(windowKey) { MutableStateFlow(false) }

    /**
     * True once every step of the open of [windowKey]'s document has finished, the save logic's included: what shows above the pages (the save status line, with its
     * Read-only sign) is known. The viewer restores the reader's place only then, so something that appears above the pages after the place was put back does not
     * move the reader (the reviewer's MIN-1, WO-7 round 3; spec 04, the reading-place rule).
     */
    fun openSettledOf(windowKey: String): StateFlow<Boolean> = openSettledFlow(windowKey)

    private val formsReaders = ConcurrentHashMap<String, Job>()

    /**
     * F-50 (WO-21): the forms of the document in [windowKey] are read as soon as it is open, in parallel with the rest of the open (the save logic's steps), so the notice and the hint are there early. **They are
     * not waited for**: the viewer puts the reader's place back only after what stands above the pages has stopped moving, which covers a strip that comes a few frames late, and a flag that the open
     * waited on made the place be put back a second time, after the person had begun to act (found 2026-11-28: HandlesRound3RealTouch failed in the whole suite). Idempotent.
     */
    private fun readFormsWhenOpen(windowKey: String) {
        formsReaders.computeIfAbsent(windowKey) {
            appScope.launch {
                flowOf(windowKey).collectLatest { session ->
                    if (session == null) return@collectLatest
                    session.state.first { it is SessionState.Open }
                    withContext(Dispatchers.Main) { formsOf(windowKey, session) }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // a kept warning carries the whole exception in debug and phoneTest builds; in release only its class name, never a picked file's address (FailureLog)
        FailureLog.whole = BuildConfig.BUILD_TYPE != "release"
        if (!isMainProcess) return // the engine process: nothing more than the minimum
        // an Undo, a Redo or a Save that went on without a tool's queued edits (the tool did not finish in time) is logged, never silent (WO-20 round 3)
        DocumentSession.onDrainGivenUp = { owner, waited -> Log.w(TAG, "An Undo, Redo or Save went on after ${waited} ms without ${owner.javaClass.simpleName}'s queued edits") }
        startNoteWriter()
    }

    /**
     * Launches [block] in the app scope for the window [windowKey]. If an error escapes it, the last line of defence logs it and marks that window's
     * session [SessionState.Failed] (the screen shows the failure) instead of letting the error close the app. Every launch that works for a window
     * goes through here.
     */
    fun launchForWindow(windowKey: String, block: suspend CoroutineScope.() -> Unit): Job = appScope.launch(WindowKey(windowKey), block = block)

    /** The session of [windowKey], as a flow, so a screen follows a document that is opened in the app scope. */
    fun sessionOf(windowKey: String): StateFlow<DocumentSession?> = flowOf(windowKey)

    private fun flowOf(windowKey: String): MutableStateFlow<DocumentSession?> =
        windowSessions.computeIfAbsent(windowKey) { MutableStateFlow(sessions.peek(windowKey)) }

    /**
     * Opens the picked file in the window (technical-approach section 5, step 1).
     *
     * - The file goes through the **file registry**: one original is one document, whatever address it came through. The engine reads a private working copy
     *   made now (with its checksum, in one pass), never the user's file.
     * - Asking again for the document that is already there changes nothing while it is open, opening, reloading or waiting for a password, unless the file
     *   was changed by another app and nothing here is unsaved: then it is reloaded, never shown stale. After a failure, asking again opens it anew.
     * - A save that was cut off is checked before anything else (step 4), then the document opens from the right working copy.
     * - [arrival] is true for "Open with" and share: a temporary grant, so the app works on its copy and Save becomes Save a copy.
     * - Only `content://` addresses are opened; any other scheme shows the no-access reason and reads nothing. So does an address of Foldmark's own file
     *   provider (Share, F-02): see [AppShare.isOwnAddress].
     * - [documentId] is the document the caller means (Home opens an entry by ITS document, not by whatever its address gives; cycle 38, F-03 "One document per
     *   file"); null when the caller only has an address (a picker, "Open with"), and then the registry finds the document of that file.
     * - Everything for one window runs under the window's lock, in the app scope.
     */
    fun openDocument(
        windowKey: String,
        uri: Uri,
        arrival: Boolean = false,
        restoring: Boolean = false,
        /** True when the file was picked on Home (D-04 then offers Pick another file; Back goes back to Home). */
        openedFromHome: Boolean = false,
        documentId: DocumentId? = null,
        /** True for a file the person just picked with Foldmark's own picker (Open a file, Find file): it is no longer a file from another app. */
        picked: Boolean = false,
    ): Job {
        // What the opening dialogs need to know: whether the file came from Home (D-04, and where Back goes) and whether this is a restore after Android closed the app (D-01).
        openedFromHomeWindows[windowKey] = openedFromHome
        openedFromAnotherAppWindows[windowKey] = arrival && !openedFromHome
        if (restoring) restoringWindows += windowKey else restoringWindows -= windowKey
        val arrivingToken = arriving(windowKey).begin(restoring || !openedFromHome) // said before the open starts, so the screen's very next frame knows
        val job = launchForWindow(windowKey) {
            // WO-12 (F-02): not a content address, or one of Foldmark's OWN file provider (another app must not point Foldmark at its own shared files): the no-access
            // reason, nothing looked up, opened or read. The own-authority rule itself is AppShare.isOwnAddress. It stays the FIRST decision (the name lookup is after it).
            val refused = !isAllowedOpenScheme(uri.scheme) || AppShare.isOwnAddress(uri, packageName)
            // The file's name comes from the provider: a query that can take seconds, so never on the main thread (an empty name until then is fine). It comes AFTER the
            // decision above, so a refused address is never looked up.
            if (!refused) displayNames[windowKey] = withContext(Dispatchers.IO) { nameLookup(uri) }
            // **What the app was told about the file** (F-98 "Opening", WO-28 step 1): the provider's MIME type and the name it gives. MuPDF is told the type (a plain text file needs it), Home's badge and D-04 read it,
            // and a flowing document keeps it for its re-layouts. Looked up off the main thread, after the decision above, like the name; a provider that does not answer says nothing (null).
            val hint = if (refused) FormatHint.NONE else withContext(Dispatchers.IO) { FormatHint(typeLookup(uri), displayNames[windowKey]?.takeIf { it.isNotBlank() }) }
            // the provider's name, for the copy card ("Copying from Drive"); unknown is fine: the card then says "Copying to this phone"
            val provider = if (refused) null else withContext(Dispatchers.IO) { providerNameLookup(uri) }
            if (provider != null) providerNames[windowKey] = provider else providerNames.remove(windowKey)
            windowLocks.computeIfAbsent(windowKey) { Mutex() }.withLock {
                val existing = sessions.peek(windowKey)
                // One id per file, whatever happens to the open: the same identity gives the same ledger, place note and journal (a failed open included).
                // A document that Find file moved to this address keeps ITS id (the registry knows it): the address alone would give a new document and strand
                // the unsaved changes or the unfinished save of the moved one (the reviewer's MAJ-1; also D-17's Find file).
                val pickedId = documentId ?: withContext(Dispatchers.IO) { registry.idFor(uri.toString()) }
                // the folder of a document that is being opened is not a folder that nothing names (the sweep and Home's recovered entries leave it alone until the open ends)
                openingIds += pickedId
                kotlin.coroutines.coroutineContext[Job]?.invokeOnCompletion { openingIds -= pickedId }
                if (refused) {
                    val id = pickedId
                    if (existing != null && existing.id == id && existing.state.value.isLive()) return@withLock
                    closeExisting(windowKey, existing)
                    val session = sessions.getOrCreate(windowKey) { DocumentSession(id, engine, appScope, placeNotes, restorePlace = { placeMayBeRestored(windowKey) }, edits = editLedgers.forDocument(id)) }
                    flowOf(windowKey).value = session
                    session.markFailed(CannotOpenReason.NoAccess)
                    openSettledFlow(windowKey).value = true // nothing more to wait for: the restore of a place never blocks on a refused address
                    return@withLock
                }
                // the sweep of the folders that nothing names, once at start-up before the first open (WO-11, rule 4)
                home.sweepAtStart()
                // an open that reaches a retired document's folder (a clearing that was cut) clears it first and starts fresh (cycle 41)
                home.clearRetiredFolderForOpen(pickedId)
                val address = uri.toString()
                lastDocuments.save(windowKey, address, fromHome = openedFromHome) // "from Home" too, so a restored document is still opened from Home; so the same document comes back after Android closed the app (restoreDocument)
                val pickedLedger = editLedgers.forDocument(pickedId)

                // The ledger has entries or marks but its working copy is missing (or was never recorded): the picked file is the wrong base for them. No new
                // working copy is made and none recorded (a new copy would make the next open replay every entry onto a file that already holds the saved
                // ones); the document reads the picked file, unreplayed and read-only, until WO-11's D-03 resolves it. Nothing is swept, nothing is saved.
                val copyMissing = withContext(Dispatchers.IO) {
                    // also: the registry names a copy that is gone while the ledger has entries (a new seq-0 copy would be recorded under them)
                    val registryCopyGone = registry.entry(pickedId)?.workingCopy?.let { !File(it).isFile } == true
                    try { pickedLedger.workingCopyIsMissing(registryCopyGone) } catch (_: NotImplementedYet) { false }
                }
                if (copyMissing) {
                    if (existing != null && existing.id == pickedId && existing.state.value.isLive()) return@withLock
                    closeExisting(windowKey, existing)
                    val session = sessions.getOrCreate(windowKey) { DocumentSession(pickedId, engine, appScope, placeNotes, restorePlace = { placeMayBeRestored(windowKey) }, edits = pickedLedger) }
                    // The document keeps its save handling (cycle 31): Save, Later and Restore are off because it is read-only, but a save that was left
                    // unfinished is still checked (step 4, read-only: nothing is marked, swapped or deleted) and shown (the status line, D-17's read-only form).
                    val saver = makeSaver(pickedId, DocumentDirs.of(appRoot, pickedId), session, address)
                    savers[windowKey] = saver
                    recoveries.remove(windowKey)
                    session.reloadHook = JournalReplay(engine)
                    readFormsWhenOpen(windowKey) // the forms of the new document are read as soon as it is open (F-50)
                    openSettledFlow(windowKey).value = false
                    flowOf(windowKey).value = session
                    home.watch(session, address) // Home's recent list follows this session
                    withContext(Dispatchers.IO) { if (saver.hasLeftoverJournal()) saver.recoverAtStart(readOnly = true) }
                    session.open(UriFdProvider(contentResolver, uri), password = null, replayJournal = false, hint = hint)
                    withContext(Dispatchers.IO) { saver.refreshPending() } // now the session is read-only: the status line and D-17 look at the journal again
                    withContext(Dispatchers.IO) { showD17IfUnfinished(windowKey, saver) } // opening a file with an unfinished save shows D-17 (S-01)
                    openSettledFlow(windowKey).value = true
                    return@withLock
                }

                val ledgerRecord = withContext(Dispatchers.IO) { try { pickedLedger.openRecord() } catch (_: NotImplementedYet) { null } }
                // the ledger's working copy is the one that counts: the opener takes it as the existing copy while it is readable (never a new seq-0 copy under the edits)
                val ledgerCopy = withContext(Dispatchers.IO) { try { pickedLedger.workingCopy() } catch (_: NotImplementedYet) { null } }
                // Android closed the app and the document comes back: a file that came through "Open with" or share still has only its temporary grant
                val isArrival = arrival || (restoring && withContext(Dispatchers.IO) { registry.entry(pickedId)?.arrival == true })
                if (restoring) openedFromAnotherAppWindows[windowKey] = isArrival && !openedFromHome // a restored document goes back where the file came from
                // The copy of a file to this phone reports its size progress (WO-7's copy card: "Copying to this phone"): to the window, so the card shows while there is
                // no session yet, and to the session when there already is one (a reload). A Cancel stops the copy at its next block (the partial copy goes).
                val opening = kotlin.coroutines.coroutineContext[Job]
                val outcome = try {
                    withContext(Dispatchers.IO) {
                        opener.open(address, isArrival, ledgerRecord, ledgerCopy, id = pickedId, picked = picked, onCopyProgress = { done, total ->
                            opening?.ensureActive()
                            copyObserver(done, total) // a test seam: slows the copy so a real touch can cancel it
                            copyProgressFlow(windowKey).value = CopyProgress(done, total)
                            sessions.peek(windowKey)?.takeIf { it.id == pickedId }?.reportCopyProgress(done, total)
                        }) { hasUnsavedWork(it) }
                    }
                } finally {
                    copyProgressFlow(windowKey).value = null
                }
                if (outcome is OpenOutcome.Failed) {
                    val id = pickedId
                    closeExisting(windowKey, existing)
                    val session = sessions.getOrCreate(windowKey) { DocumentSession(id, engine, appScope, placeNotes, restorePlace = { placeMayBeRestored(windowKey) }, edits = editLedgers.forDocument(id)) }
                    flowOf(windowKey).value = session
                    home.watch(session, address)
                    session.markFailed(outcome.reason)
                    return@withLock
                }
                outcome as OpenOutcome.Ready
                val id = outcome.entry.id
                if (existing != null && existing.id == id && existing.state.value.isLive() && !outcome.reloaded) return@withLock
                closeExisting(windowKey, existing)
                val ledger = editLedgers.forDocument(id)
                val session = sessions.getOrCreate(windowKey) { DocumentSession(id, engine, appScope, placeNotes, restorePlace = { placeMayBeRestored(windowKey) }, edits = ledger) }
                // The journal's edits are put back into every document the engine opens for this session: after a restart of the engine, and when the
                // document is opened again in a new app process.
                session.reloadHook = JournalReplay(engine)
                val saver = makeSaver(id, outcome.dirs, session, address)
                savers[windowKey] = saver
                recoveries.remove(windowKey) // the screens of the document before this one are gone with it
                readFormsWhenOpen(windowKey) // the forms of the new document are read as soon as it is open (F-50)
                openSettledFlow(windowKey).value = false
                flowOf(windowKey).value = session
                home.watch(session, address)
                withContext(Dispatchers.IO) {
                    if (outcome.reloaded) resetRecord(ledger, outcome.entry)
                    // step 4 first: a leftover journal is checked before the document opens (and before D-03)
                    if (saver.hasLeftoverJournal()) saver.recoverAtStart()
                    val plan = try {
                        saver.prepareOpen()
                    } catch (e: java.io.IOException) {
                        // the working copy could not be written into the edit ledger: nothing may use it
                        FailureLog.warn(TAG, "The working copy could not be recorded in the edit ledger", e)
                        session.markFailed(CannotOpenReason.Unknown)
                        return@withContext
                    }
                    if (plan == null) {
                        session.markFailed(CannotOpenReason.NotFound)
                    } else if (plan.file == null) {
                        // the ledger changed under us between the check above and now: the same read-only open on the picked file, nothing recorded
                        session.open(UriFdProvider(contentResolver, uri), password = null, replayJournal = false, hint = hint)
                    } else {
                        // Replay at open is opt-in (technical-approach section 4, cycle 23; WO-11): only the return from recent apps after Android closed the app replays silently. A FRESH open
                        // holds the entries for D-03's question, read-only until it is answered; **never for a pending save** (D-17 is shown for that, and its entries replay as before).
                        val askBeforeReplay = !restoring && !saver.hasLeftoverJournal()
                        // a save that was cut between its mark and its swap is finished first: what it put into the file is never asked about (a restart finishes it after the open, below)
                        val from = if (askBeforeReplay) saver.adoptBeforeOpen(plan) else plan
                        val result = session.open(FileSource(from.file!!), password = null, replayJournal = true, askBeforeReplay = askBeforeReplay, hint = hint)
                        // What follows a successful open: the session learns where the working copy is, and the save logic finishes the open (an interrupted swap, leftovers).
                        suspend fun afterOpen() {
                            session.attachWorkingCopy(from.file!!)
                            saver.finishOpen(from)
                            showD03IfAsked(windowKey, session, saver)
                            startAutoSave(windowKey, saver, session)
                        }
                        if (result is OpenResult.Opened) {
                            afterOpen()
                        } else if (result is OpenResult.NeedsPassword) {
                            // The file asks for its password: it opens when the person has answered, and the same steps follow then (without them a protected file would
                            // have no working copy in its session and nothing could be saved). Not under the window's lock: the question can wait for ever, and Cancel needs it.
                            launchForWindow(windowKey) {
                                settleAfterPasswordQuestion(windowKey, session) {
                                    afterOpen()
                                    saver.refreshPending()
                                }
                            }
                        }
                    }
                    saver.refreshPending()
                    showD17IfUnfinished(windowKey, saver)
                    // a file that still asks for its password is not open yet: the waiter above settles it when it is
                    if (session.state.value !is SessionState.NeedsPassword) openSettledFlow(windowKey).value = true
                }
            }
        }
        openJobs[windowKey] = job
        job.invokeOnCompletion { arriving(windowKey).finish(arrivingToken) } // clears the flag only if no later open has begun
        return job
    }

    /**
     * What ends the open of a file that asked for its password: waits until [session] is open, failed or closed, runs [afterOpen] if it opened, and says the window's
     * open has settled.
     *
     * The person may have gone elsewhere meanwhile: another file opened in this window closed [session] (which wakes this with Closed). Then the window's flag belongs
     * to the new open, and this must change nothing: the new document's place would be restored before its save status line is known (the reviewer's NIT-2).
     */
    internal suspend fun settleAfterPasswordQuestion(windowKey: String, session: DocumentSession, afterOpen: suspend () -> Unit) {
        val last = session.state.first { it is SessionState.Open || it is SessionState.Failed || it is SessionState.Closed }
        if (sessions.peek(windowKey) !== session) return
        if (last is SessionState.Open) afterOpen()
        openSettledFlow(windowKey).value = true
    }

    /**
     * D-03 "Recover changes" (WO-11): a fresh open that is holding unsaved changes for the answer shows the question at once, in its Restore form, or in its changed form (Restore as a copy
     * only) when the user's file changed elsewhere since the draft was made or the app cannot tell.
     */
    private suspend fun showD03IfAsked(windowKey: String, session: DocumentSession, saver: DocumentSaver) {
        if (!session.awaitingAnswer.value) return
        val changed = saver.draftFileState() != DraftFile.Unchanged
        val made = withContext(Dispatchers.IO) { (editLedgers as? FileEditLedgers)?.lastChangeMillis(session.id) ?: 0L }
        recoveryOf(windowKey)?.onRecoverAsked(session.unreplayedCount.value, made, changed)
    }

    // ---- Save automatically (F-70, WO-11) ----

    private val autoSavers = ConcurrentHashMap<String, AutoSaver>()

    /** The automatic save of the window's document: it saves a few seconds after the last change, when `save_automatically` is on (off by default). */
    private fun startAutoSave(windowKey: String, saver: DocumentSaver, session: DocumentSession) {
        autoSavers.remove(windowKey)?.stop()
        autoSavers[windowKey] = AutoSaver(saver, session, appScope, enabled = { home.prefs.saveAutomatically }, onOutcome = { outcome ->
            // what an automatic save ended in: the status line already says it ("Not saved: reason", Low storage); nothing is shown as a dialog and nothing is retried by a timer
            if (outcome != com.tworabbitssoftware.foldmark.data.save.SaveOutcome.Saved) Log.i(TAG, "An automatic save ended in $outcome")
        })
    }

    /**
     * Whether the document of [windowKey] starts at its remembered place (F-16, S-06 "Remember reading position"): always after the app was killed and the window is being restored (nothing is lost
     * to a kill), and otherwise only while the setting is on.
     */
    internal fun placeMayBeRestored(windowKey: String): Boolean = isRestoring(windowKey) || home.prefs.rememberPosition

    /** The documents whose "Default zoom for new documents" was applied (once each, so a turn of the phone never changes a zoom the person chose). */
    internal val defaultZoomApplied: MutableSet<DocumentSession> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())

    /** A test seam: how long the default zoom waits before it is applied (0 in the app). */
    @Volatile internal var defaultZoomDelayMillis: Long = 0L

    /** The user is leaving the document, or the app goes to the background: the automatic save runs once now, when it is on (it waits for one that is already running). */
    suspend fun saveAutomaticallyWhenLeaving(windowKey: String) {
        autoSavers[windowKey]?.saveWhenLeaving()
    }

    /**
     * A document is being CLOSED (Back, Cancel, a failed open): **its automatic save is stopped first**, so no attempt can start on the session that is about to close, then the automatic save
     * runs once for leaving (it waits for one that is running), then the caller closes the session (the reviewer's F-6). [closeStepHook] says the order to a test.
     */
    private suspend fun saveAutomaticallyWhenClosing(windowKey: String) {
        val auto = autoSavers.remove(windowKey) ?: return
        closeStepHook("stop-autosaver")
        auto.stop()
        closeStepHook("save-when-leaving")
        auto.saveWhenLeaving()
    }

    /** A test seam: called with "stop-autosaver", "save-when-leaving" and "close-session" as a document is closed, in the order they happen. */
    @Volatile var closeStepHook: (String) -> Unit = {}

    /** The save logic of one document: the same wiring for a document that opens normally and for one that opens read-only. */
    private fun makeSaver(id: DocumentId, dirs: DocumentDirs, session: DocumentSession, address: String): DocumentSaver =
        DocumentSaver(
            id, dirs, session, SaveEnv(targetIo, freeSpace, saveObserver, patience = patience), registry.workingCopyStore(id),
            address = { registry.entry(id)?.address ?: address },
            registryRecord = { registry.entry(id)?.openRecord },
            readOnlyOrigin = { registry.entry(id)?.arrival == true },
        )

    /**
     * "Find file" (D-17; Home's goes through here for a document with unfinished work): the user found the file again. The document keeps its identity, its
     * working copy and its journal; the address changes **in the pending save too** (Finish saving, Restore, the checks and Remove all use the new place),
     * and the state is looked at again. False when nothing changed: not a `content://` address, nothing to relocate, the new place cannot be read, or the move
     * was refused (see [relocateChecked], which says which). Runs off the main thread.
     */
    suspend fun relocate(windowKey: String, uri: Uri): Boolean = relocateChecked(windowKey, uri) == RelocateOutcome.Moved

    /**
     * [relocate] that says why nothing moved. **One document per file** (cycle 38, F-03): if the new place already has another document, then **before anything
     * is written**:
     * - that document has unsaved changes, a pending save or a save note that cannot be read (anything that makes Home show it as unfinished): the move is
     *   [RelocateOutcome.Refused], nothing moves, and both documents stay as they were;
     * - it is clean: the move goes ahead and that document is retired afterwards (its Home entry and its registry entry, through the ordinary clean
     *   removal; **its grant stays**, as the moved document uses the same address, cycle 40), so the moved document alone has the file. The file's own document is
     *   asked about even when its registry entry is lost (a ledger that holds edits counts), and every document moved there is looked at, not only the first.
     */
    suspend fun relocateChecked(
        windowKey: String,
        uri: Uri,
        /** The new place is a copy that was just saved (F-71): only the address moves here, and "from another app" stays until the document has taken the copy over ([moveToCopy]). */
        forCopy: Boolean = false,
    ): RelocateOutcome {
        if (!isAllowedOpenScheme(uri.scheme)) return RelocateOutcome.NotMoved
        val id = sessions.peek(windowKey)?.id ?: return RelocateOutcome.NotMoved
        val saver = savers[windowKey] ?: return RelocateOutcome.NotMoved
        val entry = withContext(Dispatchers.IO) { registry.entry(id) } ?: return RelocateOutcome.NotMoved
        val others = withContext(Dispatchers.IO) { registry.documentsFor(uri.toString()).filter { it != id } }
        if (withContext(Dispatchers.IO) { findFileBlocker(id, uri.toString()) } != null) return RelocateOutcome.Refused
        if (!saver.relocate(uri.toString())) return RelocateOutcome.NotMoved
        relocateHook() // a test seam: a kill between the journal's write and the registry's
        try {
            withContext(Dispatchers.IO) { registry.put(entry.copy(address = uri.toString(), arrival = forCopy && entry.arrival)) }
        } catch (e: java.io.IOException) {
            // The registry could not be written (a full disk): the pending save goes back to its old address, so the two never disagree.
            FailureLog.warn(TAG, "Find file: the registry could not be written; the old address is kept", e)
            saver.relocate(entry.address, mustBeReadable = false)
            return RelocateOutcome.NotMoved
        }
        // the moved document has the file now: a clean one that had it is retired. Its grant is NOT let go: it can be this very address (the same text), which the
        // moved document uses now (cycle 40), so nothing has to be taken again and a kill between the retirement and the end cannot leave the document without access
        for (other in others) home.retireClean(other, keepGrantOf = uri.toString(), giveBookmarksTo = if (forCopy) null else id) // F-21: Find file hands the bookmarks on; a copy over another file does not
        afterRetireHook() // a test seam: a kill right after the retirement
        // the access to the new place is the picker's to take; if it is not held (a provider that gives none), say so: the file still works for this run
        // a file of Downloads that Foldmark made needs no grant: it is the app's own
        if (!DownloadsStore.isDownloadsAddress(uri.toString()) && !withContext(Dispatchers.IO) { home.persisted.take(uri.toString()) }) Log.w(TAG, "Find file: the new place has no lasting access (the provider gave none)")
        return RelocateOutcome.Moved
    }

    /**
     * Would moving [movingId] onto [newAddress] be refused? The other document of that file that has unfinished work, or null. Home asks before it takes access
     * to a picked file or opens anything, so a refusal changes nothing at all.
     */
    fun findFileBlocker(movingId: DocumentId, newAddress: String): DocumentId? {
        // The file's OWN document is asked about directly too (cycle 40, the reviewer's NIT-2): its ledger can hold edits while its registry entry is lost, and the
        // registry's list would not name it. Every document moved there is asked about as well, not only the first.
        val own = registry.ownIdFor(newAddress)
        return (registry.documentsFor(newAddress) + own).distinct().firstOrNull { it != movingId && home.isUnfinished(it) }
    }

    /** A test seam: called with the bytes copied so far and the file's size, on the copy's thread, while a working copy is made (a test slows the copy down with it). */
    @Volatile var copyObserver: (Long, Long) -> Unit = { _, _ -> }

    /** A test seam: called between `relocate`'s two writes (the pending save's journal, then the registry entry). */
    @Volatile var relocateHook: () -> Unit = {}

    /** A test seam: called in `relocate` right after the clean documents of the file were retired (a kill here must leave the moved document its access). */
    @Volatile var afterRetireHook: () -> Unit = {}

    /**
     * Opening a file whose save did not finish shows D-17 at once (S-01, F-70): a leftover journal, a note that cannot be read ("can't tell"), or a save that is
     * pending for a file that is gone ("Not available" form). Nothing is shown for a clean file.
     */
    private suspend fun showD17IfUnfinished(windowKey: String, saver: DocumentSaver) {
        val unfinished = try {
            saver.inspectPending() != null || saver.journalUnreadable()
        } catch (_: Exception) {
            false
        }
        if (unfinished) recoveryOf(windowKey)?.onResolve()
    }

    private suspend fun closeExisting(windowKey: String, existing: DocumentSession?) {
        existing?.let {
            autoSavers.remove(windowKey)?.stop() // first: no automatic save can start on a session that is closing
            closeStepHook("close-session")
            it.close()
            sessions.release(windowKey)
            savers.remove(windowKey)
            recoveries.remove(windowKey)?.let { _ -> pickerRequests(windowKey).cancelAll() }
        }
        // The picture cache belongs to the document that was shown; it is released with the session (caches live on the main thread).
        withContext(Dispatchers.Main) {
            selections.remove(windowKey)?.let { (controller, scope) ->
                controller.clear()
                scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            }
            searches.remove(windowKey)?.let { (controller, scope) ->
                controller.close()
                scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            }
            annotates.remove(windowKey)?.done() // annotate mode ends with the document, and the tool goes back to Select
            formsByWindow.remove(windowKey)?.scope?.coroutineContext?.get(kotlinx.coroutines.Job)?.cancel()
            viewerStates.release(windowKey)
        }
    }

    /** Edits or a pending save in the document: then a changed file is not reloaded. The stub ledger cannot say, so it counts as "yes" (the safe answer). */
    private fun hasUnsavedWork(id: DocumentId): Boolean {
        if (com.tworabbitssoftware.foldmark.data.save.SaveStore(DocumentDirs.of(appRoot, id)).mayBePending()) return true
        return try {
            editLedgers.forDocument(id).unsavedCount.value > 0
        } catch (_: NotImplementedYet) {
            true
        }
    }

    /**
     * After a reload from a changed file nothing was unsaved: the ledger's open-time record becomes the new file's, so the next Save shows no false D-07, and the
     * ledger's working copy becomes the new copy (the ledger's address is the one that counts: the old copy is the old file's).
     */
    private suspend fun resetRecord(ledger: EditLedger, entry: RegistryEntry) {
        val record = entry.openRecord ?: return
        val copy = entry.workingCopy ?: return
        try {
            ledger.discardUpTo(ledger.lastSeq.value, record)
            ledger.commitSwap(File(copy), 0, promoteSaved = false)
        } catch (_: NotImplementedYet) {
            // no ledger (the stub)
        }
    }

    /**
     * Reopens the document [windowKey] had open before Android closed the app, if it had one: called when the Activity comes back with saved state and the
     * window has no session. The place comes back from the place note, and the highlights from the journal, without a question. Does nothing when no
     * address was kept.
     */
    fun restoreDocument(windowKey: String) {
        val address = lastDocuments.load(windowKey) ?: return
        if (sessions.peek(windowKey) != null) return
        Log.i(TAG, "Restoring the document of window $windowKey after the app was closed")
        openDocument(windowKey, address.toUri(), restoring = true, openedFromHome = lastDocuments.loadFromHome(windowKey))
    }

    // ---------------------------------------------------------------- what the opening dialogs ask (D-01, D-04, loading)

    private val openedFromHomeWindows = ConcurrentHashMap<String, Boolean>()
    private val restoringWindows: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val displayNames = ConcurrentHashMap<String, String>()
    private val providerNames = ConcurrentHashMap<String, String>()
    private val openJobs = ConcurrentHashMap<String, Job>()
    private val arrivingOpens = ConcurrentHashMap<String, ArrivingOpens>()
    private fun arriving(windowKey: String) = arrivingOpens.getOrPut(windowKey) { ArrivingOpens() }

    /**
     * True while a file that did not come from Home ("Open with", share, the return after Android closed the app) is on its way to the window. Until its document is there the window shows "Opening…", never Home: Home
     * flashed up for a moment (about 0.1 s measured with "Open with"), a light screen on the way to a Night page.
     */
    fun arrivingOf(windowKey: String): StateFlow<Boolean> = arriving(windowKey).arriving
    private val openedFromAnotherAppWindows = ConcurrentHashMap<String, Boolean>()
    private val copyProgressFlows = ConcurrentHashMap<String, MutableStateFlow<CopyProgress?>>()

    private fun copyProgressFlow(windowKey: String) = copyProgressFlows.getOrPut(windowKey) { MutableStateFlow(null) }

    /**
     * The size progress of the copy of the window's file while it is made (null when none is): what Home's "Opening" card shows before there is a session, as WO-7's
     * card does for one (`DocumentSession.copyProgress`).
     */
    fun copyProgressOf(windowKey: String): StateFlow<CopyProgress?> = copyProgressFlow(windowKey)

    /**
     * True when the window's file came from another app ("Open with", Share) and was not opened from Home: Back then goes back to that app, not to Home (04 S-02
     * "Leaves"). Decided by how THIS open started, not by the file's history (the architect's MIN-1).
     */
    fun isOpenedFromAnotherApp(windowKey: String): Boolean = openedFromAnotherAppWindows[windowKey] == true && !isOpenedFromHome(windowKey)

    /** True when the file in [windowKey] was opened from Home: D-04 then offers Pick another file as its main action. */
    fun isOpenedFromHome(windowKey: String): Boolean = openedFromHomeWindows[windowKey] == true

    /** True when the window's document is being reopened after Android closed the app: D-01 then asks in its restore form. */
    fun isRestoring(windowKey: String): Boolean = windowKey in restoringWindows

    /** The name of the window's file, for the dialogs. */
    fun displayName(windowKey: String): String = displayNames[windowKey] ?: ""

    /** How the file's name is looked up (a provider query that can take seconds). It runs off the main thread; a test replaces it with a slow one to prove that. */
    @Volatile var nameLookup: (Uri) -> String = { displayNameOf(it) }

    /** How the file's MIME type is looked up (a provider query): off the main thread; a test replaces it to make the provider say what a real one would (a type, a generic type, none). */
    @Volatile var typeLookup: (Uri) -> String? = { mimeTypeOf(it) }

    private fun mimeTypeOf(uri: Uri): String? = try {
        contentResolver.getType(uri)
    } catch (_: Exception) {
        null
    }

    /** The name of the window's file provider (Drive, Files...), or null when it is not known: the copy card names it ("Copying from Drive", 04 "Loading", cycle 44). */
    fun providerName(windowKey: String): String? = providerNames[windowKey]

    /** How the provider's name is looked up; a test replaces it. */
    @Volatile var providerNameLookup: (Uri) -> String? = { providerNameOf(it) }

    /** Puts the real lookups back (a test replaced them). */
    fun resetNameLookup() {
        nameLookup = { displayNameOf(it) }
        typeLookup = { mimeTypeOf(it) }
        providerNameLookup = { providerNameOf(it) }
    }

    /**
     * The label the provider's own app gave it. A provider with no label of its own would show the app's name here, which is no name for a provider (nor the one
     * of Foldmark's own), so it counts as unknown; so does a provider this app cannot see (package visibility).
     */
    internal fun providerNameOf(uri: Uri): String? = try {
        val info = uri.authority?.let { packageManager.resolveContentProvider(it, 0) }
        if (info == null || (info.labelRes == 0 && info.nonLocalizedLabel == null)) null else info.loadLabel(packageManager).toString().trim().takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        null
    }

    private fun displayNameOf(uri: Uri): String = try {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (_: Exception) {
        null
    } ?: uri.lastPathSegment ?: ""

    /**
     * Closes the window's document and goes home (S-02 Back, S-01 "Gets here"; D-01's Cancel, D-04's Close, Cancel while opening). ONE function with both halves
     * (the WO-7 merge note): the place is kept (`saveNote`, and Home's page with it), the session, its save logic, its recovery screens and its waiting pickers go
     * (`closeExisting`), the address is forgotten (`lastDocuments.clear`), and what is unfinished (unsaved changes, a pending save, a draft) stays exactly as it was:
     * the journal and the place note are kept, and Home shows the file with its marker. Works while a file is still opening too. Returns the job so a caller can wait.
     */
    fun closeDocument(windowKey: String): Job {
        return launchForWindow(windowKey) {
            windowLocks.computeIfAbsent(windowKey) { Mutex() }.withLock {
                val existing = sessions.peek(windowKey)
                if (existing != null) saveNote(windowKey) // the place is kept (and Home's page with it) before the session goes
                if (existing != null) saveAutomaticallyWhenClosing(windowKey) // Save automatically: stopped, then once when leaving (a no-op when it is off), then the session closes
                // the session, its save handling (saver, recovery screens, waiting pickers) and the picture cache all go
                closeExisting(windowKey, existing)
                lastDocuments.clear(windowKey) // the address is forgotten: the next start opens Home, not this document
                restoringWindows -= windowKey
                flowOf(windowKey).value = null
            }
        }
    }

    /** Cancel while a file is opening: the opening is stopped, then the document is closed. */
    fun cancelOpening(windowKey: String) {
        openJobs[windowKey]?.cancel()
        closeDocument(windowKey)
    }

    private fun SessionState.isLive() = this is SessionState.Open || this is SessionState.Opening ||
        this is SessionState.Reloading || this is SessionState.NeedsPassword

    // The place note is written off the main thread, in the order it was asked for.
    private val noteWrites = Channel<() -> Unit>(Channel.UNLIMITED)


    private fun startNoteWriter() {
        CoroutineScope(SupervisorJob() + Dispatchers.IO + lastLineOfDefence).launch {
            for (write in noteWrites) {
                try {
                    write()
                } catch (e: Exception) {
                    FailureLog.warn(TAG, "The place note could not be written", e)
                }
            }
        }
    }

    /** Writes the small place note of [windowKey]'s document: the place is read now, the file is written on the IO thread, in order. */
    fun saveNote(windowKey: String) {
        val session = sessions.peek(windowKey) ?: return
        val place = session.place.value
        noteWrites.trySend {
            placeNotes.save(session.id, place)
            home.progress(session.id, place.page) // F-16: Home shows "page 4 of 12"
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The picture cache is dropped when the app goes to the background (technical-approach section 4).
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            viewerStates.trimAll()
            // the engine process has no screen, so the system does not send it this level: the app tells it (it empties MuPDF's store; WO-9 round 2, MIN-3)
            engineInstance?.trimMemory()
        }
    }

    private companion object {
        const val TAG = "FoldmarkApp"

        /** A file the picker made for a request has a modified time not older than the request, give or take the provider's clock. */
        const val LATE_FILE_SLACK_MILLIS = 5_000L
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import android.graphics.Bitmap
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.DocumentKind
import com.tworabbitssoftware.foldmark.core.model.EditJournalEntry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.FlowPlace
import com.tworabbitssoftware.foldmark.core.model.FlowPosition
import com.tworabbitssoftware.foldmark.core.model.FileFormats
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormInfo
import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.core.model.LayoutSpec
import com.tworabbitssoftware.foldmark.core.model.isUndoable
import com.tworabbitssoftware.foldmark.core.model.opposite
import com.tworabbitssoftware.foldmark.core.model.withCreationTime
import com.tworabbitssoftware.foldmark.core.model.pages
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.core.model.SearchOptions
import com.tworabbitssoftware.foldmark.engine.api.AnnotationNotFoundException
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenException
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineDiedException
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.OutlineList
import com.tworabbitssoftware.foldmark.engine.api.PageLink
import com.tworabbitssoftware.foldmark.engine.api.PageSearch
import com.tworabbitssoftware.foldmark.engine.api.PageText
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextPoint
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TextSelection
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** What the viewer shows for the document (technical-approach section 4). */
sealed interface SessionState {
    data object Closed : SessionState
    data object Opening : SessionState

    /** The file needs a password. [wrong] is true when one was given and refused. */
    data class NeedsPassword(val wrong: Boolean) : SessionState

    data class Open(val pageCount: Int) : SessionState

    /** The engine process stopped; the session is starting a new one and reopening the same file. The user sees "Reloading document". */
    data class Reloading(val pageCount: Int) : SessionState

    /** The document could not be opened or reopened. [reason] is the one D-04 shows; for [CannotOpenReason.NotSupported], [typeName] is the type the app was told it was ("EPUB"), or null for the general text. */
    data class Failed(val reason: CannotOpenReason, val typeName: String? = null) : SessionState
}

/**
 * What [DocumentSession.writeNewVersion] returns: the engine's [write] result, and the [coveredSeq] the written file holds: **every journal entry up to
 * and including this seq is in the file, and none after it** (the snapshot and the seq are taken together under the session's reload lock).
 * `data/save` uses this seq for both [EditLedger.markSavedNotSwapped] and [DocumentSession.swapBase], for a manual and an automatic save alike.
 * 0 means the journal was empty.
 */
data class WrittenVersion(val write: WriteResult, val coveredSeq: Long)

/** The size progress of the copy of a file to this phone ([DocumentSession.copyProgress]). */
data class CopyProgress(val doneBytes: Long, val totalBytes: Long)

/** Thrown by [DocumentSession.applyEdit] and [DocumentSession.writeNewVersion] while the document is [DocumentSession.readOnly]. A typed error, so a caller can tell it from a failure. */
open class DocumentReadOnlyException(message: String = "The document is read-only: earlier unsaved changes could not be put into this file") : IllegalStateException(message)

/** Why a document is read-only (see [DocumentSession.readOnlyReason]). */
enum class ReadOnlyReason { None, HeldBack, Format }

/** Thrown for every edit and every save of a file that is not a PDF (F-98): they are read only, whatever the journal says. A [DocumentReadOnlyException], so every caller that handles the journal's read-only state handles it. */
class FormatReadOnlyException(val format: DocumentFormat) : DocumentReadOnlyException("A $format file is read-only: Foldmark does not edit or save this type of file")

/** The width in pixels of the picture drawn as a picture opens: the page list's preview width, so the viewer can use that picture as the first page's preview. */
const val OPENING_PICTURE_WIDTH_PX = 160

/** The picture drawn as a picture opened: [bitmap] was drawn for [request] (the page list's preview request of page 1). */
class OpeningPicture(val request: TileRequest, val bitmap: Bitmap)

/**
 * The edit layer's turn inside a reload or a swap: see [DocumentSession.reloadHook]. It gets the handle of the document the engine just opened and the
 * [entries] to put back into it (the journal entries after the base mark, read by the session; reading them moves no mark): whatever lived only in the
 * old engine process. Throwing makes a reload end [SessionState.Failed]; in a swap it makes the swap fail and change nothing.
 */
fun interface ReloadHook {
    suspend fun onReloaded(handle: DocumentHandle, entries: List<EditJournalEntry>)

    /**
     * The session hands its [AnnotationObjects] (this run's map from the id of an annotation the app made to its object number) to the hook when the hook is set, so a replay names the
     * objects the way the live run does (cycle 55, round 3). A hook that does not apply annotation operations ignores it.
     */
    fun bind(objects: AnnotationObjects) {}
}

/**
 * The process-level document session: one per window (technical-approach sections 4 and 6).
 *
 * It lives in the app process, so it survives the Activity being rebuilt (fold, rotate, resize). It holds
 * - the handle of its document in the engine and what is needed to reopen the document (the file source and the password, in memory only),
 * - the place (page, centre, zoom),
 * - the engine-restart handling: when the engine process dies the state becomes [SessionState.Reloading], the same
 *   file is reopened in a new engine process (with a new handle), and the place is untouched, so the reader comes back to the same page.
 *
 * **No failure may close the app.** Every engine failure becomes a state: [SessionState.Failed], or [SessionState.Reloading] while the
 * session recovers. `open` never leaves the state at [SessionState.Opening].
 *
 * **Sessions do not fight over the engine.** Opening and closing take one lock per session, and the reload takes another; `close` sets a flag
 * that a running reload checks before and after it asks the engine, so a session that was closed never turns back into an open one.
 *
 * Threading: every public function may be called from any coroutine. The engine serialises its own calls.
 *
 * @param scope a process-level scope (it must outlive the Activity), normally with a SupervisorJob. Reloads run in it, not in the caller's coroutine.
 */
class DocumentSession(
    /** The stable name of the document. It never changes for this session. */
    val id: DocumentId,
    private val engine: PdfEngine,
    private val scope: CoroutineScope,
    private val notes: PlaceNoteStore? = null,
    private val retryDelayMillis: Long = RETRY_DELAY_MILLIS,
    /** The edit journal as the session sees it (WO-3 builds the real one; until then every call of the stub throws NotImplementedYet). */
    val edits: EditLedger = EditLedger.NotBuiltYet,
    /**
     * Whether a document starts at the place the small note remembers (F-16, S-06 "Remember reading position"), asked each time a document opens. The note is written either way: after the app was killed the
     * place is put back whatever this says (the app answers true then), so only a document opened again from Home starts at its first page when the setting is off.
     */
    private val restorePlace: () -> Boolean = { true },
) {
    private val _state = MutableStateFlow<SessionState>(SessionState.Closed)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _kind = MutableStateFlow(DocumentKind.Pdf)

    /** What the pages of the open document are like (WO-27, F-98): a PDF, a flowing document (laid out for the window) or a fixed one. A PDF until a document opens. */
    val kind: StateFlow<DocumentKind> = _kind.asStateFlow()

    private val _format = MutableStateFlow(DocumentFormat.Pdf)

    /** The format of the open document (for Home's badge and D-04). */
    val format: StateFlow<DocumentFormat> = _format.asStateFlow()

    private val _layout = MutableStateFlow<LayoutSpec?>(null)

    /** How the open flowing document is laid out now; null for a PDF or a fixed document. [layOut] changes it. */
    val currentLayout: StateFlow<LayoutSpec?> = _layout.asStateFlow()

    /** What the next open of this document (a reload after the engine died, a swap) lays a flowing document out at: the layout of the last open or [layOut], or the one the caller asked for. */
    @Volatile private var wantedLayout: LayoutSpec? = null
    @Volatile private var hint: FormatHint = FormatHint.NONE

    /** What the app was told about the file when it was opened (the provider's type and the name), for the type Share sends ([FileFormats.shareTypeOf]). */
    val formatHint: FormatHint get() = hint
    private val layoutLock = Mutex()

    private val _place = MutableStateFlow(Place.START)

    /** Where the reader is. Written by the viewer as the reader scrolls; read back after the Activity is rebuilt or the engine restarts. */
    val place: StateFlow<Place> = _place.asStateFlow()

    private val _revision = MutableStateFlow(0)

    /**
     * Goes up whenever the pictures of the pages may have changed: on every successful [open] (a new document in this session) and on every
     * page-changing edit ([pagesChanged]). It does **not** go up on a [swapBase] after a save (the pictures are the same) or on a reload after an
     * engine restart (the same content is reopened). The picture cache keys its tiles by it, so tiles of an
     * older revision are never drawn.
     */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** The edit layer calls this after an edit that changes **every** page's look (a discard, a restore): all the old pictures are dropped. An edit of one page calls [pageChanged]. */
    fun pagesChanged() {
        _revision.value = _revision.value + 1
    }

    private val _pageRevisions = MutableStateFlow<Map<Int, Int>>(emptyMap())

    /**
     * **How many times each page changed since the document was opened** ([pageChanged]; a page that never changed is absent, which means 0). It starts empty on every [open] and every [pagesChanged]
     * is a new [revision], which is separate. The picture cache keys its tiles by the document's [revision] **and** the page's count here, so an edit of one page makes **that page** draw again and
     * leaves every other page's pictures (and the table of page sizes) alone; the page's old picture stays on screen until its new one is ready (no flash).
     */
    val pageRevisions: StateFlow<Map<Int, Int>> = _pageRevisions.asStateFlow()

    /** The edit layer calls this after an edit that changes how **one page** looks (a highlight, a stroke, an erase, an undo of them): only that page's pictures are made again. */
    fun pageChanged(page: Int) {
        _pageRevisions.update { it + (page to ((it[page] ?: 0) + 1)) }
    }

    private val _pageRevisionsDrawn = MutableStateFlow<Map<Int, Int>>(emptyMap())

    /**
     * **The newest [pageRevisions] count of each page whose new pictures the viewer has drawn** (every visible cell of it is new; [pageDrawn]). Ink waits on it to take its own copy of a fresh stroke
     * away exactly when the page's own picture shows the stroke, not after a fixed time (WO-20). A page the viewer is not drawing (scrolled far away) never appears here: whoever waits needs a time limit.
     */
    val pageRevisionsDrawn: StateFlow<Map<Int, Int>> = _pageRevisionsDrawn.asStateFlow()

    /** The viewer calls this when every visible picture of [page] is the one for [pageRevision] (the count in [pageRevisions] it drew). */
    fun pageDrawn(page: Int, pageRevision: Int) {
        _pageRevisionsDrawn.update { if ((it[page] ?: 0) >= pageRevision) it else it + (page to pageRevision) }
    }

    private val _wasRepaired = MutableStateFlow(false)

    /**
     * True when MuPDF had to repair the file to read it (damaged or cut off). Set on every successful open and again on every reload, from what the
     * engine said; false when nothing is open. Saving over such a file would damage it for other apps, so the save step turns Save into Save a copy
     * and the screen shows the repaired hint. (`OpenResult.Opened.wasRepaired` has no default, so this is never a guess.)
     */
    val wasRepaired: StateFlow<Boolean> = _wasRepaired.asStateFlow()

    private val _workingCopy = MutableStateFlow<File?>(null)

    /**
     * The path of this document's working copy (a file in the app's private files folder, never the user's file), or null until one exists.
     * `data/files` sets it with [attachWorkingCopy] when it has made the copy; `data/save` reads it. The session never opens or writes it.
     */
    val workingCopy: StateFlow<File?> = _workingCopy.asStateFlow()

    /** Records where the working copy is. Called by `data/files` (WO-2) when the copy is ready, and again if it is replaced. */
    fun attachWorkingCopy(file: File) {
        _workingCopy.value = file
    }

    private val _copyProgress = MutableStateFlow<CopyProgress?>(null)

    /**
     * How far the copy of the picked file to this phone has come, while the session is [SessionState.Opening] (a file that cannot be read in place is copied
     * first). Set by whoever copies (`data/files`, WO-2) with [reportCopyProgress]; the opening screen shows it. Null when there is no copy.
     */
    val copyProgress: StateFlow<CopyProgress?> = _copyProgress.asStateFlow()

    /** The copy has done [doneBytes] of [totalBytes]. Pass null when the copy is over. */
    fun reportCopyProgress(doneBytes: Long?, totalBytes: Long = 0L) {
        _copyProgress.value = if (doneBytes == null) null else CopyProgress(doneBytes.coerceAtLeast(0L), totalBytes.coerceAtLeast(0L))
    }

    private val saveLock = Any()
    private var savesRunning = 0 // every save, guarded by saveLock
    private var editLockingSaves = 0 // the saves that make editing wait (the manual ones), guarded by saveLock
    private val _saveInProgress = MutableStateFlow(false)
    private val _saveRunning = MutableStateFlow(false)

    /**
     * True while ANY save runs, an automatic one included: the whole save, the write, Match and the swap (cycle 25, WO-11). It is separate from [saveInProgress], which makes editing wait and is set by a
     * manual Save only. A Discard ([discardUnsaved]) waits for this one, so it never drops entries under a save that is writing them.
     */
    val saveRunning: StateFlow<Boolean> = _saveRunning.asStateFlow()

    /**
     * True from the tap on Save until the save is Saved or Failed ([runSave]), for a **manual Save only**. **Editing waits while it is true**: the edit tools do not change the
     * document in that time (the screen shows "Wait for the save to finish"). Edits made after the new version was written would exist only in the
     * old document and in the edit journal, and [swapBase] would replace the document under them, so the next save would write a version without them.
     * The annotate lane reads this flag and respects it; `data/save` is the only one that sets it. An **automatic** save does not set it (editing goes on;
     * the edits made meanwhile are replayed onto the new document by the [swapBase] that ends the save).
     */
    val saveInProgress: StateFlow<Boolean> = _saveInProgress.asStateFlow()

    /**
     * Runs [block], the whole save from the tap on Save until Saved or Failed (writeNewVersion, the copy to the user's file, the read-back, the
     * [swapBase]), and counts it as a save in progress for as long as it runs, also when it throws or is cancelled. Only `data/save` calls it.
     */
    suspend fun <T> runSave(locksEditing: Boolean = true, block: suspend () -> T): T {
        if (_fileReadOnly.value) throw FormatReadOnlyException(_format.value) // a file that is not a PDF is never saved, not even by an automatic save (F-98)
        drainPendingEdits() // the strokes the person saw drawn are in the document before the save reads it
        synchronized(saveLock) {
            savesRunning++
            if (locksEditing) editLockingSaves++
            _saveRunning.value = true
            _saveInProgress.value = editLockingSaves > 0
        }
        try {
            return block()
        } finally {
            synchronized(saveLock) {
                savesRunning--
                if (locksEditing) editLockingSaves--
                _saveRunning.value = savesRunning > 0
                _saveInProgress.value = editLockingSaves > 0
            }
        }
    }

    private val editDrains = java.util.concurrent.ConcurrentHashMap<Any, suspend () -> Unit>()

    /**
     * **For an edit tool that queues its edits** (ink: a stroke is handed to a queue the moment the finger lifts and applied a moment later): [drain] returns when every edit the tool has queued
     * so far is applied (journaled or failed). [undo], [redo] and every [runSave] call it first, so an Undo takes back the last thing the person drew and a Save has everything they saw drawn.
     * One drain per [owner] (a second registration replaces the first). It is not called while a Save that locks editing is already running (the queued edits wait for that save, so waiting for them
     * would never end), and it gives up after [DRAIN_LIMIT_MILLIS].
     */
    fun registerEditDrain(owner: Any, drain: suspend () -> Unit) {
        editDrains[owner] = drain
    }

    /** How many times an Undo, a Redo or a Save went on **without** a tool's queued edits because the tool did not finish in [drainLimitMillis] (a test, or a screen that wants to tell the person, reads it). */
    val drainsGivenUp: StateFlow<Int> get() = _drainsGivenUp.asStateFlow()
    private val _drainsGivenUp = MutableStateFlow(0)

    /** How long a drain may take before it is given up (a test makes it short). */
    @Volatile internal var drainLimitMillis: Long = DRAIN_LIMIT_MILLIS

    /** Waits for the queued edits of every registered tool (see [registerEditDrain]). **A tool that does not finish in time is given up on, and that is told** ([onDrainGivenUp], [drainsGivenUp]), never silently. */
    private suspend fun drainPendingEdits() {
        if (editDrains.isEmpty() || _saveInProgress.value) return
        for ((owner, drain) in editDrains) {
            val finished = kotlinx.coroutines.withTimeoutOrNull(drainLimitMillis) { drain(); true }
            if (finished == null) {
                _drainsGivenUp.update { it + 1 }
                onDrainGivenUp?.invoke(owner, drainLimitMillis)
            }
        }
    }

    /** Returns when no save is in progress (at once if none is). For an edit tool that was asked to change the document while a save runs. */
    suspend fun awaitNoSave() {
        _saveInProgress.first { !it }
    }

    /** Returns when no save of any kind is running (an automatic one included): what a Discard waits for. */
    suspend fun awaitNoSaveAtAll() {
        _saveRunning.first { !it }
    }

    private val writeLock = Any()
    private var writesRunning = 0 // guarded by writeLock
    private val _writeInFlight = MutableStateFlow(false)

    /** True while a write of a new version is running (see [trackWrite]). `data/save` and the screens wait on this before they touch the files. */
    val writeInFlight: StateFlow<Boolean> = _writeInFlight.asStateFlow()

    /**
     * Runs [block], which writes a new version through the engine, and counts it as in flight for as long as it runs,
     * also when it throws or is cancelled. [writeNewVersion] goes through here, so [writeInFlight] and [awaitNoWrite] are true to life. It is internal to
     * this module on purpose: `data/save` calls [writeNewVersion], never the engine and never this function.
     */
    internal suspend fun <T> trackWrite(block: suspend () -> T): T {
        synchronized(writeLock) {
            writesRunning++
            _writeInFlight.value = true
        }
        try {
            return block()
        } finally {
            synchronized(writeLock) {
                writesRunning--
                _writeInFlight.value = writesRunning > 0
            }
        }
    }

    /**
     * Returns when no write is in flight (at once if none is). A new write could start a moment later, so this is only exact because `data/save` is the
     * **only caller** of [writeNewVersion] and serialises its saves per document: nothing else starts a write between this return and the caller's next step.
     */
    suspend fun awaitNoWrite() {
        _writeInFlight.first { !it }
    }

    /** The document in the engine, and which opening of it this is. Replaced as one piece, so a caller never mixes a handle with another opening's number. */
    private class Live(val handle: DocumentHandle, val generation: Int)

    @Volatile private var live: Live? = null
    private var source: FdProvider? = null
    private var pendingSource: FdProvider? = null // the file that asked for a password, kept so the answer can reopen it
    private var password: String? = null // memory only (F-04); never written anywhere
    private val pageSizes = ConcurrentHashMap<Int, PageSize>()
    private val pageLinks = ConcurrentHashMap<Int, List<PageLink>>()

    /** Open and close take this lock, one at a time per session. */
    private val lifecycleLock = Mutex()

    /** The reload and everything that must not run while the engine process is replaced take this lock. Always taken after [lifecycleLock]. */
    private val reloadLock = Mutex()
    private var watcher: Job? = null

    /** Set by [close] before it waits for the locks, cleared by [open]. A running reload gives up when it sees it. */
    @Volatile private var closed = false

    /** Counts successful opens and reloads. A caller that saw the engine die while this had value n asks for a reload of generation n only. */
    @Volatile private var generation = 0

    /** The engine process that holds the open document. A death message about another process is old news. */
    @Volatile private var epoch = -1L

    private val reloadJobs: MutableSet<Job> = ConcurrentHashMap.newKeySet()

    /**
     * The edit layer's turn inside a reload (WO-3 puts the unsaved edits of the edit journal back into the new document). The session calls it
     * once per reload, **after the engine opened the document again and before the state becomes [SessionState.Open]**, with the new handle.
     *
     * - The state is [SessionState.Reloading] while it runs, so the screens show "Reloading document" and the Save button waits.
     * - The hook talks to the engine itself with the handle it is given. It must **not** call this session's engine functions
     *   ([renderTile], [pageSize], [writeNewVersion]...): they wait for the state to be Open and would wait for the hook.
     * - **If the hook throws, the session ends [SessionState.Failed]** (reason Unknown), never Open-and-silent: an Open document that lost the
     *   user's edits without saying so would let Save write a version without them. The new document is closed again; the edits are still in the
     *   edit journal on disk, and opening the document again replays them. A cancellation is not a failure and is passed on.
     * - It is called by **every [open]** (a restore after Android closed the app, the picker, "Open with"), for the entries after the base mark, before the state
     *   becomes Open, so the screen, the count and the next Save agree. **A hook that throws there does not end the open as [SessionState.Failed]**: the file is
     *   opened again without the entries and **read-only** ([readOnly]); the entries stay in the journal. (A hook that throws in a reload still ends Failed, see above.)
     *   Which opens replay silently and which ask the user first is D-03, built in WO-11.
     * - It is called by a reload after the engine process died, and by [swapBase] (when that was given a `baseUpToSeq`)
     *   for the entries after the new base seq, before anything moves; a failure there makes the swap fail and change nothing (the old document goes on).
     */
    @Volatile var reloadHook: ReloadHook? = null
        set(value) {
            field = value
            value?.bind(annotationObjects)
        }

    /** This run's map from the id of an annotation the app made to its object number, per open document (cycle 55, round 3). The replay and every delete and restore use it. */
    internal val annotationObjects = AnnotationObjects()

    private val _reloads = MutableStateFlow(0)

    /**
     * How many reloads have completed (the engine restarted, the document is open again and the [reloadHook] succeeded). The count goes up at the
     * moment the state becomes Open again, so anyone who sees Open and a higher count knows a reload happened since they looked before. A reload
     * that is still running shows as [SessionState.Reloading]; one whose hook failed shows as [SessionState.Failed] and does not count.
     */
    val reloads: StateFlow<Int> = _reloads.asStateFlow()

    /** True when [open] started from a place saved in the note (process death), rather than from the start. */
    @Volatile var restoredFromNote: Boolean = false
        private set

    /**
     * Opens the document. With [replayJournal] false the journal is not put into it and the document is **read-only** (see [readOnly]): for a file the journal
     * does not belong to. Returns what the engine said; the state follows it. Never throws because of the engine: an engine that stops
     * while opening is tried once more, and if it stops again the result is [OpenResult.Failed] (the file most likely crashes it).
     * The password is remembered in memory only if the file opened.
     */
    suspend fun open(
        source: FdProvider,
        password: String?,
        replayJournal: Boolean = true,
        askBeforeReplay: Boolean = false,
        hint: FormatHint = FormatHint.NONE,
        layout: LayoutSpec? = null,
    ): OpenResult = lifecycleLock.withLock {
        reloadLock.withLock {
            closed = false
            this.hint = hint
            // a flowing document is laid out at what the caller asks (the window), else at the layout its place note was taken in, else at the default; a PDF ignores it
            wantedLayout = layout ?: if (restorePlace()) notes?.loadFlow(id)?.layout else null
            pendingReplay = replayJournal
            pendingAsk = askBeforeReplay
            _state.value = SessionState.Opening
            var result: OpenResult = OpenResult.Failed(CannotOpenReason.Unknown)
            try {
                result = openWithOneRetry(source, password)
                setHeldBack(emptyList(), readOnly = false)
                var opened = result as? OpenResult.Opened
                // a file that is not a PDF has no journal to put into it: it is read-only and nothing is replayed, held back or asked (F-98)
                if (opened != null && opened.kind != DocumentKind.Pdf) opened = null
                if (opened != null && !replayJournal) {
                    // The caller knows the journal does not belong to this file (its working copy is gone): nothing is replayed, the document is read-only.
                    // The file is the user's, which holds the entries up to the saved mark (or the pending one), not up to the base mark.
                    setHeldBack(heldEntries(copyIsGone = true), readOnly = true, copyIsGone = true)
                } else if (opened != null) {
                    // D-03 (technical-approach section 4, "Replay at open is opt-in", cycle 23): a FRESH open does not replay what is **not saved**. Those entries stay in the journal, unreplayed and counted, and the
                    // document is read-only until the question is answered (editing and Save wait, a reload or a swap never replays them): Restore replays them, Discard drops them. What a save already put into the
                    // user's file (up to its mark, when the swap never came) is never asked about: it is put back at once, as at every other open.
                    val heldForTheQuestion = if (askBeforeReplay) askedEntries() else emptyList()
                    val replay: suspend () -> List<EditJournalEntry> = { if (heldForTheQuestion.isEmpty()) edits.entriesAfterBase() else savedAfterBase() }
                    var replayed = replayOrClose(opened.handle, replay)
                    if (!replayed && lastReplayFailure is EngineDiedException) {
                        // The engine died during the replay: that is not the file's fault. The file is opened again (a new engine process) and the replay is tried
                        // once more, before the document goes read-only.
                        result = openWithOneRetry(source, password)
                        opened = result as? OpenResult.Opened
                        replayed = opened == null || replayOrClose(opened.handle, replay)
                    }
                    if (!replayed) {
                        // The journal cannot be put into this file (it has fewer pages than an entry needs, the engine refused...). That must not end the open as
                        // Failed for good: the reader would never get to the file again. Open it again without the journal, **read-only**: no edit and no write
                        // is accepted, so nothing can be saved over entries the file does not hold. The entries stay in the journal.
                        result = openWithOneRetry(source, password)
                        if (result is OpenResult.Opened) setHeldBack(heldEntries(copyIsGone = false), readOnly = true, copyIsGone = false)
                    } else if (opened != null && heldForTheQuestion.isNotEmpty()) {
                        setHeldBack(heldForTheQuestion, readOnly = true, copyIsGone = false)
                        _awaitingAnswer.value = true
                    }
                }
                apply(result, source, password)
            } finally {
                // Never leave Opening behind, also when this coroutine is cancelled.
                if (_state.value == SessionState.Opening) _state.value = SessionState.Failed(CannotOpenReason.Unknown)
            }
            result
        }
    }

    private suspend fun openWithOneRetry(source: FdProvider, password: String?): OpenResult = try {
        openOnce(source, password)
    } catch (_: EngineDiedException) {
        // one retry: the engine may have died just before the call (a new process starts on open)
        try {
            openOnce(source, password)
        } catch (_: EngineDiedException) {
            // it stopped again, opening this very file: treat the file as damaged and show it, instead of failing in the dark
            OpenResult.Failed(CannotOpenReason.Damaged)
        }
    }

    private suspend fun openOnce(source: FdProvider, password: String?): OpenResult = try {
        engine.open(source, password, hint, wantedLayout)
    } catch (e: EngineDiedException) {
        throw e
    } catch (e: CannotOpenException) {
        OpenResult.Failed(e.reason)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        OpenResult.Failed(CannotOpenReason.Unknown)
    }

    private suspend fun apply(result: OpenResult, source: FdProvider, password: String?) {
        val previous = live
        when (result) {
            is OpenResult.Opened -> {
                // a picture is drawn once as it opens: one that cannot be drawn is a picture that cannot be opened (D-04, "this picture"), and the viewer never shows
                if (result.format == DocumentFormat.Image) {
                    val drawn = drawOpeningPicture(result.handle)
                    if (drawn == null) {
                        closeQuietly(result.handle)
                        openingPicture = null
                        _state.value = SessionState.Failed(CannotOpenReason.NotSupported, DocumentFormat.Image.badge)
                        dropPrevious(previous)
                        return
                    }
                    openingPicture = drawn
                }
                this.source = source
                this.password = password
                pageSizes.clear()
                pageLinks.clear()
                epoch = result.epoch
                generation++
                live = Live(result.handle, generation)
                annotationObjects.keepOnly(result.handle)
                _wasRepaired.value = result.wasRepaired
                _kind.value = result.kind
                _format.value = result.format
                _fileReadOnly.value = result.kind != DocumentKind.Pdf
                val usedLayout = if (result.kind == DocumentKind.Flowing) (wantedLayout ?: LayoutSpec.DEFAULT) else null
                wantedLayout = usedLayout
                _layout.value = usedLayout
                flowMark = null
                refreshReadOnly()
                _revision.value = _revision.value + 1
                _pageRevisions.value = emptyMap()
                _pageRevisionsDrawn.value = emptyMap()
                val saved = if (restorePlace()) notes?.load(id) else null
                if (saved != null && _place.value == Place.START) {
                    var restored = saved.copy(page = saved.page.coerceAtMost(result.pageCount - 1))
                    // the note was taken in another layout: the page numbers mean other text now, so the place is found by the restore rule (F-98, cycle 59): the chapter's proportion, sharpened by the first words
                    // of the noted page searched inside that chapter; the same layout keeps the page number
                    val flow = if (usedLayout != null) notes?.loadFlow(id) else null
                    if (flow != null && flow.layout != usedLayout) {
                        val page = flowPage(result.handle, flow.position, flow.anchor, saved.page, flow.pageCount, result.pageCount)
                        restored = restored.copy(page = page, centerY = 0f)
                    }
                    _place.value = restored
                    restoredFromNote = true
                }
                pendingSource = null
                _copyProgress.value = null
                _state.value = SessionState.Open(result.pageCount)
                startWatcher()
                if (previous != null && previous.handle != result.handle) closeQuietly(previous.handle)
            }
            OpenResult.NeedsPassword -> {
                pendingSource = source
                _state.value = SessionState.NeedsPassword(wrong = false)
                dropPrevious(previous)
            }
            OpenResult.WrongPassword -> {
                pendingSource = source
                _state.value = SessionState.NeedsPassword(wrong = true)
                dropPrevious(previous)
            }
            is OpenResult.Failed -> {
                _state.value = failedFor(result.reason)
                dropPrevious(previous)
            }
        }
    }

    /**
     * **What D-04 says depends on what the app was told about the file** (F-98 "Opening", WO-28 step 8). The engine says [CannotOpenReason.NotAPdf] for every file it cannot read that has no PDF header; the words differ:
     * told it is a PDF ([FileFormats.toldAbout], the opening rule's own answer: `application/pdf`, or a `.pdf` name with no type or a generic one) keeps F-05's "not a PDF"; told it is another format is
     * [CannotOpenReason.NotSupported] with the type named; told nothing is [CannotOpenReason.NotSupported] with none (the general text).
     */
    private fun failedFor(reason: CannotOpenReason): SessionState.Failed {
        if (reason != CannotOpenReason.NotAPdf) return SessionState.Failed(reason)
        return when (val told = FileFormats.toldAbout(hint)) {
            FileFormats.Told.ItIsAPdf -> SessionState.Failed(CannotOpenReason.NotAPdf)
            is FileFormats.Told.ItIsAnother -> SessionState.Failed(CannotOpenReason.NotSupported, told.typeName)
            FileFormats.Told.Nothing -> SessionState.Failed(CannotOpenReason.NotSupported)
        }
    }

    /** The session leaves its old document when a new open does not succeed, so the engine does not keep it for nobody. */
    private suspend fun dropPrevious(previous: Live?) {
        _wasRepaired.value = false // nothing is open any more
        if (previous == null) return
        live = null
        closeQuietly(previous.handle)
    }

    private suspend fun closeQuietly(handle: DocumentHandle) {
        try {
            withContext(NonCancellable) { engine.close(handle) }
        } catch (_: IOException) {
            // the engine is gone already; nothing is left to close
        }
    }

    /**
     * Puts the session in [SessionState.Failed] from outside: for an address that is refused before it reaches the engine, and as the last
     * line of defence when an error escapes a coroutine of the app (the screen then shows the failure instead of the app closing).
     */
    fun markFailed(reason: CannotOpenReason) {
        _state.value = SessionState.Failed(reason)
    }

    /** Answers a [SessionState.NeedsPassword] question: opens the file that asked, with [password]. */
    suspend fun submitPassword(password: String): OpenResult {
        val asked = pendingSource ?: throw IllegalStateException("No file is waiting for a password")
        return open(asked, password, pendingReplay, pendingAsk, hint, wantedLayout)
    }

    // ---------------------------------------------------------------- a document opened read-only because the journal could not be put into it

    private val _readOnly = MutableStateFlow(false)
    private var pendingReplay = true // what the last open was asked, so a password answer opens the same way
    private var pendingAsk = false

    private val _awaitingAnswer = MutableStateFlow(false)

    /**
     * True while a fresh open's held entries wait for D-03's answer (technical-approach section 4, cycle 23): the document is [readOnly] and [unreplayedCount] counts them.
     * [restoreHeld] replays them and ends it; a Discard ([discardUnsaved]) drops them and ends it. False for every other read-only state.
     */
    val awaitingAnswer: StateFlow<Boolean> = _awaitingAnswer.asStateFlow()

    /** The seq up to which a save has put the journal into the user's file: the later of the saved mark and the "saved but not swapped" mark. */
    private suspend fun savedInTheFile(): Long = maxOf(edits.savedUpToSeq.value, edits.savedNotSwappedUpTo() ?: 0L)

    /** What a save put into the user's file but the base does not hold yet (the swap never came): put into the document without asking. */
    private suspend fun savedAfterBase(): List<EditJournalEntry> {
        val saved = savedInTheFile()
        return edits.entriesAfterBase().filter { it.seq <= saved }
    }

    /**
     * The entries a fresh open holds for D-03: the unsaved ones, those after the base mark **and** after every saved mark. None when the journal cannot be read (then the ordinary open decides).
     */
    private suspend fun askedEntries(): List<EditJournalEntry> = try {
        edits.entriesAfter(maxOf(edits.baseUpToSeq.value, savedInTheFile()))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * D-03's Restore: the held entries are put into the document, then editing starts. It is the open again, with the journal replayed and no question (the same file, the same
     * password); a replay that fails opens it read-only as usual, with the entries kept. Returns what the open said.
     */
    suspend fun restoreHeld(): OpenResult {
        val s = source ?: throw IllegalStateException("No document is open")
        _awaitingAnswer.value = false
        return open(s, password, replayJournal = true, askBeforeReplay = false, hint = hint, layout = wantedLayout)
    }

    /**
     * True when the journal could not be put into the file at open (see [open]): the document is shown without those entries, **read-only**. [applyEdit],
     * [writeNewVersion] and [swapBase] refuse with a [DocumentReadOnlyException], so no edit, no Save and no change of base can run while entries are held back;
     * the screen hides the Highlight button and says that earlier unsaved changes cannot be shown. The entries stay in the journal and count as unsaved
     * changes. Only [discardUnsaved] ends this, and only when no entry is held any more.
     */
    private val _fileReadOnly = MutableStateFlow(false)
    private val _readOnlyShown = MutableStateFlow(false)
    private val _readOnlyReason = MutableStateFlow(ReadOnlyReason.None)

    val readOnly: StateFlow<Boolean> = _readOnlyShown.asStateFlow()

    /**
     * **Why the document is read-only, as one observable value** (04 "Which read-only case", cycle 59): [ReadOnlyReason.HeldBack] (earlier unsaved changes could not be put into it: the note "Earlier unsaved changes can't be
     * shown on this file", resolved by D-03 or D-11), [ReadOnlyReason.Format] (a file that is not a PDF: no note about unsaved changes, the lasting "Read-only" sign) or [ReadOnlyReason.None]. [readOnly] is true for both reasons
     * (no edit, no Save, no automatic save), so a caller that only needs "is it off" keeps reading that; **a text about held-back changes is for [ReadOnlyReason.HeldBack] only**. A read-only *file* (the provider cannot be written) is
     * neither: editing goes on and Save becomes Save a copy.
     */
    val readOnlyReason: StateFlow<ReadOnlyReason> = _readOnlyReason.asStateFlow()

    private fun refreshReadOnly() {
        _readOnlyShown.value = _readOnly.value || _fileReadOnly.value
        _readOnlyReason.value = when {
            _fileReadOnly.value -> ReadOnlyReason.Format
            _readOnly.value -> ReadOnlyReason.HeldBack
            else -> ReadOnlyReason.None
        }
    }

    /** The one place that refuses an edit or a save of a read-only document: the format's refusal first (it does not end), then the journal's. */
    private fun refuseIfReadOnly() {
        if (_fileReadOnly.value) throw FormatReadOnlyException(_format.value)
        if (_readOnly.value) throw DocumentReadOnlyException()
    }

    private val _unreplayed = MutableStateFlow(0)

    /** How many journal entries the read-only document is missing; 0 when it is not read-only. */
    val unreplayedCount: StateFlow<Int> = _unreplayed.asStateFlow()

    /** True while the document is read-only because its working copy is gone (the opened file is the user's), false when the replay failed on the base. */
    private var readOnlyCopyIsGone = false

    /** What the last [replayOrClose] threw (null when it worked or timed out), so [open] can tell an engine death from a file the journal does not fit. */
    @Volatile private var lastReplayFailure: Throwable? = null

    /**
     * The entries a read-only document is missing. When the replay failed, the opened file is the base and the entries after the base mark are missing. When
     * the working copy is gone ([copyIsGone]) the opened file is the user's, which holds only what was saved: the entries after the later of the saved mark and
     * the "saved but not swapped" mark are missing, including those between that mark and the base mark.
     */
    private suspend fun heldEntries(copyIsGone: Boolean): List<EditJournalEntry> = try {
        if (copyIsGone) edits.entriesAfter(maxOf(edits.savedUpToSeq.value, edits.savedNotSwappedUpTo() ?: 0L)) else edits.entriesAfterBase()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList() // the journal cannot even be read: the document is still read-only
    }

    /** The entries a reload of an editable session would replay onto the user's file, though the file may already hold them: those after min(base, max(saved, pending)). */
    private suspend fun heldAfterReloadPoint(): List<EditJournalEntry> = try {
        edits.entriesAfter(minOf(edits.baseUpToSeq.value, maxOf(edits.savedUpToSeq.value, edits.savedNotSwappedUpTo() ?: 0L)))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    private fun setHeldBack(entries: List<EditJournalEntry>, readOnly: Boolean, copyIsGone: Boolean = false) {
        _unreplayed.value = entries.size
        readOnlyCopyIsGone = readOnly && copyIsGone
        _readOnly.value = readOnly
        refreshReadOnly()
        if (!readOnly || entries.isEmpty()) _awaitingAnswer.value = false
    }

    /**
     * The entries a reload puts into the new document: after the base mark. While D-03's question is up, only what a save already put into the user's file (never the held ones); none while the document is read-only for
     * another reason (they would fail again).
     */
    private suspend fun entriesForTheReload(): List<EditJournalEntry> = when {
        _fileReadOnly.value -> emptyList()
        _awaitingAnswer.value -> savedAfterBase()
        _readOnly.value -> emptyList()
        else -> edits.entriesAfterBase()
    }

    /**
     * D-11 / D-03's "Discard": throws away the entries after the later of the marks ([EditLedger.discardUnsaved]) and puts the open document back to its
     * base. **It waits until no manual Save is running** ([saveInProgress]: the whole save, the write, Match and the swap, not only the write) and until a
     * write or a swap that holds the reload lock is over. An **automatic** save does not set [saveInProgress] (editing goes on), but it sets [saveRunning], which this waits on too. A read-only document holds none of the edits, so it is not reopened. It stays read-only while any entry is still held: after the
     * base mark when the replay failed, and after the later of the saved and the pending mark when the working copy is gone (the user's file lacks the entries
     * in between). Any other document is reopened from its base with what is left of the journal replayed. Seqs are never used again ([EditLedger.lastSeq] only rises), so a Discard cannot let a
     * new edit take the number of one a running save covers.
     */
    suspend fun discardUnsaved() {
        while (true) {
            awaitNoSaveAtAll() // outside the reload lock: the save's own swap needs that lock (an automatic save too: its signal is separate from the editing wait)
            val done = reloadLock.withLock {
                if (_saveRunning.value) return@withLock false // a save started between the wait and the lock: wait again
                val current = live ?: throw IllegalStateException("No document is open")
                edits.discardUnsaved()
                forgetHistory()
                if (_readOnly.value) {
                    val copyIsGone = readOnlyCopyIsGone
                    // D-03's question held only the unsaved entries (what a save put into the file is in the document already): after the Discard none of those is left
                    val left = if (_awaitingAnswer.value) askedEntries() else heldEntries(copyIsGone)
                    // The displayed count is what the opened file lacks. But read-only ends only when a reload could not replay anything the file already holds:
                    // with a missing copy the opened file is the user's, which holds the entries up to F = max(saved, pending), while a reload replays everything
                    // after the BASE mark. So read-only ends only when nothing is left after min(base, F) either (the reviewer's MAJ-1: saved 1, base 1,
                    // pending 2, entries 1 to 3 must not end read-only after a Discard of entry 3, or a reload would draw entry 2 a second time).
                    val reloadWouldReplay = copyIsGone && heldAfterReloadPoint().isNotEmpty()
                    setHeldBack(left, readOnly = left.isNotEmpty() || reloadWouldReplay, copyIsGone = copyIsGone)
                } else {
                    withContext(NonCancellable) { reloadLocked(current.generation) }
                }
                pagesChanged()
                true
            }
            if (done) return
        }
    }

    fun updatePlace(place: Place) {
        _place.value = place
        // a flowing document's place note holds the chapter place and the first words of the page, so they are read while the reader reads (the note is written on the calling thread, which cannot wait for the engine)
        val layout = wantedLayout
        if (_kind.value == DocumentKind.Flowing && layout != null) {
            val mark = flowMark
            if (mark == null || mark.page != place.page || mark.layout != layout) scope.launch { runCatching { markPlace(place.page) } }
        }
    }

    /** What is known of where a page is, in numbers that outlive the layout and the process: its chapter place (null while the engine could not say) and the first words of the page (null for a page with none). */
    private class FlowMark(val page: Int, val layout: LayoutSpec, val pageCount: Int, val position: FlowPosition?, val anchor: String?)

    @Volatile private var flowMark: FlowMark? = null

    /** Reads the chapter place and the first words of [page] now (engine calls) and keeps them for [saveNote]. Does nothing for a document that does not flow. */
    suspend fun markPlace(page: Int = _place.value.page) {
        val layout = wantedLayout ?: return
        if (_kind.value != DocumentKind.Flowing) return
        val pages = (_state.value as? SessionState.Open)?.pageCount ?: return
        val position = positionOf(page)
        val anchor = anchorOf(page)
        if (wantedLayout == layout) flowMark = FlowMark(page, layout, pages, position, anchor)
    }

    /** The chapter place of [page], or null when the engine cannot say. */
    private suspend fun positionOf(page: Int): FlowPosition? = try {
        withEngine { engine.flowPosition(it, page) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** The first words of [page] (at most [ANCHOR_WORDS]), or null when it has none or the engine cannot say. */
    private suspend fun anchorOf(page: Int): String? = try {
        val words = withEngine { engine.pageText(it, page) }.blocks.flatMap { b -> b.lines.flatMap { l -> l.words.map { w -> w.text } } }
        words.take(ANCHOR_WORDS).joinToString(" ") { it.take(ANCHOR_WORD_CHARS) }.takeIf { it.isNotBlank() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * **The restore rule of a flowing document's place** (F-98, cycle 59), for a re-layout and for the place note after a restart: the page of [handle]'s layout that holds what was at [position] / [anchor], taken in a layout of
     * [fromPages] pages where it was page [fromPage]. **1.** the estimate: the chapter's first page plus the same proportion of the chapter ([PdfEngine.pageOf]; with no chapter place, the same proportion of the whole
     * document); **2.** if there are words, a search for them **inside that chapter only**, nearest the estimate first, within [ANCHOR_REACH_PAGES] pages of it, for at most [ANCHOR_SEARCH_MILLIS]; **3.** otherwise the
     * estimate. Never throws for an engine that cannot say (the estimate stands); a dead engine is the caller's [withEngine] business.
     */
    private suspend fun flowPage(handle: DocumentHandle, position: FlowPosition?, anchor: String?, fromPage: Int, fromPages: Int, pageCount: Int): Int {
        val last = (pageCount - 1).coerceAtLeast(0)
        val byChapter = if (position == null) null else try { engine.pageOf(handle, position) } catch (e: CancellationException) { throw e } catch (e: EngineDiedException) { throw e } catch (_: Exception) { null }
        val estimate = (byChapter ?: (fromPage.toLong().coerceAtLeast(0L) * pageCount / fromPages.coerceAtLeast(1)).toInt()).coerceIn(0, last)
        if (anchor == null) return estimate
        return kotlinx.coroutines.withTimeoutOrNull(ANCHOR_SEARCH_MILLIS) { pageOfAnchor(handle, anchor, estimate, pageCount) } ?: estimate
    }

    /** The page, among those of the chapter that holds [estimate], within [ANCHOR_REACH_PAGES] of it and nearest it first, that holds the words [anchor] (or, failing that, its first three), or null. */
    private suspend fun pageOfAnchor(handle: DocumentHandle, anchor: String, estimate: Int, pageCount: Int): Int? = try {
        val here = try { engine.flowPosition(handle, estimate) } catch (e: CancellationException) { throw e } catch (e: EngineDiedException) { throw e } catch (_: Exception) { null }
        // the chapter's pages: the words are searched in no other chapter (a phrase of common words is on a page of the next chapter too)
        val first = if (here == null) 0 else (estimate - here.pageInChapter).coerceAtLeast(0)
        val end = if (here == null) pageCount - 1 else (first + here.chapterPages - 1).coerceAtMost(pageCount - 1)
        val phrases = listOf(anchor, anchor.split(' ').take(3).joinToString(" ")).distinct()
        var found: Int? = null
        search@ for (phrase in phrases) {
            for (offset in 0..ANCHOR_REACH_PAGES) {
                for (page in if (offset == 0) listOf(estimate) else listOf(estimate + offset, estimate - offset)) {
                    if (page < first || page > end) continue
                    if (engine.search(handle, page, phrase, SearchOptions()).hits.isNotEmpty()) {
                        found = page
                        break@search
                    }
                }
            }
        }
        found
    } catch (e: CancellationException) {
        throw e
    } catch (e: EngineDiedException) {
        throw e
    } catch (_: Exception) {
        null // an engine that cannot search, or a page that cannot be read: the estimate stands
    }

    /**
     * Writes the small place note (on the calling thread). The app writes it from its own scope in `onStop`; see [PlaceNoteStore]. **A flowing document's note always holds its layout, its page count and the chapter place**
     * (F-98, cycle 59); the first words are in it when they were read for this page. When the chapter place of this page was not read yet (the reader moved on, or the page has no words), the one of the last page read is moved by
     * the pages between them, and when there is none the place is the page's proportion of the whole document (chapter -1): the note is never one that another layout would read as a page number.
     */
    fun saveNote() {
        val place = _place.value
        val layout = wantedLayout
        val pages = (_state.value as? SessionState.Open)?.pageCount ?: 0
        val flow = if (_kind.value == DocumentKind.Flowing && layout != null && pages >= 1) flowPlaceNow(place.page.coerceIn(0, pages - 1), layout, pages) else null
        notes?.save(id, place, flow)
    }

    private fun flowPlaceNow(page: Int, layout: LayoutSpec, pages: Int): FlowPlace {
        val mark = flowMark
        val position = mark?.position
        if (mark != null && mark.layout == layout && mark.pageCount == pages && position != null) {
            if (mark.page == page) return FlowPlace(layout, pages, position.chapter, position.pageInChapter, position.chapterPages, mark.anchor)
            // the reader is a few pages from the one read: the same chapter, moved by the difference (the words are those of another page: none)
            val moved = position.pageInChapter + (page - mark.page)
            if (moved in 0 until position.chapterPages) return FlowPlace(layout, pages, position.chapter, moved, position.chapterPages, null)
        }
        return FlowPlace(layout, pages, -1, page, pages, if (mark != null && mark.page == page && mark.layout == layout) mark.anchor else null)
    }

    /** [markPlace] for the page the reader is on, then [saveNote]: for a caller that can wait (the app's `onStop` writes the note from its own scope). */
    suspend fun saveNoteNow() {
        runCatching { markPlace() }
        saveNote()
    }

    /** Where the place was and the layout it was in, for a reload in the middle of [layOut]: the engine process that comes back opens at the new layout, and the place is then found by the restore rule, not by its old page number. */
    private class Remap(val position: FlowPosition?, val anchor: String?, val page: Int, val pages: Int, val layout: LayoutSpec?)

    @Volatile private var pendingRemap: Remap? = null

    /**
     * Lays the open **flowing** document out again at [spec] and returns its new page count (F-98): the viewer calls it after a fold, an unfold, a rotation, a resize or a change of the text size, once the window has settled.
     * **The reading place is kept by the restore rule** (chapter place, then the words inside the chapter, then the estimate; [flowPage]): the chapter place and the first words of the page the reader is on are read before, as plain numbers
     * and text, and the page that holds them is found after. Every picture of the document is dropped ([pagesChanged]), the page sizes and links are forgotten, and [state] has the new page count. The same layout is a no-op; a PDF or a
     * fixed document is not laid out (its page count is returned). **A reload after the engine died opens at the new layout and finds the place the same way** (it is remembered until the layout is done).
     */
    suspend fun layOut(spec: LayoutSpec): Int = layOutRemapping(spec, emptyList()).pageCount

    /** What [layOutRemapping] did: the document's new page count, where each page that was asked about is now (the same order), and the page the reader's place is on now (the viewer scrolls to it: its list reports the old page until it does). */
    class LaidOut(val pageCount: Int, val pages: List<Int>, val readerPage: Int)

    /**
     * [layOut], and **where each of [pages] (pages of the layout the document is in now) is in the new layout**, by the same restore rule as the reader's own place (chapter place, then the words inside the chapter, then the estimate):
     * the viewer asks for the pages of its jump-back steps (F-98, cycle 59: a step is a chapter place, and a re-layout re-maps each by the restore rule). The reader's place is moved and published first; the pages asked about are found
     * after that, so the reader never waits for them. For the same layout, or a document that does not flow, they come back as they were.
     */
    suspend fun layOutRemapping(spec: LayoutSpec, pages: List<Int>): LaidOut = layoutLock.withLock {
        awaitOpen()
        val open = _state.value as? SessionState.Open ?: throw IllegalStateException("No document is open")
        if (_kind.value != DocumentKind.Flowing || spec == wantedLayout) return@withLock LaidOut(open.pageCount, pages, _place.value.page)
        val place = _place.value
        val position = positionOf(place.page)
        val anchor = anchorOf(place.page)
        // the other pages' chapter places and first words, read while the old layout is still the document's
        val before = pages.distinct().associateWith { page -> positionOf(page) to anchorOf(page) }
        pendingRemap = Remap(position, anchor, place.page, open.pageCount, wantedLayout)
        wantedLayout = spec
        val newCount = withEngine { engine.layout(it, spec) }
        val page = withEngine { flowPage(it, position, anchor, place.page, open.pageCount, newCount) }
        pendingRemap = null
        pageSizes.clear()
        pageLinks.clear()
        flowMark = null
        _layout.value = spec
        _place.value = place.copy(page = page, centerY = 0f)
        _state.value = SessionState.Open(newCount)
        pagesChanged()
        val moved = HashMap<Int, Int>()
        for ((old, mark) in before) moved[old] = withEngine { flowPage(it, mark.first, mark.second, old, open.pageCount, newCount) }
        LaidOut(newCount, pages.map { moved[it] ?: it }, page)
    }

    /** How many pages the document has in the layout it is in now (0 while none is open). A jump aimed at a page asks it again when the layout may have changed ([LaidOut]). */
    fun pageCountNow(): Int = when (val s = _state.value) {
        is SessionState.Open -> s.pageCount
        is SessionState.Reloading -> s.pageCount
        else -> 0
    }

    /** The size of [page]. Remembered, so it needs no engine call after a restart. */
    suspend fun pageSize(page: Int): PageSize {
        pageSizes[page]?.let { return it }
        val size = withEngine { engine.pageSize(it, page) }
        pageSizes[page] = size
        return size
    }

    /** The size of [page] if it is already known. */
    fun knownPageSize(page: Int): PageSize? = pageSizes[page]

    /** Draws one tile. If the engine process dies meanwhile, the session reloads the document and draws the tile again. */
    suspend fun renderTile(request: TileRequest): Bitmap = withEngine { engine.renderTile(it, request) }

    /**
     * The document's contents (F-14), empty when it has none. An engine that cannot read contents (a stand-in without the call) has none, so that is empty too, not a
     * failure; a dead engine is retried like any call ([withEngine]).
     */
    suspend fun outline(): OutlineList = try {
        withEngine { engine.outline(it) }
    } catch (_: NotImplementedYet) {
        OutlineList.EMPTY
    }

    /**
     * The links on [page] (F-15), empty when there are none. Remembered, so a second tap on the same page needs no engine call; the cache goes with the document's
     * handle (a reload, a swap or a close). An engine that cannot read links has none.
     */
    suspend fun links(page: Int): List<PageLink> {
        pageLinks[page]?.let { return it }
        val found = try {
            withEngine { engine.links(it, page) }
        } catch (_: NotImplementedYet) {
            emptyList()
        }
        pageLinks[page] = found
        return found
    }

    /**
     * The page that [destination] (a [com.tworabbitssoftware.foldmark.engine.api.LinkTarget.InDocument.destination]) is on in the layout the document is in now, or null when the engine cannot find it.
     * A link followed while a re-layout runs asks this after it, to go to its own destination in the new layout (F-98, cycle 66).
     */
    suspend fun resolveLink(destination: String): Int? = try {
        withEngine { engine.resolveLink(it, destination) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    @Volatile private var openingPicture: OpeningPicture? = null

    /**
     * The picture drawn when a picture was opened (see [drawOpeningPicture]): the viewer takes it **once**, for its first page's preview, and it is then gone. Null for every other document, and after the first call.
     */
    fun takeOpeningPicture(): OpeningPicture? {
        val picture = openingPicture
        openingPicture = null
        return picture
    }

    /**
     * **A picture is drawn once as it opens** (F-98, cycle 66, the lead's decision): MuPDF opens any file given a picture's name and fails only at the first draw, so the open itself includes drawing page 1 at the page list's
     * preview size ([OPENING_PICTURE_WIDTH_PX]). Null when that fails **for any reason, the engine's death included** (one death is D-04, not a reload loop): the open then ends [SessionState.Failed] with "this picture".
     * What it drew is kept for the viewer ([takeOpeningPicture]), so the check costs nothing extra.
     */
    private suspend fun drawOpeningPicture(handle: DocumentHandle): OpeningPicture? = try {
        val size = engine.pageSize(handle, 0)
        val aspect = size.aspect.coerceIn(1f / 50f, 50f) // as the page list lays a page out (PageMath.layoutAspect)
        val width = OPENING_PICTURE_WIDTH_PX
        val height = Math.round(width.toDouble() * aspect).toInt().coerceIn(1, TileRequest.MAX_SIDE)
        val request = TileRequest(0, width / size.widthPt, 0, 0, width, height)
        OpeningPicture(request, engine.renderTile(handle, request))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** The word under a point of [page], for long-press selection. */
    suspend fun wordAt(page: Int, x: Float, y: Float): TextRange? = withEngine { engine.wordAt(it, page, x, y) }

    /**
     * Makes the edit [op] (WO-17): applies it to the open document with [applyOp] and journals it, as [applyEdit] does, so the tools of the annotation screens need no engine code of their own.
     * Throws [com.tworabbitssoftware.foldmark.engine.api.AnnotationNotFoundException] when [op] names an annotation that is not in the document, and an `IOException` when the engine
     * could not do it (text markup cannot be moved or resized); in both cases nothing is journaled.
     */
    suspend fun perform(op: EditOp): EditJournalEntry {
        // an add gets the time it is first made: it is journaled and written as the mark's creation date, so a replay keeps it (an add that has a time keeps it)
        val stamped = op.withCreationTime(System.currentTimeMillis())
        return applyEdit(stamped) { engine.applyOp(it, stamped, annotationObjects) }
    }

    /** The annotations on [page] under the point ([x], [y]) in PDF points, topmost first, other apps' too (F-43). Empty for none. */
    suspend fun annotationsAt(page: Int, x: Float, y: Float): List<AnnotationInfo> = withEngine { engine.annotationsAt(it, page, x, y) }

    /** Every annotation of [page], in the order the page draws them (the last on top), other apps' too (F-43, "Marks on this page"). Empty for none. */
    suspend fun annotationsOn(page: Int): List<AnnotationInfo> = withEngine { engine.annotationsOn(it, page) }

    /** The annotation named [id] on any page, or null when the document has none by that id. */
    suspend fun annotation(id: AnnotationId): AnnotationInfo? = withEngine { engine.annotation(it, id) }

    /**
     * Searches the whole document for [query], page by page, as a flow (F-30, WO-15): each [SearchUpdate] carries the hits of the page just searched and how far the search
     * has got, so results appear as they are found and a long document shows progress (the first page's hits arrive before the last page is read). A page with no text gives no
     * hits; [SearchUpdate.anyText] stays false until a page with text was read, so the caller can say "This document has no searchable text" when the last update has it false.
     *
     * **A new query cancels the old one:** collect with `collectLatest` (or cancel the old collection); the flow checks for cancellation between pages and does not read another page
     * after it. The engine runs one call at a time, so each page is its own call and tiles are drawn between them. A page that cannot be searched (the engine failed on it
     * even after a reload) is left out and the search says it was [SearchUpdate.cutShort]; after [MAX_FAILED_PAGES_IN_A_ROW] such pages in a row the search ends, cut short.
     * An engine that cannot search (a stand-in) finds nothing. A blank [query] finishes at once with nothing found.
     *
     * **The flow throws when the document is closed while it runs:** [awaitOpen] and the engine call throw an [IllegalStateException] ("No document is open"), and an [IOException] when
     * the document failed to open. A collector (the search screen, WO-16) must catch both and treat them as the end of the search, not as a result.
     */
    fun search(query: String, options: SearchOptions = SearchOptions()): Flow<SearchUpdate> = flow {
        awaitOpen()
        val pages = (_state.value as? SessionState.Open)?.pageCount ?: 0
        if (query.isBlank() || pages == 0) {
            emit(SearchUpdate(emptyList(), pagesSearched = pages, pageCount = pages, finished = true, anyText = false, cutShort = false))
            return@flow
        }
        var anyText = false
        var cutShort = false
        var failedInARow = 0
        for (page in 0 until pages) {
            currentCoroutineContext().ensureActive()
            val found = try {
                withEngine { engine.search(it, page, query, options) }.also { failedInARow = 0 }
            } catch (_: NotImplementedYet) {
                PageSearch.NONE
            } catch (e: IOException) {
                failedInARow++
                cutShort = true
                if (failedInARow >= MAX_FAILED_PAGES_IN_A_ROW) {
                    emit(SearchUpdate(emptyList(), pagesSearched = page + 1, pageCount = pages, finished = true, anyText = anyText, cutShort = true))
                    return@flow
                }
                PageSearch.NONE
            }
            anyText = anyText || found.hadText
            cutShort = cutShort || found.truncated
            emit(SearchUpdate(found.hits, pagesSearched = page + 1, pageCount = pages, finished = page == pages - 1, anyText = anyText, cutShort = cutShort))
        }
    }

    /** The text and shapes between two points, over several pages if they are on different pages (F-31); empty for an engine that cannot read it. */
    suspend fun textBetween(from: TextPoint, to: TextPoint): TextSelection = try {
        withEngine { engine.textBetween(it, from, to) }
    } catch (_: NotImplementedYet) {
        TextSelection.EMPTY
    }

    /** Whether the author allows copying text (F-31). True for an engine that cannot say (a stand-in): the restriction is the author's, and none is known. */
    suspend fun copyAllowed(): Boolean = try {
        withEngine { engine.copyAllowed(it) }
    } catch (_: NotImplementedYet) {
        true
    }

    /** Whether the author allows annotating the document (F-04): false is "restricted by the author", and annotate mode cannot be entered. True for an engine that cannot say. */
    suspend fun annotateAllowed(): Boolean = try {
        withEngine { engine.annotateAllowed(it) }
    } catch (_: NotImplementedYet) {
        true
    }

    /** Whether the author allows filling in form fields (F-04, F-50): the file allows annotating or filling forms. An engine that cannot say **fails closed (no)**, like the real one; **a failure to answer is thrown** (the forms then keep the fields unavailable). */
    suspend fun fillFormsAllowed(): Boolean = try {
        withEngine { engine.fillFormsAllowed(it) }
    } catch (_: NotImplementedYet) {
        false
    }

    /**
     * The text of [page] in MuPDF's order, for the page's accessibility nodes (08 "Page content"): empty for a page with no text. An engine that cannot read page text
     * (a stand-in without the call) has none, so that is empty too, not a failure.
     *
     * **A failure to read the text of a page never reloads the document** (WO-9 round 2, rq-6ad33d9895b2): this call does not go through [withEngine], which reloads when the
     * engine dies and tries again. The text of one page is not worth a restart of the engine and a "Reloading document" banner, and a page that kept failing would restart
     * it again every time it came on screen. A failure is thrown as an [IOException] and the page has no text (it is just "Page N of M"); if the engine really died, the
     * watcher reloads the document as it does for any death.
     */
    suspend fun pageText(page: Int): PageText = try {
        awaitOpen()
        val current = live ?: throw IllegalStateException("No document is open")
        engine.pageText(current.handle, page)
    } catch (_: NotImplementedYet) {
        PageText(emptyList())
    }

    /**
     * Writes the complete new version to [pendingFile] (a private file; see [PdfEngine.writeNewVersion]), counted as in flight while it runs.
     *
     * **It returns the seq the written file covers** ([WrittenVersion.coveredSeq]): the session takes the snapshot and that seq together, under the
     * reload lock (the write holds the lock while the engine writes, so [applyEdit] and a swap wait), for every save. `data/save` uses the returned seq
     * for [EditLedger.markSavedNotSwapped] and for [swapBase]; it never reads `lastSeq` itself.
     *
     * **Editing waits during a manual Save** from the tap on Save until the save is Saved or Failed (the edit tools wait on [saveInProgress]; `data/save` calls this
     * inside [runSave]). **An automatic save does not set that flag, but edits still wait for the reload lock for the whole write** (this call holds it while the
     * engine writes, so a pause as long as the write, not a brief one), and again while its [swapBase] runs. Edits made after the write are replayed onto the new
     * handle by that swap; without it they would exist only in the old document and the edit journal, and the swap would replace the document under them.
     *
     * **It refuses with a [DocumentReadOnlyException] while the document is [readOnly]**: the file would not hold the entries the open could not replay, and no seq could say what it covers.
     *
     * **A write is never repeated after an engine restart.** The new engine process has only the working copy, without the edits that were in
     * the old process's memory, so a second try would write a version without them. If the engine dies, [EngineDiedException] reaches the
     * caller, the session reloads (see [SessionState.Reloading]) and the caller decides what to do.
     */
    suspend fun writeNewVersion(pendingFile: File): WrittenVersion = trackWrite {
        awaitOpen()
        // The reload lock is held for the whole write, and the seq is read inside it: every edit goes through applyEdit, which applies it to the
        // document and journals it under this same lock, so an edit is either entirely before this point (in the written version AND covered by the
        // seq) or entirely after the write (in neither). Without this, an edit landing between reading the seq and the engine taking its snapshot
        // would be in the file but marked unsaved, or marked saved but missing from the file.
        reloadLock.withLock {
            val current = live ?: throw IllegalStateException("No document is open")
            if (_state.value !is SessionState.Open) throw IllegalStateException("No document is open")
            refuseIfReadOnly()
            val coveredSeq = edits.lastSeq.value
            WrittenVersion(engine.writeNewVersion(current.handle, pendingFile), coveredSeq)
        }
    }

    /**
     * Switches the engine to a new base file quietly. The same document, the same pictures. It has three uses, and what it marks as saved depends on
     * which one it is:
     *
     * - **End of a save** (`data/save`, after Match): the new working copy holds the saved version. `data/save` has already written the "saved but not
     *   swapped" mark ([EditLedger.markSavedNotSwapped]) for [baseUpToSeq] **at Match**. The swap promotes it to "saved" in its ledger call, before it
     *   returns.
     * - **The working copy is ready** (`data/files`): switch from the original read in place to the working copy. No such mark exists, so
     *   **nothing is marked as saved**, however many edits there are: the swap only moves the base mark.
     * - **The base becomes the kept new version after Later or S1**: the new version holds the edits but the user's file does not. No mark exists, so
     *   **nothing is marked as saved**; the entries now inside the base are never replayed again, and they are still unsaved for the status line.
     *
     * **The rule:** the swap asks for the saved mark to be promoted (`promoteSaved = true` in [EditLedger.commitSwap]) **only when a "saved but not swapped"
     * mark exists for exactly [baseUpToSeq]**. Only `data/save` writes that mark, at Match. In every case the swap moves the **base mark** to [baseUpToSeq]:
     * the new base contains the entries up to it, and a reload replays only the entries after it. **Callers always pass [baseUpToSeq] and
     * [newWorkingCopy]**: a session always has a ledger (the real one, or the stub until WO-3). Null [baseUpToSeq] is kept only for tests and for a
     * session without edits; it skips the ledger and the replay entirely.
     *
     * **The order, which matters:**
     * 1. the new file is opened as a **second handle** (cancellable; the old document keeps showing; nothing has changed);
     * 2. the entries **after [baseUpToSeq]** are read with [EditLedger.entriesAfter] (this moves no mark) and **replayed onto the new handle** ([reloadHook],
     *    the same replay a reload does), so edits made after the new version was written (an automatic save does not lock editing) are in the document the
     *    swap switches to. This too is cancellable and bounded by [REPLAY_TIMEOUT_MILLIS], and changes nothing;
     * 3. **no mark has moved before the replay succeeded.** Then ONE ledger call, [EditLedger.commitSwap], persists the new address, the base mark and (if
     *    promoted) the saved mark in one step;
     * 4. then the session's source (what every later restart reopens), the [workingCopy] address and the live handle switch, and the old handle is closed.
     * Steps 3 and 4 run as **one step that cannot be cancelled** (see [switchBase]): once the ledger says the new base, the session is on it.
     *
     * **A failure before step 3 moves nothing.** If the new file does not open, or the replay throws or times out, only the new handle is closed, **no mark
     * moves, the old document keeps showing and the old source and address stay**, and [OpenResult.Failed] (or a password question) is returned, like a failed
     * open. The caller must not take its last save step. If [EditLedger.commitSwap] itself throws, nothing was written (it is one step), the new handle is
     * closed, the old base stays and the exception reaches the caller. (A failing hook on a **reload** is different: that ends the session Failed.)
     *
     * **If no [reloadHook] is set, the replay (step 2) is skipped, but the base mark still moves in step 3.** Entries after [baseUpToSeq] are then not
     * put onto the new document and are not replayed by anything until a reload; whoever swaps without a hook must be sure there are none, or set the
     * hook first.
     *
     * **The success signal.** `OpenResult.Opened` as the return value says the new base is in use and **the saved mark is written** (the
     * saved-but-not-swapped mark was already written at Match; the swap promoted it). Write the saved mark of your own, or take the last step of the
     * save journal, **when this returns Opened**: never before, never on a failure.
     *
     * **Editing pauses briefly during a swap** (and during a reload): [applyEdit] waits while the swap holds the reload lock, then applies the edit to the
     * live handle, which is the new one. A **manual** Save also locks editing from the tap on Save until Saved or Failed ([saveInProgress], set by
     * [runSave]; data/save calls this inside [runSave]). An **automatic** save does not lock editing: its edits land after [baseUpToSeq], are replayed in
     * step 2 or applied to the new handle after the swap.
     *
     * The [revision], the [place] and the picture cache are kept (the pictures are the same); the session never shows Opening or Reloading;
     * [wasRepaired] follows the new answer (a saved copy of a repaired file is not itself repaired); the page count in the state follows if it changed.
     *
     * [newSource] **replaces the source for every later restart**, so the [FdProvider] that `data/files` gives must read the **current** working-copy
     * path on every call (a new descriptor each time), not a path remembered from before.
     *
     * @param newWorkingCopy the path of the new working copy, set as [workingCopy] and persisted by the ledger in the same step; required when
     * [baseUpToSeq] is given; null leaves [workingCopy] as it is.
     * @param baseUpToSeq the new base contains the edit-journal entries up to and including this seq; see above.
     * Throws [IllegalStateException] if no document is open.
     */
    suspend fun swapBase(newSource: FdProvider, newWorkingCopy: File? = null, baseUpToSeq: Long? = null): OpenResult = lifecycleLock.withLock {
        reloadLock.withLock {
            // A read-only document is missing journal entries; moving the base mark (or recording a working copy) would hide them for good, and the next open
            // would replay nothing or replay them onto a copy of the wrong file. Nothing moves.
            refuseIfReadOnly()
            val old = live ?: throw IllegalStateException("No document is open")
            if (closed) throw IllegalStateException("The session is closed")
            val address = newWorkingCopy ?: _workingCopy.value
            require(baseUpToSeq == null || address != null) { "swapBase needs the new working-copy address when it is given a seq" }
            val result = openWithOneRetry(newSource, password)
            if (result !is OpenResult.Opened) return@withLock result
            if (closed) {
                closeQuietly(result.handle)
                return@withLock result
            }
            // Step 2: the replay. Cancellable, bounded, and it moves nothing: a failure closes only the new handle and the old document goes on.
            if (baseUpToSeq != null && !replayOrClose(result.handle) { edits.entriesAfter(baseUpToSeq) }) {
                return@withLock OpenResult.Failed(CannotOpenReason.Unknown)
            }
            // Steps 3 and 4.
            switchBase(result, old, newSource, newWorkingCopy, address, baseUpToSeq)
        }
    }

    /**
     * Steps 3 and 4 of [swapBase] as one step that **cannot be cancelled**: the ledger's [EditLedger.commitSwap], then the switch of source, address and live
     * handle, then the closing of the old handle. A caller that gives up after the ledger wrote must not leave the session on the old file while the
     * ledger says the new base (a restart would reopen the old file and lose the entries). If the ledger call throws, nothing was written: the new handle is
     * closed and the exception is passed on.
     */
    private suspend fun switchBase(
        result: OpenResult.Opened,
        old: Live,
        newSource: FdProvider,
        newWorkingCopy: File?,
        address: File?,
        baseUpToSeq: Long?,
    ): OpenResult = withContext(NonCancellable) {
        if (baseUpToSeq != null) {
            try {
                // Promote the saved mark only if data/save wrote one at Match for this very seq; every other swap marks nothing as saved.
                val promote = edits.savedNotSwappedUpTo() == baseUpToSeq
                edits.commitSwap(checkNotNull(address), baseUpToSeq, promote)
            } catch (e: Exception) {
                closeQuietly(result.handle)
                throw e
            }
        }
        source = newSource
        if (newWorkingCopy != null) _workingCopy.value = newWorkingCopy
        epoch = result.epoch
        generation++
        live = Live(result.handle, generation)
        annotationObjects.keepOnly(result.handle)
        _wasRepaired.value = result.wasRepaired
        pageSizes.clear()
        pageLinks.clear()
        _state.value = SessionState.Open(result.pageCount) // the same value when the page count did not change: no flicker
        // what the engine keeps in memory for the old handle (the author a deleted mark had, F-43) moves to the new one, so that an Undo after this save still gives the mark its author; best effort
        runCatching { engine.carryDeletedAuthors(old.handle, result.handle) }
        closeQuietly(old.handle)
        result
    }

    /**
     * Applies one edit to the document and journals it, in the one order that cannot lose it. This is the **edit path** (WO-3 fills in the tools that call it).
     *
     * It first waits until no **manual** Save is in progress ([awaitNoSave]), so "editing waits during a manual Save" is enforced here, in one place, and
     * no edit tool has to check [saveInProgress] itself (the wait is outside the reload lock, because the save's own swap needs that lock; code that runs
     * inside [runSave] must therefore never call this). It then waits while a swap or a reload holds the reload lock (an automatic save's swap is a brief
     * editing pause; an automatic save does not lock editing), then calls [apply] with the **live**
     * handle (after a swap, the new one) and, only if that worked, journals the edit with [EditLedger.append] and returns the entry. An edit that failed to
     * apply is not journaled. [apply] talks to the engine itself with the handle it is given and must not call this session's engine functions.
     * Throws [IllegalStateException] if no document is open.
     *
     * **The second guard.** Under the reload lock it checks [saveInProgress] again and, if a manual Save started between the wait and the lock, waits
     * again (outside the lock). An edit that gets the lock at the moment a Save starts is either before the save's snapshot (it holds the lock until it is
     * journaled, and [writeNewVersion] then reads a seq that includes it) or after the write (it waits for the lock the write holds); it is never in the
     * written file with a seq that does not cover it.
     *
     * **If the journal write throws** after the edit was applied, the edit would exist only in the open document. So the document is reopened from its
     * base with the journal replayed **while this call still holds the reload lock** (a write that is already waiting for the lock cannot get in first and
     * write the unjournaled edit): the edit is gone from the picture and from every later Save, and the exception reaches the caller to show the failure.
     *
     * It refuses with a [DocumentReadOnlyException] while the document is [readOnly].
     */
    suspend fun applyEdit(op: EditOp, apply: suspend (DocumentHandle) -> Unit): EditJournalEntry =
        edit { Planned(op, apply) { remember(op) } }!!

    /**
     * The user's Delete of the annotation [id] (SH-06, the eraser): the engine is asked, in the same step that applies the delete, for the annotation's object number and its place in the page's
     * `/Annots` list, and the journaled [EditOp.DeleteAnnotation] carries them, so its opposite can put the same object back at the same place (cycle 55). Throws
     * [AnnotationNotFoundException] when there is no such annotation; an edit like any other (waits during a manual Save, refuses while read-only).
     */
    suspend fun deleteAnnotation(id: AnnotationId): EditJournalEntry = edit { handle ->
        val info = engine.annotation(handle, id) ?: throw AnnotationNotFoundException(id)
        if (info.objectNumber <= 0 || info.indexOnPage < 0) throw IOException("The engine did not say where the annotation $id is")
        val op = EditOp.DeleteAnnotation(info.page, id, info.objectNumber, info.indexOnPage)
        Planned(op, { engine.applyOp(it, op, annotationObjects) }) { remember(op) }
    }!!

    /** What the document says about its forms (F-50): an AcroForm, an XFA kind ([FormInfo]). A document that is not a PDF has none. */
    suspend fun formInfo(): FormInfo = withEngine { engine.formInfo(it) }

    /** The fillable fields of [page] now, in the page's own order (see [PdfEngine.formFields]). Empty for a page with none. */
    suspend fun formFields(page: Int): List<FormField> = withEngine { engine.formFields(it, page) }

    /**
     * The person's entry in a field (F-50, WO-21): sets [field] of [page] to [value] and journals it as [EditOp.SetField], so it is saved, replays after a restart, and **undoes and redoes** with the rest
     * of the history (F-45). **What the field held is read from the engine in the same step**, so the entry's opposite puts exactly that back. Returns null when the field already holds [value] (nothing
     * changed, nothing journaled). Throws an `IOException` (nothing changed, nothing journaled) when the field is not on the page, is read-only, the text is longer than its limit or [value] is not one of
     * its choices; use [FormFields.fit] first to keep what fits and tell the person why. An edit like any other: it waits during a manual Save and refuses while the document is read-only.
     * [alsoOn] are the other pages with a box of the field (K27): they are drawn again after the entry, its undo and its redo, as the page is ([EditOp.SetField.alsoOn]).
     */
    suspend fun setField(page: Int, field: FormFieldId, value: String, alsoOn: List<Int> = emptyList()): EditJournalEntry? = edit { handle ->
        val now = engine.formFields(handle, page).firstOrNull { it.id == field } ?: throw IOException("There is no field $field on page ${page + 1}")
        if (now.value == value) return@edit null
        val op = EditOp.SetField(page, field, now.value, value, alsoOn.filter { it != page }.distinct())
        Planned(op, { engine.applyOp(it, op, annotationObjects) }) { remember(op) }
    }

    /** One edit as [edit] runs it: the [op] to journal, how to [apply] it to the live document, and what to do once it is journaled. */
    private class Planned(val op: EditOp, val apply: suspend (DocumentHandle) -> Unit, val afterJournaled: () -> Unit)

    /**
     * [applyEdit]'s loop. [plan] is asked **inside the reload lock**, after the checks, with the live handle, what to apply (null: nothing to do, the result is null), so undo and redo read the history
     * (and a delete reads the engine's object number and place) at the moment the edit is made, not before a wait that a Discard may have ended (WO-17).
     */
    private suspend fun edit(drainFirst: Boolean = false, plan: suspend (DocumentHandle) -> Planned?): EditJournalEntry? {
        while (true) {
            awaitNoSave() // outside the reload lock: the save's own swap needs that lock
            // After that wait, not before: a drain is skipped while a save that locks editing runs (the queued edits wait for it), so an Undo made then drains once the save is over (WO-20 round 3)
            if (drainFirst) drainPendingEdits()
            var nothingToDo = false
            val entry = reloadLock.withLock {
                // The second guard: a manual Save may have started between the wait above and getting the lock. Then wait again (outside the lock).
                if (_saveInProgress.value) return@withLock null
                val current = live ?: throw IllegalStateException("No document is open")
                if (_state.value !is SessionState.Open) throw IllegalStateException("No document is open")
                refuseIfReadOnly()
                val planned = plan(current.handle)
                if (planned == null) {
                    nothingToDo = true
                    return@withLock null
                }
                try {
                    applyAndJournal(planned, current)
                } finally {
                    // Every edit tells the viewer which pages it changed, whatever the caller does (the viewer draws a page again only when its count moves, or the document's
                    // revision): so no tool can forget it (a typed signature placed through the placer was saved and journaled but never drawn, found by the page-flash review).
                    // Also when the edit or its journal write failed: a failed write reopens the document, and the pictures must follow what the document shows now.
                    for (page in planned.op.pages) pageChanged(page)
                }
            }
            if (entry != null) return entry
            if (nothingToDo) return null
        }
    }

    /** Applies [planned] to the live document and journals it (under the reload lock); [Planned.afterJournaled] runs only when both worked. */
    private suspend fun applyAndJournal(planned: Planned, current: Live): EditJournalEntry {
        planned.apply(current.handle)
        val journaled = try {
            edits.append(planned.op)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The edit is in the open document but not in the journal. Left there, a Save would write it into the file with no mark to say so,
            // and a restart would lose it. So the document is reopened from its base and the journal replayed, here, under the lock we hold: a
            // write that queued for the lock meanwhile then finds the reopened document, never this edit. The caller shows the failure.
            withContext(NonCancellable) { reloadLocked(current.generation) }
            throw e
        }
        planned.afterJournaled()
        return journaled
    }

    // ---------------------------------------------------------------- undo and redo (F-45)

    /** The operations the user made and has not undone, oldest first; at most [MAX_HISTORY]. Read and changed only under the reload lock (close and Discard hold it too). */
    private val undoStack = ArrayDeque<EditOp>()

    /** The operations undone and not yet redone, the last undone last. A new edit empties it. */
    private val redoStack = ArrayDeque<EditOp>()

    private val _canUndo = MutableStateFlow(false)
    private val _canRedo = MutableStateFlow(false)

    /** True when [undo] has something to undo. */
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    /** True when [redo] has something to redo. */
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private fun publishHistory() {
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
    }

    private fun forgetHistory() {
        undoStack.clear()
        redoStack.clear()
        publishHistory()
    }

    private fun pushUndo(op: EditOp) {
        undoStack.addLast(op)
        while (undoStack.size > MAX_HISTORY) undoStack.removeFirst()
    }

    /**
     * A new edit by the user: it can be undone, and what was undone before it can no longer be redone. An edit that cannot be undone (the M1 highlight, an unreadable line) ends the history
     * instead: undo must never step over it to something older.
     */
    private fun remember(op: EditOp) {
        redoStack.clear()
        if (op.isUndoable) pushUndo(op) else undoStack.clear()
        publishHistory()
    }

    /**
     * Undoes the last operation (F-45): the **opposite** operation is applied and appended to the journal like any edit. An add's opposite is a delete of its object (the number and the place
     * are read from the engine now); a delete's is the restore of the same object; a move goes back; a recolour takes the old colour. Returns its journal entry, or null when there is nothing
     * to undo. It is an edit like any other: it waits while a manual Save runs and refuses with [DocumentReadOnlyException] while the document is read-only. The history lives in this session, so
     * it survives a fold, an unfold and a resize; it ends when the document is closed or the process dies, and a Discard empties it. **If the annotation to change is gone (another app changed the
     * file), the history ends** and [AnnotationNotFoundException] is passed on.
     */
    suspend fun undo(): EditJournalEntry? = edit(drainFirst = true) { handle ->
        val op = undoStack.lastOrNull() ?: return@edit null
        val addedId = when (op) {
            is EditOp.AddMarkup -> op.id
            is EditOp.AddInk -> op.id
            is EditOp.AddTypedSignature -> op.id
            else -> null
        }
        val found = if (addedId == null) null else engine.annotation(handle, addedId)
        if (addedId != null && found == null) {
            forgetHistory() // the annotation this add made is not in the document any more
            throw AnnotationNotFoundException(addedId)
        }
        val inverse = op.opposite(found)
        if (inverse == null) {
            forgetHistory()
            return@edit null
        }
        Planned(inverse, applyOrEndHistory(inverse)) {
            undoStack.removeLast()
            redoStack.addLast(inverse) // what was journaled: its opposite is what redo does
            publishHistory()
        }
    }

    /**
     * Does again what [undo] undid: the **opposite of the undo's entry** is appended to the journal (so the redo of an undone add is the restore of the same object: a second object with the
     * same name is never made). Returns its entry, or null when there is nothing to redo. Same rules as [undo].
     */
    suspend fun redo(): EditJournalEntry? = edit(drainFirst = true) {
        val undone = redoStack.lastOrNull() ?: return@edit null
        val again = undone.opposite()
        if (again == null) {
            forgetHistory()
            return@edit null
        }
        Planned(again, applyOrEndHistory(again)) {
            redoStack.removeLast()
            pushUndo(again)
            publishHistory()
        }
    }

    private fun applyOrEndHistory(op: EditOp): suspend (DocumentHandle) -> Unit = { handle ->
        try {
            engine.applyOp(handle, op, annotationObjects)
        } catch (e: AnnotationNotFoundException) {
            forgetHistory() // what the history says is in the document is not there any more; it cannot go on
            throw e
        }
    }

    /**
     * Closes the document and releases this session's hold on the engine. A reload that the engine's death started is cancelled. The reopens that a failed
     * edit ([applyEdit]) and a Discard start while they hold the reload lock run to the end under [NonCancellable], so a cancelled caller cannot leave an
     * unjournaled edit in a live document; they see the closed flag before and between their engine calls and give up there, so [close] waits at most for the
     * call in flight (bounded by the engine's deadlines). No reload can bring the document back.
     */
    suspend fun close() {
        closed = true // a running reload sees this and stops, so it does not hold the locks for long
        // A reload that is waiting for a hung engine is cancelled, not waited for: close returns without sitting out the engine's deadlines.
        for (job in reloadJobs.toList()) job.cancel()
        lifecycleLock.withLock {
            reloadLock.withLock {
                watcher?.cancel()
                watcher = null
                _state.value = SessionState.Closed
                openingPicture = null
                _wasRepaired.value = false
                source = null
                pendingSource = null
                password = null
                setHeldBack(emptyList(), readOnly = false)
                _fileReadOnly.value = false
                refreshReadOnly()
                forgetHistory()
                annotationObjects.clear()
                pageSizes.clear()
                pageLinks.clear()
                val old = live
                live = null
                if (old != null) closeQuietly(old.handle)
            }
        }
    }

    // ---------------------------------------------------------------- engine restart

    private fun startWatcher() {
        if (watcher?.isActive == true) return
        // UNDISPATCHED: the collection is subscribed before open() returns, so a death right after it is not missed.
        watcher = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            engine.events.collect { event ->
                if (event is EngineEvent.Died && event.epoch == epoch) reload(observedGeneration = generation)
            }
        }
    }

    /**
     * Runs [call] with the handle once the document is open, and once more if it has to:
     * - if the engine dies during it, the session reloads and the call runs again with the new handle;
     * - if the call fails and the live handle is **no longer the one it used** (a [swapBase] closed that handle between reading it and the engine
     *   answering, so the engine says "no such document"), the call runs again with the new handle. Without this a tile requested right at "Saved"
     *   stays blank until its page leaves the screen and comes back, because nothing in the viewer's effect changes on a swap.
     * A failure with an unchanged handle is a real failure and is passed on.
     */
    private suspend fun <T> withEngine(call: suspend (DocumentHandle) -> T): T {
        var last: IOException? = null
        repeat(ATTEMPTS) {
            awaitOpen()
            val current = live ?: throw IllegalStateException("No document is open")
            try {
                return call(current.handle)
            } catch (e: EngineDiedException) {
                last = e
                reload(current.generation)
            } catch (e: IOException) {
                if (live?.handle == current.handle) throw e
                last = e // the document was swapped under the call: try again with the new handle
            }
        }
        throw last ?: EngineDiedException()
    }

    private suspend fun awaitOpen() {
        when (val s = _state.first { it is SessionState.Open || it is SessionState.Failed || it is SessionState.Closed || it is SessionState.NeedsPassword }) {
            is SessionState.Open -> Unit
            is SessionState.Failed -> throw IOException("The document is not open: ${s.reason}")
            else -> throw IllegalStateException("No document is open")
        }
    }

    /**
     * Starts a new engine process and reopens the same file. Does nothing if generation [observedGeneration] was already replaced
     * (another caller reloaded first), so several waiting calls cause one reload. It runs in the session's scope: a caller that is
     * cancelled (a page scrolled away) does not stop it half way.
     */
    private suspend fun reload(observedGeneration: Int) {
        val job = scope.async { reloadNow(observedGeneration) }
        reloadJobs += job
        job.invokeOnCompletion { reloadJobs -= job }
        job.await()
    }

    /**
     * Runs the edit layer's hook for a reloaded (or swapped-to) document, giving it the entries [entries] reads. Returns what it threw (a cancellation is
     * passed on, not returned), or null. If the hook is not set, the entries are not even read.
     */
    private suspend fun runReloadHook(handle: DocumentHandle, entries: suspend () -> List<EditJournalEntry>): Throwable? {
        val hook = reloadHook ?: return null
        return try {
            hook.onReloaded(handle, entries())
            null
        } catch (e: CancellationException) {
            closeQuietly(handle)
            throw e
        } catch (e: Exception) {
            e
        }
    }

    /**
     * Replays the entries onto a new [handle] through the hook, bounded by [REPLAY_TIMEOUT_MILLIS]. True when there is nothing to do (no hook) or it
     * worked. On a failure or a timeout the new handle is closed and this returns false; a cancellation closes it and is passed on. Moves no mark.
     */
    private suspend fun replayOrClose(handle: DocumentHandle, entries: suspend () -> List<EditJournalEntry>): Boolean {
        if (reloadHook == null) return true
        var replayed = false
        lastReplayFailure = null
        try {
            withTimeoutOrNull(REPLAY_TIMEOUT_MILLIS) {
                val failure = runReloadHook(handle, entries)
                lastReplayFailure = failure
                replayed = failure == null
            }
        } catch (e: CancellationException) {
            closeQuietly(handle)
            throw e
        }
        if (!replayed) closeQuietly(handle)
        return replayed
    }

    private suspend fun reloadNow(observedGeneration: Int) {
        reloadLock.withLock { reloadLocked(observedGeneration) }
    }

    /** The reload itself, for a caller that already holds [reloadLock] (the reload lock is not re-entrant). */
    private suspend fun reloadLocked(observedGeneration: Int) {
        run {
            if (closed || generation != observedGeneration) return
            val current = _state.value
            val pages = (current as? SessionState.Open)?.pageCount ?: (current as? SessionState.Reloading)?.pageCount ?: return
            val src = source ?: return
            _state.value = SessionState.Reloading(pages)
            repeat(RELOAD_TRIES) { attempt ->
                if (closed) return
                try {
                    when (val r = engine.open(src, password, hint, wantedLayout)) {
                        is OpenResult.Opened -> {
                            if (closed) {
                                closeQuietly(r.handle)
                                return
                            }
                            // The edit layer gets its turn while the state is still Reloading: it puts the unsaved edits back into the new document.
                            val hookFailure = runReloadHook(r.handle) { entriesForTheReload() }
                            if (hookFailure != null || closed) {
                                closeQuietly(r.handle)
                                live = null
                                _wasRepaired.value = false
                                if (!closed) _state.value = SessionState.Failed(CannotOpenReason.Unknown)
                                return
                            }
                            val previous = live
                            epoch = r.epoch
                            generation++
                            live = Live(r.handle, generation)
                            annotationObjects.keepOnly(r.handle)
                            _wasRepaired.value = r.wasRepaired
                            _reloads.value = _reloads.value + 1
                            // a re-layout was under way when the engine died: the place is in the old layout's pages, so it is found again by the restore rule (round 2, the reviewer's NIT-3)
                            val remap = pendingRemap
                            if (remap != null && r.kind == DocumentKind.Flowing && remap.layout != wantedLayout) {
                                val page = try { flowPage(r.handle, remap.position, remap.anchor, remap.page, remap.pages, r.pageCount) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                                if (page != null) _place.value = _place.value.copy(page = page, centerY = 0f)
                                pendingRemap = null
                            }
                            _state.value = SessionState.Open(r.pageCount)
                            // A reload after a dead engine has nothing to close (its handles went with it); a reload on a living engine (after a journal
                            // write failed) must let go of the document it replaces. Closing an invalid handle does nothing.
                            if (previous != null && previous.handle != r.handle) closeQuietly(previous.handle)
                            return
                        }
                        OpenResult.NeedsPassword, OpenResult.WrongPassword -> {
                            // cannot happen for a file that opened before; treat it as a failed reload
                            _state.value = SessionState.Failed(CannotOpenReason.Unknown)
                            return
                        }
                        is OpenResult.Failed -> Unit
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // an engine that stopped again, or a file that cannot be read now: fall through to the retry
                }
                if (attempt < RELOAD_TRIES - 1) delay(retryDelayMillis)
            }
            if (!closed) _state.value = SessionState.Failed(CannotOpenReason.Unknown)
        }
    }

    companion object {
        const val RETRY_DELAY_MILLIS = 300L
        private const val ATTEMPTS = 2

        /** A flowing document's place note keeps the first words of the page: at most this many, each cut to [ANCHOR_WORD_CHARS] letters. */
        private const val ANCHOR_WORDS = 8
        private const val ANCHOR_WORD_CHARS = 40

        /** The words are searched on the estimate's page and this many pages either side of it, inside the chapter (F-98: "within a couple of pages"). */
        private const val ANCHOR_REACH_PAGES = 3

        /** The most a search for the noted words takes at open (the place is then by proportion). */
        private const val ANCHOR_SEARCH_MILLIS = 3_000L

        /** A search that finds this many pages in a row it cannot read ends, cut short: the engine is in trouble, and reading on would only restart it again and again. */
        const val MAX_FAILED_PAGES_IN_A_ROW = 3
        private const val RELOAD_TRIES = 3

        /** The longest a swap waits for the edit layer's replay (ESTIMATE; the engine calls inside have their own deadlines). */
        const val REPLAY_TIMEOUT_MILLIS = 60_000L

        /** How many edits [DocumentSession.undo] can go back (F-45 asks for at least 100); the oldest is forgotten first. */
        const val MAX_HISTORY = 100

        /** How long an Undo, a Redo or a Save waits for the queued edits of a tool (see [registerEditDrain]) before it goes on without them. */
        const val DRAIN_LIMIT_MILLIS = 10_000L

        /** Told (owner, how long it waited in milliseconds) each time a drain is given up; the app logs it. One for the process, set once at start. */
        @Volatile var onDrainGivenUp: ((owner: Any, waitedMillis: Long) -> Unit)? = null
    }
}

/**
 * One step of [DocumentSession.search]: the hits of the page just searched and how far the search has got (F-30, WO-15).
 *
 * @property hits the new hits of the page just searched (empty for a page without any); the caller keeps the list it is building.
 * @property pagesSearched how many pages are done, counting from the first; [pageCount] is how many there are, so "page 120 of 1,000" is [pagesSearched] of [pageCount].
 * @property finished true on the last update of a search.
 * @property anyText true once a page with text was read: when a **finished** search says false, the document has no searchable text ("This document has no searchable text").
 * @property cutShort true when some pages could not be searched or had more hits than the engine sends: what was found is right, but there may be more.
 */
data class SearchUpdate(
    val hits: List<com.tworabbitssoftware.foldmark.core.model.SearchHit>,
    val pagesSearched: Int,
    val pageCount: Int,
    val finished: Boolean,
    val anyText: Boolean,
    val cutShort: Boolean,
)

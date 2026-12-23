// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.runtime.CompositionLocalProvider
import com.tworabbitssoftware.foldmark.core.model.isPicture
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.pointerInput
import com.tworabbitssoftware.foldmark.feature.ink.StylusOfferDialog
import com.tworabbitssoftware.foldmark.feature.ink.InkBackGestureBand
import com.tworabbitssoftware.foldmark.feature.forms.FormsLayer
import com.tworabbitssoftware.foldmark.feature.viewer.BookmarkController
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsButton
import com.tworabbitssoftware.foldmark.feature.viewer.LocalVolumeKeys
import com.tworabbitssoftware.foldmark.feature.viewer.VolumeKeyGate
import com.tworabbitssoftware.foldmark.feature.viewer.bookmarkMenuRow
import com.tworabbitssoftware.foldmark.feature.viewer.rememberSidePanel
import com.tworabbitssoftware.foldmark.feature.viewer.avoidingFold
import com.tworabbitssoftware.foldmark.feature.viewer.rememberWindowClass
import com.tworabbitssoftware.foldmark.feature.viewer.DocumentMenuButton
import com.tworabbitssoftware.foldmark.feature.viewer.DocumentTopBar
import com.tworabbitssoftware.foldmark.feature.viewer.ZoomState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.PdfMime
import com.tworabbitssoftware.foldmark.feature.viewer.OfficeNoticeMemory
import com.tworabbitssoftware.foldmark.feature.viewer.TextSizeSetting
import com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.DocumentKind
import com.tworabbitssoftware.foldmark.core.model.TextSize
import com.tworabbitssoftware.foldmark.core.model.FileFormats
import com.tworabbitssoftware.foldmark.core.model.PageColors
import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.data.files.PersistableGrant
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryController
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryHost
import com.tworabbitssoftware.foldmark.feature.search.HandleSpan
import com.tworabbitssoftware.foldmark.feature.search.MenuPlacement
import com.tworabbitssoftware.foldmark.feature.search.ResultsPanelWidth
import com.tworabbitssoftware.foldmark.feature.search.SearchButton
import com.tworabbitssoftware.foldmark.feature.search.SearchPanels
import com.tworabbitssoftware.foldmark.feature.search.SearchResultsBar
import com.tworabbitssoftware.foldmark.feature.search.SearchResultsList
import com.tworabbitssoftware.foldmark.feature.search.AndroidLookUpApps
import com.tworabbitssoftware.foldmark.feature.search.LookUpController
import com.tworabbitssoftware.foldmark.feature.search.LookUpSheet
import com.tworabbitssoftware.foldmark.feature.search.SearchTopBar
import com.tworabbitssoftware.foldmark.feature.search.SearchView
import com.tworabbitssoftware.foldmark.feature.search.SelectionMenu
import com.tworabbitssoftware.foldmark.feature.search.chooseMenuPlacement
import com.tworabbitssoftware.foldmark.feature.search.menuTopOf
import com.tworabbitssoftware.foldmark.feature.search.pickLookUp
import com.tworabbitssoftware.foldmark.feature.search.showsResultsBeside
import com.tworabbitssoftware.foldmark.feature.search.standardSelectionActions
import com.tworabbitssoftware.foldmark.feature.viewer.CannotOpenDialog
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningScreen
import com.tworabbitssoftware.foldmark.feature.viewer.PasswordDialog
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerScreen
import com.tworabbitssoftware.foldmark.feature.viewer.rememberBarsBottomPx
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.LocalRefreshInput
import com.tworabbitssoftware.foldmark.ui.design.LocalRefreshWindow
import com.tworabbitssoftware.foldmark.ui.design.SystemBarsLook
import com.tworabbitssoftware.foldmark.ui.design.clearOfSystemBars
import com.tworabbitssoftware.foldmark.ui.design.isDark
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The one Activity. The system may recreate it at any time (fold, rotate, resize); everything that must survive lives in
 * the app process ([FoldmarkApp]): the document session, the place and the picture cache.
 *
 * M1a keeps this thin: Home and the password question are stubs, and WO-2 replaces file access.
 */
@Suppress("DEPRECATION") // the constant is deprecated from Android 11 on, and used only before it
private const val RESIZE_FOR_KEYBOARD = android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE

class MainActivity : ComponentActivity() {
    private val app get() = application as FoldmarkApp

    /** NFR-14: the screen's highest refresh rate while anything moves, nothing at rest (RefreshRate.kt). */
    internal val refresh by lazy { RefreshRateController(this) }

    /**
     * F-24 ("Volume keys turn pages", 0.9.3): the volume keys are offered to this gate before anything else. It keeps, **per key code, whether this Activity took the down** (so a press is taken whole, whatever the
     * viewer's registration is by the up), and the viewer registers itself with it while it is in front. The setting is read from the settings in memory; the phone's state is read at each press.
     */
    internal val volumeKeys by lazy { VolumeKeyGate(AndroidVolumeKeyFacts(this) { app.settings.state.value.volumeKeys }) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A file asked for in the launching Intent (only a debug build's tests do this) is opened once, not again after a rebuild.
        if (savedInstanceState == null) {
            openFromLaunch(intent)
        } else if (app.sessions.peek(WINDOW_KEY) == null) {
            // Android closed the app while it was in the background and the user is back: no session survived, but the document's address did.
            app.restoreDocument(WINDOW_KEY)
        }
        // K7: Android's start-up screen is dark while the page colours are Night or Dim (Android 13 and later; SplashTheme.kt). The settings are read from their file at once, so the first value is the stored one.
        lifecycleScope.launch { app.settings.state.map { it.pageColors != PageColors.Normal }.distinctUntilChanged().collect { SplashTheme.apply(this@MainActivity, it) } }
        // (The framework's own title bar, "Foldmark" over Home, Settings and Help, is outside Compose: the window's theme gives it Inter, res/values/themes.xml.)
        setContent {
            // the colours follow the settings (S-06): light or dark (the phone's, or the one chosen) and the colour theme; a change applies at once
            val look by app.settings.state.collectAsStateWithLifecycle()
            val dark = isDark(look.colourMode)
            FoldmarkTheme(darkTheme = dark, theme = look.colourTheme) {
                ReportingScrolls(refresh.onInput) {
                    // a keyboard's own action (search, Go) is another input the window never sees
                    // and a menu is a window of its own, which gets the request too (K5)
                    CompositionLocalProvider(LocalRefreshInput provides refresh.onInput, LocalRefreshWindow provides refresh.onWindow, LocalVolumeKeys provides volumeKeys) {
                        SystemBarsLook(dark)
                        Root()
                    }
                }
            }
        }
        refresh.attach()
        showRefreshRequestLine(this, refresh) // the "Refresh request" line for the instrumented tests only (src/diagnostic); empty in the store build (src/release)
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        refresh.touch(ev) // before the app handles it: the request is made at the first touch down, before a drag or a stroke has moved
        return super.dispatchTouchEvent(ev)
    }

    // Android's own public method; Lint objects because androidx.core overrides it too and marks its override as for its own libraries
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        refresh.key(event)
        // F-24: a volume key is taken whole or not at all (VolumeKeyGate); what it does not take goes on as before
        if (volumeKeys.onKey(event.keyCode, event.action, event.repeatCount)) return true
        return super.dispatchKeyEvent(event)
    }

    /** F-24: the keys that were down when the window lost the focus will not send their ups here. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus) volumeKeys.reset()
        super.onWindowFocusChanged(hasFocus)
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean {
        // the mouse wheel and a trackpad's scroll; not a hovering pen or mouse, which would hold the rate up over a still page
        if (ev.actionMasked == android.view.MotionEvent.ACTION_SCROLL) refresh.request.input()
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromLaunch(intent)
    }

    /**
     * What may start a document from outside is deliberately narrow.
     *
     * - `intent.data` is **not** read: any other app could send this exported Activity an address and make Foldmark read it with its own rights.
     *   Only an `ACTION_VIEW` for a PDF ("Open with", `content://` only) or an `ACTION_SEND` (share) opens a file from outside; the app copies it on arrival.
     * - A debuggable build reads one extra, [EXTRA_DEBUG_OPEN_URI], which its tests use: the debug build, and the TESTED phoneTest build, which is made debuggable only with
     *   -PfoldmarkTestedBuildType=phoneTest, for the instrumented suites (app/build.gradle.kts). The phoneTest APK that the testers get and the release builds are not debuggable and never read it.
     *   The same scheme rule applies: [FoldmarkApp.openDocument] refuses every address that is not `content://`.
     */
    private fun openFromLaunch(launch: Intent?) {
        // "Open with" and share: a content address with a temporary grant. The app copies it on arrival and works on its private copy (F-02).
        when (launch?.action) {
            Intent.ACTION_VIEW -> launch.data?.let { app.openDocument(WINDOW_KEY, it, arrival = true) }
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(launch, Intent.EXTRA_STREAM, Uri::class.java)?.let { app.openDocument(WINDOW_KEY, it, arrival = true) }
        }
        if (!isDebugBuild) return
        val text = launch?.getStringExtra(EXTRA_DEBUG_OPEN_URI) ?: return
        val uri = text.toUri()
        // The flag stands in for "the file came from Home", which does not exist yet (WO-10): D-04 then offers Pick another file as its main action.
        app.openDocument(WINDOW_KEY, uri, openedFromHome = launch.getBooleanExtra(EXTRA_DEBUG_OPENED_FROM_HOME, false)) // the app refuses every address that is not content://
    }

    private val isDebugBuild: Boolean get() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    /** The small place note is written whenever the app goes to the background (technical-approach section 6), off the main thread. */
    override fun onStop() {
        volumeKeys.reset()
        app.saveNote(WINDOW_KEY)
        // Save automatically: when leaving (a no-op while it is off). Not when the Activity is only being rebuilt (a rotation, a fold): that is not leaving (the reviewer's F-5)
        if (!isChangingConfigurations) app.appScope.launch { app.saveAutomaticallyWhenLeaving(WINDOW_KEY) }
        refresh.request.stop()
        super.onStop()
    }

    /** The Activity is going away for good (not a fold or a rotation): a picker that was open will never deliver its result, so its request ends. */
    override fun onDestroy() {
        if (isFinishing) app.pickerRequests(WINDOW_KEY).cancelAll()
        refresh.detach()
        super.onDestroy()
    }

    @Composable
    private fun Root() {
        val session by app.sessionOf(WINDOW_KEY).collectAsStateWithLifecycle()
        // ONE system picker for "open a file" (the WO-7 merge note, `onOpenAnother`): Home's Open file and D-04's Pick another file both use it, and a file picked
        // here is opened FROM HOME (D-04 then offers Pick another file; Back goes back to Home).
        val picker = rememberLauncherForActivityResult(PersistableOpenDocument()) { uri -> if (uri != null) openPicked(app, WINDOW_KEY, uri) }
        // the picker offers exactly the types the app opens (F-98): a PDF and the table of other types, never a wildcard
        val openAnother = { picker.launch(FileFormats.acceptedMimeTypes.toTypedArray()) }
        val current = session
        // The copy of a file to this phone happens BEFORE there is a session (Home's opens too): Home's own card shows its size progress, as WO-7's card does for a
        // session. A short copy shows nothing (no flash): the card comes after a moment.
        val copy by app.copyProgressOf(WINDOW_KEY).collectAsStateWithLifecycle()
        var copyCardDue by remember { mutableStateOf(false) }
        LaunchedEffect(copy != null) {
            if (copy == null) {
                copyCardDue = false
            } else {
                delay(COPY_CARD_DELAY_MILLIS)
                copyCardDue = true
            }
        }
        val settingsShown by app.settings.shown.collectAsStateWithLifecycle()
        val helpShown by app.help.stack.collectAsStateWithLifecycle()
        val arriving by app.arrivingOf(WINDOW_KEY).collectAsStateWithLifecycle()
        if (helpShown.isNotEmpty()) {
            HelpHost(app) // S-09 takes the window's place (over Settings, if that is where it was opened from); the document (if any) stays open in its session, and Back returns to it
        } else if (settingsShown) {
            SettingsHost(app) // S-06 takes the window's place; the document (if any) stays open in its session, and Back returns to it
        } else if (current == null) {
            if ((copyCardDue && copy != null) || arriving) {
                val shownCopy = copy.takeIf { copyCardDue }
                OpeningScreen(app.displayName(WINDOW_KEY), shownCopy?.doneBytes, shownCopy?.totalBytes, onCancel = { app.cancelOpening(WINDOW_KEY) }, providerName = app.providerName(WINDOW_KEY), pageColors = openingPageColors(app.displayName(WINDOW_KEY)))
            } else {
                HomeHost(app, WINDOW_KEY, onPickFile = openAnother) // S-01 Home (WO-10): the recent list and its actions
            }
        } else {
            // One composition per session: a new document never inherits the scroll position of the old one.
            key(current) { DocumentScreen(current, onOpenAnother = openAnother) }
        }
    }

    /**
     * The page colours of the "Opening…" screen (F-20): the app's setting, from memory. A picture shows Night as Dim, as its pages will; before the file is open only its name says what it is.
     */
    @Composable
    private fun openingPageColors(fileName: String): PageColors =
        app.settings.state.collectAsStateWithLifecycle().value.pageColors.shownFor(FileFormats.formatOf(FormatHint(null, fileName)) ?: DocumentFormat.Pdf)

    /**
     * "Keep screen on while reading" (F-99): the window's keep-screen-on flag, set only while [on] and the Activity is started, and cleared when either ends or this leaves the composition (the viewer left the
     * window). It is the window's own flag: no WAKE_LOCK, no permission; it never wakes the screen and the power button still turns it off. A rebuilt Activity (a turn, a fold) sets it again by composing.
     * The start and the stop come from a lifecycle observer, which the Activity calls at once: not through a recomposition, which waits for a frame, and the frames pause when the Activity stops (the review's
     * MIN-1 of rq-decd45e2b3ff: the flag stayed set in the background).
     */
    @Composable
    private fun KeepScreenOn(on: Boolean) {
        val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        DisposableEffect(on, this) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_START -> if (on) window.addFlags(flag)
                    androidx.lifecycle.Lifecycle.Event.ON_STOP -> window.clearFlags(flag)
                    else -> Unit
                }
            }
            // an observer added to a started Activity is told ON_START at once (the lifecycle brings it up to the current state), so the flag is set here too
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                window.clearFlags(flag)
            }
        }
    }

    @Composable
    private fun DocumentScreen(session: DocumentSession, onOpenAnother: () -> Unit) {
        val state by session.state.collectAsStateWithLifecycle()
        val copy by session.copyProgress.collectAsStateWithLifecycle()
        val name = app.displayName(WINDOW_KEY)
        val scope = rememberCoroutineScope()
        // While a password is being tried the session is Opening; the dialog stays up meanwhile (it is not replaced by the loading screen and back).
        var asked by remember(session) { mutableStateOf(false) }
        var lastWrong by remember(session) { mutableStateOf(false) }
        var failedAttempts by remember(session) { mutableIntStateOf(0) }
        if (state is SessionState.NeedsPassword) {
            asked = true
            lastWrong = (state as SessionState.NeedsPassword).wrong
        } else if (state !is SessionState.Opening) {
            asked = false
        }
        // F-99: the screen stays on while the viewer is in front (its dialogs, sheets and cards too), never on Home, Settings or Help, which take its place
        KeepScreenOn(app.settings.state.collectAsStateWithLifecycle().value.keepScreenOn && state != SessionState.Closed)
        when (val s = state) {
            is SessionState.NeedsPassword, SessionState.Opening -> if (asked) {
                PasswordDialog(
                    fileName = name,
                    wrong = lastWrong,
                    restoring = app.isRestoring(WINDOW_KEY),
                    busy = s is SessionState.Opening,
                    failedAttempts = failedAttempts,
                    draft = com.tworabbitssoftware.foldmark.feature.viewer.PasswordDrafts.of(WINDOW_KEY),
                    // The password stays in the session's memory only: it is passed on here and not kept.
                    onSubmit = { password ->
                        scope.launch {
                            try {
                                if (session.submitPassword(password) !is OpenResult.Opened) failedAttempts++
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // the session shows the failure as its state; nothing here may close the app
                            }
                        }
                    },
                    onCancel = { app.closeDocument(WINDOW_KEY) },
                )
            } else {
                OpeningScreen(name, copy?.doneBytes, copy?.totalBytes, onCancel = { app.cancelOpening(WINDOW_KEY) }, providerName = app.providerName(WINDOW_KEY), pageColors = openingPageColors(name))
            }
            is SessionState.Failed -> CannotOpenDialog(
                fileName = name,
                reason = s.reason,
                typeName = s.typeName, // D-04 names the type the app was told (F-98)
                openedFromHome = app.isOpenedFromHome(WINDOW_KEY),
                onClose = { app.closeDocument(WINDOW_KEY) },
                onPickAnother = {
                    app.closeDocument(WINDOW_KEY)
                    onOpenAnother()
                },
            )
            // a new document's session before its open has begun: Home, unless the file is arriving from outside
            SessionState.Closed -> if (app.arrivingOf(WINDOW_KEY).collectAsStateWithLifecycle().value) {
                OpeningScreen(name, null, null, onCancel = { app.cancelOpening(WINDOW_KEY) }, pageColors = openingPageColors(name))
            } else {
                HomeHost(app, WINDOW_KEY, onPickFile = onOpenAnother)
            }
            else -> {
                val metrics = resources.displayMetrics
                val viewerState = app.viewerStates.getOrCreate(WINDOW_KEY, metrics.widthPixels, metrics.heightPixels)
                // D-06 asks (or not) by the stored S-06 row "Ask before opening web links" (F-15), taken from memory at the tap: the store keeps it current, so no file is read on a tap
                viewerState.askBeforeOpeningWebLinks = { app.home.prefs.askBeforeLinksNow }
                val controller = app.recoveryOf(WINDOW_KEY)
                // S-04 (F-30): the search of this document, kept in the app so a fold or a rotation loses nothing
                val search = app.searchOf(WINDOW_KEY, session, viewerState)
                // SH-07 (F-31): the text selection of this document
                val selection = app.selectionOf(WINDOW_KEY, session)
                // S-03 (F-40, F-43): annotate mode of this document, kept in the app so a fold or a rotation keeps the mode, the tool and the selected annotation
                val annotate = app.annotateOf(WINDOW_KEY, session)
                // F-50 (WO-21): the forms of this document: the fields, the field being filled in, the notices; kept in the app like annotate mode
                val forms = app.formsOf(WINDOW_KEY, session)
                val formsController = forms.controller
                val formsAccent = FoldmarkTheme.colors.accent
                SideEffect { forms.overlay.accent = formsAccent }
                val annotating by annotate.active.collectAsStateWithLifecycle()
                val annotateScope = rememberCoroutineScope()
                // F-43 (cycle marks-in-reading): SH-06 and its "Mark deleted" message show in reading mode too; the message goes when the document is left (S-03's Done clears it there), not on a turn or a fold
                val annotateNotice by annotate.notice.collectAsStateWithLifecycle()
                DisposableEffect(annotate) { onDispose { if (!isChangingConfigurations) annotate.clearNotice() } }
                // SH-06 (a selected annotation) and SH-07 (selected text) both dock at the bottom and would lie over each other, and a touch at the edge of one could reach the other's controls (found by a real
                // drag that struck out text): the two selections exclude each other. Selecting text lets go of the annotation; selecting an annotation lets go of the text.
                val annotatedNow by annotate.selected.collectAsStateWithLifecycle()
                LaunchedEffect(selection.active) { if (selection.active) annotate.deselect() }
                LaunchedEffect(annotatedNow) { if (annotatedNow != null && selection.active) selection.clear() }
                // F-50 (cycle 70): a tap on a form field closes a text selection that is showing, and the field is then the active one
                // F-43 (marks-in-reading round 2, the reviewer's MIN-1): it also lets go of a mark selected in reading mode, so SH-06 and the form bar never share the bottom and no key of the field reaches the mark
                SideEffect {
                    formsController.onFieldTapped = {
                        if (selection.active) selection.clear()
                        if (!annotate.active.value) annotate.deselect()
                    }
                }
                // F-31, cycle 58 (the lead's decision): choosing the Pen, the Highlighter pen, the Eraser or a markup tool FROM THE TOOL ROW (or its shortcut) clears the text selection and closes SH-07, so no handle is
                // shown that cannot be dragged (with such a tool a one-finger drag draws or marks). The Select tool, or going back to reading, does not bring it back. It goes where the tool row and the selection meet:
                // here. Only the person's choice does it: another contribution that sets the tool switch (WO-20's tests put the Pen on with a selection standing) does not.
                SideEffect { annotate.onToolChosen = { tool -> if (tool != com.tworabbitssoftware.foldmark.core.model.ToolKind.Select) selection.clear() } }
                // Before Android 11 the keyboard only pans a window that draws under the bars (`imePadding` gets nothing there), so S-04's bottom bar would sit under it. **While S-04 is open** the window is made
                // smaller by the keyboard instead, and the page area counts the keyboard as already given room. **Not for the whole app:** a window-wide setting changed the password dialog (D-01) on Android 10.
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
                    DisposableEffect(search.open, formsController.editing) {
                        val window = this@MainActivity.window
                        val before = window.attributes.softInputMode
                        if (search.open || formsController.editing) window.setSoftInputMode(RESIZE_FOR_KEYBOARD)
                        onDispose { window.setSoftInputMode(before) }
                    }
                }
                // System Back leaves the document for Home (S-02, S-01); unsaved changes ask first (D-02), a pending save simply stays (the Home marker)
                // Back closes Contents first when it is a side panel (04, SH-01: "Back closes it"); the sheet is a window of its own and closes itself.
                // While S-04 is open Back closes its list of results first, then S-04 itself (back to S-02 at the current result); a second Back is the Back rule's.
                val sidePanel = rememberSidePanel()
                // F-50: Back, and the top bar's arrow, end the filling in of a field first (the entry is made); only a Back with nobody being filled in is the Back rule's.
                val finishFilling: () -> Unit = { annotateScope.launch { formsController.done() } }
                androidx.activity.compose.BackHandler {
                    if (viewerState.swallowsBack()) {
                        // the Back Android made from the mouse's back button, which has just acted as the jump-back control
                    } else if (app.toolOptions.shown && sidePanel) {
                        // SH-02 beside the page: Back closes it (04, SH-02: "Leaves: close, Back"); the sheet is a window of its own and closes itself
                        app.toolOptions.close()
                    } else if (selection.active) {
                        selection.clear()
                    } else if (formsController.active != null) {
                        finishFilling() // F-50: the entry is made; the next Back is the Back rule's
                    } else if (!annotating && annotate.selected.value != null) {
                        // F-43: in reading mode Back lets go of the selected mark (SH-06) first
                        annotate.deselect()
                    } else if (annotating) {
                        // S-03: Back lets go of the selected annotation (SH-06), then leaves annotate mode at the same place (a sheet is a window of its own and has closed itself)
                        if (annotate.selected.value != null) annotate.deselect() else annotate.done()
                    } else if (search.resultsOpen) {
                        search.resultsOpen = false
                    } else if (search.open) {
                        search.close()
                    } else if (viewerState.contentsOpen && sidePanel) {
                        viewerState.contentsOpen = false
                    } else {
                        leaveDocument(session, controller)
                    }
                }
                // The framework's title bar ("Foldmark") gives way to the document's own top bar while a document shows (WO-5); it comes back with Home.
                DisposableEffect(Unit) {
                    actionBar?.hide()
                    onDispose { actionBar?.show() }
                }
                val statusBarTop = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }
                androidx.compose.foundation.layout.Column(
                    Modifier.fillMaxSize().onPreviewKeyEvent { event ->
                        // F-45 / 07: Ctrl+Z undoes, Ctrl+Y and Ctrl+Shift+Z redo; in annotate mode H, U, S, V, P and E choose Highlight, Underline, Strike-out, Select, Pen and Eraser, and Delete deletes the selected annotation,
                        // when no text field has focus (the search field is the only one in this window: its letters are its own)
                        // none of these acts while a form field is being filled in (marks-in-reading round 2, MIN-1: Delete typed in the field deleted a selected mark); its keys, Ctrl+Z included, are the field's
                        if (event.type == KeyEventType.KeyDown && !search.open && !formsController.editing) {
                            val undoKey = event.isCtrlPressed && !event.isShiftPressed && event.key == Key.Z
                            val redoKey = event.isCtrlPressed && (event.key == Key.Y || (event.isShiftPressed && event.key == Key.Z))
                            if (undoKey || redoKey) {
                                annotateScope.launch { if (undoKey) annotate.undo() else annotate.redo() }
                                return@onPreviewKeyEvent true
                            }
                            // F-43 (cycle marks-in-reading): Delete deletes a mark selected in reading mode too (when the file allows changes); Menu or Shift+F10 opens "Marks on this page" for the current page,
                            // in S-02 and in S-03, when no text field has focus (the search field is closed here; a form field being filled in has the keys)
                            if (!annotating && !event.isCtrlPressed && !event.isAltPressed && event.key == Key.Delete && annotate.selected.value != null &&
                                annotate.availability() == com.tworabbitssoftware.foldmark.feature.annotate.AnnotateAvailability.Available
                            ) {
                                annotateScope.launch { annotate.deleteSelected() }
                                return@onPreviewKeyEvent true
                            }
                            val menuKey = event.key == Key.Menu || (event.isShiftPressed && event.key == Key.F10)
                            if (menuKey && annotate.availability() != com.tworabbitssoftware.foldmark.feature.annotate.AnnotateAvailability.Hidden) {
                                viewerState.marksListPage = viewerState.placeShown(session.place.value).page // K17: the page on the screen, as the pill names it
                                return@onPreviewKeyEvent true
                            }
                            if (annotating && !event.isCtrlPressed && !event.isAltPressed) {
                                val tool = when (event.key) {
                                    Key.H -> com.tworabbitssoftware.foldmark.core.model.ToolKind.Highlight
                                    Key.U -> com.tworabbitssoftware.foldmark.core.model.ToolKind.Underline
                                    Key.S -> com.tworabbitssoftware.foldmark.core.model.ToolKind.StrikeOut
                                    Key.V -> com.tworabbitssoftware.foldmark.core.model.ToolKind.Select
                                    Key.P -> com.tworabbitssoftware.foldmark.core.model.ToolKind.Pen
                                    Key.E -> com.tworabbitssoftware.foldmark.core.model.ToolKind.Eraser
                                    else -> null
                                }
                                if (tool != null) {
                                    annotate.chooseTool(tool)
                                    return@onPreviewKeyEvent true
                                }
                                if (event.key == Key.Delete && annotate.selected.value != null) {
                                    annotateScope.launch { annotate.deleteSelected() }
                                    return@onPreviewKeyEvent true
                                }
                            }
                        }
                        // Ctrl+F opens S-04 (04: "from S-02 (Search, Ctrl+F)")
                        if (event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.F) {
                            search.open()
                            true
                        } else {
                            false
                        }
                    }.pointerInput(viewerState) {
                        // the mouse's back button acts as the jump-back control while a jump can be undone (F-12, 07); the press is seen before anything below uses it
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press && event.buttons.isBackPressed && viewerState.mouseBackPressed()) event.changes.forEach { it.consume() }
                                // the button let go: the Back Android makes from it follows at once (MouseBackSwallow)
                                if (event.type == PointerEventType.Release && !event.buttons.isBackPressed) viewerState.mouseBackReleased()
                            }
                        }
                    },
                ) {
                    val readOnly by session.readOnly.collectAsStateWithLifecycle()
                    val readOnlyReason by session.readOnlyReason.collectAsStateWithLifecycle()
                    val moves by app.documentMoves.collectAsStateWithLifecycle() // a saved copy is another file: the title is the copy's name, and the keep line goes
                    val docKind by session.kind.collectAsStateWithLifecycle()
                    val awaitingAnswer by session.awaitingAnswer.collectAsStateWithLifecycle()
                    // **The text size** (F-98, SH-04): one setting for the whole app, kept after a restart. Read off the main thread; a change shows at once and is written off it.
                    var textPercent by remember { mutableIntStateOf(TextSize.DEFAULT_PERCENT) }
                    val prefsVersion by app.home.prefs.version.collectAsStateWithLifecycle()
                    LaunchedEffect(prefsVersion) { textPercent = withContext(Dispatchers.IO) { app.home.prefs.textSizePercent } }
                    val textSizeSetting = remember(textPercent) {
                        TextSizeSetting(textPercent) { chosen ->
                            textPercent = chosen
                            app.appScope.launch(Dispatchers.IO) { runCatching { app.home.prefs.textSizePercent = chosen } }
                        }
                    }
                    // **The page colours** (F-20, S-06 and SH-04): one setting for the whole app. It is taken from the settings **already in memory** (F-99's Keep screen on reads them the same way), never from the
                    // file after the screen is up, and handed to the pages **during this composition**, before they are drawn: a document opened in Night never shows a first frame in Normal (MIN-2 of
                    // rq-b973a202329e). The pages show it for this document's format (a picture file or a comic archive shows Night as Dim); a choice in the menu is shown at once and written through
                    // the settings, which follow it (and a change in Settings or "Reset all settings" comes back through them).
                    val settingsNow by app.settings.state.collectAsStateWithLifecycle()
                    var pageColorsChosen by remember { mutableStateOf(app.settings.state.value.pageColors) }
                    LaunchedEffect(settingsNow.pageColors) { pageColorsChosen = settingsNow.pageColors }
                    val docFormat by session.format.collectAsStateWithLifecycle()
                    val pageColorsShown = pageColorsChosen.shownFor(docFormat)
                    if (viewerState.pageColors != pageColorsShown) viewerState.pageColors = pageColorsShown // read below by the pages, in this same composition
                    val pageColorsSetting = remember(pageColorsChosen, docFormat) {
                        com.tworabbitssoftware.foldmark.feature.viewer.PageColorsSetting(pageColorsChosen, docFormat.isPicture) { chosen ->
                            pageColorsChosen = chosen
                            app.settings.setPageColorsFromMenu(chosen) // off the main thread, in the order of the taps (NIT-2)
                        }
                    }
                    val officeNotices = remember {
                        object : OfficeNoticeMemory {
                            override suspend fun wasShown(id: DocumentId) = app.home.officeNotices.wasShown(id)

                            override suspend fun markShown(id: DocumentId) = app.home.officeNotices.markShown(id)
                        }
                    }
                    // the reader's place is put back only when the open has finished its last steps, so the save status line above the pages is known
                    val settled by app.openSettledOf(WINDOW_KEY).collectAsStateWithLifecycle()
                    val zoom = remember(session) { ZoomState() }
                    DefaultZoomEffect(session, zoom)
                    // the window's class: in a window of compact height (under 480 dp) the bars are off while reading and only the page indicator stays (06)
                    val windowClass = rememberWindowClass()
                    val foldPane = Modifier.avoidingFold()
                    // while the pick list (SH-10) is open a screen reader is given nothing behind it (a keyboard is kept in it by the list itself)
                    val behindTheList = if (formsController.sheetOpen && !search.open) Modifier.clearAndSetSemantics {} else Modifier
                    // in annotate mode the top bar (Undo, Redo, Done) stays, also in a window of compact height where reading hides the bars: Done must always be in reach
                    // annotate mode: the top bar stays (Done, Undo, Redo) except under 480 dp tall, where there is NO top bar at all (06 rule 6: the strips at the two edges take its place), whatever the bars were while reading
    val barsVisible = if (annotating) !windowClass.compactHeight else viewerState.barsVisible(windowClass)
                    // the Annotate row's state (04 S-03, cycle 64; the row of the Document menu): hidden for another file type, unavailable with a reason when earlier changes are held back or the author restricts changes
                    val annotateAllowed by annotate.annotateAllowed.collectAsStateWithLifecycle()
                    val reloads by session.reloads.collectAsStateWithLifecycle()
                    LaunchedEffect(session, reloads) { annotate.refreshAnnotateAllowed() }
                    // an answer that failed counts as no, and the next selection asks again (F-04, spec cycles 68 and 69)
                    LaunchedEffect(selection.active) { if (selection.active && annotate.annotateAllowed.value == null) annotate.refreshAnnotateAllowed() }
                    val annotateState = com.tworabbitssoftware.foldmark.feature.annotate.annotateAvailability(readOnlyReason, annotateAllowed)
                    var menuOpen by viewerState::menuOpen
                    // The Document menu's rows: Annotate first (04 S-02; it was a button in the top bar), then the rows the other modules contribute. The Annotate row is the button's states (above) as a row.
                    val annotateRow = com.tworabbitssoftware.foldmark.feature.viewer.annotateMenuRow(app, annotateState, onEnter = { annotate.enter() }, onCheckAgain = { annotateScope.launch { annotate.refreshAnnotateAllowed() } })
                    // what a Discard would drop (the ledger's own number), and whether a save is pending: Discard changes is unavailable while nothing would be dropped (a ledger not built yet counts none)
                    val discardable by remember(session) { try { session.edits.discardableCount } catch (_: com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet) { kotlinx.coroutines.flow.MutableStateFlow(0) } }.collectAsStateWithLifecycle()
                    val savePending by remember(controller) { controller?.savePending ?: kotlinx.coroutines.flow.flowOf(false) }.collectAsStateWithLifecycle(initialValue = false)
                    // F-21: own bookmarks, for a file that has pages of a fixed size (not a flowing file: e-books, text, web, Word, Excel, PowerPoint and Hancom files don't have bookmarks yet). "Bookmark this page" follows Share in the menu; Ctrl+D does the same.
                    val bookmarkScope = rememberCoroutineScope()
                    val bookmarks = remember(session, docKind) { if (docKind == DocumentKind.Flowing) null else BookmarkController(app.bookmarks, session.id, bookmarkScope) }
                    // read again when the document opens and whenever the menu is opened: another window may have changed the list of this file (two windows on one file, F-21)
                    LaunchedEffect(bookmarks, menuOpen) { bookmarks?.load() }
                    val bookmarkState by session.state.collectAsStateWithLifecycle()
                    // the place changes at every scroll frame: only its page number may be read while composing (as the viewer does)
                    val bookmarkPlace = session.place.collectAsStateWithLifecycle()
                    val bookmarkPage by remember(session, viewerState) { androidx.compose.runtime.derivedStateOf { viewerState.placeShown(bookmarkPlace.value).page } }
                    val bookmarkPages = (bookmarkState as? SessionState.Open)?.pageCount ?: 0
                    val bookmarkContext = androidx.compose.ui.platform.LocalContext.current
                    val bookmarkRow = if (bookmarks != null && bookmarkPages > 0) bookmarkMenuRow(bookmarkContext, bookmarks, bookmarkPage.coerceIn(0, bookmarkPages - 1), bookmarkPages) else null
                    val menuRows = listOfNotNull(annotateRow) + documentMenuRows(app, WINDOW_KEY, readOnlyReason, discardable, savePending) + listOfNotNull(bookmarkRow)
                    // The top bar: the document's name and, while it is read-only, the lasting "Read-only" sign (it stays after the note is closed, spec 04 "Notices").
                    // It is above the save status line and the pages, so when a tap hides it or brings it back the pages move by exactly its height (the reading-place rule).
                    if (search.open) {
                        // S-04's bar takes the place of the document's top bar while the search is open (04), also in a window whose bars are off while reading
                        androidx.compose.foundation.layout.Box(foldPane) { SearchTopBar(search) }
                    } else if (barsVisible) {
                        val fallback = stringResource(R.string.file_name_fallback)
                        val name by produceState(initialValue = fallback, session.id, moves) { value = withContext(Dispatchers.IO) { app.registry.entry(session.id)?.displayName } ?: fallback }
                        // with a half-open fold the bar stays in the page pane: nothing is drawn across the hinge (06 rule 1)
                        androidx.compose.foundation.layout.Box(foldPane.then(behindTheList)) {
                            // annotate mode (cycle 71): the title is "Annotate" in place of the file name; the second line is the save status line under it ([RecoveryPanel]); the "Read-only" sign stays once there are changes (before that the second line says it)
                            val barTitle = if (annotating) com.tworabbitssoftware.foldmark.feature.viewer.annotateTopBarTitle() else name
                            val barChanges by (controller?.status ?: kotlinx.coroutines.flow.flowOf<com.tworabbitssoftware.foldmark.data.save.SaveStatus>(com.tworabbitssoftware.foldmark.data.save.SaveStatus.NoChanges)).collectAsStateWithLifecycle(initialValue = com.tworabbitssoftware.foldmark.data.save.SaveStatus.NoChanges)
                            val signShown = readOnly && !awaitingAnswer && (readOnlyReason == ReadOnlyReason.Format || viewerState.readOnlyNoteClosed) && (!annotating || barChanges !is com.tworabbitssoftware.foldmark.data.save.SaveStatus.NoChanges)
                            DocumentTopBar(
                                name = barTitle, readOnly = signShown, onBack = { if (formsController.active != null) finishFilling() else leaveDocument(session, controller) },
                                trailing = {
                                  if (annotating) {
                                    // S-03: Undo, Redo and Done take the bar
                                    com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTopActions(annotate, onOptions = if (windowClass.width != com.tworabbitssoftware.foldmark.feature.viewer.WidthClass.Compact) ({ app.toolOptions.open() }) else null)
                                  } else {
                                    SearchButton(onClick = { search.open() })
                                    ContentsButton(open = viewerState.contentsOpen, onClick = { viewerState.contentsOpen = !viewerState.contentsOpen }, withBookmarks = bookmarks != null)
                                    DocumentMenuButton(expanded = menuOpen, onExpandedChange = { menuOpen = it }, rows = menuRows, zoom = zoom, textSize = textSizeSetting.takeIf { docKind == DocumentKind.Flowing }, pageColors = pageColorsSetting)
                                  }
                                },
                            )
                        }
                    }
                    if (controller != null) {
                        // annotate mode with a top bar (cycle 71): the status line IS the second line of that bar, shown even with no changes, with the tool and its colour in front when the rail is there (a Medium or wider window)
                        val barLine = if (annotating && barsVisible) {
                            val tool = if (windowClass.width != com.tworabbitssoftware.foldmark.feature.viewer.WidthClass.Compact) com.tworabbitssoftware.foldmark.feature.viewer.rememberAnnotateToolAndColour(annotate) else null
                            com.tworabbitssoftware.foldmark.feature.recovery.annotateBarLine(tool, readOnly)
                        } else null
                        // with the top bar gone the status line starts below the status bar itself
                        RecoveryPanel(session, controller, { viewerState.strokeInProgress }, annotating && !barsVisible, Modifier.padding(top = if (barsVisible) 0.dp else statusBarTop).then(if (barLine != null) Modifier.background(com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme.colors.bar, androidx.compose.ui.graphics.RectangleShape) else Modifier).clearOfSystemBars(WindowInsetsSides.Horizontal).then(foldPane).then(behindTheList), barLine)
                    }
                    // F-50 (WO-21): the notice about the kind of form (Adobe, can't be filled, scripts not run) and the hint "This document has a form", above the pages: the pages start below them, as under every
                    // notice (04, "Notices"). A notice of the viewer's own (read-only, repaired) comes first, and this one waits for it: never two notices at once.
                    val readOnlyReasonNow by session.readOnlyReason.collectAsStateWithLifecycle()
                    val wasRepairedNow by session.wasRepaired.collectAsStateWithLifecycle()
                    val viewerNoticeUp = (readOnlyReasonNow == com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason.HeldBack && !awaitingAnswer && !viewerState.readOnlyNoteClosed) || (wasRepairedNow && !viewerState.repairedNoticeClosed)
                    com.tworabbitssoftware.foldmark.feature.forms.FormsStrip(formsController, held = viewerNoticeUp, modifier = Modifier.clearOfSystemBars(WindowInsetsSides.Horizontal).then(foldPane).then(behindTheList))
                    // SH-02 (F-44): a sheet over the page on a Compact window, an aside beside it on a wider one; it follows the active tool and goes when that tool has no options
                    val toolOptions = app.toolOptions
                    val toolNow by app.activeTool.toolChanges.collectAsStateWithLifecycle()
                    LaunchedEffect(toolNow) { if (!com.tworabbitssoftware.foldmark.feature.tooloptions.ToolOptionsController.hasOptions(toolNow)) toolOptions.close() }
                    // in a wide window the list of results stands beside the page (04, S-04); on a phone "All results" opens it over the page
                    val wide = showsResultsBeside(with(LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp().value.toInt() })
                    val searchView = search.model.state.view
                    val matchesShown = searchView == SearchView.Results || searchView == SearchView.Searching
                    // while S-04 is open its keyboard does not cover the bottom bar and the list: the page area gives way to it (the window is not resized by the keyboard on every Android version)
                    androidx.compose.foundation.layout.Row(Modifier.weight(1f).then(if (!search.open && !formsController.editing) Modifier else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) Modifier.imePadding() else Modifier.consumeWindowInsets(WindowInsets.ime))) {
                        if (annotating && windowClass.compactHeight) {
                            // under 480 dp tall, at any width (06 rule 6): the active tool, its swatch (Options) and More tools at the start edge, Done, Undo and Redo at the end edge; no top bar
                            com.tworabbitssoftware.foldmark.feature.viewer.AnnotateCompactStart(annotate, onOptions = { app.toolOptions.open() }, modifier = Modifier.fillMaxHeight().clearOfSystemBars(WindowInsetsSides.Start + WindowInsetsSides.Top + WindowInsetsSides.Bottom))
                        } else if (annotating && windowClass.width != com.tworabbitssoftware.foldmark.feature.viewer.WidthClass.Compact) {
                            // C3: on a wide window the tools are a rail beside the page (the tools only: it fits from 480 dp tall; Options is the swatch of the top bar)
                            com.tworabbitssoftware.foldmark.feature.viewer.AnnotateToolRail(
                                annotate, windowHeightDp = windowClass.heightDp, fontScale = LocalDensity.current.fontScale, modifier = Modifier.fillMaxHeight(),
                            )
                        }
                        // ink (WO-20): the first contribution to be offered a touch; while a drawing tool is chosen Android's Back gesture is left out of a band at each side edge (07)
                        val ink = remember { app.inkOverlayFor(WINDOW_KEY) }
                        var areaHeightPx by remember { mutableIntStateOf(0) }
                        var areaOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                        var areaTopOnScreen by remember { mutableFloatStateOf(0f) }
                        InkBackGestureBand(app.activeTool, Modifier.weight(1f).fillMaxSize().onSizeChanged { areaHeightPx = it.height }.onGloballyPositioned { areaOrigin = it.positionInRoot(); areaTopOnScreen = it.positionOnScreen().y }) {
                            val overlays = remember(app.pageOverlays, search, selection, ink, forms) { app.pageOverlays + search.overlay + selection.overlay + forms.overlay + ink }
                            // the keep line (F-71, cycle keep-a-copy): a file that came through Open with or a share has no lasting access, so it offers to be kept until a copy of it is saved
                            val noLastingAccess by produceState(false, session.id, moves) { value = withContext(Dispatchers.IO) { app.registry.entry(session.id)?.arrival == true } }
                            // not on a document whose earlier changes are held back (04 "Earlier changes held back")
                            val keepLine = if (noLastingAccess && readOnlyReasonNow != com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason.HeldBack && controller != null) com.tworabbitssoftware.foldmark.feature.viewer.KeepLine(app.providerName(WINDOW_KEY)) { controller.onSaveACopy() } else null
                            ViewerScreen(
                                session, viewerState, highlightTool = app.highlightTool, menuRows = menuRows, textSize = textSizeSetting, pageColors = pageColorsSetting, officeNotices = officeNotices, keepLine = keepLine, bookmarks = bookmarks,
                                onCancelLoading = { app.closeDocument(WINDOW_KEY) },
                                aboveSettled = settled,
                                zoom = zoom,
                                showMenuButton = !barsVisible && !windowClass.compactHeight && !search.open,
                                overlays = overlays,
                                annotate = annotate,
                                // F-24: what lies over the pages that the viewer does not know: the search bar, annotate mode, a selection or a mark card, the form's pick list
                                volumeKeysBlocked = { search.open || annotating || selection.active || annotate.selected.value != null || formsController.editing || formsController.sheetOpen },
                                modifier = behindTheList,
                            )
                            // F-50: the text editor over the field being filled in, the form bar above the keyboard, SH-10 and the short message
                            FormsLayer(formsController, session, viewerState)
                            // SH-08, S-07, D-16 and the short notice after signing (F-51, F-55): sheets and a dialog over the page; Manage opens S-06's saved signatures
                            com.tworabbitssoftware.foldmark.feature.sign.SigningHost(
                                app.signing, onManage = { app.settings.showSignatures(true); app.settings.open() }, Modifier.align(Alignment.BottomCenter),
                            )
                            // the panels and, on a phone, the list of results cover the whole page area: the viewer draws no control under them
                            SideEffect { viewerState.underSearchPanel = search.open && (!matchesShown || (!wide && search.resultsOpen)) }
                            if (search.open) {
                                SearchPanels(search)
                                if (!wide) {
                                    if (matchesShown && search.resultsOpen) SearchResultsList(search, compact = true, modifier = Modifier.fillMaxSize())
                                    // the list of results has its own header (the count, the way to close it): the bottom bar waits underneath
                                    if (matchesShown && !search.resultsOpen) {
                                        // the viewer is told where the bar begins, so that "Back to page N" stands above it
                                        DisposableEffect(viewerState) { onDispose { viewerState.resultsBarTopPx = Float.POSITIVE_INFINITY } }
                                        Box(Modifier.align(Alignment.BottomCenter).onGloballyPositioned { viewerState.resultsBarTopPx = it.positionInRoot().y }) { SearchResultsBar(search) }
                                    }
                                }
                            }
                            // SH-07: the actions of the selection, docked to the edge away from it (above S-04's bottom bar when that is shown), over everything else
                            val context = androidx.compose.ui.platform.LocalContext.current
                            val actionScope = rememberCoroutineScope()
                            val standard = remember(readOnly, annotateAllowed, selection.copyAllowed, search, selection, session) { standardSelectionActions(context, actionScope, session, selection, search, app.highlightTool, readOnly, annotateRestricted = annotateAllowed == false, annotateUnknown = annotateAllowed == null) }
                            // F-43 (cycle marks-in-reading): SH-07's "Change mark" when the selected word lies in a mark (the way to a mark that lies over a link): it selects that mark, with SH-06
                            val selectedNow = selection.selected
                            val markUnderWord by produceState<com.tworabbitssoftware.foldmark.core.model.AnnotationInfo?>(null, selectedNow?.parts?.firstOrNull()?.quads?.firstOrNull(), selectedNow?.parts?.firstOrNull()?.page) {
                                val part = selectedNow?.parts?.firstOrNull { it.quads.isNotEmpty() }
                                val q = part?.quads?.first()
                                value = if (part == null || q == null || annotate.availability() == com.tworabbitssoftware.foldmark.feature.annotate.AnnotateAvailability.Hidden) null else try {
                                    session.annotationsAt(part.page, (q.ulX + q.urX + q.llX + q.lrX) / 4f, (q.ulY + q.urY + q.llY + q.lrY) / 4f).firstOrNull()
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    null
                                }
                            }
                            val changeMarkLabel = stringResource(R.string.selection_change_mark)
                            val changeMark = markUnderWord?.let { mark ->
                                listOf(com.tworabbitssoftware.foldmark.core.model.SelectionAction(com.tworabbitssoftware.foldmark.core.model.SelectionActionId.ChangeMark, changeMarkLabel, changeMarkLabel, enabled = true, disabledReason = null) { annotate.select(mark) })
                            }.orEmpty()
                            // F-35 (0.9.3): SH-07's Look up row, right after Search for this, and SH-13 under it. The apps that take text are asked each time the card opens (an app installed meanwhile shows); nothing is
                            // sent until one is picked in SH-13
                            val lookUp = remember { LookUpController() }
                            val phoneApps = remember(context) { AndroidLookUpApps(context) }
                            val lookUpApps = app.lookUpAppsOverride ?: phoneApps
                            val lookUpAny = remember(selection.active, lookUpApps) { selection.active && lookUpApps.hasApps() }
                            val lookUpRow = if (selection.active) listOf(com.tworabbitssoftware.foldmark.feature.search.lookUpSelectionAction(context, lookUp, selection, lookUpAny, { lookUpApps.apps() }, selection.selection?.text?.length ?: 0)) else emptyList()
                            LaunchedEffect(selection.active) { if (!selection.active) lookUp.dismiss() }
                            LookUpSheet(lookUp) { picked, words -> pickLookUp(context, lookUpApps, selection, picked, words) }
                            if (selection.active) {
                                val searchBar = if (search.open && !wide && matchesShown && !search.resultsOpen) 68.dp else 0.dp
                                // The card keeps clear of the handles (the operator's intermittent "the selection cannot be changed", APK 30: a touch on a knob under the card was the card's). Where the handles
                                // are is read from the viewer NOW (so a scroll moves the card away from a handle that came under it), and the card stays put while a handle is dragged. Each handle is its
                                // whole extent, stem and knob (the whole handle takes a touch), in the page area's own pixels (the list's place in the window, minus the area's: a notice above the pages is counted).
                                val screenDensity = LocalDensity.current
                                val handleSpans by remember(selection, viewerState, areaOrigin) {
                                    derivedStateOf { selection.handleSpansInViewer({ page, x, y -> viewerState.pointInRoot(page, x, y)?.minus(areaOrigin) }, screenDensity.density) }
                                }
                                // The page pane: the whole area, or with a half-open fold the larger side (06 rule 1, nothing across the hinge): between the same two edges the top bar and the status line keep to.
                                val fold = viewerState.foldSplit
                                val paneTop = if (fold != null && !fold.vertical) fold.pageStart.roundToInt() else 0
                                val paneBottom = if (fold != null && !fold.vertical) fold.pageEnd.roundToInt() else areaHeightPx
                                val paneStart = if (fold != null && fold.vertical) fold.pageStart.roundToInt() else 0
                                val paneEnd = if (fold != null && fold.vertical) (fold.extent - fold.pageEnd).roundToInt() else 0
                                // How much of the bottom bars lies inside the area: measured on a box that is cleared of them exactly as the area is (a keyboard that the area already gave way to is not counted twice)
                                var clearHeightPx by remember { mutableIntStateOf(0) }
                                Box(Modifier.fillMaxSize().clearOfSystemBars().onSizeChanged { clearHeightPx = it.height })
                                val bottomInsetPx = if (clearHeightPx > 0 && paneBottom >= areaHeightPx) (areaHeightPx - clearHeightPx).coerceAtLeast(0) else 0
                                // ONE set of numbers: the check below and the drawing use the same two gaps ([menuTopOf]: the architect's MIN-1, the bottom was checked at one height and drawn 64 dp higher)
                                // the top bars that lie inside the area: in a window whose bars are off while reading (compact height) the page area reaches under the status bar, and a card docked at the top must start below it
                                val topInsetPx = if (paneTop == 0) (WindowInsets.safeDrawing.getTop(screenDensity) - areaTopOnScreen.roundToInt()).coerceAtLeast(0) else 0
                                val topGap = topInsetPx + with(screenDensity) { 8.dp.roundToPx() }
                                val bottomGap = bottomInsetPx + with(screenDensity) { (8.dp + 64.dp + searchBar).roundToPx() }
                                var cardHeightPx by remember { mutableIntStateOf(0) }
                                var oneRowHeightPx by remember { mutableIntStateOf(0) }
                                // when a handle takes every docked place the card may use the page pill's room too, and where the whole card fits nowhere it is cut to one row or more and scrolls (the short strip between the search bar and the keyboard)
                                val placementNow = chooseMenuPlacement(
                                    preferBottom = selection.menuAtBottom, handles = handleSpans, paneTop = paneTop, paneBottom = paneBottom, cardHeight = cardHeightPx,
                                    topGap = topGap, bottomGap = bottomGap, clearance = with(screenDensity) { 44.dp.toPx() },
                                    lastBottomGap = bottomInsetPx + with(screenDensity) { (8.dp + searchBar).roundToPx() }, compactHeight = maxOf(with(screenDensity) { 64.dp.roundToPx() }, oneRowHeightPx),
                                )
                                var placement by remember { mutableStateOf<MenuPlacement>(placementNow) }
                                if (!selection.dragging) placement = placementNow
                                val here = placement
                                // with S-04 open (the keyboard leaves a short strip) the card also keeps clear of the page scrubber's column at the window's end edge (K6); elsewhere it keeps its width. Not where the
                                // pane ends before that edge (a half-open fold): the scrubber is not beside the card there
                                val scrubberPx = if (search.open && paneEnd == 0) viewerState.scrubberColumnPx else 0
                                val inPane = with(screenDensity) { Modifier.padding(start = paneStart.toDp(), end = maxOf(paneEnd, scrubberPx).toDp()) }
                                val place = when (here) {
                                    MenuPlacement.Top -> Modifier.align(Alignment.TopCenter).then(inPane).clearOfSystemBars(WindowInsetsSides.Horizontal).padding(horizontal = 8.dp).padding(top = with(screenDensity) { menuTopOf(MenuPlacement.Top, paneTop, paneBottom, 0, topGap, bottomGap).toDp() })
                                    MenuPlacement.Bottom -> Modifier.align(Alignment.BottomCenter).then(inPane).clearOfSystemBars(WindowInsetsSides.Horizontal).padding(horizontal = 8.dp).padding(bottom = with(screenDensity) { (areaHeightPx - menuTopOf(MenuPlacement.Bottom, paneTop, paneBottom, 0, topGap, bottomGap)).toDp() })
                                    is MenuPlacement.At, is MenuPlacement.Compact -> Modifier.align(Alignment.TopStart).offset { IntOffset(0, menuTopOf(here, paneTop, paneBottom, 0, topGap, bottomGap)) }.fillMaxWidth().then(inPane).clearOfSystemBars(WindowInsetsSides.Horizontal).padding(horizontal = 8.dp).wrapContentWidth(Alignment.CenterHorizontally)
                                }
                                // the card that has come down into the page pill's room lies over the pill: the pill leaves the accessibility tree while it does (only a strip of it would show)
                                val cardBottomPx = menuTopOf(here, paneTop, paneBottom, cardHeightPx, topGap, bottomGap) + ((here as? MenuPlacement.Compact)?.maxHeightPx ?: cardHeightPx)
                                val overPill = cardHeightPx > 0 && cardBottomPx > paneBottom - bottomGap + 1
                                SideEffect { viewerState.pillUnderCard = overPill }
                                DisposableEffect(viewerState) { onDispose { viewerState.pillUnderCard = false } }
                                SelectionMenu(
                                    selection,
                                    standard + lookUpRow + app.selectionActions + changeMark + com.tworabbitssoftware.foldmark.feature.annotate.markupSelectionActions(session, app.toolStyles, com.tworabbitssoftware.foldmark.feature.annotate.markupRowLabels(context), readOnly, annotateRestricted = annotateAllowed == false, annotateUnknown = annotateAllowed == null),
                                    place,
                                    maxHeight = (here as? MenuPlacement.Compact)?.let { with(screenDensity) { it.maxHeightPx.toDp() } },
                                    onFullHeight = { cardHeightPx = it },
                                    onOneRowHeight = { oneRowHeightPx = it },
                                )
                            }
                            if (annotating || annotatedNow != null || annotateNotice != null) {
                                // F-43 (cycle marks-in-reading): also in reading mode, for a mark selected by a tap, "Change mark" or "Marks on this page", and for its "Mark deleted" message
                                // SH-06 (F-43): the selected annotation's actions, a card docked at the bottom; the notice (the scanned-page rectangle, a change that failed) above it. **The card keeps clear of the
                                // annotation's corner knobs** (they are knobs like the text handles: a touch within the knob's area is the knob's), by the SAME placement function as SH-07's card: the bottom edge, else the top
                                // one, else a place between the knobs. Where the knobs are is read from the viewer NOW (a scroll moves the card away from a knob that came under it).
                                val cardDensity = LocalDensity.current
                                // the annotation's four corner knobs (a movable one), each a point of the page area (zero height): the same HandleSpan the text handles are
                                val knobSpans by remember(annotatedNow, viewerState, areaOrigin) {
                                    derivedStateOf {
                                        val info = annotatedNow
                                        if (info == null || !info.movable) emptyList()
                                        else listOf(
                                            info.bounds.left to info.bounds.top, info.bounds.right to info.bounds.top,
                                            info.bounds.left to info.bounds.bottom, info.bounds.right to info.bounds.bottom,
                                        ).mapNotNull { (x, y) -> viewerState.pointInRoot(info.page, x, y)?.minus(areaOrigin)?.y?.let { HandleSpan(it, it) } }
                                    }
                                }
                                // the page pane, as for SH-07's card: the whole area, or with a half-open fold the larger side (nothing across the hinge)
                                val cardFold = viewerState.foldSplit
                                val cardPaneTop = if (cardFold != null && !cardFold.vertical) cardFold.pageStart.roundToInt() else 0
                                val cardPaneBottom = if (cardFold != null && !cardFold.vertical) cardFold.pageEnd.roundToInt() else areaHeightPx
                                val cardPaneStart = if (cardFold != null && cardFold.vertical) cardFold.pageStart.roundToInt() else 0
                                val cardPaneEnd = if (cardFold != null && cardFold.vertical) (cardFold.extent - cardFold.pageEnd).roundToInt() else 0
                                val cardInPane = with(cardDensity) { Modifier.padding(start = cardPaneStart.toDp(), end = cardPaneEnd.toDp()) }
                                var cardHeightPx by remember { mutableIntStateOf(0) }
                                // ONE set of numbers for the check and the drawing ([menuTopOf]): the card sits on the bottom of the pane (the area is already above the bars), or 8 dp under its top
                                val cardTopGap = with(cardDensity) { 8.dp.roundToPx() }
                                val cardPlacement = chooseMenuPlacement(
                                    preferBottom = true, handles = knobSpans, paneTop = cardPaneTop, paneBottom = cardPaneBottom, cardHeight = cardHeightPx,
                                    topGap = cardTopGap, bottomGap = 0, clearance = with(cardDensity) { 44.dp.toPx() },
                                )
                                val cardPlace = when (val here = cardPlacement) {
                                    MenuPlacement.Bottom -> Modifier.align(Alignment.BottomCenter).then(cardInPane).clearOfSystemBars(WindowInsetsSides.Horizontal)
                                    MenuPlacement.Top -> Modifier.align(Alignment.TopCenter).then(cardInPane).clearOfSystemBars(WindowInsetsSides.Horizontal).padding(top = with(cardDensity) { menuTopOf(MenuPlacement.Top, cardPaneTop, cardPaneBottom, cardHeightPx, cardTopGap, 0).toDp() })
                                    is MenuPlacement.At, is MenuPlacement.Compact -> Modifier.align(Alignment.TopStart).offset { IntOffset(0, menuTopOf(here, cardPaneTop, cardPaneBottom, cardHeightPx, cardTopGap, 0)) }.fillMaxWidth().then(cardInPane).clearOfSystemBars(WindowInsetsSides.Horizontal).wrapContentWidth(Alignment.CenterHorizontally)
                                }
                                // what the card takes at the bottom centre, for the pill's stack (the card and the notice above it are one column: [ViewerState.bottomReservePx])
                                SideEffect { viewerState.bottomReservePx = if (annotatedNow != null) cardHeightPx else 0 }
                                Column(cardPlace.onSizeChanged { cardHeightPx = it.height }, horizontalAlignment = Alignment.CenterHorizontally) {
                                    // with no card under it the notice would lie on what stands at the bottom centre: the page pill, and above it the jump-back chip and the link notice (the page area reaches the window's
                                    // bottom edge; the pill stands above the navigation bar). It stands above that stack, as tall as it is drawn now (WO-24: the check found the pill partly covered, then the chip)
                                    val stackLift = if (annotatedNow == null && viewerState.bottomStackPx > 0) with(cardDensity) { viewerState.bottomStackPx.toDp() } + 4.dp else 0.dp
                                    com.tworabbitssoftware.foldmark.feature.viewer.AnnotateNoticeLine(annotate, Modifier.padding(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 8.dp + stackLift))
                                    com.tworabbitssoftware.foldmark.feature.viewer.AnnotationActionsCard(
                                        annotate,
                                        availability = if (annotating) com.tworabbitssoftware.foldmark.feature.annotate.AnnotateAvailability.Available else annotateState,
                                        onEditInAnnotateMode = if (annotating) null else ({ annotateScope.launch { annotate.editInAnnotateMode() } }),
                                    )
                                }
                            }
                            if (toolOptions.shown && !sidePanel) com.tworabbitssoftware.foldmark.feature.tooloptions.ToolOptionsSheet(toolOptions)
                        }
                        if (search.open && wide && matchesShown) SearchResultsList(search, compact = false, modifier = Modifier.width(ResultsPanelWidth).fillMaxHeight())
                        if (toolOptions.shown && sidePanel) com.tworabbitssoftware.foldmark.feature.tooloptions.ToolOptionsPanel(toolOptions)
                        if (annotating && windowClass.compactHeight) com.tworabbitssoftware.foldmark.feature.viewer.AnnotateCompactEnd(annotate, Modifier.fillMaxHeight().clearOfSystemBars(WindowInsetsSides.End + WindowInsetsSides.Top + WindowInsetsSides.Bottom))
                    }
                    if (annotating && !windowClass.compactHeight && windowClass.width == com.tworabbitssoftware.foldmark.feature.viewer.WidthClass.Compact) {
                        // S-03 on a Compact window: the active-tool line and the tools in a bar below the page, clear of the navigation bar
                        com.tworabbitssoftware.foldmark.feature.viewer.AnnotateToolBar(annotate, onOptions = { app.toolOptions.open() }, modifier = Modifier.clearOfSystemBars())
                    }
                    StylusOfferDialog(app.stylusOffer)
                }
            }
        }
    }

    /**
     * S-06 "Default zoom for new documents" (F-11): a document that starts with no remembered place starts at **Fit page** when the setting says so. It is asked once per document (a turn of the phone never
     * changes a zoom the person chose), only while the zoom is still the first one, and only when Fit page differs from Fit width (a page that already shows whole is Fit page).
     */
    @Composable
    private fun DefaultZoomEffect(session: DocumentSession, zoom: ZoomState) {
        LaunchedEffect(session) {
            if (app.home.prefs.defaultZoom != com.tworabbitssoftware.foldmark.core.model.DefaultZoom.FitPage || session.restoredFromNote || session in app.defaultZoomApplied) return@LaunchedEffect
            if (app.defaultZoomDelayMillis > 0) kotlinx.coroutines.delay(app.defaultZoomDelayMillis) // a test seam: a window change can then come before the zoom is applied
            val ready: Boolean? = kotlinx.coroutines.withTimeoutOrNull(DEFAULT_ZOOM_WAIT_MILLIS) { androidx.compose.runtime.snapshotFlow { zoom.offersFitPage }.first { it } }
            if (ready == true && zoom.percent == 100) {
                zoom.toggleFit()
                // the zoom is APPLIED (the page list has carried the request out) before the document is marked done: a turn or a fold in the first seconds rebuilds the Activity and cancels this run, and
                // a run that was cut short must try again in the new Activity (WO-13 review F-1)
                kotlinx.coroutines.withTimeoutOrNull(DEFAULT_ZOOM_WAIT_MILLIS) { androidx.compose.runtime.snapshotFlow { zoom.percent != 100 }.first { it } }
            }
            app.defaultZoomApplied.add(session) // done: applied, or nothing to apply (the page already shows whole, or the person changed the zoom first)
        }
    }

    private fun leaveDocument(session: DocumentSession, controller: RecoveryController?) {
        app.toolOptions.close()
        val unsaved = try {
            session.edits.unsavedCount.value > 0
        } catch (_: com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet) {
            false
        }
        if (unsaved && controller != null) {
            // Save automatically (F-70): when it is on, leaving saves first; D-02 asks only when something is still unsaved afterwards
            app.appScope.launch(Dispatchers.IO) {
                if (app.home.prefs.saveAutomatically) app.saveAutomaticallyWhenLeaving(WINDOW_KEY)
                val left = try { session.edits.unsavedCount.value } catch (_: com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet) { 0 }
                withContext(Dispatchers.Main) { if (left > 0) controller.onLeaving(canSaveOver = !session.readOnly.value) else closeAndLeave() }
            }
            return
        }
        closeAndLeave()
    }

    private fun closeAndLeave() {
        // A file that came from another app ("Open with", Share) goes back to that app, not to Home (04 S-02 "Leaves"): the Activity ends once the document is
        // closed. What is unfinished stays as it is, exactly as when Home is shown.
        app.appScope.launch(Dispatchers.IO) {
            // Decided by how THIS open started, not by the file's history (the architect's MIN-1): a file opened from Home goes back to Home, whatever came before
            val fromAnotherApp = app.isOpenedFromAnotherApp(WINDOW_KEY)
            app.closeDocument(WINDOW_KEY).join()
            if (fromAnotherApp) withContext(Dispatchers.Main) { finish() }
        }
    }

    /**
     * The save status line and the dialogs of the save flows, above the pages. Shown only when there is something to say (the viewer's own slot comes with WO-4).
     *
     * The controller and the waiting picker requests live in the app ([FoldmarkApp.recoveryOf], [FoldmarkApp.pickerRequests]), so a fold or a rotation
     * that rebuilds this Activity while a dialog or a picker is open loses neither: the new Activity only says how to launch a picker and hands the result
     * back to the request that is waiting.
     */
    @Composable
    private fun RecoveryPanel(session: DocumentSession, controller: RecoveryController, holdLayout: () -> Boolean, hideLine: Boolean, modifier: Modifier = Modifier, annotateBar: com.tworabbitssoftware.foldmark.feature.recovery.AnnotateBarLine? = null) {
        val pickers = app.pickerRequests(WINDOW_KEY)
        // a copy of a file that is not a PDF is of its own type: the picker is asked for the type the request names (F-98, cycle keep-a-copy)
        val copyPicker = rememberLauncherForActivityResult(
            object : ActivityResultContracts.CreateDocument(PdfMime.PDF) {
                override fun createIntent(context: android.content.Context, input: String): Intent = super.createIntent(context, input).setType(pickers.copyMimeType)
            },
        ) { uri -> pickers.deliverCopy(uri?.toString()) }
        val findPicker = rememberLauncherForActivityResult(PersistableOpenDocument()) { uri ->
            app.appScope.launch(Dispatchers.IO) {
                if (uri != null) PersistableGrant.take(contentResolver, uri) // off the main thread
                pickers.deliverFind(uri?.toString())
            }
        }
        DisposableEffect(copyPicker, findPicker) {
            val token = pickers.attach(
                launchCopy = { suggested -> copyPicker.launch(suggested) },
                launchFind = { findPicker.launch(arrayOf(PdfMime.PDF)) },
            )
            onDispose { pickers.detach(token) }
        }
        // The file name comes from the registry (a disk read): never on the main thread.
        val fallback = stringResource(R.string.file_name_fallback)
        val moves by app.documentMoves.collectAsStateWithLifecycle()
        val name by produceState(initialValue = fallback, session.id, moves) { value = withContext(Dispatchers.IO) { app.registry.entry(session.id)?.displayName } ?: fallback }
        RecoveryHost(controller, fileName = name, modifier = modifier, hideWhenClean = true, share = app.share.controllerOf(WINDOW_KEY), holdLayout = holdLayout, annotateBar = annotateBar, hideLine = hideLine) // SH-05 Share is drawn here (WO-12)
    }

    companion object {
        /** One window for now. WO-3 keys the session per window (multi-window and the fold). */
        const val WINDOW_KEY = "main"

        /** How long the default zoom waits for the page list to know where Fit page is. */
        private const val DEFAULT_ZOOM_WAIT_MILLIS = 10_000L

        /** How long a copy runs before its card shows: a short copy is over before anyone could read the card. */
        private const val COPY_CARD_DELAY_MILLIS = 400L

        /** Debug builds only: a `content://` address to open when the Activity starts. Never read in the phoneTest or release build. */
        const val EXTRA_DEBUG_OPEN_URI = "com.tworabbitssoftware.foldmark.DEBUG_OPEN_URI"

        /** Debug builds only, with [EXTRA_DEBUG_OPEN_URI]: marks the file as opened from Home (the real Home is WO-10). A boolean extra. */
        const val EXTRA_DEBUG_OPENED_FROM_HOME = "com.tworabbitssoftware.foldmark.DEBUG_OPENED_FROM_HOME"
    }
}

/** The system picker for a PDF, asking for access that can be kept (`FLAG_GRANT_PERSISTABLE_URI_PERMISSION`) so the file can be saved over later. */
internal class PersistableOpenDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: android.content.Context, input: Array<String>): Intent =
        super.createIntent(context, input).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
        )
}

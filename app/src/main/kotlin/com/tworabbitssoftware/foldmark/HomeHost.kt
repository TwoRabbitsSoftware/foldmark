// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.tworabbitssoftware.foldmark.feature.recovery.shortReason
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tworabbitssoftware.foldmark.data.files.PdfMime
import com.tworabbitssoftware.foldmark.data.files.PersistableGrant
import com.tworabbitssoftware.foldmark.feature.home.HomeItem
import com.tworabbitssoftware.foldmark.feature.home.HomeScreen
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.feature.viewer.rememberBarsBottomPx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * S-01 Home, wired to the app (WO-10): the recent list, the pickers ("Open file", "Find file"), opening an entry and the actions of SH-11.
 * It is shown whenever the window has no document. Settings and Help are not linked yet (their screens come with WO-13): Home hides them rather than show a
 * dead link, and so it hides "Open Settings" in the "Unfinished work" note.
 */
@Composable
fun HomeHost(app: FoldmarkApp, windowKey: String, onPickFile: () -> Unit) {
    val state by app.home.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var findFor by remember { mutableStateOf<HomeItem?>(null) }
    val findRefused by app.home.findRefused.collectAsStateWithLifecycle() // Find file onto a file that already has a document with unfinished work (cycle 38)

    // the list and every file's state are looked at when Home appears and every time the app comes back to the front
    LaunchedEffect(Unit) { app.home.refresh() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                now = System.currentTimeMillis()
                scope.launch { app.home.refresh() }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val find = rememberLauncherForActivityResult(PersistableOpenDocument()) { uri ->
        val old = findFor
        findFor = null
        if (uri != null) {
            // an unfinished entry keeps its identity and edits (WO-2's Find-file path); a clean one opens the picked file (see HomeData.findFile)
            if (old != null) {
                app.appScope.launch(Dispatchers.IO) { app.home.findFile(windowKey, old, uri) } // a refusal is said by the dialog below
            } else {
                openPicked(app, windowKey, uri)
            }
        }
    }

    // Save a copy of a recovered entry (SH-11): D-01 for a protected one, then the system "Save as" picker, then the copy is written and read back; the answer is said in a dialog.
    // WHICH copy is pending, its password (memory only, never in saved state) and the open D-01 question live in HomeData, NOT in `remember` (the review's MIN-1): a turn or a fold rebuilds the Activity
    // while the picker is up, and the picker's result must still find its copy.
    val recoveredFileName = stringResource(R.string.recovered_name) // the name the picker offers for a copy of a recovered document
    var copyResult by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Boolean?>(null) }
    val ask by app.home.recoveredCopyAsk.collectAsStateWithLifecycle()
    var passwordBusy by remember { mutableStateOf(false) }
    var passwordFailures by remember { mutableIntStateOf(0) }
    val saveCopy = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument(PdfMime.PDF)) { uri ->
        scope.launch {
            when (app.home.finishRecoveredCopy(uri?.toString())) {
                HomeData.Finish.Saved -> copyResult = true
                HomeData.Finish.NotSaved -> copyResult = false
                HomeData.Finish.Cancelled, HomeData.Finish.AskedForPassword -> Unit // the question is on the screen (it is HomeData's)
            }
        }
    }
    copyResult?.let { saved ->
        AlertDialog(
            onDismissRequest = { copyResult = null },
            title = { Text(stringResource(if (saved) com.tworabbitssoftware.foldmark.feature.home.R.string.recovered_copy_saved_title else com.tworabbitssoftware.foldmark.feature.home.R.string.recovered_copy_failed_title)) },
            text = { Text(stringResource(if (saved) com.tworabbitssoftware.foldmark.feature.home.R.string.recovered_copy_saved else com.tworabbitssoftware.foldmark.feature.home.R.string.recovered_copy_failed)) },
            confirmButton = { TextButton(onClick = { copyResult = null }, modifier = Modifier.testTag(HomeTags.COPY_RESULT_OK)) { Text(stringResource(android.R.string.ok)) } },
            modifier = Modifier.testTag(HomeTags.COPY_RESULT),
        )
    }

    if (findRefused) {
        AlertDialog(
            onDismissRequest = { app.home.dismissFindRefused() },
            text = { Text(stringResource(R.string.home_find_refused)) },
            confirmButton = { TextButton(onClick = { app.home.dismissFindRefused() }, modifier = Modifier.testTag(HomeTags.FIND_REFUSED_OK)) { Text(stringResource(android.R.string.ok)) } },
            modifier = Modifier.testTag(HomeTags.FIND_REFUSED),
        )
    }

    // Home's Share (SH-11, WO-12): what it could not do is said in a dialog; a share that started needs no word, Android's share sheet is its answer
    var shareProblem by remember { mutableStateOf<HomeShareOutcome?>(null) }
    shareProblem?.let { problem ->
        AlertDialog(
            onDismissRequest = { shareProblem = null },
            title = { Text(stringResource(R.string.home_share_failed_title)) },
            text = {
                Text(
                    when (problem) {
                        is HomeShareOutcome.Failed -> stringResource(R.string.home_share_failed, shortReason(problem.reason))
                        else -> stringResource(R.string.home_share_unavailable)
                    },
                )
            },
            confirmButton = { TextButton(onClick = { shareProblem = null }, modifier = Modifier.testTag(HomeTags.SHARE_PROBLEM_OK)) { Text(stringResource(android.R.string.ok)) } },
            modifier = Modifier.testTag(HomeTags.SHARE_PROBLEM),
        )
    }
    // The window is edge to edge and the framework's title bar lies over its top (the same bar the viewer measures): Home's top bar starts below it, so a touch on
    // it reaches Home and not the bar (04, "System bars and insets"). The other sides are Home's own (HomeScreen looks at the window's insets).
    val barsBottom = rememberBarsBottomPx()
    var screenTop by remember { mutableIntStateOf(0) }
    val topInset = with(LocalDensity.current) { (barsBottom - screenTop).coerceAtLeast(0).toDp() }

    HomeScreen(
        modifier = Modifier.onGloballyPositioned { screenTop = it.positionOnScreen().y.roundToInt() },
        topInset = topInset,
        onOpenSettings = app.settings::open, // WO-13: S-06
        onHelp = { app.help.open() }, // WO-14: S-09, the Help topics (About is one page further)
        state = state,
        nowMillis = now,
        thumbnail = { id -> app.home.thumbnail(id) },
        onShare = { item -> scope.launch { app.share.shareSaved(item.entry).let { if (it != HomeShareOutcome.Started) shareProblem = it } } },
        onOpenFile = onPickFile, // the ONE picker of the window (MainActivity.Root), also used by D-04's Pick another file
        // A document opened FROM HOME is opened with `openedFromHome`: D-04 then offers Pick another file, and Back goes back to Home. Home has three ways to start one:
        // this call, `openPicked` below (the picker's result) and `HomeData.findFile`.
        onOpen = { item -> app.openDocument(windowKey, item.entry.address.toUri(), openedFromHome = true, documentId = item.entry.id) }, // an entry opens ITS document, not whatever its address gives
        onFindFile = { item ->
            findFor = item
            // an entry that is not a PDF is found among the types the app opens (F-98); a PDF among PDFs
            find.launch(if (item.entry.format == com.tworabbitssoftware.foldmark.core.model.DocumentFormat.Pdf) arrayOf(PdfMime.PDF) else com.tworabbitssoftware.foldmark.core.model.FileFormats.acceptedMimeTypes.toTypedArray())
        },
        onRemove = { item, confirmed -> scope.launch { app.home.remove(item, confirmed) } },
        onSaveRecoveredCopy = { item ->
            scope.launch {
                when (app.home.startRecoveredCopy(item)) {
                    HomeData.Start.Picker -> saveCopy.launch("$recoveredFileName.pdf")
                    HomeData.Start.AskedForPassword -> passwordFailures = 0
                    HomeData.Start.Failed -> copyResult = false
                }
            }
        },
        onWarningShown = { item -> scope.launch { app.home.draftWarningShown(item.entry.id) } },
        onDismissWarning = { item -> scope.launch { app.home.dismissDraftWarning(item.entry.id) } },
    )
    // D-01 over Home: it is drawn AFTER Home so it lies on top and takes the touches
    ask?.let { open ->
        androidx.activity.compose.BackHandler { scope.launch { app.home.cancelRecoveredCopyAsk() } } // system Back is Cancel: nothing is written, and the empty file the picker made (if it came before) goes
        com.tworabbitssoftware.foldmark.feature.viewer.PasswordDialog(
            fileName = open.item.entry.name, wrong = false, restoring = false, busy = passwordBusy, failedAttempts = passwordFailures,
            draft = com.tworabbitssoftware.foldmark.feature.viewer.PasswordDrafts.of("home-recovered-copy"),
            onSubmit = { password ->
                scope.launch {
                    passwordBusy = true
                    val answer = app.home.answerRecoveredCopyPassword(open, password)
                    passwordBusy = false
                    when (answer) {
                        HomeData.Answer.Picker -> saveCopy.launch("$recoveredFileName.pdf")
                        HomeData.Answer.Wrong -> passwordFailures++ // D-01: "Wrong password", the field is cleared and the focus stays in it
                        HomeData.Answer.Saved -> copyResult = true
                        HomeData.Answer.NotSaved -> copyResult = false
                    }
                }
            },
            onCancel = { scope.launch { app.home.cancelRecoveredCopyAsk() } },
        )
    }
}

/** The grant is kept at once (off the main thread); a provider that gives none still opens for this run. */
internal fun openPicked(app: FoldmarkApp, windowKey: String, uri: Uri) {
    app.appScope.launch(Dispatchers.IO) {
        PersistableGrant.take(app.contentResolver, uri)
        app.openDocument(windowKey, uri, openedFromHome = true, picked = true)
    }
}

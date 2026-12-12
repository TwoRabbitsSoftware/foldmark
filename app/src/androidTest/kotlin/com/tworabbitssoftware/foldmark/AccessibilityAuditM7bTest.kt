// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.util.Log
import android.view.KeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.compose.ui.unit.Density
import androidx.test.filters.SdkSuppress
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.PendingState
import com.tworabbitssoftware.foldmark.data.save.CopyReason
import com.tworabbitssoftware.foldmark.data.save.FailReason
import com.tworabbitssoftware.foldmark.data.save.OriginalShare
import com.tworabbitssoftware.foldmark.data.save.PendingInfo
import com.tworabbitssoftware.foldmark.data.save.SaveStatus
import com.tworabbitssoftware.foldmark.data.store.RecentEntry
import com.tworabbitssoftware.foldmark.data.store.WorkState
import com.tworabbitssoftware.foldmark.feature.home.HomeItem
import com.tworabbitssoftware.foldmark.feature.home.HomeScreen
import com.tworabbitssoftware.foldmark.feature.home.HomeState
import com.tworabbitssoftware.foldmark.feature.recovery.CantTellDialog
import com.tworabbitssoftware.foldmark.feature.recovery.CantTellRemoveConfirmDialog
import com.tworabbitssoftware.foldmark.feature.recovery.ChangedElsewhereDialog
import com.tworabbitssoftware.foldmark.feature.recovery.ChangedElsewhereForm
import com.tworabbitssoftware.foldmark.feature.recovery.DiscardDialog
import com.tworabbitssoftware.foldmark.feature.recovery.FindFileRefusedDialog
import com.tworabbitssoftware.foldmark.feature.recovery.LowStorageDialog
import com.tworabbitssoftware.foldmark.feature.recovery.PendingSaveDialog
import com.tworabbitssoftware.foldmark.feature.recovery.PutBackDialog
import com.tworabbitssoftware.foldmark.feature.recovery.ReadOnlyDialog
import com.tworabbitssoftware.foldmark.feature.recovery.RecoverDialog
import com.tworabbitssoftware.foldmark.feature.recovery.RecoverForm
import com.tworabbitssoftware.foldmark.feature.recovery.RemoveConfirmDialog
import com.tworabbitssoftware.foldmark.feature.recovery.RestoreConfirmDialog
import com.tworabbitssoftware.foldmark.feature.recovery.RestoreFailedDialog
import com.tworabbitssoftware.foldmark.feature.recovery.S1Dialog
import com.tworabbitssoftware.foldmark.feature.recovery.SaveFailedDialog
import com.tworabbitssoftware.foldmark.feature.recovery.SaveStatusLine
import com.tworabbitssoftware.foldmark.feature.recovery.ShareSheet
import com.tworabbitssoftware.foldmark.feature.recovery.ShareState
import com.tworabbitssoftware.foldmark.feature.recovery.UnsavedChangesDialog
import com.tworabbitssoftware.foldmark.feature.settings.ClearPreview
import com.tworabbitssoftware.foldmark.feature.settings.DraftKind
import com.tworabbitssoftware.foldmark.feature.settings.DraftRow
import com.tworabbitssoftware.foldmark.feature.settings.DraftsReport
import com.tworabbitssoftware.foldmark.feature.settings.SettingsScreen
import com.tworabbitssoftware.foldmark.feature.settings.SettingsState
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * WO-25 (M7b, F-86): the Accessibility Test Framework checks of every screen and dialog of builder-2's modules (`feature/home`, `feature/recovery`, `feature/settings`; the search, tool options and signing
 * screens have their checks in their own classes), **each in four variants: light, dark, light at 200% text and dark at 200% text** (08 "Text size", "Contrast"). The checks run on Android 14 and later only (the
 * library's own limit), so run this class on `pdf-phone` or `pdf-fold`.
 *
 * Every root is checked (a dialog is a window of its own), **all violations of all variants are collected** and reported together, so one run lists every gap instead of stopping at the first.
 */
@SdkSuppress(minSdkVersion = ACCESSIBILITY_CHECKS_FROM_API)
class AccessibilityAuditM7bTest {
    @get:Rule val compose = createComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private var dark by mutableStateOf(false)
    private var scale by mutableStateOf(1f)

    private val variants = listOf("light" to (false to 1f), "dark" to (true to 1f), "light 200%" to (false to 2f), "dark 200%" to (true to 2f))

    /** What a control is called in these reports: its tag, else its text, else its spoken name. */
    private fun nameOf(node: androidx.compose.ui.semantics.SemanticsNode): String = node.config.getOrNull(SemanticsProperties.TestTag)
        ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text.take(24) }
        ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        ?: "?"

    /**
     * The click that is not a control: Material's scrim behind a sheet ("Close sheet"; a tap beside the sheet). TalkBack reaches it by its name; the keyboard has the sheet's own Close
     * button and the Back key for the same thing, so it is left out of "every control is reached by Tab".
     */
    private fun isTheScrim(name: String) = name.equals("Close sheet", ignoreCase = true) || name.equals("Dismiss", ignoreCase = true)

    private fun clickableKeys(): Set<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
        .filter { SemanticsProperties.Disabled !in it.config && !isTheScrim(nameOf(it)) }
        .map { "${nameOf(it)}@${it.boundsInWindow}" }
        .toSet()

    private fun focusedKeys(): Set<String> = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)).fetchSemanticsNodes()
        .map { "${nameOf(it)}@${it.boundsInWindow}" }
        .toSet()

    /**
     * Keyboard (and so Switch Access, which uses the same focus): from the first Tab on, the focus goes through the screen, and **every control that can be clicked is reached** by it.
     * The keys go to the window that has the focus (a dialog is a window of its own), as a keyboard on the phone sends them.
     */
    private fun keyboardGaps(screen: String): List<String> {
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val clickable = LinkedHashSet<String>()
        val focused = LinkedHashSet<String>()
        clickable += clickableKeys()
        repeat(clickable.size * 2 + 8) {
            instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB))
            instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_TAB))
            compose.waitForIdle()
            clickable += clickableKeys()
            focused += focusedKeys()
        }
        val tags = { keys: Set<String> -> keys.map { it.substringBefore('@') }.toSet() }
        val missed = tags(clickable) - tags(focused)
        Log.i("FOLDMARK-A11Y", "$screen: keyboard: ${tags(focused).size} of ${tags(clickable).size} clickable controls reached by Tab")
        return if (missed.isEmpty()) emptyList() else listOf("$screen [keyboard]: Tab never reached ${missed.joinToString()} (reached: ${tags(focused).joinToString()})")
    }

    /** Shows [content] and runs the checks in every variant. [after] may open something first (a sheet, a dialog) in each variant. */
    private fun audit(screen: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                FoldmarkTheme(darkTheme = dark) { content() }
            }
        }
        compose.enableAccessibilityChecks()
        val gaps = ArrayList<String>()
        for ((name, v) in variants) {
            compose.runOnUiThread {
                dark = v.first
                scale = v.second
            }
            compose.waitForIdle()
            Thread.sleep(300)
            if (v.second > 1f) saveScreenshot("m7b-" + (screen + " " + name).lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-'))
            val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
            for (i in 0 until roots) {
                try {
                    compose.onAllNodes(isRoot())[i].tryPerformAccessibilityChecks()
                } catch (e: Throwable) {
                    gaps += "$screen [$name, root ${i + 1} of $roots]: ${e.message?.lineSequence()?.take(14)?.joinToString(" | ")}"
                }
            }
        }
        // the keyboard (and Switch Access): every control is reached by Tab (light, 100%)
        compose.runOnUiThread {
            dark = false
            scale = 1f
        }
        compose.waitForIdle()
        gaps += keyboardGaps(screen)
        gaps.forEach { Log.w("FOLDMARK-A11Y", it) }
        assertTrue("accessibility gaps (${gaps.size}):\n" + gaps.joinToString("\n"), gaps.isEmpty())
    }

    // ---------------------------------------------------------------- S-01 Home (feature/home)

    private val zone = ZoneId.systemDefault()
    private val now = ZonedDateTime.of(2026, 11, 13, 22, 30, 0, 0, zone).toInstant().toEpochMilli()
    private fun at(day: Int, hour: Int, minute: Int, month: Int = 11) = ZonedDateTime.of(2026, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun entry(n: Int, name: String, opened: Long, source: String? = "Downloads", page: Int = 3, pages: Int = 12, protectedFile: Boolean = false, failed: Boolean = false, format: com.tworabbitssoftware.foldmark.core.model.DocumentFormat = com.tworabbitssoftware.foldmark.core.model.DocumentFormat.Pdf) =
        RecentEntry(DocumentId("doc-$n"), "content://example/document/$n", name, source, opened, page, pages, openFailed = failed, passwordProtected = protectedFile, format = format)

    private val unsaved = HomeItem(entry(1, "Čačak lease agreement.pdf", at(13, 21, 12), page = 3, pages = 12), WorkState.Unsaved)
    private val pending = HomeItem(entry(2, "Šabac insurance claim.pdf", at(13, 18, 40), source = "Drive", page = 1, pages = 6), WorkState.Pending)
    private val locked = HomeItem(entry(3, "Žabalj payslips 2026.pdf", at(12, 9, 5), source = null, page = -1, pages = 0, protectedFile = true), WorkState.Clean)
    private val plain = HomeItem(entry(4, "Ćuprija supplier contract.pdf", at(12, 16, 0), page = 2, pages = 20), WorkState.Clean)
    private val gone = HomeItem(entry(5, "Đurđevdan scan 0412.pdf", at(11, 10, 0)), WorkState.Clean, available = false)
    private val old = HomeItem(entry(7, "Building code, full edition.pdf", at(10, 8, 0), page = 213, pages = 1240), WorkState.Clean)

    private fun home(state: HomeState) = audit("S-01 Home") {
        HomeScreen(state = state, nowMillis = now, thumbnail = { null }, onOpenFile = {}, onOpen = {}, onFindFile = {}, onRemove = { _, _ -> }, onOpenSettings = {}, onShare = {})
    }

    @Test fun s01HomeTheList() = home(HomeState(listOf(unsaved, pending, locked, plain, gone, old), remember = true, loading = false))

    /** WO-28 step 2 (F-98): the type badge on every entry that is not a PDF (EPUB, the general Office, text, an image), next to the entry's other markers. */
    @Test fun s01HomeWithTypeBadges() {

        val epub = HomeItem(entry(11, "Čačak travel stories.epub", at(13, 20, 0), pages = 240, format = com.tworabbitssoftware.foldmark.core.model.DocumentFormat.Epub), WorkState.Clean)
        val office = HomeItem(entry(12, "Ćuprija budget", at(13, 19, 0), pages = 8, format = com.tworabbitssoftware.foldmark.core.model.DocumentFormat.Office), WorkState.Clean)
        val text = HomeItem(entry(13, "Šabac notes.txt", at(13, 18, 0), pages = 3, format = com.tworabbitssoftware.foldmark.core.model.DocumentFormat.PlainText), WorkState.Clean)
        val image = HomeItem(entry(14, "Žabalj map.png", at(13, 17, 0), source = null, pages = 1, format = com.tworabbitssoftware.foldmark.core.model.DocumentFormat.Image), WorkState.Clean)
        val failedBook = HomeItem(entry(15, "Đurđevdan fairy tales.epub", at(13, 16, 0), failed = true, format = com.tworabbitssoftware.foldmark.core.model.DocumentFormat.Epub), WorkState.Clean)
        home(HomeState(listOf(epub, office, text, image, failedBook, plain), remember = true, loading = false))
    }

    @Test fun s01HomeFirstRunWelcome() = home(HomeState(emptyList(), remember = true, loading = false))

    @Test fun s01HomeRememberOff() = home(HomeState(emptyList(), remember = false, loading = false))

    @Test fun s01HomeLoading() = home(HomeState(emptyList(), remember = true, loading = true))

    // ---------------------------------------------------------------- feature/recovery: the save status line and the dialogs

    private fun pendingInfo(readOnly: Boolean = false, notAvailable: Boolean = false, cantConfirm: Boolean = false, copyConfirmed: Boolean = false, holdsNewVersion: Boolean = false, copyStarted: Boolean = false) = PendingInfo(
        state = PendingState.Interrupted, notAvailable = notAvailable, copyStarted = copyStarted, restoreAvailable = true, backupIntact = true, canFinish = true, keptVersionBytes = 3_000_000,
        heldBytes = 6_000_000, backupCreatedMillis = 1_700_000_000_000, newVersionCopyConfirmed = copyConfirmed, readOnly = readOnly, holdsNewVersion = holdsNewVersion, cantConfirm = cantConfirm,
    )

    /** A few lines at a time: at 200% text ten of them run off the screen, and the screen's edge cuts a button, which ATF then reports as a small target (the first run of this audit). */
    private fun statusLines(name: String, vararg statuses: SaveStatus) = audit("Save status line: $name") {
        androidx.compose.foundation.layout.Column {
            for (status in statuses) SaveStatusLine(status, onSave = {}, onResolve = {})
        }
    }

    @Test fun saveStatusLinesQuiet() = statusLines("quiet", SaveStatus.NoChanges, SaveStatus.Unsaved(4), SaveStatus.SavedJustNow(0))

    @Test fun saveStatusLinesWorking() = statusLines("working", SaveStatus.Saving(37), SaveStatus.Checking)

    @Test fun saveStatusLinesFailed() = statusLines("failed", SaveStatus.NotSaved(FailReason.NoSpace), SaveStatus.MayBeIncomplete(PendingState.AfterS1))

    @Test fun saveStatusLinesUnfinished() = statusLines("unfinished", SaveStatus.CantTell, SaveStatus.HoldsNewVersion)

    @Test fun saveStatusLinesAfterAFailedSave() = statusLines("unsaved after a save that did not finish", SaveStatus.Unsaved(2, lastSaveDidNotFinish = true))

    private val noop = {}

    @Test fun d17PendingSave() = audit("D-17 Finish saving") {
        PendingSaveDialog(pendingInfo(), "Cacak.pdf", "18:32", "6 MB", noop, noop, noop, noop, noop, noop, noop, noop)
    }

    @Test fun d17PendingSaveFileGone() = audit("D-17 (file gone)") {
        PendingSaveDialog(pendingInfo(notAvailable = true, copyConfirmed = true), "Cacak.pdf", "18:32", "6 MB", noop, noop, noop, noop, noop, noop, noop, noop)
    }

    @Test fun d17PendingSaveReadOnly() = audit("D-17 (read only)") {
        PendingSaveDialog(pendingInfo(readOnly = true, holdsNewVersion = true), "Cacak.pdf", "18:32", "6 MB", noop, noop, noop, noop, noop, noop, noop, noop)
    }

    @Test fun d17CantTell() = audit("D-17 can't tell") { CantTellDialog(copyConfirmed = true, onSaveACopy = noop, onRemove = noop, onClose = noop) }

    @Test fun d17RestoreConfirm() = audit("D-17 restore question") { RestoreConfirmDialog("Cacak.pdf", noop, noop) }

    @Test fun d17RemoveConfirm() = audit("D-17 remove question") { RemoveConfirmDialog("Cacak.pdf", "6 MB", "Cacak (copy).pdf", noop, noop) }

    @Test fun d17CantTellRemoveConfirm() = audit("D-17 can't-tell remove question") { CantTellRemoveConfirmDialog("Cacak.pdf", "6 MB", "Cacak (copy).pdf", noop, noop) }

    @Test fun d07ChangedElsewhere() = audit("D-07 file changed elsewhere") {
        androidx.compose.foundation.layout.Box {
            ChangedElsewhereDialog(ChangedElsewhereForm.Normal, "Cacak.pdf", noop, noop, noop, noop)
        }
    }

    @Test fun d07ChangedElsewhereRestore() = audit("D-07 (restore form)") { ChangedElsewhereDialog(ChangedElsewhereForm.Restore, "Cacak.pdf", noop, noop, noop, noop) }

    @Test fun d07ChangedElsewhereCantTell() = audit("D-07 (can't tell form)") { ChangedElsewhereDialog(ChangedElsewhereForm.CantTell, "Cacak.pdf", noop, noop, noop, noop) }

    @Test fun d05ReadOnly() = audit("D-05 read only") { ReadOnlyDialog(CopyReason.ReadOnly, noop, noop) }

    @Test fun d05Repaired() = audit("D-05 repaired") { ReadOnlyDialog(CopyReason.Repaired, noop, noop) }

    @Test fun d11Discard() = audit("D-11 discard") { DiscardDialog(noop, noop) }

    @Test fun recoverRestore() = audit("Recover (restore)") { RecoverDialog(RecoverForm.Restore, "Cacak.pdf", 3, "18:32", noop, noop, noop, noop) }

    @Test fun recoverAsCopy() = audit("Recover (as copy)") { RecoverDialog(RecoverForm.AsCopy, "Cacak.pdf", 3, "18:32", noop, noop, noop, noop) }

    @Test fun d02UnsavedChanges() = audit("D-02 unsaved changes") { UnsavedChangesDialog(true, noop, noop, noop, noop) }

    @Test fun d02UnsavedChangesCannotSaveOver() = audit("D-02 (cannot save over)") { UnsavedChangesDialog(false, noop, noop, noop, noop) }

    @Test fun s1Dialog() = audit("S1 save a copy") { S1Dialog(3, noop, noop) }

    @Test fun putBack() = audit("Put back") { PutBackDialog(noop, noop) }

    @Test fun saveFailed() = audit("Save failed") { SaveFailedDialog(FailReason.NoSpace, noop, noop, noop) }

    @Test fun lowStorage() = audit("Low storage") { LowStorageDialog("120 MB", noop, noop) }

    @Test fun restoreFailed() = audit("Restore failed") { RestoreFailedDialog(noop, noop, noop) }

    @Test fun findFileRefused() = audit("Find file refused") { FindFileRefusedDialog(noop) }

    @Test fun shareSheetChoosing() = audit("SH-05 Share") {
        ShareSheet(ShareState.Choosing("Lease agreement.pdf", changes = 4, original = OriginalShare.LastSaved, canShareChanges = true), noop, noop, noop)
    }

    @Test fun shareSheetOldVersion() = audit("SH-05 Share (old version)") {
        ShareSheet(ShareState.Choosing("Insurance claim.pdf", changes = 3, original = OriginalShare.OldVersion, canShareChanges = true), noop, noop, noop)
    }

    @Test fun shareSheetPreparing() = audit("SH-05 Share (preparing)") { ShareSheet(ShareState.Preparing, noop, noop, noop) }

    // F-71 (cycle keep-a-copy): the Save a copy sheet in its states and the keep line, in the four looks
    private val aCopyPlan = com.tworabbitssoftware.foldmark.feature.recovery.CopyPlan("Lease agreement (copy).pdf", "application/pdf", withChanges = true, becomesOpenDocument = true)

    @Test fun saveACopySheet() = audit("Save a copy sheet") {
        com.tworabbitssoftware.foldmark.feature.recovery.SaveCopySheet(com.tworabbitssoftware.foldmark.feature.recovery.CopySheet.Open(aCopyPlan, aCopyPlan.fileName), {}, noop, noop, noop)
    }

    @Test fun saveACopySheetSaving() = audit("Save a copy sheet (saving)") {
        com.tworabbitssoftware.foldmark.feature.recovery.SaveCopySheet(com.tworabbitssoftware.foldmark.feature.recovery.CopySheet.Open(aCopyPlan, aCopyPlan.fileName, saving = true), {}, noop, noop, noop)
    }

    @Test fun saveACopySheetNoSpace() = audit("Save a copy sheet (not enough space)") {
        com.tworabbitssoftware.foldmark.feature.recovery.SaveCopySheet(
            com.tworabbitssoftware.foldmark.feature.recovery.CopySheet.Open(aCopyPlan, aCopyPlan.fileName, problem = com.tworabbitssoftware.foldmark.feature.recovery.CopyProblem.NoSpace), {}, noop, noop, noop,
        )
    }

    @Test fun saveACopySheetCantWrite() = audit("Save a copy sheet (can't be written to)") {
        com.tworabbitssoftware.foldmark.feature.recovery.SaveCopySheet(
            com.tworabbitssoftware.foldmark.feature.recovery.CopySheet.Open(aCopyPlan, aCopyPlan.fileName, problem = com.tworabbitssoftware.foldmark.feature.recovery.CopyProblem.CantWrite), {}, noop, noop, noop,
        )
    }

    @Test fun keepLine() = audit("the keep line") { com.tworabbitssoftware.foldmark.feature.viewer.KeepLineBar(com.tworabbitssoftware.foldmark.feature.viewer.KeepLine("Gmail") {}, onClose = {}) }

    @Test fun keepLineFromAnotherApp() = audit("the keep line (no name)") { com.tworabbitssoftware.foldmark.feature.viewer.KeepLineBar(com.tworabbitssoftware.foldmark.feature.viewer.KeepLine(null) {}, onClose = {}) }

    // ---------------------------------------------------------------- F-50 forms (feature/forms; the reviewer's NIT-2 in rq-bf7e0427c004): the bar, the hint, SH-10 and D-12

    private val formOptions = listOf(
        com.tworabbitssoftware.foldmark.core.model.FieldOption("RS", "Serbia"),
        com.tworabbitssoftware.foldmark.core.model.FieldOption("DE", "Germany"),
        com.tworabbitssoftware.foldmark.core.model.FieldOption("JP", "Japan"),
    )

    private fun formField(kind: com.tworabbitssoftware.foldmark.core.model.FormFieldKind, value: String, multi: Boolean = false, editable: Boolean = false) =
        com.tworabbitssoftware.foldmark.core.model.FormField(
            com.tworabbitssoftware.foldmark.core.model.FormFieldId("country"), 0, kind, "Country",
            listOf(com.tworabbitssoftware.foldmark.core.model.FieldWidget(com.tworabbitssoftware.foldmark.core.model.PageRect(0f, 0f, 10f, 10f))),
            value, options = formOptions, multiSelect = multi, editable = editable,
        )

    @Test fun f50FormBar() = audit("F-50 form bar") { com.tworabbitssoftware.foldmark.feature.forms.FormBar(com.tworabbitssoftware.foldmark.feature.forms.FormBarState("Full name", 2, 6), noop, noop, noop) }

    @Test fun f50FormHint() = audit("F-50 form hint") { com.tworabbitssoftware.foldmark.feature.forms.FormHint(2, 6, false, noop, noop) }

    @Test fun f50FormHintFieldsShown() = audit("F-50 form hint (fields shown)") { com.tworabbitssoftware.foldmark.feature.forms.FormHint(2, 6, true, noop, noop) }

    @Test fun sh10ChooseOne() = audit("SH-10 choose one") {
        com.tworabbitssoftware.foldmark.feature.forms.ChoiceSheet(formField(com.tworabbitssoftware.foldmark.core.model.FormFieldKind.DropDown, "DE"), 3, 6, {}, {}, noop, noop)
    }

    @Test fun sh10ChooseAny() = audit("SH-10 choose any") {
        com.tworabbitssoftware.foldmark.feature.forms.ChoiceSheet(formField(com.tworabbitssoftware.foldmark.core.model.FormFieldKind.List, "DE", multi = true), 3, 6, {}, {}, noop, noop)
    }

    @Test fun sh10TypeYourOwn() = audit("SH-10 or type your own") {
        com.tworabbitssoftware.foldmark.feature.forms.ChoiceSheet(formField(com.tworabbitssoftware.foldmark.core.model.FormFieldKind.DropDown, "Čačak", editable = true), 3, 6, {}, {}, noop, noop)
    }

    @Test fun d12FillingUnavailable() = audit("D-12 filling in is unavailable") { com.tworabbitssoftware.foldmark.feature.forms.FormRestrictedDialog(noop) }

    // ---------------------------------------------------------------- S-06 Settings (feature/settings)

    private class NoActions : com.tworabbitssoftware.foldmark.feature.settings.SettingsActions {
        override fun setRememberPosition(on: Boolean) {}
        override fun setKeepScreenOn(on: Boolean) {}
        override fun setDefaultZoom(zoom: com.tworabbitssoftware.foldmark.core.model.DefaultZoom) {}
        override fun setAskBeforeLinks(on: Boolean) {}
        override suspend fun deleteSavedSignatures() = true
        override fun setDrawWithStylusOnly(on: Boolean) {}
        override fun setAuthorName(text: String) {}
        override fun setSaveAutomatically(on: Boolean) {}
        override fun setRememberRecent(on: Boolean) {}
        override fun setColourMode(mode: com.tworabbitssoftware.foldmark.core.model.ColourMode) {}
        override fun setColourTheme(theme: com.tworabbitssoftware.foldmark.core.model.ColourTheme) {}
        override suspend fun clearPreview() = ClearPreview(clearable = 3, staying = 2)
        override suspend fun clearRecent() = com.tworabbitssoftware.foldmark.feature.settings.ClearOutcome(3, 2)
        override suspend fun drafts() = DraftsReport(listOf(DraftRow("doc-1", "Čačak lease agreement.pdf", 120_000L, DraftKind.Deletable)))
        override suspend fun deleteAllDrafts() = com.tworabbitssoftware.foldmark.feature.settings.DeleteDraftsOutcome(1, 0, 0)
        override fun resetAll() {}
    }

    private var showDrafts by mutableStateOf(false)

    private fun settings(state: SettingsState, drafts: Boolean = false) = audit("S-06 Settings" + if (drafts) " (drafts)" else "") {
        showDrafts = drafts
        SettingsScreen(state, NoActions(), onBack = {}, showDrafts = showDrafts, onShowDrafts = { showDrafts = it }, onHelp = {}, onAbout = {}, onOpenSignatures = {})
    }

    @Test fun s06Settings() = settings(SettingsState(appVersion = "1.0-test"))

    @Test fun s06SettingsWithSignaturesAndDrafts() = settings(SettingsState(appVersion = "1.0-test", savedSignatures = 2, savedInitials = 1, draftFiles = 3, draftBytes = 5_000_000))

    @Test fun s06SettingsDrafts() = settings(SettingsState(appVersion = "1.0-test", draftFiles = 1, draftBytes = 120_000), drafts = true)
}

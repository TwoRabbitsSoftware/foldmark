// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.settings

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import com.tworabbitssoftware.foldmark.core.model.ColourMode
import com.tworabbitssoftware.foldmark.core.model.AuthorName
import com.tworabbitssoftware.foldmark.core.model.ColourTheme
import com.tworabbitssoftware.foldmark.core.model.DefaultZoom
import com.tworabbitssoftware.foldmark.core.model.PageColors
import com.tworabbitssoftware.foldmark.ui.design.ColourThemes
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.HeldKeyboard
import com.tworabbitssoftware.foldmark.ui.design.rememberKeyboardAcrossTurns
import kotlinx.coroutines.launch

/**
 * S-06 Settings (04, 10-settings, F-80). **Changes apply at once** and are kept (the app writes each one as it is made). The screen decides nothing about files: the two actions that touch them,
 * Clear recent files and Delete drafts, ask first, say what is lost, and leave the work to [actions].
 *
 * @param topInset how far down from the top of this screen the system's own bars reach (the status bar and the framework's title bar): the top bar starts below it. The app measures it, as for Home.
 * @param onHelp opens Help (S-09, the list of topics); null hides its row, so no dead link is shown.
 * @param onAbout opens About, licences and source code (S-09); null hides its row. Its line says the version ([SettingsState.appVersion]).
 * @param showDrafts whether the per-file list of drafts is the page shown; the app keeps it (and handles system Back: from the list back to Settings, from Settings out), so a turn of the phone keeps the page.
 */
@Composable
fun SettingsScreen(
    state: SettingsState,
    actions: SettingsActions,
    onBack: () -> Unit,
    showDrafts: Boolean,
    onShowDrafts: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    topInset: Dp = 0.dp,
    onHelp: (() -> Unit)? = null,
    onAbout: (() -> Unit)? = null,
    onOpenSignatures: (() -> Unit)? = null,
) {
    if (showDrafts) {
        DraftsPage(actions, onBack = { onShowDrafts(false) }, topInset, modifier)
    } else {
        MainPage(state, actions, onBack, onOpenDrafts = { onShowDrafts(true) }, topInset, onHelp, onAbout, modifier, onOpenSignatures)
    }
}

// ---------------------------------------------------------------- the main page

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MainPage(
    state: SettingsState,
    actions: SettingsActions,
    onBack: () -> Unit,
    onOpenDrafts: () -> Unit,
    topInset: Dp,
    onHelp: (() -> Unit)?,
    onAbout: (() -> Unit)?,
    modifier: Modifier,
    onOpenSignatures: (() -> Unit)? = null,
) {
    val colors = FoldmarkTheme.colors
    val scope = rememberCoroutineScope()
    var clearPreview by remember { mutableStateOf<ClearPreview?>(null) }
    var clearFailed by remember { mutableStateOf(false) }
    var askReset by remember { mutableStateOf(false) }
    var askDeleteSignatures by remember { mutableStateOf(false) }
    var askDeleteBookmarks by remember { mutableStateOf<Int?>(null) } // the count the question names (0: only files that could not be read); null: not asked
    var deleteBookmarksFailed by remember { mutableStateOf(false) }
    var deleteSignaturesFailed by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize().background(colors.bg).testTag(SettingsTags.SCREEN)) {
        TopBar(stringResource(R.string.settings_title), onBack, topInset, SettingsTags.BACK, SettingsTags.TITLE)
        // the scrolling area itself ends above the navigation bar and starts clear of the side bars: a control scrolled into view is never under a bar (04, "System bars and insets")
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            // ---- Appearance
            Section(R.string.settings_appearance)
            ChoiceBlock(stringResource(R.string.settings_light_dark), null) {
                for ((mode, label) in listOf(ColourMode.System to R.string.settings_mode_system, ColourMode.Light to R.string.settings_mode_light, ColourMode.Dark to R.string.settings_mode_dark)) {
                    Choice(stringResource(label), selected = state.colourMode == mode, enabled = true, tag = SettingsTags.choice("mode", mode.key)) { actions.setColourMode(mode) }
                }
            }
            ChoiceBlock(stringResource(R.string.settings_colour_theme), null) {
                for (theme in ColourTheme.entries) {
                    val available = theme != ColourTheme.Wallpaper || state.wallpaperAvailable
                    val swatch = ColourThemes.of(theme, dark = false).accent
                    Choice(
                        label = stringResource(themeLabel(theme)), selected = state.colourTheme == theme, enabled = available, tag = SettingsTags.choice("theme", theme.key),
                        swatch = if (theme == ColourTheme.Wallpaper) null else swatch,
                    ) { actions.setColourTheme(theme) }
                }
            }
            if (!state.wallpaperAvailable) {
                Text(
                    stringResource(R.string.settings_wallpaper_needs_12), color = colors.muted, fontSize = 13.sp, lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp).testTag(SettingsTags.WALLPAPER_REASON),
                )
            } else if (state.colourTheme == ColourTheme.Wallpaper && FoldmarkTheme.wallpaperFellBack) {
                Text(
                    stringResource(R.string.settings_wallpaper_fell_back), color = colors.muted, fontSize = 13.sp, lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp).testTag(SettingsTags.WALLPAPER_FELL_BACK),
                )
            }

            // ---- Reading
            Section(R.string.settings_reading)
            SwitchRow(R.string.settings_remember_position, R.string.settings_remember_position_note, state.rememberPosition, SettingsTags.REMEMBER_POSITION, actions::setRememberPosition)
            ChoiceBlock(stringResource(R.string.settings_default_zoom), null) {
                Choice(stringResource(R.string.settings_zoom_fit_width), selected = state.defaultZoom == DefaultZoom.FitWidth, enabled = true, tag = SettingsTags.choice("zoom", DefaultZoom.FitWidth.key)) {
                    actions.setDefaultZoom(DefaultZoom.FitWidth)
                }
                Choice(stringResource(R.string.settings_zoom_fit_page), selected = state.defaultZoom == DefaultZoom.FitPage, enabled = true, tag = SettingsTags.choice("zoom", DefaultZoom.FitPage.key)) {
                    actions.setDefaultZoom(DefaultZoom.FitPage)
                }
            }
            SwitchRow(R.string.settings_ask_links, R.string.settings_ask_links_note, state.askBeforeLinks, SettingsTags.ASK_LINKS, actions::setAskBeforeLinks)
            // F-20: the same stored setting as the Document menu's row (SH-04)
            ChoiceBlock(stringResource(R.string.settings_page_colours), stringResource(R.string.settings_page_colours_note)) {
                for ((choice, label) in listOf(PageColors.Normal to R.string.settings_page_colours_normal, PageColors.Dim to R.string.settings_page_colours_dim, PageColors.Night to R.string.settings_page_colours_night)) {
                    Choice(stringResource(label), selected = state.pageColors == choice, enabled = true, tag = SettingsTags.choice("page_colors", choice.key)) { actions.setPageColors(choice) }
                }
            }
            SwitchRow(R.string.settings_keep_screen_on, R.string.settings_keep_screen_on_note, state.keepScreenOn, SettingsTags.KEEP_SCREEN_ON, actions::setKeepScreenOn)
            // F-24 (0.9.3): off by default
            SwitchRow(R.string.settings_volume_keys, R.string.settings_volume_keys_note, state.volumeKeys, SettingsTags.VOLUME_KEYS, actions::setVolumeKeys)

            // ---- Marking up (F-43 the author name, F-84 the stylus; the pressure setting comes with its feature)
            Section(R.string.settings_marking_up)
            AuthorNameRow(state.authorName, actions::setAuthorName)
            SwitchRow(R.string.settings_stylus_only, R.string.settings_stylus_only_note, state.drawWithStylusOnly, SettingsTags.STYLUS_ONLY, actions::setDrawWithStylusOnly)

            // ---- Signatures (F-51: up to five, kept in this app's private storage, deletable here)
            if (onOpenSignatures != null) {
                Section(R.string.settings_signatures)
                val kept = state.savedSignatures + state.savedInitials
                val note = if (kept == 0) stringResource(R.string.settings_signatures_none) else stringResource(R.string.settings_signatures_summary, pluralStringResource(R.plurals.settings_signature_count, state.savedSignatures, state.savedSignatures), pluralStringResource(R.plurals.settings_initials_count, state.savedInitials, state.savedInitials))
                ActionRow(stringResource(R.string.settings_saved_signatures), note, SettingsTags.SIGNATURES, onClick = onOpenSignatures)
            }

            // ---- Saving
            Section(R.string.settings_saving)
            SwitchRow(
                R.string.settings_save_automatically, if (state.saveAutomatically) R.string.settings_save_automatically_on else R.string.settings_save_automatically_off,
                state.saveAutomatically, SettingsTags.SAVE_AUTOMATICALLY, actions::setSaveAutomatically,
            )

            // ---- Recent files
            Section(R.string.settings_recent)
            SwitchRow(
                R.string.settings_remember_recent, if (state.rememberRecent) R.string.settings_remember_recent_on else R.string.settings_remember_recent_off,
                state.rememberRecent, SettingsTags.REMEMBER_RECENT, actions::setRememberRecent,
            )
            ActionRow(stringResource(R.string.settings_clear_recent), stringResource(R.string.settings_clear_recent_note), SettingsTags.CLEAR_RECENT) {
                scope.launch { clearPreview = actions.clearPreview() }
            }

            // ---- Storage and reset
            Section(R.string.settings_storage)
            val context = LocalContext.current
            val draftsNote = if (state.draftFiles == 0) {
                stringResource(R.string.settings_drafts_none)
            } else {
                stringResource(R.string.settings_drafts_summary, pluralStringResource(R.plurals.settings_files, state.draftFiles, state.draftFiles), Formatter.formatShortFileSize(context, state.draftBytes))
            }
            ActionRow(stringResource(R.string.settings_delete_drafts), draftsNote, SettingsTags.DELETE_DRAFTS, onClick = onOpenDrafts)
            if (onOpenSignatures != null) ActionRow(stringResource(R.string.settings_delete_signatures), stringResource(R.string.settings_delete_signatures_note), SettingsTags.DELETE_SIGNATURES) { askDeleteSignatures = true }
            // F-21: "12 bookmarks in 3 files"; unavailable, with "No bookmarks", when there are none. Reset all settings does not touch them.
            val bookmarkNote = if (state.bookmarks == 0) {
                stringResource(if (state.bookmarkUnreadable > 0) R.string.settings_bookmarks_unreadable else R.string.settings_bookmarks_none)
            } else {
                stringResource(R.string.settings_bookmarks_summary, pluralStringResource(R.plurals.settings_bookmark_count, state.bookmarks, state.bookmarks), pluralStringResource(R.plurals.settings_files, state.bookmarkFiles, state.bookmarkFiles))
            }
            ActionRow(stringResource(R.string.settings_delete_bookmarks), bookmarkNote, SettingsTags.DELETE_BOOKMARKS, enabled = state.bookmarks > 0 || state.bookmarkUnreadable > 0) { askDeleteBookmarks = state.bookmarks }
            ActionRow(stringResource(R.string.settings_reset_all), stringResource(R.string.settings_reset_all_note), SettingsTags.RESET_ALL) { askReset = true }

            // ---- About
            if (onHelp != null || onAbout != null) Section(R.string.settings_help_section)
            if (onHelp != null) ActionRow(stringResource(R.string.settings_help), stringResource(R.string.settings_help_note), SettingsTags.HELP, onClick = onHelp)
            if (onAbout != null) {
                ActionRow(
                    stringResource(R.string.settings_about), stringResource(R.string.settings_about_note, state.appVersion), SettingsTags.ABOUT, onClick = onAbout,
                )
            }
        }
    }

    clearPreview?.let { preview ->
        ClearRecentDialog(
            preview,
            onConfirm = {
                clearPreview = null
                scope.launch { if (actions.clearRecent().failed) clearFailed = true }
            },
            onCancel = { clearPreview = null },
        )
    }
    if (clearFailed) {
        AlertDialog(
            onDismissRequest = { clearFailed = false },
            text = { Text(stringResource(R.string.settings_clear_failed)) },
            confirmButton = { TextButton(onClick = { clearFailed = false }, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.CLEAR_RESULT_OK)) { Text(stringResource(android.R.string.ok)) } },
            modifier = Modifier.testTag(SettingsTags.CLEAR_RESULT),
        )
    }
    askDeleteBookmarks?.let { asked ->
        // the number is the one the question showed, so "Delete all 12 bookmarks?" says what the row said
        AlertDialog(
            onDismissRequest = { askDeleteBookmarks = null },
            title = { Text(if (asked > 0) pluralStringResource(R.plurals.settings_delete_bookmarks_title, asked, asked) else stringResource(R.string.settings_delete_bookmarks_unreadable_title)) },
            text = { Text(stringResource(R.string.settings_delete_bookmarks_body)) },
            confirmButton = {
                TextButton(onClick = { askDeleteBookmarks = null; scope.launch { if (!actions.deleteAllBookmarks()) deleteBookmarksFailed = true } }, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.DELETE_BOOKMARKS_CONFIRM)) { Text(stringResource(R.string.settings_delete_bookmarks_confirm)) }
            },
            dismissButton = { TextButton(onClick = { askDeleteBookmarks = null }, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.DELETE_BOOKMARKS_CANCEL)) { Text(stringResource(android.R.string.cancel)) } },
            modifier = Modifier.testTag(SettingsTags.DELETE_BOOKMARKS_DIALOG),
        )
    }
    if (deleteBookmarksFailed) {
        AlertDialog(
            onDismissRequest = { deleteBookmarksFailed = false },
            text = { Text(stringResource(R.string.settings_delete_bookmarks_failed)) },
            confirmButton = { TextButton(onClick = { deleteBookmarksFailed = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(android.R.string.ok)) } },
            modifier = Modifier.testTag(SettingsTags.DELETE_BOOKMARKS_RESULT),
        )
    }
    if (askDeleteSignatures) {
        AlertDialog(
            onDismissRequest = { askDeleteSignatures = false },
            title = { Text(stringResource(R.string.settings_delete_signatures_title)) },
            text = { Text(stringResource(R.string.settings_delete_signatures_body)) },
            confirmButton = {
                TextButton(onClick = { askDeleteSignatures = false; scope.launch { if (!actions.deleteSavedSignatures()) deleteSignaturesFailed = true } }, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.DELETE_SIGNATURES_CONFIRM)) { Text(stringResource(R.string.settings_delete_signatures_confirm)) }
            },
            dismissButton = { TextButton(onClick = { askDeleteSignatures = false }, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.DELETE_SIGNATURES_CANCEL)) { Text(stringResource(android.R.string.cancel)) } },
            modifier = Modifier.testTag(SettingsTags.DELETE_SIGNATURES_DIALOG),
        )
    }
    if (deleteSignaturesFailed) {
        AlertDialog(
            onDismissRequest = { deleteSignaturesFailed = false },
            text = { Text(stringResource(R.string.settings_delete_signatures_failed)) },
            confirmButton = { TextButton(onClick = { deleteSignaturesFailed = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(android.R.string.ok)) } },
            modifier = Modifier.testTag(SettingsTags.DELETE_SIGNATURES_RESULT),
        )
    }
    if (askReset) {
        AlertDialog(
            onDismissRequest = { askReset = false },
            title = { Text(stringResource(R.string.settings_reset_title)) },
            text = { Text(stringResource(R.string.settings_reset_body)) },
            confirmButton = {
                TextButton(onClick = { askReset = false; actions.resetAll() }, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.RESET_CONFIRM)) { Text(stringResource(R.string.settings_reset_confirm)) }
            },
            dismissButton = { TextButton(onClick = { askReset = false }, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.RESET_CANCEL)) { Text(stringResource(android.R.string.cancel)) } },
            modifier = Modifier.testTag(SettingsTags.RESET_DIALOG),
        )
    }
}

private fun themeLabel(theme: ColourTheme): Int = when (theme) {
    ColourTheme.Ink -> R.string.settings_theme_ink
    ColourTheme.Sage -> R.string.settings_theme_sage
    ColourTheme.Plum -> R.string.settings_theme_plum
    ColourTheme.Ember -> R.string.settings_theme_ember
    ColourTheme.Wallpaper -> R.string.settings_theme_wallpaper
}

/**
 * The question before Clear recent files (INV-1, S-06): **how many go and how many stay** (a file with unsaved changes or an unfinished save stays on Home, with its access), and that the files
 * themselves are not deleted. With nothing to clear it only says why.
 */
@Composable
private fun ClearRecentDialog(preview: ClearPreview, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val staying = if (preview.staying > 0) pluralStringResource(R.plurals.settings_clear_staying, preview.staying, preview.staying) else null
    if (preview.clearable == 0) {
        AlertDialog(
            onDismissRequest = onCancel,
            title = { Text(stringResource(R.string.settings_clear_nothing_title)) },
            text = { Text(staying ?: stringResource(R.string.settings_clear_nothing_empty)) },
            confirmButton = { TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.CLEAR_CANCEL)) { Text(stringResource(android.R.string.ok)) } },
            modifier = Modifier.testTag(SettingsTags.CLEAR_DIALOG),
        )
        return
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.settings_clear_title)) },
        text = {
            Column {
                Text(pluralStringResource(R.plurals.settings_clear_body, preview.clearable, preview.clearable))
                if (staying != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(staying)
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.CLEAR_CONFIRM)) { Text(stringResource(R.string.settings_clear_confirm)) } },
        dismissButton = { TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.CLEAR_CANCEL)) { Text(stringResource(android.R.string.cancel)) } },
        modifier = Modifier.testTag(SettingsTags.CLEAR_DIALOG),
    )
}

// ---------------------------------------------------------------- the per-file list of drafts

/**
 * "Delete drafts" (S-06, F-72, Q-06): the real total, the **per-file list**, and the action. **Pending saves are listed but never deleted** ("Finish saving or restore the old version first", INV-1);
 * so are an open document's changes (its own Discard) and a recovered document (its own Remove). Clearing asks first and names what is lost.
 */
@Composable
private fun DraftsPage(actions: SettingsActions, onBack: () -> Unit, topInset: Dp, modifier: Modifier) {
    val colors = FoldmarkTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<DraftsReport?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var asking by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<DeleteDraftsOutcome?>(null) }
    LaunchedEffect(reload) { report = actions.drafts() }

    Column(modifier.fillMaxSize().background(colors.bg).testTag(SettingsTags.DRAFTS_SCREEN)) {
        TopBar(stringResource(R.string.settings_drafts_title), onBack, topInset, SettingsTags.DRAFTS_BACK, SettingsTags.TITLE)
        // the scrolling area itself ends above the navigation bar and starts clear of the side bars: a control scrolled into view is never under a bar (04, "System bars and insets")
        val current = report
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            if (current == null || current.rows.isEmpty()) {
                Text(
                    stringResource(R.string.settings_drafts_empty), color = colors.muted, fontSize = 16.sp, lineHeight = 24.sp,
                    modifier = Modifier.padding(16.dp).testTag(SettingsTags.DRAFTS_EMPTY),
                )
            } else {
                Text(
                    if (current.deletableFiles == 0) {
                        stringResource(R.string.settings_drafts_nothing_to_delete)
                    } else {
                        stringResource(R.string.settings_drafts_summary, pluralStringResource(R.plurals.settings_files, current.deletableFiles, current.deletableFiles), Formatter.formatShortFileSize(context, current.deletableBytes))
                    },
                    color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(16.dp).testTag(SettingsTags.DRAFTS_TOTAL),
                )
                for (row in current.rows) DraftLine(row, Formatter.formatShortFileSize(context, row.sizeBytes))
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = { asking = true },
                    enabled = current.deletableFiles > 0,
                    modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp).testTag(SettingsTags.DRAFTS_DELETE),
                ) {
                    Text(stringResource(R.string.settings_drafts_delete), color = if (current.deletableFiles > 0) colors.danger else colors.muted, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    val shown = report
    if (asking && shown != null) {
        DeleteDraftsDialog(
            shown, context,
            onConfirm = {
                asking = false
                scope.launch {
                    outcome = actions.deleteAllDrafts()
                    reload++
                }
            },
            onCancel = { asking = false },
        )
    }
    outcome?.let { done ->
        AlertDialog(
            onDismissRequest = { outcome = null },
            text = {
                Column {
                    Text(pluralStringResource(R.plurals.settings_drafts_deleted, done.deleted, done.deleted))
                    if (done.failed > 0) {
                        Spacer(Modifier.height(8.dp))
                        Text(pluralStringResource(R.plurals.settings_drafts_failed, done.failed, done.failed))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { outcome = null }, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.DRAFTS_RESULT_OK)) { Text(stringResource(android.R.string.ok)) } },
            modifier = Modifier.testTag(SettingsTags.DRAFTS_RESULT),
        )
    }
}

@Composable
private fun DraftLine(row: DraftRow, size: String) {
    val colors = FoldmarkTheme.colors
    val note = when (row.kind) {
        DraftKind.Deletable -> stringResource(R.string.settings_draft_deletable, size)
        DraftKind.Pending -> stringResource(R.string.settings_draft_pending)
        DraftKind.OpenNow -> stringResource(R.string.settings_draft_open)
        DraftKind.Recovered -> stringResource(R.string.settings_draft_recovered)
    }
    val spoken = stringResource(R.string.settings_draft_spoken, row.name, note)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .testTag(SettingsTags.draftRow(row.id)),
    ) {
        Text(row.name, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(note, color = if (row.kind == DraftKind.Deletable) colors.muted else colors.warnText, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

/** The question before Delete all drafts: it **names what is lost** (how many files, how much, which files) and that the files themselves stay; and which files are listed but not deleted. */
@Composable
private fun DeleteDraftsDialog(report: DraftsReport, context: android.content.Context, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val names = report.deletable.map { it.name }
    val shownNames = names.take(MAX_NAMED)
    val more = names.size - shownNames.size
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.settings_drafts_dialog_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    pluralStringResource(
                        R.plurals.settings_drafts_dialog_body, report.deletableFiles, report.deletableFiles, Formatter.formatShortFileSize(context, report.deletableBytes),
                    ),
                )
                Spacer(Modifier.height(8.dp))
                for (name in shownNames) Text("• $name", maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (more > 0) Text(pluralStringResource(R.plurals.settings_drafts_and_more, more, more))
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.settings_drafts_dialog_files_stay))
                if (report.keptFiles > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(pluralStringResource(R.plurals.settings_drafts_dialog_kept, report.keptFiles, report.keptFiles))
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.DRAFTS_CONFIRM)) { Text(stringResource(R.string.settings_drafts_dialog_confirm)) } },
        dismissButton = { TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp).testTag(SettingsTags.DRAFTS_CANCEL)) { Text(stringResource(android.R.string.cancel)) } },
        modifier = Modifier.testTag(SettingsTags.DRAFTS_DIALOG),
    )
}

private const val MAX_NAMED = 5

// ---------------------------------------------------------------- the parts

@Composable
internal fun TopBar(title: String, onBack: () -> Unit, topInset: Dp, backTag: String, titleTag: String, backLabel: String = stringResource(R.string.settings_back)) {
    val colors = FoldmarkTheme.colors
    Row(
        Modifier
            // above the scrolled rows in the order the screen reader and the touch-target check see them: a row that is scrolled partly up under the bar still has its whole box, and without this it covers the lower part of
            // the Back button for them (found on pdf-phone at 200% text: Back read as 56 by 32 dp after the list was scrolled to the signatures row, the reviewer's MIN-2)
            .zIndex(1f)
            .fillMaxWidth()
            .background(colors.bar)
            .padding(top = topInset)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clickable(role = Role.Button, onClick = onBack)
                .semantics { contentDescription = backLabel }
                .testTag(backTag),
            contentAlignment = Alignment.Center,
        ) { Canvas(Modifier.size(24.dp)) { backChevron(colors.text) } }
        Text(title, color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(end = 16.dp).testTag(titleTag).semantics { heading() })
    }
}

private fun DrawScope.backChevron(color: Color) {
    val w = size.width
    val h = size.height
    val path = Path().apply {
        moveTo(w * 0.62f, h * 0.2f)
        lineTo(w * 0.34f, h * 0.5f)
        lineTo(w * 0.62f, h * 0.8f)
    }
    drawPath(path, color, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

@Composable
private fun Section(title: Int) {
    Text(
        stringResource(title).uppercase(), color = FoldmarkTheme.colors.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, end = 16.dp, bottom = 4.dp).semantics { heading() },
    )
}

/** How long a typed name waits for more typing before it is kept. */
private const val AUTHOR_NAME_PAUSE_MILLIS = 800L

/**
 * "Author name for annotations" (F-43): free text, blank by default. The name is kept when the person finishes (the keyboard's Done, or the field loses the focus, or the screen goes) or stops typing for
 * a moment, never on every letter. It says in plain words what it does and that **blank writes no author and the name is never taken from an account** (09 Privacy).
 */
@Composable
private fun AuthorNameRow(current: String, onChange: (String) -> Unit) {
    val colors = FoldmarkTheme.colors
    // What was typed stays as typed, spaces and all: the stored name is the cleaned one, and **our own keep coming back does not replace the field** (a trailing space typed before a pause, "Cacak " and then
    // "Studio", was lost when the cleaned "Cacak" came back and replaced the field, the reviewer's MIN-1). **A change from outside does** (a "Reset all settings" while the cursor is still in the field): the stored
    // name is then none of the names this row handed on.
    // kept through a turn or a fold, with the cursor (06)
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(current, TextRange(current.length))) }
    val text = field.text
    val across = rememberKeyboardAcrossTurns() // K10: a turn or a fold gives the keyboard back
    val title = stringResource(R.string.settings_author)
    val note = stringResource(R.string.settings_author_note)
    val latest by rememberUpdatedState(text)
    // the cleaned name last handed on (or that came in): the Done key, leaving the field, the pause and closing the screen may all ask to keep the same name, and it goes once
    val handedOn = remember { arrayOf(AuthorName.clean(current)) }
    // the names handed on that have not come back yet: the stored name echoes each of them, in order
    val inFlight = remember { ArrayList<String>() }
    val change by rememberUpdatedState(onChange)
    fun keep() {
        val cleaned = AuthorName.clean(latest)
        if (cleaned != handedOn[0]) {
            handedOn[0] = cleaned
            inFlight.add(cleaned)
            change(cleaned)
        }
    }
    LaunchedEffect(current) {
        val echo = inFlight.indexOf(current)
        if (echo >= 0) {
            repeat(echo + 1) { inFlight.removeAt(0) } // our own keep, or an older one, coming back: the field stays as it is
        } else {
            inFlight.clear()
            handedOn[0] = AuthorName.clean(current)
            field = field.copy(text = current) // changed from outside
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { keep() } }
    // a name that was typed and left alone is kept after a short pause too (the Done key, leaving the field and closing Settings keep it at once), so a person who types and puts the phone away loses nothing
    LaunchedEffect(text) {
        if (AuthorName.clean(text) != handedOn[0]) {
            kotlinx.coroutines.delay(AUTHOR_NAME_PAUSE_MILLIS)
            keep()
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(SettingsTags.AUTHOR_NAME), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Text(note, color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp)
        HeldKeyboard(across) {
            androidx.compose.foundation.text.BasicTextField(
                value = field,
                onValueChange = { field = it },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = colors.text, fontSize = 16.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.accent),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { keep() }),
                decorationBox = { inner ->
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).background(colors.field, RoundedCornerShape(12.dp)).border(1.dp, colors.outline, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (text.isEmpty()) Text(stringResource(R.string.settings_author_hint), color = colors.muted, fontSize = 16.sp)
                        inner()
                    }
                },
                modifier = Modifier.fillMaxWidth().then(across.modifier).onFocusChanged {
                    if (!it.isFocused) keep()
                }.testTag(SettingsTags.AUTHOR_NAME_INPUT).semantics { contentDescription = title },
            )
        }
    }
}

@Composable
private fun SwitchRow(title: Int, note: Int, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    val colors = FoldmarkTheme.colors
    val titleText = stringResource(title)
    val noteText = stringResource(note)
    val on = stringResource(R.string.settings_state_on)
    val off = stringResource(R.string.settings_state_off)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .semantics { stateDescription = if (checked) on else off }
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(titleText, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(noteText, color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp)
        }
        Spacer(Modifier.width(12.dp))
        // the row itself is the control (one touch target of the whole width); the switch only shows the state
        Switch(
            checked = checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = colors.accent, checkedThumbColor = colors.onAccent, uncheckedTrackColor = colors.field, uncheckedBorderColor = colors.outline, uncheckedThumbColor = colors.outline),
        )
    }
}

@Composable
private fun ActionRow(title: String, note: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(tag),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Text(note, color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

/** A title with its choices under it (a few chips that wrap). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceBlock(title: String, note: String?, choices: @Composable () -> Unit) {
    val colors = FoldmarkTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { heading() })
        if (note != null) Text(note, color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { choices() }
    }
}

/** One choice of a group: selected shows the accent; one that is unavailable is dimmed and says so to the screen reader (its reason is under the group). */
@Composable
private fun Choice(label: String, selected: Boolean, enabled: Boolean, tag: String, swatch: Color? = null, onSelect: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val shape = RoundedCornerShape(20.dp)
    val textColor = if (!enabled) colors.muted else if (selected) colors.accent else colors.text
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (selected) colors.soft else colors.field, shape)
            .border(width = if (selected) 2.dp else 1.dp, color = if (selected) colors.accent else colors.border, shape = shape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (swatch != null) {
            Box(Modifier.size(14.dp).background(swatch, CircleShape).border(1.dp, colors.outline, CircleShape))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, color = textColor, fontSize = 15.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

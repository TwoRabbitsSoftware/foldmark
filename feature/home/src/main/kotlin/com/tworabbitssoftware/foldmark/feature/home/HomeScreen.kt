// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.data.store.WorkState
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

/** Test tags of S-01 and SH-11. */
object HomeTags {
    const val SCREEN = "home"
    const val OPEN_FILE = "home-open-file"
    const val EMPTY = "home-empty"
    const val UNFINISHED_HEADER = "home-unfinished-header"
    const val UNFINISHED_CARD = "home-unfinished-card"
    const val OPEN_SETTINGS = "home-open-settings"
    const val SETTINGS = "home-settings"
    const val HELP = "home-help"
    const val TITLE = "home-title"
    const val SHEET = "home-sheet"
    const val SHEET_OPEN = "home-sheet-open"
    const val SHEET_FIND = "home-sheet-find"
    const val SHEET_SHARE = "home-sheet-share"
    const val SHEET_REMOVE = "home-sheet-remove"
    const val SHEET_REMOVE_REASON = "home-sheet-remove-reason"
    const val CONFIRM_REMOVE = "home-confirm-remove"
    const val CONFIRM_CANCEL = "home-confirm-cancel"
    const val FIND_REFUSED = "home-find-refused"
    const val FIND_REFUSED_OK = "home-find-refused-ok"
    const val SHARE_PROBLEM = "home-share-problem"
    const val SHARE_PROBLEM_OK = "home-share-problem-ok"
    const val SHEET_SAVE_COPY = "home-sheet-save-copy"
    const val COPY_RESULT = "home-copy-result"
    const val COPY_RESULT_OK = "home-copy-result-ok"
    fun warning(id: DocumentId) = "home-warning-${id.value}"
    fun warningOpen(id: DocumentId) = "home-warning-open-${id.value}"
    fun warningOk(id: DocumentId) = "home-warning-ok-${id.value}"
    fun row(id: DocumentId) = "home-row-${id.value}"
    fun more(id: DocumentId) = "home-more-${id.value}"
    fun marker(id: DocumentId) = "home-marker-${id.value}"

    /** The type badge of an entry that is not a PDF ("EPUB", "Office"; F-98). */
    fun badge(id: DocumentId) = "home-badge-${id.value}"
    fun subtitle(id: DocumentId) = "home-subtitle-${id.value}"
}

/**
 * S-01 Home (04-screens, F-03) with SH-11 (the file actions) and the question before an entry with unsaved changes goes.
 *
 * It decides nothing about the files: [state] says what each entry is, the callbacks do the work, and the rules of INV-1 (what may be removed, what may drop off
 * the list) are in `data/store`. The screen only *offers* what the rules allow: "Remove from list" is not offered for a pending save, and asks first for unsaved
 * changes. **Share** is not shown at all until WO-12 is merged (it is never a dead item): pass `onShare` then.
 *
 * @param thumbnail the first-page picture of a file, or null (a protected file, or one not drawn yet); asked off the main thread by the screen.
 * @param onOpenSettings / [onHelp] the links in the top bar; null hides them (their screens come with WO-13).
 * @param topInset how far down from the top of this screen the system's own bars reach (the status bar and the framework's title bar, which lie over the top of
 *   the window): the top bar starts below it. The app measures it (the screen cannot see the title bar). The other sides are looked at here: the screen is
 *   drawn edge to edge (04, "System bars and insets"), so everything the user taps or reads stays clear of the navigation bar (3-button or gesture), of the
 *   side bars in landscape and of display cutouts.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    state: HomeState,
    nowMillis: Long,
    thumbnail: suspend (DocumentId) -> ImageBitmap?,
    onOpenFile: () -> Unit,
    onOpen: (HomeItem) -> Unit,
    onFindFile: (HomeItem) -> Unit,
    onRemove: (HomeItem, confirmed: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onOpenSettings: (() -> Unit)? = null,
    onHelp: (() -> Unit)? = null,
    onShare: ((HomeItem) -> Unit)? = null,
    topInset: Dp = 0.dp,
    /** Save a copy of a recovered entry (SH-11): the app asks where and writes it. Null hides the action. */
    onSaveRecoveredCopy: ((HomeItem) -> Unit)? = null,
    /** The 30-day warning of a draft is on the screen now (F-72): its three days start from the first time. */
    onWarningShown: (HomeItem) -> Unit = {},
    /** "OK" on a warning. */
    onDismissWarning: (HomeItem) -> Unit = {},
) {
    val colors = FoldmarkTheme.colors
    var sheetFor by remember { mutableStateOf<DocumentId?>(null) }
    var confirmFor by remember { mutableStateOf<DocumentId?>(null) }
    val unfinishedOnly = !state.remember

    // A short window (a phone held sideways: under 480 dp high, 06's "compact height") has room for about one row under the bars, and a floating "Open file" over the bottom corner
    // covered that row's ⋮ (tk-35fd466e3ad3, found on pdf-phone-360). There "Open file" is a button of the top bar instead, and nothing floats over the list.
    val shortWindow = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() } < COMPACT_HEIGHT
    val openFileInBar = shortWindow && !state.isEmpty
    Box(modifier.fillMaxSize().background(colors.bg).testTag(HomeTags.SCREEN)) {
        Column(Modifier.fillMaxSize()) {
            TopBar(
                title = stringResource(if (unfinishedOnly) R.string.home_title_unfinished else R.string.home_title_recent),
                onOpenSettings = onOpenSettings,
                onHelp = onHelp,
                topInset = topInset,
                onOpenFile = if (openFileInBar) onOpenFile else null,
            )
            if (state.isEmpty) {
                EmptyHome(onOpenFile)
            } else {
                // clear of the side bars and cutouts in landscape, and the end of the list clear of the navigation bar and of the Open file button above it (when it floats there)
                val bottomInset = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
                LazyColumn(
                    Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                    contentPadding = PaddingValues(bottom = (if (openFileInBar) 16.dp else 96.dp) + bottomInset),
                ) {
                    if (unfinishedOnly) {
                        item {
                            Text(
                                stringResource(R.string.home_unfinished_header).uppercase(),
                                color = colors.muted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.8.sp,
                                modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp).testTag(HomeTags.UNFINISHED_HEADER).semantics { heading() },
                            )
                        }
                    }
                    items(state.warnings, key = { "warning-" + it.item.entry.id.value }) { warning ->
                        DraftWarningCard(warning, onOpen = { onOpen(warning.item) }, onOk = { onDismissWarning(warning.item) }, onShown = { onWarningShown(warning.item) })
                    }
                    items(state.items, key = { it.entry.id.value }) { item ->
                        // a recovered entry has no file to open: its row opens its actions (Save a copy, Remove)
                        HomeRow(item, nowMillis, thumbnail, onOpen = { if (item.recovered != null) sheetFor = item.entry.id else onOpen(item) }, onMore = { sheetFor = item.entry.id })
                    }
                    if (unfinishedOnly) {
                        item { UnrememberedCard(nothingWaiting = state.items.isEmpty(), onOpenSettings = onOpenSettings) }
                    }
                }
            }
        }
        if (!state.isEmpty && !openFileInBar) {
            ExtendedFloatingActionButton(
                onClick = onOpenFile,
                shape = RoundedCornerShape(20.dp),
                containerColor = colors.accent,
                contentColor = colors.onAccent,
                modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).padding(16.dp).heightIn(min = 60.dp).testTag(HomeTags.OPEN_FILE),
            ) {
                FolderIcon(colors.onAccent)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.home_open_file), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    val sheetItem = sheetFor?.let { id -> state.items.firstOrNull { it.entry.id == id } }
    if (sheetFor != null && sheetItem == null) sheetFor = null // the entry went away under the sheet
    if (sheetItem != null) {
        FileActionsSheet(
            item = sheetItem,
            thumbnail = thumbnail,
            onDismiss = { sheetFor = null },
            onOpen = { sheetFor = null; onOpen(sheetItem) },
            onFindFile = { sheetFor = null; onFindFile(sheetItem) },
            onRemove = {
                sheetFor = null
                if (sheetItem.removeAsksFirst) confirmFor = sheetItem.entry.id else onRemove(sheetItem, false)
            },
            onShare = onShare?.let { share -> { sheetFor = null; share(sheetItem) } },
            onSaveCopy = onSaveRecoveredCopy?.let { save -> { sheetFor = null; save(sheetItem) } },
        )
    }
    val confirmItem = confirmFor?.let { id -> state.items.firstOrNull { it.entry.id == id } }
    if (confirmFor != null && confirmItem == null) confirmFor = null
    if (confirmItem != null) {
        AlertDialog(
            onDismissRequest = { confirmFor = null },
            containerColor = colors.bar,
            title = {
                val recovered = confirmItem.recovered
                Text(
                    when {
                        recovered == null -> stringResource(R.string.remove_unsaved_title, confirmItem.entry.name)
                        // 04 SH-11: the title names the unsaved changes (the form for a document whose notes could all be read); the other form says what it could not read in its body
                        recovered.unsavedChanges > 0 && !recovered.unreadableNotes -> pluralStringResource(R.plurals.remove_recovered_title_changes, recovered.unsavedChanges, recovered.unsavedChanges)
                        else -> stringResource(R.string.remove_recovered_title)
                    },
                    color = colors.text,
                )
            },
            text = {
                val recovered = confirmItem.recovered
                val size = android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, recovered?.sizeBytes ?: 0L)
                // 04 SH-11: Foldmark's copy and its size; the question names the unsaved changes (cycle 42); and says so when the app could not read all of the document's notes
                val question = when {
                    recovered == null -> stringResource(R.string.remove_unsaved_body)
                    else -> stringResource(R.string.remove_recovered_body, size)
                }
                // when Foldmark could not read all of its notes (04 SH-11, cycle 46 and 47): the question says so and names the copy that was saved and read back
                val copy = recovered?.copyName?.let { "“$it”" } ?: stringResource(R.string.remove_recovered_the_copy)
                Text(
                    if (recovered?.unreadableNotes == true) stringResource(R.string.remove_recovered_unreadable_body, size, copy) else question,
                    color = colors.text,
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmFor = null; onRemove(confirmItem, true) }, modifier = Modifier.testTag(HomeTags.CONFIRM_REMOVE)) {
                    Text(stringResource(if (confirmItem.recovered != null) R.string.remove_recovered_yes else R.string.remove_unsaved_yes), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmFor = null }, modifier = Modifier.testTag(HomeTags.CONFIRM_CANCEL)) { Text(stringResource(R.string.cancel), color = colors.accent) }
            },
            modifier = Modifier.testTag("home-confirm"),
        )
    }
}

/** Under this window height (06's compact height) "Open file" is in the top bar, not floating over the list. */
private val COMPACT_HEIGHT = 480.dp

@Composable
private fun TopBar(title: String, onOpenSettings: (() -> Unit)?, onHelp: (() -> Unit)?, topInset: Dp, onOpenFile: (() -> Unit)? = null) {
    val colors = FoldmarkTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.bar)
            .padding(top = topInset)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // one line, cut with an ellipsis: in a window that is short AND narrow (a phone's half in split screen, about 360 x 380 dp) the title shares the row with "Open file", Settings and Help,
        // and wrapped to several lines (review NIT-2 of tk-35fd466e3ad3); the whole title is still what TalkBack reads
        Text(
            title, color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).testTag(HomeTags.TITLE).semantics { heading() },
        )
        if (onOpenFile != null) {
            // the short window's "Open file": the same action and name as the floating button, in the bar, first of its buttons
            Button(
                onClick = onOpenFile,
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                modifier = Modifier.padding(end = 8.dp).heightIn(min = 48.dp).testTag(HomeTags.OPEN_FILE),
            ) {
                FolderIcon(colors.onAccent)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.home_open_file), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (onOpenSettings != null) {
            TextButton(onClick = onOpenSettings, modifier = Modifier.heightIn(min = 48.dp).testTag(HomeTags.SETTINGS)) { Text(stringResource(R.string.home_settings), color = colors.text) }
        }
        if (onHelp != null) {
            TextButton(onClick = onHelp, modifier = Modifier.heightIn(min = 48.dp).testTag(HomeTags.HELP)) { Text(stringResource(R.string.home_help), color = colors.text) }
        }
    }
}

@Composable
private fun EmptyHome(onOpenFile: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Column(
        Modifier
            .fillMaxSize()
            .testTag(HomeTags.EMPTY)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 24.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(96.dp))
        Box(
            Modifier.size(width = 72.dp, height = 96.dp).clip(RoundedCornerShape(8.dp)).background(colors.page).border(BorderStroke(2.dp, colors.accent), RoundedCornerShape(8.dp)),
        ) { PagePlaceholder(colors.outline, Modifier.fillMaxSize()) }
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.home_empty_title), color = colors.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.home_empty_body), color = colors.muted, fontSize = 16.sp, lineHeight = 24.sp)
        Spacer(Modifier.height(32.dp))
        Button(
            onClick = onOpenFile,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(HomeTags.OPEN_FILE),
        ) {
            FolderIcon(colors.onAccent, size = 20.dp)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.home_open_file), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.home_empty_note), color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp)
        Spacer(Modifier.height(24.dp))
    }
}

/** The short card under "Unfinished work": recent files aren't remembered, with Open Settings (only when Settings can be opened). */
@Composable
private fun UnrememberedCard(nothingWaiting: Boolean, onOpenSettings: (() -> Unit)?) {
    val colors = FoldmarkTheme.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.bar,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier.fillMaxWidth().padding(16.dp).testTag(HomeTags.UNFINISHED_CARD),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.home_unremembered_title), color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(if (nothingWaiting) R.string.home_unremembered_nothing else R.string.home_unremembered_body),
                color = colors.muted,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
            if (onOpenSettings != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onOpenSettings, modifier = Modifier.heightIn(min = 48.dp).testTag(HomeTags.OPEN_SETTINGS)) {
                        Text(stringResource(R.string.home_open_settings), color = colors.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/**
 * The badge's words of a file that is not a PDF (F-98): the two that are words, not the name of a format, come from the string resources so they can be translated ("Image", "Office"); the others are the formats' own
 * short names ("EPUB", "DOCX"), the same in every language. Null for a PDF.
 */
@Composable
private fun badgeText(format: com.tworabbitssoftware.foldmark.core.model.DocumentFormat): String? = when (format) {
    com.tworabbitssoftware.foldmark.core.model.DocumentFormat.Image -> stringResource(R.string.home_type_image)
    com.tworabbitssoftware.foldmark.core.model.DocumentFormat.Office -> stringResource(R.string.home_type_office)
    else -> format.badge
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeRow(item: HomeItem, nowMillis: Long, thumbnail: suspend (DocumentId) -> ImageBitmap?, onOpen: () -> Unit, onMore: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val entry = item.entry
    val subtitle = subtitleOf(item, nowMillis)
    val markerText = markerText(item)
    val moreDescription = stringResource(R.string.home_more, entry.name)
    val badge = badgeText(entry.format)
    val description = listOfNotNull(entry.name, badge, subtitle, markerText).joinToString(", ")
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
        Row(
            Modifier
                .weight(1f)
                .combinedClickable(role = Role.Button, onClick = onOpen, onLongClickLabel = moreDescription, onLongClick = onMore)
                .padding(vertical = 6.dp)
                .semantics(mergeDescendants = true) { contentDescription = description }
                .testTag(HomeTags.row(entry.id)),
        ) {
            Thumb(item, thumbnail)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    entry.name,
                    color = if (item.available) colors.text else colors.muted,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                // the badge on a line of its own (beside the subtitle it squeezed the subtitle to a sliver at 200% text: the accessibility audit's first run)
                if (badge != null) {
                    Spacer(Modifier.height(2.dp))
                    TypeBadge(badge, Modifier.testTag(HomeTags.badge(entry.id)))
                    Spacer(Modifier.height(2.dp))
                }
                Text(subtitle, color = colors.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag(HomeTags.subtitle(entry.id)))
                if (markerText != null) {
                    Spacer(Modifier.height(6.dp))
                    MarkerTag(item.marker, markerText, textTag = HomeTags.marker(entry.id))
                }
            }
        }
        Box(
            Modifier
                .size(48.dp)
                .clickable(role = Role.Button, onClick = onMore)
                .semantics { contentDescription = moreDescription }
                .testTag(HomeTags.more(entry.id)),
            contentAlignment = Alignment.Center,
        ) {
            MoreIcon(colors.text)
        }
    }
}

@Composable
private fun subtitleOf(item: HomeItem, nowMillis: Long): String {
    val entry = item.entry
    // the templates are read as resources (configuration-aware) and filled in below
    val notAvailable = stringResource(R.string.home_not_available_line)
    val todayTemplate = stringResource(R.string.home_today)
    val progressTemplate = stringResource(R.string.home_progress)
    val yesterdayWord = stringResource(R.string.home_yesterday)
    val protectedText = stringResource(R.string.home_protected)
    val anotherApp = stringResource(R.string.home_opened_from_another_app)
    if (!item.available) return notAvailable
    val words = HomeFormat.Words(
        yesterday = yesterdayWord,
        today = { time -> String.format(todayTemplate, time) },
        progress = { page, of -> String.format(progressTemplate, page, of) },
    )
    val source = entry.source ?: anotherApp
    // an entry put back by the recovery has no time of its own when its copy has none: then no time is shown rather than "1 January 1970"
    val opened = if (entry.lastOpenedMillis > 0) HomeFormat.lastOpened(entry.lastOpenedMillis, nowMillis, words = words) else null
    // F-04: a protected file shows no page progress (its page count is not read from it); the row says "protected" instead
    val progress = if (entry.passwordProtected) null else HomeFormat.progress(entry.page, entry.pageCount, words = words)
    val protectedWord = if (entry.passwordProtected) protectedText else null
    // after the source the day reads in the middle of a line: "Downloads · today, 21:12 · page 4 of 12"
    return listOfNotNull(source, opened?.replaceFirstChar { it.lowercase() }, progress, protectedWord).joinToString(" · ")
}

@Composable
private fun markerText(item: HomeItem): String? = when (item.marker) {
    HomeMarker.None -> null
    HomeMarker.UnsavedChangesOld -> pluralStringResource(R.plurals.marker_unsaved_old, item.draftDays, item.draftDays)
    HomeMarker.Recovered -> stringResource(R.string.marker_recovered)
    HomeMarker.RecoveredWithChanges -> stringResource(R.string.marker_recovered_changes)
    HomeMarker.PasswordNeeded -> stringResource(R.string.marker_password_needed)
    HomeMarker.CouldntOpenLastTime -> stringResource(R.string.marker_couldnt_open)
    HomeMarker.UnsavedChanges -> stringResource(R.string.marker_unsaved)
    HomeMarker.SaveDidNotFinish -> stringResource(R.string.marker_save_did_not_finish)
    HomeMarker.NotAvailable -> stringResource(R.string.marker_not_available)
}

/** The type of a file that is not a PDF, as a small neutral pill (S-01, F-98): "EPUB", "DOCX", "TXT", "Image", "Office". It says what the file is, not what is wrong with it. */
@Composable
private fun TypeBadge(text: String, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    Text(
        text,
        color = colors.muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(50)).background(colors.field).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** A marker as a small pill: accent for unsaved changes, warning for a save that did not finish or an open that failed, neutral for the rest. */
@Composable
private fun MarkerTag(marker: HomeMarker, text: String, modifier: Modifier = Modifier, textTag: String? = null) {
    val colors = FoldmarkTheme.colors
    val (bg, fg) = when (marker) {
        HomeMarker.UnsavedChanges, HomeMarker.RecoveredWithChanges -> colors.soft to colors.accent
        HomeMarker.UnsavedChangesOld, HomeMarker.SaveDidNotFinish, HomeMarker.CouldntOpenLastTime -> colors.warnBg to colors.warnText
        else -> colors.field to colors.muted
    }
    Row(
        modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (marker) {
            HomeMarker.UnsavedChanges, HomeMarker.UnsavedChangesOld, HomeMarker.RecoveredWithChanges -> Box(Modifier.size(8.dp).clip(CircleShape).background(fg))
            HomeMarker.CouldntOpenLastTime -> WarnIcon(fg, size = 14.dp)
            HomeMarker.PasswordNeeded -> LockIcon(fg, size = 14.dp)
            else -> Unit
        }
        if (marker == HomeMarker.UnsavedChanges || marker == HomeMarker.UnsavedChangesOld || marker == HomeMarker.RecoveredWithChanges || marker == HomeMarker.CouldntOpenLastTime || marker == HomeMarker.PasswordNeeded) Spacer(Modifier.width(6.dp))
        Text(text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = if (textTag != null) Modifier.testTag(textTag) else Modifier)
    }
}

/** The 44 x 60 first-page picture; a lock for a protected file (no picture); a faded page when the file cannot be reached. */
@Composable
private fun Thumb(item: HomeItem, thumbnail: suspend (DocumentId) -> ImageBitmap?, size: Pair<Int, Int> = 44 to 60) {
    val colors = FoldmarkTheme.colors
    val entry = item.entry
    val picture by produceState<ImageBitmap?>(null, entry.id, entry.passwordProtected) {
        value = if (entry.passwordProtected) null else thumbnail(entry.id)
    }
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.size(width = size.first.dp, height = size.second.dp).clip(shape).background(if (entry.passwordProtected) colors.field else colors.page).border(BorderStroke(1.dp, colors.border), shape),
        contentAlignment = Alignment.Center,
    ) {
        val image = picture
        when {
            entry.passwordProtected -> LockIcon(colors.muted, size = 20.dp)
            image != null -> Image(image, contentDescription = stringResource(R.string.home_thumbnail, entry.name), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else -> PagePlaceholder(if (item.available) colors.muted else colors.border, Modifier.fillMaxSize())
        }
    }
}

/** SH-11 File actions. Open; Find file for an entry that is not available; Remove from list unless a save is pending (then: the reason). Share only when [onShare] is given. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileActionsSheet(
    item: HomeItem,
    thumbnail: suspend (DocumentId) -> ImageBitmap?,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onFindFile: () -> Unit,
    onRemove: () -> Unit,
    onShare: (() -> Unit)?,
    onSaveCopy: (() -> Unit)?,
) {
    val colors = FoldmarkTheme.colors
    val entry = item.entry
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = colors.bar, modifier = Modifier.testTag(HomeTags.SHEET)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Thumb(item, thumbnail)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(entry.name, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                    val source = entry.source ?: stringResource(R.string.home_opened_from_another_app)
                    val pages = if (entry.pageCount > 0 && !entry.passwordProtected) pluralStringResource(R.plurals.sheet_pages, entry.pageCount, entry.pageCount) else null
                    Text(listOfNotNull(source, pages).joinToString(" · "), color = colors.muted, fontSize = 14.sp)
                    markerText(item)?.let { MarkerTag(item.marker, it, Modifier.padding(top = 6.dp)) }
                }
            }
            val recovered = item.recovered
            if (recovered != null) {
                InfoBox(if (recovered.unsavedChanges > 0) pluralStringResource(R.plurals.sheet_recovered_changes_info, recovered.unsavedChanges, recovered.unsavedChanges) else stringResource(R.string.sheet_recovered_info))
            } else {
                when (item.work) {
                    WorkState.Pending -> InfoBox(stringResource(R.string.sheet_pending_info))
                    WorkState.Unsaved -> InfoBox(stringResource(R.string.sheet_unsaved_info))
                    WorkState.Clean -> Unit
                }
            }
            Spacer(Modifier.height(8.dp))
            if (item.offersFindFile) {
                ActionRow(stringResource(R.string.sheet_find_file), stringResource(R.string.sheet_find_file_detail), HomeTags.SHEET_FIND, onFindFile) { FindIcon(colors.text) }
            }
            if (recovered != null) {
                // a recovered entry has no file of its own to open: it is saved as a copy, or removed (after asking)
                if (onSaveCopy != null) ActionRow(stringResource(R.string.sheet_save_copy), stringResource(R.string.sheet_save_copy_detail), HomeTags.SHEET_SAVE_COPY, onSaveCopy) { DocIcon(colors.text) }
            } else if (item.available || item.work == WorkState.Pending) {
                // a pending save whose file is gone still opens: D-17's "Not available" form. An unsaved entry whose file is gone does not offer Open: its way back
                // is Find file, which keeps its edits (an open here would show the draft with no file behind it)
                ActionRow(stringResource(R.string.sheet_open), null, HomeTags.SHEET_OPEN, onOpen) { DocIcon(colors.text) }
            }
            // Share shows only when the app passes onShare: never a dead item. A pending save is never shared from its place (F-73, INV-1): the row says "Share the
            // old version" and the app sends the backup's copy, or says why it cannot (also when the file itself is gone: the backup is still there).
            if (recovered == null) onShare?.let { share ->
                if (item.work == WorkState.Pending) {
                    ActionRow(stringResource(R.string.sheet_share_old_version), stringResource(R.string.sheet_share_old_version_detail), HomeTags.SHEET_SHARE, share) { DocIcon(colors.text) }
                } else if (item.available) {
                    ActionRow(stringResource(R.string.sheet_share), stringResource(R.string.sheet_share_detail), HomeTags.SHEET_SHARE, share) { DocIcon(colors.text) }
                }
            }
            if (recovered != null && !recovered.canRemove) {
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics { disabled() }.testTag(HomeTags.SHEET_REMOVE_REASON), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(colors.field), contentAlignment = Alignment.Center) { CloseIcon(colors.outline) }
                    Spacer(Modifier.width(14.dp))
                    Text(stringResource(R.string.sheet_remove_recovered_reason), color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp)
                }
            } else if (item.removeNotOffered) {
                // INV-1: not offered, with the reason
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics { disabled() }.testTag(HomeTags.SHEET_REMOVE_REASON), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(colors.field), contentAlignment = Alignment.Center) { CloseIcon(colors.outline) }
                    Spacer(Modifier.width(14.dp))
                    Text(stringResource(R.string.sheet_remove_pending_reason), color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp)
                }
            } else {
                if (recovered != null) {
                    ActionRow(stringResource(R.string.sheet_remove_recovered), stringResource(R.string.sheet_remove_recovered_detail), HomeTags.SHEET_REMOVE, onRemove) { CloseIcon(colors.text) }
                } else {
                    val detail = stringResource(if (item.removeAsksFirst) R.string.sheet_remove_unsaved_detail else R.string.sheet_remove_clean_detail)
                    ActionRow(stringResource(R.string.sheet_remove), detail, HomeTags.SHEET_REMOVE, onRemove) { CloseIcon(colors.text) }
                }
            }
        }
    }
}

/**
 * The 30-day warning (F-72) in the design's wording, with Open it and OK. Showing it is what starts the draft's three days ([onShown], when it comes on the screen: the app keeps
 * the FIRST time).
 */
@Composable
private fun DraftWarningCard(warning: DraftWarning, onOpen: () -> Unit, onOk: () -> Unit, onShown: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val id = warning.item.entry.id
    androidx.compose.runtime.LaunchedEffect(id) { onShown() }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.warnBg,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp).testTag(HomeTags.warning(id)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.draft_warning_title), color = colors.warnText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(4.dp))
            Text(
                pluralStringResource(R.plurals.draft_warning_body, warning.daysOld, warning.item.entry.name, warning.daysOld),
                color = colors.text,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onOk, modifier = Modifier.heightIn(min = 48.dp).testTag(HomeTags.warningOk(id))) { Text(stringResource(R.string.draft_warning_ok), color = colors.text) }
                TextButton(onClick = onOpen, modifier = Modifier.heightIn(min = 48.dp).testTag(HomeTags.warningOpen(id))) {
                    Text(stringResource(R.string.draft_warning_open), color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun InfoBox(text: String) {
    val colors = FoldmarkTheme.colors
    Text(
        text,
        color = colors.muted,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(12.dp)).background(colors.field).padding(12.dp),
    )
}

@Composable
private fun ActionRow(title: String, detail: String?, tag: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    val colors = FoldmarkTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp).wrapContentHeight().testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(colors.field), contentAlignment = Alignment.Center) { icon() }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (detail != null) Text(detail, color = colors.muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

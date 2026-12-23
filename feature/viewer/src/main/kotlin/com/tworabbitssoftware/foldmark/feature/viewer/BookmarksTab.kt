// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.core.model.Bookmark
import com.tworabbitssoftware.foldmark.core.model.BookmarkStore
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.HeldKeyboard
import com.tworabbitssoftware.foldmark.ui.design.rememberFieldValue
import com.tworabbitssoftware.foldmark.ui.design.rememberKeyboardAcrossTurns

/** The two tabs of the navigation panel (SH-01, F-21). */
enum class ContentsTab { Contents, Bookmarks }

/**
 * The tab the panel opens on: the one last used **while the app runs** (not stored: after a restart it is Contents, F-21). One for the whole app, as the panel is the same in every window.
 */
object ContentsTabMemory {
    var last: ContentsTab by mutableStateOf(ContentsTab.Contents)

    /** Back to the first-time state (a restart of the app; tests). */
    fun reset() {
        last = ContentsTab.Contents
    }
}

/**
 * The Bookmarks tab of the navigation panel (SH-01, F-21): the button that bookmarks the page shown, then the list in page order. A tap on a row jumps like a Contents entry; each row has More options (Rename, Remove)
 * and the same two as accessibility actions; Delete on a focused row removes it. [currentPage] is the page the page indicator shows (zero-based), [pageCount] the file's pages now.
 */
@Composable
internal fun BookmarksTab(controller: BookmarkController, pageCount: Int, currentPage: Int, onPick: (JumpTarget) -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    // read again each time the tab is shown: another window may have changed this file's list
    LaunchedEffect(controller) { controller.load() }
    val list = controller.list
    val shown = currentPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    // which bookmark is being renamed (its page) is kept across a turn or a fold, as the typed text is (D-19; 06: an open sheet keeps its text); the sheet waits for the list to be read again
    var renamingPage by rememberSaveable { mutableStateOf<Int?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    // a change that failed or was refused while the tab is open is told here too (not a stale one from before the tab was opened)
    val noteWhenOpened = remember { controller.note?.serial }
    val failedNote = controller.note?.takeIf { it.visible && it.serial != noteWhenOpened }?.let { bookmarkNoteText(it) }
    Column(modifier) {
        if (list.unreadable) {
            Text(
                stringResource(R.string.bookmarks_unreadable), color = colors.muted, fontSize = 14.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp).testTag(BookmarkTags.UNREADABLE).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (list.bookmarks.any { it.pageCountThen > 0 && it.pageCountThen != pageCount }) {
            Text(
                stringResource(R.string.bookmarks_changed), color = colors.muted, fontSize = 14.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp).testTag(BookmarkTags.CHANGED),
            )
        }
        AddButton(controller, shown, pageCount)
        (notice ?: failedNote)?.let {
            Text(
                it, color = colors.text, fontSize = 14.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp).testTag(BookmarkTags.NOTICE).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (list.bookmarks.isEmpty()) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp).testTag(BookmarkTags.EMPTY).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(stringResource(R.string.bookmarks_empty), color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.bookmarks_empty_hint), color = colors.muted, fontSize = 16.sp)
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag(BookmarkTags.LIST), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                items(list.bookmarks, key = { it.page }) { bookmark ->
                    val gone = bookmark.page >= pageCount
                    val whyGone = stringResource(R.string.bookmark_gone_why, bookmark.page + 1)
                    BookmarkRow(
                        bookmark, isCurrent = bookmark.page == shown && !gone, gone = gone,
                        onPick = { if (gone) notice = whyGone else onPick(JumpTarget.Number(bookmark.page)) },
                        onRename = { renamingPage = bookmark.page },
                        onRemove = { controller.remove(bookmark.page) },
                    )
                }
            }
        }
    }
    val target = renamingPage?.let { page -> list.bookmarks.firstOrNull { it.page == page } }
    if (renamingPage != null && target == null && controller.loaded) {
        // the row is gone (removed in another window): the sheet names nothing
        LaunchedEffect(renamingPage) { renamingPage = null }
    }
    target?.let {
        RenameBookmarkSheet(
            initial = it.name.orEmpty(), page = it.page,
            onSave = { name ->
                controller.rename(it.page, name)
                renamingPage = null
            },
            onCancel = { renamingPage = null },
        )
    }
}

/** The button at the top of the tab: "Bookmark page 30"; on a bookmarked page it is unavailable and reads "Page 30 is bookmarked"; at the limit it is unavailable with the reason. */
@Composable
private fun AddButton(controller: BookmarkController, shown: Int, pageCount: Int) {
    val colors = FoldmarkTheme.colors
    val bookmarked = controller.at(shown) != null
    val full = controller.isFullFor(shown)
    val label = stringResource(if (bookmarked) R.string.bookmarks_is_bookmarked else R.string.bookmarks_add, shown + 1)
    val reason = if (full) stringResource(R.string.bookmark_full, BookmarkStore.MAX_PER_FILE) else null
    val enabled = !bookmarked && !full
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Button(
            onClick = { controller.add(shown, pageCount) },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(BookmarkTags.ADD).semantics { contentDescription = if (reason != null) "$label. $reason" else label },
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.accent, contentColor = colors.onAccent,
                disabledContainerColor = colors.soft, disabledContentColor = colors.muted,
            ),
        ) { Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        if (reason != null) Text(reason, color = colors.muted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp).testTag(BookmarkTags.ADD_REASON))
    }
}

/**
 * One bookmark: its name, or "Page 30"; a named one has "Page 30" under it; the shown page's row is marked as Contents marks its entry. A bookmark past the file's last page reads "Page 40 · not in this file now"
 * and cannot be jumped to (a tap says why); it can still be renamed and removed.
 */
@Composable
private fun BookmarkRow(bookmark: Bookmark, isCurrent: Boolean, gone: Boolean, onPick: () -> Unit, onRename: () -> Unit, onRemove: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val number = bookmark.page + 1
    val pageWords = stringResource(R.string.bookmark_page, number)
    val title = bookmark.name ?: pageWords
    val second = when {
        gone -> stringResource(R.string.bookmark_gone, number)
        bookmark.name != null -> pageWords
        else -> null
    }
    val spokenBase = if (bookmark.name != null) stringResource(R.string.bookmark_spoken_named, bookmark.name!!, number) else stringResource(R.string.bookmark_spoken, number)
    val spoken = spokenBase +
        (if (gone) ", " + stringResource(R.string.bookmark_gone_spoken) else "") +
        (if (isCurrent) ", " + stringResource(R.string.bookmark_current_spoken) else "")
    val moreLabel = stringResource(R.string.bookmark_more, title)
    val renameLabel = stringResource(R.string.bookmark_rename)
    val removeLabel = stringResource(R.string.bookmark_remove)
    val here = stringResource(R.string.contents_you_are_here)
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isCurrent) colors.soft else Color.Transparent)
            // Delete removes the focused bookmark (07 Input); the key reaches here from the row's own focus
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Delete) {
                    onRemove()
                    true
                } else false
            }
            .clickable(role = Role.Button, onClick = onPick)
            .semantics(mergeDescendants = false) {
                contentDescription = spoken
                selected = isCurrent
                if (gone) disabled()
                customActions = listOf(
                    CustomAccessibilityAction(renameLabel) { onRename(); true },
                    CustomAccessibilityAction(removeLabel) { onRemove(); true },
                )
            }
            .testTag(BookmarkTags.row(bookmark.page)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(start = 16.dp, top = 8.dp, bottom = 8.dp).clearAndSetSemantics { }) {
            Text(title, color = if (gone) colors.muted else colors.text, fontSize = 16.sp, fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal)
            if (second != null) Text(second, color = colors.muted, fontSize = 14.sp)
        }
        if (isCurrent) {
            Text(
                here, color = colors.onAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .background(colors.accent, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag(BookmarkTags.HERE)
                    .clearAndSetSemantics { },
            )
        }
        Box {
            Box(
                Modifier
                    .size(48.dp)
                    .clickable(role = Role.Button) { menuOpen = true }
                    .semantics { contentDescription = moreLabel }
                    .testTag(BookmarkTags.more(bookmark.page)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(20.dp)) {
                    val r = size.minDimension / 12f
                    for (i in 0..2) drawCircle(colors.text, r, androidx.compose.ui.geometry.Offset(size.width / 2f, size.height * (0.2f + 0.3f * i)))
                }
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(renameLabel, fontSize = 16.sp) },
                    onClick = { menuOpen = false; onRename() },
                    modifier = Modifier.testTag(BookmarkTags.MENU_RENAME),
                )
                DropdownMenuItem(
                    text = { Text(removeLabel, fontSize = 16.sp) },
                    onClick = { menuOpen = false; onRemove() },
                    modifier = Modifier.testTag(BookmarkTags.MENU_REMOVE),
                )
            }
        }
    }
}

/**
 * D-19 "Name this bookmark": one text field with the current name, at most [BookmarkStore.MAX_NAME] characters with a counter; an empty name removes the name; Save and Cancel (Back and a tap outside are Cancel).
 * It scrolls above the keyboard, so Save stays in reach at a large text size.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RenameBookmarkSheet(initial: String, page: Int, onSave: (String) -> Unit, onCancel: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val title = stringResource(R.string.bookmark_name_title)
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var text by rememberSaveable(page) { mutableStateOf(initial) }
    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = state,
        containerColor = colors.bar,
        contentColor = colors.text,
        dragHandle = { BottomSheetDefaults.DragHandle(width = 48.dp) },
        // as Save a copy's sheet: only the status bar is kept clear of at the top; the content keeps clear of the navigation bar and the keyboard
        contentWindowInsets = { WindowInsets.statusBars },
        modifier = Modifier.testTag(BookmarkTags.SHEET).semantics { paneTitle = title },
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            val label = stringResource(R.string.bookmark_name_label)
            val across = rememberKeyboardAcrossTurns()
            val (value, onValue) = rememberFieldValue(text)
            HeldKeyboard(across) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { changed: TextFieldValue ->
                        // the 81st character cannot be typed; a longer paste is cut at the limit
                        val kept = if (changed.text.length > BookmarkStore.MAX_NAME) BookmarkStore.cutToMaxName(changed.text).let { cut -> changed.copy(text = cut, selection = TextRange(cut.length)) } else changed
                        onValue(kept)
                        text = kept.text
                    },
                    label = { Text(label) },
                    supportingText = {
                        Text(
                            stringResource(R.string.bookmark_name_counter, text.length, BookmarkStore.MAX_NAME),
                            modifier = Modifier.testTag(BookmarkTags.NAME_COUNTER),
                        )
                    },
                    minLines = 1,
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onSave(text) }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.field, unfocusedContainerColor = colors.field,
                        focusedBorderColor = colors.accent, unfocusedBorderColor = colors.outline,
                        focusedTextColor = colors.text, unfocusedTextColor = colors.text,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().then(across.modifier).testTag(BookmarkTags.NAME_FIELD).semantics { contentDescription = label },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp).testTag(BookmarkTags.CANCEL)) {
                    Text(stringResource(R.string.bookmark_cancel), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = { onSave(text) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag(BookmarkTags.SAVE),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                ) { Text(stringResource(R.string.bookmark_save), fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

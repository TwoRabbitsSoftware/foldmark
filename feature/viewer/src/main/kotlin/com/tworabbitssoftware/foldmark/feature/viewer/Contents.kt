// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.engine.api.OutlineEntry
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.clearOfSystemBars
import kotlinx.coroutines.CancellationException

/** Test tags of SH-01 (Contents). */
object ContentsTags {
    const val SHEET = "contents-sheet"
    const val PANEL = "contents-panel"
    const val BUTTON = "contents-button"
    const val CLOSE = "contents-close"
    const val EMPTY = "contents-empty"
    const val CUT_SHORT = "contents-cut-short"
    const val LOADING = "contents-loading"
    const val LIST = "contents-list"
    const val YOU_ARE_HERE = "contents-you-are-here"
    fun entry(path: String) = "contents-entry-$path"
    fun toggle(path: String) = "contents-toggle-$path"
}

/** A window this wide and this high (dp) gets Contents as a side panel; anything under either is a sheet (06: the compact-height rule, and Compact width). */
object ContentsLayout {
    const val SIDE_PANEL_MIN_WIDTH_DP = 600
    const val SIDE_PANEL_MIN_HEIGHT_DP = 480

    fun isSidePanel(widthDp: Int, heightDp: Int): Boolean = WindowClasses.of(widthDp.toFloat(), heightDp.toFloat()).sidePanel
}

/** True when this window gets Contents as a side panel ([WindowClass.sidePanel] for the window the screen is in). */
@Composable
fun rememberSidePanel(): Boolean = rememberWindowClass().sidePanel

/** One visible row of the contents list. [path] names the entry by the indices from the top ("0", "2/1"), so a collapsed set survives the list being rebuilt. */
class ContentsRow(val path: String, val depth: Int, val entry: OutlineEntry, val hasChildren: Boolean, val expanded: Boolean)

/** The logic of the contents list, with no screen in it, so it is tested alone. */
object ContentsLogic {
    /** The rows to draw: every entry whose parents are all expanded. [collapsed] holds the paths of the entries the reader folded. */
    fun rows(tree: List<OutlineEntry>?, collapsed: Set<String>): List<ContentsRow> {
        val out = ArrayList<ContentsRow>()
        fun walk(entries: List<OutlineEntry>, depth: Int, prefix: String) {
            entries.forEachIndexed { i, e ->
                val path = if (prefix.isEmpty()) "$i" else "$prefix/$i"
                val open = path !in collapsed
                out += ContentsRow(path, depth, e, e.children.isNotEmpty(), open)
                if (e.children.isNotEmpty() && open) walk(e.children, depth + 1, path)
            }
        }
        walk(tree ?: emptyList(), 0, "")
        return out
    }

    /**
     * The path of the entry the reader is in ("You are here"): the last entry, in reading order, whose page is at or before [page] (0-based). Entries that go nowhere are
     * skipped. Null when the reader is above the first entry or no entry has a page.
     */
    fun currentPath(tree: List<OutlineEntry>?, page: Int): String? {
        var best: String? = null
        var bestPage = -1
        fun walk(entries: List<OutlineEntry>, prefix: String) {
            entries.forEachIndexed { i, e ->
                val path = if (prefix.isEmpty()) "$i" else "$prefix/$i"
                val p = e.page
                if (p != null && p <= page && p >= bestPage) {
                    best = path
                    bestPage = p
                }
                walk(e.children, path)
            }
        }
        walk(tree ?: emptyList(), "")
        return best
    }

    /** The page of the entry at [path] (the indices from the top, as [ContentsRow.path] names them), or null when there is no such entry or it goes nowhere. */
    fun pageOfPath(tree: List<OutlineEntry>?, path: String): Int? {
        var level = tree ?: return null
        var entry: OutlineEntry? = null
        for (part in path.split('/')) {
            entry = level.getOrNull(part.toIntOrNull() ?: return null) ?: return null
            level = entry.children
        }
        return entry?.page
    }

    /** The paths of the ancestors of [path] ("2/1/0" has "2" and "2/1"), which must be open for the entry to show. */
    fun ancestors(path: String): List<String> {
        val parts = path.split('/')
        return (1 until parts.size).map { parts.take(it).joinToString("/") }
    }
}

/**
 * The Contents button of the top bar (SH-01): a list icon, 48 dp, that opens the sheet (Compact) or the side panel (Medium, Expanded) and closes it again. While
 * Contents is [open] the button is marked selected, so a screen reader says so.
 */
@Composable
fun ContentsButton(open: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, withBookmarks: Boolean = false) {
    val colors = FoldmarkTheme.colors
    // F-21: a document that has bookmarks opens the panel on Contents or Bookmarks, and the button says so
    val label = stringResource(if (withBookmarks) R.string.contents_and_bookmarks_button else R.string.contents_button)
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (open) colors.soft else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                selected = open
            }
            .testTag(ContentsTags.BUTTON),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp)) {
            val w = size.width
            val h = size.height
            val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            for (i in 0..2) {
                val y = h * (0.25f + 0.25f * i)
                drawCircle(colors.text, radius = 1.6.dp.toPx(), center = androidx.compose.ui.geometry.Offset(w * 0.14f, y))
                drawLine(colors.text, androidx.compose.ui.geometry.Offset(w * 0.34f, y), androidx.compose.ui.geometry.Offset(w * 0.92f, y), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
        }
    }
}

/** The contents of [session], read once when this is first shown: null while it loads, empty when the document has none. */
@Composable
private fun rememberOutline(session: DocumentSession): OutlineLoad? {
    // a flowing document's entries stand at other pages after a re-layout: the list is read again for the new layout (the side panel stays open through it)
    val layout by session.currentLayout.collectAsStateWithLifecycle()
    val loaded by produceState<OutlineLoad?>(initialValue = null, session, layout) {
        value = try {
            session.outline().let { OutlineLoad(it.entries, it.truncated) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            OutlineLoad(emptyList()) // a document whose outline cannot be read has none: the panel says so
        }
    }
    return loaded
}

/** The outline, once read (so a null [OutlineLoad] means "still loading"); [truncated] when the list was cut short (a byte budget in the engine's reply). */
class OutlineLoad(val entries: List<OutlineEntry>, val truncated: Boolean = false)

/**
 * SH-01 Contents on a Compact window: a sheet over the page. A tap on an entry jumps and closes the sheet; the jump is one the jump-back control can undo.
 * [currentPage] is the page the reader is on (0-based).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContentsSheet(
    session: DocumentSession, state: ViewerState, currentPage: Int, onJump: (JumpTarget) -> Unit, onDismiss: () -> Unit,
    bookmarks: BookmarkController? = null, pageCount: Int = 0,
) {
    val colors = FoldmarkTheme.colors
    val title = stringResource(if (bookmarks != null) R.string.contents_and_bookmarks_title else R.string.contents_title)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.bar,
        contentColor = colors.text,
        // the drag handle is 48 dp wide (Material's own is 32 dp, a touch target the Accessibility Test Framework refuses: WO-24, F-86)
        dragHandle = { BottomSheetDefaults.DragHandle(width = 48.dp) },
        modifier = Modifier.testTag(ContentsTags.SHEET).semantics { paneTitle = title },
    ) {
        ContentsBody(session, state, currentPage, onPick = { target ->
            onJump(target)
            onDismiss()
        }, onClose = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp), bookmarks = bookmarks, pageCount = pageCount)
    }
}

/** SH-01 Contents on a Medium or Expanded window: a panel beside the page that stays open after a jump (06). */
@Composable
internal fun ContentsSidePanel(
    session: DocumentSession, state: ViewerState, currentPage: Int, onJump: (JumpTarget) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier,
    bookmarks: BookmarkController? = null, pageCount: Int = 0,
) {
    val colors = FoldmarkTheme.colors
    val title = stringResource(if (bookmarks != null) R.string.contents_and_bookmarks_title else R.string.contents_title)
    Box(
        modifier
            .width(SIDE_PANEL_WIDTH)
            .fillMaxHeight()
            .background(colors.bar)
            .clearOfSystemBars(WindowInsetsSides.Start)
            .testTag(ContentsTags.PANEL)
            .semantics { paneTitle = title },
    ) {
        ContentsBody(session, state, currentPage, onPick = onJump, onClose = onClose, modifier = Modifier.fillMaxHeight().fillMaxWidth(), bookmarks = bookmarks, pageCount = pageCount)
        // the panel's own edge, so the page beside it reads as a page
        Box(Modifier.align(Alignment.CenterEnd).width(1.dp).fillMaxHeight().background(colors.border))
    }
}

private val SIDE_PANEL_WIDTH = 320.dp

@Composable
private fun ContentsBody(
    session: DocumentSession, state: ViewerState, currentPage: Int, onPick: (JumpTarget) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier,
    bookmarks: BookmarkController? = null, pageCount: Int = 0,
) {
    val colors = FoldmarkTheme.colors
    val load = rememberOutline(session)
    val closeLabel = stringResource(R.string.contents_close)
    // F-21: two tabs for a document that has bookmarks (not a flowing file); the one last used while the app runs is shown, Contents the first time
    val tab = if (bookmarks != null) ContentsTabMemory.last else ContentsTab.Contents
    Column(modifier.navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f, fill = false).padding(top = 8.dp)) {
                Text(
                    stringResource(if (tab == ContentsTab.Bookmarks) R.string.bookmarks_title else R.string.contents_title),
                    color = colors.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() },
                )
                Text(stringResource(if (tab == ContentsTab.Bookmarks) R.string.bookmarks_subtitle else R.string.contents_subtitle), color = colors.muted, fontSize = 14.sp)
            }
            Box(
                Modifier
                    .minimumInteractiveComponentSize()
                    .clickable(role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = closeLabel }
                    .testTag(ContentsTags.CLOSE),
                contentAlignment = Alignment.Center,
            ) { Canvas(Modifier.size(20.dp)) { cross(colors.text) } }
        }
        if (bookmarks != null) ContentsTabs(tab) { ContentsTabMemory.last = it }
        val entries = load?.entries
        val cutShort = load?.truncated == true
        when {
            bookmarks != null && tab == ContentsTab.Bookmarks -> BookmarksTab(bookmarks, pageCount, currentPage, onPick, Modifier.weight(1f, fill = false))
            entries == null -> Text(
                stringResource(R.string.contents_loading), color = colors.muted, fontSize = 16.sp,
                modifier = Modifier.padding(24.dp).testTag(ContentsTags.LOADING).semantics { liveRegionPolite() },
            )
            // a list so long that nothing of it could be sent is not "no contents": it says it is too long
            entries.isEmpty() -> Text(
                stringResource(if (cutShort) R.string.contents_cut_short_empty else R.string.contents_empty), color = colors.muted, fontSize = 16.sp,
                modifier = Modifier.padding(24.dp).testTag(if (cutShort) ContentsTags.CUT_SHORT else ContentsTags.EMPTY).semantics { liveRegionPolite() },
            )
            else -> Column(Modifier.weight(1f, fill = false)) {
                Box(Modifier.weight(1f, fill = false)) { ContentsList(entries, state, currentPage, onPick) }
                // at the end of the list: it was cut short (04: plain words, a line of its own)
                if (cutShort) {
                    Text(
                        stringResource(R.string.contents_cut_short), color = colors.muted, fontSize = 14.sp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).testTag(ContentsTags.CUT_SHORT).semantics { liveRegionPolite() },
                    )
                }
            }
        }
    }
}

@Composable
private fun ContentsList(tree: List<OutlineEntry>, state: ViewerState, currentPage: Int, onPick: (JumpTarget) -> Unit) {
    val colors = FoldmarkTheme.colors
    val collapsed = state.contentsCollapsed
    val current = ContentsLogic.currentPath(tree, currentPage)
    val rows = ContentsLogic.rows(tree, collapsed)
    val listState = rememberLazyListState()
    // the list opens at the entry the reader is in, so "You are here" is on screen without scrolling
    LaunchedEffect(tree) {
        val at = rows.indexOfFirst { it.path == current }
        if (at > 2) listState.scrollToItem(at - 2)
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().testTag(ContentsTags.LIST), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
        itemsIndexed(rows, key = { _, row -> row.path }) { _, row ->
            ContentsEntry(row, isCurrent = row.path == current, onPick = onPick, onToggle = {
                if (row.path in collapsed) collapsed.remove(row.path) else collapsed.add(row.path)
            })
        }
    }
}

@Composable
private fun ContentsEntry(row: ContentsRow, isCurrent: Boolean, onPick: (JumpTarget) -> Unit, onToggle: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val page = row.entry.page
    val number = page?.let { it + 1 }
    val title = row.entry.title.ifBlank { number?.let { stringResource(R.string.contents_untitled, it) } ?: stringResource(R.string.contents_untitled_nowhere) }
    val spoken = if (number != null) stringResource(R.string.contents_entry_spoken, title, number) else title
    val hereText = stringResource(R.string.contents_you_are_here)
    val toggleLabel = stringResource(if (row.expanded) R.string.contents_collapse else R.string.contents_expand, title)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isCurrent) colors.soft else androidx.compose.ui.graphics.Color.Transparent)
            .then(if (page != null) Modifier.clickable(role = Role.Button) { onPick(JumpTarget.Entry(row.path, page)) } else Modifier)
            .semantics(mergeDescendants = false) {
                contentDescription = spoken
                selected = isCurrent
            }
            .testTag(ContentsTags.entry(row.path))
            .padding(start = (4 + row.depth * 20).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.hasChildren) {
            Box(
                Modifier
                    .size(48.dp)
                    .clickable(role = Role.Button, onClick = onToggle)
                    .semantics { contentDescription = toggleLabel }
                    .testTag(ContentsTags.toggle(row.path)),
                contentAlignment = Alignment.Center,
            ) { Canvas(Modifier.size(16.dp)) { chevron(colors.muted, up = row.expanded) } }
        } else {
            Box(Modifier.size(width = 12.dp, height = 48.dp))
        }
        Text(
            title, color = if (page != null) colors.text else colors.muted, fontSize = 16.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f).padding(vertical = 10.dp).clearAndSetSemantics { },
        )
        if (isCurrent) {
            Text(
                hereText, color = colors.onAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .background(colors.accent, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag(ContentsTags.YOU_ARE_HERE)
                    .clearAndSetSemantics { },
            )
        }
        Text(
            number?.toString().orEmpty(), color = colors.muted, fontSize = 16.sp,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp).clearAndSetSemantics { },
        )
    }
}

/** The two tabs of the panel (F-21): Contents and Bookmarks, each at least 48 dp high, the chosen one underlined and marked selected for a screen reader. */
@Composable
private fun ContentsTabs(chosen: ContentsTab, onChoose: (ContentsTab) -> Unit) {
    val colors = FoldmarkTheme.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        for (tab in ContentsTab.entries) {
            val isChosen = tab == chosen
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Tab) { onChoose(tab) }
                    .semantics { selected = isChosen }
                    .testTag(if (tab == ContentsTab.Contents) BookmarkTags.TAB_CONTENTS else BookmarkTags.TAB_BOOKMARKS),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    stringResource(if (tab == ContentsTab.Contents) R.string.bookmarks_tab_contents else R.string.bookmarks_tab_bookmarks),
                    color = if (isChosen) colors.text else colors.muted, fontSize = 16.sp, fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(vertical = 10.dp),
                )
                Box(Modifier.fillMaxWidth().size(height = 3.dp, width = 0.dp).background(if (isChosen) colors.accent else androidx.compose.ui.graphics.Color.Transparent))
            }
        }
    }
}

private fun androidx.compose.ui.semantics.SemanticsPropertyReceiver.liveRegionPolite() {
    liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
}

/** A small chevron, up when the entry is open (it folds) and down when it is folded. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.chevron(color: androidx.compose.ui.graphics.Color, up: Boolean) {
    val w = size.width
    val h = size.height
    val path = androidx.compose.ui.graphics.Path().apply {
        if (up) {
            moveTo(w * 0.15f, h * 0.65f)
            lineTo(w * 0.5f, h * 0.3f)
            lineTo(w * 0.85f, h * 0.65f)
        } else {
            moveTo(w * 0.15f, h * 0.35f)
            lineTo(w * 0.5f, h * 0.7f)
            lineTo(w * 0.85f, h * 0.35f)
        }
    }
    drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
}

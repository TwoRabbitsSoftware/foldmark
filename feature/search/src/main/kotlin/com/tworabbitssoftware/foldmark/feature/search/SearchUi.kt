// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.core.model.SearchOptions
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.HeldKeyboard
import com.tworabbitssoftware.foldmark.ui.design.LocalRefreshInput
import com.tworabbitssoftware.foldmark.ui.design.clearOfSystemBars
import com.tworabbitssoftware.foldmark.ui.design.rememberKeyboardAcrossTurns
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Calendar
import java.util.Date

/** Test tags of S-04, so the instrumented tests can find its parts. */
object SearchTags {
    const val BUTTON = "search-button"
    const val STOP = "search-stop"
    const val FIELD = "search-field"
    const val CLEAR = "search-clear"
    const val OPTIONS = "search-options"
    const val MATCH_CASE = "search-match-case"
    const val WHOLE_WORDS = "search-whole-words"
    const val RESULTS_BAR = "search-results-bar"
    const val STATUS = "search-status"
    const val PROGRESS = "search-progress"
    const val PREVIOUS = "search-previous"
    const val NEXT = "search-next"
    const val ALL_RESULTS = "search-all-results"
    const val LIST = "search-results-list"
    const val CLOSE_LIST = "search-close-list"
    const val NO_RESULTS = "search-no-results"
    const val NO_TEXT = "search-no-text"
    const val STOPPED = "search-stopped"
    const val BEFORE = "search-before-typing"
    const val TURN_OFF = "search-turn-off"
    const val EDIT = "search-edit"
    const val OK = "search-ok"
    const val CUT_SHORT = "search-cut-short"
    fun result(index: Int) = "search-result-$index"
    fun recent(index: Int) = "search-recent-$index"
}

private fun formatted(n: Int): String = NumberFormat.getIntegerInstance().format(n)

/** The Search button of S-02's top bar (04: "Search in document"); the app puts it among the bar's buttons, and a tap opens S-04. */
@Composable
fun SearchButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val label = stringResource(R.string.search_top_button)
    Box(
        modifier.minimumInteractiveComponentSize().size(48.dp).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }.testTag(SearchTags.BUTTON),
        contentAlignment = Alignment.Center,
    ) { Canvas(Modifier.size(24.dp)) { magnifier(colors.text) } }
}

// ------------------------------------------------------------------------------------------------------------------------------------------------ the top bar

/**
 * S-04's top bar, which takes the place of the document's top bar while the search is open (04): the way out (Stop searching), the search box with its clear button, and the options button "Aa". The options
 * (Match case, Whole words) are a row of buttons under it while they are shown, two rows where one is too narrow. The box takes the keyboard when S-04 opens.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchTopBar(controller: SearchController, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val model = controller.model
    val state = model.state
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val refreshInput = LocalRefreshInput.current
    var field by remember { mutableStateOf(TextFieldValue(state.query, TextRange(state.query.length))) }
    var focused by remember { mutableStateOf(false) }
    // the words can change from outside the box (a recent search, "Search for this", the clear button)
    LaunchedEffect(state.query) {
        if (field.text != state.query) field = TextFieldValue(state.query, TextRange(state.query.length))
    }
    val across = rememberKeyboardAcrossTurns() // K10: a turn or a fold gives the keyboard back
    var arriving by remember { mutableStateOf(true) }
    LaunchedEffect(controller.openCount) {
        focus.requestFocus()
        if (!arriving) across.release() // opened again
        if (!across.held) keyboard?.show() // a keyboard put away before a turn stays away
        arriving = false
    }
    val hint = stringResource(R.string.search_hint)
    val stop = stringResource(R.string.search_stop)
    val clear = stringResource(R.string.search_clear)
    val optionsLabel = stringResource(R.string.search_options)
    val optionsOn = model.optionsShown || state.options.matchCase || state.options.wholeWords
    Column(modifier.fillMaxWidth().background(colors.bar)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().clearOfSystemBars(WindowInsetsSides.Horizontal).height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(56.dp).clickable(role = Role.Button, onClick = controller::close).semantics { contentDescription = stop }.testTag(SearchTags.STOP),
                contentAlignment = Alignment.Center,
            ) { Canvas(Modifier.size(24.dp)) { backChevron(colors.text) } }
            Row(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .background(colors.field, RoundedCornerShape(22.dp))
                    .then(if (focused) Modifier.border(2.dp, colors.accent, RoundedCornerShape(22.dp)) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).padding(start = 16.dp), contentAlignment = Alignment.CenterStart) {
                    if (field.text.isEmpty()) Text(hint, color = colors.muted, fontSize = 16.sp, maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
                    HeldKeyboard(across) {
                        BasicTextField(
                            value = field,
                            onValueChange = {
                                field = it
                                model.setQuery(it.text)
                            },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(color = colors.text, fontSize = 16.sp),
                            cursorBrush = SolidColor(colors.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                refreshInput() // the keyboard's own action: the window never sees it (NFR-14)
                                model.submit()
                                keyboard?.hide()
                            }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focus)
                                .then(across.modifier)
                                .onFocusChanged { focused = it.isFocused }
                                .semantics { contentDescription = hint }
                                .testTag(SearchTags.FIELD),
                        )
                    }
                }
                if (field.text.isNotEmpty()) {
                    Box(
                        Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(role = Role.Button) {
                                field = TextFieldValue("")
                                model.setQuery("")
                                focus.requestFocus()
                            }
                            .semantics { contentDescription = clear }
                            .testTag(SearchTags.CLEAR),
                        contentAlignment = Alignment.Center,
                    ) { Canvas(Modifier.size(22.dp)) { cross(colors.text) } }
                }
            }
            Box(
                Modifier
                    .minimumInteractiveComponentSize()
                    .size(56.dp)
                    .padding(4.dp)
                    .background(if (optionsOn) colors.soft else androidx.compose.ui.graphics.Color.Transparent, CircleShape)
                    .toggleable(value = model.optionsShown, role = Role.Button) { model.optionsShown = it }
                    .semantics { contentDescription = optionsLabel }
                    .testTag(SearchTags.OPTIONS),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.search_options_label), color = if (optionsOn) colors.accent else colors.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clearAndSetSemantics { }) }
        }
        if (model.optionsShown) {
            // the two switches stand side by side, and on two lines where both do not fit: each label stays whole (at 200 % text on a narrow phone "Whole words" read "Whole")
            FlowRow(
                Modifier.fillMaxWidth().clearOfSystemBars(WindowInsetsSides.Horizontal).padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OptionChip(stringResource(R.string.search_match_case), state.options.matchCase, SearchTags.MATCH_CASE) { model.setOptions(state.options.copy(matchCase = it)) }
                OptionChip(stringResource(R.string.search_whole_words), state.options.wholeWords, SearchTags.WHOLE_WORDS) { model.setOptions(state.options.copy(wholeWords = it)) }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border))
    }
}

@Composable
private fun OptionChip(label: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    val colors = FoldmarkTheme.colors
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 40.dp)
            .background(if (on) colors.soft else androidx.compose.ui.graphics.Color.Transparent, shape)
            .border(if (on) 2.dp else 1.dp, if (on) colors.accent else colors.outline, shape)
            .toggleable(value = on, role = Role.Checkbox, onValueChange = onChange)
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (on) colors.accent else colors.text, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
}

// ----------------------------------------------------------------------------------------------------------------------------------------------- the bottom bar

/**
 * The bar at the bottom while there are matches or the search runs (04): the way into the list of all results, "1 of 41" with "Still searching · page 6 of 12" under it, and the previous and next buttons;
 * a thin line over it shows how far the search has got on a long document. Its numbers are read out as they change.
 */
@Composable
fun SearchResultsBar(controller: SearchController, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val state = controller.model.state
    val allResults = stringResource(R.string.search_all_results)
    val previous = stringResource(R.string.search_previous)
    val next = stringResource(R.string.search_next)
    // the keyboard of the search box is put away as soon as the reader starts to move through the results: it covers the page and the list
    val keyboard = LocalSoftwareKeyboardController.current
    Column(modifier.fillMaxWidth().background(colors.bar).clearOfSystemBars().testTag(SearchTags.RESULTS_BAR)) {
        val fraction = if (state.pageCount > 0) state.pagesSearched.toFloat() / state.pageCount else 0f
        Box(Modifier.fillMaxWidth().height(3.dp).background(colors.border).testTag(SearchTags.PROGRESS)) {
            if (state.searching) Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(colors.accent))
        }
        // The count is what the bar is for, and at a large text size on a narrow phone the words "All results" left it no room ("1 of" with the number cut off). Where the words do not fit beside the
        // widest count this search can show, the button is its list picture alone: it keeps its spoken name, and the bar keeps its height (the selection's card is placed by it).
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val measurer = rememberTextMeasurer()
            val total = formatted(state.hits.size)
            val widest = stringResource(R.string.search_count, total, total)
            val base = LocalTextStyle.current
            val wordsFit = with(LocalDensity.current) {
                val words = measurer.measure(allResults, base.merge(TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)), maxLines = 1).size.width
                val count = if (state.hits.isEmpty()) 0 else measurer.measure(widest, base.merge(TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold)), maxLines = 1).size.width
                // the row's own padding, the button's (padding, picture, gap), the count's padding and the two step buttons
                words + count + (16 + 16 + 24 + 8 + 8 + 2 * 48).dp.roundToPx() <= constraints.maxWidth
            }
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .minimumInteractiveComponentSize()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) {
                            keyboard?.hide()
                            controller.resultsOpen = !controller.resultsOpen
                        }
                        .padding(horizontal = 8.dp)
                        .semantics { contentDescription = allResults }
                        .testTag(SearchTags.ALL_RESULTS),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Canvas(Modifier.size(24.dp)) { list(colors.text) }
                    if (wordsFit) Text(allResults, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clearAndSetSemantics { })
                }
                Box(Modifier.weight(1f).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) { SearchStatus(controller) }
                StepButton(previous, up = true, tag = SearchTags.PREVIOUS, enabled = state.hits.isNotEmpty()) {
                    keyboard?.hide()
                    controller.model.previous()
                }
                StepButton(next, up = false, tag = SearchTags.NEXT, enabled = state.hits.isNotEmpty()) {
                    keyboard?.hide()
                    controller.model.next()
                }
            }
        }
    }
}

/** "1 of 41" (or "Searching") and its second line: how far the search has got, or that some pages could not be searched in full. One node for a screen reader, which hears it again when it changes. */
@Composable
internal fun SearchStatus(controller: SearchController, modifier: Modifier = Modifier, alignStart: Boolean = false) {
    val colors = FoldmarkTheme.colors
    val state = controller.model.state
    val first = if (state.hits.isNotEmpty()) stringResource(R.string.search_count, formatted(state.current + 1), formatted(state.hits.size)) else ""
    val second = when {
        state.searching && state.hits.isNotEmpty() -> stringResource(R.string.search_still_searching, formatted(state.pagesSearched), formatted(state.pageCount))
        state.searching -> stringResource(R.string.search_searching, formatted(state.pagesSearched), formatted(state.pageCount))
        state.cutShort -> stringResource(R.string.search_cut_short)
        state.stopped -> stringResource(R.string.search_stopped)
        else -> ""
    }
    Column(
        modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.testTag(SearchTags.STATUS),
        horizontalAlignment = if (alignStart) Alignment.Start else Alignment.CenterHorizontally,
    ) {
        // never cut: where even the picture-only bar is too narrow for it (thousands of results at a large text size), it is drawn smaller
        if (first.isNotEmpty()) Text(first, color = colors.text, autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 18.sp), fontWeight = FontWeight.Bold, maxLines = 1)
        if (second.isNotEmpty()) {
            Text(
                second, color = colors.muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = if (alignStart) TextAlign.Start else TextAlign.Center,
                modifier = if (!state.searching && state.cutShort) Modifier.testTag(SearchTags.CUT_SHORT) else Modifier,
            )
        }
    }
}

@Composable
private fun StepButton(label: String, up: Boolean, tag: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Box(
        Modifier
            .minimumInteractiveComponentSize()
            .size(48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Canvas(Modifier.size(24.dp)) { chevron(if (enabled) colors.text else colors.muted.copy(alpha = 0.4f), up) } }
}

// ---------------------------------------------------------------------------------------------------------------------------------------- the panels over the page

/**
 * What S-04 draws over the pages when the pages have nothing to show: **before typing** (the recent searches of this file), **no results**, **no searchable text** (a scan) and a search that **stopped**
 * (04, S-04 "States"). Nothing is drawn while there are matches (the pages with their marks, and the bottom bar, are the screen then). The panel takes the touches, so the pages under it do not scroll.
 */
@Composable
fun SearchPanels(controller: SearchController, modifier: Modifier = Modifier) {
    val state = controller.model.state
    val view = state.view
    if (view == SearchView.Results || view == SearchView.Searching) return
    val colors = FoldmarkTheme.colors
    Box(
        modifier.fillMaxSize().background(colors.bar).pointerInput(Unit) { detectTapGestures { } },
    ) {
        when (view) {
            SearchView.BeforeTyping -> RecentList(controller)
            SearchView.NoResults -> NoResults(controller)
            SearchView.NoText -> NoText(controller)
            SearchView.Stopped -> Message(stringResource(R.string.search_stopped), SearchTags.STOPPED)
            else -> Unit
        }
    }
}

@Composable
private fun RecentList(controller: SearchController) {
    val colors = FoldmarkTheme.colors
    val recent = controller.recent
    Column(Modifier.fillMaxSize().clearOfSystemBars(WindowInsetsSides.Horizontal).testTag(SearchTags.BEFORE)) {
        if (recent.isNotEmpty()) {
            Text(
                stringResource(R.string.search_recent), color = colors.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
            )
            LazyColumn(Modifier.fillMaxWidth()) {
                itemsIndexed(recent) { index, item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clickable(role = Role.Button) { controller.open(item.query) }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .semantics(mergeDescendants = true) { }
                            .testTag(SearchTags.recent(index)),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Box(Modifier.size(40.dp).background(colors.field, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { Canvas(Modifier.size(22.dp)) { clock(colors.text) } }
                        Text(item.query, color = colors.text, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(dayLabel(item.atMillis), color = colors.muted, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun dayLabel(millis: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = millis }
    val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    now.add(Calendar.DAY_OF_YEAR, -1)
    val yesterday = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    return when {
        sameDay -> stringResource(R.string.search_today)
        yesterday -> stringResource(R.string.search_yesterday)
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(millis))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoResults(controller: SearchController) {
    val colors = FoldmarkTheme.colors
    val model = controller.model
    val state = model.state
    val pages = formatted(state.pageCount)
    val body = when {
        state.options.matchCase && state.options.wholeWords -> stringResource(R.string.search_none_body_both, pages)
        state.options.wholeWords -> stringResource(R.string.search_none_body_words, pages)
        state.options.matchCase -> stringResource(R.string.search_none_body_case, pages)
        else -> stringResource(R.string.search_none_body, pages)
    }
    val turnOff = when {
        state.options.wholeWords -> stringResource(R.string.search_turn_off_words) to SearchOptions(matchCase = state.options.matchCase, wholeWords = false)
        state.options.matchCase -> stringResource(R.string.search_turn_off_case) to SearchOptions(matchCase = false, wholeWords = state.options.wholeWords)
        else -> null
    }
    // all of it scrolls: at a large text size the room above the keyboard is shorter than the words and the two buttons, and a button under the keyboard cannot be reached
    Column(
        Modifier.fillMaxSize().testTag(SearchTags.NO_RESULTS).clearOfSystemBars().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 48.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(64.dp).background(colors.field, CircleShape), contentAlignment = Alignment.Center) { Canvas(Modifier.size(30.dp)) { magnifier(colors.muted) } }
        Text(stringResource(R.string.search_none_title, state.query.trim()), color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        Text(body, color = colors.muted, fontSize = 16.sp, textAlign = TextAlign.Center)
        // side by side, or one under the other where both do not fit
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (turnOff != null) {
                Box(
                    Modifier
                        .minimumInteractiveComponentSize()
                        .background(colors.soft, RoundedCornerShape(24.dp))
                        .clickable(role = Role.Button) { model.setOptions(turnOff.second) }
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .testTag(SearchTags.TURN_OFF),
                ) { Text(turnOff.first, color = colors.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }
            Box(
                Modifier
                    .minimumInteractiveComponentSize()
                    .clickable(role = Role.Button) { model.setQuery("") }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag(SearchTags.EDIT),
            ) { Text(stringResource(R.string.search_edit), color = colors.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun NoText(controller: SearchController) {
    val colors = FoldmarkTheme.colors
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp).testTag(SearchTags.NO_TEXT), horizontalAlignment = Alignment.CenterHorizontally) {
        // The words scroll when they are taller than the room above the keyboard (200% text: found by the M7b audit, the button was cut off below the window), and OK stays in sight
        // under them; when the words fit, `fill = false` leaves the button right under them, as the design has it.
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(64.dp).background(colors.field, CircleShape), contentAlignment = Alignment.Center) { Canvas(Modifier.size(30.dp)) { scan(colors.muted) } }
            Text(stringResource(R.string.search_no_text_title), color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.search_no_text_body), color = colors.muted, fontSize = 16.sp, textAlign = TextAlign.Center)
        }
        Box(
            Modifier
                .padding(top = 12.dp)
                .minimumInteractiveComponentSize()
                .background(colors.soft, RoundedCornerShape(24.dp))
                .clickable(role = Role.Button, onClick = controller::close)
                .padding(horizontal = 28.dp, vertical = 12.dp)
                .testTag(SearchTags.OK),
        ) { Text(stringResource(R.string.search_ok), color = colors.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun Message(text: String, tag: String) {
    val colors = FoldmarkTheme.colors
    Box(Modifier.fillMaxSize().padding(24.dp).testTag(tag), contentAlignment = Alignment.TopCenter) {
        Text(text, color = colors.muted, fontSize = 16.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 48.dp))
    }
}

// ----------------------------------------------------------------------------------------------------------------------------------------- the list of results

/**
 * The list of all results (04, S-04): a row for each match with its page and a snippet that shows the match in bold; the current match is shaded. A tap on a row makes it the current match (the page goes
 * to it). On a phone it is drawn over the page when "All results" is tapped ([compact]), with its header and a way to close it; in a wide window it stands beside the page (the header is the count and the
 * previous and next buttons).
 */
@Composable
fun SearchResultsList(controller: SearchController, compact: Boolean, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val model = controller.model
    val state = model.state
    val panel = stringResource(R.string.search_results_panel)
    val previous = stringResource(R.string.search_previous)
    val next = stringResource(R.string.search_next)
    val closeLabel = stringResource(R.string.search_close_results)
    val listState = rememberLazyListState()
    LaunchedEffect(state.current) {
        if (state.current >= 0) listState.animateScrollToItem(state.current)
    }
    Column(
        modifier.background(colors.bar).pointerInput(Unit) { detectTapGestures { } }.semantics { contentDescription = panel }.testTag(SearchTags.LIST),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchStatus(controller, Modifier.weight(1f), alignStart = true)
            if (compact) {
                Box(
                    Modifier.minimumInteractiveComponentSize().size(48.dp).clickable(role = Role.Button) { controller.resultsOpen = false }.semantics { contentDescription = closeLabel }.testTag(SearchTags.CLOSE_LIST),
                    contentAlignment = Alignment.Center,
                ) { Canvas(Modifier.size(22.dp)) { cross(colors.text) } }
            } else {
                StepButton(previous, up = true, tag = SearchTags.PREVIOUS, enabled = state.hits.isNotEmpty()) { model.previous() }
                StepButton(next, up = false, tag = SearchTags.NEXT, enabled = state.hits.isNotEmpty()) { model.next() }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState) {
            itemsIndexed(state.hits) { index, hit ->
                val current = index == state.current
                val snippet = buildAnnotatedString {
                    // the words before and after come without the spaces that join them to the match; an ellipsis marks where the line goes on
                    if (hit.before.isNotEmpty()) {
                        append("…")
                        append(hit.before.trimEnd())
                        append(' ')
                    }
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(hit.match) }
                    if (hit.after.isNotEmpty()) {
                        val tail = hit.after.trimStart()
                        if (tail.firstOrNull()?.let { it.isLetterOrDigit() } != false) append(' ')
                        append(tail)
                        append("…")
                    }
                }
                val pageText = stringResource(R.string.search_result_page, formatted(hit.page + 1))
                val spoken = stringResource(R.string.search_result_spoken, formatted(hit.page + 1), snippet.text)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .background(if (current) colors.soft else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(16.dp))
                        // the current result is not told by the shade alone (08: no state by colour alone, checked on a greyscale screen): it also has an outline
                        .then(if (current) Modifier.border(2.dp, colors.muted, RoundedCornerShape(16.dp)) else Modifier)
                        .heightIn(min = 56.dp)
                        .clickable(role = Role.Button) {
                            model.select(index)
                            if (compact) controller.resultsOpen = false
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        // the tag is set inside the block: a tag after clearAndSetSemantics would be cleared with the rest
                        .clearAndSetSemantics {
                            contentDescription = spoken
                            role = Role.Button
                            selected = current
                            testTag = SearchTags.result(index)
                        },
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(pageText, color = colors.muted, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp))
                    Text(snippet, color = colors.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** True for a window wide enough to show the list of results beside the page (a tablet or an unfolded phone): 600 dp or more, the medium width class of the design. */
fun showsResultsBeside(widthDp: Int): Boolean = widthDp >= 600

/** The width of the results panel that stands beside the page in a wide window. */
val ResultsPanelWidth = 360.dp

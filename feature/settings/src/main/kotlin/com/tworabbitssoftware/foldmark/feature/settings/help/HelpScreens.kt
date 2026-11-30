// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.settings.help

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.feature.settings.R
import com.tworabbitssoftware.foldmark.feature.settings.TopBar
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

/**
 * S-09 Help and about (F-87): the Help topics, About, the licence screen with the full licence texts, and the privacy statement. All of it works offline (the texts are in the app); only the source-code
 * link needs a browser and a connection, and says so. Where the reader is lives in [navigation]; the app handles system Back ([HelpNavigation.back]).
 *
 * @param topInset how far down from the top of this screen the system's own bars reach: the top bar starts below it (the app measures it, as for Settings).
 */
@Composable
fun HelpScreens(navigation: HelpNavigation, environment: HelpEnvironment, modifier: Modifier = Modifier, topInset: Dp = 0.dp) {
    val stack by navigation.stack.collectAsState()
    val route = stack.lastOrNull() ?: return
    val previous = stack.getOrNull(stack.size - 2)
    val libraries by produceState<List<LibraryLicence>?>(null, environment) { value = environment.libraries() }
    val colors = FoldmarkTheme.colors
    val back = { navigation.back(); Unit }
    Box(modifier.fillMaxSize().background(colors.bg)) {
        when (route) {
            HelpRoute.Topics -> TopicsPage(navigation, topInset, back)
            is HelpRoute.Topic -> TopicPage(route.id, backLabel = if (previous is HelpRoute.About) R.string.help_back_to_about else R.string.help_back_to_help, topInset, back)
            HelpRoute.About -> AboutPage(navigation, environment, topInset, back)
            HelpRoute.Licences -> LicencesPage(navigation, libraries, environment, topInset, back)
            HelpRoute.Libraries -> LibrariesPage(navigation, libraries.orEmpty(), topInset, back)
            HelpRoute.MupdfFonts -> MupdfFontsPage(navigation, topInset, back)
            is HelpRoute.LicenceText -> LicenceTextPage(route.id, environment, topInset, back)
        }
    }
}

// ---------------------------------------------------------------- Help: the topics

@Composable
private fun TopicsPage(navigation: HelpNavigation, topInset: Dp, onBack: () -> Unit) {
    Page(stringResource(R.string.help_title), onBack, topInset, screenTag = HelpTags.SCREEN, backTag = HelpTags.BACK) {
        for (topic in HelpTopicId.entries) {
            NavRow(topic.icon(), stringResource(topic.title), stringResource(topic.note), HelpTags.topic(topic)) { navigation.push(HelpRoute.Topic(topic)) }
        }
        // About is reached from here too (the design's S-09 has no other door from the Document menu's "Help and about")
        NavRow(HelpIcon.Info, stringResource(R.string.help_about_row), stringResource(R.string.help_about_row_note), HelpTags.ABOUT_ROW) { navigation.push(HelpRoute.About) }
    }
}

private fun HelpTopicId.icon(): HelpIcon = when (this) {
    HelpTopicId.Open -> HelpIcon.Document
    HelpTopicId.Read -> HelpIcon.Contents
    HelpTopicId.Search -> HelpIcon.Search
    HelpTopicId.Markup -> HelpIcon.Pen
    HelpTopicId.Sign -> HelpIcon.Sign
    HelpTopicId.Save -> HelpIcon.Save
    HelpTopicId.Drawn -> HelpIcon.Info
    HelpTopicId.Hide -> HelpIcon.Hide
    HelpTopicId.Xfa -> HelpIcon.Form
    HelpTopicId.Privacy -> HelpIcon.Privacy
}

/** One Help topic: the introduction, then each heading with its paragraph. */
@Composable
private fun TopicPage(id: HelpTopicId, backLabel: Int, topInset: Dp, onBack: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Page(stringResource(id.title), onBack, topInset, screenTag = HelpTags.SCREEN, backTag = HelpTags.BACK, backLabel = stringResource(backLabel)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp).testTag(HelpTags.TOPIC_TEXT), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(id.intro), color = colors.text, fontSize = 16.sp, lineHeight = 24.sp)
            for (section in id.sections) {
                Text(
                    stringResource(section.heading), color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp,
                    modifier = Modifier.padding(top = 16.dp).semantics { heading() },
                )
                Text(stringResource(section.body), color = colors.text, fontSize = 16.sp, lineHeight = 24.sp)
            }
        }
    }
}

// ---------------------------------------------------------------- About

@Composable
private fun AboutPage(navigation: HelpNavigation, environment: HelpEnvironment, topInset: Dp, onBack: () -> Unit) {
    val colors = FoldmarkTheme.colors
    var noBrowser by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().testTag(HelpTags.ABOUT_SCREEN)) {
        TopBar(stringResource(R.string.about_title), onBack, topInset, HelpTags.BACK, HelpTags.TITLE, backLabel = stringResource(R.string.help_back))
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
            val viewport = maxHeight
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                // the page is at least as tall as the screen, so the footer sits at the foot of a short page and follows the text on a long one (large text, landscape)
                Column(Modifier.fillMaxWidth().heightIn(min = viewport), verticalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(colors.accent), contentAlignment = Alignment.Center) {
                                HelpIconView(HelpIcon.Document, colors.onAccent, size = 30.dp)
                            }
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.semantics(mergeDescendants = true) {}) {
                                Text(stringResource(R.string.about_name), color = colors.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                                Text(stringResource(R.string.about_version, environment.version), color = colors.muted, fontSize = 15.sp, modifier = Modifier.testTag(HelpTags.ABOUT_VERSION))
                            }
                        }
                        for (point in listOf(R.string.about_point_free, R.string.about_point_offline, R.string.about_point_private, R.string.about_point_sends)) {
                            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                HelpIconView(HelpIcon.Check, colors.accent, size = 22.dp)
                                Spacer(Modifier.width(14.dp))
                                Text(stringResource(point), color = colors.text, fontSize = 16.sp)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(colors.border))
                        NavRow(
                            HelpIcon.SourceCode, stringResource(R.string.about_source), stringResource(R.string.about_source_note, stringResource(R.string.about_source_address)), HelpTags.ABOUT_SOURCE,
                        ) { if (!environment.openSourceCode()) noBrowser = true }
                        NavRow(HelpIcon.Document, stringResource(R.string.about_licence), stringResource(R.string.about_licence_note), HelpTags.ABOUT_LICENCE) {
                            navigation.push(HelpRoute.LicenceText(LicenceCatalogue.FOLDMARK))
                        }
                        // the AGPL's Appropriate Legal Notices (section 0 and 5(d)): a copyright notice and the no-warranty statement, visible without a tap, under the licence row
                        Column(Modifier.padding(start = 72.dp, end = 16.dp, bottom = 8.dp).testTag(HelpTags.ABOUT_NOTICE)) {
                            Text(
                                stringResource(R.string.about_notice_copyright, LegalNotices.COPYRIGHT_YEAR, LegalNotices.HOLDER), color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp,
                                modifier = Modifier.testTag(HelpTags.ABOUT_NOTICE_COPYRIGHT),
                            )
                            Text(
                                stringResource(R.string.about_notice_warranty), color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp,
                                modifier = Modifier.padding(top = 4.dp).testTag(HelpTags.ABOUT_NOTICE_WARRANTY),
                            )
                        }
                        NavRow(HelpIcon.Contents, stringResource(R.string.about_licences), stringResource(R.string.about_licences_note), HelpTags.ABOUT_LICENCES) { navigation.push(HelpRoute.Licences) }
                        NavRow(HelpIcon.Privacy, stringResource(R.string.about_privacy), stringResource(R.string.about_privacy_note), HelpTags.ABOUT_PRIVACY) {
                            navigation.push(HelpRoute.Topic(HelpTopicId.Privacy))
                        }
                    }
                    Footer()
                }
            }
        }
    }
    if (noBrowser) {
        AlertDialog(
            onDismissRequest = { noBrowser = false },
            title = { Text(stringResource(R.string.about_no_browser_title)) },
            text = { Text(stringResource(R.string.about_no_browser)) },
            confirmButton = { TextButton(onClick = { noBrowser = false }, modifier = Modifier.heightIn(min = 48.dp).testTag(HelpTags.NO_BROWSER_OK)) { Text(stringResource(android.R.string.ok)) } },
            modifier = Modifier.testTag(HelpTags.NO_BROWSER),
        )
    }
}

/** The publisher's illustration (decorative: hidden from TalkBack) and "Made by TwoRabbitsSoftware" (F-87). */
@Composable
private fun Footer() {
    val colors = FoldmarkTheme.colors
    val spoken = stringResource(R.string.about_made_by_spoken)
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        AboutIllustration(Modifier.fillMaxWidth().testTag(HelpTags.ABOUT_ILLUSTRATION))
        Spacer(Modifier.height(10.dp))
        Text(
            buildAnnotatedString {
                append(stringResource(R.string.about_made_by_prefix))
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = colors.text)) { append(stringResource(R.string.about_made_by_name)) }
            },
            color = colors.muted, fontSize = 16.sp, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { contentDescription = spoken }.testTag(HelpTags.ABOUT_MADE_BY),
        )
    }
}

// ---------------------------------------------------------------- the licences

@Composable
private fun LicencesPage(navigation: HelpNavigation, libraries: List<LibraryLicence>?, environment: HelpEnvironment, topInset: Dp, onBack: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val fontsHere by produceState<Set<String>>(emptySet(), environment) { value = environment.bundledFonts() }
    val mupdfVersion = libraries?.firstOrNull { it.module == LicenceCatalogue.MUPDF_MODULE }?.version
    val others = libraries.orEmpty().filter { it.module != LicenceCatalogue.MUPDF_MODULE }
    Page(
        stringResource(R.string.licences_title), onBack, topInset, screenTag = HelpTags.LICENCES_SCREEN, backTag = HelpTags.BACK, backLabel = stringResource(R.string.help_back_to_about),
    ) {
        Text(stringResource(R.string.licences_intro), color = colors.muted, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.padding(16.dp))
        // MuPDF's row, and under it the fonts built into MuPDF (F-87: each font the app contains); then the fonts whose files are in the app
        for (entry in listOf(LicenceCatalogue.foldmark, LicenceCatalogue.mupdf)) LicenceRow(entry, navigation, mupdfVersion)
        PlainRow(stringResource(R.string.licences_mupdf_fonts), stringResource(R.string.licences_mupdf_fonts_note), HelpTags.licence(LicenceCatalogue.MUPDF_FONTS)) { navigation.push(HelpRoute.MupdfFonts) }
        for (entry in LicenceCatalogue.listedFonts(fontsHere)) LicenceRow(entry, navigation, mupdfVersion)
        PlainRow(
            stringResource(R.string.licences_libraries),
            if (others.isEmpty()) stringResource(R.string.licences_libraries_note_none) else pluralStringResource(R.plurals.licences_libraries_note, others.size, others.size),
            HelpTags.licence(LicenceCatalogue.LIBRARIES),
        ) { navigation.push(HelpRoute.Libraries) }
    }
}

/** One row of the licence list: its title, its licence under it (MuPDF's also says the version the build gives), and the way to its full text. */
@Composable
private fun LicenceRow(entry: LicenceEntry, navigation: HelpNavigation, mupdfVersion: String?) {
    val note = if (entry.id == LicenceCatalogue.MUPDF) {
        if (mupdfVersion != null) stringResource(R.string.licences_mupdf_note, mupdfVersion) else stringResource(R.string.licences_mupdf_note_no_version)
    } else {
        stringResource(entry.note)
    }
    PlainRow(stringResource(entry.title), note, HelpTags.licence(entry.id)) { navigation.push(HelpRoute.LicenceText(entry.id)) }
}

/**
 * "Fonts inside MuPDF" (F-87: each font the app contains, with its licence): the 14 standard PDF fonts that are built into the PDF engine, in their five families, each opening MuPDF's own licence notice for them
 * (the SIL Open Font License 1.1); and the publisher's own terms for the same fonts (the GNU AGPL 3.0 with an exception for embedding them in documents), which differ and so are shown too.
 */
@Composable
private fun MupdfFontsPage(navigation: HelpNavigation, topInset: Dp, onBack: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Page(
        stringResource(R.string.mupdf_fonts_title), onBack, topInset, screenTag = HelpTags.MUPDF_FONTS_SCREEN, backTag = HelpTags.BACK, backLabel = stringResource(R.string.help_back),
    ) {
        Text(stringResource(R.string.mupdf_fonts_intro), color = colors.muted, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.padding(16.dp))
        for (entry in LicenceCatalogue.mupdfFonts + LicenceCatalogue.urwException) {
            PlainRow(stringResource(entry.title), stringResource(entry.note), HelpTags.licence(entry.id)) { navigation.push(HelpRoute.LicenceText(entry.id)) }
        }
    }
}

/** "Other libraries": the build's own list, grouped by licence, each group with a way to read its full text. */
@Composable
private fun LibrariesPage(navigation: HelpNavigation, libraries: List<LibraryLicence>, topInset: Dp, onBack: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val others = libraries.filter { it.module != LicenceCatalogue.MUPDF_MODULE }
    Page(
        stringResource(R.string.libraries_title), onBack, topInset, screenTag = HelpTags.LIBRARIES_SCREEN, backTag = HelpTags.BACK, backLabel = stringResource(R.string.help_back),
    ) {
        Text(stringResource(R.string.libraries_intro), color = colors.muted, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.padding(16.dp))
        for ((licence, group) in others.groupBy { it.licence }.toSortedMap()) {
            val (readTag, readTo) = if (licence == "agpl-3.0") "${HelpTags.LIBRARIES_READ_LICENCE}-$licence" to LicenceCatalogue.FOLDMARK else HelpTags.LIBRARIES_READ_LICENCE to LicenceCatalogue.LIBRARIES
            PlainRow(stringResource(R.string.libraries_read_apache).takeIf { licence == "apache-2.0" } ?: licenceName(licence), null, readTag) { navigation.push(HelpRoute.LicenceText(readTo)) }
            for (library in group) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).semantics(mergeDescendants = true) {}.testTag(HelpTags.LIBRARY_LINE)) {
                    Text(library.module, color = colors.text, fontSize = 15.sp)
                    Text(stringResource(R.string.libraries_line, licenceName(licence), library.version), color = colors.muted, fontSize = 13.sp)
                }
            }
        }
    }
}

private fun licenceName(id: String): String = when (id) {
    "apache-2.0" -> "Apache License 2.0"
    "agpl-3.0" -> "GNU Affero General Public License 3.0"
    else -> id
}

/** The full text of one licence, read from the app's assets and set paragraph by paragraph (so a long licence scrolls without being laid out at once). */
@Composable
private fun LicenceTextPage(id: String, environment: HelpEnvironment, topInset: Dp, onBack: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val entry = LicenceCatalogue.byId(id)
    val paragraphs by produceState<List<String>?>(null, id) {
        val text = entry?.let { environment.licenceText(it.asset) }
        value = if (text.isNullOrBlank()) emptyList() else reflow(text)
    }
    val title = entry?.let { stringResource(it.title) } ?: stringResource(R.string.licences_title)
    Column(Modifier.fillMaxSize().testTag(HelpTags.LICENCE_TEXT_SCREEN)) {
        TopBar(title, onBack, topInset, HelpTags.BACK, HelpTags.TITLE, backLabel = stringResource(R.string.help_back))
        val shown = paragraphs
        LazyColumn(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).testTag(HelpTags.LICENCE_TEXT)) {
            if (shown != null && shown.isEmpty()) {
                item { Text(stringResource(R.string.licences_text_missing), color = colors.text, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(16.dp)) }
            }
            items(shown.orEmpty()) { paragraph ->
                Text(paragraph, color = colors.text, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/**
 * A licence file's lines are cut at about 70 letters, which a phone's screen cannot show as they are. Paragraphs (separated by a blank line) are kept; the line breaks inside one are turned
 * into spaces, so the text wraps to the screen. A line that is a heading (no lower-case letter, such as "PREAMBLE") or a rule (a line of dashes) keeps its own line. Nothing is added, dropped or reworded.
 */
fun reflow(text: String): List<String> = text.replace("\r\n", "\n").split(Regex("\n[ \t]*\n")).map { block ->
    val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val joined = StringBuilder()
    for ((i, line) in lines.withIndex()) {
        if (i > 0) joined.append(if (isRuleOrHeading(lines[i - 1]) || isRuleOrHeading(line)) '\n' else ' ')
        joined.append(line.replace(Regex(" {2,}"), " "))
    }
    joined.toString()
}.filter { it.isNotEmpty() }

private fun isRuleOrHeading(line: String): Boolean =
    line.all { it == '-' || it == '=' || it == '_' || it == ' ' } || (line.length <= 60 && line.any { it.isLetter() } && line.none { it.isLowerCase() })

// ---------------------------------------------------------------- the parts

/** A page of S-09: the top bar and a scrolling body that ends above the navigation bar and starts clear of the side bars (04, "System bars and insets"). */
@Composable
private fun Page(title: String, onBack: () -> Unit, topInset: Dp, screenTag: String, backTag: String, backLabel: String = stringResource(R.string.help_back), body: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().testTag(screenTag)) {
        TopBar(title, onBack, topInset, backTag, HelpTags.TITLE, backLabel = backLabel)
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) { body() }
    }
}

/** A row with its icon in a soft rounded square (the design's S-09 rows): a title, a note under it, and a chevron. The whole row is the button. */
@Composable
private fun NavRow(icon: HelpIcon, title: String, note: String, tag: String, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(colors.field), contentAlignment = Alignment.Center) { HelpIconView(icon, colors.text, size = 22.dp) }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Text(note, color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp)
        }
        Spacer(Modifier.width(8.dp))
        HelpIconView(HelpIcon.Chevron, colors.muted, size = 22.dp)
    }
}

/** A row of the licence list: a title and its licence under it, and a chevron (the design's licence rows have no icon). */
@Composable
private fun PlainRow(title: String, note: String?, tag: String, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (note != null) Text(note, color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp)
        }
        Spacer(Modifier.width(8.dp))
        HelpIconView(HelpIcon.Chevron, colors.muted, size = 22.dp)
    }
}

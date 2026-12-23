// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.settings.help

import androidx.annotation.StringRes
import com.tworabbitssoftware.foldmark.feature.settings.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The AGPL's "Appropriate Legal Notices" that About shows (AGPL section 0 and 5(d), F-87, cycle 51): the copyright line is made from these two constants, so the year and the holder are changed in one place.
 * The no-warranty sentence is a string of its own (`about_notice_warranty`).
 */
object LegalNotices {
    const val COPYRIGHT_YEAR = 2026
    const val HOLDER = "TwoRabbitsSoftware"
}

/** The address of the source code (F-87, OD-18, cycle 44): the organisation's repository, from the start, so nothing changes when the repository moves there. */
object SourceCode {
    const val URL = "https://github.com/TwoRabbitsSoftware/foldmark"
}

/** The Help topics of S-09, in the order of the design (the design's nine, with "Covering text and redaction" before the XFA one: F-87 names it). */
enum class HelpTopicId(val key: String, @StringRes val title: Int, @StringRes val note: Int, @StringRes val intro: Int, val sections: List<HelpSection>) {
    Open(
        "open", R.string.help_topic_open, R.string.help_topic_open_note, R.string.help_open_intro,
        listOf(
            HelpSection(R.string.help_open_1_h, R.string.help_open_1), HelpSection(R.string.help_open_2_h, R.string.help_open_2), HelpSection(R.string.help_open_3_h, R.string.help_open_3),
            HelpSection(R.string.help_open_4_h, R.string.help_open_4),
        ),
    ),
    Read(
        "read", R.string.help_topic_read, R.string.help_topic_read_note, R.string.help_read_intro,
        listOf(
            HelpSection(R.string.help_read_1_h, R.string.help_read_1), HelpSection(R.string.help_read_2_h, R.string.help_read_2),
            HelpSection(R.string.help_read_3_h, R.string.help_read_3), HelpSection(R.string.help_read_4_h, R.string.help_read_4),
            HelpSection(R.string.help_read_5_h, R.string.help_read_5), HelpSection(R.string.help_read_6_h, R.string.help_read_6),
            // 0.9.3 (vc4): help_read_6 is Bookmarks (F-21), help_read_7 is Volume keys (F-24), help_read_8 is Look up (F-35)
            HelpSection(R.string.help_read_7_h, R.string.help_read_7),
            HelpSection(R.string.help_read_8_h, R.string.help_read_8),
        ),
    ),
    Search(
        "search", R.string.help_topic_search, R.string.help_topic_search_note, R.string.help_search_intro,
        listOf(HelpSection(R.string.help_search_1_h, R.string.help_search_1), HelpSection(R.string.help_search_2_h, R.string.help_search_2)),
    ),
    Markup(
        "markup", R.string.help_topic_markup, R.string.help_topic_markup_note, R.string.help_markup_intro,
        listOf(
            HelpSection(R.string.help_markup_1_h, R.string.help_markup_1), HelpSection(R.string.help_markup_2_h, R.string.help_markup_2), HelpSection(R.string.help_markup_3_h, R.string.help_markup_3),
            HelpSection(R.string.help_markup_4_h, R.string.help_markup_4),
        ),
    ),
    Sign(
        "sign", R.string.help_topic_sign, R.string.help_topic_sign_note, R.string.help_sign_intro,
        listOf(HelpSection(R.string.help_sign_1_h, R.string.help_sign_1), HelpSection(R.string.help_sign_2_h, R.string.help_sign_2), HelpSection(R.string.help_sign_3_h, R.string.help_sign_3)),
    ),
    Save(
        "save", R.string.help_topic_save, R.string.help_topic_save_note, R.string.help_save_intro,
        listOf(
            HelpSection(R.string.help_save_1_h, R.string.help_save_1), HelpSection(R.string.help_save_2_h, R.string.help_save_2), HelpSection(R.string.help_save_3_h, R.string.help_save_3),
            HelpSection(R.string.help_save_4_h, R.string.help_save_4), HelpSection(R.string.help_save_5_h, R.string.help_save_5),
        ),
    ),
    Drawn(
        "drawn", R.string.help_topic_drawn, R.string.help_topic_drawn_note, R.string.help_drawn_intro,
        listOf(HelpSection(R.string.help_drawn_1_h, R.string.help_drawn_1), HelpSection(R.string.help_drawn_2_h, R.string.help_drawn_2)),
    ),
    Hide(
        "hide", R.string.help_topic_hide, R.string.help_topic_hide_note, R.string.help_hide_intro,
        listOf(HelpSection(R.string.help_hide_1_h, R.string.help_hide_1), HelpSection(R.string.help_hide_2_h, R.string.help_hide_2), HelpSection(R.string.help_hide_3_h, R.string.help_hide_3)),
    ),
    Xfa(
        "xfa", R.string.help_topic_xfa, R.string.help_topic_xfa_note, R.string.help_xfa_intro,
        listOf(HelpSection(R.string.help_xfa_1_h, R.string.help_xfa_1), HelpSection(R.string.help_xfa_2_h, R.string.help_xfa_2)),
    ),
    Privacy(
        "privacy", R.string.help_topic_privacy, R.string.help_topic_privacy_note, R.string.help_privacy_intro,
        listOf(
            HelpSection(R.string.help_privacy_1_h, R.string.help_privacy_1), HelpSection(R.string.help_privacy_2_h, R.string.help_privacy_2), HelpSection(R.string.help_privacy_3_h, R.string.help_privacy_3),
        ),
    ),
}

/** One heading and the paragraph under it, as string resources. */
data class HelpSection(@StringRes val heading: Int, @StringRes val body: Int)

/**
 * One line of the licence screen (S-09): what it is called, its licence, and the file in the app's assets that holds the full text (`licenses/<[asset]>`, bundled so it reads offline).
 * [id] is stable (it names the row for tests and screen readers).
 */
class LicenceEntry(val id: String, @StringRes val title: Int, @StringRes val note: Int, val asset: String)

/**
 * The licence screen's fixed rows (F-87, OD-18, NFR-25): **Foldmark, MuPDF, exactly the five bundled fonts, and "Other libraries"**. No other font is listed, because no other is bundled
 * (R5-8: no JetBrains Mono). MuPDF's version comes from the build ([HelpEnvironment.libraries]); the libraries behind "Other libraries" are the build's own list, with their licences.
 */
object LicenceCatalogue {
    const val FOLDMARK = "foldmark"
    const val MUPDF = "mupdf"
    const val LIBRARIES = "libraries"
    const val MUPDF_MODULE = "com.artifex.mupdf:fitz"

    /** The page "Fonts inside MuPDF" (the row under MuPDF's own). */
    const val MUPDF_FONTS = "mupdf-fonts"

    /** MuPDF's own notice for its URW fonts (`resources/fonts/urw/OFL.txt` of MuPDF 1.28.5): the SIL Open Font License 1.1. */
    const val OFL_URW_ASSET = "ofl-urw-mupdf.txt"

    /** The text of the GNU AGPL, which holds for Foldmark and for MuPDF. */
    const val AGPL_ASSET = "agpl-3.0.txt"

    /** The text of the Apache License 2.0, which holds for the libraries of the build. */
    const val APACHE_ASSET = "apache-2.0.txt"

    val foldmark = LicenceEntry(FOLDMARK, R.string.licences_foldmark, R.string.licences_foldmark_note, AGPL_ASSET)
    val mupdf = LicenceEntry(MUPDF, R.string.licences_mupdf, R.string.licences_mupdf_note, AGPL_ASSET)

    /**
     * The fonts that are **built into the MuPDF library** (F-87: "each font the app contains"): the 14 URW fonts of the standard PDF set, in five families. What is compiled in was read from MuPDF's own
     * build (the Android package is built with `-DTOFU_NOTO -DTOFU_CJK -DTOFU_SIL`, which leaves out every Noto, CJK and SIL font) and from the library itself; `app/mupdf-fonts.txt` lists the 14 fonts by name
     * and `scripts/quality/check-mupdf-fonts.ps1` keeps that list true. The ids here are the "family id" of that file.
     */
    val mupdfFonts = listOf(
        LicenceEntry("mupdf-font-nimbus-sans", R.string.mupdf_font_nimbus_sans, R.string.mupdf_font_nimbus_sans_note, OFL_URW_ASSET),
        LicenceEntry("mupdf-font-nimbus-roman", R.string.mupdf_font_nimbus_roman, R.string.mupdf_font_nimbus_roman_note, OFL_URW_ASSET),
        LicenceEntry("mupdf-font-nimbus-mono", R.string.mupdf_font_nimbus_mono, R.string.mupdf_font_nimbus_mono_note, OFL_URW_ASSET),
        LicenceEntry("mupdf-font-standard-symbols", R.string.mupdf_font_standard_symbols, R.string.mupdf_font_standard_symbols_note, OFL_URW_ASSET),
        LicenceEntry("mupdf-font-dingbats", R.string.mupdf_font_dingbats, R.string.mupdf_font_dingbats_note, OFL_URW_ASSET),
    )

    /** The same fonts under their publisher's own terms (the URW++ base 35 repository): the GNU AGPL 3.0 with a permission to embed the fonts in documents. Shown beside MuPDF's OFL notice. */
    val urwException = LicenceEntry("mupdf-font-exception", R.string.mupdf_font_exception, R.string.mupdf_font_exception_note, "urw-font-exception.txt")

    /** The fonts the app can carry, in the design's order, each with its licence text. A font is LISTED on the licence screen only when its file is in the app ([listedFonts]). */
    val fonts = listOf(
        LicenceEntry("inter", R.string.licences_inter, R.string.licences_ofl_note, "ofl-inter.txt"),
        LicenceEntry("dancing-script", R.string.licences_dancing_script, R.string.licences_ofl_note, "ofl-dancing-script.txt"),
        LicenceEntry("caveat", R.string.licences_caveat, R.string.licences_ofl_note, "ofl-caveat.txt"),
        LicenceEntry("homemade-apple", R.string.licences_homemade_apple, R.string.licences_apache_note, "apache-2.0-homemade-apple.txt"),
        LicenceEntry("open-sans", R.string.licences_open_sans, R.string.licences_ofl_note, "ofl-open-sans.txt"),
    )

    /** The font rows to show: the fonts of [fonts] whose files are in the app ([bundled] are the ids the build found), in the design's order. A font without its file is never listed. */
    fun listedFonts(bundled: Set<String>): List<LicenceEntry> = fonts.filter { it.id in bundled }

    /** The libraries' licence text: the one entry behind "Other libraries". */
    val libraries = LicenceEntry(LIBRARIES, R.string.libraries_title, R.string.licences_apache_note, APACHE_ASSET)

    /** Every entry that has a full text of its own, by [LicenceEntry.id]. */
    val all: List<LicenceEntry> = listOf(foldmark, mupdf) + mupdfFonts + urwException + fonts + libraries

    fun byId(id: String): LicenceEntry? = all.firstOrNull { it.id == id }
}

/** A library of the build with the licence recorded for it (the build writes `licenses/libraries.txt` from the real list of libraries). [licence] is a licence id, such as `apache-2.0`. */
data class LibraryLicence(val module: String, val version: String, val licence: String)

/** What the Help, About and licence screens ask of the app: the version, the licence texts and library list in its assets, and the browser. */
interface HelpEnvironment {
    /** The version the build says (`versionName`). */
    val version: String

    /** The full text of a licence file (`licenses/<asset>`), or null if it cannot be read. Read off the main thread. */
    suspend fun licenceText(asset: String): String?

    /** Every library the build ships with its licence id (the build's list), in name order. Read off the main thread. */
    suspend fun libraries(): List<LibraryLicence>

    /**
     * The ids ([LicenceEntry.id]) of the fonts whose files are in the app: the build looks for the font files and writes the list (`licenses/fonts.txt`), and fails when a font file has no licence row.
     * The licence screen lists these fonts and no others. Read off the main thread.
     */
    suspend fun bundledFonts(): Set<String>

    /** Opens [SourceCode.URL] in the browser; false if the phone has no browser. */
    fun openSourceCode(): Boolean
}

/** The pages of S-09. */
sealed interface HelpRoute {
    /** The list of topics. */
    data object Topics : HelpRoute

    data class Topic(val id: HelpTopicId) : HelpRoute

    data object About : HelpRoute

    /** The list of licences. */
    data object Licences : HelpRoute

    /** The full text of one licence ([LicenceEntry.id]). */
    data class LicenceText(val id: String) : HelpRoute

    /** The build's own list of libraries. */
    data object Libraries : HelpRoute

    /** The fonts built into MuPDF, with their licences. */
    data object MupdfFonts : HelpRoute
}

/**
 * Where the reader is in S-09 (Help and about): a stack of pages the app keeps, so a turn of the phone keeps the page. Back goes one page back and, from the first page, out
 * (to the screen S-09 was opened from).
 */
class HelpNavigation {
    private val stackFlow = MutableStateFlow<List<HelpRoute>>(emptyList())

    /** The pages from the first to the one on the screen; empty while S-09 is not shown. */
    val stack: StateFlow<List<HelpRoute>> = stackFlow.asStateFlow()

    val shown: Boolean get() = stackFlow.value.isNotEmpty()

    /** Opens S-09 at [first] (Help's topics, or About). */
    fun open(first: HelpRoute = HelpRoute.Topics) {
        stackFlow.value = listOf(first)
    }

    fun push(route: HelpRoute) {
        stackFlow.value = stackFlow.value + route
    }

    /** One page back; from the first page, out of S-09. True if a page is still shown. */
    fun back(): Boolean {
        stackFlow.value = stackFlow.value.dropLast(1)
        return shown
    }

    fun close() {
        stackFlow.value = emptyList()
    }
}

/** Test tags of S-09. */
object HelpTags {
    const val SCREEN = "help-screen"
    const val BACK = "help-back"
    const val TITLE = "help-title"

    fun topic(id: HelpTopicId) = "help-topic-${id.key}"

    const val ABOUT_ROW = "help-about-row"
    const val TOPIC_TEXT = "help-topic-text"

    const val ABOUT_SCREEN = "about-screen"
    const val ABOUT_VERSION = "about-version"
    const val ABOUT_SOURCE = "about-source"
    const val ABOUT_LICENCE = "about-licence"
    const val ABOUT_LICENCES = "about-licences"
    const val ABOUT_PRIVACY = "about-privacy"
    const val ABOUT_NOTICE = "about-notice"
    const val ABOUT_NOTICE_COPYRIGHT = "about-notice-copyright"
    const val ABOUT_NOTICE_WARRANTY = "about-notice-warranty"
    const val ABOUT_MADE_BY = "about-made-by"
    const val ABOUT_ILLUSTRATION = "about-illustration"
    const val NO_BROWSER = "about-no-browser"
    const val NO_BROWSER_OK = "about-no-browser-ok"

    const val LICENCES_SCREEN = "licences-screen"

    fun licence(id: String) = "licence-row-$id"

    const val LICENCE_TEXT_SCREEN = "licence-text-screen"
    const val LICENCE_TEXT = "licence-text"
    const val LIBRARIES_SCREEN = "libraries-screen"
    const val MUPDF_FONTS_SCREEN = "mupdf-fonts-screen"
    const val LIBRARIES_READ_LICENCE = "libraries-read-licence"
    const val LIBRARY_LINE = "library-line"
}

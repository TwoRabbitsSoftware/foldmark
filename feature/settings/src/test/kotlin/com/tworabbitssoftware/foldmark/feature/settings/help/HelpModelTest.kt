// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.settings.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpModelTest {
    private companion object {
        val FONT_EXTENSIONS = setOf("ttf", "otf", "ttc", "otc", "woff", "woff2", "eot", "pfb", "pfa", "cff", "dfont")
    }

    // ---------------------------------------------------------------- where the reader is

    @Test fun backGoesOnePageBackAndFromTheFirstPageOut() {
        val navigation = HelpNavigation()
        assertFalse("nothing is shown at first", navigation.shown)
        navigation.open()
        navigation.push(HelpRoute.Topic(HelpTopicId.Save))
        assertEquals(listOf(HelpRoute.Topics, HelpRoute.Topic(HelpTopicId.Save)), navigation.stack.value)
        assertTrue("Back from a topic stays in Help", navigation.back())
        assertEquals(listOf<HelpRoute>(HelpRoute.Topics), navigation.stack.value)
        assertFalse("Back from the first page leaves Help", navigation.back())
        assertFalse(navigation.shown)
    }

    @Test fun aboutCanBeTheFirstPageAndItsPrivacyPageGoesBackToAbout() {
        val navigation = HelpNavigation()
        navigation.open(HelpRoute.About)
        navigation.push(HelpRoute.Topic(HelpTopicId.Privacy))
        assertTrue(navigation.back())
        assertEquals(listOf<HelpRoute>(HelpRoute.About), navigation.stack.value)
    }

    @Test fun openingAgainStartsOverAndCloseLeavesAtOnce() {
        val navigation = HelpNavigation()
        navigation.open(HelpRoute.About)
        navigation.push(HelpRoute.Licences)
        navigation.open()
        assertEquals(listOf<HelpRoute>(HelpRoute.Topics), navigation.stack.value)
        navigation.close()
        assertFalse(navigation.shown)
    }

    // ---------------------------------------------------------------- the licence list

    @Test fun theCatalogueHasFoldmarkMuPdfTheFiveFontsTheAppCanCarryAndTheOtherLibraries() {
        assertEquals(listOf("inter", "dancing-script", "caveat", "homemade-apple", "open-sans"), LicenceCatalogue.fonts.map { it.id })
        assertEquals(
            listOf(
                "foldmark", "mupdf", "mupdf-font-nimbus-sans", "mupdf-font-nimbus-roman", "mupdf-font-nimbus-mono", "mupdf-font-standard-symbols", "mupdf-font-dingbats", "mupdf-font-exception",
                "inter", "dancing-script", "caveat", "homemade-apple", "open-sans", "libraries",
            ),
            LicenceCatalogue.all.map { it.id },
        )
    }

    @Test fun everyEntryHasItsOwnLicenceFileAndTheFontsKeepTheirOwnNotice() {
        for (entry in LicenceCatalogue.all) assertTrue("${entry.id} names a text file", entry.asset.endsWith(".txt"))
        // each font's own file (its copyright line is part of the licence); Foldmark and MuPDF share the AGPL text
        assertEquals(LicenceCatalogue.AGPL_ASSET, LicenceCatalogue.foldmark.asset)
        assertEquals(LicenceCatalogue.AGPL_ASSET, LicenceCatalogue.mupdf.asset)
        assertEquals(5, LicenceCatalogue.fonts.map { it.asset }.toSet().size)
    }

    // ---------------------------------------------------------------- the fonts are listed only when their files are in the app (F-87, the review of WO-14, MIN-3)

    @Test fun aFontIsListedOnlyWhenItsFileIsInTheApp() {
        assertEquals("no font file, no font row", emptyList<String>(), LicenceCatalogue.listedFonts(emptySet()).map { it.id })
        assertEquals(listOf("inter", "caveat"), LicenceCatalogue.listedFonts(setOf("caveat", "inter")).map { it.id })
        assertEquals("a name the catalogue does not know is not a row", emptyList<String>(), LicenceCatalogue.listedFonts(setOf("jetbrains-mono")).map { it.id })
        assertEquals(LicenceCatalogue.fonts.map { it.id }, LicenceCatalogue.listedFonts(LicenceCatalogue.fonts.map { it.id }.toSet()).map { it.id })
    }

    /** The app's own folder (this test runs in feature/settings). */
    private val app = java.io.File("../../app")

    /** The lines of app/font-licences.txt: a row id and the whole file names that belong to it. */
    private fun fontRows(): List<Pair<String, List<String>>> = java.io.File(app, "font-licences.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { line -> line.substringBefore("=").trim() to line.substringAfter("=").split(";").map { it.trim() }.filter { it.isNotEmpty() } }

    @Test fun theBuildsFontMappingAndTheCatalogueAreInStepAndEveryFontHasItsLicenceText() {
        val rules = fontRows()
        assertEquals("a row for every font the catalogue lists, and no other", LicenceCatalogue.fonts.map { it.id }, rules.map { it.first })
        for ((id, names) in rules) {
            assertTrue("$id names its file(s)", names.isNotEmpty())
            for (name in names) assertTrue("$name is a whole file name with a font extension", name.substringAfterLast('.').lowercase() in FONT_EXTENSIONS)
            val entry = LicenceCatalogue.byId(id)!!
            val text = java.io.File(app, "src/main/assets/licenses/" + entry.asset)
            assertTrue("$id has its licence text (${text.path})", text.isFile && text.length() > 3_000)
        }
        // a whole name belongs to one row only
        val all = rules.flatMap { (_, names) -> names.map { it.lowercase() } }
        assertEquals("no file name is in two rows", all.size, all.toSet().size)
    }

    /**
     * The build's rule seen from a unit test, over the real repository (the build runs the same rule: app/build.gradle.kts; scripts/quality/font-scan-cases.ps1 tries it with files that are not there):
     * every font file (any extension case, woff and woff2 too) in the assets of ANY source set of any module, or in ANY font folder (`res/font`, `res/font-v26`, ...), is named by a row; and a font folder holds fonts and
     * font family XML only.
     */
    @Test fun noFontFileOrFontFolderFileIsAnywhereInTheRepositoryWithoutALicenceRow() {
        val names = fontRows().flatMap { (_, n) -> n.map { it.lowercase() } }.toSet()
        val root = java.io.File("../..")
        val inApp = root.walkTopDown().onEnter { it.name != "build" && it.name != ".git" && it.name != ".gradle" }.filter { it.isFile }.map { it to it.path.replace(java.io.File.separatorChar, '/') }
            .filter { (_, path) -> Regex("/src/[^/]+/(assets|res/font[^/]*)/").containsMatchIn(path) }.toList()
        for ((file, path) in inApp) {
            val extension = file.extension.lowercase()
            val inFontFolder = Regex("/src/[^/]+/res/font[^/]*/").containsMatchIn(path)
            if (inFontFolder) assertTrue("$path: a font folder holds fonts and font family XML only", extension in FONT_EXTENSIONS || extension == "xml")
            if (extension in FONT_EXTENSIONS) assertTrue("$path has a licence row (a row names the whole file name)", file.name.lowercase() in names)
        }
    }

    // ---------------------------------------------------------------- the fonts inside MuPDF (F-87, the review of the WO-14 follow-ups, MIN-2)

    @Test fun theFontsInsideMuPdfAreListedByFamilyAndMatchTheListOfFontsThatAreCompiledIn() {
        val lines = java.io.File(app, "src/main/assets/licenses/mupdf-fonts.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { it.substringBefore("=").trim() to it.substringAfter("=").trim() }
        assertEquals("the 14 fonts of the standard PDF set", 14, lines.size)
        assertEquals("every family of the list is a row of the screen, and no other", LicenceCatalogue.mupdfFonts.map { it.id }, lines.map { it.first }.distinct())
        val prefixes = mapOf(
            "mupdf-font-nimbus-sans" to "NimbusSans-", "mupdf-font-nimbus-roman" to "NimbusRoman-", "mupdf-font-nimbus-mono" to "NimbusMonoPS-", "mupdf-font-standard-symbols" to "StandardSymbolsPS", "mupdf-font-dingbats" to "Dingbats",
        )
        for ((family, name) in lines) assertTrue("$name belongs to its family $family", name.startsWith(prefixes.getValue(family)))
        for (entry in LicenceCatalogue.mupdfFonts) {
            assertEquals("MuPDF's own notice for its URW fonts", LicenceCatalogue.OFL_URW_ASSET, entry.asset)
        }
    }

    @Test fun theLicenceTextsOfTheFontsInsideMuPdfAreBundledInFull() {
        val ofl = java.io.File(app, "src/main/assets/licenses/" + LicenceCatalogue.OFL_URW_ASSET).readText()
        assertTrue("MuPDF's OFL.txt for the URW fonts, in full", ofl.contains("(URW)++ Design & Development") && ofl.contains("SIL OPEN FONT LICENSE Version 1.1") && ofl.contains("DEALINGS IN THE FONT SOFTWARE"))
        val exception = java.io.File(app, "src/main/assets/licenses/" + LicenceCatalogue.urwException.asset).readText()
        assertTrue("the publisher's terms, with the exception", exception.contains("GNU AFFERO GENERAL PUBLIC LICENSE Version 3") && exception.contains("As a special exception"))
    }

    @Test fun theSourceLinkIsTheOrganisationsRepositoryFromTheStart() {
        assertEquals("https://github.com/TwoRabbitsSoftware/foldmark", SourceCode.URL)
    }

    // ---------------------------------------------------------------- the licence text

    @Test fun aLicenceFilesLinesAreJoinedIntoParagraphsAndNothingIsLost() {
        val text = "SIL OPEN FONT LICENSE Version 1.1\r\n\r\nPREAMBLE\nThe goals of the Open Font License (OFL) are to\nstimulate worldwide development.\n\n\n   \nDEFINITIONS\n\"Font Software\" refers to the set of files"
        val paragraphs = reflow(text)
        assertEquals(
            listOf(
                "SIL OPEN FONT LICENSE Version 1.1",
                "PREAMBLE\nThe goals of the Open Font License (OFL) are to stimulate worldwide development.",
                "DEFINITIONS\n\"Font Software\" refers to the set of files",
            ),
            paragraphs,
        )
    }

    @Test fun aHeadingAndARuleKeepTheirOwnLines() {
        val rule = "-----------------------"
        val title = "SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007"
        val text = rule + "\n" + title + "\n" + rule + "\n\nThe goals of the\nlicense."
        assertEquals(listOf(rule + "\n" + title + "\n" + rule, "The goals of the license."), reflow(text))
    }

    @Test fun anEmptyFileHasNoParagraphs() {
        assertTrue(reflow("").isEmpty())
        assertTrue(reflow("\n\n  \n").isEmpty())
    }
}

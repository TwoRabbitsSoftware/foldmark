// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ColourMode
import com.tworabbitssoftware.foldmark.core.model.ColourTheme
import com.tworabbitssoftware.foldmark.core.model.DefaultZoom
import com.tworabbitssoftware.foldmark.feature.settings.ClearOutcome
import com.tworabbitssoftware.foldmark.feature.settings.ClearPreview
import com.tworabbitssoftware.foldmark.feature.settings.DeleteDraftsOutcome
import com.tworabbitssoftware.foldmark.feature.settings.DraftsReport
import com.tworabbitssoftware.foldmark.feature.settings.SettingsActions
import com.tworabbitssoftware.foldmark.feature.settings.SettingsScreen
import com.tworabbitssoftware.foldmark.feature.settings.SettingsState
import com.tworabbitssoftware.foldmark.feature.settings.SettingsTags
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpNavigation
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpRoute
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpScreens
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpTags
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpTopicId
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkFonts
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.security.MessageDigest

/**
 * WO-26, the UI font Inter (NFR-25, the tokens): the app's own text is set in Inter, the four weights of the tokens are four static files, and the files in the app are
 * upstream's, unmodified. The licence row of Inter, which comes with the file (F-87), is checked here and in [HelpScreensTest].
 */
class InterFontTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** The words of the tests: place names, with the letters č ć đ š ž (R5-5). */
    private val words = "Čačak Ćuprija Đurđevdan Šabac Žabalj"

    private fun widthOf(measure: (String, TextStyle) -> Int, style: TextStyle) = measure(words, style)

    // ---------------------------------------------------------------- the family

    @Test fun theThemesTextStyleAndEveryStyleOfItsTypeScaleAreSetInInter() {
        var inside: FontFamily? = null
        var inter: FontFamily? = null
        var scale: List<FontFamily?> = emptyList()
        var roles: List<FontFamily?> = emptyList()
        var resolved: List<FontFamily?> = emptyList()
        var spacing: List<TextUnit> = emptyList()
        compose.setContent {
            FoldmarkTheme {
                inter = FoldmarkFonts.family
                inside = LocalTextStyle.current.fontFamily
                val t = MaterialTheme.typography
                scale = listOf(
                    t.displayLarge, t.displayMedium, t.displaySmall, t.headlineLarge, t.headlineMedium, t.headlineSmall, t.titleLarge, t.titleMedium, t.titleSmall,
                    t.bodyLarge, t.bodyMedium, t.bodySmall, t.labelLarge, t.labelMedium, t.labelSmall,
                ).map { it.fontFamily }
                spacing = listOf(
                    t.displayLarge, t.displayMedium, t.displaySmall, t.headlineLarge, t.headlineMedium, t.headlineSmall, t.titleLarge, t.titleMedium, t.titleSmall,
                    t.bodyLarge, t.bodyMedium, t.bodySmall, t.labelLarge, t.labelMedium, t.labelSmall,
                ).map { it.letterSpacing }
                val tokenRoles = listOf(FoldmarkType.emptyHeadline, FoldmarkType.dialogTitle, FoldmarkType.screenTitle, FoldmarkType.viewerFileName, FoldmarkType.listTitle, FoldmarkType.buttonLabel, FoldmarkType.buttonLabelSmall, FoldmarkType.body, FoldmarkType.secondary, FoldmarkType.caption, FoldmarkType.railLabel, FoldmarkType.overline)
                roles = tokenRoles.map { it.fontFamily }
                resolved = tokenRoles.map { LocalTextStyle.current.merge(it).fontFamily }
            }
        }
        compose.waitForIdle()
        assertEquals("the style a Text takes by default", inter, inside)
        assertEquals("all 15 styles of the type scale", List(15) { inter }, scale)
        // every role carries Inter itself (a role passed alone as Text(style = role) is not merged with the theme's style)
        assertEquals("a role of the tokens is set in Inter", List(12) { inter }, roles)
        assertEquals("and so is it when merged with the theme's style", List(12) { inter }, resolved)
        // the tokens of round 5: no extra letter spacing in the type scale (the overline, 0.06 em, is FoldmarkType.overline)
        assertEquals("every style of the type scale has letter spacing 0", List(15) { 0.sp }, spacing)
        assertEquals("the overline role keeps its 0.06 em", 0.06.em, FoldmarkType.overline.letterSpacing)
    }

    @Test fun theTextIsReallyDrawnInInterNotInThePhonesFont() {
        var inThemeWidth = 0
        var interWidth = 0
        var phoneWidth = 0
        compose.setContent {
            FoldmarkTheme {
                val inter = FoldmarkFonts.family
                val measurer = rememberTextMeasurer()
                val measure = { text: String, style: TextStyle -> measurer.measure(text, style).size.width }
                inThemeWidth = widthOf(measure, TextStyle(fontFamily = LocalTextStyle.current.fontFamily, fontSize = 18.sp)) // the family the theme gives a Text; the style also has Material letter spacing, which is not the family
                interWidth = widthOf(measure, TextStyle(fontFamily = inter, fontSize = 18.sp))
                phoneWidth = widthOf(measure, TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 18.sp))
            }
        }
        compose.waitForIdle()
        assertEquals("the theme's default text is as wide as Inter", interWidth, inThemeWidth)
        assertNotEquals("and Inter is not the phone's sans serif (it is wider or narrower)", phoneWidth, interWidth)
    }

    /**
     * The four weights of the tokens are four different faces, each heavier than the one before. Measured by the **ink** (how much of the picture the letters cover), not by the width of the text: Inter keeps the
     * widths of its weights almost equal, so on one phone Medium came out one pixel narrower than Regular (907 against 908) and a width test failed for a font that was right. The ink of a heavier weight is always more;
     * a weight that is only the regular file (with an imitation bold at 700) gives the same ink at 400 and 500. The typeface is the one Compose itself picks from the family for the weight (the path the text takes).
     */
    @Test fun theWeightsOfTheTokensAreFourDifferentFacesEachHeavierThanTheLast() {
        val resolver = androidx.compose.ui.text.font.createFontFamilyResolver(context)
        val inter = FoldmarkFonts.family
        val ink = HashMap<Int, Long>()
        for (weight in listOf(400, 500, 600, 700)) {
            val typeface = resolver.resolve(inter, FontWeight(weight), androidx.compose.ui.text.font.FontStyle.Normal, androidx.compose.ui.text.font.FontSynthesis.All).value as android.graphics.Typeface
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.typeface = typeface; textSize = 120f; color = android.graphics.Color.BLACK }
            val bitmap = android.graphics.Bitmap.createBitmap(1800, 220, android.graphics.Bitmap.Config.ALPHA_8)
            android.graphics.Canvas(bitmap).drawText(words, 10f, 150f, paint)
            val pixels = ByteArray(bitmap.byteCount)
            bitmap.copyPixelsToBuffer(java.nio.ByteBuffer.wrap(pixels))
            ink[weight] = pixels.sumOf { (it.toInt() and 0xFF).toLong() }
            bitmap.recycle()
        }
        assertTrue("ink of 400 < 500 < 600 < 700: $ink", ink.getValue(400) < ink.getValue(500) && ink.getValue(500) < ink.getValue(600) && ink.getValue(600) < ink.getValue(700))
    }

    /**
     * **Which file is drawn.** For each weight of the tokens, the width the phone measures for single letters with the typeface Compose picks for that weight (with font synthesis OFF, so that a weight made by the
     * platform out of another file cannot pass) is compared with the advance the weight's own static TTF says in its `hmtx` table (read from the resource, with no platform code: [TtfAdvances]). Single letters at
     * 1000 px: no kerning and no rounding to speak of. A file that is not the one drawn (the Regular file standing in for Medium, with or without a synthetic bold) is wider or narrower than that file's own advance.
     * The letters are chosen so that the four files differ from each other in them (checked here too), or the test would not say which file it is.
     */
    @Test fun eachWeightIsDrawnFromItsOwnFileAsItsOwnAdvanceWidthsSayWithNoSyntheticWeight() {
        val resolver = androidx.compose.ui.text.font.createFontFamilyResolver(context)
        val letters = "mnHoeaC\u010c"
        val size = 1000f
        val density = androidx.compose.ui.unit.Density(context.resources.displayMetrics.density, 1f)
        val expectedBy = HashMap<Int, List<Float>>()
        val report = StringBuilder()
        for ((weight, resource) in FoldmarkFonts.FILES) {
            val ttf = TtfAdvances(context.resources.openRawResource(resource).use { it.readBytes() })
            val expected = letters.map { ttf.advanceUnits(it.code) * size / ttf.unitsPerEm }
            expectedBy[weight] = expected
            val typeface = resolver.resolve(FoldmarkFonts.family, FontWeight(weight), androidx.compose.ui.text.font.FontStyle.Normal, androidx.compose.ui.text.font.FontSynthesis.None).value as android.graphics.Typeface
            val paint = android.graphics.Paint().apply { this.typeface = typeface; textSize = size }
            val measurer = androidx.compose.ui.text.TextMeasurer(resolver, density, androidx.compose.ui.unit.LayoutDirection.Ltr, 8)
            letters.forEachIndexed { i, letter ->
                val measured = paint.measureText(letter.toString())
                report.append("w=$weight '$letter': file says ${"%.1f".format(expected[i])}, Paint measures ${"%.1f".format(measured)}\n")
                assertEquals("weight $weight, letter '$letter': the advance of the typeface Compose picks against its own file's\n$report", expected[i], measured, 2f)
                // and the way the screens measure text: a Compose layout of the letter, synthesis off
                val composeWidth = measurer.measure(letter.toString(), TextStyle(fontFamily = FoldmarkFonts.family, fontWeight = FontWeight(weight), fontSynthesis = androidx.compose.ui.text.font.FontSynthesis.None, fontSize = (size / density.density).sp)).size.width
                assertEquals("weight $weight, letter '$letter': Compose's layout against the file's own advance (width $composeWidth)\n$report", expected[i], composeWidth.toFloat(), 2.5f)
            }
        }
        // the numbers, for the evidence of a run (the run script keeps this folder)
        val dir = java.io.File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
        java.io.File(dir, "inter-advances-vs-hmtx.txt").writeText("density ${density.density}; letters '$letters' at ${size.toInt()} px\n$report")
        // the four files differ from each other in these letters, so that agreeing with the file says which file it is
        for ((a, b) in listOf(400 to 500, 500 to 600, 600 to 700, 400 to 700)) {
            val apart = letters.indices.count { kotlin.math.abs(expectedBy.getValue(a)[it] - expectedBy.getValue(b)[it]) > 3f }
            assertTrue("the files of $a and $b differ in at least 3 of the letters (else this test cannot tell them apart): $expectedBy", apart >= 3)
        }
    }

    // ---------------------------------------------------------------- the screens

    private fun styleOf(tag: String): FontFamily? {
        val results = ArrayList<TextLayoutResult>()
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.firstOrNull()?.layoutInput?.style?.fontFamily
    }

    private fun styleOfText(text: String): FontFamily? {
        val results = ArrayList<TextLayoutResult>()
        compose.onNode(androidx.compose.ui.test.hasText(text), useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.firstOrNull()?.layoutInput?.style?.fontFamily
    }

    private class NoActions : SettingsActions {
        override fun setRememberPosition(on: Boolean) {}
        override fun setKeepScreenOn(on: Boolean) {}
        override fun setDefaultZoom(zoom: DefaultZoom) {}
        override fun setAskBeforeLinks(on: Boolean) {}
        override suspend fun deleteSavedSignatures() = true
        override fun setDrawWithStylusOnly(on: Boolean) {}
        override fun setAuthorName(text: String) {}
        override fun setSaveAutomatically(on: Boolean) {}
        override fun setRememberRecent(on: Boolean) {}
        override fun setColourMode(mode: ColourMode) {}
        override fun setColourTheme(theme: ColourTheme) {}
        override suspend fun clearPreview() = ClearPreview(0, 0)
        override suspend fun clearRecent() = ClearOutcome(0, 0)
        override suspend fun drafts() = DraftsReport(emptyList())
        override suspend fun deleteAllDrafts() = DeleteDraftsOutcome(0, 0, 0)
        override fun resetAll() {}
    }

    @Test fun theTitlesOfSettingsAndHelpAreDrawnInInterInLightAndInDark() {
        val navigation = HelpNavigation().also { it.open(HelpRoute.Topics) }
        var dark by mutableStateOf(false)
        var onSettings by mutableStateOf(true)
        var inter: FontFamily? = null
        compose.setContent {
            FoldmarkTheme(darkTheme = dark) {
                inter = FoldmarkFonts.family
                if (onSettings) SettingsScreen(SettingsState(), NoActions(), onBack = {}, showDrafts = false, onShowDrafts = {}) else HelpScreens(navigation, app().helpEnvironment)
            }
        }
        compose.waitForIdle()
        for (isDark in listOf(false, true)) {
            compose.runOnUiThread { dark = isDark; onSettings = true }
            compose.waitForIdle()
            assertEquals("the title of Settings (dark=$isDark)", inter, styleOf(SettingsTags.TITLE))
            compose.runOnUiThread { onSettings = false }
            compose.waitForIdle()
            assertEquals("the title of Help (dark=$isDark)", inter, styleOf(HelpTags.TITLE))
            assertEquals("a topic row of Help (dark=$isDark)", inter, styleOfText("Save and recover"))
        }
    }

    // ---------------------------------------------------------------- the file

    @Test fun theFontFilesInTheAppAreUpstreamsFilesUnmodified() {
        // Inter 4.1's own release (github.com/rsms/inter, extras/ttf), byte for byte: the size and the SHA-256 of each (in the evidence)
        val expected = mapOf(
            400 to (411_640 to "40d692fce188e4471e2b3cba937be967878f631ad3ebbbdcd587687c7ebe0c82"),
            500 to (417_300 to "97ad806f526e41546d46365bb3a393145f75b7b1568913db74549ad8b8dba872"),
            600 to (419_744 to "78a843fade9d4612a5567302fb595b56976eb5fcebf4fea5a5912d638bafcde3"),
            700 to (420_428 to "288316099b1e0a47a4716d159098005eef7c0066921f34e3200393dbdb01947f"),
        )
        assertEquals("a file for each weight of the tokens", expected.keys, FoldmarkFonts.FILES.keys)
        for ((weight, resource) in FoldmarkFonts.FILES) {
            val file = context.resources.getResourceEntryName(resource) // res/font/<entry>.ttf
            val bytes = context.resources.openRawResource(resource).use { it.readBytes() }
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            assertEquals("$file (weight $weight): upstream's size", expected.getValue(weight).first, bytes.size)
            assertEquals("$file (weight $weight): upstream's SHA-256", expected.getValue(weight).second, sha)
        }
    }

    /** What [barTitleView] found: the view, or null with what the window has ([seen]), to say in the failure or the skip. */
    private class BarTitle(val view: android.widget.TextView?, val seen: String)

    /**
     * The text view the framework's action bar draws its title in, found without any framework id (the bar's own ids are private, and a maker's build can arrange the bar its own way): the Android
     * `TextView`s of the window that say the Activity's own title (the screens are Compose, which has no `TextView`), and of those the one that is shown and sits inside the bar (a `Toolbar`, or a view whose
     * class says ActionBar). The title is the bar's own (`actionBar.title`, else the Activity's): it is "Foldmark" in the debug build and "Foldmark (test)" in the tested phoneTest build. Looking for the
     * literal "Foldmark" found nothing on every real phone of Test Lab days 2 and 3, which all ran the tested build (tk-a1e81814824e; lesson kn-fce8449fea2e).
     */
    /** What the framework's bar says: its own title, else the Activity's. */
    private fun expectedTitle(activity: android.app.Activity): String = (activity.actionBar?.title ?: activity.title).toString()

    private fun barTitleView(activity: android.app.Activity): BarTitle {
        val found = ArrayList<android.widget.TextView>()
        fun walk(view: android.view.View) {
            if (view is android.widget.TextView && view.text.toString() == expectedTitle(activity)) found += view
            if (view is android.view.ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(activity.window.decorView)
        val shown = found.filter { it.isShown }
        val inBar = shown.filter { view -> generateSequence(view.parent) { it.parent }.any { it is android.widget.Toolbar || it.javaClass.name.contains("ActionBar") } }
        val view = inBar.singleOrNull() ?: shown.singleOrNull()
        val seen = "TextViews that say '${expectedTitle(activity)}': ${found.size} (${found.joinToString { "${it.javaClass.name} shown=${it.isShown} parent=${it.parent?.javaClass?.name}" }}); " +
            "shown ${shown.size}, in the bar ${inBar.size}; the action bar: ${activity.actionBar?.let { "${it.javaClass.name} showing=${it.isShowing} title=${it.title}" } ?: "none"}"
        return BarTitle(view, seen)
    }

    /**
     * The framework's title bar ("Foldmark" over Home) is drawn in Inter at 600. The review of round 2 found that the Activity's title carried Inter while the bar drew another font (the code that colours the
     * bar wrote the title again); so this reads the TEXT VIEW OF THE BAR: its typeface is Inter at weight 600 (not the platform's), after the launch, after the bar's colours were set again, and after a
     * recreate (a rotation). **The family and the weight are compared, not the typeface object:** a Galaxy Z Flip6 gave weight 600 in another object. The family is told by the title's drawn width, which is Inter's and not
     * the phone's own. (A maker's theme that draws the title at 700, as a Galaxy A05s did, is overridden by the weight pinned in `themes.xml`.)
     */
    @Test fun theFrameworkTitleBarsTitleIsDrawnInInterSemiBoldAfterTheLaunchAndAfterARecreate() {
        androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // a picture of the bar FIRST, for the evidence (a person looks at it): a phone that fails the checks below still shows what it drew
            fun picture(name: String) {
                val dir = java.io.File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
                InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { bitmap ->
                    java.io.File(dir, name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
                }
            }
            fun check(what: String) {
                compose.waitForIdle()
                var bar: BarTitle? = null
                scenario.onActivity { bar = barTitleView(it) }
                val title = bar!!
                if (title.view == null) {
                    // a real phone whose maker draws the bar another way is skipped, naming the phone; on the team's emulators a missing title view is still a failure
                    org.junit.Assume.assumeTrue(
                        "$what: no title view of the framework bar found on ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (Android ${android.os.Build.VERSION.RELEASE}): ${title.seen}", DeviceKind.isEmulator,
                    )
                    throw AssertionError("$what: the bar has its title view (${title.seen})")
                }
                var seen = ""
                scenario.onActivity { activity ->
                    val view = barTitleView(activity).view
                    assertTrue("$what: the bar still has its title view", view != null)
                    val typeface = view!!.typeface
                    val inter = activity.resources.getFont(FoldmarkFonts.FILES.getValue(600))
                    fun width(face: android.graphics.Typeface) = android.graphics.Paint(view.paint).apply { this.typeface = face }.measureText(view.text.toString())
                    val drawn = width(typeface)
                    val interWidth = width(inter)
                    val phoneWidth = width(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false))
                    seen = "text=${view.text} weight=${typeface.weight} width=$drawn (Inter $interWidth, the phone's font $phoneWidth) typeface=$typeface"
                    assertEquals("$what: the bar says the Activity's title ($seen)", expectedTitle(activity), view.text.toString())
                    assertTrue("$what: and that title is the app's name ($seen)", view.text.toString().startsWith("Foldmark"))
                    assertEquals("$what: weight 600 ($seen)", 600, typeface.weight)
                    assertEquals("$what: the bar's title is drawn in Inter: it is as wide as Inter SemiBold ($seen)", interWidth, drawn, 0.5f)
                    assertNotEquals("$what: and not as wide as the phone's own font ($seen)", phoneWidth, drawn, 0.5f)
                }
            }
            compose.waitForIdle()
            picture("title-bar-inter.png")
            check("after the launch")
            scenario.recreate()
            compose.waitForIdle()
            picture("title-bar-inter-after-a-recreate.png")
            check("after a recreate")
        }
    }

    /** MIN-2 of round 3: a role passed alone as `Text(style = role)` is not merged with the theme's style, so it must carry Inter itself: drawn, it is as wide as Inter and not as wide as the phone's font. */
    @Test fun aRolePassedAloneAsTheStyleOfATextIsDrawnInInter() {
        var role = 0
        var interWidth = 0
        var phoneWidth = 0
        compose.setContent {
            FoldmarkTheme {
                androidx.compose.material3.Text(words, style = FoldmarkType.screenTitle, onTextLayout = { role = it.size.width })
                val measurer = rememberTextMeasurer()
                val style = FoldmarkType.screenTitle
                interWidth = measurer.measure(words, TextStyle(fontFamily = FoldmarkFonts.family, fontSize = style.fontSize, fontWeight = style.fontWeight)).size.width
                phoneWidth = measurer.measure(words, TextStyle(fontFamily = FontFamily.SansSerif, fontSize = style.fontSize, fontWeight = style.fontWeight)).size.width
            }
        }
        compose.waitForIdle()
        assertTrue("the text was laid out", role > 0)
        assertEquals("Text(style = role) is as wide as Inter at the role's size and weight", interWidth, role)
        assertNotEquals("and not as wide as the phone's font", phoneWidth, role)
    }

    @Test fun theBuildSaysInterIsInTheAppSoItsLicenceRowShows() {
        val fonts = runBlocking { app().helpEnvironment.bundledFonts() }
        assertTrue("the build found Inter's file: $fonts", "inter" in fonts)
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.SignatureKind
import com.tworabbitssoftware.foldmark.core.model.SignatureStore
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import com.tworabbitssoftware.foldmark.feature.sign.PlaceOutcome
import com.tworabbitssoftware.foldmark.feature.sign.SignNotice
import com.tworabbitssoftware.foldmark.feature.sign.SignScreen
import com.tworabbitssoftware.foldmark.feature.sign.SignTags
import com.tworabbitssoftware.foldmark.feature.sign.SignTarget
import com.tworabbitssoftware.foldmark.feature.sign.SignaturePlacer
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * S-07 (the pad: Draw and Type), SH-08 (the picker), D-16 (the one-time note) and what follows Done (F-51, F-55, WO-23), over a real open document. **Placing is behind a seam** (`app.signaturePlacer`,
 * WO-22's call): these tests give it a recording placer and check what it is asked to place. Flow 7's signing part with TalkBack only is the typed path: nothing here draws.
 */
@RunWith(AndroidJUnit4::class)
class SigningInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in about 20 s, not after the guard's 300 s (the reviewer's trace
     * rq-2bb98b64865c; this class runs on its own and inside AccessibilityAuditM7bRealScreensTest). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private class Recorder(var outcome: PlaceOutcome = PlaceOutcome.Placed) : SignaturePlacer {
        val placed = java.util.concurrent.CopyOnWriteArrayList<Pair<SignatureArt, SignTarget>>()

        override suspend fun place(art: SignatureArt, target: SignTarget): PlaceOutcome {
            placed += art to target
            return outcome
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, millis: Long = SIGNING_WAIT_MILLIS, condition: () -> Boolean) =
        compose.waitLogged(what, millis, onTimeout = { saveScreenshot("fail-" + what.replace(Regex("[^A-Za-z0-9]+"), "-").take(40)) }, condition = condition)

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun withDocument(placer: SignaturePlacer = Recorder(), block: () -> Unit) {
        app().signaturePlacer = placer
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            block()
        }
    }

    private fun startSigning(label: String? = "page 1") {
        onMain { app().signing.open(SignTarget(label)) }
    }

    private fun drawAStroke() {
        compose.onNodeWithTag(SignTags.CANVAS).performTouchInput { swipe(Offset(width * 0.1f, height * 0.5f), Offset(width * 0.8f, height * 0.3f), 300) }
        waitFor("the stroke") { compose.onNodeWithTag(SignTags.DONE).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) == null }
    }

    private fun description(tag: String): String? = compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")

    private fun disabled(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) != null

    private fun selected(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) == true

    /** A control of a sheet that scrolls: brought into view (the keyboard may cover the rest), then clicked. */
    private fun androidx.compose.ui.test.SemanticsNodeInteraction.scrollAndClick() {
        runCatching { performScrollTo() }
        performClick()
    }

    /** Why a style is unavailable: the reason is the card's state description (the reason's own text is merged into the card). */
    private fun reasonOf(style: TypeStyle): String? = compose.onNodeWithTag(SignTags.style(style)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun typeName(name: String) {
        compose.onNodeWithTag(SignTags.TAB_TYPE).scrollAndClick()
        waitFor("the Type pane") { present(SignTags.NAME) }
        compose.onNodeWithTag(SignTags.NAME).performTextInput(name)
    }

    private fun text(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()

    private fun store(): SignatureStore = app().signatureStore

    // ---------------------------------------------------------------- the pad opens, Draw

    @Test fun withNoSavedSignatureSignOpensThePadAtOnceAndAnEmptyPadCannotBeFinished() {
        withDocument {
            startSigning()
            waitFor("S-07") { present(SignTags.PAD) && present(SignTags.CANVAS) }
            assertTrue("Done is unavailable on an empty pad", disabled(SignTags.DONE))
            assertEquals("Signing pad, empty. Sign with a finger or stylus, or use the Type tab.", description(SignTags.CANVAS))
            assertTrue("Undo stroke and Clear are unavailable too", disabled(SignTags.UNDO) && disabled(SignTags.CLEAR))
            compose.onNodeWithText("For page 1").assertExists()
            assertTrue("the inline note: a picture, not a certificate signature", text(SignTags.PICTURE_NOTE).isNotBlank() || compose.onNodeWithText("It is not a certificate-based digital signature.", substring = true).fetchSemanticsNode() != null)
        }
    }

    @Test fun aStrokeMakesDoneAvailableUndoAndClearWork() {
        withDocument {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            drawAStroke()
            assertEquals("Signing pad, 1 stroke drawn.", description(SignTags.CANVAS))
            assertFalse(disabled(SignTags.UNDO))
            drawAStroke()
            assertEquals("Signing pad, 2 strokes drawn.", description(SignTags.CANVAS))
            compose.onNodeWithTag(SignTags.UNDO).scrollAndClick()
            waitFor("one stroke") { description(SignTags.CANVAS) == "Signing pad, 1 stroke drawn." }
            compose.onNodeWithTag(SignTags.CLEAR).scrollAndClick()
            waitFor("an empty pad") { disabled(SignTags.DONE) }
            assertEquals("Signing pad, empty. Sign with a finger or stylus, or use the Type tab.", description(SignTags.CANVAS))
        }
    }

    @Test fun doneWithADrawingShowsD16ThenPlacesItSelectedAndKeepsItForNextTime() {
        val placer = Recorder()
        withDocument(placer) {
            startSigning("“Tenant’s signature” on page 12")
            waitFor("S-07") { present(SignTags.CANVAS) }
            drawAStroke()
            assertTrue("\"Save this signature for next time\" is ticked at first", compose.onNodeWithTag(SignTags.SAVE_BOX).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState).toString() == "On")
            compose.onNodeWithTag(SignTags.DONE).scrollAndClick()
            waitFor("D-16") { present(SignTags.ABOUT) }
            waitFor("the words of D-16") { present(SignTags.ABOUT_TITLE) && present(SignTags.ABOUT_BODY) }
            assertEquals("About drawn signatures", text(SignTags.ABOUT_TITLE))
            assertEquals("This places a picture of your signature. It is not a certificate-based digital signature.", text(SignTags.ABOUT_BODY))
            assertTrue("nothing is placed before OK", placer.placed.isEmpty())
            compose.onNodeWithTag(SignTags.ABOUT_OK).scrollAndClick()
            waitFor("the signature to be placed") { placer.placed.size == 1 }
            assertTrue(placer.placed.single().first is SignatureArt.Drawn)
            assertEquals("“Tenant’s signature” on page 12", placer.placed.single().second.label)
            waitFor("it to be kept") { store().list().size == 1 }
            assertEquals(SignatureKind.Signature, store().list().single().kind)
            assertTrue("the note is marked seen", app().home.prefs.drawnSignatureNoteSeen)
            assertTrue(File(app().filesDir, "signatures").listFiles().orEmpty().any { it.name.endsWith(".sig") })
        }
    }

    @Test fun d16ShowsOnlyOnceAndLearnMoreOpensHelp() {
        val placer = Recorder()
        withDocument(placer) {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            drawAStroke()
            compose.onNodeWithTag(SignTags.DONE).scrollAndClick()
            waitFor("D-16") { present(SignTags.ABOUT) }
            compose.onNodeWithTag(SignTags.ABOUT_LEARN_MORE).scrollAndClick()
            waitFor("it to be placed") { placer.placed.size == 1 }
            waitFor("Help to open") { app().help.shown }
            onMain { app().help.close() }
            // the second signature, typed: no note
            startSigning()
            waitFor("SH-08 (one is saved)") { present(SignTags.PICKER) }
            compose.onNodeWithTag(SignTags.PICKER_NEW).scrollAndClick()
            waitFor("S-07") { present(SignTags.CANVAS) }
            typeName("Valjevo")
            waitFor("Done") { !disabled(SignTags.DONE) }
            compose.onNodeWithTag(SignTags.DONE).scrollAndClick()
            waitFor("the second one to be placed") { placer.placed.size == 2 }
            assertFalse("D-16 does not come again", present(SignTags.ABOUT))
        }
    }

    @Test fun cancelAndTheCloseButtonKeepAndPlaceNothing() {
        val placer = Recorder()
        withDocument(placer) {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            drawAStroke()
            compose.onNodeWithTag(SignTags.CANCEL).scrollAndClick()
            waitFor("S-07 to go") { !present(SignTags.PAD) }
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            compose.onNodeWithTag(SignTags.PAD_CLOSE).scrollAndClick()
            waitFor("S-07 to go") { !present(SignTags.PAD) }
            assertTrue(placer.placed.isEmpty() && store().list().isEmpty())
            assertFalse(app().home.prefs.drawnSignatureNoteSeen)
        }
    }

    // ---------------------------------------------------------------- Type (F-55)

    @Test fun aNameWithCAcuteAndDStrokeMakesHomemadeAppleUnavailableWithTheReasonAndTheNameIsDrawnInOneStyle() {
        val placer = Recorder()
        app().home.prefs.drawnSignatureNoteSeen = true
        withDocument(placer) {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            typeName("Čačak Ćuprija")
            waitFor("the styles") { present(SignTags.style(TypeStyle.HomemadeApple)) }
            waitFor("the reason") { reasonOf(TypeStyle.HomemadeApple) != null }
            assertEquals("This style doesn't have these letters: Č, č, Ć", reasonOf(TypeStyle.HomemadeApple))
            assertTrue("Homemade Apple is unavailable", disabled(SignTags.style(TypeStyle.HomemadeApple)))
            assertFalse(disabled(SignTags.style(TypeStyle.DancingScript)) || disabled(SignTags.style(TypeStyle.Caveat)))
            assertTrue("the first style that has every letter is chosen", selected(SignTags.style(TypeStyle.DancingScript)))
            compose.onNodeWithTag(SignTags.style(TypeStyle.Caveat)).scrollAndClick()
            waitFor("Caveat selected") { selected(SignTags.style(TypeStyle.Caveat)) }
            compose.onNodeWithTag(SignTags.DONE).scrollAndClick()
            waitFor("placed") { placer.placed.size == 1 }
            assertEquals(SignatureArt.Typed("Čačak Ćuprija", TypeStyle.Caveat), placer.placed.single().first)
        }
    }

    @Test fun aCyrillicNameLeavesCaveatAsTheOnlyStyleAndSelectsIt() {
        withDocument {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            typeName("Шабац")
            waitFor("the styles") { present(SignTags.style(TypeStyle.Caveat)) }
            waitFor("Caveat selected") { selected(SignTags.style(TypeStyle.Caveat)) }
            assertTrue(disabled(SignTags.style(TypeStyle.DancingScript)) && disabled(SignTags.style(TypeStyle.HomemadeApple)))
            assertNotNull(reasonOf(TypeStyle.DancingScript))
        }
    }

    @Test fun aGreekPlaceNameLeavesEveryStyleSelectableAndShowsTheOpenSansNote() {
        withDocument {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            typeName("Kalamata Καλαμάτα")
            waitFor("the note") { present(SignTags.NOTE_NO_STYLE) }
            for (style in TypeStyle.entries) assertFalse("$style stays selectable", disabled(SignTags.style(style)))
            compose.onNodeWithText("No handwriting style has every letter of this name", substring = true).assertExists()
            assertFalse("a name that can be placed", disabled(SignTags.DONE))
        }
    }

    @Test fun aJapaneseNameListsTheLettersWithTheOfferToRemoveThemAndDoneWaitsForThat() {
        val placer = Recorder()
        app().home.prefs.drawnSignatureNoteSeen = true
        withDocument(placer) {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            typeName("Lijiang 丽江")
            waitFor("the note") { present(SignTags.NOTE_NO_FONT) }
            compose.onNodeWithText("No font in Foldmark has", substring = true).assertExists()
            assertTrue("Done waits: nothing is placed with letters missing", disabled(SignTags.DONE))
            compose.onNodeWithTag(SignTags.REMOVE_LETTERS).scrollAndClick()
            waitFor("Done") { !disabled(SignTags.DONE) }
            assertFalse(present(SignTags.NOTE_NO_FONT))
            compose.onNodeWithTag(SignTags.DONE).scrollAndClick()
            waitFor("placed") { placer.placed.size == 1 }
            assertEquals("Lijiang", (placer.placed.single().first as SignatureArt.Typed).text)
        }
    }

    @Test fun drawInsteadSwitchesToTheDrawPane() {
        withDocument {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            typeName("丽江")
            waitFor("the note") { present(SignTags.DRAW_INSTEAD) }
            compose.onNodeWithTag(SignTags.DRAW_INSTEAD).scrollAndClick()
            waitFor("the pad") { present(SignTags.CANVAS) }
        }
    }

    @Test fun aTalkBackOnlyTypedSignatureNeedsNoDrawingAndEveryControlOnItsPathHasAName() {
        val placer = Recorder()
        withDocument(placer) {
            startSigning("“Tenant’s signature” on page 12")
            waitFor("S-07") { present(SignTags.PAD) }
            // every control on the path has a spoken name and a role: the tabs, the field, the three styles, the box, Cancel and Done
            for (tag in listOf(SignTags.TAB_DRAW, SignTags.TAB_TYPE)) assertEquals(Role.Tab, compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
            compose.onNodeWithTag(SignTags.TAB_TYPE).scrollAndClick()
            waitFor("the Type pane") { present(SignTags.NAME) }
            assertEquals("Type your name", description(SignTags.NAME))
            compose.onNodeWithTag(SignTags.NAME).performTextInput("Valjevo Jagodina")
            for (style in TypeStyle.entries) {
                waitFor("$style") { present(SignTags.style(style)) }
                val spoken = description(SignTags.style(style)).orEmpty()
                assertTrue("a style is read with its name and the name typed: '$spoken'", spoken.endsWith("Valjevo Jagodina") && spoken.contains("style"))
                assertEquals(Role.RadioButton, compose.onNodeWithTag(SignTags.style(style)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
            }
            assertEquals("Save this signature for next time", description(SignTags.SAVE_BOX))
            compose.onNodeWithTag(SignTags.style(TypeStyle.Caveat)).scrollAndClick()
            compose.onNodeWithTag(SignTags.DONE).scrollAndClick()
            waitFor("D-16") { present(SignTags.ABOUT) }
            compose.onNodeWithTag(SignTags.ABOUT_OK).scrollAndClick()
            waitFor("placed") { placer.placed.size == 1 }
            assertEquals("a typed signature, placed with no stroke drawn", SignatureArt.Typed("Valjevo Jagodina", TypeStyle.Caveat), placer.placed.single().first)
        }
    }

    // ---------------------------------------------------------------- SH-08 and the saved ones

    private fun saveOne(art: SignatureArt, kind: SignatureKind = SignatureKind.Signature) {
        store().save(kind, art)
    }

    @Test fun withSavedSignaturesSignOpensThePickerAndAPickedOnePlacesTheSameArt() {
        val placer = Recorder()
        app().home.prefs.drawnSignatureNoteSeen = true
        val art = SignatureArt.Typed("Čačak Ćuprija", TypeStyle.DancingScript)
        saveOne(art)
        saveOne(SignatureArt.Drawn(listOf(listOf(com.tworabbitssoftware.foldmark.core.model.StrokePoint(10f, 10f), com.tworabbitssoftware.foldmark.core.model.StrokePoint(300f, 200f)))), SignatureKind.Initials)
        withDocument(placer) {
            startSigning("“Tenant’s signature” on page 12")
            waitFor("SH-08") { present(SignTags.PICKER) }
            compose.onNodeWithText("Choose a signature").assertExists()
            compose.onNodeWithText("It will fit inside “Tenant’s signature” on page 12").assertExists()
            compose.onNodeWithText("Saved signatures stay in this app's private storage and aren't included in phone backups.").assertExists()
            assertEquals(2, app().signing.saved.size)
            val typed = store().list().first { it.art is SignatureArt.Typed }
            assertTrue(description(SignTags.saved(typed.id)).orEmpty().startsWith("Typed signature, Added "))
            val initials = store().list().first { it.kind == SignatureKind.Initials }
            assertTrue(description(SignTags.saved(initials.id)).orEmpty().startsWith("Initials, Added "))
            compose.onNodeWithTag(SignTags.saved(typed.id)).scrollAndClick()
            waitFor("placed") { placer.placed.size == 1 }
            assertEquals(art, placer.placed.single().first)
            assertEquals("a saved one is not saved twice", 2, store().list().size)
        }
    }

    @Test fun newSignatureInThePickerOpensThePadAndManageOpensSettingsSavedSignatures() {
        saveOne(SignatureArt.Typed("Zabalj", TypeStyle.Caveat))
        withDocument {
            startSigning()
            waitFor("SH-08") { present(SignTags.PICKER) }
            compose.onNodeWithTag(SignTags.PICKER_NEW).scrollAndClick()
            waitFor("S-07") { present(SignTags.CANVAS) }
            compose.onNodeWithTag(SignTags.CANCEL).scrollAndClick()
            waitFor("S-07 to go") { !present(SignTags.PAD) }
            startSigning()
            waitFor("SH-08") { present(SignTags.PICKER) }
            compose.onNodeWithTag(SignTags.PICKER_MANAGE).scrollAndClick()
            waitFor("Manage") { present(com.tworabbitssoftware.foldmark.feature.sign.ManageTags.PAGE) }
        }
    }

    // ---------------------------------------------------------------- what Done tells when keeping or placing goes wrong

    @Test fun aSignatureThatCannotBeKeptIsStillPlacedAndThePersonIsTold() {
        val placer = Recorder()
        app().home.prefs.drawnSignatureNoteSeen = true
        File(app().filesDir, "signatures").also { it.deleteRecursively() }.writeText("a file where the folder should be: nothing can be kept")
        withDocument(placer) {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            drawAStroke()
            compose.onNodeWithTag(SignTags.DONE).scrollAndClick()
            waitFor("placed anyway") { placer.placed.size == 1 }
            waitFor("the notice") { present(SignTags.NOTICE) }
            compose.onNodeWithText("This signature was placed, but it couldn't be kept for next time.").assertExists()
            compose.onNodeWithTag(SignTags.NOTICE_OK).scrollAndClick()
            waitFor("the notice to go") { !present(SignTags.NOTICE) }
        }
    }

    @Test fun aSixthSignatureIsPlacedAndThePersonIsToldTheStoreIsFull() {
        val placer = Recorder()
        app().home.prefs.drawnSignatureNoteSeen = true
        repeat(SignatureStore.MAX_SAVED) { saveOne(SignatureArt.Typed("Zabalj $it", TypeStyle.Caveat)) }
        withDocument(placer) {
            startSigning()
            waitFor("SH-08") { present(SignTags.PICKER) }
            compose.onNodeWithTag(SignTags.PICKER_NEW).scrollAndClick()
            waitFor("S-07") { present(SignTags.CANVAS) }
            drawAStroke()
            compose.onNodeWithTag(SignTags.DONE).scrollAndClick()
            waitFor("placed anyway") { placer.placed.size == 1 }
            waitFor("the notice") { present(SignTags.NOTICE) }
            compose.onNodeWithText("You already keep 5", substring = true).assertExists()
            assertEquals(5, store().list().size)
        }
    }

    @Test fun whenNothingCanPlaceYetThePersonIsToldAndTheSignatureIsStillKept() {
        app().home.prefs.drawnSignatureNoteSeen = true
        withDocument(com.tworabbitssoftware.foldmark.feature.sign.UnavailablePlacer) {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            typeName("Valjevo")
            compose.onNodeWithTag(SignTags.DONE).scrollAndClick()
            waitFor("the notice") { present(SignTags.NOTICE) }
            compose.onNodeWithText("placing signatures on a page isn't available yet", substring = true).assertExists()
            waitFor("kept") { store().list().size == 1 }
            assertEquals(SignNotice.CannotPlaceYet, app().signing.notice)
        }
    }

    // ---------------------------------------------------------------- the bundled fonts

    @Test fun theBundledFontFilesAreTheUpstreamFilesByteForByte() {
        val pins = mapOf(
            "dancing_script" to ("21808625578fe8d8cd10cb684be546dca077b27cd03a53a2f1ec11dc743c924c" to 133636),
            "caveat" to ("0bdb6b660482d31531b3945849fba5916b3ef8695da7024a9e6b9ee3c4157988" to 403648),
            "homemade_apple" to ("dd1baaca3cde1b1f8415aed3b0aea6808655c9d9ca5a99c7282d9accc16c1a58" to 110004),
            "open_sans" to ("36643644f318a812aab2d2ed3bb98f8cf0872527f835fe9398d95fe6b9adb878" to 532636),
        )
        val resources = app().resources
        val source = com.tworabbitssoftware.foldmark.feature.sign.ResourceFontSource(app())
        for ((name, pin) in pins) {
            val id = resources.getIdentifier(name, "font", app().packageName)
            assertTrue("$name is a font resource", id != 0)
            val bytes = source.bytesOf(id)
            assertEquals("$name: size", pin.second, bytes.size)
            val sha = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            assertEquals("$name: SHA-256", pin.first, sha)
        }
    }

    @Test fun theLicenceScreenListsTheFourFontsNowThatTheirFilesAreInTheApp() {
        val fonts = kotlinx.coroutines.runBlocking { app().helpEnvironment.bundledFonts() }
        assertTrue("the four fonts of F-55 are listed: $fonts", fonts.containsAll(listOf("dancing-script", "caveat", "homemade-apple", "open-sans")))
    }

    @Test fun theDeviceReadsTheSameLettersTheSpecSays() {
        val set = com.tworabbitssoftware.foldmark.feature.sign.ResourceFontSource(app()).load()
        assertFalse("Homemade Apple lacks ć", set.styles.getValue(TypeStyle.HomemadeApple).has('ć'.code))
        assertTrue("Dancing Script and Caveat have ć", set.styles.getValue(TypeStyle.DancingScript).has('ć'.code) && set.styles.getValue(TypeStyle.Caveat).has('ć'.code))
        assertTrue("Caveat has Cyrillic", set.styles.getValue(TypeStyle.Caveat).has('Ж'.code))
        assertTrue("Open Sans has Greek", set.fallback.has('λ'.code))
    }

    // ---------------------------------------------------------------- the backup rules (F-51: excluded from backups)

    @Test fun theBackupRulesExcludeTheSavedSignaturesFromCloudBackupAndDeviceTransfer() {
        val context = instrumentation.targetContext
        assertEquals("backup is off for the whole app", 0, context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP)
        fun excludes(resource: Int, section: String?): List<Pair<String, String>> {
            val parser = context.resources.getXml(resource)
            val out = ArrayList<Pair<String, String>>()
            var inSection = section == null
            var event = parser.eventType
            while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (event == org.xmlpull.v1.XmlPullParser.START_TAG) {
                    if (section != null && parser.name == section) inSection = true
                    if (inSection && parser.name == "exclude") out += (parser.getAttributeValue(null, "domain") ?: "") to (parser.getAttributeValue(null, "path") ?: "")
                    if (parser.name == "include") out += "INCLUDE" to (parser.getAttributeValue(null, "path") ?: "")
                }
                if (event == org.xmlpull.v1.XmlPullParser.END_TAG && section != null && parser.name == section) inSection = false
                event = parser.next()
            }
            return out
        }
        val idCloud = context.resources.getIdentifier("data_extraction_rules", "xml", context.packageName)
        val idFull = context.resources.getIdentifier("backup_rules", "xml", context.packageName)
        val files = mapOf(
            "cloud backup (Android 12 and later)" to excludes(idCloud, "cloud-backup"),
            "device transfer (Android 12 and later)" to excludes(idCloud, "device-transfer"),
            "full backup (Android 11 and earlier)" to excludes(idFull, null),
        )
        for ((what, list) in files) {
            assertTrue("$what excludes the signatures folder by name: $list", ("file" to "signatures") in list)
            assertTrue("$what still excludes every file of the app: $list", ("file" to ".") in list)
            assertTrue("$what includes nothing: $list", list.none { it.first == "INCLUDE" })
        }
        // and the store really keeps its files in the folder the rules name (files/signatures)
        saveOne(SignatureArt.Typed("Zabalj", TypeStyle.Caveat))
        val folder = File(context.filesDir, "signatures")
        assertTrue("the saved signature is a file of files/signatures", folder.listFiles().orEmpty().any { it.name.endsWith(".sig") })
        assertNotNull(store().list().singleOrNull())
    }

    // ---------------------------------------------------------------- accessibility (the Accessibility Test Framework, Android 14 and later)

    private fun checkAccessibilityOf(tag: String) {
        if (android.os.Build.VERSION.SDK_INT < ACCESSIBILITY_CHECKS_FROM_API) return
        compose.enableAccessibilityChecks()
        try {
            compose.onNodeWithTag(tag).tryPerformAccessibilityChecks()
        } catch (e: Throwable) {
            runCatching { dumpWindow(instrumentation.uiAutomation.rootInActiveWindow, 0) }
            throw e
        }
    }

    private fun dumpWindow(node: android.view.accessibility.AccessibilityNodeInfo?, depth: Int) {
        if (node == null) return
        val bounds = android.graphics.Rect()
        node.getBoundsInScreen(bounds)
        android.util.Log.i("SIGN-ATF", "${" ".repeat(depth)}${node.className} $bounds click=${node.isClickable} desc=${node.contentDescription} text=${node.text}")
        for (i in 0 until node.childCount) dumpWindow(node.getChild(i), depth + 1)
    }

    @Test fun theAccessibilityChecksPassOnS07InItsStates() {
        withDocument {
            startSigning("“Tenant’s signature” on page 12")
            waitFor("S-07") { present(SignTags.CANVAS) }
            Thread.sleep(500)
            saveScreenshot("s07-draw-empty")
            checkAccessibilityOf(SignTags.PAD)
            drawAStroke()
            checkAccessibilityOf(SignTags.PAD)
            typeName("Čačak Ćuprija")
            waitFor("the reason") { reasonOf(TypeStyle.HomemadeApple) != null }
            Thread.sleep(500)
            saveScreenshot("s07-type-style-lacks-letters")
            checkAccessibilityOf(SignTags.PAD)
            compose.onNodeWithTag(SignTags.NAME).performTextInput(" Kalamata Καλαμάτα")
            waitFor("the note") { present(SignTags.NOTE_NO_STYLE) }
            Thread.sleep(300)
            saveScreenshot("s07-type-no-style-has-every-letter")
            checkAccessibilityOf(SignTags.PAD)
        }
    }

    @Test fun theAccessibilityChecksPassOnTheLetterNoFontHasNote() {
        withDocument {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            typeName("Lijiang 丽江")
            waitFor("the note") { present(SignTags.NOTE_NO_FONT) }
            Thread.sleep(500)
            saveScreenshot("s07-type-letter-no-font")
            checkAccessibilityOf(SignTags.PAD)
        }
    }

    @Test fun theAccessibilityChecksPassOnSh08AndD16() {
        saveOne(SignatureArt.Typed("Čačak Ćuprija", TypeStyle.DancingScript))
        saveOne(SignatureArt.Drawn(listOf(listOf(com.tworabbitssoftware.foldmark.core.model.StrokePoint(10f, 300f), com.tworabbitssoftware.foldmark.core.model.StrokePoint(300f, 100f), com.tworabbitssoftware.foldmark.core.model.StrokePoint(600f, 300f)))))
        saveOne(SignatureArt.Typed("ČĆ", TypeStyle.Caveat), SignatureKind.Initials)
        withDocument {
            startSigning("“Tenant’s signature” on page 12")
            waitFor("SH-08") { present(SignTags.PICKER) }
            Thread.sleep(500)
            saveScreenshot("sh08-saved-signatures")
            checkAccessibilityOf(SignTags.PICKER)
            compose.onNodeWithTag(SignTags.PICKER_NEW).scrollAndClick()
            waitFor("S-07") { present(SignTags.CANVAS) }
            drawAStroke()
            compose.onNodeWithTag(SignTags.DONE).scrollAndClick()
            waitFor("D-16") { present(SignTags.ABOUT) }
            Thread.sleep(500)
            saveScreenshot("d16-about-drawn-signatures")
            checkAccessibilityOf(SignTags.ABOUT)
        }
    }
}

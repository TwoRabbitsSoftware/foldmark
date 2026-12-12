// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.SignatureKind
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import com.tworabbitssoftware.foldmark.feature.sign.PlaceOutcome
import com.tworabbitssoftware.foldmark.feature.sign.SignTags
import com.tworabbitssoftware.foldmark.feature.sign.SignTarget
import com.tworabbitssoftware.foldmark.feature.sign.SignaturePlacer
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WO-23, real touch (plan section 5: a real touch for every tappable control): the touches go through the system's input (`input tap`, `input swipe`), not through Compose, so a sheet edge, a keyboard or a
 * bar that covers a control shows. **Draw, Type, a style, Done, SH-08's New signature and a saved one**, and D-16's OK.
 */
@RunWith(AndroidJUnit4::class)
class SigningRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private class Recorder : SignaturePlacer {
        val placed = java.util.concurrent.CopyOnWriteArrayList<SignatureArt>()

        override suspend fun place(art: SignatureArt, target: SignTarget): PlaceOutcome {
            placed += art
            return PlaceOutcome.Placed
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, millis: Long = SIGNING_WAIT_MILLIS, condition: () -> Boolean) = compose.waitLogged(what, millis, condition = condition)

    private fun disabled(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) != null

    /** A control scrolled into view if it is in a scrolling sheet, then touched for real. */
    private fun tapForReal(tag: String) {
        compose.waitForIdle()
        runCatching { compose.onNodeWithTag(tag).performScrollTo() }
        compose.waitForIdle()
        RealTouch.tap(compose.onNodeWithTag(tag).fetchSemanticsNode())
        compose.waitForIdle()
    }

    private fun withDocument(placer: SignaturePlacer, block: () -> Unit) {
        app().signaturePlacer = placer
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            block()
        }
    }

    private fun startSigning() = instrumentation.runOnMainSync { app().signing.open(SignTarget("page 1")) }

    @Test fun aSignatureIsDrawnWithARealSwipeAndDoneAndD16sOkAreTappedForReal() {
        val placer = Recorder()
        withDocument(placer) {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            Thread.sleep(600) // the sheet has finished moving in
            val canvas = compose.onNodeWithTag(SignTags.CANVAS).fetchSemanticsNode()
            val x0 = (canvas.positionOnScreen.x + canvas.size.width * 0.15f).toInt()
            val x1 = (canvas.positionOnScreen.x + canvas.size.width * 0.8f).toInt()
            val y0 = (canvas.positionOnScreen.y + canvas.size.height * 0.55f).toInt()
            val y1 = (canvas.positionOnScreen.y + canvas.size.height * 0.3f).toInt()
            RealTouch.shell("input swipe $x0 $y0 $x1 $y1 400")
            waitFor("the stroke to be seen") { !disabled(SignTags.DONE) }
            assertTrue("Undo stroke is available once there is a stroke", !disabled(SignTags.UNDO))
            tapForReal(SignTags.DONE)
            waitFor("D-16") { present(SignTags.ABOUT) }
            tapForReal(SignTags.ABOUT_OK)
            waitFor("the signature to be placed") { placer.placed.size == 1 }
            assertTrue("the stroke the finger drew", (placer.placed.single() as SignatureArt.Drawn).strokes.single().size >= 2)
        }
    }

    @Test fun aNameIsTypedAStyleIsChosenAndDoneIsTappedForReal() {
        val placer = Recorder()
        app().home.prefs.drawnSignatureNoteSeen = true
        withDocument(placer) {
            startSigning()
            waitFor("S-07") { present(SignTags.CANVAS) }
            Thread.sleep(600)
            tapForReal(SignTags.TAB_TYPE)
            waitFor("the Type pane") { present(SignTags.NAME) }
            tapForReal(SignTags.NAME)
            RealTouch.shell("input text Valjevo")
            waitFor("the name") { compose.onNodeWithTag(SignTags.NAME).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text == "Valjevo" }
            waitFor("the styles") { present(SignTags.style(TypeStyle.Caveat)) }
            tapForReal(SignTags.style(TypeStyle.Caveat))
            waitFor("Caveat selected") { compose.onNodeWithTag(SignTags.style(TypeStyle.Caveat)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) == true }
            tapForReal(SignTags.DONE)
            waitFor("the signature to be placed") { placer.placed.size == 1 }
            assertEquals(SignatureArt.Typed("Valjevo", TypeStyle.Caveat), placer.placed.single())
        }
    }

    @Test fun newSignatureAndASavedOneAreTappedForRealInThePicker() {
        val placer = Recorder()
        app().home.prefs.drawnSignatureNoteSeen = true
        val art = SignatureArt.Typed("Čačak Ćuprija", TypeStyle.DancingScript)
        app().signatureStore.save(SignatureKind.Signature, art)
        withDocument(placer) {
            startSigning()
            waitFor("SH-08") { present(SignTags.PICKER) }
            Thread.sleep(600)
            tapForReal(SignTags.PICKER_NEW)
            waitFor("S-07") { present(SignTags.CANVAS) }
            tapForReal(SignTags.CANCEL)
            waitFor("S-07 to go") { !present(SignTags.PAD) }
            startSigning()
            waitFor("SH-08") { present(SignTags.PICKER) }
            Thread.sleep(600)
            val saved = app().signatureStore.list().single()
            tapForReal(SignTags.saved(saved.id))
            waitFor("the saved signature to be placed") { placer.placed.size == 1 }
            assertEquals(art, placer.placed.single())
        }
    }
}

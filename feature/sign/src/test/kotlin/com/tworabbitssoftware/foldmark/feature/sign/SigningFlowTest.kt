// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

import com.tworabbitssoftware.foldmark.core.model.InMemorySignatureStore
import com.tworabbitssoftware.foldmark.core.model.InMemorySigningPrefs
import com.tworabbitssoftware.foldmark.core.model.SaveOutcome
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.SignatureKind
import com.tworabbitssoftware.foldmark.core.model.SignatureStore
import com.tworabbitssoftware.foldmark.core.model.StrokePoint
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** S-07's pad, SH-08, D-16 and what follows Done (F-51, F-55), with the real letters of the bundled fonts. */
@OptIn(ExperimentalCoroutinesApi::class)
class SigningFlowTest {
    private fun font(name: String) = FontCoverage.parse(File("src/main/res/font/$name.ttf").readBytes())

    private val fontSet = FontSet(mapOf(TypeStyle.DancingScript to font("dancing_script"), TypeStyle.Caveat to font("caveat"), TypeStyle.HomemadeApple to font("homemade_apple")), font("open_sans"))

    private fun pad(kind: SignatureKind = SignatureKind.Signature) = SigningPadModel(kind, fontSet.styles, fontSet.fallback)

    private fun SigningPadModel.draw(vararg points: Pair<Float, Float>) {
        beginStroke(points.first().first, points.first().second)
        for (p in points.drop(1)) extendStroke(p.first, p.second)
        endStroke()
    }

    // ---------------------------------------------------------------- the pad

    @Test fun anEmptyPadCannotBeFinishedAndASingleTouchIsADot() {
        val p = pad()
        assertFalse(p.canFinish)
        assertNull(p.art())
        p.beginStroke(10f, 10f)
        p.endStroke()
        assertTrue(p.canFinish)
        assertEquals(SignatureArt.Drawn(listOf(listOf(StrokePoint(10f, 10f)))), p.art())
    }

    @Test fun undoStrokeTakesTheLastStrokeAndClearTakesAll() {
        val p = pad()
        p.draw(1f to 1f, 5f to 5f)
        p.draw(20f to 20f, 30f to 30f)
        assertEquals(2, p.strokes.size)
        p.undoStroke()
        assertEquals(1, p.strokes.size)
        assertEquals(StrokePoint(5f, 5f), p.strokes.single().last())
        p.draw(40f to 40f)
        p.clear()
        assertTrue(p.strokes.isEmpty())
        assertFalse(p.canFinish)
        p.undoStroke() // nothing to undo: nothing happens
        assertFalse(p.hasDrawing)
    }

    @Test fun aStrokeStillBeingDrawnCountsAndPointsStayOnThePad() {
        val p = pad()
        p.beginStroke(-50f, 5000f)
        p.extendStroke(10f, 10f)
        p.extendStroke(10f, 10f) // no move: not kept again
        assertTrue(p.canFinish)
        val art = p.art() as SignatureArt.Drawn
        assertEquals(listOf(StrokePoint(0f, SignatureArt.Drawn.PAD_HEIGHT), StrokePoint(10f, 10f)), art.strokes.single())
    }

    @Test fun savingForNextTimeIsOnAtFirst() {
        assertTrue(pad().saveForNextTime)
    }

    @Test fun aTypedNameInTheFirstStyleThatHasEveryLetterIsWhatDoneHandsOn() {
        val p = pad()
        p.switchTo(PadMode.Type)
        assertFalse("nothing typed yet", p.canFinish)
        p.typeName("Čačak Ćuprija")
        assertTrue(p.canFinish)
        p.chooseStyle(TypeStyle.HomemadeApple) // it lacks letters of this name: the choice is refused
        assertEquals(SignatureArt.Typed("Čačak Ćuprija", TypeStyle.DancingScript), p.art())
        p.chooseStyle(TypeStyle.Caveat)
        assertEquals(SignatureArt.Typed("Čačak Ćuprija", TypeStyle.Caveat), p.art())
    }

    @Test fun aNameWithLettersNoFontHasCannotBeFinishedUntilTheyAreRemoved() {
        val p = pad()
        p.switchTo(PadMode.Type)
        p.typeName("Lijiang 丽江")
        assertFalse(p.canFinish)
        p.removeUnknownLetters()
        assertEquals("Lijiang", p.name)
        assertTrue(p.canFinish)
    }

    @Test fun theModeSwitchKeepsBothTheDrawingAndTheName() {
        val p = pad()
        p.draw(1f to 1f, 2f to 2f)
        p.switchTo(PadMode.Type)
        p.typeName("Valjevo")
        p.switchTo(PadMode.Draw)
        assertTrue(p.canFinish && p.art() is SignatureArt.Drawn)
        p.clear()
        assertFalse(p.canFinish)
        p.switchTo(PadMode.Type)
        assertTrue(p.canFinish && p.art() is SignatureArt.Typed)
    }

    /** NIT-1 of the review: a letter typed as c and a combining caron (U+030C) is the letter č, in the check of the fonts' letters and in what is drawn and placed. */
    @Test fun aNameTypedWithCombiningMarksIsTheSameAsTheComposedLetters() {
        val decomposed = "Ca" + "c\u030C" + "ak " + "C\u0301" + "uprija" // Čačak Ćuprija in the decomposed form: the letters and the marks apart
        val p = pad()
        p.switchTo(PadMode.Type)
        p.typeName(decomposed)
        assertEquals("one letter each, as the fonts have them", "Ca\u010Dak \u0106uprija", p.name)
        val homemade = p.typed.offers.first { it.style == TypeStyle.HomemadeApple }
        assertEquals("the letters the style lacks are whole letters, not a mark and a letter", listOf("\u010D", "\u0106"), homemade.missing)
        assertEquals(SignatureArt.Typed("Ca\u010Dak \u0106uprija", TypeStyle.DancingScript), p.art())
        p.typeName("x".repeat(59) + "c\u030C") // the limit counts the composed letters
        assertEquals(60, p.name.length)
    }

    /** NIT-1 of the review of the follow-up: the limit counts UTF-16 units, and a letter of two units, an emoji with its joiners or a letter with a mark must not be cut in half at 60. */
    @Test fun theLimitNeverCutsALetterInHalf() {
        val p = pad()
        val fill = "x".repeat(59)
        p.typeName(fill + "𠀀") // a CJK letter outside the BMP (two units) would start at the 60th unit and end at the 61st
        assertEquals("the letter does not fit: it is left out whole", fill, p.name)
        p.typeName(fill + "😀") // an emoji
        assertEquals(fill, p.name)
        p.typeName(fill + "q́") // a letter and a mark that has no composed form
        assertEquals(fill, p.name)
        p.typeName("x".repeat(55) + "👨‍👩‍👧") // a family: three emoji joined, eight units
        assertEquals("x".repeat(55), p.name)
        p.typeName("x".repeat(58) + "😀") // exactly 60 units: it fits
        assertEquals(60, p.name.length)
        assertTrue(p.name.endsWith("😀"))
        p.typeName("́".repeat(100)) // one "letter" of a hundred marks: cut between two code points at least
        assertEquals(60, p.name.length)
    }

    @Test fun aNameIsOneLineAndNotLongerThanTheLimit() {
        val p = pad()
        p.typeName("a\nb")
        assertEquals("a b", p.name)
        p.typeName("x".repeat(500))
        assertEquals(SigningPadModel.MAX_NAME, p.name.length)
    }

    // ---------------------------------------------------------------- the flow

    private class Recorder : SignaturePlacer {
        val placed = ArrayList<Pair<SignatureArt, SignTarget>>()
        var outcome: PlaceOutcome = PlaceOutcome.Placed

        override suspend fun place(art: SignatureArt, target: SignTarget): PlaceOutcome {
            placed += art to target
            return outcome
        }
    }

    private class FailingStore(private val real: SignatureStore, private val result: SaveOutcome) : SignatureStore by real {
        override fun save(kind: SignatureKind, art: SignatureArt): SaveOutcome = result
    }

    private fun TestScope.controller(
        store: SignatureStore = InMemorySignatureStore(),
        prefs: InMemorySigningPrefs = InMemorySigningPrefs(),
        placer: SignaturePlacer = Recorder(),
    ) = SigningController(CoroutineScope(UnconfinedTestDispatcher(testScheduler)), store, prefs, { fontSet }, { placer }, UnconfinedTestDispatcher(testScheduler))

    private fun SigningController.padNow() = screen as SignScreen.Pad

    @Test fun withNoSavedSignatureSignOpensThePadAtOnce() = runTest {
        val c = controller()
        c.open(SignTarget("page 12"))
        assertTrue(c.screen is SignScreen.Pad)
        assertEquals(SignatureKind.Signature, c.padNow().model.kind)
    }

    @Test fun withSavedSignaturesSignOpensThePickerAndNewSignatureOpensThePad() = runTest {
        val store = InMemorySignatureStore().also { it.save(SignatureKind.Signature, SignatureArt.Typed("Zabalj", TypeStyle.Caveat)) }
        val c = controller(store)
        c.open(SignTarget("page 12"))
        assertEquals(SignScreen.Picker, c.screen)
        assertEquals(1, c.saved.size)
        c.newSignature()
        assertTrue(c.screen is SignScreen.Pad)
    }

    @Test fun theFirstTimeDoneShowsD16AndOkPlacesAndKeepsItTheSecondTimeItGoesStraightOn() = runTest {
        val store = InMemorySignatureStore()
        val prefs = InMemorySigningPrefs()
        val placer = Recorder()
        val c = controller(store, prefs, placer)
        c.open(SignTarget("page 12"))
        c.padNow().model.draw(1f to 1f, 9f to 9f)
        c.done(c.padNow())
        assertEquals("the one-time note first", SignScreen.AboutDrawn, c.screen)
        assertTrue("nothing is placed or kept before OK", placer.placed.isEmpty() && store.list().isEmpty())
        c.dismissAboutDrawn(learnMore = false)
        assertEquals(SignScreen.Hidden, c.screen)
        assertTrue(prefs.drawnSignatureNoteSeen)
        assertEquals(1, placer.placed.size)
        assertEquals("page 12", placer.placed.single().second.label)
        assertEquals("kept for next time (the box was ticked)", 1, store.list().size)
        // the second time
        c.open(SignTarget("page 12"))
        assertEquals(SignScreen.Picker, c.screen)
        c.newSignature()
        c.padNow().model.typeName("Valjevo")
        c.padNow().model.switchTo(PadMode.Type)
        c.padNow().model.typeName("Valjevo")
        c.done(c.padNow())
        assertEquals("no second note", SignScreen.Hidden, c.screen)
        assertEquals(2, placer.placed.size)
    }

    @Test fun learnMoreMarksTheNoteSeenAndOpensHelpAndStillPlaces() = runTest {
        val placer = Recorder()
        val prefs = InMemorySigningPrefs()
        val c = controller(prefs = prefs, placer = placer)
        var helpOpened = 0
        c.openHelp = { helpOpened++ }
        c.open(SignTarget(null))
        c.padNow().model.draw(1f to 1f)
        c.done(c.padNow())
        c.dismissAboutDrawn(learnMore = true)
        assertEquals(1, helpOpened)
        assertTrue(prefs.drawnSignatureNoteSeen)
        assertEquals(1, placer.placed.size)
    }

    @Test fun cancelKeepsAndPlacesNothingAndTheNoteStaysUnseen() = runTest {
        val placer = Recorder()
        val store = InMemorySignatureStore()
        val prefs = InMemorySigningPrefs()
        val c = controller(store, prefs, placer)
        c.open(SignTarget(null))
        c.padNow().model.draw(1f to 1f)
        c.cancel()
        assertEquals(SignScreen.Hidden, c.screen)
        assertTrue(placer.placed.isEmpty() && store.list().isEmpty())
        assertFalse(prefs.drawnSignatureNoteSeen)
    }

    @Test fun withTheBoxUntickedNothingIsKeptButItIsPlaced() = runTest {
        val placer = Recorder()
        val store = InMemorySignatureStore()
        val c = controller(store, InMemorySigningPrefs(true), placer)
        c.open(SignTarget(null))
        c.padNow().model.draw(1f to 1f)
        c.padNow().model.saveForNextTime = false
        c.done(c.padNow())
        assertTrue(store.list().isEmpty())
        assertEquals(1, placer.placed.size)
    }

    @Test fun aSignatureThatCannotBeKeptIsStillPlacedAndThePersonIsTold() = runTest {
        for ((result, expected) in listOf(SaveOutcome.Failed to SignNotice.NotKept, SaveOutcome.Full to SignNotice.StoreFull)) {
            val placer = Recorder()
            val c = controller(FailingStore(InMemorySignatureStore(), result), InMemorySigningPrefs(true), placer)
            c.open(SignTarget(null))
            c.padNow().model.draw(1f to 1f)
            c.done(c.padNow())
            assertEquals("still placed ($result)", 1, placer.placed.size)
            assertEquals(expected, c.notice)
        }
    }

    @Test fun whenNothingCanPlaceItThePersonIsToldAndTheSignatureIsStillKept() = runTest {
        val store = InMemorySignatureStore()
        val c = SigningController(CoroutineScope(UnconfinedTestDispatcher(testScheduler)), store, InMemorySigningPrefs(true), { fontSet }, { UnavailablePlacer }, UnconfinedTestDispatcher(testScheduler))
        c.open(SignTarget(null))
        c.padNow().model.draw(1f to 1f)
        c.done(c.padNow())
        assertEquals(SignNotice.CannotPlaceYet, c.notice)
        assertEquals(1, store.list().size)
        c.dismissNotice()
        assertNull(c.notice)
    }

    @Test fun aPlaceThatFailsIsToldToo() = runTest {
        val placer = Recorder().also { it.outcome = PlaceOutcome.Failed }
        val c = controller(placer = placer, prefs = InMemorySigningPrefs(true))
        c.open(SignTarget(null))
        c.padNow().model.draw(1f to 1f)
        c.done(c.padNow())
        assertEquals(SignNotice.PlaceFailed, c.notice)
    }

    @Test fun pickingASavedSignaturePlacesItAndTheFirstTimeAfterAResetShowsTheNoteAgain() = runTest {
        val store = InMemorySignatureStore()
        val saved = (store.save(SignatureKind.Initials, SignatureArt.Typed("ČĆ", TypeStyle.Caveat)) as SaveOutcome.Saved).signature
        val prefs = InMemorySigningPrefs(false) // "Reset all settings" turned the note back on
        val placer = Recorder()
        val c = controller(store, prefs, placer)
        c.open(SignTarget("a field"))
        c.pick(saved)
        assertEquals(SignScreen.AboutDrawn, c.screen)
        c.dismissAboutDrawn(learnMore = false)
        assertEquals(saved.art, placer.placed.single().first)
        assertEquals("a saved one is not saved again", 1, store.list().size)
    }

    @Test fun aSignatureMadeInSettingsIsOnlyKeptWithNoNoteAndNoPlacing() = runTest {
        val placer = Recorder()
        val store = InMemorySignatureStore()
        val prefs = InMemorySigningPrefs(false)
        val c = controller(store, prefs, placer)
        c.createForSettings(SignatureKind.Initials)
        val pad = c.padNow()
        assertTrue(pad.forSettings)
        pad.model.draw(1f to 1f, 5f to 5f)
        pad.model.saveForNextTime = false // in Settings the point is to keep it
        c.done(pad)
        assertEquals(SignScreen.Hidden, c.screen)
        assertEquals(SignatureKind.Initials, store.list().single().kind)
        assertTrue(placer.placed.isEmpty())
        assertFalse("not signing: no note", prefs.drawnSignatureNoteSeen)
    }
}

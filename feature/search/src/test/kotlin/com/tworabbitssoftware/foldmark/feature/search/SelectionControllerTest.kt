// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import android.graphics.Bitmap
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextPoint
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TextSelection
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * A handle's drag asks the engine one question at a time (the operator's report of 2026-11-21: on a page of real text the engine takes tens of milliseconds, a finger moves every few) and, when an answer
 * is still on its way as the finger is lifted, the next handle taken is taken from where the lifted one is now (the handle review's NIT-1). A **slow fake engine** answers only when the test lets it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SelectionControllerTest {
    /** An engine whose `textBetween` waits for the test: it records every question and answers the oldest waiting one when told, with one line from the first point to the second. */
    private class SlowEngine : PdfEngine {
        val questions = ArrayList<Pair<TextPoint, TextPoint>>()
        private val waiting = ArrayList<CompletableDeferred<Unit>>()
        @Volatile var instant = false

        /** When set, `copyAllowed` fails with it (an engine error). */
        var copyFailure: Exception? = null

        override val events: Flow<EngineEvent> = emptyFlow()

        override suspend fun open(source: FdProvider, password: String?): OpenResult = OpenResult.Opened(DocumentHandle(1), 1, wasRepaired = false, epoch = 1)

        override suspend fun pageSize(handle: DocumentHandle, page: Int) = PageSize(600f, 800f)

        override suspend fun copyAllowed(handle: DocumentHandle): Boolean = copyFailure?.let { throw it } ?: true

        override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap = throw NotImplementedYet("not here")

        override suspend fun close(handle: DocumentHandle) = Unit

        override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult = throw IOException("not here")

        override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? = TextRange(page, "word", listOf(line(90f, 130f, y)))

        override suspend fun textBetween(handle: DocumentHandle, from: TextPoint, to: TextPoint): TextSelection {
            questions += from to to
            if (!instant) CompletableDeferred<Unit>().also { waiting += it }.await()
            val left = minOf(from.x, to.x)
            val right = maxOf(from.x, to.x)
            return TextSelection("$left-$right", listOf(TextRange(from.page, "$left-$right", listOf(line(left, right, from.y)))))
        }

        /** Lets the oldest waiting question be answered. */
        fun answerOne() {
            waiting.removeAt(0).complete(Unit)
        }

        val pending get() = waiting.size

        override fun shutdown() = Unit

        private fun line(left: Float, right: Float, y: Float) = Quad(left, y - 5f, right, y - 5f, left, y + 5f, right, y + 5f)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.setUp(engine: SlowEngine): Pair<SelectionController, DocumentSession> {
        val session = DocumentSession(DocumentId("doc"), engine, backgroundScope)
        session.open(object : FdProvider {
            override fun open() = throw IOException("the fake engine never opens a descriptor")
        }, null)
        return SelectionController(CoroutineScope(UnconfinedTestDispatcher(testScheduler)), session) to session
    }

    /** A failed answer counts as no (F-04, spec cycles 68 and 69): Copy and Share are unavailable with no reason, and the next selection asks again. */
    @Test fun aFailedAnswerAboutCopyingIsNotAnAllowanceAndTheNextSelectionAsksAgain() = runTest {
        val engine = SlowEngine().also { it.instant = true; it.copyFailure = IOException("the engine could not say") }
        val (controller, _) = setUp(engine)
        controller.startAt(0, 100f, 100f)
        assertTrue("there is a selection", controller.active)
        assertEquals("an engine error is not \"allowed\" (and not \"restricted\": no reason is given)", null, controller.copyAllowed)
        engine.copyFailure = null
        controller.startAt(0, 100f, 100f)
        assertEquals("the next selection asks again", true, controller.copyAllowed)
        engine.copyFailure = IOException("it fails later")
        controller.selectAllOnPage(0)
        assertEquals("select all asks too, and a failure takes the answer back", null, controller.copyAllowed)
    }

    @Test fun aDragAsksOneQuestionAtATimeAndTheNextOneIsAboutWhereTheFingerIsNow() = runTest {
        val engine = SlowEngine().also { it.instant = true }
        val (controller, _) = setUp(engine)
        controller.startAt(0, 100f, 100f)
        val fixed = controller.beginDrag(startHandle = false)!!
        engine.instant = false
        val asked = engine.questions.size
        for (x in listOf(150f, 170f, 190f, 210f, 230f)) controller.dragTo(fixed, 0, x, 100f)
        assertEquals("one question is on its way, the moves meanwhile asked nothing more", asked + 1, engine.questions.size)
        engine.answerOne()
        assertEquals("when it is answered the next one is about where the finger is now, not about every move in between", asked + 2, engine.questions.size)
        assertEquals(230f, engine.questions.last().second.x)
        engine.answerOne()
        assertEquals("and it is the last position that the selection shows", "91.0-230.0", controller.selection?.text)
    }

    /** NIT-1: the other handle taken before the last answer of the lift arrives leaves the lifted end where it was lifted, not where the last answer put it. */
    @Test fun theOtherHandleTakenBeforeTheLastAnswerLeavesTheLiftedEndWhereItWasLifted() = runTest {
        val engine = SlowEngine().also { it.instant = true }
        val (controller, _) = setUp(engine)
        controller.startAt(0, 100f, 100f) // the word between 90 and 130
        engine.instant = false
        val fixed = controller.beginDrag(startHandle = false)!! // the end handle: the start of the word stays
        assertEquals(91f, fixed.x)
        controller.dragTo(fixed, 0, 250f, 100f)
        engine.answerOne() // a first answer: the selection runs to 250
        controller.dragTo(fixed, 0, 400f, 100f)
        controller.endDrag() // the finger is lifted at 400 and the answer for it has not come
        assertEquals("what is shown is one answer old: it ends at 250", 250f, controller.selection!!.parts.last().quads.last().lrX)
        // the person takes the OTHER handle (the one at the start of the text) at once
        val stays = controller.beginDrag(startHandle = true)!!
        assertEquals("the end that stays is where the lifted handle was lifted, not where the last answer was", 400f, stays.x)
        engine.answerOne()
    }

    @Test fun theSameHandleTakenAgainBeforeTheLastAnswerKeepsTheEndThatStayed() = runTest {
        val engine = SlowEngine().also { it.instant = true }
        val (controller, _) = setUp(engine)
        controller.startAt(0, 100f, 100f)
        engine.instant = false
        val fixed = controller.beginDrag(startHandle = false)!!
        controller.dragTo(fixed, 0, 250f, 100f)
        engine.answerOne()
        controller.dragTo(fixed, 0, 400f, 100f)
        controller.endDrag()
        val stays = controller.beginDrag(startHandle = false)!! // the end handle again
        assertEquals("the start of the text stays", 91f, stays.x)
        engine.answerOne()
    }

    @Test fun withNoAnswerOnItsWayTheEndThatStaysIsTheOtherEndOfTheSelection() = runTest {
        val engine = SlowEngine().also { it.instant = true }
        val (controller, _) = setUp(engine)
        controller.startAt(0, 100f, 100f)
        val fixed = controller.beginDrag(startHandle = false)!!
        controller.dragTo(fixed, 0, 400f, 100f)
        controller.endDrag()
        assertTrue("answered at once", controller.selection!!.text.endsWith("400.0"))
        assertEquals(399.5f, controller.beginDrag(startHandle = true)!!.x)
        assertEquals(91.5f, controller.beginDrag(startHandle = false)!!.x)
    }
}

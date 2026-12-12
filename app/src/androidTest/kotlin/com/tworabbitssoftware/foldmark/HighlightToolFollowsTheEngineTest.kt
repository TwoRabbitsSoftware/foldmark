// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import org.junit.After
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Highlight tool of SH-07's menu works with **the engine the app has now** (tk-f0b950741934). It was made once with the first engine, and a test that swapped the engine ([FoldmarkApp.resetEngine], as the
 * page colours tests do to hold the pictures back) left it holding one that had been shut down: every later Highlight in the same run recorded no edit (ControlsClearOfSystemBarsTest, after PageColorsInstrumentedTest,
 * on pdf-phone-360). Outside the tests the engine never changes, so it is one tool for the app's life.
 */
@RunWith(AndroidJUnit4::class)
class HighlightToolFollowsTheEngineTest {
    private var originalFactory: (() -> PdfEngine)? = null

    @Before fun setUp() {
        originalFactory = app().engineFactory
    }

    @After fun tearDown() {
        originalFactory?.let { app().engineFactory = it }
        app().resetEngine()
    }

    @Test fun theSameEngineGivesTheSameTool() {
        assertSame("one tool while the engine stays", app().highlightTool, app().highlightTool)
    }

    @Test fun aNewEngineGivesANewToolAndItStaysTheSameAfterwards() {
        val before = app().highlightTool
        app().resetEngine()
        val after = app().highlightTool
        assertNotSame("the tool of the shut-down engine is not kept", before, after)
        assertSame("and the new one stays while the new engine does", after, app().highlightTool)
    }
}

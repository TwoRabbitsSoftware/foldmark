// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.store.RecentEntry
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cancel on the copy card in front of Home's copy (the reviewer's MIN-2): a file Home lists but this phone never copied, on a slow provider. Opening it from Home shows
 * WO-7's card after 0.4 s, and a real touch on Cancel (shown after 2 s) stops the copy: Home is back, no partial working copy is left in the document's folder, and no
 * registry entry was made.
 *
 * **It does not use the Compose test rule**, like the end-to-end kill test: with the rule, a coroutine that ends on a background thread (the cancelled copy, the closing
 * document) can drive Compose on that thread, and the Activity's teardown then crashes ("ArrayIndexOutOfBounds in the slot table", seen on Android 10). A person does not
 * use that clock. The screen is read through accessibility, and the touch is a real one.
 */
@RunWith(AndroidJUnit4::class)
class CopyCardCancelInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Before fun setUp() = resetApp()

    @After fun tearDown() {
        app().copyObserver = { _, _ -> }
        resetApp()
    }

    private val automation
        get() = instrumentation.uiAutomation.also {
            val info = it.serviceInfo
            if (info != null && info.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS == 0) {
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                it.serviceInfo = info
            }
        }

    private fun roots(): List<AccessibilityNodeInfo> = (automation.windows.mapNotNull { it.root } + listOfNotNull(automation.rootInActiveWindow)).distinct()

    private fun findText(text: String): AccessibilityNodeInfo? {
        fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.text?.toString() == text || node.contentDescription?.toString() == text) return node
            for (i in 0 until node.childCount) walk(node.getChild(i) ?: continue)?.let { return it }
            return null
        }
        for (root in roots()) walk(root)?.let { return it }
        return null
    }

    private fun describeScreen(): String {
        val seen = ArrayList<String>()
        fun walk(node: AccessibilityNodeInfo) {
            (node.text?.toString() ?: node.contentDescription?.toString())?.let { seen += it }
            for (i in 0 until node.childCount) walk(node.getChild(i) ?: continue)
        }
        runCatching { roots().forEach { walk(it) } }
        return seen.take(30).joinToString(" | ")
    }

    private fun waitUntil(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what. On the screen: ${describeScreen()}")
            Thread.sleep(100)
        }
    }

    /** A real touch at the middle of the text, through the system's input. */
    private fun tapText(text: String) {
        var node: AccessibilityNodeInfo? = null
        waitUntil("'$text' is on the screen") {
            node = findText(text)
            node != null
        }
        val r = Rect().also { node!!.getBoundsInScreen(it) }
        automation.executeShellCommand("input tap ${r.centerX()} ${r.centerY()}").use { fd -> java.io.FileInputStream(fd.fileDescriptor).readBytes() }
    }

    @Test fun aRealTouchOnCancelOfTheCopyCardInFrontOfHomeStopsTheCopyAndLeavesNothingBehind() {
        // `resetApp()` closes the last test's document but leaves its (closed) session in the window's flow, and Home shows a closed session as Home, WITHOUT the copy card
        // (the card is for a window with no session). The app itself empties the flow when a document is closed: do the same here, as Back does.
        kotlinx.coroutines.runBlocking { app().closeDocument(MAIN_WINDOW).join() }
        val provider = DeviceProvider(context, "normal", TestPdf.build(pages = 3, padBytes = 3_000_000))
        val id = DocumentIdentity.idOf(DocumentIdentity.of(provider.address))
        app().home.store.addBack(RecentEntry(id, provider.address, "Cacak.pdf", "Downloads", System.currentTimeMillis(), pageCount = 3))
        kotlinx.coroutines.runBlocking { app().home.refresh() }
        assertNull("this phone never copied it: no registry entry yet", app().registry.entry(id))
        val calls = java.util.concurrent.atomic.AtomicInteger()
        app().copyObserver = { _, _ ->
            calls.incrementAndGet()
            Thread.sleep(150) // a slow provider: about 47 blocks of 64 KB, 150 ms each
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntil("Home lists the file") { findText("Cacak.pdf") != null && findText("Open file") != null }
            tapText("Cacak.pdf") // an open from Home
            // the card (after 0.4 s) and its Cancel (after 2 s); Home is behind it, so its button is gone
            waitUntil("the copy card's Cancel") { findText("Cancel") != null }
            assertTrue("a copy is being made", app().copyProgressOf(MAIN_WINDOW).value != null)
            assertTrue("and Home is not on screen: the card is in front of it", findText("Open file") == null)
            tapText("Cancel") // a real touch
            waitUntil("Home is back") { findText("Open file") != null && findText("Cancel") == null }
            waitUntil("the open is over") { app().copyProgressOf(MAIN_WINDOW).value == null }
            assertTrue("the copy had begun and was stopped before its end (47 blocks)", calls.get() in 1..46)
            assertNull("no session", app().sessions.peek(MAIN_WINDOW))
            assertNull("no registry entry for the document", app().registry.entry(id))
            val work = DocumentDirs.of(app().appRoot, id).work
            assertEquals("no partial working copy in the document's folder", emptyList<String>(), work.listFiles().orEmpty().map { it.name })
            assertTrue("Home still lists the file", findText("Cacak.pdf") != null)
            // and it opens again, from Home, once the provider is fast
            app().copyObserver = { _, _ -> }
            tapText("Cacak.pdf")
            waitUntil("the document opens") { app().sessions.peek(MAIN_WINDOW)?.state?.value is com.tworabbitssoftware.foldmark.core.session.SessionState.Open }
            assertEquals(id, app().sessions.peek(MAIN_WINDOW)!!.id)
        }
    }
}

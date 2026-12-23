// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FixtureProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File

internal const val MAIN_WINDOW = "main"

internal fun app(): FoldmarkApp = ApplicationProvider.getApplicationContext()

/**
 * `runBlocking` for a test body that has a Compose rule: the block runs on another thread while this one keeps the Compose clock moving. Under the v2 rule the
 * coroutines of the screen (a password being tried, a tap's continuation) run on a test dispatcher that moves only when the test lets the clock move, and one of them
 * can hold a lock the block needs; a plain `runBlocking` then waits for ever. The wait has a limit and fails with where it was.
 */
internal fun <T> ComposeTestRule.blockingWithClock(timeoutMillis: Long = 60_000, block: suspend () -> T): T {
    val work = CoroutineScope(Dispatchers.Default).async { block() }
    val end = System.currentTimeMillis() + timeoutMillis
    while (!work.isCompleted) {
        runCatching { mainClock.advanceTimeByFrame() }
        Thread.sleep(10)
        if (System.currentTimeMillis() > end) {
            work.cancel()
            // where every thread is, so a hang names its cause (rq-320f49953a54): the same dump resetApp writes
            val stacks = Thread.getAllStackTraces().entries.joinToString("\n") { (t, frames) -> "  ${t.name}:\n" + frames.take(25).joinToString("\n") { f -> "      $f" } }
            android.util.Log.e("blockingWithClock", "the blocking call did not finish in $timeoutMillis ms; threads:\n$stacks")
            throw AssertionError("the blocking call did not finish in $timeoutMillis ms although the Compose clock was moving (stacks of all threads are in the log, tag blockingWithClock)")
        }
    }
    return runBlocking { work.await() }
}

/**
 * Closes the document of the main window so a test starts from the Home stub.
 *
 * The session is closed with a limit: under the v2 Compose rule a coroutine of the screen (a password being tried) runs only while the test lets the Compose clock
 * move, so one that was still going when the test ended can hold the session's lock for ever, and a close that waits for it hung the whole run (and the shared
 * emulator). On the limit the stacks of all threads go to the log and the test fails with that, instead of hanging. The picture cache is released on the main
 * thread, as the app does it (it holds Compose state; a write from the test thread is what the off-main-write detector reports).
 */
/**
 * F-20: the page colours every test starts with after [resetApp] (null: the default, Normal). The Night variants of the accessibility audits (`AccessibilityAuditM7bRealScreensTest`, `AccessibilityAuditM7aTest`) set it
 * around a run of the screens' checks, and put it back to null in a finally.
 */
@Volatile internal var pageColorsAfterReset: com.tworabbitssoftware.foldmark.core.model.PageColors? = null

internal fun resetApp(compose: ComposeTestRule? = null) {
    val app = app()
    app.sessions.peek(MAIN_WINDOW)?.let { session ->
        // The close runs on its own thread while this one keeps the Compose clock moving: a coroutine of the screen that is still waiting for an answer (a password
        // being tried) resumes only when the clock moves, and it may hold the lock that close() needs.
        val close = CoroutineScope(Dispatchers.Default).launch { session.close() }
        val end = System.currentTimeMillis() + 20_000
        while (!close.isCompleted) {
            if (compose != null) runCatching { compose.mainClock.advanceTimeByFrame() }
            Thread.sleep(10)
            if (System.currentTimeMillis() > end) {
                val stacks = Thread.getAllStackTraces().entries.joinToString("\n") { (t, frames) -> "  ${t.name}:\n" + frames.take(25).joinToString("\n") { f -> "      $f" } }
                android.util.Log.e("resetApp", "the session did not close in 20 s; threads:\n$stacks")
                close.cancel()
                app.sessions.release(MAIN_WINDOW)
                throw AssertionError("resetApp: the session did not close in 20 s (stacks of all threads are in the log, tag resetApp)")
            }
        }
        app.sessions.release(MAIN_WINDOW)
    }
    runBlocking { withContext(Dispatchers.Main) { app.viewerStates.release(MAIN_WINDOW); app.resetForms() } } // the last test's forms (and their scope) must not outlive it
    // the save area too: working copies, journals, backups, pending files and the file registry (WO-2), and the fake provider's files
    File(app.filesDir, "foldmark").deleteRecursively()
    File(app.filesDir, "fake").deleteRecursively()
    app.saveObserver = com.tworabbitssoftware.foldmark.data.save.SaveObserver.None
    app.resetNameLookup()
    app.freeSpace = com.tworabbitssoftware.foldmark.data.save.StatFsFreeSpace()
    // the place notes written in onStop would bring the next test back to where the last one ended
    File(app.noBackupFilesDir, "place-notes").deleteRecursively()
    // the bookmarks of the last test's files (F-21)
    File(app.noBackupFilesDir, "bookmarks").deleteRecursively()
    // the panel opens on Contents the first time (F-21); the state is written on the main thread
    runBlocking { withContext(Dispatchers.Main) { com.tworabbitssoftware.foldmark.feature.viewer.ContentsTabMemory.reset() } }
    // the edit journals and the remembered document would bring the next test's file back with the last test's highlights
    (app.editLedgers as? com.tworabbitssoftware.foldmark.core.session.FileEditLedgers)?.clearAll()
    app.resetEditLedgers() // a test may have put its own set there; the next one starts with the app's real ledgers again
    (app.editLedgers as com.tworabbitssoftware.foldmark.core.session.FileEditLedgers).clearAll()
    app.lastDocuments.clear(MAIN_WINDOW)
    runCatching { runBlocking { app.engine.setAuthorName("") } } // the author name (F-43) is the engine client's, not the home's: a test that set one must not leave it on the next test's marks
    runCatching { app.home.toolStyles.flush() } // a tool style's write that is still on its way must not land in the next test's settings
    app.resetHome() // Home's list, setting and pictures
    // F-20: the Night variants of the accessibility audits run other tests' checks with Night pages; every one of those starts here, so the choice is put back after the reset
    pageColorsAfterReset?.let { colors -> app.home.prefs.pageColors = colors }
    // the signing flow (WO-23): closed, the saved signatures gone, and the placing seam back to "nothing to place with"
    File(app.filesDir, "signatures").deleteRecursively()
    app.signaturePlacer = com.tworabbitssoftware.foldmark.feature.sign.UnavailablePlacer
    app.lookUpAppsOverride = null // F-35: the phone's own list of apps that take text again
    runBlocking { withContext(Dispatchers.Main) { app.signing.cancel(); app.signing.dismissNotice(); app.settings.showSignatures(false) } }
    // SH-02 closed and the tool back to Select (WO-19): the styles are the new Home's, so they are the defaults again
    runBlocking { withContext(Dispatchers.Main) { app.toolOptions.close(); app.activeTool.tool = com.tworabbitssoftware.foldmark.core.model.ToolKind.Select } }
}

/** A launch Intent that opens fixture [name] through the stand-in picker. Only a debug build reads the extra (see MainActivity). */
internal fun openIntent(name: String): Intent {
    val ctx = app()
    return Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, FixtureProvider.uriFor(ctx, name).toString())
}

/** A new descriptor for fixture [name] each call, like the stand-in picker gives. */
internal fun fixtureSource(name: String): FdProvider {
    val ctx = app()
    val uri: Uri = FixtureProvider.uriFor(ctx, name)
    return FdProvider { ctx.contentResolver.openFileDescriptor(uri, "r") ?: throw java.io.IOException("no descriptor for $name") }
}

/** A descriptor source for a file on disk, read in place. */
internal fun fileSource(file: File): FdProvider = FdProvider { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }

/** The process id of the engine process, or null if it is not running. */
internal fun enginePid(): Int? {
    val ctx = app()
    val manager = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    return manager.runningAppProcesses?.firstOrNull { it.processName == ctx.packageName + ":engine" }?.pid
}

/** How many pixels are not white (the page colour of the test pages). A page that was drawn has text. */
internal fun nonWhitePixels(bitmap: Bitmap): Int {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return pixels.count { (it and 0x00FFFFFF) != 0x00FFFFFF }
}

/**
 * Counts the non-white pixels of a node as they are on the screen, from a real screenshot (UiAutomation), cropped to the node.
 * (Compose's captureToImage forces a layout pass and collided with the app's own traversal, so it is not used.)
 */
internal fun SemanticsNodeInteraction.nonWhitePixels(): Int {
    val node = fetchSemanticsNode()
    val origin = node.positionOnScreen
    val size = node.size
    val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return 0
    val left = origin.x.toInt().coerceIn(0, shot.width - 1)
    val top = origin.y.toInt().coerceIn(0, shot.height - 1)
    val width = size.width.coerceAtMost(shot.width - left)
    val height = size.height.coerceAtMost(shot.height - top)
    if (width <= 0 || height <= 0) return 0
    return nonWhitePixels(Bitmap.createBitmap(shot, left, top, width, height))
}

internal fun median(values: LongArray): Long = values.sorted()[values.size / 2]

internal fun millis(nanos: Long): String = String.format(java.util.Locale.US, "%.1f ms", nanos / 1e6)

/** The Accessibility Test Framework checks of Compose do nothing below Android 14 (measured on the Android 10 emulator; the library is marked API 34). */
internal const val ACCESSIBILITY_CHECKS_FROM_API = 34

/** Runs the Accessibility Test Framework checks on the whole screen. Below Android 14 they cannot run, so this does nothing there. */
internal fun ComposeTestRule.checkAccessibility() {
    if (android.os.Build.VERSION.SDK_INT < ACCESSIBILITY_CHECKS_FROM_API) return
    enableAccessibilityChecks()
    onRoot().tryPerformAccessibilityChecks()
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.save.OriginalShare
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.feature.recovery.ShareState
import com.tworabbitssoftware.foldmark.feature.recovery.ShareTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import com.tworabbitssoftware.foldmark.testing.scenarios.Crash
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Share with the REAL app underneath (WO-12, F-73, INV-1): the Share row of SH-04 and SH-05 over a real document, Home's Share, the file provider and the
 * refusal of Foldmark's own authority from outside (F-02). The temporary copies the app would hand to Android's share sheet are recorded here instead of
 * opening the chooser ([AppShare.launcher]).
 */
@RunWith(AndroidJUnit4::class)
class ShareInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val plain: ByteArray by lazy { context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() } }

    /** What the app handed to the share sheet: the bytes of each temporary copy, in order, and the files themselves. */
    private val shared = CopyOnWriteArrayList<ByteArray>()
    private val sharedFiles = CopyOnWriteArrayList<File>()
    private lateinit var defaultLauncher: (File, String, String) -> Unit

    @Before fun setUp() {
        resetApp(compose)
        defaultLauncher = app().share.launcher
        app().share.launcher = { file, _, _ ->
            sharedFiles += file
            shared += file.readBytes()
        }
        File(app().cacheDir, AppShare.SHARE_DIR).deleteRecursively()
    }

    @After fun tearDown() {
        app().share.launcher = defaultLauncher
        File(app().cacheDir, AppShare.SHARE_DIR).deleteRecursively()
        resetApp(compose)
    }

    private fun waitUntil(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            runCatching { compose.mainClock.advanceTimeByFrame() } // the v2 rule: the screen's coroutines run only while the test moves the Compose clock
            Thread.sleep(50)
        }
    }

    private fun idOf(address: String) = DocumentIdentity.idOf(DocumentIdentity.of(address))

    private fun openedSession(): DocumentSession {
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        return app().sessions.peek(MAIN_WINDOW)!!
    }

    private fun closeSession() = compose.blockingWithClock {
        app().sessions.peek(MAIN_WINDOW)?.let {
            it.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().viewerStates.release(MAIN_WINDOW)
    }

    private val garbage = ByteArray(64) { 7 } // what a half-written file at its place can look like

    // ---------------------------------------------------------------- F-02: Foldmark's own authority is refused from outside

    /** A real temporary copy in cache/share and the address of it that Foldmark's own provider gives: something another app could be told about. */
    private fun ownAddress(): Uri {
        val file = app().share.newTarget("Cacak.pdf").also { it.writeBytes(plain) }
        return FileProvider.getUriForFile(app(), app().share.authority, file)
    }

    private fun assertRefusedAndNothingRead() {
        waitUntil("the refusal is shown") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Failed }
        assertEquals(SessionState.Failed(CannotOpenReason.NoAccess), app().sessions.peek(MAIN_WINDOW)!!.state.value)
        assertTrue("no document was registered: nothing was opened or read", app().registry.ids().isEmpty())
        assertFalse("no working copy was made", File(app().appRoot, "docs").walkTopDown().any { it.isFile })
        assertNull("it will not be reopened after a restart", app().lastDocuments.load(MAIN_WINDOW))
        assertTrue("and Home lists nothing", app().home.store.entries().isEmpty())
    }

    @Test fun anActionViewWithFoldmarksOwnAuthorityIsRefusedWithTheNoAccessReasonAndNothingIsOpenedOrRead() {
        val own = ownAddress()
        assertArrayEquals("the file really is readable through the provider: only the rule stops it", plain, context.contentResolver.openInputStream(own)!!.use { it.readBytes() })
        val view = Intent(Intent.ACTION_VIEW).setClass(context, MainActivity::class.java).setDataAndType(own, "application/pdf")
        ActivityScenario.launch<MainActivity>(view).use { assertRefusedAndNothingRead() }
    }

    @Test fun aShareOfFoldmarksOwnAuthorityIsRefusedToo() {
        val own = ownAddress()
        val send = Intent(Intent.ACTION_SEND).setClass(context, MainActivity::class.java).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, own)
        ActivityScenario.launch<MainActivity>(send).use { assertRefusedAndNothingRead() }
    }

    @Test fun theAuthorityRuleIsNotFooledByCapitalsOrAUserInfoPart() {
        val own = ownAddress()
        val host = app().share.authority
        val variants = listOf(
            own.toString().replace(host, host.uppercase()),
            own.toString().replace("content://$host", "content://0@$host"),
        )
        for (variant in variants) {
            resetApp(compose)
            File(app().cacheDir, AppShare.SHARE_DIR).deleteRecursively()
            val file = app().share.newTarget("Cacak.pdf").also { it.writeBytes(plain) }
            assertTrue(variant, AppShare.isOwnAddress(Uri.parse(variant), app().packageName))
            val view = Intent(Intent.ACTION_VIEW).setClass(context, MainActivity::class.java).setDataAndType(Uri.parse(variant), "application/pdf")
            ActivityScenario.launch<MainActivity>(view).use { assertRefusedAndNothingRead() }
            file.delete()
        }
    }

    @Test fun anAddressOfAnotherProviderIsNotTakenForFoldmarksOwn() {
        val provider = DeviceProvider(context, "normal", plain)
        assertFalse(AppShare.isOwnAddress(Uri.parse(provider.address), app().packageName))
        assertFalse(AppShare.isOwnAddress(Uri.parse("content://${app().packageName}.sharex/a"), app().packageName))
        assertFalse(AppShare.isOwnAddress(Uri.parse("file:///data/data/${app().packageName}.share/a"), app().packageName))
        val view = Intent(Intent.ACTION_VIEW).setClass(context, MainActivity::class.java).setDataAndType(Uri.parse(provider.address), "application/pdf")
        ActivityScenario.launch<MainActivity>(view).use {
            openedSession() // an ordinary "Open with" still opens
        }
    }

    // ---------------------------------------------------------------- Foldmark is left out of its own share sheet (cycle 37)

    @Test fun foldmarkIsLeftOutOfItsOwnShareSheet() {
        val copy = app().share.newTarget("Cacak.pdf").also { it.writeBytes(plain) }
        // what makes the exclusion necessary: Foldmark takes a shared PDF, so Android would list it among the targets of this very share
        val send = Intent(Intent.ACTION_SEND).setType("application/pdf")
        val targets = context.packageManager.queryIntentActivities(send, 0).map { it.activityInfo.packageName to it.activityInfo.name }
        assertTrue("Foldmark would offer itself: $targets", (context.packageName to MainActivity::class.java.name) in targets)

        val chooser = app().share.chooserFor(copy, "Cacak.pdf", "application/pdf")
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val excluded = androidx.core.content.IntentCompat.getParcelableArrayExtra(chooser, Intent.EXTRA_EXCLUDE_COMPONENTS, android.content.ComponentName::class.java)
        assertEquals("Foldmark's own activity is excluded, and nothing else", listOf(android.content.ComponentName(context.packageName, MainActivity::class.java.name)), excluded?.toList())
        // and it is still a share of that one copy
        val inner = androidx.core.content.IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
        assertEquals("application/pdf", inner.type)
        assertTrue(inner.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(FileProvider.getUriForFile(app(), app().share.authority, copy), androidx.core.content.IntentCompat.getParcelableExtra(inner, Intent.EXTRA_STREAM, Uri::class.java))
    }

    // ---------------------------------------------------------------- the 24-hour wording is spec-only (cycle 37)

    @Test fun noStringOfTheAppPromisesTwentyFourHoursAtMost() {
        // every string of every module the app is made of; the temporary copies go "after about a day", and the app never says more than that
        val classes = listOf("", ".feature.home", ".feature.recovery", ".feature.viewer", ".ui.design").mapNotNull {
            runCatching { Class.forName("com.tworabbitssoftware.foldmark$it.R\$string") }.getOrNull()
        }
        assertTrue("the string classes were found", classes.size >= 3)
        val offenders = ArrayList<String>()
        for (c in classes) for (field in c.fields) {
            val id = field.getInt(null)
            val text = runCatching { context.getString(id) }.getOrNull() ?: continue
            if (text.contains("24 hours", ignoreCase = true) || text.contains("24 h", ignoreCase = true) || text.contains("24-hour", ignoreCase = true) || text.contains("at most", ignoreCase = true) && text.contains("hours", ignoreCase = true)) {
                offenders += "${field.name}: $text"
            }
        }
        assertTrue("these strings promise a number of hours: $offenders", offenders.isEmpty())
    }

    // ---------------------------------------------------------------- the file provider serves only the temporary copies

    @Test fun theFileProviderServesATemporaryCopyByteForByteAndNothingElseOfTheApp() {
        val copy = app().share.newTarget("Čačak Ćuprija.pdf").also { it.writeBytes(plain) }
        val uri = FileProvider.getUriForFile(app(), app().share.authority, copy)
        assertEquals("content", uri.scheme)
        assertArrayEquals(plain, context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
        // not a draft, a backup, a journal or the registry: the provider has no address for them
        val private = File(app().appRoot, "docs/x/save/backup.bin").also { it.parentFile.mkdirs(); it.writeBytes(garbage) }
        try {
            FileProvider.getUriForFile(app(), app().share.authority, private)
            fail("a file of the save area must not get an address")
        } catch (_: IllegalArgumentException) {
            // as it should be
        }
        try {
            FileProvider.getUriForFile(app(), app().share.authority, File(app().filesDir, "foldmark/registry"))
            fail("the file registry must not get an address")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun theTemporaryCopiesAreRemovedAfter24HoursByTheAlarmEvenWhenNothingElseHappens() {
        val old = app().share.newTarget("old.pdf").also { it.writeBytes(plain) }
        val fresh = app().share.newTarget("fresh.pdf").also { it.writeBytes(plain) }
        val longAgo = System.currentTimeMillis() - 25 * 3_600_000L
        old.setLastModified(longAgo)
        old.parentFile!!.setLastModified(longAgo)
        context.sendBroadcast(Intent(context, SweepReceiver::class.java).setPackage(context.packageName))
        waitUntil("the old copy is removed") { !old.exists() }
        assertTrue("a copy of today stays", fresh.isFile)
    }

    // ---------------------------------------------------------------- the SH-04 row and SH-05 over a real document

    private fun launchFixture(): ActivityScenario<MainActivity> {
        val scenario = ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT))
        compose.waitUntil(20_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
        compose.waitUntil(20_000) { compose.onAllNodesWithTagCount(ViewerTags.page(0)) > 0 }
        return scenario
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagCount(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size

    private fun tapShareInTheMenu() {
        compose.onNodeWithTag(MenuTags.BUTTON).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(MenuTags.row(DocumentMenuRowId.Share)).assertIsDisplayed()
        compose.onNodeWithTag(MenuTags.row(DocumentMenuRowId.Share)).performClick()
        compose.waitForIdle()
    }

    @Test fun theShareRowOfTheDocumentMenuSharesTheSavedFileDirectlyWhenThereAreNoChanges() {
        launchFixture().use {
            tapShareInTheMenu()
            waitUntil("the share sheet would open") { shared.isNotEmpty() }
            assertEquals(1, shared.size)
            assertArrayEquals("the file as it is: no changes, nothing pending", plain, shared.single())
            compose.onNodeWithTag(ShareTags.SHEET).assertDoesNotExist()
            assertTrue("a temporary copy in the share folder, named after the file", sharedFiles.single().path.contains("/cache/share/") && sharedFiles.single().name.endsWith(".pdf"))
        }
    }

    @Test fun withUnsavedChangesTheShareRowOpensSh05AndWithChangesAndOriginalShareWhatTheyPromise() {
        launchFixture().use {
            val session = openedSession()
            highlightFirstNeedle(session)
            waitUntil("the highlight is an unsaved change") { session.edits.unsavedCount.value == 1 }
            tapShareInTheMenu()
            compose.waitUntil(20_000) { compose.onAllNodesWithTagCount(ShareTags.SHEET) > 0 }
            compose.onNodeWithTag(ShareTags.WITH_CHANGES).assertIsDisplayed()
            compose.onNodeWithTag(ShareTags.ORIGINAL).assertIsDisplayed()
            assertTrue("nothing is shared before a choice", shared.isEmpty())

            compose.onNodeWithTag(ShareTags.WITH_CHANGES).performClick()
            waitUntil("the copy with the changes") { shared.isNotEmpty() }
            val withChanges = shared.single()
            assertTrue("the attachment has the highlight", String(withChanges, Charsets.ISO_8859_1).contains("Highlight"))
            assertFalse("the original does not", String(plain, Charsets.ISO_8859_1).contains("Highlight"))
            assertTrue(withChanges.size > plain.size)
            assertEquals("the changes are still unsaved, the file is not saved by sharing", 1, session.edits.unsavedCount.value)
            assertFalse("no save was started", DocumentDirs.of(app().appRoot, session.id).journalFile.exists())

            // and the original: the file as last saved, without the changes
            shared.clear()
            tapShareInTheMenu()
            compose.waitUntil(20_000) { compose.onAllNodesWithTagCount(ShareTags.ORIGINAL) > 0 }
            compose.onNodeWithTag(ShareTags.ORIGINAL).performClick()
            waitUntil("the copy of the original") { shared.isNotEmpty() }
            assertArrayEquals(plain, shared.single())
        }
    }

    // ---------------------------------------------------------------- the pending-save rules (INV-1) in the real app

    /** A file with a pending save (a Save killed right after its journal was written): closed again when this returns. */
    private fun openFileWithAPendingSave(): Pair<DeviceProvider, DocumentId> {
        val armed = AtomicBoolean(false)
        app().saveObserver = object : SaveObserver {
            override fun step(name: String) {
                if (armed.get() && name == "after-journal") throw Crash("killed after the journal")
            }
        }
        val provider = DeviceProvider(context, "normal", plain)
        val id = idOf(provider.address)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        val session = openedSession()
        waitUntil("the recent list knows the file") { app().home.store.entry(id)?.pageCount == 3 }
        highlightFirstNeedle(session)
        armed.set(true)
        try {
            compose.blockingWithClock { app().saverOf(MAIN_WINDOW)!!.save() }
            fail("expected a kill")
        } catch (_: Crash) {
        }
        armed.set(false)
        closeSession()
        return provider to id
    }

    private fun reopenAndGetTheShareController(provider: DeviceProvider): com.tworabbitssoftware.foldmark.feature.recovery.ShareController {
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        openedSession()
        waitUntil("the share controller exists") { app().share.controllerOf(MAIN_WINDOW) != null }
        return app().share.controllerOf(MAIN_WINDOW)!!
    }

    @Test fun shareOriginalDuringAPendingSaveWithAnIntactBackupSharesTheOldVersionAndNotTheFileAtItsPlace() {
        val (provider, _) = openFileWithAPendingSave()
        provider.replaceExternally(garbage, keepTime = false) // the file at its place is no longer a whole file
        val controller = reopenAndGetTheShareController(provider)
        controller.open()
        waitUntil("SH-05 is offered") { controller.state.value is ShareState.Choosing }
        val choosing = controller.state.value as ShareState.Choosing
        assertTrue(choosing.pending)
        assertEquals(OriginalShare.OldVersion, choosing.original)
        controller.shareOriginal()
        waitUntil("the old version is shared") { shared.isNotEmpty() }
        assertArrayEquals("the old version, byte for byte, from the backup", plain, shared.single())
        assertFalse("not the file at its place", shared.single().contentEquals(garbage))
    }

    @Test fun shareOriginalDuringAPendingSaveWithADamagedBackupIsUnavailableAndSharesNothing() {
        val (provider, id) = openFileWithAPendingSave()
        val backup = DocumentDirs.of(app().appRoot, id).backupFile
        assertTrue(backup.isFile)
        backup.writeBytes(backup.readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        val controller = reopenAndGetTheShareController(provider)
        controller.open()
        waitUntil("SH-05 is offered") { controller.state.value is ShareState.Choosing }
        assertEquals(OriginalShare.Unavailable, (controller.state.value as ShareState.Choosing).original)
        controller.shareOriginal()
        Thread.sleep(500)
        assertTrue("nothing was shared: not the old version, and not the file at its place", shared.isEmpty())
        assertTrue("the pending save is untouched", DocumentDirs.of(app().appRoot, id).journalFile.isFile)
    }

    @Test fun shareWithChangesDuringAPendingSaveSharesTheCompleteNewVersion() {
        val (provider, id) = openFileWithAPendingSave()
        val controller = reopenAndGetTheShareController(provider)
        controller.open()
        waitUntil("SH-05 is offered") { controller.state.value is ShareState.Choosing }
        controller.shareWithChanges()
        waitUntil("the new version is shared") { shared.isNotEmpty() }
        assertTrue(String(shared.single(), Charsets.ISO_8859_1).contains("Highlight"))
        assertTrue("the pending save is untouched", DocumentDirs.of(app().appRoot, id).journalFile.isFile)
    }

    // ---------------------------------------------------------------- Home's Share (SH-11)

    private fun entryOf(id: DocumentId) = app().home.store.entry(id)!!

    @Test fun homeShareOfACleanFileSharesTheSavedFile() {
        val provider = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        openedSession()
        val id = idOf(provider.address)
        waitUntil("the recent list knows the file") { app().home.store.entry(id)?.pageCount == 3 }
        closeSession()
        assertEquals(HomeShareOutcome.Started, compose.blockingWithClock { app().share.shareSaved(entryOf(id)) })
        assertArrayEquals(plain, shared.single())
    }

    @Test fun homeShareOfAPendingFileSharesTheOldVersionFromTheBackupNeverTheFileAtItsPlace() {
        val (provider, id) = openFileWithAPendingSave()
        provider.replaceExternally(garbage, keepTime = false)
        assertEquals(HomeShareOutcome.Started, compose.blockingWithClock { app().share.shareSaved(entryOf(id)) })
        assertArrayEquals(plain, shared.single())
    }

    @Test fun homeShareOfAPendingFileWhoseFileIsGoneStillSharesTheOldVersion() {
        val (provider, id) = openFileWithAPendingSave()
        provider.setGone(true)
        assertEquals(HomeShareOutcome.Started, compose.blockingWithClock { app().share.shareSaved(entryOf(id)) })
        assertArrayEquals(plain, shared.single())
    }

    @Test fun homeShareOfAPendingFileWithADamagedBackupIsUnavailableAndSharesNothing() {
        val (provider, id) = openFileWithAPendingSave()
        val backup = DocumentDirs.of(app().appRoot, id).backupFile
        backup.writeBytes(backup.readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        assertArrayEquals("the file at its place is whole, and is still not sent", plain, provider.bytes())
        assertEquals(HomeShareOutcome.Unavailable, compose.blockingWithClock { app().share.shareSaved(entryOf(id)) })
        assertTrue(shared.isEmpty())
        assertFalse("no temporary file is left behind", File(app().cacheDir, AppShare.SHARE_DIR).walkTopDown().any { it.isFile })
    }

    @Test fun homeShareOfAnUnsavedFileSharesTheLastSavedFileWithoutTheChanges() {
        val provider = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        val session = openedSession()
        val id = idOf(provider.address)
        waitUntil("the recent list knows the file") { app().home.store.entry(id)?.pageCount == 3 }
        highlightFirstNeedle(session)
        waitUntil("the highlight is unsaved") { session.edits.unsavedCount.value == 1 }
        closeSession()
        assertEquals(HomeShareOutcome.Started, compose.blockingWithClock { app().share.shareSaved(entryOf(id)) })
        assertArrayEquals(plain, shared.single())
    }

    private fun highlightFirstNeedle(session: DocumentSession) {
        com.artifex.mupdf.fitz.Context.init()
        val copy = Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, File(app().cacheDir, "share-test"))
        val document = com.artifex.mupdf.fitz.Document.openDocument(copy.path)
        val x: Float
        val y: Float
        try {
            val hit = document.loadPage(0).search("needle1").first().first()
            x = (hit.ul_x + hit.lr_x) / 2f
            y = (hit.ul_y + hit.lr_y) / 2f
        } finally {
            document.destroy()
            copy.delete()
        }
        val range = compose.blockingWithClock { session.wordAt(0, x, y) }
        assertNotNull(range)
        compose.blockingWithClock { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, range!!) }
    }
}

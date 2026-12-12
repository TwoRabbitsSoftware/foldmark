// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.files.PersistableGrant
import com.tworabbitssoftware.foldmark.data.save.CopyReason
import com.tworabbitssoftware.foldmark.data.save.SaveOutcome
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FakeDocs
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Opening a file the way users do, with the real engine: through a documents provider in its own process, copied into the app's files folder first (also
 * when the provider gives a pipe that cannot seek), one identity per file whatever address it came through, never stale, and "Open with" as a private copy.
 */
class DocumentOpenInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val plain: ByteArray by lazy { context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() } }
    private val scanned: ByteArray by lazy { context.assets.open("fixtures/${Fixtures.SCANNED_IMAGE}").use { it.readBytes() } }

    @Before fun setUp() {
        resetApp()
    }

    @After fun tearDown() {
        resetApp()
    }

    private fun waitFor(timeoutMillis: Long = 30_000, condition: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < end) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return condition()
    }

    private fun session(): DocumentSession? = app().sessions.peek(MAIN_WINDOW)

    private fun openAndWait(address: String, arrival: Boolean = false): DocumentSession {
        app().openDocument(MAIN_WINDOW, Uri.parse(address), arrival)
        assertTrue("the document opens", waitFor { session()?.state?.value is SessionState.Open })
        return session()!!
    }

    /** mode no-seek: the provider gives a pipe that cannot seek; the file is copied into private storage first and opens */
    @Test fun noSeekTheFileIsCopiedIntoPrivateStorageFirstAndOpens() {
        val provider = DeviceProvider(context, "no-seek", plain)
        val s = openAndWait(provider.address)
        assertEquals(SessionState.Open(3), s.state.value)
        assertTrue("the working copy is attached", waitFor { s.workingCopy.value != null }) // a moment after the session is Open
        val copy = s.workingCopy.value!!
        assertTrue(copy.readBytes().contentEquals(plain))
        assertTrue("in the app's files folder, not the cache", copy.path.startsWith(context.filesDir.path) && !copy.path.startsWith(context.cacheDir.path))
        assertEquals("opening reads the file, never writes it", 0, provider.writeSessions())
    }

    @Test fun theChecksumAndTheRecordAreTakenWhileTheCopyIsMade() {
        val provider = DeviceProvider(context, "normal", plain)
        val s = openAndWait(provider.address)
        val entry = app().registry.entry(s.id)!!
        assertEquals(com.tworabbitssoftware.foldmark.data.files.Hashing.of(plain.inputStream()).sha256, entry.openRecord!!.sha256)
        assertEquals(plain.size.toLong(), entry.openRecord!!.sizeBytes)
        assertEquals(provider.modified(), entry.openRecord!!.modifiedMillis)
    }

    /** one identity per file: a document address and a tree address of one file give one session, one working copy */
    @Test fun theSameFileThroughADocumentAddressAndATreeAddressIsOneDocument() {
        val provider = DeviceProvider(context, "normal", plain)
        val docId = DocumentsContract.getDocumentId(Uri.parse(provider.address))
        val authority = FakeDocs.authority(context.packageName)
        val tree = DocumentsContract.buildDocumentUriUsingTree(DocumentsContract.buildTreeDocumentUri(authority, "root"), docId).toString()
        assertEquals(DocumentIdentity.of(provider.address), DocumentIdentity.of(tree))
        val first = openAndWait(provider.address)
        // the session is Open a moment before its working copy is attached: the copy this test compares must be the attached one, not the null before it
        assertTrue("the working copy is attached", waitFor { first.workingCopy.value != null })
        val firstCopy = first.workingCopy.value
        app().openDocument(MAIN_WINDOW, Uri.parse(tree))
        Thread.sleep(1_000)
        val second = session()!!
        assertEquals(first.id, second.id)
        assertEquals("the document was not reopened", firstCopy, second.workingCopy.value)
    }

    /** a file that another app changed is reloaded when picked again, never shown stale */
    @Test fun aFileAnotherAppChangedIsReloadedWhenPickedAgainWhenNothingIsUnsaved() {
        val provider = DeviceProvider(context, "replaced", plain)
        val first = openAndWait(provider.address)
        assertEquals(SessionState.Open(3), first.state.value)
        provider.replaceExternally(scanned, keepTime = false)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        // the page count shows at the moment the engine has opened the file; the session sets its working copy a moment later (the review NIT-3 of WO-11): wait for both
        assertTrue("the new content is shown, with its working copy", waitFor { (session()?.state?.value as? SessionState.Open)?.pageCount == 1 && session()?.workingCopy?.value != null })
        assertNotEquals("a new session was made", first, session())
        assertTrue(session()!!.workingCopy.value!!.readBytes().contentEquals(scanned))
    }

    /** "Open with" and share: a private copy; the grant is temporary, so Save becomes Save a copy */
    @Test fun anArrivalFileIsAPrivateCopyAndSaveBecomesSaveACopy() = runBlocking {
        val provider = DeviceProvider(context, "normal", plain)
        val s = openAndWait(provider.address, arrival = true)
        assertTrue(app().registry.entry(s.id)!!.arrival)
        val saver = app().saverOf(MAIN_WINDOW)!!
        assertEquals(SaveOutcome.NeedsSaveACopy(CopyReason.ReadOnly), saver.save())
        assertEquals(0, provider.writeSessions())
    }

    /** the persistable grant is asked for at once; a provider that gives none must not break opening */
    @Test fun askingForAPersistableGrantNeverBreaksOpening() {
        val provider = DeviceProvider(context, "normal", plain)
        PersistableGrant.take(context.contentResolver, Uri.parse(provider.address)) // true or false, but no exception
        assertEquals(SessionState.Open(3), openAndWait(provider.address).state.value)
    }

    @Test fun aFileThatIsNotThereShowsTheNotFoundReason() {
        val provider = DeviceProvider(context, "normal", plain)
        provider.setGone(true)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        assertTrue(waitFor { session()?.state?.value is SessionState.Failed })
        assertEquals(com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason.NotFound, (session()!!.state.value as SessionState.Failed).reason)
    }

    /** "Open with" from another app: an ACTION_VIEW with a content address; the app copies the file on arrival and works on its private copy */
    @Test fun openWithFromAnotherAppIsCopiedOnArrival() {
        val provider = DeviceProvider(context, "normal", plain)
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).setClass(context, MainActivity::class.java)
            .setDataAndType(Uri.parse(provider.address), "application/pdf")
        androidx.test.core.app.ActivityScenario.launch<MainActivity>(intent).use {
            assertTrue("it opens", waitFor { session()?.state?.value is SessionState.Open })
            val s = session()!!
            assertTrue("it is an arrival", app().registry.entry(s.id)!!.arrival)
            assertTrue(s.workingCopy.value!!.readBytes().contentEquals(plain))
        }
    }

    /** only content addresses are opened: a file address in an Open with is refused and nothing is read */
    @Test fun aFileAddressInOpenWithIsRefused() {
        val file = File(context.cacheDir, "outside.pdf").also { it.writeBytes(plain) }
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).setClass(context, MainActivity::class.java)
            .setDataAndType(Uri.fromFile(file), "application/pdf")
        androidx.test.core.app.ActivityScenario.launch<MainActivity>(intent).use {
            assertTrue(waitFor { session()?.state?.value is SessionState.Failed })
            assertEquals(com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason.NoAccess, (session()!!.state.value as SessionState.Failed).reason)
        }
    }

    @Test fun everythingTheAppKeepsLivesInTheFilesFolder() {
        val provider = DeviceProvider(context, "normal", plain)
        openAndWait(provider.address)
        assertTrue(File(context.filesDir, "foldmark").isDirectory)
        assertFalse("nothing for documents in the cache", File(context.cacheDir, "foldmark").exists())
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.data.files.NoAccessException
import com.tworabbitssoftware.foldmark.data.files.ResolverTargetIo
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The content-resolver door to a user's file, against the real resolver (round 3: MIN-5 and MIN-6). */
class ResolverTargetIoInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val pdf = TestPdf.build(pages = 2, padBytes = 1_000)

    /** MIN-5: a provider that answers like a FileProvider (only the size and the name, in its own order) still gives its size; nothing is read from the wrong column. */
    @Test fun metaReadsTheColumnsByNameWhenTheProviderAnswersInItsOwnOrder() {
        val provider = DeviceProvider(context, "own-columns", pdf)
        val meta = ResolverTargetIo(context.contentResolver).meta(provider.address)
        assertNotNull("the provider answered", meta)
        assertEquals("the size, from the size column", pdf.size.toLong(), meta!!.sizeBytes)
        assertNull("no modified time was given", meta.modifiedMillis)
        assertFalse("no flags were given: writing is not promised", meta.supportsWrite)
        assertTrue("the name, from the name column: ${meta.displayName}", meta.displayName.orEmpty().endsWith(".pdf"))
    }

    @Test fun metaOfAnHonestProviderHasEverything() {
        val provider = DeviceProvider(context, "normal", pdf)
        val meta = ResolverTargetIo(context.contentResolver).meta(provider.address)!!
        assertEquals(pdf.size.toLong(), meta.sizeBytes)
        assertNotNull(meta.modifiedMillis)
        assertTrue(meta.supportsWrite)
    }

    /** MIN-6: a provider that refuses access (here the Contacts provider, which needs a permission this app does not hold) is "no access", not "unknown". */
    @Test fun aRefusedAccessIsNoAccessNotAnUnknownError() {
        // The system itself refuses: this app holds no READ_CONTACTS, so opening the Contacts provider throws a SecurityException inside the resolver.
        val address = "content://com.android.contacts/contacts/1/photo"
        try {
            ResolverTargetIo(context.contentResolver).openRead(address).close()
            fail("access should have been refused")
        } catch (e: NoAccessException) {
            assertTrue("the SecurityException is the cause: ${e.cause}", e.cause is SecurityException)
        } catch (e: java.io.IOException) {
            // An image without a Contacts provider answers "no such file": then there is nothing to refuse, and the test says so instead of passing by luck.
            if (e.cause is SecurityException) fail("a SecurityException must be reported as NoAccessException, not as ${e.javaClass.simpleName}: ${e.cause}")
            org.junit.Assume.assumeTrue("no Contacts provider on this image: ${e.message}", false)
        }
        assertEquals("content", Uri.parse(address).scheme)
    }
}

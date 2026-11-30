// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * WO-28 step 8 (the lead's decision on the reviewer's MIN-1): **what D-04 says for a file the engine cannot read depends on what the app was told about it.** The engine says "not a PDF" for every file with no PDF
 * header; the session turns that into F-05's "not a PDF" only when the app was told it is a PDF, and into [CannotOpenReason.NotSupported] (the type named, or the general text) otherwise. File names are place names.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionNotSupportedTest {
    private fun TestScope.session(engine: FakeEngine) = DocumentSession(DocumentId("doc-na"), engine, this, null, retryDelayMillis = 10, edits = FakeLedger())

    private suspend fun TestScope.failedWith(hint: FormatHint, reason: CannotOpenReason = CannotOpenReason.NotAPdf): SessionState.Failed {
        val engine = FakeEngine().also { it.cannotOpenBecause = reason }
        val s = session(engine)
        s.open(noFile, null, hint = hint)
        val state = s.state.value
        s.close()
        return state as SessionState.Failed
    }

    @Test fun `told it is a PDF, a file that is not one is F-05's not a PDF`() = runTest {
        for (hint in listOf(FormatHint("application/pdf", null), FormatHint(null, "Cacak.pdf"), FormatHint("application/octet-stream", "Cuprija.pdf"), FormatHint("application/pdf", "Sabac.epub"))) {
            val f = failedWith(hint)
            assertEquals("$hint", CannotOpenReason.NotAPdf, f.reason)
            assertNull(f.typeName)
        }
    }

    @Test fun `named or typed as another format, the file is not supported and the type is named`() = runTest {
        assertEquals(SessionState.Failed(CannotOpenReason.NotSupported, "EPUB"), failedWith(FormatHint("application/epub+zip", "Cacak.epub")))
        assertEquals("a name only", SessionState.Failed(CannotOpenReason.NotSupported, "EPUB"), failedWith(FormatHint(null, "Zabalj.epub")))
        assertEquals("a name and a generic type", SessionState.Failed(CannotOpenReason.NotSupported, "DOCX"), failedWith(FormatHint("application/octet-stream", "Ljig.docx")))
        assertEquals("a format the app does not read", SessionState.Failed(CannotOpenReason.NotSupported, "ODT"), failedWith(FormatHint("application/vnd.oasis.opendocument.text", "Valjevo.odt")))
        assertEquals("a type nobody can name: the general text", SessionState.Failed(CannotOpenReason.NotSupported, null), failedWith(FormatHint("application/x-thing-we-never-heard-of", null)))
    }

    @Test fun `with neither a name nor a type the text is the general one`() = runTest {
        assertEquals(SessionState.Failed(CannotOpenReason.NotSupported, null), failedWith(FormatHint.NONE))
        assertEquals(SessionState.Failed(CannotOpenReason.NotSupported, null), failedWith(FormatHint("application/octet-stream", null)))
    }

    @Test fun `only not a PDF is turned into another reason, whatever the hint`() = runTest {
        for (reason in listOf(CannotOpenReason.Damaged, CannotOpenReason.Empty, CannotOpenReason.NotFound, CannotOpenReason.NoAccess, CannotOpenReason.Unknown)) {
            assertEquals("$reason", SessionState.Failed(reason), failedWith(FormatHint("application/epub+zip", "Cacak.epub"), reason))
        }
    }
}

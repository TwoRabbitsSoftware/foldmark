// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.files.DocumentOpener
import com.tworabbitssoftware.foldmark.data.files.FileRegistry
import com.tworabbitssoftware.foldmark.data.files.Hashing
import com.tworabbitssoftware.foldmark.data.files.KeyValueFile
import com.tworabbitssoftware.foldmark.data.files.OpenOutcome
import com.tworabbitssoftware.foldmark.data.files.RetiredFolder
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.testing.fakeprovider.MemoryTargetIo
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Opening a file (the file registry, the copy with its checksum, one identity per file) and the small file formats under it. */
class FilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val pdf = TestPdf.build(pages = 3, padBytes = 2_000)
    private val docUri = "content://com.example.docs/document/image%3A1234"
    private val treeUri = "content://com.example.docs/tree/primary%3ADocuments/document/image%3A1234"
    private val otherUri = "content://com.example.docs/document/image%3A9999"

    private fun setup(): Triple<MemoryTargetIo, FileRegistry, DocumentOpener> {
        val root = tmp.newFolder()
        val io = MemoryTargetIo()
        val registry = FileRegistry(root)
        return Triple(io, registry, DocumentOpener(io, registry, root))
    }

    // ---------------------------------------------------------------- one identity per file (F5)

    @Test fun aDocumentAddressAndATreeAddressOfOneFileAreOneIdentity() {
        assertEquals(DocumentIdentity.of(docUri), DocumentIdentity.of(treeUri))
        assertEquals(DocumentIdentity.idOf(DocumentIdentity.of(docUri)), DocumentIdentity.idOf(DocumentIdentity.of(treeUri)))
        assertNotEquals(DocumentIdentity.of(docUri), DocumentIdentity.of(otherUri))
        assertNotEquals("another provider is another file", DocumentIdentity.of(docUri), DocumentIdentity.of("content://com.example.cloud/document/image%3A1234"))
    }

    // ---------------------------------------------------------------- a document moved by Find file is found by its new address (the reviewer's MAJ-1)

    private val movedUri = "content://com.example.cloud/document/new%3A777"

    /** A document opened at [docUri], then moved to [movedUri] the way `relocate` does: same id, same working copy, the new address in its entry. */
    private fun movedDocument(): Triple<FileRegistry, DocumentOpener, com.tworabbitssoftware.foldmark.core.model.DocumentId> {
        val (io, registry, opener) = setup()
        io.add(docUri, pdf)
        io.add(movedUri, pdf)
        val first = opener.open(docUri) as OpenOutcome.Ready
        registry.put(first.entry.copy(address = movedUri, arrival = false))
        return Triple(registry, opener, first.entry.id)
    }

    @Test fun anAddressFindFileMovedADocumentToGivesThatDocumentsIdNotANewOne() {
        val (registry, _, id) = movedDocument()
        assertNotEquals("the address alone would give another id", id, DocumentIdentity.idOf(DocumentIdentity.of(movedUri)))
        assertEquals(id, registry.movedTo(movedUri))
        assertEquals(id, registry.idFor(movedUri))
        assertEquals(id, registry.find(movedUri)!!.id)
    }

    @Test fun anAddressNothingWasMovedToGivesTheIdTheAddressGivesAndTheOldAddressStillDoes() {
        val (registry, _, id) = movedDocument()
        assertNull(registry.movedTo(otherUri))
        assertEquals(DocumentIdentity.idOf(DocumentIdentity.of(otherUri)), registry.idFor(otherUri))
        assertEquals("the address the document came from still gives its own id", id, registry.idFor(docUri))
    }

    @Test fun aTreeAddressOfTheMovedFileIsFoundToo() {
        val (registry, _, id) = movedDocument()
        assertEquals(id, registry.idFor("content://com.example.cloud/tree/primary%3ADocuments/document/new%3A777"))
    }

    @Test fun openingTheMovedAddressOpensTheSameDocumentWithItsWorkingCopyAndMakesNoSecondEntry() {
        val (registry, opener, id) = movedDocument()
        val workingCopy = registry.entry(id)!!.workingCopy
        val again = opener.open(movedUri) { true } as OpenOutcome.Ready
        assertEquals("the same document", id, again.entry.id)
        assertFalse(again.isNew)
        assertEquals("its own working copy, not a new one", workingCopy, again.entry.workingCopy)
        assertEquals(movedUri, again.entry.address)
        assertEquals("no second document was made", listOf(id), registry.ids())
    }

    // ---------------------------------------------------------------- a document that became another file (Save a copy, F-71)

    @Test fun aDocumentThatBecameACopyLeavesTheFileItCameFromToANewDocumentAndKeepsItsOwnPlace() {
        val (registry, opener, id) = movedDocument()
        // what Save a copy writes in the same step as the address: the identity is the copy's
        registry.put(registry.entry(id)!!.copy(identity = DocumentIdentity.of(movedUri)))
        assertEquals("the copy's address opens the document", id, registry.idFor(movedUri))
        assertEquals(listOf(id), registry.documentsFor(movedUri))
        val again = registry.idFor(docUri)
        assertNotEquals("the file it came from is a new document", id, again)
        assertEquals("and not one of the copy's", emptyList<Any>(), registry.documentsFor(docUri))

        val opened = opener.open(docUri) { false } as OpenOutcome.Ready
        assertEquals(again, opened.entry.id)
        assertEquals("the same id on every later open", again, registry.idFor(docUri))
        assertEquals(listOf(again), registry.documentsFor(docUri))
        assertEquals("the copy's document was not moved back", movedUri, registry.entry(id)!!.address)
    }

    @Test fun aFilePickedAtTheAddressItArrivedAtIsNoLongerFromAnotherApp() {
        val (io, registry, opener) = setup()
        io.add(docUri, pdf)
        val id = (opener.open(docUri, arrival = true) as OpenOutcome.Ready).entry.id
        opener.open(docUri) { false }
        assertTrue("a reopen from Recent files keeps it", registry.entry(id)!!.arrival)
        opener.open(docUri, picked = true) { false }
        assertFalse(registry.entry(id)!!.arrival)
    }

    // ---------------------------------------------------------------- the half-done move, and one document per file (cycle 38)

    /** A document whose pending save's journal already names [movedUri] but whose registry entry still names [docUri]: a kill between relocate's two writes. */
    private fun halfMovedDocument(): Triple<FileRegistry, File, com.tworabbitssoftware.foldmark.core.model.DocumentId> {
        val root = tmp.newFolder()
        val registry = FileRegistry(root)
        val id = DocumentIdentity.idOf(DocumentIdentity.of(docUri))
        registry.put(com.tworabbitssoftware.foldmark.data.files.RegistryEntry(id, DocumentIdentity.of(docUri), docUri, "Cacak.pdf", null, null, 0))
        val dirs = DocumentDirs.of(root, id).also { it.ensure() }
        KeyValueFile.write(dirs.journalFile, linkedMapOf("targetUri" to movedUri))
        return Triple(registry, root, id)
    }

    @Test fun anOpenOfTheNewAddressFindsADocumentWhoseJournalAlreadyNamesItThoughItsEntryDoesNotYet() {
        val (registry, _, id) = halfMovedDocument()
        assertEquals(id, registry.movedTo(movedUri))
        assertEquals(id, registry.idFor(movedUri))
        assertEquals("the old address still gives the document its own id", id, registry.idFor(docUri))
        assertEquals(listOf(id), registry.documentsFor(movedUri))
    }

    @Test fun aJournalThatNamesAnotherFileDoesNotClaimAnAddress() {
        val (registry, _, id) = halfMovedDocument()
        assertNull(registry.movedTo(otherUri))
        assertEquals(DocumentIdentity.idOf(DocumentIdentity.of(otherUri)), registry.idFor(otherUri))
        assertEquals(listOf(id), registry.documentsFor(docUri))
    }

    @Test fun documentsForListsTheFilesOwnDocumentAndTheOneMovedThereAndRemoveRetiresAnEntry() {
        val (registry, _, moved) = movedDocument()
        val own = DocumentIdentity.idOf(DocumentIdentity.of(movedUri))
        assertEquals("nothing has the file's own id yet", listOf(moved), registry.documentsFor(movedUri))
        registry.put(com.tworabbitssoftware.foldmark.data.files.RegistryEntry(own, DocumentIdentity.of(movedUri), movedUri, "Other.pdf", null, null, 0))
        assertEquals(setOf(own, moved), registry.documentsFor(movedUri).toSet())
        assertTrue(registry.remove(own))
        assertNull(registry.entry(own))
        assertEquals(listOf(moved), registry.documentsFor(movedUri))
        assertFalse("nothing to remove twice", registry.remove(own))
    }

    @Test fun documentsForReturnsEveryDocumentMovedThereNotOnlyTheFirst() {
        // a kill can leave two documents naming one file: one whose entry already names it, one whose pending save's journal does (the architect's NIT-2)
        val root = tmp.newFolder()
        val registry = FileRegistry(root)
        val entryMoved = com.tworabbitssoftware.foldmark.core.model.DocumentId("moved-by-entry")
        registry.put(com.tworabbitssoftware.foldmark.data.files.RegistryEntry(entryMoved, DocumentIdentity.of(docUri), movedUri, "Cacak.pdf", null, null, 0))
        val journalMoved = com.tworabbitssoftware.foldmark.core.model.DocumentId("moved-by-journal")
        registry.put(com.tworabbitssoftware.foldmark.data.files.RegistryEntry(journalMoved, DocumentIdentity.of(otherUri), otherUri, "Zabalj.pdf", null, null, 0))
        KeyValueFile.write(DocumentDirs.of(root, journalMoved).also { it.ensure() }.journalFile, linkedMapOf("targetUri" to movedUri))
        val own = DocumentIdentity.idOf(DocumentIdentity.of(movedUri))
        registry.put(com.tworabbitssoftware.foldmark.data.files.RegistryEntry(own, DocumentIdentity.of(movedUri), movedUri, "Own.pdf", null, null, 0))
        assertEquals(setOf(entryMoved, journalMoved), registry.allMovedTo(movedUri).toSet())
        assertEquals("the open still picks the one whose entry names the address", entryMoved, registry.movedTo(movedUri))
        assertEquals("all three are the file's documents", setOf(own, entryMoved, journalMoved), registry.documentsFor(movedUri).toSet())
    }

    @Test fun theRetiredNoteIsWrittenWholeAndTheClearingIsOneRenameOutOfDocsWithItsNote() {
        val root = tmp.newFolder()
        val id = com.tworabbitssoftware.foldmark.core.model.DocumentId("retired-doc")
        val dirs = DocumentDirs.of(root, id).also { it.ensure() }
        File(dirs.work, "work-s0-1.pdf").writeText("the only copy")
        assertFalse(RetiredFolder.isNoted(dirs))
        RetiredFolder.writeNote(dirs)
        assertTrue(RetiredFolder.isNoted(dirs))
        var midClear = 0
        assertTrue(RetiredFolder.clear(root, id) { midClear++ })
        assertEquals("the test seam ran right before the rename", 1, midClear)
        assertFalse("the folder is out of docs/", dirs.root.exists())
        val moved = File(File(root, RetiredFolder.TRASH), id.value)
        assertEquals("with its working copy and its note, in one piece", "the only copy", File(File(moved, "work"), "work-s0-1.pdf").readText())
        assertTrue(File(moved, "retired.kv").isFile)
        // the same id again (retired a second time): the name in docs-trash/ is taken, so another one is used and nothing is overwritten
        val again = DocumentDirs.of(root, id).also { it.ensure() }
        File(again.work, "work-s0-2.pdf").writeText("second")
        RetiredFolder.writeNote(again)
        assertTrue(RetiredFolder.clear(root, id))
        assertEquals("the first one is untouched", "the only copy", File(File(moved, "work"), "work-s0-1.pdf").readText())
        assertEquals("second", File(File(File(root, RetiredFolder.TRASH), "${id.value}-1"), "work/work-s0-2.pdf").readText())
        assertTrue("a folder that is not there is already clear", RetiredFolder.clear(root, id))
        assertTrue("the note can be taken away when the document stays", run { RetiredFolder.writeNote(DocumentDirs.of(root, id)); RetiredFolder.removeNote(DocumentDirs.of(root, id)) })
        assertFalse(RetiredFolder.isNoted(DocumentDirs.of(root, id)))
    }

    @Test fun anAddressWithoutADocumentIdIsItsOwnIdentity() {
        assertEquals("content://media/external/file/42", DocumentIdentity.of("content://media/external/file/42"))
    }

    @Test fun theSameFileThroughTwoAddressesIsOneDocumentWithOneWorkingCopy() {
        val (io, registry, opener) = setup()
        io.add(docUri, pdf)
        io.add(treeUri, pdf)
        val first = opener.open(docUri) as OpenOutcome.Ready
        val second = opener.open(treeUri) { false } as OpenOutcome.Ready
        assertEquals(first.entry.id, second.entry.id)
        assertEquals("one working copy", first.entry.workingCopy, second.entry.workingCopy)
        assertEquals("the latest address is remembered", treeUri, registry.entry(first.entry.id)!!.address)
        assertEquals(1, first.dirs.work.listFiles()!!.size)
    }

    // ---------------------------------------------------------------- the copy on open

    @Test fun openingCopiesTheFileIntoTheFilesFolderWithItsChecksumAndRecord() {
        val (io, registry, opener) = setup()
        val doc = io.add(docUri, pdf)
        val ready = opener.open(docUri) as OpenOutcome.Ready
        assertTrue(ready.isNew)
        val copy = File(ready.entry.workingCopy!!)
        assertTrue(copy.readBytes().contentEquals(pdf))
        assertFalse("never the cache", copy.path.contains("cache"))
        assertEquals(OpenRecord(pdf.size.toLong(), doc.modified, Hashing.of(pdf.inputStream()).sha256), ready.entry.openRecord)
        assertEquals(ready.entry, registry.entry(ready.entry.id))
    }

    @Test fun aProviderThatGivesNoSizeAndNoTimeStillGetsTheChecksum() {
        val (io, _, opener) = setup()
        io.addPreset(docUri, "no-size-no-mtime", pdf)
        val ready = opener.open(docUri) as OpenOutcome.Ready
        assertEquals(OpenRecord(null, null, Hashing.of(pdf.inputStream()).sha256), ready.entry.openRecord)
    }

    @Test fun aFileThatCannotBeFoundGivesTheNotFoundReason() {
        val (_, _, opener) = setup()
        val out = opener.open(docUri)
        assertEquals(CannotOpenReason.NotFound, (out as OpenOutcome.Failed).reason)
    }

    @Test fun aFileFromOpenWithIsMarkedAsAnArrival() {
        val (io, _, opener) = setup()
        io.add(docUri, pdf)
        val ready = opener.open(docUri, arrival = true) as OpenOutcome.Ready
        assertTrue(ready.entry.arrival)
    }

    // ---------------------------------------------------------------- picking an open file again: never stale

    @Test fun pickingAFileAgainThatAnotherAppChangedReloadsItWhenNothingIsUnsaved() {
        val (io, registry, opener) = setup()
        io.add(docUri, pdf)
        val first = opener.open(docUri) as OpenOutcome.Ready
        val changed = TestPdf.build(label = "Zabalj", pages = 5, padBytes = 100)
        io.replaceExternally(docUri, changed, keepTime = false)
        val again = opener.open(docUri) { false } as OpenOutcome.Ready
        assertTrue(again.reloaded)
        assertFalse(again.changedElsewhere)
        assertNotEquals(first.entry.workingCopy, again.entry.workingCopy)
        assertTrue(File(again.entry.workingCopy!!).readBytes().contentEquals(changed))
        assertEquals(Hashing.of(changed.inputStream()).sha256, registry.entry(again.entry.id)!!.openRecord!!.sha256)
    }

    @Test fun pickingAFileAgainThatAnotherAppChangedKeepsTheWorkingCopyWhenSomethingIsUnsaved() {
        val (io, _, opener) = setup()
        io.add(docUri, pdf)
        val first = opener.open(docUri) as OpenOutcome.Ready
        io.replaceExternally(docUri, TestPdf.build(label = "Zabalj", pages = 5, padBytes = 100), keepTime = false)
        val again = opener.open(docUri) { true } as OpenOutcome.Ready
        assertFalse(again.reloaded)
        assertTrue("the next Save asks (D-07)", again.changedElsewhere)
        assertEquals(first.entry.workingCopy, again.entry.workingCopy)
    }

    /** LOW-1: the file as the last SAVE left it is what the ledger's open-time record describes; the registry's record is the older file's. The ledger's is compared first. */
    @Test fun theLedgersOpenTimeRecordIsComparedBeforeTheRegistrys() {
        val (io, _, opener) = setup()
        io.add(docUri, pdf)
        opener.open(docUri) as OpenOutcome.Ready // the registry's record is of this file
        // a save replaced the file with a bigger one; the ledger's record (written at Match) describes it, the registry's still the first file
        val saved = TestPdf.build(label = "Cacak", pages = 3, padBytes = 9_000)
        io.replaceExternally(docUri, saved, keepTime = false)
        val meta = io.meta(docUri)!!
        val ledgerRecord = OpenRecord(meta.sizeBytes, meta.modifiedMillis, Hashing.of(saved.inputStream()).sha256)

        val withLedgerRecord = opener.open(docUri, ledgerRecord = ledgerRecord) { false } as OpenOutcome.Ready
        assertFalse("the file is what the last save left: it did not change elsewhere, so no reload", withLedgerRecord.reloaded)
        assertFalse(withLedgerRecord.changedElsewhere)

        val withoutIt = opener.open(docUri) { false } as OpenOutcome.Ready
        assertTrue("against the registry's older record the same file looks changed", withoutIt.reloaded)
    }

    @Test fun pickingAnUnchangedFileAgainChangesNothing() {
        val (io, _, opener) = setup()
        io.add(docUri, pdf)
        val first = opener.open(docUri) as OpenOutcome.Ready
        val again = opener.open(docUri) as OpenOutcome.Ready
        assertFalse(again.isNew || again.reloaded || again.changedElsewhere)
        assertEquals(first.entry.workingCopy, again.entry.workingCopy)
    }

    // ---------------------------------------------------------------- part 4 (item 7): the ledger's copy first

    /** The ledger's working copy is readable but the registry names a file that is gone: that copy IS the existing one; no new seq-0 copy, no new open-time record. */
    @Test fun aReadableLedgerCopyIsTheExistingCopyWhenTheRegistryCopyIsGone() {
        val (io, registry, opener) = setup()
        io.add(docUri, pdf)
        val first = opener.open(docUri) as OpenOutcome.Ready
        val ledgerCopy = File(first.entry.workingCopy!!)
        registry.put(first.entry.copy(workingCopy = File(ledgerCopy.parentFile, "work-s0-99.pdf").path)) // the registry names a copy that is gone
        val recordBefore = registry.entry(first.entry.id)!!.openRecord
        io.replaceExternally(docUri, TestPdf.build(label = "Zabalj", pages = 5, padBytes = 100), keepTime = false) // the file looks different now
        val again = opener.open(docUri, ledgerCopy = ledgerCopy) { true } as OpenOutcome.Ready // something is unsaved: never reloaded
        assertFalse("no new copy was made", again.isNew || again.reloaded)
        assertEquals(ledgerCopy.path, again.entry.workingCopy)
        assertEquals("the registry follows the ledger", ledgerCopy.path, registry.entry(first.entry.id)!!.workingCopy)
        assertEquals("the open-time record was not overwritten with the file as it is now", recordBefore, registry.entry(first.entry.id)!!.openRecord)
        assertEquals(1, first.dirs.work.listFiles()!!.size)
        assertTrue(ledgerCopy.readBytes().contentEquals(pdf))
    }

    /** The registry has no entry at all (it was lost) but the ledger's copy is readable: an entry is built around that copy, and no new copy is made. */
    @Test fun aReadableLedgerCopyIsKeptWhenTheRegistryHasNoEntry() {
        val (io, _, firstOpener) = setup()
        io.add(docUri, pdf)
        val first = firstOpener.open(docUri) as OpenOutcome.Ready
        val ledgerCopy = File(first.entry.workingCopy!!)
        val root = tmp.newFolder()
        val freshRegistry = FileRegistry(root)
        val opener = DocumentOpener(io, freshRegistry, root)
        val again = opener.open(docUri, ledgerCopy = ledgerCopy) { true } as OpenOutcome.Ready
        assertFalse(again.isNew)
        assertEquals(ledgerCopy.path, again.entry.workingCopy)
        assertEquals(ledgerCopy.path, freshRegistry.entry(again.entry.id)!!.workingCopy)
        assertTrue("no copy was made in the new root", again.dirs.work.listFiles().orEmpty().isEmpty())
    }

    // ---------------------------------------------------------------- part 4 (item 10): meta.kv has the same format line

    /** A meta.kv with a missing or unknown format counts as "no companion record"; the one the app writes has format=2 and ends with end=1. */
    @Test fun aMetaWithNoFormatOrAnUnknownOneCountsAsNoCompanionRecord() {
        val dirs = DocumentDirs.of(tmp.newFolder(), com.tworabbitssoftware.foldmark.core.model.DocumentId("doc-Cacak")).also { it.ensure() }
        val store = SaveStore(dirs)
        store.writeMeta(SaveMeta(upToSeq = 3, incremental = true, resolved = "old"))
        assertEquals("${KeyValueFile.HEADER}\nformat=2\nupToSeq=3\nincremental=true\nresolved=old\nend=1\n", dirs.metaFile.readText())
        assertEquals(3L, store.readMeta()!!.upToSeq)
        KeyValueFile.write(dirs.metaFile, linkedMapOf("upToSeq" to "3", "incremental" to "true")) // an unmarked one, as an older test build wrote it
        assertNull(store.readMeta())
        KeyValueFile.write(dirs.metaFile, linkedMapOf("upToSeq" to "3", "incremental" to "true"), format = 1)
        assertNull(store.readMeta())
        KeyValueFile.write(dirs.metaFile, linkedMapOf("upToSeq" to "3", "incremental" to "true"), format = 3)
        assertNull(store.readMeta())
    }

    // ---------------------------------------------------------------- the small formats

    /** MAJ-B: a write that fails before the rename deletes its temporary file and leaves the old file as it was. */
    @Test fun aKeyValueWriteThatFailsLeavesNoTemporaryFileAndTheOldFileAsItWas() {
        val file = File(tmp.newFolder(), "x.kv")
        KeyValueFile.write(file, mapOf("a" to "1"))
        val before = file.readText()
        val failure = runCatching { KeyValueFile.write(file, mapOf("a" to "2", "b" to "3"), midWrite = { throw java.io.IOException("ENOSPC (No space left on device)") }) }
        assertTrue(failure.isFailure)
        assertFalse("no temporary file is left", File(file.path + ".tmp").exists())
        assertEquals("the old file is untouched", before, file.readText())
    }

    /** MAJ-B: a file that ends in the middle of a line is a write that did not finish: it reads as missing. */
    @Test fun aKeyValueFileThatEndsInTheMiddleOfALineReadsAsMissing() {
        val file = File(tmp.newFolder(), "y.kv")
        KeyValueFile.write(file, mapOf("a" to "123456"))
        assertEquals("123456", KeyValueFile.read(file)!!["a"])
        file.writeText(file.readText().dropLast(4)) // cuts the value and the final newline
        assertNull(KeyValueFile.read(file))
    }

    /** Part 3: a marked file has `format=<n>` first and `end=1` last; the marker says whether it was written to its end and which format it has. */
    @Test fun aMarkedKeyValueFileStartsWithTheFormatAndEndsWithTheEndMarker() {
        val file = File(tmp.newFolder(), "m.kv")
        KeyValueFile.write(file, linkedMapOf("a" to "1", "b" to "two\nlines"), format = 2)
        assertEquals("${KeyValueFile.HEADER}\nformat=2\na=1\nb=two\\nlines\nend=1\n", file.readText())
        val marker = KeyValueFile.markerOf(KeyValueFile.read(file)!!)
        assertTrue(marker.complete)
        assertEquals("2", marker.format)
        // cut at a line boundary: still readable, but not complete
        file.writeText(file.readText().removeSuffix("end=1\n"))
        val cut = KeyValueFile.markerOf(KeyValueFile.read(file)!!)
        assertFalse(cut.complete)
        assertEquals("2", cut.format)
        // an unmarked file has neither
        KeyValueFile.write(file, linkedMapOf("a" to "1"))
        val plain = KeyValueFile.markerOf(KeyValueFile.read(file)!!)
        assertFalse(plain.complete)
        assertNull(plain.format)
        // `end=1` somewhere in the middle is not the end
        file.writeText("${KeyValueFile.HEADER}\nformat=2\nend=1\na=1\n")
        assertFalse(KeyValueFile.markerOf(KeyValueFile.read(file)!!).complete)
        // the reserved keys cannot be used as values of a marked file
        assertTrue(runCatching { KeyValueFile.write(file, mapOf("end" to "1"), format = 2) }.isFailure)
    }

    @Test fun keyValueFilesRoundTripAndADamagedOneReadsAsMissing() {
        val file = File(tmp.newFolder(), "x.kv")
        KeyValueFile.write(file, linkedMapOf("a" to "one", "b" to "two\nlines \\ and = signs", "c" to null))
        assertEquals(mapOf("a" to "one", "b" to "two\nlines \\ and = signs"), KeyValueFile.read(file))
        file.writeText("not our header\na=b\n")
        assertNull(KeyValueFile.read(file))
        file.writeText("${KeyValueFile.HEADER}\nno equals sign here\n")
        assertNull(KeyValueFile.read(file))
        assertNull(KeyValueFile.read(File(file.parentFile, "missing.kv")))
    }

    @Test fun aKeyValueFileIsReplacedWholeAndLeavesNoTemporaryFile() {
        val file = File(tmp.newFolder(), "y.kv")
        KeyValueFile.write(file, linkedMapOf("v" to "1"))
        KeyValueFile.write(file, linkedMapOf("v" to "2"))
        assertEquals("2", KeyValueFile.read(file)!!["v"])
        assertFalse(File(file.path + ".tmp").exists())
    }

    @Test fun documentDirsPutEverythingUnderTheAppRoot() {
        val root = tmp.newFolder()
        val dirs = DocumentDirs.of(root, DocumentIdentity.idOf("x"))
        assertTrue(dirs.work.path.startsWith(root.path))
        assertTrue(dirs.save.path.startsWith(root.path))
        assertEquals("work-s0-1.pdf", dirs.also { it.ensure() }.newWorkFile(0).name)
    }
}

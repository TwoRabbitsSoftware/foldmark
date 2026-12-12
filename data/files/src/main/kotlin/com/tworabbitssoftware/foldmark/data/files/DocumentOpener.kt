// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** What opening a file gave: the file's registry entry and its folders, or the reason it could not be opened (D-04). */
sealed interface OpenOutcome {
    /**
     * @property entry the file's entry: one [DocumentId], one working copy, whatever address it came through.
     * @property isNew the working copy was made now.
     * @property changedElsewhere the file looks different from when the working copy was made, and the app kept the working copy because it holds
     * unsaved work or a pending save. The next Save shows D-07 before anything is written.
     * @property reloaded the file looked different and nothing was unsaved, so a fresh working copy was made from it: never a stale document.
     */
    class Ready(val entry: RegistryEntry, val dirs: DocumentDirs, val isNew: Boolean, val changedElsewhere: Boolean, val reloaded: Boolean) : OpenOutcome

    class Failed(val reason: CannotOpenReason) : OpenOutcome
}

/**
 * Opening a file the way users do (technical-approach section 5, step 1): through the file registry, so one original is one [DocumentId], one working copy
 * and one journal, whatever address it came through; the engine never reads the user's file, only the private working copy; and the checksum is taken
 * while the working copy is made, which reads the whole file anyway.
 *
 * Everything is made in the app's files folder, never the cache. A file that cannot seek (a pipe from a cloud provider) is no problem: it is always copied first.
 */
class DocumentOpener(
    private val io: TargetIo,
    private val registry: FileRegistry,
    private val appRoot: File,
) {
    /**
     * Opens the file at [address]. [arrival] is true for "Open with" and share (a temporary grant: the app works on its copy and Save becomes Save a copy).
     * [hasUnsavedWork] says whether the document already has edits or a pending save; then a changed file is not reloaded.
     * [ledgerRecord] is the edit ledger's open-time record (the file as the last save left it, or as the last Restore found it): it is compared first, and the
     * registry's record (taken when the working copy was made) only when the ledger has none (LOW-1).
     *
     * **This makes a working copy.** The caller must not call it while the document is read-only because its copy is missing: no new copy is made or
     * recorded then (technical-approach section 4, cycle 27).
     */
    fun open(
        address: String,
        arrival: Boolean = false,
        ledgerRecord: OpenRecord? = null,
        ledgerCopy: File? = null,
        /** The document the caller means (an entry of Home); null: the registry finds the document of the file behind [address]. */
        id: DocumentId? = null,
        /**
         * Called with the bytes copied so far and the file's size (0 when the provider does not say) while the working copy is made: the size progress of the
         * "Copying to this phone" card. It may throw a cancellation: the copy then stops at once and the partial copy is removed.
         */
        onCopyProgress: ((done: Long, total: Long) -> Unit)? = null,
        /** The person picked this file now, with Foldmark's own picker (or Find file): it is no longer "from another app", whatever it arrived as. */
        picked: Boolean = false,
        hasUnsavedWork: (DocumentId) -> Boolean = { true },
    ): OpenOutcome {
        // a document that Find file moved to this address keeps its id (and so its ledger and journal); the address alone would give another one
        val id = id ?: registry.idFor(address)
        val identity = registry.entry(id)?.identity ?: DocumentIdentity.of(address)
        val dirs = DocumentDirs.of(appRoot, id)
        val meta = io.meta(address)
        // The edit ledger's working copy is the one that counts (technical-approach section 4). While it is readable it IS the existing copy: the registry
        // follows it, and no new seq-0 copy is made and no open-time record is overwritten under the edits that refer to it.
        val existing = registry.entry(id)?.let { followLedger(it, ledgerCopy) } ?: ledgerCopy?.takeIf { it.isFile && it.canRead() }?.let { entryAround(it, address, identity, id, arrival, ledgerRecord, meta) }

        if (existing?.workingCopy != null && File(existing.workingCopy).isFile) {
            val differs = differs(ledgerRecord ?: existing.openRecord, meta)
            val unsaved = hasUnsavedWork(id)
            if (differs && !unsaved) return makeCopy(address, identity, id, dirs, arrival || (existing.arrival && !picked), isNew = false, reloaded = true, onCopyProgress = onCopyProgress)
            // keep the working copy; remember the newest address the file was reached through
            // A file that arrived from another app stays one when Recent files reopens it at the same address (the reopen is no arrival, but nothing gave the app lasting access: the keep line shows again, F-71, cycle keep-a-copy);
            // it stops being one when the person picks it, or it is reached through another address (a grant that can be kept)
            val keepsArrival = existing.arrival && !picked && (arrival || existing.address == address)
            val entry = if (existing.address != address || existing.arrival != keepsArrival) {
                existing.copy(address = address, arrival = keepsArrival).also { registry.put(it) }
            } else {
                existing
            }
            return OpenOutcome.Ready(entry, dirs, isNew = false, changedElsewhere = differs, reloaded = false)
        }
        return makeCopy(address, identity, id, dirs, arrival, isNew = true, reloaded = false, onCopyProgress = onCopyProgress)
    }

    /** The registry's entry, pointing at the ledger's working copy when that one is readable (and the registry names another, or a missing, file). */
    private fun followLedger(entry: RegistryEntry, ledgerCopy: File?): RegistryEntry {
        if (ledgerCopy == null || !ledgerCopy.isFile || !ledgerCopy.canRead()) return entry
        if (entry.workingCopy != null && File(entry.workingCopy).canonicalFile == ledgerCopy.canonicalFile) return entry
        return entry.copy(workingCopy = ledgerCopy.path, workingSeq = WorkName.parse(ledgerCopy.name)?.seq ?: entry.workingSeq).also { registry.put(it) }
    }

    /** The registry has no entry for a document whose ledger has a readable copy (the registry was lost): an entry is rebuilt around that copy. */
    private fun entryAround(copy: File, address: String, identity: String, id: DocumentId, arrival: Boolean, ledgerRecord: OpenRecord?, meta: TargetMeta?): RegistryEntry =
        RegistryEntry(
            id = id,
            identity = identity,
            address = address,
            displayName = meta?.displayName ?: address.substringAfterLast('/'),
            openRecord = ledgerRecord ?: OpenRecord(meta?.sizeBytes, meta?.modifiedMillis, null),
            workingCopy = copy.path,
            workingSeq = WorkName.parse(copy.name)?.seq ?: 0,
            arrival = arrival,
        ).also { registry.put(it) }

    private fun differs(record: OpenRecord?, meta: TargetMeta?): Boolean {
        if (record == null || meta == null) return false
        if (record.sizeBytes != null && meta.sizeBytes != null && record.sizeBytes != meta.sizeBytes) return true
        if (record.modifiedMillis != null && meta.modifiedMillis != null && record.modifiedMillis != meta.modifiedMillis) return true
        return false
    }

    private fun makeCopy(address: String, identity: String, id: DocumentId, dirs: DocumentDirs, arrival: Boolean, isNew: Boolean, reloaded: Boolean, onCopyProgress: ((Long, Long) -> Unit)? = null): OpenOutcome {
        dirs.ensure()
        val copy = dirs.newWorkFile(0)
        val digest = try {
            val size = try { io.meta(address)?.sizeBytes ?: 0L } catch (_: Exception) { 0L }
            val progress: ((Long) -> Unit)? = onCopyProgress?.let { report -> { done -> report(done, size) } }
            io.openRead(address).use { input -> copy.outputStream().use { out -> Hashing.copyAndHash(input, out, progress).also { out.flush() } } }
        } catch (e: java.util.concurrent.CancellationException) {
            copy.delete() // Cancel while the copy is made: the partial copy goes, nothing was recorded
            throw e
        } catch (e: FileNotFoundException) {
            copy.delete()
            return OpenOutcome.Failed(CannotOpenReason.NotFound)
        } catch (e: SecurityException) {
            copy.delete()
            return OpenOutcome.Failed(CannotOpenReason.NoAccess)
        } catch (e: NoAccessException) {
            // a lost grant: the provider's SecurityException, as the TargetIo reports it
            copy.delete()
            return OpenOutcome.Failed(CannotOpenReason.NoAccess)
        } catch (e: IOException) {
            copy.delete()
            return OpenOutcome.Failed(CannotOpenReason.Unknown)
        }
        // the size and time as the provider gave them at the same moment as the bytes; the checksum is of the bytes just copied
        val meta = io.meta(address)
        val entry = RegistryEntry(
            id = id,
            identity = identity,
            address = address,
            displayName = meta?.displayName ?: address.substringAfterLast('/'),
            openRecord = OpenRecord(meta?.sizeBytes, meta?.modifiedMillis, digest.sha256),
            workingCopy = copy.path,
            workingSeq = 0,
            arrival = arrival,
        )
        registry.put(entry)
        // older working copies are swept by the save code once the new one is open and no save is pending
        return OpenOutcome.Ready(entry, dirs, isNew = isNew, changedElsewhere = false, reloaded = reloaded)
    }
}

/** The persistable access grant of a file picked with `ACTION_OPEN_DOCUMENT` (technical-approach section 5, step 1). */
object PersistableGrant {
    /** The flags the picker intent must carry so the grant can be kept. */
    const val PICKER_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION

    /** Takes the grant at once. Returns false if the provider gives none (the file then works for this run, and Save may become Save a copy). */
    fun take(resolver: ContentResolver, uri: Uri): Boolean = try {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        true
    } catch (_: SecurityException) {
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}

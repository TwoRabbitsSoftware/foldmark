// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Where a document's current working copy is remembered between runs, and the journal seq it contains. The edit ledger persists the same address in
 * its swap, but its frozen interface has no call that returns it, so the registry keeps it too; [WorkingCopyResolver] settles a disagreement.
 */
interface WorkingCopyStore {
    /** The working copy the engine should open, and the journal seq it contains. Null if none was made yet. */
    fun current(): Pair<File, Long>?

    /** Remembers [file] as the working copy; it contains the edit-journal entries up to [seq]. */
    fun set(file: File, seq: Long)
}

/**
 * What makes two addresses "the same file": the provider and its document id. A document address and a tree address of one file
 * (`content://auth/document/D` and `content://auth/tree/T/document/D`) give the same identity, so they get one [DocumentId], one working copy and one
 * journal (technical-approach section 4, "one identity per file"). Two different providers showing the same bytes are two files to the app.
 * Any other address is its own identity.
 */
object DocumentIdentity {
    fun of(address: String): String {
        val schemeEnd = address.indexOf("://")
        if (schemeEnd < 0) return address
        val rest = address.substring(schemeEnd + 3).substringBefore('?').substringBefore('#')
        val authority = rest.substringBefore('/')
        val segments = rest.substringAfter('/', "").split('/')
        val at = segments.lastIndexOf("document")
        return if (at >= 0 && at + 1 < segments.size && segments[at + 1].isNotEmpty()) "$authority|${segments[at + 1]}" else address
    }

    /** A stable id from the identity: the same file always gets the same id, even if the registry file was lost. */
    fun idOf(identity: String): DocumentId {
        val md = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        return DocumentId("doc-" + md.take(12).joinToString("") { "%02x".format(it) })
    }
}

/** One file the app knows: where it is, what it looked like when it was opened, and its current working copy. */
data class RegistryEntry(
    val id: DocumentId,
    val identity: String,
    /** The latest address the file was reached through. */
    val address: String,
    val displayName: String?,
    /** Size, time and checksum of the file when its working copy was made (taken together, in one pass). */
    val openRecord: OpenRecord?,
    val workingCopy: String?,
    /** The journal seq the working copy contains. */
    val workingSeq: Long,
    /** The file came from "Open with" or share: the grant is temporary, so the app works on its private copy and Save becomes Save a copy. */
    val arrival: Boolean = false,
)

/**
 * The file registry (WO-2 extra F5): one entry per original, whatever address it came through. Each entry is one small file written whole with a rename,
 * under `<root>/registry/`. All of it lives in the app's files folder.
 */
class FileRegistry(private val root: File) {
    private val dir = File(root, "registry")

    fun entry(id: DocumentId): RegistryEntry? {
        val kv = KeyValueFile.read(File(dir, "${id.value}.kv")) ?: return null
        return try {
            RegistryEntry(
                id = id,
                identity = kv.getValue("identity"),
                address = kv.getValue("address"),
                displayName = kv["name"],
                openRecord = if (kv.containsKey("recSize") || kv.containsKey("recTime") || kv.containsKey("recSha")) {
                    OpenRecord(kv["recSize"]?.toLong(), kv["recTime"]?.toLong(), kv["recSha"])
                } else {
                    null
                },
                workingCopy = kv["wc"],
                workingSeq = kv["wcSeq"]?.toLong() ?: 0L,
                arrival = kv["arrival"] == "true",
            )
        } catch (_: NoSuchElementException) {
            null
        } catch (_: NumberFormatException) {
            null
        }
    }

    /** The entry for the file behind [address], if the app knows it (a document moved there by Find file included: see [idFor]). */
    fun find(address: String): RegistryEntry? = entry(idFor(address))

    /**
     * The id of the document that "Find file" (`DocumentSaver.relocate`) moved to [address], or null.
     *
     * A relocation keeps the document's id and writes the new address into its entry, but the id an address gives is computed from the address, and a file
     * at another place has another identity: without this lookup, opening that address again would make a NEW document, and the unsaved changes (or the
     * unfinished save) of the moved one would be left behind under the old id with nothing leading back to them (INV-1: "the way back is never hidden").
     *
     * Only a document whose id differs from the one the address itself gives can have been moved there. Two places say so: its **entry** names the address
     * (the move was finished), or its **pending save's journal** does (`targetUri`: `relocate` writes the journal first and the entry second, so a kill
     * between the two leaves only the journal pointing at the new address, and an open of that address must still find the document). If two documents name
     * the address, the moved one wins: it is the one with a history (its journal and edits), and the user pointed it here on purpose. Since cycle 38 a file
     * has at most one document (Find file refuses, or retires a clean one), so this is a tie-break for a state that a kill can leave, not a normal case.
     *
     * **Cost:** it reads every entry's small file, and every document folder's journal if there is one, on each open (no index is kept: nothing is stored
     * beside the entries, so there is no second place that could disagree with them). With N documents that is about 2N small reads, a few milliseconds up to
     * a hundred documents. **Index it** (an address to id file written by `relocate`, rebuilt from the entries when it is missing) **when a person can have more
     * than about 500 documents**, or when an open is measured to wait on it; Home's 50-entry limit does not bound the registry, which also keeps the entries
     * of files that left the list.
     */
    fun movedTo(address: String): DocumentId? = allMovedTo(address).firstOrNull()

    /**
     * EVERY document moved to [address] (cycle 40, the architect's NIT-2): the ones whose entry names it first, then the ones whose pending save's journal does.
     * [movedTo] is the first of them. After a kill there can be more than one, and the one-document rule has to look at all of them: Find file's refusal and its
     * retirement of a clean one are about every document of the file, not only the one an open would pick.
     */
    fun allMovedTo(address: String): List<DocumentId> {
        val identity = DocumentIdentity.of(address)
        val own = DocumentIdentity.idOf(identity)
        val found = LinkedHashSet<DocumentId>()
        for (id in ids()) {
            if (id == own) continue
            val entry = entry(id) ?: continue
            if (DocumentIdentity.of(entry.address) == identity) found += id
        }
        // the half-done move: the journal of a pending save already names the new place, the entry does not yet
        for (folder in File(root, "docs").listFiles().orEmpty()) {
            val id = DocumentId(folder.name)
            if (id == own) continue
            val target = KeyValueFile.read(DocumentDirs(folder).journalFile)?.get("targetUri") ?: continue
            if (DocumentIdentity.of(target) == identity) found += id
        }
        return found.toList()
    }

    /**
     * Every document the app has for the file behind [address]: the one its own id names (when it has an entry or a journal) and the ones moved there
     * ([allMovedTo], every one of them). One document per file means this is normally zero or one; Find file looks at it before it moves another document onto the file.
     */
    fun documentsFor(address: String): List<DocumentId> {
        val own = ownIdFor(address)
        val found = ArrayList<DocumentId>()
        if (entry(own) != null || DocumentDirs.of(root, own).journalFile.exists()) found += own
        for (moved in allMovedTo(address)) if (moved != own) found += moved
        return found
    }

    /**
     * The id the address itself gives. A document that **became another file** (Save a copy, F-71: its entry's identity is the copy's now) no longer stands for the file it came from:
     * opening that file again is a new document under the next id, and the copy keeps its own. A document that Find file moved keeps its identity, so it still answers to its first address.
     */
    fun ownIdFor(address: String): DocumentId {
        val identity = DocumentIdentity.of(address)
        var id = DocumentIdentity.idOf(identity)
        var next = 1
        while (true) {
            val known = entry(id) ?: return id
            // another file's identity AND another file's address: this document left (a copy saved over the same place keeps both)
            if (known.identity == identity || DocumentIdentity.of(known.address) == identity) return id
            id = DocumentIdentity.idOf("$identity#${next++}")
        }
    }

    /** Retires an entry: its small file goes (nothing else of the document's: a clean document has no unsaved changes and no pending save to keep). */
    fun remove(id: DocumentId): Boolean = File(dir, "${id.value}.kv").delete()

    /** True when an entry FILE for [id] is there, readable or not: an unreadable one still names its folder (cycle 41), so the folder is kept. */
    fun hasEntryFile(id: DocumentId): Boolean = File(dir, "${id.value}.kv").exists()

    /** The id to open [address] under: the document moved there, else the id the address gives (one id per file; see [ownIdFor]). */
    fun idFor(address: String): DocumentId = movedTo(address) ?: ownIdFor(address)

    @Throws(IOException::class)
    fun put(entry: RegistryEntry) {
        KeyValueFile.write(
            File(dir, "${entry.id.value}.kv"),
            linkedMapOf(
                "identity" to entry.identity,
                "address" to entry.address,
                "name" to entry.displayName,
                "recSize" to entry.openRecord?.sizeBytes?.toString(),
                "recTime" to entry.openRecord?.modifiedMillis?.toString(),
                "recSha" to entry.openRecord?.sha256,
                "wc" to entry.workingCopy,
                "wcSeq" to entry.workingSeq.toString(),
                "arrival" to entry.arrival.toString(),
            ),
        )
    }

    fun ids(): List<DocumentId> = dir.listFiles().orEmpty().filter { it.name.endsWith(".kv") }.map { DocumentId(it.name.removeSuffix(".kv")) }

    /** A [WorkingCopyStore] over one entry. */
    fun workingCopyStore(id: DocumentId): WorkingCopyStore = object : WorkingCopyStore {
        override fun current(): Pair<File, Long>? {
            val e = entry(id) ?: return null
            val path = e.workingCopy ?: return null
            return File(path) to e.workingSeq
        }

        override fun set(file: File, seq: Long) {
            val e = entry(id) ?: throw IOException("no registry entry for ${id.value}")
            put(e.copy(workingCopy = file.path, workingSeq = seq))
        }
    }
}

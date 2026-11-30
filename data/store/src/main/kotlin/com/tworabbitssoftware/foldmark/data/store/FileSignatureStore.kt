// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.SaveOutcome
import com.tworabbitssoftware.foldmark.core.model.SavedSignature
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.SignatureKind
import com.tworabbitssoftware.foldmark.core.model.SignatureStore
import com.tworabbitssoftware.foldmark.core.model.StrokePoint
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import com.tworabbitssoftware.foldmark.data.files.KeyValueFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID

/**
 * The saved signatures and initials (F-51, WO-23): **one small file each** (`<id>.sig`, written whole through [KeyValueFile], so a kill leaves the old file or the new one) in [folder], which the app
 * keeps **in its private storage and names in the backup rules** (`signatures`): nothing here leaves the phone, and there is no extra lock (decided by the operator, F-51).
 *
 * - **At most [SignatureStore.MAX_SAVED] in all** (signatures and initials together); a sixth is refused with [SaveOutcome.Full] and the caller places it anyway.
 * - **A file that is damaged or not understood is not listed** and is left alone: it does not break the list. (A drawn signature keeps its strokes as text, at most [MAX_POINTS] points in all; a
 *   longer drawing is thinned before it is kept.)
 * - Saving and deleting never throw: a failure is [SaveOutcome.Failed] or `false`.
 * - **Delete deletes every copy.** A save writes `<id>.sig.tmp` first and renames it, so a kill between the two leaves a `.tmp` that holds the signature, whole or in part: [delete] removes it with
 *   the `.sig`, [deleteAll] removes **every file of the folder**, and [list] sweeps the `.tmp` files left behind (saving and listing are one at a time, so none is in the middle of a write).
 * - **What "deleted" means:** the file is unlinked. On Android 10 and later the phone's file-based encryption is what protects the bytes that stay on the storage; the app promises nothing more (it does not
 *   overwrite the data).
 */
class FileSignatureStore(private val folder: File) : SignatureStore {
    private val versionFlow = MutableStateFlow(0L)

    override val version: StateFlow<Long> = versionFlow.asStateFlow()

    private fun files(): List<File> = folder.listFiles { f -> f.isFile && f.name.endsWith(EXTENSION) }?.sortedBy { it.name } ?: emptyList()

    @Synchronized override fun list(): List<SavedSignature> {
        sweepLeftovers()
        return files().mapNotNull { read(it) }.sortedWith(compareBy({ it.addedMillis }, { it.id }))
    }

    /** Removes the `.tmp` files of writes that a kill cut short (they hold a signature that was never kept, or the new text of one that was). */
    private fun sweepLeftovers() {
        folder.listFiles { f -> f.isFile && f.name.endsWith(TEMP_EXTENSION) }?.forEach { it.delete() }
    }

    @Synchronized override fun save(kind: SignatureKind, art: SignatureArt): SaveOutcome {
        if (list().size >= SignatureStore.MAX_SAVED) return SaveOutcome.Full
        val id = "s" + UUID.randomUUID().toString().replace("-", "").take(12)
        val saved = SavedSignature(id, kind, thinned(art), System.currentTimeMillis())
        return try {
            KeyValueFile.write(File(folder, id + EXTENSION), encode(saved), format = FORMAT)
            versionFlow.value += 1
            SaveOutcome.Saved(saved)
        } catch (_: IOException) {
            SaveOutcome.Failed
        }
    }

    @Synchronized override fun delete(id: String): Boolean {
        if (!id.matches(ID_PATTERN)) return false
        val copies = listOf(File(folder, id + EXTENSION), File(folder, id + EXTENSION + TEMP_EXTENSION)).filter { it.isFile }
        if (copies.isEmpty()) return false
        val deleted = copies.map { it.delete() }.all { it }
        versionFlow.value += 1 // at least one copy may be gone, also when another could not be
        return deleted
    }

    @Synchronized override fun deleteAll(): Boolean {
        var all = true
        var any = false
        // a folder that does not exist has nothing to delete; one that exists and cannot be listed (an I/O error) has files that may still be there
        val inFolder = folder.listFiles() ?: return !folder.exists()
        for (file in inFolder) { // every file of the folder: the signatures, their leftover `.tmp` files and anything else
            if (file.isDirectory) continue
            if (file.delete()) any = true else all = false
        }
        if (any) versionFlow.value += 1
        return all
    }

    private fun encode(s: SavedSignature): Map<String, String?> = LinkedHashMap<String, String?>().also { m ->
        m["kind"] = s.kind.key
        m["added"] = s.addedMillis.toString()
        when (val art = s.art) {
            is SignatureArt.Drawn -> {
                m["source"] = "drawn"
                m["strokes"] = art.strokes.joinToString(";") { stroke -> stroke.joinToString(" ") { String.format(Locale.ROOT, "%.1f,%.1f", it.x, it.y) } }
            }
            is SignatureArt.Typed -> {
                m["source"] = "typed"
                m["text"] = art.text
                m["style"] = art.style.key
            }
        }
    }

    private fun read(file: File): SavedSignature? {
        val id = file.name.removeSuffix(EXTENSION)
        if (!id.matches(ID_PATTERN)) return null
        val kv = KeyValueFile.read(file) ?: return null
        val marker = KeyValueFile.markerOf(kv)
        if (!marker.complete || marker.format != FORMAT.toString()) return null
        val added = kv["added"]?.toLongOrNull() ?: return null
        val kind = SignatureKind.of(kv["kind"])
        val art = when (kv["source"]) {
            "drawn" -> decodeStrokes(kv["strokes"] ?: return null) ?: return null
            "typed" -> {
                val text = kv["text"]?.takeIf { it.isNotBlank() } ?: return null
                SignatureArt.Typed(text, TypeStyle.of(kv["style"]) ?: return null)
            }
            else -> return null
        }
        return SavedSignature(id, kind, art, added)
    }

    private companion object {
        const val EXTENSION = ".sig"
        const val TEMP_EXTENSION = ".tmp"
        const val FORMAT = 1
        const val MAX_POINTS = 4_000
        val ID_PATTERN = Regex("s[0-9a-f]{12}")

        fun decodeStrokes(text: String): SignatureArt.Drawn? {
            if (text.isBlank() || text.length > 200_000) return null
            val strokes = ArrayList<List<StrokePoint>>()
            for (part in text.split(';')) {
                val points = ArrayList<StrokePoint>()
                for (pair in part.split(' ')) {
                    val xy = pair.split(',')
                    if (xy.size != 2) return null
                    val x = xy[0].toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
                    val y = xy[1].toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
                    points += StrokePoint(x.coerceIn(0f, SignatureArt.Drawn.PAD_WIDTH), y.coerceIn(0f, SignatureArt.Drawn.PAD_HEIGHT))
                }
                if (points.isEmpty()) return null
                strokes += points
            }
            return SignatureArt.Drawn(strokes)
        }

        /** A drawing with more than [MAX_POINTS] points is thinned (every n-th point of each stroke, the ends kept) so the file stays small. */
        fun thinned(art: SignatureArt): SignatureArt {
            if (art !is SignatureArt.Drawn) return art
            val total = art.strokes.sumOf { it.size }
            if (total <= MAX_POINTS) return art
            val every = (total + MAX_POINTS - 1) / MAX_POINTS
            return SignatureArt.Drawn(art.strokes.map { s -> s.filterIndexed { i, _ -> i % every == 0 || i == s.lastIndex } })
        }
    }
}

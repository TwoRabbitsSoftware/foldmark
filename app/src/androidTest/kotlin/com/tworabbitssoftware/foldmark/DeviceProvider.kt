// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.provider.DocumentsContract
import com.tworabbitssoftware.foldmark.data.files.ResolverTargetIo
import com.tworabbitssoftware.foldmark.data.files.TargetIo
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FakeDocs
import com.tworabbitssoftware.foldmark.testing.scenarios.ProviderControl
import java.io.File

/**
 * The user's file in the fake documents provider, which runs in its own process (`:provider`) and behaves like the bad real-world cases. The tests seed and
 * inspect its backing file directly (same app user), and the app code reaches it only through the content resolver, as it would reach a real provider.
 */
class DeviceProvider(
    private val context: Context,
    preset: String,
    original: ByteArray,
    /** A fixed token makes the same document again in a new process (the real-kill scenarios); the default is a new one. */
    token: String? = null,
    /** False when the document already exists and must be left as it is (the second process of a real-kill scenario). */
    seed: Boolean = true,
    /** The name the provider gives the document ("Cacak Cuprija.epub"); null: "<id>.pdf", as every document has always been called. */
    displayName: String? = null,
) : ProviderControl {
    private val chosenName = displayName
    private val token = token ?: java.lang.Long.toHexString(System.nanoTime())
    private val id = "$preset~${this.token}" // this.token: the parameter of the same name is null when none was given, which made every document "preset~null"
    private val authority = FakeDocs.authority(context.packageName)
    private val filesDir: File = context.filesDir

    override val address: String = DocumentsContract.buildDocumentUri(authority, id).toString()
    override val io: TargetIo = ResolverTargetIo(context.contentResolver)

    private val file get() = FakeDocs.file(filesDir, id)

    /** The provider's backing file, for a test that writes a big document straight to disk (a piece at a time) instead of through a byte array. */
    val backingFile: File get() = file

    init {
        if (seed) {
            file.writeBytes(original)
            for (suffix in listOf(".wcnt", ".cnt", ".gone", ".name")) FakeDocs.marker(filesDir, id, suffix).delete()
            chosenName?.let { FakeDocs.marker(filesDir, id, ".name").writeText(it) }
        }
    }

    override fun bytes(): ByteArray = file.readBytes()

    override fun modified(): Long? = if (FakeDocs.behaviourOf(id) == "no-size-no-mtime") null else file.lastModified()

    override fun writeSessions(): Int = FakeDocs.marker(filesDir, id, ".wcnt").let { if (it.exists()) it.readText().trim().toInt() else 0 }

    override fun replaceExternally(bytes: ByteArray, keepTime: Boolean) {
        val time = file.lastModified()
        file.writeBytes(bytes)
        file.setLastModified(if (keepTime) time else time + 5_000)
    }

    override fun setGone(gone: Boolean) {
        val marker = FakeDocs.marker(filesDir, id, ".gone")
        if (gone) marker.writeText("gone") else marker.delete()
    }

    override fun newDocument(name: String): String {
        val copyId = "normal~$name-$token"
        FakeDocs.file(filesDir, copyId).writeBytes(ByteArray(0))
        return DocumentsContract.buildDocumentUri(authority, copyId).toString()
    }

    override fun bytesOf(address: String): ByteArray {
        val docId = DocumentsContract.getDocumentId(android.net.Uri.parse(address))
        return FakeDocs.file(filesDir, docId).readBytes()
    }

    override fun allowLaterWrites() {
        FakeDocs.marker(filesDir, id, ".cnt").writeText("healthy")
    }
}

/** A real provider process needs more patience than memory: pipes, a process that starts on demand, a slow provider that keeps writing. */
internal val DEVICE_PATIENCE = com.tworabbitssoftware.foldmark.data.save.Patience(quietMillis = 1_800, timeoutMillis = 40_000, pollMillis = 100)

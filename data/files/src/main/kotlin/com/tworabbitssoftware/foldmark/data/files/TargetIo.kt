// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.system.Os
import java.io.Closeable
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * What the app can find out about a user's file without reading it. Any part can be missing: some providers give no size and no modified
 * time ([technical-approach section 5, step 6]).
 */
data class TargetMeta(
    val sizeBytes: Long?,
    val modifiedMillis: Long?,
    /** `FLAG_SUPPORTS_WRITE`: false means the provider says the file cannot be written where it is. */
    val supportsWrite: Boolean,
    val displayName: String?,
)

/** The provider refused access to the file (a lost or never-given grant): the screens say "no access", not "unknown". */
class NoAccessException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Where the bytes of a write go. The caller always closes it. */
interface WriteSink : Closeable {
    @Throws(IOException::class)
    fun write(buffer: ByteArray, offset: Int, length: Int)

    /**
     * After the last [write] and before [finish]: cuts the file at [size] **on the descriptor that was just written**, never by opening the file
     * again (a provider that cuts the file when it is opened in `"w"` would empty it, and the cut would then fill it with zeros). False when the
     * provider cannot (a pipe says no). Never throws.
     */
    fun trimTo(size: Long): Boolean

    /** Flushes and makes the bytes durable. A pipe cannot be synced; that is not an error. */
    @Throws(IOException::class)
    fun finish()
}

/**
 * The one door to the user's file (the "target"). Everything that touches a file through the system picker goes through here, so the save
 * logic can be tested against a provider that misbehaves in a chosen way (`testing/fakeprovider`) and, in plain unit tests, against one in memory.
 */
interface TargetIo {
    /** Size, time, flags and name, or null when the provider cannot describe the file now (it is gone, or the grant is lost). Never throws. */
    fun meta(address: String): TargetMeta?

    /** A stream over the file's bytes. May not be seekable. Throws [IOException] when the file cannot be read. */
    @Throws(IOException::class)
    fun openRead(address: String): InputStream

    /** Opens the file for writing in [mode] (`"wt"` truncates, `"w"` may not). Throws when the provider refuses the mode. */
    @Throws(IOException::class)
    fun openWrite(address: String, mode: String): WriteSink
}

/**
 * [TargetIo] over Android's content resolver: `content://` addresses of documents providers, and the app's own files in Downloads.
 *
 * [ownPackage] is the running app's package (the test and store builds differ). Null: no file of the media store counts as writable.
 */
class ResolverTargetIo(private val resolver: ContentResolver, private val ownPackage: String? = null) : TargetIo {
    /**
     * True for a file of the media store's Downloads that **this app made**: the media store keeps the maker's package (Android 10 and later). Asking it needs no stored list that could fall out of step,
     * and after a reinstall the old files are no longer the app's (Save then offers Save a copy).
     */
    private fun isOwnDownload(address: String): Boolean = ownPackage != null && DownloadsStore.isDownloadsAddress(address) && try {
        resolver.query(Uri.parse(address), arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME), null, null, null)?.use { it.moveToFirst() && it.getString(0) == ownPackage } == true
    } catch (_: Exception) {
        false
    }

    override fun meta(address: String): TargetMeta? = try {
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        )
        // Columns are read by NAME: a provider may give other columns, in another order, or fewer than asked (FileProvider addresses do).
        // The media store (a file of Downloads) refuses a column it does not have: then everything it has is asked for.
        val uri = Uri.parse(address)
        val answer = try {
            resolver.query(uri, columns, null, null, null)
        } catch (_: IllegalArgumentException) {
            resolver.query(uri, null, null, null, null)
        }
        answer?.use { cursor ->
            if (!cursor.moveToFirst()) {
                null
            } else {
                fun index(name: String): Int = cursor.getColumnIndex(name)
                fun longOf(name: String): Long? = index(name).let { if (it < 0 || cursor.isNull(it)) null else cursor.getLong(it) }
                val flagsAt = index(DocumentsContract.Document.COLUMN_FLAGS)
                val nameAt = index(DocumentsContract.Document.COLUMN_DISPLAY_NAME).takeIf { it >= 0 } ?: cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                TargetMeta(
                    sizeBytes = longOf(DocumentsContract.Document.COLUMN_SIZE) ?: longOf(OpenableColumns.SIZE),
                    modifiedMillis = longOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                    // The media store gives no flags: only a file of Downloads that Foldmark made (F-71) counts as writable there.
                    supportsWrite = isOwnDownload(address) ||
                        (flagsAt >= 0 && !cursor.isNull(flagsAt) && (cursor.getInt(flagsAt) and DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0),
                    displayName = if (nameAt < 0 || cursor.isNull(nameAt)) null else cursor.getString(nameAt),
                )
            }
        }
    } catch (_: Exception) {
        null
    }

    override fun openRead(address: String): InputStream =
        try {
            resolver.openInputStream(Uri.parse(address)) ?: throw FileNotFoundException("no stream for the file")
        } catch (e: IOException) {
            throw e
        } catch (e: SecurityException) {
            throw NoAccessException("access to the file was refused", e)
        } catch (e: Exception) {
            throw IOException("the file could not be read: ${e.javaClass.simpleName}", e)
        }

    override fun openWrite(address: String, mode: String): WriteSink {
        val descriptor = try {
            resolver.openFileDescriptor(Uri.parse(address), mode) ?: throw IOException("the provider gave no descriptor for mode $mode")
        } catch (e: IOException) {
            throw e
        } catch (e: SecurityException) {
            throw NoAccessException("access to the file was refused for mode $mode", e)
        } catch (e: Exception) {
            // IllegalArgumentException ("Unsupported mode") and so on: the provider refused this mode.
            throw IOException("mode $mode refused: ${e.javaClass.simpleName}", e)
        }
        return DescriptorSink(descriptor)
    }

    private class DescriptorSink(private val descriptor: ParcelFileDescriptor) : WriteSink {
        private val out = ParcelFileDescriptor.AutoCloseOutputStream(descriptor)
        private var failed = false

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            try {
                out.write(buffer, offset, length)
            } catch (e: IOException) {
                failed = true
                throw e
            }
        }

        override fun trimTo(size: Long): Boolean = try {
            out.flush()
            Os.ftruncate(descriptor.fileDescriptor, size)
            true
        } catch (_: Exception) {
            false // a pipe cannot be cut; the read-back decides
        }

        override fun finish() {
            out.flush()
            try {
                out.fd.sync()
            } catch (_: Exception) {
                // a pipe cannot be synced
            }
        }

        override fun close() {
            if (failed) {
                // tell the provider the write did not complete, instead of letting it think it did
                runCatching { descriptor.closeWithError("write failed") }
            } else {
                out.close()
            }
        }
    }
}

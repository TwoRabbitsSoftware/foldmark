// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenException
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import java.io.FileNotFoundException

/**
 * M1a stand-in for file access (WO-2 replaces it with the real pickers, grants and the working copy).
 *
 * Opens the picked file read-only in the app process and hands the engine a descriptor, never the `content://` address.
 * A descriptor that cannot seek (a pipe from a cloud provider) is refused here, because MuPDF must seek; the real
 * implementation copies such files first.
 *
 * Every failure says why ([CannotOpenException]), so the screen can show D-04's reason.
 */
class UriFdProvider(
    private val resolver: ContentResolver,
    private val uri: Uri,
) : FdProvider {
    override fun open(): ParcelFileDescriptor {
        if (!isAllowedOpenScheme(uri.scheme)) throw CannotOpenException(CannotOpenReason.NoAccess, "Only content addresses are opened")
        val descriptor = try {
            resolver.openFileDescriptor(uri, "r")
        } catch (e: FileNotFoundException) {
            throw CannotOpenException(CannotOpenReason.NotFound, "The file could not be found", e)
        } catch (e: SecurityException) {
            throw CannotOpenException(CannotOpenReason.NoAccess, "The file is no longer available to this app", e)
        } ?: throw CannotOpenException(CannotOpenReason.NotFound, "The file could not be opened")
        if (!descriptor.isSeekable()) {
            descriptor.close()
            throw CannotOpenException(CannotOpenReason.Unknown, "The file cannot be read in place and must be copied first")
        }
        return descriptor
    }
}

/**
 * Only `content://` addresses are opened from outside the app. A `file://` address would be read with the app's own rights, including its
 * private files (working copies, backups); every other scheme is refused too. D-04 shows the no-access reason for them.
 */
fun isAllowedOpenScheme(scheme: String?): Boolean = scheme == "content"

/** True when the descriptor can seek (a real file). A pipe, as some cloud providers give, cannot. */
fun ParcelFileDescriptor.isSeekable(): Boolean = try {
    Os.lseek(fileDescriptor, 0, OsConstants.SEEK_CUR)
    true
} catch (e: ErrnoException) {
    false
}

/** The MIME types of the files the app opens. */
object PdfMime {
    const val PDF = "application/pdf"
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenException
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import java.io.File
import java.io.FileNotFoundException

/** An [FdProvider] that reads one private file. Test engines read [file] directly, because a unit test has no descriptors. */
interface PrivateFileSource : FdProvider {
    val file: File
}

/**
 * The engine's source for a working copy: a **new** read-only descriptor of [file] on every call. The session replaces its source whenever it swaps
 * to a new working copy, so this always names the current one (technical-approach section 4).
 */
class FileSource(override val file: File) : PrivateFileSource {
    override fun open(): ParcelFileDescriptor =
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e: FileNotFoundException) {
            throw CannotOpenException(CannotOpenReason.NotFound, "The working copy is missing", e)
        }
}

/** True when the descriptor can seek (a real file). A pipe, as some cloud providers give, cannot. */
fun ParcelFileDescriptor.canSeek(): Boolean = try {
    Os.lseek(fileDescriptor, 0, OsConstants.SEEK_CUR)
    true
} catch (_: ErrnoException) {
    false
}

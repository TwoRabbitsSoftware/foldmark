// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import java.io.IOException

/**
 * Whether [picked] and [own] are one file, asked before a copy is written to [picked]: the same address, or the same name and the same bytes, since another provider can name the same file (the system picker's
 * address for a file of Downloads is not the media store's). A file that is only identical counts too, and so does one with the same name and size that cannot be read: either costs the person another name and
 * nothing else, while a wrong write costs the original.
 */
fun TargetIo.isSameFile(picked: String, own: String): Boolean {
    if (DocumentIdentity.of(picked) == DocumentIdentity.of(own)) return true
    val a = meta(picked) ?: return false
    val b = meta(own) ?: return false
    if (a.displayName == null || a.displayName != b.displayName || a.sizeBytes == null || a.sizeBytes == 0L || a.sizeBytes != b.sizeBytes) return false
    return try {
        openRead(picked).use { Hashing.of(it) } == openRead(own).use { Hashing.of(it) }
    } catch (_: IOException) {
        true // the names and sizes match and the bytes cannot be compared
    }
}

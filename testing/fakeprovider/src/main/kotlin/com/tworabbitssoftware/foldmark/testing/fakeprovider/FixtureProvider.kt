// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.fakeprovider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import java.io.File
import java.io.FileNotFoundException

/**
 * A stand-in for the system file picker, for debug builds and tests only: it hands out a descriptor for a
 * `content://` address, the way a document provider does. It serves only the shared fixtures. WO-2 adds the full fake provider
 * (slow, read-only, non-seekable and so on) in this module.
 */
class FixtureProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = requireNotNull(context)
        val name = uri.lastPathSegment ?: throw FileNotFoundException("No file name")
        if (!name.matches(Regex("[A-Za-z0-9._-]+"))) throw FileNotFoundException("Not a fixture: $name")
        if (mode != "r") throw FileNotFoundException("Fixtures are read only")
        val file = File(File(context.cacheDir, "fixtures"), name)
        if (!file.exists()) {
            try {
                Fixtures.copyTo(context, name, file.parentFile!!)
            } catch (e: java.io.IOException) {
                throw FileNotFoundException("No fixture $name")
            }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "application/pdf"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        /** The address of fixture [name] in this app. */
        fun uriFor(context: Context, name: String): Uri = Uri.parse("content://${context.packageName}.fixtures/$name")
    }
}

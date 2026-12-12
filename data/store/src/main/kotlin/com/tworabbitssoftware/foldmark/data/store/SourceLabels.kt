// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import java.net.URI

/**
 * The "source" Home shows under a file's name (F-03): the storage provider's name, such as "Downloads" or "Drive", or null when it is unknown (Home then says
 * "Opened from another app"). Android gives no folder path for most files (Q-05), so the provider is all there is.
 */
object SourceLabels {
    private const val MEDIA_AUTHORITY = "media"

    private val known = mapOf(
        "com.android.providers.downloads.documents" to "Downloads",
        "com.android.providers.media.documents" to "Media",
        "com.android.externalstorage.documents" to "Phone storage",
        "com.google.android.apps.docs.storage" to "Drive",
        "com.google.android.apps.docs.storage.legacy" to "Drive",
    )

    /** The provider's authority of a `content://` [address], or null. */
    fun authorityOf(address: String): String? = try {
        URI(address).takeIf { it.scheme == "content" }?.authority
    } catch (_: Exception) {
        null
    }

    /**
     * The label for [address]. A file that came through "Open with" or share ([arrival]) is always "Opened from another app" (null here): its address is a
     * temporary one that belongs to the other app. [providerName] may know the provider's own display name; the table above comes first.
     */
    fun of(address: String, arrival: Boolean, providerName: (String) -> String? = { null }): String? {
        if (arrival) return null
        val authority = authorityOf(address) ?: return null
        // a file Foldmark itself saved to Downloads (F-71, cycle keep-a-copy): the media store's address of a file in Downloads
        if (authority == MEDIA_AUTHORITY && address.contains("/downloads/")) return "Downloads"
        return known[authority] ?: providerName(authority)?.takeIf { it.isNotBlank() }
    }
}

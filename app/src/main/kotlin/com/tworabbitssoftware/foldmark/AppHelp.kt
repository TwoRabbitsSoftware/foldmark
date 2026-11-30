// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpEnvironment
import com.tworabbitssoftware.foldmark.feature.settings.help.LibraryLicence
import com.tworabbitssoftware.foldmark.feature.settings.help.SourceCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * What Help and about (S-09, WO-14) asks of the app: the version, the licence texts and the list of libraries (both in the app's assets, so they read offline: the build writes
 * `licenses/libraries.txt` from its real list of libraries, see `app/build.gradle.kts`), and the browser for the source-code link.
 */
class AppHelp(private val app: Application) : HelpEnvironment {
    override val version: String by lazy {
        // the version the build says; the file is unreadable only if the package vanished under us
        runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty()
    }

    override suspend fun licenceText(asset: String): String? = readAsset(asset)

    override suspend fun libraries(): List<LibraryLicence> {
        val text = readAsset("libraries.txt") ?: return emptyList()
        return text.lines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size == 3) LibraryLicence(parts[0], parts[1], parts[2]) else null
        }
    }

    override suspend fun bundledFonts(): Set<String> = readAsset("fonts.txt").orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /** How the source-code link is started; a test replaces it to see what would open (the real one starts the phone's browser). */
    internal var launch: (Intent) -> Unit = { intent -> app.startActivity(intent) }

    override fun openSourceCode(): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, SourceCode.URL.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            launch(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    private suspend fun readAsset(name: String): String? = withContext(Dispatchers.IO) {
        try {
            app.assets.open("licenses/$name").use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (_: IOException) {
            null
        }
    }
}

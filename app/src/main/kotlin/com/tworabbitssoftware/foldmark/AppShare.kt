// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.FailureLog
import com.tworabbitssoftware.foldmark.core.model.FileFormats
import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.save.FailReason
import com.tworabbitssoftware.foldmark.data.save.ShareCopies
import com.tworabbitssoftware.foldmark.data.save.ShareCopyOutcome
import com.tworabbitssoftware.foldmark.data.save.ShareFolder
import com.tworabbitssoftware.foldmark.data.store.RecentEntry
import com.tworabbitssoftware.foldmark.feature.recovery.ShareController
import com.tworabbitssoftware.foldmark.feature.recovery.asShareSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** The answer of Home's Share (SH-11). */
sealed interface HomeShareOutcome {
    /** Android's share sheet was opened with a temporary copy. */
    data object Started : HomeShareOutcome

    /** A save is pending and its backup does not match the record: the file may be incomplete, so nothing is shared. */
    data object Unavailable : HomeShareOutcome

    data class Failed(val reason: FailReason) : HomeShareOutcome
}

/**
 * Share at the app level (F-73, WO-12): the temporary copies and their folder, the file provider that hands them to the receiving app, the SH-05 controllers
 * of the windows, and Home's Share (SH-11).
 *
 * - **The copies** live in `cache/share`, one folder each (see [ShareFolder]), and are removed after about a day (03, F-73): those older than 24 hours go at
 *   every share and every look at Home, a daily alarm ([SweepReceiver]) removes them even when the app is not used, and Android may clear the cache sooner. A
 *   restart of the phone or a delayed alarm can keep one longer, until the app runs again: the app promises "about a day", never "24 hours at most".
 * - **Foldmark's own `FileProvider` authority** is [authority]. It only ever serves files of `cache/share`. [isOwnAddress] is what the open path asks, so
 *   another app cannot point Foldmark at its own shared files (F-02).
 */
class AppShare(private val app: FoldmarkApp) {
    val authority: String get() = authorityOf(app.packageName)

    val folder = ShareFolder(File(app.cacheDir, SHARE_DIR))

    private class Bound(val session: DocumentSession, val controller: ShareController)

    private val controllers = ConcurrentHashMap<String, Bound>()

    /** Removes the temporary copies older than 24 hours. Runs off the main thread. */
    fun sweep(): Int = try {
        folder.sweep()
    } catch (e: Exception) {
        FailureLog.warn(TAG, "The old temporary copies could not be removed", e)
        0
    }

    /** The SH-05 controller of the document open in [windowKey]; a new one for a new document. Null when none is open. */
    fun controllerOf(windowKey: String): ShareController? {
        val saver = app.saverOf(windowKey) ?: return null
        val session = app.sessions.peek(windowKey) ?: return null
        controllers[windowKey]?.let { if (it.session === session) return it.controller }
        val made = ShareController(
            source = saver.asShareSource(session),
            scope = app.appScope,
            fileName = { withContext(Dispatchers.IO) { app.registry.entry(session.id)?.displayName } ?: app.getString(R.string.file_name_fallback) },
            newTarget = { name -> withContext(Dispatchers.IO) { newTarget(name, session.format.value) } },
            launch = { file, name -> launchTyped(file, name, shareTypeOf(session.format.value, session.formatHint, name, file)) },
        )
        controllers[windowKey] = Bound(session, made)
        return made
    }

    /**
     * A new, empty place for one temporary copy; the older ones are swept first. A file that is not a PDF is named with **no ".pdf"** (its own ending is given once its type is known: [launchTyped]); [format] null is a PDF, as every
     * file was before other types.
     */
    fun newTarget(displayName: String?, format: DocumentFormat? = DocumentFormat.Pdf): File {
        sweep()
        return folder.newFile(displayName, forPdf = format == null || format == DocumentFormat.Pdf)
    }

    /** Hands [file] to [launcher] with its own ending (a name with none gets the ending of [type]: [ShareFolder.endedFor]) and the type it is sent as. */
    private fun launchTyped(file: File, displayName: String, type: String) = launcher(ShareFolder.endedFor(file, type), displayName, type)

    /** Opens the share sheet for a finished temporary copy (the file, its name and the type it is sent as). A seam: a test records the copies instead of opening Android's chooser. */
    @Volatile var launcher: (File, String, String) -> Unit = { file, name, type -> launch(file, name, type) }

    /**
     * The type [file] is sent as (F-98, cycle 65): what the app opened it as ([format]), not the name alone ([FileFormats.shareTypeOf]). For a picture whose type neither the hint nor the name says, the first bytes of the copy tell.
     */
    fun shareTypeOf(format: DocumentFormat?, hint: FormatHint?, displayName: String, file: File): String {
        val head = if (format == DocumentFormat.Image) runCatching { file.inputStream().use { input -> ByteArray(HEAD_BYTES).let { buffer -> buffer.copyOf(maxOf(input.read(buffer), 0)) } } }.getOrNull() else null
        return FileFormats.shareTypeOf(format, hint, displayName, head)
    }

    /**
     * The chooser Android shows for [file] (a finished temporary copy): the file is handed over with read access to that one file, and **Foldmark is left out of
     * its own share sheet** (`EXTRA_EXCLUDE_COMPONENTS`): it takes shared PDFs, so without this it would offer itself, and the copy would come back as an
     * "Open with" arrival of a file that is already here (cycle 37, 03 F-73).
     */
    fun chooserFor(file: File, displayName: String, type: String): Intent {
        val uri = FileProvider.getUriForFile(app, authority, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            // Share sends the file itself (F-98), as the type it was recognised as (never a PDF for a file that is not one)
            this.type = type
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, displayName)
            clipData = ClipData.newRawUri(displayName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, null).apply {
            putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(app, MainActivity::class.java)))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /** Opens Android's share sheet for [file] (a finished temporary copy). */
    fun launch(file: File, displayName: String, type: String) {
        app.startActivity(chooserFor(file, displayName, type))
        scheduleSweep()
    }

    /** An alarm a day (less a margin) from now removes what this share left, even when the app is not running then. */
    private fun scheduleSweep() {
        try {
            val alarms = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = PendingIntent.getBroadcast(app, 0, Intent(app, SweepReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            alarms.set(AlarmManager.RTC, System.currentTimeMillis() + ShareFolder.MAX_AGE_MILLIS - SWEEP_MARGIN_MILLIS, intent)
        } catch (e: Exception) {
            FailureLog.warn(TAG, "The sweep of the temporary copies could not be scheduled", e)
        }
    }

    /**
     * Home's Share (SH-11) for a file that is not open: what "Share original" would send. A clean or unsaved file: the file as it was last saved. A pending
     * save: the old version from its backup when the backup matches the record, else [HomeShareOutcome.Unavailable]; never the file at its place.
     */
    suspend fun shareSaved(entry: RecentEntry): HomeShareOutcome = withContext(Dispatchers.IO) {
        val target = newTarget(entry.name, entry.format)
        val copies = ShareCopies(DocumentDirs.of(app.appRoot, entry.id), app.targetIo)
        when (val outcome = copies.original(entry.address, target)) {
            ShareCopyOutcome.Ready -> {
                launchTyped(target, entry.name, shareTypeOf(entry.format, null, entry.name, target))
                HomeShareOutcome.Started
            }
            ShareCopyOutcome.OldVersionUnavailable -> HomeShareOutcome.Unavailable
            ShareCopyOutcome.ChangesUnavailable -> HomeShareOutcome.Failed(FailReason.Unknown)
            is ShareCopyOutcome.Failed -> HomeShareOutcome.Failed(outcome.reason)
        }
    }

    companion object {
        private const val TAG = "Share"
        private const val HEAD_BYTES = 16
        const val SHARE_DIR = "share"
        private const val SWEEP_MARGIN_MILLIS = 60L * 60 * 1000

        /** Foldmark's own file provider authority; the manifest declares the same text with `${applicationId}`. */
        fun authorityOf(packageName: String) = "$packageName.share"

        /**
         * True when [uri] is a `content://` address of Foldmark's own file provider: another app must not be able to point Foldmark at its own shared files, so
         * the open path refuses it (F-02). The host is compared, so a user-info part (`content://0@authority/...`) or capitals change nothing.
         */
        fun isOwnAddress(uri: Uri, packageName: String): Boolean = uri.scheme == "content" && uri.host.equals(authorityOf(packageName), ignoreCase = true)
    }
}

/** The alarm [AppShare] sets: removes the temporary copies that are old enough, even when the app was not running. */
class SweepReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? FoldmarkApp ?: return
        val pending = goAsync()
        Thread {
            try {
                app.share.sweep()
            } finally {
                pending.finish()
            }
        }.start()
    }
}

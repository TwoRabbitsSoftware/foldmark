// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.core.model.SelectionAction
import com.tworabbitssoftware.foldmark.core.model.SelectionActionId
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

/**
 * **One activity of another app that takes text** (F-35, Android's "process text"): what SH-13 shows of it and what the words are sent to. [actionName] is the action's own name ("Translate"),
 * [appName] the app's, [icon] the activity's (the app's when it has none of its own).
 */
class LookUpApp(val component: ComponentName, val actionName: String, val appName: String, val icon: Drawable?) {
    /** The name that says which app gets the words, for "Couldn't open *app*." */
    val shownName: String get() = appName.ifBlank { actionName }
}

/**
 * **The seam to the apps that take text** (F-35): the list, and the one call that sends words. Asked each time the card opens, so an app installed meanwhile shows. A test replaces it
 * (FoldmarkApp.lookUpApps) with a fake: no app at all, or an app that cannot be started.
 */
interface LookUpApps {
    /** Whether any app takes text now (and Foldmark can start it). Asked each time the card opens: the system's list alone, no labels and no icons. Sends nothing. */
    fun hasApps(): Boolean

    /** The apps that take text now, in the order Android gives them, without Foldmark itself, with their labels and icons. Asked when SH-13 opens. Sends nothing. */
    fun apps(): List<LookUpApp>

    /** Starts [app] with [words]. May throw [ActivityNotFoundException] (uninstalled meanwhile) or [SecurityException] (it refuses). */
    fun send(app: LookUpApp, words: String)
}

/** The rules of the Look up row that need no Android: why it is unavailable, and what SH-13 writes for a row. */
object LookUp {
    /** At most this many characters (ESTIMATE: a common limit of translators; F-35). */
    const val MAX_CHARS = 5_000

    enum class Why {
        /** Foldmark has not read what the file allows yet: unavailable, no reason (as Copy). */
        Unknown,

        /** The author restricted copying: the same rule as Copy and Share text (F-04). */
        Restricted,

        /** No app on the phone takes text. */
        NoApp,

        /** More than [MAX_CHARS] selected. */
        TooLong,
    }

    /** Why the row is unavailable now, or null when it can be used. The order is the author's say first, then the apps, then the length. */
    fun why(copyAllowed: Boolean?, appCount: Int, chars: Int): Why? = when {
        copyAllowed == null -> Why.Unknown
        !copyAllowed -> Why.Restricted
        appCount == 0 -> Why.NoApp
        chars > MAX_CHARS -> Why.TooLong
        else -> null
    }

    /** SH-13 writes the app's name under the action's name only when it is a different one. */
    fun showsAppName(actionName: String, appName: String): Boolean = appName.isNotBlank() && appName != actionName

    /** What a screen reader says for a row: the action and, when different, the app. */
    fun spokenRow(actionName: String, appName: String): String = if (showsAppName(actionName, appName)) "$actionName, $appName" else actionName

    /**
     * Whether Foldmark can start an activity that takes text (MINOR-1 of the spec review): it is [exported], and it has no [permission] guard or one that [held] says Foldmark holds. A guarded or unexported activity
     * would throw `SecurityException` when started, so it is not listed in SH-13.
     */
    fun startable(exported: Boolean, permission: String?, held: (String) -> Boolean): Boolean = exported && (permission.isNullOrEmpty() || held(permission))

    /** The list without Foldmark itself ([ownPackage]): the app is never offered its own words back. */
    fun <T> withoutOwn(apps: List<T>, ownPackage: String, packageOf: (T) -> String): List<T> = apps.filter { packageOf(it) != ownPackage }

    /**
     * The intent that asks other apps whether they take text. **Only the type: no data, no stream, no words.** Listing the apps sends nothing.
     */
    fun probe(): Intent = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")

    /**
     * **The intent that carries the words to the app the person picked** (F-35): the picked activity by name, the words in `EXTRA_PROCESS_TEXT`, read only (`EXTRA_PROCESS_TEXT_READONLY` true: the other app
     * may show or translate them but cannot hand back a replacement). **Nothing else goes with it: no data address, no clip, no stream, never the file or its name.**
     */
    fun send(component: ComponentName, words: String): Intent = probe()
        .setComponent(component)
        .putExtra(Intent.EXTRA_PROCESS_TEXT, words)
        .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
}

/** [LookUpApps] on the real phone: `PackageManager.queryIntentActivities` (the `<queries>` entry of the manifest lets Android 11 and later answer it) and `startActivity` to the picked activity. */
class AndroidLookUpApps(private val context: Context) : LookUpApps {
    // the `<queries>` entry is in the app's manifest (`:app`), where lint of this library module cannot see it; a test in :core:model and the release bundle check hold it there
    @android.annotation.SuppressLint("QueryPermissionsNeeded")
    private fun startable(): List<ResolveInfo> {
        val packages = context.packageManager
        val found: List<ResolveInfo> = try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) packages.queryIntentActivities(LookUp.probe(), PackageManager.ResolveInfoFlags.of(0L))
            else @Suppress("DEPRECATION") packages.queryIntentActivities(LookUp.probe(), 0)
        } catch (_: RuntimeException) {
            emptyList() // the system could not say: no app, so the row says so
        }
        val startable = found.filter { info ->
            val activity = info.activityInfo
            LookUp.startable(activity.exported, activity.permission) { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        }
        return LookUp.withoutOwn(startable, context.packageName) { it.activityInfo.packageName }
    }

    override fun hasApps(): Boolean = startable().isNotEmpty()

    override fun apps(): List<LookUpApp> {
        val packages = context.packageManager
        return startable().map { info ->
            val activity = info.activityInfo
            LookUpApp(
                ComponentName(activity.packageName, activity.name),
                actionName = info.loadLabel(packages).toString(),
                appName = activity.applicationInfo.loadLabel(packages).toString(),
                icon = info.loadIcon(packages),
            )
        }
    }

    override fun send(app: LookUpApp, words: String) {
        val intent = LookUp.send(app.component, words)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

/** Test tags of SH-13. */
object LookUpTags {
    const val SHEET = "look-up-sheet"
    const val TITLE = "look-up-title"
    const val ROW = "look-up-row"
    fun row(index: Int) = "$ROW-$index"
}

/** SH-13's state: whether it is open, the apps it lists (asked when the card opened) and the words that go to the one picked (what was selected at the tap on Look up). */
@Stable
class LookUpController {
    var open by mutableStateOf(false)
        private set
    var apps by mutableStateOf<List<LookUpApp>>(emptyList())
        private set
    var words by mutableStateOf("")
        private set

    fun show(words: String, apps: List<LookUpApp>) {
        this.words = words
        this.apps = apps
        open = true
    }

    fun dismiss() {
        open = false
        words = ""
    }
}

/**
 * SH-07's row **Look up** (F-35), right after Search for this: one row for every app, never one per app. Unavailable, with its reason, when the author restricted copying, when no app takes text, or over
 * [LookUp.MAX_CHARS]; unavailable with no reason while what the file allows is not known (as Copy). The row opens SH-13 with the words as they are now; it sends nothing.
 *
 * @param apps the apps that take text, asked when the card opened.
 * @param chars how many characters are selected now.
 */
fun lookUpSelectionAction(context: Context, controller: LookUpController, selection: SelectionController, hasApps: Boolean, loadApps: () -> List<LookUpApp>, chars: Int): SelectionAction {
    val label = context.getString(R.string.selection_look_up)
    val why = LookUp.why(selection.copyAllowed, if (hasApps) 1 else 0, chars)
    return SelectionAction(
        SelectionActionId.LookUp, label, context.getString(R.string.selection_look_up_spoken), enabled = why == null,
        disabledReason = when (why) {
            LookUp.Why.Restricted -> context.getString(R.string.restricted_look_up_body)
            LookUp.Why.NoApp -> context.getString(R.string.look_up_no_app)
            LookUp.Why.TooLong -> context.getString(R.string.look_up_too_long)
            LookUp.Why.Unknown, null -> null
        },
    ) { text ->
        // the labels and icons are read now, when SH-13 opens, not at every selection; an app that went meanwhile leaves nothing to show
        val apps = loadApps()
        if (apps.isEmpty()) selection.failure = context.getString(R.string.look_up_no_app) else controller.show(text.text, apps)
    }
}

/**
 * **SH-13 "Look up with"** (F-35): the apps that take text, each with its icon, the action's own name and, when different, the app's name under it; shown even with one app, so the person always
 * sees which app gets the words before they leave. **Picking one sends the words to it, read only, and only then** ([onPicked] decides what follows); Back or a tap outside sends nothing and keeps the
 * selection. The rows are buttons named by the action and the app; at a large text size they wrap, and the sheet scrolls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookUpSheet(controller: LookUpController, onPicked: (LookUpApp, String) -> Unit) {
    if (!controller.open) return
    val colors = FoldmarkTheme.colors
    val title = stringResource(R.string.look_up_title)
    ModalBottomSheet(
        onDismissRequest = { controller.dismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.bar,
        contentColor = colors.text,
        modifier = Modifier.testTag(LookUpTags.SHEET).semantics { paneTitle = title },
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Text(title, color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp).semantics { heading() }.testTag(LookUpTags.TITLE))
            controller.apps.forEachIndexed { index, app ->
                LookUpRow(app, index) {
                    val words = controller.words
                    controller.dismiss()
                    onPicked(app, words)
                }
            }
        }
    }
}

@Composable
private fun LookUpRow(app: LookUpApp, index: Int, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val iconPx = with(LocalDensity.current) { ICON_DP.dp.roundToPx() }
    val icon = remember(app, iconPx) { app.icon?.let { draw(it, iconPx) } }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp)
            .semantics { contentDescription = LookUp.spokenRow(app.actionName, app.appName) }
            .testTag(LookUpTags.row(index)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) Image(icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(ICON_DP.dp)) else Spacer(Modifier.size(ICON_DP.dp))
        Column(Modifier.weight(1f).clearAndSetSemantics { }) {
            Text(app.actionName, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (LookUp.showsAppName(app.actionName, app.appName)) Text(app.appName, color = colors.muted, fontSize = 14.sp)
        }
    }
}

/** An icon drawable as a bitmap [px] square. */
private fun draw(drawable: Drawable, px: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, px, px)
    drawable.draw(canvas)
    return bitmap
}

private const val ICON_DP = 40

/**
 * What follows a pick in SH-13 (F-35): the words go to [app] and the selection goes with its card, as after any action; when the app cannot be started the card says "Couldn't open *app*." and the
 * selection stays. Starts nothing but the picked app.
 */
fun pickLookUp(context: Context, apps: LookUpApps, selection: SelectionController, app: LookUpApp, words: String) {
    try {
        apps.send(app, words)
    } catch (_: ActivityNotFoundException) {
        selection.failure = context.getString(R.string.look_up_failed, app.shownName)
        return
    } catch (_: SecurityException) {
        selection.failure = context.getString(R.string.look_up_failed, app.shownName)
        return
    }
    selection.clear()
}

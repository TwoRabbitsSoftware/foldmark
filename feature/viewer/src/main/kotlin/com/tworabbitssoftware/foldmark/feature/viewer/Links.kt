// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.tworabbitssoftware.foldmark.engine.api.LinkAddress
import com.tworabbitssoftware.foldmark.engine.api.LinkKind
import com.tworabbitssoftware.foldmark.engine.api.LinkKinds
import com.tworabbitssoftware.foldmark.engine.api.LinkTarget
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.delay

/** Test tags of the link dialog (D-06) and the notices that links can raise. */
object LinkTags {
    const val DIALOG = "link-dialog"
    const val ADDRESS = "link-address"
    const val OPEN = "link-open"
    const val CANCEL = "link-cancel"

    /** The part of D-06 that scrolls: the words and the address (Open and Cancel stay under it). */
    const val SCROLL = "link-scroll"
    const val NOTICE = "link-notice"
}

/** What a tap on a link does (F-15). */
sealed interface LinkDecision {
    /** An internal link: go to [page] (from 0), as a jump the jump-back control can undo. */
    data class Jump(val page: Int, val destination: String? = null) : LinkDecision

    /** D-06: show the full [uri] and ask. */
    data class Ask(val uri: String, val kind: LinkKind) : LinkDecision

    /** The reader turned "Ask before opening web links" off, and this is a web link: open it. */
    data class OpenNow(val uri: String) : LinkDecision

    /** A type the app never opens: say "This link type is not supported for your safety". */
    data object Unsupported : LinkDecision

    /** Nothing to do (an internal link to a page the document does not have). */
    data object None : LinkDecision
}

object LinkDecisions {
    /**
     * What to do with a tap on [target] in a document of [pageCount] pages. Web, mail and phone links always ask first (D-06), **except** that a web link opens at once
     * when [askBeforeOpeningWebLinks] is off (S-06, on by default); mail and phone always ask. Every other type is unsupported.
     */
    fun of(target: LinkTarget, pageCount: Int, askBeforeOpeningWebLinks: Boolean): LinkDecision = when (target) {
        is LinkTarget.InDocument -> if (target.page in 0 until pageCount) LinkDecision.Jump(target.page, target.destination) else LinkDecision.None
        is LinkTarget.Address -> {
            val uri = target.uri.trim()
            when (val kind = LinkKinds.of(uri)) {
                LinkKind.Unsupported -> LinkDecision.Unsupported
                LinkKind.Web -> if (askBeforeOpeningWebLinks) LinkDecision.Ask(uri, kind) else LinkDecision.OpenNow(uri)
                LinkKind.Mail, LinkKind.Phone -> LinkDecision.Ask(uri, kind)
            }
        }
    }
}

/** A short note over the page that a link can raise; it goes by itself. */
enum class LinkNotice { Unsupported, NoApp }

/** A link waiting for the reader's answer in D-06. */
class PendingLink(val uri: String, val kind: LinkKind)

/**
 * Hands [uri] to another app (**the app never loads web content itself**, F-15). A web address goes to a browser, a mail address to a mail app, a phone number to the
 * dialer (which only fills the number: it never calls). Returns false when no app can take it.
 */
fun openLinkInAnotherApp(context: Context, uri: String, kind: LinkKind): Boolean {
    val intent = when (kind) {
        LinkKind.Web -> Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addCategory(Intent.CATEGORY_BROWSABLE)
        LinkKind.Mail -> Intent(Intent.ACTION_SENDTO, Uri.parse(uri))
        LinkKind.Phone -> Intent(Intent.ACTION_DIAL, Uri.parse(uri))
        LinkKind.Unsupported -> return false
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

/**
 * D-06 Open link: "Open this link?", where it opens, the **full address** in the phone's monospace font (R5-8; for a web address the host is bold, so a look-alike
 * name stands out), **Open** and **Cancel**. **Cancel is the default**: it is the filled button, and Back and a tap outside mean Cancel.
 */
@Composable
internal fun LinkDialog(link: PendingLink, onOpen: () -> Unit, onCancel: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val title = stringResource(R.string.link_title)
    val body = stringResource(
        when (link.kind) {
            LinkKind.Web -> R.string.link_body_web
            LinkKind.Mail -> R.string.link_body_mail
            LinkKind.Phone -> R.string.link_body_phone
            LinkKind.Unsupported -> R.string.link_body_web
        },
    )
    Dialog(onDismissRequest = onCancel) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.bar, RoundedCornerShape(28.dp))
                .padding(24.dp)
                .testTag(LinkTags.DIALOG)
                .semantics {
                    paneTitle = title
                    isTraversalGroup = true
                },
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // the words and the address scroll when the window is short (a phone held sideways is 360 dp tall: the dialog ended at the screen's edge and Open and Cancel were not on it,
            // narrow-360 finding C); Open and Cancel stay under them, always shown
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).testTag(LinkTags.SCROLL), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(48.dp).background(colors.soft, CircleShape), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(24.dp)) { linkIcon(colors.accent) }
                }
                Text(title, color = colors.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text(body, color = colors.muted, fontSize = 16.sp)
                val addressSpoken = stringResource(R.string.link_address_spoken, addressText(link.uri, link.kind).text)
                Text(
                    addressText(link.uri, link.kind),
                    color = colors.text,
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.field, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag(LinkTags.ADDRESS)
                        .semantics { contentDescription = addressSpoken },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = onOpen,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(LinkTags.OPEN),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
                ) { Text(stringResource(R.string.link_open), fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
                Button(
                    onClick = onCancel,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(LinkTags.CANCEL),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                ) { Text(stringResource(R.string.link_cancel), fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
            }
        }
    }
}

/**
 * The address as shown (WO-6 round 2, MIN-1): the part before the host (scheme and any user info) and the path are plain, **only the host Android would open is bold**, and a
 * non-ASCII host is shown as punycode ([LinkAddress]). An address that cannot be shown so that it reads as it opens never gets here (it is not supported).
 */
internal fun addressText(uri: String, kind: LinkKind): AnnotatedString = buildAnnotatedString {
    val parts = LinkAddress.parts(uri, web = kind == LinkKind.Web)
    if (parts == null) {
        append(uri.trim())
        return@buildAnnotatedString
    }
    append(parts.prefix)
    if (parts.host.isNotEmpty()) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(parts.host) }
    append(parts.suffix)
}

/** The short note a link can raise ("This link type is not supported for your safety"), a polite live region that goes by itself after a few seconds. */
@Composable
internal fun LinkNoticeBar(notice: LinkNotice, onGone: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val text = stringResource(if (notice == LinkNotice.Unsupported) R.string.link_unsupported else R.string.link_no_app)
    LaunchedEffect(notice) {
        delay(NOTICE_MILLIS)
        onGone()
    }
    Text(
        text,
        color = colors.onChip,
        fontSize = 16.sp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .background(colors.chip, RoundedCornerShape(16.dp))
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .testTag(LinkTags.NOTICE)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** How long a link's note stays: long enough to read and to be read out. */
const val NOTICE_MILLIS = 5_000L

private fun DrawScope.linkIcon(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
    drawRoundRect(color, androidx.compose.ui.geometry.Offset(w * 0.08f, h * 0.36f), androidx.compose.ui.geometry.Size(w * 0.5f, h * 0.28f), androidx.compose.ui.geometry.CornerRadius(h * 0.14f), stroke)
    drawRoundRect(color, androidx.compose.ui.geometry.Offset(w * 0.42f, h * 0.36f), androidx.compose.ui.geometry.Size(w * 0.5f, h * 0.28f), androidx.compose.ui.geometry.CornerRadius(h * 0.14f), stroke)
}

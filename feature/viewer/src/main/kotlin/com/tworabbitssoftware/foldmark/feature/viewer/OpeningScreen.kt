// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.core.model.PageColors
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.InkTheme
import com.tworabbitssoftware.foldmark.ui.design.clearOfSystemBars
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

/** How long an opening runs before Cancel is offered (F-05, ESTIMATE). */
const val CANCEL_AFTER_MILLIS = 2_000L

/** A file with this many pages gets the "large file" card while its first picture is not drawn yet (design "very large loading"). ESTIMATE. */
const val LARGE_FILE_PAGES = 500

/** Size in MB with one decimal ("2.1"): the unit is in the sentence ("2.1 of 5.8 MB"). Plain text, no locale surprises in a number the user reads once. */
internal fun megabytes(bytes: Long): String = String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0))

/**
 * Loading, while the engine opens the file (S-02): the first-page placeholder, and a card with a progress bar. The engine reports no progress while it
 * opens, so the bar is indeterminate; **while a copy is made** ([copiedBytes] and [totalBytes]) it shows the size progress. **Cancel shows after 2 seconds.**
 * With [pageColors] Dim or Night (F-20) the page to come, its grey lines and the room around it are shown in those colours, so no white page flashes before the document.
 */
@Composable
fun OpeningScreen(fileName: String, copiedBytes: Long?, totalBytes: Long?, onCancel: () -> Unit, providerName: String? = null, pageColors: PageColors = PageColors.Normal) {
    val colors = FoldmarkTheme.colors
    val copying = copiedBytes != null && totalBytes != null && totalBytes > 0
    val around = pageColors.surround ?: colors.bg
    // on a Dim or Night page the lines are a light page's grey seen through the same colours, whatever the app's theme
    val line = if (pageColors == PageColors.Normal) colors.field else pageColors.shown(InkTheme.light.field)
    // the framework's title bar lies over the top of the window (as for Home, Settings and Help): the screen's own header, with the file's name, starts below it
    val barsBottom = rememberBarsBottomPx()
    var screenTop by remember { mutableIntStateOf(0) }
    val topInset = with(LocalDensity.current) { (barsBottom - screenTop).coerceAtLeast(0).toDp() }
    Box(Modifier.fillMaxSize().background(around).onGloballyPositioned { screenTop = it.positionOnScreen().y.roundToInt() }) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().background(colors.bar).clearOfSystemBars(WindowInsetsSides.Horizontal).padding(start = 20.dp, top = topInset + 16.dp, bottom = 12.dp)) {
                Text(fileName, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag(OpeningTags.OPENING_NAME))
                Text(
                    stringResource(if (copying) R.string.opening_status_copying else R.string.opening_status), color = colors.muted, fontSize = 13.sp,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            // the first page, as grey lines while it is on its way (a dashed empty page while a copy is made, as in the design)
            Box(Modifier.clearOfSystemBars(WindowInsetsSides.Horizontal).padding(12.dp).fillMaxWidth().height(520.dp).testTag(OpeningTags.OPENING_PAGE).background(if (copying) around else pageColors.paper(colors.page))) {
                if (!copying) {
                    Column(Modifier.padding(32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        for (width in listOf(0.35f, 0.5f, 1f, 0.97f, 1f, 0.7f, 1f, 0.85f)) {
                            Box(Modifier.fillMaxWidth(width).height(10.dp).background(line, RoundedCornerShape(4.dp)))
                        }
                    }
                }
            }
        }
        LoadingCard(
            // "Copying from Drive" when the provider's name is known, otherwise "Copying to this phone" (04 "Loading", cycle 44)
            title = when {
                !copying -> stringResource(R.string.opening_title)
                !providerName.isNullOrBlank() -> stringResource(R.string.copying_title_from, providerName)
                else -> stringResource(R.string.copying_title)
            },
            progress = if (copying) copiedBytes!!.toFloat() / totalBytes!! else null,
            detail = if (copying) stringResource(R.string.copying_detail, megabytes(copiedBytes!!), megabytes(totalBytes!!)) else stringResource(R.string.opening_detail),
            percentLabel = if (copying) "${(100f * copiedBytes!! / totalBytes!!).toInt()}%" else null,
            progressName = null, // the bar is named like the card: its title
            onCancel = onCancel,
            modifier = Modifier.align(Alignment.BottomCenter).clearOfSystemBars().testTag(if (copying) OpeningTags.OPENING_COPYING else OpeningTags.OPENING_CARD),
        )
    }
}

/** A progress card at the bottom of the window, with Cancel after [CANCEL_AFTER_MILLIS]. [progress] null is an indeterminate bar. */
@Composable
fun LoadingCard(
    title: String,
    progress: Float?,
    detail: String,
    percentLabel: String?,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    /** The spoken name of the progress bar; null: the card's title (the frames name the opening and copying bars like the card, a large file's bar "Loading"). */
    progressName: String? = null,
) {
    val colors = FoldmarkTheme.colors
    var cancelOffered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(CANCEL_AFTER_MILLIS)
        cancelOffered = true
    }
    val barName = progressName ?: title
    Column(
        modifier
            .fillMaxWidth()
            .padding(12.dp)
            .background(colors.bar, RoundedCornerShape(24.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            // The card is a status (accessibility level 1), but only its title is the live region: TalkBack says "Copying from Drive" once, when the card appears. The
            // size and the percentage change many times a second while a big file is copied; a live region around them would read every change out (rq-8c597f1877ea
            // NIT-1). They stay on the card for a reader who swipes to them, and the bar has its own spoken name. Cancel stays a button of its own.
            Text(title, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (percentLabel != null) Text(percentLabel, color = colors.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        val bar = Modifier.fillMaxWidth().testTag(OpeningTags.PROGRESS).semantics { contentDescription = barName }
        if (progress != null) {
            LinearProgressIndicator(progress = { progress }, color = colors.accent, trackColor = colors.soft, modifier = bar)
        } else {
            LinearProgressIndicator(color = colors.accent, trackColor = colors.soft, modifier = bar)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(detail, color = colors.muted, fontSize = 14.sp, modifier = Modifier.weight(1f, fill = false))
            if (cancelOffered) {
                Box(
                    Modifier
                        .height(48.dp)
                        .testTag(OpeningTags.OPENING_CANCEL)
                        .clickable(role = Role.Button, onClick = onCancel)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(R.string.opening_cancel), color = colors.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

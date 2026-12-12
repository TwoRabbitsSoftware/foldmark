// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.delay

/** Test tags of the keep line (F-71, cycle keep-a-copy) and of the message after a copy was saved. */
object KeepLineTags {
    const val LINE = "keep-line"
    const val TEXT = "keep-line-text"
    const val SAVE = "keep-line-save"
    const val CLOSE = "keep-line-close"
    const val SAVED_MESSAGE = "saved-copy-message"
}

/**
 * What the keep line shows (F-71, cycle keep-a-copy): the line "From *source* · Save a copy" of a file that has no lasting access (it came through Open with or a share).
 *
 * @property source the providing app's name as the copying card finds it ("Gmail"), or null: the line then says "From another app".
 * @property onSaveACopy what the button does: opens the Save a copy sheet.
 */
class KeepLine(val source: String?, val onSaveACopy: () -> Unit)

/**
 * **The keep line**: a slim lasting line under the top bar, **"From *source* · Save a copy"** ("From another app" when no name is known). Its button is at least 48 dp high and is spoken **"Save a copy to this phone"**, the line itself
 * "From *source*"; the close button (48 dp, spoken **"Hide this line"**) closes it for this document. It is a lasting line, like the save status line, not one of the one-at-a-time notices: the viewer puts it in their column, under the
 * current notice, so it is never over page text, the pages start below it, and it is never under the status bar.
 *
 * **One row or two** (04, F-71): one row when it holds "From another app", the button and the close button; a longer app name is then cut with an ellipsis. Otherwise (a large font size on a narrow phone) two rows: the source on its
 * own, which may wrap and is never cut, then the button and the close button at the end. Which one depends only on the font size and the window, so the line's height does not change while it shows.
 */
@Composable
fun KeepLineBar(line: KeepLine, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val another = stringResource(R.string.keep_line_from_another_app)
    val from = if (line.source.isNullOrBlank()) another else stringResource(R.string.keep_line_from, line.source)
    val saveLabel = stringResource(R.string.keep_line_save)
    val saveSpoken = stringResource(R.string.keep_line_save_spoken)
    val closeSpoken = stringResource(R.string.keep_line_close)
    val measurer = rememberTextMeasurer()
    val textStyle = LocalTextStyle.current.merge(TextStyle(fontSize = 15.sp))
    val buttonStyle = textStyle.merge(TextStyle(fontWeight = FontWeight.SemiBold))
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .background(colors.bar)
            .border(1.dp, colors.border)
            // the close stands 12 dp in from the end edge: a touch within about 24 dp of the screen's edge can be taken by the system's own edge gestures (a real touch on it missed on the unfolded fold)
            .padding(start = 16.dp, end = 12.dp)
            .testTag(KeepLineTags.LINE),
    ) {
        val oneRow = with(LocalDensity.current) {
            val words = measurer.measure("$another ·", textStyle, softWrap = false).size.width
            val button = maxOf(48.dp.roundToPx(), measurer.measure(saveLabel, buttonStyle, softWrap = false).size.width + 24.dp.roundToPx())
            words + button + 48.dp.roundToPx() <= constraints.maxWidth
        }
        val buttons: @Composable () -> Unit = {
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .testTag(KeepLineTags.SAVE)
                    .clickable(role = Role.Button, onClick = line.onSaveACopy)
                    .semantics { contentDescription = saveSpoken }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(saveLabel, color = colors.accent, style = buttonStyle, modifier = Modifier.clearAndSetSemantics { }) }
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .testTag(KeepLineTags.CLOSE)
                    .clickable(role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = closeSpoken },
                contentAlignment = Alignment.Center,
            ) { Text("×", color = colors.text, fontSize = 22.sp, modifier = Modifier.clearAndSetSemantics { }) }
        }
        if (oneRow) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // the dot between the words and the button is drawn, not spoken
                Text(
                    "$from ·", color = colors.text, style = textStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp).testTag(KeepLineTags.TEXT).semantics { contentDescription = from },
                )
                buttons()
            }
        } else {
            Column(Modifier.fillMaxWidth()) {
                Text(from, color = colors.text, style = textStyle, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag(KeepLineTags.TEXT).semantics { contentDescription = from })
                Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) { buttons() }
            }
        }
    }
}

/** The short message after a copy was saved ("Saved to Downloads as *name*"): a polite live region that goes by itself after a few seconds, like a link's note. */
@Composable
internal fun SavedCopyMessage(text: String, onGone: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    LaunchedEffect(text) {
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
            .testTag(KeepLineTags.SAVED_MESSAGE)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

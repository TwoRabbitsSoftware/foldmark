// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import java.util.concurrent.ConcurrentHashMap

/** Test tags of the pause for a window that is too small. */
object WindowTags {
    const val PAUSED = "window-paused"
}

/**
 * What was typed into the password field of D-01, kept **in the app's memory only** (it is never written to a file, a note or the saved state of the Activity, and it is
 * forgotten when the dialog goes away for good), so that a fold, a rotation or a resize, which rebuild the Activity, do not lose it (06, the continuity checklist).
 */
class PasswordDraft {
    var text by mutableStateOf("")
}

/** The drafts of the app's windows, by window. Memory of this process only: a process death forgets them (the password is gone then, and D-01 asks again: F-04). */
object PasswordDrafts {
    private val drafts = ConcurrentHashMap<String, PasswordDraft>()

    fun of(windowKey: String): PasswordDraft = drafts.getOrPut(windowKey) { PasswordDraft() }
}

/**
 * What a task that cannot reflow shows in a window under 280 dp in either direction (06 rule 2, Q-14): a centred icon and "Make the window larger to continue", **no
 * actions**. Nothing is lost: the task is still there, with what was typed, and comes back when the window is larger.
 */
@Composable
fun PausedForSize(modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    Box(modifier.fillMaxSize().background(colors.bg).testTag(WindowTags.PAUSED), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // a window with an arrow pointing out of its corner
            Canvas(Modifier.size(32.dp)) {
                val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                val w = size.width
                val h = size.height
                drawRoundRect(colors.muted, Offset(w * 0.08f, h * 0.2f), androidx.compose.ui.geometry.Size(w * 0.84f, h * 0.72f), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()), style = stroke)
                drawLine(colors.accent, Offset(w * 0.45f, h * 0.55f), Offset(w * 0.9f, h * 0.1f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                drawLine(colors.accent, Offset(w * 0.62f, h * 0.1f), Offset(w * 0.9f, h * 0.1f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                drawLine(colors.accent, Offset(w * 0.9f, h * 0.1f), Offset(w * 0.9f, h * 0.38f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            }
            Text(
                stringResource(R.string.window_too_small), color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            )
        }
    }
}

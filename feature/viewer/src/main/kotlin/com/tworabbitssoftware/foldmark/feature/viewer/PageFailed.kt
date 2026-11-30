// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.InkTheme

/**
 * What a page shows when it cannot be drawn: its own placeholder, with **Try again**; the other pages keep working ([onlyPage]: a document of one page says only that the page is damaged). The page stays light in every theme
 * (the page colour does), so the text and the button use the light theme's ink and accent, never the dark theme's light ones.
 */
@Composable
internal fun PageFailed(pageNumber: Int, onTryAgain: () -> Unit, modifier: Modifier = Modifier, onlyPage: Boolean = false) {
    val ink = InkTheme.light
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp).testTag(ViewerTags.pageFailed(pageNumber - 1)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Box(Modifier.size(64.dp).background(Color(0xFFEFEFEB), CircleShape), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(24.dp)) {
                // a sheet with a folded corner, in line art
                val w = size.width
                val h = size.height
                val sheet = Path().apply {
                    moveTo(w * 0.2f, h * 0.05f)
                    lineTo(w * 0.62f, h * 0.05f)
                    lineTo(w * 0.85f, h * 0.28f)
                    lineTo(w * 0.85f, h * 0.95f)
                    lineTo(w * 0.2f, h * 0.95f)
                    close()
                }
                drawPath(sheet, ink.text, style = Stroke(width = 2.dp.toPx()))
                drawLine(ink.text, Offset(w * 0.62f, h * 0.05f), Offset(w * 0.62f, h * 0.28f), strokeWidth = 2.dp.toPx())
                drawLine(ink.text, Offset(w * 0.62f, h * 0.28f), Offset(w * 0.85f, h * 0.28f), strokeWidth = 2.dp.toPx())
            }
        }
        Text(
            stringResource(R.string.viewer_page_failed_title, pageNumber.toString()),
            color = ink.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
        )
        // a document of one page has no "other pages" (F-98, cycle 66)
        Text(stringResource(if (onlyPage) R.string.viewer_page_failed_body_only else R.string.viewer_page_failed_body), color = ink.muted, fontSize = 15.sp, textAlign = TextAlign.Center)
        TryAgain(pageNumber, onTryAgain)
    }
}

/** A text button of at least 48 dp that shows R5-2's focus ring over the page: 3 dp `bar` inside, 2 dp `text` outside (08, "the focus ring"). */
@Composable
private fun TryAgain(pageNumber: Int, onClick: () -> Unit) {
    val ink = InkTheme.light
    val bar = FoldmarkTheme.colors.bar
    val text = FoldmarkTheme.colors.text
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .drawBehind {
                if (focused) {
                    val inner = 3.dp.toPx()
                    val outer = 2.dp.toPx()
                    val radius = CornerRadius(12.dp.toPx())
                    // the inner ring sits on the button's edge and inside it; the outer ring around it
                    drawRoundRect(bar, Offset(inner / 2, inner / 2), Size(size.width - inner, size.height - inner), radius, Stroke(inner))
                    drawRoundRect(
                        text, Offset(-outer / 2, -outer / 2), Size(size.width + outer, size.height + outer), CornerRadius(radius.x + outer), Stroke(outer),
                    )
                }
            }
            .testTag(ViewerTags.tryAgain(pageNumber - 1))
            .focusable(interactionSource = source)
            .clickable(role = Role.Button, onClick = onClick)
            .background(Color.Transparent, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.viewer_try_again), color = ink.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

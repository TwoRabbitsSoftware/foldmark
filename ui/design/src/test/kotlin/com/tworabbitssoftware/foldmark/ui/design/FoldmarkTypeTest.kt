// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.ui.design

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FoldmarkTypeTest {
    @Test fun `overline is 11 over 700 with 0 point 06 em and capitals`() {
        assertEquals(11.sp, FoldmarkType.overline.fontSize)
        assertEquals(FontWeight(700), FoldmarkType.overline.fontWeight)
        assertEquals(0.06.em, FoldmarkType.overline.letterSpacing)
        assertTrue(FoldmarkType.OVERLINE_UPPERCASE)
    }

    @Test fun `button labels are 15 over 600 and small ones 14 over 600`() {
        assertEquals(15.sp, FoldmarkType.buttonLabel.fontSize)
        assertEquals(FontWeight(600), FoldmarkType.buttonLabel.fontWeight)
        assertEquals(14.sp, FoldmarkType.buttonLabelSmall.fontSize)
        assertEquals(FontWeight(600), FoldmarkType.buttonLabelSmall.fontWeight)
    }

    @Test fun `every easing starts at 0 and ends at 1`() {
        for (easing in listOf(FoldmarkEasing.Decelerate, FoldmarkEasing.Accelerate, FoldmarkEasing.Standard)) {
            assertEquals(0f, easing.transform(0f), 0.001f)
            assertEquals(1f, easing.transform(1f), 0.001f)
        }
    }

    @Test fun `decelerate is ahead of a straight line and accelerate is behind it`() {
        assertTrue(FoldmarkEasing.Decelerate.transform(0.5f) > 0.5f)
        assertTrue(FoldmarkEasing.Accelerate.transform(0.5f) < 0.5f)
    }
}

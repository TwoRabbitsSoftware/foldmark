// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Proof that the Accessibility Test Framework checks in the other tests really run: a tap target that is far too small and has no
 * spoken name must be refused. It runs on Android 14 and newer only: below that the library's checks do nothing (seen on the Android 10 emulator). (Accessibility Scanner cannot run on the team emulators, which have no Play Store.)
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityChecksAreLiveTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @SdkSuppress(minSdkVersion = ACCESSIBILITY_CHECKS_FROM_API)
    @Test fun aTinyUnlabelledTapTargetIsRefused() {
        compose.setContent { Box(Modifier.size(12.dp).background(Color.Gray).clickable { }) }
        compose.enableAccessibilityChecks()
        val refusal = runCatching { compose.onRoot().tryPerformAccessibilityChecks() }.exceptionOrNull()
        assertNotNull("the check refused the control", refusal)
        assertTrue("the refusal is an accessibility result: $refusal", refusal!!.javaClass.simpleName.contains("Accessibility"))
    }
}

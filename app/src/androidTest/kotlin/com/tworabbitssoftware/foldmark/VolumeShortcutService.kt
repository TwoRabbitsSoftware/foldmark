// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/** The test APK's accessibility service that does nothing: the target of the accessibility shortcut (both volume keys held) in `scripts\device-tests\volume-keys-both.ps1`. It never asks for touch exploration. */
class VolumeShortcutService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}
}

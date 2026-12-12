// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.runner.Description
import org.junit.runner.notification.RunListener

/**
 * Keeps the screen on for the whole test run: every Activity that comes to the front is told to hold it. A phone that dims while a test waits spends the next injected touch on brightening the screen and never
 * hands it to the app (the Test Lab Xiaomi 14, day 7: all 13 real-touch failures). It is a view's `keepScreenOn`, not the window's flag, so the app's own "Keep screen on while reading" (F-99), which sets and
 * clears the window's flag, is tested as before. The runner finds this class by itself: META-INF/services/org.junit.runner.notification.RunListener.
 */
class KeepTheScreenOnListener : RunListener() {
    // held here: the lifecycle monitor keeps only a weak reference, so a callback nothing else holds is gone at the first collection
    private val onStage = ActivityLifecycleCallback { activity, stage -> if (stage == Stage.RESUMED) activity.window.decorView.keepScreenOn = true }

    override fun testRunStarted(description: Description) {
        ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(onStage)
    }
}

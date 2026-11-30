// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.feature.viewer.watchLayout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The viewer measures the title bar again when the bar's container is laid out: on Android 10 the container is often still 0 high when the page list is
 * first laid out, and without this the viewer never knew where the page area starts, so it never followed or restored the reader's place (the zoom tests
 * failed about one run in three there). This is the part of that fix that does not depend on timing.
 */
@RunWith(AndroidJUnit4::class)
class TitleBarWatchTest {
    @Test fun aLayoutAfterTheFirstOneIsReportedUntilTheWatcherIsStopped() {
        val container = FrameLayout(app())
        container.layout(0, 0, 1080, 0) // laid out, but still 0 high: the state the page list sees first
        var calls = 0
        val stop = watchLayout(container) { calls++ }

        container.layout(0, 0, 1080, 286) // the bar gets its height later
        assertEquals("the viewer is told that the bar now has a height", 1, calls)

        container.layout(0, 0, 1080, 300)
        assertEquals("and again when it changes", 2, calls)

        stop()
        container.layout(0, 0, 1080, 200)
        assertEquals("a stopped watcher is not called", 2, calls)
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.UiAutomation
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener
import org.junit.runner.RunWith

/**
 * **A guarded class that skips on a real phone changes nothing on it** (tk-468cb7458c18). JUnit runs `@After` also when an assumption in `@Before` skipped the test; on a
 * real Pixel 9 in Test Lab the tearDown of the skipped StoreScreenshotsInstrumentedTest unfroze the screen turn, the phone turned to landscape, and the classes after it ran
 * in a landscape window (matrix-3p7lmtd0ao1j0, 2026-12-03: TalkBackFlowsM7bTest found no top bar).
 *
 * The check runs that class on an emulator **as a lab phone runs it** ([DeviceKind.pretendRealPhone]): the screen turn is frozen at portrait first, and after the run it
 * must still be frozen at portrait, with every case skipped and none failed. The emulator's own rotation settings are put back in a finally. On a real phone the check
 * itself skips (it freezes the screen turn).
 */
@RunWith(AndroidJUnit4::class)
class SkippedTestsLeaveThePhoneTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { fd -> java.io.FileInputStream(fd.fileDescriptor).readBytes().toString(Charsets.UTF_8) }.trim()

    private fun rotationSetting(name: String) = shell("settings get system $name")

    private fun displayRotation(): Int = instrumentation.targetContext.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(100)
        }
    }

    @Test fun aSkippedStoreScreenshotsRunLeavesTheScreenTurnFrozenAtPortrait() {
        DeviceKind.assumeEmulator("freezes the screen turn at portrait for the check (put back in a finally)")
        val userBefore = rotationSetting("user_rotation")
        val autoBefore = rotationSetting("accelerometer_rotation")
        try {
            instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_0)
            waitUntil("the screen turn frozen at portrait") { rotationSetting("accelerometer_rotation") == "0" && rotationSetting("user_rotation") == "0" && displayRotation() == Surface.ROTATION_0 }

            val skipped = mutableListOf<String>()
            val failed = mutableListOf<String>()
            val core = JUnitCore().apply {
                addListener(object : RunListener() {
                    override fun testAssumptionFailure(failure: Failure) { skipped += failure.description.methodName }
                    override fun testFailure(failure: Failure) { failed += "${failure.description.methodName}: ${failure.message}" }
                    override fun testIgnored(description: Description) { skipped += description.methodName }
                })
            }
            DeviceKind.pretendRealPhone = true
            val result = try { core.run(StoreScreenshotsInstrumentedTest::class.java) } finally { DeviceKind.pretendRealPhone = false }
            assertEquals("no case of the guarded class failed: $failed", 0, failed.size)
            assertTrue("the class ran (${result.runCount} cases)", result.runCount > 0)
            assertEquals("every case was skipped, as on a lab phone: $skipped", result.runCount, skipped.size)

            Thread.sleep(2_000) // a turn the system was let make would have started by now
            assertEquals("auto-rotate is still off (the screen turn still frozen)", "0", rotationSetting("accelerometer_rotation"))
            assertEquals("the frozen turn is still portrait", "0", rotationSetting("user_rotation"))
            assertEquals("the display is still portrait", Surface.ROTATION_0, displayRotation())
        } finally {
            DeviceKind.pretendRealPhone = false
            // the emulator's shared settings as they were (seat rule 2): user_rotation first, then auto-rotate, so that the screen does not turn on the way
            // a setting that was not set at all (it read "null") is deleted again, not left at the value the check wrote (review rq-41f9684f7d62, NIT-1)
            for ((name, before) in listOf("user_rotation" to userBefore, "accelerometer_rotation" to autoBefore)) {
                runCatching {
                    when {
                        before.toIntOrNull() != null -> shell("settings put system $name $before")
                        before == "null" || before.isEmpty() -> shell("settings delete system $name")
                    }
                }
            }
        }
    }
}

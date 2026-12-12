// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.JUnitCore
import org.junit.runner.Request

/**
 * WO-25 (M7b): the Accessibility Test Framework checks of the REAL screens (the activity, the real document, the real controllers) in the phone's own dark mode
 * and at 200% text, the two looks the spec's checks (08 "Checks (for F-86)") ask for. The screens themselves are checked, in the light and at 100%, by the tests
 * that already own them (S-04 and SH-07 in [SearchInstrumentedTest] and [SelectionInstrumentedTest], SH-02 in [ToolOptionsInstrumentedTest], S-07, SH-08 and D-16 in
 * [SigningInstrumentedTest], S-06 and Manage in [SigningSettingsInstrumentedTest], the stylus row in [StylusSettingInstrumentedTest]). This class changes the phone's look
 * (the font size and the night mode, through the shell, as the device script `zoom-screens.ps1` does) and runs exactly those checks again, in this process, one look at a
 * time, and puts the phone's settings back at the end (also when a check fails). It needs no second copy of any flow.
 *
 * Android 14 and later only (the checks run there; below that they do nothing).
 */
@SdkSuppress(minSdkVersion = 34)
class AccessibilityAuditM7bRealScreensTest {
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation

    /** What the checks of the real screens are: a test class and the name of its method. */
    private val checks: List<Pair<Class<*>, String>> = listOf(
        SearchInstrumentedTest::class.java to "theAccessibilityChecksPassOnEveryStateOfS04",
        SearchInstrumentedTest::class.java to "theAccessibilityChecksPassOnTheNoTextPanel",
        SelectionInstrumentedTest::class.java to "theAccessibilityChecksPassOnTheSelectionMenuAndOnD12",
        ToolOptionsInstrumentedTest::class.java to "theAccessibilityChecksPassOnSh02ForEveryTool",
        SigningInstrumentedTest::class.java to "theAccessibilityChecksPassOnS07InItsStates",
        SigningInstrumentedTest::class.java to "theAccessibilityChecksPassOnTheLetterNoFontHasNote",
        SigningInstrumentedTest::class.java to "theAccessibilityChecksPassOnSh08AndD16",
        SigningSettingsInstrumentedTest::class.java to "theAccessibilityChecksPassOnManageAndOnTheNewRows",
        StylusSettingInstrumentedTest::class.java to "theAccessibilityChecksPassOnS06WithTheNewRow",
        OtherTypesScreensInstrumentedTest::class.java to "theAccessibilityChecksPassOnS02WithAnEpubItsMenuAndTheOfficeNotice",
        OtherTypesScreensInstrumentedTest::class.java to "dFourSaysWhatTheAppWasToldAboutAFileThatCannotBeRead",
    )

    private fun shell(command: String): String {
        val descriptor = automation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes().toString(Charsets.UTF_8).trim() }
    }

    private fun withLook(dark: Boolean, fontScale: Float, body: () -> Unit) {
        DeviceKind.assumeEmulator("changes the phone's font size and night mode (put back only in a finally, which a cut-off run never reaches)")
        val oldScale = shell("settings get system font_scale")
        val oldNight = Regex("(yes|no|auto)").find(shell("cmd uimode night"))?.value ?: "no"
        Log.i(TAG, "the phone's look before: font_scale=$oldScale night=$oldNight")
        try {
            shell("settings put system font_scale $fontScale")
            shell("cmd uimode night ${if (dark) "yes" else "no"}")
            Thread.sleep(2_000) // the configuration reaches the system before an activity starts
            body()
        } finally {
            if (oldScale == "null" || oldScale.isEmpty()) shell("settings delete system font_scale") else shell("settings put system font_scale $oldScale")
            shell("cmd uimode night $oldNight")
            shell("sync")
            Thread.sleep(2_000)
            Log.i(TAG, "the phone's look after: font_scale=${shell("settings get system font_scale")} night=${shell("cmd uimode night")}")
        }
    }

    private fun runAll(look: String, dark: Boolean, fontScale: Float) {
        val gaps = ArrayList<String>()
        withLook(dark, fontScale) {
            for ((cls, method) in checks) {
                val result = JUnitCore().run(Request.method(cls, method))
                Log.i(TAG, "$look: ${cls.simpleName}#$method: ${if (result.wasSuccessful()) "no gaps" else "FAILED"} (${result.runCount} ran, ${result.failureCount} failed)")
                if (result.runCount == 0) gaps += "$look: ${cls.simpleName}#$method did not run"
                for (f in result.failures) gaps += "$look: ${cls.simpleName}#$method: ${f.message?.lineSequence()?.take(16)?.joinToString(" | ")} ${f.exception.javaClass.simpleName}"
            }
        }
        gaps.forEach { Log.w(TAG, it) }
        assertTrue("accessibility gaps (${gaps.size}):\n" + gaps.joinToString("\n"), gaps.isEmpty())
    }

    @Test fun realScreensInTheDark() = runAll("dark", dark = true, fontScale = 1f)

    @Test fun realScreensAtTwoHundredPercentText() = runAll("200%", dark = false, fontScale = 2f)

    @Test fun realScreensInTheDarkAtTwoHundredPercentText() = runAll("dark 200%", dark = true, fontScale = 2f)

    /**
     * F-20: the same checks of the real screens (S-02, S-03, the selection menu, the handles, the search marks, SH-02) **on Night pages**: Foldmark's own marks keep their colours over a dark page, and their contrast is
     * checked there. The page colours are put back to Normal after the run.
     */
    @Test fun realScreensWithNightPages() {
        pageColorsAfterReset = com.tworabbitssoftware.foldmark.core.model.PageColors.Night
        try {
            runAll("night pages", dark = false, fontScale = 1f)
        } finally {
            pageColorsAfterReset = null
            app().home.prefs.pageColors = com.tworabbitssoftware.foldmark.core.model.PageColors.Normal
        }
    }

    private companion object {
        const val TAG = "FOLDMARK-A11Y"
    }
}

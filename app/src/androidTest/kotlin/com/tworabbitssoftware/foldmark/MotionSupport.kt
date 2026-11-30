// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Activity
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals

/**
 * What the "Remove animations" tests share (spec 08: with the phone's "Remove animations" on, nothing decorative moves and the saving bar stays still). The thing under test is shown by a debug
 * host Activity **in a process of its own** ([MotionOnActivity], [MotionRemovedActivity]: Compose reads the animator scale once per process and keeps it), and judged by **real pictures of the
 * screen**, three of them about 0.6 s apart: they are the same, or the thing moves. The setting is put back as it was, also when a check fails.
 */
internal object Motion {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private const val SCALE = "animator_duration_scale"

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }.toString(Charsets.UTF_8)

    fun withAnimatorScale(value: String, block: () -> Unit) {
        DeviceKind.assumeEmulator("changes the phone's animation scale (put back only in a finally)")
        val resolver = instrumentation.targetContext.contentResolver
        val before = android.provider.Settings.Global.getString(resolver, SCALE)
        try {
            shell("settings put global $SCALE $value")
            block()
        } finally {
            shell(if (before == null) "settings delete global $SCALE" else "settings put global $SCALE $before")
        }
        assertEquals("the animator duration scale is back as it was", before, android.provider.Settings.Global.getString(resolver, SCALE))
    }

    /**
     * Starts [host] through the shell (`am start`): an Activity that the test's own process starts from the background can be refused by a newer Android (the picture was then the empty screen, and
     * "stays still" passed for the wrong reason). [what] and [finish] are the intent's extras.
     */
    private fun start(host: Class<out Activity>, what: String?, finish: Boolean = false) {
        val pkg = instrumentation.targetContext.packageName
        val extra = if (finish) "--ez ${MotionHostActivity.FINISH} true" else "--es ${MotionHostActivity.WHAT} $what"
        shell("am start -n $pkg/${host.name} $extra")
    }

    /** The middle of the screen, from a quarter of its height to nine tenths (no status bar clock, no navigation bar's pill), as a real picture. */
    private fun middleScreen(): Bitmap {
        val shot = instrumentation.uiAutomation.takeScreenshot()!!
        return Bitmap.createBitmap(shot, 0, shot.height / 4, shot.width, shot.height * 9 / 10 - shot.height / 4)
    }

    private fun foreground(): String? = instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString()

    /**
     * True when the HOST ACTIVITY itself is the one in front, not only the app: the system names the resumed activity (`dumpsys activity activities`, the lines about the resumed activity), and it must
     * be [host]. The app's package alone is not enough (an empty host, a host whose content failed, or `MainActivity` would pass it: the reviewer's probe, rq-6467a011a28c).
     */
    private fun hostIsInFront(host: Class<out Activity>): Boolean {
        if (foreground() != instrumentation.targetContext.packageName) return false
        val resumed = shell("dumpsys activity activities").lineSequence().filter { it.contains("esumedActivity", ignoreCase = false) }.toList()
        return resumed.any { it.contains(host.simpleName) }
    }

    /** True when the picture has more than a few pixels that are not the colour of its corner (the thing under test is drawn). */
    private fun somethingIsShown(picture: Bitmap): Boolean {
        val background = picture.getPixel(2, 2)
        var different = 0
        for (y in 0 until picture.height step 3) for (x in 0 until picture.width step 3) if (picture.getPixel(x, y) != background && ++different > 150) return true
        return false
    }

    /** Shows [what] in [host] and says whether the screen changed between three real pictures. The host is ended afterwards. **Fails when nothing was ever drawn** (a test of stillness must see the thing). */
    fun screenMoves(host: Class<out Activity>, what: String): Boolean {
        start(host, what)
        try {
            // the process starts (the first time, slower on a newer phone), the sheet comes in, the first frames are drawn: wait until the thing is on the screen
            val until = System.currentTimeMillis() + 25_000
            while (System.currentTimeMillis() < until && !hostIsInFront(host)) Thread.sleep(300)
            org.junit.Assert.assertTrue("the host Activity ${host.simpleName} did not come to the front (the foreground is ${foreground()}): a picture of stillness would mean nothing", hostIsInFront(host))
            Thread.sleep(1_500)
            val first = middleScreen()
            org.junit.Assert.assertTrue("the thing under test is not drawn: the host shows nothing ($what in ${host.simpleName}), and a picture of nothing is still, so it would mean nothing", somethingIsShown(first))
            Thread.sleep(600)
            val second = middleScreen()
            Thread.sleep(700)
            val third = middleScreen()
            val dir = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
            listOf(first, second, third).forEachIndexed { i, b -> java.io.File(dir, "motion-" + what + "-" + host.simpleName + "-" + i + ".png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
            org.junit.Assert.assertTrue("the host Activity is still in front", hostIsInFront(host))
            return !(first.sameAs(second) && second.sameAs(third))
        } finally {
            start(host, null, finish = true)
            Thread.sleep(500)
        }
    }
}

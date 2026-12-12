// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue

/**
 * **Emulator or a real phone?** Some of our tests change the phone itself through the shell: the display size (`wm size`), the navigation mode (`cmd overlay`), the held rotation, the fold (`cmd device_state`).
 * That is fine on the team's own emulators, which are thrown away after a run, and not on a real phone in a cloud lab (Firebase Test Lab, Samsung Remote Test Lab): a run that dies half way would leave the device
 * folded shut or in another size for the next person, and the lab's own shell may not even allow it. Such a test starts with [assumeEmulator]: on a real phone it is **skipped, with the reason**, and on an emulator
 * nothing changes. See `docs/testing/device-cloud.md`.
 *
 * To run those tests on a real phone that is the operator's own (and may be put back by hand), pass the instrumentation argument `allowSystemChanges=true`.
 */
object DeviceKind {
    /**
     * The emulator's own marks, and only those (the reviewer's NIT-3: a guess from the product, the model or the fingerprint can match a real phone): its hardware is `ranchu` (`goldfish` before Android 8), or the system
     * property `ro.kernel.qemu` is 1.
     */
    val isEmulator: Boolean = looksLikeEmulator(Build.HARDWARE, qemuProperty())

    fun looksLikeEmulator(hardware: String?, qemu: String?): Boolean = hardware == "ranchu" || hardware == "goldfish" || qemu == "1"

    /** `ro.kernel.qemu` through the `getprop` command (an app may run it); null when it cannot be read. */
    private fun qemuProperty(): String? = runCatching { Runtime.getRuntime().exec(arrayOf("getprop", "ro.kernel.qemu")).inputStream.bufferedReader().readText().trim() }.getOrNull()

    /** True when the run was told that the phone may be changed (`allowSystemChanges=true`). */
    private val allowed: Boolean get() = InstrumentationRegistry.getArguments().getString("allowSystemChanges") == "true"

    /** True on an emulator, or on a phone that was said to be the operator's own: the display, the fold and the rotation may be changed, and so put back by a test's `@After`. */
    val mayChange: Boolean get() = !pretendRealPhone && (isEmulator || allowed)

    /**
     * A TEST HOOK: while true, this device answers like a real phone in a lab ([mayChange] false, so every [assumeEmulator] skips). A check sets it to run a guarded class
     * the way a lab phone runs it, on an emulator, and puts it back in a finally (SkippedTestsLeaveThePhoneTest, tk-468cb7458c18). [isEmulator] does not change.
     */
    @Volatile var pretendRealPhone: Boolean = false

    /** Skips the test (an assumption, not a failure) on a real phone: [why] says what the test would change. */
    fun assumeEmulator(why: String) {
        assumeTrue("an emulator only: this test $why, which a real phone must not be made to do (pass allowSystemChanges=true on a phone that is yours)", mayChange)
    }
}

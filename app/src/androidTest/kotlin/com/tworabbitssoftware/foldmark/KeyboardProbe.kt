// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.View
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Asks whether the on-screen keyboard is up, in four independent ways, because on the team's emulators no single one has been dependable (WO-5 round 2: the
 * Activity's insets say no while a sheet's window has the keyboard; the lead's NIT asked for a real assertion instead of a wait). The keyboard counts as up when
 * **any** of them says so, and [Answer.diagnosis] lists what each said, so a failure names which signals were silent.
 */
internal object KeyboardProbe {
    class Answer(val up: Boolean, val diagnosis: String)

    /** [windowView]: any view of the window that holds the field (a Compose root of that window), for its own insets; may be null. */
    fun ask(windowView: View?): Answer {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        // the list of windows is only given to a service that asks for it
        runCatching {
            val info = automation.serviceInfo
            if (info != null && info.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS == 0) {
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                automation.serviceInfo = info
            }
        }
        val windows = runCatching { automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } }.getOrDefault(false)
        val insets = runCatching { windowView?.let { ViewCompat.getRootWindowInsets(it)?.isVisible(WindowInsetsCompat.Type.ime()) } == true }.getOrDefault(false)
        val dump = runCatching {
            val text = String(ParcelFileDescriptorReader.read(automation.executeShellCommand("dumpsys input_method")))
            Regex("""(mInputShown|isInputShown|mIsInputViewShown|mShowRequested)=(true|false)""").findAll(text).map { it.value }.distinct().toList()
        }.getOrDefault(emptyList())
        val dumpSaysUp = dump.any { it.endsWith("=true") && !it.startsWith("mShowRequested") }
        return Answer(
            up = windows || insets || dumpSaysUp,
            diagnosis = "accessibility windows list an input-method window: $windows; the field window's ime inset visible: $insets; dumpsys input_method: $dump",
        )
    }
}

/** Reads all of a shell command's output. */
internal object ParcelFileDescriptorReader {
    fun read(fd: android.os.ParcelFileDescriptor): ByteArray = android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }
}

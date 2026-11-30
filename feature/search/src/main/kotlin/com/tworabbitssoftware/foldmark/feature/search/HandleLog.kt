// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import android.util.Log

/**
 * The diagnostic line of the selection's handles (the operator's intermittent "the handles cannot be dragged", 2026-11-22): **every touch that starts while a selection is shown writes one line** with the
 * tag `FOLDMARK-HANDLE`: where the touch is (page and PDF points), how far it is from each knob in dp (the reach is 28 dp), whether a handle took it or the selection answered "a tap elsewhere" (the
 * selection will clear when the finger lifts), and, for a tap on the menu, which action. A later report can be read from the logcat of the phone (`adb logcat -s FOLDMARK-HANDLE`). It holds no
 * text of the document and no file name.
 */
internal object HandleLog {
    const val TAG = "FOLDMARK-HANDLE"

    fun line(text: String) {
        try {
            Log.i(TAG, text)
        } catch (_: RuntimeException) {
            // the plain unit tests have no Android log
        }
    }
}

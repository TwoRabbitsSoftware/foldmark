// SPDX-License-Identifier: AGPL-3.0-or-later

/*
 * The instrumented tests' line "Refresh request: 120 Hz", "Refresh request: off" or, on a screen with one rate only, "Refresh request: off (60 Hz only)" (NFR-14): what Foldmark asks for right now,
 * read by RefreshRateInstrumentedTest. No build shows it to a person: the testers' APK showed it until the operator's request of 2026-12-10 (tk-a845cd9dfafa).
 *
 * This folder (src/diagnostic) is compiled into the debug and phoneTest builds only. The release build has an empty function of the same name (src/release), so the line's words are not in the store bundle
 * at all; scripts\release\build-release-bundle.ps1 refuses a bundle that has them.
 */

package com.tworabbitssoftware.foldmark

import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt

/** The line shows only when an instrumented test says so (set before the Activity starts, and set back). */
@Volatile internal var showRefreshLineInTests = false

internal const val REFRESH_LINE_TAG = "refresh-request-line"

/**
 * Shows the line on [activity] when an instrumented test asked ([showRefreshLineInTests]), in the debug or phoneTest build; otherwise nothing. A plain view on the window's top layer, under the status bar:
 * over the title bar and every screen, taking no touch and not spoken by a screen reader. It changes only when what is asked changes.
 */
internal fun showRefreshRequestLine(activity: Activity, controller: RefreshRateController) {
    if (!showRefreshLineInTests) return
    fun words(asked: Float, oneRate: Boolean) = when {
        asked == 0f -> "Refresh request: off"
        oneRate -> "Refresh request: off (${asked.roundToInt()} Hz only)" // the window is not written: there is nothing to ask for
        else -> "Refresh request: ${asked.roundToInt()} Hz"
    }
    val density = activity.resources.displayMetrics.density
    val line = TextView(activity).apply {
        tag = REFRESH_LINE_TAG
        text = words(0f, oneRate = false) // nothing is asked before the first input
        textSize = 12f
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.argb(200, 0, 0, 0))
        setPadding((6 * density).roundToInt(), 0, (6 * density).roundToInt(), 0)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    val at = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
    line.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
        val top = ViewCompat.getRootWindowInsets(view)?.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())?.top ?: 0
        if (at.topMargin != top) {
            at.topMargin = top
            view.post { view.layoutParams = at }
        }
    }
    (activity.window.decorView as ViewGroup).addView(line, at)
    controller.onAsked = { asked, oneRate ->
        val now = words(asked, oneRate)
        if (line.text.toString() != now) line.text = now // setting the same words again would draw the window again
    }
}

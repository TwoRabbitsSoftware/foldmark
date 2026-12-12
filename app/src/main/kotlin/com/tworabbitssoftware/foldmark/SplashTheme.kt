// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Activity
import android.content.res.Resources
import android.os.Build

/**
 * K7: the theme of Android's own start-up screen follows the page colours. With Night or Dim chosen the splash is dark (`Theme.Foldmark.SplashDark`, res/values-v33); with Normal the app's default comes back.
 * Android keeps the theme for the next cold starts, so it is asked for when the choice changes (and once at each start, which costs one call). **Android 13 and later only:** on an older Android the splash
 * follows the phone's theme as before, and nothing is asked.
 */
internal object SplashTheme {
    /** What was asked for last (a test reads it): the dark theme's id, [Resources.ID_NULL] for the default, or null while nothing was asked (before the first ask, and always below Android 13). */
    @Volatile var asked: Int? = null
        private set

    fun forgetForTests() {
        asked = null
    }

    fun apply(activity: Activity, dark: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val theme = if (dark) R.style.Theme_Foldmark_SplashDark else Resources.ID_NULL
        activity.splashScreen.setSplashScreenTheme(theme)
        asked = theme
    }
}
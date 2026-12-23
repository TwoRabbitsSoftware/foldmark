// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.view.accessibility.AccessibilityManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.tworabbitssoftware.foldmark.feature.viewer.VolumeKeyFacts

/**
 * What "Volume keys turn pages" (F-24) asks of the phone at each press. None of it needs a permission: the audio manager's playback list (other apps' entries come anonymised) and mode, and the accessibility manager's
 * touch exploration are open to every app.
 *
 * - **Something is playing** is `getActivePlaybackConfigurations()` not empty: media, an alarm or timer, a navigation voice, the assistant, a screen reader's voice. (`isMusicActive` looks at the music stream only.)
 * - **A call, ringing or a call app** is `getMode() != MODE_NORMAL`.
 */
internal class AndroidVolumeKeyFacts(private val activity: Activity, private val setting: () -> Boolean) : VolumeKeyFacts {
    private val audio get() = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val accessibility get() = activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager

    override fun settingOn(): Boolean = setting()

    override fun somethingPlaying(): Boolean = audio.activePlaybackConfigurations.isNotEmpty()

    override fun inCallOrRinging(): Boolean = audio.mode != AudioManager.MODE_NORMAL

    override fun touchExplorationOn(): Boolean = accessibility.isTouchExplorationEnabled

    /** A text field has the focus (the window's text input is on a field) or the keyboard is up. */
    override fun typing(): Boolean {
        if (activity.currentFocus?.onCheckIsTextEditor() == true) return true
        val insets = ViewCompat.getRootWindowInsets(activity.window.decorView)
        return insets?.isVisible(WindowInsetsCompat.Type.ime()) == true
    }
}

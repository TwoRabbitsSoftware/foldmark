// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/** The colour theme (S-06 "Colour theme", F-80): changes only the app around the page, never the page itself. [Ink] is the default and the fallback. */
enum class ColourTheme(val key: String) {
    Ink("ink"),
    Sage("sage"),
    Plum("plum"),
    Ember("ember"),

    /** Takes the accent from the phone's wallpaper colours; needs Android 12 or later, and falls back to [Ink] when a colour pair is too weak to read. */
    Wallpaper("wallpaper"),
    ;

    companion object {
        /** The theme a stored key names; anything else (a missing or damaged value) is [Ink]. */
        fun of(key: String?): ColourTheme = entries.firstOrNull { it.key == key } ?: Ink
    }
}

/** S-06 "Light or dark": follows the phone, or is forced. */
enum class ColourMode(val key: String) {
    System("system"),
    Light("light"),
    Dark("dark"),
    ;

    companion object {
        fun of(key: String?): ColourMode = entries.firstOrNull { it.key == key } ?: System
    }
}

/** S-06 "Default zoom for new documents" (F-11): where a document with no remembered place starts. */
enum class DefaultZoom(val key: String) {
    FitWidth("fit_width"),
    FitPage("fit_page"),
    ;

    companion object {
        fun of(key: String?): DefaultZoom = entries.firstOrNull { it.key == key } ?: FitWidth
    }
}

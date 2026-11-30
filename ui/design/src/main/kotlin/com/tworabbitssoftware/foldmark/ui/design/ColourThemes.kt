// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.tworabbitssoftware.foldmark.core.model.ColourTheme

/** The contrast ratio of two colours (WCAG 2): 1 to 21. Text needs 4.5 (08, contrast). */
object Contrast {
    /** The least contrast for text the app accepts (08). */
    const val TEXT = 4.5f

    fun ratio(a: Color, b: Color): Float {
        val l1 = maxOf(a.luminance(), b.luminance())
        val l2 = minOf(a.luminance(), b.luminance())
        return (l1 + 0.05f) / (l2 + 0.05f)
    }
}

/**
 * The four colour themes written from `tokens.json` of design handoff round 5: Colour = base[mode] merged with themes[theme][mode]. A theme changes only the app around the page: the window's
 * background (`bg`), the accent, its soft tint and the text on the accent; the text, borders, warnings and errors are the base's, shared by every theme. **Ink** is [InkTheme] (the default and the
 * fallback).
 */
object ColourThemes {
    /** The colours of [theme] in light or dark. [ColourTheme.Wallpaper] has no fixed colours of its own: it is [InkTheme] here; see [WallpaperColours]. */
    fun of(theme: ColourTheme, dark: Boolean): FoldmarkColors = when (theme) {
        ColourTheme.Ink, ColourTheme.Wallpaper -> if (dark) InkTheme.dark else InkTheme.light
        ColourTheme.Sage -> if (dark) SAGE_DARK else SAGE_LIGHT
        ColourTheme.Plum -> if (dark) PLUM_DARK else PLUM_LIGHT
        ColourTheme.Ember -> if (dark) EMBER_DARK else EMBER_LIGHT
    }

    private fun themed(base: FoldmarkColors, bg: Long, accent: Long, soft: Long, onAccent: Long? = null) = FoldmarkColors(
        bg = Color(bg), bar = base.bar, text = base.text, muted = base.muted, outline = base.outline, border = base.border, field = base.field, page = base.page,
        chip = base.chip, onChip = base.onChip, accent = Color(accent), onAccent = if (onAccent != null) Color(onAccent) else base.onAccent, soft = Color(soft),
        danger = base.danger, warnBg = base.warnBg, warnText = base.warnText,
    )

    private val SAGE_LIGHT = themed(InkTheme.light, bg = 0xFFE4E9E6, accent = 0xFF2F6B4F, soft = 0xFFDDEEE4)
    private val SAGE_DARK = themed(InkTheme.dark, bg = 0xFF0C110F, accent = 0xFF8FD4AE, soft = 0xFF1F3A2D, onAccent = 0xFF06261A)
    private val PLUM_LIGHT = themed(InkTheme.light, bg = 0xFFE9E5EC, accent = 0xFF7A3E9D, soft = 0xFFF0E3F7)
    private val PLUM_DARK = themed(InkTheme.dark, bg = 0xFF100D13, accent = 0xFFD7B1F0, soft = 0xFF3A2748, onAccent = 0xFF2B0F3D)
    private val EMBER_LIGHT = themed(InkTheme.light, bg = 0xFFECE7E3, accent = 0xFFA8471A, soft = 0xFFF8E5DA)
    private val EMBER_DARK = themed(InkTheme.dark, bg = 0xFF120F0D, accent = 0xFFFFB38A, soft = 0xFF45291C, onAccent = 0xFF3A1505)
}

/**
 * Match wallpaper (10 "Colour themes", F-80): the accent comes from the phone's wallpaper colours (Android 12 or later). The colours are the system's, so they are CHECKED at run time, each pair for
 * 4.5 to 1 as text: **accent on bar, accent on bg, accent on soft, and onAccent on accent**. `bg` stays **Ink's** background (designer question Q-10's default), and every other colour is Ink's too.
 * If any pair fails, there are no wallpaper colours: the app uses Ink.
 */
object WallpaperColours {
    /** The four pairs the check looks at, named so a failing test or a message says which one failed. */
    enum class Check(val words: String) { AccentOnBar("accent on the bar"), AccentOnBackground("accent on the background"), AccentOnSoft("accent on its soft tint"), OnAccentOnAccent("text on the accent") }

    /** The pairs that are too weak (below 4.5 to 1) for these colours; empty when every pair passes. */
    fun failing(accent: Color, onAccent: Color, soft: Color, dark: Boolean): List<Check> {
        val ink = if (dark) InkTheme.dark else InkTheme.light
        return buildList {
            if (Contrast.ratio(accent, ink.bar) < Contrast.TEXT) add(Check.AccentOnBar)
            if (Contrast.ratio(accent, ink.bg) < Contrast.TEXT) add(Check.AccentOnBackground)
            if (Contrast.ratio(accent, soft) < Contrast.TEXT) add(Check.AccentOnSoft)
            if (Contrast.ratio(onAccent, accent) < Contrast.TEXT) add(Check.OnAccentOnAccent)
        }
    }

    /** The app's colours made of the wallpaper's [accent], [onAccent] and [soft] (opaque colours), or null when a pair is too weak: the caller then uses Ink. */
    fun derive(accent: Color, onAccent: Color, soft: Color, dark: Boolean): FoldmarkColors? {
        val ink = if (dark) InkTheme.dark else InkTheme.light
        val a = accent.copy(alpha = 1f)
        val o = onAccent.copy(alpha = 1f)
        val s = soft.copy(alpha = 1f)
        if (failing(a, o, s, dark).isNotEmpty()) return null
        return FoldmarkColors(
            bg = ink.bg, bar = ink.bar, text = ink.text, muted = ink.muted, outline = ink.outline, border = ink.border, field = ink.field, page = ink.page,
            chip = ink.chip, onChip = ink.onChip, accent = a, onAccent = o, soft = s, danger = ink.danger, warnBg = ink.warnBg, warnText = ink.warnText,
        )
    }
}

/** What the app really draws with: the colours, and the theme they are (Ink when Match wallpaper was asked for and could not be used). */
class ResolvedTheme(val colours: FoldmarkColors, val theme: ColourTheme, val wallpaperFellBack: Boolean)

/**
 * Chooses the colours for the theme the person picked. [wallpaper] gives the wallpaper-derived colours for the given mode, or null when Android cannot (before 12) or a pair is too weak; it is only
 * asked for [ColourTheme.Wallpaper]. When it has no colours the result is Ink and says [ResolvedTheme.wallpaperFellBack].
 */
fun resolveTheme(choice: ColourTheme, dark: Boolean, wallpaper: (dark: Boolean) -> FoldmarkColors?): ResolvedTheme {
    if (choice != ColourTheme.Wallpaper) return ResolvedTheme(ColourThemes.of(choice, dark), choice, wallpaperFellBack = false)
    val fromWallpaper = wallpaper(dark)
    return if (fromWallpaper != null) ResolvedTheme(fromWallpaper, ColourTheme.Wallpaper, false) else ResolvedTheme(ColourThemes.of(ColourTheme.Ink, dark), ColourTheme.Ink, wallpaperFellBack = true)
}

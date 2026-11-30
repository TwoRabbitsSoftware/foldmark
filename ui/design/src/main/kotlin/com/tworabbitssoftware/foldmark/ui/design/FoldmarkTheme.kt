// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.ui.design

import androidx.compose.foundation.isSystemInDarkTheme
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.tworabbitssoftware.foldmark.core.model.ColourMode
import com.tworabbitssoftware.foldmark.core.model.ColourTheme

/**
 * The colours of the **Ink** theme (the default), light and dark, written from `tokens.json` of design handoff round 3.
 * This is the minimal theme of M1a. Theme switching and the other three themes (Sage, Plum, Ember) arrive with M6.
 *
 * Names follow the token file: base colours first, then the theme's own `bg`, `accent` and `soft`.
 */
@Immutable
class FoldmarkColors(
    val bg: Color,
    val bar: Color,
    val text: Color,
    val muted: Color,
    /** Borders of controls and other non-text marks that must be seen (3:1 against the bar). */
    val outline: Color,
    val border: Color,
    val field: Color,
    /** The colour of a page while it is waiting for its tiles. */
    val page: Color,
    val chip: Color,
    val onChip: Color,
    val accent: Color,
    val onAccent: Color,
    val soft: Color,
    val danger: Color,
    val warnBg: Color,
    val warnText: Color,
)

object InkTheme {
    val light = FoldmarkColors(
        bg = Color(0xFFE6E8EC),
        bar = Color(0xFFFFFFFF),
        text = Color(0xFF15171C),
        muted = Color(0xFF555B66),
        outline = Color(0xFF767C87),
        border = Color(0xFFD3D7DE),
        field = Color(0xFFF3F4F7),
        page = Color(0xFFFFFFFF),
        chip = Color(0xFF1D2027),
        onChip = Color(0xFFFFFFFF),
        accent = Color(0xFF2457C5),
        onAccent = Color(0xFFFFFFFF),
        soft = Color(0xFFE2EAFB),
        danger = Color(0xFFB3261E),
        warnBg = Color(0xFFFDF0D5),
        warnText = Color(0xFF5C3B00),
    )

    val dark = FoldmarkColors(
        bg = Color(0xFF0D0F13),
        bar = Color(0xFF191C22),
        text = Color(0xFFECEEF2),
        muted = Color(0xFFA6ACB7),
        // round 3 checked value: 4.7:1 against the dark bar
        outline = Color(0xFF7E8592),
        border = Color(0xFF2D323B),
        field = Color(0xFF22262E),
        page = Color(0xFFEFEFEB),
        chip = Color(0xFFECEEF2),
        onChip = Color(0xFF15171C),
        accent = Color(0xFFA9C1FF),
        onAccent = Color(0xFF0D1B40),
        soft = Color(0xFF24324F),
        danger = Color(0xFFFFB4AB),
        warnBg = Color(0xFF3A2E14),
        warnText = Color(0xFFF6DFA6),
    )
}

private val LocalFoldmarkColors = staticCompositionLocalOf { InkTheme.light }
private val LocalWallpaperFellBack = staticCompositionLocalOf { false }

/** The app's own colours, next to Material's. */
object FoldmarkTheme {
    val colors: FoldmarkColors
        @Composable @ReadOnlyComposable get() = LocalFoldmarkColors.current

    /** True when "Match wallpaper" is chosen and the app uses Ink instead, because the wallpaper's colours are not readable enough (10, Colour themes). */
    val wallpaperFellBack: Boolean
        @Composable @ReadOnlyComposable get() = LocalWallpaperFellBack.current

    /** Match wallpaper needs Android 12 or later (dynamic colour); before that the choice is unavailable, with the reason "Wallpaper colours need Android 12 or later". */
    @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    val wallpaperAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
}

/** Whether the app is dark for this [mode]: the phone's own setting, or the one the person chose. */
@Composable
fun isDark(mode: ColourMode): Boolean = when (mode) {
    ColourMode.System -> isSystemInDarkTheme()
    ColourMode.Light -> false
    ColourMode.Dark -> true
}

/** The colours Android takes from the wallpaper (Android 12 or later), made into the app's colours if every pair is readable; otherwise null. */
fun wallpaperColours(context: android.content.Context, dark: Boolean): FoldmarkColors? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val scheme = try {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } catch (_: Exception) {
        return null
    }
    return WallpaperColours.derive(accent = scheme.primary, onAccent = scheme.onPrimary, soft = scheme.primaryContainer, dark = dark)
}

/**
 * The Foldmark theme: [theme] (Ink unless told otherwise), following the system's light or dark mode unless told otherwise. [ColourTheme.Wallpaper] takes the accent from the wallpaper when this phone
 * can and every colour pair is readable (see [WallpaperColours]); otherwise it is Ink.
 */
@Composable
fun FoldmarkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    theme: ColourTheme = ColourTheme.Ink,
    /** Where the wallpaper's colours come from (a test gives its own); by default the phone's dynamic colour. */
    wallpaper: (android.content.Context, Boolean) -> FoldmarkColors? = ::wallpaperColours,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val resolved = resolveTheme(theme, darkTheme) { wallpaper(context, it) }
    val c = resolved.colours
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = c.accent,
            onPrimary = c.onAccent,
            primaryContainer = c.soft,
            onPrimaryContainer = c.text,
            background = c.bg,
            onBackground = c.text,
            surface = c.bar,
            onSurface = c.text,
            surfaceVariant = c.field,
            onSurfaceVariant = c.muted,
            outline = c.outline,
            outlineVariant = c.border,
            error = c.danger,
            onError = Color(0xFF690005),
        )
    } else {
        lightColorScheme(
            primary = c.accent,
            onPrimary = c.onAccent,
            primaryContainer = c.soft,
            onPrimaryContainer = c.text,
            background = c.bg,
            onBackground = c.text,
            surface = c.bar,
            onSurface = c.text,
            surfaceVariant = c.field,
            onSurfaceVariant = c.muted,
            outline = c.outline,
            outlineVariant = c.border,
            error = c.danger,
            onError = Color(0xFFFFFFFF),
        )
    }
    CompositionLocalProvider(LocalFoldmarkColors provides c, LocalWallpaperFellBack provides resolved.wallpaperFellBack) {
        MaterialTheme(colorScheme = scheme, typography = FoldmarkFonts.typography, content = content)
    }
}

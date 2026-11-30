// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.ui.design

import androidx.compose.ui.graphics.Color
import com.tworabbitssoftware.foldmark.core.model.ColourTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The four colour themes and Match wallpaper (10 "Colour themes", F-80, 08 contrast). */
class ColourThemesTest {
    private val fixed = listOf(ColourTheme.Ink, ColourTheme.Sage, ColourTheme.Plum, ColourTheme.Ember)

    @Test fun inkIsTheInkThemeObjectAndWallpaperWithoutColoursIsInk() {
        assertSame(InkTheme.light, ColourThemes.of(ColourTheme.Ink, dark = false))
        assertSame(InkTheme.dark, ColourThemes.of(ColourTheme.Ink, dark = true))
        assertSame(InkTheme.light, ColourThemes.of(ColourTheme.Wallpaper, dark = false))
    }

    @Test fun everyThemeHasItsOwnBackgroundAccentAndSoftTintInBothModes() {
        for (dark in listOf(false, true)) {
            val all = fixed.map { ColourThemes.of(it, dark) }
            assertEquals("four different accents", 4, all.map { it.accent }.toSet().size)
            assertEquals("four different backgrounds", 4, all.map { it.bg }.toSet().size)
            assertEquals("four different soft tints", 4, all.map { it.soft }.toSet().size)
        }
    }

    @Test fun aThemeChangesOnlyTheAppAroundThePageNeverTheTextTheWarningsOrThePage() {
        for (dark in listOf(false, true)) {
            val ink = ColourThemes.of(ColourTheme.Ink, dark)
            for (theme in fixed) {
                val c = ColourThemes.of(theme, dark)
                assertEquals(ink.text, c.text); assertEquals(ink.muted, c.muted); assertEquals(ink.bar, c.bar); assertEquals(ink.border, c.border)
                assertEquals(ink.danger, c.danger); assertEquals(ink.warnBg, c.warnBg); assertEquals(ink.warnText, c.warnText); assertEquals("the page is never tinted", ink.page, c.page)
            }
        }
    }

    @Test fun everyThemePassesFourPointFiveToOneForItsAccentAndTheTextOnIt() {
        for (dark in listOf(false, true)) for (theme in fixed) {
            val c = ColourThemes.of(theme, dark)
            val name = "$theme ${if (dark) "dark" else "light"}"
            assertTrue("$name: accent on the bar", Contrast.ratio(c.accent, c.bar) >= 4.5f)
            assertTrue("$name: accent on its background", Contrast.ratio(c.accent, c.bg) >= 4.5f)
            assertTrue("$name: accent on its soft tint", Contrast.ratio(c.accent, c.soft) >= 4.5f)
            assertTrue("$name: text on the accent", Contrast.ratio(c.onAccent, c.accent) >= 4.5f)
            assertTrue("$name: text on its background", Contrast.ratio(c.text, c.bg) >= 4.5f)
        }
    }

    /** WO-13 review F-2: the text colours are shared by every theme but they sit on each theme's OWN backgrounds (the window's and the bar's), light and dark: each pair is read at 4.5 to 1 or better (08). */
    @Test fun theSharedTextColoursAreReadAtFourPointFiveToOneOnEachThemesOwnBackgrounds() {
        for (dark in listOf(false, true)) for (theme in fixed) {
            val c = ColourThemes.of(theme, dark)
            val name = "$theme ${if (dark) "dark" else "light"}"
            for ((what, colour) in listOf("text" to c.text, "muted" to c.muted, "danger" to c.danger)) {
                assertTrue("$name: $what on the window background is ${Contrast.ratio(colour, c.bg)}", Contrast.ratio(colour, c.bg) >= 4.5f)
                assertTrue("$name: $what on the bar is ${Contrast.ratio(colour, c.bar)}", Contrast.ratio(colour, c.bar) >= 4.5f)
            }
        }
    }

    // ---------------------------------------------------------------- Match wallpaper

    private val goodLight = Triple(Color(0xFF1F5FA8), Color(0xFFFFFFFF), Color(0xFFD8E6F8))
    private val goodDark = Triple(Color(0xFFA6C8FF), Color(0xFF0A2D57), Color(0xFF1F3D63))

    @Test fun wallpaperColoursThatPassEveryPairAreUsedAndTheRestIsInk() {
        val light = WallpaperColours.derive(goodLight.first, goodLight.second, goodLight.third, dark = false)
        assertNotNull(light)
        assertEquals(goodLight.first, light!!.accent); assertEquals(goodLight.second, light.onAccent); assertEquals(goodLight.third, light.soft)
        assertEquals("bg stays Ink's (Q-10)", InkTheme.light.bg, light.bg)
        assertEquals(InkTheme.light.text, light.text)
        val dark = WallpaperColours.derive(goodDark.first, goodDark.second, goodDark.third, dark = true)
        assertNotNull(dark)
        assertEquals(InkTheme.dark.bg, dark!!.bg)
    }

    @Test fun eachOfTheFourPairsFailsOnItsOwnAndThenThereAreNoWallpaperColours() {
        // a pale accent: weak on the bar and on the background
        val pale = WallpaperColours.failing(Color(0xFFB9C7DA), Color(0xFF000000), Color(0xFF1A1A1A), dark = false)
        assertTrue(WallpaperColours.Check.AccentOnBar in pale)
        assertTrue(WallpaperColours.Check.AccentOnBackground in pale)
        assertNull(WallpaperColours.derive(Color(0xFFB9C7DA), Color(0xFF000000), Color(0xFF1A1A1A), dark = false))
        // accent on soft fails alone: a dark accent on a soft tint that is nearly as dark
        val (a, o, _) = goodLight
        val soft = Color(0xFF3F78B8)
        assertEquals(listOf(WallpaperColours.Check.AccentOnSoft), WallpaperColours.failing(a, o, soft, dark = false))
        assertNull(WallpaperColours.derive(a, o, soft, dark = false))
        // text on the accent fails alone
        assertEquals(listOf(WallpaperColours.Check.OnAccentOnAccent), WallpaperColours.failing(a, Color(0xFF3A74B5), Color(0xFFD8E6F8), dark = false))
        assertNull(WallpaperColours.derive(a, Color(0xFF3A74B5), Color(0xFFD8E6F8), dark = false))
        // an accent that fails only on Ink's background: strong on the white bar, weak on the grey one
        val edge = Color(0xFF737373)
        val onBar = Contrast.ratio(edge, InkTheme.light.bar)
        val onBg = Contrast.ratio(edge, InkTheme.light.bg)
        assertTrue("the test colour sits between the two ($onBar, $onBg)", onBar >= 4.5f && onBg < 4.5f)
        assertEquals(listOf(WallpaperColours.Check.AccentOnBackground), WallpaperColours.failing(edge, Color.White, Color(0xFFFFFFFF), dark = false))
    }

    @Test fun wallpaperFallsBackToInkWhenAPairFailsAndWhenThereAreNoColours() {
        val fell = resolveTheme(ColourTheme.Wallpaper, dark = false) { null }
        assertEquals(ColourTheme.Ink, fell.theme)
        assertTrue(fell.wallpaperFellBack)
        assertSame(InkTheme.light, fell.colours)
        val weak = resolveTheme(ColourTheme.Wallpaper, dark = true) { dark -> WallpaperColours.derive(Color(0xFF444444), Color.White, Color(0xFF555555), dark) }
        assertEquals("a weak pair means Ink", ColourTheme.Ink, weak.theme)
        assertSame(InkTheme.dark, weak.colours)
        val good = resolveTheme(ColourTheme.Wallpaper, dark = false) { dark -> WallpaperColours.derive(goodLight.first, goodLight.second, goodLight.third, dark) }
        assertEquals(ColourTheme.Wallpaper, good.theme)
        assertFalse(good.wallpaperFellBack)
        assertEquals(goodLight.first, good.colours.accent)
    }

    @Test fun wallpaperIsNotAskedForWhenAnotherThemeIsChosen() {
        var asked = false
        val r = resolveTheme(ColourTheme.Sage, dark = false) { asked = true; null }
        assertFalse(asked)
        assertEquals(ColourTheme.Sage, r.theme)
    }
}

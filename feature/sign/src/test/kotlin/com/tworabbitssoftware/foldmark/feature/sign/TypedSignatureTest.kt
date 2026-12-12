// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * F-55's rules for the typed signature, over the REAL letters of the bundled font files (the files in `res/font`): which style can write a name whole, what moves, what falls back to Open Sans, and what
 * no font has. The team's sample line is "Čačak Ćuprija Đurđevdan Šabac Žabalj".
 */
class TypedSignatureTest {
    private fun font(name: String) = FontCoverage.parse(File("src/main/res/font/$name.ttf").readBytes())

    private val styles = mapOf(TypeStyle.DancingScript to font("dancing_script"), TypeStyle.Caveat to font("caveat"), TypeStyle.HomemadeApple to font("homemade_apple"))
    private val openSans = font("open_sans")

    private fun analyse(name: String, choice: TypeStyle? = null) = TypedSignature.analyse(name, choice, styles, openSans)

    private fun has(f: FontCoverage, text: String) = text.codePoints().toArray().all { f.has(it) }

    // ---------------------------------------------------------------- the font files themselves

    @Test fun theBundledFontsReadAndHaveTheLettersTheSpecSaysTheyHave() {
        for ((name, f) in styles) assertTrue("$name has letters", f.size > 100)
        assertTrue(openSans.size > 500)
        val latinExtended = "ČčĆćĐđŠšŽž"
        assertTrue("Dancing Script has č ć đ š ž and capitals", has(styles.getValue(TypeStyle.DancingScript), latinExtended))
        assertTrue("Caveat has them too", has(styles.getValue(TypeStyle.Caveat), latinExtended))
        assertTrue("and Cyrillic", has(styles.getValue(TypeStyle.Caveat), "Жабаљ Ћићевац"))
        assertFalse("Dancing Script has no Cyrillic", has(styles.getValue(TypeStyle.DancingScript), "Ж"))
        for (c in "ČčĆćĐđ") assertFalse("Homemade Apple lacks $c (the spec: it lacks č, ć, đ and their capitals)", styles.getValue(TypeStyle.HomemadeApple).has(c.code))
        assertTrue("Open Sans has Latin, Greek and Cyrillic", has(openSans, "Čačak Καλαμάτα Шабац"))
        assertFalse("and no Chinese", openSans.has('丽'.code))
    }

    @Test fun aFileThatIsNotAFontHasNoLettersAndDoesNotThrow() {
        assertEquals(0, FontCoverage.parse(byteArrayOf()).size)
        assertEquals(0, FontCoverage.parse(ByteArray(100) { it.toByte() }).size)
        val real = File("src/main/res/font/caveat.ttf").readBytes()
        assertEquals("a cut file reads without a crash", true, FontCoverage.parse(real.copyOf(300)).size >= 0)
        assertEquals(0, FontCoverage.parse("%PDF-1.7 not a font".toByteArray()).size)
    }

    // ---------------------------------------------------------------- which style can write the name

    @Test fun anEmptyNameHasEveryStyleAvailableAndNothingToPlace() {
        val a = analyse("")
        assertTrue(a.offers.all { it.available && it.selectable })
        assertEquals(TypeStyle.DancingScript, a.selected)
        assertFalse(a.hasName)
        assertFalse(a.canPlace)
        assertFalse(a.noStyleHasEveryLetter)
    }

    @Test fun anAsciiNameIsAvailableInEveryStyle() {
        val a = analyse("Valjevo Jagodina")
        assertTrue(a.offers.all { it.available })
        assertTrue(a.canPlace)
        assertEquals(TypeStyle.DancingScript, a.selected)
    }

    @Test fun theTeamsSampleLineMakesHomemadeAppleUnavailableWithItsLettersInTheOrderTheNameHasThem() {
        val a = analyse("Čačak Ćuprija Đurđevdan Šabac Žabalj")
        val apple = a.offers.single { it.style == TypeStyle.HomemadeApple }
        assertFalse(apple.available)
        assertFalse(apple.selectable)
        assertEquals("each letter once, as the name first has it", listOf("Č", "č", "Ć", "Đ", "đ"), apple.missing.filter { it in listOf("Č", "č", "Ć", "Đ", "đ") })
        assertTrue(a.offers.single { it.style == TypeStyle.DancingScript }.available)
        assertTrue(a.offers.single { it.style == TypeStyle.Caveat }.available)
        assertFalse("a style is available, so no fallback is needed", a.noStyleHasEveryLetter)
        assertTrue(a.fallbackLetters.isEmpty() && a.unknown.isEmpty())
    }

    @Test fun theSpecsExampleNameShowsTheLettersAHomemadeAppleLacks() {
        val apple = analyse("ćđ").offers.single { it.style == TypeStyle.HomemadeApple }
        assertEquals(listOf("ć", "đ"), apple.missing)
    }

    @Test fun theSelectionMovesToTheFirstStyleThatHasEveryLetterAndTheReasonStays() {
        val a = analyse("Čačak Ćuprija", choice = TypeStyle.HomemadeApple)
        assertEquals(TypeStyle.DancingScript, a.selected)
        assertTrue(a.movedFromChoice)
        assertEquals("the reason is still there for the style that was chosen", listOf("Č", "č", "Ć"), a.offers.single { it.style == TypeStyle.HomemadeApple }.missing)
    }

    @Test fun aChosenStyleThatCanWriteTheNameStays() {
        val a = analyse("Čačak Ćuprija", choice = TypeStyle.Caveat)
        assertEquals(TypeStyle.Caveat, a.selected)
        assertFalse(a.movedFromChoice)
    }

    @Test fun aCyrillicNameIsAvailableInCaveatOnlyAndTheSelectionGoesThere() {
        val a = analyse("Јагодина Ћићевац")
        assertEquals(listOf(false, true, false), a.offers.map { it.available })
        assertEquals(TypeStyle.Caveat, a.selected)
        assertTrue(a.offers.single { it.style == TypeStyle.DancingScript }.missing.isNotEmpty())
        assertTrue(a.canPlace)
    }

    // ---------------------------------------------------------------- when no style has every letter

    @Test fun aGreekPlaceNameLeavesEveryStyleSelectableAndOpenSansDrawsTheGreekLetters() {
        val a = analyse("Kalamata Καλαμάτα", choice = TypeStyle.DancingScript)
        assertTrue(a.noStyleHasEveryLetter)
        assertTrue("all three stay selectable", a.offers.all { it.selectable })
        assertTrue(a.offers.none { it.available })
        assertEquals("the person's choice stands", TypeStyle.DancingScript, a.selected)
        assertTrue("the Greek letters that the style lacks go to Open Sans", a.fallbackLetters.containsAll(listOf("Κ", "α", "λ", "μ", "ά", "τ")))
        assertTrue(a.unknown.isEmpty())
        assertTrue(a.canPlace)
    }

    @Test fun aJapaneseNameListsTheLettersNoFontHasAndCannotBePlacedUntilTheyAreRemoved() {
        val a = analyse("Lijiang 丽江")
        assertEquals(listOf("丽", "江"), a.unknown)
        assertFalse("nothing is silently dropped, and nothing is placed with letters missing", a.canPlace)
        assertEquals("Lijiang", a.withoutUnknown())
        assertTrue(a.noStyleHasEveryLetter)
        val removed = analyse(a.withoutUnknown())
        assertTrue(removed.canPlace)
        assertTrue(removed.unknown.isEmpty())
    }

    @Test fun aNameWithOnlyLettersNoFontHasIsListedWholeAndTheNameWithoutThemIsEmpty() {
        val a = analyse("丽江")
        assertEquals(listOf("丽", "江"), a.unknown)
        assertEquals("", a.withoutUnknown())
        assertFalse(a.canPlace)
    }

    @Test fun spacesAreNotLettersToCheckAndAWordThatOneStyleLacksDoesNotMixStyles() {
        val a = analyse("  Čačak   Ćuprija  ")
        assertNotNull(a.offers.singleOrNull { it.style == TypeStyle.HomemadeApple })
        assertFalse(a.offers.single { it.style == TypeStyle.HomemadeApple }.missing.contains(" "))
        assertEquals("one style for the whole name", 1, listOf(a.selected).size)
    }

    @Test fun theFallbackScriptsAreLatinGreekAndCyrillicOnly() {
        assertTrue(TypedSignature.isFallbackScript('č'.code))
        assertTrue(TypedSignature.isFallbackScript('Ж'.code))
        assertTrue(TypedSignature.isFallbackScript('λ'.code))
        assertFalse(TypedSignature.isFallbackScript('丽'.code))
        assertFalse(TypedSignature.isFallbackScript('א'.code))
    }
}

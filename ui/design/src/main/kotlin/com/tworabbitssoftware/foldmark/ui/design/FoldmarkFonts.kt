// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.ui.design

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Inter, the interface font of the design (NFR-25, the tokens, WO-26): upstream's **four static files** Inter Regular, Medium, SemiBold and Bold (the weights 400, 500, 600 and 700 of the tokens) from Inter's own
 * release 4.1 (`extras/ttf/`, github.com/rsms/inter), **unmodified**, SIL Open Font License 1.1 (its text, the release's `LICENSE.txt`, is in the app's assets, and the licence screen lists Inter because these files
 * are in the app, F-87). The files are font **resources** of this module (`res/font/inter_regular.ttf` and so on, [FILES]); the evidence has their SHA-256, and a test checks them on the phone.
 *
 * **Why four static files and not the one variable font:** Android 10 (this app's lowest version) does not apply the weight axis of a variable font, whether it is loaded as a resource or from the assets (found by
 * the review of WO-26 and by `InterFontTest`: the weights 500, 600 and 700 came out as the regular weight with an imitation bold). A static file needs no axis, so each weight is its own file and works on every version.
 *
 * **Why resources and not assets** (round 3): a resource font is a plain constant ([family], no `AssetManager`, nothing built per context, nothing that can differ from one process state to another), the type roles
 * of [FoldmarkType] can carry it, and the **theme can name it** (`res/values/themes.xml` gives the framework's title bar `android:fontFamily` `@font/inter_semibold`), so nothing has to be put on the bar's title
 * by hand. The PDF pages never use this font: they show the document's own fonts. Link addresses keep the phone's own monospace font (R5-8).
 */
object FoldmarkFonts {
    /** The resource of each weight of the tokens. */
    val FILES: Map<Int, Int> = mapOf(400 to R.font.inter_regular, 500 to R.font.inter_medium, 600 to R.font.inter_semibold, 700 to R.font.inter_bold)

    /** Inter as a Compose font family: the four weights of the tokens, each its own file. */
    val family: FontFamily = FontFamily(FILES.map { (weight, resource) -> Font(resource, FontWeight(weight)) })

    private fun TextStyle.inInter() = copy(fontFamily = family, letterSpacing = 0.sp)

    /**
     * Material's type scale with [family] as the family of every style and **no extra letter spacing** (the tokens of round 5 give 0 for every role except the overline, 0.06 em, which Material's scale does not have;
     * [FoldmarkType.overline] has it). Material tuned its spacing for Roboto; Inter's own spacing is meant to be used as it is. Line heights are Material's, as before.
     */
    val typography: Typography = Typography().let { t ->
        t.copy(
            displayLarge = t.displayLarge.inInter(), displayMedium = t.displayMedium.inInter(), displaySmall = t.displaySmall.inInter(),
            headlineLarge = t.headlineLarge.inInter(), headlineMedium = t.headlineMedium.inInter(), headlineSmall = t.headlineSmall.inInter(),
            titleLarge = t.titleLarge.inInter(), titleMedium = t.titleMedium.inInter(), titleSmall = t.titleSmall.inInter(),
            bodyLarge = t.bodyLarge.inInter(), bodyMedium = t.bodyMedium.inInter(), bodySmall = t.bodySmall.inInter(),
            labelLarge = t.labelLarge.inInter(), labelMedium = t.labelMedium.inInter(), labelSmall = t.labelSmall.inInter(),
        )
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

import android.content.Context
import com.tworabbitssoftware.foldmark.core.model.TypeStyle

/**
 * The letters of the four bundled font files (`res/font`: Dancing Script, Caveat, Homemade Apple and Open Sans), read from the files themselves ([FontCoverage]). Reads about 1.2 MB: not for the main thread.
 * [bytesOf] gives a font's file for whoever embeds it in a PDF (WO-22): the same bytes the pad checks and draws.
 */
class ResourceFontSource(private val context: Context) : SignatureFontSource {
    override fun load(): FontSet = FontSet(
        TypeStyle.entries.associateWith { FontCoverage.parse(bytesOf(resourceOf(it))) },
        FontCoverage.parse(bytesOf(R.font.open_sans)),
    )

    fun bytesOf(resource: Int): ByteArray = context.resources.openRawResource(resource).use { it.readBytes() }

    companion object {
        /** The font file of a handwriting style. */
        fun resourceOf(style: TypeStyle): Int = when (style) {
            TypeStyle.DancingScript -> R.font.dancing_script
            TypeStyle.Caveat -> R.font.caveat
            TypeStyle.HomemadeApple -> R.font.homemade_apple
        }
    }
}

/** The width of a typed name in a bundled font, measured with the font itself (WO-22: it sizes the box of a typed signature; the engine fits the letters into the box). */
class ResourceTextWidth(private val context: Context) : TextWidth {
    private val typefaces = HashMap<TypeStyle, android.graphics.Typeface?>()

    override fun widthEm(text: String, style: TypeStyle): Float {
        val face = synchronized(typefaces) { typefaces.getOrPut(style) { context.resources.getFont(ResourceFontSource.resourceOf(style)) } }
        val paint = android.graphics.Paint().apply {
            typeface = face
            textSize = MEASURE_SIZE
        }
        return paint.measureText(text.trim()) / MEASURE_SIZE
    }

    private companion object {
        const val MEASURE_SIZE = 100f
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.TypeStyle

/** The bundled handwriting fonts as Compose families, **at weight 400** (the weight the PDF gets, F-55: "what the user sees is what is saved"), and Open Sans for the letters a style lacks. */
object SignatureFamilies {
    fun of(style: TypeStyle): FontFamily = when (style) {
        TypeStyle.DancingScript -> dancingScript
        TypeStyle.Caveat -> caveat
        TypeStyle.HomemadeApple -> homemadeApple
    }

    private val dancingScript = FontFamily(Font(R.font.dancing_script, FontWeight.Normal))
    private val caveat = FontFamily(Font(R.font.caveat, FontWeight.Normal))
    private val homemadeApple = FontFamily(Font(R.font.homemade_apple, FontWeight.Normal))
    val openSans: FontFamily = FontFamily(Font(R.font.open_sans, FontWeight.Normal))

    /** The bundled font files as resources, in the order Dancing Script, Caveat, Homemade Apple, Open Sans (what the engine embeds, WO-22). */
    val fontResources: List<Int> = listOf(R.font.dancing_script, R.font.caveat, R.font.homemade_apple, R.font.open_sans)
}

/** [name] drawn in [style], the letters in [fallbackLetters] in Open Sans (F-55's note case): one style for the name, a plain font only for what the style lacks. */
fun typedText(name: String, style: TypeStyle, fallbackLetters: Collection<String> = emptyList(), size: TextUnit = 24.sp): AnnotatedString {
    val fallback = fallbackLetters.map { it.codePointAt(0) }.toSet()
    return buildAnnotatedString {
        withStyle(SpanStyle(fontFamily = SignatureFamilies.of(style), fontSize = size, fontWeight = FontWeight.Normal)) {
            name.codePoints().forEach { cp ->
                val letter = String(Character.toChars(cp))
                if (cp in fallback) withStyle(SpanStyle(fontFamily = SignatureFamilies.openSans)) { append(letter) } else append(letter)
            }
        }
    }
}

/** A saved or typed signature as a small picture: strokes scaled to fit, or the name in its style (SH-08, Manage). It is a picture: TalkBack reads the row around it, not this. */
@Composable
fun SignatureThumb(art: SignatureArt, ink: Color, modifier: Modifier = Modifier, textSize: TextUnit = 24.sp) {
    Box(modifier.clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        when (art) {
            is SignatureArt.Drawn -> Canvas(Modifier.fillMaxSize()) { drawStrokes(art.strokes.map { s -> s.map { Offset(it.x, it.y) } }, ink, fit = true) }
            is SignatureArt.Typed -> Text(typedText(art.text, art.style, size = textSize), color = ink, maxLines = 1)
        }
    }
}

/**
 * Draws [strokes] (points in the pad's units, [SignatureArt.Drawn.PAD_WIDTH] by [SignatureArt.Drawn.PAD_HEIGHT]) into this scope. With [fit] the drawing is scaled to fill the scope, keeping its shape;
 * otherwise the pad's units are stretched over the scope as they are (the live pad).
 */
internal fun DrawScope.drawStrokes(strokes: List<List<Offset>>, ink: Color, fit: Boolean) {
    if (strokes.isEmpty()) return
    var scaleX = size.width / SignatureArt.Drawn.PAD_WIDTH
    var scaleY = size.height / SignatureArt.Drawn.PAD_HEIGHT
    var dx = 0f
    var dy = 0f
    if (fit) {
        val all = strokes.flatten()
        val minX = all.minOf { it.x }
        val maxX = all.maxOf { it.x }
        val minY = all.minOf { it.y }
        val maxY = all.maxOf { it.y }
        val w = (maxX - minX).coerceAtLeast(1f)
        val h = (maxY - minY).coerceAtLeast(1f)
        val s = minOf(size.width * 0.9f / w, size.height * 0.8f / h)
        scaleX = s
        scaleY = s
        dx = (size.width - w * s) / 2f - minX * s
        dy = (size.height - h * s) / 2f - minY * s
    }
    val width = (if (fit) 2.2f else 3.2f) * density
    for (stroke in strokes) {
        val points = stroke.map { Offset(it.x * scaleX + dx, it.y * scaleY + dy) }
        if (points.size == 1) {
            drawCircle(ink, radius = width / 2f, center = points[0])
        } else {
            val path = Path().apply {
                moveTo(points[0].x, points[0].y)
                for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
            }
            drawPath(path, ink, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

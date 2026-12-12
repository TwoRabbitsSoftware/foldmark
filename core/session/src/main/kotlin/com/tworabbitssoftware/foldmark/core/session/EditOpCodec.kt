// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.TypeStyle

/**
 * An [EditOp] as the tab-separated fields of one line of the edit journal, and back (WO-17). The first field is the tag: `H` the M1 highlight (its line is unchanged, so older journals
 * still replay), `M` a markup, `I` ink, `D` a delete, `P` the restore that puts it back, `V` a move, `R` a resize, `C` a recolour, `T` a typed signature (its text in hex), `F` a form entry (the field name and the two values in hex, `~` for an empty value). Lists use `;` and `|` and `,`, which an [AnnotationId] cannot hold; no field holds free text, so none ever holds a tab or a line break (cycle 55: a delete names its object, it no longer carries the author). A line that does not parse gives null: the ledger treats it like any damaged line.
 */
internal object EditOpCodec {
    fun tagAndFields(op: EditOp): List<String> = when (op) {
        is EditOp.AddHighlight -> listOf("H", op.page.toString(), op.colorArgb.toString(), quadsText(op.quads)) + createdText(op.createdAtMillis)
        is EditOp.AddMarkup -> listOf("M", op.page.toString(), op.kind.ordinal.toString(), op.colorArgb.toString(), op.opacity.toString(), op.id.value, quadsText(op.quads)) + createdText(op.createdAtMillis)
        is EditOp.AddInk -> listOf("I", op.page.toString(), op.colorArgb.toString(), op.thicknessPt.toString(), op.opacity.toString(), op.id.value, strokesText(op.strokes)) + createdText(op.createdAtMillis)
        is EditOp.AddTypedSignature -> listOf("T", op.page.toString(), rectText(op.rect), op.colorArgb.toString(), op.style.key, op.id.value, hexOf(op.text))
        is EditOp.SetField -> listOf("F", op.page.toString(), hexOf(op.field.value), optHex(op.from), optHex(op.to)) + (if (op.alsoOn.isEmpty()) emptyList() else listOf(op.alsoOn.joinToString(",")))
        is EditOp.DeleteAnnotation -> listOf("D", op.page.toString(), op.id.value, op.obj.toString(), op.at.toString())
        is EditOp.RestoreAnnotation -> listOf("P", op.page.toString(), op.id.value, op.obj.toString(), op.at.toString())
        is EditOp.MoveAnnotation -> listOf("V", op.page.toString(), op.id.value, op.dx.toString(), op.dy.toString())
        is EditOp.ResizeAnnotation -> listOf("R", op.page.toString(), op.id.value, rectText(op.from), rectText(op.to))
        is EditOp.Unreadable -> throw IllegalArgumentException("An unreadable line is kept as it was, not encoded again")
        is EditOp.RecolourAnnotation -> listOf("C", op.page.toString(), op.id.value, op.fromArgb.toString(), op.toArgb.toString(), op.fromOpacity.toString(), op.toOpacity.toString())
    }

    /** The operation of [fields] (the tag first), or null when they are not a whole operation. */
    fun fromFields(f: List<String>): EditOp? = try {
        when (f.firstOrNull()) {
            "H" -> if (f.size == 4 || f.size == 5) EditOp.AddHighlight(f[1].toInt(), quadsOf(f[3]), f[2].toInt(), createdOf(f, 4)) else null
            "M" -> if (f.size == 7 || f.size == 8) EditOp.AddMarkup(f[1].toInt(), MarkupKind.entries[f[2].toInt()], quadsOf(f[6]), f[3].toInt(), f[4].toFloat(), AnnotationId(f[5]), createdOf(f, 7)) else null
            "I" -> if (f.size == 7 || f.size == 8) EditOp.AddInk(f[1].toInt(), strokesOf(f[6]), f[2].toInt(), f[3].toFloat(), f[4].toFloat(), AnnotationId(f[5]), createdOf(f, 7)) else null
            "T" -> if (f.size == 7) EditOp.AddTypedSignature(f[1].toInt(), rectOf(f[2]), unhex(f[6]), TypeStyle.of(f[4]) ?: return null, f[3].toInt(), AnnotationId(f[5])) else null
            "F" -> if (f.size == 5 || f.size == 6) EditOp.SetField(f[1].toInt(), FormFieldId(unhex(f[2])), unOptHex(f[3]), unOptHex(f[4]), if (f.size == 6) f[5].split(',').map { it.toInt() } else emptyList()) else null
            "D" -> if (f.size == 5) EditOp.DeleteAnnotation(f[1].toInt(), AnnotationId(f[2]), f[3].toInt(), f[4].toInt()) else null
            "P" -> if (f.size == 5) EditOp.RestoreAnnotation(f[1].toInt(), AnnotationId(f[2]), f[3].toInt(), f[4].toInt()) else null
            "V" -> if (f.size == 5) EditOp.MoveAnnotation(f[1].toInt(), AnnotationId(f[2]), f[3].toFloat(), f[4].toFloat()) else null
            "R" -> if (f.size == 5) EditOp.ResizeAnnotation(f[1].toInt(), AnnotationId(f[2]), rectOf(f[3]), rectOf(f[4])) else null
            "C" -> if (f.size == 7) EditOp.RecolourAnnotation(f[1].toInt(), AnnotationId(f[2]), f[3].toInt(), f[4].toInt(), f[5].toFloat(), f[6].toFloat()) else null
            else -> null
        }
    } catch (_: NumberFormatException) {
        null
    } catch (_: IllegalArgumentException) {
        null // a bad id, a bad kind number or a bad escape
    } catch (_: IndexOutOfBoundsException) {
        null
    }

    /** The creation time as one last field, only when it is known (a line without it is a line of an older journal, and it still reads: the time is then 0). */
    private fun createdText(createdAtMillis: Long): List<String> = if (createdAtMillis == 0L) emptyList() else listOf(createdAtMillis.toString())

    private fun createdOf(f: List<String>, index: Int): Long = if (f.size > index) f[index].toLong() else 0L

    private fun quadsText(quads: List<Quad>): String = quads.joinToString(";") { q -> listOf(q.ulX, q.ulY, q.urX, q.urY, q.llX, q.llY, q.lrX, q.lrY).joinToString(",") }

    private fun quadsOf(text: String): List<Quad> =
        if (text.isEmpty()) {
            emptyList()
        } else {
            text.split(';').map { part ->
                val f = part.split(',').map { it.toFloat() }
                require(f.size == 8)
                Quad(f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7])
            }
        }

    /** Strokes separated by `|`, the points of a stroke by `;`, x and y (and the pressure, only when there is one) by `,`. A stroke has at least one point. */
    private fun strokesText(strokes: List<List<InkPoint>>): String = strokes.joinToString("|") { s -> s.joinToString(";") { p -> if (p.pressure == null) "${p.x},${p.y}" else "${p.x},${p.y},${p.pressure}" } }

    private fun strokesOf(text: String): List<List<InkPoint>> =
        if (text.isEmpty()) {
            emptyList()
        } else {
            text.split('|').map { stroke ->
                require(stroke.isNotEmpty())
                stroke.split(';').map { point ->
                    val xy = point.split(',')
                    require(xy.size == 2 || xy.size == 3) // x, y and, when the stylus reported it, the pressure
                    InkPoint(xy[0].toFloat(), xy[1].toFloat(), xy.getOrNull(2)?.toFloat())
                }
            }
        }

    /** Free text in one field of a line: its UTF-8 bytes in hex, so it never holds a tab, a line break or a separator. */
    private fun hexOf(text: String): String = text.toByteArray(Charsets.UTF_8).joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it) }

    private fun unhex(hex: String): String {
        require(hex.length % 2 == 0 && hex.isNotEmpty())
        return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }.toString(Charsets.UTF_8)
    }

    /** A value that may be empty (a field's value before it was filled): `~` for nothing, else the UTF-8 bytes in hex. */
    private fun optHex(text: String): String = if (text.isEmpty()) "~" else hexOf(text)

    private fun unOptHex(field: String): String = if (field == "~") "" else unhex(field)

    private fun rectText(r: PageRect): String = "${r.left},${r.top},${r.right},${r.bottom}"

    private fun rectOf(text: String): PageRect {
        val f = text.split(',').map { it.toFloat() }
        require(f.size == 4)
        return PageRect(f[0], f[1], f[2], f[3])
    }
}

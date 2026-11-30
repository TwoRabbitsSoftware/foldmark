// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import android.content.Context
import com.artifex.mupdf.fitz.Buffer
import com.artifex.mupdf.fitz.Font
import com.artifex.mupdf.fitz.PDFAnnotation
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.PDFObject
import com.artifex.mupdf.fitz.PDFPage
import com.artifex.mupdf.fitz.Rect
import com.tworabbitssoftware.foldmark.core.model.FailureLog
import java.io.File
import java.io.IOException

/** The letters of a typed signature that no bundled font has: the engine refuses to place it (nothing is dropped, nothing is changed). */
internal class MissingLetters(val letters: List<String>) : IOException("No bundled font has: " + letters.joinToString(" "))

/**
 * Typed signatures in the PDF (F-55, WO-22; the spike's A3 and P11). **MuPDF's own drawing of a FreeText annotation (`update()`) ignores a font we bundle**, so the engine writes the annotation's
 * appearance itself ([SignatureLayout]) with the fonts embedded in the document, and **never calls `update()` on the annotation** (it would replace our appearance with MuPDF's built-in font).
 *
 * - **The fonts** are the app's four bundled files (`res/font`: `dancing_script`, `caveat`, `homemade_apple`, `open_sans`), copied once to this process's cache and loaded from there (MuPDF loads a font from
 *   a file). Each is added to the document (`addFont`) and **named plainly** (`DancingScript`, not the cache path MuPDF would write): no path of the app is in the user's file. They are subset
 *   fonts in a scratch document of our own and grafted into the user's ([subsetFontsOf]): the user's own fonts are never touched.
 * - **Which letter in which font:** the style's own font; Open Sans for a letter the style lacks and it has; a letter in no bundled font is a [MissingLetters] (the pad lists such letters and does not
 *   offer to place them, so this is the second line of defence, not the first).
 * - **The annotation** is a FreeText with the text as its contents, the style in a key of its own (`/FMSignatureStyle`) and a default appearance that names the same font, so a move, a resize and a
 *   recolour can write the appearance again ([rewrite]).
 *
 * Runs on the MuPDF thread only. Every PDF object wrapper is destroyed when the step ends (as the rest of the engine does).
 */
internal class TypedSignatures(private val context: Context) {
    private val fontFiles = HashMap<String, File>()

    /** Places a new typed signature on [page]; false when it could not be done (nothing is left behind). Throws [MissingLetters]. */
    fun place(pdf: PDFDocument, page: PDFPage, rect: Rect, text: String, styleKey: String, rgb: FloatArray, name: String, author: String? = null): Boolean {
        val annotation = page.createAnnotation(PDFAnnotation.TYPE_FREE_TEXT)
        var done = false
        try {
            annotation.setName(name)
            if (author != null) annotation.setAuthor(author) // the author name of Settings (F-43), only when there is one; a typed signature is a mark too
            write(pdf, annotation, rect, text, styleKey, rgb)
            done = true
        } finally {
            if (!done) runCatching { page.deleteAnnotation(annotation) }
            annotation.destroy()
        }
        return true
    }

    /** True when [annotation] is a typed signature of ours (it carries the style key). */
    fun isOurs(annotation: PDFAnnotation): Boolean = withObjects { w -> w.keep(w.keep(annotation.getObject())?.get(STYLE_KEY))?.isName == true }

    /**
     * Writes the appearance of our typed signature [annotation] again, in [rect] (null: where it is) and colour [rgb] (null: as it is), from its contents and its style key: what a move, a resize and a
     * recolour do. False when [annotation] is not one of ours or could not be done.
     */
    fun rewrite(pdf: PDFDocument, annotation: PDFAnnotation, rect: Rect?, rgb: FloatArray?, opacity: Float? = null): Boolean {
        val style = withObjects { w -> w.keep(w.keep(annotation.getObject())?.get(STYLE_KEY))?.takeIf { it.isName }?.asName() } ?: return false
        val text = annotation.contents?.takeIf { it.isNotBlank() } ?: return false
        val target = rect ?: annotation.rect
        val colour = rgb ?: annotation.color?.takeIf { it.size == 3 } ?: floatArrayOf(0f, 0f, 0f)
        write(pdf, annotation, target, text, style, colour, opacity, reuseFonts = true)
        return true
    }

    private fun write(pdf: PDFDocument, annotation: PDFAnnotation, rect: Rect, text: String, styleKey: String, rgb: FloatArray, opacity: Float? = null, reuseFonts: Boolean = false) {
        val width = rect.x1 - rect.x0
        val height = rect.y1 - rect.y0
        if (width <= 0f || height <= 0f) throw IOException("The signature's box has no size")
        val own = Font(fontFile(styleKey).path)
        var plain: Font? = null
        val objects = Objects()
        try {
            val runs = ArrayList<GlyphRun>()
            val missing = ArrayList<String>()
            var current: ArrayList<Pair<Int, Float>>? = null
            var currentResource = ""
            fun flush() {
                val c = current ?: return
                runs += GlyphRun(currentResource, IntArray(c.size) { c[it].first }, FloatArray(c.size) { c[it].second })
                current = null
            }
            var offset = 0
            while (offset < text.length) {
                val cp = text.codePointAt(offset)
                offset += Character.charCount(cp)
                val letter = if (Character.isWhitespace(cp) || Character.isISOControl(cp)) 0x20 else cp
                var resource = "F1"
                var font = own
                var glyph = own.encodeCharacter(letter)
                if (glyph == 0) {
                    val fallback = plain ?: Font(fontFile(FALLBACK_KEY).path).also { plain = it }
                    glyph = fallback.encodeCharacter(letter)
                    resource = "F2"
                    font = fallback
                }
                if (glyph == 0) {
                    String(Character.toChars(letter)).let { if (it !in missing) missing += it }
                    continue
                }
                if (current != null && currentResource != resource) flush()
                if (current == null) {
                    current = ArrayList()
                    currentResource = resource
                }
                current!!.add(glyph to font.advanceGlyph(glyph))
            }
            flush()
            if (missing.isNotEmpty()) throw MissingLetters(missing)
            if (runs.isEmpty()) throw IOException("There is nothing to draw")

            val laid = SignatureLayout.layOut(runs, width, height, rgb)
            val usesPlain = runs.any { it.resource == "F2" }
            val fonts = objects.hold(pdf.newDictionary())
            // A move, a resize and a recolour never change the letters: the subset fonts this annotation already has (its /DR) draw them again, so no new subset is made and none is left unreferenced in the
            // file (the review's MIN-1 of round 2). A new subset only when the annotation has none.
            val existing = if (reuseFonts) existingFonts(annotation, objects, usesPlain, styleKey, text) else null
            if (existing != null) {
                fonts.put("F1", existing.first)
                if (usesPlain) fonts.put("F2", existing.second!!)
            } else {
                val subset = subsetFontsOf(pdf, objects, own, if (usesPlain) plain else null, styleKey, laid, width, height)
                fonts.put("F1", subset.first)
                if (usesPlain) fonts.put("F2", subset.second!!)
            }
            val resources = objects.hold(pdf.newDictionary())
            resources.put("Font", fonts)

            // everything but the appearance first: a change made after setAppearance may ask MuPDF to draw it again, in its own font
            annotation.setRect(rect)
            annotation.setContents(text)
            annotation.setColor(rgb)
            annotation.setBorderWidth(0f)
            if (opacity != null) annotation.setOpacity(opacity.coerceIn(0f, 1f))
            val dictionary = objects.hold(annotation.getObject())
            dictionary.delete("CL") // MuPDF gives a new FreeText a callout line from the page's corner; a signature has none
            dictionary.put(STYLE_KEY, objects.hold(pdf.newName(styleKey)))
            dictionary.put(TEXT_HASH_KEY, objects.hold(pdf.newString(textHash(text)))) // the text the subset fonts below are made for (a later rewrite reuses them only for the same text)
            dictionary.put("DR", resources)
            annotation.setDefaultAppearance("F1", laid.fontSizePt, rgb)
            val content = Buffer()
            try {
                content.writeBytes(laid.content.toByteArray(Charsets.ISO_8859_1))
                annotation.setAppearance(Rect(0f, 0f, width, height), resources, content)
            } finally {
                content.destroy()
            }
        } finally {
            objects.close()
            own.destroy()
            plain?.destroy()
        }
    }

    /**
     * The font objects of [annotation]'s own `/DR` (`F1`, and `F2` when [usesPlain]), **only when they are ours and made for this text**; otherwise null (then a new subset is made). Ours means
     * `F1`'s `/BaseFont` is a subset name of this style's font (`XXXXXX+<plainName(style)>`, six capitals and a plus) and `F2`'s is `XXXXXX+OpenSans`; made for this text means the private
     * `/FMSignatureTextHash` equals the hash of [text] (another app may have changed the contents, or a file may carry our style key and somebody else's fonts: the letters must be in the subset).
     */
    private fun existingFonts(annotation: PDFAnnotation, objects: Objects, usesPlain: Boolean, styleKey: String, text: String): Pair<PDFObject, PDFObject?>? {
        val annotationObject = objects.keep(annotation.getObject()) ?: return null
        val stored = objects.keep(annotationObject.get(TEXT_HASH_KEY))?.takeIf { it.isString }?.asString()
        if (stored != textHash(text)) return null
        val dr = objects.keep(annotationObject.get("DR")) ?: return null
        val table = objects.keep(dr.get("Font"))?.takeIf { it.isDictionary } ?: return null
        val f1 = objects.keep(table.get("F1"))?.takeIf { it.isDictionary || it.isIndirect } ?: return null
        val f2 = objects.keep(table.get("F2"))?.takeIf { !it.isNull }
        if (usesPlain != (f2 != null)) return null
        if (!isSubsetOf(f1, objects, plainName(styleKey))) return null
        if (f2 != null && !isSubsetOf(f2, objects, plainName(FALLBACK_KEY))) return null
        return f1 to f2
    }

    /** True when [font]'s `/BaseFont` is `XXXXXX+[plain]`: a subset of one of our fonts. */
    private fun isSubsetOf(font: PDFObject, objects: Objects, plain: String): Boolean {
        val base = objects.keep(font.get("BaseFont"))?.takeIf { it.isName }?.asName() ?: return false
        return Regex("^[A-Z]{6}[+]" + Regex.escape(plain) + "$").matches(base)
    }

    /** What the annotation keeps of the text its subset fonts were made for: the SHA-256 of it, in hex. */
    private fun textHash(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /**
     * Our fonts in the user's document **already subset, without touching any font of theirs** (WO-22 round 2: `PDFDocument.subsetFonts()` rewrites EVERY subsettable font of the document it runs in, and
     * a form field's font cut to the letters of its page showed no glyph for what was typed later). The fonts are embedded in **a scratch document of our own** with a page that draws exactly the signature,
     * subset THERE, and the subset font objects are grafted into the user's document (`graftObject`). If that cannot be done, the fonts are embedded whole in the user's document (a bigger file, nothing of
     * theirs changed): [subset] says which. Returns the font objects (the style's, and Open Sans when used) to put into the appearance's resources.
     */
    private fun subsetFontsOf(pdf: PDFDocument, objects: Objects, own: Font, plain: Font?, styleKey: String, laid: LaidOutSignature, width: Float, height: Float): Pair<PDFObject, PDFObject?> {
        val scratch = PDFDocument()
        try {
            val scratchObjects = Objects()
            try {
                val fonts = scratchObjects.hold(scratch.newDictionary())
                fonts.put("F1", embedded(scratch, scratchObjects, own, styleKey))
                if (plain != null) fonts.put("F2", embedded(scratch, scratchObjects, plain, FALLBACK_KEY))
                val resources = scratchObjects.hold(scratch.newDictionary())
                resources.put("Font", fonts)
                val content = Buffer()
                try {
                    content.writeBytes(laid.content.toByteArray(Charsets.ISO_8859_1))
                    val page = scratchObjects.hold(scratch.addPage(Rect(0f, 0f, width, height), 0, resources, content))
                    scratch.insertPage(-1, page)
                } finally {
                    content.destroy()
                }
                scratch.subsetFonts() // the scratch document holds our fonts only
                val own1 = objects.hold(pdf.graftObject(scratchObjects.hold(fonts.get("F1"))))
                val own2 = if (plain != null) objects.hold(pdf.graftObject(scratchObjects.hold(fonts.get("F2")))) else null
                return own1 to own2
            } finally {
                scratchObjects.close()
            }
        } catch (e: Throwable) {
            FailureLog.warn("EngineService", "The signature fonts could not be subset in a document of their own; they are embedded whole", e)
            return embedded(pdf, objects, own, styleKey) to (if (plain != null) embedded(pdf, objects, plain, FALLBACK_KEY) else null)
        } finally {
            runCatching { scratch.destroy() }
        }
    }

    /** The font in the document, with a plain name (MuPDF names a font loaded from a file after its path: a private path must not reach the user's file). */
    private fun embedded(pdf: PDFDocument, objects: Objects, font: Font, key: String): PDFObject {
        val fontObject = objects.hold(pdf.addFont(font))
        val name = plainName(key)
        fontObject.put("BaseFont", objects.hold(pdf.newName(name)))
        val descendant = objects.keep(objects.keep(fontObject.get("DescendantFonts"))?.get(0))
        if (descendant != null) {
            descendant.put("BaseFont", objects.hold(pdf.newName(name)))
            objects.keep(descendant.get("FontDescriptor"))?.put("FontName", objects.hold(pdf.newName(name)))
        } else {
            objects.keep(fontObject.get("FontDescriptor"))?.put("FontName", objects.hold(pdf.newName(name)))
        }
        return fontObject
    }

    // The four font files are resources of the app (`res/font` of feature/sign), which this module cannot name: it asks for them by their file names, which are the styles' own keys (the tests prove it).
    @android.annotation.SuppressLint("DiscouragedApi")
    private fun fontFile(key: String): File = fontFiles.getOrPut(key) {
        val id = context.resources.getIdentifier(key, "font", context.packageName)
        if (id == 0) throw IOException("The bundled font $key is not in the app")
        val bytes = context.resources.openRawResource(id).use { it.readBytes() }
        val folder = File(context.cacheDir, "signature-fonts").also { it.mkdirs() }
        val file = File(folder, "$key.ttf")
        if (!file.isFile || file.length() != bytes.size.toLong()) {
            val temp = File(folder, "$key.ttf.tmp")
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) throw IOException("The bundled font $key could not be prepared")
        }
        file
    }

    private fun plainName(key: String): String = when (key) {
        "dancing_script" -> "DancingScript"
        "caveat" -> "Caveat"
        "homemade_apple" -> "HomemadeApple"
        "open_sans" -> "OpenSans"
        else -> "Signature"
    }

    /** The PDF object wrappers of one step, destroyed when it ends (on the MuPDF thread, which is the one this runs on). */
    private class Objects {
        private val all = ArrayList<PDFObject>()

        fun <T : PDFObject> keep(wrapper: T?): T? = wrapper?.also { all.add(it) }

                fun <T : PDFObject> hold(wrapper: T): T = wrapper.also { all.add(it) }

        fun close() {
            all.forEach { runCatching { it.destroy() } }
            all.clear()
        }
    }

    private inline fun <T> withObjects(block: (Objects) -> T): T {
        val objects = Objects()
        try {
            return block(objects)
        } finally {
            objects.close()
        }
    }

    companion object {
        /** The private key of the annotation that says it is a typed signature of ours and in which style (a second-class name: no clash with the PDF's own keys). */
        const val STYLE_KEY = "FMSignatureStyle"

        /** The private key that holds the SHA-256 of the text the annotation's subset fonts were made for (WO-22 follow-up: the fonts are reused only for the same text). */
        const val TEXT_HASH_KEY = "FMSignatureTextHash"
        private const val FALLBACK_KEY = "open_sans"
    }
}

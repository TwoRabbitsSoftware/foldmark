// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import kotlinx.coroutines.CancellationException
import java.io.IOException

/** How wide a typed name is in a style's font, in em (1.0 = the font size): what the box of a typed signature is sized from. */
fun interface TextWidth {
    fun widthEm(text: String, style: TypeStyle): Float
}

/**
 * **The signature placer** (F-51, F-55, WO-22): the call behind WO-23's seam. It turns the pad's art into an edit of the open document, through the session, so the signature is journalled, saved with the
 * file and **undone by Undo like any annotation** (WO-17):
 *
 * - a **typed** signature is [EditOp.AddTypedSignature]: a FreeText annotation whose appearance the engine writes itself, in the chosen handwriting font (Open Sans for a letter the style lacks), the
 *   fonts embedded and subset, no path of the app in the file;
 * - a **drawn** signature is [EditOp.AddInk]: the strokes fitted into the box, in near-black, as ink.
 *
 * Where it goes and how big: [SignTarget.page] and [SignTarget.field] (the signature field it is for, in PDF points) or, with none, the page the reader is on, at the place the reader is
 * ([SignatureGeometry]). Never throws: a document that is read-only, closed or refused by the engine is [PlaceOutcome.Failed]; a window with no open document is [PlaceOutcome.NotAvailable].
 */
class SessionSignaturePlacer(
    private val sessionOf: () -> DocumentSession?,
    private val textWidth: TextWidth,
    private val newId: () -> AnnotationId = { AnnotationId.newId() },
) : SignaturePlacer {
    override suspend fun place(art: SignatureArt, target: SignTarget): PlaceOutcome {
        val session = sessionOf() ?: return PlaceOutcome.NotAvailable
        return try {
            val place = session.place.value
            val page = target.page ?: place.page
            val size = session.pageSize(page)
            val centreX = size.widthPt * place.centerX
            val centreY = size.heightPt * place.centerY
            val op = when (art) {
                is SignatureArt.Typed -> {
                    val natural = SignatureGeometry.typedSize(textWidth.widthEm(art.text, art.style))
                    val box = SignatureGeometry.box(natural, target.field, size.widthPt, size.heightPt, centreX, centreY)
                    EditOp.AddTypedSignature(page, box, art.text.trim(), art.style, INK_COLOUR, newId())
                }
                is SignatureArt.Drawn -> {
                    val natural = SignatureGeometry.drawnSize(SignatureGeometry.boundsOf(art.strokes))
                    val box = SignatureGeometry.box(natural, target.field, size.widthPt, size.heightPt, centreX, centreY)
                    val ink = SignatureGeometry.ink(art, box)
                    EditOp.AddInk(page, ink.strokes, INK_COLOUR, ink.thicknessPt, 1f, newId())
                }
            }
            session.perform(op)
            PlaceOutcome.Placed
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            PlaceOutcome.Failed
        } catch (_: RuntimeException) {
            PlaceOutcome.Failed // a document that is read-only or closed, a page that is not there
        }
    }

    private companion object {
        /** A signature is drawn in near-black ink, as a pen would (the pad shows it so). */
        const val INK_COLOUR = 0xFF14213D.toInt()
    }
}

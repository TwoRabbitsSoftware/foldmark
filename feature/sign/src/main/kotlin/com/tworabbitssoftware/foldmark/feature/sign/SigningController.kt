// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tworabbitssoftware.foldmark.core.model.SaveOutcome
import com.tworabbitssoftware.foldmark.core.model.SavedSignature
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.SignatureKind
import com.tworabbitssoftware.foldmark.core.model.SignatureStore
import com.tworabbitssoftware.foldmark.core.model.SigningPrefs
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Where a signature goes: [label] is how the screens name it ("“Tenant's signature” on page 12", or just "page 12"); a null label is a signature with no named place. [page] (zero-based) and [field] (a
 * signature field's rectangle on it, in PDF points, y downwards) are where it is placed (WO-22): with none the reader's own page and place are used, and with a [field] the signature fits inside it.
 */
data class SignTarget(val label: String?, val page: Int? = null, val field: com.tworabbitssoftware.foldmark.core.model.PageRect? = null)

/** What placing a signature did. */
sealed interface PlaceOutcome {
    /** Placed on the page (or in the field) and selected: F-51's "Done places the signature on the page, selected". */
    data object Placed : PlaceOutcome

    /** There is nothing to place with yet (WO-22's signature appearance is not in the app). The signature is kept if the person asked for that, and the person is told. */
    data object NotAvailable : PlaceOutcome

    /** The engine could not place it. */
    data object Failed : PlaceOutcome
}

/**
 * **The seam for placing** (F-51, F-55): WO-22's signature appearance (our own appearance, the font embedded and subset, no private path in the file, fitted inside a field) is implemented behind
 * this call. Until it is merged the app gives [UnavailablePlacer]. **WO-23 builds everything else; placing is this one call.**
 */
fun interface SignaturePlacer {
    suspend fun place(art: SignatureArt, target: SignTarget): PlaceOutcome
}

/** The placer of an app that has no signature appearance yet: it places nothing and says so. */
object UnavailablePlacer : SignaturePlacer {
    override suspend fun place(art: SignatureArt, target: SignTarget): PlaceOutcome = PlaceOutcome.NotAvailable
}

/** A short message the person is told after signing (F-51: "if saving one fails, it is still placed, and the user is told"). */
enum class SignNotice {
    /** The signature could not be kept for next time (the phone's storage); it was placed. */
    NotKept,

    /** Five are kept already; it was placed, and Settings can delete one. */
    StoreFull,

    /** There is no way to place a signature yet. */
    CannotPlaceYet,

    /** Placing failed. */
    PlaceFailed,
}

/** What is on the screen of the signing flow. */
sealed interface SignScreen {
    data object Hidden : SignScreen

    /** SH-08. */
    data object Picker : SignScreen

    /** S-07. [forSettings]: opened from Settings to keep a signature, not to sign (Done keeps it and places nothing, and D-16 is not shown). */
    data class Pad(val model: SigningPadModel, val forSettings: Boolean) : SignScreen

    /** D-16, the one-time note, before the signature goes on the page. */
    data object AboutDrawn : SignScreen
}

/** The letters of the bundled fonts, read when first needed (F-55). */
fun interface SignatureFontSource {
    /** The coverage of the three handwriting styles and of Open Sans (in this order of use). Reads files: not for the main thread. */
    fun load(): FontSet
}

/** The letters of the four bundled fonts. */
class FontSet(val styles: Map<TypeStyle, FontCoverage>, val fallback: FontCoverage)

/**
 * The signing flow (F-51, F-55): SH-08 (the saved signatures, or straight to S-07 when none is kept), S-07 (the pad), D-16 (once, the first time anyone signs) and what follows Done: keeping the
 * signature when the person asked, then placing it through [placer]. **Main-thread use**: [screen] and [notice] are Compose state; the store and the preferences are read and written on [io].
 *
 * - **D-16 is shown once**, before the first signature goes on a page (drawn, typed or a saved one picked); "OK" and "Learn more" both mark it seen. Creating a signature from Settings is not signing.
 * - **Keeping can fail without stopping the signing**: a full store or a failed write is told ([SignNotice]) and the signature is still placed.
 * - A signature or initials made from Settings are only kept.
 */
class SigningController(
    private val scope: CoroutineScope,
    private val store: SignatureStore,
    private val prefs: SigningPrefs,
    private val fonts: SignatureFontSource,
    private val placer: () -> SignaturePlacer = { UnavailablePlacer },
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** "Learn more" in D-16: the app opens Help's signing topic. */
    var openHelp: () -> Unit = {},
) {
    var screen by mutableStateOf<SignScreen>(SignScreen.Hidden)
        private set

    var notice by mutableStateOf<SignNotice?>(null)
        private set

    /** The saved ones, as SH-08 and Manage show them: read again when the store says it changed (and when SH-08 opens). */
    var saved by mutableStateOf<List<SavedSignature>>(emptyList())
        private set

    var target by mutableStateOf(SignTarget(null))
        private set

    private var fontSet: FontSet? = null

    private class Pending(val art: SignatureArt, val kind: SignatureKind, val keep: Boolean)

    private var pending: Pending? = null

    /** Reads the saved ones again (off the main thread). */
    fun refresh() {
        scope.launch { saved = withContext(io) { store.list() } }
    }

    /** "Sign" (S-02) or a tap on a signature field: SH-08, or S-07 at once when none is kept. */
    fun open(where: SignTarget) {
        target = where
        notice = null
        scope.launch {
            val list = withContext(io) { store.list() }
            saved = list
            if (list.isEmpty()) showPad(SignatureKind.Signature, forSettings = false) else screen = SignScreen.Picker
        }
    }

    /** SH-08's "New signature". */
    fun newSignature() {
        scope.launch { showPad(SignatureKind.Signature, forSettings = false) }
    }

    /** From Settings (Manage): a signature or initials to keep, with nothing to place. */
    fun createForSettings(kind: SignatureKind) {
        target = SignTarget(null)
        scope.launch { showPad(kind, forSettings = true) }
    }

    private suspend fun showPad(kind: SignatureKind, forSettings: Boolean) {
        val set = fontSet ?: withContext(io) { fonts.load() }.also { fontSet = it }
        screen = SignScreen.Pad(SigningPadModel(kind, set.styles, set.fallback), forSettings)
    }

    /** SH-08: a saved signature was picked: it is placed (D-16 first when it is the first time). */
    fun pick(signature: SavedSignature) {
        proceed(Pending(signature.art, signature.kind, keep = false), mayShowNote = true)
    }

    /** S-07's Done. */
    fun done(pad: SignScreen.Pad) {
        val art = pad.model.art() ?: return
        val pendingOne = Pending(art, pad.model.kind, keep = pad.model.saveForNextTime || pad.forSettings)
        if (pad.forSettings) {
            screen = SignScreen.Hidden
            scope.launch { keepIt(pendingOne) }
        } else {
            proceed(pendingOne, mayShowNote = true)
        }
    }

    /** S-07's Cancel or close, SH-08's close, Back: nothing is kept or placed. */
    fun cancel() {
        pending = null
        screen = SignScreen.Hidden
    }

    /** D-16's OK or Learn more: the note is marked seen and the signature goes on. [learnMore] also opens Help. */
    fun dismissAboutDrawn(learnMore: Boolean) {
        val waiting = pending
        pending = null
        screen = SignScreen.Hidden
        scope.launch {
            withContext(io) { runCatching { prefs.drawnSignatureNoteSeen = true } }
            if (learnMore) openHelp()
            if (waiting != null) finish(waiting)
        }
    }

    fun dismissNotice() {
        notice = null
    }

    /** Manage: deletes the saved signature [id]. */
    fun delete(id: String) {
        scope.launch {
            withContext(io) { store.delete(id) }
            saved = withContext(io) { store.list() }
        }
    }

    /** S-06 "Delete saved signatures", after its question: every saved signature goes. False when one could not be deleted. */
    suspend fun deleteAll(): Boolean {
        val all = withContext(io) { store.deleteAll() }
        saved = withContext(io) { store.list() }
        return all
    }

    private fun proceed(one: Pending, mayShowNote: Boolean) {
        scope.launch {
            val seen = withContext(io) { runCatching { prefs.drawnSignatureNoteSeen }.getOrDefault(false) }
            if (mayShowNote && !seen) {
                pending = one
                screen = SignScreen.AboutDrawn
            } else {
                screen = SignScreen.Hidden
                finish(one)
            }
        }
    }

    private suspend fun finish(one: Pending) {
        keepIt(one)
        when (placer().place(one.art, target)) {
            PlaceOutcome.Placed -> Unit
            PlaceOutcome.NotAvailable -> if (notice == null) notice = SignNotice.CannotPlaceYet
            PlaceOutcome.Failed -> notice = SignNotice.PlaceFailed
        }
    }

    private suspend fun keepIt(one: Pending) {
        if (!one.keep) return
        when (withContext(io) { store.save(one.kind, one.art) }) {
            is SaveOutcome.Saved -> saved = withContext(io) { store.list() }
            SaveOutcome.Full -> notice = SignNotice.StoreFull
            SaveOutcome.Failed -> notice = SignNotice.NotKept
        }
    }
}

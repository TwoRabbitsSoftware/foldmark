// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/** A signature or the person's initials (S-07 "create a signature or initials", SH-08). */
enum class SignatureKind(val key: String) {
    Signature("signature"),
    Initials("initials"),
    ;

    companion object {
        fun of(key: String?): SignatureKind = entries.firstOrNull { it.key == key } ?: Signature
    }
}

/**
 * The three handwriting styles of F-55's typed signature, in the order they are offered: **Dancing Script** first (SIL OFL 1.1), then **Caveat** (OFL; it also has Cyrillic) and **Homemade Apple**
 * (Apache 2.0; it lacks č, ć, đ and Cyrillic). [key] is the stable name kept in a saved signature.
 */
enum class TypeStyle(val key: String) {
    DancingScript("dancing_script"),
    Caveat("caveat"),
    HomemadeApple("homemade_apple"),
    ;

    companion object {
        fun of(key: String?): TypeStyle? = entries.firstOrNull { it.key == key }
    }
}

/** One point of a drawn stroke, in the pad's own units: x from 0 (left) to [DrawnSignature.PAD_WIDTH], y from 0 (top) to [DrawnSignature.PAD_HEIGHT]. */
data class StrokePoint(val x: Float, val y: Float)

/**
 * What a signature looks like (F-51, F-55): a **drawing** (strokes of points on the pad's unit grid, so it can be drawn again at any size) or **typed text** in one of the three handwriting styles.
 * It is only a picture: F-51 and D-16 say so in plain words.
 */
sealed interface SignatureArt {
    /** Strokes on a pad of [PAD_WIDTH] by [PAD_HEIGHT] units; a stroke of one point is a dot. */
    data class Drawn(val strokes: List<List<StrokePoint>>) : SignatureArt {
        init {
            require(strokes.isNotEmpty() && strokes.all { it.isNotEmpty() }) { "A drawn signature has at least one stroke, and every stroke has a point" }
        }

        companion object {
            const val PAD_WIDTH = 1000f
            const val PAD_HEIGHT = 400f
        }
    }

    /** A name typed in [style]; [text] is what the person typed (letters, spaces and the usual marks), as typed. */
    data class Typed(val text: String, val style: TypeStyle) : SignatureArt {
        init {
            require(text.isNotBlank()) { "A typed signature has a name" }
        }
    }
}

/** A signature the person kept for reuse (F-51): up to [SignatureStore.MAX_SAVED], in app-private storage, excluded from backups. [id] is stable and file-safe. */
data class SavedSignature(val id: String, val kind: SignatureKind, val art: SignatureArt, val addedMillis: Long)

/** What saving one did: kept, refused because [SignatureStore.MAX_SAVED] are kept already, or failed (the phone's storage). */
sealed interface SaveOutcome {
    data class Saved(val signature: SavedSignature) : SaveOutcome

    /** Five are kept: the person deletes one (S-06 Manage) to keep another. The new one can still be placed (F-51). */
    data object Full : SaveOutcome

    data object Failed : SaveOutcome
}

/**
 * The saved signatures and initials (F-51, WO-23): **in app-private storage, excluded from backups, with no extra lock** (decided by the operator), at most [MAX_SAVED] in all (signatures and initials
 * together), deletable in S-06. **WO-23 implements it** in `data/store`.
 */
interface SignatureStore {
    /** The saved ones, oldest first. A file that is damaged is not listed (and is not an error). */
    fun list(): List<SavedSignature>

    /** Keeps [art] as a new saved signature of [kind]. Never throws. */
    fun save(kind: SignatureKind, art: SignatureArt): SaveOutcome

    /** Deletes the saved signature [id]; false when there was none or it could not be deleted. */
    fun delete(id: String): Boolean

    /** Deletes every saved signature (S-06 "Delete saved signatures", after its question). False when one could not be deleted. */
    fun deleteAll(): Boolean

    /** A number that rises each time the list changes: a screen that shows it reads [list] again when it moves. */
    val version: kotlinx.coroutines.flow.StateFlow<Long>

    companion object {
        /** Up to 5 saved signatures and initials (F-51, ESTIMATE). */
        const val MAX_SAVED = 5
    }
}

/** A [SignatureStore] in memory, for tests and for a window with no store yet. */
class InMemorySignatureStore : SignatureStore {
    private val items = ArrayList<SavedSignature>()
    private val versionFlow = kotlinx.coroutines.flow.MutableStateFlow(0L)
    private var counter = 0

    override val version: kotlinx.coroutines.flow.StateFlow<Long> get() = versionFlow

    @Synchronized override fun list(): List<SavedSignature> = items.toList()

    @Synchronized override fun save(kind: SignatureKind, art: SignatureArt): SaveOutcome {
        if (items.size >= SignatureStore.MAX_SAVED) return SaveOutcome.Full
        val saved = SavedSignature("m${++counter}", kind, art, counter.toLong())
        items += saved
        versionFlow.value += 1
        return SaveOutcome.Saved(saved)
    }

    @Synchronized override fun delete(id: String): Boolean = items.removeAll { it.id == id }.also { if (it) versionFlow.value += 1 }

    @Synchronized override fun deleteAll(): Boolean {
        if (items.isEmpty()) return true
        items.clear()
        versionFlow.value += 1
        return true
    }
}

/**
 * What the app remembers about signing (D-16): **the one-time note "About drawn signatures" has been shown** (F-51, F-55, Q-18). Off at first; "Reset all settings" turns it off again, so the note
 * comes back once. **WO-23 implements it** in `data/store`.
 */
interface SigningPrefs {
    var drawnSignatureNoteSeen: Boolean
}

/** A [SigningPrefs] in memory, for tests. */
class InMemorySigningPrefs(@Volatile override var drawnSignatureNoteSeen: Boolean = false) : SigningPrefs

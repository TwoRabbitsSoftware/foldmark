// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tworabbitssoftware.foldmark.core.model.Place
import kotlin.math.abs
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * The jump-back control's memory (F-12): after any jump (Go to page, a link, a contents entry, a search result) the place the reader left is kept, and "Back to
 * page 3" returns to it. **Up to [CAPACITY] steps** (ESTIMATE); the oldest goes first. **System Back never walks this**: it is a visible control of its own (the Back
 * rule in 04), which is why nothing here knows about Back.
 *
 * The control goes away when the reader scrolls [FAR_PAGES] or more pages away from the target of the jump (04 leaves "far" to the design; ESTIMATE), and when it is
 * dismissed with its cross; the steps go with it, so a stale one never comes back.
 *
 * Kept in [ViewerState], so a fold or a rotation (the Activity is rebuilt) keeps it. A process death does not: only the place is stored then.
 */
class JumpHistory {
    private val steps = ArrayDeque<Place>()

    /** Counts every change, so a screen that reads [top] or [visible] is told. */
    private var version by mutableIntStateOf(0)

    /** The page the last jump landed on (0-based): how far the reader has scrolled from it decides when the control goes away. */
    private var target by mutableStateOf<Int?>(null)

    /** False from the jump until the view has arrived (the page list tells with [landed]): the pages the reader is still on at that moment are not "far from the target". */
    private var armed = false

    /**
     * True after a re-layout re-mapped the steps ([remap]) until the next jump: the layout changed the number of pages between the reader and the target, so "far from the target" cannot be told by the old measure; the control stays
     * (the reader's cross, or the next jump, ends it) instead of vanishing because the pages became more.
     */
    private var frozen = false

    /** The place a tap on the control returns to, or null when there is no step (the control is not shown). */
    val top: Place?
        get() {
            version
            return steps.lastOrNull()
        }

    /** True while the control shows: there is a step, and the reader has not scrolled far from the target. */
    val visible: Boolean
        get() {
            version
            return steps.isNotEmpty() && target != null
        }

    /** The number of steps kept. */
    val size: Int
        get() {
            version
            return steps.size
        }

    /** A jump from [from] to [landedOnPage] (0-based) was made. */
    fun recordJump(from: Place, landedOnPage: Int) {
        // a jump to the page the reader is on already is no jump
        if (from.page == landedOnPage) return
        steps.addLast(from)
        while (steps.size > CAPACITY) steps.removeFirst()
        target = landedOnPage
        armed = false
        frozen = false
        version++
    }

    /** The view has arrived at the target of the last jump (or step back): from now on scrolling far from it takes the control away. */
    fun landed() {
        if (!frozen) armed = true
    }

    /** Takes the last step off and returns it, for "Back to page N" or Alt+Left; null when there is none. The target becomes where the reader is now. */
    fun back(): Place? {
        val place = steps.removeLastOrNull() ?: return null
        target = if (steps.isEmpty()) null else place.page
        armed = false
        frozen = false
        version++
        return place
    }

    /** The reader is on [page] (0-based) now: when that is [FAR_PAGES] or more from the target, the control goes away with its steps. */
    fun scrolledTo(page: Int) {
        val t = target ?: return
        if (armed && abs(page - t) >= FAR_PAGES) clear()
    }

    /**
     * **The pages the steps and the target stand for, in the layout the document is in now** (F-98, cycle 59): each step's page, oldest first, then the target of the last jump when there is one. A flowing
     * document's re-layout asks the session where each of these pages is in the new layout (the restore rule: chapter place, then the first words, then the estimate) and [remap] puts the answers in.
     */
    fun pages(): List<Int> = steps.map { it.page } + listOfNotNull(target)

    /**
     * A re-layout is about to begin: the reader's place is published before the steps are re-mapped, and the page list then reports a page that is far from the target of the old numbering; the control must not take that for
     * the reader scrolling away. It is frozen from here, and **it stays frozen after the answers are put in ([remap]), until the cross, the next jump or Back** (as [frozen] says): the layout changed the number of pages between the
     * reader and the target, so F-12's "scrolled far from the target" rule is not applied to those steps (the one exception to it, named in F-98).
     */
    fun beginRelayout() {
        armed = false
        frozen = true
    }

    /** Puts the answers of a re-layout in: [moved] is [pages] in the new layout, the same order. A list that does not match (the steps changed meanwhile) changes nothing. */
    fun remap(moved: List<Int>) {
        val expected = steps.size + (if (target != null) 1 else 0)
        if (moved.size != expected) return
        for (i in steps.indices) steps[i] = steps[i].copy(page = moved[i], centerY = 0f)
        if (target != null) target = moved.last()
        armed = false
        frozen = true
        version++
    }

    /** Forgets every step (the cross, a scroll far from the target, or a new document). */
    fun clear() {
        if (steps.isEmpty() && target == null) return
        steps.clear()
        target = null
        version++
    }

    companion object {
        const val CAPACITY = 20
        const val FAR_PAGES = 3
    }
}

/**
 * What a jump aims at, so that one made **while a re-layout runs** can find its place in the new layout (F-98, cycle 65): it waits until the layout ends and is then made in the new layout, and its jump-back step is the new layout's place.
 * The old layout's page numbers mean nothing in the new one, so each kind says how to find its page there.
 */
sealed interface JumpTarget {
    /** A page number the reader chose (Go to page, the first page): the same number in the new layout, kept inside it. */
    data class Number(val page: Int) : JumpTarget

    /** The last page, whatever the layout. */
    data object Last : JumpTarget

    /** A page of the old layout that the scrubber named: the same share of the document in the new layout (a scrub is a position on a track). */
    data class Share(val page: Int) : JumpTarget

    /**
     * A link to another place in the document: its own [destination] is found again in the new layout; [page] (the old layout's page) is the fallback, by its share, for a link whose destination the engine did not keep or cannot find.
     */
    data class Link(val page: Int, val destination: String?) : JumpTarget

    /** A Contents entry: [path] names it in the outline, which is read again after the layout, so the entry's page is the new layout's; [page] is the guess when the outline cannot be read. */
    data class Entry(val path: String, val page: Int) : JumpTarget
}

/** Where a jump made during a re-layout lands in the new layout (see [JumpTarget]). */
object RelayoutJump {
    /** The page (0-based) in a layout of [pagesNow] pages for [target], aimed at in a layout of [pagesBefore] pages. [JumpTarget.Entry] is taken as its guess: the caller reads the outline again for the exact page. */
    fun page(target: JumpTarget, pagesBefore: Int, pagesNow: Int): Int {
        if (pagesNow <= 0) return 0
        val last = pagesNow - 1
        return when (target) {
            is JumpTarget.Number -> target.page.coerceIn(0, last)
            JumpTarget.Last -> last
            is JumpTarget.Share -> shareOf(target.page, pagesBefore, pagesNow)
            is JumpTarget.Link -> shareOf(target.page, pagesBefore, pagesNow)
            is JumpTarget.Entry -> shareOf(target.page, pagesBefore, pagesNow)
        }
    }

    private fun shareOf(page: Int, pagesBefore: Int, pagesNow: Int): Int {
        if (pagesBefore <= 0 || pagesBefore == pagesNow) return page.coerceIn(0, pagesNow - 1)
        return (((page.coerceIn(0, pagesBefore - 1) + 0.5f) / pagesBefore) * pagesNow).toInt().coerceIn(0, pagesNow - 1)
    }
}

/** One re-layout of a flowing document at a time, and the jumps that wait for it. */
class RelayoutGate {
    internal val lock = kotlinx.coroutines.sync.Mutex()

    /**
     * Runs [act] now when no re-layout runs; while one does, after it has ended, inside the lock (so no other re-layout begins between [act] and what it leaves behind, and a later one re-maps it). A step back
     * waits in this way (F-98, cycle 66): its step is in the new layout's numbering by then.
     */
    fun whenIdle(scope: kotlinx.coroutines.CoroutineScope, act: () -> Unit) {
        if (!lock.isLocked) {
            act()
            return
        }
        scope.launch { lock.withLock { act() } }
    }

    /**
     * **A jump made while a re-layout runs waits** (F-98, cycle 65): [land] is called with the page to go to now when no re-layout runs; while one does, after it has ended, with the page in the new layout ([RelayoutJump]).
     * [exactPage] finds the page of a Contents entry or a link in the new layout (null: it cannot, and the target's own fallback is used). [pagesNow] is the page count of the layout the document is in. [land] runs inside
     * the lock, so no other re-layout begins between the jump and its jump-back step, and a later one re-maps both. A jump made while the window is still settling (before the layout has begun) is made at once: the layout
     * that follows re-maps it with the steps.
     */
    fun whenLaidOut(
        scope: kotlinx.coroutines.CoroutineScope,
        target: JumpTarget,
        pagesNow: () -> Int,
        exactPage: suspend (JumpTarget) -> Int?,
        land: (Int) -> Unit,
    ) {
        val before = pagesNow()
        if (!lock.isLocked) {
            land(RelayoutJump.page(target, before, before))
            return
        }
        scope.launch {
            lock.withLock {
                val now = pagesNow()
                // a Contents entry or a link with a destination is asked for its own page; any failure of that is "cannot find" (the target's own fallback is used)
                val asks = target is JumpTarget.Entry || (target is JumpTarget.Link && target.destination != null)
                val exact = if (!asks) null else try {
                    exactPage(target)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                land(RelayoutJump.page(if (exact != null) JumpTarget.Number(exact) else target, before, now))
            }
        }
    }
}

/**
 * **The jump-back control's step back** (F-12; "Back to page ...", Alt+Left, the mouse's back button): made at once, or, while a re-layout runs, after it has ended (F-98, cycle 66), when the steps have been re-mapped
 * into the new layout. A step taken off while the layout is asking for the steps' new places would leave the other steps in the old layout's numbering.
 */
class JumpBack(private val jumps: JumpHistory, private val gate: RelayoutGate) {
    /**
     * Goes back one step with [go] (given the step's place). True when there is a step to go back to (the press or the key is taken): [requireVisible] asks for the control to be showing (Alt+Left, the mouse's
     * button), as before.
     */
    fun step(scope: kotlinx.coroutines.CoroutineScope, requireVisible: Boolean, go: (Place) -> Unit): Boolean {
        val there = if (requireVisible) jumps.visible else jumps.top != null
        if (!there) return false
        gate.whenIdle(scope) { jumps.back()?.let(go) }
        return true
    }
}

/** What the Go to page field says (SH-09). The numbers are the ones the person sees: they count from 1. */
sealed interface GoToPageInput {
    /** A page of the document: [page] counts from 0, as the viewer does. */
    data class Valid(val page: Int) : GoToPageInput

    /** A number, but not a page of this document: "There's no page [entered]. This document has pages 1 to [pages]." The sheet stays open and nothing moves. */
    data class OutOfRange(val entered: Long, val pages: Int) : GoToPageInput

    /** Nothing to go to yet: the field is empty (or has no digits). */
    data object Empty : GoToPageInput
}

object GoToPage {
    /** Reads [text] as a page number of a document of [pageCount] pages. Spaces around it are ignored; anything that is not a whole number counts as empty. */
    fun parse(text: String, pageCount: Int): GoToPageInput {
        val digits = text.trim()
        if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return GoToPageInput.Empty
        // more digits than any document has pages: out of range, without overflowing
        val entered = digits.toLongOrNull() ?: return GoToPageInput.OutOfRange(Long.MAX_VALUE, pageCount)
        return if (entered in 1..pageCount.toLong()) GoToPageInput.Valid((entered - 1).toInt()) else GoToPageInput.OutOfRange(entered, pageCount)
    }
}

/** The scrubber's maths: the position of its handle on the track and the page under it. */
object ScrubberMath {
    /** The handle's place on its track, 0 (the first page) to 1 (the last page), for a reading place at [pageIndex] and [fractionInPage] (0 to 1) of that page. */
    fun progress(pageIndex: Int, fractionInPage: Float, pageCount: Int): Float {
        if (pageCount <= 1) return 0f
        val ofDocument = (pageIndex + fractionInPage.coerceIn(0f, 1f)) / pageCount // 0 to 1 over the whole document
        // the handle's track ends at the first and the last page (pageAt), so the last page's start is the end of the track
        return (ofDocument * pageCount / (pageCount - 1)).coerceIn(0f, 1f)
    }

    /** The page (0-based) under a handle at [progress] (0 to 1): the whole track covers the pages evenly, the ends are the first and the last page. */
    fun pageAt(progress: Float, pageCount: Int): Int {
        if (pageCount <= 1) return 0
        return Math.round(progress.coerceIn(0f, 1f) * (pageCount - 1)).coerceIn(0, pageCount - 1)
    }
}

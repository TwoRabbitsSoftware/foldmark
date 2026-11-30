// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * A least-recently-used store with a byte budget. Least recently used entries are evicted first, but never one the caller
 * lists in `keep` (the tiles on screen). **One lock guards every call**: a read (`get`) changes the order of an access-ordered map, so a draw reading
 * while a tile is stored from another thread (a coroutine that was resumed off the main thread, as the Compose test environment does) must not run together.
 */
class BudgetedLru<K : Any, V : Any>(
    maxBytes: Long,
    private val sizeOf: (V) -> Long,
    private val onEvict: (K, V) -> Unit = { _, _ -> },
) {
    private val map = LinkedHashMap<K, V>(64, 0.75f, true)

    @get:Synchronized
    var maxBytes: Long = maxBytes
        @Synchronized set(value) {
            require(value > 0) { "budget must be positive" }
            field = value
        }

    @get:Synchronized
    var bytes: Long = 0
        private set

    /** How many times the store was over budget after trimming because everything left was in `keep`. */
    @get:Synchronized
    var overBudgetCount: Int = 0
        private set

    val size: Int @Synchronized get() = map.size

    init {
        require(maxBytes > 0) { "budget must be positive" }
    }

    @Synchronized
    operator fun get(key: K): V? = map[key]

    @Synchronized
    operator fun contains(key: K): Boolean = map.containsKey(key)

    /** Stores [value] under [key], then trims to the budget without evicting anything in [keep]. */
    @Synchronized
    fun put(key: K, value: V, keep: Set<K> = emptySet()) {
        map.put(key, value)?.let {
            bytes -= sizeOf(it)
            if (it !== value) onEvict(key, it)
        }
        bytes += sizeOf(value)
        trim(keep)
    }

    @Synchronized
    fun trim(keep: Set<K> = emptySet()) {
        if (bytes <= maxBytes) return
        val iterator = map.entries.iterator()
        while (bytes > maxBytes && iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key in keep) continue
            iterator.remove()
            bytes -= sizeOf(entry.value)
            onEvict(entry.key, entry.value)
        }
        if (bytes > maxBytes) overBudgetCount++
    }

    /** How many keys match [predicate]. */
    @Synchronized
    fun countKeys(predicate: (K) -> Boolean): Int = map.keys.count(predicate)

    /** True if some key matches [predicate]. */
    @Synchronized
    fun anyKey(predicate: (K) -> Boolean): Boolean = map.keys.any(predicate)

    /** The value of the key that matches [predicate] and has the highest [rank], or null when none matches. */
    @Synchronized
    fun bestMatch(predicate: (K) -> Boolean, rank: (K) -> Int): V? {
        var bestKey: K? = null
        for (key in map.keys) if (predicate(key) && (bestKey == null || rank(key) > rank(bestKey))) bestKey = key
        return bestKey?.let { map[it] }
    }

    /** Removes every entry whose key matches [predicate], without calling [onEvict] more than once each. */
    @Synchronized
    fun removeWhere(predicate: (K) -> Boolean) {
        val iterator = map.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (!predicate(entry.key)) continue
            iterator.remove()
            bytes -= sizeOf(entry.value)
            onEvict(entry.key, entry.value)
        }
    }

    @Synchronized
    fun clear() {
        for ((key, value) in map) onEvict(key, value)
        map.clear()
        bytes = 0
    }
}

/**
 * Identifies one tile in the cache. [revision] is the document revision the tile was drawn for (see `DocumentSession.revision`): a tile of another
 * revision is never drawn, so a second document or a saved version never shows the first one's pictures. [level] is the page width in pixels the
 * tile was drawn for; [PREVIEW] marks the small whole-page preview. [pageRevision] is how many times **this page** changed since the document was opened (`DocumentSession.pageRevisions`): an edit of
 * one page makes that page's tiles new keys and leaves the other pages' alone.
 */
data class TileKey(val revision: Int, val page: Int, val level: Int, val column: Int, val row: Int, val pageRevision: Int = 0) {
    /** True when [other] is the same place of the same page at the same zoom and document revision, whatever the page's revision. */
    fun sameCellAs(other: TileKey): Boolean = revision == other.revision && page == other.page && level == other.level && column == other.column && row == other.row

    companion object {
        const val PREVIEW = -1
    }
}

/**
 * The picture cache: rendered tiles as bitmaps (technical-approach section 4).
 *
 * Budget: 4 screens of ARGB_8888, capped at 128 MB ([budgetBytes]). It is dropped on `TRIM_MEMORY_UI_HIDDEN` ([trimMemory]).
 *
 * **The budget is soft.** An evicted bitmap is recycled a few seconds after it leaves the cache ([RETIRE_DELAY_MILLIS]), so for a moment the real memory can be higher
 * than the bytes counted here (the tiles that were just evicted). Do not use it as a hard cap.
 * Safe to use from any thread (see [BudgetedLru]); it is used from the main thread.
 */
class PictureCache(maxBytes: Long) {
    private val store = BudgetedLru<TileKey, Bitmap>(maxBytes, { it.allocationByteCount.toLong() }, onEvict = { _, bitmap -> retire(bitmap) })
    private val retireHandler = Handler(Looper.getMainLooper())

    /**
     * A tile that left the cache gives its pixels back **a few seconds later** ([RETIRE_DELAY_MILLIS]), not at once: a frame that is still being drawn can hold the bitmap
     * for a moment (recycling it then crashes with "recycled bitmap"), and by the time the delay is over every page that showed it has been drawn again without it (a change
     * of the cache redraws the pages). Without this the pixels of evicted tiles wait for the garbage collector, and under a fast scroll over a big file they were most
     * of the app's memory (WO-9: 358 MB of native memory with a picture cache of 35 MB).
     */
    private fun retire(bitmap: Bitmap) {
        retireHandler.postDelayed({ if (!bitmap.isRecycled) bitmap.recycle() }, RETIRE_DELAY_MILLIS)
    }
    private var onScreen: Set<TileKey> = emptySet()

    /** Changes when the content changes; composables read it to redraw. */
    var version by mutableIntStateOf(0)
        private set

    /** Counts how often the whole cache was dropped (`trimMemory`). Pages that drew their tiles start again when it changes. */
    var generation by mutableIntStateOf(0)
        private set

    /** Time of the first tile ever stored, in `SystemClock.elapsedRealtimeNanos()`; 0 if none yet. For the first-page time. */
    var firstTileAtNanos: Long = 0
        private set

    val bytes: Long get() = store.bytes
    val tileCount: Int get() = store.size
    val maxBytes: Long get() = store.maxBytes
    val overBudgetCount: Int get() = store.overBudgetCount

    fun contains(key: TileKey): Boolean = key in store

    /**
     * The picture of [key], or null. **Use it only inside one draw; never keep it** (not in a `remember`, not for a share or a print, not as a "last good picture" while
     * zooming): an evicted tile's bitmap is recycled [RETIRE_DELAY_MILLIS] after it leaves the cache, and a bitmap that was kept would then crash the next frame that draws it.
     */
    fun get(key: TileKey): ImageBitmap? = store[key]?.asImageBitmap()

    /**
     * The picture of [key], or, while the page's new picture is not drawn yet, **the newest older picture of the same cell** (the page before its last edit): the page keeps showing what it showed
     * instead of falling back to its small preview (which is what made a page flash blurry after every stroke). Same rule as [get]: use it only inside one draw.
     */
    fun getOrStale(key: TileKey): ImageBitmap? =
        (store[key] ?: store.bestMatch({ it.sameCellAs(key) && it.pageRevision < key.pageRevision }, { it.pageRevision }))?.asImageBitmap()

    /** Drops every picture of [page] older than [pageRevision]: the page's visible cells all have their new pictures, so what is left of the old ones (cells scrolled out of view) must not be shown later. */
    fun dropOlderThan(page: Int, pageRevision: Int) {
        if (pageRevision > 0) store.removeWhere { it.page == page && it.pageRevision < pageRevision }
    }

    /** Drops the pictures of the same cell that are older than [key]'s: its own picture has arrived. */
    fun dropSuperseded(key: TileKey) {
        store.removeWhere { it.sameCellAs(key) && it.pageRevision < key.pageRevision }
    }

    /** How many tiles (and previews) of [page] the cache holds now: a test's view of what an edit of another page left alone. */
    fun tilesOf(page: Int): Int = store.countKeys { it.page == page }

    /** How many pictures of [page] are older than [pageRevision] (the page before its last edit): a test's view of whether the old ones went when the new ones came. */
    fun tilesOlderThan(page: Int, pageRevision: Int): Int = store.countKeys { it.page == page && it.pageRevision < pageRevision }

    /** True if a tile drawn for a page [level] pixels wide (a zoom) is in the cache: the pages are sharp at that zoom. */
    fun containsLevel(level: Int): Boolean = store.anyKey { it.level == level }

    fun put(key: TileKey, bitmap: Bitmap) {
        if (firstTileAtNanos == 0L) firstTileAtNanos = android.os.SystemClock.elapsedRealtimeNanos()
        store.put(key, bitmap, onScreen)
        version++
    }

    /** Drops every tile that was drawn for another revision than [revision]. Called when the document's revision changes. */
    fun keepOnlyRevision(revision: Int) {
        store.removeWhere { it.revision != revision }
        version++
    }

    /** Tells the cache which tiles are on screen now; they are not evicted. */
    fun setOnScreen(keys: Set<TileKey>) {
        onScreen = keys
    }

    /** Raises or lowers the budget, for example after the window grew. */
    fun setBudget(maxBytes: Long) {
        store.maxBytes = maxBytes
        store.trim(onScreen)
    }

    /** Called on `TRIM_MEMORY_UI_HIDDEN` and when the app is told memory is short. */
    fun trimMemory() {
        store.clear()
        generation++
        version++
    }

    companion object {
        /** How long an evicted tile's pixels are kept before they are given back (see [retire]). */
        const val RETIRE_DELAY_MILLIS = 3_000L
        const val MAX_BYTES = 128L * 1024 * 1024
        private const val SCREENS = 4
        private const val BYTES_PER_PIXEL = 4L

        /** Four screens of ARGB_8888, never more than 128 MB. */
        fun budgetBytes(screenWidthPx: Int, screenHeightPx: Int): Long =
            minOf(SCREENS * screenWidthPx.toLong() * screenHeightPx.toLong() * BYTES_PER_PIXEL, MAX_BYTES).coerceAtLeast(1L)
    }
}

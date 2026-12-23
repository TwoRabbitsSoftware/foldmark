// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.AuthorName
import com.tworabbitssoftware.foldmark.core.model.ColourMode
import com.tworabbitssoftware.foldmark.core.model.ColourTheme
import com.tworabbitssoftware.foldmark.core.model.DefaultZoom
import com.tworabbitssoftware.foldmark.core.model.PageColors
import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.SigningPrefs
import com.tworabbitssoftware.foldmark.core.model.StylusPrefs
import com.tworabbitssoftware.foldmark.core.model.TextSize
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.data.files.KeyValueFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException

/** The most entries the recent list keeps (F-03, ESTIMATE). Far below Android's limit on remembered file grants (technical-approach, F-03). */
const val MAX_RECENT = 50

/**
 * Home's recent list (F-03), kept in one small file that is replaced whole, so a kill leaves the old list or the new one.
 *
 * **The rules that keep a pending save and unsaved changes safe (INV-1, technical-approach section 5, audit table) live here and nowhere else:**
 * - **The 50-entry limit:** the 51st file drops the oldest entry that is **clean**, and releases its grant. An entry with unsaved changes or a pending save never
 *   drops off, whatever its age (so the list may hold more than [limit] while many are unfinished).
 * - **Remove from list (SH-11):** a clean entry and its grant go; an unsaved one asks first and then takes the draft with it; **a pending one is not offered**.
 * - **"Remember recent files" off:** [visible] shows only the unfinished entries ("Unfinished work"), and [purgeOrdinary] drops the others. The unfinished
 *   entries keep their grants.
 *
 * Whether a file is clean, unsaved or pending is never decided here: [work] is asked every time, at the moment of the action.
 */
class RecentStore(
    private val file: File,
    private val grants: GrantKeeper,
    private val work: WorkProbe,
    private val drafts: DraftKeeper,
    private val clock: () -> Long = System::currentTimeMillis,
    val limit: Int = MAX_RECENT,
) {
    private val lock = Any()
    private val list = ArrayList<RecentEntry>() // newest first

    init {
        list.addAll(load())
    }

    /** Every entry, newest first. */
    fun entries(): List<RecentEntry> = synchronized(lock) { list.toList() }

    fun entry(id: DocumentId): RecentEntry? = synchronized(lock) { list.firstOrNull { it.id == id } }

    /**
     * What Home shows: every entry, or - with "Remember recent files" off - only the unfinished ones, which Home puts under "Unfinished work" (F-03, MIN-4).
     */
    fun visible(remember: Boolean): List<RecentEntry> = synchronized(lock) {
        if (remember) list.toList() else list.filter { work.stateOf(it.id).isUnfinished }
    }

    /**
     * A file was opened (or asked for): it moves to the top with the time of now. Then the limit is enforced: the oldest clean entry drops off, with its grant.
     * @throws IOException when the list cannot be written; the list in memory is then as it was.
     */
    @Throws(IOException::class)
    fun record(entry: RecentEntry) = synchronized(lock) {
        val before = list.toList()
        list.removeAll { it.id == entry.id }
        list.add(0, entry.copy(lastOpenedMillis = clock()))
        val dropped = enforceLimit(keep = entry.id)
        try {
            persist()
        } catch (e: IOException) {
            list.clear()
            list.addAll(before)
            throw e
        }
        dropped.forEach { grants.release(it.address) }
    }

    /**
     * Puts an entry back that fell out of the list (INV-1: an unfinished document the list lost). Unlike [record] it keeps the entry's own time and puts it
     * where that time belongs in "newest first" (before the first entry that is older; at the end when none is), so it does not jump to the top as "just now".
     * No limit is enforced and nothing is dropped: the entry is unfinished work. An entry with that id already in the list is left as it is.
     * @throws IOException when the list cannot be written; the list in memory is then as it was.
     */
    @Throws(IOException::class)
    fun addBack(entry: RecentEntry) = synchronized(lock) {
        if (list.any { it.id == entry.id }) return@synchronized
        val before = list.toList()
        val at = list.indexOfFirst { it.lastOpenedMillis < entry.lastOpenedMillis }
        list.add(if (at < 0) list.size else at, entry)
        try {
            persist()
        } catch (e: IOException) {
            list.clear()
            list.addAll(before)
            throw e
        }
    }

    /** Changes an entry in place (its progress, a marker, its address) without moving it. False when there is no such entry. */
    @Throws(IOException::class)
    fun update(id: DocumentId, change: (RecentEntry) -> RecentEntry): Boolean = synchronized(lock) {
        val at = list.indexOfFirst { it.id == id }
        if (at < 0) return false
        val before = list.toList()
        list[at] = change(list[at]).copy(id = id)
        try {
            persist()
        } catch (e: IOException) {
            list.clear()
            list.addAll(before)
            throw e
        }
        true
    }

    /**
     * SH-11 "Remove from list". Looks at the file's state **now**:
     * - pending: [RemoveResult.NotOffered], nothing changes;
     * - unsaved: [RemoveResult.NeedsConfirmation] until [confirmed], then the draft goes (if it cannot, [RemoveResult.Failed] and the entry stays) and then the entry;
     * - clean: the entry and its grant go.
     * It never deletes the user's file.
     */
    @Throws(IOException::class)
    fun remove(id: DocumentId, confirmed: Boolean = false): RemoveResult = synchronized(lock) {
        val entry = list.firstOrNull { it.id == id } ?: return RemoveResult.Unknown
        when (work.stateOf(id)) {
            WorkState.Pending -> return RemoveResult.NotOffered
            WorkState.Unsaved -> {
                if (!confirmed) return RemoveResult.NeedsConfirmation
                if (!drafts.discardDraft(id)) return RemoveResult.Failed
            }
            WorkState.Clean -> Unit
        }
        val before = list.toList()
        list.removeAll { it.id == id }
        try {
            persist()
        } catch (e: IOException) {
            list.clear()
            list.addAll(before)
            throw e
        }
        grants.release(entry.address)
        RemoveResult.Removed
    }

    /**
     * "Remember recent files" is off: the ordinary (clean) entries go, with their grants. The unfinished ones stay with theirs. Returns how many went.
     */
    @Throws(IOException::class)
    fun purgeOrdinary(): Int = clearRecent().removed.size

    /**
     * What "Clear recent files" (S-06) would do now, for its confirmation: how many entries go and how many stay because they have unsaved changes or a pending save (INV-1). Nothing changes.
     * It looks at every file's state at this moment; [clearRecent] looks again when it runs.
     */
    fun clearPreview(): ClearRecentResult = synchronized(lock) {
        val gone = list.filter { work.stateOf(it.id) == WorkState.Clean }
        ClearRecentResult(gone, list.size - gone.size)
    }

    /**
     * "Clear recent files" (S-06, F-03): the ordinary (clean) entries go, with their grants. **An entry with unsaved changes or a pending save stays, with its grant** (Finish saving and Restore need access),
     * whatever the confirmation said: every file's state is read again here, at the moment of the action. The list is written before any grant is released, so a failed write changes nothing.
     * @throws IOException when the list cannot be written; the list in memory is then as it was and no grant was released.
     */
    @Throws(IOException::class)
    fun clearRecent(): ClearRecentResult = synchronized(lock) {
        val gone = list.filter { work.stateOf(it.id) == WorkState.Clean }
        if (gone.isEmpty()) return@synchronized ClearRecentResult(emptyList(), list.size)
        val before = list.toList()
        list.removeAll(gone.toSet())
        try {
            persist()
        } catch (e: IOException) {
            list.clear()
            list.addAll(before)
            throw e
        }
        gone.forEach { grants.release(it.address) }
        ClearRecentResult(gone, list.size)
    }

    /** Drops the oldest clean entries beyond [limit]; returns what was dropped (the caller releases the grants after the list is written). */
    private fun enforceLimit(keep: DocumentId): List<RecentEntry> {
        val dropped = ArrayList<RecentEntry>()
        while (list.size > limit) {
            val victim = list.lastOrNull { it.id != keep && work.stateOf(it.id) == WorkState.Clean } ?: break
            list.remove(victim)
            dropped += victim
        }
        return dropped
    }

    // ---------------------------------------------------------------- the file

    @Throws(IOException::class)
    private fun persist() {
        val values = LinkedHashMap<String, String?>()
        values["count"] = list.size.toString()
        list.forEachIndexed { i, e ->
            values["$i.id"] = e.id.value
            values["$i.address"] = e.address
            values["$i.name"] = e.name
            values["$i.source"] = e.source
            values["$i.opened"] = e.lastOpenedMillis.toString()
            values["$i.page"] = e.page.toString()
            values["$i.pages"] = e.pageCount.toString()
            values["$i.failed"] = e.openFailed.toString()
            values["$i.protected"] = e.passwordProtected.toString()
            values["$i.arrival"] = e.arrival.toString()
            values["$i.format"] = e.format.name
        }
        KeyValueFile.write(file, values, format = FORMAT)
    }

    private fun load(): List<RecentEntry> {
        val kv = KeyValueFile.read(file) ?: return emptyList()
        val marker = KeyValueFile.markerOf(kv)
        if (!marker.complete || marker.format != FORMAT.toString()) return emptyList()
        val count = kv["count"]?.toIntOrNull() ?: return emptyList()
        val out = ArrayList<RecentEntry>()
        for (i in 0 until count) {
            val id = kv["$i.id"] ?: continue
            val address = kv["$i.address"] ?: continue
            out += RecentEntry(
                id = DocumentId(id),
                address = address,
                name = kv["$i.name"] ?: address.substringAfterLast('/'),
                source = kv["$i.source"],
                lastOpenedMillis = kv["$i.opened"]?.toLongOrNull() ?: 0L,
                page = kv["$i.page"]?.toIntOrNull() ?: -1,
                pageCount = kv["$i.pages"]?.toIntOrNull() ?: 0,
                openFailed = kv["$i.failed"] == "true",
                passwordProtected = kv["$i.protected"] == "true",
                arrival = kv["$i.arrival"] == "true",
                format = kv["$i.format"]?.let { n -> DocumentFormat.entries.firstOrNull { it.name == n } } ?: DocumentFormat.Pdf, // a name this version does not know reads as a PDF: no badge
            )
        }
        return out
    }

    private companion object {
        const val FORMAT = 1
    }
}

/** What [RecentStore.clearRecent] (or its preview) did or would do: the entries that went, and how many stayed (unsaved changes or a pending save). */
data class ClearRecentResult(val removed: List<RecentEntry>, val staying: Int)

/**
 * The app's settings (S-06, 10-settings, F-80), kept in ONE small file that is replaced whole, so a kill leaves the old settings or the new ones. WO-10 created it for "Remember recent files",
 * WO-11 added `save_automatically`, WO-13's settings screen writes every MVP setting here; tests may set them directly.
 *
 * **A file that is missing, damaged or unreadable reads as the defaults**, and a value that is not one of the known ones reads as its default too. Two settings are safe-side defaults and only an
 * explicit word turns them the other way: "Remember recent files" is **on** (the recent list is a convenience, and showing it is the safe side; only an explicit "false" turns it off) and
 * "Save automatically" is **off** (OD-03; only an explicit "true" turns it on).
 *
 * [version] changes with every write, so a screen that shows a setting (or the theme) follows a change made anywhere, also one a test made directly.
 */
class RecentPrefs(private val file: File) : StylusPrefs, SigningPrefs {
    private val versionFlow = MutableStateFlow(0L)

    private val toolStyleVersionFlow = MutableStateFlow(0L)

    /** Rises each time a tool's remembered style is written or the settings are reset (F-44): [FileToolStyles] hands it on as `styleVersion`. */
    val toolStyleVersion: StateFlow<Long> = toolStyleVersionFlow.asStateFlow()

    private val resetCountFlow = java.util.concurrent.atomic.AtomicLong()

    /** How many times "Reset all settings" has run through this object: what a style kept only in memory ([FileToolStyles]) watches, to be forgotten with the reset (the review's NIT-1). */
    internal val resets: Long get() = resetCountFlow.get()

    /** Counts the writes of this object: a screen collects it and reads the settings again when it moves. */
    val version: StateFlow<Long> = versionFlow.asStateFlow()

    private fun values(): Map<String, String> = KeyValueFile.read(file) ?: emptyMap()

    /**
     * The settings as the file last held them, **for what is read on every touch** ([drawWithStylusOnly], [toolStyleText]): read from the file the first time one of them is asked (once, so a new start sees what
     * the file says), then kept in memory. Every write and reset made through this object updates it at once, and [reloadCache] reads the file again. **A reload picks up another instance's write, and nothing
     * triggers one for it:** [version] moves only with this object's own writes (HomeData reloads when it moves), so a change made through another object is seen at the next reload, whenever that is.
     * A touch never reads or parses the file.
     *
     * **One lock:** every file write together with its assignment of the snapshot, every reload (its read together with its assignment) and the first read all run under `synchronized(this)`, so an older
     * text can never be stored over a newer one.
     */
    @Volatile private var snapshot: Map<String, String>? = null

    private fun kept(): Map<String, String> = snapshot ?: synchronized(this) { snapshot ?: values().also { snapshot = it } }

    private fun put(key: String, value: String) {
        synchronized(this) {
            val next = LinkedHashMap(values()).also { it[key] = value }
            KeyValueFile.write(file, next)
            snapshot = next
            if (key == "ask_before_links") askBeforeLinksCached = value != "false" // the file took it: the cache follows at once, before anything that reads it can see the new [version]
        }
        if (key.startsWith(TOOL_STYLE_PREFIX)) toolStyleVersionFlow.value = toolStyleVersionFlow.value + 1
        versionFlow.value = versionFlow.value + 1
    }

    /** "Remember recent files" (F-03; on by default). Off never hides a file with unsaved changes or a pending save (INV-1). */
    var remember: Boolean
        get() = values()["remember"] != "false"
        set(value) = put("remember", value.toString())

    /**
     * `save_automatically` (OD-03, F-70): the app saves a few seconds after the last change and when leaving. **Off by default**: only an explicitly written "true" turns it on,
     * and a file that is missing, damaged or unreadable reads as off.
     */
    var saveAutomatically: Boolean
        get() = values()["save_automatically"] == "true"
        set(value) = put("save_automatically", value.toString())

    /** "Remember reading position" (F-16; on by default): a document opened again starts where it was left. A restore after the app was killed uses the place note either way. */
    var rememberPosition: Boolean
        get() = values()["remember_position"] != "false"
        set(value) = put("remember_position", value.toString())

    /** "Keep screen on while reading" (F-99; **off by default**): only an explicitly written "true" turns it on; a missing or damaged file reads as off. */
    var keepScreenOn: Boolean
        get() = values()["keep_screen_on"] == "true"
        set(value) = put("keep_screen_on", value.toString())

    /** "Volume keys turn pages" (F-24, 0.9.3; **off by default**): only an explicitly written "true" turns it on; a missing or damaged file reads as off. */
    var volumeKeys: Boolean
        get() = values()["volume_keys"] == "true"
        set(value) = put("volume_keys", value.toString())

    /** "Default zoom for new documents" (F-11; fit width by default). */
    var defaultZoom: DefaultZoom
        get() = DefaultZoom.of(values()["default_zoom"])
        set(value) = put("default_zoom", value.key)

    /** "Page colours" (F-20; Normal by default): how the pages are shown, on screen only. "Reset all settings" makes it Normal (the file is emptied). */
    var pageColors: PageColors
        get() = PageColors.of(values()["page_colors"])
        set(value) = put("page_colors", value.key)

    /** "Ask before opening web links" (F-15; on by default): the link feature reads it; only an explicit "false" turns it off. */
    var askBeforeLinks: Boolean
        get() = values()["ask_before_links"] != "false"
        set(value) = put("ask_before_links", value.toString())

    @Volatile private var askBeforeLinksCached = true

    /**
     * "Ask before opening web links" **from memory, for the tap on a link** (the review's NIT-1: the tap read the file on the main thread). It is the safe side (ask) until [reloadCache] has read the file once, follows
     * every write made through this object at once, and is read from the file again by [reloadCache] (called off the main thread when [version] moves). A file that is missing, damaged or unreadable reads as "ask".
     */
    val askBeforeLinksNow: Boolean get() = askBeforeLinksCached

    /**
     * Reads the settings that [askBeforeLinksNow], [drawWithStylusOnly] and [toolStyleText] keep from the file. Reads the file: not for the main thread. This is how another instance's write is picked up;
     * nothing triggers it for such a write (see [snapshot]). The read and the assignment are one step under the lock, so it cannot store an older text over a newer write.
     */
    fun reloadCache() {
        synchronized(this) {
            val fresh = values()
            snapshot = fresh
            askBeforeLinksCached = fresh["ask_before_links"] != "false"
        }
        reloadCount.incrementAndGet()
    }

    private val reloadCount = java.util.concurrent.atomic.AtomicLong()

    /** How many times [reloadCache] has run: a test seam, so that a test can wait for the background read that follows a write before it changes the file behind the store's back. */
    val cacheReloads: Long get() = reloadCount.get()

    /**
     * **The text size of a flowing file** (F-98, SH-04's Text size row), in percent: one of [TextSize.STEPS], **one setting for the whole app, kept after a restart**; 100 (follows the phone's font size) when it was never set.
     * A value that is not one of the steps (a damaged or edited file) reads as 100. "Reset all settings" puts it back to 100.
     */
    var textSizePercent: Int
        get() = TextSize.valid(kept()["text_size_percent"]?.toIntOrNull())
        set(value) = put("text_size_percent", TextSize.valid(value).toString())

    /** "Light or dark" (F-80; follows the system by default). */
    var colourMode: ColourMode
        get() = ColourMode.of(values()["colour_mode"])
        set(value) = put("colour_mode", value.key)

    /** "Colour theme" (F-80; Ink by default). Whether [ColourTheme.Wallpaper] can be used is decided where it is drawn (the Android version, the contrast check). */
    var colourTheme: ColourTheme
        get() = ColourTheme.of(values()["colour_theme"])
        set(value) = put("colour_theme", value.key)

    /**
     * "Author name for annotations" (F-43, 10 Settings; **blank by default**): a mark Foldmark makes carries this name as its author, and **no author at all while it is blank**; it is never taken from an
     * account (09 Privacy). Kept as [AuthorName.clean] makes it (one line, at most 100 characters); "Reset all settings" makes it blank again.
     */
    var authorName: String
        get() = AuthorName.clean(values()["author_name"])
        set(value) = put("author_name", AuthorName.clean(value))

    /** D-16 "About drawn signatures" has been shown (F-51, F-55): off at first; only an explicit "true" turns it on; "Reset all settings" turns it off again, so the note comes back once. */
    override var drawnSignatureNoteSeen: Boolean
        get() = values()["drawn_signature_note_seen"] == "true"
        set(value) = put("drawn_signature_note_seen", value.toString())

    /**
     * "Draw with stylus only" (F-84, S-06; **off by default**): when on, only a stylus draws and a finger scrolls and zooms. WO-19 stores it, WO-20 reads it. Only an explicitly written "true" turns it
     * on: a file that is missing, damaged or unreadable reads as off.
     */
    override var drawWithStylusOnly: Boolean
        get() = kept()["draw_with_stylus_only"] == "true"
        set(value) = put("draw_with_stylus_only", value.toString())

    /** The text kept for [tool]'s style (F-44), or null when the person never chose one. [FileToolStyles] reads and writes it; the text is `<AARRGGBB hex> <thickness in points> <opacity>`. */
    fun toolStyleText(tool: ToolKind): String? = kept()[TOOL_STYLE_PREFIX + tool.name]

    /** Keeps [text] as [tool]'s style (or forgets it for null), in one replace of the file. @throws IOException when the file cannot be written; nothing changed then. */
    @Throws(IOException::class)
    fun putToolStyleText(tool: ToolKind, text: String?, tellReaders: Boolean = true, unlessResetSince: Long? = null): Boolean {
        synchronized(this) {
            // a write that started before a "Reset all settings" must not land after it: checked here, under the lock the reset takes
            if (unlessResetSince != null && resetCountFlow.get() != unlessResetSince) return false
            val next = LinkedHashMap<String, String>(values()).also { if (text == null) it.remove(TOOL_STYLE_PREFIX + tool.name) else it[TOOL_STYLE_PREFIX + tool.name] = text }
            KeyValueFile.write(file, next)
            snapshot = next
        }
        if (tellReaders) noteToolStyleChangedInMemory()
        return true
    }

    /** A tool's style could not be written and is kept in memory ([FileToolStyles]): readers are told as for a write. */
    internal fun noteToolStyleChangedInMemory() {
        toolStyleVersionFlow.value = toolStyleVersionFlow.value + 1
        versionFlow.value = versionFlow.value + 1
    }

    /**
     * "Reset all settings" (F-80): every setting goes back to its default, in one replace of the file. It touches nothing else: recent files, drafts and signatures are other files.
     * @throws IOException when the file cannot be written; the settings are then as they were.
     */
    @Throws(IOException::class)
    fun resetAll() {
        synchronized(this) {
            KeyValueFile.write(file, emptyMap<String, String?>())
            snapshot = emptyMap()
            resetCountFlow.incrementAndGet()
            askBeforeLinksCached = true
        }
        toolStyleVersionFlow.value = toolStyleVersionFlow.value + 1 // F-44: "Reset all settings" resets the tools' styles too (10-settings), also one kept only in memory after a failed write ([FileToolStyles])
        versionFlow.value = versionFlow.value + 1
    }

    private companion object {
        const val TOOL_STYLE_PREFIX = "tool_style_"
    }
}

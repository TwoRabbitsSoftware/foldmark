// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.forms

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tworabbitssoftware.foldmark.core.model.FieldOption
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormFieldKind
import com.tworabbitssoftware.foldmark.core.model.FormFields
import com.tworabbitssoftware.foldmark.core.model.FormInfo
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.XfaKind
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import java.io.IOException

/** What the controller needs of the document: the session in the app, a fake in a test. */
interface FormsPort {
    /** How many pages the document has now (0 while it is not open). */
    val pageCount: Int

    /** No editing at all (the file is read-only for any reason). */
    val readOnly: Boolean

    /** Earlier unsaved changes are held back on this file (04): a tap on a field says so, in 04's words, and fills nothing. */
    val heldBack: Boolean get() = false

    /**
     * Whether the author allows filling in the form (F-04, F-50, cycle 70): the file allows annotating **or** filling forms. Throws when the file could not be asked (an engine error, a restart at that moment): the
     * controller then keeps the fields unavailable, shows no reason, and asks again on the next tap.
     */
    suspend fun fillAllowed(): Boolean = true

    /** Whether the one-time notice of [notice] was shown for this document before (the Adobe one and the scripts one; the pure XFA one is never remembered). */
    suspend fun noticeShown(notice: FormNotice): Boolean = false

    /** Remembers that the notice was shown for this document. May throw [IOException]: the notice then comes again at the next open. */
    suspend fun markNoticeShown(notice: FormNotice) {}

    /**
     * **The document as it is now, one number that changes whenever the session holds another document or another state of it** (an open again with the held changes put in: Restore, Restore as a copy; a discard):
     * it is emitted only while the document is open, so its fields can be read at once. A new number means every field may hold another value (K29). Never changes for an entry, an undo or a redo (the page revisions say those).
     */
    val documents: Flow<Int> get() = emptyFlow()

    suspend fun info(): FormInfo

    suspend fun fields(page: Int): List<FormField>

    /** Makes the entry: a journal edit like any other. Throws [IOException] when the engine refuses it (nothing is changed then). */
    suspend fun set(page: Int, id: FormFieldId, value: String, alsoOn: List<Int> = emptyList())
}

/** The port of a [DocumentSession]. */
class SessionFormsPort(
    private val session: DocumentSession,
    private val shown: suspend (FormNotice) -> Boolean = { false },
    private val remember: suspend (FormNotice) -> Unit = {},
) : FormsPort {
    override val pageCount: Int
        get() = when (val s = session.state.value) {
            is SessionState.Open -> s.pageCount
            is SessionState.Reloading -> s.pageCount
            else -> 0
        }
    override val readOnly: Boolean get() = session.readOnly.value
    override val heldBack: Boolean get() = session.readOnlyReason.value == com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason.HeldBack
    override suspend fun fillAllowed(): Boolean = session.fillFormsAllowed()
    override suspend fun noticeShown(notice: FormNotice): Boolean = shown(notice)
    override suspend fun markNoticeShown(notice: FormNotice) = remember(notice)

    override suspend fun info(): FormInfo = session.formInfo()

    override val documents: Flow<Int>
        get() = combine(session.state, session.revision) { state, revision -> if (state is SessionState.Open) revision else null }.filterNotNull().distinctUntilChanged()

    override suspend fun fields(page: Int): List<FormField> = session.formFields(page)

    override suspend fun set(page: Int, id: FormFieldId, value: String, alsoOn: List<Int>) {
        session.setField(page, id, value, alsoOn)
    }
}

/** A short message the person is shown (F-50). */
sealed interface FormMessage {
    /** "This field is full: it holds up to N characters." */
    data class Full(val maxLength: Int) : FormMessage

    /** "This field can't be changed." */
    data object ReadOnly : FormMessage

    /** The engine refused the entry; nothing was changed. */
    data object NotSaved : FormMessage

    /** Earlier unsaved changes are held back on this file: 04's words, "Earlier unsaved changes can't be shown on this file". */
    data object HeldBack : FormMessage
}

/** Which notice about the kind of form the strip shows (one at a time, F-50). */
enum class FormNotice { XfaPure, XfaHybrid, ScriptsNotRun }

/**
 * The forms of the open document (F-50, WO-21), kept in the app so a fold or a rotation loses nothing: the fields of every page, the field being filled in, the text typed so far, the notices
 * that were closed. It makes every entry through the session (a journal edit: it undoes, redoes and replays) and never runs a script.
 *
 * Main thread only (its state is Compose state). Its functions suspend; the screen calls them from its own scope.
 */
class FormsController(private val port: FormsPort) {
    private val pages = mutableStateMapOf<Int, List<FormField>>()

    /** What the document says about its forms; null until it has been asked. */
    var info: FormInfo? by mutableStateOf(null)
        private set

    /** The fields of the document are loaded (or there are none to load). */
    var loaded: Boolean by mutableStateOf(false)
        private set

    /** The field being filled in, or null. */
    var active: FormFieldId? by mutableStateOf(null)
        private set

    /** The text editor is open on the active text field. */
    var editing: Boolean by mutableStateOf(false)
        private set

    /** The text typed so far in the editor (kept here, so a turn of the phone keeps it). */
    var draft: String by mutableStateOf("")
        private set

    /** SH-10 is open on the active drop-down, list or radio group. */
    var sheetOpen: Boolean by mutableStateOf(false)
        private set

    /** S-02's "Show fields": the frames of all the fields are drawn. */
    var fieldsShown: Boolean by mutableStateOf(false)

    var message: FormMessage? by mutableStateOf(null)
        private set

    private var pureNoticeClosed by mutableStateOf(false)
    private var hybridNoticeClosed by mutableStateOf(false)
    private var scriptsNoticeClosed by mutableStateOf(false)

    /**
     * What the author allows (F-04, cycle 70): **null until the file has said** (and while an answer failed): the fields are then unavailable and no reason is shown; true: filling is allowed; false: the file said no, and a tap
     * on a field shows D-12 ([restricted]). A tap asks again while it is not true.
     */
    var fillAllowed: Boolean? by mutableStateOf(null)
        private set

    /** D-12 is showing: the author does not allow filling in this form. */
    var restricted: Boolean by mutableStateOf(false)
        private set

    /**
     * Called when a tap lands on a field, before it is dealt with (set by the screen): **a text selection that is showing closes** (SH-07 "tap elsewhere", F-50 cycle 70: the tap closes the selection and makes the field active),
     * whether the field then opens, shows D-12 or says nothing.
     */
    var onFieldTapped: () -> Unit = {}

    /** Brings the rectangle of a page into the part of the page area that is free (the viewer's; set by the screen). A no-op until set. */
    var reveal: suspend (page: Int, rect: PageRect) -> Unit = { _, _ -> }

    // ---------------------------------------------------------------- what is known

    fun fieldsOf(page: Int): List<FormField> = pages[page] ?: emptyList()

    /** The page of the box the person is at, for a field with boxes on more than one (K23). */
    private var activePage by mutableStateOf(0)

    /** What every page lists, page by page. */
    private val entries: List<FormField> get() = pages.keys.sorted().flatMap { pages.getValue(it) }

    /** Every field a person can fill, in the document's order (page by page), each once; the read-only ones are not in it. */
    val order: List<FormField> get() = FormNavigation.order(entries)

    /** The active field as the page of the box the person is at lists it (that page's boxes), with the field's value. */
    val activeField: FormField?
        get() {
            val id = active ?: return null
            val boxes = entries.filter { it.id == id }
            val here = boxes.firstOrNull { it.page == activePage } ?: boxes.firstOrNull() ?: return null
            return FormNavigation.withValue(here, boxes)
        }

    /** The document has a form this app can fill. */
    val fillable: Boolean get() = info?.let { it.hasAcroForm && it.xfa != XfaKind.Pure } == true

    val total: Int get() = order.size

    val filled: Int get() = FormNavigation.filledCount(entries)

    /** The notice to show now, if any; one at a time, the one about XFA first. [held]: another notice of the viewer is showing, and this one waits. */
    fun noticeNow(held: Boolean): FormNotice? {
        val i = info ?: return null
        if (held) return null
        return when {
            i.xfa == XfaKind.Pure && !pureNoticeClosed -> FormNotice.XfaPure
            i.xfa == XfaKind.Hybrid && !hybridNoticeClosed -> FormNotice.XfaHybrid
            i.hasAcroForm && i.xfa != XfaKind.Pure && i.hasScripts && !scriptsNoticeClosed -> FormNotice.ScriptsNotRun
            else -> null
        }
    }

    /**
     * OK on a notice. **The Adobe and the scripts notices are remembered for this document** (they do not come back when the file is opened again, also after a restart, F-50 cycle 70); **the pure XFA notice is
     * not**: it is the only explanation of a form that cannot be filled, so it shows at every open.
     */
    suspend fun closeNotice(notice: FormNotice) {
        when (notice) {
            FormNotice.XfaPure -> pureNoticeClosed = true
            FormNotice.XfaHybrid -> hybridNoticeClosed = true
            FormNotice.ScriptsNotRun -> scriptsNoticeClosed = true
        }
        if (notice == FormNotice.XfaPure) return
        try {
            port.markNoticeShown(notice)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // the record could not be written: the notice comes again at the next open, the safe side of a courtesy
        }
    }

    /** The hint ("This document has a form · 2 of 6 filled") shows when the document has a form to fill and the fields are known. */
    val hintShown: Boolean get() = fillable && loaded && total > 0

    /** Where the active field stands in the bar's order, for the bar: label, position from 1 and count; null when there is none. */
    fun barState(): FormBarState? {
        val field = activeField ?: return null
        val list = order
        val at = FormNavigation.indexOf(list, field.id) ?: return null
        return FormBarState(field.label, at + 1, list.size)
    }

    // ---------------------------------------------------------------- loading

    /** Asks the document what its forms are and reads the fields of every page (up to [MAX_PAGES]; a form is a few pages). Scripts are never run. */
    suspend fun load() {
        try {
            val i = port.info()
            hybridNoticeClosed = remembered(FormNotice.XfaHybrid)
            scriptsNoticeClosed = remembered(FormNotice.ScriptsNotRun)
            info = i
            if (i.hasAcroForm && i.xfa != XfaKind.Pure) {
                for (page in 0 until minOf(port.pageCount, MAX_PAGES)) refreshPage(page)
            }
            if (i.hasAcroForm && i.xfa != XfaKind.Pure) askFillAllowed()
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            info = FormInfo.NONE
        } catch (_: IllegalStateException) {
            info = FormInfo.NONE
        } finally {
            loaded = true
        }
    }

    private suspend fun remembered(notice: FormNotice): Boolean = try {
        port.noticeShown(notice)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false // never shown: the notice comes (the safe side)
    }

    /**
     * Asks the file what its author allows (F-04). **A failed answer counts as no** (cycles 66 to 69): [fillAllowed] stays null, the fields stay unavailable with no reason shown, and the next tap asks again.
     */
    private suspend fun askFillAllowed() {
        fillAllowed = try {
            port.fillAllowed()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Reads the fields of [page] again (after an entry, an undo, a redo, a reload). */
    suspend fun refreshPage(page: Int) {
        try {
            val list = port.fields(page)
            if (list.isEmpty()) pages.remove(page) else pages[page] = list
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            // the page keeps what it had; the next refresh tries again
        } catch (_: IllegalStateException) {
        }
    }

    /** The pages that show one of these fields. */
    private fun pagesWith(ids: Set<FormFieldId>): List<Int> = pages.keys.filter { page -> fieldsOf(page).any { it.id in ids } }.sorted()

    /**
     * Follows the session's page revisions: a page that was drawn again (an entry, **an undo or a redo of one**, a reload after the engine died) has its fields read again, so the frames, the counts and the bar
     * say what the file holds. A field of it that other pages show too is read again there as well (only the page of the entry is drawn again). Runs until its scope ends.
     */
    suspend fun follow(revisions: kotlinx.coroutines.flow.Flow<Map<Int, Int>>) {
        var seen = emptyMap<Int, Int>()
        revisions.collect { now ->
            val changed = now.filter { (page, revision) -> seen[page] != revision }.keys
            seen = now
            if (loaded) for (page in pagesWith(changed.flatMap { fieldsOf(it) }.map { it.id }.toSet())) refreshPage(page)
        }
    }

    /**
     * Follows the document itself (K29): when the session opens the document again with other content (D-03's Restore puts the held changes into it, a discard takes them away) its page revisions start over and
     * [follow] sees no page change, so **everything is read again**, as at a fresh open: the bar's count, the fields the editors start from, the check boxes' states. Runs until its scope ends.
     */
    suspend fun followDocument() {
        var seen: Int? = null
        port.documents.collect { now ->
            val before = seen
            seen = now
            if (before != null && before != now) {
                endFilling()
                load()
            }
        }
    }

    /**
     * Ends the filling of a field **without making an entry**: the editor or the sheet closes (the overlay draws them from this state), and the text typed so far goes. For when the document under it was replaced
     * (a discard takes the text away, a restore puts other text in): a Done after that must not make the old text an entry again.
     */
    private fun endFilling() {
        active = null
        editing = false
        sheetOpen = false
        draft = ""
        message = null
    }

    // ---------------------------------------------------------------- touches

    /** A tap at ([x], [y]) of [page]: on a field it fills the field in; anywhere else while a field is active it ends the filling. */
    suspend fun tap(page: Int, x: Float, y: Float) {
        val hit = FormGeometry.fieldAt(fieldsOf(page), x, y)
        if (hit == null) {
            if (active != null) done()
            return
        }
        onFieldTapped()
        activate(hit.field, hit.widgetIndex, byTap = true)
    }

    /**
     * Makes [field] the active one. By a tap ([byTap]): a check box is switched, a radio button is chosen, a drop-down or list opens SH-10, a text field opens the editor. By the bar's Next or Previous: the same
     * for text and choices, but a check box or radio group only becomes the active one (the bar's own button changes a check box; a radio group opens SH-10 with its buttons).
     */
    suspend fun activate(field: FormField, widgetIndex: Int = 0, byTap: Boolean = false) {
        commit()
        // 04's held-back case has its own words; then the author's restriction: until the file has said, nothing can be filled and nothing is shown, and a tap asks again
        if (port.heldBack) {
            message = FormMessage.HeldBack
            return
        }
        if (fillAllowed != true) askFillAllowed()
        when (fillAllowed) {
            null -> return
            false -> {
                restricted = true
                return
            }
            true -> {}
        }
        if (port.readOnly || field.readOnly) {
            message = FormMessage.ReadOnly
            return
        }
        message = null
        active = field.id
        activePage = field.page
        editing = false
        sheetOpen = false
        val now = activeField ?: field // the field's value, whichever of its pages holds it
        when (field.kind) {
            FormFieldKind.Text -> {
                draft = now.value
                editing = true
            }
            FormFieldKind.CheckBox -> if (byTap) enter(field, if (now.value == FormFields.OFF) field.widgets.first().value else FormFields.OFF)
            FormFieldKind.Radio -> if (byTap) {
                val chosen = field.widgets.getOrNull(widgetIndex)?.value
                if (chosen != null && chosen != now.value) enter(field, chosen)
            } else {
                sheetOpen = true
            }
            FormFieldKind.DropDown, FormFieldKind.List -> sheetOpen = true
        }
        reveal(field.page, field.rect)
    }

    /**
     * **Fill in** (the hint, F-50 cycle 70, 08 Level 1): makes the first field not yet filled the active one (the first field when all are filled), in the bar's order, so TalkBack, Switch Access and a keyboard reach every
     * field through the form bar without a finger on the page.
     */
    suspend fun fillIn() {
        val target = FormNavigation.firstToFill(order) ?: return
        activate(target)
    }

    /** OK on D-12. */
    fun dismissRestricted() {
        restricted = false
    }

    suspend fun next() {
        val target = FormNavigation.next(order, active) ?: return
        activate(target)
    }

    suspend fun previous() {
        val target = FormNavigation.previous(order, active) ?: return
        activate(target)
    }

    /** The bar's own button for a check box that is the active field: it switches it. */
    suspend fun toggleActiveCheckBox() {
        val field = activeField ?: return
        if (field.kind != FormFieldKind.CheckBox) return
        enter(field, if (field.value == FormFields.OFF) field.widgets.first().value else FormFields.OFF)
    }

    /** Done: the entry in the editor is made, and the filling ends. */
    suspend fun done() {
        commit()
        active = null
        editing = false
        sheetOpen = false
    }

    /** Close on SH-10: the sheet goes, the field stays the active one. */
    fun closeSheet() {
        sheetOpen = false
    }

    // ---------------------------------------------------------------- entries

    /** The person typed in the editor: what fits is kept; if it was cut, the message says why (F-50: "This field is full: it holds up to 5 characters."). */
    fun typed(text: String) {
        val field = activeField ?: return
        if (!editing) return
        val fitted = FormFields.fit(text, field.maxLength, field.multiline)
        draft = fitted.text
        if (fitted.cut) message = FormMessage.Full(field.maxLength)
    }

    /** The entry of the editor is made (once, when the person finishes the field), unless it is what the field holds already. */
    suspend fun commit() {
        val field = activeField ?: return
        if (!editing) return
        if (draft != field.value) enter(field, draft)
    }

    /** A row of SH-10 was chosen: the value the field gets now. */
    suspend fun choose(value: String) {
        val field = activeField ?: return
        enter(field, value)
    }

    /** The text typed in SH-10's "Or type your own" (an editable drop-down). */
    suspend fun typedOwn(text: String) {
        val field = activeField ?: return
        enter(field, text)
        sheetOpen = false
    }

    private suspend fun enter(field: FormField, value: String) {
        // a radio button is set on the page that has it: the engine takes only the buttons of the page it is asked on
        val page = if (field.kind == FormFieldKind.Radio) entries.firstOrNull { e -> e.id == field.id && e.widgets.any { it.value == value } }?.page ?: field.page else field.page
        try {
            // the field's boxes on other pages are drawn again too: the engine redraws every box of the field (K27)
            port.set(page, field.id, value, pagesWith(setOf(field.id)).filter { it != page })
            message = null
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            message = FormMessage.NotSaved
        } catch (_: IllegalStateException) {
            message = FormMessage.NotSaved
        }
        for (shows in pagesWith(setOf(field.id))) refreshPage(shows)
        if (editing) draft = activeField?.value ?: draft
    }

    fun clearMessage() {
        message = null
    }

    /** What SH-10 shows for the active field: a radio group is listed by its buttons (their names are the on-states). */
    fun sheetField(): FormField? {
        val field = activeField ?: return null
        if (field.kind != FormFieldKind.Radio) return field
        // its buttons on every page: the bar comes to the group once
        val buttons = entries.filter { it.id == field.id }.flatMap { it.widgets }.map { it.value }.distinct()
        return field.copy(kind = FormFieldKind.DropDown, options = buttons.map { FieldOption(it, it) }, editable = false)
    }

    companion object {
        /** A form is a few pages; a document with a form on more pages than this has its first ones read. */
        const val MAX_PAGES = 300
    }
}

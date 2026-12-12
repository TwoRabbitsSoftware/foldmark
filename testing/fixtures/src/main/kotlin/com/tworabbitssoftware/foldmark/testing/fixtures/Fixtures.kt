// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.fixtures

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * The shared test PDFs (made by the generator on branch `spike/engine`, see MANIFEST.md in this module).
 * They are packaged as assets; [copyTo] puts one in a folder, because the engine reads a real file descriptor.
 */
object Fixtures {
    const val PLAIN_TEXT = "plain-text.pdf"
    const val PLAIN_TEXT_B = "plain-text-b.pdf"
    const val LINKS_OUTLINE = "links-outline.pdf"
    const val SCANNED_IMAGE = "scanned-image.pdf"
    const val PASSWORD_USER = "password-user.pdf"
    const val OWNER_RESTRICTED = "owner-restricted.pdf"
    const val COPY_RESTRICTED = "copy-restricted.pdf"
    const val ACROFORM = "acroform.pdf"
    const val ANNOTATED = "annotated.pdf"

    /** [ANNOTATED] with its marks, but the owner forbids changing annotations (F-43, cycle marks-in-reading: SH-06 in reading mode on a restricted file). */
    const val ANNOTATED_RESTRICTED = "annotated-restricted.pdf"
    const val BROKEN_XREF = "broken-xref.pdf"
    const val TRUNCATED = "truncated.pdf"
    const val CJK = "cjk.pdf"
    const val SIGNATURE_FIELD = "signature-field.pdf"
    const val JS_FORM = "js-form.pdf"

    /** WO-21 (F-50): every kind of field (text of 5 characters, multi-line, check box, two radio groups, drop-down with export values, editable drop-down, multi-select list, read-only text; page 2 holds `section.p2name`). */
    const val FORM_FIELDS = "form-fields.pdf"

    /** A multi-select list whose choices sit on the parent field, shown in two boxes (K19). */
    const val FORM_LIST_ON_PARENT = "form-list-parent.pdf"

    /** The same list with its second box on a second page (K21). */
    const val FORM_LIST_TWO_PAGES = "form-list-two-pages.pdf"

    /** The same as [FORM_LIST_ON_PARENT] in a form that asks viewers to draw all fields themselves, /NeedAppearances (K22). */
    const val FORM_LIST_NEED_APPEARANCES = "form-list-need-appearances.pdf"

    /** A check box, a button group and a text field, each with a box on page 1 and one on page 2 (K24). */
    const val FORM_TWO_PAGES = "form-two-pages.pdf"

    /** Drop-downs and multi-select lists whose choices have a saved value and a name to show ([value name] pairs), on one page and on two pages (K26). */
    const val FORM_CHOICE_NAMES = "form-choice-names.pdf"

    /** [FORM_CHOICE_NAMES] with a choice made in each field and no drawing of it, in a form that asks viewers to draw all fields themselves, /NeedAppearances (K26). */
    const val FORM_CHOICE_NAMES_NEED_APPEARANCES = "form-choice-names-need-appearances.pdf"

    /** The same as [FORM_CHOICE_NAMES_NEED_APPEARANCES] without /NeedAppearances (K26). */
    const val FORM_CHOICE_NAMES_PRESET = "form-choice-names-preset.pdf"

    /** The same as [FORM_CHOICE_NAMES_PRESET] whose drop-down boxes come with a red drawing of the choice's name, as an author's tool draws them (K26). */
    const val FORM_CHOICE_NAMES_AUTHORED = "form-choice-names-authored.pdf"

    /** The same as [FORM_CHOICE_NAMES_AUTHORED] with /NeedAppearances (K26). */
    const val FORM_CHOICE_NAMES_AUTHORED_NEED_APPEARANCES = "form-choice-names-authored-need-appearances.pdf"

    /**
     * WO-21 fix round 1 (F-04, F-50 cycle 70): `form-fields.pdf` with the author's restrictions put on by qpdf (AES-256, empty user password, owner `test-owner-pw`): [FORM_FIELDS_LOCKED] allows neither annotating nor filling forms
     * (D-12 on a tap on a field); [FORM_FIELDS_FILL_ONLY] forbids annotating but allows filling forms (filling is allowed); [FORM_FIELDS_ANNOTATE_ONLY] forbids filling forms but allows annotating (filling is allowed: the rule is "or").
     */
    const val FORM_FIELDS_LOCKED = "form-fields-locked.pdf"
    const val FORM_FIELDS_FILL_ONLY = "form-fields-fill-only.pdf"
    const val FORM_FIELDS_ANNOTATE_ONLY = "form-fields-annotate-only.pdf"

    /**
     * WO-21 fix round 2 (the reviewer's MAJ-1 in rq-bf7e0427c004): the older security handlers, by qpdf (empty user password, owner `test-owner-pw`).
     * [FORM_FIELDS_R2_LOCKED] is revision 2 (40-bit RC4) with annotating not allowed: revision 2 has no form bit, and its /P has bit 9 set anyway
     * (P = -36), so filling is NOT allowed. [FORM_FIELDS_R3_FILL_ONLY] is revision 3 (128-bit RC4), annotating not allowed, filling allowed (bit 9 set):
     * allowed. [FORM_FIELDS_R3_LOCKED] is revision 3 with neither: not allowed.
     */
    const val FORM_FIELDS_R2_LOCKED = "form-fields-r2-locked.pdf"
    const val FORM_FIELDS_R3_FILL_ONLY = "form-fields-r3-fill-only.pdf"
    const val FORM_FIELDS_R3_LOCKED = "form-fields-r3-locked.pdf"

    /** WO-21: an AcroForm with an XFA template next to it (a hybrid form). */
    const val XFA_HYBRID = "xfa-hybrid.pdf"

    /** WO-21: an XFA template and no fields, with the "please wait" page (a pure XFA form). */
    const val XFA_PURE = "xfa-pure.pdf"

    /** WO-7: a damaged file (no cross-reference table) whose first page is 1 pt by 10,000,000 pt and whose second page is an ordinary one. */
    const val EXTREME_MEDIABOX = "extreme-mediabox.pdf"

    /** WO-7: a text file with the name of a PDF. */
    const val NOT_A_PDF = "not-a-pdf.pdf"

    /** WO-7: an empty file. */
    const val EMPTY = "empty.pdf"

    /** WO-7: starts with the PDF header and holds only noise: MuPDF cannot repair it. */
    const val HOPELESS = "hopeless.pdf"

    /** The password of [PASSWORD_USER]. A public test value, not a secret. */
    const val PASSWORD = "test-user-pw"

    private const val FOLDER = "fixtures"

    fun names(context: Context): List<String> =
        (context.assets.list(FOLDER) ?: emptyArray()).filter { it.endsWith(".pdf") }.sorted()

    /** WO-29: the sample of each format of F-98 (the other file types), in `fixtures/other`. Their list and licences are in `OTHER-FORMATS.md`. */
    private const val OTHER_FOLDER = "fixtures/other"

    fun otherNames(context: Context): List<String> = (context.assets.list(OTHER_FOLDER) ?: emptyArray()).sorted()

    /** Copies the sample [name] of `fixtures/other` into [directory] under [asName] (an extension decides what MuPDF opens; defaults to [name]) and returns the file. */
    @Throws(IOException::class)
    fun copyOtherTo(context: Context, name: String, directory: File, asName: String = name): File {
        require(name.matches(Regex("[A-Za-z0-9._-]+")) && asName.matches(Regex("[A-Za-z0-9._-]+"))) { "Not a fixture name: $name" }
        directory.mkdirs()
        val target = File(directory, asName)
        context.assets.open("$OTHER_FOLDER/$name").use { input -> target.outputStream().use { output -> input.copyTo(output) } }
        return target
    }

    /** Copies fixture [name] into [directory] and returns the new file. Replaces an older copy. */
    @Throws(IOException::class)
    fun copyTo(context: Context, name: String, directory: File): File {
        require(name.matches(Regex("[A-Za-z0-9._-]+"))) { "Not a fixture name: $name" }
        directory.mkdirs()
        val target = File(directory, name)
        context.assets.open("$FOLDER/$name").use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        return target
    }
}

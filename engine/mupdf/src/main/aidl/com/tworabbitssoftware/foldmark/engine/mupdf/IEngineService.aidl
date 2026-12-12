// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SharedMemory;

/**
 * The inside of the engine process boundary. Private to this module: nothing outside engine/mupdf sees it.
 * Every call runs on the engine's one MuPDF thread, except getPid and cancelRender, which answer at once on a binder thread.
 *
 * Documents are named by a handle: a number the service issues in open. All handles belong to this service process; a new process knows none.
 */
interface IEngineService {
    /** The process id of this engine process, so the app can kill it when a call does not answer. */
    int getPid();

    /**
     * Opens a document from a seekable descriptor owned by the app. Documents already open stay open. Result: "code" (0 opened, 1 needs password,
     * 2 wrong password, 3 failed), and for opened: "handle", "pages", "repaired" (true if MuPDF had to repair the file), "kind" (0 PDF, 1 flowing, 2 fixed) and "engineFormat" (MuPDF's own name for the format, or null); for failed: "reason"
     * (the ordinal of CannotOpenReason). **"kind" is the ordinal of DocumentKind: the order of its values (Pdf, Flowing, Fixed) is part of this contract.** magic is the MIME type to tell MuPDF, or null to pass nothing; a flowing document is laid out at the given width, height and em (all 0: the default layout).
     */
    Bundle open(in ParcelFileDescriptor file, String password, String magic, float layoutWidth, float layoutHeight, float layoutEm);

    /**
     * Lays a flowing document out again (F-98, WO-27): width, height and em in points. Result: "pages" (the new page count; the old one for a document that does not flow), or -1 when it failed.
     */
    Bundle layout(long handle, float width, float height, float em);

    /** Where the page is in a flowing document as {chapter, page in the chapter, pages in the chapter}, or null for a document that does not flow or a page that is not there. Plain numbers. */
    int[] flowPosition(long handle, int page);

    /** The page of the layout the document has now at the place {chapter, page in the chapter, pages in the chapter} (taken in any layout): the chapter's first page plus the same proportion of its pages. -1 for a document that does not flow. */
    int pageOf(long handle, int chapter, int pageInChapter, int chapterPages);

    /** Page size in points as {width, height}, or null if the page cannot be loaded. */
    float[] pageSize(long handle, int page);

    /** Registers the buffer that renderTile writes into. Sent once per connection. */
    void setTileBuffer(in SharedMemory buffer);

    /**
     * Draws a tile into the registered buffer as ARGB_8888 pixels, row by row without padding. Returns false if it failed or was aborted.
     * renderId names this render so cancelRender can abort it.
     */
    boolean renderTile(long handle, int page, float scale, int left, int top, int width, int height, long renderId);

    /** Aborts the render named renderId if it is still running or waiting. Safe to call for one that has finished. */
    void cancelRender(long renderId);

    /** Closes the document of this handle. Other documents stay open. */
    void close(long handle);

    /**
     * The word under the point (x, y) of the page, in page points from the top-left corner as shown. Result: "found" (false when there is no word
     * there or the page cannot be read); when found, "text" and "quad" (8 floats: upper-left, upper-right, lower-left, lower-right, x then y).
     */
    Bundle wordAt(long handle, int page, float x, float y);

    /**
     * The text of the page, one entry per word in MuPDF's order, in page points from the top-left corner as shown. Result: "blocks" and "lines" (int per word: the
     * number of the block and of the line the word belongs to), "texts" (String per word), "bounds" (4 floats per word: left, top, right, bottom) and "truncated"
     * (true when the caps cut the page). Empty arrays for a page with no text, or one that cannot be read (MuPDF's nulls are turned into empty here).
     * maxBytes is the most the reply may cost (the engine's own estimate, 2 bytes a UTF-16 unit and 32 a word; never more than the engine's own cap of 128 KB): the app asks for
     * less when a reply of the full size did not cross the binder, which every reply in flight shares (WO-9 round 3).
     */
    Bundle pageText(long handle, int page, int maxBytes);

    /**
     * Adds a highlight to the open document (in memory only). quads holds 8 floats per quad, in the order upper-left, upper-right, lower-left,
     * lower-right (x then y), in page points from the top-left corner as shown. colorArgb is the colour as 0xAARRGGBB. Returns false if it was not added.
     */
    boolean addHighlight(long handle, int page, in float[] quads, int colorArgb, long createdAtMillis);

    /**
     * The document's contents, flat and in reading order. Result: "depths" (int per entry, 0 for top level), "titles" (String per entry) and "pages" (int per entry:
     * the page counted from 0, or -1 when the entry goes nowhere inside the document) and "truncated" (true when the titles passed their byte budget and the list was cut
     * short). Empty arrays when there is no outline or it cannot be read.
     */
    Bundle outline(long handle);

    /**
     * The links of the page, in page points from the top-left corner as shown. Result: "bounds" (4 floats per link: left, top, right, bottom), "pages" (int per link:
     * the page counted from 0 for an internal link, -1 for an address) and "uris" (String per link: the address, or null for an internal link). Empty arrays when there
     * are no links (MuPDF's getLinks may return null; that is turned into empty here).
     */
    Bundle links(long handle, int page);

    /**
     * The page (counted from 0) that the internal destination [uri] (a link's own address: "chapter.xhtml#anchor", "#page=12") is on in the layout the document is in now; -1 when it cannot be found
     * (an address outside the document, a destination that does not exist, no such document).
     */
    int resolveLink(long handle, String uri);

    /**
     * Writes the complete new version of the document to the private path. Result: "code" (0 written, 1 failed). Written: "size", "sha256",
     * "incremental" (the new file starts with the old file's bytes) and "reopened" (the new file opened again as a second document, unrepaired, with the
     * same page count). Failed: "failure" (the ordinal of WriteFailure).
     */
    Bundle writeNewVersion(long handle, String path);

    /**
     * The hits of the search words on one page (WO-15), in reading order, in page points from the top-left corner as shown. flags: bit 0 is "match case", bit 1 is "whole words".
     * Result: "hadText" (the page has at least one letter), "truncated" (more hits than maxHits, more text than one search reads, or the reply hit maxBytes), "quadCounts" (int per hit:
     * how many quads), "quads" (8 floats per quad: upper-left, upper-right, lower-left, lower-right, x then y), "before", "matches" and "after" (String per hit).
     * Empty arrays for a page with no hits or one that cannot be read. maxBytes is the most the reply may cost (the engine's own estimate: 2 bytes a UTF-16 unit and 32 a quad,
     * never more than the engine's own cap of 128 KB).
     */
    Bundle search(long handle, int page, String query, int flags, int maxHits, int maxBytes);

    /**
     * The text and shapes between two points (WO-15), over every page from the first point's to the second's (at most 50 in one call), in page points from the top-left corner
     * as shown. The points may come in either order. Result: "pages" (int per part: the page, counted from 0), "texts" (String per part: that page's part of the text), "quadCounts"
     * (int per part) and "quads" (8 floats per quad, one per line), "truncated" (more pages or bytes than one call reads). Empty arrays when there is no text between the points.
     */
    Bundle textBetween(long handle, int fromPage, float fromX, float fromY, int toPage, float toX, float toY, int maxBytes);

    /** Whether the document's author allows copying text (MuPDF's copy permission); true for a file with no restriction, and for a handle that is not known. */
    boolean copyAllowed(long handle);

    /** Whether the document's author allows annotating it (MuPDF's annotate permission); true for a file with no restriction, and for a handle that is not known. */
    boolean annotateAllowed(long handle);

    /** Whether the document's author allows filling in its form fields (F-04, F-50): MuPDF's annotate or form permission; true for a file with no restriction, **false for a handle that is not known and when MuPDF cannot say** (it fails closed). */
    boolean fillFormsAllowed(long handle);

    /**
     * Adds a text markup (WO-17): kind is the ordinal of MarkupKind (0 highlight, 1 underline, 2 strike-out, 3 squiggly); quads holds 8 floats per quad as in addHighlight; colorArgb 0xAARRGGBB
     * (the alpha is not used: the opacity is apart); opacity 0 to 1; id is the annotation's name (written into it, so a later call finds it). Returns false if it was not added.
     */
    boolean addMarkup(long handle, int page, int kind, in float[] quads, int colorArgb, float opacity, String id, long createdAtMillis);

    /**
     * Adds an ink annotation (WO-17): points holds x and y of every point of every stroke in order, strokeLengths how many points each stroke has; thicknessPt its width. Returns false if it was
     * not added.
     */
    boolean addInk(long handle, int page, in float[] points, in int[] strokeLengths, int colorArgb, float thicknessPt, float opacity, String id, long createdAtMillis);

    /**
     * Adds a typed signature (WO-22, F-55): a FreeText annotation named id in the rectangle (left, top, right, bottom) of the page, with the engine's own appearance: text in the font of styleKey
     * ("dancing_script", "caveat", "homemade_apple"; Open Sans for a letter that font lacks), in colour colorArgb. Result: "ok" (boolean) and, when a letter is in no bundled font, "missing" (those letters,
     * separated by one space; nothing is changed then).
     */
    Bundle addTypedSignature(long handle, int page, float left, float top, float right, float bottom, String text, String styleKey, int colorArgb, String id);

    /**
     * The annotations of the page under the point (x, y), topmost first, other apps' too; links, widgets and popups are left out (WO-17). Result: flat arrays, one entry per annotation: "ids",
     * "pages", "kinds" (the ordinal of AnnotationKind), "colors", "opacities", "authors" (null for none), "dates" (milliseconds; Long.MIN_VALUE for none), "bounds" (4 floats), "movable" (0 or 1), "objects" (the object number) and "indexes" (the index in the page's /Annots, -1 for none),
     * "quadCounts" and "quads" (8 floats per quad), "strokeCounts", "strokeLengths" and "points" (x and y), "widths" (NaN for none). Empty arrays for none.
     */
    Bundle annotationsAt(long handle, int page, float x, float y);

    /** The annotation named id on any page, in the same flat arrays (one entry, or none). */
    Bundle annotationById(long handle, String id);

    /**
     * Changes the annotation named id (WO-17). what: 1 move by (a, b), 2 resize to the rectangle (a, b, c, d) as left, top, right, bottom, 3 recolour to colorArgb with opacity a.
     * Returns 0 done, 1 no such annotation, 2 it could not be done (text markup cannot be moved or resized, the engine refused).
     */
    int changeAnnotation(long handle, String id, int what, float a, float b, float c, float d, int colorArgb);

    /**
     * Takes the annotation named id out of the page's /Annots (with its pop-up) and keeps its object in the file (cycle 55). It is looked for among the page's /Annots only, and its object number
     * must be obj. Returns 0 done, 1 no such annotation (or its object is not obj), 2 it could not be done.
     */
    int deleteAnnotation(long handle, int page, String id, int obj);

    /**
     * Puts the object number obj back into the page's /Annots at index at (clamped to the list's length), its pop-up right after it, and reloads the page. Checks first that obj is an annotation
     * that id names and that it is not in the list. Returns 0 done, 1 a check failed, 2 it could not be done.
     */
    int restoreAnnotation(long handle, int page, String id, int obj, int at);

    /**
     * What kind of form the document has (WO-21, F-50): "acro" (boolean, it has an AcroForm) and "xfa" (0 none, 1 hybrid: an XFA form with an AcroForm to fall back on, 2 pure XFA: no AcroForm
     * fields to fill, or the dynamic kind) and "scripts" (boolean: the file carries scripts: an open action, document actions, named scripts or a calculation order). Scripts are never run to find out (M9).
     */
    Bundle formInfo(long handle);

    /**
     * The fillable fields of the page, in the order of the page's /Annots (WO-21). Push buttons and signature fields are left out. Result: flat arrays, one entry per FIELD (a radio group is one
     * field of several widgets): "ids" (the fully qualified name, or "obj-<n>" for a field without one), "kinds" (0 text, 1 check box, 2 radio, 3 drop-down, 4 list), "labels" (the field's
     * tooltip or its name), "values" (see FormField.value), "flags" (bit 0 read-only, 1 multi-line, 2 password, 3 required, 4 multi-select, 5 editable combo), "maxLengths" (0 for no limit),
     * "widgetCounts", "widgetRects" (4 floats per widget, page space as shown) and "widgetValues" (the on-state of a check box or radio button, "" otherwise), "optionCounts",
     * "optionValues" and "optionLabels". Empty arrays for none.
     */
    Bundle formFields(long handle, int page);

    /**
     * Sets the field named name (as in formFields' "ids") on the page to value, and writes its appearance so the file shows it (WO-21). Scripts are never run. Returns 0 done, 1 no such field,
     * 2 refused (read-only, text longer than the field's limit, a value that is not one of the choices), 3 it could not be done (lastFailure says why).
     */
    int setFieldValue(long handle, int page, String name, String value);

    /** Why the last delete or restore that returned 2 failed (a short text for the error message; empty when there was none). */
    String lastFailure();

    /**
     * The app went to the background (its UI is hidden): the engine empties MuPDF's store (its cache of decoded fonts, images and pages). The open documents stay open.
     * It does not wait for the engine and answers nothing (WO-9 round 2, MIN-3). The system sends the "UI hidden" level to the app's process only, never to this one.
     */
    oneway void trimMemory();

    /**
     * The author name the engine writes on the marks it makes from now on (F-43): the text as the app cleaned it; an empty text means **no author is written** (no /T). It is the engine's, not a document's, and
     * runs on the engine's MuPDF thread so it is in order with the marks that follow. **It was the last call of this file on purpose** (a call added in the middle would give every call after it another number); [carryDeletedAuthors] follows it.
     */
    void setAuthorName(String name);

    /**
     * A save ended in a swap of the base: what the engine keeps in memory for the handle [from] (the author a deleted mark had, so that Undo gives it back) moves to the handle [to] of the saved file, before [from] is closed.
     * Runs on the MuPDF thread. **It is the last call of this file on purpose** (a call added in the middle would give every call after it another number); it follows [setAuthorName], which was the last one.
     */
    void carryDeletedAuthors(long from, long to);

    /**
     * Every annotation of the page, in the order the page draws them (the last on top), other apps' too; links, widgets and popups are left out (F-43, "Marks on this page"). The same flat arrays as
     * annotationsAt, plus "otherKinds" (the ordinal of OtherAnnotationKind, -1 for none) and "noteTexts". Runs on the MuPDF thread. Added after carryDeletedAuthors, the last call before it.
     */
    Bundle annotationsOn(long handle, int page);
}

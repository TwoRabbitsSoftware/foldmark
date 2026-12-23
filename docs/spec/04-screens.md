# 4. Screen inventory and navigation map

Every screen, sheet and dialog: what it is for, what it must show, what the user can do, how they
get there and leave, and how it behaves in each state. It does **not** say where things sit or
how they look; that is design work. Window sizes and postures for each item are in
[06-foldables.md](06-foldables.md).

Kinds of surface (see the [glossary](12-glossary.md)):

- **Screen (S-xx):** fills the app's window, or the main pane on wide windows.
- **Sheet or panel (SH-xx):** appears over or beside a screen and keeps it visible.
- **Dialog (D-xx):** one question or one problem; the user must answer or dismiss it.
- **System screen (X-xx):** belongs to Android. We decide only when it opens and what happens
  after.

Tiers are marked where a screen or part of it is not in the MVP. Feature numbers (F-xx) are from
[03-features.md](03-features.md). Three features apply to **every** surface and are not repeated
below: F-81 adaptive layout and continuity, F-85 keyboard and mouse, and F-86 accessibility.

## The Back rule (one rule everywhere)

Set in round 3 (review finding MAJ-6, lead's decision):

1. **System Back** (the gesture or the button) closes, in this order: the open sheet, panel,
   menu or dialog; then the current mode or tool (search, annotate mode, the organiser, text
   view); then the document (through D-02 if there are unsaved changes). On home it leaves the
   app. Predictive back must preview exactly this step.
2. **System Back never walks the jump history.** Returning to where the user was before a jump
   (a link, contents entry, Go to page, search result or thumbnail) is a separate, visible
   **jump-back control**, for example "Back to page 3" (F-12). Alt+Left does the same as that control; the mouse back button does too while a jump can be undone, and otherwise acts as system Back (07).

## System bars and insets (one rule everywhere)

Set in cycle 36 (the lead's decision, from the architect's M1 review rq-7e134b3f4020). **The app is drawn edge to edge** (Android 15
and later require it for the target SDK the app uses, technical-approach §1). **Every control, and every text the user must read,
stays clear of all system bars and of display cutouts:** the status bar; the top bar or title bar; the navigation bar, with
gesture or 3-button navigation; the side bars in landscape; and any cutout. **Pages may scroll under the bars**; nothing the user
taps or must read stays under them. A control is checked with a real touch (plan §5), which a covered control fails.

**What this means in practice** (cycle 44, from insets rounds 2 and 3 and design round 5's review tk-5e71b2ab6cfe):
- **Page text never stays under a bar:** the page list is padded by the bars, so at the start and the end of the
  document every line of the page comes clear of them.
- **Fit width fits the safe width:** the width between the side bars and the cutouts, not the whole display.
- **The form bar (F-50) is a control like any other:** Previous, Next and Done, and the check box's button and the choice list, stand clear of the 3-button bar when there is no keyboard (a check box, a choice), so a real touch on Next and on Done reaches them (the realme, Test Lab day 8, `tk-120f394a87b6`).
- **The recovery dialogs are never taller than the window, and they scroll,** with their buttons kept in view, in
  landscape too (builder-1's insets round 3).
- **A tall menu is never taller than the visible screen, and it scrolls** (menus round 2, builder-3's
  `72ede318`, `tk-43ed38656022`): the Document menu (⋮, SH-04) and "More tools" on annotate mode's slim
  strip under 480 dp tall (S-03) are each no taller than the screen without its system bars, less the menu's margin at the top and
  the bottom, and **at least one whole row**; a menu that is longer scrolls inside that height. So a
  menu never reaches under the status bar, also on Android 10 held sideways. **As built**
  (`MenuHeight.kt`, `menuMaxHeight`): the smaller of the window's height and its visible area, less
  48 dp at each end, and never less than 64 dp (`tk-6d194db09150`, built in menus round 3, `87961a06`):
  one row of one line, a 48 dp row and the menu's 8 dp above and below. A row whose label wraps to a
  second line at a large text size is taller than that floor; the rule above stays "at least one
  whole row".

## The standard states

| State | What the user must see and be able to do |
|---|---|
| **Empty** | Why there is nothing, and the one action that fixes it. |
| **Loading** | That work is happening, with progress if known, and Cancel if it can take more than 2 seconds (ESTIMATE). Nothing jumps when content arrives. As drawn in design round 4: **"Opening…"** ("The first page shows as soon as it's ready."), and, for a file copied first, **"Copying to this phone…"** with size progress ("2.1 of 5.8 MB. The file opens when the copy is done."), each with Cancel. **The copy card's title** (cycle 44, the lead's decision): **"Copying from *provider*"** when the provider's name is known (for example "Copying from Drive"), **otherwise "Copying to this phone"**. **"Opening…" and a large file's "Loading *N* pages" are indeterminate** (cycle 35, from WO-7): the engine gives no progress while it opens a file, so their bars move without a percent; the copy has real progress, fed by `data/files`' copier. |
| **Reloading** | Shown if the engine process had to restart [technical-approach.md](technical-approach.md) §4: a short "Reloading document", then the same page with every edit. |
| **Error** | What went wrong, in plain words, and what to do next (try again, pick another file, save a copy, close). Never an error code alone. |
| **Password-protected** | D-01 before any content. Nothing of the document shows behind it, or in recent files. |
| **Damaged file** | Repaired with a notice (F-05), or D-04. A page that cannot be drawn shows its own placeholder; **a picture whose only page can't be drawn ends in D-04** ("Foldmark can't open this picture.", F-98, cycle 66); **a one-page document's placeholder leaves out "The other pages are fine"**: "This page is damaged. Nothing in the file was changed." (F-05, cycle 66). A truncated file may show pages in a substitute font, and blank pages at the end. |
| **Repaired file** | A file MuPDF had to repair when opening (F-05): a lasting hint, as for a read-only file, and **Save becomes Save a copy**, with the warning: "This file was damaged and has been repaired for viewing. To keep the original safe, changes are saved as a copy. Some content may be missing from the copy." The original is never written (spike A1: a re-saved truncated file lost its fonts). **"Learn more"** (in the design) **has no target until Help (WO-14)**, so until then the hint offers OK only (cycle 35, from WO-7). |
| **Notices** | **A notice never covers page text** (cycle 35, from the architect's MIN-2 in rq-9b77c6dd025a; design `REF_board_light_viewer-notices`): while a notice shows (the read-only note, the repaired hint, the XFA notice), **the page list starts below it**, and it moves back up when the notice goes. **A notice is never under the status bar**, also in the first moments of a window that is new (a file opened with a dialog over it, a turn of the phone; narrow-360, finding G). One notice at a time, the most serious first (read-only before repaired). **The keep line (F-71, cycle keep-a-copy) is a lasting line, like the save status line, not one of these notices:** it can show together with the one current notice, placed under it, and the page list starts below both. **Every notice can be dismissed**, the read-only note included; dismissing it hides the note only, and the state it names (read-only, repaired) stays. **Once the read-only note is dismissed, a lasting "Read-only" sign stays in the top bar** (or, until the real top bar exists, in the save status line), so the reader always knows why Save isn't there (the lead's decision, cycle 36, from rq-bc60a7cc55d9; owner: WO-5, which builds the real top bar). |
| **Reading place** | **Something that appears or goes above the pages** (a notice, the save status line, a bar) **keeps the text at the top of the page area the same: the pages move by exactly its height, unless the start or the end of the document is reached**, and no more; the stored place, the centre point, moves with them by *h*/2 (cycle 38). (Cycle 37, the lead's decision, from the architect's WO-7 read rq-5a289383e4b5; technical-approach §3). **A place is restored only after what sits above the pages is laid out**, so a fold, a resize or a process death lands where the reader was. **Not while a stroke is drawn** (cycle 60, the lead's decision, from builder-3's WO-20 round 4 evidence): while a drawing or marking stroke is in progress (the Pen, the Highlighter pen or the Eraser, or a markup drag), **nothing above the pages changes the page area's layout**. A status line or a notice that would appear or go then **waits until the stroke ends (the pen or the finger lifts, or the system cancels the touch)**, and then comes in (or goes) as usual, by this rule (cycle 61: a cancel ends the stroke too, so nothing waits for a lift that never comes). Otherwise the page would move under a still pen, and the stroke would bend by the line's height. **Dialogs and sheets are not held back** (cycle 61): D-01, D-17, the save-failed dialog and the sheets (SH-xx) float over the pages and don't change the page area's layout, so they come when they are due. |
| **Very large file** | First page fast (NFR-04). Anything that needs the whole file shows progress and works with partial results. |
| **Read-only file** | A clear, lasting hint, shown before editing starts, that changes cannot go into the original. Save becomes "Save a copy" (D-05). Editing is still allowed. Files from "Open with" and share are usually read-only copies [P §4.2]. |
| **A file from another app** | **The keep line** (cycle keep-a-copy, F-71): a file opened through Open with or a share (the `arrival` flag), until a copy is saved, shows the lasting line **"From *source* · Save a copy"** ("From another app" when no name is found) under the top bar, in reading mode and in annotate mode while its top bar shows. It is a lasting line, not one of the one-at-a-time notices: it can show with the current notice, under it ("Notices" above). Like a notice, it is never over page text (the pages start below it), never under the status bar and clear of the page pill. At a large font size it becomes two rows (the source, then the button), and nothing in it is cut. It can be closed for this document ("Hide this line"), and goes when the file is saved as a copy. Not shown when earlier changes are held back. TalkBack: "From *source*", and the button "Save a copy to this phone". |
| **Earlier changes held back** | **Not the same as a read-only file** (cycle 59): the document opened read-only because earlier unsaved changes couldn't be put into it (technical-approach §4). No editing, no Save and no Save a copy of the open document (no Save a copy row and no keep line, F-71); the note "Earlier unsaved changes can't be shown on this file." and, once it is dismissed, the lasting "Read-only" sign ("Notices" above). Resolved by D-03 or D-11. |
| **Another file type** | **Not the same as either** (F-98, cycle 59): a file that isn't a PDF is read only for good. No editing and no Save; **Save a copy keeps the file's bytes unchanged** (cycle keep-a-copy, F-71); **Share sends the file itself**, with the exact type it was recognised as (F-98, cycle 65 round 2). **No note about unsaved changes**; the lasting "Read-only" sign in the top bar says why Save isn't there. |
| **Which read-only case** | **The session exposes one observable read-only reason** (cycle 59): none, earlier changes held back, or another file type; the screen shows the note and the sign of that case only. A read-only file (the first of the three rows) isn't one of these reasons: editing goes on, and Save becomes Save a copy. |
| **Restricted by author** | Restricted actions are visible but unavailable, each with its reason (D-12). |
| **Saving** | The save status line shows "Saving… NN%" while the new version is written and copied; reading continues, editing waits. Then "Saved just now", and later "No changes" (F-70; "The save status line" below). |
| **Save failed** | What went wrong ("Not enough space to save", "This app no longer has access to the file"), that the changes are safe, and what to do: Try again, Save a copy. The original is unchanged if the copy never started (F-70). If the read-back after writing did not match, the app has already put the backup back: "Couldn't save over this file. Your original is back exactly as it was, and your edits are kept. Use Save a copy." (the message spike B1 used). If putting the backup back **also** fails its read-back (S1), nothing is deleted and the save counts as interrupted. The app then shows "Couldn't finish saving over this file", with D-17's copy-started sentence "The file may be incomplete. Your complete new version is safe on this phone." and the info box "Nothing is lost. The check after writing failed, and putting the backup back failed too. Your *N* changes and the backup of the old version are kept on this phone. Use Save a copy now, or open the file later to finish saving or restore the old version." Buttons: **Save a copy…** (the default, filled), **Not now**. The save status line says "Not saved: the file may be incomplete". It never says "Your original is back", and the viewer shows "Opened from the kept new version", with the status line "Not saved: the file may be incomplete" until the save is resolved; the next open shows D-17 in its "copy started" form (F-70). **The reasons** (cycle 26, WO-2's departure (e); the words are in `feature/recovery`'s `strings.xml`): short, after "Not saved:", "storage full", "this place can't be written to", "the file could not be written", "the app had to reload the file", "the file can't be reached"; long, in the Save failed message, "Not enough space to save", "This place can't be written to", "The file could not be written", "The app had to reload the file while saving. Nothing was changed in your file. Try again.", "The file can't be found or reached"; and (cycle 28, WO-2 round 3) short "the backup of your original is missing" and "an unfinished save can't be read", long "The backup of your original is missing, so the unfinished save can't be finished safely. Nothing was changed in your file now. Use Save a copy to keep your work." (cycle 29, from the reviewer's MIN-2 in rq-d154b1a70fb3: the copy may have started, so the file may be partly overwritten; **", or restore the old version" is added after "keep your work" only when Restore is offered**, that is, when the user's file still reads back as the old version; `strings.xml`'s `reason_long_backup_missing` still has the older "Your file was not touched. Use Save a copy, or restore the old version.", and WO-2's integration round changes it) and "The note about the last save can't be read, so the app can't tell whether a save was left unfinished. Nothing was deleted and nothing was changed in your file. Use Save a copy to keep your work." (`strings.xml` still says "the document restarted" for the engine reason; WO-2's integration round changes it to "the app had to reload the file"). |
| **Save did not finish** | Under INV-1 (technical-approach §5), nothing deletes the backup, the kept new version or the journal until the original is confirmed intact. After an interrupted copy over the original: the file is marked "The last save did not finish" on home, and opening it shows D-17 with **Finish saving**, **Save a copy**, **Restore the old version** (offered when the file is untouched or its backup is intact; otherwise unavailable with its reason) and **Later** (the default for Back; it opens the kept new version, marked unsaved) (F-70). |
| **Restore failed** | Putting the backup back did not pass the read-back (F-70): "Couldn't restore the old version. Your newer version and the backup are both kept. Try again, or Save a copy." Nothing was deleted (INV-1). The info box: "Nothing was deleted. Putting the backup back failed its check. Cancel goes back to the earlier choices, where Finish saving and Save a copy… are still offered." Buttons: **Save a copy…** (the default, filled), **Try again**, **Cancel** (also Back; it returns to D-17, where Finish saving and Save a copy… stay offered). Save a copy… is the default because it never writes over the original (R3-1, design round 3). |
| **Opened from the kept new version** | After "Later" in D-17: the document opens **from the kept new version**, marked unsaved, with a lasting hint "The last save did not finish" whose action **Resolve** shows D-17 again. **After S1 and Not now** the same state applies. **The save status line follows what the user's file may be, not how the user got there:** whenever the original **may be incomplete** (D-17's copy-started form, including after Later and after S1; **"can't tell" counts as "may be incomplete"**), it says "Not saved: the file may be incomplete" (not the change count) **until the save is resolved**; when **the copy never started** (the file is still the old complete version), it shows the normal change count, "N changes, not saved yet". Both come with the lasting hint "The last save did not finish" and Resolve (the lead's decisions, design round 4 and cycle 7). **The hint's body** (cycle 44, so the frames and the code can't diverge again): **when the copy never started**, "You're working on your kept new version. The file itself is still the version saved at *time*."; **when the copy started** (or the app can't tell), "You're working on your kept new version. The file itself may be incomplete until the save is finished." Any Save from here runs the same changed-elsewhere check as Finish saving, against the pre-copy record, and **continues the pending save: no new backup is taken** (F-70). Save a copy from here writes the new file only and keeps the marker, the backup and the journal; Discard drops only the edits made after Later (INV-1). The possibly incomplete original is **not shown** until the save is finished or the old version is restored (F-70). |
| **Low storage** | Not enough free space for the working copy, a pending save or a kept original: how much space is needed, what still works (reading the original where possible), and a link to the phone's storage settings. Editing waits until space is free ([technical-approach.md](technical-approach.md) §5). |
| **Form made for Adobe (XFA)** | A one-time notice. For a hybrid file: "Some parts may not work here". For a pure XFA file: "This form can't be filled in this app" (F-50). The file is never refused for being XFA. |

---

## The save status line (MVP)

One line under the file name in the viewer's top bar says where the user's work is. The exact
strings, adopted from the operator's UI design (2026-11-12):

| State | String | Notes |
|---|---|---|
| Clean | "No changes" | With a check mark |
| Unsaved | "N changes, not saved yet" ("1 change, not saved yet" for one) | With a dot; the changes are already kept safe on the phone (F-72). Undoing back to none returns to "No changes". **Not tappable in the first release** (Q-03; the change list is v1). The tonal Save button sits next to it (not in annotate mode: S-03 has no Save button, cycle 72). Also shown after Later when **the copy never started** (the file is still the old complete version), with the hint "The last save did not finish" (F-70) |
| Saving | "Saving… NN%" | With a thin progress bar under the top bar |
| Checking | "Checking the saved file…" | Indeterminate (the thin bar keeps moving; with "Remove animations" on it stays still, 08). Shown while the app reads the file back and waits for a slow provider to finish writing, which took up to 120 s in spike B1 [SP Test 3]. Then "Saved just now" (designer question Q-01's default) |
| Saved | "Saved just now" | With a check; a snackbar offers Share. After about a minute (ESTIMATE) it turns back into "No changes" |
| Failed | "Not saved: *reason*" | With a dot; for example "Not saved: storage full" or "Not saved: the file may have changed elsewhere" (the second after an automatic save, when the file changed elsewhere or the app can't tell; cycle 47, F-70). **An automatic save that doesn't end in "saved" shows this line too, and no dialog** (cycle 46, F-70); D-07 or the failure dialog comes at the next manual Save. **Whenever the original may be incomplete** (D-17's copy-started form, including after Later and after S1; **"can't tell" counts as "may be incomplete"**): "Not saved: the file may be incomplete" until the save is resolved (**but not while read-only when the file reads back as the new version**: see "Holds the new version", cycle 32), with the hint "The last save did not finish" (F-70). The "Save failed" state applies |
| Can't tell | "Can't tell whether the last save finished" | With a dot. **The save journal can't be read** (technical-approach §5 step 4, rule 0; cycle 28): nothing was deleted, a new save is refused, and Resolve opens D-17's can't-tell form. It ends when the user removes the unfinished save after a confirmed Save a copy (cycle 29). A leftover temp file of the note doesn't show it (cycle 29, rule 0) |
| Save isn't available | No string of its own | **The document is read-only** (technical-approach §4; cycle 31, from the architect's read rq-ddb1ee1f0cb0): the line keeps its other state (for example "N changes, not saved yet", or "Not saved: *reason*" while a save is pending) but **has no Save action**, nothing starts, and no message or dialog appears for it. The read-only note "Earlier unsaved changes can't be shown on this file." stays on screen. Save a copy of the open document isn't offered either (§4) |
| Holds the new version | "Your file holds the new version" | With a dot. **Read-only only** (technical-approach §5 step 4, rule 1; cycle 32, the lead's decision on the reviewer's MIN-2 in rq-08788ebef400): the user's file reads back as the new version, but start-up Match stays off while read-only, so the save can't be switched to here. Resolve opens D-17's read-only form in its copy-finished situation. **Never "may be incomplete"** for this file |

"Kept safe" (stored on the phone as the change is made) and "Saved" (written to the PDF) are
never mixed up in the wording. The line is a live region for TalkBack, announced politely.

**The line never comes in under a stroke** (cycle 60, the lead's decision; "Reading place" above):
when the first change of a stroke would bring the line in (or a change would make it taller or
shorter) while the stroke is in progress, the line waits until the stroke ends (the pen or the
finger lifts, or the system cancels the touch; cycle 61). Its text may change in place meanwhile, as
long as its height doesn't: **a new text that would need a second line is shown on one line, cut,
until the stroke ends; then the line takes its full height as usual** (cycle 61, the lead's
decision).

## Screens

### S-01 Home — MVP

- **Purpose:** open a file, or return to a recent one.
- **Shows:** "Open file"; recent files (F-03) with name, source, last opened, progress, a
  first-page picture, and markers for "Unsaved changes", "The last save did not finish",
  "Couldn't open last time", "Not available" and protected; **a type badge on an entry that isn't a PDF**
  ("EPUB", "DOCX", "TXT", "Image"; F-98, when possible), **on its own line under the file name**
  (cycle 65, so it never squeezes the other lines at large text sizes); the 30-day warning for old
  unsaved changes (F-72); links to Settings and Help. Files with unsaved changes or a pending
  save always show, under "Unfinished work" when "Remember recent files" is off (F-03). From v1: pinned files (F-07); a
  search and filter box for the list (F-27); a marker for files with a kept original (F-36). From
  v2: folder library (F-08) and "Create PDF from images" (F-66). Later: search across documents
  (F-32) and "Scan" (F-67).
- **Actions:** Open file (X-01); open an entry; more actions on an entry (SH-11); filter the list
  (v1, F-27); go to S-06, S-09, S-11 (v2), S-12 (v2); accept a dragged-in PDF (v2, F-88).
- **Gets here:** from the launcher; system Back from the viewer when the document was opened from
  home.
- **Leaves:** opening a document (S-02); system Back leaves the app.
- **States:** Empty (first run or list cleared): a welcome line, "Open file", and a note that files
  from other apps also appear here. Loading: pictures fill in after the list. Error: an entry
  whose file is gone says "Not available". Password: a lock marker and no picture. Damaged: a
  marker if the last open failed. A pending save whose file is gone: "Not available", and
  opening it shows D-17's "Not available" form. Save did not finish: the marker, and opening shows D-17. Very
  large and read-only: no special state on the list. Filter with no match (v1): "No files match"
  with Clear.
- **Features:** F-01, F-03, F-07, F-08, F-16, F-27, F-32, F-36, F-66, F-67, F-70, F-72, F-88, F-98.

### S-02 Viewer (reading) — MVP

- **Purpose:** read and navigate a document. The main screen of the app.
- **Shows:** the pages (F-10, spreads from v1, F-19); the document name; the page indicator
  (F-12; not while a search panel covers the page, or on a narrow window the search results bar
  covers it, S-04); the save status line (F-70, below); read-only and restricted hints; the bars when not in
  full screen (F-17, v1). **Other file types** (F-98, when possible): read only, with no annotate,
  sign, form or save controls; a flowing file is laid out into pages for the window, and Office files
  show the approximate-layout notice the first time. For forms: a "This document has a form" hint (with "Show fields" and **Fill in**, which opens the first field not yet filled, F-50, cycle 70) and, while a field is
  focused, a form bar with Previous, Next and Done (F-50), plus saved answers (v2, F-58).
- **Actions:**
  - **Tap a mark to change or remove it** (F-43, cycle marks-in-reading): SH-06, without leaving
    reading mode; a tap is decided in F-43's order (a link or a form field under the tap comes first).
  - Scroll, zoom, double-tap (F-10, F-11); follow links (F-15); page-by-page (v1, F-18). **A zoomed
    page follows the finger in any direction** (F-11, cycle free-pan): a one-finger drag moves it
    sideways and through the pages at once, and stops sideways at the page's edges; when the page is
    no wider than the window, a drag moves up and down only.
  - Open the navigation panel SH-01: contents in the MVP; bookmarks in 0.9.3 (F-21); pages and
    annotations from v1.
  - Search (S-04), Go to page (SH-09), the scrubber (F-12; while it is dragged, a bubble beside the
    handle shows the page it would go to, hidden from TalkBack, cycle 52), the jump-back control after a jump
    ("Back to page 3", F-12), add a bookmark (F-21, 0.9.3: "Bookmark this page" in SH-04, or
    Ctrl+D; PDFs and fixed-page files only).
  - Select text (SH-07); select an annotation (SH-06) **from v1** (cycle 64: in the MVP annotations
    are selected in S-03).
  - **Annotate (S-03): the first row of the Document menu (⋮, SH-04), not a button in the top bar**
    (the operator's change, 2026-12-09, in their words: "Annotate button should maybe go in the three dots
    menu"). The reading top bar has Back, the name, Search, Contents and ⋮. Sign (SH-08, S-07); fill fields
    (SH-10, X-05).
  - Undo and Redo (F-45); **Save**, a tonal button in the save status line only while there are
    unsaved changes (F-70); Share (SH-05); the document menu (SH-04).
  - Volume keys (F-24, 0.9.3: "Volume keys turn pages", off by default) and tap zones (v1, F-24); open
    a second window (v2, F-92).
- **Gets here:** from S-01; directly from another app (F-02); after Save a copy, merge, extract or
  create, the new file opens here; after D-03.
- **Leaves:** by the Back rule above. System Back closes an open sheet first; with nothing open,
  it closes the document (D-02 first if there are unsaved changes) and returns to S-01, or to the
  app that sent the file. S-03, S-04, S-05 and S-10 keep the document open.
- **States:** Empty: not applicable. Loading: a first-page placeholder with progress, and Cancel
  after 2 seconds; for a non-seekable file, copy progress first. Reloading: as above. Error: D-04
  if the file cannot open; a per-page placeholder if one page fails. Password: D-01 over an empty
  viewer, or its restore form after process death (F-04); no page count before the password.
  Damaged: the repaired notice or D-04; a repaired file is saved only as a copy (the "Repaired
  file" state). Notices: the page list starts below a shown notice, and every notice can be
  dismissed (the "Notices" state, cycle 35).
  Very large: first page fast; search and lists show progress. Read-only: a lasting hint; Save
  becomes "Save a copy". Restricted: actions unavailable with reasons. Saving, Save failed and
  Save did not finish and Opened from the kept new version: as in the standard states. Low storage: reading continues where possible,
  editing waits. XFA: the one-time notice.
- **A jump asked while the window changes** (a search result, a link, Go to page, Contents, a step
  back; for example the moment the list of results comes beside the page on a wide window) **waits
  until the place is back, then runs**; a newer jump takes the waiting one's place (builder-3's
  `tk-700f94efd195`, main `8c4e5bdb`).
- **Features:** F-02, F-04, F-05, F-10, F-11, F-12, F-15, F-16, F-17, F-18, F-19, F-21, F-24,
  F-31, F-43, F-45, F-50, F-51, F-58, F-70, F-72, F-82, F-83, F-88, F-92, F-95, F-97, F-98, F-99.

### S-03 Viewer in annotate mode — MVP

- **Purpose:** mark up the document with tools. It is the same document view with a tool set
  added; the position and zoom do not change.
- **Shows:** on Compact, an **active-tool line** above the tool row (the current colour swatch,
  "tool · colour · detail", and **Options**, which opens SH-02) (designer addition 4). **The
  detail** (cycle 64): the thickness for the Pen ("Pen · Red · Medium"); the opacity for Highlight
  ("Highlight · Yellow · 40% opacity"); Underline, Strike-out and Squiggly show their colour only
  (they have no thickness and no opacity, F-44; cycle 64 round 2); colour, thickness and opacity for the Highlighter
  pen ("Highlighter pen · Teal · Bold · 50% opacity"); the Eraser shows its name only (it has one
  mode, F-41); Select shows "Select · tap a mark to change it". **Options for Select and the Eraser**
  (cycle 64; the frame's Options is Select's own, "Options for Select"): unavailable, shown dimmed,
  and a tap or TalkBack gives the reason "This tool has no options". The pages;
  the tools: Select, Highlight, Underline, Strike-out, Squiggly, Pen,
  Highlighter pen and Eraser (MVP). **At 400 dp and wider the 8 tools sit in one row; below
  400 dp they go in two rows of four**: 48 × 48 dp tools in four equal columns, 4 dp between the
  rows, and the bar is 166 dp high, with every tool visible (C2, decided in design round 3). The
  tool order and the TalkBack order are fixed: Select, Highlight, Underline, Strike-out, then
  Squiggly, Pen, Highlighter pen, Eraser. Under 480 dp tall, the compact-height layout applies
  instead. **On a wide window the tools are a rail** (06 rule 6): 480 dp is the window's height, and
  when the system bars leave too little room, **the rail's tool column scrolls**, while Done, Undo
  and Redo stay put (cycle 66). From v1: Note, Shapes, Text box, Tick/Cross/Date. From v2:
  Stamps, Cover and retype, Redact. Later: form-field creation (F-56). Also: which tool is active,
  its current colour, Undo and Redo, and Done. **The top bar** (cycle 71, the lead's decisions on
  the architect's note vRLp; the round-5 frames): **the title is "Annotate"** (not the file name);
  **its second line is the save status line** (04 "The save status line"). **On Compact it is the
  status alone** ("1 change, not saved yet"), the tool being on the active-tool line. **With the
  rail it is the tool and its colour only, then the status** ("Highlight · Yellow · 1 change, not
  saved yet"). **A read-only file with no changes shows "Read-only · Save becomes Save a copy"**, and
  once there are changes, "N changes, not saved yet"; a document whose earlier changes are held back
  keeps 04's own rules. **Under 480 dp tall there is no top bar** (06 rule 6). The line never comes
  in under a stroke (04 "The save status line"). **No Save button in annotate mode's top bar**
  (cycle 72, the lead's decision on the reviewer's rq-2bde7d8f0fdb): **Undo, Redo and Done only**;
  the person saves after Done, as the frames show. **Under 480 dp tall S-03 shows no status line**
  (cycle 72): it comes back on Done, or when the phone is turned upright; a failed save is kept
  safe on the phone meanwhile (D-03).
- **Actions:** pick a tool; open its options (SH-02); mark, draw and erase; place notes (v1,
  SH-03); select and change annotations (SH-06); two-finger scroll and zoom; undo, redo; save;
  Done.
- **Gets here:** from S-02 (the Annotate row of the Document menu, SH-04). Markup from the selection menu (SH-07) works without
  entering this mode.
- **Leaves:** Done, or system Back (once any sheet is closed), returns to S-02 at the same
  position. Changes stay unsaved until saved.
- **States:** as S-02. Read-only: the tools work, with the hint. Restricted: annotate mode cannot
  be entered; the Annotate row says why. **The Annotate row in the three read-only cases** (cycle 64,
  sharpened for WO-18; a row of the Document menu since 2026-12-09, it was a button in the top bar):
  **a read-only file** (Save becomes Save a copy): shown and usable, the tools
  work with the hint; **earlier changes held back**: shown but **unavailable**, with "Earlier unsaved
  changes can't be shown on this file" on a second line of the row, and spoken ("Annotate, Unavailable.
  Earlier unsaved changes can't be shown on this file"); **restricted by the author** (F-04):
  shown but **unavailable**, with the author's restriction as the reason on that second line; **until Foldmark has read
  what the file allows** (cycle 66, F-04): **unavailable, with no reason shown**, which fails closed,
  **and a tap on the row asks again and keeps the menu open**, so the reason (or the way in) shows without opening
  the menu again; **another file type**
  (F-98): **no row**. **Undo and Redo** with nothing to undo or redo are unavailable, with a
  spoken reason only ("Nothing to undo", "Nothing to redo"), no visible one, as in the frames
  (cycle 64). Cover and retype and Redact show their plain-words warnings on
  first use (F-89, F-79).
- **Features:** F-40, F-41, F-42, F-43, F-44, F-45, F-47, F-48, F-49, F-52, F-56, F-70, F-79,
  F-82, F-84, F-89, F-95.

### S-04 Search (in the viewer) — MVP

- **Purpose:** find text in the open document.
- **Shows:** the search box; options (match case, whole words); the count ("3 of 41") or
  progress; next and previous; a results list with page and snippet; the matches marked on the
  pages, with the current one marked differently, not only by colour.
- **The search results bar at a large text size** (menus round 2, `72ede318`): the count comes
  first. **Where "All results" leaves no room for the count, that button shows only its list
  picture**, and a screen reader still says "All results"; the bar keeps its height. **As a last
  resort the count is drawn smaller, not cut.** **As built** (`SearchUi.kt`): the words are measured
  at 15 sp beside the widest count this search can show, at 18 sp, with the bar's paddings and its
  two step buttons; the count is 18 sp and steps down to 11 sp only when it still doesn't fit.
- **More of search at a large text size** (menus round 3, builder-3's `87961a06`, `tk-270ccc27958e`):
  - **"No results" scrolls,** so its buttons can be reached above the keyboard; they stand side by
    side, or one under the other when they don't fit;
  - **"Match case" and "Whole words" are never cut:** a label that doesn't fit wraps to a second
    line;
  - **"Back to page N" stands clear above the search results bar** (so do the link notice and the
    "Saved as" message, which share its place).
  - **As built** (`SearchUi.kt`, `ViewerScreen.kt`): "No results" is a scrolling column kept clear of
    the system bars and the keyboard, its two buttons in a row that wraps; the two switches are in a
    row that wraps, each at least 40 dp high with 4 dp above and below; the chip stands 8 dp above
    the bar's top edge.
- **The viewer's controls while searching** (menus round 3; builder-3's `e03624f9`,
  `tk-1918aedf7c00`): **no control is left under something that covers it**, so nothing can be
  tapped by mistake, and a screen reader or a keyboard never lands on a control nobody sees:
  - **under a panel that covers the whole page area** (the recent searches, "No results", "no
    searchable text", a search that stopped, in any window; and **on a narrow window, the list of
    results**), the page-number button, "Back to page N", the scrubber and the viewer's messages (the
    link notice, "Saved as") aren't shown. **A message isn't lost:** it waits, and shows when the
    panel goes;
  - **under the search results bar** (a narrow window, with matches and the list closed), the
    page-number button isn't shown: the bar lies over its place. "Back to page N" and the scrubber
    stay, "Back to page N" clear above the bar;
  - **they come back as soon as nothing covers them:** when search closes; from a panel, when the
    matches come and the bar shows (the scrubber and "Back to page N" then, the page-number button
    when the bar goes); on a wide window the list of results stands beside the page and hides none of
    them;
  - **while a panel covers the page area, nothing under it is reachable by a screen reader or a
    keyboard, the page text included**, nor the link notice and the "Saved as" message: TalkBack
    never reads what the person can't see (the lead's decision, `tk-737473b68114`; builder-3's
    `tk-378d0abb9683`, merged as main `20faf158`);
  - Ctrl+G still opens Go to page from the viewer.
  - **As built** (`ViewerState.underSearchPanel`, set in `MainActivity.kt` while search is open and
    either no matches are shown or, on a narrow window, the list of results is open; and
    `ViewerState.resultsBarTopPx` for the bar): while `underSearchPanel` is true, `ViewerScreen.kt`
    draws **none of the floating stack** (the page pill, "Back to page N", the link notice, "Saved
    as") and no scrubber. The messages stay in `ViewerState` and show when the stack comes back. **The
    page list leaves the accessibility tree** (`clearAndSetSemantics { hideFromAccessibility() }` on
    the list), so its pages and their text aren't read. While the bar stands, only the page pill isn't
    drawn.
- **Actions:** type, next, previous, open the list, tap a result, change options, clear, close.
- **Gets here:** from S-02 (Search, Ctrl+F); "Search for this" in SH-07.
- **Leaves:** close, or system Back, returns to S-02 at the current result. The jump-back control
  (F-12) offers a return to where the search started. A second system Back closes the document,
  as the Back rule says.
- **States:** Empty: a hint, then "No results". Loading: progress, with results usable already.
  Error: "This document has no searchable text". Other states: as S-02; search works on read-only
  files.
- **Features:** F-30, F-82, F-95.

### S-05 Page organiser — v1

- **Purpose:** rearrange the pages of the open document.
- **Shows:** a grid of page pictures with numbers; the selection and its count; the actions for
  it; Undo, Redo; the unsaved marker.
- **Actions:** select (one, many, all, a range); drag to reorder or "Move to..." (F-60); rotate
  (F-61); delete (F-62); insert blank (F-63, D-09); extract or split (F-65, D-08); duplicate and
  copy (v2, F-68); page numbers and watermark (later, F-69); undo, redo; save; Done.
- **Gets here:** SH-04 "Organise pages"; SH-01 "Edit pages".
- **Leaves:** Done, or system Back, returns to S-02 at the focused page.
- **States:** Loading: pictures fill in. Error: a page that cannot be drawn shows a placeholder but
  can still be moved or deleted. Damaged or repaired: works, and saves as a copy (F-05). Very
  large: stays responsive; long operations show progress. Read-only: works, and saves as a copy.
  Restricted: unavailable, with the reason. After a delete, the Undo message also says when links
  and bookmarks to the deleted pages were removed: "2 pages deleted. Links and bookmarks to them
  were removed." (F-62).
- **Features:** F-45, F-60, F-61, F-62, F-63, F-65, F-68, F-69, F-70, F-82, F-95.

### S-06 Settings — MVP

- **Purpose:** change the app's behaviour ([10-settings.md](10-settings.md)).
- **Shows:** grouped settings with current values; clear recent files; delete saved signatures;
  delete drafts; reset all.
- **Actions:** change any setting; clear lists (confirmed first, because these cannot be undone).
- **Gets here:** from S-01 or SH-04. **Leaves:** Back. Changes apply at once.
- **States:** not applicable.
- **Features:** F-03, F-16, F-17, F-20, F-24, F-51, F-58, F-80, F-84, F-90, F-99.

### S-07 Signing pad — MVP

- **Purpose:** create a signature or initials.
- **Shows:** a drawing area with a baseline; **Type** (type a name, shown in the bundled
  signature font, F-55); Clear; Undo stroke; "Save this signature for next time"; an **inline
  note** that this is a picture of a signature, not a certificate signature (Q-18); Done;
  Cancel.
  From v1: Import picture (F-59).
- **Gets here:** SH-08 "New signature", or Settings. **Leaves:** Done or Cancel.
- **States:** Empty: "Sign here", or in Type mode "Type your name". A letter not in the font
  shows in a fallback font, with a note. Error: if saving the signature for reuse fails, it is
  still placed, and the user is told.
- **Features:** F-51, F-55, F-59.

### S-08 Merge documents — v1

- **Purpose:** combine several PDFs into a new one.
- **Shows:** the files in order, with name, page count and lock; the total; Add files; Merge.
- **Actions:** add (X-01, several at once); reorder; remove; unlock (D-01); Merge (X-02); Cancel.
- **Gets here:** SH-04 "Merge with other files". **Leaves:** the new file opens in S-02; Cancel
  asks first if files were added.
- **States:** Empty: "Add at least two files". Loading: progress, and Cancel leaves no file.
  Error: per-file errors are shown on that file. Very large: warns if the result may not fit in
  free space.
- **Features:** F-64.

### S-09 Help and about — MVP

- **Purpose:** help, privacy, version, shortcuts, licences and source code.
- **Shows:** help topics (open, with its "Other kinds of files" item (F-98, cycle 65), read, with its "Smooth scrolling" item (NFR-14, cycle refresh-rate), search, annotate, sign, save and recover (with the wording rules in F-87), what a drawn
  signature is, cover and retype versus redaction, XFA not supported); the privacy statement; the
  version; the keyboard shortcuts (v1, F-85); all licence notices; **the link to the source code
  and the licence line "GNU Affero General Public License 3.0 or later"** with its full text (F-87, OD-19); at the foot, the publisher's illustration (decorative, hidden from
  TalkBack) and **"Made by TwoRabbitsSoftware"**. There is no "Report a problem".
- **Gets here:** S-01 or SH-04. **Leaves:** Back.
- **States:** works offline. The source link needs a browser and a connection, and says so.
  **The source link is** `https://github.com/TwoRabbitsSoftware/foldmark` **from the start**; the repository moves there before the first
  public test release (F-87, OD-18, cycle 44).
- **Features:** F-85, F-87.

### S-10 Text view — v2

- **Purpose:** read the current page as plain text at the phone's font size (F-22). Later:
  reflow (F-23); v2: read aloud controls (F-34).
- **Shows:** the page text; the page number; next and previous; a one-time note that tables may be
  out of order.
- **Gets here:** SH-04 "Text view". **Leaves:** Back, to S-02 at the last page shown.
- **States:** Empty: "This page has no text".
- **Features:** F-22, F-23, F-34.

### S-11 Folder library — v2

- **Purpose:** browse PDFs in granted folders (F-08).
- **Shows:** the folders; inside one: sub-folders and PDFs with name, size, date, picture; sort
  and filter.
- **Actions:** add a folder (X-01 in folder mode); remove; open; refresh; sort.
- **Gets here:** S-01. **Leaves:** Back, or open a file.
- **States:** Empty: "Add a folder", or "No PDFs in this folder". Error: "Access to this folder has
  ended", with Grant again or Remove. A note explains which folders Android does not allow
  [P §4.1].
- **Features:** F-08.

### S-12 Create PDF from images — v2

- **Purpose:** build a new PDF from photos (F-66).
- **Shows:** the chosen images in order; page size (fit image, A4, Letter); margins; the output
  name; Create.
- **Actions:** add images (the system photo picker); reorder; rotate; remove; Create (X-02).
- **Gets here:** S-01 "Create PDF". **Leaves:** the new PDF opens in S-02; Cancel asks if images
  were added.
- **States:** Empty: "Add images". Loading: progress. Error: per-image errors.
- **Features:** F-66.

### S-13 Camera scan — later

- **Purpose:** photograph paper pages into a PDF (F-67).
- **Shows:** the camera view; the detected edges; captured pages; Done.
- **Gets here:** S-01 "Scan". **Leaves:** to S-12 with the captured pages.
- **States:** Camera permission denied: why it is needed and how to allow it.
- **Features:** F-67.

---

## Sheets and panels

### SH-01 Navigation panel — MVP (Contents); v1 (Pages, Bookmarks, Annotations)

- **Shows tabs:** Contents (F-14); Pages (v1, F-13); Bookmarks (v1, F-21); Annotations (v1, F-46);
  Attachments (later, F-91). The current entry is marked.
- **Actions:** jump; expand and collapse; add, rename and delete bookmarks; filter annotations;
  "Edit pages" opens S-05.
- **Gets here:** from S-02 or S-03. **Leaves:** a jump closes it on Compact windows. On Medium and
  wider windows it may stay as a side pane (06). Back closes it.
- **Contents and Bookmarks in 0.9.3** (F-21, cycle vc4-reading), **for PDFs and fixed-page files only**
  (a flowing file keeps today's panel and its spoken name "Contents"): two tabs; the top bar's Contents
  button opens the panel, spoken "Contents and bookmarks", on the tab last used while the app runs.
  The Bookmarks tab: a button "Bookmark page *n*" at the top, the rows in page order, each with
  More options (Rename, D-19; Remove). Pages and Annotations stay v1.
- **States:** Empty per tab ("No contents list in this document", "No bookmarks yet", "No
  annotations"). Loading: progress on large files. **One entry only** (Contents; the operator's decision,
  2026-11-19; low priority, not an MVP blocker; cycle 52): no "You are here" mark, and the line
  "This file's contents list has only one entry. Use the page handle on the right to move through it."

### SH-02 Tool options — MVP

- **Shows:** only the options that apply to the active tool (colour with names, thickness,
  opacity; size for text boxes, fill for shapes), and a preview.
- **Gets here:** from S-03. **Leaves:** close, Back, or starting to draw.
- **Features:** F-41, F-44, F-47, F-48.

### SH-03 Note editor — v1

- **Shows:** the text, author, date; replies, read-only in v1 and writable in v2 (F-39).
- **Actions:** type; Done; Delete; colour.
- **Gets here:** placing a note; tapping a note marker; Comment in SH-06.
- **Leaves:** Done or Back saves into the document's changes. Empty notes are removed.
- **Features:** F-39, F-42.

### SH-04 Document menu — MVP

- **Shows:** **Annotate (S-03), the first row** (the operator's change, 2026-12-09: it was a button in the top bar; it
  enters annotate mode and closes the menu; its states are those of S-03 "States"); Save a copy (F-71); Share (SH-05); **Bookmark this page** (F-21, 0.9.3; on a bookmarked page it reads
  **Remove bookmark**; unavailable, with its reason, at 500 bookmarks; absent for a flowing file); **Zoom**: zoom out (−), Fit width ↔ Fit page,
  zoom in (+) (designer addition 3). Tapping − or + **keeps the menu open** and announces the new
  zoom ("150% of fit width"), so zoom can be changed step by step without pinching. **For a flowing
  file (F-98, when possible): Text size,** A− and A+, which keep the menu open and announce the new
  size ("Text size 115%"); steps 80% to 200%, default 100%. **The ends of a range** (cycle 65, the lead's decision on
  the WO-28 reads; one rule for Zoom and Text size): **at its smallest step − (or A−) is unavailable,
  and at its largest + (or A+) is**, dimmed and spoken, with the reason "Smallest zoom" / "Largest
  zoom" and "Smallest text size" / "Largest text size". **For any file that isn't a PDF,** only
  the rows that apply are shown, **Save a copy included** (cycle keep-a-copy: it keeps the file's bytes,
  F-71, F-98). **Save a copy is a row for every document, except one whose earlier changes are held back** (there the row isn't shown, as Save isn't; F-71). The row is built with cycle keep-a-copy, in the menu's first slot (`DocumentMenuRowId.SaveACopy`). **Two pages: Off · Automatic · Always** (F-19,
  after production; cycle side-by-side), shown when the page area is at least 600 dp wide. **Page colours: Normal · Dim · Night** (F-20, vc1
  by the operator's decision of 2026-12-06; cycle night-reading): choosing one keeps the menu open; **no line of words says what is
  chosen** (the operator's change, 2026-12-09: "The page brightness/color selection doesn't need the string that says what's
  selected": the chosen button already shows it, selected and with its border). **A screen reader still announces it**
  ("Page colours: Night", and "(pictures: Dim)" for a picture file or a comic archive, where Night is shown as Dim), from a live
  region that draws nothing; it is the same setting as in S-06. Then
  Settings; Help. From v1: Print (F-74), Organise
  pages (S-05), Rotate this page (F-61), Merge (S-08), View options (SH-12), Properties (D-10),
  Pin (F-07), Reset form (F-57). From v2: Text view (S-10), Read aloud (F-34), Password (D-13,
  F-78). Later: Recognise text (F-33). Also Discard changes (D-11), which v1 renames "Revert to
  last saved" and joins with "Restore the original" (F-29). From v1, the file itself: Rename,
  Duplicate, Delete file (F-28, D-18), and "Keep the original when saving" (F-36). Unavailable
  items show why.
- **Gets here:** from S-02, S-03, S-05. **Leaves:** an action, or Back.
- **Features:** F-07, F-09, F-19, F-20, F-21, F-22, F-28, F-29, F-33, F-34, F-36, F-57, F-61, F-71, F-72, F-74, F-78.

### SH-05 Share and export — MVP

- **Shows:** "Share with changes" and "Share original" when there are unsaved changes. While a
  save is pending, "Share original" becomes **"Share the old version"** (from the backup), or is
  unavailable with "The file may be incomplete. Share with changes, or finish saving first." (F-73, INV-1). **While the document is
  read-only** (cycle 37): "Share original" (or the old version) stays, and "Share with changes" is shown as unavailable with
  "Earlier unsaved changes can't be shown on this file, so they can't be shared yet." From v1:
  Print (F-74). From v2: Make permanent (F-53), Reduce size (F-77, D-14), Export pages as images
  (F-75), Export text (F-93). Later: Export annotations (F-38).
- **Gets here:** SH-04, or Share in S-02. **Leaves:** to X-03 or X-04, then back to the viewer.
- **States:** Loading: "Preparing file". Error: "Could not prepare the file", with the reason.
- **Features:** F-38, F-53, F-73, F-74, F-75, F-77, F-93.

### SH-06 Annotation actions — MVP

- **Shows:** what is selected (type, colour name, author, date; **the author line is left out
  when there is none**, cycle 64; a mark Foldmark makes carries the author name set in Settings (10),
  none while it is blank, the default, never a name taken from an account (09); **a mark with no
  date shows no date line**, cycle 64 round 2); Colour; Comment (v1); Copy; Delete. **No Thickness in the MVP**
  (cycle 64, as in the frame). Unavailable items show why, **except Copy until Foldmark has read what
  the file allows: unavailable, with no reason shown** (cycle 66, F-04). **A typed signature or
  another app's mark keeps the date it had** when it is moved or resized (F-43, cycle 66). **Another
  app's mark is one of a kind Foldmark doesn't make** (a note, a stamp, free text); **another app's
  highlight or ink stroke gets its date** when it is changed (cycle 67). **Delete** shows a short **"Mark
  deleted"** message with **Undo**, as well as the top bar's Undo (cycle 64). **Colour** opens the
  family's eight colours (the Pen's for a Pen stroke, else the markup colours), **each a 48 dp touch
  target**: one row when the card is at least 384 dp wide inside, else **two rows of four**, as the
  tool row (narrow-360: at 360 dp eight in one row were 41 dp targets).
- **Gets here:** tapping an annotation **in S-03 or in S-02** (cycle marks-in-reading; cycle 64 had
  S-03 only), SH-07's "Change mark", or "Marks on this page" (TalkBack and the keyboard). **In S-02 it
  adds "Edit in annotate mode"** for a mark that can move (F-43). A link or a form field under the
  tap comes first (F-43's order). **Leaves:** tap elsewhere, Back, an action, or
  **choosing a tool other than Select**, which lets go of the selected annotation (cycle 64). **A move
  or a resize** is applied only at the lift; any cancel leaves the annotation where it was
  (F-43).
- **Features:** F-43.

### SH-07 Text selection actions — MVP

- **Shows:** Copy; Highlight; Underline; Strike-out; Squiggly; Search for this; Share text;
  Select all on page. **Change mark**, when the long-pressed word lies in a mark (cycle
  marks-in-reading, F-43): it selects that mark, with SH-06. **Look up** (F-35, 0.9.3), right after Search for this: one row for every app that takes text, which
  opens SH-13; unavailable, with its reason, when no app takes text, when the author restricted
  copying, or over 5,000 characters. From v1: Add note. **Until Foldmark
  has read what the file allows, Highlight, Underline, Strike-out and Squiggly are unavailable, with
  no reason shown**, as Annotate is (F-04, cycle 67).
- **Gets here:** long-press on text. **Leaves:** an action, tap elsewhere, Back, **or choosing a
  drawing or marking tool, which clears the selection** (F-31, cycle 58). **A tap on a form field is
  a tap elsewhere** (cycle 70): it closes the selection and makes the field active (F-50). **Only the reader's choice
  clears it** (cycle 64): a tool chosen from the tool row, the rail or a keyboard shortcut. A tool
  the app switches to on its own doesn't.
- **Where the card is** (cycle 58, the lead's decision): **docked at the edge of the page area away
  from the selection, clear of the handles.** It **never lies on a handle,** stem or knob: when its
  edge would, it goes to the other edge, and when both are taken, to a place between them (or beside
  them) where it touches no handle. **A selection of several lines** that takes both edges keeps this
  place "between the two handles" (the lead's decision, `tk-dc4a89396be6`). **On a short window**
  (cycle selection-menu-short, `tk-6d1e9f642ae4`, builder-3's fix `5d506e61`; the Galaxy S9 of the
  cloud lab's day 6, where the page strip between the search bar and the keyboard is short):
  - **when the handles take both usual places and nothing between them is free,** the card may also
    use **the room kept for the page-number pill**, down to the search results bar (or, without one,
    the bottom edge of the page area). A pill under the card is a smaller loss than a handle;
  - **when the whole card fits nowhere,** it is **cut** to the larger free space **wholly above or
    wholly below the selection** (no handle and none of the selected lines in it; the edge away from
    the selection when both are the same). **Its rows scroll**, and a thin **scroll mark** along the
    card's side shows how much is hidden and where, so the card never looks whole while actions are
    hidden.

  **The one exception** (cycle 58 round 2, the reviewer's MIN-1 in rq-794080944b10; the lead's
  decision; narrowed by cycle selection-menu-short): **When no place is free and not even one row
  fits (a window too short for the card and both handles), the card stays docked at the edge away
  from the selection. Scrolling the page moves the handle out from under it, because the card is fixed
  to the window, not to the page.** (A phone held sideways, with a selection from near the top to near
  the bottom.) On a half-open fold it **stays inside the page pane**, never across the fold (06).
  This replaces "near the selection" for the MVP, and closes WO-16's known difference ("docked at
  the top or the bottom, not beside the selection", `wo16-evidence/README.md`).
- **As built** (`5d506e61`, `SelectionMenuPlacement.kt`; values in dp): the card stays 44 from any
  handle, which counts as a whole (from the top of its line's end to the middle of its knob); docked
  8 below the top edge or 8 + 64 (the pill's room) + the search bar's height above the bottom edge;
  the pill's room may be given up down to 8 + the search bar's height; the card is cut to no less than
  **one whole row at the phone's text size, and never less than 64** (menus round 2, `946d70ea`; it
  was a fixed 64, one row of 48 and its padding). **The row is the first line's tallest action**
  (menus round 3, `87961a06`), so a label that wraps to two lines makes the row, and the shortest
  card, taller. The order of places: the edge away from the selection, the other
  edge, between or beside the handles (nearest the first edge), lower into the pill's room, the cut
  card, and then the exception. The place isn't changed while a handle is dragged.
- **SH-07 and SH-06 are never shown together** (cycle 58, as WO-18 builds it (`6f2aee96`, the two
  selections exclude each other); lesson `two-bottom-docked-selections-must-exclude-each-other`): selecting text lets go of a selected
  annotation, and selecting an annotation clears the text selection, so the two cards never stack
  at one edge.
- **Features:** F-31, F-35, F-40.

### SH-08 Signature picker — MVP

- **Shows:** saved signatures and initials; New signature; Manage. Later: certificate signing
  (F-54).
- **Gets here:** Sign, or tapping a signature field. **Leaves:** picking, or Back.
- **States:** Empty: goes straight to S-07.
- **Features:** F-51, F-54.

### SH-09 Go to page — MVP

- **Shows:** a number field with the page count. **Gets here:** tap the page indicator (the 32 dp page pill, with a 48 dp touch area; spoken name "Page N of M. Go to page", C4), or Ctrl+G.
- **Has:** Go, and First page, "Back to page N" (while a jump can be undone) and Last page. These
  three stand side by side in equal shares, their labels wrapping; **when side by side a label would
  break inside a word or need more than two lines** (a 360 dp phone at 200% text), **they stand one
  under the other, full width, at least 48 dp high** (narrow-360). In a wide sheet at a normal font
  size they share the field's row.
- **States:** Error: out of range, with a message; the sheet stays open.
- **Features:** F-12.

### SH-10 Form choice list — MVP

- **Shows:** the choices of a drop-down or list field and the current choice; several ticks if the
  field allows them; a text entry if it allows its own value. **A radio group reached with Next**
  (the form bar) **opens SH-10 too**, its buttons as the choices (cycle 70).
- **Features:** F-50.

### SH-11 File actions — MVP

- **Shows:** Open; Pin or Unpin (v1); Share; Properties (v1); Remove from list. From v1, the
  file itself: Rename, Duplicate, Delete file (D-18), each only where the provider allows it
  (F-28).
- **Share** (cycle 37, from the architect's LOW-3 and NIT-2 in rq-a453624611e1): Home has no open document, so it offers
  no "with changes" choice. **A clean or unsaved file: "Share the saved file"** (the same as SH-05's "Share original": the
  file as last saved). **A file with a pending save: "Share the old version"**, from the backup, **checked at the tap**
  (the backup's hash against the record; reading a whole backup for every row would be too slow), or, when it doesn't
  match, a dialog with the reason: "The file may be incomplete, because a save did not finish. Open the file to share it
  with changes, or to finish saving first." Never the file at its place while a save may be pending (F-73, INV-1).
- **Find file** (cycle 38, F-03 "One document per file"; cycle 40: **the refusal is only for a Find file that would
  move a document**): an entry with unfinished work is moved onto the picked file. Onto a file that already has a
  document, a clean one is retired and the moved document takes the file; one with unsaved changes, a pending save or a save note that can't be read makes Find file refuse,
  with "This file already has unsaved changes or an unfinished save in Foldmark. Open it from Home to finish them first." Nothing moves then. **An entry with nothing unfinished moves
  nothing:** Find file opens the picked file's own document, even if that one has unsaved work, and drops the old
  entry (unless the picked file gives that same document); nothing is refused. **Open** opens the entry's own
  document, not whatever its address gives.
- **A recovered entry** (cycle 41, technical-approach §5 step 4 rule 4): a document folder that nothing names any
  more, but that holds a working copy, is shown on Home as a recovered entry, never deleted by a clean-up, because it
  may be the app's only copy of the file. **"Nothing names it" is rule 4's: no registry entry file names it, readable
  or not, and no list entry names its id** (cycle 42, the reviewer's NIT-1 in rq-9c9775348a6e), so a list entry
  without a registry entry shows as the ordinary entry, not a second, recovered one. Its name is the PDF's title,
  else "Recovered document" and its date (ESTIMATE). **When its ledger holds entries after its latest mark, it is
  shown as "Recovered, with unsaved changes"** (cycle 42, MIN-2). Its file's address was lost, so it offers **Save a
  copy** and **Remove**:
  - **Save a copy writes the working copy with its unsaved changes applied:** it opens from the working copy with the
    ledger replayed, and runs F-70's Save a copy, the same path;
  - **Remove** asks first: "Remove this recovered document? This deletes Foldmark's copy of it (*size*). The file
    itself, if it still exists elsewhere, isn't touched." With unsaved changes, it names them: "Remove this recovered
    document and its *N* unsaved changes? This deletes Foldmark's copy of it (*size*). The file itself, if it still
    exists elsewhere, isn't touched." Remove / Cancel (Cancel is the default; ESTIMATE wording; cycle 42, NIT-2).
  - **When its notes can't all be read** (cycle 46, the lead's decision on the architect's MIN-1 in rq-9f47c4976a52):
    for a recovered entry whose edit ledger can't be trusted, or whose save note is damaged, **only Save a copy is
    offered at first**, with a reason that is true: "Foldmark couldn't read all of this document's notes, so it can
    only be saved as a copy for now." (ESTIMATE wording). **Once a Save a copy of it is confirmed intact by its
    read-back, Remove is offered too**, and its question says so: "Remove this recovered document? Foldmark couldn't
    read all of its notes. This deletes Foldmark's copy of it (*size*). Your copy is safe in *copy name*. The file
    itself, if it still exists elsewhere, isn't touched." Remove / Cancel (Cancel is the default; ESTIMATE wording).
    **The confirmed copy is remembered after the app is closed** (cycle 47, the reviewer's NIT-1 in
    rq-51b4b6bba29a): **the confirmation and the copy's name are kept inside the recovered folder** (cycle 48, the
    architect's W-1 in rq-00852cbacc05: they go with it to `docs-trash/`), so Remove, and its question naming the
    copy, are still offered after a restart. **The copy's name is the one it had when it was saved; a later rename
    isn't followed** (cycle 48, the reviewer's NIT-2 in rq-761fb857dacd). A recovered entry's Save a copy writes its
    temporary copy outside the recovered folder (technical-approach §5 step 4, rule 4);
  - **A protected recovered copy** (cycle 46): **Save a copy asks for the password with D-01's form**, then writes
    the copy **with its protection kept** (A-12). **Cancel writes nothing.**
- **Gets here:** long-press or "more" in S-01 or S-11. "Not available" entries offer only Find file
  and Remove. Shared copies offer Remove from list, but not Delete file. An entry with a pending
  save offers neither Remove from list nor Delete file, with the reason (INV-1).
- **Features:** F-03, F-07, F-28.

### SH-12 View options — v1

- **Shows:** Fit width or Fit page (F-11); continuous or page by page (F-18); two-page spread Off
  / Automatic / Always, and Cover page alone (F-19); page theme Normal / Night / Sepia (F-20).
  From v2: crop margins (F-26). Later: auto-scroll (F-25).
- **Features:** F-11, F-18, F-19, F-20, F-25, F-26.

---

### SH-13 Look up with — 0.9.3

- **Shows:** the apps that take text (Android's "process text", F-35): each app's icon, the action's
  name, and the app's name under it when different. Shown even when there is one app.
- **Gets here:** Look up in SH-07. **Leaves:** picking an app (the selected words go to it, read
  only, and the selection goes); Back or a tap outside, which sends nothing and keeps the selection.
- **States:** "Couldn't open *app*." when the picked app can't be started.
- **Features:** F-35.

## Dialogs

| ID | Name | Tier | When it appears | What it must say and offer | Feature |
|---|---|---|---|---|---|
| D-01 | Password | MVP | Opening or merging a protected file; **restore form** after process death | The file name; a password field with show/hide; Open, Cancel; "Wrong password" on failure: the field is cleared and focus stays in it. Restore form: "Enter the password to continue where you left off. Your unsaved changes are kept." Cancel returns home and keeps the draft. **In a short window** (under 480 dp high, 06's compact height: a phone held sideways), on every Android version, Android 10 included: the app's title bar gives way while D-01 shows, the field is scrolled to the top of the room before the keyboard comes, and the explanation is drawn under the field and its buttons but still read first (TalkBack reads the title, the explanation, the field, then the buttons). Only the card's wait for the keyboard to settle is Android 11 and later, where the keyboard slides in (tk-35fd466e3ad3) | F-04 |
| D-02 | Unsaved changes | MVP | Leaving a document with unsaved changes | Save / Save a copy / Discard / Keep editing (Save a copy only, for read-only files). While a save is pending, Discard drops only the edits made after Later, never the kept new version or the backup (INV-1). From v1: a "Keep the original" choice on the first save of a file (F-36) | F-72, F-36 |
| D-03 | Recover changes | MVP | Opening a document that has a draft (entries after its latest saved mark; changes a save already put into the file are never asked about, technical-approach §4) | When the changes were made; **Restore** / Discard / Cancel. If the file **changed elsewhere** since the draft was made: **Restore as a copy** / Discard / Cancel, and Restore over the changed file is **not offered** (lead decision, design round 2). **Discard in the changed form reopens the document from the user's file as it is now** (a fresh working copy; cycle 46). If the app **can't tell** whether the file changed, D-03 uses the changed form (Restore as a copy). Cancel (also Back or a tap outside) keeps the draft and opens nothing | F-72 |
| D-04 | Cannot open | MVP | A file cannot be opened | The reason in plain words (not a PDF, damaged, empty, not found, no access; for another file type, the type named: "Foldmark can't open this *type* file.", with the badge's word, except Image: "Foldmark can't open this picture.", F-98, cycle 65; also **a picture that opens but whose only page can't be drawn**, cycle 66); Close. When the file was opened from Home (S-01), **Pick another file** is the main action and Close stays (lead decision, design round 2). XFA files are **not** refused; they open with the XFA notice (F-50) | F-01, F-05, F-98 |
| D-05 | Read-only file | MVP | First edit in a read-only or repaired file, and on Save | "Changes can't be saved into this file because *reason*. You can save a copy." Save a copy / Keep editing. For a **repaired** file the reason is the repaired warning: "This file was damaged and has been repaired for viewing. To keep the original safe, changes are saved as a copy. Some content may be missing from the copy." | F-02, F-05, F-70, F-71 |
| D-06 | Open link | MVP | Tapping a link: web links while the setting is on ("Ask before opening web links", on by default); mail and phone links always (cycle 50, F-15) | The full address; Open / Cancel. In a short window (a phone held sideways) the words and the address scroll, and Open and Cancel stay on the screen under them (narrow-360) | F-15 |
| D-07 | File changed elsewhere | MVP | Saving when the original changed since it was opened, or when the app can't tell | Save a copy / Overwrite / Cancel, with "Overwrite will remove the other changes". **"Can't tell" form**, when the provider reports no size or modified time and no checksum is possible: "The app can't tell whether this file was changed elsewhere", with the same choices. **Restore form**, when the check runs for D-17's Restore the old version: the title "This file was changed elsewhere" and the lines "Another app changed "*name*" after the last save stopped. Restore anyway puts the old version back over it and removes the other app's changes." and "Save a copy… keeps your newer version as a new file. Cancel goes back to the earlier choices." The buttons are stacked with the safe choice first: **Cancel** (the default, filled; also Back; it returns to D-17) / **Save a copy…** (of the kept new version) / **Restore anyway** (danger style: it puts the old version back over the other app's version) (R3-2, design round 3) | F-70 |
| D-08 | Extract or split | v1 | Extract or Split in S-05 | Range, or "every N pages"; output names; Extract / Cancel | F-65 |
| D-09 | Insert blank page | v1 | Insert in S-05 | Before / After; size; how many; Insert / Cancel | F-63 |
| D-10 | Properties | v1 | From SH-04 or SH-11 | The facts in F-09; Copy; Close. Edit (v2, F-94) | F-09, F-94 |
| D-11 | Discard changes | MVP | Discard in SH-04. From v1, also Revert to last saved and Restore the original | "Discard all unsaved changes? This can't be undone." Discard / Cancel. **While a save is pending** (after D-17's Later or S1; K31, tk-0976f04f4652): "Discard the changes made since the unfinished save? This can't be undone." Discard / Cancel, because the changes inside the kept new version are not discarded by it. **The SH-04 row** is unavailable, with its reason under it, when a Discard would drop nothing: "There are no unsaved changes", or, while a save is pending and nothing was changed since it, "Changes from the unfinished save stay until it's finished". It is not shown for another file type, and it is shown while earlier changes are held back. v1 forms: "Revert to the last saved version?" and "Restore the original from before your first save? This replaces the file." | F-72, F-29 |
| D-12 | Restricted by author | MVP | Tapping a restricted action | Which action, and that the document's author set the restriction; OK | F-04 |
| D-13 | Password protection | v2 | Password in SH-04 | Add, change or remove; new password twice; the warning that a lost password cannot be recovered | F-78 |
| D-14 | Reduce file size | v2 | Reduce size in SH-05 | The current size; options (lossless, and smaller pictures if the spike proves it); the result size; Save a copy | F-77 |
| D-15 | Apply redaction | v2 | Applying redactions | "This permanently removes the marked content. It cannot be undone after saving." Apply to a copy / Apply / Cancel | F-79 |
| D-16 | About drawn signatures | MVP | The first time the user signs (drawn or typed) | "This places a picture of your signature. It is not a certificate-based digital signature." OK, with Learn more (S-09) | F-51, F-55 |
| D-17 | The last save did not finish | MVP | Opening a file whose copy over the original was interrupted | "The last save of *name* did not finish. Your changes are safe." The info box depends on the situation (the design's D-17 table): if the copy never started, the file is still the version saved at *time* and the newer changes are kept on this phone; if the copy **had started** (the **"copy started" form**, also used after S1 in F-70): "The file may be incomplete. Your complete new version is safe on this phone." **Finish saving** / **Save a copy** / **Restore the old version** / **Later**. **Restore the old version is offered when the file still matches the pre-copy record** (the copy never started writing; once a read-back confirms the file intact as the old version, Restore deletes the kept new version) **or when the backup of the original is intact** (Restore runs the changed-elsewhere check, writes the backup back, and deletes the kept new version only once the read-back has confirmed it intact). It is unavailable, with a reason, only when neither holds: "The file was partly overwritten by the interrupted save, and the backup of the old version can't be used, so the old version can't be restored here. Save a copy keeps your work." **If the file is there but can't be read (the app can't confirm the old version)** and the backup can't be used (cycle 45, NIT-1; a file that can't even be described is one the app can't reach, which is the "Not available" form): "The app can't confirm that the old version is still intact, so it can't be restored here. Save a copy keeps your work." Restore asks first, in the style of D-11: "Restore the old version of *name*? Your newer changes will be deleted." Restore / Cancel. **Back or a tap outside means Later**, the safe default. **Save a copy** here writes the new file only: the backup, the journal and this dialog stay for the original (NEW-1, INV-1). **"Not available" form** (MIN-3), when the file is gone or can't be reached: "This unfinished save holds *size* on this phone. The file can't be found, so the save can't be finished here." **Find file** (the default, filled: it only opens the system picker and writes nothing; once the file is found, the normal D-17 and its checks apply) / **Save the new version as a copy** / **Save the old version as a copy** (if the backup's hash matches) / **Later** (also Back and a tap outside) (design round 4); once a copy of the new version is confirmed intact, also **Remove this unfinished save**, which asks: "Remove the unfinished save of *name*? This deletes the newer version and the backup of the old version kept on this phone (*size*). Your newer version is safe in *copy name*." Remove / Cancel (Cancel is the default) **Finish saving** first runs the same "changed elsewhere" check as Save (F-70): if the file was changed elsewhere, or the app can't tell, **D-07** appears (in its normal or "can't tell" form) **before anything is written**. **Later** opens the document from the kept new version, marked unsaved; the original is not shown until the save is finished or the old version is restored **The can't-tell form** (cycle 28, WO-2 round 3): when the save journal can't be read, D-17 shows "An unfinished save can't be read", the body "The note about the last save is damaged, so the app can't tell whether a save was left unfinished. Nothing was deleted and nothing was changed in your file. Save a copy keeps your work as a new file.", and **Save a copy** / **OK**. **The way out** (cycle 29): once a Save a copy is confirmed intact by its read-back, **Remove this unfinished save** is offered too; nothing else is offered. **Its confirmation** (cycle 30, from the reviewer's MIN-2), in the "Not available" form's words: "Remove the unfinished save of *name*? This deletes the damaged note, the newer version and the backup of the old version kept on this phone (*size*). *name* itself may be incomplete. Your newer version is safe in *copy name*." Remove / Cancel (Cancel is the default). The confirmed copy and the open document's working copy keep the newest complete version; Remove never deletes them. **While the document is read-only** (cycle 31): no Save a copy can be made of it, so the can't-tell form shows **OK** only, with the line "You can save a copy once this document can be edited again.", and "can't tell" stays until WO-11's D-03 ends the read-only state. **Finish saving is not offered when the backup is missing or doesn't match** ("the backup of your original is missing"; cycle 45, the lead's decision on the reviewer's MIN-1 in rq-d2d28e4c00b0: Finish saving needs an intact backup, so a failed copy always has something to put back). **So whenever Restore is unavailable, Finish saving is not offered either**, and both reasons name only Save a copy. **While the document is read-only** (cycle 28, from the reviewer's NIT-2): D-17 offers no action that swaps or writes the open document, so **Finish saving, Restore the old version and Later are not offered**; what stays is **Save a copy** (of the kept new version, not of the open document), **Save the old version as a copy** (when the backup is intact), **Find file**, and, in the "Not available" form, **Remove this unfinished save** under its own rules. **The copy-finished situation while read-only** (cycle 32, the lead's decision on the reviewer's MIN-2 in rq-08788ebef400): when the user's file reads back as the new version, start-up Match stays off while read-only, and the info box says "Your file holds the new version. It couldn't be switched to here." in place of the "may be incomplete" text; only the copy-out actions are offered, **Save a copy** (of the kept new version) and **Save the old version as a copy** (when the backup is intact). **Find file onto a file that already has a document** (cycle 38, F-03 "One document per file"; **a Find file that would move a document**, cycle 40: D-17's always is, because its document has a pending save): a clean document there is retired and this one takes the file; one with unsaved changes, a pending save or a save note that can't be read makes Find file refuse, with "This file already has unsaved changes or an unfinished save in Foldmark. Open it from Home to finish them first.", and the pending save keeps its old address. | F-70 |
| D-18 | Delete file | v1 | Delete file in SH-04 or SH-11 | "Delete *name* from *place*? This deletes the file itself, not just the list entry. It can't be undone here." Delete / Cancel. Not offered while a save is pending (INV-1) | F-28 |
| D-19 | Name this bookmark | 0.9.3 | Rename in a bookmark's More options (SH-01) | One text field with the current name, at most 80 characters, with a counter; an empty name removes the name. Save / Cancel. Scrolls above the keyboard; Save stays reachable at 200 % text | F-21 |

All dialogs: system Back or tapping outside means the safe choice (Cancel, Keep editing or
Later), never Discard, Delete, Overwrite or Apply.

## System screens (not designed by us)

| ID | Name | Used for |
|---|---|---|
| X-01 | System file picker (open file, several files, or a folder) | F-01, F-08, F-64 |
| X-02 | System save picker (create a file; it never overwrites [P §4.1]) | F-64, F-65, F-66, F-71, F-93 |
| X-03 | System share sheet | F-73 |
| X-04 | System print dialog (v1) | F-74 |
| X-05 | System date picker | F-50 |

## Navigation map

```mermaid
flowchart TD
    Launcher([Phone launcher]) --> S01[S-01 Home]
    OtherApp([Other app / file manager]) --> S02
    S01 -- Open file --> X01[X-01 File picker] --> S02
    S01 -- recent / pinned --> S02[S-02 Viewer]
    S01 --> S06[S-06 Settings]
    S01 --> S09[S-09 Help and about]
    S01 --> S11[S-11 Folder library v2] --> S02
    S01 --> S12[S-12 Create from images v2] --> S02
    S01 -.-> S13[S-13 Camera scan later] --> S12
    S01 -. long-press .-> SH11[SH-11 File actions]
    S02 --> S03[S-03 Annotate mode]
    S02 --> S04[S-04 Search]
    S02 --> SH01[SH-01 Navigation panel]
    SH01 -- Edit pages --> S05
    S02 --> SH04[SH-04 Document menu]
    SH04 --> S05[S-05 Page organiser v1]
    SH04 --> S08[S-08 Merge v1]
    SH04 --> S10[S-10 Text view v2]
    SH04 --> SH05[SH-05 Share and export] --> X03[X-03 Share sheet]
    SH04 --> SH12[SH-12 View options v1]
    SH04 --> X02[X-02 Save picker]
    S02 -- Sign --> SH08[SH-08 Signature picker] --> S07[S-07 Signing pad]
    S08 -- Merge --> X02 --> S02
    S02 -- Back with changes --> D02{D-02 Unsaved changes}
    D02 --> S01
    D02 --> OtherApp
```

The same map as a list, for screen readers:

- The launcher opens S-01. Another app or a file manager opens S-02 directly.
- S-01 leads to X-01 (then S-02), S-02, S-06, S-09, S-11 (v2), S-12 (v2), S-13 (later) and SH-11.
- S-02 leads to S-03, S-04, SH-01 (then S-05), SH-04, SH-05, SH-06, SH-07, SH-08 (then S-07),
  SH-09, SH-10, X-05 and the dialogs D-01 to D-07, D-12 and D-16.
- SH-04 leads to S-05, S-06, S-08, S-09, S-10, SH-05 (then X-03 or X-04), SH-12, X-02, D-10, D-11
  and D-13.
- System Back from S-03, S-04, S-05 and S-10 returns to S-02. System Back from S-02 (with no sheet
  open) returns to S-01 or to the sending app, through D-02 if there are unsaved changes. The
  jump-back control is separate (the Back rule above).

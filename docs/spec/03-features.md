# 3. Features with acceptance criteria

Each feature has:

- **Tier**: MVP, v1, v2 or later (see [02-scope-tiers.md](02-scope-tiers.md)).
- **What** the user can do, and the **rules and limits**.
- **Acceptance criteria**: checks a tester can run.
- **Feasibility**: which engine or library makes it possible, what still has to be proven
  (**SPIKE** refers to the spike plan in [technical-approach.md](technical-approach.md)), and
  whether it works offline.
- **Licence**: whether it fits an app under the GNU AGPL 3.0 or later (`AGPL-3.0-or-later`,
  OD-19). Google Play Services and other closed libraries
  cannot ship in this app. Artifex names Google Play Services and Crashlytics as not
  AGPL-compatible [E S40]. Excluding other closed Google libraries (ML Kit, Firebase) and closed
  ad SDKs is our inference, because Artifex's list is not exhaustive.
- **Where**: the screens, sheets and dialogs from [04-screens.md](04-screens.md).

Source tags: [E Sxx] or [E §n] point to [research/pdf-engine.md](research/pdf-engine.md); [P §n]
points to [research/platform-and-foldables.md](research/platform-and-foldables.md). A claim
without a source tag is either our own design rule or marked ESTIMATE.

Licence words used below:
- **Own code:** our code, under the GNU AGPL 3.0 or later (`AGPL-3.0-or-later`). Fits.
- **MuPDF:** AGPL-3.0, the same licence family as the app. Fits [E S36].
- **Platform:** an Android system API. It is part of the phone, not shipped by us. Fits.
- **AndroidX:** a Jetpack library, Apache-2.0 (ESTIMATE, as builder-1 noted for `androidx.pdf`
  [E §3.2]). Apache-2.0 is generally treated as compatible with AGPL-3.0; the licence review
  (OD-20) confirms it.

General rules for every editing feature (annotate, forms, pages):

- Changes go into the PDF in the standard way so other apps show them. Every annotation we
  write gets an appearance stream (MuPDF `update()`), because other viewers draw that stream.
  **Except free text and typed text** (F-48, F-55): they use our own appearance with the
  embedded bundled font, because `update()` ignores bundled fonts [SE §A3.4]
  [E §5].
- **"The independent checks"** in the acceptance criteria below means the checks the team can
  run now, with tools that share no code with MuPDF:
  1. `qpdf --check` reports no damage (`tools\qpdf`).
  2. A Poppler render (`pdftoppm`, `tools\poppler`) shows the change. Compare it with a render
     of the file without the change. Use `pdftotext` for text and redaction, and
     `qpdf --json` or `pdfinfo` for form values and page counts.
  3. Chrome on the emulator shows it, **if Chrome is on the emulator image** (not confirmed).

  Adobe Acrobat Reader, other installed PDF apps, Google Drive, Gmail and chat apps are **not
  checked until a device is available** (OD-21). The team's emulators have no Play Store, and
  the team may not sign up for accounts. Spike A1 ran the independent checks for every
  annotation type.
- Every change can be undone (F-45) and is never lost (F-72).
- Editing is unavailable, with the reason, when the document's author restricted changes (F-04,
  OD-08).

---

## A. Opening files and the library

### F-01 Open a file from inside the app — MVP

**What:** On the home screen the user taps "Open file", picks a PDF in the system file picker
(X-01), and it opens.

**Rules and limits:**
- The picker is the system one, with type `application/pdf` and "openable" files only, so
  cloud-only (virtual) files that cannot be read as a stream are not offered [P §4.1].
- No storage permission is ever asked for [P §4.1].
- The app takes lasting access to the picked file at once, so it can appear in recent files
  [P §4.3].

**Acceptance criteria:**
- Given home, when the user taps Open file and picks a PDF, then the first page appears and the
  file is at the top of recent files.
- Given the picker, when the user backs out, then home is unchanged, with no error.
- Given a file from a cloud app, then a loading state with Cancel shows until it opens.
- [ ] No storage permission prompt appears, ever.

**Feasibility:** System document picker (`ACTION_OPEN_DOCUMENT`) [P §4.1]. Offline: yes for local
files. Cloud files need the cloud app's own connection.
**Licence:** Platform. Fits.
**Where:** S-01, X-01, D-04.

### F-02 Open from another app or the file manager — MVP

**What:** In email, chat, a browser's downloads or a file manager, the user taps a PDF ("Open
with") or shares it to this app. The viewer opens directly.

**Rules and limits:**
- The app accepts "Open with" (`ACTION_VIEW`) and "Share" (`ACTION_SEND`) for PDFs [P §4.2].
- **Only `content://` addresses are accepted from other apps** (the lead's decision, cycle 11, from the
  reviewer's MIN-6), and **only through the `ACTION_VIEW` and share filters**. **`file://` and
  every other scheme are refused with D-04's wording** (the no-access reason). **Nothing from
  outside can make the app read its own private files**: a `file://` path, even one pointing into
  Foldmark's own folder, is never opened, because the app would read it with its own rights.
- **Foldmark's own authority is refused too** (cycle 13, from the reviewer's NIT-3): once
  Foldmark has a `FileProvider` of its own (Share, F-73, WO-12), **a `content://` address with
  Foldmark's own provider authority coming from another app is refused** with D-04's wording
  (the no-access reason), so another app can't point Foldmark at its own shared files.
- **Debug builds only:** the instrumented tests may pass a `content://` address of the debug
  test provider in a **test-only extra**. It is **never read in the `test` or `release` build
  types**, and **the scheme rule applies to it too** (cycle 12, from the reviewer's MIN-2). A test
  checks that a `test` build ignores the extra.
- Access granted by the other app is **temporary**: it ends when the user leaves our app's task
  [P §4.2]. The app therefore **copies the file into its private storage on arrival** and works on
  that copy [P §4.2][P §4.4].
- Changes to such a file are saved with "Save a copy" (D-05). A **temporary** write grant is
  treated as read-only, because it ends with the task [P §4.2]. Only if the sender gave a
  **lasting** (persistable) write grant does Save write back to the original.
- If there is not enough free space for the copy, the "Low storage" state applies (04): the app
  says how much space it needs, and offers to read the file without editing while the grant
  lasts.
- Unsaved changes in a document that is already open are kept as a recovery draft before the new
  one opens (F-72).
- Back returns to the app that sent the file.

**Acceptance criteria:**
- Given an email with a PDF, when the user chooses this app, then the viewer opens it and Back
  returns to the email app.
- Given another app sends a `file://` address, even one into Foldmark's own private folder, then
  D-04 shows the no-access reason and nothing is read.
- Given another app sends a `content://` address with Foldmark's own provider authority (once
  Share has added the provider), then D-04 shows the no-access reason and nothing is read.
- Given a shared file, when the sender app is closed and the user keeps reading, then the
  document still works (it is a private copy).
- Given a shared file with edits, when the user taps Save, then D-05 offers Save a copy.
- Given edits in document A, when document B arrives from another app, then B opens, and
  reopening A offers to restore the edits (D-03).

**Feasibility:** Intent filters and the copy-on-arrival flow [P §4.2]. **P7 KEPT:** "Open with"
and share reached the app, and the copy kept working after the grant was gone (it goes away when
the app is swiped away) [SP Test 4]. This was started from the shell, not through the Files app's
screens.
Gmail, Chrome downloads and chat apps are not checked until a device is available (OD-21).
Offline: yes.
**Licence:** Platform and own code. Fits.
**Where:** S-02, D-05, D-03.

### F-03 Recent files — MVP

**What:** Home lists recent documents, newest first, each with name, source, last opened,
progress ("page 12 of 80") and a first-page picture.

**Rules and limits:**
- Up to **50** entries (ESTIMATE). The app gives up its access to files that drop off the list.
  An entry with unsaved changes or a pending save never drops off, and keeps its access, because
  Finish saving and Restore need it (INV-1 (technical-approach §5)).
  This keeps it far below Android's limit on remembered file grants, which a non-official
  source puts at 128 on Android 10 and 512 on Android 11 and later [P §4.3].
- Long-press or "more" opens SH-11. "Remove from list" never deletes the file. On an entry
  with unsaved changes it asks first, because the draft goes too; on an entry with a pending
  save it is **not offered**: "Finish saving or restore the old version first" (INV-1).
- If a file was moved or deleted, Android no longer gives access [P §4.3]. The entry stays,
  shows "Not available", and offers Find file or Remove from list.
- Entries with a recovery draft show "Unsaved changes". Password-protected files show no page
  picture. A file that failed to open the last time shows **"Couldn't open last time"**.
- The source is the storage provider's name, such as "Downloads" or "Drive", or **"Opened from
  another app"** when it is unknown. Android gives no folder path for most files (Q-05).
- The list can be turned off and cleared (S-06). Clearing keeps the entries with unsaved
  changes or a pending save, and the confirmation says how many stay (INV-1). **With the list
  turned off**, those entries still show on Home under **"Unfinished work"**, with their
  grants, so the way back to D-03 or D-17 is never hidden (MIN-4). Ordinary entries are not
  kept.
- A pending save whose file is gone shows "Not available" too; opening it shows D-17's "Not
  available" form (F-70), not only Find file and Remove.
- **One document per file** (the lead's decision, cycle 38, from the architect's and the reviewer's MIN-1 in
  rq-425c3fd1fe1a and rq-07e923e1d116): **a file has at most one document.** **Find file onto a file that already has a
  document:** if that document is clean, it is retired (its Home entry and registry entry go, through the ordinary
  clean removal, and **its grant goes, unless it is the grant of the file the moved document now uses**; cycle 40)
  and the moved document takes the file; **if it has unsaved changes, a pending save or a save note that can't be
  read** (anything that makes Home show it as unfinished; cycle 39), **a Find file that would move a document is
  refused** with "This file already has unsaved changes or an unfinished save in Foldmark. Open it from Home to finish them first.", and both stay as they were.
  **The refusal applies only where a document with unfinished work would be moved onto the file** (cycle 40, the
  lead's decision on the reviewer's NIT-1 in rq-5026acc016d4): D-17's Find file always moves its document, which has
  a pending save, and a Home entry with unfinished work is moved too. **A Home entry with nothing unfinished moves
  nothing:** Find file opens the picked file's own document as an ordinary open, even if that one has unsaved work,
  and drops the old entry through the ordinary clean removal (unless the picked file gives that same document).
  **Home opens an entry by its document**, not by its address, so an entry always opens its own document. **A
  document open in a window is never retired** (v2, F-92; cycle 39): Find file asks the user to close it there first.
- **Two documents naming one file after a kill** (cycle 40, from the reviewer's ruling (b) in rq-5026acc016d4): **at
  the next Find file onto that file or the next Home refresh, they are put right by the same rule.** A clean one is
  retired the same way (if both are clean, the file's own document is retired and the moved one keeps the file, as
  the interrupted Find file meant); **if both have unfinished work, both stay**, Home shows both, and a Find file that
  would move a document onto that file stays refused until one of them is finished. **A document open in a window, or
  the remembered one, is never retired by the repair** (cycle 41, from the reviewer's NIT-2 in rq-0f2b4857dad1): the
  repair waits until it is neither, and both stay on Home until then.

**Acceptance criteria:**
- Given files opened in the order A, B, C, then home shows C, B, A.
- Given a file deleted outside the app, when its entry is tapped, then "Not available" offers
  Find file and Remove, and the app does not crash.
- Given 51 files opened, then the oldest entry is gone and its access grant is released.
- Given "Remember recent files" off and a file with a pending save, then Home shows it under
  "Unfinished work", and opening it shows D-17.

**Feasibility:** Persistable grants [P §4.3]; thumbnails from the engine. Offline: yes.
**Licence:** Own code and platform. Fits.
**Where:** S-01, SH-11.

### F-04 Password-protected PDFs — MVP

**What:** A protected document asks for its password (D-01). If the author restricted printing,
copying or changes, those actions are shown as unavailable, with the reason.

**Rules and limits:**
- The password is never stored on disk or logged, and is asked again each time the file opens.
- While the document is open, the password is held **only in the app process's memory**. If
  just the engine process restarts ("Reloading"), the app reopens the file without asking.
- After Android has closed the whole app (process death), the password is gone. On return, D-01
  opens in its **restore form**: "Enter the password to continue where you left off. Your
  unsaved changes are kept." After the right password, the place and changes come back.
  Cancel returns to home, and the draft stays.
- Wrong password: "Wrong password" is shown, the field is cleared, **focus stays in the field**,
  and the user can try again.
- Restrictions are followed by default (OD-08). **MuPDF reports the restrictions but does not
  enforce them**: in A1 an annotation could be added and saved on a "no changes" file [SE §6]. So
  the **app** blocks every restricted action itself (copy, print, changes, annotations, forms,
  page changes) and shows D-12. Searching stays allowed even when copying is restricted, as in A1
  [SE §6]. MuPDF's "accessibility" flag disagreed with qpdf's on the test
  file. Whether TalkBack may read a restricted file's text is UNKNOWN, and part of OD-08.
- **Until Foldmark has read what the file allows** (cycle 66, the lead's decision on the reviewer's
  NIT-3 in the WO-18 review; SH-07's markups in cycle 67, NIT-3 in rq-5b8eb4f39fb3), **Annotate,
  SH-07's Highlight (with its Underline, Strike-out and Squiggly) and Copy are unavailable, with no
  reason shown; the reason appears only once the file has said no.** This fails closed: nothing restricted can be done in
  the moment before the answer, and no reason is shown for a restriction the file may not have.
  **An answer that fails counts as no** (cycle 68, the lead's decision on the reviewer's NIT-1 in
  rq-3abc4244b538): when Foldmark can't read what the file allows (an engine error, or a restart at
  that moment), **the actions stay unavailable, with no reason shown, and the file is asked
  again**. **When it is asked again** (cycle 69, the lead's decision on the reviewer's NIT-2 in
  rq-d8f189f157df): **a tap on the unavailable Annotate button, or on SH-06's Copy, asks again, and
  so does the next selection (SH-07); a reload of the engine or of the document asks again too.**
- **Form fields** (cycle 70, the lead's decision on the architect's MIN-2 in rq-f1ee9fd4b8eb):
  **filling a field is allowed when the file allows annotating or filling forms; otherwise a tap on
  a field shows D-12 with the author's restriction.** **Until Foldmark has read what the file
  allows, a field can't be filled, with no reason shown, and an answer that fails counts as no**,
  as for Annotate and Copy; a tap on a field asks again.
- **Nothing of the document shows before the password is accepted**, not even its page count.
  MuPDF reports the page count of a protected file before the password is entered, so the app
  checks `needsPassword()` first [SE §1].
- Saving keeps the protection: **M5 KEPT** (an AES-256 file was edited and saved incrementally,
  and its encryption was unchanged) [SE §6].

**Acceptance criteria:**
- Given a protected file, then D-01 appears and no page content is visible anywhere, not even in
  the recent-files picture, and no page count is shown.
- Given an owner-restricted file that forbids changes, when the user tries to annotate, then the
  app blocks it with D-12 (MuPDF itself would allow it).
- Given a wrong password, then "Wrong password" is shown and the user can try again.
- Given a "no printing" file, then Print is unavailable with "The author of this document does
  not allow printing".
- [ ] After reopening, the password is asked again.
- Given an open protected document with unsaved changes, when the process is killed and the user
  returns, then D-01 asks in its restore form, and the right password brings back the place and
  changes.

**Feasibility:** MuPDF `needsPassword`, `authenticatePassword`, `hasPermission`, and save with
encryption [E S15][E S28]. **M5 KEPT** for AES-256 (revision 6): wrong and right password, edit
and save with the encryption kept [SE §6]. Other methods (RC4, AES-128) were not tested. The
restrictions are enforced by app code. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** D-01, D-12, S-02.

### F-05 Damaged files — MVP

**What:** A broken file is repaired while opening if possible, with the notice "This file was
damaged and has been repaired for viewing"; otherwise D-04 explains the problem. The app never
crashes or hangs.

**Rules and limits:**
- Opening never changes the original.
- MuPDF repairs silently. The app calls `wasRepaired()` after opening and shows the repaired
  notice [SE §6].
- **A repaired file is never saved over the original.** In A1, a truncated file that MuPDF had
  repaired lost its fonts when it was saved again: other apps showed no text on any page
  [SE §6]. The app cannot tell from MuPDF whether a repair was a truncation (it reports only
  `wasRepaired()`), so the rule covers every repaired file. Save becomes **Save a copy**, with
  the warning: "This file was damaged and has been repaired for viewing. To keep the original safe, changes are saved as a copy. Some content may be missing from the copy." (the "Repaired file" state in 04; D-05). A repaired file
  can only be saved with a full rewrite [SE §6][E S28].
- A truncated file can show pages in a substitute font, and blank pages at the end where content
  was lost [SE §6].
- A page that cannot be drawn shows a placeholder; the other pages still work. **A picture whose
  only page can't be drawn ends in D-04 instead** (F-98, cycle 66). **A document of one page** (a
  one-page PDF or XPS) **whose page can't be drawn keeps the placeholder, without "The other pages are
  fine"**: "Page 1 can't be shown" and "This page is damaged. Nothing in the file was changed."
  (cycle 66, the lead's note on the architect's proposal).
- Messages name the problem in plain words: not a PDF, damaged, empty, not found, or no access.
  XFA forms are **not** refused; they open with a notice (F-50).
- Opening can be cancelled after 2 seconds (ESTIMATE).

**Acceptance criteria:**
- Given a file with a broken internal index, then it opens with the repaired notice.
- Given a repaired file with edits, when the user taps Save, then Save a copy opens with the
  repaired warning, and the original file is not changed.
- Given a non-PDF file named ".pdf", then D-04 says "This file is not a PDF".
- Given an empty file, then D-04 says the file is empty.
- [ ] A set of at least 50 broken test files opens with no crash or hang.

**Feasibility:** **M6 KEPT**: the broken-index and truncated files opened with no crash, and the
broken one saved cleanly with a full rewrite [SE §6]. Saving a repaired truncated file over the
original: **CUT** (save as a copy). The full broken set of 50 files is not run yet. Offline:
yes.
**Licence:** MuPDF. Fits.
**Where:** D-04, S-02.

### F-07 Pinned files — v1

**What:** Pin documents so they stay at the top of home.

**Rules and limits:** Up to 30 pins (ESTIMATE; pins count towards the file-grant limit, see F-03).

**Acceptance criteria:**
- Given a pinned file, when 50 other files are opened, then it is still on home.

**Feasibility:** Persistable grants [P §4.3]. Offline: yes.
**Licence:** Own code. Fits.
**Where:** S-01, SH-11, SH-04.

### F-08 Folder library — v2

**What:** The user grants one or more folders and browses the PDFs in them and their
sub-folders, with sort and filter by name.

**Rules and limits:** From Android 11 the folder picker cannot choose the storage root, the
Download folder or an SD card's root [P §4.1]. The screen says so and suggests choosing a
sub-folder. Removing a folder never deletes files. The app never asks for "all files access",
which Google Play does not allow for this kind of app [P §4.5].

**Acceptance criteria:**
- Given a granted folder with 3 PDFs and 2 images, then only the 3 PDFs are listed.

**Feasibility:** Folder picker (`ACTION_OPEN_DOCUMENT_TREE`) [P §4.1]. Offline: yes.
**Licence:** Platform. Fits.
**Where:** S-11, S-01.

### F-09 Document properties — v1

**What:** Shows file name, size, page count, page size, title, author, subject, creator app,
dates, PDF version, protection and restrictions, and whether the app can save to the original.

**Acceptance criteria:**
- Given a read-only file, then Properties says "Can't save changes to this file; use Save a
  copy". Missing values say "Not set".

**Feasibility:** Document information from MuPDF. The memo does not list MuPDF's metadata calls
(they are listed for PDFium [E S11]), so this is a small spike check. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** D-10, SH-04, SH-11.

### F-27 Search and filter recent files — v1

**What:** Type to filter the recent and pinned lists by file name, and filter by source (phone,
SD card, a cloud app, shared copies) or by "Has unsaved changes".

**Rules and limits:** It filters only what the app already knows (names and sources in its own
list); it does not search the phone. Text search inside files is F-32 (later). Added in round 3
(review finding MIN-14, lead's decision); the operator approved the tiers on 2026-11-12 (OD-04).

**Acceptance criteria:**
- Given 50 recent files, when the user types "inv", then only files whose names contain "inv" are
  listed, and clearing the box shows all again.

**Feasibility:** Own code over the recent-files store. Offline: yes.
**Licence:** Own code. Fits.
**Where:** S-01.

### F-28 File actions: rename, duplicate, delete — v1

**What:** From the file actions (SH-11) or the document menu (SH-04): rename the file itself,
make a duplicate next to it, or delete it, where the file's provider allows it.

**Rules and limits:**
- Each action is offered only when the provider says it supports it. Otherwise it is shown as
  unavailable with the reason "This storage doesn't allow renaming here". Providers report what
  they support through document flags; the research covers only the write flag [P §4.4], so the
  rename, copy and delete flags are ESTIMATE (**SPIKE P3d**).
- Delete asks first (D-18), says plainly that the file itself will be deleted (not just removed
  from the list), and cannot be undone by the app.
- A shared copy (from "Open with" or share) can only be removed from the list; the sender's file
  is not ours to delete.
- **Delete file is not offered while a save is pending** for the file: "Finish saving or
  restore the old version first" (INV-1 (technical-approach §5)).
- Added in round 3 (MIN-14, lead's decision); OD-04.

**Acceptance criteria:**
- Given a local file, when the user renames it, then the recent entry, pins and reading position
  follow the new name.
- Given a provider without delete support, then Delete is unavailable with the reason.
- Given Delete confirmed, then the file is gone from the folder and from the list.

**Feasibility:** The system document provider's rename, copy and delete calls (ESTIMATE; not in
the memos). Offline: yes for local files.
**Licence:** Platform. Fits.
**Where:** SH-11, SH-04, D-18.

---

## B. Reading

### F-10 Continuous page view — MVP

**What:** Pages one after another in a scrolling column.

**Rules and limits:**
- Each page keeps its own size and orientation.
- Pages are drawn in tiles at screen resolution: a placeholder, then a rough version, then a
  sharp one. Never a whole page at print resolution [P §7.1].
- Text is never blurred once scrolling stops.

**Acceptance criteria:**
- Given mixed portrait and landscape pages, then each page keeps its shape.
- Given a fling, when scrolling stops, then the visible pages are sharp within the NFR-06 target.

**Feasibility:** MuPDF rendering [E S15] plus our tile surface [P §7.3]. Speed and memory:
**M7 / P2 KEPT** on a 2 GB emulator with a 330 MB file, with a separate budget for MuPDF's native
cache [SP Test 2]. Speed on a real phone is unverified until hardware. Offline: yes.
**Licence:** MuPDF and own code. Fits.
**Where:** S-02.

### F-11 Zoom — MVP

**What:** Pinch to zoom, double-tap to zoom into a column and back, and Fit width or Fit page.

**Rules and limits:**
- Range: from the whole page visible up to 800% of fit width (ESTIMATE; confirmed by the spike).
- Zoom is stored relative to the page width, so it means the same on every window size
  [P §8.2 rule 4].
- **When the whole page already shows at fit width, Fit page is fit width, and the button
  stays there** (cycle 26, from the reviewer's NIT-3 on WO-4).
- **Double-tap into the column:** a fixed 2.5× (ESTIMATE) until the column step (WO-9) knows
  the columns (cycle 26).

**Acceptance criteria:**
- Given fit width, when the user pinches, then the content grows under the fingers.
- Given 800%, when the user pinches further, then the zoom stays at 800%.
- Given any zoom, when the user double-taps twice, then the zoom returns to where it was.

**Feasibility:** Own tile surface over MuPDF rendering [P §7.1]. **SPIKE P2**. Offline: yes.
**Licence:** Own code and MuPDF. Fits.
**Where:** S-02, SH-12.

### F-12 Page navigation — MVP

**What:** A page indicator ("12 of 80"), a scrubber to drag through the document, Go to page, and
a **jump-back control**: after any jump (a link, a contents entry, Go to page, a search result, a
thumbnail), a visible "Back to page 3" control returns to where the user was. It keeps up to 20
steps (ESTIMATE). Alt+Left does the same as that control; the mouse back button does too while a jump can be undone, and otherwise acts as system Back (07).

**Rules and limits:**
- **System Back does not walk the jump history.** The app-wide Back rule (07) is: system Back
  closes the open sheet or panel, then leaves the current mode or tool (search, annotate mode,
  the organiser), and only then closes the document. Predictive back must preview exactly that.
- The jump-back control shows only after a jump, and goes away when the user scrolls far from
  the jump target (design decides how far). **The exception** (cycle 65, the lead's decision on the
  reviewer's NIT-1 in rq-6cbae4338908): **after a re-layout of a flowing document (F-98), the
  control stays until its cross, a jump or a step back ("Back to page …", Alt+Left), even when the
  reader scrolls far**, because the layout changed the pages between the reader and the target.
- **Moving between form fields** (a tap, Next, Previous, Fill in; cycle 70) **is not a jump** and
  makes no jump-back step (F-50).
- **The scrubber's 48 × 64 dp touch area is excluded from the system Back gesture** at the
  screen edge, so dragging it never goes back. TalkBack exposes it as a **slider (adjustable)**
  whose value is the page ("Page 12 of 80") (lead decision, design round 2). Android honours such exclusion
  areas for only 200 dp of height per edge, and trims a larger request from the top (P8, M0:
  measured); the scrubber's area works (spike `spike/platform` at `a56c209e`, `spike-platform.md` Part M0, M0-P3). The annotate-mode band is in 07.
- **The page bubble** (cycle 52): While the scrubber is dragged, a bubble beside the handle shows the page it would go to, in the page pill's format and style; it is hidden from TalkBack (the handle is already a slider with the page as its value) and fades about 0.6 s after the drag ends (operator request, 2026-11-19). **With "Remove animations"
  on, the bubble disappears without a fade** (08; cycle 54, the reviewer's MIN-1 in rq-88e5bd6f4a1b).
  **The bubble takes no touches:** a touch on it goes to what lies under it (NIT-2 there).
- **The page pill opens Go to page** (C4, design round 3): the 32 dp high page indicator has a
  48 dp touch area around it, and its spoken name is "Page N of M. Go to page" (for example
  "Page 4 of 12. Go to page").
- Out-of-range input shows "There's no page *N*. This document has pages 1 to *M*." (the design's
  wording, for example "There's no page 15. This document has pages 1 to 12."). Page labels (such as "iv")
are shown if the engine provides them. Whether MuPDF exposes page labels is not in the memo
(OPEN A-33, OD-26); without them, plain numbers are used.

**Acceptance criteria:**
- Given 12 pages, when the user enters 15, then "There's no page 15. This document has pages 1 to
  12." appears and the view does not move.
- Given a jump from page 3 to page 50, when the user taps "Back to page 3" (or presses Alt+Left),
  then page 3 is shown at the same spot.
- Given that jump and no sheet open, when the user uses system Back, then the document closes
  (through D-02 if there are unsaved changes). It does not return to page 3.

**Feasibility:** Own code; page labels **SPIKE**. Offline: yes.
**Licence:** Own code. Fits.
**Where:** S-02, SH-09.

### F-13 Page thumbnails — v1

**What:** A grid of page pictures; tapping one jumps there; the current page is marked.

**Rules and limits:** Pictures load as they scroll into view. The grid is shared with the page
organiser (S-05).

**Acceptance criteria:**
- Given the Large test file (1,000 pages), when the user flings through the grid, then the app stays responsive.

**Feasibility:** Small renders from MuPDF and a disk cache [P §7.4]. Offline: yes.
**Licence:** MuPDF and own code. Fits.
**Where:** SH-01.

### F-14 Contents (outline) — MVP

**What:** The PDF's own table of contents as a tree. Tap an entry to jump there.

**Rules and limits:** Without an outline, the panel says "No contents list in this document" (04 SH-01 and the
design; cycle 49, from the reviewer's NIT-1 in rq-7b6b812bd8a4).
**When the outline has only one entry** (the operator's decision, 2026-11-19; **low priority, not an MVP
blocker**; cycle 52): the panel doesn't mark that entry as the current one ("You are here"), and adds the
line "This file's contents list has only one entry. Use the page handle on the right to move through it."

**Acceptance criteria:**
- Given a three-level outline, when the user taps a third-level entry, then the view jumps there,
  and the jump-back control (F-12) returns to the previous position.

**Feasibility:** MuPDF outline iterator [E S15]. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** SH-01.

### F-15 Links — MVP

**What:** Internal links jump. Web, mail and phone links are offered to another app. A web link shows
D-06 first while "Ask before opening web links" is on (the default); mail and phone links always show D-06 first (cycle 50).

**Rules and limits:** The app never loads web content itself. Link types that would launch files
or submit forms are ignored, with the message "This link type is not supported for your safety".
**"Ask before opening web links" (S-06, 10; on by default) is stored, and the S-06 row and D-06 read
the same stored value** (cycle 49). **It governs web links only (http and https), as its name says**
(cycle 49 round 2, the lead's decision): while it is on, a web link shows D-06 first; while it is off,
a web link is offered to another app without D-06. **Mail and phone links always show D-06, whatever
the setting**: a phone call or an e-mail is a bigger step than a web page. WO-13 stores it; WO-6 round 2
wires D-06 to it.

**Acceptance criteria:**
- Given a link to page 40, when tapped, then the view jumps to page 40, and the jump-back control
  (F-12) offers "Back to page" followed by the number of the page the user left.
- Given a web link, while "Ask before opening web links" is on (the default), then D-06 shows the full address before anything opens.
- Given a mail or phone link, whatever the setting, then D-06 shows the full address before anything
  opens.

**Feasibility:** MuPDF links [E S15]. Offline: yes for internal links.
**Licence:** MuPDF. Fits.
**Where:** S-02, D-06.

### F-16 Remember reading position — MVP

**What:** A document reopens at the same page, position, zoom and view mode.

**Rules and limits:** Stored per file on the phone only. Can be turned off (S-06).

**Acceptance criteria:**
- Given page 37 at 150% yesterday, then today the document opens at page 37, 150%, the same spot.

**Feasibility:** Own storage [P §8.2 rule 3]. Offline: yes.
**Licence:** Own code. Fits.
**Where:** S-02, S-01, S-06.

### F-17 Full-screen reading — v1

**What:** Bars and the status bar hide while reading; a tap brings them back.

**Rules and limits:** Bars never auto-hide while TalkBack is on. Content never sits under a
camera cut-out or across a half-open fold.

**Acceptance criteria:**
- Given bars visible, when the user scrolls, then the bars hide; a tap on empty space brings
  them back.

**Feasibility:** Platform immersive mode (ESTIMATE; standard API, not in the memos). Offline: yes.
**Licence:** Platform. Fits.
**Where:** S-02, S-06.

### F-18 Page-by-page mode — v1

**What:** One page at a time, turned by swiping or by tapping the screen edge.

**Acceptance criteria:**
- Given page 5, when the user swipes left, then page 6 is shown. When the page is zoomed in, it
  pans to its edge before turning.

**Feasibility:** Own code. Offline: yes.
**Licence:** Own code. Fits.
**Where:** SH-12, S-02.

### F-19 Two-page spread — v1

**What:** Two pages side by side, like an open book.

**Rules and limits:**
- Setting: Off / Automatic (default) / Always. Automatic shows spreads in Expanded width and
  wider, and in book posture. It is a choice the user can change, not a fixed 840 dp cliff
  [P §8.2 rules 1, 2, 5].
- **Thresholds (Q-13, v1):** Automatic turns two pages on at **840 × 480 dp and above**, and back
  to one page only **below 816 dp** wide. The gap stops it flickering when a split-screen divider
  is dragged.
- **Stays in v1** (DECIDED by the operator, 2026-11-12, recorded in design round 2). In the first release, wide windows show one page plus
  a side panel.
- "Cover page alone" (default On, OD-23) pairs pages as in print.
- When the window narrows, the page the user was looking at stays (the left or right page they
  last touched or centred) [P §8.2 rule 4].

**Acceptance criteria:**
- Given `pdf-fold` opened (852 dp) in Automatic, then two pages are shown.
- Given the same document folded (443 dp), then one page is shown: the one last looked at.

**Feasibility:** Own layout. Jetpack PDF has the same idea (`pagesPerRow`) [P §3]. **SPIKE P4**
for the hinge. Offline: yes.
**Licence:** Own code. Fits.
**Where:** SH-12, S-02.

### F-20 Night and sepia page themes — v1

**What:** Page colours for reading comfort: Normal, Night (inverted, with an option to keep
pictures natural), Sepia (warm paper). Display only; the file never changes.

**Acceptance criteria:**
- Given Night, when the file is saved and opened elsewhere, then the pages look as before.
- Given Night, then highlights and ink stay visible against the page [P §6.2].

**Feasibility:** A colour filter on our rendered tiles (ESTIMATE, own code). "Keep pictures
natural" needs image areas from the engine (ESTIMATE). Offline: yes.
**Licence:** Own code. Fits.
**Where:** SH-12, S-06.

### F-21 Own bookmarks — v1

**What:** Bookmark pages with an optional name, list them, and jump.

**Rules and limits:** Stored by the app, so they work on read-only files (OD-14).

**Acceptance criteria:**
- Given a bookmark on page 30, when tapped, then the view jumps to page 30.

**Feasibility:** Own storage. Offline: yes.
**Licence:** Own code. Fits.
**Where:** SH-01, S-02.

### F-22 Text view — v2

**What:** The current page's text as plain, scrollable text at the phone's font size, for small
print and low vision.

**Acceptance criteria:**
- Given a text page, then its text is shown and grows with the phone's font size. A scanned page
  says "This page has no text".

**Feasibility:** MuPDF structured text [E S15]. Reading order quality: **SPIKE**. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-10, SH-04.

### F-23 Reflow reading mode — later

**What:** The whole document re-flowed to the screen width, like an e-book.

**Feasibility:** Not researched in the memos; depends on structured text quality (OD-26).
Offline: yes.
**Licence:** MuPDF or own code. Fits.
**Where:** S-10 (a later mode of it).

### F-24 Reading comfort options — v1

**What:** Keep the screen on, turn pages with the volume keys, tap the screen edges to turn.

**Rules and limits:** All are off by default. Volume keys only work while the viewer is in front.

**Acceptance criteria:**
- Given "Volume keys turn pages", when the user presses volume down, then the next page appears
  and the volume does not change.

**Feasibility:** Platform key events and screen flags (ESTIMATE; standard APIs). Offline: yes.
**Licence:** Platform. Fits.
**Where:** S-06, S-02.

### F-25 Auto-scroll — later

**What:** Scroll at a steady, adjustable speed (for music sheets and teleprompting).

**Feasibility:** Own code. Offline: yes.
**Licence:** Own code. Fits.
**Where:** SH-12.

### F-26 Crop margins — v2

**What:** Hide white margins, so text is larger at fit width. Display only.

**Feasibility:** Content bounds from MuPDF text and drawing areas (ESTIMATE; not in the memos).
Scans need image analysis (ESTIMATE). Offline: yes.
**Licence:** MuPDF and own code. Fits.
**Where:** SH-12.

---

## C. Search and text

### F-30 Search in document — MVP

**What:** Find a word or phrase. Matches are marked, the count is shown ("3 of 41"), with next,
previous and a results list with snippets.

**Rules and limits:**
- Case and accent insensitive by default; options for match case and whole words (ESTIMATE that
  the engine supports accent folding; otherwise our code does it).
- Results appear as they are found; long documents show progress.
- Scanned documents without text say "This document has no searchable text".
- The current match is marked by shape, not only by colour.
- **Recent searches** are kept on the phone per file, shown before typing ("Recent in this
  file"), and cleared with Clear recent files and when the file is removed from the list
  (Q-17).

**Acceptance criteria:**
- Given 41 matches, then "1 of 41" is shown and the first match is centred.
- Given no matches, then "No results" is shown and the view does not move.
- Given the Large test file (1,000 pages), then the first results appear before the search finishes.

**Feasibility:** MuPDF search and structured text [E S15]. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-04.

### F-31 Select and copy text — MVP

**What:** Long-press a word, drag the handles (across pages), and copy. The selection menu also
offers Highlight, Underline, Strike-out, Search for this and Share text.

**Rules and limits:** Copying is unavailable when the author restricted it, but **searching stays
allowed** (A1's "no copy" file still allowed text search [SE §6]). Copied text is plain.
- **The handles** (cycle 58, the lead's decision on the architect's second read rq-31a835c79407,
  after the operator's handle report on APK 30):
  - **The target is the whole handle,** its stem (from the top of the line's end down to the knob)
    and its knob, **within 28 dp** of it: at least a 56 dp target, above 08's 48 dp minimum. A tall
    line (a title, or any line zoomed in) has a long stem, and all of it can be grabbed.
  - **A long press on a handle, or while a handle is being dragged, never starts a new selection:**
    a reader who holds a handle a moment before pulling keeps the selection.
  - **A touch on a handle wins over the controls above the pages:** the scrubber (including its
    48 × 64 dp area while a selection is shown, F-12), the page pill and the Document menu button.
    A touch that isn't on a handle goes to them as before.
  - **In the gap between two pages** (one column of pages), a touch belongs to **the page above**:
    a handle's knob hangs below its line, so a knob on a page's last line can lie in the gap. **Still
    to come with the v1 two-page spread:** the page is chosen by x as well, and a touch in the gutter
    near a page's edge belongs to that page.
- **A drawing or marking tool clears the selection** (cycle 58, the lead's decision): choosing the
  Pen, the Highlighter pen, the Eraser or a markup tool (Highlight, Underline, Strike-out,
  Squiggly) **clears the text selection and closes SH-07**, so no handle is shown that can't be
  dragged (07: with such a tool a one-finger drag draws or marks). Choosing the Select tool, or going
  back to reading, doesn't bring it back. **Only the reader's choice clears it** (cycle 64): a tool
  chosen from the tool row, the rail or a keyboard shortcut; a tool the app switches to on its own
  doesn't.

**Acceptance criteria:**
- Given a long-press on a word, then it is selected and SH-07 opens.
- Given a selection, when the reader holds a handle for a moment and then drags it, then the same
  selection grows or shrinks, and no other word is selected (cycle 58).
- Given a selection, when the Pen is chosen, then no handle and no SH-07 card remain (cycle 58).
- Given Copy, then the clipboard holds exactly the selected text.
- Given copying is restricted, then Copy is unavailable with the reason.

**Feasibility:** MuPDF structured text [E S15]. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-02, SH-07.

### F-32 Search across documents — later

**What:** Search the text of all recent, pinned and library files from home.

**Feasibility:** A text index in the phone's built-in database (ESTIMATE; not in the memos).
Offline: yes.
**Licence:** Platform and own code. Fits.
**Where:** S-01.

### F-33 Text recognition for scans (OCR) — later

**What:** Make scanned pages searchable and selectable, offline.

**Feasibility:** **ML Kit is not possible**: it is a closed Google library (our inference from [E S40]; see
the Licence note at the top). The open
alternative is Tesseract (ESTIMATE: Apache-2.0; not researched by the team), with language data
bundled or downloaded once. Its size and the download question are OD-28. Offline: yes once the
data is on the phone.
**Licence:** Tesseract, if Apache-2.0 as expected, fits (OD-20).
**Where:** SH-04.

### F-34 Read aloud — v2

**What:** The phone's text-to-speech reads from the current position, with pause and speed.

**Feasibility:** Android's text-to-speech API with the phone's speech engine (ESTIMATE; not in the
memos). Offline: yes if the phone has an offline voice.
**Licence:** Platform. Fits. We do not ship a speech engine.
**Where:** SH-04, S-10.

### F-35 Look up and translate with other apps — v2

**What:** The selection menu lists other apps that can act on text (dictionary, translator).

**Feasibility:** Android's "process text" mechanism (ESTIMATE; not in the memos). Offline:
depends on the other app.
**Licence:** Platform. Fits.
**Where:** SH-07.

---

## D. Annotating

### F-40 Highlight, underline, strike-out, squiggly — MVP

**What:** In annotate mode (S-03), drag across text with a markup tool; or select text first and
choose the markup from SH-07.

**Rules and limits:** The mark snaps to the text lines. On a scanned page without text, the
highlighter draws a rectangle and says so once.
- **A markup drag and a cancel** (cycle 64, the lead's decision): **a markup drag follows the same
  list as a stroke** (F-84, cycle 63). **A system cancel** (the screen under the pen or finger
  leaving, Compose's cancel with no pointer, a stylus's `ACTION_CANCEL`) **marks the text from the
  start to the last point.** A palm-flagged lift, the pen taking over, a second pointer and a
  finger's `ACTION_CANCEL` **mark nothing.**

**Acceptance criteria:**
- Given Highlight, when the user drags across two lines, then both lines are highlighted
  exactly.
- Given Highlight and a drag in progress, when the Activity is recreated (a fold, an unfold), then
  the text from the start to the last point is highlighted; when Android cancels a finger's drag
  (`ACTION_CANCEL`), then nothing is marked (cycle 64).
- Given a saved highlight, then the independent checks pass: `qpdf --check` is clean and a Poppler
  render shows the highlight (Chrome, if present, too).

**Feasibility:** MuPDF Highlight, Underline, StrikeOut, Squiggly with `update()` [E S15]. Java
parity: **M2 KEPT** (highlight, underline and strike-out drawn by Poppler, 0 pixels changed
elsewhere) [SE §3]. Squiggly was not in A1. The look in other apps is UNKNOWN until a device
test. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-03, SH-07.

### F-41 Freehand ink and eraser — MVP

**What:** Draw with a pen or a highlighter pen; erase whole strokes.

**Rules and limits:** One finger draws and two fingers scroll while a pen is active (stylus
rules in F-84). The eraser removes whole strokes. Ink appears without visible lag (NFR-08).

**Acceptance criteria:**
- Given the pen, when the user drags one finger, then a line follows it; two fingers scroll.
- Given the eraser on a stroke, then the stroke is removed and Undo brings it back.
- Given saved ink, then the independent checks pass and the Poppler render shows the strokes at
  the same place.
- Given the Pen and no unsaved changes, when a stroke is drawn, then the page doesn't move under the
  pen during the stroke; the status line appears after the pen lifts (cycle 60; 04 "Reading place").

**Feasibility:** Input through Jetpack Ink, with low latency on API 29+ [P §6.3]. Stored as a
MuPDF Ink annotation [E S15]. **M2 KEPT** for ink [SE §3]; stylus quality **SPIKE P6**. Jetpack Ink's minimum Android version is
unverified [P §6.3] (**SPIKE P9**). If it needs more than API 29, the stroke path uses
graphics-core and our own stroke model instead. Offline: yes.
**Licence:** AndroidX and MuPDF. Fits.
**Where:** S-03, SH-02.

### F-42 Text notes and comments — v1

**What:** Place a note on the page, and add a comment to any markup, ink or shape.

**Rules and limits:** Empty notes are removed. Replies written in other apps are shown, read-only
(writing replies is F-39).

**Acceptance criteria:**
- Given the note tool, when the user taps the page, then a note is placed and SH-03 opens.
- Given a highlight, when the user chooses Comment, then the text is saved with that highlight.

**Feasibility:** MuPDF Text annotation and contents [E S15]. **M2 KEPT** for the text note; MuPDF
adds a Popup annotation by itself, and makes the note icon 20 x 20 points [SE §3]. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-03, SH-03, SH-06.

### F-43 Select, move, change and delete annotations — MVP

**What:** In annotate mode (S-03), tap an annotation to select it; move, resize, recolour or delete
it. This also works for annotations made in other apps, as far as the engine allows.

**Rules and limits:** Text markup can be recoloured or deleted but not moved. A second tap on the
same spot selects the next annotation underneath. Delete is undoable and does not ask.
- **Where an annotation is selected** (cycle 64, the lead's decision): **in annotate mode (S-03) for
  the MVP.** In S-02 a tap or a long press on an annotation does what it does on the page (the bars,
  a link, a word). **Selecting in S-02 is v1.**
- **A move or a resize is applied only at the lift** (cycle 64): any cancel (F-84's list) leaves the
  annotation where it was.
- **Choosing a tool other than Select lets go of the selected annotation** (cycle 64).
- **After Delete** (cycle 64): a short **"Mark deleted"** message with **Undo**, as well as the top
  bar's Undo.
- **The author** (cycle 64 round 2, the lead's decision on the reviewer's MIN-1 in
  rq-2d96e45b0096): **a mark Foldmark makes carries the author name set in Settings (10); none while
  it is blank, the default; never a name taken from an account** (09 Privacy). Its date is the time
  of the change. **The exception** (cycle 66, the lead's decision on the architect's read
  rq-374f6fffc641): **Foldmark writes no modification date (`/M`) on a typed signature (F-51) or on
  another app's mark, even when it is moved or resized**, because writing it makes MuPDF redraw
  their appearance in its own font. **Such a mark keeps the date it had**, and SH-06 shows that date.
  **"Another app's mark" here means a mark of a kind Foldmark doesn't make** (cycle 67, the
  reviewer's NIT-4 in rq-5b8eb4f39fb3): a note, a stamp, free text (`AnnotationKind.Other`). **A
  Highlight, Underline, Strike-out, Squiggly or ink stroke that another app made does get `/M`**
  when Foldmark changes it. **A replay** (cycle 72 round 2, the lead's decision on the reviewer's
  privacy argument in rq-3b596725d987): **a mark replayed after an engine restart, an automatic-save
  swap or a Restore keeps its first creation date, and its author is the name set now** (Settings,
  10; none while it is blank), not the one it was made with. The name is a privacy choice the
  person can change, and recording it in the journal would keep a copy of personal data in one
  more file, so **the journal has no author field**. **The name Undo puts back after a Delete
  (`/T`) is kept in memory only, never in the journal** (cycle 72 round 3, the reviewer's NIT-1 in
  rq-f87c0e11e9de), so clearing the name in Settings means no later replay brings it back. **After a kill or a
  Restore** (cycle 72 round 4, the lead's decision on the reviewer's MIN-1 in rq-52ff838d3da9; made
  exact in round 5, `tk-96fc2e063d5d`): **the replay re-applies the Delete, which re-reads the deleted
  mark's `/T` from the replayed document and keeps it in memory, so Undo gives the mark back the
  author the file had.** For **another app's mark** that is the name in its file (that app's, or
  none), **never the person's**: Foldmark never writes the person's name on another app's mark. **A
  mark Foldmark made and not yet saved takes the name set now** (none while it is blank), because
  the replay makes it again and the journal has no author field (the lead's decision (a),
  rq-ea1228d47cd5); one already in the saved file gets back the name the file holds. **Before a kill** (in the same process) the mark's own author
  comes back, another app's mark included. **A
  replay's change date** (cycle 72 round 3, its NIT-2): **a mark changed after it was made (moved,
  resized, recoloured) gets the replay's time as its change date (`/M`) when it is replayed; only
  `/CreationDate` keeps its first value.** Giving the change operations their own time is for a
  later cycle. **SH-06 leaves the author line out when there is none**; a file's own marks with
  an author still show it.
- **How Delete and its Undo work** (cycle 55, the lead's decision on the reviewer's MAJ-1 in
  rq-269ca110f34a): **Delete takes the annotation off the page** (out of the page's `/Annots`, with
  its pop-up) **but keeps its object in the file**, as MuPDF's own delete does. **Undo puts the same
  object back** at its old place in the page's list, so it comes back **for every kind** (a note, a
  stamp, a shape, free text, other apps' annotations too), **with its own author, date and
  appearance**, and later operations still find it by the same id. Replies to a deleted note (other
  apps' annotations that point to it) are left as they are. **The author is cleared** (cycle 72, the
  lead's decision on the reviewer's rq-d90d3427e4de): **Delete also clears the deleted mark's author
  (`/T`), and Undo puts it back**, so the current version of a saved file holds no name of a
  deleted mark.
- **A deleted annotation is not erased from the file** (cycle 55). Saves are incremental where MuPDF
  allows, which keeps the earlier version of the file inside the new one, and no save collects
  garbage (technical-approach §5 step 3.2), so a deleted annotation's text and author can still be
  read from the saved file with PDF tools. **Plainly** (cycle 72): **the deleted mark's other
  content (its text, its appearance, its date) stays in the file as written, until a later "remove
  for good"** (the operator's open question); **and its author too, in an earlier version that an
  incremental save keeps inside the file, when the mark was saved before it was deleted (by an
  earlier save, or in the file as you received it).** So another app's mark, deleted here, keeps its
  author in the file's original bytes. Only the current version is cleared of the name. **After a
  crash between a save's write and its swap** (rare; the reviewer's NIT-2 in rq-f6ca6f76440e), an Undo
  of a mark deleted before that save brings the mark back without its name: privacy-safe. This was already true before cycle 55: MuPDF's delete
  never removed the object. **To remove content for good, Redact** (F-79, v2).
- **Help says so** (cycle 55 round 2, the reviewer's MIN-2 in rq-f7f8891f4c70), in the markup
  topic, under the heading "What Delete removes" (`help_markup_4_h`): "Delete takes a mark off the
  page. Its text can still be read inside the file with PDF tools; a later version will let you
  remove it for good." (`help_markup_4`).

**Acceptance criteria:**
- Given an ink stroke, when the user drags it, then it moves.
- Given a selected annotation, when Delete is tapped, then it is removed and Undo is offered.
- Given the author name blank (the default), when a highlight is made and the file saved, then the
  saved file has no author on it and SH-06 shows no author line (cycle 64 round 2).
- Given the author name set to "Šabac Studio" in Settings, when a highlight is made and the file
  saved, then the saved file's mark carries that author and SH-06 shows it (cycle 64 round 2).
- Given S-02 (not annotate mode), when an annotation is tapped, then the bars show or hide as for any
  tap, and SH-06 doesn't open (cycle 64).
- Given another app's note with a pop-up, deleted and then undone, then the same note comes back at
  its place, with its author, date and appearance; also after a Save in between (cycle 55).
- Given another app's note with a pop-up, deleted, then a kill and D-17's Finish saving, then
  undone, then the same note comes back at its place with its date and appearance and with the
  author its file holds (that app's name, never the person's); a mark Foldmark made and not yet
  saved comes back with the name set now (cycle 72 rounds 4 and 5, replacing cycle 55's "after a
  kill").

**Feasibility:** MuPDF annotation rectangle, colour and `update()` [E S15]. Creating them is
**M2 KEPT** [SE §3]; moving and editing them was not in A1. **For a free-text box or a typed
signature, the app regenerates its own appearance after every move, resize or recolour and never
calls `update()`.** Whether `setRect` plus `update()` would replace our appearance is UNKNOWN in
A3, so the app assumes it would [SE §A3.5]. Offline:
yes.
**Licence:** MuPDF. Fits.
**Where:** SH-06, S-03, S-02.

### F-44 Tool options — MVP

**What:** Each tool remembers the settings that apply to it (cycle 64 round 2, the lead's decision):
the Pen its colour and thickness; Highlight its colour and opacity; Underline, Strike-out and
Squiggly their colour; the Highlighter pen its colour, thickness and opacity. **The four text
markups have no thickness**, and SH-02 offers none for them.

**Rules and limits:** At least 8 preset colours, each with a spoken name; at least 5 thicknesses;
at least 4 opacities for highlighter tools. Choices are remembered. The names, from the
operator's design (round 2):
- **Highlight, Underline, Strike-out, Squiggly and Highlighter pen:** Yellow, Orange, Red, Pink,
  Purple, Blue, Teal, Green.
- **Pen:** Black, Grey, Red, Orange, Green, Teal, Blue, Purple.
- **Thickness:** Extra fine, Fine, Medium, Bold, Extra bold.
- **Opacity** for highlighter tools: 10% to 100% in 10% steps; defaults 40% for Highlight and
  50% for Highlighter pen.

Spoken as, for example, "Highlight, yellow".

**Acceptance criteria:**
- Given the pen set to the 3rd colour, when the app restarts, then the pen still has it.
- Given TalkBack, when focus is on a colour, then its name is read.

**Feasibility:** Own code; values written into MuPDF annotations [E S15]. Offline: yes.
**Licence:** Own code and MuPDF. Fits.
**Where:** SH-02.

### F-45 Undo and redo — MVP

**What:** Undo and redo every change made in this session: annotations, form entries,
signatures, page changes.

**Rules and limits:** At least 100 steps (ESTIMATE). The history survives fold, unfold and
resize. After the document is closed, the changes are kept but the history ends (OD-12).

**Acceptance criteria:**
- Given three strokes, when the user taps Undo three times, then all three are gone; Redo brings
  them back.
- Given two strokes and then an unfold, when the user taps Undo, then the last stroke goes.

**Feasibility:** Own edit journal ([technical-approach.md](technical-approach.md) §5). Offline: yes.
**Licence:** Own code. Fits.
**Where:** S-02, S-03, S-05.

### F-46 Annotation list — v1

**What:** All annotations, grouped by page, with type, colour name, author, date and text. Tap to
jump. Filter by type, colour or author.

**Acceptance criteria:**
- Given 12 annotations on 5 pages, then 12 entries are listed; tapping one jumps there and
  selects it.

**Feasibility:** Reading annotations with MuPDF [E S15]. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** SH-01.

### F-47 Shapes — v1

**What:** Rectangle, oval, line, arrow and polygon, with colour, thickness and fill.

**Acceptance criteria:**
- Given the rectangle tool, when the user drags, then a rectangle is drawn and selected for
  resizing.

**Feasibility:** MuPDF Square, Circle, Line, Polygon, PolyLine [E S15]. Arrow heads as line
endings (ESTIMATE). Shapes are not in spike A1's M2 (which covers markup, ink, notes and free
text): **SPIKE P12** (later, before v1). Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-03, SH-02.

### F-48 Free text box — v1

**What:** Type text directly on the page; move and resize the box; choose size and colour.

**Acceptance criteria:**
- Given the text box tool, when the user types "Paid", then "Paid" shows on the page, and after
  saving the independent checks show it (`pdftotext` finds "Paid", and the Poppler render shows it).

**Rules and limits:** Same drawing rules as the typed signature (F-55): **our own appearance**
with the bundled plain font **Open Sans**, embedded and subset; never MuPDF's `update()`; the
font renamed so no app path enters the file; missing letters found first and noted; no CJK font
in the first release. The app does its own text layout (word wrap, line height). A3's layout was
spike quality (one glyph per letter, no hyphenation or kerning), so the product needs a proper one
[SE §A3.4]. MuPDF draws variable fonts in their default style only [SE §A3.2]; bold or italic
needs its own font file (ESTIMATE). **Font file:** the unmodified upstream TTF from google/fonts,
`ofl/opensans/OpenSans[wdth,wght].ttf`, with its `OFL.txt`, not a woff2 web file (lead decision, design round 2;
path checked against the repository on 2026-11-12, to check again at download time).

**Feasibility:** **P11 KEPT** for a multi-line Open Sans box at two sizes, with our own layout
[SE §A3.4]. Complex scripts and right-to-left: UNKNOWN. Offline: yes.
**Licence:** MuPDF; Open Sans is OFL 1.1 [SE §A3.2] (OD-20).
**Where:** S-03, SH-02.

### F-49 Stamps — v2

**What:** Ready-made stamps (Approved, Draft, Confidential, date) and the user's own images.

**Feasibility:** MuPDF Stamp [E S15]; setting an image on a stamp through Java: **SPIKE**.
Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-03.

### F-38 Import and export annotations (XFDF) — later

**What:** Exchange annotations with other apps as a separate file.

**Feasibility:** XFDF support is not documented for MuPDF in the memo (only for commercial SDKs
[E S19]) (OD-26). Offline: yes.
**Licence:** MuPDF or own code. Fits.
**Where:** SH-05.

### F-39 Comment replies — v2

**What:** Reply to comments and mark them done, in the standard way other apps read.

**Feasibility:** Not covered by the memo (OD-26). Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** SH-03.

### F-89 Cover and retype (not true text editing) — v2

**What:** Cover existing text with a box in the page colour and type new text on top. The tool is
labelled plainly: **"Cover and retype: this hides the old text but does not remove it. To remove
text for good, use Redact."**

**Rules and limits:** True editing of existing text is **not possible** with a free engine: only
paid SDKs offer it, with limits, and MuPDF can only remove text by redaction [E §5][E S15]. The
original text stays in the file and can still be found, copied and read aloud.

**Acceptance criteria:**
- Given Cover and retype over a word, then the old word is hidden and the new text shows; the
  first use shows the plain warning above.

**Feasibility:** MuPDF Square (filled) plus FreeText [E S15]. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-03.

---

## E. Forms and signatures

### F-50 Fill interactive forms — MVP

**What:** Fill text fields, check boxes, radio buttons, drop-downs and lists, with Next and
Previous between fields.

**Rules and limits:**
- Only standard AcroForm forms can be filled. **XFA forms are not supported** [E §5][E S15], but
  such files are **opened, not refused**, because they are valid PDFs:
  - A **hybrid** XFA file (one that also contains an AcroForm) opens normally, and its AcroForm
    fields can be filled; **parts that only its XFA form has may not work**. A one-time notice says:
    "This form was made for Adobe. Some parts of it may not work here." **Help says the same**
    (cycle 64 round 2, `help_xfa_1`): "Foldmark opens these files and shows a notice. In a form
    that also contains a standard form, the standard fields can be filled, but some parts made for
    Adobe may not work. A form made only with XFA usually shows one page asking for a newer reader,
    and its fields can't be filled."
  - A **pure** XFA file usually shows only a
    placeholder page such as "needs Adobe". It opens with a notice: "This form can't be filled in
    this app. You can read it, or open it in Adobe Acrobat Reader." **This notice shows at every
    open** (cycle 70, the lead's decision): it is the only explanation of a form that can't be
    filled.
  - **How the kind is told** (cycle 70, from WO-21 phase A; the architect's NIT-1 in
    rq-f1ee9fd4b8eb): from the file's objects. **Pure = an XFA form and (no AcroForm fields, or
    `NeedsRendering true`); hybrid = an XFA form and AcroForm fields.** **`wasPureXFA()` is never
    called:** it crashed the engine on Android 10 on a file with no XFA (lesson
    `process/mupdf-was-pure-xfa-crashes-on-api29`). A real Adobe-made pure XFA form is still untested
    (the team's test files are made by hand).
- **Scripts in forms are never run.** Automatic totals and checks do not work, and the app says
  so once [E §5]. **SPIKE M9.** **The notice** (cycle 64 round 2, WO-21's wording): "Scripts in forms
  are not run, so automatic totals and checks do not work." It shows **the first time each document
  with form scripts is opened** (remembered per document), and can be dismissed like every notice
  (04 "Notices"). **The memory** (cycle 70, the lead's decision on the architect's MIN-1 in
  rq-f1ee9fd4b8eb): **the hybrid and scripts notices are remembered per document, like the Office
  notice** (the newest 500 documents; "Reset all settings" clears them, F-80). **The scripts notice
  shows when the document, a page or a field has a script** (a page's or a field's `/AA` as well as
  the document's own).
- Field limits (maximum length) are respected. The keyboard never covers the active field.
- **Fill in** (cycle 70, the lead's decision on the architect's MAJ-1 in rq-f1ee9fd4b8eb): **the
  "This document has a form" hint has Fill in, which opens the first field not yet filled (the first
  field when all are filled), so TalkBack, Switch Access and a keyboard reach every field through
  the form bar** (08 Level 1). **The limit:** a field can't be found by touch with TalkBack; Fill in
  and the form bar reach every field.
- **The author's restriction** (cycle 70, the architect's MIN-2 there; F-04): **filling a field is
  allowed when the file allows annotating or filling forms; otherwise a tap on a field shows D-12
  with the author's restriction.** It fails closed until the file is read, and an answer that fails
  counts as no.
- **Moving between fields** (a tap, Next, Previous, Fill in) **is not a jump** and makes no
  jump-back step (F-12, cycle 70). **A radio group reached with Next opens SH-10.** **A tap on a
  field while a text selection shows closes the selection and makes the field active** (SH-07,
  cycle 70).
- **While earlier changes are held back** (04), a tap on a field says 04's held-back words,
  "Earlier unsaved changes can't be shown on this file", not "This field can't be changed."
  (cycle 70).
- **The limits** (cycle 70, the architect's NIT-2 there): **the hint's count ("2 of 6 filled")
  counts the fields that can be filled**; **fields are read on the first 300 pages** (ESTIMATE), and
  a field after that isn't in the form bar or the count.
- **A known limit: a list box's look in other apps** (WO-21 fix round 2, the reviewer's NIT-3 in
  rq-bf7e0427c004): the value a person picks in a list (not a drop-down) is saved right (`/V`), and
  the choice list (SH-10) shows it, but the field's appearance, which MuPDF's update draws, marks no
  chosen row. **A reader that draws that appearance (Poppler, in the reviewer's check) shows the list
  with nothing picked**; whether Foldmark's own page shows the mark is not checked. Drawing that
  appearance ourselves is for a later round.

**Acceptance criteria:**
- Given a pure XFA file, then it opens with the "can't be filled" notice, not D-04.
- Given text, check box, radio and drop-down fields, when filled and saved, then `qpdf --json`
  shows the same values, a Poppler render draws them, and `qpdf --check` is clean.
- Given a 5-character field, when 7 are typed, then 5 are kept and the user is told why: "This
  field is full: it holds up to 5 characters." (the design's wording, shown as a short
  message).
- Given `form-fields.pdf` with TalkBack on, when Fill in is activated and then Next again and again,
  then every field that can be filled is reached (cycle 70).
- Given a hybrid form whose notice was closed, when the file is opened again (also after a
  restart), then the notice doesn't show; given a pure XFA file, its notice shows at every open
  (cycle 70).
- Given a file whose author allows neither annotating nor filling forms, when a field is tapped,
  then D-12 shows and nothing is filled (cycle 70).
- Given a text selection, when a form field is tapped, then the selection closes and the field is
  active (cycle 70).

**Feasibility:** MuPDF widgets: read and set text, choice and toggle [E S15]. **M3 KEPT**: text,
multi-line text, check box, radio and drop-down, read back by `qpdf --json` [SE §4]. Field frames
on real forms are UNKNOWN. Offline:
yes.
**Licence:** MuPDF. Fits.
**Where:** S-02, SH-10, X-05.

### F-51 Drawn signature — MVP

**What:** Draw a signature on the signing pad (S-07), save it for reuse, and place it on the page
or in a signature field; move and resize it.

**Rules and limits:**
- Up to 5 saved signatures and initials (ESTIMATE), stored in **app-private storage, excluded
  from phone backups, with no extra lock** (DECIDED by the operator, 2026-11-12, recorded in design round 2), deletable in S-06.
- It is a **drawn signature**: a picture on the page, not a certificate-based digital signature.
  The app says this in plain words in **both** places: an **inline note on the signing pad**, and
  the **one-time D-16** the first time someone signs (Q-18), plus Help (OD-16).

**Acceptance criteria:**
- Given no saved signature, when the user chooses Sign, then the pad opens; Done places the
  signature on the page, selected.
- Given a signature field, when tapped, then the signature fits inside the field.

**Feasibility:** An Ink or stamp annotation, "easy on every engine" [E §5][E S15]. Offline: yes.
**Licence:** MuPDF and own code. Fits.
**Where:** S-07, SH-08, S-02, S-06.

### F-52 Fill and sign flat forms — v1

**What:** On forms without fields: place text, ticks, crosses, dates and signatures anywhere.

**Acceptance criteria:**
- Given a scanned form, when the user picks Tick and taps a box, then a tick is placed and can be
  resized.

**Feasibility:** MuPDF FreeText, Ink and Stamp [E S15]. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-03.

### F-53 Flatten on export — v2

**What:** When sharing or saving a copy, "Make annotations and form entries permanent".

**Rules and limits:** Always on a copy; the working file stays editable.

**Acceptance criteria:**
- Given a filled form shared with Make permanent, then a Poppler render shows the values and
  `qpdf --json` shows no fillable fields left.

**Feasibility:** Flattening is **not covered by the memo** (OPEN A-30, OD-26). Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** SH-05.

### F-54 Certificate digital signatures — later

**What:** Sign with a certificate; check existing signatures.

**Rules and limits:** Later or never (OD-25).

**Feasibility:** MuPDF's signing calls are tagged "only mutool run" in its docs, and Java
availability is unconfirmed [E S15]. The other route is Bouncy Castle with our own incremental
save [E §5]. Not in the current engine spike: the lead dropped the certificate test, because the
MVP signature is drawn or typed. A later spike would be needed (OD-25). Offline: yes.
**Licence:** MuPDF fits; Bouncy Castle has a permissive licence (ESTIMATE, OD-20).
**Where:** SH-08.

### F-55 Typed signature — MVP

**What:** On the signing pad, the user can **type their name** instead of drawing it. It is shown
in a bundled handwriting-style font, and placed like a drawn signature. This is the way to sign
with TalkBack or without a steady hand, so it is in the MVP (moved from v1 in round 3, by the
lead's decision on review finding MAJ-7).

**Rules and limits:**
- **Fonts.** Three handwriting styles, listed with **Dancing Script** first (SIL Open Font
  License 1.1, proven by spike A3 [SE §A3.2]), then **Caveat** and **Homemade Apple**.
  **SPIKE P14** is done (M0, spike `spike/engine` at `4d381ee3`, `spike-engine.md` part M0-E3):
  - **Caveat: KEPT.** Embedding with our own appearance, subset, `pdffonts`, `pdftotext`, the
    Poppler render and `qpdf` all pass, and it has every Latin Extended letter tested (č ć š ž
    đ and capitals) and Cyrillic.
  - **Homemade Apple: the technical checks pass, but it lacks č, ć, đ, Č, Ć, Đ and all
    Cyrillic.** Many names in Serbian and Croatian need these letters.
  - Homemade Apple is under the Apache License 2.0, not the OFL. builder-1's opinion is that it
    is compatible with the AGPL; it stays checked under OD-20.
- **A style is offered only for names it can write whole** (decided here, cycle 6, following
  builder-1's P14 opinion). As the user types, the app checks every letter of the name against
  each style (glyph number 0 means missing). A style that lacks any letter is shown as
  **unavailable**, with the reason under it: **"This style doesn't have these letters: ć, đ"**
  (the letters it lacks). A name is never drawn in two handwriting styles mixed. If the selected style
  becomes unavailable, the selection moves to the first style that has every letter, and the
  reason stays visible. Dancing Script and Caveat cover the Latin letters tested; Caveat also
  covers Cyrillic. **If no style has every letter, all styles stay selectable:** the chosen
  style draws the letters it has, Open Sans draws the rest, and the note appears (MIN-7).
- **Font files.** The build uses the **unmodified upstream TTF files from google/fonts**, not the
  woff2 web files in the design package (lead decision, design round 2): `ofl/dancingscript/DancingScript[wght].ttf`,
  `ofl/caveat/Caveat[wght].ttf`, `apache/homemadeapple/HomemadeApple-Regular.ttf`, and
  `ofl/opensans/OpenSans[wdth,wght].ttf` for the fallback. Each ships with its licence file from
  the same folder (`OFL.txt`, or `LICENSE.txt` for Homemade Apple); the licences stay the same.
  The paths were checked against the google/fonts repository listing on 2026-11-12; check them
  again at download time, with each folder's licence file.
- **One weight on screen and in the PDF: weight 400** (F1, design round 3). The preview draws the
  signature at weight 400, the weight the PDF gets (MuPDF draws variable fonts in their default
  style [SE §A3.2]), so what the user sees is what is saved (NIT-2).
- **How the text is drawn (A3, P11 KEPT with a changed design).** The typed text is a real
  FreeText annotation (it keeps the typed text as its contents), but its picture is **our own
  appearance**: load the bundled font file, embed it (`addFont`), draw the glyphs ourselves
  (`setAppearance`), and call `subsetFonts()` before saving, so that only the letters used are
  embedded [SE §A3.5]. **Never use MuPDF's `update()` for this text**: it ignores bundled fonts
  and draws with its built-in sans font [SE §A3.4]. Editing the annotation later regenerates our
  appearance every time.
- **Privacy rule: no private paths in the file.** MuPDF names a font loaded from a file after the
  file's path, which would write a private app folder into the user's PDF. The app renames the
  font's `BaseFont` and `FontName` to a plain name (for example `DancingScript`) before saving
  [SE §A3.4].
- **Missing letters are found before placing.** A letter with no glyph in the chosen font is
  detected first (glyph number 0) [SE §A3.4]:
  - styles that lack a letter are unavailable, as above;
  - **only when no handwriting style has every letter**, Latin, Cyrillic and Greek letters the
    chosen style lacks fall back to the bundled plain font **Open Sans** (cycle 44: upstream Open
    Sans has Greek, and design round 5's frame uses it); the preview shows that letter in the plain
    font, and the pad says so in a note;
  - a letter that no bundled font has is listed, with an offer to remove it. It is never
    silently dropped (MuPDF's own drawing drops it silently [SE §A3.4]).
- **No CJK font in the first release** (lead decision, 2026-11-12). A bundled TrueType CJK font
  would add about 5.9 MB compressed [SE §A3.4]. Chinese, Japanese and Korean letters therefore
  get the "missing letter" note. A CJK font is a later option. **Never use the phone's system
  `.ttc` fonts**: MuPDF cannot subset them, and one file grew by 30.7 MB [SE §A3.4].
- Complex scripts that need shaping (Arabic, Indic, Thai) and right-to-left text are UNKNOWN
  [SE §A3.4].
- Like a drawn signature, it is a picture of a name on the page, not a certificate signature
  (D-16).

**Acceptance criteria:**
- Given Type, when a name is entered, then a preview shows and Done places it, selected for
  moving.
- Given TalkBack, then the whole typing and placing path works without drawing (Flow 7).
- Given a saved file, then the independent checks show the typed signature (`pdftotext` finds the
  name, and the Poppler render draws it in the bundled font, as `pdffonts` confirms).
- Given a saved file, then `pdffonts` lists the font as embedded and subset, with a plain name
  and no app folder path in it.
- Given a name with "ć" or "đ", then Homemade Apple is unavailable with "This style doesn't
  have these letters: ć, đ" (the letters in the name it lacks), Dancing Script and Caveat stay
  available, and the name is drawn in one style only.
- Given a name in Cyrillic, then Caveat is available and the styles without Cyrillic are
  unavailable with the reason.
- Given a name with a letter that no handwriting style has but Open Sans has, then all styles
  stay selectable, the chosen style draws the letters it has, Open Sans draws the rest, and the
  note appears. Given a Japanese name, then the "missing letter"
  note lists the letters with the offer to remove them, and nothing is silently dropped.

**Feasibility:** **P11 KEPT with a changed design** (spike A3): FreeText with our own appearance
and an embedded, subset bundled font. `pdffonts` showed it embedded and subset, `pdftotext` found
the typed name, Poppler drew it with 0 pixels changed outside the annotation, and `qpdf --check`
was clean [SE §A3.4]. A typed signature adds about **18 KB to the file each time**: reusing an
already embedded font was not tested [SE §A3.4]. Dancing Script and Open Sans add about **0.42 MB**
to the app [SE §A3.4]. Caveat's subset adds about 16 KB to a file and Homemade Apple's about
15 KB (spike `spike/engine` at `4d381ee3`, `spike-engine.md` part M0-E3). The fallback font is added to a document only when a letter needs it: an
unused embedded font is not subset and stays whole (about 530 KB in the P14 test). Inter (the
design's UI font) is not measured.
MuPDF draws variable fonts in their **default style only** [SE §A3.2]. Letters are laid out one by
one, with no kerning, and complex and right-to-left scripts were not tested [SE §A3.4]. Other
apps: UNKNOWN. Caveat and Homemade Apple: **P14 done** (Caveat KEPT; Homemade Apple KEPT
technically, CUT for the letters it lacks, so it is offered only for names it covers).
Offline: yes.
**Licence:** MuPDF fits. Dancing Script and Open Sans are OFL 1.1 [SE §A3.2]; Caveat is OFL and
Homemade Apple is Apache-2.0 (per the design package's licence files), checked under OD-20.
**Where:** S-07.

### F-59 Signature from a picture — v1

**What:** On the signing pad, import a photo or picture of a signature from the phone. The
background is removed or made transparent where possible, and it is placed like a drawn
signature. (This is the part of round-2 F-55 that stays in v1.)

**Acceptance criteria:**
- Given a picture of a signature, when it is imported and placed, then it shows on the page, and
  the independent checks show it after saving.

**Feasibility:** A MuPDF stamp with an image [E S15]. Setting the image through Java: **SPIKE**.
Removing the background: own code (ESTIMATE). Offline: yes.
**Licence:** MuPDF and own code. Fits.
**Where:** S-07.

### F-56 Create form fields — later

**What:** Add text fields, check boxes and signature fields to a PDF.

**Feasibility:** The memo covers reading and setting fields only, not creating them (OD-26).
**Licence:** MuPDF. Fits.
**Where:** S-03.

### F-57 Reset form — v1

**What:** Clear all form fields, after confirming.

**Feasibility:** The same MuPDF calls as filling [E S15]. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** SH-04.

### F-58 Saved answers for forms — v2

**What:** Store the user's name, address and other common answers on the phone and insert them
into fields with one tap.

**Feasibility:** Own storage. Offline: yes.
**Licence:** Own code. Fits.
**Where:** S-02, S-06.

---

## F. Organising pages

General: page changes are made in the page organiser (S-05), show in the viewer at once, are
undoable, and are written to the file on Save. Whether links and the outline follow their pages
is **M4 KEPT** for reorder and for deleting *other* pages [SE §5]. Links and bookmarks that
point at a **deleted** page are cleaned up by the app (F-62).

### F-60 Reorder pages — v1

**What:** Drag pages (one or several) to a new place, or use "Move to..." with a page number.

**Acceptance criteria:**
- Given pages 1 to 10, when page 8 is dragged before page 2, then the order is 1, 8, 2 to 7, 9, 10.
- Given TalkBack, then "Move to..." is available on every page.

**Feasibility:** MuPDF `rearrangePages` [E S15]. **M4 KEPT** [SE §5]. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-05.

### F-61 Rotate pages — v1

**What:** Rotate selected pages 90° either way or 180°; the current page can also be rotated from
the document menu.

**Acceptance criteria:**
- Given page 2 rotated right and saved, then `pdfinfo` and a Poppler render show it rotated, and
  `qpdf --check` is clean.

**Feasibility:** Rotation by writing the page's `Rotate` entry (MuPDF has no rotate call).
**M4 KEPT** [SE §5]. Offline:
yes.
**Licence:** MuPDF. Fits.
**Where:** S-05, SH-04.

### F-62 Delete pages — v1

**What:** Delete selected pages, with Undo offered at once.

**Rules and limits:**
- At least one page must remain.
- **The app cleans up links and bookmarks that point at a deleted page.** MuPDF renumbers the
  links to other pages, but leaves those that point at the deleted page dangling; its own reader
  then jumps to page 1 [SE §5]. The app removes such links and bookmarks. The Undo message says
  so: "2 pages deleted. Links and bookmarks to them were removed." Undo brings both back.

**Acceptance criteria:**
- Given all pages selected, when Delete is tapped, then "A document needs at least one page" is
  shown and nothing is deleted.
- Given a bookmark and a link that point at page 4, when page 4 is deleted and the file saved,
  then `qpdf --json` shows no bookmark or link left whose destination is missing, and links to
  other pages still point at the right content.

**Feasibility:** MuPDF `deletePage` [E S15]. **M4 KEPT**, with the clean-up as app code (**CUT
from MuPDF**) [SE §5]. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-05.

### F-63 Insert blank page — v1

**What:** Insert a blank page before or after, at the neighbour's size, A4 or Letter.

**Feasibility:** MuPDF `insertPage` [E S15]. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-05, D-09.

### F-64 Merge documents — v1

**What:** Combine several PDFs into a new one, in a chosen order.

**Rules and limits:** The originals are unchanged; no half-written file is ever left behind.
**A pending file** (INV-1 (technical-approach §5), MIN-2): the reader uses the kept new version, or the backup
for "as last saved", never the possibly incomplete original. When a chosen file has an unfinished save, Merge uses its newer version and says so.

**Acceptance criteria:**
- Given A (3 pages) and B (2 pages), when merged, then the new file has 5 pages and A and B are
  unchanged.

**Feasibility:** MuPDF graft maps [E S15]. **M4 KEPT** for merge, insert and split [SE §5]; the
second file's links, bookmarks and form fields were not tested. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-08, X-01, X-02.

### F-65 Extract and split — v1

**What:** Save chosen pages or ranges ("1-3, 7") as a new PDF, or split every N pages.

**Acceptance criteria:**
- Given a 10-page file, when "2-4" is extracted, then a 3-page file is made and the original
  still has 10 pages.

**Rules and limits:** Links and bookmarks in the new file that point at pages left out are
cleaned up by the app, as for deleted pages (F-62). A1 tested split, but not its links
[SE §5], so whether MuPDF leaves them dangling is UNKNOWN; the app assumes it does.
**A pending file** (INV-1 (technical-approach §5), MIN-2): the reader uses the kept new version, or the backup
for "as last saved", never the possibly incomplete original.

**Feasibility:** MuPDF graft into a new document [E S15]. Split is **M4 KEPT** [SE §5]; links in
the result: UNKNOWN. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-05, D-08, X-02.

### F-68 Duplicate and copy pages — v2

**What:** Duplicate a page, or copy pages into another open document.

**Feasibility:** MuPDF graft [E S15]. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-05.

### F-69 Page numbers, header and watermark — later

**What:** Add page numbers, a header or footer, or a watermark to every page.

**Feasibility:** Not covered by the memo; possibly done as stamps (OD-26).
**Licence:** MuPDF. Fits.
**Where:** S-05.

---

## G. Creating and converting

### F-66 Images to PDF — v2

**What:** Make a new PDF from photos on the phone, one image per page, with page size and order.

**Feasibility:** MuPDF can create documents and insert pages [E S15]. Placing an image as page
content through Java is not in the memo (**SPIKE**, OD-26). Images are chosen with the system
photo picker (ESTIMATE; no permission needed). Offline: yes.
**Licence:** MuPDF and platform. Fits.
**Where:** S-12, S-01.

### F-67 Scan with the camera — later

**What:** Photograph paper pages, find their edges, straighten them and save as a PDF.

**Feasibility:** **ML Kit's document scanner is not possible** (a closed Google library; our inference from [E S40]).
Open alternatives: CameraX (AndroidX) for the camera and OpenCV for edge detection (ESTIMATE:
Apache-2.0; not researched by the team). Needs the camera permission. Offline: yes.
**Licence:** Fits if OpenCV's licence is confirmed (OD-20).
**Where:** S-13.

### F-75 Export pages as images — v2

**What:** Save selected pages as PNG or JPEG.

**Feasibility:** Render with MuPDF, then encode with Android's image encoder (ESTIMATE; standard
API). Offline: yes.
**Licence:** MuPDF and platform. Fits.
**Where:** SH-05.

### F-77 Reduce file size (compress) — v2

**What:** Save a smaller copy.

**Rules and limits:** Always a copy. Shows the size before and after.

**Feasibility:** MuPDF save with garbage collection and compression [E S28] gives a lossless
clean-up. Shrinking pictures (lower resolution) is not in the memo (**SPIKE**, OD-26). Offline:
yes.
**Licence:** MuPDF. Fits.
**Where:** SH-05, D-14.

### F-93 Export text — v2

**What:** Save the document's text as a plain-text file.

**Feasibility:** MuPDF structured text [E S15]; saved through the system save picker [P §4.1].
Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** SH-05.

---

## H. Protecting

### F-78 Add, change or remove a password — v2

**What:** Protect a document with a password, change it, or remove it (after entering the
current one).

**Rules and limits:** The app explains that a forgotten password cannot be recovered.

**Acceptance criteria:**
- Given a password added and the file saved, when the file is reopened anywhere, then the password
  is asked.

**Feasibility:** MuPDF save with an encrypt option [E S15][E S28]. Keeping existing AES-256
protection is KEPT [SE §6]; adding, changing and removing a password was not tested (**SPIKE**).
Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** SH-04, D-13.

### F-79 Redaction — v2

**What:** Mark text or areas, then apply, so the content is **permanently removed** from the file
(not just covered). The user confirms first (D-15).

**Rules and limits:** Always applied to a copy or after a clear warning. After redaction, saving
must be a full rewrite [E S28]. **Applied in place, it ends the undo history** (cycle 55): its
rewrite collects garbage, which drops deleted annotations' objects (F-43), so the redacted file is
reopened as the session's new base.

**Acceptance criteria:**
- Given a redacted word, when the saved file is read with `pdftotext`, then the word is not
  found, and a Poppler render shows the area removed.

**Feasibility:** MuPDF Redaction annotation [E S15]. That removal is real (text and images):
**SPIKE**. Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** S-03, D-15.

### F-94 Edit document properties — v2

**What:** Change title, author, subject and keywords; remove them for privacy.

**Feasibility:** Not in the memo for MuPDF (OD-26). Offline: yes.
**Licence:** MuPDF. Fits.
**Where:** D-10.

---

## I. Saving and sharing

### F-70 Save — MVP

**What:** Save writes the changes into the original file. The viewer always shows the save
state in the **save status line** under the file name (04, "The save status line").

**Rules and limits:**
- **Save in the top bar:** while there are unsaved changes, the viewer's top bar shows **Save** as
  a tonal button, next to the save status line (designer addition 2). With no changes it is
  hidden.
- **Editing waits while saving** (Q-02): reading and scrolling continue, but tools and form
  fields show as unavailable with **"Wait for the save to finish"** until the save is done.
- **No notification** for a long save that continues after the user leaves (Q-16). If Android
  closes the app meanwhile, the "last save did not finish" recovery covers it.
- Save model (DECIDED, OD-03, operator 2026-11-12): changes are kept safe automatically (F-72) and go into
  the original only on Save, or automatically when "Save automatically" is on.
- **Automatic saves do not run while a save is pending** (INV-1 (technical-approach §5)): the user
  resolves it through D-17 or Resolve first.
- **A rotation or a fold is not "leaving"** (cycle 48, from the architect's S-2 in rq-00852cbacc05):
  "Save automatically" saves when the user leaves the document (Back, closing it, or the app going to
  the background), but **doesn't save on a configuration change**, when the window is only rebuilt.
- **An automatic save that doesn't end in "saved"** (cycle 46, the lead's decision on the architect's LOW-2 in
  rq-9f47c4976a52): **the save status line says "Not saved: *reason*"**, with the short reasons that exist (for
  example "Not saved: storage full"). **No dialog appears**: D-07 or the failure dialog comes at the next manual
  Save. **There is no timer retry**; the next change, or leaving, tries again. When the file changed elsewhere, or
  the app can't tell, the line is **"Not saved: the file may have changed elsewhere"**: one wording that is true for both cases (cycle 47,
  the lead's decision on the reviewer's MIN-2 in rq-51b4b6bba29a; a new short reason).
- **Automatic saves do not lock editing** (MIN-4). During an automatic save, tools and fields
  stay usable while the new version is copied and checked; edits made meanwhile are already
  kept safe in the journal and go into the next save. A new automatic save never starts while
  one is still writing or checking. Only writing the new version to private storage (step 3.2
  in technical-approach §5) **and the switch to the saved file afterwards** (cycle 19) pause
  editing. **The pause lasts as long as the write**, because edits wait for the session's lock
  during the whole write (cycle 24). On the x86_64 emulator, an incremental write of a 100 MB,
  1,000-page file took about 1.0 to 1.2 s (WO-3's measurement, **emulator only**; a phone is
  UNKNOWN until P13). "Wait for the save to finish" applies to a Save the user taps.
- Save follows the safe-save design that spike B1 proved ([technical-approach.md](technical-approach.md)
  §5): the complete new version is written to private storage and checked; the original is
  backed up and a journal is written; the new version is written with `"wt"` (never plain
  `"w"`) and read back patiently; a mismatch puts the backup back; a leftover journal is
  repaired at the next start [SP Test 3].
- **The honest guarantee.** The system file picker offers no atomic replace [P §4.4]. **Between a
  kill during the copy and the next start, the original can be half-written.** No overwrite can
  avoid that window; **only Save a copy has no window**, because it never touches the original
  [SP Test 3]. What the app guarantees is this: **the full new version stays safe in private
  storage until the copy is confirmed, and the user's changes are never lost.** At the next
  start the interrupted save is offered again (D-17). Where a provider allows an atomic swap
  (writing a sibling file and renaming it), the original is never incomplete (**SPIKE P3c**,
  optional).
- **A repaired file is saved only as a copy** (F-05): Save becomes Save a copy, with the repaired
  warning.
- **An interrupted save is finished, not forgotten.** If the copy did not finish (the app was
  killed, access was lost, the phone turned off), then on the next start home marks the file
  "The last save did not finish", and opening it shows **D-17** with **Finish saving** (copy the
  kept new version over the original again), **Save a copy**, and **Restore the old version**
  (after a D-11-style confirmation: "Restore the old version of *name*? Your newer changes will be deleted." Restore / Cancel). The kept new
  version, the backup and the journal are deleted only when the original itself is confirmed
  intact by a read-back (**INV-1** ([technical-approach.md](technical-approach.md) §5)): after Finish saving succeeds, or after a confirmed
  Restore. **Save a copy alone never deletes them** (NEW-1). **After a confirmed Restore, the
  changes of that save are gone for good:** once the restored original is confirmed intact as
  the old version, the app's record of those changes is cleared too, so they never come back
  as unsaved edits and the change count is 0 (cycle 17; technical-approach §4 "The edit
  ledger").
- **Restore the old version** (OD-29, DECIDED by the lead, 2026-11-12) is offered in two cases:
  - the file still matches the **pre-copy record** (the interrupted copy never started
    writing): once a read-back of the file matches the backup's hash (the file is confirmed
    intact as the old version), Restore deletes the kept new version;
  - the **backup of the original** is intact (its hash matches the one recorded before the
    copy): Restore first runs the same "changed elsewhere" check as Save, then writes the
    backup back with `"wt"` and a patient read-back.
- **Restore deletes nothing until the restored file passes the read-back.** Only when it is
  confirmed intact as the old version are the kept new version, the backup and the journal
  deleted. If the read-back does not match, the
  app keeps **both** the kept new version and the backup, keeps the journal, and says: "Couldn't restore the old version. Your newer version and the backup are both kept. Try again, or Save a copy."
  (the "Restore failed" state in 04, with **Save a copy…** as the default button, then Try again
  and Cancel back to D-17, where Finish saving and Save a copy stay offered; R3-1, design round 3).
  The default is Save a copy because it never writes over the original. Restoring from
  the backup after a kill ran in **P3e (M0): KEPT**, with real `kill -9` runs too; real
  providers are UNTESTED.
- **Save failed, then putting the original back failed** (S1, lead decision, design round 2): if the read-back
  after writing does not match **and** the backup written back also fails its read-back, the
  app deletes nothing. The kept new version, the backup and the journal all stay, and the save
  counts as interrupted: home marks the file "The last save did not finish", and the next open
  shows **D-17 in its "copy started" form**: "The file may be incomplete. Your complete new
  version is safe on this phone." **In the open session** (MIN-1; the wording from design round 3), the app at
  once shows "Couldn't finish saving over this file", with D-17's copy-started sentence "The file may be incomplete. Your complete new version is safe on this phone."
  The info box says "Nothing is lost. The check after writing failed, and putting the backup back failed too. Your *N* changes and the backup of the old version are kept on this phone. Use Save a copy now, or open the file later to finish saving or restore the old version."
  The buttons are **Save a copy…** (the default) and **Not now**, and the save status line says
  "Not saved: the file may be incomplete". After Not now, the viewer shows the "Opened from the kept new
  version" state (the hint "The last save did not finish", with Resolve, which shows D-17 in
  its "copy started" form), and the status line keeps saying "Not saved: the file may be incomplete"
  **until the save is resolved** (the lead's decision, design round 4). It **never** says "Your original is back" here.
- **Never a new backup while a save is pending** (MAJ-1, lead decision, 2026-11-12). While a
  save is pending (the kept new version, the backup and the journal still exist: after S1,
  after Later in D-17, or after any interrupted or failed save), the app **never takes a new
  backup** and never replaces the journal's pre-copy record. Any **Save or Finish saving
  continues the pending save** (INV-1 (technical-approach §5); Save a copy writes only a new file, below),
  using the existing backup and the pre-copy record (with
  the changed-elsewhere check against that record). A new backup is taken only after the
  pending save has finished and been confirmed, or after the old version has been restored and
  confirmed. Edits made after Later or S1 go into a new pending file; the earlier one is kept
  until the save is confirmed, because the prefix rule compares against what was actually
  copied (ESTIMATE). **Run in P3e (M0): KEPT** (row R3); real providers UNTESTED.
- **Save a copy during a pending save** (NEW-1, lead decision, 2026-11-12) writes the new
  version to the new file only. It **keeps the backup and the journal** (and the kept new
  version). The original stays marked "The last save did not finish", and D-17 (Finish saving,
  Restore the old version) stays available for it (INV-1 (technical-approach §5)).
- **When the original is gone** (MIN-3): if a pending save's file is deleted or moved, or the
  app loses access to it, home marks it "Not available", and D-17 opens in its **"Not
  available" form**: "This unfinished save holds *size* on this phone. The file can't be found, so the save can't be finished here." It offers **Find file**, the **default** (filled): it only opens the system
  picker and writes nothing, and once the file is found the normal D-17 and its checks apply (design round 4);
  **Save the new version as a copy**; **Save the old version as a copy** (from the backup, if its
  hash matches the record); and **Later**, which is also what Back and a tap outside do.
  **The found file's new address is written into the save journal** with the same
  write-and-rename; the pre-copy record and the backup stay unchanged, so the next start, Finish
  saving and Restore all point at the found file. Once a copy of
  the new version is confirmed intact by its read-back, it also offers **Remove this unfinished
  save**, which asks first: "Remove the unfinished save of *name*? This deletes the newer version and the backup of the old version kept on this phone (*size*). Your newer version is safe in *copy name*." Remove / Cancel. Cancel is the default. This is the only way
  a pending save ends without a confirmed original, and it never loses the user's newer work
  (INV-1 (technical-approach §5)).
- **One pending save per file** (NIT-B, v2 with F-92): every window on the file shares it, and
  only one window can run a save for that file at a time.
- **Nothing else deletes a pending save** (INV-1 (technical-approach §5)): Save automatically does not run
  while a save is pending; Discard then drops only the edits made after Later or S1; Delete
  file, Revert, Restore the original (v1) and Remove from list are not offered until it is
  resolved; Delete all drafts, Clear recent files and the 30-day removal skip it (F-03, F-72).
- **"Changed elsewhere" during a Restore:** if the check finds the file changed by another app
  (or can't tell), D-07 appears in its **Restore form**, with **Restore anyway** (put the old
  version back over the other app's version), **Save a copy** (of the kept new version) and
  **Cancel** (the default; back to D-17).
- **Restore is unavailable, with a reason, only when neither holds.** If the copy had started
  writing and the backup can't be used, the reason is: "The file was partly overwritten by the interrupted save, and the backup of the old version can't be used, so the old version can't be restored here. Save a copy keeps your work." **If the file is there
  but can't be read (the app can't confirm the old version)** and the backup can't be used (cycle 45), the reason is:
  "The app can't confirm that the old version is still intact, so it can't be restored here. Save a copy keeps your work."
- **Later** in D-17 opens the document **from the kept new version, marked unsaved**. The
  possibly incomplete original is not shown or trusted until the save is finished or the old
  version is restored. A lasting hint offers **Resolve**, which shows D-17 again.
- **The status line after Later or S1:** the status line follows what the user's file may be, not how the user got there (the lead's decision, cycle 7). Whenever the original **may be
  incomplete** (D-17's copy-started form, including after Later and after S1; **"can't tell" counts as "may be incomplete"**), it says
  "Not saved: the file may be incomplete" **until the save is resolved**. When **the copy never
  started** (the file is still the old complete version), it shows the normal change count,
  "N changes, not saved yet". Both come with the lasting hint "The last save did not finish" and
  Resolve.
- **Later does not open a way round the check.** After Later, the changed-elsewhere baseline
  stays the **pre-copy record** (with the prefix rule) until the save is finished, so any Save
  runs the same check as Finish saving. It is never reset to the file's state when Later
  opens.
- **Finish saving never silently overwrites another app's change.** Before writing anything,
  Finish saving runs the same "changed elsewhere" check as Save (below). If the file was changed
  elsewhere, or the app can't tell, **D-07** appears, in its normal or "can't tell" form. The
  check allows for the app's own interrupted copy: a file that matches the values recorded just
  before that copy began, or that is only a partly written copy of the kept new version (its
  bytes are the start of the new version), counts as unchanged. Anything else counts as changed
  elsewhere (**P3b: KEPT**, also with no size and no time).
- Save is offered only if the destination supports writing; otherwise it becomes "Save a copy"
  (D-05) [P §4.4].
- **File changed elsewhere** (round-1 F-76, merged here): if the original changed since it was
  opened, D-07 offers Save a copy, Overwrite or Cancel. The app compares the size and the
  last-modified time recorded at open. Some providers report neither, since size "can be null"
  [P §4.2]. **The checksum hardening** (the lead's decision, cycle 10): the app also compares a
  checksum of the original taken at open (while the working copy is made) with the checksum of
  the backup copy, which the save computes anyway before the destination is touched. **When the
  working copy is made, the file's size and time are also compared with the open-time record**;
  if they differ, the file counts as changed elsewhere, and D-07 shows before anything is written
  (the lead's decision, cycle 11 round 2). The checksum comparison catches a replacement with
  the same size and the same modified time, which size and time alone miss. **When no checksum
  was taken at open**, size and time decide if the provider gives them; if it gives neither,
  D-07 says "The app can't tell whether this file was changed elsewhere" and offers the same
  choices. Nothing is written before D-07 asks. **P3b: KEPT** (109 checks, Android 17 and 10).
  **Known limit:** on a provider that gives no size and no time, a replacement between the open and the working copy is not detected, because nothing describes the file before the copy; with size and time, only a replacement that keeps both the same is missed.
- With "Keep the original when saving" (v1, F-36), the first save over a file first keeps its
  original version.

**Acceptance criteria:**
- Given an annotation, then "unsaved changes" shows; after Save it goes away and the file holds
  the annotation.
- Given full storage, when saving, then "Not enough space to save" appears, the original is
  unchanged (the copy never started), and the changes remain.
- Given the app killed while copying over the original, then on the next start the file is
  marked "The last save did not finish", D-17 offers Finish saving, Save a copy, Restore the old
  version (where allowed) and Later, and Finish saving or Save a copy produces a complete file
  that passes `qpdf --check`.
- Given D-17, when the user taps Later, then the viewer shows the kept new version, marked
  unsaved, and never the incomplete original.
- Given an interrupted save that never started writing, when the user confirms Restore the old
  version, then the file is byte for byte the version from before the save, and the kept new
  version is deleted once that is confirmed intact by the read-back.
- Given an interrupted save that had already started writing and an intact backup, when the
  user confirms Restore the old version, then the backup is written back, the file is byte for
  byte the version from before the save (checked by read-back), and the kept new version is
  deleted only after the file is confirmed intact.
- Given an interrupted save that had already started writing and a backup that can't be used,
  then Restore the old version is unavailable, with the reason.
- Given an interrupted save whose file is there but can't be read and a backup that can't be
  used, then Restore the old version is unavailable, with the "can't confirm" reason.
- Given an intact backup, and another app has replaced the file since the interrupted save, when
  the user taps Restore, then D-07 appears in its Restore form (Restore anyway, Save a copy,
  Cancel) before anything is written, and Cancel returns to D-17.
- Given Restore from the backup, when the read-back does not match, then nothing is deleted: the
  kept new version, the backup and the journal all remain, and the app shows "Couldn't restore
  the old version. Your newer version and the backup are both kept. Try again, or Save a copy."
- Given a save whose read-back does not match, and the backup written back also fails its
  read-back, then nothing is deleted, the app at once shows "Couldn't finish saving over this
  file" with Save a copy… as the default and the status line "Not saved: the file may be incomplete" (never "Your
  original is back"), and the next open
  shows D-17 with "The file may be incomplete. Your complete new version is safe on this
  phone."
- Given a pending save after S1 (or Later), when the user taps Save, then the existing backup is
  kept and used, and no new backup replaces it. The journal's pre-copy record is unchanged too.
- Given the copy-started state, when the user taps Save a copy and it succeeds, then the copy
  holds the new version, and the backup, the journal and the D-17 marker for the original
  remain.
- Given a pending save, when the user taps Discard, Delete all drafts or Clear recent files, or
  30 days pass, then the backup, the kept new version and the journal remain.
- Given a pending save whose file another app has deleted, when the user opens its entry and
  declines Find file, then D-17's "Not available" form shows the space held, and Remove this
  unfinished save is not offered until Save the new version as a copy has succeeded; once the
  copy is confirmed intact and the user confirms, the kept new version, the backup and the
  journal are removed, and the copy holds the new version.
- Given a pending save, when the user shares the original, then the attachment is the old
  version from the backup (or Share original is unavailable with the reason), never the file at
  its location.
- Given a repaired file, when the user saves, then the original is not written and Save a copy
  is used.
- Given Later, then Save, after another app replaced the file: D-07 appears first.
- Given an interrupted save, and another app has replaced the file since, when the user taps
  Finish saving in D-17, then D-07 appears before anything is written, and Cancel leaves the
  other app's file untouched.
- Given an interrupted save on a provider that reports no size and no modified time, and a file
  that can't be read back, when the user taps Finish saving, then D-07 appears in its "can't
  tell" form before anything is written.
- Given another app changed the file, when Save is tapped, then D-07 appears.
- Given another app replaced the file with one of the same size and the same modified time, when
  Save is tapped, then D-07 appears before anything is written to the file (the checksum
  hardening).
- Given a successful save, then the status line shows "Saved just now", and after about a minute
  (ESTIMATE) "No changes"; the next edit shows "1 change, not saved yet".
- Given a provider that reports no size and no modified time, when Save is tapped, then the
  checksum comparison runs, or D-07 shows its "can't tell" form.
- [ ] A shorter saved file leaves no old bytes at the end (the `"w"` problem [P §4.4]).

**Feasibility:** [P §4.4]; incremental save when allowed [E S15][E S28]. **M8 / P3 KEPT** with a
fake provider on Android 10 and 17 (journal, backup, `"wt"`, patient read-back, repair at the
next start). **CUT:** plain `"w"`, which tore the file even with an honest provider. **UNKNOWN:**
real providers [SP Test 3]. Offline: yes for local files.
**Licence:** Own code, MuPDF, platform. Fits.
**Where:** S-01, S-02, S-03, S-05, SH-04, D-05, D-07, D-17.

### F-71 Save a copy — MVP

**What:** Save the document with its changes as a new file, through the system save picker; the
copy becomes the open document.

**Rules and limits:** The copy is saved in **Downloads by default**; **Change** opens the system
save picker (Q-04). The app writes its own new file to Downloads through Android's media store,
which needs no storage permission for files the app creates [P §4.4]. The result is named by
file name only, because Android shows no folder path. The system save picker never overwrites;
it makes a new name [P §4.1]. The default name is the original plus " (edited)" (wording is
design work). **During a pending save** it writes the new file only and deletes nothing: the
original stays marked "The last save did not finish", with D-17 (F-70, NEW-1, INV-1 (technical-approach §5)).

**Acceptance criteria:**
- Given changes to A.pdf saved as A-signed.pdf, then A-signed.pdf has the changes, A.pdf does
  not, and the viewer shows A-signed.pdf.

**Feasibility:** `ACTION_CREATE_DOCUMENT` [P §4.1]. Offline: yes.
**Licence:** Platform. Fits.
**Where:** SH-04, X-02, D-05.

### F-72 Change protection and recovery — MVP

**What:** Every change is kept safe as it is made. After a crash, a memory kill or a restart,
the app restores the user's place, or offers to restore the changes (D-03). Leaving with unsaved
changes asks what to do (D-02).

**Rules and limits:**
- The edit journal is written within 2 seconds (ESTIMATE) and always when the app goes to the
  background (`onStop`) [P §8.2 rule 8].
- Drafts are kept until saved or discarded; after 30 days (ESTIMATE) home warns before removing
  them, in the design's wording: "Unsaved changes will be removed soon. "*name*" has changes from
  30 days ago that were never saved. They'll be removed in 3 days unless you open the file and
  save them." Open it / OK. The draft is removed only when at least 3 days (ESTIMATE) have passed
  **since the warning was first shown** on Home; it is **never removed while the warning has not
  been shown** (MIN-3). Its home entry shows "Unsaved changes, 30 days old". **A warning counts only
  when it was shown after the draft's last change, and a saved draft forgets its record** (cycle 46,
  from the architect's MAJ-1 in rq-9f47c4976a52), so a warning shown for an earlier draft never lets
  a later draft of the same file be removed without its own warning.
- If the original changed meanwhile, recovery (D-03) offers **only "Restore as a copy"**, plus
  Discard and Cancel. It never restores the changes over the changed file (lead decision, design round 2).
  If the app can't tell whether the file changed, D-03 uses the same changed form (NIT-1).
  **Discard in the changed form reopens the document from the user's file as it is now**, with a fresh
  working copy (cycle 46, the lead's decision on the architect's LOW-3 in rq-9f47c4976a52), so the user sees
  the other app's version, not the one the draft was made on.
- **A pending save is never removed by age, by Delete all drafts or by Discard** (**INV-1** ([technical-approach.md](technical-approach.md) §5)):
  its backup, kept new version and journal stay, and its home marker stays until the user
  finishes the save or restores the old version. D-03 is never shown for a pending save;
  D-17 is.
- Swiping the app away cannot ask a question, so the draft is kept and D-03 appears next time.
- Discard (from SH-04) asks first (D-11).
- Drafts of protected documents are encrypted (how: OPEN A-26, OD-27).

**Acceptance criteria:**
- Given an annotation 3 seconds ago, when the process is killed, then reopening shows D-03, and
  Restore brings the annotation back.
- Given a 31-day-old draft and an app not opened since day 30, then the draft is still there and
  the warning shows on the next Home; the draft is removed no sooner than 3 days after that.
- Given a draft, and another app has changed the file since, when D-03 appears, then it offers
  Restore as a copy, Discard and Cancel, and no Restore over the changed file.
- Given unsaved changes and no sheet or mode open, when the user uses system Back, then D-02
  appears.
- [ ] Recovery works on `pdf-phone`, `pdf-fold` and `pdf-flip` with "Don't keep activities" on.

**Feasibility:** Own journal and working copy ([technical-approach.md](technical-approach.md)
§5, §6). Offline: yes.
**Licence:** Own code. Fits.
**Where:** D-02, D-03, D-11, S-01, S-02.

### F-29 Revert — v1

**What:** "Revert to last saved" throws away the unsaved changes and shows the file as it was at
the last save. "Restore the original" (with F-36) brings back the version from before the app
first saved over the file.

**Rules and limits:** Both ask first (D-11, in its revert and restore forms), because they cannot
be undone. Restoring the original writes it back through the same safe-save steps as F-70.
"Revert to last saved" replaces the MVP's "Discard changes" wording; the behaviour is the same.
**Neither is offered while a save is pending**; Restore the old version (D-17) is the way back,
and a new save would need a new backup, which F-70 forbids then (INV-1 (technical-approach §5)).
Added in round 3 (MIN-14, lead's decision); OD-04.

**Acceptance criteria:**
- Given unsaved changes, when the user reverts to last saved, then the document shows the saved
  version and the unsaved marker is gone.
- Given a file saved over once with "Keep the original" on, when the user restores the original,
  then the file matches the original byte for byte.

**Feasibility:** Own journal and kept versions ([technical-approach.md](technical-approach.md) §5).
Offline: yes.
**Licence:** Own code. Fits.
**Where:** SH-04, D-11.

### F-36 Keep the original when saving — v1

**What:** A setting, and a choice in D-02 and on the first Save of each file: "Keep the
original". The first save over a file first keeps its original version, so the user can
restore it later (F-29) or save it as a copy.

**Rules and limits:**
- The original is kept in the app's private storage, one version per file (only the version
  from before the app's first save), until the user removes it or 30 days pass (ESTIMATE). Home
  marks files that have a kept original. **While a save is pending** for the file, its kept
  original is never removed, by Clear or by age, because the save backup can be it (INV-1 (technical-approach §5)).
- Writing the original next to the file in its folder needs a folder grant or provider copy
  support (ESTIMATE). That is offered only where available (**SPIKE P3d**).
- The space used is shown in Settings, with a clear action.
- Added in round 3 (MIN-14, lead's decision; it serves U4's "never overwrite the original by
  accident"); OD-04.

**Acceptance criteria:**
- Given "Keep the original" on, when a file is saved twice, then one kept original exists, and it
  is the version from before the first save.
- Given little free space, then the app says the original cannot be kept, and asks before saving.

**Feasibility:** Own code; private storage. Offline: yes.
**Licence:** Own code. Fits.
**Where:** D-02, S-06, SH-04.

### F-73 Share — MVP

**What:** Share through the system share sheet. With unsaved changes, the user chooses "with
changes" (a temporary copy) or "original".

**Rules and limits:** **The temporary copies are removed after about a day** (ESTIMATE; cycle 37, from the architect's
LOW-2 in rq-a453624611e1): those older than 24 hours go at the next share or the next look at Home, a daily alarm removes
them even when the app isn't used, and Android may clear the app's cache sooner. So they normally go within a day; a
restart of the phone, or a delayed alarm, can keep one longer until the app runs again. No exact alarm and no start-up
receiver are used: the copies are files the user chose to send, in the app's private cache.
**While a save is pending** (MIN-1, INV-1 (technical-approach §5)), "original" never sends the file at its
location, which may be half-written: it becomes **"Share the old version"**, a temporary copy
of the backup, when the backup's hash matches the record; otherwise it is unavailable with
"The file may be incomplete. Share with changes, or finish saving first." "With changes" shares the kept new version with any later edits.
**While the document is read-only** (technical-approach §4; cycle 37, from the architect's LOW-1 in rq-a453624611e1),
"Share original" stays (or "Share the old version", under the same rules), and **"Share with changes" is shown as
unavailable** with "Earlier unsaved changes can't be shown on this file, so they can't be shared yet."

**Acceptance criteria:**
- Given unsaved annotations shared "with changes", then the attachment has them and the original
  does not.

**Feasibility:** A file share through a content provider (ESTIMATE: AndroidX `FileProvider`) and
the system share sheet. Offline: yes (sending needs the receiving app).
**Licence:** Platform and AndroidX. Fits.
**Where:** SH-05, X-03.

### F-74 Print — v1

**What:** Print through the phone's print service, with or without annotations.

**Rules and limits:** Unavailable when the author restricted printing. **A pending file** (INV-1 (technical-approach §5), MIN-2): the reader uses the kept new version, or the backup
for "as last saved", never the possibly incomplete original.

**Feasibility:** Android's print framework (ESTIMATE; standard API, not in the memos, OPEN A-29).
Pages are rendered by MuPDF. Offline: yes for local printers.
**Licence:** Platform and MuPDF. Fits.
**Where:** SH-05, X-04.

---

## J. Whole app

### F-80 Settings — MVP

**What:** The settings in [10-settings.md](10-settings.md).

**Acceptance criteria:**
- Given a changed setting, when the app restarts, then it is kept.
- Given Reset, then settings return to defaults; signatures and recent files are untouched; the
  memory of the Office notices shown is cleared (F-98, cycle 65), and so is the memory of the forms
  notices shown (F-50, cycle 70).

**Feasibility:** AndroidX DataStore (ESTIMATE) or own storage. Offline: yes.
**Licence:** AndroidX. Fits.
**Where:** S-06.

### F-81 Adaptive layout and continuity — MVP

**What:** Every screen works in every window: Compact, Medium and Expanded width (and Large and
Extra-large, which use Expanded), split screen and free-form windows, portrait and landscape.
Nothing the user was doing is lost when the window changes.

**Rules and limits:** Exact rules for each screen are in [06-foldables.md](06-foldables.md),
following [P §8.2]. Includes surviving a move to or from a flip phone's cover screen without a
crash or data loss [P §8.2 rule 8].

**Acceptance criteria:**
- [ ] Every line of the continuity checklist in 06 passes on `pdf-fold` after 20 folds and unfolds
      (**P1 KEPT** on `pdf-fold`, 82 of 82 checks [SP Test 1]; real hardware: P13).
- Given page 37 and an unsaved stroke, when the device is unfolded, then page 37 is in view, the
  pen is still active, and the stroke is still there.
- Given a phone in landscape (Expanded width, Compact height), then S-02 shows one page with the
  compact-height rules in 06, not a two-page spread.
- **Surviving a real flip cover screen: UNVERIFIED UNTIL HARDWARE** (OD-21). No team emulator has
  a cover screen [P §2.9]. Emulator subset that runs now: on `pdf-fold`, switch to
  `REAR_DISPLAY_MODE` and between `CLOSED` and `OPENED` (device states listed in [P §2.9]) with a
  document open and unsaved edits: no crash, no lost edit. Also force a small, nearly square
  window of about 300 x 300 dp (`DeviceConfigurationOverride.ForcedSize` [P §2.8]): the page is
  shown and scrollable.

**Feasibility:** Window size classes, `ViewModel` and saved state [P §2.1][P §2.4]. Offline: yes.
**Licence:** AndroidX. Fits.
**Where:** all screens; see [06-foldables.md](06-foldables.md).

### F-82 Book posture layout — v1

**What:** Half-open with a vertical fold: two pages, one on each side of the fold, or the page on
one side and a panel on the other. Nothing important is drawn across the fold.

**Acceptance criteria:**
- Given `pdf-fold` half-open in book posture, then nothing sits on the fold's bounds, and returning
  to flat keeps the page.

**Feasibility:** `FoldingFeature` HALF_OPENED with a VERTICAL fold [P §2.2]; Google names book
posture for reading [P §2.2]. **SPIKE P4.** Offline: yes.
**Licence:** AndroidX. Fits.
**Where:** S-02, S-03, S-04, S-05.

### F-95 Tabletop posture layout — later

**What:** Half-open with a horizontal fold: the page on the top half, controls and thumbnails on
the bottom half.

**Feasibility:** Posture is reported [P §2.2], but no PDF reader was found doing this; treat it as
a later enhancement [P §3][P §8.2 rule 6]. Testable on `pdf-flip` and `pdf-fold` [P §2.9].
Offline: yes.
**Licence:** AndroidX. Fits.
**Where:** S-02, S-03, S-04, S-05.

### F-83 Cover screen reading layout — later

**What:** A layout made for a flip phone's small outer screen.

**Rules and limits:** Not in v1 (work order round 2; [P §8.2 rule 8]). Surviving a cover screen is
part of F-81 and is in the MVP.

**Feasibility:** Makers decide which apps may run there [P §2.6]. **No team emulator has a cover
screen** [P §2.9], so a real device is needed (OD-21). Offline: yes.
**Licence:** Own code. Fits.
**Where:** S-02.

### F-84 Stylus — MVP

**What:** A stylus draws and fingers scroll ("Draw with stylus only"); palms are ignored; pressure
changes width where the stylus reports it; the eraser end or button erases.

**Rules and limits:** Android flags palm touches as cancelled (API 33 and later); on API 32 and
lower this works only for single-finger touches [P §6.3]. "Draw with stylus only" is the reliable
fallback [P §6.3].
- **What a cancel does to a stroke** (cycle 63, the lead's decision, from WO-20 round 4's
  integration; 06 S-03 "Fold or unfold mid-task" says the same):
  - **A system cancel completes the stroke drawn so far** (it is saved as drawn): the screen under
    the pen or finger leaving (a fold, an unfold, a recreation); Compose's cancel with no pointer in it; and **a
    stylus's** Android cancel (`ACTION_CANCEL`).
  - **A cancel is dropped, and nothing is saved,** for: a palm-flagged lift (`FLAG_CANCELED`); the pen
    taking over from a finger; a second pointer of the same kind (two fingers are the viewer's); and
    **a finger's** Android cancel (`ACTION_CANCEL`), because the touch controller's palm rejection
    sends that too, and **a palm's path must never become a line**.
  - **A markup drag follows the same list** (cycle 64, F-40): a system cancel marks the text from
    the start to the last point; the dropped cases mark nothing. **A move or a resize** (F-43) is
    applied only at the lift; any cancel leaves the annotation where it was.
- **A drawn stroke that leaves its page** (cycle 61, the lead's decision on WO-20 round 4's review
  rq-896944c2792a): a stroke of the Pen or the Highlighter pen **stays on the page it began on**,
  and **its points beyond the page's edge are put on the edge (clamped)**. That is the MVP rule, as
  WO-20 round 4 builds it. **Later** (not the MVP): **clipping** (the visible line ends at the edge)
  or **splitting** the stroke onto the next page.
- **The eraser off the page** (cycle 61 round 2, the lead's decision on the architect's point):
  **the eraser's points beyond the page's edge erase nothing; they are dropped, not clamped.** The
  eraser acts only where it is on the page. Clamped, a sweep off the page would drag it along the
  page's edge and remove strokes there that the reader never touched.
- **The offer** the first time a stylus draws (designer addition 5): "Draw with the stylus only?
  Your finger would scroll and zoom, so you can't mark the page by accident. You can change this
  in Settings." **Not now** / **Turn on**. Back or a tap outside means Not now. It is shown
  once.

**Acceptance criteria:**
- Given "Draw with stylus only", when a finger drags, then the page scrolls; when the stylus
  draws, then ink appears.
- Given a stroke whose lift Android flags as cancelled (`FLAG_CANCELED`, a palm), then that stroke
  is removed and the page is redrawn.
- Given a stroke in progress (a stylus or a finger), when the Activity is recreated (a fold, an
  unfold, a rotation), then the stroke drawn so far is saved (cycle 63).
- Given a finger's stroke in progress, when Android cancels the touch (`ACTION_CANCEL`), then nothing
  of it is saved (cycle 63).
- Given the Pen, when a stroke starts on a page and goes past its bottom edge into the next page,
  then the whole stroke is on the first page, and its points past the edge lie on the edge
  (cycle 61).
- Given a stroke along a page's bottom edge (x 200 to 400 pt), when the eraser crosses the edge
  beside it (at x 100 pt) and then moves along the gap past it (to x 500 pt), then the stroke is not
  removed (cycle 61 rounds 2 and 3; clamping would remove it).
- **Palm rejection quality, pressure and latency: UNVERIFIED UNTIL HARDWARE** (OD-21). These need
  a real stylus device [P §6.3]: "Given a palm resting while drawing, then no extra mark remains";
  pressure changes the width; NFR-08 latency.
- **Emulator subset that runs now:** inject stylus and finger events (for example
  `adb shell input stylus swipe ...` and `adb shell input touchscreen swipe ...`, a command the
  review suggested; ESTIMATE that the emulator keeps the tool type). Check tool-type routing,
  "Draw with stylus only", the eraser tool type, and what a cancel does to a stroke (completed or
  dropped, cycle 63; with synthetic cancel events in an instrumented test).

**Feasibility:** Tool type, cancel flags, Jetpack Ink, graphics-core [P §6.3]. **SPIKE P6 needs a
real stylus device** (OD-21); the subset above does not. Offline: yes.
**Licence:** Platform and AndroidX. Fits.
**Where:** S-03, S-06.

### F-85 Keyboard and mouse shortcuts — v1

**What:** The full shortcut table and mouse features in [07-input.md](07-input.md) (Google's Tier
2 items). Basic keyboard and mouse use (typing, click, select, scroll) works in the MVP, as Tier 3
requires [P §6.4].

**Acceptance criteria:**
- Given a keyboard, when Ctrl+F is pressed in the viewer, then search opens.
- Given a mouse, when Ctrl and the wheel are used, then the page zooms at the pointer.

**Feasibility:** Compose key handling [P §6.4]. Offline: yes.
**Licence:** AndroidX. Fits.
**Where:** all screens; the shortcut list is in S-09.

### F-86 Accessibility, Level 1 — MVP

**What:** Every control works with TalkBack, Switch Access, a keyboard and 200% text. Each page
announces "Page 3 of 40" and its text. Nothing depends on colour alone. Details in
[08-accessibility.md](08-accessibility.md).

**Feasibility:** Pages we draw are invisible to TalkBack unless we add semantics [P §6.1]; page
text from MuPDF structured text [E S15]. **SPIKE P5.** Offline: yes.
**Licence:** AndroidX and MuPDF. Fits.
**Where:** all screens.

### F-97 Accessibility, Level 2 (tagged PDFs) — later

**What:** Reading order, headings and alternative text from tagged PDFs, as Acrobat does
[P §6.1].

**Feasibility:** Not found for any engine in the memos (OD-26). Offline: yes.
**Licence:** MuPDF and own code. Fits.
**Where:** S-02.

### F-98 Other file types, read only — when possible

**What:** Foldmark also opens e-books, plain text and Markdown, web pages saved as files, Office
documents, XPS, comic archives, images and SVG, **to read only**. The operator's decision
(2026-11-19): "Add the support when possible, read only for everything. Editing is for some future
release." It is **"when possible"**: a free builder builds it when idle; it never blocks the MVP
(02, plan M9).

**Rules and limits:**
- **Which formats** (cycle 53). **Verified** in MuPDF 1.28.0's source (`document-all.c`, the
  handlers in `source/html/`, `source/cbz/`, `source/xps/`, `source/svg/`) and in the strings of the
  `libmupdf_java.so` we ship (`com.artifex.mupdf:fitz` 1.28.5, built with every document handler on),
  both on 2026-11-19. **Opening a sample file of each format on the emulator is the plan's first
  check** (WO-29); a format whose sample doesn't open is taken off this list before it ships.
  **WO-29's first step** (2026-11-22, cycle 57): one sample of each format below, made by the
  project, opens by path under every extension in the table and from its bytes with its MIME type,
  draws its first page, and (where it has text) finds its known word, on `pdf-phone` and
  `pdf-phone-api29` (Android 10) (`testing/fixtures/OTHER-FORMATS.md`).

  | Kind | Formats (extensions) | MIME types the app accepts |
  |---|---|---|
  | **Flowing** e-books | EPUB (`.epub`); FictionBook (`.fb2`); MOBI and PRC (`.mobi`, `.prc`, `.pdb`) | `application/epub+zip`, `application/x-fictionbook`, `application/x-mobipocket-ebook` |
  | **Flowing** text | Plain text (`.txt`, `.text`, `.log`); **Markdown** (`.md`), **shown formatted** (MuPDF turns it into HTML with cmark-gfm: headings, lists, tables); HTML and XHTML files (`.html`, `.htm`, `.xhtml`) | `text/plain`, `text/markdown`, `text/html`, `application/xhtml+xml` |
  | **Flowing** Office, **approximate layout** | Word (`.docx`), Excel (`.xlsx`, one table per sheet), PowerPoint (`.pptx`, one block per slide), Hancom (`.hwpx`) | the three OOXML types (`application/vnd.openxmlformats-officedocument.wordprocessingml.document`, `…spreadsheetml.sheet`, `…presentationml.presentation`), `application/vnd.hancom.hwpx`, `application/haansofthwpx` |
  | **Fixed** | XPS (`.xps`, `.oxps`); comic archives (`.cbz`, `.cbt`); images: PNG (`.png`), JPEG (`.jpg`, `.jpeg`, `.jfif`), TIFF (`.tif`, `.tiff`; every page), BMP (`.bmp`), GIF (`.gif`), JPEG 2000 (`.jp2`, `.jpx`, `.j2k`), PSD (`.psd`), the PNM family (`.pbm`, `.pgm`, `.ppm`, `.pnm`, `.pam`, `.pfm`), PKM (`.pkm`), JBIG2 (`.jb2`, `.jbig2`); SVG (`.svg`) | `application/vnd.ms-xpsdocument`, `application/oxps`, `application/xps`, `application/vnd.comicbook+zip`, `application/x-cbz`, `application/x-cbt`, `image/png`, `image/jpeg`, `image/tiff`, `image/bmp`, `image/gif`, `image/jp2`, `image/jpx`, `image/vnd.adobe.photoshop`, `image/x-jbig2`, `image/x-portable-anymap` (and the other `image/x-portable-*`), `image/x-pkm` (the type WO-29's test opens PKM with), `image/svg+xml` |

  **Not readable with our MuPDF** (they show D-04, "can't open", with the type named): OpenDocument
  (`.odt`, `.ods`, `.odp`: only MuPDF's writer knows them), the old binary Office files (`.doc`,
  `.xls`, `.ppt`), RTF, CSV, WebP, comic RAR (`.cbr`, no libarchive in our build), and e-books with
  DRM. A plain `.zip` or `.tar` is not offered as a type, although MuPDF would show its images, nor is
  a gzipped document (`.gz`). **FictionBook's bare `.xml` and `text/xml` are left out on purpose**
  (cycle 54, the reviewer's NIT-3): they would catch every XML file on the phone, so an FB2 book
  saved as `.xml` opens only through Foldmark's own picker by its content.

  **JPEG XR (`.jxr`, `.wdp`, `.hdp`) is left out for now** (cycle 57, the lead's decision after
  WO-29's first step): MuPDF has its handler, but the team has no sample it can make or license for
  a public repository (our tools don't write JPEG XR), so it isn't proven to open. Its extensions and
  MIME types (`image/vnd.ms-photo`, `image/jxr`) are **not** accepted. **It comes back later, when a
  licensable sample exists:** WO-29's open test then opens it, and it returns to the table.
- **Read only, for every one of these formats:** reading, zoom, search, select and copy, Contents
  (where the file has an outline: an EPUB's table of contents, the headings MuPDF finds), links
  (internal; web links as F-15 says), Go to page, the scrubber and jump-back **all work**. **Markup,
  annotate mode, sign, forms, Save, Save a copy and automatic save are not offered**, and **the
  Document menu (SH-04) shows only the rows that apply** (rows that don't apply are left out, not
  shown greyed). Share sends the file itself, as it is. **Its type is the exact type the file was recognised
  as** (cycle 65 round 2, the lead's decision on the reviewer's MIN-1 in rq-9918db9df0e6; the format
  alone isn't enough, since `Image` stands for 11 types and `Office` for none): **the table's MIME
  type of the entry the file matched** (by the hint or by the engine's name; `image/jpeg` for a
  JPEG); **for a format with no one type (`Office`), `application/octet-stream`** (round 3, the lead's
  decision on the reviewer's MIN-1 in rq-991c35051c91: the app turns an Office type from the
  provider into Word, Excel, PowerPoint or Hancom, so `Office` is left only when the provider gave
  no type, a generic one or a wrong one, which is never passed on); **the name's extension only
  when none of that is known, and `application/octet-stream` when nothing is known (never
  `application/pdf` for a file that isn't a PDF).** A shortened share name
  keeps its extension. **For a picture, its first bytes come first** (cycle 68, the lead's decision,
  as builder-3's `e1623e00` builds it; it replaces cycle 66's "when neither the hint nor the name
  says"): **the type its first bytes say** (JPEG, PNG, GIF, BMP, TIFF, JPEG 2000, Photoshop), **then
  the hint's entry, then the name's ending, then `application/octet-stream`**. MuPDF names every
  picture just "image", and a wrong hint (`image/png` on JPEG bytes) must not decide. **Nothing is ever written for these files:**
  no edit-journal entry, no save, no automatic save. So INV-1 gains no new row: nothing is deleted
  or overwritten beyond the existing working-copy rules.
- **Fixed formats** (XPS, comic archives, images, SVG) behave like PDF pages: their pages have their
  own size, and zoom, fit width and fit page work as for a PDF.
- **Flowing formats** (e-books, text, Markdown, HTML, Office): MuPDF lays the text out into pages for
  the window (`fz_layout_document`, with `w`, `h` and `em`).
  - **The page size follows the window:** one laid-out page is **the page area (the page pane on a
    half-open fold**, 06; cycle 54, the reviewer's NIT-1), inside the window's safe area (04 "System
    bars and insets"), less a 16 dp margin on each side (ESTIMATE), at 1 dp = 1 pt (ESTIMATE; WO-27
    tunes it). A fold, an unfold, a rotation or a resize lays the document out again **once the
    window has settled** (the reading-place rule, technical-approach §3), not on every frame.
    **Settled** (cycle 65, the lead's decision on the WO-28 reads): **no change of the page area for
    0.4 s (ESTIMATE)**; a text-size change waits the same 0.4 s, so quick taps lay out once.
  - **The text size:** a **Text size** row in the Document menu (SH-04), like its Zoom row: **A−** and
    **A+**, which keep the menu open and announce the new size ("Text size 115%"). **Steps:** 80%,
    90%, **100% (the default)**, 115%, 130%, 150%, 175% and 200%. **100% follows the phone's own
    font-size setting** (ESTIMATE: `em` = 12 pt × the system font scale). The size is **one setting
    for the whole app**, kept after a restart; a change lays the open document out again. Pinch
    zoom still zooms the laid-out pages. **At the ends** (cycle 65, SH-04's rule for the ends of a
    range): **at 80% A− is unavailable ("Smallest text size"), and at 200% A+ is ("Largest text
    size")**, dimmed and spoken.
  - **The reading place across a re-layout** (cycle 59, the lead's decision on the architect's second
    read rq-334aebd98b3c; it replaces cycle 53's bookmark): **a flowing document's place is a chapter
    place, sharpened by the first words of the page.**
    - **What is kept:** the layout (`w`, `h`, `em`), the page count, **the chapter, the page within
      it and that chapter's page count**, and, when the page has words, **the first words of the
      page**. **The layout and the chapter place are always kept for a flowing document; the words
      are optional** (a page of only a picture has none). An EPUB's chapters are its spine items and
      don't change with the layout; the other flowing formats are one chapter. **When the chapter
      place of the reader's page wasn't read yet** (cycle 62, as WO-27 builds it), the note keeps the
      last one read, moved by the pages between them, **when it was read in this layout and the move
      stays inside its chapter**; **otherwise** (or when none was read) it keeps chapter −1 ("not
      known") with the page and the whole document's page count, which restores by the whole
      document's proportion. The note never holds a bare page number that
      another layout would misread.
    - **The restore rule:** the same layout gives the same page. Otherwise, **the chapter's first page
      plus the same proportion within the chapter**; then, if there are words, a search for them
      **inside that chapter only**, nearest that estimate first, **within 3 pages either side of
      it** (cycle 62, as WO-27 builds it), for at most 3 s; otherwise the estimate. The accuracy is page level (ESTIMATE): the text at the top
      of the page area is on the page shown.
    - **The same rule serves a re-layout** of the open document (a fold, an unfold, a rotation, a
      resize, a text-size change) **and the place note** (technical-approach §6) after a restart.
    - **A jump during a re-layout** (cycle 65, the lead's decision on the WO-28 reads): **a jump made
      while a re-layout runs (a link, the contents, Go to page, the scrubber) waits until the layout
      ends, and is then made in the new layout; its jump-back step is the new layout's place.** No
      step is left in the old layout's numbering.
    - **A step back during a re-layout** (cycle 66, the lead's decision on the architect's MIN-2 in
      rq-6cfec9971baa): **a step back ("Back to page …", Alt+Left,
      or the mouse back button while a jump can be undone; otherwise it is system Back, 07) made
      while a re-layout runs waits too, and goes to the step's place in the new layout.**
    - **Where a jump made during a re-layout lands** (cycle 66, the architect's NIT-1 there): **a
      link goes to its own destination, found again in the new layout; only when the engine can't
      find it does it land at the same share of the document.** A Contents entry goes to its entry's
      page in the new contents. **Go to page keeps the number typed, within the new page count;
      First and Last go to the new first and last page; the scrubber lands at the same share.**
    - **MuPDF's bookmark (`fz_make_bookmark`) is never stored, and isn't used across a re-layout:**
      it is a pointer into one open document (WO-27 measured it: a second open finds nothing), and it
      can go stale even inside one open document when MuPDF's store drops a chapter (which our memory
      cap makes it do, NFR-29).
  - **TalkBack** (cycle 54, the reviewer's NIT-2): **flowing pages get the same page text for the
    screen reader as PDF pages** (08 "Page content", F-86 Level 1). 200% text is covered by the text
    size, whose 100% follows the phone's font size.
  - **Page numbers** belong to the current layout: "Page 12 of 80" can become "Page 15 of 96" after
    a re-layout or a text-size change. **Jump-back steps are stored as the same chapter place**
    (cycle 59), and a re-layout re-maps each of them by the restore rule above. **After a re-layout
    the jump-back control stays** until its cross, a jump or a step back, even when the reader
    scrolls far (cycle 65; the exception in F-12).
- **Opening** (cycle 53):
  - **The intent filters** (Open with, Share) and the **file picker** accept exactly the MIME types in
    the table, plus the matching extensions where a provider gives no type; never `*/*`.
  - **How the app tells MuPDF the format** (cycle 57, from WO-29's first step): it passes the MIME
    type the provider gives; if that is missing or generic (`application/octet-stream`), the file
    name's extension; if neither, nothing. **MuPDF recognises every format in the table from its
    content alone, except plain text** (`.txt`, `.text`, `.log`): plain text needs the extension or
    `text/plain`. **So a plain text file that arrives with no name and no type** (a content address
    with no display name) **can't be opened:** it shows D-04 with the general reason, "Foldmark can't
    open this file." (ESTIMATE wording), like any file MuPDF doesn't recognise. The app doesn't guess
    "text" from the bytes.
  - **Home** (S-01) shows **the type** on each entry that isn't a PDF, as a short badge ("EPUB",
    "DOCX", "TXT", "Image").
    - **The format comes from the content:** MuPDF's own name for it wins over the hint, and the hint
      tells apart the formats one handler reads (WO-27, cycle 60).
    - **A general "Office" badge** (cycle 62, the lead's decision): MuPDF names all four Office
      formats "Office document", so **when the hint doesn't name which one** (no extension, a generic
      type, or another type), the badge is **"Office"** (`DocumentFormat.Office`), never a guessed
      "DOCX". The approximate-layout notice applies to it as to any Office file.
  - **A file MuPDF can't open** shows D-04 with the type named: "Foldmark can't open this *type*
    file." (ESTIMATE wording), and Home's "Couldn't open last time" marker, as for a PDF. **The type
    is the badge's word, except Image, which reads "Foldmark can't open this picture."** (cycle 65,
    the architect's NIT-2 in rq-ce541406b0b2).
  - **A picture that can't be drawn** (cycle 66, the lead's decision; MuPDF opens a damaged picture
    and fails only when it draws it): **a picture whose only page can't be drawn ends in D-04,
    "Foldmark can't open this picture."**, with Home's "Couldn't open last time" marker, **never a
    blank page, the page placeholder or an endless spinner**. So for a picture, opening includes
    drawing it once, small, before the viewer shows. **A page of a longer document that can't be
    drawn keeps its placeholder** (F-05).
- **Office files: the layout is approximate.** Fonts, complex layouts, tables and page breaks can
  differ from the original, because MuPDF converts the file to HTML first. **The proposal:** a
  one-line notice **the first time each Office file is opened**, above the pages, dismissible like
  every notice (04 "Notices"): "The layout is approximate: fonts and page breaks may differ from the
  original." (ESTIMATE wording). After that, Help explains it.
  - **The memory of the notices shown** (cycle 65, the lead's decision on the WO-28 reads): **it
    keeps the newest 500 documents (ESTIMATE); an older one may show the notice again.** **"Reset
    all settings" clears it** (F-80; the reviewer's NIT-5 in rq-6cbae4338908), so the notice shows
    again for a file already seen.
  - **Help's item** (cycle 65, the architect's MIN-1 in rq-ce541406b0b2): **"Other kinds of files"**
    (`help_open_4_h`, `help_open_4`) in the open topic (S-09): "E-books, text files, web pages,
    Office files and pictures open to read only: you can read them, and search and copy their text,
    but not mark up or save. Office files are shown with an approximate layout, so fonts and page breaks may differ
    from the original. For books and text, Text size in the Document menu makes the letters larger
    or smaller."
- **Non-Latin scripts** (cycle 53; **decided by the lead, 2026-11-19**, written in cycle 54):
  **Superseded by WO-29's result below** (cycle 57 follow-up, the reviewer's NIT-1 in
  rq-e674467729eb): **the MuPDF we ship already uses the phone's own fonts.** The reasoning, the three
  options and the cycle-54 decision that follow are **kept for the record only**; they were written
  before WO-29 and are not the current rule. Our MuPDF build
  leaves out its own Noto, CJK and SIL fonts (`TOFU_NOTO`, `TOFU_CJK`, `TOFU_SIL`). A flowing file
  that has no fonts of its own is drawn with MuPDF's built-in base-14 fonts, which cover Latin
  (ESTIMATE: also Greek and Cyrillic, which WO-29 checks with "Čačak Ćuprija" and "Чачак Ћуприја");
  **other scripts (Arabic, Hebrew, Devanagari, Thai, Chinese, Japanese, Korean and more) would show
  as boxes.** The options, with their costs:
  1. **No change:** Latin (and probably Greek and Cyrillic) only, and a notice when a file has letters
     the app can't show. No size, no engine work; but boxes for most of the world's scripts.
  2. **The phone's own fonts:** MuPDF has a hook for loading system and fallback fonts by script
     (`fz_install_load_system_font_funcs`); Android ships Noto fonts for almost every script in
     `/system/fonts`. **No download size.** Whether the Java binding of the AAR we ship exposes that
     hook is **not verified**. If it does, about 2 to 4 seat-hours (ESTIMATE) in WO-27. If it doesn't,
     we would build MuPDF ourselves from source with a small JNI addition (AGPL allows it): about 8
     to 12 seat-hours (ESTIMATE) once, plus a rebuild at every MuPDF update.
  3. **Bundled fonts:** Noto Sans for the main non-Latin scripts, about 0.1 to 0.5 MB each (ESTIMATE),
     and a CJK font of about 4 MB (DroidSansFallback) to about 16 MB (Noto Sans CJK, one region)
     (ESTIMATE). They need the same hook as option 2 (or a MuPDF build without the `TOFU_*` flags,
     which puts its own fonts into the library: ESTIMATE 10 MB or more), and they press on NFR-25's
     30 MB budget.

  **The decision** (the lead, 2026-11-19; cycle 54, from the reviewer's MIN-1 in rq-2ef08f9ad872;
  **superseded by WO-29's result below**, kept for the record):
  **option 2 if WO-27 finds that the Java binding of the AAR we ship exposes the hook**
  (`fz_install_load_system_font_funcs`). **Otherwise option 1 first:** Latin, probably Greek and
  Cyrillic, with a notice when a file has letters the app can't show ("Some letters in this file
  can't be shown.", ESTIMATE wording). **Building our own MuPDF** (option 2's other path, or option
  3) **comes later, and only with the operator's yes.**

  **WO-29's result** (2026-11-22, cycle 57): **the MuPDF library we ship already uses the phone's own
  fonts.** Its Android build reads `/system/fonts` (the system's `fonts.xml`), so **option 2 holds
  with no code of ours** and no hook to find. On `pdf-phone` and on `pdf-phone-api29` (Android 10),
  which carry Android's full Noto set, every script of the font check shows: Serbian Latin and
  Cyrillic, Greek, Armenian, Georgian, Hebrew, Arabic (right to left, joined), Devanagari, Thai,
  Japanese, Korean and Chinese.
  - **What shows depends on the phone:** a script shows when the phone has a font for it, and shows
    as boxes when it hasn't (ESTIMATE: some low-cost phones ship fewer fonts; no such phone was
    tested). **Nothing in the app, Help or the store listing promises a script on every phone.**
  - **No notice is built** unless WO-27 finds a dependable way to know that a letter had no font
    (ESTIMATE: MuPDF warns when it can't find a font for a script, but the Java binding may not pass
    the warning on). WO-27 reports which.

**Acceptance criteria:**
- Given a sample of each format in the table, when it is opened, then its first page shows, search
  finds a known word, and Go to page works; and no Save, Save a copy, markup or sign appears.
- Given an EPUB open at a page, when the window is folded and unfolded, then the text at the top of
  the page area is the same text, and the page count follows the new layout.
- Given the text size changed from 100% to 130%, when the app restarts and opens another EPUB, then
  it is laid out at 130%.
- Given an `.odt` file, when it is opened, then D-04 shows with the type named.
- Given a `.docx` file opened for the first time, then the approximate-layout notice shows once, and
  not at the next open.
- Given the notice shown for a `.docx` file, when "Reset all settings" is done and the file opened
  again, then the notice shows again (cycle 65).
- Given an EPUB whose name has no known extension, opened by its content, when it is shared, then
  the shared file's type is `application/epub+zip`, not `application/pdf` (cycle 65).
- Given a JPEG whose name has no extension, opened by its content, when it is shared, then the
  shared file's type is `image/jpeg` (cycle 65 round 2).
- Given a Word file whose provider calls it `text/html`, opened and named without an extension,
  when it is shared, then its type is `application/octet-stream` (cycle 65 round 3).
- Given a JPEG with no name and no type, when it is shared, then its type is `image/jpeg`, from its
  first bytes (cycle 66).
- Given a JPEG sent with a wrong `image/png` hint, when it is shared, then its type is `image/jpeg`,
  from its first bytes (cycle 68).
- Given an EPUB being laid out again after a fold, when "Back to page …" is tapped, then the step
  back is made once the layout ends, at the step's place in the new layout (cycle 66).
- Given an EPUB being laid out again after a fold, when a link to a chapter's heading is tapped,
  then the jump is made once the layout ends, to that heading in the new layout (cycle 66).
- Given a damaged `.png` (its header kept, its picture cut), when it is opened, then D-04 says
  "Foldmark can't open this picture." and no viewer shows (cycle 66).
- Given the text size at 80%, then A− is unavailable and gives "Smallest text size"; at 200%, A+ is
  unavailable and gives "Largest text size" (cycle 65).
- Given an EPUB being laid out again after a fold, when a contents entry is tapped, then the jump is
  made once the layout ends, in the new layout, and "Back to page …" returns to the new layout's
  place (cycle 65).
- Given a flowing file in Arabic, on a phone whose own fonts include Arabic (the team's emulators),
  then its letters show, right to left and joined (cycle 57, after WO-29; it was "option 2 or the
  notice" in cycle 54). A phone without a font for a script shows boxes for it; no test asks for
  more.

**Feasibility:** MuPDF's document handlers for these formats, all on in the AAR we ship (verified
in the source and the library on 2026-11-19; a device open per format is WO-29's check);
`fz_layout_document`, and MuPDF's chapters and locations (`countChapters`, `countPages(chapter)`,
`locationFromPageNumber`, `pageNumberFromLocation`) for the reading place of flowing formats
(cycle 59). The non-Latin fonts are the phone's
own (WO-29's result above). Offline: yes (MuPDF never fetches anything from the web for HTML).
**Licence:** MuPDF (AGPL). Fits. Fonts, if bundled: their own licences, listed on the licence screen
(F-87).
**Where:** S-01, S-02, SH-04, D-04.

### F-87 Help, about, licences and source code — MVP

**What:** Short help, a keyboard shortcut list (from v1), the version, the privacy statement, all
open-source licence notices, and a **link to the app's source code** with its licence, the
**GNU Affero General Public License 3.0 or later** (OD-19).

**Rules and limits:**
- **Publisher:** About ends with **"Made by TwoRabbitsSoftware"** under the publisher's
  illustration (DECIDED by the operator, 2026-11-12, recorded in design round 2). The illustration is decorative and hidden from TalkBack;
  the text carries the name.
- **No "Report a problem"** (DECIDED by the operator, 2026-11-12, recorded in design round 2). About links to the source-code repository
  instead.
- **The licence line in About reads "GNU Affero General Public License 3.0 or later"**, with a link to the full text
  (OD-19, DECIDED by the operator, 2026-11-13). Source files carry `SPDX-License-Identifier:
  AGPL-3.0-or-later`, and the licence metadata uses the same SPDX id.
- **The AGPL's "Appropriate Legal Notices"** (cycle 51, from the reviewer's MIN-1 in rq-3fd938fd8a6f):
  About shows, **under the licence row, visible without a tap**, exactly these words:
  > Copyright © 2026 TwoRabbitsSoftware.
  > Foldmark comes with ABSOLUTELY NO WARRANTY. It is free software: you may share and change it under the GNU Affero General Public License, version 3 or later.

  **Why:** AGPL §5(d) says that every interactive user interface of the work must display
  Appropriate Legal Notices, and §0 defines them as a copyright notice, a statement that there is no
  warranty and that the user may convey the work under the licence, and how to view the licence.
  The licence row's link to the full text covers the last part. They are in place before the first
  public test release.
- The app is called **Foldmark** (OD-31, DECIDED by the operator, 2026-11-13). About shows the
  name; the Play title is "Foldmark: PDF reader & editor".
- The AGPL requires the source to be offered to users [E S41]; where and how is
OD-18 (DECIDED: the repository is public from the first public test release, and Help links to
it). Help explains drawn signatures, cover and retype versus redaction, and unsupported XFA.
- **The source link is** `https://github.com/TwoRabbitsSoftware/foldmark` (OD-18; the operator, 2026-11-14; cycle 44): **the link is that
  address from the start; the repository moves there before going public**, which is before the first public test
  release. The same address is used in About, Help, the licence screen and the AGPL source offer. The lead does the
  move; no link changes at the move.
- **The licence screen lists** (design round 4):
  - **Foldmark**, under the GNU AGPL 3.0 or later;
  - **MuPDF**: its name, version and licence, taken from the build;
  - **each font the app contains, with its licence, and only those** (cycle 51, from the reviewer's
    MIN-3 in rq-3fd938fd8a6f): at release, Inter, Open Sans, Dancing Script and Caveat (SIL OFL
    1.1), and Homemade Apple (Apache License 2.0). No other font is bundled (NFR-25). **A font whose
    file isn't in the app yet isn't listed**, so the screen is true at every stage; a unit check keeps
    the font rows and the font files in step;
  - **the other libraries**, with their licences, taken from the build.
- **The Help topic "Save and recover" promises no more than technical-approach §5 does.** It says
  "Foldmark keeps your changes safe on this phone as you work" (they are kept within about
  2 seconds, and always when the app goes to the background), never "never loses your work". It
  includes "Uninstalling Foldmark or clearing its storage deletes unsaved changes and unfinished saves." (a known limit of
  INV-1, technical-approach §5).

**Acceptance criteria:**
- Given Help and about, then the version, privacy statement, licences and source link show, and
  help works offline.

**Feasibility:** Own code. Offline: yes (the source link opens a browser).
**Licence:** Required by the AGPL [E S41].
**Where:** S-09.

### F-88 Drag and drop with other apps — v2

**What:** Drag a PDF in to open it; drag selected text out.

**Feasibility:** Not researched (OPEN A-28, OD-27). Acrobat supports dragging PDFs in [P §3].
Offline: yes.
**Licence:** Platform. Fits.
**Where:** S-01, S-02.

### F-90 Translations and right-to-left — v2

**What:** The app's own text in more languages, including right-to-left layouts.

**Feasibility:** Own code; Compose supports right-to-left layout (ESTIMATE). Offline: yes.
**Licence:** Own code. Fits.
**Where:** S-06.

### F-91 Attachments inside PDFs — later

**What:** List files attached to a PDF and save them. Never open them automatically.

**Feasibility:** MuPDF has FileAttachment annotations [E S15]; document-level attachments are not
in the memo (OD-26).
**Licence:** MuPDF. Fits.
**Where:** SH-01.

### F-92 Two documents side by side — v2

**What:** Two app windows with two documents, side by side or in split screen.

**Rules and limits:** A document open in one window is never retired by Find file in another (F-03, "One document
per file"; cycle 39): Find file asks the user to close it there first.

**Feasibility:** Google's Tier 1 foldable item asks for multiple instances; state per window, one
engine session per file [P §2.5][P §8.2 rule 9]. Offline: yes.
**Licence:** Own code. Fits.
**Where:** S-02.

---

## Not possible or not planned

| Item | Why |
|---|---|
| True editing of existing text | Not feasible with a free engine; only paid SDKs offer it, with limits [E §5]. Offered instead: F-89 Cover and retype, labelled honestly. |
| XFA forms | Not supported by MuPDF or the PDFium Android build [E §5]. |
| ML Kit text recognition and document scanner | Closed Google libraries; not AGPL-compatible by our inference from [E S40], which names Play Services and Crashlytics. Open alternatives: F-33, F-67. |
| Crash reporting with Crashlytics or Firebase, analytics | Crashlytics is named as not AGPL-compatible [E S40]; Firebase and analytics SDKs by our inference. Also against the privacy promise (OD-07). |
| Opening a PDF from a web address inside the app | Needs internet access (OD-07). The browser downloads it, then "Open with". |
| Accounts, cloud sync, a server of ours | Out of scope (A-04). |
| Ads and in-app purchases | The app is free (operator, 2026-11-12). |
| Running scripts inside PDFs | Security rule (NFR, [09-non-functional.md](09-non-functional.md)). |

## Retired feature numbers

| Round-1 ID | What happened |
|---|---|
| F-06 Very large files | Became quality rules NFR-04, NFR-21 and NFR-22 in [09-non-functional.md](09-non-functional.md). It is not a feature the user switches on. |
| F-76 File changed elsewhere | Merged into F-70 Save. |
| F-55 Typed or image signature | Split in round 3: F-55 is now the typed signature (MVP), and the picture part is F-59 (v1). |

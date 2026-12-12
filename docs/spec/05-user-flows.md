# 5. Main user flows

Step by step: what the user does and what the app must do. Screen numbers are from
[04-screens.md](04-screens.md); feature numbers are from [03-features.md](03-features.md). Each
flow gives the happy path first, then what can go wrong. Tiers are marked where a step is not in
the MVP.

## Flow 1. Open a file

### 1a. From inside the app

1. The user opens the app. **S-01 Home** shows recent files, or the welcome state.
2. They tap **Open file**. The **system file picker (X-01)** shows PDFs only [P §4.1].
3. They pick a file: phone storage, SD card, Downloads, or a cloud app.
4. The app takes lasting access to the file [P §4.3]. **S-02 Viewer** shows a loading state
   with Cancel, and for a cloud file the download progress. If the provider gives a seekable
   file, the engine reads the original directly. The private working copy is made in the
   background after the first page, or at the first edit, so a large file is not delayed by a
   copy ([technical-approach.md](technical-approach.md) §5). If the provider is not seekable,
   the copy comes first, with progress.
5. The first page appears, or the remembered position (F-16). The file goes to the top of
   recent files.

What can go wrong: the user backs out (home is unchanged); the file is protected (1d); the file is
damaged (1e); the file is read-only (editing works, and Save becomes Save a copy, D-05); there is
not enough free space for the working copy (the "Low storage" state: reading continues where
possible, editing waits until space is freed).

### 1b. From another app (email, chat, browser)

1. In the other app, the user taps a PDF and chooses this app, or shares it to this app.
2. **S-02** opens directly. The app **copies the file into its private storage at once**, because
   the other app's permission is temporary [P §4.2].
3. If another document with unsaved changes was open, its changes are kept as a draft first
   (F-72).
4. The first page appears. The file is listed in recent files as a copy, with its original name
   and source app.
5. **The keep line shows** "From *source* · **Save a copy**" (F-71, cycle keep-a-copy), until a copy
   is saved. Save a copy puts the file, with
   any changes, in Downloads (or a place picked with Change), says "Saved to Downloads as *name*",
   and the copy becomes the open document and its Recent entry.
6. Back returns to the other app (through D-02 if there are unsaved changes).

What can go wrong: the sender gave read-only access, which is the usual case, so Save becomes
**Save a copy** (D-05). The copy keeps working after the sender app closes.

### 1c. From the file manager

1. The user taps a PDF in the file manager and picks this app, optionally "Always".
2. As 1b from step 2. Back returns to the file manager. If the file manager gave lasting write
   access, Save writes into the original (F-70).

### 1d. Password-protected file

1. **D-01** asks for the password. Nothing of the document is visible.
2. Wrong: "Wrong password", try again. Cancel: back to where the user came from.
3. Right: the document opens. Restricted actions say why when tried (D-12).

### 1e. Damaged or unsupported file

1. The engine tries to repair the file in memory (F-05).
2. Repaired: the document opens with the repaired notice. Its changes can only be saved as a
   copy, with the repaired warning, because re-saving a repaired file can lose content (F-05).
3. Not repairable: **D-04** names the reason and offers Close. When the file was opened from
   S-01, **Pick another file** is the main action and Close stays. No crash, no hang.
4. An XFA form is **not** refused. A hybrid file opens with "Some parts may not work here"; a
   pure XFA file opens with "This form can't be filled in this app" (F-50).

## Flow 2. Read and navigate

1. The user scrolls (F-10); from v1 the bars hide while reading (F-17).
2. Pinch to zoom, or double-tap a column (F-11).
3. To jump: the scrubber (F-12), Go to page (SH-09), Contents in SH-01 (F-14), thumbnails (v1,
   F-13), or a link (F-15).
4. After a jump, a visible **"Back to page 3"** control (or Alt+Left, or the mouse back button)
   returns to the previous position (F-12). **System Back does not**: it closes an open sheet,
   then the current mode, then the document (the Back rule in 04).
5. Next time, the document opens at the same place (F-16).

Foldable variant: the user unfolds `pdf-fold` while reading. The page nearest the middle of the
screen stays in view; from v1 with Automatic spreads, two pages appear with that page in the
spread ([06-foldables.md](06-foldables.md)).

## Flow 3. Search

1. In S-02 the user taps Search (or Ctrl+F). **S-04** opens with the keyboard.
2. They type "invoice". Matches are marked as they are found; "1 of 12" is shown and the first
   match is brought into view.
3. Next and Previous step through the matches, or the user taps a result in the list.
4. Close (or system Back): the view stays at the current result. The jump-back control returns
   to where the search started (F-12).

What can go wrong: no matches ("No results"); a scanned document ("This document has no
searchable text"); a very large file (results arrive with progress).

## Flow 4. Select and copy text

1. Long-press a word: it is selected, handles appear, and **SH-07** opens.
2. Drag the handles across lines or onto the next page.
3. **Copy**: a confirmation shows.
4. Alternatives in SH-07: markup (Flow 5), Search for this, Share text; from v2, other apps' text
   actions (F-35).

What can go wrong: a scanned page (a hint says it has no selectable text); copying restricted by
the author (Copy is unavailable, D-12).

## Flow 5. Annotate

1. In S-02 the user taps **Annotate**. **S-03** shows the tools; the page and zoom stay.
2. **Highlight**, then drag across text (F-40).
3. **Pen**, then draw. With "Draw with stylus only", fingers still scroll (F-84).
4. **SH-02**: change the pen's colour and thickness (F-44).
5. With **Select**, tap an earlier highlight; in **SH-06**, change its colour or delete it (F-43).
   Annotations are selected here, in S-03 (cycle 64; in S-02 from v1).
6. From v1: **Note**, then tap the margin, type in **SH-03**, Done (F-42).
7. The unsaved marker shows from the first change. Every change is in the journal within seconds
   (F-72).
8. **Done** returns to S-02 at the same place. Then Save (Flow 9).

What can go wrong: a read-only file (D-05 once, then editing continues and is saved as a copy);
the author restricted changes (annotate is unavailable, D-12).

## Flow 6. Undo and redo

1. After any change, **Undo** is available in S-02, S-03 and S-05 (and Ctrl+Z).
2. Undo reverses the last change and brings it into view; Redo re-applies it.
3. A new change after an undo clears the redo steps.
4. The history survives folding, unfolding and resizing. It ends when the document is closed
   (OD-12); the changes themselves are kept.

## Flow 7. Fill and sign a form

1. The user opens a form PDF. The viewer says "This document has a form".
2. They tap a text field. The keyboard opens, the field stays visible, and the form bar shows
   Previous, Next and Done (F-50).
3. They type, tap Next, tick a box, choose from a drop-down (**SH-10**) and pick a date (**X-05**).
4. They tap the signature field (or Sign). **SH-08** shows saved signatures; with none, the
   **S-07 Signing pad** opens.
5. The first time, **D-16** explains that this is a picture of a signature, not a certificate
   signature.
6. They sign by drawing, or choose **Type** and type their name (F-55, MVP). Typing is the way
   to sign with TalkBack. They keep "Save this signature" on and tap Done. The signature fits
   inside the field.
7. Save (Flow 9) and Share (Flow 10).

What can go wrong: the form uses scripts (the app says once that automatic totals and checks do
not work); an XFA form (it opens with a notice; a pure XFA form cannot be filled here, F-50).

## Flow 8. Organise pages (v1)

1. SH-04, then **Organise pages**: **S-05** shows the page grid.
2. Select page 3 and tap **Rotate right** (F-61).
3. Select pages 7 and 8 and tap **Delete**. Undo is offered at once (F-62).
4. Drag page 10 to the front (F-60), or use "Move to...".
5. Select pages 1 to 4, then **Extract**. **D-08** confirms, **X-02** asks where to save, and a new
   file is made. The original is untouched (F-65).
6. **Done**: back in S-02 at the focused page. Save (Flow 9).

Merging (v1): SH-04, then **Merge with other files**, opens **S-08** with the current document. The
user adds files with X-01, orders them, taps Merge, and picks a place with X-02. The new file
opens (F-64).

## Flow 9. Save, and how unsaved changes are protected

This follows the save model the operator decided (OD-03, 2026-11-12) and the safe-save steps in
[technical-approach.md](technical-approach.md) §5.

1. From the first change, the viewer shows "unsaved changes". Within 2 seconds (ESTIMATE) the
   change is in the journal in private storage. The original is not touched yet.
2. The user taps **Save**. The viewer shows **Saving**. The app writes the complete new version
   to a pending file in private storage, checks it, then copies it over the original. Reading
   continues meanwhile. "Saved" confirms it, and the marker goes away. During the copy the
   original can be incomplete, but the full new version stays in private storage until the copy
   is confirmed (F-70).
3. If the destination does not allow writing (read-only, or a shared copy), or the file was
   repaired when it opened (F-05), **D-05** offers **Save a copy**, and **X-02** creates a new file (it never overwrites [P §4.1]). The copy becomes the
   open document.
4. If the original changed elsewhere since it was opened, **D-07** offers Save a copy, Overwrite
   or Cancel.
5. If saving fails before the copy starts (no space, access lost), the **Save failed** state
   says so: the original is unchanged, the changes stay in the journal, and Try again and Save a
   copy are offered.
6. If the copy over the original is **interrupted** (the app is killed or the phone turns off),
   then on the next start home marks the file "The last save did not finish", and opening it
   shows **D-17**: **Finish saving** first runs the same "changed elsewhere" check as Save. If
   another app changed the file, or the app can't tell, **D-07** appears before anything is
   written; otherwise it copies the kept new version again. **Save a copy** writes it to a new
   file and keeps the backup, the journal and the marker for the original (INV-1); **Restore the old version** (asked first: "Restore the old version of *name*? Your
   newer changes will be deleted.") brings back the file as it was before the save. It is
   offered when the file is untouched, or when the backup of the original is intact (then the
   backup is written back, after the changed-elsewhere check). Only when neither holds is it
   unavailable, with the reason (see below). Restore deletes nothing until the restored file
   passes the read-back. If it does not, both the kept new version and the backup stay, and the
   app says "Couldn't restore the old version. Your newer version and the backup are both kept.
   Try again, or Save a copy." If another app changed the file, D-07 appears in its Restore form
   (Restore anyway, Save a copy, Cancel; Cancel returns to D-17). The reason when Restore is
   unavailable: "The file was partly overwritten by the interrupted save, and the backup of the old version can't be used, so the old version can't be restored here. Save a copy keeps your work."
   If the file is there but can't be read (the app can't confirm the old version), the reason is: "The app can't confirm that the old version is still intact, so it can't be restored here. Save a copy keeps your work." **Later** (also
   the choice for Back or a tap outside) opens the kept new version, marked unsaved, never the
   possibly incomplete original. A lasting hint offers **Resolve** to show D-17 again, and any
   Save from there runs the same check as Finish saving and continues the pending save, with no
   new backup (F-70). Nothing is lost.
7. Leaving with unsaved changes shows **D-02**: Save, Save a copy, Discard or Keep editing.
   System Back or tapping outside means Keep editing. From v1, the first save of a file can
   keep the original (F-36).
8. With "Save automatically" on (default off), step 2 happens by itself a few seconds after the
   last change, and when leaving, for files that allow writing. Editing continues during an
   automatic save; edits made meanwhile go into the next one (F-70).

## Flow 10. Share and export

1. Share in S-02, or SH-04 then Share. **SH-05** opens.
2. With unsaved changes: "Share with changes" (a temporary copy) or "Share original". Without
   changes, the share sheet opens directly. While a save is pending, "Share original" shares
   the old version from the backup, never the possibly half-written file (F-73).
3. From v2: Make permanent (F-53), Reduce size (F-77), Export pages as images (F-75), Export text
   (F-93).
4. **X-03**: the user picks an app. Then they are back in the viewer.
5. From v1: Print opens **X-04** (F-74).

## Flow 11. Recover after the app is closed by Android

1. The user is annotating. They switch to the camera; Android closes the app to free memory, or
   the app crashes, or the phone restarts.
2. **Returning from recent apps** (Android rebuilt the activity, or the process; the journal is
   replayed silently: technical-approach §4 "Replay at open is opt-in", cycle 23): the same
   document, place, zoom, tool, open sheet, typed text and every change come back without a
   question [P §2.4]. The undo history comes back if it can (OD-12). **One exception:** for a
   password-protected document, after process death, the password is gone (it was only in
   memory), so D-01 asks first, in its restore form. Then everything comes back (F-04).
3. **Opening fresh** (from the launcher or the file again): **D-03** shows when the changes were
   made; until it is answered the changes stay in the journal, unreplayed and counted
   (technical-approach §4, cycle 23), and the document is read-only: editing and Save wait
   (cycle 25). **Until WO-11 builds D-03, every open replays silently** (the interim rule,
   cycle 25), and a replay that fails opens the file read-only with a short note. Restore brings them back, marked unsaved; Discard deletes the draft.
4. If the original changed meanwhile, D-03 offers **only Restore as a copy**, plus Discard and
   Cancel; it never restores the changes over the changed file (lead decision, design round 2).
5. Home marks every recent file that has a draft ("Unsaved changes").
6. If only the **engine process** died, the viewer shows "Reloading document" and returns to the
   same page with every edit ([technical-approach.md](technical-approach.md) §4).

## Flow 12. Protect a document (v2)

1. **Password:** SH-04, then Password. **D-13**: enter a new password twice; the app warns that a
   lost password cannot be recovered. Save writes the protected file (F-78).
2. **Redact:** in S-03, choose **Redact** and mark text or areas. They show as "to be removed".
   Tap **Apply**. **D-15** warns that this is permanent; "Apply to a copy" is offered first.
   After saving, the content is gone from the file, not just covered (F-79).
3. **Cover and retype** is not redaction. Its first use says that the old text stays in the file
   (F-89).

## Flow 13. Create a PDF from images (v2)

1. On S-01, tap **Create PDF**. **S-12** opens, and the user adds photos with the system photo
   picker.
2. Order and rotate them, and choose a page size.
3. **Create**: X-02 asks for a name and place. The new PDF opens in S-02 (F-66).

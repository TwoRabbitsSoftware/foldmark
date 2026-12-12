# Technical approach (for the builders)

The short version of how the app is built, now based on what the spikes measured. Results are
marked **KEPT**, **CUT** or **UNKNOWN**, as in the spike memos. **SPIKE** marks anything still to
prove. The spike plan and its results are in §7.

Sources:
- [E] = [research/pdf-engine.md](research/pdf-engine.md);
- [P] = [research/platform-and-foldables.md](research/platform-and-foldables.md);
- [SE] = [research/spike-engine.md](research/spike-engine.md) (engine spikes A1, A2 and A3);
- [SP] = [research/spike-platform.md](research/spike-platform.md) (platform spike B1);
- the engine decision [0001](../decisions/0001-pdf-engine.md).

The spike **code and evidence folders** are not on this branch. A1, A2 and `spikes/testdata/` are
on branch **`spike/engine`**: `spikes/engine/evidence/` and `spikes/engine-pdfium/evidence/`. B1's
code is on branch **`spike/platform`**, with its logs in
`docs/spec/research/spike-platform-evidence/` on that branch. The spike **orders** are in the team
folder `C:\Projects\pdfreader\orders\`, which is not part of the repository.

## 1. Versions and toolchain

| Item | Choice | Why |
|---|---|---|
| Minimum Android | **API 29 (Android 10)**, DECIDED by the operator on 2026-11-12 (OD-06) | Reaches 96.6% of Android devices by Statcounter's measure (web traffic, phones and tablets) (Statcounter, October 2026 data, page updated 2026-11-03, read 2026-12-01 via apilevels.com; re-checked for M8, rq-b123a705d105). Low-latency ink needs API 29 [P §5.1][P §5.2]. B1 ran on `pdf-phone-api29` [SP Test 3] |
| Target and compile SDK | **targetSdk 36**, **compileSdk 37**; target API 37 before August 2027 | Play requires target 36 now and 37 from August 2027 [P §5.3]. compileSdk 37 needs only the `android-37.0` platform in the team SDK [SP meaning] |
| Native code of our own | One small library, `libfoldmark_purge.so` (`engine/mupdf/src/main/jni`): it asks the allocator to give freed memory back after MuPDF's store is emptied (tk-ae236818f2aa). Built with **ndk-build** and the **NDK 29.0.14206865** (pinned as `ndkVersion` in `engine/mupdf` and `app`), arm64-v8a and x86_64 only, 16 KB pages | A low-memory phone's allocator (jemalloc, the Galaxy A04) kept about 100 MB of freed memory while the engine was idle (tk-25b25158485c), and no Java API calls `mallopt`. Merged in main `49b54a2e` |
| Toolchain that B1 actually built with | **Android Gradle Plugin 9.5.1**, Gradle 9.9.1 wrapper, JDK 21; **Compose BOM 2026.09.00**, `activity-compose` 1.13.0, **Material 3 adaptive 1.3.0**, **`androidx.window` 1.5.1**; **MuPDF `com.artifex.mupdf:fitz` 1.28.5** from Artifex's Maven repository | Built first time [SP meaning][SP app]. Pin these, with the AAR's SHA-256 (A1 checked it against the repository's `.sha256` [SE §2]). No alpha libraries in the product |
| Shipped ABIs | **arm64-v8a and x86_64 only** (lead decision, 2026-11-12) | Their MuPDF libraries are 16 KB aligned; the 32-bit ones are not (CUT) [SE §7]. 16 KB support is needed from our first upload: required for new apps and updates that target API 35+ from 2025-11-01 ([Google's blog, 2025-05-08](https://android-developers.googleblog.com/2025/05/prepare-play-apps-for-devices-with-16kb-page-size.html)), and updates without it are blocked from 2027-02-01 [P §5.3]. **M1 KEPT** |
| Size | MuPDF adds about **10.9 MB** per ABI to the installed app (arm64-v8a; x86_64 about 11.3 MB), about **5.5 MB compressed** for download. The lead accepts it [SE §7] | The native library cannot be shrunk by a release build [SE §7] |
| Licence | The app is licensed under the **GNU AGPL 3.0 or later** (SPDX `AGPL-3.0-or-later`, OD-19); every source file carries `SPDX-License-Identifier: AGPL-3.0-or-later`. No Google Play Services or Crashlytics (named by Artifex [E S40]); by our inference, no other closed library such as Firebase or ML Kit. Every dependency's licence is checked (OD-20) | MuPDF's licence [E §4] |
| Application ID | `com.tworabbitssoftware.foldmark` (**DECIDED**: the operator confirmed it on 2026-11-14; **it may not change after the first Play upload**) | Play identifies the app by it for ever (OD-31) |
| Permissions | No storage permissions, no `MANAGE_EXTERNAL_STORAGE`, no `INTERNET` (OD-07, DECIDED), no camera until a feature needs it | System pickers need no permission [P §4.1][P §4.5] |

## 2. UI toolkit and structure

- **Kotlin, Jetpack Compose, Material 3 adaptive 1.3.0, `androidx.window` 1.5.1**, one Activity
  that the system may recreate [P §8.1][SP Test 1].
- The **page surface** (tiles, zoom, selection, ink) is our own drawing component inside Compose.
  B1's simple viewer drew 512-pixel tiles at half-octave zoom steps in Compose [SP app]. Finger
  gestures were not exercised there, so their feel is UNKNOWN [SP limits]. A `View` or
  `SurfaceView` fallback is allowed if Compose drawing is too slow on a real phone.
- **Engine behind a small interface.** All engine calls go through one interface, so that the
  engine can be changed if OD-20 forces a move to PDFium [SE §A2.7] (OPINION, adopted).
- Ink uses **Jetpack Ink** for strokes, **graphics-core** front-buffer rendering for low latency
  (API 29+), and **motion prediction** for display only, never for the saved stroke [P §6.3].
  Jetpack Ink's minimum Android version is unverified [P §6.3] (**SPIKE P9**). If it is above
  API 29, the stroke model is our own on top of graphics-core.
- Layout uses the scaffolds `ListDetailPaneScaffold` and `SupportingPaneScaffold`, with hinge
  avoidance through `PaneScaffoldDirective.excludedBounds` and `HingePolicy` [P §2.3]. Which
  policy is the default is unverified; set it explicitly.
- **MuPDF coordinate and API traps** found in A1, for the build [SE §3]:
  - page coordinates start at the top left, while the file stores them from the bottom left;
  - `getAnnotations()` and `getLinks()` return `null`, not an empty list;
  - for a free-text box, `setColor()` sets the background, and the text colour goes in the
    default appearance;
  - MuPDF adds a Popup annotation to annotations that have contents.

## 3. How folding and window changes are handled

1. **Layout follows the window width class**, read with `currentWindowAdaptiveInfoV2()`: Compact
   under 600 dp, Medium 600 to 839 dp, Expanded 840 to 1199 dp, Large 1200 to 1599 dp, Extra-large
   1600 dp and up [P §2.1]. Never "is this a foldable". Large and Extra-large use the Expanded
   layouts (tablets are not designed for separately, OD-10).
   **Then the height class:** when the height is Compact (under 480 dp), the compact-height rule
   in 06 overrides the width layout. A phone in landscape is about 923 x 411 dp and a flip phone
   about 879 x 360 dp: both Expanded **width** with Compact **height** [P §2.1]. They get one pane,
   no automatic spread, and hiding bars. B1's spike viewer used the width only, so it showed two
   pages on the folded `pdf-fold` in landscape (about 970 dp wide) [SP Test 1]. The product adds
   the compact-height rule.
2. **No hard 840 dp cliff.** The open `pdf-fold` is 852 dp wide and 883 dp high, just over and
   just under the lines [P §2.9]. Two-page mode is a user choice with an Automatic default. From
   v1, Automatic turns two pages on at 840 × 480 dp and above and back off only below 816 dp
   wide (Q-13).
3. **Continuity works because the state lives in the process: KEPT** [SP Test 1].
   - B1 kept page, position and zoom through 20 fold cycles, 10 rotations and 10 window resizes:
     82 checks, every one matched, and the document opened once.
   - The default Activity was **recreated 41 times, and it did not matter**, because the open
     document and the place live in a process-level holder, plus a small saved note written when
     the app goes to the background.
   - Declaring `configChanges` is **not needed** for continuity, and is not used.
   - A process kill and restart restored the place from the note.
   - Rule 4 (keep the right-hand page of a spread) also worked.
   - Tests must compare the place read back from what was **drawn** with the stored place.
   - **The reading place through changes above the pages (the lead's decision, cycle 37, from
     the architect's WO-7 read rq-5a289383e4b5):** **something that appears or goes above the
     pages** (a notice, the save status line, a bar) **keeps the text at the top of the page
     area the same: the pages move by exactly its height, unless the start or the end of the
     document is reached**, down when it appears and up when it goes, and no more. The stored
     place, the centre point, moves with them by *h*/2; nothing is lost (cycle 38, from the
     reviewer's NIT-1 in rq-9e694dc57e88). **A place is restored only after what sits above the pages is laid out**, so a
     restore lands where it was, after a fold, a resize or a process death. The place is a page
     point at the window's centre (§11's `Place`), so a line of height *h* that arrives after a
     restore moves the text by *h*/2. On `pdf-phone-api29` the save status line did, by 77 px.
4. **Posture is second.** `FoldingFeature` gives `state`, `orientation`, `isSeparating` and
   `bounds`, but not the hinge angle [P §2.2]. Posture changes are not configuration changes, so
   they must never reload anything [P §8.2 rule 7]. The book-posture spread is not yet tested
   (P4).
5. **No orientation locks**, and no `resizeableActivity=false` [P §2.4][P §2.7].
6. **Cover screens:** no special layout. The app must survive a move to or from one without a
   crash or data loss, and saves its note and journal in `onStop` [P §8.2 rule 8]. The team
   emulators cannot test this; `pdf-flip` has no outer screen [P §2.9].
7. **Multi-window:** state belongs to each window [P §8.2 rule 9]. Real split screen could not be
   started from the command line on the Android 17 image, so B1 used a resized free-form window as
   a stand-in [SP Test 1].

## 4. The engine and its memory

- **Separate process.** MuPDF runs in a separate process behind a bound service, because PDFs are
  untrusted input [E §5][E S4]. The app process owns the files and passes the engine a seekable
  file descriptor, never a `content://` URI. **Check M10: KEPT** in M0 (spike `spike/engine` at
  `4d381ee3`, `spike-engine.md` part M0-E1): a kill while open or while drawing reloads in 0.3 to
  0.4 s to the same page and zoom, and the app never crashed. Tiles come back through one
  `SharedMemory` buffer (2.3 ms for a 512-pixel tile, against 4.9 ms for a Bitmap through
  Binder). The second process costs about 25 MB. **One thread owns all MuPDF calls** [SP app],
  inside the engine process.
- **Documents and handles (the lead's decision, cycle 11).** The engine holds **several documents at once**,
  each through a **`DocumentHandle`**, and **every engine call takes the handle**. One thread
  still owns all MuPDF calls. **After an engine death, all handles are invalid**, and **each
  session reopens its own document** (from its working copy, or from the original if no working
  copy exists yet) and gets a new handle. **After a swap ("The base swap" below), a call that
  raced it and failed on the old handle is retried once on the new handle** (cycle 16, from
  builder-2's R5), so a tile drawn at the moment of "Saved" doesn't stay blank.
- **Deadlines (the lead's decision, cycle 11, from the reviewer's MIN-1).** Each engine call has a deadline:
  **a tile 10 s, an open 30 s** (ESTIMATE); **`writeNewVersion`'s grows with the file size**
  (`Deadlines.forWrite`, wired into the call guard in WO-1; WO-3 tunes it with the first real
  write). **Past a deadline the app kills `:engine`, and the normal Reloading path takes
  over**, so a hung engine is recovered like a dead one. **Renders take a cancel cookie**
  (MuPDF's `Cookie`), so a tile that is no longer needed is aborted; **the cookie stays inside
  `engine/mupdf`, and callers cancel a render by cancelling its coroutine** (cycle 13). **A deadline counts from
  when the call starts running on the MuPDF thread (or takes the app-side call lock), never the
  time it waits behind another call** (cycle 12, from the reviewer's MIN-1), so tiles queued
  behind a long `writeNewVersion` never time out and kill the engine mid-save. **While
  `writeNewVersion` runs, no new tile is drawn; pages already in the picture cache stay
  readable**, and a page that isn't cached shows its placeholder until the write ends.
  **Killing `:engine` invalidates every handle**, so every open window (for example both
  halves of a split screen) shows Reloading, not only the one whose call hung.
- **Writing the new version (the lead's decision, cycle 11).** `writeNewVersion(handle, pendingFile)` writes the
  pending file **directly to a path in the app's private files folder, from the engine process**
  (the same app user). It checks **`reopenedOk` inside the call, by opening the new file with a
  second `Document`** in the engine process. **The session never calls `open()` on the new file
  to check it** (§5 step 3.2). **A full rewrite, not an incremental save, also when this document
  was already written once and not reopened** (for example after a failed swap; cycle 23, from
  the architect's LOW-3), besides when MuPDF refuses an incremental save or the file was
  repaired. **A failed write throws `WriteFailedException(reason)`**, with
  a `WriteFailure` of `NoSpace`, `ReadOnly`, `Io` or `Unknown`, and an engine death throws
  `EngineDiedException` (cycle 13 round 2, from builder-2's second read, C). **`data/save` maps
  the reason to the Save failed state's "Not saved: *reason*"** (04): `NoSpace` is "Not enough
  space to save"; the words for the other reasons are WO-2's to propose and the design's to
  confirm. Nobody guesses from an `IOException`'s message. **Both exceptions are
  `IOException`s** (cycle 16 round 2, from the reviewer's NIT-2), so `data/save` catches
  `EngineDiedException` first, then `WriteFailedException`, then any other `IOException`.
- **One writer per document (cycle 13 round 2, D).** **`data/save` is the only caller of
  `writeNewVersion`, and it runs the saves of each document one at a time.** The session's
  `awaitNoWrite` ("no write is running now") holds **only under that rule**: nothing else can
  start a write a moment after it returns.
- **The base swap after a confirmed save (cycle 13 round 2, A).** Once a save is confirmed
  (§5 step 3.7 Match, also through Finish saving), **the confirmed pending file becomes the new
  working copy**, and the session switches the engine to it **quietly** (`swapBase`; the
  exact name is WO-1's):
  1. it opens the new working copy as a **second handle**;
  2. **only when that open works**, it swaps the handles and closes the old one, and the old
     working copy is deleted;
  3. **the revision stays the same** (the pictures are the same), and **Opening is not shown**;
     **the session's `wasRepaired` is set from the new `Opened`** (cycle 14, from the reviewer's
     NIT-2), like every other `Opened`;
  4. **if the open fails, or the replay onto the new handle fails, the old document stays open
     and drawing** (cycle 19: a failed swap replay **moves nothing** and closes only the new
     handle; the swap returns a failure, and the session is **not** Failed. **A failing reload
     hook still ends Failed**, "Engine restart" below), with its working copy and
     its edit journal, so a reload still rebuilds the same view. The next save is then **a full
     rewrite for the prefix rule** (`data/save` treats `incremental` as false), because the
     engine's base is no longer the file's old bytes.
  **One step (cycle 14, from the reviewer's MIN-1):** **the new working-copy address, the
  closing of the old handle, and marking the edit journal's entries up to this save as saved
  happen together, only after the second handle opened. Until then the old base, the old
  address and the full journal stay.**
  **No cancel half-way (cycle 18, from builder-2's N1):** **once the second handle has opened,
  the swap completes or doesn't; it can't be cancelled half-way, so the marks and the
  session's source never disagree.**
  **The commit is one ledger call (the lead's decision, cycle 19, from the reviewer's MAJ-1):**
  **`commitSwap(newWorkingCopy, baseUpToSeq, promoteSaved)`**, persisted as **the new address
  plus the base mark plus (if promoted) the saved mark, in one rename**; `data/files` reads the
  address from there, or is told in the same step. (Until the integration round wires in
  `EditLedger.workingCopy()`, WO-2 finds the address through its file registry and the
  `work-s<seq>-<n>.pdf` file names, and corrects the registry from the ledger's base mark; cycle
  26, WO-2's departure (b). **The ledger's address is the one that counts; the registry follows
  it.**) **The order:**
  1. open the **second handle**;
  2. **replay the entries after `baseUpToSeq`** onto it, read with **`entriesAfter(seq)`, which
     moves no mark**;
  3. **`commitSwap`**;
  4. **switch** the live handle and the source, and close the old handle.
  **The commit and the switch can't be cancelled** (for example `withContext(NonCancellable)`).
  **If no reload hook is set, the swap skips the replay but still moves the base mark** to
  `baseUpToSeq` (cycle 21 round 2, builder-2's L3). After a manual Save that is harmless, because
  editing waited and no entry is later; WO-3 sets the hook.
  A replay that fails or is cancelled moves nothing. Without one call, a kill between the marks
  and the address would reopen the old working copy with the base mark already moved, so
  nothing would be replayed and the saved edits would be lost from the next save.
  **The mark is written at Match, before the save journal goes (cycle 15, from the reviewer's
  MIN-1):** at step 3.7's Match, **first** write the mark "saved but not swapped" for the
  entries up to this save, with a rename, **then** delete the backup, the save journal and the
  earlier pending files. **The swap's rename later turns the mark into "saved", together with
  the new address**, so a kill can't leave one without the other. **The success signal
  (cycle 16 round 2, from the reviewer's NIT-1):** write the saved mark (with the new address) when `swapBase`
  returns `Opened`; the "saved but not swapped" mark was already written at Match.
  **Every kill point is then
  consistent:** before the mark, the save journal still exists, so the start-up check (§5
  step 4) redoes Match; after the mark, the entries are never offered back. **The mark's rename
  also writes the new open-time record** (cycle 15, from the reviewer's NIT-1): the saved
  file's size, modified time and checksum, from step 3.6's read-back, so the next save doesn't
  see the app's own save as changed elsewhere (no false D-07), and a kill can't leave the mark
  and the record apart.
  **The swap moves the base mark to this save's seq** (the edit ledger, below), so a reload
  after a swap replays only later entries and shows each edit once. **While the mark says "saved but not swapped"** (between Match and the swap,
  and for good after a failed swap), a reload still replays the entries onto the old base, so
  the saved edits stay visible, but **D-03 never offers them back as unsaved** and the change
  count doesn't count them. The next successful swap marks them saved. **Any open treats them so,
  a fresh one too: D-03 holds and asks only the entries after the latest of the base mark, the saved
  mark and the "saved but not swapped" mark** (the same set Discard drops, below). The entries
  between the base mark and that mark are already in the user's file: the open adopts the confirmed
  new version, as a restart does (`prepareOpen`), when its pending file is still there, its checksum
  matches the mark's record and no save journal is left, and otherwise replays them
  silently onto the old base. Either way they show at once, are not counted, and leave no
  "Unsaved changes" mark on Home. If these drifted apart,
  a reload would add each highlight twice (the address moved, the journal not marked) or lose
  the saved edits (the journal marked, the swap failed). **The mark is kept by `core/session`'s
  edit journal, which WO-3 builds** (the record and the session call that writes it; WO-2's
  `data/save` calls it at Match); it is a separate record next to the journal, so
  `EditJournalEntry` doesn't change.
  **The `FdProvider` that `data/files` gives reads the current working-copy path on every
  call**, so an engine restart after a swap reloads the new working copy. Without the swap, a
  second save would be written from the old base, so `incremental` ("starts with the old
  file's bytes") would be wrong, and a restart would reload a base without the saved edits.
- **The edit ledger (the lead's decision, cycle 16, from builder-2's R1 to R3).** The edit
  journal is read and marked through **one interface in `core/session`, `DocumentSession.edits`**
  (WO-1 declares it with a stub, WO-3 builds it, WO-2 tests against a fake; the names are
  builder-1's). It offers **`unsavedCount`** (for "*N* changes, not saved yet"), **`lastSeq`**,
  **`markSavedNotSwapped(upToSeq, record: OpenRecord)`** and **`discardUnsaved()`** (D-11,
  D-02), plus three calls added in cycle 18 (from builder-2's M1 to M3):
  - **`openRecord()`** returns **the record written with the last `markSavedNotSwapped`**, or,
    after a Restore, **the restored original's record written with `discardUpTo(seq,
    restoredRecord)`** (cycle 20).
    `data/save` reads it for the changed-elsewhere check (step 6 and the checksum hardening)
    and at start-up (step 4), so the mark and the record are never kept in two places. **If it
    is null, the registry's record from when the working copy was made applies** (`data/files`);
  - **`commitSwap(newWorkingCopy, baseUpToSeq, promoteSaved)`** and **`entriesAfter(seq)`**
    (cycle 19): the swap's one commit, and the read for its replay ("The base swap" above);
  - **`EditLedgers.forDocument(id)`**: **the same id always gives the same ledger**, and
    **start-up recovery uses it before any session exists** (redoing Match, or Restore's reset,
    for a document that is not open). The app holds one and gives the same ledger to the
    session and to recovery.
  **`OpenRecord(sizeBytes?, modifiedMillis?, sha256?)`** lives in `core/model`:
  `data/files` fills it at open, and the same type is the new open-time record that
  `data/save` hands to `markSavedNotSwapped` **at Match, together with the mark** (§5 step 3.7).
  **Two marks, kept apart:**
  1. **"In the base up to seq *X*"**: the entries up to *X* are inside the file the engine has
     open. **They are never replayed after a reload: a reload replays only the entries after
     the base mark.**
  2. **"Saved up to seq *Y*"**: the entries up to *Y* are in the user's file. **They are not
     counted as unsaved.** This is the mark that is first "saved but not swapped" and then
     "saved".
  **Discard (the lead's decision, cycle 19, from the reviewer's NIT-1; cycle 23, from the
  architect's MIN-2 in rq-e38ebaf514c1):** **`discardUnsaved()` drops the entries after the latest of the base mark, the saved mark and the "saved but not swapped" mark**,
  which covers **D-11 with or without a pending save**: with none, that is the saved mark; while
  a save is pending, the base mark, so it drops the edits made after Later or S1 and never what
  the kept new version holds (INV-1); **between Match and the swap, and after a failed swap, the
  "saved but not swapped" mark**, because the entries up to it are in the user's file (dropping
  them would lose saved edits from the view, and the next save, a full rewrite from the old
  base, would write a version without them). It replaces cycle 18's `discardAfterBase()`. The
  session then reloads its base and replays what is left.
  **The working copy is in the ledger from the start (the lead's decision, cycle 24, from the
  reviewer's MIN-3 in rq-2f3f4b0d83a0):** **when `data/files` or `data/save` makes a working copy, it is recorded in the edit ledger (`commitSwap(copy, 0, false)`, or an address-only ledger call) before any edit or write uses it**. **A reopen uses the
  ledger's working copy, never the user's file, whenever the ledger has entries or marks.**
  Otherwise a kill after Match and before the first swap would leave the saved highlights in
  the user's file with base mark 0 and no address, and the next start would open the user's
  file and replay every entry onto it: each saved highlight twice.
  **No working copy is made or recorded while the ledger has entries or marks and no readable
  copy, read-only or not, until D-03** (the lead's decision, cycle 34, from the reviewer's
  MIN-1 in rq-1fd1d88472ee). **The reason, the reviewer's walk:** saved 2, base 2, entries 1
  and 2, and the copy is lost; a Discard leaves nothing after `min(2, 2)`, so read-only ends
  and the session edits the user's file; if `data/files` then copied that file and recorded
  it as the rule above says, `commitSwap(copy, 0, false)` would set the base mark to 0, and the
  next open would replay entries 1 and 2 onto a copy that already holds them: each twice.
  **A Save's own base swap is not such a copy:** it records the new version with the seq it
  covers (`commitSwap(newVersion, coveredSeq, …)`), never 0, and from then on the ledger has a
  readable copy again.
  **A missing working copy (the lead's decision, cycle 25, from the reviewer's NIT-1 in
  rq-3d5b1a2b1980):** **if the ledger has entries or marks but its working-copy file is missing
  or unreadable, the app never falls back silently to the user's file.** **In the interim it
  opens the user's file unreplayed, read-only with the note, and keeps the journal**; with D-03
  it offers "Restore as a copy". **With an empty ledger, opening the user's file is fine.** An
  orphan copy left by a kill before it was recorded is tidied at the next start (WO-2,
  `data/files`).
  **What such a document holds back (cycle 26 round 2, from the architect's LOW-1 in
  rq-7f7f9368fdce):** **a document that is read-only because its copy is gone counts the
  entries after `max(saved, pending)` as held, not the entries after `base`**, because the
  user's file holds only the entries up to the saved mark (or the "saved but not swapped" mark
  after a Match). So **a Discard ends the read-only state only when the user's file holds every
  entry up to the remaining floor**; after Later or S1 (`base > saved`), the entries between the
  two were only in the lost copy, and they keep the document read-only. **And the Discard ends
  it only when no entry is left after `min(base, max(saved, pending))`** (cycle 33 round 2; see
  the missing-copy paragraph below).
  **No new working copy while the copy is missing (cycle 27 round 2, from the reviewer's MAJ-1
  in rq-a2d1436d6bf5):** **While the document is read-only because its working copy is missing (or the ledger has marks but no address), `data/files` makes no new working copy and records none. The document reads from the picked file until WO-11's D-03 ("Restore as a copy") resolves it.** Otherwise the
  next open would find a working copy again, replay every entry onto a copy of the user's file
  that already holds the saved ones, and show (and save) them twice. **In M1 a missing-copy
  document stays read-only until WO-11**, apart from a Discard after which no entry is left
  after `min(base, F)`, where F is `max(saved, pending)` (cycle 33 round 2, the lead's decision
  on the reviewer's MAJ-1 in rq-fe719e5ca0b7; it corrects round 1's floor from the architect's
  NIT-1 in rq-fa0be3ae60e0). **Such a Discard ends the read-only state for that session; the
  held count shown stays the entries after F.** Every open finds the ledger's marks without a
  readable copy and opens read-only again, until another such Discard.
  **Why `min(base, F)` and not F:** the opened file is the user's, which holds the entries up to
  F, but a reload of an editable session replays the entries after the base mark. With the
  pending mark above the base (a save reached Match, and the process died before the swap), an
  exit at F would let the next reload put entries the file already holds into it a second
  time. **The reviewer's walk:** saved 1, base 1, pending 2, entries 1 to 3; the missing-copy
  open holds entry 3 back; a Discard drops 3, and nothing is left after F = 2; but the engine
  restarts, the reload replays the entries after base 1, which is entry 2, and the user's file
  already holds it, so it shows twice and a Save would write it twice. **With the floor
  `min(base, F)`, the reload's replay set and what the file lacks are the same**, so nothing is
  held back and nothing is doubled. (After Later or S1, `base > saved`, the floor is F, as
  before.) **So it stays read-only until WO-11 whenever entries lie between the base mark and
  F, either way round**; in the usual case (base equal to saved, no save pending) the operator
  keeps the known way out.
  **A read-only open keeps its save handling (cycle 31, the lead's decision on the architect's
  MIN-2 in rq-ddb1ee1f0cb0):** a missing-copy document with a pending save still gets §5 step
  4, the status line ("Not saved: *reason*" when the original may be incomplete) and D-17 in
  its read-only form; Match and a finished Restore can't swap while read-only, so they answer
  D-17. Only Save, Later and Restore are off ("Save isn't available").
  **A user's file that already holds the new version (cycle 32, the lead's decision on the
  reviewer's MIN-2 in rq-08788ebef400):** start-up Match stays off while read-only (no mark, no
  swap, no adoption), and D-17's read-only form says "Your file holds the new version. It
  couldn't be switched to here." with only the copy-out actions; the status line never says
  "may be incomplete" for it (§5 step 4, rule 1).
  **A seq is never used again (cycle 23, from the architect's LOW-1):** seqs only grow, and the
  newest seq is persisted when the journal is rewritten, so an edit made after a Discard, or
  after a restart, never takes the number of one thrown away. **In every journal rewrite the
  newest seq is persisted first (the state file), then the journal is renamed** (cycle 25, from
  the reviewer's NIT-2 in rq-3d5b1a2b1980), so a kill between the two never reuses a seq. **A
  Discard waits for a running save, manual or automatic, as editing does for a manual Save**,
  so the seq a write covers never names an entry that was dropped and replaced before Match.
  **An untrusted ledger state (the lead's decision, cycle 33, from the architect's MIN-1 in
  rq-fa0be3ae60e0):** **a ledger state file that exists but can't be read, has an unknown
  header, or has a line it can't parse, means the marks are unknown** (the last case cycle 33
  round 3, from the reviewer's MIN-1 in rq-a125ed3ba235: a damaged `base` line under a good
  header would otherwise read as base 0 and replay every entry onto a copy that holds them,
  and a damaged `floor` line would bring back entries the floor hides). Its defaults (no base, saved or pending mark, no
  address) would otherwise replay every entry onto the user's file, which already holds the
  saved ones, so each saved highlight would show twice and the next Save would write it twice.
  - **`openBase()` answers `PickedFileReadOnly`:** the picked file opens unreplayed, read-only,
    with the read-only note;
  - **the state file is never overwritten while untrusted, so `writeState` refuses** (the
    load-time repair already keeps it, cycle 27's MIN-1);
  - **a Discard doesn't end read-only**, and it drops no entry either: with the marks unknown,
    the ledger can't tell saved entries from unsaved ones;
  - **it stays read-only until WO-11's D-03.**
  **It waits for the whole save: the write, Match and the swap** (cycle 25, from the reviewer's
  NIT-2 in rq-ddb39ea00466). In M1 that is `saveInProgress` (a manual Save, the whole span)
  plus the write wait (`awaitNoWrite`); **WO-11 adds a "save running" signal for automatic
  saves too**, separate from the editing wait.
  **A failed journal write (cycle 24, from the reviewer's MIN-1):** **an `append` that fails
  leaves the journal as it was: it truncates the journal back to its length before the write.**
  **If that truncate fails too, the ledger refuses appends until a rewrite of the journal from
  memory succeeds**, so a later line is never glued to a torn one and a seq is never written
  twice. **`discardUnsaved` rewrites the journal first and changes memory only after the
  rename**, so a failed rewrite leaves memory and disk the same. **The load-time repair of a
  damaged journal never overwrites a real state file with defaults** (cycle 27, from the
  reviewer's MIN-1 in rq-d1c1634dfc00): it writes the state only when the state was loaded, or
  when no state file exists.
  **The seq a save covers, for every save (the lead's decision, cycle 22, from the reviewer's
  MIN-1):** for a manual Save and an automatic save alike, **the session's `writeNewVersion` takes the snapshot and the seq it covers together, under the reload lock, and returns that seq; `data/save` uses that seq for both `markSavedNotSwapped` and `swapBase`**
  (`markSavedNotSwapped(upToSeq = that seq)` and `swapBase(..., baseUpToSeq = that seq)`).
  It replaces "`lastSeq` when the write started" (cycle 18, L1) and cycle 21 round 2's rule for
  automatic saves only: an edit that lands between reading `lastSeq` and the write's snapshot
  can then never leave the mark and the file disagreeing. WO-3 builds it; WO-2 uses the
  returned seq.
  **Restore resets the ledger (cycle 17, from the reviewer's MIN-1).** **Once the restored
  original is confirmed intact as the old version** (before the kept new version, the backup
  and the journal go), **the ledger drops every entry of that pending save, up to its
  seq, and resets both marks** (**`data/save` passes `lastSeq`**, so every newer change goes,
  including the edits made after Later or S1, as the confirmation says: "Your newer changes will
  be deleted"; cycle 23, from the architect's LOW-2), through a ledger call
  (`discardUpTo(seq)`, or the reset in `discardUnsaved`; the name is builder-1's,
  WO-1 round 8). **In the same step, the open-time record becomes the restored original's**,
  from its confirming read-back (the lead's decision, cycle 20, from the reviewer's NIT-1):
  **`discardUpTo(seq: Long, restoredRecord: OpenRecord)`**, **declared by WO-1 round 11 in
  `core/session`** (cycle 21 round 2, from builder-2's R1; cycle 22, NIT-1), so `openRecord()` then returns it and
  the next save shows no false D-07. **A kill before that confirmation leaves the save journal, so D-17 shows
  again.** The reset is written **before** the save journal goes, as the mark is at Match,
  so a kill between the two also leaves the save journal and D-17. **The order with a
  document open (cycle 18, builder-2's L2):** once the restored original is confirmed intact as
  the old version, call `discardUpTo(seq, restoredRecord)`, then `swapBase` to the restored file
  with `baseUpToSeq` 0, then `pagesChanged()` (the pictures change), and **only then delete the
  kept new version**, because the open document may still be reading it. **Which file the swap
  opens (the lead's decision, cycle 20, from the reviewer's MIN-1):** **the Restore swap opens a new private working copy made from the restored original** (the user's file, read back and confirmed intact as the old version), **never the backup itself**;
  this is **the lead's option (a)**, a fresh working copy of the confirmed original; moving the
  backup into place is not used, and **its cost is a full read of the user's file at Restore**
  (cycle 21). `commitSwap` records that address with `baseUpToSeq` 0 and `promoteSaved` false. **Only then
  are the backup, the journal and the kept new version deleted**, so nothing deleted is a file
  the open document or the new address points at. Without the reset, a Restore
  without Later would bring the deleted changes back as unsaved edits, and a Restore after
  Later or S1 would count changes the user can't see.
  **Editing waits during a save (the lead's decision, cycle 16, R2):** **from the tap on Save
  until the save ends Saved or Failed** (S1 counts as failed), the edit tools are unavailable;
  `feature/recovery` shows "Wait for the save to finish" (F-70). The session exposes a **save-
  in-progress flag** that `data/save` sets, and **the annotate lane respects it**. So after a
  **manual** Save no entry is newer than the mark when the swap runs. **Automatic saves don't
  lock editing** (F-70; cycle 17, from the reviewer's MIN-2), but **an automatic save pauses
  editing briefly while writing the new version and while swapping** (the lead's decision,
  cycle 19, from the reviewer's MIN-1): **edits go through a session call that waits while a
  swap or a reload holds the lock, and then applies them to the live handle** and journals
  them. So no edit lands on the old handle after the replay read its entries. **The same call
  waits for `awaitNoSave()` before it applies, outside the reload lock** (cycle 21 round 2, from
  builder-2's L2), so "editing waits during a manual Save" is enforced in one place, not in
  every tool. **It also re-checks `saveInProgress` under the reload lock, and waits again if a
  manual Save started in between** (cycle 22, from the reviewer's MIN-1). Even an edit that
  slips through is safe, because the seq the write returns says exactly what the file holds
  ("The seq a save covers" above). **Apply first,
  then journal:** a failed apply isn't journaled. **If the journal write (`append`) throws after a
  successful apply, the document is reopened from its journal while the reload lock is still
  held, and the caller shows the failure** (cycle 24, from the reviewer's MIN-2; it replaces
  cycle 21's rule). **No write queued on that
  lock can save the unjournaled edit**: the reopen finishes before the lock is let go.
  **What a swap marks (the lead's decision, cycle 16, R3):** the swap takes the base mark,
  **`swapBase(newSource, newWorkingCopy, baseUpToSeq)`**, and moves the base mark to
  `baseUpToSeq`. **It promotes "saved but not swapped" to "saved" only when such a mark
  exists** for that seq, and only `data/save` writes that mark, at Match. **The other swaps
  move the base mark only and mark nothing saved:**
  - **the switch to the working copy once it is ready** (from the original read in place, §5
    step 1);
  - **the base becoming the kept new version after Later or S1** ("Opened from the kept new
    version", 04). Its edits are inside the base, so they are never replayed again, but they
    are still unsaved: **after Later or S1 the status line follows the save journal**, as 04
    says ("Not saved: the file may be incomplete" whenever the original may be incomplete,
    the change count when the copy never started).
  **A swap gives the new handle the entries after `baseUpToSeq` through the same replay as a
  reload** before it swaps, so the working-copy switch keeps edits made before the copy was
  ready. **After a manual Save's Match there are none, because editing waited. After an
  automatic save (F-70, which doesn't lock editing), the entries after `baseUpToSeq` are
  replayed onto the new handle before the swap and stay unsaved.**
- **Start-up work runs only in the main process (the lead's decision, cycle 11).** Every process of the app gets
  its own `Application`, so `Application.onCreate` checks the process name
  (`Application.getProcessName()`) and runs app start-up work **only in the main process**.
  **Start-up recovery** (the leftover-journal check, §5 step 4; WO-2) **is not in `onCreate`**:
  the main process's first window starts it, so the engine process never touches the save files.
- **No uncaught error closes the app (the lead's decision, cycle 11, from both WO-1 reviews).** **Every engine
  failure becomes a session state** the screens show: a dead or hung engine shows Reloading, a
  file that can't open shows D-04, a page that fails shows its placeholder. Coroutines run under
  handlers, and **an app-scope exception handler is the last line**: an error that reaches it
  becomes an error state, never a closed app. The user's work is already on disk (the journal).
- **Scripts never run (check M9: KEPT,** part M0-E2): MuPDF's default is off, and
  `PDFDocument.enableJs()` is the only switch. The app calls `disableJs()` after every open, and a
  build check fails on any use of `enableJs`.
- **Password:** held only in the app process's memory while the document is open. An engine
  restart reopens without asking; after process death D-01 asks again in its restore form (F-04).
- **Engine restart:** the app shows "Reloading", reopens the working copy and replays the edit
  journal (the reload itself is KEPT in check M10; the journal replay is built in M1).
  **The reload hook (cycle 13 round 2, B, from builder-2's F7):** inside the reload, **after
  `engine.open` and before the state becomes Open, the session calls a `suspend` hook with the
  new handle**; WO-3's edit layer replays the edit journal there. **A `reloads` counter** goes
  up on every reload, so Save can tell that a replay is pending: **Save doesn't start while a
  reload or its replay is running, and a write that ran across a reload is thrown away, never
  reported as saved.** **If the hook throws, the session ends Failed**, the same state as a
  reload that keeps failing, **never Open without the edits** (the picture cache could still
  show highlights the new engine doesn't have). The edits stay in the edit journal, so opening
  the file again offers them back (D-03).
- **Replay at open is opt-in, with D-03; an interim rule until then (the lead's decisions,
  cycle 23 from the architect's MIN-1 in rq-e38ebaf514c1, and cycle 25 from the reviewer's MAJ-1
  in rq-ddb39ea00466).**
  **The interim rule, until WO-11 builds D-03: every open replays the journal silently**, a
  fresh open, "Open with" and the return from recents alike, so the screen, the count and the
  next Save agree. **If the replay fails at open, the open isn't Failed: the file is opened
  again, unreplayed and read-only, with the short note "Earlier unsaved changes can't be shown on this file.", and the journal is
  kept.** **The note never covers page text and can be dismissed** (cycle 35, from the
  architect's MIN-2 in rq-9b77c6dd025a; 04, "Notices"): the page list starts below it while it
  shows; dismissing it hides the note only, and the document stays read-only. **A lasting
  "Read-only" sign stays in the top bar (or the save status line) once the note is dismissed**
  (the lead's decision, cycle 36, from rq-bc60a7cc55d9; the real top bar is WO-5's). **Read-only:** **the session refuses `applyEdit` and `writeNewVersion`** (with a typed error), so no edit and no Save can run while those entries are held back.
  **A read-only session's reload reopens unreplayed and stays read-only** (cycle 26, from the
  reviewer's NIT-1 in rq-f12d7bfb6004): an engine restart never replays the held entries, and
  never ends the read-only state. **How read-only ends before WO-11 (cycle 26, NIT-2): a
  Discard (D-11) while read-only drops the entries after the latest mark, and ends the
  read-only state when no held entry is left** (cycle 27 round 2, from the reviewer's MIN-2);
  **otherwise read-only lasts until WO-11's D-03. In M1 a missing-copy document stays read-only
  until WO-11** (see the missing-copy paragraph; a Discard ends it only when no entry is left
  after `min(base, max(saved, pending))`, cycle 33 round 2). So the operator's test build has a
  known way out. **An untrusted ledger state**
  (the ledger paragraph below, cycle 33) **is read-only too, and a Discard doesn't end it.**
  **No swap while read-only (the lead's decision, cycle 27, from the reviewer's MAJ-2 in
  rq-d1c1634dfc00; it replaces cycle 26's INT-B):** **`DocumentSession.swapBase` is refused while read-only** (`DocumentReadOnlyException`), and nothing moves. **`data/files` never makes or records a working copy while the session is
  read-only.** **`data/save` (manual, and later automatic) checks read-only before it starts**
  a Save, a Later or a Restore, and treats the refusal as **"Save isn't available": no mark, no
  swap, no backup or journal, and no retry.** **Restore's `discardUpTo` runs only from its own
  confirmed flow.** Otherwise a swap would move the base mark past the held entries without
  replaying them, and they would be lost from every later open and Save.
  **An engine death during the open's replay retries the replay once before the document goes
  read-only** (cycle 27, from the reviewer's MIN-3), so a short engine death doesn't leave the
  document read-only until it is reopened.
  **With D-03 (WO-11), replay at open is opt-in (cycle 23):** **Returning from recent apps after
  Android closed the app (Flow 11 step 2) replays silently**: the same document reopens and the
  entries after the base mark are put back with no question. **A fresh open (the picker, "Open
  with", Home) does not replay**: the entries stay in the journal, **unreplayed and counted**
  ("*N* changes, not saved yet"), so **D-03 can ask** (Flow 11 step 3). **While a fresh open's
  held entries are unanswered, the document is read-only**: editing and Save wait or are off,
  and **a reload or a swap doesn't replay the held entries**. **D-03's Restore replays them,
  then editing starts; Discard drops them, then editing starts.** Otherwise a Save would cover
  the held entries' seqs and mark them saved while no file holds them. **The journal is never
  replayed onto a file that changed elsewhere**: D-03 then offers only Restore as a copy (Flow
  11 step 4).
  **The changed-elsewhere record (cycle 25, from the reviewer's NIT-1):** **after WO-2 it is the
  registry's record of the user's file, or `openRecord()`**; a difference means D-03's "Restore
  as a copy", never a silent replay. **Before WO-2 there is no check**: the app opens the picked
  file itself and nothing records it, but nothing is written to the user's file before WO-2
  either.
  **Whichever open it is, the file opened is the ledger's working copy whenever the ledger has
  entries or marks, never the user's file** (cycle 24, "The working copy is in the ledger from
  the start" above).
- **Tiles:** 512 x 512 pixels at screen resolution times the zoom, with a small preview per page.
  Never a full page at print resolution [P §7.1][SP app].
- **Page shape (cycle 13, from the reviewer's NIT-1).** A hostile PDF can declare an absurd
  page, for example 1 pt by 10,000,000 pt. **The aspect used for layout is clamped to 1/50 to
  50 (ESTIMATE), and the real page is drawn inside that box**, scaled to fit, so no page item
  is too tall to lay out and no tile loop runs over millions of tiles. **The layout box's height is
  also capped at 200,000 px** (cycle 35, from WO-7; "height", not "long side", in cycle 36, from
  rq-bc60a7cc55d9): Compose can't lay out an item taller than 262,143 px, and a 50:1 page at 800% zoom in a wide window would pass that. No
  engine call is made for the part of the box outside the drawn page, and a long press maps
  through the same box.
- **Two separate memory budgets** (B1 measured both on a 2 GB emulator with a 330 MB,
  1,500-page file [SP Test 2]):
  1. **Picture cache:** 4 screens of ARGB_8888, capped at 128 MB, evicting the least recently
     used tile that is not on screen. **KEPT**: it never passed its budget, with no crash, and it
     is dropped on `TRIM_MEMORY_UI_HIDDEN`.
  2. **MuPDF's own native cache** (decoded images and fonts; MuPDF's default allows about
     256 MB). **New budget: start near 100 MB (ESTIMATE).** Uncapped, it took native memory to
     about 333 MB, with total memory peaking at 244 to 257 MB. With a 96 MB cap, where the app
     asks MuPDF to shrink its store to 40% when non-picture native memory passes the cap (checked
     once a second), the total peak fell to 166 MB, at a cost of about 6% fewer tiles drawn. The
     right number needs a real phone (OD-21).
  - Expect about **90 MB** with a document open, and **160 to 250 MB** under heavy use
    [SP meaning]. That is far below Play's thresholds [P §7.2].

## 5. The safe-save model

Based on [P §4.4], the design B1 proved [SP Test 3], and the lead's D-17 decisions. The
user-facing rules are in F-70 to F-72.

> **INV-1 Never lose the only complete version** (lead decision, 2026-11-12). While the
> original file may be incomplete, the app keeps every complete version it holds (the backup
> of the old version, and the kept new version with its journal). It deletes them only when
> **the original file itself** has been confirmed intact by a read-back, as either the old or
> the new version. Saving a copy elsewhere, closing the document, leaving the app, clearing
> lists, and the 30-day draft removal never delete them while the original may be incomplete.

Two user-confirmed exceptions keep INV-1's purpose (cycle 5):
- **Discard during a pending save** (NIT-A) may drop only the edits made after Later or S1. The
  backup and the earlier kept new version, the last one the user did not discard, stay.
- **The original is gone** (MIN-3): when the file can't be found or reached and the user has
  declined or failed Find file, it can no longer be incomplete at a place the app reaches. The
  user may then remove the unfinished save, but only after **Save the new version as a copy**
  has succeeded and the copy is confirmed intact by its read-back, and only after a
  confirmation that names what goes and the space it holds (D-17's "Not available" form).

INV-1 is stated only here. F-70, F-72, F-03, F-28, F-29, F-36, the 04 states and dialogs, and
10-settings cite it. Every action is checked against it in the audit table at the end of this
section. **"Pending"** below means a save-pending journal exists: after an interrupted copy,
after S1, after Later in D-17, or after Restore failed.

1. **On open:**
   - **Picker and recent files:** take the persistable grant at once [P §4.3]. If the provider
     gives a **seekable** descriptor, the engine reads the original directly, and the private
     working copy is made in the background after the first page, or at the first edit. **In M1
     it is made at open** (cycle 26, WO-2's departure (c)), before the first page, with the
     open-time checksum taken during that copy; the first page waits for it (about 0.2 s for
     100 MB on the emulator, P10). The background copy is a later optimisation (ESTIMATE: only if
     real phones show a slow first page). **The exception (cycle 27 round 2):** while the
     document is read-only because its working copy is missing (or the ledger has marks but no
     address), no working copy is made or recorded at open (§4).
     **While the working copy is made, the app hashes the source** (the open-time checksum) **and,
     at that same moment, compares the file's size and modified time with the open-time record**
     (the lead's decision, cycle 11 round 2). If they differ, the file counts as **changed
     elsewhere**, and the next Save shows D-07 before anything is written. **Known limit:** on a provider that gives no size and no time, a replacement between the open and the working copy is not detected, because nothing describes the file before the copy; with size and time, only a replacement that keeps both the same is missed. A
     provider that **cannot be read from the middle** fails seeking with `ESPIPE`; copying it
     into private storage first works, and MuPDF opens the copy [SP Test 3].
   - **"Open with" and share: copy on arrival. KEPT** [SP Test 4]. The temporary grant really
     goes away when the app is swiped from recent apps (`SecurityException` after `am
     force-stop`, although the file still exists), so the app works on its private copy.
   - **Low storage:** saving over a file needs free space for the pending new version **and** a
     backup of the original, so about **twice the file's size** (ESTIMATE). If space is short,
     the app says how much it needs, keeps reading, and offers Save a copy, or waits until space
     is freed (the "Low storage" state in 04).
   - First-page time with and without the copy (**SPIKE P10**): A1 measured, on the emulator, a
     21 ms first page for the 1,000-page, 100 MB file opened in place, and 176 ms to copy that file
     into app storage [SE §8]. Comparison only.
2. **Edits** are applied through the engine and recorded in an **edit journal** in private
   storage, within 2 seconds (ESTIMATE) and always in `onStop`.
3. **Save.** This is the design B1 proved (**M8 / P3 KEPT** on Android 10 and 17 with a fake
   provider; real providers UNKNOWN) [SP Test 3]:
   1. **Writable?** If the provider says it cannot be written (`FLAG_SUPPORTS_WRITE` off), or
      the file was **repaired** when it was opened (F-05), do not touch it. Offer Save a copy
      (D-05).
   2. **Write the complete new version** to a **pending file** in private storage. Use an
      incremental save when MuPDF allows it; after a repair or a redaction it throws, so do a full
      rewrite [SE §6][E S28]. A full rewrite also when this document was already written once and
      not reopened, for example after a failed swap (§4, cycle 23). **No save collects garbage**
      (MuPDF's `garbage` option stays 0, cycle 55): object numbers never change, so an annotation's
      `obj-<n>` id stays valid across saves, and a deleted annotation's object stays in the file, so
      its Undo can put it back (F-43) even after a Save in between. F-77's smaller copy (v2) may collect
      garbage because it writes a **new file that never becomes the session's base**. F-79's
      redaction (v2), applied in place, collects garbage too, so it **ends the undo history** and
      reopens the redacted file as the new base. So the session's history never loses an object it
      may restore. **The engine checks it inside `writeNewVersion`** by opening it with
      a second `Document` (`reopenedOk`); the session never calls `open()` on it (§4).
   3. **Changed elsewhere?** Run the check in step 6 below (D-07 if needed).
      **Editing waits from the tap on Save until the save ends Saved or Failed** (§4 "The edit
      ledger", cycle 16).
   4. **Backup and journal.** Copy the original to a **backup** in private storage, and note its
     hash and size. **The checksum hardening (the lead's decision, cycle 10):** before the journal
     is written and before the destination is touched, **compare the backup's checksum with the
     checksum taken at open**. They differ only if another app replaced the file since it was
     opened, **even with the same size and the same modified time**, which the size-and-time
     rule of step 6 can't see (P3b). If they differ, D-07 asks; the destination was never
     touched, so the backup and pending file just made in private storage are dropped **after
     D-07 is answered, unless Overwrite continues the save** (that backup then holds the other
     app's version, which is now the old version) **or Save a copy uses the pending file**. Then write the **journal** ("save pending": target, pending file, backup,
     old and new hashes and sizes, and the destination's size, modified time and, where
     possible, checksum **just before the copy starts**). Write the journal with a rename, so it
     is never half-written. **The save journal is written before `data/save`'s own companion
     record (`meta.kv`, which holds the seq the save covers)** (cycle 28, WO-2 round 3): a kill
     between the two leaves a journal without its companion, and step 4 then asks (D-17); a
     companion without a journal names nothing and is tidied. **If the user's file still reads
     back as the pre-copy version** (cycle 29, from the reviewer's MIN-B), **step 4 finishes it as
     a refused write**: the save's own files go once the read-back has confirmed the user's file
     intact as the old version (proof `OriginalIntact("old")`), **D-17 isn't shown, and Restore
     isn't offered for it**, because there is nothing to restore.
     **The journal's format (cycle 31, the lead's decision, from the architect's read
     rq-ddb1ee1f0cb0):** **the journal's first line after the key-value file's own header
     (`foldmark-kv 1`) is `format=2`, and its last line is the end marker `end=1`** (cycle 30).
     The app reads a journal only when both are there and it knows the format number (step 4,
     rule 0). **`meta.kv` carries the same `format=2` line; a `meta.kv` with a missing or
     unknown format counts as "no companion record"** (the paragraph above).
     **No build that writes a save journal without `format=2` ships** (cycle 32, the lead's
     decision on the reviewer's MIN-1 in rq-08788ebef400): test APKs 1 and 2 have no Save, and
     the first save-capable test or Play build already writes `format=2` and `end=1` (a release
     check, plan WO-2 step 8 and §9). So a complete journal from a build before `format=2` can
     exist only on the team's test emulators, never on a user's phone, and rule 0's "a temp
     with no `format=` line is cut, so nothing is pending" is safe for it.
   5. **Write with `"wt"`.** If `"wt"` is refused, use `"w"` followed by an explicit truncate.
      **Never use plain `"w"`.** In B1 the official example (plain `"w"`, no checks) tore the file
      even with an honest provider on Android 10 and 17, because `"w"` does not truncate there
      (**CUT**) [SP Test 3].
   6. **Patient read-back.** Read the target back and compare hash and size. **Wait** while the
      provider is still writing: give up only when nothing has changed (size or bytes) for the quiet time, 2.5 s
      (ESTIMATE; cycle 28, WO-2 round 3), or after 120 s. A one-shot read-back raced a slow provider and tore the file [SP Test 3]. While it
      waits, the save status line shows "Checking the saved file…" (04).
   7. **Match:** once the original is confirmed intact as the new version, **first** write the
      mark "saved but not swapped" for the edit journal's entries up to this save (**up to the
      seq the session's `writeNewVersion` returned**, for every save, as in §4, cycle 22), with a
      rename, together with **the new open-time record** (the saved file's size, modified time
      and checksum), and **then** delete the backup, the save journal and any earlier pending
      files, and say "Saved" (cycle 15, from the reviewer's MIN-1 and NIT-1). A kill before
      the mark leaves the save journal, so step 4 redoes Match; a kill after it leaves the
      entries marked, so D-03 never offers them back. **The confirmed pending file
      becomes the new working copy**, and the session swaps its base to it quietly (§4 "The
      base swap after a confirmed save"; cycle 13 round 2); if the swap fails, the pending file
      is deleted and the old document stays open. **The new working-copy address, closing the
      old handle and marking the edit journal's entries up to this save as saved happen
      together, only after the second handle opened**: the swap's rename turns the mark into
      "saved", together with the new address, and moves the base mark to this save's seq
      (`swapBase(newSource, newWorkingCopy, baseUpToSeq)`, §4 "The edit ledger", cycle 16),
      **all through one ledger call, `commitSwap`, in one rename** (cycle 19). Until then the old base, the old address and the
      full journal stay, and after a failed swap the entries keep the mark "saved but not
      swapped", never offered back as unsaved by D-03 (§4, cycles 14 and 15).
      **No match:** write the backup back, verify it, and tell the user: "Couldn't save over this
      file. Your original is back exactly as it was, and your edits are kept. Use Save a copy."
      Only once the put-back is confirmed intact as the old version by its read-back are the
      backup and the journal deleted; the edits stay in the working copy, marked unsaved.
      **Before those deletions, a `resolved` mark is written** (cycle 28, WO-2 round 3), so a kill
      part-way through them is finished at the next start without asking (step 4,
      `PutBackFinished`), and D-17 never offers Finish saving over a file whose backup is
      already gone.
      **A write refused before any byte:** if the provider refuses every way of writing before
      one byte reaches the user's file, the file is still the old version. Once a read-back has
      confirmed it intact as the old version, the pending file, the backup and the journal go,
      and **Save becomes Save a copy** (`NeedsSaveACopy(ReadOnly)`; cycle 28, WO-2 round 3), with
      **no S1 and no D-17**. **The `resolved` mark is written first** (cycle 29, from the
      reviewer's MIN-C), as for the put-back, so a kill part-way is finished at the next start
      without asking.
      **The put-back is skipped only when the user's file was never touched** (cycle 29, from the
      reviewer's MIN-D): a write that touched the file and then failed, for whatever reason,
      always puts the backup back.
      **A failed save's clean-up (cycle 29, from the reviewer's MAJ-A):** **it never deletes the
      session's or the registry's working copy, or the ledger's address, and every deletion goes
      through the guarded delete** with its proof. The save's own files stop counting as
      "unnamed" as soon as the journal names them, so a save that fails after its swap can't
      remove the working copy the document now runs on.
      **No match, and the backup's read-back fails too** (S1, lead decision, design round 2): delete nothing.
      Keep the pending file, the backup and the journal, so the next start treats it as an
      interrupted save (step 4). Tell the user at once (wording from design round 3): the title "Couldn't finish saving over this file",
      D-17's copy-started sentence, and the info box that both steps failed and that the changes and
      the backup are kept; Save a copy… (the default) or Not now; the status line
      "Not saved: the file may be incomplete" (never "Your original is back"). Home marks the file, and the next open shows D-17 in its
      **"copy started" form**: "The file may be incomplete. Your complete new version is safe on
      this phone."
4. **Repair at the next start, and the honest window.** Through the system picker there is no
   atomic replace [P §4.4]. **Between a kill during step 3.5 or 3.6 and the next start, the
   original can be half-written.** No overwrite can avoid that window. **Only Save a copy has no
   window**, because it never touches the original [SP Test 3]. The full new version (and the
   backup) stays in private storage until the copy is confirmed, so **the user's work is never
   lost**.
   - At every start, a leftover journal is checked. If a read-back confirms the target intact as
     the new version (hash and size match), the save is done and step 3.7's Match applies. Otherwise the file is marked "The last save did not finish", and opening
     it shows D-17 with **Finish saving** (repeat steps 3.5 to 3.7) and **Save a copy**. B1's
     spike finished the save by itself at start ("We finished it"), and also survived a second
     kill during recovery. The product asks first through D-17, because of the checks below
     (lead decision).
   - **A put-back that was read back as the old version is finished too** (cycle 28, WO-2 round
     3): with its `resolved` mark and the user's file confirmed intact as the old version by a
     read-back, the next start finishes its deletions without asking (`PutBackFinished`).
   - **Finish saving needs an intact backup** (cycle 28, WO-2 round 3): when the backup's
     checksum no longer matches the record, D-17 doesn't offer Finish saving (`BackupMissing`;
     "the backup of your original is missing"), because a copy over the original with no old
     version to put back could leave no complete version. Save a copy stays, and Restore when
     the user's file still reads back as the old version.
   - **A Restore the user already confirmed is the one exception (cycle 26, WO-2's departure
     (a)).** The Restore decision is recorded first (the seq it resets to, in `data/save`'s own
     record, written with a rename), then the ledger is reset, and the reset can be repeated. A
     kill between the decision and the deletions is finished at the next start without asking,
     **only if the user's file is still confirmed intact as the old version by a read-back** (the
     backup's hash); the backup itself is not required, because that read-back is the proof.
     Otherwise D-17 shows again. (The frozen ledger has no call that puts the decision and the
     reset into one rename; a repeatable reset after a recorded decision gives the same
     guarantee.)
   - **Finish saving runs the changed-elsewhere check first** (step 6), before anything is
     written. A destination that still matches the pre-copy record, or that is only a partly
     written copy of the pending file (a prefix of it), counts as unchanged. Anything else, or a
     destination that can't be read or described, shows D-07 in its normal or "can't tell" form.
     The prefix test is **KEPT** in P3e and P3b, also on a provider with no size and no time.
   - **What the prefix test accepts on purpose:** an empty file, or a shortened copy of the old
     file (when the save was incremental, the new version starts with the old file's bytes),
     also passes the prefix test. That is acceptable, because neither holds another app's
     complete version.
   - **After Later,** the changed-elsewhere baseline stays the pre-copy record (with the prefix
     rule) until the save is finished, so any Save runs the same check as Finish saving. The
     baseline is never reset when the document is opened from the kept new version. The save
     status line follows the file: "Not saved: the file may be incomplete" while the copy had
     started, or when the app can't tell whether it started (the original may be incomplete), the change count when it never started; both with
     the lasting hint "The last save did not finish" (F-70, 04).
   - **Restore the old version** (OD-29, DECIDED by the lead): if the destination still matches
     the pre-copy record **and** a read-back of it matches the backup's hash (the original is
     confirmed intact as the old version), delete the pending file and the backup, and clear the
     journal. A size and modified-time match alone is not enough (fixed in cycle 4, round 4). If
     the file can't be read, use the backup branch below.
     If the copy had started writing but the **backup is intact** (its hash matches the recorded
     old hash), run the changed-elsewhere check (step 6, with the prefix rule), write the backup
     back with `"wt"` and the patient read-back (steps 3.5 and 3.6). **Delete the pending file,
     the backup and the journal only after the read-back has confirmed the restored file intact as
     the old version.** If it does
     not match, keep both copies and the journal, and show the "Restore failed" state (F-70).
     **In both branches, once the restored original is confirmed intact as the old version,
     the ledger drops every entry of that pending save, up to its seq, and resets both marks**
     (§4 "The edit ledger", cycle 17), and the open-time record becomes the restored original's,
     from its confirming read-back (`discardUpTo(seq, restoredRecord)`, cycle 20). A
     kill before that confirmation leaves the save journal, so D-17 shows again.
     **With a document open, in both branches, the Restore swap opens a new private working copy
     made from the restored original** (the user's file, read back and confirmed intact as the
     old version), **never the backup itself** (cycle 20), and only then are the backup, the
     journal and the kept new version deleted (§4, "Restore resets the ledger"). This is the
     lead's option (a), a fresh working copy of the confirmed original; moving the backup into
     place is not used. Its cost is a full read of the user's file at Restore (cycle 21).
     Restore is unavailable only when neither holds. Restoring from the backup after a kill was
     run in **P3e: KEPT** (rows R1 and R2, with real `kill -9` too); real providers UNTESTED.
   - **Never a new backup while a save is pending** (MAJ-1, lead decision, 2026-11-12). While a
     save-pending journal exists (after S1, after Later in D-17, or after any interrupted or
     failed save), **step 3.4 is skipped**: the app never takes a new backup and never replaces
     the journal or its pre-copy record. Any Save or Finish saving **continues the pending
     save**: steps 3.5 to 3.7, with the changed-elsewhere check against the pre-copy record and
     the prefix rule. **Save a copy during a pending save** (NEW-1) writes the new version to the
     new file only: it keeps the backup, the kept new version and the journal, the original
     stays marked "The last save did not finish", and D-17 (Finish saving, Restore the old
     version) stays available for it (INV-1). If the user edited after Later or
     S1, step 3.2 writes a new pending file, the journal records its hash with a rename, and the
     earlier pending file is kept until the save is confirmed, so the prefix rule can still
     recognise a partly written copy of it (ESTIMATE). Only after the pending save is confirmed,
     or the old version is restored and confirmed, may a new save start from step 3.1 with a
     new backup. **Run in P3e: KEPT** (row R3, after an interrupted save, after S1 and after
     Later with edits); real providers UNTESTED.
   - **D-07 during a Restore** offers Restore anyway, Save a copy and Cancel (the default, back to
     D-17).
   - **SPIKE P3c (optional):** where a provider supports rename or a sibling file, write next to
     the original and rename into place, so the swap is atomic there.
   - **Leftover files at the next start (cycle 26, from WO-2 and the reviewer's MAJ-3 on WO-2),
     in this order:**
     0. **The save journal's state** (cycle 29, from the reviewer's MAJ-B in rq-4b293654f3f9; it
        refines cycles 26 and 28):
        - **When `journal.kv` is missing, a `journal.kv.tmp` that parses fully is the journal**
          (the rename's fallback removes `journal.kv` only after the temp is synced, so nothing
          is lost), and rule 1 applies to it.
          **"Parses fully"** (cycle 30, from the reviewer's NIT-1 in rq-8b19ac147edf): the header
          line, **`format=2` as the first line after it** (cycle 31), every line a valid
          `key=value`, every required key present, **and the end
          marker `end=1` as the last line**, which the journal write adds after every other key.
          A temp cut at a line boundary then never passes for a whole journal. **The code at
          `ce98f2d1` has no end marker yet** (`KeyValueFile` writes the header and the `key=value`
          lines only); it is an open item of WO-2 step 8. Until it is built, "parses fully" means
          the rest of the list. That is harmless, because a cut temp with no `journal.kv` can only
          be a first write, and a temp read as the journal deletes nothing on its own say-so
          (rule 1 decides).
        - **When `journal.kv` is missing, a `journal.kv.tmp` that doesn't parse is a first write
          that died before any copy started: nothing is pending, and the user's file is
          untouched.** The temp is tidied, and Save works. **A temp cut short anywhere** (no end
          marker, or a first line that isn't complete, so no `format=` line) is such a write
          (cycle 31). **Only a complete temp whose format number the app doesn't know** (a newer
          app's journal, after a downgrade) **is "can't tell"**, as for a damaged `journal.kv`.
        - **A `journal.kv.tmp` next to a readable `journal.kv`** is a rewrite that never took
          effect: `journal.kv` is the journal, and the temp is tidied.
        - **A journal write that fails removes its own temp file only when writing the temp
          itself failed, before any rename** (cycle 30, from the reviewer's MIN-1), so a full disk
          can't leave one behind. **Once `journal.kv` has been deleted for the rename's fallback,
          the temp stays**: it is then the only journal, and it is read as the journal (the first
          sub-rule). A failed rename never removes it.
        - **A damaged `journal.kv`, or one with a missing or unknown format** (cycle 31: a
          renamed `journal.kv` is always complete, so a missing format can only mean damage or
          an older build's journal, which is never read as a current one), **means "a save may
          be pending" everywhere** (the sweep, the
          choice of file at open, a new save): **nothing is adopted or deleted, a new save is
          refused, and the user is told the app can't tell** what state the last save is in: the
          **can't-tell dialog**, "An unfinished save can't be read", with **Save a copy** and
          **OK** (cycle 28, WO-2 round 3; 04, D-17's can't-tell form), and the status line "Can't
          tell whether the last save finished".
        - **The way out of "can't tell"** (cycle 29): **Remove this unfinished save**, offered
          only after a Save a copy confirmed intact by its read-back and the user's
          confirmation, as for "Not available". Remove never touches the working copy or the
          ledger's address, and it removes the damaged journal and the save's own leftovers only
          once the copy is confirmed intact by its read-back, each through the guarded delete;
          then Save works again.
          **What Remove deletes, said in its dialog** (cycle 30, from the reviewer's MIN-2): the
          damaged note, the newer version (the pending file or files) and **the backup of the
          old version**, once the copy is confirmed intact. The dialog also says that **the
          user's file may be incomplete**, because "can't tell" counts as "may be incomplete".
          **The newest complete version is kept** in the confirmed copy and in the working copy,
          which Remove never deletes.
          **Remove also clears the older `work-s*` files** of the work folder that no session,
          registry or ledger names, as the sweep would (cycle 31, from the architect's NIT-2 in
          rq-ddb1ee1f0cb0: the spec says what the code does); it never deletes the live copies
          (the session's, the registry's and the ledger's working copy).
          **While the document is read-only, "can't tell" stays until WO-11** (cycle 31): a Save
          a copy of a read-only document is refused (§4), so no confirmed copy is possible, and
          Remove is never offered then.
     1. **A save journal exists:** nothing is adopted or deleted; step 4 above decides first
        (Match redone, a recorded Restore finished, or D-17), before D-03.
        **Also for a read-only open** (cycle 31, the lead's decision on the architect's MIN-2 in
        rq-ddb1ee1f0cb0), a missing working copy included: **the document keeps its save
        handling, and step 4 runs.** Match and a finished Restore can't swap while read-only
        (§4), so they don't run then and **D-17 asks instead, in its read-only form** (04); the
        status line shows "Not saved: *reason*" whenever the original may be incomplete.
        **Start-up Match stays off while read-only** (cycle 32, the lead's decision on the
        reviewer's MIN-2 in rq-08788ebef400): **no mark, no swap, no adoption and no deletion**,
        even when the user's file reads back as the new version. **Then the file is not "may be
        incomplete":** D-17's read-only form shows the **copy-finished situation**, "Your file
        holds the new version. It couldn't be switched to here.", and offers **only the
        copy-out actions** (Save a copy of the kept new version, and Save the old version as a
        copy when the backup is intact); the status line says "Your file holds the new
        version" (04), never "may be incomplete". The next open that isn't read-only redoes
        Match as usual.
     2. **No journal, and the ledger has a "saved but not swapped" mark for seq *X*:** the
        confirmed new version is adopted only if a kept file's checksum equals the ledger's
        open-time record (`openRecord()`, written with the mark); the document opens from the
        ledger's working copy and then swaps to it (the mark becomes "saved"). If none matches,
        nothing is adopted and the mark stays.
     3. **The ledger's working copy is the one that counts** (§4): if the registry names an older
        one, the registry is corrected from the ledger **(not from an untrusted ledger state,
        §4)** (cycle 33 round 3, from the reviewer's MIN-2 in rq-a125ed3ba235: while the state is
        untrusted, the ledger's address is unknown, not "none", and the registry's pointer to
        the working copy is what WO-11's D-03 needs). **If the ledger's working copy is missing
        or unreadable while the ledger has entries or marks, the file opens read-only and
        unreplayed with the note** (§4, cycle 25); nothing is adopted by guessing.
     4. **Everything else in the document's work folder** (older working copies and `.tmp` files)
        is deleted only when no journal exists (rule 0 included), the document opened **and is not
        read-only** (cycle 27 round 2), and the
        file is neither the ledger's working copy, nor a candidate under rule 2, nor named by any
        journal; each deletion goes through the guarded delete with the proof "superseded working
        copy".
        **A whole document folder that no registry entry file names, readable or not** (cycle 40,
        from the reviewer's ruling (a) in rq-5026acc016d4; cycle 41, NIT-1 in rq-0f2b4857dad1: a
        present but unreadable entry file names its folder too, so it keeps it). **Such a folder
        is never removed only because nothing names it** (cycle 41, the lead's decision on the
        reviewer's MIN-1 in rq-0f2b4857dad1, option (a), **a tombstone**): it may hold **the app's
        only copy of a file**, an arrival's copy (F-03) or the copy of a clean document whose own
        file is gone, and once its registry and list entries are lost, nothing says where its
        file is. So:
        - **the retirement, in this order** (F-03; builder-2's WO-10 follow-up, cycles 40 and 41;
          the order is cycle 42's, the lead's decision on the reviewer's MIN-1 in
          rq-9c9775348a6e): **(1) it writes a small "retired" note in the folder first; (2) then
          it removes the Home entry and the registry entry** (and the grant, F-03); **(3) then it
          clears the folder at once.** **The clearing deletes everything else in the folder first
          and the note last**, or deletes the whole folder in one step. **So a kill at any point
          leaves either a folder that is still named** (kept, and retried by the next retirement
          or repair) **or a noted folder** (removed by the sweep), **never an un-noted folder that
          nothing names**, which would show as a stale recovered entry. A note in a folder that a
          registry entry file still names is an unfinished retirement: when the document stays
          (no other document took its file), the next Home refresh removes the note, so a
          later loss of that entry can't let the sweep take a live folder. **WO-11's sweep alone isn't enough:** if the
          moved document later leaves that file, an open of the file gives the retired document's
          id again and would reach its stale working copy and ledger. Cleared at once, that open
          starts fresh, like a first open. **An open that reaches a folder with the "retired"
          note** (a clearing that failed) clears it first, under the conditions below, and starts
          fresh;
        - **WO-11's sweep**, at start-up before the first open and at each Home refresh, **removes
          only folders that carry the "retired" note** (the kill between the note and the
          clearing), and only when all of these hold too, read at that moment: no registry entry
          file names it, readable or not; it has no save journal, no temp journal and no damaged
          note; its ledger state is trusted (§4) and holds no entry after its latest mark; it is
          neither the open document's nor the remembered one's; and no list entry names its id.
          Each removal goes through the guarded delete with the proof "retired folder, nothing
          unsaved";
        - **every other folder that nothing names is kept** (folders left by older builds, and
          lost or damaged entries): **one whose save journal names its file is put back on Home
          as an ordinary unfinished entry** (WO-10's recovery from the journals, which know its
          address); **every other one with a working copy has no address, and is shown on Home
          as a recovered entry** (04 SH-11). **When its ledger holds entries after its latest
          mark, it is shown as "recovered, with unsaved changes"** (cycle 42, the lead's decision
          on the reviewer's MIN-2 in rq-9c9775348a6e), and **its Save a copy writes the working
          copy with those changes applied**: it opens from the working copy with the ledger
          replayed and runs F-70's Save a copy, the same path. Only the user's Remove of a
          recovered entry deletes it, after asking, in the retirement's order: the note first,
          then everything else, the note last. **A recovered entry whose ledger can't be trusted,
          or whose save note is damaged, can be removed only once a Save a copy of it is
          confirmed intact by its read-back** (cycle 46, the lead's decision on the architect's
          MIN-1 in rq-9f47c4976a52); its question says the app couldn't read all of its notes
          (04 SH-11). **`docs-trash/` is emptied by the sweep, except a folder that may hold an
          unfinished save (a journal, a damaged one, or its leftover temp file), which is kept**
          (cycle 47, the lead's decision on the reviewer's MIN-1 in rq-51b4b6bba29a). **The one
          exception: the user's confirmed Remove writes an intact "removed by the user after a confirmed copy"
          mark into the folder before moving it, and only a folder with that intact mark is emptied
          despite a damaged note.** And **the sweep also empties `edit-ledger-trash/`**, which holds
          only ledgers that were forgotten under these rules (trusted and empty, or confirmed by the
          user) (cycle 46). **A recovered entry's Save a copy writes its temporary copy in
          `recovered-copy-tmp/` (in the app's no-backup storage), never in the recovered folder**,
          and **the sweep deletes leftovers there that are older than one hour and not being
          written** (cycle 48, from the architect's S-1 in rq-00852cbacc05; WO-13 makes the sweep
          skip a copy still being written, the reviewer's NIT-1 in rq-761fb857dacd). They are only
          temporary versions of a copy: the recovered folder keeps its own working copy and ledger.

        None of these may be relaxed: the same kind of folder also comes from a damaged or lost
        registry entry, which may hold unsaved edits or the only copy of a file.
5. **Costs:** the backup doubles the disk and read work of a save (a 300 MB file is copied twice,
   plus the read-back) [SP Test 3]. Never hold the whole PDF twice in memory [P §7.4].
6. **Changed elsewhere:** before writing, compare the destination's size and modified time with
   the values recorded at open. If they differ, ask (D-07). **The checksum taken at open** is
   computed from the source while the working copy is made (step 1), which reads the whole file
   anyway, so it costs no extra read; **at that moment the size and time are also compared with
   the open-time record**, and a difference marks the file as changed elsewhere. The checksum is
   then compared with the backup's checksum in step 3.4, which catches a replacement with the
   same size and the same modified time. Some providers give no size ("can
   be null" [P §4.2]) or no modified time; then the checksum comparison alone decides.
   **When no checksum was taken at open:** size and time decide if the provider gives them;
   if it gives neither, D-07 asks in its **"can't tell"** form. Nothing is written before the
   question. **P3b: KEPT** (spike `spike/platform` at `5fa7e1e9`, `spike-platform.md` Part M0-P3b): 109 checks on Android 17 and 10.
   **Known limit:** on a provider that gives no size and no time, a replacement between the open and the working copy is not detected, because nothing describes the file before the copy; with size and time, only a replacement that keeps both the same is missed.
7. **Keep the original** (v1, F-36): before the first save over a file, keep its original
   version in private storage (the backup above can become it). While a save is pending, that
   kept original is never removed, by its 30 days or by Clear (INV-1).
8. **Not tested yet:** real providers (Google Drive, chat apps, SD cards), power loss (a kill is
   not a power cut), two apps writing the same file, slow providers with files over 100 MB, a
   provider that refuses `"w"` as well [SP Test 3]. The recovery branch that puts the backup back
   after a kill now **ran in P3e and was KEPT** (M0). Real providers wait for a device (OD-21).

### Every action against INV-1 (audit, cycle 4 round 4)

States: **Clean** (no changes), **Unsaved** (a draft, the original intact), and the four
**pending** states: **Interrupted** (a copy over the original was cut off), **After S1**,
**After Later**, **After Restore failed**. "Complete versions" are the backup, the kept new
version(s) and the journal. "Fixed" marks a row changed in this round.

| Action | Can run in | What it may delete | Only on this confirmed condition | Fixed? |
|---|---|---|---|---|
| Save (the user taps it) | Unsaved; all pending states (it continues the pending save, no new backup) | The pending file(s), the backup, the journal | The read-back has confirmed the original intact as the new version (step 3.7 Match). After a put-back, the backup and journal go only when the put-back is confirmed intact as the old version | Step 3.7's put-back case made explicit |
| Finish saving (D-17, Resolve) | All pending states **with an intact backup** (otherwise D-17 doesn't offer it: `BackupMissing`, cycle 28) | The same as Save | The same as Save; D-07 runs first | **Fixed (cycle 28)** |
| A damaged `journal.kv` (§5 step 4, rule 0; a `journal.kv.tmp` alone is the journal when it parses fully, and means nothing is pending when it doesn't, cycle 29) | Any | **Nothing** until the user removes it: nothing is adopted or deleted, a new save is refused, and the can't-tell dialog shows. **The way out is Remove this unfinished save** (cycle 29): only the damaged journal and the save's own leftovers, never the working copy or the ledger's address | Remove: a Save a copy confirmed intact by its read-back, and the user's confirmation | **Added (cycle 28; changed in cycle 29)** |
| A failed save's clean-up (cycle 29, from the reviewer's MAJ-A) | Unsaved; pending | Only the save's own files that no journal names yet (a pending file or a backup made before the journal) | **Never the session's or the registry's working copy, or the ledger's address**; every deletion goes through the guarded delete with its proof | **Added (cycle 29)** |
| A kill between the journal and `meta.kv`, the user's file still the pre-copy version (cycle 29, MIN-B) | Pending, no companion record | The pending file, the backup, the journal of that save, as for a refused write | A read-back has confirmed the user's file intact as the old version (`OriginalIntact("old")`); D-17 isn't shown and Restore isn't offered | **Added (cycle 29)** |
| The put-back's deletions, finished at the next start (`PutBackFinished`) | A pending save with its `resolved` mark | The pending file(s), the backup, the journal | The user's file is confirmed intact as the old version by a read-back (the `resolved` mark was written only after the put-back's own read-back) | **Added (cycle 28)** |
| A write refused before any byte (`NeedsSaveACopy(ReadOnly)`) | Unsaved (a new save) | The pending file, the backup, the journal of that save | A read-back has confirmed the user's file intact as the old version (no byte reached it). **The `resolved` mark is written first** (cycle 29, NIT-1/MIN-C), so a kill part-way is finished at the next start as for `PutBackFinished`, without D-17 | **Added (cycle 28; changed in cycle 29)** |
| The base swap after a confirmed save (§4) | After step 3.7 Match (Save, Finish saving) | The **old working copy**, once the swap has worked; the confirmed pending file is **kept as the new working copy**. If the swap fails: the pending file, and the old working copy stays | The original is already confirmed intact as the new version, and the engine has opened the new working copy | **Added (cycle 13 round 2, A)** |
| Save a copy | Unsaved; all pending states | **Nothing** in a pending state (NEW-1): the backup, the kept new version, the journal and the home marker stay, and D-17 stays available. In Unsaved: **nothing**; the draft stays with the original, which still lacks the edits (the copy is a separate file; cycle 26, WO-2's departure (d)) | None, in any state: Save a copy never deletes | **Fixed (NEW-1; cycle 26)** |
| Save automatically | Unsaved only. **It does not run in a pending state**: the user resolves the pending save through D-17 or Resolve | The same as Save | The same as Save | **Fixed**: it could have finished a pending save without D-07's question |
| Restore the old version (D-17) | All pending states where it is offered ("Try again" after Restore failed) | The kept new version(s), the backup, the journal; **the ledger drops that save's entries and resets both marks** (cycle 17) | A read-back has confirmed the original intact as the old version: in the untouched branch by matching the backup's hash, in the backup branch after writing it back | **Fixed**: the untouched branch needed only the pre-copy record (size and time) |
| Discard (D-02, D-11; D-03's Discard) | Unsaved: deletes the draft after asking. Pending: it discards only the edits made after Later or S1, back to the kept new version (the user-confirmed exception to INV-1, NIT-A) | Unsaved: the draft only. Pending: **never** the kept new version, the backup or the journal; to drop the new version, the user uses Restore the old version | Unsaved: the original is intact (no pending save). D-03 is never shown for a pending save: D-17 is | **Fixed**: Discard after Later was undefined |
| Later (D-17) | All pending states | Nothing | - | - |
| Resolve (the lasting hint) | After Later, after S1 | Nothing; it shows D-17 | - | - |
| Closing the document, leaving the app | Any | Nothing. Unsaved: D-02 asks. Pending: everything stays, with the home marker | - | - |
| Android kills the app, the phone turns off | Any | Nothing at the time. At the next start, the leftover journal is checked | Only a read-back confirming the original intact as the new version ends the pending save (step 4) | **Fixed**: "already the new version" now needs a read-back |
| Android clears storage when space is low | Any | Only the app's cache folder. Drafts, working copies, pending files, backups and journals are kept in the app's files folder, never in the cache (NFR-26) | - | **Fixed**: where they live was not stated |
| Delete all drafts (S-06) | Unsaved drafts; pending saves | Unsaved drafts, after asking and naming what is lost. **Pending saves are listed but never deleted**: "The last save did not finish. Finish saving or restore the old version first" | The original is intact for every draft it deletes | **Fixed** |
| Kept originals and pending saves: Clear (S-06, v1) | Files with a kept original; pending saves | Kept originals of files with no pending save. **Pending saves can't be cleared** | No pending save for that file | **Fixed**: Clear covered pending saves |
| Clear recent files (S-06) | Any | List entries and their access grants. Entries with unsaved changes or a pending save **stay** in the list with their grants (Finish saving and Restore need access); the confirmation says how many stay | - | **Fixed** |
| Remove from list (SH-11) | Clean, Unsaved; pending | Clean: the entry and its grant. Unsaved: also the draft, after asking. **Pending: not offered**, with the reason "Finish saving or restore the old version first" | Unsaved: the original is intact | **Fixed** |
| The 50-entry list limit (F-03) | Any | The oldest entry and its grant | Entries with unsaved changes or a pending save never drop off | **Fixed** |
| The 30-day draft removal (F-72) | Unsaved drafts | The draft, at least 3 days after the warning was first shown. **A warning counts only when it was shown after the draft's last change, and a saved draft forgets its record** (cycle 46, MAJ-1 in rq-9f47c4976a52) | The original is intact. **A pending save is never removed by age**; its marker stays until it is resolved | **Fixed** (states the pending case) |
| Kept original, 30 days (F-36, v1) | Files with a kept original | The kept original | No pending save for that file (the backup can be the kept original) | **Fixed** |
| Delete file (D-18, v1) | Clean, Unsaved | The file itself, after D-18 asks; then its draft, which has no file left to go into (ESTIMATE: D-18 names only the file) | **Pending: not offered**, with the reason "Finish saving or restore the old version first" | **Fixed** |
| Revert to last saved; Restore the original (D-11, v1) | Unsaved | Revert: the draft. Restore the original: runs as a new save, with its own backup | **Pending: not offered**; Restore the old version is the way back (a new save would need a new backup, which MAJ-1 forbids) | **Fixed** |
| Share "with changes" | Any | Only its own temporary copy (F-73), never a complete version | - | - |
| Share "original" (SH-05) | Unsaved: the file as last saved. **Pending: never the file at its location.** It shares a temporary copy of the **backup** as "Share the old version" when the backup's hash matches the record; otherwise it is unavailable with "The file may be incomplete. Share with changes, or finish saving first." | Only its own temporary copy | - | **Added (MIN-1)** |
| Print, Merge, Extract, page pictures and Properties of a pending file (v1) | Pending | Nothing. **Every reader of a pending file uses the kept new version, or the backup for "as last saved", never the possibly incomplete original**; Merge says so when a chosen file has an unfinished save | - | **Added (MIN-2)** |
| The original is deleted or moved, or access to it is lost | Pending | Home and D-17 show the **"Not available" form**: Find file; **Save the new version as a copy**; **Save the old version as a copy** (from the backup, if its hash matches); and, once the new version's copy is confirmed intact, **Remove this unfinished save**. Only that last action deletes the kept new version, the backup and the journal, once the copy is confirmed intact and the user has confirmed a dialog that names them and the space held | The copy of the new version is confirmed intact by its read-back, and the user confirms the removal | **Added (MIN-3)** |
| Find file onto a file that already has a document (D-17, SH-11; F-03 "One document per file", cycle 38; **only a Find file that would move a document**, cycle 40) | Unsaved; pending (the document being moved) | **The other document only when it is clean**: its Home entry and registry entry, through the ordinary clean removal, and **its grant, unless it is the grant of the file the moved document now uses** (cycle 40, so a kill during the retirement never leaves the moved document without access to its file); then the moved document takes the file, and the retired document's folder is cleared at once under step 4 rule 4's conditions (cycle 40). **With unsaved changes or a pending save there, nothing**: Find file is refused with "This file already has unsaved changes or an unfinished save in Foldmark. Open it from Home to finish them first." **A Home entry with nothing unfinished moves nothing** (cycle 40): Find file opens the picked file's own document and drops the old entry through the ordinary clean removal | The other document is clean (no unsaved changes, no pending save, no unreadable note) | **Added (cycle 38)** |
| A document folder that no registry entry file names, readable or not (§5 step 4, rule 4; a retired document's, F-03; cycles 40 and 41, WO-11's sweep) | Any | **Only a folder that carries the "retired" note** (cycle 41, the tombstone the retirement writes before it clears the folder): the whole folder (its working copies, its ledger and its marks), through the guarded delete with the proof "retired folder, nothing unsaved". **Every other folder that nothing names is kept**, because it may hold the app's only copy of a file: one whose save journal names its file is put back on Home as an ordinary unfinished entry; every other one with a working copy is shown on Home as a recovered entry ("recovered, with unsaved changes" when its ledger holds entries after its latest mark, cycle 42). **The retirement and a recovered entry's Remove write the note first and delete it last** (cycle 42) | **The "retired" note, and all of these, read at that moment:** no registry entry file names it, readable or not; no save journal, no temp journal and no damaged note; its ledger state is trusted (§4) and holds no entry after its latest mark; it is neither the open document's nor the remembered one's; no list entry names its id | **Added (cycle 40; cycle 41)** |
| A recovered entry's temporary copy in `recovered-copy-tmp/` (§5 step 4, rule 4; 04 SH-11; cycle 48) | Any | **Only leftovers in `recovered-copy-tmp/`**: the temporary versions a recovered entry's Save a copy writes there. **Never** the recovered folder, its working copy, its ledger or a journal | **Older than one hour and not being written** (WO-13 skips a copy still being written). A Save a copy whose temporary version was removed **may fail ("The copy was not saved")**; it may also complete, or fail before writing (cycle 49, from the reviewer's NIT-1 in rq-a35dd4cc298d). Nothing else changes | **Added (cycle 48)** |
| Two documents naming one file after a kill (F-03, cycle 40; at the next Find file onto that file or Home refresh) | Any | **A clean one**, retired as Find file retires one (the grant of the file the other uses is kept); if both are clean, the file's own document | It is clean, read at that moment, and **a document open in a window, or the remembered one, is never retired by the repair** (cycle 41; the repair waits until it is neither). **If both have unfinished work, nothing**: both stay on Home | **Added (cycle 40)** |
| "Remember recent files" turned off (S-06) | Any | Ordinary list entries. **Entries with unsaved changes or a pending save stay visible on Home** (under "Unfinished work"), with their grants, even with the setting off, so the way back to D-17 is never hidden | - | **Added (MIN-4)** |
| Two windows on the same file (v2, F-92) | Any | Nothing. There is **one pending save per file**, shared by every window (the journal and the backup are kept per file, not per window), and only one window can run a save for that file at a time; the others show it as saving | - | **Added (NIT-B)** |
| The changed-elsewhere check (Save, Finish saving, Restore) | Unsaved; all pending states | Nothing at the destination. For a new save that fails the check, the backup and pending file it just made in private storage are dropped, because the destination was never touched | D-07 asks before anything is written (P3b: 0 write sessions). **The checksum hardening:** the open-time checksum is compared with the backup's checksum before the destination is touched (step 3.4), so a same-size, same-time replacement is caught; with no open-time checksum and no size or time, D-07's "can't tell" form. **In a pending state, the pre-copy record (with its checksum where taken) and the prefix rule decide, as before** (the hardening of step 3.4 is skipped there) | **Added (cycle 10)** |
| Low storage during the copy | Unsaved, pending | Nothing extra. Before the copy, the space check stops the save ("Not enough space to save", step 1). A write that fails during the copy goes to step 3.7's put-back, or to S1 when the put-back fails too | The same as Save | **Added (NIT-C)** |
| Uninstalling the app, or "Clear storage" in Android's app settings | Any | Android deletes all private storage, pending saves included | **Known, accepted limit**: the app can't prevent or intercept it. The user is warned by the lasting home marker and viewer hint while a save is pending, and Help says that uninstalling or clearing the app's storage deletes unsaved changes and unfinished saves (F-87). Phone backups don't keep them either while they are excluded (OD-27) | Stated |

**P3e ran the save, Save a copy and Restore rows (R0 to R8) and they passed** on Android 10 and
17 with a fake provider (M0). **The rule: every row not named in R0 to R8 is UNTESTED, and on a
real provider every row is.** That includes:
- **Discard during a pending save** (D-02, D-11, and D-03's Discard);
- **closing the document and leaving the app**;
- **Later and Resolve as actions**;
- **Share "with changes"**;
- **the kept originals** (Clear and their 30 days, v1);
- the list and settings rows: Delete all drafts, Clear recent files, Remove from list, the
  50-entry limit, the 30-day removal, Delete file, Revert, the readers, recent files off, two
  windows, Save automatically, D-07 during a Restore, low storage during the copy, the cache
  folder, the base swap after a save, and uninstall.

WO-2's rows 7 to 9 (Later, D-02 Discard, closing the document) will test some of them in M1.

## 6. Where state lives

| State | Lives in | Survives |
|---|---|---|
| Open document session (engine handle, working copy, journal) | A process-level document holder in the app process, keyed per window | Recreation (fold, rotate, resize; **KEPT** [SP Test 1]). Process death: rebuilt from the working copy and journal |
| The place (page; centre inside the page as two fractions; zoom as a fraction of fit width of the current layout), view mode. **For a flowing document (F-98, cycle 59) also its chapter place:** the layout, the page count, the chapter, the page within it, that chapter's page count, and the first words of the page when it has words (the layout and the chapter place always; the words optional). **MuPDF's bookmark is never stored** | The process-level holder, plus a small saved note written when the app goes to the background | Recreation and process death (**KEPT** [SP Test 1]); a flowing document's place by F-98's restore rule (the same layout: the same page; otherwise the chapter's proportion, sharpened by the first words inside that chapter) |
| Password of an open protected document | App process memory only; never on disk | Recreation and engine restarts. **Not** process death: D-01 asks again in its restore form (F-04) |
| Pending save (new version, backup, journal) | Private storage | Everything, until the copy over the original is confirmed (§5) |
| Unsaved edits | The edit journal in private storage, plus the engine's in-memory document | Everything, including process death and reboot |
| Selected tool and its options, open panel, search text, selection | The process-level holder or `ViewModel`, plus `rememberSaveable` (small values only) | Recreation and process death |
| Undo history | In memory; rebuilt from the journal after process death where possible (**SPIKE**) | Recreation. Process death: best effort (OD-12) |
| Recent files, positions, settings, signatures, bookmarks | Local database or DataStore in private storage | Everything except uninstall |
| Picture cache and MuPDF's native cache | Memory (two budgets, §4); released on `TRIM_MEMORY_UI_HIDDEN` [P §7.2][SP Test 2] | Rebuilt as needed |

## 7. Spike plan and results

Spikes **A1** (MuPDF), **A2** (PDFium fallback) and **B1** (platform) are done (2026-11-12).
**A3** (P11, the embedded typed-signature font; builder-1, `tk-21fcded79e0e`) is **done**: P11 is
KEPT with a changed design, and P14 remains. The
engine checks M1 to M11 and their results are in [0001](../decisions/0001-pdf-engine.md). Where
the evidence lives is said at the top of this file.

| # | Prove | Result | Where |
|---|---|---|---|
| P1 | Fold continuity on `pdf-fold`: page 37, zoomed, scrolled inside the page; 20 fold cycles, rotations, window resizes | **KEPT**: 82 of 82 checks matched; document opened once; Activity recreated 41 times without harm; two-page mode followed the width [SP Test 1]. Finger gestures and real split screen were not tested | B1 test 1 (done) |
| P2, M7 | Memory with the 1,000-page and 330 MB files under fast scroll and deep zoom, 2 GB emulator | **KEPT**, with a new native-cache budget (§4) [SP Test 2]. Not run on `pdf-fold` (bigger window), with heavy vector pages or two documents open | B1 test 2 (done) |
| M1 to M6 | 16 KB and size; annotations; forms; page operations; passwords; damaged files | **KEPT**, with the app work items in 0001 [SE §11]. **UNKNOWN**: "looks right in other apps" (until a device test), field frames on real forms, and the accessibility flag. **Not tested in A1:** arm64, Android 10, the foldable emulators, and the shared files `cjk.pdf`, `signature-field.pdf` and `big-1500p-330mb.pdf` (so CJK rendering in the viewer is untested) [SE §9] | A1 (done) |
| P3, M8 | Safe save through a fake provider (`"w"` not truncating, read-only, refusing `"wt"`, not seekable, slow), app killed mid-save, Android 10 and 17 | **KEPT**: journal + backup + `"wt"` + patient read-back + repair at the next start, with the window in §5.4. **CUT**: plain `"w"`. **UNKNOWN**: real providers [SP Test 3] | B1 test 3 (done) |
| P3b | The fake provider hides size and modified time; a file replaced by "another app" after an interrupted save | **KEPT** (spike `spike/platform` at `5fa7e1e9`, `spike-platform.md` Part M0-P3b): 109 checks on Android 17 and Android 10. With no size and no time, the checksum fallback lets an unchanged file through and catches a replaced one; with no open-time checksum, D-07's "can't tell" form; a file replaced with a different size or time shows D-07; after an interrupted save, Finish saving and Restore both show D-07 first. **Nothing is written before the question** (0 write sessions at the provider). **The limit it found:** a replacement with the same size and the same modified time passes size and time; **closed by the checksum hardening in §5 step 3.4** (the lead's decision, cycle 10). Not tested: real providers, a size without a time (or the reverse), D-07's buttons | M0 (done) |
| P3c | Optional: atomic swap where a provider supports rename or a sibling file | Not run | later |
| P3e | **Restore from the backup after a kill** (D-17's Restore the old version): kill during the copy, then Restore; also a read-back mismatch during the Restore; and **a Save while a save is pending** (after S1, and after Later): the backup and the journal's pre-copy record must stay unchanged | **KEPT** in M0 (spike `spike/platform` at `a56c209e`, `spike-platform.md` Part M0, M0-P1): rows R0 to R8 pass on Android 17 and Android 10, 87 checks each, plus real `kill -9` runs during the copy and during the Restore; the kill signal did not trigger. Real providers and the list and settings rows: UNTESTED. The pass lines were: the old version comes back byte for byte; on a mismatch nothing is deleted and "Restore failed" is shown; a Save during a pending save keeps the existing backup byte for byte and resumes the pending save; **Save a copy during a pending save** leaves the backup, the journal and the D-17 marker in place (NEW-1) | M0 (done) |
| P3d | Which provider flags (rename, copy, delete) the emulator's providers report, for F-28 and F-36 | Not run | later |
| P7 | "Open with" and share; the copy after the sender has gone | **KEPT**: copy on arrival works; the grant goes away on a swipe-away (`am force-stop`) but not on `kill -9` [SP Test 4]. Started from the shell, not through the Files app's screens | B1 test 4 (done) |
| P10 | First-page time with and without the working copy | **Partly measured** (emulator, comparison only): 21 ms first page in place, 176 ms copy for 100 MB [SE §8] | partly (A1) |
| P4 | Two-page spread and hinge bounds in book posture on `pdf-fold` | Not run (B1 tested width-based spreads only) | later |
| P5 | TalkBack: page text as accessibility nodes (Level 1) | **KEPT for the accessibility tree** (spike `spike/platform` at `a56c209e`, `spike-platform.md` Part M0, M0-P2): "Page N of M", one node per paragraph from MuPDF's structured text, a scanned page says "scanned image, no text", both pages of an open fold in spread order. **MuPDF's order is wrong for a two-column page whose file lists text line by line across**; our own **column step** fixes the test pages, but not spanning headings, tables or right-to-left text. Real TalkBack: **UNKNOWN** (checked through the accessibility tree) | M0 (done); the column step in M2 |
| P8 | System Back gesture versus a pen stroke that starts at the screen edge, with gesture navigation on `pdf-phone`. Check whether gesture exclusion areas help (ESTIMATE: a standard Android mechanism with a size limit; not in the memos) | **KEPT** (spike `spike/platform` at `a56c209e`, `spike-platform.md` Part M0, M0-P3): the Back gesture takes an inward stroke (finger or stylus) that starts within about 30 dp of a side edge; a vertical stroke along the edge is not taken. Gesture exclusion fixes it, but Android honours **only 200 dp of height per edge**, and an oversized request **silently loses its top part**. The scrubber's 48 × 64 dp area works. Injected input on Android 17 only; Android 10, a real stylus and three-button navigation: not tested. The rule: 07 | M0 (done) |
| P11 | **FreeText with an embedded bundled font** (the typed-signature font, F-55): create it through the Java API, save, and check with `pdffonts` that the font is embedded, plus `pdftotext` and a Poppler render | **KEPT with a changed design** [SE §A3.6]: our own appearance with `addFont`, `setAppearance` and `subsetFonts()`, never `update()` (which ignores bundled fonts); fonts renamed so no app path enters the file; missing letters found first (glyph 0), Open Sans fallback for Latin and Cyrillic; no CJK font in the first release; never the system `.ttc` fonts. `pdffonts` embedded and subset, `pdftotext` finds the name, 0 pixels outside, `qpdf` clean | A3 (done) |
| P14 | Caveat and Homemade Apple, the design's other two signature styles: glyph coverage (Latin Extended, Cyrillic) and embedding, as in P11; Homemade Apple's Apache-2.0 licence against the AGPL (OD-20) | **KEPT for Caveat**: every check passes, with Latin Extended and Cyrillic. **Homemade Apple** passes the technical checks but **lacks č ć đ Č Ć Đ and all Cyrillic**, so it is offered only for names it can write whole (F-55). Its licence: compatible in builder-1's opinion, UNKNOWN until OD-20 (M0, spike `spike/engine` at `4d381ee3`, part M0-E3) | M0 (done) |
| P12 | Shapes (square, circle, line, polygon) and stamps with appearance, for F-47 and F-49 | Not run | later (before v1) |
| P13 | **Honor Magic V5 on-device checks** (the operator's phone, over USB debugging, with the operator's help): `adb shell wm size` and `wm density`; what MagicOS reports for the fold (`FoldingFeature` state, orientation, bounds, posture); book posture; split screen and multi-window; P1 continuity on real hardware | Not run. Do not assume Pixel behaviour: one app is reported to stay in the phone layout after unfolding on this model [P §3] | when the operator can help; before the first public release |
| P9 | Jetpack Ink's minimum Android version (read the AAR manifest) | Not run | later (small) |
| M9, M10 | JavaScript never run; engine in a separate process | **KEPT (both)** in M0 (spike `spike/engine` at `4d381ee3`, parts M0-E1 and M0-E2): see §4 | M0 (done) |
| P6 | Stylus latency, palm rejection, pressure | **Needs a real stylus device** (OD-21); the emulator subset is in F-84 | not until hardware |

**Test-setup facts from B1** [SP meaning]:
- Fold tests can be scripted headless with `adb shell cmd device_state state <0|1|2>`, but the
  emulator **sleeps when closed**, so wake it after each change.
- `pdf-flip` has no cover screen.
- Real split screen is not drivable from the command line here; a resized free-form window is a
  usable stand-in.
- On Android 10, use `adb root` plus `kill -9` (`run-as ... kill` does not work there).
- **On Android 10, `InputStream.readNBytes(byte[], int, int)` does not exist** (it is available on Android only from API 33):
  P3e's first Android 10 run failed with `NoSuchMethodError`. This applies to product code too:
  compare and copy streams with a read loop (spike `spike/platform` at `a56c209e`, `spike-platform.md` Part M0).

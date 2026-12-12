# Foldmark: the MVP build plan

**Status:** round 2 (2026-11-13, work order `tk-c9bbc439708b`), reshaped after the build
challenge (`ch-092993ab-2267-46fe-bddd-a7caf2d4ba25`, verdict RESHAPE, adopted by the lead), with
the lead's comments on round 1. Status lines updated in cycle 6 (`tk-ae0990d9faee`): design round
3 confirmed, the M0 engine results, WO-1 dispatched. Every part
below stands on its own, so a milestone, a lane or a work order can change without rewriting the
rest. The spec is the source of truth: [../spec/README.md](../spec/README.md).

## In plain words

- **What we build first.** The first release (the MVP) of **Foldmark**, the free, offline PDF
  reader and editor. It has 30 features: read, search, mark up, fill and sign, save safely, share,
  and work well on foldable phones and with TalkBack.
- **First, settle the risky unknowns.** Milestone **M0** is six small experiments (spikes),
  already running. They answer the questions that could sink the plan: can saving really never
  lose the user's file (INV-1), can the PDF engine run in its own process, and can TalkBack read
  the page. Product code waits for the answer it depends on: **WO-1 may start once check M10 is
  KEPT** (the lead's decision), and **WO-2, the save work, only once P3e is KEPT**.
- **Then one thin slice through everything.** **M1** is a walking skeleton that does the whole
  journey once:
  - open a file (from the picker, or shared from another app);
  - see it drawn in tiles;
  - highlight something;
  - save it safely, with the "last save did not finish" recovery;
  - fold the phone;
  - survive Android closing the app.

  It sets the patterns every later part copies, so it gets the deepest review.
- **Then feature groups.** M2 to M7 add the rest, one group at a time. Each has a time budget, a
  go/no-go check, and leaves `main` in a state we could release.
- **Review by risk.** Saving, the engine and file access get a full review; pure screens get a
  shorter checklist review. There is one release review at the end.
- **A cut list is agreed now,** in case time runs short. The safe-save rule (INV-1) and basic
  accessibility (Level 1) are never cut.
- **Honest about what the emulators can't prove:** §9 lists, now, what the first release will
  ship without having checked on real hardware.
- **No money.** There is no paid CI and no GitHub Actions minutes. Every check runs on this
  computer with the team's tools.

## 1. The name and the IDs (FACT and lead default)

- **App name: Foldmark** (OD-31, DECIDED by the operator, 2026-11-13). Launcher label "Foldmark";
  Google Play title **"Foldmark: PDF reader & editor"**.
- **Application ID: `com.tworabbitssoftware.foldmark`: DECIDED** (OD-31; the operator confirmed it
  on 2026-11-14). **It may not change after the first Play upload**, because Play never lets it
  change afterwards.
- **Source repository:** it moves to the organisation account `TwoRabbitsSoftware/foldmark` before it goes public,
  which is before the first public test release (OD-18; the operator, 2026-11-14). The lead does the
  move; WO-14 builds the source link with `https://github.com/TwoRabbitsSoftware/foldmark` from the start (cycle 44).
- **Kotlin packages:** `com.tworabbitssoftware.foldmark.<module>`. Each module has its own
  `namespace`.
- **Naming:** milestones are **M0 to M8**. The engine checks of decision 0001 keep their names
  but are always written "check M9" and "check M10", so they are never read as milestones.

## 2. M0: spikes before any product code (dispatched)

These are **already dispatched** by the lead. Each runs on a spike branch, not on `main`.

| Spike | Owner and branch | What it proves | What its result unblocks | If it fails |
|---|---|---|---|---|
| **P3e** | builder-2, `spike/platform` | **The P3e rows (save, Save a copy, Restore)** of the INV-1 audit table, with the fake provider: Restore after a kill, a mismatch during Restore, a Save and a Save a copy while a save is pending (technical-approach §7, P3e) | **M1's save work order (WO-2)**, and every later milestone that saves | Kill signal 1 (§8): stop and decide with the operator |
| **check M10** | builder-1, `spike/engine` | MuPDF in its own process behind a bound service; kill the engine and reload at the same page | **M1's engine work order (WO-1)** | The lead decides whether to run MuPDF in the app process, as B1 did, accepting that a bad PDF can crash the app |
| **check M9** | builder-1, `spike/engine` | Scripts in a PDF never run | Opening untrusted files in M1 | Scripts are switched off in the engine's settings before M1 opens any file |
| **P14** | builder-1, `spike/engine` | Caveat and Homemade Apple: letters covered, embedding, Homemade Apple's Apache-2.0 licence (OD-20) | Offering those two signature styles in M5 | Cut-list item 1 (§7): only Dancing Script, which P11 proved |
| **P5** | builder-2, `spike/platform` | The page's text as TalkBack nodes (Level 1). **Result: KEPT for the tree**, with our own column step; real TalkBack UNKNOWN | How M2 builds the page surface; M7 | Level 1 is never cut: the lead escalates to the operator before M2 |
| **P8** | builder-2, `spike/platform` | A pen stroke from the screen edge against the system Back gesture; gesture exclusion areas. **Result: KEPT**, limited to 200 dp per edge (the 07 rule) | Where drawing may start in M4; the scrubber's exclusion in M2 | The user zooms out to draw at the very edge (07) |

**M0, engine side: done** (builder-1, `4d381ee3c9d8ee75f768c197282c67873b51701b` on
`spike/engine`, pushed; results in its `docs/spec/research/spike-engine.md`, parts M0-E1 to
M0-E4):
- **Check M10: KEPT.**
  - The bound service runs in `:engine`, with a file descriptor passed in.
  - A kill while open or while drawing reloads in 0.3 to 0.4 s to the same page and zoom, and
    the app never crashed.
  - Tiles come back through one `SharedMemory` buffer: 2.3 ms for a 512-pixel tile, against
    4.9 ms for a Bitmap through Binder.
  - The second process costs about 25 MB.
- **Check M9: KEPT.** Scripts are off by default, and `PDFDocument.enableJs()` is the only
  switch. **Built in WO-1** (not merely planned): the `enableJs` ban in `check.ps1`,
  `disableJs()` after every open, and a test with `js-form.pdf` showing its field unchanged.
- **P14:** Caveat KEPT. Homemade Apple passes the technical checks but **lacks č ć đ Č Ć Đ and
  all Cyrillic**, so the spec now offers a style only for names it can write whole (F-55).
**M0, platform side: done** (builder-2, `a56c209e8491a711d6da68ce45a89f7ec17f856b` on
`spike/platform`, pushed; results in its `docs/spec/research/spike-platform.md`, Part M0):
- **P3e: KEPT.** All runnable rows, R0 to R8, pass on Android 17 and Android 10 (87 checks each),
  plus real `kill -9` runs during the copy and during the Restore. **The kill signal did not
  trigger.** The list and settings rows stay UNTESTED until their code exists (M6).
- **P3b: KEPT** (`5fa7e1e91453e66b0a8fbef2b8c01f2b53b4a525` on `spike/platform`; 109 checks on
  Android 17 and 10). With no size and no time, the checksum fallback or D-07's "can't tell"
  form; a replaced file shows D-07 before anything is written, also before Finish saving and
  Restore. The one limit (same size and same time) is closed by the **checksum hardening** in
  technical-approach §5 step 3.4 (the lead's decision, cycle 10). No CUT fallback is needed.
- **P5: KEPT for the accessibility tree** ("Page N of M", one node per paragraph, a scanned page
  says "scanned image, no text"), with **our own column step** for pages whose file lists text
  line by line across two columns. Real TalkBack: UNKNOWN. The column step is built in **M2**.
- **P8: KEPT.** The Back gesture takes an inward stroke that starts within about 30 dp of the
  edge; gesture exclusion fixes it for at most 200 dp of height per edge. The annotate-mode rule
  is in 07 (built in **M4**); the scrubber's 48 × 64 dp exclusion works as specified.
- **M0's go line is met.** WO-2 now waits only for WO-1's merge.

**Check M10 runs first.** If it passes, M1 puts the engine in its own process **from its first
line of code**. The plan never runs MuPDF in the app process "for now" and moves it later: that
is the retrofit the challenge warned about.

**M1 starts when P3e and check M10 are in,** except WO-1, which needs only check M10 (below,
§11). P5, P8, P14 and check M9 may arrive during M1;
their results are needed by M2, M4, M5 and M1's first file open.

**Later spikes** (not in M0):

| Spike | Where | Blocks |
|---|---|---|
| P3b (changed elsewhere without size or time; recognising its own partial copy) | **Done: KEPT** (`5fa7e1e9`); WO-2 builds it, with the checksum hardening | Nothing |
| P10 (first page with and without the working copy) | M1 or M6 | Only when the working copy is made |
| P9 (Jetpack Ink's minimum Android version) | Start of M4 (small) | M4's stroke model |
| P13 (the operator's Honor Magic V5) | Two sessions (§10) | The first public release, not the build |
| P6 (stylus latency, palm rejection, pressure) | Only with a stylus device | Nothing; listed in §9 |
| P4, P12, P3c, P3d | v1 | Nothing in the MVP |

## 3. Milestones M1 to M8

**Budgets are agent time, in seat-hours** (ESTIMATE): the hours a builder seat spends on the
milestone's work orders, measured by the lead from each work order's dispatch and reply times on
the bus. Review time is not in the budget; it is counted by the reviewer. As a cross-check, the
lead also counts **turns** (one inbound work order handled = one turn) and the **share of the
team's weekly Claude allowance** used, which the reviewer's reading showed at 16% when this plan
was written. The lead recalibrates the budgets after M1. Every milestone ends with:
- **a go/no-go**, which the lead decides from the reviewer's verdict and the budget used;
- **a releasable state on `main`:**
  - the gates in §6 are green;
  - every INV-1 test passes;
  - nothing half-finished is visible to the user (unfinished screens stay behind a build flag
    that is off);
  - the app still does everything earlier milestones delivered.

| # | Milestone | Owner | Budget (seat-hours, ESTIMATE) | What is in it | Go/no-go | Review |
|---|---|---|---|---|---|---|
| **M0** | **Spikes** (§2) | both | 24 (12 each), already running | P3e, check M10, check M9, P14, P5, P8 | Go for WO-1 when check M10 is KEPT (the lead's decision; done). Go for WO-2 only when P3e is KEPT (**met**: P3e KEPT, `a56c209e`). No-go if P3e shows INV-1 can't be met (kill signal 1; it did not trigger) | Full read of each spike result |
| **M1** | **Walking-skeleton slice** | both | 40 (builder-1 22, builder-2 18) | The project and module layout (§4); open from the picker and from share (copy on arrival); the engine in its own process; tiles; one highlight; Save under INV-1, with D-17 (all forms), S1, D-07, D-02, D-05 and Save a copy; the edit journal; fold continuity; restore after process death. Work orders WO-1 to WO-3 (§11) | The end-to-end test passes on `pdf-phone`, `pdf-phone-api29` and `pdf-fold`: open, highlight, Save, kill during the copy, D-17, Finish saving, `qpdf --check` clean. Fold continuity holds over 20 folds. Process death restores the place and the highlight | **Deep review** (full, plus a second, independent **same-vendor** read with a fresh context) |
| **M2** | **Reading and navigation** | builder-1 | 20 | Continuous view; zoom; page indicator; scrubber (Back-gesture exclusion, a slider for TalkBack); Go to page; jump-back; contents; links (D-06); passwords (D-01); damaged files (D-04); window classes, the compact-height rule, 220/280 dp; the memory budgets; page text for TalkBack (from P5), **with the column step** for pages whose file lists text line by line across columns (P5; known limit in 08) | The F-10 to F-16, F-04, F-05 and F-81 acceptance lines pass; memory with the 330 MB file stays within the budgets | Full for the engine parts (passwords, damaged files, memory); checklist for the screens |
| **M3** | **Search and select** | builder-2 (S-04 and SH-07, WO-16); builder-1 (the search and text calls and the viewer's page overlay, WO-15) | 10 (builder-1 2, builder-2 8) | S-04 search with count, next and previous, recent searches; SH-07 select and copy text. Work orders WO-15 and WO-16 (§15) | The F-30 and F-31 acceptance lines pass | Full for WO-15 (engine risk); checklist for the screens |
| **M4** | **Annotate** | builder-1 (the annotation core and annotate mode, WO-17 and WO-18); builder-2 (tool options and the stylus setting, WO-19; ink, eraser and the stylus, WO-20, **a third lane, if a third builder is added**) | 26 (builder-1 15, builder-2 11) | S-03, SH-02, SH-06: the markup tools, pen, highlighter pen, eraser, select and edit, tool options with the colour names, undo and redo, the stylus rules and offer (P9 first); **the Back-gesture exclusion band while drawing** (07, from P8). **Depends on designer question C2**: the tool row below 400 dp uses the default, two rows of four, inside one composable, so the designer's answer changes one file. Work orders WO-17 to WO-20 (§15), in four modules that never edit the same files | The F-40, F-41, F-43, F-44, F-45 and F-84 acceptance lines pass; saved files pass `check-pdf.ps1` | Checklist for the screens; full for anything that writes to the PDF |
| **M5** | **Forms and signing** | builder-1 (forms, WO-21; the signature appearance, WO-22), builder-2 (the signing pad S-07 and saved signatures, WO-23) | 24 (12 each) | Fill interactive forms (SH-10, the form bar, the XFA notice); drawn and typed signatures with our own appearance; D-16; saved signatures in app-private storage, excluded from backups. Work orders WO-21 to WO-23 (§15) | The F-50, F-51 and F-55 acceptance lines pass; `pdffonts` shows the fonts embedded and subset, with no app paths | Full (it writes to the PDF) |
| **M6** | **Home and settings** | builder-2; it can run alongside M2 to M4 | 22 (WO-10 to WO-14, 20; WO-26, the UI font Inter, 2) | S-01 Home with recent files and every marker, "Unfinished work", SH-11; D-03 recovery from Home; the 30-day warning; automatic save; Share (SH-05) with the pending-save rule; S-06 settings with Delete all drafts and Clear recent files under INV-1; colour themes; S-09 help, about, licences, "Made by TwoRabbitsSoftware", the uninstall warning | The F-03, F-16, F-70 (automatic save), F-72, F-73, F-80 and F-87 acceptance lines pass, plus every INV-1 audit row it touches | Full for files, deleting and clearing (the INV-1 rows); checklist for settings and help |
| **M7** | **Accessibility hardening** | both (each in their own modules: WO-24 builder-1, WO-25 builder-2) | 16 (8 each) | The F-86 checks across the whole app: the Accessibility Test Framework checks in the instrumented tests (the Accessibility Scanner app on the operator's phone, §10), TalkBack-only flows 1 to 4, 7, 9 and 10, 200% text, Switch Access and keyboard, Remove animations, greyscale. Work orders WO-24 and WO-25 (§15) | Every F-86 check passes, or it is a cut-list item 3 polish point beyond Level 1 | Checklist, run by the reviewer on every screen |
| **M8** | **Release review** | reviewer, lead | 8 (reviewer) | One release-readiness review (the `review-release-readiness` skill) of the release candidate; the operator's phone, session 2 (§10); the "unverified at release" list (§9) checked against what P13 covered; **the store listing's five claims (OD-33, cycle 56) checked against the release candidate**, with the download size measured, Android 10's share re-checked (OD-06), and **the release candidate's own permissions dumped** (`aapt2 dump permissions` on the release APK, or `bundletool dump manifest` on the bundle: no `INTERNET`, no `ACCESS_NETWORK_STATE`; `check.ps1` checks only the debug and phoneTest builds; cycle 56 round 2) | GO or HOLD from the release review | The one release review |
| **M9** | **Other file types, read only (when possible)** | a free builder; likely builder-3, after its tooling and WO-20 (cycle 53) | 18 (WO-27 9, WO-28 6, WO-29 3) | F-98: open EPUB, FB2, MOBI, text, Markdown, HTML, Office (approximate layout), XPS, comic archives, images and SVG, read only; the flowing layout with a text size; the place kept across a re-layout. **Never blocks the MVP** (the operator, 2026-11-19). Work orders WO-27 to WO-29 (§16) | F-98's acceptance lines pass; every format in its table opens from a sample, or is off the table | Full for WO-27 (engine risk) and WO-28 (file access); checklist for WO-29 |

**Total budget:** about 158 builder seat-hours for M1 to M7, **about 182 with M0's 24** (WO-26 added 2 in
cycle 51), plus M8's 8 reviewer seat-hours (ESTIMATE). **M9, "when possible", adds about 18** (cycles 53 and 54), outside
the MVP's total. (Cycle 52: this line used to call the 182 "M1 to M7" and
then add M0 again; §3's rows add up to 158 for M1 to M7.)

**How M1 re-cuts the round-1 layers.** Round 1 cut the work by layer (B0 to B10). M1 now takes a
thin, working piece of each, and the groups thicken them:

| Round-1 layer | M1's thin piece | Thickened in |
|---|---|---|
| B0 project and modules | The whole module layout, the gate scripts | Every group |
| B1 engine process and session | The engine in its own process, one thread, restart and reload, the per-window session | M2 (passwords, damaged files, memory) |
| B2 safe save core | The whole INV-1 core with P3b | M6 (the rows for lists, drafts and automatic save) |
| B3 file access and Home | Picker, share with copy on arrival, the working copy | M6 (recent files, Home) |
| B4 viewer and continuity | Tiles, fit width, fold continuity, process-death restore | M2 (zoom, navigation, window classes) |
| B5 saving in the app | Save button, status line, D-17, S1, D-07, D-02, D-05, Save a copy | M6 (D-03, Share, the 30-day warning) |
| B7 annotate | One highlight | M4 (every tool) |

**Accessibility is not left to M7.** Every work order's definition of done (§5) asks for spoken
names, focus order and 48 dp targets on the screens it touches. M7 is the audit across the whole
app.

**Design round 3: answered and confirmed** (`tk-c9d1787690cf`). The designer answered every
round-3 question, and the reviewer **confirmed** all ten answers in the frames. They are written
into the spec in cycle 6 (`tk-ae0990d9faee`). Each lives in one place in the code. The round-4
questions are open and non-blocking (design-handoff §7).

| Item | The designer's answer (round 3) | Same as our default? | Group it touches |
|---|---|---|---|
| C2 | Below 400 dp, two rows of four tools, bar 166 dp high, same order | Yes | M4 |
| C3 | Rail labels only when the window is at least 640 dp tall **and** text is at 130% or less; otherwise an icon-only rail, 72 dp wide, with no scrolling; under 480 dp tall the compact-height rule applies (cycle 66: 480 dp is the window's height; the tool column scrolls only when the system bars leave too little room) | **No** (our default hid labels at large text and scrolled the rail); confirmed | M4 (the tool rail) |
| C4 | The page pill is tappable and opens Go to page | Yes | M2 |
| R3-3 | The dark `outline` is now #7E8592, so the "use `text` on `soft`" fallback goes away | Replaces our fallback | M1 (the theme), M7 (the contrast check) |
| T1 | The W3C token file now carries every token | Replaces our default (generate from `tokens.json`) | M1 (the theme) |
| T2 | Overline 0.06em uppercase; buttons 15 / 600; small buttons 14 / 600 | Yes, plus the small-button size | M1 (the theme) |
| T4 | Decelerate in (0, 0, 0, 1), accelerate out (0.3, 0, 1, 1), standard (0.2, 0, 0, 1) within the screen | Close (exact curves now) | M1 (the theme), M7 (Remove animations) |
| I1 | Icon strokes 1.8 at 20 dp and up, 2.2 below | Yes | M1 (the theme) |
| F1 | Signature fonts at weight 400 on screen and in the PDF | Yes (the spec already says one weight, F-55) | M5 |
| R3-1 | In "Restore failed", the filled button is **Save a copy…**, not Try again | **No**; **decided**: Save a copy… is the default | M1 (WO-2) |

### Every MVP feature has a milestone

| Feature | Milestone(s) |
|---|---|
| F-01 Open a file from inside the app | M1 |
| F-02 Open from another app or the file manager | M1 |
| F-03 Recent files | M6 |
| F-04 Password-protected PDFs | M2 |
| F-05 Damaged files | M2 |
| F-10 Continuous page view | M1, M2 |
| F-11 Zoom | M2 |
| F-12 Page navigation | M2 |
| F-14 Contents (outline) | M2 |
| F-15 Links | M2 |
| F-16 Remember reading position | M1, M6 |
| F-30 Search in document | M3 |
| F-31 Select and copy text | M3 |
| F-40 Highlight, underline, strike-out, squiggly | M1, M4 |
| F-41 Freehand ink and eraser | M4 |
| F-43 Select, move, change and delete annotations | M4 |
| F-44 Tool options | M4 |
| F-45 Undo and redo | M4 |
| F-50 Fill interactive forms | M5 |
| F-51 Drawn signature | M5 |
| F-55 Typed signature | M5 |
| F-70 Save | M1, M6 |
| F-71 Save a copy | M1 |
| F-72 Change protection and recovery | M1, M6 |
| F-73 Share | M6 |
| F-80 Settings | M6 |
| F-81 Adaptive layout and continuity | M1, M2, M7 |
| F-84 Stylus | M4 |
| F-86 Accessibility, Level 1 | M1 to M6 (per work order), M7 |
| F-87 Help, about, licences and source code | M6 |
| F-99 Keep the screen on while reading | M8 (a follow-up before the closed test, builder-1; cycle keep-screen-on) |

## 4. Two builder lanes and the module layout

**The split:**
- **builder-1** owns everything that talks to the PDF engine or draws pages;
- **builder-2** owns everything that touches files, storage, saving and the app around the
  document.

The two lanes meet in two small shared modules (`core/model` and `engine/api`), which change
only by agreement.

| Path | Module | What lives there | Lane |
|---|---|---|---|
| `app/` | `:app` | The one Activity, navigation, dependency wiring, the manifest, app-level strings | builder-2 |
| `core/model/` | `:core:model` | Plain Kotlin types shared by both lanes: document ID, place, page size, annotation model, save state, journal entry format | **shared** (public API) |
| `core/session/` | `:core:session` | The process-level document session (one per window), the place, the edit journal, engine-restart handling | builder-1 |
| `engine/api/` | `:engine:api` | The engine interface (open, render tile, text, search, annotations, forms, write the new version); no MuPDF types | **shared** (public API) |
| `engine/mupdf/` | `:engine:mupdf` | The MuPDF implementation, the bound service in the `:engine` process, the single MuPDF thread, the native cache budget, the typed-signature appearance (A3) | builder-1 |
| `data/files/` | `:data:files` | The system pickers, grants, copy on arrival, the working copy | builder-2 |
| `data/save/` | `:data:save` | Safe save, journal, backup, recovery, INV-1, the changed-elsewhere check | builder-2 |
| `data/store/` | `:data:store` | Recent files, positions, settings, saved signatures | builder-2 |
| `feature/home/` | `:feature:home` | S-01, SH-11 | builder-2 |
| `feature/viewer/` | `:feature:viewer` | S-02, the page surface, SH-01, SH-04, SH-09, D-01, D-04, D-06 | builder-1 |
| `feature/search/` | `:feature:search` | S-04, SH-07 | **builder-2** (from M3, mvp-plan cycle 2; it draws on the pages only through the viewer's page overlay, WO-15) |
| `feature/annotate/` | `:feature:annotate` | S-03, SH-06, the tool row (C2) and rail (C3), the markup tools, the journal replay | builder-1 |
| `feature/tooloptions/` | `:feature:tooloptions` (new in WO-19) | SH-02 tool options | builder-2 |
| `feature/ink/` | `:feature:ink` (new in WO-20) | Pen, highlighter pen and eraser input, the stylus rules and offer, the Back-gesture band while drawing | builder-2, **or a third builder** if one is added (WO-20) |
| `feature/forms/` | `:feature:forms` | SH-10, the form bar | builder-1 |
| `feature/sign/` | `:feature:sign` | S-07, SH-08, D-16 | builder-2 |
| `feature/recovery/` | `:feature:recovery` | The save status line, the Save button, D-02, D-03, D-05, D-07, D-11, D-17, the 30-day warning, SH-05 Share | builder-2 |
| `feature/settings/` | `:feature:settings` | S-06, S-09 | builder-2 |
| `ui/design/` | `:ui:design` | The theme from `tokens.json`, the colour themes, shared components, accessibility helpers | builder-2 |
| `testing/` | `:testing:fixtures`, `:testing:fakeprovider` | Test PDFs (from `spikes/testdata/`), the fake document provider (from B1 and P3e), and the stand-in engine with a working `writeNewVersion` for WO-2's instrumented tests (builder-2, cycle 13 round 2) | both |
| `scripts/` | - | `scripts/quality/check.ps1`, `scripts/pdf-checks/check-pdf.ps1` | shared (lead approves changes) |

**How the lanes avoid each other's files:**
- each feature module owns its own strings and resources;
- the viewer hosts the save status line, the share sheet **and the Document menu's rows** through
  slots: `feature/recovery` fills the first two, and each menu row is a **contribution** (id, label,
  spoken name, enabled-with-reason, action) provided by its owner's module and **assembled in
  `:app`**; `feature/viewer` only renders the rows in a fixed order and hides rows nobody
  contributed (the lead's decision, MIN-A);
- `engine/api` grows in small agreed steps: the lane that needs a call writes it under a shared
  lease, and the owner of `engine/mupdf` implements it.

**From M3 on (mvp-plan cycle 2, `tk-b496009de7c3`): two balanced lanes, and room for a third.**
- **Why:** the remaining work sat almost all in builder-1's lane. The limits are the one shared
  emulator, the computer's memory and the weekly usage budget, so a third builder would mostly wait
  in the emulator queue. The lanes are rebalanced first, and **M4 has one work order that can move
  to a third builder later** (WO-20) without touching anyone else's files.
- **builder-1** keeps the engine, the session, the viewer, annotate mode and forms: WO-8 and WO-9's
  remainder, then WO-15, WO-17, WO-18, WO-22, WO-21 and WO-24 (§15).
- **builder-2** takes search and select, and the M4 parts that sit in their own modules: WO-14, then
  WO-26 (the UI font), WO-16, WO-19, WO-20, WO-23 and WO-25 (§15).
- **Other modules draw on the pages only through the viewer's page overlay** (WO-15): a
  contribution (what to draw in page coordinates, and what a tap or long-press on it does),
  assembled in `:app`, like the Document menu's rows. So `feature/search` and `feature/ink` never
  edit `feature/viewer`.
- **The proposed registry change** (the lead applies it to `.agenttalk/domains.json`, and the live
  hash above then changes): `page` keeps `feature/viewer/**`, `feature/annotate/**` and
  `feature/forms/**`, and drops `feature/search/**`; `shell` adds `feature/search/**`,
  `feature/tooloptions/**` and `feature/ink/**`. **If a third builder is added,** a new domain `ink`
  owns `feature/ink/**` for that seat, and `shell` drops it. The JSON block above stays the record of
  the registry as it is live today.

### Domain registry proposal (for `.agenttalk/domains.json`)

```json
{
  "schema_version": 1,
  "domains": {
    "engine": {
      "title": "PDF engine, engine process and document session",
      "owners": {"agents": ["builder-1"]},
      "reviewers": {"agents": ["reviewer"]},
      "owned_globs": ["engine/mupdf/**", "core/session/**"]
    },
    "page": {
      "title": "Viewer, page surface, search, annotate and forms",
      "owners": {"agents": ["builder-1"]},
      "reviewers": {"agents": ["reviewer"]},
      "owned_globs": ["feature/viewer/**", "feature/search/**", "feature/annotate/**", "feature/forms/**"]
    },
    "files-save": {
      "title": "File access, safe save with INV-1, recovery and its screens",
      "owners": {"agents": ["builder-2"]},
      "reviewers": {"agents": ["reviewer"]},
      "owned_globs": ["data/files/**", "data/save/**", "feature/recovery/**"]
    },
    "shell": {
      "title": "App shell, home, settings, help, signing pad, storage and design system",
      "owners": {"agents": ["builder-2"]},
      "reviewers": {"agents": ["reviewer"]},
      "owned_globs": ["app/src/**", "data/store/**", "feature/home/**", "feature/settings/**", "feature/sign/**", "ui/design/**"]
    },
    "test-fixtures": {
      "title": "Shared test PDFs and the fake document provider",
      "owners": {"agents": ["builder-1", "builder-2"]},
      "reviewers": {"agents": ["reviewer"]},
      "owned_globs": ["testing/**"]
    },
    "spec-plan": {
      "title": "Specification, build plan and decisions",
      "owners": {"agents": ["architect"]},
      "reviewers": {"agents": ["reviewer"]},
      "owned_globs": ["docs/spec/**", "docs/plan/**", "docs/decisions/**"]
    }
  },
  "shared_paths": [
    {"glob": "settings.gradle.kts", "category": "package-metadata", "requires": "shared-lease-or-lead-approval"},
    {"glob": "build.gradle.kts", "category": "package-metadata", "requires": "shared-lease-or-lead-approval"},
    {"glob": "gradle/libs.versions.toml", "category": "package-metadata", "requires": "lead-approval"},
    {"glob": "gradle.properties", "category": "package-metadata", "requires": "shared-lease-or-lead-approval"},
    {"glob": "gradle/wrapper/**", "category": "package-metadata", "requires": "lead-approval"},
    {"glob": "gradlew", "category": "package-metadata", "requires": "lead-approval"},
    {"glob": "gradlew.bat", "category": "package-metadata", "requires": "lead-approval"},
    {"glob": "gradle/verification-metadata.xml", "category": "lock", "requires": "lead-approval"},
    {"glob": "app/build.gradle.kts", "category": "release-version", "requires": "lead-approval"},
    {"glob": "app/src/main/AndroidManifest.xml", "category": "package-metadata", "requires": "lead-approval"},
    {"glob": "app/src/main/assets/licenses/**", "category": "package-metadata", "requires": "lead-approval"},
    {"glob": "core/model/**", "category": "public-api", "requires": "shared-lease-or-lead-approval"},
    {"glob": "engine/api/**", "category": "public-api", "requires": "shared-lease-or-lead-approval"},
    {"glob": "data/store/schemas/**", "category": "schema", "requires": "shared-lease"},
    {"glob": "data/store/src/main/kotlin/**/migration/**", "category": "migration", "requires": "lead-approval"},
    {"glob": "scripts/**", "category": "ci-config", "requires": "lead-approval"}
  ]
}
```

**Notes on the registry:**
- **`libs.versions.toml` needs the lead's approval,** because every new library needs a licence
  check against the AGPL (OD-20). No Google Play Services, Firebase, Crashlytics or ML Kit.
- **`app/build.gradle.kts` is `release-version`,** because it holds the application ID and the
  version code.
- **The manifest needs the lead's approval,** because it holds the permissions (no `INTERNET`,
  no storage permissions, OD-07).
- **The registry is live** (the lead, 2026-11-13): this JSON, unchanged, is
  `.agenttalk/domains.json`. `domain validate` reports it valid, with 6 domains and 16 shared
  paths (hash `62716922…`).
- **The manifest:** `check-path` reports it as owned by `shell` **and** as a lead-approval
  shared path, which is what we want.
- **Unowned paths, which the lead routes:** the root files (`README.md`, `LICENSE`,
  `.gitignore`), and the shared-only paths `core/model/**` and `engine/api/**`. The other
  shared-only paths (`scripts/**` and the root Gradle files) also have no owner, by the same
  rule. No change proposed: these are the lanes' meeting points, and lead routing is what they
  need.

## 5. Definition of done for a build task

Each work order names its profile, its risk and its **review tier** at assignment, with the pinned
policy text, for example `done-profile: feature, risk: high, review: full, policy:
definition-of-done@1 tree <id>`. The lead fills in the tree ID; the builder checks it (the
`definition-of-done` skill, PINNING).

**Risk:**
- **high** for M1, and for any work order that touches `engine/**`, `core/session/**`,
  `data/files/**` or `data/save/**`, or any INV-1 audit row. These get the reviewer's full
  review **and a second, independent read from a seat with a fresh context, labelled
  same-vendor**. The team is Claude-only, so no reader from another vendor is available or
  promised;
- **normal** otherwise.

**The done record** goes in the reply as the `production-handoff` evidence profile, with these
five lines:
1. scope and outcome;
2. the artifact: branch and full commit ID;
3. the checks, each with its command and result;
4. limits and open items, each with an owner;
5. the next owner: `next-owner: reviewer - <tier> read of <commit>`.

**Every build task must show:**

| Check | What counts |
|---|---|
| The acceptance criteria | Each spec acceptance line the task covers is listed with the test that proves it, or "not covered" and why |
| Unit tests | `.\gradlew.bat check` passes. Each behaviour has a test, **including the failure paths and anything that must survive an interruption** (a kill, a fold, a process death) |
| Instrumented tests on an emulator | **The builder runs the WHOLE instrumented suite on ONE emulator, `pdf-phone`**, and **only the work order's own test classes on the others**: `pdf-phone-api29` (Android 10) always, `pdf-fold` for fold and window work, `pdf-flip` for compact height and the flip window. **The kill scenarios run on `pdf-phone`.** **The reviewer runs the whole suite on `pdf-phone-api29` for every tier**, and on `pdf-phone` too for full and deep reviews; **for any order that touches saving, the session or the engine** (`data/save/**`, `data/files/**`, `core/session/**`, `engine/**`), **the reviewer also runs the kill scenarios on `pdf-phone-api29` as root** (Android 10, `adb root`). So the second phone's full run and Android 10's kills are each done once, by the reviewer (mvp-plan cycle 2; round 2, the reviewer's MIN-1 in rq-7aa1f592c454). **One emulator at a time for the whole team** (the seat rules) |
| The PDF file checks | Every task that writes a PDF runs `scripts\pdf-checks\check-pdf.ps1` on its output files and keeps them as evidence. The checks are `qpdf --check` (clean), `pdfinfo`, `pdftotext` (the text is there), `pdffonts` (fonts embedded and subset, with no app paths) and a `pdftoppm` render (the mark is visible, and nothing changed outside it). Poppler also reads text and fonts that exist only in an annotation's appearance, so `pdftotext` finding a word cannot tell page content from an annotation; to check page content alone, compare with a copy whose `/Annots` are removed |
| TalkBack and touch | Every new control has a spoken name and a state; focus order follows reading order; touch targets are at least 48 dp. Shown by a Compose semantics test and the **Accessibility Test Framework checks inside the instrumented tests**, per screen touched. The emulators have no Play Store, so the Accessibility Scanner app is used only in the operator's phone sessions (§10) |
| No new warnings | No new Android Lint warnings, and no new dependency without the lead's approval |
| The INV-1 rows | Any task that touches saving, deleting or clearing lists the INV-1 audit rows (technical-approach §5) it implements, each with its test |
| Clean handoff | `git status --porcelain` is empty; the full 40-character commit ID |
| A real touch | **Each control the user taps has at least one instrumented test that taps it with a real touch**: a coordinate input event or a real gesture at the control's place on the screen, with the system bars and the navigation bar in place, **not only a semantic click** (cycle 36, from the architect's M1 LOW-2 in rq-7e134b3f4020). A semantic click reaches a node even when the bars cover it: M1's Save button lay under the status and title bars, and no semantic test saw it (lesson `process/test.real-touch-e2e-finds-hidden-controls`). One AVD is enough per control |
| Review | By tier (§6) |

A check that could not run stays **open** in the record, with the reason. It is never "not
applicable" after the fact.

## 6. Review by risk, and quality gates without paid CI

**We spend no money.** There is no GitHub Actions use (no minutes) and no paid CI. The gates are
local commands on this computer, using the team's JDK, Android SDK, Gradle, emulators, qpdf and
Poppler.

**The builder, before reporting done:**
1. `.\gradlew.bat check`: unit tests and Android Lint.
2. `.\gradlew.bat assembleDebug`.
3. `scripts\quality\check.ps1`, made in M1 (WO-1). It runs 1 and 2, then:
   - only the `arm64-v8a` and `x86_64` libraries are inside the debug APK;
   - the native libraries are 16 KB aligned: `zipalign -c -P 16 -v 4` from
     `%ANDROID_HOME%\build-tools\37.0.0\` (installed);
   - the manifest has no `INTERNET` and no storage permission;
   - Gradle's dependency verification passes;
   - **no source file calls `enableJs`** (check M9).

   **Android Lint runs against a committed baseline** (`lint-baseline.xml` per module, made in
   WO-1), so "no new warnings" means Lint passes against it.
   **The tools:** the scripts find qpdf and Poppler (`pdfinfo`, `pdftotext`, `pdffonts`,
   `pdftoppm`) by looking, **in this order** (the lead's decision):
   1. on `PATH`;
   2. in the folder named by **`FOLDMARK_TOOLS_DIR`**: its `qpdf\bin` and
      `poppler\Library\bin` (the lead adds this variable to `start-team.ps1`);
   3. in the team layout, `<clone>\..\..\tools` (the same two subfolders).

   If none has the tool, the script stops with a clear message naming the missing tool, never a
   silent pass.
4. **Instrumented tests:** the **whole suite on `pdf-phone` only**, the work order's **own test
   classes on `pdf-phone-api29`** (and on `pdf-fold` or `pdf-flip` when the order names them), and
   the **kill scenarios on `pdf-phone`** (mvp-plan cycle 2; §5). When a test writes files that must
   be kept as evidence, use `adb install -r -t` and `adb shell am instrument -w`, because
   `connectedDebugAndroidTest` uninstalls the app and deletes its files.
5. `scripts\pdf-checks\check-pdf.ps1 <files>` for tasks that write PDFs.
6. `git status --porcelain` is empty; the reply gives the full commit ID.

**The reviewer, by tier:**

| Tier | Used for | What the reviewer does |
|---|---|---|
| **Deep** | M1 | Everything in "full", plus reading every module's structure as the pattern later work copies (naming, error handling, threading, tests); plus a second, independent **same-vendor** read from a seat with a fresh context |
| **Full** | Save, engine and file access: anything in `engine/**`, `core/session/**`, `data/files/**` or `data/save/**`, any INV-1 row, anything that writes to the PDF | Checks out the exact head into a clean folder, runs `check.ps1`, **runs the whole instrumented suite on both phones** (`pdf-phone` and `pdf-phone-api29`; the builder ran the whole suite on `pdf-phone` only, mvp-plan cycle 2), **and the kill scenarios on `pdf-phone-api29` as root** for an order that touches saving, the session or the engine (round 2), re-runs `check-pdf.ps1` on the evidence files, and reads the whole diff against the spec. For the risk-high groups (save and engine), a second, independent **same-vendor** read follows, from a seat with a fresh context |
| **Checklist** | Pure screens: layout, strings, settings, help | Runs `check.ps1` on the exact head, **runs the whole instrumented suite on `pdf-phone-api29`** (the builder ran it on `pdf-phone` only; mvp-plan cycle 2 round 2), then a fixed checklist: the acceptance lines are listed and tested; spoken names, focus order and 48 dp targets; screenshots in light, dark and at 200% text; plain-words strings that match the spec; no new dependency; the lane's own files only |
| **Release** | M8, once | The `review-release-readiness` review of the release candidate |

**If review becomes the critical path** (builders wait on reviews for more than a day, ESTIMATE),
the lead pauses new dispatches and moves more work to the checklist tier, except anything that
is full by the rule above.

## 7. The cut list (agreed in advance)

If the budget runs short, these go first, in this order:
1. **Drop Caveat and Homemade Apple**, Homemade Apple first: after P14 it serves only names it
   can write whole. Dropping Caveat as well leaves Dancing Script (P11 proved it), and then
   Cyrillic names fall back to the mixed Open Sans style (F-55).
2. **Defer typing your own value into a drop-down that allows it** (an editable form choice
   list). The listed choices still work.
3. **Defer accessibility polish beyond Level 1** (Level 2 is already later, F-97).

**Never cut INV-1** (never lose the only complete version) **or Level 1 accessibility** (F-86).

## 8. Kill signals (from the challenge)

Stop and decide with the operator, through the lead, if any of these happens:
1. **INV-1 can't be met with the proven design** (P3e, or M1's end-to-end test, shows a path
   that loses the only complete version, and no fix within the design).
2. **Two milestones in a row overrun their budget by more than 50%.**
3. **The weekly allowance runs out before `main` reaches a releasable state.**

Also, **if review becomes the critical path,** pause and tier the reviews (§6).

## 9. Unverified at release (known now)

Without the hardware, the first release will ship with these spec criteria **not verified**.
Writing them down now means nobody is surprised at the release gate. M8 checks which ones the
operator's phone sessions (§10) covered.

| Criterion | Why it can't be verified here | Covered if |
|---|---|---|
| Stylus palm rejection and pressure (F-84); ink latency (NFR-08) | Needs a real stylus device (P6) | The operator has a stylus for the Magic V5 (session 2) |
| Cover-screen survival (06, technical-approach §3) | `pdf-flip` has no cover screen, and the Magic V5 has no flip-style cover screen | Never in the MVP; stays unverified |
| Absolute speed: first page, scroll and zoom smoothness, search, save and fold times (NFR-01 to NFR-07, NFR-09 to NFR-12), the refresh rate while the page moves (NFR-14) and battery (NFR-24) | Emulators give comparisons only | Partly, in session 2 (first page, fold, a large save) |
| Real storage providers: Files, Downloads, Google Drive (NFR-31's "real providers UNKNOWN") | B1 and P3e use a fake provider | Session 1 |
| Book posture and real split screen (06) | The emulator's book posture was not tested (P4), and split screen used a resized window | Session 1 |
| The native-cache budget on a real phone (NFR-29, about 100 MB, ESTIMATE) | Measured on a 2 GB emulator | Session 2 |
| How files look in other apps, such as Adobe Acrobat Reader (NFR-33) | No other apps on the emulators beyond Chrome | Session 2 |
| Android 10 on a real phone | Only `pdf-phone-api29` | Never in the MVP; stays unverified |
| Running on real arm64 hardware | The emulators are x86_64 | **Informal smoke test only:** on 2026-11-13 the operator ran test APK 1 (`300ff1a9`, the R8 `phoneTest` build) on the Honor Magic V5 (arm64): "works fast and smooth". It opens and scrolls; **nothing was measured**. Measurements stay with session 2 |

**A release check, not an unverified criterion (cycle 32):** the first save-capable test or Play
build must already write the save journal with `format=2` and `end=1` (technical-approach §5
step 3.4; plan WO-2 step 8). Test APKs 1 and 2 have no Save.

## 10. Testing on the operator's phone (P13)

These checks need the operator's **Honor Magic V5**, over USB debugging, with the operator
present. Only the team's test PDFs are used, and nothing personal leaves the phone.

| Session | When to ask | What is checked |
|---|---|---|
| **1** | When **M1 and M2 are merged** (a build that opens, reads, folds and saves). The lead asks the operator about a week ahead (ESTIMATE) | `adb shell wm size` and `wm density`; what MagicOS reports for the fold (`FoldingFeature` state, orientation, bounds); the layouts on the inner and outer screens; continuity over 20 folds; the compact-height rule; book posture; split screen; **saving through real providers** (Files, Downloads, Google Drive): the save, the read-back and the changed-elsewhere check; the report that one app stays in the phone layout after unfolding [P §3] |
| **2** | In **M8**, on the release candidate | TalkBack on real hardware for flows 1 to 4, 7, 9 and 10; signatures and annotations as they look in other apps; first-page and fold times; memory with a large file; the stylus checks only if the operator has a stylus |

## 11. The first three work orders (M1), ready to dispatch

**When:** WO-1 **was dispatched at 00:50 on 2026-11-13** (`tk-a1246d02103b`), before P3e is in.
This is a lead decision: WO-1 depends only on check M10 (KEPT) and touches no saving. WO-2 waits
for P3e. **Order:**
1. **WO-1 first** (builder-1). It creates the project, every module and the first version of the
   two shared modules.
2. Then **WO-2 (builder-2) and WO-3 (builder-1) run in parallel**, in different lanes.
3. WO-3 adds the end-to-end test once WO-2 is merged. The lead then asks for M1's deep review of
   all three together.

**Where the lanes meet** (the only files both lanes need, each change under a shared lease or
the lead's approval):

| Shared module | Created in | Changed in | What changes |
|---|---|---|---|
| `engine/api` | WO-1 (open with `wasRepaired`, page size, render a tile, close) | WO-1's **interface commit** declares `writeNewVersion(pendingFile)` and `wordAt`; WO-3 implements them in `engine/mupdf` | The engine calls the other lane needs |
| `core/model` | WO-1 (document ID, place, page size) | WO-1's **interface commit** adds the save states, the edit-journal entry and the save-journal entry | The types both lanes read |

**The interface commit (the lead's decision).** At the end of WO-1, builder-1 adds **one separate
commit with types only**, no behaviour. The lead merges it with WO-1. It then stays **frozen**
until WO-2 and WO-3 are both merged: a change needs the lead's approval, and both builders are
told. Names and fields (Kotlin; builder-1 copies them):

```kotlin
// The declarations below match WO-1 at c81807f4 (build/m1a-skeleton/builder-1-v5, cycle 21); the
// comments carry the rules from technical-approach §4 and §5.
// engine/api
/** One open document in the engine process. Every call takes it. All handles are invalid after an
 *  engine death; each session reopens its own document and gets a new handle (technical-approach §4). */
@JvmInline value class DocumentHandle(val id: Long)
/** The result of open (WO-1 rounds 2 and 3). */
sealed interface OpenResult {
    /** wasRepaired has NO default: every producer must say it, and a missing value is an error,
     *  never "not repaired" (cycle 13, MIN-1). epoch: the engine connection the handle belongs to;
     *  it has no default either (cycle 14, NIT-1): a forgotten 0 would never match a real death. */
    data class Opened(val handle: DocumentHandle, val pageCount: Int, val wasRepaired: Boolean, val epoch: Long) : OpenResult
    data object NeedsPassword : OpenResult
    data object WrongPassword : OpenResult
    data class Failed(val reason: CannotOpenReason) : OpenResult  // D-04's reasons
}
enum class CannotOpenReason { NotAPdf, Damaged, Empty, NotFound, NoAccess, Unknown }
class CannotOpenException(val reason: CannotOpenReason, message: String, cause: Throwable? = null) : IOException(message, cause)
/** A new descriptor on every call, so after a swap it reads the current working copy (§4). */
fun interface FdProvider { @Throws(IOException::class) fun open(): ParcelFileDescriptor }
/** One tile: a page, a scale and a rectangle of at most 512 x 512 pixels (MAX_SIDE). */
data class TileRequest(val page: Int, val scale: Float, val left: Int, val top: Int, val width: Int, val height: Int)
sealed interface EngineEvent { data class Died(val epoch: Long) : EngineEvent }
class EngineDiedException(val epoch: Long = 0, cause: Throwable? = null) : IOException("The PDF engine process stopped", cause)
class NotImplementedYet(what: String) : UnsupportedOperationException("Not implemented yet: $what")
interface PdfEngine {
    val events: Flow<EngineEvent>  // Died(epoch) when the engine process stops
    suspend fun open(source: FdProvider, password: String?): OpenResult
    suspend fun pageSize(handle: DocumentHandle, page: Int): PageSize
    suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap
    suspend fun close(handle: DocumentHandle)
    // Each call has a deadline (§4: tile 10 s, open 30 s). A render is cancelled by cancelling the
    // calling coroutine; MuPDF's Cookie stays inside engine/mupdf and is not part of the API.
    /** Writes the complete new version straight to pendingFile, a path in the app's private files
     *  folder, from the engine process (§5 step 3.2): incremental when MuPDF allows it, a full rewrite
     *  when that is refused or the file was repaired (WO-3). It checks reopenedOk itself, with a
     *  second Document; the session never calls open() on the new file. Throws WriteFailedException
     *  on a failed write and EngineDiedException on a death. data/save is its only caller and runs
     *  the saves of each document one at a time (cycle 13 round 2, C and D). */
    suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult
    /** The word under a point on a page, for long-press selection (WO-3). */
    suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange?
    /** One highlight with its appearance, into the open document only (nothing on disk until writeNewVersion); the
     *  highlight tool and the journal replay use it. Approved by the lead (q-cfb80600ef4d, cycle 23); the default
     *  body keeps other engines (test stand-ins) compiling. */
    suspend fun addHighlight(handle: DocumentHandle, page: Int, quads: List<Quad>, colorArgb: Int): Unit =
        throw NotImplementedYet("addHighlight: this engine cannot add a highlight")
    fun shutdown()
}
/** incremental = the new version starts with the old file's bytes (so the prefix rule applies). */
data class WriteResult(val sizeBytes: Long, val sha256: String, val incremental: Boolean, val reopenedOk: Boolean)
data class TextRange(val page: Int, val text: String, val quads: List<Quad>)
/** A failed write (cycle 13 round 2, C); data/save maps the reason to Save failed's "Not saved: reason".
 *  An IOException, like the API's other failures (cycle 16 round 2, NIT-2). EngineDiedException is an
 *  IOException too, so data/save catches EngineDiedException first, then WriteFailedException, then any
 *  other IOException. */
class WriteFailedException(
    val reason: WriteFailure,
    message: String = "The new version could not be written: $reason",
    cause: Throwable? = null,
) : IOException(message, cause)
enum class WriteFailure { NoSpace, ReadOnly, Io, Unknown }

// core/session (WO-1 rounds 5 to 10; not frozen types, but WO-2 and WO-3 build on them). The rules first:
// edits: EditLedger            WO-1 stub (NotImplementedYet("... WO-3")), WO-3 builds it (cycle 16):
//                              unsavedCount: StateFlow<Int>; lastSeq; markSavedNotSwapped(upToSeq, record: OpenRecord)
//                              (data/save at Match, with the open-time record); discardUnsaved() (D-11, D-02,
//                              with or without a pending save: drops the entries after the latest of the base
//                              mark, the saved mark and the "saved but not swapped" mark, cycles 19 and 23; it
//                              waits for a running save; a seq is never used again); commitSwap(newWorkingCopy, baseUpToSeq, promoteSaved) (the new
//                              address, the base mark and, if promoted, the saved mark in one rename) and
//                              entriesAfter(seq) (moves no mark) (cycle 19); openRecord(): OpenRecord? (the record written with
//                              the last markSavedNotSwapped; null: the registry's record from when the working copy
//                              was made applies) (cycle 18); append(op) (the journal write that applyEdit uses),
//                              entriesAfterBase() (the reload's replay) and savedNotSwappedUpTo() (reads the Match
//                              mark) (cycle 21);
//                              the Restore reset (discardUpTo(seq), or the reset in discardUnsaved): once the
//                              restored original is confirmed intact as the old version, it drops every entry of
//                              that pending save up to its seq and resets both marks (cycle 17, WO-1 round 8);
//                              discardUpTo(seq, restoredRecord) also makes the restored original's record the
//                              open-time record (cycle 20); declared by WO-1 round 11 in core/session
//                              Two marks kept apart: "in the base up to seq X" (never replayed: a reload replays
//                              only the entries after it) and "saved up to seq Y" (not counted as unsaved)
// EditLedgers.forDocument(id)  the same id always gives the same ledger; start-up recovery uses it before any
//                              session exists (cycle 18)
// saveInProgress               set by data/save from the tap on Save until Saved or Failed; editing waits (cycle 16)
// read-only (cycle 25)         after a replay that fails at open, or with a missing working copy: applyEdit and
//                              writeNewVersion refuse with a typed error, and the note shows (the name is builder-1's)
// applyEdit(op, apply)         edits go through it: it first waits for awaitNoSave() (outside the reload lock), so
//                              a manual Save holds editing in one place (cycle 21 round 2); under the reload lock
//                              it re-checks saveInProgress and waits again if a manual Save started in between
//                              (cycle 22); then it waits while a swap or a reload holds the lock, then applies
//                              the edit to the live handle and journals it with edits.append(op) (cycle 19). Apply
//                              first, then journal: a failed apply isn't journaled. If append throws after a
//                              successful apply, the document is reopened from its journal while the reload lock
//                              is still held, so no write queued on that lock saves the unjournaled edit (cycle 24)
// swapBase(newSource, newWorkingCopy, baseUpToSeq)
//                              moves the base mark; promotes "saved but not swapped" to "saved" only when such a
//                              mark exists; the working-copy switch and the Later/S1 swap mark nothing saved;
//                              a call that raced it on the old handle is retried once on the new one (cycle 16).
//                              Order (cycle 19): second handle; replay the entries after baseUpToSeq (entriesAfter,
//                              no mark moved); commitSwap; switch. The commit and the switch are not cancellable.
//                              A failed replay moves nothing and keeps the old document showing (a failing reload
//                              hook still ends Failed).
//                              The success signal: write the saved mark (with the new address) when swapBase
//                              returns Opened; the "saved but not swapped" mark was already written at Match
//                              (cycle 16 round 2, NIT-1).
//                              The quiet base swap after a confirmed save (§4): a second handle, swapped
//                              only when it opens; same revision; no Opening; the old document kept on failure;
//                              sets wasRepaired from the new Opened; the new address, closing the old handle and
//                              the journal's saved mark happen together, only after the second handle opened;
//                              the mark "saved but not swapped" is written at Match, before the save journal goes,
//                              with the new open-time record; the swap's rename turns it into "saved" (cycle 15)
// reloadHook: ReloadHook       onReloaded(handle, entries: List<EditJournalEntry>), called after engine.open and
//                              before Open (WO-3 replays); the session reads the entries with entriesAfterBase()
//                              in a reload, or entriesAfter(seq) in a swap (cycle 21, NIT-1); in a swap a throwing
//                              hook changes nothing; in a reload a throwing hook ends the session Failed, never Open (decided, cycle 14)
// reloads                      a counter that goes up when a reload completes (the hook succeeded)
// wasRepaired                  set on every Opened, including a reload (cycle 13)
// awaitNoWrite()               holds only because data/save is writeNewVersion's only caller
// The declarations at c81807f4:
interface EditLedger {
    val unsavedCount: StateFlow<Int>
    val lastSeq: StateFlow<Long>
    val baseUpToSeq: StateFlow<Long>
    val savedUpToSeq: StateFlow<Long>
    suspend fun markSavedNotSwapped(upToSeq: Long, record: OpenRecord)
    suspend fun savedNotSwappedUpTo(): Long?
    suspend fun openRecord(): OpenRecord?
    suspend fun entriesAfterBase(): List<EditJournalEntry>
    suspend fun entriesAfter(seq: Long): List<EditJournalEntry>
    suspend fun append(op: EditOp): EditJournalEntry
    suspend fun commitSwap(newWorkingCopy: File, baseUpToSeq: Long, promoteSaved: Boolean)
    suspend fun discardUnsaved()
    suspend fun discardUpTo(seq: Long, restoredRecord: OpenRecord)  // WO-1 round 11 (cycle 21 round 2)
    fun workingCopy(): File?  // lead-approved additive change (cycle 26); FileEditLedger already has it; wired in by WO-2's integration round
    object NotBuiltYet : EditLedger { /* every member throws NotImplementedYet("EditLedger.<member>: WO-3") */ }
}
fun interface EditLedgers {
    fun forDocument(id: DocumentId): EditLedger
    companion object { val NotBuiltYet: EditLedgers }
}
fun interface ReloadHook { suspend fun onReloaded(handle: DocumentHandle, entries: List<EditJournalEntry>) }
sealed interface SessionState {
    data object Closed : SessionState
    data object Opening : SessionState
    data class NeedsPassword(val wrong: Boolean) : SessionState
    data class Open(val pageCount: Int) : SessionState
    data class Reloading(val pageCount: Int) : SessionState
    data class Failed(val reason: CannotOpenReason) : SessionState
}
class DocumentSession(
    val id: DocumentId, engine: PdfEngine, scope: CoroutineScope, notes: PlaceNoteStore? = null,
    retryDelayMillis: Long = RETRY_DELAY_MILLIS, val edits: EditLedger = EditLedger.NotBuiltYet,
) {
    val state: StateFlow<SessionState>
    val place: StateFlow<Place>
    val revision: StateFlow<Int>
    fun pagesChanged()
    val wasRepaired: StateFlow<Boolean>
    val workingCopy: StateFlow<File?>
    fun attachWorkingCopy(file: File)
    // WO-7 (cycle 35, lead-approved, additive): how far the copy of the picked file to this phone has come,
    // while the session is Opening; the opening screen shows it. Null when there is no copy.
    // Called by WO-2's copier in data/files (a follow-up for builder-2): reportCopyProgress(done, total)
    // while it copies, then reportCopyProgress(null) when the copy is over.
    val copyProgress: StateFlow<CopyProgress?>  // data class CopyProgress(val doneBytes: Long, val totalBytes: Long)
    fun reportCopyProgress(doneBytes: Long?, totalBytes: Long = 0L)
    val saveInProgress: StateFlow<Boolean>
    suspend fun <T> runSave(block: suspend () -> T): T
    suspend fun awaitNoSave()
    val writeInFlight: StateFlow<Boolean>
    suspend fun awaitNoWrite()
    @Volatile var reloadHook: ReloadHook?
    val reloads: StateFlow<Int>
    @Volatile var restoredFromNote: Boolean  // private set; true when open started from the place note
    suspend fun open(source: FdProvider, password: String?): OpenResult
    fun markFailed(reason: CannotOpenReason)
    suspend fun submitPassword(password: String): OpenResult
    fun updatePlace(place: Place)
    fun saveNote()
    suspend fun pageSize(page: Int): PageSize
    fun knownPageSize(page: Int): PageSize?
    suspend fun renderTile(request: TileRequest): Bitmap
    suspend fun wordAt(page: Int, x: Float, y: Float): TextRange?
    // WO-3 (cycle 22): takes the snapshot and the seq it covers together, under the reload lock, and returns
    // that seq with the WriteResult (the return shape is builder-1's); data/save uses that seq for both
    // markSavedNotSwapped and swapBase, for every save
    suspend fun writeNewVersion(pendingFile: File): WriteResult
    // baseUpToSeq null: no marks and no replay; data/save always passes the seq (builder-2's L3).
    // No reloadHook set: the replay is skipped, but the base mark still moves to baseUpToSeq
    // (cycle 21 round 2, L3); harmless after a manual Save, which has no later entries.
    suspend fun swapBase(newSource: FdProvider, newWorkingCopy: File? = null, baseUpToSeq: Long? = null): OpenResult
    suspend fun applyEdit(op: EditOp, apply: suspend (DocumentHandle) -> Unit): EditJournalEntry
    suspend fun close()
}

// core/model
@JvmInline value class DocumentId(val value: String)  // never blank
data class Quad(val ulX: Float, val ulY: Float, val urX: Float, val urY: Float, val llX: Float, val llY: Float, val lrX: Float, val lrY: Float)
data class PageSize(val widthPt: Float, val heightPt: Float) { val aspect: Float }  // both positive; aspect = height / width
data class Place(val page: Int, val centerX: Float, val centerY: Float, val zoom: Float)  // Place.START, Place.clamped(...)
/** For the screens (the save status line, D-17). */
enum class SaveState { Clean, Unsaved, Interrupted, AfterS1, AfterLater, AfterRestoreFailed, NotAvailable }
/** For the save journal only: a journal exists only while a save is pending, so it can't hold Clean or Unsaved. */
/** NotAvailable is not stored: it is computed from the file being unreachable (SaveState.NotAvailable stays). */
enum class PendingState { Interrupted, AfterS1, AfterLater, AfterRestoreFailed }
/** What describes the user's file: filled at open by data/files, and the new open-time record at Match (cycle 16). */
data class OpenRecord(val sizeBytes: Long?, val modifiedMillis: Long?, val sha256: String?)
/** The edit journal: unsaved edits, written within 2 s and in onStop (F-72). Owned by core/session. */
data class EditJournalEntry(val documentId: DocumentId, val seq: Long, val timeMillis: Long, val op: EditOp)
sealed interface EditOp { data class AddHighlight(val page: Int, val quads: List<Quad>, val colorArgb: Int) : EditOp }
/** The save journal: one per pending save, written with a rename (§5 step 3.4). Owned by data/save. */
data class SaveJournalEntry(
    val documentId: DocumentId, val targetUri: String, val state: PendingState,
    val pendingFile: String, val earlierPendingFiles: List<String>, val backupFile: String, val backupCreatedMillis: Long,
    val oldSha256: String, val oldSize: Long, val newSha256: String, val newSize: Long,
    val preCopySize: Long?, val preCopyModifiedMillis: Long?, val preCopySha256: String?,
)  // Later is recorded as state = AfterLater; there is no separate Later mark.
```

**Interface changes, cycle 10 (the lead's decision, made in WO-1):**
- `SaveJournalEntry` gains `backupCreatedMillis`;
- `PendingState` drops `NotAvailable`, which is computed; `SaveState.NotAvailable` stays for
  the screens;
- `WriteResult.incremental` means "the new version starts with the old file's bytes";
- the Later mark is `state = AfterLater`.

**Interface changes, cycle 11 (the lead's decision, cycle 11, made in WO-1 round 3):**
- **`DocumentHandle`:** the engine holds several documents; every call takes the handle, and
  `OpenResult.Opened` returns it. `OpenResult` is sealed (`Opened`, `NeedsPassword`,
  `WrongPassword`, `Failed`), and every `PdfEngine` call is `suspend`. After an engine death all handles are invalid, and each session
  reopens its own;
- **deadlines and a cancel cookie** on the calls (technical-approach §4);
- **`writeNewVersion(handle, pendingFile)`** writes straight to the private pending file from
  the engine process and checks `reopenedOk` itself.

**Interface changes, cycle 13 (the lead's decision, from the reviewer's delta read of WO-1,
MIN-1 and MIN-2):**
- **`OpenResult.Opened(handle, pageCount, wasRepaired, epoch)`:** `epoch` is added, and
  **`wasRepaired` has no default**. A default would put a forgotten value on the unsafe side
  (WO-2 never saves over a repaired file). Across the binder, **a reply without the repaired
  value is an error, never "not repaired"** (for example `require(reply.containsKey("repaired"))`);
- **the session exposes `wasRepaired`** (`core/session`, not part of the frozen types): it is
  set on every `Opened`, **including a reload**, for example as a `StateFlow<Boolean>` or in
  `SessionState.Open`. WO-2 (Save becomes Save a copy) and WO-7 (the repaired hint) read it
  from the session, which owns the open;
- **`renderTile` has no cookie parameter:** the cookie is internal to `engine/mupdf`, and
  cancel works through coroutine cancellation.

**Interface changes, cycle 13 round 2 (the lead's decision, from builder-2's second read
rq-bc3b70e0978a; builder-1 builds them in WO-1 round 5):**
- **A, the base swap:** after a confirmed save the session swaps its base to the new working
  copy quietly (`swapBase`, or `open(..., replace = true)`): a second handle, swapped and the
  old one closed only on success, the same revision, no Opening, and the old document kept on
  failure. **The `FdProvider` reads the current working-copy path on every call**
  (technical-approach §4, §5 step 3.7);
- **B, the reload hook:** a `suspend` hook called after `engine.open` and before Open, with the
  new handle, plus a `reloads` counter. WO-3 replays the edit journal there. **A throwing hook
  ends the session Failed, never a silent Open** (technical-approach §4, "Engine restart");
- **C, the typed write failure:** `WriteFailedException(reason: WriteFailure)` with `NoSpace`,
  `ReadOnly`, `Io` and `Unknown`, thrown by `writeNewVersion`; `data/save` maps it to the Save
  failed reasons (04, "Not saved: *reason*"). **The write deadline (`Deadlines.forWrite`) is
  wired in WO-1**;
- **D, one writer:** `data/save` is the only caller of `writeNewVersion` and runs the saves of
  each document one at a time; `awaitNoWrite`'s guarantee holds only under that rule;
- **E (the lead's decision, for WO-2):** `data/save` defines a richer **`SaveStatus`** for the
  screens (saving with a percentage, "Checking the saved file…", Low storage, failed with a
  reason), mapped from `SaveState` and `PendingState`, which stay as they are. **The stand-in
  engine with a working `writeNewVersion`** for WO-2's instrumented tests lives in `testing/`
  (builder-2).

**Interface changes, cycle 14 (the lead's decision, from the reviewer's rq-b1eff703933e):**
- **MIN-1, one step:** `swapBase` changes the working-copy address, closes the old handle and
  marks the edit journal's entries up to this save as saved together, only after the second
  handle opened; on a failed swap the entries keep the mark "saved but not swapped", which
  **`data/save` writes at Match, before the save journal goes** (cycle 15). The mark is
  a separate record next to the edit journal (`EditJournalEntry` is unchanged), and **WO-3
  owns it** (technical-approach §4);
- **MIN-2, the hook:** **a throwing reload hook ends the session Failed**, never Open with a
  flag. This is decided, not builder-1's choice;
- **NIT-1:** `epoch` has no default, like `wasRepaired`;
- **NIT-2:** `swapBase` sets the session's `wasRepaired` from the new `Opened`.

**Interface changes, cycle 15 (the lead's decision, from the reviewer's rq-956175ddb617):**
- **MIN-1, the mark at Match:** at step 3.7's Match, `data/save` **first** writes the mark
  "saved but not swapped" for the entries up to this save (WO-3's session call, with a
  rename), **then** deletes the backup, the save journal and the earlier pending files. The
  swap's rename later turns the mark into "saved", together with the new address;
- **NIT-1, the open-time record:** the same rename writes the saved file's size, modified time
  and checksum as the new open-time record, so the next save shows no false D-07.

**Interface changes, cycle 16 (the lead's decisions, from builder-2's second read
rq-dc2355c49e71; builder-1 builds the types in WO-1 round 7):**
- **R1, the edit ledger:** `DocumentSession.edits` with `unsavedCount`, `lastSeq`,
  `markSavedNotSwapped(upToSeq, OpenRecord)` (called by `data/save` at Match, together with the
  open-time record) and `discardUnsaved()` (D-11, D-02); `OpenRecord(sizeBytes?,
  modifiedMillis?, sha256?)` in `core/model`. Stubbed in WO-1, built by WO-3;
- **two marks, kept apart (lead):** "in the base up to seq *X*" (never replayed after a
  reload) and "saved up to seq *Y*" (not counted as unsaved). **A reload replays only the
  entries after the base mark**;
- **R2, editing waits (lead):** from the tap on Save until Saved or Failed; `feature/recovery`
  shows "Wait for the save to finish", and the annotate lane respects the session's
  save-in-progress flag;
- **R3, what a swap marks (lead):** `swapBase(newSource, newWorkingCopy, baseUpToSeq)`
  promotes "saved but not swapped" to "saved" **only when such a mark exists**; the
  working-copy-ready switch and the Later/S1 base change **move the base mark only and mark
  nothing saved**; after Later or S1 the status line follows the save journal;
- **R5:** after a swap, a call that raced it on the old handle is retried once on the new
  handle.

**Listing changes, cycle 16 round 2 (from the reviewer's final delta of WO-1,
rq-ce0f2650f759):**
- **NIT-1, the swap's success signal:** write the saved mark (with the new address) when `swapBase` returns `Opened`; the "saved but not swapped" mark was already written at Match, so nobody reads it as "no mark before
  the swap";
- **NIT-2, `WriteFailedException`:** the listing follows the code,
  `WriteFailedException(reason, message, cause) : IOException(…)`. `EngineDiedException` is an
  `IOException` too, so `data/save` catches it **first**, then `WriteFailedException`, then any
  other `IOException`.

**Interface changes, cycle 17 (the lead's decision, from the reviewer's rq-51d45644c5c8;
builder-1 adds the ledger call in WO-1 round 8):**
- **MIN-1, Restore resets the ledger:** once the restored original is confirmed intact as the
  old version, the ledger drops every entry of that pending save up to its seq and resets
  both marks (`discardUpTo(seq)`, or the reset in `discardUnsaved`). A kill before that leaves
  the save journal, and D-17 shows again;
- **MIN-2, the wording:** after a **manual** Save's Match there are no newer entries, because
  editing waited. After an **automatic** save (F-70, which doesn't lock editing), the entries
  after `baseUpToSeq` are replayed onto the new handle before the swap and stay unsaved.

**Interface changes, cycle 18 (the lead's decision, from builder-2's read of WO-1 round 8,
rq-5c1df175b99e; builder-1 builds them in WO-1 round 9):**
- **N1, one uncancellable step:** once the second handle has opened, the swap (marks,
  replay, source and working-copy change, switch) is one step that completes or doesn't; it
  can't be cancelled half-way, so the marks and the session's source never disagree;
- **M1, `EditLedger.openRecord()`:** returns the record written with the last
  `markSavedNotSwapped`; `data/save` reads it for the changed-elsewhere check and at start-up;
  null means the registry's record from when the working copy was made applies;
- **M2, D-11 while a save is pending** drops only the entries after the base mark (replaced in
  cycle 19 by one `discardUnsaved()`, which since cycle 23 drops after the latest of the base mark,
  the saved mark and the "saved but not swapped" mark);
- **M3, `EditLedgers.forDocument(id)`:** the same id always gives the same ledger; start-up
  recovery uses it before any session exists;
- **L1 and L2 (builder-2's contracts):** at Match, `markSavedNotSwapped(upToSeq = lastSeq when
  the write started)` and `swapBase(baseUpToSeq = the same)` (replaced in cycle 22 by the seq the
  session's `writeNewVersion` returns). Restore's order: confirm,
  `discardUpTo`, `swapBase` to the restored file with `baseUpToSeq` 0, `pagesChanged`, and only
  then delete the kept new version.

**Listing changes, cycle 21 (the reviewer's merge-candidate read of WO-1 at c81807f4,
rq-712c15942d35, and rq-169bab7894e4):**
- **NIT-1, the listing matches the code at c81807f4:** `ReloadHook.onReloaded(handle, entries:
  List<EditJournalEntry>)`, read with `entriesAfterBase()` in a reload or `entriesAfter(seq)` in a
  swap; `EditLedger.append(op)`, used by `applyEdit`; and the rest of `engine/api`, `core/model`
  and `core/session` as declared there (`PdfEngine.events` and `shutdown()`, `FdProvider`,
  `TileRequest`, `CannotOpenReason`, `EngineEvent`, the default arguments of
  `WriteFailedException` and `EngineDiedException`, the ledger's flows, `SessionState` and
  `DocumentSession`'s members);
- **NIT-2, `applyEdit`:** apply first, then journal (a failed apply isn't journaled). If
  `append` throws after a successful apply, the caller shows the failure (replaced in cycle 24:
  the document is reopened from its journal while the reload lock is still held);
- **the Restore swap's file:** "never the backup itself" is **the lead's option (a)**, a fresh
  working copy of the confirmed original; moving the backup into place is not used. **Its cost
  is a full read of the user's file at Restore.**

**Interface changes, cycle 35 (the lead's decision, from the architect's WO-7 read rq-9b77c6dd025a):**
- **`DocumentSession.copyProgress` and `reportCopyProgress(doneBytes, totalBytes)`** (WO-7, builder-1;
  additive, `core/session`): the progress of the copy of the picked file to this phone, shown as
  "Copying to this phone…" (04, Loading). **Its caller is WO-2's copier in `data/files`**, a
  follow-up for builder-2: it reports while it copies and passes null when the copy is over. Until
  then the copying card can't appear.

**Spec changes, K3: a list's picks in other apps (`tk-df74e7a16e9c`; builder-1's `a9675dc3`, `tk-607c8d24795c`, batch 2e part 2b):**
- F-50: the known limit "a list box's look in other apps" becomes what K3 does (`/I`, `/TI`, the appearance redrawn with
  the picked rows shaded), with the limits left: an appearance that can't be shaded stays as it was, a file saved by an
  earlier build keeps its old look until a pick changes, and other apps not tried beyond Poppler and Android's own
  reader. The closed-test question and the listing's "Fill in forms" row say the same.
- F-50, NIT-3 of rq-c4cd3c1becf4 (`tk-7af42f8e7ebe`): Foldmark's own page shows the shaded rows (the reviewer's hand
  check), and "as Acrobat and pdf.js write it" loses "and pdf.js", which no check in batch 2e backs.

**Spec changes, the operator's two menu changes in 03 (`tk-d6e7638a6309`; builder-1's `d2722213`, which changed 04):**
- F-04: the file is asked again on a tap on the unavailable Annotate **row** of the Document menu (it was a button in the
  top bar); F-43: "as the Annotate row"; F-20: no line of words says the page colours chosen (the chosen button shows
  it), a screen reader announces it, and "(pictures: Dim)" is spoken only. The earlier change lists below keep
  "the Annotate button": they are history.

**Spec changes, NFR-22's wording and a jump during a window change (`tk-e40607be59b4`, the review rq-747b7ec0c137):**
- 09 NFR-22: the background reading is about 10 s after the trim (NIT-2); the 200 MB both-processes line and the 200 MB
  engine-peak line (houji 250 MB) are for a real phone with no measured line of its own; a measured phone has its own,
  which can be tighter (the Galaxy A04's both-processes line 110 MB) or looser (the Galaxy Z Fold6's engine peak
  500 MB) (MINOR-2).
- 04 S-02: a jump asked while the window changes waits until the place is back, then runs; a newer one replaces it
  (builder-3's `tk-700f94efd195`).

**Spec changes, the search panels (`tk-1918aedf7c00`, builder-3's `e03624f9`, the review's NIT-1 of rq-acc3094f0bc9):**
- 04 S-04: under a panel that covers the whole page area (the recent searches, "No results", the other panels, and the
  list of results on a narrow window) the page-number button, "Back to page N" and the scrubber aren't shown; under the
  results bar only the page-number button; they come back when nothing covers them, and a wide window's list beside the
  page hides none; while a panel covers the page area nothing under it is reachable by a screen reader or a keyboard,
  the page text, the link notice and "Saved as" included (`tk-737473b68114`; builder-3's `tk-378d0abb9683`, main
  `20faf158`: the floating stack isn't drawn, a message waits until the panel goes, the page list leaves the
  accessibility tree). S-02's page indicator and 06's compact-height list say so.
- 09 NFR-22: how the background figure is judged (the lead's day 7 decision, builder-1's `MemoryBudgetInstrumentedTest`):
  the settled reading after Home, the app's native + graphics less the purgeable GPU cache within 200 MB, and with the
  engine's native memory within 200 MB on a real phone; the engine's peak line 200 MB, `houji` 250 MB.

**Spec changes, menus round 3 (`tk-270ccc27958e`, builder-3's `87961a06`, merged as main `b42f4e70`):**
- 04: the tall menus' 64 dp floor is built (one row of one line; a wrapped row is taller, and the rule stays "at least
  one whole row"); SH-07's row is the first line's tallest action; S-04 at a large text size: "No results" scrolls
  and its buttons stack, "Match case" and "Whole words" wrap and are never cut, "Back to page N" stands clear above
  the search results bar; on a narrow window the page-number button isn't shown while that bar covers it (S-02's
  page indicator and 06's compact-height list say so).

**Spec changes, D-03 after a save cut after its mark (`tk-9a584c5e2407`; the lead's decision on the architect's answer
`tk-3983eadc1fc8` to builder-1's finding, lesson `kn-e594e253a36d`; builder-1 builds it, `tk-6a0b8b19f38e`):**
- technical-approach §4: any open, a fresh one too, holds and asks D-03 only for the entries after the latest of the
  base mark, the saved mark and the "saved but not swapped" mark (rq-88573e753e87 MINOR-1: the set Discard drops); the
  ones before it are adopted with the confirmed new version as a restart does (its pending file there, its checksum
  matching the mark's record and no save journal left, NIT-1) or replayed silently onto the old base, not counted,
  and leave no "Unsaved changes" mark on Home. 04 D-03's trigger says so; F-72 gets the acceptance line.

**Spec changes, menus round 2 (`tk-43ed38656022`, builder-3's `72ede318`, merged as main `946d70ea`):**
- 04 "What this means in practice": a tall menu (the Document menu, "More tools" on the slim annotate strip, the
  "why can't I annotate" menu) is never taller than the visible screen less its margin, at least one whole row (the 64 dp
  floor, `tk-6d194db09150`, is built in menus round 3), and scrolls; S-04: at a large text size "All results" shows only its list picture where the count has no room, and the count
  is drawn smaller as a last resort, not cut; SH-07's shortest cut card is one whole row at the phone's text size (never
  under 64 dp); 06's SH-07 row: "no other place", and the Compact-height cell's "one row, rest under 'more'" is gone.

**Spec changes, cycle selection-menu-short (`tk-dc4a89396be6`, builder-3's fix `5d506e61`, `tk-6d1e9f642ae4`):**
- 04 SH-07 "Where the card is": on a short window the card may use the page pill's room down to the search results bar;
  when the whole card fits nowhere it is cut to the larger free space wholly above or below the selection, its rows scroll
  with a scroll mark; the exception (the card stays at the edge away from the selection) only when not even one row fits;
  a selection of several lines keeps "between the two handles"; As built (44, 8, 8 + 64 + the search bar, 64). 06's
  SH-07 row says the same. SH-06 unchanged.

**Spec changes, cycle refresh-rate (`tk-24537834d7a6` and `tk-41ad641f12fa`, the operator's report of 2026-12-07 from an Honor Magic V5):**
- NFR-14 (new): while anything in the app moves (every scroll and fling, Settings first, Home, Help, the menus, the
  sheets and the dialogs; the pages' drag, fling, zoom and free pan; a page turn or jump; a pen stroke; animations), ask
  for the highest refresh rate of the screen the window is on; at rest ask for nothing, so a still page may drop low.
  One place for the whole app: the activity window's `preferredRefreshRate` (Android 10 and later), set on a touch, on
  consecutive frames drawn, or on any Compose scroll or fling in any window (one root `LocalOverscrollFactory`), and
  cleared about 0.5 s after the last; Compose's `Modifier.preferredFrameRate` on Android 15 and later only if the
  measurement needs it. Never declared a game; never above the user's limit; no permission; measured on a real 90 or
  120 Hz phone and on the operator's Honor Magic V5, folded and open. NFR-05 points to it.
- NFR-14, the brands (`tk-7db5d33ad275`, with the reviewer's half): the makers' automatic modes that hold unlisted apps
  at 60 or 90 Hz are named, with the person's own "High" and per-app settings; no vendor SDK; builder-3's probe
  measures the brands the test labs have.
- NFR-14, the frames (`tk-264b9cbe25ff`): a high rate needs each frame in time: the median frame within 8.3 ms at 120 Hz,
  at most 5 % over their deadline, during a page fling and a Settings fling (ESTIMATE); the probe records frame durations.
- NFR-14, Help (`tk-5fc3277694cf`, the lead's call): the read topic's fifth item, "Smooth scrolling" (`help_read_5_h`,
  `help_read_5`): choose the phone's highest refresh setting or raise Foldmark in its per-app list; no maker names, no menu
  paths; it ships with NFR-14's build. 04 S-09 names it.
- NFR-14, the review rq-ef25c0e4b5bb (GO, `tk-fb257db1fe73`): the inputs are the first touch down (moves only keep it),
  key and mouse-wheel events, accessibility scrolls and reported scrolls of every scroll container and lazy list (one
  root factory that wraps the platform's own overscroll); consecutive frames count only within about 2 s of the last input,
  so an endless animation never keeps the request on by itself (checked: "Checking the saved file…" over a still page,
  request at 0); the sheet or menu fallback is their own window's `preferredRefreshRate` on every version; the test APK's
  diagnostic line "Refresh request: 120 Hz / off" (never in the AAB); the operator's steps in
  `docs/testing/refresh-rate-operator.md`.
- NFR-14, the review rq-756a07a7ccc5 (GO, `tk-102883f22966`): a key, or a mouse-wheel or scroll event (`ACTION_SCROLL`; a pen's
  hover doesn't count); later moves that change position keep the request; the Checking check reads "from about 3 s after
  the last input"; the operator's step 6 drops its Checking part (the instrumented check covers it); the diagnostic line
  shows at the top of the screen, under the status bar (builder-2's build, `tk-3bacba2e18c5`: at the bottom the Contents sheet
  would cover it).
- NFR-14, the operator's request of 2026-12-10 (`tk-a845cd9dfafa`): the testers' APK no longer shows the diagnostic line;
  it shows only when an instrumented test asks (`RefreshRateInstrumentedTest`); the operator's steps are retired; the
  release guard against its words stays.

**Spec changes, cycle keep-screen-on (`tk-42231ab45de9`, the operator's choice of 2026-12-02; builder-1 builds it):**
- F-99 Keep the screen on while reading (MVP), moved out of F-24 (v1): a setting, off by default; the
  window's keep-screen-on flag only while the viewer (S-02, S-03) is on screen; no permission (no
  WAKE_LOCK); cleared on leaving the viewer or going to the background; seven acceptance lines;
- 10's row is MVP / F-99 with its description; 02's MVP table has F-99 (MVP 31, 95 features);
- "Open in another app" for read-only files: declined by the operator (03, "Not possible or not planned").

**Spec changes, cycle free-pan (`tk-b41e3ca59570`, the operator's request of 2026-12-01; builder-1 builds it):**
- F-11: a zoomed page follows the finger in any direction (no axis lock); a fling in both axes;
  sideways stops at the page's edges while the up/down part carries on; not zoomed, up and down only;
  selection handles, annotate mode (one finger draws, two fingers move the page), form fields, links,
  TalkBack, the keyboard and the fold unchanged; six acceptance lines;
- 04 S-02 and 07's gesture table say so; F-18 (v1): "pans to its edge before turning" is to work
  with the free pan.

**Spec changes, cycle keep-a-copy fix round (`tk-c360a257479f`, the lead's decisions and the review rq-47f663162d12):**
- F-71: the `arrival` flag decides the keep line (no new stored field, no lasting grant taken for Open with or a share;
  taking an offered grant is later work); the keep line is a lasting line, not a notice, and shows under the one current
  notice (04 "Notices"); two rows at a large font size, nothing cut, a steady height; the close button "Hide this line";
  the save status line stays; nothing on a held-back document; after saving, the entry moves to the copy with `arrival`
  cleared (as Find file), Save writes into the Downloads copy, Recent says "Downloads", and after Change the picked
  copy's grant is taken; the Document menu's Save a copy row is built in this cycle; four more acceptance lines, and
  line 9's no-space case is the saver's space check;
- 04: the Notices row, the keep line's row, "Earlier changes held back", SH-04; 05 flow 1b step 5.

**Spec changes, cycle keep-a-copy (`tk-89d04ef18891`, the operator's request of 2026-12-06):**
- F-71: the keep line "From *source* · Save a copy" for every Open with or share file until a copy is saved (the
  `arrival` flag), in S-02 and in S-03 while its top bar shows; the Save a copy sheet (Downloads, Change,
  Save); a PDF through F-71, any other type as its unchanged bytes from the working copy; the copy becomes the open
  document and its Recent entry; "Saved to Downloads as *name*"; failures; no new permission; eleven acceptance lines;
- F-98: Save a copy keeps the file itself; 04: the keep line's row, SH-04's Save a copy for every document; 05 flow 1b;
  02's F-71 row.

**Spec changes, cycle marks-in-reading (`tk-f7fe53e32238`, the operator's request of 2026-12-03; before the closed test or its first update):**
- F-43: a tap on a mark in S-02 selects it with SH-06, without leaving reading mode (option A); the tap order (field,
  link, mark, bars); a second tap selects the mark underneath; a long press still selects a word, and SH-07 adds
  "Change mark"; drags unchanged; SH-06's actions as in S-03, plus "Edit in annotate mode" for movable marks; Delete's
  message with Undo in S-02 (no permanent Undo button there); restrictions as in S-03; "Marks on this page" for
  TalkBack, Switch Access and the keyboard (S-02 and S-03); thirteen acceptance lines;
- 04 S-02, SH-06 and SH-07; 07's Tap and Long-press rows; 02's F-43 row;
- round 2 (`tk-74adda670239`, review rq-a26dbd7aadb7; the operator chose A): every tap taker named, the double-tap kept
  (the mark check in the viewer's own tap chain); held back and "Edit in annotate mode"'s availability; "Marks on this
  page"'s keyboard, order, names, empty page and tool switch; leaving (fold, kill, a gone mark), the Delete key, the
  stored colour under Night, the message's 6 s; seven more acceptance lines, the tests that change; 5 to 6 builder-days.

**Spec changes, cycle side-by-side (`tk-f211a5cb8c34`, the operator's YES of 2026-12-02 for after production):**
- F-19 rewritten against today's viewer: rows of two pages in the continuous scroll (one width, the row as tall as
  its taller page, an 8 dp gutter widened over a separating hinge), Cover page alone, R2L from `/Direction /R2L`,
  Automatic on the settled page area (840 x 480 on, below 816 off), fit width and fit page of the row, the pill "3-4
  of 120", targets and the jump history by page, memory (pixels don't double; the page count does: measure, and the
  guard), selection, search, markup, ink, forms and signatures on a row, the formats (flowing laid out to one page's
  width), window changes, S-06 and an SH-04 row, TalkBack's order; 22 acceptance lines; 9 to 12 builder-days in
  three slices;
- 02's F-19 row, 10's two rows, 04 SH-04's Two pages row;
- follow-up (`tk-4f945ebc15dd`, review rq-a50a283639a2 GO): touch to page by side moved into slice 1; the slices merge
  hidden (default Off, the rows hidden) until slice 3, then the real-Fold session sets Automatic's default; the current
  page's rule (a tap, selection or stroke counts until the row leaves the view or the zoom changes; bars-only taps
  don't; zoomed, the page under the centre, the nearer page in the gutter), used by the place, signatures and the fold;
  slice 3: the markup preview follows the drag across the gutter.

**Spec changes, cycle night-reading (`tk-17cb8566cb87`, the operator's YES of 2026-12-02; builder-2 builds it on a branch, merged only after the closed-test bundle is cut):**
- F-20: Dim and Night first (Sepia and "Keep pictures natural" stay v1): "Page colours", Normal / Dim / Night, Normal by
  default and not following the dark theme; in Settings and in SH-04; one ColorMatrix at draw time (no second render, no
  extra memory); overlays keep their colours; content-to-be (a live stroke, a signature being placed) is filtered too;
  pictures and comics show Night as Dim; eleven acceptance lines, with a Night version of the viewer's screen checks;
- F-19 (two pages side by side): chosen by the operator for after production; its spec is ordered during the closed test;
- 10's Page colours row; 04 SH-04's Page colours row.

**Spec changes, night reading in vc1 (`tk-f0b950741934`, the operator's decision of 2026-12-06):**
- F-20's Dim and Night ship in **vc1**, not as the first closed-test update: the night-reading branch is merged
  before the closed-test bundle is cut (02's F-20 row, 03's F-20, 04 SH-04's Page colours, 08's marks on pages,
  10's Page colours). Sepia and "Keep pictures natural in Night" stay v1. The entry above keeps the plan as it was then.

**Spec changes, cycle 72 round 5 (`tk-96fc2e063d5d`, the lead's decision (a) in rq-ea1228d47cd5):**
- F-43: after a kill or a Restore, the replayed Delete re-reads the deleted mark's `/T` from the
  replayed document, so Undo gives another app's mark back the author its file holds (never the
  person's), not "no author" as round 4 said; a mark Foldmark made and not yet saved takes the name
  set now (the journal still has no author field); the acceptance line follows.

**Spec and plan changes, cycle 72 (`tk-5a1a087fcf03`; the reviewers' rq-d90d3427e4de and rq-2bde7d8f0fdb, with the lead's decisions):**
- F-43: Delete clears the deleted mark's author and Undo puts it back; what stays in the file, said
  plainly; a replay keeps its first creation date, and its author is the name set now (round 2,
  `tk-1ff4d41f46f8`, the reviewer's privacy argument in rq-3b596725d987: the journal has no author
  field); round 3 (`tk-4813d4beb33d`, the reviewer's rq-f87c0e11e9de): the limit names the file as
  received; the name Undo puts back is in memory only; a replay's `/M` is the replay's time; 04's
  save-status table says S-03 has no Save button; round 4 (`tk-ce596f48fe20`, the reviewer's MIN-1
  in rq-52ff838d3da9): after a kill or a Restore, a Foldmark mark takes the name set now and another
  app's mark comes back without an author; cycle 55's acceptance line split;
- 04 S-03: no Save button in annotate mode's top bar; no status line under 480 dp tall;
- the checker's top-bar guards widened (the reviewer's T1 to T3).

**Spec and plan changes, cycle 71 (`tk-092466d8b99b`; the architect's note vRLp on the round-5 frames, with the lead's decisions; builder-1's WO-18 follow-up tk-ed68fd60f4ac builds it):**
- 04 S-03: annotate mode's top bar: the title "Annotate"; the second line the save status (alone on
  Compact; the tool and its colour first with the rail); "Read-only · Save becomes Save a copy" for a
  read-only file with no changes; no top bar under 480 dp tall;
- the checker's form guards widened (the reviewer's F1 to F3 in rq-02ee12743f71).

**Spec and plan changes, cycle 70 (`tk-6d60cb57d596`; the architect's WO-21 phase B read rq-f1ee9fd4b8eb, with the lead's decisions):**
- F-50: Fill in; the notices' memory (per document; the pure XFA notice at every open); the
  author's restriction; the XFA kind from the objects; the scripts notice for a page or a field;
  not a jump; SH-10 for a radio group; a tap closes the selection; the held-back words; the limits;
  four acceptance lines;
- F-04 (form fields), F-12 (not a jump), F-80 (Reset clears the forms notices);
- 04 S-02 (Fill in), SH-07 (a tap on a field), SH-10 (a radio group);
- WO-21 step 5 lists them; the checker's failed-answer guards widened (the reviewer's R6 and R8 in
  rq-fab97f309327).

**Spec and plan changes, cycle 69 (`tk-ff3d0aad8129`; the reviewer's NITs in rq-d8f189f157df, with the lead's decisions):**
- F-04: after a failed answer the file is asked again on a tap on the unavailable Annotate button
  or SH-06's Copy, on the next selection (SH-07), and on a reload of the engine or the document
  (no longer "the next opening of Annotate");
- WO-18 step 8 names the three places that fail open today; the checker's failed-answer and
  picture-type guards widened.

**Spec and plan changes, cycle 68 (`tk-26edf032e4cf`; the lead's decisions):**
- F-98 Share: a picture's first bytes come first, then the hint's entry, the name's ending and
  `application/octet-stream` (as `e1623e00` builds it); an acceptance line for a JPEG with a wrong
  `image/png` hint;
- F-04: an answer that fails counts as no, and the file is asked again next time (the reviewer's
  NIT-1 in rq-3abc4244b538);
- WO-28 step 10 and WO-18 step 8 follow.

**Spec and plan changes, cycle 67 (`tk-9e457bc87a70`; the reviewer's NITs in rq-5b8eb4f39fb3, with the lead's decisions):**
- F-04 and 04 SH-07: SH-07's Highlight, Underline, Strike-out and Squiggly fail closed with
  Annotate and Copy; F-04's accessibility sentence is back in its own bullet;
- F-43 and 04 SH-06: "another app's mark" is a mark of a kind Foldmark doesn't make; another app's
  highlight or ink stroke gets `/M`;
- WO-18 step 8 lists both; the checker's picture, fail-closed and rail guards widened.

**Spec and plan changes, cycle 66 (`tk-d0db3b107415`; the architect's reads rq-6cfec9971baa and rq-374f6fffc641, the WO-18 reviews and the lead's note on a damaged picture, with the lead's decisions):**
- F-98: a step back during a re-layout waits; where a jump made during a re-layout lands (a link
  found again, the share only as its fallback; Go to page, First and Last, Contents, the scrubber);
  a picture's Share type from its first bytes; a damaged picture ends in D-04; four acceptance
  lines; F-05 points to the picture's exception;
- F-43 and 04 SH-06: no `/M` on a typed signature or another app's mark; it keeps its date;
- F-04, 04 S-03 and SH-06: Annotate and Copy unavailable, with no reason, until the file is read;
- 06 rule 6, 04 S-03 and the C3 row: 480 dp is the window's height; the tool column scrolls when
  the system bars leave too little;
- 04 "Damaged file" and D-04: the damaged picture;
- WO-18 step 8 and WO-28 step 10 list them; the checker's Office guard widened (rq-d57230055f2e's
  NIT-1).

**Spec and plan changes, cycle 65 (`tk-0df669db3d9e`; both WO-28 reads, rq-ce541406b0b2 and rq-6cbae4338908, with the lead's decisions):**
- F-98: settled is 0.4 s of no change; the Office notices' memory (500, cleared by Reset, F-80);
  a jump during a re-layout waits; the jump-back control after a re-layout; Share's type from the
  format; D-04's "this picture"; the text size's ends; the Help item "Other kinds of files"; four
  acceptance lines;
- F-12: the jump-back control's exception after a re-layout;
- 04: S-01's badge on its own line; SH-04's ends of a range for Zoom and Text size; D-04's type
  word; S-09 names the Help item; "Another file type"'s Share type;
- WO-28 step 9 (round 2) lists them for builder-3's FIX round;
- round 2 (`tk-e607127c7f35`, the reviewer's rq-9918db9df0e6): Share's type is the exact type the
  file was recognised as (`Office`: the provider's type from the table, else
  `application/octet-stream`), with a JPEG acceptance line; the Help item's wording; WO-5 step 4
  points to F-12's exception; the checker's guards widened;
- round 3 (`tk-8044b458979b`, the reviewer's rq-991c35051c91): an `Office` file is shared as
  `application/octet-stream` (no longer the provider's type), and `application/octet-stream` is the
  last resort, never `application/pdf`; an acceptance line for a Word file its provider calls
  `text/html`.

**Spec and plan changes, cycle 64 (`tk-61ab832af297`; the architect's WO-18 second read rq-3283b2fd1d05, with the lead's decisions):**
- F-40 and F-84's list, 07's palm row: a markup drag follows the stroke's cancel list; a move or a
  resize is applied only at the lift;
- F-43, 04 SH-06 and 07's Reading column: annotations are selected in S-03 for the MVP (S-02: v1);
  SH-06 has no Thickness, shows "Mark deleted" with Undo, leaves out an empty author line; choosing
  another tool lets go of the selection; a mark Foldmark makes carries no author;
- 04 S-03: the active-tool line's detail; Options for Select and the Eraser unavailable with "This
  tool has no options"; the Annotate button in the three read-only cases; Undo and Redo with a
  spoken reason only;
- 04 SH-07 and F-31: only the reader's choice of a tool clears the text selection;
- WO-18 step 7 (round 2) and its Help sentence; the checker counts "removed" in WO-20 (cycle 63's
  NIT-1, the reviewer's B13);
- round 2 (`tk-23418caeaf7b`, the reviewer's rq-2d96e45b0096, the lead's decisions): the author
  follows the MVP setting (blank = none), with the Settings row and `/T` as a small order for
  builder-2; the date in step 7; the four text markups have no thickness (F-44, 04 S-03); F-50's
  scripts notice and the hybrid form's Help sentence; `help_markup_1` with Squiggly; step 7 lists
  the compact-height layout, the rail's names, Colour for another app's mark and the debug log.

**Spec and plan changes, cycle 63 (`tk-87f01d61981a`; WO-20 round 4's integration, and cycle 62's NITs in rq-025b3a89fba6):**
- F-84, 07's palm row and 06 S-03: what a cancel does to a stroke (the lead's decision): a system
  cancel completes the stroke drawn so far (the screen leaving, Compose's empty cancel, a stylus's
  Android cancel); a palm-flagged lift, the pen taking over from a finger, a second pointer of the
  same kind and a finger's Android cancel are dropped; two acceptance lines;
- WO-28 step 8 (NIT-1): "told it is a PDF" includes a `.pdf` name with a generic type;
- the checker (NIT-2): counting guards for "not a PDF" in WO-28 and "DOCX" in F-98's Home bullet,
  in place of pattern guards;
- round 2 (`tk-6d3ba90d7698`, the reviewer's rq-6e9fdfe8913c): WO-20 step 4 follows F-84's list (a
  cancelled stroke is no longer simply "removed"); 07's Testing row uses F-84's words; a stroke
  completed when the screen leaves may be a finger's too ("the pen or finger").

**Spec and plan changes, cycle 62 (`tk-c01aaba4ee24`; the architect's read rq-e39e9ff120aa of WO-27 round 2, and the reviewers' NITs):**
- F-98: the word search reaches 3 pages either side of the estimate; the note's fallback when no
  chapter place was read (the last one moved by the pages between, or chapter −1 and the whole
  document's proportion); the format comes from the content; a general "Office" badge when the hint
  doesn't name the Office format (the lead's decision);
- WO-28 step 8: the Office badge, `CannotOpenReason.NotSupported`, the "Read-only" sign at once for
  another file type, the jump-back steps through `FlowPosition`, with tests;
- the checker runs the eraser-clamp absence check on WO-20's section too (the reviewer's
  rq-9abda8e5acc5 NIT-1);
- round 2 (`tk-7d940a2c76f2`, the reviewer's rq-ea4270993331): WO-28 step 8's `NotSupported` is
  scoped so F-05's "This file is not a PDF" stays for a file the app was told is a PDF; F-98's
  fallback says when the moved place is used (read in this layout, the move inside its chapter).

**Spec and plan changes, cycle 61 (`tk-c90e7c06aac0`; cycle 60's NITs in rq-2057c3a26f3a, and WO-20 round 4's review rq-896944c2792a):**
- 04 and 07: a held status line or notice waits until the stroke **ends** (a lift, or the system's
  cancel); dialogs and sheets are not held back; a status text that would need a second line is cut
  to one line until the stroke ends (the lead's decision); the plan's follow-up follows;
- F-84: a drawn stroke (Pen, Highlighter pen) that leaves its page stays on the page it began on,
  its points past the edge clamped (the lead's decision, the MVP rule); clipping or splitting may
  come later; an acceptance line;
- the checker guards 07's wording (cycle 60's NIT-4);
- round 2 (`tk-c0ccf16b5677`, the lead's decision): the eraser's points beyond the page's edge erase
  nothing (dropped, not clamped), in F-84 with an acceptance line, and in WO-20's round 4
  integration;
- round 3 (`tk-499167cdf38a`, the reviewer's rq-7683d0afc1a8): the eraser's test path crosses the
  edge beside the stroke and runs along the gap past it (the old path crossed the stroke on the
  page, so it could never pass); the plan says what round 4 does today (drawn strokes clamped, the
  eraser's raw point still erases near the edge).

**Spec and plan changes, cycle 60 (`tk-329bb544a0a5`; builder-3's WO-20 round 4 evidence, and cycle 59's NITs in rq-54864b7ec38f):**
- 04 "Reading place" and "The save status line", 07 "The page stays still under a stroke", F-41's
  acceptance line: while a drawing or marking stroke is in progress, nothing above the pages
  changes the page area's layout; a status line or notice waits until the pen or finger lifts (the
  lead's decision);
- WO-20: the follow-up for builder-3 after WO-27 round 2, with its real-touch test;
- WO-27 round 2 (NIT-1): the format from the content (`META_FORMAT` wins over the hint), and a
  place test where the chapter's proportion and the words give different pages, with mutants;
- the checker (NIT-2) guards "The accuracy is page level (ESTIMATE)".

**Spec and plan changes, cycle 59 (`tk-e9d2b80fbda1`; the architect's second read rq-334aebd98b3c of WO-27):**
- F-98: a flowing document's place is a chapter place (the chapter, the page within it, that
  chapter's page count) sharpened by the first words (optional), with the layout and the page count
  always kept; the restore rule (same layout: same page; else the chapter's proportion, then the
  words inside that chapter, within a couple of pages, 3 s; else the estimate); jump-back steps the
  same; MuPDF's bookmark never stored or used across a re-layout;
- technical-approach §6: the place row says so;
- 04: "Earlier changes held back", "Another file type" and "Which read-only case" beside "Read-only
  file": one observable read-only reason;
- WO-27: the shared paths, Do 3 and 4, and round 2's items (MIN-1 to MIN-3, NIT-1, NIT-2) with
  tests; WO-28: the jump-back steps re-mapped, the screens follow `readOnlyReason`.

**Spec and plan changes, cycle 58 (`tk-b0392a047a2a`; the architect's second read rq-31a835c79407 of the handle fix):**
- F-31: the handles (the whole handle within 28 dp; a long press on a handle never starts a new
  selection; a handle wins over the scrubber, the page pill and the menu button; the gap between
  pages belongs to the page above, the v1 spread rule still to come); a drawing or marking tool
  clears the selection; two acceptance lines;
- 07-input: the same, as "Selection handles";
- 04 SH-07 and 06's SH-07 row: the card is docked at the edge away from the selection, clear of
  the handles, inside the page pane on a half-open fold (replaces "near the selection" for the MVP;
  closes WO-16's known difference); SH-07 and SH-06 are never shown together (as WO-18 builds it);
- WO-18: step 6 and its test;
- round 2 (the reviewer's rq-794080944b10, the lead's decisions): 04 SH-07 and 06's row state the
  fallback when no place is free (the card stays docked away from the selection; a scroll moves the
  handle out from under it); SH-06's exclusion is WO-18's (`6f2aee96`), named in WO-18's tests; the
  Tabletop cell reads "docked away from the selection".

**Spec and plan changes, cycle 57 follow-up (`tk-f9972a140c79`; the reviewer's NITs in rq-e674467729eb):**
- F-98: the older font text (the options and the cycle-54 decision) is marked as superseded by
  WO-29's result; the table writes the image extensions (`.png`, `.tif`, `.tiff`, `.bmp`, `.gif`,
  `.psd`) and accepts `image/x-pkm`;
- the checker's promise guard ignores case.

**Spec and plan changes, cycle 57 (`tk-225307cafd08`; WO-29's first step, builder-2's `8c41defb`):**
- F-98: the first step's result; **JPEG XR left out** (no licensable sample) until a sample exists;
  a plain text file with no name and no type can't be opened (MuPDF needs the extension or
  `text/plain`); the fonts are the phone's own (option 2 with no code of ours), so what shows
  depends on the phone, and nothing promises a script on every phone; the Arabic acceptance line;
- OD-33: the listing doesn't promise every script, and doesn't name JPEG XR;
- WO-27 steps 1 and 5 and its tests; WO-28's opening and its Help sentence (`help_open_intro`).

**Spec and plan changes, cycle 56 round 2 (`tk-11b05e0a4776`; the reviewer's NITs in rq-1e2f4c799339):**
- §3 and OD-33: M8 dumps the release candidate's own permissions (`check.ps1` checks only the debug
  and phoneTest builds);
- the checker reads the Gradle build files (minSdk 29; the ABI filters exactly arm64-v8a and
  x86_64) and guards two more OD-33 lines.

**Spec and plan changes, cycle 56 (`tk-2237f3422a4a`; the operator's words of 2026-11-20):**
- OD-06: the operator re-confirmed Android 10 (API 29) after weighing Android 12;
- OD-33 (new): the store listing leads with lightweight, free, open source (AGPL), no ads, no
  tracking, no subscriptions, and works on older phones (Android 10 and newer), each claim checked
  against the spec, with two wording limits (no size until measured; 64-bit phones only) and what
  must stay true;
- §3: M8 checks the five claims against the release candidate.

**Spec and plan changes, cycle 55 (`tk-8ab97337ec42`; the reviewer's MAJ-1 in rq-269ca110f34a):**
- F-43: Delete keeps the annotation's object; Undo puts the same object back, for every kind, with
  its author, date and appearance; a deleted annotation is not erased from the file (Redact, v2, is
  the way to remove content);
- technical-approach §5 step 3.2: no save collects garbage; F-77's smaller copy only into a new file
  that never becomes the session's base;
- F-79 (v2): a redaction applied in place ends the undo history and reopens the file as the new base;
- WO-17: `DeleteAnnotation(page, id, obj, at)` and `RestoreAnnotation(page, id, obj, at)`, with
  tests;
- round 2 (`tk-2f5cad1c6630`; the reviewer's rq-f7f8891f4c70): the engine reports `obj` and `at`
  (`AnnotationInfo` gains `objectNumber` and `indexOnPage`; `deleteAnnotation(handle, page, id,
  obj)` and `restoreAnnotation(handle, page, id, obj, at)`); redo appends the opposite of the undo
  entry; ids are looked up among the pages' `/Annots` only; a restore clamps `at`; F-43 and WO-18:
  the Help sentence `help_markup_4`;
- round 3 (`tk-4db4293511fe`; the reviewer's rq-575626b7241b): for `fm-` ids, the session's per-run
  map from id to object number, not the journalled `obj`, names the object a delete or a restore
  acts on; `obj-` ids keep the journalled number; a real-engine replay test.

**Spec and plan changes, cycle 54 (`tk-fba8cb78d440`; the reviewer's rq-2ef08f9ad872 and rq-88e5bd6f4a1b):**
- F-98 and WO-27: the lead's font decision (option 2 if the hook is exposed, otherwise option 1
  first; our own MuPDF only with the operator's yes); WO-27 9 seat-hours, M9 18;
- F-98: the page pane on a half-open fold; TalkBack on flowing pages; the MIME table's missing types
  and extensions, and why FictionBook's `.xml` is left out;
- F-12: the bubble disappears without a fade with Remove animations on, and takes no touches.

**Spec and plan changes, cycle 53 (`tk-91d793399bb5`; the operator's decision of 2026-11-19):**
- F-98 "Other file types, read only" in a new **"when possible"** tier (02): the formats MuPDF reads,
  verified in its 1.28.0 source and in our library; read only; the flowing layout, the text size and
  the place across a re-layout; opening; the Office notice; the non-Latin font options for the lead
  and the operator;
- 01: editing or saving files other than PDF is a future release; 04: S-01's badge, S-02, SH-04's
  Text size, D-04's named type;
- §3's M9 and §16: WO-27 to WO-29, a lane for a free builder (likely builder-3).

**Spec and plan changes, cycle 52 (`tk-8ac2939bb09e`):**
- F-12 and 04 S-02: the scrubber's page bubble while it is dragged (the operator's request, 2026-11-19;
  builder-2 builds it now);
- F-14, 04 SH-01 and WO-6's backlog: an outline with only one entry (the operator's decision, low
  priority, not an MVP blocker);
- §3's total line: about 158 for M1 to M7, about 182 with M0.

**Spec and plan changes, cycle 51 (`tk-5c9034ab7adb`; the reviewer's rq-3fd938fd8a6f and rq-037d580fcbe2):**
- F-87: the AGPL's Appropriate Legal Notices under About's licence row; the licence screen lists only
  the fonts the app contains (NFR-25's five are the target at release);
- §15: WO-26 bundles Inter (builder-2, 2 seat-hours, M6); WO-15's input order names annotate mode;
  WO-18 waits for WO-16's `SelectionAction`, which is outside WO-17's freeze; WO-19 implements
  `StylusPrefs`; WO-25 sends a save-dialog gap to a full review; six orders re-read their Help
  sentences.

**Plan changes, mvp-plan cycle 2 round 2 (`tk-5975be387749`, the reviewer's rq-7aa1f592c454):**
- §5, §6 and §15: the reviewer runs the whole suite on `pdf-phone-api29` for every tier, and the kill
  scenarios on Android 10 as root for every order that touches saving, the session or the engine;
- WO-17's interface commit carries the tool switch and the stylus setting, so WO-20 starts after
  WO-17 alone; WO-15 states the page overlay's input order, with a test;
- WO-24 drops `core/session` and stays a checklist; WO-18 turns on SH-07's Underline, Strike-out and
  Squiggly; WO-23's When and row cover the third-builder case.

**Plan changes, mvp-plan cycle 2 (`tk-b496009de7c3`):**
- §15: the work orders WO-15 to WO-25 for M3, M4, M5 and M7, in two balanced lanes (builder-2 takes
  M3's screens and the M4 parts in their own modules); WO-20 can move to a third builder;
- §3 (owners and budgets) and §4 (the lanes, the viewer's page overlay, the proposed registry
  change);
- §5 and §6: a builder runs the whole instrumented suite on `pdf-phone` and its own classes on the
  others; the reviewer runs the whole suites on both phones.

**Spec changes, cycle 50 (the reviewer's MIN-1 on cycle 49, rq-aba409a0c0d6):**
- F-15's What and its acceptance line, 09 and 04's D-06 row: a web link asks first while "Ask before
  opening web links" is on (the default); mail and phone links always ask.

**Spec changes, cycle 49 (two wording nits from the reviews, rq-7b6b812bd8a4 and rq-a35dd4cc298d):**
- F-14: the empty-contents line follows 04 SH-01 and the design, "No contents list in this document";
- the cycle-48 audit row: a Save a copy whose temporary version was removed may fail;
- F-15, 10 and WO-6's round 2: "Ask before opening web links" is stored, and the S-06 row and D-06
  read the same stored value;
- round 2: the setting governs web links only; mail and phone links always show D-06.

**Spec changes, cycle 48 (the lead's decisions on the architect's GO on WO-11 round 4, rq-00852cbacc05, and the reviewer's rq-761fb857dacd):**
- rule 4 and a new audit row: a recovered entry's Save a copy writes its temporary copy in
  `recovered-copy-tmp/`, never in the recovered folder; the sweep deletes leftovers older than one
  hour and not being written (WO-13);
- F-70: a rotation or a fold is not "leaving", so "Save automatically" doesn't save then;
- 04 SH-11: the confirmation and the copy's name are kept inside the recovered folder, and the name
  is the one the copy had when it was saved.

**Spec changes, cycle 47 (the lead's decisions on the reviewer's read of cycle 46, rq-51b4b6bba29a):**
- rule 4 and WO-11's integration round: `docs-trash/` keeps a folder that may hold an unfinished save,
  except one with the confirmed Remove's intact mark;
- F-70, 04's "Failed" row and the fix round's test: one reason for a changed file and for "can't
  tell", "Not saved: the file may have changed elsewhere";
- 04 SH-11 and the fix round's test: the confirmed copy and its name are remembered after a restart.

**Spec changes, cycle 46 (the lead's decisions on the architect's second read of WO-11, rq-9f47c4976a52):**
- 04 SH-11 and rule 4: a recovered entry with an untrusted ledger or a damaged note offers Remove once
  a Save a copy is confirmed intact; a protected recovered copy asks for the password (D-01);
- F-70 and 04's status line: an automatic save that doesn't end in "saved" says "Not saved: *reason*",
  with no dialog and no timer retry;
- F-72 and 04 D-03: Discard in the changed form reopens from the user's file as it is now;
- F-72 and its audit row: a warning counts only when shown after the draft's last change, and a
  saved draft forgets its record (MAJ-1);
- rule 4 and the plan: the sweep also empties `edit-ledger-trash/`;
- WO-11's fix round (MAJ-1, the way out, the automatic save's line, 04's words) and the next
  recovery order after WO-13 (the password, D-03's Discard).

**Spec changes, cycle 45 (the lead's decisions on rq-d2d28e4c00b0):**
- 04 D-17, F-70, 05 and WO-2's follow-up: both restore-unavailable reasons end with "Save a copy
  keeps your work."; Finish saving is not offered when the backup is missing or doesn't match, so
  never while Restore is unavailable (builder-2's text-and-test follow-up);
- 04 D-17, F-70, 05 and the plan: the can't-confirm case is "the file is there but can't be read".

**Spec changes, cycle 44 (the lead's decisions on design round 5's review tk-5e71b2ab6cfe, and cycle 43's nits in rq-f210a6c71b57):**
- F-55: the Open Sans fallback covers Latin, Cyrillic and Greek;
- 04 "System bars and insets": page text never stays under a bar; Fit width fits the safe width; the
  recovery dialogs are never taller than the window and scroll, with their buttons in view;
- 04 "Opened from the kept new version": the hint's body for both cases; 04 "Loading": the copy
  card's title ("Copying from *provider*", else "Copying to this phone");
- WO-2's follow-up: D-17's "can't confirm" form stays its own form (builder-2);
- F-87, OD-18, S-09 and WO-14: the source link is the organisation's address from the start;
  OD-32's "What it changes";
- WO-5: the look where the spec is silent is the design system's.

**Spec changes, cycle 43 (the operator's decisions of 2026-11-14):**
- OD-31: the application ID is decided; OD-32: the app is looked after together; OD-18: the
  repository moves to `TwoRabbitsSoftware/foldmark` before it goes public.

**Spec changes, cycle 42 (the lead's decisions on rq-9c9775348a6e):**
- §5 step 4 rule 4 and WO-10's follow-up: the retirement writes the "retired" note first, then
  removes the entries, then clears the folder; the clearing deletes the note last; a kill hook
  between each step;
- 04 SH-11, rule 4, its audit row, WO-11 Do 6 and Test 6: a recovered folder with unsaved changes is
  shown as "recovered, with unsaved changes", its Save a copy applies them (F-70's path), and its
  Remove names them; a folder whose journal names its file is an ordinary unfinished entry;
- SH-11: "nothing names it" in rule 4's words; Remove's wording ("Foldmark's copy of it").

**Spec changes, cycle 41 (the lead's decisions on rq-0f2b4857dad1):**
- §5 step 4 rule 4, its audit row, 04 SH-11 and WO-11: the sweep never deletes the app's only copy of
  a file. The retirement writes a "retired" note before it clears the folder; the sweep removes only
  folders with that note; every other folder that nothing names is kept, and shown on Home as a
  recovered entry when it has a working copy;
- rule 4 and its row: "no registry entry file names it, readable or not";
- F-03 and the duplicate-repair row: a document open in a window, or the remembered one, is never
  retired by the repair;
- WO-10's follow-up: the kept-grant test uses the real grants, not `FakeGrants`; the note's tests.

**Spec changes, cycle 40 (the lead's decisions on rq-5026acc016d4):**
- F-03 and §5's audit row: a retired document's grant is kept when it is the grant of the file the
  moved document now uses;
- F-03, SH-11, D-17 and §5's row: the refusal is only for a Find file that would move a document; a
  Home entry with nothing unfinished moves nothing and opens the picked file's own document;
- §5 step 4 rule 4 and a new audit row: a document folder that no registry entry names is removed only
  when it provably holds nothing; the retirement clears the retired folder at once (WO-10's follow-up),
  and WO-11's sweep is the safety net;
- F-03 and a new audit row: two documents naming one file after a kill are put right at the next Find
  file or Home refresh (WO-10's follow-up);
- WO-10's follow-up: the "unfinished" check needs no registry entry.

**Spec changes, cycle 39 (the reviewer's nits on cycle 38, rq-c316886df12a):**
- F-03, SH-11 and D-17: Find file is also refused over a save note that can't be read (anything that
  makes Home show the document as unfinished);
- F-03 and F-92 (v2): a document open in a window is never retired; Find file asks to close it first;
- WO-10's follow-up: "clean" is decided at the action, with the list's `WorkProbe`, plus a test.

**Spec changes, cycle 38 (the lead's decisions, from rq-425c3fd1fe1a, rq-07e923e1d116 and rq-9e694dc57e88):**
- F-03, 04 SH-11 and D-17, §5's audit table: one document per file at Find file (retire a clean one,
  refuse over unfinished work, Home opens by document); builder-2's follow-up in WO-10;
- WO-7's last round: the viewer restores only after its own top and height have settled, with (b);
- §3 and 04 "Reading place": the text at the top of the page area stays the same, the centre point
  moves by *h*/2, and the start or end of the document can stop the move.

**Spec changes, cycle 37 (the lead's decisions, from rq-5a289383e4b5 and rq-a453624611e1):**
- technical-approach §3 and 04 "Reading place": something above the pages never changes which
  text the reader is at; a place is restored only after what sits above is laid out; owners WO-7's
  last round (option (b)), WO-8 (the general rule) and WO-5 (the top bar);
- F-73 and SH-05: Share while read-only ("with changes" unavailable, with the reason); F-73: how
  the temporary copies are removed, normally within a day; 04 SH-11: Home's Share; WO-12's
  follow-up for builder-2 (read-only, and Foldmark left out of its own share sheet).

**Spec changes, cycle 36 (the lead's batched notes, from rq-7e134b3f4020 and rq-bc60a7cc55d9):**
- plan §5: a real touch for every tappable control (a coordinate input or a real gesture, not
  only a semantic click);
- 04, "System bars and insets": every control stays clear of all system bars and cutouts, edge to
  edge; builder-1 checks the navigation bar in WO-8's follow-up;
- §4 "Page shape": the 200,000 px cap is on the layout box's height;
- 04 and §4: a lasting "Read-only" sign in the top bar after the note is dismissed; owner WO-5.

**Spec changes, cycle 35 (from the architect's WO-7 read rq-9b77c6dd025a):**
- technical-approach §4, "Page shape": the 200,000 px cap on a page's layout box (Compose's
  262,143 px limit), beside the 1/50 to 50 clamp;
- 04, Loading: "Opening…" and "Loading *N* pages" are indeterminate (the engine gives no
  progress while it opens); Repaired file: "Learn more" has no target until Help (WO-14);
- 04 and §4: **notices never cover page text**: the page list starts below a shown notice, and
  the read-only note can be dismissed (builder-1 fixes the code, a WO-7 follow-up).

**Spec changes, cycle 34 (the lead's decisions on the reviewer's cycle-33 review, rq-1fd1d88472ee):**
- §4, next to the cycle-24 rule (MIN-1): no working copy is made or recorded while the ledger has
  entries or marks and no readable copy, read-only or not, until D-03, with the reviewer's walk
  as the reason; a Save's own swap records its covered seq, never 0; WO-2 step 8 gets the test;
- WO-2 step 8 (NIT-1): the untrusted-state test also checks that a Discard leaves the journal
  unchanged.

**Spec changes, cycle 33 (the lead's decisions on the architect's `m1c-ledger-fixes` read,
rq-fa0be3ae60e0):**
- §4, the ledger and the read-only paragraph (MIN-1): an untrusted ledger state (unreadable, or
  an unknown header) means the marks are unknown: `openBase()` answers `PickedFileReadOnly`,
  `writeState` refuses, a Discard drops nothing and doesn't end read-only, and it stays read-only
  until WO-11;
- §4, the missing-copy paragraph (NIT-1, corrected in round 2 from the reviewer's MAJ-1 in
  rq-fe719e5ca0b7): it stays read-only until WO-11, apart from a Discard after which no entry is
  left after `min(base, max(saved, pending))`, with the reviewer's walk as the reason;
- round 2: both fixes (the untrusted state and the Discard floor) are builder-2's, in WO-2's
  final round (step 8), not builder-1's in WO-3's closing step;
- round 3 (the reviewer's rq-a125ed3ba235): a state line that can't be parsed also means the
  marks are unknown (MIN-1); §5 rule 3's registry correction never comes from an untrusted
  ledger state (MIN-2); both are builder-2's, in WO-2 step 8.

**Spec changes, cycle 32 (the lead's decisions on the reviewer's cycle-31 review, rq-08788ebef400):**
- §5 step 3.4 (MIN-1): no build that writes a save journal without `format=2` ships; a release
  check in WO-2 step 8 and §9;
- §4, §5 rule 1 and 04 (MIN-2): start-up Match stays off while read-only; a user's file that
  reads back as the new version gets D-17's read-only copy-finished situation and the status
  "Your file holds the new version", never "may be incomplete"; WO-2 step 8 has its test.

**Spec changes, cycle 31 (the lead's decisions on the architect's WO-2 integration read,
rq-ddb1ee1f0cb0):**
- §5 step 3.4 and rule 0: the journal's format number `format=2` (in `meta.kv` too); a
  `journal.kv` with a missing or unknown format is "can't tell"; a cut temp means nothing is
  pending, and only a complete temp with an unknown format is "can't tell";
- §4 and §5 rule 1: a read-only open (a missing copy included) keeps step 4, the status line and
  D-17's read-only form (MIN-2, the code changes); MIN-5's code follows the spec;
- §5 rule 0: Remove also clears unnamed older `work-s*` files (NIT-2), and can't-tell while
  read-only stays until WO-11; 04: the "Save isn't available" line and can't-tell's read-only form;
- WO-2 step 8: `openBase()` is the one decision for "open read-only" (LOW-1), and the cycle-31
  tests.

**Spec changes, cycle 30 (from the reviewer's cycle 28/29 review, rq-8b19ac147edf):**
- §5 step 4 rule 0: a failed journal write removes its temp only before any rename, and the
  temp stays once the fallback has deleted `journal.kv` (MIN-1); "parses fully" needs the end
  marker `end=1`, which the code doesn't have yet, a WO-2 open item (NIT-1);
- §5 and 04: can't-tell's Remove dialog names the newer version, the backup of the old version
  and a possibly incomplete file, and the confirmed copy and the working copy keep the newest
  complete version (MIN-2); WO-2 step 8 gets the three tests.

**Spec changes, cycle 29 (from the reviewer's WO-2 round-3 delta review, rq-4b293654f3f9):**
- §5 step 4 rule 0 refined (MAJ-B): a damaged `journal.kv` is "can't tell"; a fully parsing
  `journal.kv.tmp` with no `journal.kv` is the journal; one that doesn't parse means nothing is
  pending; a failed write removes its temp; Remove is the way out of "can't tell" (also in 04);
- §5 (MAJ-A): a failed save's clean-up never deletes the session's or the registry's working copy
  or the ledger's address, and goes through the guarded delete; new audit rows;
- MIN-B (a kill between the journal and meta finished as a refused write, no Restore), MIN-C (the
  refused-write clean-up's `resolved` mark first), MIN-D (the put-back skipped only when the file
  was never touched); all in WO-2 step 8, as builder-2's integration round, part 2;
- round 2 (the reviewer's cycle-28 review, rq-d154b1a70fb3): 04's long reason for `BackupMissing`
  (MIN-2, with the `strings.xml` note in WO-2 step 8); D-17 isn't shown for a kill between the
  journal and meta (MIN-1); the refused write's audit row has the `resolved` mark (NIT-1).

**Spec changes, cycle 28 (from WO-2 round 3 at `d5072fc1` and the reviewer's rq-12d74a63ddd9):**
- §5 steps 3.4 to 4 and the audit table: the journal before `meta.kv`; the put-back's `resolved`
  mark, finished at start (`PutBackFinished`); Finish saving needs an intact backup
  (`BackupMissing`); the can't-tell dialog for an unreadable journal; the read-back's quiet time;
  a write refused before any byte gives Save a copy, with no S1 and no D-17;
- 04: the new reasons, the "Can't tell" status and D-17's can't-tell form; D-17 while read-only
  offers no action that swaps or writes;
- WO-2 step 8: INT-C's test says "when no held entry is left", and D-17 while read-only has its
  test.

**Interface changes, cycle 27 (the lead's decisions, from the reviewer's WO-3 delta review,
rq-d1c1634dfc00):**
- **No swap while read-only** (MAJ-2; it replaces cycle 26's INT-B): `swapBase` is refused with
  `DocumentReadOnlyException` and nothing moves; `data/files` never makes or records a working copy
  while read-only; `data/save` (manual and automatic) treats the refusal as "Save isn't
  available", with no mark, no swap, no backup or journal, and no retry;
- **MIN-1:** the load-time repair never overwrites a real state file with defaults; **MIN-3:** an
  engine death during the open's replay retries once before read-only;
- **WO-3's follow-up** (`m1c-ledger-fixes`, builder-1) is WO-3's step 10; it builds MAJ-1 (= the
  architect's LOW-1), MAJ-2, INT-A and MIN-1 to MIN-3;
- **round 2** (the reviewer's rq-a2d1436d6bf5 on cycle 26): no new working copy is made or
  recorded while the copy is missing (or marks without an address), and the document reads from
  the picked file until WO-11's D-03; the leftovers sweep (rule 4) runs only when the document
  is not read-only; a Discard ends read-only only when no held entry is left, and in M1 a
  missing-copy document stays read-only until WO-11.

**Interface changes, cycle 26 (the lead's decisions, from the WO-2 reads, the WO-4 review and the
cycle-25 review):**
- **`EditLedger.workingCopy(): File?`** is a lead-approved additive change; `FileEditLedger`
  already has it, and WO-2's integration round wires it in;
- **WO-2's departures (a) to (e)** are written into technical-approach §4 and §5, the audit table
  and 04; the start-up leftovers rule is in §5 step 4, with rule 0 (an unreadable journal or a
  leftover `journal.kv.tmp` means "a save may be pending");
- **read-only:** a read-only session's reload reopens unreplayed and stays read-only; a Discard
  while read-only ends it; otherwise read-only lasts until WO-11;
- **WO-2's integration round** is its step 8;
- **round 2:** the held entries of a document read-only because its copy is gone are the ones
  after `max(saved, pending)`, and WO-2's step 8 carries INT-A (`openBase()` with marks but no
  address), INT-B (swaps while read-only; replaced in cycle 27 by "no swap while read-only") and
  INT-C (Discard through `session.discardUnsaved()`),
  each with its test, as `core/session` edits builder-2 makes with the lead's approval.

**Interface changes, cycle 25 (the lead's decisions, from the reviewer's rq-ddb39ea00466 and
rq-3d5b1a2b1980):**
- **MAJ-1, the interim replay rule until WO-11 builds D-03:** every open replays the journal
  silently; a replay that fails at open opens the file again, unreplayed and **read-only**, with
  a short note, and keeps the journal. Read-only: the session refuses `applyEdit` and
  `writeNewVersion`. **With D-03 (WO-11),** cycle 23's opt-in rule applies, and a fresh open's
  held entries keep the document read-only until D-03 is answered; a reload or a swap doesn't
  replay them;
- **NIT-1, the changed-elsewhere record:** after WO-2, the registry's record of the user's file
  or `openRecord()`; before WO-2 there is no check;
- **NIT-2, a Discard waits for the whole save** (write, Match and swap): `saveInProgress` plus
  the write wait in M1; WO-11 adds a "save running" signal for automatic saves;
- **NIT-1 (cycle 24), a missing working copy:** never a silent fall-back to the user's file; in
  the interim, the user's file unreplayed and read-only with the note, the journal kept;
- **NIT-2 (cycle 24):** in every journal rewrite, the newest seq is persisted before the journal
  rename.

**Interface changes, cycle 24 (the lead's decisions, from the reviewer's WO-3 deep read,
rq-2f3f4b0d83a0):**
- **MIN-3 (a), a WO-2 rule:** when `data/files` or `data/save` makes a working copy, it is recorded in the edit ledger (`commitSwap(copy, 0, false)`, or an address-only ledger call) before any edit or write uses it. A reopen uses the ledger's working copy, never the user's
  file, whenever the ledger has entries or marks;
- **MIN-1:** a failed `append` truncates the journal back to its length before the write; if that
  fails, the ledger refuses appends until a rewrite from memory succeeds; `discardUnsaved`
  rewrites first and changes memory only after the rename;
- **MIN-2:** when the journal write fails after the edit was applied, the document is reopened
  from its journal while the reload lock is still held, so no write queued on that lock can save
  the unjournaled edit;
- **NIT-2:** an automatic save's pause lasts as long as the write (WO-11, F-70).

**Interface changes, cycle 23 (the lead's decisions, from the architect's second read of WO-3,
rq-e38ebaf514c1):**
- **MIN-2, Discard:** `discardUnsaved()` drops the entries after the latest of the base mark, the saved mark and the "saved but not swapped" mark;
- **LOW-1:** a seq is never used again (monotonic, persisted when the journal is rewritten), and
  a Discard waits for a running save, as editing does for a manual Save;
- **LOW-2:** Restore's `discardUpTo` gets `lastSeq`, so every newer change goes;
- **LOW-3:** a full rewrite also when this document was already written once and not reopened
  (for example after a failed swap);
- **LEAD-1:** `addHighlight(handle, page, quads, colorArgb)` is approved (q-cfb80600ef4d) and is
  in the listing;
- **MIN-1, replay at open is opt-in:** returning from recent apps after Android closed the app
  (Flow 11 step 2) replays silently; a fresh open (the picker, "Open with") leaves the entries
  unreplayed and counted, so D-03 can ask (WO-11), and never replays onto a file that changed
  elsewhere. (Cycle 25: this takes effect with D-03 in WO-11; until then the interim rule applies.)

**Interface changes, cycle 22 (the lead's decisions, from the reviewer's rq-efc45823807a):**
- **MIN-1, the seq a save covers, for every save:** the session's `writeNewVersion` takes the
  snapshot and the seq it covers **together, under the reload lock**, and **returns that seq**;
  `data/save` uses it for both `markSavedNotSwapped` and `swapBase`, manual or automatic.
  `applyEdit` also **re-checks `saveInProgress` under the reload lock**. WO-3 builds both; WO-2
  uses the returned seq; WO-11 follows the general rule. The new return shape is builder-1's,
  told to builder-2 when it lands;
- **NIT-1:** `EditLedger` lives in `core/session`, which is not frozen, so
  `discardUpTo(seq, restoredRecord)` is **declared by WO-1 round 11 in `core/session`**, not "in
  the frozen interface".

**Interface changes, cycle 21 round 2 (the lead's decisions, from builder-2's second read of
WO-1 at c81807f4, rq-c2ca7c9f89c8; builder-1 builds them in WO-1 round 11):**
- **R1:** `discardUpTo(seq: Long, restoredRecord: OpenRecord)` is **declared by WO-1 round 11 in
  `core/session`**, no longer an additive change WO-3 makes;
- **L2:** `applyEdit` waits for `awaitNoSave()` before applying (outside the reload lock), so
  "editing waits during a manual Save" is enforced in one place;
- **L3:** if no `reloadHook` is set, `swapBase` skips the replay but still moves the base mark;
- **L1, for WO-11:** an automatic save takes the seq its mark covers **atomically with the
  snapshot the write uses** (for example, `writeNewVersion` returns the seq it covers); since
  cycle 22 this is the rule for every save.

**Interface changes, cycle 20 (the lead's decisions, from the reviewer's rq-75cf1a3f9423):**
- **MIN-1, which file the Restore swap opens:** a **new private working copy made from the
  restored original** (the user's file, read back and confirmed), **never the backup itself**;
  `commitSwap` records it with `baseUpToSeq` 0 and `promoteSaved` false. Only then are the
  backup, the journal and the kept new version deleted;
- **NIT-1, the record after a Restore:** the open-time record becomes the restored original's,
  from its confirming read-back, written in the same step as the ledger reset:
  **`discardUpTo(seq, restoredRecord)`**; since cycle 21 round 2 it is declared by WO-1 round 11
  in `core/session`, not a later WO-3 addition.

**Interface changes, cycle 19 (the lead's decisions, from the reviewer's merge-candidate read
of WO-1, rq-d595194e67e7; builder-1 builds them in WO-1 round 10):**
- **MAJ-1, one commit:** the swap commits through **one ledger call,
  `commitSwap(newWorkingCopy, baseUpToSeq, promoteSaved)`**, persisted as the new address plus
  the base mark plus (if promoted) the saved mark **in one rename**. The order: second handle,
  replay the entries after `baseUpToSeq` (`entriesAfter`, no mark moved), `commitSwap`,
  switch; **the commit and the switch are not cancellable**. It replaces the swap's separate
  mark moves;
- **a failed swap replay moves nothing and keeps the old document showing**; a failing
  **reload** hook still ends Failed;
- **MIN-1, edits pause during a swap:** edits go through a session call that waits while a
  swap or a reload holds the lock and then applies to the live handle, so an automatic save
  pauses editing briefly while writing the new version **and** while swapping;
- **NIT-1, one discard:** `discardUnsaved()` drops the entries after **the latest of the base mark, the saved mark and the "saved but not swapped" mark**
  (the pending mark added in cycle 23), covering D-11 with or without a pending save; cycle 18's
  `discardAfterBase()` is dropped.

`writeNewVersion` takes `pendingFile`, the private file, never the user's file (in the spec,
"target" means the user's file). **`Quad`, `DocumentId` and the other shared value types are
defined in `core/model`**, and **`engine/api` depends on `core/model`**, never the other way
round (NIT-A). **The stubs (NIT-C):** so that WO-1 compiles, the interface commit gives
`writeNewVersion` and `wordAt` a stub in `engine/mupdf` that throws a clearly named
`NotImplementedYet("writeNewVersion: WO-3")` error. **A stub is not an implementation**: no
test may count it as done, and WO-3 replaces both. The **edit journal** and the **save journal** are separate
types with separate owners. The fields are this plan's proposal; builder-1 may adjust them in the
interface commit, and the lead's merge of that commit fixes them.

### WO-1 M1a: project, engine process and tiles (builder-1)

- **Goal:** the project that everything else builds on. It has the module layout of §4, the
  engine in its own process, and a document drawn in tiles. It sets the patterns later work
  copies.
- **Branch:** `build/m1a-skeleton/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: deep`. The lead adds the policy pin.
- **Shared paths:** this task creates the build files and the two shared modules. This work
  order is the lead's approval for creating them, and **for `scripts/**`, including
  `check-pdf.ps1`**, and **for empty stub modules in builder-2's folders** (`data/*`,
  `feature/home`, `feature/recovery`, `feature/settings`, `feature/sign`, `ui/design` outside
  the theme of step 9); builder-2 owns them from then on. Later changes follow §4.
- **The spike code** (check M10, check M9, A1) is **copied in**, not merged: `spike/engine` is
  never merged into `main`.
- **Read first:** technical-approach §4; lesson
  `process/engine-process-binder-death-and-tile-transfer`.
- **Do:**
  1. **Create the Gradle project.** Use `tools\gradle-9.9.1\bin\gradle.bat wrapper` for the
     Gradle 9.9.1 wrapper, with JDK 21 and technical-approach §1:
     - AGP 9.5.1, compileSdk 37, targetSdk 36, minSdk 29;
     - Compose BOM 2026.09.00, `activity-compose` 1.13.0, Material 3 adaptive 1.3.0,
       `androidx.window` 1.5.1;
     - MuPDF `com.artifex.mupdf:fitz` 1.28.5, with its SHA-256 in Gradle's dependency
       verification.
  2. **Set the app's identity:**
     - `applicationId` `com.tworabbitssoftware.foldmark` (DECIDED, OD-31; it may not change after the first upload);
     - app name "Foldmark";
     - `abiFilters` `arm64-v8a` and `x86_64`;
     - no `INTERNET` and no storage permission.
  3. **Create every module** in §4, with its `namespace`. Modules outside this task get a stub.
     `data/files` gets only a minimal "pick a file" call, which WO-2 replaces.
  4. **The engine:**
     - `engine/api`: open from a file descriptor, returning `OpenResult` with
       **`wasRepaired`** (true when MuPDF had to repair the file; WO-2 uses it, MAJ-1), page
       count and size, render a tile, close;
     - `engine/mupdf`: a bound service in the `:engine` process (`android:process=":engine"`),
       with one thread for all MuPDF calls, built from the check M10 spike code;
     - the app passes a seekable `ParcelFileDescriptor`, never a `content://` URI;
     - **scripts off (check M9), built here:** `disableJs()` after every open; the `enableJs`
       ban in `check.ps1`; an instrumented test that opens `js-form.pdf` and shows its field
       value unchanged after opening and drawing.
  5. **`core/session`:** the process-level session (one per window) holding the engine handle
     and the place (page, centre as two fractions, zoom as a fraction of fit width). A small
     note is saved in `onStop`. An engine restart shows "Reloading document" and returns to the
     same page.
  6. **`feature/viewer`:**
     - continuous vertical pages drawn in 512-pixel tiles;
     - the picture-cache budget (4 screens, capped at 128 MB, dropped on
       `TRIM_MEMORY_UI_HIDDEN`);
     - the MuPDF native-cache budget near 100 MB (ESTIMATE).

     Pinch-zoom can wait for M2; fit width is enough here.
  7. **The gate scripts** of §6, and the test PDFs from `spikes/testdata/` (branch
     `spike/engine`) in `testing/fixtures`. The scripts find qpdf and Poppler on `PATH`, then in
     `FOLDMARK_TOOLS_DIR`, then in `<clone>\..\..\tools`, and stop with a clear message naming a
     tool that none of them has (§6).
  8. **The licence:** a root `LICENSE` file with the GNU AGPL 3.0 text, and
     `SPDX-License-Identifier: AGPL-3.0-or-later` at the top of every source file (OD-19).
  9. **The minimal theme in `ui/design`** (the lead's decision), from the design's round-3
     `tokens.json` (read as data; nothing in the design package is run): **Ink, light and
     dark**; the type values (design-handoff §6); and the easing constants (decelerate in,
     accelerate out, standard). M6 adds the other colour themes, Match wallpaper and theme
     switching.
 10. **A lint baseline** (`lint-baseline.xml` per module) committed with the project.
 11. **The interface commit** above, as the last commit of this work order.
- **Tests:**
  - **instrumented, on `pdf-phone` and `pdf-phone-api29`:** open a fixture; page 1's tiles are
    drawn (not blank); the page count is right; a damaged fixture opens with `wasRepaired`
    true; `js-form.pdf`'s field is unchanged; killing the `:engine` process returns to the
    same page. **On Android 10, kill `:engine` from inside the test** with
    `Process.killProcess(pid)` (same app user), or with `adb root` if the image allows it. The
    kill must hit a render that is still running (a short render finishes before the kill);
  - **unit:** the session keeps the place when the Activity is rebuilt.
- **Done when:**
  - §5 is complete;
  - `check.ps1` passes, with only the two ABIs, 16 KB alignment, no `INTERNET` and no
    `enableJs`;
  - the interface commit is separate, types only, and listed in the reply;
  - the first-page time is recorded, next to A1's 21 ms in the app process;
  - the reply lists the module tree.
- **Not in this task:**
  - real file access and share (WO-2);
  - saving (WO-2);
  - highlight, fold tests and process-death restore (WO-3).

### WO-2 M1b: file access and Save under INV-1 (builder-2)

- **Goal:** open files the way users do, and save them without ever losing the only complete
  version. Built from the P3e spike code, with the INV-1 rules of technical-approach §5.
- **Branch:** `build/m1b-files-save/builder-2`, from `main` after WO-1.
- **Profile:** `done-profile: feature, risk: high, review: deep`.
- **When:** P3e is KEPT (`a56c209e`), so WO-2 waits **only for WO-1's merge**.
- **Read also:** `spike-platform.md` Part M0 (P3e's rows R0 to R8 and its `SaveV2` design, in
  which a deletion needs a proof that the original was confirmed intact); and no
  `InputStream.readNBytes(byte[], int, int)` on Android 10 (technical-approach §7).
- **Shared paths:** none to change. WO-2 builds on WO-1's frozen interface commit
  (`SaveState`, `SaveJournalEntry`, `writeNewVersion(pendingFile)`, `OpenResult.wasRepaired`,
  `WriteFailedException`) and on the session's `swapBase`, `reloads` and `wasRepaired` (WO-1
  round 5; §11, cycle 13 round 2).
- **Read first:**
  - technical-approach §5 in full (INV-1 and the audit table);
  - F-70, F-71, F-72;
  - the P3e and B1 code on `spike/platform`;
  - lesson `process/saf-w-mode-does-not-truncate-and-readback-races`.
- **Do:**
  1. **`data/files`:**
     - Open file through `ACTION_OPEN_DOCUMENT` with a persistable grant;
     - "Open with" and share, copied on arrival;
     - non-seekable files copied first;
     - the working copy, **recorded in the edit ledger when it is made** (`commitSwap(copy, 0,
       false)`, or an address-only ledger call), before any edit or write uses it; a reopen uses
       the ledger's working copy, never the user's file, whenever the ledger has entries or
       marks (technical-approach §4, cycle 24);
     - everything in the app's files folder, never its cache.
  2. **`testing/fakeprovider`**, copied from B1 and P3e, with these modes (B1's names) and
     this expected outcome for each [SP Test 3]:
     - `normal`: saved; the read-back matches;
     - `w-no-trunc`: saved with `"wt"`; a shorter file leaves no old bytes at the end;
     - `readonly`: nothing is attempted; Save becomes Save a copy (D-05);
     - `refuse-wt`: saved through `"w"` plus an explicit truncate; the read-back matches;
     - `stubborn`: the read-back fails; the backup is put back and confirmed; "Couldn't save
       over this file. Your original is back…";
     - `stubborn-bigger`: saved (a bigger file needs no truncate);
     - `no-seek`: the file is copied into private storage first and opens;
     - `slow`: the patient read-back waits; saved, with "Checking the saved file…" shown;
     - **for P3b**, two new modes: `no-size-no-mtime` (the checksum fallback, or D-07's
       "can't tell" form) and `replaced` (another app's version: D-07 before anything is
       written).
  3. **`data/save`** (technical-approach §5):
     - **step 1, low storage:** before the copy, check that about **twice the file's size** is
       free (the pending new version plus the backup). Otherwise show the **Low storage**
       state (how much space is needed; reading continues; Save a copy offered), and start
       nothing;
     - **step 3.1, writable?** If the provider can't write (`FLAG_SUPPORTS_WRITE` off), or
       **the session's `wasRepaired` is true** (from `OpenResult.Opened`, set again on every
       reload; §11, cycle 13), never save over the file: Save becomes **Save a
       copy**, through D-05, with the repaired warning for a repaired file;
     - steps 3.3 to 3.7: the backup, the journal written with a rename, `"wt"` (else `"w"` plus
       an explicit truncate, never plain `"w"`), the patient read-back, the put-back and S1;
     - step 4: repair at the next start, with a read-back;
     - Restore, both branches;
     - "never a new backup while a save is pending";
     - Save a copy during a pending save, which deletes nothing;
     - the changed-elsewhere check with the prefix rule (**P3b: KEPT**, so no fallback is
       needed);
     - **the base swap** (§11, cycle 13 round 2, A): after step 3.7's Match, the confirmed
       pending file becomes the new working copy and the session's `swapBase` switches to it;
       if the swap fails, the old document stays and the next save counts as a full rewrite.
       The address, the old handle's close and the edit journal's saved mark change **as one
       step** (cycle 14); the mark itself is WO-3's;
     - **the edit ledger** (§11, cycle 16): at Match, `data/save` calls
       `edits.markSavedNotSwapped(upToSeq = the seq the session's writeNewVersion returned,
       OpenRecord)`, then `swapBase(newSource, newWorkingCopy, baseUpToSeq = the same seq)`
       (cycle 22: **the returned seq, for every save**, never `lastSeq` read separately). After **Later or S1** the
       base becomes the kept new version through a swap that **moves the base mark only and
       marks nothing saved**, and the status line follows the save journal. **It sets the
       save-in-progress flag from the tap on Save until Saved or Failed**, so editing waits.
       The change count comes from `edits.unsavedCount`. **D-11 and D-02 call
       `edits.discardUnsaved()`, with or without a pending save**: it drops the entries after
       the latest of the base mark, the saved mark and the "saved but not swapped" mark (cycles 19 and 23), and **waits for a running save**
       (cycle 23), the whole save: the write, Match and the swap (cycle 25). **A read-only session
       refuses `writeNewVersion`** (cycle 25: a replay that failed at open, or a missing working
       copy), so Save is off there. **The changed-elsewhere
       check and start-up read the open-time record from `edits.openRecord()`**, and fall back
       to the registry's record when it is null (M1). **Start-up recovery gets each document's
       ledger from `EditLedgers.forDocument(id)`** before any session exists (M3). **Restore calls
       the ledger reset** once the restored original is confirmed intact as the old version,
       before the save journal goes (cycle 17), **in this order with a document open: confirm,
       `discardUpTo(seq = lastSeq, restoredRecord)` (cycle 23: every newer change goes) with the
       restored original's record from its
       confirming read-back (cycle 20), `swapBase` to a new private working copy made from the
       restored original, never the backup itself (cycle 20), with `baseUpToSeq` 0,
       `pagesChanged`, and only then delete the backup, the journal and the kept new version**
       (cycle 18, L2). WO-2 tests against a fake
       ledger;
     - **at Match, the mark and the new open-time record first** (cycle 15, from the
       reviewer's MIN-1 and NIT-1): `data/save` calls the session to write the mark "saved but
       not swapped" for the entries up to this save, **with the saved file's size, modified
       time and checksum as the new open-time record, in the same rename**, and only **then**
       deletes the backup, the save journal and the earlier pending files. So the next save
       doesn't see the app's own save as changed elsewhere (no false D-07);
     - **one writer** (D): `data/save` is the only caller of `writeNewVersion` and runs the
       saves of each document one at a time. Save doesn't start while a reload or its replay
       is running (the session's `reloads`, B), and a write that ran across a reload is thrown
       away;
     - **`WriteFailedException`** (C): each `WriteFailure` maps to a Save failed reason (04),
       `NoSpace` to "Not enough space to save"; WO-2 proposes the words for the others;
     - **`SaveStatus`** (E): a sealed type in `data/save` for the screens, mapped from
       `SaveState` and `PendingState`;
     - **the checksum hardening** (the lead's decision, cycle 10): take the checksum at open
       while the working copy is made, and compare it with the backup's checksum in step 3.4,
       before the journal and before the destination is touched. A same-size, same-time
       replacement then shows D-07. With no open-time checksum, size and time decide, and with
       neither, D-07's "can't tell" form.
  4. **`feature/recovery`:**
     - the save status line and the tonal Save button;
     - "Wait for the save to finish", from the tap on Save until Saved or Failed (the session's
       save-in-progress flag, cycle 16);
     - D-17 in all its forms, including "copy started" and "Not available"; in "Restore
       failed", **Save a copy…** is the default button, then Try again and Cancel (R3-1,
       decided);
     - the S1 message;
     - D-07 (normal, "can't tell" and Restore forms);
     - D-02;
     - **D-11 Discard changes** (behind SH-04's "Discard changes" row, step 5): "Discard
       all unsaved changes? This can't be undone." Discard / Cancel, with Cancel the default;
     - D-05 with Save a copy (Downloads by default, Change opens the picker), because shared
       files are read-only.
  5. **Its SH-04 rows** (Save a copy and Discard changes): this order **contributes** them from its own module
     (`feature/recovery`) as a `DocumentMenuRow` (id, label, spoken name, enabled-with-reason, action), and
     adds them to the assembly in `:app` (its own lane). It **never edits `feature/viewer`**. If this
     order merges before WO-4 (which adds the type and the menu), it contributes the rows in a
     small follow-up in its own module once WO-4 is merged; until then the menu doesn't exist.
  6. **One identity per file** (builder-2's F5): `data/files` keeps a **file registry** that maps
     the original (its address plus its open-time record) to **one `DocumentId`**. There is **one
     working copy and one journal per file, whatever address it came through** (a document address
     or a tree address, "Recent" or "Downloads"). Re-picking a file that is already open asks the
     registry, and a file that another app changed is reloaded, never shown stale.
  7. **Test tools** (builder-2's F8; `scripts/**` is a shared path, so with the lead's approval):
     - **`scripts\android\run-instrumented.ps1`:** takes the emulator lock, checks that no team
       emulator runs and 6 GB are free, starts one headless, records its process ids, installs,
       instruments, collects the results, stops only those ids, and deletes the lock;
     - **`check-pdf.ps1 -PrefixOf <original>`:** checks that the first bytes are unchanged, which
       the incremental-save claim and the prefix rule rely on.
  8. **Test seams** (builder-2's F9):
     - **`testing/fakeprovider` is a `DocumentsProvider` in its own process** (`:provider`),
       ported from B1 and P3e, so it can model `"wt"`, write limits, no size or time, and the
       provider dying;
     - **`resetApp` wipes the save area** (working copies, journals, backups, pending files);
     - **app kills are driven from the host** (start a step, `kill -9`, restart, check; `adb
       root` on Android 10), because an instrumented test runs inside the app it would kill;
     - **the `engineFactory` and `SaveObserver` seams** in the app shell, so a test can crash at a
       chosen save step;
     - the INV-1 tests live in `app/androidTest`.
  8. **The integration round** (cycle 26; the closing step of this order, builder-2, after
     WO-3 merges):
     - merge `main`;
     - **the real ledger** (`FileEditLedgers`) in place of the stand-in;
     - **`coveredSeq`**: the seq the session's `writeNewVersion` returns, for both
       `markSavedNotSwapped` and `swapBase` (cycle 22);
     - **the read-only refusal shown as "Save is off"** (`DocumentReadOnlyException`), not as a
       failure (cycle 25);
     - **Discard waits for the whole save**, through `DocumentSession.discardUnsaved()` (cycles 23
       and 25);
     - **Restore's `discardUpTo(lastSeq, restoredRecord)`**, so every newer change goes (cycle 23);
     - **the working copy recorded in the ledger when it is made**, read back with
       `EditLedger.workingCopy()`; **a missing working copy opens read-only** (cycles 24 and 25,
       INT-1);
     - **`differs` uses the ledger's `openRecord()`** first (LOW-1);
     - **the leftovers rule** of §5 step 4, with rule 0 (an unreadable journal);
     - **three `core/session` edits builder-2 makes in this round, with the lead's approval**
       (cycle 26 round 2, from the architect's WO-3 delta read `rq-7f7f9368fdce`); **cycle 27:
       WO-3's follow-up (`m1c-ledger-fixes`, builder-1) builds INT-A, LOW-1 and the `swapBase`
       refusal in `core/session`, so this round takes them from `main` and keeps their tests in
       its run; INT-C and the `data/save` and `data/files` side stay builder-2's**:
       - **INT-A:** `openBase()` with no address but with a base, saved or pending mark
         returns `PickedFileReadOnly`: the document opens read-only and unreplayed (entries
         alone with no address is the case before any save, where the picked file is the
         right base). **Test:** a ledger with a pending mark and no address opens read-only and
         unreplayed, its journal unchanged;
       - **No swap while read-only** (cycle 27, the lead's decision; it replaces INT-B):
         `swapBase` is refused while read-only (WO-3's follow-up builds that); **`data/files`
         never makes or records a working copy while the session is read-only; `data/save`
         checks read-only before a Save, a Later or a Restore starts and treats the refusal as
         "Save isn't available": no mark, no swap, no backup or journal, and no retry**; Restore's
         `discardUpTo` runs only from its own confirmed flow. **Test:** a Later or a Restore
         while read-only is refused, and the entries stay held;
       - **INT-C:** **`discardChanges` goes through `session.discardUnsaved()`** (it waits for
         the whole save, reopens the base under the lock and keeps the read-only state right),
         never the ledger's `discardUnsaved()` plus a swap of its own. **Test:** a Discard on a
         read-only document ends the read-only state when no held entry is left, and one during
         a running save waits for it;
       - **No new working copy while the copy is missing** (cycle 27 round 2, from the
         reviewer's MAJ-1): While the document is read-only because its working copy is missing (or the ledger has marks but no address), `data/files` makes no new working copy and records none. The document reads from the picked file until WO-11's D-03 ("Restore as a copy") resolves it. **Test:** a missing copy with
         `base > saved`, opened twice: the second open is still read-only, and it shows each
         saved highlight once;
       - **LOW-1:** a document read-only because its copy is gone counts the entries after
         `max(saved, pending)` as held (technical-approach §4). **Test:** with a missing copy and
         `base > saved` (after Later), a Discard leaves the document read-only while entries
         between the saved mark and the base mark remain;
     - **D-17 while the document is read-only** (cycle 28, from the reviewer's NIT-2): no action
       that swaps or writes the open document; Finish saving, Restore the old version and Later
       are not offered; Save a copy (of the kept new version), Save the old version as a copy,
       Find file and Remove (under its own rules) stay. **Test:** D-17 on a read-only document
       shows only those actions;
     - **the engine reason's words:** "the app had to reload the file" (04), in place of "the
       document restarted";
     - **cycle 29, from the reviewer's WO-2 round-3 delta review `rq-4b293654f3f9`** (builder-2's
       integration round, part 2):
       - **MAJ-A:** a failed save's clean-up never deletes the session's or the registry's
         working copy, or the ledger's address, and every deletion goes through the guarded
         delete. **Test:** `workingCopies.set` fails after a successful swap; the new working
         copy still exists, and the next start opens it;
       - **MAJ-B, rule 0 refined:** a damaged `journal.kv` is "can't tell"; with `journal.kv`
         missing, a `journal.kv.tmp` that parses fully is the journal, and one that doesn't is a
         first write that died (nothing pending); a write that fails before any rename removes
         its temp, and once the fallback has deleted `journal.kv` the temp stays (cycle 30);
         Remove is
         the way out of "can't tell" after a confirmed Save a copy. **Tests:** ENOSPC inside the
         first journal write, then a new Save works; a complete temp is read as the journal;
         Remove ends "can't tell" only after a confirmed copy;
       - **MIN-B:** a kill between the journal and meta, with the file still the pre-copy
         version, is finished at start-up as a refused write, and Restore isn't offered;
       - **MIN-C:** the refused-write clean-up writes the `resolved` mark first; **MIN-D:** the
         put-back is skipped only when the user's file was never touched;
       - **`BackupMissing`'s long reason** (cycle 29 round 2, from the reviewer's MIN-2 in
         `rq-d154b1a70fb3`): in `feature/recovery`'s `strings.xml`, `reason_long_backup_missing`
         becomes "The backup of your original is missing, so the unfinished save can't be
         finished safely. Nothing was changed in your file now. Use Save a copy to keep your
         work.", and a second string adds ", or restore the old version" after "keep your
         work", used only when Restore is offered (the file still reads back as the old
         version). **Test:** `BackupMissing` after a copy that started shows the text without
         Restore;
       - **cycle 30, from the reviewer's cycle 28/29 review `rq-8b19ac147edf`:**
         - **open item, the journal's end marker (NIT-1):** the code at `ce98f2d1` has none.
           The journal write adds `end=1` as its last line, and a `journal.kv.tmp` counts as
           parsing fully only with it (§5 step 4, rule 0). **Test:** a temp cut at a line
           boundary after every required key, with no `journal.kv`, means nothing is pending;
         - **the temp's removal (MIN-1):** only when writing the temp failed, before any
           rename. **Test:** the fallback's second rename fails after `journal.kv` is deleted;
           the temp stays, and the next start reads it as the journal;
         - **can't-tell's Remove dialog (MIN-2):** 04's words, naming the newer version, the
           backup of the old version and a possibly incomplete file. **Test:** the dialog
           names them, and after Remove the confirmed copy and the working copy still exist;
       - **cycle 31, the lead's decisions on the architect's integration read `rq-ddb1ee1f0cb0`**
         (builder-2's integration parts 3 and 4):
         - **the journal's format number:** `format=2` as the first line after the header, in
           `journal.kv` and `meta.kv`, with `end=1` last (§5 step 3.4 and rule 0). **Tests:** a
           `journal.kv` with no or an unknown format is "can't tell"; a temp cut inside its first
           line, with no `journal.kv`, means nothing is pending; a complete temp with an unknown
           format is "can't tell"; a `meta.kv` with no format counts as no companion record;
         - **MIN-2, the code changes:** a read-only open, a missing copy included, keeps its saver
           and runs `recoverAtStart`; Match and a finished Restore answer D-17 while read-only; the
           status line and D-17's read-only form show. **Test:** a missing copy with a pending
           save after Later shows the "may be incomplete" status and D-17's read-only form;
         - **MIN-5, the code follows the spec:** a kill between the journal and meta, with the
           file untouched, is tidied at start with the `resolved` mark and
           `OriginalIntact("old")`, and no D-17. **Test:** that kill, then a start, shows no
           D-17 and leaves no save files;
         - **LOW-1, one decision for "open read-only":** `core/session`'s `openBase()` is the
           source of truth. `data/save`'s `workingCopyIsMissing` delegates to it once builder-1's
           `m1c-ledger-fixes` (INT-A) is on `main`; until then the two must agree, and a test
           runs both on the same ledgers;
         - **can't-tell while read-only** shows OK only and stays until WO-11 (04); **"Save isn't
           available"** has its line in 04's status table;
       - **cycle 32, the lead's decisions on the reviewer's cycle-31 review `rq-08788ebef400`**
         (builder-2's part 4 addendum):
         - **release check (MIN-1):** the first save-capable test or Play build already writes
           `format=2` and `end=1`; no build that writes a save journal without `format=2` ships
           (test APKs 1 and 2 have no Save). The release gate checks it on that build's APK;
         - **MIN-2, the copy-finished situation while read-only:** start-up Match stays off while
           read-only (no mark, no swap, no adoption, no deletion); when the user's file reads
           back as the new version, D-17's read-only form says "Your file holds the new version.
           It couldn't be switched to here." with only the copy-out actions, and the status line
           says "Your file holds the new version", never "may be incomplete". **Test:** a
           read-only open whose user's file is the new version shows that form and that status,
           and leaves the journal, the mark and the files unchanged;
       - **cycle 33, two `core/session` fixes for builder-2's final round** (lead-approved
         `core/session` edits; moved from WO-3's closing step in cycle 33 round 2):
         - **the untrusted ledger state** (the lead's decision on the architect's MIN-1 in
           `rq-fa0be3ae60e0`, technical-approach §4): a state file that exists but can't be
           read, has an unknown header, or has a line it can't parse (cycle 33 round 3), means
           the marks are unknown. `openBase()` answers
           `PickedFileReadOnly`; `writeState` refuses while the state is untrusted; a Discard
           drops nothing and doesn't end read-only; it stays read-only until WO-11's D-03.
           **Test:** a damaged state with journal entries and a saved file opens read-only, with
           no highlight drawn twice, **and after a Discard the journal is unchanged** (cycle 34,
           from the reviewer's NIT-1 in `rq-1fd1d88472ee`: a Discard that skipped the refused
           state write would otherwise drop every entry);
         - **the missing-copy Discard floor** (the lead's decision on the reviewer's MAJ-1 in
           `rq-fe719e5ca0b7`, §4): a Discard ends a missing-copy read-only state only when
           `entriesAfter(min(base, max(saved, pending)))` is empty afterwards; the held count
           shown stays the entries after `max(saved, pending)`. **Test:** the reviewer's walk
           (saved 1, base 1, pending 2, entries 1 to 3, a missing-copy open, Discard, an engine
           death): it stays read-only, and nothing is replayed onto the user's file;
         - **cycle 33 round 3, the reviewer's two minors in `rq-a125ed3ba235`** (builder-2, an
           add-on to the same final round):
           - **MIN-1, an unparsable state line:** `loadState` sets the state untrusted when a
             line under a good header doesn't parse (the `NumberFormatException` and short-line
             `catch` blocks), instead of skipping it. **Test:** a state with a good header and a
             damaged `base` line, a readable working copy and journal entries opens read-only,
             with no highlight drawn twice;
           - **MIN-2, no registry correction from an untrusted ledger** (§5 step 4, rule 3):
             while the ledger's state is untrusted, `data/files` leaves the registry's working
             copy as it is. **Test:** an untrusted state with a registry that names a working
             copy opens read-only, and the registry's entry is unchanged afterwards;
         - **cycle 34, no new working copy while the ledger has entries or marks and no readable
           copy, read-only or not, until D-03** (the lead's decision on the reviewer's MIN-1 in
           `rq-1fd1d88472ee`, technical-approach §4; builder-2): `data/files` makes and records
           no working copy then, so no `commitSwap(copy, 0, false)` sets the base to 0. A Save's
           own swap records its covered seq, as usual. **Test:** saved 2, base 2, entries 1 and
           2, the copy lost; after the Discard that ends read-only, there is no `commitSwap` and
           no address-only ledger call, and a reopen is still read-only with nothing replayed;
     - **the full instrumented run plus the 12 real kills on both AVDs with the real ledger.**
- **Tests (instrumented, `pdf-phone` and `pdf-phone-api29`; on Android 10 use `adb root` plus
  `kill -9`):**
  - **one test per fake-provider mode in step 2**, named after the mode, with the outcome listed
    there;
  - **one test per INV-1 audit row WO-2 owns**, named after the row (technical-approach §5):
    1. Save;
    2. Finish saving;
    3. Save a copy (unsaved, and during a pending save);
    4. Restore the old version, the untouched branch;
       - **after Restore, the change count is 0 and nothing is replayed** (the ledger reset,
         cycle 17, with the fake ledger);
    5. Restore the old version, the backup branch;
       - **after Restore, the change count is 0 and nothing is replayed** (cycle 17);
       - in both branches (rows 4 and 5): **after Restore, the session's working-copy address
         exists and is not the backup, an engine restart reopens the old version, and the next
         save shows no false D-07** (cycle 20);
    6. Restore failed;
    7. Later;
    8. **D-02 and D-11 Discard:**
        - unsaved: it asks, then drops the draft;
        - pending: it drops only the edits made after Later or S1, and the kept new version,
          the backup and the journal stay;
        - Cancel deletes nothing;
    9. closing the document;
    10. a kill, and the next start;
    11. S1;
    12. low storage during the copy;
    13. **the original is gone (the "Not available" form):** Find file; Save the new version as
        a copy; Save the old version as a copy; Remove this unfinished save, offered only after
        the read-back of **the new version's copy** confirms it **and** the user confirms.
        **`NotAvailable` is computed** (from the file being unreachable), **not stored** in the
        save journal: `PendingState` no longer has it (the lead's decision, cycle 10). Its three tests:
        - Remove is **not offered** before the new version's copy is confirmed intact;
        - Cancel in the confirmation deletes nothing (the kept new version, the backup and the
          journal stay);
        - after Remove, the new version's copy is still intact and readable (`check-pdf.ps1`
          passes on it);
  - **the step 1 and step 3.1 cases:** too little free space shows Low storage and starts
    nothing; a repaired file and a read-only file are never written, and Save becomes Save a
    copy;
  - **the base swap's audit row and the interface additions (cycle 13 round 2), with the
    stand-in engine from `testing/`:**
    - a second save after a swap starts with the first saved version's bytes, so
      `incremental` is true for the right reason;
    - an engine restart after a swap reloads the new working copy;
    - a failed swap keeps the old document open and drawing, and the next save is a full
      rewrite;
    - each `WriteFailure` shows its Save failed reason, and the changes are kept;
    - **a kill after Match, before the first swap** (cycle 24, from the reviewer's MIN-3): a new
      ledger has the working copy, and each highlight shows once;
    - **a second save right after a save shows no D-07** (the open-time record is the saved
      file's, cycle 15, read back through `edits.openRecord()`, cycle 18);
    - **D-11 during a pending save** drops only the edits made after Later or S1, and the kept
      new version, the backup and the journal stay (`discardUnsaved()` after the latest of the
      three marks, cycles 19 and 23);
    - **D-11 after a failed swap** keeps the entries up to the "saved but not swapped" mark, and
      a Discard waits for a running save (cycle 23);
    - **a failed swap replay** (fake ledger, cycle 19): nothing moves, and the old document
      keeps showing;
    - **after Later and after S1, the swap to the kept new version marks nothing saved**: the
      change count and the status line still follow the save journal (cycle 16, fake ledger);
    - **during a save the edit tools are unavailable** with "Wait for the save to finish",
      until Saved or Failed (cycle 16);
  - `check-pdf.ps1` on every file the tests leave.
  - **The INV-1 rows left for later work orders:**
    - Resolve, Save automatically, D-03's Discard, Delete all drafts, Clear recent files, Remove
      from list, the 50-entry limit, the 30-day removal, "Remember recent files" off, Share
      original: **M6**;
    - Android clearing storage when space is low: **M6** (WO-2 keeps everything in the files
      folder);
    - kept originals, Delete file, Revert, and the readers (Print, Merge, Extract): **v1**;
    - two windows on one file: **v2**;
    - uninstall: a known limit, with the Help sentence in **M6**.
- **Done when:**
  - §5 is complete, with the 13 INV-1 rows above, each with its test (row 13 with its three);
  - every fake-provider mode above passes with its listed outcome;
  - the low-storage check and the repaired-file rule pass;
  - the P3b cases pass in the product code, plus **a same-size, same-time replacement caught by
    the checksum hardening** before anything is written (the fake provider's `replaced` mode);
  - no evidence file is lost to the test runner.
- **Not in this task:**
  - recent files, Home and D-03 (M6);
  - automatic save, Share, the 30-day warning (M6).
- **Follow-up (cycle 44, the lead's decision on design round 5's review tk-5e71b2ab6cfe; builder-2):
  D-17's "can't confirm" form stays its own form** (04 D-17), **not merged with "Not available"**.
  When the file is there but can't be read (the app can't confirm the old version; cycle 45) and the
  backup can't be used, D-17
  shows Restore the old version as unavailable with "The app can't confirm that the old version is
  still intact, so it can't be restored here. Save a copy keeps your work." The
  "Not available" form is only for a file that is gone or can't be reached. **Test:** a file whose
  read fails, with a backup that can't be used: D-17 shows the can't-confirm reason, not the "Not
  available" form; a file that is gone still shows "Not available".
- **Follow-up (cycle 45, the lead's decision on the reviewer's MIN-1 in rq-d2d28e4c00b0; builder-2;
  text and tests): the restore-unavailable reasons never name a button that isn't offered.**
  Finish saving stays offered only with an intact backup (`canFinish = backupOk`, the safer side: a
  failed copy always has something to put back), so whenever Restore is unavailable, Finish saving
  is not offered either. **Both reasons end with "Save a copy keeps your work."** and no longer name
  Finish saving (04 D-17, F-70). **Tests:** in the partly-overwritten case and in
  the can't-confirm case, D-17 shows neither Restore nor Finish saving, and its reason ends with
  "Save a copy keeps your work."; with a backup that doesn't match, Finish saving is not offered.

### WO-3 M1c: highlight, fold continuity and restore after process death (builder-1)

- **Goal:** finish the slice. Add one real edit, save it through WO-2's save, and prove that
  folding and Android closing the app lose nothing.
- **Branch:** `build/m1c-highlight-continuity/builder-1`, from `main` after WO-1.
- **Profile:** `done-profile: feature, risk: high, review: deep`.
- **Shared paths:** none to change. WO-3 implements what WO-1's frozen interface commit declares
  (`writeNewVersion(pendingFile)`, `wordAt`, `EditJournalEntry`).
- **Read first:** technical-approach §3, §5 step 3.2 and §6; F-40, F-72; A1's annotation notes
  [SE §3]; lesson `process/poppler-reads-annotation-appearances`.
- **Do:**
  1. **One highlight:** a long press selects **one word** through the engine's `wordAt` call (no
     drag handles; full text selection is M3), then Highlight, in one colour, written through
     the engine with its appearance. This is a pattern for M4, not the full tool set.
  2. **The edit journal in `core/session`:** written within 2 seconds (ESTIMATE) and always in
     `onStop`, in the journal format agreed in `core/model`. **WO-3 builds the edit ledger**
     behind WO-1's stub (`DocumentSession.edits`, §11, cycle 16): `unsavedCount`, `lastSeq`,
     `markSavedNotSwapped(upToSeq, OpenRecord)` and `discardUnsaved()`, with **the two marks
     kept apart**: "in the base up to seq *X*" (a reload replays only the entries after it) and
     "saved up to seq *Y*" (not counted as unsaved). **`discardUnsaved()` drops the entries after
     the latest of the base mark, the saved mark and the "saved but not swapped" mark**, with or without a pending save (cycles 19 and
     23). **A seq is never used again**: seqs only grow, and the newest is persisted when the
     journal is rewritten (cycle 23), **first the state file with the newest seq, then the
     journal rename** (cycle 25). **A Discard waits for the whole save** (write, Match and swap):
     `saveInProgress` plus the write wait (cycle 25). **`commitSwap(
     newWorkingCopy, baseUpToSeq, promoteSaved)` writes the new address, the base mark and (if
     promoted) the saved mark in one rename**, and `entriesAfter(seq)` reads the replay without
     moving a mark (cycle 19). **Edits go through the session's edit call**, which waits while
     a swap or a reload holds the lock and then applies to the live handle (cycle 19), then
     journals with `append(op)`; **if `append` throws after a successful apply, the document is
     reopened from its journal while the reload lock is still held**, so no write queued on that
     lock can save the unjournaled edit, and the caller shows the failure (cycle 24, MIN-2).
     **A failed `append` truncates the journal back to its length before the write; if that
     fails, appends are refused until a rewrite from memory succeeds; `discardUnsaved` rewrites
     first and changes memory only after the rename** (cycle 24, MIN-1). **The reload hook gets the entries to replay**:
     `onReloaded(handle, entries)`, read with `entriesAfterBase()` or `entriesAfter(seq)`.
     **`openRecord()`** returns the record written
     with the last `markSavedNotSwapped` (null: the registry's applies), and
     **`EditLedgers.forDocument(id)`** gives the same ledger for the same id, also before any
     session exists (cycle 18, M1 to M3). **The swap completes or doesn't** once the second
     handle has opened: replay, then `commitSwap`, then the switch; the commit and the switch
     can't be cancelled (cycles 18 and 19).
     **The Restore reset** (cycle 17): once the restored
     original is confirmed intact as the old version, it drops every entry of that pending
     save up to its seq and resets both marks. **WO-3 builds `discardUpTo(seq: Long,
     restoredRecord: OpenRecord)`**, which WO-1 round 11 declares in `core/session`
     (cycle 21 round 2; cycle 22): in the same step, the restored original's record from its confirming
     read-back becomes the open-time record that `openRecord()` returns; WO-2 calls it. **The swap replays the entries after
     `baseUpToSeq` onto the new handle before it swaps**: none after a manual Save, but an
     automatic save (F-70) doesn't lock editing, so its newer entries are replayed and stay
     unsaved (cycle 17). **The seq a save covers** (cycle 22, the lead's decision from the
     reviewer's MIN-1): the session's `writeNewVersion` takes the snapshot and the seq it covers together, under the reload lock, and returns that seq; `data/save` uses that seq for both `markSavedNotSwapped` and `swapBase`,
     manual or automatic; and `applyEdit` re-checks `saveInProgress` under the reload lock and
     waits again if a manual Save started in between. **The highlight tool respects the session's
     save-in-progress flag**: editing waits from the tap on Save until Saved or Failed.
  3. **`writeNewVersion(pendingFile)`** in `engine/mupdf`: a complete file in private storage,
     for WO-2's save (§5 step 3.2): incremental when MuPDF allows it, then **reopen it to check
     it** (`WriteResult.reopenedOk`) **inside `writeNewVersion`, in the engine process, with a
     second `Document`**; the session never calls `open()` on the new file (technical-approach
     §4). WO-1 wires `writeNewVersion`'s deadline (`Deadlines.forWrite`), and WO-3 tunes it with
     the first real write. A failed write throws `WriteFailedException` with its `WriteFailure`
     (§11, cycle 13 round 2). **The full rewrite after a repair is in WO-3; redaction is
     v2.** When MuPDF refuses an incremental save, or the file was repaired
     (`OpenResult.wasRepaired`), `writeNewVersion` uses MuPDF's save **without** the incremental
     option. A repaired file still only ever goes to Save a copy (WO-2).
  4. **Fold continuity:** the place survives fold, unfold, rotation and resize, read back from
     what is drawn (technical-approach §3), with no fold animation.
  5. **Restore after process death:** the place and the highlight come back from the note and
     the journal, without a question (Flow 11 step 2). **The interim replay rule (the lead's
     decision, cycle 25, technical-approach §4): every open replays the journal silently**, a
     fresh open, "Open with" and `restoreDocument` alike. **A replay that fails at open never
     ends the open Failed**: the file is opened again, unreplayed and **read-only**, with the note
     "Earlier unsaved changes can't be shown on this file.", and the journal is kept; read-only means the session
     refuses `applyEdit` and `writeNewVersion` with a typed error, and the Highlight button is
     hidden. **A missing working copy** with entries or marks in the ledger opens the user's file
     the same way, unreplayed and read-only; with an empty ledger the user's file opens as usual.
     **The opt-in rule (cycle 23) takes effect with D-03 in WO-11; WO-3 doesn't build it.**
     Tests: a fresh open replays silently and the change count agrees with what shows; a replay
     that fails at open gives a read-only document with the note, the journal unchanged, and
     `applyEdit` and `writeNewVersion` refused; a ledger with base > 0 whose copy was deleted
     opens read-only, unreplayed, with the journal unchanged. **A read-only session's reload
     reopens unreplayed and stays read-only; a Discard (D-11) while read-only drops the entries
     after the latest mark, and ends the read-only state when no held entry is left; otherwise
     read-only lasts until WO-11; in M1 a missing-copy document stays read-only until WO-11**
     (cycles 26 and 27). Tests: an engine restart of a read-only document replays nothing and
     stays read-only; a Discard while read-only ends it when no held entry is left, and leaves
     it read-only while one is. **The document's address and its grant are
     persisted**, and after process death the Activity (coming back with saved state) reopens the
     same document from them, with the place note (the reviewer's note on WO-1).
  6. **Save a copy of a repaired file,** once WO-2 is merged: Save a copy of WO-1's damaged
     fixture passes `check-pdf.ps1`, and the original file is never written (its bytes and
     modified time are unchanged).
  7. **The end-to-end test,** once WO-2 is merged: open, highlight, Save, kill during the copy,
     D-17, Finish saving, then `check-pdf.ps1` (`qpdf --check` clean; the Poppler render shows
     the highlight).
  8. **The replay in the reload hook** (builder-2's F7, made concrete in cycle 13 round 2): the
     edit layer sets the session's reload hook, which runs after `engine.open` and before Open,
     with the new handle, and **replays the edit journal** there. **If the replay throws, the
     session ends Failed**, never a silent Open (technical-approach §4, "Engine restart"). This
     is **decided** (cycle 14, from the reviewer's MIN-2), not a choice between Failed and Open
     with a flag.
  9. **The edit journal's saved mark** (cycle 14, from the reviewer's MIN-1; **WO-3 owns it**):
     a separate record next to the edit journal in `core/session`. **It is written at step
     3.7's Match, before the save journal goes** (cycle 15, from the reviewer's MIN-1):
     `data/save` **first** writes the mark "saved but not swapped" for the entries up to this
     save, with a rename (with the new open-time record), **then** deletes the backup, the save
     journal and the earlier pending files. **The swap's rename later turns the mark into
     "saved", together with the new working-copy address, only after the swap's second handle
     opened.** The swap also moves the base mark, so the entries up to it are never replayed
     onto the new base. While marked **"saved
     but not swapped"** (between Match and the swap, and for good after a failed swap) they are
     replayed onto the old base, never offered back as unsaved by D-03, and not in the change
     count (technical-approach §4, "The base swap"). WO-3 builds the record and the session
     call that writes it; WO-2's `data/save` calls it at Match.
     **Save never reports success without the user's edits.**
  10. **The follow-up, `m1c-ledger-fixes`** (cycle 27; the closing step of this order,
      builder-1, branch `build/m1c-ledger-fixes/builder-1` from `main` `555b3ed5`, after WO-4
      round 2), from the reviewer's WO-3 delta review `rq-d1c1634dfc00`:
      - **MAJ-1, the held entries after a missing copy** (the architect's LOW-1, spec cycle 26):
        a document read-only because its copy is gone counts the entries after
        `max(saved, pending)` as held (technical-approach §4);
      - **MAJ-2, no swap while read-only** (lead): `swapBase` throws `DocumentReadOnlyException`
        while read-only, and nothing moves (§4, cycle 27);
      - **INT-A:** `openBase()` with no address but with marks opens read-only and unreplayed;
      - **MIN-1:** the load-time repair writes the state only when it was loaded or none
        exists;
      - **MIN-2:** the reloads under `NonCancellable` are tracked by `close()`, or the KDoc says
        they aren't;
      - **MIN-3:** an engine death during the open's replay retries the replay once before
        read-only;
      - the nits; each with a test that fails without its fix;
      - **cycle 33's two `core/session` fixes moved to WO-2's final round** (cycle 33 round 2,
        the lead's decision): the untrusted ledger state and the missing-copy Discard floor are
        built by builder-2, with the lead's approval for the `core/session` edits (WO-2 step 8).
        This step (merged in `3644ff72`) is closed.
- **Tests:**
  - **instrumented:**
    - 20 fold cycles on `pdf-fold` (wake the emulator after each change, as B1 found);
    - process death with "Don't keep activities" and with `am kill` on `pdf-phone`;
    - the journal after a kill 3 seconds after an edit (F-72's acceptance line);
    - **after process death, the same document reopens** from its persisted address and grant;
    - **a highlight, then a `:engine` kill, then Save:** the saved file has the highlight
      (`check-pdf.ps1`), and Save never reported success without it (F7);
    - **a replay that throws** ends the session Failed, not Open;
    - **the swap's order** (cycle 19, fake ledger recording the calls): no mark call before the
      replay succeeded, and exactly one `commitSwap` after it;
    - **an edit made during a swap** appears in the document after it (cycle 19);
    - **an edit submitted at the moment a Save starts** (cycle 22): it is either in the written
      version and covered by the returned seq, or after it and still unsaved; never in the file
      but marked unsaved, or marked saved but missing;
    - **a swap whose caller is cancelled after the second handle opened** (builder-2's N1
      probe, cycle 18): the swap still completes, or nothing changed; after an engine restart
      the marks and the session's source agree, and the saved edits show;
    - **the two marks** (cycle 16): a reload replays only the entries after the base mark; the
      working-copy switch marks nothing saved; the swap after Match promotes "saved but not
      swapped" to "saved" and nothing else;
    - **a highlight attempted during a save** waits, and nothing is added to the journal until
      the save ends;
    - **the base swap and the journal mark,** once WO-2 is merged (cycle 14):
      - **a `:engine` kill right after a successful swap:** the reload shows each highlight
        once, and the next save writes each one once (`check-pdf.ps1`);
      - **a kill after a failed swap:** the reload still shows the saved highlights, and D-03
        doesn't offer them back as unsaved;
      - **a kill between Match and the swap** (with WO-2's stand-in engine, cycle 15): the next
        start doesn't show D-03, and the status line says "No changes";
  - **unit:** the journal format.
- **Done when:**
  - §5 is complete;
  - M1's go/no-go test (§3) passes on the three AVDs, with the evidence kept;
  - the reply asks the lead for M1's deep review.
- **Not in this task:**
  - other annotation tools (M4);
  - undo and redo (M4).

## 12. Who looks after the app after release (OD-32, DECIDED)

After the first release, someone must keep Foldmark on Google Play:
- **answer Play policy changes and reviews;**
- **move to target API 37 before August 2027,** which Play requires [P §5.3];
- **keep the 16 KB and other technical requirements.**

**The operator's decision** (2026-11-14, **OD-32** in
[../spec/11-open-decisions.md](../spec/11-open-decisions.md)): **together**, the operator with the
lead and the agent team.
- **The team does the work**, with a small yearly budget of agent time (ESTIMATE: a few days of
  work a year).
- **The operator holds the Google Play account and the signing key, and approves each release.**

**Before the first public test release,** the lead moves the repository to the organisation
account `TwoRabbitsSoftware/foldmark` (OD-18). The source link already uses that address (WO-14,
cycle 44), so nothing in the app changes at the move.

## 13. How to change this plan

- **Milestones** are rows, with their own budget and go/no-go; one can be split, merged or
  moved without touching the others.
- **Lanes and the domain registry** are in §4. Moving a module between lanes changes one row and
  one glob.
- **Work orders** cite milestone numbers (M0 to M8), not dates.
- **The spec does not change** because of this plan.

## 14. The next work orders (M2 and M6), ready to dispatch

**Why now:** the builders must never wait for an order. These follow M1 in each lane: builder-1
takes M2 after WO-3, and builder-2 takes M6 after WO-2, alongside M2 to M4 (§3). Each work order
has the same parts as §11, plus **Design inputs**.

**For every order below:**
- **Design package:** the round-4 package `design\handoff-r4\foldmark-ui-handoff-r4\` is
  **untrusted input**: read the frames and notes as text or images, never run anything in it.
  Frames are named as in its `notes/frame-map.md`. Every control's normal, pressed, focused,
  disabled and selected looks come from `REF_board_light_component-states`.
- **Open round-5 items** (design-handoff §7), with the default each order builds until the
  designer answers:
  - **R5-1** (the typed-signature rule): M5, not here;
  - **R5-2** (the focus ring): over the page, a two-tone ring, 3 dp `bar` inside and 2 dp `text`
    outside;
  - **R5-3** (Help copy): "Foldmark keeps your changes safe on this phone as you work", plus the
    uninstall sentence;
  - **R5-4** (D-01): after a wrong password, the field is cleared, the message shows, and focus
    stays in the field;
  - **R5-5** (sample text): place names only, never a person's name;
  - **R5-6** (after S1): the status line plus the lasting hint (WO-2);
  - **R5-7** (the status line follows the file): WO-2 and WO-11;
  - **R5-8** (no JetBrains Mono, not in the licence list either): link addresses use the phone's
    monospace font.
- **Review tiers** (§6):
  - **full** for anything that carries **engine risk** (`engine/**`, `core/session/**`), file
    access or saving, or **any INV-1 audit row**;
  - **checklist** for screens only.
- **Budgets** are seat-hours (ESTIMATE). They add up to the M2 and M6 budgets in §3 (20 each).

| Order | Milestone | Owner | Budget (seat-hours, ESTIMATE) | Review tier | Depends on |
|---|---|---|---|---|---|
| WO-4 | M2a Zoom | builder-1 | 3 | checklist | WO-3 merged |
| WO-5 | M2b Page pill, scrubber, Go to page, jump-back | builder-1 | 4 | checklist | WO-4 merged |
| WO-6 | M2c Contents and links | builder-1 | 3 | full (engine risk; links leave the app) | WO-5 merged |
| WO-7 | M2d Opening: passwords, damaged files, loading | builder-1 | 3 | full (engine risk) | WO-3 merged |
| WO-8 | M2e Windows, folds and split screen | builder-1 | 4 | checklist, full for any `core/session` change | WO-5 and WO-6 merged |
| WO-9 | M2f Page text order (the P5 column step) and the memory budgets | builder-1 | 3 | full (engine risk) | WO-3 merged |
| WO-10 | M6a Home and recent files | builder-2 | 5 | full (INV-1 rows) | WO-2 merged |
| WO-11 | M6b Recovery from Home, the 30-day warning, automatic save | builder-2 | 5 | full (INV-1 rows) | WO-10 merged |
| WO-12 | M6c Share | builder-2 | 3 | full (INV-1 rows) | WO-2 merged |
| WO-13 | M6d Settings and colour themes | builder-2 | 4 | full (INV-1 rows) | WO-10 merged |
| WO-14 | M6e Help, licences and About | builder-2 | 3 | checklist | WO-13 merged |

**Suggested order:**
- **builder-1:** WO-4, WO-7, WO-5, WO-6, WO-9, WO-8. WO-7 goes early because it carries engine
  risk.
- **builder-2:** WO-10, WO-12, WO-11, WO-13, WO-14.

### WO-4 M2a: zoom (builder-1)

- **Goal:** the reader can zoom the way people expect (pinch, double-tap, and visible controls),
  and the zoom is announced as a share of the page width, so it means the same on every window.
- **Branch:** `build/m2a-zoom/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: checklist` (screens; the tile
  drawing it uses is WO-1's). **A change in `core/session` is reviewed full.** The zoom is part of the place held there.
- **When:** after WO-3 is merged.
- **Shared paths:** `core/model` gains `DocumentMenuRow` and `DocumentMenuRowId`, an addition to the
  frozen interface, **with the lead's approval, both builders told**; `:app` gains
  `DocumentMenuRows.kt` and the one `ViewerScreen(…, menuRows = …)` call site (builder-2's lane),
  with the lead's approval, as the place the rows are assembled and passed in.
- **Read first:** F-11; 04 SH-04 (the Zoom row); 07 (gestures, Ctrl+=, Ctrl+-, Ctrl+0); 08 (the
  Gestures row: every gesture has a visible control); technical-approach §3 (zoom stored as a
  fraction of fit width).
- **Design inputs:** `SH-04_compact_light_document-menu`; `REF_board_light_component-states`;
  R5-2's default ring for the zoom controls over the page.
- **Do:**
  1. **Pinch** to zoom around the fingers. **Double tap: a fixed 2.5× (ESTIMATE) until WO-9's
     column step** (cycle 26, from the reviewer's MIN-3 on WO-4), around the finger; again zooms
     back. F-11's "zoom into a column" is met by WO-9.
  2. **SH-04, the Document menu, takes its rows through a slot** (the lead's decision, MIN-A), like
     the status-line slot (§4):
     - **a row is a contribution:** `DocumentMenuRow(id, label, spokenName, enabled,
       disabledReason, action)`, provided by the module that owns the row;
     - **the rows are assembled in `:app`** (one small file, `DocumentMenuRows.kt`), and **the one
       `ViewerScreen(…, menuRows = …)` call site** passes them in. Both are this order's approved
       `:app` change (the lead's decision, cycle 11 round 2); builder-2 owns it afterwards, and each of its
       orders adds its own row there;
     - **`feature/viewer` only renders** the list in the fixed order of 04 (Save a copy, Share,
       Zoom, Settings, Help, Discard changes) and **hides a row nobody contributed**, never
       showing a dead item;
     - **the owners:** Save a copy and Discard changes (WO-2), Share (WO-12), Settings (WO-13),
       Help (WO-14). **Zoom is drawn by the viewer itself at its fixed place** (it has three
       buttons and keeps the menu open); `DocumentMenuRowId.Zoom` **only marks that place**, and
       no one contributes it.
     - **The type lives in `core/model`,** so it is an **addition to the frozen interface**: it
       lands in this order **with the lead's approval, both builders told**, additions only:
       ```kotlin
       /** The fixed order of SH-04's MVP rows (04). */
       enum class DocumentMenuRowId { SaveACopy, Share, Zoom, Settings, Help, DiscardChanges }
       /** One SH-04 row, contributed by the module that owns it. */
       data class DocumentMenuRow(
           val id: DocumentMenuRowId, val label: String, val spokenName: String,
           val enabled: Boolean, val disabledReason: String?, val action: () -> Unit,
       )
       ```
     **SH-04's Zoom row:** −, Fit width ↔ Fit page, +. Tapping − or + **keeps the menu open** and
     announces the new zoom as **"N% of fit width"** (for example "150% of fit width"). Ctrl+= ,
     Ctrl+- and Ctrl+0 do the same.
  3. **The zoom is stored as a fraction of fit width**, so a fold or a resize keeps it (§3).
  4. **Tiles:** redraw sharp after a zoom ends (NFR-07), within the picture-cache budget.
- **Tests:**
  - **Instrumented** on `pdf-phone`:
    - a pinch, a double-tap and the SH-04 buttons each change the zoom;
    - the TalkBack announcement text is "N% of fit width";
    - the menu stays open after −.
  - **Unit:** the zoom-as-fraction maths.
  - **Accessibility Test Framework** checks on SH-04.
- **Done when:** §5 is complete; F-11's acceptance lines pass; screenshots light, dark and at
  200% text.
- **Not in this task:**
  - the two-page spread (v1);
  - Text view (v2).

### WO-5 M2b: page pill, scrubber, Go to page and jump-back (builder-1)

- **Goal:** moving through a long document is fast and never strands the reader: a page
  indicator to tap, a scrubber to drag, a Go to page sheet, and a visible way back after a jump.
- **Branch:** `build/m2b-navigation/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: checklist` (screens). **A change in `core/session` is reviewed full.**
  Jump-back steps that must survive a fold or process death are session state.
- **When:** after WO-4 is merged.
- **Shared paths:** none.
- **Read first:**
  - F-12, including C4 (the page pill) and the scrubber rules;
  - 04 SH-09;
  - 07 (System Back and the jump-back control; the scrubber's exclusion area);
  - 08 (the focus ring over the page).
- **Design inputs:** `S-02_compact_light_bars-shown-jump-back`, `S-02_compact_dark_bars-hidden`,
  `SH-09_compact_dark_go-to-page`, `SH-09_compact_dark_out-of-range`; R5-2's two-tone ring on the
  pill and the jump-back chip (they float over the page).
- **Do:**
  1. **The page pill:** 32 dp high with a **48 dp touch area**; spoken name "Page N of M. Go to
     page"; a tap opens SH-09. While the bars are hidden, only the pill stays.
  2. **The scrubber:** its **48 × 64 dp touch area is excluded from the Back gesture**
     (`setSystemGestureExclusionRects`), and TalkBack sees it as a **slider (adjustable)** whose
     value is the page.
  3. **SH-09 Go to page:** a number field with the page count; out of range shows "There's no
     page 15. This document has pages 1 to 12." (F-12) and the sheet stays open; Ctrl+G opens it.
  4. **Jump-back:** after any jump, "Back to page N" returns to the same spot. It keeps up to
     20 steps (ESTIMATE). Alt+Left does the same. It goes away when the user scrolls far from the
     target (F-12's exception after a re-layout, cycle 65). **System Back never walks the jump
     history.**
- **Tests:**
  - **Instrumented** on `pdf-phone`:
    - an out-of-range entry keeps SH-09 open with the message;
    - jump from page 3 to page 50, then "Back to page 3" returns to the same spot, and system
      Back then closes the document (F-12's lines);
    - a drag inside the scrubber area that drifts inward is not taken by Back (as P8 measured).
  - **Accessibility Test Framework** checks: the pill's 48 dp area and the slider role.
- **Done when:** §5 is complete; F-12's acceptance lines pass; the focus ring on the pill and the
  chip is at least 3:1 over the page (08).
- **Not in this task:**
  - thumbnails (v1);
  - bookmarks (v1).
- **Follow-up (cycle 36, the lead's decision from rq-bc60a7cc55d9): the real top bar** (the bars of
  `S-02_compact_light_bars-shown-jump-back`) carries the document name and, **while the document is
  read-only, a lasting "Read-only" sign**, which stays after the read-only note is dismissed (04,
  "Notices"). It also takes over the status that WO-7 put in its simple header. **Test:** dismiss
  the read-only note; "Read-only" still shows in the top bar, with a spoken name. **The top bar
  follows the reading-place rule** (technical-approach §3, cycle 37): when it appears or goes, the
  pages move by its height and the reader stays at the same text.
- **The look where the spec is silent** (cycle 44, the lead's decision on design round 5's review
  tk-5e71b2ab6cfe): **the design system decides** the recovery dialogs' corner radius, icon tile and
  button layout, whether D-17's hint is a card or a line, and the status icons. **The builders follow
  the frames' look when they next touch those screens; WO-5's real top bar is the natural point.**

### WO-6 M2c: contents and links (builder-1)

- **Goal:** the reader can open the document's contents and follow its links, and a web, mail or
  phone link always asks first.
- **Branch:** `build/m2c-contents-links/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**engine risk:** it adds the
  outline and link calls to `engine/**`, and A1 found `getLinks()` returns null; **links leave the
  app**).
- **When:** after WO-5 is merged (a jump records a jump-back step, which WO-5 builds).
- **Shared paths:** `engine/api` gains the outline and link calls; while WO-1's interface commit is frozen, any `engine/api` change needs **the lead's approval, with both builders told**; **additions only**, no change to the frozen types (§11).
- **Read first:** F-14, F-15; 04 SH-01 and D-06; 06 (side panels on Medium and Expanded); A1's
  `getLinks()` returns `null`, not an empty list (technical-approach §2).
- **Design inputs:** `SH-01_compact_light_contents`, `S-02_medium_light_contents-panel`,
  `S-02_expanded_dark_contents-panel`, `S-02_honor-unfolded_light_contents-panel`,
  `D-06_compact_light_open-link`, `S-02_compact_dark_link-not-supported`; R5-8 (link addresses in
  the phone's monospace font).
- **Do:**
  1. **SH-01 Contents:** a sheet on Compact, a side panel on Medium and Expanded. A tap jumps to
     the entry and records a jump-back step.
  2. **Links:**
     - internal links jump, with a jump-back step;
     - web, mail and phone links show **D-06**, with the full address, Open and Cancel (Cancel is
       the default). "Ask before opening web links" (on by default) governs **web links only**;
       **mail and phone links always show D-06** (cycle 49 round 2);
     - a link type the app doesn't open shows "This link type is not supported for your safety".
- **Tests:**
  - **Instrumented:**
    - an outline entry jumps;
    - a web link shows D-06, and Cancel stays put;
    - an unsupported link shows the message;
    - a file with no outline says so.
  - **Unit:** null-safe link and outline lists.
- **Done when:** §5 is complete; F-14's and F-15's acceptance lines pass.
- **Not in this task:**
  - the pages, bookmarks and annotations tabs of SH-01 (v1).
- **Backlog, no deadline (cycle 52; the operator's "plan it for whenever", 2026-11-19; not an MVP blocker;
  builder-1, when a viewer order has room):** an outline with only one entry shows no "You are here" mark,
  and SH-01 adds the line "This file's contents list has only one entry. Use the page handle on the right to move through it." (F-14, 04 SH-01).
  **Test:** a file whose outline has one entry shows the line and no mark.
- **Round 2 (cycle 49; builder-1): D-06 reads the stored "Ask before opening web links"** that WO-13
  stores, the same value the S-06 row shows (F-15, 10). It governs web links only (cycle 49 round 2).
  **Tests:** with it on (the default), a web link shows D-06; switched off in S-06, the next web link
  is offered to another app without D-06, **and a mail link and a phone link still show D-06**; the
  value is kept after a restart.

### WO-7 M2d: opening (passwords, damaged files and loading) (builder-1)

- **Goal:** every way a file can open, or fail to open, is handled in plain words: a password, a
  file the engine repaired, a page that fails, a file that can't open, and a slow or large file.
- **Branch:** `build/m2d-opening/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**engine risk:** the password
  is held only in memory and passed to the engine; repair and page failures come from the
  engine).
- **When:** after WO-3 is merged.
- **Shared paths:** none, if WO-1's sealed `OpenResult` (`NeedsPassword`, `WrongPassword`,
  `Opened.wasRepaired`, `Failed`) is enough;
  otherwise, while WO-1's interface commit is frozen, any `engine/api` change needs **the lead's approval, with both builders told**; **additions only**, no change to the frozen types (§11).
- **Read first:**
  - F-04, F-05;
  - 04: D-01, D-04, the Loading, Repaired file and Damaged file states;
  - technical-approach §4 (the password and the engine restart);
  - lesson `process/engine-process-binder-death-and-tile-transfer`.
- **Design inputs:** `D-01_compact_dark_password`, `D-01_compact_dark_wrong-password`,
  `D-01_compact_dark_restore-form`, `D-04_compact_dark_damaged`, `S-02_compact_light_page-failed`,
  `REF_board_light_viewer-notices`, `S-02_compact_light_loading`,
  `S-02_compact_dark_loading-copying`, `S-02_compact_light_very-large-loading`; R5-4 (the cleared
  field); R5-2 (the ring on a failed page's Try again).
- **Do:**
  1. **D-01:**
     - the password field, with show and hide;
     - **"Wrong password": the field is cleared and focus stays in it**;
     - the **restore form after process death** ("Enter the password to continue where you left
       off…"; Cancel returns home and keeps the draft).
     - The password lives only in the app process's memory, and survives an engine restart.
  2. **Repaired files:** the session's `wasRepaired` (§11, cycle 13) shows the lasting repaired
     hint. Save becomes Save a copy;
     WO-2 owns the save side.
  3. **D-04 Cannot open:** the reason in plain words (not a PDF, empty, damaged, not found, no
     access). Pick another file is the main action when the file was opened from Home, and Close
     stays. **Home doesn't exist yet in M2 (WO-10),** so this is tested through the launch flag that
     marks a file as opened from Home.
  4. **A page that fails** shows its own placeholder with **Try again**; the other pages keep
     working.
  5. **Loading:**
     - "Opening…" ("The first page shows as soon as it's ready.");
     - "Copying to this phone…" with size progress;
     - a large file shows its progress, and the pages that are ready can be read;
     - Cancel after 2 seconds (ESTIMATE).
  6. **An extreme page shape** (technical-approach §4 "Page shape", cycle 13, from the
     reviewer's NIT-1): **the aspect used for layout is clamped to 1/50 to 50 (ESTIMATE), and the
     real page is drawn inside it**, so a hostile MediaBox can't break the layout.
- **Tests:**
  - **Instrumented** on `pdf-phone` and `pdf-phone-api29`:
    - the right password opens; a wrong one clears the field and keeps focus;
    - the password survives a `:engine` kill;
    - after a process kill, D-01's restore form shows;
    - the truncated fixture shows the repaired hint;
    - **a damaged-file fixture with an extreme MediaBox** (1 pt by 10,000,000 pt): it opens
      without closing the app, its page is laid out inside the clamped 1/50 to 50 box, and the
      next page scrolls into view;
    - the non-PDF and empty fixtures show D-04's reasons; with the opened-from-Home launch flag,
      Pick another file is the main action, and without it only Close shows;
    - a page forced to fail shows the placeholder, and Try again redraws it.
- **Done when:**
  - §5 is complete;
  - F-04's and F-05's acceptance lines pass;
  - no password on disk: a search of the app's files and preferences for the test password
    finds nothing.
- **Not in this task:**
  - restrictions and D-12 (with the features they restrict, M3 and M4);
  - saving a repaired file (WO-2).
- **Follow-ups (cycle 35, from the architect's WO-7 read `rq-9b77c6dd025a`):**
  - **builder-1, the notices:** the page list starts below a shown notice (the read-only note,
    the repaired hint), and the read-only note can be dismissed (04, "Notices"). **Test:** with
    the read-only note shown, the first line of page 1 is visible; after dismissing it the
    document is still read-only;
  - **builder-2, the copy progress:** WO-2's copier in `data/files` calls
    `DocumentSession.reportCopyProgress(done, total)` while it copies and `null` when it ends
    (§11, cycle 35). **Test:** a slow copy shows "*x* of *y*. The file opens when the copy is
    done.", then the document opens.
  - **builder-1, the reading place on a restore (cycle 37, option (b) from rq-5a289383e4b5; WO-7's
    last round):** **the viewer restores only after its own top and height have settled (the save
    status line, and its padding below the bars), with (b) as well** (cycle 38, from the reviewer's
    MIN-1 in rq-9e694dc57e88: option (b) alone fails on Android 10 once M1's close is merged, because
    the padding below the bars grows after the bar is laid out; technical-approach §3, "The reading
    place"). **Test:** `process-death.ps1`
    case A on `pdf-phone-api29` matches within its 2% check.

### WO-8 M2e: windows, folds and split screen (builder-1)

- **Goal:** the viewer fits every window the spec names, from 220 dp wide to an unfolded
  foldable, and keeps the reader's place through folds, resizes and split screen.
- **Branch:** `build/m2e-windows/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: checklist` (layout). **A change in
  `core/session` (the place, the session) is reviewed full.**
- **When:** after WO-5 and WO-6 are merged (it lays out their controls and panels).
- **Shared paths:** none.
- **Read first:**
  - 06 in full: window classes, the compact-height rule, rules 1 to 6, the continuity checklist,
    the Honor Magic V5 sizes;
  - technical-approach §3;
  - lesson `process/window-class-examples-compute-dp`.
- **Design inputs:** `S-02_compact-360_light_bars-shown`, `S-02_compact-height_light_bars-hidden`,
  `S-02_split-screen_dark_bars-shown`, `S-02_honor-folded_dark_bars-shown`,
  `S-02_honor-unfolded_light_contents-panel`, `S-02_book_light_panel-and-page`,
  `REF_board_light_fold-unfold-continuity`, `S-02_compact_light_text-200`.
- **Do:**
  1. **Layout by window class**, read with `currentWindowAdaptiveInfoV2()`:
     - Compact: one page;
     - Medium and Expanded: one page plus a side panel (two pages are v1, OD-30);
     - **under 480 dp tall, the compact-height rule**.
  2. **Small windows:** reading works down to 220 dp. Tasks that can't reflow (here, D-01's
     field) pause **below 280 dp in either direction** with "Make the window larger to continue".
  3. **Book posture:** nothing important across the fold; panes split at the fold
     (`excludedBounds`, `HingePolicy` set explicitly).
  4. **Fold and unfold:** no animation; the place, zoom, open panel and selection are kept (the
     continuity checklist).
  5. **The Honor Magic V5 sizes:** the inner screen (about 863 × 934 dp) and the outer screen
     (about 419 × 940 dp) get the class 06 gives them.
- **Tests:**
  - **Instrumented:**
    - on `pdf-fold`: 20 folds with the place read back from what is drawn; the side panel
      survives a fold;
    - on `pdf-flip`: the 360 dp window and compact height;
    - a resized free-form window as the split-screen stand-in, including 220 dp wide;
    - the two V5 sizes set with `adb shell wm size` and `wm density` on one emulator (ESTIMATE:
      a stand-in until P13 session 1).
  - **Unit:** the window-class choice for each size in 06's tables.
- **Done when:** §5 is complete; F-81's acceptance lines for the viewer pass; screenshots of each
  window in the design inputs.
- **Follow-up (cycle 36, from the architect's M1 MIN-1 in rq-7e134b3f4020; builder-1): system bars
  and insets** (04, "System bars and insets"): every control stays clear of the navigation bar
  (gesture and 3-button), the side bars in landscape and display cutouts, not only the top bars.
  Today no inset of the navigation bar is applied (the Highlight button sits at a fixed 24 dp from
  the bottom). **Test:** with 3-button navigation (`adb shell cmd overlay enable
  com.android.internal.systemui.navbar.threebutton`) and in landscape, a real touch on Highlight and
  on Save works.
- **Follow-up (cycle 37, from the architect's WO-7 read rq-5a289383e4b5; builder-1): the reading
  place** (technical-approach §3; 04, "Reading place"): something that appears or goes above the
  pages keeps the text at the top of the page area the same (the pages move by exactly its height,
  unless the start or the end of the document is reached; the stored centre point moves with them by
  *h*/2), and a place is restored only after what sits above the pages is laid out. **Test:** a process death with a
  notice and the save status line both present; the restored screen matches the one before.
- **Not in this task:**
  - the two-page spread (v1);
  - tabletop (later);
  - the annotate tool rail (M4);
  - the real V5 (P13).

### WO-9 M2f: page text order (the P5 column step) and the memory budgets (builder-1)

- **Goal:** TalkBack reads each page's text in a sensible order, including two-column pages, and
  the app stays within its memory budgets on the largest test files.
- **Branch:** `build/m2f-text-memory/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**engine risk:** structured text
  and MuPDF's native cache).
- **When:** after WO-3 is merged.
- **Shared paths:** `engine/api` gains the page-text call (blocks, lines and boxes); while WO-1's interface commit is frozen, any `engine/api` change needs **the lead's approval, with both builders told**; **additions only**, no change to the frozen types (§11).
- **Read first:**
  - 08 "Page content" (the column step and its known limit);
  - technical-approach §4 (the two memory budgets) and §7 (P5);
  - `spike-platform.md` Part M0, M0-P2 (the column step);
  - NFR-20, NFR-21, NFR-22 and NFR-29.
- **Design inputs:** none (no screen changes); R5-5 for any sample text in the test files.
- **Do:**
  1. **Page text nodes:**
     - each visible page is a node, "Page N of M";
     - one child per paragraph, from MuPDF's structured text, with an explicit traversal order;
     - a page with no text says "Page N of M, scanned image, no text";
     - the text is loaded off the main thread, for the visible pages only.
  2. **The column step** (as in M0-P2):
     - cut lines at gaps wider than 12 points;
     - group the pieces into columns by their left edge (25 point tolerance);
     - join a column's lines into paragraphs when the gap is under 0.8 of the line height;
     - read the columns left to right;
     - **keep MuPDF's order when a page has no clear gap.**
     - **double-tap into the column under the finger** (cycle 26): with the columns known, WO-4's
       double tap zooms into the column under the finger instead of the fixed 2.5×.
  3. **The memory budgets:**
     - **the picture cache:** 4 screens, capped at 128 MB, dropped on `TRIM_MEMORY_UI_HIDDEN`;
     - **MuPDF's native cache:** near 100 MB (ESTIMATE), shrunk to 40% when non-picture native
       memory passes the cap.
- **Tests:**
  - **Instrumented** on `pdf-phone`:
    - the 4-page P5 test file (one column; two columns column by column; two columns across; a
      picture page) gives the right tree order, read with `uiautomator dump`;
    - on `pdf-fold`, both pages of the open fold, in order;
    - fast scroll and deep zoom on the 330 MB and 1,000-page fixtures: peak memory recorded,
      within NFR-22 and the budgets, with no crash.
- **Done when:** §5 is complete; 08's page-content line holds for the test file; the memory peak
  is in the evidence.
- **Not in this task:**
  - real TalkBack (a device, P13);
  - spanning headings, tables and right-to-left text (the known limit);
  - search (M3).

### WO-10 M6a: Home and recent files (builder-2)

- **Goal:** Home lists the user's recent files with every marker the spec names, keeps unfinished
  work visible even with the list turned off, and never loses a pending save through a list
  action.
- **Branch:** `build/m6a-home/builder-2`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**INV-1 rows**; persistable
  grants).
- **When:** after WO-2 is merged.
- **Shared paths:** `data/store/schemas/**` if a Room schema is added (shared lease).
- **Read first:**
  - F-01, F-03, F-16;
  - 04 S-01 and SH-11;
  - technical-approach §5 (the INV-1 audit table);
  - 10 (Remember recent files).
- **Design inputs:** `S-01_compact_dark_list`, `S-01_compact_light_first-run`,
  `S-01_compact_light_unfinished-work`, `S-01_compact_light_old-changes-failed-open`,
  `S-01_expanded_light_list-details`, `S-01_honor-folded_light_list`,
  `S-01_honor-unfolded_dark_list-details`, `S-01_compact-height_dark_list`,
  `S-01_compact_dark_text-200`, `SH-11_compact_light_file-actions`.
- **Do:**
  1. **S-01 Home:**
     - recent files, newest first, with name, source ("Downloads", "Drive", "Opened from
       another app"), last opened, progress and a first-page picture;
     - **the markers:** "Unsaved changes", "The last save did not finish", "Couldn't open last
       time", "Not available", and protected (a lock, no picture);
     - the empty first-run state.
  2. **"Unfinished work":** when "Remember recent files" is off, files with unsaved changes or a
     pending save still show, under this header, with their grants.
  3. **SH-11:** Open and Remove from list. **Share** shows in SH-11 only once WO-12 is merged;
     until then it is hidden, never shown as a dead item.
     - Remove from list on an entry with unsaved changes asks first.
     - On an entry with a pending save it is **not offered**: "Finish saving or restore the old
       version first".
  4. **The 50-entry limit**, and **F-16:** each file reopens at its place.
- **Tests: one per INV-1 row, named after the row:**
  1. **Remove from list (SH-11):**
     - clean: the entry and its grant go;
     - unsaved: it asks, then the draft goes;
     - pending: not offered, with the reason.
  2. **The 50-entry list limit (F-03):** the 51st file drops the oldest clean entry and releases
     its grant; an entry with unsaved changes or a pending save never drops off.
  3. **"Remember recent files" turned off** (this order owns the row; the test sets the
     preference directly, without WO-13's screen):
     - Home shows only "Unfinished work";
     - its entries keep their grants;
     - opening one with a pending save shows D-17.
- **Done when:**
  - §5 is complete, with the three rows above, each with its test;
  - F-03's and F-16's acceptance lines pass.
- **Not in this task:**
  - pins and the filter (v1);
  - the folder library (v2);
  - D-03 and the 30-day warning (WO-11).
- **Follow-up (cycle 38, the lead's decision from rq-425c3fd1fe1a and rq-07e923e1d116; builder-2): one
  document per file** (F-03; 04 SH-11 and D-17; technical-approach §5's audit row). In `FoldmarkApp.relocate`:
  when the new address's own document (`DocumentIdentity.idOf(of(new))`) already has a registry entry,
  a clean one is retired through the ordinary clean removal (its list entry, registry entry and grant)
  and the moved document takes the address; one with unsaved changes, a pending save or an unreadable
  note makes Find file refuse with "This file already has unsaved changes or an unfinished save in Foldmark. Open it from Home to finish them first.", and nothing moves. Home opens
  an entry by its document id. **"Clean" is decided at the moment of the action** (cycle 39, from the
  reviewer's NIT-3 in rq-c316886df12a): after the user picked the file, with the same `WorkProbe` the
  list uses, as `RecentStore.remove` does; never from what the sheet showed when it opened. A document
  open in a window is never retired (v2, F-92). **Tests:**
  - Find file onto an address whose own document is unsaved: refused, nothing moved, and both entries
    still open their own document;
  - the other document gets an unsaved change after the sheet opened and before the pick: still
    refused (clean is read at the action);
  - onto a clean one: one entry left, and opening the address gives the moved document.
- **Follow-up (cycle 40, the lead's decisions on rq-5026acc016d4; builder-2):** F-03, 04 SH-11 and D-17,
  technical-approach §5 step 4 rule 4 and its audit rows.
  - **The kept grant** (the reviewer's MIN-2, the architect's LOW-1): `retireClean` doesn't release a
    grant whose address is the one the moved document now names, so no re-take is needed. **Test:** a
    kill hook after the retirement, then the moved document opens with its file reachable, **asserted
    with `contentResolver.persistedUriPermissions` (the real grants), not `FakeGrants`** (cycle 41, the
    reviewer's NIT-3 in rq-0f2b4857dad1).
  - **Only a Find file that would move a document is refused** (NIT-1): Home's `findFileBlocker` runs
    only for an entry with unfinished work. For an entry with nothing unfinished, Find file opens the
    picked file's own document as an ordinary open, even if that one has unsaved work, and drops the old
    entry, unless the picked file gives that same document. **Tests:** a clean entry found onto a file
    whose document is unsaved opens that document, with no refusal, and the old entry is gone; a clean
    entry found onto its own file again keeps its entry.
  - **The "unfinished" check needs no registry entry** (the reviewer's NIT-2): it asks `isUnfinished`
    for the file's own document id (`DocumentIdentity.idOf(of(new))`) even when that id has no registry
    entry, because its ledger can still hold edits. **Test:** a folder with an entry after its latest mark
    and no registry entry: a Find file that would move a document onto its file is refused.
  - **The retirement clears the retired document's folder at once**, under rule 4's conditions read at
    that moment, through the guarded delete. **Test:** retire, move the moved document away with a
    second Find file, then open the first file: a fresh open, not the retired document's working copy.
  - **The "retired" note** (cycle 41, the lead's decision on MIN-1 in rq-0f2b4857dad1): an open that
    reaches a folder with the note clears it first and starts fresh. **The order** (cycle 42, the
    lead's decision on MIN-1 in rq-9c9775348a6e): **the retirement writes the note first, then removes
    the Home and registry entries, then clears the folder; the clearing deletes everything else first
    and the note last**, or deletes the folder in one step. A note in a folder that a registry entry
    file still names (a retirement that didn't finish, its document kept) is removed at the next Home
    refresh. **Tests:** a kill hook between each step (after the note, after the registry entry, in the
    middle of the clearing); after a start and a Home refresh, Home shows no recovered entry for that
    file, and after the first kill the kept document opens as itself, with the note gone. A clearing
    made to fail, then an open of the file: a fresh open.
  - **The repair never retires a document open in a window, or the remembered one** (cycle 41, NIT-2):
    it waits until it is neither. **Test:** two clean documents naming one file, the one the rule would
    retire is the remembered one: after a Home refresh both stay; once it is no longer remembered, the
    next refresh retires it.
  - **Two documents naming one file after a kill** (F-03): at the next Find file onto that file and at
    each Home refresh, a clean one is retired the same way. `FileRegistry.documentsFor` lists every
    document that names the file, not only the first moved one (the architect's NIT-2). **Tests:** two
    documents set up to name one file (as a kill leaves them), one clean, then a Home refresh: one entry
    left, and the kept one opens with its file reachable; both with unfinished work: both stay, and a
    Find file that would move a document onto that file is refused.

### WO-11 M6b: recovery from Home, the 30-day warning and automatic save (builder-2)

- **Goal:** a user who comes back finds their changes offered back, old drafts are warned about
  before they go, and automatic saving never runs while a save is pending.
- **Branch:** `build/m6b-recovery/builder-2`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**INV-1 rows**).
- **When:** after WO-10 is merged.
- **Shared paths:** none.
- **Read first:**
  - F-70 (automatic save, the status line after Later), F-72;
  - 04 D-03 and "Opened from the kept new version";
  - 05 Flow 11;
  - technical-approach §5.
- **Design inputs:** `D-03_compact_light_recover`, `D-03_compact_dark_recover-as-copy`,
  `S-01_compact_light_old-changes-failed-open`, `S-02_compact_light_kept-new-version`,
  `REF_board_light_save-states`; R5-7 (the status line follows the file).
- **Do:**
  1. **D-03 Recover changes:**
     - **it answers a fresh open's journal** (technical-approach §4 "Replay at open is opt-in",
       cycle 23): until it is answered the entries stay unreplayed and counted; **Restore
       replays them**, Discard drops them;
     - **WO-11 switches the replay at open from the interim rule to opt-in** (cycle 25): only the
       return from recents replays silently; **while a fresh open's held entries are unanswered,
       the document is read-only** (editing and Save wait or are off), and a reload or a swap
       doesn't replay them; **Restore replays them, then editing starts; Discard drops them, then
       editing starts**;
     - **test** (cycle 25): a fresh open with one held entry, a new highlight, then Save. Either
       the edit or the Save waits, or the saved file holds both; **never "saved" with the held
       entry missing**;
     - Restore / Discard / Cancel;
     - **Restore as a copy** / Discard / Cancel when the file changed elsewhere, **or when the
       app can't tell**;
     - D-03 is never shown for a pending save (D-17 is).
  2. **Resolve:** the lasting hint's Resolve shows D-17.
  3. **The 30-day warning** on Home, in the design's wording, with Open it and OK. A draft is
     removed only when at least 3 days (ESTIMATE) have passed **since the warning was first
     shown**; a pending save is never removed by age.
  4. **Automatic save:**
     - **its preference is `save_automatically` in `data/store`, default off** (OD-03); this order
       creates it, and its tests set it directly, without WO-13's screen;
     - it saves a few seconds after the last change, and when leaving;
     - **it doesn't run while a save is pending**;
     - it doesn't lock editing, apart from the pauses while writing the new version and while
       swapping (cycle 19). **The pause during the write lasts as long as the write**, because
       edits wait for the reload lock the whole time (cycle 24): about 1.0 to 1.2 s for an
       incremental write of a 100 MB file, **measured on the emulator only** (WO-3);
     - a new automatic save never starts while one is still writing or checking;
     - **a "save running" signal for automatic saves too** (cycle 25), set for the whole save
       (write, Match and swap) and separate from the editing wait, so a Discard waits for it;
     - **automatic saves run under the saver's lock** (cycle 26), the same lock a manual Save,
       Restore and Save a copy hold, so a Discard and every other save wait for them;
     - **an automatic save checks read-only before it starts** (cycle 27): while the session is
       read-only it is "Save isn't available", with no mark, no swap, no backup or journal, and
       no retry;
     - **the seq the mark covers is taken atomically with the snapshot the write uses**: the
       general rule for every save (technical-approach §4 "The seq a save covers", cycle 22),
       so the automatic save uses the seq the session's `writeNewVersion` returns, like a manual
       Save. Editing doesn't wait during an automatic save, so a separately read `lastSeq` could
       mark an edit saved that isn't in the file, or leave one in the file unmarked.
  5. **Storage location:** drafts, working copies, pending files, backups and journals stay in
     the app's **files** folder, never its cache.
  6. **The sweep of document folders that no registry entry file names, readable or not**
     (technical-approach §5 step 4, rule 4, and its audit row; cycles 40 and 41): at start-up before
     the first open, and at each Home refresh. **It removes only folders that carry the "retired"
     note** (the tombstone the retirement writes), and only when all of rule 4's conditions hold,
     read at that moment. **Every other folder that nothing names is kept, because it may hold the
     app's only copy of a file:** one whose save journal names its file is put back on Home as an
     ordinary unfinished entry; every other one with a working copy is shown on Home as a recovered
     entry (04 SH-11: Save a copy, and Remove, which asks first). **When its ledger holds entries
     after its latest mark, it is "recovered, with unsaved changes"** (cycle 42): its Save a copy
     writes the working copy with them applied, through F-70's Save a copy, and its Remove question
     names them. A recovered entry's Remove writes the note first and deletes it last.
- **Tests: one per INV-1 row, named after the row:**
  1. **Resolve:** it shows D-17 and deletes nothing.
  2. **Save automatically:** it runs for an unsaved file; with a pending save it doesn't run;
     editing stays possible during it.
  3. **D-03's Discard:** it deletes only the draft, and only when there is no pending save.
  4. **The 30-day draft removal:** a 31-day-old draft with the app not opened since day 30 is
     still there, and the warning shows; it goes no sooner than 3 days later; a pending save
     past 30 days stays.
  5. **Android clears storage when space is low:** every save and draft file is under the files
     folder, and clearing the cache folder leaves them all.
  6. **The sweep never deletes an only copy:** a clean arrival whose registry and list entries are
     both deleted: the sweep keeps its folder, and Home offers it as a recovered entry. A folder
     with the "retired" note and nothing after its latest mark is removed. A folder **without** the
     note is never removed, even with nothing after its mark. A noted folder with an entry after
     its mark, a save journal, a temp journal, a damaged note, an untrusted ledger state, or a
     present but unreadable registry entry file naming it is kept (one test each), and the one
     with a save journal shows on Home as an ordinary unfinished entry; the open document's folder
     and the remembered one's are never removed. **Unsaved changes in a recovered folder** (cycle
     42): a folder with an entry after its mark (a highlight) and no registry, list or journal
     entry: Home offers it as "recovered, with unsaved changes", the file from its Save a copy
     contains the highlight, and its Remove question names the 1 unsaved change. **A list entry
     without a registry entry** shows as the ordinary entry, not a second, recovered one.
- **Done when:**
  - §5 is complete, with the six rows above, each with its test;
  - F-72's acceptance lines pass.
- **Not in this task:**
  - Delete all drafts (WO-13);
  - kept originals (v1).
- **Fix round (cycle 46, the lead's decisions on the architect's second read rq-9f47c4976a52;
  builder-2):**
  - **MAJ-1, the 30-day record** (F-72 and its audit row): **a warning counts only when it was shown
    after the draft's last change, and a saved draft forgets its record** (`DraftRules.decide`
    needs `shownAt >= changedAt`; `applyDraftRules` forgets the record of an item that isn't
    Unsaved). **Tests:** warn and show, save (clean), a new edit, aged 31 days with no Home refresh
    in between, then a refresh: not removed, and the warning shows; removed only 3 days after it is
    shown again. Plus a `DraftRulesTest` case with `shownAt < changedAt`.
  - **The recovered entry's way out** (04 SH-11, §5 step 4 rule 4): with an untrusted ledger or a
    damaged save note, only Save a copy, with its true reason; **once a Save a copy is confirmed
    intact by its read-back, Remove is offered**, with the question that says the app couldn't read
    all of its notes. **Tests:** before the copy, no Remove; after a confirmed copy, Remove asks and
    then removes; a copy whose read-back fails offers no Remove; **save a copy, restart the app, and
    Remove is still offered, naming the copy** (cycle 47: the confirmation and the copy's name are kept
    inside the recovered folder, cycle 48).
  - **An automatic save that doesn't end in "saved"** (F-70; 04's status line): "Not saved: *reason*"
    in the status line, no dialog, no timer retry; D-07 or the failure dialog at the next manual
    Save. **Test:** an automatic save meets a file changed elsewhere: the line says "Not saved: the file may have changed elsewhere"
    (cycle 47; the same when the app can't tell), no dialog shows, and the next manual Save shows D-07.
  - **The recovered entry's words follow 04 SH-11** (the architect's NIT-1): the Remove question's
    title and body ("Remove this recovered document? This deletes Foldmark's copy of it (*size*).
    The file itself, if it still exists elsewhere, isn't touched.", and the form that names the
    unsaved changes), and the name (the PDF's title, else "Recovered document" and its date).
  - **Integration round:** the sweep also empties `edit-ledger-trash/` (rule 4, cycle 46). **`docs-trash/`
    is emptied except a folder that may hold an unfinished save (a journal, a damaged one, or its
    leftover temp file), which is kept** (cycle 47, the reviewer's MIN-1 in rq-51b4b6bba29a). The
    user's confirmed Remove writes an intact "removed by the user after a confirmed copy" mark into the
    folder before moving it, and **only a folder with that intact mark is emptied despite a damaged
    note**. **Tests:** a trash folder with a damaged journal and no mark is kept; the same folder with
    the intact mark is emptied; with a damaged mark it is kept.

### WO-12 M6c: Share (builder-2)

- **Goal:** sharing sends what the user means: their changes as a temporary copy, or the last
  saved file. It never sends a possibly half-written file.
- **Branch:** `build/m6c-share/builder-2`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**INV-1 rows**).
- **When:** after WO-2 is merged.
- **Shared paths:** none. The viewer hosts SH-05 through the slot from §4.
- **Read first:** F-73; 04 SH-05; 05 Flow 10; technical-approach §5 (the two Share rows).
- **Design inputs:** `SH-05_compact_light_unsaved-changes`,
  `SH-05_compact_light_pending-save-old-version`, `SH-05_compact_dark_pending-save-old-unavailable`.
- **Do:**
  1. **SH-05:**
     - "Share with changes" (a temporary copy, removed after about a day, F-73) and "Share
       original";
     - with no changes, the share sheet opens directly.
  2. **During a pending save:**
     - "Share original" becomes **"Share the old version"** (a temporary copy of the backup) when
       the backup's hash matches the record;
     - otherwise it is unavailable with "The file may be incomplete. Share with changes, or
       finish saving first.";
     - it **never** sends the file at its location.
  3. **Its SH-04 row** (Share): this order **contributes** it from its own module
     (`feature/recovery`) as a `DocumentMenuRow` (id, label, spoken name, enabled-with-reason, action), and
     adds it to the assembly in `:app` (its own lane). It **never edits `feature/viewer`**. If this
     order merges before WO-4 (which adds the type and the menu), it contributes the row in a
     small follow-up in its own module once WO-4 is merged; until then the menu doesn't exist.
  4. **Foldmark's own authority is refused from outside** (F-02, cycle 13, from the reviewer's
     NIT-3): the change that adds Foldmark's `FileProvider` also makes the open path refuse a
     `content://` address with that provider's authority when it comes from another app
     (`ACTION_VIEW` or a share), with D-04's no-access reason, so another app can't point
     Foldmark at its own shared files. Where the open path is in another lane, the check goes
     in through the lead.
- **Tests: one per INV-1 row, named after the row, plus the authority rule:**
  1. **Share "with changes":** the attachment has the changes, the original does not, and the
     temporary copy is the only file it ever removes.
  2. **Share "original" (SH-05):**
     - unsaved: the last saved file;
     - pending with an intact backup: the old version, byte for byte, and not the file at its
       location;
     - pending with a damaged backup: unavailable, with the reason.
  3. **Own authority (instrumented):** an `ACTION_VIEW` carrying a `content://` address with
     Foldmark's own `FileProvider` authority is refused with D-04's no-access reason, and
     nothing is opened or read.
- **Done when:**
  - §5 is complete, with the two rows above;
  - F-73's acceptance lines pass.
- **Not in this task:** Print (v1); export (v2).
- **Follow-up (cycle 37, from the architect's read `rq-a453624611e1`; builder-2):**
  - **Share while read-only** (F-73, SH-05): "Share original" (or the old version) stays, and "Share
    with changes" is shown as unavailable with "Earlier unsaved changes can't be shown on this file, so they can't be shared yet." in
    place of today's "This document has no changes of its own to share." **Test:** a read-only
    document with held entries shows that reason, and "Share original" works;
  - **NIT-1:** Foldmark's own activity is left out of its share sheet (`EXTRA_EXCLUDE_COMPONENTS`),
    since picking it can only end in D-04's no-access reason (F-02).

### WO-13 M6d: settings and colour themes (builder-2)

- **Goal:** the MVP settings work and are kept, the list and draft actions never touch a pending
  save, and the four colour themes and Match wallpaper are complete.
- **Branch:** `build/m6d-settings/builder-2`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**INV-1 rows:** Clear recent
  files and Delete all drafts; its S-06 switch drives WO-10's "Remember recent files" off test;
  the theme screens alone would be checklist).
- **When:** after WO-10 is merged.
- **Shared paths:** none.
- **Read first:**
  - 10 in full (the MVP rows, the colour themes, Match wallpaper's contrast check);
  - F-80;
  - 08 (contrast);
  - design-handoff §6 (the tokens).
- **Design inputs:** `S-06_compact_light_all-settings`, `S-06_expanded_dark_appearance`,
  `REF_board_light_colour-themes`.
- **Do:**
  1. **S-06, the MVP rows of 10:**
     - Reading: remember reading position; default zoom; ask before opening web links;
     - Saving and files: save automatically; remember recent files; clear recent files; delete
       all drafts;
     - Appearance: light or dark; colour theme;
     - About: Help and about; reset all settings.
     - Rows whose feature comes later are added by that milestone: the author name and stylus
       rows in M4, saved signatures in M5.
     - **The author name row** (10, "Author name for annotations", free text, blank by default) **and
       the engine writing `/T` from it** on every mark the app makes (F-43, cycle 64 round 2): **a
       small order for builder-2**, not WO-18. Blank writes no author; a name is never taken from an
       account (09).
  2. **Clear recent files:**
     - it keeps the entries with unsaved changes or a pending save, with their grants;
     - the confirmation says how many stay.
  3. **Delete all drafts:**
     - it shows the real total ("3 files · 412 MB") and opens the per-file list;
     - clearing asks first and names what is lost;
     - **pending saves are listed but never deleted**: "Finish saving or restore the old version
       first".
  4. **Colour themes:**
     - Ink, Sage, Plum, Ember and Match wallpaper (Android 12 and later; unavailable on 10 and
       11, with the reason);
     - the wallpaper pairs are checked for 4.5:1 at runtime, with Ink as the fallback;
     - light and dark follow the system or the setting.
     - This extends WO-1's minimal theme.
  5. **Its SH-04 row** (Settings): this order **contributes** it from its own module
     (`feature/settings`) as a `DocumentMenuRow` (id, label, spoken name, enabled-with-reason, action), and
     adds it to the assembly in `:app` (its own lane). It **never edits `feature/viewer`**. If this
     order merges before WO-4 (which adds the type and the menu), it contributes the row in a
     small follow-up in its own module once WO-4 is merged; until then the menu doesn't exist.
- **Tests: one per INV-1 row, named after the row:**
  1. **Clear recent files (S-06):** clean entries go; entries with changes or a pending save stay
     with their grants; the confirmation's count is right.
  2. **Delete all drafts (S-06):** unsaved drafts go after the confirmation; a pending save is
     listed, never deleted, and shows its reason.
  3. **The S-06 switch drives WO-10's row test** ("Remember recent files" turned off): not a
     second row test; it shows that the switch sets the same preference WO-10's test sets.
  - **Also:**
    - each setting survives a restart;
    - Reset all settings restores the defaults;
    - Match wallpaper falls back to Ink when a pair fails.
- **Done when:**
  - §5 is complete, with the two rows above and the switch test;
  - F-80's acceptance lines pass;
  - screenshots of each theme, in light and dark.
- **Not in this task:**
  - the v1 and v2 rows of 10;
  - languages (v2).
- **Also in WO-13 (cycle 48, the reviewer's NIT-1 in rq-761fb857dacd; technical-approach §5 step 4 rule 4 and
  its audit row): the sweep's clean-up of `recovered-copy-tmp/` deletes only leftovers older than one hour
  and not being written**, so a long Save a copy of a recovered entry is never cut. **Test:** a Save a copy
  held open past the hour while Home refreshes: its temporary copy stays and the copy is confirmed; a
  leftover older than an hour with no copy running goes.
- **The next recovery order, after WO-13 (cycle 46, the lead's decisions on rq-9f47c4976a52;
  builder-2):** two points that lose nothing today, so they are not in WO-11's fix round:
  - **a protected recovered copy** (04 SH-11): Save a copy asks for the password with D-01's form,
    then writes the copy with its protection kept (A-12); Cancel writes nothing. Today it fails with
    "The copy was not saved". **Test:** a protected recovered copy, the right password: the copy
    opens only with that password; Cancel: no file is written;
  - **D-03's Discard in the changed form** (F-72, 04 D-03): the document reopens from the user's file
    as it is now, with a fresh working copy. Today it stays on the old working copy, and a later Save
    meets D-07. **Test:** a draft, the file changed by another app, D-03's Discard: the document
    shows the other app's version.

### WO-14 M6e: Help, licences and About (builder-2)

- **Goal:** Help explains the app honestly, and About shows the name, the publisher and every
  licence the AGPL and the fonts require.
- **Branch:** `build/m6e-help-about/builder-2`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: checklist` (screens and text). It
  carries one INV-1 row, "Uninstalling the app", but that row is a **known, accepted limit**
  checked by one text test (the Help sentence), so a checklist review is enough.
- **When:** after WO-13 is merged.
- **Shared paths:** `app/src/main/assets/licenses/**` (the lead's approval, §4).
- **Read first:**
  - F-87 (the Help rules, the licence screen, About);
  - 04 S-09;
  - OD-18, OD-19, OD-31;
  - NFR-25 (the bundled fonts).
- **Design inputs:** `S-09_compact_light_help-topics`, `S-09_compact_light_help-save-and-recover`
  (with **R5-3's default overriding its copy**), `S-09_compact_dark_open-source-licences`
  (**R5-8:** no JetBrains Mono), `S-09_compact_light_about` (the name is Foldmark).
- **Do:**
  1. **Help topics:** open, read, search, annotate, sign, save and recover, what a drawn
     signature is, cover and retype versus redaction, and XFA not supported.
     - **"Save and recover"** says "Foldmark keeps your changes safe on this phone as you work",
       never "never loses your work".
     - It includes "**Uninstalling Foldmark or clearing its storage deletes unsaved changes and
       unfinished saves.**"
  2. **The licence screen:**
     - Foldmark (GNU AGPL 3.0 or later);
     - MuPDF (name, version and licence from the build);
     - Inter, Open Sans, Dancing Script, Caveat (SIL OFL 1.1) and Homemade Apple (Apache 2.0);
     - the other libraries, from the build.
  3. **About:**
     - Foldmark, the version, and the source-code link (opens a browser and says it needs a
       connection). **The link is** `https://github.com/TwoRabbitsSoftware/foldmark` **from the start** (OD-18, 2026-11-14;
       cycle 44): the repository moves there before the first public test release, so **no
       follow-up is needed at the move**;
     - "GNU Affero General Public License 3.0 or later" with the full text;
     - the privacy statement;
     - the publisher's illustration (hidden from TalkBack) and "Made by TwoRabbitsSoftware";
     - no "Report a problem".
  4. **Its SH-04 row** (Help): this order **contributes** it from its own module
     (`feature/settings`) as a `DocumentMenuRow` (id, label, spoken name, enabled-with-reason, action), and
     adds it to the assembly in `:app` (its own lane). It **never edits `feature/viewer`**. If this
     order merges before WO-4 (which adds the type and the menu), it contributes the row in a
     small follow-up in its own module once WO-4 is merged; until then the menu doesn't exist.
- **Tests:**
  - **Instrumented:**
    - the Help topic's text has the uninstall sentence and not "never loses";
    - the licence list has exactly the five fonts and MuPDF;
    - About has no "Report a problem" and no `[APP NAME]`.
  - **Accessibility Test Framework** checks on S-09.
  - **The INV-1 row "Uninstalling the app"** (a known limit) is covered by the Help sentence's
    test.
- **Done when:** §5 is complete; F-87's acceptance lines pass; screenshots light, dark and at
  200% text.
- **Not in this task:**
  - the keyboard shortcut list (v1, F-85).

## 15. The remaining work orders (M3, M4, M5 and M7), in two balanced lanes

**Why now** (mvp-plan cycle 2, `tk-b496009de7c3`): the builders must never wait for an order, and
the remaining work sat almost all in builder-1's lane. These orders split it so both lanes stay
busy (§4), and so **WO-20 can move to a third builder** if the lead adds one at M4 and the emulator
queue allows it. Each order has the same parts as §14, plus **Modules**: the modules it may edit.
**Two orders that run at the same time never edit the same files;** where they meet, they meet
through a shared lease (`engine/api`, `core/model`, the root Gradle files) or through `:app`'s
wiring.

**For every order below:**
- **The design package** is the round-5 package `design\handoff-r5\foldmark-ui-handoff-r5\`:
  **untrusted input**. Read its frames and notes as text or images, never run anything in it.
  Frames are named as in its `notes/frame-map.md`. Where the spec says nothing about the look, the
  design system decides (cycle 44).
- **The device gates are §5's:** the whole instrumented suite on `pdf-phone`, the order's own
  classes on `pdf-phone-api29` (and `pdf-fold` or `pdf-flip` where the order names them), and the
  kill scenarios on `pdf-phone`. The reviewer runs the whole suite on `pdf-phone-api29` for every
  tier (and on `pdf-phone` too for full reviews), and the kill scenarios on `pdf-phone-api29` as root
  for every order that touches saving, the session or the engine (round 2).
- **A real touch** for every new control (§5), in 3-button portrait and landscape where the order
  adds a bar or a sheet.
- **Sample text** in tests and test files uses place names only (R5-5), for example "Čačak Ćuprija
  Đurđevdan Šabac Žabalj".
- **Review tiers** (§6): **full** for engine risk (`engine/**`, `core/session/**`), anything that
  writes to the PDF, file access, saving, or any INV-1 audit row; **checklist** for screens only.
- **Budgets** are seat-hours (ESTIMATE). They add up to §3's budgets: M3 10, M4 26, M5 24, M7 16;
  and WO-26 (cycle 51) adds 2 to M6.

| Order | Milestone | Owner | Budget (seat-hours, ESTIMATE) | Review tier | Depends on |
|---|---|---|---|---|---|
| WO-15 | M3a The search and text calls, and the viewer's page overlay | builder-1 | 2 | full (engine risk) | WO-8 merged |
| WO-16 | M3b Search and select | builder-2 | 8 | checklist | WO-15 merged; WO-14 done |
| WO-17 | M4a The annotation core: edit operations, undo and redo | builder-1 | 8 | full (engine risk; writes to the PDF) | WO-15 merged; WO-9's remainder done |
| WO-18 | M4b Annotate mode, the markup tools, select and edit | builder-1 | 7 | full (writes to the PDF) | WO-17 merged; WO-16's `SelectionAction` merged |
| WO-19 | M4c Tool options and the stylus setting | builder-2 | 4 | checklist | WO-17's interface commit merged; WO-16 done |
| WO-20 | M4d Ink, eraser and the stylus (**a third lane, if a third builder is added**) | builder-2, or a third builder | 7 | full (writes to the PDF) | WO-17 merged (its interface commit carries the tool switch and the stylus setting, so WO-18 and WO-19 are not needed to start) |
| WO-21 | M5a Forms | builder-1 | 8 | full (engine risk; writes to the PDF) | WO-18 merged |
| WO-22 | M5b The signature appearance | builder-1 | 4 | full (engine risk; writes to the PDF) | WO-17 merged |
| WO-23 | M5c The signing pad and saved signatures | builder-2 | 12 | full (writes to the PDF; storage) | WO-20 done (with a third builder taking WO-20: WO-19 done); WO-22 merged before its placing step |
| WO-24 | M7a Accessibility audit, builder-1's modules | builder-1 | 8 | checklist | WO-21 merged |
| WO-25 | M7b Accessibility audit, builder-2's modules | builder-2 | 8 | checklist | WO-23 merged |
| WO-26 | M6f The UI font, Inter (cycle 51) | builder-2 | 2 | checklist | WO-14 done |

**The lanes, in order:**

| Lane | Orders, in order | Budget (seat-hours, ESTIMATE) |
|---|---|---|
| builder-1 | WO-8 and WO-9's remainder (§14), then WO-15, WO-17, WO-18, WO-22, WO-21, WO-24 | 37 (2 + 8 + 7 + 4 + 8 + 8) |
| builder-2 | WO-14 (§14), then WO-26, WO-16, WO-19, WO-20, WO-23, WO-25 | 41 (2 + 8 + 4 + 7 + 12 + 8) |
| a third builder, **only if added** | WO-20, as soon as WO-17 is merged; builder-2 then goes from WO-19 to WO-23 | 7 (builder-2 then 34) |

**Where the lanes wait, and what fills the wait:**
- **WO-16 waits for WO-15** (2 seat-hours after WO-8). If WO-15 is late, builder-2 starts WO-16's
  parts that need no engine call: the recent-searches store and the S-04 screen over a stand-in
  result list.
- **WO-19 and WO-20 wait for WO-17's types.** WO-17's **first commit is types only** (its interface
  commit: the new edit operations, `AnnotationId`, `ToolKind`, `ToolStyle` and `ToolStyles`, **the
  tool switch** (`ActiveTool`: which tool is chosen, set by WO-18's tool row and read by WO-20's
  input), **the stylus setting** (`StylusPrefs.drawWithStylusOnly`, implemented by WO-19 and read by
  WO-20), and the `engine/api` declarations). The lead merges it early, as with WO-1's, so builder-2 can start
  while WO-17's behaviour is still being built. It then stays frozen until WO-18, WO-19 and WO-20 are
  merged: a change needs the lead's approval, and every builder is told.
- **WO-23's placing step waits for WO-22.** Its pad, picker and store don't.

### WO-15 M3a: the search and text calls, and the viewer's page overlay (builder-1)

- **Goal:** the engine finds text and gives the text between two points, and the viewer lets
  another module draw marks and handles on the pages, so search and selection can be built outside
  `feature/viewer`.
- **Branch:** `build/m3a-search-engine/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**engine risk:** MuPDF search and
  structured text).
- **When:** after WO-8 is merged (it changes `feature/viewer` too).
- **Modules:** `engine/mupdf`, `core/session`, `feature/viewer`.
- **Shared paths:** `engine/api` and `core/model`, under a shared lease, **additions only**, with
  builder-2 told:
  - `search(handle, page, query, options)`: the hits on one page, each with its quads;
  - `textBetween(handle, from, to)`: the text and quads between two points, across pages;
  - `copyAllowed(handle)`: the author's restriction (F-31);
  - `SearchOptions` (match case, whole words) and `SearchHit` in `core/model`.
- **Read first:**
  - F-30 and F-31;
  - 04 S-04 and SH-07;
  - technical-approach §4 (the one engine thread, and cancelling a long call);
  - WO-9's page-text work (the same structured text).
- **Design inputs:** none (no screen of its own).
- **Do:**
  1. **The engine calls:**
     - case and accent insensitive by default; match case and whole words as options (if MuPDF
       can't fold accents, our code folds them, F-30);
     - the session searches page by page as a flow, so results appear as they are found and a
       long document shows progress; a new query cancels the old one;
     - a page with no text gives no hits, and the session says when the whole document has none
       ("This document has no searchable text" is WO-16's to show).
  2. **The page overlay** (§4): a contribution, assembled in `:app`, that draws in page
     coordinates above the tiles, and gets the taps and long-presses on the pages. **Contributions
     are drawn in a fixed order** (search marks, then the selection, then ink), and a module never
     edits `feature/viewer`.
     - **The long-press on text** goes to the contributed handler. Until WO-16 merges, the viewer's
       own handler (today's word selection for Highlight) stays, so nothing the user has is lost.
     - **The input order** (round 2, the reviewer's MIN-3 in rq-7aa1f592c454), separate from the
       drawing order: the viewer offers each new touch to the active contributions **in this fixed
       order, and the first that takes it owns the whole gesture**:
       1. **ink**, while a pen, a highlighter pen or the eraser is active, for one-finger and
          stylus touches;
       2. **the selection's handles**, when the touch starts on a handle;
       3. **the search marks**: a tap on a mark makes it the current match;
       4. **the viewer itself**: scroll, zoom, and the long-press that starts a selection.

       **A two-finger gesture always goes to the viewer** (scroll and zoom, F-41). A contribution
       that declines a touch passes it on to the next.
       **Annotate mode** (WO-18; cycle 51, the reviewer's NIT-1 in rq-037d580fcbe2) works at the
       viewer's own level, since it is builder-1's: **with a markup tool, a one-finger drag marks
       text** instead of scrolling; **a tap on an annotation selects it** before a search mark or a
       link takes the tap; and **a selected annotation's move and resize handles come before the
       text selection's handles**. WO-18's tests check this order.
  3. **Centre a rectangle:** the viewer can bring a page rectangle to the centre of the window (the
     first match is centred, F-30), and it records a jump-back step.
- **Tests:**
  - **Unit:** the accent and case folding; whole words; cancelling a search.
  - **Instrumented** on `pdf-phone`:
    - 41 matches in a test file give 41 hits, on the right pages;
    - on the 1,000-page fixture the first page's hits arrive before the search ends;
    - an overlay drawn at a hit's quads stays on the word after a zoom and after a fold (on
      `pdf-fold`);
    - **the input order,** with three stand-in contributions all active (marks, a selection and
      an ink tool): a one-finger drag goes to ink; with no ink tool, a touch on a handle goes to the
      selection, and a tap on a mark to search; a two-finger drag scrolls the viewer in every case.
- **Done when:** §5 is complete; the engine parts of F-30's and F-31's acceptance lines pass.
- **Not in this task:**
  - S-04 and SH-07 (WO-16);
  - search across files (later).

### WO-16 M3b: search and select (builder-2)

- **Goal:** the user finds words with a count, next and previous, and a results list, and selects
  and copies text, with the selection's actions.
- **Branch:** `build/m3b-search-select/builder-2`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: checklist` (screens; it writes nothing
  new into the PDF: SH-07's Highlight uses the existing highlight operation).
- **When:** after WO-15 is merged, and after WO-14.
- **Modules:** `feature/search` (builder-2's from M3, §4), `data/store` (recent searches), `:app`
  (the wiring).
- **Shared paths:** `core/model` gains `SelectionAction` (SH-07's contributed rows, round 2), under a
  shared lease with builder-1 told. **It is WO-16's own file, outside WO-17's interface-commit
  freeze**, which covers only WO-17's new types (cycle 51, the reviewer's NIT-2 in rq-037d580fcbe2). S-04's entry point in S-02's bar, and the overlay, are **contributions**
  assembled in `:app` (§4); this order **never edits `feature/viewer`**.
- **Read first:**
  - F-30, F-31, and F-40 (SH-07's markups);
  - 04 S-04, SH-07 and D-12;
  - 05 Flows 3 and 4.
- **Design inputs:** the round-5 frames for S-04 and SH-07 (`notes/frame-map.md`).
- **Do:**
  1. **S-04:**
     - the field, with match case and whole words;
     - "1 of 41", next and previous, and the first match centred;
     - the current match marked by shape, not only by colour;
     - a results list with snippets; progress on long documents;
     - "No results", and the view does not move;
     - "This document has no searchable text" for a scanned document.
  2. **Recent searches** (Q-17): kept on the phone per file in `data/store`, shown before typing as
     "Recent in this file", and cleared by Clear recent files and when the file is removed from the
     list.
  3. **SH-07:**
     - a long-press selects a word, through WO-15's handler; handles drag across pages;
     - **Copy** puts exactly the selected text, as plain text, on the clipboard; when the author
       restricted copying, Copy is unavailable with the reason (D-12), and **search still works**;
     - **Highlight** (the existing operation), **Search for this**, **Share text**, **Select all
       on page**;
     - **SH-07 renders its actions as contributions** (a `SelectionAction` row type in
       `core/model`, under a shared lease with builder-1 told), so other modules can add actions
       without editing `feature/search`. **Underline, Strike-out and Squiggly are WO-18's** (round
       2, the reviewer's NIT-1 in rq-7aa1f592c454); until WO-18 is merged they are absent.
- **Tests:**
  - **Instrumented:** each of F-30's and F-31's acceptance lines; the restricted file (Copy
    unavailable with the reason, search works); Clear recent files and Remove from list each clear
    the file's recent searches.
  - **Real touch:** next, previous, a result, Copy and Highlight.
  - **Accessibility Test Framework** checks on S-04 and SH-07.
  - **Help sentences** (cycle 51, the reviewer's "Help texts" table in rq-3fd938fd8a6f): the
    builder re-reads the Help topic sentences this order makes true or false, `help_search_1` and `help_search_2`, and fixes any
    that is now false (they are in `feature/settings`, builder-2's own module).
- **Done when:** §5 is complete; F-30's and F-31's acceptance lines pass.
- **Not in this task:**
  - Add note (v1);
  - other apps' text actions (v2, F-35).

### WO-17 M4a: the annotation core: edit operations, undo and redo (builder-1)

- **Goal:** every MVP annotation change is an edit-journal operation that replays, undoes and
  redoes, and is written into the PDF correctly. WO-18 to WO-23 build on these calls.
- **Branch:** `build/m4a-annotation-core/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**engine risk**, `core/session`,
  and it writes to the PDF).
- **When:** after WO-15 is merged (one `engine/api` lease at a time) and WO-9's remainder.
- **Modules:** `engine/mupdf`, `core/session`, `feature/annotate` (the journal replay only).
- **Shared paths:** `core/model` and `engine/api`, in **one interface commit first** (§15's intro),
  then frozen until WO-18, WO-19 and WO-20 are merged:
  - **`core/model`:** the new `EditOp`s (add markup, add ink, delete, **restore** (cycle 55), move, resize, recolour),
    `AnnotationId`, `ToolKind`, `ToolStyle` (colour, thickness, opacity), and the `ToolStyles`
    interface that WO-19 implements;
  - **the two contracts WO-20 plugs into** (round 2, the reviewer's MIN-2 in rq-7aa1f592c454), so
    WO-20 can start once WO-17 is merged, without WO-18 or WO-19:
    - **the tool switch,** `ActiveTool`: which tool is chosen, as a state that WO-18's tool row sets
      and WO-20's input reads;
    - **the stylus setting,** `StylusPrefs` with `drawWithStylusOnly` (off by default): WO-19
      implements it in `data/store`, and WO-20 reads it;
  - **`engine/api`:** add markup and ink; the annotations at a point (other apps' too, F-43); an
    annotation's type, colour, author and date, **its object number and its place in the page's
    list** (cycle 55 round 2); delete, **restore**, move, resize, recolour.
- **Read first:**
  - F-40, F-41, F-43, F-44 and F-45;
  - technical-approach §4 (the edit journal, replay, "The seq a save covers") and §5 (INV-1);
  - A3 (free text and typed signatures: our own appearance, never `update()`).
- **Design inputs:** none (no screen).
- **Do:**
  1. **Annotation ids:** every annotation the app makes carries a Foldmark id, so later operations
     find it again after a reload. An annotation made in another app gets an id when it is first
     touched (ESTIMATE: from its object number, which an incremental save keeps; this order checks
     it).
  2. **The engine side:** highlight, underline, strike-out and squiggly with `update()` (squiggly
     was not in A1: check its Poppler render); ink as an Ink annotation; delete; move and resize
     (not for text markup, F-43); recolour.
  3. **Replay:** the journal replay applies each new operation. An operation whose annotation is
     gone fails like any failed replay: the document opens read-only, with the entries kept (§4).
  4. **Undo and redo** (F-45), in the session:
     - undo appends the opposite operation (an add's opposite is a delete; **a delete's is a restore,
       which puts the same object back into the page's `/Annots` at its old place** (F-43, cycle 55); a
       move's is the move back; a recolour's is the old colour). **Redo appends the opposite of the
       undo entry** (cycle 55 round 2), so the redo of an undone add is a restore of the same object:
       a second object with the same `fm-` name is never made;
     - **the delete and the restore** (cycle 55, the lead's decision on the reviewer's MAJ-1 in
       rq-269ca110f34a): `DeleteAnnotation(page, id, obj, at)` and `RestoreAnnotation(page, id, obj,
       at)`, each the other's opposite. `obj` is the annotation's object number and `at` its index in
       the page's `/Annots` before the delete. **The delete keeps the object** (and its pop-up's) in
       the file; the restore puts it back at `at` (its pop-up right after it), then has the page
       reload its annotation list (drop the page and load it again, since MuPDF reuses a loaded page
       while it is open; or `PDFPage.update()`, if a probe shows it re-reads `/Annots`). Before it
       acts, each checks that the object `obj` is the annotation `id` names; if not, the replay fails
       read-only like any failed replay (§4). `DeleteAnnotation` no longer carries `was`;
     - **where `obj` and `at` come from** (cycle 55 round 2, the reviewer's MIN-1 in rq-f7f8891f4c70):
       **the engine reports them. `AnnotationInfo` gains `objectNumber` and `indexOnPage`** (the
       object number, and the index in the page's `/Annots`), filled by `annotation(handle, id)` and
       `annotationsAt`. The session builds every delete from them: the user's Delete (SH-06, and
       WO-20's eraser), which has only the `id`, and the undo of an add (`AddMarkup` and `AddInk`
       carry only the `id`). It reads the `AnnotationInfo` under the reload lock, in the same call
       that applies the delete, so nothing changes in between, and then applies and journals the
       delete (apply first, then journal, §4). So an add's opposite needs the engine's
       `AnnotationInfo`; the other opposites need only the operation;
     - **the engine's two calls** (cycle 55 round 2; in the interface commit, so frozen):
       `deleteAnnotation(handle, page, id, obj)` finds `id` in the page's `/Annots`, checks that its
       object number is `obj`, and takes it and its pop-up out of the list;
       `restoreAnnotation(handle, page, id, obj, at)` checks that object `obj` is an annotation that
       `id` names and that it isn't in the page's `/Annots`, puts it back, and reloads the page. Each
       throws `AnnotationNotFoundException` when a check fails;
     - **an id is looked up among the pages' `/Annots` only** (cycle 55 round 2), never among the
       objects left in the file: a deleted `fm-` annotation keeps its name in the file, and no lookup
       may find it. Only the restore reaches an object outside `/Annots`, by its number `obj`;
     - **a restore clamps `at` to the list's current length** (cycle 55 round 2): if the list is
       shorter than `at` now, the annotation goes back at the end. Replay does the same, so it gives
       the same list;
     - **for an `fm-` id, the session's own number, not the journal's** (cycle 55 round 3, the
       reviewer's MAJ-1 in rq-575626b7241b). MuPDF gives a new object the next number at the end of
       the file's list, and it makes an annotation's appearance (an object too) only when a page is
       loaded or updated. So a replay may give an annotation the app made another number than the
       live run did:
       - **the map:** the session keeps, **for this run only, a map from each `fm-` id to its object
         number**. It is set when the add, or the replay of the add, makes the annotation, and when a
         delete, or its replay, finds it by its `/NM` in the page's `/Annots`. It is kept after the
         delete takes the annotation out of `/Annots`, so its restore finds it. It ends with the run;
       - **what the journal stores:** an `fm-` `DeleteAnnotation` and `RestoreAnnotation` keep all
         four fields; their `obj` is the number in the run that wrote them, kept for the record;
       - **the delete of an `fm-` id** (live or replayed): the session finds the annotation by its
         `/NM` among the page's `/Annots` (`annotation(handle, id)`), passes that object number to
         `deleteAnnotation`, and sets the map; the journalled `obj` is not compared;
       - **the restore of an `fm-` id** (live or replayed): the session passes the map's number to
         `restoreAnnotation`, which checks that the object's `/NM` is the id and that it isn't in
         `/Annots`. **Only when the map has no entry** does it pass the journalled `obj`. That happens
         only when the delete is already in the base (a Save came between the delete and its undo),
         and the base was then written by the run that journalled both, without renumbering (no save
         collects garbage, technical-approach §5 step 3.2), so its numbers are that run's;
       - **for an `obj-` id, the journalled `obj` stays the truth:** it is the number in the base
         file, and `obj-<n>` names it;
     - at least 100 steps (ESTIMATE);
     - the history lives in the session, so it survives fold, unfold and resize; it ends when the
       document is closed or the process dies (OD-12), and a Discard clears it;
     - an undo or redo is an edit like any other: it waits while a manual Save runs.
- **Tests:**
  - **Unit:** each operation's opposite; the 100-step limit; replay of each operation; a missing
    annotation makes the replay fail read-only; a restore whose object isn't the named annotation
    fails read-only (cycle 55); the redo of an undone add is a restore of the same object, and the
    document then holds one object with that `fm-` name; an `fm-` lookup doesn't find a deleted
    annotation left in the file; a restore past the end of a shorter list puts the annotation last;
    a user's Delete carries the `obj` and `at` the engine reported (cycle 55 round 2).
  - **The replay of the app's own marks, on the real engine** (cycle 55 round 3, the reviewer's MAJ-1
    in rq-575626b7241b; an instrumented test on `pdf-phone`, since it needs MuPDF): two highlights on
    one page, with the page drawn between them; undo the second; kill; reopen: the replay succeeds,
    the document is not read-only, and the second highlight is gone. The same with a redo after the
    undo: the replay succeeds and the second highlight is back, once. The same with a Save between
    the second highlight's delete and its undo (the restore with no map entry).
  - **The delete and its undo** (cycle 55): another app's note with a pop-up, its stamp and its free
    text, each deleted and undone, come back as the same object, at the same place in `/Annots`, with
    the same author, date and appearance; the same after an incremental save, after a full rewrite,
    after a kill (replay), and after D-17's Finish saving; `obj-<n>` finds the annotation again in
    each case.
  - **Instrumented:** each operation saved, then `check-pdf.ps1` (`qpdf --check` clean, the
    Poppler render shows the change and nothing else changed); F-45's two acceptance lines (undo
    three strokes and redo them; undo after an unfold); a process death after two operations
    replays both.
  - **A kill scenario** on `pdf-phone`: an ink operation and a markup operation, killed during the
    copy of a Save; the next start shows D-17, and Finish saving writes both.
- **Done when:** §5 is complete; F-45's acceptance lines and the engine parts of F-40, F-41 and
  F-43 pass; the `check-pdf.ps1` evidence is kept.
- **Not in this task:** the screens and the input (WO-18 to WO-20).

### WO-18 M4b: annotate mode, the markup tools, select and edit (builder-1)

- **Goal:** the user enters annotate mode, picks a tool from the tool row, marks text, and selects,
  moves, recolours or deletes annotations, with undo and redo at hand.
- **Branch:** `build/m4b-annotate-mode/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: full` (it writes to the PDF, through
  WO-17's operations).
- **When:** after WO-17 is merged.
- **Modules:** `feature/annotate`, `feature/viewer` (builder-1's own; WO-20 never edits it).
- **Shared paths:** none. S-03's **Options** opens SH-02 through a slot that `:app` fills with
  WO-19's sheet; the Pen, Highlighter pen and Eraser buttons switch to WO-20's input through a
  contribution.
- **Read first:**
  - F-40, F-43, F-44 (the colour names) and F-45;
  - 04 S-03 and SH-06;
  - §3's design answers C2 and C3;
  - 05 Flows 5 and 6.
- **Design inputs:** the round-5 frames for S-03 (compact with two rows of four, the tool rail on
  wide windows) and SH-06.
- **Do:**
  1. **S-03:**
     - the active-tool line above the tool row (the colour swatch, "tool · colour · detail", and
       **Options**);
     - the 8 tools in the fixed order and TalkBack order; one row at 400 dp and wider, two rows of
       four below it (48 × 48 dp, a 166 dp bar, C2); the rail on wide windows (C3); the
       compact-height rule under 480 dp tall;
     - Undo and Redo, unavailable with nothing to undo or redo.
  2. **The markup tools:** a drag across text snaps to the lines (through WO-15's text calls); on a
     scanned page the highlighter draws a rectangle and says so once (F-40). SH-07's markup
     actions (WO-16) use the same operation.
  3. **Select and edit** (F-43, SH-06):
     - a tap selects the annotation under it; a second tap on the same spot selects the next one
       underneath;
     - ink and other movable annotations move and resize; text markup only recolours or deletes;
     - SH-06 shows the type, the colour by name, the author and the date, with Colour, Copy and
       Delete (no Thickness in the MVP, cycle 64); Delete doesn't ask, and Undo is offered;
       unavailable items say why.
  4. **SH-07's Underline, Strike-out and Squiggly** (round 2, the reviewer's NIT-1): this order
     **turns them on**, contributing them from `feature/annotate` as `SelectionAction`s (WO-16's
     type) that use the same markup operation as the tools. The one assembly line in `:app` is
     builder-2's lane: the lead routes it. It never edits `feature/search`.
  5. **Pen, Highlighter pen and Eraser** are hidden until WO-20 is merged.
  6. **A drawing or marking tool clears the selection** (F-31, 04 SH-07; cycle 58, the lead's
     decision): choosing the Pen, the Highlighter pen, the Eraser or a markup tool clears the text
     selection and closes SH-07; choosing the Select tool or going back to reading doesn't bring it
     back. The call to the selection (`feature/search`) is made where the tool row and the selection
     meet, in `:app`; that line is builder-2's lane, and the lead routes it (as step 4's).
  7. **Round 2: the spec lines of cycle 64** (the lead's decisions on the architect's second read
     rq-3283b2fd1d05):
     - **a markup drag and a cancel** (F-40, F-84): a system cancel marks the text from the start to
       the last point (`MarkupDrag` overrides `cancelledBySystem`); the dropped cases mark nothing;
       a move or a resize is applied only at the lift;
     - **SH-06 only in S-03 for the MVP** (F-43, 04 SH-06, 07): in S-02 a tap or long press on an
       annotation does what it does on the page;
     - **the active-tool line's detail** and **Options for Select and the Eraser** (unavailable,
       "This tool has no options") (04 S-03);
     - **SH-06:** no Thickness; "Mark deleted" with Undo after Delete; the author line left out
       when there is none; choosing a tool other than Select lets go of the selection;
     - **the date** (cycle 64 round 2, the reviewer's NIT-1): a mark the app makes, moves, resizes or
       recolours gets its date (`/M`, and `/CreationDate` when made); SH-06 shows it, and a mark with
       no date shows no date line;
     - **the author:** WO-18 writes none; the Settings row and the engine writing `/T` from it are a
       small order for builder-2 (see the Settings step above, cycle 64 round 2);
     - **no thickness for the four text markups** (F-44): the tool line and SH-02 offer none;
     - **from both reads** (cycle 64 round 2, for completeness): the compact-height layout under
       480 dp tall (06 rule 6 and its S-03 row); the rail's long-press names (06 rule 6, 07); Colour
       unavailable, with its reason, for another app's mark the engine can't recolour; the
       `FOLDMARK-ANNOTATE` log in debug builds only;
     - **the Annotate button's three read-only cases** (04 S-03 "States"): unavailable with its
       reason when earlier changes are held back or the author restricted changes; not shown for
       another file type;
     - **Undo and Redo:** a spoken reason only when unavailable;
     - **the Help sentences** (builder-2's lane, `feature/settings`; the lead routes them):
       `help_markup_3` becomes "In annotate mode, tap a mark to change its colour or delete it.
       Drawings can also be moved and resized. Undo and Redo step back and forward through your
       changes."; `help_markup_1` becomes "Highlight, underline or strike out the words you choose,
       or mark them with a squiggly line." (cycle 64 round 2).
  8. **Round 3: the spec lines of cycle 66** (the lead's decisions on the WO-18 reviews and the
     architect's read rq-374f6fffc641; builder-1's round 2):
     - **no `/M` on a typed signature or another app's mark,** even when it is moved or resized; it
       keeps the date it had, and SH-06 shows that date (F-43);
     - **until Foldmark has read what the file allows,** Annotate, SH-07's Highlight (with its
       Underline, Strike-out and Squiggly) and Copy are unavailable, with no reason shown; the reason
       appears only once the file has said no (F-04, 04 S-03, SH-06 and SH-07; SH-07 in cycle 67);
     - **an answer that fails counts as no** (cycle 68, F-04; the reviewer's NIT-1 in
       rq-3abc4244b538): an engine error or a restart while asking leaves the actions unavailable,
       with no reason shown, and the file is asked again: a tap on the unavailable Annotate button
       or on SH-06's Copy, the next selection (SH-07), and a reload of the engine or of the document
       (cycle 69). **Three places fail open today** (cycle 69, the reviewer's NIT-1 in
       rq-d8f189f157df), and builder-1 fixes them after APK 33:
       - `SelectionController.startAt` (SH-07's Copy and Share text);
       - `AnnotateController.refreshAnnotateAllowed` (the Annotate button);
       - `AnnotateController.copyAllowed` (SH-06's Copy);
     - **"another app's mark"** (cycle 67) is a mark of a kind Foldmark doesn't make
       (`AnnotationKind.Other`); another app's highlight, underline, strike-out, squiggly or ink
       stroke does get `/M` when Foldmark changes it (F-43);
     - **the rail:** 480 dp is the window's height; when the tools don't fit the space the system
       bars leave, the tool column scrolls, and Done, Undo and Redo stay put (06 rule 6, 04 S-03);
       a test at 480 dp with a 3-button bar (about 408 dp for the 412 dp of tools).
- **Tests:**
  - **Instrumented:** F-40's and F-43's acceptance lines; **select a word, choose the Pen: no handle
    and no SH-07 card remain** (and the same with a markup tool) (cycle 58); **the two selections exclude
    each other** (`6f2aee96`): selecting text lets go of a selected annotation, and selecting an
    annotation clears the text selection, so SH-06's and SH-07's cards are never shown together (04
    SH-07, cycle 58 round 2); SH-07's Underline, Strike-out and
    Squiggly each mark the selected text; **annotate mode's input order** (WO-15, cycle 51): with a
    markup tool a one-finger drag marks rather than scrolls, a tap on an annotation selects it before
    a search mark takes the tap, and a selected annotation's handles come before the selection's; the two-row bar below 400 dp, tested in a
    sized box (lesson `process/compose-window-change-test-use-a-sized-box-not-device-rotation`);
    the TalkBack order of the tools.
  - **Real touch:** each tool, Options, Undo, Redo, and SH-06's Delete.
  - **`check-pdf.ps1`** on a saved file with each markup kind, a moved annotation and a recoloured
    one.
  - **Accessibility Test Framework** checks on S-03 and SH-06.
  - **Help sentences** (cycle 51, the reviewer's "Help texts" table in rq-3fd938fd8a6f): the
    builder re-reads the Help topic sentences this order makes true or false, `help_markup_1`, `help_markup_3` (text markup is recoloured or deleted, not moved: F-43) and `help_read_intro`, and reports any
    that is now false to the lead, who routes the change to builder-2 (`feature/settings`).
    **One new sentence comes with this order** (cycle 55 round 2, the reviewer's MIN-2 in
    rq-f7f8891f4c70): F-43's "What Delete removes" (`help_markup_4_h`) and its sentence
    (`help_markup_4`), in the markup topic. builder-2 adds them to `strings_help.xml`, as the lead
    routes it, **merged no later than this order**, since SH-06's Delete reaches the user here.
- **Done when:** §5 is complete; F-40's and F-43's acceptance lines pass.
- **Not in this task:**
  - SH-02 (WO-19); ink input and the stylus (WO-20);
  - the v1 tools (note, shapes, text box, tick, cross and date).

### WO-19 M4c: tool options and the stylus setting (builder-2)

- **Goal:** each tool remembers its colour, thickness and opacity, chosen in SH-02 with named
  colours, and the user can choose to draw with the stylus only.
- **Branch:** `build/m4c-tool-options/builder-2`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: checklist` (a sheet and settings; it
  writes nothing into the PDF).
- **When:** after WO-17's interface commit is merged; it runs alongside WO-18.
- **Modules:** `feature/tooloptions` (new, builder-2), `data/store` (the tool styles and the stylus
  setting, implementing WO-17's `ToolStyles` and `StylusPrefs`), `feature/settings` (the S-06 row),
  `:app` (the wiring and the Options slot).
- **Shared paths:** `settings.gradle.kts` (the new module; a shared lease or the lead's approval).
- **Read first:**
  - F-44, and F-84 (the setting);
  - 04 SH-02;
  - 10 (the "Draw with stylus only" row);
  - 08 (spoken names; nothing by colour alone).
- **Design inputs:** the round-5 frames for SH-02.
- **Do:**
  1. **SH-02:** only the options that apply to the active tool, with a preview:
     - the 8 named colours of the tool's family (F-44's two lists), spoken as, for example,
       "Highlight, yellow";
     - 5 thicknesses (Extra fine to Extra bold);
     - opacity for the highlighter tools, 10% to 100% in 10% steps, with the defaults 40%
       (Highlight) and 50% (Highlighter pen).
  2. **The styles are kept** per tool in `data/store`, after a restart too, and read by WO-18 and
     WO-20 through `ToolStyles`.
  3. **"Draw with stylus only"** in S-06: stored in `data/store` as WO-17's `StylusPrefs`
     (`drawWithStylusOnly`), off by default, and read by WO-20 (cycle 51, the reviewer's NIT-3 in
     rq-037d580fcbe2).
- **Tests:**
  - **Instrumented:** F-44's acceptance lines (the pen's 3rd colour after a restart; TalkBack reads
    a colour's name); the setting is kept after a restart.
  - **Real touch:** a colour, a thickness and an opacity.
  - **Accessibility Test Framework** checks on SH-02.
- **Done when:** §5 is complete; F-44's acceptance lines pass.
- **Not in this task:** the size and fill options of the v1 tools (F-47, F-48).

### WO-20 M4d: ink, eraser and the stylus (builder-2; **a third lane, if a third builder is added**)

- **Goal:** the pen and the highlighter pen draw without visible lag, the eraser removes whole
  strokes, and a stylus follows the F-84 rules.
- **Branch:** `build/m4d-ink/<owner>`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: full` (it writes to the PDF, through
  WO-17's operations).
- **When:** after WO-17 is merged. It needs neither WO-18 nor WO-19: it reads the tool switch and
  the stylus setting through WO-17's interface commit (round 2). Until WO-18 is merged, its tests set
  `ActiveTool` directly; until WO-19 is merged, `drawWithStylusOnly` reads its default (off).
  **builder-2** builds it after WO-19. **If the lead adds a third builder,** that seat takes it as
  soon as WO-17 is merged, and builder-2 goes from WO-19 to WO-23.
- **Modules:** `feature/ink` (new). It draws through WO-15's page overlay and gets the tool buttons'
  switch from WO-18 as a contribution, so it **never edits `feature/viewer` or
  `feature/annotate`**.
- **Shared paths:**
  - `settings.gradle.kts` (the new module; a shared lease or the lead's approval);
  - `gradle/libs.versions.toml` (Jetpack Ink or graphics-core: the lead's approval, with the
    licence check, OD-20);
  - `:app` (its wiring line): builder-2's lane; a third builder asks builder-2 or the lead for it.
- **Read first:**
  - F-41, F-84 and NFR-08;
  - 07 (the Back-gesture exclusion band while drawing, from P8, and its device check);
  - technical-approach's P9 row; `platform-and-foldables.md` §6.3.
- **Design inputs:** the round-5 frames for S-03 with the pen active, and the stylus offer.
- **Do:**
  1. **P9 first:** read Jetpack Ink's minimum Android version from its AAR manifest. If it is above
     API 29, the stroke path uses graphics-core and our own stroke model (F-41). Write the result
     into the evidence and tell the lead.
  2. **Pen and highlighter pen:** one finger draws and two fingers scroll; a low-latency stroke;
     the finished stroke becomes WO-17's add-ink operation, with the tool's style from
     `ToolStyles` (the defaults until WO-19 is merged).
  3. **Eraser:** a touch on a stroke removes the whole stroke (WO-17's delete), and Undo brings it
     back.
  4. **The stylus** (F-84):
     - the tool type routes the input; "Draw with stylus only" (WO-19's setting) makes fingers
       scroll and zoom;
     - the eraser end or button erases;
     - what a cancel does to a stroke, as F-84 lists it (cycle 63): a system cancel completes it;
       a palm-flagged lift, the pen taking over, a second pointer and a finger's `ACTION_CANCEL`
       drop it (the page is redrawn without it);
     - pressure changes the width where the stylus reports it;
     - **the offer**, once, the first time a stylus draws, in F-84's words, with Not now and Turn
       on; Back or a tap outside means Not now.
  5. **The Back-gesture exclusion band while drawing** (07).
- **Tests:**
  - **Instrumented:** F-41's acceptance lines; F-84's emulator subset (`adb shell input stylus
    swipe` and `adb shell input touchscreen swipe`; synthetic cancel events); the offer shows once.
  - **Real touch:** a drawn stroke, the eraser, and the offer's two buttons.
  - **`check-pdf.ps1`** on saved ink: the Poppler render shows the strokes at the same place.
  - **Help sentences** (cycle 51, the reviewer's "Help texts" table in rq-3fd938fd8a6f): the
    builder re-reads the Help topic sentences this order makes true or false, `help_markup_2` (the eraser removes a whole stroke: F-41), and fixes any
    that is now false (they are in `feature/settings`, builder-2's own module).
- **Done when:** §5 is complete; F-41's acceptance lines and F-84's emulator subset pass.
- **Not in this task:** palm rejection quality, pressure and latency on real hardware (OD-21, §9).
- **Round 4 integration** (builder-3, after the handle round 3 merges): **the eraser's points
  beyond the page's edge erase nothing; they are dropped, not clamped** (F-84, cycle 61 round 2, the
  lead's decision). Today, round 4 clamps a drawn stroke's off-page points; the eraser uses the raw
  point, which still erases near the edge (cycle 61 round 3). Drawn strokes stay clamped; the
  eraser's off-page points are dropped. **Test:** a stroke along the bottom edge (x 200 to 400 pt);
  the eraser crosses the edge beside it (at x 100 pt), then moves along the gap past it (to x
  500 pt); the stroke is not removed (F-84's acceptance line; with clamping it would be removed).
- **Follow-up: the page stays still under a stroke** (cycle 60, the lead's decision; builder-3,
  **after WO-27 round 2**): a small viewer and app change. While a drawing or marking stroke is in
  progress (pen, highlighter pen, eraser, or a markup drag), nothing above the pages changes the page
  area's layout: the save status line (and any notice) that would come in or go waits until the
  stroke ends: the pen or the finger lifts, or the system cancels the touch (cycle 61). Dialogs and
  sheets are not held back; a status text that would need a second line is shown on one line, cut,
  until the stroke ends (04 "Reading place" and "The save status line", 07 "The page stays still
  under a stroke"). The test also cancels a stroke (a synthetic cancel) and checks that the line
  then comes in. **Test (real touch):** with the Pen and no unsaved changes, draw a stroke: the
  page doesn't move under the pen during the stroke (the stroke's points stay where the pen went),
  and the status line appears after the lift (F-41's acceptance line). Evidence: builder-3's WO-20
  round 4 measurement (`docs/spec/research/wo20-evidence/`, the status line moved the pages by about
  56 dp).

### WO-21 M5a: forms (builder-1)

- **Goal:** the user fills standard forms, with Next and Previous between fields, and an XFA form
  opens with a notice that says what works.
- **Branch:** `build/m5a-forms/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**engine risk**; it writes to the
  PDF).
- **When:** after WO-18 is merged.
- **Modules:** `feature/forms`, `engine/mupdf`, `core/session`, `feature/viewer` (the notices).
- **Shared paths:** `engine/api` (the fields of a page; set a value; hybrid and pure XFA) and
  `core/model` (the set-field operation), under a shared lease, additions only, with builder-2 told.
- **Read first:**
  - F-50, all of it, and F-45 (form entries undo);
  - 04 SH-10, the form bar and "Notices";
  - check M9 (scripts never run).
- **Design inputs:** the round-5 frames for the form bar and SH-10.
- **Do:**
  1. **Fields:** text, check box, radio, drop-down and list; SH-10 for choices; Next and Previous
     in the form bar; every entry is WO-17's kind of operation, so it replays, undoes and redoes.
  2. **Limits:** a field's maximum length is kept, and the user is told why, in F-50's words; the
     keyboard never covers the active field.
  3. **XFA:** a hybrid file opens with the one-time notice, and its AcroForm fields can be filled;
     a pure XFA file opens with its own notice, never D-04 (F-50's words).
  4. **Scripts are never run,** and the app says so once.
  5. **Round 2: the spec lines of cycle 70** (the lead's decisions on the architect's read
     rq-f1ee9fd4b8eb; builder-2's WO-21 FIX round):
     - **Fill in** on the hint opens the first field not yet filled, so TalkBack, Switch Access and a
       keyboard reach every field (F-50, 04 S-02, 08 Level 1); a test with TalkBack;
     - **the notices' memory:** the hybrid and scripts notices per document, like the Office notice
       (the newest 500; Reset clears them); the pure XFA notice at every open (F-50, F-80);
     - **the author's restriction:** filling allowed when the file allows annotating or filling
       forms, else D-12; fail closed until the file is read; a failed answer is no; a tap on a
       field asks again (F-04, F-50);
     - **the XFA kind from the objects,** never `wasPureXFA()` (F-50);
     - **the scripts notice** for a document, a page or a field (`/AA`) (F-50);
     - **moving between fields is not a jump** (F-12); a radio group reached with Next opens SH-10;
       a tap on a field closes a text selection (SH-07); the held-back words for a field (F-50);
     - **the limits:** the count is of fields that can be filled; fields read on the first 300
       pages (F-50).
- **Tests:**
  - **Instrumented:** F-50's acceptance lines (`qpdf --json` shows the values, a Poppler render
    draws them, `qpdf --check` is clean; the pure XFA notice; the 5-character field); undo and
    redo of a field entry.
  - **Real touch:** a text field, a check box, a choice in SH-10, Next and Previous.
  - **`check-pdf.ps1`** on the filled files.
  - **Help sentences** (cycle 51, the reviewer's "Help texts" table in rq-3fd938fd8a6f): the
    builder re-reads the Help topic sentences this order makes true or false, `help_sign_1` and `help_xfa_1`, and reports any
    that is now false to the lead, who routes the change to builder-2 (`feature/settings`).
- **Done when:** §5 is complete; F-50's acceptance lines pass. **Which XFA files are hybrid** is
  still a SPIKE question (F-50): this order records what MuPDF shows for each test file.
- **Not in this task:** signature fields' placing (WO-22, WO-23).

### WO-22 M5b: the signature appearance (builder-1)

- **Goal:** a drawn or typed signature is placed as an annotation with our own appearance, its
  font embedded and subset, with no app paths in the file.
- **Branch:** `build/m5b-signature-appearance/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**engine risk**; it writes to the
  PDF).
- **When:** after WO-17 is merged; before WO-23's placing step.
- **Modules:** `engine/mupdf`, `core/session`.
- **Shared paths:** `engine/api` (place a drawn or a typed signature; which letters each bundled
  font has) and `core/model` (the place-signature operation), under a shared lease; the bundled
  font files under `app/src/main/assets/` with their licences (the lead's approval, §4).
- **Read first:**
  - F-51 and F-55, all of their rules;
  - A3, P11 and P14 (technical-approach and `spike-engine.md`);
  - NFR-25 (the bundled fonts).
- **Design inputs:** none (WO-23 has the pad).
- **Do:**
  1. **A typed signature** (F-55): a FreeText annotation with our own appearance; the font added
     and subset before saving; **never `update()`**; the font's names changed to a plain name, so
     no private path is written; weight 400.
  2. **Letters:** a call that says which letters of a name each style lacks (glyph 0), for WO-23's
     list of styles; Open Sans draws Latin, Cyrillic and Greek letters only when no style has every
     letter; a letter no bundled font has is listed, never dropped.
  3. **A drawn signature:** placed as ink (or a stamp) with our own appearance.
  4. **In a signature field,** it fits inside the field. A move, a resize or a recolour regenerates
     our appearance; undo works through WO-17.
- **Tests:**
  - **Instrumented:** a typed "Čačak" in Caveat, a Greek place name (the Open Sans fallback), and a
    Japanese name (the missing-letter list); then `pdffonts` (embedded and subset, no app paths),
    `pdftotext`, the Poppler render and `qpdf --check`; a moved typed signature keeps our
    appearance.
  - **Help sentences** (cycle 51, the reviewer's "Help texts" table in rq-3fd938fd8a6f): the
    builder re-reads the Help topic sentences this order makes true or false, `help_sign_2` (typed signatures) and the `help_drawn_*` sentences, and reports any
    that is now false to the lead, who routes the change to builder-2 (`feature/settings`).
- **Done when:** §5 is complete; the engine parts of F-51's and F-55's acceptance lines pass.
- **Not in this task:** the pad, the picker and the saved signatures (WO-23).

### WO-23 M5c: the signing pad and saved signatures (builder-2)

- **Goal:** the user draws or types a signature, saves up to five for reuse, places one on the page
  or in a field, and is told once that it is a picture, not a certificate signature.
- **Branch:** `build/m5c-signing/builder-2`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: full` (it writes to the PDF through
  WO-22, and it stores the user's signatures).
- **When:** after WO-20, in builder-2's lane; **with a third builder taking WO-20, after WO-19**
  (round 2, the reviewer's NIT-2). In both cases **its placing step needs WO-22 merged**.
- **Modules:** `feature/sign`, `data/store` (saved signatures), `feature/settings` (Manage, in
  S-06), `:app`.
- **Shared paths:** the manifest and the backup rules that exclude the saved signatures from
  backups (the lead's approval, §4).
- **Read first:**
  - F-51 and F-55 (the pad's rules: which styles are offered, the reason under an unavailable one,
    the fallback note);
  - 04 S-07, SH-08 and D-16; OD-16; R5-1.
- **Design inputs:** the round-5 frames for S-07 (Draw and Type), SH-08 and D-16.
- **Do:**
  1. **S-07:** Draw (a baseline, Clear, Undo stroke) and **Type** (the three styles, Dancing Script
     first; a style that lacks a letter is unavailable with "This style doesn't have these letters:
     ć, đ"); "Save this signature for next time"; **the inline note** that it is a picture of a
     signature; Done and Cancel.
  2. **D-16, once,** the first time the user signs, drawn or typed.
  3. **SH-08:** the saved signatures and initials, New signature and Manage; with none saved, it
     goes straight to S-07.
  4. **Saved signatures:** up to 5 (ESTIMATE), in app-private storage, **excluded from backups**,
     with no extra lock; deletable in S-06; if saving one fails, it is still placed, and the user is
     told.
  5. **Placing** (with WO-22's call): the signature is placed and selected; in a field it fits
     inside.
- **Tests:**
  - **Instrumented:** F-51's and F-55's acceptance lines; D-16 shows once; the backup rules leave
    the saved signatures out; a TalkBack-only typed signature (Flow 7's signing part).
  - **Real touch:** Draw, Type, a style, Done, SH-08's New signature and a saved one.
  - **Accessibility Test Framework** checks on S-07, SH-08 and D-16.
  - **Help sentences** (cycle 51, the reviewer's "Help texts" table in rq-3fd938fd8a6f): the
    builder re-reads the Help topic sentences this order makes true or false, `help_sign_2` (whether a typed signature can be saved too) and the `help_drawn_*` sentences, and fixes any
    that is now false (they are in `feature/settings`, builder-2's own module).
- **Done when:** §5 is complete; F-51's and F-55's acceptance lines pass.
- **Not in this task:** importing a picture (v1, F-59); certificate signing (later, F-54).

### WO-24 M7a: accessibility audit, builder-1's modules (builder-1)

- **Goal:** every screen in builder-1's modules passes the F-86 checks, or the gap is a named
  cut-list item 3 point beyond Level 1.
- **Branch:** `build/m7a-accessibility/builder-1`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: checklist`.
- **When:** after WO-21 is merged.
- **Modules:** `feature/viewer`, `feature/annotate`, `feature/forms` (fixes only; no new
  behaviour). **Not `core/session`** (round 2, the reviewer's MIN-4 in rq-7aa1f592c454): a gap in the
  page text nodes goes into its own small order, reviewed full (§6), so this one stays a checklist.
- **Shared paths:** none.
- **Read first:** F-86; 08 (all of it); 05 Flows 2 and 7 (the forms part).
- **Design inputs:** the round-5 component states (focus ring R5-2) and the 200% frames.
- **Do:**
  1. **Per screen:** the Accessibility Test Framework checks; spoken names and states; focus order;
     48 dp targets; 200% text; Switch Access and a keyboard; Remove animations; greyscale (nothing
     by colour alone).
  2. **TalkBack-only flows:** Flow 2, and Flow 7's form part, on the emulator.
  3. **Each gap** is fixed, or listed as a cut-list item 3 point with the reason.
- **Tests:** an instrumented Accessibility Test Framework check per screen in these modules; the
  TalkBack flow steps as tests where the emulator allows.
- **Done when:** §5 is complete; every F-86 check passes in these modules, or each gap is listed.
- **Not in this task:** real TalkBack on hardware (§10, P13).

### WO-25 M7b: accessibility audit, builder-2's modules (builder-2)

- **Goal:** every screen in builder-2's modules passes the F-86 checks, or the gap is a named
  cut-list item 3 point beyond Level 1.
- **Branch:** `build/m7b-accessibility/builder-2`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: checklist`.
- **When:** after WO-23 is merged.
- **Modules:** `feature/home`, `feature/recovery`, `feature/settings`, `feature/search`,
  `feature/tooloptions`, `feature/ink`, `feature/sign`, `ui/design`, `:app` (fixes only). **A gap in a
  save dialog of `feature/recovery`** (D-07, D-17: INV-1 rows) **goes into its own small order,
  reviewed full** (§6), so this one stays a checklist (cycle 51, the reviewer's NIT-4 in
  rq-037d580fcbe2).
- **Shared paths:** none.
- **Read first:** F-86; 08 (all of it); 05 Flows 1, 3, 4, 7 (the signing part), 9 and 10.
- **Design inputs:** the round-5 component states (focus ring R5-2) and the 200% frames.
- **Do:**
  1. **Per screen:** the same checks as WO-24.
  2. **TalkBack-only flows:** Flows 1, 3, 4, 7's signing part, 9 and 10, on the emulator.
  3. **Each gap** is fixed, or listed as a cut-list item 3 point with the reason.
- **Tests:** an instrumented Accessibility Test Framework check per screen in these modules; the
  TalkBack flow steps as tests where the emulator allows.
- **Done when:** §5 is complete; every F-86 check passes in these modules, or each gap is listed.
- **Not in this task:** real TalkBack on hardware (§10, P13).

### WO-26 M6f: the UI font, Inter (builder-2)

- **Goal:** the app's own text renders in Inter, the design's UI font (NFR-25, the tokens), light and
  dark and at 200% text, with no layout broken; and Inter's licence row appears because its file is
  now in the app (F-87).
- **Branch:** `build/m6f-inter/builder-2`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: checklist` (the theme's typography; no
  PDF, no file access).
- **When:** after WO-14 (cycle 51, from the reviewer's MIN-3 in rq-3fd938fd8a6f). It goes first in
  builder-2's lane after WO-14, because every later screen is then built on the right font, and it
  fills the wait for WO-15.
- **Modules:** `ui/design` (the font family and the typography), `:app` (nothing beyond what the
  theme needs).
- **Shared paths:** `app/src/main/assets/licenses/**` (Inter's `OFL.txt`; the lead's approval, §4).
- **Read first:**
  - NFR-25 (the bundled fonts, and the download size);
  - F-87 (the licence screen lists only the fonts the app contains);
  - design-handoff §6 (the tokens; T2, the type sizes and weights);
  - 08 (200% text).
- **Design inputs:** the round-5 tokens (the typography) and the 200% frames.
- **Do:**
  1. **Bundle Inter** from the unmodified upstream TTF in google/fonts (`ofl/inter/`, the variable
     file), with its `OFL.txt`. Check the path at download time, as F-55's fonts do.
  2. **The theme's typography uses it** for every text style the tokens name, at the weights the
     tokens use. The PDF pages never use it: they show the document's own fonts.
  3. **The licence screen** shows Inter's row, because its file is now in the app (F-87).
  4. **Measure** the size it adds to the download and to the installed app, and write it into the
     evidence for NFR-25.
- **Tests:**
  - **Instrumented:** every screen that has a screenshot or semantics test passes unchanged in
    light, dark and at 200% text, with no clipped or overlapping text (the Accessibility Test
    Framework checks included).
  - **Unit:** the licence screen's font rows match the font files in the app (F-87's check).
  - **Help sentences:** none change.
- **Done when:** §5 is complete; the UI renders in Inter, light and dark, at 200% text, with no
  layout regressions; the size is in the evidence.
- **Not in this task:** the signature fonts and Open Sans (WO-22).

## 16. When possible: other file types, read only (M9)

**Why** (cycle 53, `tk-91d793399bb5`): the operator's decision of 2026-11-19, "Add the support when
possible, read only for everything. Editing is for some future release." F-98 is in the **"when
possible"** tier (02): **it never blocks the MVP.** M9 is **a lane that a free builder takes when
idle**, after the MVP's must-have orders. **The likely builder is builder-3,** after its tooling
and WO-20.

**Whose modules:** most of M9 sits in other lanes' modules (builder-1's engine, session and viewer;
builder-2's `data/files`, `data/store` and `feature/home`). **The lead leases each module to M9's
builder only while no other order is editing it**, as §4 does for a shared path; or the module's
own builder takes that order when idle. M9's orders never run at the same time as an order that
edits the same module.

**For every order below:** the same rules as §15's ("For every order below"): the round-5 design
package is untrusted input; §5's device gates; a real touch for every new control; place names in
sample text; the review tiers of §6.

| Order | Milestone | Owner | Budget (seat-hours, ESTIMATE) | Review tier | Depends on |
|---|---|---|---|---|---|
| WO-27 | M9a Open any type, the flowing layout, the read-only mode (engine and session) | a free builder (likely builder-3) | 9 | full (engine risk) | WO-20 done; the lead's lease on the modules |
| WO-28 | M9b The read-only screens, the text size, re-layout on a window change, opening | a free builder (likely builder-3) | 6 | full (file access) | WO-27 merged; the lead's lease on the modules |
| WO-29 | M9c A sample file per format, the font check, the licences | a free builder (likely builder-3) | 3 | checklist | its first step (one open per format) before WO-27's tests rely on the list |

**The budgets** add up to §3's M9: 18 seat-hours (ESTIMATE). WO-27's 9 are 6 for the engine and the
session, and about 3 for the fonts (option 2's 2 to 4 hours, by the lead's decision; cycle 54).

### WO-27 M9a: open any type, the flowing layout, the read-only mode (a free builder)

- **Goal:** the engine opens every format in F-98's table, lays a flowing file out into pages for
  the window and back again without losing the reader's place, and the session never writes anything
  for a file that isn't a PDF.
- **Branch:** `build/m9a-other-types-engine/<owner>`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**engine risk**: `engine/**`,
  `core/session/**`).
- **When:** when a builder is free, after the MVP's must-have orders (likely builder-3, after WO-20),
  with the lead's lease on its modules.
- **Modules:** `engine/mupdf`, `core/session` (builder-1's, under the lead's lease).
- **Shared paths:** `engine/api` and `core/model`, under a shared lease, additions only:
  - the document's **kind** (PDF, flowing, fixed) and **format** (for the badge and D-04);
  - **lay out** (`w`, `h`, `em`), and the new page count;
  - **the chapter place** (cycle 59, round 2): `FlowPosition` (the chapter, the page within it,
    that chapter's page count), `flowPosition(handle, page)` and `pageOf(handle, position)`, **in place
    of** cycle 53's make-and-find-a-bookmark pair (MuPDF's bookmark is never stored or used across a
    re-layout, F-98).
- **Read first:**
  - F-98, all of it;
  - technical-approach §3 (the reading-place rule) and §6 (the place note);
  - F-10, F-12, F-30 and F-31 (what must still work).
- **Design inputs:** none (no screen).
- **Do:**
  1. **Open any type:** pass MuPDF the file's MIME type (or its extension) with the stream, so it
     picks the right handler; report the kind and the format. **With neither** (a content address
     with no display name and no type), pass nothing: MuPDF recognises every format from its
     content **except plain text**, which then can't be opened (F-98 "Opening", cycle 57, from
     WO-29's first step).
  2. **The read-only mode:** for every file that isn't a PDF, the session refuses every edit and every
     save (no edit-journal entry, no save, no automatic save), as F-98 says.
  3. **The flowing layout:** lay out at the window's safe area, less the margins, at `em` from the text
     size; re-layout on request, keeping the place by F-98's restore rule (the chapter place, then the
     first words inside that chapter; cycle 59).
  4. **The place note:** stores the layout, the page count, the chapter place and, when the page has
     words, the first words (F-98, technical-approach §6; cycle 59).
  5. **The fonts** (the lead's decision, 2026-11-19; F-98 "Non-Latin scripts"; **changed in cycle 57
     by WO-29's result**): the MuPDF library we ship already uses the phone's own fonts, so option 2
     needs no code. **Keep it, and build no notice** unless you find a dependable way to know that a
     letter had no font (MuPDF's warning reaching the Java side); report which to the lead. **Nothing
     may promise a script on every phone:** what shows depends on the phone's fonts. Building our
     own MuPDF needs the operator's yes.
- **Tests:**
  - **Unit:** the kind and the format from a MIME type and from an extension; the read-only session
    refuses an edit and a save.
  - **Instrumented:** each of WO-29's samples opens with the right kind and page count; an EPUB laid
    out at two window sizes keeps the text at the top on the shown page; the place note brings the
    same text back after a process death; WO-29's Arabic sample shows its letters on the team's
    emulators (their own fonts include Arabic); a plain text file opened from a descriptor with no
    name and no type gives the "can't open" result, and with `text/plain` it opens (cycle 57).
- **Done when:** §5 is complete; F-98's first three acceptance lines pass at the engine and session
  level.
- **Round 2** (cycle 59, the architect's second read rq-334aebd98b3c, with the reviewer's FULL review
  rq-d79fb2e68a6b):
  1. **MIN-1, the chapter place:** remove `makeBookmark` and `findBookmark` from `engine/api` and the
     AIDL; add `FlowPosition(chapter, pageInChapter, chapterPages)`, `flowPosition(handle, page)` and
     `pageOf(handle, position)` (the engine uses `locationFromPageNumber`, `countPages(chapter)` and
     `pageNumberFromLocation`). They are plain numbers, valid after an engine restart; no MuPDF pointer
     leaves the engine process. `layOut` and the place note both use F-98's restore rule, the word
     search inside the chapter only, within a couple of pages of the estimate, at most 3 s.
  2. **MIN-2, the layout always in the note:** a flowing document's note always holds the layout, the
     page count and the chapter place; the first words are optional (a page with no words, or a
     reader who moved on before they were read).
  3. **MIN-3, `readOnlyReason`:** one `StateFlow<ReadOnlyReason>` (None, HeldBack, Format) from the
     same two flags, for 04's three cases; `readOnlyByFormat` goes (or derives from `kind`).
  4. **NIT-1:** `readOnly` is a `val` again, not a getter that makes a new wrapper at each read.
  5. **NIT-2:** `DocumentFormat`'s KDoc names no `Unknown` that doesn't exist (add it, with no
     badge, or say that the badge is a best guess).
  6. **The format from the content** (the reviewer's point in rq-d79fb2e68a6b; cycle 60): MuPDF's
     own name for the format (`META_FORMAT`) wins over the hint when they disagree, so a file whose
     name or type lies gets the right kind and badge.
  - **Tests:** the place across two layouts and through a process death for an EPUB with several
    chapters lands in the right chapter; a page with no words still keeps its layout and chapter
    place in the note; `readOnlyReason` for a PDF, a held-back journal and an EPUB; **a place where
    the chapter's proportion and the first words give different pages** (the words win), **with
    mutants that must fail** (the words ignored; the search outside the chapter); a file whose hint
    names another format than its content (cycle 60, the reviewer's points).
- **Not in this task:** the screens (WO-28); our own MuPDF build (only with the operator's yes).

### WO-28 M9b: the read-only screens, the text size, re-layout on a window change, opening (a free builder)

- **Goal:** the user opens any of F-98's types from Home, Open with, Share or the picker; reads it
  with every reading tool; never sees a control that would edit or save it; and changes the text
  size of a flowing file.
- **Branch:** `build/m9b-other-types-ui/<owner>`, from `main`.
- **Profile:** `done-profile: feature, risk: high, review: full` (**file access**: the picker and the
  intent filters).
- **When:** after WO-27 is merged, with the lead's lease on its modules.
- **Modules:** `feature/viewer` (builder-1's), `data/files` and `feature/home` and `data/store`
  (builder-2's), each under the lead's lease.
- **Shared paths:** `app/src/main/AndroidManifest.xml` (the intent filters; the lead's approval, §4).
- **Read first:**
  - F-98, all of it;
  - 04 S-01, S-02, SH-04, D-04 and "Notices";
  - technical-approach §3 (re-layout after the window settles).
- **Design inputs:** the round-7 answers to R7-2 to R7-5 (the text size, the read-only state, the
  Office notice, the type badge), when they come. Until then, F-98's defaults.
- **Do:**
  1. **Opening:** the intent filters and the picker accept exactly F-98's MIME types (and extensions
     where a provider gives none); never `*/*`; **no JPEG XR** (cycle 57). A plain text file with no
     name and no type shows D-04 with the general reason (F-98 "Opening").
  2. **Home:** the type badge on each entry that isn't a PDF.
  3. **The read-only screens:** no annotate, sign, form or save controls; the Document menu shows only
     the rows that apply; Share sends the file itself.
  4. **The text size:** SH-04's Text size row, A− and A+, 80% to 200% in F-98's steps, default 100%
     (the phone's font size); one app-wide setting in `data/store`, kept after a restart.
  5. **Re-layout:** after a fold, an unfold, a rotation or a resize, once the window has settled, the
     viewer asks WO-27's session to lay out again, and the place is kept. **The jump-back steps** are
     stored as WO-27's chapter place (`FlowPosition`, F-98; cycle 59), and a re-layout re-maps each of
     them by the same restore rule. **The read-only screens** follow the session's `readOnlyReason`
     (04's three cases).
  6. **The Office notice:** the first time each Office file opens (remembered per document in
     `data/store`).
  7. **D-04 with the type named** for a file MuPDF can't open.
  8. **From WO-27's reviews** (cycle 62; the architect's read rq-e39e9ff120aa and the reviewers'):
     - **the general Office badge** (code, `core/model`): `DocumentFormat.Office` (kind flowing,
       badge "Office", an Office file for the notice), returned when MuPDF says "Office document" and
       the hint names no Office format, instead of Word (F-98);
     - **`CannotOpenReason.NotSupported`** (round 2, the lead's decision on the reviewer's MIN-1 in
       rq-ea4270993331; F-05 stays): what D-04 says for a file MuPDF can't read depends on what the
       app was told about it:
       - **told it is a PDF** (`application/pdf`, or a `.pdf` name with no type or a generic one,
         `application/octet-stream`, as F-98's "Opening" treats a generic type): F-05's "This file
         is not a PDF", as now;
       - **named or typed as another format:** `NotSupported`, with the type named ("Foldmark can't
         open this EPUB file."), else the general "Foldmark can't open this file." (F-98);
       - **with neither a name nor a type:** the general "Foldmark can't open this file." (F-98
         "Opening");
     - **the lasting "Read-only" sign at once for another file type:** for `readOnlyReason ==
       Format` the top bar's sign shows from the start, since there is no note to close (04
       "Another file type"); for `HeldBack` it shows once the note is closed, as now. Today
       `MainActivity` shows it only after the held-back note is closed, so for another file type it
       would never show;
     - **the jump-back steps re-mapped through `FlowPosition`** at each re-layout (step 5, F-98).
  9. **Round 2: the spec lines of cycle 65** (the lead's decisions on the architect's read
     rq-ce541406b0b2 and the reviewer's rq-6cbae4338908; builder-3's FIX round):
     - **settled** is no change of the page area for 0.4 s (ESTIMATE; F-98);
     - **the Office notices' memory** keeps the newest 500 documents; "Reset all settings" clears it
       (F-98, F-80);
     - **Home's badge** on its own line under the file name (04 S-01);
     - **a jump made during a re-layout waits** until the layout ends, and is made in the new layout;
       its jump-back step is the new layout's place (F-98);
     - **the jump-back control after a re-layout** stays until its cross, a jump or a step back
       (F-12's exception);
     - **the ends of a range** (04 SH-04): A− at 80% and A+ at 200% unavailable ("Smallest text size",
       "Largest text size"), and Zoom's − and + the same at their ends ("Smallest zoom", "Largest
       zoom"), dimmed and spoken;
     - **D-04's type word:** the badge's word, except Image: "Foldmark can't open this picture."
       (F-98, 04 D-04);
     - **Share's type** is the exact type the file was recognised as (round 2, the reviewer's MIN-1 in
       rq-9918db9df0e6): the table's MIME type of the entry it matched (by the hint or by the engine's
       name; `image/jpeg` for a JPEG); for a format with no one type (`Office`),
       `application/octet-stream` (round 3, rq-991c35051c91); the name's extension only when none of
       that is known, and `application/octet-stream` when nothing is known (never `application/pdf`
       for a file that isn't a PDF); a shortened share name keeps its extension (F-98);
     - **the Help item** "Other kinds of files" (`help_open_4_h`, `help_open_4`), with F-98's text;
     - **the text size and a kill:** no change; a step lost in the milliseconds after a tap is
       accepted (the reviewer's NIT-6).
  10. **Round 3: the spec lines of cycle 66** (the lead's decisions on the architect's read
      rq-6cfec9971baa and the lead's note on a damaged picture):
      - **a step back during a re-layout waits** ("Back to page …", Alt+Left, the mouse back button)
        and goes to the step's place in the new layout (F-98);
      - **a link during a re-layout goes to its own destination,** found again in the new layout;
        the same share of the document only when the engine can't find it. This needs the link's
        own destination kept with it (`LinkTarget.InDocument` carries only the old layout's page
        today: a small `engine/api` addition, resolved again with MuPDF's `resolveLink`). Go to page
        keeps the number, within the new page count; First and Last; the scrubber's same share
        (F-98);
      - **a picture's Share type from its first bytes, first** (cycle 68, as `e1623e00` builds it):
        its first bytes, then the hint's entry, then the name's ending, then
        `application/octet-stream`; a JPEG with a wrong `image/png` hint is shared as `image/jpeg`
        (F-98);
      - **a damaged picture ends in D-04:** for `DocumentFormat.Image`, opening draws the page once,
        small (the preview size), before the viewer shows; a failure, or the engine dying in that
        draw, ends the open with D-04 "Foldmark can't open this picture." and Home's marker, never
        the placeholder, a blank page or a reload loop (F-98, F-05, 04 D-04). Tests: a damaged
        `.png` (its header kept, its picture cut) and a damaged JPEG sent as `image/jpeg`;
      - **a one-page document's placeholder** (F-05): when the document has one page, the body is
        "This page is damaged. Nothing in the file was changed." (no "The other pages are fine");
        a test with a one-page PDF whose page can't be drawn.
- **Tests:**
  - **Instrumented:** a spreadsheet opened with a generic type and no extension shows the "Office"
    badge; a file named `.epub` and typed `application/epub+zip` that isn't an EPUB shows D-04 with
    the type named, not F-05's "not a PDF" (F-05's own test, a non-PDF named `.pdf`, stays as it
    is); an EPUB shows the "Read-only" sign at once (cycle 62); F-98's acceptance lines (each format, the fold, the text size after a restart,
    the `.odt` file, the Office notice once); no Save, Save a copy, markup or sign on any of WO-29's
    samples; the Document menu's rows for an EPUB.
  - **Real touch:** Text size A− and A+; the Office notice's dismiss; a Home entry with a badge.
  - **Accessibility Test Framework** checks on S-02 with an EPUB, and on Home with badges.
- **Done when:** §5 is complete; F-98's acceptance lines pass.
- **Help sentences** (cycle 57): no Help topic lists the formats, but `help_open_intro` ("Foldmark
  opens PDF files from inside the app and from other apps.") becomes incomplete when this order
  ships. The builder reports it to the lead, who routes a new sentence to builder-2
  (`feature/settings`): the other types open **to read only**, with no list of formats and no
  promise about scripts (F-98).
- **Not in this task:** editing or saving other file types (a future release); the fonts (WO-27).

### WO-29 M9c: a sample file per format, the font check, the licences (a free builder)

- **Goal:** each format F-98 promises is proven by a sample file that opens on the emulator, the
  scripts the built-in fonts cover are known, and every sample and font the repository holds has a
  licence that lets it be public.
- **Branch:** `build/m9c-other-types-fixtures/<owner>`, from `main`.
- **Profile:** `done-profile: feature, risk: normal, review: checklist` (test files and evidence).
- **When:** **its first step** (one open per format) **comes first,** before WO-27's tests rely on
  F-98's list.
- **Modules:** `testing/fixtures` (both lanes', §4).
- **Shared paths:** `app/src/main/assets/licenses/**` only if a font is bundled (the lead's
  approval, §4).
- **Read first:**
  - F-98, all of it;
  - R5-5 (sample text: place names only);
  - F-87 (the licence screen lists only what the app contains).
- **Design inputs:** none.
- **Do:**
  1. **One sample per format** in F-98's table, made by us (place names only, for example "Čačak
     Ćuprija Đurđevdan Šabac Žabalj"), or with a licence that allows a public repository; each with a
     known word to search for.
  2. **The first step:** open each sample on `pdf-phone` (and its first page renders). **A format that
     doesn't open** is reported to the lead and taken off F-98's table before it ships.
  3. **The font check:** a flowing sample in Serbian Latin and Cyrillic ("Čačak Ćuprija", "Чачак
     Ћуприја") and in Greek, and one in a script the built-in fonts lack: which show, and which show
     as boxes. That is the evidence for WO-27's font result.
  4. **The licences:** a file listing each sample's source and licence, and each bundled font's (if
     the decision bundles any).
- **Tests:** the instrumented open of every sample (the first step), kept as the format list's proof;
  the font check's screenshots.
- **Done when:** §5 is complete; every format in F-98's table opens from a sample, or is off the
  table; the font evidence is in.
- **Not in this task:** building a font option (WO-27 does, by the lead's decision).

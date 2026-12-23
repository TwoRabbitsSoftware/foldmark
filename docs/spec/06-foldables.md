# 6. Foldables and window sizes

What each screen must do in every window size and posture, and what must be kept when the window
changes. It follows builder-2's folding rules [P §8.2]. It says what must happen, not how it
looks.

## The windows we design for

The app adapts to the **window size class**, never to "is this a foldable" [P §8.2 rule 1].
Window size classes are not the device's screen size: they change while the app runs (fold,
rotate, split screen) [P §2.1]. The examples below are computed in dp, not guessed. Round 2 had
two wrong: a phone in landscape and half of the open fold.

| Width class | Width | Layout rule [P §8.2 rule 1] | Team emulator and real examples |
|---|---|---|---|
| **Compact** | under 600 dp | One page; the bars above or below it | **Honor Magic V5 folded, portrait (about 419 dp)**; `pdf-phone` portrait (411 dp); `pdf-fold` closed (443 dp); `pdf-flip` open in portrait (360 dp); **a 50/50 split screen of the open fold (about 420 dp each)**; any split screen on a phone |
| **Medium** | 600 to 839 dp | One page, plus an optional side panel | **No team emulator gives a Medium window by default.** Real cases: a tablet in portrait, or a free-form or desktop window resized to that width (ESTIMATE). Tested with forced window sizes (`DeviceConfigurationOverride.ForcedSize`, Espresso Device `setDisplaySize()` [P §2.8]) or a resized free-form window |
| **Expanded** | 840 to 1199 dp | Two pages, or one page plus a side panel, as the user chooses, **unless the height is Compact** | **Honor Magic V5 unfolded (about 863 x 934 dp; borderline, may be Medium, see below)**; `pdf-fold` open (852 x 883 dp). **Honor Magic V5 folded, landscape (about 940 x 419 dp)** is Expanded width with Compact height. Also **`pdf-phone` in landscape (about 923 x 411 dp) and `pdf-flip` in landscape (about 879 x 360 dp)**: Expanded width, but Compact height, so the compact-height rule applies |
| **Large, Extra-large** | 1200 dp and up | Same as Expanded (tablets are not designed for separately, OD-10) | Tablets, desktop windows |

Height classes: Compact under 480 dp, Medium 480 to 899 dp, Expanded 900 dp and up [P §2.1].

**The compact-height rule** (any width, height under 480 dp): two-pane layouts are not practical
[P §2.1]. So:
- one pane only, and side panels become sheets;
- **no automatic two-page spread** (a user who chose "Always" still gets it);
- the bars hide while reading, and only the page indicator stays (except while a search panel or,
  on a narrow window, search's results bar covers it, 04 S-04);
- the keyboard must never hide the field being typed in.

Every table below has a **Compact height** column that says what each surface does under this
rule. Typical cases: a phone or flip phone in landscape, a short split-screen window, and each
half in tabletop posture.

**No cliff at 840 dp.** The open `pdf-fold` is only 12 dp over the Expanded line and 17 dp under
the Expanded height line [P §2.9]. Layouts must not change behaviour because of a few dp, and
two-page mode is a user choice with an Automatic default [P §8.2 rule 2].

### The operator's phone: Honor Magic V5

The operator owns an **Honor Magic V5**, a book-style foldable (FACT, operator, 2026-11-12). It is
the team's only real foldable, used with the operator's help over USB debugging (OD-21).

**Screens** (sources below):

| Screen | Size | Resolution, portrait (w x h) | Density | Refresh |
|---|---|---|---|---|
| Inner (unfolded) | 7.95 in | 2172 x 2352 px | about 403 ppi (computed) | 120 Hz LTPO |
| Outer (folded) | 6.43 in | 1060 x 2376 px | about 405 ppi (computed) | 120 Hz LTPO |

Sources:
- **Sizes and refresh rate:** Honor's official product page,
  https://www.honor.com/global/phones/honor-magic-v5/ (read 2026-11-12; the page shows no date):
  "7.95-inch" and "6.43-inch" screens, each with "120Hz" and "8T LTPO Display". Honor's buying
  guide, https://www.honor.com/sa-en/shop/buying-guide/introducing-honor-magic-v5/ (read
  2026-11-12), says which is which ("7.95-inch unfolded, 6.43-inch folded") and gives the release
  date as 2025-08-13. Honor's specification pages (for example
  https://www.honor.com/global/phones/honor-magic-v5/spec/) load their values by script, so the
  resolution could not be read there.
- **Resolution: secondary source.** The Three UK device page,
  https://devicesupport.three.co.uk/guides/device/HONOR/MagicV5 (a mobile carrier, read
  2026-11-12, undated), gives "Inner display: 2352x2172" and "Cover display: 2376x1060", "404ppi"
  (one value for both), "120Hz", and "MagicOS 9.0.1", "Android version 15" (as sold). It does not
  say which number is the width. Portrait width is taken as the smaller number, as on other
  book foldables (ESTIMATE; confirmed on the device with `adb shell wm size`, test item P13).
- **Density: computed** from the resolution and size, and it agrees with the carrier's "404ppi":
  - inner: √(2172² + 2352²) = 3201.5 px diagonal; 3201.5 / 7.95 in = 402.7 ppi;
  - outer: √(1060² + 2376²) = 2601.7 px diagonal; 2601.7 / 6.43 in = 404.6 ppi.

**Size in dp.** dp = px x 160 / density. Android uses the **logical density** that MagicOS sets
(and the user's "display size" setting changes it), not the physical ppi. That value is not
published, so these figures assume a logical density equal to the physical ppi (**ESTIMATE**). The
real values come from `adb shell wm size` and `adb shell wm density` on the phone (P13).

- inner: 2172 x 160 / 402.7 = **about 863 dp wide**; 2352 x 160 / 402.7 = **about 934 dp tall**;
- outer: 1060 x 160 / 404.6 = **about 419 dp wide**; 2376 x 160 / 404.6 = **about 940 dp tall**.

The window an app gets is a little shorter than the screen, because of the status and navigation
bars (ESTIMATE: a few dozen dp).

| State | Window (about) | Width class | Height class |
|---|---|---|---|
| Unfolded, portrait | 863 x 934 dp, less the bars | **Expanded**, but only about 23 dp over the 840 dp line | **Medium** once the bars are taken off (the screen itself is just over 900 dp) |
| Unfolded, landscape | 934 x 863 dp | **Expanded** | **Medium** |
| Unfolded, 50/50 split screen | about 430 dp each | **Compact** | Medium |
| Folded (outer screen), portrait | 419 x 940 dp, less the bars | **Compact** | **Medium** once the bars are taken off (Expanded at full screen) |
| Folded (outer screen), landscape | 940 x 419 dp | **Expanded** | **Compact**: the compact-height rule applies (one pane, no automatic spread) |

**Borderline, so do not rely on the class.** The unfolded width is Expanded only if MagicOS's
logical density is below about 414 dpi. At 420 dpi it would be about 827 dp, which is **Medium**.
The heights cross 900 dp at about 418 dpi (inner) and 422 dpi (outer). This is exactly why the
layout must not have a cliff at 840 dp (rule 2 above). The designer should treat the unfolded
Magic V5 as "Expanded or Medium", and P13 settles the real class.

**MagicOS, not Pixel.** The phone runs Honor's MagicOS on Android (MagicOS 9.0.1 on Android 15 as
sold, per the carrier page; later updates may differ). Its folding behaviour must be **checked on
the device and not assumed from Pixel behaviour or the `pdf-fold` emulator**: what it reports for
the fold, posture, half-open and multi-window. One app is reported to sometimes stay in the phone
layout after unfolding on this model [P §3]. This is **test item P13** in
[technical-approach.md](technical-approach.md) §7.

### Postures [P §2.2]

| Posture | What Android reports | Tier |
|---|---|---|
| **Flat** | No fold, or a fold that does not separate the screen | MVP |
| **Book** | Half-opened, with a vertical fold | v1 layout (F-82). In the MVP: no content across the fold |
| **Tabletop** | Half-opened, with a horizontal fold | Later layout (F-95). In the MVP and v1: no content across the fold |

A half-opened fold always counts as separating, and Android reports its bounds but not its angle
[P §2.2]. **Posture changes are not configuration changes** and must never reload anything
[P §8.2 rule 7].

### Flip phone cover screens

**No cover-screen feature in v1** (F-83 is later) [P §8.2 rule 8]. Makers decide which apps may
run there [P §2.6]. The app must **survive** being moved to or from a cover screen with no crash
and no data loss, and must show something usable (at least the page, scrollable) if a user turns
it on. The team emulators **cannot test this**, because `pdf-flip` has no outer screen [P §2.9];
a real device is needed (OD-21). The MVP criterion is therefore **UNVERIFIED UNTIL HARDWARE**. The
emulator subset that runs now (F-81): `REAR_DISPLAY_MODE` and `CLOSED`/`OPENED` moves on
`pdf-fold` [P §2.9], and a forced window of about 300 x 300 dp [P §2.8].

## Rules for every screen

1. **Nothing important across a half-open fold.** In book or tabletop posture, no text line at
   reading zoom, no control and no dialog button sits on the fold's bounds. Panes split at the
   fold (hinge avoidance in the pane scaffolds [P §2.3]).
2. **Every MVP task works in every window**, down to Android's smallest split-screen window
   (220 dp by default [P §2.5]). **Reading works down to 220 dp.** Tasks that can't reflow (the
   signing pad, the annotate tools, dialogs with fields) pause **below 280 dp in either
   direction**: nothing is lost, and the app shows a centred icon and "Make the window larger to
   continue", with no actions (Q-14).
3. **Keep everything in the continuity checklist** across fold, unfold, rotation, resizing,
   split screen, a cover-screen move and process death [P §8.2 rule 3]. **No transition
   animation on fold and unfold:** the place is restored at once, because Android rebuilds the
   Activity on a fold (spike B1 counted 41 recreations [SP Test 1]) (lead decision, design round 2).
4. **Wide windows add, never remove.** A side panel on Medium and Expanded windows shows what
   Compact shows in a sheet. Nothing is offered only on wide windows, except the two-page spread
   itself.
5. **Reachability.** Frequent controls are reachable by the thumb on tall Compact windows and from
   both edges on Expanded windows ([08-accessibility.md](08-accessibility.md)).
6. **The tool rail on wide windows** (C3, design round 3): the rail shows tool labels only when the window is at least 640 dp tall **and** text is at 130% or less. Otherwise it is an icon-only rail, 72 dp wide, with 48 × 48 dp tools and **no scrolling** (it fits from 480 dp tall; under 480 dp the compact-height layout applies).
   **"480 dp tall" is the window's height** (cycle 66, the lead's decision on the WO-18 reviews):
   **when the tools don't fit the space the system bars leave, the tool column scrolls**, so every
   tool stays reachable, **and Done, Undo and Redo stay put** in the top bar. At 480 dp with a
   3-button bar, the 412 dp of tools have about 408 dp. Each tool keeps its spoken name, shows its name on long-press, and the active tool is named at the top of its options panel. This replaces the team's earlier default of a scrolling rail.

## Continuity checklist

Kept on every window change, for every surface where it applies. Based on [P §8.2 rules 3 and 4].

| Kept | Exactly what "kept" means |
|---|---|
| Open document | The same file and working copy, with no reopening. No new password prompt on fold, unfold, resize or an engine restart, because the password is held in the app process's memory. **After process death the password is gone**, and D-01 asks again in its restore form (F-04); the place and changes come back after it. |
| Place | **The page nearest the middle of the screen stays in view**, at the same position inside the page (stored as a fraction of the page height). On unfold with two-page mode, the spread that contains that page is shown. On fold back, the spread's current page (F-19's rule: a tap, a selection or a stroke on one page counts until the row leaves the view or the zoom changes) is shown. |
| Zoom | Stored **relative to the page width**, not in pixels. Fit width and Fit page stay fit. A manual zoom of "150% of fit width" stays 150% of fit width. (OD-11 is closed by this rule.) |
| View mode | One page, two pages, Cover page alone, continuous or page by page. Automatic spreads may switch on or off; the page stays. |
| Tool | The selected tool and its options in S-03. |
| Ink in progress | A stroke being drawn at the moment of the change is completed as drawn so far, not lost. |
| Selection | Selected text (with its menu), the selected annotation, the selected pages in S-05. |
| Open panel, sheet or dialog | Stays open with its contents and any typed text (search, note, page number, password). |
| Typed text | Text in a form field, note or search box, with the cursor position. |
| Search | The search text, options, current result and the results found so far. Searching continues. |
| Unsaved edits | All of them, always, also in the journal (F-72). |
| Undo history | All steps (after process death: best effort, OD-12). |
| List positions | Home, thumbnails, results, settings: the same item stays in view. |

**Result so far:** spike B1 passed this on `pdf-fold`: 82 of 82 checks over 20 folds, 10
rotations and 10 resizes, with the document opened once, although the Activity was recreated 41
times [SP Test 1]. Not yet checked: book posture, real split screen and real hardware (P4, P13).

**Test:** spike P1 and the F-81 acceptance check: on `pdf-fold`, fold and unfold 20 times with
`adb shell cmd device_state state` [P §8.3], toggle split screen and rotation, and run with "Don't
keep activities". Tabletop and the tall flip window are tested on `pdf-flip`. The cover screen
needs a real device (OD-21).

---

## Every screen, sheet and dialog

Columns: **Compact**, **Medium** and **Expanded** (which also covers Large and Extra-large);
**Compact height** (any width, height under 480 dp, which overrides the width columns);
**Book** posture (v1 layout; MVP rule: nothing across the fold); **Tabletop** (later layout; until
then nothing across the fold); **Cover screen** (survive only); **Split screen**; and **Fold or
unfold mid-task**.

### Screens

| Item | Compact | Medium | Expanded | Compact height (any width) | Book | Tabletop (later) | Cover screen | Split screen | Fold or unfold mid-task |
|---|---|---|---|---|---|---|---|---|---|
| S-01 Home | One list; Open file always reachable | List with more per row, or list plus a preview pane | List plus a preview or details pane; lines never stretch across the full width | One list; Open file stays reachable, as a button of the top bar (nothing floats over the list: a floating button covered the one row that fits, tk-35fd466e3ad3); no preview pane | Panes split at the fold | List in the top half, Open file and actions in the bottom half | Recent list usable; picking a file may say "Open the phone to choose a file" | Works at 220 dp; accepts a dragged PDF (v2) | Scroll position and any open SH-11 kept |
| S-02 Viewer | One page; bars hide while reading (v1); SH-01 over the page | One page plus an optional side panel (contents, thumbnails, annotations) | Two pages (Automatic, v1) or one page plus a side panel, as the user chooses | One page; no automatic spread (Always is still honoured); bars hide, page indicator stays; panels as sheets | v1: one page each side of the fold, or the page on one side and a panel on the other; never a text line across the fold | Page in the top half; scrubber, page turn, zoom and search results in the bottom half | Page shown and scrollable; no editing tools; nothing behind the camera cut-out | Full reading; in compact height only the page indicator stays | Whole checklist: same page anchor, zoom relative to width, spread rules, selection, open panel, edits, undo |
| S-03 Annotate mode | Tools reachable with the thumb; page as large as possible; one tool row at 400 dp and wider; below 400 dp, two rows of four 48 × 48 tools, 4 dp apart, in a 166 dp bar (C2, decided) | Tools plus tool options beside the page | More tools visible at once; options in a side panel | Tools collapse to the active tool plus "more"; options as a sheet; page as large as possible | Page on one side, tools on the other or along an edge; each page of a spread is drawable | Page in the top half, tools and options in the bottom half | Not offered; the page is shown read-only with "Continue on the main screen"; back on the main screen the same tool is active | Works in Compact; if too short, tools collapse to the active one plus "more" | Same tool and options; a stroke in progress completed (the stroke drawn so far is saved: the screen leaving is a system cancel, which completes it, F-84; a finger's Android cancel saves nothing; cycle 63); the selected annotation stays selected |
| S-04 Search | Box, count, next/previous; results list over the page | Results in a side panel | Results in a side panel; tapping results never hides them | Box, count and next/previous in one row; results as a sheet; the keyboard never hides the count | Results on one side, pages on the other | Pages with matches in the top half; box, keyboard and results in the bottom half | Matches stay marked; typing not offered | Keyboard never hides the count or next/previous | Text, options, current result and results so far kept; search continues |
| S-05 Page organiser (v1) | At least 2 pages per row (ESTIMATE); actions reachable with the thumb | More per row | More per row, with a larger view of the focused page beside the grid | Grid fills the window; selection actions in one row, rest under "more" | Grid with no picture across the fold, or grid on one side and a page preview on the other | Grid in the top half, actions in the bottom half | Not offered ("Continue on the main screen") | Drag and "Move to..." both work | Selection kept; a drag in progress is cancelled safely (the page returns); undo kept |
| S-06 Settings | One list | Groups and details side by side | Groups and details side by side | One list | Groups on one side, details on the other | Normal list, nothing across the fold | Readable | Works | Scroll position and any open choice kept |
| S-07 Signing pad | As wide as possible; may suggest landscape but works upright | Wide pad | Wide pad with a placement preview | Pad fills the window; buttons in one row | Pad on one side | Pad in the flat bottom half, placement preview on top | Not offered | Works from Compact width | Strokes kept and scaled to the new pad |
| S-08 Merge (v1) | One list | List plus summary | List plus summary | One list; summary as one line | List on one side, summary on the other | Normal | Not offered | Works | List, order and passwords kept; a running merge continues |
| S-09 Help and about | One column | Topics plus text | Topics plus text; text width limited for reading | One column | Topics on one side, text on the other | Normal | Readable | Works | Topic and scroll kept |
| S-10 Text view (v2) | One column | One column, width limited for reading | Text, optionally beside the page | One column | Text on one side, page on the other | Text on top, next/previous at the bottom | Readable | Works | Page and scroll kept |
| S-11 Folder library (v2) | One list | Folders plus files | Folders plus files plus preview | One list | Folders on one side, files on the other | Normal | Not offered | Works | Folder and scroll kept |
| S-12 Create from images (v2) | One list | Grid plus options | Grid plus options | One grid; options as a sheet | Grid on one side, options on the other | Normal | Not offered | Works | Images, order and options kept |
| S-13 Camera scan (later) | Full-window camera | Camera plus captured pages | Camera plus captured pages | Camera fills the window; controls at the side | Camera on one side, captures on the other | Camera on top, controls at the bottom | Not offered | Works if the camera allows | Captured pages kept; the camera restarts |

### Sheets and panels

| Item | Compact | Medium | Expanded | Compact height (any width) | Book | Tabletop (later) | Cover screen | Split screen | Fold or unfold mid-task |
|---|---|---|---|---|---|---|---|---|---|
| SH-01 Navigation panel | Over the page; closes after a jump | Side pane that may stay open | Side pane that may stay open | Sheet over the page, never a side pane | On the side away from the page | Bottom half | Not offered | Over the page | Tab, scroll and expanded entries kept; turns from sheet to pane and back |
| SH-02 Tool options | Over part of the page | Beside the page | Beside the page | Sheet over part of the page | On the side away from the drawing | Bottom half | Not offered | Over the page | Stays open with values |
| SH-03 Note editor (v1) | Over the page, with the keyboard | Beside the page | Beside the page | Sheet with the keyboard; the note text scrolls | One side | Bottom half, with the keyboard | Read only | Over the page | Text and cursor kept |
| SH-04 Document menu | Over the page | Anchored to its button | Anchored to its button | Menu over the page; scrolls if long | Not across the fold | Bottom half | Reading actions only | Over the page | Stays open |
| SH-05 Share and export | Over the page | Anchored | Anchored | Sheet over the page; scrolls | Not across the fold | Bottom half | Share only | Over the page | Choice kept; a copy being prepared continues |
| SH-06 Annotation actions | Near the annotation | Near the annotation | Near the annotation | Near the annotation; one row | Same side as the annotation | Bottom half if the annotation is on top | Not offered | Near the annotation | The same annotation stays selected |
| SH-07 Text selection actions | Docked at the edge away from the selection, clear of the handles (cycle 58, 04 SH-07). When no other place is free, the card may use the page pill's room, or is cut and its rows scroll (04 SH-07, cycle selection-menu-short); when no place is free and not even one row fits (a window too short for the card and both handles), the card stays docked at the edge away from the selection; scrolling the page moves the handle out from under it | Docked away from the selection, clear of the handles | Docked away from the selection, clear of the handles | Docked away from the selection, clear of the handles. When no other place is free, the card may use the page pill's room, or is cut and its rows scroll (04 SH-07); when no place is free and not even one row fits, the card stays docked at the edge away from the selection (04 SH-07) | Inside the page pane, docked away from the selection, clear of the handles; never across the fold | Inside the page pane, docked away from the selection, clear of the handles; never across the fold | Copy only | Docked away from the selection, clear of the handles | The same text stays selected, menu open |
| SH-08 Signature picker | Over the page | Anchored | Anchored | Sheet; scrolls | One side | Bottom half | Not offered | Over the page | Stays open |
| SH-09 Go to page | Small entry with the keyboard | Same | Same | Small entry with the keyboard | One side | Bottom half | Offered (numbers only) | Same | Typed number kept |
| SH-10 Form choice list | Over the page | Anchored to the field | Anchored to the field | Sheet; scrolls | Same side as the field | Bottom half | Not offered | Over the page | Choice in progress kept |
| SH-11 File actions | Over the list | Anchored to the file | Anchored to the file | Menu; scrolls | Not across the fold | Normal | Open and Remove only | Over the list | Stays open for the same file |
| SH-12 View options (v1) | Over the page | Anchored | Anchored | Sheet; scrolls | One side | Bottom half | Not offered | Over the page | Stays open |
| SH-13 Look up with (0.9.3) | Sheet from the bottom, over the page | Sheet from the bottom, centred, at most 640 dp wide | Sheet from the bottom, centred, at most 640 dp wide | Sheet from the bottom; scrolls | Sheet from the bottom, centred, so it can cross the fold (note below) | Sheet from the bottom (the later layout; note below) | Offered; the list scrolls | Sheet from the bottom, over the page | Stays open; the selection is kept |

**For a later cycle, all sheets together:** the sheets built from the bottom (SH-13 Look up with, and Save a copy, Share, signing, tool options and the others like them) open centred, at most 640 dp wide (Material's default), and are not kept off a half-open fold; today only the top bars, the page pane and the selection card (SH-07) are (rq-ceca026fda56, question 3; accepted for 0.9.3).

### Dialogs and system screens

| Item | Compact | Medium | Expanded | Compact height (any width) | Book | Tabletop (later) | Cover screen | Split screen | Fold or unfold mid-task |
|---|---|---|---|---|---|---|---|---|---|
| D-01 to D-19 (all dialogs) | Fits the window | Fits the window | In the pane the user is working in | Fits the height; content scrolls, buttons always visible | Entirely on one side, never across the fold | Entirely in one half, never across the fold | Must fit, or show "Open the phone to continue" with the question kept | Fits the window | Stays open with its text (the D-01 password, the D-08 range, the D-13 passwords) |
| X-01 to X-05 (system screens) | System-controlled | System-controlled | System-controlled | System-controlled | System-controlled | System-controlled | May not be available on a cover screen [P §2.6] | System-controlled | On return, the app is in the same state as before it opened them |

## What is different from round 1

- The **Medium** width class is new, and so are **Large** and **Extra-large** (treated as
  Expanded) [P §2.1].
- **Zoom** is now relative to the page width; round 1's "keep the text size" option is dropped
  [P §8.2 rule 4].
- **Tabletop** is a later layout, not v1 [P §8.2 rule 6].
- The **cover screen** is survive-only, and it cannot be tested on the emulators [P §2.9].
- The **place anchor** is the page nearest the middle of the screen, stored as a fraction of the
  page height [P §8.2 rules 3 and 4].

## What changed in round 3

- Corrected class examples: a phone in landscape is Expanded width with Compact height, not
  Medium. Half of the open fold in split screen is Compact. No team emulator gives Medium by
  default.
- Added the compact-height rule and a **Compact height** column to every table.
- Said how Medium is tested (forced window sizes [P §2.8]).
- Protected documents after process death: D-01 asks again (continuity checklist).
- Cover-screen survival is UNVERIFIED UNTIL HARDWARE, with an emulator subset.

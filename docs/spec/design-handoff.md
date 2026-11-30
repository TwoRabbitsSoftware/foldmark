# Design handoff: what the UI/UX design must cover

For the operator. This says **what the design must contain** so the team can build without
guessing. It does not say what the design should look like. Screen, sheet and dialog numbers are
from [04-screens.md](04-screens.md).

## 1. Screens and states, in priority order

Design them in this order. Each item lists the states to show; the state meanings are in the
"standard states" table in 04.

| Priority | Item | States to show |
|---|---|---|
| 1 | **S-02 Viewer** with SH-01 (Contents), SH-07, SH-09, D-01 (and its restore form), D-04, D-05, D-06, D-12 | Normal; bars shown and hidden; the jump-back control ("Back to page 3"); what system Back previews at each step (the Back rule in 04); loading; reloading; error; password; damaged (repaired notice); very large (progress); read-only hint; **repaired file** (Save becomes Save a copy, with the repaired warning); restricted; low storage; XFA notice; form hint and form bar |
| 2 | **S-03 Annotate mode** with SH-02, SH-06 | Each MVP tool active; tool options open; annotation selected; read-only; restricted |
| 3 | **S-01 Home** with SH-11 | First run (empty); list; "Not available" entry; "Unsaved changes" entry; "The last save did not finish" entry; protected entry |
| 4 | **Saving and safety**: D-02, D-03, D-07 (and its "can't tell" form), D-11, D-17 (with **Restore the old version** and its confirmation "Restore the old version of *name*? Your newer changes will be deleted.", Restore **unavailable with its reason** when the file was partly overwritten and the backup can't be used, its separate "can't confirm" reason when the app can't tell, and Later as the default for Back), the **"Restore failed"** state, D-07's **Restore form** (Restore anyway / Save a copy / Cancel), the save status line with its six strings, including the indeterminate "Checking the saved file…" (04, "The save status line"), the "Saved" confirmation, the save error (including "Couldn't save over this file. Your original is back exactly as it was, and your edits are kept. Use Save a copy.") | Each dialog; saving; save failed; save did not finish; **opened from the kept new version** after "Later", with the lasting hint and its **Resolve** action (standard states in 04) |
| 5 | **Forms and signing**: the form bar, SH-10, SH-08, S-07 (Draw and **Type**), D-16 | Empty pad; Type mode with a name; a letter missing from the font; saved signatures; signature placed and selected |
| 6 | **S-04 Search** | Before typing; results arriving; "1 of 41"; no results; no searchable text |
| 7 | **SH-04, SH-05** menus (SH-04 with the Zoom row: −, Fit width ↔ Fit page, +), **S-06** Settings, **S-09** Help (with the source-code link) | Unavailable items with their reason |
| 8 (v1) | S-05 Page organiser, S-08 Merge, SH-01 Pages, Bookmarks and Annotations tabs, SH-03, SH-12, D-08, D-09, D-10, D-18, the recent-list filter, the file actions and Revert | Selection mode; dragging; empty tabs; "No files match" |
| 9 (v2) | S-10, S-11, S-12, D-13, D-14, D-15, and the Redact and Cover-and-retype tools | Warnings on first use |

## 2. Every window size and posture

For priorities 1 to 7, design each item at the three widths **and** the compact-height frame.
The two Honor Magic V5 frames are the ones the team can check on a real phone (with the
operator's help), so S-01, S-02 and S-03 should be drawn at them too. Their dp sizes are
estimates until measured on the phone. For
priority 8 and later, Compact and Expanded are enough, with notes for Medium and compact height.
The sizes are computed in dp (round 3 corrected two wrong labels).

| Frame | Size to design at | Matches |
|---|---|---|
| **Compact** | 360 x 879 dp, and 411 x 929 dp | `pdf-flip` open; `pdf-phone` |
| **Compact, split screen** | About 420 x 883 dp | Half of the open `pdf-fold` in a 50/50 split |
| **Expanded width, Compact height** (landscape phone) | 923 x 411 dp, and 879 x 360 dp | `pdf-phone` and `pdf-flip` held sideways. The compact-height rule applies: one pane, no automatic spread (06) |
| **Medium** | 700 x 900 dp (any width from 600 to 839 dp) | No team emulator gives it by default: a tablet in portrait or a resized free-form window. The team tests it with forced window sizes [P §2.8] |
| **Expanded** | 852 x 883 dp | `pdf-fold` open |
| **Honor Magic V5, unfolded** (the operator's phone) | about 863 x 934 dp (portrait) and 934 x 863 dp (landscape) | Inner screen, 7.95 in, 2172 x 2352 px. Expanded width, Medium height; borderline, may be Medium width at a higher density (06, "The operator's phone") |
| **Honor Magic V5, folded** (the operator's phone) | about 419 x 940 dp (portrait) and 940 x 419 dp (landscape) | Outer screen, 6.43 in, 1060 x 2376 px. Compact width in portrait; Expanded width with Compact height in landscape |
| **Book posture** | 852 x 883 dp with a vertical fold down the middle | `pdf-fold` half-open |
| **Tabletop** (later; one frame for S-02 is enough) | 360 x 879 dp with a horizontal fold across the middle | `pdf-flip` half-open |

Show where the fold is in the posture frames; nothing important may cross it
([06-foldables.md](06-foldables.md)). For S-02, also show what happens **during** a fold and an
unfold: which page stays, and how a spread appears and disappears.

## 3. Light and dark

- Every priority 1 to 7 frame in **light and dark** app themes.
- The page itself is not themed by the app theme. Show the **Night** and **Sepia** page themes
  (v1) for S-02 only.
- Check the contrast rules in [08-accessibility.md](08-accessibility.md): 4.5:1 for normal text,
  48 dp touch targets, and nothing shown by colour alone.
- Show S-02 and S-01 at the **200%** font size.

## 4. Shared components

Design these once and reuse them. Each needs every state: normal, pressed, focused (keyboard),
disabled with its reason, and selected where it applies.

- App bar and bottom bar, and how they hide in full screen.
- Page indicator, scrubber and the jump-back control ("Back to page 3").
- Tool picker and tool option controls (colour swatches with names, thickness, opacity).
- Side panel or sheet: the same content as a sheet on Compact windows and as a pane on wider ones.
- Selection menu (text) and annotation action menu.
- Dialog, confirmation, and "Undo" message.
- List item for a file (name, source, date, progress, picture, markers).
- Page thumbnail with number, selection and drag states.
- The save status line (04), read-only hint, restricted reason, the repaired notice, progress, "Reloading".
- The form bar (Previous, Next, Done).
- Focus indicator for keyboard use.
- Empty-state pattern (one line of reason and one action).

## 5. What to hand over, and in which form

The team cannot open design tools that need an account (team rule: no sign-ups), so please hand
over plain files:

| What | Format |
|---|---|
| Every frame | **PNG** at 1x and 2x, named `<id>_<width>_<theme>_<state>.png`, for example `S-02_expanded_dark_loading.png` |
| Icons and illustrations | **SVG**, one file per icon, named by its function (`tool-highlight.svg`) |
| Colours, type sizes, spacing, corner radii, elevation | **JSON design tokens**, preferably the W3C Design Tokens format (ESTIMATE: Compose can be generated from it), with light and dark values |
| Motion | A short written note per transition (what moves, the duration in ms), plus what happens with "Remove animations" on |
| Notes | One **Markdown** file per screen: what each control does, its spoken (TalkBack) name, and anything not in 04 |
| Fonts | The font files and their licences. They must be AGPL-compatible (OD-20) |

Put everything in one folder (zip or a folder in the repository). The lead routes it to the team.
Anything the spec does not cover, such as new screens or new behaviour, comes back to the
architect as a spec change, so the spec and the design stay in step.

## 6. Design tokens (from design round 3)

The spec points to the design's token files instead of copying their values:
- **`tokens.json` generates the app's theme.** `tokens.w3c.json` now carries **every token** in
  the W3C Design Tokens Format Module 2025.10, with the same values (T1).
- **Colours:** the `outline` token is light #767C87 and dark #7E8592, at least 3:1 on every
  surface (R3-3; 08).
- **Motion:** durations, and easing: **decelerate when entering** (0, 0, 0, 1), **accelerate when
  leaving** (0.3, 0, 1, 1), **standard when moving within the screen** (0.2, 0, 0, 1) (T4). Fold
  and unfold never animate (06). "Remove animations": 08.
- **Type:** overline 11 / 700, letter-spacing 0.06em, uppercase; button labels 15 / 600; small
  buttons 14 / 600; rail labels 11 / 600 (T2).
- **Icons:** stroke 1.8 at 20 dp and larger, 2.2 below (I1).

## 7. Designer questions

**Round 4 (R4-1 to R4-7): answered in round 4 and confirmed** by the reviewer
(`tk-bc1a4ce80bc9`). The answers match the defaults below, except that link addresses use the
phone's own monospace font (NFR-25). From `QUESTIONS-r4.md` (2026-11-13):

| ID | Question | Default, now answered and confirmed |
|---|---|---|
| R4-1 | D-03: add **Cancel** (keeps the unsaved changes and opens nothing; also Back and a tap outside) | A text button "Cancel" left of Discard; Restore (or Restore as a copy) stays filled |
| R4-2 | D-17's **"Not available" form**: the space-held text, Find file, Save the new version as a copy, Save the old version as a copy, Later, and, once a copy of the new version is confirmed intact, Remove this unfinished save | The `SaveRecoveryNoRestore` layout with these actions |
| R4-3 | (a) SH-05 during a pending save: "Share the old version", or Share original unavailable with its reason; (b) Home's **"Unfinished work"** with recent files off | (a) The existing sheet with the changed label; (b) a section header above those entries |
| R4-4 | The viewer's tonal button on a read-only or repaired file reads **"Save a copy…"** | "Save a copy…" in the tonal style |
| R4-5 | The zoom announcement: relative to the page width, "150% of fit width", as the spec says (SH-04, 08), not "Zoom 125%" | "N% of fit width" |
| R4-6 | Replace the app-name placeholder with **Foldmark** (Play title "Foldmark: PDF reader & editor") | "Foldmark" |
| R4-7 | After the S1 message is dismissed, the viewer shows the kept-version hint "The last save did not finish", with Resolve | That hint (F-70) |

**Round 5 (R5-1 to R5-8): open, all non-blocking.** From `QUESTIONS-r5.md` (2026-11-13). The team
builds the default until the designer answers.

| ID | Question | Default meanwhile |
|---|---|---|
| R5-1 | Redraw S-07's typed signature (`SignType`) with the per-style rule: a style that lacks a letter of the name is unavailable with "This style doesn't have these letters: ć"; never two handwriting styles mixed; all styles selectable only when none has every letter (F-55) | The team builds from F-55's rule |
| R5-2 | A focus ring at least 3:1 over the page (light in dark mode) and next to the inverse chip, in every theme and mode | Over the page, the two-tone ring: 3 dp `bar` inside, 2 dp `text` outside (08) |
| R5-3 | The Help "Save and recover" page: no "never loses your work", and add the uninstall sentence | "Foldmark keeps your changes safe on this phone as you work", plus "Uninstalling Foldmark or clearing its storage deletes unsaved changes and unfinished saves." (F-87) |
| R5-4 | D-01 after a wrong password: the field is cleared | Cleared, with the message shown and focus kept in the field (F-04) |
| R5-5 | Sample text uses place names, never people's names (the project will be public) | Place names, for example "Čačak Ćuprija" |
| R5-6 | Optional: one frame of the viewer after S1 and Not now | The status line "Not saved: the file may be incomplete" plus the lasting hint "The last save did not finish" with Resolve (04, F-70) |
| R5-7 | The save status line follows what the file may be, not how the user got there: after Later from D-17's copy-started form (as after S1) it says "Not saved: the file may be incomplete" until the save is resolved; after Later when the copy never started, the normal change count. Both with the lasting hint and Resolve | As decided by the lead (04, F-70) |
| R5-8 | Drop JetBrains Mono: link addresses use the phone's monospace font; remove it from the licence list and the `mono` token | The phone's monospace font; JetBrains Mono is not bundled (NFR-25, F-87) |

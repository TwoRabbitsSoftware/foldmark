# 7. Input: touch, stylus, keyboard and mouse

## Touch gestures — MVP

The same gesture means the same thing everywhere. No gesture is the only way to do something:
each has a visible control or a menu item too ([08-accessibility.md](08-accessibility.md)).
Gestures also need a TalkBack alternative (custom actions) [P §6.1].

**Long-press on an icon-only tool** in the tool rail shows the tool's name (C3, 06 rule 6). It
never changes the tool; the tool's spoken name is the same with or without the label.

| Gesture | Reading (S-02) | Annotate mode (S-03), drawing tool active | Page organiser (S-05, v1) |
|---|---|---|---|
| Tap | The controls over the page first; with a field active, end the filling; with text selected, clear it; on a search hit, select the hit; then focus a form field; follow a link; **select a mark** (SH-06; cycle marks-in-reading, F-43); otherwise show or hide the bars. In that order (F-43). A double-tap zooms, on a mark too; a single tap is decided after the double-tap time | Draw a dot; place a note or text box | Open the page; in selection mode, toggle selection |
| Double-tap | Zoom into the column; again to zoom back | Nothing (avoids zooming by accident while drawing) | Open the page |
| Long-press | Select a word (SH-07 offers "Change mark" when the word lies in a mark, cycle marks-in-reading) | Nothing (use the Select tool) | Start selection mode |
| Long-press and drag | Extend the selection | - | Drag the page to reorder |
| One-finger drag | Scroll; zoomed in, the page follows the finger in any direction (F-11, cycle free-pan) | Draw or mark (never pans). With the Select tool: as in reading (zoomed in, the page follows the finger in any direction) | Scroll |
| Two-finger drag | Scroll or pan, in any direction | Scroll or pan, in any direction (how the page moves in annotate mode) | Scroll |
| Pinch | Zoom | Zoom | Change picture size (optional) |
| Swipe sideways | Turn the page in page-by-page mode (v1) | - | - |
| Screen-edge swipe | Left to Android's Back gesture, except on the scrubber's 48 × 64 dp area (F-12) | Same | Same |
| Tap on an edge zone | Turn the page (v1, off by default, F-24) | - | - |

**Selection handles (cycle 58; F-31).** A handle's target is the whole handle, stem and knob,
within 28 dp (a 56 dp target). A long press on a handle, or during a handle's drag, is not "select a
word": it never starts a new selection. A touch on a handle wins over the controls above the pages
(the scrubber, including its 48 × 64 dp area while a selection is shown, the page pill, the Document
menu button). In a single column, a touch in the gap between two pages belongs to the page above
(the v1 two-page spread will also choose the page by x; still to come). **Choosing a drawing or
marking tool clears the text selection and closes SH-07** (the "Annotate mode, drawing tool active"
column has no selection to drag); choosing the Select tool or going back to reading doesn't bring it
back.

**System Back and the jump-back control.** One rule everywhere (the Back rule in 04): system
Back (the gesture or the button) closes the open sheet, then the current mode or tool, then
the document. It never walks the jump history. Returning to the place before a jump is the
visible jump-back control ("Back to page 3", F-12). Alt+Left does the same as that control; the mouse back button does too while a jump can be undone, and otherwise acts as system Back (see the mouse table).

**Drawing at the screen edge (P8: KEPT; the rule was proposed by the architect and accepted by
the lead, cycle 8).** Android's Back gesture
takes a stroke, finger or stylus, that starts within about **30 dp** of a side edge and moves
inward; a stroke along the edge is not taken (spike `spike/platform` at `a56c209e`, `spike-platform.md` Part M0, M0-P3). Gesture exclusion areas stop
that, but Android honours only **200 dp of height per edge**, and a larger request silently loses
its top part. The rule:
- **While a drawing or marking tool is active in annotate mode,** the app asks for **one band of 200 dp, centred on the last touch on the page**, on each side edge (clamped to the window, **re-centred on each touch the app receives, so it is in place for the
  next stroke**: Android decides at touch-down whether an edge stroke is Back, so a stroke that
  starts outside the band never reaches the app and can't move it); **on the edge with the scrubber the band is 136 dp**, so that the band and the scrubber's 48 × 64 dp area stay within the 200 dp Android honours.
- **In reading mode,** only the scrubber's 48 × 64 dp area is excluded (F-12).
- **The total per edge never exceeds 200 dp.** A request that did would lose its top part without
  any error.
- **Outside the band,** an inward stroke from the edge goes to Back. To draw at the very edge of
  the page, the user zooms out or scrolls the page away from the edge; Help says so. No fixed
  margin is reserved on screen.
- Not verified: **the band itself was never measured** (P8 tested fixed strips only), so M4
  checks it on a device; also Android 10, a real stylus, and three-button navigation (where Back is a button
  and no edge strip exists).

## Stylus — MVP (F-84)

From [P §6.3]:

| Topic | Requirement |
|---|---|
| Pen or finger | The app tells pen, eraser end and finger apart (tool type). |
| Draw with stylus only | A setting, off by default and offered when a stylus is first used. When on, the stylus draws and fingers scroll and zoom. This is also the reliable palm-rejection fallback. |
| Palm rejection | When Android cancels a touch as a palm, the stroke it started is removed and the view redrawn. From API 33 cancelled pointers are flagged; on API 32 and lower this works only for single-pointer touches. **What a cancel does** (cycle 63, F-84): a system cancel completes the stroke drawn so far (the screen under the pen or finger leaving, Compose's cancel with no pointer, a stylus's Android cancel); a palm-flagged lift, the pen taking over from a finger, a second pointer of the same kind, and a finger's Android cancel are dropped, with nothing saved. **A markup drag follows the same list** (cycle 64, F-40): a system cancel marks the text up to the last point, a dropped cancel marks nothing. A move or a resize is applied only at the lift. |
| Low latency | Front-buffer drawing (graphics-core, API 29+) for the stroke being drawn. Predicted points are for display only and are never saved. |
| Pressure and tilt | Pen width follows pressure within the chosen thickness, when the stylus reports it and the setting is on (default on). Highlighter pens ignore pressure. Google's Tier 1 stylus items include pressure, tilt and palm rejection. |
| Stylus button and eraser end | The eraser end erases. The button held while drawing erases (v1). |
| Handwriting into text fields | Android's stylus handwriting into text fields (default from Android 14) must work in form fields, notes and search. |
| Starts drawing in reading mode | v1 setting, off by default: touching the page with the stylus in S-02 starts drawing. |
| The page stays still under a stroke | **While a stroke is drawn** (pen, highlighter pen, eraser, or a markup drag; finger or stylus), **nothing above the pages changes the page area's layout**: a status line or a notice that would appear or go **waits until the stroke ends (the pen or the finger lifts, or the system cancels the touch)** (04 "Reading place" and "The save status line"; cycle 60, the lead's decision; cycle 61). Otherwise the page moves under a still pen and the stroke bends. |
| Testing | Palm rejection quality, pressure and latency are **UNVERIFIED UNTIL HARDWARE**: they need a real stylus device (SPIKE P6, OD-21). The emulator subset that runs now covers tool-type routing, "Draw with stylus only", the eraser tool type, and what a cancel does to a stroke (completed or dropped, cycle 63), with injected stylus and finger events (F-84). |

## Keyboard

**MVP:** typing works everywhere, Tab and Enter work, and Compose text fields already handle
Ctrl+A, C, X, V, Z and Ctrl+Shift+Z [P §6.4]. This meets Google's Tier 3 keyboard item [P §6.4].

**v1 (F-85):** the full table below, which meets the Tier 2 items: Tab and arrow navigation;
shortcuts for select, cut, copy, paste, undo and redo; Esc closes dialogs and menus; visible
focus [P §6.4]. The zoom keys follow Jetpack PDF's own choices [P §6.4]. The list is shown in Help
(S-09). Listing it in Android's shortcut helper (Meta+/) is unresearched (OPEN A-36, OD-27).

### Everywhere

| Keys | Action |
|---|---|
| Ctrl+O | Open file (X-01) |
| Esc | Like system Back for sheets, dialogs, modes and the selection, but it never closes the document; Ctrl+W does |
| Tab / Shift+Tab | Move focus forward or back |
| Enter / Space | Activate the focused control |
| Arrow keys | Move within lists and grids |
| Ctrl+, | Settings |

### Viewer (S-02, S-03)

| Keys | Action |
|---|---|
| Page Down / Space, Page Up / Shift+Space | Next or previous screen |
| Arrow keys | Scroll; left and right turn pages in page-by-page mode |
| Home / End | First or last page |
| Ctrl+G | Go to page (SH-09) |
| Ctrl+F | Search (S-04); Enter or F3 for the next result, Shift+Enter or Shift+F3 for the previous one |
| Ctrl+= and Ctrl+- | Zoom in and out |
| Ctrl+0 | Fit width |
| Ctrl+C | Copy the selected text or annotation |
| Ctrl+A | Select all text on the page |
| Ctrl+Z / Ctrl+Shift+Z (also Ctrl+Y) | Undo / redo |
| Ctrl+S / Ctrl+Shift+S | Save / Save a copy |
| Ctrl+P | Print (v1) |
| Delete | Delete the selected annotation (in S-02 too, cycle marks-in-reading) |
| Menu / Shift+F10 | Marks on this page (F-43): the list of the current page's marks. Only when no text field has focus |
| Ctrl+B | Navigation panel (SH-01) |
| Ctrl+D | Bookmark the page shown, or remove its bookmark (F-21, 0.9.3; PDFs and fixed-page files; nothing for a flowing file) |
| Volume down / Volume up | With "Volume keys turn pages" on (F-24, 0.9.3): the next or previous screen, stopping at a page's top; only in plain reading, never while typing, in annotate mode, with music or a call, or with TalkBack on |
| Alt+Left | The jump-back control: back to the position before the last jump (F-12). Not the same as system Back |
| Ctrl+W | Close the document (D-02 if there are unsaved changes) |
| H, U, S, P, E, N, V | In annotate mode: Highlight, Underline, Strike-out, Pen, Eraser, Note, Select. Only when no text field has focus |

### Page organiser (S-05, v1)

| Keys | Action |
|---|---|
| Arrows | Move focus between pages |
| Space | Toggle selection |
| Shift+Arrows | Extend the selection |
| Ctrl+A | Select all pages |
| Ctrl+Left / Ctrl+Right | Move the selected pages one place earlier or later |
| Ctrl+R / Ctrl+Shift+R | Rotate right / left |
| Delete | Delete the selected pages |

Rules: every touch action works by keyboard alone; focus is always visible and never trapped; and
single-key shortcuts never fire while the user is typing.

## Mouse and touchpad

**MVP:** click, select and scroll (Tier 3) [P §6.4].

**v1 (F-85), the Tier 2 items** [P §6.4]:

| Input | Action |
|---|---|
| Wheel | Scroll; Shift+wheel scrolls sideways |
| Ctrl+wheel, or touchpad pinch | Zoom around the pointer |
| Click and drag on text | Select text |
| Double-click on a word | Select the word |
| Right-click | Context menu: SH-07 on a selection, SH-06 on an annotation, SH-11 on a file, page actions in S-05 |
| Hover | Hover states on controls; a tooltip with the name and shortcut; link targets shown |
| Mouse back button | The jump-back control (same as Alt+Left), while a jump can be undone; otherwise system Back |

# 8. Accessibility

Accessibility is part of the MVP (F-86, Level 1). These are requirements on what the app does,
not on how it looks.

## Two levels of promise [P §6.1]

| Level | What it promises | Tier |
|---|---|---|
| **Level 1** | Every app control (bars, tools, lists, dialogs, the form fields and annotations we draw) works with TalkBack, Switch Access and a keyboard. Each page announces "Page 3 of 40" and its text. | **MVP** (F-86) |
| **Level 2** | Reading order, headings and alternative text taken from tagged PDFs, as Acrobat does on Android [P §6.1]. | **Later** (F-97). No engine in the memos was found to provide this |

This split is recommended to the operator as OD-22, so that nobody claims more than the app does.

## Screen reader (TalkBack) — Level 1

The page is drawn by our own code, so TalkBack sees **nothing** on it unless we add the
information ourselves (semantics) [P §6.1]. The requirements:

| Topic | Requirement |
|---|---|
| Labels | Every control has a spoken name that says what it does. No unnamed icons. |
| State | Tools and toggles announce their state ("Pen, selected"; "Match case, on"). |
| Changes | Results are announced: "Saved", "Page deleted, undo available", "3 of 41", "Wrong password". |
| Page content | Each visible page is an accessibility item that announces "Page 12 of 80" and gives its text, paragraph by paragraph, from MuPDF's structured text [E S15]. A page without text says "Page 12, scanned image, no text". **P5: KEPT for the accessibility tree** (spike `spike/platform` at `a56c209e`, `spike-platform.md` Part M0, M0-P2); real TalkBack is UNKNOWN until a device test. **Reading order:** MuPDF's own order is wrong for a two-column page whose file lists text line by line across both columns, so the app adds **its own column step** (built in M2): lines are cut at wide gaps, grouped into columns by their left edge, and the columns read left to right; a page with no clear gap keeps MuPDF's order. **Known limit:** a heading that spans the columns, tables, three or more uneven columns and right-to-left text can still be read in the wrong order. |
| Moving through pages | Next page and previous page controls, not only scroll gestures. Gestures have custom-action equivalents [P §6.1]. The scrubber is a **slider (adjustable)** whose value is the page ("Page 12 of 80") (F-12). |
| Links and fields | Separately focusable, each with its name (the field's label in the PDF, or "Text field, unnamed"). |
| Annotations | Focusable, announced with type, colour name, author and text: "Highlight, yellow, on 'payment terms'". |
| Drawing | Ink drawing is not expected to work through TalkBack. Everything else does, including signing: the typed signature (F-55, MVP) is the alternative to drawing. |
| Page organiser (v1) | Every page has the actions Select, Move to..., Rotate and Delete. No drag-only actions. |
| Full screen | Bars never auto-hide while TalkBack is on. |
| Dialogs | Focus moves into a dialog when it opens, and back when it closes. |

## Text size

- All app text follows the phone's font size. On Android 14 and later this goes up to **200%**,
  non-linearly; test at 200% [P §6.2]. Older versions have a lower maximum (ESTIMATE). Nothing is
  cut off or overlaps; layouts reflow instead. At 200%, the viewer's bottom bar shows icons with
  spoken names instead of labels (Q-15). From 130%, the file name gets its own row (Q-15). Above 130% text,
  or in a window under 640 dp tall, the annotate tool rail is icon-only and 72 dp wide, with no
  scrolling: each tool keeps its spoken name, shows its name on long-press, and the active tool
  is named at the top of its options panel (C3, 06 rule 6).
- The phone's display size setting is respected.
- The page itself grows with page zoom (F-11). Small print gets Text view (v2, F-22); reflow is
  later (F-23).

## Contrast

- App text meets **4.5:1** contrast for text under 18 sp (or bold under 14 sp), and 3:1 for
  other text, in light and dark themes [P §6.2].
- Icons and control edges: **3:1** (ESTIMATE). This is WCAG 2.2 AA from general knowledge; the
  research did not confirm it on an Android page [P §6.2]. The design meets it with its
  **`outline` token** for control edges (inputs, outlined buttons, the unchecked switch, swatch
  rings): **light #767C87 and dark #7E8592, at least 3:1 on every surface, `soft` included**
  (R3-3, design round 3; the reviewer measured at least 3.22:1 on every dark surface). An outline
  may sit on `soft`. `border` stays for dividers only (designer addition 9, Q-07).
- **The focus ring is at least 3:1 against every surface it sits on, including the page and the
  inverse chip.** The page stays light in dark mode (`page` #EFEFEB), so a 2 dp accent ring on a
  control that floats over the page (the page pill, the jump-back chip, a failed page's Try
  again, later the selection handles) drops to about 1.5:1, and on the inverse chip in light mode
  to 2.3 to 2.8:1 (the reviewer's measurement, design round 4). **Over the page, the ring is
  two-tone: 3 dp `bar` inside, 2 dp `text` outside**, until the designer answers R5-2.
- Marks drawn on the page (search matches, the current result, selection, focus) stay visible on
  white pages, dark pages, and in Night (vc1) and Sepia (v1) page themes (F-20). Test that ink and form fields
  stay visible in Night [P §6.2].

## Colour independence

- No information by colour alone [P §6.2]. The current search result differs in shape or marker,
  not only colour. Unsaved, read-only and error states use words or symbols.
- Annotation colours have names, spoken and shown on request (F-44).

## Motion and timing

- Durations and easing come from the design tokens ([design-handoff.md](design-handoff.md) §6).
- With the phone's "Remove animations" setting on, nothing decorative moves; page turns and zoom
  happen without animation. **Dialogs fade only (100 ms)**, and **the saving bar stays still**
  (the design's variants, lead decision, design round 2). Fold and unfold never animate (06).
- Nothing times out while a message is being read. Short confirmations ("Saved", "Undo") stay at
  least 5 seconds (ESTIMATE), and longer with TalkBack on. What they offer (Undo) is also available
  elsewhere.

## Reachability

- On a tall Compact window held in one hand, the most used controls (viewer: page navigation,
  search, annotate, undo; annotate mode: tools and undo) are reachable by the thumb.
- On Expanded windows held with two hands, frequent controls are reachable from both sides, or
  can be moved to the side the user prefers.
- In tabletop posture (later, F-95), controls go in the bottom half.

## Other

| Topic | Requirement |
|---|---|
| Touch targets | At least **48 x 48 dp**, with spacing [P §6.2]. |
| Gestures | Every gesture has a visible alternative: **zoom controls in the Document menu** (zoom out, Fit width ↔ Fit page, zoom in; the menu stays open for repeated steps and announces the zoom) and Ctrl+= / Ctrl+- / Ctrl+0 for pinch and double-tap; menu items for long-press; "Move to..." for drag. The design brief allows "a visible control or a menu item". |
| Switch Access and keyboard | Every action works with Switch Access and the keyboard (F-85). Focus order follows the screen's reading order. |
| Errors | Say what is wrong and how to fix it, and focus the field with the problem. |
| Language | Short, plain words. PDF terms that cannot be avoided are explained in Help. |

## Checks (for F-86)

- [ ] Every screen and sheet passes Android's Accessibility Scanner: no missing labels, no targets
      under 48 dp, no contrast failures.
- [ ] Flows 1 to 4, 7 (signing with the typed signature, F-55), 9 and 10 in
      [05-user-flows.md](05-user-flows.md) can be done with TalkBack alone.
- [ ] Every screen works at 200% font size on Android 14+, with nothing cut off.
- [ ] Every action works with Switch Access, and with a keyboard alone (v1).
- [ ] With "Remove animations" on, nothing animates except the 100 ms dialog fade, and the saving
      bar stays still.
- [ ] No state depends on colour alone (checked with a greyscale screen).

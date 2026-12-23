# 10. Settings

The settings in **S-06 Settings** (F-80). Changes apply at once and are kept after a restart. The
grouping is a suggestion; the design decides the final structure and wording. Settings that
affect only the open document are also in **SH-12 View options**; the values in S-06 are the
defaults for new documents.

## Reading

| Setting | Choices | Default | Tier | Feature |
|---|---|---|---|---|
| Remember reading position | On / Off | On | MVP | F-16 |
| Default zoom for new documents | Fit width / Fit page | Fit width | MVP | F-11 |
| Ask before opening web links | On / Off | On | MVP | F-15 |
| Full screen while reading | On / Off | On | v1 | F-17 |
| Page layout | Continuous / Page by page | Continuous | v1 | F-18 |
| Two-page spread | Off / Automatic / Always | Automatic (a page area of 840 x 480 dp and more; off below 816 dp), set after the real-Fold session; Off and the row hidden until F-19's three slices are in | v1, after production | F-19 |
| Cover page alone in spreads | On / Off | On (OD-23) | v1, after production | F-19 |
| Page colours | Normal / Dim / Night (Sepia from v1) | Normal | Dim and Night: vc1 (the operator, 2026-12-06); Sepia: v1 | F-20 |
| Keep pictures natural in Night | On / Off | On | v1 | F-20 |
| Keep screen on while reading | On / Off | Off | MVP | F-99 |
| Volume keys turn pages | On / Off | Off | 0.9.3 (vc4; the operator, 2026-12-22) | F-24 |
| Tap screen edges to turn pages | On / Off | Off | v1 | F-24 |
| Crop margins | On / Off | Off | v2 | F-26 |
| Read-aloud speed | Slower / Normal / Faster | Normal | v2 | F-34 |

**Keep screen on while reading** (F-99, MVP; cycle keep-screen-on): its description in S-06 reads
"The screen stays on while a document is open. Uses more battery." It acts only while the viewer is
on screen, through the window's keep-screen-on flag, with no permission.

**Volume keys turn pages** (F-24, 0.9.3; cycle vc4-reading): its description in S-06 reads "Volume
down goes forward and volume up goes back while you read. Not during a call, while sound is playing or
while TalkBack is on." Only an explicitly stored "on" turns it on.

**Ask before opening web links is stored, and the S-06 row and D-06 read the same stored value**
(cycle 49, F-15): switching it in S-06 changes what the next web-link tap does, and it is kept after a
restart. **It governs web links only (http and https); mail and phone links always show D-06,
whatever the setting** (cycle 49 round 2).

## Annotating, forms and stylus

| Setting | Choices | Default | Tier | Feature |
|---|---|---|---|---|
| Author name for annotations | Free text | Blank | MVP | F-43 |
| Draw with stylus only | On / Off | Off (offered when a stylus is first used) | MVP | F-84 |
| Pressure changes line width | On / Off | On (shown only once a pressure stylus has been seen) | MVP | F-84 |
| Saved signatures | A list with Delete and Add. Kept in app-private storage, excluded from backups, no extra lock (DECIDED, operator) | None | MVP | F-51 |
| Stylus starts drawing in reading mode | On / Off | Off | v1 | F-84 |
| Saved answers for forms | A list with Edit and Delete | None | v2 | F-58 |

Tool colours, thicknesses and opacities are remembered per tool (F-44) and changed in SH-02.
"Reset all settings" resets them too.

## Saving and files

| Setting | Choices | Default | Tier | Feature |
|---|---|---|---|---|
| Save automatically | On / Off | Off (OD-03) | MVP | F-70 |
| Keep the original when saving | Ask on first save / Always / Never | Ask on first save | v1 | F-36 |
| Kept originals and pending saves | Shows the space used, with Clear (asks first). Clear never removes a **pending save**, or the kept original of a file with one (INV-1, technical-approach §5) | - | v1 | F-36 |
| Remember recent files | On / Off. Off never hides files with unsaved changes or a pending save: they stay on Home under "Unfinished work" (MIN-4, INV-1) | On | MVP | F-03 |
| Clear recent files | Action, with confirmation. Entries with unsaved changes or a pending save stay, and the confirmation says how many (INV-1) | - | MVP | F-03 |
| Delete all drafts | Action. Shows the real total (for example "3 files · 412 MB"); a tap opens the **per-file list**; clearing asks first and names what is lost (Q-06). **Pending saves are listed but never deleted** here: "Finish saving or restore the old version first" (INV-1) | - | MVP | F-72 |
| Delete all bookmarks | Action. Shows the count ("12 bookmarks in 3 files"; unavailable with "No bookmarks" when there are none) and asks first: "Delete all 12 bookmarks? This can't be undone." Delete / Cancel. Not touched by Reset all settings | - | 0.9.3 (vc4) | F-21 |
| Folders in the library | A list with Add and Remove | None | v2 | F-08 |

## Appearance

| Setting | Choices | Default | Tier | Feature |
|---|---|---|---|---|
| Light or dark | Follow system / Light / Dark | Follow system | MVP | F-80 |
| Colour theme | Ink / Sage / Plum / Ember / Match wallpaper | Ink | MVP | F-80 |
| Language | Follow system | English only until v2 | v2 | F-90 |

**Colour themes** (adopted from the operator's UI design, 2026-11-12): each theme has a light and
a dark version and changes only the app around the page (background, accent and its soft tint),
never the page itself. In dark mode the app tints **only the empty paper** (placeholders and
transparent areas); the page image itself is never altered in the first release (Q-11). Night
and sepia page themes are separate (F-20; Night in vc1, Sepia in v1). **Match wallpaper**
takes the accent from the phone's wallpaper colours, which needs **Android 12 or later**. On
Android 10 and 11 it is shown as unavailable with the reason "Wallpaper colours need Android 12
or later". The app checks these wallpaper-derived colour pairs at runtime, each for 4.5:1
contrast for text: **accent on bar, accent on bg, accent on soft, and onAccent on accent**
(from builder-2's design review). `bg` stays **Ink's** background (designer question Q-10's
default). If any pair fails, the app falls back to Ink. Dynamic colour is an Android system API, not a closed
library (ESTIMATE; to confirm in the licence review, OD-20).

The app has no text-size or animation settings of its own. It follows the phone's settings
([08-accessibility.md](08-accessibility.md)).

## About

| Item | Tier | Feature |
|---|---|---|
| Help and about (S-09): help, privacy statement, version, licences, source code link | MVP | F-87 |
| Keyboard shortcuts list | v1 | F-85 |
| Reset all settings (with confirmation) | MVP | F-80 |

## Not settings, on purpose

- **Remember passwords:** not offered (F-04), so a lost phone does not unlock protected
  documents.
- **Send crash reports or usage data:** not offered. The app sends nothing (OD-07), and crash
  services such as Crashlytics are named as not AGPL-compatible [E S40].

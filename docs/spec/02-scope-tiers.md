# 2. Scope in tiers

The operator wants **as many features as possible** in a **free, open-source app on Google
Play** (FACT, 2026-11-12). This file is the full catalogue, in four tiers. Every feature is in
exactly one tier. The numbers (F-xx) match [03-features.md](03-features.md), where each one has
its rules, acceptance criteria, feasibility and licence fit.

- **MVP**: the first release on Google Play. It covers the core jobs of three of the four user
  types: the form signer (U1), the reader (U2) and the reviewer (U3). Nothing in it may lose work.
- **v1**: the first complete release. It adds the organiser (U4) and the comfort features people
  miss in their second week.
- **v2**: the broad "strong PDF app" set: creating, converting, protecting, more reading modes.
- **Later**: large, unproven, or dependent on research that has not been done.
- **When possible** (cycle 53, the operator's decision of 2026-11-19): built when a builder is free,
  in its own lane (the plan's M9); it ships as soon as it is done and reviewed, and **it never blocks
  the MVP**.

## Taking a hard look at the MVP

Round 1 put 38 of 72 features in the MVP. Round 2 had 88 features with an MVP of 29. Round 3 has
**93** features and an MVP of **30**: the typed signature (F-55) moved into the MVP, so that a
screen-reader user can sign (review finding MAJ-7, lead's decision). Five v1 features were added
for market expectations (MIN-14, lead's decision): F-27, F-28, F-29, F-36, and F-59 (the
picture-signature part of the old F-55). The operator approved these tiers on 2026-11-12 (OD-04,
DECIDED).

Nine round-1 MVP features moved out in round 2, because the MVP can ship without them and they
add design and test work:

- **Page organising** (F-60, F-61, F-62) and **thumbnails** (F-13) moved to v1. They serve U4,
  who can wait one release. They share one grid, so they move together.
- **Text notes** (F-42) moved to v1. Highlight, ink and the selection menu cover review in the
  MVP; notes need a typing editor and note markers.
- **Full screen** (F-17) and **document properties** (F-09) moved to v1. Both are polish.
- **Very large files** (F-06) and **file changed elsewhere** (F-76) are no longer separate
  features. F-06 became quality rules in [09-non-functional.md](09-non-functional.md), and F-76
  is part of Save (F-70).

The test for the MVP was: **can a person open any PDF, read it, find text, mark it up, fill and
sign a form, save it safely, and send it back, on a normal or foldable phone, with a screen
reader?** Every MVP feature below is needed for that sentence, or protects the user while doing
it. Signing with a screen reader is possible because the typed signature (F-55) is in the MVP.

Some MVP criteria need real hardware to be checked: stylus palm rejection, pressure and
latency (F-84); surviving a real flip cover screen (F-81); and absolute speed numbers (09).
They are marked **UNVERIFIED UNTIL HARDWARE**, each with an emulator subset the team can run now.
OD-21 (DECIDED) uses real hardware before the first public release. The operator's Honor Magic V5
is the available book foldable; a stylus and a flip phone are still not available.

## MVP (31)

| ID | Feature | Why it is in the MVP |
|---|---|---|
| F-01 | Open from inside the app | Without it there is no app. |
| F-02 | Open from another app or the file manager | Most PDFs arrive by email, chat and downloads (U1). |
| F-03 | Recent files | Home needs content; people return to the same files. |
| F-04 | Password-protected PDFs | Statements and contracts are often protected; failing on them looks broken. |
| F-05 | Damaged files | Real-world PDFs are often slightly broken; the app must never crash on them. |
| F-10 | Continuous page view | The basic way to read. |
| F-11 | Zoom | Essential on a phone screen. |
| F-12 | Page navigation | Long documents need jumping, not only scrolling. |
| F-14 | Contents (outline) | Long documents are hard to use without it, and the engine provides it cheaply [E S15]. |
| F-15 | Links | Contents pages and references depend on links. |
| F-16 | Remember reading position | The reader's (U2) top need. |
| F-30 | Search in document | One of the most used reader actions. |
| F-31 | Select and copy text | People copy addresses, numbers and quotes. |
| F-40 | Highlight, underline, strike-out, squiggly | The core of review (U3). |
| F-41 | Freehand ink and eraser | Quick marks, and the base of drawn signatures. |
| F-43 | Select, move, change, delete annotations | Without it, mistakes cannot be fixed. **Changing or removing a mark from reading mode** (was v1) is brought **before the closed test or its first update** (the operator, 2026-12-03; cycle marks-in-reading). |
| F-44 | Tool options | Reviewers need a few colours and thicknesses. |
| F-45 | Undo and redo | Editing without undo is unsafe. |
| F-50 | Fill interactive forms | The form signer's (U1) main job. |
| F-51 | Drawn signature | The form signer's (U1) main job. |
| F-55 | Typed signature | Lets a TalkBack user, or someone who cannot draw, sign; small (MAJ-7). |
| F-70 | Save | Edits are useless if they cannot be saved. |
| F-71 | Save a copy | Needed for read-only and shared files, which open as copies [P §4.2]. **The keep line and Save a copy for every file type** (cycle keep-a-copy, the operator's request of 2026-12-06): in vc1 if built and reviewed before the testers are ready, otherwise the first update during the closed test. |
| F-72 | Change protection and recovery | The app must never lose work. |
| F-73 | Share | Sending the result back ends U1's and U3's job. |
| F-80 | Settings | The few behaviours that differ between people (stylus mode, theme, recent files). |
| F-81 | Adaptive layout and continuity | The operator asked for foldables; also, for apps that target API 36, Android ignores "not resizable" and orientation locks on screens 600 dp and wider [P §2.7]. Cover-screen survival is unverified until hardware. |
| F-84 | Stylus | Ink with a stylus is unusable without palm handling [P §6.3]. Palm rejection quality, pressure and latency are unverified until hardware (OD-21). |
| F-86 | Accessibility, Level 1 | Must be built in from the start; hard to add later [P §6.1]. |
| F-87 | Help, about, licences and source code | The AGPL requires the source to be offered [E S41]; licence notices are required. |
| F-99 | Keep the screen on while reading | The operator's choice (2026-12-02), for before the closed test: a small comfort for long documents, a window flag with no permission. Moved out of F-24 (v1). |

## v1 (29)

| ID | Feature | Why v1 |
|---|---|---|
| F-07 | Pinned files | Useful once people have many recent files. |
| F-09 | Document properties | Explains read-only and protected files; not needed to do a job. |
| F-27 | Search and filter recent files | A market expectation once the list is long (MIN-14). |
| F-28 | File actions: rename, duplicate, delete | A market expectation; depends on what each provider allows (MIN-14). |
| F-29 | Revert | Lets U4 undo a save safely; needs F-36 for "restore the original" (MIN-14). |
| F-36 | Keep the original when saving | U4's "never overwrite the original by accident" (MIN-14). |
| F-13 | Page thumbnails | Comes with the page organiser grid. |
| F-17 | Full-screen reading | Polish; reading works without it. |
| F-18 | Page-by-page mode | A preference, not a need. |
| F-19 | Two-page spread | The best use of the unfolded screen [P §3]; single pages work first. **After production (the operator, 2026-12-02)**; specified in cycle side-by-side, three slices. |
| F-20 | Night and sepia page themes | Comfort; the app's dark theme covers the interface in the MVP. **Dim and Night ship in vc1**, by the operator's decision of 2026-12-06 (they were to be the first closed-test update); Sepia and "Keep pictures natural in Night" stay v1. |
| F-21 | Own bookmarks | Position memory (F-16) covers the main need. **Ships in 0.9.3 (vc4)**, the first closed-test update, by the operator's decision of 2026-12-22. |
| F-24 | Reading comfort options | Small helpers. **The volume keys ship in 0.9.3 (vc4)**, by the operator's decision of 2026-12-22; tapping the screen edges stays v1. |
| F-42 | Text notes and comments | Needed for full review, after markup works. |
| F-46 | Annotation list | Needed when documents have many notes. |
| F-47 | Shapes | Common in technical review. |
| F-48 | Free text box | Typing on the page; needed for flat forms (F-52). |
| F-52 | Fill and sign flat forms | Many forms have no fields. |
| F-59 | Signature from a picture | Convenience; the typed signature covers the need in the MVP. |
| F-57 | Reset form | Small, and pairs with F-50. |
| F-60 | Reorder pages | The organiser's (U4) main job. |
| F-61 | Rotate pages | The most common scan problem. |
| F-62 | Delete pages | The second most common. |
| F-63 | Insert blank page | Completes basic organising. |
| F-64 | Merge documents | A common office job; larger UI. |
| F-65 | Extract and split | Shares the work of F-64. |
| F-74 | Print | Phones print rarely, but users expect it. |
| F-82 | Book posture layout | Google's own reading example for foldables [P §2.2]; needs the spread (F-19). |
| F-85 | Keyboard and mouse shortcuts | Google's Tier 2 items [P §6.4]; foldables are often used with a keyboard [P §6.4]. |

## v2 (21)

| ID | Feature | Why v2 |
|---|---|---|
| F-08 | Folder library | Useful, but the folder picker has limits that need careful design [P §4.1]. |
| F-22 | Text view | An accessibility aid after Level 1 works. |
| F-26 | Crop margins | Comfort; unproven (ESTIMATE). |
| F-34 | Read aloud | Uses the phone's speech engine; after the core. |
| F-35 | Look up and translate | Small, but depends on other apps. **Ships in 0.9.3 (vc4)**, moved from v2 by the operator's decision of 2026-12-22. |
| F-39 | Comment replies | Review workflows; not covered by the memo. |
| F-49 | Stamps | Business review extras. |
| F-53 | Flatten on export | Not covered by the memo; needs a spike check. |
| F-58 | Saved answers for forms | Saves typing for frequent form signers. |
| F-66 | Images to PDF | A creating job; needs a spike check for images. |
| F-68 | Duplicate and copy pages | Extends organising. |
| F-75 | Export pages as images | Few users need it. |
| F-77 | Reduce file size | Common request; lossless part is proven in docs [E S28]. |
| F-78 | Add, change or remove a password | Protecting job; engine supports it [E S28]. |
| F-79 | Redaction | Strong privacy feature that MuPDF makes possible [E S15]. |
| F-88 | Drag and drop with other apps | Split-screen convenience; not researched. |
| F-89 | Cover and retype | The honest substitute for text editing. |
| F-90 | Translations and right-to-left | A free global app needs it, after the English version settles (OD-13). |
| F-92 | Two documents side by side | Google's Tier 1 multi-instance item [P §2.5]. |
| F-93 | Export text | Small. |
| F-94 | Edit document properties | Small privacy helper; not in the memo. |

## Later (13)

| ID | Feature | Why later |
|---|---|---|
| F-23 | Reflow reading mode | Not researched; depends on text quality. |
| F-25 | Auto-scroll | Niche. |
| F-32 | Search across documents | Needs an index; large. |
| F-33 | Text recognition (OCR) | Needs an open OCR engine and large language data (OD-28). |
| F-38 | Import and export annotations (XFDF) | Not documented for MuPDF in the memo. |
| F-54 | Certificate digital signatures | Large; Java support unproven [E S15] (OD-25). |
| F-56 | Create form fields | Not covered by the memo. |
| F-67 | Scan with the camera | Needs open camera and edge-detection libraries; large. |
| F-69 | Page numbers, header, watermark | Not covered by the memo. |
| F-83 | Cover screen reading layout | Not in v1 (work order); makers gate it; no emulator can test it [P §2.6][P §2.9]. |
| F-91 | Attachments inside PDFs | Rare, and a security risk if handled carelessly. |
| F-95 | Tabletop posture layout | No reader does it yet; nice to have [P §3][P §8.2 rule 6]. |
| F-97 | Accessibility, Level 2 (tagged PDFs) | Not found for any engine [P §6.1]. |

## When possible (1)

| ID | Feature | Why "when possible" |
|---|---|---|
| F-98 | Other file types, read only | The operator's decision (2026-11-19): "Add the support when possible, read only for everything. Editing is for some future release." MuPDF already reads them; the work is the read-only mode and the flowing layout. |

## Counts

MVP 31, v1 29, v2 21, later 13, when possible 1: 95 features in total (F-99 added in cycle keep-screen-on). Also see "Not possible or not planned"
and "Retired feature numbers" at the end of [03-features.md](03-features.md).

## Comparison with strong PDF apps

The catalogue was checked against what strong PDF apps offer today, area by area:

- **Reading:** continuous, page-by-page, two-page spread, night and sepia, reflow, read aloud,
  bookmarks, outline, thumbnails, search, recent files and library.
- **Annotating:** markup, ink, notes, shapes, text boxes, stamps, replies, list.
- **Forms and signatures:** fill, flat forms, saved answers, drawn, typed and image signatures,
  certificate signing.
- **Pages:** reorder, rotate, delete, insert, merge, split, duplicate, numbering.
- **Creating and converting:** images to PDF, camera scan, export images, export text, compress.
- **Protecting:** password, redaction, editing properties.
- **Files:** recent list with search and filter, pins, rename, duplicate and delete, keep the
  original, revert (v1; added in round 3 for market expectations).
- **Print and share.**

The only common areas missing are true text editing and XFA forms, which are not possible with a
free engine ([03-features.md](03-features.md), "Not possible"). This comparison is from general
product knowledge, not a researched competitor study (ESTIMATE). A study is not needed to design
the MVP.

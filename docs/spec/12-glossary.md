# 12. Glossary

Terms you will meet in this specification, in plain words.

## PDF terms

| Term | Meaning |
|---|---|
| **PDF** | Portable Document Format: a file that looks the same on every device. Pages are fixed, like printed paper. |
| **Page content** | What is printed on the page itself: text, pictures, drawings. The app shows it but (until F-89) does not change it. |
| **Annotation** | A mark added on top of a page: highlight, underline, strike-out, ink drawing, note, text box, shape, stamp. Stored in the PDF in a standard way, so other apps can show and edit it. |
| **Text markup** | Highlight, underline and strike-out: annotations tied to a piece of text. |
| **Ink** | A freehand drawing annotation made with a finger or stylus. |
| **Note** (sticky note) | An annotation shown as a small marker on the page that opens to show text. |
| **Comment** | Text attached to an annotation. Other apps may add replies to comments. |
| **Free text box** | An annotation that shows typed text directly on the page. |
| **Stamp** | A ready-made picture annotation, like "Approved". |
| **Form field** | An area of a PDF made for filling in: text field, check box, radio button, drop-down, list, signature field. |
| **AcroForm** | The standard kind of PDF form. This app supports it. |
| **XFA form** | An older Adobe-only form type. This app does not support it. |
| **Flatten** | Make annotations and form entries part of the page content, so they can no longer be changed or removed in other apps. |
| **Outline** | The PDF's own table of contents, a tree of entries that jump to places in the document. Called "Contents" in this spec, "Bookmarks" in some apps. |
| **Own bookmarks** | Places the user marks in this app (F-21). Different from the outline. |
| **Page label** | A page "name" set by the document, like "iv" or "A-3", which can differ from its position number. |
| **Link** | An area of a page that jumps to another page or opens a web address. |
| **Password-protected** (user password) | The document cannot be opened without a password. |
| **Restrictions** (owner password, permissions) | Settings by the document's author that forbid printing, copying or changing, even when it opens without a password. |
| **Encryption** (RC4, AES) | The methods used to protect PDFs with passwords. AES-256 is the modern one. |
| **Damaged file** | A PDF whose internal structure is broken. Often repairable for viewing. |
| **Incremental save** | Saving by adding changes to the end of the file instead of rewriting all of it. Faster and keeps the original content intact. |
| **Rendering** | Turning a page into a picture on screen. The app renders small parts of a page (tiles) at the zoom needed. |
| **Reflow** | Rearranging a page's text to fit the screen width, like an e-book. Hard for PDFs because their layout is fixed. |
| **Text extraction** | Reading the text out of a page, with its position. Needed for search, selection, copying and screen readers. Scanned pages have no text unless OCR is used. |
| **OCR** | Optical character recognition: finding text in a picture of a page (a scan). |
| **Tagged PDF** | A PDF that includes information about its structure (headings, paragraphs, reading order). Helps screen readers. |
| **JavaScript (in PDFs)** | Small programs inside a PDF, used for form calculations and checks. This app never runs them, for safety. |
| **Attachment** | A file stored inside a PDF. |
| **Digital (certificate) signature** | A cryptographic seal that proves who signed and that nothing changed since. Different from a drawn signature, which is a picture on the page. |
| **PDF engine** | The software library that reads, renders, changes and saves PDFs. The app's features depend on it. The app uses MuPDF (decision 0001). |

## Android and device terms

| Term | Meaning |
|---|---|
| **dp** (density-independent pixel) | Android's unit of screen size that means about the same physical size on every phone. 48 dp is roughly 9 mm. |
| **Window size class** | Android's groups of window width: compact, medium, expanded, large and extra-large (and three of height). The app adapts to these, not to the device model. |
| **Foldable (book-style)** | A phone with a small outer screen that opens like a book into a large, nearly square inner screen. |
| **Flip phone** | A normal tall phone that folds in half across; when closed, a small outer (cover) screen is visible. |
| **Outer screen / cover screen** | The small screen on the outside of a folded phone. |
| **Posture** | How a foldable is held: flat, tabletop or book. |
| **Tabletop posture** | Half-open with the fold across the screen horizontally, bottom half lying on a table, top half standing like a laptop screen. |
| **Book posture** | Half-open with the fold down the middle vertically, held like an open book. |
| **Hinge / fold** | Where the screen bends. Some devices have a gap there ("separating" fold). |
| **Split screen (multi-window)** | Two apps shown side by side or one above the other. |
| **Free-form window** | An app window that can be moved and resized, like on a computer (on some devices and with an external display). |
| **Configuration change** | What Android calls a change to the window (fold, unfold, rotate, resize). Apps must keep the user's state across it. |
| **Process death** | Android closing the app in the background to free memory. The user may not notice, so the app must restore everything when they return. |
| **Activity** | Roughly, one screen of an Android app as the system sees it. "Don't keep activities" is a developer setting that destroys screens as soon as you leave them, used for testing recovery. |
| **Intent ("Open with", "Share")** | How one Android app hands a file or action to another. |
| **Storage Access Framework (SAF)** | Android's system file picker and the rules behind it. Lets the app open files the user picks, including from cloud apps, without access to all files. |
| **Persistable permission** | Lasting access to a file the user picked, so it can be reopened from recent files later. Not every source grants it. |
| **All files access** | A broad permission to read every file on the phone. Google Play allows it only for a few app types. This app does not use it. |
| **App private storage** | Storage only this app can read. Removed when the app is uninstalled. |
| **Keystore** | Android's safe place for encryption keys. |
| **Share sheet** | Android's list of apps to share something with. |
| **Sheet** | A surface that appears over part of a screen (often from the bottom) with options or content. |
| **Dialog** | A small window that asks one question or reports one problem. |
| **Pane** | A part of a wide screen that shows its own content next to another part. |
| **TalkBack** | Android's screen reader, which speaks what is on screen and lets blind users control the phone. |
| **Switch Access** | Android's way to control the phone with one or two switches instead of touch. |
| **Accessibility Scanner** | A Google app that checks a screen for common accessibility problems. |
| **Palm rejection** | Ignoring a hand resting on the screen while writing with a stylus. |
| **Low-latency ink** | A way of drawing that shows the line under the pen tip faster than normal screen updates. |
| **API level** | The number of an Android version used by developers. Android 10 is API 29, the planned minimum. |
| **Jetpack WindowManager** | An Android library that tells the app about folds and postures. |
| **Emulator** | A simulated phone on a computer. The team has `pdf-phone`, `pdf-fold` and `pdf-flip`. |
| **Google Play data safety** | A form in Google Play where the app declares what data it collects and shares. |

## Terms added in round 2

| Term | Meaning |
|---|---|
| **MuPDF** | The open-source PDF engine the app is built on, made by Artifex. Licensed under the AGPL ([decision 0001](../decisions/0001-pdf-engine.md)). |
| **PDFium** | The PDF engine inside Chrome. Permissively licensed. The fallback if MuPDF fails the spike. |
| **AGPL** (GNU Affero General Public License) | An open-source licence. Anyone who gets the app may receive, change and share its full source code. Our whole app must use it, because MuPDF does. Foldmark uses version 3.0 or later (OD-19). |
| **Closed library** | Software whose source is not open, such as Google Play Services or ML Kit. It cannot be shipped in an AGPL app. |
| **Spike** | A short throwaway experiment that proves or disproves a technical question before real building starts. |
| **Working copy** | The app's private copy of the open PDF. Edits are made on it, and Save writes it back. |
| **Edit journal** | The app's private list of the changes made, saved within seconds, so nothing is lost if the app is closed. |
| **Redaction** | Permanent removal of text or images from a PDF. Different from covering them up. |
| **Cover and retype** | Hiding text under a box and typing new text on top. The old text is still in the file. |
| **Appearance stream** | The stored drawing of an annotation. Other PDF apps draw annotations from it, so we always write one. |
| **Medium, Large, Extra-large** (width classes) | Medium is 600 to 839 dp, Large 1200 to 1599 dp, Extra-large 1600 dp and up. Large and Extra-large use the Expanded layouts. |
| **Activity recreation** | Android rebuilding the app's screen after a fold, unfold, rotation or resize. The app must put everything back. |
| **Semantics** | The information an app gives TalkBack about what is on screen. A page we draw ourselves has none unless we add it. |
| **16 KB page size** | A memory setting on newer phones. Google Play requires it for new apps that target API 35 or later, so for us from the first upload (NFR-28). |
| **Android vitals** | Google Play's measurements of crashes, freezes (ANR), start time and memory, with "bad behaviour" lines. |
| **ANR** | "App not responding": the app froze long enough for Android to offer to close it. |
| **Tier 1 / 2 / 3 (adaptive quality)** | Google's quality levels for large-screen apps. Tier 3 is "adaptive ready" (for example, keeping state when folding); Tiers 2 and 1 add more. |
| **Front-buffer rendering** | Drawing a pen stroke directly to the screen, for low delay. |
| **Persistable grant** | Lasting permission to open a file the user picked. Android limits how many an app may keep. |
| **F-Droid** | A store for open-source Android apps. |

## Terms added in round 3

| Term | Meaning |
|---|---|
| **Compact height** | A window less than 480 dp tall, such as a phone held sideways. It gets one pane and no automatic two-page spread, whatever its width. |
| **Jump-back control** | The visible "Back to page 3" control that returns to the place before a jump. It is separate from system Back. |
| **System Back** | Android's Back gesture or button. In this app it closes the open sheet, then the mode, then the document. |
| **Pending save** | The complete new version of a file, kept in private storage until it has been copied over the original. |
| **The independent checks** | Tools that share no code with MuPDF and that the team can run now: `qpdf --check`, Poppler's `pdftoppm`, `pdftotext` and `pdfinfo`, and Chrome on the emulator if present. |
| **qpdf / Poppler** | Two open-source PDF tool sets in the team's tools folder, used to check the files the app saves. |
| **Unverified until hardware** | An acceptance criterion that needs a real device or stylus. The team runs an emulator subset now (OD-21). |
| **Fake document provider** | A small test storage provider inside a spike app that behaves like a badly behaved real one. |
| **SIL Open Font License (OFL)** | A free licence for fonts, used for the bundled typed-signature font. |
| **Hybrid XFA** | A form file with both XFA and a normal AcroForm, so it can still be filled in this app. |

## Terms added in cycle 3

| Term | Meaning |
|---|---|
| **KEPT / CUT / UNKNOWN** | A spike's verdict on a point: proven and kept; dropped or left to the app; not yet known. |
| **Backup (save)** | A copy of the original file in private storage, made before saving over it and kept until the save is confirmed. |
| **Patient read-back** | Reading the saved file back to check it, and waiting while a slow storage provider is still writing. |
| **Native cache** | MuPDF's own memory for decoded pictures and fonts, separate from the app's picture cache, with its own budget. |
| **Repaired file** | A damaged file that MuPDF fixed in memory when opening. The app saves its changes only as a copy. |
| **ABI** | The kind of processor a native library is built for. The app ships arm64-v8a (phones) and x86_64 (emulators). |
| **Save status line** | The line under the file name that says "No changes", "N changes, not saved yet", "Saving… NN%", "Saved just now" or "Not saved: reason" (04). |
| **Colour theme** | Ink, Sage, Plum or Ember: the app's accent colours around the page, each in light and dark. "Match wallpaper" takes them from the phone (Android 12 or later). |
| **Font subset** | Only the letters actually used, embedded in the PDF, so a typed signature adds about 18 KB instead of the whole font. |

## Words used for status in this spec

| Word | Meaning |
|---|---|
| **FACT** | Stated by the operator. |
| **DECIDED / CLOSED** | A decision that is made: by the operator (DECIDED) or by the work order or a platform rule (CLOSED). |
| **CONFIRMED / CHANGED / OPEN** | The round-2 status of a round-1 assumption (A-xx), in [11-open-decisions.md](11-open-decisions.md). |
| **SPIKE** | Must be proven in the spike ([technical-approach.md](technical-approach.md) §7). |
| **ESTIMATE** | A number or claim chosen as a starting point, not from a source, to be measured or checked. |
| **[E Sxx], [E §n]** | A source in [research/pdf-engine.md](research/pdf-engine.md): its source list (Sxx) or a section (§n). |
| **[P §n]** | A section in [research/platform-and-foldables.md](research/platform-and-foldables.md). |
| **OD-xx** | A decision, in [11-open-decisions.md](11-open-decisions.md). |
| **MVP / v1 / v2 / later** | The tier of a feature (see [02-scope-tiers.md](02-scope-tiers.md)). |
| **vc1** | The first release to the closed test (version code 1). |

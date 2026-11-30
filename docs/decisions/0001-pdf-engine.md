# 0001. PDF engine: MuPDF (decided on spike A1's evidence)

- **Status:** **Decided** (2026-11-12). MuPDF passed every in-scope test of spike A1. PDFium is the
  measured fallback (spike A2).
- **Date:** 2026-11-12. The first version (provisional) was written the same day, before the
  spikes.
- **Decided by:** the `architect` seat, on the operator's decision of 2026-11-12 that the app may
  be published as open source under the AGPL, and on the evidence of spikes A1, A2 and B1. The
  shipped ABIs and the size were decided by the lead (2026-11-12).
- **Sources:**
  - [`docs/spec/research/pdf-engine.md`](../spec/research/pdf-engine.md) by `builder-1` (cited as
    [E Sxx] for its source list and [E §n] for its sections);
  - [`docs/spec/research/platform-and-foldables.md`](../spec/research/platform-and-foldables.md)
    by `builder-2` ([P §n]);
  - the spike result memos [`docs/spec/research/spike-engine.md`](../spec/research/spike-engine.md)
    (A1, A2 and A3, [SE §n]) and
    [`docs/spec/research/spike-platform.md`](../spec/research/spike-platform.md) (B1, cited as [SP Test 1] to [SP Test 4]).

## In plain words

The app is built on **MuPDF**, a mature open-source PDF engine. Its licence (the GNU Affero
General Public License, AGPL) means our whole app must also be open source, which the operator
has accepted. The trial build (spike A1) **measured** MuPDF on the team's emulator and checked
every saved file with two independent PDF tools:
- annotations, forms, page changes, password files and damaged files all worked, with no crash
  and no corrupt output;
- the app has four jobs of its own that MuPDF does not do for it (listed below).

**PDFium**, the engine inside Chrome, was also tried (spike A2). It would work as a fallback, but
it needs about 3 to 5 weeks of extra work and has two gaps, so it stays as insurance only.

## Context

- The app needs an engine that draws pages, finds text, creates annotations that other PDF apps
  show, fills forms, changes pages, saves safely and opens password-protected files, the same on
  every phone ([E §1], [E §5]).
- Google Play requires native libraries that support 16 KB memory pages. For a new app this
  applies from the first upload: Google made it required for new apps and updates that target
  API 35+ from 2025-11-01 ([Google's blog, 2025-05-08](https://android-developers.googleblog.com/2025/05/prepare-play-apps-for-devices-with-16kb-page-size.html)),
  and updates without it cannot be released after 2027-02-01 [P §5.3].
- Android's own `PdfRenderer` and Jetpack `androidx.pdf` are not a base for an editor. They have
  no page operations and no signatures, `androidx.pdf` is still beta, and behaviour depends on
  each phone's system updates ([E §3.1], [E §3.2], [P §8.1]).
- PdfBox-Android is stuck on a 2023 PDFBox and is not built for fast drawing [E §3.5].
  Commercial SDKs cost money and are closed, so they cannot ship in an AGPL app ([E §3.6], [E §4]).

## Options

| | MuPDF (`com.artifex.mupdf:fitz`) | PDFium plus our own bridge |
|---|---|---|
| Licence | AGPL-3.0 or a paid commercial licence. With the AGPL, the whole app must be AGPL and its source offered to users [E S36][E S40][E S41]. | BSD-3 and Apache-2.0. Notices only [E S33]. |
| Android package | A ready AAR with a Java API, release 1.28.5 (2026-09-25); tag 1.28.6 (2026-10-29) [E S29][E S30]. 1.28.6 is not on Artifex's Maven repository yet: https://maven.ghostscript.com/com/artifex/mupdf/fitz/1.28.6/ returned 404 when it was checked on 2026-11-12. | None that edits. We write the native bridge ourselves, an ESTIMATE of 3 to 6 weeks for one builder [E §3.3]. |
| Annotations | Creates Text, FreeText, Line, Square, Circle, Polygon, PolyLine, Highlight, Underline, Squiggly, StrikeOut, Stamp, Ink, FileAttachment, Redaction. `update()` rebuilds the appearance. Documented in the JavaScript reference; Java parity is **not confirmed** [E S15]. | 13 types, all marked experimental. The appearance is written by hand with `FPDFAnnot_SetAP` [E S11]. |
| Forms | AcroForm read and fill. No XFA fill [E S15]. | AcroForm. The Android build has no XFA [E S12][E S35]. |
| Pages | Insert, delete, rearrange, merge (graft). Rotation is done by editing the page dictionary [E S15]. | Import, merge, move, delete, rotate, new page [E S24][E S25]. |
| Saving | Incremental or full, with garbage collection, compression and encryption options. A repaired file or a redaction blocks incremental save [E S15][E S28]. | Incremental or full [E S26]. |
| Passwords | `needsPassword`, `authenticatePassword`, `hasPermission` [E S15]. | Open with a password [E S27]. |
| Redaction | Yes, true removal [E S15]. | Not listed. |
| Signatures | `sign` and `validateSignature` exist, but the docs tag them "only mutool run". Java availability is unconfirmed [E S15]. | Read-only [E S23]. |
| 16 KB pages | Not confirmed for the `fitz` AAR; only a viewer build mentions it [E S31]. | The prebuilt library is 16 KB aligned (checked by builder-1) [E S35]. |
| Editing existing text | Not possible; text can only be removed by redaction [E S15]. | Low-level calls only, with no paragraph logic [E S34]. |

## Decision

1. **MuPDF is the engine**, through the `com.artifex.mupdf:fitz` Android package, version
   1.28.5, pinned with its SHA-256 [SE §2]. Decided on A1's evidence.
2. **The app is licensed under the GNU AGPL 3.0 or later** (SPDX `AGPL-3.0-or-later`; DECIDED by
   the operator on 2026-11-13, OD-19),
   and its full source is offered to every user (OD-18).
3. **No closed libraries ship in the app.** Artifex names Google Play Services and Crashlytics
   as not AGPL-compatible [E S40]. Excluding other closed Google libraries (ML Kit, Firebase) and
   closed ad SDKs is **our inference**, because Artifex's list is not exhaustive. Every dependency
   must have an AGPL-compatible licence (licence review: OD-20).
4. **The engine runs in its own process**, because PDF files are untrusted input [E §5][E S4]
   (details in [technical-approach.md](../spec/technical-approach.md)).
5. **PDFium is the measured fallback** (A2, below). It is not started now.
6. **Shipped ABIs: arm64-v8a and x86_64 only** (lead decision). Their MuPDF libraries are 16 KB
   aligned; the 32-bit ones (armeabi-v7a, x86) are not, so they are not shipped [SE §7].
7. **Size: accepted** (lead decision). MuPDF adds about **10.9 MB** per ABI to the installed app
   (arm64-v8a; x86_64 about 11.3 MB), and about **5.5 MB compressed** for download [SE §7].
8. **Engine behind a small interface**, so that it can be changed if OD-20 goes badly
   [SE §A2.7] (OPINION, adopted).

## What the spikes measured

Spikes **A1** (MuPDF) and **B1** (platform) ran on the team emulators (`pdf-phone`, Android 17;
B1 also on `pdf-phone-api29`, Android 10, and `pdf-fold`). Saved files were checked with
**the independent checks**: `qpdf --check` and `qpdf --json` (`tools\qpdf`), and Poppler's
`pdftoppm`, `pdftotext` and `pdfinfo` (`tools\poppler`). Neither shares code with MuPDF. Adobe
Acrobat Reader, Chrome and other apps are **not checked until a device is available** (OD-21).

Where things live:
- the spike orders are in the team folder `C:\Projects\pdfreader\orders\`, not in the
  repository;
- A1 and A2's code, `spikes/testdata/` and the evidence (`spikes/engine/evidence/`,
  `spikes/engine-pdfium/evidence/`) are on branch `spike/engine`;
- B1's code and `docs/spec/research/spike-platform-evidence/` are on branch `spike/platform`;
- the two result memos are copied unchanged onto this branch, under `docs/spec/research/`.

| # | What was checked | Result | Evidence |
|---|---|---|---|
| M1 | 16 KB-aligned native libraries, and the size | **KEPT** for arm64-v8a and x86_64 (ELF alignment 0x4000; libraries start on 16 KB boundaries in the APK). **CUT**: the 32-bit libraries (0x1000), so they are not shipped. Size about 10.9 MB per ABI, 5.5 MB compressed: accepted by the lead | [SE §7] |
| M2 | The Java API creates highlight, underline, strike-out, ink, text note and free text, each with an appearance, saved incrementally | **KEPT**: all six drawn by Poppler, **0 pixels changed outside** the new annotations, the original bytes kept at the start of the file, and the 4 existing annotations identical. **UNKNOWN**: whether they look right in **other apps** (Adobe, Chrome, Drive). This stays UNKNOWN until a device test | [SE §3] |
| M3 | AcroForm text, multi-line text, check box, radio and drop-down | **KEPT**: the values read back by `qpdf --json` and drawn by Poppler. **UNKNOWN**: whether field frames survive refilling on real forms with `/MK` borders | [SE §4] |
| M4 | Reorder, rotate, delete; insert from another file, merge, split | **KEPT**: page counts, order and rotation all right, and links and bookmarks follow reorder and the deletion of *other* pages. **CUT from MuPDF**: links and bookmarks that point at a **deleted** page are left dangling, so the app must clean them up (F-62) | [SE §5] |
| M5 | Password files and restrictions | **KEPT**: user password (wrong, right), and edit and save that **keeps the encryption** (AES-256 revision 6 unchanged). **CUT from MuPDF**: **owner restrictions are reported but not enforced**, so the app must enforce them (F-04, OD-08). **UNKNOWN**: MuPDF says "accessibility" is not permitted where qpdf says it is allowed. Also an app work item: the page count is visible before the password, so the app must check `needsPassword()` first (F-04) | [SE §6] |
| M6 | Broken cross-reference table; truncated file | **KEPT**: no crash; the broken file is repaired and its full save is clean; the truncated file opens and shows what is left. A repaired file cannot be saved incrementally (MuPDF throws). **CUT**: saving a repaired truncated file **over the original**, because the re-saved file lost its fonts and other apps showed no text. So a repaired file is saved as a copy, with a warning (F-05, F-70) | [SE §6] |
| M7 | Memory with 1,000-page and 330 MB files, on a 2 GB emulator | **KEPT** for the picture-cache budget. **Added:** a separate budget for MuPDF's own native cache (start near 100 MB, ESTIMATE), because uncapped it pushed native memory to about 333 MB | [SP Test 2] |
| M8 | Safe save through a fake provider with the bad cases, and kills mid-save, on Android 10 and 17 | **KEPT**: journal + backup + `"wt"` + patient read-back + repair at the next start. A half-written original exists only between a kill and the next start; only Save a copy has no such window. **CUT**: plain `"w"` (it tore the file even with an honest provider). **UNKNOWN**: real providers | [SP Test 3] |
| M9 | PDF JavaScript is never run | **Not tested** (not in A1). Still to prove in a later spike | — |
| M10 | The engine works from a separate process | **Not tested**. B1 ran MuPDF in the app process, with one thread owning all MuPDF calls | [SP app] |
| M11 | Certificate signing through the Java API | **Dropped** from the spike (the MVP signature is drawn or typed). The AAR does contain `PKCS7Signer`, `PKCS7Verifier` and `PDFWidget.sign`/`verify`, but nothing was run (OD-25) | [SE §9] |

Emulator timings (comparison only, not pass or fail) [SE §8]:
- first page in 13 ms for a text file, about 90 ms for a scanned page, and 21 ms for the
  1,000-page, 100 MB file opened in place;
- 0.2 ms for an incremental save of one highlight on a small file, and 235 ms on the 100 MB file.

**The stop rule did not trigger.** MuPDF's annotations are drawn correctly by Poppler [SE §1].

**App work items** that MuPDF leaves to us [SE §1]:
1. clean up links and bookmarks that point at a deleted page (F-62);
2. save a repaired file only as a copy, with a warning (F-05, F-70);
3. enforce owner restrictions (F-04, OD-08);
4. show nothing of a protected file, not even its page count, before the password is accepted
   (F-04).

## The fallback: PDFium (spike A2)

A2 built a 240-line C layer over the `pdfium-binaries` release `chromium/8152` (NDK r29) and ran
the render and annotation tests only [SE §A2.1]:
- **KEPT:** pages render; highlight, underline, strike-out, ink and text note get appearances,
  are saved incrementally and are drawn by Poppler with 0 pixels changed elsewhere; existing
  annotations survive.
- **Smaller:** about 3.4 MB compressed and 6.8 MB installed for arm64-v8a, 16 KB aligned. It is
  about as fast as MuPDF on the emulator [SE §A2.3][SE §A2.5].
- **Two gaps:**
  1. **Free-text appearance:** PDFium's public calls cannot make a real FreeText annotation whose
     appearance has text (no font can be supplied). The workaround is a Stamp with text objects,
     and how other apps treat that is UNKNOWN [SE §A2.4].
  2. **Render-before-save:** PDFium keeps no appearances unless the page is drawn once with
     annotations just before saving [SE §A2.4].
- **Cost:** PDFium needs our own native layer for everything MuPDF gave as ready Java calls. A2
  ESTIMATES **16 to 25 working days** for one builder to reach A1's coverage: forms (the biggest
  risk), page operations, hard files, free text and hardening [SE §A2.6]. Forms, page operations
  and hard files were not tested with PDFium.
- **When to switch:** only if OD-20 (AGPL on Google Play) goes badly. In that order of work:
  forms, page operations, hard files, free text [SE §A2.7]. Then also re-check the password
  rules (F-04), redaction (F-79), and password protection and compression (F-78, F-77).
  Also plan for two PDFium limits A2 found: it has **no "was repaired" flag** known to A2, so
  "repaired, save as a copy" (F-05) would have to be guessed from load errors (unverified), and it
  is **not thread-safe**, so it needs one global lock [SE §A2.6].

## Consequences

- Good: the widest free feature set (redaction, many annotation types, appearance regeneration,
  merge), ready Java calls with no native layer of our own, and a monthly release cadence
  [E S29][SE §10].
- Cost: the whole app is AGPL. The source must be published, anyone may copy and redistribute
  it, and no closed SDKs can be added later ([E §4] points 1 to 4).
- Cost: about 10.9 MB per ABI, accepted by the lead [SE §7].
- Open legal question: builder-1 found no authoritative text on AGPL apps on Google Play. Artifex
  publishes its own MuPDF apps there [E S42], which suggests it is workable, but it is not proof
  (OD-20).
- The editing UI is still ours to build. MuPDF's Android viewer sample has no annotation editing
  or form filling [E S31].
- Still open: "looks right in other apps" (M2, UNKNOWN until a device test), JavaScript (M9) and
  the separate engine process (M10).
- **Not tested in A1** [SE §9]: A1 ran only on the x86_64 `pdf-phone` emulator with Android 17,
  never on arm64, Android 10 or a foldable. The shared files `cjk.pdf`, `signature-field.pdf`
  and `big-1500p-330mb.pdf` were not opened in MuPDF, so CJK rendering in the viewer is
  untested.

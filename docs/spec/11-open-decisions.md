# 11. Decisions, open decisions and assumptions

Three parts:

1. **Decisions (OD-xx)**: decided, closed, or still open for the operator. Each open decision has
   its options, a recommendation, and what it changes.
2. **Status of every round-1 assumption (A-01 to A-36)**: CONFIRMED, CHANGED (and how) or OPEN.
   Every OPEN item points to an open decision.
3. **What changed since round 1.**

## Top open decisions for the operator

On 2026-11-12 the operator decided OD-03, OD-04, OD-06, OD-07, OD-18 and OD-21 ("Go with your
recommendations"). On 2026-11-13 the operator named the app **Foldmark** (OD-31) and started the
build ([../plan/mvp-build-plan.md](../plan/mvp-build-plan.md)). On 2026-11-14 the operator confirmed
the application ID (OD-31), decided who looks after the app after release (OD-32: together), and
agreed to move the repository to the organisation account `TwoRabbitsSoftware/foldmark` before it goes public
(OD-18). On 2026-11-20 the operator re-confirmed Android 10 as the minimum (OD-06) and set the
store listing's message (OD-33). The open decisions that matter most now:

1. **OD-20 Licence and legal review:** ask Artifex in writing about AGPL on Google Play, and keep
   a dependency licence list (including the typed-signature font).
2. **OD-08 Follow author restrictions:** recommended: follow them.
3. **OD-12 Undo history after closing:** recommended: not kept in the MVP.
4. **OD-16 Drawn-signature notice:** recommended: a one-time notice plus Help.
5. **OD-23 Two-page defaults:** recommended: Automatic, with the cover page alone.

## Decisions

### OD-01 Distribution — DECIDED

- **Decision:** the app **will be published on Google Play**.
- **Source:** the operator, 2026-11-12 (FACT).
- **What it changes:** Play's rules apply. Target API 36 now and 37 by August 2027 [P §5.3];
  16 KB native libraries from the first upload (NFR-28) [P §5.3]; no "all files access" [P §4.5]; Android vitals
  thresholds (NFR-01, NFR-22, NFR-34) [P §7.2]; a data-safety form, which is easy if nothing
  leaves the phone.

### OD-02 Pricing — DECIDED

- **Decision:** the app **will be free**.
- **Source:** the operator, 2026-11-12 (FACT).
- **What it changes:** no payment features in any tier. No ads are planned (closed ad SDKs would
  also conflict with the AGPL: our inference, because Artifex's list in [E S40] is not
  exhaustive).

### OD-03 Save model — DECIDED

- **Decision:** (a). An explicit Save, with every change kept safe automatically in a private journal. Saving automatically into the original is a setting, off by default.
- **Source:** the operator, 2026-11-12 (FACT: "Go with your recommendations").
- **Record of the choice** (kept for reference):
- **Options:** (a) explicit Save, with every change kept safe automatically in a private journal;
  "Save automatically" is a setting, off by default; (b) automatic saving into the original; (c)
  always save a new copy.
- **Recommendation:** (a). It never loses work, never changes a file the user only looked at or
  doodled on, and works the same for the many files that are read-only copies [P §4.2]. builder-2
  recommends the same direction: overwrite when writable, always offer a copy [P §8.6].
- **What it changes:** F-70, F-72, D-02, the unsaved marker, Flow 9, and the setting's default.

### OD-04 Scope and tiers — DECIDED

- **Decision:** (a). The 30-feature MVP and the four tiers as written in [02-scope-tiers.md](02-scope-tiers.md), including the round-3 changes (F-55 typed signature in the MVP; F-27, F-28, F-29, F-36 and F-59 in v1).
- **Source:** the operator, 2026-11-12 (FACT: "Go with your recommendations").
- **Record of the choice** (kept for reference):
- **Decided:** "as many features as possible" (operator, 2026-11-12). The catalogue now has 93
  features in four tiers.
- **Was open:** whether the operator accepts the **30-feature MVP**, with page organising in v1. In
  round 3 the lead moved the typed signature (F-55) into the MVP (MAJ-7). The lead also added five
  v1 features for market expectations (MIN-14): recent-list search and filter (F-27), file
  actions (F-28), revert (F-29), keep the original (F-36), and a signature from a picture (F-59).
  The operator approved all of these tiers on 2026-11-12 (Decision above).
- **Options:** (a) the tiers as written in [02-scope-tiers.md](02-scope-tiers.md); (b) move page
  organising (F-60 to F-62, F-13) back into the MVP, adding about 4 features and S-05; (c) a
  smaller MVP without forms (F-50) or signatures (F-51).
- **Recommendation:** (a). It serves the signer, the reader and the reviewer first, and ships
  sooner.
- **What it changes:** which screens are designed first (S-05 is v1 under (a)), and the release
  plan.

### OD-05 PDF engine and its licence — DECIDED

- **Decision:** open source is fine, and the app may be published under the AGPL. On that basis,
  **MuPDF** is the engine, **decided on spike A1's evidence** (2026-11-12). PDFium is the
  measured fallback (A2: 16 to 25 working days, ESTIMATE). Only arm64-v8a and x86_64 are shipped,
  and the size (about 10.9 MB per ABI) is accepted (lead decisions):
  [docs/decisions/0001-pdf-engine.md](../decisions/0001-pdf-engine.md).
- **Source:** the licence decision is the operator's, 2026-11-12 (FACT). The engine choice that
  follows from it is the architect's, in decision 0001.
- **What it changes:** the app is licensed under the GNU AGPL 3.0 or later (OD-19); the source is offered to users (OD-18); no Google Play
  Services or Crashlytics (named by Artifex [E S40]), and by our inference no Firebase or ML Kit; MuPDF's features (redaction, appearance
  `update()`, graft merge) shape v2.

### OD-06 Minimum Android version — DECIDED

- **Decision:** (a). Minimum Android 10 (API 29).
- **Source:** the operator, 2026-11-12 (FACT: "Go with your recommendations").
- **Record of the choice** (kept for reference):
- **Options:** (a) API 29, Android 10: 93.9% of active devices, keeps low-latency ink; (b) API 28:
  97.0%, but no low-latency ink path on those devices; (c) API 31: 77.7% [P §5.1][P §5.2].
- **Recommendation:** (a), as builder-2 recommends [P §8.1]. Re-check the share before release.
- **Re-confirmed by the operator on 2026-11-20** (cycle 56, FACT, passed on by the lead): asked
  whether to move the minimum to Android 12 (API 31: 77.7% of active devices, against 93.9% for
  Android 10), the operator answered "Ok, don't change anything then." **The minimum stays Android
  10 (API 29).** The share is still re-checked before release (M8). **Re-checked for M8 on 2026-12-01:** Android 10 and newer reach **96.6%** of Android devices by Statcounter's measure (web traffic, phones and tablets) (Statcounter, October 2026 data, page updated 2026-11-03, read 2026-12-01 via apilevels.com; re-checked for M8, rq-b123a705d105), so the minimum holds. It is also a claim of the store
  listing (OD-33).
- **What it changes:** which phones can install the app, and the test matrix. The team's
  Android 10 emulator `pdf-phone-api29` now exists, so the minimum can be tested (builder-2's
  memo said it was missing [P §8.3]; it has since been added).

### OD-07 No internet permission — DECIDED

- **Decision:** (a). The app asks for no internet permission at all.
- **Source:** the operator, 2026-11-12 (FACT: "Go with your recommendations").
- **Record of the choice** (kept for reference):
- **Options:** (a) no internet permission at all; (b) internet only for opt-in crash reports with
  an open-source tool; (c) analytics.
- **Recommendation:** (a). It is the strongest privacy promise ("this app cannot send your files
  anywhere") and matches the offline scope. Closed crash tools are not AGPL-compatible anyway
  ([E S40] names Crashlytics). Quality comes from testing and Play's Android vitals [P §7.2].
- **What it changes:** the privacy statement; rules out opening PDFs from a web address inside the
  app, and in-app update checks.

### OD-08 Follow author restrictions — OPEN

- **Options:** (a) follow them; (b) ignore them; (c) follow them, with a setting to ignore.
- **Recommendation:** (a). It is expected of a published app, and MuPDF reports the restrictions
  (`hasPermission` [E S15]). Users can still see why an action is unavailable (D-12).
- **New from spike A1:** MuPDF reports the restrictions but **does not enforce them**. An
  annotation could be added and saved on a "no changes" file. So following them is **app work**:
  the app blocks each restricted action [SE §6]. MuPDF's "accessibility" flag also disagreed with
  qpdf's on the test file (MuPDF: not permitted; qpdf: allowed). Under (a), the open point is
  whether TalkBack may read a restricted file's text. Recommendation: allow it, because Level 1
  accessibility needs the page text and qpdf reads the flag as allowed (ESTIMATE; to be checked
  on more files).
- **What it changes:** F-04, F-31, every editing feature, F-74, D-12.

### OD-09 Flip cover screen — CLOSED

- **Decision:** no cover-screen feature in v1. The app must survive a cover screen (F-81); a
  dedicated layout is later (F-83).
- **Source:** lead work order, round 2, based on [P §8.2 rule 8].

### OD-10 Tablets — OPEN

- **Options:** (a) tablets use the Expanded layouts through the Large and Extra-large width
  classes [P §2.1], with no tablet-specific design, and are tested on one tablet-size window; (b)
  tablets get their own design.
- **Recommendation:** (a).
- **What it changes:** whether the design covers windows over 1,200 dp wide separately, and
  whether a tablet emulator is added.

### OD-11 Zoom when the window changes — CLOSED

- **Decision:** zoom is kept relative to the page width [P §8.2 rule 4].
- **Source:** lead work order, round 2 ("use builder-2's rules"). This replaces round 1's
  recommendation to keep the text size.

### OD-12 Keep the undo history after closing — OPEN

- **Options:** (a) no: the changes are kept, the history ends; (b) yes, the history survives
  closing and process death.
- **Recommendation:** (a) for MVP, and (b) considered for v1 if the journal makes it cheap
  ([technical-approach.md](technical-approach.md) §6).
- **What it changes:** F-45, F-72, Flow 6, Flow 11.

### OD-13 Languages — OPEN

- **Options:** (a) English only for MVP and v1, translations in v2 (F-90); (b) several languages
  in the MVP.
- **Recommendation:** (a), with every interface text ready to translate from the start. A free
  global app will want translations; open-source contributors often provide them (ESTIMATE).
- **What it changes:** F-90, the store listing, right-to-left design.

### OD-14 Where own bookmarks are kept — OPEN

- **Options:** (a) in the app only; (b) in the PDF's outline; (c) in the app, with "Save
  bookmarks into the file".
- **Recommendation:** (a) for v1, (c) later.
- **For 0.9.3: (a).** The operator's scope of 2026-12-22 for the first closed-test update keeps
  anything that changes a person's file out, so the PDF is never written (F-21, cycle vc4-reading).
  Whether (c) comes later stays open.
- **What it changes:** F-21, SH-01.

### OD-15 Screenshots of protected documents — OPEN

- **Options:** (a) never block; (b) block screenshots and the recent-apps preview for protected
  documents; (c) a setting.
- **Recommendation:** (a), but hide protected pages from the recent-apps preview.
- **What it changes:** security notes in 09.

### OD-16 What to say about drawn signatures — OPEN

- **Options:** (a) a note in Help only; (b) also a one-time notice when first signing (D-16); (c)
  nothing.
- **Recommendation:** (b). Honest, and shown only once.
- **What it changes:** F-51, D-16, S-09.

### OD-17 How the app finds files — CLOSED

- **Decision:** recent files and the system picker (MVP), plus user-granted folders (v2). Never
  "all files access".
- **Source:** Google Play's policy does not permit "all files access" for apps where the user
  picks individual files [P §4.5].

### OD-18 Publishing the source code (AGPL) — DECIDED

- **Decision:** (a). The GitHub repository is made public from the first public test release, and linked in Help (S-09). It must hold no secrets before then.
- **The repository moves to the organisation account `TwoRabbitsSoftware/foldmark`** (the operator, 2026-11-14,
  FACT): **later, but before the repository goes public**, so **the move happens before the first
  public test release**. **The source link is that address from the start**, `https://github.com/TwoRabbitsSoftware/foldmark`
  (cycle 44, from the reviewer's nit in rq-f210a6c71b57), everywhere it is named: About and Help
  (F-87, S-09), the licence screen, and the AGPL source offer. **Owners:** the lead does the move;
  WO-14 builds the link with that address, so nothing changes at the move.
- **Source:** the operator, 2026-11-12 (FACT: "Go with your recommendations"); the move, the
  operator, 2026-11-14.
- **Record of the choice** (kept for reference):
- **Why:** under the AGPL, everyone who gets the app must be offered its complete source
  [E S41][E S40]. The team's repository is private today.
- **Options:** (a) make the GitHub repository public from the first public test release, and
  link it in Help (S-09); (b) keep the repository private and publish a source archive with
  every release; (c) a public mirror updated at each release.
- **Recommendation:** (a). It is the simplest way to meet the duty, and it invites contributions
  (translations, bug reports). The repository must hold no secrets before it goes public.
- **What it changes:** F-87, S-09, the release process, and the repository's history and secret
  hygiene.

### OD-19 Licence wording — DECIDED

- **Decision:** **GNU AGPL 3.0 or later** (SPDX `AGPL-3.0-or-later`). About reads "GNU Affero General Public License 3.0 or later",
  as in the design (`S-09_compact_light_about`).
- **Source:** the operator, 2026-11-13 (FACT, passed on by the lead in the cycle-6 work order).
- **What it changes:** the `LICENSE` file (the AGPL 3.0 text), every source file's header
  (`SPDX-License-Identifier: AGPL-3.0-or-later`), the licence metadata, About (F-87, S-09) and
  the store listing. MuPDF keeps its own licence terms; the memo gives them as "AGPL-3.0" without
  the variant [E S36], and the whole app is distributed on AGPL 3.0 terms either way (ESTIMATE;
  part of the OD-20 review).
- **Record of the choice:** the options were (a) "AGPL-3.0-only" and (b) "AGPL-3.0-or-later".

### OD-20 Licence and legal review — OPEN

- **Why:** builder-1 found no authoritative text on whether Google Play's terms are compatible
  with the AGPL. Artifex publishes its own MuPDF apps on Play, which suggests it is workable but
  is not proof [E §4]. Every dependency (AndroidX, Jetpack Ink, fonts, and later Tesseract,
  OpenCV, Bouncy Castle) must also be checked against the AGPL.
- **Fonts to record** (spike A3 and the operator's UI design):
  - **Dancing Script** (typed signature, proven in A3) and **Open Sans** (plain text and
    fallback): SIL OFL 1.1 [SE §A3.2];
  - **Caveat** (signature style, OFL per the design package's licence file);
  - **Homemade Apple** (signature style, **Apache-2.0**, not OFL): check its compatibility with
    the AGPL before shipping it (P14);
  - **Inter** (UI font in the design, OFL per the design package).

  Keep each licence text with the app. The OFL allows embedding fonts in documents [SE §A3.2];
  the app only renames the embedded font's internal name (OPINION in A3: not a modified font
  release).
- **Options:** (a) proceed on the Artifex precedent and our own dependency review; (b) ask
  Artifex in writing; (c) get legal advice (costs money).
- **Recommendation:** (b), plus a written dependency list with licences before the first
  release. Spending money on legal advice is the operator's call.
- **What it changes:** release readiness; which later libraries are allowed.

### OD-21 Test hardware — DECIDED

- **Decision:** (a) and (b). Real hardware is used before the first public release. Until then,
  the hardware-only criteria stay **UNVERIFIED UNTIL HARDWARE**, each with its emulator subset.
- **Source:** the operator, 2026-11-12 (FACT: "Go with your recommendations").
- **New FACT (operator, 2026-11-12):** the operator owns an **Honor Magic V5**, a book-style
  foldable. A real book foldable is therefore available. The team will test on it **with the
  operator's help**, through USB debugging on the operator's computer and phone. Its screens and
  what to check on it are in [06-foldables.md](06-foldables.md), "The operator's phone".
- **Still not available:** a **stylus** and a **flip phone**. Stylus palm rejection, pressure
  and latency (F-84, NFR-08) and cover-screen survival on a flip phone (F-81) therefore stay
  unverified, with their emulator subsets.
- **What the Honor Magic V5 can verify,** with the operator's help: fold and unfold continuity
  on real hardware; book posture; split screen; real window sizes and density; open and save
  with real storage providers on the phone; and absolute speed and memory numbers. Those speed
  numbers are on a flagship phone, so a mid-range phone is still missing for NFR-01 to NFR-13
  (ESTIMATE that a flagship is faster). Any hardware still to buy (a stylus, a flip phone, a
  mid-range phone) costs money and stays the operator's decision.
- **Record of the choice** (kept for reference):
  - **Why:** some MVP criteria need real hardware: stylus palm rejection, pressure and latency
    (F-84, NFR-08); surviving a real flip cover screen (F-81); and absolute speed numbers (NFR-01
    to NFR-13). The emulators cannot show these: `pdf-flip` has no outer screen, and an
    emulator's speed says little about a phone [P §2.9][P §8.3]. Adobe Acrobat Reader, Google
    Drive, Gmail and chat apps also cannot be installed on the team's emulators (no Play Store,
    no sign-ups). builder-2 suggests Samsung Fold and Flip and the Pixel Fold first, Motorola
    second [P §1.3].
  - **Options:** (a) real hardware before the first public release (costs money); (b) release
    with those criteria unverified; (c) move palm-rejection and pressure quality to v1.
  - **Recommendation was:** (a) before the first public release, and (b) for development until
    then.
- **What it changes:** spike P6, F-84, F-81, F-83, NFR measurements, test item P13 (the Honor
  Magic V5 checks), and whether Acrobat and real providers can be checked before release.

### OD-22 Accessibility promise — OPEN

- **Options:** (a) Level 1 in the MVP, Level 2 (tagged PDFs) later [P §6.1]; (b) promise Level 2
  in v1.
- **Recommendation:** (a). No engine in the research offers Level 2 yet.
- **What it changes:** F-86, F-97, the store description.

### OD-23 Two-page spread defaults — OPEN

- **Options:** spreads (a) Automatic in Expanded width and book posture, or (b) Off by default;
  Cover page alone (c) On or (d) Off.
- **Recommendation:** (a) and (c), like a printed book, with both easy to change in SH-12.
  builder-2 asked this question [P §8.6].
- **What it changes:** F-19, the settings defaults.

### OD-24 Also publish outside Google Play — OPEN

- **Options:** (a) Google Play only; (b) also F-Droid, a store for open-source apps (ESTIMATE:
  suits an AGPL app with no closed libraries); (c) also a downloadable package on the source page.
- **Recommendation:** (a) for the first release, (b) considered once the app is stable.
- **What it changes:** the build and release process.

### OD-25 Certificate signatures — OPEN

- **Options:** (a) later (F-54), only if a later spike shows an affordable route; (b) never. The
  lead dropped the certificate test (M11) from the current engine spike, because the MVP
  signature is drawn or typed.
- **Recommendation:** (a). MuPDF's Java signing is unconfirmed, and the Bouncy Castle route means
  writing our own signed incremental save [E §5][E S15].
- **What it changes:** F-54, SH-08.

### OD-26 Engine capabilities still unproven — OPEN (for the spike, not the operator)

- **Spike A1 settled** annotations, forms, page operations, passwords, damaged files, 16 KB and
  size (0001). **Still covers:** A-06 (rendering quality on real-world files; A1 used plain
  generated files), A-14 (JavaScript off in MuPDF: M9, not tested), A-30 (flattening), the parts
  of A-33 (page labels) and A-08 (the look in other apps; the other signature styles, P14) that
  are not proven. P11 (the embedded font) is KEPT with a changed design (A3).
  It also covers features the memo does not cover: F-23, F-38, F-39, F-53, F-56, F-66 (images),
  F-69, F-77 (shrinking pictures), F-91, F-94 and F-97.
- **Options:** (a) the spike proves each one; the feature stays in its tier; (b) the spike fails
  on one; the feature moves to "later" or is dropped; (c) a failure on a must-have (M1, M2, M4)
  triggers the PDFium fallback (0001).
- **Recommendation:** review the tiers now that M1 to M8 are KEPT (no tier change is needed);
  run M9, M10, P3e and P14 before the MVP build.
- **What it changes:** feature tiers, NFR-25, possibly the engine.

### OD-27 Platform points not covered by the research — OPEN

- **Covers:** A-26 (encrypted drafts and backup exclusion), A-28 (drag and drop), A-29 (printing),
  A-36 (shortcut helper), and the Back-gesture part of A-24 (drawing at the screen edge).
- **Options:** (a) research or spike them now; (b) check them during the build of the feature
  that needs them; (c) drop the feature.
- **Recommendation:** (a) for A-26, because it is a privacy promise in the MVP, and for the
  Back-gesture part of A-24, because it affects MVP ink (review finding MIN-13). That one is
  spike P8 and must be settled **before the MVP design is final**. Option (b) for the rest (v1
  and v2 features).
- **What it changes:** F-41, F-72, F-74, F-85, F-88, 07, and the privacy notes in 09.

### OD-28 Text recognition (OCR) engine — OPEN (later)

- **Options:** (a) Tesseract (ESTIMATE: Apache-2.0), with language data bundled (larger app) or
  downloaded once (needs internet, conflicting with OD-07); (b) no OCR.
- **Recommendation:** decide when F-33 is planned. ML Kit is not an option (a closed Google library; our inference from [E S40]).
- **What it changes:** F-33, app size, OD-07.

---

### OD-29 Restore the old version from the save backup — DECIDED

- **Decision:** (b). D-17's "Discard the new version" is replaced by **Restore the old
  version**. It is offered when the file is untouched (once a read-back confirms the file intact
  as the old version, it deletes the kept new version), or when the backup of the original is
  intact (it puts the backup back, and deletes the new version only once the put-back is
  confirmed intact). Both follow INV-1 (technical-approach §5). It is unavailable, with a reason, only when neither holds. It asks first:
  "Restore the old version of *name*? Your newer changes will be deleted."
- **Source:** the lead, 2026-11-12, within the operator's standing latitude ("Go with your
  recommendations"). Applied in F-70, 04 D-17, Flow 9, technical-approach §5 and design-handoff.
- **Record of the choice** (kept for reference):

- **Why:** the save design spike B1 proved keeps a **backup of the original** in private storage
  until the save is confirmed [SP Test 3]. So even when an interrupted copy has already
  overwritten part of the file, the old version still exists. Today, D-17 offers "Discard the new
  version" only while the file is untouched (the lead's decision, applied in the spec and the
  design brief).
- **Options:**
  - (a) keep D-17 as it is;
  - (b) add "Restore the old version" to D-17 whenever the backup is intact. It writes the
    backup back with the same `"wt"` and patient read-back, after the changed-elsewhere check;
  - (c) like (b), and also finish an interrupted save automatically at the next start when the
    file is unchanged elsewhere, as the B1 spike did ("We finished it").
- **Recommendation:** (b). It gives back the user's old file in every case where a complete copy
  exists, and keeps the user in control. (c) removes a question, but writes to a file without
  asking, so it is the lead's and the operator's call.
- **What it changes:** D-17 and its texts, F-70, Flow 9, technical-approach §5, and the design
  brief.

### OD-30 Operator decisions from design round 2 — DECIDED

- **Decision:**
  - The two-page spread (F-19) and Document info (F-09) **stay in v1**. In the first release,
    wide windows show one page plus a side panel. This settles the "design better" proposal to
    move the spread into the MVP.
  - Saved signatures: app-private storage, **excluded from backups**, no extra lock (F-51).
  - **"Report a problem" is removed.** About links to the source-code repository instead
    (F-87).
  - The publisher is **TwoRabbitsSoftware**. Its name and a decorative illustration sit at the
    foot of About; the text carries the name (F-87, S-09).
  - The app name stayed a placeholder until the operator picked one; it is now **Foldmark**
    (OD-31, decided 2026-11-13).
  - AGPL "only" or "or later" was then still open; the operator decided "3.0 or later" on
    2026-11-13 (OD-19).
- **Source:** the operator, 2026-11-12, recorded in the designer's round-2 package
  ("Owner's decisions"), which the operator authored. The lead accepted these decisions and
  passed them to the spec on 2026-11-12 (work order of cycle 4, round 1).

### OD-31 App name — DECIDED

- **Decision:** the app is called **Foldmark**. The Google Play title is **"Foldmark: PDF reader &
  editor"** (29 characters; Play allows 30, ESTIMATE from general knowledge). The launcher label
  is "Foldmark". **The application ID is `com.tworabbitssoftware.foldmark`: DECIDED** (the
  operator confirmed it on 2026-11-14: "I like your name"). **It may not change after the first Play
  upload**, because Play identifies the app by it for ever.
- **Source:** the operator, 2026-11-13 (FACT, passed on by the lead in the build-plan work
  order); the application ID, proposed by the lead, confirmed by the operator on 2026-11-14 (FACT).
- **What it changes:** S-09 and About, the store listing, the repository name, string
  resources, and the application ID in the build.
- **Record of the choice:** before the decision the options were to pick a name at once or before
  the first public test release; the team's naming game produced a shortlist.

### OD-32 Who keeps the app on Google Play after release — DECIDED

- **Decision: together** ("We will do it together, you, the team, and me"): **the operator together
  with the lead and the agent team**, a mix of options (a) and (b).
  - **The team does the yearly upkeep**, with a small yearly budget of agent time: the move to
    target API 37 before August 2027 [P §5.3], answers to Play policy changes and reviews, the
    16 KB page requirement and other technical requirements, and the like (ESTIMATE: **a few days
    of work a year**).
  - **The operator holds the Google Play account and the signing key, and approves each
    release.** The team prepares a release; only the operator's approval publishes it.
- **Source:** the operator, 2026-11-14 (FACT, passed on by the lead).
- **Record of the choice** (kept for reference): the options were (a) this team keeps it, with a
  small yearly budget of agent time; (b) the operator keeps it alone; (c) someone else takes it
  over, with the repository and the signing key handed over. The decision was due before the
  release review (M8 in [../plan/mvp-build-plan.md](../plan/mvp-build-plan.md)).
- **What it changes:** Foldmark **can stay on Google Play after August 2027: the team's yearly
  upkeep includes the move to target API 37** (cycle 44, from the reviewer's nit in
  rq-f210a6c71b57); the operator keeps the signing key and the Play account; the team keeps a
  yearly upkeep budget (the plan's §12).

### OD-33 The store listing's message — DECIDED

- **Decision:** the Google Play listing **leads with five claims**: **lightweight; free; open source
  (AGPL); no ads, no tracking, no subscriptions; works on older phones (Android 10 and newer).**
- **Source:** the operator, 2026-11-20 (FACT, passed on by the lead): "We'll focus the play store
  posting on exactly that - lightweight, free, open source, no ads, tracking, subscriptions, works
  on older phones."
- **Each claim, checked against the spec** (cycle 56). Every claim is true as the spec stands; two
  need a limit in their wording:

  | Claim | Why it is true | Its wording limit |
  |---|---|---|
  | Lightweight | NFR-25: a download under 30 MB per device type (ESTIMATE); MuPDF adds about 5.5 MB to the download [SE §7]. NFR-22: about 90 MB of memory with a document open, measured on a 2 GB emulator | **No size in the listing until it is measured** on the release candidate: the whole app hasn't been built for release yet (A-16) |
  | Free | OD-02: free, with no payment features in any tier | none |
  | Open source (AGPL) | OD-18 and OD-19: AGPL 3.0 or later, with the source public at `https://github.com/TwoRabbitsSoftware/foldmark` from the first public test release; no closed libraries (OD-05) | The listing links that address |
  | No ads, no tracking, no subscriptions | OD-02 (no ads, no payment features); OD-07 (no internet permission: `check.ps1` fails a build whose manifest has `INTERNET` or `ACCESS_NETWORK_STATE`, for the debug and phoneTest builds; M8 checks the release candidate itself); OD-05 (no Google Play Services, Crashlytics or Firebase). So the data-safety form says no data is collected or shared | "No tracking" speaks for the app only, not for Google Play's own install statistics |
  | Works on older phones (Android 10 and newer) | OD-06: the minimum is Android 10 (API 29), 96.6% of Android devices by Statcounter's measure (web traffic, phones and tablets) (Statcounter, October 2026 data, page updated 2026-11-03, read 2026-12-01 via apilevels.com; re-checked for M8, rq-b123a705d105); tested on the team's Android 10 emulator `pdf-phone-api29` | **64-bit phones only:** only arm64-v8a and x86_64 are shipped (technical-approach, "Shipped ABIs"), so a phone that runs Android 10 in 32-bit mode can't install the app, and Google Play doesn't offer it there (ESTIMATE: some low-cost phones do). **Speed on a low-end phone is not measured** (NFR-05 names a mid-range phone). So the listing says "Android 10 and newer", never "any phone" or "fast on old phones" |

- **Other file types and scripts** (cycle 57, after WO-29): if the listing names other file types
  (F-98, "when possible"), it doesn't promise every language's letters. Their letters come from the
  phone's own fonts, so a script the phone has no font for shows as boxes, and older or low-cost
  phones may have fewer fonts (ESTIMATE). **JPEG XR is not named** (left out of F-98).
- **What must stay true for the claims to hold:** each of these needs the operator's yes **and** a
  change to the listing first:
  - a feature or library that needs the internet, or adds analytics, crash reporting, ads or a
    tracking library (it breaks "no tracking" and OD-07);
  - any purchase, paid tier, subscription or donation prompt inside the app (it breaks "free" and
    "no subscriptions");
  - a closed library, or a source repository that isn't public (it breaks "open source");
  - a higher minimum Android version (it breaks "Android 10 and newer");
  - a download that grows well past NFR-25, for example with a CJK font (it weakens "lightweight").
- **What it changes:** the listing text, written for M8 with OD-31's title; the data-safety form;
  **M8's release review checks each claim against the release candidate** (the plan's §3),
  **including the release candidate's own permissions** (cycle 56 round 2, the reviewer's NIT-3 in
  rq-1e2f4c799339): `check.ps1` checks the debug and phoneTest builds only, so M8 dumps the
  permissions of what Play serves (`aapt2 dump permissions` on the release APK, or `bundletool dump
  manifest` on the release bundle) and finds no `INTERNET` and no `ACCESS_NETWORK_STATE`.
- **Folding moves from the headline to a supporting line** (the operator, 2026-12-01, passed on by
  the lead in `tk-741aa36f9fa8`): the app has no feature made only for folding phones, and its bigger
  benefit is that it is small and runs on older phones. The opening line of the README, the listing and
  the site now leads with small (under 10 MB to download), no internet access and Android 10 and newer;
  foldables and tablets are one line lower down.

## Status of every round-1 assumption

| ID | Round-1 assumption | Status | What we know now | Open decision |
|---|---|---|---|---|
| A-01 | The app may be published on Google Play | CONFIRMED | Decided by the operator, 2026-11-12 | OD-01 |
| A-02 | Pricing undecided | CHANGED | Decided: free (operator, 2026-11-12) | OD-02 |
| A-03 | "Editor" = annotate, forms, sign, organise; text editing a stretch goal | CHANGED | The scope is widened to "as many features as possible". True editing of existing text is not feasible with a free engine [E §5], so it is replaced by Cover and retype (F-89), labelled honestly | OD-04 |
| A-04 | No accounts, no cloud service, offline | CONFIRMED | Unchanged by the operator. Closed SDKs are excluded by the AGPL anyway (Artifex names Play Services and Crashlytics [E S40]; the rest is our inference) | OD-07 |
| A-05 | Tablets not a target, must not break | CONFIRMED | Large and Extra-large width classes use the Expanded layouts [P §2.1] | OD-10 |
| A-06 | Engine renders all standard PDFs correctly | OPEN | No measurement; vendor claims only [E §8] | OD-26 |
| A-07 | Engine extracts text with positions in reading order | CHANGED | Text with positions and search are documented for MuPDF (structured text) [E S15], but reading-order quality is not proven (SPIKE P5). Round 3 changed this from CONFIRMED, so that CONFIRMED keeps meaning proven (review MIN-6) | OD-26 |
| A-08 | Standard annotations that other apps show, edits of others' annotations, fonts | CHANGED | Spike A1: highlight, underline, strike-out, ink, text note and free text are created through the Java API with appearances, saved incrementally and drawn by Poppler, and existing annotations survive (M2 KEPT) [SE §3]. Spike A3: free and typed text use our own appearance with an embedded subset font (P11 KEPT with a changed design) [SE §A3.6]. The look in other apps is UNKNOWN until a device test; the other signature styles are P14 | OD-26 |
| A-09 | AcroForm fill; no XFA | CONFIRMED | [E S15][E §5] | - |
| A-10 | Page operations keep links and outline | CHANGED | Spike A1: reorder, rotate, delete, insert, merge and split work, and links and bookmarks follow reorder and the deletion of other pages (M4 KEPT). Links and bookmarks that point at a deleted page are left dangling, so the app cleans them up (F-62) [SE §5] | - |
| A-11 | Incremental save | CONFIRMED | Spike A1: incremental save keeps the original bytes at the start of the file; it is refused after a repair, so a repaired file gets a full rewrite and is saved as a copy (F-05) [SE §3][SE §6] | - |
| A-12 | Opens RC4, AES-128, AES-256 files and keeps protection | CHANGED | Spike A1: an AES-256 (revision 6) file opens with the right password, refuses the wrong one, and keeps its encryption when edited and saved (M5 KEPT). RC4 and AES-128 were not tested [SE §6] | - |
| A-13 | Repairs damaged files in memory | CONFIRMED | Spike A1: the broken-index and truncated files opened with no crash; a re-saved repaired truncated file lost its fonts, so repaired files are saved only as a copy (M6 KEPT) [SE §6] | - |
| A-14 | No PDF JavaScript, or it can be switched off | OPEN | The PDFium Android build has scripting off [E S35]; for MuPDF the memo does not say (SPIKE M9) | OD-26 |
| A-15 | The licence allows a private or published app without fees or publishing our code | CHANGED | MuPDF is AGPL: the whole app is AGPL and its source must be offered [E S40][E S41]; accepted by the operator (2026-11-12) | OD-18, OD-19, OD-20 |
| A-16 | App download under about 30 MB | CHANGED | MuPDF's share is measured, in a test APK: about 10.9 MB per ABI installed and about 5.5 MB to the download; only arm64-v8a and x86_64 are shipped; the lead accepts it [SE §7]. The whole app has not been built, so the total is still an ESTIMATE | OD-26 |
| A-17 | Tiles at any scale, smooth zoom to 800%, memory fine on large files | CHANGED | Spike B1: tiles with a 4-screen picture-cache budget held with a 330 MB file on a 2 GB emulator; MuPDF's own native cache needs a separate budget, starting near 100 MB (NFR-29) [SP Test 2]. Real-phone speed is unverified until hardware | OD-21 |
| A-18 | Minimum Android 8.0 (API 26) | CHANGED | API 29 (Android 10) is decided (OD-06, operator 2026-11-12): 93.9% of devices and low-latency ink [P §5.2] | OD-06 |
| A-19 | WindowManager reports posture, fold position, separation | CONFIRMED | `FoldingFeature` reports state, orientation, separation and bounds, but not the angle; half-open always counts as separating; posture changes are not configuration changes [P §2.2] | - |
| A-20 | Compact / medium / expanded at 600 and 840 dp; smallest split window | CHANGED | Medium is 600 to 839 dp; Large (1200 dp) and Extra-large (1600 dp) were added; height classes exist; the default minimum window is 220 dp [P §2.1][P §2.5] | - |
| A-21 | Cover screens may or may not run apps | CONFIRMED | Makers gate it [P §2.6], and **no team emulator has a cover screen** [P §2.9] | OD-09, OD-21 |
| A-22 | The system pickers give lasting access; no "all files access" needed | CONFIRMED | With limits: grants must be taken; the folder picker cannot choose the storage root, Download or SD roots (Android 11+); "Save as" never overwrites; Play forbids "all files access" here [P §4] | OD-17 |
| A-23 | Everything kept across fold and process death | CHANGED | Spike B1 proved the page, the position inside it, the zoom and the open document across 20 folds, 10 rotations and 10 resizes (82 of 82 checks; the Activity recreated 41 times without harm) and a process kill, on the `pdf-fold` emulator [SP Test 1]. Not proven: the tool, the selection and typed text (the spike viewer had none), finger gestures, book posture, real split screen (a free-form resize stood in) and real hardware (P4, P13) | OD-21 |
| A-24 | Stylus vs finger, pressure, system palm rejection, low latency; the Back gesture owns the edges | CHANGED | Android flags palm touches as cancelled and the app must remove the stroke (API 33+; single-pointer only on 32 and lower); front-buffer drawing needs API 29+; Jetpack Ink is stable [P §6.3]. The Back-gesture part is not covered; it is now spike P8, before the MVP design is final | OD-27 |
| A-25 | TalkBack can be given page text, links, fields | CHANGED | Our drawn pages are invisible until we add semantics; Level 1 in the MVP, Level 2 later [P §6.1] | OD-22 |
| A-26 | Drafts encrypted with Keystore; excluded from backups | OPEN | Not covered by the research | OD-27 |
| A-27 | Reference devices match the three emulators | CHANGED | Emulator details are measured [P §2.9]; `pdf-flip` has no outer screen; real Samsung, Pixel and Motorola devices are needed [P §1.3][P §8.3]. The operator's Honor Magic V5 is now available (OD-21); a stylus, a flip phone and a mid-range phone are not | OD-21 |
| A-28 | Drag and drop between apps works | OPEN | Not covered (Acrobat supports drag-in [P §3]) | OD-27 |
| A-29 | Printing through Android's print service | OPEN | Not covered | OD-27 |
| A-30 | The engine can flatten | OPEN | Not covered for MuPDF | OD-26 |
| A-31 | The engine renders pages to image files | CONFIRMED | Rendering is the engine's basic job; image encoding is a standard Android API (ESTIMATE) | - |
| A-32 | The engine reports restrictions | CONFIRMED | MuPDF `hasPermission` [E S15] | OD-08 |
| A-33 | The engine reads the outline, links and page labels | CHANGED | Outline and links are confirmed [E S15]; page labels are not in the memo | OD-26 |
| A-34 | A drawn signature is enough for the MVP; certificate signing later | CONFIRMED | Lead work order, round 2: "drawn signature first, certificate signing later or never". MuPDF's Java signing is unconfirmed [E S15] | OD-25 |
| A-35 | Files from other apps may have temporary, read-only access | CONFIRMED | Spike B1: the temporary grant goes away when the app is swiped away (not on kill -9), and copy on arrival works [SP Test 4] | - |
| A-36 | Android's shortcut helper can list our shortcuts | OPEN | Not covered | OD-27 |

## What changed since round 1

- The operator decided distribution, price and licence (OD-01, OD-02, OD-05).
- The engine is MuPDF, provisional (0001).
- The scope grew from 72 to 88 features in four tiers; the MVP shrank from 38 to 29.
- Foldable rules now follow builder-2's memo: window width first, no 840 dp cliff, zoom relative
  to width, tabletop later, cover screen survive-only.
- Files from other apps are copied on arrival; Save follows the safe-save steps.
- Accessibility promises Level 1 in the MVP.
- New decisions: OD-18 to OD-28. Closed: OD-09, OD-11, OD-17.

## What changed in round 3 (review rq-8c68f7f067e5)

- Safe save: the guarantee is stated honestly, and "The last save did not finish" (D-17) is new
  (MAJ-1).
- Window classes: corrected examples, and a compact-height rule for every surface (MAJ-2).
- Pass checks use runnable tools (qpdf, Poppler; Chrome if present) (MAJ-3).
- OD-21 rewritten: hardware-only criteria are "unverified until hardware" (MAJ-4).
- Working copies are made in the background where the file is seekable, and "Low storage" is a
  new state (MAJ-5).
- One Back rule, plus a separate jump-back control (MAJ-6).
- The typed signature is in the MVP (MAJ-7). Five v1 features were added (MIN-14).
- A-07 changed from CONFIRMED to CHANGED (MIN-6).

## What changed in cycle 2, round 1

- The operator decided OD-03, OD-04, OD-06, OD-07, OD-18 and OD-21 (2026-11-12).
- OD-21 records the operator's Honor Magic V5 as the available book foldable; a stylus and a flip
  phone are still not available.

## What changed in cycle 3, round 1

- Spikes A1, A2 and B1 are brought in. The engine is decided (OD-05).
- Assumptions A-08, A-10, A-11, A-12, A-13, A-16, A-17, A-23 and A-35 are updated with the
  measured results.
- OD-08 has the new fact that the app must enforce restrictions. OD-26 is narrowed. OD-29 is new.

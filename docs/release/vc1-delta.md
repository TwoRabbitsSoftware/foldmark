<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
# vc1: what changed since the M8 release candidate

**What this is:** a map for the vc1 release review. It sorts the changes between the M8 review and the vc1 candidate by feature and by risk, so the review can go straight to what matters.
- **From:** main `aee978e6` (close `m8-release-0-9-0`; candidate `foldmark-0.9.0-1-c01c5c67.aab`, review rq-b123a705d105).
- **To:** main `04c3f0e8` (batch 2h merged, rq-044adaf3873c GO, APK 64) plus **the release trial** `trial/vc1-release`, which the vc1 AAB is built from: main `04c3f0e8`, then, in this order, builder-3's `3a60cbfa` (four store pictures), this map's branch (docs only) and builder-2's `fb042062` (test code only). Main `ae17350e` before it: batch 2g merged, rq-9bfe833888e2 GO, APK 63; `385cf733` before that: batch 2f merged, rq-021aa9a83d93 GO, APK 62; `26b03320` before that: batch 2e part 3 merged, rq-f17b6696bfd1 GO, APK 61; `a1071530` before that: batch 2e part 2b merged, rq-c4cd3c1becf4 GO, APK 60; part 2a before it, `cbc30770`, APK 59; part 1, `f7d28f47`, rq-dffd16c583a0 GO; batch 2d, `6df9ebc6`, rq-faebe3dd1489 GO). The map was first written to the batch 2c trial `b40a0f03` (rq-9b3ef20f743d); 2c's real merges are now `d4ab25c4`, `04cb06e3` and `7a1ba189`, and the trial's hashes below are replaced with them.
- **Size** (`aee978e6..04c3f0e8`, recounted for the AAB): 371 commits, 234 of them not merges, 104 merges on the first-parent line; 255 files, +19,181 −1,072. The release trial adds builder-3's four pictures, this map's docs and one test file. (Counted to `f7d28f47` before: 312 commits, 196 not merges, 89 merges; 222 files, +15,626 −803.)
- **Part 2b's size** (its final heads over main `cbc30770`, all four merged together in a throwaway trial: clean): the code heads (forms `4596c536`, K13 `24a69a2a`, K14 `7265423b`) add 13 commits not merges and 3 merges, 28 files, +1,614 −236; with this docs branch, 33 files, +1,694 −265.
- **Batches 2f and 2g together** (`git diff 26b03320 ae17350e`): 7 commits not merges and 4 merges, 20 files, +1,071 −96. **Batch 2h** (`git diff ae17350e 04c3f0e8`): 4 commits not merges and 2 merges, 18 files, +584 −29.
- **Written:** 2026-12-09 for tk-69391345fcd9; brought up to batch 2d, with batch 2e (coming) and the screenshot retakes, on 2026-12-10 for tk-da42f828a7d0; batch 2e part 1 merged and part 2 so far, on 2026-12-10 for tk-ab2a72afd304; part 2 split into 2a (merged, main `cbc30770`) and 2b (to follow), with K3's docs, on 2026-12-10 for tk-df74e7a16e9c and the lead's note after it; part 2b's final heads, on 2026-12-10 for tk-f573d6293a48 and tk-f9cd2b46fdcd (K13 `24a69a2a`); part 2b merged and the review's NIT-3, on 2026-12-11 for tk-7af42f8e7ebe; batch 2e part 3, on 2026-12-11 for tk-1ffc68a614d5; part 3 merged and batch 2f, on 2026-12-11 for tk-119167d04003; batches 2f and 2g merged and 2h under way, on 2026-12-12 for tk-774f50a93964; **the final pass for the AAB** (batch 2h merged, every known issue merged, the release trial), on 2026-12-12 for tk-eaef9dcc8009. It is a map, not a review: the risks below are where to look, not findings.

**The risk classes:**
- **persistence:** what is written to the person's files or to Foldmark's own storage;
- **security/privacy:** what could leave the phone, what another app can reach, what a build reveals;
- **permissions/manifest;**
- **release build:** R8, the bundle guard, native libraries, build types;
- **UI only;**
- **tests only.**

## In short

- **The manifest is unchanged.** No `AndroidManifest.xml` under `app/src/main` (or any module's `src/main`) changed in the range. No new permission was added.
- **Two features add new writes:**
  - **Save a copy** writes the person's own copy into Downloads through the media store (no permission, Android 10+), and moves Recent files' entry to it;
  - **Night/Dim and Keep screen on** add stored settings.
- **The release build changed in six places,** listed below. The biggest are:
  - a new native library, `libfoldmark_purge.so`, now checked for 16 KB alignment and stripping;
  - two new things the bundle guard refuses: `FOLDMARK-RECOMPOSE`, and the words "Refresh request";
  - `-assumenosideeffects` for the recomposition counter;
  - build-type rules that make the tested phoneTest build debuggable only with a property.
- **Batch 2d** (merged in `6df9ebc6`) **changes no release file:** no manifest, no permission, no native library, no new refused tag (the 2d review rq-faebe3dd1489 confirmed it; `git diff cc1ea3cb 6df9ebc6` of the release files shows only 2c's R1 and R3). Its app changes are K1 (the form bar above a three-button bar), K7 (a dark start-up screen on Android 13+) and the operator's two menu changes; see "The changes by feature", 15 to 17.
- **The known issues** (`orders/known-issues-vc1.md`): **K1 to K28 are all merged; no known issue is open.** K1 to K16 in main `26b03320` (several as test fixes only; K15 and K16 in batch 2e part 3), K17 to K20 in batch 2f (`385cf733`, APK 62), K21 to K25 in batch 2g (`ae17350e`, APK 63), K26 to K28 in batch 2h (`04c3f0e8`, APK 64). APK 64's known limits are after-1.0 items only.
  - **K27 was in main `ae17350e` and APK 63 only.** After an entry in a field with boxes on two pages, Foldmark's own picture of the other page stayed old until the file was opened again, and a tap on that old picture went the wrong way. The saved file was right.
  - **K20 was in main `26b03320` and APK 61 only:** a list scrolled to its picks could lose choices (5 of 12 after 24 picks), and **a file saved by APK 61 with choices missing can't be repaired by the app** (the person needs the original).
- **Batches 2f, 2g and 2h change no release-build file:** no manifest, no permission, no native library, no refused tag, no build script (below, after the release-build list). They change release code: how forms are saved and drawn, the forms bar, the viewer's place (K17) and, in 2h, one line of Foldmark's own edit journal (persistence, batch 2h below).
- **Of the six M8 checks,** four must be re-run on the vc1 bundle as they were (permissions, size, the listing's claims, the Android 10 smoke). The other two need a fresh look at new things (R8, and the "unverified at release" list).

## The release-build list (every change)

| # | Where | What changed | Merge | Why it matters for the release |
|---|---|---|---|---|
| R1 | `app/proguard-release-rules.pro` | `-assumenosideeffects class …feature.viewer.RecompositionProbe { public void hit(java.lang.String); }`: R8 removes every call of the viewer's recomposition counter, and with them the class | `04cb06e3` (2c, `test/recompose-guard/builder-2`) | If R8 kept a call, the counter (debug and phoneTest only) would be in the store build. The bundle guard checks its tag (R3) |
| R2 | `scripts/release/build-release-bundle.ps1` (and its cases, `release-bundle-cases.ps1`): **native libraries** | Every `.so` must also be **stripped** (no `.debug_info`) | `49b54a2e` (engine purge, tk-ae236818f2aa) | An unstripped library carries the build computer's paths. The new `libfoldmark_purge.so` shipped that way once |
| R3 | the same script: **refused tags** | `FOLDMARK-HANDLE`, `FOLDMARK-LAYOUT` and `FOLDMARK-ANNOTATE` (M8), plus **`FOLDMARK-FORMS`** (the M8 fix round `87398b57`) and **`FOLDMARK-RECOMPOSE`** (`04cb06e3`, 2c) | `87398b57`, `04cb06e3` | A diagnostic log line in the store build |
| R4 | the same script: **"Refresh request"** | The words are refused in any dex file **and** in any resource table (`resources.pb`/`.arsc`) of the bundle | `7cb83666` (NFR-14), `3e6856c8` (resource tables) | The on-screen line (NFR-14, `app/src/diagnostic`; from batch 2e part 2a shown only when an instrumented test asks) must never be in the store build |
| R5 | `app/build.gradle.kts` | **(a)** `ndkVersion = "29.0.14206865"`, so the app strips the native libraries. **(b)** Source sets: `debug` and `phoneTest` compile `src/diagnostic` (the "Refresh request" line), and the release build compiles the empty `src/release` one. **(c)** `testedPhoneTest` (`-PfoldmarkTestedBuildType=phoneTest`): only then is phoneTest debuggable, resources unshrunk, `proguard-test-rules.pro` applied, and `src/debug` (test helpers and their manifest) and three test dependencies added. Without the property, the testers' phoneTest and the release build carry none of it | `49b54a2e`, `7cb83666`, `cd891e22`, `3b07fc4c`, `0dcc53ee` | (a) unstripped libraries; (b) the line in the store build; (c) a debuggable or test-helper build reaching a tester. **The release build type itself is unchanged** |
| R6 | `engine/mupdf/build.gradle.kts` and `engine/mupdf/src/main/jni/*` | **New native code:** `libfoldmark_purge.so` (ndk-build, `Android.mk`, `foldmark_purge.c`, 16 lines), for `arm64-v8a` and `x86_64` only. It calls `mallopt(M_PURGE)` after MuPDF's store is emptied (`NativeHeapPurge.kt`) | `49b54a2e` (tk-ae236818f2aa) | A new library in the bundle: 64-bit only, 16 KB alignment (R2's check), stripped (R2), and the size |
| R7 | `gradle/verification-metadata.xml` | Ten BOM metadata entries, so dependency verification passes on a **clean** Gradle home | `f422d03d` (tk-6b11119bb8ed) | A release built on a clean machine. No dependency version changed |
| R8 | `scripts/quality/check.ps1` | It now refuses `WAKE_LOCK` in the manifest (F-99). It checks that the debug and phoneTest APKs' native libraries are stripped. Its release step covers R3 and R4. It also reads the app's own C and make files for the SPDX line | `7f85033a`, `49b54a2e`, `7cb83666` | The local gate that runs the release checks with a throwaway key |
| — | `AndroidManifest.xml` (main) | **No change** | — | M8's permission result should still hold. Re-dump it on the vc1 bundle (a library can add a permission) |

- **`app/proguard-test-rules.pro`** changed a lot (keep rules for AndroidX, Compose, our classes and the helpers), but it applies **only** with `-PfoldmarkTestedBuildType=phoneTest` (R5c), never to release. Merges: `3b07fc4c`, `cd891e22`, `bbccafeb`, `a0cad306`.
- **`versionName`/`versionCode`:** still `0.9.0` / the `-VersionCode` property (default 1). No change.
- **Batches 2f, 2g and 2h touch none of the files above.** `git diff 26b03320 04c3f0e8` of `proguard-*.pro`, `*.gradle.kts`, `AndroidManifest.xml`, `scripts/release/*`, `gradle/*`, `scripts/quality/check.ps1`, `jni`, `*.mk` and `*.so`: **nothing**. No refused tag (`FOLDMARK-…`, "Refresh request") is added or removed. **One kept log line** is new in the range, 2f's `FailureLog.warn` ("a list's rows could not be drawn as its page was loaded"), which names nothing from the document; 2g and 2h add none. The rest of the release trial is four pictures, docs and one test file.

## What M8 checked that this delta could have broken

| M8 check (rq-b123a705d105) | What in the delta touches it | What to re-check |
|---|---|---|
| **1. Release readiness:** manifests and permissions, package type, targetSdk 36 / minSdk 29, R8 and the mapping, docs drift | R1 (a new `-assumenosideeffects`), R5 (build types and source sets), R6 (a new native library), R7; the docs drift fixed in this branch | That R8 removed `RecompositionProbe` and every `FOLDMARK-*` call (the bundle guard does it); that the mapping still reads back the failure log's class names; minSdk/targetSdk unchanged in `app/build.gradle.kts` (they are) |
| **2. The candidate's own permissions** (no `INTERNET`, no `ACCESS_NETWORK_STATE`) | No manifest changed. **New behaviour that could tempt one:** Save a copy writes to Downloads through `MediaStore.Downloads` (no permission for the app's own items on Android 10+); Keep screen on uses the window's flag (no `WAKE_LOCK`; `check.ps1` refuses it) | `bundletool dump manifest` on the vc1 bundle: still only the app's `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, and no storage permission despite the Downloads writer |
| **3. The listing's claims (OD-33)** | New tester-visible features: Night/Dim, Save a copy (Downloads, any file type), Keep screen on. "Under 10 MB" may move (R6, new code) | The listing (fixed in this branch for Save a copy; Night/Dim was already there) against the vc1 bundle; `data-safety.md` still true (nothing collected or shared) |
| **4. The download size** (8.9 MB on a 64-bit phone) | R6 adds a small native library; about 14,500 lines of Kotlin and resources | `bundletool get-size total` on the vc1 bundle; "under 10 MB" stays only if it holds |
| **5. Android 10: share and smoke** | **Save a copy on Android 10:** the media store's `IS_PENDING` and `RELATIVE_PATH` paths are API 29's. **NFR-14 on Android 10–14:** the window's `preferredRefreshRate`. Opening a file from another app (the Opening screen, `ArrivingOpens.kt`) | The smoke on `pdf-phone-api29` from the vc1 bundle: open, read, and **one Save a copy to Downloads**. The share figure needs no new source |
| **6. The "unverified at release" list (§9)** | New rows needed for vc1's new parts: NFR-14 on real phones (the probe and the operator's Honor); Save a copy into a real provider's Downloads; Night on real panels; the engine purge on low-RAM phones (the A04's line) | Which of these are covered by the cloud lab days 6–7 and the operator's sessions, and which stay unverified for the closed test |
| **6, a new row: the form bar under the three-button navigation bar** (cloud lab day 8, a realme phone; added 2026-12-09) | A real fault, found and being fixed for vc1 (builder-3, `tk-120f394a87b6`): with three-button navigation the form bar lay under the system bar. **It shows a gap in the emulator runs:** the team's AVDs use gesture navigation (`docs/testing/emulators.md`), where the bottom inset is thin, so faults at the bottom edge don't show on them | Check that the fix is in the vc1 candidate. Count "bottom-edge controls under a three-button bar" as covered only by real phones and by tests that switch the navigation mode (`SystemBarsEnvironment`), not by the plain emulator runs |
| **3 and 6, a new row: the operator's two changes for vc1** (builder-1, `tk-8a7819d824f3`; added 2026-12-09) | Annotate moves from the top bar into the ⋮ menu, and the page colours row loses its visible "what is chosen" line. **No store or site text names an Annotate button on the bar** (`listing.md`, `closed-test.md`, `privacy-policy.md`, `app-setup.md`, `data-safety.md` and `docs/site/*`, checked on `docs/vc1-texts-r2/architect`), and none names the page colours line, so no claim changes. **The store screenshots do:** `screenshots/phone/01-reading.png` shows the top bar of an earlier build | Retake `01-reading.png` (and any shot that shows the top bar) from the vc1 build once `tk-8a7819d824f3` merges. The listing's shot list ("Reading: … the page pill and the top bar showing") stays true |
| **Batch 2d, against all six** | No manifest, permission, native library, refused tag or build-file change (above). **K7 adds a resource** (`res/values-v33/themes.xml`, `Theme.Foldmark.SplashDark`) that the release build's resource shrinker must keep: it is reached only from code (`R.style.Theme_Foldmark_SplashDark` in `SplashTheme.kt`), which keeps it | The list above is unchanged. Add to check 5's smoke, on an Android 13+ phone or AVD from the bundle: Night on, then a cold start from Home shows a dark start-up screen. Android 10–12 are unchanged by K7 |
| **Known item: `FOLDMARK-FORMS`** | Added to the guard in the M8 fix round (`87398b57`) | Closed. R3 holds it |
| **Known item: AGPL source offer** | No change in the delta | Still as the listing's "Before you paste it" says: the source link must work before testers get the app, and the vc1 commit is tagged |

## The changes by feature

**Format of each entry:** what it is; the main files; the merges; the risk.

1. **Night and Dim pages (F-20, in vc1).**
   - **What:** a "Page colours" setting (Normal, Dim, Night) and a per-tile colour filter. The overlays keep their own colours. The Opening screen and pages not drawn yet follow it.
   - **Files:** `core/model/PageColors.kt`, `feature/viewer/PageColorsDraw.kt`, `ViewerScreen.kt`, `InkOverlay.kt`, `SearchMarksOverlay.kt`, `SelectionOverlay.kt`, `FormsLayer.kt`, `SettingsData.kt`, `SettingsModel.kt`, `SettingsScreen.kt`, `OpeningScreen.kt`.
   - **Merges:** `36eef4ec` (rq-6aa8a8915eff), `55090869`, `cf8237b6`; specs `a4a18a60`; store `f0ae680d`, `f35e293e`.
   - **Risk:** **persistence** (a new stored setting); **UI**. The file is never changed.
2. **Save a copy (F-71, the keep line, round 2) and D-03 after a cut save.**
   - **What:** the Document menu's Save a copy row for every document; the keep line for files from another app; a sheet that saves to Downloads (media store) or a picked place; the copy becomes the open document and Recent files' entry (`arrival` cleared); other file types copied byte for byte. **Also:** a check that the picked target isn't the open file itself (`SameFile.kt`), and no D-03 question about changes a cut save already put in the file.
   - **Files:** `data/files/DownloadsStore.kt` (new), `FileRegistry.kt`, `DocumentOpener.kt`, `TargetIo.kt`, `SameFile.kt` (new); `data/save/DocumentSaver.kt`, `TargetOps.kt`; `data/store/SourceLabels.kt`; `core/session/FileEditLedger.kt`, `DocumentSession.kt`; `feature/recovery/SaveCopy.kt`, `SaveCopySheet.kt`, `RecoveryController.kt`, `RecoveryDialogs.kt`; `FoldmarkApp.kt`, `HomeData.kt`, `HomeHost.kt`, `DocumentMenuRows.kt`, `MainActivity.kt` (the picker takes the copy's MIME type).
   - **Merges:** `a6df8cd6`, `ffcce122` (rq-1b9d2c875e78), `ecf6c507` (rq-0c7b17b81aaa), `cf8237b6`; the spec (`spec/keep-a-copy/architect` `94e61f75`) came in with the build branch; specs `225426cf`, `b2576880`.
   - **Risk:** **persistence** (new files written outside private storage, the registry and the ledger moved to the copy, the D-03 rule); **security/privacy** (a write to shared Downloads, only the person's own copy; no new permission); **permissions/manifest** (none added; to confirm on the bundle).
3. **Smooth scrolling (NFR-14, the refresh-rate controller).**
   - **What:** while anything moves, the window asks for the screen's top rate through `preferredRefreshRate`, from one place (touch, keys, `ACTION_SCROLL`, accessibility scrolls, reported scrolls, jumps from sheets); nothing at rest; the "Refresh request" line (in the testers' APK until batch 2e part 2a; from then, only when an instrumented test asks, `tk-a845cd9dfafa`); a Help item.
   - **Files:** `RefreshRate.kt`, `app/src/diagnostic/…/RefreshRequestLine.kt`, `app/src/release/…/RefreshRequestLine.kt`, `ui/design/RefreshInput.kt`, `MainActivity.kt`, `NavigationControls.kt`, `SearchUi.kt`, `HelpModel.kt`, `strings_help.xml`.
   - **Merges:** `7cb83666` (rq-cf67d3bdcfa5), `3e6856c8` (rq-74a7abfd3e82), `91c6c705`; specs `1c3b8129`, `0d342f75`.
   - **Risk:** **release build** (R4, R5b); **UI**; battery (a request left on: the test "the Checking line over a still page").
4. **Menus and the selection menu.**
   - **What:** tall menus capped and scrolling; the selection menu cut and scrolling on a short screen; the search count whole at 200 %; at least one whole row.
   - **Files:** `feature/viewer/MenuHeight.kt`, `DocumentMenu.kt`, `AnnotateUi.kt`; `feature/search/SelectionMenu.kt`, `SelectionMenuPlacement.kt`, `SearchUi.kt`.
   - **Merges:** `fa3ecc95`, `946d70ea`, `b42f4e70` (rq-acc3094f0bc9); specs `f1cb24d5`, `a1a84e05`, `b2576880`.
   - **Risk:** **UI only.**
5. **Search and jumps.**
   - **What:** nothing of the viewer under a search panel, and the page text hidden from screen readers there; a jump asked during a window change waits, then runs; a cut restore no longer claims the place is back.
   - **Files:** `ViewerScreen.kt`, `ViewerState.kt`, `MainActivity.kt`.
   - **Merges:** `0452ab7f`, `20faf158`, `8c4e5bdb`, `645dc046`, `d4ab25c4` (2c); specs `16ad017a`, `134704d7`.
   - **Risk:** **UI only** (accessibility).
6. **Opening a file, and the password screen (D-01).**
   - **What:**
     - the Opening screen shows the file name below the title bar;
     - a file from another app no longer flashes Home (`ArrivingOpens.kt`);
     - D-01 works at 200 % text with the keyboard, the top bar's name row from 130 %, and in landscape (2c);
     - TalkBack reads the top bar's name after Back.
   - **Files:** `ArrivingOpens.kt` (new), `FoldmarkApp.kt`, `MainActivity.kt`, `OpeningScreen.kt`, `OpeningDialogs.kt`, `NavigationControls.kt`.
   - **Merges:** `cc1ea3cb` (rq-c99ccd98b913), `4975092b`, `d727a796`, `7a1ba189` (2c).
   - **Risk:** **UI only.** The intent rules are unchanged: still `content://` only, and the debug extra only in a debuggable build (R5c).
7. **Frame time.**
   - **What:** the side handle reads the place only in layout, so scrolling no longer recomposes the viewer; a guard test with `RecompositionProbe`.
   - **Files:** `NavigationControls.kt`, `ViewerScreen.kt`, `feature/viewer/RecompositionProbe.kt` (new).
   - **Merges:** `f8ba8dd1`, `04cb06e3` (2c).
   - **Risk:** **release build** (R1, R3); **UI**.
8. **Change or remove a mark from reading mode (F-43).**
   - **What:** a tap on a mark in reading mode selects it, with SH-06.
   - **Files:** `engine/mupdf/IEngineService.aidl`, `EngineService.kt`, `MuPdfEngine.kt`, `AnnotationMapping.kt`, `engine/api/PdfEngine.kt`, `core/model/Annotations.kt`, `Selection.kt`, `core/session/DocumentSession.kt`, `feature/annotate/*`, `MainActivity.kt`.
   - **Merges:** `db44dfd1`, `c7a4eb5a`; spec `bae9a0a7`.
   - **Risk:** **persistence** (annotation edits written to the file; the engine's IPC interface changed).
9. **Keep the screen on while reading (F-99).**
   - **What:** a setting, off by default. The window's keep-screen-on flag is set only while the viewer is shown, cleared and set by lifecycle events.
   - **Files:** `MainActivity.kt`, `SettingsData.kt`, `RecentStore.kt`, `SettingsModel.kt`, `SettingsScreen.kt`, `check.ps1`.
   - **Merges:** `7f85033a`, `11eeb6a3`; spec `6f131666`.
   - **Risk:** **permissions/manifest** (no `WAKE_LOCK`, enforced, R8); **persistence** (a setting).
10. **Engine memory.**
    - **What:** MuPDF's native cache budget is checked after tiles. After the store is emptied on UI hidden, the engine gives freed memory back (`libfoldmark_purge.so`).
    - **Files:** `engine/mupdf/NativeCacheBudget.kt`, `NativeHeapPurge.kt`, `EngineService.kt`, `jni/*`.
    - **Merges:** `b66d67e9`, `49b54a2e`, `af041faa`.
    - **Risk:** **release build** (R2, R5a, R6).
11. **Free panning and two-finger gestures.**
    - **What:** a zoomed page follows the finger in any direction; pinch re-baselines on a finger change.
    - **Files:** `FreePan.kt`, `ViewerScreen.kt`.
    - **Merges:** `6a91618d`, `a6626150`, `4c3546c1`, `4759af35`; specs `974f2e0f`, `14d6502d`.
    - **Risk:** **UI only.**
12. **Narrow and short phones, system bars.**
    - **What:** fixes for 360 dp phones, and the status and navigation bars.
    - **Files:** `HomeScreen.kt`, `RecoveryDialogs.kt`, `ShareSheet.kt`, `OpeningDialogs.kt`, `AnnotateUi.kt`, `Links.kt`, `NavigationControls.kt`, `ui/design/SystemBars.kt`, `themes.xml` (a pinned title weight).
    - **Merges:** `6820b188`, `6d1bac43`, `79798646`, `97e79cbe`, `24ef9f4f`, `2cb8c065`.
    - **Risk:** **UI only.**
13. **The tested phoneTest build, and the cloud-lab test fixes.**
    - **What:** instrumented tests run on the shrunk phoneTest build, plus fixes from Firebase days 2–7 and the real-device scripts.
    - **Merges:** `3b07fc4c`, `0dcc53ee`, `cd891e22`, `bbccafeb`, `8eb627c0`, `10f70866`, `a92e0a45`, `11d8b71a`, `20bf9a2b`, `6a96e42b`, `dee2f43f`, `4b08b4ca`, `ab5aba9d`, `fa990553`, `4adc2812`, `da55aeff`, `a0cad306`, `e8dbf718`.
    - **Risk:** **tests only**, except R5c (the build-type rules: release build) and `MainActivity.kt`'s debuggable rule (comment only).
14. **Docs and spec only.**
    - **What:** the M8 docs rounds, the opening line, F-19's spread spec, NFR-22's reading, the store's Night lines.
    - **Merges:** `87398b57` (also R3's `FOLDMARK-FORMS`), `67f792ae`, `a7e44bf9`, `6594a749`, `134704d7` and the spec merges named above.
    - **Risk:** none for the build.

15. **K1, the form bar above a three-button navigation bar** (batch 2d).
    - **What:** with no keyboard up (a check box, a choice), the form bar stood under the three-button bar, so its Next lay under Back and Done did nothing (cloud lab day 8, the realme). It now keeps the page area's bottom inset.
    - **Files:** `feature/forms/FormsLayer.kt` (`windowInsetsPadding(pageAreaInsets.only(Bottom))`); `run-instrumented.ps1` (tests).
    - **Merge:** `17b5c0a0` (tk-120f394a87b6).
    - **Risk:** **UI only.** The fault was a real one that gesture-navigation emulators can't show (see the M8 row above).
16. **K7, a dark start-up screen in Night and Dim** (batch 2d; K8 is its test).
    - **What:** on Android 13 and later, while the page colours are Night or Dim, the app asks Android for a dark splash theme for its next cold starts (`SplashScreen.setSplashScreenTheme`, which Android keeps). On Android 12 and older nothing changes.
    - **Files:** `SplashTheme.kt` (new), `MainActivity.kt` (follows the setting), `app/src/main/res/values-v33/themes.xml` (new, `Theme.Foldmark.SplashDark`, background only).
    - **Merge:** `9ab480db` (tk-39af7e810405).
    - **Risk:** **UI only**, with a little **persistence**: Android stores the chosen splash theme for the app. **Release build:** the new style must survive resource shrinking (it does, being referenced from code); check it on the bundle (the M8 row above).
17. **The operator's two menu changes** (batch 2d; the operator's request of 2026-12-09).
    - **What:**
      - **Annotate** is the Document menu's first row, no longer a top-bar button. Its states are the old button's: unavailable with the reason when earlier changes are held back or the author restricts changes; while the file's permissions are being read, a dimmed row whose touch asks again and keeps the menu open; no row for another file type.
      - **The page colours row** has no visible line saying what is chosen. A 1 dp live region still announces it, and "(pictures: Dim)" is spoken only.
      - **The menu's scroll:** on main (`6df9ebc6`, `f7d28f47`) it is reset **as the menu closes**, which makes the menu jump back to its top while it closes (K12). **Batch 2e part 2b moves the reset to the opening** (builder-1's `6bf51203`, below): after part 2b the menu opens at its first row and closes where it was scrolled.
    - **Files:** `MainActivity.kt`, `core/model/DocumentMenu.kt` (`DocumentMenuRowId.Annotate` first), `feature/annotate/AnnotateController.kt`, `feature/viewer/AnnotateUi.kt` (`annotateMenuRow`), `feature/viewer/DocumentMenu.kt`; 04 by builder-1, 03 in batch 2e (`671c09dc`).
    - **Merge:** `6df9ebc6` (tk-8a7819d824f3).
    - **Risk:** **UI only**, but **F-04's fail-closed rule moved** from a button to a menu row (see "Look harder" below).
18. **Batch 2d, tests and docs only.**
    - `526ecf7b` (K2: a test fault, Android 10's shell swipe; no app change), `cd39cba1` (the password tests at 200 %), `43d11df6` (day 8 lines: the Pixel 8a's 250 MB engine line, the Ink tap off the back-gesture edge), `9ab480db`'s K8 (a test waits for the keyboard): **tests only.**
    - `07b74ee3` (this map and the store texts, r2): **docs.**

## Batch 2d: what the release review should look at harder

- **F-04 in a menu row.** The author-restriction gate moved from the top-bar button to `annotateMenuRow`. While the file's permissions aren't read yet, the row is `enabled = true` but its action is `onCheckAgain`, which must never enter annotate mode. Check, on the bundle, that a restricted file and a file still being read can't enter annotate mode from the menu, and that TalkBack says why.
- **K7's style in the release bundle.** The new `Theme.Foldmark.SplashDark` is used only through code, from Android 13. Check that resource shrinking kept it: a dark splash on an Android 13+ cold start with Night on.
- **K1 on a three-button bar.** Run the form-bar steps on a phone or AVD switched to three-button navigation; gesture-navigation runs don't show this fault.

## Batch 2e part 1 (merged in main `f7d28f47`, rq-dffd16c583a0 GO)

**Each row:** the risk class, and what the vc1 delta review should look at or run on the bundle. **No part 1 merge touches a release file** (`git diff 6df9ebc6 f7d28f47` of `proguard-*.pro`, `*.gradle.kts`, `AndroidManifest.xml`, `scripts/release/*`, `gradle/*` and `jni`: nothing).

| Item | Merge (head) | Risk class | What to look at or run on the bundle |
|---|---|---|---|
| **K5, the menus' own window asks for the fast rate** | `f96f44ea` (`9265e667`; `74d5ff74`; tk-dba565736472) | **UI only**, battery (NFR-14's fallback: the menu's own `LayoutParams.preferredRefreshRate`) | That the menu's window clears its request at rest, as the main window does (NFR-14's "request at 0" check); no new permission. Files: `RefreshRate.kt`, `ui/design/RefreshInput.kt`, `MainActivity.kt`, `AnnotateUi.kt`, `DocumentMenu.kt`, and 09's NFR-14 line |
| **K6, the selection card with search open** | `f96f44ea` (`45592162`) | **UI only** | That with search open the card keeps clear of the page scrubber; plain reading unchanged. Files: `ViewerScreen.kt`, `ViewerState.kt` |
| **K9, a test on the unfolded Fold** | `f96f44ea` (`0ddc8443`) | **tests only** | Nothing on the bundle |
| **K11, the long-press selection at higher zoom on the unfolded Fold** | `f96f44ea` (tk-fc7da6e06a05) | **tests only**: a test fault (the long press was timed on the test clock); no app change | Nothing on the bundle |
| **03 after the menu changes, and F-70's Save** | `58fb1e8d` (`671c09dc`; tk-d6e7638a6309, tk-8cfc237d14be) | **docs** | Nothing on the bundle |
| **This map, brought up to 2d** | `f7d28f47` (`53e54dc9`; tk-da42f828a7d0) | **docs** | Nothing on the bundle |

## Batch 2e part 2a (merged: main `cbc30770`, APK 59; rq-f3ad2a2758f5, the same tree as its trial `294e4039`)

| Item | Merge (head) | Risk class | Release file? | What to look at or run on the bundle |
|---|---|---|---|---|
| **No "Refresh request" line for testers** (the operator's request of 2026-12-10) | `81be7d7b` (`cb9242f8`; tk-a845cd9dfafa) | **UI only**, the testers' APK: the line now shows only when an instrumented test asks. **The store build is unchanged**: it compiles the empty function, as before | **A comment only** in `app/build.gradle.kts` (R5 (b)); no build change | The bundle guard (R4) still refuses the words, as before. NFR-14, the release README's item 4 and the operator's steps (retired) changed with it |
| **NIT-1 of rq-dffd16c583a0: the long-press tests** | `294e4039` (`8cd644ef`; tk-6990d55c6e67) | **tests only**: a selection slower than 1500 ms of test clock now fails the test | No | Nothing on the bundle |

## Batch 2e part 2b (merged: main `a1071530`, rq-c4cd3c1becf4 GO, APK 60)

**The merges:** `5bee0196` (forms `4596c536`: K3, K4, K12, K10, the warnings fix), `75972314` (K13 `24a69a2a`), `eac6cbb9` (K14 `7265423b`) and `a1071530` (these docs and this map, `13caa533`). The rows below keep the heads as they were reviewed.

**Each row:** the risk class, whether it touches a release file, and what the vc1 delta review should look at or run on the bundle. **No head touches a release-build file** (`git diff cbc30770...<head>` of `proguard-*.pro`, `*.gradle.kts`, `AndroidManifest.xml`, `scripts/release/*`, `gradle/*` and `jni`: nothing). **But the warnings fix changes release code**: what the store build writes to the phone's log (below). **The final heads:** forms `4596c536` (`fix/forms-known-issues/builder-1`: `6bf51203`, K10 merged in from `018a2525` in tk-3acf626302d2, then `7749210e`, the warnings fix `066ae53f` and the K10 key rule `4596c536`); K13 `24a69a2a`; K14 `7265423b`.

| Item | Branch and head | Risk class | Release file? | What to look at or run on the bundle |
|---|---|---|---|---|
| **K3, a multi-pick list's picks show in other PDF apps** | `fix/forms-known-issues/builder-1` **`4596c536`** (`a9675dc3`; tk-607c8d24795c) | **persistence**: what a saved list field contains changes | No | A saved multi-pick list now has **`/I`** (the picked options' places, in order), **`/TI`** (scrolled to the picks when they lie below the box) and an appearance (**`/AP/N`**) with the picked rows shaded, drawn by the new `engine/mupdf/ListAppearance.kt` (`FormEngine.kt`'s `writeSelection`). See "look harder" below |
| **K4, the pick list keeps the keyboard** | the same branch (`acb9e378`) | **UI only** (keyboard focus and the screen reader's scope) | No | With a keyboard: Tab, Shift+Tab, the arrows and Escape stay in the pick list (Escape closes it); a screen reader gets only the list. Files: `feature/forms/ChoiceSheet.kt`, `FormBar.kt`, `FormsLayer.kt` |
| **K12, the ⋮ menu's scroll reset moves to the opening** | the same branch (`6bf51203`) | **UI only** | No | The menu opens at its first row (Annotate) and closes where it was scrolled. File: `feature/viewer/DocumentMenu.kt` |
| **K10, the keyboard back after a turn, a fold or an unfold** | **merged by builder-1 into the forms branch**, `4596c536` (from builder-2's `018a2525`: `5fea324d`, `edf2af05`; tk-6462d28dae85, tk-3acf626302d2; **the key rule** `4596c536`, tk-9a7869ad1c85, builder-2's rule from `f0f73c12`). Builder-2's own combining task is withdrawn | **UI only** | No | All eight text fields (form fields, the choice sheet's own entry, Save a copy's name, search, Settings' author name, the typed signature, Go to page, the password) get the keyboard back after a turn, a fold or an unfold, also on Android 10. New `ui/design/KeyboardAcrossTurns.kt`. **The key rule:** a key pressed in a K10 field ends the app's taking the focus back after the turn, so a Tab pressed right after a turn stays where it went (every K10 field; a new case in `KeyboardAcrossTurnInstrumentedTest`). On the bundle, with a keyboard: turn, then Tab at once; and where K10 meets K3 and K4 in `ChoiceSheet.kt` |
| **The warnings in the release log** (after K10) | the same branch, `066ae53f` (tk-f1043e926e90) | **privacy** (what the phone's log holds) | **Release code**, no release-build file: the warnings the store build keeps in `FormEngine.kt` (three, the older line included), `EngineService.kt`, `DocumentSaver.kt` and `HomeData.kt` now name nothing from the document or the person; the detail moved to `Log.d`, which `app/proguard-release-rules.pro` strips | See "look harder" below: the lead's decision, and what to check on the bundle |
| **K13, five older tests at 200 % text** | **builder-3's** `fix/font-scale-200/builder-3` **`24a69a2a`** (the lead's choice: `bf8a9275`, `0e09906f`, `47b8af4a`, and `24a69a2a`, tk-48aeec3743c7). **`24a69a2a`:** the password test helper presses Open through the button's own click action, after checking that Open is enabled, not at a place on the screen, so a card moved by a fresh boot's first keyboard can't dodge it; the tests about the finger still press Open with a real touch. Builder-2's clock advance (from `4b419ece`, added in `47b8af4a`) is gone again. Builder-3's runs: `OpeningInstrumentedTest` on a fresh emulator start each time, on part 2b's code with K10: 5 of 5 at 200 %, passed at 100 %, the turn test 10 of 10 | **tests only** (`KeepACopyInstrumentedTest.kt`, `OpeningInstrumentedTest.kt`, `PageNavigationInstrumentedTest.kt`) | No | Nothing on the bundle, unless an app fault is found |
| **K14, the Fold typing tests** | builder-2's `fix/fold-typing-flakes/builder-2` `7265423b` | **tests only** (`FormsRealTouchInstrumentedTest.kt`) | No | Nothing on the bundle, unless an app fault is found |
| **K3's docs, and this map** | `docs/vc1-delta-2e2b/architect` (tk-df74e7a16e9c) | **docs** | No | Nothing on the bundle. F-50's limit (03), the closed-test question and the listing's "Fill in forms" row now say what K3 does and the limit left |

### Batch 2e part 2b: what the release review should look at harder

- **K3 changes what a saved file contains.** Before, a multi-pick list had `/V` only (and with one pick, MuPDF's appearance listed every option and marked none). Now it also gets `/I`, `/TI` and a rebuilt `/AP/N` stream per widget. **On the bundle:**
  - save a form with a multi-pick list (one pick, several picks, picks below the box) and check it with `qpdf --check`, Poppler (`pdftoppm` draws the shaded rows) and `qpdf --json` (`/I` matches `/V`);
  - open it again in Foldmark: the picks are still the picks;
  - a single-pick list and a drop-down still save as before;
  - **what the review saw** (rq-c4cd3c1becf4): the picked rows shaded in Poppler, in Android's own reader and on Foldmark's own page (a hand check on the testers' build: a saved copy reopened); with the picks cleared and saved again, no `/I`, no `/TI` and no shading. **But K3 as merged has a fault** for lists with letters outside MuPDF's simple font and for long scrolled lists (K15, K16): see part 3;
  - **the limit left** (F-50): a widget whose appearance has no box or isn't drawn the way MuPDF draws a list keeps it unshaded, and a reader that only draws the appearance shows nothing picked there; `/V` and `/I` are right either way. A file saved by an earlier build keeps its old look until a pick changes.
- **The warnings in the release log: decided** (the lead, tk-f1043e926e90). **A warning the store build keeps names no field, no value and nothing else from the document or the person.** The release build keeps `Log.w` and `Log.e` (`app/proguard-release-rules.pro` removes only `v`, `d` and `i`), so **`066ae53f` made every kept warning name nothing**:
  - `FormEngine.kt`: K3's two warnings and the older one (the objects read back wrong after a write) go through `warnOfField`, which writes the field's name only to `Log.d` and keeps a fixed sentence in `Log.w`;
  - `EngineService.kt`: a field not set, a mark not restored or deleted, a page's text or place not read: the field's name, the mark's id, the object number and the page number go to `Log.d`; the kept warning says what failed and the exception's class (`FailureLog`);
  - `HomeData.kt`: a Save a copy of a recovered entry that did not finish says how it ended in fixed words (no size, no password);
  - `DocumentSaver.kt`: the registry note no longer names the working copy's file.

  **On the bundle:** `adb logcat` while a list's appearance can't be shaded, a field can't be set and a recovered entry's Save a copy fails shows no field name, page number, file name or address; this is the release README's item 3 rule ("a kept warning names only the failure's class") applied to forms and the engine. `Log.d` lines are stripped from the release build: nothing new for the R8 rules.

## Batch 2e part 3 (merged: main `26b03320`, rq-f17b6696bfd1 GO, APK 61)

**The merges:** `dd905ec5` (builder-1's `18721247`), `21908a4a` (builder-3's `bfad4e02`) and `26b03320` (this map, `5d1e6be1`). **`18721247` brought K20** (batch 2f, below). The rows below keep the heads as they were reviewed.

**Why:** builder-1's NIT-1 tests (tk-229117145549) found a fault in K3 that **is in main `a1071530` and in test APK 60** (register rows **K15** and **K16**, `orders/known-issues-vc1.md`):
- **K15:** MuPDF draws a list in one of two ways. If a choice has a letter its simple built-in font lacks (č, ć, đ, Cyrillic), it uses the second way, which writes only the rows that fit. K3's shading misread that way: such lists were saved **with no shading**, and a long scrolled list was saved **with its rows on top of each other** (what other apps show). Going from one pick to two **shaded the old picture a second time**.
- **K16** (older than K3): clearing two or more picks at once failed ("could not be set"); unticking one row at a time worked.
- **The saved values were always right.** A list saved by APK 60 keeps its bad picture until its picks change. The operator has been told not to judge APK 60's saved lists in other apps.

**The heads**, chained on main `a1071530` in this order: builder-1's `18721247`, builder-3's `bfad4e02`, this map. **No head touches a release-build file** (the same paths as part 2b: nothing). **But `18721247` changes release code** (how a form's list is saved), and **`69c882f0` changes the keyboard code K10 added** (`KeyboardAcrossTurns.kt`).

| Item | Branch and commit | Kind of change | What it means for the bundle |
|---|---|---|---|
| **NIT-1 of rq-c4cd3c1becf4: picks read back from the saved file** | `fix/2e-nits/builder-1` `4c9add77` (tk-229117145549) | **tests only** (`FormsEngineInstrumentedTest.kt`) | Nothing on the bundle. The saved file is opened again and the picks compared; a cleared-picks test (no `/I`, no `/TI`, no shade) |
| **NIT-2 of rq-c4cd3c1becf4: a keyboard put away right after a turn stays away** | the same branch, `69c882f0` | **app code**: the keyboard code K10 added (`ui/design/KeyboardAcrossTurns.kt`, +9), and a test | A keyboard counts as put away only if it was up for three checks in a row (about 0.4 s) and then went down. **Known leftover:** a Back pressed within about 0.4 s of the keyboard appearing is still undone once. See "look harder" |
| **K15 and K16: a list's saved drawing with every kind of letter, however the picks were made** | the same branch, **`18721247`** (head) | **app code, release code: form saving** (`engine/mupdf/ListAppearance.kt`, `FormEngine.kt`), and tests | **What a saved list contains changes again**: MuPDF draws the list fresh each time, from the first row to be shown, and Foldmark adds only the shade (no text is moved any more); clearing several picks at once works. No new log line. See "look harder" |
| **Five store pictures retaken** | `docs/store-shots-vc1/builder-3` `f3353d0e` (tk-ce710f60080f) | **pictures** (five PNGs, the same pixel sizes) | Nothing on the bundle; the listing's pictures. See "Store screenshots" below |
| **The store-picture test waits for the page's redraw** | the same branch, **`bfad4e02`** (head; tk-c6e419fc0478) | **tests only** (`StoreScreenshotsInstrumentedTest.kt`, +23) | Nothing on the bundle. Before `03-drawing` and `fold/02-annotate` the test waits for the app's own "drawn" signals, then for two identical screen pictures in a row |
| **This map** | `docs/2e-nits/architect` (`cbbfc020`, F-50's NIT-3, and this commit; tk-7af42f8e7ebe, tk-1ffc68a614d5) | **docs** | Nothing on the bundle |

### Batch 2e part 3: what the release review should look at harder

- **K15 and K16 on the bundle** (save, then look in Foldmark and with Poppler, `qpdf --check` and `qpdf --json`):
  - lists whose choices have č, ć or đ, and a list in Cyrillic: the picked rows shaded, the names in their places;
  - a list longer than its box, picks below the box (scrolled): rows not on top of each other, the list scrolled to the picks;
  - one pick, then two: the first row shaded once, not twice;
  - two picks cleared to none at once: it saves (no "could not be set"), with no `/I`, no `/TI` and no shade;
  - a list saved by APK 60, reopened, its picks changed and saved again: the new picture is right.
- **The keyboard (NIT-2 and K10 together):** Back right after a turn puts the keyboard away for good, **and** K10 still holds: the keyboard comes back after a turn, a fold or an unfold, also on Android 10.
- **What builder-1 left unchecked:** no real phone; no other PDF app on a phone (Acrobat or another); no Fold run; a list from another app that stores one pick as an array; a list with two boxes on one page.

## Batch 2f (merged: main `385cf733`, rq-021aa9a83d93 GO, APK 62)

**The merges:** `9f6bb0a8` (builder-1's `9849524a`), then `385cf733` (builder-2's `71ff797b`, with `28ceb003`). Main `385cf733` has the same tree as the reviewed trial `cf6d9efc`. The rows below keep the heads as they were reviewed.

**Why:** the part 3 review found two older faults (register rows **K18** and **K19**), builder-1 then found **K20**, worse and in part 3's own code, and **K17** (the scroll handle) was fixed with the page number:
- **K18:** with several picks, `/V` was saved as the names' raw UTF-8 bytes, not as PDF text, so apps that read values garble č, š, ž and Cyrillic. One pick, text fields, typed answers, authors and signature texts were right (builder-1 looked at each as saved bytes).
- **K19:** a list whose choices (`/Opt`) are on its parent field, shared by its boxes, was drawn with no rows, in other apps and on Foldmark's own page.
- **K20:** in part 3's code (`drawFrom`), `PDFObject.push(PDFObject)` in MuPDF's Java binding drops a reference the list still uses. A list scrolled to its picks (more choices than the box shows, a pick below the box) could lose choices: 5 of 12 after 24 picks with typing in between. **In main `26b03320` and APK 61 only; a file saved with choices missing can't be repaired by the app.** A short try-out shows nothing.
- **K17:** after the page area changes height (the drawing tools opening or closing), the scroll handle stood about 3 % of its track off, and the page pill, Go to page's line, the handle's screen-reader words, Contents' current entry and "Marks on this page" (Menu key) named the page that was saved, not the one in the middle of the screen.

**The heads**, in the trial's order: builder-1's `9849524a`, then builder-2's `71ff797b`. **No head touches a release-build file** (the same paths as part 2b: nothing). **Both change release code.**

| Item | Branch and commit | Kind of change | What it means for the bundle |
|---|---|---|---|
| **K18, K19 and K20: list values saved as text, parent-field choices drawn, no choices lost** | `fix/list-values/builder-1` **`9849524a`** (tk-9bd725f57607) | **app code, release code: form saving and page loading** (`engine/mupdf/FormEngine.kt`, `EngineService.kt` +8), a new fixture `form-list-parent.pdf` (one list, two boxes; the generator's other files come out byte for byte the same), and tests | **K18:** each pick is made with `newString` and **put** in the array: the saved bytes start with `FE FF`, or are plain ASCII. **K20:** arrays are filled with `put`, never `push`, so no reference is dropped. **K19:** for the moment of drawing, a box is lent its parent's choices, then they are taken off again; a box with no drawing of its own is drawn as its page is loaded, **in memory only** (the file is not written by opening it; a box that brought its own drawing keeps it). One new kept warning, `FailureLog.warn` ("a list's rows could not be drawn as its page was loaded"): it names nothing from the document |
| **K17, the scroll handle** | `fix/k17-scroll-handle/builder-2` `28ceb003` (tk-8f0e54a1b055) | **app code, release code: the viewer** (`ViewerScreen.kt`, `ViewerState.kt`), and a test | The handle is drawn from what is on the screen, not from the saved reading position. **The rule that saves the reading position is not touched**: no page can jump, nothing is saved differently |
| **K17, the page number** | the same branch, **`71ff797b`** (head; tk-f1f74abb62d6) | **app code, release code: the viewer** (`ViewerState.placeShown`, `ViewerScreen.kt`, one line in `MainActivity.kt`), and two tests | The page pill, Go to page's "You are on page N of M", the handle's screen-reader words, Contents' current entry and "Marks on this page" read the page in the middle of the screen (`placeShown`), with the saved position as the fallback while a place is being put back after a turn. **Kept on purpose:** "Back to page N" and its going away, Home's "page 4 of 12" and where a file reopens still use the saved position |

### Batch 2f: what the release review should look at harder

- **PDF object memory in the engine.** K20 was a reference dropped by `push`. **Read every `push`, `put` and `destroy` of a `PDFObject`** in `FormEngine.kt` and `EngineService.kt` (builder-1's lesson `kn-6381a3866766`: never push an object you will let go). **On the bundle:** a long list scrolled to its picks, 20 or more picks with typing in another field in between, then save, reopen and count the choices.
- **The `/V` bytes.** Several picks with č, š, ž, Cyrillic and a plain name together: `qpdf --json` shows every value as `u:` text, no `b:`; the bytes start with `FE FF` or are plain ASCII.
- **A list on its parent field** (`form-list-parent.pdf`):
  - both boxes show the rows before any pick and after picks, shaded, on Foldmark's page and in Poppler; the parent's `/Opt` unchanged, no `/Opt` left on the boxes;
  - **with boxes on two pages**, and **with `NeedAppearances`**: not checked by builder-1 (below); since found faulty and fixed in batch 2g (K21, K22).
- **Opening must not write.** Opening a file with such a list, and closing it without a change, leaves the file byte for byte as it was (builder-1's test checks it; check it once on the bundle with a copy and a hash).
- **The place shown against the place saved** (builder-2's table): after the drawing tools open or close, the pill, Go to page's line, the handle and "Marks on this page" name the page in the middle of the screen; Home's "page N of M", where the file reopens, and "Back to page N" still follow the saved place. With TalkBack: the handle's words.
- **What the builders left unchecked:**
  - builder-1: no real phone; no Acrobat or other phone PDF app; a list whose boxes are on **different pages**, and a form with **`NeedAppearances`** (both since fixed in batch 2g: K21, K22); a **drop-down** with choices on the parent; files saved before 2f keep the old bytes (K18) and the old drawing (K19) until the list changes, and **files saved by APK 61 keep the choices they lost (K20)**;
  - builder-2: no real phone; Contents' current entry on its own; a physical keyboard (the test sends the Menu key); placing a signature on "this page" (nothing in the app starts signing today; whoever connects it should use `placeShown`).

## Batch 2g (merged: main `ae17350e`, rq-9bfe833888e2 GO, APK 63)

**Why:** the 2f review (rq-021aa9a83d93) found three faults with fields whose boxes sit on two pages (register rows **K21**, **K22** and **K23**), and the builders found two more while fixing them (**K24**, **K25**). K21 is the limit K19's fix left; the others are older than 2f:
- **K21:** a list whose choices are on its parent field, with boxes on two pages: after a pick, the other page's box was saved with **no rows** (other apps showed it empty) and shown with no shade.
- **K22:** with `NeedAppearances`, MuPDF draws every field anew as its page loads, so such a list **opened empty**, or went empty after another page was shown, also in a copy Foldmark saved.
- **K23:** the forms bar counted a field with boxes on two pages once per box ("Field 8 of 11" on a 10-field form), and **Next went round the same fields for ever**.
- **K24:** a check box or button group with boxes on two pages was written only on the page you were on: a box ticked on page 1 stayed unticked on page 2, and **two buttons of one group could both be on**.
- **K25:** a text field or drop-down with boxes on two pages was saved with the other page's **old drawing, or none** (12 of 14 cases failed).

**The merges**, on main `385cf733` in this order: `af736e61` (builder-1's `fix/list-boxes/builder-1` `7417e17f`), then `ae17350e` (builder-2's `fix/field-once/builder-2` `c3bf65e1`). Main `ae17350e` has the same tree as the reviewed trial `b12ffe33` (`405799ca`). **No head touches a release-build file** (`git diff 26b03320 ae17350e` of the same paths as part 2b: nothing). **Both branches change release code.** Neither adds a log line.

| Item | Branch and commit | Kind of change | What it means for the bundle |
|---|---|---|---|
| **K21 and K22: a list's boxes on other pages; a list in a `NeedAppearances` form** | `fix/list-boxes/builder-1` `8940d8ea` (tk-e98b604f5bea) | **app code, release code: form saving and page loading** (`engine/mupdf/FormEngine.kt`, one line of `EngineService.kt`), two new fixtures (`form-list-two-pages.pdf`, `form-list-need-appearances.pdf`; the generator's other files come out byte for byte the same), and tests | **K21:** after a pick, the pages that hold the list's other boxes are loaded and those boxes are drawn and shaded too (`boxesElsewhere`); every page and wrapper it opens is held and released once. **K22:** as a page loads, a parent-choices box that shows no text, or every one when the form says `NeedAppearances`, is drawn with its rows and picks, **in memory only**: the flag stays and opening writes nothing. Arrays are still filled with `put` (K20's rule) |
| **K24: check boxes and button groups on every page** | the same branch, `4df90275` (tk-2b19bb73b0f8) | **app code, release code: form saving** (`FormEngine.setButton`), a new fixture `form-two-pages.pdf`, and tests | A tick or a choice writes `/AS` on every box of the field, on every page (through `boxesElsewhere`): exactly one button on, each box's `/AS` matching `/V` |
| **K25: text fields and drop-downs on every page** | the same branch, **`7417e17f`** (head; tk-5afca4b99229) | **app code, release code: form saving** (`FormEngine.kt`), the fixture grows by three fields, and a test | After an entry, the field's boxes on other pages are drawn too, byte for byte like the box filled in. **The cost:** a field with boxes on two pages adds about 10 to 20 ms to an entry. A field with a box on **every** page costs about **2.5 ms per page per entry** (0.66 s at 300 pages, 2.7 s at 1,000), on the MuPDF thread, so page drawing waits for it. **Accepted for 1.0 by the lead**; drawing the other boxes once at save is in `orders/after-1.0-backlog.md` |
| **The merge of builder-1's branch** | `af736e61` | the merge of `7417e17f` | Nothing beyond its three commits |
| **K23: a field on two pages is one field to the forms bar** | `fix/field-once/builder-2` **`c3bf65e1`** (head; tk-6609dcc0aa5b) | **app code, release code: the forms bar** (`feature/forms`: `FormNavigation.kt`, `FormsController.kt`, one line of `FormsLayer.kt`), and unit tests; the engine is not touched | "Field N of M" and "K of M filled" count such a field once. Next and Previous come to it once, at its first box, and stop at the ends. A tap on its other box keeps the typing box there. After an entry, undo or redo, every page with the field has its **fields** read again, but **not its picture** (K27, batch 2h). The bar offers a button group's buttons from both pages |
| **The merge of builder-2's branch** | `ae17350e` | the merge of `c3bf65e1` | Nothing beyond its commit. **The two branches together give K27** (the 2g review's MAJOR-1): the engine now draws the other pages, and the screen redraws only one |

**Not for 1.0 (the lead's call):** two separate fields with the same name (not one field with two boxes) are not handled and not tested.

### Batch 2g: what the release review should look at harder

- **`boxesElsewhere`** (`FormEngine.kt`):
  - every page it loads and every wrapper it opens (the field's `/Kids`, each `findPage`, each page's `/Annots`, each `get`) is released **exactly once**, in `close()`, called from a `finally` by each caller (`setValue`, `setChoice`, `drawBoxesElsewhere`); boxes that aren't the field's are destroyed at once;
  - **its page loads can't re-enter the K22 path:** it loads pages with MuPDF's own `pdf.loadPage`, not `EngineService.loadPage`, so `drawListsLeftEmpty` never runs inside it, and `drawListsLeftEmpty` doesn't call it. Check both still hold on the AAB's code, with batch 2h's `drawBox`, which both paths now call;
  - no `push(PDFObject)` was added (K20). The reviewer checked all of this against MuPDF 1.28.5's JNI source (rq-9bfe833888e2, section 1); its NIT-3, a wrapper left to the garbage collector, is K28 (batch 2h).
- **The cost of a field on every page:** about 2.5 ms per page per entry (0.66 s at 300 pages), accepted for 1.0. On the bundle, one entry in a 30-page form with a name on every page (about 70 ms) should not freeze the screen.
- **The screen against the saved file, for a field on two pages (K27):** in APK 63 the saved file is right and Foldmark's picture of the other page is not. After batch 2h, for a tick, a pick and a typed text on one page: the other page's **picture**, a **tap** on it (a ticked box must stay ticked), **undo** and **redo**, each compared with the saved file (`qpdf --json`, Poppler).
- **Opening must not write, with `NeedAppearances`:** open `form-list-need-appearances.pdf` and a copy Foldmark saved itself (which it can write), switch pages several times, close: byte for byte the same. The reviewer did 16 switches on the 2g trial; builder-1's tests do 30 page loads.
- **K24 on the bundle:** a button group on two pages: exactly one button on, each box's `/AS` matching `/V`.
- **What was left unchecked:**
  - builder-1: no real phone; no Acrobat or other PDF app; no Fold run; the timing on an emulator, with flat page trees only;
  - builder-2: no real phone; the Fold and Android 10; the reviewer's file by hand on screen;
  - the reviewer: **undo and redo by hand**; a real phone; another PDF app; the testers' APK from `build-test-apk.ps1` (it signs with the team's test key, outside the reviewer's seat; check.ps1's phoneTest build was used instead).

## Batch 2h (merged: main `04c3f0e8`, rq-044adaf3873c GO, APK 64)

**Why:** the 2g review (rq-9bfe833888e2) found **MAJOR-1** (K27: the two 2g branches together), **MINOR-2** (K26, older) and **NIT-3** (K28):
- **K26:** a drop-down whose saved values differ from the names it shows ("DE" for "Germany", "3" for "Tisa") was drawn with the value: on Foldmark's page after a pick, as a form with a choice already made opened, and in the saved file (so other apps showed the code too). The saved `/V` was right. Lists were already right.
- **K27:** after an entry in a field with boxes on two pages, Foldmark's picture of the other page stayed old until the file was opened again, and a tap there went the wrong way. Lists, text fields, undo and redo the same. The saved file was right. **In main `ae17350e` and APK 63 only.**
- **K28:** four `get()` wrappers in `FormEngine.kt` were released by the garbage collector on its own thread, not on the MuPDF thread: balanced, only late.

**The merges**, on main `ae17350e` in this order: `5bb6d441` (builder-1's `fix/choice-names/builder-1` `6c7fc2fb`), then `04c3f0e8` (builder-2's `fix/other-page-picture/builder-2` `1bd98c8a`). Main `04c3f0e8` has the same tree as the reviewed trial `8793e7f0` (`d32603ff`); the review found nothing. **No head touches a release-build file** (`git diff ae17350e 04c3f0e8` of the same paths as part 2b: nothing). **Both branches change release code**; neither adds a log line. **builder-2's changes what Foldmark keeps in its own storage**: one line of the edit journal (persistence, below).

| Item | Branch and commit | Kind of change | What it means for the bundle |
|---|---|---|---|
| **K26: a drop-down drawn with the name of its choice** | `fix/choice-names/builder-1` `53e31884` (tk-5575985f996f) | **app code, release code: form drawing** (`engine/mupdf/FormEngine.kt`), three new fixtures (`form-choice-names*.pdf`), and four tests, two of them on the screen | For the moment of drawing, the field is **lent the name as its `/V`** and the code is put back in a **`finally`** (`drawBox`, the only place that lends). Done at a pick (this page's boxes and, as in K25, the other pages') and as a page is shown, for a drop-down box with no drawing or in a `NeedAppearances` form; a box that brought its own drawing keeps it. In memory only; the saved `/V` stays the code |
| **K28: four wrappers released on the MuPDF thread** | the same branch, `61dce659` (tk-1521500dde02) | **app code, release code: engine memory** (`FormEngine.kt`) | The four `get()` wrappers are kept and released with the others, on the MuPDF thread. Nothing the person sees changes |
| **Tests: a drop-down its author drew, and an editable drop-down** | the same branch, **`6c7fc2fb`** (head; tk-1521500dde02) | **tests only**, and two new fixtures (`form-choice-names-authored*.pdf`) | Nothing on the bundle. **The lead's call:** in an editable drop-down, typing a saved code saves the code and draws the name. That is right, not a limit (the reviewer agreed) |
| **The merge of builder-1's branch** | `5bb6d441` | the merge of `6c7fc2fb` | Nothing beyond its three commits |
| **K27: the other pages' pictures after an entry, an undo and a redo** | `fix/other-page-picture/builder-2` **`1bd98c8a`** (head; tk-61ca55b047e2) | **app code, release code: the edit model** (`core/model/Edits.kt`), **the session** (`DocumentSession.kt`, `EditOpCodec.kt`) and **the forms bar** (`FormsController.kt`), and tests; **persistence: the edit journal's `F` line** (below). The engine is not touched | An entry (`EditOp.SetField`) now carries the other pages that hold a box of the field (`alsoOn`), filled by the forms bar from the fields it has read. The session redraws all of them after the entry, and undo and redo replay the same list (the entry's opposite keeps it) |
| **The merge of builder-2's branch** | `04c3f0e8` | the merge of `1bd98c8a` | Nothing beyond its commit |
| **Tests: a picture-size mismatch fails** | `test/picture-compare/builder-2` **`fb042062`** (tk-d2a9e0e3e5bc; from `1bd98c8a`; **not in main**, it joins the release trial) | **tests only** (`FormsRealTouchInstrumentedTest.kt`) | Nothing on the bundle. Two pictures of different sizes now fail K27's picture tests with both sizes in the message, instead of passing or failing by chance (builder-2's lesson `kn-302638e3e197`). It merges on main with exit 0 (tree `1e13d00d`) |

**Persistence: the edit journal (K27, `EditOpCodec.kt`):**
- **What it is:** Foldmark's own record of the edits not yet saved into the file, kept in the app's private storage. `FileEditLedger` reads it back when the document is opened again, and replays it (F-45).
- **Writing:** a form entry's `F` line gets an **optional sixth field**, the other pages, comma-separated, only when the field has boxes on other pages. An entry in a one-box field writes the same five fields as before.
- **Reading:** five or six fields.
  - **A five-field line** (written by APK 63 or earlier) reads with no other pages: undoing such an entry redraws only its own page, as before.
  - **A sixth field that isn't a list of page numbers** (empty, `a`, `1,,3`) makes the line unreadable, like any damaged line: it is kept as it was (`EditOp.Unreadable`), it ends the undo history, and the document opens read-only with its entries kept. The reviewer checked it, and builder-2's test covers `a,b`.
  - **A page number beyond the document** only asks the screen to redraw a page that doesn't exist: no crash.
- **One way only:** an older build reads a six-field line as damaged. Play doesn't put an older version over a newer one, so only an older test APK installed by hand over vc1's data could meet it. Not checked.

### Batch 2h: what the release review should look at harder

- **K26's lent `/V`:** in `drawBox`, the code goes back in a `finally`, so a failure while drawing can't leave the name as the value. Every K26 path draws through `drawBox` (the reviewer, rq-044adaf3873c section 1). **On the bundle:** pick "Germany" and "Tisa" in `form-choice-names.pdf` and save. `qpdf --json` shows `/V` as `DE` and `3`; the drawings and Poppler show the names, on both of the river's boxes.
- **K27 on screen and in the journal:**
  - **on screen:** tick, type and pick on one page, then look at the other: its picture follows at once, after undo and redo too, and a tap on its box goes the right way;
  - **in the journal:** leave such an entry unsaved, close the app (or let it be stopped), and open the file again. The entry comes back on both pages, and undo redraws both.
- **Opening must not write,** also with `NeedAppearances` and a drop-down with a choice made: open a copy Foldmark can write, switch pages several times, close: byte for byte the same (the reviewer did 16 switches on the 2h trial).
- **K28:** no `get()` wrapper in `FormEngine.kt` is left to the garbage collector; the only `push(PDFObject)` is still WO-17's kept one.
- **What was left unchecked in 2h:** no real phone and no Acrobat or other PDF app (builders and reviewer); builder-2: the fold and flip phones; builder-2's hand check on the debug build, not the testers' build (the reviewer did it on the testers' build); the reviewer: `build-test-apk.ps1` (the team's test key is outside its seat; check.ps1's phoneTest build was used).

## For the delta review on the AAB: forms, after every batch

Everything 2h settled. **What the release review should look at harder for forms, in one place:**
- **The K26 lend and its `finally`** (batch 2h above).
- **K27 on screen and in the journal** (batch 2h above): pictures, taps, undo and redo against the saved file, and an unsaved entry read back from the journal.
- **The cost of a field on every page** (batch 2g, K25): about 2.5 ms per page per entry (0.66 s at 300 pages), **accepted for 1.0 by the lead**; drawing the other boxes once at save is in `orders/after-1.0-backlog.md`.
- **Opening must not write:** a form with a list on its parent field, with `NeedAppearances`, and with a drop-down that comes with a choice made: open, switch pages, close, byte for byte the same.
- **PDF object memory:** every `push`, `put` and `destroy` in `FormEngine.kt` and `EngineService.kt` (K20, `boxesElsewhere`, K28).
- **What no one checked for forms since batch 2f:** **no real phone**, and **no Acrobat** or other phone PDF app; every forms run was on the team's emulators (phone, Android 10, the open fold) and every saved file was read with qpdf and Poppler only. Also not checked: two separate fields with the same name (not for 1.0, the lead's call), and a drop-down whose choices are on its parent field.

## Store screenshots to retake after batch 2e

- **Five shots showed the old top-bar Annotate, not three, and are retaken** (builder-3's `f3353d0e`, from main `a1071530`, through `StoreScreenshotsInstrumentedTest`; batch 2e part 3):
  - `docs/release/play/screenshots/phone/01-reading.png`;
  - `docs/release/play/screenshots/phone/07-saved.png`;
  - `docs/release/play/screenshots/phone/04-signing.png` (the two signing pictures showed it too);
  - `docs/release/play/screenshots/phone/extra-signing-pad.png`;
  - `docs/release/play/screenshots/fold/01-contents.png`.
- **The other five were checked and are unchanged** (`02-highlighting`, `03-drawing`, `05-search`, `06-home`, `fold/02-annotate`): only the signal icon or the file times differ. `03-drawing` and `fold/02-annotate` had been taken before the page redrew; `bfad4e02` makes the test wait.
- **Builder-3's note:** a retaken `03-drawing` can differ from the repo's copy **only by the scroll handle sitting about 15 px lower** (seen in 2 of 14 runs). That is not a wrong picture, and there is no need to copy it; it is being looked at as a possible app fault, K17 below.
- **K17, the scroll handle:** after the page area changes height (the drawing tools appearing), the handle at the right edge could sit a little off (about 15 px) until the next scroll; the page itself was right. **Fixed in batch 2f** (builder-2's `28ceb003` and `71ff797b`, merged in `385cf733`).
- **Four phone pictures are retaken for K17:** builder-3's `docs/store-shots-2f/builder-3` **`3a60cbfa`** (tk-9238e1f0b758), one commit on main `26b03320`, taken from the 2f trial `cf6d9efc` (the same tree as main `385cf733`), twice, with the handle in the same place both times:
  - `docs/release/play/screenshots/phone/01-reading.png` (the handle 23 px lower);
  - `docs/release/play/screenshots/phone/02-highlighting.png` (31 px higher);
  - `docs/release/play/screenshots/phone/03-drawing.png` (31 px higher);
  - `docs/release/play/screenshots/phone/07-saved.png` (9 px lower).
  - **Only the handle differs** (about 2,100 to 2,400 pixels each); the page and the page number are the same, and the other six pictures show nothing new. `listing.md` needs no change.
  - **Not yet in main `ae17350e`;** it joins the delta review. It merges on `ae17350e` cleanly (`git merge-tree`, exit 0). Batch 2g changes only the engine and the forms bar, which no store picture shows, so the four still match `ae17350e`'s viewer (they were not taken again on it).
- **What 2e changes in the other shots:**
  - **K6** moves the selection card only while search is open and a word is selected. `05-search.png` shows search with matches and no selection card, so it doesn't change.
  - **K5, K12, K4 and K10** change nothing that a still screenshot shows.
  - **K3** (and K15/K16 in part 3) change what a saved list looks like, which no store shot shows.
  - **Batches 2g and 2h** change forms with boxes on several pages and drop-downs, which no store shot shows. builder-2's `fb042062` is test code only.
  - **K11** is tests only (merged in part 1); NIT-1 (part 2a) is tests only; **K13 and K14** are tests only.
  - **The "Refresh request" line** (part 2a) was never in a store shot: `StoreScreenshotsInstrumentedTest` takes them on the debug build, which showed the line only when a test asked, before 2a too.
- **Shots that show annotate mode** (`02-highlighting.png`, `03-drawing.png`, `fold/02-annotate.png`) are unchanged by the menu move: annotate mode's own bar is the same.
- **No shot shows the page colours line** that 2d removed (the optional Night shot, 8, doesn't exist yet).

## How this map was made

- **The range:** `git log --first-parent aee978e6..6df9ebc6` (86 merges; first to `b40a0f03`, 79).
- **Each merge:** its own files (`git diff <merge>^1 <merge>`), sorted into the groups above.
- **The release files:** `git diff aee978e6 6df9ebc6` (and `cc1ea3cb 6df9ebc6` for 2c and 2d) for `proguard-*.pro`, `*.gradle.kts`, `AndroidManifest.xml`, `scripts/release/*`, `gradle/*` and `check.ps1`.
- **The M8 checks:** read from the M8 review's order (`orders/m8-release-review.md`).
- **Batch 2e:** part 1's merges read with `git diff 6df9ebc6 f7d28f47`; part 2a from the trial `294e4039` (`git show` of its two merges); part 2b's final heads (`4596c536`, `24a69a2a`, `7265423b`; earlier `6bf51203`, `018a2525`, `7749210e`, `0e09906f`, `47b8af4a`) with `git diff cbc30770...<head>`, `git show` of `066ae53f` and `4596c536`, and the builders' reports; the rest from the lead's register and order tk-df74e7a16e9c. Part 3: `git show` of each commit of `18721247` and `bfad4e02` over `a1071530`, the builders' reports (tk-229117145549, tk-ce710f60080f, tk-c6e419fc0478) and the register's rows K15 to K17. Batch 2f: `git show` of `9849524a`, `28ceb003` and `71ff797b`, the trial `cf6d9efc`, the builders' reports (`inbox\20261211-121119.txt`, `20261211-081118.txt`) and builder-1's two K20 notes (`20261211-102306.txt`, `20261211-111139.txt`). Batch 2g: `git show` of `8940d8ea`, `4df90275`, `7417e17f` and `c3bf65e1`, `git diff 385cf733 ae17350e`, the builders' reports (`inbox\20261211-181119.txt`, `20261211-212338.txt`, `20261211-171119.txt`), the review `rq-9bfe833888e2` and the register's rows K21 to K25. Batch 2h: `git show` of `53e31884`, `61dce659`, `6c7fc2fb` and `1bd98c8a`, `git diff ae17350e 04c3f0e8`, the trees of `04c3f0e8` and `8793e7f0`, the reports (`inbox\20261212-001122.txt`, `20261212-031118.txt`, `20261212-051118.txt`), the review `rq-044adaf3873c` and the register's rows K26 to K28; `fb042062` by `git show`. The release files for 2f to 2h: `git diff 26b03320 04c3f0e8` of the paths above. The size: `git rev-list` and `git diff --shortstat aee978e6 04c3f0e8`. The store pictures: `git show --stat 3a60cbfa` and builder-3's report (tk-9238e1f0b758).
- **Not done:** no build, no bundle, no device. The vc1 bundle doesn't exist yet.

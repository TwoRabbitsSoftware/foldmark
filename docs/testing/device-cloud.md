# Testing on real phones in a cloud lab

**In short.** Our instrumented tests have so far run only on the team's emulators. Before the first Play release they should also run on **real phones**. Two labs are planned:

| Lab | What it is | What we use it for | How |
|---|---|---|---|
| **Firebase Test Lab** (FTL) | Google's real phones, driven by a command | our automated instrumented tests, and a Robo crawl, on a matrix of devices | `scripts\testlab-run.ps1` (below) |
| **Samsung Remote Test Lab** (RTL) | one real Samsung phone at a time, in a browser | a person's 10 to 15 minute check, above all on a **Galaxy Z Fold and Flip**, and **our own tests over adb** (its Remote Debug Bridge) on low-end Galaxy A phones first | the checklist in section 7, and `scripts\android\run-on-real-device.ps1` (section 8) |

**What is and is not known.** Only one thing has run on a real phone so far: a Robo crawl of APK 35 on a Galaxy Z Fold8 (section 5), by the lead. None of our instrumented tests has run on a real phone, and no real device or cloud account was used to write this page. The lists of "safe" tests come from **reading the test code** (what each test does to the phone), not from a run. The first real runs will show what is wrong with them; section 9 lists what to look at first. **Test Lab is deprecated:** it will be shut down on 30 September 2027 (section 5).

## 1. What a test does to a phone, and why it matters

Most of our tests only use the app: they open a file, touch the screen and look at what is drawn. That is safe on any phone.

Some tests **change the phone itself** through the shell, because an emulator can be thrown away after a run and a lab phone cannot:

- the display's size and density (`wm size`, `wm density`);
- the navigation mode (three buttons or gestures: `cmd overlay`) and the held rotation (`UiAutomation.setRotation`);
- the fold itself (`cmd device_state state N`): on a real foldable that closes or half-closes the phone, and a run that dies half way would leave it that way for the next person;
- the font size (`settings put system font_scale`), the night mode (`cmd uimode night`) and the animation scale (`settings put global animator_duration_scale`): each is put back in a `finally` and a run that is cut off never reaches it, so on a real phone these tests skip too (the font size and the night mode: `AccessibilityAuditM7bRealScreens` and two tests of `PageNavigation`; the animation scale: `AnimationsOnM7b`, `AnimationsRemovedM7b` and two tests of `ScrubberDrag`).

Others are **started by a host script** with arguments (the real-kill scenarios, which kill the app's process from the computer and then look at what came back).

### The rule in the code

`DeviceKind` (in `app/src/androidTest/.../DeviceKind.kt`) tells an emulator from a real phone (the hardware is `ranchu` or `goldfish`, or the system property `ro.kernel.qemu` is 1: nothing else, so that no real phone can be taken for an emulator). A test that changes the phone starts with `DeviceKind.assumeEmulator("what it changes")`. **On a real phone the test is skipped, with the reason in the report** (an assumption, not a failure); on an emulator nothing changes. The `@After` methods that put the display or the fold back do it only where the test could have changed it, and `SystemBarsEnvironment` writes **nothing** to a real phone: its `begin()` does not turn "Don't keep activities" off (the test is skipped, saying so, if it is on) and its `end()` has nothing to put back.

A phone that belongs to the operator, and may be put back by hand, can run those tests too: pass the instrumentation argument `allowSystemChanges=true`.

`scripts\quality\testlab-classes-check.ps1` (a step of `check.ps1`) fails when a test class is not in `scripts\testlab-classes.txt`, so a new class has to be put in a suite, or in `host`, by whoever adds it.

## 2. The classes, by what they do on a real phone

1,202 tests in 124 classes: the test cases of the day-2 Test Lab results (2026-12-03, main `6594a749`), plus `SkippedTestsLeaveThePhone` (1) added since; the five of `host` by their `@Test`. Class names are shortened: `Home` is `HomeInstrumentedTest` (or `HomeTest`), and so on; the exact names are in `scripts\testlab-classes.txt`.

**Safe as they are (92 classes, 950 tests).** They use the app, the shell's `input tap` and `input swipe`, `dumpsys` (a read), screenshots and the app's own folders. The number after a name is its tests. They are in the suites below; the classes marked `*` or `**` are the next two kinds.

**Guarded, in part (`*`, 15 classes, 167 tests): the tests that change the phone skip themselves** (they put it in three-button navigation or sideways, set the display's size, or fold it); the others of the class run. **Guarded, all or nearly all (`**`, 12 classes, 80 tests).** On day 2 (a Pixel 9 and a Galaxy Z Fold8) 174 tests were reported as skipped: these, and a few that need a window or a file the phone did not have.

**`MemoryBudget` runs on a real phone** (it is the test for low-end phones: a 330 MB file of big pictures and a 1,000-page file, with the memory of the app and of the engine sampled every 200 ms). On our emulators it first puts the system in gesture navigation and portrait, so that every run measures the same screen; **on a real phone it does not touch the system** and measures the phone as it is. It writes the 330 MB file into the app's own folder, which the uninstall at the end removes. **At the end it sends the app Home (a real background) and reads the memory again after 10 s**; a real phone has its own lines (by `Build.DEVICE`; the design bound until a phone has a measured worst), and a half-cut picture in `DamagedPicture` may throw or draw on a real phone, both are accepted.
**The design bound of both processes at their peak is 550 MB + 120 bytes x the display's pixels** (`MemoryBound`; tk-2add137dbcec; it was a fixed 750 MB): Android's own texture cache takes 48 bytes a display pixel and the window's 3 buffers 12, doubled for GPU drivers that count about twice. That gives 720 x 1600: 681 MB, 1200 x 1920: 813 MB, 1080 x 2400: 846 MB, 1224 x 2720: 931 MB and 2560 x 1600: 1,018 MB (1 MB = 1,024 KB, as `meminfo`). The failure message and the report's "the bound of that peak" line show the sum.

**Cannot run in a lab (5 classes, 5 tests): `host`.** `KillScenario`, `EndToEndKill`, `InkKill`, `FlowPlaceKill`, `RecoveredCopyKill` are started by `scripts\android\kill-scenarios.ps1` with arguments and an `adb`; without the arguments each skips itself ("started by the host script"), so they are harmless in a lab and are left out of every suite.

A few tests have **time or memory limits that were set on our emulators** (`BinderBudget`, `PageTextBudget`, `HangDumpIdleBound`; `EngineInstrumentedTest.firstPageTime` only prints a time). They may fail on a slow or small real phone for a reason that is not a bug: look at the number before you look at the code.

### The five suites (one FTL call each)

A Test Lab run stops after 45 minutes on a real device, and our whole set is longer, so the classes are cut into five suites of about 150 to 290 tests (`-Suite core|viewer|annotate|screens-1|screens-2|all`):

- **core** (38 classes, 271 tests): the engine, files, signing, budgets, other file types. AnnotationCore 25, AuthorName 21, BinderBudget 8, DamagedPicture 1, DocumentOpen 10, EditPipeline 16, Engine 14, EngineRobustness 3, EngineSmoke 5, FontCheck 2, FormsEngine 11, HangDumpIdleBound 10, Integration 6, InterFont 9, JournalOpen 5, LastLineOfDefence 2, MemoryBudget 2, MuPdfWorkerGuard 2, OpenLock 1, OtherFormatsOpen 1, OtherSampleMaker 1, OtherTypes 14, PageTextBudget 5, PageTextOrder 9, PickerRequests 17, RenderCost 2, ResolverTargetIo 3, RestoreAfterLateSettle 2, SaveACopyOfRepairedFile 3, SaveButtonReachable 1, ScriptsAndRepair 6, SessionInvalidation 1, SignatureAppearance 19, Signing 23, SigningRealTouch 3, SigningSettings 6, StaleWaiter 1, WriteMeasurement 1.
- **viewer** (23 classes, 211 tests): pages, zoom, search, selection, folds and windows. ContentsAndLinks* 21, FoldContinuity** 1, FreePan 9, HandlesRound3RealTouch* 7, LastPageClearOfPill 1, PageFlash 1, PageNavigation* 22, PageOverlay* 12, PageStillUnderStroke 4, RecoveredCopyRebuild 14, ScrubberDrag* 14, Search 18, SearchEngine 10, SearchSelectRealTouch 2, Selection 12, SelectionBand 2, SelectionHandlesIntermittentRealTouch 11, SelectionHandlesRealTouch 5, TestToolsSelf 6, Viewer 7, ViewerWindowChange 1, Windows** 11, Zoom 20.
- **annotate** (14 classes, 153 tests): AnnotateCompactHeight** 1, AnnotateMode 37, AnnotateOverlayTouch 8, AnnotateRealTouch 4, AnnotateToolBar 13, CopyCardCancel 1, FormsRealTouch 18, HighlightUi 2, Ink 40, InkHold 2, InkTakes 5, PenAndHandlesRealTouch 3, ToolOptions 15, ToolOptionsRealTouch 4.
- **screens-1** (21 classes, 273 tests): AccessibilityAuditM7a** 19, AccessibilityAuditM7b 46, AccessibilityAuditM7bRealScreens** 3, AccessibilityChecksAreLive 1, AnimationsOnM7b** 2, AnimationsRemovedM7b** 3, ControlsClearOfSystemBars** 11, FindFileRefusalRealTouch* 2, HeldSaveStatusLine 3, HelpRealTouch* 6, HelpScreens 21, Home 52, HomeRealTouch* 5, HomeScreen 25, HomeScreenM6b 9, LaunchRules 4, LoadingCards 6, Opening* 28, OpeningControlsClearOfBars** 14, OtherTypesOpening 4, StatusBarLook* 9.
- **screens-2** (23 classes, 289 tests): AuthorNameRealTouch** 5, FormsScreen 11, KeepScreenOn 10, OtherTypesScreens* 18, PageFailed 3, ReadOnlyNote 2, RecoveryM6b 57, RecoveryM6bRealTouch* 5, RecoveryM6c 9, RecoveryM6cRealTouch* 2, RecoveryScreens 46, ReloadingBanner 1, Settings 15, SettingsRealTouch* 8, SettingsScreen 35, Share 18, ShareRealTouch* 8, ShareSheetScreen 18, SkippedTestsLeaveThePhone** 1, StoreScreenshots** 9, StylusSetting 4, TalkBackFlowsM7b 3, TitleBarWatch 1.

**Why the fold tests matter and are skipped.** `FoldContinuity`, `Windows`, `PageOverlay`'s fold test and `HandlesRound3`'s half-open test are the ones that fold the phone. On a real Galaxy Z Fold they are exactly what we would like to see, but they must not run unattended in a shared lab. They run on our emulators (`pdf-fold`, `pdf-flip`); on a real foldable the same ground is covered by the manual checklist (section 7).

## 3. Running on Firebase Test Lab

**What you need (the operator does these; the script does none of them):** a Firebase project with Test Lab enabled and billing as the plan needs (the price and the daily quota of real devices are the human's to check: **a real run can cost money**), and `gcloud` signed in with `gcloud auth login` and a project chosen with `gcloud config set project <id>`. **Nothing of this is in the repository**: no project id, bucket or key. The script calls gcloud through the team's wrapper (`tools\gcloud.ps1`, the default of `-Gcloud`; the PATH's `gcloud` where the wrapper is not there), which keeps the sign-in in `tools\gcloud-config`, outside the repository. The operator gives the **project id at run time, with `-Project <id>`**.

```powershell
# what is there to run on (Test Lab's own list)
gcloud firebase test android models list
gcloud firebase test android versions list

# see the commands first: nothing is built, uploaded or called
scripts\testlab-run.ps1 -DryRun -Suite all   # the default matrix, scripts\testlab-devices.txt

# one suite on two devices (a real call: the operator runs it)
scripts\testlab-run.ps1 -Suite viewer -Device 'model=<MODEL_ID>,version=<API>','model=<MODEL_ID>,version=<API>'

# the shrunk build that the operator's phone gets (R8), instead of the debug build
scripts\testlab-run.ps1 -BuildType phoneTest -Suite core -Device 'model=tokay,version=36,locale=en,orientation=portrait'

# Robo: the app is crawled by Test Lab, with no tests
scripts\testlab-run.ps1 -Type robo -Device 'model=h8q,version=37,locale=en,orientation=portrait' -GcloudArgs '--no-record-video','--format=json' -DryRun
```

The script (`-DryRun` is also spelled `--dry-run`, and `--type robo` is understood):

1. builds the debug app and test APKs (`gradlew assembleDebug assembleDebugAndroidTest`; `-BuildType phoneTest` builds the shrunk pair with `-PfoldmarkTestedBuildType=phoneTest`) unless `-NoBuild`; (the same pair on a local emulator: `scripts\android\run-instrumented.ps1 -AppPackage com.tworabbitssoftware.foldmark.phonetest -DebugApk app\build\outputs\apk\phoneTest\app-phoneTest.apk -TestApk app\build\outputs\apk\androidTest\phoneTest\app-phoneTest-androidTest.apk -Tests <a class>`; without `-AppPackage` the script installs and instruments the debug package);
2. for each suite makes one `gcloud firebase test android run --type instrumentation --app ... --test ... --test-targets "class <full name>,class ..." --device ... --timeout 40m --num-flaky-test-attempts 0 --results-dir foldmark-<suite>-<time>`;
3. takes the project and the results bucket from `-Project` and `-ResultsBucket` only if given (otherwise from the operator's own `gcloud config`), and any other flag from `-GcloudArgs` (for example `--no-record-video`); `-DirectoriesToPull /sdcard/...` names device folders to copy back; `-Gcloud <path>` names another gcloud command.

The exit code is the first non-zero code of a call: 10 = a test failed, 18 = a model and version that do not exist together, 20 = Test Lab's own failure.

**Choices made, and why.** No orchestrator and no retries by default: our tests were written to run in one process in a fixed order (what one leaves behind is there for the next, as in our gate), and a retry would hide a flake that we want to see. Use `-UseOrchestrator` or `-NumFlakyTestAttempts` to try the other way. The `--test-targets` form (`class A,class B`) is read from the gcloud reference and **not yet tried**: if Test Lab refuses it, `-GcloudArgs` and `-Class` let the operator pass the form it wants.

## 4. The default matrix

Real phones that Test Lab lists, **the low end first**. They are in `scripts\testlab-devices.txt`, which the script uses when no `-Device` or `-DeviceFile` is given; one per line, `model=<MODEL_ID>,version=<API>[,locale=en][,orientation=portrait]`, everything after `#` is a comment:

| # | Phone | Model id and API | Why |
|---|---|---|---|
| 1 | **Samsung Galaxy S9** | `starlte`, 29 | **an older phone first** (Foldmark is made for older phones too): **Android 10** (our minimum), from 2018, 4 GB. It replaced the Galaxy A10 (`a10`/29), which Test Lab lists with 32-bit ABIs only (`armeabi`, `armeabi-v7a`): it cannot install our arm64-v8a APK. Check `supportedAbis` (`models list --format=json`) before putting a phone here |
| 2 | **Pixel 9** | `tokay`, 36 | the platform's own behaviour, on the newest Android of the list (our target is 36) |
| 3 | **Samsung Galaxy Z Fold8** | `h8q`, 37 | our user's phone is a fold: a Samsung foldable, the likeliest to differ from our emulators (the lead's Robo crawl of APK 35 ran here: **Passed**) |
| 4 | **Samsung Galaxy Z Flip6** | `b6q`, 34 | the other Samsung shape: a flip, and an older Android |
| 5 | **Pixel 9 Pro Fold** | `comet`, 36 | a Google foldable (the open fold is a wide window: the Contents side panel) |
| 6 | **Samsung Galaxy Tab S10+** | `gts10pwifi`, 36 | a tablet: a wide window, no fold |

There are no Honor devices in Test Lab. The ids come from Test Lab's own list (`gcloud firebase test android models list`), which changes: if a run says that a model and version do not exist together (exit code 18), look the list up again.

**A run on all six is six device-runs for each suite** (the five suites are 30). Look at the price and the daily quota of real devices before a big run (a real run can cost money: the human decides). A first run: `-Suite core` on #1 and #2 (the likeliest to show what is wrong with the tests themselves, not with the devices; #1 also runs `MemoryBudget`, the memory test), then the other suites there, then the folds.

## 5. Robo

`-Type robo` lets Test Lab crawl the app on its own for 5 minutes (`--timeout 5m`). It is cheap and finds crashes at start-up and on the Home, Settings, Help and Share screens. **It cannot open a document by itself:** the file picker is the system's, and Robo has no document to choose, so it will not see the viewer. A Robo script (`-RoboScript crawl.json`) can guide it; none is written yet.

A Robo crawl that has been run for real (by the lead, on the Z Fold8, APK 35, **Passed**) used `--device model=h8q,version=37,locale=en,orientation=portrait --timeout 5m --results-history-name foldmark-robo --no-record-video --format=json`. The script adds the same `--results-history-name foldmark-robo` by itself (`-HistoryName` changes it); `-GcloudArgs '--no-record-video','--format=json'` adds the other two.

**Test Lab is deprecated.** Its reference says it will be shut down on **30 September 2027**, with Google Cloud's Developer Device Platform as the successor. The script stays on `gcloud firebase test` for now; when the successor is to be used, `scripts\testlab-run.ps1` is the one file to change (the suites, the classes and the skip rule do not depend on the lab).

## 6. After a run

- Test Lab keeps the results in its bucket (and in the Firebase console): the instrumentation output, the video, the logcat. Read **the skipped tests** first: the five `host` classes are not in a suite, and at least 64 tests of the guarded classes will say "an emulator only: ..." (section 1). A skip with any other reason is a surprise.
- The tests read the app's own log lines (`FOLDMARK-...`) with `logcat -d`: a normal app on a real phone sees only its own lines, which is all they need.
- A test that fails on one device only: look at the device's model, the Android version and the screen size first (all are in the results).

## 7. Manual check on the Samsung Remote Test Lab (10 to 15 minutes)

The lab gives one real Samsung phone in a browser. **Low end first, because Foldmark is made for older phones too** (the first store claim is "works on older phones"): book, in this order, a **Galaxy A04, A05, A06, A07 or A08** (720p, little memory), then an **A13 or A14**, then a **Galaxy Z Fold8 (or Fold7)**, then a **Z Flip7 (or Flip6)**. The web client has a **Folding** button (folded, unfolded, Flex Mode) and a Rotate button: they are what steps 7, 9, 10 and 11 below use. Install the **phoneTest** build (`gradlew assemblePhoneTest`; the file is under `app\build\outputs\apk\phoneTest\`): it is what the operator's phone gets, with the label "Foldmark (test)" and the package **`com.tworabbitssoftware.foldmark.phonetest`** (start it with `adb shell am start -W -n com.tworabbitssoftware.foldmark.phonetest/com.tworabbitssoftware.foldmark.MainActivity`, or tap its icon). **At the end of the session remove what you put on the phone**: `adb uninstall com.tworabbitssoftware.foldmark.phonetest`, and delete the sample files you pushed (`adb shell rm -f /sdcard/Download/<name>`; from Git Bash with `MSYS_NO_PATHCONV=1`), so that nothing of ours stays on Samsung's phone. Put the sample files in the phone's **Downloads** first (the lab's file upload, or a download link in the phone's browser) and open them with taps: **Open file, the system picker, Downloads** (a `file://` link is not readable by the app, as it should be). The files, none of them in the repository:

- **a PDF with several pages and some text** (any; sample text with place names, not people);
- **a password PDF**: from a plain PDF, `tools\qpdf\bin\qpdf.exe --encrypt Cuprija Cuprija 256 -- plain.pdf password.pdf` (the password is `Cuprija`);
- **an EPUB** with a few chapters, and **a picture** (PNG or JPEG).

Write down at the start: the phone's model, the Android version, the One UI version. Take a screenshot of anything odd. Do the steps in order, with the phone **closed (cover screen) or open as each step says**; the steps for a fold are on the Z Fold, the steps for a flip on the Z Flip.

| # | Do | It should |
|---|---|---|
| 1 | **Open a PDF** from the Home screen (Open a file, choose the PDF) | the first page appears and is readable; the page number is shown |
| 2 | **Zoom**: pinch out on the page, drag it around, pinch back | the page stays sharp after a second, keeps its place, no flicker; at normal size it fits the width |
| 3 | **Search**: open search, type a word that is on the page | the hits are marked, the count is shown, Next goes to the next hit |
| 4 | **Select and copy**: long-press a word, drag a handle, tap Copy, paste it into the search box | the selection follows your finger, the menu is next to it and not over the words you are choosing, the pasted text is right |
| 5 | **Annotate**: enter annotate mode, choose Highlight, drag across a line; choose Pen and draw a short line; tap Undo; tap Done; Save | the highlight and the pen line appear where you touched; Undo takes the last one away; Done brings the reading screen back at the same place; Save finishes without an error message |
| 6 | **Contents then a mark**: open Contents (a side panel on the open Fold, a sheet on the Flip), close it, then **tap a highlighted word** | the page stays where it was; the tap on a mark only shows or hides the bars: **no menu opens at another word** (this was the bug of APKs 33 and 34: on an open fold a tap landed up to 12% off the finger) |
| 7 | **Fold, unfold and Flex Mode in the middle of a stroke** (Fold or Flip; the Folding button): draw a long pen stroke and, **with the finger down, press Folded, Unfolded or Flex Mode**; then do it again between two strokes | no crash; the stroke made so far is kept, as the app is meant to do when the window changes under a finger (not lost, not a stray line); the document is open at the same place and the same page after the fold |
| 8 | **A password PDF**: open it; type a wrong password; then the right one | a password box opens; the wrong one gives a note, the field is cleared and the cursor stays in it; the right one opens the file |
| 9 | **An EPUB and a picture**: open each; for the EPUB, fold or unfold; for the picture, zoom | the EPUB's text re-flows to the new width and **you are on the same words**; the picture opens and zooms |
| 10 | **Sideways**: turn the phone to landscape and back (the Rotate button), in a PDF and in the Home screen | the page keeps its place, the bars do not cover the page, nothing is cut off at the sides or under the camera hole |
| 11 | **Fold, unfold and Flex Mode while reading** (Fold or Flip): with a PDF open, and then an EPUB, press Folded, Unfolded and Flex Mode, scroll a little in each | the document stays open at the same place; in Flex Mode the page is not drawn across the hinge and nothing is hidden by it; nothing flickers or goes blank |
| 12 | **How it feels on a low-end phone** (an A04 to A08 first): open the big PDF if you have it; scroll fast, then jump to a far page, then zoom in | **write down how the scroll and the first page feel**: how long the first page takes to appear (count seconds), whether the scroll stutters or the page goes blank before it fills, whether the app is stopped by the system. Say "fine", "slow but works", or what went wrong |

Steps 1 to 10 are the 10 to 15 minutes; 11 and 12 are for when there is time (12 matters most on a low-end phone). Note for each step: **passed, failed, or could not do it**, and what you saw. Send the notes with the model and Android version to the lead. A step that "could not be done" because the lab has no fold button or no file upload is itself useful to know.

## 8. Samsung RTL over ADB: our own tests on a real Samsung phone

In a session of the Samsung lab, the side menu's **Remote Debug Bridge** connects the phone over **adb**, so our instrumented tests can run on a real phone and not only by hand. **This has been tried once, by hand, by the lead with the operator, on a Galaxy A05 (SM-A055F, Android 14, 4 GB, 720x1600), 2026-11-29**: the link, the installs and the app's launch worked (the results are below); **our instrumented tests had not been run over it then**. Later the same week (2026-12-01) others ran `install`, `am instrument`, `dumpsys`, `input`, `screencap`, `logcat` and `wm dismiss-keyguard` over it on a Galaxy Z Fold6 and an A04 without a drop.

### How the link works

1. **The operator reserves the phone** and clicks Remote Debug Bridge, then Connect, in Samsung's web client. That opens in its own window, which a script cannot drive.
2. **Samsung's `rdb.exe`** (from the web client; it is kept in `tools\samsung-rdb`, outside the repository) runs on the computer **with the team's platform-tools first on the `PATH`**: it needs `adb`, and it must be the team's, so that the seats' adb server is not restarted. The phone then shows in `adb devices` as `localhost:<port>`; that is the `-Serial`.
3. **From Git Bash set `MSYS_NO_PATHCONV=1`**, or `/sdcard/...` is rewritten to `C:/Program Files/Git/sdcard/...` and a command silently does something else (that broke the trial's first clean-up). PowerShell does not do this.
4. **A `file://` VIEW intent cannot be read** by the app on that phone (no storage permission: that is right). Open files with taps: **Open file, the system picker, Downloads**.

### What Samsung allows and what it drops

Samsung's lab **DROPS THE LINK on the bare words `sh` and `svc` in a command, and on nothing else that anyone found** (the operator then has to press Connect again in the browser; `adb connect` does not restore it). The first list of blocked commands (the trial of 2026-11-29: `content query`, `am force-stop`) came from a session whose link may already have been down; a systematic check by another team on a Galaxy A07 (2026-12-01, agenttalk issue 992; lesson `samsung-rtl-cuts-the-link-on-the-words-sh-and-svc`) found only these two words:

| Dropped the link | Worked |
|---|---|
| a command with the bare word `sh` or `svc` in it: `sh <script>`, `sh -c ...`, `svc power stayon`, even `echo sh` and `echo svc` | `content query`, `am force-stop`, `settings put`, `cmd`, `run-as`, `input keyevent`, `install -r -t`, `push`, `getprop`, `wm`, `dumpsys` (meminfo, gfxinfo, window), `input tap`, `input swipe`, `am instrument`, `exec-out screencap -p`, `am start -W`, `pm list`, `pm uninstall`, `rm -f`, `logcat -d`, `adb disconnect` and `adb connect` again |

So: **never put the word `sh` or `svc` in a command** (no script on the phone, no `sh -c` wrapper, no such word in a path or a `logcat -s` tag; `shell` and `install` are other words and are fine), **one adb call per command**, and when a command seems to cut the link, reconnect and send it again on its own before listing it as blocked (a command sent on a link that is already down fails the same way). After a new kind of command a `getprop` proves the link is still up.

**Not known yet (UNTRIED on Samsung's lab): `pull`** and a `logcat` that streams. `am instrument` (the run of our tests) and `dumpsys window` (the script reads the window in front with it, to wait for a "not responding" box; `-SkipFocusCheck` leaves it out) worked on the Z Fold6 and the A04. So: **no script on the phone, one adb call for one command, and try ONE small class first** (`-Tests OpenLockTest`, one test) before a suite. If the first call drops the link, nothing else of ours is to be tried over it: the manual list (section 7) is the way.

### The script

`scripts\android\run-on-real-device.ps1` (it is not `run-instrumented.ps1`, which is for our emulators: it starts and stops them, takes the slot lock, turns the animations off, resets the display and the navigation mode, and may use `adb root`):

```powershell
# in a shell where `adb` is the team's, after Connect in the web client
adb devices                                                      # the serial: localhost:<port>
.\gradlew.bat assembleDebug assembleDebugAndroidTest             # the script does not build
scripts\android\run-on-real-device.ps1 -Serial localhost:<port> -DryRun                      # the plan; no adb is called
scripts\android\run-on-real-device.ps1 -Serial localhost:<port> -Tests OpenLockTest          # ONE small test first
scripts\android\run-on-real-device.ps1 -Serial localhost:<port> -Suite all                   # then the device-safe set
scripts\android\run-on-real-device.ps1 -Serial localhost:<port> -Tests MemoryBudgetInstrumentedTest   # the memory test alone
scripts\android\run-on-real-device.ps1 -Serial localhost:<port> -Suite core -BigFile C:\path\big-1000p-100mb.pdf   # the engine tests with the big file
```

**Fixed 2026-12-01 (it stopped with exit 5 "did not answer the question which packages it has" on a lab phone that had no Foldmark on it):** the question's answer was an EMPTY list, and the script's function returned that empty array as it was, which PowerShell turns into `$null`, "no answer", so every phone that did not already have the app was refused (and, at the end, "COULD NOT CHECK" would have been said for a clean phone). It was not the slow link and not the exit code. The function now hands back the empty list as an empty list, judges the answer by its text (`package:` lines; an error text or a timeout is "no answer"; an empty answer is an empty list only when the phone then answers a `getprop`), and waits 90 s for it (an install over the lab's link took 100 s). The dry cases try each of these with made-up answers.

**In order:** refuses an emulator serial, and again after the first `getprop` by what the phone says about itself (`ro.hardware` `ranchu` or `goldfish`, or `ro.kernel.qemu` 1), so that an emulator reached over `adb connect` is not taken for a phone; checks that the phone is listed and ready; **reads** (never writes) the model, the Android version and the memory (`getprop`, `dumpsys meminfo`); **refuses if the app or its test APK is already on the phone**, or if the phone cannot be asked (the uninstall at the end would delete somebody's data; the Samsung phone's own `...foldmark.phonetest` is another package and is never touched); pushes the big file if one is given; installs the debug app and the test APK; **before each step wakes and unlocks the screen** (`input keyevent KEYCODE_WAKEUP` and `wm dismiss-keyguard`: lab phones sleep and lock fast, and a swipe may not unlock; lesson `remote-lab-phones-need-wake-unlock-and-display-ids`); waits up to 2 minutes (a look every 10 s) for a system "not responding" box to clear; **checks that a touch reaches the phone** (it presses Home first, so that no full-screen app is in front, then one `input tap 1 1` at the corner of the status bar, then `dumpsys input`: it says "accepted" when the tap was taken and a touch screen is listed, "unclear" or "failed"; it cannot see what the tap did, and it never stops the run); **reads the rotation** (`settings get system accelerometer_rotation` and `user_rotation`), **locks the phone to portrait for the run** (both put to 0) and **puts both back at the very end**, also after a failure: after the uninstall, in a try of its own, so that nothing it does can stop the uninstall; with `-KeepRotation` leaving it alone and a value that is not a number leaving it alone; runs `am instrument` with the classes of the suites (`scripts\testlab-classes.txt`) and asks every 30 s whether the phone still answers (about 3 minutes of silence ends the run as VOID, exit 7); reads the phone's log once (`logcat -d`); and **at the end, always, even after a failure: uninstalls the test APK and the app, removes the big file, and asks the phone what is left**. It says "left on the phone: nothing" only when the phone answered with an empty list; if the link dropped it says **"COULD NOT CHECK"** and prints the three commands to run by hand when the link is back, and exits non-zero. The files the tests left (screenshots, PDFs) are pulled only with `-PullEvidence`, because `pull` is not known to be allowed.

**What it does NOT do, because the phone is not ours** (steps of `run-instrumented.ps1` that are skipped here; a dry test, `scripts\quality\real-device-run-cases.ps1`, fails if the script ever contains one of them): no emulator start or stop and no slot lock; no `adb root`; **no `settings put` except the two rotation values it puts back** (the animation scales are left as they are: if a test is flaky with animations on, turn them off by hand in Developer options during the session); no `wm size` or `wm density`; no navigation overlay; no fold state; no `logcat -c`; no reboot, wipe or `pm clear`; **and no string of the script holds the bare word `sh` or `svc`** (the dry test scans for them, and for the plan the script prints).

**What the tests themselves do there:** the tests that would change the phone (section 1) skip themselves with the reason, and `SystemBarsEnvironment` writes nothing. So a run on a real phone ends "OK" with **at least 64 skipped**; read the skips in `instrument.txt`, as in section 6.

### What to run on a low-end phone

An A04 to A08 first. After the one small test: the whole device-safe set (`-Suite all`), which includes **`MemoryBudgetInstrumentedTest`** (a 330 MB file of big pictures and a 1,000-page file, memory sampled; it writes its own 330 MB into the app's folder, which the uninstall removes) and the engine tests that open a big file. Those look for `/data/local/tmp/big-1000p-100mb.pdf` and use a small stand-in when it is not there: `-BigFile` pushes the operator's own 100 MB, 1,000-page PDF there (it is not in the repository) and removes it at the end. The 330 MB file of the spikes (`big-1500p-330mb.pdf`) is not a file of any test. `WriteMeasurement` needs its big file in the app's own folder and is skipped on a real phone. Also do step 12 of the manual list (how the scroll and the first page feel).

### What the trial measured (the APK's phoneTest build, not our tests)

A 178-page text PDF (741 KB) on the Galaxy A05, opened through the picker:

- **Launch** (warm): 225 ms. **The first page was shown within 1 s** of picking the file.
- **Slow scroll** (15 swipes): 562 frames, **16.6% janky**, median 32 ms, p90 48 ms, p99 73 ms.
- **Fast flings** to page 141: 410 frames, **8.0% janky**, median 22 ms, p90 36 ms, p99 48 ms; the text was sharp and nothing was blank.
- **Memory:** 38 MB (PSS) at Home; **120 to 126 MB** after scrolling (graphics 63, native 33, Java 9).
- **No crash and no ANR.** The app was uninstalled and the files deleted afterwards.

These are the numbers to compare with on the next low-end phone.

**If the session ends or the link drops in the middle:** the script's end tries to uninstall, and if the phone does not answer it says so and exits non-zero. Then, when the link is back (`adb disconnect`, `adb connect`), uninstall by hand: `adb -s <serial> uninstall com.tworabbitssoftware.foldmark.test`, then `adb -s <serial> uninstall com.tworabbitssoftware.foldmark`. **Nobody runs the real script in the lab except the lead, in the operator's browser session; the dry test and the trial above are all that has been done.**

## 9. What may go wrong on a real phone (not yet known)

- **The shell commands inside a test** (`input tap`, `dumpsys`, `settings get`) run through `UiAutomation` with the shell's identity. That works on a normal instrumented run; a lab or a Samsung build may refuse some of them. A refusal shows as a failure in the classes of the real-touch kind (`...RealTouch...`, `Zoom`, `Annotate`), all at once.
- **Edge gestures:** a real phone's back gesture is wider than our emulators' (a drag that starts at the very edge is taken by the system: see the lesson on the stylus drag from the left edge). Tests start their drags away from the edge; a Samsung may differ.
- **Time and memory limits** (section 2).
- **Samsung's own pop-ups** (a "Samsung Keyboard" tip, a "battery" box) in front of the app: a dialog in front makes real touches go nowhere; the `run-instrumented.ps1` wait for "not responding" boxes does not apply to a lab.
- **The device list changes:** a model that is not there any more (exit code 18) or a Samsung that is replaced; look the list up again (section 4).

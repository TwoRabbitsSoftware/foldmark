# 9. Non-functional requirements

Quality targets. Numbers are **ESTIMATE** unless they cite a source, and every ESTIMATE is
measured in the spike or later with Macrobenchmark [P §7.4]. Budgets cited from [P §7.4] are
builder-2's own proposals (marked ESTIMATE in the memo). Google Play's own "bad behaviour"
thresholds (Android vitals) are treated as hard limits. For memory, Google says apps over the
thresholds may see store visibility impact from February 2027 [P §7.2].

**Where we measure.** The team emulators are `pdf-phone`, `pdf-fold` and `pdf-flip` (Android 17,
API 37) [P §2.9], `pdf-phone-api29` (Android 10, the decided minimum) and `pdf-phone-api34`
(Android 14); the list is in `docs/testing/emulators.md`. `pdf-flip` has no cover screen. The PDF checkers `tools\qpdf` and `tools\poppler` are available.

- **Memory (NFR-20 to NFR-23) and reliability (NFR-30 to NFR-33)** can be measured on the
  emulators now. builder-2's spike B1 runs the memory test on a 2 GB emulator.
- **Absolute speed numbers (NFR-01 to NFR-13) are UNVERIFIED UNTIL HARDWARE** (OD-21). An x86_64
  emulator on a shared computer says little about a real phone. **Emulator subset that runs
  now:** the same measurements on the emulator, used **only as a comparison** between builds and
  between engines (A1 and A2), never as pass or fail.
- **Ink latency (NFR-08)** needs a real stylus device; there is no emulator subset for it (F-84).
- Battery (NFR-24) needs a real device.
- **Real device available:** the operator's **Honor Magic V5** (book-style foldable), with the
  operator's help over USB debugging (OD-21). Speed, memory and battery can be measured on it
  before the first public release. It is a flagship phone, so it does not stand in for the
  mid-range phone the targets assume (ESTIMATE). There is still no stylus and no flip phone.

**Test documents** (one definition, matching builder-1's shared spike set under
`spikes/testdata/` on branch `spike/engine`, not on this branch): Small (10 pages, about 1 MB); Typical (80 pages, about 10 MB); **Large
(1,000 pages, about 100 MB)**; **Heavy (over 300 MB**, high-resolution scans); Form (6 pages,
about 60 fields); Broken set (a broken cross-reference table, a truncated file, and more, up to
at least 50 damaged files); plus the set's password, restricted, already-annotated, CJK and
signature-field files [E §7].

## Speed

| ID | Requirement | Target |
|---|---|---|
| NFR-01 | App start, not running, to home shown | Under 1.0 s (ESTIMATE). Play's bad-behaviour lines: cold start 5 s or more, warm 2 s, hot 1.5 s [P §7.2] |
| NFR-02 | Typical file, app running: first page sharp | Under 1.0 s (ESTIMATE) |
| NFR-03 | Typical file from another app, app not running | Under 2.0 s (ESTIMATE) |
| NFR-04 | Large or Heavy file: first page | About 2 s (cold) for Large (builder-2's budget is for a 500-page, 100 MB file [P §7.4]; applied to our 1,000-page, 100 MB Large file as an ESTIMATE); under 3 s for Heavy (ESTIMATE). This assumes the engine reads a seekable original without copying first ([technical-approach.md](technical-approach.md) §5, SPIKE P10). Never more than the visible pages plus one neighbour decoded at full resolution [P §7.4] |
| NFR-05 | Scroll and zoom smoothness | 60 frames per second on a mid-range phone, no frame over 32 ms in the macrobenchmark [P §7.4]; **on a phone with a faster screen, its faster rate while anything moves, where the phone allows it (NFR-14)** |
| NFR-06 | After scrolling stops, visible pages sharp | Within 300 ms for Typical, 800 ms for Heavy (ESTIMATE) |
| NFR-07 | After a zoom ends, the zoomed area sharp | Within 500 ms (ESTIMATE) |
| NFR-08 | Ink latency, from touch to line | Under 25 ms with front-buffer drawing (ESTIMATE; front-buffer drawing on API 29+ [P §6.3]); never over 50 ms |
| NFR-09 | Search on Large | First result under 1 s, whole document under 30 s (ESTIMATE) |
| NFR-10 | Save Typical with 50 annotations | Under 2 s (ESTIMATE) |
| NFR-11 | Save Large with a few annotations | Under 5 s when an incremental save is possible [E S28] (ESTIMATE) |
| NFR-12 | Fold or unfold | Same page and position, content back within about 0.5 s, no document reload [P §7.4] |
| NFR-13 | Any tap gives visible feedback | Within 100 ms (ESTIMATE) |
| NFR-14 | **The screen's refresh rate: smooth while anything moves, low at rest** (cycle refresh-rate, `tk-24537834d7a6` and `tk-41ad641f12fa`; the operator's report of 2026-12-07 from an Honor Magic V5 in its dynamic mode: Foldmark at 60 Hz where other apps reach 90 Hz; the operator's rule: a still page may drop low, anything that moves is as smooth as the phone allows) | **While anything in the app moves, Foldmark asks for the highest refresh rate of the screen it is on; at rest it asks for nothing**, so a still page may drop to the phone's lowest rate (60 Hz, or down to 1 Hz on an LTPO screen), which is good for the battery (NFR-24). **"Anything that moves"** means: every scroll and fling in every screen, **Settings first**, then Home and Recent files, Help, the long menus, the sheets and the dialogs; the pages' drag, fling, pinch zoom and free pan; a page turn or a jump's scroll (Go to page, Contents, a link, the scrubber); a pen, highlighter or eraser stroke (lower ink latency, NFR-08); and the app's own animations. **One place for the whole app** (no per-screen code): a window-level request, the activity window's `preferredRefreshRate` (`WindowManager.LayoutParams`, Android 10 and later), **set by an input** (rq-ef25c0e4b5bb): **on the first touch down** of a finger or pen (later moves that change position keep it, so the window's relayout happens before a drag or a stroke really moves, and a resting thumb's still moves don't count); a key, or a mouse-wheel or scroll event (`ACTION_SCROLL`; a pen's hover doesn't count); an accessibility scroll action; or a Compose scroll or fling reported in any of the app's windows, from **every scroll container and lazy list, through one `LocalOverscrollFactory` at the app's root that wraps the platform's own overscroll, so its look stays** (sheets, menus and dialogs are windows of their own). Other gestures (the viewer's sideways `scrollable`, drags, free pan, zoom, ink) and programmatic scrolls are caught by the touch and the frames. **Consecutive frames drawn by the window keep it on only within about 2 s (ESTIMATE) of the last input**: enough for a fling's run-out, a jump's scroll and a sheet's opening. **An endless animation (an indeterminate progress bar, a spinner) never keeps the request on by itself.** It is **set back to 0 about 0.5 s (ESTIMATE) after the last input or counted frame**, so it changes at most twice per gesture. **On Android 15 and later**, if the measurement shows that the window's request loses to Android's own per-view votes, the same controller also gives Compose's `Modifier.preferredFrameRate(<that rate>)` (compose-ui 1.9 and later) to the root content of each window while it moves, and `Default` at rest. **If it shows that a sheet's or a menu's scroll doesn't get the rate**, the controller also sets the same `preferredRefreshRate` on that window's own `LayoutParams` (a dialog through its `Window`, a popup through `WindowManager.updateViewLayout` on its root view), on every version from Android 10. **Built for the menus** (`tk-dba565736472`, before the store build): each menu's window gets the same request while it is shown. The sheets are not wired: on a real phone their scroll took the rate of the activity window's request. **"Highest"** is the largest `Display.Mode.getRefreshRate()` among the modes of **the display the window is on now**, with that mode's width and height, read at each request: folded and open are different screens with their own modes (06), and a fold or an unfold during a gesture takes the new screen's rate. **The frames must keep up** (`tk-264b9cbe25ff`): a high rate only looks smooth if each frame is ready in time. Android guesses the rate of an app that asks for nothing from how often it draws (a layer that draws at 60 fps is treated as 60 Hz content); our request skips that guess, but a frame that misses its turn still shows as a stutter. **Target (ESTIMATE):** during a page fling on a Typical file and a Settings fling, on a mid-range 120 Hz phone, the median frame within 8.3 ms (`FrameMetrics` `TOTAL_DURATION`) and at most 5 % of frames over their deadline; at 90 Hz, 11.1 ms. Measured by the same probe as the rate. **Never declared a game:** the manifest sets no `appCategory="game"` and no `isGame` (Honor's MagicOS holds such apps at 60 Hz and ignores their requests unless they are on its own list). **Limits:** never above the person's own limit: Android caps an app's request at the user's peak rate, and a 60 Hz choice, battery saver and heat limits win over it. **No new permission, no reflection, no hidden API.** **Not reachable:** phone makers' own rules (cycle refresh-rate's brand table, `tk-7db5d33ad275`). The automatic modes of several makers hold apps they don't list at 60 or 90 Hz whatever the app asks: Honor's "Dynamic" (a touch boost, then 60 Hz), Xiaomi's "Default" (a list kept by Xiaomi; "text reading" is a named 60 Hz case), OnePlus, OPPO and realme (an allow list), vivo, Transsion, Motorola, Nothing's "Dynamic" (other makers' apps at about 90 Hz) and Huawei's "Smart" (reported). Their "High" modes, and the per-app lists where they exist (Honor, Xiaomi's "Custom", realme's "Manage apps"), are the person's to choose. A Pixel ships with Smooth Display off (60 Hz) on recent models, and Samsung's "Standard" is 60 Hz: the person's choice, which wins. No maker publishes a way for an ordinary app to join its list, and **no vendor SDK is used**. There Foldmark gets what the phone allows. **Help says so** (`tk-5fc3277694cf`, the lead's call): the read topic (S-09, "Read and find your way") gets a fifth item, "Smooth scrolling" (`help_read_5_h`, `help_read_5`): "If scrolling looks less smooth than in other apps, your phone may be choosing each app's refresh rate itself. In your phone's display settings, choose the highest refresh rate (often called High), or raise Foldmark in the phone's list of apps if it has one. Foldmark only asks for a high rate while something moves, but on some phones the highest setting keeps the whole screen fast and uses more battery." No maker's name and no menu path: they change with each update. It ships with this requirement's build, since its third sentence is true only from then. **Checked on a real 90 or 120 Hz phone** (no emulator has more than one rate), on the probe's phones of as many brands as the test labs allow (builder-3), and on the operator's Honor Magic V5, folded and open: the rate while each kind of motion runs, its return to the phone's resting rate within about 2 s of rest, never above 60 Hz when the person chose 60 Hz, and **the request at 0 from about 3 s after the last input while the "Checking the saved file…" line shows over a still page** (an endless animation alone; an instrumented check). **A diagnostic line, "Refresh request: 120 Hz" or "Refresh request: off"**, driven by the controller's own state, tells "the phone holds Foldmark" (request on, the phone's overlay at 60) from "Foldmark's request is off" (request off while something moves). **It shows only when an instrumented test asks** (`RefreshRateInstrumentedTest`): the testers' APK showed it for the operator's checks, and **no longer does** (the operator's request of 2026-12-10, `tk-a845cd9dfafa`; the refresh-rate question it served closed on 2026-12-08). **It is never in the store build (AAB)**: the release build compiles an empty function, and the bundle script refuses the words. The operator's steps that read it (`docs/testing/refresh-rate-operator.md`) are retired |

## Memory, battery, size and storage

| ID | Requirement | Target |
|---|---|---|
| NFR-20 | Bitmap cache while the page view is visible | About 4 full screens: about 42 MB on a closed phone, about 72 MB on an open fold; hard cap 128 MB, lower on low-memory devices [P §7.4]. **KEPT** in spike B1 on `pdf-phone` with a 330 MB file: at most 38.5 MB, one tile over the 37.5 MB cap just before the oldest tile is evicted [SP Test 2] |
| NFR-29 | MuPDF's own native cache (decoded images and fonts), **separate from the picture cache** | **Start near 100 MB (ESTIMATE)**, enforced by the app: once a second, if native memory outside the picture cache is above the cap, ask MuPDF to shrink its store. Uncapped it reached about 333 MB of native memory; capped at 96 MB, the total peak fell from 244 MB to 166 MB [SP Test 2]. The right number needs a real phone |
| NFR-21 | Memory must not grow with the pages viewed | Tile caches only. Never a full page at print resolution (an A4 page at 300 dpi is 34.8 MB) [P §7.1] |
| NFR-22 | No out-of-memory crash with any test document, and stay under Play's memory lines | Foreground memory under Play's thresholds, for example 2.00 GB on 4 GB devices; bitmap memory under 200 MB in the background [P §7.2]. Measured on a 2 GB emulator: no out-of-memory error; about 90 MB with a document open, 160 to 250 MB under heavy use, about 92 MB after going to the background [SP Test 2][SP meaning]. Android 17 adds per-app memory limits on more devices over time, and an app over its limit is closed [P §7.2]. Respond to the memory-budget signals where available. **How the background figure is judged** (the lead's day 7 decision, built into `MemoryBudgetInstrumentedTest`): the app is sent Home and, after the "UI hidden" trim, read again once it has **settled** (about 10 s after the trim); what counts is **the app's native and graphics memory, less the renderer's purgeable GPU cache where the phone reports it** (the renderer drops that by itself when the phone needs the memory), **within 200 MB**, and **with the engine's native memory added, both processes together within 200 MB on a real phone with no measured line of its own** (a measured phone, and each emulator, has its own, which can be tighter: the Galaxy A04's is 110 MB). On a real phone with no measured line of its own the engine's peak line is 200 MB (`houji`, the Xiaomi 14 of Test Lab, 250 MB); a measured phone has its own (the Galaxy Z Fold6 500 MB) |
| NFR-23 | In the background | Release all tile caches on `TRIM_MEMORY_UI_HIDDEN`; keep only the document handle and a few MB of thumbnails [P §7.4] |
| NFR-24 | Battery: one hour of reading Typical | The app's share under 3% (ESTIMATE). No work when the page is still, except finishing rendering |
| NFR-25 | Download size | Under 30 MB per device type (ESTIMATE). **Measured:** MuPDF adds about 10.9 MB per ABI to the installed app (arm64-v8a) and about 5.5 MB to the download; the lead accepts it. Only arm64-v8a and x86_64 are shipped [SE §7]. The two fonts A3 measured (Dancing Script, Open Sans) add about 0.42 MB [SE §A3.4]; **The bundled fonts are exactly these: Inter (the UI font), Open Sans, Dancing Script, Caveat and Homemade Apple.** That list is **the target at release** (cycle 51): until a font's file is in the app, the licence screen doesn't list it (F-87). Inter comes with WO-26; the other four with WO-22. Link addresses use the phone's own monospace font, so no monospace font is bundled (the lead's decision, design round 4). Caveat's and Homemade Apple's subsets add about 16 and 15 KB to a file (P14); Inter, Caveat and Homemade Apple are not measured for the app's size; no CJK font in the first release (it would add about 5.9 MB compressed) |
| NFR-26 | Caches on disk | Under 200 MB (ESTIMATE), cleared by the app and by Android when space is low. Working copies, pending saves and kept originals (F-36) are **not** caches: they are counted separately, shown in Settings, and need free space of about **twice the file size** while saving over it: the pending new version plus a backup of the original (ESTIMATE; the backup comes from the save design B1 proved [SP Test 3]) (the "Low storage" state in 04) |
| NFR-27 | Saving a large file | Streamed; the whole PDF is never held twice in memory [P §7.4] |
| NFR-28 | 16 KB memory pages | Every native library 16 KB-aligned, required from our **first upload**: 16 KB support is required for new apps and updates that target API 35 or later from 2025-11-01 ([Google's blog, 2025-05-08](https://android-developers.googleblog.com/2025/05/prepare-play-apps-for-devices-with-16kb-page-size.html)), and updates without it cannot be released after 2027-02-01 [P §5.3] |

## Reliability

| ID | Requirement | Target |
|---|---|---|
| NFR-30 | No change ever lost: after any kill, every change older than 2 s (ESTIMATE) is recoverable | Must (F-72) |
| NFR-31 | A save never loses the new version: until the copy over the original is confirmed, the complete new version stays in private storage, and an interrupted save is offered again (D-17). Between a kill during the copy and the next start the original can be half-written, because there is no atomic replace through the system picker [P §4.4]; only Save a copy has no such window. **KEPT** in B1 with a fake provider on Android 10 and 17 [SP Test 3]; real providers UNKNOWN | Must (F-70) |
| NFR-32 | No crash or hang on the broken set | Must (F-05). A1: no crash on the password, restricted, broken-index and truncated files [SE §6]; the full set of 50 is not run yet |
| NFR-33 | Saved files pass the independent checks: `qpdf --check` is clean; Poppler (`pdftoppm`) draws our annotations and form values; `qpdf --json` shows form values; Chrome on the emulator shows them if present. Adobe Acrobat Reader and other apps are not checked until a device is available (OD-21) | Must [E §5]; M2 and M3 KEPT [SE §3][SE §4] |
| NFR-34 | Crash and ANR rates | Under Play's lines: user-perceived crash rate 1.09% overall (8% per phone model), ANR rate 0.47% [P §7.2] |

## Privacy

- **Nothing leaves the phone.** No account, no analytics, no crash-reporting service, no ads, no
  server of ours (A-04). The app is free (operator, 2026-11-12), and the spec plans no ads.
- **No internet permission at all** (DECIDED, OD-07, operator 2026-11-12), which proves it. Links go to the
  browser; cloud files come through the system picker, whose cloud app downloads them.
- Crash and ANR rates come from Google Play's own Android vitals [P §7.2], with nothing sent by
  the app (ESTIMATE: vitals data is collected by the system, not the app).
- Stored only in private storage: recent files, positions, bookmarks, settings, signatures,
  working copies, journals, caches. All removed on uninstall (a known, accepted limit for
  pending saves, INV-1 in technical-approach §5); each has a clear action in S-06, except that
  a pending save can't be cleared until it is resolved. Pending saves, backups and journals are
  kept in the app's files folder, never in its cache folder, so Android's low-storage clean-up
  can't remove them (ESTIMATE: Android clears only cache folders).
- **Saved signatures** are excluded from phone backups, with no extra lock (DECIDED by the operator, 2026-11-12, recorded in design round 2).
  How to exclude them, and whether to exclude drafts and working copies too and encrypt drafts
  of protected documents, is not covered by the research (OPEN A-26, OD-27).
- **Recent searches** are stored on the phone per file and cleared with Clear recent files
  (F-30).
- The author name for annotations is blank by default and never taken from an account.
- No document text in notifications or logs.
- **No private paths in saved files.** Fonts embedded by the app are renamed before saving, so
  no app folder path is written into a user's PDF [SE §A3.4].

## Security

- **The engine runs in its own process.** PDFs are untrusted, and Android's own docs recommend an
  isolated process for them [E §5][E S4] ([technical-approach.md](technical-approach.md) §4).
- **No scripts.** PDF JavaScript is never run (SPIKE M9 for MuPDF). Form calculations do not work,
  and the user is told (F-50).
- **No automatic actions.** No opening of attachments, launching of apps, submitting of forms or
  loading of web content. Web links need confirmation (D-06) while "Ask before opening web links" is on (the default); mail and phone links always do (F-15, cycle 50).
- **Only `content://` from other apps** (F-02): `file://` and other schemes are refused, so no
  other app can make Foldmark read its own private files. **Debug builds only:** the instrumented
  tests may pass a `content://` address of the debug test provider in a test-only extra; it is
  never read in the `test` or `release` build types, and the scheme rule applies to it too.
  **Once Foldmark has its own `FileProvider`** (Share), an address with Foldmark's own provider
  authority coming from another app is refused too (cycle 13).
- **No uncaught error closes the app:** every engine failure becomes a session state, and an
  app-scope exception handler is the last line ([technical-approach.md](technical-approach.md)
  §4).
- **Passwords** are never stored or logged.
- **Author restrictions** are followed by default (OD-08).
- **The engine is kept up to date.** MuPDF releases monthly [E S29]; we pin each version and update
  it regularly.
- **Permissions:** none for storage, and never "all files access" [P §4.5]. No internet (OD-07).
  No camera until F-67.
- **Supply chain:** pin library versions and checksums (builder-1's suggestion [E §8]).

## Offline use

- Every feature in every tier works with no network, except opening the source-code link (F-87),
  cloud apps' own downloads, and links passed to the browser.
- Help and licences are inside the app.

## Compatibility

- **Minimum Android 10 (API 29)**, reaching **96.6% of Android devices by Statcounter's measure (web traffic, phones and tablets)** (Statcounter, October 2026 data, page updated 2026-11-03, read 2026-12-01 via apilevels.com; re-checked for M8, rq-b123a705d105)
  [P §5.1][P §5.2] (OD-06). The earlier 93.9% came from another source.
- **Target API 36** at launch, and **API 37 before August 2027** [P §5.3].
- **Fully resizable**, with no orientation locks. Required in practice from target 36 on screens
  600 dp and wider [P §2.7].
- **Engine rendering quality** (fonts, transparency, CJK and right-to-left page text) is not
  measured; MuPDF's own claim is marketing (OPEN A-06, SPIKE M2, M7) [E §8].
- The app's own interface is English-only until F-90 (OD-13).

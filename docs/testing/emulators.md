# The team's emulators

The instrumented tests run on these AVDs (in `tools\avd`, through `scripts\android\run-instrumented.ps1`, read-only by default). All seven are x86_64 Google APIs images with 2 GB of memory.

| AVD | Android | Device profile | Screen | What it is for |
|---|---|---|---|---|
| `pdf-phone` | 17 (API 37) | Pixel 10 | 1080 x 2424, 420 dpi | the main phone |
| `pdf-fold` | 17 (API 37) | Pixel 10 Pro Fold | 2076 x 2152, 390 dpi | a book-style foldable |
| `pdf-flip` | 17 (API 37) | 6.7 in foldable | 1080 x 2636, 480 dpi | a flip phone (no outer cover screen) |
| `pdf-phone-api29` | 10 (API 29) | Pixel 4 | 1080 x 2280, 440 dpi | the oldest Android the app supports |
| `pdf-phone-api34` | 14 (API 34) | Pixel 4 | 1080 x 2280, 440 dpi | Android 14, the version of the Galaxy A04 (tk-25b25158485c) |
| `pdf-phone-360` | 17 (API 37) | Pixel 10, with its own screen | 1080 x 2400, 480 dpi (360 x 800 dp) | the narrow phone: 360 dp is one of the most common Android widths, and day 3 of the cloud lab found faults there that our 392 to 411 dp emulators never show (tk-46bc4415fb74) |
| `pdf-pixelfold` | 14 (API 34) | the Pixel Fold's inner screen | 1840 x 2208, 420 dpi (700 x 841 dp) | the window of the real Pixel Fold (Test Lab `felix`): Medium by Medium, between our `pdf-phone` (compact) and `pdf-fold` (851 x 882 dp). Day 5 of the cloud lab found five failures there (tk-f08ad7ba2924) |

**The shared settings** are the same on every AVD and are checked by the run script at the start and the end of each run: "Don't keep activities" off (`always_finish_activities` 0), gesture navigation, the rotation and auto-rotate as saved, and no display size or density override.
`pdf-phone-api34` was created on 2026-12-03; "Don't keep activities" was unset in its new image and was set to 0 once with a writable start (tk-ae236818f2aa), as on the other AVDs.
`pdf-phone-360` was created on 2026-12-04 from `pdf-phone`'s settings with a native 1080 x 2400 screen at 480 dpi (not a `wm` override, which the run script refuses); its shared settings were set once with a writable start (tk-9fa667066159).
`pdf-pixelfold` was created on 2026-12-06 from `pdf-phone-api34`'s settings with a native 1840 x 2208 screen at 420 dpi (not a `wm` override; the same Android 14 as the real Pixel Fold's) (tk-f08ad7ba2924). It has no hinge: it is the unfolded inner screen only. Its device name is `pixel_4`, the base AVD's: with the name `pixel_fold` the emulator exited at once, with no message. Its files are a copy of `pdf-phone-api34`'s (a new AVD cannot start read-only: it has no data image yet), so its shared settings were already right.
On `pdf-pixelfold` the 3-button overlay does not switch the taskbar: the launcher (which draws the taskbar) crashes at once when it switches (Launcher3's hotseat sum divides by zero at this size), and stopping the launcher after the switch did not bring the bar in (checked once, 2026-12-07, tk-77b19f4bd66c). `SystemBarsEnvironment` therefore skips a 3-button test on a window 600 dp wide or more when the bar never shows, saying why; a run of `ControlsClearOfSystemBarsTest` there ends VOID by the script's launcher rule, with the other tests of the class counted.

**What the emulators cannot show: the allocator of a low-memory phone.** Every emulator here runs Android's scudo allocator (the engine's memory is in `[anon:scudo:*]` regions). Low-memory Android builds, such as the Galaxy A04's, run jemalloc (`[anon:libc_malloc]`), which keeps freed memory while a process is idle (tk-25b25158485c). The allocator is chosen when Android is built, so no emulator setting changes it. `MemoryBudgetInstrumentedTest` writes the allocator of the phone it ran on in its steady-state line.

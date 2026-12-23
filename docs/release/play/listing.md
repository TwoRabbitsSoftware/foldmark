<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
# Google Play store listing: draft

**What this is:** the words and pictures people see on Foldmark's page in Google Play. You paste them
into Play Console, under **Grow users → Store presence → Main store listing**.

Every claim below was checked against the app on `main` at the time of writing (see "How the claims
were checked" at the end). **Lines marked "coming" must stay out of the listing until that feature is
merged and released.**

## App name (max 30 characters)

**Foldmark: PDF reader & markup** (29 characters)

A shorter choice is plain **Foldmark** (8). Play doesn't allow words like "best", "free" or "#1" in
the name, and this name has none.

## Short description (max 80 characters)

**Read, mark up and sign PDFs. Free and open source, with no ads or tracking.** (75 characters)

## Full description (max 4000 characters)

> Foldmark is a small, free, open-source PDF reader and editor for Android: under 10 MB to download, no internet access, and it runs on 64-bit phones with Android 10 and newer. Read, search, highlight, underline, draw, sign and fill in forms.
>
> Open a PDF from Foldmark itself, from your email or from your file manager, and read it the way you like: zoom, jump through the contents, go to a page, and come back to where you were. Search the whole document and see the matches marked on each page. Select text to copy it. For reading in the dark, switch the pages to Dim or Night; your file doesn't change. You can also keep the screen on while you read.
>
> Mark up as you read:
> • Highlight, underline or strike out text, or mark it with a squiggly line.
> • Draw with your finger or a stylus, with a pen or a highlighter pen, and erase a stroke at a touch.
> • Undo and redo your changes.
> • Sign a document with a drawn or a typed signature.
> • Fill in PDF forms: text fields, check boxes, radio buttons and lists.
>
> Your work is safe. Your changes are kept on the phone as you make them, so your work comes back if the phone restarts or the app is closed. Save into the original file, or save a copy in your Downloads folder or a place you pick, and Foldmark checks the saved file before it tells you it is saved. A file opened from another app can be kept on your phone the same way.
>
> Works well on foldables and tablets too: the tools sit beside the page on a big screen, and your place stays put when you fold or turn the phone.
>
> More than PDF. E-books without copy protection (EPUB, FB2, MOBI), text and Markdown files, web pages saved as files, Word, Excel and PowerPoint files, comic archives and pictures open to read only. Office files are shown with an approximate layout. Save a copy keeps any of them on your phone, unchanged.
>
> Private by design:
> • No internet access at all: the app has no permission to use the internet, so it cannot send anything over the internet.
> • No account, no ads, no tracking, no analytics, no subscriptions.
> • Your files, settings and drafts stay on your phone.
>
> Lightweight and open:
> • Under 10 MB to download.
> • Works on Android 10 and newer (64-bit phones).
> • Free, with no paid features.
> • Open source under the GNU Affero General Public License 3.0 or later. The source code is at https://github.com/TwoRabbitsSoftware/foldmark
>
> Foldmark uses MuPDF to read documents.
>
> Made by Two Rabbits Software.

About 2,400 characters, well under 4,000.

**Before you paste it, check these:**
- **The source link** must work **before the first closed-test build reaches testers**: everyone who receives the app must be able to get its source, for that version (AGPL section 6; OD-18, OD-20). Tag the commit each test build is made from.
- **"64-bit phones"** must still be true of the release build: only arm64-v8a and x86_64 are shipped.
- **The permissions:** check the release bundle's own merged manifest before upload (`bundletool dump manifest`, or `check.ps1`'s manifest step on the release variant). A library can add a permission there. The claims table below was checked on M8's bundle `foldmark-0.9.0-1-c01c5c67.aab`, again on the vc1 bundle `foldmark-0.9.0-1-82d9a735.aab` (the vc1 release review rq-86b91d7749ad), again on the vc2 bundle `foldmark-0.9.1-2-5f8ad3f0.aab` (the vc2 release review rq-2db2d1c27809), and again on the vc3 bundle `foldmark-0.9.2-3-4fcd378c.aab` (the vc3 release review rq-079daa9e2a25), and on the vc4 bundle `foldmark-0.9.3-4-9062313f.aab` (the vc4 release review rq-ef6546d38d01); check again for every new bundle.
- **"Under 10 MB to download"** was measured again on the vc3 bundle `foldmark-0.9.2-3-4fcd378c.aab` (8,996,317 bytes, just under 9 MB, on a 64-bit phone; the vc3 release review rq-079daa9e2a25; vc2's bundle `foldmark-0.9.1-2-5f8ad3f0.aab`: 8,991,924 bytes, rq-2db2d1c27809; vc1's bundle `foldmark-0.9.0-1-82d9a735.aab`: 8,994,338 bytes, rq-86b91d7749ad). The vc4 bundle `foldmark-0.9.3-4-9062313f.aab` measured 9,027,664 bytes (the vc4 release review rq-ef6546d38d01). Measure again if a bundle grows (`bundletool get-size total`).
- **Dim and Night:** keep that sentence only if the release build has the "Page colours" setting
  (F-20, night reading). Never say that photos keep their colours in Night, and don't name Sepia or
  "Keep pictures natural": those come later (v1).
- **The other file types:** keep the paragraph only if the release build still opens them. The listing names no language, because letters come from the phone's own fonts.

## Coming: not in the listing yet

| Feature | Why not yet | Add when |
|---|---|---|
| Printing, page organising, notes, shapes, text boxes | Planned for v1, not built | Their release |
| Covering text, and redaction | Planned for v2, not built | Their release |
| Sepia pages, and photos kept natural in Night | Planned for v1 (F-20), not built yet | Their release |

**Never claim:** "fast on old phones" or "any phone" (OD-33: speed on a low-end phone is not measured,
and 32-bit phones can't install it), "every language", or "secure" or "encrypted" storage.

## Screenshots

**What Play asks for:** at least 2 phone screenshots (up to 8), PNG or JPEG, each side between 320
and 3840 px, with the long side no more than twice the short side. Tablet shots (7" and 10") are
optional but help on large screens. Take them from a release-like build with clean sample files: a
place name, never a person's name, in any document.

**Phone (portrait), in this order:**
1. **Reading:** a PDF page at Fit width, with the page pill and the top bar showing.
2. **Highlighting:** annotate mode with a yellow highlight over a sentence, and the tool row visible.
3. **Drawing:** a pen stroke (red) and a highlighter-pen stroke on a page.
4. **Signing:** a drawn signature placed on a document.
5. **Search:** a word searched, with the matches marked and "3 of 12".
6. **Home:** the recent files, with page pictures, and one EPUB with its badge.
7. **Your work is safe:** the save status "Saved just now", or the recover dialog after a restart.
8. **Reading in the dark (optional):** a text page in **Night** (light text on a dark page), with a
   yellow highlight still showing. Use a page of text, not a photo: Night shows photos in a PDF like
   negatives. `StoreScreenshotsInstrumentedTest` doesn't take this shot yet: a `phone-08-night` test
   is still to be added.

**Open foldable or tablet (landscape), optional but recommended:** these go in Play's tablet
screenshots (7-inch or 10-inch), not with the phone shots.
1. The open fold in book posture: the page on one half, Contents on the other.
2. Annotate mode on the open fold, with the tool rail beside the page.

**Optional captions** (short, on a plain band above each shot): "Read anywhere", "Highlight and
underline", "Draw with a pen or stylus", "Sign documents", "Search every page", "Your files stay on your
phone", "Light on older phones", "Read in the dark".

## Feature graphic (1024 × 500 px)

**What it is:** the banner at the top of the listing, also used in promotions. Keep important things
away from the edges, because Play may crop them.

**Draft:**
- **The background:** the chosen icon's background colour, as a flat field with a soft lighter
  gradient toward the right.
- **On the left third:** the chosen icon's foreground mark, large (about 300 px tall), without its
  mask.
- **On the right two thirds:** a phone, or an open foldable, at a slight angle, showing a PDF page
  with a yellow highlight and a short pen stroke.
- **Text, optional:** at most one line, "Read and mark up PDFs", in the app's UI font (Inter).
  - Never "free", "best" or a price.
  - No small print.

## Also needed on the listing page

- **App icon (512 × 512 PNG):** made from the icon concept the operator chooses (`docs/design/icon/`).
- **Category:** Productivity.
- **Contact details:** the email address `tworabbitssoftware@outlook.com` (required), and optionally
  the website, which can be the source repository (`https://github.com/TwoRabbitsSoftware/foldmark`).
- **Privacy policy URL:** `https://tworabbitssoftware.github.io/foldmark/privacy.html` (the published `privacy-policy.md`; paste exactly this address).

## How the claims were checked (on `main` `aee978e6` and its bundle `foldmark-0.9.0-1-c01c5c67.aab`, the M8 release review rq-b123a705d105; again on the vc1 bundle `foldmark-0.9.0-1-82d9a735.aab`, the vc1 release review rq-86b91d7749ad; again on the vc2 bundle `foldmark-0.9.1-2-5f8ad3f0.aab`, the vc2 release review rq-2db2d1c27809; and again on the vc3 bundle `foldmark-0.9.2-3-4fcd378c.aab`, the vc3 release review rq-079daa9e2a25; and on the vc4 bundle `foldmark-0.9.3-4-9062313f.aab`, the vc4 release review rq-ef6546d38d01)

**On the vc4 bundle** `foldmark-0.9.3-4-9062313f.aab` (0.9.3, the vc4 release review rq-ef6546d38d01): its manifest differs from vc3's by the version (versionCode 4, versionName 0.9.3) **and by Look up's `<queries>` entry** (an intent for `android.intent.action.PROCESS_TEXT` with `text/plain`, so Android lets the app see which apps take text; it is not a permission and adds none). The bundle is built and was checked in that review, and its size is in the row "Under 10 MB to download".

**On the vc3 bundle** (rq-079daa9e2a25): the manifest is vc2's with only the version changed (versionCode 3, versionName 0.9.2); the same permissions (no `INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK` or `AD_ID`); the size below: 8,996,317 bytes to download, against vc2's 8,991,924, so still under 10 MB. So every row below still holds; the size row gives vc3's figure and keeps the earlier ones as history.

**On the vc2 bundle** (rq-2db2d1c27809, checks 1, 3 and 5): the manifest is vc1's with only the version changed (versionCode 2, versionName 0.9.1); the same permissions (no internet access, no `WAKE_LOCK`); the libraries, resources, assets and licences identical to vc1's; the size below. So every row below still holds.

**On the vc1 bundle** (rq-86b91d7749ad, checks 1, 3 and 5 to 7): the permissions (no internet access), the libraries (no ads, tracking or billing), the manifest (the same as M8's), Android 10 and newer, 64-bit only, the size, and Dim, Night, Keep screen on (no `WAKE_LOCK`), Save a copy and forms in the build. The rows below keep M8's and vc1's checks as history.

| Claim | Where it was checked |
|---|---|
| No internet access | **The bundle:** `aapt2 dump permissions` and `bundletool dump manifest` show only AndroidX Core's own-package `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (a signature permission that only the app itself holds, not one a person is asked for): no `INTERNET`, no `ACCESS_NETWORK_STATE`, no `AD_ID`. Also `app/src/main/AndroidManifest.xml` has no `uses-permission`, `ManifestMatchesFormatsTest`, and `check.ps1` fails a build with `INTERNET` or `ACCESS_NETWORK_STATE` (OD-33) |
| No ads, tracking, analytics or crash reporting | **The bundle's** `assets/licenses/libraries.txt`: 97 libraries, 96 Apache-licensed AndroidX and Kotlin libraries plus MuPDF (AGPL); no Firebase, Play Services, Crashlytics, Sentry, ads, analytics or billing |
| Free, no subscriptions | No billing library; OD-02 |
| Open source, AGPL-3.0-or-later | `LICENSE`; the SPDX headers |
| Android 10 and newer | **The bundle's** manifest: `minSdkVersion 29`, `targetSdkVersion 36`; installed from the bundle on the Android 10 emulator, it started and opened a PDF |
| 64-bit phones | The bundle holds only `arm64-v8a` and `x86_64` libraries |
| Under 10 MB to download | **vc4: 9,027,664 bytes** on a 64-bit phone (arm64-v8a, API 29 (Android 10), 420 dpi; 9,026,468 to 9,251,220 bytes over every Android version, processor and language), `bundletool get-size total` on the vc4 bundle `foldmark-0.9.3-4-9062313f.aab` (the vc4 release review rq-ef6546d38d01); the line below is vc3's. `bundletool get-size total` on the vc3 bundle `foldmark-0.9.2-3-4fcd378c.aab` (the vc3 release review rq-079daa9e2a25): **8,996,317 bytes** on a 64-bit phone (arm64-v8a, API 29 (Android 10), 420 dpi) (vc2's bundle `foldmark-0.9.1-2-5f8ad3f0.aab`, rq-2db2d1c27809: 8,991,924 bytes, 8,990,729 to 9,215,476 bytes over every Android version, ABI and language; vc1's bundle `foldmark-0.9.0-1-82d9a735.aab`, rq-86b91d7749ad: 8,994,338 bytes, 8.99 to 9.22 MB; M8's bundle: 8,918,595 bytes). Play's own figure may differ a little; installed, the app takes more (its native library is stored uncompressed) |
| Files stay on the phone | No internet permission; `allowBackup="false"`, and `data_extraction_rules.xml` and `backup_rules.xml` exclude everything from cloud backup and device transfer |
| Foldables and tablets: the tools beside the page on a big screen; the place kept on a fold or a turn | Merged in `aee978e6`: annotate mode's tool rail beside the page on a wide window (04, S-03), and the place and the work kept through a fold, an unfold or a turn (06; `FoldContinuityInstrumentedTest`). Only these two are claimed: nothing is said of a half-folded posture |
| Dim or Night pages for reading in the dark; the file doesn't change | Merged in `36eef4ec` (F-20's Dim and Night, moved into vc1 by the operator on 2026-12-06), after `aee978e6`: **this row isn't on M8's bundle `foldmark-0.9.0-1-c01c5c67.aab`**; it was checked on the vc1 bundle `foldmark-0.9.0-1-82d9a735.aab` (rq-86b91d7749ad: the Page colours setting, Normal, Dim and Night, is in the build). Checked against F-20: display only; the file never changes; Night inverts photos in a PDF, so no claim about photos |
| Save a copy in Downloads or a picked place, for every file type; a file from another app kept on the phone | **Not on `aee978e6`:** Save a copy (F-71, cycle keep-a-copy) merged in `a6df8cd6` and round 2 `ffcce122`; checked against the code of the 2c trial `b40a0f03` (tk-69391345fcd9): Downloads is written through the media store (`data/files/DownloadsStore.kt`, `MediaStore.Downloads`), which needs no permission for the app's own files on Android 10 and later, and no manifest changed since `aee978e6`. Checked on the vc1 bundle `foldmark-0.9.0-1-82d9a735.aab` (rq-86b91d7749ad): its manifest is the same as M8's, with no new permission, and Save a copy is in the build |
| Keep the screen on while you read | **Not on `aee978e6`:** F-99 merged in `7f85033a`: the window's keep-screen-on flag while the viewer shows, no `WAKE_LOCK` (`check.ps1` refuses it). Checked on the vc1 bundle `foldmark-0.9.0-1-82d9a735.aab` (rq-86b91d7749ad): the setting is in the build, and there is no `WAKE_LOCK` |
| Highlight, draw, sign, search, save, recover, other file types | Merged: WO-18 (annotate), WO-20 (ink), WO-22 and WO-23 (signatures), search, WO-2 and WO-3 (save and recover), WO-27 to WO-29 (other file types) |
| Fill in forms | Merged: WO-21 (forms: text fields, check boxes, radio buttons, drop-downs and lists) and its accessibility audit (WO-24 phase B), on `aee978e6`. A list where several choices can be picked: from batch 2e part 2b (K3) the saved file holds the picks and a picture with the picked rows shaded, so other PDF apps show them. The limit left: a list whose saved picture isn't one Foldmark can redraw keeps it, and an app that only draws the picture shows nothing picked there (F-50's limits) |

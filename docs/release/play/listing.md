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

> Foldmark is a free, open-source PDF reader and editor for Android phones, made with folding phones in mind.
>
> Open a PDF from Foldmark itself, from your email or from your file manager, and read it the way you like: zoom, jump through the contents, go to a page, and come back to where you were. Search the whole document and see the matches marked on each page. Select text to copy it.
>
> Mark up as you read:
> • Highlight, underline or strike out text, or mark it with a squiggly line.
> • Draw with your finger or a stylus, with a pen or a highlighter pen, and erase a stroke at a touch.
> • Undo and redo your changes.
> • Sign a document with a drawn or a typed signature.
>
> Your work is safe. Your changes are kept on the phone as you make them, so your work comes back if the phone restarts or the app is closed. Save into the original file, or save a copy, and Foldmark checks the saved file before it tells you it is saved.
>
> Made for folding phones. On an open foldable or a tablet the tools sit in a rail beside the page; half-folded, the page stays on one half and Contents can open on the other; your place and your work stay put when you fold or turn the phone.
>
> More than PDF. E-books without copy protection (EPUB, FB2, MOBI), text and Markdown files, web pages saved as files, Word, Excel and PowerPoint files, comic archives and pictures open to read only. Office files are shown with an approximate layout.
>
> Private by design:
> • No internet access at all: the app has no permission to use the internet, so it cannot send anything over the internet.
> • No account, no ads, no tracking, no analytics, no subscriptions.
> • Your files, settings and drafts stay on your phone.
>
> Lightweight and open:
> • Works on Android 10 and newer (64-bit phones).
> • Free, with no paid features.
> • Open source under the GNU Affero General Public License 3.0 or later. The source code is at https://github.com/TwoRabbitsSoftware/foldmark
>
> Foldmark uses MuPDF to read documents.
>
> Made by Two Rabbits Software.

About 2,000 characters, well under 4,000.

**Before you paste it, check three things:**
- **The source link** must work **before the first closed-test build reaches testers**: everyone who receives the app must be able to get its source, for that version (AGPL section 6; OD-18, OD-20). Tag the commit each test build is made from.
- **"64-bit phones"** must still be true of the release build: only arm64-v8a and x86_64 are shipped.
- **The permissions:** check the release bundle's own merged manifest before upload (`bundletool dump manifest`, or `check.ps1`'s manifest step on the release variant). A library can add a permission there, and the claims table below cites an older debug build.
- **The other file types:** keep the paragraph only if the release build still opens them. The listing names no language, because letters come from the phone's own fonts.

## Coming: not in the listing yet

| Feature | Why not yet | Add when |
|---|---|---|
| **Filling in forms** (text fields, check boxes, choice lists) | WO-21 is not merged: `feature/forms` on `main` holds only its module marker | WO-21 is merged and in the release build. Then add: "• Fill in PDF forms: text fields, check boxes, radio buttons and lists." |
| Printing, page organising, notes, shapes, text boxes | Planned for v1, not built | Their release |
| Covering text, and redaction | Planned for v2, not built | Their release |
| A file size ("under X MB") | OD-33: no size until it is measured on the release build | It is measured |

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

**Open foldable or tablet (landscape), optional but recommended:**
8. The open fold in book posture: the page on one half, Contents on the other.
9. Annotate mode on the open fold, with the tool rail beside the page.

**Optional captions** (short, on a plain band above each shot): "Read anywhere", "Highlight and
underline", "Draw with a pen or stylus", "Sign documents", "Search every page", "Your files stay on your
phone", "Made for folding phones".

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
- **Privacy policy URL:** the published `privacy-policy.md` (see that file).

## How the claims were checked (on `main`, `e7d65cb2`)

| Claim | Where it was checked |
|---|---|
| No internet access | `app/src/main/AndroidManifest.xml` has no `uses-permission`; `ManifestMatchesFormatsTest` ("the manifest asks for no permission"); `check.ps1` fails a build with `INTERNET` or `ACCESS_NETWORK_STATE` (OD-33). An older merged debug manifest (13 Nov) shows only AndroidX's own `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, a signature permission that only the app itself holds, not a user permission |
| No ads, tracking, analytics or crash reporting | `gradle/libs.versions.toml`: only AndroidX, Compose, Kotlin coroutines, MuPDF and test libraries; no Firebase, Play Services, Crashlytics, Sentry, ads or billing |
| Free, no subscriptions | No billing library; OD-02 |
| Open source, AGPL-3.0-or-later | `LICENSE`; the SPDX headers |
| Android 10 and newer | `app/build.gradle.kts`: `minSdk = 29`, `targetSdk = 36` |
| Files stay on the phone | No internet permission; `allowBackup="false"`, and `data_extraction_rules.xml` and `backup_rules.xml` exclude everything from cloud backup and device transfer |
| Highlight, draw, sign, search, save, recover, other file types, foldables | Merged: WO-18 (annotate), WO-20 (ink), WO-22 and WO-23 (signatures), search, WO-2 and WO-3 (save and recover), WO-27 to WO-29 (other file types) |
| Forms: **coming** | `feature/forms` on `main` has only `ModuleMarker.kt` |

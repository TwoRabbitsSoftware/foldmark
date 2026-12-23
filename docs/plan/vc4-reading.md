# 0.9.3 (vc4): own bookmarks, volume keys turn pages, look up or translate

- **What this is:** the build plan for the first closed-test update, 0.9.3, versionCode 4 (cycle
  vc4-reading, `tk-a8898e8a2cd4`). The operator chose its three features on 2026-12-22 from the
  shortlist of 2026-12-02 (`inbox\feature-ideas-20261202.md`, items 7, 4 and 5).
- **Where the rules are:** in the spec itself:
  - F-21 (bookmarks), F-24's "Volume keys turn pages" and F-35 (look up) in `docs/spec/03-features.md`;
  - SH-01, SH-04, SH-07, the new SH-13 and D-19 in `04-screens.md`;
  - the settings in `10-settings.md` and the keys in `07-input.md`.
- **What this page adds:** the split for three builders, the files each one touches, where they
  overlap, the sizes, the Help and Settings texts, and drafts of the public texts. The drafts are
  **not to be published**: the operator approves public texts.

## In plain words

- **Bookmarks:** a reader marks a page from the ⋮ menu and finds it again under Contents, in a new
  Bookmarks tab. Bookmarks can have names. Foldmark keeps them on the phone; the file is never
  changed. **In 0.9.3, PDFs and other files with fixed pages only** (round 2): e-books, Office
  documents and other files whose pages move with the text size get them later.
- **Volume keys:** with a setting turned on, volume down shows the next part of the page or the next
  page, and volume up goes back. The keys keep their usual job during a call, while sound is playing, with
  TalkBack on, and whenever a menu is open or the reader types.
- **Look up:** a new row in the selection card sends the selected words to a dictionary or translator
  app the reader picks. Nothing else leaves the phone, and only when the reader picks an app.
- **The promises all hold:**
  - no internet permission and no new permission (look up adds a `<queries>` entry, which isn't a
    permission);
  - Android 10 and newer, 64-bit only;
  - far under 10 MB (a few kilobytes of code; 0.9.2 is 8,996,317 bytes);
  - saving is untouched: nothing here writes the file.

## Is any of the three wrong or too large? (the challenge)

- **No feature is wrong for this update,** and all three fit together. **Bookmarks is the large one:**
  about **3 builder-days**, not the 1 to 2 of my shortlist. The shortlist didn't count four things:
  - the panel's two tabs;
  - flowing files (EPUB and the like);
  - the page pill's mark;
  - Save a copy and "Delete all bookmarks".

  It also touches the viewer's busiest file, `ViewerScreen.kt`.
- **If 0.9.3 must be smaller,** cut from bookmarks, in this order:
  1. **the pill's mark** (about 0.25 day). The menu row still says whether the page has a bookmark.
  2. **flowing files** (about 0.5 day). For EPUB and the like, the row and the tab would be hidden in
     0.9.3, and Help would say so.

  **Keep "Delete all bookmarks":** it is how a person removes what Foldmark keeps about their reading,
  and the privacy policy's promise ("you can delete...") needs it.
- **My recommendation (round 1):** keep all three as written.
- **The lead's decision (round 2, `tk-16a44c751f58`): both cuts are taken.** The closed test had
  started, so 0.9.3 is the one update, and what isn't merged by the end of 2026-12-26 drops out.
  Bookmarks in 0.9.3 has no pill mark and no flowing files; both are kept as designed in F-21's "After
  0.9.3". "Delete all bookmarks" stays. Bookmarks is now about **2.25 builder-days**.
- **One thing for the release review:** look up adds a `<queries>` entry to the manifest. vc2's and
  vc3's reviews said "the manifest differs only in the version"; vc4's will differ by that entry too.
  That is expected, and it is not a permission.
- **One estimate to prove:** volume keys assume Android catches "both volume keys held" (the
  accessibility shortcut) before the app sees the keys. This is looked at on a real phone, in the
  operator's session. The emulators show only that the second key is left to Android untouched (the
  recorded check on `pdf-phone-api29` and `pdf-phone-api34`): they don't start Android's own chords from
  any key the lab can send. The rule already lets the second key through untouched, so the shortcut has
  a path.

## The split: three builders in parallel

| | F-35 Look up | F-24 Volume keys | F-21 Bookmarks |
|---|---|---|---|
| **Size** (builder-days, plus one review each) | 1 | 1.5 (with the two-emulator check) | 2.25 (round 2: 3 less the two cuts) |
| **New files** | the Look up row and SH-13 in `feature/search` (for example `LookUp.kt`) | the decision and the step in `feature/viewer` (for example `VolumeKeys.kt`) | `BookmarkStore.kt` in `data/store`; `Bookmarks.kt` (the tab and D-19) in `feature/viewer` |
| **Changed: model** | `core/model/.../Selection.kt` (`SelectionActionId.LookUp`, after `SearchForThis`) | - | `core/model/.../DocumentMenu.kt` (`DocumentMenuRowId.Bookmark`, after `Share`) |
| **Changed: session** | - | - | **None in 0.9.3** (round 2: flowing files are cut, so `DocumentSession.kt` isn't touched) |
| **Changed: viewer** | - | `ViewerScreen.kt` (registers the handler while in front, the step on the page list) | `ViewerScreen.kt` (Ctrl+D, the tab's wiring), `Contents.kt` (the two tabs), `ViewerState.kt` (the tab last used); the tab, row and key only for `DocumentKind.Pdf` and `Fixed` |
| **Changed: selection card** | `feature/search/.../SelectionMenu.kt` (`iconOf` must cover the new id; the row) | - | - |
| **Changed: app** | `app/src/main/AndroidManifest.xml` (`<queries>`) | `MainActivity.kt` (`dispatchKeyEvent` offers the volume keys to the viewer's handler), `SettingsData.kt` (`volume_keys`, on only when explicitly "true") | `DocumentMenuRows.kt` (the row), `FoldmarkApp.kt` (the store; copying in `afterCopySaved`/`moveToCopy` when the copy becomes the open document) |
| **Changed: settings** | - | `SettingsModel.kt`, `SettingsScreen.kt`, `strings.xml` (the switch row), `app/.../SettingsHost.kt` | `SettingsModel.kt`, `SettingsScreen.kt`, `strings.xml` ("Delete all bookmarks" and its dialog), `app/.../SettingsHost.kt` |
| **Changed: Help** | `HelpModel.kt`, `strings_help.xml` (`help_read_8`) | `HelpModel.kt`, `strings_help.xml` (`help_read_7`) | `HelpModel.kt`, `strings_help.xml` (`help_read_6`, and the topic's note) |
| **Tests** | F-35's acceptance list; `ManifestMatchesFormatsTest` asserts the `<queries>` entry in the source manifest (the merged one keeps only AndroidX Core's signature permission, `build-release-bundle.ps1`; MINOR-2); a test activity in the androidTest manifest | F-24's list; the decision and the step as unit tests | F-21's list; the store as unit tests |
| **Emulators** | `pdf-phone`, `pdf-phone-360` | `pdf-phone`, `pdf-phone-api29`, `pdf-phone-api34` | `pdf-phone`, `pdf-fold`, `pdf-phone-360` |
| **Not touched** | `RefreshRate.kt` | `RefreshRate.kt` (`keyCounts` stays; the request goes through `LocalRefreshInput`) | the PDF, the working copy, the journals, the save path; `DocumentSession.kt` and `NavigationControls.kt` (round 2) |

## Where two features touch the same file (for ordering the merges)

1. **The Help topic "Read and find your way"** (`HelpModel.kt`, `strings_help.xml`): **all three.**
   The section numbers are given here, so the conflicts are one list line each: `help_read_6`
   Bookmarks (F-21), `help_read_7` volume keys (F-24), `help_read_8` look up (F-35).
2. **Settings** (`SettingsModel.kt`, `SettingsScreen.kt`, `feature/settings` `strings.xml`,
   `app/.../SettingsHost.kt`): **F-24 and F-21.** F-24 adds a switch under Reading; F-21 adds an
   action under Saving and files.
3. **`feature/viewer/.../ViewerScreen.kt`: F-24 and F-21.** F-24 registers its handler and adds the
   page-list step there; its keys come through `MainActivity`, not the viewer's key block. **F-21's
   Ctrl+D goes into the viewer's key block** (the `onPreviewKeyEvent` `when`, `ViewerScreen.kt`
   485-492), with the panel's wiring. The overlap is small, line by line, in a 1,684-line file (NIT-5
   of rq-a9525966841f). 07's Ctrl+B is listed in 07 but isn't in that block today.
4. **No overlap:** `core/model` (two different files), `SelectionMenu.kt` (F-35 only),
   `AndroidManifest.xml` (F-35 only), `MainActivity.kt` (F-24 only), `FoldmarkApp.kt` (F-21 only).

**Merge order: F-35 first, then F-24, then F-21.** Each one shares the least with what is already in.
The largest change rebases last, over both.

## Help and Settings texts (to build; app texts, not store texts)

**Help, "Read and find your way":**
- **The topic's note:** "Contents, bookmarks, Go to page and Back to page".
- **`help_read_6_h` "Bookmarks":** "Tap ⋮ and then Bookmark this page to mark the page you're on. Open
  Contents and choose Bookmarks to see them, jump to one, or rename or remove it. Foldmark keeps your
  bookmarks on this phone. The file itself isn't changed. Bookmarks work in PDFs, XPS files, comics
  (CBZ), SVG files and pictures (Image). E-books (EPUB, FB2, MOBI), text (TXT, MD), web (HTML), Word
  (DOCX), Excel (XLSX), PowerPoint (PPTX), Hancom (HWPX) and other Office files don't have them yet."
  (MINOR-8 of rq-a9525966841f: the reviewer's text, with the names Home's badges show,
  `DocumentFormats.kt`.)
- **`help_read_7_h` "Turn pages with the volume keys":** "Turn on Volume keys turn pages in Settings.
  Volume down then shows the next part of the page, or the next page, and volume up goes back. The keys
  work as usual during a call, while sound is playing, with TalkBack on, and while a menu is open or you
  type."
- **`help_read_8_h` "Look up a word":** "Select words, tap Look up, and pick an app, such as a
  dictionary or a translator. Only the selected words go to that app. If Look up is unavailable,
  install a dictionary or translator app that offers to look up text." (NIT-1 of rq-a9525966841f.)

**Settings:**
- **Reading, "Volume keys turn pages":** "Volume down goes forward and volume up goes back while you
  read. Not during a call, while sound is playing or while TalkBack is on."
- **Saving and files, "Delete all bookmarks":** the line "12 bookmarks in 3 files" ("No bookmarks"
  when there are none, and the row is unavailable). The dialog: "Delete all 12 bookmarks? This can't be
  undone." **Delete** / **Cancel**.

**Other texts in the app** are given in F-21, F-35, SH-13 and D-19.

## Public texts: DRAFTS, NOT TO BE PUBLISHED (the operator approves them)

**Does any public text need a line?**
- **The privacy policy: yes, two lines.**
  - It lists what Foldmark keeps on the phone, and bookmarks are new.
  - It lists what leaves the phone, and look up is new. "Share text", which is already in the app, is
    missing from that list too.
- **Data safety: no change to the answers.** Look up is a transfer the person starts, to an app they
  pick, which Google's own rule leaves out of "sharing" (`data-safety.md`, "How Google counts it").
  One explaining line is drafted below.
- **The listing: no claim changes.** "No internet access" and the permission list still hold. A
  feature line is optional, the operator's call.

**Draft 1, `privacy-policy.md` and `docs/site/privacy.html`, "What stays on your phone":** add the item
"- your bookmarks, if you make any;" after "where you stopped reading". In the closing sentence, after
"delete drafts and signatures", add ", delete your bookmarks". Then add (MINOR-9 of rq-a9525966841f):
"Bookmarks stay when you clear the recent files; delete them with Delete all bookmarks in Settings."
The effective date would change too.

**Draft 2, the same pages, "When something leaves the phone":**
- "**Sharing:** when you share a file or selected text, it goes to the app you pick from Android's
  share menu." (This replaces the current "Sharing" item, which names files only.)
- "**Look up:** when you choose Look up for selected words, only those words go to the app you pick,
  such as a dictionary or a translator."
- "**Links:** when you open a link in a document, a web link opens in your browser, a mail link in
  your mail app, and a phone number in your phone app. The link to Foldmark's source code, in Help
  and about, opens in your browser." (This replaces the current "Links" item, which names the
  browser only.)
- "**Saving to a place you pick:** a copy you save through Android's picker goes to the place you
  choose. If that place belongs to a storage app, such as a cloud drive, that app handles it."

**What else hands data to another app** (round 2, checked in the code at `d2e7fdb7`, the lead's
question; the reviewer hadn't looked). Every `startActivity`, `ACTION_*` intent, `FileProvider` and
activity-result contract in `app` and `feature`:
- **Share a file** (SH-05; `AppShare.kt`, `ACTION_SEND` through Foldmark's `FileProvider`): in today's
  policy.
- **Share text** (SH-07; `SelectionMenu.kt`, `ACTION_SEND` with the selected words): **missing from
  today's policy**; the "Sharing" line above covers it.
- **Links in a document** (`Links.kt`): a web link (`ACTION_VIEW`, the browser), **a mail link
  (`ACTION_SENDTO`, the mail app gets the address) and a phone link (`ACTION_DIAL`, the phone app
  gets the number).** Today's policy says only "it opens in your browser": **a second gap**, which
  the "Links" line above covers.
- **Help and about's source-code link** (`AppHelp.kt`, `ACTION_VIEW` of the repository's address):
  a fixed address, nothing of the person's goes with it; the "Links" line names it.
- **Android's file pickers** (`MainActivity.kt`, `HomeHost.kt`: `OpenDocument` to open,
  `CreateDocument` for Save a copy): opening brings a file in. **Save a copy to a place the person
  picks** hands the file to whatever app serves that place, which may be a cloud drive. Today's
  policy says "or a place you pick" under "Your files", without saying that place may be another
  app; the "Saving to a place you pick" line above says it. (The operator may find this one too
  fine to need a line.)
- **Nothing else:** no mail-to-us link, no feedback form, no analytics, no other intent.
- **Data safety:** all of these are transfers the person starts, to an app they pick, so "no data
  shared" still holds (`data-safety.md`'s own reading of Google's rule).

**Draft 3, `data-safety.md`, under "How Google counts it":** "Look up (0.9.3) hands only the selected
words to the app the person picks, at that moment: a transfer the person starts, so it isn't
sharing."

**Draft 4, the 0.9.3 release notes for testers** (`closed-test.md`, step 6; 237 characters; round 2
adds "in PDFs", since e-books have no bookmarks in 0.9.3): "Adds your own bookmarks in PDFs (⋮
menu, Bookmark this page; find them under Contents), an option to turn pages with
the volume keys (Settings, Reading), and Look up, which sends selected words to a dictionary or
translator app you pick."

**Draft 5, the listing** (optional): a feature line "Bookmarks in PDFs, page turning with the volume keys,
and look up in your own dictionary or translator app."

## The review's findings (rq-a9525966841f, GO for all three; folded in by `tk-8d45b9cf9196`)

The lead accepted every finding as the reviewer wrote it. Where each one went:

| Finding | Feature | Where it is now |
|---|---|---|
| MINOR-1, a guarded app throws `SecurityException` | F-35 | 03 F-35 "How" (only startable activities listed) and "If the app can't be started"; two tests |
| MINOR-2, "no `uses-permission` at all" was untrue | F-35 | 03 F-35 "How" and its manifest test; the Tests row above |
| MINOR-4, where "taken" is remembered | F-24 | 03 F-24 "A press is taken whole", "How"; a unit test |
| MINOR-5, the both-keys expectation | F-24 | 03 F-24 "Both keys together" and the recorded check (what the emulators show; the shortcut and the screenshot chord are looked at on a real phone) |
| MINOR-6, a rename keeps bookmarks only on some storage | F-21 | 03 F-21 "How a file is recognised" |
| MINOR-7, the store keeps no address or name | F-21 | 03 F-21 "Where they are kept"; the store's test |
| MINOR-8, "flowing" is 11 of 16 formats | F-21 | Help `help_read_6` above (the reviewer's text with Home's badge names); draft 4 "in PDFs" (round 2) |
| MINOR-9, the policy must say bookmarks stay | public texts | Draft 1 above |
| MINOR-10, the EPUB test and "every F-98 file type" | F-21 | done in round 2 (`tk-16a44c751f58`): a comic archive; "F-98's fixed-page files" |
| NIT-1, Help 8 with no list | F-35 | `help_read_8` above |
| NIT-2, `queryIntentActivities` flags, the forwarder | F-35 | 03 F-35 "How" |
| NIT-3, "three rows of three" | F-35 | 03 F-35, "on a usual phone, for example" |
| NIT-4, bars, fill mode, flings | F-24 | 03 F-24 "nothing is open over the pages", "What a press does"; a test |
| NIT-5, which part of `ViewerScreen.kt` | plan | "Where two features touch the same file", item 3 |
| NIT-6 (a) to (d), the store's corners | F-21 | 03 F-21 "Limits", "Where they are kept", "Save a copy", "Two windows"; tests |
| The cut leftovers (pill, EPUB, Ctrl+D, SH-01's spoken name) | F-21 | done in round 2 |

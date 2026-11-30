# Other file types (F-98): the samples, the first-step results, the font check and the licences (WO-29, M9c)

A sample file of each format F-98 promises, in `src/main/assets/fixtures/other/`. **Every sample is made by the project** (nothing is copied from outside), with place names only (R5-5):
"Čačak Ćuprija Đurđevdan Šabac Žabalj", and the ASCII line "Cacak Cuprija Durdevdan Sabac Zabalj" that the tests search for (**the known word is `Sabac`**). The text samples hold
both; the pictures hold "Čačak Ćuprija", "Šabac Žabalj" and "Đurđevdan" drawn in them (a picture has no text to search).

## The licence list

| Samples | Source | Licence |
|---|---|---|
| every `sample.*` and `fontcheck.*` file in `fixtures/other/` | made by `generator-other/MakeOtherSamples.java` (this repository), except the two below | the licence of the repository, AGPL-3.0-or-later; nothing third-party in them |
| `sample.pkm`, `sample.jp2`, `sample.j2k` | written by MuPDF 1.28.5 on the phone (`OtherSampleMakerInstrumentedTest`) from `sample.png`; the inputs are kept in `generator-other/from-phone/` (`sample.pkm` as MuPDF wrote it, `sample.raw-j2k` is the codestream that `sample.j2k` is and that `sample.jp2` is wrapped around) | as above: a picture we made, converted by a tool; MuPDF is AGPL-3.0 |
| the letters drawn into the pictures | Java2D's logical font "Dialog" on the Windows host (the team's JDK 21), rasterised into the bitmaps | rendering text into a picture does not redistribute the font; no font file is in the repository |
| **fonts** | **none is bundled by this task** (so `app/src/main/assets/licenses/**` is not touched) | the font check below uses the phone's own fonts |

JPEG XR has no sample because it is **not on F-98's table for v1** (the lead's decision, after the first step found no encoder and no licensed sample); the test's list is F-98's list.

## The samples and what each one proves

First step (the format list's proof): `OtherFormatsOpenInstrumentedTest`. Each sample is opened by MuPDF 1.28.5 of the app (1) **by path, under every extension of F-98's table** (a copy of the
same bytes named `.htm`, `.jpeg`, `.prc` ...), and (2) **from bytes with the MIME type as the magic**; a flowing file is laid out at 360 by 640 points, 12 points per em; the first page must
have a size and draw more than a few non-white pixels; a sample with the known word must find `Sabac` by search. A third open, **by `/proc/self/fd/N` with no name at all** (how the engine opens a PDF today),
is recorded and not asserted.

| Sample | F-98 kind | Extensions opened | Pages (at least, as asserted) | Word |
|---|---|---|---|---|
| `sample.epub` | e-book | `.epub` | 1 | yes |
| `sample.fb2` | e-book | `.fb2` | 1 | yes |
| `sample.mobi` | e-book (hand-made PalmDB + MOBI header, uncompressed) | `.mobi` `.prc` `.pdb` | 1 | yes |
| `sample.txt` | text | `.txt` `.text` `.log` | 1 | yes |
| `sample.md` | text (Markdown, shown formatted) | `.md` | 1 | yes |
| `sample.html`, `sample.xhtml` | text | `.html` `.htm`, `.xhtml` | 1 | yes |
| `sample.docx`, `sample.xlsx`, `sample.pptx`, `sample.hwpx` | Office | `.docx` `.xlsx` `.pptx` `.hwpx` | 1 each (the two pptx slides flow into one page) | yes |
| `sample.xps` | fixed | `.xps` `.oxps` | 1 | yes |
| `sample.cbz`, `sample.cbt` | fixed (comic archives, 2 pages each) | `.cbz`, `.cbt` | 2 | (pictures) |
| `sample.png` `.jpg` `.bmp` `.gif` | image | `.png`, `.jpg` `.jpeg` `.jfif`, `.bmp`, `.gif` | 1 | (pictures) |
| `sample.tiff` | image (**two pages**) | `.tiff` `.tif` | 2 | (picture) |
| `sample.jp2`, `sample.j2k` | JPEG 2000 (the JP2 file, and the raw codestream) | `.jp2` `.jpx`, `.j2k` | 1 | (picture) |
| `sample.psd` | Photoshop (uncompressed RGB, hand-made) | `.psd` | 1 | (picture) |
| `sample.pbm` `.pgm` `.ppm` `.pnm` `.pam` `.pfm` `.pkm` | the PNM family (P4, P5, P6, P3, P7, PF; PKM is MuPDF's CMYK bitmap) | the same | 1 | (pictures) |
| `sample.jb2` | JBIG2 (hand-made: one arithmetic-coded generic region) | `.jb2` `.jbig2` | 1 | (picture) |
| `sample.svg` | SVG | `.svg` | 1 | yes |

## First-step result

**On `pdf-phone`: 31 sample files, 42 opens (every extension of F-98's table): each opens by path and from bytes with its MIME type, draws its first page, and the words are found.** The same on
`pdf-phone-api29` (Android 10; `pdf-fold` was not run: the same MuPDF, nothing in this test depends on the screen). **No format comes off F-98's table because of an open that failed**; JPEG XR is not on the table (the lead's decision), so its absence is not a gap.

What the third open shows (for WO-28): with **no file name** (`/proc/self/fd/N`) **MuPDF recognises every format from its content, except plain text** (`.txt`, `.text`, `.log`: "cannot find
document handler"). A plain text file needs the extension or the MIME type (`text/plain`) passed as the magic. Everything opens from bytes with the MIME type.

## Not proven

- Standalone `.j2k` and `.jbig2` are the same bytes as `.jp2`/`.jb2` for the JBIG2; the other forms of the family (JBIG2 with MMR coding, embedded-stream JBIG2, 16-bit PSD, compressed TIFF and
  PSD, animated GIF) are not tested: one sample per format.
- Real files from other makers (Word, Calibre, Kindle) are not tested; the samples are as simple as the format allows. The layout of Office files is approximate by F-98's own rule.

## The font check

`FontCheckInstrumentedTest`: `fontcheck.html`, `.txt`, `.md` and `.docx` hold the same twelve lines (all place names), laid out by MuPDF of the app (420 by 720 points, 14 points per em) and
drawn; the pictures are `fontcheck-*.png` in the run's evidence. The test checks only that each opens and draws; **which script shows and which shows as boxes was read from the pictures**.

| Script | Line | `pdf-phone` (Android 17) |
|---|---|---|
| Serbian Latin | Čačak Ćuprija Đurđevdan Šabac Žabalj | **shows** (all marks, in every format) |
| Serbian Cyrillic | Чачак Ћуприја Ђурђевдан Шабац Жабаљ | **shows** (the letters Ђ Ћ Љ Њ too) |
| Greek | Αθήνα Θεσσαλονίκη Πάτρα Ηράκλειο Κόρινθος | **shows** (with the accents) |
| Armenian, Georgian | Երևան Գյումրի; თბილისი ბათუმი | **shows** |
| Hebrew, Arabic | ירושלים תל אביב; القاهرة الإسكندرية الجيزة | **shows**, right to left, the Arabic joined |
| Devanagari, Thai | दिल्ली मुंबई जयपुर; กรุงเทพมหานคร เชียงใหม่ | **shows**, with the combining marks |
| Japanese, Korean, Chinese | 東京 京都; 서울 부산; 北京 上海 | **shows** |

**No script showed as boxes on `pdf-phone`.** The reason, from the code and not only from the pictures: MuPDF's Android build installs a loader for the phone's own fonts
(the library holds the path `/system/fonts/` and a `fonts.xml` reader: found in the strings of `libmupdf_java.so` 1.28.5; the pictures are the proof that it works), which is the lead's option 2 for F-98 ("the phone's own fonts"). So **what shows depends on the phone**: the emulators carry the full Noto set.
A phone whose system fonts lack a script (some budget phones, some Android Go builds) would show boxes for it. What the pictures do not show: a script on such a phone (not tested: we have no
such phone), vertical text, and the fonts of the Office samples themselves (a Word file that names a font the phone lacks gets the nearest one: F-98's "approximate layout").

The same twelve lines on `pdf-phone-api29` (Android 10) also show with no box (the picture of the plain-text sample was looked at). Not run: `pdf-fold`.

### The font check finds a missing glyph by itself (the review's NIT-2)

`FontCheckInstrumentedTest.everyLetterOfTheFontCheckHasAGlyphOfItsOwn` draws **every distinct letter** of the font check's lines (`fontcheck.txt`) alone, large, and requires that its picture has ink and **differs from the picture of two letters that no font has** (U+E000, a private-use character, and U+17000, a Tangut one). It first proves the method on those two (blank or equal) and on a Latin and a Greek letter. **What MuPDF 1.28.5 draws for a letter with no glyph is nothing, not a box** (a blank, seen on `pdf-phone`: a "Tangut:" line with nothing after the colon), so the check compares with the reference pictures and with "no ink", which catches a blank and also a `.notdef` box if a phone's font draws one. On `pdf-phone-api29` every letter of the twelve lines has a glyph; the test says which script and which letters would be missing on a phone that lacks a font (`evidence/fontcheck-letters.txt`).

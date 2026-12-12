# Shared test PDFs (spike-engine, owner: builder-1)

THROWAWAY spike data. Every file here is made by the generator in `generator/` (Java + Apache PDFBox 3.0.8,
Apache-2.0). Nothing was copied from outside, so there is no third-party content except one embedded
font subset (see `cjk.pdf`). All files are free to use inside this project.

- Small files: `pdf/` (committed, each well under 5 MB).
- Large files: `large/` (never committed; `.gitignore` excludes the folder). Each seat makes its own copy.
- The generator writes the small files with **no compression and a classic cross-reference table** on
  purpose (easy to damage, easy to read with `qpdf`). The large files are written by a tiny hand-made
  writer that streams to disk.

## How to (re)make the files

From `spikes/testdata/generator/` (uses the team JDK 21 and Gradle wrapper 9.9.1; downloads PDFBox from Maven Central):

```
gradlew generateSmall -PcjkFont=<path to NotoSansJP[wght].ttf>   # writes ../pdf/   (cjk.pdf is skipped without the font)
gradlew generateLarge                                             # writes ../large/ (about 430 MB, takes about 1 minute)
```

Font for `cjk.pdf` (not committed): Noto Sans JP, SIL Open Font Licence 1.1,
`https://github.com/google/fonts/raw/main/ofl/notosansjp/NotoSansJP%5Bwght%5D.ttf`
(9,589,900 bytes, SHA-256 `c2f3b4d463500a2ddcd3849cded1fceeb9fd6d1c32e6cbecd568453ba50fc68f`, fetched 2026-11-12).
Only a subset of the glyphs is embedded. The OFL allows embedding in documents.
You only need the font if you want to rebuild `cjk.pdf`; use the committed copy otherwise.

## Passwords (public test fixtures, not secrets)

| Use | Value |
|---|---|
| User password of `password-user.pdf` | `test-user-pw` |
| Owner password of `password-user.pdf` and `owner-restricted.pdf` | `test-owner-pw` |

## The files

Checks in the last column were run on 2026-11-12 with `tools\qpdf` and `tools\poppler`.

| File | Size | What it tests | How it was made | Checked |
|---|---|---|---|---|
| `pdf/plain-text.pdf` | 2.6 KB | Plain text, 3 pages, search words `needle1`..`needle3`, no links/annotations. Also the base for page-operation tests. | PDFBox, Helvetica, A4 | qpdf --check clean; pdfinfo 3 pages |
| `pdf/plain-text-b.pdf` | 1.7 KB | Second small file for merge/insert tests (2 pages, words `zebra1`, `zebra2`). | PDFBox | clean; 2 pages |
| `pdf/links-outline.pdf` | 5.0 KB | Links and bookmarks: outline with 5 chapters (one child "Section 3.1"); page 1 has a link to page 4 and a web link (`https://example.com/`); page 5 links back to page 1. For "what happens to links and bookmarks" in page operations. | PDFBox `PDDocumentOutline`, `PDAnnotationLink` | clean; 5 pages |
| `pdf/scanned-image.pdf` | 271 KB | One page that is only a JPEG picture of text (no text layer, speckle noise, slight tilt). Search/copy must find nothing. | Java2D image, JPEG q=0.6 | clean; 1 page |
| `pdf/password-user.pdf` | 2.2 KB | User password required (AES-256, revision 6), 2 pages, words `secretpage1/2`. | PDFBox `StandardProtectionPolicy` | `qpdf --check --password=test-user-pw` clean; wrong password rejected |
| `pdf/owner-restricted.pdf` | 2.3 KB | Opens with an empty user password, but the owner forbids print, modify, extract, annotate, form fill and assemble (AES-256). 2 pages. | PDFBox | `qpdf --show-encryption`: print/modify/extract/annotations/forms/assembly "not allowed", accessibility extraction allowed |
| `pdf/copy-restricted.pdf` | 3.4 KB | Opens with an empty user password; the owner forbids only COPYING text (extract for any purpose not allowed), and allows annotating, printing, changing and forms (AES-256). 3 pages (the plain-text sample). The reviewer made it for the WO-18 fix round (Copy of SH-06 on a copy-restricted file that can still be annotated). | qpdf | `qpdf --show-encryption`: extract not allowed, modify annotations allowed; `pdfinfo`: print:yes copy:no change:yes addNotes:yes |
| `pdf/acroform.pdf` | 7.7 KB | Empty AcroForm: text field `fullName`, multi-line `comments`, check box `agree`, radio group `colour` (`red`/`green`/`blue`), drop-down `country` (Serbia, Germany, Japan). Every widget has a drawn box so it shows in any viewer. | PDFBox `PDAcroForm` + hand-made appearance streams | clean; Poppler render shows all widgets |
| `pdf/annotated.pdf` | 5.6 KB | Already annotated: 2 highlights (yellow with a comment, green), a red underline, a sticky note, all with appearance streams; author "Fixture Author". Must survive unchanged. | PDFBox `PDAnnotationHighlight/Underline/Text` + `constructAppearances` | clean; Poppler render shows both highlights, underline and note icon |
| `pdf/annotated-restricted.pdf` | 6.9 KB | F-43 (cycle marks-in-reading): `annotated.pdf` with its four marks, opening with an empty user password, but the owner forbids changing annotations, forms, assembly and anything else (AES-256, owner password `test-owner-pw`). For SH-06 in reading mode on a file whose author does not allow changes. | `qpdf --encrypt "" test-owner-pw 256 --annotate=n --modify=none --form=n --assemble=n -- annotated.pdf annotated-restricted.pdf` (qpdf 12.4.2, 2026-12-03) | `qpdf --check` clean; `--show-encryption`: modify annotations, forms, assembly, other: not allowed |
| `pdf/broken-xref.pdf` | 5.6 KB | Broken cross-reference table: every offset set to zero and `startxref` pointing to 12345. 10 pages, words `damagepage1..10`. | Generator rewrites a valid 10-page file | qpdf reports warnings and recovers 10 pages; Poppler rebuilds it, 10 pages, text found |
| `pdf/truncated.pdf` | 3.4 KB | Cut off: first 60 % of the same 10-page file (no cross-reference table, no trailer). | Generator copies the first 60 % of the bytes | qpdf "succeeded with warnings"; **Poppler cannot open it** (no trailer found) |
| `pdf/cjk.pdf` | 8.1 KB | Japanese and Chinese text with an embedded font subset; search words `日本語` and `中文`; mixed Latin/CJK line. Limit: the font is Noto Sans JP, so **simplified-only characters are not present** (the Chinese line uses forms the font has). Korean is not covered either. | PDFBox `PDType0Font` subset embedding of Noto Sans JP (OFL 1.1) | clean; `pdftotext` returns all lines correctly |
| `pdf/signature-field.pdf` | 2.3 KB | An empty (unsigned) signature field `Signature1` plus a text field `signerName`. No cryptographic signature (not in the MVP). | PDFBox `PDSignatureField` | clean; 1 page |
| `pdf/js-form.pdf` | 5.1 KB | JavaScript must NOT run (spike M9): document open action, page open action, calculate, format, validate and keystroke scripts on a text field, and a button script. Marker words `OPEN-JS-RAN`, `PAGE-JS-RAN`, `CALC-RAN`, `FORMAT-RAN`, `BUTTON-JS-RAN` appear in fields only if a script ran. | `gradlew generateJs` (PDFBox, `JsFixture.java`) | `qpdf --check` clean |
| `pdf/form-fields.pdf` | 5.9 KB | WO-21 (F-50): every kind of field in one file: text `code` (at most 5 characters), multi-line `note`, check box `agree`, radio groups `colour` (red/green/blue, can be switched off) and `size` (small/large, cannot be switched off, `small` chosen), drop-down `country` (export values RS/DE/JP), editable drop-down `city`, multi-select list `towns`, read-only text `ref` (`REF-001`), text `last` at the foot of page 1 (the soft keyboard covers it); page 2: field `section.p2name`. Every widget has a drawn frame. | `generator-forms/MakeFormSamples.java` (JDK only) | qpdf --check clean; Poppler 2 pages, renders all fields |
| `pdf/form-list-parent.pdf` | 1.3 KB | K19: a multi-select list `towns` as some form tools write it: the choices (`/Opt`) are on the parent field and two boxes are its kids; no appearance stream. | `generator-forms/MakeFormSamples.java` (JDK only) | qpdf --check clean; 1 page |
| `pdf/form-list-two-pages.pdf` | 1.6 KB | K21: the same list with its second box on a second page. | same generator | qpdf --check clean; 2 pages |
| `pdf/form-list-need-appearances.pdf` | 1.6 KB | K22: the same as `form-list-parent.pdf`, with `/NeedAppearances true` in the form and a second page with no field. | same generator | qpdf --check clean; 2 pages |
| `pdf/form-two-pages.pdf` | 4.2 KB | K24, K25: a check box `copy`, a button group `size` (small, large), a text field `town`, a multi-line text field `address` and a drop-down `river` (values 1 to 3, shown as river names), each one field with a box on page 1 and one on page 2. | same generator | qpdf --check clean; 2 pages |
| `pdf/form-choice-names.pdf` | 3.4 KB | K26: choices with a saved value and another name to show (`[value name]` pairs in `/Opt`): drop-downs `country` (RS, DE, JP: Serbia, Germany, Japan; page 1) and `river` (1 to 5: Morava, Drina, Tisa, Đerdap, Ђердап; a box on each of two pages), an editable drop-down `place` (1 to 3: Valjevo, Sabac, Kragujevac; page 1), multi-select lists `lakes` (pal, lud, zla, vla: Palic, Ludas, Zlatar, Vlasina; page 1) and `ponds` (a to d: Zobnatica, Borsko, Sava, Gruza; a box on each of two pages). | same generator | qpdf --check clean; 2 pages |
| `pdf/form-choice-names-need-appearances.pdf`, `pdf/form-choice-names-preset.pdf` | 3.1 KB each | K26: `form-choice-names.pdf` with a choice made in each field (`country` DE, `river` 3, `lakes` lud and zla, `ponds` b), none of them drawn; the first also has `/NeedAppearances true`. | same generator | qpdf --check clean; 2 pages |
| `pdf/form-choice-names-authored.pdf`, `pdf/form-choice-names-authored-need-appearances.pdf` | 4.1 KB each | K26: `form-choice-names-preset.pdf` whose drop-down boxes `country` and `river` come with a red drawing of the choice's name, as an author's tool draws them; the second also has `/NeedAppearances true`. | same generator | qpdf --check clean; 2 pages |
| `pdf/form-fields-locked.pdf`, `pdf/form-fields-fill-only.pdf`, `pdf/form-fields-annotate-only.pdf` | 9.6 KB each | WO-21 fix round 1 (F-04, F-50 cycle 70): `form-fields.pdf` with the author's restrictions put on (AES-256, empty user password, owner password `test-owner-pw`): **locked** = annotating and form filling both not allowed (a tap on a field shows D-12); **fill-only** = annotating not allowed, form filling allowed; **annotate-only** = form filling not allowed, annotating allowed (filling is allowed: the rule is annotate OR forms). Not byte-for-byte reproducible (the encryption has random parts), like the other encrypted files. | `qpdf --encrypt "" test-owner-pw 256 --annotate=n --form=n -- form-fields.pdf form-fields-locked.pdf` (and `--annotate=n`, `--form=n` alone) | `qpdf --check` clean; `qpdf --show-encryption` as above |
| `pdf/form-fields-r2-locked.pdf`, `pdf/form-fields-r3-fill-only.pdf`, `pdf/form-fields-r3-locked.pdf` | 6.7 KB each | WO-21 fix round 2 (the reviewer's MAJ-1 in rq-bf7e0427c004): `form-fields.pdf` with the older security handlers (empty user password, owner password `test-owner-pw`): **r2-locked** = revision 2 (40-bit RC4), annotating not allowed, and its `/P` (-36) has bit 9 set as filler: revision 2 has no form bit, so filling is **not** allowed; **r3-fill-only** = revision 3 (128-bit RC4), annotating not allowed, form filling allowed (P -36): allowed; **r3-locked** = revision 3, neither (P -292): not allowed. Not byte-for-byte reproducible (the encryption has random parts). | `qpdf --allow-weak-crypto --encrypt "" test-owner-pw 40 --annotate=n -- form-fields.pdf form-fields-r2-locked.pdf`; `qpdf --allow-weak-crypto --encrypt "" test-owner-pw 128 --use-aes=n --annotate=n -- …r3-fill-only.pdf` (and `--annotate=n --form=n` for r3-locked); qpdf 12.4.2 | `qpdf --check` clean; `qpdf --show-encryption`: R = 2, P = -36; R = 3, P = -36; R = 3, P = -292 |
| `pdf/xfa-hybrid.pdf` | 2.1 KB | WO-21: an AcroForm (text `fullName`, check box `agree`) with an XFA template next to it: a hybrid form. | same generator | qpdf --check clean; Poppler: Form XFA |
| `pdf/xfa-pure.pdf` | 1.4 KB | WO-21: an XFA template, an empty `/Fields` and the "Please wait..." page: a pure XFA form (no field to fill). | same generator | qpdf --check clean; Poppler: Form XFA |
| `large/big-1000p-100mb.pdf` | 99,998,933 B | 1,000 pages, about 100 MB: each page has a line of text (`bigpageN`) and a 182x182 px random-noise colour image (stored, not compressed). For open time, scrolling and memory tests. | Hand-written streaming writer, seed 7 (same bytes every time) | `qpdf --check` clean; 1000 pages |
| `large/big-1500p-330mb.pdf` | 329,016,434 B | 1,500 pages, about 330 MB (over 300 MB), same page design with 270x270 px images. | same | clean; `pdfinfo` 1500 pages; text of page 1500 found |

Notes and limits:
- Pages are plain: text and noise images. They test file size, page count and speed, not fancy graphics.
- The file for "a signature field" is an unsigned field. Cryptographic signing is out of scope for this spike.
- `truncated.pdf` shows readers differ: qpdf rebuilds from what remains, Poppler gives up.
- Not in the set (by design or not yet): XFA forms, a linearized file, a file with embedded files, a very wide page,
  right-to-left text, a page with transparency or blend modes.

## Files added in WO-7 (opening)

Made by hand with `make-fixtures.py` of the builder-1 seat (plain Python, no library); sample text uses place names only.
Checked with `qpdf` and `pdfinfo` (Poppler): `extreme-mediabox.pdf` reads as 2 pages after repair.

| File | Size | What it tests |
|---|---|---|
| `extreme-mediabox.pdf` | 691 B | A damaged file (no cross-reference table, so MuPDF repairs it) whose first page is 1 pt by 10,000,000 pt and whose second page is ordinary: the layout clamp of 1/50 to 50 |
| `not-a-pdf.pdf` | 60 B | A text file named .pdf: D-04 "not a PDF" |
| `empty.pdf` | 0 B | An empty file: D-04 "empty" |
| `hopeless.pdf` | 3,009 B | The PDF header and then noise: D-04 "damaged and can't be repaired" |

## Other file types (WO-29, M9c)

The sample of each format of F-98 (EPUB, FB2, MOBI, text, Markdown, HTML, Office, XPS, comic archives, images, SVG), the first-step results, the font check and the licence list are in
**`OTHER-FORMATS.md`**. The files are in `src/main/assets/fixtures/other/`, made by `generator-other/MakeOtherSamples.java` (JDK only; run it from `generator-other/`; its inputs from the phone are in
`generator-other/from-phone/`). `Fixtures.otherNames` and `Fixtures.copyOtherTo` read them; the proof is `OtherFormatsOpenInstrumentedTest` in `:app`.

## Form files (WO-21)

`form-fields.pdf`, the three `form-list-*.pdf`, `form-two-pages.pdf`, `form-choice-names.pdf` (and its four variants), `xfa-hybrid.pdf` and `xfa-pure.pdf` are made by `generator-forms/MakeFormSamples.java` with the JDK alone (no library, no download): from this folder run
`java generator-forms/MakeFormSamples.java <output folder>` and copy the twelve files to `src/main/assets/fixtures/`. They are the same bytes every run. Nothing was copied from outside; sample text is place names only.

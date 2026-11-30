# 1. Purpose and users

## The problem

People get PDFs on their phones all the time: contracts to sign, forms to fill, papers and
manuals to read, tickets, invoices, school handouts. The viewer that comes with most phones can
show a PDF, but it usually cannot do much more. To mark up a page, fill in a form, sign it or drop
a page, people end up printing it, moving to a computer, or uploading the file to a website they
do not know. That is slow, and for private documents it is a risk.

Foldable phones make this worse and better at once. Unfolded, a foldable is big enough to read an
A4 page or a two-page spread comfortably. But many PDF apps were built for one fixed screen: they
lose your place when you fold or unfold, put text across the fold, or ignore the half-open
(tabletop) posture.

## What this app is

A PDF reader and editor for Android phones, including foldable and flip phones, that:

- opens any PDF from the phone, from another app, or from the file manager;
- reads it comfortably on any screen size and posture, and keeps your place when the screen
  changes;
- lets you search it, copy text from it, mark it up, fill and sign forms, and rearrange pages;
- saves changes into a normal PDF that any other PDF app can open;
- never loses your work, even if the phone kills the app;
- works fully offline, needs no account, and sends nothing off the phone.

The operator decided on 2026-11-12 (FACT) that the app:

- **will be published on Google Play**;
- **will be free**;
- should have **as many features as possible**;
- may be **open source under the AGPL**, so it can use the MuPDF engine
  ([decision 0001](../decisions/0001-pdf-engine.md)).

"Editor" therefore means: annotate, fill and sign forms, organise pages, create PDFs from
images, and protect documents (password, redaction). **Changing the existing text of a PDF is not
possible with a free engine** [E §5]. The app offers "cover and retype" instead and says plainly
that it is not real text editing (F-89). There are no user accounts and no cloud service of our
own, and the app works fully offline (A-04, CONFIRMED). See
[11-open-decisions.md](11-open-decisions.md).

## Users

The four user types below are working assumptions for design, not research findings. They are
here so that every feature can be traced to someone's job.

### U1. The form signer ("I just need to sign this and send it back")

- Gets a PDF by email, chat or a download: a rental agreement, a permission slip, an invoice.
- Main jobs: open it from the other app, read it, fill in a few fields, sign, send it back.
- Needs: no account, no upload, few steps, confidence that what they send is what they filled in.
- Uses the app rarely, so nothing may depend on remembering how it works.

### U2. The reader ("I read long documents on the go")

- Reads books, reports, manuals, scientific papers, sheet music or comics, often on an unfolded
  foldable, sometimes in tabletop posture on a table or train tray.
- Main jobs: open a long file, read it for an hour, jump through the contents, search, come back
  tomorrow to the same place.
- Needs: fast opening of large files, smooth scrolling, no lost place, comfortable reading in the
  dark, good use of the big screen.

### U3. The reviewer ("I mark up and comment")

- A student, teacher, lawyer, editor or engineer who reviews drafts, often with a stylus.
- Main jobs: highlight, underline, write notes and comments, draw with a pen, undo mistakes,
  find all their notes later, send the marked-up file to someone else.
- Needs: fast and precise tools, stylus with palm rejection, undo/redo, annotations that show up
  the same way in other PDF apps on a computer.

### U4. The organiser ("I fix up documents before I pass them on")

- Office or small-business user, or anyone handling scans: receipts, applications, scanned
  letters.
- Main jobs: rotate a sideways scan, delete blank pages, reorder pages, combine several PDFs into
  one, pull a few pages out into a new file.
- Needs: a clear page overview, actions on many pages at once, safety (undo, never overwrite
  the original by accident).

## Why use this instead of the viewer the phone already has

| The built-in viewer usually... | This app... |
|---|---|
| Only shows the PDF, or offers limited markup | Annotates, fills and signs forms, and organises pages |
| Ignores fold, unfold and tabletop posture | Works folded and unfolded, in any window size and split screen, and keeps place, zoom and edits across every change, from the first release. A book-posture layout follows in v1, and a tabletop layout later. On a flip phone's cover screen the app only has to keep working, with no special layout ([02-scope-tiers.md](02-scope-tiers.md)) |
| May lose unsaved changes when the app is closed | Keeps every change safe as you make it, and offers recovery after a crash or forced close |
| May need an account or push files to a cloud service for editing | Works offline, no account, nothing leaves the phone unless you share it |
| Gives little control over how files are saved | Lets you save over the original or save a copy, and protects read-only files |
| Often has weak keyboard, mouse or stylus support | Supports stylus (palm rejection, pressure), hardware keyboard shortcuts and mouse |
| Is closed, or free only with ads or a subscription | Is free and open source, with no ads and no account |

## Out of scope (for every tier unless the operator changes it)

These are listed so nobody designs for them by accident:

- User accounts, sign-in, sync between devices, or any server run by us.
- Collaboration in real time (two people editing the same file at once).
- Running scripts inside PDFs (JavaScript). See [09-non-functional.md](09-non-functional.md).
- Creating PDFs from other formats such as Word files or web pages. (Photos to PDF is F-66, v2.)
- Editing or saving files other than PDF: a future release (operator, 2026-11-19). Reading them is
  F-98, "when possible".
- Advertising and in-app purchases: the app is free (operator, 2026-11-12).
- True editing of existing text, and XFA forms: not possible with a free engine. See "Not
  possible or not planned" in [03-features.md](03-features.md).
- Google Play Services and other closed libraries: they cannot ship in an AGPL app. Artifex names
  Play Services and Crashlytics [E S40]; the rest is our inference.

The main release (MVP) serves U1, U2 and U3. The organiser (U4) is served from v1, when page
organising arrives ([02-scope-tiers.md](02-scope-tiers.md)).

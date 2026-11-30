# PDF Reader: product specification

**Status:** cycle 3 (2026-11-12), by the `architect` seat: the spike results A1, A2 and B1 are brought in, on top of round 2 plus the fixes for every finding of review rq-8c68f7f067e5. It includes the two research memos
and the operator's decisions. Things still to be proven are marked **SPIKE**. Things still to be
decided are open decisions in [11-open-decisions.md](11-open-decisions.md).

This specification is the source for the UI/UX design. It says **what each screen must show and
let the user do**. It does **not** say how anything looks: colours, fonts, sizes, positions and
visual style are the operator's design work.

## What the operator decided (FACT)

- "A pdf reader and editor app for Android, that works on normal and foldable phones."
- The team is Claude-only. The code goes to a private GitHub repository (OD-18, DECIDED: it becomes public from the first public test release, as the AGPL requires
the source to be offered). Before it goes public, it moves to the organisation account `TwoRabbitsSoftware/foldmark` (the operator, 2026-11-14).
- 2026-11-12: the operator approved the recommendations for OD-03, OD-04, OD-06, OD-07, OD-18 and
  OD-21, and owns an Honor Magic V5 (book-style foldable) that the team can test on with the
  operator's help.
- 2026-11-12: the app **will be published on Google Play**, **will be free**, should have **as
  many features as possible**, and **may be open source under the AGPL** (so MuPDF is allowed).

## Reading order

| # | File | What it answers | Read it if you... |
|---|---|---|---|
| 1 | [01-purpose-and-users.md](01-purpose-and-users.md) | The problem, the users, why this beats the built-in viewer | are new to the project |
| 2 | [02-scope-tiers.md](02-scope-tiers.md) | All 93 features in tiers (MVP 30, v1 29, v2 21, later 13), and why | want the overview |
| 3 | [design-handoff.md](design-handoff.md) | What the design must cover and how to hand it over | are the designer |
| 4 | [03-features.md](03-features.md) | Each feature: rules, acceptance criteria, feasibility, licence fit; what is not possible | design or test a feature |
| 5 | [04-screens.md](04-screens.md) | Every screen, sheet and dialog: content, actions, states; the navigation map | design screens |
| 6 | [05-user-flows.md](05-user-flows.md) | The main tasks step by step | design journeys |
| 7 | [06-foldables.md](06-foldables.md) | Every screen in Compact, Medium and Expanded windows, compact height, book and tabletop posture, cover screens, split screen and mid-task folds; what is kept | design for foldables |
| 8 | [07-input.md](07-input.md) | Touch, stylus, keyboard, mouse | design interaction |
| 9 | [08-accessibility.md](08-accessibility.md) | Screen reader (Level 1 and 2), text size, contrast, reachability | design anything |
| 10 | [09-non-functional.md](09-non-functional.md) | Speed, memory, battery, size, privacy, security, offline | plan or test quality |
| 11 | [10-settings.md](10-settings.md) | Settings and defaults | design Settings |
| 12 | [11-open-decisions.md](11-open-decisions.md) | Decisions made and open, and the status of every round-1 assumption | decide |
| 13 | [12-glossary.md](12-glossary.md) | PDF, Android and licence terms in plain words | meet an unknown word |
| 14 | [technical-approach.md](technical-approach.md) | For builders: versions, toolkit, folding, engine process, safe save, where state lives, spike plan | build |
| 15 | [../decisions/0001-pdf-engine.md](../decisions/0001-pdf-engine.md) | Why MuPDF (decided on the spike evidence), what each check measured, and the PDFium fallback | build or review |

**Sources (do not edit; they are copied unchanged from the builders' branches):**
- the research memos [research/pdf-engine.md](research/pdf-engine.md) by `builder-1` and
  [research/platform-and-foldables.md](research/platform-and-foldables.md) by `builder-2`;
- the spike result memos [research/spike-engine.md](research/spike-engine.md) (A1 MuPDF and A2
  PDFium, by `builder-1`) and [research/spike-platform.md](research/spike-platform.md) (B1, by
  `builder-2`). Their code and evidence are on branches `spike/engine` and `spike/platform`.

**In a hurry?** Read 2, 3, the "Top open decisions" at the start of 12, then 5 and 7.

## How the parts connect

- **F-xx**: features (defined in 03, tiered in 02).
- **S-xx** screens, **SH-xx** sheets and panels, **D-xx** dialogs, **X-xx** Android system screens
  (defined in 04; window and posture behaviour in 06).
- **OD-xx**: decisions; **A-xx**: round-1 assumptions with their status (both in 11).
- **NFR-xx**: quality targets (in 09). **M1 to M11, P1 to P7**: spike checks (technical-approach
  §7, and 0001).
- **[E Sxx] / [E §n]**: the engine memo's source list or section. **[P §n]**: a section of the
  platform memo.

## Checks this version was written to pass

These are run by the architect's check script before each commit:

- Every feature in 03 is in exactly one tier in 02, and has a Feasibility line and a Licence line.
- Every feature appears on at least one screen in 04.
- Every screen, sheet, dialog and system screen in 04 has its Compact, Medium, Expanded, Compact
  height, Book and Fold-mid-task behaviour in 06.
- Every round-1 assumption A-01 to A-36 has a status, and every OPEN one points to a decision.
- Every decision referenced exists. Every [E] and [P] source tag points to a real source entry or
  section in the memos.
- All links between the files work.
- Round 3 additions: pass lines name only checks the team can run (other apps are "not checked"
  until a device is available); the hardware-only MVP criteria are marked "unverified until
  hardware"; no wording promises an atomic save; and system Back never walks the jump history.

<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
# Play Console: the other "Set up your app" tasks, draft answers

**What these are:** before Google releases any test, Play Console's dashboard lists a set of
"Set up your app" tasks, most under **Policy and programs → App content**. Each is a short form. Here
is one line per form with the answer for Foldmark, and one line on why.

| Task | What it asks | Answer for Foldmark | Why |
|---|---|---|---|
| **Privacy policy** | A web address for your privacy policy | **`https://tworabbitssoftware.github.io/foldmark/privacy.html`** (paste exactly this address): the published `privacy-policy.md` (put it on a public web page first, for example on the source repository's site, with its effective date, 12 December 2026 (updated from 1 December 2026), changed in both files if it goes public later; the contact is tworabbitssoftware@outlook.com) | Every app must have one, even an app that collects nothing |
| **App access** | Whether reviewers need a login or special access to use the app | **All functionality is available without special access** | No account, no login, no paid area |
| **Ads** | Whether the app contains ads | **No, my app does not contain ads** | No ads library (OD-02) |
| **Content rating** | The IARC questionnaire | See `content-rating.md` | Expected: Everyone / PEGI 3 |
| **Target audience and content** | Which age groups the app is for | **13 to 15, 16 to 17, and 18 and over.** Then "Could your app unintentionally appeal to children?": **No** | See "Why not under 13" below |
| **News apps** | Whether the app is a news app | **No** | It reads documents; it publishes no news |
| **Data safety** | What data the app collects or shares | See `data-safety.md`: **none collected, none shared** | No internet permission, no sending library |
| **Advertising ID** | Whether the app uses Android's advertising ID | **No** | No ads or analytics library, and the merged manifest has no `AD_ID` permission |
| **Government apps** | Whether the app is made by or for a government | **No** | Made by Two Rabbits Software |
| **Financial features** | Banking, loans, payments, crypto and so on | **My app doesn't provide any financial features** | It reads and marks up documents |
| **Health apps** | Health or medical features | **My app doesn't have any health features** | Same |
| **COVID-19 contact tracing and status apps** | (if shown) | **No** | Same |
| **Store listing** | The texts and pictures | See `listing.md` | |
| **Store settings** | The category, tags and contact details | Category **Productivity**; a contact email address | Contact details are shown on the store page |

## Why not under 13

**The rule:** if the target ages include children under 13, the app joins Google Play's **Families
programme**. That brings extra rules and reviews:
- the Families policy;
- teacher-approved checks;
- stricter rules on every library and every link out of the app.

**For Foldmark:**
- **It gains nothing:** a PDF reader isn't made for young children.
- **It adds risk:** for example, a link in a document opens a browser with no age gate.

**So the recommendation is 13 and over,** which still includes students.

**If you would rather keep it simplest, choose 18 and over only.** Play then asks fewer questions
about appeal to teenagers. The cost: the store may show the app as "for adults", and you would
change it later.

## Later, not now

- **Pre-registration, promotions and custom store listings:** not needed for a closed test.
- **Families programme:** only if we ever decide to aim at children, which would need a review of
  the whole app first.

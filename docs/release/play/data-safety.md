<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
# Play Console: the Data safety form, draft answers

**What this form is:** Google asks every app what user data it collects or shares, and shows the
answers on the store page as the "Data safety" section. You fill it in under **Policy and programs →
App content → Data safety**.

**The short answer for Foldmark:** no data is collected and no data is shared, because the app
cannot send anything off the phone.

**How Google counts it:**
- **"Collected"** means sent off the phone by the app.
- **"Shared"** means given to someone else.
- **Sharing a file or opening a link** hands data to another app on the phone. Google lists an on-device transfer to another app as sharing, **except** a transfer 'based on a specific user-initiated action, where the user reasonably expects the data to be shared' (Play Console Help, Data safety). Foldmark only does this when the person taps Share and picks an app, or taps a link, so the answer stays **no data shared**.
- **Look up (0.9.3)** hands only the selected words to the app the person picks, at that moment: a transfer the person starts, so it isn't sharing. The list of apps that can look up words comes from Android on the phone each time; it isn't kept or sent anywhere.

Data that the app only keeps and uses on the phone is neither ("processed on device"), so Foldmark's
recent files, settings, signatures, drafts and bookmarks (0.9.3) do not count.

## The questions, in the order the form asks them

### 1. Data collection and security

| Question | Answer | Why it is true |
|---|---|---|
| Does your app collect or share any of the required user data types? | **No** | **No internet:** the app has no permission to use the internet (`app/src/main/AndroidManifest.xml` has no `uses-permission`; `ManifestMatchesFormatsTest` checks there is none; `check.ps1` fails a build with `INTERNET` or `ACCESS_NETWORK_STATE`). **No sending library:** none in `gradle/libs.versions.toml` (only AndroidX, Compose, coroutines, MuPDF and test libraries; no Firebase, Play Services, Crashlytics, ads or billing). **No backup:** `allowBackup="false"`, and the backup and data-extraction rules exclude everything |

**When the answer is "No",** Play skips the questions about data types, encryption in transit and
deletion requests, because they only apply to data that is collected. **If Play still shows them,**
the answers are:

| Question | Answer | Why |
|---|---|---|
| Is all of the user data collected by your app encrypted in transit? | Not applicable: nothing is collected | As above |
| Do you provide a way for users to request that their data is deleted? | Not applicable: nothing is collected. Everything the app keeps is on the phone. Settings can clear most of it (where you stopped reading in each file stays), and uninstalling removes all of it | `help_privacy_2` and 09 "Privacy" |
| Does your app allow users to create an account? | **No** | There is no account of any kind |

### 2. Data types

**None to select.**

- **Not location, personal info, financial info, health, messages, photos and videos, audio, files
  and documents, calendar, contacts, app activity, web browsing, app info and performance, or device
  IDs.** The app opens your files, but only on the phone, so "Files and docs" is not "collected".
- **The author name for annotations,** if the person types one, is written into the PDF they save, on
  their phone. Saving their own file is not the app collecting it, and sending that file on through
  Android's share menu is the person's own action, not the app sharing it (see "How Google counts it").

### 3. Optional badges

| Question | Answer |
|---|---|
| Independent security review (MASA) | **No**, not done. It is optional |
| Committed to Play Families policy | Not applicable (see `app-setup.md`: not aimed at children) |

## What the store page will show

**"No data shared with third parties"** and **"No data collected"**. Play may also add its standard
line about how developers describe their practices.

## Keep it true

This answer stops being true if a library or feature ever sends data off the phone, for example
crash reporting, analytics, ads, a cloud sync, or anything that needs the internet permission (OD-33
lists these). **Then this form must change before that release ships,** and so must the privacy policy
and the listing's "no tracking".

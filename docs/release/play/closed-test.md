<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
# The closed test, in plain words (for the operator)

**Why we need it:** Google requires every new **personal** developer account to run a closed test
before the app can go public. At least **12 testers** must be opted in **for 14 days in a row**. Only
then does the Console let you **apply for production**. The numbers are Google's at the time of
writing. **The Console's dashboard shows the live requirement and your progress: trust it over this
page.**

## Before the test can start

1. **Finish the "Set up your app" tasks** on the dashboard. Google won't release even a closed test
   without them. Use our drafts:
   - `app-setup.md` (app access, ads, target audience and the rest);
   - `privacy-policy.md` (publish it first);
   - `data-safety.md`;
   - `content-rating.md`;
   - `listing.md` (name, descriptions, icon, feature graphic, at least 2 phone screenshots).
2. **Make two links work first:**
   - **the source code** must be public before rollout. Everyone who gets the app, testers included, must be able to get its source (AGPL). It is public at https://github.com/TwoRabbitsSoftware/foldmark, with a tag for each version
     tested;
   - **the privacy policy** must open at its public address.
3. **Upload the release:**
   - **where:** **Test and release → Testing → Closed testing**, then make a track (Play calls the
     first one "Alpha") and **Create new release**;
   - **what:** upload the signed app bundle (`.aab`) that the lead gives you;
   - **then:** write a line of release notes and **Save → Review release → Start rollout**;
   - **the first upload** was version **0.9.1** (`foldmark-0.9.1-2-5f8ad3f0.aab`), with "First test
     version." Version 0.9.0 never went to Play. An update has its own line (step 6 below).
4. **Google reviews it.** This can take a few hours to a few days for a new account. The dashboard
   shows the status. Nothing is visible to testers until the review passes.

## How the test works

1. **Your testers:**
   - in the closed track, under **Testers**, make an **email list** and add each tester's Google
     account email (the one their phone uses for Play);
   - you need **at least 12**. **Invite a few more (15 or so),** because some people forget, or drop
     out.
2. **The opt-in link:** the same page shows a link, "Join on Android" or "Join on the web". Send it
   to your testers, with the message below.
3. **Each tester:**
   - opens the link while signed in with that same Google account;
   - taps **Become a tester**;
   - then installs Foldmark from the Play link on the same page (or by searching Play on their
     phone).
4. **The 14 days:**
   - **when they start:** when you have **12 testers opted in at the same time**;
   - **the reset:** if the number drops below 12 (someone leaves the test), the count starts again;
   - **staying opted in:** testers should stay opted in until you have production access, keep the
     app installed, and **open it now and then** (a few times a week is plenty). Google looks at
     whether the app was really used, not only installed.
5. **Feedback:** ask testers to tell you what went wrong, or what confused them, by email or message.
   **Also ask about these, which we know can happen:**
   - while filling in a form, does the page ever jump back by itself after they scroll?
   - a list where several answers can be picked: after saving, other PDF apps should show the picked answers
     shaded. Does one show nothing picked? (A form saved with an older test build keeps its old look until an
     answer in that list is changed; so does a field that appears on two pages, until that field is changed.);
   - in a long form where one field appears on every page (a name on each page), does an answer take long to
     show? Up to about a second at 300 pages is expected;
   - a damaged picture inside a document may show half-drawn on some phones.

   **For you, not the testers:** phones that run only 32-bit apps (for example the Galaxy A10) can't install
   Foldmark (Google's Test Lab showed it), and Play doesn't offer it to them. A tester with such a phone can't take part.

   **Keep a short list:** Google asks about it later, and it helps us.
6. **Updates:** a new version during the test goes into the same track. Testers get it as a normal
   Play update. The 14 days carry on.
   - **Each update needs its own line of release notes,** written when you upload it (**Create new
     release**, then the release notes box). Testers see it in Play. Don't reuse "First test version."
   - **0.9.1** was the first upload, not an update, so it went out with "First test version." and the
     update line once written for it was not used.
   - **The update to 0.9.2** (the bundle `foldmark-0.9.2-3-4fcd378c.aab`): "Adds Discard changes at the
     end of the ⋮ menu: after asking, it throws away your unsaved changes without leaving the document. The
     back arrow at the top now finishes the form field you are typing in, instead of leaving the document and
     losing what you typed."
   - **The update to 0.9.3** (the bundle `foldmark-0.9.3-4-9062313f.aab`):
     "Adds your own bookmarks in PDFs (⋮ menu, Bookmark this page; find them with the Contents button at
     the top), an option to turn pages with the volume keys (Settings, Reading), and Look up: select words,
     then tap Look up to send them to a dictionary or translator app you pick (it needs one installed)."

## After the 14 days

1. **Apply for production:** the dashboard shows **Apply for production** once the conditions are
   met. Google then asks a few questions, roughly:
   - how you recruited your testers;
   - how easy or hard that was;
   - what feedback they gave and what you changed;
   - who the app is for and what it does;
   - whether the app is ready.

   Answer plainly; our feedback list and the release notes are the evidence.
2. **Google reviews the application.** This is often about a week; the dashboard says.
3. **The production release:** once approved, you make a production release, from the same bundle or
   a newer one. It gets its own review before it appears in the store. You can roll it out to a
   share of users first.

**Things that delay it:**
- a setup task left incomplete;
- a privacy policy link that doesn't open;
- screenshots that don't show the real app;
- testers who never opened the app.

## A message you can send to testers

> Hi! I'm testing my new Android app, **Foldmark**: a free PDF reader where you can highlight, draw and sign documents. It has no ads and no permission to use the internet. Google needs a few people to try it for two weeks before it can go public, and it would really help me if you could be one of them.
>
> 1. Open this link on your Android phone, signed in with your Google account: <OPT-IN LINK>
> 2. Tap "Become a tester", then install Foldmark from Google Play.
> 3. Please keep it installed for at least 14 days and open it now and then: read a PDF, try a highlight. That's all.
>
> If something doesn't work or is confusing, just tell me. Thank you!

**Check before sending:** the tester's Google account email must be on the email list, or the link
says they can't join.

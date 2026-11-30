<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
# Play Console: the content rating questionnaire, draft answers

**What this form is:** Google asks a set of questions (run by IARC, the International Age Rating
Coalition) and turns the answers into age ratings for each country, such as PEGI 3 or "Everyone". You
fill it in under **Policy and programs → App content → Content rating**.

**Expected result:** the lowest rating everywhere: **Everyone / PEGI 3 / USK 0 / 3+**. That is because
Foldmark shows only the documents the person opens themselves, and has nothing of its own to rate.

## Start

| Question | Answer |
|---|---|
| Email address for rating notices | the operator's contact address |
| Category | **All other app types** (the "Utility, Productivity, Communication or Other" kind): a document reader. Not a game, not social media, not news or education |

## The questions

The wording differs a little between versions of the questionnaire; the meaning is what counts.

| Question | Answer | Why |
|---|---|---|
| Does the app contain violence, blood or gore? | **No** | The app shows no content of its own. What the person opens is their own document |
| Sexual content or nudity? | **No** | Same |
| Offensive or crude language? | **No** | Same |
| Controlled substances: drugs, alcohol, tobacco? | **No** | Same |
| Gambling, or simulated gambling? | **No** | None |
| Does the app let users interact with or exchange content with other users (chat, comments, posting)? | **No** | There is no account, no server and no internet access. Sharing a file through Android's share menu hands it to another app; it is not user interaction inside Foldmark |
| Does the app share the user's current location with other users? | **No** | No location access |
| Does the app let users buy digital goods? | **No** | Free, no payments (OD-02) |
| Does the app give unrestricted access to the internet (a web browser)? | **No** | No internet permission. A link in a document opens the person's own browser, outside the app |
| Is the app a web browser or a search engine? | **No** | It searches inside the open document only |
| Does the app contain ads? | **No** | No ads (OD-02) |
| Is the app a news app, or does it contain user-generated content that is shown to others? | **No** | Nothing is shown to anyone else |

**Why the answers stay "No" though documents can contain anything:** IARC rates the content the app
provides. A file the person opens from their own phone is their content, the same as for any file
viewer.

## After you submit

The ratings appear at once. Keep the questionnaire's answers the same unless the app changes (for
example, if it ever adds a way to share content with other people inside the app).

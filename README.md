<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
# Foldmark

Foldmark is a free, open-source PDF reader and editor for Android phones, made with folding phones
in mind. Read, search, highlight, underline, draw, sign and fill in forms. It also opens e-books
(EPUB, FB2, MOBI), text and Markdown, comic archives, pictures and Office files to read.

- **No ads, no tracking, no analytics, no account, no subscriptions.**
- **Offline:** the app has no permission to use the internet. Your files, settings and drafts stay
  on your phone ([privacy policy](docs/release/play/privacy-policy.md)).
- **Older phones too:** Android 10 (API 29) and newer, 64-bit (arm64-v8a and x86_64).
- **Open source** under the GNU Affero General Public License 3.0 or later ([`LICENSE`](LICENSE)).
  It reads documents with [MuPDF](https://mupdf.com/) (AGPL).

Made by Two Rabbits Software.

## Build it

You need **JDK 21** and the **Android SDK** with platform 37 (`ANDROID_HOME` set to it; the app is
compiled against API 37 and targets 36). Then, from the repository:

```
./gradlew assembleDebug          (.\gradlew assembleDebug in PowerShell)
```

The APK is `app/build/outputs/apk/debug/app-debug.apk`. Dependencies are checked against the checksums in
`gradle/verification-metadata.xml`.

## Run the checks

```
gradlew check                                    unit tests and Android Lint
scripts\quality\check.ps1                        everything above, plus the APK, manifest, licence and font checks (PowerShell)
gradlew connectedDebugAndroidTest                the instrumented tests, on an emulator or a phone
```

The specification is in [`docs/spec/`](docs/spec/README.md) (start with its README), and the technical
decisions in [`docs/decisions/`](docs/decisions/0001-pdf-engine.md).

## Report a problem

Open an issue on [GitHub](https://github.com/TwoRabbitsSoftware/foldmark/issues), or write to
tworabbitssoftware@outlook.com. Please never attach a document you can't share: describe it, or
make a small file that shows the problem.

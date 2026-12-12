<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
# Foldmark

Foldmark is a small, free, open-source PDF reader and editor for Android: under 10 MB to download,
no internet access, and it runs on phones with Android 10 and newer. Read, search, highlight,
underline, draw, sign and fill in forms. It also opens e-books (EPUB, FB2, MOBI), text and Markdown,
comic archives, pictures and Office files to read.

- **No ads, no tracking, no analytics, no account, no subscriptions.**
- **Offline:** the app has no permission to use the internet. Your files, settings and drafts stay
  on your phone ([privacy policy](docs/release/play/privacy-policy.md)).
- **Older phones too:** Android 10 (API 29) and newer, 64-bit (arm64-v8a and x86_64).
- **Foldables and tablets too:** the tools sit beside the page on a big screen, and your place stays put
  when you fold or turn the phone.
- **Open source** under the GNU Affero General Public License 3.0 or later ([`LICENSE`](LICENSE)).
  It reads documents with [MuPDF](https://mupdf.com/) (AGPL).

Made by Two Rabbits Software.

## Build it

You need **JDK 21** and the **Android SDK** with platform 37 (`ANDROID_HOME` set to it; the app is
compiled against API 37 and targets 36), and in that SDK the **NDK 29.0.14206865**, which builds the
engine's own small native library (`engine/mupdf/src/main/jni`). Install the NDK with the SDK's command-line
tools, `sdkmanager "ndk;29.0.14206865"` (newer tools: `android sdk install ndk/29.0.14206865`), or in
Android Studio's SDK Manager (SDK Tools, "NDK (Side by side)", with "Show Package Details"). Then, from the
repository:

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

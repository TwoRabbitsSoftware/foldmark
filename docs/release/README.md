# Building a release bundle (the file that goes to Google Play)

For the person who builds it. Plain words first, the technical detail after.

## What it is

Play takes an **Android App Bundle** (an `.aab` file), not an APK. The release build makes one, signs it with **the release key**,
and checks it. The same build, with the same key, is what every later update must use: a Play app can never change its key.

The application id is `com.tworabbitssoftware.foldmark`. The operator confirms it before the first upload; it cannot change afterwards.

## The one command

```
set FOLDMARK_RELEASE_SIGNING=C:\path\outside\the\repo\release-signing.properties
powershell -File scripts\release\build-release-bundle.ps1 -Out C:\path\to\builds -VersionCode 4 -VersionName 0.9.3
```

(`powershell` or `pwsh`; run it from the repository, on the team computer: the script always uses the team's own JDK, SDK and Gradle home
(`JAVA_HOME`, `ANDROID_HOME`, `ANDROID_SDK_ROOT`, `GRADLE_USER_HOME`), even when the shell has others. This computer has machine-wide ones, for Android
Studio and another Gradle home, that every new shell inherits; with that Gradle home the build fails dependency verification. The script prints each value it replaced.
The team's SDK must hold the **NDK 29.0.14206865**, which builds the engine's own native library (`sdkmanager "ndk;29.0.14206865"`, or `android sdk install ndk/29.0.14206865` with the newer
tools; the team's SDK in `tools\android-sdk` has it).)

It builds `:app:bundleRelease`, copies the result to the `-Out` folder as `foldmark-<versionName>-<versionCode>-<first 8 of its SHA-256>.aab`
(with R8's `mapping.txt` and, when there are any, the native debug symbols, to upload to Play with the bundle),
checks it (below) and prints its **SHA-256**, which is also written to `<file>.sha256`.

**No password is ever typed on the command line, and the script prints none.**

## The key

- **The key is never in the repository.** It lives in a Java keystore file on **the lead's computer, outside the repository**. The operator keeps **a backup** of the keystore and
  of its passwords somewhere safe and separate: if the key is lost, the app can never be updated under the same name (Play can reset an upload key, but only through a request to Google; ask the operator to
  read Play's page "App signing" first).
- `FOLDMARK_RELEASE_SIGNING` is the **path of a small properties file** (also outside the repository) with four lines, and nothing else is needed:

  ```
  storeFile=C:/path/to/foldmark-release.jks
  storePassword=...
  keyAlias=...
  keyPassword=...
  ```
- **Without it the release is not built.** `gradlew :app:bundleRelease` (and `assembleRelease`) stops at once, before R8 has run, with the message "The release build needs the release signing key, and the
  environment variable FOLDMARK_RELEASE_SIGNING is not set ... A release is never signed with the debug key." The same stop happens when the file is missing, has no value for one of the four lines, or names
  a keystore that is not there. The release build type has no signing at all except this one: it cannot fall back to the debug key.
- The phone-test build (`assemblePhoneTest`) has its own key (`FOLDMARK_TEST_SIGNING`) and its own application id; it is not the release.

## The version

Play takes a `versionCode` **once** and refuses it again, so it must go up on every upload.

| What | How | Default |
|---|---|---|
| `versionCode` (a whole number, 1 to 2,100,000,000) | `-VersionCode <n>` of the script, or `-PfoldmarkVersionCode=<n>` of Gradle | 1 |
| `versionName` (the text people see) | `-VersionName <text>`, or `-PfoldmarkVersionName=<text>` | `0.9.0` |

**The released bundles, and the options that built them.** The version is not in the source, only on the command line, so a build of the
public source without these options gets the defaults above:
- vc1, `foldmark-0.9.0-1-82d9a735.aab`: `-VersionCode 1 -VersionName 0.9.0`;
- vc2, `foldmark-0.9.1-2-5f8ad3f0.aab`: `-VersionCode 2 -VersionName 0.9.1` (the first upload to Play);
- vc3, `foldmark-0.9.2-3-4fcd378c.aab`: `-VersionCode 3 -VersionName 0.9.2`;
- vc4, `foldmark-0.9.3-4-9062313f.aab`: `-VersionCode 4 -VersionName 0.9.3`
  (SHA-256 9062313fa5c4b559b36d550c23a6804821c8772deeb0815f0ec1f309731c3c17, 18,479,888 bytes).

Rule: **the next upload's versionCode is the last upload's plus one.** Keep the list in the lead's notes (the file name of every bundle says its versionCode). The phone-test build keeps its own `-test` ending
on the name.

## What the script checks (each one stops it, with the reason)

1. **bundletool validate** (the version of bundletool the Android Gradle plugin itself uses), and **bundletool dump manifest**: the application id, the `versionCode` asked for, the `versionName`, **targetSdk 36 or more**
   (Play's current minimum), **no permission a person is asked for: only AndroidX Core's signature permission of the app's own package**
   (`<application id>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which only the app itself can hold; so no `INTERNET`: nothing leaves the phone, OD-07), not debuggable.
2. **Every native library is 64-bit (`arm64-v8a` or `x86_64`) and its LOAD segments are aligned to 16 KB** (p_align 0x4000 or more, with the same file offset and address modulo the alignment): Android 15 devices with 16 KB pages
   refuse a library that is not. **And it is stripped** (no `.debug_info` section): an unstripped library carries the paths of the computer that built it (the engine's own library shipped that way
   once, when the app module named no NDK; tk-ae236818f2aa).
3. **No diagnostic log tag** (`FOLDMARK-HANDLE`, `FOLDMARK-LAYOUT`, `FOLDMARK-ANNOTATE`, `FOLDMARK-FORMS`, `FOLDMARK-RECOMPOSE`) in any class. The release build's R8 rules (`app/proguard-release-rules.pro`) remove every `Log.v`, `Log.d` and `Log.i`
   call of the release build; `Log.w` and `Log.e` (a failure that happened) stay. The phone-test and debug builds keep their diagnostic lines.
   **A kept warning names only the failure's class** in the release build (`FailureLog` in `core:model`): an exception's message can hold a picked file's `content://` address,
   and so its name, so the release logs the warning's own text and the exception's class name (R8 renames the app's own classes: `mapping.txt` reads them back), never the
   exception itself. The debug and phone-test builds log the whole exception.
4. **No "Refresh request" line** (NFR-14). A line on screen that says what Foldmark asks of the screen's refresh rate, shown only when an instrumented test asks (the testers' APK no longer shows it,
   the operator's request of 2026-12-10). Its code is in `app/src/diagnostic`, which only the debug and phoneTest builds compile; the release build compiles an empty function from `app/src/release`.
   The script refuses a bundle whose code or resource table holds the words "Refresh request".
5. **It is signed, and not with the debug key** (`jarsigner -verify`, and the signer's name is not `CN=Android Debug`).

`scripts\quality\check.ps1` runs these on every check, **without a real key**: the step "the release build" (`scripts\release\release-bundle-cases.ps1`) makes a **throwaway key** with `keytool` in `build\release-check`
(a password made up for that run, deleted with the key), builds a release bundle with it, and runs the checks above; it also shows that without the key nothing is built, and that the checks can fail.

## Debug-only code and the release

- The diagnostic log lines are removed from the release as above. `MainActivity` reads its debug-only "open this file" extra only when the app is debuggable, and the stand-in file provider and the test
  engine service are `debugImplementation`: none of them is in the release bundle.
- The app declares no permission and no network access (the merged manifest has only AndroidX Core's signature permission of the app's own package, which no person
  is asked for); `android:allowBackup` is false.

## Trying a bundle on an emulator (optional)

Play makes the APKs for each phone from the bundle; to try the same locally, use the build's own bundletool (`gradlew :app:bundletool`). It adds the SDK's `aapt2` to
`build-apks` and the SDK's `adb` to `install-apks` by itself, and has the Kotlin library its device commands need. With two emulators running, name the one you mean:

```
gradlew :app:bundletool --args="build-apks --bundle=<file>.aab --output=<scratch>\foldmark.apks --ks=<keystore> --ks-key-alias=<alias> --ks-pass=file:<file holding the password>"
gradlew :app:bundletool --args="install-apks --apks=<scratch>\foldmark.apks --device-id=emulator-5554"
adb -s emulator-5554 uninstall com.tworabbitssoftware.foldmark
```

An emulator that already holds a debug build of the app refuses the release-signed one (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`): uninstall the debug build first (on a
read-only emulator nothing of that stays). `--ks-pass=file:` keeps the password off the command line.

## After the build

1. Look at the printed SHA-256 and keep the line `<hash>  <file name>` in the notes.
2. Upload the `.aab` to Play (the closed test track first: `docs/release/play/closed-test.md`), with the `mapping.txt` of the same build as the deobfuscation file.
3. Keep the keystore and the `mapping.txt` of every upload: a crash report from a tester can only be read with the mapping of the build it came from.

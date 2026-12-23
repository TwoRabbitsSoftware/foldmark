# SPDX-License-Identifier: AGPL-3.0-or-later
#
# The local quality gate (docs/plan/mvp-build-plan.md section 6). No paid CI: this runs on the team computer.
#
#   scripts\quality\check.ps1              runs everything
#   scripts\quality\check.ps1 -SkipGradle  only the checks on an APK that is already built (fast, for the script's own tests)
#
# It runs `gradlew check` (unit tests and Android Lint) and `gradlew assembleDebug`, then checks the debug APK and the sources:
#   1. only the arm64-v8a and x86_64 native libraries are inside;
#   2. the native libraries are 16 KB aligned (zipalign -c -P 16);
#   3. the manifest has no INTERNET, no storage permission (OD-07) and no WAKE_LOCK (F-99: keep the screen on by the window's flag only);
#   4. Gradle's dependency verification is on and pins the MuPDF package;
#   5. PDF JavaScript is never enabled (check M9): the call that turns scripts on appears nowhere in the source, and the one
#      file that opens documents turns scripts off;
#   6. Lint treats every warning as an error and no baseline file hides any; the Gradle wrapper is pinned by its published checksums;
#   7. every source file starts with the SPDX licence line.
#   8. every library of the debug, phoneTest and Release builds has the licence its own POM names (scripts\quality\check-library-licences.ps1, F-87);
#   9. the fonts built into MuPDF are the fonts the licence screen lists (scripts\quality\check-mupdf-fonts.ps1); a font file with no licence row cannot get past the build (scripts\quality\font-scan-cases.ps1).
#  10. the release build for Play (scripts\release\release-bundle-cases.ps1): without FOLDMARK_RELEASE_SIGNING it is not built and not signed with the debug key; with a throwaway key the bundle passes
#      bundletool validate, the manifest (the id, no INTERNET, targetSdk 36 or more), the 16 KB alignment of every library, no diagnostic log tag, not the test APK's "Refresh request" line, and a signature
#      that is not the debug key.
# Exit code 0 only when every step passed. Instrumented tests are a separate step (see the work order): they need an emulator.

param([switch]$SkipGradle)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
Set-Location $root

# One run at a time in a clone (WO-24 fix round 2): a second run, also one that a timed-out tool call left running, shares this clone's build folders and the font scan's test files
# (a killed run left app\src\main\assets\fonts\zzz.woff behind, and the next run failed on it). The lock is a file with the process id of the run; a lock whose process is gone is a dead run's and is taken over.
$lockFile = $null
if (-not $SkipGradle) {
    $lockFile = Join-Path $root 'build\check.lock'
    New-Item -ItemType Directory -Force (Split-Path $lockFile) | Out-Null
    if (Test-Path -LiteralPath $lockFile) {
        $holder = ([string](Get-Content -LiteralPath $lockFile -ErrorAction SilentlyContinue | Select-Object -First 1)) -as [int]
        if ($holder -and $holder -ne $PID -and (Get-Process -Id $holder -ErrorAction SilentlyContinue)) {
            Write-Host "check.ps1 is already running in this clone (process $holder, lock $lockFile). Wait until it has ended, or stop that process, and run this again."
            exit 2
        }
        Remove-Item -LiteralPath $lockFile -Force -ErrorAction SilentlyContinue
    }
    try {
        New-Item -ItemType File -Path $lockFile -Value "$PID" -ErrorAction Stop | Out-Null
    } catch {
        Write-Host "check.ps1 could not take the lock $lockFile (another run started at the same moment?). Run this again when that one has ended."
        exit 2
    }
}

$results = New-Object System.Collections.Generic.List[object]

function Step([string]$name, [scriptblock]$body) {
    Write-Host ""
    Write-Host "== $name"
    try {
        & $body
        $results.Add([pscustomobject]@{ Step = $name; Result = 'PASS'; Detail = '' })
        Write-Host "   PASS"
    } catch {
        $results.Add([pscustomobject]@{ Step = $name; Result = 'FAIL'; Detail = $_.Exception.Message })
        Write-Host "   FAIL: $($_.Exception.Message)"
    }
}

function Android-Tool([string]$name) {
    if (-not $env:ANDROID_HOME) { throw 'ANDROID_HOME is not set (the team SDK)' }
    $buildTools = Join-Path $env:ANDROID_HOME 'build-tools'
    # build-tools 37.0.0 is the version the plan names; fall back to the newest installed one and say so.
    $pinned = Join-Path $buildTools "37.0.0\$name"
    if (Test-Path $pinned) { return $pinned }
    $tool = Get-ChildItem $buildTools -Recurse -Filter $name -ErrorAction SilentlyContinue | Sort-Object FullName -Descending | Select-Object -First 1
    if (-not $tool) { throw "$name was not found in the team SDK build-tools" }
    Write-Host "   (build-tools 37.0.0 not found; using $($tool.FullName))"
    return $tool.FullName
}

if (-not $SkipGradle) {
    Step 'gradlew check (unit tests and Android Lint)' {
        & .\gradlew.bat --console=plain check
        if ($LASTEXITCODE -ne 0) { throw "gradlew check exited with $LASTEXITCODE" }
    }
    Step 'gradlew assembleDebug assemblePhoneTest' {
        & .\gradlew.bat --console=plain assembleDebug assemblePhoneTest
        if ($LASTEXITCODE -ne 0) { throw "gradlew assembleDebug assemblePhoneTest exited with $LASTEXITCODE" }
    }
    # `gradlew check` does not compile the instrumented tests (src/androidTest), so they are built here.
    Step 'gradlew generateReleaseLibraryLicences (the list of libraries of the Release build, no signing needed)' {
        & .\gradlew.bat --console=plain :app:generateReleaseLibraryLicences
        if ($LASTEXITCODE -ne 0) { throw "gradlew :app:generateReleaseLibraryLicences exited with $LASTEXITCODE" }
    }

    Step 'the font scan cannot be got past (a font file anywhere with no licence row fails the build: scripts\quality\font-scan-cases.ps1)' {
        & (Join-Path $PSScriptRoot 'font-scan-cases.ps1')
        if ($LASTEXITCODE -ne 0) { throw "$LASTEXITCODE font-scan case(s) did not do what they should (see the lines above)" }
    }

    Step 'gradlew assembleDebugAndroidTest (the instrumented tests compile)' {
        & .\gradlew.bat --console=plain assembleDebugAndroidTest
        if ($LASTEXITCODE -ne 0) { throw "gradlew assembleDebugAndroidTest exited with $LASTEXITCODE" }
    }

    # The release build for Play (docs\release\README.md), without a phone and with no real key: it stops without the key, and a release bundle made with a throwaway key passes the checks.
    Step 'the release build: no key, no bundle; a bundle with a throwaway key passes bundletool, the manifest (no INTERNET, targetSdk 36+), the 16 KB check, the log tags, no "Refresh request" line and the signature (scripts\release\release-bundle-cases.ps1)' {
        & (Join-Path $PSScriptRoot '..\release\release-bundle-cases.ps1')
        if ($LASTEXITCODE -ne 0) { throw "$LASTEXITCODE release-build case(s) did not do what they should (see the lines above)" }
    }
}

# The same three checks on the debug APK and on the phoneTest APK (the build for the operator's phone: R8-shrunk release, own id and label).
function Check-Apk([string]$label, [string]$folder) {
    $apk = Get-ChildItem (Join-Path $root "app\build\outputs\apk\$folder") -Filter '*.apk' -ErrorAction SilentlyContinue | Select-Object -First 1

    Step "the $label APK has only the arm64-v8a and x86_64 libraries" {
        if (-not $apk) { throw "no $label APK; run without -SkipGradle first" }
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $zip = [System.IO.Compression.ZipFile]::OpenRead($apk.FullName)
        try {
            $abis = $zip.Entries | Where-Object { $_.FullName -like 'lib/*/*.so' } |
                ForEach-Object { $_.FullName.Split('/')[1] } | Sort-Object -Unique
        } finally { $zip.Dispose() }
        Write-Host "   ABIs found: $($abis -join ', ')"
        if (($abis -join ',') -ne 'arm64-v8a,x86_64') { throw "expected exactly arm64-v8a and x86_64, found: $($abis -join ', ')" }
    }

    Step "the $label native libraries are stripped (no debug information, which would carry the build computer's paths)" {
        if (-not $apk) { throw "no $label APK" }
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $zip = [System.IO.Compression.ZipFile]::OpenRead($apk.FullName)
        try {
            $unstripped = @()
            $libs = @($zip.Entries | Where-Object { $_.FullName -like 'lib/*/*.so' })
            foreach ($lib in $libs) {
                $stream = $lib.Open(); $copy = New-Object System.IO.MemoryStream
                try { $stream.CopyTo($copy) } finally { $stream.Dispose() }
                if ([System.Text.Encoding]::ASCII.GetString($copy.ToArray()).Contains('.debug_info')) { $unstripped += $lib.FullName }
            }
        } finally { $zip.Dispose() }
        Write-Host "   $($libs.Count) libraries read"
        if ($unstripped.Count -gt 0) { throw "not stripped (a .debug_info section): $($unstripped -join ', '); is the app's ndkVersion the NDK in the team's SDK?" }
    }

    Step "the $label native libraries are 16 KB aligned (zipalign -c -P 16)" {
        if (-not $apk) { throw "no $label APK" }
        $zipalign = Android-Tool 'zipalign.exe'
        Write-Host "   using $zipalign"
        $out = & $zipalign -c -P 16 -v 4 $apk.FullName 2>&1
        if ($LASTEXITCODE -ne 0) { throw "zipalign refused the APK: $($out | Select-Object -Last 3)" }
        Write-Host "   $($out | Select-Object -Last 1)"
    }

    Step "the $label manifest has no INTERNET, no storage permission and no WAKE_LOCK" {
        if (-not $apk) { throw "no $label APK" }
        $aapt2 = Android-Tool 'aapt2.exe'
        $perms = & $aapt2 dump permissions $apk.FullName 2>&1 | Where-Object { $_ -match 'permission' }
        $perms | ForEach-Object { Write-Host "   $_" }
        $banned = $perms | Where-Object { $_ -match "android\.permission\.(INTERNET|READ_EXTERNAL_STORAGE|WRITE_EXTERNAL_STORAGE|MANAGE_EXTERNAL_STORAGE|READ_MEDIA_\w+|ACCESS_NETWORK_STATE|WAKE_LOCK)" }
        if ($banned) { throw "forbidden permission: $($banned -join '; ')" }
    }
}

Check-Apk 'debug' 'debug'
Check-Apk 'phoneTest' 'phoneTest'

Step 'the phoneTest APK installs beside the real app: own id, own label, not debuggable, shrunk' {
    $apk = Get-ChildItem (Join-Path $root 'app\build\outputs\apk\phoneTest') -Filter '*.apk' -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $apk) { throw 'no phoneTest APK; run without -SkipGradle first' }
    $badging = & (Android-Tool 'aapt2.exe') dump badging $apk.FullName 2>&1
    if (-not ($badging | Select-String -SimpleMatch "package: name='com.tworabbitssoftware.foldmark.phonetest'")) { throw 'the application id is not com.tworabbitssoftware.foldmark.phonetest' }
    if (-not ($badging | Select-String -SimpleMatch "application-label:'Foldmark (test)'")) { throw "the launcher label is not 'Foldmark (test)'" }
    if ($badging | Select-String -SimpleMatch 'application-debuggable') { throw 'the phoneTest APK is debuggable' }
    if (-not ($badging | Select-String -SimpleMatch "versionName='") -or -not ($badging | Select-String -Pattern "versionName='[^']*-test'")) { throw "the version name does not end in -test" }
    # R8 ran: the app's own mapping file is there, and MuPDF's classes were kept under their own names.
    $mapping = Join-Path $root 'app\build\outputs\mapping\phoneTest\mapping.txt'
    if (-not (Test-Path $mapping)) { throw 'no R8 mapping file: the phoneTest build was not shrunk' }
    if (-not (Select-String -Path $mapping -Pattern '^com\.artifex\.mupdf\.fitz\.Document -> com\.artifex\.mupdf\.fitz\.Document:' -Quiet)) { throw "R8 renamed MuPDF's classes (the keep rule in engine/mupdf/consumer-rules.pro is not working)" }
}

Step 'the fonts built into MuPDF are the fonts the licence screen lists (F-87: each font the app contains)' {
    & (Join-Path $PSScriptRoot 'check-mupdf-fonts.ps1') -SelfTest
    if ($LASTEXITCODE -ne 0) { throw 'the finders of check-mupdf-fonts.ps1 do not find what their own cases say they must (see the lines above)' }
    & (Join-Path $PSScriptRoot 'check-mupdf-fonts.ps1')
    if ($LASTEXITCODE -ne 0) { throw "the MuPDF library holds other fonts than app/src/main/assets/licenses/mupdf-fonts.txt lists (see the lines above)" }
}

Step 'every library of the debug, phoneTest and Release builds has the licence its own POM names (F-87, OD-20)' {
    # The build wrote the list the licence screen shows (app/library-licences.txt applied to the real runtime classpath) into each variant it built; this checks each recorded licence against the library's POM.
    foreach ($variant in 'Debug', 'PhoneTest', 'Release') {
        & (Join-Path $PSScriptRoot 'check-library-licences.ps1') -Variant $variant
        if ($LASTEXITCODE -ne 0) { throw "a library's recorded licence differs from its POM in the $variant build (see the lines above)" }
    }
}

Step 'Gradle dependency verification is on and pins the MuPDF package' {
    $file = Join-Path $root 'gradle\verification-metadata.xml'
    if (-not (Test-Path $file)) { throw 'gradle/verification-metadata.xml is missing' }
    $text = Get-Content $file -Raw
    if ($text -notmatch '<verify-metadata>true</verify-metadata>') { throw 'verify-metadata is not true' }
    if ($text -notmatch 'com\.artifex\.mupdf' -or $text -notmatch 'fitz') { throw 'the MuPDF package is not in the verification file' }
    if ($text -notmatch 'fitz-1\.28\.5\.aar[^>]*>\s*<sha256 value="[0-9a-f]{64}"') { throw 'no SHA-256 for fitz-1.28.5.aar' }
    # Gradle enforces the file in every build above: a changed or unknown artifact makes that build fail.
}

Step 'PDF JavaScript is never enabled (check M9)' {
    # The name of the call that turns scripts on is written in two pieces so that this script does not contain it itself.
    $word = 'enable' + 'Js'
    $textFiles = Get-ChildItem $root -Recurse -File -Include '*.kt', '*.java', '*.kts', '*.aidl', '*.xml', '*.pro', '*.ps1', '*.toml' |
        Where-Object { $_.FullName -notmatch '[\\/](build|\.gradle|\.git|\.idea)[\\/]' }
    $found = $textFiles | Select-String -SimpleMatch $word
    if ($found) { throw "the word $word appears in the source (even a comment is refused): $($found[0].Path):$($found[0].LineNumber)" }
    # Every document the engine opens goes through DocumentOpener, and that file turns scripts off.
    $production = $textFiles | Where-Object { $_.Extension -in '.kt', '.java' -and $_.FullName -notmatch '[\\/]src[\\/](test|androidTest)[\\/]' }
    $opener = $production | Where-Object { $_.Name -eq 'DocumentOpener.kt' }
    if (-not $opener) { throw 'DocumentOpener.kt (the one place that opens documents) is missing' }
    $disable = $opener | Select-String -Pattern 'disableJs\s*\(' | Where-Object { $_.Line -notmatch '^\s*(//|\*|/\*)' }
    if (-not $disable) { throw 'DocumentOpener does not call disableJs() after opening a document' }
    # A file other than DocumentOpener may open a document only if it is in a src/debug source set (which never ships: the debug-only MuPdfWorkerService gives the tests MuPDF in a process of their
    # own, because the memory budget test measures the app's process) AND calls disableJs() too. Every file of any other source set (src/main above all) except DocumentOpener is refused, whatever it calls.
    $strays = $production | Where-Object { $_.Name -ne 'DocumentOpener.kt' } | Where-Object {
        -not ($_.FullName -match '[\\/]src[\\/]debug[\\/]' -and (Select-String -Path $_.FullName -Pattern 'disableJs\s*\(' | Where-Object { $_.Line -notmatch '^\s*(//|\*|/\*)' }))
    } | Select-String -Pattern '\bDocument\.openDocument\s*\('
    if ($strays) { throw "a document is opened outside DocumentOpener (only a src/debug file that also calls disableJs() may): $($strays[0].Path):$($strays[0].LineNumber)" }
}

Step 'Lint treats every warning as an error and no baseline forgives any' {
    # The plan's "no new lint warnings" is kept by zero warnings with warnings as errors, not by a baseline file.
    $build = Get-Content (Join-Path $root 'build.gradle.kts') -Raw
    if (([regex]::Matches($build, 'warningsAsErrors\s*=\s*true')).Count -lt 2) { throw 'warningsAsErrors is not on for both the library and the application modules' }
    $baselines = Get-ChildItem $root -Recurse -Filter 'lint-baseline.xml' | Where-Object { $_.FullName -notmatch '\\(build|\.gradle|\.git)\\' }
    if ($baselines) { throw "a lint baseline hides warnings: $($baselines[0].FullName)" }
}

Step 'the Gradle wrapper is pinned: distribution checksum and wrapper jar' {
    # Values published by Gradle for 9.9.2: https://services.gradle.org/distributions/gradle-9.9.2-bin.zip.sha256
    # and https://services.gradle.org/distributions/gradle-9.9.2-wrapper.jar.sha256 (also in https://services.gradle.org/versions/all).
    # When Gradle is upgraded, take the new values from the same two addresses.
    $distribution = '971fcd7150ca4ba04852c0b2ca0d2d0ab9468e14b03473eab19528809914c76b'
    $wrapperJar = '621008afc4f5d59357fcf06ffa644dd5aade5e091bdc363742710445f73cdaf8'
    $properties = Get-Content (Join-Path $root 'gradle\wrapper\gradle-wrapper.properties') -Raw
    if ($properties -notmatch "(?m)^distributionSha256Sum=$distribution\s*$") { throw 'gradle-wrapper.properties does not pin the Gradle 9.9.2 distribution checksum' }
    if ($properties -notmatch 'gradle-9\.9\.2-bin\.zip') { throw 'the wrapper does not use Gradle 9.9.2' }
    $actual = (Get-FileHash (Join-Path $root 'gradle\wrapper\gradle-wrapper.jar') -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actual -ne $wrapperJar) { throw "gradle-wrapper.jar is $actual, Gradle publishes $wrapperJar" }
}

Step 'no instrumented test uses a v1 Compose test rule (the v2 rule is androidx.compose.ui.test.junit4.v2)' {
    # The v1 rules (createEmptyComposeRule, createComposeRule, createAndroidComposeRule in androidx.compose.ui.test.junit4) run the screen's effects on an unconfined
    # dispatcher: a tap's continuation then wrote Compose state on a worker thread while the main thread drew, and a test crashed once in a few hundred runs
    # (tk-3628e1277813). A v1 call, imported or written out in full, fails the build. The v2 rules live in the `.v2` package, which this pattern does not match.
    $pattern = 'androidx\.compose\.ui\.test\.junit4\.(createEmptyComposeRule|createComposeRule|createAndroidComposeRule)\b'
    $hits = @(Get-ChildItem $root -Recurse -Include '*.kt', '*.kts' |
        Where-Object { $_.FullName -notmatch '\\(build|\.gradle|\.git)\\' } |
        Select-String -Pattern $pattern)
    if ($hits.Count -gt 0) {
        $list = ($hits | ForEach-Object { "$($_.Path.Substring($root.Length + 1)):$($_.LineNumber)" }) -join ', '
        throw "a v1 Compose test rule is used (use androidx.compose.ui.test.junit4.v2.*): $list"
    }
    Write-Host '   no v1 rule in the tree'
}

Step 'the run script waits for a system dialog to clear before it refuses a run (dry test, no phone: scripts\quality\system-dialog-cases.ps1)' {
    & (Join-Path $PSScriptRoot 'system-dialog-cases.ps1')
    if ($LASTEXITCODE -ne 0) { throw "$LASTEXITCODE system-dialog case(s) did not do what they should (see the lines above)" }
}

Step 'every instrumented test class is in a suite of the cloud-lab run (scripts\testlab-classes.txt; scripts\quality\testlab-classes-check.ps1), and the lab run script prints its commands in a dry run' {
    & (Join-Path $PSScriptRoot 'testlab-classes-check.ps1')
    if ($LASTEXITCODE -ne 0) { throw "$LASTEXITCODE problem(s) with scripts\testlab-classes.txt (see the lines above)" }
    $dry = & (Join-Path $PSScriptRoot '..\testlab-run.ps1') -DryRun -Suite all -Device 'model=check,version=29' *>&1 | Out-String
    if ($LASTEXITCODE -ne 0 -or ([regex]::Matches($dry, 'firebase test android run')).Count -ne 5) { throw "scripts\testlab-run.ps1 -DryRun -Suite all did not print its five firebase test commands:`n$dry" }
    $robo = & (Join-Path $PSScriptRoot '..\testlab-run.ps1') --dry-run --type robo -Device 'model=check,version=29' *>&1 | Out-String
    if ($LASTEXITCODE -ne 0 -or $robo -notmatch '--type robo') { throw "scripts\testlab-run.ps1 --dry-run --type robo did not print a robo command:`n$robo" }
    # with no device given, the default matrix (scripts\testlab-devices.txt) is used: six real phones
    $matrix = & (Join-Path $PSScriptRoot '..\testlab-run.ps1') -DryRun -Suite annotate *>&1 | Out-String
    if ($LASTEXITCODE -ne 0 -or ([regex]::Matches($matrix, '--device "model=[a-z0-9]+,version=\d+')).Count -ne 6) { throw "scripts\testlab-run.ps1 -DryRun -Suite annotate did not use the six devices of scripts\testlab-devices.txt:`n$matrix" }
}

Step 'the real-phone run script refuses an emulator and a phone that has the app, uninstalls at the end, and changes nothing of the phone (dry test, no phone: scripts\quality\real-device-run-cases.ps1)' {
    & (Join-Path $PSScriptRoot 'real-device-run-cases.ps1')
    if ($LASTEXITCODE -ne 0) { throw "$LASTEXITCODE real-device case(s) did not do what they should (see the lines above)" }
}

Step 'a device-test run says which tests skipped themselves, and fails when every test did (dry test, no phone: scripts\quality\instrument-outcome-cases.ps1)' {
    & (Join-Path $PSScriptRoot 'instrument-outcome-cases.ps1')
    if ($LASTEXITCODE -ne 0) { throw "$LASTEXITCODE skipped-test case(s) did not do what they should (see the lines above)" }
}

Step 'every source file starts with the SPDX licence line' {
    # the app's own native code (engine/mupdf/src/main/jni) too: its C and ndk-build files under a src folder (docs\ keeps logs of other projects' makefiles, which are not ours)
    $files = Get-ChildItem $root -Recurse -Include '*.kt', '*.kts', '*.aidl', '*.ps1', '*.java', '*.c', '*.h', '*.mk' |
        Where-Object { $_.FullName -notmatch '\\(build|\.gradle|\.git|\.cxx)\\' -and $_.FullName -notmatch '\\gradle\\wrapper\\' } |
        Where-Object { $_.Extension -notin '.c', '.h', '.mk' -or $_.FullName -match '\\src\\' }
    $missing = @()
    foreach ($f in $files) {
        $first = Get-Content $f.FullName -TotalCount 3 | Out-String
        if ($first -notmatch 'SPDX-License-Identifier: AGPL-3\.0-or-later') { $missing += $f.FullName.Substring($root.Length + 1) }
    }
    if ($missing.Count -gt 0) { throw "missing in: $($missing -join ', ')" }
    Write-Host "   $($files.Count) files checked"
}

if ($lockFile) { Remove-Item -LiteralPath $lockFile -Force -ErrorAction SilentlyContinue }
Write-Host ""
Write-Host "================ check.ps1 summary ================"
$results | ForEach-Object { Write-Host ("{0,-4} {1}" -f $_.Result, $_.Step) }
$failed = @($results | Where-Object { $_.Result -eq 'FAIL' })
if ($failed.Count -gt 0) {
    Write-Host ""
    Write-Host "$($failed.Count) step(s) failed."
    exit 1
}
Write-Host ""
Write-Host "All $($results.Count) steps passed."
exit 0

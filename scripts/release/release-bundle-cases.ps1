# SPDX-License-Identifier: AGPL-3.0-or-later
#
# The cases of the release build (a step of scripts\quality\check.ps1; no phone, no real key): they show that the release build stops when it should and that a release bundle passes
# the checks of scripts\release\build-release-bundle.ps1 when it should. Exit code 0 when every case did what it should.
#
#   1. without FOLDMARK_RELEASE_SIGNING, `gradlew :app:bundleRelease` fails at once, with the message that names the variable (and R8 never ran: it is not signed with the debug key);
#   1b. with other values in JAVA_HOME, ANDROID_HOME, ANDROID_SDK_ROOT and GRADLE_USER_HOME (as a machine-wide setting gives every fresh shell), the bundle script still uses the
#      team's and says which it replaced;
#   2. with FOLDMARK_RELEASE_SIGNING naming a file that does not exist, it fails with the message that says so;
#   3. with a THROWAWAY key (made here with keytool, in build\release-check, with a password made up for this run and deleted with the key), the release bundle is built and passes the script's checks:
#      bundletool validates it, the manifest has the application id, the versionCode asked for, targetSdk 36 or more, no permission (so no INTERNET), the native libraries are 64-bit and 16 KB aligned,
#      no FOLDMARK-HANDLE/-LAYOUT/-ANNOTATE/-FORMS tag is left in the classes, and it is signed with a key that is not the debug key;
#   4. the checks can fail: the same bundle checked for another versionCode is refused;
#   5. the same bundle with the words of the test APK's refresh line ("Refresh request", NFR-14) added to one of its dex files is refused;
#   6. and with the words added to its resource table (as one more, well-formed field, so that bundletool still reads the bundle);
#   7. the same bundle with the viewer's recomposition-counter tag (FOLDMARK-RECOMPOSE) added to one of its dex files is refused.

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
Set-Location $root
$failures = 0
function Case([string]$name, [bool]$ok, [string]$detail = '') {
    if ($ok) { Write-Host "   ok   $name" } else { Write-Host "   FAIL $name $detail"; $script:failures++ }
}

if (-not $env:JAVA_HOME) { throw 'JAVA_HOME is not set (the team JDK)' }
$work = Join-Path $root 'build\release-check'
$savedSigning = $env:FOLDMARK_RELEASE_SIGNING
try {
    Remove-Item $work -Recurse -Force -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force $work | Out-Null

    # 1. no key
    $env:FOLDMARK_RELEASE_SIGNING = ''
    $text = & .\gradlew.bat --console=plain ':app:bundleRelease' 2>&1 | Out-String
    Case 'without FOLDMARK_RELEASE_SIGNING the release bundle is not built' ($LASTEXITCODE -ne 0)
    Case '... and the message names the variable and the debug key' (($text -match 'FOLDMARK_RELEASE_SIGNING is not set') -and ($text -match 'never signed with the debug key'))
    Case '... and R8 never ran (the guard stops it first)' ($text -notmatch 'minifyReleaseWithR8')
    $text = & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'build-release-bundle.ps1') -Out (Join-Path $work 'none') 2>&1 | Out-String
    Case 'the bundle script stops with exit 2 and says why, before it builds' (($LASTEXITCODE -eq 2) -and ($text -match 'needs the release signing key') -and (-not (Test-Path (Join-Path $work 'none\*.aab'))))

    # 1b. the team's environment, whatever the shell inherited (tk-23925b5e080e: a machine-wide GRADLE_USER_HOME made the lead's first real bundle fail dependency
    #     verification): with other values in all four variables the script says it replaces each one, then goes on (here to "no bundle", so nothing is built)
    $names = 'JAVA_HOME', 'ANDROID_HOME', 'ANDROID_SDK_ROOT', 'GRADLE_USER_HOME'
    $saved = @{}
    foreach ($n in $names) { $saved[$n] = [Environment]::GetEnvironmentVariable($n); Set-Item -Path "env:$n" -Value (Join-Path $work "not-the-team-$n") }
    try {
        $text = & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'build-release-bundle.ps1') -Out (Join-Path $work 'none') -VerifyOnly (Join-Path $work 'not-there.aab') 2>&1 | Out-String
    } finally {
        foreach ($n in $names) { if ($saved[$n]) { Set-Item -Path "env:$n" -Value $saved[$n] } else { Remove-Item -Path "env:$n" -ErrorAction SilentlyContinue } }
    }
    Case 'the bundle script uses the team''s JDK, SDK and Gradle home even when the shell has others, and says so' ((@($names | Where-Object { $text -match "the environment's $_ \(.*not-the-team-$_\) is not the team's" }).Count -eq 4) -and ($text -match 'no bundle at'))

    # 2. a file that is not there
    $env:FOLDMARK_RELEASE_SIGNING = Join-Path $work 'not-there.properties'
    $text = & .\gradlew.bat --console=plain ':app:bundleRelease' 2>&1 | Out-String
    Case 'a FOLDMARK_RELEASE_SIGNING that names no file stops the build with the message that says so' (($LASTEXITCODE -ne 0) -and ($text -match 'names a file that does not exist'))

    # 3. a throwaway key
    $password = -join ((48..57 + 65..90 + 97..122) | Get-Random -Count 24 | ForEach-Object { [char]$_ })
    $keystore = Join-Path $work 'throwaway.jks'
    & (Join-Path $env:JAVA_HOME 'bin\keytool.exe') -genkeypair -keystore $keystore -storetype JKS -storepass $password -keypass $password -alias throwaway -keyalg RSA -keysize 2048 -validity 3 -dname 'CN=Foldmark throwaway key, O=check' 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'keytool could not make the throwaway key' }
    $props = Join-Path $work 'signing.properties'
    $storePath = $keystore.Replace('\', '/')
    Set-Content -Path $props -Encoding ASCII -Value @("storeFile=$storePath", "storePassword=$password", 'keyAlias=throwaway', "keyPassword=$password")
    $env:FOLDMARK_RELEASE_SIGNING = $props
    $outDir = Join-Path $work 'out'
    $text = & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'build-release-bundle.ps1') -Out $outDir -VersionCode 42 -VersionName '0.9.0-check' 2>&1 | Out-String
    Write-Host ($text -replace [regex]::Escape($password), '********')
    $exit = $LASTEXITCODE
    Case 'with a throwaway key the release bundle is built and passes every check of the script' ($exit -eq 0) "(exit $exit)"
    $aab = Get-ChildItem $outDir -Filter '*.aab' -ErrorAction SilentlyContinue | Select-Object -First 1
    Case '... there is a bundle named after its version, and its SHA-256 beside it' (($null -ne $aab) -and ($aab.Name -like 'foldmark-0.9.0-check-42-*.aab') -and (Test-Path "$($aab.FullName).sha256"))
    Case '... the script printed no password' (-not $text.Contains($password))

    # 4. the checks can fail
    if ($aab) {
        $wrong = & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'build-release-bundle.ps1') -Out $outDir -VerifyOnly $aab.FullName -VersionCode 43 2>&1 | Out-String
        Case 'the same bundle checked for another versionCode is refused' (($LASTEXITCODE -ne 0) -and ($wrong -match 'versionCode in the bundle is 42, not 43'))

        # 5. the guard against the test APK's on-screen line bites
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $withLine = Join-Path $work 'with-the-line.aab'
        Copy-Item $aab.FullName $withLine
        $zip = [System.IO.Compression.ZipFile]::Open($withLine, 'Update')
        try {
            $stream = ($zip.Entries | Where-Object { $_.FullName -match '/dex/[^/]+\.dex$' } | Select-Object -First 1).Open()
            try {
                [void]$stream.Seek(0, [System.IO.SeekOrigin]::End)
                $words = [System.Text.Encoding]::ASCII.GetBytes('Refresh request: off')
                $stream.Write($words, 0, $words.Length)
            } finally { $stream.Dispose() }
        } finally { $zip.Dispose() }
        $refused = & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'build-release-bundle.ps1') -Out $outDir -VerifyOnly $withLine -VersionCode 42 2>&1 | Out-String
        Case 'a bundle whose code holds "Refresh request" is refused' (($LASTEXITCODE -ne 0) -and ($refused -match "holds the words 'Refresh request'"))

        # 6. and the words in the resource table: field 1000 of the protobuf message, a string (a reader ignores a field it does not know)
        $inResources = Join-Path $work 'in-resources.aab'
        Copy-Item $aab.FullName $inResources
        $zip = [System.IO.Compression.ZipFile]::Open($inResources, 'Update')
        try {
            $table = $zip.Entries | Where-Object { $_.FullName -eq 'base/resources.pb' }
            $stream = $table.Open()
            try {
                [void]$stream.Seek(0, [System.IO.SeekOrigin]::End)
                $words = [System.Text.Encoding]::ASCII.GetBytes('Refresh request: off')
                [byte[]]$field = @(0xC2, 0x3E, $words.Length) + $words
                $stream.Write($field, 0, $field.Length)
            } finally { $stream.Dispose() }
        } finally { $zip.Dispose() }
        $refused = & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'build-release-bundle.ps1') -Out $outDir -VerifyOnly $inResources -VersionCode 42 2>&1 | Out-String
        Case 'a bundle whose resources hold "Refresh request" is refused' (($LASTEXITCODE -ne 0) -and ($refused -match "base/resources.pb holds the words 'Refresh request'"))

        # 7. the recomposition counter's tag in a dex: refused
        $withTag = Join-Path $work 'with-the-tag.aab'
        Copy-Item $aab.FullName $withTag
        $zip = [System.IO.Compression.ZipFile]::Open($withTag, 'Update')
        try {
            $stream = ($zip.Entries | Where-Object { $_.FullName -match '/dex/[^/]+\.dex$' } | Select-Object -First 1).Open()
            try {
                [void]$stream.Seek(0, [System.IO.SeekOrigin]::End)
                $words = [System.Text.Encoding]::ASCII.GetBytes('FOLDMARK-RECOMPOSE ViewerBody')
                $stream.Write($words, 0, $words.Length)
            } finally { $stream.Dispose() }
        } finally { $zip.Dispose() }
        $refused = & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'build-release-bundle.ps1') -Out $outDir -VerifyOnly $withTag -VersionCode 42 2>&1 | Out-String
        Case 'a bundle whose code holds the recomposition counter''s tag is refused' (($LASTEXITCODE -ne 0) -and ($refused -match 'holds the diagnostic tag FOLDMARK-RECOMPOSE'))
    }
} finally {
    $env:FOLDMARK_RELEASE_SIGNING = $savedSigning
    Remove-Item $work -Recurse -Force -ErrorAction SilentlyContinue   # the throwaway key and its password go with it
}
if ($failures -gt 0) { Write-Host "$failures release-build case(s) did not do what they should"; exit $failures }
Write-Host 'every release-build case did what it should'
exit 0

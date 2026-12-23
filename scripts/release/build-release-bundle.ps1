# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Builds the RELEASE bundle (the .aab that goes to Play) and checks it. docs\release\README.md says how it is used.
#
#   scripts\release\build-release-bundle.ps1 -Out <folder> [-VersionCode <n>] [-VersionName <text>] [-NoDaemon]
#   scripts\release\build-release-bundle.ps1 -Out <folder> -VerifyOnly <file.aab>     only the checks, on a bundle that exists
#
# The release signing key is NOT an argument and never on the command line: the environment variable FOLDMARK_RELEASE_SIGNING names a properties file
# (storeFile, storePassword, keyAlias, keyPassword) that only the build reads. Without it this script stops before it builds anything, and the Gradle build
# stops too: a release is never signed with the debug key. Nothing this script prints holds a password.
#
# What it does:
#   1. runs `gradlew :app:bundleRelease` with the team's environment (JDK 21, the team's SDK and Gradle home) and the version given by -VersionCode and -VersionName;
#   2. copies the bundle (and R8's mapping.txt, and the native symbols when there are any) to -Out, the bundle named foldmark-<versionName>-<versionCode>-<sha8>.aab;
#   3. checks the bundle (each check stops the script with its reason):
#        - bundletool validate, and bundletool dump manifest: the application id, versionCode (the one asked for), versionName, targetSdk (36 or more), the permissions (no INTERNET,
#          none but AndroidX Core's own-package signature permission DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION), not debuggable;
#        - every .so in it is a 64-bit library of arm64-v8a or x86_64 whose LOAD segments are aligned to 16 KB (p_align 0x4000 or more; the same offset and address modulo the alignment),
#          and is stripped (no .debug_info section: that would carry the build computer's paths);
#        - the debug-only diagnostic tags (FOLDMARK-HANDLE, FOLDMARK-LAYOUT, FOLDMARK-ANNOTATE, FOLDMARK-FORMS, FOLDMARK-RECOMPOSE) are in no class of it (R8 removes the Log.i calls of the release build, and the calls of the viewer's recomposition counter);
#        - the words "Refresh request" are in no class and no resource table of it: the test APK's on-screen line (NFR-14, app\src\diagnostic) is never in the store build;
#        - it is signed (jarsigner verifies it) and not with the debug key;
#   4. prints the SHA-256 of the bundle (and writes it next to it).

param(
    [Parameter(Mandatory)] [string]$Out,
    [ValidateRange(1, 2100000000)] [int]$VersionCode = 1,
    [string]$VersionName = '0.9.0',
    [string]$VerifyOnly = '',
    [switch]$NoDaemon
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path

# ---- the team's environment, ALWAYS (the seat start script sets the same values; the team's own folders under AGENTTALK_ROOT and FOLDMARK_TOOLS_DIR).
# Not only when a variable is unset: this computer also has machine-wide JAVA_HOME, ANDROID_HOME, ANDROID_SDK_ROOT (Android Studio's JDK and SDK) and GRADLE_USER_HOME
# (another Gradle home) that every fresh shell inherits. The lead's first real bundle, run from such a shell, used that Gradle home and failed dependency verification
# (junit-bom's .module files, which the team's home never fetched; tk-23925b5e080e). So a release is always built with the team's JDK, SDK and Gradle home, and the
# script says which value of the environment it replaced.
$team = if ($env:AGENTTALK_ROOT) { $env:AGENTTALK_ROOT } else { 'C:\Projects\pdfreader' }
$tools = if ($env:FOLDMARK_TOOLS_DIR) { $env:FOLDMARK_TOOLS_DIR } else { Join-Path $team 'tools' }
$teamEnvironment = [ordered]@{
    JAVA_HOME        = Join-Path $tools 'jdk-21'
    ANDROID_HOME     = Join-Path $tools 'android-sdk'
    ANDROID_SDK_ROOT = Join-Path $tools 'android-sdk'
    GRADLE_USER_HOME = Join-Path $team 'gradle-home'
}
foreach ($name in $teamEnvironment.Keys) {
    $given = [Environment]::GetEnvironmentVariable($name)
    $wanted = $teamEnvironment[$name]
    if ($given -and ($given.TrimEnd('\', '/') -ne $wanted.TrimEnd('\', '/'))) { Write-Host "the environment's $name ($given) is not the team's: this build uses $wanted" }
    Set-Item -Path "env:$name" -Value $wanted
}
if (-not (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) { throw "no JDK at JAVA_HOME ($env:JAVA_HOME)" }
if (-not (Test-Path $env:GRADLE_USER_HOME)) { throw "no team Gradle home at $env:GRADLE_USER_HOME (its caches are what dependency verification was set up with)" }
Add-Type -AssemblyName System.IO.Compression.FileSystem

function Say([string]$text) { Write-Host $text }

# ---- the checks on a bundle
function Run-Bundletool([string]$aab, [string]$what) {
    if ($aab -match '\s') { throw "the bundle's path has a space in it ($aab); bundletool is started through Gradle's --args, which splits on spaces" }
    Push-Location $root
    try {
        $text = & .\gradlew.bat -q --console=plain ':app:bundletool' "--args=$what --bundle=$aab" 2>&1 | Out-String
        if ($LASTEXITCODE -ne 0) { throw "bundletool $what failed:`n$text" }
        return $text
    } finally { Pop-Location }
}

function Get-ElfLoadSegments([byte[]]$b) {
    if ($b.Length -lt 64 -or $b[0] -ne 0x7f -or $b[1] -ne 0x45 -or $b[2] -ne 0x4c -or $b[3] -ne 0x46) { throw 'not an ELF file' }
    if ($b[4] -ne 2) { throw 'not a 64-bit ELF file (only the 64-bit ABIs ship)' }
    $phoff = [BitConverter]::ToInt64($b, 0x20)
    $phentsize = [BitConverter]::ToUInt16($b, 0x36)
    $phnum = [BitConverter]::ToUInt16($b, 0x38)
    for ($i = 0; $i -lt $phnum; $i++) {
        $o = [int]($phoff + $i * $phentsize)
        if ([BitConverter]::ToUInt32($b, $o) -eq 1) {
            [pscustomobject]@{ Offset = [BitConverter]::ToUInt64($b, $o + 8); Vaddr = [BitConverter]::ToUInt64($b, $o + 16); Align = [BitConverter]::ToUInt64($b, $o + 48) }
        }
    }
}

function Read-Entry($entry) {
    $stream = $entry.Open()
    try {
        $mem = New-Object System.IO.MemoryStream
        $stream.CopyTo($mem)
        return $mem.ToArray()
    } finally { $stream.Dispose() }
}

function Test-Bundle([string]$aab, [int]$expectedVersionCode) {
    Say '--- bundletool validate'
    $v = Run-Bundletool $aab 'validate'
    Say "   $(($v -split "`r?`n" | Where-Object { $_.Trim() } | Select-Object -First 1))"

    Say '--- bundletool dump manifest'
    $m = Run-Bundletool $aab 'dump manifest'
    function Attr([string]$name) { if ($m -match ('(?m)' + [regex]::Escape($name) + '="([^"]*)"')) { return $Matches[1] } return $null }
    $package = Attr 'package'
    $code = Attr 'android:versionCode'
    $name = Attr 'android:versionName'
    $target = Attr 'android:targetSdkVersion'
    $permissions = @([regex]::Matches($m, '<uses-permission[^>]*android:name="([^"]*)"') | ForEach-Object { $_.Groups[1].Value })
    Say "   package $package, versionCode $code, versionName $name, targetSdk $target"
    Say "   permissions: $(if ($permissions.Count) { $permissions -join ', ' } else { '(none)' })"
    if (-not $package -or -not $code -or -not $target) { throw "the manifest dump has no package, versionCode or targetSdk:`n$($m.Substring(0, [Math]::Min(600, $m.Length)))" }
    if ($package -ne 'com.tworabbitssoftware.foldmark') { throw "the application id is $package, not com.tworabbitssoftware.foldmark" }
    if ([int]$code -ne $expectedVersionCode) { throw "the versionCode in the bundle is $code, not $expectedVersionCode" }
    if ([int]$target -lt 36) { throw "targetSdk is $target; Play needs 36 or more" }
    if ($permissions -contains 'android.permission.INTERNET') { throw 'the bundle asks for the INTERNET permission (OD-07: nothing leaves the phone)' }
    # AndroidX Core adds one permission of the app's OWN package (a signature permission that only this app can hold, for broadcast receivers that are not exported); it is not a permission the person is asked for.
    $ownSignaturePermission = "$package.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
    $others = @($permissions | Where-Object { $_ -ne $ownSignaturePermission })
    if ($others.Count -gt 0) { throw "the bundle asks for permissions the app does not ask for: $($others -join ', ')" }
    if ($m -match 'android:debuggable="true"') { throw 'the bundle is debuggable' }
    # Look up (F-35, 0.9.3): the merged manifest keeps the one queries entry that lets the app list the apps that take text, and names no package. It is not a permission (the list above stays empty).
    $queries = @([regex]::Matches($m, '(?s)<queries>(.*?)</queries>') | ForEach-Object { $_.Groups[1].Value })
    if (-not ($queries -match 'android\.intent\.action\.PROCESS_TEXT' -and $queries -match 'android:mimeType="text/plain"')) { throw 'the bundle has lost the queries entry of Look up (PROCESS_TEXT, text/plain; F-35)' }
    # every intent in it asks about process-text and nothing else (an entry for another action would let the app list other apps)
    $queryActions = @([regex]::Matches(($queries -join ' '), '<action\s+android:name="([^"]*)"') | ForEach-Object { $_.Groups[1].Value })
    $other = @($queryActions | Where-Object { $_ -ne 'android.intent.action.PROCESS_TEXT' })
    if ($other.Count -gt 0) { throw "a queries entry asks about another action ($($other[0])): only the process-text intent of Look up is allowed (F-35)" }
    if ($queries -match '<provider ') { throw 'a queries entry names a provider: only the process-text intent of Look up is allowed (F-35)' }
    if ($queries -match '<package ') { throw 'a queries entry names a package: the app asks which apps are installed (F-35 allows only the process-text intent)' }
    Say '   queries: the process-text intent only'

    Say '--- native libraries: 64-bit only, LOAD segments 16 KB aligned'
    $zip = [System.IO.Compression.ZipFile]::OpenRead($aab)
    try {
        $libs = @($zip.Entries | Where-Object { $_.FullName -match '/lib/[^/]+/[^/]+\.so$' })
        if ($libs.Count -eq 0) { throw 'no native library in the bundle' }
        foreach ($lib in $libs) {
            $abi = ($lib.FullName -split '/')[-2]
            if ($abi -notin @('arm64-v8a', 'x86_64')) { throw "$($lib.FullName): an ABI that does not ship ($abi)" }
            $bytes = Read-Entry $lib
            $loads = @(Get-ElfLoadSegments $bytes)
            if ($loads.Count -eq 0) { throw "$($lib.FullName): no LOAD segment" }
            foreach ($seg in $loads) {
                if ($seg.Align -lt 16384) { throw ("{0}: a LOAD segment is aligned to {1} bytes, not 16384 (0x4000) or more" -f $lib.FullName, $seg.Align) }
                if (($seg.Offset % $seg.Align) -ne ($seg.Vaddr % $seg.Align)) { throw "$($lib.FullName): a LOAD segment's file offset and address differ modulo its alignment" }
            }
            # stripped: an unstripped library carries its debug information, and with it the paths of the computer that built it (tk-ae236818f2aa: the engine's own library, when the app knew no NDK)
            if ([System.Text.Encoding]::ASCII.GetString($bytes).Contains('.debug_info')) { throw "$($lib.FullName): not stripped (it has a .debug_info section)" }
            Say ("   {0}: {1} LOAD segments, alignment {2}" -f $lib.FullName, $loads.Count, ((($loads | ForEach-Object { '0x{0:x}' -f $_.Align }) | Select-Object -Unique) -join '/'))
        }

        Say '--- no debug-only diagnostic tag in any class'
        $latin = [System.Text.Encoding]::GetEncoding(28591)
        $dexes = @($zip.Entries | Where-Object { $_.FullName -match '/dex/[^/]+\.dex$' })
        if ($dexes.Count -eq 0) { throw 'no classes.dex in the bundle' }
        $tags = @('FOLDMARK-HANDLE', 'FOLDMARK-LAYOUT', 'FOLDMARK-ANNOTATE', 'FOLDMARK-FORMS', 'FOLDMARK-RECOMPOSE')
        foreach ($dex in $dexes) {
            $text = $latin.GetString((Read-Entry $dex))
            foreach ($tag in $tags) { if ($text.Contains($tag)) { throw "$($dex.FullName) holds the diagnostic tag ${tag}: R8 did not remove the Log.i calls (or the recomposition counter's calls) of the release build" } }
            if ($text.Contains('Refresh request')) { throw "$($dex.FullName) holds the words 'Refresh request': the test APK's on-screen line is in this bundle; the release build must compile the empty one (app\src\release), never app\src\diagnostic" }
        }
        Say "   none of $($tags -join ', ') in $($dexes.Count) dex file(s)"
        # and not as a string resource either, should the line's words ever move there
        $tables = @($zip.Entries | Where-Object { $_.FullName -match '(^|/)resources\.(pb|arsc)$' })
        if ($tables.Count -eq 0) { throw 'no resource table in the bundle' }
        foreach ($table in $tables) {
            if ($latin.GetString((Read-Entry $table)).Contains('Refresh request')) { throw "$($table.FullName) holds the words 'Refresh request': the test APK's on-screen line is in this bundle's resources" }
        }
        Say "   the words 'Refresh request' (the test APK's on-screen line) in none of them, nor in $($tables.Count) resource table(s)"
    } finally { $zip.Dispose() }

    Say '--- signature'
    $jarsigner = Join-Path $env:JAVA_HOME 'bin\jarsigner.exe'
    $signed = & $jarsigner -verify -certs -verbose:summary $aab 2>&1 | Out-String
    if ($signed -notmatch 'jar verified') { throw "the bundle's signature does not verify:`n$signed" }
    if ($signed -match 'CN=Android Debug') { throw 'the bundle is signed with the DEBUG key' }
    $dn = [regex]::Match($signed, 'X\.509, (CN=[^\r\n]*)').Groups[1].Value
    Say "   jar verified; signer $dn (never the debug key)"
}

# ---- only the checks
if ($VerifyOnly) {
    if (-not (Test-Path $VerifyOnly)) { throw "no bundle at $VerifyOnly" }
    Test-Bundle (Resolve-Path $VerifyOnly).Path $VersionCode
    Say 'VERIFIED'
    return
}

# ---- the build
if (-not $env:FOLDMARK_RELEASE_SIGNING -or -not (Test-Path $env:FOLDMARK_RELEASE_SIGNING)) {
    Write-Host 'The release build needs the release signing key: set FOLDMARK_RELEASE_SIGNING to the path of a properties file with storeFile, storePassword, keyAlias and keyPassword (docs\release\README.md). Nothing was built; a release is never signed with the debug key.'
    exit 2
}
New-Item -ItemType Directory -Force $Out | Out-Null
$Out = (Resolve-Path $Out).Path
Say "--- gradlew :app:bundleRelease (versionCode $VersionCode, versionName $VersionName)"
Push-Location $root
try {
    $gradleArgs = @(':app:bundleRelease', "-PfoldmarkVersionCode=$VersionCode", "-PfoldmarkVersionName=$VersionName", '--console=plain')
    if ($NoDaemon) { $gradleArgs += '--no-daemon' }
    & .\gradlew.bat @gradleArgs
    if ($LASTEXITCODE -ne 0) { throw "gradlew :app:bundleRelease exited with $LASTEXITCODE" }
    $built = Join-Path $root 'app\build\outputs\bundle\release\app-release.aab'
    if (-not (Test-Path $built)) { throw "no bundle at $built" }
    $sha = (Get-FileHash $built -Algorithm SHA256).Hash.ToLower()
    $dest = Join-Path $Out ('foldmark-{0}-{1}-{2}.aab' -f $VersionName, $VersionCode, $sha.Substring(0, 8))
    Copy-Item $built $dest -Force
    $mapping = Join-Path $root 'app\build\outputs\mapping\release\mapping.txt'
    if (Test-Path $mapping) { Copy-Item $mapping ($dest -replace '\.aab$', '-mapping.txt') -Force }
    $symbols = Join-Path $root 'app\build\outputs\native-debug-symbols\release\native-debug-symbols.zip'
    if (Test-Path $symbols) { Copy-Item $symbols ($dest -replace '\.aab$', '-native-debug-symbols.zip') -Force }
} finally { Pop-Location }

Test-Bundle $dest $VersionCode

Say '--- sha256'
$hash = (Get-FileHash $dest -Algorithm SHA256).Hash.ToLower()
Set-Content -Path "$dest.sha256" -Value "$hash  $(Split-Path $dest -Leaf)" -Encoding ASCII
Say "$hash  $(Split-Path $dest -Leaf)"
Say "BUILT $dest"

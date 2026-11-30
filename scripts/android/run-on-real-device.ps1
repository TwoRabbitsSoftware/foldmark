# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Runs our instrumented tests on ONE REAL, unrooted phone that is connected over adb (for example a Samsung Remote Test Lab phone through its Remote Debug Bridge).
# docs/testing/device-cloud.md, "Samsung RTL over ADB". The team's emulator script (run-instrumented.ps1) is for our own emulators: it starts and stops them, takes the slot lock,
# turns the animations off and puts the display and navigation settings right. **None of that is done to a real phone**, so this is a separate, smaller script:
#
#   - no emulator is started or stopped, no slot lock is taken, no memory check;
#   - no root (`adb root`), no `settings put`, no display size or density, no navigation overlay, no fold state: nothing of the phone's settings is changed by the script (the tests that
#     would change them skip themselves on a real phone: DeviceKind in the test code);
#   - it REFUSES to start when the app or its test APK is already installed on the phone (it would delete somebody's data when it uninstalls them at the end);
#   - **the app and its test APK are uninstalled at the end, always** (also when a test failed or the phone stopped answering), and the script says whether anything is left.
#
#   scripts\android\run-on-real-device.ps1 -Serial <the serial that `adb devices` shows> [-Suite core,viewer,annotate,screens-1,screens-2 | all] [-Tests <classes>] [-OutDir <folder>]
#                                          [-BigFile <path of a big PDF>] [-PullEvidence] [-DebugApk <path>] [-TestApk <path>] [-DryRun]
#
# SAMSUNG'S LAB DROPS THE LINK on a command it does not allow (seen on a real Galaxy A05: `content query`, `am force-stop` after it, `sh <script on the phone>`). This script therefore uses only
# commands that worked there, one adb call per command, and never a script on the phone. Run it from a shell where `adb` is the team's (Samsung's rdb needs it on the PATH) and, in Git Bash,
# with MSYS_NO_PATHCONV=1 (or /sdcard/... is rewritten to C:/Program Files/Git/sdcard/...). Whether `am instrument` is allowed was NOT known: try ONE small class first (-Tests OpenLockTest).
#
# -Suite    the classes of scripts\testlab-classes.txt (the device-safe set); default all: the five suites, MemoryBudgetInstrumentedTest among them (core).
# -Tests    explicit classes, short (InkInstrumentedTest) or full names, comma separated; instead of -Suite.
# -BigFile  a big PDF of the operator's own (the 100 MB, 1,000-page file of the spikes): pushed to /data/local/tmp/big-1000p-100mb.pdf, where the engine tests look for it, and removed at the end.
# -PullEvidence  also `adb pull` the files the tests left (screenshots, PDFs): `pull` was not known to be allowed, so it is off by default. The uninstall at the end removes them from the phone.
# -SkipFocusCheck  do not run `dumpsys window` (the window in front is read with it, to wait for a "not responding" box): `dumpsys window` was NOT tried on Samsung's lab (`dumpsys meminfo` and `gfxinfo` were),
#          so if the very first call of the run drops the link, run again with this switch. Without the check a box in front of the app is not noticed: look at the phone's screen.
# -DryRun   prints what would be done and calls no adb at all.
# Exit code: 0 the run says OK, 1 a test failed, 5 a problem (no such phone, an emulator, the app is already installed, an APK is missing, a system dialog that did not clear), 7 the phone stopped answering (VOID).

param(
    [Parameter(Mandatory = $true)][string]$Serial,
    [string[]]$Suite = @('all'),
    [string]$Tests = '',
    [string]$OutDir = '',
    [string]$BigFile = '',
    [switch]$PullEvidence,
    [switch]$SkipFocusCheck,
    [string]$DebugApk = '',
    [string]$TestApk = '',
    [string]$Adb = '',
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'emulator-slot.ps1')
. (Join-Path $PSScriptRoot 'system-dialog.ps1')
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$pkg = 'com.tworabbitssoftware.foldmark'
$testPackage = $pkg
$bigOnPhone = '/data/local/tmp/big-1000p-100mb.pdf'
$allSuites = @('core', 'viewer', 'annotate', 'screens-1', 'screens-2')
if (-not $Adb) { $Adb = if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe' } else { 'adb' } }
if (-not $DebugApk) { $DebugApk = Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk' }
if (-not $TestApk) { $TestApk = Join-Path $root 'app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk' }
if (-not $OutDir) { $OutDir = Join-Path $root ('build\real-device\' + ($Serial -replace '[^A-Za-z0-9._-]', '_')) }

if ($Serial -match '^emulator-\d+$') { Write-Host "The serial $Serial is an emulator: use scripts\android\run-instrumented.ps1 for the team's emulators. Not running."; exit 5 }

# ---- the classes
$classes = New-Object System.Collections.Generic.List[string]
if ($Tests) {
    foreach ($c in ($Tests -split ',')) { $t = $c.Trim(); if ($t) { $classes.Add($(if ($t.Contains('.')) { $t } else { "$testPackage.$t" })) } }
} else {
    $lists = @{}
    foreach ($line in Get-Content -LiteralPath (Join-Path $root 'scripts\testlab-classes.txt')) {
        $text = ($line -replace '#.*$', '').Trim()
        if (-not $text) { continue }
        $parts = $text -split '\s+'
        if (-not $lists.ContainsKey($parts[1])) { $lists[$parts[1]] = New-Object System.Collections.Generic.List[string] }
        $lists[$parts[1]].Add($parts[0])
    }
    $wanted = New-Object System.Collections.Generic.List[string]
    foreach ($s in $Suite) { foreach ($n in ($s -split ',')) { if ($n.Trim() -eq 'all') { $allSuites | ForEach-Object { $wanted.Add($_) } } elseif ($n.Trim()) { $wanted.Add($n.Trim()) } } }
    foreach ($s in $wanted) {
        if ($s -eq 'host' -or -not $lists.ContainsKey($s)) { Write-Host "no suite '$s' to run on a real phone (suites: $($allSuites -join ', '), or all)"; exit 5 }
        foreach ($c in $lists[$s]) { $classes.Add("$testPackage.$c") }
    }
}
if ($classes.Count -eq 0) { Write-Host 'nothing to run: give -Suite or -Tests'; exit 5 }
$targets = $classes -join ','

if ($DryRun) {
    Write-Host "DRY RUN: no adb is called. On the phone '$Serial' this would do, in order:"
    Write-Host "  1. adb -s $Serial devices          (the serial must be there, state 'device'; it is not an emulator)"
    Write-Host "  2. adb -s $Serial shell getprop ; dumpsys meminfo   (what the phone is: model, Android version, memory; reads only; an EMULATOR is refused here by ro.hardware ranchu/goldfish or ro.kernel.qemu 1)"
    Write-Host "  3. adb -s $Serial shell pm list packages $pkg   (REFUSES to go on when the app or its test APK is already installed)"
    if ($BigFile) { Write-Host "  4. adb -s $Serial push $BigFile $bigOnPhone" }
    Write-Host "  5. adb -s $Serial install -r -t $DebugApk ; install -r -t $TestApk"
    Write-Host "  6. adb -s $Serial shell input keyevent KEYCODE_WAKEUP ; wm dismiss-keyguard   (wakes the screen; no setting is changed)"
    Write-Host "  7. a system dialog in front is waited for (a look every 10 s, up to 2 minutes), as in run-instrumented.ps1 (it reads `dumpsys window`, UNTRIED on Samsung's lab: -SkipFocusCheck leaves it out)"
    Write-Host "  8. adb -s $Serial shell am instrument -w -e class <$($classes.Count) classes> $pkg.test/androidx.test.runner.AndroidJUnitRunner"
    Write-Host "  9. adb -s $Serial logcat -d (the phone's log of the run, read once)$(if ($PullEvidence) { " ; pull /sdcard/Android/data/$pkg/files/evidence $OutDir\evidence   (what the tests left; a failure to pull is only said)" } else { '   (the files the tests left are not pulled: add -PullEvidence)' })"
    Write-Host " 10. ALWAYS, at the end: adb -s $Serial uninstall $pkg.test ; adb -s $Serial uninstall $pkg$(if ($BigFile) { " ; rm $bigOnPhone" }) ; then pm list packages to say that nothing is left"
    Write-Host "The classes ($($classes.Count)): $targets"
    exit 0
}

# ---- a real run
# Samsung's lab watches the adb commands and DROPS THE LINK on a blocked one (seen on a real Samsung RTL phone: `content query`, `am force-stop` after it, and `sh <script on the phone>` dropped it;
# `install -r -t`, `push`, `getprop`, `wm`, `dumpsys meminfo|gfxinfo`, `input`, `pm list|uninstall`, `rm -f`, `logcat -d` worked). So this script uses only those kinds of command, one adb call for one
# command, and no script on the phone. Three things were NOT known when this was written (UNTRIED on Samsung's lab): `am instrument` (the run itself), `dumpsys window` (the window in front: -SkipFocusCheck leaves it out) and `pull` (so the files the tests left are pulled only with -PullEvidence).
foreach ($f in @($Adb, $DebugApk, $TestApk)) { if (($f -ne 'adb') -and -not (Test-Path -LiteralPath $f)) { Write-Host "missing: $f"; exit 5 } }
if ($BigFile -and -not (Test-Path -LiteralPath $BigFile)) { Write-Host "missing: $BigFile"; exit 5 }
New-Item -ItemType Directory -Force $OutDir | Out-Null
function A([string[]]$ArgList, [int]$Seconds = 30) { Invoke-AdbLimited $Adb (@('-s', $Serial) + $ArgList) $Seconds }
function Get-Focus { $r = A @('shell', 'dumpsys', 'window') 20; if ($r.TimedOut) { 'no answer within 20 s' } else { (($r.Output -split "`r?`n" | Select-String -Pattern 'mCurrentFocus=') | ForEach-Object { $_.Line.Trim() } | Select-Object -First 1) } }
# the phone's answer to a question that is known to be allowed (getprop): the link is up when it gives the Android level
function Test-PhoneAnswers { $r = A @('shell', 'getprop', 'ro.build.version.sdk') 15; return (-not $r.TimedOut -and $r.StdOut.Trim() -match '^\d+$') }
# our packages on the phone, or $null when the phone could not be asked (the link dropped): "nothing is left" is said only for a real, empty answer
function Get-InstalledOurs {
    $r = A @('shell', 'pm', 'list', 'packages', $pkg) 30
    if ($r.TimedOut -or $r.ExitCode -ne 0) { return $null }
    return @($r.StdOut -split "`r?`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match ('^package:' + [regex]::Escape($pkg) + '(\.test)?$') })
}

$exitCode = 5
$installedByMe = $false
$bigPushed = $false
try {
    $d = @((Invoke-AdbLimited $Adb @('devices') 20).StdOut -split "`r?`n" | Where-Object { $_ -match ('^' + [regex]::Escape($Serial) + '\s') })
    if ($d.Count -ne 1 -or $d[0] -notmatch '\sdevice$') { Write-Host "The phone '$Serial' is not there and ready (adb devices: $($d -join '; ')). Not running."; return }
    # an emulator is refused by what the phone says about itself, not only by the form of the serial (an emulator reached over `adb connect` has another one): `getprop` was allowed on Samsung's lab
    $hardware = (A @('shell', 'getprop', 'ro.hardware') 15).StdOut.Trim()
    $qemu = (A @('shell', 'getprop', 'ro.kernel.qemu') 15).StdOut.Trim()
    if (Test-EmulatorProperties $hardware $qemu) { Write-Host "The phone '$Serial' is an emulator (ro.hardware=$hardware, ro.kernel.qemu=$qemu): use scripts\android\run-instrumented.ps1 for the team's emulators. Not running."; return }
    foreach ($p in 'ro.product.manufacturer', 'ro.product.model', 'ro.build.version.release', 'ro.build.version.sdk', 'ro.product.cpu.abi', 'ro.config.low_ram', 'ro.build.fingerprint') { Write-Host ("  $p = " + (A @('shell', 'getprop', $p) 15).StdOut.Trim()) }
    Write-Host ("  memory: " + (((A @('shell', 'dumpsys', 'meminfo') 30).StdOut -split "`r?`n" | Where-Object { $_ -match '^\s*(Total RAM|Free RAM|Used RAM)' } | ForEach-Object { $_.Trim() }) -join '; '))
    $already = Get-InstalledOurs
    if ($null -eq $already) { Write-Host "The phone '$Serial' did not answer the question which packages it has. Not running."; return }
    if ($already.Count -gt 0) { Write-Host "The app or its test APK is ALREADY installed on '$Serial' ($($already -join ', ')). Not running: the uninstall at the end would delete somebody's data."; return }
    if ($BigFile) { [void](A @('push', $BigFile, $bigOnPhone) 600); $bigPushed = $true; Write-Host "pushed $BigFile to $bigOnPhone" }
    $installedByMe = $true   # from here on the end uninstalls (also when the install itself fails half way)
    (A @('install', '-r', '-t', $DebugApk) 300).Output | Out-File (Join-Path $OutDir 'install.txt') -Encoding utf8
    (A @('install', '-r', '-t', $TestApk) 300).Output | Out-File (Join-Path $OutDir 'install.txt') -Encoding utf8 -Append
    [void](A @('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP'))
    [void](A @('shell', 'wm', 'dismiss-keyguard'))
    Start-Sleep 2
    $focus = if ($SkipFocusCheck) { 'not looked at (-SkipFocusCheck)' } else { Get-Focus }
    Write-Host "focused window before the run: $focus"
    if (Test-SystemDialogFocus $focus) {
        $wait = Wait-ForSystemDialogToClear -Focus $focus -GetFocus { Get-Focus }
        if (-not $wait.Cleared) { Write-Host "A system dialog is in front ($($wait.Reason)). Not running."; return }
        Write-Host "the system dialog cleared by itself after $($wait.WaitedSeconds) s"
    }
    $result = Join-Path $OutDir 'instrument.txt'
    $instrument = Start-Process -FilePath $Adb -ArgumentList @('-s', $Serial, 'shell', 'am', 'instrument', '-w', '-e', 'class', $targets, "$pkg.test/androidx.test.runner.AndroidJUnitRunner") -NoNewWindow -PassThru -RedirectStandardOutput $result -RedirectStandardError "$result.err"
    $misses = 0
    $gaveUp = $false
    while (-not $instrument.WaitForExit(30000)) {
        if (Test-PhoneAnswers) { $misses = 0 } else { $misses++ }
        if ($misses -ge 4) {
            Write-Host "The phone '$Serial' has not answered for $misses checks in a row (the link may have been dropped). Stopping the run (this run's adb client only)."
            try { $instrument.Kill() } catch { }
            $gaveUp = $true
            break
        }
    }
    $instrument.WaitForExit()
    if (Test-Path "$result.err") { Get-Content "$result.err" | Add-Content $result; Remove-Item "$result.err" -ErrorAction SilentlyContinue }
    Get-Content $result | Select-Object -Last 15
    $text = Get-Content $result -Raw
    $ok = $text -match '(?m)^OK \((\d+) tests?\)'
    if ($ok) { Write-Host "RESULT OK: $($Matches[1]) tests on $Serial (a skipped test counts as run: look for the skips in $result)"; $exitCode = 0 }
    elseif ($gaveUp) { Write-Host "RESULT VOID on ${Serial}: the phone stopped answering (see $result)"; $exitCode = 7 }
    else { Write-Host "RESULT FAILED on $Serial (see $result)"; $exitCode = 1 }
    if (-not $gaveUp) {
        # the phone's log of the run (the app's own lines): ONE `logcat -d`, which the lab allows; nothing is cleared on the phone
        $log = A @('logcat', '-d', '-v', 'threadtime', '-t', '20000') 90
        if (-not $log.TimedOut -and $log.StdOut) { $log.StdOut | Out-File (Join-Path $OutDir 'logcat.txt') -Encoding utf8 }
        if ($PullEvidence) {
            $evidence = Join-Path $OutDir 'evidence'
            New-Item -ItemType Directory -Force $evidence | Out-Null
            $pull = A @('pull', "/sdcard/Android/data/$pkg/files/evidence", $evidence) 120
            if ($pull.TimedOut -or $pull.ExitCode -ne 0) { Write-Host "the files the tests left could not be pulled (said, not an error): $($pull.Output.Trim())" }
        }
    }
} catch {
    Write-Host ('ERROR: ' + ($_ | Out-String))
    $exitCode = 5
} finally {
    # NOTHING stays on somebody else's phone: the test APK and the app are uninstalled whatever happened, the big file removed, and the end says whether anything is left
    if ($installedByMe) {
        [void](A @('uninstall', "$pkg.test") 60)
        [void](A @('uninstall', $pkg) 60)
    }
    if ($bigPushed) { [void](A @('shell', 'rm', '-f', $bigOnPhone) 30) }
    if ($installedByMe -or $bigPushed) {
        $left = Get-InstalledOurs
        if ($null -eq $left) {
            Write-Host "COULD NOT CHECK what is left on the phone: it did not answer (the link may have been dropped). When the link is back: adb -s $Serial uninstall $pkg.test ; adb -s $Serial uninstall $pkg$(if ($bigPushed) { " ; adb -s $Serial shell rm -f $bigOnPhone" })"
            if ($exitCode -eq 0) { $exitCode = 5 }
        } elseif ($left.Count -gt 0) {
            Write-Host "STILL ON THE PHONE: $($left -join ', '). Remove it by hand: adb -s $Serial uninstall <package>"
            if ($exitCode -eq 0) { $exitCode = 5 }
        } else { Write-Host "left on the phone: nothing (the app and its test APK are uninstalled$(if ($bigPushed) { ', the big file was removed with rm -f' }))" }
    }
    exit $exitCode
}

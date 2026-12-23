# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Runs our instrumented tests on ONE REAL, unrooted phone that is connected over adb (for example a Samsung Remote Test Lab phone through its Remote Debug Bridge).
# docs/testing/device-cloud.md, "Samsung RTL over ADB". The team's emulator script (run-instrumented.ps1) is for our own emulators: it starts and stops them, takes the slot lock,
# turns the animations off and puts the display and navigation settings right. **None of that is done to a real phone**, so this is a separate, smaller script:
#
#   - no emulator is started or stopped, no slot lock is taken, no memory check;
#   - no root (`adb root`), no display size or density, no navigation overlay, no fold state: nothing of the phone's settings is changed by the script, except ONE pair that it puts back (the rotation:
#     read, locked to portrait for the run, restored at the end; -KeepRotation leaves it alone); the tests that would change settings skip themselves on a real phone: DeviceKind in the test code;
#   - before each step the screen is woken and unlocked (`input keyevent KEYCODE_WAKEUP`, `wm dismiss-keyguard`): lab phones sleep and lock fast;
#   - it REFUSES to start when the app or its test APK is already installed on the phone (it would delete somebody's data when it uninstalls them at the end);
#   - **the app and its test APK are uninstalled at the end, always** (also when a test failed or the phone stopped answering), and the script says whether anything is left.
#
#   scripts\android\run-on-real-device.ps1 -Serial <the serial that `adb devices` shows> [-Suite core,viewer,annotate,screens-1,screens-2 | all] [-Tests <classes>] [-OutDir <folder>]
#                                          [-BigFile <path of a big PDF>] [-PullEvidence] [-KeepRotation] [-DebugApk <path>] [-TestApk <path>] [-AppPackage <id>] [-DryRun]
#
# SAMSUNG'S LAB DROPS THE LINK on the bare words `sh` and `svc` in a command, and only on those (2026-12-01, another team's systematic check, agenttalk issue 992: `sh <script>`, `sh -c`, `svc power`, even
# `echo sh` cut it; `content query`, `am force-stop`, `settings put`, `cmd`, `run-as` and `input keyevent` did not; the first list of blocked commands, `content query` and `am force-stop`, came from a session
# whose link may already have been down). A person must then press Connect again in the browser. This script therefore never sends the bare word sh or svc in any command (no script on the phone, no
# `sh -c`, no `svc power`, no such word in a path or a log tag), and sends one adb call per command; the dry cases scan the script for those words. Run it from a shell where `adb` is the team's
# (Samsung's rdb needs it on the PATH) and, in Git Bash, with MSYS_NO_PATHCONV=1 (or /sdcard/... is rewritten to C:/Program Files/Git/sdcard/...). Try ONE small class first (-Tests OpenLockTest).
#
# -Suite    the classes of scripts\testlab-classes.txt (the device-safe set); default all: the five suites, MemoryBudgetInstrumentedTest among them (core).
# -Tests    explicit classes, short (InkInstrumentedTest) or full names, comma separated; instead of -Suite.
# -BigFile  a big PDF of the operator's own (the 100 MB, 1,000-page file of the spikes): pushed to /data/local/tmp/big-1000p-100mb.pdf, where the engine tests look for it, and removed at the end.
# -PullEvidence  also `adb pull` the files the tests left (screenshots, PDFs): `pull` was not known to be allowed, so it is off by default. The uninstall at the end removes them from the phone.
# -KeepRotation  do not touch the rotation. By default the script reads accelerometer_rotation and user_rotation (`settings get system`), locks the phone to portrait for the run (auto-rotate off, rotation 0:
#          a lab phone that was turned sideways by the web client would turn every test) and puts the two values back at the end, also after a failure; a value that is not a number is left alone.
# -SkipFocusCheck  do not run `dumpsys window` (the window in front is read with it, to wait for a "not responding" box; it worked on a Galaxy Z Fold6 and an A04 on 2026-12-01). Without the check a box in
#          front of the app is not noticed: look at the phone's screen.
# -AppPackage  the application id of the APK under test (its test APK is <id>.test). The default is the debug build. For the tested phoneTest build (shrunk, but debuggable: speed figures from it are upper
#          bounds, not what people get) give com.tworabbitssoftware.foldmark.phonetest with its pair as -DebugApk and -TestApk. Only the packages named by this id are installed, looked for and uninstalled.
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
    [switch]$KeepRotation,
    [string]$DebugApk = '',
    [string]$TestApk = '',
    [string]$AppPackage = 'com.tworabbitssoftware.foldmark',
    [string]$Adb = '',
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'emulator-slot.ps1')
. (Join-Path $PSScriptRoot 'system-dialog.ps1')
. (Join-Path $PSScriptRoot 'real-device-answers.ps1')
. (Join-Path $PSScriptRoot 'instrument-outcome.ps1')
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
# the test classes' own names: the same whatever the application id is
$testPackage = 'com.tworabbitssoftware.foldmark'
if ($AppPackage -notin $testPackage, "$testPackage.phonetest") { Write-Host "-AppPackage is $testPackage (the debug build) or $testPackage.phonetest, not '$AppPackage'. Not running."; exit 5 }
if ($AppPackage -ne $testPackage -and -not ($DebugApk -and $TestApk)) { Write-Host 'with -AppPackage, give its APK pair as -DebugApk and -TestApk (the defaults are the debug build). Not running.'; exit 5 }
$pkg = $AppPackage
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
    Write-Host "  6. BEFORE EACH STEP (5, 7, 8, 9, 10 and the uninstall): adb -s $Serial shell input keyevent KEYCODE_WAKEUP ; wm dismiss-keyguard   (wakes and unlocks the screen: lab phones sleep and lock fast; no setting is changed)"
    Write-Host "  7. a system dialog in front is waited for (a look every 10 s, up to 2 minutes), as in run-instrumented.ps1 (it reads `dumpsys window`, which worked on a Galaxy Z Fold6 and an A04: -SkipFocusCheck leaves it out)"
    Write-Host "  8. touch: adb -s $Serial shell input keyevent KEYCODE_HOME (Home first, so that no full-screen app is in front), then input tap 1 1 ; dumpsys input   (the tap is accepted and a touch screen is listed? only said, it never stops the run)"
    if ($KeepRotation) { Write-Host "  9. rotation: left alone (-KeepRotation)" }
    else { Write-Host "  9. rotation: adb -s $Serial shell settings get system accelerometer_rotation ; user_rotation (read), then settings put system accelerometer_rotation 0 ; user_rotation 0 (portrait, for the run), and at the end both are put back as they were (a value that is not a number is left alone)" }
    Write-Host " 10. adb -s $Serial shell am instrument -w -r -e class <$($classes.Count) classes> $pkg.test/androidx.test.runner.AndroidJUnitRunner"
    Write-Host " 11. adb -s $Serial logcat -d (the phone's log of the run, read once)$(if ($PullEvidence) { " ; pull /sdcard/Android/data/$pkg/files/evidence $OutDir\evidence   (what the tests left; a failure to pull is only said)" } else { '   (the files the tests left are not pulled: add -PullEvidence)' })"
    Write-Host " 12. ALWAYS, at the end: adb -s $Serial uninstall $pkg.test ; adb -s $Serial uninstall $pkg$(if ($BigFile) { " ; rm $bigOnPhone" }) ; then pm list packages to say that nothing is left; and LAST the rotation put back (after the uninstall and in a try of its own: nothing it does can stop the uninstall)"
    Write-Host "None of these commands holds one of the two words that Samsung's lab cuts the link on (see the header of this script)."
    Write-Host "The classes ($($classes.Count)): $targets"
    exit 0
}

# ---- a real run
# Samsung's lab DROPS THE LINK on the bare words `sh` and `svc` in a command, and on nothing else that was found (see the header). This script sends neither word anywhere, one adb call for one command,
# and no script on the phone. `am instrument` and `dumpsys window` worked on a Galaxy Z Fold6 and an A04 (2026-12-01); `pull` was not tried (so the files the tests left are pulled only with -PullEvidence).
foreach ($f in @($Adb, $DebugApk, $TestApk)) { if (($f -ne 'adb') -and -not (Test-Path -LiteralPath $f)) { Write-Host "missing: $f"; exit 5 } }
if ($BigFile -and -not (Test-Path -LiteralPath $BigFile)) { Write-Host "missing: $BigFile"; exit 5 }
New-Item -ItemType Directory -Force $OutDir | Out-Null
function A([string[]]$ArgList, [int]$Seconds = 30) { Invoke-AdbLimited $Adb (@('-s', $Serial) + $ArgList) $Seconds }
function Get-Focus { $r = A @('shell', 'dumpsys', 'window') 20; if ($r.TimedOut) { 'no answer within 20 s' } else { (($r.Output -split "`r?`n" | Select-String -Pattern 'mCurrentFocus=') | ForEach-Object { $_.Line.Trim() } | Select-Object -First 1) } }
# the phone's answer to a question that is known to be allowed (getprop): the link is up when it gives the Android level
function Test-PhoneAnswers { $r = A @('shell', 'getprop', 'ro.build.version.sdk') 15; return (-not $r.TimedOut -and $r.StdOut.Trim() -match '^\d+$') }
# our packages on the phone, or $null when the phone could not be asked (the link dropped): "nothing is left" is said only for a real, empty answer. A slow lab link takes its time (an install over one
# took 100 s), so the question gets 90 s; the answer is judged by its text and not by the exit code (Read-PackageAnswer, real-device-answers.ps1), and an EMPTY list is an answer: it comes back
# as an empty array and not as $null (the first version returned a bare empty array, which PowerShell turns into $null: "did not answer", exit 5, on every phone that did not have the app).
function Get-InstalledOurs {
    $r = A @('shell', 'pm', 'list', 'packages', $pkg) 90
    return , (Read-PackageAnswer $r $pkg { Test-PhoneAnswers })
}
# the screen woken and unlocked before a step (lab phones sleep and lock fast; a swipe may not unlock, `wm dismiss-keyguard` does); an answer is not needed, a phone that does not answer is found by the step itself
function Invoke-Wake {
    [void](A @('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP') 20)
    [void](A @('shell', 'wm', 'dismiss-keyguard') 20)
}
# the rotation as the phone has it now: auto-rotate (accelerometer_rotation) and the fixed rotation (user_rotation), each a number or $null
function Get-RotationSettings {
    [pscustomobject]@{
        Auto = (ConvertTo-RotationSetting (A @('shell', 'settings', 'get', 'system', 'accelerometer_rotation') 20).StdOut)
        User = (ConvertTo-RotationSetting (A @('shell', 'settings', 'get', 'system', 'user_rotation') 20).StdOut)
    }
}
function Set-RotationSetting([string]$Name, [int]$Value) { [void](A @('shell', 'settings', 'put', 'system', $Name, "$Value") 20) }

$exitCode = 5
$installedByMe = $false
$bigPushed = $false
$rotationBefore = $null     # what the phone had, when the script has changed the rotation (and so puts it back)
try {
    $d = @((Invoke-AdbLimited $Adb @('devices') 20).StdOut -split "`r?`n" | Where-Object { $_ -match ('^' + [regex]::Escape($Serial) + '\s') })
    if ($d.Count -ne 1 -or $d[0] -notmatch '\sdevice$') { Write-Host "The phone '$Serial' is not there and ready (adb devices: $($d -join '; ')). Not running."; return }
    # an emulator is refused by what the phone says about itself, not only by the form of the serial (an emulator reached over `adb connect` has another one): `getprop` was allowed on Samsung's lab
    $hardware = (A @('shell', 'getprop', 'ro.hardware') 15).StdOut.Trim()
    $qemu = (A @('shell', 'getprop', 'ro.kernel.qemu') 15).StdOut.Trim()
    if (Test-EmulatorProperties $hardware $qemu) { Write-Host "The phone '$Serial' is an emulator (ro.hardware=$hardware, ro.kernel.qemu=$qemu): use scripts\android\run-instrumented.ps1 for the team's emulators. Not running."; return }
    foreach ($p in 'ro.product.manufacturer', 'ro.product.model', 'ro.build.version.release', 'ro.build.version.sdk', 'ro.product.cpu.abi', 'ro.config.low_ram', 'ro.build.fingerprint') { Write-Host ("  $p = " + (A @('shell', 'getprop', $p) 15).StdOut.Trim()) }
    Write-Host ("  memory: " + (((A @('shell', 'dumpsys', 'meminfo') 30).StdOut -split "`r?`n" | Where-Object { $_ -match '^\s*(Total RAM|Free RAM|Used RAM)' } | ForEach-Object { $_.Trim() }) -join '; '))
    Invoke-Wake
    $already = Get-InstalledOurs
    if ($null -eq $already) { Write-Host "The phone '$Serial' did not answer the question which packages it has (nothing came back in 90 s, or the answer was an error: the link may have been dropped). Not running."; return }
    if ($already.Count -gt 0) { Write-Host "The app or its test APK is ALREADY installed on '$Serial' ($($already -join ', ')). Not running: the uninstall at the end would delete somebody's data."; return }
    if ($BigFile) { Invoke-Wake; [void](A @('push', $BigFile, $bigOnPhone) 600); $bigPushed = $true; Write-Host "pushed $BigFile to $bigOnPhone" }
    $installedByMe = $true   # from here on the end uninstalls (also when the install itself fails half way)
    Invoke-Wake
    (A @('install', '-r', '-t', $DebugApk) 300).Output | Out-File (Join-Path $OutDir 'install.txt') -Encoding utf8
    Invoke-Wake
    (A @('install', '-r', '-t', $TestApk) 300).Output | Out-File (Join-Path $OutDir 'install.txt') -Encoding utf8 -Append
    Invoke-Wake
    Start-Sleep 2
    $focus = if ($SkipFocusCheck) { 'not looked at (-SkipFocusCheck)' } else { Get-Focus }
    Write-Host "focused window before the run: $focus"
    if (Test-SystemDialogFocus $focus) {
        $wait = Wait-ForSystemDialogToClear -Focus $focus -GetFocus { Get-Focus }
        if (-not $wait.Cleared) { Write-Host "A system dialog is in front ($($wait.Reason)). Not running."; return }
        Write-Host "the system dialog cleared by itself after $($wait.WaitedSeconds) s"
    }
    # does a touch reach the phone? (only said.) Home first, so that no full-screen app is in front (a tap at a corner could press it); the tap then goes to the top left corner of the status bar, where nothing is to press
    Invoke-Wake
    [void](A @('shell', 'input', 'keyevent', 'KEYCODE_HOME') 20)
    Start-Sleep 1
    $touch = Read-TouchAnswer (A @('shell', 'input', 'tap', '1', '1') 20) (A @('shell', 'dumpsys', 'input') 30)
    Write-Host "touch: $($touch.Verdict): $($touch.Detail)"
    # the rotation: read, locked to portrait for the run, put back at the very end (in the finally block below, after the uninstall)
    if ($KeepRotation) { Write-Host 'rotation: left alone (-KeepRotation)' } else {
        $now = Get-RotationSettings
        Write-Host "rotation before: accelerometer_rotation=$($now.Auto) user_rotation=$($now.User)"
        if ($null -ne $now.Auto -and $null -ne $now.User) {
            $rotationBefore = $now   # set BEFORE the first change, so that a change that stops half way is put back too
            Set-RotationSetting 'accelerometer_rotation' 0
            Set-RotationSetting 'user_rotation' 0
        } else { Write-Host 'rotation: a value could not be read as a number: the rotation is left alone' }
    }
    Invoke-Wake
    $result = Join-Path $OutDir 'instrument.txt'
    $instrument = Start-Process -FilePath $Adb -ArgumentList @('-s', $Serial, 'shell', 'am', 'instrument', '-w', '-r', '-e', 'class', $targets, "$pkg.test/androidx.test.runner.AndroidJUnitRunner") -NoNewWindow -PassThru -RedirectStandardOutput $result -RedirectStandardError "$result.err"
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
    # which tests skipped themselves (on a real phone most of all: a test that needs an emulator skips there), and whether the run passed, failing safe (instrument-outcome.ps1)
    $outcome = Get-InstrumentOutcome $text
    $verdict = Get-RunVerdict $text $outcome
    $ok = $verdict.Ok
    Format-InstrumentOutcome $outcome | ForEach-Object { Write-Host $_ }
    if ($ok) { Write-Host "RESULT OK: $($verdict.Count) tests on $Serial ($($outcome.Skipped) of them skipped themselves: see the SKIPPED lines above and $result)"; $exitCode = 0 }
    elseif ($gaveUp) { Write-Host "RESULT VOID on ${Serial}: the phone stopped answering (see $result)"; $exitCode = 7 }
    else { Write-Host ("RESULT FAILED on ${Serial}: " + $(if ($verdict.Reason) { "$($verdict.Reason) " } else { '' }) + "(see $result)"); $exitCode = 1 }
    if (-not $gaveUp) {
        # the phone's log of the run (the app's own lines): ONE `logcat -d`, which the lab allows; nothing is cleared on the phone
        Invoke-Wake
        $log = A @('logcat', '-d', '-v', 'threadtime', '-t', '20000') 90
        if (-not $log.TimedOut -and $log.StdOut) { $log.StdOut | Out-File (Join-Path $OutDir 'logcat.txt') -Encoding utf8 }
        if ($PullEvidence) {
            $evidence = Join-Path $OutDir 'evidence'
            New-Item -ItemType Directory -Force $evidence | Out-Null
            Invoke-Wake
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
        Invoke-Wake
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
    # the rotation goes back LAST, in a try of its own: whatever it does (a slow phone, an error) can never stop the uninstall above, which matters more (Restore-Rotation does not throw either)
    if ($null -ne $rotationBefore) {
        try { Write-Host (Restore-Rotation $rotationBefore { param($Name, $Value) Set-RotationSetting $Name $Value } { Get-RotationSettings }) }
        catch { Write-Host "COULD NOT PUT THE ROTATION BACK ($($_.Exception.Message)): put it back by hand in the phone's settings" }
    }
    exit $exitCode
}

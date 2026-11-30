# SPDX-License-Identifier: AGPL-3.0-or-later
#
# INV-1 row 10 with a REAL kill (technical-approach section 5, step 4). An instrumented test runs inside the app it would kill, so this script drives it from
# the host, for each scenario of KillScenarios:
#
#   1. am instrument ... -e phase start     the app runs the save (or the Restore) and stops at an exact step, leaving a marker file;
#   2. kill -9 <the app's process>          the host kills it (a kill is not a power cut: power loss stays UNTESTED);
#   3. am instrument ... -e phase verify    a new process looks at what the files left behind and finishes or asks, as the next start does.
#
# One more scenario is the whole M1 path with the real engine, through the screens: e2e-highlight-save (EndToEndKillInstrumentedTest). A person opens a file,
# highlights a word, taps Save; the copy to the user's file is stopped halfway and the process is killed; a new process shows D-17 and Finish saving
# completes the save. The files it leaves are then checked here with check-pdf.ps1: qpdf --check clean, the first bytes are the old file's, and Poppler's
# render of page 1 differs from the old file's (the highlight is drawn).
#
# It expects ONE emulator that run-instrumented.ps1 started (it is called from there with -Kill) and the APKs already installed. It does not start or stop
# an emulator and does not touch the lock.
#
#   scripts\android\kill-scenarios.ps1 -Avd pdf-phone -OutDir build\android [-AdbRoot] [-Only after-journal] [-Slot 1|2]
#
# -Slot says which of the team's two emulators (1 = emulator-5554, 2 = emulator-5556); without it the serial that run-instrumented.ps1 set (ANDROID_SERIAL) is used,
# else slot 1. The kills are made INSIDE that emulator (adb -s <serial> shell kill), so only its own app process can be killed.
#
# On Android 10 `run-as ... kill` is refused, so use -AdbRoot there (the AVD must be a userdebug image): the kill and the marker file then go through adb root.
# Exit code 0 when every scenario passed.

param(
    [string]$Avd = 'pdf-phone',
    [string]$OutDir = '',
    [switch]$AdbRoot,
    [string]$Only = '',
    [ValidateSet(0, 1, 2)][int]$Slot = 0,
    [string]$LockFile = '',
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
$pkg = 'com.tworabbitssoftware.foldmark'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
. (Join-Path $PSScriptRoot 'emulator-slot.ps1')
# The emulator of ONE slot only: -Slot 1|2, or the run script's choice (ANDROID_SERIAL), else slot 1. Every adb call below, the app's process and the kill included,
# then goes to that serial; the other slot's emulator is never reached. A -Avd that is not the AVD behind the serial is refused.
# Only on a slot whose lock is this seat's, checked before any adb call (exit 8; -Force is for the lead)
if (-not (Test-SlotLockIsMine -Slot $Slot -LockFile $LockFile -Force:$Force -Avd $(if ($PSBoundParameters.ContainsKey('Avd')) { $Avd } else { '' }))) { exit 8 }
$savedSerial = $env:ANDROID_SERIAL   # Set-DeviceSlot sets it for this script only: it is put back at the end, whatever happens (two-emulators round 2, MIN-1)
function Adb { Invoke-AdbBounded $adb $args 90 }
function AdbAll { Invoke-AdbBounded $adb $args 90 $true }   # stdout AND stderr together: the former `2>&1` calls
$slotInfo = Set-DeviceSlot -Slot $Slot -Adb $adb
try {
$seenAvd = Get-DeviceAvdName $adb $slotInfo.Serial
Write-Host "kill scenarios on slot $($slotInfo.Slot) ($($slotInfo.Serial), AVD $seenAvd)"
if ($PSBoundParameters.ContainsKey('Avd') -and $seenAvd -and $seenAvd -ne $Avd) {
    Write-Host "The emulator on $($slotInfo.Serial) is the AVD '$seenAvd', not '$Avd'. Nothing was killed."
    exit 1
}
if (-not $OutDir) { $OutDir = Join-Path (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path 'build\android' }
New-Item -ItemType Directory -Force $OutDir | Out-Null
# The kills need adb root on Android 10 and older (`run-as ... kill` is refused there): it is turned on BY DEFAULT for them (the reviewer's F-9), and when root is not possible the run FAILS with a clear message
# instead of printing kills that never happened.
$sdk = 0
[void][int]::TryParse(((Adb shell getprop ro.build.version.sdk) -join '').Trim(), [ref]$sdk)
# FOLDMARK_KILL_NO_ROOT=1 turns the default off: ONLY to show that a refused kill fails the scenario (the test of that rule)
if ($sdk -gt 0 -and $sdk -le 29 -and -not $AdbRoot -and $env:FOLDMARK_KILL_NO_ROOT -ne '1') { $AdbRoot = [switch]$true; Write-Host "Android API ${sdk}: the kills go through adb root (run-as is refused here)" }
if ($AdbRoot -and $env:FOLDMARK_KILL_NO_ROOT -ne '1') {
    AdbAll root | Out-Null
    Start-Sleep 3
    Adb wait-for-device | Out-Null
    $who = ((Adb shell id) -join ' ')
    if ($who -notmatch 'uid=0') {
        Write-Host "The kill scenarios need adb root on this phone and it is not possible here (id: $who). The AVD must be a userdebug image. Nothing was killed, so nothing is claimed."
        exit 1
    }
}
$refusedKills = 0
$class = "$pkg.KillScenarioInstrumentedTest#scenario"
$e2eName = 'e2e-highlight-save'
$e2eClass = "$pkg.EndToEndKillInstrumentedTest#scenario"
# WO-20 round 2: a kill during fast writing with ink (eight strokes one right after the other; the strokes that are there after the next start are the first ones drawn, none missing in the middle)
$inkName = 'e2e-ink-fast-strokes'
$inkClass = "$pkg.InkKillInstrumentedTest#scenario"
# WO-27: a flowing book (EPUB) at the phone's layout, the place note written, the process killed; the next start opens it at another layout and the place is where the bookmark finds the same text
$flowName = 'e2e-flow-place'
$flowClass = "$pkg.FlowPlaceKillInstrumentedTest#scenario"
# the protected recovered copy (the next recovery order): a kill while the copy is being written to the user's new file
$recoveredName = 'recovered-protected-mid-copy'
$recoveredClass = "$pkg.RecoveredCopyKillInstrumentedTest#scenario"
$runner = "$pkg.test/androidx.test.runner.AndroidJUnitRunner"
$scenarios = @('after-pending-file', 'after-changed-check', 'after-backup', 'after-journal', 'before-copy', 'after-copy-attempt', 'after-mark', 'before-delete',
    'after-delete', 'mid-copy', 'auto-mid-copy', 'restore-after-decision', 'restore-after-ledger-reset', 'annotations-mid-copy', $recoveredName, $e2eName, $inkName, $flowName)
if ($Only) { $scenarios = @($scenarios | Where-Object { $_ -eq $Only }) }

function Read-Marker([string]$name) {
    $path = "files/kill-scenarios/$name/REACHED"
    if ($AdbRoot) { return (Adb shell cat "/data/data/$pkg/$path") -join '' }
    return (Adb shell run-as $pkg cat $path) -join ''
}

function Same-Pid([string]$pid1) { ((Adb shell pidof $pkg) -join '').Trim() -split '\s+' | Where-Object { $_ -eq $pid1 } }

# Kills the app's process. A kill that is REFUSED ("Operation not permitted": `run-as ... kill` on Android 10 without root) is a failure, never a PASS (the reviewer's F-9, lesson kn-cde30ebc3deb):
# the result says whether the process is really gone and what the phone answered.
function Kill-App {
    $pid1 = ((Adb shell pidof $pkg) -join '').Trim() -split '\s+' | Where-Object { $_ } | Select-Object -First 1
    if (-not $pid1) { return [pscustomobject]@{ Killed = $false; Refused = $false; Text = 'the app was not running, so there was nothing to kill' } }
    $text = if ($AdbRoot) { (AdbAll shell kill -9 $pid1 | Out-String) } else { (AdbAll shell run-as $pkg kill -9 $pid1 | Out-String) }
    Start-Sleep 1
    $stillThere = [bool](Same-Pid $pid1)
    if ($stillThere) { $text += (AdbAll shell kill -9 $pid1 | Out-String); Start-Sleep 1; $stillThere = [bool](Same-Pid $pid1) }
    $refused = ($text -match 'not permitted|Permission denied|permission denied|Operation not permitted') -or $stillThere
    return [pscustomobject]@{ Killed = (-not $stillThere); Refused = $refused; Text = $text.Trim() }
}

$results = @()
foreach ($name in $scenarios) {
    $log = Join-Path $OutDir "kill-$Avd-$name.txt"
    "== $name" | Set-Content $log
    $class = if ($name -eq $e2eName) { $e2eClass } elseif ($name -eq $inkName) { $inkClass } elseif ($name -eq $flowName) { $flowClass } elseif ($name -eq $recoveredName) { $recoveredClass } else { "$pkg.KillScenarioInstrumentedTest#scenario" }
    # a clean start for this scenario
    Adb shell am force-stop $pkg | Out-Null
    # a marker left by an earlier run would look like "the step was reached" at once and the process would be killed too early
    if ($AdbRoot) { Adb shell rm -f "/data/data/$pkg/files/kill-scenarios/$name/REACHED" | Out-Null } else { AdbAll shell run-as $pkg rm -f "files/kill-scenarios/$name/REACHED" | Out-Null }
    # 1. start phase, in the background (it never returns by itself: the app waits to be killed)
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $adb
    $psi.Arguments = "-s $($slotInfo.Serial) shell am instrument -w -e class $class -e scenario $name -e phase start $runner"
    $psi.RedirectStandardOutput = $true
    $psi.UseShellExecute = $false
    $proc = [System.Diagnostics.Process]::Start($psi)
    $reached = $false
    for ($i = 0; $i -lt 180; $i++) {
        Start-Sleep 1
        if ((Read-Marker $name).Trim() -eq $name) { $reached = $true; break }   # the marker file holds exactly the scenario's name (stdout only, whole content)
        if ($proc.HasExited) { break }
    }
    if (-not $reached) {
        "never reached its step" | Add-Content $log
        $exited = $proc.HasExited
        if (-not $exited) { $proc.Kill() }
        # what the test said (it prints its own failure when it ends) and what the app logged, so a step that is not reached can be explained afterwards
        if ($exited) { "the test's own output:" | Add-Content $log; $proc.StandardOutput.ReadToEnd() | Add-Content $log }
        "the phone's log of the scenario (last lines of the test and the app):" | Add-Content $log
        AdbAll logcat -d -t 3000 | Select-String 'FOLDMARK-E2E|TestRunner|AndroidRuntime|Not Responding' | Select-Object -Last 60 | ForEach-Object { $_.Line } | Add-Content $log
        $results += [pscustomobject]@{ Scenario = $name; Result = 'FAIL'; Why = 'the step was never reached' }
        continue
    }
    # 2. the kill
    $kill = Kill-App
    if ($kill.Refused -or -not $kill.Killed) { if (-not $proc.HasExited) { $proc.Kill() }; Adb shell am force-stop $pkg | Out-Null } elseif (-not $proc.WaitForExit(30000)) { $proc.Kill() }
    "killed: $($kill.Killed); refused: $($kill.Refused); the phone said: $($kill.Text)" | Add-Content $log
    if ($kill.Refused -or -not $kill.Killed) {
        # a kill that was refused, or a process that stayed, is NOT a kill: the verify phase would look at files of a process that is still running (and PASS with nothing killed)
        $results += [pscustomobject]@{ Scenario = $name; Result = 'FAIL'; Why = "the kill was refused or the process stayed ($($kill.Text)); on Android 10 use -AdbRoot" }
        $refusedKills++
        continue
    }
    # 3. verify, in a new process
    $out = AdbAll shell am instrument -w -e class $class -e scenario $name -e phase verify $runner
    $out | Add-Content $log
    $text = ($out | Out-String)
    $ok = $text -match '(?m)^OK \(1 test\)'
    $why = if ($ok) { '' } else { (($out | Select-String 'kill scenario|AssertionError|Error' | Select-Object -First 1).Line) }
    if ($ok -and $name -eq $e2eName) {
        # the files the new process left: check them with the two independent tools
        $evidence = Join-Path $OutDir "e2e-$Avd"
        Remove-Item $evidence -Recurse -Force -ErrorAction SilentlyContinue
        New-Item -ItemType Directory -Force $evidence | Out-Null
        AdbAll pull "/sdcard/Android/data/$pkg/files/evidence/e2e-m1" $evidence | Out-Null
        $dir = Join-Path $evidence 'e2e-m1'
        $checks = Join-Path $OutDir "checks-e2e-$Avd"
        if ((Test-Path (Join-Path $dir 'result.pdf')) -and (Test-Path (Join-Path $dir 'original.pdf'))) {
            & (Join-Path $PSScriptRoot '..\pdf-checks\check-pdf.ps1') -Files (Join-Path $dir 'result.pdf') -PrefixOf (Join-Path $dir 'original.pdf') -Before (Join-Path $dir 'original.pdf') -MinChangedPixels 40 -OutDir $checks *>&1 | Tee-Object (Join-Path $OutDir "e2e-checks-$Avd.txt") | Add-Content $log
            if ($LASTEXITCODE -ne 0) { $ok = $false; $why = 'check-pdf.ps1 failed on the saved file (see e2e-checks-' + $Avd + '.txt)' }
        } else {
            $ok = $false
            $why = 'the end-to-end test left no result.pdf'
        }
    }
    $results += [pscustomobject]@{ Scenario = $name; Result = $(if ($ok) { 'PASS' } else { 'FAIL' }); Why = $why }
}

Write-Host ''
Write-Host "kill scenarios on $Avd"
$results | ForEach-Object { Write-Host ("{0,-4} {1}  {2}" -f $_.Result, $_.Scenario, $_.Why) }
$failed = @($results | Where-Object { $_.Result -ne 'PASS' })
# what the log must show: every kill was really made (a refused kill is a FAIL above, never a PASS)
if ($refusedKills -eq 0) { Write-Host "kills refused: 0 (every kill went through, as root=$AdbRoot)" } else { Write-Host "kills refused: $refusedKills (those scenarios FAILED)" }
$results | Export-Csv (Join-Path $OutDir "kill-$Avd-summary.csv") -NoTypeInformation
if ($failed.Count -gt 0) { exit 1 }
exit 0
} finally {
    $env:ANDROID_SERIAL = $savedSerial
}

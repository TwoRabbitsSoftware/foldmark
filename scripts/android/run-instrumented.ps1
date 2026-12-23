# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Runs the instrumented tests on ONE team emulator, under the team's emulator rules (rule 2 of the seat rules):
#
#   1. takes the emulator lock of its SLOT (slot 1: pids\emulator.lock, port 5554; slot 2: pids\emulator-2.lock, port 5556; created so that it FAILS when it
#      already exists) and writes the seat, the time and the AVD into it;
#   2. checks that nothing runs in this slot, that this AVD does not already run in the OTHER slot (one AVD runs only once), and that enough memory is free;
#   3. starts the emulator headless on the slot's port and writes down the process ids it got;
#   4. wakes the screen and checks the keyguard is gone;
#   5. installs the app and the test APK with adb (not connectedAndroidTest, which uninstalls them at the end and loses the files the tests leave);
#   6. runs `am instrument`, keeps the output, and pulls the files the tests left for the PDF checks;
#   7. stops ONLY the processes it started, and deletes the lock, also when something failed.
#
#   scripts\android\run-instrumented.ps1 [-Avd pdf-phone] [-Tests com.tworabbitssoftware.foldmark.SaveRowsInstrumentedTest] [-OutDir build\android]
#                                         [-AdbRoot] [-Kill] [-DebugApk <path>] [-TestApk <path>] [-AppPackage <id>] [-MinFreeGB 6] [-Slot 1|2]
#
# -Slot    1 (the default, exactly the one-emulator behaviour: port 5554, pids\emulator.lock) or 2 (port 5556, pids\emulator-2.lock). Two emulators run at once only
#          when they are DIFFERENT AVDs. Every adb call of the run (and of the scripts it starts) goes to the slot's serial (ANDROID_SERIAL=emulator-<port>).
# -Tests   a class, or class#method, or a comma-separated list (passed to `am instrument -e class`); default: every test.
# -AppPackage  the application id of the APK under test (its test APK is <id>.test). The default, com.tworabbitssoftware.foldmark, is the debug build. For the tested phoneTest build (built with
#          -PfoldmarkTestedBuildType=phoneTest; -DebugApk and -TestApk name its two APKs) it is com.tworabbitssoftware.foldmark.phonetest. It is what the run uninstalls first, instruments, and pulls the evidence of.
# -AdbRoot restart adbd as root first (needed on Android 10 for the host-driven kill tests; the AVD must be a userdebug image).
# -ProcessDeath  after the instrumented run (and the kill scenarios), run scripts\device-tests\process-death.ps1 on this emulator: Android closes the app
#          while a document is open, and the document comes back (WO-3, WO-7). Pass a small -Tests class when only this is wanted.
# -NightStartup  after the instrumented run, run scripts\device-tests\night-startup.ps1 on this emulator (K7): the start-up screen is dark with Night chosen and light again with Normal (Android 13 and later;
#          nothing to check on an older Android). Needs the debug APK and its test APK, which the run installs. Pass a small -Tests class when only this is wanted.
# -VolumeKeysBoth  after the instrumented run, run scripts\device-tests\volume-keys-both.ps1 on this emulator (F-24, the review's MINOR-5): both volume keys held start the accessibility shortcut and the view does
#          not move; the screenshot chord (volume down with power) too. Needs the debug APK and its test APK, which the run installs. Pass a small -Tests class when only this is wanted.
# The run ends with how many tests ran, passed, skipped themselves (an assumption that failed, for example on the wrong kind of phone) and failed, and the name and reason of each skipped test
#          (scripts\android\instrument-outcome.ps1, from `am instrument -r`). A skip does not fail the run; a run in which every test skipped does.
# -Kill    after the instrumented run, run the host-driven kill scenarios (see scripts\android\kill-scenarios.ps1).
# Read-only (the default): every instance is started with the emulator's -read-only, so its writes go to a temporary overlay that is thrown away at exit. Nothing a run does (settings,
#          a density override, the installed APKs) stays in the AVD, and the SAME AVD can run in both slots at once: the emulator refuses a second instance of one AVD unless EVERY
#          instance is read-only. The lock says ro=1. -Writable starts a normal instance (the AVD's own files are written); then the AVD cannot run in the other slot.
#          When the same AVD runs in the other slot (its lock names it with ro=1) the files of this run go to <OutDir>\slot<n>, so the two never write the same file.
# VOID: the full logcat of the run is kept (logcat-full-<Avd>.txt, in the run's folder) and read for the phone's OWN system failing: the launcher or SystemUI out of memory, SystemUI dying.
#          A run that failed and shows that is reported as VOID (exit code 7), not FAILED: the emulator's system failed, not the change. A launcher or SystemUI out-of-memory stops the run at once.
#          A "not responding" box in front at the first focus check is waited for (a look every 10 s, up to 2 minutes, each look in the log); the run goes on if it clears, and ends with exit 5 (and says how long it waited) if not.
# -ThreeButton  switches the phone to 3-button navigation (`cmd overlay enable-exclusive`, as SystemBarsEnvironment does) after every check and just before the instrumented tests, waits for the system to
#          settle (25 s: a call made at once found SystemUI not answering), and puts gesture navigation back right after them. For the tests that do not switch navigation themselves: a control at the bottom edge
#          stood under 3-button navigation's bar on the realme and passed on every emulator, which is gesture (tk-120f394a87b6). Read-only runs only (a writable AVD would keep the change).
# -SetDensity <n>  a TEST HOOK: sets a display density override after the checks (to show what a leftover override does). The run does not reset it.
# Exit code: 0 when the run says OK, 1 when a test failed, 2 when another seat holds the lock, 3 when an emulator is running (in this slot), 4 when memory is short,
#            5 for any other problem, 6 when this AVD is already running (or holds the lock) in the OTHER slot, 7 when the run is VOID (the phone's own system failed, or the emulator died or
#            stopped answering during the run: "the emulator is gone (crashed?); results VOID"), 8 is the exit code of the device scripts that refuse a slot that is not theirs.

param(
    [string]$Avd = 'pdf-phone',
    [string]$Tests = '',
    [string]$OutDir = '',
    [switch]$AdbRoot,
    [switch]$Kill,
    [switch]$ProcessDeath,
    [switch]$NightStartup,
    [switch]$VolumeKeysBoth,
    [string]$DebugApk = '',
    [string]$TestApk = '',
    [string]$AppPackage = 'com.tworabbitssoftware.foldmark',
    [int]$MinFreeGB = 6,
    [string]$LockFile = '',
    [ValidateSet(1, 2)][int]$Slot = 1,
    [switch]$Writable,
    [int]$SetDensity = 0,
    [switch]$ThreeButton
)

$ErrorActionPreference = 'Stop'
if ($ThreeButton -and $Writable) { throw '-ThreeButton is for read-only runs: a writable AVD would keep 3-button navigation' }
. (Join-Path $PSScriptRoot 'emulator-slot.ps1')
. (Join-Path $PSScriptRoot 'system-dialog.ps1')
. (Join-Path $PSScriptRoot 'instrument-outcome.ps1')
$slotInfo = Get-EmulatorSlot $Slot
$otherInfo = Get-EmulatorSlot (3 - $Slot)
$serial = $slotInfo.Serial
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$pkg = $AppPackage
if (-not $env:ANDROID_HOME) { throw 'ANDROID_HOME is not set (the team SDK)' }
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
$emulator = Join-Path $env:ANDROID_HOME 'emulator\emulator.exe'
if (-not $DebugApk) { $DebugApk = Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk' }
if (-not $TestApk) { $TestApk = Join-Path $root 'app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk' }
if (-not $OutDir) { $OutDir = Join-Path $root 'build\android' }
# The lock lives in the TEAM's folder, never in the folder of the checkout this script happens to be in (a worktree or a scratch clone would then make a lock of its
# own and the slot would not be exclusive; lesson kn-25807c0b543f): AGENTTALK_ROOT, which the start script sets, else C:\Projects\pdfreader. -LockFile still wins.
if (-not $LockFile) {
    $teamFolder = if ($env:AGENTTALK_ROOT) { $env:AGENTTALK_ROOT } else { 'C:\Projects\pdfreader' }
    $LockFile = Join-Path $teamFolder ('pids\' + $slotInfo.LockName)
}
if (-not (Test-Path -LiteralPath (Split-Path $LockFile -Parent))) { Write-Host "The folder of the emulator lock is missing: $(Split-Path $LockFile -Parent). Not starting (no other lock may be made instead)."; exit 5 }
# the other slot's lock sits next to this one
$otherLock = Join-Path (Split-Path $LockFile -Parent) $otherInfo.LockName
foreach ($f in @($adb, $emulator, $DebugApk, $TestApk)) { if (-not (Test-Path $f)) { Write-Host "missing: $f"; exit 5 } }
New-Item -ItemType Directory -Force $OutDir | Out-Null

# Every adb call of the start of the run has a time limit too (a phone that dies while the run starts must not hold the slot): the answer of the call, or an error that makes the run VOID (exit 7).
function Invoke-Adb([string[]]$ArgList, [int]$Seconds = 30) {
    $r = Invoke-AdbLimited $adb $ArgList $Seconds
    if ($r.TimedOut) { throw "the emulator is gone (crashed?) or does not answer: 'adb $(($ArgList | Select-Object -First 3) -join ' ')' waited more than $Seconds s (this run's adb client was stopped); results VOID" }
    return $r
}
# A phone that is busy (right after a run) can miss one question: before a phone is called gone at the END of a run (which skips its settings read-back and its sync), it is asked twice, 4 s apart.
function Test-DeviceAliveTwice([int]$TimeoutSeconds = 10) {
    if (Test-DeviceAlive $adb $serial $TimeoutSeconds) { return $true }
    Start-Sleep 4
    return (Test-DeviceAlive $adb $serial $TimeoutSeconds)
}
function Get-DeviceLines { @((Invoke-Adb @('devices') 20).StdOut -split "`r?`n" | Where-Object { $_ -match '\S' -and $_ -notmatch '^List of devices|^\*' }) }

$who = if ($env:AGENTTALK_SELF) { $env:AGENTTALK_SELF } else { $env:USERNAME }
$haveLock = $false
$launcher = $null
$voidRun = $false
$qemuIds = @()
$exitCode = 5
$oldSerial = $env:ANDROID_SERIAL

# 1. the lock: this command fails when the file already exists, which means another seat holds the slot. The AVD is in the content, so the other slot can see it.
try {
    $readOnly = -not $Writable
    New-Item -ItemType File -Path $LockFile -Value "$who $(Get-Date -Format o) avd=$Avd slot=$Slot$(if ($readOnly) { ' ro=1' })" -ErrorAction Stop | Out-Null
    $haveLock = $true
} catch {
    $heldAge = if (Test-Path -LiteralPath $LockFile) { Get-LockAge $LockFile } else { $null }
    Write-Host "Another seat holds the emulator lock of slot $Slot ($LockFile$(if ($heldAge) { ", written $($heldAge.Text) ago" })): $(Get-Content $LockFile -ErrorAction SilentlyContinue). Do other work and try later."
    if ($heldAge -and $heldAge.Stale) { Write-Host "That lock is more than 2 hours old: it may be stale. If no emulator of the team runs in slot $Slot, tell the lead (do not delete it)." }
    exit 2
}

try {
    # From here on every adb call (this script's and its children's) goes to this slot's emulator and to no other.
    $env:ANDROID_SERIAL = $serial
    # 2a. one AVD runs only once: the other slot's lock may name it, and so may a running emulator's command line
    $avdPattern = '(?<![\w.\-])' + [regex]::Escape($Avd) + '(?![\w.\-])'
    $otherLockText = if (Test-Path -LiteralPath $otherLock) { (Get-Content -LiteralPath $otherLock -Raw -ErrorAction SilentlyContinue) } else { $null }
    $otherLockExists = Test-Path -LiteralPath $otherLock
    # The same AVD in the other slot is allowed only when BOTH instances are read-only (the emulator itself refuses a second instance of one AVD unless every instance is -read-only:
    # "Another emulator instance is running. Please close it or run all emulators with -read-only flag."). Exit 6 stays for: -Writable, an other-slot instance that is not read-only (an
    # older script, or -Writable), an other-slot lock more than 2 hours old (it may be stale: tell the lead), and a running emulator of this AVD whose lock does not name an AVD.
    $concurrentSame = $false
    if ($otherLockText -match ('avd=' + $avdPattern)) {
        $lockAge = Get-LockAge $otherLock
        $why = "its lock, written $($lockAge.Text) ago, says: $($otherLockText.Trim())"
        if ($lockAge.Stale) {
            Write-Host "The AVD $Avd is named by the lock of slot $($otherInfo.Slot) ($why). That lock is more than 2 hours old: it may be stale. If no emulator of the team runs in slot $($otherInfo.Slot), tell the lead (do not delete it). Not starting."
            $exitCode = 6; return
        }
        if (-not $readOnly) {
            Write-Host "The AVD $Avd already runs in slot $($otherInfo.Slot) ($why). A -Writable instance cannot run beside another instance of its AVD. Not starting."
            $exitCode = 6; return
        }
        if ($otherLockText -notmatch '(?:^|\s)ro=1(?:\s|$)') {
            Write-Host "The AVD $Avd already runs in slot $($otherInfo.Slot) ($why), and that instance is not read-only: the emulator refuses a second instance of one AVD unless every instance is read-only. Wait for it to end, or start the first one read-only. Not starting."
            $exitCode = 6; return
        }
        $concurrentSame = $true
        Write-Host "The AVD $Avd already runs read-only in slot $($otherInfo.Slot) ($why): this instance is read-only too; the files of this run go to a folder of its own."
    }
    $qemus = @(Get-CimInstance Win32_Process -Filter "Name like 'qemu%'")
    $sameAvd = @($qemus | Where-Object { $_.CommandLine -match $avdPattern -and (Get-QemuAvdName $_.CommandLine) -eq $Avd })
    # 2b. nothing running in THIS slot: the serial must be absent, and every other emulator must belong to the other slot (one of a different AVD, with its lock)
    $deviceLines = Get-DeviceLines
    if ($deviceLines | Where-Object { $_ -match ('^' + [regex]::Escape($serial) + '\s') }) {
        Write-Host "A team emulator is already running in slot $Slot ($serial). Not starting another."; $exitCode = 3; return
    }
    if ($sameAvd.Count -gt 0 -and -not $concurrentSame) {
        if ($otherLockExists -or ($deviceLines | Where-Object { $_ -match ('^' + [regex]::Escape($otherInfo.Serial) + '\s') })) {
            Write-Host "The AVD $Avd is already running (qemu $($sameAvd.ProcessId -join ', ')), in slot $($otherInfo.Slot). One AVD runs only once. Not starting."; $exitCode = 6; return
        }
        Write-Host "A team emulator of $Avd is running (qemu $($sameAvd.ProcessId -join ', ')) that no slot lock covers. Not starting another."; $exitCode = 3; return
    }
    $foreign = @($qemus | ForEach-Object { $n = Get-QemuAvdName $_.CommandLine; if ($n) { $n } else { "unknown-$($_.ProcessId)" } } | Sort-Object -Unique)
    if ($foreign.Count -gt 1 -or ($foreign.Count -eq 1 -and -not $otherLockExists)) {
        Write-Host "A team emulator is running that slot $Slot does not cover (qemu $($qemus.ProcessId -join ', '); AVDs: $($foreign -join ', ')). Not starting another."; $exitCode = 3; return
    }
    if ($foreign.Count -eq 1) { Write-Host "slot $($otherInfo.Slot) runs $($foreign[0]); this run is slot $Slot with $Avd" }
    $os = Get-CimInstance Win32_OperatingSystem
    $free = [math]::Round($os.FreePhysicalMemory / 1MB, 1)
    Write-Host "free memory: $free GB"
    if ($free -lt $MinFreeGB) { Write-Host "Less than $MinFreeGB GB free. Not starting an emulator."; $exitCode = 4; return }
    $emulatorArgs = @('-avd', $Avd, '-port', $slotInfo.Port, '-no-window', '-no-audio', '-no-snapshot', '-no-boot-anim')
    if ($readOnly) { $emulatorArgs += '-read-only' }
    if ($concurrentSame) {
        $OutDir = Join-Path $OutDir "slot$Slot"
        New-Item -ItemType Directory -Force $OutDir | Out-Null
        Write-Host "the files of this run are in $OutDir"
    }

    $p = Start-Process -FilePath $emulator -ArgumentList $emulatorArgs -PassThru `
        -RedirectStandardOutput (Join-Path $OutDir "emulator-$Avd.out.txt") -RedirectStandardError (Join-Path $OutDir "emulator-$Avd.err.txt")
    $launcher = $p.Id
    Write-Host "emulator launcher pid $launcher (slot $Slot, $serial, $Avd, $(if ($readOnly) { 'read-only' } else { 'WRITABLE' }))"
    $waited = 0
    do {
        Start-Sleep 5
        $waited += 5
        $bootCall = Invoke-AdbLimited $adb @('shell', 'getprop', 'sys.boot_completed') 15
        $boot = if ($bootCall.TimedOut) { '' } else { $bootCall.StdOut.Trim() }
    } until ($boot -eq '1' -or $waited -ge 420)
    $qemuIds = @(Get-CimInstance Win32_Process | Where-Object { $_.ParentProcessId -eq $launcher -and $_.Name -match 'qemu' } | ForEach-Object { $_.ProcessId })
    Write-Host "qemu pid(s) $($qemuIds -join ', '); booted after $waited s"
    if ($boot -ne '1') { Write-Host 'The emulator did not finish booting.'; $exitCode = 5; return }
    # our serial must be there and ready (a second emulator in the other slot is expected and is not looked at)
    $ours = @(Get-DeviceLines | Where-Object { $_ -match ('^' + [regex]::Escape($serial) + '\s+device$') })
    if ($ours.Count -ne 1) { Write-Host "Expected the device $serial to be present and ready, found $($ours.Count): $((Get-DeviceLines) -join '; ')"; $exitCode = 5; return }
    $seenAvd = Get-DeviceAvdName $adb $serial
    Write-Host "device $serial is up and booted; its AVD: $seenAvd"
    if ($seenAvd -and $seenAvd -ne $Avd) { Write-Host "The device on $serial is the AVD '$seenAvd', not '$Avd'. Not running."; $exitCode = 5; return }

    # 4. wake the screen, check the keyguard is gone (Compose sees no window behind a lock screen)
    $keyguardText = ''
    $keyguardKnown = $false
    for ($try = 0; $try -lt 40; $try++) {
        [void](Invoke-Adb @('shell', 'input', 'keyevent', '224'))
        [void](Invoke-Adb @('shell', 'wm', 'dismiss-keyguard'))
        Start-Sleep 2
        [void](Invoke-Adb @('shell', 'input', 'swipe', '500', '1800', '500', '600', '300'))
        Start-Sleep 2
        # the field is isKeyguardShowing on newer Android and mShowingLockscreen on Android 10
        $keyguardText = (((Invoke-Adb @('shell', 'dumpsys', 'window')).StdOut -split "`r?`n" | Select-String -Pattern 'isKeyguardShowing=|mShowingLockscreen=|keyguardShowing=') | ForEach-Object { $_.Line.Trim() }) -join ' '
        $keyguardKnown = $keyguardText -match '(isKeyguardShowing|mShowingLockscreen|keyguardShowing)=(true|false)'
        if ($keyguardKnown -and $keyguardText -notmatch '(isKeyguardShowing|mShowingLockscreen|keyguardShowing)=true') { break }
    }
    Write-Host "keyguard: $keyguardText"
    if ($keyguardKnown -and $keyguardText -match '(isKeyguardShowing|mShowingLockscreen|keyguardShowing)=true') { Write-Host 'The keyguard is still showing.'; $exitCode = 5; return }
    if (-not $keyguardKnown) { Write-Host 'This Android version does not report the keyguard state; the tests will show if a lock screen is in the way.' }
    foreach ($s in 'window_animation_scale', 'transition_animation_scale', 'animator_duration_scale') { [void](Invoke-Adb @('shell', 'settings', 'put', 'global', $s, '0')) }
    # The emulators' settings are shared between the seats (rule 2): read the four that a run can change BEFORE the run, print them, and put right the two that have
    # a fixed value (Don't keep activities 0, gesture navigation). Rotation and auto-rotate have no fixed value ("as saved"): they are only printed, and the tests'
    # SystemBarsEnvironment puts back what it found. A value that was not as it should be is said loudly, so it can be told to the lead.
    $startSettings = Get-DeviceSettings $adb
    $always = $startSettings.Always
    $navMode = $startSettings.NavMode
    $userRotation = $startSettings.UserRotation
    $autoRotate = $startSettings.AutoRotate
    Write-Host "emulator settings at the start: always_finish_activities=$always navigation_mode=$navMode (2 = gesture) user_rotation=$userRotation accelerometer_rotation=$autoRotate"
    # the heap limits of this boot (the launcher and SystemUI ran out of memory at a limit of 16 MB in some boots and grew past 40 MB in others, 2026-11-19 and 20)
    $heapProps = (Invoke-AdbLimited $adb @('shell', 'getprop') 15).Output -split "`r?`n" | Where-Object { $_ -match 'dalvik\.vm\.(heapgrowthlimit|heapsize|heapstartsize)|ro\.config\.low_ram|ro\.config\.vm_heapsize|qemu\.(sf\.lcd_density)' } | ForEach-Object { $_.Trim() }
    Write-Host "heap properties of this boot: $($heapProps -join ' ')"
    if ($readOnly) { Write-Host "read-only instance: whatever this run changes in the phone is thrown away at exit and never reaches the AVD" }
    if ($always -ne '0') { Write-Host "NOT AS IT SHOULD BE: always_finish_activities was '$always' (should be 0): put back; tell the lead" }
    if ($navMode -ne '2') {
        Write-Host "NOT AS IT SHOULD BE: navigation_mode was '$navMode' (should be 2, gesture): put back; tell the lead"
        [void](Invoke-Adb @('shell', 'cmd', 'overlay', 'enable-exclusive', '--category', 'com.android.internal.systemui.navbar.gestural'))
    }
    # the display must show no Override line (seat rule 2: a crashed window-test run once left a density override on pdf-phone-api29)
    $overrides = @(Get-DisplayOverrides $adb)
    if ($overrides.Count -eq 1 -and $overrides[0] -eq 'NO ANSWER') {
        Write-Host 'display: no answer (wm size / wm density gave no answer: the override check could not be made)'
    } elseif ($overrides.Count -gt 0) {
        Write-Host "NOT AS IT SHOULD BE: the display has an override ($($overrides -join '; ')): reset; tell the lead"
        [void](Invoke-Adb @('shell', 'wm', 'size', 'reset'))
        [void](Invoke-Adb @('shell', 'wm', 'density', 'reset'))
    } else { Write-Host 'display: no size or density override' }
    if ($SetDensity -gt 0) {
        [void](Invoke-Adb @('shell', 'wm', 'density', "$SetDensity"))
        Write-Host "TEST HOOK: a density override of $SetDensity is set and stays for this run: $((Get-DisplayOverrides $adb) -join '; ')"
    }
    # "Don't keep activities" may have been left on by an earlier lifecycle test on this AVD; ActivityScenario refuses to launch while it is on
    [void](Invoke-Adb @('shell', 'settings', 'put', 'global', 'always_finish_activities', '0'))
    if ($AdbRoot) { [void](Invoke-Adb @('root')); Start-Sleep 3 }

    # 5. install both APKs; start from a clean app so no earlier run leaves state behind
    [void](Invoke-Adb @('uninstall', "$pkg.test") 60)
    [void](Invoke-Adb @('uninstall', $pkg) 60)
    # an install may take a while: 5 minutes each
    (Invoke-Adb @('install', '-r', '-t', $DebugApk) 300).Output | Out-File (Join-Path $OutDir "install-$Avd.txt") -Encoding utf8
    (Invoke-Adb @('install', '-r', '-t', $TestApk) 300).Output | Out-File (Join-Path $OutDir "install-$Avd.txt") -Encoding utf8 -Append

    # 6. run. The focused window is looked at before and after: a system dialog (an "isn't responding" box, a crash box) in front of the app swallows
    #    real touches and makes UI tests fail for a reason that is not in the code.
    $phoneUp = $true
    function Get-Focus { if (-not $phoneUp) { return 'device gone' }; $r = Invoke-AdbLimited $adb @('shell', 'dumpsys', 'window') 20; if ($r.TimedOut) { 'no answer within 20 s' } else { (($r.Output -split "`r?`n" | Select-String -Pattern 'mCurrentFocus=') | ForEach-Object { $_.Line.Trim() } | Select-Object -First 1) } }
    $focusBefore = Get-Focus
    Write-Host "focused window before the run: $focusBefore"
    # A System UI or launcher "not responding" box right after a boot is the phone's own and often clears by itself (kn-517612016d54: about seven starts lost in a day): the run looks again every 10 s
    # for up to 2 minutes (each look is in this log, scripts/android/system-dialog.ps1) and only then refuses. It only waits: no button is pressed and no setting is changed.
    if (Test-SystemDialogFocus $focusBefore) {
        $wait = Wait-ForSystemDialogToClear -Focus $focusBefore -GetFocus { Get-Focus }
        if ($wait.Cleared) { $focusBefore = $wait.Focus; Write-Host "the system dialog cleared by itself after $($wait.WaitedSeconds) s ($($wait.Looks) looks); focused window now: $focusBefore" }
        elseif ($wait.Reason -eq 'gone') { Write-Host "A system dialog was in front, and then the phone was gone ($($wait.Focus)). Not running. It was not cleared: waited $($wait.WaitedSeconds) s, $($wait.Looks) looks."; $exitCode = 5; return }
        elseif ($wait.Reason -eq 'no-answer') { Write-Host "A system dialog was in front, and then the phone stopped answering ($($wait.Focus)). Not running. It was not cleared: waited $($wait.WaitedSeconds) s, $($wait.Looks) looks."; $exitCode = 5; return }
        else { Write-Host "A system dialog is in front. Not running. It was still there after waiting $($wait.WaitedSeconds) s ($($wait.Looks) looks, one every 10 s)."; $exitCode = 5; return }
    }
    if ($ThreeButton) {
        [void](Invoke-Adb @('shell', 'cmd', 'overlay', 'enable-exclusive', '--category', 'com.android.internal.systemui.navbar.threebutton'))
        for ($k = 0; $k -lt 30; $k++) { Start-Sleep 2; if (("$((Invoke-Adb @('shell', 'settings', 'get', 'secure', 'navigation_mode')).Output)").Trim() -eq '0') { break } }
        Start-Sleep 25
        Write-Host "3-button navigation is on for the tests (-ThreeButton); gesture navigation is put back right after them"
    }
    # -r: the raw status of every test, which is what tells a test that passed from one that skipped itself (an assumption that failed); the text it ends with ("OK (n tests)") is still in the file
    $args = @('shell', 'am', 'instrument', '-w', '-r')
    if ($Tests) { $args += @('-e', 'class', $Tests) }
    $args += "$pkg.test/androidx.test.runner.AndroidJUnitRunner"
    $result = Join-Path $OutDir "instrument-$Avd.txt"
    # the phone's full log of this run (the old failure log kept only the last 6,000 lines, which is after the cause): streamed to a file by a host adb that is stopped at the end
    $logFull = Join-Path $OutDir "logcat-full-$Avd.txt"
    [void](Invoke-AdbLimited $adb @('logcat', '-c') 15)
    $logcatProc = Start-Process -FilePath $adb -ArgumentList @('logcat', '-v', 'threadtime', '-b', 'main,system,crash') -RedirectStandardOutput $logFull -RedirectStandardError "$logFull.err" -WindowStyle Hidden -PassThru
    $logPos = 0L
    $voidRun = $false
    $voidEarly = @()
    # The instrumented run takes as long as it takes (a whole suite is about 40 minutes), but it must not wait for ever for a phone that died or hangs: it runs as a host process
    # and, every 30 s, the phone is asked whether it answers; after 4 misses in a row (about 3 minutes) the host adb is stopped and the run counts as failed.
    $instrument = Start-Process -FilePath $adb -ArgumentList $args -NoNewWindow -PassThru -RedirectStandardOutput $result -RedirectStandardError "$result.err"
    $misses = 0
    $gaveUp = $false
    while (-not $instrument.WaitForExit(30000)) {
        if (Test-DeviceAlive $adb $serial) { $misses = 0 } else { $misses++ }
        # a launcher or SystemUI out-of-memory is the start of the cascade (every later rotation and navigation test fails): stop now instead of 25 minutes later
        $newText = Read-NewLogText $logFull ([ref]$logPos)
        if ($newText) {
            $oom = @($newText -split "`r?`n" | Where-Object { $_ -match $script:SystemFailureOutOfMemory } | Select-Object -First 3)
            if ($oom.Count -gt 0) {
                Write-Host "The phone's own system failed during the run: $($oom[0])"
                $voidEarly = $oom
                try { $instrument.Kill() } catch { }   # this run's adb client only (not its tree: the shared adb server may be its child)
                $gaveUp = $true
                break
            }
        }
        if ($misses -ge 4) {
            Write-Host "The device $serial has not answered for $misses checks in a row: it died or hangs. Stopping the run (this run's adb client only)."
            try { $instrument.Kill() } catch { }   # this run's adb client only, never its process tree (the shared adb server may be its child)
            $gaveUp = $true
            break
        }
    }
    $instrument.WaitForExit()
    if ($ThreeButton) {
        [void](Invoke-Adb @('shell', 'cmd', 'overlay', 'enable-exclusive', '--category', 'com.android.internal.systemui.navbar.gestural'))
        Start-Sleep 8
        Write-Host "gesture navigation put back (navigation_mode $((Invoke-Adb @('shell', 'settings', 'get', 'secure', 'navigation_mode')).Output))"
    }
    if (Test-Path "$result.err") { Get-Content "$result.err" | Add-Content $result; Remove-Item "$result.err" -ErrorAction SilentlyContinue }
    Get-Content $result | Select-Object -Last 15
    if ($gaveUp) { Add-Content $result $(if ($voidEarly.Count -gt 0) { "THE RUN WAS STOPPED: the phone's own system ran out of memory" } else { "THE RUN WAS STOPPED: the device did not answer" }); $exitCode = 1 }
    # a phone that is gone gets no more questions after the run (no log, no focus, no files, no host-driven scripts): the run only ends and gives its slot back
    $phoneUp = ((-not $gaveUp) -or ($voidEarly.Count -gt 0)) -and (Test-DeviceAliveTwice 10)
    if (-not $phoneUp) { Write-Host "the device $serial does not answer after the run: no phone log, no files pulled, no kill scenarios or process-death script" }
    $text = Get-Content $result -Raw
    # which tests skipped themselves (a skip does not fail the run), and whether the run passed, failing safe: "OK (0 tests)", a failed or unfinished test in the raw status, or a run in which EVERY test skipped is not a pass
    $outcome = Get-InstrumentOutcome $text
    $verdict = Get-RunVerdict $text $outcome
    $ok = $verdict.Ok
    $count = $verdict.Count
    Format-InstrumentOutcome $outcome | ForEach-Object { Write-Host $_ }
    # was it the phone's own system? (the log is read whole: the early stop above only catches the out-of-memory)
    if ($logcatProc) { Start-Sleep 2 }
    $systemFailure = @(Find-SystemFailure $logFull)
    if ($systemFailure.Count -gt 0) { Write-Host "the phone's own system shows failures in the log of this run ($logFull):"; $systemFailure | ForEach-Object { Write-Host "  $_" } }
    if ($ok) { Write-Host ("RESULT OK: $count tests on $Avd" + $(if ($systemFailure.Count -gt 0) { ' (note: see the system failures above; the tests passed all the same)' } else { '' })) }
    elseif ($systemFailure.Count -gt 0) { $voidRun = $true; Write-Host "RESULT VOID on ${Avd}: the emulator's system failed (the launcher or SystemUI ran out of memory or died), so this run says nothing about the change. Run it again. (see $result and $logFull)" }
    elseif ($gaveUp -or -not $phoneUp) { $voidRun = $true; Write-Host "RESULT VOID on ${Avd}: the emulator is gone (crashed?) or stopped answering; results VOID (see $result)" }
    else { Write-Host ("RESULT FAILED on ${Avd}: " + $(if ($verdict.Reason) { "$($verdict.Reason) " } else { '' }) + "(see $result)") }
    $exitCode = if ($ok) { 0 } else { 1 }
    if (-not $ok) {
        # A failure that cannot be explained afterwards (the reviewer's 27 engine-open failures were gone on the next run) needs the phone's own log: keep the last part.
        $logcat = Join-Path $OutDir "logcat-$Avd.txt"
        # with a time limit: on a phone whose system died this call used to wait for ever (65 minutes, 2026-11-19)
        if (-not $phoneUp) { } else { try {
            $log = Invoke-AdbLimited $adb @('logcat', '-d', '-t', '6000') 60
            if ($log.TimedOut) { Write-Host "the phone did not give its log within 60 s (it is probably dead or hung): no log kept" }
            elseif ([string]::IsNullOrWhiteSpace($log.Output)) { Write-Host "the phone gave an empty log: no log file kept" }
            else { $log.Output | Out-File $logcat -Encoding utf8; Write-Host "the phone's log of the failed run is kept: $logcat" }
        } catch { Write-Host "could not keep the phone's log: $_" } }
    }
    $focusAfter = Get-Focus
    Write-Host "focused window after the run: $focusAfter"
    if ($focusAfter -match 'Application Not Responding|isn.t responding|has stopped|keeps stopping') { Write-Host 'A system dialog was in front after the run: the result may be void.'; $exitCode = 1 }

    # the files the tests left, for check-pdf.ps1
    $evidence = Join-Path $OutDir "evidence-$Avd"
    New-Item -ItemType Directory -Force $evidence | Out-Null
    if ($phoneUp) { [void](Invoke-AdbLimited $adb @('pull', "/sdcard/Android/data/$pkg/files/evidence", $evidence) 60) }
    if (Get-ChildItem $evidence -Recurse -Filter *.pdf -ErrorAction SilentlyContinue) {
        & (Join-Path $PSScriptRoot 'check-evidence.ps1') -Dir $evidence -OutDir (Join-Path $OutDir "checks-$Avd") *> (Join-Path $OutDir "evidence-checks-$Avd.txt")
        $evidenceOk = ($LASTEXITCODE -eq 0)
        Write-Host ("PDF checks on the files the tests left: " + $(if ($evidenceOk) { 'all passed' } else { "FAILED (see evidence-checks-$Avd.txt)" }))
        if (-not $evidenceOk) { $exitCode = 1 }
    }
    # the strokes the ink tests drew: the Poppler render must show each one where it was drawn (WO-20, check-ink.ps1)
    if (Get-ChildItem $evidence -Recurse -Filter *.ink.txt -ErrorAction SilentlyContinue) {
        & (Join-Path $PSScriptRoot '..\pdf-checks\check-ink.ps1') -Dir $evidence -OutDir (Join-Path $OutDir "ink-checks-$Avd") *> (Join-Path $OutDir "ink-checks-$Avd.txt")
        $inkOk = ($LASTEXITCODE -eq 0)
        Write-Host ("Ink checks on the strokes the tests drew: " + $(if ($inkOk) { 'all passed' } else { "FAILED (see ink-checks-$Avd.txt)" }))
        if (-not $inkOk) { $exitCode = 1 }
    }

    # the host-driven scripts below need the phone: if it died during the run they are not started (said so), and the run still ends and gives its slot back
    $stillThere = $phoneUp
    if (-not $stillThere -and ($Kill -or $ProcessDeath -or $NightStartup -or $VolumeKeysBoth)) { $exitCode = 1 }
    if ($Kill -and $stillThere) {
        $killScript = Join-Path $PSScriptRoot 'kill-scenarios.ps1'
        if (Test-Path $killScript) {
            & $killScript -Avd $Avd -OutDir $OutDir -AdbRoot:$AdbRoot -Slot $Slot -LockFile $LockFile
            if ($LASTEXITCODE -ne 0) { $exitCode = 1 }
        } else { Write-Host "kill scenarios requested but $killScript is missing"; $exitCode = 5 }
    }
    if ($NightStartup -and $stillThere) {
        $nightScript = Join-Path $root 'scripts\device-tests\night-startup.ps1'
        & $nightScript -Out (Join-Path $OutDir "night-startup-$Avd") -Slot $Slot -LockFile $LockFile -Avd $Avd *>&1 | Tee-Object (Join-Path $OutDir "night-startup-$Avd.txt")
        if ($LASTEXITCODE -ne 0) { $exitCode = 1 }
    }
    if ($VolumeKeysBoth -and $stillThere) {
        $bothScript = Join-Path $root 'scripts\device-tests\volume-keys-both.ps1'
        & $bothScript -Out (Join-Path $OutDir "volume-keys-both-$Avd") -Slot $Slot -LockFile $LockFile -Avd $Avd *>&1 | Tee-Object (Join-Path $OutDir "volume-keys-both-$Avd.txt")
        if ($LASTEXITCODE -ne 0) { $exitCode = 1 }
    }
    if ($ProcessDeath -and $stillThere) {
        $deathScript = Join-Path $root 'scripts\device-tests\process-death.ps1'
        & $deathScript -Out (Join-Path $OutDir "process-death-$Avd") -Slot $Slot -LockFile $LockFile -Avd $Avd *>&1 | Tee-Object (Join-Path $OutDir "process-death-$Avd.txt")
        if ($LASTEXITCODE -ne 0) { $exitCode = 1 }
    }
} catch {
    Write-Host ('ERROR: ' + ($_ | Out-String))
    $exitCode = if ($_.Exception.Message -match 'results VOID') { 7 } else { 5 }   # the emulator died while the run started: VOID, not an ordinary error
} finally {
    # 7. stop ONLY what this script started, and give the lock back
    if ($launcher) {
        # The emulators' settings are shared between the seats (rule 2). Whatever happened above (a failed test, a script that was stopped half way), the one setting a run can leave
        # on is put back and READ BACK here, and the phone is told to write it to its disk: the emulator is stopped a moment later, and a change that was still in the phone's
        # memory was lost with it (the next run then found always_finish_activities at 1).
        # a phone that died (or hangs) must not hold the slot: if it does not answer, the settings, the sync and the log are skipped, said so, and the ids are stopped and the lock removed all the same
        $deviceAlive = Test-DeviceAliveTwice 15
        if (-not $deviceAlive) { Write-Host "the device $serial does not answer (it died or hangs): skipping the settings read-back, the sync and the emulator's own stop; stopping the process ids and removing the lock" }
        if ($deviceAlive) { try {
            [void](Invoke-AdbLimited $adb @('shell', 'settings', 'put', 'global', 'always_finish_activities', '0') 15)
            # all four are read back and printed, as at the start (rule 2): the run changes only the first, so the other three must read as they did at the start
            $end = Get-DeviceSettings $adb
            Write-Host "emulator settings at the end: always_finish_activities=$($end.Always) navigation_mode=$($end.NavMode) (2 = gesture) user_rotation=$($end.UserRotation) accelerometer_rotation=$($end.AutoRotate)"
            if ($startSettings) {
                foreach ($pair in @(@('navigation_mode', '2', $end.NavMode), @('user_rotation', $startSettings.UserRotation, $end.UserRotation), @('accelerometer_rotation', $startSettings.AutoRotate, $end.AutoRotate))) {
                    if ($pair[1] -ne $pair[2]) { Write-Host "NOT AS AT THE START: $($pair[0]) was '$($pair[1])' and is '$($pair[2])': tell the lead" }
                }
            }
            [void](Invoke-AdbLimited $adb @('shell', 'sync') 20)
            Start-Sleep 6
        } catch { Write-Host "the end-of-run settings could not be put back: $_" } }
        $children = @(Get-CimInstance Win32_Process | Where-Object { $_.ParentProcessId -eq $launcher } | ForEach-Object { $_.ProcessId })
        $mine = @($qemuIds + $children + $launcher | Sort-Object -Unique)
        if ($deviceAlive) { try { [void](Invoke-AdbLimited $adb @('emu', 'kill') 10) } catch { } }
        Start-Sleep 3
        foreach ($id in $mine) { Stop-Process -Id $id -Force -ErrorAction SilentlyContinue }
        Start-Sleep 2
        $left = @(Get-Process -Id $mine -ErrorAction SilentlyContinue)
        Write-Host "stopped process ids $($mine -join ', '); still running from them: $($left.Count)"
    }
    if ($haveLock) { Remove-Item $LockFile -ErrorAction SilentlyContinue; Write-Host "emulator lock of slot $Slot removed" }
    if ($logcatProc) { try { Stop-Process -Id $logcatProc.Id -Force -ErrorAction SilentlyContinue } catch { }; Remove-Item "$logFull.err" -ErrorAction SilentlyContinue }
    if ($voidRun -and $exitCode -eq 1) { $exitCode = 7 }
    $env:ANDROID_SERIAL = $oldSerial
    exit $exitCode
}







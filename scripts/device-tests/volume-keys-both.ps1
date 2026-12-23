# SPDX-License-Identifier: AGPL-3.0-or-later
#
# F-24 "Volume keys turn pages", the recorded check of BOTH KEYS (the review's MINOR-5), on a running emulator with the DEBUG build and its test APK installed.
#
# What it records, each with the setting stated (the rows are VolumeKeysBothInstrumentedTest; they are written to its evidence file and printed here):
#   control, setting OFF, both keys together     -> the accessibility shortcut should start (on the team's emulators it does NOT: see below; the line "=>" says which)
#   control, setting ON, one volume key alone    -> the view moves one page and the shortcut does not start
#   setting ON, both keys together (20 ms apart)  -> what the view did is recorded; the second key must not be taken by the app (at most ONE step)
#   setting ON, one after the other (100 ms)      -> the same; the first key may have turned ONE page
#   setting ON, 400 ms apart                      -> recorded only (not a chord for Android)
#   the screenshot chord (volume down with power), setting OFF (control) and ON -> what the view did is recorded
# **What this lab can and cannot show (2026-12-22):** the keys are trusted key events from UiAutomation inside the test APK. They reach the app's window exactly as a real key does, so the rows show what the APP does
# with each key. But on the team's headless emulators (Android 10 and Android 14) they do NOT start Android's own chords (the accessibility shortcut, the screenshot): the control row with the setting OFF and no
# app involved shows it, and the line starting "=>" says so. The emulator console's `event send` and root `sendevent` were tried: on a headless emulator they reach the phone as no key at all. So whether the
# shortcut starts on a real phone with the setting on is NOT shown here; it must be looked at on a real phone.
# The accessibility shortcut's target is a do-nothing service of the TEST APK (VolumeShortcutService): when the shortcut starts, it shows in enabled_accessibility_services. The test puts the settings back.
# Exit code 0 = every expectation held; 1 = one did not (the lines say which); 8 = not this seat's slot.
#
# Needs: the emulator running (rule 2: take the lock first), the debug APK and its test APK installed (run-instrumented.ps1 -VolumeKeysBoth does both), ANDROID_HOME set.

param([string]$Out = (Join-Path $env:TEMP 'foldmark-volume-keys-both'), [ValidateSet(0, 1, 2)][int]$Slot = 0, [string]$LockFile = '', [switch]$Force, [string]$Avd = '')
$ErrorActionPreference = 'Stop'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
. (Join-Path $PSScriptRoot '..\android\emulator-slot.ps1')
if (-not (Test-SlotLockIsMine -Slot $Slot -LockFile $LockFile -Force:$Force -Avd $Avd)) { exit 8 }
$savedSerial = $env:ANDROID_SERIAL
$slotInfo = Set-DeviceSlot -Slot $Slot -Adb $adb
function Adb { Invoke-AdbBounded $adb $args 900 }
$pkg = 'com.tworabbitssoftware.foldmark'
New-Item -ItemType Directory -Force $Out | Out-Null
$exit = 0
try {
    $sdk = ("" + (Adb shell getprop ro.build.version.sdk)).Trim()
    Write-Host "volume keys, both keys: slot $($slotInfo.Slot) ($($slotInfo.Serial), AVD $(Get-DeviceAvdName $adb $slotInfo.Serial)), Android SDK $sdk"
    Adb shell "rm -f /sdcard/Android/data/$pkg/files/evidence/volume-keys-both-sdk*.txt" | Out-Null
    $r = (Adb shell am instrument -w -e class "$pkg.VolumeKeysBothInstrumentedTest" -e foldmark.volumeKeysBoth on "$pkg.test/androidx.test.runner.AndroidJUnitRunner") -join "`n"
    Set-Content (Join-Path $Out 'instrument.txt') $r
    Adb pull "/sdcard/Android/data/$pkg/files/evidence/volume-keys-both-sdk$sdk.txt" (Join-Path $Out "volume-keys-both-sdk$sdk.txt") | Out-Null
    $file = Join-Path $Out "volume-keys-both-sdk$sdk.txt"
    if (Test-Path $file) { Get-Content $file | ForEach-Object { Write-Host $_ } } else { Write-Host 'FAIL: the test wrote no rows' ; $exit = 1 }
    if ($r -match 'OK \((\d+) tests?\)') { Write-Host "the checks: all $($Matches[1]) held" } else { Write-Host "FAIL: not every check held:`n$r"; $exit = 1 }
} finally {
    $env:ANDROID_SERIAL = $savedSerial
}
exit $exit

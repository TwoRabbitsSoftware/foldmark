# SPDX-License-Identifier: AGPL-3.0-or-later
#
# WO-7: screenshots of the opening dialogs, light and dark, on a running emulator with the DEBUG build installed:
#   D-01 the password question, D-01 after a wrong password, D-01 in its restore form (after the app process was killed and the user came back from recents),
#   D-04 for a damaged file that cannot be repaired (opened from Home: Pick another file is offered; and without that flag: only Close).
# The password it types is the public test password of the fixture. Dark mode is put back at the end. Exit code 0 = the screens were taken.
#
# Needs: the emulator running (the team's rule 2: take the lock first), the debug APK installed, ANDROID_HOME set.

param([string]$Out = (Join-Path $env:TEMP 'foldmark-opening-screens'), [ValidateSet(0, 1, 2)][int]$Slot = 0, [string]$LockFile = '', [switch]$Force, [string]$Avd = '')
$ErrorActionPreference = 'Stop'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
# the emulator of ONE slot (-Slot 1|2; else run-instrumented's ANDROID_SERIAL; else slot 1): every adb call below goes to its serial and to no other
. (Join-Path $PSScriptRoot '..\android\emulator-slot.ps1')
# Only on a slot whose lock is this seat's, checked before any adb call (exit 8; -Force is for the lead)
if (-not (Test-SlotLockIsMine -Slot $Slot -LockFile $LockFile -Force:$Force -Avd $Avd)) { exit 8 }
$savedSerial = $env:ANDROID_SERIAL   # Set-DeviceSlot sets it for this script only: it is put back at the end, whatever happens (two-emulators round 2, MIN-1)
$slotInfo = Set-DeviceSlot -Slot $Slot -Adb $adb
function Adb { Invoke-AdbBounded $adb $args 60 }
try {
Write-Host "opening screens on slot $($slotInfo.Slot) ($($slotInfo.Serial), AVD $(Get-DeviceAvdName $adb $slotInfo.Serial))"
$pkg = 'com.tworabbitssoftware.foldmark'
$extraUri = 'com.tworabbitssoftware.foldmark.DEBUG_OPEN_URI'
$extraHome = 'com.tworabbitssoftware.foldmark.DEBUG_OPENED_FROM_HOME'
$password = 'test-user-pw'
New-Item -ItemType Directory -Force $Out | Out-Null

function Shot($name) {
    Adb shell screencap -p /sdcard/fm-open.png | Out-Null
    Adb pull /sdcard/fm-open.png (Join-Path $Out $name) | Out-Null
}
function Ui() { (Adb shell "uiautomator dump /sdcard/fm-ui.xml >/dev/null; cat /sdcard/fm-ui.xml") -join '' }
function Center($dump, $pattern) {
    $m = [regex]::Match($dump, $pattern)
    if (-not $m.Success) { return $null }
    $x = ([int]$m.Groups[1].Value + [int]$m.Groups[3].Value) / 2; $y = ([int]$m.Groups[2].Value + [int]$m.Groups[4].Value) / 2
    return @([int]$x, [int]$y)
}
function Tap-Text($text) {
    $dump = Ui
    $c = Center $dump ('text="' + [regex]::Escape($text) + '"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')
    if (-not $c) { $c = Center $dump ('bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*text="' + [regex]::Escape($text) + '"') }
    if (-not $c) { throw "no element with the text '$text' on the screen" }
    Adb shell input tap $c[0] $c[1] | Out-Null
    Start-Sleep -Milliseconds 900
}
function Type-Password($text) {
    $dump = Ui
    $c = Center $dump 'class="android.widget.EditText"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'
    if (-not $c) { $c = Center $dump 'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*class="android.widget.EditText"' }
    if (-not $c) { throw 'no password field on the screen' }
    Adb shell input tap $c[0] $c[1] | Out-Null
    Start-Sleep -Milliseconds 700
    Adb shell input text $text | Out-Null
    Start-Sleep -Milliseconds 500
}
function Wait-Text($text, $seconds = 25) {
    $end = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $end) {
        if ((Ui) -match [regex]::Escape($text)) { return }
        Start-Sleep 1
    }
    throw "the text '$text' did not appear within $seconds s"
}
function Start-Fresh($name, [bool]$fromHome) {
    Adb shell am force-stop $pkg | Out-Null
    Adb shell pm clear $pkg | Out-Null
    Adb shell cmd statusbar collapse | Out-Null
    Adb shell input keyevent 224 | Out-Null
    Adb shell wm dismiss-keyguard | Out-Null
    $uri = "content://$pkg.fixtures/$name"
    if ($fromHome) {
        Adb shell am start -n "$pkg/.MainActivity" --es $extraUri $uri --ez $extraHome true | Out-Null
    } else {
        Adb shell am start -n "$pkg/.MainActivity" --es $extraUri $uri | Out-Null
    }
    Start-Sleep 6
}
function Take-Mode($mode) {
    Start-Fresh 'password-user.pdf' $false
    Shot "$mode-D01-1-password.png"
    Type-Password 'not-the-password'
    Tap-Text 'Open'
    Start-Sleep 2
    Shot "$mode-D01-2-wrong-password.png"
    Type-Password $password
    Tap-Text 'Open'
    Start-Sleep 3
    # the whole app process is killed in the background; the user comes back from the recent apps: the restore form asks
    Adb shell input keyevent KEYCODE_HOME | Out-Null
    Start-Sleep 2
    Adb shell am kill $pkg | Out-Null
    Start-Sleep 2
    Adb shell input keyevent KEYCODE_APP_SWITCH | Out-Null
    Start-Sleep 3
    Adb shell input tap 540 1000 | Out-Null
    Wait-Text 'Enter the password to continue'
    Shot "$mode-D01-3-restore-form.png"
    Start-Fresh 'hopeless.pdf' $true
    Shot "$mode-D04-1-damaged-from-home.png"
    Start-Fresh 'hopeless.pdf' $false
    Shot "$mode-D04-2-damaged-close-only.png"
    Start-Fresh 'not-a-pdf.pdf' $false
    Shot "$mode-D04-3-not-a-pdf.png"
}

try {
    Adb shell cmd uimode night no | Out-Null
    Take-Mode 'light'
    Adb shell cmd uimode night yes | Out-Null
    Start-Sleep 2
    Take-Mode 'dark'
} finally {
    Adb shell cmd uimode night no | Out-Null
}
Write-Host "screens in $Out"
Get-ChildItem $Out | ForEach-Object { Write-Host "  $($_.Name)" }
} finally {
    $env:ANDROID_SERIAL = $savedSerial
}

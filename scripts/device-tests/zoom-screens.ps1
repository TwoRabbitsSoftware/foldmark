# SPDX-License-Identifier: AGPL-3.0-or-later
#
# WO-4: screenshots of the zoom and the Document menu (SH-04), light, dark and at 200% text size, on a running emulator with the DEBUG build installed.
# For each mode: the page at rest (below the bars), the Document menu open, the menu after two taps on "+", and the zoomed page with the menu closed.
# The device settings it changes (dark mode, text size) are put back at the end. Exit code 0 = the screens were taken.
#
# Needs: the emulator running (the team's rule 2: take the lock first), the debug APK installed, ANDROID_HOME set.

param([string]$Out = (Join-Path $env:TEMP 'foldmark-zoom-screens'), [ValidateSet(0, 1, 2)][int]$Slot = 0, [string]$LockFile = '', [switch]$Force, [string]$Avd = '')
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
Write-Host "zoom screens on slot $($slotInfo.Slot) ($($slotInfo.Serial), AVD $(Get-DeviceAvdName $adb $slotInfo.Serial))"
$pkg = 'com.tworabbitssoftware.foldmark'
$uri = "content://$pkg.fixtures/plain-text.pdf"
New-Item -ItemType Directory -Force $Out | Out-Null

function Shot($name) {
    Adb shell screencap -p /sdcard/fm-zoom.png | Out-Null
    Adb pull /sdcard/fm-zoom.png (Join-Path $Out $name) | Out-Null
}
function Tap-ByDescription($description) {
    $dump = (Adb shell "uiautomator dump /sdcard/fm-ui.xml >/dev/null; cat /sdcard/fm-ui.xml") -join ''
    $m = [regex]::Match($dump, 'content-desc="' + [regex]::Escape($description) + '"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')
    if (-not $m.Success) { $m = [regex]::Match($dump, 'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*content-desc="' + [regex]::Escape($description) + '"') }
    if (-not $m.Success) { throw "no element named '$description' on the screen" }
    $x = ([int]$m.Groups[1].Value + [int]$m.Groups[3].Value) / 2; $y = ([int]$m.Groups[2].Value + [int]$m.Groups[4].Value) / 2
    Adb shell input tap ([int]$x) ([int]$y) | Out-Null
    Start-Sleep -Milliseconds 900
}
function Start-Fresh() {
    Adb shell am force-stop $pkg | Out-Null
    Adb shell pm clear $pkg | Out-Null
    Adb shell cmd statusbar collapse | Out-Null
    Adb shell input keyevent 224 | Out-Null
    Adb shell wm dismiss-keyguard | Out-Null
    Adb shell am start -n "$pkg/.MainActivity" --es com.tworabbitssoftware.foldmark.DEBUG_OPEN_URI $uri | Out-Null
    Start-Sleep 6
}
function Take-Mode($name) {
    Start-Fresh
    Shot "$name-1-at-rest.png"
    Tap-ByDescription 'Document menu'
    Shot "$name-2-menu.png"
    Tap-ByDescription 'Zoom in'
    Tap-ByDescription 'Zoom in'
    Start-Sleep 1
    Shot "$name-3-menu-after-two-plus.png"
    Adb shell input keyevent KEYCODE_BACK | Out-Null
    Start-Sleep 3
    Shot "$name-4-zoomed.png"
}

$oldFont = ("" + (Adb shell settings get system font_scale)).Trim()
if ($oldFont -eq 'null' -or $oldFont -eq '') { $oldFont = '1.0' }
try {
    Adb shell settings put system font_scale 1.0 | Out-Null
    Adb shell cmd uimode night no | Out-Null
    Take-Mode 'light'
    Adb shell cmd uimode night yes | Out-Null
    Start-Sleep 2
    Take-Mode 'dark'
    Adb shell cmd uimode night no | Out-Null
    Adb shell settings put system font_scale 2.0 | Out-Null
    Start-Sleep 2
    Take-Mode 'text-200'
} finally {
    Adb shell settings put system font_scale $oldFont | Out-Null
    Adb shell cmd uimode night no | Out-Null
}
Write-Host "screens in $Out"
Get-ChildItem $Out | ForEach-Object { Write-Host "  $($_.Name)" }
} finally {
    $env:ANDROID_SERIAL = $savedSerial
}

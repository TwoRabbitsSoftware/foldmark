# SPDX-License-Identifier: AGPL-3.0-or-later
#
# K7: Android's own start-up screen follows the page colours (Android 13 and later), on a running emulator with the DEBUG build and its test APK installed.
#
# Two cases, each: the app is told the page colours by an instrumentation (NightStartupScriptStep#chooseThePageColoursFromTheScript, which also waits for the app to ask Android for the start-up
# theme), the app process is killed, the app is started cold, and a burst of screenshots is taken from the first moment. The start-up screen is the frame that is ONE flat colour from edge to edge
# (five points of the screen agree): its colour is read.
#   night   -> the flat frame is dark (about #0E0E0E, the dark around the pages in Night and Dim)
#   normal  -> (the reverse, after Night) the flat frame is light again
# The phone is held in its light mode for the run (so that "light" has one meaning) and put back at the end. On Android 12 and older the start-up screen cannot be chosen by the app: the script says so
# and checks nothing (exit 0). A run that never sees a flat frame (a start so fast that no start-up screen was on the screen) is not a pass: it says so and exits 1.
# Exit code 0 = both cases passed, or this Android is older than 13.
#
# Needs: the emulator running (the team's rule 2: take the lock first), the debug APK and its test APK installed (run-instrumented.ps1 -NightStartup does both), ANDROID_HOME set.

param([string]$Out = (Join-Path $env:TEMP 'foldmark-night-startup'), [ValidateSet(0, 1, 2)][int]$Slot = 0, [string]$LockFile = '', [switch]$Force, [string]$Avd = '')
$ErrorActionPreference = 'Stop'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
# the emulator of ONE slot (-Slot 1|2; else run-instrumented's ANDROID_SERIAL; else slot 1): every adb call below goes to its serial and to no other
. (Join-Path $PSScriptRoot '..\android\emulator-slot.ps1')
# Only on a slot whose lock is this seat's, checked before any adb call (exit 8; -Force is for the lead)
if (-not (Test-SlotLockIsMine -Slot $Slot -LockFile $LockFile -Force:$Force -Avd $Avd)) { exit 8 }
$savedSerial = $env:ANDROID_SERIAL   # Set-DeviceSlot sets it for this script only: it is put back at the end, whatever happens
$slotInfo = Set-DeviceSlot -Slot $Slot -Adb $adb
function Adb { Invoke-AdbBounded $adb $args 60 }
$failures = 0
try {
    Write-Host "night start-up on slot $($slotInfo.Slot) ($($slotInfo.Serial), AVD $(Get-DeviceAvdName $adb $slotInfo.Serial))"
    $pkg = 'com.tworabbitssoftware.foldmark'
    $extraUri = 'com.tworabbitssoftware.foldmark.DEBUG_OPEN_URI'
    $sdk = [int](("" + (Adb shell getprop ro.build.version.sdk)).Trim())
    Write-Host "Android SDK $sdk"
    if ($sdk -lt 33) {
        Write-Host 'Android 12 and older: the start-up screen follows the phone and the app cannot choose it (SplashScreen.setSplashScreenTheme is Android 13). Nothing to check.'
        exit 0
    }
    New-Item -ItemType Directory -Force $Out | Out-Null
    Add-Type -AssemblyName System.Drawing

    function Choose($colours) {
        # the app is told in its own process (and asks Android for the theme before the test ends); the process is then killed, so that the next start is a cold one
        $result = (Adb shell am instrument -w -e class "$pkg.NightStartupScriptStep#chooseThePageColoursFromTheScript" -e foldmark.pageColors $colours "$pkg.test/androidx.test.runner.AndroidJUnitRunner") -join "`n"
        if ($result -notmatch 'OK \(1 test\)') { throw "the app could not be told '$colours': $result" }
        Adb shell am force-stop $pkg | Out-Null
        Start-Sleep -Seconds 2
    }

    # A burst of screenshots from the moment of the start; returns the colour of the flat frame, or null when there was none
    function Flat-ColourOfStart($name) {
        Adb shell input keyevent 224 | Out-Null
        Adb shell wm dismiss-keyguard | Out-Null
        Adb shell input keyevent KEYCODE_HOME | Out-Null
        Start-Sleep -Seconds 1
        # one shell call: the start and then as many screenshots as the start takes, so that nothing waits for the host between them
        Adb shell "rm -f /sdcard/fm-nst-*.png; am start -n $pkg/.MainActivity --es $extraUri content://$pkg.fixtures/plain-text.pdf >/dev/null; i=0; while [ `$i -lt 14 ]; do screencap -p /sdcard/fm-nst-`$i.png; i=`$((i+1)); done" | Out-Null
        $found = $null
        $seen = @()
        for ($i = 0; $i -lt 14; $i++) {
            $path = Join-Path $Out "$name-$i.png"
            Adb pull "/sdcard/fm-nst-$i.png" $path | Out-Null
            if (-not (Test-Path $path)) { continue }
            $bmp = [System.Drawing.Bitmap]::new($path)
            try {
                $w = $bmp.Width; $h = $bmp.Height
                $mid = [int]($h / 2); $left = 8; $right = $w - 8; $high = 150; $low = $h - 150
                $points = @(@($left, $mid), @($right, $mid), @($left, $high), @($right, $high), @($left, $low), @($right, $low)) | ForEach-Object { $bmp.GetPixel($_[0], $_[1]) }
                $same = (($points | ForEach-Object { "$($_.R),$($_.G),$($_.B)" } | Select-Object -Unique).Count -eq 1)
                $seen += ('{0}: #{1:X2}{2:X2}{3:X2}{4}' -f $i, $points[0].R, $points[0].G, $points[0].B, $(if ($same) { ' (flat)' } else { '' }))
                if ($same -and -not $found) { $found = $points[0] }
            } finally { $bmp.Dispose() }
        }
        Write-Host "  $name frames (left edge, middle): $($seen -join '; ')"
        Adb shell "rm -f /sdcard/fm-nst-*.png" | Out-Null
        return $found
    }

    function Luminance($c) { return [int](0.2126 * $c.R + 0.7152 * $c.G + 0.0722 * $c.B) }

    try {
        # "light" must mean one thing: the phone is held in its light mode (and put back below)
        $uiBefore = ("" + (Adb shell cmd uimode night)).Trim()
        Adb shell cmd uimode night no | Out-Null

        Choose 'night'
        $night = Flat-ColourOfStart 'night'
        if ($null -eq $night) { Write-Host 'FAIL night: no flat start-up frame was seen (the start was too fast, or the start-up screen was not caught)'; $failures++ }
        else {
            $lum = Luminance $night
            $ok = $lum -lt 40
            Write-Host ("{0} night: the start-up screen is #{1:X2}{2:X2}{3:X2} (brightness {4}; dark means under 40)" -f $(if ($ok) { 'ok  ' } else { 'FAIL' }), $night.R, $night.G, $night.B, $lum)
            if (-not $ok) { $failures++ }
        }

        Choose 'normal'
        $normal = Flat-ColourOfStart 'normal'
        if ($null -eq $normal) { Write-Host 'FAIL normal: no flat start-up frame was seen'; $failures++ }
        else {
            $lum = Luminance $normal
            $ok = $lum -gt 160
            Write-Host ("{0} normal after night: the start-up screen is #{1:X2}{2:X2}{3:X2} (brightness {4}; light means over 160)" -f $(if ($ok) { 'ok  ' } else { 'FAIL' }), $normal.R, $normal.G, $normal.B, $lum)
            if (-not $ok) { $failures++ }
        }
    } finally {
        Adb shell am force-stop $pkg | Out-Null
        if ($uiBefore -match 'yes') { Adb shell cmd uimode night yes | Out-Null } else { Adb shell cmd uimode night no | Out-Null }
    }
    Write-Host "screens in $Out"
} finally {
    $env:ANDROID_SERIAL = $savedSerial
}
if ($failures -gt 0) { exit 1 }
exit 0

# SPDX-License-Identifier: AGPL-3.0-or-later
#
# WO-3: the highlight and the place survive Android closing the app, on a running emulator (pdf-phone), with the DEBUG build installed.
#
# Two cases, each: open plain-text.pdf, long press the word "outline", tap Highlight, wait for the journal, go Home, kill the process, come back.
#   A  "am kill": Android closes the app process while it is in the background; the Activity comes back with saved state and no session, and
#      the app reopens the same document from its saved address, with the place and the highlight (from the journal).
#   B  "Don't keep activities": the Activity is destroyed on leaving, the process stays; the session is still there.
# It checks the screen (a real screenshot: yellow pixels under the word) and the ledger files on the device. Exit code 0 = both passed.
#
# Needs: the emulator running (the team's rule 2: take the lock first), the debug APK installed, ANDROID_HOME set.

param([string]$Out = (Join-Path $env:TEMP 'foldmark-process-death'), [ValidateSet(0, 1, 2)][int]$Slot = 0, [string]$LockFile = '', [switch]$Force, [string]$Avd = '')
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
Write-Host "process death on slot $($slotInfo.Slot) ($($slotInfo.Serial), AVD $(Get-DeviceAvdName $adb $slotInfo.Serial))"
$pkg = 'com.tworabbitssoftware.foldmark'
$uri = "content://$pkg.fixtures/plain-text.pdf"
New-Item -ItemType Directory -Force $Out | Out-Null
Add-Type -AssemblyName System.Drawing
# the window of this emulator: the script runs on the phone, the Android 10 phone and the unfolded fold (the last size line is the override, if there is one)
$sizeMatch = [regex]::Matches(((Adb shell wm size) -join ' '), '(\d+)x(\d+)') | Select-Object -Last 1
$W = [int]$sizeMatch.Groups[1].Value
$H = [int]$sizeMatch.Groups[2].Value

function PidOf { ("" + (Adb shell pidof $pkg)).Trim() }
function Shot($name) {
    Adb shell screencap -p /sdcard/fm-shot.png | Out-Null
    $path = Join-Path $Out $name
    Adb pull /sdcard/fm-shot.png $path | Out-Null
    return $path
}
function YellowPixels($path) {
    $bmp = [System.Drawing.Bitmap]::new($path)
    try {
        $count = 0
        for ($y = 300; $y -lt [math]::Min($bmp.Height, [int]($H * 0.6)); $y += 1) {
            for ($x = 0; $x -lt $bmp.Width; $x += 2) {
                $p = $bmp.GetPixel($x, $y)
                if ($p.R -gt 200 -and $p.G -gt 200 -and $p.B -lt 140) { $count++ }
            }
        }
        return $count
    } finally { $bmp.Dispose() }
}
function DiffRatio($a, $b) {
    $x = [System.Drawing.Bitmap]::new($a); $y = [System.Drawing.Bitmap]::new($b)
    try {
        $diff = 0; $n = 0
        for ($row = 300; $row -lt [math]::Min($x.Height, 2300); $row += 4) {
            for ($col = 0; $col -lt $x.Width; $col += 4) {
                $p = $x.GetPixel($col, $row); $q = $y.GetPixel($col, $row); $n++
                if ([math]::Abs($p.R - $q.R) + [math]::Abs($p.G - $q.G) + [math]::Abs($p.B - $q.B) -gt 60) { $diff++ }
            }
        }
        return $diff / $n
    } finally { $x.Dispose(); $y.Dispose() }
}
function Check($ok, $what) { if (-not $ok) { throw "FAILED: $what" } else { Write-Host "ok: $what" } }
function LedgerFiles() { (Adb shell "run-as $pkg find no_backup/edit-ledger -type f 2>/dev/null") -join ' ' }
function LedgerJournalLines() { (Adb shell "run-as $pkg sh -c 'cat no_backup/edit-ledger/*/journal 2>/dev/null | wc -l'").Trim() }
function Wait-For($what, [scriptblock]$cond, $seconds = 30) {
    $end = (Get-Date).AddSeconds($seconds)
    while (-not (& $cond)) { if ((Get-Date) -gt $end) { throw "timed out: $what" }; Start-Sleep -Milliseconds 500 }
}
function Start-Fresh() {
    Adb shell am force-stop $pkg | Out-Null
    Adb shell pm clear $pkg | Out-Null
    Adb shell input keyevent 224 | Out-Null
    Adb shell wm dismiss-keyguard | Out-Null
    Adb logcat -c
    Adb shell am start -n "$pkg/.MainActivity" --es com.tworabbitssoftware.foldmark.DEBUG_OPEN_URI $uri | Out-Null
    # wait until page 1 is really there: a cold first launch (the splash, the engine process, the opening screen) takes longer than a fixed 5 s on a slow start
    Wait-For 'page 1 shown' { ((Adb shell "uiautomator dump /sdcard/fm-ui0.xml >/dev/null; cat /sdcard/fm-ui0.xml") -join '') -match 'Page 1 of 3' } 60
    Start-Sleep 1
}
function Return-FromRecents() {
    # what the user does: open the recent apps and tap the app, so Android brings the task back with its saved state
    Adb shell input keyevent KEYCODE_APP_SWITCH | Out-Null
    Start-Sleep 3
    # on a large screen the recent apps list several apps: tap the card of this app (its picture is named after it); on a phone it is the middle of the screen
    $recents = (Adb shell "uiautomator dump /sdcard/fm-rec.xml >/dev/null; cat /sdcard/fm-rec.xml") -join ''
    $card = [regex]::Match($recents, 'content-desc="Foldmark"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')
    if ($card.Success) {
        Adb shell input tap ([int](([int]$card.Groups[1].Value + [int]$card.Groups[3].Value) / 2)) ([int](([int]$card.Groups[2].Value + [int]$card.Groups[4].Value) / 2)) | Out-Null
    } else {
        Adb shell input tap ([int]($W / 2)) ([int]($H * 0.41)) | Out-Null
    }
}
function Highlight-Word() {
    # "outline" on page 1: x 203 to 239 pt, y 181 to 192 pt on a page 595.3 pt wide; the page is as wide as the window (Fit width)
    # the page starts below the status bar and the title bar: find where
    $ui = (Adb shell "uiautomator dump /sdcard/fm-ui0.xml >/dev/null; cat /sdcard/fm-ui0.xml") -join ''
    $top = 0
    $scale = $W / 595.3
    $pm = [regex]::Match($ui, 'content-desc="Page 1 of 3"[^>]*bounds="\[(-?\d+),(-?\d+)\]\[(\d+),')
    if ($pm.Success) { $top = [int]$pm.Groups[2].Value; $scale = ([int]$pm.Groups[3].Value - [int]$pm.Groups[1].Value) / 595.3 }
    $x = [int](221 * $scale); $y = [int]($top + 186.8 * $scale)
    Adb shell input swipe $x $y $x $y 1500 | Out-Null          # a long press
    Start-Sleep 2
    # SH-07's menu (WO-16, fa0abec3, 2026-11-20) names each action by its content description and hides the label from accessibility, so the dump has
    # content-desc="Highlight" and no text="Highlight" (the search for the text alone failed from then on, tk-35fd466e3ad3): either attribute is taken, in either order
    $m = $null
    for ($look = 0; $look -lt 5 -and -not ($m -and $m.Success); $look++) {
        if ($look -gt 0) { Start-Sleep 1 }
        $dump = (Adb shell "uiautomator dump /sdcard/fm-ui.xml >/dev/null; cat /sdcard/fm-ui.xml") -join ''
        foreach ($pattern in @('(?:text|content-desc)="Highlight"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', 'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*(?:text|content-desc)="Highlight"')) {
            if (-not ($m -and $m.Success)) { $m = [regex]::Match($dump, $pattern) }
        }
    }
    Check $m.Success 'the Highlight button appeared after the long press'
    $bx = ([int]$m.Groups[1].Value + [int]$m.Groups[3].Value) / 2; $by = ([int]$m.Groups[2].Value + [int]$m.Groups[4].Value) / 2
    Adb shell input tap ([int]$bx) ([int]$by) | Out-Null
    Wait-For 'the journal holds the highlight' { (LedgerJournalLines) -eq '1' } 15
    Write-Host "journal written: $(LedgerFiles)"
}

# ---------------------------------------------------------------- case A: am kill
Write-Host '== A: Android kills the app in the background'
Start-Fresh
$before = YellowPixels (Shot 'a-0-before.png')
Highlight-Word
Wait-For 'yellow on screen' { (YellowPixels (Shot 'a-1-highlighted.png')) -gt ($before + 100) } 20
Adb shell input swipe ([int]($W / 2)) ([int]($H * 0.74)) ([int]($W / 2)) ([int]($H * 0.41)) 500 | Out-Null          # the reader scrolls on, so the place is not the start
Start-Sleep 2
$placeShot = Shot 'a-1b-scrolled.png'
Start-Sleep 3                                                    # the journal rule: on disk within 2 s, also after 3 s
Adb shell input keyevent KEYCODE_HOME | Out-Null
Start-Sleep 2
$pidBefore = (PidOf)
Adb shell am kill $pkg | Out-Null
Start-Sleep 2
$pidAfterKill = (PidOf)
Check ($pidAfterKill -eq '') "the app process ($pidBefore) is gone after am kill"
Check ((LedgerJournalLines) -eq '1') 'the journal is still on disk after the kill'
Adb logcat -c
Return-FromRecents
Wait-For 'the app came back' { (PidOf) -ne '' } 20
# the restore shows its opening screen first (about 6 s on the phone): poll until the screen matches what it showed before the kill, up to 20 s, instead of one look after a fixed wait
$restoreWatch = [Diagnostics.Stopwatch]::StartNew()
do {
    Start-Sleep 1
    $restoredNow = Shot 'a-2-restored.png'
    $restoredDiff = DiffRatio $placeShot $restoredNow
} while ($restoredDiff -ge 0.02 -and $restoreWatch.Elapsed.TotalSeconds -lt 20)
Write-Host ("the restored screen matched after {0:N1} s (difference {1:N3})" -f $restoreWatch.Elapsed.TotalSeconds, $restoredDiff)
$log = (Adb logcat -d -s FoldmarkApp:I MainActivity:I) -join "`n"
$afterA = YellowPixels (Shot 'a-2-restored.png')
Write-Host "yellow before $before, highlighted $((YellowPixels (Join-Path $Out 'a-1-highlighted.png'))), restored $afterA"
Check ((DiffRatio $placeShot (Join-Path $Out 'a-2-restored.png')) -lt 0.02) 'A: the place is the same: the screen matches what it showed before the kill (less than 2 percent of it differs)'
Adb shell input swipe ([int]($W / 2)) ([int]($H * 0.41)) ([int]($W / 2)) ([int]($H * 0.74)) 500 | Out-Null         # scroll back up to the word
# poll for the highlight under the word instead of one look after a fixed wait: the scroll and the tiles take a moment
Wait-For 'the highlight is back under the word' { (YellowPixels (Shot 'a-3-scrolled-back.png')) -gt ($before + 100) } 20
$scrolledBack = YellowPixels (Shot 'a-3-scrolled-back.png')
Check ($scrolledBack -gt ($before + 100)) "A: the highlight is back under the word after the restart (yellow $scrolledBack)" 'A: the same document is back with its highlight, without a question'
$dumpA = (Adb shell "uiautomator dump /sdcard/fm-ui.xml >/dev/null; cat /sdcard/fm-ui.xml") -join ''
Check ($dumpA -match 'Page 1 of 3') 'A: it is the same document (3 pages), opened by the app itself'
Check ((LedgerJournalLines) -eq '1') 'A: the journal still holds exactly one entry (the replay did not add a second)'

# ---------------------------------------------------------------- case B: Don't keep activities
Write-Host "== B: Don't keep activities"
Adb shell settings put global always_finish_activities 1 | Out-Null
try {
    Start-Fresh
    $beforeB = YellowPixels (Shot 'b-0-before.png')
    Highlight-Word
    Wait-For 'yellow on screen' { (YellowPixels (Shot 'b-1-highlighted.png')) -gt ($beforeB + 100) } 20
    $pidB = (PidOf)
    Adb shell input keyevent KEYCODE_HOME | Out-Null
    # poll until the app is really in the background, instead of a fixed wait
    Wait-For 'the launcher is in front' { ((Adb shell "dumpsys window | grep mCurrentFocus") -join '') -notmatch 'foldmark' } 15
    Return-FromRecents
    Check ((PidOf) -eq $pidB) "B: the process stayed ($pidB): it was the Activity that was rebuilt, not the app"
    Wait-For 'the highlight is back after the Activity was rebuilt' { (YellowPixels (Shot 'b-2-back.png')) -gt ($beforeB + 100) } 20
    $afterB = YellowPixels (Shot 'b-2-back.png')
    Check ($afterB -gt ($beforeB + 100)) "B: the highlight is still there after the Activity was rebuilt (yellow $afterB)"
    Check ((LedgerJournalLines) -eq '1') 'B: the journal still holds exactly one entry'
} finally {
    # Put "Don't keep activities" back, READ IT BACK, and make the phone write it to its disk: the run script stops the emulator right after this script, and a change that is
    # still in the phone's memory is lost with it (the next seat's run then finds it at 1; the lead's note on WO-11, reproduced by two runs in a row).
    Adb shell settings put global always_finish_activities 0 | Out-Null
    $left = ((Adb shell settings get global always_finish_activities) -join '').Trim()
    Write-Host "Don't keep activities put back: always_finish_activities=$left"
    Adb shell sync | Out-Null
    Start-Sleep -Seconds 6
    if ($left -ne '0') { throw "always_finish_activities is '$left' and could not be put back to 0" }
}
Write-Host 'PASS: process death and Do not keep activities'
} finally {
    $env:ANDROID_SERIAL = $savedSerial
}

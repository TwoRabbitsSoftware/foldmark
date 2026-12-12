# SPDX-License-Identifier: AGPL-3.0-or-later
#
# How scripts\android\run-on-real-device.ps1 JUDGES what a real phone answers. These are plain functions of the text a phone gave (no adb is called here), so that scripts\quality\real-device-run-cases.ps1
# can try them with made-up answers. Dot-sourced by the script and by the cases.
#
# An "answer" is what Invoke-AdbLimited (emulator-slot.ps1) returns: TimedOut, ExitCode, Output (both streams), StdOut, StdErr.

# The packages of ours that a phone lists, or $null when the phone did not really answer.
#   - A list that came back is judged by its TEXT (the lines "package:<name>"), whatever the exit code says: a phone can answer "nothing" with a non-zero exit code through a bridge.
#   - An answer with no list in it is an empty list only when it holds no error text and the phone still answers a plain question ($StillAnswers: for example a getprop); a dropped link is not
#     an empty list.
#   - EMPTY IS NOT $null: the list is returned with a comma in front, because PowerShell unrolls an empty array into nothing and the caller's variable would then be $null, "the phone did not answer"
#     (the bug of the first version: on a phone with the app NOT installed, the normal case, the script stopped with exit 5 "did not answer the question which packages it has").
function Read-PackageAnswer($Answer, [string]$Package, [scriptblock]$StillAnswers) {
    if ($Answer.TimedOut) { return $null }
    $lines = @($Answer.StdOut -split "`r?`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^package:' })
    if ($lines.Count -gt 0) {
        return , @($lines | ForEach-Object { $_ -replace '^package:', '' } | Where-Object { $_ -match ('^' + [regex]::Escape($Package) + '(\.test)?$') })
    }
    if ($Answer.Output -match "(?i)error:|device offline|no devices|device '.*' not found|closed|cannot connect|unauthorized|exception|can't find") { return $null }
    if (& $StillAnswers) { return , @() }
    return $null
}

# A rotation setting as the phone prints it ("0", "1", "null" for a setting that is not set, an error text): the number, or $null when it is not a number (then the script leaves the rotation alone).
function ConvertTo-RotationSetting([string]$Text) {
    $t = $Text.Trim()
    if ($t -match '^[0-3]$') { return [int]$t }
    return $null
}

# Does a touch reach the phone? The script sends one `input tap` to the top left corner (nothing is there to press) and reads `dumpsys input`. What this can know: the tap command was accepted, and the phone
# lists a touch screen. It cannot see what a tap did on the screen: the verdict says "accepted", "unclear" (the tap was accepted but there is nothing to read) or "failed" (the command itself did not work).
function Read-TouchAnswer($Tap, $Dump) {
    if ($Tap.TimedOut) { return [pscustomobject]@{ Verdict = 'failed'; Detail = 'input tap did not answer in time' } }
    if ($Tap.ExitCode -ne 0 -or $Tap.Output -match '(?i)error|exception|permission denied|not allowed|closed') { return [pscustomobject]@{ Verdict = 'failed'; Detail = ('input tap: ' + $Tap.Output.Trim()) } }
    if ($Dump.TimedOut -or [string]::IsNullOrWhiteSpace($Dump.StdOut)) { return [pscustomobject]@{ Verdict = 'unclear'; Detail = 'input tap was accepted; dumpsys input gave no answer' } }
    $touch = @($Dump.StdOut -split "`r?`n" | Where-Object { $_ -match '(?i)touch' } | ForEach-Object { $_.Trim() })
    if ($touch.Count -gt 0) { return [pscustomobject]@{ Verdict = 'accepted'; Detail = ('input tap was accepted; dumpsys input lists a touch screen: ' + $touch[0]) } }
    return [pscustomobject]@{ Verdict = 'unclear'; Detail = 'input tap was accepted; dumpsys input lists no touch screen (it may be spelled in another way on this phone)' }
}

# Puts the rotation back and NEVER throws: its caller is the finally block of the real-device script, whose first job is the uninstall (somebody's data on a lab phone matters more than a rotation), and
# the script also calls it LAST and inside a try of its own. $Set is called as `& $Set <name> <number>`, $Get returns the rotation as it is now (Auto and User). Returns the sentence to say.
function Restore-Rotation($Before, [scriptblock]$Set, [scriptblock]$Get) {
    try {
        & $Set 'user_rotation' $Before.User
        & $Set 'accelerometer_rotation' $Before.Auto
        $back = & $Get
        if ($back.Auto -eq $Before.Auto -and $back.User -eq $Before.User) { return "rotation put back: accelerometer_rotation=$($back.Auto) user_rotation=$($back.User)" }
        return "COULD NOT CONFIRM the rotation is back (it was accelerometer_rotation=$($Before.Auto) user_rotation=$($Before.User); now $($back.Auto) and $($back.User)): put it back by hand in the phone's settings"
    } catch {
        return "COULD NOT PUT THE ROTATION BACK ($($_.Exception.Message)); it was accelerometer_rotation=$($Before.Auto) user_rotation=$($Before.User): put it back by hand in the phone's settings"
    }
}

# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Dry test of the wait for a system dialog (scripts\android\system-dialog.ps1): no phone, no emulator; the focus check, the sleep and the clock are stubs.
#
#   scripts\quality\system-dialog-cases.ps1
#
# Exit code: the number of cases that did not do what they should (0 = all as they should).

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '..\android\system-dialog.ps1')

$anr = 'mCurrentFocus=Window{1a2b u0 Application Not Responding: com.android.systemui}'
$homeScreen = 'mCurrentFocus=Window{3c4d u0 com.google.android.apps.nexuslauncher/com.google.android.apps.nexuslauncher.NexusLauncherActivity}'
$failed = 0

# runs the wait with a fake clock that the fake sleep moves on; [answers] are the focus lines the looks get, in order (the last one repeats); [looksTake] is how long one focus check takes
function Invoke-Case([string]$first, [string[]]$answers, [int]$looksTake = 0) {
    $state = [pscustomobject]@{ Now = [DateTime]::new(2026, 1, 1, 0, 0, 0, [DateTimeKind]::Utc); Looks = 0; Slept = @(); Lines = (New-Object System.Collections.ArrayList) }
    $getFocus = { $i = [Math]::Min($state.Looks, $answers.Count - 1); $state.Looks++; $state.Now = $state.Now.AddSeconds($looksTake); $answers[$i] }.GetNewClosure()
    $sleep = { param($s) $state.Slept += $s; $state.Now = $state.Now.AddSeconds($s) }.GetNewClosure()
    $clock = { $state.Now }.GetNewClosure()
    $log = { param($m) [void]$state.Lines.Add($m) }.GetNewClosure()
    $r = Wait-ForSystemDialogToClear -Focus $first -GetFocus $getFocus -Log $log -Sleep $sleep -Clock $clock
    [pscustomobject]@{ Result = $r; Slept = $state.Slept; Lines = $state.Lines; FocusChecks = $state.Looks }
}

function Check([string]$name, [bool]$ok, [string]$detail) {
    if ($ok) { Write-Host "ok   $name" } else { Write-Host "FAIL $name : $detail"; $script:failed++ }
}

# 1. nothing in front: no wait, no focus check, no log line
$c = Invoke-Case $homeScreen @($homeScreen)
Check 'no dialog: goes on at once, looks 0 times, waits 0 s, logs nothing' ($c.Result.Cleared -and $c.FocusChecks -eq 0 -and $c.Result.WaitedSeconds -eq 0 -and $c.Lines.Count -eq 0) "cleared=$($c.Result.Cleared) checks=$($c.FocusChecks) waited=$($c.Result.WaitedSeconds) lines=$($c.Lines.Count)"

# 2. a dialog that clears at the third look
$c = Invoke-Case $anr @($anr, $anr, $homeScreen)
Check 'a dialog that clears at the third look: goes on after 30 s, 3 looks, the focus is the home screen' ($c.Result.Cleared -and $c.Result.Looks -eq 3 -and $c.Result.WaitedSeconds -eq 30 -and $c.Result.Focus -eq $homeScreen) "cleared=$($c.Result.Cleared) looks=$($c.Result.Looks) waited=$($c.Result.WaitedSeconds)"
Check 'every look is logged (a line for the start and one per look), each with its second' ($c.Lines.Count -eq 4 -and $c.Lines[1] -like 'look 1, after 10 s*' -and $c.Lines[3] -like 'look 3, after 30 s*') ($c.Lines -join ' | ')

# 3. a dialog that never clears: gives up after 120 s, 12 looks, the way it did before (the caller exits 5)
$c = Invoke-Case $anr @($anr)
Check 'a dialog that stays: gives up after 120 s and 12 looks, not cleared' ((-not $c.Result.Cleared) -and $c.Result.Looks -eq 12 -and $c.Result.WaitedSeconds -eq 120) "cleared=$($c.Result.Cleared) looks=$($c.Result.Looks) waited=$($c.Result.WaitedSeconds)"
Check 'it sleeps 10 s between looks (never more)' ((@($c.Slept | Where-Object { $_ -ne 10 }).Count -eq 0) -and $c.Slept.Count -eq 12) ($c.Slept -join ',')

# 4. a slow focus check counts as time: 25 s per look is 35 s per round, so the 120 s run out after 4 looks (4 x 35 = 140 s), not 12
$c = Invoke-Case $anr @($anr) 25
Check 'a slow focus check (25 s) is counted as waiting time: stops after 4 looks' ((-not $c.Result.Cleared) -and $c.Result.Looks -eq 4 -and $c.Result.WaitedSeconds -ge 120) "looks=$($c.Result.Looks) waited=$($c.Result.WaitedSeconds)"

# 4b. a phone that stops answering is NOT a dialog that went away (the reviewer's NIT-1): it is not "cleared by itself"
$silent = 'no answer within 20 s'
$c = Invoke-Case $anr @($anr, $silent, $homeScreen)
Check 'a look that gets no answer is not a clear: the wait goes on, and clears only at the real focus (third look)' ($c.Result.Cleared -and $c.Result.Reason -eq 'cleared' -and $c.Result.Looks -eq 3 -and $c.Result.Focus -eq $homeScreen) "cleared=$($c.Result.Cleared) reason=$($c.Result.Reason) looks=$($c.Result.Looks) focus=$($c.Result.Focus)"
$c = Invoke-Case $anr @($silent)
Check 'a phone that never answers again is not cleared (reason no-answer, after 120 s, 12 looks)' ((-not $c.Result.Cleared) -and $c.Result.Reason -eq 'no-answer' -and $c.Result.Looks -eq 12 -and $c.Result.WaitedSeconds -eq 120) "cleared=$($c.Result.Cleared) reason=$($c.Result.Reason) looks=$($c.Result.Looks) waited=$($c.Result.WaitedSeconds)"
$c = Invoke-Case $anr @($anr, 'device gone')
Check 'a phone that is gone stops the wait at once, not cleared (reason gone, second look)' ((-not $c.Result.Cleared) -and $c.Result.Reason -eq 'gone' -and $c.Result.Looks -eq 2) "cleared=$($c.Result.Cleared) reason=$($c.Result.Reason) looks=$($c.Result.Looks)"
$c = Invoke-Case $anr @($anr)
Check 'a dialog that stays says still-there' ((-not $c.Result.Cleared) -and $c.Result.Reason -eq 'still-there') "reason=$($c.Result.Reason)"
$c = Invoke-Case $homeScreen @($homeScreen)
Check 'nothing in front says cleared with no look' ($c.Result.Cleared -and $c.Result.Reason -eq 'cleared' -and $c.Result.Looks -eq 0) "reason=$($c.Result.Reason) looks=$($c.Result.Looks)"

# 5. the other dialogs the run script knows
foreach ($dialog in @("mCurrentFocus=Window{5e u0 Pixel Launcher isn't responding}", 'mCurrentFocus=Window{6f u0 Unfortunately, Photos has stopped}', 'mCurrentFocus=Window{70 u0 Gallery keeps stopping}')) {
    Check "recognised as a dialog: $dialog" (Test-SystemDialogFocus $dialog) ''
}
Check 'not a dialog: an app window, an empty line, "no answer within 20 s"' ((-not (Test-SystemDialogFocus $homeScreen)) -and (-not (Test-SystemDialogFocus '')) -and (-not (Test-SystemDialogFocus 'no answer within 20 s'))) ''

# 6. the run script itself still waits and still refuses the same way (the text it prints is what other tools look for)
$run = Get-Content -Raw (Join-Path $PSScriptRoot '..\android\run-instrumented.ps1')
Check 'run-instrumented.ps1 waits (Wait-ForSystemDialogToClear) and still prints "A system dialog is in front. Not running." with exit 5' ($run.Contains('Wait-ForSystemDialogToClear') -and $run.Contains('A system dialog is in front. Not running.') -and ($run -match '(?s)Not running\.[^\r\n]*\$exitCode = 5')) ''

Write-Host "$failed case(s) did not do what they should"
exit $failed

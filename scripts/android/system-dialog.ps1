# SPDX-License-Identifier: AGPL-3.0-or-later
#
# What the run scripts do when the phone shows a system dialog (an "isn't responding" box, a crash box) in front of the app at the first focus check
# (dot-source this file: `. (Join-Path $PSScriptRoot 'system-dialog.ps1')`).
#
# A System UI or launcher "not responding" box right after a boot is the phone's own (the host under load, 1 to 2 GB free) and often clears by itself (lesson
# kn-517612016d54: about seven emulator starts were lost in one day by refusing at once). So the run waits and looks again; **it only waits**: it never presses the
# dialog's buttons and never changes a phone setting.

# What the focus line of such a dialog looks like (the same words the run script has always looked for, before and after the run).
$script:SystemDialogPattern = 'Application Not Responding|isn.t responding|has stopped|keeps stopping'

function Test-SystemDialogFocus([string]$Focus) { return [bool]($Focus -match $script:SystemDialogPattern) }

# What the run script's Get-Focus says when it got no focus line at all: the phone did not answer in time, or it is gone. That is NOT a dialog that went away: the wait goes on looking (no answer) or stops (gone) and never reports it as cleared.
function Test-PhoneSilent([string]$Focus) { return [bool]($Focus -match '^(no answer within|device gone)') }

# Looks at the focus again every [IntervalSeconds] (10 s) for up to [MaxSeconds] (120 s) while [Focus] (the line the first look found) is a system dialog, and writes a log line
# for each look. The three scriptblocks are what a test replaces: [GetFocus] gives the focus line now, [Sleep] waits (seconds in its argument), [Clock] gives the time now.
# The time is the clock's, so a slow focus check (it may take 20 s to answer) counts as the time it took, and the wait never runs much past [MaxSeconds].
# Returns Cleared (a real focus line that is not a dialog: go on), Reason (cleared, still-there, no-answer: the phone did not answer at the end, gone: the phone is gone, which stops the wait at once), Focus (the last line seen),
# WaitedSeconds (whole seconds, 0 when there was nothing to wait for) and Looks. **A phone that stops answering is never Cleared**: it is not a dialog that went away.
function Wait-ForSystemDialogToClear {
    param(
        [Parameter(Mandatory)][AllowEmptyString()][string]$Focus,
        [Parameter(Mandatory)][scriptblock]$GetFocus,
        [scriptblock]$Log = { param($m) Write-Host $m },
        [scriptblock]$Sleep = { param($s) Start-Sleep -Seconds $s },
        [scriptblock]$Clock = { [DateTime]::UtcNow },
        [int]$IntervalSeconds = 10,
        [int]$MaxSeconds = 120
    )
    $start = & $Clock
    $looks = 0
    $waited = 0
    while ((Test-SystemDialogFocus $Focus) -or (Test-PhoneSilent $Focus)) {
        if ($Focus -match '^device gone') { return [pscustomobject]@{ Cleared = $false; Reason = 'gone'; Focus = $Focus; WaitedSeconds = $waited; Looks = $looks } }
        if ($waited -ge $MaxSeconds) {
            return [pscustomobject]@{ Cleared = $false; Reason = $(if (Test-PhoneSilent $Focus) { 'no-answer' } else { 'still-there' }); Focus = $Focus; WaitedSeconds = $waited; Looks = $looks }
        }
        if ($looks -eq 0) { & $Log "A system dialog is in front ($Focus): waiting for it to clear, looking every $IntervalSeconds s for up to $MaxSeconds s." }
        & $Sleep ([Math]::Min($IntervalSeconds, $MaxSeconds - $waited))
        $Focus = [string](& $GetFocus)
        $looks++
        $waited = [int][Math]::Floor(((& $Clock) - $start).TotalSeconds)
        & $Log "look $looks, after $waited s: $Focus"
    }
    return [pscustomobject]@{ Cleared = $true; Reason = 'cleared'; Focus = $Focus; WaitedSeconds = $waited; Looks = $looks }
}

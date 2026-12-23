# SPDX-License-Identifier: AGPL-3.0-or-later
#
# What `adb shell am instrument -w -r` (raw status output) says about each test, so that a run can tell the tests that PASSED from the tests that SKIPPED THEMSELVES.
# `am instrument` ends "OK (n tests)" whether a test ran or stopped at an `assumeTrue` (JUnit's "assumption failure"): the plain text output does not say which. The raw output does:
# every test sends a block of `INSTRUMENTATION_STATUS: key=value` lines that ends with `INSTRUMENTATION_STATUS_CODE: n`:
#    1 the test started       0 it passed        -1 it ended in an error        -2 it failed
#   -3 it was ignored (@Ignore)                 -4 an assumption failed (the test skipped itself)
#
# Dot-sourced by run-instrumented.ps1 and by scripts\quality\instrument-outcome-cases.ps1 (a dry test, no phone).

# The first line of a skipped test's reason: the message of the AssumptionViolatedException without the class name in front of it.
function Get-SkipReason([string]$stack) {
    $first = (($stack -split "`r?`n") | Where-Object { $_ -match '\S' } | Select-Object -First 1)
    if (-not $first) { return '(no reason given)' }
    $reason = ($first -replace '^\s*(?:[\w$]+\.)+[\w$]*(?:Exception|Error)\s*:?\s*', '').Trim()
    if ($reason) { $reason } else { '(no reason given)' }
}

# Reads the raw text of a run and returns what each finished test did:
#   Tests    every finished test (a test that never sent its end block, because the run was cut short, is not counted)
#   Passed, Failed, Skipped    the counts; Skipped holds the tests that stopped at an assumption or were ignored
#   SkippedTests    one object per skipped test: Name (class#method), Reason, Kind ('assumption' or 'ignored')
#   AllSkipped      there were tests and every one of them skipped itself
#   Unfinished      the names of the tests that started and never ended (the phone's process died, or the run was cut short)
# A block with no test name (a class whose set-up failed reports its failure on the class) is a test of the class's own name, so that its failure is counted.
function Get-InstrumentOutcome([string]$text) {
    $tests = New-Object System.Collections.Generic.List[object]
    $pending = [ordered]@{}
    $fields = [ordered]@{}
    $key = $null
    foreach ($line in ($text -split "`r?`n")) {
        if ($line -match '^INSTRUMENTATION_STATUS_CODE:\s*(-?\d+)\s*$') {
            $code = [int]$Matches[1]
            if ($fields.Contains('test') -or $fields.Contains('class')) {
                $testName = "$($fields['test'])".Trim()
                $name = $(if ($testName -and $testName -ne 'null') { "$($fields['class'])#$testName" } else { "$($fields['class'])" }).Trim()
                if ($code -eq 1) { $pending[$name] = $true }
                else {
                    $pending.Remove($name)
                    $tests.Add([pscustomobject]@{ Name = $name; Code = $code; Stack = "$($fields['stack'])" })
                }
            }
            $fields = [ordered]@{}
            $key = $null
        }
        elseif ($line -match '^INSTRUMENTATION_STATUS:\s*([A-Za-z_]+)=(.*)$') {
            $key = $Matches[1]
            $fields[$key] = $Matches[2]
        }
        elseif ($line -match '^INSTRUMENTATION_(RESULT|CODE):') {
            $key = $null
        }
        elseif ($key) {
            $fields[$key] = "$($fields[$key])`n$line"
        }
    }
    $skipped = @($tests | Where-Object { $_.Code -eq -4 -or $_.Code -eq -3 } | ForEach-Object {
        [pscustomobject]@{ Name = $_.Name; Kind = $(if ($_.Code -eq -3) { 'ignored' } else { 'assumption' }); Reason = $(if ($_.Code -eq -3) { '@Ignore' } else { Get-SkipReason $_.Stack }) }
    })
    $failed = @($tests | Where-Object { $_.Code -eq -1 -or $_.Code -eq -2 }).Count
    $passed = @($tests | Where-Object { $_.Code -eq 0 }).Count
    [pscustomobject]@{
        Tests = $tests.Count
        Passed = $passed
        Failed = $failed
        Skipped = $skipped.Count
        SkippedTests = $skipped
        AllSkipped = ($tests.Count -gt 0 -and $skipped.Count -eq $tests.Count)
        Unfinished = @($pending.Keys)
    }
}

# Whether the run counts as passed, FAILING SAFE: the text at the end of `am instrument` is not trusted alone.
#   - the "OK (n tests)" line is looked for only in the final result (after the last INSTRUMENTATION_RESULT), and not when that result has "FAILURES!!!", so an OK line quoted inside a failure's message is not it;
#   - "OK (0 tests)" is not a pass: nothing ran;
#   - any test that failed or errored in the raw status fails the run, whatever the text says; so does a test that started and never ended;
#   - a run in which every test skipped itself tested nothing.
# Returns Ok, Count (the n of the OK line, or '?'), and Reason (a sentence when the run did not pass, else empty).
function Get-RunVerdict([string]$text, $outcome) {
    $final = if ($text -match '(?s).*INSTRUMENTATION_RESULT:(.*)$') { $Matches[1] } else { '' }
    $m = [regex]::Match($final, '(?m)^OK \((\d+) tests?\)')
    # a final result that has "FAILURES!!!" is a failed run, whatever a line of a failure's own message says
    if ($m.Success -and $final -match '(?m)^FAILURES!!!') { $m = [regex]::Match('', 'x') }
    $count = if ($m.Success) { $m.Groups[1].Value } else { '?' }
    $reason = ''
    if ($outcome.Failed -gt 0) { $reason = "$($outcome.Failed) test(s) failed" }
    elseif ($outcome.Unfinished.Count -gt 0) { $reason = "the run ended before $($outcome.Unfinished.Count) test(s) did: $($outcome.Unfinished -join ', ')" }
    elseif (-not $m.Success) {
        $crash = [regex]::Match($final, 'shortMsg=([^\r\n]*)')
        $reason = if ($crash.Success) { "the instrumentation stopped: $($crash.Groups[1].Value.Trim())" } else { 'the instrumentation did not end with OK' }
    }
    elseif ([int]$count -eq 0) { $reason = 'OK (0 tests): no test ran' }
    elseif ($outcome.AllSkipped) { $reason = "every one of the $($outcome.Tests) tests skipped itself, so nothing was tested here" }
    [pscustomobject]@{ Ok = ($reason -eq ''); Count = $count; Reason = $reason }
}

# The lines a run prints after its tests: how many ran, how many passed, how many skipped themselves, and each skipped test with its reason.
function Format-InstrumentOutcome($outcome) {
    $lines = @("Tests: $($outcome.Tests) ran, $($outcome.Passed) passed, $($outcome.Skipped) skipped themselves, $($outcome.Failed) failed")
    foreach ($s in $outcome.SkippedTests) { $lines += "  SKIPPED $($s.Name): $($s.Reason)" }
    foreach ($u in $outcome.Unfinished) { $lines += "  DID NOT FINISH $u (it started and never ended)" }
    $lines
}

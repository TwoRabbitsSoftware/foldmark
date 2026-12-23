# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Dry test of how a device-test run tells passed tests from tests that skipped themselves (scripts\android\instrument-outcome.ps1): no phone, no adb. The texts are what
# `am instrument -w -r` prints (checked against real runs on pdf-phone, 2026-12-22).
#
#   scripts\quality\instrument-outcome-cases.ps1
#
# Exit code: the number of cases that did not do what they should (0 = all as they should).

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '..\android\instrument-outcome.ps1')
$failed = 0
function Check([string]$name, [bool]$ok, [string]$detail) {
    if ($ok) { Write-Host "ok   $name" } else { Write-Host "FAIL $name : $detail"; $script:failed++ }
}

# one test's two blocks: it starts (code 1), then ends with $code (0 passed, -2 failed, -4 skipped itself, -3 ignored)
function Block([string]$class, [string]$test, [int]$code, [string]$stack = '') {
    $b = @("INSTRUMENTATION_STATUS: class=$class", 'INSTRUMENTATION_STATUS: current=1', 'INSTRUMENTATION_STATUS: id=AndroidJUnitRunner', 'INSTRUMENTATION_STATUS: numtests=3',
        'INSTRUMENTATION_STATUS: stream=', "$class" + ':', "INSTRUMENTATION_STATUS: test=$test", 'INSTRUMENTATION_STATUS_CODE: 1')
    $b += @("INSTRUMENTATION_STATUS: class=$class", 'INSTRUMENTATION_STATUS: current=1', 'INSTRUMENTATION_STATUS: id=AndroidJUnitRunner', 'INSTRUMENTATION_STATUS: numtests=3')
    if ($stack) { $b += "INSTRUMENTATION_STATUS: stack=$stack" }
    $b += @("INSTRUMENTATION_STATUS: test=$test", "INSTRUMENTATION_STATUS_CODE: $code")
    $b -join "`r`n"
}
$tail = "INSTRUMENTATION_RESULT: stream=`r`n`r`nTime: 4.1`r`n`r`nOK (3 tests)`r`n`r`n`r`nINSTRUMENTATION_CODE: -1`r`n"
$skipStack = "org.junit.AssumptionViolatedException: This test needs a real phone`r`n`tat org.junit.Assume.assumeTrue(Assume.java:59)`r`n`tat com.example.SomeTest.theTest(SomeTest.kt:12)"

# 1. no test skipped
$o = Get-InstrumentOutcome ((Block 'com.example.SomeTest' 'a' 0), (Block 'com.example.SomeTest' 'b' 0), (Block 'com.example.SomeTest' 'c' 0), $tail -join "`r`n")
Check 'three tests that passed: 3 ran, 3 passed, none skipped, not "all skipped"' ($o.Tests -eq 3 -and $o.Passed -eq 3 -and $o.Skipped -eq 0 -and -not $o.AllSkipped) ($o | Out-String)
Check 'its lines say so' (@(Format-InstrumentOutcome $o)[0] -eq 'Tests: 3 ran, 3 passed, 0 skipped themselves, 0 failed' -and @(Format-InstrumentOutcome $o).Count -eq 1) ((Format-InstrumentOutcome $o) -join '|')

# 2. one skipped itself: the name and the reason are told; the run still counts as passed (the OK line is there)
$text = ((Block 'com.example.SomeTest' 'a' 0), (Block 'com.example.SomeTest' 'theTest' -4 $skipStack), (Block 'com.example.OtherTest' 'c' 0), $tail) -join "`r`n"
$o = Get-InstrumentOutcome $text
Check 'one skipped itself: 3 ran, 2 passed, 1 skipped' ($o.Tests -eq 3 -and $o.Passed -eq 2 -and $o.Skipped -eq 1 -and -not $o.AllSkipped) ($o | Out-String)
Check 'it is named class#method with the reason of its assumption, without the exception name and the stack' ($o.SkippedTests[0].Name -eq 'com.example.SomeTest#theTest' -and $o.SkippedTests[0].Reason -eq 'This test needs a real phone') ($o.SkippedTests | Out-String)
Check 'the lines name it' ((Format-InstrumentOutcome $o) -contains '  SKIPPED com.example.SomeTest#theTest: This test needs a real phone') ((Format-InstrumentOutcome $o) -join '|')
Check 'the OK line of am instrument is still in the text, so a skip does not fail the run' ($text -match '(?m)^OK \((\d+) tests?\)') ''

# 3. a failure is counted as a failure, not as a skip
$o = Get-InstrumentOutcome ((Block 'com.example.SomeTest' 'a' 0), (Block 'com.example.SomeTest' 'b' -2 'java.lang.AssertionError: it did not work'), (Block 'com.example.SomeTest' 'c' -4 $skipStack) -join "`r`n")
Check 'a failed test is a failure' ($o.Failed -eq 1 -and $o.Skipped -eq 1 -and $o.Passed -eq 1) ($o | Out-String)

# 4. every test skipped: that is told, and the run script fails it
$o = Get-InstrumentOutcome ((Block 'com.example.SomeTest' 'a' -4 $skipStack), (Block 'com.example.SomeTest' 'b' -4 'org.junit.AssumptionViolatedException: not on an emulator'), $tail -join "`r`n")
Check 'every test skipped: AllSkipped' ($o.AllSkipped -and $o.Skipped -eq 2 -and $o.Passed -eq 0) ($o | Out-String)

# 5. an ignored test is a skip too; a test with no reason says so
$o = Get-InstrumentOutcome ((Block 'com.example.SomeTest' 'a' 0), (Block 'com.example.SomeTest' 'b' -3), (Block 'com.example.SomeTest' 'c' -4 'org.junit.AssumptionViolatedException') -join "`r`n")
Check '@Ignore is a skip' ($o.Skipped -eq 2 -and $o.SkippedTests[0].Kind -eq 'ignored' -and $o.SkippedTests[0].Reason -eq '@Ignore') ($o.SkippedTests | Out-String)
Check 'an assumption with no message says that it gave none' ($o.SkippedTests[1].Reason -eq '(no reason given)') ($o.SkippedTests | Out-String)

# 6. a run cut short (a test started and never ended), and an empty text, are never "all skipped"
$o = Get-InstrumentOutcome ((Block 'com.example.SomeTest' 'a' -4 $skipStack) + "`r`nINSTRUMENTATION_STATUS: class=com.example.SomeTest`r`nINSTRUMENTATION_STATUS: test=b`r`nINSTRUMENTATION_STATUS_CODE: 1")
Check 'a test that started and never ended is not counted' ($o.Tests -eq 1 -and $o.Skipped -eq 1) ($o | Out-String)
$o = Get-InstrumentOutcome ''
Check 'an empty text is no tests, and not "all skipped"' ($o.Tests -eq 0 -and -not $o.AllSkipped) ($o | Out-String)

# 7. the verdict fails safe: the text of am instrument is not trusted alone
function Verdict([string]$t) { Get-RunVerdict $t (Get-InstrumentOutcome $t) }
$v = Verdict ((Block 'com.example.SomeTest' 'a' 0), (Block 'com.example.SomeTest' 'b' 0), (Block 'com.example.SomeTest' 'c' 0), $tail -join "`r`n")
Check 'a run that passed: Ok, and the number of the OK line' ($v.Ok -and $v.Count -eq '3' -and $v.Reason -eq '') ($v | Out-String)
$v = Verdict ((Block 'com.example.SomeTest' 'a' 0), (Block 'com.example.SomeTest' 'b' -4 $skipStack), (Block 'com.example.SomeTest' 'c' 0), $tail -join "`r`n")
Check 'a skip does not fail the run' ($v.Ok) ($v | Out-String)
$v = Verdict ((Block 'com.example.SomeTest' 'a' -4 $skipStack), (Block 'com.example.SomeTest' 'b' -4 $skipStack), $tail -join "`r`n")
Check 'a run in which every test skipped fails, and says why' ((-not $v.Ok) -and $v.Reason -match 'skipped itself') ($v | Out-String)
$v = Verdict "INSTRUMENTATION_RESULT: stream=`r`n`r`nTime: 0.01`r`n`r`nOK (0 tests)`r`n`r`nINSTRUMENTATION_CODE: -1`r`n"
Check '"OK (0 tests)" fails: no test ran' ((-not $v.Ok) -and $v.Reason -match '0 tests') ($v | Out-String)
$v = Verdict ((Block 'com.example.SomeTest' 'a' 0), (Block 'com.example.SomeTest' 'b' -2 'java.lang.AssertionError: no'), $tail -join "`r`n")
Check 'a failed test in the raw status fails the run, whatever the text says (the text here says OK)' ((-not $v.Ok) -and $v.Reason -match '1 test') ($v | Out-String)
$quoted = "java.lang.AssertionError: the screen said:`r`nOK (3 tests)`r`nand that was not what was wanted"
$failTail = "INSTRUMENTATION_RESULT: stream=`r`n`r`nTime: 1`r`nThere was 1 failure:`r`n1) b(com.example.SomeTest)`r`n$quoted`r`n`r`nFAILURES!!!`r`nTests run: 1,  Failures: 1`r`n`r`nINSTRUMENTATION_CODE: -1`r`n"
$v = Verdict ((Block 'com.example.SomeTest' 'b' -2 $quoted), $failTail -join "`r`n")
Check 'an OK line quoted inside a failure is not the OK of the run' ((-not $v.Ok) -and $v.Count -eq '?') ($v | Out-String)
$v = Verdict ((Block 'com.example.SomeTest' 'b' 0), "INSTRUMENTATION_RESULT: stream=`r`n$quoted`r`n`r`nINSTRUMENTATION_CODE: -1" -join "`r`n")
Check 'an OK line in a message, with no failure in the raw status, is still read only from the final result: here it is there, so it passes (the raw status has no failure to catch)' ($v.Ok) ($v | Out-String)

# 8. what the phone really printed (pdf-phone, 2026-12-22): a crash in the middle of a test, and a class whose set-up failed
$crash = "INSTRUMENTATION_STATUS: class=com.example.CrashTest`r`nINSTRUMENTATION_STATUS: current=1`r`nINSTRUMENTATION_STATUS: id=AndroidJUnitRunner`r`nINSTRUMENTATION_STATUS: numtests=1`r`nINSTRUMENTATION_STATUS: stream=`r`ncom.example.CrashTest:`r`nINSTRUMENTATION_STATUS: test=dies`r`nINSTRUMENTATION_STATUS_CODE: 1`r`nINSTRUMENTATION_RESULT: shortMsg=Process crashed.`r`nINSTRUMENTATION_CODE: 0`r`n"
$o = Get-InstrumentOutcome $crash
$v = Get-RunVerdict $crash $o
Check 'a crash in the middle of a test: the test is named as not finished, and the run fails' ((-not $v.Ok) -and $o.Unfinished.Count -eq 1 -and $o.Unfinished[0] -eq 'com.example.CrashTest#dies' -and $v.Reason -match 'com.example.CrashTest#dies') ($v | Out-String)
Check 'its lines name the test that did not finish' ((Format-InstrumentOutcome $o) -contains '  DID NOT FINISH com.example.CrashTest#dies (it started and never ended)') ((Format-InstrumentOutcome $o) -join '|')
$crashAlone = "INSTRUMENTATION_RESULT: shortMsg=Process crashed.`r`nINSTRUMENTATION_CODE: 0`r`n"
$v = Verdict $crashAlone
Check 'a crash before any test said anything: fails, and says the instrumentation stopped' ((-not $v.Ok) -and $v.Reason -match 'Process crashed') ($v | Out-String)
$setup = "INSTRUMENTATION_STATUS: class=com.example.SetupTest`r`nINSTRUMENTATION_STATUS: current=1`r`nINSTRUMENTATION_STATUS: id=AndroidJUnitRunner`r`nINSTRUMENTATION_STATUS: numtests=1`r`nINSTRUMENTATION_STATUS: stream=`r`ncom.example.SetupTest:`r`nINSTRUMENTATION_STATUS: test=null`r`nINSTRUMENTATION_STATUS_CODE: 1`r`n" +
    "INSTRUMENTATION_STATUS: class=com.example.SetupTest`r`nINSTRUMENTATION_STATUS: current=1`r`nINSTRUMENTATION_STATUS: id=AndroidJUnitRunner`r`nINSTRUMENTATION_STATUS: numtests=1`r`nINSTRUMENTATION_STATUS: stack=java.lang.IllegalStateException: the set-up failed`r`n`tat com.example.SetupTest.setUpClass(SetupTest.kt:2)`r`n`r`nINSTRUMENTATION_STATUS: stream=`r`nError in com.example.SetupTest:`r`njava.lang.IllegalStateException: the set-up failed`r`n`r`nINSTRUMENTATION_STATUS: test=null`r`nINSTRUMENTATION_STATUS_CODE: -2`r`n" +
    "INSTRUMENTATION_RESULT: stream=`r`n`r`nTime: 0.044`r`nThere was 1 failure:`r`n1) com.example.SetupTest`r`njava.lang.IllegalStateException: the set-up failed`r`n`r`nFAILURES!!!`r`nTests run: 0,  Failures: 1`r`n`r`n`r`nINSTRUMENTATION_CODE: -1`r`n"
$o = Get-InstrumentOutcome $setup
$v = Get-RunVerdict $setup $o
Check 'a class whose set-up failed (test=null): counted as a failure of the class, nothing left unfinished, the run fails' ((-not $v.Ok) -and $o.Failed -eq 1 -and $o.Unfinished.Count -eq 0 -and $v.Reason -match '1 test') (($o | Out-String) + ($v | Out-String))

# 9. both run scripts use all of this: the raw status (-r), the report, and the verdict
foreach ($name in 'run-instrumented.ps1', 'run-on-real-device.ps1') {
    $script = Get-Content -Raw (Join-Path $PSScriptRoot "..\android\$name")
    Check "$name asks for the raw status (am instrument -w -r)" ($script -match "'am', 'instrument', '-w', '-r'|'instrument', '-w', '-r'") ''
    Check "$name prints the outcome and takes its pass or fail from Get-RunVerdict" ($script -match 'Format-InstrumentOutcome' -and $script -match 'Get-RunVerdict') ''
}

Write-Host "$failed case(s) did not do what they should"
exit $failed

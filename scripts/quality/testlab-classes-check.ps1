# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Every instrumented test class must have a place in scripts\testlab-classes.txt (the lists that scripts\testlab-run.ps1 sends to real phones in a cloud lab,
# docs/testing/device-cloud.md), so that a new class cannot be left out of every lab run without anybody deciding it.
#
#   scripts\quality\testlab-classes-check.ps1
#
# A "test class" is a file of app\src\androidTest with at least one @Test (the file's name is the class's name). Exit code: the number of problems (0 = fine).

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$suites = @('core', 'viewer', 'annotate', 'screens-1', 'screens-2', 'host')
$problems = 0

$listed = @{}
foreach ($line in Get-Content -LiteralPath (Join-Path $root 'scripts\testlab-classes.txt')) {
    $text = ($line -replace '#.*$', '').Trim()
    if (-not $text) { continue }
    $parts = $text -split '\s+'
    if ($parts.Count -ne 2) { Write-Host "testlab-classes.txt: '$line' must be '<ClassName> <suite>'"; $problems++; continue }
    if ($parts[1] -notin $suites) { Write-Host "testlab-classes.txt: '$($parts[0])' is in the suite '$($parts[1])', which is not one of $($suites -join ', ')"; $problems++ }
    if ($listed.ContainsKey($parts[0])) { Write-Host "testlab-classes.txt: '$($parts[0])' is listed twice"; $problems++ }
    $listed[$parts[0]] = $parts[1]
}

$found = @{}
foreach ($file in Get-ChildItem -Path (Join-Path $root 'app\src\androidTest') -Recurse -Filter '*.kt') {
    if (Select-String -LiteralPath $file.FullName -Pattern '^\s*@Test\b' -Quiet) { $found[$file.BaseName] = $true }
}

foreach ($name in ($found.Keys | Sort-Object)) {
    if (-not $listed.ContainsKey($name)) { Write-Host "the test class '$name' is not in scripts\testlab-classes.txt: put it in a suite (or in 'host' if a host script starts it)"; $problems++ }
}
foreach ($name in ($listed.Keys | Sort-Object)) {
    if (-not $found.ContainsKey($name)) { Write-Host "scripts\testlab-classes.txt lists '$name', which has no test (a class that was removed or renamed?)"; $problems++ }
}

Write-Host "$($found.Count) test classes, $($listed.Count) listed, $problems problem(s)"
exit $problems

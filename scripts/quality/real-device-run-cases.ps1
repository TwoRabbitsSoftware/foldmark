# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Dry test of the real-phone run script (scripts\android\run-on-real-device.ps1): no phone, no adb. What it must do before anything else, and what it must never do to somebody else's phone.
#
#   scripts\quality\real-device-run-cases.ps1
#
# Exit code: the number of cases that did not do what they should (0 = all as they should).

$ErrorActionPreference = 'Stop'
$script = Join-Path $PSScriptRoot '..\android\run-on-real-device.ps1'
$failed = 0
function Check([string]$name, [bool]$ok, [string]$detail) {
    if ($ok) { Write-Host "ok   $name" } else { Write-Host "FAIL $name : $detail"; $script:failed++ }
}
function Invoke-Dry([string[]]$more) {
    $out = & pwsh -NoProfile -File $script -DryRun @more *>&1 | Out-String
    [pscustomobject]@{ Out = $out; Exit = $LASTEXITCODE }
}

# 1. an emulator is refused, at once, even in a dry run
$r = Invoke-Dry @('-Serial', 'emulator-5554')
Check 'an emulator serial is refused (exit 5) and the team script is named' ($r.Exit -eq 5 -and $r.Out -match 'run-instrumented\.ps1') "exit=$($r.Exit) out=$($r.Out)"

# 1b. an emulator is also refused by what the phone says about itself (the reviewer's NIT-1): ro.hardware ranchu or goldfish, or ro.kernel.qemu 1
. (Join-Path $PSScriptRoot '..\android\emulator-slot.ps1')
Check 'ranchu and goldfish are emulators' ((Test-EmulatorProperties 'ranchu' '') -and (Test-EmulatorProperties 'goldfish' '')) ''
Check 'ro.kernel.qemu 1 is an emulator, whatever the hardware says' (Test-EmulatorProperties 'qcom' '1') ''
Check 'real hardware is not (Samsung Exynos, MediaTek, Qualcomm; qemu 0 or empty)' ((-not (Test-EmulatorProperties 'exynos2200' '')) -and (-not (Test-EmulatorProperties 'mt6769' '0')) -and (-not (Test-EmulatorProperties 'qcom' ''))) ''
$r = Invoke-Dry @('-Serial', 'R58M0000000', '-Suite', 'core')
Check 'the plan says that an emulator is refused by its properties, and that -SkipFocusCheck leaves dumpsys window out' ($r.Out -match 'EMULATOR is refused here by ro\.hardware' -and $r.Out -match 'UNTRIED on Samsung' -and $r.Out -match 'SkipFocusCheck') $r.Out

# 1c. the Firebase script takes gcloud.ps1 from FOLDMARK_TOOLS_DIR first (the reviewer's NIT-2)
$tools = Join-Path ([IO.Path]::GetTempPath()) ('foldmark-tools-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $tools | Out-Null
try {
    Set-Content -LiteralPath (Join-Path $tools 'gcloud.ps1') -Value '# a stand-in, never run'
    $old = $env:FOLDMARK_TOOLS_DIR
    $env:FOLDMARK_TOOLS_DIR = $tools
    $dry = & pwsh -NoProfile -File (Join-Path $PSScriptRoot '..\testlab-run.ps1') -DryRun -Suite core -Device 'model=check,version=29' *>&1 | Out-String
    $env:FOLDMARK_TOOLS_DIR = $old
    Check 'testlab-run.ps1 uses $env:FOLDMARK_TOOLS_DIR\gcloud.ps1 when it is there' ($dry -match [regex]::Escape((Join-Path $tools 'gcloud.ps1')) + ' firebase test android run') $dry
} finally {
    Remove-Item -LiteralPath $tools -Recurse -Force -ErrorAction SilentlyContinue
}

# 2. the plan of a dry run: the checks first, the install, the run, and the uninstall at the end ALWAYS
# the counts come from the list itself, so a new test class does not break these cases (a hard-coded number did, 2026-11-30)
$entries = @(Get-Content (Join-Path $PSScriptRoot '..\testlab-classes.txt') | Where-Object { $_ -match '^\w' } | ForEach-Object { $f = ($_ -split '\s+'); [pscustomobject]@{ Name = $f[0]; Suite = $f[1] } })
$coreCount = @($entries | Where-Object { $_.Suite -eq 'core' }).Count
$allCount = @($entries | Where-Object { $_.Suite -ne 'host' }).Count
$r = Invoke-Dry @('-Serial', 'R58M0000000', '-Suite', 'core')
Check 'a dry run exits 0 and calls no adb' ($r.Exit -eq 0 -and $r.Out -match 'DRY RUN: no adb is called') "exit=$($r.Exit)"
Check 'the plan refuses a phone that already has the app (pm list packages)' ($r.Out -match 'pm list packages' -and $r.Out -match 'REFUSES') $r.Out
Check 'the plan ends with the uninstall of the test APK and the app, always' ($r.Out -match 'ALWAYS, at the end: adb -s R58M0000000 uninstall com\.tworabbitssoftware\.foldmark\.test ; adb -s R58M0000000 uninstall com\.tworabbitssoftware\.foldmark') $r.Out
Check "the suite core has $coreCount classes (the list's own count), MemoryBudgetInstrumentedTest among them" ($r.Out -match "\($coreCount\)" -and $r.Out -match 'foldmark\.MemoryBudgetInstrumentedTest') $r.Out
Check 'a suite that does not exist is refused' ((Invoke-Dry @('-Serial', 'R58M0000000', '-Suite', 'nope')).Exit -eq 5) ''
Check 'the suite host (the kill scenarios) is refused' ((Invoke-Dry @('-Serial', 'R58M0000000', '-Suite', 'host')).Exit -eq 5) ''
$r = Invoke-Dry @('-Serial', 'R58M0000000', '-Suite', 'all', '-BigFile', 'C:\somewhere\big.pdf')
Check "all five suites are the $allCount classes of the list that are not host, and a big file is pushed and removed" ($r.Out -match "\($allCount\)" -and $r.Out -match 'push C:\\somewhere\\big\.pdf /data/local/tmp/big-1000p-100mb\.pdf' -and $r.Out -match 'rm /data/local/tmp/big-1000p-100mb\.pdf') $r.Out

# 3. what the script must never do to a real phone (the text of the script, without its comments)
$code = ((Get-Content -LiteralPath $script) | Where-Object { $_.Trim() -notmatch '^#' }) -join "`n"
$forbidden = [ordered]@{
    "adb root"                     = "'root'"
    "settings write"               = 'settings put|settings delete'
    "display size or density change"      = 'wm (size|density)'
    "navigation overlay change"           = 'cmd overlay'
    "fold state change"                   = 'device_state'
    "property write"               = 'setprop'
    "emulator start or stop"      = '-avd|emu kill|emulator\.exe'
    "slot lock"                    = 'emulator\.lock|emulator-2\.lock'
    "clearing of the phone log"       = "'logcat', '-c'"
    "reboot or wipe"             = "'reboot'|'wipe'|pm clear|pm disable"
    "command that Samsung's lab drops the link on (content query, force-stop, a script on the phone)" = "force-stop|'content'|content query|'shell', 'sh'|'sh', '|'su'|'cat', '|'ls', '"
}
foreach ($name in $forbidden.Keys) {
    Check "the script has no $name" ($code -notmatch $forbidden[$name]) "found: $($Matches[0])"
}
Check 'the script uninstalls in a finally block' ($code -match '(?s)finally \{.*uninstall.*uninstall') ''
Check 'the script is addressed to one serial in every adb call (-s <serial>)' ($code -match "@\('-s', \`$Serial\)") ''

Write-Host "$failed case(s) did not do what they should"
exit $failed

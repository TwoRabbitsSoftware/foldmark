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
Check 'the plan says that an emulator is refused by its properties, and that -SkipFocusCheck leaves dumpsys window out' ($r.Out -match 'EMULATOR is refused here by ro\.hardware' -and $r.Out -match 'worked on a Galaxy Z Fold6' -and $r.Out -match 'SkipFocusCheck') $r.Out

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

# 2a. the tested phoneTest pair: its own packages are the ones uninstalled and instrumented, the classes keep their names
$r = Invoke-Dry @('-Serial', 'R58M0000000', '-Tests', 'OpenLockTest', '-AppPackage', 'com.tworabbitssoftware.foldmark.phonetest', '-DebugApk', 'C:\somewhere\app.apk', '-TestApk', 'C:\somewhere\test.apk')
Check 'with -AppPackage the phoneTest packages are uninstalled and instrumented, and the class keeps its name' ($r.Exit -eq 0 -and $r.Out -match 'uninstall com\.tworabbitssoftware\.foldmark\.phonetest\.test ; adb -s R58M0000000 uninstall com\.tworabbitssoftware\.foldmark\.phonetest' -and $r.Out -match ' com\.tworabbitssoftware\.foldmark\.phonetest\.test/androidx' -and $r.Out -match 'com\.tworabbitssoftware\.foldmark\.OpenLockTest') $r.Out
Check '-AppPackage without its APK pair is refused' ((Invoke-Dry @('-Serial', 'R58M0000000', '-Tests', 'OpenLockTest', '-AppPackage', 'com.tworabbitssoftware.foldmark.phonetest')).Exit -eq 5) ''
Check 'another application id is refused' ((Invoke-Dry @('-Serial', 'R58M0000000', '-Tests', 'OpenLockTest', '-AppPackage', 'com.android.chrome', '-DebugApk', 'a.apk', '-TestApk', 'b.apk')).Exit -eq 5) ''

# 2b. the answers of a phone are judged by their text (real-device-answers.ps1): the bug of the first version was that an EMPTY list of packages (the app is not on the phone: the normal case) came back
# as $null, "the phone did not answer the question which packages it has", exit 5. The function below has the shape of the script's Get-InstalledOurs; the script's own line is checked too.
. (Join-Path $PSScriptRoot '..\android\real-device-answers.ps1')
function Get-InstalledLike($answer, [bool]$stillAnswers) { return , (Read-PackageAnswer $answer 'com.tworabbitssoftware.foldmark' { $stillAnswers }.GetNewClosure()) }
function Ans([string]$out, [int]$exit = 0, [bool]$timedOut = $false, [string]$err = '') { [pscustomobject]@{ TimedOut = $timedOut; ExitCode = $exit; Output = ($out + $err); StdOut = $out; StdErr = $err } }
$none = Get-InstalledLike (Ans '' 0) $true
Check 'an empty answer from a phone that answers is an EMPTY LIST, not "no answer" (the exit 5 bug)' ($null -ne $none -and @($none).Count -eq 0) "got: $($none | Out-String)"
$noneExit1 = Get-InstalledLike (Ans '' 1) $true
Check 'an empty answer with exit code 1 (a bridge may say so for "no match") is also an empty list' ($null -ne $noneExit1 -and @($noneExit1).Count -eq 0) ''
Check 'an empty answer from a phone that then does not answer a getprop is NO ANSWER (the link dropped)' ($null -eq (Get-InstalledLike (Ans '' 0) $false)) ''
Check 'a timeout is no answer' ($null -eq (Get-InstalledLike (Ans '' -1 $true) $true)) ''
Check 'an adb error text is no answer, whatever the phone says afterwards' (($null -eq (Get-InstalledLike (Ans '' 1 $false 'error: closed') $true)) -and ($null -eq (Get-InstalledLike (Ans '' 1 $false "error: device 'localhost:1234' not found") $true))) ''
$lst = Get-InstalledLike (Ans "package:com.tworabbitssoftware.foldmark`r`npackage:com.tworabbitssoftware.foldmark.test`r`npackage:com.tworabbitssoftware.foldmark.phonetest`r`n" 1) $false
Check 'a list is judged by its text, whatever the exit code: our two packages, and not the phonetest one of the operator' (@($lst).Count -eq 2 -and ($lst -contains 'com.tworabbitssoftware.foldmark') -and ($lst -contains 'com.tworabbitssoftware.foldmark.test')) "got: $($lst -join ',')"
Check 'a list of other packages only is an empty list of ours' ((Get-InstalledLike (Ans "package:com.android.chrome`r`n" 0) $false).Count -eq 0 -and $null -ne (Get-InstalledLike (Ans "package:com.android.chrome`r`n" 0) $false)) ''
$scriptText = Get-Content -LiteralPath $script -Raw
Check "the script's Get-InstalledOurs returns the judged list with a comma (an empty array must not become `$null) and waits 90 s for a slow link" ($scriptText -match "(?s)function Get-InstalledOurs \{\s*\`$r = A @\('shell', 'pm', 'list', 'packages', \`$pkg\) 90\s*return , \(Read-PackageAnswer") ''

# 2c. the rotation values, and the touch answer
Check 'a rotation value is a number 0 to 3; "null" or an error text is no number (the rotation is then left alone)' (((ConvertTo-RotationSetting "1`r`n") -eq 1) -and ((ConvertTo-RotationSetting '0') -eq 0) -and ($null -eq (ConvertTo-RotationSetting 'null')) -and ($null -eq (ConvertTo-RotationSetting 'Error: ...')) -and ($null -eq (ConvertTo-RotationSetting ''))) ''
Check 'touch: an accepted tap and a touch screen in dumpsys input is "accepted"; an accepted tap and nothing to read is "unclear"' ((Read-TouchAnswer (Ans '' 0) (Ans "  Device 5: sec_touchscreen`n    Classes: TOUCH`n")).Verdict -eq 'accepted' -and (Read-TouchAnswer (Ans '' 0) (Ans "Input Dispatcher State:`n  nothing`n")).Verdict -eq 'unclear' -and (Read-TouchAnswer (Ans '' 0) (Ans '' 0 $true)).Verdict -eq 'unclear') ''
Check 'touch: a tap that fails or times out is "failed"' ((Read-TouchAnswer (Ans 'Error: nope' 1) (Ans '')).Verdict -eq 'failed' -and (Read-TouchAnswer (Ans '' -1 $true) (Ans '')).Verdict -eq 'failed') ''

# 2d. the plan: wake and unlock before each step, the touch check, the rotation read and restored
$r = Invoke-Dry @('-Serial', 'R58M0000000', '-Suite', 'core')
Check 'the plan wakes and unlocks before each step (KEYCODE_WAKEUP and wm dismiss-keyguard), and says the touch check and the rotation' ($r.Out -match 'BEFORE EACH STEP' -and $r.Out -match 'KEYCODE_WAKEUP' -and $r.Out -match 'dismiss-keyguard' -and $r.Out -match 'input tap' -and $r.Out -match 'dumpsys input' -and $r.Out -match 'settings get system accelerometer_rotation' -and $r.Out -match 'put back as they were') $r.Out
Check '-KeepRotation leaves the rotation alone in the plan' ((Invoke-Dry @('-Serial', 'R58M0000000', '-Suite', 'core', '-KeepRotation')).Out -match 'rotation: left alone') ''
$wakes = ([regex]::Matches($scriptText, '(?m)^\s*(?!function)[^#\r\n]*\bInvoke-Wake\b')).Count
Check "the script wakes the phone before the steps (Invoke-Wake is called at least 8 times: the package question, the push, two installs, the touch check, the run, the log, the pull, the uninstall) and sends the two commands" ($wakes -ge 8 -and $scriptText -match "'KEYCODE_WAKEUP'" -and $scriptText -match "'dismiss-keyguard'") "wakes=$wakes"
# NIT-1 (rq-fd8282adb9b0): nothing the rotation restore does can stop the uninstall
Check 'the rotation is put back LAST in the finally block: after the uninstall and the "what is left" question, in a try of its own with a catch' ($scriptText -match "(?s)finally \{.*uninstall.*Get-InstalledOurs.*try \{ Write-Host \(Restore-Rotation \`$rotationBefore .*catch \{.*exit \`$exitCode") ''
Check 'no rotation call comes before the uninstall in the finally block' (($scriptText -split 'finally \{')[1].IndexOf('Set-RotationSetting') -gt ($scriptText -split 'finally \{')[1].IndexOf("A @('uninstall'")) ''
$before = [pscustomobject]@{ Auto = 1; User = 0 }
$threw = $false
$said = ''
try { $said = Restore-Rotation $before { param($n, $v) throw 'the phone did not answer' } { [pscustomobject]@{ Auto = 0; User = 0 } } } catch { $threw = $true }
Check 'Restore-Rotation never throws: a setter that throws gives a sentence that says COULD NOT PUT THE ROTATION BACK and the original values' ((-not $threw) -and $said -match 'COULD NOT PUT THE ROTATION BACK' -and $said -match 'accelerometer_rotation=1 user_rotation=0') "threw=$threw said=$said"
$threw = $false
try { $said = Restore-Rotation $before { param($n, $v) } { throw 'no answer' } } catch { $threw = $true }
Check 'Restore-Rotation never throws when the read-back throws either' ((-not $threw) -and $said -match 'COULD NOT PUT THE ROTATION BACK') "threw=$threw said=$said"
$said = Restore-Rotation $before { param($n, $v) } { [pscustomobject]@{ Auto = 0; User = 0 } }
Check 'Restore-Rotation says COULD NOT CONFIRM when the values read back are not the original ones' ($said -match 'COULD NOT CONFIRM') $said
$said = Restore-Rotation $before { param($n, $v) } { [pscustomobject]@{ Auto = 1; User = 0 } }
Check 'Restore-Rotation says "rotation put back" when the values read back are the original ones' ($said -match '^rotation put back: accelerometer_rotation=1 user_rotation=0') $said
$order = [System.Collections.Generic.List[string]]::new()
$null = Restore-Rotation $before { param($n, $v) $order.Add($n) } { [pscustomobject]@{ Auto = 1; User = 0 } }
Check 'Restore-Rotation puts user_rotation back first, then accelerometer_rotation (so that the screen does not turn on the way)' (($order -join ',') -eq 'user_rotation,accelerometer_rotation') ($order -join ',')

# NIT-2: the touch check presses nothing (Home first; the tap goes to the status bar corner)
$r = Invoke-Dry @('-Serial', 'R58M0000000', '-Suite', 'core')
Check 'the plan presses Home before the tap of the touch check' ($r.Out -match 'KEYCODE_HOME \(Home first' -and $r.Out -match 'input tap 1 1') $r.Out
$homeAt = $scriptText.IndexOf("'KEYCODE_HOME'")
$tapAt = $scriptText.IndexOf("'input', 'tap'")
Check 'the script sends KEYCODE_HOME before the tap, and sends the tap once' ($homeAt -gt 0 -and $tapAt -gt $homeAt -and ([regex]::Matches($scriptText, "'input', 'tap'")).Count -eq 1) "home=$homeAt tap=$tapAt"
Check 'the touch check stays report-only: its verdict is only said, never an exit code' ($scriptText -match 'Write-Host "touch: \$\(\$touch\.Verdict\)' -and $scriptText -notmatch '\$touch\.Verdict -eq' -and $scriptText -notmatch 'exitCode = .*touch') ''

Check 'the rotation is read before it is changed, and "before" is kept BEFORE the first change' ($scriptText -match "(?s)Get-RotationSettings.*\`$rotationBefore = \`$now.*Set-RotationSetting 'accelerometer_rotation' 0") ''

# 3. what the script must never do to a real phone (the text of the script, without its comments)
$code = ((Get-Content -LiteralPath $script) | Where-Object { $_.Trim() -notmatch '^#' }) -join "`n"
$forbidden = [ordered]@{
    "adb root"                     = "'root'"
    "settings write other than the two rotation values"  = "'settings', 'put', '(global|secure)'|settings delete|'delete'"
    "display size or density change"      = 'wm (size|density)'
    "navigation overlay change"           = 'cmd overlay'
    "fold state change"                   = 'device_state'
    "property write"               = 'setprop'
    "emulator start or stop"      = '-avd|emu kill|emulator\.exe'
    "slot lock"                    = 'emulator\.lock|emulator-2\.lock'
    "clearing of the phone log"       = "'logcat', '-c'"
    "reboot or wipe"             = "'reboot'|'wipe'|pm clear|pm disable"
    "root user (`su`)"             = "'su'"
}
foreach ($name in $forbidden.Keys) {
    Check "the script has no $name" ($code -notmatch $forbidden[$name]) "found: $($Matches[0])"
}
# Samsung's lab cuts the link on the bare words sh and svc (and only on those): none of the script's strings may hold one, as a word (`shell` and `install` are not these words); and the plan it prints neither
$strings = @([regex]::Matches($code, "'([^'\r\n]*)'") | ForEach-Object { $_.Groups[1].Value }) + @([regex]::Matches($code, '"([^"\r\n]*)"') | ForEach-Object { $_.Groups[1].Value })
$bare = @($strings | Where-Object { $_ -match '(?<![A-Za-z0-9_.])(sh|svc)(?![A-Za-z0-9_.])' })
Check 'no string of the script holds the bare word sh or svc (Samsung cuts the link on those two words)' ($bare.Count -eq 0) "found: $($bare -join ' | ')"
$planWords = @(($r.Out -split "`r?`n") | Where-Object { $_ -match '(?<![A-Za-z0-9_.])(sh|svc)(?![A-Za-z0-9_.])' })
Check 'the plan the script prints holds neither word either' ($planWords.Count -eq 0) "found: $($planWords -join ' | ')"
$puts = @([regex]::Matches($code, '''settings'', ''put'', ''system'', \$Name'))
$putsAll = @([regex]::Matches($code, "'put'"))
Check "the only settings write of the script is Set-RotationSetting (system, a name given by the caller), called only with the two rotation names" ($puts.Count -eq 1 -and $putsAll.Count -eq 1 -and @([regex]::Matches($code, "Set-RotationSetting '(\w+)'") | Where-Object { $_.Groups[1].Value -notin @('accelerometer_rotation', 'user_rotation') }).Count -eq 0) "puts=$($puts.Count) all=$($putsAll.Count)"
Check 'the script uninstalls in a finally block' ($code -match '(?s)finally \{.*uninstall.*uninstall') ''
Check 'the script is addressed to one serial in every adb call (-s <serial>)' ($code -match "@\('-s', \`$Serial\)") ''

Write-Host "$failed case(s) did not do what they should"
exit $failed

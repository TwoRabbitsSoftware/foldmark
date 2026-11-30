# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Runs our instrumented tests (or a Robo crawl) on REAL phones in Firebase Test Lab. See docs/testing/device-cloud.md.
#
#   scripts\testlab-run.ps1 -Device 'model=<MODEL_ID>,version=<API>','model=<MODEL_ID>,version=<API>' [-Suite core,viewer | all] [-DryRun]
#   scripts\testlab-run.ps1 -Type robo -Device 'model=<MODEL_ID>,version=<API>' [-RoboScript crawl.json] [-DryRun]
#
# What it does: (1) builds the debug app APK and the debug test APK (`gradlew assembleDebug assembleDebugAndroidTest`; -BuildType phoneTest: the shrunk build and its test APK), unless -NoBuild; (2) for each suite, one
# `gcloud firebase test android run` call with the classes of that suite (scripts\testlab-classes.txt) on the devices given. A suite is one call because Test Lab
# stops one execution after 45 minutes on a physical device (the default here is 40).
#
# **No credentials, project id or bucket are in this repository.** The call uses the operator's own `gcloud auth login` and `gcloud config` (project); -Project and
# -ResultsBucket pass them for one run. Nothing is read from or written to keys\. The device list comes from the caller: ask Test Lab what exists with
#   gcloud firebase test android models list
# -DryRun (or --dry-run) prints every gcloud command and does NOT call gcloud, build, or touch the cloud. The first real call is the operator's.
# Exit code: 0 all fine (or a dry run); otherwise the first non-zero exit code of a gcloud call (gcloud: 10 = a test failed, 18 = a device/version pair that does not exist,
# 20 = Test Lab's own failure) or 1 for a problem with the arguments or the build.

[CmdletBinding(PositionalBinding = $false)]
param(
    [ValidateSet('instrumentation', 'robo')][string]$Type = 'instrumentation',
    # core, viewer, annotate, screens-1, screens-2 (or all): the lists are in scripts\testlab-classes.txt
    [string[]]$Suite = @('core'),
    # explicit test classes (short names, e.g. InkInstrumentedTest) instead of a suite
    [string[]]$Class = @(),
    # a device as Test Lab names it: model=<MODEL_ID>,version=<API level>[,locale=en][,orientation=portrait|landscape|default]. A matrix: -Device 'a','b' in PowerShell, or
    # several in one string with a semicolon between them ('model=a,version=1;model=b,version=2'), or -DeviceFile
    [string[]]$Device = @(),
    # a text file with one device per line (blank lines and lines starting with # are ignored)
    [string]$DeviceFile = '',
    # debug (the pair our tests normally use) or phoneTest (the R8-shrunk build that the operator's phone gets, tested with -PfoldmarkTestedBuildType=phoneTest)
    [ValidateSet('debug', 'phoneTest')][string]$BuildType = 'debug',
    [string]$Project = '',
    [string]$ResultsBucket = '',
    [string]$ResultsDir = '',
    # the name Test Lab files the runs under in the console (--results-history-name): foldmark-robo or foldmark-instrumentation by default
    [string]$HistoryName = '',
    [string]$Timeout = '',
    [int]$NumFlakyTestAttempts = 0,
    [switch]$UseOrchestrator,
    [switch]$NoBuild,
    [string]$AppApk = '',
    [string]$TestApk = '',
    # Robo only: a Robo script (JSON) to guide the crawl
    [string]$RoboScript = '',
    # absolute device folders Test Lab copies back (under /sdcard, /storage or /data/local/tmp)
    [string[]]$DirectoriesToPull = @(),
    # any other gcloud flags, passed on as they are (for example '--no-record-video')
    [string[]]$GcloudArgs = @(),
    # the gcloud command: by default the team's wrapper (it keeps the sign-in in tools\gcloud-config, outside the repository); where that file is not there, `gcloud` from the PATH
    [string]$Gcloud = 'C:\Projects\pdfreader\tools\gcloud.ps1',
    [switch]$DryRun,
    [Parameter(ValueFromRemainingArguments = $true)][string[]]$Rest = @()
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$testPackage = 'com.tworabbitssoftware.foldmark'
# the team's wrapper is the default; on a computer that does not have it (and no -Gcloud given) the `gcloud` of the PATH is used
# (the reviewer's NIT-2) `$env:FOLDMARK_TOOLS_DIR\gcloud.ps1` is looked for first: the tools folder of a seat that does not keep it in the default place
if (-not $PSBoundParameters.ContainsKey('Gcloud')) {
    $fromEnv = if ($env:FOLDMARK_TOOLS_DIR) { Join-Path $env:FOLDMARK_TOOLS_DIR 'gcloud.ps1' } else { $null }
    if ($fromEnv -and (Test-Path -LiteralPath $fromEnv)) { $Gcloud = $fromEnv }
    elseif (-not (Test-Path -LiteralPath $Gcloud)) { $Gcloud = 'gcloud' }
}
$allSuites = @('core', 'viewer', 'annotate', 'screens-1', 'screens-2')

function Stop-WithProblem([string]$message) { Write-Host "testlab-run: $message"; exit 1 }

# the gcloud spelling of two switches, `--dry-run` and `--type robo`, is accepted too
for ($i = 0; $i -lt $Rest.Count; $i++) {
    switch ($Rest[$i]) {
        '--dry-run' { $DryRun = [switch]$true }
        '--type' {
            if ($i + 1 -ge $Rest.Count) { Stop-WithProblem '--type needs a value (instrumentation or robo)' }
            $i++
            if ($Rest[$i] -notin @('instrumentation', 'robo')) { Stop-WithProblem "--type must be instrumentation or robo, not '$($Rest[$i])'" }
            $Type = $Rest[$i]
        }
        default { Stop-WithProblem "I do not know the argument '$($Rest[$i])' (use -Device (several: 'a','b' or 'a;b'), -Suite, -Type, -DryRun; other gcloud flags go in -GcloudArgs)" }
    }
}

# ---- the devices
$devices = New-Object System.Collections.Generic.List[string]
foreach ($d in $Device) { foreach ($part in ($d -split ';')) { if ($part.Trim()) { $devices.Add($part.Trim()) } } }
if ($DeviceFile) {
    if (-not (Test-Path -LiteralPath $DeviceFile)) { Stop-WithProblem "the device file '$DeviceFile' does not exist" }
    foreach ($line in Get-Content -LiteralPath $DeviceFile) { $t = ($line -replace '#.*$', '').Trim(); if ($t) { $devices.Add($t) } }
}
$placeholderDevice = $false
# with no device given, the team's default matrix (scripts\testlab-devices.txt: docs/testing/device-cloud.md, section 4) is used
$defaultMatrix = Join-Path $PSScriptRoot 'testlab-devices.txt'
if ($devices.Count -eq 0 -and (Test-Path -LiteralPath $defaultMatrix)) {
    Write-Host "no -Device given: using the default matrix $defaultMatrix"
    foreach ($line in Get-Content -LiteralPath $defaultMatrix) { $t = ($line -replace '#.*$', '').Trim(); if ($t) { $devices.Add($t) } }
}
if ($devices.Count -eq 0) {
    if (-not $DryRun) { Stop-WithProblem "no device: give -Device 'model=<MODEL_ID>,version=<API>' (once for each device) or -DeviceFile; 'gcloud firebase test android models list' shows what exists, and docs/testing/device-cloud.md suggests a first matrix" }
    $devices.Add('model=<MODEL_ID>,version=<API>')
    $placeholderDevice = $true
}
foreach ($d in $devices) {
    if (-not $placeholderDevice -and $d -notmatch '(^|,)model=[^,=]+' ) { Stop-WithProblem "the device '$d' has no model=...: it must look like model=<MODEL_ID>,version=<API>" }
}

# ---- the classes of each suite
function Read-ClassList {
    $file = Join-Path $PSScriptRoot 'testlab-classes.txt'
    $map = [ordered]@{}
    foreach ($line in Get-Content -LiteralPath $file) {
        $text = ($line -replace '#.*$', '').Trim()
        if (-not $text) { continue }
        $parts = $text -split '\s+'
        if ($parts.Count -lt 2) { Stop-WithProblem "testlab-classes.txt: the line '$line' has no suite" }
        if (-not $map.Contains($parts[1])) { $map[$parts[1]] = New-Object System.Collections.Generic.List[string] }
        $map[$parts[1]].Add($parts[0])
    }
    return $map
}

$runs = New-Object System.Collections.Generic.List[object]   # each: Name, Classes
if ($Type -eq 'instrumentation') {
    if ($Class.Count -gt 0) {
        $runs.Add([pscustomobject]@{ Name = 'classes'; Classes = @($Class | ForEach-Object { $_.Trim() } | Where-Object { $_ }) })
    } else {
        $lists = Read-ClassList
        $wanted = New-Object System.Collections.Generic.List[string]
        foreach ($s in $Suite) { foreach ($n in ($s -split ',')) { if ($n.Trim() -eq 'all') { $allSuites | ForEach-Object { $wanted.Add($_) } } elseif ($n.Trim()) { $wanted.Add($n.Trim()) } } }
        foreach ($s in $wanted) {
            if ($s -eq 'host') { Stop-WithProblem "the suite 'host' is the kill scenarios that a host script starts: they do not run in a lab" }
            if (-not $lists.Contains($s)) { Stop-WithProblem "no suite '$s' in testlab-classes.txt (suites: $($allSuites -join ', '), or all)" }
            $runs.Add([pscustomobject]@{ Name = $s; Classes = @($lists[$s]) })
        }
    }
    if ($runs.Count -eq 0) { Stop-WithProblem 'nothing to run: give -Suite or -Class' }
} else {
    $runs.Add([pscustomobject]@{ Name = 'robo'; Classes = @() })
}

# ---- the APKs
# the APKs as the build writes them: found by their folder (the file's name carries the build type) or, before a build, the name that the build will give
$appApkGiven = [bool]$AppApk
$testApkGiven = [bool]$TestApk
function Find-Apk([string]$folder, [string]$expected) {
    $dir = Join-Path $root $folder
    $found = if (Test-Path -LiteralPath $dir) { Get-ChildItem -LiteralPath $dir -Filter '*.apk' | Sort-Object LastWriteTime -Descending | Select-Object -First 1 } else { $null }
    if ($found) { $found.FullName } else { Join-Path $dir $expected }
}
function Resolve-Apks {
    if (-not $appApkGiven) { $script:AppApk = Find-Apk "app\build\outputs\apk\$BuildType" "app-$BuildType.apk" }
    if (-not $testApkGiven) { $script:TestApk = Find-Apk "app\build\outputs\apk\androidTest\$BuildType" "app-$BuildType-androidTest.apk" }
}
Resolve-Apks

if (-not $DryRun -and -not $NoBuild) {
    Write-Host 'building the debug app and the debug test APK'
    Push-Location $root
    try {
        if ($BuildType -eq 'phoneTest') { & (Join-Path $root 'gradlew.bat') --console=plain -PfoldmarkTestedBuildType=phoneTest assemblePhoneTest assemblePhoneTestAndroidTest }
        else { & (Join-Path $root 'gradlew.bat') --console=plain assembleDebug assembleDebugAndroidTest }
        if ($LASTEXITCODE -ne 0) { Stop-WithProblem "gradlew exited with $LASTEXITCODE" }
        Resolve-Apks   # the files were just written: look again
    } finally { Pop-Location }
}
if (-not $DryRun) {
    foreach ($apk in @($AppApk) + $(if ($Type -eq 'instrumentation') { @($TestApk) } else { @() })) {
        if (-not (Test-Path -LiteralPath $apk)) { Stop-WithProblem "the APK '$apk' does not exist (build it, or leave out -NoBuild)" }
    }
}

# ---- the gcloud calls
function Format-Argument([string]$a) { if ($a -match '[\s,"<>|&]') { '"' + ($a -replace '"', '\"') + '"' } else { $a } }

$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$exit = 0
if ($placeholderDevice) { Write-Host 'NOTE: no -Device was given; the command below has a placeholder where the devices go (a real run needs one).' }
foreach ($run in $runs) {
    $g = New-Object System.Collections.Generic.List[string]
    foreach ($a in @('firebase', 'test', 'android', 'run', '--type', $Type, '--app', $AppApk)) { $g.Add($a) }
    if ($Type -eq 'instrumentation') {
        $g.Add('--test'); $g.Add($TestApk)
        $targets = ($run.Classes | ForEach-Object { "class $testPackage.$_" }) -join ','
        $g.Add('--test-targets'); $g.Add($targets)
        if ($UseOrchestrator) { $g.Add('--use-orchestrator') }
        $g.Add('--num-flaky-test-attempts'); $g.Add("$NumFlakyTestAttempts")
        $g.Add('--timeout'); $g.Add($(if ($Timeout) { $Timeout } else { '40m' }))
    } else {
        $g.Add('--timeout'); $g.Add($(if ($Timeout) { $Timeout } else { '5m' }))
        if ($RoboScript) { $g.Add('--robo-script'); $g.Add($RoboScript) }
    }
    foreach ($d in $devices) { $g.Add('--device'); $g.Add($d) }
    if ($Project) { $g.Add('--project'); $g.Add($Project) }
    if ($ResultsBucket) { $g.Add('--results-bucket'); $g.Add($ResultsBucket) }
    # a results folder is unique for each call (Test Lab refuses to reuse one)
    $g.Add('--results-history-name'); $g.Add($(if ($HistoryName) { $HistoryName } elseif ($Type -eq 'robo') { 'foldmark-robo' } else { 'foldmark-instrumentation' }))
    $g.Add('--results-dir'); $g.Add($(if ($ResultsDir) { if ($runs.Count -gt 1) { "$ResultsDir-$($run.Name)" } else { $ResultsDir } } else { "foldmark-$($run.Name)-$stamp" }))
    if ($DirectoriesToPull.Count -gt 0) { $g.Add('--directories-to-pull'); $g.Add(($DirectoriesToPull -join ',')) }
    foreach ($a in $GcloudArgs) { $g.Add($a) }

    $line = "$Gcloud " + (($g | ForEach-Object { Format-Argument $_ }) -join ' ')
    if ($Type -eq 'instrumentation') { Write-Host "suite $($run.Name): $($run.Classes.Count) test classes on $($devices.Count) device(s)" } else { Write-Host "robo crawl on $($devices.Count) device(s)" }
    if ($DryRun) {
        Write-Host "DRY RUN (gcloud is not called, nothing is built or uploaded):"
        Write-Host $line
        continue
    }
    Write-Host $line
    & $Gcloud @g
    $code = $LASTEXITCODE
    Write-Host "suite $($run.Name): gcloud exited with $code"
    if ($code -ne 0 -and $exit -eq 0) { $exit = $code }
}
exit $exit

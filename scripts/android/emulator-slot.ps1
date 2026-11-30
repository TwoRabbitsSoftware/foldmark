# SPDX-License-Identifier: AGPL-3.0-or-later
#
# The team's two emulator SLOTS, shared by the run scripts (dot-source this file: `. (Join-Path $PSScriptRoot 'emulator-slot.ps1')`).
#
#   slot 1   console port 5554   adb serial emulator-5554   lock  pids\emulator.lock     (the slot of the one-emulator days, unchanged)
#   slot 2   console port 5556   adb serial emulator-5556   lock  pids\emulator-2.lock
#
# Two emulators run at once only when they are DIFFERENT AVDs. Every script that calls adb on a slot's emulator sets ANDROID_SERIAL to the slot's serial first
# (Set-DeviceSlot), so no adb call can reach the other slot's emulator, and a missing device is an error and never "the only device that is there".

function Get-EmulatorSlot([int]$Slot) {
    switch ($Slot) {
        1 { return [pscustomobject]@{ Slot = 1; Port = 5554; Serial = 'emulator-5554'; LockName = 'emulator.lock' } }
        2 { return [pscustomobject]@{ Slot = 2; Port = 5556; Serial = 'emulator-5556'; LockName = 'emulator-2.lock' } }
        default { throw "the slot must be 1 or 2, not '$Slot'" }
    }
}

# For the device scripts (opening-screens, process-death, zoom-screens, kill-scenarios). -Slot 1|2 says which emulator; without it the run script's own choice
# (ANDROID_SERIAL, set by run-instrumented.ps1 for its children) is used, and without that, slot 1. An ANDROID_SERIAL that is not one of the two slots is refused
# (a stray value from a shell must not send these scripts to some other device). Returns the slot; the serial is in $env:ANDROID_SERIAL afterwards.
# **The caller puts the old value back** (save `$env:ANDROID_SERIAL` before the call, restore it in a `finally`): a value left set in a shared window would send a later script
# with no -Slot to the other slot's emulator (two-emulators round 2, MIN-1). On a refusal here the variable is not touched.
function Get-DeviceSlotNumber([int]$Slot = 0) {
    if ($Slot -eq 0) {
        $fromEnv = $env:ANDROID_SERIAL
        if ($fromEnv) {
            $Slot = switch ($fromEnv) { 'emulator-5554' { 1 } 'emulator-5556' { 2 } default { 0 } }
            if ($Slot -eq 0) { throw "ANDROID_SERIAL is '$fromEnv', which is not a slot of the team (emulator-5554 or emulator-5556). Pass -Slot 1 or -Slot 2." }
        } else { $Slot = 1 }
    }
    return $Slot
}

function Set-DeviceSlot([int]$Slot = 0, [string]$Adb = '') {
    $Slot = Get-DeviceSlotNumber $Slot
    $info = Get-EmulatorSlot $Slot
    if ($Adb) {
        $stateResult = Invoke-AdbLimited $Adb @('-s', $info.Serial, 'get-state') 10
        $state = if ($stateResult.TimedOut) { 'no answer within 10 s' } else { $stateResult.StdOut.Trim() }
        if ($state -ne 'device') { throw "slot $Slot ($($info.Serial)) has no emulator that is ready (adb says: $state). Nothing was touched." }
    }
    $env:ANDROID_SERIAL = $info.Serial
    return $info
}

# The name of the AVD behind a serial ('' when it cannot be told).
function Get-DeviceAvdName([string]$Adb, [string]$Serial) {
    $name = (Invoke-AdbLimited $Adb @('-s', $Serial, 'shell', 'getprop', 'ro.boot.qemu.avd_name') 10).StdOut.Trim()
    if (-not $name) { $name = ((Invoke-AdbLimited $Adb @('-s', $Serial, 'emu', 'avd', 'name') 10).Output -split "`n" | Select-Object -First 1).Trim() }
    return $name
}

# The AVD a qemu command line starts ('' when it names none): `-avd <name>` or `@<name>`.
function Get-QemuAvdName([string]$CommandLine) {
    if ($CommandLine -match '(?:^|\s)-avd\s+"?([\w.\-]+)') { return $Matches[1] }
    if ($CommandLine -match '(?:^|\s)@([\w.\-]+)') { return $Matches[1] }
    return ''
}


# The four settings the seats share per AVD (seat rule 2), as the phone has them now: Don't keep activities (0), the navigation mode (2 = gesture), the rotation and auto-rotate
# (as saved). The adb calls go to the serial in ANDROID_SERIAL (or pass -Serial).
function Get-DeviceSettings([string]$Adb, [string]$Serial = '', [int]$TimeoutSeconds = 10) {
    $s = if ($Serial) { @('-s', $Serial) } else { @() }
    # each read has its own time limit; a value that could not be read is 'no answer' (a dead phone must not hold the run)
    function Read-One([string[]]$words) { $r = Invoke-AdbLimited $Adb ($s + @('shell', 'settings', 'get') + $words) $TimeoutSeconds; if ($r.TimedOut) { 'no answer' } else { $r.StdOut.Trim() } }
    return [pscustomobject]@{
        Always       = Read-One @('global', 'always_finish_activities')
        NavMode      = Read-One @('secure', 'navigation_mode')
        UserRotation = Read-One @('system', 'user_rotation')
        AutoRotate   = Read-One @('system', 'accelerometer_rotation')
    }
}

# "Physical size / Override size" and "Physical density / Override density" lines: the display must show no Override line (seat rule 2). Returns the Override lines (none: empty).
# Returns the Override lines; when `wm size` or `wm density` gave NO answer (timed out, or said nothing), the single line 'NO ANSWER' instead: a phone that did not answer is not "no override".
function Get-DisplayOverrides([string]$Adb, [string]$Serial = '', [int]$TimeoutSeconds = 10) {
    $s = if ($Serial) { @('-s', $Serial) } else { @() }
    $size = Invoke-AdbLimited $Adb ($s + @('shell', 'wm', 'size')) $TimeoutSeconds
    $density = Invoke-AdbLimited $Adb ($s + @('shell', 'wm', 'density')) $TimeoutSeconds
    if ($size.TimedOut -or $density.TimedOut -or $size.StdOut -notmatch 'Physical size' -or $density.StdOut -notmatch 'Physical density') { return @('NO ANSWER') }
    $text = $size.StdOut + "`n" + $density.StdOut
    return @($text -split "`r?`n" | Where-Object { $_ -match 'Override' } | ForEach-Object { "$_".Trim() })
}

# How long ago a lock file was written, as text ("3 h 12 min"), and whether it is older than the 2 hours after which a lock is stale (seat rule 2).
function Get-LockAge([string]$Path) {
    $age = (Get-Date) - (Get-Item -LiteralPath $Path).LastWriteTime
    return [pscustomobject]@{ Text = ('{0} h {1} min' -f [int][math]::Floor($age.TotalHours), $age.Minutes); Stale = ($age.TotalHours -gt 2) }
}

# One adb call with a TIME LIMIT. A phone whose system crashed (or whose emulator hangs) can leave an adb call waiting for ever (a `logcat -d` once held slot 1 for 65 minutes, 2026-11-19).
# Runs `adb <Arguments>` as a process, waits at most -TimeoutSeconds, and on a timeout kills that adb process (only that one) and says so. Returns an object: TimedOut, ExitCode,
# Output (the text of stdout and stderr). The adb server is not touched. ANDROID_SERIAL (if set) is inherited, as for every adb call of the run.
function Invoke-AdbLimited([string]$Adb, [string[]]$Arguments, [int]$TimeoutSeconds = 20) {
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $Adb
    foreach ($a in $Arguments) { [void]$psi.ArgumentList.Add($a) }
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $p = [System.Diagnostics.Process]::Start($psi)
    $out = $p.StandardOutput.ReadToEndAsync()
    $err = $p.StandardError.ReadToEndAsync()
    if (-not $p.WaitForExit($TimeoutSeconds * 1000)) {
        # Kill() only this client, NOT its process tree: after an adb server restart the shared server (adb -L tcp:5037 fork-server server) is the CHILD of whichever client started it, and stopping it would cut every seat's adb (rq-1257a152b54a, MAJ-1)
        try { $p.Kill() } catch { }
        return [pscustomobject]@{ TimedOut = $true; ExitCode = -1; Output = ''; StdOut = ''; StdErr = '' }
    }
    $p.WaitForExit()
    # Output = both streams together (as `2>&1`); StdOut alone is what a plain `& adb ...` call gives a script (a message on stderr, e.g. 'No such file', must not look like an answer)
    return [pscustomobject]@{ TimedOut = $false; ExitCode = $p.ExitCode; Output = ($out.Result + $err.Result); StdOut = $out.Result; StdErr = $err.Result }
}

# Is the emulator of $Serial still there and answering? (get-state says "device" within a few seconds.) False for a device that died, went offline or hangs.
function Test-DeviceAlive([string]$Adb, [string]$Serial, [int]$TimeoutSeconds = 15) {
    $r = Invoke-AdbLimited $Adb @('-s', $Serial, 'get-state') 8
    if ($r.TimedOut -or $r.StdOut.Trim() -ne 'device') { return $false }
    # the adb server can still say "device" for a phone that hangs: ask the phone itself, with a time limit
    $e = Invoke-AdbLimited $Adb @('-s', $Serial, 'shell', 'echo', 'alive') $TimeoutSeconds
    return (-not $e.TimedOut -and $e.Output -match 'alive')
}

# The phone's OWN system failing (not the app under test): the launcher or SystemUI running out of memory, or SystemUI dying (2026-11-19: three whole Android 10 runs and builder-2's run
# were wrecked this way, and every later rotation and navigation test then failed). A run that failed AND shows one of these is VOID, not FAILED: nobody should blame the change.
# $script:SystemFailureOutOfMemory is the part that is certain on its own (used to stop a run early); $script:SystemFailureAny adds "SystemUI has died" and a crash of those apps.
$script:SystemFailureOutOfMemory = '(?i)(nexuslaunche|launcher3|systemui)\S*:\s.*OutOfMemoryError'
$script:SystemFailureAny = $script:SystemFailureOutOfMemory + '|Process: (com\.android\.systemui|com\.android\.launcher3|com\.google\.android\.apps\.nexuslauncher)\b|Process com\.android\.systemui \(pid \d+\) has died'

# The lines of a logcat FILE that show the phone's system failing (at most $Max), or none.
function Find-SystemFailure([string]$Path, [int]$Max = 5, [switch]$OutOfMemoryOnly) {
    if (-not (Test-Path -LiteralPath $Path)) { return @() }
    $pattern = if ($OutOfMemoryOnly) { $script:SystemFailureOutOfMemory } else { $script:SystemFailureAny }
    return @(Select-String -LiteralPath $Path -Pattern $pattern | Select-Object -First $Max | ForEach-Object { $_.Line.Trim() })
}

# What a file that another process is still writing has gained since $Position (bytes read so far; updated). Never fails the caller.
function Read-NewLogText([string]$Path, [ref]$Position) {
    try {
        $fs = [System.IO.File]::Open($Path, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, [System.IO.FileShare]::ReadWrite)
        try {
            if ($fs.Length -le $Position.Value) { return '' }
            [void]$fs.Seek($Position.Value, [System.IO.SeekOrigin]::Begin)
            $reader = New-Object System.IO.StreamReader($fs)
            $text = $reader.ReadToEnd()
            $Position.Value = $fs.Position
            return $text
        } finally { $fs.Dispose() }
    } catch { return '' }
}

# A device script acts only on a slot whose LOCK is its own seat's (the lock's first word is AGENTTALK_SELF). It reads the lock FIRST, before any adb call: no lock, or another seat's lock,
# is refused with exit code 8 (the caller does `exit 8`), unless the lead passes -Force. (2026-11-19: a test of mine ran for a few seconds on another seat's running emulator.)
# -LockFile is the real lock of the slot; the default is <AGENTTALK_ROOT or C:\Projects\pdfreader>\pids\<emulator.lock | emulator-2.lock>. run-instrumented.ps1 passes its own.
function Test-SlotLockIsMine([int]$Slot = 0, [string]$LockFile = '', [switch]$Force, [string]$Avd = '') {
    $n = Get-DeviceSlotNumber $Slot
    $info = Get-EmulatorSlot $n
    if (-not $LockFile) {
        $team = if ($env:AGENTTALK_ROOT) { $env:AGENTTALK_ROOT } else { 'C:\Projects\pdfreader' }
        $LockFile = Join-Path $team ('pids\' + $info.LockName)
    }
    # the same fallback as run-instrumented.ps1 uses when it writes the lock: AGENTTALK_SELF, else the Windows user name (a run without AGENTTALK_SELF must not refuse its own children)
    $self = if ($env:AGENTTALK_SELF) { $env:AGENTTALK_SELF } else { $env:USERNAME }
    if ($Force) { Write-Host "-Force: the lock of slot $n is not checked ($LockFile)."; return $true }
    if (-not $self) { Write-Host "REFUSED: neither AGENTTALK_SELF nor the user name is set, so this script cannot tell whether slot $n ($($info.Serial)) is yours. Nothing was touched."; return $false }
    if (-not (Test-Path -LiteralPath $LockFile)) {
        Write-Host "REFUSED: slot $n ($($info.Serial)) has no lock ($LockFile). Take the slot first (run-instrumented.ps1 takes it, or write the lock by hand in the team's format). Nothing was touched."
        return $false
    }
    $text = (Get-Content -LiteralPath $LockFile -Raw -ErrorAction SilentlyContinue)
    $owner = if ($text) { ($text.Trim() -split '\s+')[0] } else { '' }
    if ($owner -ne $self) {
        Write-Host "REFUSED: the lock of slot $n ($($info.Serial)) is $(if ($owner) { "$owner's" } else { 'empty' }), not yours ($self): $($text.Trim()). That emulator belongs to someone else. Nothing was touched."
        return $false
    }
    # the lock's AVD must be the one this script was asked for (when it was asked for one, and the lock names one)
    $lockAvd = [regex]::Match($text, '(?:^|\s)avd=(\S+)')
    if ($Avd -and $lockAvd.Success -and $lockAvd.Groups[1].Value -ne $Avd) {
        Write-Host "REFUSED: the lock of slot $n ($($info.Serial)) is for the AVD $($lockAvd.Groups[1].Value), but this script was asked for $Avd ($($text.Trim())). Nothing was touched."
        return $false
    }
    return $true
}

# An adb call for the device scripts with a TIME LIMIT (default 60 s): the output as lines, or, when the phone does not answer, an error that says so and ends the script (a dead or hung emulator
# must not hold a slot: 65 and 60 minutes on one `adb logcat`, 2026-11-19). Use it as `Invoke-AdbBounded $adb @('shell', 'pidof', $pkg)`.
# Like a plain `& adb ...` call it returns the STDOUT lines only; -Merge (the old `2>&1`) returns stderr too (a kill that is refused says so on stderr).
function Invoke-AdbBounded([string]$Adb, [object[]]$ArgList, [int]$TimeoutSeconds = 60, [bool]$Merge = $false) {
    $r = Invoke-AdbLimited $Adb ([string[]]$ArgList) $TimeoutSeconds
    if ($r.TimedOut) { throw "the emulator is gone (crashed?) or does not answer: 'adb $(($ArgList | Select-Object -First 3) -join ' ')' waited more than $TimeoutSeconds s (this run's adb client was stopped); results VOID" }
    $lines = @($(if ($Merge) { $r.Output } else { $r.StdOut }) -split "`r?`n")
    if ($lines.Count -gt 0 -and $lines[-1] -eq '') { $lines = @($lines | Select-Object -SkipLast 1) }   # an empty answer gives no lines at all (the old [0..-1] gave two empty ones)
    return $lines
}

# Is this phone an emulator, by what the phone says about itself? (hardware `ranchu` or `goldfish`, or `ro.kernel.qemu` 1: the same two marks as DeviceKind in the test code). Used by
# scripts\android\run-on-real-device.ps1, which must never run on an emulator by a wrong serial (the reviewer's NIT-1).
function Test-EmulatorProperties([string]$Hardware, [string]$Qemu) {
    return ($Hardware.Trim() -in @('ranchu', 'goldfish')) -or ($Qemu.Trim() -eq '1')
}

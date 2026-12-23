# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Tries to get a font file past the build's font scan (F-87, the review of the WO-14 follow-ups, MIN-1), one case at a time, on the real build:
# each case puts a one-byte font file somewhere, runs `gradlew :app:generateDebugLibraryLicences`, looks at what the build did, and takes the file away again.
#
# The cases run in a throwaway copy of the working tree, build\font-scan-cases\tree (tk-d39c380a48b2): the files git would commit (tracked and new, docs\ left out), copied fresh each run
# and deleted at the end. Its build code is the clone's own, so each case goes through the real build's scan, and a case's file is never in the clone's sources: `build\` is ignored by git,
# so not even `git add -A` during a run, or after a killed one, can pick it up (two such files were committed on 2026-12-22). A run that was killed leaves only the copy, which the next run replaces.
#
#   scripts\quality\font-scan-cases.ps1
#
# A font file with no licence row must FAIL the build wherever it is, whatever its extension's case, and whatever its name resembles; a file with its row must be listed (assets\licenses\fonts.txt).
# Exit code: the number of cases that did not do what they should (0 = all as they should).

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
Set-Location $root

# the throwaway copy: it must be a folder git ignores, or a case's file could be committed
$tree = Join-Path $root 'build\font-scan-cases\tree'
& git -C $root check-ignore -q -- 'build/font-scan-cases/tree/app/src/main/assets/x.ttf'
if ($LASTEXITCODE -ne 0) { throw 'build\ is not ignored by git: the cases would write into files git can commit' }
if (Test-Path -LiteralPath $tree) { Remove-Item -LiteralPath $tree -Recurse -Force }
$utf8 = [Console]::OutputEncoding
try {
    [Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
    $sources = @((& git -C $root ls-files --cached --others --exclude-standard -z) -split "`0" | Where-Object { $_ -and $_ -notlike 'docs/*' })
} finally { [Console]::OutputEncoding = $utf8 }
if ($LASTEXITCODE -ne 0 -or $sources.Count -lt 100) { throw "git did not list the working tree ($($sources.Count) files): the copy cannot be made" }
foreach ($f in $sources) {
    $from = Join-Path $root $f
    if (-not (Test-Path -LiteralPath $from -PathType Leaf)) { continue }  # deleted in the working tree: not in the copy either
    $to = Join-Path $tree $f
    New-Item -ItemType Directory -Force (Split-Path $to -Parent) | Out-Null
    Copy-Item -LiteralPath $from -Destination $to
}
Set-Location $tree
$list = Join-Path $tree 'app\build\generated\assets\generateDebugLibraryLicences\licenses\fonts.txt'

# Every Gradle call of this script turns off the Kotlin plugin's usage statistics (kotlin.internal.collectFUSMetrics=false). At the end of every build that plugin lists and sorts every file
# in the Gradle home's kotlin-profile folder (about 44,000 on the team computer, 2026-12-22) and then fails to sort them: that took 80 to 110 of the 90 to 130 seconds of each call, the build itself
# about 3. The property changes nothing the build or the scan does.
$gradleArgs = @('--offline', '-q', '-Pkotlin.internal.collectFUSMetrics=false', ':app:generateDebugLibraryLicences')

# the bytes of a file that a case writes: [text] cut or padded with zeros to [length] bytes (a case with no Bytes writes one byte, "x")
function Get-Bytes([string]$text, [int]$length) { $b = New-Object byte[] $length; $t = [System.Text.Encoding]::GetEncoding('ISO-8859-1').GetBytes($text); [Array]::Copy($t, $b, [Math]::Min($t.Length, $length)); return ,$b }

# an Embedded OpenType header of [length] bytes with EOTSize [size] and Version [version] (little-endian), and "LP" at byte 34; a PFB of 40 bytes whose first segment is [segment] long and starts with [first] then "!"
function New-Eot([int]$size, [long]$version) { $b = New-Object byte[] 64; for ($k = 0; $k -lt 4; $k++) { $b[$k] = ($size -shr (8 * $k)) -band 255; $b[8 + $k] = ($version -shr (8 * $k)) -band 255 }; $b[34] = 0x4C; $b[35] = 0x50; return ,$b }
function New-Pfb([int]$segment, [byte]$first) { $b = New-Object byte[] 40; $b[0] = 0x80; $b[1] = 1; for ($k = 0; $k -lt 4; $k++) { $b[2 + $k] = ($segment -shr (8 * $k)) -band 255 }; $b[6] = $first; $b[7] = 0x21; return ,$b }

# name, files to create (relative to the repository), what must happen: 'fail' (the build stops, naming a font file) or the ids that fonts.txt must hold ('' for none)
$cases = @(
    @{ Name = 'A  a font file with no row, in a module res/font';              Files = @('ui\design\src\main\res\font\zzz_regular.ttf'); Expect = 'fail' },
    @{ Name = 'B  the real name of a font with a row (inter_medium.ttf)';    Files = @('feature\viewer\src\main\res\font\inter_medium.ttf'); Expect = 'inter' },
    @{ Name = 'C  a capital extension (.TTF)';                                 Files = @('app\src\main\assets\fonts\Zzz-Regular.TTF'); Expect = 'fail' },
    @{ Name = 'D  another source set (src/debug/assets)';                      Files = @('app\src\debug\assets\fonts\zzz.ttf'); Expect = 'fail' },
    @{ Name = 'E  a qualified font folder (res/font-v26)';                     Files = @('feature\viewer\src\main\res\font-v26\zzz.ttf'); Expect = 'fail' },
    @{ Name = 'F  woff2';                                                      Files = @('app\src\main\assets\fonts\zzz.woff2'); Expect = 'fail' },
    @{ Name = 'F2 woff';                                                       Files = @('app\src\main\assets\fonts\zzz.woff'); Expect = 'fail' },
    @{ Name = 'G  a name that only starts like a font with a row (CaveatBrush)'; Files = @('app\src\main\assets\fonts\CaveatBrush-Regular.ttf'); Expect = 'fail' },
    @{ Name = 'H  the real name of a font with a row, capital extension';      Files = @('app\src\main\assets\fonts\Caveat.TTF'); Expect = 'caveat' },
    @{ Name = 'I  a file that is not a font in a font folder';                 Files = @('feature\viewer\src\main\res\font\zzz.txt'); Expect = 'fail' },
    @{ Name = 'J  a font family descriptor (xml) in a font folder';            Files = @('feature\viewer\src\main\res\font\zzz_family.xml'); Expect = '' },
    # the gaps of the licence-fonts review: a raw folder (Font(R.raw.x) reads it), and a font found by its first bytes, whatever its name
    @{ Name = 'K  a font extension in res/raw';                                Files = @('feature\viewer\src\main\res\raw\zzz_regular.ttf'); Expect = 'fail' },
    @{ Name = 'L  a font renamed logo.dat in the assets (OpenType bytes)';     Files = @('app\src\main\assets\data\logo.dat'); Bytes = (Get-Bytes 'OTTO' 12); Expect = 'fail' },
    @{ Name = 'M  a woff2 with no extension in res/raw';                       Files = @('feature\viewer\src\main\res\raw\zzz_noext'); Bytes = (Get-Bytes 'wOF2' 12); Expect = 'fail' },
    @{ Name = 'N  TrueType bytes (00 01 00 00, 10 tables) in blob.bin';        Files = @('app\src\main\assets\data\blob.bin'); Bytes = [byte[]](0, 1, 0, 0, 0, 10, 0, 0, 0, 0, 0, 0); Expect = 'fail' },
    @{ Name = 'O  a Type 1 header in a .txt in res/raw';                       Files = @('feature\viewer\src\main\res\raw\notes.txt'); Bytes = (Get-Bytes '%!PS-AdobeFont-1.0: Zzz' 24); Expect = 'fail' },
    @{ Name = 'P  a collection (ttcf) named .xml in res/raw';                  Files = @('feature\viewer\src\main\res\raw\zzz_coll.xml'); Bytes = (Get-Bytes 'ttcf' 12); Expect = 'fail' },
    @{ Name = 'Q  a sound in res/raw is not a font';                           Files = @('feature\viewer\src\main\res\raw\zzz_sound.ogg'); Bytes = (Get-Bytes 'OggS' 12); Expect = '' },
    @{ Name = 'R  a text in the assets is not a font';                         Files = @('app\src\main\assets\data\zzz_readme.txt'); Bytes = (Get-Bytes 'Cacak Cuprija' 16); Expect = '' },
    @{ Name = 'S  00 01 00 00 followed by 5000 tables is not a font';          Files = @('app\src\main\assets\data\zzz_table.bin'); Bytes = [byte[]](0, 1, 0, 0, 19, 136, 0, 0, 0, 0, 0, 0); Expect = '' },
    @{ Name = 'T  the real name of a font with a row, in res/raw';             Files = @('feature\viewer\src\main\res\raw\inter_medium.ttf'); Expect = 'inter' },
    # the reviewer's MIN-1: the EOT and PFB first-byte tests must need more than two bytes
    @{ Name = 'U  a plain text whose bytes 34-35 are "LP" is not a font';      Files = @('app\src\main\assets\data\zzz_notes.txt'); Bytes = (Get-Bytes ('Cacak Cuprija Djurdjevdan Sabac Za' + 'LP is a plain text line.') 64); Expect = '' },
    @{ Name = 'V  a 9-byte binary starting 80 01 is not a font';               Files = @('feature\viewer\src\main\res\raw\zzz_blob.bin'); Bytes = [byte[]](0x80, 0x01, 0x10, 0x00, 0x00, 0x00, 0x41, 0x42, 0x43); Expect = '' },
    @{ Name = 'W  an EOT-shaped .dat (size, version, LP) is a font';           Files = @('app\src\main\assets\data\zzz_font.dat'); Bytes = (New-Eot 64 0x00020001); Expect = 'fail' },
    @{ Name = 'X  "LP" at 34 with a size that is not the length is not a font'; Files = @('app\src\main\assets\data\zzz_size.dat'); Bytes = (New-Eot 63 0x00020001); Expect = '' },
    @{ Name = 'Y  "LP" at 34 with a version that is none of the three is not a font'; Files = @('app\src\main\assets\data\zzz_version.dat'); Bytes = (New-Eot 64 0x00030000); Expect = '' },
    @{ Name = 'Z  a PFB (80 01, a segment that fits, starting %!) is a font';  Files = @('feature\viewer\src\main\res\raw\zzz_type1.pfb_data'); Bytes = (New-Pfb 20 0x25); Expect = 'fail' },
    @{ Name = 'Z2 80 01 with a segment longer than the file is not a font';    Files = @('feature\viewer\src\main\res\raw\zzz_long.bin'); Bytes = (New-Pfb 2000 0x25); Expect = '' },
    @{ Name = 'Z3 80 01 with a first segment that does not start with %! is not a font'; Files = @('feature\viewer\src\main\res\raw\zzz_other.bin'); Bytes = (New-Pfb 20 0x41); Expect = '' }
)

# what the build lists with nothing added (the fonts whose files are in the app now, such as Inter's): a case that adds a font with a row must make the list this plus that font
& .\gradlew.bat @gradleArgs 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'the build fails with nothing added: fix that first' }
$baseline = if (Test-Path -LiteralPath $list) { @((Get-Content -Raw -LiteralPath $list) -split "\s+" | Where-Object { $_ }) } else { @() }

# nothing may be in the way: a case never overwrites or deletes a file that was already there
foreach ($case in $cases) { foreach ($f in $case.Files) { if (Test-Path -LiteralPath (Join-Path $tree $f)) { throw "$f exists already: the case would overwrite it" } } }

$failures = 0
foreach ($case in $cases) {
    $made = New-Object System.Collections.Generic.List[string]
    $madeDirs = New-Object System.Collections.Generic.List[string]
    try {
        foreach ($f in $case.Files) {
            $path = Join-Path $tree $f
            $dir = Split-Path $path -Parent
            $d = $dir
            while (-not (Test-Path -LiteralPath $d)) { $madeDirs.Add($d); $d = Split-Path $d -Parent }
            New-Item -ItemType Directory -Force $dir | Out-Null
            [System.IO.File]::WriteAllBytes($path, $(if ($case.Bytes) { [byte[]]$case.Bytes } else { [byte[]](0x78) }))
            $made.Add($path)
        }
        if (Test-Path -LiteralPath $list) { Remove-Item -LiteralPath $list }
        $output = & .\gradlew.bat @gradleArgs 2>&1 | Out-String
        $failed = $LASTEXITCODE -ne 0
        $ids = if (Test-Path -LiteralPath $list) { ((Get-Content -Raw -LiteralPath $list) -split "\s+" | Where-Object { $_ }) -join ',' } else { '(no list)' }
        if ($case.Expect -eq 'fail') {
            $namesAFont = $output -match 'font file|not a known font|licence row'
            $ok = $failed -and $namesAFont
            $got = if ($failed) { if ($namesAFont) { 'the build FAILED, naming the font file' } else { 'the build failed for another reason' } } else { "the build PASSED, fonts.txt = '$ids'" }
        } else {
            $wantIds = (@($baseline) + @($case.Expect -split ',' | Where-Object { $_ }) | Sort-Object -Unique) -join ','
            $ok = (-not $failed) -and ($ids -eq $wantIds)
            $got = if ($failed) { 'the build FAILED' } else { "fonts.txt = '$ids'" }
        }
        $want = if ($case.Expect -eq 'fail') { 'the build fails' } else { "fonts.txt = '$wantIds'" }
        if (-not $ok) { $failures++ }
        '{0,-4} {1}: want {2}; got {3}' -f $(if ($ok) { 'ok' } else { 'FAIL' }), $case.Name, $want, $got | Write-Host
    } finally {
        foreach ($p in $made) { Remove-Item -LiteralPath $p -Force -ErrorAction SilentlyContinue }
        foreach ($d in $madeDirs) { if ((Test-Path -LiteralPath $d) -and -not (Get-ChildItem -LiteralPath $d -Force)) { Remove-Item -LiteralPath $d -Force -ErrorAction SilentlyContinue } }
    }
}
# the copy goes (the clone's own build output was never touched)
Set-Location $root
Remove-Item -LiteralPath $tree -Recurse -Force -ErrorAction SilentlyContinue
Write-Host "$failures of $($cases.Count) cases did not do what they should."
exit $failures

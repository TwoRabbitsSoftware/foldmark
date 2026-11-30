# SPDX-License-Identifier: AGPL-3.0-or-later
#
# The PDF file checks (docs/plan/mvp-build-plan.md sections 5 and 6), using the team's two independent tools,
# which share no code with MuPDF: qpdf and Poppler.
#
#   scripts\pdf-checks\check-pdf.ps1 -Files out\a.pdf, out\b.pdf [-Password test-user-pw] [-Before original.pdf] [-OutDir out\checks]
#
# For each file:
#   1. qpdf --check is clean (no error, no warning);
#   2. pdfinfo reads it and reports a page count;
#   3. pdftotext finds text (skipped with -NoTextExpected, for pictures only);
#   4. pdffonts: no font name holds a file path (no app path in the user's file), and every font that is not one of the
#      standard 14 is embedded; the fonts are listed so the reader of the log sees the subsets;
#   5. pdftoppm draws page 1 into a PNG (kept in -OutDir as evidence);
#   6. with -Before <original.pdf>: how many pixels of page 1 differ from the original's render (information, for the
#      "nothing changed outside the mark" check; the pass line is -MaxChangedPixels when given, and -MinChangedPixels when given is the
#      least that must differ: a highlight that Poppler really draws changes pixels);
#   7. with -PrefixOf <original.pdf>: the file starts with every byte of the original, unchanged. An incremental save
#      only appends, and the save's "prefix rule" relies on that. Use it for incremental saves only (a full rewrite fails it).
# Note: Poppler also reads text and fonts that exist only in an annotation's appearance stream, so a found word does not tell page
# content from annotation content; use -Before and the pixel count for that.
# Exit code 0 only when every check on every file passed.

param(
    [Parameter(Mandatory = $true)][string[]]$Files,
    [string]$Password = '',
    [string]$Before = '',
    [string]$PrefixOf = '',
    [string]$OutDir = '',
    [int]$MaxChangedPixels = -1,
    [int]$MinChangedPixels = -1,
    [switch]$NoTextExpected
)

$ErrorActionPreference = 'Stop'

# Where the two tools are looked for, in this order (the plan, section 6):
#   1. on PATH (the team's start script puts them there);
#   2. in the folder named by FOLDMARK_TOOLS_DIR (it holds qpdf\bin and poppler\Library\bin);
#   3. in <this clone>\..\..\tools.
# If a tool is in none of them, the script stops and names the tool.
$cloneRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$toolFolders = @()
if ($env:FOLDMARK_TOOLS_DIR) { $toolFolders += $env:FOLDMARK_TOOLS_DIR }
$toolFolders += (Join-Path $cloneRoot '..\..\tools')

function Find-Tool([string]$exe, [string]$relativeFolder) {
    $onPath = Get-Command $exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($onPath) { return $onPath.Source }
    foreach ($folder in $toolFolders) {
        $candidate = Join-Path $folder (Join-Path $relativeFolder $exe)
        if (Test-Path $candidate) { return (Resolve-Path $candidate).Path }
    }
    $tried = @('PATH') + ($toolFolders | ForEach-Object { Join-Path $_ $relativeFolder })
    throw "The tool $exe was not found. Looked in: $($tried -join '; '). Start the shell with the team's start script, or set FOLDMARK_TOOLS_DIR."
}

$qpdf = Find-Tool 'qpdf.exe' 'qpdf\bin'
$poppler = Split-Path (Find-Tool 'pdfinfo.exe' 'poppler\Library\bin') -Parent
foreach ($name in 'pdftotext.exe', 'pdffonts.exe', 'pdftoppm.exe') {
    if (-not (Test-Path (Join-Path $poppler $name))) { Find-Tool $name 'poppler\Library\bin' | Out-Null }
}

if (-not $OutDir) { $OutDir = Join-Path (Get-Location) 'check-pdf-out' }
New-Item -ItemType Directory -Force $OutDir | Out-Null

$failures = 0
function Report([string]$file, [string]$check, [bool]$ok, [string]$detail) {
    $mark = if ($ok) { 'PASS' } else { 'FAIL' }
    Write-Host ("{0}  {1,-9} {2}  {3}" -f $mark, $check, (Split-Path $file -Leaf), $detail)
    if (-not $ok) { $script:failures++ }
}

function Run([string]$exe, [string[]]$arguments) {
    $out = & $exe @arguments 2>&1 | Out-String
    return [pscustomobject]@{ Code = $LASTEXITCODE; Text = $out }
}

function Render([string]$pdf, [string]$prefix, [string]$format = '-png') {
    $args = @()
    if ($format -ne '-ppm') { $args += $format } # PPM is the default output of pdftoppm
    $args += @('-r', '50', '-f', '1', '-l', '1', '-singlefile')
    if ($Password) { $args += @('-upw', $Password) }
    $r = Run (Join-Path $poppler 'pdftoppm.exe') ($args + @($pdf, $prefix))
    return $r
}

function ReadPpm([string]$path) {
    $bytes = [System.IO.File]::ReadAllBytes($path)
    # P6 <w> <h> 255 <newline> then raw RGB
    $pos = 0; $tokens = @()
    while ($tokens.Count -lt 4) {
        while ($bytes[$pos] -le 32) { $pos++ }
        $start = $pos
        while ($bytes[$pos] -gt 32) { $pos++ }
        $tokens += [System.Text.Encoding]::ASCII.GetString($bytes, $start, $pos - $start)
    }
    $pos++
    return @{ Width = [int]$tokens[1]; Height = [int]$tokens[2]; Offset = $pos; Bytes = $bytes }
}

foreach ($file in $Files) {
    $full = (Resolve-Path $file).Path
    $name = [System.IO.Path]::GetFileNameWithoutExtension($full)
    $pw = @(); if ($Password) { $pw = @("--password=$Password") }

    # 1. qpdf
    $q = Run $qpdf (@('--check') + $pw + @($full))
    # qpdf prints "WARNING: ..." for repairable problems and exits with 3; a real error exits with 2. Both are failures here.
    $clean = ($q.Code -eq 0) -and ($q.Text -cnotmatch 'WARNING|ERROR')
    $why = ''
    if (-not $clean) { $why = ': ' + (($q.Text -split "`n" | Where-Object { $_ -cmatch 'WARNING|ERROR|qpdf:' } | Select-Object -First 2) -join ' | ') }
    Report $full 'qpdf' $clean ("exit $($q.Code)$why")

    # 2. pdfinfo
    $iargs = @(); if ($Password) { $iargs += @('-upw', $Password) }
    $i = Run (Join-Path $poppler 'pdfinfo.exe') ($iargs + @($full))
    $pages = if ($i.Text -match 'Pages:\s+(\d+)') { [int]$Matches[1] } else { 0 }
    Report $full 'pdfinfo' (($i.Code -eq 0) -and ($pages -gt 0)) "pages $pages"

    # 3. pdftotext
    if (-not $NoTextExpected) {
        $targs = @(); if ($Password) { $targs += @('-upw', $Password) }
        $t = Run (Join-Path $poppler 'pdftotext.exe') ($targs + @($full, '-'))
        $letters = ($t.Text -replace '\s', '').Length
        Report $full 'pdftotext' (($t.Code -eq 0) -and ($letters -gt 0)) "$letters characters of text"
    }

    # 4. pdffonts
    $fargs = @(); if ($Password) { $fargs += @('-upw', $Password) }
    $f = Run (Join-Path $poppler 'pdffonts.exe') ($fargs + @($full))
    $rows = ($f.Text -split "`r?`n") | Where-Object { $_.Trim() -ne '' -and $_ -notmatch '^(Syntax|name\s)' -and $_ -notmatch '^-+\s' }
    $bad = @()
    foreach ($row in $rows) {
        $fontName = ($row -split '\s{2,}')[0].Trim()
        $embedded = $row -match '\s(yes|no)\s+(yes|no)\s+(yes|no)\s+\d+\s+\d+\s*$' -and $Matches[1] -eq 'yes'
        if ($fontName -match '[\\/]|data[\\/ ]user') { $bad += "path in font name: $fontName" }
        $standard = $fontName -match '^(Helvetica|Times|Courier|Symbol|ZapfDingbats|Arial)'
        if (-not $embedded -and -not $standard) { $bad += "not embedded: $fontName" }
    }
    Report $full 'pdffonts' ($f.Code -eq 0 -and $bad.Count -eq 0) ("$($rows.Count) font(s)" + $(if ($bad.Count) { ': ' + ($bad -join '; ') } else { '' }))
    $rows | ForEach-Object { Write-Host "           $_" }

    # 5. render
    $prefix = Join-Path $OutDir $name
    $r = Render $full $prefix '-png'
    $png = "$prefix.png"
    Report $full 'render' (($r.Code -eq 0) -and (Test-Path $png) -and ((Get-Item $png).Length -gt 0)) "page 1 -> $png"

    # 7. the first bytes are the original's, unchanged
    if ($PrefixOf) {
        $originalFull = (Resolve-Path $PrefixOf).Path
        $n = (Get-Item $originalFull).Length
        $ok = $false
        $why = ''
        if ((Get-Item $full).Length -lt $n) {
            $why = "shorter than the original ($((Get-Item $full).Length) < $n bytes)"
        } else {
            $a = [System.IO.File]::OpenRead($full)
            $b = [System.IO.File]::OpenRead($originalFull)
            try {
                $bufA = New-Object byte[] 65536
                $bufB = New-Object byte[] 65536
                $done = [long]0
                $ok = $true
                while ($done -lt $n) {
                    $want = [int][Math]::Min(65536, $n - $done)
                    $ra = $a.Read($bufA, 0, $want)
                    $rb = $b.Read($bufB, 0, $want)
                    if ($ra -ne $rb -or $ra -le 0) { $ok = $false; $why = "could not read the same amount at byte $done"; break }
                    for ($i = 0; $i -lt $ra; $i++) {
                        if ($bufA[$i] -ne $bufB[$i]) { $ok = $false; $why = "differs at byte $($done + $i)"; break }
                    }
                    if (-not $ok) { break }
                    $done += $ra
                }
            } finally { $a.Dispose(); $b.Dispose() }
        }
        Report $full 'prefix' $ok $(if ($ok) { "the first $n bytes equal $(Split-Path $originalFull -Leaf)" } else { $why })
    }

    # 6. compare with the original
    if ($Before) {
        $beforeFull = (Resolve-Path $Before).Path
        $prefixB = Join-Path $OutDir ($name + '-before')
        $rb = Render $beforeFull $prefixB '-ppm'
        $ra = Render $full "$prefix-compare" '-ppm'
        if ($rb.Code -eq 0 -and $ra.Code -eq 0 -and (Test-Path "$prefixB.ppm") -and (Test-Path "$prefix-compare.ppm")) {
            $a = ReadPpm "$prefix-compare.ppm"; $b = ReadPpm "$prefixB.ppm"
            if ($a.Width -eq $b.Width -and $a.Height -eq $b.Height) {
                $changed = 0
                for ($p = 0; $p -lt $a.Width * $a.Height; $p++) {
                    $o = $p * 3
                    if ($a.Bytes[$a.Offset + $o] -ne $b.Bytes[$b.Offset + $o] -or $a.Bytes[$a.Offset + $o + 1] -ne $b.Bytes[$b.Offset + $o + 1] -or $a.Bytes[$a.Offset + $o + 2] -ne $b.Bytes[$b.Offset + $o + 2]) { $changed++ }
                }
                $ok = (($MaxChangedPixels -lt 0) -or ($changed -le $MaxChangedPixels)) -and (($MinChangedPixels -lt 0) -or ($changed -ge $MinChangedPixels))
                Report $full 'pixels' $ok "$changed pixel(s) of page 1 differ from $(Split-Path $beforeFull -Leaf) at 50 dpi"
            } else {
                Report $full 'pixels' $false 'the page size changed'
            }
        } else {
            Report $full 'pixels' $false 'could not render the original'
        }
    }
}

Write-Host ''
if ($failures -gt 0) { Write-Host "$failures check(s) failed."; exit 1 }
Write-Host 'All PDF checks passed.'
exit 0

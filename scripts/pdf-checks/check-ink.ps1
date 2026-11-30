# SPDX-License-Identifier: AGPL-3.0-or-later
#
# The ink check (F-41's acceptance line "the Poppler render shows the strokes at the same place"), with Poppler, which shares no code with MuPDF.
#
#   scripts\pdf-checks\check-ink.ps1 -Dir build\android\evidence-pdf-phone [-OutDir build\android\checks] [-Dpi 144]
#
# For every `<name>.ink.txt` in -Dir (written by the ink tests next to the file they saved):
#   pdf=<file>             the saved file;
#   base=<file>            the same document before any ink (a file saved at the start of the test);
#   stroke page=<n> width=<pt> x,y;x,y;...   a stroke that must be in the render, in PDF points from the page's top-left corner (page counts from 0).
# Page 1 of both files is drawn by pdftoppm. Then:
#   1. covered: along every stroke (a sample every half pixel) there is a pixel that differs from the base render, near the line's middle (at least 97 % of the samples);
#   2. stray: the pixels that differ from the base render and are farther than the line's half width plus 3 points from every stroke are at most 2 % of the changed ones
#      (a stroke that was erased, or drawn in the wrong place, would leave or make such pixels).
# Only page 1 is checked; a stroke on another page is listed and skipped. Exit code 0 only when every sidecar passed.

param(
    [Parameter(Mandatory = $true)][string]$Dir,
    [string]$OutDir = '',
    [int]$Dpi = 144
)

$ErrorActionPreference = 'Stop'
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
    throw "The tool $exe was not found. Start the shell with the team's start script, or set FOLDMARK_TOOLS_DIR."
}
$pdftoppm = Find-Tool 'pdftoppm.exe' 'poppler\Library\bin'
if (-not $OutDir) { $OutDir = Join-Path $Dir 'checks' }
New-Item -ItemType Directory -Force $OutDir | Out-Null

Add-Type -TypeDefinition @'
using System;
public static class InkCheck {
    // pts: x0,y0,x1,y1,... of every stroke in pixels, strokes separated by a NaN pair. Returns {samples, covered, changed, stray}.
    public static long[] Run(byte[] img, int iOff, byte[] bas, int bOff, int w, int h, double[] pts, double halfWidthPx, double strayExtraPx) {
        bool[] changed = new bool[w * h];
        long changedCount = 0;
        for (int i = 0; i < w * h; i++) {
            int d = 0;
            for (int c = 0; c < 3; c++) d = Math.Max(d, Math.Abs(img[iOff + i * 3 + c] - bas[bOff + i * 3 + c]));
            if (d > 48) { changed[i] = true; changedCount++; }
        }
        bool[] near = new bool[w * h];
        long samples = 0, covered = 0;
        double coverR = halfWidthPx * 0.6 + 1.5;
        double nearR = halfWidthPx + strayExtraPx;
        double px = double.NaN, py = double.NaN;
        for (int k = 0; k + 1 < pts.Length; k += 2) {
            double x = pts[k], y = pts[k + 1];
            if (double.IsNaN(x)) { px = double.NaN; continue; }
            int steps = 1;
            if (!double.IsNaN(px)) steps = Math.Max(1, (int)Math.Ceiling(Math.Sqrt((x - px) * (x - px) + (y - py) * (y - py)) * 2));
            for (int s = (double.IsNaN(px) ? 0 : 1); s <= steps; s++) {
                double sx = double.IsNaN(px) ? x : px + (x - px) * s / steps;
                double sy = double.IsNaN(px) ? y : py + (y - py) * s / steps;
                samples++;
                bool hit = false;
                int r = (int)Math.Ceiling(nearR);
                for (int dy = -r; dy <= r; dy++) {
                    int yy = (int)Math.Round(sy) + dy;
                    if (yy < 0 || yy >= h) continue;
                    for (int dx = -r; dx <= r; dx++) {
                        int xx = (int)Math.Round(sx) + dx;
                        if (xx < 0 || xx >= w) continue;
                        double dist2 = (double)(dx * dx + dy * dy);
                        if (dist2 <= nearR * nearR) near[yy * w + xx] = true;
                        if (!hit && dist2 <= coverR * coverR && changed[yy * w + xx]) hit = true;
                    }
                }
                if (hit) covered++;
            }
            px = x; py = y;
        }
        long stray = 0;
        for (int i = 0; i < w * h; i++) if (changed[i] && !near[i]) stray++;
        return new long[] { samples, covered, changedCount, stray };
    }
}
'@

# A binary PPM (P6): returns the pixel bytes' offset, width and height.
function Read-Ppm([string]$path) {
    $bytes = [System.IO.File]::ReadAllBytes($path)
    $pos = 0
    $tokens = @()
    while ($tokens.Count -lt 4) {
        while ($bytes[$pos] -le 32) { $pos++ }
        if ($bytes[$pos] -eq 35) { while ($bytes[$pos] -ne 10) { $pos++ }; continue }
        $start = $pos
        while ($bytes[$pos] -gt 32) { $pos++ }
        $tokens += [System.Text.Encoding]::ASCII.GetString($bytes, $start, $pos - $start)
    }
    $pos++ # the one whitespace byte after the maximum value
    if ($tokens[0] -ne 'P6') { throw "$path is not a P6 PPM" }
    return @{ Bytes = $bytes; Offset = $pos; Width = [int]$tokens[1]; Height = [int]$tokens[2] }
}

function Render-Page1([string]$pdf, [string]$prefix) {
    & $pdftoppm -r $Dpi -f 1 -l 1 $pdf $prefix 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "pdftoppm failed on $pdf" }
    $made = Get-ChildItem "$prefix*.ppm" | Select-Object -First 1
    if (-not $made) { throw "pdftoppm made no picture of $pdf" }
    return $made.FullName
}

$sidecars = @(Get-ChildItem $Dir -Recurse -Filter '*.ink.txt' | Where-Object { $_.FullName -notmatch '\\checks\\' })
if ($sidecars.Count -eq 0) { Write-Host "no ink sidecars in $Dir"; exit 1 }
$scale = $Dpi / 72.0
$failed = 0
foreach ($sc in $sidecars) {
    $lines = Get-Content $sc.FullName
    $pdfName = ($lines | Where-Object { $_ -like 'pdf=*' } | Select-Object -First 1).Substring(4)
    $baseLine = $lines | Where-Object { $_ -like 'base=*' } | Select-Object -First 1
    if (-not $baseLine) { Write-Host "FAIL $($sc.Name): no base= line"; $failed++; continue }
    $pdf = Join-Path $sc.DirectoryName $pdfName
    $base = Join-Path $sc.DirectoryName $baseLine.Substring(5)
    $strokes = New-Object System.Collections.Generic.List[object]; $skipped = 0; $widthPt = 0.0
    $inv = [Globalization.CultureInfo]::InvariantCulture
    foreach ($l in ($lines | Where-Object { $_ -like 'stroke *' })) {
        if ($l -notmatch '^stroke page=(\d+) width=([0-9.eE+-]+) (.+)$') { throw "cannot read: $l" }
        if ([int]$Matches[1] -ne 0) { $skipped++; continue }
        $widthPt = [math]::Max($widthPt, [double]::Parse($Matches[2], $inv))
        $stroke = New-Object System.Collections.Generic.List[double[]]
        foreach ($pair in $Matches[3].Split(';')) {
            $p = $pair.Split(',')
            $stroke.Add([double[]]@([double]::Parse($p[0], $inv), [double]::Parse($p[1], $inv)))
        }
        $strokes.Add($stroke)
    }
    $a = Render-Page1 $pdf (Join-Path $OutDir ($sc.BaseName + '-pdf'))
    $b = Render-Page1 $base (Join-Path $OutDir ($sc.BaseName + '-base'))
    $ia = Read-Ppm $a; $ib = Read-Ppm $b
    if ($ia.Width -ne $ib.Width -or $ia.Height -ne $ib.Height) { Write-Host "FAIL $($sc.Name): the two renders differ in size"; $failed++; continue }
    $pts = New-Object System.Collections.Generic.List[double]
    foreach ($s in $strokes) {
        foreach ($p in $s) { $pts.Add($p[0] * $scale); $pts.Add($p[1] * $scale) }
        $pts.Add([double]::NaN); $pts.Add([double]::NaN)
    }
    $half = [math]::Max($widthPt, 1.0) * $scale / 2.0
    $r = [InkCheck]::Run($ia.Bytes, $ia.Offset, $ib.Bytes, $ib.Offset, $ia.Width, $ia.Height, $pts.ToArray(), $half, 3.0 * $scale)
    $samples = $r[0]; $covered = $r[1]; $changed = $r[2]; $stray = $r[3]
    $coveredShare = if ($samples -gt 0) { $covered / $samples } else { 1.0 }
    $strayShare = if ($changed -gt 0) { $stray / $changed } else { 0.0 }
    $ok = ($coveredShare -ge 0.97) -and ($strayShare -le 0.02) -and ($strokes.Count -gt 0 -or $changed -le 50)
    $text = "{0}: strokes {1} (skipped, other page: {2}); samples {3}, covered {4} ({5:P1}); pixels changed {6}, stray {7} ({8:P2})" -f $sc.Name, $strokes.Count, $skipped, $samples, $covered, $coveredShare, $changed, $stray, $strayShare
    if ($ok) { Write-Host "PASS $text" } else { Write-Host "FAIL $text"; $failed++ }
}
Write-Host ''
Write-Host "$($sidecars.Count) ink sidecar(s) checked, $failed failed."
if ($failed -gt 0) { exit 1 }
exit 0

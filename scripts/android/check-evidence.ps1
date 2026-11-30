# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Runs scripts\pdf-checks\check-pdf.ps1 on every PDF the save tests left (the folder the run pulled from the phone, or data\save\build\evidence for the
# unit run). A file `<name>.pdf` with a neighbour `<name>.prefix-of.pdf` is an incremental save: it must start with every byte of that neighbour
# (-PrefixOf). A file without a neighbour is a full rewrite or a copy and is only checked as a PDF.
#
#   scripts\android\check-evidence.ps1 -Dir build\android\evidence-pdf-phone [-OutDir build\android\checks]
#
# Exit code 0 when every file passed.

param(
    [Parameter(Mandatory = $true)][string]$Dir,
    [string]$OutDir = ''
)

$ErrorActionPreference = 'Stop'
$checkPdf = Join-Path $PSScriptRoot '..\pdf-checks\check-pdf.ps1'
if (-not $OutDir) { $OutDir = Join-Path $Dir 'checks' }
$files = @(Get-ChildItem $Dir -Recurse -Filter '*.pdf' | Where-Object { $_.Name -notlike '*.prefix-of.pdf' -and $_.FullName -notmatch '\\checks\\' })
if ($files.Count -eq 0) { Write-Host "no evidence files in $Dir"; exit 1 }
$failed = 0
foreach ($f in $files) {
    $prefix = Join-Path $f.DirectoryName ($f.BaseName + '.prefix-of.pdf')
    if (Test-Path $prefix) {
        & $checkPdf -Files $f.FullName -PrefixOf $prefix -OutDir $OutDir
    } else {
        & $checkPdf -Files $f.FullName -OutDir $OutDir
    }
    if ($LASTEXITCODE -ne 0) { $failed++ }
}
Write-Host ''
Write-Host "$($files.Count) evidence file(s) checked, $failed with a failed check."
if ($failed -gt 0) { exit 1 }
exit 0


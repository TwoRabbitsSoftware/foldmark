# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Builds the commit of the PUBLIC source repository (github.com/TwoRabbitsSoftware/foldmark) from a commit of this repository, and checks it. It never pushes:
# it prints the commit, and whoever publishes pushes it, with the operator's yes.
#
#   scripts\release\export-public.ps1 [-Commit origin/main] [-Parent <public main> | -First] [-Version <text>] [-WordsFile <file>] [-Pages [-PagesParent <public gh-pages> | -PagesFirst]]
#
# What it does:
#   1. the tree of -Commit, read into a TEMPORARY index (git read-tree; the working tree and the real index are not touched), minus the paths of $Excluded below;
#   2. a scan of every file of that tree, text and binary, and of every path, for personal data: it FAILS (exit 3) on any match. The words are:
#        - a local Windows profile path and a webmail address (built below, so this file does not hold them);
#        - every line of -WordsFile, a file OUTSIDE the repository (default <AGENTTALK_ROOT>\public-export-words.txt) that names what must never be published
#          (people's names, the private repository's owner). Kept outside so that the list itself is never published. Without it the script stops (exit 2);
#      **What the scan cannot see** (the reviewer's NIT-2 in rq-63eff07f78c7): it reads the bytes as they are stored, so text inside COMPRESSED data (the members of a
#      zip, such as .docx, .epub or .cbz; PDF flate streams; PNG zTXt and iTXt chunks) and UTF-16 text are not seen. **A new or changed binary file needs a look (its
#      metadata, its embedded text) before an export**: the script lists the binary files that differ from the parent's tree, for that look;
#   3. a commit of that tree by "Two Rabbits Software" (the organization's GitHub no-reply address, author and committer), message "Foldmark <version> source, from <short sha>",
#      whose parent is the public repository's current main (-Parent; by default the ref public/main when it exists) or none (-First, the first commit);
#   4. with -Pages, also a commit of docs/site/ alone (its subtree), for the gh-pages branch: parent -PagesParent (by default public/gh-pages when it exists) or none (-PagesFirst).
#
# **The parent is guarded** (the reviewer's MIN-1 in rq-63eff07f78c7): a parent from the PRIVATE history would make the public commit carry that whole history (personal
# addresses included), and a push would publish it for good. So a parent (-Parent, -PagesParent, or the default refs) is refused (exit 2) when its history has any
# author or committer other than the organization's no-reply address, or when it is reachable from this repository's main or origin/main.
# **Getting public/main and public/gh-pages** (read only): fetch the public repository into refs/remotes/public/*, for example
#   git fetch https://github.com/TwoRabbitsSoftware/foldmark "+refs/heads/*:refs/remotes/public/*"
# (or a remote named "public" with that fetch line). Nothing here pushes.
# Exit codes: 0 the commit(s) printed; 2 a missing input (the words file, a parent) or a refused parent; 3 the scan found personal data, or an excluded path is still there.

param(
    [string]$Commit = 'origin/main',
    [string]$Parent = '',
    [switch]$First,
    [string]$Version = '',
    [string]$WordsFile = '',
    [switch]$Pages,
    [string]$PagesParent = '',
    [switch]$PagesFirst
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
Set-Location $root

# ---- what is never published (kept here, reviewed with the script)
$Excluded = @(
    'docs/spec/research/'   # 44 MB of test evidence whose logs hold the computer's local paths
)
$Identity = @{ Name = 'Two Rabbits Software'; Email = '363261853+TwoRabbitsSoftware@users.noreply.github.com' }

function Invoke-Git([string[]]$GitArgs) {
    $out = & git @GitArgs 2>&1
    if ($LASTEXITCODE -ne 0) { throw "git $($GitArgs -join ' ') failed: $out" }
    return $out
}
function Resolve-Optional([string]$ref) { $sha = & git rev-parse --verify -q "$ref^{commit}" 2>$null; if ($LASTEXITCODE -eq 0) { $sha } else { $null } }

$sha = (Invoke-Git @('rev-parse', '--verify', "$Commit^{commit}")).Trim()
$short = $sha.Substring(0, 8)

# ---- the words of the scan
$team = if ($env:AGENTTALK_ROOT) { $env:AGENTTALK_ROOT } else { 'C:\Projects\pdfreader' }
if (-not $WordsFile) { $WordsFile = Join-Path $team 'public-export-words.txt' }
if (-not (Test-Path $WordsFile)) { Write-Host "No words file at ${WordsFile}: it lists, one per line, the names that must never be published (it is kept outside the repository). Not exporting."; exit 2 }
$repoFull = [IO.Path]::GetFullPath($root).TrimEnd('\') + '\'
if ([IO.Path]::GetFullPath($WordsFile).StartsWith($repoFull, [StringComparison]::OrdinalIgnoreCase)) { Write-Host "The words file must be outside the repository (it would be published): $WordsFile"; exit 2 }
$words = @(Get-Content $WordsFile -Encoding utf8 | ForEach-Object { $_.Trim() } | Where-Object { $_ -and -not $_.StartsWith('#') })
if ($words.Count -eq 0) { Write-Host "The words file $WordsFile names nothing. Not exporting."; exit 2 }
$generic = @(('C:' + '\' + 'Users' + '\'), ('@' + 'gmail' + '.com'))   # built from parts: this file never holds them
$scanWords = @($generic) + @($words)

# ---- 1. the tree, in a temporary index
$index = (Invoke-Git @('rev-parse', '--git-path', 'foldmark-export.index')).Trim()
$savedIndex = $env:GIT_INDEX_FILE
try {
    $env:GIT_INDEX_FILE = $index
    Invoke-Git @('read-tree', $sha) | Out-Null
    foreach ($path in $Excluded) { Invoke-Git @('rm', '-r', '--cached', '-q', '--ignore-unmatch', '--', $path) | Out-Null }
    $tree = (Invoke-Git @('write-tree')).Trim()
} finally {
    if ($savedIndex) { $env:GIT_INDEX_FILE = $savedIndex } else { Remove-Item Env:GIT_INDEX_FILE -ErrorAction SilentlyContinue }
    Remove-Item $index -ErrorAction SilentlyContinue
}
$files = @(Invoke-Git @('ls-tree', '-r', '--name-only', $tree))
Write-Host "source: $sha ($Commit)"
Write-Host "public tree: $tree ($($files.Count) files; excluded: $($Excluded -join ', '))"

# ---- 2. the scan
$problems = @()
foreach ($path in $Excluded) { if ($files | Where-Object { $_.StartsWith($path) }) { $problems += "an excluded path is still in the tree: $path" } }
foreach ($w in $scanWords) {
    foreach ($f in $files) { if ($f.IndexOf($w, [StringComparison]::OrdinalIgnoreCase) -ge 0) { $problems += "a path holds a scanned word: $f" } }
}
$grepArgs = @('grep', '-a', '-i', '-F', '-c') + @($scanWords | ForEach-Object { @('-e', $_) }) + @($tree)
$hits = & git @grepArgs 2>$null
if ($LASTEXITCODE -gt 1) { throw 'git grep failed' }
foreach ($h in @($hits)) {
    if (-not $h) { continue }
    $pathAndCount = $h -replace '^[0-9a-f]{40}:', ''
    $problems += "personal data in $($pathAndCount -replace ':\d+$', '') ($(($pathAndCount -split ':')[-1]) line(s))"
}
if ($problems.Count -gt 0) {
    Write-Host "SCAN FAILED: $($problems.Count) problem(s) (which word matched is not printed, so the words stay out of logs):"
    $problems | ForEach-Object { Write-Host "  $_" }
    exit 3
}
Write-Host "scan: no personal data ($($scanWords.Count) words: $($generic.Count) built in, $($words.Count) from the words file; $($files.Count) files and their paths, text and binary)"

# ---- 3. the commit
if (-not $Version) {
    $gradle = (Invoke-Git @('show', "${sha}:app/build.gradle.kts")) -join "`n"
    $m = [regex]::Match($gradle, 'foldmarkVersionName"\)\.getOrElse\("([^"]+)"\)')
    $Version = if ($m.Success) { $m.Groups[1].Value } else { throw 'no -Version given, and the default versionName was not found in app/build.gradle.kts' }
}
function New-PublicCommit([string]$treeId, [string]$parentRef, [bool]$none, [string]$defaultRef, [string]$message) {
    $parentArgs = @()
    if (-not $none) {
        $p = if ($parentRef) { Resolve-Optional $parentRef } else { Resolve-Optional $defaultRef }
        if (-not $p) { Write-Host "No parent: give the public branch's current commit ($defaultRef is not here; fetch it), or say it is the first commit. Not exporting."; exit 2 }
        # the guard (MIN-1 of rq-63eff07f78c7): only the organization in the parent's whole history, and nothing of the private history
        $people = @(Invoke-Git @('log', '--format=%ae%n%ce', $p) | Where-Object { $_ } | Sort-Object -Unique)
        $others = @($people | Where-Object { $_ -ne $Identity.Email })
        if ($others.Count -gt 0) { Write-Host "REFUSED parent $p : its history has $($others.Count) author or committer address(es) other than the organization's (not printed). It is not the public branch. Not exporting."; exit 2 }
        foreach ($private in 'main', 'origin/main') {
            $priv = Resolve-Optional $private
            if ($priv) {
                & git merge-base --is-ancestor $p $priv 2>$null
                if ($LASTEXITCODE -eq 0) { Write-Host "REFUSED parent $p : it is reachable from the private $private. Not exporting."; exit 2 }
            }
        }
        # what the scan cannot read: the binary files that differ from the parent (NIT-2), for a look before the push
        $binaries = @(Invoke-Git @('diff', '--numstat', "$p^{tree}", $treeId) | Where-Object { $_ -match '^-\t-\t' } | ForEach-Object { ($_ -split "`t", 3)[2] })
        Write-Host "parent $p : organization only, not in the private history"
        if ($binaries.Count -gt 0) { Write-Host "binary files new or changed since the parent ($($binaries.Count)); look at their metadata and embedded text before the push:"; $binaries | ForEach-Object { Write-Host "  $_" } }
        else { Write-Host 'no binary file is new or changed since the parent' }
        $parentArgs = @('-p', $p)
    }
    $saved = @{}
    foreach ($n in 'GIT_AUTHOR_NAME', 'GIT_AUTHOR_EMAIL', 'GIT_COMMITTER_NAME', 'GIT_COMMITTER_EMAIL') { $saved[$n] = [Environment]::GetEnvironmentVariable($n) }
    try {
        $env:GIT_AUTHOR_NAME = $Identity.Name; $env:GIT_COMMITTER_NAME = $Identity.Name
        $env:GIT_AUTHOR_EMAIL = $Identity.Email; $env:GIT_COMMITTER_EMAIL = $Identity.Email
        return (Invoke-Git (@('commit-tree', $treeId) + $parentArgs + @('-m', $message))).Trim()
    } finally {
        foreach ($n in $saved.Keys) { if ($saved[$n]) { Set-Item "env:$n" $saved[$n] } else { Remove-Item "env:$n" -ErrorAction SilentlyContinue } }
    }
}
$commitId = New-PublicCommit $tree $Parent $First.IsPresent 'public/main' "Foldmark $Version source, from $short"
Write-Host "public commit: $commitId  ""Foldmark $Version source, from $short"" (not pushed)"
if ($Pages) {
    $siteTree = (Invoke-Git @('rev-parse', "${tree}:docs/site")).Trim()
    $pagesId = New-PublicCommit $siteTree $PagesParent $PagesFirst.IsPresent 'public/gh-pages' "Foldmark site, from $short"
    Write-Host "pages commit: $pagesId  (docs/site/ alone, tree $siteTree; for gh-pages; not pushed)"
}
Write-Host 'Nothing was pushed. To publish (with the operator''s yes): git push <public remote> <commit>:refs/heads/main (and <pages commit>:refs/heads/gh-pages).'
exit 0

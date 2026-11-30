# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Checks the licence of every library of the app against the library's OWN POM (F-87, OD-20, WO-14).
#
# The build writes app/build/generated/assets/generate<Variant>LibraryLicences/licenses/libraries.txt from the app's real runtime classpath and the
# mapping app/library-licences.txt, and fails when a library has no recorded licence. This script is the second half: it reads each library's POM
# (the Gradle cache holds it) and fails when the POM says another licence than the one recorded, or says none. Run it after a build:
#
#   scripts\quality\check-library-licences.ps1 [-Variant Release]
#
# Exit code 0 only when every library's POM agrees with the recorded licence.

param([string]$Variant = 'Release')

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$list = Join-Path $root "app\build\generated\assets\generate${Variant}LibraryLicences\licenses\libraries.txt"
if (-not (Test-Path $list)) { throw "$list is missing: build the app first (gradlew assemble$Variant)" }
$cache = Join-Path $(if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $HOME '.gradle' }) 'caches\modules-2\files-2.1'

# the names a POM uses for each recorded licence
$names = @{
    'apache-2.0' = @('Apache-2.0', 'The Apache Software License, Version 2.0', 'The Apache License, Version 2.0', 'Apache License, Version 2.0')
    'agpl-3.0'   = @('GNU Affero General Public License', 'GNU Affero General Public License, version 3', 'AGPL-3.0')
}

function Find-Pom([string]$group, [string]$artifact, [string]$version) {
    $dir = Join-Path $cache "$group\$artifact\$version"
    if (-not (Test-Path $dir)) { return $null }
    Get-ChildItem $dir -Recurse -Filter "$artifact-$version.pom" | Select-Object -First 1
}

# The licences a POM names; a POM with none inherits them from its parent POM.
function Get-PomLicences([string]$path, [int]$depth = 0) {
    [xml]$pom = Get-Content -Raw -Encoding UTF8 $path
    $ns = New-Object System.Xml.XmlNamespaceManager($pom.NameTable)
    $ns.AddNamespace('m', 'http://maven.apache.org/POM/4.0.0')
    $found = @($pom.SelectNodes('/m:project/m:licenses/m:license/m:name', $ns) | ForEach-Object { $_.InnerText.Trim() })
    if ($found.Count -eq 0) { $found = @($pom.SelectNodes('/project/licenses/license/name') | ForEach-Object { $_.InnerText.Trim() }) }
    if ($found.Count -gt 0 -or $depth -ge 4) { return $found }
    $parent = $pom.SelectSingleNode('/m:project/m:parent', $ns)
    if ($null -eq $parent) { $parent = $pom.SelectSingleNode('/project/parent') }
    if ($null -eq $parent) { return @() }
    $parentPom = Find-Pom $parent.groupId $parent.artifactId $parent.version
    if ($null -eq $parentPom) { return @() }
    return Get-PomLicences $parentPom.FullName ($depth + 1)
}

$problems = New-Object System.Collections.Generic.List[string]
$checked = 0
foreach ($line in Get-Content -Encoding UTF8 $list) {
    if ([string]::IsNullOrWhiteSpace($line)) { continue }
    $parts = $line -split "`t"
    $group, $artifact = $parts[0] -split ':'
    $version = $parts[1]
    $recorded = $parts[2]
    $pom = Find-Pom $group $artifact $version
    if ($null -eq $pom) { $problems.Add("$($parts[0]):${version} has no POM in the Gradle cache"); continue }
    $said = Get-PomLicences $pom.FullName
    if ($said.Count -eq 0) { $problems.Add("$($parts[0]):${version}: its POM names no licence"); continue }
    if (-not ($said | Where-Object { $names[$recorded] -contains $_ })) { $problems.Add("$($parts[0]):${version}: recorded $recorded, its POM says: $($said -join '; ')") }
    $checked++
}
if ($problems.Count -gt 0) {
    $problems | ForEach-Object { Write-Host "FAIL $_" }
    exit 1
}
Write-Host "All $checked libraries of the $Variant build: each POM names the licence recorded for it."
exit 0

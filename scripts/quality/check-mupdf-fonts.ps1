# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Checks that the fonts built into the MuPDF library of the app are the ones the licence screen lists (F-87: "each font the app contains, with its licence").
#
# The Android package com.artifex.mupdf:fitz is built with -DTOFU_NOTO -DTOFU_CJK -DTOFU_SIL (platform/java/Android.mk), which leaves out every Noto, CJK and SIL font and keeps the 14 URW fonts of the standard
# PDF set. This script does not trust that: it opens the package in the Gradle cache (the version of gradle/libs.versions.toml), reads each of its four libraries (jni/<abi>/libmupdf_java.so) and finds every CFF
# font in it by its PostScript name (the fonts are stored as CFF; a font's name is in its Name INDEX), and compares the names with app/src/main/assets/licenses/mupdf-fonts.txt. A new MuPDF version that
# compiles in other fonts (or fewer) fails here, so the licence screen cannot say something else than the library holds.
#
# Fonts are also looked for as sfnt (TrueType and OpenType files: the Noto and CJK fonts that the Android package leaves out are stored that way): a table directory with a plausible header and tables inside the
# bytes counts as a font, and is named by its 'name' table, so a library that carries one fails here as "extra". `-SelfTest` runs the finders on made-up bytes only (no library needed).
#
#   scripts\quality\check-mupdf-fonts.ps1
#   scripts\quality\check-mupdf-fonts.ps1 -SelfTest
#
# Exit code 0 only when all four libraries hold exactly the listed fonts.

param([switch]$SelfTest)

$ErrorActionPreference = 'Stop'
Add-Type -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.Text;
public static class CffNames
{
    // every CFF font in the bytes: header major 1, minor 0, header size 4, offset size 1 to 4, then a Name INDEX with one name
    public static List<string> Find(byte[] d)
    {
        var names = new List<string>();
        for (int i = 0; i < d.Length - 16; i++)
        {
            if (d[i] != 1 || d[i + 1] != 0 || d[i + 2] != 4 || d[i + 3] < 1 || d[i + 3] > 4 || d[i + 4] != 0 || d[i + 5] != 1 || d[i + 6] < 1 || d[i + 6] > 2) continue;
            int offSize = d[i + 6];
            Func<int, int> offset = k => { int v = 0; for (int j = 0; j < offSize; j++) v = (v << 8) | d[i + 7 + k * offSize + j]; return v; };
            int first = offset(0), second = offset(1), b = i + 7 + 2 * offSize - 1;
            if (first != 1 || second < 2 || second > 80 || b + second >= d.Length) continue;
            string name = Encoding.GetEncoding("ISO-8859-1").GetString(d, b + first, second - first);
            bool plain = name.Length > 0;
            foreach (char c in name) if (!(char.IsLetterOrDigit(c) || c == '-')) plain = false;
            if (plain) names.Add(name);
        }
        return names;
    }
}

public static class SfntNames
{
    static int U16(byte[] d, int i) { return (d[i] << 8) | d[i + 1]; }
    static long U32(byte[] d, int i) { return ((long)d[i] << 24) | ((long)d[i + 1] << 16) | ((long)d[i + 2] << 8) | d[i + 3]; }

    // every sfnt font in the bytes: "OTTO", "true" or 00 01 00 00, a table count of 1 to 64 with the search fields that count implies, and a table directory whose tags are letters and whose tables lie inside the bytes;
    // named by the PostScript name (name id 6) of its 'name' table, or "(unnamed)". A collection ("ttcf") with a plausible header counts as one font too.
    public static List<string> Find(byte[] d)
    {
        var names = new List<string>();
        for (int i = 0; i + 12 <= d.Length; i++)
        {
            bool collection = d[i] == 't' && d[i + 1] == 't' && d[i + 2] == 'c' && d[i + 3] == 'f';
            bool otto = d[i] == 'O' && d[i + 1] == 'T' && d[i + 2] == 'T' && d[i + 3] == 'O';
            bool tru = d[i] == 't' && d[i + 1] == 'r' && d[i + 2] == 'u' && d[i + 3] == 'e';
            bool ttf = d[i] == 0 && d[i + 1] == 1 && d[i + 2] == 0 && d[i + 3] == 0;
            if (collection)
            {
                long version = U32(d, i + 4), count = U32(d, i + 8);
                if ((version == 0x00010000 || version == 0x00020000) && count >= 1 && count <= 64) names.Add("(a collection of " + count + " fonts)");
                continue;
            }
            if (!(otto || tru || ttf)) continue;
            int n = U16(d, i + 4);
            if (n < 1 || n > 64) continue;
            int pow = 1, log = 0;
            while (pow * 2 <= n) { pow *= 2; log++; }
            if (U16(d, i + 6) != pow * 16 || U16(d, i + 8) != log || U16(d, i + 10) != n * 16 - pow * 16) continue;
            if (i + 12 + n * 16 > d.Length) continue;
            bool ok = true; long nameOffset = -1, nameLength = 0;
            for (int t = 0; t < n && ok; t++)
            {
                int r = i + 12 + t * 16;
                for (int k = 0; k < 4; k++) { byte c = d[r + k]; if (c < 0x20 || c > 0x7E) ok = false; }
                long off = U32(d, r + 8), len = U32(d, r + 12);
                if (i + off + len > d.Length) ok = false;
                if (ok && d[r] == 'n' && d[r + 1] == 'a' && d[r + 2] == 'm' && d[r + 3] == 'e') { nameOffset = off; nameLength = len; }
            }
            if (!ok) continue;
            names.Add("sfnt:" + NameOf(d, i, nameOffset, nameLength));
        }
        return names;
    }

    static string NameOf(byte[] d, int font, long offset, long length)
    {
        try
        {
            if (offset < 0 || length < 6) return "(unnamed)";
            int t = (int)(font + offset);
            int count = U16(d, t + 2), strings = t + U16(d, t + 4);
            for (int k = 0; k < count && k < 400; k++)
            {
                int r = t + 6 + k * 12;
                if (U16(d, r + 6) != 6) continue;
                int platform = U16(d, r), len = U16(d, r + 8), at = strings + U16(d, r + 10);
                if (at < 0 || at + len > d.Length) continue;
                var text = platform == 1 ? Encoding.GetEncoding("ISO-8859-1").GetString(d, at, len) : Encoding.BigEndianUnicode.GetString(d, at, len);
                return text.Length > 0 ? text : "(unnamed)";
            }
        }
        catch (Exception) { }
        return "(unnamed)";
    }
}
'@

if ($SelfTest) {
    # made-up bytes: an sfnt font (3 tables, the 'name' table holding the PostScript name in UTF-16) in the middle of other bytes, a TrueType-tagged one, a CFF font as MuPDF stores them, and bytes that only look a little like a font
    function Add16($list, [int]$v) { $list.Add([byte](($v -shr 8) -band 255)); $list.Add([byte]($v -band 255)) }
    function Add32($list, [long]$v) { Add16 $list ([int](($v -shr 16) -band 65535)); Add16 $list ([int]($v -band 65535)) }
    function MakeSfnt([byte[]]$tag, [string]$psName) {
        $text = [System.Text.Encoding]::BigEndianUnicode.GetBytes($psName)
        $name = New-Object 'System.Collections.Generic.List[byte]'
        Add16 $name 0; Add16 $name 1; Add16 $name 18                      # format 0, one record, the strings start at byte 18
        Add16 $name 3; Add16 $name 1; Add16 $name 0x409; Add16 $name 6    # Windows, Unicode BMP, English, name id 6 (the PostScript name)
        Add16 $name $text.Length; Add16 $name 0
        $name.AddRange($text)
        $out = New-Object 'System.Collections.Generic.List[byte]'
        $out.AddRange($tag); Add16 $out 3; Add16 $out 32; Add16 $out 1; Add16 $out 16   # 3 tables: searchRange 32, entrySelector 1, rangeShift 16
        $offset = 12 + 3 * 16
        foreach ($t in @(@('cmap', 4), @('head', 4), @('name', $name.Count))) {
            $out.AddRange([System.Text.Encoding]::ASCII.GetBytes($t[0])); Add32 $out 0; Add32 $out $offset; Add32 $out $t[1]; $offset += $t[1]
        }
        $out.AddRange([byte[]](1, 2, 3, 4, 5, 6, 7, 8)); $out.AddRange($name)
        return , $out.ToArray()
    }
    function Join-Bytes { $all = New-Object 'System.Collections.Generic.List[byte]'; foreach ($part in $args) { $all.AddRange([byte[]]$part) }; return , $all.ToArray() }
    $pad = [byte[]](@(9) * 40)
    $cases = @(
        @{ Name = 'an OpenType font in the middle of other bytes'; Bytes = (Join-Bytes $pad (MakeSfnt ([System.Text.Encoding]::ASCII.GetBytes('OTTO')) 'ZzzSans-Regular') $pad); Want = 'sfnt:ZzzSans-Regular'; Cff = '' },
        @{ Name = 'a TrueType font (00 01 00 00)'; Bytes = (Join-Bytes $pad (MakeSfnt ([byte[]](0, 1, 0, 0)) 'ZzzSerif') $pad); Want = 'sfnt:ZzzSerif'; Cff = '' },
        @{ Name = 'a CFF font, as MuPDF stores them (the CFF finder finds it, the sfnt finder does not)'; Bytes = (Join-Bytes $pad ([byte[]](1, 0, 4, 1, 0, 1, 1, 1, 8)) ([System.Text.Encoding]::ASCII.GetBytes('ZzzMono')) $pad); Want = ''; Cff = 'ZzzMono' },
        @{ Name = 'OTTO followed by a header that does not add up'; Bytes = (Join-Bytes ([System.Text.Encoding]::ASCII.GetBytes('OTTO')) ([byte[]](0, 3, 0, 32, 0, 1, 0, 99)) ([byte[]](@(65) * 80))); Want = ''; Cff = '' },
        @{ Name = '00 01 00 00 with 5000 tables'; Bytes = (Join-Bytes ([byte[]](0, 1, 0, 0, 19, 136, 0, 0, 0, 0, 0, 0)) $pad); Want = ''; Cff = '' },
        @{ Name = 'a collection header (ttcf, version 1, 2 fonts)'; Bytes = (Join-Bytes $pad ([System.Text.Encoding]::ASCII.GetBytes('ttcf')) ([byte[]](0, 1, 0, 0, 0, 0, 0, 2)) $pad); Want = '(a collection of 2 fonts)'; Cff = '' }
    )
    $bad = 0
    foreach ($c in $cases) {
        $sfnt = (@([SfntNames]::Find($c.Bytes)) -join ',')
        $cff = (@([CffNames]::Find($c.Bytes)) -join ',')
        $ok = ($sfnt -eq $c.Want) -and ($cff -eq $c.Cff)
        if (-not $ok) { $bad++ }
        '{0,-4} {1}: sfnt [{2}] (want [{3}]), cff [{4}] (want [{5}])' -f $(if ($ok) { 'ok' } else { 'FAIL' }), $c.Name, $sfnt, $c.Want, $cff, $c.Cff | Write-Host
    }
    Write-Host "$bad of $($cases.Count) cases of the font finders did not do what they should."
    exit $bad
}

$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$version = [regex]::Match((Get-Content -Raw (Join-Path $root 'gradle\libs.versions.toml')), '(?m)^mupdf\s*=\s*"([^"]+)"').Groups[1].Value
if (-not $version) { throw 'no mupdf version in gradle/libs.versions.toml' }
$cache = Join-Path $(if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $HOME '.gradle' }) 'caches\modules-2\files-2.1\com.artifex.mupdf\fitz'
$aar = Get-ChildItem (Join-Path $cache $version) -Recurse -Filter "fitz-$version.aar" -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $aar) { throw "fitz-$version.aar is not in the Gradle cache ($cache): build the app first" }

$expected = @(Get-Content -Encoding UTF8 (Join-Path $root 'app\src\main\assets\licenses\mupdf-fonts.txt') |
    ForEach-Object { $_.Trim() } | Where-Object { $_ -and -not $_.StartsWith('#') } | ForEach-Object { ($_ -split '=', 2)[1].Trim() } | Sort-Object)

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($aar.FullName)
$problems = New-Object System.Collections.Generic.List[string]
try {
    $libraries = @($zip.Entries | Where-Object { $_.FullName -match '^jni/[^/]+/libmupdf_java\.so$' })
    if ($libraries.Count -eq 0) { throw "no jni/*/libmupdf_java.so in $($aar.Name)" }
    foreach ($entry in $libraries) {
        $stream = $entry.Open(); $memory = New-Object System.IO.MemoryStream
        try { $stream.CopyTo($memory) } finally { $stream.Dispose() }
        $bytes = $memory.ToArray()
        $found = @(@([CffNames]::Find($bytes)) + @([SfntNames]::Find($bytes)) | Sort-Object)
        $abi = $entry.FullName.Split('/')[1]
        $missing = @($expected | Where-Object { $found -notcontains $_ }); $extra = @($found | Where-Object { $expected -notcontains $_ })
        if ($missing.Count -or $extra.Count -or $found.Count -ne $expected.Count) { $problems.Add("$abi holds $($found.Count) fonts, the list has $($expected.Count): missing [$($missing -join ', ')], extra [$($extra -join ', ')]") }
        else { Write-Host "$abi : the $($found.Count) built-in fonts are the listed ones" }
    }
} finally { $zip.Dispose() }
if ($problems.Count -gt 0) { $problems | ForEach-Object { Write-Host "FAIL $_" }; exit 1 }
Write-Host "MuPDF $version : every library holds exactly the fonts of app/src/main/assets/licenses/mupdf-fonts.txt."
exit 0

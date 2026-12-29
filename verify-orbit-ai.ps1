# Orbit Offline AI - build verification.
#
# Reads only; changes nothing. Writes a report to
# _to_delete\orbit-ai-verify.txt so it can be read back without retyping.
#
#   cd $PSScriptRoot
#   powershell -ExecutionPolicy Bypass -File verify-orbit-ai.ps1
#
# Section 5 is the Phase 1 arm64 gate: it opens every native library in the
# newest APK and checks, from the bytes, that nothing still needs libomp.so and
# that the debug sections really are gone. Both of those have been wrong before
# while every surface-level check said they were fine.

$ErrorActionPreference = 'Continue'
$Root = $PSScriptRoot
$Out  = Join-Path $Root "_to_delete\orbit-ai-verify.txt"
$script:armGate = $false

$lines = New-Object System.Collections.Generic.List[string]
function Say($t) { Write-Host $t; $lines.Add($t) }

Say "Orbit AI build verification - $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')"
Say ("=" * 70)

# ------------------------------------------------------- 1. CMake configure
Say ""
Say "1. What the native build is configured to do (per ABI)"
$cxx = Join-Path $Root "llama\.cxx"
if (Test-Path $cxx) {
    $caches = Get-ChildItem $cxx -Recurse -Filter CMakeCache.txt -ErrorAction SilentlyContinue
    if (-not $caches) { Say "   no CMakeCache yet - the native build has not been configured" }
    foreach ($c in $caches) {
        $abi = $c.Directory.Name
        $txt = Get-Content $c.FullName -Raw
        $omp   = if ($txt -match 'GGML_OPENMP_ENABLED:INTERNAL=(\w+)')  { $Matches[1] } else { '?' }
        $strip = if ($txt -match 'ORBIT_STRIP_NATIVE_DEBUG:BOOL=(\w+)') { $Matches[1] } else { '?' }
        $type  = if ($txt -match 'CMAKE_BUILD_TYPE:STRING=(\w+)')       { $Matches[1] } else { '?' }
        Say ("   {0,-12} build={1,-8} OpenMP={2,-4} strip-debug={3}" -f $abi, $type, $omp, $strip)

        $ninja = Join-Path $c.Directory.FullName "build.ninja"
        if (Test-Path $ninja) {
            $n = Get-Content $ninja -Raw
            $ompLinks = ([regex]::Matches($n, 'libomp\.so')).Count
            $sos = [regex]::Matches($n, 'lib[a-z0-9_.\-]+\.so') |
                   ForEach-Object { $_.Value } | Sort-Object -Unique
            Say ("   {0,-12} will build {1} libraries; libomp.so link references: {2}" -f `
                 "", $sos.Count, $ompLinks)
            if ($ompLinks -gt 0) {
                Say ("   {0,-12} *** still links the NDK's shared libomp.so ***" -f "")
            }
        }
    }
} else { Say "   no llama\.cxx - the native build has not been configured" }

# -------------------------------------------------------------- 2. built .so
Say ""
Say "2. Native libraries actually built"
if (Test-Path $cxx) {
    $g = Get-ChildItem $cxx -Recurse -Filter *.so -ErrorAction SilentlyContinue |
         Where-Object { $_.Directory.Name -eq 'bin' } |
         Group-Object { $_.Directory.Parent.Name }
    if ($g) {
        foreach ($x in $g) {
            $mb = [math]::Round((($x.Group | Measure-Object Length -Sum).Sum)/1MB, 1)
            Say ("   {0,-12} {1,3} files  {2,8} MB" -f $x.Name, $x.Count, $mb)
        }
    } else { Say "   none built yet" }
}

# ------------------------------------------------------------------ 3. APKs
# Android Studio's Run installs from intermediates\apk, NOT outputs\apk.
# outputs\apk is only written by Build > Build APK(s) and is often stale.
Say ""
Say "3. APKs on disk (newest first)"
$apks = Get-ChildItem (Join-Path $Root "app\build") -Recurse -Filter *.apk -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending
if (-not $apks) { Say "   none" }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$bestArm = $false
foreach ($a in $apks) {
    $rel = $a.FullName.Replace($Root + "\", "")
    Say ("   {0}  {1,7:N1} MB  {2}" -f $a.LastWriteTime.ToString('yyyy-MM-dd HH:mm'), ($a.Length/1MB), $rel)
    $z = [IO.Compression.ZipFile]::OpenRead($a.FullName)
    try {
        $libs = $z.Entries | Where-Object { $_.FullName -like 'lib/*' }
        if ($libs) {
            foreach ($x in ($libs | Group-Object { ($_.FullName -split '/')[1] })) {
                $mb = [math]::Round((($x.Group | Measure-Object Length -Sum).Sum)/1MB, 1)
                $has = [bool]($x.Group | Where-Object { $_.Name -eq 'liborbit-llama.so' })
                $mark = if ($has) { "orbit-llama YES" } else { "orbit-llama no " }
                Say ("        {0,-12} {1,3} files {2,8} MB  {3}" -f $x.Name, $x.Count, $mb, $mark)
                if ($has -and $x.Name -eq 'arm64-v8a') { $bestArm = $true }
            }
        } else { Say "        no native libraries" }
    } finally { $z.Dispose() }
}

# ------------------------------------------------- 4. install footprint note
Say ""
Say "4. Install footprint"
Say "   extractNativeLibs=true means install needs the APK size PLUS the"
Say "   native libraries extracted to disk. Budget roughly:"
if ($apks) {
    $n = $apks[0]
    $z = [IO.Compression.ZipFile]::OpenRead($n.FullName)
    try {
        $unc = ($z.Entries | Where-Object { $_.FullName -like 'lib/*' } | Measure-Object Length -Sum).Sum
        Say ("     APK {0:N0} MB + extracted {1:N0} MB = about {2:N0} MB free needed" -f `
             ($n.Length/1MB), ($unc/1MB), (($n.Length + $unc)/1MB))
    } finally { $z.Dispose() }
}

# ------------------------------------------- 5. the arm64 gate, from the bytes
#
# Two things that have been wrong before while everything else looked right:
#
#   libomp.so   ggml's CPU backends linked the NDK's *shared* OpenMP runtime by
#               absolute path. AGP never packages that file, so the build
#               succeeds and the app dies on dlopen. A CMake guard reported it
#               had prevented this and had not.
#
#   DWARF       AGP's strip task ran and produced byte-identical output, so
#               158 MB of debug sections shipped in the APK unnoticed.
#
# Both are checked here by searching each library's own bytes: a DT_NEEDED
# entry puts the literal string "libomp.so" in .dynstr, and debug sections put
# ".debug_info" in the section header string table. A byte search is a
# heuristic rather than an ELF parse, so it could in principle say yes when the
# string is there for another reason - but it cannot miss a real dependency,
# which is the direction that matters.
Say ""
Say "5. arm64 gate: every packaged library, checked from its bytes"
if ($apks) {
    $n = $apks[0]
    Say ("   APK: {0}" -f $n.FullName.Replace($Root + "\", ""))
    $z = [IO.Compression.ZipFile]::OpenRead($n.FullName)
    try {
        $arm = $z.Entries | Where-Object { $_.FullName -like 'lib/arm64-v8a/*.so' } |
               Sort-Object FullName
        if (-not $arm) {
            Say "   no arm64-v8a libraries in this APK"
        } else {
            $needsOmp = @(); $unstripped = @()
            $encoding = [Text.Encoding]::ASCII
            foreach ($e in $arm) {
                $ms = New-Object IO.MemoryStream
                $s = $e.Open(); $s.CopyTo($ms); $s.Dispose()
                $text = $encoding.GetString($ms.ToArray()); $ms.Dispose()
                $omp = $text.Contains("libomp.so")
                $dbg = $text.Contains(".debug_info")
                if ($omp) { $needsOmp += $e.Name }
                if ($dbg) { $unstripped += $e.Name }
                Say ("     {0,-38} {1,8:N0} KB  libomp={2,-3} debug={3}" -f `
                     $e.Name, ($e.Length/1KB), $(if ($omp) {"YES"} else {"no"}), `
                     $(if ($dbg) {"YES"} else {"no"}))
            }
            Say ""
            if ($needsOmp.Count -eq 0) { Say "   libomp.so: no library references it. PASS" }
            else { Say ("   libomp.so: STILL REFERENCED by {0}. FAIL" -f ($needsOmp -join ', ')) }
            if ($unstripped.Count -eq 0) { Say "   debug sections: none found. PASS" }
            else { Say ("   debug sections: still present in {0}. FAIL" -f ($unstripped -join ', ')) }

            $expected = @(
                'liborbit-llama.so','libllama.so','libllama-common.so',
                'libggml.so','libggml-base.so',
                'libggml-cpu-android_armv8.0_1.so','libggml-cpu-android_armv8.2_1.so',
                'libggml-cpu-android_armv8.2_2.so','libggml-cpu-android_armv8.6_1.so',
                'libggml-cpu-android_armv9.0_1.so','libggml-cpu-android_armv9.2_1.so',
                'libggml-cpu-android_armv9.2_2.so'
            )
            $present = $arm | ForEach-Object { $_.Name }
            $missing = $expected | Where-Object { $_ -notin $present }
            if ($missing.Count -eq 0) { Say "   expected libraries: all 12 present. PASS" }
            else { Say ("   expected libraries: MISSING {0}. FAIL" -f ($missing -join ', ')) }

            $script:armGate = ($needsOmp.Count -eq 0) -and ($unstripped.Count -eq 0) -and ($missing.Count -eq 0)
        }
    } finally { $z.Dispose() }
}

Say ""
Say ("=" * 70)
if ($bestArm -and $script:armGate) {
    Say "ARM64 BUILD VERIFIED: libraries packaged, no libomp dependency, stripped"
    Say "Next: install on the phone and run the three structured prompts."
} elseif ($bestArm) {
    Say "arm64-v8a liborbit-llama.so is packaged, but a check above FAILED - see section 5"
} else {
    Say "NOT READY: no arm64-v8a liborbit-llama.so in any APK"
    Say "Select the phone as the Run target, or use Build > Build Bundle(s)/APK(s)."
}

New-Item -ItemType Directory -Force -Path (Split-Path $Out) | Out-Null
$lines | Set-Content -Path $Out -Encoding UTF8
Write-Host ""
Write-Host "Report written to $Out"

<#
    Orbit - debug build helper.

    Why this exists
    ---------------
    `gradlew.bat` launches Gradle with whatever `java` is on PATH. On this
    machine that is Java 25, and Gradle 8.11.1 supports Java 8-23 only: it
    cannot even parse "25.0.1", which is why the build dies with that bare
    version string as its entire error message.

    Android Studio does not hit this because it launches Gradle with its own
    bundled JBR (recorded in .gradle\config.properties). This script makes the
    command line use the same JDK, for this PowerShell session only - nothing
    global is touched unless you pass -Persist.

    Usage:
        .\build-debug.ps1                # diagnose + clean assembleDebug
        .\build-debug.ps1 -DiagnoseOnly  # just report the environment
        .\build-debug.ps1 -Persist       # also set JAVA_HOME for your user
#>

[CmdletBinding()]
param(
    [switch]$DiagnoseOnly,
    [switch]$Persist
)

# Not 'Stop': `java -version` writes to stderr, which some PowerShell versions
# turn into a thrown error. Exit codes are checked explicitly instead.
$ErrorActionPreference = 'Continue'
Set-Location -LiteralPath $PSScriptRoot

function Write-Head($text) {
    Write-Host ""
    Write-Host "=== $text ===" -ForegroundColor Cyan
}

# ---------------------------------------------------------------- diagnose

Write-Head "Current environment"

$javaOnPath = Get-Command java -ErrorAction SilentlyContinue
if ($javaOnPath) {
    Write-Host "java on PATH : $($javaOnPath.Source)"
    $v = (& java -version 2>&1 | Select-Object -First 1)
    Write-Host "java -version: $v"
} else {
    Write-Host "java on PATH : <none>"
}
Write-Host "JAVA_HOME    : $(if ($env:JAVA_HOME) { $env:JAVA_HOME } else { '<not set>' })"

$recorded = Join-Path $PSScriptRoot '.gradle\config.properties'
if (Test-Path $recorded) {
    $line = (Get-Content $recorded | Where-Object { $_ -match '^java\.home=' })
    if ($line) {
        # Gradle escapes ':' and '\' in .properties files.
        $studioJdk = $line -replace '^java\.home=', '' -replace '\\:', ':' -replace '\\\\', '\'
        Write-Host "Studio's JDK : $studioJdk   (from .gradle\config.properties)"
    }
}

# ------------------------------------------------------- pick a good JDK

Write-Head "Looking for a JDK that Gradle 8.11.1 / AGP 8.7.3 can use (17-23)"

$candidates = @()
if ($studioJdk) { $candidates += $studioJdk }
$candidates += @(
    "$env:ProgramFiles\Android\Android Studio\jbr"
    "${env:ProgramFiles(x86)}\Android\Android Studio\jbr"
    "$env:LOCALAPPDATA\Programs\Android Studio\jbr"
    "$env:ProgramFiles\Android\Android Studio Preview\jbr"
)
Get-ChildItem "$env:ProgramFiles\Java" -Directory -ErrorAction SilentlyContinue |
    ForEach-Object { $candidates += $_.FullName }
Get-ChildItem "$env:LOCALAPPDATA\Programs\Eclipse Adoptium" -Directory -ErrorAction SilentlyContinue |
    ForEach-Object { $candidates += $_.FullName }

$chosen = $null
foreach ($c in ($candidates | Select-Object -Unique)) {
    if (-not $c) { continue }
    $exe = Join-Path $c 'bin\java.exe'
    if (-not (Test-Path $exe)) { continue }

    $raw = (& $exe -version 2>&1 | Select-Object -First 1)
    if ($raw -match '"(\d+)') {
        $major = [int]$Matches[1]
    } else {
        Write-Host ("  {0,-4} {1}" -f '?', $c)
        continue
    }

    $ok = ($major -ge 17 -and $major -le 23)
    Write-Host ("  {0,-4} Java {1,-3} {2}" -f $(if ($ok) { 'OK' } else { 'no' }), $major, $c)
    if ($ok -and -not $chosen) { $chosen = $c; $chosenMajor = $major }
}

if (-not $chosen) {
    Write-Host ""
    Write-Host "No compatible JDK found." -ForegroundColor Red
    Write-Host "Install one, or open Android Studio > Settings > Build, Execution, Deployment"
    Write-Host "> Build Tools > Gradle and note the 'Gradle JDK' path, then re-run this script."
    exit 1
}

Write-Host ""
Write-Host "Using: $chosen  (Java $chosenMajor)" -ForegroundColor Green

$env:JAVA_HOME = $chosen
$env:PATH = (Join-Path $chosen 'bin') + ';' + $env:PATH

if ($Persist) {
    [Environment]::SetEnvironmentVariable('JAVA_HOME', $chosen, 'User')
    Write-Host "JAVA_HOME set for your user account (new terminals will pick it up)." -ForegroundColor Yellow
}

Write-Head "Gradle, running on the chosen JDK"
& .\gradlew.bat --version

if ($DiagnoseOnly) { exit 0 }

# ----------------------------------------------------------------- build

# `clean` deletes the APK that is already in intermediates, so keep a copy
# until the new build has proved itself.
$existing = Join-Path $PSScriptRoot 'app\build\intermediates\apk\debug\app-debug.apk'
if (Test-Path $existing) {
    $backup = Join-Path $env:TEMP 'orbit-app-debug-backup.apk'
    Copy-Item $existing $backup -Force
    Write-Host ""
    Write-Host "Kept a copy of the current APK at: $backup" -ForegroundColor DarkGray
}

Write-Head "gradlew --stop"
& .\gradlew.bat --stop

Write-Head "gradlew clean assembleDebug"
& .\gradlew.bat clean assembleDebug
$code = $LASTEXITCODE

Write-Head "Result"
if ($code -ne 0) {
    Write-Host "Build FAILED (exit $code). The first real error is above." -ForegroundColor Red
    exit $code
}

$apk = Get-ChildItem -Path (Join-Path $PSScriptRoot 'app\build\outputs\apk\debug') -Filter *.apk -ErrorAction SilentlyContinue |
    Select-Object -First 1
if (-not $apk) {
    $apk = Get-ChildItem -Path (Join-Path $PSScriptRoot 'app\build\intermediates\apk\debug') -Filter *.apk -ErrorAction SilentlyContinue |
        Select-Object -First 1
}

if ($apk) {
    Write-Host "BUILD SUCCESSFUL" -ForegroundColor Green
    Write-Host "APK : $($apk.FullName)"
    Write-Host "Size: $([math]::Round($apk.Length / 1MB, 2)) MB ($($apk.Length) bytes)"
} else {
    Write-Host "Gradle succeeded but no APK was found - report this." -ForegroundColor Yellow
}

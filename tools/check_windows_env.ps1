<#
  DeskVR - Windows environment check (and optional install).

  Run from the repository folder in PowerShell:
      powershell -ExecutionPolicy Bypass -File tools\check_windows_env.ps1
  To also install what is missing (uses winget, may ask for admin approval):
      powershell -ExecutionPolicy Bypass -File tools\check_windows_env.ps1 -Install

  NOTE: this script was written in a Linux cloud environment and has NOT been run on a real
  Windows PC. If something looks wrong, the README has the same steps to do by hand.
#>
param([switch]$Install)

$ErrorActionPreference = "Continue"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$problems = @()

function Say($ok, $what, $detail) {
    if ($ok) { Write-Host ("  [OK]      " + $what + "  " + $detail) -ForegroundColor Green }
    else     { Write-Host ("  [MISSING] " + $what + "  " + $detail) -ForegroundColor Yellow }
}

function Has($cmd) { return [bool](Get-Command $cmd -ErrorAction SilentlyContinue) }

function WingetInstall($id, $name) {
    if (-not (Has "winget")) { Write-Host "    winget is not available. Install '$name' by hand (see README)." -ForegroundColor Red; return }
    Write-Host "    Installing $name with winget ($id)..." -ForegroundColor Cyan
    winget install --id $id -e --accept-package-agreements --accept-source-agreements
}

Write-Host ""
Write-Host "DeskVR environment check" -ForegroundColor Cyan
Write-Host "========================"

# --- Android SDK location -----------------------------------------------------------------
$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (-not $sdk) {
    $guess = Join-Path $env:LOCALAPPDATA "Android\Sdk"
    if (Test-Path $guess) { $sdk = $guess }
}

# --- Java (JDK 17+; Android Studio ships one in its 'jbr' folder) -----------------------
$javaOk = $false; $javaDetail = ""
if (Has "java") {
    $v = (& java -version 2>&1 | Select-Object -First 1) -join ""
    $javaDetail = $v
    if ($v -match '"(\d+)') { $javaOk = [int]$Matches[1] -ge 17 }
}
if (-not $javaOk) {
    $studioJbr = "C:\Program Files\Android\Android Studio\jbr"
    if (Test-Path (Join-Path $studioJbr "bin\java.exe")) {
        $javaOk = $true; $javaDetail = "using Android Studio's bundled Java at $studioJbr"
        if (-not $env:JAVA_HOME) {
            [Environment]::SetEnvironmentVariable("JAVA_HOME", $studioJbr, "User")
            $env:JAVA_HOME = $studioJbr
            $javaDetail += " (JAVA_HOME set for your user)"
        }
    }
}
Say $javaOk "Java 17 or newer" $javaDetail
if (-not $javaOk) { $problems += "java"; if ($Install) { WingetInstall "EclipseAdoptium.Temurin.21.JDK" "Java 21 (Temurin JDK)" } }

# --- Android Studio / SDK ----------------------------------------------------------------
$sdkOk = $sdk -and (Test-Path $sdk)
Say $sdkOk "Android SDK" ($(if ($sdkOk) { $sdk } else { "not found (install Android Studio, open it once, finish the setup wizard)" }))
if (-not $sdkOk) { $problems += "sdk"; if ($Install) { WingetInstall "Google.AndroidStudio" "Android Studio" } }

$homeOk = [bool]$env:ANDROID_HOME
if (-not $homeOk -and $sdkOk) {
    [Environment]::SetEnvironmentVariable("ANDROID_HOME", $sdk, "User")
    $env:ANDROID_HOME = $sdk
    $homeOk = $true
    Say $true "ANDROID_HOME" "was missing - set to $sdk for your user (open a NEW terminal later)"
} else {
    Say $homeOk "ANDROID_HOME" ($(if ($homeOk) { $env:ANDROID_HOME } else { "not set" }))
}

# local.properties tells Gradle where the SDK is.
if ($sdkOk) {
    $lp = Join-Path $RepoRoot "local.properties"
    $escaped = $sdk.Replace("\", "\\").Replace(":", "\:")
    Set-Content -Path $lp -Value "sdk.dir=$escaped" -Encoding ASCII
    Write-Host "            wrote $lp"
}

# --- sdkmanager ----------------------------------------------------------------------------
$sdkmanager = $null
if ($sdkOk) {
    $cands = Get-ChildItem -Path (Join-Path $sdk "cmdline-tools") -Recurse -Filter "sdkmanager.bat" -ErrorAction SilentlyContinue
    if ($cands) { $sdkmanager = ($cands | Select-Object -First 1).FullName }
}
Say ([bool]$sdkmanager) "sdkmanager" ($(if ($sdkmanager) { $sdkmanager } else { "not found. In Android Studio: Settings > Languages & Frameworks > Android SDK > SDK Tools > tick 'Android SDK Command-line Tools (latest)' > Apply" }))
if ($sdkmanager -and $Install) {
    Write-Host "    Accepting SDK licenses and installing platform 37.2, build-tools 36.0.0, platform-tools..." -ForegroundColor Cyan
    "y`ny`ny`ny`ny`ny`ny`ny`n" | & $sdkmanager --licenses | Out-Null
    & $sdkmanager "platforms;android-37.2" "build-tools;36.0.0" "platform-tools"
}

# --- adb ------------------------------------------------------------------------------------
$adb = $null
if (Has "adb") { $adb = (Get-Command adb).Source }
elseif ($sdkOk -and (Test-Path (Join-Path $sdk "platform-tools\adb.exe"))) { $adb = Join-Path $sdk "platform-tools\adb.exe" }
Say ([bool]$adb) "adb (phone connection tool)" ($(if ($adb) { $adb } else { "not found" }))
if (-not $adb) { $problems += "adb"; if ($Install) { WingetInstall "Google.PlatformTools" "Android platform-tools (adb)" } }
if ($adb) {
    $devices = & $adb devices 2>$null | Select-Object -Skip 1 | Where-Object { $_.Trim() -ne "" }
    if ($devices) { Write-Host "            phone(s): $($devices -join '; ')" }
    else { Write-Host "            no phone connected yet (see README: 'Connect your phone')" }
}

# --- Gradle (the project's wrapper downloads Gradle itself) -------------------------------
$wrapper = Join-Path $RepoRoot "gradlew.bat"
Say (Test-Path $wrapper) "Gradle" ($(if (Test-Path $wrapper) { "project wrapper gradlew.bat found (it downloads Gradle on first use)" } else { "gradlew.bat missing - is this the DeskVR folder?" }))

# --- Python -----------------------------------------------------------------------------------
$pyOk = $false; $pyDetail = ""
foreach ($p in @("py", "python")) {
    if (Has $p) {
        $v = if ($p -eq "py") { & py -3 --version 2>&1 } else { & python --version 2>&1 }
        if ($v -match "Python (\d+)\.(\d+)") {
            $pyOk = ([int]$Matches[1] -eq 3 -and [int]$Matches[2] -ge 11); $pyDetail = "$v"
            if ($pyOk) { break }
        }
    }
}
Say $pyOk "Python 3.11+ (for the PC companion)" $pyDetail
if (-not $pyOk) { $problems += "python"; if ($Install) { WingetInstall "Python.Python.3.12" "Python 3.12" } }

# --- git --------------------------------------------------------------------------------------
$gitOk = Has "git"
Say $gitOk "git" ($(if ($gitOk) { (& git --version) } else { "" }))
if (-not $gitOk) { $problems += "git"; if ($Install) { WingetInstall "Git.Git" "Git" } }

Write-Host ""
if ($problems.Count -eq 0) {
    Write-Host "Everything needed is installed. Next: .\gradlew.bat assembleDebug" -ForegroundColor Green
} elseif ($Install) {
    Write-Host "Install steps ran. CLOSE this window, open a NEW PowerShell, and run this script again (without -Install) to re-check." -ForegroundColor Cyan
    Write-Host "If you just installed Android Studio: open it once and click through the setup wizard first." -ForegroundColor Cyan
} else {
    Write-Host ("Missing: " + ($problems -join ", ") + ". Run again with -Install to install them.") -ForegroundColor Yellow
}

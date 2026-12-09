# DeskVR: add extra Windows monitors with the free Virtual Display Driver (MIT license).
# Right-click this file -> "Run with PowerShell". It asks for administrator rights.
# Usage from a PowerShell window:  .\setup_virtual_displays.ps1 -Count 3
param([ValidateRange(1,8)][int]$Count = 3)

$ErrorActionPreference = "Stop"
$settings = "C:\VirtualDisplayDriver\vdd_settings.xml"

if (-not ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host "Asking for administrator rights..."
    Start-Process powershell -Verb RunAs -ArgumentList "-ExecutionPolicy Bypass -File `"$PSCommandPath`" -Count $Count"
    exit
}

if (-not (Test-Path $settings)) {
    Write-Host "Step 1 of 2: installing Virtual Display Driver with winget (free, open source)..."
    winget install --id VirtualDrivers.Virtual-Display-Driver -e --accept-source-agreements --accept-package-agreements
    if (-not (Test-Path $settings)) {
        Write-Host ""
        Write-Host "The driver installed, but its settings file is not at $settings yet."
        Write-Host "Open 'Virtual Display Driver Control' from the Start menu once, then run this script again."
        Read-Host "Press Enter to close"
        exit 1
    }
}

Write-Host "Step 2 of 2: setting the number of virtual monitors to $Count..."
$xml = Get-Content $settings -Raw
$backup = "$settings.bak"
Copy-Item $settings $backup -Force
$new = [regex]::Replace($xml, "(<monitors>\s*<count>\s*)\d+(\s*</count>)", "`${1}$Count`${2}", 1)
if ($new -eq $xml -and $xml -notmatch "<count>\s*$Count\s*</count>") {
    Write-Host "Could not find <monitors><count> in $settings. Nothing changed."
    Read-Host "Press Enter to close"
    exit 1
}
Set-Content -Path $settings -Value $new -Encoding UTF8

# Restart the driver so Windows picks up the new count.
$dev = Get-PnpDevice -Class Display -ErrorAction SilentlyContinue | Where-Object { $_.FriendlyName -match "Virtual Display" }
if ($dev) {
    foreach ($d in $dev) {
        pnputil /restart-device "$($d.InstanceId)" | Out-Null
    }
    Write-Host "Done. Windows now has $Count virtual monitor(s) (backup of old settings: $backup)."
} else {
    Write-Host "Settings saved. Restart the PC (or the driver in Device Manager) to apply."
}
Write-Host "Tip: Settings > System > Display shows them. Drag apps onto them like any monitor."
Read-Host "Press Enter to close"

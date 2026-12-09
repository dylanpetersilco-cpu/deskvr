# DeskVR: removes the Virtual Display Driver (device and driver package) and its settings folder.
# You can run this yourself: right-click > Run with PowerShell (it asks for admin), or use
# "Remove virtual monitors" in DeskVR-PC.
if (-not ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
  Start-Process powershell -Verb RunAs -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""
  exit
}
$ErrorActionPreference = "Continue"
$devs = Get-PnpDevice -ErrorAction SilentlyContinue | Where-Object { $_.HardwareID -contains "Root\MttVDD" }
foreach ($d in $devs) { pnputil /remove-device "$($d.InstanceId)" | Out-Null; Write-Output "Removed device $($d.InstanceId)" }
$pkgs = Get-WindowsDriver -Online -ErrorAction SilentlyContinue | Where-Object { $_.OriginalFileName -like "*mttvdd.inf" }
foreach ($p in $pkgs) { pnputil /delete-driver $p.Driver /uninstall /force | Out-Null; Write-Output "Deleted driver package $($p.Driver)" }
if (Test-Path "C:\VirtualDisplayDriver") { Remove-Item -Recurse -Force "C:\VirtualDisplayDriver" }
Write-Output "Done. Virtual monitors removed."
exit 0

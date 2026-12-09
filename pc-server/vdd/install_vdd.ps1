# DeskVR: installs the open-source Virtual Display Driver (MIT, VirtualDrivers/Virtual-Display-Driver).
# Run ONLY by DeskVR-PC after you confirmed in its window; Windows shows the UAC prompt first.
# Usage: install_vdd.ps1 -Zip <path to verified zip> -Count <1..8>
param(
  [Parameter(Mandatory=$true)][string]$Zip,
  [Parameter(Mandatory=$true)][int]$Count,
  [Parameter(Mandatory=$true)][string]$Sha256
)
$ErrorActionPreference = "Stop"
$log = Join-Path $env:TEMP "deskvr-vdd-install.log"
Start-Transcript -Path $log -Force | Out-Null
try {
  $actual = (Get-FileHash -Algorithm SHA256 -Path $Zip).Hash
  if ($actual -ne $Sha256.ToUpper()) { throw "SHA-256 mismatch: expected $Sha256, got $actual. Nothing was installed." }
  $dir = "C:\VirtualDisplayDriver"
  New-Item -ItemType Directory -Force -Path $dir | Out-Null
  $tmp = Join-Path $env:TEMP "deskvr-vdd"
  if (Test-Path $tmp) { Remove-Item -Recurse -Force $tmp }
  Expand-Archive -Path $Zip -DestinationPath $tmp -Force
  $settings = Join-Path $dir "vdd_settings.xml"
  if (-not (Test-Path $settings)) { Copy-Item (Join-Path $tmp "vdd_settings.xml") $settings }
  [xml]$x = Get-Content $settings
  $x.vdd_settings.monitors.count = [string][Math]::Max(1, [Math]::Min(8, $Count))
  $x.Save($settings)

  $inf = Join-Path $tmp "MttVDD.inf"
  # The driver is root-enumerated (hardware id Root\MttVDD): create the device node, then install the
  # signed driver on it. This is what Microsoft's devcon "install" does, via SetupAPI.
  Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
public static class DeskVrDev {
  [StructLayout(LayoutKind.Sequential)] public struct SP_DEVINFO_DATA { public int cbSize; public Guid ClassGuid; public int DevInst; public IntPtr Reserved; }
  [DllImport("setupapi.dll", SetLastError=true)] static extern IntPtr SetupDiCreateDeviceInfoList(ref Guid g, IntPtr hwnd);
  [DllImport("setupapi.dll", SetLastError=true, CharSet=CharSet.Unicode)] static extern bool SetupDiCreateDeviceInfoW(IntPtr set, string name, ref Guid g, string desc, IntPtr hwnd, int flags, ref SP_DEVINFO_DATA d);
  [DllImport("setupapi.dll", SetLastError=true, CharSet=CharSet.Unicode)] static extern bool SetupDiSetDeviceRegistryPropertyW(IntPtr set, ref SP_DEVINFO_DATA d, int prop, byte[] buf, int size);
  [DllImport("setupapi.dll", SetLastError=true)] static extern bool SetupDiCallClassInstaller(int fn, IntPtr set, ref SP_DEVINFO_DATA d);
  [DllImport("setupapi.dll", SetLastError=true)] static extern bool SetupDiDestroyDeviceInfoList(IntPtr set);
  [DllImport("newdev.dll", SetLastError=true, CharSet=CharSet.Unicode)] static extern bool UpdateDriverForPlugAndPlayDevicesW(IntPtr hwnd, string hwid, string inf, int flags, out bool reboot);
  public static bool Install(string inf, string hwid) {
    Guid display = new Guid("4d36e968-e325-11ce-bfc1-08002be10318");
    IntPtr set = SetupDiCreateDeviceInfoList(ref display, IntPtr.Zero);
    SP_DEVINFO_DATA d = new SP_DEVINFO_DATA(); d.cbSize = Marshal.SizeOf(d);
    if (!SetupDiCreateDeviceInfoW(set, "Display", ref display, null, IntPtr.Zero, 1, ref d)) throw new Exception("CreateDeviceInfo " + Marshal.GetLastWin32Error());
    byte[] ids = System.Text.Encoding.Unicode.GetBytes(hwid + "\0\0");
    if (!SetupDiSetDeviceRegistryPropertyW(set, ref d, 1, ids, ids.Length)) throw new Exception("SetHardwareId " + Marshal.GetLastWin32Error());
    if (!SetupDiCallClassInstaller(0x19, set, ref d)) throw new Exception("RegisterDevice " + Marshal.GetLastWin32Error());
    SetupDiDestroyDeviceInfoList(set);
    bool reboot;
    if (!UpdateDriverForPlugAndPlayDevicesW(IntPtr.Zero, hwid, inf, 1, out reboot)) throw new Exception("UpdateDriver " + Marshal.GetLastWin32Error());
    return reboot;
  }
}
"@
  $existing = Get-PnpDevice -Class Display -ErrorAction SilentlyContinue | Where-Object { $_.HardwareID -contains "Root\MttVDD" }
  if ($existing) {
    Write-Output "Virtual Display Driver already installed; updating the monitor count and restarting it."
    pnputil /add-driver "$inf" /install | Out-Null
    foreach ($d in $existing) { Disable-PnpDevice -InstanceId $d.InstanceId -Confirm:$false; Enable-PnpDevice -InstanceId $d.InstanceId -Confirm:$false }
  } else {
    $reboot = [DeskVrDev]::Install($inf, "Root\MttVDD")
    if ($reboot) { Write-Output "Windows says a restart is needed to finish." }
  }
  Write-Output "OK: Virtual Display Driver installed with $Count virtual monitor(s)."
  exit 0
} catch {
  Write-Output "FAILED: $($_.Exception.Message)"
  exit 1
} finally {
  Stop-Transcript | Out-Null
}

# CI only: installs Virtual Display Driver (MIT) on a GitHub Windows runner with N monitors, the
# same driver setup_virtual_displays.ps1 installs for users (users get it from winget instead).
# Creates the root device the way Microsoft's devcon tool does (SetupAPI), since pnputil can't.
param([int]$Count = 3, [string]$Version = "26.12.3")
$ErrorActionPreference = "Stop"
$work = Join-Path $env:RUNNER_TEMP "vdd"
New-Item -ItemType Directory -Force $work | Out-Null
$zip = Join-Path $work "vdd.zip"
Invoke-WebRequest "https://github.com/VirtualDrivers/Virtual-Display-Driver/releases/download/$Version/VirtualDisplayDriver-x64.Driver.Only.zip" -OutFile $zip
Expand-Archive $zip -DestinationPath $work -Force
$inf = Join-Path $work "MttVDD.inf"

New-Item -ItemType Directory -Force "C:\VirtualDisplayDriver" | Out-Null
$xml = Get-Content (Join-Path $work "vdd_settings.xml") -Raw
$xml = [regex]::Replace($xml, "(<monitors>\s*<count>\s*)\d+(\s*</count>)", "`${1}$Count`${2}", 1)
Set-Content "C:\VirtualDisplayDriver\vdd_settings.xml" $xml -Encoding UTF8

# Trust the driver's signer so the install doesn't wait for a prompt nobody can click.
$sig = Get-AuthenticodeSignature (Join-Path $work "MttVDD.cat")
Write-Host "Catalog signature: $($sig.Status) $($sig.SignerCertificate.Subject)"
if ($sig.SignerCertificate) {
    $store = New-Object System.Security.Cryptography.X509Certificates.X509Store("TrustedPublisher", "LocalMachine")
    $store.Open("ReadWrite"); $store.Add($sig.SignerCertificate); $store.Close()
}

Add-Type -TypeDefinition @"
using System; using System.Runtime.InteropServices; using System.Text;
public static class DevInstall {
  [StructLayout(LayoutKind.Sequential)] public struct SP_DEVINFO_DATA { public int cbSize; public Guid ClassGuid; public int DevInst; public IntPtr Reserved; }
  [DllImport("setupapi.dll", SetLastError=true, CharSet=CharSet.Unicode)] static extern bool SetupDiGetINFClass(string inf, out Guid cls, StringBuilder name, int size, out int req);
  [DllImport("setupapi.dll", SetLastError=true)] static extern IntPtr SetupDiCreateDeviceInfoList(ref Guid cls, IntPtr hwnd);
  [DllImport("setupapi.dll", SetLastError=true, CharSet=CharSet.Unicode)] static extern bool SetupDiCreateDeviceInfo(IntPtr set, string name, ref Guid cls, string desc, IntPtr hwnd, int flags, ref SP_DEVINFO_DATA d);
  [DllImport("setupapi.dll", SetLastError=true, CharSet=CharSet.Unicode, EntryPoint="SetupDiSetDeviceRegistryPropertyW")] static extern bool SetupDiSetDeviceRegistryProperty(IntPtr set, ref SP_DEVINFO_DATA d, int prop, byte[] buf, int size);
  [DllImport("setupapi.dll", SetLastError=true)] static extern bool SetupDiCallClassInstaller(int fn, IntPtr set, ref SP_DEVINFO_DATA d);
  [DllImport("newdev.dll", SetLastError=true, CharSet=CharSet.Unicode)] static extern bool UpdateDriverForPlugAndPlayDevices(IntPtr hwnd, string hwid, string inf, int flags, out bool reboot);
  public static string Install(string inf, string hwid) {
    Guid cls; var sb = new StringBuilder(256); int req;
    if (!SetupDiGetINFClass(inf, out cls, sb, 256, out req)) return "GetINFClass failed " + Marshal.GetLastWin32Error();
    IntPtr set = SetupDiCreateDeviceInfoList(ref cls, IntPtr.Zero);
    var d = new SP_DEVINFO_DATA(); d.cbSize = Marshal.SizeOf(d);
    if (!SetupDiCreateDeviceInfo(set, sb.ToString(), ref cls, null, IntPtr.Zero, 1, ref d)) return "CreateDeviceInfo failed " + Marshal.GetLastWin32Error();
    var hw = Encoding.Unicode.GetBytes(hwid + "\0\0");
    if (!SetupDiSetDeviceRegistryProperty(set, ref d, 1, hw, hw.Length)) return "SetHardwareId failed " + Marshal.GetLastWin32Error();
    if (!SetupDiCallClassInstaller(0x19, set, ref d)) return "RegisterDevice failed " + Marshal.GetLastWin32Error();
    bool reboot;
    if (!UpdateDriverForPlugAndPlayDevices(IntPtr.Zero, hwid, inf, 1, out reboot)) return "UpdateDriver failed " + Marshal.GetLastWin32Error();
    return "ok, reboot needed: " + reboot;
  }
}
"@
Write-Host "Install: $([DevInstall]::Install($inf, 'Root\MttVDD'))"
# If the direct driver update didn't bind, let pnputil stage the driver and install it on the new device.
pnputil /add-driver $inf /install
Start-Sleep -Seconds 5
Get-PnpDevice | Where-Object { $_.InstanceId -like "ROOT\DISPLAY\*" -or $_.FriendlyName -match "Virtual" } |
    ForEach-Object { Write-Host "Device: $($_.InstanceId) $($_.FriendlyName) $($_.Status)"; Get-PnpDeviceProperty -InstanceId $_.InstanceId -KeyName DEVPKEY_Device_HardwareIds | ForEach-Object { Write-Host "  hwid: $($_.Data)" } }
pnputil /scan-devices
Start-Sleep -Seconds 8
Get-PnpDevice -Class Display | Format-Table -AutoSize Status, FriendlyName, InstanceId

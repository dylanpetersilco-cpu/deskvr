# Install DeskVR (Windows PC + Samsung Galaxy phone)

You need: a Windows 10 or 11 PC, a Samsung Galaxy S21, S22 or S23 (other Android 10+ phones
should work too), both on the **same Wi-Fi**, and a phone VR headset.

The words in **bold** are what you will see on screen.

1. **Unzip.** Right-click the downloaded `DeskVR-dist.zip` > **Extract All...** > **Extract**.
   Keep the folder somewhere permanent, for example `Documents\DeskVR`.

2. **Start the PC app.** Double-click `DeskVR-PC.exe`. If you see **Windows protected your PC**,
   click **More info**, then **Run anyway**. (This appears because the app is new and not
   code-signed. It goes away once Windows has seen it a few times.)

3. **Allow it on your network.** When **Windows Defender Firewall has blocked some features of
   this app** appears, tick **Private networks**, untick **Public networks**, then click
   **Allow access**. If your Wi-Fi is set to *Public*, change it: Windows **Settings** >
   **Network & internet** > **Wi-Fi** > your network > **Private network**.

4. **Get the phone app.** In the DeskVR window click **Get the phone app (QR page)**. A page opens
   in your PC's browser with a QR code. On the phone, open the **Camera** app, point it at that QR
   code and tap the link that appears, then tap **Download**. (Or copy `DeskVR.apk` to the phone
   with a USB cable and open it from **My Files** > **Internal storage** > **Download**.)

5. **Allow the install.** Open the download (tap the notification, or **My Files** >
   **Download** > `DeskVR.apk`). If the phone says **For your security, your phone currently isn't
   allowed to install unknown apps from this source**, tap **Settings**, turn on
   **Allow from this source**, then press Back and tap **Install**.

6. **If Auto Blocker stops it** (**Auto Blocker blocked this action** / **Blocked by Auto
   Blocker**): open phone **Settings** > **Security and privacy** > **Auto Blocker** and turn it
   **off**, install DeskVR, then turn Auto Blocker back **on**. DeskVR keeps working.

7. **If Play Protect warns you** (**Blocked by Play Protect** or **Unsafe app blocked**): tap
   **More details** > **Install anyway**. If it only offers **OK**, open the **Play Store** >
   your profile picture > **Play Protect** > the gear icon > turn off **Scan apps with Play
   Protect**, install, then turn it back on. If you see **App not installed**, uninstall any older
   DeskVR first (long-press its icon > **Uninstall**) and try again.

8. **Open DeskVR on the phone** and follow the 5 short setup screens. Tap **Allow** for the
   camera (hand tracking and passthrough need it). On **Step 3 of 5: connect your PC**, point the
   phone at the QR code in the DeskVR window on the PC. It pairs by itself. (No camera? Tap your PC
   in the list and type the 6-digit code shown under the QR code.)

9. **Put the phone in the headset.** In VR, open the dock, choose **PC**, then
   **Add all monitors**. Each Windows display becomes its own floating screen.

10. **Optional: more screens.** On the PC, set **How many** (for example 3) and click
    **Add virtual monitors**. Read the box (it lists exactly what is installed, where it comes from,
    its licence and its SHA-256), click **OK**, then **Yes** at the Windows permission prompt.
    To undo it at any time: **Remove virtual monitors**. Mouse and keyboard control from VR stays
    **off** until you tick **Allow mouse and keyboard control from VR**.

Stuck? On the phone: DeskVR > **Settings** > **Check my setup**, then **Copy debug report** and
paste it to Claude. Nothing is uploaded anywhere by DeskVR.

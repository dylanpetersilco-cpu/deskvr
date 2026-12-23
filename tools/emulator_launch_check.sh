#!/usr/bin/env bash
# Launch check on an Android emulator (CI). Installs the debug APK, opens the phone screen, then the VR
# view, and fails if DeskVR crashes or stops running. Screenshots and the log go to emulator-out/.
# The emulator is x86_64 running DeskVR's arm64 code through Android's ARM translation, with a
# software GPU and a fake camera: it proves the app starts and keeps running, not how it performs.
set -u
APK="$1"
OUT=emulator-out
mkdir -p "$OUT"
fail=0
# If the emulator itself dies, adb would wait for ever.
adb() { timeout 60 "$ADB" "$@"; }
ADB=$(type -P adb)
alive() { [ "$(adb get-state 2>/dev/null)" = device ] || { echo "EMULATOR GONE"; return 1; }; }

adb wait-for-device
adb shell getprop ro.product.cpu.abilist | tee "$OUT/abilist.txt"
timeout 300 "$ADB" install -r -g "$APK" || { echo "INSTALL FAILED"; exit 1; }
adb logcat -c
# Keep a live copy of the log: if the emulator itself dies, the last lines before it are still saved.
("$ADB" logcat -v time > "$OUT/live-logcat.txt" 2>&1 &)

running() { [ -n "$(adb shell pidof com.deskvr | tr -d '\r')" ]; }
crashed() { adb logcat -d -b crash | grep -q "Process: com.deskvr"; }

adb shell am start -W -n com.deskvr/.MainActivity
sleep 20
adb exec-out screencap -p > "$OUT/1-phone-screen.png"
if running && ! crashed; then echo "PHONE SCREEN OK"; else echo "PHONE SCREEN FAILED"; fail=1; fi

# Something to see under Files, and the phone held the way the headset holds it.
adb push "$OUT/1-phone-screen.png" /sdcard/Pictures/deskvr-check.png
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/deskvr-check.png
adb shell content call --uri content://media/ --method scan_volume --arg external_primary
adb shell content query --uri content://media/external/images/media --projection _id:_display_name
adb emu sensor set acceleration 9.81:0:0

# -S stops the app first, so MainActivity.onCreate sees the extra (a running one only gets onNewIntent).
adb shell am start -S -W -n com.deskvr/.MainActivity --ez deskvr.ci_enter_vr true
sleep 40
adb exec-out screencap -p > "$OUT/2-vr-view.png"
adb shell dumpsys activity activities | grep -E "ResumedActivity|topResumedActivity" | tee "$OUT/resumed.txt"
if running && ! crashed && grep -q "VrActivity" "$OUT/resumed.txt"; then echo "VR VIEW OK"; else echo "VR VIEW FAILED"; fail=1; fi

# The VR view runs cinema mode, the tabletop and the third-person camera by itself (debug builds, CI extra).
# Home is photographed once a step has had time to draw.
shots=" "
for _ in $(seq 1 110); do
  n=$(grep -o "CI: feature step [0-9]*" "$OUT/live-logcat.txt" | tail -1 | grep -o "[0-9]*$")
  if [ -n "$n" ] && [ "$n" -ge 13 ] && [[ "$shots" != *" $n "* ]]; then
    shots="$shots$n "
    sleep 4
    adb exec-out screencap -p > "$OUT/home-step-$n.png"
  fi
  grep -q "CI: feature run done" "$OUT/live-logcat.txt" && break
  crashed && break
  alive || break
  sleep 2
done
adb exec-out screencap -p > "$OUT/3-after-features.png"
adb logcat -d > "$OUT/logcat.txt"
if running && ! crashed && grep -q "CI: feature run done" "$OUT/logcat.txt"; then echo "NEW FEATURES OK"; else echo "NEW FEATURES FAILED"; fail=1; fi
grep -E "CI: |Cinema:|Tabletop:|Camera:|Recording" "$OUT/logcat.txt" | tail -40
adb logcat -d -b crash > "$OUT/crash.txt"
grep -E "DeskVR" "$OUT/logcat.txt" | tail -60
echo "--- last lines of the live log ---"
grep -E "DeskVR|FATAL|AndroidRuntime|libc|DEBUG" "$OUT/live-logcat.txt" | tail -80
cat "$OUT/crash.txt"
exit $fail

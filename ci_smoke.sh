#!/bin/bash
# launches old and new APK on an emulator: crash check + cold start time (am start -W). Emulator numbers, not a real phone.
P=com.filmko.app
run() { # apk label
  adb uninstall $P >/dev/null 2>&1
  adb install -r "$1" >/dev/null || { echo "$2 INSTALL FAILED"; return 1; }
  adb shell pm grant $P android.permission.POST_NOTIFICATIONS >/dev/null 2>&1
  adb logcat -c
  for i in 1 2 3; do
    adb shell am force-stop $P; sleep 2
    adb shell am start -W -n $P/.MainActivity | grep -E "TotalTime|WaitTime" | tr '\n' ' '; echo "<- $2 run $i"
    sleep 8
  done
  sleep 10
  if adb shell pidof $P >/dev/null; then echo "$2 ALIVE after 20s"; else echo "$2 PROCESS DEAD"; fi
  adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime: " | head -5 | sed "s/^/$2 CRASH: /"
  adb logcat -d | grep -E "Fully drawn|filmko" -i | grep -i "drawn" | head -3
}
run old.apk OLD
run new/app-release.apk NEW

# hunt selftest: real DeviceHunt search on this API level — proves the engine runs end-to-end without crashing
adb logcat -c
adb shell am start -W -n $P/.MainActivity --es huntSelfTest "La Casa de Papel" >/dev/null
for i in $(seq 1 17); do sleep 10; if adb logcat -d | grep -q HUNT_SELFTEST; then break; fi; done
adb logcat -d | grep "HUNT_SELFTEST" | head -4

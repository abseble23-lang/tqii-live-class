#!/bin/bash
P=com.tqii.liveclass
adb root; sleep 3; adb wait-for-device
timeout 200 adb shell am instrument -w -e class $P.HomeTest $P.test/androidx.test.runner.AndroidJUnitRunner | tee r.txt | cut -c1-600 | head -40
adb logcat -d -b crash | cut -c1-200 | head -60
for f in $(adb shell ls /data/data/$P/files/shots | tr -d "\r"); do echo "PIC $f $(adb exec-out cat /data/data/$P/files/shots/$f | base64 -w0)"; done
grep -q "^OK (" r.txt

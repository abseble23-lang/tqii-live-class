#!/bin/bash
P=com.tqii.liveclass; R=0
adb root; sleep 3; adb wait-for-device; adb logcat -G 16M; adb logcat -c
for t in lightBusyOld lightBusy lightLoadOld lightLoad lightMoves ownCard leaveAtOnce leaveOne stuckAndRecord recordOnly; do echo "##### $t"; timeout 200 adb shell am instrument -w -e class $P.RecTest#$t $P.test/androidx.test.runner.AndroidJUnitRunner | tee r.txt | cut -c1-600 | head -40; grep -q "^OK (" r.txt || R=1; done
echo "##### said"; adb logcat -d -s RecTest Recorder | cut -c1-1600 | tail -90
echo "##### crash"; adb logcat -d -b crash | cut -c1-200 | grep -v "  x[0-9]\|  r[0-9]" | head -260
echo "##### diag"; adb logcat -d -s Diag Fall | grep -E "sound thread|silent|last |recorder" | cut -c1-900 | tail -30
echo "##### tombstones"; for t in $(adb shell ls /data/tombstones | tr -d "\r" | grep -v pb); do adb shell "grep -v '^    0' /data/tombstones/$t" | head -45 | cut -c1-200; done
echo "##### sound"; adb logcat -d | grep -E "WebRtcAudioRecord|org.webrtc.Logging.*Audio" | grep -E " [EW] " | cut -c1-220 | sort | uniq -c | sort -rn | head -20
echo "##### pictures"; for f in $(adb shell ls /data/data/$P/files/shots | tr -d "\r" | grep -E "card|fail"); do echo "PIC $f $(adb exec-out cat /data/data/$P/files/shots/$f | base64 -w0)"; done
exit $R

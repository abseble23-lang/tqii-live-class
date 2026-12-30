#!/bin/bash
P=com.tqii.liveclass; R=0
adb root; sleep 3; adb wait-for-device; adb logcat -G 16M; adb logcat -c
for t in stuckAndRecord recordOnly micAndRecord lineAndRecord; do echo "##### $t"; timeout 200 adb shell am instrument -w -e class $P.RecTest#$t $P.test/androidx.test.runner.AndroidJUnitRunner | tee r.txt | cut -c1-600 | head -40; grep -q "^OK (" r.txt || R=1; done
echo "##### said"; adb logcat -d -s RecTest Recorder | cut -c1-260 | tail -90
echo "##### crash"; adb logcat -d -b crash | cut -c1-260 | head -160
echo "##### sound"; adb logcat -d | grep -E "WebRtcAudioRecord|org.webrtc.Logging.*Audio" | grep -E " [EW] " | cut -c1-220 | sort | uniq -c | sort -rn | head -20
exit $R

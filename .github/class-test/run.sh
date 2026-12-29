#!/bin/bash
P=com.tqii.liveclass; R=0
adb root; sleep 3; adb wait-for-device; adb logcat -G 8M; adb logcat -c
for t in small alone ownCamera inClass; do adb shell am instrument -w -e class $P.ClassTest#$t $P.test/androidx.test.runner.AndroidJUnitRunner | tee r.txt; grep -q "^OK (" r.txt || R=1; done
adb logcat -d -s ClassTest Recorder FaceLight BgProcessor Call AndroidRuntime:E DEBUG:F | cut -c1-500 | tail -170
rm -rf shots; adb pull /data/data/$P/files/shots shots >/dev/null
for f in shots/*.jpg; do echo "FILE-BEGIN $(basename $f)"; base64 -w 3000 $f | sed 's/^/V:/'; echo FILE-END; done
exit $R

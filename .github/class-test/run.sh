#!/bin/bash
P=com.tqii.liveclass; R=0
adb root; sleep 3; adb wait-for-device; adb logcat -G 8M
for t in ${TESTS:-admin home inClass}; do
  adb logcat -c; adb shell am instrument -w -e class $P.$([ $t = admin ] && echo AdminTest || echo ClassTest)#$t $P.test/androidx.test.runner.AndroidJUnitRunner > r.txt; grep -q "^OK (" r.txt && echo "RESULT $t ok" || { R=1; echo "RESULT $t FAILED"; head -14 r.txt; }
  adb logcat -d -s ClassTest Recorder FaceLight Diag BgProcessor MediaMuxer MPEG4Writer CameraCapturer Camera2Session AndroidRuntime:E DEBUG:F "org.webrtc.Logging:W" | cut -c1-300 | sed 's/^/LOG /' | tail -75
done
rm -rf shots; adb pull /data/data/$P/files/shots shots >/dev/null
for f in shots/*.jpg; do echo "FILE-BEGIN $(basename $f)"; base64 -w 3000 $f | sed 's/^/V:/'; echo FILE-END; done
exit $R

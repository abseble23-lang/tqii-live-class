#!/bin/bash
P=com.tqii.liveclass; R=0
t() { adb shell am instrument -w -e class $P.AlarmTest#$1 $P.test/androidx.test.runner.AndroidJUnitRunner | tee r.txt; grep -q "^OK (" r.txt || { echo "FAILED $1"; R=1; }; }
python3 .github/alarm-test/server.py > /dev/null 2>&1 & S=$!; sleep 1
adb root; sleep 3; adb wait-for-device; adb logcat -G 8M; adb logcat -c
for x in a2_pages a4_busy; do t $x; adb shell input keyevent 224; adb shell wm dismiss-keyguard; adb shell svc wifi enable; adb shell svc data enable; sleep 2; done
adb logcat -d -s AlarmTest AlarmVoice AlarmSound AlarmService ClassAlarm AndroidRuntime:E | cut -c1-900 | tail -120
rm -rf shots; adb pull /data/data/$P/files/shots shots
for f in shots/*; do case $f in *.png) ffmpeg -v error -y -i $f -vf scale=540:-1 -q:v 4 x.jpg; e=jpg;; *.wav) ffmpeg -v error -y -i $f -ac 1 -c:a libopus -b:a 32k x.ogg; e=ogg;; *) cp $f x.jpg; e=jpg;; esac
  echo "FILE-BEGIN $(basename ${f%.*}).$e"; base64 -w 3000 x.$e | sed 's/^/V:/'; echo FILE-END; done
kill $S; exit $R

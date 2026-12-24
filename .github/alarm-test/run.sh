#!/bin/bash
P=com.tqii.liveclass; R=0
t() { adb shell am instrument -w -e class $P.AlarmTest#$1 $P.test/androidx.test.runner.AndroidJUnitRunner | tee r.txt; grep -q "^OK (" r.txt || { echo "FAILED $1"; R=1; }; }
python3 .github/alarm-test/server.py > /dev/null 2>&1 & S=$!; sleep 1
adb root; sleep 3; adb wait-for-device; adb logcat -G 8M; adb logcat -c
[ "$1" = restart ] || for x in a1_data a2_pages a3_hand a4_busy a5_locked a6_join; do t $x; adb shell input keyevent 224; adb shell wm dismiss-keyguard; adb shell svc wifi enable; adb shell svc data enable; sleep 2; done
adb logcat -d -s AlarmTest AlarmVoice AlarmSound AlarmService ClassAlarm AndroidRuntime:E | cut -c1-900 | tail -120
rm -rf shots; adb pull /data/data/$P/files/shots shots; mkdir -p shots
ring() { # waits until the closed app rings
  for i in $(seq 1 $1); do adb shell dumpsys audio | grep USAGE_ALARM | grep -q state:started && { echo "$2: RINGS after $((i*2)) s, pid $(adb shell pidof $P)"; adb shell dumpsys activity activities | grep ResumedActivity | head -2; sleep 5; adb exec-out screencap -p > shots/$2.png; adb shell am force-stop $P; return; }; sleep 2; done
  echo "FAILED $2 never rang"; adb shell dumpsys alarm | grep -A4 liveclass | head -40; adb shell date; adb logcat -d | grep -iE "tqii|ClassAlarm|AlarmS|AlarmVoice|AndroidRuntime|MediaPlayer|AudioFocus|ringtone" | tail -70 | cut -c1-260 | sed "s/^/LOG /"; adb shell dumpsys audio | grep -iE "alarm|USAGE" | head -20 | sed "s/^/LOG /"; R=1; }
[ "$1" = restart ] || { t b_seed; adb shell am kill $P; sleep 1; echo "closed, pid: $(adb shell pidof $P)"; adb shell input keyevent 223; ring 60 12-closed; }
t c_seed; sleep 15; echo "before restart: $(adb shell dumpsys package $P | grep -m1 -o "stopped=[a-z]*")"; adb shell sync; adb reboot; adb wait-for-device; until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done; adb root; sleep 5; adb wait-for-device
sleep 25; echo "opened after restart: $(adb shell dumpsys package $P | grep -m1 -o "stopped=[a-z]*")"; echo "after restart: $(adb shell date) $(adb shell dumpsys alarm | grep -c 'ALARM_NOW')"; ring 160 13-restart
for f in shots/*; do case $f in *.png) ffmpeg -v error -y -i $f -vf scale=540:-1 -q:v 4 x.jpg; e=jpg;; *.wav) ffmpeg -v error -y -i $f -ac 1 -c:a libopus -b:a 32k x.ogg; e=ogg;; *) cp $f x.jpg; e=jpg;; esac
  echo "FILE-BEGIN $(basename ${f%.*}).$e"; base64 -w 3000 x.$e | sed 's/^/V:/'; echo FILE-END; done
kill $S; exit $R

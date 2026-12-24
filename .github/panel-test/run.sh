#!/bin/bash
P=com.tqii.liveclass.admin; R=0
python3 .github/panel-test/server.py > srv.txt 2>&1 & S=$!; sleep 1
adb root; sleep 3; adb wait-for-device; adb logcat -c
adb shell am instrument -w -e class com.tqii.liveclass.PanelTest $P.test/androidx.test.runner.AndroidJUnitRunner | tee r.txt; grep -q "^OK (" r.txt || R=1
adb logcat -d -s PanelTest AndroidRuntime:E | cut -c1-500 | tail -60; grep -vE "heartbeat|app_inbox" srv.txt | sort | uniq -c | head -30
rm -rf shots; adb pull /data/data/$P/files/shots shots >/dev/null
for f in shots/*.jpg; do echo "FILE-BEGIN $(basename $f)"; base64 -w 3000 $f | sed 's/^/V:/'; echo FILE-END; done
kill $S; exit $R

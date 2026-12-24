#!/bin/bash
P=com.tqii.liveclass; R=0
python3 .github/book-test/server.py > srv.txt 2>&1 & S=$!; sleep 1
adb root; sleep 3; adb wait-for-device; adb logcat -G 8M; adb logcat -c
for t in allBooks inClass; do adb shell am instrument -w -e class $P.BookTest#$t $P.test/androidx.test.runner.AndroidJUnitRunner | tee r.txt; grep -q "^OK (" r.txt || R=1; done
adb logcat -d -s BookTest Book Call AndroidRuntime:E DEBUG:F | cut -c1-400 | tail -120; sort srv.txt | uniq -c | head -30
rm -rf shots; adb pull /data/data/$P/files/shots shots >/dev/null
for f in shots/*.jpg; do echo "FILE-BEGIN $(basename $f)"; base64 -w 3000 $f | sed 's/^/V:/'; echo FILE-END; done
kill $S; exit $R


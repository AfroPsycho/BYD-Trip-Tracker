P=io.github.afropsycho.bydtriptracker
mkdir -p out
adb root; sleep 3; adb wait-for-device
adb shell wm size 1920x1080; adb shell wm density 240; sleep 2
shot() { adb exec-out screencap -p > out/$1.png; convert out/$1.png -resize 960x -quality 60 out/$1.jpg; echo "IMG $1 $(base64 -w0 out/$1.jpg)"; }
at() { adb shell input tap $1 $2; sleep ${3:-2}; }
adb emu geo fix 32.8000 39.9000 900
adb install -g "$(ls old/*/*.apk)" && echo OLD-INSTALLED
adb shell am start -n $P/.MainActivity; sleep 12; shot 01-old
adb install -r -g "$(ls new/*/*.apk)" && echo NEW-INSTALLED-OVER-OLD
sleep 6; adb shell dumpsys activity services $P | grep -i "ServiceRecord" 
adb shell am start -n $P/.MainActivity; sleep 8; adb emu geo fix 32.8001 39.9001 900; sleep 2; at 55 1030 4; shot 02-live
at 100 142 15; shot 03-map
at 1300 400 6; shot 04-place
at 100 592; shot 13-settings
for i in 1 2 3; do adb shell input swipe 1000 900 1000 250 400; sleep 1; shot 13-settings-$i; done
at 100 502; shot 14-diag
at 100 232; shot 15-trips
adb shell settings list secure | grep -i speed
# the head unit loses power while guidance runs
adb shell appops set $P SYSTEM_ALERT_WINDOW allow
adb shell am force-stop $P
cat > g.xml <<'X'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
<string name="stops">[{"n":"Deneme durak","d":"","la":39.91,"lo":32.81},{"n":"Deneme hedef","d":"","la":39.93,"lo":32.85}]</string>
<int name="done" value="1" />
<long name="at" value="NOW" />
</map>
X
sed -i "s/NOW/$(adb shell date +%s | tr -d '\r')000/" g.xml
O=$(adb shell stat -c %u /data/data/$P | tr -d '\r'); adb push g.xml /data/data/$P/shared_prefs/guidance.xml; adb shell chown $O:$O /data/data/$P/shared_prefs/guidance.xml; adb shell chmod 660 /data/data/$P/shared_prefs/guidance.xml
adb shell cat /data/data/$P/shared_prefs/guidance.xml; echo
adb shell input keyevent HOME
adb shell am broadcast -a android.intent.action.BOOT_COMPLETED -n $P/.recorder.BootReceiver; sleep 14; shot 16-window
adb emu geo fix 32.8002 39.9002 900; sleep 3
at 1390 720 14; shot 17-after-start
adb shell cat /data/data/$P/shared_prefs/starts.xml; echo
adb shell cat /data/data/$P/shared_prefs/places.xml | sed 's/&quot;/"/g' | head -c 1500; echo
adb logcat -d > out/logcat.txt
grep -E "AndroidRuntime|FATAL|SQLite.*Exception|IllegalState.*Migration" out/logcat.txt | grep -v "Using default\|Leaving lock\|Calling main\|START com\|VM exiting\|Shutting" | head -60
adb logcat -d -b crash | head -80
exit 0

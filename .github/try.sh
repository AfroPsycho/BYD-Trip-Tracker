P=io.github.afropsycho.bydtriptracker
mkdir -p out
adb root; sleep 3; adb wait-for-device
adb shell wm size 1920x1080; adb shell wm density 240; sleep 2
shot() { adb exec-out screencap -p > out/$1.png; convert out/$1.png -resize 960x -quality 60 out/$1.jpg; echo "IMG $1 $(base64 -w0 out/$1.jpg)"; }
at() { adb shell input tap $1 $2; sleep ${3:-2}; }
adb emu geo fix 32.8000 39.9000 900
adb install -g "$(ls old/*/*.apk)" && echo OLD-INSTALLED
adb shell am start -n $P/.MainActivity; sleep 8
at 578 654 3
for i in 1 2 3 4 5 6 7 8 9 10; do adb emu geo fix 32.80$((10+i*3)) 39.90$((10+i*2)) 90$((i%10)); sleep 1.5; done; shot 01-old
at 578 560 3; shot 01-old-end
at 100 268 3; shot 01-old-trips
adb install -r -g "$(ls new/*/*.apk)" && echo NEW-INSTALLED-OVER-OLD
sleep 6; adb shell dumpsys activity services $P | grep -i "ServiceRecord"
adb shell am start -n $P/.MainActivity; sleep 8; at 52 960 5; shot 02-live
at 100 268 3; shot 02-trips; at 700 250 6; shot 02-detail
at 100 180 20; shot 03-map
at 1300 400 6; at 500 522 2; shot 04-naming
at 500 520 1; adb shell input text Yazlik; sleep 1; adb shell input keyevent 111; sleep 1; shot 05-named
at 645 620 2; shot 06-saved
at 500 336 3; shot 07-one-stop
at 1500 700 6; at 500 242 3; shot 08-two-stops
at 645 940 16; shot 09-guiding
at 350 660 3; shot 10-a; at 350 740 3; shot 10-b
at 100 628; for i in 1 2 3; do adb shell input swipe 1000 900 1000 250 400; sleep 1; done; shot 13-settings
at 100 538 2; shot 14-diag
adb logcat -d | grep -iE "Mbgl|maplibre" | cut -c1-300 | sort -k6 | uniq -c -f5 | tail -40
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
at 1388 620 16; shot 17-after-start
adb shell cat /data/data/$P/shared_prefs/starts.xml; echo
adb shell cat /data/data/$P/shared_prefs/places.xml | sed 's/&quot;/"/g' | head -c 1500; echo
adb logcat -d > out/logcat.txt
grep -E "AndroidRuntime|FATAL|SQLite.*Exception|IllegalState.*Migration" out/logcat.txt | grep -v "Using default\|Leaving lock\|Calling main\|START com\|VM exiting\|Shutting" | head -60
adb logcat -d -b crash | head -80
exit 0

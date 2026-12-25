P=io.github.afropsycho.bydtriptracker
mkdir -p out
adb root; sleep 3; adb wait-for-device
adb shell wm size 1920x1080; adb shell wm density 240; sleep 2
shot() { adb exec-out screencap -p > out/$1.png; }
tap() { # by text, optional index
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml out/u.xml >/dev/null
  xy=$(python3 - "$1" "${2:-0}" <<'P'
import sys,re
s=open('out/u.xml',encoding='utf8').read()
m=[x for x in re.findall(r'text="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',s) if x[0]==sys.argv[1]]
if m:
    _,a,b,c,d=m[int(sys.argv[2])]; print((int(a)+int(c))//2,(int(b)+int(d))//2)
P
)
  echo "tap $1 -> $xy"; [ -n "$xy" ] && adb shell input tap $xy; sleep 3; }
adb emu geo fix 32.8000 39.9000 900
adb install -g "$(ls old/*/*.apk)" && echo OLD-INSTALLED
adb shell am start -n $P/.MainActivity; sleep 12; shot 01-old
adb install -r -g "$(ls new/*/*.apk)" && echo NEW-INSTALLED-OVER-OLD
sleep 6; adb shell dumpsys activity services $P | grep -i "ServiceRecord" 
adb shell am start -n $P/.MainActivity; sleep 8; adb emu geo fix 32.8001 39.9001 900; sleep 2; tap TR; sleep 4; shot 02-live
tap Harita; sleep 15; shot 03-map
adb shell input tap 1300 400; sleep 5; shot 04-place
tap "Adla kaydet"; tap "Yerin adı"; adb shell input text "Yazlik"; sleep 1; shot 05-name; tap Kaydet; shot 06-saved
tap "Durak olarak ekle"; shot 07-stops
adb shell input tap 1500 700; sleep 5; tap "Durak olarak ekle"; shot 08-two-stops
tap "↓"; shot 09-swapped
tap Başlat; sleep 12; shot 10-guiding
tap Duraklar; shot 11-edit; tap "İptal et"
tap "Durağı atla"; sleep 8; shot 12-skipped
tap Ayarlar; shot 13-settings
for i in 1 2 3; do adb shell input swipe 1000 900 1000 250 400; sleep 1; shot 13-settings-$i; done
tap Teşhis; shot 14-diag
tap Yolculuklarım; shot 15-trips
adb shell settings list secure | grep -i speed
# the head unit loses power while guidance runs
adb shell appops set $P SYSTEM_ALERT_WINDOW allow
adb shell am force-stop $P; adb shell cat /data/data/$P/shared_prefs/guidance.xml; echo
adb shell input keyevent HOME
adb shell am broadcast -a android.intent.action.BOOT_COMPLETED -n $P/.recorder.BootReceiver; sleep 14; shot 16-window
adb emu geo fix 32.8002 39.9002 900; sleep 3
tap Başlat; sleep 10; shot 17-after-start
tap Ayarlar; shot 18-starts
adb shell cat /data/data/$P/shared_prefs/starts.xml; echo
adb shell cat /data/data/$P/shared_prefs/places.xml | sed 's/&quot;/"/g' | head -c 1500; echo
adb logcat -d > out/logcat.txt
grep -E "AndroidRuntime|FATAL|SQLite.*Exception|IllegalState.*Migration" out/logcat.txt | grep -v "Calling main\|START com\|VM exiting\|Shutting" | head -60
adb logcat -d -b crash | head -80
exit 0

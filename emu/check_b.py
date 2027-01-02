"""B: the windows, a trip with video, and a place from the bot, all with invented data."""
import json, urllib.request
from PIL import Image, ImageOps
exec(open("emu/helpers.py").read().replace('"out/report.txt", "w"', '"out/report.txt", "a"'))
W, H = 1920, 1080

from PIL import Image,ImageOps
def ocr(png):
    im=Image.open(png).convert("RGB"); W,H=im.size
    out=[]
    # bright and coloured writing on dark, made black on white; the largest channel keeps green as bright as white
    r,g,b=im.split(); from PIL import ImageChops
    m=ImageOps.invert(ImageChops.lighter(ImageChops.lighter(r,g),b)).resize((W*2,H*2)); m.save("/tmp/ocr.png")
    for l in subprocess.run(["tesseract","/tmp/ocr.png","-","-l","tur+eng","--psm","11","tsv"],capture_output=True,text=True).stdout.splitlines()[1:]:
        c=l.split("\t")
        if len(c)>11 and c[11].strip() and float(c[10])>30: out.append((tuple(c[1:5]),c[11].strip(),*[int(v)//2 for v in c[6:10]]))
    return out

FOLD = str.maketrans("ıİşŞğĞçÇöÖüÜI", "iissggccoouui")

def fold(t): return t.translate(FOLD).lower()

def has(w, *all_of): return all(fold(k) in fold(w) for k in all_of)

def see(name):
    """Takes a picture and returns its words as one text."""
    shot(name); return " ".join(w[1] for w in ocr(f"out/{name}.png"))

def press(label, name="tmp", last=True):
    """Taps the words on the picture, whatever window they are in."""
    shot(name); ws = ocr(f"out/{name}.png"); want = label.split(); hits = []
    for i in range(len(ws) - len(want) + 1):
        if all(fold(ws[i + k][1].strip(".,:|")) == fold(want[k]) for k in range(len(want))): hits.append((ws[i], ws[i + len(want) - 1]))
    if not hits: return False
    a, b = hits[-1 if last else 0]
    sh(f"input tap {(a[2] + b[2] + b[4]) // 2} {(a[3] + b[3] + b[5]) // 2}"); return True

def either(label):
    return tap(label) or press(label)

def gps(la, lo, kmh, brg=0):
    adb("emu", "geo", "fix", f"{lo:.6f}", f"{la:.6f}", "900", "9", f"{kmh / 1.852:.1f}")

def bot(path, **j):
    return json.load(urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:8081" + path, data=json.dumps(j).encode()), timeout=20))

def said(): return [m.get("text", "") for m in bot("/sent")]

def safe(name, f):
    try: f()
    except Exception as e: say(False, f"{name}: script stopped: {type(e).__name__} {e}")
    c = crashes()
    if c: say(False, f"{name}: crash"); note("\n".join(c[:30])); adb("logcat", "-c")

adb("root"); time.sleep(3); adb("wait-for-device")
sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0; svc power stayon true")
# The emulator trusts the invented bot.
h = subprocess.run("openssl x509 -subject_hash_old -noout -in ca/cert.pem", shell=True, capture_output=True, text=True).stdout.strip()
adb("push", "ca/cert.pem", "/data/local/tmp/cert.pem")
note(sh(f"S=/system/etc/security/cacerts; mkdir -p /data/local/tmp/cc; cp $S/* /data/local/tmp/cc/; mount -t tmpfs tmpfs $S; cp /data/local/tmp/cc/* $S/; cp /data/local/tmp/cert.pem $S/{h}.0; chown root:root $S/*; chmod 644 $S/*; chcon u:object_r:system_file:s0 $S $S/*; ls $S | wc -l"))
sh("setenforce 0")  # files that come from outside carry the wrong label
adb("logcat", "-c")
adb("uninstall", PKG)
apk, r = install("new"); say("Success" in r, "installs: " + os.path.basename(apk))
sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow")
L0, N0 = 39.9208, 32.8541
gps(L0, N0, 0); start()
d, _, v = count()
now = int(time.time() * 1000)
# One trip long ago, and one with video that ended an hour ago here.
drive(d, 0, now - 3 * 86400000, 20, L0, N0, 60, 50, 80, 180)
def video_trip():
    c = d.cursor(); t0 = now - 3600000 - 150000
    c.execute("INSERT INTO journeys(name,createdMs) VALUES(NULL,?)", (t0,)); j = c.lastrowid
    pts = []; la = L0 - 0.0165; dist = 0.0
    for i in range(0, 150):
        v_ = 50.0 if 5 < i < 145 else 20.0
        la += v_ / 3.6 / 111195; dist += v_ / 3.6
        pts.append((t0 + i * 1000, la, N0, 900 + 10 * math.sin(i / 20), v_, 0.0, 4.0, dist, 70 - i * 0.01, i * 3.0, i * 0.5, i * 0.6, 12.0 if i % 20 < 15 else -8.0, 500000 + i * 1000, 9))
    cols = dict(journeyId=j, startMs=t0, endMs=pts[-1][0], open=0, distanceM=dist, durationMs=149000, movingMs=149000, maxSpeedKmh=50, ascentM=10, descentM=10, startLat=pts[0][1], startLon=N0, endLat=la, endLon=N0,
                electricWh=447, fuelMl=74, regenWh=89, maxPowerKw=12, batteryFromPct=70, batteryToPct=68.5, rangeFromKm=80, rangeToKm=78, fuelFromPct=60, fuelToPct=60, source="emulator")
    c.execute(f"INSERT INTO segments({','.join(cols)}) VALUES({','.join('?' * len(cols))})", list(cols.values())); s = c.lastrowid
    c.executemany("INSERT INTO samples(segmentId,tMs,lat,lon,altM,speedKmh,headingDeg,accuracyM,distM,batteryPct,electricWh,fuelMl,regenWh,powerKw,upMs,boot) VALUES(%d,%s)" % (s, ",".join("?" * 15)), pts)
    return j, t0, la
J, T0, END = video_trip()
d.commit(); d.execute("PRAGMA wal_checkpoint(TRUNCATE)"); d.close()
base = f"/data/data/{PKG}/databases/trips.db"; own = sh(f"stat -c %U:%G {base}")
sh(f"rm -f {base}-wal {base}-shm"); adb("push", "/tmp/trips.db", base); sh(f"chown {own} {base}; restorecon -R /data/data/{PKG}/databases")
# Three files: 0-60 s, 60-120 s, then nothing, and a flagged one from sentry. A clock runs in each of them.
ROOT = sh(f"ls -d /sdcard/Android/data/{PKG}/files/* 2>/dev/null"); note("folders: " + ROOT.replace("\n", " "))
ROOT = f"/sdcard/Android/data/{PKG}/files/video"; sh(f"mkdir -p {ROOT}")
fd = "fontfile=/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
def film(name, secs, first):
    parts = [("ON", "darkred", "0:0"), ("ARKA", "darkgreen", "960:0"), ("SOL", "navy", "0:720"), ("SAG", "purple", "960:720")]
    f = "color=black:s=1920x1440:r=10[b0];" + "".join(
        f"color={c}:s=960x720:r=10,drawtext={fd}:text='{n}':fontsize=110:fontcolor=white:x=(w-tw)/2:y=180,drawtext={fd}:text='%{{eif\\:t+{first}\\:d}} sn':fontsize=130:fontcolor=white:x=(w-tw)/2:y=380[c{i}];[b{i}][c{i}]overlay={p}:shortest=0[b{i + 1}];" for i, (n, c, p) in enumerate(parts))
    r = subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-filter_complex", f.rstrip(";"), "-map", "[b4]", "-t", str(secs), "-c:v", "libx264", "-profile:v", "baseline", "-pix_fmt", "yuv420p", "-g", "10", "-b:v", "3M", "/tmp/f.mp4"], capture_output=True, text=True)
    if r.returncode: note("ffmpeg: " + r.stderr[-400:])
    adb("push", "/tmp/f.mp4", f"{ROOT}/{name}")
film(f"v_9_500000_560000_{T0}_d_none.mp4", 60, 0)
film(f"v_9_560000_620000_{T0 + 60000}_d_none.mp4", 60, 60)
open("/tmp/bad.mp4", "wb").write(os.urandom(3_000_000)); adb("push", "/tmp/bad.mp4", f"{ROOT}/v_9_620000_635000_{T0 + 120000}_d_none.mp4")
film(f"v_9_900000_930000_{T0 + 400000}_f_motion.mp4", 30, 0)
uid = sh(f"stat -c %u /data/data/{PKG}"); sh(f"chown -R {uid}:ext_data_rw {ROOT}; chmod -R 770 {ROOT}"); note(sh(f"ls -l {ROOT}"))
start()

def find(label, pages=14):
    for _ in range(pages):
        x = tree()
        if f'text="{label}"' in x: return x
        sh("input swipe 1100 850 1100 350 400"); time.sleep(1)
    return None

def home():
    sh(f"am force-stop {PKG}"); start()

def b3():
    sh(f"am start -n {PKG}/.MainActivity --el journey {J}"); time.sleep(10)
    x = tree(); shot("30_detail"); t = " | ".join(texts(x)); note(t[:1800])
    say(tap("Aralık"), "B3 range can be chosen"); time.sleep(2); t = " | ".join(texts(tree())); shot("31_range"); say("Seçili" in t, "B3 range shows before, chosen, after"); tap("İmleç"); time.sleep(1)
    say("Sürüş puanı" in t or "Mesafe" in t and "Oynat" in t, "B3 the trip opens"); say("Bu yolculuğun videosu" in t or bool(find_right("Bu yolculuğun videosu")), "B3 the trip knows its video")

def find_right(label, pages=10):
    for _ in range(pages):
        x = tree()
        if f'text="{label}"' in x: return x
        sh("input swipe 1700 900 1700 400 400"); time.sleep(1)
    return None

def b4():
    x = find_right("Videoyu izle"); say(bool(x), "B4 button to watch")
    if not x: return
    tap("Videoyu izle", x); time.sleep(6); tap("Durdur"); time.sleep(2); note(" | ".join(texts(tree()))[:600]); see("32_watch")
    m = re.search(r'class="android.widget.SeekBar"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tree())
    if m:
        a, b, c, e = map(int, m.groups())
        for part, name in ((0.2, "33_at20"), (0.6, "34_at60"), (0.85, "35_broken"), (0.96, "35_none")):
            sh(f"input tap {int(a + 24 + (c - a - 48) * part)} {(b + e) // 2}"); time.sleep(5); w = see(name); want = int(149 * part); s = re.findall(r"(\d+) ?sn", w); note(f"cursor about {want} s, the film shows {s}")
            if part == 0.85: say(has(w, "açılamadı"), "B4 says that a broken film cannot be opened")
            elif part < 0.9: say(any(abs(int(k) - want) <= 3 for k in s), f"B4 film and cursor agree at {want} s")
            else: say("Kayıt yok" in w or not s, "B4 says so where there is no film")
        sh(f"input tap {int(a + 24 + (c - a - 48) * 0.2)} {(b + e) // 2}"); time.sleep(4)
    else: say(False, "B4 slider not found")
    for k, n in (("Ön", "front"), ("Arka", "rear"), ("Sol", "left"), ("Sağ", "right"), ("Balık gözü", "fisheye")):
        o = tap(k); time.sleep(3); w = see("36_cam_" + n); say(o, "B4 camera " + k); note(w[:200])
    tap("Balık gözü"); tap("Hepsi"); time.sleep(1)
    o = tap("Harita", last=True); time.sleep(3); see("37_no_map"); say(o, "B4 map can be switched off"); tap("Harita", last=True); time.sleep(2)
    o = tap("Video", last=True); time.sleep(3); see("38_no_video"); say(o, "B4 picture can be switched off"); tap("Video", last=True); time.sleep(2)
    o = tap("10×"); tap("Oynat"); time.sleep(6); see("39_plays"); say(alive(), "B4 plays"); tap("Durdur")

def export():
    sh(f"am start -n {PKG}/.MainActivity --el journey {J}"); time.sleep(1); home(); sh(f"am start -n {PKG}/.MainActivity --el journey {J}"); time.sleep(8)
    x = find_right("Videoyu dışa aktar"); say(bool(x), "B4 export is offered")
    if not x: shot("40_no_export"); return
    tap("Videoyu dışa aktar", x); time.sleep(4); shot("40_export"); x = tree(); t = " | ".join(texts(x)); note(t[:900])
    tap("Başlat", x, last=True)
    for i in range(50):
        time.sleep(6); t = " | ".join(texts(tree()))
        m = re.search(r"(Kaydedildi: [^|]*|Dışa aktarılamadı[^|]*|Yeterli boş[^|]*|iptal edildi[^|]*)", t)
        if i == 2: shot("41_export_runs")
        if m: break
    shot("42_export_done"); note(m.group(1) if m else "no end seen: " + t[:500])
    say(bool(m and m.group(1).startswith("Kaydedildi")), "B4 export ends well")
    say("okunamadı" in t, "B4 export says that a broken film was left out"); note(" | ".join(x for x in t.split(" | ") if "okunamadı" in x))
    f = sh("ls -t /sdcard/Movies/*/*.mp4 2>/dev/null | head -1")
    if f.startswith("/sdcard"):
        adb("pull", f, "/tmp/e.mp4"); note(subprocess.run("ffprobe -v error -show_entries stream=codec_name,width,height,duration,nb_frames -of csv /tmp/e.mp4; ls -l /tmp/e.mp4 | cut -d' ' -f5", shell=True, capture_output=True, text=True).stdout)
        for s in (2, 40): subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-ss", str(s), "-i", "/tmp/e.mp4", "-frames:v", "1", "-vf", "scale=1280:-2", f"out/43_film_{s}.png"])

def b_video_page():
    home(); tap("Video"); time.sleep(4); shot("44_video_list"); t = " | ".join(texts(tree())); note(t[:500]); say("Sürüşler (1)" in t and "Sentry (1)" in t, "B4 list: one drive, one sentry film")
    tap("Sentry (1)"); time.sleep(2); shot("45_sentry_list")

def b1():
    home(); tap("Bu Yolculuk"); time.sleep(2); gps(END, N0, 0); time.sleep(3)
    say(tap("Yolculuğu şimdi başlat"), "B1 a drive begins by hand"); la = END
    for i in range(45):
        la += 14 / 111195; gps(la, N0, 50); time.sleep(0.9)
    shot("50_driving"); note(" | ".join(texts(tree()))[:500])
    for _ in range(3): gps(la, N0, 0); time.sleep(1)
    say(tap("Yolculuğu bitir"), "B1 and ends by hand"); time.sleep(7); w = see("51_end"); note(w[:500])
    say(has(w, "bitti", "Detaylar"), "B1 the window with the numbers"); say(has(w, "Öncekiyle"), "B1 offers to merge with the drive before")
    press("Öncekiyle birleştir"); time.sleep(2); w = see("52_ask"); say(has(w, "Evet"), "B1 asks before merging"); press("Evet"); time.sleep(5); w = see("53_merged"); say(has(w, "Birleştirilmiş", "Ayır"), "B1 merged")
    press("Ayır"); time.sleep(2); press("Evet"); time.sleep(5); w = see("54_split"); say(has(w, "Öncekiyle"), "B1 split again")
    press("Detaylar"); time.sleep(7); w = see("55_details"); say(has(w, "Oynat"), "B1 details open the trip")
    # The notification and the window together; the window must go by itself after a minute: seen in the code, not waited for.

def b2():
    home(); tap("Ayarlar"); time.sleep(2); x = find("Eşleştirme kodu"); say(bool(x), "B2 the bot's settings")
    if not x: return
    bot("/text", text="/arac"); code = re.search(r"kodu: (\S+)", said()[-1]).group(1)
    tap("Bot adresi", x); time.sleep(1); sh("input text 10.0.2.2:8443"); time.sleep(1); sh("input keyevent 111"); time.sleep(1)
    x = tree(); tap("Eşleştirme kodu", x); time.sleep(1); sh(f"input text {code}"); time.sleep(1); sh("input keyevent 111"); time.sleep(1); shot("60_pair"); tap("Eşleştir"); time.sleep(8)
    t = " | ".join(texts(tree())); shot("61_paired"); say("Bota bağlı" in t, "B2 pairs with the real bot code"); note(said()[-1])
    if "Bota bağlı" not in t: note(t[-500:]); return
    bot("/press", data="invite"); inv = re.search(r"start=(\w+)", said()[-1]).group(1)
    bot("/text", **{"from": 21, "name": "Misafir", "text": "/start " + inv}); bot("/press", data="admit:21")
    sh("input keyevent 3"); time.sleep(2)
    bot("/text", **{"from": 21, "text": "39.9350, 32.8600"}); time.sleep(18); w = see("62_incoming"); note(w[:400])
    say(has(w, "Telegram", "Misafir"), "B2 the window comes over the home screen and names the sender"); say(any("onay bekleniyor" in s for s in said()), "B2 the sender hears that it arrived")
    press("Başlat"); time.sleep(20); w = see("63_guides"); note(w[:400]); say(any("Yol tarifi başladı" in s for s in said()), "B2 the sender hears that it started"); say((has(w, "Kalan") or has(w, "Varış")), "B2 guidance is on the screen")
    bot("/text", text="39.9100, 32.8400\n39.9000, 32.8500"); 
    for _ in range(30):
        time.sleep(1)
        if any("onay bekleniyor" in t for t in said()[-1:]): break
    time.sleep(4); shot("64_second"); sh("input tap 1160 680"); time.sleep(12)
    w = " ".join(x[1] for x in ocr("out/64_second.png")); note(w[:400]); say(has(w, "yerine"), "B2 a second one says what it replaces, with its stops"); note(said()[-1]); say(any("iptal edildi" in s for s in said()), "B2 a no reaches the sender"); w = see("65_after_no"); say((has(w, "Kalan") or has(w, "Varış")), "B2 the first route goes on")
    bot("/text", text="/konum"); time.sleep(14); note(str(said()[-2:])); say(any(m.get("method") == "sendLocation" for m in bot("/sent")), "B2 the car tells where it is")
    bot("/text", text="/durum"); note(said()[-1]); bot("/text", text="/yolculuk"); note(said()[-1])
    bot("/text", text="Yeni konum kaydet:\nKonum adı: Spor\nKonum linki: 39.9300, 32.8500"); time.sleep(14); sh(f"am start -n {PKG}/.MainActivity --ez map true"); time.sleep(3); tap("Bitir"); time.sleep(4); w = " ".join(texts(tree())); shot("66_places"); say(has(w, "Spor"), "B2 a place saved in Telegram is in the car")

for name, f in (("B3", b3), ("B4", b4), ("B4 list", b_video_page), ("B4 export", export), ("B1", b1), ("B2", b2)):
    note("== " + name); safe(name, f)
open("out/logcat.txt", "w").write("\n".join(l for l in adb("logcat", "-d").splitlines() if "bydtrip" in l.lower() or " E " in l)[-400000:])
if os.path.exists("out/tmp.png"): os.remove("out/tmp.png")
note(f"{bad} failed"); sys.exit(1 if bad else 0)

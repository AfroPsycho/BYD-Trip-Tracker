"""Installs the version before, gives it invented drives, updates it and walks through every page."""
import math, os, re, sqlite3, subprocess, sys, time, glob

PKG = "io.github.afropsycho.bydtriptracker"
os.makedirs("out", exist_ok=True)
report = open("out/report.txt", "w")
bad = 0

def say(ok, text):
    global bad
    bad += not ok
    line = ("OK   " if ok else "FAIL ") + text
    print(line, flush=True); report.write(line + "\n"); report.flush()

def note(text):
    print("     " + text, flush=True); report.write("     " + text + "\n"); report.flush()

def adb(*a, t=120):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, timeout=t, errors="replace")
    return (r.stdout + r.stderr).strip()

def sh(c, t=120): return adb("shell", c, t=t)

def shot(name):
    with open(f"out/{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)

def tree():
    for _ in range(4):
        sh("uiautomator dump /sdcard/u.xml")
        x = sh("cat /sdcard/u.xml")
        if "<hierarchy" in x: return x
        time.sleep(1)
    return ""

def texts(x): return [t for t in re.findall(r' text="([^"]+)"', x)]

def tap(label, x=None, last=False):
    x = x or tree()
    m = re.findall(r'text="%s"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(label), x)
    if not m: return False
    a, b, c, d = map(int, m[-1 if last else 0])
    sh(f"input tap {(a + c) // 2} {(b + d) // 2}")
    return True

def crashes(): return [l for l in adb("logcat", "-d", "-b", "crash").splitlines() if l.strip()]

def alive(): return bool(sh(f"pidof {PKG}"))

def install(d):
    apk = [f for f in glob.glob(f"{d}/**/*.apk", recursive=True) if os.path.isfile(f)][0]
    r = adb("install", "-r", "-g", apk, t=400)
    return apk, r

def start():
    sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(8)
    tap("TR"); time.sleep(2)

def drive(db, j, t0, minutes, lat, lon, brg, kmh, pct, wh_km, same=None):
    c = db.cursor()
    if same is None:
        c.execute("INSERT INTO journeys(name,createdMs) VALUES(NULL,?)", (t0,)); j = c.lastrowid
    n = minutes * 60
    pts, dist, e, r, p = [], 0.0, 0.0, 0.0, pct
    la, lo = lat, lon
    for i in range(0, n, 2):
        v = kmh * (0.75 + 0.25 * math.sin(i / 40)) if 20 < i < n - 20 else 5.0
        if i % 300 in range(140, 160): v = 0.0
        if i == n // 2: v = 2.0
        step = v / 3.6 * 2
        b = math.radians(brg + 25 * math.sin(i / 90))
        la += step * math.cos(b) / 111320; lo += step * math.sin(b) / (111320 * math.cos(math.radians(la)))
        dist += step; kw = v * 0.18 - (8 if i % 120 > 100 and v > 0 else 0)
        if kw > 0: e += kw / 1.8
        else: r += -kw / 1.8
        pts.append((t0 + i * 1000, la, lo, 50 + 20 * math.sin(i / 200), v, math.degrees(b) % 360, 4.0, dist, p - (e - r) / 183, e, 0.0, r, kw))
    last = pts[-1]
    cols = dict(journeyId=j, startMs=t0, endMs=last[0], open=0, distanceM=dist, durationMs=last[0] - t0, movingMs=last[0] - t0 - 40000,
                maxSpeedKmh=max(x[4] for x in pts), ascentM=60, descentM=40, startLat=lat, startLon=lon, endLat=la, endLon=lo,
                electricWh=e, fuelMl=0, regenWh=r, maxPowerKw=max(x[12] for x in pts), batteryFromPct=pct, batteryToPct=last[8],
                rangeFromKm=80, rangeToKm=70, fuelFromPct=60, fuelToPct=60, source="emulator")
    q = ",".join(cols)
    c.execute(f"INSERT INTO segments({q}) VALUES({','.join('?' * len(cols))})", list(cols.values())); s = c.lastrowid
    c.executemany("INSERT INTO samples(segmentId,tMs,lat,lon,altM,speedKmh,headingDeg,accuracyM,distM,batteryPct,electricWh,fuelMl,regenWh,powerKw) "
                  "VALUES(%d,?,?,?,?,?,?,?,?,?,?,?,?,?)" % s, pts)
    return last[0], la, lo, last[8]

def pull():
    for s in ("", "-wal", "-shm"): adb("pull", f"/data/data/{PKG}/databases/trips.db{s}", f"/tmp/trips.db{s}")
    return sqlite3.connect("/tmp/trips.db")

def count():
    sh(f"am force-stop {PKG}")
    for s in ("", "-wal", "-shm"):
        if os.path.exists("/tmp/trips.db" + s): os.remove("/tmp/trips.db" + s)
    d = pull()
    r = [d.execute(f"SELECT COUNT(*) FROM {t}").fetchone()[0] for t in ("journeys", "segments", "samples")]
    v = d.execute("PRAGMA user_version").fetchone()[0]
    return d, r, v

adb("root"); time.sleep(3); adb("wait-for-device")
note("abi " + sh("getprop ro.product.cpu.abilist") + ", Android " + sh("getprop ro.build.version.release"))
sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0")
sh("settings put system accelerometer_rotation 0; svc power stayon true; setprop persist.sys.locale tr-TR; settings put system system_locales tr-TR")
adb("emu", "geo", "fix", "32.8541", "39.9208", "900")
adb("logcat", "-c")

apk, r = install("old"); say("Success" in r, f"old version installs: {os.path.basename(apk)} {'' if 'Success' in r else r[-300:]}")
sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow")
start(); shot("00_old_start"); say(alive(), "old version runs")
d, before, v = count(); note(f"database version {v}, rows {before}")
now = int(time.time() * 1000); day = 86400000
t, la, lo, p = drive(d, 0, now - 40 * day, 30, 39.9208, 32.8541, 60, 70, 80, 180)
t, la, lo, p = drive(d, 0, now - 8 * day, 45, 39.9208, 32.8541, 120, 90, 75, 180)
t, la, lo, p = drive(d, 0, now - 2 * day, 25, 39.9208, 32.8541, 200, 50, 70, 180)
t, la, lo, p = drive(d, 0, t + 9 * 3600000, 20, la, lo, 20, 50, p - 2, 180)
t, la, lo, p = drive(d, 0, now - 3 * 3600000, 30, 39.9208, 32.8541, 300, 60, 60, 180)
t, la, lo, p = drive(d, 0, t + 8 * 60000, 15, la, lo, 300, 60, p, 180)
d.commit(); d.execute("PRAGMA wal_checkpoint(TRUNCATE)"); d.close()
own = sh(f"stat -c %U:%G /data/data/{PKG}/databases/trips.db")
sh(f"rm -f /data/data/{PKG}/databases/trips.db-wal /data/data/{PKG}/databases/trips.db-shm")
adb("push", "/tmp/trips.db", f"/data/data/{PKG}/databases/trips.db")
sh(f"chown {own} /data/data/{PKG}/databases/trips.db; restorecon -R /data/data/{PKG}/databases")
start(); tap("Yolculuklarım"); time.sleep(3); shot("01_old_trips")
d, old, v = count(); d.close(); say(old[0] == before[0] + 6, f"old version has the invented drives: {old}")

apk, r = install("new"); say("Success" in r, f"new version installs over it: {os.path.basename(apk)} {'' if 'Success' in r else r[-300:]}")
adb("logcat", "-c"); start(); shot("02_new_start"); say(alive(), "new version runs")
c = crashes(); say(not c, "no crash at the start"); 
if c: note("\n".join(c[:40]))
time.sleep(5)
d, new, v = count(); d.close(); say(new == old, f"all drives are still there, database version {v}: {new}")
start()
for i, page in enumerate(["Bu Yolculuk", "Harita", "Yolculuklarım", "Video", "İstatistik", "Şarjlar", "Araç", "Ayarlar", "Hakkında"]):
    ok = tap(page); time.sleep(5); x = tree(); shot(f"1{i}_{['live','map','trips','video','stats','charges','car','settings','about'][i]}")
    say(ok and alive() and not crashes(), f"page {page}")
    note(" | ".join(texts(x))[:1500])
    if page == "İstatistik":
        for k in ("Günlük", "Haftalık", "Aylık"):
            ok = tap(k); time.sleep(2); shot("14_stats_" + {"Günlük": "day", "Haftalık": "week", "Aylık": "month"}[k]); say(ok, "statistics " + k); note(" | ".join(texts(tree()))[:900])

def find(label, pages=14):
    for _ in range(pages):
        x = tree()
        if f'text="{label}"' in x: return x
        sh("input swipe 1100 850 1100 350 400"); time.sleep(1)
    return None

tap("Ayarlar"); time.sleep(2)
x = find("Açık (gündüz)")
say(bool(x), "day theme can be chosen")
if x:
    tap("Açık (gündüz)", x); time.sleep(3); shot("20_light_settings")
    for p, n in (("Yolculuklarım", "trips"), ("İstatistik", "stats"), ("Harita", "map"), ("Araç", "car"), ("Video", "video")):
        tap(p); time.sleep(4); shot("21_light_" + n)
    say(alive() and not crashes(), "day theme on five pages")
tap("Ayarlar"); time.sleep(2)
adb("logcat", "-c")
x = find("Sesi dene")
say(bool(x), "voice test button")
if x:
    tap("Sesi dene", x); time.sleep(25); shot("22_voice")
    x = tree(); note(" | ".join(t for t in texts(x) if "es" in t)[:600])
    say(alive() and not crashes(), "voice test without a crash")
    log = [l for l in adb("logcat", "-d").splitlines() if re.search(r"sherpa|UnsatisfiedLink|ClassNotFound|NoSuchMethod|onnx", l, re.I)]
    note("\n".join(log[:20]))
c = crashes()
if c: note("\n".join(c[:60]))
open("out/logcat.txt", "w").write("\n".join(l for l in adb("logcat", "-d").splitlines() if "bydtrip" in l.lower() or " E " in l)[-400000:])
note(f"{bad} failed")
sys.exit(1 if bad else 0)

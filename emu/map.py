"""The map outside the app: widget, floating window, split screen and the cluster, with a stand-in for the car and invented places."""
import base64, threading, json
exec(open("emu/helpers.py").read().split("def drive(")[0])
CAR = "/data/local/tmp/car"; DATA = f"/data/data/{PKG}/shared_prefs"
LA, LO = 39.9208, 32.8541
pos = [LA, LO, 0.0]; stop = threading.Event()
def feed():
    while not stop.is_set():
        adb("emu", "geo", "fix", f"{pos[1]:.6f}", f"{pos[0]:.6f}", "900", "9", f"{pos[2] / 1.852:.1f}"); time.sleep(1)
def modes(): return [l.split(" ", 1)[1] for l in sh(f"cat {CAR}/modes.txt").splitlines() if " " in l]
def nums(): return [int(l.split()[1]) for l in modes() if l.startswith("mode")]
def frame():
    """Left, top, right, bottom of the floating window, or None."""
    w = sh("dumpsys window windows"); i = w.find("btt-floating-map")
    m = re.search(r"mFrame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]|(?<!\w)frame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", w[i:]) if i >= 0 else None
    return [int(v) for v in m.groups() if v is not None] if m else None
def cluster(name):
    sh(f"rm -f {CAR}/cluster.png; touch {CAR}/want; chmod 777 {CAR}/want"); time.sleep(2); adb("pull", f"{CAR}/cluster.png", f"out/{name}.png")
    if not os.path.exists(f"out/{name}.png"): return 0
    from PIL import Image
    return len(Image.open(f"out/{name}.png").convert("RGB").resize((480, 180)).getcolors(100000) or range(100000))
def until(f, s=30):
    for _ in range(s):
        v = f()
        if v: return v
        time.sleep(1)
    return f()
def prefs(name, **k):
    x = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n" + "".join(
        f'<boolean name="{n}" value="{str(v).lower()}" />\n' if isinstance(v, bool) else f'<string name="{n}">{v.replace(chr(34), "&quot;")}</string>\n' for n, v in k.items()) + "</map>\n"
    open("/tmp/p.xml", "w").write(x); adb("push", "/tmp/p.xml", f"{DATA}/{name}.xml"); sh(f"chown {OWN} {DATA}/{name}.xml; chmod 660 {DATA}/{name}.xml; restorecon {DATA}/{name}.xml")
def crash(name):
    c = crashes()
    if sum("FATAL EXCEPTION" in l for l in c) == sum("shell-induced crash" in l for l in c): c = []  # the test's own
    if c: say(False, f"{name}: crash"); note("\n".join(c[:40])); adb("logcat", "-b", "crash", "-c")
def part(name, f):
    note("== " + name)
    try: f()
    except Exception as e: say(False, f"{name}: script stopped: {type(e).__name__} {e}")
    crash(name)
def find(label, pages=12):
    for _ in range(pages):
        x = tree()
        if f'text="{label}"' in x: return x
        sh("input swipe 1100 850 1100 350 400"); time.sleep(1)

adb("root"); time.sleep(3); adb("wait-for-device"); sh("setenforce 0")
sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0; svc power stayon true")
apk, r = install("new"); say("Success" in r, "installs: " + os.path.basename(apk)); note(adb("install", "-r", "stub.apk"))
sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow"); sh(f"mkdir -p {CAR} {DATA}; chmod 777 {CAR}")
OWN = sh(f"stat -c %U:%G /data/data/{PKG}"); sh(f"chown {OWN} {DATA}; chmod 771 {DATA}")
# The app's ADB key is made here and trusted, as if the person had said yes.
subprocess.run("rm -f /tmp/k /tmp/k.pub; adb keygen /tmp/k; openssl pkcs8 -topk8 -nocrypt -in /tmp/k -outform DER -out /tmp/k.der; openssl rsa -in /tmp/k -pubout -outform DER -out /tmp/kp.der", shell=True, capture_output=True)
adb("push", "/tmp/k.pub", "/data/local/tmp/k.pub"); sh("cat /data/local/tmp/k.pub >> /data/misc/adb/adb_keys; chown system:shell /data/misc/adb/adb_keys; chmod 640 /data/misc/adb/adb_keys")
b = lambda p: base64.b64encode(open(p, "rb").read()).decode()
prefs("adb", allowed=True, private=b("/tmp/k.der"), public=b("/tmp/kp.der"))
places = [("home", "Ev", 39.9350, 32.8600), ("work", "İş", 39.9100, 32.8600), ("spor", "Spor", 39.9000, 32.8500), ("market", "Market", 39.9300, 32.8450)]
prefs("places", book=json.dumps({"rev": 0, "paired": False, "next": 1, "places": [{"id": i, "n": n, "la": a, "lo": o} for i, n, a, o in places], "pending": []}, ensure_ascii=False))
prefs("settings", language="tr", clusterCard=True)
adb("push", "car.jar", f"{CAR}/car.jar")
# Started from a file and cut loose, so that it stays when this shell ends.
open("/tmp/go.sh", "w").write(f"cd {CAR}; CLASSPATH={CAR}/car.jar nohup setsid app_process /system/bin FakeCar >{CAR}/out.txt 2>&1 </dev/null &\n"); adb("push", "/tmp/go.sh", f"{CAR}/go.sh")
sh(f"su 1000 sh {CAR}/go.sh"); until(lambda: "ready" in modes(), 15); say("ready" in modes(), "the stand-in for the car runs"); note(sh(f"cat {CAR}/out.txt")[-600:]); note(sh("service list | grep -i autocontainer"))
def listens(): return [l for l in sh("cat /proc/net/tcp /proc/net/tcp6").splitlines() if ":15B3 " in l and " 0A " in l]
note(f"ADB inside the device: {listens()}")
# This emulator's ADB is not on a port inside it as it is in the car, so a stand-in answers there and runs the same commands as the same user.
def adbd():
    import socket, struct
    def one(c):
        def get(n):
            d = b""
            while len(d) < n:
                p = c.recv(n - len(d))
                if not p: raise EOFError
                d += p
            return d
        def put(k, x, y, d=b""): k = struct.unpack("<I", k)[0]; c.sendall(struct.pack("<6I", k, x, y, len(d), sum(d), k ^ 0xFFFFFFFF) + d)
        try:
            while True:
                k, x, y, n, _, _ = struct.unpack("<6I", get(24)); d = get(n); k = struct.pack("<I", k)
                if k == b"CNXN": put(b"CNXN", 0x01000000, 4096, b"device::\0")
                elif k == b"OPEN":
                    put(b"OKAY", 1, x); r = subprocess.run(["adb", "shell", "su shell sh"], input=d.rstrip(b"\0")[6:] + b"\n", capture_output=True, timeout=60).stdout
                    for i in range(0, len(r), 4000): put(b"WRTE", 1, x, r[i:i + 4000])
                    put(b"CLSE", 1, x)
        except Exception: c.close()
    l = socket.socket(); l.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); l.bind(("127.0.0.1", 5599)); l.listen(8)
    while True: threading.Thread(target=one, args=(l.accept()[0],), daemon=True).start()
if not listens(): threading.Thread(target=adbd, daemon=True).start(); note("reverse: " + adb("reverse", "tcp:5555", "tcp:5599")); note(f"now: {listens()}")
threading.Thread(target=feed, daemon=True).start()
sh("input keyevent 82; input keyevent 3"); start(); shot("01_start"); crash("start")

def launcher():
    x = sh("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"); say(f"{PKG}/.MapActivity" in x, "the map is an app of its own in the list of apps")
    sh(f"am start -W -n {PKG}/.MapActivity"); time.sleep(8); t = texts(tree()); shot("02_map_only"); note(" | ".join(t)); say(all(k in t for k in ("Ara", "Ev", "İş", "Spor")), "only the map, with search and the saved places")
    tap("Ara"); time.sleep(3); shot("03_search"); say("mInputShown=true" in sh("dumpsys input_method"), "search opens with the keyboard"); note(" | ".join(texts(tree()))[:400])
    sh("input keyevent 4"); time.sleep(1)
    if "Yalnız harita" in texts(tree()): tap("Yalnız harita"); time.sleep(2)
    say("Ara" in texts(tree()), "and goes back to the map")

def floating():
    tap("Ara"); time.sleep(2); sh("input keyevent 111"); time.sleep(1); say(tap("Yüzen pencere"), "button for the floating window"); time.sleep(6)
    a = frame(); shot("10_floating"); note(f"window {a}"); say(bool(a), "the floating map is over the home screen")
    if not a: return
    cx, cy = (a[0] + a[2]) // 2, (a[1] + a[3]) // 2
    sh(f"input swipe {cx} {cy} {cx - 900} {cy + 200} 600"); time.sleep(2); c = frame(); note(f"dragged {c}"); say(bool(c) and c[0] < a[0] - 600 and c[1] > a[1] + 100 and abs((c[2] - c[0]) - (a[2] - a[0])) <= 2, "it can be dragged"); shot("11_dragged")
    sh(f"input swipe {c[2] - 30} {c[3] - 30} {c[2] + 300} {c[3] + 150} 900"); time.sleep(3); d = frame(); note(f"resized {d}"); say(bool(d) and d[2] - d[0] > c[2] - c[0] + 150 and abs(d[0] - c[0]) <= 2, "and resized at its corner"); shot("12_resized")
    sh("am start -n com.android.chrome/com.google.android.apps.chrome.Main"); time.sleep(8); say(frame() == d, "it stays over another app"); shot("13_over_other_app")
    sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(3); say(frame() is None, "it makes way for the app itself"); sh("input keyevent 3"); time.sleep(4); say(frame() == d, "and comes back where it was")
    sh(f"am crash {PKG}"); time.sleep(4); adb("logcat", "-b", "crash", "-c"); sh(f"am start -n {PKG}/.MainActivity"); time.sleep(8); sh("input keyevent 3"); time.sleep(5); say(frame() == d, "also after the app was ended")
    # The row of places at the bottom: the second button is home.
    sh(f"input tap {d[0] + 160} {d[3] - 50}"); time.sleep(15); shot("14_guides"); note(sh("dumpsys window windows | grep mCurrentFocus"))

def widget():
    sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(3); tap("Ayarlar"); time.sleep(2); x = find("Ana ekrana widget ekle"); shot("20_settings"); say(bool(x), "the settings offer the widget")
    if not x: return
    tap("Ana ekrana widget ekle", x); time.sleep(4); t = texts(tree()); note(" | ".join(t)); shot("21_pin")
    for k in ("Add automatically", "ADD AUTOMATICALLY", "Add to home screen", "Otomatik olarak ekle"):
        if tap(k): break
    time.sleep(3); sh("input keyevent 3"); time.sleep(3); x = tree(); t = texts(x); shot("22_widget"); note(" | ".join(t)); say(all(k in t for k in ("Ev", "İş", "Spor", "Market")), "the widget shows search and the saved places")
    note(sh("dumpsys appwidget | grep -i -A3 MapWidget")[:500])
    if "Market" not in t: return
    tap("Yer veya adres ara", x) or tap([k for k in t if "ara" in k.lower()][0], x); time.sleep(5); shot("23_widget_search"); say("MapActivity" in sh("dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp'; dumpsys activity activities | grep mResumedActivity"), "its search opens the map")

def compact():
    sh(f"am start -W -n {PKG}/.MapActivity"); time.sleep(4); sh("input keyevent 111")
    for _ in range(3):
        if "Yalnız harita" not in texts(tree()): break
        tap("Yalnız harita"); time.sleep(2)

def frame_of(act):
    x = sh("dumpsys window windows"); k = x.find(f"{PKG}/{PKG}.{act}"); m = re.search(r"[ (]m?[fF]rame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", x[k:]) if k >= 0 else None
    return [int(v) for v in m.groups()] if m else None

def split():
    for act, pic in (("MapActivity", "30_split"), ("MainActivity", "31_split_main")):
        sh("input keyevent 3"); time.sleep(1); sh(f"am start -W -n {PKG}/.{act}"); time.sleep(4)
        x = sh("dumpsys activity activities"); t = re.search(r"ActivityRecord\{\S+ \S+ " + re.escape(f"{PKG}/.{act}") + r" t(\d+)", x)
        note(sh(f"su 1000 sh -c 'CLASSPATH={CAR}/car.jar app_process /system/bin Split {t.group(1) if t else 0}'")[-900:]); time.sleep(4); shot(pic + "_choose")
        sh("am start -n com.android.chrome/com.google.android.apps.chrome.Main"); time.sleep(8); shot(pic); m = frame_of(act); note(f"{act}: {m}")
        say(bool(m) and 300 < m[2] - m[0] < 1300, f"{act} takes half of a split screen")
        if act == "MainActivity": note(" | ".join(texts(tree()))[:300])
        sh("input keyevent 3"); time.sleep(1); sh(f"am force-stop {PKG}; am force-stop com.android.chrome"); time.sleep(2)

def car():
    sh("setenforce 0")
    # Guidance was started in the floating window; here it is started again if that failed.
    compact(); t = texts(tree())
    if "Bitir" not in t: tap("Ev"); time.sleep(12); t = texts(tree())
    shot("40_guiding"); note(" | ".join(t)); say("Bitir" in t, "guidance runs")
    got = until(lambda: any(l.startswith("display") for l in modes()), 30); note(" ; ".join(modes())); say(nums()[:2] == [16, 35] and bool(got), "the cluster is asked for its display: 16, then 35")
    note(sh(f"cat {DATA}/adb.xml | cut -c1-90; cat {DATA}/cluster.xml; ls -l /data/local/tmp/btt; cat /data/misc/adb/adb_keys | wc -l; service call AutoContainer 2 i32 1000 i32 0 s16 test")); note(f"{listens()}")
    until(lambda: "btt-cluster" in sh("logcat -d -s btt-cluster"), 15); note(sh("logcat -d -s btt-cluster")[-600:]); time.sleep(12)
    n = cluster("41_cluster"); say(n > 300, f"our map is on the cluster ({n} colours)")
    for i in range(10): pos[0] += 12 / 111195; pos[2] = 43; time.sleep(1)
    cluster("42_cluster_moving"); pos[2] = 0
    k = len(nums()); sh(f"am crash {PKG}"); time.sleep(7); note(" ; ".join(modes()[-4:])); say(18 in nums()[k:], "the app ends, and the cluster gets its normal view back"); adb("logcat", "-b", "crash", "-c")
    compact(); t = texts(tree()); note(" | ".join(t)); k = len(nums())
    if "Bitir" not in t: tap("Ev"); time.sleep(12)
    until(lambda: 35 in nums()[k:], 40); time.sleep(6); cluster("43_cluster_again"); k = len(nums()); tap("Bitir"); time.sleep(6); note(" ; ".join(modes()[-5:])); say(18 in nums()[k:], "guidance ends, and so does the map there"); shot("44_after_end")

def fallback():
    sh(f"touch {CAR}/nodisplay; chmod 666 {CAR}/nodisplay; pkill -f FakeCar"); time.sleep(2); sh(f"am force-stop {PKG}"); sh(f"su 1000 sh {CAR}/go.sh"); time.sleep(4); k = len(nums())
    compact(); time.sleep(4)
    if "Bitir" not in texts(tree()): tap("Ev")
    until(lambda: 39 in nums()[k:], 70); note(" ; ".join(modes()[-8:])); say(35 in nums()[k:] and 39 in nums()[k:], "no display: BYD's own card takes over")
    tap("Bitir"); time.sleep(5)

for n, f in (("app", launcher), ("floating", floating), ("widget", widget), ("split", split), ("cluster", car), ("fallback", fallback)): part(n, f)
stop.set(); open("out/logcat.txt", "w").write("\n".join(l for l in adb("logcat", "-d").splitlines() if "bydtrip" in l.lower() or "btt" in l or " E " in l)[-300000:])
note(f"{bad} failed"); sys.exit(1 if bad else 0)

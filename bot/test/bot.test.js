import test from "node:test";
import assert from "node:assert/strict";
import { Room } from "../src/index.js";

const OWNER = 7;
const ORIGIN = "https://bot.example.workers.dev";

/** A bot with a made-up clock, storage and Telegram. */
async function setup({ paired = true } = {}) {
  const data = new Map();
  const w = { now: 1_800_000_000_000, sent: [], alarmAt: null, id: 0, docs: 0, videos: [], locations: [], links: {}, photon: null };
  const storage = {
    get: async (k) => structuredClone(data.get(k)), put: async (k, v) => void data.set(k, structuredClone(v)), delete: async (k) => data.delete(k),
    setAlarm: async (t) => { w.alarmAt = t; }, deleteAlarm: async () => { w.alarmAt = null; },
  };
  const net = async (url, o) => {
    if (url.startsWith("https://api.telegram.org/")) {
      const method = url.split("/").pop();
      if (method === "sendDocument") w.docs++;
      if (method === "sendVideo") { w.videos.push(o.body.get("video").size); w.videoTo = o.body.get("chat_id"); }
      if (method === "sendLocation") w.locations.push(JSON.parse(o.body));
      if (method === "sendMessage") w.sent.push(JSON.parse(o.body));
      return Response.json({ ok: true, result: { username: "deneme_bot" } });
    }
    if (url.startsWith("https://photon")) return Response.json(w.photon ?? { features: [] });
    return { status: w.links[url] ? 302 : 200, headers: new Headers(w.links[url] ? { location: w.links[url] } : {}) };
  };
  const env = { BOT_TOKEN: "1:x", FETCH: net, NOW: () => w.now };
  w.room = new Room({ storage }, env);
  /** The object was put away and comes back from storage. */
  w.sleep = () => { w.room = new Room({ storage }, env); };
  w.post = async (path, body, headers = {}) => {
    const r = await w.room.fetch(new Request(ORIGIN + path, { method: "POST", body: typeof body === "string" ? body : JSON.stringify(body), headers }));
    return { status: r.status, body: await r.json() };
  };
  w.update = async (u, id = ++w.id) => w.post("/telegram", { update_id: id, ...u }, { "X-Telegram-Bot-Api-Secret-Token": await w.room.hookSecret() });
  w.text = (text, from = OWNER, id) => w.update({ message: { from: { id: from }, chat: { id: from, type: "private" }, text } }, id);
  w.place = (latitude, longitude) => w.update({ message: { from: { id: OWNER }, chat: { type: "private" }, location: { latitude, longitude } } });
  w.press = (d, from = OWNER) => w.update({ callback_query: { id: "1", from: { id: from }, message: { chat: { type: "private" } }, data: d } });
  w.button = () => w.sent.at(-1).reply_markup.inline_keyboard.flat();
  w.last = () => w.sent.at(-1)?.text ?? "";
  w.page = async () => (await w.room.fetch(new Request(ORIGIN + "/"))).text();
  w.car = (body = {}) => w.post("/car/sync", { rev: 0, ...body }, { Authorization: "Bearer " + w.token }).then((r) => r.body);
  w.engine = (body = {}) => w.post("/car/engine", { status: { mode: "SENTRY", volts: 13.1, batteryPct: 61 }, sentry: true, ...body }, { Authorization: "Bearer " + w.token }).then((r) => r.body);
  /** Lets time pass and rings the alarms on the way. */
  w.wait = async (ms) => {
    const end = w.now + ms;
    while (w.alarmAt !== null && w.alarmAt <= end) {
      w.now = Math.max(w.now, w.alarmAt);
      w.alarmAt = null;
      await w.room.alarm();
    }
    w.now = end;
  };
  const claim = /start=(\w+)/.exec(await w.page())[1];
  await w.text("/start " + claim);
  if (paired) {
    w.token = (await w.post("/car/pair", { code: /kodu: (\S+)/.exec(w.last())[1] })).body.token;
    await w.wait(3_600_000);
  }
  w.sent.length = 0;
  return w;
}

test("only the owner gets answers", async () => {
  const w = await setup();
  await w.text("merhaba", 99);
  await w.text("/start", 99);
  assert.equal(w.sent.length, 0);
  await w.text("/yardim");
  assert.equal(w.sent.length, 1);
  assert.ok(!(await w.page()).includes("start="));
  const r = await w.post("/telegram", { update_id: 500, message: { from: { id: OWNER }, chat: { type: "private" }, text: "/durum" } });
  assert.equal(r.status, 403);
});

test("pairing needs the right code and works once", async () => {
  const w = await setup({ paired: false });
  await w.text("41.111, 29.111");
  assert.match(w.last(), /eşleştirilmedi/);
  await w.text("/arac");
  const code = /kodu: (\S+)/.exec(w.last())[1];
  assert.equal((await w.post("/car/pair", { code: "AAAA-AAAA" })).status, 403);
  assert.equal((await w.post("/car/pair", { code: code.toLowerCase().replace("-", " ") })).status, 200);
  assert.equal((await w.post("/car/pair", { code })).status, 403);
  assert.equal((await w.post("/car/sync", {}, { Authorization: "Bearer wrong" })).status, 401);
  await w.text("/arac");
  for (let i = 0; i < 8; i++) await w.post("/car/pair", { code: "X" });
  assert.equal((await w.post("/car/pair", { code: /kodu: (\S+)/.exec(w.last())[1] })).status, 403);
});

test("a destination is delivered once and its answer reported", async () => {
  const w = await setup();
  await w.car();
  await w.text("41.111, 29.111");
  const t = (await w.car()).target;
  assert.equal(t.stops[0].lat, 41.111);
  // The answer got lost: the same one comes again.
  assert.equal((await w.car()).target.id, t.id);
  const after = await w.car({ events: [{ target: t.id, type: "received" }] });
  assert.equal(after.target, undefined);
  assert.match(w.last(), /iletildi, onay bekleniyor/);
  const n = w.sent.length;
  await w.car({ events: [{ target: t.id, type: "received" }] });
  assert.equal(w.sent.length, n);
  await w.car({ events: [{ target: t.id, type: "started" }] });
  assert.equal(w.last(), "Yol tarifi başladı.");
  await w.wait(3_600_000);
  assert.equal(w.last(), "Yol tarifi başladı.");
});

test("car off: told after 20 seconds, given up after 10 minutes, sent again on request", async () => {
  const w = await setup();
  await w.text("41.111, 29.111");
  await w.wait(19_000);
  assert.match(w.last(), /gönderiliyor/);
  w.sleep();
  await w.wait(2_000);
  assert.equal(w.last(), "Araca ulaşılamıyor, 10 dakika boyunca yeniden denenecek.");
  await w.wait(570_000);
  assert.match(w.last(), /denenecek/);
  await w.wait(20_000);
  assert.match(w.last(), /ulaşılamadı, konum iptal edildi/);
  assert.equal((await w.car()).target, undefined);
  await w.press("again");
  assert.equal((await w.car()).target.stops[0].lat, 41.111);
  await w.wait(48 * 3_600_000);
  assert.equal(w.room.s.last, null);
});

test("car comes on within the time", async () => {
  const w = await setup();
  await w.text("41.111, 29.111");
  await w.wait(300_000);
  const t = (await w.car()).target;
  await w.car({ events: [{ target: t.id, type: "received" }, { target: t.id, type: "cancelled" }] });
  assert.equal(w.last(), "Araçta iptal edildi.");
  await w.wait(900_000);
  assert.equal(w.last(), "Araçta iptal edildi.");
});

test("the same message or place twice is one destination", async () => {
  const w = await setup();
  await w.text("41.111, 29.111", OWNER, 900);
  await w.text("41.111, 29.111", OWNER, 900);
  assert.equal(w.sent.length, 1);
  const id = (await w.car()).target.id;
  await w.text("https://maps.google.com/?q=41.1111,29.1111");
  assert.match(w.last(), /Zaten gönderildi/);
  assert.equal((await w.car()).target.id, id);
  await w.text("42.111, 29.111");
  assert.notEqual((await w.car()).target.id, id);
});

test("several stops, and leaving out the first", async () => {
  const w = await setup();
  w.links["https://maps.app.goo.gl/r"] = "https://maps.google.com/?saddr=41.1,29.1&daddr=41.2,29.2+to:41.3,29.3";
  await w.text("https://maps.app.goo.gl/r");
  assert.match(w.last(), /1\. .*\n2\. .*\n3\. /);
  assert.equal((await w.car()).target.fromStart, true);
  await w.press(w.button()[0].callback_data);
  const t = (await w.car()).target;
  assert.deepEqual(t.stops.map((s) => s.lat), [41.2, 41.3]);
  await w.text("41.111, 29.111 https://maps.app.goo.gl/bos");
  assert.match(w.last(), /gönderilmedi/);
});

test("saving places from Telegram", async () => {
  const w = await setup();
  await w.text("Yeni konum kaydet:\nKonum adı: Ev\nKonum linki: 41.111, 29.111");
  assert.match(w.last(), /Ev kaydedildi\. Araca ulaşılamıyor, araç bağlanınca/);
  assert.equal(w.sent.at(-1).reply_markup.keyboard[0][0].text, "📍 Ev");
  const got = await w.car();
  assert.deepEqual(got.places, [{ id: "home", name: "Ev", lat: 41.111, lon: 29.111 }]);
  assert.equal((await w.car({ rev: got.rev })).places, undefined);
  await w.text("Eve yol tarifi al");
  assert.equal((await w.car()).target.stops[0].name, "Ev");
  await w.text("Yeni konum kaydet: Konum adı: ev Konum linki: 42.111, 29.111");
  assert.match(w.last(), /zaten kayıtlı/);
  assert.equal(w.room.s.places[0].lat, 41.111);
  await w.press("save");
  assert.equal(w.room.s.places[0].lat, 42.111);
  // Step by step, and the location shared from the phone.
  await w.text("➕ Yeni konum kaydet");
  await w.text("Serhatlar");
  await w.place(41.5, 29.5);
  assert.match(w.last(), /Serhatlar kaydedildi/);
  await w.text("Serhatlra yol tarifi al");
  assert.equal(w.button()[0].text, "📍 Serhatlar");
  const n = w.room.s.places[1].n;
  await w.press("rename:" + n);
  await w.text("Yazlık");
  await w.press("delete:" + w.room.s.places[0].n);
  assert.deepEqual((await w.car()).places.map((p) => p.id), ["yazlik"]);
});

test("a sent place can be kept", async () => {
  const w = await setup();
  await w.text("41.111, 29.111");
  assert.equal(w.button()[0].callback_data, "keep");
  await w.press("keep");
  await w.text("Kafe");
  assert.equal(w.room.s.places[0].name, "Kafe");
});

test("the car's own position", async () => {
  const w = await setup();
  await w.car();
  await w.text("Yeni konum kaydet:\nKonum adı: Otopark\nKonum linki: mevcut konum");
  assert.equal((await w.car()).locate, true);
  assert.equal((await w.car({ here: { lat: 41.7, lon: 29.7 } })).places[0].name, "Otopark");
  await w.car({ parked: { lat: 41.8, lon: 29.8, at: w.now } });
  await w.wait(3_600_000);
  await w.text("Yeni konum kaydet:\nKonum adı: Site\nmevcut konum");
  assert.match(w.last(), /Son park yeri/);
  await w.press("save");
  assert.equal(w.room.s.places[1].lat, 41.8);
});

test("places saved in the car", async () => {
  const w = await setup();
  const r = await w.car({ changes: [{ op: "put", name: "İş", lat: 41.2, lon: 29.2 }] });
  assert.equal(r.places[0].id, "work");
  assert.match(w.last(), /Araçta kaydedildi: İş/);
  const n = w.sent.length;
  await w.car({ changes: [{ op: "put", name: "İş", lat: 41.2, lon: 29.2 }, { op: "add", name: "iş", lat: 1, lon: 1 }] });
  assert.equal(w.sent.length, n);
  assert.deepEqual((await w.car({ changes: [{ op: "delete", id: "work" }] })).places, []);
});

test("links with only a name", async () => {
  const w = await setup();
  await w.text("https://maps.google.com/?q=Bir+Yer&ftid=0x1:0x2");
  const t = (await w.car()).target;
  assert.deepEqual(t.stops, [{ name: "Bir Yer" }]);
  await w.car({ events: [{ target: t.id, type: "missing", name: "Bir Yer" }] });
  assert.match(w.last(), /Bulunamayan durak: Bir Yer/);
  assert.equal((await w.car()).target, undefined);
  w.photon = { features: [{ geometry: { coordinates: [29.9, 41.9] }, properties: { name: "Bir Yer", city: "Örnek" } }] };
  await w.text("Yeni konum kaydet:\nKonum adı: X1\nKonum linki: https://maps.google.com/?q=Bir+Yer");
  assert.match(w.last(), /Bulunan yer: Bir Yer, Örnek/);
  await w.press("save");
  assert.equal(w.room.s.places[0].lat, 41.9);
});

test("settings, files and forgetting", async () => {
  const w = await setup();
  await w.text("/sure 15");
  await w.text("41.111, 29.111");
  await w.wait(25_000);
  assert.match(w.last(), /15 dakika/);
  await w.text("/iptal");
  assert.equal((await w.car()).target, undefined);
  assert.equal((await w.post("/car/file?name=a.csv", "x,y", { Authorization: "Bearer " + w.token })).status, 200);
  assert.equal(w.docs, 1);
  await w.press("wipe");
  assert.equal((await w.post("/car/sync", {}, { Authorization: "Bearer " + w.token })).status, 401);
  await w.text("/durum");
  assert.match(w.last(), /eşleştirilmedi/);
});

test("the video engine's news are told once", async () => {
  const w = await setup();
  const e = (id, kind, detail) => ({ id, kind, detail, at: w.now });
  await w.engine({ events: [e("1", "flag", "MOTION"), e("2", "quota", "5")] });
  await w.engine({ events: [e("1", "flag", "MOTION"), e("3", "quota", "5"), e("4", "power", "LOW_12V")] });
  assert.deepEqual(w.sent.map((m) => m.text), [
    "Yeni bir bayraklı kayıt var: hareket",
    "5 GB kota doldu, eski videolar silinerek üzerine yazılıyor. Lütfen depolamanızı kontrol edin.",
    "Akü çok düşük, kayıt durduruluyor.",
  ]);
  await w.wait(25 * 3_600_000);
  await w.engine({ events: [e("5", "quota", "5")] });
  assert.match(w.last(), /kota doldu/);
  // The app itself did not answer, so destinations still have to wait.
  await w.text("/durum");
  assert.match(w.last(), /şu an bağlı değil/);
  assert.match(w.last(), /12 V: 13,1 V/);
  assert.match(w.last(), /sentry açık/);
});

test("the engine needs the car's key", async () => {
  const w = await setup();
  for (const path of ["/car/engine", "/car/clip?name=x"]) assert.equal((await w.post(path, {}, { Authorization: "Bearer nope" })).status, 401);
});

test("sentry can be switched from the chat", async () => {
  const w = await setup();
  await w.text("/sentry aç");
  // The app gets it when no engine runs.
  assert.equal((await w.car({ sentry: false })).sentry, true);
  assert.equal((await w.engine({ sentry: false })).sentry, true);
  assert.equal((await w.engine({ sentry: true })).sentry, undefined);
  assert.match(w.last(), /Sentry açıldı/);
  await w.text("/sentry");
  await w.press("sentry:0");
  assert.equal((await w.engine({ sentry: true })).sentry, false);
  assert.equal((await w.engine({ sentry: false })).sentry, undefined);
  assert.equal(w.last(), "Sentry kapatıldı.");
});

test("a video comes only when it was chosen", async () => {
  const w = await setup();
  const name = "v_12_1234567_1264567_1799999990000_f_motion.mp4";
  const flags = [{ name, at: 1_799_999_990_000, ms: 30_000, reason: "MOTION", size: 15e6 }, { name: "big", at: 5, ms: 300_000, reason: "SHOCK", size: 90e6 }];
  const up = (n) => w.post("/car/clip?name=" + n, "film", { Authorization: "Bearer " + w.token });
  assert.equal((await w.engine({ flags })).send, undefined);
  assert.equal((await up(name)).status, 403);
  await w.text("/bayraklar");
  const [first, second] = w.button();
  assert.ok(first.callback_data.length <= 64);
  await w.press(second.callback_data);
  assert.match(w.last(), /çok büyük/);
  await w.press(first.callback_data);
  assert.match(w.last(), /Emin misiniz\? Bu dosyanın boyutu 15 MB/);
  assert.equal((await w.engine({ flags })).send, undefined);
  const [yes, no] = w.button();
  await w.press(no.callback_data);
  await w.press(yes.callback_data);
  assert.match(w.last(), /artık geçerli değil/);
  await w.press(first.callback_data);
  await w.press(yes.callback_data);
  assert.equal((await w.engine({ flags })).send, name);
  assert.equal((await w.engine({ flags })).send, undefined);
  assert.equal((await up(name)).status, 200);
  assert.deepEqual(w.videos, [4]);
  assert.equal((await up(name)).status, 403);
  await w.press(first.callback_data);
  await w.press(yes.callback_data);
  await w.wait(4 * 60_000);
  assert.match(w.last(), /alınamadı/);
});

test("place, last drive and charging", async () => {
  const w = await setup();
  await w.text("/konum");
  assert.match(w.last(), /bilinmiyor/);
  await w.car({ parked: { lat: 41, lon: 29, at: w.now }, car: { volts: 13.7, battery: 55, fuel: 40, chargeKw: 6.6, chargeLeftMin: 95, notes: ["Sol ön lastiği 180 kPa"] } });
  assert.match(w.last(), /Araç uyarısı: Sol ön lastiği/);
  const before = w.sent.length;
  await w.car({ car: { notes: ["Sol ön lastiği 178 kPa"] } });
  assert.equal(w.sent.length, before);
  await w.text("/konum");
  assert.equal((await w.car()).locate, true);
  await w.car({ here: { lat: 41.5, lon: 29.5 } });
  assert.equal(w.locations.at(-1).latitude, 41.5);
  await w.wait(60_000);
  await w.text("/konum");
  assert.equal(w.locations.at(-1).latitude, 41);
  await w.text("/yolculuk");
  assert.match(w.last(), /Henüz/);
  await w.car({
    car: { chargeKw: 6.6, chargeLeftMin: 95 },
    trip: { start: w.now - 3_600_000, end: w.now, ms: 3_000_000, km: 42.35, avg: 50.8, max: 110, kwh: 7.1, from: 80, to: 41 },
    charges: [{ at: w.now - 9_000_000, from: 20, to: 80, kwh: 11 }],
  });
  w.sleep();
  await w.text("/yolculuk");
  assert.match(w.last(), /42,4 km, süre: 50 dk/);
  assert.match(w.last(), /%80 → %41/);
  await w.text("/sarj");
  assert.match(w.last(), /6,6 kW, kalan 1 sa 35 dk/);
  assert.match(w.last(), /%20 → %80, 11,0 kWh/);
});

test("a notice tells where, when and whether the car was parked", async () => {
  const w = await setup();
  await w.engine({ events: [{ id: "a", kind: "flag", detail: "MOTION", at: w.now, zone: "Europe/Istanbul", sentry: true, lat: 41.1, lon: 29.1, street: "Deneme Caddesi" }] });
  assert.match(w.last(), /hareket\nSentry · .*\nDeneme Caddesi\nhttps:\/\/www\.google\.com\/maps\/search\/\?api=1&query=41\.10000,29\.10000$/);
  // An older app says nothing of the kind.
  await w.engine({ events: [{ id: "b", kind: "flag", detail: "BRAKE", at: w.now }] });
  assert.equal(w.last(), "Yeni bir bayraklı kayıt var: sert fren");
});

const GUEST = 21;

/** The owner lets GUEST in. */
async function withGuest() {
  const w = await setup();
  w.join = (id, text, first_name = "Misafir") => w.update({ message: { from: { id, first_name }, chat: { id, type: "private" }, text } });
  w.to = (id) => w.sent.filter((m) => m.chat_id === id).map((m) => m.text);
  await w.text("/kisiler");
  await w.press("invite");
  w.invite = "/start " + /start=(\w+)/.exec(w.last())[1];
  await w.join(GUEST, w.invite);
  await w.press("admit:" + GUEST);
  w.sent.length = 0;
  return w;
}

test("an invitation works once and the owner has the last word", async () => {
  const w = await setup();
  const join = (id, text) => w.update({ message: { from: { id, first_name: "Misafir" }, chat: { id, type: "private" }, text } });
  await w.press("invite", 99);
  await join(99, "/start tahmin");
  assert.equal(w.sent.length, 0);
  await w.press("invite");
  const start = "/start " + /start=(\w+)/.exec(w.last())[1];
  await join(21, start);
  assert.equal(w.sent.at(-1).chat_id, OWNER);
  assert.match(w.last(), /Misafir botu kullanmak istiyor/);
  const n = w.sent.length;
  await join(22, start);
  await w.press("admit:21", 21);
  await w.text("/durum", 21);
  assert.equal(w.sent.length, n);
  await w.press("refuse:21");
  await w.press("admit:21");
  assert.match(w.last(), /artık geçerli değil/);
  await w.press("invite");
  const late = "/start " + /start=(\w+)/.exec(w.last())[1];
  await w.wait(25 * 3_600_000);
  const m = w.sent.length;
  await join(23, late);
  assert.equal(w.sent.length, m);
});

test("a guest sends places, and only the owner changes things", async () => {
  const w = await withGuest();
  await w.car();
  await w.text("41.111, 29.111", GUEST);
  assert.equal(w.sent.at(-1).chat_id, GUEST);
  w.sleep();
  const t = (await w.car()).target;
  assert.equal(t.from, "Misafir");
  await w.car({ events: [{ target: t.id, type: "received" }] });
  await w.car({ events: [{ target: t.id, type: "started" }] });
  assert.ok(w.to(GUEST).includes("Yol tarifi başladı."));
  assert.equal(w.to(OWNER).length, 0);
  for (const c of ["/arac", "/unut", "/sentry kapat", "/sure 5", "/kisiler"]) {
    await w.text(c, GUEST);
    assert.match(w.last(), /^Araca konum göndermek/);
  }
  for (const d of ["wipe", "sentry:0", "invite", "expelok:" + OWNER]) await w.press(d, GUEST);
  assert.equal((await w.engine({ sentry: true })).sentry, undefined);
  // A newer one of somebody else: the first is told.
  await w.text("41.222, 29.222", GUEST);
  await w.text("41.333, 29.333");
  assert.ok(w.to(GUEST).some((x) => /yerine geçti/.test(x)));
  assert.equal((await w.car()).target.from, undefined);
});

test("talks do not mix, and both may ask where the car is", async () => {
  const w = await withGuest();
  await w.car();
  await w.text("➕ Yeni konum kaydet");
  await w.text("merhaba", GUEST);
  await w.text("Deneme yeri");
  assert.match(w.last(), /"Deneme yeri" nerede/);
  await w.text("/iptal");
  await w.text("/konum");
  await w.text("/konum", GUEST);
  await w.car({ here: { lat: 41.5, lon: 29.5 } });
  assert.deepEqual(w.locations.map((l) => l.chat_id), [OWNER, GUEST]);
});

test("a video goes to who asked, and notices can be switched off", async () => {
  const w = await withGuest();
  const flags = [{ name: "f.mp4", at: 5, ms: 30_000, reason: "MOTION", size: 15e6 }];
  const events = (id) => ({ flags, events: [{ id, kind: "flag", detail: "MOTION", at: w.now }] });
  await w.engine(events("a"));
  assert.equal(w.to(GUEST).length, 1);
  assert.equal(w.to(OWNER).length, 1);
  await w.press("mute:1", GUEST);
  const n = w.to(GUEST).length;
  await w.engine(events("b"));
  assert.equal(w.to(GUEST).length, n);
  await w.press("clip:5", GUEST);
  await w.press("clipok:5");
  assert.match(w.to(OWNER).at(-1), /geçerli değil/);
  await w.press("clipok:5", GUEST);
  await w.press("clip:5");
  await w.press("clipok:5");
  assert.match(w.to(OWNER).at(-1), /başka bir video/);
  await w.engine({ flags });
  await w.post("/car/clip?name=f.mp4", "film", { Authorization: "Bearer " + w.token });
  assert.equal(w.videoTo, String(GUEST));
});

test("who is removed is a stranger at once", async () => {
  const w = await withGuest();
  await w.car();
  await w.text("41.111, 29.111", GUEST);
  await w.press("expel:" + GUEST);
  await w.press("expelok:" + GUEST);
  assert.equal((await w.car()).target, undefined);
  const n = w.sent.length;
  await w.text("/durum", GUEST);
  await w.text("41.111, 29.111", GUEST);
  assert.equal(w.sent.length, n);
  await w.join(GUEST, w.invite);
  assert.equal(w.sent.length, n);
});

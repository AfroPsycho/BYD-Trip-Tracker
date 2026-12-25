import test from "node:test";
import assert from "node:assert/strict";
import { decodeGeocode, extract, isMapsHost, parseMapsUrl, stopsOf } from "../src/links.js";
import { askedFor, closest, means, placeId, saveForm } from "../src/names.js";

// Every coordinate here is made up.
function piece(lat, lon, id = false) {
  const b = Buffer.alloc(10);
  b[0] = 0x15;
  b.writeInt32LE(Math.round(lat * 1e6), 1);
  b[5] = 0x1d;
  b.writeInt32LE(Math.round(lon * 1e6), 6);
  return Buffer.concat([b, id ? Buffer.from([0x29, 1, 2, 3, 4, 5, 6, 7, 8, 0x32, 2, 9, 9]) : Buffer.alloc(0)]).toString("base64url");
}
const redirects = (map) => async (url) => ({
  status: map[url] ? 302 : 200, headers: new Headers(map[url] ? { location: map[url] } : {}),
});
const iphone = "https://maps.google.com/?geocode=" + encodeURIComponent([piece(40.1, 30.1, true), piece(40.2, 30.2), piece(40.3, -30.3)].join(";")) +
  "&daddr=" + encodeURIComponent("İkinci Durak, Örnek to:40.3,-30.3") + "&saddr=Birinci&dirflg=d";

test("geocode piece", () => {
  const p = decodeGeocode(piece(-12.345678, 98.7654, true));
  assert.equal(p.lat, -12.345678);
  assert.equal(p.lon, 98.7654);
  assert.equal(decodeGeocode("%%%"), null);
  assert.equal(decodeGeocode(""), null);
});

test("a route shared from an iPhone keeps all stops in order", async () => {
  const link = "https://maps.app.goo.gl/abc?g_st=ic";
  const r = await stopsOf(link, redirects({ [link]: iphone }));
  assert.deepEqual(r.stops.map((s) => [s.lat, s.lon]), [[40.1, 30.1], [40.2, 30.2], [40.3, -30.3]]);
  assert.equal(r.stops[1].name, "İkinci Durak, Örnek");
  assert.equal(r.fromStart, true);
});

test("own position is not a stop", () => {
  const r = parseMapsUrl("https://maps.google.com/?saddr=Konumum&daddr=40.1,30.1+to:40.2,30.2");
  assert.equal(r.stops.length, 2);
  assert.equal(r.fromStart, false);
  assert.equal(parseMapsUrl("https://www.google.com/maps/dir//40.1,30.1/@40,30,12z").stops.length, 1);
});

test("route link of a computer", () => {
  const r = parseMapsUrl("https://www.google.com/maps/dir/40.1,30.1/Yer+Bir/Yer+%C4%B0ki/@40,30,12z/data=!4m14!4m13!1m0!1m5!1m1!1s0x1:0x2!2m2!1d30.2!2d40.2!1m5!1m1!1s0x3:0x4!2m2!1d30.3!2d40.3!3e0");
  assert.deepEqual(r.stops.map((s) => s.lat), [40.1, 40.2, 40.3]);
  assert.equal(r.stops[2].name, "Yer İki");
  const names = parseMapsUrl("https://www.google.com/maps/dir/?api=1&destination=Yer+B&waypoints=40.5,30.5|Yer+A");
  assert.deepEqual(names.stops, [{ name: "40.50000, 30.50000", lat: 40.5, lon: 30.5 }, { name: "Yer A" }, { name: "Yer B" }]);
});

test("single places", () => {
  const one = (u) => parseMapsUrl(u).stops[0];
  assert.deepEqual(one("https://www.google.com/maps/place/Bir+Yer/@40.0,30.0,17z/data=!3m1!4b1!4m6!3m5!1s0x1:0x2!8m2!3d40.11!4d30.22!16s"), { name: "Bir Yer", lat: 40.11, lon: 30.22 });
  assert.equal(one("https://maps.google.com/?q=40.5,30.5").lat, 40.5);
  assert.equal(one("https://www.google.com/maps/search/40.5,+30.5?entry=tts").lon, 30.5);
  assert.deepEqual(one("https://maps.google.com/?q=Bir+Yer,+Sokak&ftid=0x1:0x2"), { name: "Bir Yer, Sokak" });
  assert.equal(one("https://www.google.com/maps/@40.5,30.5,15z").lat, 40.5);
  assert.ok(Math.abs(one("https://www.google.com/maps/place/40%C2%B030'00.0%22N+30%C2%B030'00.0%22E/@1,1,17z").lat - 40.5) < 1e-6);
  assert.equal(parseMapsUrl("https://www.google.com/maps"), null);
});

test("coordinates and several in one message", async () => {
  const none = redirects({});
  const get = async (t) => (await stopsOf(t, none)).stops.map((s) => [s.lat, s.lon]);
  assert.deepEqual(await get("41.0082, 28.9784"), [[41.0082, 28.9784]]);
  assert.deepEqual(await get("41,0082 28,9784"), [[41.0082, 28.9784]]);
  assert.deepEqual(await get("Enlem: 41.0082 Boylam: 28.9784"), [[41.0082, 28.9784]]);
  assert.deepEqual(await get("40.111, 30.111\nhttps://maps.google.com/?q=40.222,30.222\n40.333 30.333"), [[40.111, 30.111], [40.222, 30.222], [40.333, 30.333]]);
  assert.deepEqual(await get("40.111, 30.111\n40.1111, 30.1111"), [[40.111, 30.111]]);
  assert.deepEqual(await get("saat 10.30, 11.45 gibi"), []);
  assert.deepEqual(await get("yarın görüşürüz"), []);
  assert.equal((await stopsOf("Bir Kafe\nhttps://maps.google.com/?q=40.2,30.2", none)).stops[0].name, "Bir Kafe");
  assert.equal((await stopsOf(Array.from({ length: 12 }, (_, i) => `4${i % 5}.${i + 10}1, 30.111`).join("\n"), none)).tooMany, true);
});

test("only Google is opened", async () => {
  for (const h of ["maps.app.goo.gl", "www.google.com.tr", "maps.google.com", "consent.google.com"]) assert.ok(isMapsHost(h), h);
  for (const h of ["google.com.evil.example", "evilgoogle.com", "localhost", "169.254.169.254"]) assert.ok(!isMapsHost(h), h);
  let opened = 0;
  const r = await stopsOf("https://example.com/?q=1.11,2.22", async () => { opened++; });
  assert.equal(opened, 0);
  assert.equal(r.failed, 1);
  assert.equal(extract("bak: https://maps.app.goo.gl/x).").items[0].link, "https://maps.app.goo.gl/x");
});

test("Turkish names", () => {
  assert.ok(means("Eve", "Ev"));
  assert.ok(means("serhatlara", "Serhatlar"));
  assert.ok(means("işe", "İş"));
  assert.ok(means("Durağa", "Durak"));
  assert.ok(means("Ali'ye", "Ali"));
  assert.ok(!means("evren", "Ev"));
  assert.equal(askedFor("Eve yol tarifi al"), "eve");
  assert.equal(askedFor("Serhatlara git"), "serhatlara");
  assert.equal(askedFor("merhaba"), null);
  assert.equal(placeId("Ev"), "home");
  assert.equal(placeId("İŞ YERİ"), "work");
  assert.equal(placeId("Serhatlar  Çay"), "serhatlar-cay");
  assert.deepEqual(closest("serhatlr", [{ name: "Ev" }, { name: "Serhatlar" }]).map((p) => p.name), ["Serhatlar"]);
});

test("the form that saves a place", () => {
  assert.deepEqual(saveForm("Yeni konum kaydet:\nKonum adı: Serhatlar\nKonum linki: https://x"), { name: "Serhatlar", here: false });
  assert.deepEqual(saveForm("yeni konum kaydet\nkonum adi: Yazlık Ev\nmevcut konum"), { name: "Yazlık Ev", here: true });
  assert.deepEqual(saveForm("Yeni konum kaydet: Konum adı: Ofis Konum linki: 40.1,30.1"), { name: "Ofis", here: false });
  assert.deepEqual(saveForm("Yeni konum kaydet"), { name: "", here: false });
  assert.equal(saveForm("Eve yol tarifi al"), null);
});

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).

/**
 * A Telegram bot that sends destinations to the car. It belongs to whoever opened the link on its setup
 * page first, and answers only this owner and the people the owner let in. The app in the car asks it every ten seconds whether there is
 * something new, so nothing has to reach into the car.
 *
 * All state is one small object in one Durable Object. Destinations are deleted when they are
 * delivered or out of date; saved places stay until they are deleted.
 */
import { distanceM, samePlace, stopsOf } from "./links.js";
import { askedFor, closest, means, placeId, plain, saveForm } from "./names.js";

const SECOND = 1000;
const MINUTE = 60 * SECOND;
const NO_ANSWER_MS = 20 * SECOND;
const CODE_MS = 30 * MINUTE;
const TALK_MS = 10 * MINUTE;
const KEEP_MS = 24 * 60 * MINUTE;
const ONLINE_MS = 40 * SECOND;
const MAX_PLACES = 100;
const MAX_FILE = 10 * 1024 * 1024;
/** Telegram takes 50 MB from a bot; the Worker's memory sets a lower limit. */
const MAX_CLIP = 40 * 1024 * 1024;
const CLIP_MS = 3 * MINUTE;
const WANT_MS = 24 * 60 * MINUTE;
const DAY = 24 * 60 * MINUTE;
const LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

const NEW_PLACE = "➕ Yeni konum kaydet";
const LIST = "📋 Konumlarım";

const HELP = `Bana şunları gönderebilirsiniz:

• Google Maps linki (birden fazlaysa yazdığınız sırayla durak olur)
• Enlem ve boylam, örneğin 41.0082, 28.9784
• Telegram'ın konum paylaşımı
• "Eve yol tarifi al" ya da alttaki konum düğmeleri

Konum kaydetmek için:
Yeni konum kaydet:
Konum adı: Serhatlar
Konum linki: link, enlem boylam ya da mevcut konum

Komutlar:
/konumlar  kayıtlı konumlar, yeniden adlandırma ve silme
/iptal  bekleyen konumu iptal et
/kisiler  botu kullanabilecek kişileri ekle ya da çıkar
/bildirim  araç bildirimlerini aç ya da kapat
/sure 10  araç kapalıyken kaç dakika denensin
/durum  akü, batarya, yakıt, kayıt durumu
/konum  araç nerede
/yolculuk  son sürüş
/sarj  şarj durumu ve son şarjlar
/bayraklar  bayraklı videolar
/sentry  park kaydını aç ya da kapat
/arac  araç için yeni eşleştirme kodu
/unut  bottaki her şeyi sil`;

/** For the people the owner let in. */
const GUEST_HELP = `Araca konum göndermek için bana şunları gönderebilirsiniz:

• Google Maps linki (birden fazlaysa yazdığınız sırayla durak olur)
• Enlem ve boylam, örneğin 41.0082, 28.9784
• Telegram'ın konum paylaşımı
• Alttaki konum düğmeleri

Komutlar:
/konumlar  kayıtlı konumlar
/iptal  gönderdiğiniz konumu iptal et
/durum  akü, batarya, yakıt, kayıt durumu
/konum  araç nerede
/yolculuk  son sürüş
/sarj  şarj durumu ve son şarjlar
/bayraklar  sentry ve sürüş videoları
/bildirim  araç bildirimlerini aç ya da kapat
/ayril  botu kullanmayı bırak`;
const GUEST_COMMANDS = ["/start", "/konumlar", "/iptal", "/durum", "/konum", "/yolculuk", "/sarj", "/şarj", "/bayraklar", "/bildirim", "/ayril"];
const GUEST_BUTTONS = ["go", "again", "first", "flags", "clip", "clipok", "clipno", "leave", "no"];
const MAX_GUESTS = 10;
const INVITE_MS = DAY;

const FRESH = () => ({ owner: null, claim: random(20), seen: [], places: [], rev: 1, next: 1, minutes: 10 });

function random(n) {
  let s = "";
  while (s.length < n) {
    const b = crypto.getRandomValues(new Uint8Array(1))[0];
    if (b < 248) s += LETTERS[b % LETTERS.length];
  }
  return s;
}

async function sha256(text) {
  const d = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(d)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

const json = (o, status = 200) => new Response(JSON.stringify(o), { status, headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });
const keys = (rows) => ({ inline_keyboard: rows.map((r) => r.map(([text, callback_data]) => ({ text, callback_data }))) });
const clock = (ms) => new Date(ms).toLocaleString("tr-TR", { timeZone: "Europe/Istanbul", day: "numeric", month: "long", hour: "2-digit", minute: "2-digit" });
const num = (v, digits = 0) => (Number.isFinite(v) ? v.toLocaleString("tr-TR", { minimumFractionDigits: digits, maximumFractionDigits: digits }) : null);
const span = (ms) => (ms < 90 * SECOND ? `${Math.round(ms / SECOND)} sn` : ms < 60 * MINUTE ? `${Math.round(ms / MINUTE)} dk` : `${Math.floor(ms / (60 * MINUTE))} sa ${Math.round((ms / MINUTE) % 60)} dk`);
const REASONS = { SHOCK: "darbe", KNOCK: "darbe", MOTION: "hareket", BRAKE: "sert fren", BUTTON: "düğme" };
const megabytes = (b) => `${num(b / 1e6, b < 9.95e6 ? 1 : 0)} MB`;
/** The time on the car's own clock. */
const carClock = (e) => {
  const f = { day: "numeric", month: "long", hour: "2-digit", minute: "2-digit" };
  try {
    return new Date(e.at).toLocaleString("tr-TR", { ...f, timeZone: e.zone });
  } catch {
    return clock(e.at);
  }
};
/** What an event tells about itself, one line each: drive or sentry and when, the street, a link to the map. Unknown lines are left out. */
const about = (e) => [
  [typeof e.sentry === "boolean" && (e.sentry ? "Sentry" : "Sürüş"), Number.isFinite(e.at) && carClock(e)].filter(Boolean).join(" · "),
  typeof e.street === "string" && e.street.slice(0, 100),
  isPoint(e) && `https://www.google.com/maps/search/?api=1&query=${e.lat.toFixed(5)},${e.lon.toFixed(5)}`,
].filter(Boolean);
const where = (e, when) => (isPoint(e) ? "\n" + about(e).join("\n") : when);
const isPoint = (p) => Number.isFinite(p?.lat) && Number.isFinite(p?.lon) && Math.abs(p.lat) <= 90 && Math.abs(p.lon) <= 180;
const listed = (stops) => stops.map((s, i) => `${i + 1}. ${s.name}`).join("\n");

export default {
  async fetch(request, env) {
    const path = new URL(request.url).pathname;
    if (path === "/" || path === "/telegram" || path.startsWith("/car/")) {
      return env.ROOM.get(env.ROOM.idFromName("bot")).fetch(request);
    }
    return new Response("Not found", { status: 404 });
  },
};

export class Room {
  constructor(ctx, env) {
    this.store = ctx.storage;
    this.env = { ...env, BOT_TOKEN: (env.BOT_TOKEN ?? "").trim() };
    this.net = env.FETCH ?? ((...a) => fetch(...a));
    this.now = env.NOW ?? Date.now;
    this.s = null;
  }

  /** The same bot talking with person [id]. Nothing may be assigned on it but through [root]. */
  as(id) {
    const v = Object.create(this.root);
    v.who = id;
    return v;
  }

  get root() {
    return Object.hasOwn(this, "who") ? Object.getPrototypeOf(this) : this;
  }

  /** What is being talked about with this person. */
  get chat() {
    const all = (this.s.chats ??= {});
    return (all[this.who ?? this.s.owner] ??= {});
  }

  get guest() {
    return this.who !== undefined && this.who !== this.s.owner;
  }

  guests() {
    return this.s.guests ?? [];
  }

  knows(id) {
    return id === this.s.owner || this.guests().some((g) => g.id === id);
  }

  /** Whoever has not switched the notices off. */
  async tellAll(text, markup) {
    for (const id of [this.s.owner, ...this.guests().map((g) => g.id)]) {
      if (id && !this.s.chats?.[id]?.mute) await this.as(id).say(text, markup);
    }
  }

  async load() {
    if (this.s) return;
    const saved = await this.store.get("state");
    this.s ??= saved ?? FRESH();
    this.carAt ??= (await this.store.get("carAt")) ?? 0;
    // What the car and its video engine said last. Told again all the time, so it is written down rarely.
    this.info ??= (await this.store.get("info")) ?? {};
  }

  /** Writes the state and sets the clock for whatever is due next. */
  async save() {
    await this.store.put("state", this.s);
    const { target: t, last } = this.s;
    const due = [];
    if (t?.status === "pending") due.push(t.warned ? t.until : Math.min(t.at + NO_ANSWER_MS, t.until));
    else if (t) due.push(t.at + KEEP_MS);
    for (const l of this.s.locates ?? []) due.push(l.until);
    if (last) due.push(last.at + KEEP_MS);
    if (this.s.clip) due.push(this.s.clip.until);
    if (due.length) await this.store.setAlarm(Math.max(Math.min(...due), this.now() + 100));
    else await this.store.deleteAlarm();
  }

  async alarm() {
    await this.load();
    const { s } = this;
    const now = this.now();
    const t = s.target;
    if (t?.status === "pending" && now >= t.until) {
      s.last = { stops: t.stops, fromStart: t.fromStart, at: now, by: t.by };
      s.target = null;
      await this.save();
      await this.as(t.by ?? s.owner).say("Araca ulaşılamadı, konum iptal edildi.", keys([[["🔁 Yeniden gönder", "again"]]]));
    } else if (t?.status === "pending" && !t.warned && now >= t.at + NO_ANSWER_MS) {
      t.warned = true;
      await this.save();
      await this.as(t.by ?? s.owner).say(`Araca ulaşılamıyor, ${s.minutes} dakika boyunca yeniden denenecek.`);
    } else if (t && t.status !== "pending" && now >= t.at + KEEP_MS) {
      s.target = null;
    }
    if (s.last && now >= s.last.at + KEEP_MS) s.last = null;
    const late = (s.locates ?? []).filter((l) => now >= l.until);
    if (late.length) s.locates = s.locates.filter((l) => !late.includes(l));
    for (const l of late) {
      if (l.show) await this.as(l.by).showParked();
      else await this.as(l.by).offerParked(l.name);
    }
    if (s.clip && now >= s.clip.until) {
      const by = s.clip.by ?? s.owner;
      s.clip = null;
      await this.as(by).say("Video alınamadı. Ünite uykuda ya da internetsiz olabilir.");
    }
    await this.save();
  }

  async fetch(request) {
    await this.load();
    const url = new URL(request.url);
    if (url.pathname === "/") return this.setupPage(url.origin);
    if (request.method !== "POST") return json({ error: "method" }, 405);
    if (url.pathname === "/telegram") {
      if (!this.env.BOT_TOKEN || request.headers.get("X-Telegram-Bot-Api-Secret-Token") !== (await this.hookSecret())) return json({ error: "secret" }, 403);
      await this.onUpdate(await request.json(), url.origin);
      return json({ ok: true });
    }
    if (url.pathname === "/car/pair") return this.pair(await request.json().catch(() => ({})));
    const token = /^Bearer (\S+)$/.exec(request.headers.get("Authorization") ?? "")?.[1];
    if (!token || !this.s.car || (await sha256(token)) !== this.s.car) return json({ error: "unpaired" }, 401);
    // The video engine runs on while the app, which takes destinations, does not.
    if (url.pathname === "/car/engine") return this.engine(await request.json().catch(() => ({})));
    if (url.pathname === "/car/clip") return this.clip(request, url.searchParams.get("name") ?? "");
    this.carAt = this.now();
    await this.store.put("carAt", this.carAt);
    if (url.pathname === "/car/sync") return this.sync(await request.json().catch(() => ({})));
    if (url.pathname === "/car/file") return this.file(request, url.searchParams.get("name") ?? "dosya.csv");
    return json({ error: "path" }, 404);
  }

  // ------------------------------------------------------------------ Telegram

  hookSecret() {
    return sha256("webhook:" + this.env.BOT_TOKEN);
  }

  async api(method, body) {
    const form = body instanceof FormData;
    try {
      const r = await this.net(`https://api.telegram.org/bot${this.env.BOT_TOKEN}/${method}`, {
        method: "POST", body: form ? body : JSON.stringify(body), headers: form ? {} : { "Content-Type": "application/json" },
      });
      return await r.json();
    } catch {
      return { ok: false };
    }
  }

  async say(text, markup) {
    const to = this.who ?? this.s.owner;
    if (!to) return;
    return this.api("sendMessage", { chat_id: to, text, link_preview_options: { is_disabled: true }, ...(markup ? { reply_markup: markup } : {}) });
  }

  /** The buttons under the chat: one per saved place. */
  keyboard() {
    const names = this.s.places.map((p) => ({ text: "📍 " + p.name }));
    const rows = [];
    for (let i = 0; i < names.length; i += 2) rows.push(names.slice(i, i + 2));
    rows.push(this.guest ? [{ text: LIST }] : [{ text: NEW_PLACE }, { text: LIST }]);
    return { keyboard: rows, resize_keyboard: true, is_persistent: true };
  }

  async setupPage(origin) {
    const page = (title, body) => new Response(
      `<!doctype html><html lang="tr"><meta charset="utf-8"><meta name="viewport" content="width=device-width"><meta name="robots" content="noindex"><title>BYD Trip Tracker bot</title>` +
      `<body style="font:18px system-ui;max-width:32em;margin:3em auto;padding:0 1em;line-height:1.5"><h1 style="font-size:1.3em">${title}</h1>${body}</body></html>`,
      { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } },
    );
    if (!this.env.BOT_TOKEN) return page("Bot anahtarı eksik", "<p>Cloudflare'de bu Worker'ın Settings → Variables and Secrets bölümüne BOT_TOKEN adlı gizli değeri ekleyin, sonra bu sayfayı yenileyin.</p>");
    if (this.s.owner) {
      await this.hook(origin);
      return page("Bot kurulu", "<p>Bot sahibine bağlı ve çalışıyor. Araç için kod gerekiyorsa Telegram'da bota /arac yazın.</p>");
    }
    const me = await this.api("getMe", {});
    if (!me.ok) return page("Bot anahtarı kabul edilmedi", "<p>Telegram bu anahtarı tanımıyor. @BotFather'ın verdiği anahtarı Cloudflare'de BOT_TOKEN olarak yeniden girin, sonra bu sayfayı yenileyin.</p>");
    const hook = await this.hook(origin);
    if (!hook.ok) return page("Telegram bağlantısı kurulamadı", "<p>Bir dakika sonra bu sayfayı yenileyin.</p>");
    await this.save();
    const link = `https://t.me/${encodeURIComponent(me.result.username)}?start=${this.s.claim}`;
    return page("Bot hazır", `<p>Aşağıdaki düğme Telegram'ı açar. Orada <b>Başlat</b>'a basın. Botu ilk başlatan sahibi olur, bu yüzden bu sayfayı kimseyle paylaşmayın.</p>` +
      `<p><a href="${link}" style="display:inline-block;background:#2a8bd6;color:#fff;padding:.7em 1.2em;border-radius:.5em;text-decoration:none">Telegram'da aç</a></p>`);
  }

  async hook(origin) {
    return this.api("setWebhook", {
      url: origin + "/telegram", secret_token: await this.hookSecret(), max_connections: 1, allowed_updates: ["message", "callback_query"],
    });
  }

  async onUpdate(u, origin) {
    const { s } = this;
    // Telegram sends an update again when the answer got lost.
    if (s.seen.includes(u.update_id)) return;
    s.seen = [...s.seen, u.update_id].slice(-50);
    const from = u.message?.from?.id ?? u.callback_query?.from?.id;
    const chat = u.message?.chat ?? u.callback_query?.message?.chat;
    if (chat?.type !== "private") return;
    if (!s.owner) {
      if (u.message?.text === "/start " + s.claim) {
        s.owner = from;
        s.claim = null;
        await this.as(from).greet(origin);
        await this.save();
      }
      return;
    }
    const me = this.as(from);
    if (!this.knows(from)) {
      // A stranger gets no answer, unless they hold an invitation.
      if (u.message?.text?.startsWith("/start ")) await me.knock(u.message.text.slice(7).trim(), u.message.from);
      await this.save();
      return;
    }
    try {
      if (u.callback_query) {
        await this.api("answerCallbackQuery", { callback_query_id: u.callback_query.id });
        await me.onButton(u.callback_query.data ?? "");
      } else if (u.message) {
        await me.onMessage(u.message, origin);
      }
    } catch (e) {
      console.error(e?.message);
      await me.say("Bir şeyler ters gitti. Lütfen yeniden gönderin.");
    }
    await this.save();
  }

  // ------------------------------------------------------------------ People

  /** Somebody opens an invitation: it is used up, and the owner decides. */
  async knock(code, person) {
    const { s } = this;
    const i = s.invite;
    if (!i || i.v !== code || this.now() > i.until) return;
    s.invite = null;
    const name = [person.first_name, person.last_name].filter(Boolean).join(" ").trim().slice(0, 40) || "Adsız";
    s.knocks = [...(s.knocks ?? []).filter((k) => k.id !== this.who), { id: this.who, name, until: this.now() + INVITE_MS }].slice(-MAX_GUESTS);
    await this.say("İsteğiniz bot sahibine iletildi. Onaylanınca buradan haber verilecek.");
    await this.as(s.owner).say(`${name}${person.username ? ` (@${person.username})` : ""} botu kullanmak istiyor. Onaylarsanız araca konum gönderebilir, aracın yerini görebilir ve videoları isteyebilir.`,
      keys([[["Onayla", "admit:" + this.who], ["Reddet", "refuse:" + this.who]]]));
  }

  async showPeople() {
    const g = this.guests();
    return this.say(g.length ? "Sizden başka botu kullanabilenler:" : "Botu şu an yalnızca siz kullanabiliyorsunuz.",
      keys([...g.map((p) => [["❌ " + p.name + " çıkar", "expel:" + p.id]]), [["➕ Kişi davet et", "invite"]]]));
  }

  async invite() {
    const { s } = this;
    if (this.guests().length >= MAX_GUESTS) return this.say(`En çok ${MAX_GUESTS} kişi eklenebilir.`);
    const me = await this.api("getMe", {});
    if (!me.ok) return this.say("Telegram'a ulaşılamadı. Biraz sonra yeniden deneyin.");
    s.invite = { v: random(24), until: this.now() + INVITE_MS };
    await this.say("Aşağıdaki linki ekleyeceğiniz kişiye gönderin. Link bir kez kullanılabilir ve 24 saat geçerlidir. Kişi linke basıp Başlat'a dokununca size sorulacak.");
    return this.say(`https://t.me/${me.result.username}?start=${s.invite.v}`);
  }

  async admit(id) {
    const { s } = this;
    const k = (s.knocks ?? []).find((x) => x.id === id && this.now() < x.until);
    s.knocks = (s.knocks ?? []).filter((x) => x.id !== id);
    if (!k) return this.say("Bu istek artık geçerli değil. Yeni bir davet gönderin.");
    if (this.guests().length >= MAX_GUESTS) return this.say(`En çok ${MAX_GUESTS} kişi eklenebilir.`);
    s.guests = [...this.guests(), { id, name: k.name }];
    const them = this.as(id);
    await them.say(`Merhaba! Artık bu botu kullanabilirsiniz.\n\n${GUEST_HELP}`, them.keyboard());
    return this.say(`${k.name} artık botu kullanabilir. Çıkarmak için /kisiler yazın.`);
  }

  async refuse(id) {
    const { s } = this;
    if (!(s.knocks ?? []).some((x) => x.id === id)) return this.say("Bu istek artık geçerli değil.");
    s.knocks = s.knocks.filter((x) => x.id !== id);
    await this.as(id).say("İsteğiniz kabul edilmedi.");
    return this.say("Reddedildi.");
  }

  /** From now on a stranger, and what they still waited for is dropped. */
  remove(id) {
    const { s } = this;
    const g = this.guests().find((x) => x.id === id);
    if (!g) return null;
    s.guests = s.guests.filter((x) => x !== g);
    if (s.chats) delete s.chats[id];
    if (s.target?.by === id) s.target = null;
    if (s.last?.by === id) s.last = null;
    if (s.clip?.by === id) s.clip = null;
    s.locates = (s.locates ?? []).filter((l) => l.by !== id);
    return g.name;
  }

  async farewell(id, text) {
    return this.api("sendMessage", { chat_id: id, text, reply_markup: { remove_keyboard: true } });
  }

  async greet(origin) {
    if (this.guest) return this.say(GUEST_HELP, this.keyboard());
    await this.say(`Merhaba! Bu bot yalnızca size ve eklediğiniz kişilere cevap verir.\n\n${HELP}`, this.keyboard());
    await this.giveCode(origin);
  }

  async giveCode(origin) {
    const code = random(8);
    this.s.code = { v: code, until: this.now() + CODE_MS, tries: 0 };
    await this.say(`Aracı eşleştirmek için uygulamada Ayarlar → Telegram bölümüne girin:\n\nBot adresi: ${origin.replace(/^https:\/\//, "")}\nEşleştirme kodu: ${code.slice(0, 4)}-${code.slice(4)}\n\nKod 30 dakika geçerli. Yeni kod için /arac yazın.`);
  }

  async onMessage(m, origin) {
    const { s } = this;
    const { chat } = this;
    const talk = chat.talk && this.now() < chat.talk.until ? chat.talk : null;
    const text = (m.text ?? m.caption ?? "").trim();

    if (m.location) {
      const p = { name: m.venue?.title ?? `${m.location.latitude.toFixed(5)}, ${m.location.longitude.toFixed(5)}`, lat: m.location.latitude, lon: m.location.longitude };
      chat.talk = null;
      if (talk?.kind === "where") return this.savePlace(talk.name, p);
      return this.send([p]);
    }
    if (!text) return this.say("Bunu anlayamadım. Google Maps linki, enlem boylam ya da konum gönderin.");

    if (text.startsWith("/")) {
      chat.talk = null;
      return this.onCommand(text, origin);
    }
    if (text === NEW_PLACE && !this.guest) {
      chat.talk = { kind: "name", until: this.now() + TALK_MS };
      return this.say("Konumun adı ne olsun? Örneğin: Ev");
    }
    if (text === LIST) return this.showPlaces();
    const button = text.startsWith("📍 ") && s.places.find((p) => p.name === text.slice(3).trim());
    if (button) {
      chat.talk = null;
      return this.send([{ name: button.name, lat: button.lat, lon: button.lon }]);
    }

    const form = this.guest ? null : saveForm(text);
    if (form) {
      chat.talk = null;
      if (!form.name) {
        chat.talk = { kind: "name", until: this.now() + TALK_MS };
        return this.say("Konumun adı ne olsun? Örneğin: Ev");
      }
      return this.saveFrom(form.name, text, form.here);
    }

    if (talk) {
      chat.talk = null;
      if (talk.kind === "name") {
        const name = text.split("\n")[0].slice(0, 40);
        if (!placeId(name)) return this.say("Bu ad kullanılamıyor. Harf ya da rakam içeren bir ad yazın.");
        // The place was sent first and only its name was missing.
        if (talk.place) return this.savePlace(name, talk.place);
        return this.askWhere(name);
      }
      if (talk.kind === "where") return this.saveFrom(talk.name, text, /(mevcut|su anki) konum/.test(plain(text)));
      if (talk.kind === "rename") return this.rename(talk.n, text.split("\n")[0].slice(0, 40));
    }

    const found = await stopsOf(text, this.net);
    if (found.count) {
      if (found.failed) await this.say(found.failed === 1 ? "Linklerden biri okunamadı, içinde konum yok." : `${found.failed} link okunamadı, içlerinde konum yok.`);
      // With one stop missing the route would be a wrong one.
      if (found.failed || !found.stops.length) return this.say("Araca bir şey gönderilmedi. Yerin linkini ya da enlem ve boylamını gönderin.");
      if (found.tooMany) await this.say("Bir rotada en çok 10 durak olabilir. İlk 10 durak alındı.");
      return this.send(found.stops, found.fromStart);
    }

    const asked = askedFor(text) ?? text;
    const hits = s.places.filter((p) => means(asked, p.name));
    if (hits.length === 1) return this.send([{ name: hits[0].name, lat: hits[0].lat, lon: hits[0].lon }]);
    if (askedFor(text) !== null || hits.length) {
      const near = hits.length ? hits : closest(asked, s.places);
      if (near.length) return this.say("Hangi konum?", keys(near.map((p) => [["📍 " + p.name, "go:" + p.n]])));
      if (this.guest) return this.say(`"${asked}" adıyla kayıtlı bir konum yok.`, this.keyboard());
      return this.say(`"${asked}" adıyla kayıtlı bir konum yok. Kaydetmek için ${NEW_PLACE} düğmesine basın.`, this.keyboard());
    }
    return this.say("Bunu anlayamadım.\n\n" + (this.guest ? GUEST_HELP : HELP), this.keyboard());
  }

  async onCommand(text, origin) {
    const { s } = this;
    const [cmd, arg = ""] = text.split(/\s+/);
    const command = cmd.replace(/@.*/, "").toLowerCase();
    if (this.guest && !GUEST_COMMANDS.includes(command)) return this.say(GUEST_HELP, this.keyboard());
    switch (command) {
      case "/kisiler":
      case "/kişiler": return this.showPeople();
      case "/bildirim": {
        const off = !!this.chat.mute;
        return this.say(`Araç bildirimleri size ${off ? "gönderilmiyor" : "gönderiliyor"}.`, keys([[off ? ["Aç", "mute:0"] : ["Kapat", "mute:1"]]]));
      }
      case "/ayril": return this.guest ? this.say("Botu kullanmayı bırakmak istiyor musunuz?", keys([[["Evet, ayrıl", "leave"], ["Vazgeç", "no"]]])) : this.say(HELP, this.keyboard());
      case "/start": return this.greet(origin);
      case "/arac": return this.giveCode(origin);
      case "/konumlar": return this.showPlaces();
      case "/iptal":
        if (s.target?.status !== "pending" || (this.guest && s.target.by !== this.who)) return this.say("Bekleyen konum yok.");
        if (s.target.by && s.target.by !== this.who) await this.as(s.target.by).say("Gönderdiğiniz konumu bot sahibi iptal etti.");
        s.target = null;
        return this.say("Bekleyen konum iptal edildi.");
      case "/sure": {
        const n = Number(arg);
        if (!Number.isInteger(n) || n < 1 || n > 120) return this.say(`Araç kapalıyken ${s.minutes} dakika deneniyor. Değiştirmek için 1 ile 120 arasında bir sayı yazın, örneğin /sure 15`);
        s.minutes = n;
        return this.say(`Tamam, araca ulaşılamazsa ${n} dakika denenecek.`);
      }
      case "/durum":
        if (!s.car) return this.say("Araç henüz eşleştirilmedi. Kod için /arac yazın.");
        return this.say(this.stateText());
      case "/konum":
        if (!s.car) return this.say("Araç henüz eşleştirilmedi. Kod için /arac yazın.");
        if (!this.online()) return this.showParked();
        this.locate({ show: true });
        return this.say("Aracın konumu soruluyor.");
      case "/yolculuk": return this.say(this.tripText());
      case "/sarj":
      case "/şarj": return this.say(this.chargeText());
      case "/bayraklar": return this.showFlags();
      case "/sentry": {
        const want = { aç: true, ac: true, on: true, kapat: false, off: false }[arg.toLocaleLowerCase("tr")];
        if (want !== undefined) return this.wantSentry(want);
        const on = s.sentry?.on ?? this.info.engine?.sentry ?? this.info.sentry;
        return this.say(`Park kaydı (sentry) ${on === undefined ? "durumu henüz bilinmiyor" : on ? "açık" : "kapalı"}.`, keys([[["Aç", "sentry:1"], ["Kapat", "sentry:0"]]]));
      }
      case "/unut": return this.say("Kayıtlı konumlar, eklediğiniz kişiler, araç eşleştirmesi ve bekleyen konum silinsin mi?", keys([[["Evet, sil", "wipe"], ["Vazgeç", "no"]]]));
      default: return this.say(HELP, this.keyboard());
    }
  }

  /** Asks the car where it is, once for each person. */
  locate(what) {
    const { s } = this;
    s.locates = [...(s.locates ?? []).filter((l) => l.by !== this.who), { ...what, by: this.who, until: this.now() + 25 * SECOND }];
  }

  async onButton(data) {
    const { s, chat } = this;
    const [what, arg] = data.split(":");
    if (this.guest && !GUEST_BUTTONS.includes(what) && what !== "mute") return;
    const place = s.places.find((p) => p.n === Number(arg));
    switch (what) {
      case "invite": return this.invite();
      case "admit": return this.admit(Number(arg));
      case "refuse": return this.refuse(Number(arg));
      case "expel": {
        const g = this.guests().find((x) => x.id === Number(arg));
        return g ? this.say(`${g.name} çıkarılsın mı?`, keys([[["Evet, çıkar", "expelok:" + g.id], ["Vazgeç", "no"]]])) : this.showPeople();
      }
      case "expelok": {
        const name = this.remove(Number(arg));
        if (!name) return this.showPeople();
        await this.farewell(Number(arg), "Bot sahibi sizi çıkardı. Bu botu artık kullanamazsınız.");
        return this.say(`${name} artık botu kullanamaz.`);
      }
      case "leave": {
        if (!this.guest) return;
        const id = this.who;
        const name = this.remove(id);
        await this.farewell(id, "Ayrıldınız. Yeniden katılmak için bot sahibinden davet isteyin.");
        return name && this.as(s.owner).say(`${name} botu kullanmayı bıraktı.`);
      }
      case "mute":
        chat.mute = arg === "1";
        return this.say(chat.mute ? "Araç bildirimleri kapatıldı." : "Araç bildirimleri açıldı.");
      case "go": return place ? this.send([{ name: place.name, lat: place.lat, lon: place.lon }]) : this.say("Bu konum artık kayıtlı değil.");
      case "place": return place && this.say(place.name, keys([[["🧭 Yol tarifi", "go:" + place.n]], [["✏️ Yeniden adlandır", "rename:" + place.n], ["🗑 Sil", "delete:" + place.n]]]));
      case "rename":
        if (!place) return;
        chat.talk = { kind: "rename", n: place.n, until: this.now() + TALK_MS };
        return this.say(`"${place.name}" için yeni ad?`);
      case "delete":
        if (!place) return;
        s.places = s.places.filter((p) => p !== place);
        s.rev++;
        return this.say(`${place.name} silindi.`, this.keyboard());
      case "again":
        if (!s.last || (s.last.by ?? s.owner) !== this.who) return this.say("Bu konum artık saklanmıyor. Yeniden gönderin.");
        return this.send(s.last.stops, s.last.fromStart);
      case "first":
        if (s.target?.id !== arg || (s.target.by ?? s.owner) !== this.who || s.target.stops.length < 2) return this.say("Bu konumun yerine yenisi geldi.");
        return this.send(s.target.stops.slice(1));
      case "keep":
        if (!chat.recent) return this.say("Bu konum artık saklanmıyor. Yeniden gönderin.");
        chat.talk = { kind: "name", place: chat.recent, until: this.now() + TALK_MS };
        return this.say("Konumun adı ne olsun?");
      case "save": {
        const d = chat.draft;
        chat.draft = null;
        return d && this.savePlace(d.name, d, true);
      }
      case "flags": return this.showFlags();
      case "sentry": return this.wantSentry(arg === "1");
      case "clip": return this.askClip(Number(arg));
      case "clipok": return this.sendClip(Number(arg));
      case "clipno":
        chat.clipAsk = null;
        return this.say("Video istenmedi.");
      case "wipe":
        for (const g of this.guests()) await this.farewell(g.id, "Bot sahibi botu sıfırladı. Bu botu artık kullanamazsınız.");
        this.root.s = { ...FRESH(), owner: s.owner, claim: null, seen: s.seen, rev: s.rev + 1 };
        this.root.carAt = 0;
        await this.store.delete("carAt");
        this.root.info = {};
        await this.store.delete("info");
        return this.say("Her şey silindi.", this.keyboard());
      case "no":
        chat.draft = null;
        return this.say("Tamam, bir şey değişmedi.");
    }
  }

  // ------------------------------------------------------------------ The state of the car

  /** Keeps what the car told. Written down when it changed much, or after a minute. */
  async keep(part, urgent = false) {
    Object.assign(this.info, part);
    if (!urgent && this.now() - (this.infoAt ?? 0) < MINUTE) return;
    this.root.infoAt = this.now();
    await this.store.put("info", this.info);
  }

  stateText() {
    const { car, engine } = this.info;
    const e = engine?.status;
    const engineNewer = (engine?.at ?? 0) > (car?.at ?? 0);
    const of = (a, b) => (engineNewer ? a ?? b : b ?? a);
    const volts = of(e?.volts, car?.volts);
    const battery = of(e?.batteryPct, car?.battery);
    const fuel = of(e?.fuelPct, car?.fuel);
    const at = Math.max(engine?.at ?? 0, car?.at ?? 0);
    const mode = { DRIVE: "sürüş kaydediliyor", SENTRY: "sentry açık, çevre izleniyor", TEST: "algılama testi açık", LOOK: "canlı görüntü", IDLE: "kayıt yok" }[e?.mode];
    const why = { LOW_12V: "12 V aküsü düşük", LOW_BATTERY: "batarya düşük", UNREADABLE: "akü voltajı okunamıyor", TIME: "süresi doldu" }[e?.stopped];
    return [
      this.online() ? "Araç şu an bağlı." : this.carAt ? `Araç şu an bağlı değil. Son bağlantı: ${clock(this.carAt)}` : "Araç henüz bağlanmadı.",
      volts != null && `12 V: ${num(volts, 1)} V`,
      battery != null && `Batarya: %${num(battery)}`,
      fuel != null && `Yakıt: %${num(fuel)}`,
      car?.range != null && `Menzil: ${num(car.range)} km`,
      car?.odometer != null && `Toplam: ${num(car.odometer)} km`,
      car?.notes?.length && `Uyarı: ${car.notes.join(", ")}`,
      mode && `Kamera: ${mode}${why ? ` (${why})` : ""}`,
      e?.error && `Kamera hatası: ${String(e.error).slice(0, 120)}`,
      e?.freeBytes > 0 && `Boş alan: ${num(e.freeBytes / 1e9, 1)} GB, videolar ${num(e.usedBytes / 1e9, 1)} GB, bayraklı ${e.flagged}`,
      at > 0 && `Veri zamanı: ${clock(at)}`,
    ].filter(Boolean).join("\n");
  }

  tripText() {
    const t = this.info.trip;
    if (!t) return "Henüz bir sürüş bilgisi yok. Araç bağlandığında gelir.";
    return [
      `Son sürüş: ${clock(t.start)} – ${clock(t.end)}`,
      `Mesafe: ${num(t.km, 1)} km, süre: ${span(t.ms)}`,
      `Ortalama ${num(t.avg)} km/sa, en yüksek ${num(t.max)} km/sa`,
      t.kwh != null && `Elektrik (net): ${num(t.kwh, 1)} kWh`,
      t.fuel != null && `Yakıt: ${num(t.fuel, 2)} L`,
      t.from != null && t.to != null && `Batarya: %${num(t.from)} → %${num(t.to)}`,
    ].filter(Boolean).join("\n");
  }

  chargeText() {
    const e = this.info.engine;
    const fresh = e && this.now() - e.at < 2 * MINUTE ? e.status : null;
    const c = this.info.car && this.now() - this.info.car.at < 2 * MINUTE ? this.info.car : null;
    const kw = fresh?.chargeKw ?? c?.chargeKw;
    const left = fresh?.chargeLeftMin ?? c?.chargeLeftMin;
    const now = kw > 0 ? [`Şu an şarj oluyor: ${num(kw, 1)} kW${left ? `, kalan ${span(left * MINUTE)}` : ""}`] : [];
    const list = (this.info.charges ?? []).map((x) => `${clock(x.at)}: %${num(x.from)} → %${num(x.to)}, ${num(x.kwh, 1)} kWh`);
    return [...now, ...(list.length ? ["Son şarjlar:", ...list] : now.length ? [] : ["Henüz bir şarj kaydı yok."])].join("\n");
  }

  async showParked() {
    const { s } = this;
    if (!s.parked) return this.say("Araca ulaşılamıyor ve son park yeri bilinmiyor.");
    await this.api("sendLocation", { chat_id: this.who ?? s.owner, latitude: s.parked.lat, longitude: s.parked.lon });
    return this.say(`Son park yeri, ${clock(s.parked.at)}.`);
  }

  async wantSentry(on) {
    const { s } = this;
    if (!s.car) return this.say("Araç henüz eşleştirilmedi. Kod için /arac yazın.");
    s.sentry = { on, at: this.now() };
    return this.say(`Sentry ${on ? "açılacak" : "kapatılacak"}. Ünite uyanık ve internete bağlıysa birkaç saniye, değilse bağlandığında.`);
  }

  /** What the car still has to be told about the sentry, or undefined. */
  async sentryNews(now) {
    const { s } = this;
    const w = s.sentry;
    if (!w) return undefined;
    if (this.now() - w.at > WANT_MS) {
      s.sentry = null;
      await this.save();
      return undefined;
    }
    if (now !== w.on) return w.on;
    s.sentry = null;
    await this.save();
    await this.say(w.on ? "Sentry açıldı. Araç kapatılınca çalışmaya başlar." : "Sentry kapatıldı.");
    return undefined;
  }

  async showFlags() {
    const list = this.info.engine?.flags ?? [];
    if (!list.length) return this.say("Bayraklı video yok.");
    return this.say("Bayraklı videolar. Birini seçerseniz göndermeden önce bir kez daha sorulur.",
      keys(list.map((f) => [[`${clock(f.at)} · ${REASONS[f.reason] ?? "kayıt"} · ${megabytes(f.size)}`, "clip:" + f.at]])));
  }

  async askClip(at) {
    const f = (this.info.engine?.flags ?? []).find((x) => x.at === at);
    if (!f) return this.say("Bu video artık listede değil.");
    if (f.size > MAX_CLIP) return this.say("Bu video Telegram için çok büyük. Araçta ya da web arayüzünden izleyebilirsiniz.");
    this.chat.clipAsk = at;
    return this.say(`Emin misiniz? Bu dosyanın boyutu ${megabytes(f.size)}. Aracın internet kotasından gider.`,
      keys([[["Evet, gönder", "clipok:" + at], ["Hayır", "clipno"]]]));
  }

  /** Only after the question with the size, and only once for each. */
  async sendClip(at) {
    const f = (this.info.engine?.flags ?? []).find((x) => x.at === at);
    if (this.chat.clipAsk !== at || !f) return this.say("Bu soru artık geçerli değil. Videoyu /bayraklar listesinden yeniden seçin.");
    this.chat.clipAsk = null;
    // One after the other: the car's line is slow, and the answer carries only the name.
    if (this.s.clip) return this.say("Şu an başka bir video gönderiliyor. Birkaç dakika sonra yeniden deneyin.");
    this.s.clip = { name: f.name, by: this.who, asked: false, until: this.now() + CLIP_MS };
    return this.say("Video araçtan isteniyor.");
  }

  /**
   * The video engine in the car: {status, sentry, dashcam, flags, events: [{id, kind, detail, at}]}.
   * It may say the same event twice when an answer got lost.
   */
  async engine(b) {
    const { s } = this;
    const status = b.status && typeof b.status === "object" ? b.status : {};
    await this.keep({ engine: { at: this.now(), status, sentry: !!b.sentry, dashcam: !!b.dashcam, flags: Array.isArray(b.flags) ? b.flags.slice(0, 10) : [] } });
    let dirty = false;
    s.told ??= [];
    for (const e of Array.isArray(b.events) ? b.events.slice(0, 50) : []) {
      const id = String(e.id ?? "");
      if (!id || s.told.includes(id)) continue;
      s.told = [...s.told, id].slice(-100);
      dirty = true;
      const when = Number.isFinite(e.at) && Math.abs(this.now() - e.at) > 2 * MINUTE ? ` (${clock(e.at)})` : "";
      switch (e.kind) {
        case "flag":
          await this.tellAll([`Yeni bir bayraklı kayıt var: ${REASONS[e.detail] ?? "kayıt"}`, ...(typeof e.sentry === "boolean" ? about(e) : when ? [when.trim()] : [])].join("\n"),
            keys([[["Listele", "flags"]]]));
          break;
        case "quota":
          if (this.now() - (s.quotaAt ?? -DAY) < DAY) break;
          s.quotaAt = this.now();
          await this.say(`${Number(e.detail) || 5} GB kota doldu, eski videolar silinerek üzerine yazılıyor. Lütfen depolamanızı kontrol edin.`);
          break;
        case "power": await this.tellAll(`Akü çok düşük, kayıt durduruluyor.${where(e, when)}`); break;
        case "blind": await this.tellAll(`Akü voltajı okunamadığı için park kaydı çalışmıyor.${where(e, when)}`); break;
        case "time": await this.tellAll(`Park kaydının süresi doldu, kayıt durdu.${where(e, when)}`); break;
        case "unlocked": await this.tellAll(`Araç kilitlenmemiş görünüyor.${where(e, when)}`); break;
      }
    }
    const out = { ok: true };
    const sentry = await this.sentryNews(!!b.sentry);
    if (sentry !== undefined) out.sentry = sentry;
    if (s.clip && !s.clip.asked) {
      s.clip.asked = true;
      out.send = s.clip.name;
      dirty = true;
    }
    if (dirty) await this.save();
    return json(out);
  }

  /** A video that somebody asked for. It goes only to them. Anything else is not passed on. */
  async clip(request, name) {
    const { s } = this;
    if (!s.clip || s.clip.name !== name) return json({ error: "unasked" }, 403);
    if (Number(request.headers.get("Content-Length") ?? 0) > MAX_CLIP) return json({ error: "size" }, 413);
    const data = await request.arrayBuffer();
    if (data.byteLength > MAX_CLIP) return json({ error: "size" }, 413);
    const by = s.clip.by ?? s.owner;
    s.clip = null;
    await this.save();
    const form = new FormData();
    form.set("chat_id", String(by));
    form.set("supports_streaming", "true");
    form.set("video", new Blob([data], { type: "video/mp4" }), name.replace(/[^\w.-]/g, "_").slice(-80));
    const r = await this.api("sendVideo", form);
    if (!r.ok) await this.as(by).say("Video Telegram'a yüklenemedi.");
    return r.ok ? json({ ok: true }) : json({ error: "telegram" }, 502);
  }

  // ------------------------------------------------------------------ Destinations

  online() {
    return this.now() - this.carAt < ONLINE_MS;
  }

  async send(stops, fromStart = false) {
    const { s, chat } = this;
    if (!s.car && this.guest) return this.say("Araç henüz bota bağlanmadı. Bot sahibine haber verin.");
    if (!s.car) return this.say("Araç henüz eşleştirilmedi. Önce uygulamada Ayarlar → Telegram bölümüne kodu girin. Kod için /arac yazın.");
    const t = s.target;
    const waiting = t && (t.status === "pending" || t.status === "received") && this.now() < Math.max(t.until, t.at + 2 * MINUTE);
    if (waiting && t.stops.length === stops.length && t.stops.every((x, i) => samePlace(x, stops[i]))) {
      return this.say(t.status === "pending" ? "Zaten gönderildi, aracın alması bekleniyor." : "Zaten gönderildi, araçta onay bekleniyor.");
    }
    const now = this.now();
    if (waiting && (t.by ?? s.owner) !== this.who) await this.as(t.by ?? s.owner).say("Başka biri araca yeni bir konum gönderdi, sizinkinin yerine geçti.");
    s.target = { id: random(10), by: this.who, stops, fromStart, status: "pending", at: now, until: now + s.minutes * MINUTE, warned: false };
    s.last = null;
    const one = stops.length === 1 ? stops[0] : null;
    chat.recent = one && isPoint(one) ? one : null;
    const known = one && s.places.some((p) => isPoint(one) && distanceM(p, one) < 50);
    const text = one ? `📍 ${one.name}\nAraca gönderiliyor.` : `Duraklar:\n${listed(stops)}\nAraca gönderiliyor.`;
    const buttons = fromStart ? [["İlk durağı çıkar", "first:" + s.target.id]] : chat.recent && !known && !this.guest ? [["💾 Bu konumu kaydet", "keep"]] : null;
    return this.say(text, buttons ? keys([buttons]) : undefined);
  }

  // ------------------------------------------------------------------ Saved places

  async showPlaces() {
    if (!this.s.places.length && this.guest) return this.say("Kayıtlı konum yok.");
    if (!this.s.places.length) return this.say(`Kayıtlı konum yok. Eklemek için ${NEW_PLACE} düğmesine basın.`, this.keyboard());
    if (this.guest) return this.say("Kayıtlı konumlar. Birine basınca araca gönderilir:", keys(this.s.places.map((p) => [["📍 " + p.name, "go:" + p.n]])));
    return this.say("Kayıtlı konumlar:", keys(this.s.places.map((p) => [["📍 " + p.name, "place:" + p.n]])));
  }

  async askWhere(name) {
    this.chat.talk = { kind: "where", name, until: this.now() + TALK_MS };
    return this.say(`"${name}" nerede? Google Maps linki, enlem boylam ya da Telegram konumu gönderin. Aracın bulunduğu yer için "mevcut konum" yazın.`);
  }

  /** Saves the place that [text] holds. [here]: where the car is now. */
  async saveFrom(name, text, here) {
    const { s, chat } = this;
    const found = await stopsOf(text, this.net);
    if (!found.count && here) {
      if (!s.car) return this.say("Araç henüz eşleştirilmedi. Kod için /arac yazın.");
      if (!this.online()) return this.offerParked(name);
      this.locate({ name });
      return this.say("Aracın konumu soruluyor.");
    }
    if (!found.count) return this.askWhere(name);
    const p = found.stops[0];
    if (!p) {
      await this.askWhere(name);
      return this.say("Bu link okunamadı, içinde konum yok.");
    }
    if (found.stops.length > 1) return this.say("Bu link birden fazla yer içeriyor. Kaydetmek için tek bir yer gönderin.");
    if (isPoint(p)) return this.savePlace(name, p);
    // Only a name in the link: look it up and let the person check.
    const hit = await this.search(p.name);
    if (!hit) {
      await this.askWhere(name);
      return this.say(`Linkte yalnızca bir ad var (${p.name}) ve yeri bulunamadı. Konumu Telegram'dan paylaşabilirsiniz.`);
    }
    chat.draft = { name, lat: hit.lat, lon: hit.lon };
    await this.api("sendLocation", { chat_id: this.who ?? s.owner, latitude: hit.lat, longitude: hit.lon });
    return this.say(`Linkte yalnızca bir ad var. Bulunan yer: ${hit.name}\n"${name}" olarak kaydedilsin mi?`, keys([[["Kaydet", "save"], ["Vazgeç", "no"]]]));
  }

  async search(query) {
    try {
      const r = await this.net("https://photon.komoot.io/api?limit=1&q=" + encodeURIComponent(query), { headers: { "User-Agent": "byd-trip-bot" } });
      const f = (await r.json()).features?.[0];
      const [lon, lat] = f.geometry.coordinates;
      const p = { name: [f.properties.name, f.properties.street, f.properties.city].filter(Boolean).join(", "), lat, lon };
      return isPoint(p) ? p : null;
    } catch {
      return null;
    }
  }

  async offerParked(name) {
    const { s, chat } = this;
    if (!s.parked) return this.say("Araca ulaşılamıyor ve son park yeri bilinmiyor. Araç çalışırken yeniden deneyin ya da konumu Telegram'dan paylaşın.");
    chat.draft = { name, lat: s.parked.lat, lon: s.parked.lon };
    return this.say(`Araca ulaşılamıyor. Son park yeri (${clock(s.parked.at)}) "${name}" olarak kaydedilsin mi?`, keys([[["Kaydet", "save"], ["Vazgeç", "no"]]]));
  }

  async savePlace(name, p, replace = false) {
    const { s, chat } = this;
    const id = placeId(name);
    if (!id) return this.askWhere("Yeni konum");
    const old = s.places.find((x) => x.id === id);
    if (old && !replace) {
      chat.draft = { name, lat: p.lat, lon: p.lon };
      return this.say(`${old.name} zaten kayıtlı. Yeni konumla değiştirilsin mi?`, keys([[["Değiştir", "save"], ["Vazgeç", "no"]]]));
    }
    if (!old && s.places.length >= MAX_PLACES) return this.say(`En çok ${MAX_PLACES} konum kaydedilebilir.`);
    this.put(name, p.lat, p.lon);
    const wait = !s.car ? "" : this.online() ? "" : " Araca ulaşılamıyor, araç bağlanınca listesine eklenecek.";
    return this.say(`${name} kaydedildi.${wait}`, this.keyboard());
  }

  put(name, lat, lon) {
    const { s } = this;
    const id = placeId(name);
    const old = s.places.find((x) => x.id === id);
    const p = { n: old?.n ?? s.next++, id, name, lat, lon };
    s.places = old ? s.places.map((x) => (x === old ? p : x)) : [...s.places, p];
    s.rev++;
  }

  async rename(n, name) {
    const { s } = this;
    const p = s.places.find((x) => x.n === n);
    if (!p) return this.say("Bu konum artık kayıtlı değil.");
    const id = placeId(name);
    if (!id) return this.say("Bu ad kullanılamıyor.");
    if (s.places.some((x) => x !== p && x.id === id)) return this.say(`${name} adıyla başka bir konum var. Önce onu silin ya da başka bir ad seçin.`);
    const old = p.name;
    s.places = s.places.map((x) => (x === p ? { ...p, id, name } : x));
    s.rev++;
    return this.say(`${old} artık ${name}.`, this.keyboard());
  }

  // ------------------------------------------------------------------ The car

  async pair(body) {
    const { s } = this;
    const c = s.code;
    const given = String(body.code ?? "").toUpperCase().replace(/[^A-Z0-9]/g, "");
    if (!c || this.now() > c.until || c.tries >= 8) return json({ error: "expired" }, 403);
    if (given !== c.v) {
      c.tries++;
      await this.save();
      return json({ error: "code" }, 403);
    }
    const token = random(40);
    s.car = await sha256(token);
    s.code = null;
    this.carAt = this.now();
    await this.store.put("carAt", this.carAt);
    await this.save();
    await this.say("Araç eşleştirildi. Artık konum gönderebilirsiniz.", this.keyboard());
    return json({ token });
  }

  /**
   * What the car did since the last time, and what is new for it. Everything may arrive twice.
   * {rev, changes: [{op: "put"|"add"|"delete", id, name, lat, lon}], events: [{target, type, ...}], here, parked}
   */
  async sync(b) {
    const { s } = this;
    let dirty = false;
    const added = [];
    for (const c of Array.isArray(b.changes) ? b.changes.slice(0, 200) : []) {
      const name = String(c.name ?? "").trim().slice(0, 40);
      const id = c.op === "delete" ? String(c.id ?? "") : placeId(name);
      const old = s.places.find((p) => p.id === id);
      if (c.op === "delete") {
        if (!old) continue;
        s.places = s.places.filter((p) => p !== old);
        s.rev++;
      } else {
        if (!id || !isPoint(c) || (old && c.op === "add") || (!old && s.places.length >= MAX_PLACES)) continue;
        if (old && old.name === name && old.lat === c.lat && old.lon === c.lon) continue;
        this.put(name, c.lat, c.lon);
        added.push(name);
      }
      dirty = true;
    }
    if (added.length) await this.say(`Araçta kaydedildi: ${added.join(", ")}`, this.keyboard());

    for (const e of Array.isArray(b.events) ? b.events.slice(0, 20) : []) {
      if (await this.onEvent(e)) dirty = true;
    }
    if (isPoint(b.parked) && b.parked.at && b.parked.at !== s.parked?.at) {
      s.parked = { lat: b.parked.lat, lon: b.parked.lon, at: Number(b.parked.at) };
      dirty = true;
    }
    if (s.locates?.length && isPoint(b.here)) {
      const all = s.locates;
      s.locates = [];
      for (const l of all) {
        if (l.show) await this.api("sendLocation", { chat_id: l.by, latitude: b.here.lat, longitude: b.here.lon });
        else await this.as(l.by).savePlace(l.name, b.here);
      }
      dirty = true;
    }
    if (dirty) await this.save();
    if (b.car && typeof b.car === "object") await this.keep({ car: { ...b.car, at: this.now() } });
    // A wheel or the small battery: said once a day.
    for (const n of Array.isArray(b.car?.notes) ? b.car.notes.slice(0, 5).map((x) => String(x).slice(0, 80)) : []) {
      const key = n.replace(/[\d.,]+/g, "#");
      s.notes ??= {};
      if (this.now() - (s.notes[key] ?? -DAY) < DAY) continue;
      s.notes[key] = this.now();
      await this.save();
      await this.say(`Araç uyarısı: ${n}. Lütfen kontrol edin.`);
    }
    if (b.trip && typeof b.trip === "object") await this.keep({ trip: b.trip, charges: Array.isArray(b.charges) ? b.charges.slice(0, 5) : [] }, true);
    if (typeof b.sentry === "boolean") this.info.sentry = b.sentry;

    const t = s.target;
    const out = { rev: s.rev };
    const sentry = typeof b.sentry === "boolean" ? await this.sentryNews(b.sentry) : undefined;
    if (sentry !== undefined) out.sentry = sentry;
    if (b.rev !== s.rev) out.places = s.places.map(({ id, name, lat, lon }) => ({ id, name, lat, lon }));
    if (t?.status === "pending" && this.now() < t.until) {
      out.target = { id: t.id, stops: t.stops, fromStart: !!t.fromStart };
      const g = this.guests().find((x) => x.id === t.by);
      if (g) out.target.from = g.name;
    }
    if (s.locates?.length) out.locate = true;
    return json(out);
  }

  async onEvent(e) {
    const t = this.s.target;
    if (!t || t.id !== e.target || t.status === e.type) return false;
    const me = this.as(t.by ?? this.s.owner);
    switch (e.type) {
      case "received":
        if (t.status !== "pending") return false;
        t.status = "received";
        await me.say(Number(e.dropped) > 0 ? "Araca iletildi, onay bekleniyor. İlk durak aracın yanında olduğu için çıkarıldı." : "Araca iletildi, onay bekleniyor.");
        return true;
      case "started":
        t.status = "started";
        await me.say("Yol tarifi başladı.");
        return true;
      case "cancelled":
        t.status = "cancelled";
        await me.say("Araçta iptal edildi.");
        return true;
      case "closed":
        t.status = "closed";
        await me.say("Araçta cevap verilmedi. Konum, Harita ekranında \"Gelen konum\" olarak duruyor.");
        return true;
      case "missing":
        this.s.target = null;
        await me.say(`Bulunamayan durak: ${String(e.name ?? "").slice(0, 120)}\nRota başlatılmadı. Bu yerin enlem ve boylamını ya da konumunu gönderin.`);
        return true;
    }
    return false;
  }

  async file(request, name) {
    const size = Number(request.headers.get("Content-Length") ?? 0);
    if (size > MAX_FILE) return json({ error: "size" }, 413);
    const data = await request.arrayBuffer();
    if (data.byteLength > MAX_FILE) return json({ error: "size" }, 413);
    const form = new FormData();
    form.set("chat_id", String(this.s.owner));
    form.set("caption", "Araçtan gönderilen dosya");
    form.set("document", new Blob([data], { type: "text/csv" }), name.replace(/[^\w.-]/g, "_").slice(-80));
    const r = await this.api("sendDocument", form);
    return r.ok ? json({ ok: true }) : json({ error: "telegram" }, 502);
  }
}


// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).

/** Names of saved places, as people write them in Turkish. The app has the same rules for [placeId]. */

const PLAIN = { ı: "i", ş: "s", ğ: "g", ç: "c", ö: "o", ü: "u", â: "a", î: "i", û: "u" };

/** Lower case, without accents, signs or double spaces: "İş Yeri" and "is yeri" are the same. */
export function plain(s) {
  return s.replace(/I/g, "ı").replace(/İ/g, "i").toLowerCase()
    .replace(/[ışğçöüâîû]/g, (c) => PLAIN[c])
    .replace(/['’`]/g, "")
    .replace(/[^\p{L}\p{N}]+/gu, " ").trim();
}

const HOME = ["ev", "evim", "home"];
const WORK = ["is", "isim", "is yeri", "is yerim", "isyeri", "isyerim", "work"];

/** Places with the same id are the same place; home and work have one whatever they are called. */
export function placeId(name) {
  const p = plain(name);
  if (HOME.includes(p)) return "home";
  if (WORK.includes(p)) return "work";
  return p.replace(/ /g, "-");
}

const SOFT = { k: "g", p: "b", c: "c", t: "d" };

/** Whether [word] is [name], bare or with the ending of "to": ev/eve, Serhatlar/Serhatlara, durak/durağa. */
export function means(word, name) {
  const w = plain(word);
  const n = plain(name);
  if (!n) return false;
  if (w === n) return true;
  const soft = n.slice(0, -1) + (SOFT[n.at(-1)] ?? n.at(-1));
  return [n, soft].some((stem) => w.startsWith(stem) && /^(e|a|ye|ya|ne|na|i|u|yi|yu)$/.test(w.slice(stem.length)));
}

function edits(a, b) {
  let row = Array.from({ length: b.length + 1 }, (_, i) => i);
  for (let i = 1; i <= a.length; i++) {
    const next = [i];
    for (let j = 1; j <= b.length; j++) next[j] = Math.min(row[j] + 1, next[j - 1] + 1, row[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
    row = next;
  }
  return row[b.length];
}

/** The saved places whose name is most like [word], best first. */
export function closest(word, places, max = 4) {
  const w = plain(word);
  return places
    .map((p) => {
      const n = plain(p.name);
      return { p, d: n.includes(w) || w.includes(n) ? 0 : edits(w, n) / Math.max(w.length, n.length, 1) };
    })
    .filter((x) => x.d <= 0.5)
    .sort((a, b) => a.d - b.d)
    .slice(0, max)
    .map((x) => x.p);
}

/** "Eve yol tarifi al" gives "eve"; null when the text does not ask for a route. */
export function askedFor(text) {
  const t = plain(text);
  const ask = "(?:yol tarifi|rota)(?: (?:al|baslat|olustur|ver|ciz|istiyorum))?";
  const m = new RegExp(`^(.+?) (?:icin )?(?:${ask}|git|gidelim|gotur)$`).exec(t) ?? new RegExp(`^${ask} (.+)$`).exec(t);
  return m ? m[1] : null;
}

/**
 * The three-line form that saves a place:
 *   Yeni konum kaydet: / Konum adı: Serhatlar / Konum linki: <link, coordinates or "mevcut konum">
 * Null when the text is something else.
 */
export function saveForm(text) {
  if (!/^(yeni )?konum (kaydet|ekle)/.test(plain(text))) return null;
  const name = /(?:^|\n|\s)(?:konum(?:un)?\s+)?ad[ıi]\s*[:：=]\s*(.+?)(?=\s*(?:\n|konum\s*(?:linki)?\s*[:：=]|$))/i.exec(text)?.[1]?.trim() ?? "";
  return { name: name.slice(0, 40), here: /(mevcut|su anki|bulundugum) (konum|yer)/.test(plain(text)) };
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).

/**
 * Finds places in what a person writes: Google Maps links, coordinates, or several of them in one
 * message. Google does not document what its short links open, so everything that is not found is
 * simply left out and the caller says so.
 *
 * A place is {name, lat, lon}, or {name} alone when a link only holds a name.
 */

const NUM = "-?\\d{1,3}(?:\\.\\d+)?";
const PAIR = new RegExp(`^\\s*(?:loc:)?\\s*(${NUM})\\s*,\\s*(${NUM})\\s*(?:\\((.*)\\))?\\s*$`);

export const MAX_STOPS = 10;

function at(lat, lon, name) {
  lat = Number(lat);
  lon = Number(lon);
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return null;
  if (lat === 0 && lon === 0) return null;
  return { name: name || `${lat.toFixed(5)}, ${lon.toFixed(5)}`, lat, lon };
}

/** "41.0,29.0" or a name, as a place. */
function fromText(text) {
  const t = (text ?? "").trim();
  if (!t) return null;
  const m = PAIR.exec(t);
  if (m) return at(m[1], m[2], m[3]);
  const d = /(\d+)°\s*(\d+)['’′]\s*([\d.]+)["”″]\s*([NS])[\s,+]+(\d+)°\s*(\d+)['’′]\s*([\d.]+)["”″]\s*([EW])/i.exec(t);
  if (d) {
    const deg = (a, b, c, s) => (Number(a) + b / 60 + c / 3600) * (/[SW]/i.test(s) ? -1 : 1);
    return at(deg(d[1], d[2], d[3], d[4]), deg(d[5], d[6], d[7], d[8]));
  }
  return { name: t.slice(0, 120) };
}

const hasPoint = (p) => p?.lat !== undefined;

/** Whether a link's first point is the person's own position, which is not a stop. */
export function isMyPosition(name) {
  return /^(konumum|(mevcut|şu anki|geçerli) konum(um)?|(my|your|current) location|my position)$/i.test((name ?? "").trim());
}

/** One piece of the "geocode" parameter: a small protobuf with latitude and longitude as whole millionths. */
export function decodeGeocode(piece) {
  let bytes;
  try {
    const s = atob(piece.replace(/-/g, "+").replace(/_/g, "/"));
    bytes = Uint8Array.from(s, (c) => c.charCodeAt(0));
  } catch {
    return null;
  }
  const view = new DataView(bytes.buffer);
  let i = 0;
  let lat;
  let lon;
  const varint = () => {
    let v = 0;
    let shift = 0;
    while (i < bytes.length) {
      const b = bytes[i++];
      v += (b & 0x7f) * 2 ** shift;
      if (b < 0x80) return v;
      shift += 7;
    }
    return v;
  };
  while (i < bytes.length) {
    const tag = varint();
    const wire = tag & 7;
    if (wire === 5) {
      if (i + 4 > bytes.length) break;
      const v = view.getInt32(i, true) / 1e6;
      if (tag >> 3 === 2) lat = v;
      if (tag >> 3 === 3) lon = v;
      i += 4;
    } else if (wire === 1) i += 8;
    else if (wire === 2) i += varint();
    else if (wire === 0) varint();
    else break;
  }
  return lat === undefined || lon === undefined ? null : at(lat, lon);
}

/** Name of a place with the point of another. */
const named = (p, point) => (hasPoint(p) || !point ? p : { ...point, name: p.name });

const decode = (s) => {
  try {
    return decodeURIComponent(s.replace(/\+/g, " "));
  } catch {
    return s;
  }
};

/**
 * What a full Google Maps address says. {stops, fromStart}: [fromStart] is set when the first stop
 * was the starting point of a route. Null when it says nothing.
 */
export function parseMapsUrl(address) {
  let u;
  try {
    u = new URL(address);
  } catch {
    return null;
  }
  const q = u.searchParams;
  const route = (points) => {
    // points: [start, stop, stop, ...]; a start that is empty or "my position" is no stop.
    const [start, ...rest] = points;
    const from = start && !isMyPosition(start.name) ? [start] : [];
    const stops = [...from, ...rest.filter((p) => p && !isMyPosition(p.name))];
    return stops.length ? { stops, fromStart: from.length > 0 && stops.length > 1 } : null;
  };

  if (q.get("daddr")) {
    const codes = (q.get("geocode") ?? "").split(";");
    const texts = [q.get("saddr") ?? "", ...q.get("daddr").split(/\s+to:\s*/)];
    return route(texts.map((t, i) => {
      const p = fromText(t);
      return p && named(p, codes[i] ? decodeGeocode(codes[i]) : null);
    }));
  }
  if (q.get("destination")) {
    const via = (q.get("waypoints") ?? "").split("|").filter(Boolean);
    return route([q.get("origin") ?? "", ...via, q.get("destination")].map(fromText));
  }

  const path = u.pathname;
  const dir = /\/maps\/dir\/(.*)$/.exec(path);
  if (dir) {
    const parts = [];
    for (const s of dir[1].split("/")) {
      if (s.startsWith("@") || s.startsWith("data=") || s.startsWith("am=")) break;
      parts.push(decode(s));
    }
    while (parts.length > 1 && !parts[parts.length - 1].trim()) parts.pop();
    const points = parts.map(fromText);
    // The points of the places with a name, in the same order as in the path.
    const inData = [...decode(path).matchAll(/!2m2!1d(-?[\d.]+)!2d(-?[\d.]+)/g)].map((m) => at(m[2], m[1]));
    const open = points.filter((p) => p && !hasPoint(p));
    const all = points.filter(Boolean);
    if (inData.length === open.length) {
      let k = 0;
      return route(points.map((p) => (p && !hasPoint(p) ? named(p, inData[k++]) : p)));
    }
    if (inData.length === all.length) {
      let k = 0;
      return route(points.map((p) => p && named(p, inData[k++])));
    }
    return route(points);
  }

  const pins = [...decode(path).matchAll(/!3d(-?[\d.]+)!4d(-?[\d.]+)/g)];
  const pin = pins.length ? at(pins[pins.length - 1][1], pins[pins.length - 1][2]) : null;
  const place = /\/maps\/(?:place|search)\/([^/@][^/]*)/.exec(path);
  const text = place ? decode(place[1]) : q.get("q") ?? q.get("query") ?? "";
  const p = fromText(text);
  if (p) return { stops: [named(p, pin)], fromStart: false };
  const eye = /@(-?[\d.]+),(-?[\d.]+)/.exec(path);
  const ll = PAIR.exec(q.get("ll") ?? "");
  const other = pin ?? (eye && at(eye[1], eye[2])) ?? (ll && at(ll[1], ll[2]));
  return other ? { stops: [other], fromStart: false } : null;
}

/** Only Google's own addresses are ever opened. */
export function isMapsHost(host) {
  return /^(maps\.app\.goo\.gl|goo\.gl|(([a-z0-9-]+\.)*)google\.(com|[a-z]{2}|com?\.[a-z]{2}))$/i.test(host);
}

/** Opens a link as far as needed to know its places. Null when it has none. */
export async function resolveLink(link, fetcher) {
  let url = link;
  let best = null;
  for (let hop = 0; hop < 6; hop++) {
    let u;
    try {
      u = new URL(url);
    } catch {
      break;
    }
    if (!isMapsHost(u.hostname) || !/^https?:$/.test(u.protocol)) break;
    if (u.hostname.startsWith("consent.") && u.searchParams.get("continue")) {
      url = u.searchParams.get("continue");
      continue;
    }
    const found = parseMapsUrl(url);
    if (found) {
      best = found;
      if (found.stops.every(hasPoint)) break;
    }
    const r = await fetcher(url, { redirect: "manual", headers: { "User-Agent": "byd-trip-bot" } });
    await r.body?.cancel?.();
    const next = r.headers.get("location");
    if (r.status < 300 || r.status > 399 || !next) break;
    url = new URL(next, url).href;
  }
  return best;
}

const LINK = /https?:\/\/[^\s<>"]+/gi;
const COORDS = [
  /enlem\D{0,4}(-?\d{1,2}[.,]\d+)[\s\S]{1,12}?boylam\D{0,4}(-?\d{1,3}[.,]\d+)/gi,
  /(?<![\d.,])(-?\d{1,2}\.\d{3,})\s*[,;\s]\s*(-?\d{1,3}\.\d{3,})(?![\d])/g,
  /(?<![\d.,])(-?\d{1,2},\d{3,})\s*[;\s]\s*(-?\d{1,3},\d{3,})(?![\d])/g,
];

/** The links and coordinates of a text in the order they were written, and the text without them. */
export function extract(text) {
  const items = [];
  let rest = text.replace(LINK, (m, i) => {
    items.push({ i, link: m.replace(/[),.;]+$/, "") });
    return " ".repeat(m.length);
  });
  for (const re of COORDS) {
    rest = rest.replace(re, (m, a, b, i) => {
      const place = at(a.replace(",", "."), b.replace(",", "."));
      if (!place) return m;
      items.push({ i, place });
      return " ".repeat(m.length);
    });
  }
  items.sort((x, y) => x.i - y.i);
  return { items, rest };
}

export function distanceM(a, b) {
  const rad = Math.PI / 180;
  const h = Math.sin(((b.lat - a.lat) * rad) / 2) ** 2 +
    Math.cos(a.lat * rad) * Math.cos(b.lat * rad) * Math.sin(((b.lon - a.lon) * rad) / 2) ** 2;
  return 12742000 * Math.asin(Math.sqrt(h));
}

export function samePlace(a, b) {
  if (hasPoint(a) && hasPoint(b)) return distanceM(a, b) < 50;
  return !hasPoint(a) && !hasPoint(b) && a.name === b.name;
}

/**
 * All stops of a message, in order. [failed] counts the links that could not be read. The same place
 * twice in a row is one stop.
 */
export async function stopsOf(text, fetcher) {
  const { items, rest } = extract(text);
  const stops = [];
  let failed = 0;
  let fromStart = false;
  for (const item of items) {
    let found = item.place ? { stops: [item.place], fromStart: false } : null;
    if (item.link) {
      try {
        found = await resolveLink(item.link, fetcher);
      } catch {
        found = null;
      }
      if (!found) failed++;
      else if (items.length === 1) fromStart = found.fromStart;
    }
    for (const s of found?.stops ?? []) {
      if (!stops.length || !samePlace(stops[stops.length - 1], s)) stops.push(s);
    }
  }
  // Sharing from Google Maps puts the name of the place on the line above the link.
  if (stops.length === 1 && hasPoint(stops[0]) && /^-?\d+\.\d+, -?\d+\.\d+$/.test(stops[0].name)) {
    const line = rest.split("\n").map((l) => l.trim()).find((l) => l.length > 1);
    if (line) stops[0] = { ...stops[0], name: line.slice(0, 80) };
  }
  return { stops: stops.slice(0, MAX_STOPS), tooMany: stops.length > MAX_STOPS, failed, fromStart: fromStart && stops.length > 1, count: items.length };
}

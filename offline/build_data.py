# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 AfroPsycho
# Vibe coded by AfroPsycho with Claude (Anthropic).
"""Makes the province outlines and the search database for the offline packs from an OpenStreetMap extract.

  build_data.py provinces admin.geojson out_dir
  build_data.py search named.geojsonseq admin.geojson out.db
"""
import json
import os
import re
import sqlite3
import sys
import unicodedata

from shapely.geometry import mapping, shape
from shapely.strtree import STRtree

TABLE = str.maketrans({"ı": "i", "İ": "i", "I": "i", "ş": "s", "Ş": "s", "ğ": "g", "Ğ": "g", "ç": "c", "Ç": "c", "ö": "o", "Ö": "o", "ü": "u", "Ü": "u"})


def plain(text):
    """The same folding as SearchText.plain in the app."""
    t = unicodedata.normalize("NFD", text.translate(TABLE).lower())
    t = "".join(c for c in t if not unicodedata.combining(c))
    return re.sub(r"[^a-z0-9]+", " ", t).strip()


def areas(path, level):
    out = []
    with open(path, encoding="utf-8") as f:
        for ft in json.load(f)["features"]:
            p = ft["properties"]
            if p.get("admin_level") == level and ft["geometry"]["type"] in ("Polygon", "MultiPolygon") and p.get("name"):
                out.append((p, shape(ft["geometry"]).buffer(0)))
    return out


def provinces(admin, out):
    os.makedirs(out, exist_ok=True)
    done = {}
    for p, g in areas(admin, "4"):
        m = re.fullmatch(r"TR-(\d\d)", p.get("ISO3166-2", ""))
        if not m or m[1] in done:
            continue
        # A little past the border, so that the map does not end at the edge of the road.
        g = g.simplify(0.003).buffer(0.02).simplify(0.003)
        with open(f"{out}/{m[1]}.geojson", "w", encoding="utf-8") as f:
            json.dump({"type": "Feature", "properties": {}, "geometry": mapping(g)}, f)
        done[m[1]] = {"id": m[1], "name": p["name"], "bbox": [round(x, 4) for x in g.bounds]}
    print(len(done), "provinces")
    if len(done) != 81:
        sys.exit("expected 81 provinces, got " + str(sorted(done)))
    with open(f"{out}/provinces.json", "w", encoding="utf-8") as f:
        json.dump([done[k] for k in sorted(done)], f, ensure_ascii=False)


PLACE_RANK = {"city": 9, "town": 8, "district": 7, "suburb": 6, "village": 6, "quarter": 5, "neighbourhood": 5, "hamlet": 4, "island": 4}
SKIP = {"amenity": {"bench", "waste_basket", "recycling", "parking_space", "vending_machine"}, "highway": {"bus_stop", "platform", "proposed", "construction", "footway", "steps", "path", "cycleway"}}


def kind(p):
    """(rank, category) of a named thing, or None when nobody would drive there."""
    if p.get("place") in PLACE_RANK:
        return PLACE_RANK[p["place"]], "place:" + p["place"]
    for key, rank in (("aeroway", 6), ("railway", 4), ("amenity", 4), ("tourism", 4), ("shop", 3), ("leisure", 3), ("historic", 3), ("healthcare", 4), ("office", 2), ("craft", 2), ("natural", 2)):
        v = p.get(key)
        if not v or v in SKIP.get(key, ()):
            continue
        if key == "railway" and v not in ("station", "halt", "tram_stop"):
            continue
        if key == "aeroway" and v not in ("aerodrome", "terminal"):
            continue
        if v in ("hospital", "fuel", "charging_station", "university", "mall"):
            rank = 5
        return rank, key + ":" + v
    h = p.get("highway")
    if h and h not in SKIP["highway"]:
        return 3, "street"
    if p.get("building") and p.get("building") != "no":
        return 1, "building"
    return None


def search(named, admin, out):
    parts = [(p["name"], g, g.area) for p, g in areas(admin, "4") + areas(admin, "6")]
    tree = STRtree([g for _, g, _ in parts])
    if os.path.exists(out):
        os.remove(out)
    db = sqlite3.connect(out)
    db.executescript(
        "PRAGMA page_size=4096; PRAGMA journal_mode=OFF;"
        "CREATE TABLE places(id INTEGER PRIMARY KEY, name TEXT NOT NULL, area TEXT NOT NULL, kind TEXT NOT NULL, rank INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL);"
        "CREATE VIRTUAL TABLE words USING fts4(content='', text, prefix='2,3,4');"
    )
    seen = set()
    n = 0
    with open(named, encoding="utf-8") as f:
        for line in f:
            line = line.strip("\x1e\n ")
            if not line:
                continue
            ft = json.loads(line)
            p = ft["properties"]
            name = p.get("name", "").strip()
            k = kind(p)
            if not name or not k or not plain(name):
                continue
            try:
                at = shape(ft["geometry"]).representative_point()
            except Exception:
                continue
            inside = sorted((parts[i] for i in tree.query(at, predicate="within")), key=lambda a: a[2])
            area = ", ".join(dict.fromkeys(a[0] for a in inside if a[0] != name))
            # A street is many pieces: one per district, and one per about two kilometres of it is enough.
            key = (plain(name), k[1], area, round(at.y * 50), round(at.x * 50))
            if key in seen:
                continue
            seen.add(key)
            n += 1
            db.execute("INSERT INTO places VALUES(?,?,?,?,?,?,?)", (n, name, area, k[1], k[0], round(at.y, 5), round(at.x, 5)))
            words = plain(" ".join([name, p.get("brand", ""), p.get("name:en", "") if k[0] >= 6 else "", area]))
            db.execute("INSERT INTO words(docid, text) VALUES(?,?)", (n, words))
    db.execute("INSERT INTO words(words) VALUES('optimize')")
    db.commit()
    db.execute("VACUUM")
    db.close()
    print(n, "places")
    if n < 1000:
        sys.exit("too few places")


if __name__ == "__main__":
    {"provinces": provinces, "search": search}[sys.argv[1]](*sys.argv[2:])

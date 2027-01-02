# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 AfroPsycho
# Vibe coded by AfroPsycho with Claude (Anthropic).
"""After a build: does the newest migration lead to exactly the tables Room expects? Room stops the app when it does not."""
import glob
import re
import sqlite3

impl = open(glob.glob("app/build/generated/**/AppDatabase_Impl.java", recursive=True)[0]).read()
create = [s.replace('\\"', '"') for s in re.findall(r'execSQL\("(CREATE (?:TABLE|INDEX|UNIQUE INDEX)[^;]*?)"\);', impl) if "room_master" not in s]
source = open(glob.glob("app/src/main/kotlin/**/AppDatabase.kt", recursive=True)[0]).read()
last = source[source.index("MIGRATION_5_6 = object"):]
last = last[: last.index("\n        }\n")]
calls = re.findall(r"execSQL\(((?:\s*\"[^\"]*\"\s*\+?,?)+)\s*\)", last)
steps = ["".join(re.findall(r'"([^"]*)"', c)) for c in calls]


def shape(db):
    out = {}
    for (t,) in db.execute("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'"):
        out[t] = (
            sorted((r[1], r[2], r[3], r[5]) for r in db.execute(f"PRAGMA table_info(`{t}`)")),
            sorted(r[2:] for r in db.execute(f"PRAGMA foreign_key_list(`{t}`)")),
            sorted((r[1], r[2]) for r in db.execute(f"PRAGMA index_list(`{t}`)")),
        )
    return out


new = sqlite3.connect(":memory:")
for s in create:
    new.execute(s)
old = sqlite3.connect(":memory:")
for s in create:
    old.execute(s)
for column in ("startPlace", "endPlace", "brakes", "launches", "sentry"):
    old.execute(f"ALTER TABLE segments DROP COLUMN {column}")
assert len(steps) == 5, steps
for s in steps:
    old.execute(s)
a, b = shape(new), shape(old)
assert a == b, f"\nRoom:      {a}\nmigration: {b}"
print("migration ok:", ", ".join(sorted(a)))

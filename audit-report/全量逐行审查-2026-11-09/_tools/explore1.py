# -*- coding: utf-8 -*-
"""终裁探查 1：摸清主账本口径、三类问题规模。只读。"""
import csv, os, glob, collections

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
MASTER = os.path.join(OUT, "01-覆盖账本.csv")
PARTS = os.path.join(OUT, "parts")

def actual_lines(path):
    try:
        with open(path, "rb") as f:
            d = f.read()
        if not d:
            return 0
        n = d.count(b"\n")
        return n + (0 if d.endswith(b"\n") else 1)
    except Exception:
        return None

rows = []
with open(MASTER, "r", encoding="utf-8-sig", newline="") as f:
    rd = csv.DictReader(f)
    for r in rd:
        rows.append(r)

print("master data rows:", len(rows))
print("columns:", list(rows[0].keys()))

# slice distribution
sl = collections.Counter(r["slice"] for r in rows)
print("distinct slices:", len(sl))

# lines column sum
tot_lines = sum(int(r["lines"]) for r in rows)
print("sum(lines column):", tot_lines)

# read_to_line distribution
rt0 = [r for r in rows if int(float(r["read_to_line"] or 0)) == 0]
print("read_to_line==0 rows:", len(rt0))
print("  by slice:", collections.Counter(r["slice"] for r in rt0))

# GAPq4 page-editor-v3 rows
pe = [r for r in rows if "page-editor-v3" in r["file"]]
print("page-editor-v3 rows in master:", len(pe))
for r in pe[:50]:
    print("   ", r["slice"], r["file"], "lines=", r["lines"], "rt=", r["read_to_line"], "status=", r["status"])

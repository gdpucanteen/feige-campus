# -*- coding: utf-8 -*-
"""终裁主对账：主账本 3106 行逐行核对磁盘存在性与真实行数。只读。"""
import csv, os, collections

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
MASTER = os.path.join(OUT, "01-覆盖账本.csv")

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

with open(MASTER, "r", encoding="utf-8-sig", newline="") as f:
    rd = csv.DictReader(f)
    rows = list(rd)

print("rows:", len(rows))
missing = []           # file not on disk
line_mismatch = []     # on disk, but lines column != actual lines
rt0 = []               # read_to_line == 0
tot_declared_lines = 0
tot_actual_lines = 0
for r in rows:
    f = r["file"].replace("\\", "/")
    p = os.path.join(ROOT, f)
    decl = int(float(r["lines"] or 0))
    rt = int(float(r["read_to_line"] or 0))
    tot_declared_lines += decl
    if not os.path.isfile(p):
        missing.append((r["slice"], f, decl, rt, r["status"]))
        continue
    al = actual_lines(p)
    tot_actual_lines += al
    if al != decl:
        line_mismatch.append((f, decl, al, rt, r["slice"]))
    if rt == 0:
        rt0.append((r["slice"], f, decl, al, r["status"]))

print("declared lines sum:", tot_declared_lines)
print("actual lines sum (existing files):", tot_actual_lines)
print("missing files (not on disk):", len(missing))
for m in missing:
    print("   MISS:", m)
print("\nline mismatches (declared != actual):", len(line_mismatch))
# bucket by delta
deltas = collections.Counter()
for f, decl, al, rt, sl in line_mismatch:
    deltas[al - decl] += 1
print("delta (actual-declared) distribution:", dict(sorted(deltas.items())))
# show big mismatches
big = [m for m in line_mismatch if abs(m[1]-m[2]) >= 5]
print("big mismatches (|delta|>=5):", len(big))
for m in sorted(big, key=lambda x: -abs(x[1]-x[2]))[:30]:
    print("   ", m)

print("\nrt==0 rows:", len(rt0))
for r in rt0:
    print("   ", r)

# -*- coding: utf-8 -*-
"""枚举 GAPq4-ledger 全部行，分类：磁盘存在 / 已不存在。只读。"""
import csv, os
ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
p = os.path.join(OUT, "parts", "GAPq4-ledger.csv")
with open(p, encoding="utf-8-sig", newline="") as f:
    rd = csv.DictReader(f)
    rows = list(rd)
print("GAPq4 total rows:", len(rows))
exist = []; gone = []
for r in rows:
    f = r["file"].replace("\\","/")
    ap = os.path.join(ROOT, f)
    if os.path.isfile(ap):
        exist.append((f, r["end_line"]))
    else:
        gone.append((f, r["end_line"]))
print("exist on disk:", len(exist))
for f, rt in exist:
    print("   EXIST:", f, "end=", rt)
print("\nGONE (not on disk):", len(gone))
for f, rt in gone:
    print("   GONE :", f, "end=", rt)

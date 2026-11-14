# -*- coding: utf-8 -*-
"""终裁探查 3：读 W1-17q1 / W1-07bp2 / GAPq4 源 ledger，对照主账本。只读。"""
import csv, os, collections

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
MASTER = os.path.join(OUT, "01-覆盖账本.csv")
PARTS = os.path.join(OUT, "parts")

def load_ledger(p):
    out = []
    with open(p, "r", encoding="utf-8-sig", newline="") as f:
        rd = csv.DictReader(f)
        cols = rd.fieldnames
        for r in rd:
            out.append(r)
    return cols, out

# master indexed by file
mcols, mrows = load_ledger(MASTER)
print("master cols:", mcols)
mbyfile = {}
for r in mrows:
    mbyfile.setdefault(r["file"].replace("\\","/"), []).append(r)

for name in ["W1-17q1", "W1-07bp2", "GAPq4"]:
    p = os.path.join(PARTS, name + "-ledger.csv")
    cols, rows = load_ledger(p)
    print(f"\n===== {name}-ledger.csv : {len(rows)} rows, cols={cols} =====")
    # how many have read_to_line == 0
    rtcol = "read_to_line" if "read_to_line" in cols else cols[5]
    z = [r for r in rows if int(float(r.get(rtcol,0) or 0))==0]
    full = [r for r in rows if int(float(r.get(rtcol,0) or 0))>0]
    print(f"  read_to==0: {len(z)} ; read_to>0: {len(full)}")
    # sample first 3
    for r in rows[:3]:
        print("   sample:", {k:r[k] for k in cols if k in ('file','lines','status','read_to_line','slice')})
    # cross-check: how many of these files exist in master, and what is master rt?
    in_master = 0; master_rt0 = 0; master_rt_pos = 0; not_in_master = []
    for r in rows:
        f = r["file"].replace("\\","/")
        if f in mbyfile:
            in_master += 1
            mr = mbyfile[f][0]
            if int(float(mr["read_to_line"] or 0))==0: master_rt0 += 1
            else: master_rt_pos += 1
        else:
            not_in_master.append(f)
    print(f"  in master: {in_master} (master rt=0: {master_rt0}, master rt>0: {master_rt_pos}); NOT in master: {len(not_in_master)}")
    for f in not_in_master[:40]:
        print("     MISSING:", f)

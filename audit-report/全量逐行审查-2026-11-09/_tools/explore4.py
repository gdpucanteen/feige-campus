# -*- coding: utf-8 -*-
"""终裁探查 4：把 W1-17q1 / W1-07bp2 的文件逐条映射回主账本，看 master 里的真实状态。只读。"""
import csv, os, glob, collections

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
MASTER = os.path.join(OUT, "01-覆盖账本.csv")
PARTS = os.path.join(OUT, "parts")

def load_csv(p):
    with open(p, "r", encoding="utf-8-sig", newline="") as f:
        rd = csv.DictReader(f)
        return rd.fieldnames, list(rd)

mcols, mrows = load_csv(MASTER)
mbyfile = {}
for r in mrows:
    mbyfile.setdefault(r["file"].replace("\\", "/"), []).append(r)

# W1-17q1: file,lines,status,notes
_, q1 = load_csv(os.path.join(PARTS, "W1-17q1-ledger.csv"))
print(f"### W1-17q1: {len(q1)} rows")
q1_rt0 = q1_rtpos = q1_absent = 0
q1_details = []
for r in q1:
    f = r["file"].replace("\\", "/")
    if f in mbyfile:
        mr = mbyfile[f][0]
        rt = int(float(mr["read_to_line"] or 0))
        if rt == 0: q1_rt0 += 1
        else: q1_rtpos += 1
        q1_details.append((f, mr["slice"], mr["lines"], rt, mr["status"], r["status"]))
    else:
        q1_absent += 1
        q1_details.append((f, "<<ABSENT>>", "", "", "", r["status"]))
print(f"  master rt=0: {q1_rt0}  master rt>0: {q1_rtpos}  absent: {q1_absent}")
for d in q1_details[:15]:
    print("   ", d)

# W1-07bp2: file_path relative like money/X.java ; lines_read like 1-218
_, bp2 = load_csv(os.path.join(PARTS, "W1-07bp2-ledger.csv"))
print(f"\n### W1-07bp2: {len(bp2)} rows")
# build basename index over master
byname = collections.defaultdict(list)
for r in mrows:
    byname.setdefault(os.path.basename(r["file"]), []).append(r)
bp2_rt0 = bp2_rtpos = bp2_absent = 0
bp2_details = []
for r in bp2:
    rel = r["file_path"].replace("\\", "/")
    base = os.path.basename(rel)
    cands = byname.get(base, [])
    chosen = None
    for c in cands:
        if rel.split("/")[-2] in c["file"] or c["file"].endswith(rel):
            chosen = c; break
    if chosen is None and len(cands) == 1:
        chosen = cands[0]
    if chosen is not None:
        rt = int(float(chosen["read_to_line"] or 0))
        if rt == 0: bp2_rt0 += 1
        else: bp2_rtpos += 1
        bp2_details.append((rel, base, chosen["slice"], chosen["file"], chosen["lines"], rt, chosen["status"], r["lines_read"]))
    else:
        bp2_absent += 1
        bp2_details.append((rel, base, "<<ABSENT>>", "", "", "", "", r["lines_read"]))
print(f"  master rt=0: {bp2_rt0}  master rt>0: {bp2_rtpos}  absent/ambiguous: {bp2_absent}")
for d in bp2_details[:20]:
    print("   ", d)

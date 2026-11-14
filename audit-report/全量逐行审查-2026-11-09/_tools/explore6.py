# -*- coding: utf-8 -*-
"""核验：关键文件的 maxrt 到底来自哪个 ledger；短路径解析正确性。只读。"""
import csv, os, collections

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
MASTER = os.path.join(OUT, "01-覆盖账本.csv")
PARTS = os.path.join(OUT, "parts")

# Rebuild evidence provenance: for target files, list every (ledger, raw, rt) that credited them.
SCAN_DIRS = ["server-v2","apps","packages","scripts","docker-v2","k8s-v2",".github","docs","audit-evidence"]
phys = {}
for d in SCAN_DIRS:
    base = os.path.join(ROOT,d)
    if not os.path.isdir(base): continue
    for dp,dn,fn in os.walk(base):
        dn[:] = [x for x in dn if x not in ("node_modules",".git",".turbo")]
        for x in fn:
            phys[os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/")] = os.path.join(ROOT,os.path.relpath(os.path.join(dp,x),ROOT))
suffix = collections.defaultdict(list)
for rel in phys:
    segs=rel.split("/")
    for i in range(len(segs)):
        suffix["/".join(segs[i:])].append(rel)
def resolve(raw):
    p=raw.replace("\\","/").strip()
    if p in phys: return p
    if p in suffix:
        c=suffix[p]; return c[0] if len(c)==1 else sorted(c,key=len)[0]
    segs=p.split("/")
    for k in range(min(len(segs),5),1,-1):
        key="/".join(segs[-k:])
        if key in suffix:
            c=suffix[key]; return c[0] if len(c)==1 else sorted(c,key=len)[0]
    bn=[r for r in phys if r.split("/")[-1]==segs[-1]]
    if len(bn)==1: return bn[0]
    if len(bn)>1: return sorted(bn,key=len)[0]
    return None

targets = [
 "packages/i18n/src/locales/zh-CN/admin.json",
 "packages/i18n/src/locales/zh-TW/admin.json",
 "packages/i18n/src/locales/en-US/admin.json",
 "server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/admin/AdminReadModelIT.java",
 "apps/admin/src/v2/views/page-editor-v3/index.vue",
 "apps/admin/src/v2/views/page-editor-v3/index.spec.ts",
 "apps/mini-program/src/v2/services/api/content.ts",
 "apps/mini-program/src/v2/services/api/trade.ts",
]
prov = collections.defaultdict(list)
def credit(ledger, raw, r, rel):
    if rel in targets:
        prov[rel].append((ledger, raw, r))

# scan all parts ledgers
for fn in os.listdir(PARTS):
    if not fn.endswith("-ledger.csv"): continue
    p=os.path.join(PARTS,fn)
    with open(p,"r",encoding="utf-8-sig",newline="") as f:
        rd=csv.reader(f); header=next(rd,None)
        if not header: continue
        h=[c.strip() for c in header]
        fi=next((h.index(c) for c in ("file","path","file_path") if c in h),None)
        ri=next((h.index(c) for c in ("read_to_line","read_to","lines_read","end_line","lines") if c in h),None)
        if fi is None: continue
        for row in rd:
            if len(row)<=fi: continue
            raw=row[fi].strip()
            r=0
            if ri is not None and len(row)>ri:
                cell=str(row[ri]).strip()
                try:
                    if "-" in cell and cell[0].isdigit(): r=int(cell.split("-")[-1])
                    else: r=int(float(cell))
                except: r=0
            rel=resolve(raw)
            if rel: credit(fn, raw, r, rel)

for t in targets:
    print("\n==", t)
    for ledg, raw, r in sorted(prov[t], key=lambda x:-x[2]):
        print("   rt=%5d  <- %-40s raw=%s" % (r, ledg, raw))

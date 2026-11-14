# -*- coding: utf-8 -*-
"""覆盖率终算 v3 final（W2-Y-coverage-final）。
A类=必读代码；B类=现行文档；C类=历史资产(不进分母)。
分母=磁盘实测行数 splitlines()。
已读证据聚合 parts/*-ledger.csv（含 GAP3-*/GAP4-business/W2-Z-qa-close/W1-17q1/W1-07bp2/GAPq4 全 schema）。
并入 MainAgent独立复核-覆盖缺口.csv 的"账本状态"列判完整读虚假。
产出：01-覆盖账本.csv / A类缺口清单.csv / 完整读虚假清单.csv / GAP5-b*.txt / v3_stats.json
"""
import csv, os, json, glob as _glob, collections

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
MASTER = os.path.join(OUT, "01-覆盖账本.csv")
PARTS = os.path.join(OUT, "parts")
TOOLS = os.path.join(OUT, "_tools")
INV   = os.path.join(OUT, "_inventory")
MA_CSV= os.path.join(TOOLS, "MainAgent独立复核-覆盖缺口.csv")

def norm(p): return p.replace("\\","/").strip()
def count_lines(path):
    with open(path,"rb") as f: d=f.read()
    if not d: return 0
    return len(d.decode("utf-8",errors="replace").splitlines())

# ---------- MainAgent 表：旧账本状态 + 已读至 ----------
ma = {}  # unix-path -> dict(type, actual, read_to_ma, gap, ledger_status)
with open(MA_CSV, encoding="utf-8-sig", newline="") as f:
    for r in csv.DictReader(f):
        p = r["文件"].replace("\\","/")
        ma[p] = {"type":r["类型"], "actual":int(r["实际行数"]),
                 "read_to":int(r["已读至"]), "gap":int(r["缺口"]),
                 "ledger_status":r["账本状态"]}

# ---------- 1. 磁盘扫描 A/B/C ----------
items=[]
def add(rel,cat,module): items.append({"path":rel,"cat":cat,"module":module})

# A1 server-v2 java + pom + flyway
sv2=os.path.join(ROOT,"server-v2")
for dp,dn,fn in os.walk(sv2):
    dn[:]=[x for x in dn if x not in ("target","node_modules",".git")]
    for x in fn:
        rel=os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/")
        if x.endswith(".java"): add(rel,"A","server-v2/java")
        elif x=="pom.xml": add(rel,"A","server-v2/pom")
        if "db/migration" in rel and (x.startswith("V") or x.startswith("U")) and x.endswith(".sql"):
            if not any(i["path"]==rel for i in items): add(rel,"A","flyway-migration")

# A2 mini/admin v2
for app,mod in [("apps/mini-program/src/v2","mini-program"),("apps/admin/src/v2","admin")]:
    base=os.path.join(ROOT,app)
    for dp,dn,fn in os.walk(base):
        dn[:]=[x for x in dn if x not in ("node_modules","dist",".mimosa")]
        for x in fn:
            if x.endswith((".ts",".vue",".scss",".json")):
                add(os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/"),"A",mod)

# A3 packages
for pkg,mod in [("packages/api-contract","api-contract"),("packages/api-core","api-core"),
                ("packages/ui","ui"),("packages/i18n","i18n")]:
    base=os.path.join(ROOT,pkg)
    if not os.path.isdir(base): continue
    for dp,dn,fn in os.walk(base):
        dn[:]=[x for x in dn if x not in ("node_modules",".mimosa","dist",".turbo","coverage")]
        for x in fn:
            rel=os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/")
            if rel=="packages/api-contract/generated/typescript/schema.d.ts":
                add(rel,"C","generated-schema"); continue
            add(rel,"A",mod)

# A4 scripts/v2
sc=os.path.join(ROOT,"scripts","v2")
for dp,dn,fn in os.walk(sc):
    for x in fn:
        add(os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/"),"A","scripts/v2")

# A5 .github/workflows *v2*
wf=os.path.join(ROOT,".github","workflows")
for x in os.listdir(wf):
    if "v2" in x and x.endswith((".yml",".yaml")): add(".github/workflows/"+x,"A","github-workflows")

# A6 docker-v2/k8s-v2 (exclude .mimosa)
for d in ["docker-v2","k8s-v2"]:
    base=os.path.join(ROOT,d)
    for dp,dn,fn in os.walk(base):
        dn[:]=[x for x in dn if x not in (".mimosa",)]
        for x in fn:
            add(os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/"),"A",d)

# B: docs/operations/V2-*.md, docs/architecture-v2/*.md (except HANDOFF-2026-09-19 -> C), README.md, AGENTS.md
op=os.path.join(ROOT,"docs","operations")
for x in os.listdir(op):
    if x.startswith("V2-") and x.endswith(".md"): add("docs/operations/"+x,"B","docs/operations")
av=os.path.join(ROOT,"docs","architecture-v2")
for x in os.listdir(av):
    if x.endswith(".md"):
        rel="docs/architecture-v2/"+x
        if x=="HANDOFF-2026-09-19.md":
            add(rel,"C","docs-history"); continue
        add(rel,"B","docs/architecture-v2")
add("README.md","B","root-doc"); add("AGENTS.md","B","root-doc")

# dedupe
seen=set(); items=[i for i in items if not (i["path"] in seen or seen.add(i["path"]))]

# ---------- 2. resolver ----------
phys={}
for i in items:
    p=os.path.join(ROOT,i["path"])
    if os.path.isfile(p): phys[i["path"]]=p
EXTRA=["server-v2","apps/mini-program/src","apps/admin/src","packages","scripts","docker-v2","k8s-v2",".github","docs"]
for d in EXTRA:
    base=os.path.join(ROOT,d)
    if not os.path.isdir(base): continue
    for dp,dn,fn in os.walk(base):
        dn[:]=[x for x in dn if x not in ("node_modules",".git",".turbo")]
        for x in fn:
            rel=os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/")
            phys.setdefault(rel, os.path.join(ROOT,rel))
suffix=collections.defaultdict(list)
for rel in phys:
    for i in range(len(rel.split("/"))):
        suffix["/".join(rel.split("/")[i:])].append(rel)
def resolve(raw):
    p=norm(raw)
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

# ---------- 3. aggregate read evidence ----------
maxrt=collections.defaultdict(int); src=collections.defaultdict(set)
def credit(rel,r,ledger):
    if rel and r>maxrt.get(rel,0): maxrt[rel]=r
    if rel: src[rel].add(ledger)
def parse_std(p,ledger):
    with open(p,"r",encoding="utf-8-sig",newline="") as f:
        rd=csv.reader(f)
        try: h=next(rd)
        except StopIteration: return
        h=[c.strip() for c in h]
        fi=next((h.index(c) for c in ("file","path","file_path") if c in h),None)
        ri=next((h.index(c) for c in ("read_to_line","read_to","lines_read","end_line") if c in h),None)
        if fi is None: return
        for row in rd:
            if not row or len(row)<=fi: continue
            raw=row[fi].strip(); r=0
            if ri is not None and len(row)>ri:
                cell=str(row[ri]).strip()
                try: r=int(cell.split("-")[-1]) if "-" in cell and cell[0].isdigit() else int(float(cell))
                except: r=0
            credit(resolve(raw),r,ledger)

# 先读旧账本作为"旧账本状态"证据（不写入 maxrt，只记录旧 status）
old_status={}
with open(MASTER,encoding="utf-8-sig",newline="") as f:
    rd=csv.DictReader(f); oldcols=rd.fieldnames
    for row in rd:
        if "status" in oldcols and "file" in oldcols:
            old_status[norm(row["file"])] = row["status"]

parse_std(MASTER,"01-覆盖账本")
for fn in sorted(os.listdir(PARTS)):
    if not fn.endswith("-ledger.csv"): continue
    stem=fn[:-len("-ledger.csv")]; p=os.path.join(PARTS,fn)
    if stem=="W1-17q1":
        with open(p,encoding="utf-8-sig",newline="") as f:
            for row in csv.DictReader(f):
                if (row.get("status") or "").strip().lower() in ("read","done","complete"):
                    try: credit(resolve(row["file"]),int(float(row["lines"])),stem)
                    except: pass
    elif stem=="W1-07bp2":
        with open(p,encoding="utf-8-sig",newline="") as f:
            for row in csv.DictReader(f):
                cell=str(row.get("lines_read","")).strip(); r=0
                try: r=int(cell.split("-")[-1]) if "-" in cell else int(float(cell))
                except: r=0
                credit(resolve(row["file_path"]),r,stem)
    elif stem=="GAPq4":
        with open(p,encoding="utf-8-sig",newline="") as f:
            for row in csv.DictReader(f):
                try: r=int(float(row.get("end_line") or 0))
                except: r=0
                credit(resolve(row["file"]),r,stem)
    else:
        parse_std(p,stem)

# ---------- 4. 逐行终算 ----------
denom={"A":[0,0,0,0],"B":[0,0,0,0]}
gap_rows=[]; fake_full=[]; ledger_rows=[]
for it in items:
    p=it["path"]; ap=os.path.join(ROOT,p)
    if not os.path.isfile(ap): continue
    al=count_lines(ap); rt=min(maxrt.get(p,0),al)
    cat=it["cat"]
    # 旧账本是否标"完整读"
    was_full = (old_status.get(p,"")=="完整读") or (ma.get(p,{}).get("ledger_status")=="完整读")
    # 完整读虚假：旧标完整读，但终算 read_to < actual
    if was_full and rt < al:
        fake_full.append({"path":p,"actual":al,"read_to":rt,"gap":al-rt,
                          "old_status":old_status.get(p,"") or ma.get(p,{}).get("ledger_status","")})
    status = "完整读" if rt>=al else ("部分读" if rt>0 else "未读")
    # 是否在 MainAgent 表里标"完全未登记"
    unregistered = ma.get(p,{}).get("type")=="完全未登记"
    ledger_rows.append({"category":cat,"path":p,"actual_lines":al,"read_to_line":rt,
                        "source_ledger":";".join(sorted(src.get(p,[]))),
                        "reviewer":"","status":status,"unregistered":"是" if unregistered else ""})
    if cat=="C": continue
    denom[cat][0]+=1; denom[cat][1]+=al
    if rt>=al: denom[cat][2]+=1; denom[cat][3]+=al
    else:
        denom[cat][3]+=rt
        if rt>0: denom[cat][2]+=1
        gap_rows.append({"path":p,"actual":al,"read_to":rt,"gap":al-rt,
                         "module":it["module"],"category":cat,
                         "unregistered":unregistered})
gap_rows.sort(key=lambda g:-g["gap"])
gapA=[g for g in gap_rows if g["category"]=="A"]
gapB=[g for g in gap_rows if g["category"]=="B"]

Af,Al,Arf,Crl = denom["A"]; Bf,Bl,Brf,Brl = denom["B"]
Apct=Crl/Al*100; Bpct=Brl/Bl*100; ABpct=(Crl+Brl)/(Al+Bl)*100

# ---------- 5. 写 01-覆盖账本.csv ----------
with open(MASTER,"w",encoding="utf-8",newline="") as f:
    w=csv.writer(f); w.writerow(["category","path","actual_lines","read_to_line","source_ledger","reviewer","status","unregistered"])
    for r in sorted(ledger_rows,key=lambda x:(x["category"],x["path"])):
        w.writerow([r["category"],r["path"],r["actual_lines"],r["read_to_line"],r["source_ledger"],r["reviewer"],r["status"],r["unregistered"]])

# ---------- 6. A类缺口清单 + GAP5-b*.txt ----------
# 清旧批次
for oldf in _glob.glob(os.path.join(INV,"GAP5-b*.txt")): os.remove(oldf)
batches=[]; cur=[]; cl=0
for g in gapA:
    if cur and (len(cur)>=45 or cl+g["gap"]>12000):
        batches.append(cur); cur=[]; cl=0
    cur.append(g); cl+=g["gap"]
if cur: batches.append(cur)
with open(os.path.join(TOOLS,"A类缺口清单.csv"),"w",encoding="utf-8",newline="") as f:
    w=csv.writer(f); w.writerow(["path","actual_lines","read_to_line","gap_lines","module","unregistered","建议补读批次"])
    for i,b in enumerate(batches,1):
        for g in b:
            w.writerow([g["path"],g["actual"],g["read_to"],g["gap"],g["module"],g["unregistered"],"GAP5-b%d"%i])
for i,b in enumerate(batches,1):
    with open(os.path.join(INV,"GAP5-b%d.txt"%i),"w",encoding="utf-8",newline="") as f:
        for g in b:
            f.write("GAP|%s|%s|%d|%d\n"%(g["module"],g["path"],g["actual"],g["read_to"]))

# ---------- 7. 完整读虚假清单 ----------
with open(os.path.join(TOOLS,"完整读虚假清单.csv"),"w",encoding="utf-8",newline="") as f:
    w=csv.writer(f); w.writerow(["path","actual_lines","read_to_line","gap_lines","old_status"])
    for r in sorted(fake_full,key=lambda x:-x["gap"]):
        w.writerow([r["path"],r["actual"],r["read_to"],r["gap"],r["old_status"]])
fake_total = sum(1 for r in ledger_rows if r["status"]=="完整读")
fake_rate = len(fake_full)/fake_total*100 if fake_total else 0

# ---------- 8. C类统计 ----------
c_count=collections.Counter(); c_lines=collections.Counter()
for d in ["audit-evidence","audit-findings"]:
    base=os.path.join(ROOT,d)
    if not os.path.isdir(base): continue
    for dp,dn,fn in os.walk(base):
        dn[:]=[x for x in dn if x not in ("node_modules",".git")]
        for x in fn:
            c_count[d]+=1
            try: c_lines[d]+=count_lines(os.path.join(dp,x))
            except: pass
docshist=0; docshist_lines=0
for dp2,dn2,fn2 in os.walk(os.path.join(ROOT,"docs")):
    for x in fn2:
        rel=os.path.relpath(os.path.join(dp2,x),ROOT).replace("\\","/")
        if rel.startswith("docs/operations/V2-") or rel.startswith("docs/architecture-v2/"): continue
        docshist+=1
        try: docshist_lines+=count_lines(os.path.join(dp2,x))
        except: pass
art=0; art_lines=0
for d in ["docker-v2","packages/api-contract","packages/api-core","packages/i18n"]:
    base=os.path.join(ROOT,d,".mimosa")
    if os.path.isdir(base):
        for dp2,dn2,fn2 in os.walk(base):
            for x in fn2:
                art+=1
                try: art_lines+=count_lines(os.path.join(dp2,x))
                except: pass

stats={
 "A":{"files":Af,"lines":Al,"read_files":Arf,"read_lines":Crl,"pct":round(Apct,2)},
 "B":{"files":Bf,"lines":Bl,"read_files":Brf,"read_lines":Brl,"pct":round(Bpct,2)},
 "AB_pct":round(ABpct,2),
 "gapA_files":len(gapA),"gapA_lines":sum(g["gap"] for g in gapA),
 "gapA_unregistered":sum(1 for g in gapA if g["unregistered"]),
 "gapA_unregistered_lines":sum(g["gap"] for g in gapA if g["unregistered"]),
 "gapA_registered_unread":sum(1 for g in gapA if not g["unregistered"]),
 "gapA_registered_unread_lines":sum(g["gap"] for g in gapA if not g["unregistered"]),
 "gapB_files":len(gapB),"gapB_lines":sum(g["gap"] for g in gapB),
 "batches":[(len(b),sum(g["gap"] for g in b)) for b in batches],
 "fake_full_count":len(fake_full),"fake_full_total_claimed":fake_total,
 "fake_full_rate":round(fake_rate,2),
 "C":{"audit-evidence":[c_count["audit-evidence"],c_lines["audit-evidence"]],
       "audit-findings":[c_count["audit-findings"],c_lines["audit-findings"]],
       "docs-non-B-history":[docshist,docshist_lines],
       "mimosa":[art,art_lines],
       "schema.d.ts":[1,count_lines(os.path.join(ROOT,"packages/api-contract/generated/typescript/schema.d.ts"))],
       "HANDOFF-md":[1,count_lines(os.path.join(ROOT,"docs/architecture-v2/HANDOFF-2026-09-19.md"))]},
 "gapA_top20":[{"path":g["path"],"actual":g["actual"],"read_to":g["read_to"],"gap":g["gap"],"mod":g["module"],"unreg":g["unregistered"]} for g in gapA[:20]],
}
with open(os.path.join(TOOLS,"v3_stats.json"),"w",encoding="utf-8") as f:
    json.dump(stats,f,ensure_ascii=False,indent=2)
print(json.dumps(stats,ensure_ascii=False,indent=2))

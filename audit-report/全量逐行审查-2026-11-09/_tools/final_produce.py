# -*- coding: utf-8 -*-
"""覆盖率终裁生产脚本（W2-Y-coverage-final）。
产出：
  1) 01-覆盖账本.csv（覆盖写：磁盘真实行数 + 聚合 read_to + 真实 status）
  2) _tools/未逐行读完清单.csv
  3) _inventory/GAP4-b*.txt（<=45 文件 / <=12000 行每批）
  4) stdout JSON 供 _tools/覆盖率终裁.md 使用
只读源码；写本交付根。
"""
import csv, os, json, collections

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
MASTER = os.path.join(OUT, "01-覆盖账本.csv")
PARTS = os.path.join(OUT, "parts")
TOOLS = os.path.join(OUT, "_tools")
INV   = os.path.join(OUT, "_inventory")

def norm(p): return p.replace("\\","/").strip()
def actual_lines(path):
    try:
        with open(path,"rb") as f: d=f.read()
        if not d: return 0
        n=d.count(b"\n"); return n+(0 if d.endswith(b"\n") else 1)
    except Exception: return None

# ---- physical index ----
SCAN_DIRS=["server-v2","apps","packages","scripts","docker-v2","k8s-v2",".github","docs","audit-evidence"]
phys={}
for d in SCAN_DIRS:
    base=os.path.join(ROOT,d)
    if not os.path.isdir(base): continue
    for dp,dn,fn in os.walk(base):
        dn[:]=[x for x in dn if x not in ("node_modules",".git",".turbo")]
        for x in fn:
            rel=os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/")
            phys[rel]=os.path.join(ROOT,rel)
suffix=collections.defaultdict(list)
for rel in phys:
    segs=rel.split("/")
    for i in range(len(segs)):
        suffix["/".join(segs[i:])].append(rel)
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
    if len(bn)>1:
        for seg in segs[:-1]:
            hit=[r for r in bn if ("/"+seg+"/") in ("/"+r+"/")]
            if len(hit)==1: return hit[0]
        return sorted(bn,key=len)[0]
    return None

# ---- load master ----
with open(MASTER,"r",encoding="utf-8-sig",newline="") as f:
    rd=csv.DictReader(f); rows=list(rd); cols=rd.fieldnames

# ---- aggregate evidence ----
maxrt=collections.defaultdict(int)
def credit(rel,r):
    if rel and r>maxrt[rel]: maxrt[rel]=r

def parse_std(p):
    out=[]
    with open(p,"r",encoding="utf-8-sig",newline="") as f:
        rd=csv.reader(f)
        try: h=next(rd)
        except StopIteration: return out
        h=[c.strip() for c in h]
        fi=next((h.index(c) for c in ("file","path","file_path") if c in h),None)
        ri=next((h.index(c) for c in ("read_to_line","read_to","lines_read","end_line") if c in h),None)
        if fi is None: return out
        for row in rd:
            if not row or len(row)<=fi: continue
            raw=row[fi].strip(); r=0
            if ri is not None and len(row)>ri:
                cell=str(row[ri]).strip()
                try:
                    if "-" in cell and cell[0].isdigit(): r=int(cell.split("-")[-1])
                    else: r=int(float(cell))
                except: r=0
            out.append((raw,r))
    return out

for raw,r in parse_std(MASTER): credit(resolve(raw),r)
for fn in sorted(os.listdir(PARTS)):
    if not fn.endswith("-ledger.csv"): continue
    stem=fn[:-len("-ledger.csv")]; p=os.path.join(PARTS,fn)
    if stem=="W1-17q1":
        with open(p,"r",encoding="utf-8-sig",newline="") as f:
            for row in csv.DictReader(f):
                if (row.get("status") or "").strip().lower() in ("read","done","complete"):
                    try: credit(resolve(row["file"]), int(float(row["lines"])))
                    except: pass
    elif stem=="W1-07bp2":
        with open(p,"r",encoding="utf-8-sig",newline="") as f:
            for row in csv.DictReader(f):
                cell=str(row.get("lines_read","")).strip(); r=0
                try: r=int(cell.split("-")[-1]) if "-" in cell else int(float(cell))
                except: r=0
                credit(resolve(row["file_path"]),r)
    elif stem=="GAPq4":
        with open(p,"r",encoding="utf-8-sig",newline="") as f:
            for row in csv.DictReader(f):
                try: r=int(float(row.get("end_line") or row.get("lines_read") or 0))
                except: r=0
                credit(resolve(row["file"]),r)
    else:
        for raw,r in parse_std(p): credit(resolve(raw),r)

# ---- exemption ----
def exempt_reason(rel):
    q=rel.lower()
    if "/node_modules/" in q or q.startswith("node_modules/"): return "node_modules 依赖产物"
    if "/dist/" in q or q.startswith("dist/"): return "dist 构建产物"
    if "/target/" in q or q.startswith("target/"): return "target Maven 产物"
    if "/coverage/" in q or q.startswith("coverage/"): return "coverage 测试覆盖率报告产物"
    if "/.mimosa/" in q: return ".mimosa 工具运行时产物"
    if q.startswith("docs/") or "/docs/" in q: return "docs/ 历史执行文档（证据，非待审代码）"
    if q.startswith("audit-evidence/") or "/audit-evidence/" in q: return "audit-evidence/ 审计证据快照（历史，非待审代码）"
    if "generated/typescript/schema.d.ts" in q: return "OpenAPI 生成的超大类型文件（约3.5万行）"
    return None

# ---- final loop ----
corrected=[]
gap_rows=[]
exempt_rows=[]
pre_files=pre_lines=pre_readlines=0
post_files=post_lines=post_readlines=0
for r in rows:
    raw=norm(r["file"]); rel=resolve(raw)
    if rel is None:
        continue  # 文件已不存在（19 条 GAPq4 旧 page-editor-v3），不计入分母
    al=actual_lines(phys[rel])
    if al is None or al==0: continue
    er=exempt_reason(rel)
    # 修正前：账本原单元格
    try: pre_rt=int(float(r["read_to_line"] or 0))
    except: pre_rt=0
    pre_decl=int(float(r["lines"] or 0))
    # 修正后：聚合证据
    post_rt=min(maxrt.get(rel,0), al)
    # 写回账本
    nr=dict(r)
    nr["file"]=rel
    nr["lines"]=str(al)
    nr["read_to_line"]=str(post_rt)
    if er:
        nr["status"]="豁免:"+er
        exempt_rows.append((rel,er,al))
    elif post_rt>=al:
        nr["status"]="完整读"
    elif post_rt>0:
        nr["status"]="部分读(已读1-%d,缺%d行)"%(post_rt, al-post_rt)
    else:
        nr["status"]="未读"
    corrected.append(nr)
    if er: continue
    # 修正前口径（仅非豁免，按原单元格；短路径行原 rt 可能为满）
    pre_files+=1; pre_lines+=pre_decl
    pre_readlines+=min(pre_rt, pre_decl)
    post_files+=1; post_lines+=al
    post_readlines+=post_rt
    if post_rt<al:
        gap_rows.append({"slice":r["slice"],"module":r["module"],"path":rel,
                         "actual":al,"read_to":post_rt,"gap":al-post_rt})
gap_rows.sort(key=lambda g:-g["gap"])

pre_pct=pre_readlines/pre_lines*100 if pre_lines else 0
post_pct=post_readlines/post_lines*100 if post_lines else 0

# ---- write corrected ledger (UTF-8 no BOM, canonical header) ----
with open(MASTER,"w",encoding="utf-8",newline="") as f:
    w=csv.DictWriter(f,fieldnames=cols)
    w.writeheader()
    for nr in corrected: w.writerow(nr)

# ---- write gap csv ----
with open(os.path.join(TOOLS,"未逐行读完清单.csv"),"w",encoding="utf-8",newline="") as f:
    w=csv.writer(f); w.writerow(["slice","module","path","actual_lines","read_to_line","gap_lines"])
    for g in gap_rows:
        w.writerow([g["slice"],g["module"],g["path"],g["actual"],g["read_to"],g["gap"]])

# ---- split GAP4-b*.txt batches (<=45 files / <=12000 lines) ----
batches=[]; cur=[]; cur_lines=0
for g in gap_rows:
    if cur and (len(cur)>=45 or cur_lines+g["gap"]>12000):
        batches.append(cur); cur=[]; cur_lines=0
    cur.append(g); cur_lines+=g["gap"]
if cur: batches.append(cur)
# clean old GAP4-b*.txt
for old in glob_old=[]:
    pass
import glob as _g
for oldf in _g.glob(os.path.join(INV,"GAP4-b*.txt")): os.remove(oldf)
for i,b in enumerate(batches,1):
    with open(os.path.join(INV,"GAP4-b%d.txt"%i),"w",encoding="utf-8",newline="") as f:
        for g in b:
            f.write("%s|%s|%s|%d|%d\n"%(g["slice"] or "GAP",g["module"] or "",g["path"],g["actual"],g["read_to"]))

# ---- module bucket of gaps ----
mod_bucket=collections.defaultdict(lambda:[0,0])
for g in gap_rows:
    mod_bucket[g["module"]][0]+=1; mod_bucket[g["module"]][1]+=g["gap"]

stats={
 "master_rows_input":len(rows),
 "rows_after_dropping_gone":len(corrected),
 "pre_pct":round(pre_pct,2),
 "pre_files":pre_files,"pre_lines":pre_lines,"pre_readlines":pre_readlines,
 "post_pct":round(post_pct,2),
 "post_files":post_files,"post_lines":post_lines,"post_readlines":post_readlines,
 "exempt_files":len(exempt_rows),"exempt_lines":sum(x[2] for x in exempt_rows),
 "gap_files":len(gap_rows),"gap_lines":sum(g["gap"] for g in gap_rows),
 "batches":len(batches),
 "batch_sizes":[(len(b),sum(g["gap"] for g in b)) for b in batches],
 "module_bucket":dict(sorted(mod_bucket.items(),key=lambda kv:-kv[1][1])),
 "exempt_breakdown":dict(collections.Counter(x[1] for x in exempt_rows)),
}
with open(os.path.join(TOOLS,"final_stats.json"),"w",encoding="utf-8") as f:
    json.dump(stats,f,ensure_ascii=False,indent=2)
print(json.dumps(stats,ensure_ascii=False,indent=2))

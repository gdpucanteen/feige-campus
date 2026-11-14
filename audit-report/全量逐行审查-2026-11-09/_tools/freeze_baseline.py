# -*- coding: utf-8 -*-
"""W2-F-freeze: 冻结基线时点 T 的 A 类清单 + 审计后改动清单。
只读扫描：enumerate A files -> sha256 (1MB chunk) / lines (splitlines) / mtime_utc.
Pass2 re-stat 检测扫描中途 mtime 仍在变动的文件。
"""
import csv, os, sys, json, hashlib, datetime, glob as _glob, collections

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
TOOLS= os.path.join(OUT, "_tools")
MASTER = os.path.join(OUT, "01-覆盖账本.csv")
FINDS  = os.path.join(OUT, "findings.csv")
SNAP   = os.path.join(TOOLS, "基线哈希-独立复核.csv")

CST = datetime.timezone(datetime.timedelta(hours=8))
# 审查窗口起点：inventory 盘点时刻 02:51:07 之后；02:51:06/07 是 git checkout 统一戳，属噪音
WINDOW_START = datetime.datetime(2026,11,9,2,52,0, tzinfo=CST)

def norm(p): return p.replace("\\","/").strip()

# ---------- replicate A-class collection (cat==A only) from recount_v3 ----------
items=[]
def add(rel,cat,module):
    if cat=="A": items.append({"path":rel,"module":module})

sv2=os.path.join(ROOT,"server-v2")
for dp,dn,fn in os.walk(sv2):
    dn[:]=[x for x in dn if x not in ("target","node_modules",".git")]
    for x in fn:
        rel=os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/")
        if x.endswith(".java"): add(rel,"A","server-v2/java")
        elif x=="pom.xml": add(rel,"A","server-v2/pom")
        elif x.endswith((".yml",".yaml",".properties")): add(rel,"A","server-v2/config")
        elif x.endswith(".xml"): add(rel,"A","server-v2/config")
        if "db/migration" in rel and (x.startswith("V") or x.startswith("U")) and x.endswith(".sql"):
            if not any(i["path"]==rel for i in items): add(rel,"A","flyway-migration")

for app,mod in [("apps/mini-program/src/v2","mini-program"),("apps/admin/src/v2","admin")]:
    base=os.path.join(ROOT,app)
    for dp,dn,fn in os.walk(base):
        dn[:]=[x for x in dn if x not in ("node_modules","dist",".mimosa")]
        for x in fn:
            if x.endswith((".ts",".vue",".scss",".json")):
                add(os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/"),"A",mod)

for pkg,mod in [("packages/api-contract","api-contract"),("packages/api-core","api-core"),
                ("packages/ui","ui"),("packages/i18n","i18n")]:
    base=os.path.join(ROOT,pkg)
    if not os.path.isdir(base): continue
    for dp,dn,fn in os.walk(base):
        dn[:]=[x for x in dn if x not in ("node_modules",".mimosa","dist",".turbo","coverage")]
        for x in fn:
            rel=os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/")
            if rel=="packages/api-contract/generated/typescript/schema.d.ts":
                continue  # C class excluded
            add(rel,"A",mod)

sc=os.path.join(ROOT,"scripts","v2")
for dp,dn,fn in os.walk(sc):
    for x in fn:
        add(os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/"),"A","scripts/v2")

wf=os.path.join(ROOT,".github","workflows")
for x in os.listdir(wf):
    if "v2" in x and x.endswith((".yml",".yaml")): add(".github/workflows/"+x,"A","github-workflows")

for d in ["docker-v2","k8s-v2"]:
    base=os.path.join(ROOT,d)
    for dp,dn,fn in os.walk(base):
        dn[:]=[x for x in dn if x not in (".mimosa",)]
        for x in fn:
            add(os.path.relpath(os.path.join(dp,x),ROOT).replace("\\","/"),"A",d)

# dedupe
seen=set(); items=[i for i in items if not (i["path"] in seen or seen.add(i["path"]))]
items.sort(key=lambda i:i["path"])

# ---------- load ledger ----------
ledger={}  # path -> read_to_line
with open(MASTER,encoding="utf-8-sig",newline="") as f:
    for r in csv.DictReader(f):
        if r.get("category")=="A":
            try: ledger[norm(r["path"])] = int(r["read_to_line"])
            except: pass

# ---------- load independent snapshot (06:28) ----------
snap={}  # norm path -> (sha16, mtime_str, lines)
if os.path.isfile(SNAP):
    with open(SNAP,encoding="utf-8-sig",newline="") as f:
        for r in csv.reader(f):
            if not r or r[0]=="类别": continue
            if len(r)>=5:
                snap[norm(r[1])] = (r[2].strip(), r[4].strip(), r[3].strip())

# ---------- load findings ----------
findings_by_file=collections.Counter()
with open(FINDS,encoding="utf-8-sig",newline="") as f:
    for r in csv.DictReader(f):
        fp=norm(r.get("file",""))
        if fp: findings_by_file[fp]+=1

# ---------- PASS 1: measure ----------
t_start = datetime.datetime.now(CST)
records=[]
errs=[]
for it in items:
    ap=os.path.join(ROOT,it["path"])
    if not os.path.isfile(ap):
        errs.append(("missing",it["path"])); continue
    try:
        st=os.stat(ap)
        h=hashlib.sha256()
        with open(ap,"rb") as fh:
            while True:
                chunk=fh.read(1<<20)
                if not chunk: break
                h.update(chunk)
        sha=h.hexdigest()
        with open(ap,"rb") as fh: d=fh.read()
        lines=len(d.decode("utf-8",errors="replace").splitlines()) if d else 0
        records.append({
            "path":it["path"], "module":it["module"], "sha256":sha, "lines":lines,
            "mtime_ns":st.st_mtime_ns, "size":st.st_size,
        })
    except Exception as e:
        errs.append((type(e).__name__, it["path"]))

t_mid = datetime.datetime.now(CST)

# ---------- 盯梢：睡 3 秒后再 stat 一遍，捕捉窗口内正在写盘的文件 ----------
import time; time.sleep(3)

# ---------- PASS 2: re-stat to detect moving files ----------
moving=[]
vanished=[]
for rec in records:
    ap=os.path.join(ROOT,rec["path"])
    if not os.path.isfile(ap):
        vanished.append(rec["path"]); continue
    try:
        st2=os.stat(ap)
        if st2.st_mtime_ns != rec["mtime_ns"]:
            moving.append({"path":rec["path"],
                           "mt1":rec["mtime_ns"], "mt2":st2.st_mtime_ns,
                           "size1":rec["size"], "size2":st2.st_size})
    except Exception as e:
        errs.append(("restat:"+type(e).__name__, rec["path"]))

t_end = datetime.datetime.now(CST)

# ---------- write 基线冻结清单.csv (T3) ----------
out_csv = os.path.join(TOOLS,"基线冻结清单.csv")
total_lines=0
gap_buckets=collections.Counter()
with open(out_csv,"w",encoding="utf-8",newline="") as f:
    f.write("#frozen_at=T3=%s\n" % t_start.strftime("%Y-%m-%dT%H:%M:%S+08:00"))
    f.write("#scanned_to=%s\n" % t_mid.strftime("%Y-%m-%dT%H:%M:%S+08:00"))
    f.write("#pass2_ended=%s\n" % t_end.strftime("%Y-%m-%dT%H:%M:%S+08:00"))
    f.write("#elapsed_sec=%.1f\n" % (t_end-t_start).total_seconds())
    f.write("#files=%d note=path,sha256,lines,mtime_utc,category,ledger_read_to,gap_at_freeze\n" % len(records))
    w=csv.writer(f)
    w.writerow(["path","sha256","lines","mtime_utc","category","ledger_read_to","gap_at_freeze"])
    for rec in records:
        total_lines += rec["lines"]
        rt=ledger.get(rec["path"],0)
        gap=max(0, rec["lines"]-rt)
        if gap==0: gap_buckets["0"]+=1
        elif gap<=5: gap_buckets["1-5"]+=1
        elif gap<=50: gap_buckets["6-50"]+=1
        else: gap_buckets["50+"]+=1
        mdt=datetime.datetime.fromtimestamp(rec["mtime_ns"]/1e9, tz=datetime.timezone.utc)
        w.writerow([rec["path"], rec["sha256"], rec["lines"],
                    mdt.strftime("%Y-%m-%dT%H:%M:%SZ"),
                    rec["module"], rt, gap])

# ---------- T3 vs T2 comparison ----------
t2_csv=os.path.join(TOOLS,"基线冻结清单-T2.csv")
t2_sha={}; t2_lines={}; t2_mtime={}
if os.path.isfile(t2_csv):
    with open(t2_csv,encoding="utf-8") as f:
        t2lines=[l for l in f if not l.startswith("#")]
    for r in csv.DictReader(t2lines):
        t2_sha[r["path"]]=r["sha256"]
        t2_lines[r["path"]]=int(r["lines"])
        t2_mtime[r["path"]]=r["mtime_utc"]

rec_by_path={r["path"]:r for r in records}
unchanged=[]; modified=[]; added=[]; removed=[]
for p,sha in t2_sha.items():
    if p not in rec_by_path:
        removed.append(p)
    elif rec_by_path[p]["sha256"]!=sha:
        modified.append({"path":p,"sha256_before":sha,"sha256_after":rec_by_path[p]["sha256"],
                         "lines_before":t2_lines[p],"lines_after":rec_by_path[p]["lines"],
                         "mtime_before":t2_mtime[p]})
    else:
        unchanged.append(p)
for p in rec_by_path:
    if p not in t2_sha:
        added.append({"path":p,"module":rec_by_path[p]["module"],"lines":rec_by_path[p]["lines"]})

# ---------- reset 审计后改动清单.csv (from T3, empty) ----------
drift_csv = os.path.join(TOOLS,"审计后改动清单.csv")
with open(drift_csv,"w",encoding="utf-8",newline="") as f:
    f.write("# 审计后改动清单（T3 起算）\n")
    f.write("# 自 %s 起，A 类文件 sha256/mtime 漂移登记于此；当前为空（T3 刚冻结）。\n" % t_start.strftime("%Y-%m-%dT%H:%M:%S+08:00"))
    f.write("# T2→T3 的既有漂移已在 基线冻结说明.md 《T3 与 universe 修正》节列清，不重复登记。\n")
    w=csv.writer(f)
    w.writerow(["path","mtime_before","mtime_after","sha256_before","sha256_after","affected_findings","risk_note"])

# ---------- stats ----------
stats={
 "t_start":t_start.strftime("%Y-%m-%dT%H:%M:%S+08:00"),
 "t_mid":t_mid.strftime("%Y-%m-%dT%H:%M:%S+08:00"),
 "t_end":t_end.strftime("%Y-%m-%dT%H:%M:%S+08:00"),
 "elapsed_sec":round((t_end-t_start).total_seconds(),1),
 "a_files":len(records),
 "a_lines":total_lines,
 "errs":errs[:20],
 "moving":moving,
 "vanished":vanished,
 "gap_buckets":dict(gap_buckets),
 "t2_compare":{
   "t2_files":len(t2_sha),
   "unchanged":len(unchanged),
   "modified":modified,
   "added":added,
   "removed":removed,
 },
}
with open(os.path.join(TOOLS,"freeze_stats.json"),"w",encoding="utf-8") as f:
    json.dump(stats,f,ensure_ascii=False,indent=2)
print(json.dumps(stats,ensure_ascii=False,indent=2))

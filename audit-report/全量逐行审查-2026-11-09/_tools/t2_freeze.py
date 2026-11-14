# -*- coding: utf-8 -*-
"""T2-freeze: snapshot all A-class files at T2 moment (sha256 / lines / mtime).
Does NOT compute drift — that starts from T2 forward. Outputs 基线冻结清单.csv (T2)."""
import csv, os, hashlib, datetime, json

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
TOOLS= os.path.join(OUT, "_tools")

CST = datetime.timezone(datetime.timedelta(hours=8))

def norm(p): return p.replace("\\","/").strip()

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
                continue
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

seen=set(); items=[i for i in items if not (i["path"] in seen or seen.add(i["path"]))]
items.sort(key=lambda i:i["path"])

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
        records.append({"path":it["path"], "module":it["module"], "sha256":sha,
                        "lines":lines, "mtime_ns":st.st_mtime_ns, "size":st.st_size})
    except Exception as e:
        errs.append((type(e).__name__, it["path"]))

out_csv = os.path.join(TOOLS,"基线冻结清单.csv")
total_lines=0
with open(out_csv,"w",encoding="utf-8",newline="") as f:
    f.write("#frozen_at=T2=%s\n" % t_start.strftime("%Y-%m-%dT%H:%M:%S+08:00"))
    f.write("#files=%d\n" % len(records))
    f.write("#note=T2 基线自本时点起算；审计后改动清单从本清单向后 diff。\n")
    w=csv.writer(f)
    w.writerow(["path","sha256","lines","mtime_utc","category"])
    for rec in records:
        total_lines += rec["lines"]
        mdt=datetime.datetime.fromtimestamp(rec["mtime_ns"]/1e9, tz=datetime.timezone.utc)
        w.writerow([rec["path"], rec["sha256"], rec["lines"],
                    mdt.strftime("%Y-%m-%dT%H:%M:%SZ"), rec["module"]])

# Reset 审计后改动清单.csv — empty from T2
drift_csv = os.path.join(TOOLS,"审计后改动清单.csv")
with open(drift_csv,"w",encoding="utf-8",newline="") as f:
    f.write("# 审计后改动清单（T2 起算）\n")
    f.write("# 自 %s 起，A 类文件的任何 sha256/mtime 漂移登记于此；当前为空。\n" % t_start.strftime("%Y-%m-%dT%H:%M:%S+08:00"))
    w=csv.writer(f)
    w.writerow(["path","mtime_before","mtime_after","sha256_before","sha256_after","affected_findings","risk_note"])

stats={
 "frozen_at":t_start.strftime("%Y-%m-%dT%H:%M:%S+08:00"),
 "a_files":len(records),
 "a_lines":total_lines,
 "errs":errs[:20],
}
print(json.dumps(stats,ensure_ascii=False,indent=2))

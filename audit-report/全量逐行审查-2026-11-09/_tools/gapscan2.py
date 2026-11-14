# -*- coding: utf-8 -*-
"""v2: 用后缀匹配修正 ledger 与 universe 的路径口径不一致，再算真实覆盖率。
匹配顺序：绝对路径命中 -> 归一化后命中 -> 最长后缀唯一命中 -> 多命中取唯一 basename。
输出 _tools/gapscan_summary2.txt / gapscan_gaps2.csv / gapscan_unmatched.csv
"""
import csv, os, glob

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
PARTS= os.path.join(OUT, "parts")
TOOLS= os.path.join(OUT, "_tools")
EXEMPT_PARTS = ("/node_modules/","/dist/","/target/","/coverage/","/.mimosa/","/.git/")

def toabs(p):
    p = p.strip().strip('"').replace("\\","/")
    if not p: return None
    if p.startswith("/") or (len(p)>1 and p[1]==":"):
        return os.path.normpath(p)
    return os.path.normpath(os.path.join(ROOT,p))

def actual_lines(path):
    try:
        with open(path,"rb") as f: d=f.read()
        if not d: return 0
        n=d.count(b"\n")
        return n+(0 if d.endswith(b"\n") else 1)
    except Exception: return None

# 1) universe：仓库真实文件（用 inventory 提供的 path 集合 + 目录遍历兜底）
universe=set()
for f in glob.glob(os.path.join(OUT,"_inventory","*.txt")):
    with open(f,"r",encoding="utf-8",errors="replace") as fh:
        for line in fh:
            parts=line.rstrip("\n").split("|")
            if len(parts)>=3:
                a=toabs(parts[2])
                if a and os.path.isfile(a): universe.add(a)
# 目录遍历兜底（覆盖 inventory 漏记的）
SCAN_DIRS=["server-v2","apps/mini-program/src/v2","apps/admin/src/v2",
           "packages","scripts/v2","docker-v2","k8s-v2","docs","audit-evidence",".github"]
EXTS=(".java",".ts",".vue",".mjs",".js",".json",".sql",".yml",".yaml",".md",".sh",".ps1",".scss",".css",".html",".toml",".xml")
for d in SCAN_DIRS:
    base=os.path.join(ROOT,d)
    if not os.path.isdir(base): continue
    for dp,dn,fn in os.walk(base):
        dn[:]=[x for x in dn if x not in ("node_modules","dist","target","coverage",".mimosa",".git")]
        q=dp.replace("\\","/").lower()
        if any(s in q+"/" for s in EXEMPT_PARTS): continue
        for x in fn:
            if x.lower().endswith(EXTS):
                universe.add(os.path.normpath(os.path.join(dp,x)))

def exempt(p):
    q=p.replace("\\","/").lower()
    return any(s in q for s in EXEMPT_PARTS)

# 后缀索引
bybasename={}
for p in universe:
    bybasename.setdefault(os.path.basename(p),[]).append(p)

def resolve(p):
    a=toabs(p)
    if not a: return None,None
    if a in universe: return a,"exact"
    a2=os.path.normpath(a)
    if a2 in universe: return a2,"exact"
    b=os.path.basename(a2)
    cands=bybasename.get(b,[])
    if len(cands)==1: return cands[0],"basename"
    if len(cands)>1:
        tail=a2.replace("\\","/").split("/")
        for k in range(2,min(len(tail),6)+1):
            suf="/".join(tail[-k:])
            m=[c for c in cands if c.replace("\\","/").endswith(suf)]
            if len(m)==1: return m[0],"suffix%d"%k
        # 多命中：按后缀长度挑最像
        best=None;bl=-1
        for c in cands:
            cn=c.replace("\\","/")
            for k in range(2,min(len(tail),6)+1):
                suf="/".join(tail[-k:])
                if cn.endswith(suf) and k>bl: bl=k;best=c
        if best: return best,"suffix-ambiguous(%d)"%len(cands)
    return None,"unmatched"

readmap={}
unmatched=[]
ledger_files=glob.glob(os.path.join(PARTS,"*ledger*.csv"))
for lg in ledger_files:
    unit=os.path.basename(lg).split("-ledger")[0].split("_ledger")[0]
    try:
        with open(lg,"r",encoding="utf-8-sig",newline="") as f:
            rd=csv.reader(f); header=next(rd,None)
            if not header: continue
            hl=[h.strip().lower() for h in header]
            fi=None
            for c in ("file","path","rel_path"):
                if c in hl: fi=hl.index(c);break
            ri=None
            for c in ("read_to_line","read_to","lines_read","read_to_line_no"):
                if c in hl: ri=hl.index(c);break
            if fi is None: continue
            for row in rd:
                if len(row)<=fi: continue
                raw=row[fi]
                r=0
                if ri is not None and len(row)>ri:
                    try: r=int(float(str(row[ri]).strip() or 0))
                    except Exception: r=0
                a,how=resolve(raw)
                if a is None:
                    unmatched.append((os.path.basename(lg),raw,r)); continue
                prev=readmap.get(a)
                if prev is None or r>prev[0]:
                    readmap[a]=(r,unit,[os.path.basename(lg)])
                elif os.path.basename(lg) not in prev[2]:
                    readmap[a]=(prev[0],prev[1],prev[2]+[os.path.basename(lg)])
    except Exception as e:
        print("ERR",lg,e)

tot_f=tot_l=0; rd_f=rd_l=0; gap_f=gap_l=0; ex_f=ex_l=0; z0=0
rows=[]
for p in sorted(universe):
    al=actual_lines(p)
    if al is None or al==0: continue
    if exempt(p): ex_f+=1; ex_l+=al; continue
    tot_f+=1; tot_l+=al
    r=readmap.get(p,(0,"",[]))[0]
    rt=min(r,al)
    if rt==0: z0+=1
    if rt>=al: rd_f+=1; rd_l+=al
    else:
        gap_f+=1; gap_l+=al-rt
        rows.append({"path":os.path.relpath(p,ROOT).replace("\\","/"),"actual_lines":al,
                     "max_read_to":rt,"gap":al-rt,"unit":readmap.get(p,("","",[]))[1],
                     "ledgers":";".join(readmap.get(p,("","",[]))[2])})
rows.sort(key=lambda x:-x["gap"])

with open(os.path.join(TOOLS,"gapscan_gaps2.csv"),"w",encoding="utf-8",newline="") as f:
    w=csv.DictWriter(f,fieldnames=["path","actual_lines","max_read_to","gap","unit","ledgers"])
    w.writeheader(); w.writerows(rows)
with open(os.path.join(TOOLS,"gapscan_unmatched.csv"),"w",encoding="utf-8",newline="") as f:
    w=csv.writer(f); w.writerow(["ledger","raw_path","read_to"]); w.writerows(unmatched)

cov=(rd_l/tot_l*100) if tot_l else 0
with open(os.path.join(TOOLS,"gapscan_summary2.txt"),"w",encoding="utf-8") as f:
    f.write("ledgers: %d | universe: %d files / %d lines | matched ledger rows: %d | unmatched rows: %d\n"
            %(len(ledger_files),tot_f,tot_l,len(readmap),len(unmatched)))
    f.write("已读完: %d files / %d lines\n"%(rd_f,rd_l))
    f.write("核心覆盖率: %.2f%%\n"%cov)
    f.write("缺口: %d files / %d lines（其中 read_to=0: %d）\n"%(gap_f,gap_l,z0))
    f.write("豁免: %d files / %d lines\n"%(ex_f,ex_l))
    f.write("\nTOP 30 缺口:\n")
    for r in rows[:30]:
        f.write("%6d  %6d  %s  [%s]\n"%(r["gap"],r["actual_lines"],r["path"],r["unit"]))
    f.write("\nUNMATCHED 前 20:\n")
    for u in unmatched[:20]:
        f.write("%s | %s | %s\n"%u)
print(open(os.path.join(TOOLS,"gapscan_summary2.txt"),encoding="utf-8").read())

# -*- coding: utf-8 -*-
"""覆盖率终裁（W2-Y-coverage-final）：
1) 主账本 3106 行逐行解析到物理磁盘文件（短路径/改名路径后缀解析）
2) 磁盘真实行数校准
3) 汇总 parts/*-ledger.csv 全部证据（含 W1-17q1/W1-07bp2/GAPq4 异类 schema），按物理文件取 max read_to
4) 豁免分类（.mimosa/ coverage/ node_modules/ dist/ target/ 生成 schema.d.ts locale 聚合）
5) 输出 stats JSON + 修正后账本 + 未读完清单
只读源码；产出写 _tools 与交付根。
"""
import csv, os, json, collections

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
MASTER = os.path.join(OUT, "01-覆盖账本.csv")
PARTS = os.path.join(OUT, "parts")
TOOLS = os.path.join(OUT, "_tools")

def norm(p):
    return p.replace("\\", "/").strip()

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

# ---------- 1. 全仓库物理文件索引（用于后缀解析） ----------
SCAN_DIRS = ["server-v2", "apps", "packages", "scripts", "docker-v2", "k8s-v2", ".github", "docs", "audit-evidence"]
EXTS = (".java",".ts",".vue",".mjs",".js",".json",".sql",".yml",".yaml",".md",".sh",".ps1",".scss",".css",".html",".toml",".xml",".properties")
phys = {}   # relpath(unix) -> abspath
for d in SCAN_DIRS:
    base = os.path.join(ROOT, d)
    if not os.path.isdir(base): continue
    for dp, dn, fn in os.walk(base):
        dn[:] = [x for x in dn if x not in ("node_modules",".git",".turbo")]
        for x in fn:
            rel = os.path.relpath(os.path.join(dp,x), ROOT).replace("\\","/")
            phys[rel] = os.path.join(ROOT, rel)
print("physical files indexed:", len(phys))

# suffix index: last-k path segment -> list of relpaths
suffix = collections.defaultdict(list)
for rel in phys:
    segs = rel.split("/")
    for i in range(len(segs)):
        key = "/".join(segs[i:])
        suffix[key].append(rel)

def resolve(raw):
    """Return relpath(unix) on disk, or None."""
    p = norm(raw)
    if p in phys: return p
    # try as-is under root
    cand = os.path.join(ROOT, p)
    if os.path.isfile(cand):
        return p
    # exact suffix match
    if p in suffix:
        cands = suffix[p]
        if len(cands) == 1: return cands[0]
        # if multiple, prefer one whose tail equals basename and shortest prefix
        return sorted(cands, key=len)[0]
    # basename
    base = p.split("/")[-1]
    # try last-2, last-3 segments
    segs = p.split("/")
    for k in range(min(len(segs),5), 1, -1):
        key = "/".join(segs[-k:])
        if key in suffix:
            cands = suffix[key]
            if len(cands) == 1: return cands[0]
    # basename only
    bn = [rel for rel in phys if rel.split("/")[-1] == base]
    if len(bn) == 1: return bn[0]
    if len(bn) > 1:
        # prefer the one containing a distinctive dir from p
        for seg in segs[:-1]:
            hit = [rel for rel in bn if "/"+seg+"/" in "/"+rel+"/" or rel.startswith(seg+"/")]
            if len(hit) == 1: return hit[0]
        return sorted(bn, key=len)[0]
    return None

# ---------- 2. 读主账本 ----------
with open(MASTER, "r", encoding="utf-8-sig", newline="") as f:
    rd = csv.DictReader(f)
    rows = list(rd)
    cols = rd.fieldnames
print("master rows:", len(rows))

# resolve each row to physical file
rowmap = []   # dict per row
unresolved_rows = []
for r in rows:
    raw = norm(r["file"])
    rel = resolve(raw)
    if rel is None:
        unresolved_rows.append(r)
        rowmap.append({"row": r, "rel": None, "raw": raw})
    else:
        rowmap.append({"row": r, "rel": rel, "raw": raw})

resolved_n = sum(1 for x in rowmap if x["rel"])
print("resolved to disk:", resolved_n, " unresolved:", len(unresolved_rows))
for u in unresolved_rows:
    print("   UNRESOLVED:", u["slice"], u["file"])

# ---------- 3. 收集全部 ledger 证据 -> physical rel -> max rt ----------
maxrt = collections.defaultdict(int)

def credit(rel, r):
    if rel and r > maxrt[rel]:
        maxrt[rel] = r

def parse_standard(path):
    """Standard schema: file|path + read_to_line."""
    out = []
    with open(path, "r", encoding="utf-8-sig", newline="") as f:
        rd = csv.reader(f)
        try: header = next(rd)
        except StopIteration: return out
        h = [c.strip() for c in header]
        fi = next((h.index(c) for c in ("file","path","file_path") if c in h), None)
        ri = next((h.index(c) for c in ("read_to_line","read_to","lines_read") if c in h), None)
        if fi is None: return out
        for row in rd:
            if not row or len(row) <= fi: continue
            raw = row[fi].strip()
            r = 0
            if ri is not None and len(row) > ri:
                cell = str(row[ri]).strip()
                # form: "231" or "1-231"
                if "-" in cell and cell[0].isdigit():
                    try: r = int(cell.split("-")[-1])
                    except: r = 0
                else:
                    try: r = int(float(cell))
                    except: r = 0
            out.append((raw, r))
    return out

# master itself
for raw, r in parse_standard(MASTER):
    rel = resolve(raw)
    credit(rel, r)

# parts ledgers: handle per-slice special schemas
special = {
    "W1-17q1": ("file", "lines", "status"),   # status=read => read_to=lines
    "W1-07bp2": ("file_path", "lines_read", "status"),  # lines_read="1-218"
    "GAPq4": ("file", "end_line", "status"),   # end_line
}
for fn in sorted(os.listdir(PARTS)):
    if not fn.endswith("-ledger.csv"): continue
    stem = fn[:-len("-ledger.csv")]
    p = os.path.join(PARTS, fn)
    if stem == "W1-17q1":
        with open(p, "r", encoding="utf-8-sig", newline="") as f:
            rd = csv.DictReader(f)
            for row in rd:
                if (row.get("status") or "").strip().lower() in ("read","done","complete"):
                    rel = resolve(row["file"])
                    try: credit(rel, int(float(row["lines"])))
                    except: pass
    elif stem == "W1-07bp2":
        with open(p, "r", encoding="utf-8-sig", newline="") as f:
            rd = csv.DictReader(f)
            for row in rd:
                rel = resolve(row["file_path"])
                cell = str(row.get("lines_read","")).strip()
                r = 0
                if "-" in cell:
                    try: r = int(cell.split("-")[-1])
                    except: r = 0
                else:
                    try: r = int(float(cell))
                    except: r = 0
                credit(rel, r)
    elif stem == "GAPq4":
        with open(p, "r", encoding="utf-8-sig", newline="") as f:
            rd = csv.DictReader(f)
            for row in rd:
                rel = resolve(row["file"])
                try: r = int(float(row.get("end_line") or row.get("lines_read") or 0))
                except: r = 0
                credit(rel, r)
    else:
        for raw, r in parse_standard(p):
            rel = resolve(raw)
            credit(rel, r)

print("physical files with read evidence:", len(maxrt))

# ---------- 4. 豁免分类 ----------
def exempt_reason(rel):
    q = rel.lower()
    if "/node_modules/" in q or q.startswith("node_modules/"): return "node_modules 依赖产物"
    if "/dist/" in q or q.startswith("dist/"): return "dist 构建产物"
    if "/target/" in q or q.startswith("target/"): return "target Maven 产物"
    if "/coverage/" in q or q.startswith("coverage/"): return "coverage 测试覆盖率报告产物"
    if "/.mimosa/" in q: return ".mimosa 工具运行时产物"
    if q.startswith("docs/") or "/docs/" in q: return "docs/ 历史/执行文档（证据，非待审代码）"
    if q.startswith("audit-evidence/") or "/audit-evidence/" in q: return "audit-evidence/ 审计证据快照（历史，非待审代码）"
    if "generated/typescript/schema.d.ts" in q: return "OpenAPI 生成的超大类型文件（3.5万行）"
    return None

# ---------- 5. 逐行终算 ----------
denom_files = denom_lines = 0
read_files = read_lines = 0
exempt_files = exempt_lines = 0
gap_rows = []
for x in rowmap:
    r = x["row"]; rel = x["rel"]
    if rel is None:
        # 文件已不存在：不计入分母（物理上不存在的代码）
        continue
    al = actual_lines(phys[rel])
    if al is None or al == 0:
        continue
    er = exempt_reason(rel)
    rt = min(maxrt.get(rel, 0), al)
    if er:
        exempt_files += 1; exempt_lines += al
        continue
    denom_files += 1; denom_lines += al
    if rt >= al:
        read_files += 1; read_lines += al
    else:
        read_lines += rt
        if rt > 0: read_files += 1
        gap_rows.append({
            "path": rel, "slice": r["slice"], "module": r["module"],
            "actual": al, "read_to": rt, "gap": al - rt,
            "raw": x["raw"], "raw_rt": r["read_to_line"],
        })

gap_rows.sort(key=lambda g: -g["gap"])
core_pct = read_lines/denom_lines*100 if denom_lines else 0

stats = {
    "master_rows": len(rows),
    "resolved_to_disk": resolved_n,
    "unresolved_rows": len(unresolved_rows),
    "unresolved_list": [{"slice":u["slice"],"file":u["file"],"lines":u["lines"]} for u in unresolved_rows],
    "denom_files": denom_files,
    "denom_lines": denom_lines,
    "read_files": read_files,
    "read_lines": read_lines,
    "exempt_files": exempt_files,
    "exempt_lines": exempt_lines,
    "core_pct": round(core_pct, 2),
    "gap_count": len(gap_rows),
    "gap_lines": sum(g["gap"] for g in gap_rows),
}
with open(os.path.join(TOOLS, "final_stats.json"), "w", encoding="utf-8") as f:
    json.dump(stats, f, ensure_ascii=False, indent=2)

print(json.dumps({k:v for k,v in stats.items() if k!="unresolved_list"}, ensure_ascii=False, indent=2))
print("\nTOP 30 gaps:")
for g in gap_rows[:30]:
    print("  %6d / %6d  %s  [%s]" % (g["gap"], g["actual"], g["path"], g["slice"]))

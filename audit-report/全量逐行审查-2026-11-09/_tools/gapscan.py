# -*- coding: utf-8 -*-
"""扫描所有 ledger，逐文件比对 read_to_line 与实际行数，输出权威缺口清单。
只读，不改源码，不写业务目录。输出：
  _tools/gapscan_gaps.csv   仍未读完的文件（path,actual_lines,max_read_to,unit,source_ledgers）
  _tools/gapscan_summary.txt 汇总
"""
import csv, os, glob, sys

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
PARTS= os.path.join(OUT, "parts")
TOOLS= os.path.join(OUT, "_tools")

def norm(p):
    p = p.strip().strip('"')
    if not p: return None
    p = p.replace("\\", "/")
    if p.startswith("/") or (len(p) > 1 and p[1] == ":"):
        return os.path.normpath(p)
    return os.path.normpath(os.path.join(ROOT, p))

def actual_lines(path):
    try:
        with open(path, "rb") as f:
            data = f.read()
        if not data: return 0
        n = data.count(b"\n")
        if not data.endswith(b"\n"): n += 1
        return n
    except Exception:
        return None

# 收集 ledger
ledgers = glob.glob(os.path.join(PARTS, "*ledger*.csv"))
readmap = {}   # key -> (max_read_to, unit, [ledger names])
bad_rows = 0
for lg in ledgers:
    unit = os.path.basename(lg).replace("-ledger.csv","").replace("_ledger.csv","")
    try:
        with open(lg, "r", encoding="utf-8-sig", newline="") as f:
            rd = csv.reader(f)
            header = next(rd, None)
            if not header: continue
            hl = [h.strip().lower() for h in header]
            # 定位列
            fi = None
            for cand in ("file","path","rel_path"):
                if cand in hl: fi = hl.index(cand); break
            ri = None
            for cand in ("read_to_line","read_to","lines_read","read_to_line_no"):
                if cand in hl: ri = hl.index(cand); break
            if fi is None:
                continue
            for row in rd:
                if len(row) <= fi: continue
                p = norm(row[fi])
                if not p: continue
                r = 0
                if ri is not None and len(row) > ri:
                    try: r = int(float(str(row[ri]).strip() or 0))
                    except Exception: r = 0; bad_rows += 1
                prev = readmap.get(p)
                if prev is None or r > prev[0]:
                    readmap[p] = (r, unit, [os.path.basename(lg)])
                elif prev is not None and os.path.basename(lg) not in prev[2]:
                    readmap[p] = (prev[0], prev[1], prev[2] + [os.path.basename(lg)])
    except Exception as e:
        print("ERR ledger", lg, e)

# 读 inventory universe
inv = glob.glob(os.path.join(OUT, "_inventory", "*.txt"))
universe = set()
for f in inv:
    try:
        with open(f, "r", encoding="utf-8", errors="replace") as fh:
            for line in fh:
                parts = line.strip().split("|")
                if len(parts) >= 3:
                    p = norm(parts[2])
                    if p: universe.add(p)
    except Exception:
        pass
# 也把 ledger 里出现过的文件算进 universe
universe |= set(readmap.keys())

EXEMPT_PARTS = ("/node_modules/", "/dist/", "/target/", "/coverage/", "/.mimosa/", "/.git/")
def exempt(p):
    q = p.replace("\\","/").lower()
    return any(s in q for s in EXEMPT_PARTS)

rows = []
tot_files = 0; tot_lines = 0
read_files = 0; read_lines = 0
gap_files = 0; gap_lines = 0
ex_files = 0; ex_lines = 0
zero_read = 0

for p in sorted(universe):
    al = actual_lines(p)
    if al is None:
        continue
    if al == 0: continue
    if exempt(p):
        ex_files += 1; ex_lines += al; continue
    tot_files += 1; tot_lines += al
    r = readmap.get(p, (0, "", []))
    rt = min(r[0], al)
    if rt == 0: zero_read += 1
    if rt >= al:
        read_files += 1; read_lines += al
    else:
        gap_files += 1; gap_lines += al - rt
        rows.append({
            "path": os.path.relpath(p, ROOT).replace("\\","/"),
            "actual_lines": al,
            "max_read_to": rt,
            "gap": al - rt,
            "unit": r[1],
            "ledgers": ";".join(r[2]),
        })

rows.sort(key=lambda x: -x["gap"])
with open(os.path.join(TOOLS, "gapscan_gaps.csv"), "w", encoding="utf-8", newline="") as f:
    w = csv.DictWriter(f, fieldnames=["path","actual_lines","max_read_to","gap","unit","ledgers"])
    w.writeheader(); w.writerows(rows)

core_cov = (read_lines / tot_lines * 100) if tot_lines else 0
with open(os.path.join(TOOLS, "gapscan_summary.txt"), "w", encoding="utf-8") as f:
    f.write("ledgers scanned: %d\n" % len(ledgers))
    f.write("bad read_to cells: %d\n" % bad_rows)
    f.write("universe(核心,扣豁免): %d files / %d lines\n" % (tot_files, tot_lines))
    f.write("已读完: %d files / %d lines\n" % (read_files, read_lines))
    f.write("核心覆盖率: %.2f%%\n" % core_cov)
    f.write("缺口: %d files / %d lines\n" % (gap_files, gap_lines))
    f.write("其中 read_to=0(疑似漏填): %d files\n" % zero_read)
    f.write("豁免: %d files / %d lines\n" % (ex_files, ex_lines))
    f.write("\nTOP 40 缺口:\n")
    for r in rows[:40]:
        f.write("%6d  %6d  %s  [%s]\n" % (r["gap"], r["actual_lines"], r["path"], r["unit"]))

print(open(os.path.join(TOOLS, "gapscan_summary.txt"), encoding="utf-8").read())

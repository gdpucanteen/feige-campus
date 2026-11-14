# -*- coding: utf-8 -*-
"""W2-R-recount: recompute true line-level coverage from inventory universe + all ledgers."""
import csv, os, sys, io
from collections import defaultdict

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
INV = os.path.join(ROOT, "_inventory")
PARTS = os.path.join(ROOT, "parts")

def norm(p):
    return p.replace("\\", "/").strip()

# ---------- 1. universe from inventory ----------
# each row: slice|module|path|lines
universe = {}   # path -> dict(slice, module, lines)
inv_files = 0
SKIP_RAW = {"GAPq2.txt"}  # raw unparsed (no newlines); use GAPq2.parsed.txt instead
for fn in sorted(os.listdir(INV)):
    if not fn.endswith(".txt"):
        continue
    if fn in SKIP_RAW:
        continue
    inv_files += 1
    with open(os.path.join(INV, fn), encoding="utf-8") as f:
        for line in f:
            line = line.rstrip("\n").rstrip("\r")
            if not line.strip():
                continue
            parts = line.split("|")
            # skip obviously malformed (giant unparsed line)
            if len(parts) > 6:
                continue
            try:
                if len(parts) == 4:
                    # could be slice|module|path|lines  OR  module|path|lines|read
                    if "/" in parts[2] or "\\" in parts[2]:
                        # slice|module|path|lines
                        slice_, module, path, l1 = parts[0], parts[1], parts[2], parts[3]
                        n = int(l1)
                    else:
                        # module|path|lines|read  (GAPq2.parsed)
                        module, path, l1 = parts[0], parts[1], parts[2]
                        slice_ = fn.replace(".txt", "").replace(".parsed", "")
                        n = int(l1)
                elif len(parts) == 5:
                    slice_, module, path, x1, y1 = parts[0], parts[1], parts[2], parts[3], parts[4]
                    n = max(int(x1), int(y1))
                elif len(parts) == 3:
                    module, path, l1 = parts[0], parts[1], parts[2]
                    slice_ = fn.replace(".txt", "").replace(".parsed", "")
                    n = int(l1)
                else:
                    continue
            except ValueError:
                continue
            p = norm(path)
            if p in universe:
                universe[p]["lines"] = max(universe[p]["lines"], n)
            else:
                universe[p] = {"slice": slice_, "module": module, "lines": n}

# ---------- 2. ledgers ----------
# max read_to_line per file
max_read = defaultdict(int)
ledger_rows = 0
ledger_files_seen = set()

def parse_ledger_file(path):
    """Parse any ledger CSV (01 merged or parts/*-ledger.csv). Returns (path, read_to_line) rows."""
    global ledger_rows
    out = []
    with open(path, encoding="utf-8-sig", newline="") as f:
        reader = csv.reader(f)
        try:
            header = next(reader)
        except StopIteration:
            return out
        h = [c.strip() for c in header]
        for row in reader:
            if not row or all(not c.strip() for c in row):
                continue
            ledger_rows += 1
            # detect schema
            if "file" in h and "read_to_line" in h:
                p = norm(row[h.index("file")])
                try:
                    r = int(str(row[h.index("read_to_line")]).strip())
                except ValueError:
                    continue
            elif "path" in h and "read_to_line" in h:
                p = norm(row[h.index("path")])
                try:
                    r = int(str(row[h.index("read_to_line")]).strip())
                except ValueError:
                    continue
            else:
                continue
            out.append((p, r))
    return out

# Build a suffix index from universe for matching short ledger paths
suffix_index = {}
for p in universe:
    parts_p = p.split("/")
    for i in range(len(parts_p)):
        key = "/".join(parts_p[i:])
        suffix_index.setdefault(key, p)

def resolve_path(raw):
    p = norm(raw)
    if p in universe:
        return p
    if p in suffix_index:
        return suffix_index[p]
    base = p.split("/")[-1]
    cands = [u for u in universe if u.endswith("/" + base) or u == base]
    if len(cands) == 1:
        return cands[0]
    return None

# include the existing 01-覆盖账本.csv as a ledger source (it contains W1 aggregated rows)
ledger_files_seen = set()
for row in parse_ledger_file(os.path.join(ROOT, "01-覆盖账本.csv")):
    raw_p, r = row
    resolved = resolve_path(raw_p)
    if resolved and r > max_read.get(resolved, 0):
        max_read[resolved] = r

for fn in sorted(os.listdir(PARTS)):
    if not fn.endswith("-ledger.csv"):
        continue
    ledger_files_seen.add(fn)
    for raw_p, r in parse_ledger_file(os.path.join(PARTS, fn)):
        resolved = resolve_path(raw_p)
        if resolved and r > max_read.get(resolved, 0):
            max_read[resolved] = r

# ---------- 3. coverage ----------
total_files = len(universe)
total_lines = sum(v["lines"] for v in universe.values())

read_files = 0
read_lines_actual = 0  # sum of min(max_read, expected)
gap_rows = []          # files not fully read
for p, v in universe.items():
    expected = v["lines"]
    r = min(max_read.get(p, 0), expected)
    if r > 0:
        read_files += 1
    read_lines_actual += r
    if r < expected:
        gap = expected - r
        gap_rows.append((p, v["slice"], v["module"], expected, r, gap))

# ---------- 4. exemption classifier ----------
EXEMPT_DIR_FRAGMENTS = [
    "node_modules/", "dist/", "target/", "coverage/", ".mimosa/",
    "/dist/", "/target/", "/coverage/",
]
# generated locale aggregate: i18n aggregate files
def is_exempt(p):
    pl = p.lower()
    for frag in EXEMPT_DIR_FRAGMENTS:
        if frag in pl:
            return "工具产物/构建目录"
    # generated locale aggregate
    if "locales/" in pl and ("index" in pl or "aggregate" in pl or "full" in pl):
        return "生成的 locale 聚合文件"
    if "i18n/" in pl and ("index" in pl or "aggregate" in pl):
        return "生成的 locale 聚合文件"
    return None

# the 34,689-line generated file: find any universe file with lines >= 30000
giant_generated = []
for p, v in universe.items():
    if v["lines"] >= 30000:
        giant_generated.append((p, v["lines"]))

# ---------- 5. split gaps ----------
must_read = []   # source/test/migration gaps that must be read
exempt_gap = []   # tools/generated exempted
for row in gap_rows:
    p, sl, mod, exp, r, gap = row
    reason = is_exempt(p)
    if reason:
        exempt_gap.append((row, reason))
    else:
        must_read.append(row)

# if a giant generated file appears in gaps, mark exempt
must_read2 = []
for row in must_read:
    p, sl, mod, exp, r, gap = row
    if exp >= 30000:
        exempt_gap.append((row, "生成的超大单文件（%d 行）" % exp))
    else:
        must_read2.append(row)
must_read = must_read2

must_read.sort(key=lambda x: -x[5])
exempt_gap.sort(key=lambda x: -x[0][5])

# coverage excluding exempt items
# universe_excl = universe minus exempt paths
def is_exempt_path(p):
    return is_exempt(p) is not None or universe.get(p, {}).get("lines", 0) >= 30000

exempt_universe_files = [p for p in universe if is_exempt_path(p)]
exempt_universe_lines = sum(universe[p]["lines"] for p in exempt_universe_files)

core_universe_files = total_files - len(exempt_universe_files)
core_universe_lines = total_lines - exempt_universe_lines
core_read_files = sum(1 for p in universe if (not is_exempt_path(p)) and max_read.get(p, 0) > 0)
core_read_lines = 0
for p, v in universe.items():
    if is_exempt_path(p):
        continue
    core_read_lines += min(max_read.get(p, 0), v["lines"])

core_pct = (core_read_lines / core_universe_lines * 100) if core_universe_lines else 0
all_pct = (read_lines_actual / total_lines * 100) if total_lines else 0

# ---------- 6. report ----------
out = io.StringIO()
def w(*a):
    print(*a, file=out)

w("# 覆盖率重算（W2-R-recount）")
w()
w("> 实算时间：2026-11-09；口径：以 _inventory 全部清单为应读 universe，以 parts/ 下全部 *-ledger.csv 为已读证据，按文件取 max(read_to_line)。")
w()
w("## 1. 总量")
w()
w("- inventory 切片文件数：%d" % inv_files)
w("- 应读文件数（universe，去重后）：**%d**" % total_files)
w("- 应读总行数：**%d**" % total_lines)
w("- ledger 文件数（parts/*-ledger.csv）：%d" % len(ledger_files_seen))
w("- ledger 数据行数：%d" % ledger_rows)
w("- 已读文件数（max(read_to_line)>0）：**%d**" % read_files)
w("- 已读行数（按 expected 封顶）：**%d**" % read_lines_actual)
w("- 全量口径覆盖率（含豁免项）：**%.2f%%**" % all_pct)
w()
w("## 2. 豁免项（工具产物/生成物，永远不可能也不需要逐行读完）")
w()
w("- 豁免目录片段：node_modules/、dist/、target/、coverage/、.mimosa/")
w("- 豁免 locale 聚合：locales/index*、i18n/index* 等生成聚合文件")
w("- 豁免超大生成单文件（≥30000 行）：")
for p, n in giant_generated:
    w("  - `%s`（%d 行）" % (p, n))
w()
w("- 豁免 universe 文件数：**%d**" % len(exempt_universe_files))
w("- 豁免 universe 行数：**%d**" % exempt_universe_lines)
w()
w("## 3. 核心口径（不含豁免项）")
w()
w("- 核心应读文件数：**%d**" % core_universe_files)
w("- 核心应读总行数：**%d**" % core_universe_lines)
w("- 核心已读文件数：**%d**" % core_read_files)
w("- 核心已读行数：**%d**" % core_read_lines)
w("- **覆盖率（不含豁免项）= %.2f%%**" % core_pct)
w()
w("## 4. 仍未读完的核心文件（必须补读：源码/测试/迁移/契约）")
w()
w("共 **%d** 个文件未读完，缺口合计 **%d** 行。" % (len(must_read), sum(r[5] for r in must_read)))
w()
w("| 文件 | 所属切片 | 模块 | 应读行数 | 已读到 | 缺口行数 |")
w("|------|---------|------|---------:|------:|--------:|")
for p, sl, mod, exp, r, gap in must_read:
    w("| `%s` | %s | %s | %d | %d | %d |" % (p, sl, mod, exp, r, gap))
w()
w("## 5. 豁免清单（工具产物/生成物，不计入缺口）")
w()
w("共 **%d** 个文件（合计 %d 行）被豁免，不视为未读完。" % (len(exempt_gap), sum(r[0][5] for r in exempt_gap)))
w()
w("| 文件 | 所属切片 | 模块 | 应读行数 | 已读到 | 缺口行数 | 豁免原因 |")
w("|------|---------|------|---------:|------:|--------:|---------|")
for row, reason in exempt_gap:
    p, sl, mod, exp, r, gap = row
    w("| `%s` | %s | %s | %d | %d | %d | %s |" % (p, sl, mod, exp, r, gap, reason))
w()
w("## 6. 判定")
w()
if not must_read:
    w("- 核心 universe 已 100%% 逐行读完，无必须补读项。")
else:
    top = must_read[:10]
    w("- 必须补读 %d 个核心文件（合计 %d 行）。前 10 大缺口：" % (len(must_read), sum(r[5] for r in must_read)))
    for p, sl, mod, exp, r, gap in top:
        w("  - `%s`（%s/%s）缺 %d 行" % (p, sl, mod, gap))
w("- 可豁免 %d 个文件（合计 %d 行）：工具产物/构建目录/生成聚合/超大生成文件。" % (len(exempt_gap), sum(r[0][5] for r in exempt_gap)))

# write report
report_path = os.path.join(ROOT, "_tools", "覆盖率重算.md")
with open(report_path, "w", encoding="utf-8") as f:
    f.write(out.getvalue())

# ---------- 7. emit updated 01-覆盖账本.csv ----------
# merge all ledger rows into canonical schema:
# slice,module,file,lines,status,read_to_line,verdict,finding_ids,note,reviewer
# We produce a fresh merged ledger keyed by file with max read_to_line.
merged = {}  # file -> dict
for fn in sorted(os.listdir(PARTS)):
    if not fn.endswith("-ledger.csv"):
        continue
    with open(os.path.join(PARTS, fn), encoding="utf-8-sig", newline="") as f:
        reader = csv.reader(f)
        try:
            header = next(reader)
        except StopIteration:
            continue
        h = [c.strip() for c in header]
        for row in reader:
            if not row or all(not c.strip() for c in row):
                continue
            try:
                if "file" in h and "read_to_line" in h:
                    sl = row[h.index("slice")] if "slice" in h else ""
                    mod = row[h.index("module")] if "module" in h else ""
                    p = norm(row[h.index("file")])
                    lines = row[h.index("lines")] if "lines" in h else ""
                    status = row[h.index("status")] if "status" in h else ""
                    rtl = row[h.index("read_to_line")]
                    verdict = row[h.index("verdict")] if "verdict" in h else ""
                    fids = row[h.index("finding_ids")] if "finding_ids" in h else ""
                    note = row[h.index("note")] if "note" in h else ""
                    rev = row[h.index("reviewer")] if "reviewer" in h else ""
                elif "path" in h and "read_to_line" in h:
                    sl = row[h.index("slice_id")] if "slice_id" in h else ""
                    mod = row[h.index("module")] if "module" in h else ""
                    p = norm(row[h.index("path")])
                    lines = row[h.index("total_lines")] if "total_lines" in h else ""
                    rtl = row[h.index("read_to_line")]
                    method = row[h.index("method")] if "method" in h else ""
                    note = row[h.index("notes")] if "notes" in h else ""
                    status = "完整读" if method else "部分读"
                    verdict = ""
                    fids = ""
                    rev = sl + "@legacy"
                else:
                    continue
            except (ValueError, IndexError):
                continue
            try:
                r = int(str(rtl).strip())
            except ValueError:
                continue
            cur = merged.get(p)
            if cur is None or r > int(cur["read_to_line"] or 0):
                try:
                    ln = int(lines)
                except ValueError:
                    ln = 0
                merged[p] = {
                    "slice": sl, "module": mod, "file": p, "lines": ln,
                    "status": status, "read_to_line": r, "verdict": verdict,
                    "finding_ids": fids, "note": note, "reviewer": rev,
                }

# also include universe files not in any ledger with status 未读
for p, v in universe.items():
    if p not in merged:
        merged[p] = {
            "slice": v["slice"], "module": v["module"], "file": p,
            "lines": v["lines"], "status": "未读", "read_to_line": 0,
            "verdict": "", "finding_ids": "", "note": "inventory 列出但无 ledger 行",
            "reviewer": "",
        }

# Overlay universe-authoritative lines and resolve short-path keys
universe_keys = set(universe.keys())
resolved_merged = {}
for p, d in merged.items():
    target = resolve_path(p) or p
    if target in universe:
        d["file"] = target
        d["lines"] = universe[target]["lines"]
        d["module"] = universe[target]["module"]
    if target in resolved_merged:
        if d["read_to_line"] > resolved_merged[target]["read_to_line"]:
            resolved_merged[target] = d
    else:
        resolved_merged[target] = d
merged = resolved_merged

ledger_out = os.path.join(ROOT, "01-覆盖账本.csv")
with open(ledger_out, "w", encoding="utf-8", newline="") as f:
    wcsv = csv.writer(f)
    wcsv.writerow(["slice","module","file","lines","status","read_to_line","verdict","finding_ids","note","reviewer"])
    for p in sorted(merged.keys()):
        d = merged[p]
        wcsv.writerow([d["slice"], d["module"], d["file"], d["lines"], d["status"],
                       d["read_to_line"], d["verdict"], d["finding_ids"], d["note"], d["reviewer"]])

# ---------- 8. stdout summary ----------
print("=== SUMMARY ===")
print("universe files=%d lines=%d" % (total_files, total_lines))
print("ledger files=%d rows=%d" % (len(ledger_files_seen), ledger_rows))
print("read files=%d lines=%d pct_all=%.2f%%" % (read_files, read_lines_actual, all_pct))
print("exempt files=%d lines=%d" % (len(exempt_universe_files), exempt_universe_lines))
print("core universe files=%d lines=%d" % (core_universe_files, core_universe_lines))
print("core read files=%d lines=%d pct_core=%.2f%%" % (core_read_files, core_read_lines, core_pct))
print("must_read files=%d gap_lines=%d" % (len(must_read), sum(r[5] for r in must_read)))
print("exempt_gap files=%d gap_lines=%d" % (len(exempt_gap), sum(r[0][5] for r in exempt_gap)))
print("report=%s" % report_path)
print("ledger=%s" % ledger_out)

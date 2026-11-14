# -*- coding: utf-8 -*-
"""Append non-dup GAP2-b* + W3-F findings to findings.csv; compute distributions."""
import csv, os, re
from collections import Counter

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
PARTS = os.path.join(ROOT, "parts")

# dups to SKIP (already in findings.csv): (source_file, source_id)
DUPS = {
    ("GAP2-b1-findings.csv", "F5"),                 # trade.ts duplicate endpoint, in W1-17q2 catch-all
    ("GAP2-b3-findings.csv", "GAP2-b3-P2-001"),     # V2AdminRoleController (task-known dup with W3-A-001)
    ("GAP2-b13-findings.csv", "GAP2-P3-001"),       # DeadLetterReplayIT DIAG, in W1-09bq1
    ("GAP2-b20-findings.csv", "GAP2-P3-001"),       # LowcodePriceTag, dup of W1-17q1-F6-002;003
    ("GAP2-b25-findings.csv", "GAP2-b25-P3-001"),   # en-US key truncation, in W1-14p1-F09;F10
}

def norm(p):
    return (p or "").replace("\\", "/").strip()

def parse_rows(path):
    out = []
    with open(path, encoding="utf-8-sig", newline="") as f:
        reader = csv.reader(f)
        try:
            header = next(reader)
        except StopIteration:
            return out
        h = [c.strip() for c in header]
        for raw in reader:
            if not raw or all(not c.strip() for c in raw):
                continue
            out.append((h, raw))
    return out

def map_severity(s):
    s = (s or "").strip()
    m = {"medium": "P2", "minor": "P3", "trivial": "P3", "high": "P2", "middle": "P3"}
    return m.get(s, s)

def map_grade(s):
    s = (s or "").strip()
    if s in ("A", "B", "C"):
        return s
    m = re.match(r"P\d-([ABC])", s)
    if m:
        return m.group(1)
    return "A"  # default tech-fix

def map_slice(fn):
    return fn.replace("-findings.csv", "")

new_rows = []  # canonical 13-col rows
skipped = 0
for fn in sorted(os.listdir(PARTS)):
    if not (fn == "W3-F-findings.csv" or (fn.startswith("GAP2-b") and fn.endswith("-findings.csv"))):
        continue
    rows = parse_rows(os.path.join(PARTS, fn))
    for h, raw in rows:
        d = dict(zip(h, raw))
        rid = d.get("id") or d.get("finding_id") or ""
        if (fn, rid) in DUPS:
            skipped += 1
            continue
        # extract fields by schema
        if fn == "GAP2-b27-findings.csv":
            # row has extra "packages" col: id,slice,packages,i18n,P2,B,file,lr,title,problem,impact,rec,evidence
            vals = list(raw)
            # vals[0]=id, [1]=slice, [2]=packages, [3]=i18n(module), [4]=P2(sev), [5]=B(grade),
            # [6]=file, [7]=lr, [8]=title, [9]=problem, [10]=impact, [11]=rec, [12]=evidence
            row = [
                vals[0], vals[1], vals[3], vals[4], vals[5],
                norm(vals[6]), vals[7], vals[8], vals[9], vals[10], vals[11], vals[12],
                f"[来自 {fn}]",
            ]
        elif "file" in h and "line_range" in h:
            # standard 12-col
            row = [
                rid or f"{map_slice(fn)}-X",
                d.get("slice") or map_slice(fn),
                d.get("module") or "",
                map_severity(d.get("severity", "")),
                map_grade(d.get("disposition", "")),
                norm(d.get("file", "")),
                d.get("line_range", ""),
                d.get("title", ""),
                d.get("problem", ""),
                d.get("impact", ""),
                d.get("recommendation", ""),
                d.get("evidence", ""),
                d.get("note", "") + f"[来自 {fn}]",
            ]
        elif fn == "GAP2-b1-findings.csv":
            # id,severity,file,line,category,description,reviewer
            row = [
                f"{map_slice(fn)}-{rid}",
                map_slice(fn), "横切",
                map_severity(d.get("severity", "")),
                "A",
                norm(d.get("file", "")),
                d.get("line", ""),
                d.get("category", ""),
                d.get("description", ""),
                "整洁度/健壮性",
                "按 category 修复",
                "",
                f"[来自 {fn}; severity 原 {d.get('severity','')}]",
            ]
        elif fn == "GAP2-b5-findings.csv":
            # id,severity,category,file,line,snippet,why
            sev_raw = d.get("severity", "")
            m = re.match(r"(P\d)-([ABC])", sev_raw)
            sev = m.group(1) if m else "P3"
            grade = m.group(2) if m else "A"
            row = [
                f"{map_slice(fn)}-{rid}",
                map_slice(fn), "横切",
                sev, grade,
                norm(d.get("file", "")),
                d.get("line", ""),
                d.get("category", ""),
                d.get("why", ""),
                "", "",
                d.get("snippet", ""),
                f"[来自 {fn}]",
            ]
        elif fn == "GAP2-b11-findings.csv":
            # finding_id,severity,class,module,path,lines,title,evidence,note
            row = [
                d.get("finding_id", ""),
                map_slice(fn), d.get("module", ""),
                map_severity(d.get("severity", "")),
                map_grade(d.get("class", "")),
                norm(d.get("path", "")),
                d.get("lines", ""),
                d.get("title", ""),
                "", "", "",
                d.get("evidence", ""),
                d.get("note", "") + f" [来自 {fn}]",
            ]
        elif fn == "GAP2-b24-findings.csv":
            # file,line,severity,category,description  (5 rows, no id)
            idx = len([r for r in new_rows if r[1].startswith("GAP2-b24")]) + 1
            row = [
                f"GAP2-b24-F{idx}",
                "GAP2-b24", "i18n",
                map_severity(d.get("severity", "")),
                "A",
                norm(d.get("file", "")),
                d.get("line", ""),
                d.get("category", ""),
                d.get("description", ""),
                "日文 mini/admin 未翻译",
                "补日文翻译",
                "",
                f"[来自 {fn}; severity 原 {d.get('severity','')}]",
            ]
        elif fn == "GAP2-b29-findings.csv":
            # id,severity,path,line,key,category,title,evidence,suggestion
            sev = map_severity(d.get("severity", ""))
            row = [
                d.get("id", ""),
                map_slice(fn), "i18n",
                sev, "A",
                norm(d.get("path", "")),
                d.get("line", ""),
                d.get("title", ""),
                d.get("evidence", ""),
                "繁体中文用词/错字不一致",
                d.get("suggestion", ""),
                d.get("key", ""),
                f"[来自 {fn}]",
            ]
        else:
            continue
        # ensure 13 cols
        while len(row) < 13:
            row.append("")
        new_rows.append(row[:13])

print("new rows to append:", len(new_rows))
print("dups skipped:", skipped)

# append to findings.csv
out_path = os.path.join(ROOT, "findings.csv")
with open(out_path, "a", encoding="utf-8", newline="") as f:
    w = csv.writer(f)
    for r in new_rows:
        w.writerow(r)

# distributions from FULL findings.csv after append
with open(out_path, encoding="utf-8-sig", newline="") as f:
    reader = csv.DictReader(f)
    all_rows = list(reader)

sev_c = Counter(r["severity"] for r in all_rows)
disp_c = Counter(r["disposition"] for r in all_rows)
print("total findings:", len(all_rows))
print("severity:", dict(sev_c))
print("disposition:", dict(disp_c))

# also count the new rows' own distributions
nsev = Counter(r[3] for r in new_rows)
ndisp = Counter(r[4] for r in new_rows)
print("NEW severity:", dict(nsev))
print("NEW disposition:", dict(ndisp))

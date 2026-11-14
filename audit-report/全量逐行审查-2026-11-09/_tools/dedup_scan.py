# -*- coding: utf-8 -*-
"""Scan GAP2-b* + W3-F findings against existing findings.csv; list dedup candidates."""
import csv, os, re, sys, io
from collections import defaultdict

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
PARTS = os.path.join(ROOT, "parts")

def norm(p):
    return (p or "").replace("\\", "/").strip()

def line_anchor(s):
    """Extract first integer from a line_range string."""
    if s is None:
        return 0
    m = re.search(r"\d+", str(s))
    return int(m.group()) if m else 0

def norm_title(t):
    return re.sub(r"\s+", "", (t or "")).lower()

# ---------- load existing findings.csv ----------
existing = []  # list of dict
with open(os.path.join(ROOT, "findings.csv"), encoding="utf-8-sig", newline="") as f:
    reader = csv.DictReader(f)
    for row in reader:
        row["_file"] = norm(row.get("file", ""))
        row["_line"] = line_anchor(row.get("line_range", ""))
        row["_title"] = norm_title(row.get("title", ""))
        existing.append(row)

# index existing by file
by_file = defaultdict(list)
for r in existing:
    by_file[r["_file"]].append(r)

print("existing findings rows:", len(existing))

# ---------- parse a source findings file into canonical rows ----------
# canonical: id, severity, disposition, file, line_range, title, problem, impact, recommendation, evidence, note
def parse_source(path):
    rows = []
    with open(path, encoding="utf-8-sig", newline="") as f:
        reader = csv.reader(f)
        try:
            header = next(reader)
        except StopIteration:
            return rows
        h = [c.strip() for c in header]
        for raw in reader:
            if not raw or all(not c.strip() for c in raw):
                continue
            d = dict(zip(h, raw))
            rows.append(d)
    return rows

def canon_row(d, fn):
    """Map various schemas to canonical."""
    # standard 12-col: id,slice,module,severity,disposition,file,line_range,title,problem,impact,recommendation,evidence
    # variants:
    #  GAP2-b1: id,severity,file,line,category,description,reviewer
    #  GAP2-b5: id,severity,category,file,line,snippet,why
    #  GAP2-b11: finding_id,severity,class,module,path,lines,title,evidence,note
    #  GAP2-b24: file,line,severity,category,description
    #  GAP2-b29: id,severity,path,line,key,category,title,evidence,suggestion
    rid = d.get("id") or d.get("finding_id") or ""
    sev = d.get("severity") or ""
    disp = d.get("disposition") or d.get("class") or ""
    f = d.get("file") or d.get("path") or ""
    lr = d.get("line_range") or d.get("line") or d.get("lines") or ""
    title = d.get("title") or ""
    problem = d.get("problem") or d.get("description") or d.get("why") or ""
    impact = d.get("impact") or ""
    rec = d.get("recommendation") or d.get("suggestion") or ""
    ev = d.get("evidence") or d.get("snippet") or ""
    note = d.get("note") or ""
    # severity normalization for GAP2-b1: medium->P2, minor->P3, trivial->P4? but we keep raw
    return {
        "id": rid, "severity": sev, "disposition": disp,
        "file": norm(f), "line_range": lr, "title": title,
        "problem": problem, "impact": impact, "recommendation": rec,
        "evidence": ev, "note": note, "_src": fn,
    }

# ---------- collect new findings (W3-F + GAP2-b*) ----------
new_rows = []
for fn in sorted(os.listdir(PARTS)):
    if not (fn == "W3-F-findings.csv" or (fn.startswith("GAP2-b") and fn.endswith("-findings.csv"))):
        continue
    for d in parse_source(os.path.join(PARTS, fn)):
        new_rows.append(canon_row(d, fn))

print("new candidate rows (W3-F + GAP2-b*):", len(new_rows))

# ---------- match ----------
def line_overlap(a, b):
    """a,b are line_range strings; check numeric ranges overlap or within 5 lines."""
    def nums(s):
        return [int(x) for x in re.findall(r"\d+", str(s))]
    na, nb = nums(a), nums(b)
    if not na or not nb:
        return False
    # treat as [min,max] range
    ra = (min(na), max(na))
    rb = (min(nb), max(nb))
    # overlap or within 10 lines
    if ra[0] <= rb[1] + 10 and rb[0] <= ra[1] + 10:
        return True
    return False

print()
print("=== DEDUP CANDIDATES (same file + near-line) ===")
for nr in new_rows:
    cands = []
    for ex in by_file.get(nr["file"], []):
        if line_overlap(nr["line_range"], ex["line_range"]):
            cands.append(ex)
    # also try suffix match
    if not cands:
        base = nr["file"].split("/")[-1]
        for ex in existing:
            if ex["_file"].endswith("/" + base) and line_overlap(nr["line_range"], ex["line_range"]):
                cands.append(ex)
    if cands:
        print()
        print("NEW:", nr["_src"], "|", nr["id"], "|", nr["severity"], "|", nr["file"], ":", nr["line_range"])
        print("  title:", nr["title"][:80])
        for c in cands:
            print("  EXIST:", c["id"], "|", c["severity"], "|", c["file"], ":", c["line_range"])
            print("    title:", c["title"][:80])

print()
print("=== SUMMARY ===")
# severity distribution of new rows
from collections import Counter
sev_c = Counter()
disp_c = Counter()
for nr in new_rows:
    sev_c[nr["severity"]] += 1
    disp_c[nr["disposition"]] += 1
print("new severity:", dict(sev_c))
print("new disposition:", dict(disp_c))

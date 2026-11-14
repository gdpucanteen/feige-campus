# -*- coding: utf-8 -*-
"""List all new candidate rows compactly for dedup decision."""
import csv, os, re
ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
PARTS = os.path.join(ROOT, "parts")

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
            rows.append(dict(zip(h, raw)))
    return rows

for fn in sorted(os.listdir(PARTS)):
    if not (fn == "W3-F-findings.csv" or (fn.startswith("GAP2-b") and fn.endswith("-findings.csv"))):
        continue
    rows = parse_source(os.path.join(PARTS, fn))
    if not rows:
        print(f"--- {fn}: (empty)")
        continue
    print(f"--- {fn} ({len(rows)} rows) ---")
    for d in rows:
        rid = d.get("id") or d.get("finding_id") or "?"
        sev = d.get("severity") or ""
        f = d.get("file") or d.get("path") or ""
        lr = d.get("line_range") or d.get("line") or d.get("lines") or ""
        title = d.get("title") or d.get("category") or d.get("why") or d.get("description") or ""
        print(f"  {rid:30s} | {sev:8s} | {str(lr)[:22]:22s} | {f.split('/')[-1][:40]:40s} | {title[:60]}")

#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Baseline drift marker: append fixed note to findings whose file matches drift list."""
import csv, os, re
from collections import Counter

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
CUR = os.path.join(ROOT, "findings.csv")

DRIFT_NOTE = "该文件在审查期内被并发修改，结论可能已过期，需对当前版本复验。"

# Drift path patterns (substring match on file column)
PATTERNS = [
    "apps/admin/src/v2/views/announcements/",
    "apps/admin/src/v2/api/admin.ts",
    "apps/admin/src/v2/views/shared/capability.ts",
    "V2AdminOperationController.java",
    "V2AdminOperationControllerTest",
    "packages/i18n/src/locales/",
    "apps/admin/src/v2/views/content-review/",
    "V2AdminModerationControllerTest",
    "V2AdminReadControllerTest",
    "apps/admin/src/v2/views/feedback/",
    "OperationApplicationService.java",
    "OperationAuditTrailTest",
]

with open(CUR, "r", encoding="utf-8", newline="") as f:
    rows = list(csv.reader(f))
header = rows[0]
data = rows[1:]

marked = []
for r in data:
    fpath = r[5]
    hit = None
    for p in PATTERNS:
        if p in fpath:
            hit = p
            break
    if hit:
        # Don't double-mark
        if DRIFT_NOTE not in r[12]:
            r[12] = (r[12] + "；" if r[12] else "") + DRIFT_NOTE
            marked.append((r[0], fpath, hit))

# Write back
with open(CUR, "w", encoding="utf-8", newline="") as f:
    w = csv.writer(f, quoting=csv.QUOTE_MINIMAL, lineterminator="\r\n")
    w.writerows([header] + data)

print(f"Marked {len(marked)} findings:")
for fid, fp, hit in marked:
    print(f"  {fid} | {fp}")

# Verify previous fixes
print("\n--- Verify previous fixes ---")
by_id = {}
for r in data:
    by_id.setdefault(r[0], []).append(r)

p1 = [r for r in data if r[3] == "P1"]
print(f"P1 count: {len(p1)} (expect 8)")

w2g = by_id.get("W2-G-P1-001", [])
if w2g:
    print(f"W2-G-P1-002 line_range: {w2g[0][6]} (expect 229)")

w3f = by_id.get("W3-F-P1-001", [])
w3f_old = by_id.get("W3-F-P0-001", [])
print(f"W3-F-P1-001 exists: {len(w3f)==1}, W3-F-P0-001 remaining: {len(w3f_old)}")

w113 = by_id.get("W1-13-money", [])
if w113:
    print(f"W1-13-money line_range: {w113[0][6]} (expect 18309-18311)")

# Final stats
sev = Counter(r[3] for r in data)
disp = Counter(r[4] for r in data)
print(f"\nFinal: {len(data)} rows")
print(f"Severity: {dict(sev)}")
print(f"Disposition: {dict(disp)}")

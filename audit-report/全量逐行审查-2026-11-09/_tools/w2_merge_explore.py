#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""W2-V2-merge: explore current findings vs parts files."""
import csv, os, sys, io
from collections import Counter, defaultdict

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
CUR = os.path.join(ROOT, "findings.csv")
PARTS = os.path.join(ROOT, "parts")

# Files to consider merging
CANDIDATES = [
    # GAP2 b1..b31
    *[f"GAP2-b{i}-findings.csv" for i in range(1, 32)],
    # GAP3
    "GAP3-i18n-admin-findings.csv",
    "GAP3-page-editor-findings.csv",
    "GAP3-backend-a-findings.csv",
    "GAP3-backend-b-findings.csv",
    # GAP4
    "GAP4-business-findings.csv",
    # GAP5
    "GAP5-b1-findings.csv",
    "GAP5-b2-findings.csv",
    "GAP5-b4-findings.csv",
    "GAP5-b5-findings.csv",
    "GAP5-b6b7-findings.csv",
    "GAP5-b8b9-findings.csv",
    # W2
    "W2-H2-findings.csv",
    "W2-SEC-privkey-findings.csv",
    "W2-Z-qa-close-findings.csv",
]

def read_csv(path):
    with open(path, "r", encoding="utf-8-sig", newline="") as f:
        reader = csv.reader(f)
        rows = list(reader)
    if not rows:
        return [], []
    return rows[0], rows[1:]

# Read current
cur_header, cur_rows = read_csv(CUR)
print(f"CURRENT: header cols={len(cur_header)}, data rows={len(cur_rows)}")
print(f"HEADER: {cur_header}")
cur_ids = [r[0] for r in cur_rows]
print(f"CURRENT id sample: first 3 = {cur_ids[:3]}, last 3 = {cur_ids[-3:]}")

# Severity/disposition distribution
sev = Counter(r[3] for r in cur_rows)
disp = Counter(r[4] for r in cur_rows)
print(f"CURRENT severity: {dict(sev)}")
print(f"CURRENT disposition: {dict(disp)}")

# Check each candidate
print("\n=== CANDIDATE FILES ===")
total_new_rows = 0
missing_files = []
for fn in CANDIDATES:
    p = os.path.join(PARTS, fn)
    if not os.path.exists(p):
        missing_files.append(fn)
        print(f"  MISSING: {fn}")
        continue
    h, rows = read_csv(p)
    if len(h) != 13:
        print(f"  !! {fn}: header cols={len(h)} (expected 13)")
    # How many IDs already in current?
    ids = [r[0] for r in rows]
    already = sum(1 for i in ids if i in set(cur_ids))
    new = len(ids) - already
    total_new_rows += new
    print(f"  {fn}: rows={len(rows)}, already_in_cur={already}, new={new}")

print(f"\nMISSING files: {missing_files}")
print(f"TOTAL new rows across candidates: {total_new_rows}")

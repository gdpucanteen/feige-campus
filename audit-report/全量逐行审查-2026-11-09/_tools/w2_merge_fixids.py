#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Identify rows added by my merge script and fix ID collisions."""
import csv, os
from collections import Counter

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
CUR = os.path.join(ROOT, "findings.csv")

with open(CUR, "r", encoding="utf-8-sig", newline="") as f:
    rows = list(csv.reader(f))
header = rows[0]
data = rows[1:]
print(f"Total data rows: {len(data)}")

# Slice values that my merge script used
NEW_SLICES = {"GAP2-b1","GAP2-b5","GAP2-b24","GAP2-b25",
              "GAP3-backend-a","GAP3-backend-b","GAP3-i18n-admin","GAP3-page-editor",
              "GAP4","GAP5-b1","GAP5-b2","GAP5-b4","GAP5-b5","W2-H2"}

# Find rows with these slices
new_rows = [r for r in data if r[1] in NEW_SLICES]
old_rows = [r for r in data if r[1] not in NEW_SLICES]
print(f"Rows with new slices: {len(new_rows)}")
print(f"Rows without: {len(old_rows)}")

# Check ID collisions among new rows
id_counts = Counter(r[0] for r in new_rows)
dups = {k:v for k,v in id_counts.items() if v > 1}
print(f"\nDuplicate IDs among new rows: {len(dups)}")
for k,v in sorted(dups.items()):
    print(f"  {k}: {v} times")
    for r in new_rows:
        if r[0]==k:
            print(f"    slice={r[1]} file={r[5]} line={r[6]} title={r[7][:40]}")

# Also check: are any new IDs already in old_rows?
old_ids = set(r[0] for r in old_rows)
conflicts = [r for r in new_rows if r[0] in old_ids]
print(f"\nNew IDs that conflict with old rows: {len(conflicts)}")
for r in conflicts:
    print(f"  {r[0]} (new slice={r[1]})")

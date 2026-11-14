#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Validate findings.csv: 13 cols, no BOM, valid severity/disposition, row count."""
import csv, os

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
CUR = os.path.join(ROOT, "findings.csv")

# Check BOM
with open(CUR, "rb") as f:
    head = f.read(3)
print(f"First 3 bytes: {head.hex()} (BOM=efbbbf)")
assert head != b"\xef\xbb\xbf", "File has BOM!"
print("No BOM: OK")

# Read
with open(CUR, "r", encoding="utf-8", newline="") as f:
    rows = list(csv.reader(f))

print(f"Total lines: {len(rows)} (1 header + {len(rows)-1} data)")
print(f"Header cols: {len(rows[0])}")

# Check all rows 13 cols
bad = [i for i,r in enumerate(rows) if len(r)!=13]
print(f"Rows with !=13 cols: {len(bad)}")
for i in bad[:5]: print(f"  row {i}: {len(rows[i])} cols")

# Check severities
from collections import Counter
sev = Counter(r[3] for r in rows[1:])
disp = Counter(r[4] for r in rows[1:])
print(f"Severity: {dict(sev)}")
print(f"Disposition: {dict(disp)}")

bad_sev = [r for r in rows[1:] if r[3] not in ("P0","P1","P2","P3")]
bad_disp = [r for r in rows[1:] if r[4] not in ("A","B","C")]
print(f"Bad severity: {len(bad_sev)}")
for r in bad_sev[:3]: print(f"  {r[0]}: {r[3]}")
print(f"Bad disposition: {len(bad_disp)}")
for r in bad_disp[:3]: print(f"  {r[0]}: {r[4]}")

# Check GAP5-P1-001 downgrade
for r in rows[1:]:
    if "privkey.pem" in r[5]:
        print(f"\nprivkey row: id={r[0]} sev={r[3]} disp={r[4]}")
        print(f"  note: {r[12][:120]}...")

# P1 list
p1 = [r for r in rows[1:] if r[3]=="P1"]
print(f"\nP1 count: {len(p1)}")

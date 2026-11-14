#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Inspect headers of new-row files."""
import csv, os

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
PARTS = os.path.join(ROOT, "parts")

FILES = [
    "GAP2-b1-findings.csv",
    "GAP2-b5-findings.csv",
    "GAP2-b24-findings.csv",
    "GAP2-b25-findings.csv",
    "GAP3-i18n-admin-findings.csv",
    "GAP3-page-editor-findings.csv",
    "GAP3-backend-a-findings.csv",
    "GAP3-backend-b-findings.csv",
    "GAP4-business-findings.csv",
    "GAP5-b1-findings.csv",
    "GAP5-b2-findings.csv",
    "GAP5-b4-findings.csv",
    "GAP5-b5-findings.csv",
    "W2-H2-findings.csv",
    "W2-SEC-privkey-findings.csv",
    "W2-Z-qa-close-findings.csv",
]

for fn in FILES:
    p = os.path.join(PARTS, fn)
    if not os.path.exists(p):
        print(f"--- {fn}: MISSING")
        continue
    with open(p, "r", encoding="utf-8-sig", newline="") as f:
        reader = csv.reader(f)
        rows = list(reader)
    print(f"--- {fn}: {len(rows)-1} data rows, {len(rows[0])} cols")
    print(f"  HEADER: {rows[0]}")
    if len(rows) > 1:
        print(f"  ROW0 id={rows[1][0]!r} file={rows[1][5] if len(rows[1])>5 else '?'} line={rows[1][6] if len(rows[1])>6 else '?'}")
        print(f"  ROW0 severity={rows[1][3] if len(rows[1])>3 else '?'} disp={rows[1][4] if len(rows[1])>4 else '?'}")
    print()

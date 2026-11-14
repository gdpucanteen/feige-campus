#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Dump W2-SEC-privkey, GAP5-b2, and GAP2-b25 new row."""
import csv, os

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
PARTS = os.path.join(ROOT, "parts")
CUR = os.path.join(ROOT, "findings.csv")

# Load current IDs
with open(CUR, "r", encoding="utf-8-sig", newline="") as f:
    cur_rows = list(csv.reader(f))
cur_ids = set(r[0] for r in cur_rows[1:])

for fn in ["W2-SEC-privkey-findings.csv", "GAP5-b2-findings.csv", "GAP2-b25-findings.csv"]:
    p = os.path.join(PARTS, fn)
    print(f"\n========== {fn} ==========")
    with open(p, "r", encoding="utf-8-sig", newline="") as f:
        rows = list(csv.reader(f))
    print(f"HEADER: {rows[0]}")
    for i, r in enumerate(rows[1:], 1):
        marker = "ALREADY" if r[0] in cur_ids else "NEW"
        print(f"\n  ROW {i} [{marker}] id={r[0]}")
        for j, v in enumerate(r):
            h = rows[0][j] if j < len(rows[0]) else f"?{j}"
            vshow = v if len(v) < 300 else v[:300] + "..."
            print(f"    [{j:2d}] {h} = {vshow!r}")

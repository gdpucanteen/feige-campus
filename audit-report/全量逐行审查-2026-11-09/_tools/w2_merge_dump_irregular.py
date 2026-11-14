#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Dump all new rows from irregular files."""
import csv, os, json

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
PARTS = os.path.join(ROOT, "parts")

FILES = [
    "GAP2-b1-findings.csv",
    "GAP2-b5-findings.csv",
    "GAP2-b24-findings.csv",
]

for fn in FILES:
    p = os.path.join(PARTS, fn)
    print(f"\n========== {fn} ==========")
    with open(p, "r", encoding="utf-8-sig", newline="") as f:
        reader = csv.reader(f)
        rows = list(reader)
    print(f"HEADER: {rows[0]}")
    for i, r in enumerate(rows[1:], 1):
        print(f"\n  ROW {i}:")
        for j, v in enumerate(r):
            vshow = v if len(v) < 200 else v[:200] + "..."
            print(f"    [{j}] {rows[0][j] if j<len(rows[0]) else '?'} = {vshow!r}")

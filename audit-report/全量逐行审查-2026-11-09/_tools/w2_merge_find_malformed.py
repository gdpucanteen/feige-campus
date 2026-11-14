#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Find malformed rows (col count != header col count) across candidate files."""
import csv, os

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
PARTS = os.path.join(ROOT, "parts")

FILES = [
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
]

for fn in FILES:
    p = os.path.join(PARTS, fn)
    with open(p, "r", encoding="utf-8-sig", newline="") as f:
        rows = list(csv.reader(f))
    hlen = len(rows[0])
    bad = [(i, len(r)) for i, r in enumerate(rows[1:], 1) if len(r) != hlen]
    if bad:
        print(f"\n{fn}: header={hlen} cols, {len(bad)} malformed rows")
        for i, c in bad:
            r = rows[i]
            print(f"  row {i}: {c} cols, id={r[0]!r}")
            for j, v in enumerate(r):
                vshow = v[:80] + "..." if len(v) > 80 else v
                hname = rows[0][j] if j < hlen else f"?EXTRA_{j}"
                print(f"    [{j:2d}] {hname} = {vshow!r}")

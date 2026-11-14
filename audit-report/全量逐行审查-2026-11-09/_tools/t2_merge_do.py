# -*- coding: utf-8 -*-
"""T2 merge: append 11 T2-delta rows to findings.csv and add status column."""
import csv, os, sys

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
ROOT_CSV = os.path.join(ROOT, "findings.csv")
PARTS = os.path.join(ROOT, "parts")

# The 16 P1 ids reviewed this round — all confirmed still exist at T2
REVIEWED_OPEN = {
    "W2-G-P1-001","W2-G-P1-002","W2-E-P1-001","W2-E-P1-002","W2-E-P1-003",
    "W1-12-P1-001","W1-13-money","W3-F-P1-001","W2-I-P1-001","W2-I-P1-002",
    "W2-P-P1-001","W2-S-P1-001","W2-S-P1-002","W2-S-P1-003",
    "W2-T-P1-001","W2-T-P1-002",
}

T2_FILES = [
    os.path.join(PARTS, "T2-A-findings.csv"),
    os.path.join(PARTS, "T2-BC-findings.csv"),
    os.path.join(PARTS, "T2-DE-findings.csv"),
]

# Read root
with open(ROOT_CSV, encoding="utf-8", newline="") as fh:
    reader = csv.DictReader(fh)
    fieldnames = reader.fieldnames
    rows = list(reader)

print(f"root existing rows: {len(rows)}")
print(f"existing fieldnames ({len(fieldnames)}): {fieldnames}")

# Add status column at end
assert "status" not in fieldnames
new_fieldnames = fieldnames + ["status"]

# Tag existing rows
for r in rows:
    fid = (r.get("id") or "").strip()
    if fid in REVIEWED_OPEN:
        r["status"] = "OPEN@T2"
    else:
        r["status"] = "OPEN@T"

# Read T2 rows
t2_rows = []
for f in T2_FILES:
    with open(f, encoding="utf-8-sig", newline="") as fh:
        reader = csv.DictReader(fh)
        # verify schema matches
        rn = reader.fieldnames
        for r in reader:
            # ensure all root fields present
            for k in new_fieldnames:
                r.setdefault(k, "")
            r["status"] = "OPEN@T2"
            t2_rows.append(r)
    print(f"  loaded {os.path.basename(f)}: schema={rn}")

print(f"T2 rows to append: {len(t2_rows)}")

# Dedup check: file + line_range + normalized title against root existing
def norm_title(t):
    return "".join((t or "").lower().split())

existing_keys = set()
for r in rows:
    key = (r.get("file","").strip(), r.get("line_range","").strip(), norm_title(r.get("title","")))
    existing_keys.add(key)

dup_count = 0
for r in t2_rows:
    key = (r.get("file","").strip(), r.get("line_range","").strip(), norm_title(r.get("title","")))
    if key in existing_keys:
        dup_count += 1
        print(f"  DUP (exact file+line+title): {r['id']}")
print(f"exact dup count: {dup_count}")

# Write back
all_rows = rows + t2_rows
with open(ROOT_CSV, "w", encoding="utf-8", newline="") as fh:
    w = csv.DictWriter(fh, fieldnames=new_fieldnames, lineterminator="\r\n")
    w.writeheader()
    for r in all_rows:
        w.writerow({k: r.get(k, "") for k in new_fieldnames})

print(f"written total rows: {len(all_rows)} (was {len(rows)} + {len(t2_rows)})")
print(f"new fieldnames ({len(new_fieldnames)}): {new_fieldnames}")

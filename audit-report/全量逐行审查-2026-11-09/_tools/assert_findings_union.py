"""
assert_findings_union.py — verify every parts finding id is present in root CSV
(id or alias) or in the exemption set (W3-B re-verification / privkey merged).
Output: parts N / root M / exempt K / diff 0
"""
import csv, os, glob, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PARTS = os.path.join(ROOT, "parts")
ROOT_CSV = os.path.join(ROOT, "findings.csv")

# Load root: collect all id tokens from id and alias columns
root_ids = set()
with open(ROOT_CSV, encoding='utf-8', newline='') as fh:
    for r in csv.DictReader(fh):
        for field in ('id', 'alias'):
            for tok in (r.get(field) or '').split(';'):
                tok = tok.strip()
                if tok:
                    root_ids.add(tok)

# Exempt ids: W3-B-* (go to 7-旧结论复验表.csv), W2-T-P0-001 (alias to W3-F-P1-001),
# privkey trio (merged into W2-SEC-privkey-001)
exempt = set()
for f in glob.glob(os.path.join(PARTS, "*findings*.csv")):
    with open(f, encoding='utf-8-sig', newline='') as fh:
        for r in csv.DictReader(fh):
            fid = (r.get('id') or r.get('finding_id') or '').strip()
            if not fid: continue
            if fid.startswith('W3-B-'):
                exempt.add(fid)
            if fid == 'W2-T-P0-001':
                exempt.add(fid)
            if fid in ('GAP5-P1-001', 'GAP5-b6b7-P1-001', 'W2-SEC-privkey-001'):
                exempt.add(fid)

# Walk all parts, collect every id
parts_ids = set()
parts_count = 0
for f in glob.glob(os.path.join(PARTS, "*findings*.csv")):
    with open(f, encoding='utf-8-sig', newline='') as fh:
        for r in csv.DictReader(fh):
            parts_count += 1
            fid = (r.get('id') or r.get('finding_id') or '').strip()
            if fid:
                parts_ids.add(fid)

# Diff: parts ids not in root and not exempt
missing = parts_ids - root_ids - exempt

print(f"parts rows: {parts_count}")
print(f"root rows: {sum(1 for _ in open(ROOT_CSV, encoding='utf-8')) - 1}")
print(f"parts unique ids: {len(parts_ids)}")
print(f"root id tokens: {len(root_ids)}")
print(f"exempt ids: {len(exempt)}")
print(f"diff (missing): {len(missing)}")
if missing:
    print("\nMISSING IDS:")
    for m in sorted(missing):
        print(f"  {m}")
    sys.exit(1)
else:
    print("\n✓ diff = 0 — all parts ids covered")

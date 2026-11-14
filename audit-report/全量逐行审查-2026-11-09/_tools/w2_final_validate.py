import csv
from collections import Counter
p = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09\findings.csv"
with open(p, "rb") as f:
    head = f.read(3)
print(f"BOM bytes: {head.hex()}, no BOM: {head != b'\xef\xbb\xbf'}")
rows = list(csv.reader(open(p, "r", encoding="utf-8")))
data = rows[1:]
print(f"Rows: {len(data)}, cols: {len(rows[0])}")
bad = [i for i, r in enumerate(rows) if len(r) != 13]
print(f"Bad cols: {len(bad)}")
sev = Counter(r[3] for r in data)
disp = Counter(r[4] for r in data)
print(f"Severity: {dict(sev)}")
print(f"Disposition: {dict(disp)}")
bad_sev = [r for r in data if r[3] not in ("P0","P1","P2","P3")]
bad_disp = [r for r in data if r[4] not in ("A","B","C")]
print(f"Bad sev: {len(bad_sev)}, Bad disp: {len(bad_disp)}")
old = [r for r in data if r[0] == "W3-F-P0-001"]
new = [r for r in data if r[0] == "W3-F-P1-001"]
print(f"W3-F-P0-001 remaining: {len(old)}, W3-F-P1-001: {len(new)}")

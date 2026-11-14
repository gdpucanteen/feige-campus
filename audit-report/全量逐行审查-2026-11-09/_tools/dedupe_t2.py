# -*- coding: utf-8 -*-
"""T2 去重：T2-DE-001 与 W1-13-money 同点（openapi AdminTimelineItem fee/price decimal）。
保留 W1-13-money（P1 为权威），更新其行号到 18357-18359，alias 记 T2-DE-001，删除重复行。"""
import csv
from collections import Counter

P = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09\findings.csv"
rows = list(csv.DictReader(open(P, encoding="utf-8")))
fields = list(rows[0].keys())

keep = [r for r in rows if r["id"] != "T2-DE-001"]
assert len(keep) == len(rows) - 1, "T2-DE-001 未找到或重复"

for r in keep:
    if r["id"] == "W1-13-money":
        r["line_range"] = "18357-18359（T1 记 18309-18311，T2 漂移 +48）"
        if "T2-DE-001" not in r["alias"]:
            r["alias"] = (r["alias"] + ";T2-DE-001").lstrip(";")
        r["status"] = "OPEN@T2"
        r["note"] = (r["note"] + "｜T2 复核：仍为 type:number,format:decimal；同块 walletAvailableMinor 已是 integer int64，属漏改。"
                     "T2-DE-001 为本条在 T2 增量里的重复登记，已并入 alias，不单独计数。")
        break

with open(P, "w", encoding="utf-8", newline="") as f:
    w = csv.DictWriter(f, fieldnames=fields)
    w.writeheader()
    w.writerows(keep)

print("rows", len(keep), "cols", len(fields))
print(Counter(r["severity"] for r in keep))
print(Counter(r["disposition"] for r in keep))
print(Counter(r["status"] for r in keep))

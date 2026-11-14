# -*- coding: utf-8 -*-
"""从 findings.csv 生成 findings.md 导读（唯一数据源 = findings.csv）。"""
import csv, os
from collections import Counter, defaultdict

BASE = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
CSV = os.path.join(BASE, "findings.csv")
OUT = os.path.join(BASE, "findings.md")

rows = list(csv.DictReader(open(CSV, encoding="utf-8")))
sev = Counter(r["severity"] for r in rows)
dis = Counter(r["disposition"] for r in rows)
merged = sum(1 for r in rows if r.get("merged") in ("1", "true", "True"))
p1 = [r for r in rows if r["severity"] == "P1"]
mod = defaultdict(Counter)
for r in rows:
    mod[r["module"] or "未分类"][r["severity"]] += 1

L = []
L.append("# feige-campus 全量逐行审查 — findings 导读\n")
L.append("> **唯一数据源是 `findings.csv`（%d 行 / 16 列），本文件只是导读，不承载结论。**\n" % len(rows))
L.append("> 基线冻结时点 T = 2026-11-09T06:30:52+08:00。审查期间仓库被并行开发工具改写，"
         "T 之后改动未纳入（见 `_tools/基线冻结清单.csv`、`_tools/审计后改动清单.csv`）。\n")
L.append("\n## 分布\n")
L.append("| severity | 条数 |\n|---|---|\n")
for s in ["P0", "P1", "P2", "P3", "P4"]:
    L.append("| %s | %d |\n" % (s, sev.get(s, 0)))
L.append("\n| disposition | 条数 |\n|---|---|\n")
for d in ["A", "B", "C"]:
    L.append("| %s | %d |\n" % (d, dis.get(d, 0)))
L.append("\n- 本次并集重建补回（`merged=1`）：**%d 条**\n" % merged)
L.append("- P4 = 信息项，不计入修复排期\n")
L.append("- 旧结论复验（42 条）单列在 `7-旧结论复验表.csv`，不进本表\n")
L.append("\n## P1 全清单（%d 条）\n\n" % len(p1))
L.append("| id | 处置 | 模块 | file:line | 一句话 |\n|---|---|---|---|---|\n")
for r in p1:
    f = (r["file"] or "").replace("\\", "/").split("/")[-1]
    L.append("| `%s` | %s | %s | `%s:%s` | %s |\n" % (
        r["id"], r["disposition"], r["module"], f, r["line_range"],
        (r["title"] or "").replace("|", "/")))
L.append("\n## 各模块严重度\n\n| 模块 | P0 | P1 | P2 | P3 | P4 |\n|---|---|---|---|---|---|\n")
for m in sorted(mod):
    c = mod[m]
    L.append("| %s | %d | %d | %d | %d | %d |\n" % (
        m, c.get("P0", 0), c.get("P1", 0), c.get("P2", 0), c.get("P3", 0), c.get("P4", 0)))
L.append("\n## 怎么用\n")
L.append("1. 派活/排期只看 `findings.csv`，或直接开 `index.html`（可按严重度/处置/模块/来源切片/并入状态过滤）。\n")
L.append("2. 要核「上次说修了到底修没修」看 `7-旧结论复验表.csv`。\n")
L.append("3. 要核「这条现在还在不在」先比对 `_tools/基线冻结清单.csv` 的 sha256，文件已变则需复验。\n")

open(OUT, "w", encoding="utf-8", newline="\n").write("".join(L))
print("written", OUT, len(L), "blocks", len(rows), "rows", len(p1), "p1")

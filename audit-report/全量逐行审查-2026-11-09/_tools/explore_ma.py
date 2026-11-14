# -*- coding: utf-8 -*-
"""探查 MainAgent 缺口表的类型分布与账本状态。"""
import csv, collections, os
ROOT = r"C:\Users\Admin\Desktop\feige-campus"
P = os.path.join(ROOT,"audit-report","全量逐行审查-2026-11-09","_tools","MainAgent独立复核-覆盖缺口.csv")
with open(P, encoding="utf-8-sig", newline="") as f:
    rd=csv.DictReader(f); rows=list(rd); cols=rd.fieldnames
print("cols:", cols)
print("rows:", len(rows))
print("类型分布:", collections.Counter(r["类型"] for r in rows))
print("账本状态分布:", collections.Counter(r["账本状态"] for r in rows))
# sum gap
tot=sum(int(r["缺口"]) for r in rows)
print("缺口总行数:", tot)
# by 类型
by=collections.defaultdict(lambda:[0,0])
for r in rows:
    by[r["类型"]][0]+=1; by[r["类型"]][1]+=int(r["缺口"])
for k,v in by.items(): print("  ",k,v)
# sample 未登记
print("\n--- 前5条未登记 ---")
for r in rows:
    if "未登记" in r["类型"] or "未登记" in r["账本状态"]:
        print("  ", r)

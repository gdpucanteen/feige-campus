#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Apply 4 fixes to findings.csv."""
import csv, os

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
CUR = os.path.join(ROOT, "findings.csv")

with open(CUR, "r", encoding="utf-8", newline="") as f:
    rows = list(csv.reader(f))
header = rows[0]
data = rows[1:]

# Build index by id
by_id = {}
for i, r in enumerate(data):
    by_id.setdefault(r[0], []).append(i)

changes = []

# --- Fix ①: downgrade GAP2-b26-P1-001 -> P2 ---
for i in by_id.get("GAP2-b26-P1-001", []):
    r = data[i]
    old_sev = r[3]
    r[3] = "P2"
    note_add = "文案键渲染问题，不影响链路可用性，按 P1 定义降级"
    r[12] = (r[12] + "；" if r[12] else "") + note_add
    changes.append(f"GAP2-b26-P1-001: {old_sev}->P2 (note: {note_add})")

# --- Fix ①: downgrade W1-09-GAP-1 -> P2, disposition C ---
for i in by_id.get("W1-09-GAP-1", []):
    r = data[i]
    old_sev, old_disp = r[3], r[4]
    r[3] = "P2"; r[4] = "C"
    note_add = "测试覆盖缺口非功能错误，按 C 类（未验证）处置，不得记为缺陷"
    r[12] = (r[12] + "；" if r[12] else "") + note_add
    changes.append(f"W1-09-GAP-1: {old_sev}/{old_disp}->P2/C (note: {note_add})")

# --- Fix ②: W2-G-P1-002 line 225 -> 229 ---
for i in by_id.get("W2-G-P1-002", []):
    r = data[i]
    old_lr = r[6]
    r[6] = "229"
    note_add = "已修正为 229（原 225 指向 SECONDHAND_LISTING_TRADE_MODE，ORDER_BIZ_TYPE 实际在 229 行）"
    r[12] = (r[12] + "；" if r[12] else "") + note_add
    changes.append(f"W2-G-P1-002: line_range {old_lr}->229")

# --- Fix ②: W1-13-money line 18291-18293 -> 18309-18311 ---
for i in by_id.get("W1-13-money", []):
    r = data[i]
    old_lr = r[6]
    r[6] = "18309-18311"
    note_add = "已修正为 18309-18311（原 18291-18293 指向 nextCursor/hasMore 分页字段；fee/price decimal 字段实际在 18309/18311）"
    r[12] = (r[12] + "；" if r[12] else "") + note_add
    changes.append(f"W1-13-money: line_range {old_lr}->18309-18311")

# --- Fix ②: append "已回读核对，行号准确" to remaining P1s ---
P1_VERIFY = {
    "W2-G-P1-001": "已回读 RefundApplicationService.java:116-120，refundableByOwner 方法体确认，行号准确",
    "W2-E-P1-001": "已回读 errand-order/index.vue:759，squareMode computed 定义确认，行号准确",
    "W2-E-P1-002": "已回读 errand-publish/index.vue:118-121，fee input 与 suggestedFeeText/suggestedEtaText 确认，行号准确",
    "W2-E-P1-003": "已回读 errand-order/index.vue:150-154（取消按钮）与 1610-1614（handleCancel），行号准确",
    "W1-12-P1-001": "已回读 V115 SQL:28，DROP TABLE IF EXISTS user_credit 确认，行号准确",
    "W3-F-P0-001": "已回读 JooqForumSettingRepository.java:34（SINGLETON_ID=1L）/72（UPDATE where ID=1）/85（INSERT ID=1），无 tenant 谓词，行号准确",
}
for fid, note_add in P1_VERIFY.items():
    for i in by_id.get(fid, []):
        r = data[i]
        r[12] = (r[12] + "；" if r[12] else "") + note_add
        changes.append(f"{fid}: +已回读核对")

# --- Fix ③: rename W3-F-P0-001 -> W3-F-P1-001 ---
for i in by_id.get("W3-F-P0-001", []):
    r = data[i]
    old_id = r[0]
    r[0] = "W3-F-P1-001"
    note_add = "ID 与严重度解耦：旧 ID W3-F-P0-001，实际 severity=P1；保留三档口径（1 校=P3 / 3 校=P1 / 10 校+=P0）"
    r[12] = (r[12] + "；" if r[12] else "") + note_add
    changes.append(f"{old_id} -> W3-F-P1-001")

# --- Write back ---
all_rows = [header] + data
with open(CUR, "w", encoding="utf-8", newline="") as f:
    w = csv.writer(f, quoting=csv.QUOTE_MINIMAL, lineterminator="\r\n")
    w.writerows(all_rows)

print("Changes applied:")
for c in changes:
    print(f"  {c}")

# --- Stats ---
from collections import Counter
sev = Counter(r[3] for r in data)
disp = Counter(r[4] for r in data)
print(f"\nFinal: {len(data)} rows")
print(f"Severity: {dict(sev)}")
print(f"Disposition: {dict(disp)}")

p1 = [r for r in data if r[3]=="P1"]
print(f"\nP1 count: {len(p1)}")
for r in p1:
    print(f"  {r[0]} | {r[7][:40]} | {r[5]}:{r[6]}")

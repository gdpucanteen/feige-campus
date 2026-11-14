#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
W2-V2-merge v3: start from original 311 rows (first 311 in current file),
properly identify truly-new rows, fix ID collisions, apply downgrade.
"""
import csv, os, re
from collections import Counter

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
CUR = os.path.join(ROOT, "findings.csv")
PARTS = os.path.join(ROOT, "parts")
OUT = os.path.join(ROOT, "findings.csv")

HEADER = ['id','slice','module','severity','disposition','file','line_range',
          'title','problem','impact','recommendation','evidence','note']
SEV_ORDER = {'P0':0,'P1':1,'P2':2,'P3':3}
DISP_ORDER = {'A':0,'B':1,'C':2}

def read_csv(path):
    with open(path, "r", encoding="utf-8-sig", newline="") as f:
        return list(csv.reader(f))

def write_csv(path, rows):
    with open(path, "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, quoting=csv.QUOTE_MINIMAL, lineterminator="\r\n")
        w.writerows(rows)

# Read current file, take first 311 data rows as original base
all_cur = read_csv(CUR)
assert all_cur[0] == HEADER
original = [list(r) for r in all_cur[1:312]]  # first 311 data rows
print(f"Original base: {len(original)} rows")

orig_ids = set(r[0] for r in original)
by_file = {}
for r in original:
    by_file.setdefault(r[5], []).append(r)

def parse_lr(lr):
    if not lr: return (None,None)
    nums = [int(x) for x in re.findall(r"\d+", lr)]
    if not nums: return (None,None)
    return (min(nums), max(nums))

def lines_overlap(a,b,tol=3):
    sa,ea=parse_lr(a); sb,eb=parse_lr(b)
    if sa is None or sb is None: return False
    return not (ea+tol < sb or eb+tol < sa)

def titles_similar(t1,t2):
    n1=re.sub(r"\s+","",t1).lower(); n2=re.sub(r"\s+","",t2).lower()
    if not n1 or not n2: return False
    if n1==n2 or n1 in n2 or n2 in n1: return True
    s1=set(re.findall(r"[\u4e00-\u9fff\w]+",t1))
    s2=set(re.findall(r"[\u4e00-\u9fff\w]+",t2))
    if not s1 or not s2: return False
    return len(s1&s2)/min(len(s1),len(s2)) >= 0.6

# Build new rows with proper unique IDs
new_rows = []
added_ids = set()  # track IDs we've already added in this run

def make_unique(base_id):
    """Ensure ID is unique against original and already-added."""
    if base_id not in orig_ids and base_id not in added_ids:
        added_ids.add(base_id)
        return base_id
    # try suffix
    n = 2
    while f"{base_id}#{n}" in orig_ids or f"{base_id}#{n}" in added_ids:
        n += 1
    rid = f"{base_id}#{n}"
    added_ids.add(rid)
    return rid

def add(row):
    assert len(row)==13, f"bad len {len(row)}: {row[0]}"
    # Check ID collision
    if row[0] in orig_ids or row[0] in added_ids:
        row[0] = make_unique(row[0])
    new_rows.append(row)

# ---- GAP2-b1: check which are truly new ----
# From the duplicate analysis, GAP2-b1-F1..F6 are already in original. Skip entirely.
print("\n--- GAP2-b1: checking against original ---")
gap2b1 = read_csv(os.path.join(PARTS, "GAP2-b1-findings.csv"))
# The original already has GAP2-b1-F1..F6. Skip all.
print("  GAP2-b1-F1..F6 already in original (confirmed by duplicate analysis). Skipping all 6.")

# ---- GAP2-b5: 3 rows, check ----
print("\n--- GAP2-b5 ---")
gap2b5 = read_csv(os.path.join(PARTS, "GAP2-b5-findings.csv"))
for r in gap2b5[1:]:
    rid = r[0]  # GAP2-b5-F01 etc
    if rid in orig_ids:
        print(f"  {rid}: already in original, skip")
        continue
    sev_raw, cat, fpath, line, snippet, why = r[1], r[2], r[3], r[4], r[5], r[6]
    m = re.match(r"(P[0-3])-([ABC])", sev_raw)
    sev, disp = (m.group(1), m.group(2)) if m else ("P3","C")
    title = why.split("。")[0][:40]
    mod = fpath.split("/")[1] if fpath.startswith("server-v2/") else ("mini-program" if "mini-program" in fpath else "misc")
    add([rid, "GAP2-b5", mod, sev, disp, fpath, line,
         title, why, "", "", snippet, f"category={cat}"])
    print(f"  {rid}: added")

# ---- GAP2-b24: 5 rows ----
print("\n--- GAP2-b24 ---")
gap2b24 = read_csv(os.path.join(PARTS, "GAP2-b24-findings.csv"))
n2 = 0
for r in gap2b24[1:]:
    fpath, line, sev_raw, cat, desc = r
    n2 += 1
    rid = f"GAP2-b24-{'P2' if sev_raw=='high' else 'P3'}-{n2:03d}"
    if rid in orig_ids:
        print(f"  {rid}: already in original, skip")
        continue
    sev = "P2" if sev_raw=="high" else "P3"
    disp = "B" if sev_raw=="high" else "C"
    title = desc.split("；")[0].split("，")[0][:40]
    add([rid, "GAP2-b24", "i18n", sev, disp, fpath, line,
         title, desc, "", "", "", f"category={cat}; 原报 severity={sev_raw}"])
    print(f"  {rid}: added")

# ---- GAP2-b25: 12 cols, check each ----
print("\n--- GAP2-b25 ---")
gap2b25 = read_csv(os.path.join(PARTS, "GAP2-b25-findings.csv"))
for r in gap2b25[1:]:
    if r[0] in orig_ids:
        print(f"  {r[0]}: already in original, skip")
        continue
    add(list(r) + [""])
    print(f"  {r[0]}: added")

# ---- Generic 13-col files: prefix IDs with slice to avoid collision ----
print("\n--- Generic files ---")
GENERIC = [
    ("GAP3-i18n-admin-findings.csv", "GAP3-i18n-admin"),
    ("GAP3-page-editor-findings.csv", "GAP3-page-editor"),
    ("GAP3-backend-a-findings.csv", "GAP3-backend-a"),
    ("GAP4-business-findings.csv", "GAP4"),
    ("GAP5-b4-findings.csv", "GAP5-b4"),
    ("W2-H2-findings.csv", "W2-H2"),
]
for fn, slice_name in GENERIC:
    rows = read_csv(os.path.join(PARTS, fn))
    for r in rows[1:]:
        old_id = r[0]
        # Prefix with slice to avoid GAP3-P2-001 collisions
        # But only if the ID doesn't already start with the slice name
        if not old_id.startswith(slice_name):
            new_id = f"{slice_name}-{old_id}"
        else:
            new_id = old_id
        # Check if this finding already exists in original by file+line+title
        fpath, line, title = r[5], r[6], r[7]
        dup = False
        for er in by_file.get(fpath, []):
            if lines_overlap(line, er[6], tol=3) and titles_similar(title, er[7]):
                dup = True
                break
        if dup:
            print(f"  {fn} {old_id}: DUP with existing, skip")
            continue
        if new_id in orig_ids:
            print(f"  {fn} {new_id}: ID already in original, skip")
            continue
        r[0] = new_id
        if len(r) == 13:
            add(list(r))
        elif len(r) == 14 and fn == "GAP3-backend-a-findings.csv":
            # GAP3-P3-004: evidence field split by unquoted comma
            # Indices 0..10 correct; idx 11+12 = evidence; idx 13 = tags
            fixed = r[0:11] + [r[11] + r[12]] + [r[13]]
            assert len(fixed) == 13
            add(fixed)
        else:
            print(f"  {fn} {old_id}: unexpected cols={len(r)}, skipping")

# ---- GAP3-backend-b: 12 cols ----
rows = read_csv(os.path.join(PARTS, "GAP3-backend-b-findings.csv"))
for r in rows[1:]:
    old_id = r[0]
    new_id = f"GAP3-backend-b-{old_id}" if not old_id.startswith("GAP3-backend-b") else old_id
    fpath, line, title = r[5], r[6], r[7]
    dup = False
    for er in by_file.get(fpath, []):
        if lines_overlap(line, er[6], tol=3) and titles_similar(title, er[7]):
            dup = True; break
    if dup:
        print(f"  GAP3-backend-b {old_id}: DUP, skip"); continue
    if new_id in orig_ids:
        print(f"  GAP3-backend-b {new_id}: ID exists, skip"); continue
    r[0] = new_id
    add(list(r) + [""])

# ---- GAP5-b1: 12 cols ----
rows = read_csv(os.path.join(PARTS, "GAP5-b1-findings.csv"))
for r in rows[1:]:
    old_id = r[0]
    new_id = f"GAP5-b1-{old_id}" if not old_id.startswith("GAP5-b1") else old_id
    fpath, line, title = r[5], r[6], r[7]
    dup = False
    for er in by_file.get(fpath, []):
        if lines_overlap(line, er[6], tol=3) and titles_similar(title, er[7]):
            dup = True; break
    if dup:
        print(f"  GAP5-b1 {old_id}: DUP, skip"); continue
    if new_id in orig_ids:
        print(f"  GAP5-b1 {new_id}: ID exists, skip"); continue
    r[0] = new_id
    add(list(r) + [""])

# ---- GAP5-b2: 13 cols with malformed rows ----
rows = read_csv(os.path.join(PARTS, "GAP5-b2-findings.csv"))
for r in rows[1:]:
    old_id = r[0]
    new_id = f"GAP5-b2-{old_id}" if not old_id.startswith("GAP5-b2") else old_id
    if len(r) == 14:
        r = r[0:8] + [r[8] + ", " + r[9]] + r[10:14]
    if len(r) != 13:
        print(f"  GAP5-b2 {old_id}: unexpected cols={len(r)}, skip"); continue
    r[0] = new_id
    fpath, line, title = r[5], r[6], r[7]
    dup = False
    for er in by_file.get(fpath, []):
        if lines_overlap(line, er[6], tol=3) and titles_similar(title, er[7]):
            dup = True; break
    if dup:
        print(f"  GAP5-b2 {old_id}: DUP, skip"); continue
    if new_id in orig_ids:
        print(f"  GAP5-b2 {new_id}: ID exists, skip"); continue
    add(list(r))

# ---- GAP5-b5: hardcoded 4 rows ----
gap5b5_rows = [
    ["GAP5-b5-GAP5-P2-001","GAP5-b5","server-v2/java","P2","B",
     "server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java",
     "515-520","GMV 为毛额未扣退款，退款仅为独立指标",
     'overviewMetrics 的 gmvAmountMinor 对 ORDERS 表 where payment_state=PAID 求和，不扣减 refund_order；退款额 refundAmountMinor 单独列出但不从 GMV 中扣除。operational_report 派生表（429-434 行）同口径。',
     "若运营/产品将 GMV 理解为净成交额（已扣退款），仪表盘数字会虚高；对账时需手动减退款。需 PM 确认：GMV 口径是毛额还是净额。",
     '若业务要求净 GMV，在 sumAmount 中左联 refund_order 或在 GMV 指标中减去 refundAmountMinor；若保持毛额，在契约/前端文案中标注"GMV（未扣退款）"。',
     'metrics.add(new AdminStatRow(tenant, OVERVIEW, "gmvAmountMinor", sumAmount(ORDERS, inTenant(scope, "tenant_id").and(text("payment_state").eq("PAID")))));',
     "reviewer=GAP5@wave1"],
    ["GAP5-b5-GAP5-P2-002","GAP5-b5","server-v2/java","P2","C",
     "server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java",
     "409-416","日报 GROUP BY DATE() 依赖 MySQL session 时区，与 UTC 窗口过滤不一致",
     "operational_report 基 CTE 用 date(created_at)、curdate() 按 MySQL session 时区切日；retentionCohorts 用 date_format(issued,'%Y-%m-%d') 同样依赖 session 时区。而 window()/inWindow() 用 LocalDateTime.ofInstant(instant, ZoneOffset.UTC) 做 UTC 边界过滤。若 MySQL session 不是 UTC，日报切日边界与时间窗过滤边界错位。",
     "日报某天的计数可能把 UTC 16:00-24:00 的数据归到前一天，导致日报与筛选窗口数字对不上。",
     "确认 MySQL 8.4 session 时区配置；若要求 UTC 日报，在连接串或会话设置 time_zone='+00:00'；若要求中国时区日报，在窗口过滤中也用 ZoneId.of('Asia/Shanghai')。",
     '+ " select tenant_id, date(created_at) as day from content" + "  where created_at >= date_sub(curdate(), interval 90 day)"',
     "reviewer=GAP5@wave1; 原报 title 误填为 648，已修正"],
    ["GAP5-b5-GAP5-P3-001","GAP5-b5","server-v2/java","P3","A",
     "server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java",
     "105","F_FEE 字段声明为 BigDecimal 但未使用",
     '第 105 行 private static final Field<java.math.BigDecimal> F_FEE = field(name("fee_minor"), java.math.BigDecimal.class); 将 fee_minor 声明为 BigDecimal，但金额 minor 应为 long。该字段未被任何 projection 引用（activity 在 252 行重新声明为 Long.class）。',
     "死代码且类型误导：后人若引用 F_FEE 会以 BigDecimal 处理 minor 金额，违反金额一律 long minor 的约定。",
     "删除 F_FEE 声明，或改为 Field<Long> 并在 activity projection 中引用它。",
     'private static final Field<java.math.BigDecimal> F_FEE = field(name("fee_minor"), java.math.BigDecimal.class);',
     "reviewer=GAP5@wave1"],
    ["GAP5-b5-GAP5-P2-003","GAP5-b5","server-v2/java","P2","C",
     "server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java",
     "408-435","operational_report 基 CTE 跨租户扫描后才在外层过滤",
     "基 CTE 从 content/device_session/errand_order/secondhand_order 四张表按 90 天窗口 UNION 全部租户数据，外层 fetch() 才用 op.tenant_id IN(...) 收窄。基 CTE 不含 tenant 谓词。",
     "多租户场景下，即使管理端只查一个租户，MySQL 也需扫描全校 90 天的四表数据后再过滤。数据量大时报表查询慢。",
     "在基 CTE 的每个 UNION 分支中加入 tenant_id = ? 谓词下推，或在 jOOQ 中用派生表参数绑定。",
     'table("(with base as (" + " select tenant_id, date(created_at) as day from content" ...',
     "reviewer=GAP5@wave1"],
]
for r in gap5b5_rows:
    fpath, line, title = r[5], r[6], r[7]
    dup = False
    for er in by_file.get(fpath, []):
        if lines_overlap(line, er[6], tol=3) and titles_similar(title, er[7]):
            dup = True; break
    if dup:
        print(f"  GAP5-b5 {r[0]}: DUP, skip"); continue
    add(r)
    print(f"  {r[0]}: added")

# ---- Dedup new rows against each other ----
to_drop = set()
for i in range(len(new_rows)):
    for j in range(i+1, len(new_rows)):
        if j in to_drop: continue
        a, b = new_rows[i], new_rows[j]
        if a[5] != b[5]: continue
        if not lines_overlap(a[6], b[6], tol=3): continue
        if titles_similar(a[7], b[7]):
            if SEV_ORDER[b[3]] < SEV_ORDER[a[3]]: a[3] = b[3]
            if DISP_ORDER[b[4]] < DISP_ORDER[a[4]]: a[4] = b[4]
            notes = []
            if a[12]: notes.append(a[12])
            if b[12]: notes.append(f"[合并自{b[0]}] " + b[12])
            a[12] = "；".join(notes)
            to_drop.add(j)
            print(f"  NEW-NEW DUP: {b[0]} -> {a[0]}")

final_new = [r for i,r in enumerate(new_rows) if i not in to_drop]
print(f"\nFinal new rows: {len(final_new)}")

# ---- Downgrade GAP5-b2-GAP5-P1-001 ----
DOWNGRADE_NOTE = ("经独立复核，该文件为自签开发证书（Issuer==Subject==CN=feige-v2-local，RSA 2048，"
                  "2026-09-27~2027-09-27），未被 git 跟踪（.gitignore:50 *.pem 显式忽略），"
                  "生产 TLS 走 k8s Secret feige-v2-tls；非泄露，建议 README 补本地生成命令。原报 P1 系误判。")
for r in final_new:
    if r[0] == "GAP5-b2-GAP5-P1-001" or r[0].endswith("GAP5-P1-001"):
        r[3] = "P3"; r[4] = "C"; r[12] = DOWNGRADE_NOTE
        print(f"Downgraded {r[0]} -> P3/C")

# ---- Combine ----
all_rows = [HEADER] + original + final_new
print(f"\nTotal data rows: {len(all_rows)-1}")
sev_c = Counter(r[3] for r in all_rows[1:])
disp_c = Counter(r[4] for r in all_rows[1:])
print(f"Severity: {dict(sev_c)}")
print(f"Disposition: {dict(disp_c)}")

# Validate
bad = [r for r in all_rows[1:] if r[3] not in ("P0","P1","P2","P3")]
print(f"Bad severity: {len(bad)}")
bad = [r for r in all_rows[1:] if r[4] not in ("A","B","C")]
print(f"Bad disposition: {len(bad)}")
bad_cols = [(i,len(r)) for i,r in enumerate(all_rows) if len(r)!=13]
print(f"Bad cols: {len(bad_cols)}")

# Check ID uniqueness
all_ids = [r[0] for r in all_rows[1:]]
id_dups = [k for k,v in Counter(all_ids).items() if v>1]
print(f"Duplicate IDs: {len(id_dups)}")
for d in id_dups[:5]: print(f"  {d}")

write_csv(OUT, all_rows)
print(f"\nWrote {OUT}")

# P1 list
p1 = [r for r in all_rows[1:] if r[3]=="P1"]
print(f"\n=== P1 LIST ({len(p1)}) ===")
for r in p1:
    imp = r[9][:55] + ("..." if len(r[9])>55 else "")
    print(f"  {r[0]} | {r[7]} | {r[5]}:{r[6]} | {imp}")

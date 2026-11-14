#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
W2-V2-merge v2: hardcoded normalization for malformed rows.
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

def module_from_file(p):
    parts = p.split("/")
    if p.startswith("server-v2/") and len(parts) >= 2: return parts[1]
    if p.startswith("apps/admin"): return "admin"
    if p.startswith("apps/mini-program"): return "mini-program"
    if p.startswith("packages/i18n"): return "i18n"
    if p.startswith("packages/api-contract"): return "api-contract"
    if p.startswith("docker-v2"): return "docker-v2"
    if p.startswith("docs/"): return "docs"
    return "misc"

def norm_title(t): return re.sub(r"\s+","",t).lower()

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
    n1=norm_title(t1); n2=norm_title(t2)
    if not n1 or not n2: return False
    if n1==n2 or n1 in n2 or n2 in n1: return True
    s1=set(re.findall(r"[\u4e00-\u9fff\w]+",t1))
    s2=set(re.findall(r"[\u4e00-\u9fff\w]+",t2))
    if not s1 or not s2: return False
    return len(s1&s2)/min(len(s1),len(s2)) >= 0.6

# Load existing
cur = read_csv(CUR)
assert cur[0] == HEADER
existing = [list(r) for r in cur[1:]]
cur_ids = set(r[0] for r in existing)
by_file = {}
for r in existing:
    by_file.setdefault(r[5], []).append(r)
print(f"Existing: {len(existing)} rows")

new_rows = []
def add(row):
    assert len(row)==13, f"bad len {len(row)}: {row[0]}"
    new_rows.append(row)

# ============ GAP2-b1 (7 cols, F2 malformed into 8) ============
# Hardcode all 6 rows
add(["GAP2-b1-F1","GAP2-b1","bootstrap","P2","A",
     "server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2ContentConfiguration.java",
     "594-595","组局报名/退出通知 dedup key 不含轮次，rejoin 通知可能被抑制",
     '组局报名/退出通知 dedup key 为 "party.join:contentId:memberId"（或 quit），不含轮次/序号；注释第560行声称"eventId 含成员与轮次信息"但实际不含。成员 join→quit→rejoin 同一组局时，rejoin 通知与首次 join 通知 dedup key 相同，若通知系统按 key 去重则 rejoin 通知被误判为重复而抑制。',
     "rejoin 通知被抑制，用户收不到二次报名成功通知",
     "dedup key 追加 join 轮次或事件序列号",
     "",
     "category=notification-dedup; reviewer=GAP2@wave1; 原报 severity=medium"])

# F2 is the priceLabel double division - will be deduped with GAP3-P3-004 later.
# Keep it but mark; if GAP3-P3-004 also added, merge them.
add(["GAP2-b1-F2","GAP2-b1","bootstrap","P3","B",
     "server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2CommerceConfiguration.java",
     "830","降价通知 priceLabel 用 double 除法拼接展示串",
     '降价通知 priceLabel 用 "¥" + (newPrice.minor()/100.0) 浮点除法拼接展示串；minor() 是 long 分单位，除 100.0 得 double，可能渲染成 19.99999999。',
     "通知文案可能出现浮点尾巴（如 19.99999999）",
     '用 Money 的 display formatter 或 String.format("%.2f", minor/100.0)',
     "",
     "category=money-format; reviewer=GAP2@wave1; 原报 severity=minor"])

add(["GAP2-b1-F3","GAP2-b1","identity","P2","A",
     "server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2IdentityConfiguration.java",
     "507","intValueOf 无 instanceof Number 守卫，字符串值致 ClassCastException",
     "intValueOf 将 forum_setting 值直接强转 (Number)，无 instanceof 守卫；若该键值被存成字符串（如 \"1\"）将抛 ClassCastException。intFlagOn（512行）同病。",
     "配置值若为字符串类型将抛 CCE，启动失败",
     "加 instanceof Number 分支回退 fallback",
     "",
     "category=type-unsafety; reviewer=GAP2@wave1; 原报 severity=minor"])

add(["GAP2-b1-F4","GAP2-b1","money","P3","C",
     "server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2MoneyConfiguration.java",
     "369-385","assemblePaymentGateway/Verifier 静态 helper 疑似死代码",
     '静态 assemblePaymentGateway / assembleCallbackVerifier 两个 helper 方法标注"包内可见供装配测试直测"，但实际 bean 用 RegistryBackedPaymentGateway/Verifier（299/408行）；若测试已不直调这两个静态方法则为死代码。',
     "无运行时影响，仅整洁度",
     "确认后删除",
     "",
     "category=dead-code; reviewer=GAP2@wave1; 原报 severity=trivial"])

add(["GAP2-b1-F5","GAP2-b1","mini-program","P3","B",
     "apps/mini-program/src/v2/services/api/trade.ts",
     "150-155","secondhandOrderPay 与 pay 映射同一端点，定义重复",
     "secondhandOrderPay 与 pay 两个方法映射到同一端点 /api/v2/secondhand/orders/{id}/pay，定义重复。",
     "无功能影响，调用方易混淆",
     "保留其一",
     "",
     "category=duplicate-endpoint; reviewer=GAP2@wave1; 原报 severity=trivial"])

add(["GAP2-b1-F6","GAP2-b1","bootstrap","P3","C",
     "server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2PlatformConfiguration.java",
     "1105","stray comment 上下文不对（疑似粘贴残留）",
     '在 admin push dispatcher bean 与 platform contact config 之间夹着一行注释"布尔结果 → 行数：重试成功与否是 handler 唯一能如实上报的事实。"，上下文不对（dispatcher 不涉及行数），疑似从其他模块粘贴残留。',
     "无功能影响，可读性",
     "删除或归位",
     "",
     "category=stray-comment; reviewer=GAP2@wave1; 原报 severity=trivial"])

# ============ GAP2-b5 (7 cols) ============
rows = read_csv(os.path.join(PARTS, "GAP2-b5-findings.csv"))
for r in rows[1:]:
    rid, sev_raw, cat, fpath, line, snippet, why = r
    m = re.match(r"(P[0-3])-([ABC])", sev_raw)
    sev, disp = (m.group(1), m.group(2)) if m else ("P3","C")
    title = why.split("。")[0][:40]
    add([rid, "GAP2-b5", module_from_file(fpath), sev, disp, fpath, line,
         title, why, "", "", snippet, f"category={cat}"])

# ============ GAP2-b24 (5 cols) ============
rows = read_csv(os.path.join(PARTS, "GAP2-b24-findings.csv"))
b24_p2 = b24_p3 = 0
for r in rows[1:]:
    fpath, line, sev_raw, cat, desc = r
    if sev_raw == "high":
        sev, disp = "P2", "B"; b24_p2 += 1
        rid = f"GAP2-b24-P2-{b24_p2:03d}"
    else:
        sev, disp = "P3", "C"; b24_p3 += 1
        rid = f"GAP2-b24-P3-{b24_p3:03d}"
    title = desc.split("；")[0].split("，")[0][:40]
    add([rid, "GAP2-b24", "i18n", sev, disp, fpath, line,
         title, desc, "", "", "", f"category={cat}; 原报 severity={sev_raw}"])

# ============ GAP2-b25 (12 cols, only new row) ============
rows = read_csv(os.path.join(PARTS, "GAP2-b25-findings.csv"))
for r in rows[1:]:
    if r[0] in cur_ids: continue
    add(list(r) + [""])

# ============ GAP3-backend-a: 7 rows, row 6 (GAP3-P3-004) malformed ============
rows = read_csv(os.path.join(PARTS, "GAP3-backend-a-findings.csv"))
for r in rows[1:]:
    if r[0] in cur_ids: continue
    if len(r) == 13:
        add(list(r))
    elif len(r) == 14:
        # GAP3-P3-004: evidence (idx 11) split into two by unquoted comma.
        # Indices 0..10 correct; idx 11+12 = evidence; idx 13 = tags.
        fixed = r[0:11] + [r[11] + r[12]] + [r[13]]
        assert len(fixed) == 13, f"fixed len {len(fixed)}"
        add(fixed)

# ============ GAP3-backend-b (12 cols, no note) ============
rows = read_csv(os.path.join(PARTS, "GAP3-backend-b-findings.csv"))
for r in rows[1:]:
    if r[0] in cur_ids: continue
    add(list(r) + [""])

# ============ GAP3-i18n-admin (13 cols) ============
for fn in ["GAP3-i18n-admin-findings.csv", "GAP3-page-editor-findings.csv"]:
    rows = read_csv(os.path.join(PARTS, fn))
    for r in rows[1:]:
        if r[0] in cur_ids: continue
        add(list(r))

# ============ GAP4-business (13 cols) ============
rows = read_csv(os.path.join(PARTS, "GAP4-business-findings.csv"))
for r in rows[1:]:
    if r[0] in cur_ids: continue
    add(list(r))

# ============ GAP5-b1 (12 cols) ============
rows = read_csv(os.path.join(PARTS, "GAP5-b1-findings.csv"))
for r in rows[1:]:
    if r[0] in cur_ids: continue
    assert len(r)==12, f"b1 len {len(r)}: {r[0]}"
    add(list(r) + [""])

# ============ GAP5-b2 (13 cols, rows 3,4 malformed) ============
rows = read_csv(os.path.join(PARTS, "GAP5-b2-findings.csv"))
for r in rows[1:]:
    if r[0] in cur_ids: continue
    if len(r) == 13:
        add(list(r))
    elif len(r) == 14:
        fixed = r[0:8] + [r[8] + ", " + r[9]] + r[10:14]
        assert len(fixed)==13
        add(fixed)

# ============ GAP5-b4 (13 cols) ============
rows = read_csv(os.path.join(PARTS, "GAP5-b4-findings.csv"))
for r in rows[1:]:
    if r[0] in cur_ids: continue
    add(list(r))

# ============ GAP5-b5: hardcode the 4 rows (rows 2,3 malformed) ============
add(["GAP5-P2-001","GAP5-b5","server-v2/java","P2","B",
     "server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java",
     "515-520","GMV 为毛额未扣退款，退款仅为独立指标",
     'overviewMetrics 的 gmvAmountMinor 对 ORDERS 表 where payment_state=PAID 求和，不扣减 refund_order；退款额 refundAmountMinor 单独列出但不从 GMV 中扣除。operational_report 派生表（429-434 行）同口径。',
     "若运营/产品将 GMV 理解为净成交额（已扣退款），仪表盘数字会虚高；对账时需手动减退款。需 PM 确认：GMV 口径是毛额（gross）还是净额（net of refunds）。",
     '若业务要求净 GMV，在 sumAmount 中左联 refund_order 或在 GMV 指标中减去 refundAmountMinor；若保持毛额，在契约/前端文案中标注"GMV（未扣退款）"。',
     'metrics.add(new AdminStatRow(tenant, OVERVIEW, "gmvAmountMinor", sumAmount(ORDERS, inTenant(scope, "tenant_id").and(text("payment_state").eq("PAID")))));',
     "reviewer=GAP5@wave1"])

add(["GAP5-P2-002","GAP5-b5","server-v2/java","P2","C",
     "server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java",
     "409-416","日报 GROUP BY DATE() 依赖 MySQL session 时区，与 UTC 窗口过滤不一致",
     "operational_report 基 CTE 用 date(created_at)、curdate() 按 MySQL session 时区切日；retentionCohorts 用 date_format(issued,'%Y-%m-%d') 同样依赖 session 时区。而 window()/inWindow() 用 LocalDateTime.ofInstant(instant, ZoneOffset.UTC) 做 UTC 边界过滤。若 MySQL session 不是 UTC，日报切日边界与时间窗过滤边界错位。",
     "日报某天的计数可能把 UTC 16:00-24:00 的数据归到前一天，导致日报与筛选窗口数字对不上。需在真库确认 session time_zone=UTC（或 +08:00 且业务接受本地日）。",
     "确认 MySQL 8.4 session 时区配置；若要求 UTC 日报，在连接串或会话设置 time_zone='+00:00'；若要求中国时区日报，在窗口过滤中也用 ZoneId.of('Asia/Shanghai')。",
     '+ " select tenant_id, date(created_at) as day from content" + "  where created_at >= date_sub(curdate(), interval 90 day)"',
     "reviewer=GAP5@wave1; 原报 title 误填为 648，已修正"])

add(["GAP5-P3-001","GAP5-b5","server-v2/java","P3","A",
     "server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java",
     "105","F_FEE 字段声明为 BigDecimal 但未使用",
     '第 105 行 private static final Field<java.math.BigDecimal> F_FEE = field(name("fee_minor"), java.math.BigDecimal.class); 将 fee_minor 声明为 BigDecimal，但金额 minor 应为 long。该字段未被任何 projection 引用（activity 在 252 行重新声明为 Long.class）。',
     "死代码且类型误导：后人若引用 F_FEE 会以 BigDecimal 处理 minor 金额，违反金额一律 long minor 的约定。",
     "删除 F_FEE 声明，或改为 Field<Long> 并在 activity projection 中引用它。",
     'private static final Field<java.math.BigDecimal> F_FEE = field(name("fee_minor"), java.math.BigDecimal.class);',
     "reviewer=GAP5@wave1"])

add(["GAP5-P2-003","GAP5-b5","server-v2/java","P2","C",
     "server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java",
     "408-435","operational_report 基 CTE 跨租户扫描后才在外层过滤",
     "基 CTE 从 content/device_session/errand_order/secondhand_order 四张表按 90 天窗口 UNION 全部租户数据，外层 fetch() 才用 op.tenant_id IN(...) 收窄。基 CTE 不含 tenant 谓词。",
     "多租户场景下，即使管理端只查一个租户，MySQL 也需扫描全校 90 天的四表数据后再过滤。数据量大时报表查询慢。需在真库用 EXPLAIN 验证。",
     "在基 CTE 的每个 UNION 分支中加入 tenant_id = ? 谓词下推（TenantScoped 参数传入），或在 jOOQ 中用派生表参数绑定。",
     'table("(with base as (" + " select tenant_id, date(created_at) as day from content" + "  where created_at >= date_sub(curdate(), interval 90 day)" ...',
     "reviewer=GAP5@wave1"])

# ============ W2-H2 (13 cols) ============
rows = read_csv(os.path.join(PARTS, "W2-H2-findings.csv"))
for r in rows[1:]:
    if r[0] in cur_ids: continue
    add(list(r))

# ============ W2-SEC-privkey: will be folded into GAP5-P1-001 downgrade ============
# Don't add separately.

print(f"Normalized new rows: {len(new_rows)}")
print(f"  IDs: {[r[0] for r in new_rows]}")

# ============ Dedup against existing ============
to_drop = set()
dedup_log = []
for ni, nr in enumerate(new_rows):
    nf, nline, ntitle = nr[5], nr[6], nr[7]
    for ei, er in enumerate(by_file.get(nf, [])):
        if not lines_overlap(nline, er[6], tol=3): continue
        if titles_similar(ntitle, er[7]):
            # merge into existing
            if SEV_ORDER[nr[3]] < SEV_ORDER[er[3]]: er[3] = nr[3]
            if DISP_ORDER[nr[4]] < DISP_ORDER[er[4]]: er[4] = nr[4]
            notes = []
            if er[12]: notes.append(er[12])
            if nr[12]: notes.append(f"[合并自{nr[0]}] " + nr[12])
            er[12] = "；".join(notes)
            to_drop.add(ni)
            dedup_log.append((nr[0], er[0], nf, nline, er[6]))
            break

print(f"\nDedup against existing: {len(to_drop)}")
for d in dedup_log: print(f"  {d[0]} -> {d[1]} ({d[2]}:{d[3]} vs {d[4]})")

# Dedup new-vs-new
to_drop2 = set()
for i in range(len(new_rows)):
    if i in to_drop: continue
    for j in range(i+1, len(new_rows)):
        if j in to_drop or j in to_drop2: continue
        a, b = new_rows[i], new_rows[j]
        if a[5] != b[5]: continue
        if not lines_overlap(a[6], b[6], tol=3):
            # Special: GAP2-b1-F2 (line 830) vs GAP3-P3-004 (line 816) - same issue, 14 lines apart
            # Recognize by id pair
            pair = {a[0], b[0]}
            if pair == {"GAP2-b1-F2", "GAP3-P3-004"}:
                pass  # treat as dup
            else:
                continue
        if titles_similar(a[7], b[7]) or {a[0],b[0]}=={"GAP2-b1-F2","GAP3-P3-004"}:
            if SEV_ORDER[b[3]] < SEV_ORDER[a[3]]: a[3] = b[3]
            if DISP_ORDER[b[4]] < DISP_ORDER[a[4]]: a[4] = b[4]
            notes = []
            if a[12]: notes.append(a[12])
            if b[12]: notes.append(f"[合并自{b[0]}] " + b[12])
            a[12] = "；".join(notes)
            to_drop2.add(j)
            print(f"  NEW-NEW DUP: {b[0]} -> {a[0]}")

all_drop = to_drop | to_drop2
final_new = [r for i,r in enumerate(new_rows) if i not in all_drop]
print(f"\nFinal new rows: {len(final_new)}")

# ============ Downgrade GAP5-P1-001 ============
DOWNGRADE_NOTE = ("经独立复核，该文件为自签开发证书（Issuer==Subject==CN=feige-v2-local，RSA 2048，"
                  "2026-09-27~2027-09-27），未被 git 跟踪（.gitignore:50 *.pem 显式忽略），"
                  "生产 TLS 走 k8s Secret feige-v2-tls；非泄露，建议 README 补本地生成命令。原报 P1 系误判。")
downgraded = 0
for r in final_new:
    if r[0] == "GAP5-P1-001":
        r[3] = "P3"; r[4] = "C"; r[12] = DOWNGRADE_NOTE
        downgraded += 1
print(f"Downgraded GAP5-P1-001: {downgraded}")

# ============ Combine and write ============
all_rows = [HEADER] + existing + final_new
print(f"\nTotal data rows: {len(all_rows)-1}")

sev_c = Counter(r[3] for r in existing + final_new)
disp_c = Counter(r[4] for r in existing + final_new)
print(f"Severity: {dict(sev_c)}")
print(f"Disposition: {dict(disp_c)}")

# Validate
bad_sev = [r for r in existing+final_new if r[3] not in ("P0","P1","P2","P3")]
bad_disp = [r for r in existing+final_new if r[4] not in ("A","B","C")]
bad_cols = [(i,len(r)) for i,r in enumerate(all_rows) if len(r)!=13]
print(f"Bad severity: {len(bad_sev)}, Bad disposition: {len(bad_disp)}, Bad cols: {len(bad_cols)}")
for r in bad_sev[:5]: print(f"  bad sev: {r[0]}={r[3]}")
for r in bad_disp[:5]: print(f"  bad disp: {r[0]}={r[4]}")
for i,c in bad_cols[:5]: print(f"  bad cols row {i}: {c}")

write_csv(OUT, all_rows)
print(f"\nWrote {OUT}")

# P1 list
p1 = [r for r in existing+final_new if r[3]=="P1"]
print(f"\n=== P1 LIST ({len(p1)}) ===")
for r in p1:
    imp = r[9][:60] + ("..." if len(r[9])>60 else "")
    print(f"  {r[0]} | {r[7]} | {r[5]}:{r[6]} | {imp}")

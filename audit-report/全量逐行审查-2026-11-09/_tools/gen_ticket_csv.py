# -*- coding: utf-8 -*-
import csv, os

OUT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09\修复工单.csv"

rows = [
    # ---- 泳道 A：阻断（不修不能发版）----
    {
        "id": "W1-12-P1-001", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "server-v2/feige-bootstrap/src/main/resources/db/migration/V115__drop_user_credit_and_review_positive.sql",
        "line_range": "28",
        "min_fix": "在执行 V115 迁移前，先用 mysqldump 导出 user_credit 全表（含 DDL），dump 落审计目录并登记路径；迁移脚本本身不改。",
        "verify": "在空库或 staging 副本跑 flyway migrate；迁移前手动执行 mysqldump 产出 *.sql.gz；wc -l 校验导出行数 > 0；路径写进当次发布记录。本机不跑，仅作为发版前运维动作。",
        "man_days": "0.2", "owner": "运维",
        "acceptance": "dump 文件存在、user_credit 行数 > 0、路径写进发布记录。",
        "depends_on": "",
    },
    {
        "id": "W3-F-P1-001", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/AdminPermissionCatalog.java",
        "line_range": "195-201",
        "min_fix": "在 SCHOOL_ADMIN_KEYS 排除集追加 forum.settings（校级账号只能改本校 scope；GLOBAL 键收归平台管理员）。",
        "verify": "新增/复用 AdminPermissionCatalogTest 断言校级账号无 forum.settings；启动后用校级账号 token 调 PUT /api/v2/admin/forum/settings 返回 403，平台账号 200。",
        "man_days": "0.5", "owner": "后端",
        "acceptance": "校级账号调 PUT /api/v2/admin/forum/settings 返回 403，平台账号 200。",
        "depends_on": "",
    },
    {
        "id": "W2-S-P1-002", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "apps/admin/src/v2/views/settings/withdrawals.vue",
        "line_range": "224-237;291-304",
        "min_fix": "确认框文案与输入框标签拼入 formatMoneyMinor(row.amountMinor, row.currency)（与列表列同源格式化），展示千分位金额。",
        "verify": "前端 vitest 断言弹窗文案包含千分位金额字符串（例：¥1,234.56）。",
        "man_days": "0.5", "owner": "前端",
        "acceptance": "vitest 断言弹窗文案包含千分位金额字符串（¥1,234.56 形态）。",
        "depends_on": "W2-S-P1-003（同批同 PR）",
    },
    {
        "id": "W2-S-P1-003", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "apps/admin/src/v2/views/trade/compensation-cases.vue",
        "line_range": "311;325",
        "min_fix": "补偿案件资金操作确认框拼入 formatMoneyMinor(row.amountMinor, row.currency)。",
        "verify": "前端 vitest 断言弹窗文案包含千分位金额字符串。",
        "man_days": "0.5", "owner": "前端",
        "acceptance": "vitest 断言弹窗文案包含千分位金额字符串。",
        "depends_on": "W2-S-P1-002（同批同 PR）",
    },
    {
        "id": "W2-G-P1-001", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "server-v2/feige-money/src/main/java/com/feige/v2/money/application/RefundApplicationService.java",
        "line_range": "116-120",
        "min_fix": "补 admin 会员退款发起端点（入参 paymentOrderId + 理由 + 幂等键），复用 refund.succeeded 回收权益链路；不真实打款，仅发起与状态流转。",
        "verify": "V2AdminRefundControllerTest 覆盖 VIP 单 initiateRefund 成功 → 权益回收断言 + 同幂等键重放返回同一 refund 不二次扣减。",
        "man_days": "2", "owner": "后端",
        "acceptance": "V2AdminRefundControllerTest 覆盖 VIP 单 initiateRefund 成功与幂等重放不二次扣减。",
        "depends_on": "W2-G-P1-002（同模块联查）",
    },
    {
        "id": "W2-G-P1-002", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/AdminStateVocabulary.java",
        "line_range": "229",
        "min_fix": "ORDER_BIZ_TYPE 白名单追加 VIP（1 行常量），并在读模型联查 SQL/Repository 中把 VIP 单纳入。",
        "verify": "后台订单查询按 VIP 单能查到；返回列表非空断言。",
        "man_days": "0.5", "owner": "后端",
        "acceptance": "后台订单查询按 VIP 单能查到，返回列表非空。",
        "depends_on": "",
    },
    {
        "id": "W1-13-money", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "packages/api-contract/openapi.yaml",
        "line_range": "18357-18359",
        "min_fix": "AdminTimelineItem.fee/price 由 number/decimal 改为 integer/int64 并补 *Minor 语义；pnpm api:generate 重生成 schema.d.ts；前端调用点核对无 number 金额直传残留。",
        "verify": "node scripts/v2/check-contract-sync.mjs 通过（贴输出）；pnpm type-check 通过；AdminTimelineItem.fee/price 在 schema.d.ts 为 integer minor。",
        "man_days": "1", "owner": "后端契约+前端",
        "acceptance": "check-contract-sync.mjs 通过并贴输出；pnpm type-check 通过；前端无 number 金额直传残留。",
        "depends_on": "（必须早于 W2-CROSS-P1-003 的 DTO 改动）",
    },
    {
        "id": "W2-CROSS-P1-003", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLifecycleService.java",
        "line_range": "88-93;155;192",
        "min_fix": "placeOrder 注入 SecondhandFeeSnapshot 读取端口；SECONDHAND_ORDER 来源分支强制用 snapshot.errandFee()（缺失才回落 resolveFee(weightGrams)）；断言 order.fee() == snapshot.errandFee()。",
        "verify": "新测试构造快照 ¥500 / 客户端传 ¥300 必须建单失败或被纠正到 500；ErrandSourceLinkTest 与 V2SecondhandOrderControllerTest 全绿。",
        "man_days": "2-3", "owner": "后端",
        "acceptance": "快照与客户端 fee 不一致时建单失败或纠正；ErrandSourceLinkTest、V2SecondhandOrderControllerTest 全绿。",
        "depends_on": "W1-13-money（契约先动）",
    },
    {
        "id": "W2-E-P1-002", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "apps/mini-program/src/v2/pages-trade/errand-publish/index.vue",
        "line_range": "118-121",
        "min_fix": "按后端 quote 返回结构渲染分项（基础费 / 重量档加价 / 小费），不再只展示总额。",
        "verify": "小程序 vitest 快照断言分项字段出现；提价单提交前页面展示分项明细。",
        "man_days": "1", "owner": "前端",
        "acceptance": "发布页展示后端 quote 的分项明细（基础费/重量加价/小费）。",
        "depends_on": "",
    },
    {
        "id": "W2-I-P1-001", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "server-v2/feige-content/src/main/java/com/feige/v2/content/application/ContentOutletService.java",
        "line_range": "648-655",
        "min_fix": "浏览事实去重 scope 由带秒级时间戳改为自然日键 VIEW:contentId:actorId:date（按 actor 时区）。",
        "verify": "单测断言同一用户同日重复 VIEW 只记一次；热度分不随重复调用增长。",
        "man_days": "1", "owner": "后端",
        "acceptance": "同一用户同日重复 VIEW 只记一次，热度分不随重复调用增长。",
        "depends_on": "",
    },
    {
        "id": "W2-S-P1-001", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "apps/admin/src/v2/views/announcements/index.vue",
        "line_range": "238-278",
        "min_fix": "发布全员公告前加 ElMessageBox.confirm，展示标题 + 受众 ALL + 离线时刻，二次确认后才发请求。",
        "verify": "vitest 断言 confirm 之前不发请求；点取消不调用接口。",
        "man_days": "0.5", "owner": "前端",
        "acceptance": "vitest 断言 confirm 弹出且确认前不发请求。",
        "depends_on": "",
    },
    {
        "id": "W2-T-P1-001", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminForumSettingsController.java",
        "line_range": "53-62",
        "min_fix": "写路径落 operation_audit（SensitiveAction），或新增 forum_setting_history 表记录 before/after 与操作人。",
        "verify": "改一次设置后审计查询能取到 before/after；集成测试断言历史行写入。",
        "man_days": "2", "owner": "后端",
        "acceptance": "改一次设置后审计查询能取到 before/after。",
        "depends_on": "",
    },
    {
        "id": "W2-T-P1-002", "severity": "P1", "gate": "阻断", "lane": "A",
        "file": "server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/ForumSettingRegistry.java",
        "line_range": "208-244",
        "min_fix": "代码侧不改语义（PM 未定）；发布前由运维对新库执行一条 INSERT 关闸行（或走 admin 逐条关），把 identity.registrationEnabled、money.withdrawalEnabled 等 3 个高危开关读值置 0。",
        "verify": "新库部署后 SELECT 3 个高危开关值为 0；新实例启动日志读值为关。",
        "man_days": "0.5", "owner": "PM+运维",
        "acceptance": "新库部署后 identity.registrationEnabled、money.withdrawalEnabled 等 3 个高危开关读值为 0。",
        "depends_on": "（与代码修复并行；新库部署时执行）",
    },
    # ---- 泳道 B：不阻断（缺功能/缺入口/缺展示，可先禁后用）----
    {
        "id": "W2-E-P1-001", "severity": "P1", "gate": "不阻断", "lane": "B",
        "file": "apps/mini-program/src/v2/pages-trade/errand-order/index.vue",
        "line_range": "759",
        "min_fix": "PM 定产品形态：自营骑手/校内兼职口径下关闭众包抢单广场入口，或保留但打标为未来形态；按决策改前端入口。",
        "verify": "PM 决策记录入库；前端按决策关闭或标注；不可发版前临时删代码。",
        "man_days": "决策后3-5", "owner": "PM→前端",
        "acceptance": "首发版本不出现与众包口径矛盾的抢单广场入口（或显式标注未开放）。",
        "depends_on": "D1/D2 产品形态决策",
    },
    {
        "id": "W2-E-P1-003", "severity": "P1", "gate": "不阻断", "lane": "B",
        "file": "apps/mini-program/src/v2/pages-trade/errand-order/index.vue",
        "line_range": "150-154;1610-1614",
        "min_fix": "PM 定取消费分段规则后，前端在订单详情与发布预览展示取消费规则与预估金额。",
        "verify": "PM 决策记录；小程序页面展示取消费分段；取消订单前可见预估。",
        "man_days": "决策后2-3", "owner": "PM+前端",
        "acceptance": "订单详情与发布预览展示取消费规则与预估金额。",
        "depends_on": "PM 定取消费分段规则",
    },
    {
        "id": "W2-I-P1-002", "severity": "P1", "gate": "不阻断", "lane": "B",
        "file": "apps/mini-program/src/v2/pages/appeal/index.vue",
        "line_range": "1-195",
        "min_fix": "PM 定申诉流程与裁决 SLA 后，在被处置方（内容/评论作者）侧补申诉入口与状态跟踪。",
        "verify": "小程序新增申诉入口；提交后状态可追踪；PM 裁决 SLA 文档入库。",
        "man_days": "3", "owner": "PM+前端",
        "acceptance": "被处置方可提交申诉并查看状态；裁决 SLA 成文。",
        "depends_on": "PM 定申诉流程与裁决 SLA",
    },
    {
        "id": "W2-P-P1-001", "severity": "P1", "gate": "不阻断", "lane": "B",
        "file": "server-v2/feige-bootstrap/src/main/resources/db/migration/V6__search_and_read_models.sql",
        "line_range": "90",
        "min_fix": "二选一：补派生任务（定时/事件消费者）向 cross_tenant_analytics_view 写入；或下线该报表入口。PM 决策后实施。",
        "verify": "决策记录；若补派生任务，跑一次后视图行数 > 0；若下线，后台菜单无该入口。",
        "man_days": "决策后1-2", "owner": "PM+后端",
        "acceptance": "跨校报表不再只读一张空表；入口与写入方二选一闭环。",
        "depends_on": "PM 决策",
    },
    # ---- C-配置类：不改代码，部署前必设 ----
    {
        "id": "T2-DE-003", "severity": "P2", "gate": "不阻断", "lane": "C-配置",
        "file": "server-v2/feige-bootstrap/src/main/resources/application.yml",
        "line_range": "11;468-474",
        "min_fix": "部署环境显式设 SPRING_PROFILE=staging|prod（禁止缺省 dev）；prod 配置不烘焙公开 JWT/AES 密钥；trust-all 关闭。",
        "verify": "启动日志或 /actuator/env 确认 active profile 非 dev；prod 配置中无硬编码密钥。",
        "man_days": "0.2", "owner": "运维",
        "acceptance": "active profile = staging/prod；prod 配置无硬编码密钥。",
        "depends_on": "",
    },
    {
        "id": "T2-DE-002", "severity": "P2", "gate": "不阻断", "lane": "C-配置",
        "file": "server-v2/feige-bootstrap/src/main/resources/application.yml",
        "line_range": "252",
        "min_fix": "部署环境显式设 EVENTS_TRANSPORT=rabbit（缺省 memory 会导致投递即成功、重启即丢，通知/审核结论/积分静默失效且不报错）。",
        "verify": "启动后 outbox 表 published 增长、inbox 有消费；rabbitmqctl list_queues 6 队列消费者在线。",
        "man_days": "0.2", "owner": "运维",
        "acceptance": "outbox 有 published 增长；inbox 有消费；6 队列消费者在线。",
        "depends_on": "",
    },
    {
        "id": "T2-DE-004", "severity": "P3", "gate": "不阻断", "lane": "C-配置",
        "file": "server-v2/feige-bootstrap/src/main/resources/application.yml",
        "line_range": "165",
        "min_fix": "staging/prod 部署显式设 admin.require-configured=true（未配管理员时拒绝，不放行/降级）。",
        "verify": "未配管理员时 admin 端点返回 403/503 而非 200。",
        "man_days": "0.1", "owner": "运维",
        "acceptance": "未配管理员时 admin 端点返回 403/503。",
        "depends_on": "",
    },
]

cols = ["id","severity","gate","lane","file","line_range","min_fix","verify","man_days","owner","acceptance","depends_on"]

with open(OUT, "w", encoding="utf-8", newline="") as f:
    w = csv.DictWriter(f, fieldnames=cols, lineterminator="\n", quoting=csv.QUOTE_MINIMAL)
    w.writeheader()
    for r in rows:
        w.writerow(r)

# 自检
import io
with open(OUT, "rb") as f:
    head = f.read(3)
print("BOM?", head == b"\xef\xbb\xbf")
print("rows:", len(rows))
ids = [r["id"] for r in rows]
print("unique:", len(set(ids)) == len(ids))
print("A:", sum(1 for r in rows if r["lane"]=="A"))
print("B:", sum(1 for r in rows if r["lane"]=="B"))
print("C:", sum(1 for r in rows if r["lane"]=="C-配置"))

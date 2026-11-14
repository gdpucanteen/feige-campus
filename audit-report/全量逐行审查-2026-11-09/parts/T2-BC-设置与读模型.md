# T2 增量复审 — B 组 forum_setting + C 组后台读模型/GMV

时点：2026-11-09 ~16:30。只读复审，未重读全仓。所有行号为 T2 现文件行号。

---

## B 组：forum_setting（决定 W2-T-P1-002 与 W3-F-P1-001）

### B1. 12 个功能总开关的缺省值 — 仍全部 fail-open（default=1=开）

`ForumSettingRegistry.ENTRIES`（:196-302）。总开关段注释自述（:72）："全部 int 0/1、默认 1=开（不破坏既有行为）"。逐个：

| 开关 key | 常量行 | Entry 行 | 现缺省 |
|---|---|---|---|
| identity.registrationEnabled | :75 | :222 | **1=允许注册** |
| identity.loginEnabled | :77 | :224 | **1=允许登录** |
| content.postingEnabled | :79 | :226 | **1=允许发帖** |
| social.commentingEnabled | :81 | :228 | **1=允许评论** |
| content.anonymousPostingEnabled | :83 | :230 | **1=允许匿名** |
| social.dmEnabled | :85 | :232 | **1=允许私信** |
| reward.checkinEnabled | :87 | :234 | **1=允许签到** |
| commerce.secondhandPublishEnabled | :89 | :236 | **1=允许二手发布** |
| commerce.secondhandOrderEnabled | :91 | :238 | **1=允许二手下单** |
| errand.publishEnabled | :93 | :240 | **1=允许跑腿发布** |
| errand.acceptEnabled | :95 | :242 | **1=允许跑腿接单** |
| money.withdrawalEnabled | :97 | :244 | **1=允许提现** |

特别盯的三项：
- **money.withdrawalEnabled（提现）：现缺省 = 1（开）**。原文 :244-245：`new Entry(MONEY_WITHDRAWAL_ENABLED, "int", 1, 0, 1, false, "提现开关（1=允许提现，默认；0=关闭提现…）")`。
- **登录/注册：现缺省 = 1（开）**。:222 "新用户自注册开关（1=允许，默认…）"、:224 "登录/停服维护开关（1=允许登录，默认…）"。
- **内容发布：现缺省 = 1（开）**。:226 "发帖开关（1=允许发布，默认…）"、:228 "评论开关（1=允许评论/回复，默认…）"。

**注释与实现矛盾（新缺陷）**：:96 常量 javadoc 写 `提现开关（fail-closed）`，但 :244 Entry defaultValue 是 `1`。注释自称 fail-closed，实现是 fail-open——后续评审读注释会误以为提现缺省已关。

机审三键（治理型，缺省开是安全方向）：social.commentMachineReviewEnabled :208=1、content.machineReviewEnabled :210=1、media.machineReviewEnabled :212=1——这三枚缺省开无害，不在 fail-open 指控范围。

### B2. 新部署无 DB 行时的行为 — 未变，仍回落注册表全量缺省

`ForumSettingsService.current()` :50-69。`store.load()` 行不存在 → `Optional.empty()`（`JooqForumSettingRepository.load()` :50-52 `if (row == null) return Optional.empty()`）→ merged 保持 null → :63-65：

```
if (merged == null) {
    // 存储无行 = 从未保存过设置：注册表默认即生效值（可以安全 fresh 化）
    merged = Map.copyOf(ForumSettingRegistry.DEFAULTS);
}
```

即：无 DB 行 = 注册表 DEFAULTS 全量生效。结合 B1，**全新部署没存过设置时，12 个总开关全部 = 1（开）**。T2 新改的 P1-10 写侧合并（:84-85 `new HashMap<>(current().values()); merged.putAll(overrides)`）修的是"别键保存把别人关的开关重置回默认"的写 bug，**不改读侧无行回落语义**。DB 故障无缓存降级（:61）同样回落 DEFAULTS。

### B3. 结论

**截至 T2 未改，仍为 fail-open。** 12 枚总开关无一枚缺省改 0；提现/登录/注册/发帖四枚敏感开关缺省全开。

### B4. 越权 — W3-F-P1-001 仍存在（行号无漂移）

`AdminPermissionCatalog.SCHOOL_ADMIN_KEYS` :195-201：

```
private static final Set<String> SCHOOL_ADMIN_KEYS = INDEX.keySet().stream()
        .filter(key -> !Set.of("security.policy", "security.ip-whitelist",
                "settings.payment.manage",
                "miniapp.agreements.publish").contains(key))
        .collect(Collectors.toUnmodifiableSet());
```

排除集只有 4 枚 GLOBAL 配置键，**不含 `"forum.settings"`**。`forum.settings` 在 :89（`GROUP_FORUM` 内 `new Option("forum.settings", "论坛设置中心")`），即校级管理员持此键。

而 `forum_setting` 是 GLOBAL 单行表（`JooqForumSettingRepository` :21 "forum_setting（V52，GLOBAL 单行）"；:34 `SINGLETON_ID = 1L`；全类无 tenant_id 谓词，:45-49 load、:66-97 casUpdate 都只按 id=1）。校级管理员经 PUT /api/v2/admin/forum/settings 改的是影响**全部租户**的单行。

**截至 T2 仍未修，W3-F-P1-001 仍存在。** 行号：
- SCHOOL_ADMIN_KEYS：:195-201（原报 :195-201，**无漂移**）。
- JooqForumSettingRepository：SINGLETON_ID=1L 在 :34（原 :34）、`.where(ID.eq(SINGLETON_ID))` 在 :72（原 :72）、`dsl.insertInto(...)` 首次保存分支在 :85（原 :85）。**三处行号均无漂移**。

### B5. V2AdminForumSettingsController 变更历史 — 仍无（W2-T-P1-001 仍存在）

- GET :45-51：`new ForumSettingsView(resolved.values(), resolved.version(), null, null, Instant.now())`——读时 reason/updatedBy 恒 null。
- PUT :53-62：`new ForumSettingsView(resolved.values(), version, body.reason(), admin.actorId().value(), Instant.now())`——只回当前一次的 reason/updatedBy。
- 底层单行 CAS（`JooqForumSettingRepository.casUpdate` :66-97）每次保存覆盖 version/reason/updated_by/updated_at 四列，**无历史表、无审计流水**。Controller 也没有 /history 端点。

即：只有"最近一次"的变更理由与操作人，历史版本被覆盖丢失。**W2-T-P1-001 仍存在**（PUT 路由仍 :53-62，与原报一致）。

---

## C 组：后台读模型 / GMV（决定 §5.2 自述项与 W2-P-P1-001）

### C1. GMV 口径 — 仍为毛额未扣退款

- 总览 `overviewMetrics.gmvAmountMinor` :523-525：
  ```
  sumAmount(ORDERS, inTenant(...).and(text("payment_state").eq("PAID"))
          .and(window("created_at", from, to)))
  ```
  `ORDERS` 联合派生表 :199-202 = `secondhand_order.amount_minor` ∪ `errand_order.fee_minor`，只过滤 `payment_state='PAID'`，**不减退款**。
- `refundAmountMinor` :526-528 是**独立另一枚指标**（从 `refund_order` state=SUCCEEDED 求和），在 `StatMetrics` 里与 gmvAmountMinor 并列（controller :670），**从未从 GMV 减去**。
- 运营报表 `operational_report.gmv_amount_minor` :437-442：`coalesce(sum(e.fee_minor) ... PAID) + coalesce(sum(o.amount_minor) ... PAID)`，同样毛额。
- dailySeries `gmvAmountMinor` :625 → `dailySumColumn` :757-769，`payment_state='PAID'` 求和，无退款扣减。

+8 行增量语义：dailySeries 新增跑腿/二手分项（:632-639 errandOrderCount/errandGmvAmountMinor/secondhandOrderCount/secondhandGmvAmountMinor）与 newCommentCount（:628-630）；网关新增 `operational_report` 导出 subject（:415-457）。**这些增量没有改 GMV 扣退款的口径——GMV 仍是 PAID 订单毛额，退款单列展示。**

### C2. 时区窗口 — overview/dailySeries 已显式 UTC；日报 operational_report 仍依赖 MySQL session 时区

已显式 UTC 的路径：
- `window()` :780-790：`LocalDateTime.ofInstant(from, ZoneOffset.UTC)` 比较列。
- `inWindow()` :605-608：同上。
- dailySeries WHERE 用 `window()`（:746），GROUP BY 用 `date_format(moment,'%Y-%m-%d')`（:730/:743/:761）——列按 UTC 挂钟存，分组日界即 UTC 日界，一致。
- retentionCohorts :663-664 显式 UTC 窗口，:656/:674 date_format。

**仍未改的路径**：`operational_report` 日报派生表 :416-424 base CTE：
```
+ " select tenant_id, date(created_at) as day from content"
+ "  where created_at >= date_sub(curdate(), interval 90 day)"
+ " union select tenant_id, date(issued_at) as day from device_session"
+ "  where issued_at >= date_sub(curdate(), interval 90 day)"
+ " union select tenant_id, date(created_at) as day from errand_order ..."
+ " union select tenant_id, date(created_at) as day from secondhand_order ..."
```
`curdate()` 返回 MySQL **session 时区**的当前日期，`date(created_at)` 按列存储挂钟截日。session 时区非 UTC 时（例如 +08:00），90 天回溯下界在 UTC 08:00 才翻日，与 overview/dailySeries 的 UTC 窗口口径错位。

现行号对照（原报 → T2）：
- base CTE 跨租户扫描：原 :408-435 → 现 :416-424。
- GMV：原 :515-520 → 现 overview :523-525；日报 GMV 在 :437-442。
- dailySeries：原 :604 → 现 :610-641。
- 日报：原 :648 → 现 operational_report subject :415-457。

### C3. cross_tenant_analytics_view 写入方 — 仍无，W2-P-P1-001 仍存在

源码（server-v2，.java/.sql）grep 命中 12 处，逐一归类：
- `JooqCrossTenantReadGateway.java:33` `CROSS_VIEW = table(name("cross_tenant_analytics_view"))`，:46-63 只 SELECT（metrics）、:66-72 只 SELECT DISTINCT（availableMetrics）——只读。
- `AdminQueryService.java:145/:175`：注释 + 审计 target 字符串常量。
- `V6__search_and_read_models.sql:90` CREATE TABLE；:107 schema_catalog 登记；`U6__...sql:5` DROP。
- 测试文件（AdminReadModelIT:761、JooqOperationAuditGatewayTest:111）只把表名当审计 target 字串。

全仓 grep `insert into cross_tenant_analytics`（忽略大小写）**0 处源码命中**（仅 audit-report 历史 CSV/HTML 命中）。无调度任务、无触发器、无事件消费者写入。`JooqCrossTenantReadGateway:28` 注释自称"视图行由对账任务派生"，该对账任务不存在。

**W2-P-P1-001 仍存在**：平台管理员跨校报表恒空。

### C4. 新增 +55 行能力 — /stats/retention 留存报表 + SeriesPoint 跑腿/二手分项；越权闸到位

新能力：
1. `GET /api/v2/admin/stats/retention` :690-719：次日/第 7 日留存 cohort 报表（基于 device_session 反推 DAU）。
2. `SeriesPoint` 扩展格 :744-748 / record :793-798：newCommentCount、errandOrderCount、errandGmvAmountMinor、secondhandOrderCount、secondhandGmvAmountMinor。

越权三层（必查项）：
- **粗闸**：:695 `ActiveTenant actor = V2AdminRequests.administrator(request)`。`administrator()`（V2AdminRequests:28-34）挡未登录 401、非管理角色 403；自定义角色由 `AdminPermissionInterceptor` 预打标放行（:42-48）。
- **租户谓词**：`adminQueries.retentionCohortsWithinTenant(actor, ...)` → 网关 `retentionCohorts` :651 → :662 `inTenant(scope, "tenant_id")`。端点**不接收**任何 schoolId/tenantId 参数，scope 只来自服务端 ActiveTenant。
- **细闸**：控制器层不重复判权限键，依赖 `AdminPermissionInterceptor` 按路径预放行——与既有 `/stats/overview`（:643）同一模式。无越权回归。

### C5. 测试真假 — 真断言；但 retention 新端点零测试

- `V2AdminReadControllerTest`（+68）：`statsOverviewAcceptsExplicitWindowAndQueues` :368-395 对 queues.pendingContentCount=3、funnel.listingCreatedCount=10、series[0].date/newContentCount 等逐格 jsonPath 断言；`statsOverviewIsTenantScoped` :346-364 断言 scope=CURRENT_TENANT、gmvAmountMinor=99000；`tenantPredicateComesFromServerContext` :214-226 用 ArgumentCaptor verify actor.tenantId()=TENANT_A。`when(...).thenReturn` 是 MockMvc 控制器层对 service 的正常打桩，断言落在响应体与捕获参数上，**非假绿**。
- **缺口**：grep `retention` 在 V2AdminReadControllerTest 全文 **0 命中**——新 /stats/retention 端点无任何控制器层测试（无 200 happy path、无 401/403、无窗口校验 400 断言）。
- `V2AdminModerationControllerTest`（+35）：`revealsContentAuthorIdentityWithAudit` :210-239 真 jsonPath（contentId/displayName/studentNumberMasked/auditLogId）+ `assertThat(audit.appended)` 断言 action=CONTENT_AUTHOR_REVEAL；AccountDetail 并行批次字段 +muteReason/+role 在 :218。真断言，非假绿。

---

## 结论：两个 P1 是否仍存在

- **W2-T-P1-002（开关 fail-open）：仍存在。** 12 枚总开关缺省全 1，含提现/登录/注册/发帖。
- **W3-F-P1-001（校级管理员改 GLOBAL forum_setting）：仍存在。** SCHOOL_ADMIN_KEYES 排除集未含 forum.settings，行号无漂移。
- **W2-P-P1-001（cross_tenant_analytics_view 无写入方）：仍存在。** 源码无 INSERT。
- **W2-T-P1-001（forum settings 无变更历史）：仍存在。** 单行 CAS 覆盖，无历史端点。

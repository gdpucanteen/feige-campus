# GAP5-b5 infra 与平台补读 逐行审查报告（L1）

> 审查范围：`_inventory/GAP5-b5.txt` 列示的 13 文件 / 3050 行（残差 15 行）；另按任务重点全量复核 `JooqAdminReadGateway.java`（968 行）；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要

- 覆盖：清单 13 文件，完整读 13，部分读 0，未读 0；残差 15 行全部读到磁盘末行
- 发现：P0 0 / P1 0 / P2 3 / P3 1；A 1 / B 1 / C 2
- 一句话判断：本批残差行均为闭合括号或配置单行，无新增阻断问题；JooqAdminReadGateway 报表 SQL 存在口径与时区待确认项，不阻断上线但需 PM/环境验证。

## 2. 最致命的 3 条（带 file:line）

1. **GAP5-P2-002** `JooqAdminReadGateway.java:409-416,648` — 日报 `DATE(created_at)` / `CURDATE()` 依赖 MySQL session 时区，而窗口过滤用 `ZoneOffset.UTC`，若 session 非 UTC 则日报切日与时间窗错位。
2. **GAP5-P2-001** `JooqAdminReadGateway.java:515-520` — GMV 为毛额（PAID 订单求和），退款额仅作独立指标列出，不从 GMV 扣除；需 PM 确认口径。
3. **GAP5-P2-003** `JooqAdminReadGateway.java:408-435` — operational_report 基 CTE 跨租户 UNION 扫描四表 90 天，外层才收窄 tenant，多租户下可能慢。

## 3. 逻辑正确性判读

### 3.1 状态机
本批残差行未涉及状态机。`ErrandLifecycleService.acceptOwnOrder`（424-429 行）委托 `accept()`，当日接单量在 `acceptInTx` 持锁事务内统计，注释明确，无问题。

### 3.2 并发/幂等/事务
残差行未涉及。`JooqAdminReadGateway` 全部为只读查询，无写入路径，无事务边界问题。

### 3.3 金额账务
- 列表/导出路径金额列统一声明为 `Long`（minor）：order.amount_minor（285 行）、payment.amount_minor（335 行）、ledger.amount_minor（348 行）、withdrawal.amount_minor（396 行），符合 long minor 约定。
- **F_FEE（105 行）声明为 `BigDecimal`**，与 minor 约定矛盾，且未被引用（见 GAP5-P3-001）。
- `sumAmount`（796-800 行）用 `Number.longValue()` 取 MySQL SUM(DECIMAL)，不当 BigDecimal 强转，正确。
- `overviewMetrics` GMV 口径见 GAP5-P2-001。

### 3.4 租户与越权
- `tenantPredicate`（911-913 行）：`spec.tenantId().in(scope.tenantFilter())`，SQL 层收窄，正确。
- `inTenant`（764-766 行）：同口径，用于统计/序列查询。
- ACCOUNT_VERIFICATION 子查询（135-139 行）：`sv.tenant_id = account.home_school_id`，与主表 scope 一致。
- 角色子查询（301-305 行）：`m.tenant_id = account.home_school_id AND m.revoked_at IS NULL`，正确。
- **operational_report 基 CTE（408-416 行）无 tenant 谓词下推**，外层才过滤，见 GAP5-P2-003。

### 3.5 失败态与降级
- `filterPredicate`（825-882 行）：subject 无可筛事实时抛 `VALIDATION_FAILED` 而非静默返回空集，正确。
- `timeWindow`（915-931 行）：无 created_at 列的 subject 不接受时间窗统计，抛错，正确。
- `likeEscape`（898-908 行）：转义 `\ % _`，防止 LIKE 注入，正确。

### 3.6 契约一致性
残差行未涉及 DTO 变更。

### 3.7 可观测性
残差行未涉及。

### 3.8 测试质量
- `JooqAdminReadGatewayTest`（370-378 行）断言 SQL 中表出现次数（secondhand_listing 1 次、secondhand_order 3 次、errand_order 4 次），防止意外多表 JOIN，是好测试。
- `V2CampusControllerTest`（505-513 行）：feedback 未认证返回 401 + `TENANT_CONTEXT_MISSING`，验证 `verifyNoInteractions(operations)`，正确。
- `feed/index.weapp.spec.ts`（266-274 行）：海报生成失败时 toast 提示且不调 canvas 保存，正确。

### 3.9 分页排序稳定性
- 列表 `fetch`（802-814 行）：`ORDER BY id`（UUIDv7 时间序）+ `id > cursor` 键集分页，无 offset，稳定。
- operational_report 合成 id（417 行）：`unix_timestamp(day) << 32` 编码日戳，外层 tenant 过滤后同租户内每日唯一，键集分页成立。

## 4. 功能完备性缺口

| # | 缺口 | 工作量 | 上线前必须 |
|---|------|--------|-----------|
| 1 | GMV 口径需 PM 拍板（毛额/净额） | 0.5 人日（改 SQL 或加文案） | 否（先确认口径） |
| 2 | MySQL session 时区需确认为 UTC 或与业务日一致 | 0.5 人日（配置验证） | 否（数据正确但不阻断） |
| 3 | operational_report CTE 租户下推优化 | 1-2 人日 | 否（数据量上来后再优化） |

## 5. findings 明细

### GAP5-P2-001 GMV 为毛额未扣退款
- 位置：`server-v2/feige-infrastructure/.../JooqAdminReadGateway.java:515-520`
- 问题：`gmvAmountMinor` 对 ORDERS 表 `payment_state=PAID` 求和，不扣 `refund_order`；退款额 `refundAmountMinor` 单独列出。operational_report（429-434 行）同口径。
- 影响：运营若将 GMV 理解为净成交额会虚高。
- 建议：PM 确认口径；毛额则前端标注"未扣退款"，净额则在 SQL 中扣减。
- 处置：B（需 PM 拍板）

### GAP5-P2-002 日报时区不一致
- 位置：`JooqAdminReadGateway.java:409-416,648`
- 问题：`DATE(created_at)` / `CURDATE()` / `DATE_FORMAT(issued,'%Y-%m-%d')` 用 MySQL session 时区切日；`window()` 用 `ZoneOffset.UTC` 过滤。
- 影响：session 非 UTC 时日报与时间窗错位。
- 建议：确认真库 `time_zone`；若 UTC 则统一，若 +08:00 则窗口也用上海时区。
- 处置：C（需真库环境验证）

### GAP5-P3-001 F_FEE 类型错误且未使用
- 位置：`JooqAdminReadGateway.java:105`
- 问题：`Field<BigDecimal> F_FEE = field("fee_minor", BigDecimal.class)`，minor 金额应为 Long；且未被引用。
- 影响：死代码类型误导。
- 建议：删除或改为 `Field<Long>` 并在 activity projection 复用。
- 处置：A（可直接修）

### GAP5-P2-003 operational_report 跨租户扫描
- 位置：`JooqAdminReadGateway.java:408-435`
- 问题：基 CTE UNION 四表 90 天全部租户数据，外层才 `op.tenant_id IN(...)`。
- 影响：多租户下报表慢，需 EXPLAIN 验证。
- 建议：在 CTE 各分支下推 tenant 谓词。
- 处置：C（需真库验证）

## 6. 覆盖账本摘要

13 文件全部完整读至末行，无异常。详见 `GAP5-b5-ledger.csv`。残差 15 行均为闭合括号、CSS 结束标签或配置单行，无实质代码。

## 7. 旧结论复核

本批为补读批次，未涉及旧报告结论复核。

## 8. 死代码与半成品清单

- `F_FEE`（JooqAdminReadGateway.java:105）：声明未使用，见 GAP5-P3-001。

## 9. 本次审不出结论的问题

- MySQL session 时区配置（需真库 `SELECT @@session.time_zone`）。
- operational_report 在真实数据量下的执行计划（需 EXPLAIN）。
- GMV 口径需 PM 业务决策。

## 10. 自检

抽 3 条 finding 回读核对：
1. **GAP5-P2-001**：回读 515-520 行，确认 `gmvAmountMinor` 调用 `sumAmount(ORDERS, ...payment_state=PAID...)`，`refundAmountMinor` 从 `refund_order` 单独求和。行号正确。
2. **GAP5-P2-002**：回读 409 行 `date(created_at)`、648 行 `date_format(issued, ...)`，确认均未指定时区；776 行 `LocalDateTime.ofInstant(from, ZoneOffset.UTC)` 确认窗口用 UTC。行号正确。
3. **GAP5-P3-001**：回读 105 行 `F_FEE` 声明为 `BigDecimal`，grep 确认全文无 `F_FEE` 引用（activity 在 252 行用 `field(name("fee_minor"), Long.class)` 内联）。行号正确。

ledger 与清单比对：13 文件全部覆盖，read_to_line = 磁盘实测末行。无"读目录当读文件"。

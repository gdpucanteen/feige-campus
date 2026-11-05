# PMX-P0-05 证据：跨校资金红冲

- 日期：2026-11-03
- 工作树基线：`0ff6a057`（main，含其他并行会话未提交改动；本卡改动文件见下）
- 环境：Windows + JDK 21 + Maven；单测无 Docker；IT 用 Testcontainers MySQL（本机 Docker 29.8.0）
- 迁移版本：V141（本卡无新迁移；复用既有 `compensation_case` 主体绑定）

## 改动文件

- `ReconciliationApplicationService.reverseAsCompensationInTx`：
  1) `posting.tenantId == case.tenantId`（跨校拒绝，`TENANT_MISMATCH`）；
  2) 原分录每一腿 `sourceId == case.subjectId`（事件必须属于该工单差异主体，否则 `CONFLICT`）；
  3) 红冲成功后同事务认领并结单（`OPEN→IN_REVIEW→RESOLVED`），终态工单再冲 `CONFLICT`；
  4) 红冲原因必填。
- 新增 `originalEventsOfCase` + `LedgerRepository.findEntriesBySource`（Jooq/内存实现）：
  管理端红冲候选只返回“工单差异主体在本校账本里真实落过的业务事件”。
- 契约/前端：新增 `GET /api/v2/admin/funds/compensation-cases/{id}/original-events`；
  补偿工单页的红冲改为“候选事件下拉选择 + 原因”，不再自由输入事件 ID；无候选直接拒绝。
- 测试：`ReconciliationTest` 新增跨校/无关事件/候选集/终态四类断言；`MoneyLedgerVerticalSliceIT`
  新增 `findEntriesBySource` 租户收窄真库断言；admin `compensation-cases.spec.ts` 新增红冲选择流。

## 读数

单测：`mvn -B -ntp -pl feige-money -am -Dtest=ReconciliationTest -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true test`
→ `Tests run: 11, Failures: 0, Errors: 0, Skipped: 0`（BUILD SUCCESS）

模块全量：`mvn -B -ntp -pl feige-money -am -Djacoco.skip=true test`
→ `Tests run: 134, Failures: 0, Errors: 0, Skipped: 0`

真库 IT：`mvn -B -ntp -pl feige-bootstrap -am -Pintegration -Dtest='MoneyLedgerVerticalSliceIT,SettlementChannelAcceptanceIT' -Dsurefire.failIfNoSpecifiedTests=false -Dv2.coverage.module.skip=true test`
→ `Tests run: 9, Failures: 0, Errors: 0, Skipped: 0`（含候选事件按租户收窄）

契约：`pnpm -C packages/api-contract test` → 202/202；`check-contract-sync` → 通过
（出参值域闸把 `sourceType` 接到 `AdminFundsLedgerEntry.sourceType` 词表）。
前端：`pnpm -C apps/admin type-check` 通过；`vitest run compensation-cases.spec.ts withdrawals.spec.ts` → 16/16。

## 验收对照

- 跨校事件无法红冲：`posting.tenantId != case.tenantId` 拒绝（单测）。
- 同一工单不能被反复消费：红冲即结单，二次红冲 `CONFLICT`（单测）。
- 红冲后工单状态可见：工单状态 `RESOLVED`，审计 `COMPENSATION_REVERSAL_POSTED` 同事务。
- 管理端只从工单详情带出原事件：候选接口 + 下拉选择；服务端双校验仍为最终闸门。

## 未验证 / 边界

- Finance Ops 与 Security 对“原事件归属”口径的签字未完成（资金/安全项按执行文档需签字）。
- 历史工单若差异主体在账本中无可对应来源事件，红冲将无候选（fail-closed，需人工补绑/走赔付，不默认放行）。
- 未做跨校真实双租户 HTTP E2E（单测覆盖应用层租户断言；管理端控制器已有既有租户收窄测试）。

## 回滚

无新迁移；回退代码即可。已发生的红冲分录不可删除（只能再红冲）。

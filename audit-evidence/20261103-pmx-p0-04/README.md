# PMX-P0-04 证据：真实出款双出

- 日期：2026-11-03
- 工作树基线：`0ff6a057`（main，含其他并行会话未提交改动；本卡改动文件见下）
- 环境：Windows + JDK 21 + Maven；单测无 Docker；IT 用 Testcontainers MySQL（本机 Docker 29.8.0）
- 迁移版本：`V141__settlement_channel_acceptance.sql`（回滚 `U141`）

## 改动文件

- `server-v2/feige-bootstrap/src/main/resources/db/migration/V141__settlement_channel_acceptance.sql`
  `settlement_record.channel_ref / channel_accepted_at`
- `server-v2/feige-money/src/main/java/com/feige/v2/money/domain/settlement/SettlementRecord.java`
  新增状态 `PAYOUT_ACCEPTED` / `STUCK`、受理事实字段与 `acceptedByChannel/stuck` 迁移。
- `WalletApplicationService`：
  - 渠道受理先落库（状态 + 渠道单号 + 受理时刻），受理后重复放款不再外呼；
  - `rejectWithdrawal` 仅“未受理的 PENDING”；
  - 对账超时且渠道已受理 → `STUCK` + `SETTLEMENT_STUCK` 补偿工单，冻结不动；
  - 同步成功但账本失败 → 不解冻，转 `STUCK` + 补偿工单；
  - 新增 `confirmPayoutSucceeded`（落 SETTLED）/ `confirmPayoutFailed`（唯一解冻出口）。
- `SettlementApplicationService`：`settlePendingOnly` 放行 `PENDING/PAYOUT_ACCEPTED/STUCK`。
- `JooqSettlementRepository`：新列读写。
- `CompensationKind` + `AdminStateVocabulary`/contract：`SETTLEMENT_STUCK`、新状态词表。
- 契约与前端：`AdminWithdrawalState` 增两态、队列行/回执增渠道事实；新增
  `POST /api/v2/admin/withdrawals/{id}/payout-succeeded|payout-failed`；
  管理端提现队列增加“已受理待对账/待人工核实”状态、受理单号/时刻列与“确认到账/确认失败”动作，受理后不再出现“驳回”。
- 测试：新增/重写 `WithdrawalPayoutReconcileTest`（9 例）、更新 `WithdrawalMerchantOrderStabilityTest`、
  新增 `SettlementChannelAcceptanceIT`（2 例）；admin `withdrawals.spec.ts` 12 例。

## 读数

改前（旧逻辑）针对性红测：`WithdrawalPayoutReconcileTest` 旧版 6 例中 5 例按预期失败/报错，证明
“受理后仍 PENDING 可驳回、超时解冻、同号重复外呼”三条旧路径真实存在（见会话记录；旧测试文件已被替换）。

修复后单测：
`mvn -B -ntp -pl feige-money -am -Dtest='WithdrawalPayoutReconcileTest,WithdrawalPayoutFailClosedTest,WithdrawalMerchantOrderStabilityTest,WithdrawalAdminQueueTest,ReconciliationTest,TenantScopedReadTest,TicketScopedSettlementTest' -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true test`
→ `Tests run: 42, Failures: 0, Errors: 0, Skipped: 0`

模块全量：`mvn -B -ntp -pl feige-money -am -Djacoco.skip=true test`
→ `Tests run: 134, Failures: 0, Errors: 0, Skipped: 0`（BUILD SUCCESS）

真库 IT：`mvn -B -ntp -pl feige-bootstrap -am -Pintegration -Dtest=SettlementChannelAcceptanceIT -Dsurefire.failIfNoSpecifiedTests=false -Dv2.coverage.module.skip=true test`
→ `Tests run: 2, Failures: 0, Errors: 0, Skipped: 0`
（`PAYOUT_ACCEPTED/channel_ref/channel_accepted_at` 与 `STUCK` 真库往返；队列按新状态可筛）

契约：`pnpm -C packages/api-contract test` → 15 文件 / 202 用例全绿；`node scripts/v2/check-contract-sync.mjs` → 通过。
迁移/目录门禁：`node scripts/v2/check-v2-migrations.mjs`、`node scripts/v2/check-schema-catalog.mjs` → 通过
（141 迁移 / 141 回滚 / V141 连续；160 表 / 孤儿 0）。
前端：`pnpm -C apps/admin type-check` 通过；`vitest run withdrawals.spec.ts` → 12/12。

## 验收对照

- 渠道已受理/已打款时余额绝不解冻：单测 + 真库状态机覆盖；解冻只剩 `confirmPayoutFailed`。
- 冻结唯一出口：渠道同步失败→`confirmPayoutFailed`；账本失败→`STUCK`（冻结）；渠道成功→`SETTLED`。
- 补偿工单可追踪：`SETTLEMENT_STUCK` 工单进现有资金补偿工单页（同单去重）。

## 未验证（不得写成通过）

- E3：微信商家转账沙箱真实受理/回调**未跑**（无沙箱商户材料）；当前仅进程内渠道替身。
- 双副本 durable job 竞争未实测。
- D1 自助提现关闭/隐藏入口属 P1-14；D3 资金 MFA 属 P1-05（新端点需同批补 MFA 闸）。

## 回滚

代码可回退；已产生 `channel_accepted_at` 非空在途数据时禁止直接 `U141`（先保留冻结与补偿工单，人工收敛）。

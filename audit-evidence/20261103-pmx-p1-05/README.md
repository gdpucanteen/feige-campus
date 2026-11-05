# PMX-P1-05 证据：强制退款/提现放款 MFA

- 日期：2026-11-03
- 基线：`0ff6a057`（main，含并行会话未提交改动）
- 依赖决策：D3=强制

## 改动

- `HighRiskAction` 新增 `WITHDRAWAL_PAYOUT` / `WITHDRAWAL_REJECT` / `ORDER_FUNDS_ACTION`。
- `V2AdminOrderController`：所有订单资金强操作先 `adminMfa.requireSecondFactor(..., ORDER_FUNDS_ACTION, X-MFA-Code)`，
  再走审批单消费（审批 + 二次因子双闸，顺序固定）。
- `V2AdminWithdrawalController`：complete/reject/payout-succeeded/payout-failed 四个资金动作
  全部先过 `WITHDRAWAL_PAYOUT`/`WITHDRAWAL_REJECT`；缺码/未绑定 403 且钱包服务一次不被调用。
- 管理端：提现队列页顶部 MFA 输入（所有裁决共用）；订单强操作弹窗新增 MFA 字段；
  API 统一经 `X-MFA-Code` 头发送，不落请求体/日志。i18n 四语言同步。

## 读数

- `mvn -B -ntp -pl feige-web -am -Dtest='V2AdminWithdrawalControllerMfaTest,V2AdminOrderControllerTest' ...`
  → `Tests run: 24, Failures: 0, Errors: 0, Skipped: 0`（提现 3 + 订单 21）
- 前端：`pnpm -C apps/admin type-check` 通过；`vitest withdrawals.spec.ts orders/index.spec.ts` → 42/42
- i18n 八道门禁通过（四语言 key 一致、插值一致）。

## 未验证

- 真实 TOTP 端到端（绑定→错码锁定→正确码放行）未在浏览器/真机实测；
  门禁语义由 `AdminMfaService` 既有单测（含锁定与审计）覆盖，本卡验证的是接线与顺序。
- 双人审批 + MFA 的完整 HTTP E2E 未跑（控制器层已有审批执行与 MFA 顺序单测）。

## 回滚

纯代码改动；回退控制器门禁调用即可（不涉及迁移/数据）。

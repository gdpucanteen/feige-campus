# PMX-P1-14 证据：自助提现 capability 与 POST

- 日期：2026-11-03
- 基线：`0ff6a057`（main）
- 决策：D1=关闭并隐藏入口（首发）

## 改动

- `GET /api/v2/withdrawals/capability` 恒返回 `enabled=false, reason=SELF_WITHDRAWAL_DISABLED`
  （即便出款渠道已配置）；契约描述同步为 D1 口径。
- `POST /api/v2/withdrawals` 仍在冻结/建单前 fail-closed 503，文案改为“自助提现首发暂未开放，
  请联系管理员后台人工处理”。
- 钱包页：capability=false 时**不渲染提现申请入口**（只保留提现记录），并展示“暂不可用”文案；
  提现页直达时 CTA 禁用 + 同样文案。四语言 i18n 同步。

## 读数

- `mvn -B -ntp -pl feige-web -am -Dtest=V2WithdrawalControllerTest ...`
  → `Tests run: 12, Failures: 0, Errors: 0, Skipped: 0`（含 capability 恒 false 与 POST 503）
- `vitest wallet/index.spec.ts wallet-withdraw/index.spec.ts` → 40/40
- i18n 门禁通过。

## 未验证

- 真机入口隐藏未截图（DOM 层已断言只剩一个入口）。

## 回滚

纯代码/文案；重新放开时把 capability 改回按渠道配置并恢复钱包入口即可。

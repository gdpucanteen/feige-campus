# PMX-P1-12 证据：举报结果通知没有结论（复核，无新改动）

- 日期：2026-11-03
- 结论：**HEAD 已实现并通过测试**，本卡无需再改代码。

## 现状（HEAD `0ff6a057`）

- `ReportApplicationService.notifyReporterOutcome`：裁决落定后向举报人发 SYSTEM 通知，
  `eventId` 用 `ReportOutcomeEvent`（`report-outcome:<reportId>`）保证一次裁决只扇一条；
  通知携带 `route=/v2/pages/reports/index`（举报结果页），不复制治理结论文本。
- `NotificationApplicationService`：读路径按 `ReportOutcomeEvent` 反解 reportId，
  经 `ReportOutcomeQueryPort` 批量回读 `UPHELD/REJECTED + 理由`，在通知视图里下发 outcome。
- 小程序 `/v2/pages/reports/index`：列表展示状态（成立/驳回/处理中）与 `decisionReason`。
- 通知目标类型无 LISTING/COURSE 槽位时显式不发（不伪造落点）。

## 读数

`mvn -B -ntp -pl feige-social -am -Dtest=ReportOutcomeNotificationTest -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true test`
→ `Tests run: 10, Failures: 0, Errors: 0, Skipped: 0`（BUILD SUCCESS）

## 未验证

- 真机通知跳转未实点（路由与字段由单测与契约覆盖）。

## 回滚

不适用（无新改动）。

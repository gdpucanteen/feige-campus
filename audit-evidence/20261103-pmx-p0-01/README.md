# PMX-P0-01 证据：定时发布帖编辑后绕过重审

- 日期：2026-11-03
- 工作树基线：`0ff6a057`（main，含其他并行会话未提交改动；本卡改动文件见下）
- 环境：Windows + JDK 21 + Maven；单测无 Docker；IT 用 Testcontainers MySQL（本机 Docker 29.8.0）
- 迁移版本：V141（本卡无迁移；该号由同批 P0-04 占用）

## 改动文件

- `server-v2/feige-content/src/main/java/com/feige/v2/content/domain/Content.java`
  - `editContent`：`requiresReview && UNDER_REVIEW && review != null`（定时过审持有）时清空
    `review`、`publishAt`、`machineDecision/machineScannedAt/machineReason`，重置
    `submittedAt/reviewDueAt`；`publishIfDue` 原有防御（review 空/未批准/publishAt 空一律跳过）保留。
- 新增 `ContentScheduledEditReviewTest`（5 例）与 `ContentScheduledPublishIT`（2 例）。

## 复现旧 bug（改前读数）

命令：`mvn -B -ntp -pl feige-content -am -Dtest=ContentScheduledEditReviewTest -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true test`
结果（改前）：`Tests run: 5, Failures: 2` ——
`editingApprovedScheduledContentClearsApprovalAndSchedule`、`riskyEditAfterApprovalCannotPublishAtDueTime`
均因旧 `APPROVED` 结论仍在（`expected: null but was: ReviewRecord[... APPROVED ...]`）失败。

## 修复后读数

命令：`mvn -B -ntp -pl feige-content -am -Dtest=ContentScheduledEditReviewTest -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true test`
结果：`Tests run: 5, Failures: 0, Errors: 0, Skipped: 0`（BUILD SUCCESS）

模块回归：`mvn -B -ntp -pl feige-content -am -Djacoco.skip=true test`
结果：`Tests run: 187, Failures: 0, Errors: 0, Skipped: 0`

真库 IT：`mvn -B -ntp -pl feige-bootstrap -am -Pintegration -Dtest=ContentScheduledPublishIT -Dsurefire.failIfNoSpecifiedTests=false -Dv2.coverage.module.skip=true test`
结果：`Tests run: 2, Failures: 0, Errors: 0, Skipped: 0`
- 编辑过审定时帖后物理列 `review_outcome / publish_at / machine_decision` 均 NULL，到期扫描不返回；
- 重审通过后按原 `scheduled_at` 重新持有，到点发布新正文。

## 已知边界

- 机审 PASS 自动重新过审并按原时间排期仍属产品口径（执行文档 P0-01 风险项）；若产品要求“编辑一律人工重审”，去掉 `applyMachineOutcome` 的 PASS 自动 approve 分支即可（无迁移）。
- 并发编辑与调度扫描的竞争以既有 CAS/状态机为准（本卡未新增锁）。

## 回滚

无迁移；回退代码即可。

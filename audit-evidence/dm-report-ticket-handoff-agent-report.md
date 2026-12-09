# 私信举报转客服工单实施报告

当前验收复核于 2026-12-09。下文保留首次实现与定向验收记录，当前本地闭环包含真实 HTTP/MySQL/Redis 端到端与 12 请求并发复用工单回归，详见末节。目标环境发布仍为 no-go。

## 本轮交付

- 新增 `POST /api/v2/reports/{reportId}/feedback`，只接受签名用户本人、当前学校内的 `DIRECT_MESSAGE` 举报。其他类型和跨用户/跨校举报统一按 404 处理。
- 工单以 `ABUSE` 分类创建，正文仅记录举报编号，不复制私信正文或附件。服务端在同一事务内创建工单并复用 V223 的不可变一对一工单—举报关联。客服后续仍须从具体工单入口填写查看理由，查看单条消息仍由既有敏感操作审计记录。
- 幂等键按账号和举报编号进行作用域化。服务端以举报编号和账号生成稳定的工单业务幂等键，关联写入通过唯一键竞争及已有相同关联回读处理重放，串行重放与使用不同 HTTP 幂等键的并发提交均复用同一工单。
- 「我的举报」页面仅在私信举报记录显示联系客服跟进操作，并显示已创建工单编号。交互有提交中、失败提示及重复点击保护。
- OpenAPI、生成的 TypeScript schema、小程序 API 和四种语言文案已同步。

## 变更文件

- `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/content/V2ReportSupportController.java`
- `server-v2/feige-social/src/main/java/com/feige/v2/social/application/ReportApplicationService.java`
- `server-v2/feige-social/src/main/java/com/feige/v2/social/application/DirectMessageFeedbackEvidenceService.java`
- `server-v2/feige-social/src/main/java/com/feige/v2/social/port/DirectMessageFeedbackEvidencePort.java`
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/social/JooqDirectMessageFeedbackEvidenceRepository.java`
- 对应 Web、Infrastructure 测试文件
- `apps/mini-program/src/v2/pages/reports/index.vue` 及测试
- `apps/mini-program/src/v2/services/api/content.ts` 及测试
- `packages/api-contract/openapi.yaml`、生成类型及四语 i18n 源文件

## 验证

- Web：`mvn -B -ntp -pl feige-web -am -Dtest=V2ReportSupportControllerTest -Dsurefire.failIfNoSpecifiedTests=false test`，BUILD SUCCESS，4 项通过，0 失败/错误/跳过。
- 社交与仓储：`mvn -B -ntp -pl feige-infrastructure -am -Dtest=JooqDirectMessageFeedbackEvidenceRepositoryTest,DirectMessageFeedbackEvidenceServiceTest -Dsurefire.failIfNoSpecifiedTests=false test`，BUILD SUCCESS。社交证据服务 4 项通过，私信举报关联仓储 SQL 测试 3 项通过，0 失败/错误/跳过。
- Mini 页面与 API：`pnpm exec vitest run --coverage.enabled=false src/v2/pages/reports/index.spec.ts src/v2/services/api/content.spec.ts`，2 个文件、72 项通过。
- `pnpm --filter @feige/mini-program type-check`，退出码 0。
- `pnpm --filter @feige/i18n verify-all`，通过。
- `node scripts/v2/check-contract-sync.mjs`，642 个操作、527 条路径，未登记差异 0。
- `node scripts/v2/check-i18n-keys.mjs`，通过。
- `node scripts/v2/check-v2-migrations.mjs`，通过。此功能复用 V223 既有存储，无新增迁移。
- `git diff --check`，退出码 0，仅有工作区现存的换行符提示。

## 首次实现时的待验收记录

本节保留首次交付时点的范围，首条 Docker-backed 待验项已由后续端到端补充验收与并发复验关闭。

- 首次交付时尚缺新增 Controller 的 Docker-backed HTTP/数据库端到端证据，当时 Web 权限由 MockMvc、关联持久化由 V223 服务和 SQL 仓储测试覆盖。后续已新增并通过 `V2DirectMessageReportSupportTicketIT`，其定向命令跳过模块覆盖率闸。
- 本地 staging/production 用户角色走查、真实通知送达和生产审计留存检索仍属外部环境验收。
- 真实支付、退款、出款和渠道账单保持 `DEFERRED_BY_OWNER`，与本项客服工单功能无关。

## Docker-backed 端到端补充验收

本节描述首次串行端到端通过时的测试过程。后续并发提交复现的产品 409 及修复证据见末节。

- 新增 `V2DirectMessageReportSupportTicketIT`，通过真实 Spring HTTP + MySQL + Redis 覆盖收到的同校私信举报、同校他人/跨校他人/本人非私信举报的 404、本人创建客服工单、使用不同 HTTP 幂等键重复提交仍返回同一工单、数据库中工单与举报仅有一条关联、工单类型为 `ABUSE` 且正文仅含举报编号。管理员取证先通过 PC RBAC API 建立仅含 `feedback.manage` 与 `users.dm-view` 的最小权限角色；通过案件证据端点读取单条消息，按响应 `auditLogId` 核对 `DM_CHAT_VIEW`、工单目标及理由已记录并去除首尾空白；具有相同权限的外校客服仍收到 404。
- 最终定向命令：`mvn -B -ntp -Pintegration -pl feige-bootstrap -am -Dtest=V2DirectMessageReportSupportTicketIT -Dsurefire.failIfNoSpecifiedTests=false -Dv2.coverage.module.skip=true test`。退出码 0，Maven `BUILD SUCCESS`。Surefire 报告 `server-v2/feige-bootstrap/target/surefire-reports/com.feige.v2.bootstrap.e2e.V2DirectMessageReportSupportTicketIT.txt` 显示 1 test、0 failures、0 errors、0 skipped。该定向命令显式跳过模块 JaCoCo coverage-check，因此不构成全量覆盖率验收。
- 前几轮失败均由测试断言/夹具授权修正：第一轮把无 `users.dm-view` 的 SCHOOL_ADMIN 误当作有权限客服，预期 404 实得 403；后续最小权限客服角色通过有效权限断言后访问成功。随后按 `auditLogId` 查询真实审计行修正理由精确文本断言，并给外校客服配置相同的最小权限来验证跨校 404。最终轮全部通过，无产品代码权限放宽。
- Testcontainers 在最终 Maven 进程退出时由 Ryuk 清理。工作区 Docker 当前其他全量 IT 快照仍由其自己的任务管理，本测试未对其容器执行清理操作。

## 2026-12-09 并发去重复验与当前边界

- 同一举报使用 12 个不同 HTTP 幂等键同步提交，红色回归先复现响应 409。生产路径随后在举报转工单事务内按举报编号和账号生成稳定业务幂等键，复用唯一工单并安全回读并发产生的相同关联。绿色 `V2DirectMessageReportSupportTicketIT` 验证 12 个请求全部 201、返回同一非空 `feedbackId`，`feedback_ticket` 只增加一行，`feedback_ticket_dm_report_link` 只增加一行。[红色日志](20261209-secondhand-dm-support-concurrency-red.log) · [绿色日志](20261209-secondhand-dm-support-concurrency-green.log)
- 最新定向命令沿用上节 Maven 参数。绿色日志记录 `BUILD SUCCESS`，1 test、0 failures、0 errors、0 skipped。当前测试同时保留本人同校举报、串行重放、他人及非私信拒绝、跨校同权限客服拒绝和单条证据审计断言。该命令显式跳过模块 JaCoCo coverage-check。
- V290 的 85/86 分片已完成，共 171 类、829 项、0 failures/errors/skipped，同字节码合并 JaCoCo 原 55% 门槛通过。分片使用独立源码快照，新增举报工单 IT 以及本轮并发修复按当前源码定向验收登记。汇总文件中的 172 类/830 项是当时源码清单与报告的汇总记录，后续生产源码变更的验收范围由各自专项说明。[全量快照记录](20261209-secondhand-v290-full-integration-aggregate.log)
- staging/production 真实用户与客服角色走查、真实通知送达、生产审计留存检索、多副本和目标环境恢复仍待外部验收。真实支付、退款、出款和渠道账单按负责人决定为 `DEFERRED_BY_OWNER`。整份执行文档的外部验收与发布闭环仍在进行中。

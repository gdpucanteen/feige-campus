# B5-platform 静态审查报告（L1 逐行）

- 切片：`server-v2/feige-platform`（main 138 文件 / test 41 文件）
- 口径：四条业务线（二手闲置 + 跑腿 + 论坛社区 + 会员与付费）同时上线，P0 取最严；只读、V1 出范围、死代码单列、证据精确到 file:line。
- 模块性质：六边形「领域 + 端口」层。本模块**不含任何 JOOQ SQL 实现**（Glob 确认无 `Jooq*Repository`），SQL 正确性与跨租户隔离谓词在 infra 适配器模块，不在本切片代码内。

## 1. 包结构与承载能力

| 包 | 承载能力 |
|---|---|
| `operation/` | 配置中心（ForumSettingsService/Registry/Store）、导航配置（NavConfigService）、客服联系方式（PlatformContactConfigService）、活动与报名（Activity*/ActivitySignup*）、板块（Board*）、公告、协议（Agreement*）、审核留痕（AdminAuditService）、审批中心（Approval*）、管理查询与导出（AdminQueryService/AdminExportJobWorker/XlsxArtifactWriter）、客户端错误上报（ClientErrorReportService）、低代码页面发布（PagePublisher/PageModel） |
| `moderation/` | 审核队列条目与结论状态机（ModerationApplicationService/ModerationItem/ModerationOutcome） |
| `notification/` | 通知投递应用服务（含渠道降级/重试/未配置显式失败）、平台收件箱（PlatformNotificationInboxService） |
| `push/` | 管理端批量推送任务与 worker（AdminPush*） |
| `media/` | 媒体受理/配额/魔数嗅探/病毒扫描/机审/签名 URL/回收/审核回写（MediaApplicationService 等 11 文件） |
| `event/` | Outbox 发布、Inbox 消费模板、死信重放、事件重放、状态机与重试策略 |
| `jobs/` | 持久化任务 Runner 与 DurableJob 聚合 |
| `rating/` | 课程评分与题库访问（RatingApplicationService/RatingAggregate） |
| `schedule/` | 课表/课程/教师/周次（ScheduleApplicationService） |
| `search/` | 搜索应用服务 + PolicyFilter 下推 + 热词 |
| `ai/` | AI 回合/RAG 引用授权/token 计费与失败自动回补 |
| `lowcode/` | Page Schema v3 发布前 fail-closed 预检 |
| `port/` | 全部出向端口接口（仓储/网关），不含 SQL |

## 2. 配置与开关

- **默认值与生效范围**：`ForumSettingRegistry` 集中登记 60+ 键，每键带 type/min/max/默认值（`ForumSettingRegistry.java:180-237`）。档位类开关默认全部 = 1（开）：`IDENTITY_LOGIN_ENABLED`、`CONTENT_POSTING_ENABLED`、`SOCIAL_COMMENTING_ENABLED`、`COMMERCE_SECONDHAND_PUBLISH_ENABLED`、`COMMERCE_SECONDHAND_ORDER_ENABLED`、`ERRAND_PUBLISH_ENABLED`、`ERRAND_ACCEPT_ENABLED`、`MONEY_WITHDRAWAL_ENABLED`。机审开关 `content.machineReviewEnabled` / `media.machineReviewEnabled` / `social.commentMachineReviewEnabled` 默认开。
- **未知键响亮拒绝**：`ForumSettingRegistry.validated()` 对未登记键抛 `VALIDATION_FAILED`（`ForumSettingRegistry.java:246-248`），不存在「配置写错就静默用旧值」路径。整数键类型闸门（`"20"` 字符串也收，`[1]` 拒绝），不产生 500。
- **缓存放量与更新一致性**：`ForumSettingsService` 60s TTL，CAS 保存后本实例立即失效缓存；多实例 60s 收敛（`ForumSettingsService.java`）。补丁保存以当前生效值为底合并，不重置未提交键（有回归测试 `updateKeepsUncommittedKeysInsteadOfResettingToDefaults`）。
- **跨线副作用**：`money.withdrawalEnabled` 同时影响二手余额提现与跑腿出款，默认开；关闭语义是「冻结/落账前拒绝，不冻结资金、不改账」（`ForumSettingRegistry.java:200-201`），口径清晰，未发现「一个开关拖垮多条线」的静默陷阱。
- **配置读失败降级**：`ForumSettingsService` 读失败回退缓存旧值；但 `NavConfigService` 与 `PlatformContactConfigService` 读失败静默回退默认/空且**无日志**——见 F-1、F-2（P3，非风控开关）。

## 3. 审核中心

- 队列：`ModerationApplicationService` 按 targetType 列出 OPEN 条目；媒体侧由 `MediaModerationApplicationService.decide()` 桥接「结案审核条目 → CAS 回写 media_object 状态」，决策先于回写（鉴权后才产生副作用），注释明确残留窗口且失败响亮。
- **结论触达**：`NotificationApplicationService` 对投递结果显式分类 `DELIVERED / DROPPED / RETRYING / DEFERRED`，渠道未配置走「不假装成功」路径（PUSH_CHANNEL_NOT_CONFIGURED 等）；机审 RISKY/ERROR/超限/未配置一律显式降级进人工队列（`MediaApplicationService.scanImageQuietly:641-675`），不静默放行。
- 状态机：协议文档 `DRAFT/OFFLINE→PUBLISHED→OFFLINE` 显式白名单迁移，并发抢跑回读最新态抛 409（`AgreementService:109-128`）。审批中心双人授权门槛 `money.dualApprovalThresholdMinor`，分级在申请创建时定格。
- **会员资质审核覆盖**：本模块审核队列 targetType 只见 `MEDIA`/内容类，未见会员资质/付费套餐审核 targetType——会员运营侧整体未见实现（见 §6）。

## 4. 通知/推送渠道

- 渠道未配置时不伪装成功：`MediaApplicationService` 机审端口 `port==null || !available()` 时 metrics 记 `unavailable` 并进人工队列（`MediaApplicationService.java:646-650`）；病毒扫描器不可用返回 null → 对象隔离 + 复检任务，绝不按干净放行（`:202-209`）。
- 推送任务 worker 走 DurableJob 持久化，失败重试有界；按本轮硬约束，生产短信/推送只验证单条测试、不做批量群发，标 C（未实测）。

## 5. 报表/统计口径

- 本模块无 SQL，统计谓词在 infra 适配器。应用层 `AdminQueryService.crossTenantStats` 只走 `CrossTenantReadGateway`（专用跨校读模型），且必须显式给学校集合（空集合拒绝返回全量，`AdminTenantScopeTest:emptySchoolSetIsNotAllSchools`）；未登记指标拒绝。金额走 `Money` 值对象（long minor 分），AI 计费 `SettlementCommand` 经 `verifySettlementReceipt` 逐字段核对 businessEventId/kind/aggregateId/amount/currency，DUPLICATE 从账本重读事实（`AiApplicationService:686-705`）。

## 6. 权限

- 平台运营操作双约束：角色（`requireAdmin`/`requireSameTenant`）+ 数据范围（`AdminReadGateway.TenantScoped`）。校级管理员被强制本校，请求跨校收窄抛 `TENANT_MISMATCH`；跨校统计必须 `PLATFORM_ADMIN` 且落 `CROSS_TENANT_READ` 审计行（`AdminTenantScopeTest` 多条断言）。敏感资金操作缺理由/缺审批引用响亮拒绝，IP 只留 /24 前缀。
- **会员与付费运营侧未见实现（grep 证据）**：`server-v2` 内 `package com.feige.v2.(membership|billing|subscription|payment.admin)` 命中 0；本模块仅 `AgreementDocument.KEY_MEMBERSHIP_AGREEMENT`（法律文档键）、`LowcodeSchemaPrecheck` 的 `membership` 路由白名单、`AdminAuditService.BALANCE_ADJUST`（当前无生产调用方，审批闸收敛为 false）。套餐/权益/会员订单/退款/开票口径在本切片无代码，状态机与账务判无可判——标 C，待会员模块落地后补审。

## 7. 测试质量

- 41 个测试文件，`@Disabled`/`@DisabledOn`/`assumeTrue`/`printStackTrace`/`System.out` grep 命中 0。
- 测试用内存 Fake（`V2PlatformTestFakes`/`TestDoubles`），非 mock 掉被测逻辑；断言真实（AssertJ `assertThat`/`assertThatThrownBy` 断言错误码与副作用）。样例 `AdminTenantScopeTest` 348 行覆盖租户收窄、跨校审计、导出脱敏登记、状态机 CAS、IP 掩码、审批闸目录一致性。
- 已实测：涉真钱验证（结算/提现/退款）本轮不做，标 C。

## 8. 发现汇总

P0/P1：无。
P2：无。
P3：F-1、F-2、F-3、F-4（详见 findings.csv）。
C（未实测）：生产短信/推送批量、真钱结算链路、会员付费模块。

## 9. 抽 3 条回读核对

1. F-1 `NavConfigService.java:153-156` catch 块——已回读原文：`} catch (RuntimeException failure) { // ... }`，空体无 log，确认。
2. F-3 `SearchApplicationService.java:269-271` `private void sanitized(...)`——已回读，全文无调用点，确认死代码。
3. 会员未见实现——`grep package ... membership|billing|subscription` 命中 0，确认。

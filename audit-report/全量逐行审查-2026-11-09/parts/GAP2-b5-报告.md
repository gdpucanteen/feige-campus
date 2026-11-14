# GAP2-b5 逐行审查报告

- reviewer: `GAP2@wave1`
- 范围: 清单 `_inventory/GAP2-b5.txt` 共 45 个文件，全部读至末行（read_to_line = EOF）
- 方式: L1 逐文件真读，证据到 file:line；未跑 git、未抽样
- 回读校验: 抽 F01/F02/F03 三条逐条二次 Read 确认

## 发现汇总

| id | 级别 | 位置 | 一句话 |
|----|------|------|--------|
| F01 | P2-A | EventReplayService.java:91-94 | 已 PUBLISHED 事件计入 republished 但未真正 transport.send()，重放结果虚报成功 |
| F02 | P2-B | dashboard/index.vue:695 | renderQueueChart 用 `??=` 而非 ensureChart，error→success 后环形图绑旧 DOM 不渲染 |
| F03 | P3-C | JooqAgreementDocumentRepository.java:82-92 | updateContent 无乐观锁 CAS，与同仓储 transitionStatus 的 expectedFrom 约定不一致 |

## 逐文件结论

### server-v2 后端

- **JooqApprovalRepository.java** (268): 审批单仓储。PENDING/APPROVED/EXECUTED/REJECTED/EXPIRED 状态机 + version CAS 完整；appendDecision 捕 duplicate key 返回 false 做幂等；expireStale 批量 bump version。无问题。
- **ImRetentionDestroyWorker.java** (79): IM 消息留存定时清理。按租户策略加载、批量删除、错误隔离。类无 `@Component`，可能由 JavaConfig 注册——未确认是否漏注册（P3 待核，未单列 finding）。
- **LoginAuditRetentionWorker.java** (101): 登录审计留存 purge。带 `@Component`，批循环 + MAX_ROWS_PER_ROUND 护栏。无问题。
- **MediaReclaimWorker.java** (97): 媒体回收两阶段（reclaim + orphan sweep）。同 ImRetention，无 `@Component`，待核注册。
- **MicrometerEventBusMetrics.java** (72): Micrometer 指标桥接实现。无问题。
- **JooqAnnouncementRepository.java** (196): 公告 CRUD + version CAS。无问题。
- **MoneyConvergenceSweeper.java** (76): 资金对账清扫。无问题。
- **JooqAiRecordStore.java** (463): AI usage/会话/消息/引用 jOOQ 实现。keyset 分页、CAS 迁移、payload hash 冲突检测齐全。无问题。
- **MoneyJobDispatcher.java** (219): 持久化任务分发器。无问题。
- **JooqAdSlotRepository.java** (140): 广告位 CRUD + version CAS + creative 加密。无问题。
- **JooqAdminReadGateway.java** (963): 管理端只读查询网关。全租户 scope 过滤、派生表聚合、operational_report 合成 ID 均合理；F_SCORE/F_CREDIT 声明 BigDecimal 对应 bigint 列是只读投影类型松弛，jOOQ 运行时正常。无 P0/P1。
- **JooqAdminPushTaskRepository.java** (197): 推送任务仓储。无问题。
- **JooqAdminPushTargetGateway.java** (114): 推送目标网关。无问题。
- **JooqAgreementDocumentRepository.java** (109): 见 F03。
- **JooqBoardAccessAdapter.java** (63): 板块读写适配器。无问题。
- **V2WebSocketConfiguration.java** (39): WS 配置 allowedOrigins("*") + subprotocol token，文档注释说明取舍。无问题。
- **V2Principal.java** (93): 认证主体，credentials 脱敏，setAuthenticated(false) 拒绝。无问题。
- **V2GatewayGateFilter.java** (126): 版本闸门 + write freeze，仅拦写方法，exemptPaths 前缀匹配。无问题。
- **EventReplayService.java** (116): 见 F01。
- **InboxConsumerTemplate.java** (180): Inbox 消费模板，CAS attemptsAtLoad、dead letter、payload hash 冲突检测齐全。无问题。
- **InboxEvent.java** (129): Inbox 事件状态机。markProcessed 幂等，retry() 仅 FAILED。无问题。
- **CallbackIpAllowlistFilter.java** (222): 回调 IP 白名单，fail-closed、路径规范化、CIDR 匹配。无问题。
- **InboxEventDispatcher.java** (114): 注册式派发。无问题。
- **AdminIpWhitelistFilter.java** (126): 管理端 IP 白名单，V88 DB 化 + requireConfigured=true fail-closed。无问题。
- **OutboxEvent.java** (221): Outbox 事件值对象。无问题。
- **OutboxPublisher.java** (126): Outbox 发布器。无问题。
- **OutboxState.java** (22): 状态枚举。无问题。
- **RetryPolicy.java** (38): 重试策略。无问题。
- **DurableJob.java** (204): 持久化任务值对象。无问题。
- **V2MediaController.java** (237): 媒体 REST。downloadUrl 显式 requireSameTenant；completeMedia/uploadMediaBytes 依赖服务层做租户校验。无问题。
- **ImageMetadataStripper.java** (179): PNG/WebP EXIF 剥离，fail-safe 设计。无问题。
- **V2RateLimitFilter.java** (215): 限流过滤器，匿名/已认证分桶。无问题。
- **EventBusMetrics.java** (39): 指标接口。无问题。
- **DeadLetterReplayService.java** (149): DLQ 重放，UUID 映射 canon() + version CAS。无问题。
- **AdminReviewNotificationHub.java** (260): SSE 审核通知 hub。无问题。
- **AiApplicationService.java** (945): AI 回合编排。扣费/回补幂等键三把（CHARGE/:REFUND/:OVERAGE）、RAG 双层授权（检索 PolicyFilter + 出口 decideBatch）、recoverStale 以账本为准、streamTurn 断流自动回补。设计严密，无问题。

### apps/admin 管理后台

- **dashboard/index.vue** (1474): 见 F02。其余：minor 整数金额运算、UTC 日界补零、大屏轮询/时钟/可见性治理、keep-alive 定时器清理均到位。
- **errand/zones.vue** (419): 跑腿区域管理。无问题。
- **errand/sla-tasks.vue** (442): SLA 任务队列。无问题。
- **settings/withdrawals.vue** (403): 提现审核。无问题。

### apps/mini-program 小程序

- **wallet/index.config.ts** (4): 页面配置。无问题。
- **withdrawals/index.config.ts** (4): 页面配置。无问题。
- **errand-order/index.config.ts** (5): 页面配置。无问题。
- **campus/index.config.ts** (3): 页面配置。无问题。
- **address-book/index.config.ts** (3): 页面配置。无问题。

## 回读校验

1. EventReplayService.java:91-94 二次 Read 确认：`republished.add(...)` 后 `continue`，确实未调用 transport.send()。
2. dashboard/index.vue:695 二次 Read 确认：`queueChart ??= echarts.init(...)`，无 ensureChart 调用。
3. JooqAgreementDocumentRepository.java:82-92 二次 Read 确认：WHERE 仅 DOC_KEY.eq(docKey)，无 version 条件。

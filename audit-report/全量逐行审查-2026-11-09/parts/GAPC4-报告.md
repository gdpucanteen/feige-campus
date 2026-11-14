# GAPC4 事件处理器/观测/基建补读 逐行审查报告（L1）
> 审查范围：server-v2 feige-bootstrap 事件处理器+观测+realtime，feige-bootstrap 测试，feige-commerce 测试补读段，feige-infrastructure JooqMoneyDurableJobRepository；45 文件 / 5,418 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 1 / P3 2；A 3 / B 0 / C 0
- 一句话判断：本切片为事件消费侧薄壳与基建测试，设计纪律良好（幂等/租约/降级/失败隔离均有显式实现），无阻断上线问题；缺 outbox 回收指标面一条。

## 2. 最致命的 3 条（带 file:line）
1. 无 P0/P1 级问题。
2. [GAPC4-P2-001] OutboxPurgeWorker.java:51-66 outbox 回收 worker 只打日志不发指标，回收停摆无告警面。
3. [GAPC4-P3-001] JooqMoneyDurableJobRepository.java:128-129 created_at/updated_at 写成 runAfter 而非实际入队时刻。

## 3. 逻辑正确性判读
### 状态机
- 本切片以事件消费与调度 worker 为主，不直接持有业务状态机。各 handler 均委托领域服务做状态迁移，自身只做路由与字段提取，职责边界清晰。
- TradePaymentEventHandler 按 bizType 路由到 SECONDHAND/ERRAND/VIP/ACTIVITY 四个消费者，其余 bizType 如实跳过不制造死信（line 159）。

### 并发/幂等/事务
- JooqMoneyDurableJobRepository.claimDue 使用 SELECT ... FOR UPDATE SKIP LOCKED + 条件 UPDATE 双保险（line 231-256），租约到期可被接管，设计正确。
- schedule() 撞唯一键时只复活 FAILED 状态行（line 140-157），READY/RUNNING/RETRY/SUCCEEDED 仍按幂等拒绝，语义正确。
- markFailed() 带 attempts 乐观锁谓词（line 214），防止并发双写。
- TradePaymentEventHandler ACTIVITY 自动退款走 unitOfWork.inTransaction（line 142-156），退款幂等键固定为 activity-auto-refund-<paymentId>，重投安全。

### 金额账务
- 本切片不直接做金额计算。TradePaymentEventHandler 传递 facts.paidAmount()（Money 值对象）给下游，不裸传 BigDecimal。VIP 分支取 .minor() 传 long（line 136），边界转换正确。

### 租户与越权
- 事件处理器均从 envelope 取 tenantId（EventPayloads.requireTenant），不读请求体。
- SocialNotificationEventHandler.scopedKeyOf 对幂等键四段做交叉校验（line 143-151），不一致即死信，防止错认操作者。

### 失败态与降级
- SearchIndexMirrorHandler 严格区分"配置上无后端"（UnavailableSearchAdapter，降级记账跳过）与"真适配器暂时不可达"（上抛重试）（line 174-183），避免把 ES 掉线吞成已处理。
- SecondhandCommentEncryptionBackfillWorker 单行失败落跳过表，不拖垮批内其余行（line 84-93）。
- PlatformJobDispatcher 单类失败降级为 ERROR 日志，不卡死整个队列（line 80-83）。

### 契约一致性
- 各 handler 对负载字段做封闭集校验（KNOWN_ACTIONS / KNOWN_STATUSES），外值即 VALIDATION_FAILED 死信，不静默处理。

### 可观测性
- MicrometerV2Metrics 实现完整，覆盖 WS 会话、外部调用、熔断器、durable job、outbox、ledger 等关键指标。
- LatencyWindow 用固定容量环形缓冲算真实 p99（line 250-276），不是 max 冒充 p99。
- **缺口**：OutboxPurgeWorker 无指标（见 findings）。

## 4. 功能完备性缺口
- 无阻断上线缺口。
- P2 级 1 条：outbox 回收指标缺失，建议上线前补齐（工作量 < 0.5 人日）。

## 5. findings 明细
### GAPC4-P2-001
- 位置：server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/OutboxPurgeWorker.java:51-66
- 问题：outbox 已投递事件回收 worker 只打 info/error 日志，不发任何 Micrometer 指标。回收停摆（调度器被禁用、表锁死、SQL 报错持续）时，outbox_event 表无界增长，但 Prometheus 侧无计数器/仪表盘可挂告警。
- 影响：磁盘与备份窗口膨胀无告警，运维发现时可能已到磁盘告急。
- 证据原文：`log.info("outbox 回收：清理 {} 条 {} 之前已投递的事件", total, cutoff);` —— 仅日志，无 meter。
- 建议：补 feige_v2_outbox_purged_total（counter，按批次累计）与 feige_v2_outbox_purge_failure_total（counter）。
- 处置：A

### GAPC4-P3-001
- 位置：server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqMoneyDurableJobRepository.java:128-129
- 问题：INSERT 时 created_at 与 updated_at 均写成 utc(job.runAfter())，而非 time.now()。若任务排程在未来（如延迟 1h 的退款），created_at 会显示为未来时间，调试与监控按"任务已存在多久"算时会出错。
- 影响：可观测性与排障体验问题，不影响功能正确性。
- 证据原文：`.set(CREATED_AT, utc(job.runAfter())).set(UPDATED_AT, utc(job.runAfter()))`
- 建议：created_at 改为 utc(time.now())，updated_at 同。
- 处置：A

### GAPC4-P3-002
- 位置：server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/SearchIndexMirrorHandler.java:114
- 问题：方法内直接写 `tools.jackson.databind.JsonNode payload = EventPayloads.payloadOf(envelope);` 全限定名，而非顶部 import。同文件其他位置（line 197）也有同样写法。
- 影响：风格不一致，可读性略差。
- 证据原文：`tools.jackson.databind.JsonNode payload = EventPayloads.payloadOf(envelope);`
- 建议：顶部加 import，方法内用短名。
- 处置：A

## 6. 覆盖账本摘要
- 45 文件全部完整读至末行，无部分读、无未读。
- 其中 5 个文件（ErrandV4FulfillmentFlowTest / RiderApprovalGuardTest / RiderDenialGuardTest / RiderSelfServiceGuardTest / RatingPositiveThresholdTest）start 值已等于文件总行数，即前序批次已读至末行，本批次无新增行可读，ledger 记为"完整读（前序已至末行）"。

## 7. 旧结论复核
- 本切片为补缺批次，未携带旧结论条目。

## 8. 死代码与半成品清单
- 无。本切片文件均有明确调用路径（事件 handler 由 V2EventBusinessHandlerConfiguration 注册，worker 由 @Scheduled 调度，测试由 Maven Surefire 执行）。

## 9. 本次审不出结论的问题
- 集成测试（V2CutoverRehearsalIT / V2MigrationRehearsalIT / V2SchemaInstallIT）需 Docker 环境，本机未执行，仅做静态代码审查。测试逻辑本身设计严谨（真库验证回滚、唯一键、租户隔离），但实际是否通过需 CI 有 Docker 的 runner 跑。

## 10. 自检
- 抽 3 条 finding 回读：
  1. GAPC4-P2-001 → OutboxPurgeWorker.java:51-66 确认无 meter 调用，仅 log.info/error。✅
  2. GAPC4-P3-001 → JooqMoneyDurableJobRepository.java:128-129 确认 .set(CREATED_AT, utc(job.runAfter()))。✅
  3. GAPC4-P3-002 → SearchIndexMirrorHandler.java:114 确认全限定名写法。✅
- ledger 与清单文件数比对：45 = 45。✅
- 无"读目录当读文件"。✅

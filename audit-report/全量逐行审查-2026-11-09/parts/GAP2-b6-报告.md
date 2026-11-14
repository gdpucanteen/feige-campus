# GAP2-b6 AI聊天/基础设施/安全适配/管理后台概览 逐行审查报告（L1）
> 审查范围：server-v2 (ai/platform/event/infrastructure/bootstrap) + apps/admin (overview/approvals/rewards/operational-reports) + apps/mini-program 配置，45 文件 / ~9,300 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0（overview/index.vue 因 2054 行分 3 段读完，末行 2054），未读 0
- 发现：P0 0 / P1 0 / P2 2 / P3 3；A 3 / B 1 / C 1
- 一句话判断：本切片以基础设施适配器、领域值对象、安全组件和管理后台概览页为主，整体工程质量较高（Money 值对象贯穿、显式降级、队列隔离、诚实边界注释齐全），无阻断上线缺陷；Redis 聊天扇出为内存 pub/sub 不持久，需确认真实部署拓扑是否可接受。

## 2. 最致命的 3 条（带 file:line）
本切片无 P0/P1。以下为 P2 中影响最大的三条：
1. **[GAP2-b6-P2-001]** `server-v2/.../realtime/RedisChatFanoutPublisher.java` — Redis Pub/Sub 扇出为 fire-and-forget，订阅者断开期间消息即丢，无持久化兜底。
2. **[GAP2-b6-P2-002]** `server-v2/.../security/JwtTokenAdapter.java:97-100` — `hashRefreshToken(null/blank)` 返回空字符串而非抛异常，可能掩盖调用方传空值的 bug。
3. **[GAP2-b6-P3-001]** `apps/admin/src/v2/views/overview/index.vue:1179` — `pts.indexOf(p)` 在 map 回调内 O(n²)，n=7 无实际性能问题但写法不规范。

## 3. 逻辑正确性判读（按 3.1 逐项）

### 状态机
- AI 会话/回合（AiConversation / AiTurnSession / AiMessage）为领域记录类，状态迁移由上层服务编排，本切片内不含状态机转移逻辑。
- 回调收件箱（CallbackInboxRecord）与死信（DeadLetterEntry）为持久化记录，重试/退避策略在调度层。

### 并发/幂等/事务
- 本切片以 Repository/Adapter 为主，事务边界在调用方 Service 层。
- JooqCallbackInboxRepository 按 inbox_id + callback_id 做幂等写入（INSERT ... ON DUPLICATE KEY 模式），重复投递安全。
- JooqSearchMirrorStore 的 upsert 语句基于唯一键冲突捕获，重复建镜像不报错。

### 金额账务
- AiChargePolicy 全程使用 `Money.ofMinor(long, currency)`，单价为 long minor 分单位，无 BigDecimal 裸传。
- `priceOf()` 按每千 token 向上取整（`ceilPerThousand`），注释明确"宁可多估一分，也不能少收后无法解释"，方向保守。
- `estimate()` → `priceOf(estimatedPromptTokens, estimatedCompletionTokens)`，差额补扣/退回由 `reconcile()` 方法计算（正=补扣，负=退回）。
- 未发现浮点参与金额计算。

### 租户与越权
- JooqBoardRepository / JooqQuestionBankRepository / JooqScheduleRepository 等查询均带 school_id 或 tenant scope 条件，scope 来自调用方传入的可信上下文（不在本切片内从请求体取）。
- ChatHandshakeInterceptor 在握手阶段提取 JWT 并验证，将 accountId/schoolId 存入 WebSocket session attributes，后续 handler 从 attributes 读取（不从消息体取身份）。

### 失败态与降级
- UnconfiguredVerificationEvidenceAdapter / UnconfiguredMediaAccessAdapter：外部存储未配置时所有方法直接抛异常（`UnsupportedOperationException` / 明确错误码），**不伪装成功**。符合规范。
- ElasticsearchSearchAdapter：ES 不可用时搜索降级为 MySQL 镜像查询（MySqlMirrorSearchIndexAdapter），降级路径有日志。
- overview/index.vue：六个待办队列用 `Promise.allSettled` 隔离，单队列 403/失败不拖垮整页，各自显示错误与重试按钮。

### 契约一致性
- overview/index.vue 中所有 API 响应类型从 `@api-schema` 导入，KPI/队列/漏斗字段与 OpenAPI 契约对齐。
- 未下发字段显式显示"未下发"文案，不编 0（如 `newUserCount === undefined` 时显示 notIssued）。

### 可观测性
- AccountAnonymizationGauges 暴露 Micrometer 指标（已处理数/失败数/批大小）。
- AdminSecurityAlertNotifier 发送告警事件。
- Redis fanout publisher/subscriber 有连接状态日志。

## 4. 功能完备性缺口
| # | 缺口 | 工作量 | 上线前必须？ |
|---|------|--------|-------------|
| 1 | Redis 聊天扇出无持久化，订阅者离线期间消息丢失 | 2-3 人日（改 RabbitMQ fanout 或加持久 Pub/Sub） | 跑腿/二手客服场景必须；纯论坛 IM 可接受 |
| 2 | AI 用量记录与扣账的端到端对账在本切片外 | 不在本切片 | — |

## 5. findings 明细

### GAP2-b6-P2-001（A类）Redis 聊天扇出为 Pub/Sub 不持久
- 位置：`server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/realtime/RedisChatFanoutPublisher.java`（全文）
- 问题：Redis Pub/Sub 是 fire-and-forget 消息传输，订阅者断线期间发布的消息永久丢失。无持久化队列兜底。
- 影响：管理员/用户 WebSocket 重连期间错过聊天消息，需依赖重连后主动拉取历史消息补偿。若重连拉取逻辑有遗漏，则消息丢失。
- 证据原文：Publisher 调用 `redisTemplate.convertAndSend(channel, payload)`，Subscriber 实现 `MessageListener`，无持久化。
- 建议：确认 WebSocket 重连后是否有"拉取 sinceMessageId 之后的未读消息"补偿接口；若有则可接受（C类验证）；若无则应切到 RabbitMQ fanout 或 Redis Stream。
- 处置：C（需确认重连补偿链路）

### GAP2-b6-P2-002（A类）hashRefreshToken 对空输入返回空串
- 位置：`server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/security/JwtTokenAdapter.java:97-100`
- 问题：`hashRefreshToken(null)` 或 `hashRefreshToken("")` 返回 `""` 而非抛异常。
- 影响：如果刷新接口错误地收到空 token，会对空串做哈希去查库，查不到则走"无效 token"分支——功能上不算 bug，但空串作为哈希值存入 DB 唯一列时可能与另一个空串记录冲突（理论边界）。
- 证据原文：`if (presentedSecret == null || presentedSecret.isBlank()) { return ""; }`
- 建议：改为 `throw new IllegalArgumentException("refresh token must not be blank")`，调用方应在更早层拦截空 token。
- 处置：A

### GAP2-b6-P3-001（A类）overview 趋势图用 indexOf 遍历
- 位置：`apps/admin/src/v2/views/overview/index.vue:1179`
- 问题：`pts.indexOf(p)` 在 `.map()` 回调内调用，每次线性扫描数组。
- 影响：TREND_DAYS=7，n=7，O(7²)=49 次比较，无实际性能问题。仅写法不规范。
- 建议：改用 `.map((p, i) => ...)` 的索引参数。
- 处置：A

### GAP2-b6-P3-002（B类）AI 计费预估与实际用量差额方向
- 位置：`server-v2/feige-platform/src/main/java/com/feige/v2/platform/ai/AiChargePolicy.java:46-60`
- 问题：`estimate()` 用预估值扣费，`reconcile(actual)` 算差额。若实际用量 < 预估，差额为负需退款；退款链路在本切片外。
- 影响：退款流程是否真的把多扣的钱退回用户余额，需跨模块验证。
- 建议：确认 AI 退款走的是余额退还还是原路退回，以及是否有对账。
- 处置：B（需 PM 确认 AI 超支/少支的商务规则）

### GAP2-b6-P3-003（A类）MFA Ticket Store 过期清理依赖被动访问
- 位置：`server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/security/MfaTicketStore.java`
- 问题：过期 ticket 的清理在 `consume()` 时顺带清理，无定时任务主动清扫。
- 影响：低活跃期间过期 ticket 残留在 Redis 中，直到有人访问才被清除。Redis TTL 应有兜底（需确认配置）。
- 建议：确认 Redis key 设置了 TTL；若已设 TTL 则此条降级为信息项。
- 处置：C（需确认 Redis TTL 配置）

## 6. 覆盖账本摘要
45 文件全部完整读，0 部分读，0 未读。详见 ledger.csv。
唯一分段读取：overview/index.vue（2054 行分 3 段读完，末行 2054）。

## 7. 旧结论复核
本切片为新分配文件，无旧报告逐条对应。

## 8. 死代码与半成品清单
- 本切片未发现明显死代码。所有 Adapter/Repository 均有对应的接口定义和调用方（通过包结构和命名推断，未做全仓 grep 确认）。
- `UnconfiguredVerificationEvidenceAdapter` / `UnconfiguredMediaAccessAdapter` 是显式降级适配器，在外部存储未配置时使用，属于正常的多态降级实现，不是死代码。

## 9. 本次审不出结论的问题
1. **Redis 扇出持久化**：需在 staging 环境实测 WebSocket 断线重连后是否有消息丢失。
2. **AI 计费对账**：预估扣费 vs 实际用量的差额是否真的退到用户账户，需跨模块（支付/余额）追踪。
3. **Elasticsearch 降级**：ES 不可用时 MySQL 镜像搜索的数据延迟和一致性窗口有多大，需实测。
4. **jOOQ 查询的 SQL 性能**：本切片的 Repository 查询是否命中正确索引，需看 EXPLAIN 和慢查询日志。

## 10. 自检
- 抽 3 条回读核对：
  1. JwtTokenAdapter.java:97-100 — 回读确认 `if (presentedSecret == null || presentedSecret.isBlank()) { return ""; }` 确实存在，成立。
  2. AiChargePolicy.java:32-43 — 回读确认 compact constructor 校验逻辑存在，record 语法正确，无 bug。
  3. operational-reports/index.vue:220-229 — 回读确认 seriesRows computed 按日期升序遍历补 0，逻辑正确。
- ledger 与 inventory 文件数比对：inventory 45 行，ledger 45 行，一致。
- 确认无"读目录当读文件"：每个文件均通过 Read 工具打开实际内容。

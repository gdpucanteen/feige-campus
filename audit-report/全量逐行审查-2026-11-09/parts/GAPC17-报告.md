# GAPC17 Web 安全/SSE/WS 测试切片 逐行审查报告（L1）
> 审查范围：server-v2/feige-web/src/test/java/com/feige/v2/web/{security,sse,ws}/，8 文件 / 1,388 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 8 文件，完整读 8，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 1 / P3 2；A 3 / B 0 / C 0
- 一句话判断：本切片为 Web 层安全过滤器与 SSE/WS 协议的测试代码，整体断言扎实、边界用例充分；主要缺口是 SSE 单连接摘除配额回收路径未被单测覆盖，僵尸连接可能耗尽审核推送订阅配额。

## 2. 最致命的 3 条（带 file:line）
1. [GAPC17-P2-001] AdminReviewNotificationHubLimitTest.java:81-92 — 配额回收只测了 `clearAll()` 全局清空，未测单条 emitter 的 onCompletion/onTimeout/onError 摘除是否真的归还 per-admin/per-tenant 计数；若生产摘除逻辑漏减，僵尸 SSE 连接会把审核推送订阅上限占死。
2. [GAPC17-P3-001] RateLimitFilterTest.java:144-153 — `storeFailureFailsOpen` DisplayName 声称"fail-open + WARN"，但断言只验了 chain 放行和 store 被调一次，未验证 WARN 日志真的发出；实现若静默吞异常，测试不会红。
3. [GAPC17-P3-002] ChatWebSocketProtocolTest.java:357-375 — `linkedSecondhandConversationRejectsUnverifiedPeer` 只断言帧 type=chat.error，未断言错误 code；对比同文件 420-434 行 DM 拒绝测试断言了 code=CONFLICT，此处断言强度不足。

## 3. 逻辑正确性判读（按 3.1 逐项）
- **状态机**：测试代码本身不实现业务状态机；被测对象（WriteGate 冻结/放行、GatewayGate 版本闸、RateLimit 拒绝/放行）的状态迁移在测试中均有正反例覆盖。WriteGateTest:47-55 对"非 true 即停写"的垃圾值矩阵覆盖充分。
- **并发/幂等/事务**：ChatWebSocketProtocolTest:329-353 验证 clientMessageId 作为幂等键透传；404-418 验证重复 clientMessageId 回 replay=true。AdminReviewNotificationHubLimitTest 使用 `Runnable::run` 同步执行器，无竞速，符合单测定位。
- **金额账务**：本切片不涉及金额。
- **租户与越权**：AdminReviewNotificationHubTest:119-128 验证未认证 401、学生 403 在流开始前同步到达；RateLimitFilterTest:170-182 验证登录态带 tenantId、匿名不带。ChatWebSocketProtocolTest:312-325 验证令牌吊销后下一帧复验以 1008 关闭。
- **失败态与降级**：CachingAdminIpWhitelistMatcherTest:88-141 覆盖 require=true 下读库失败/空表 fail-closed、有旧快照沿用旧判定；require=false fail-open。RateLimitFilterTest:145-153 存储故障 fail-open。CallbackIpAllowlistFilterTest:28-39 未配置白名单 fail-closed 403。这些关键降级方向均有断言。
- **契约一致性**：测试断言的 envelope 字段（code/retryable/traceId/Retry-After）与 ErrorCode 枚举对齐。
- **可观测性**：RateLimitFilterTest:99-118 验证只有被拒才计数且按 scope 分标签；但 store 故障 WARN 日志未断言（见 P3-001）。

## 4. 功能完备性缺口
| # | 缺口 | 工作量 | 上线前必须 |
|---|------|--------|-----------|
| 1 | SSE 单 emitter 摘除路径（onCompletion/onTimeout/onError）归还配额无测试 | 0.5 人日 | 建议上线前补（审核员是低频角色，僵尸连接概率低但影响面是审核推送全断） |
| 2 | 限流存储故障 WARN 日志无断言 | 0.1 人日 | 否 |
| 3 | 二手关联会话 peer 未验证时 chat.error 的 code 未断言 | 0.1 人日 | 否 |

## 5. findings 明细
### GAPC17-P2-001
- 位置：server-v2/feige-web/src/test/java/com/feige/v2/web/sse/AdminReviewNotificationHubLimitTest.java:81-92（关联 AdminReviewNotificationHubTest.java:107-114）
- 问题：配额回收测试只调用 `hub.clearAll()`（全局清空），未模拟单条 SSE emitter 完成/超时/异常后摘除该订阅并归还计数的路径。AdminReviewNotificationHubTest:107-109 注释明确承认"complete() 在未初始化 emitter 上不同步触发 onCompletion（Spring 6 行为），生命周期摘除的真实触发在 MVC 写响应时"，但两个测试文件都没有构造一个已连接的 emitter 并触发其 onCompletion 回调来验证计数递减。
- 影响：若 `AdminReviewNotificationHub` 的 SseEmitter.CompletionCallback/TimeoutCallback/ErrorCallback 中漏写 `subscribers.remove()` 或漏减 per-admin/per-tenant 计数器，客户端断连后僵尸订阅永久占用配额。per-admin 上限 2、per-tenant 上限 10（测试构造参数），审核员反复重连几次后就会拿到 429，无法接收新审核推送。
- 证据：`hub.clearAll(); assertThat(hub.subscriberCount(101L, ADMIN_A)).isZero();` — 只验全局清空，不验单条摘除。
- 建议：补一个用例：subscribe 两条 → 对第一条 emitter 手动触发 onCompletion → 断言 per-principal 计数从 2 降到 1，且该 principal 仍可再 subscribe 一条（配额已归还）。
- 处置：A

### GAPC17-P3-001
- 位置：server-v2/feige-web/src/test/java/com/feige/v2/web/security/RateLimitFilterTest.java:144-153
- 问题：DisplayName 为"存储故障 fail-open + WARN"，但断言只验 `chain.entered==1`（放行）和 `store.calls==1`，未验证日志确实以 WARN 级别输出了存储故障。
- 影响：实现若把异常 catch 后静默忽略（无日志），测试仍绿；排障时找不到限流存储故障线索。
- 建议：注入 LogCaptor 或捕获日志 appender，断言至少一条 WARN 包含 "rate-limit store" 或类似关键字。
- 处置：A

### GAPC17-P3-002
- 位置：server-v2/feige-web/src/test/java/com/feige/v2/web/ws/ChatWebSocketProtocolTest.java:357-375
- 问题：`linkedSecondhandConversationRejectsUnverifiedPeer` 只断言 `type==chat.error`，未断言 `code` 字段；同文件 432-433 行的 DM 拒绝测试断言了 `code==CONFLICT`。
- 影响：若实现把 peer 未验证错误错标成其他 code（如 INTERNAL_ERROR），测试不会红；客户端无法区分"对方未认证"和"服务端 bug"。
- 建议：补 `assertThat(error.get("code").asText()).isEqualTo("FORBIDDEN")`（或实际对应 ErrorCode 名）。
- 处置：A

## 6. 覆盖账本摘要
全部 8 文件完整读至末行，无异常。详见 ledger.csv。

## 7. 旧结论复核
本切片为补缺批次，不涉及旧报告结论复核。

## 8. 死代码与半成品清单
本切片全部为测试文件，无死代码问题。测试中的内部 fixture 类（CountingChain、RecordingStore、TestSession 等）均被本类测试使用，无未引用类。

## 9. 本次审不出结论的问题
- SSE hub 在多副本部署下的行为（per-replica only）：AdminReviewNotificationHubTest.java:43 注释已明确标注为已知限制，需真实集群验证。
- WebSocket 跨副本路由：ChatWebSocketProtocolTest 全程 mock ChatSessionGateway，未测真实 gateway 实现的注册/注销并发安全。
- 限流存储（Redis）真实脚本与滑动窗口精度：测试用 RecordingStore mock，未测 Lua 脚本边界。

## 10. 自检
- 抽 3 条 finding 回读：
  1. GAPC17-P2-001 → 回读 AdminReviewNotificationHubLimitTest.java:81-92，确认为 `removalReturnsQuota` 方法，仅调 clearAll()，未触发单 emitter onCompletion。成立。
  2. GAPC17-P3-001 → 回读 RateLimitFilterTest.java:144-153，确认为 `storeFailureFailsOpen`，无日志断言。成立。
  3. GAPC17-P3-002 → 回读 ChatWebSocketProtocolTest.java:357-375，确认为 `linkedSecondhandConversationRejectsUnverifiedPeer`，仅断言 type 未断言 code。成立。
- ledger 覆盖清单 8 文件，与 inventory 逐行比对一致。

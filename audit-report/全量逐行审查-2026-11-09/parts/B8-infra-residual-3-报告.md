# B8-infra-residual-3 feige-infrastructure 残余批（realtime/search/security/storage）逐行审查报告（L1）
> 审查范围：server-v2/feige-infrastructure/src/main 下 realtime(4) + search(2) + security(8) + storage(4)，18 文件 / 2,739 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 18 文件，完整读 18，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 1 / P3 2；A 3 / B 0 / C 0
- 一句话判断：本批基础设施适配器质量较高，安全原语（bcrypt/JWT/TOTP/HMAC）与 fail-closed 未配置实现均正确；唯一 P2 是 WS 投递层补发登记回调异常被静默吞掉无日志，需补可观测性。

## 2. 最致命的 3 条（带 file:line）
1. [B8-P2-001] `InMemoryRealtimeDelivery.java:344-346` — `markUndelivered` catch RuntimeException 无 log/metric，补发登记失败完全不可观测
2. [B8-P3-002] `RedisChatFanoutPublisher.java:74` — `replaceDelivered` 用 `tryFanout()!=null` 判成功，Redis 不可达时谎报已投递（当前调用方不查返回值，无实际影响）
3. [B8-P3-003] `ElasticsearchSearchAdapter.java:252-254` — JacksonException 被标为"网络失败"，错误文案误导排障

## 3. 逻辑正确性判读
- **状态机**：MfaTicketStore.Ticket.State 迁移矩阵闭合（PENDING→{CONFIRMED,EXPIRED,INVALIDATED}, CONFIRMED→{INVALIDATED}），TotpOtpAdapter 按期望态 CAS 迁移正确。RealtimeDelivery Outcome 语义清晰。
- **并发/幂等/事务**：InMemoryRealtimeDelivery.registerSession 用 sessions.compute 原子顶替（D-FA-074 修复），unregister 按代次守卫。RedisChatConnectionLimiter INCR/DECR 非原子但 fail-open 可接受。MfaTicketStore.InMemory 的 transition/consumeCode 在 ConcurrentHashMap 上非原子（read-then-write），但 javadoc 明确"生产用 jOOQ 实现"，本类仅单实例/测试。
- **金额账务**：本批无金额逻辑。
- **租户越权**：JooqMediaAccessAdapter.loadAll 始终带 `TENANT_ID.eq(tenantId)`（:211），无 by-PK 租户绕过。ElasticsearchSearchAdapter.searchQueryOf 始终加 `term tenant_id`（:282）。JwtTokenAdapter 租户只从 claim 读（:133），不从请求参数。
- **失败态降级**：UnconfiguredMediaAccessAdapter / UnconfiguredVerificationEvidenceAdapter 均 fail-closed 抛 CAPABILITY_NOT_CONFIGURED。RedisChatFanoutPublisher Redis 不可达回 OFFLINE_QUEUED（不谎报）。ElasticsearchSearchAdapter.available() 带 3s 探活缓存，search 404 抛 SearchUnavailableException（不给空结果）。唯一例外是 B8-P2-001。
- **契约**：MySqlMirrorSearchIndexAdapter 校验 query.tenantId()==filter.tenantId()（:56）。
- **可观测性**：B8-P2-001 是唯一静默吞异常点。其余 catch 均有 log.warn/error。

## 4. 功能完备性缺口
无上线阻断缺口。B8-P2-001 需补日志/指标（<0.5 人日），不阻断上线但建议上线前补。

## 5. findings 明细
见 `B8-infra-residual-3-findings.csv`（3 条）。

## 6. 覆盖账本摘要
18/18 文件完整读，无异常。详见 ledger.csv。

## 7. 旧结论复核
本切片未涉及旧 audit-findings 结论的直接复核对象。

## 8. 死代码与半成品清单
- `InMemoryRealtimeDelivery.pendingFor`(:364) / `awaitDrained`(:370)：包级可见，仅供同包测试，非死代码。
- `RedisChatFanoutPublisher.toPayload`(:133)：包级 static，注释明确供往返契约测试。
- `MfaTicketStore.InMemory` / `TokenRevocationStore.InMemory`：javadoc 明确"单实例/测试用，生产用 jOOQ"，非死代码。
- 无未引用的公开类。

## 9. 本次审不出结论的问题
- RedisChatFanoutPublisher/Subscriber 的实际装配是否有 @ConditionalOn 开关（本批是适配器类，装配在 bootstrap/config 模块，不在本切片范围）。
- RedisChatConnectionLimiter 的 fail-open 语义在生产多副本下的实际连接计数偏差，需真集群验证。

## 10. 自检（抽 3 条 finding 回读核对行号）
1. B8-P2-001 回读 InMemoryRealtimeDelivery.java:344-346：确认 catch 块无 log 语句，原文与 evidence 一致。✓
2. B8-P3-002 回读 RedisChatFanoutPublisher.java:74：确认 `return tryFanout(receipt, true) != null;`，tryFanout(:105-115) 所有路径均返回非空 Result。✓
3. B8-P3-003 回读 ElasticsearchSearchAdapter.java:252-254：确认 catch JacksonException 抛"docCount 网络失败"。✓
- ledger 行数 = 18，与 inventory 文件数一致。✓

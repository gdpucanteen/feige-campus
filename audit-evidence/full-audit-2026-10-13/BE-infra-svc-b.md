# BE-infra-svc-b 审计报告（基础设施七子包）

范围：server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/ 下 observability/、rabbit/、ratelimit/、realtime/、search/、security/、storage/（含 src/test）。db/ 除外。
方法：find 枚举 + Read 全量逐行读（无抽样）；接线校准用只读 grep/抽样读 bootstrap。
覆盖率：39/39 范围内文件（main 29 + test 10）完整读完；另读 3 个直接覆盖本区类的根级测试（IdentitySecurityAdaptersTest、InfrastructureOpsTest、InfrastructureSecurityTest）。未修改任何仓库文件。

## 缺陷清单

P0：0。P1：0。P2：1。P3：10。

### P2
- ES-SEARCH-01 ElasticsearchSearchAdapter 降级契约被绕过：search:203-205、ensureIndex:129、indexBatch:159、fetch:227-231 的 try 仅捕获 IOException|UncheckedIOException；Jackson 3 readTree 抛非受检 JacksonException（docCount:252 就显式捕获了它），空/畸形 200 响应体以原始运行时异常逃逸而非 SearchUnavailableException(degradedOk=true)，应用层按 SearchUnavailableException 收敛的 MySQL 镜像降级在该失败类别失效 → 500。

### P3
1. Totp.base32Decode:89 —— c≥128 时回落查表 index 0('A')，非 ASCII/控制字符被静默按 'A' 解码，违背"含非法字符"契约（测试仅覆盖 ASCII 的 '!'）；decode 生产仅测试/E2E 辅助路径，风险低。
2. S3VerificationEvidenceAdapter.schedulePurge:124 用 Instant.now() 墙钟而非注入 TimeProvider，与全系统时钟可注入约定不一致（测试确定性差）。
3. S3BlobStorageAdapter.stat:158 content-length 头缺失时 Long.parseLong(null) → NFE(500)，应转 Optional.empty/显式失败。
4. RabbitEventPublisher:75/167/195 pending map 以 eventId 为键，同 eventId 并发在途时后 put 覆盖先 future、先完成者 finally 误删后者条目；outbox 单事件串行使风险受限。
5. MfaTicketStore.InMemory:126-143 transition/consumeCode 为 get-then-put 非原子，违背同文件接口 javadoc 的 CAS 声明；生产已接线 JooqMfaTicketStore（V2InfrastructureConfiguration:126-127），仅测试/单实例装配受影响。
6. AesGcmCipher 容器仅单一版本字节 0x01，无密钥 ID/轮换机制，轮换需整表重算（已文档化）。
7. S3VerificationEvidenceAdapter.reissueUpload:61-72 actorId 仅非空校验、未参与归属判定；putBytes 端口签名不带 actor。归属完全依赖 identity 应用层（StudentVerificationApplicationService:381/421，非本区）。建议借 ref 内嵌 actorId 补一道前缀归属断言。
8. RateLimitPolicy.bucketKey:63-65 tenantId==null → "global"：匿名档（登录/短信，租户解析前）跨租户共享桶，先天设计，记录备案。
9. ElasticsearchSearchAdapter.delete:168 与 fetch:215 不带租户维度（端口不收 tenantId），跨租户删除/读取依赖内容层授权，建议适配器层补租户围栏。
10. RabbitAckProtocol.apply(RETRY):39 仍走 nack(requeue=true)，与类 javadoc"替代旧的 nack(requeue=true)"措辞存在文档张力；实际接线（V2EventConsumerConfiguration:135-146）优先 retryViaWaitQueue、IOException 才回退，行为正确，属文档一致性问题。

## 重点项核验结论（均通过）

- RabbitMQ：publisher confirm(correlated)+mandatory 退回即失败+持久化(deliveryMode=2)；四 Result→ack/nack 映射；retryViaWaitQueue 幂等全参声明 wait 队列(quorum+5s TTL+DLX 回工作队列)；DLQ 重驱剥 x-death、scanLimit、IO→可重试 TransportException；MalformedEventException/PayloadUnsealFailure 双路径杜绝"不 ack 不 nack"无限重投；至少一次+Inbox 幂等口径清晰。
- 限流：桶 key=scope:tenant(hex|global):HMAC(principal)，HMAC 带 "rate-limit\0" 域分离，PII 不进 key。
- realtime(WS)：有界队列+慢消费者回退、写失败/停机残留逐条转未送达登记、compute 原子顶替、跨实例诚实降级 OFFLINE_QUEUED 不谎报。
- ES 镜像/降级：available() 3s TTL 探测缓存；读路径只走别名；别名 404→可降级异常而非空结果；_bulk errors=true 显式失败；swapReadAlias 原子；content 写侧 UnconfiguredSearchIndexAdapter fail-closed。
- storage 未配置 fail-closed：三个 Unconfigured* 全部 CAPABILITY_NOT_CONFIGURED(503)+静态 WARN。
- security：AES-256-GCM(版本+IV+tag，AAD 绑行/绑 secretRef)；BCrypt $2b$ cost 10-15+dummy digest 计时均衡+72B 上限；JWT HMAC256≥32B、accessTtl≤15min 启动强校验、verify 不区分错误类型、tenant 只从 claim 读；TOTP RFC6238 ±1 步+步哈希 CAS 重放保护+密钥全程密文。

（来源：子代理 agent-878c980506794f23，报告写入动作曾被子代理循环检测拦截，由主代理代为落盘。）

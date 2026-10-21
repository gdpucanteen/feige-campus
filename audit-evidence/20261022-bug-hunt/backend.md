# 2026-10-22 穷尽 Bug 猎杀 · 后端（只读）

- 对基：HEAD `776d0ac4`（2026-10-22 05:17:03，工作树另有并行 WIP：`JooqSecondhandOrderRepository.java` / `JooqSecondhandListingRepository.java` 及其测试，**按任务约束排除、不计入发现**）
- 范围：`server-v2` 全部 11 个模块（重点 money/commerce/identity/infrastructure/bootstrap/event/worker），共 1406 个 Java 文件；深度阅读资金/事务/事件/限流/身份写路径 30+ 文件，其余用针对性 grep 覆盖。
- 约束遵守：**未改任何源码/测试/配置、未 git commit、未跑测试**（只读静态分析 + 已有测试/配置取证）；下文每条均给 `file:line` 与静态依据，置信度标注为"高（代码可判定）/中高（需并发或故障注入复现）/中（需运行时确认）"。
- 分级口径：P0=可直接造成资损/越权且无需苛刻条件；P1=可造成资损/安全状态失效，但需并发/故障窗口；P2=正确性/安全/可用性缺陷或观测/测试失真，需特定条件或长期累积。

## 0. 统计

| 级别 | 数量 | 条目 |
|---|---|---|
| P0 | **0** | 未发现满足 P0 判据的问题（核心资金恒等式、负余额、结算唯一键、回调入账在本轮静态检查中都有防线） |
| P1 | **2** | BUG-01（担保支付重复受理竞态）、BUG-02（身份安全状态变更非事务，撤销/改密可部分失败） |
| P2 | **11** | BUG-03…BUG-13（拒绝回调回滚、UoW 测试替身失真、调度单线程、限流 CAS 超发、无界表、outbox 重复 eventId 静默、结算瞬时冲突写成 FAILED、限流/文档漂移、AI 流并发无上限、实时通道线程数随会话线性增长、E2E sleep） |
| P3 | **1** | BUG-14（账单导入日切标记逐副本内存，重复排产由 DB 去重键吸收） |

> Top 3 给 lead：**BUG-01**（唯一可能直接多收钱/资金滞留）、**BUG-02**（封禁/改密/凭据重置的撤销窗口）、**BUG-03**（拒绝回调事实被事务回滚，审计/去重失效）。

---

## 1. P1

### BUG-01 担保型业务"重复支付受理闸"是 check-then-act，无数据库唯一键兜底 → 并发可产生两张支付单并各收一次钱

- **位置**：`server-v2/feige-money/src/main/java/com/feige/v2/money/application/PaymentApplicationService.java:234-249`（live 单检查）、`:251-263`（插单/排任务）、`server-v2/feige-infrastructure/.../db/money/JooqPaymentOrderRepository.java:270-283`（`findLiveByBiz` 只按 `(tenant,biz_type,biz_id)` 查未终结单）
- **数据库事实**：`V2__v2_money_and_audit.sql:63-86` 的 `payment_order` 只有 `uk_payment_idempotency(idempotency_key)`、`uk_payment_out_trade_no(out_trade_no)`；`V23__payment_biz_ref.sql:11-15` 仅追加普通列 `biz_type/biz_id`，**无 `(tenant_id,biz_type,biz_id)` 唯一约束**。
- **触发**：对同一笔担保业务（`SECONDHAND`/`ERRAND`）的同一 `bizId` 并发发起两次 `createPayment`，且两次请求的幂等键不同（客户端双击、两路重试、两个入口同时调用都满足）。两个事务都在对方插入前执行完 `findLiveByBiz` → 都得到空列表 → 各自插入支付单。
- **影响**：两张支付单都可被渠道收款。第二笔在账本上同样形成 "平台备付金→担保户" 的 capture 分录，但交易聚合只认第一笔（`consumePaymentSucceeded` 对已 `fundsArrived` 的订单按重放返回，第二笔不会进入订单状态机，也不会生成 LATE_CALLBACK/DUPLICATE_CAPTURE 补偿——那条补偿只在**同一支付单**出现第二渠道交易号时触发）。结果：真实多收的钱滞留在担保户、无业务订单承接，需人工对账退款；若买家投诉即资损/客诉。
- **置信度**：中高（静态可判定竞态存在；实际窗口较窄；需并发测试或真库复现，建议用 2 连接同时压同一 biz 的 `createPayment`）。
- **建议修法**：沿用 `V53__refund_inflight_unique.sql` 的既有模式，在 `payment_order` 加 generated column（未终结且担保 bizType 时取 `tenant|biz_type|hex(biz_id)`）+ 唯一键，让"唯一一张在途担保支付单"由数据库裁决；插入冲突时按 `PAYMENT_STATE_TRANSITION_DENIED` 拒绝并放弃幂等占有（现有 L242-247 的语义）。同时给"第二张已支付单"补一条补偿工单生成路径（按 bizId 检测多 PAID 单）。
- **验证方式**：`ConcurrentSettlementIT` 同类双连接测试；或对 `createPayment` 做 2 线程 barrier 测试并断言只插入一张。

### BUG-02 身份安全状态变更（封禁/凭据重置/改密/注销/登出）为非事务多写，撤销步骤失败时留下"状态已变、会话未清"的窗口

- **位置**：
  - `server-v2/feige-identity/.../application/AdminIdentityOpsService.java:114-129`（`banAccount`：`accounts.update` 后 `tokenIssuer.revokeAllForAccount` 再 `audit.allow`）、`:90-112`（`adminResetCredential`：凭据轮换后撤销全部会话）、`:54-88`（`revokeAllSessionsOf`）、`:131-181`（解封/禁言/解禁的多写）
  - `server-v2/feige-identity/.../application/SessionAuthService.java:482-517`（`changePassword`：凭据轮换后**逐会话** `revokeFamily`）、`:518-531`（`deleteAccount`）、`:398-416`（`logout`：撤会话 + 黑名单 + 审计）
  - `server-v2/feige-identity/.../application/SessionTokenIssuer.java:99-100`（refresh 轮换 `sessions.update(retired)` + `sessions.insert(active)` 两条独立语句）
  - `server-v2/feige-identity/.../application/IdentityApplicationService.java:177`（**只有 `register` 包了 `unitOfWork.inTransaction`**；上述方法全部直连仓储/端口）
- **触发**：上述任一步遇到数据库抖动/连接断/乐观锁冲突/进程重启。最典型：`adminResetCredential` 已 `credentials.update(passwordVersion++)` 成功，但紧接着的 `revokeAllForAccount` 失败；或 `changePassword` 逐会话撤销循环中途失败。
- **影响**：
  - 凭据重置/改密后**未被撤销的 refresh token 仍可轮换**：`SessionAuthService.refresh` 按会话与凭据当前状态重签（`TokenIssuer.rotate` 不校验旧 refresh 签发时的 passwordVersion），被盗设备上的会话可在"管理员已重置密码"后继续续命。
  - 封禁场景被 `TenantApplicationService.authenticate` 的 `account.requireActive()`/`passwordVersion` 兜住（见 §4 负结果），不会直接越权，但**会话撤销的"失败半程"只留一条不完整审计**，运维无法从身份侧区分"已撤销"与"未撤销"。
  - 审计/告警的旁路写失败同样让关键安全动作事实缺行。
- **置信度**：中高（代码可判定无事务边界；实际危害取决于故障注入窗口）。
- **建议修法**：把这 6 个用例的 public 方法整体包进 `unitOfWork.inTransaction`（门面保留事务边界；`IdentityServiceSupport` 注入 `UnitOfWork` 即可），或把"安全状态 + 会话撤销 + 审计"下沉到单事务的领域写服务；refresh 轮换的 update/insert 也必须同事务，避免"旧会话 ROTATED、新会话不存在"的半程。
- **验证方式**：在 IT 中让 `revokeAllForAccount` 抛异常，断言凭据/会话状态整体回滚；`changePassword` 的撤销循环注入失败。

---

## 2. P2

### BUG-03 支付回调"拒绝"事实被外层事务回滚：REJECTED 收件行与审计永远不落库（死代码）

- **位置**：`server-v2/feige-money/.../application/PaymentApplicationService.java:331-334`（`handleCallback` 整体包 `unitOfWork.inTransaction`）、`:645-649`（`reject()`：先 `decide(REJECTED)`+审计，随后调用方 `throw V2Exception`）、`:638-643`（`unknownCallbackOrder` 的 reject + throw）、`:349-367`（验签失败/商户不匹配/金额不匹配同样 reject 后 throw）。
- **依据**：`V2Exception extends RuntimeException`（`feige-kernel/.../error/V2Exception.java`），`JooqUnitOfWork.java:60-67` 对 action 抛出的异常整体回滚；`reject()` 的写入发生在同一事务内。
- **触发**：任意被应用层拒绝的回调（验签失败、未知订单、金额/商户/渠道不匹配）。
- **影响**：`CallbackInbox` 里既没有 PENDING 也没有 REJECTED 行，`alreadyDecided` 的 REJECTED 分支成为死代码；同一无效回调每次重试都重新验签+查订单，且安全审计里看不到"某渠道交易号被拒绝过 N 次"的事实；运维排障/风控追溯缺证据。无资金事实错误（拒绝本身未动账）。
- **置信度**：高（静态调用链可判定；需一条真库/回滚感知的测试确认，现有单测用内存 UoW 看不到）。
- **建议修法**：拒绝事实在回滚之后另起工作单元落地（参照 `SettlementApplicationService.persistPostingFailure` 的 after-rollback 模式），或在 `afterCommit` 注册；若产品决定不持久化拒绝，则删除 `reject`/REJECTED 分支并明确文档，别保留"以为它会落库"的代码。
- **验证方式**：真库 IT 触发一次金额不匹配回调，断言 `callback_inbox` 无行且异常为 4xx（当前行为）→ 修复后断言存在 REJECTED 行。

### BUG-04 money 单测的 UoW 替身只串行化、不模拟回滚；并发用例被全局锁串行化 → 对回滚类/check-then-act 类缺陷天然假绿

- **位置**：`server-v2/feige-money/src/test/java/com/feige/v2/money/support/MoneyWorld.java:73-85`（`serializingUnitOfWork()`：ReentrantLock 包住 action，异常直接上抛，无回滚补偿）；文件自身注释承认"真回滚语义仍由真库证"。
- **影响**：① BUG-03 这类"异常导致回滚"的缺陷在单测里不可见；② `ConcurrentRefundTest` 等"并发"单测实际把每个 `inTransaction` 串行化，无法暴露 BUG-01 这种两个事务交错的 check-then-act；③ 单测覆盖的"失败后重写事实/重试"路径（如 `SettlementFailureDurabilityTest`）依赖各测试自建 `RollbackAware` 替身，标准替身不覆盖。
- **置信度**：高（代码可判定）。
- **建议修法**：给 `MoneyWorld` 提供可选 `RollbackAwareUnitOfWork`（记录 inverse 操作或用内存事务镜像），并至少让 `ConcurrentRefundTest`/`PaymentCallback` 拒绝用例走真库 IT；在测试命名/README 标注"内存替身不证并发"。
- **验证方式**：对比 `JooqUnitOfWorkTest`（真 rollback/afterCommit 有覆盖）与 money 单测覆盖差异。

### BUG-05 26 个 `@Scheduled` 共用默认单线程调度器（未配 `spring.task.scheduling.pool.size`），一个慢批次可阻塞同副本全部定时任务

- **位置**：`server-v2/feige-bootstrap/src/main/resources/application.yml` 无 scheduling 池配置（全仓 grep 仅 DB pool）；`server-v2/feige-bootstrap/.../event/*` 共 **26 个 `@Scheduled`**（OutboxDispatcher 500ms、MoneyJobDispatcher 1s、CommerceSettlementWorker 2s、TimeoutDispatcher 30s、MediaReclaim 30min 等）。
- **依据**：Spring Boot 默认 `spring.task.scheduling.pool.size=1`。`OutboxDispatcher.dispatchDue` 的 `publisher.publishBatch` 对每条事件同步等待 broker confirm，超时 5s（`RabbitEventPublisher.java:67,178`）；`MoneyJobDispatcher.drainDueJobs:143-154` 按 kind 串行处理；`CommerceSettlementWorker.dispatchPending:132-158` 整批串行。
- **触发**：broker 抖动/大批积压/某 worker 长事务时，单线程被占住，其余定时任务（结算、超时扫描、保留期清理、outbox）整体延迟；`fixedDelay` 只会顺延，不并行。
- **影响**：事件/结算/超时处理延迟放大；积压时的处理能力与单任务时长强耦合（可用性问题，非数据丢失；多副本可部分缓解但每副本仍被阻塞）。
- **置信度**：高（配置缺失 + 默认值可判定）。
- **建议修法**：显式配置 `spring.task.scheduling.pool.size`（例如 8）或给资金/outbox/清理三类任务分别建 `ThreadPoolTaskScheduler`；把同步等待 broker confirm 的 outbox sender 与 DB 批处理分线程池。

### BUG-06 限流桶以 `updated_at` 作为 CAS 版本且写回相同值：同一时间戳的并发请求可双放行（超发令牌）

- **位置**：`server-v2/feige-infrastructure/.../db/JooqRateLimitStore.java:84-105`（读 `(tokens, updated_at)` → 计算 → `casUpdate(... expectedUpdatedAt)`）、`:133-145`（`UPDATE ... SET TOKENS=?, UPDATED_AT=nowUtc WHERE id=? AND updated_at=expected`）。
- **触发**：同一桶键的两个并发请求在**同一微秒**取得相同的 `nowUtc`，且该值恰好等于行上的 `updated_at`（高频场景或刚被同微秒更新过）。先写者把 `updated_at` 设为与 expected 相同的值 → 第二个 `UPDATE` 的 `WHERE updated_at=expected` 仍命中 → 两个请求都拿到同一份旧令牌余额的 `take()` 结果。
- **影响**：限流令牌超发（同 IP/同主体突发可多通过），登录爆破/短信/资金端点限流被削弱；单次超发量有限（取决于同微秒并发数），但违背"每桶恰好一次 CAS"的设计。
- **置信度**：中高（静态可判定 CAS 标记不单调；实际触发需同微秒，概率低但可被高频并发放大）。
- **建议修法**：给 `rate_limit_bucket` 加单调 `version BIGINT`（或 `updated_seq`）并按它 CAS；或在 `WHERE` 中同时比较 `tokens` 原值；或改用 Redis 原子脚本（注释里"Redis 热路径尚未接线"）。

### BUG-07 无界表缺少保留策略：`durable_job`、`callback_inbox`、身份 `idempotent_request_log` 的终态行永不清理

- **位置/依据**：`JooqIdempotentRequestLog.java:129` 有 `purgeExpired`，但全仓只有 `ContentIdempotencyPurgeWorker` 调用内容侧 purge（`ContentIdempotencyPurgeWorker.java:38`），**没有任何 worker 调用身份/支付侧的 request-log purge**；`JooqMoneyDurableJobRepository`/`JooqDurableJobRepository`/`JooqCallbackInboxRepository` 均无 purge 方法（grep 无 `purge`）；只有 `outbox_event`（`OutboxPurgeWorker`）、content idempotency、captcha、token revocation 有清理。
- **影响**：`durable_job`（资金/平台任务）、`callback_inbox`（每次回调一行）、身份幂等表长期无界增长 → 表/索引膨胀、`claimPending`/回调查询变慢；磁盘与备份成本持续上升。P2（长期累积型）。
- **建议修法**：为三类表加保留期配置 + 分批 purge worker（只删终态且早于 cutoff 的行；`durable_job` 终态含 SUCCEEDED/FAILED/DEAD，`callback_inbox` 已判定行，身份 request log 按 expires_at），沿用 `OutboxPurgeWorker` 的批量循环与失败只记日志纪律。

### BUG-08 Outbox 对重复 `eventId` 静默忽略，不校验 payload hash/type → 同 ID 异内容事件被吞

- **位置**：`server-v2/feige-infrastructure/.../db/OutboxRepositoryJooq.java:96-104`（捕获 duplicate key 后直接 return，不比较 `payload_hash`/`event_type`）。
- **触发**：业务侧复用/误用同一 `eventId` 发布不同内容（如手写固定 eventId、重试时 payload 已变、迁移脚本回填）。
- **影响**：事件静默丢失，消费侧永远收不到后一版事实；排障时 outbox 只有第一次的行，且无告警。
- **置信度**：高（代码可判定）。
- **建议修法**：DuplicateKey 时读取既有行比较 `payload_hash`（已有列）与 `event_type/version`；不一致时抛 `CONFLICT`/告警，而不是静默忽略。

### BUG-09 `settle()` 把 ledger 的所有 V2Exception（含乐观锁冲突）都写成 FAILED 事实，并在失败事实写入再失败时仅 `addSuppressed`

- **位置**：`server-v2/feige-money/.../SettlementApplicationService.java:86-93`（catch PostingFailed → `persistPostingFailure` → rethrow）、`:216-260`（`settleInTx` 把 `ledger.post` 的任何 V2Exception 包成 `PostingFailed`）、`:134-159`（回滚后另起事务写 FAILED，失败只 `addSuppressed`，无日志/指标）。
- **影响**：① 一次瞬时并发冲突（`OPTIMISTIC_LOCK_CONFLICT`）就落一条 FAILED 结算 + FAILED 审计，随后重试路径 `retried()` 把状态改回 PENDING——事实面出现 "FAILED→PENDING" 抖动，对账/审计误以为发生过业务失败；② 若"失败事实"写入本身失败（如唯一键竞争/DB 故障），调用方只看到原始错误，系统里没有任何"这次失败没有留痕"的信号（该模块不引日志依赖）。
- **置信度**：高（代码可判定）；是否造成实际对账歧义需看运营口径。
- **建议修法**：只对"可持久失败"的错误码落 FAILED（排除 OPTIMISTIC_LOCK_CONFLICT/连接类瞬时错误）；失败事实写入失败时通过 metrics/审计端口记一条补偿信号（当前已有 V2Metrics 可注入）。

### BUG-10 限流注释与运行配置漂移 + 全站限流走 MySQL 单表 CAS（无 Redis 热路径）

- **位置**：`server-v2/feige-web/.../security/V2RateLimitFilter.java:34-40` 注释仍写 `server.forward-headers-strategy: framework`、`ForwardedHeaderFilter`、无可信代理白名单；而 `server-v2/feige-bootstrap/src/main/resources/application.yml` 已是 `native`（10-18 审计修复），nginx 侧覆写 XFF。`JooqRateLimitStore.java:25` 自述"Redis 热路径是另一层，尚未接线"。
- **影响**：① 后续维护者按注释改配置可能重新引入 XFF 信任缺口（文档漂移，P2）；② 每个受限请求都要 `rate_limit_bucket` 的 SELECT+UPDATE（CAS 竞争时最多 3 轮），登录/短信/资金端点被高频打时数据库成为放大点，限流层自身可被用作 DB 压测入口（容量风险）。
- **置信度**：高（注释/配置直接可见）；性能影响需压测确认。
- **建议修法**：更新注释到 `native`+nginx 覆写口径并加门禁断言；按设计补 Redis 热路径（Lua 原子桶）或至少给 DB 桶加本地缓存/分片，注明降级为 MySQL 兜底。

### BUG-11 AI 流式响应每请求一个线程，无全局并发上限

- **位置**：`server-v2/feige-web/.../rest/ai/V2AiController.java:110-128`（`Executors.newThreadPerTaskExecutor(Thread.ofVirtual()...)`，每流一个虚拟线程；流式循环含 `POLL_BACKOFF`）。
- **影响**：虚拟线程虽轻，但每流占用一条上游 AI 连接/会话与计费配额；并发只受 per-user 限流规则约束，多账号/多租户可放大到上游限流与进程内存/连接耗尽（P2 资源与成本）。
- **建议修法**：加全局并发信号量/队列（按租户与全站两级），超限快速 429/503；给上游连接池设上限与超时。

### BUG-12 实时消息通道每在线收件人一个专用线程，线程数随在线数线性增长

- **位置**：`server-v2/feige-infrastructure/.../realtime/InMemoryRealtimeDelivery.java:240-250`（`Session` 持 `ArrayBlockingQueue` + `new Thread(this::drain, "social-realtime-"+n)`，daemon）。
- **影响**：多副本/大在线量时线程数≈在线会话数；队列有界（慢消费者会丢弃/转未送达登记），但线程栈与调度开销线性增长，P2 资源设计项（注释称"慢消费者阻塞不了别人"，正确但代价是线程数）。
- **建议修法**：改为固定大小 dispatcher 池 + 每会话有界队列（IO 多路复用或虚拟线程需评估），或把推送通道换成 Redis Pub/Sub/WebSocket 会话统一调度。

### BUG-13 E2E 测试依赖固定 `Thread.sleep` 等待异步效果，存在 flaky/漏判

- **位置**：`server-v2/feige-bootstrap/src/test/.../e2e/V2ChatRealtimeE2EIT.java:114`（sleep 50ms）、`V2ContentSocialE2EIT.java:311`（sleep 100L）、`V2EndToEndFixture.java:649`（sleep 200）、`V2EventBackedE2EIT.java:606`（`sleep(millis)` 工具方法）。
- **影响**：CI/负载高时等待不足 → 偶发假红；等待过长 → 测试变慢；且掩盖"事件/推送确实完成"的确定性断言（应改为轮询直到条件或现成 awaitility 类工具）。
- **置信度**：高（代码可判定）；未见 @Disabled/assumeTrue（全仓 grep 为 0），这是当前唯一的测试真实性瑕疵。
- **建议修法**：为异步断言加有界轮询工具（带超时与失败信息），删除裸 sleep；E2E 稳定后把超时收敛。

### BUG-14 账单导入"日切标记"是逐副本内存字段，多副本时每个副本每日重扫一遍

- **位置**：`server-v2/feige-bootstrap/.../event/MoneyJobDispatcher.java:178-217`（`StatementImportSeeder.lastSeededDate` 普通字段，`seedIfDue` 每副本独立判断）。
- **影响**：多副本部署时每个副本在日切后都会尝试为全部商户排产一次；`durable_job` 的 dedupeKey 唯一键会吸收重复（无重复任务），但多出 N 副本 × 商户数的插入尝试与日志噪音。P3。
- **建议修法**：把日切标记落库（单行/单租户），或用分布式锁；至少接受并记录该设计。

---

## 3. 测试真实性/测试覆盖率专项（独立小节）

1. **无效断言扫描**：全仓 `src/test` 中"有 @Test 但无任何断言/verify 关键字"的类只有 2 个，且都是 E2E fixture/double（`V2EndToEndFixture`、`V2E2EObjectStorageDouble`），**未发现空断言测试**。
2. **跳过/睡眠**：`@Disabled`、`Assumptions.assumeTrue`、`@Ignore` 全仓 test 为 **0**；固定 `Thread.sleep` 4 处（BUG-13）。
3. **假绿风险（重点）**：`MoneyWorld` 替身串行化+不回滚（BUG-04）；`ConcurrentRefundTest` 等"并发"用例实际被串行化，无法暴露 BUG-01 类竞态；JooqUnitOfWork 本身的 rollback/afterCommit 有真实现测试（`JooqUnitOfWorkTest:39-115`，含回调隔离/回滚丢弃），说明单测体系并非全假，但 money 域的替身语义与真库有差距。
4. **CI 真实泳道**：`.github/workflows/ci-v2.yml` 单元 lane 用 `assert-surefire-ran --min-tests=1500 --max-skipped=0 --since` 防空跑；另有独立 `v2-backend-integration` job 用 `-Pintegration`（注释明确旧写法 `-Dgroups` 会 0 用例假绿已废弃）→ **IT 在 CI 有真实泳道**，不是只跑 mock 单测。

---

## 4. 负结果（检查过但未发现问题的点，供反证）

1. **账本负余额/透支**：`LedgerPosting.java:106-107` 对每个槽位 `next.isNegative()` 抛 `LEDGER_INSUFFICIENT_BALANCE`；提现冻结/放款都走同一入口（`LedgerApplicationService.post`），未发现绕过。
2. **提现"驳回 vs 放款"竞态**：`SettlementApplicationService.settlePendingOnly:103-123` 事务内 `findByBusinessEventForUpdate` 行锁 + PENDING 终态断言；`WalletApplicationService.completeWithdrawal:211-223` 明确把裁决交给它；未发现旧窗口残留。
3. **结算唯一键**：V15 `uk_settlement_unique_key` + V95 `uk_settlement_scope`（见迁移；本报告不重复审计）在 `settleInTx:224-260` 双重检查 + CAS，未发现同订单多结算路径。
4. **Outbox 租约**：`OutboxRepositoryJooq.claimDue:108-129` 使用 `FOR UPDATE SKIP LOCKED` + 逐行 version CAS，多副本不会双抢（即使读锁提前释放，CAS 也只让一方成功）；`RabbitEventPublisher` 在 `finally` 移除 pending future（`:194-196`），确认超时 5s，未发现泄漏。
5. **身份鉴权兜底**：`TenantApplicationService.authenticate:91-134` 每次请求校验 `account.requireActive()`、`credential.passwordVersion`、`session.isActive()`、`tenantVersion` → BUG-02 的封禁场景不会直接越权；但"改密后未被撤销的 refresh token 仍可轮换"这一点仍存在（`refresh` 不校验旧 token 的 passwordVersion）。
6. **Rabbit publisher confirm 配置**：`application.yml:78-81` 已配 `publisher-confirm-type: correlated`，不存在"发后即忘"的生产假绿。

---

## 5. 覆盖边界与未验证项

- **只读静态分析**：未运行测试/压测/故障注入；BUG-01/02/03/06 的最终触发与影响需真库/并发用例确认（置信度已标注）。
- **排除 WIP**：`JooqSecondhandOrderRepository.java`、`JooqSecondhandListingRepository.java` 及其测试当前为并行会话在途修改（git status M），按任务约束**未纳入扫描/未下结论**；其中若有问题需待该 WIP 提交后另查。
- **未深入覆盖**：DeepSeek 之外的 AI 供应商适配、微信/天阙真实回调加密细节、K8s/运维脚本、前端（均在本次范围外或属于其它专项）。
- **已扫描但未发现新问题的方向**：事件至少一次/Inbox 幂等、DLQ redrive、结算回执先路由后标记（D-B26-002 已修）、OutboxPurge 批量、JooqUnitOfWork afterCommit 隔离、rate-limit 档位模板匹配。

---

## 6. 建议行动顺序

1. BUG-01（P1，钱）：先加并发复现测试 → generated column 唯一键 → 补第二张已支付单的补偿路径。
2. BUG-02（P1，安全）：identity 上述写路径补 `unitOfWork.inTransaction`；refresh 轮换两写同事务；故障注入测试。
3. BUG-03/04（P2，回滚+测试真实性）：拒绝回调另起事务落事实；给 MoneyWorld 提 rollback-aware 替身。
4. BUG-05/06（P2，容量/限流）：配调度线程池；限流桶加单调版本或走 Redis。
5. BUG-07/08（P2，长期）：表保留策略 + outbox 重复 ID 校验。

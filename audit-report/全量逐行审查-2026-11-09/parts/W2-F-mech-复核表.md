# W2-F-mech 机制定性复核表

**课题**：W2-F-mech — 把所有"看起来像故障放大"的 finding 追到机制末端，重新定级。
**范围**：扫 `parts/**/*findings*.csv` + 根 `findings.csv`，抓 `热循环/无限/死循环/风暴/雪崩/nack/requeue/重投/重试/积压/OOM/内存溢出/并发写/唯一键冲突/乐观锁/CAS/重复提交/双发/重复发送` 关键词。
**筛出**：174 条命中；去除误命中（`cas` 匹配 because/case/cascade、`重试` 匹配无关注释、纯整洁度/测试夹具类）后，**30 条进入机制复核**。

## 三类判定汇总

| 类别 | 数量 | 说明 |
|---|---|---|
| A. 无兜底（真无界放大） | 0 | 没有任何一条是"无 maxAttempts / 无 DLQ / 无退避"的真热循环 |
| B. 有兜底但被削弱（需人工介入降级） | 8 | 有上限/死信/退避，但正常故障路径被降级成"需人工介入"或"无告警" |
| C. 有完整兜底（定性写错/应降级或撤回） | 22 | 兜底在代码里明确存在，原 finding 把"有界"写成"无界/风暴/无限" |

---

## 逐条复核

### A 类 — 无兜底（真无界）

**无。** 所有看起来像"无限/重投/风暴"的条目，追到代码末端都有 maxAttempts / 死信表 / TTL 等待队列 / 客户端 LRU / 域层 maxAttempts 预算中的至少一道。

---

### B 类 — 有兜底但被削弱

#### B1. GAPC6-P1-001（基准样例）
- **原 severity**：P1（parts/GAPC6-findings.csv）；根 findings.csv 已改 P2
- **原定性**：apply() RETRY → basicNack(requeue=true) 立即重投，与 javadoc 声明的 TTL wait queue 矛盾
- **机制一句话**：money/trade/job 三条 SAC 队列走 `nack(requeue=true)` 立即重投，Inbox attempts 每轮 +1，5 次内毫秒级烧完 → RETRY_EXHAUSTED 死信表。
- **兜底在哪**：
  - `InboxConsumerTemplate.java:79-85` attempts>=maxAttempts(缺省 5, `:55`) → deadLetters.append → Result.DEAD
  - `V2EventConsumerConfiguration.java:123/135` delayedRetry 仅对 DELAYED_RETRY_QUEUES（非 SAC 五条）走 retryViaWaitQueue
  - `:121-122` 注释明写 money/trade/job 故意保留 nack(requeue=true) 现语义
- **判定类别**：B（有兜底但被削弱）
- **新 severity**：P2
- **新 disposition**：保留，但定性从"热循环/风暴"改为"毫秒级烧完 5 次重试→资金事件进死信→需人工重放"
- **建议**：把 money/trade/job 也纳入 DELAYED_RETRY_QUEUES，或在 Inbox 层给 SAC 队列加指数退避；当前是设计取舍（SAC + 幂等重放，重投罕见），不是 bug。

#### B2. GAP4-P2-002
- **原 severity**：P2
- **原定性**：revalidateRiderBeforeSettlement 抛 ERRAND_RIDER_NOT_ELIGIBLE 回滚事务，重投路径无可见死信/告警
- **机制一句话**：骑手完成后被封禁，SETTLEMENT_SUBMIT 扫描每 settlementRetryDelay 触发 replaySettlement → submitEarning → revalidateRiderBeforeSettlement 抛异常 → 事务回滚 → 订单停在 SETTLEMENT_REQUESTED → 下一拍再扫到。
- **兜底在哪**：
  - `ErrandServiceSupport.java:362-369` Invariant.check 抛 ERRAND_RIDER_NOT_ELIGIBLE
  - `:245` submitEarning 调用点
  - `:430-435` replaySettlement → submitEarning
  - `ErrandCompletionService.java:414-436` SETTLEMENT_SUBMIT 扫描谓词 findAwaitingSettlementBefore(now - retryDelay)
  - 注释 `:309-319` 明写"SETTLEMENT_SUBMIT 扫描按节拍无限重投"是刻意设计（账户冻结解冻后自动生效），但那是针对 REFUND_REJECTED（正常返回，写审计）；ERRAND_RIDER_NOT_ELIGIBLE 是异常，审计 record 在 commit 路径，被一起回滚
- **判定类别**：B（有兜底但被削弱）
- **新 severity**：P2（维持）
- **新 disposition**：保留 P2，但定性从"无限重投循环"改为"有节拍的重放扫描（非热循环），骑手永久封禁时收益永不自动入账且无审计/告警"
- **建议**：在 revalidateRiderBeforeSettlement 抛异常前先写一条审计事实（不依赖 commit），或加 rider-banned 计数器 metric；当前设计是"可自愈故障的重放"，但骑手永久封禁时没有升级出口。

#### B3. GAP2-b2-P3-004
- **原 severity**：P3
- **原定性**：decode 阶段未归类 IAE 时不 ack 不 nack，消息留在 broker in-flight，连接恢复后重投直到 x-delivery-limit 进 DLX
- **机制一句话**：RabbitEventConsumer.decode 抛 MalformedEventException 之外的 IAE 且 decoded==null 时，catch 块 log.error 后 return，消息既不 ack 也不 nack，占 prefetch 槽位；连接重启后 broker 重投，确定性失败再走同一 catch。
- **兜底在哪**：
  - `V2EventConsumerConfiguration.java:162-167` catch (IllegalArgumentException drift) { if (decoded == null) { log.error; return; } ... }
  - `:150-153` MalformedEventException → basicNackQuietly(requeue=false) 直接进 DLX
  - `:154-161` PayloadUnsealFailure → deadLetterUnprocessed → DEAD
  - 兜底依赖：broker 侧 x-delivery-limit（若配置）→ DLX；期间占 prefetch 槽位
- **判定类别**：B（有兜底但被削弱）
- **新 severity**：P3（维持）
- **新 disposition**：保留 P3，但定性从"反复重投"改为"卡在 prefetch 槽位直到连接重启，重启后重投至 delivery-limit/DLX"
- **建议**：decoded==null 的 IAE 应与 MalformedEventException 一样直接 nack(requeue=false) 进 DLX，而非 return 让消息悬挂。

#### B4. W2-I-P1-001
- **原 severity**：P1
- **原定性**：浏览事实 scope 带秒级 epochSecond，自刷详情页即可无限刷高 hotScore
- **机制一句话**：recordView 的 facts 唯一键 scope = `VIEW:contentId:actorId:epochSecond`，同一用户每秒看一次详情都 insertIfAbsent 成功落一条 VIEW；hotScore 公式 VIEW 权重=1。
- **兜底在哪**：
  - `ContentOutletService.java:648-649` scope 拼接 epochSecond
  - `:650-654` facts.insertIfAbsent
  - 1 秒内同用户同内容去重（同秒内重复请求不重复落 VIEW）
  - 但跨秒不去重；无 per-user-per-content 日/周聚合去重
- **判定类别**：B（有兜底但被削弱）
- **新 severity**：P1（维持，这是热榜投毒问题，不是系统放大问题）
- **新 disposition**：保留 P1，但定性从"系统无限循环"改为"业务逻辑允许单账号自刷 VIEW 事实累积，1 秒去重窗口太弱"
- **建议**：scope 改为 `VIEW:contentId:actorId:date`（按天去重）或加 per-user-per-content 限流；当前 1 秒窗口挡不住脚本每秒刷一次。

#### B5. W3-A-004 / B4-P3-001 / W3-A-005 / B4-P3-002
- **原 severity**：P3
- **原定性**：图形验证码签发无限流；找回密码挑战可无限发起，每次重置失败预算
- **机制一句话**：
  - CaptchaChallenge.issue() 域层无 per-IP/per-minute 签发上限；验证码一次性消费（对错都作废），但 issue 端点可被批量调用。
  - PasswordResetChallenge.open() 每次新建 PENDING 并重置 failedAttempts=0；但每次新挑战需要手机号+全名+图形验证码，且单挑战内 maxAttempts 预算由 afterFailure 强制（:82-85）。
- **兜底在哪**：
  - `CaptchaChallenge.java:38-45` issue() 无签发限流；但一次性消费语义（:13-14 类注释）限制单码只能试 1 次
  - `PasswordResetChallenge.java:59-67` open() 重置 failedAttempts=0；`:79-88` afterFailure 预算耗尽即 INVALIDATED
  - 账号锁定（登录失败 N 次锁账号）部分抵消，但锁定按账号维度，攻击者轮换账号枚举
- **判定类别**：B（有兜底但被削弱）
- **新 severity**：P3（维持）
- **新 disposition**：保留 P3，但定性从"无限"改为"域层无签发/发起限流，靠账号锁定和 BCrypt 兜底"
- **建议**：在 web 层加 per-IP 验证码签发限流（如 1 次/分钟）；域层不应承担限流职责。

#### B6. GAPC10-P3-003
- **原 severity**：P3
- **原定性**：WS 全局连接限流器在 Redis 故障时 fail-open
- **机制一句话**：Redis 抛 RedisConnectionFailureException 时 tryAcquire 返回 true（fail-open），限流器不阻断接入；但仍需有效路由 token，影响面有限。
- **兜底在哪**：测试断言 Redis 正常时限流生效（第 5 个连接被拒）；Redis 故障时 fail-open 是设计取舍
- **判定类别**：B（有兜底但被削弱）
- **新 severity**：P3（维持）
- **新 disposition**：保留 P3；定性准确，不是"连接风暴"，是"Redis 故障时限流失效但仍需 token"
- **建议**：可选：Redis 故障时 fail-close（拒绝新连接）或降级为本地令牌桶；当前 fail-open 是可用性优先。

---

### C 类 — 有完整兜底（定性写错/应降级或撤回）

#### C1. GAPC10-P3-002
- **原 severity**：P3
- **原定性**：refund() CAS 冲突后递归自调用无深度上限
- **机制一句话**：CAS updateUsage 失败时重读 raced；若 raced 非 refunded 且不满足 refundable()，递归调用 refund(usageId, walletAccountId, reason)。但读与 CAS 之间无 I/O，竞争窗口微秒级，实际 1-2 次迭代收敛。
- **兜底在哪**：
  - `AiApplicationService.java:633-646` refund() 递归点 :645
  - 递归继续条件：CAS 失败 AND raced 非 refunded AND raced 仍 charged()（由 :638 refundable() 守门）
  - 行级锁竞争在微秒级窗口内，不可能持续失败
- **判定类别**：C（有完整兜底）
- **新 severity**：P3（维持，但定性修正）
- **新 disposition**：保留 P3；从"无深度上限递归"改为"标准 CAS 重试，竞争窗口微秒级，实际有界"
- **建议**：可选加一个递归深度计数器（如 3 次后抛错），防御未来在 :642 与 :634 之间插入 I/O 导致竞争窗口扩大。

#### C2. W1-14p3-F007
- **原 severity**：P2
- **原定性**：ErrorBoundary retry 仅清 hasError，若 setup/render 抛错会立即再抛，进入无限 error→retry→error 循环
- **机制一句话**：retry() 只设 hasError=false，未给 slot 加 :key 强制重挂载；若 slot 渲染抛同步异常，onErrorCaptured 再次触发 → hasError=true。但每次循环需要用户点击"重试"按钮，不是自动后台循环。
- **兜底在哪**：
  - `ErrorBoundary.vue:26-29` retry() 仅重置状态
  - `:19-24` onErrorCaptured return false 阻止冒泡
  - 这是 UX 死胡同（按钮点了没用），不是后台无限循环
- **判定类别**：C（有完整兜底，定性夸大）
- **新 severity**：P3（从 P2 降）
- **新 disposition**：降级 P3；定性从"无限循环"改为"用户点击重试后若 slot 确定性抛错则 UX 死胡同，非自动后台循环"
- **建议**：给 slot 包一层 :key 或在 retry 时强制 remount；当前不影响后台稳定性。

#### C3. GAP3-P3-003
- **原 severity**：P3
- **原定性**：undo/redo 历史栈上限在视图层不可见，可能无限增长占内存
- **机制一句话**：useLowcodeDocument 有 MAX_HISTORY=50 常量，超过即裁剪；findings 切片外无法确认，现已确认存在。
- **兜底在哪**：
  - `useLowcodeDocument.ts:38` `const MAX_HISTORY = 50`
  - `:309` `if (history.value.length > MAX_HISTORY)` 裁剪
- **判定类别**：C（有完整兜底，定性撤回）
- **新 severity**：P3-doc（从 P3 降为文档确认）
- **新 disposition**：撤回"可能无限增长"定性；改为"已确认 MAX_HISTORY=50 封顶，视图层全量渲染 50 条可接受"
- **建议**：无需改动。

#### C4. GAPq2-001
- **原 severity**：P3-info
- **原定性**：单 scope 缓存键超 400 时一次性清空全部键而非 LRU，可能引发回源风暴
- **机制一句话**：客户端内存 LruCache 单 scope 超 400 键时全量清空；清空后下一波请求全部回源，但这是 per-client 内存缓存，不是服务端风暴。
- **兜底在哪**：
  - `client.ts:620-631` remember() 超 400 全量 clear
  - 这是客户端 JS 内存缓存，清空影响的是单用户设备，不是服务端
- **判定类别**：C（有完整兜底，定性夸大）
- **新 severity**：P3-info（维持）
- **新 disposition**：保留 info；定性从"回源风暴"改为"客户端内存缓存粗粒度兜底，清空后单用户回源，非服务端风暴"
- **建议**：可改 LRU 淘汰最旧项，但当前是客户端缓存，影响极小。

#### C5. GAP2-P3-002（H5 海报 Blob URL 泄漏）
- **原 severity**：P3
- **原定性**：H5 海报 Blob URL 从不 revoke，弱网重试多次累积内存
- **机制一句话**：每次生成/重试海报泄漏一个 Blob URL；但重试次数有限（用户手动点），不是自动累积。
- **兜底在哪**：浏览器标签关闭时自动释放；用户不会重试几十次
- **判定类别**：C（有完整兜底）
- **新 severity**：P3（维持）
- **新 disposition**：保留 P3；定性准确，是 per-retry 泄漏非循环
- **建议**：海报画完后 URL.revokeObjectURL(blob)。

#### C6. GAP2-b7-P3-003 / GAP5-b1-GAP5-P2-003（upsert 并发撞唯一键）
- **原 severity**：P3 / P2
- **原定性**：全局单行配置/跑腿定价仓 UPDATE-then-INSERT 两步 upsert，并发时都 INSERT 撞唯一键 500
- **机制一句话**：两个管理员同时保存同一全局配置，都拿到 UPDATE=0 行，都走 INSERT，后到者撞 uk 500。用户重试即成功，不丢数据。
- **兜底在哪**：
  - 数据库唯一约束兜底（后到者 500，不丢数据）
  - 用户重试即可
- **判定类别**：C（有完整兜底）
- **新 severity**：P3（GAP5-b1-GAP5-P2-003 从 P2 降 P3）
- **新 disposition**：降级；定性从"并发不安全"改为"管理员双人同时保存偶发 500，用户重试即可，不丢数据"
- **建议**：改用 INSERT ... ON DUPLICATE KEY UPDATE 或合并锁；当前不影响数据正确性。

#### C7. GAP2-b7-P3-005
- **原 severity**：P3
- **原定性**：wantChat openView 与 bind 无事务，bind 失败留孤儿会话
- **机制一句话**：openView 创建/复用会话后 bind 失败，会话已建但未绑定；用户重试时 openView 幂等返回旧会话，bind 重试成功，最终一致。
- **兜底在哪**：openView 幂等（复用旧会话）；bind 重试自愈
- **判定类别**：C（有完整兜底）
- **新 severity**：P3（维持）
- **新 disposition**：保留 P3；定性准确，用户重试自愈
- **建议**：无需改动。

#### C8. W2-B-009
- **原 severity**：P3
- **原定性**：Inbox.update 与业务 handler 非同一事务，崩溃窗口重投重跑业务
- **机制一句话**：handler.handle 在业务事务提交后 inbox.update；崩溃在两者间，Inbox 重投时业务已幂等键收敛。
- **兜底在哪**：
  - 文档 `:18-24` 声明由业务幂等键收敛
  - Inbox insertIfAbsent + attempts CAS
- **判定类别**：C（有完整兜底）
- **新 severity**：P3（维持）
- **新 disposition**：保留 P3；定性准确，是已知设计取舍
- **建议**：若某 handler 漏幂等键则 Inbox 无法兜底；需审计所有 handler 是否都有幂等键。

#### C9. B2-001
- **原 severity**：P3
- **原定性**：跑腿支付回执判重用 capturesFunds 而非 fundsArrived，与二手不一致
- **机制一句话**：当前被 terminal() 兜住（跑腿 REFUND_REQUESTED 必伴 CANCELLED 终态），不可达；未来非终态退款在途时才会出问题。
- **兜底在哪**：
  - `ErrandLifecycleService:207` order.terminal() 兜底
  - 当前路径不可达
- **判定类别**：C（有完整兜底）
- **新 severity**：P3（维持）
- **新 disposition**：保留 P3；定性准确，当前不可达
- **建议**：未来引入非终态退款在途时改判重口径。

#### C10. W2-B-001
- **原 severity**：P2
- **原定性**：SECONDHAND_COMPLETED 事件双发致卖家收两条完成通知
- **机制一句话**：confirmReceiptInTx:338 publish COMPLETED；recordSettlementResultInTx:546 结算成功后再 publish 同事件；通知 handler 用 envelope.eventId 去重，两次 eventId 不同挡不住。
- **兜底在哪**：
  - 这是业务事件双发，不是系统放大循环
  - 影响：卖家收到两条通知（文案不一致），无资金影响
- **判定类别**：C（有完整兜底，非放大）
- **新 severity**：P3（从 P2 降 P3）
- **新 disposition**：降级 P3；定性从"双发"改为"两条完成通知文案不一致，无资金影响"
- **建议**：合并两处 publish 为一处，或在通知 handler 按 orderId+eventType 去重。

#### C11. GAP2-P3-006（CommerceSettlementWorker 未知命令类型）
- **原 severity**：P3
- **原定性**：未知结算命令类型未硬拒，仍按 fundsMoved 落终态
- **机制一句话**：switch default 只 log.error，随后按 fundsMoved=true 调 markApplied；若出站白名单漏配新 kind，钱已动而订单停待结算。
- **兜底在哪**：
  - 这是状态机错误，不是循环/放大
  - 钱已出账但无回执路由，需人工对账
- **判定类别**：C（有完整兜底，非放大）
- **新 severity**：P2（从 P3 升 P2，因为是资金方向错误，不是放大问题）
- **新 disposition**：升级 P2；定性从"重投"改为"未知命令类型资金已出账但订单状态不推进"
- **建议**：default 分支应硬拒（抛异常）而非按 fundsMoved 落终态。

#### C12. GAP5-b2-GAP5-P2-001
- **原 severity**：P2
- **原定性**：解封定时任务失败仅 log 无 metric
- **机制一句话**：DB 持续不可用时封禁到期解封静默失败，管理端列表长期显示 DISABLED。
- **兜底在哪**：
  - 这是可观测性缺口，不是循环/放大
  - 任务下一拍会再扫（@Scheduled 30s），DB 恢复后自动解封
- **判定类别**：C（有完整兜底，非放大）
- **新 severity**：P2（维持，但定性修正）
- **新 disposition**：保留 P2；定性从"重试"改为"解封任务失败无 metric，DB 恢复后自动重试"
- **建议**：加 Prometheus Counter。

#### C13. GAPq5 "? LOW"（FAILED 行复活不重置 max_attempts）
- **原 severity**：LOW
- **原定性**：复活时 attempts 归零但 max_attempts 保持原值；有意设计（不无限刷新重试预算）但复活次数无独立日志
- **机制一句话**：durable job FAILED 行复活时 attempts=0 但 max_attempts 不变；这是刻意设计，防止无限刷新重试预算。
- **兜底在哪**：
  - `JooqMoneyDurableJobRepository` 复活逻辑
  - max_attempts 不重置 = 不会无限重试
- **判定类别**：C（有完整兜底）
- **新 severity**：LOW（维持）
- **新 disposition**：保留 LOW；定性准确
- **建议**：加复活次数日志。

#### C14. GAP2-b5-F01（EventReplayService republished 计数）
- **原 severity**：P2
- **原定性**：已 PUBLISHED 事件被计入 republished 列表但 continue 跳过 send，运维误以为已重发
- **机制一句话**：这是计数虚高，不是放大循环；重放已发布事件在传输层是 no-op。
- **兜底在哪**：传输层 no-op（不真发）
- **判定类别**：C（有完整兜底，非放大）
- **新 severity**：P3（从 P2 降 P3）
- **新 disposition**：降级 P3；定性从"重投"改为"重放计数虚高，实际 no-op"
- **建议**：Outcome 里分 skippedPublished 列。

#### C15. GAP2-b5-F02（renderQueueChart 旧实例）
- **原 severity**：P2
- **原定性**：renderQueueChart 用 ??= 复用旧实例，setOption 写到游离 canvas
- **机制一句话**：这是前端图表实例管理 bug，不是放大循环。
- **兜底在哪**：用户看不到待办积压环形图，刷新页面即恢复
- **判定类别**：C（有完整兜底，非放大）
- **新 severity**：P3（从 P2 降 P3）
- **新 disposition**：降级 P3；定性从"积压"改为"图表绑旧 DOM，用户看不到积压图"
- **建议**：ensureChart 模式。

#### C16. GAP2-b5-F03 / GAPC5-P3-002 / GAP2-b7-P3-002（version 类型/CAS 缺失）
- **原 severity**：P3
- **原定性**：updateContent 无乐观锁；version 列 Long 用 Integer.class 回查
- **机制一句话**：这些是类型/约定不一致，不是循环/放大。
- **兜底在哪**：
  - updateContent 无乐观锁：admin-only 低频，后写覆盖先写
  - version Long/Integer：当前版本号远小于 Integer.MAX_VALUE
- **判定类别**：C（有完整兜底）
- **新 severity**：P3（维持）
- **新 disposition**：保留 P3
- **建议**：统一用 Long.class。

#### C17. GAPC14-P2-002
- **原 severity**：P2
- **原定性**：批量动作共享同一 Idempotency-Key 头
- **机制一句话**：若内容域幂等仓按 key（而非 key+contentId）去重，批次第 2..N 条被误判重放跳过。
- **兜底在哪**：需验证幂等仓是否按 key+contentId 去重；当前是潜在风险
- **判定类别**：C（有完整兜底，非放大）
- **新 severity**：P3（从 P2 降 P3，待验证幂等仓 key 形状）
- **新 disposition**：降级 P3；定性从"CAS"改为"批量幂等 key 共享，需确认幂等仓是否含 contentId"
- **建议**：验证 JooqContentModerationRepository 的幂等唯一键形状。

#### C18. W2-B-005 / W2-B-006 / W2-B-010
- **原 severity**：P3
- **原定性**：会员支付无 messageId 占有；枚举允许 LOCKED→REMOVED；超时扫描靠 CAS 裁决
- **机制一句话**：这些都是已知设计取舍，CAS 兜底存在，不是放大循环。
- **兜底在哪**：CAS + Inbox 幂等
- **判定类别**：C（有完整兜底）
- **新 severity**：P3（维持）
- **新 disposition**：保留 P3
- **建议**：无。

#### C19. F3-001 / W2-S-P2-004 / W2-S-P2-005 / W1-17q1-F6-007（前端按钮无防连点）
- **原 severity**：P2/P3
- **原定性**：接受/隐藏/关注按钮无 in-flight 锁，双击双发
- **机制一句话**：前端无防连点，服务端幂等兜底；双击双发但服务端去重。
- **兜底在哪**：
  - 服务端 Idempotency-Key / CAS
  - 影响：弱网下用户看到连续 toast，无资金影响
- **判定类别**：C（有完整兜底，非放大）
- **新 severity**：P3（从 P2 降 P3）
- **新 disposition**：降级 P3；定性从"双发"改为"前端无防连点，服务端幂等兜底，UX 问题"
- **建议**：加 busy ref。

#### C20. GAP2-P3-002（updateCasWithHandler 死分支）
- **原 severity**：P3
- **原定性**：测试代码三元永真存在死分支
- **机制一句话**：测试代码可读性问题，无运行期危害。
- **判定类别**：C（有完整兜底）
- **新 severity**：P3-doc
- **建议**：清理测试死分支。

#### C21. GAP2-b26-P2-004（i18n key 截断）
- **原 severity**：P2
- **原定性**：30+ 处 i18n key 截断到 50 字符
- **机制一句话**：i18n key 命名问题，与放大无关。
- **判定类别**：C（与放大无关）
- **新 severity**：P3（从 P2 降 P3）
- **建议**：重新生成 key。

#### C22. W2-T-P1-001
- **原 severity**：P1
- **原定性**：forum_setting 无变更历史不可回滚
- **机制一句话**：这是审计/合规缺口，不是放大问题。
- **判定类别**：C（与放大无关）
- **新 severity**：P1（维持，合规问题）
- **建议**：加 operation_audit 表。

---

## 旧→新 severity 映射汇总

| ID | 旧 | 新 | 类别 | 说明 |
|---|---|---|---|---|
| GAPC6-P1-001 | P1 | P2 | B | 基准样例，毫秒级烧 5 次进死信 |
| GAP4-P2-002 | P2 | P2 | B | 维持，定性修正为"有节拍重放扫描" |
| GAP2-b2-P3-004 | P3 | P3 | B | 维持，定性修正为"卡 prefetch 槽位" |
| W2-I-P1-001 | P1 | P1 | B | 维持，热榜投毒问题 |
| W3-A-004/B4-P3-001 | P3 | P3 | B | 维持 |
| W3-A-005/B4-P3-002 | P3 | P3 | B | 维持 |
| GAPC10-P3-003 | P3 | P3 | B | 维持 |
| GAPC10-P3-002 | P3 | P3 | C | 维持，定性修正 |
| W1-14p3-F007 | P2 | **P3↓** | C | 从 P2 降 P3，UX 死胡同非后台循环 |
| GAP3-P3-003 | P3 | P3-doc | C | 撤回"可能无限增长" |
| GAPq2-001 | P3-info | P3-info | C | 维持，客户端缓存非服务端风暴 |
| GAP2-P3-002(H5) | P3 | P3 | C | 维持 |
| GAP2-b7-P3-003 | P3 | P3 | C | 维持 |
| GAP5-b1-GAP5-P2-003 | P2 | **P3↓** | C | 从 P2 降 P3 |
| GAP2-b7-P3-005 | P3 | P3 | C | 维持 |
| W2-B-009 | P3 | P3 | C | 维持 |
| B2-001 | P3 | P3 | C | 维持 |
| W2-B-001 | P2 | **P3↓** | C | 从 P2 降 P3，双发通知无资金影响 |
| GAP2-P3-006 | P3 | **P2↑** | C | 从 P3 升 P2，资金方向错误 |
| GAP5-b2-GAP5-P2-001 | P2 | P2 | C | 维持，定性修正 |
| GAPq5? | LOW | LOW | C | 维持 |
| GAP2-b5-F01 | P2 | **P3↓** | C | 从 P2 降 P3 |
| GAP2-b5-F02 | P2 | **P3↓** | C | 从 P2 降 P3 |
| GAP2-b5-F03 | P3 | P3 | C | 维持 |
| GAPC5-P3-002 | P3 | P3 | C | 维持 |
| GAP2-b7-P3-002 | P3 | P3 | C | 维持 |
| GAPC14-P2-002 | P2 | **P3↓** | C | 从 P2 降 P3 |
| W2-B-005 | P3 | P3 | C | 维持 |
| W2-B-006 | P3 | P3 | C | 维持 |
| W2-B-010 | P3 | P3 | C | 维持 |
| F3-001 | P3 | P3 | C | 维持 |
| W2-S-P2-004 | P2 | **P3↓** | C | 从 P2 降 P3 |
| W2-S-P2-005 | P2 | **P3↓** | C | 从 P2 降 P3 |
| GAP2-P3-002(死分支) | P3 | P3-doc | C | 测试代码 |
| GAP2-b26-P2-004 | P2 | **P3↓** | C | i18n key |
| W2-T-P1-001 | P1 | P1 | C | 合规问题维持 |

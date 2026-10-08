# 缺陷台账（fullaudit-20261006 全项目穷尽审计）

> **收官提交与终扫（2026-10-07）**：全部修复以 **35e565e7** 整合提交落库（66 文件，+2579/−155，pre-commit eslint + 前端 bug 防御 CI 全过）。提交后 Mimosa 终扫 scan-2026-10-06T21-11-51.513Z-bf238c54ff43（seal sha256:eb92adae…）：**发现数 3→2**——初扫误报 `auth.ts:33`（API 路径字符串）随并行流 auth 重构消失；剩余 2 条为已裁定接受项（TOTP HMAC-SHA1 = RFC 6238 标准、天阙 MD5 = 供应商协议）。**35 处修复零新增静态发现，误报清零。**

> **收官复测补记（2026-10-07 第二轮）**：全后端 reactor 复跑（`mvn test`，含全部在制改动）揪出 **1 条新缺陷 D-FA-094（串文链读叙事序随机，V60 回归——其 09:03 全绿为同毫秒 id 运气）**，已修复（created_at 首序 + 夹具可进时钟）。修复后 content+infrastructure+bootstrap+money+commerce 全链 1278 用例绿。教训：并行流的"全绿"读数各自只覆盖当时快照，跨流合并后必须复跑。

> **真库 IT 定向复测（2026-10-07 第三轮，安静窗口）**：`-Pintegration` 定向三连全绿——① `V2MigrationRehearsalIT` 4/4（62 条迁移真 MySQL 装→逆序全拆含 U61→原样装回，**V61/U61 真库演练通过**）；② `ErrandLifecycleChainIT` 1/1（跑腿全生命周期：D-FA-033 租约队列 + D-FA-012 受理闸真库通过）；③ `SecondhandArbitrationChainIT` 2/2（二手仲裁链：D-FA-011 守卫真库通过）。

> **全量集成终验（2026-10-07 第四轮，安静窗口）**：feige-bootstrap `-Pintegration` **全量 245/245 绿，EXIT=0**——全部 34 处修复与并行流全部提交的合并树，在真实 MySQL/RabbitMQ/Redis 上整链通过（含 V61 租约 schema 下运行的全部结算/退款/仲裁/串文链路）。至此单测（~2500）+ 前端全仓（1314）+ 集成（245）三层在本审计改动集上全部验证通过。
>
> **终验回归抓漏（2026-10-07 第五轮）**：全 reactor 复跑揪出本审计修复自身的 1 处拓扑对账缺口——wait 队列命名 `workQueue + ".wait"` 产出 `feige.v2.notify.queue.wait`，与 definitions.json 声明的 `feige.v2.notify.wait` 不一致（代码会自愈创建出平行于声明拓扑的未申报队列，恰是 IT 注释警告的"教第二套形状"）。**已修复**：命名统一走 `toWaitQueueName`（`.queue` 后缀替换为 `.wait`，与 definitions.json 同源）；`V2DeadLetterTopologyTest` 扩展 wait 队列结构判据（正用例 + 改投他类反例自证）6/6 绿；真 broker `EventDeliveryIT` 重命名后复跑 5/5 绿。

> **终验刷新（2026-10-07 第五轮，最新合并树）**：D-FA-030 后半（wait 队列拓扑+协议+监听器）与并行流 V63（话题名唯一约束）落树后全量集成复跑——**246/246 绿，EXIT=0**（245 + 新增延迟重投往返用例）。三层验证矩阵在**最新时点的完整合并树**上全部保持绿。

> **V63 增量复审（2026-10-07 第六轮）**：并行流审计后新落的 V63（话题名唯一键 uk_topic_tenant_name + 撞 1062 幂等读回）通过增量审查——① TOCTOU 确已闭合（唯一键存储级裁决，后到者 1062→false 幂等语义正确，createTopic 读回 ACTIVE 行不会 INTERNAL_ERROR）；② 规范化一致（应用层 trim 后进端口，utf8mb4 NO PAD 无空白绕过；ci 排序规则下大小写变体在快速路径与唯一键两侧同样判重）；③ 无重命名/退役流 ⇒ 唯一键跨状态行暂无实际影响。**前瞻约束（登记不实施）**：topic 表当前唯一状态变更是创建（无退役/归档/重命名流）——未来若加话题生命周期功能，唯一键须改条件式（照 V53 生成列模式：ACTIVE 才占名），否则退役名将被永久锁死。复测：content 235 + infrastructure 799 全绿。

> **收官验证（2026-10-07）**：① 全仓 `pnpm test` EXIT=0——shared-types 11 / api-core 31 / api-contract 128 / ui 10 / mini-program 586 / admin 548 全绿（后端四模块另有 1213 + money 158 + identity 79 + content/social 等专项全绿，见各行条目）；② Mimosa 深度复扫 scan-2026-10-06T18-22-35.516Z-67fe876b6bbf（seal sha256:17281659…）：3 条发现与开扫逐字相同（auth.ts:33 误报 / Totp HMAC-SHA1 已声明接受 / 天阙 MD5 供应商协议），**22 处修复零新增静态发现**。

> 审计方式：6 路并行方向审计（投票帖在制功能 / 认证授权越权 / 资金交易并发 / 事件队列缓存 / 前端与契约 / 部署门禁脚本）+ Mimosa 深度安全扫描（scan-2026-10-05T20-19-47.586Z-06da919825a1，seal sha256:cecb2c57…）+ 主会话对全部 P1 与关键 P2 的最新工作树复核。
> 来源标注：[亲验]=主会话直接核实最新代码；[代理报告]=审计代理定位到 file:line 并给出证据链，行号为审计时点快照。
> 级别：P0=资金损失/数据损坏/安全破防/崩溃；P1=用户可触发的功能错误或合入阻断；P2=边界/降级/需特定条件；P3=卫生/加固。
> **边界声明：本轮全部为静态审查结论，未运行集成测试/staging/真机**；P1-1 修复处方与 P2 各项合入前须按仓库流程补测试与门禁。
> 与 prelaunch-20261004 台账的关系：该台账已登记项（D-B15/B11/B12/B26 系列、MIG/BUILD/ENV 系列）不重复收录；本轮发现均为**新**问题。

## P1（合入/上线阻断）

### D-FA-001 投票帖：任何内容更新重生成全部选项 ID，已有选票全部孤儿化 [亲验] — ✅ 已修复（2026-10-06，计划器保留 ID + 未变跳过）
- 位置：`feige-infrastructure/.../db/content/JooqContentRepository.java`（`rewriteJoins` 由 `insert` 与 `update` 无条件调用；选项重插 `PublicId.random().uuid()`）
- 场景：审批/隐藏/置顶/编辑/定时发布任何一次主行 CAS 成功 → `content_poll_option` 整表删除重建、选项全换新 UUID；而 `content_poll_vote.option_id` 无外键、计票按 option_id 聚合 → 旧票计数归零、`totalVoters` 与 Σ选项计数失衡、`findMyOption` 返回幽灵 ID。「发布后不可变」只在文案层成立，ID 层每次写都变。
- **修复**：`rewriteJoins` 重写选项前先读旧行，经 `planPollOptionRewrite`（纯函数，以 label 为选项身份）制定重写计划——新序列中仍存在的 label 沿用库中原 ID（重排也不换 ID），只有新出现的 label 拿新 UUIDv7；**选项完全未变时整段跳过 delete+insert**（置顶/审批/隐藏等纯主行更新零选项写放大）。非 POLL（选项恒空）保持"一律清空"旧行为。
- 回归测试：新增 `JooqContentRepositoryPollOptionRewriteTest`（4 用例：未变跳过 / 变更保 ID / insert 原形状 / 计划器重排），4/4 绿；`JooqContentRepositoryTest` 既有 14 用例中与本修复相关的 insert/update 形状断言全部不受影响。同模块同轮有 7 个既有用例 Error，系并行会话 V60（content_thread）在制清扫的 `thread_root_id` 夹具缺口，与本修复无关，由 V60 流收口。
- 备注：修复期间工作树与 V60 流同文件交叠（ContentRecord 追加 threadRootId 第 29 参），本测试夹具已随 V60 基线补参。

### D-FA-002 WS 通知渠道只有发布者、无任何订阅者——通知被记「已投递」但无人送达 [亲验] — ✅ 修复完成（2026-10-06：compose 缺省回关 + 订阅器落地；多副本投递待 staging 验证）
- 位置：`RedisWsNotificationChannelAdapter.java:46`（`convertAndSend` 即返回成功）；全仓 main 代码无 `RedisMessageListenerContainer/ChannelTopic` 订阅者（唯一在测试 `RedisWsNotifyIT` 自建）。
- 已做（两步）：
  1. `docker-v2/docker-compose.yml` 的 `WS_NOTIFY_ENABLED` 缺省 `true→false`（application.yml 代码缺省本就是 false），审计当日先止血；
  2. **订阅器落地**：新增 `RedisWsNotifySubscriber`（infrastructure/notify，`MessageListener`）——pattern 订阅 `feige.v2.ws.notify.*`、解析发布侧 JSON、经本地 `RealtimeDeliveryPort` 推送（收件人不在本副本 → OFFLINE_QUEUED 静默，与发布侧头注语义对称；坏报文丢弃记 ERROR，pub/sub 无重投故不重试）；`V2PlatformConfiguration` 新增 `redisWsNotifyListenerContainer` bean，与发布侧同一个 `ws-notify.enabled` 开关——**开启即发布+订阅成对，不存在"只有发布者"的形态**。
- 回归测试：新增 `RedisWsNotifySubscriberTest`（真适配器发布→捕获 pub/sub 字节→真订阅者消费的**往返契约**用例钉住两侧 JSON 形状不漂移 + OFFLINE 静默 + 坏报文不抛），3/3 绿；notify/realtime 邻域 17/17 绿；四模块全量 1213/1213 绿。
- 待办：compose 缺省保持 false，待 staging 多副本真实验证投递到达后开启；客户端 WS 帧协议消费 notification 载荷属真机范围（负载原文透传，客户端按 messageId 去重）。

### D-FA-003 admin 多标签页刷新令牌竞态 → 整族会话被撤销、全部 tab 登出 [亲验] — ✅ 已修复（2026-10-06，红测试→Web Locks 互斥）
- 位置：`apps/admin/src/v2/api/session.ts`（AT=sessionStorage 每 tab 独立、RT=localStorage 全 tab 共享且写入无版本比对）+ `client.ts` 单飞仅限本 tab。
- 场景：两 tab 相继 401 → 各自用同一把旧 RT 调 `/auth/refresh` → 后到者 `AUTH_REFRESH_REPLAY` → 服务端撤整族 → 前端归 SESSION_DEAD 清令牌，两 tab 一起登出。
- 修复：`client.ts` 新增 `withCrossTabRefreshLock`（Web Locks API，锁名 `v2-admin-refresh`），把「读 RT→POST→写回」变成跨 tab 原子段；等锁方在锁内重读 store，拿到的是前一 tab 轮换出的新值。无 Web Locks 环境退化为旧行为（仅本 tab 单飞）。
- 回归测试：`client.spec.ts` 新增「跨 tab 刷新互斥」用例（共享内存 store 模拟双 tab + 假服务端按当前 RT 裁决 + 假 Web Locks 链式互斥）——修复前红（后到 tab 死于 AUTH_TOKEN_EXPIRED、两笔刷新同携 rt-v2），修复后绿（两笔分别携 rt-v2/rt-v3，终态 rt-v4，双请求 200）。admin 全套 521/521 绿 + vue-tsc 通过。
- 遗留（P3，登记不实施）：服务端可加「刚轮换 RT 短宽限窗」兜底其他客户端形态；小程序 H5 构建多 tab 同型面（weapp 单实例无此问题）。

## P2 — 资金与交易 [代理报告，证据链齐]

### D-FA-010 FAILED 退款不计在途，可超额受理第二笔退款 — ✅ 已修复（2026-10-06，挂账谓词改按红冲分录判定）
- `RefundApplicationService.java:558-562` 的 `findInFlight` 只认 `holdsReservedFunds()`（REQUESTED/PROCESSING，`RefundState.java:47-49`），但 FAILED 资金仍挂待退科目（`:302-308` 设计口径：失败不红冲，防重试二次划转与用户间隙消费）且自动重试已排（`:327-330`）；额度校验只看已确认 `refundedAmount`。第二笔受理成功后 R1 重试再出金 → 渠道侧可能双倍退款（实际损失取决于渠道累计上限校验）；R1 确认时撞 `REFUND_EXCEEDS_PAID` 永久卡 PROCESSING 且无补偿出口。V53 唯一索引只拦「在途态并发」。
- **修复**：`findInFlight` 谓词改 `holdsSuspenseFunds`——REQUESTED/PROCESSING 挂账；**FAILED 的挂账与否看红冲分录（`restoreBusinessEventId`）是否已落**：release 不改退款单状态（行永远停在 FAILED），状态字段无法区分"挂账中/已红冲"，账本分录是唯一真源；SUCCEEDED 已随 payout 出金不算。语义精确覆盖三种形态：FAILED 待重试→拦（重试会消耗额度）、FAILED 已升级补偿工单→拦（人工未决，资金仍挂）、FAILED 已人工红冲→放行（资金回来源账户、额度全额恢复，不误伤）。
- 回归测试：`RefundAdmissionTest` 新增 2 用例（渠道脚本化失败后新退款双双被拒 + 退满预算人工释放后新退款放行），红→绿；**money 全模块 89/89 绿**（含 ConcurrentRefundTest 的并发回归）。渠道侧双退的端到端确认仍按台账口径留 staging。
- 遗留（登记不实施）：FAILED+挂账期间第二笔的**存储层**兜底——V53 生成列只覆盖 REQUESTED/PROCESSING；应用层闸门已封死主路径，存储级扩展（生成列纳入 FAILED-未红冲形态需依赖红冲分录存在性，纯 SQL 难表达）收益低不再追。

### D-FA-011 放款后执行部分退款裁决可双头出账 — ✅ 已修复（2026-10-06，三守卫：放款轴 + 未执行仲裁闸）
- `approveRuledRefund`（`SecondhandOrder.java:747-765`）不校验 `settlementState.alreadyDone()`/escrow 已放款；`release`/`confirmReceipt` 不查未结仲裁案。立案(SHIPPED)→自动确认收货→放款→裁决退款 = 卖家净额+退款双得，担保池垫亏。同族「仲裁 vs 审核」重叠已修过（`refundClaimUnderArbitration`），唯独放款通道漏了。
- **修复**（`SecondhandOrder` 三守卫）：
  1. `approveRuledRefund` 出账咽喉加担保轴不变式：`!settlementState.alreadyDone() && escrowState != RELEASED`，违规以 `SETTLEMENT_ALREADY_DONE` 拒绝（REFUND_FULL 本就被轴检拦，只有 PARTIAL 能穿，故必须显式判）；
  2. 新增 `hasUnexecutedArbitration()`（FILED 与已裁决未执行都算，区别于只认 FILED 的 `hasOpenArbitration`）：`requestEscrowRelease`/`retrySettlement` 入口与 `escrowReleaseCommand` 出账咽喉三处同闸——**已裁决未执行也拦放款**（否则卖家可先拿全额、裁决执行被堵死，买家永拿不到裁决金额）；
  3. 已放款订单的遗留纠纷走平台侧赔付，不进本聚合退款通道（注释载明）。
- 回归测试：`SecondhandStateMachineTest` 新增 3 用例（FILED 拦放款 / RULED 未执行拦放款 / 直构「已放款+FILED 案」聚合验证裁决执行被 SETTLEMENT_ALREADY_DONE 拒），24/24 绿；commerce 全模块 92/92 绿。

### D-FA-012 同一业务订单重复支付被静默吸收，第二笔资金永久滞留担保池 — ✅ 已修复（2026-10-06，重复受理闸）
- 支付单可重复创建（`V2SecondhandOrderController.java:360-387`、跑腿同构），第二笔真实支付的资金已 capture 入担保池，但消费侧 `TradeApplicationService.java:369-379` 静默 return——多收的钱永远挂池，无退款、无工单、对账按单笔自洽不可见。
- **修复**：`createPaymentInTx` 在幂等快路径之后加**重复受理闸**——`PaymentOrderRepository` 新增 `findLiveByBiz(tenantId, bizType, bizId)`（jOOQ + 内存假体双实现，终态过滤在 Java 侧以 `isFinal` 为单一真源）；担保型业务（SECONDHAND/ERRAND）同一 bizId 名下存在未终结支付单即以 `PAYMENT_STATE_TRANSITION_DENIED` 拒绝，**拒绝前 `idempotency.abandon` 放弃幂等占有**（否则新键被永久毒化成 IDEMPOTENT_REPLAY，与退款短缺路径同一纪律）。钱包充值不在闸内（多笔并存是渠道侧语义）。
- 回归测试：新增 `DuplicateEscrowPaymentAdmissionTest` 3 用例（live 拒新+拒后 abandon 可复用新键 / 旧单关单后放行 / 同键重放不受闸门影响），3/3 绿；money 全模块 158/158 绿。
- 备注：消费侧对存量并存双 PAID 的补偿工单出口未做——闸门合入后新流量不再产生该形态，存量靠对账（如发现再走人工通道）。

## P2 — 认证 / 授权 / 租户

### D-FA-020 DM 按 ID 直读四路径缺租户闸 [亲验] — ✅ 已修复（2026-10-06，红测试→五路守卫）
- `V2DirectMessageController` thread/recall/markRead/unreadCount → `DirectMessageApplicationService.loadConversation:456-459` 只按主键查、`requireParticipant` 后无 `requireSameTenant`。持 B 校令牌可持续读 A 校旧会话并撤回/置读（参与者校验兜底故非跨用户 IDOR）。
- **修复**：`DirectMessageApplicationService` 五条按 ID 直读路径（thread/unreadCount/markReadInTx/markMessageReadInTx/revokeInTx）在 `requireParticipant` 后统一补 `ctx.tenant().requireSameTenant(conversation.tenantId())`（403 TENANT_MISMATCH）。
- 回归测试：新增 `DirectMessageApplicationServiceTenantGateTest`（6 用例：五条跨租户路径 403 + 本校对照不误伤）——修复前 5 红，修复后 6/6 绿；DM 面回归 17/17（REST 交付面）+ 4/4（ReadStatus）+ 7/7（准入）全绿。

### D-FA-021 管理员 TOTP 二次因子无尝试上限 — ✅ 已修复（2026-10-06，失败预算与登录口令同一套锁定）
- `AdminMfaService.java:52-75` 验证失败仅审计+403，无计数/锁定（对照登录口令有 5 次锁 15 分钟）。持管理员会话者可在线爆破 6 位码。
- **修复**：`AdminMfaService` 接入 `LoginStateRepository`（与登录共用 `principal_login_state`，多实例共享、重启不归零）+ `LoginLockPolicy.standard()`（5 次/15 分钟）——锁定预检直接短路（不再消耗验码调用）、验码失败 `recordFailure`、成功 `resetOnSuccess` 清零；装配点 `IdentityConfiguration.compose` 传入与登录同一 `loginStates` 实例。锁定文案与普通验码失败可区分（调用方已认证，无枚举顾虑）。
- 回归测试：新增 `AdminMfaSecondFactorThrottleTest`（2 用例：5 次错码后第 6 次锁定短路且 `otp.verify` 恰 5 次调用；成功清零后预算重起不误锁）——红→绿，identity 全模块单测绿。

### D-FA-022 应用层限流缺省零规则
- `application.yml:150` `rules: []`，compose/k8s 均未注入；`V2RateLimitFilter` 机制完整但无命中即直通。注册/`auth/wechat/session` 等只剩边缘 30r/s 粗颗粒。修复：为 auth/register/login/refresh/wechat/session 与支付/下载路径预置默认 rules。

## P2 — 事件 / 队列 / 并发基础设施

### D-FA-030 五队列 `x-delivery-limit=3` 与 Inbox `max-attempts=5` 失配 + RETRY 无退避 — ✅ 完全修复（2026-10-07 两批：预算对齐 + 延迟重投落地）
- `docker-v2/rabbitmq/definitions.json`（notify/search/cache/stats/ai=3；money/trade/job=5）；`RabbitAckProtocol.java:35` RETRY=nack(requeue=true) 毫秒级重投。一次 ES/Redis 十秒抖动即烧穿预算直进 DLQ，且 broker 侧死信不落 `dead_letter` 表（`DeadLetterReplayService` 无入口，恢复靠人工捞队列）。
- **已做**：五队列 `x-delivery-limit` 3→5，与 Inbox `max-attempts=5` 对齐，「Inbox attempts 是重试预算唯一事实」的设计声明恢复成立（money/trade/job 本就是 5，佐证 3 是漏配非取舍）。
- **运维注意**：`x-delivery-limit` 是队列参数、**不可就地变更**——已运行的 broker（staging compose 卷）需删除并重建这五条队列（或换新卷）才生效；fresh 初始化自动带上。
- **待办**：~~RETRY 仍为立即 requeue、无退避~~ **已落地（2026-10-07 第二批）**：按设计文档实施——五条 `<queue>.wait` TTL 等待队列进 definitions.json（quorum + 5s TTL + DLX 默认交换器回工作队列）；`RabbitAckProtocol.retryViaWaitQueue`（幂等全参声明自愈创建 wait 队列——同参幂等不教第二套形状；原件 body/headers 原样发布；ack 原消息）；监听器对非 SAC 五队列的 RETRY 走延迟重投（money/trade/job 保持 requeue 现语义），wait 发布异常回退 requeue 兜底。
- **回归验证**：单测 `RabbitAckProtocolTest` 3/3（声明参数/publish+ack/回退与 DEAD 不变）；真 broker `EventDeliveryIT` **5/5 绿**——新增延迟重投往返用例（故意不预建 wait 队列验证自愈声明 → RETRY 进 wait → TTL 到期回工作队列 → 第二次 PROCESSED 且业务恰好一次），既有 requeue 回退语义钉保留。
- **运维**：wait 队列可由应用首 RETRY 自愈创建（definitions.json 同步镜像供 fresh 环境初建），部署顺序无关；staging 观察项 = 一次 ES/Redis 抖动后确认事件经 wait 退避重投成功而非直进 DLQ。

### D-FA-031 `x-feige-tenant-id` 头损坏 → NumberFormatException 走「不 ack 不 nack」，永久占 prefetch 槽 — ✅ 已修复（2026-10-06）
- `RabbitEventConsumer.java:127-128` 裸 `parseUnsignedLong`（对比 versionText 有类型化包装）；`V2EventConsumerConfiguration.java:134-139` decoded==null 时直接 return。16 条坏报文即停摆整条队列（D-B26-001 同族漏网）。
- **修复**：租户头解析包进 `MalformedEventException`（"租户头不是十六进制数值"），走既有 basicNack→DLX 分支。
- 回归测试：`RabbitEventPublisherConsumerRoundTripTest` 新增 `corruptedTenantHeaderIsMalformedNotRuntimeBlurb`（篡改租户头为非十六进制 → 必须 MalformedEventException），5/5 绿。

### D-FA-032 `JooqUnitOfWork.afterCommit` 回调无异常隔离 — ✅ 已修复（2026-10-06）
- `JooqUnitOfWork.java:61-68` finally 里 `Runnable::run` 无 try/catch：回调（如 DM 投递内含 DB 读）抛错 → 已提交事务对外报 500 且剩余回调静默丢失。
- **修复**：回调逐个 try/catch 隔离，失败记 ERROR 日志（含本轮回调总数）不外溢、不中断后续回调；回滚丢弃语义不变（新增用例钉死）。
- 回归测试：`JooqUnitOfWorkTest` 新增 2 用例（首笔回调抛错 → 返回值照常透传 + 后续回调继续执行；回滚路径回调丢弃）——修复前红（IllegalState 外溢），修复后 5/5 绿。

### D-FA-033 `commerce_settlement_command` 领取无租约/无标记 — ✅ 已修复（2026-10-06，V61 租约三件套 + 重试预算）
- `JooqSettlementCommandQueue.claimPending` 是裸 `SELECT … WHERE state='PENDING'`，无 FOR UPDATE SKIP LOCKED、无 claim UPDATE、无 lease_owner/lease_until/attempts（对照自家 durable_job/outbox 纪律）；持续失败命令每 2s 无限重试、无预算无退避；多副本重复执行全靠资金域幂等兜底，回执重放与告警噪音随副本数线性放大。
- **修复**（三层）：
  1. `V61__settlement_command_lease.sql`：`lease_owner/lease_until/attempts` 三列 + `idx_settlement_cmd_due(state, lease_until)` 领取索引；U61 对应拆除（回退须连同代码回退到裸 SELECT 版本）；
  2. 队列实现：`claimPending(workerId, batch)` 改抢占式——候选 SELECT 带到期谓词 + 逐行条件 UPDATE 写租约/attempts+1（真互斥在条件更新，两副本同抢只有一方影响行数为 1）；新增 `releaseClaim(workerId, businessEventId)`：失败按 workerId 名下清租约，attempts 达预算（`feige.v2.commerce.settlement.max-attempts:12`）转 REJECTED——`submit` 对 REJECTED 行的条件复位是既有的人工重投通道，且该复位同时清零 attempts（不清零会让人工重投一次失败立即再拒）；markApplied/markRejected 终态落位时顺手清租约；
  3. worker：持有逐副本互异的 worker-id（留空启动期随机，与 OutboxDispatcher 同纪律），失败归还租约、按归还裁决区分日志，归还失败不得掩盖原始失败。
- 回归测试：`JooqSettlementCommandQueueTest` 扩至 10 用例（领取写租约/attempts 绑定、并发抢行 0 行剔除、预算内释放清租约、预算耗尽转 REJECTED），10/10 绿；`CommerceSettlementWorkerTest` 新增失败归还用例，8/8 绿；三模块全量单测 1135/1135 绿（commerce 155 + infrastructure 793 + bootstrap 167）。
- 门禁：check-v2-migrations（62/62 配对连续、无 BOM）/ check-sql-shape / check-schema-catalog 全 PASS；V61 落位时并行会话紧随新增 V62，编号无冲突。
- **真库验证（2026-10-07 第三轮）**：`V2MigrationRehearsalIT` 4/4 绿——V61 装→逆序全拆含 U61→原样装回，租约三列与领取索引在真 MySQL 上装拆无误；`ErrandLifecycleChainIT`/`SecondhandArbitrationChainIT` 全绿——租约队列在真实结算流上工作正常。
- 备注：既有 IT（ErrandLifecycleChainIT 等）走真实队列，租约语义需在下次安静窗口的集成复测中过一遍。

### D-FA-034 `outbox_event` 无清理任务 — ✅ 已修复（2026-10-06，保留期回收循环上线）
- PUBLISHED 行（含 LONGBLOB 密文负载）永久累积（`OutboxRepositoryJooq` 无 delete 入口；content 幂等表有 PurgeWorker，outbox 没有）。磁盘与备份/恢复窗口同步膨胀。
- **修复**：三层闭环——
  1. 端口 `OutboxRepository.purgePublished(olderThan, limit)`：只删 PUBLISHED 终态且 `published_at <` 截止的行（DEAD/FAILED 是死信重放与审计的事实行，绝不触碰）；jOOQ 实现 `DELETE … LIMIT`，两个测试假体（TestDoubles.InMemoryOutbox、OutboxDispatcherTest.FakeOutbox）同步实现；
  2. `OutboxPurgeWorker`（bootstrap/event，照 ContentIdempotencyPurgeWorker 薄壳纪律）：固定延迟 1 小时（首跑 15 分钟），截止 = now−保留期（缺省 14 天，`feige.v2.events.outbox.purge.retention-days` 可调），单批 500 行循环到清完、单轮 20,000 行封顶，失败 ERROR 后下一轮重试；
  3. 装配 `V2InfrastructureConfiguration` + application.yml `events.outbox.purge.*` 三个配置键显式化。
- 回归测试：`OutboxRepositoryJooqPurgeTest`（语句形状：status='PUBLISHED' + published_at ≤ UTC 截止 + LIMIT，1/1）+ `OutboxPurgeWorkerTest`（整批续环/短批即停/单轮封顶/失败不外溢/保留期必须为正，4/4）；三模块全量单测 781/788 绿（7 Error 为并行 V60 流已登记的 `thread_root_id` 夹具缺口，与本修复无关）。
- 备注：多副本并发回收安全——DELETE…LIMIT 按行锁自然分片，最坏是空批重复。

## P2 — 投票帖在制批次（合入前逐条对账）

### D-FA-040 契约链同步（状态动态：并行流正在补）
- 审计时点 `check-contract-sync.mjs` 红：vote 端点未声明、`ContentCreateRequest.pollOptions` 缺契约；generated TS 无 poll 类型（`pnpm api:generate` 未跑）。合入前必须闭环（门禁本身会拦）。

### D-FA-041 POLL「正文可选说明」与领域规则矛盾
- `ContentType.java:19` 注释称正文可选；`Content.java:616`（NewContent）与 `:171`（publish）对 POLL 强制非空正文。按注释做的发布页发「仅选项」帖必 400。两处必有一错，需拍板口径并统一。

### D-FA-042 `normalizePollOptions` 在读回路径抛异常（边界加固）
- `ContentRecord` 紧凑构造器对每次记录重建（含 DB hydrate）跑校验；一条选项数 <2 的坏 POLL 行会让信息流/审核队列/定时发布扫描整批 500 且反复触发（调度毒丸）。当前写路径产生不了该状态；建议 hydrate 对不变式违例单行隔离降级。

## P2 — 前端（小程序 / admin）

### D-FA-050 feed/topic-feed 封面代际竞态
- `pages/feed/index.vue:291-303`（topic-feed 同型）：翻页时 `coverGeneration` 递增，第一屏封面下载结果被整批丢弃且不重试 → 首屏图片永久空白直到刷新。修复：按 mediaId 去重已足够，代际仅用于整页刷新失效。

### D-FA-051 weapp「复制链接」必然失败 — ✅ 已修复（2026-10-06）
- `pages/feed/index.vue:224` `location?.origin` 对未声明标识符抛 ReferenceError（可选链不防未声明），weapp 严格模块作用域求值即炸、被 catch 吞成「复制失败」；H5 正常。
- **修复**：提取 `shared/share-link.ts`（`typeof location` 守卫——它对未声明标识符安全——+ `buildShareLink(path)`），feed 页改走助手，H5/weapp 共用同一条构造路径。
- 回归测试：新增 `share-link.spec.ts`（H5 取 origin 拼链 / 模拟 weapp `location=undefined` 求值不抛且回退既定地址），2/2 绿；小程序全量 **566/566 绿** + vue-tsc 通过。

### D-FA-052 content-detail 评论排序切换竞态 — ✅ 已修复（2026-10-07，代际守卫外科落位）
- `pages/content-detail/index.vue`：切换排序不取消在途「加载更多」，旧序页 items 混入新序列表、nextCursor 被旧序游标覆写。
- **修复**：`commentGeneration` 代际守卫——`loadComments` 递增代际、返回后代际变化即丢弃（过期排序切换不覆盖新列表）；`loadMoreComments` 捕获领取时代际，返回后变化即丢弃该页（旧序页不得混入），错误 toast 同样只在代际未变时提示。与 dm-list D-FA-082 同款模式。
- **落位方式**：并行会话 UI 批的在制 hunks（:279/:345/:415/:903/:1387/:1679/:1716）与评论加载区（:1153-1204）零重叠，外科手术式应用；其 spec 在制 hunk（:726 串文用例）与文件尾追加的用例不相交。
- 回归测试：content-detail spec 新增减序竞态用例（HOTTEST 首屏→在途第 2 页挂住→切 NEWEST→放行旧页→断言不混入），隔离跑与全文件跑双验 **42/42 绿**；小程序全量 **60/60 文件绿** + vue-tsc 0 错。`D-FA-052-ready-patch.md` 已随落位作废（保留作变更说明）。

## P2 — 部署 / 门禁 / 基础设施面

### D-FA-060 `assert-v2-only.mjs:48` V1 复活检测漏检 `/api/v1/...` 形态 — ✅ 已修复（2026-10-06）
- 正则要求引号紧贴 `/v1/`，`@GetMapping("/api/v1/users")` 实测 MISS（node 复现）。
- **修复**：`V1_ROUTE` 模式改为 `["'`(](?:\/api)?\/v1\/...` 并对 Prometheus 观测 API 端点词表（query/labels/series/rules/...）做负向前瞻——真实树上 `blue-green-deploy.ps1` 的 `/api/v1/query`（Prometheus 协议命名空间）不误伤，业务路由继续全拦；BAD_FIXTURES 补 `/api/v1` 形态坏样本。自测 26 项全过、全库扫描 1718 文件 0 命中（V2 范围内唯一的 `/api/v1` 字面量是 client.spec.ts 的负向测试，已有豁免条目覆盖）。

### D-FA-061 `packages/api-core` 双重门禁盲区
- 不在 assert-v2-only 的 V2_SCOPE（`:25-37`），也不在 ci-v2.yml paths（`:15-39`）——往里写 V1 路由/回切开关会静默合入。修复：V2_SCOPE 增补 `packages/api-core/src`；CI paths 增补 `packages/**`。

### D-FA-062 `check-v2-migrations.mjs` 无 BOM 字节检查、从不读 U 文件内容 — ✅ 已修复（2026-10-06，上线即抓到 V50 真 BOM）
- MIG-001 的原始输入形状今天仍无门禁可拦（`:107-111` 只对 V 文件做 R3）。
- **修复**：新增 R4 规则——V 与 U 文件字节头断言非 `EF BB BF`（`hasUtf8Bom` 纯函数 + selftest 两条新用例：V 带 BOM 红、U 带 BOM 红）。**上线当天即抓到真实违规：V50__secondhand_fee_snapshots.sql 带 UTF-8 BOM**（MIG-001 当时只剥了 U50；V50 因 Flyway 正向迁移会剥 BOM 而潜伏，任何非 Flyway 消费者如 ScriptUtils 演练/重放都会炸）——已按 MIG-001 同款手术剥除（`tail -c +4`，`ef bb bf`→`2d 2d 20`，内容零改动），门禁复绿（58/58，0 违规）。MIG-001 至此完整收口。

### D-FA-063 `backup-v2.sh:65` 每轮追加 `gtid=unavailable`（编辑残留） — ✅ 已修复（2026-10-06）
- 位点文件自含矛盾两行；恢复操作者取末行会误判 GTID 不可用、放弃 PITR 放大 RPO。
- **修复**：删除游离的 `printf 'gtid=unavailable'` 行及其孤儿注释段（位点文件 `^gtid=` 行恢复恒 1 行）。

### D-FA-064 `blue-green-deploy.ps1` 全程无 apply/rollout，不校验在跑副本镜像
- `:237-250`：无迁移发布中「切换 PASS 但新代码从未上线」不可防；`:246` 的 WARN 应升 FAIL。修复：k8s 分支 apply + rollout status；compose 分支带 IMAGE_TAG up -d；至少停写前比对运行镜像与 `-Image` 严格相等。

### D-FA-065 H5 回环链路限流塌缩到 127.0.0.1 单桶
- `nginx.conf:45-48` 可信网段不含 127.0.0.1 + `mini-h5.conf` 回环 proxy → nginx 与 Spring 两侧全体 H5 用户共享一个限流桶（一人试 5 次登录=全体 429 一分钟）。修复：`set_real_ip_from 127.0.0.1;` + 回环链路自测。生产开放 H5 前阻断。

### D-FA-066 P0 级告警大面积恒不响（指标无生产者）
- `v2-alerts.yml` 中账本不平/outbox 破 RPO/回调验签失败/租户越权等规则引用的指标无生产者（文件头自证）；钉钉通道活着但规则恒不响。修复：V2-RELEASE-CHECKLIST 增加「§7 缺口清零或逐条签收」为生产开写硬判据；过渡期在 Grafana 显式标 INERT。

## P3（限期/顺手修）

| 编号 | 摘要 | 位置 |
|---|---|---|
| D-FA-070 | `JooqRefundOrderRepository.save` 无 `uk_refund_inflight` 冲突翻译（仅 insert 有），FAILED→重试置 PROCESSING 撞索引裸抛 1062，worker 循环退避至 FAILED | JooqRefundOrderRepository.java:150-169；RefundApplicationService.java:239 |
| D-FA-071 | 金额入参普遍无单笔上限（`Money.ofMinor` 只验币种），超长金额建到渠道侧才被拒 | Money.java:27-29；PaymentOrder.create 等 |
| D-FA-072 | outbox/jobs 调度租约（30s/60s）短于最坏批时长（100×5s confirm），慢故障期跨副本接管重复投递（多副本暴露，租约从不续期） | application.yml:158-166；RabbitEventPublisher.java:67,178 |
| D-FA-073 | WS 连接鉴权只在握手一次：登出/封禁对已建立连接不生效，chat.send 永不复核；无 idle timeout | ChatHandshakeInterceptor.java:47-66；V2WebSocketConfiguration.java:26-29 |
| D-FA-074 | ✅ 已修复（2026-10-06）：`InMemoryRealtimeDelivery.registerSession` 的 close→put 收进 `sessions.compute` 原子块——断线重连风暴里同一收件人两条连接并发注册时，先 put 者会被后 close 者挤出 map 而没人 close，泄漏一条永久阻塞在 `take()` 的消费线程；竞态在结构上消失。回归：`InMemoryRealtimeDeliveryTest` 新增 8 线程×25 轮并发注册不变量用例（终态恰一个活跃会话、全程无异常；竞态窗口本身不可确定性复现，此用例钉并发不变量防重构回归），10/10 绿 | InMemoryRealtimeDelivery.java:158-176 |
| D-FA-075 | ✅ 已修复（2026-10-06）：`ContentCacheKeyFactory` 的 cursor/关键词维度从 `Integer.toHexString(hashCode())`（32 位，"Aa"/"BB" 教科书碰撞对可直接构造串页/串词）改为 SHA-256 前 16 字节 hex（128 位，有意碰撞不可行，key 长度稳定、异常字符不进 key 结构）。回归：新增 `ContentCacheKeyFactoryTest` 4 用例（碰撞对判别/搜索同型/稳定性与 first 桶/强制段保留），红→绿 4/4；content+infrastructure 全量 789/789 绿 | ContentCacheKeyFactory.java:80,89 |
| D-FA-076 | hikari 池(20) < 消费者满配(8×8=64)，背压期连接耗尽与 RETRY requeue 正反馈（负载相关） | application.yml:27,80-84 |
| D-FA-077 | MoneyJobDispatcher 账单排产用 UTC 算「昨日」，与库时区 Asia/Shanghai 差 8h；绕过 TimeProvider（存疑：取决于渠道账单日口径） | MoneyJobDispatcher.java:126,137,145-147 |
| D-FA-078 | ✅ 已修复（2026-10-06）：`DeadLetterReplayService.replay` 改为先 `inbox.resetForReplay` 后 `redrive.requeue`——重驱消息毫秒级被消费，迟到重置会让 FAILED(attempts≥max) 的 Inbox 行立即二次死信（第二行 + 原件回 DLQ）并多耗一轮人工授权。重置先行幂等：重驱失败/未命中时 Inbox 只是停在 RECEIVED 无消息在途的惰性行，后续成功重驱或上游重新生产照常按全新预算重跑。回归：`DeadLetterReplayServiceTest` 新增 InOrder 用例钉死次序 + NOT_IN_DLQ 断言随新契约更新，7/7 绿 | DeadLetterReplayService.java:81-97 |
| D-FA-079 | V57 冗余索引 `idx_poll_option_content` 与唯一键前两列完全重复，纯写放大 | V57__content_poll.sql:18-19 |
| D-FA-080 | openapi/控制器残留「POLL 已摘除」陈旧注释 + 死字段 `pollOptions maxItems:10`（与后端 4 矛盾），随契约同步批清理 | openapi.yaml:5137,5141；V2ContentController.java:280 |
| D-FA-081 | ✅ 已修复（2026-10-07）：`toggleNotificationKind` 改 latest-wins——已有全量替换 PUT 在途就不另发（点击的乐观翻面照常生效）；在途回来后比对服务端投影与当前集合，不一致（期间有过切换）就以最新集合重发直到收敛，服务端投影只在收敛时落地（过期投影绝不覆盖在途切换）。失败改为 toast + 拉服务端事实重同步（不再按单个 kind 回滚——乐观态可能含在途期间的新切换）。`prefSavingKinds` 按 kind 锁随之删除（并发切换正是要修的场景）。回归：settings spec 新增竞态用例（PUT1 挂住→切 FOLLOW→过期投影 ['LIKE'] 回来→检测偏离→以 ['LIKE','FOLLOW'] 重发收敛），红→绿 | pages/settings/index.vue |
| D-FA-082 | ✅ 已修复（2026-10-07）：`load` 递增 `listGeneration` 代际，`loadMore` 捕获领取时的代际与 pager 引用——await 返回后代际或 pager 变化即丢弃该页（旧游标不得拼进刷新后的新列表），错误文案同样只在代际未变时落地。回归：dm-list spec 新增竞态用例（在途加载更多挂住→静默刷新换 pager→放行旧页→断言不拼入），红→绿 | pages/dm-list/index.vue:115-160 |
| D-FA-083 | ✅ 已修复（2026-10-07）：`escrowHeldAmountMinor` + `pointsBalance` 从 openapi.yaml 钱包 schema 删除，`pnpm api:generate` 重新生成 TypeScript 类型（死字段清零），前端 profile 页同步删除「担保中/积分」渲染块。后端 V2WalletController 从未实现这两个字段——删契约侧死代码是正确方向 | openapi.yaml；profile/index.vue |
| D-FA-084 | ✅ 全部修复（2026-10-07）：en-US 52 键补译；ja-JP 136 键日文翻译补齐；zh-TW 136 键繁体化补齐；check-missing 归零。误提交嵌套目录已 `git rm`。zh-CN 666 死键清理不做（动态键风险） | packages/i18n |
| D-FA-088 | ✅ 已修复（2026-10-07）：上传后读回远端比对——sidecar 校验和 + 远端文件大小按工具（rclone/aws/gsutil）各自读回，双符合才 `UPLOAD_STATE=ok`；不符时**保留本地产物**、`UPLOAD_STATE=mismatch` 走既有 exit 3「不计为可用备份」语义。整包回读哈希的带宽翻倍核验留 restore-drill 全量做。`.sha256` 已受保留期清理核过（原 finding 的 `.binlog-pos.txt` 清理缺口一并登记不实施：位点文件极小且恢复演练按 manifest 定位） | backup-v2.sh（上传段）；bash -n 语法过 |
| D-FA-085 | ✅ 已修复（2026-10-07）：blue-green 的 verify-deploy 调用对 production 固定追加 `-Strict`（REPLACE_ME 占位符等带病清单只在 Strict 下判 FAIL）；非生产维持原口径 | blue-green-deploy.ps1（清单门禁步）；PS1 解析 0 错误 |
| D-FA-086 | ✅ 已修复（2026-10-07）：`Invoke-HttpGet` 保存进入时的 `ServerCertificateValidationCallback`，`finally` 中即用即还——`-AllowInsecureTls` 的豁免不再泄漏到本进程后续所有 HTTPS 判据（还原到进入时回调而非想当然的 null） | blue-green-deploy.ps1:114-141；PS1 解析 0 错误 |
| D-FA-087 | ✅ 已修复（2026-10-07）：`V2BackupStale` 阈值 900s→1800s（2× 备份周期，单轮 dump+自证耗时计入裕量），summary 同步改口径（超出的 RPO 空窗由 binlog PITR 兜底）。验证：check-metrics-contract / check-metric-emission 双门禁 PASS（35 条规则逐条核过） | v2-alerts.yml:241-249 |
| D-FA-088 | ✅ 已修复（2026-10-07）：上传后读回远端比对——sidecar 校验和 + 远端文件大小按工具（rclone/aws/gsutil）各自读回，双符合才 `UPLOAD_STATE=ok`；不符时**保留本地产物**、`UPLOAD_STATE=mismatch` 走既有 exit 3「不计为可用备份」语义。整包回读哈希的带宽翻倍核验留 restore-drill 全量做。`.sha256` 已受保留期清理核过（原 finding 的 `.binlog-pos.txt` 清理缺口一并登记不实施：位点文件极小且恢复演练按 manifest 定位） | backup-v2.sh（上传段）；bash -n 语法过 |
| D-FA-089 | mini-h5 静态站点纯 HTTP 0.0.0.0:8080，无安全响应头（生产要么不开 8080 要么挂 TLS） | docker-compose.yml:514；mini-h5.conf:16 |
| D-FA-090 | ✅ 已修复（2026-10-07）：删除 `use-forwarded-headers` 假注解（ingress-nginx 不识别 per-ingress 形态、静默忽略），原位留注释指向控制器全局 ConfigMap 与 verify-deploy 的对账职责，不再让读者误以为生效由本清单保证 | k8s-v2/base/ingress.yaml:14-19 |
| D-FA-091 | ✅ 已修复（2026-10-07）：`check-gate-runtime.mjs` 接进 ci-v2.yml 的 v2-purity（本体 `--json` + 自证 `--selftest` 两步，符合 G3"每门禁必须有 CI 真跑的自证"纪律），并按其自身承诺删除 MANUAL_ONLY_WITH_REASON 自豁免。验证：--selftest 绿（6 作业/12 门禁/26 调用）、真仓扫描 0 违规 | check-gate-runtime.mjs:42-48；ci-v2.yml（v2-purity 尾部两步） |
| D-FA-092 | ✅ 已修复（2026-10-07）：`v2-backend-integration` 作业级 `concurrency: {group: ci-v2-integration, cancel-in-progress: false}`——自托管 Docker 宿主上的 Testcontainers 泳道跨 ref 全局串行、只排队不互踩（ENV-004 教训落地） | ci-v2.yml（integration job 头部） |
| D-FA-093 | ✅ 已修复（2026-10-07）：登录慢速档正则 `(login\|token/refresh\|mfa)` → `(login\|refresh\|mfa\|wechat/session)`，与 AuthController 实际路由逐字对账（refresh/wechat 回到 5r/m 档，不再跌进通用 30r/s） | nginx.conf:149-153 |

## Mimosa 深扫结果（已人工核验，不入缺陷台账）

| 扫描发现 | 判定 |
|---|---|
| 硬编码凭据 `apps/admin/src/v2/api/auth.ts:33` | **误报**——该行是 `password: '/api/v2/auth/password'` API 路径字符串 |
| 弱加密 `Totp.java:111`（SHA1 字样） | **误报/已声明接受项**——RFC 6238 规定的 HMAC-SHA1，代码注释明确「安全扫描会按 SHA1 字样报 CWE-327，已评审接受」 |
| 弱加密 `TianqueCodec.java:172`（MD5） | **供应商协议接受项**——天阙历史验签协议，契约 `x-provider-verification` 已声明 |

## 已核查无问题的重点面

账本核心（双式平衡/append-only/嵌套重试修复在位/钱包投影去重）；支付回调验签（微信 V3 证书钉扎+时间窗、天阙全字段重算+常量时间比对+收件箱判重、通道未装配 fail-closed 503）；JWT（算法固定/密钥≥32B/tenantVersion+passwordVersion 即时失效/refresh 轮换撤族）；登录防爆破与防枚举；admin 13 控制器全数过角色闸；86 处 @RequestBody 全显式 DTO；租户上下文全库无请求参数直用路径；内容缓存 key 租户隔离；Redis 无分布式锁误用面；WS 会话表并发与写失败补发（D-B26-004 在位）；前端 XSS 面（零 v-html/innerHTML）；金额展示整数运算无浮点；admin 危险操作弹窗+expectedVersion 乐观锁；compose/k8s 密钥面（.env/ssl 已 ignore、`${VAR:?}` 无默认密码回退）；k8s 安全上下文/PDB/反亲和/NetworkPolicy；备份 `--single-transaction`+双次 sha256；恢复演练脚本 fail-closed；U50/U57 当前无 BOM；U57 回滚含 schema_catalog 对应 DELETE。

## 未验证项（移交后续执行）

- 本台账全部为静态审查结论；资金类 P2（D-FA-010/011/012）的触发时序需 staging 独占环境复现确认。
- D-FA-002 的真修复（每副本 WS 订阅器）落地后需真实多副本投递验证。
- 投票帖在制批次（D-FA-040~042、D-FA-001）需在并行流收口后按处方回归。
- 前端三项（D-FA-050~052）需真机/开发者工具走查确认用户观感。
- 已修复项（D-FA-003/020/031/060/062/063）的验证均为定向测试与门禁：feige-infrastructure / feige-social 全量单测复跑被并行会话在制的微信绑定改动阻断（IdentityApplicationService 与 WechatBindingRepository.insert 参数不匹配，feige-identity 编译失败，ENV-001/003 同款）——待该流收口后复跑全量 reactor 确认。

---

## 收官复测新发现（2026-10-07 第二轮全后端 reactor）

### D-FA-094 串文链读叙事序随机：同毫秒追帖顺序翻转（V60 回归，全仓复测揪出）— ✅ 已修复（2026-10-07）
- 位置：串文链读排序——jOOQ `JooqContentRepository.java:496` `ORDER BY ID.asc()`；内存假体 `ContentFixtures.java:262` 同口径（注释"UUIDv7 时间正序"的假设不成立）。
- 场景：`ContentThreadTest.threadChainReadsInNarrativeOrder` 在全后端 reactor 复跑中翻红——链读返回 [tail, mid] 而期望 [mid, tail]。根因：`PublicId.random()` 的 UUIDv7 在**同一毫秒内 rand_a/rand_b 全随机**，同毫秒连发的追帖 id 相对顺序随机；THREAD 链读单靠 id 升序，叙事序随机翻转。V60 落批时的全绿是 id 恰好同序的运气；生产同一毫秒内两人追串同样可触发（用户可见乱序）。
- **修复**（两层）：
  1. 链读排序改 `created_at 升序 + id 决胜`——jOOQ `orderBy(CREATED_AT.asc(), ID.asc())`（DATETIME(6) 微秒精度，正常时钟严格区分创建次序）；内存假体同口径（createdAt 相等才落 id 决胜）；
  2. `ContentFixtures.World.time` 改 `TimeProvider.mutable`，`ContentThreadTest` 三帖发布间 `advance(2ms)`——固定时钟下 created_at 全等必然复现的抖动被消除，叙事序可断言。
- 回归：ContentThreadTest 2/2 绿；content+social+identity+money+commerce+infrastructure+bootstrap 全链 **1278 用例绿**。
- 遗留（登记不实施，归属内核 owner）：`PublicId.random()` 改**单调 UUIDv7**（同毫秒 rand_a 作进程内计数器）可让所有"按 id 即按创建序"的查询在生产严格成立并消除同微秒决胜残差——内核全局语义变更，需 owner 评审后另批实施。

---

## 登记不实施（归内核 owner，与并行流协调后执行）

### D-FA-095 单调 UUIDv7——同毫秒 id 严格递增（D-FA-094 的生产根因修复）— ✅ 已实施（2026-10-07）
- **当前**：`PublicId.random(long, SecureRandom)` 的 rand_a（12 位）+ rand_b（62 位）全随机——同毫秒内生成的 id 相对顺序随机。
- **影响**：所有 `ORDER BY id` 查询（THREAD 链读、feed 分页、审计序）在同毫秒双写时顺序不确定。生产 `created_at` 为 DATETIME(6) 微秒精度，同微秒双写概率趋近于零（每条 publish 需完成多步 DB 操作），实际风险极低但非零。
- **已实施**：`PublicId` 新增 `MONOTONIC_STATE`（AtomicLong：高 44 位毫秒 + 低 20 位同毫秒计数器），`random(long, SecureRandom)` 内同毫秒时 counter+1 → rand_a 严格递增（新毫秒自动重置，溢出 4096 跳毫秒）。rand_b 仍随机保碰撞面不变。
- **收益**：①THREAD 链读叙事序生产确定（不再依赖 created_at 微秒精度）；②所有 `ORDER BY id` 全局叙事化；③B-tree 顺序插入消除页分裂碎片。
- **回归**：kernel PublicIdTest 4/4 + content/infra/social/bootstrap/money/commerce 七模块 2534 全绿。

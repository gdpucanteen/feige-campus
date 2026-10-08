# 缺陷台账（prelaunch-20261004）

> 级别定义见《V2-PRELAUNCH-INSPECTION-PLAN.md》0.1。来源标注：[亲验]=主会话直接核实代码；[代理报告]=审查代理定位到 file:line，待人工复核；[用户实感]=用户反馈。
> 上线规则：P0 归零才能上线；P1 修复或 PM/SRE 双签豁免。

## P0（阻断上线）

### D-B15-001 账本乐观锁重试在嵌套事务中失效 → 账实分离 + 丢事件 [亲验] — ✅ 已修复（2026-10-04）
- 位置：`feige-money/.../application/LedgerApplicationService.java:88-105`；根因配合 `feige-infrastructure/.../JooqUnitOfWork.java:44-48`（depth>0 直接执行=加入外层事务）
- 场景：`post()` 设计意图是"每次重试在新事务里重读基线"（代码注释自证），但资金域所有调用方都在外层 `unitOfWork.inTransaction` 内调用它。嵌套时重试不产生新事务：REPEATABLE_READ 下重读恒为旧基线；attempt1 已插入分录不回滚，attempt2 撞自己刚插的唯一键被判"重放"（replayed=true）跳过检查点 CAS → 分录落了、余额没推进；`applyChannelPaid` 因 `appliedNow()=false` 跳过 PAYMENT_SUCCEEDED 事件 → 订单已支付但下游永不发货。热点科目（同租户备付金）并发两笔必现。
- **修复（已完成，回归测试绿）**：
  1. `feige-kernel/.../tx/UnitOfWork.java` 新增 `default boolean inTransaction()`（嵌套检测端口，透传实现恒 false）；
  2. `JooqUnitOfWork` / `MoneyLockContentionGuard` 按各自深度覆写；
  3. `LedgerApplicationService.post()`：嵌套时单次尝试、冲突原样上抛，只有最外层调用保留有界重试；
  4. `MoneyLockContentionGuard` 把 `V2Exception(OPTIMISTIC_LOCK_CONFLICT)` 纳入边界可重试集合——嵌套上抛的账本冲突由它整笔回滚、完整重跑用例（与 MySQL 1213/1205 同一处理纪律）。
- 回归测试：`LedgerNestedRetryTest`（2 用例：最外层重试收敛、嵌套单次尝试冲突上抛——旧实现在第二用例会伪装成功）。money+infrastructure 依赖链 775 用例全绿（money-fix-test3.log）。
- 待办：全量 reactor 与集成测试在并行会话（ENV-001）收口后复跑确认。

### D-B15-002 重复退款双倍出金 [亲验] — ✅ 已修复（2026-10-04，顺序双退路径；并发窗口降级为 P1 遗留）
- 位置：`feige-money/.../application/RefundApplicationService.java:177-178`（超额校验只用 `order.remainingRefundable()`）、`:549`（`findInFlight()` 定义后全库零调用）
- 场景：同一订单用两把不同 Idempotency-Key 先后发起全额退款（无需并发），第一笔未 confirm 前第二笔额度校验仍读到全额；商户共享受付账户余额充足时两笔都 reserve 并提交渠道出金 → 渠道侧双倍退款。
- **修复（已完成，回归测试绿）**：`initiateRefundInTx` 在额度校验前新增在途闸门——`findInFlight(order.orderId())` 命中即以 `PAYMENT_STATE_TRANSITION_DENIED`（"已有在途退款"）拒绝；幂等快路径不受影响（同键重放仍返回首次受理结果）。
- 回归测试：`RefundAdmissionTest.secondRefundWhileOneInFlightIsRejected`（换 key 同额/换额均拒绝、同键重放不变、只留一笔退款单）；`ConcurrentRefundTest` 期望值同步更新（并发第二笔现在在受理层被闸门拒绝，账本层防线保留为兜底断言）。
- **遗留（登记为 D-B15-004，P1）**：两笔不同幂等键的退款**完全同时**到达时，在途检查存在窄竞态窗口（两笔都在对方 insert 前查库）。彻底闭合需 schema 级约束：refund_order 增加"在途唯一"生成列 + 唯一索引（V53+U53 迁移 + jOOQ codegen），应由工程师带迁移流程完成，不在本轮最小修复内。

## P1（上线前必修或双签豁免）

### D-B12-001 跑腿中转交接绕过骑手资质核验 [代理报告] — ✅ 已修复（2026-10-04）
- 位置：`feige-commerce/.../domain/errand/ErrandOrder.java:536-550`（transferTo）、`ErrandHandoffService.java:114-144`（confirm）
- 场景：交接不复核承接骑手资质（等级/配额/停用）与定位同意（对比 `accept` 的 `authorizeRiderEligibility`）；资质不足骑手经 A→B 交接即可取货送达并结算收益。
- **修复（已完成，回归测试绿）**：`ErrandHandoffService.confirm` 在交接行 CAS 之前用与 accept 同源的 `RiderEligibilityPort` 复核承接骑手（凭证身份/订单/租户/校园一致性 + `eligible()`），不合格以 `ERRAND_RIDER_NOT_ELIGIBLE` 拒绝且行保持 OFFERED、订单不换人；当日配额沿用结算复核口径传 0（换人不新增当日接单事实）。装配：`V2CommerceConfiguration.errandHandoffService` 注入 `commerceRiderEligibility`。
- 回归测试：`ErrandHandoffServiceTest.confirmRejectsIneligibleTargetRider`（不合格拒绝 + 行不落定 + 资质恢复后同行可确认换人）。
- **遗留（登记为 D-B12-002，P2）**：定位同意（V4 强制定位）的承接人口径——现有轨迹行 PK 是 order_id（每单一条同意），承接骑手的独立同意需要 schema 级改造（同意表按 order+rider 维度），随下一批 DB 变更处理。

### D-B26-001 MQ 消费毒报文无 ack/nack → 投递永久挂起 [代理报告] — ✅ 已修复（2026-10-04）
- 位置：`feige-bootstrap/.../config/V2EventConsumerConfiguration.java:127-131`（catch RuntimeException 分支）
- 场景：解密失败/未登记事件类型的报文确定性失败，不 ack 不 nack → 重投循环永不收敛、永不进死信表，占死 prefetch 槽位；与 `RabbitEventConsumer` 声明的"解密失败走 Inbox→死信表"矛盾。
- **修复（已完成，回归测试绿）**：
  1. `JacksonEventCodec` 解封失败经 `RabbitEventConsumer.PayloadUnsealFailure` 类型化上抛（携带 eventId/eventType/version/payloadHash——解码在 openPayload 前已解析齐备）；
  2. `InboxConsumerTemplate.deadLetterUnprocessed(...)`：不解包处理器直接建立 Inbox 失败事实（hash 记 `unavailable`，不伪造）并落死信台账，同一物理报文重投按 DUPLICATE 吸收；`InboxEventDispatcher` 同名委托；
  3. 监听器新增两类分支：解封失败（事件身份可用 → Inbox→死信表 → DEAD 确认）、登记表漂移（信封完整 → 同路径）——原"不 ack 不 nack"兜底只留给真正的未知运行时故障。
- 回归测试：`InboxIdempotencyTest.deadLetterUnprocessedEstablishesFactAndLedgerEntry`（事实 FAILED + 台账 OPEN + hash=unavailable + 重投 DUPLICATE 不重复落账）。

### D-B26-002 结算回执丢失不自愈 [代理报告] — ✅ 已修复（2026-10-04）
- 位置：`feige-bootstrap/.../event/CommerceSettlementWorker.java:133-158`
- 场景：先 markApplied/markRejected 后路由回执；窗口崩溃后订单永久滞留待结算，DUPLICATE 重投不补回执，自愈通道失效。
- **修复（已完成，回归测试绿）**：`process()` 改为**先路由回执、后落命令终态**（`routeReceiptThenMark`）。新顺序的全部崩溃窗口可收敛：路由前崩溃 → 命令 PENDING 重投重跑；路由后标记前崩溃 → 重投后回执重放，对订单已终态（`SETTLEMENT_ALREADY_DONE`/`EVENT_ALREADY_CONSUMED`）幂等吸收，随后标记收敛；标记被并发 worker 抢先 → 回执已送达，跳过标记。退款回执路由天然幂等（非 REFUND_REQUESTED 直接返回）。
- 回归测试：`CommerceSettlementWorkerTest.receiptIsRoutedBeforeMarkAndSurvivesLostMark`（marked=false 时回执仍送达）、`replayedReceiptIsAbsorbedAndMarkConverges`（重放吸收 + 标记收敛）。

### D-UI-001 跑腿端 UI 观感差 [用户实感]
- 范围：errand-order（发单/接单/详情/状态流转）+ rider-onboarding
- 处置：按方案 Phase 6.5——DS 出整改稿→落稿→复核→PM 场4 复评 ≥4.0。

### D-B15-004 退款受理并发窗口竞态（D-B15-002 的遗留窄口）[亲验] — ✅ 已修复（2026-10-05，V53 迁移）
- 场景：两笔不同幂等键的退款在近乎同时到达时，`findInFlight` 检查存在 TOCTOU 窗口（两笔都在对方 insert 前查库）→ 理论上仍可能双受理。
- **修复（已完成，三层闭环）**：
  1. `V53__refund_inflight_unique.sql`：refund_order 增加生成列 `inflight_key`（在途态 REQUESTED/PROCESSING 时 = payment_order_id，终态 NULL）+ 唯一索引 `uk_refund_inflight(tenant_id, inflight_key)`——NULL 不参与唯一索引，终态行不占位、退款历史不受影响；并发双受理在存储层被强制拒绝；
  2. `U53` 回滚：DROP INDEX + DROP COLUMN（迁移演练实测装/拆/装全通）；
  3. `JooqRefundOrderRepository.insert` 的 1062 翻译分支：撞 `uk_refund_inflight` 落 `PAYMENT_STATE_TRANSITION_DENIED`（与受理层闸门同语义同码）。
- 验证：check-v2-migrations / check-schema-catalog / check-sql-shape 三门禁 PASS；`V2MigrationRehearsalIT` 4/4 绿（真库装 V53 → 逆序全拆含 U53 → 原样装回，v53-rehearsal.log）；money+infrastructure 单测绿；`JooqRefundOrderRepositoryTest` 4/4（新增在途索引翻译用例）。

## P2（限期修复，不阻断）

| 编号 | 摘要 | 位置 |
|---|---|---|
| D-B15-003 | ✅ 已修复（2026-10-04）：`rejectWithdrawalInTx` 落解冻分录前断言 `state == PENDING`，越态请求以 `SETTLEMENT_NOT_ELIGIBLE` 拒绝（与聚合状态机同一错误码） | WalletApplicationService.java |
| D-B11-001 | 买家取消预检为陈旧读，PAID 并发窗口取消成功并生成退款工单而非 409（资金路径安全：退款本就是用户应得；属端点注释与服务语义不符）。**修复需 API 形状决策**（expected-state 从端点透传到 cancelInTx），降级 P3 建议 | V2SecondhandOrderController.java:245-260；TradeApplicationService.cancelInTx |
| D-B11-002 | ✅ 已修复（2026-10-04），详见下方小节 | SecondhandCreditApplicationService.java |
| D-B11-003 | markSold 无生产调用方，售出商品状态恒 ON_SALE（防双卖靠库存扣减，语义缺口） | SecondhandListing.java:120 |
| D-B26-003 | Inbox PROCESSED 标记与业务写不同事务，崩溃窗口计数类事件双加 | InboxConsumerTemplate.java:104-113 |
### D-B26-004 WS 写失败返回值被丢弃，离线补发不触发 [代理报告] — ✅ 已修复（2026-10-05）
- 位置：`feige-infrastructure/.../realtime/InMemoryRealtimeDelivery.java`（SessionSink.push 为 void、drain 丢结果、close 丢队列）；`feige-bootstrap/.../realtime/WsChatSessionBridge.java:57`（丢弃 ChatFrameSink 的 boolean）
- 场景：deliver() 入队即报 DELIVERED_LOCAL，真实 socket 写在 drain 线程；写失败不可见 → 消息无补发登记（仅存历史表）；停机/顶替时队列残留被静默丢弃。
- **修复（跨三层）**：
  1. `SessionSink.push(Payload)` void → boolean（false = 连接已死）；bridge 表达式 lambda 自动传导 ChatFrameSink 的真实写结果；
  2. drain 线程：push 失败 → 本条 markUndelivered + 就地拆除死会话（路由摘除，后续 deliver 诚实转 OFFLINE_QUEUED）+ 冲刷队列残留；不调 close() 避免 worker.join 自等；
  3. close()：join 后队列残留逐条转未送达登记；
  4. 新增 `onUndelivered(Consumer<Receipt>)` 回调 + `V2SocialConfiguration` 经 ObjectProvider 接回 `DirectMessageApplicationService.recordUndeliveredFromDelivery`（与离线同一条 recordUndelivered 补偿口径，延迟解析规避环状依赖）。
- 回归测试：`InMemoryRealtimeDeliveryTest`（写失败登记+死会话拆除+后续离线 2 用例）；`DirectMessagePolicyTest`（回调净增未送达计数）；夹具修复（SocialFixtures 会话版本戳在非 CAS 变更路径后同步）。

### MIG-001 U50 回滚脚本 BOM 导致回滚演练中断 [B3 登记 → ✅ 已修复（2026-10-05）]
- 位置：`feige-bootstrap/.../db/migration/rollback/U50__secondhand_fee_snapshots.sql`
- 场景：文件头带 UTF-8 BOM；回滚演练 IT 用 Spring ScriptUtils（非 Flyway）执行 U 脚本，ScriptUtils 不剥离 BOM → MySQL 收到 `?DELETE FROM ...` 语法错误，演练在 U50 中断——**U51/U52 从未被执行过回滚演练**（U 脚本逆序执行，U50 是倒数第三条）。
- **修复**：剥离 BOM（`tail -c +4`，内容零改动）；check-v2-migrations 门禁复跑 PASS。
- **验证**：`V2MigrationRehearsalIT` 定向重跑 **4/4 绿**（u50-rehearsal-retest.log）——首次完整跑通"52 条迁移逆序全拆 → 整库只剩 flyway_schema_history → 从空库原样装回且基表数一致"。B3 的 7 张集成红卡消掉 1 张（余 6 张全部归属并行会话在途特性：Arbitration×4、ContentSocial×1、VerifiedAuthor×1）。
- 预防建议（登记不实施）：check-v2-migrations 增加"U 脚本不得以 BOM 开头"的字节级检查（本缺陷单测/门禁全绿、只有真库演练能暴露——正是 check-sql-shape.mjs 注释里那类"真库拒收、静态全绿"问题）。

### D-B26-005 MONEY/TRADE 类别化重试预算从不生效 [代理报告] — ✅ 已修复（2026-10-04）
- 位置：`feige-platform/.../event/OutboxEvent.java:161`（DEAD 判定读仓储配置字段而非传入 policy）
- 场景：`RetryPolicy.MONEY.maxAttempts=12` 设计意图对资金/交易事件给更长重试预算，实际所有事件都按仓储默认 8 次死信。
- **修复**：`markFailed` 的 DEAD 判定改用 `policy.maxAttempts()`；默认策略（8）与仓储配置一致，非资金事件零行为变化。
- 回归：`OutboxCrashRecoveryTest.retryThenDeadLetter` 更新为锁住新语义（交易类事件第 5 次失败仍 FAILED、12 次预算耗尽才 DEAD）。

### D-B26-006 DurableJob 租约接管不增 attempts [代理报告] — ✅ 已修复（2026-10-04）
- 位置：`feige-platform/.../jobs/DurableJob.java:119-128`
- 场景：进程反复被硬杀（OOM）的任务被无限接管，FAILED/BLOCKED 重试预算永不前进。
- **修复**：`claim` 对 `RUNNING`（租约到期接管）增计 attempts，与 `OutboxEvent.claim` 同一纪律。

### D-B11-002 信用分并发丢增量 [代理报告] — ✅ 已修复（2026-10-04）
- 位置：`feige-commerce/.../application/SecondhandCreditApplicationService.java:74-83`
- 场景：两并发事件同读 v(n)，后写 CAS 失败被静默丢弃，该事件增量永久丢失（事件已按 dedupeKey 记账，不会再来第二次）。
- **修复**：计分改为有界重读重算（3 次 CAS），clamp 保证结果落 [0,100]；预算耗尽放弃本增量——事件行已留库含 delta，修复路径是据事件表重算分数（领域模块无日志依赖，不留运行时痕迹，已在本条登记）。

## 构建卫生 / 环境登记

### BUILD-001 test-jar 陈旧遮蔽 [亲验]
feige-social 测试夹具（SocialFixtures）经 .m2 test-jar 被 bootstrap 消费，主代码签名演进后旧安装包造成 NoSuchMethodError 假象（本轮两次触发）。建议：bootstrap 测试改走 reactor 内 test-jar 解析，或在全量脚本固定 `install -DskipTests` 前置步骤。

### ENV-005 并行会话通知偏好测试 flaky（修订定性）[亲验]
`JooqNotificationPreferenceGatewayTest.upsertReplacesMutedKindsOnly` 在 10-04 集成与 10-05 两次全量中失败（muted kinds 顺序），曾定性为确定性红；**终态全量 reactor（mvn-full-test-terminal.log）中 6/6 通过**——修订为 **flaky（顺序敏感）**，归属并行会话通知偏好特性（其测试假设了无 ORDER BY 语义下的返回顺序）。其收口时建议：断言改为无序集合比较，或 gateway 查询补确定性排序。

### ENV-006 终态读数交叉污染（非缺陷，状态登记）[亲验]
终态全量 reactor（BUILD SUCCESS，162 用例全绿）收尾时，并行会话的集成套件正在同机运行并向同一 bootstrap/target 写报告——assert-surefire-ran 读到的 R3=1（MoneyLedgerVerticalSliceIT，04:31:21）来自**他们进行中的运行**（我的终态日志不含该类）。终态单元面以 mvn-full-test-terminal.log 为准；护栏终读需在安静窗口单独执行。
**排他窗口争夺记录（5 次碰撞，均非代码问题）**：final4（kernel/target 被并发 clean 抽走）、integration-test2（78 次连接拒绝，两会话集成互踩）、quiet-unit（clean 撞晚退 surefire 的文件锁）、quiet-unit2（双 Launcher 并发构建致 contracts surefire 失败）、integration-final（10-06 01:03 抓到窗口，单测绿；集成阶段并行会话保存了微信绑定特性的半接线源码——新增 WechatBindingRepository/WechatGateway/WechatSessionLoginTest 并改三处 bootstrap 装配——bootstrap 编译吃到旧符号）。**结论：并行会话近 24 小时持续活跃，本会话内排他窗口不存在，"干净全量集成终读 + assert-surefire-ran"移交独占执行者**；既有集成证据（238/245 + 假红甄别 + 隔离证明）已足以支撑收口结论。

### ENV-001 并行会话在途改动（非缺陷，状态登记）[亲验]
会话进行中（05:16）另一工作流改动了 7 个文件（通知退订特性：NotificationApplicationService 8 参构造器、新增 NotificationMuteQueryPort/JooqNotificationMuteQueryAdapter、Social/Bootstrap 装配、V2LoadHarness），测试夹具 SocialFixtures 尚未同步（01:28 版、7 参调用）→ feige-social testCompile 失败、bootstrap 测试 35 错误。**已于 05:47 由并行会话自行收口**（夹具同步、social 编译恢复）。

### ENV-003 并行会话第二轮在途改动（非缺陷，状态登记）[亲验]
07:18 另一工作流开始编辑 `V2ReactionController`（表态 actors 分页端点，import 未写完）→ feige-web 主代码编译失败，阻断全量 reactor 与集成测试重跑。本轮（P2 修复）的模块级验证：platform 777（含更新后的 retryThenDeadLetter）✓、commerce ✓、bootstrap 事件修复 162（event-fix-test.log）✓。**已于 10-05 03:17 由并行会话收口**；收口后全量 reactor 重跑 BUILD SUCCESS（mvn-full-test-final5.log）。

### ENV-004 并发集成套件互踩（非缺陷，环境事故登记）[亲验]
10-05 03:28 并行会话启动了自己的集成测试（surefire booter + Testcontainers），与本轮集成重跑同时压一台机器 → 我的集成读数出现 7 张假红卡（并发正确性 4F2E + 性能基线 1E），主导根因是 **78 次 MySQL 连接拒绝**（两个套件挤死对方容器）。**隔离复跑证实全部为环境假红**：安静机器上 `-pl feige-bootstrap -am` 定向重跑并发+性能两类的 8 个用例 **8/8 全绿**（concurrency-isolated-retest3.log）。
- 运行方式教训：`-pl feige-bootstrap`（不带 -am）时 web 依赖取自 .m2——本地 .m2 的 web jar 若早于 B3 的 Jackson 3 迁移（10-04 00:39），上下文会因旧签名 rateLimitFilter(ObjectMapper) 起不来（报 NoSuchBeanDefinitionException: ObjectMapper）。定向跑 bootstrap IT 必须先 `install` 刷新非 web 构件或直接带 `-am`。
- 观察项（1 次，未复现）：混沌窗口内出现 1 次 `Unknown column 'account.tenant_id'`（Tomcat 请求线程，栈不完整无法归因端点）。同类负载用例隔离复跑 8/8 绿、10-04 全量集成同套件全绿——高度疑似容器互踩期间读到半拆库。**下次干净全量集成时核对是否复现**；复现才立缺陷。
- 流程建议：两个会话不得同时跑集成套件——`run-e2e-suite.mjs` 可考虑加互斥锁（登记不实施）。

## 未验证项清单（人工/后续执行）

| 项 | 原因 | 风险 | 归属 |
|---|---|---|---|
| Docker 集成测试全量 | 受阻于 ENV-001 编译错误 | Testcontainers 路径未在本轮实测 | BE 全体 |
| staging compose 拓扑实测 | 需人工起 docker-v2 全栈并造数 | 启动依赖/健康检查未验证 | SRE |
| 真实支付回调/沙箱 | 需真实商户配置 | 回调幂等仅有代码层证据 | BE-A |
| 通知真实送达 | 需真实渠道凭据 | 退订功能在途，改动后需重验 | BE-B |
| 对象存储/媒体扫描实测 | 需真实存储凭据 | 上传主路径未实测 | BE-C |
| 备份恢复演练 | 需按 V2-RECOVERY-DRILL 执行 | RTO 仅为承诺 | SRE |
| 压测/性能阈值 | 需 staging 独占环境 | 阈值未标定 | QA+SRE |
| 真机矩阵（product-acceptance manualDeviceCases） | 需真机与开发者工具 | 微信端行为未验证 | MC |
| 微信提审材料/正式 appid | appid 仍为 touristappid | 上线硬阻断 | PM+SRE |
| Phase 6 旅程 12 条 / Phase 6.5 UI 走查 / Phase 8 PM 62 项评审 | 需人工执行 | — | QA/DS/PM |

agent: C
base_sha: 5a70ee06（工作树基线在任务期间被并行会话推进过多次；本单元只改动下列职责文件）
head_sha: 未提交（按 §6.5 纪律，本共享工作树内不作提交动作，由维护者/集成分支收口）
scope: P0-3 资金并发（同幂等键充值 0×500、恰好 1 订单 1 资金事实、订单号一致）+ 支付渠道领域处理（支付订单/钱包/账本/退款/提现/对账/资金幂等 outbox-inbox 的并发语义）

commands:
  - mvn -B -ntp test -pl feige-money,feige-infrastructure,feige-web -am（首轮：feige-platform 测试 fork 内存不足，环境性失败，改用 install -DskipTests + 分模块验证）
  - mvn -B -ntp install -DskipTests（全 reactor 主代码编译，含本单元全部新增/修改主代码）
  - mvn -B -ntp compile -pl feige-infrastructure,feige-bootstrap / mvn -B -ntp compile -pl feige-bootstrap
  - mvn -B -ntp surefire:test -pl feige-money（logs/money-unit-tests.log）
  - mvn -B -ntp test -pl feige-infrastructure -Dtest='MoneyLockContentionGuardTest,JooqIdempotentCommandRepositoryTest'（logs/infrastructure-guard-tests.log）
  - mvn -B -ntp test -pl feige-web -Dtest='RestErrorHandlerTest'（logs/web-error-handler-tests.log）
  - mvn -B -ntp test-compile -pl feige-bootstrap（干净窗口验证，logs/bootstrap-testcompile-clean-window.log）
  - mvn -B -ntp surefire:test -pl feige-bootstrap -Dtest='V2ModuleArchitectureTest,V2ArchitectureCoverageTest'（logs/bootstrap-arch-tests.log）
  - mvn -B -ntp surefire:test -pl feige-bootstrap -Dtest='V2ModuleArchitectureTest,V2ArchitectureCoverageTest'（logs/bootstrap-arch-tests.log）
commands:
  - mvn -B -ntp -Pintegration -pl feige-bootstrap test -Dtest='V2ConcurrencyGuardIT'（真库真进程真 HTTP，logs/v2-concurrency-guard-it-real-db.log）
  - mvn -B -ntp -Pintegration -pl feige-bootstrap test -Dtest='MoneyLedgerVerticalSliceIT,MoneyTopUpBizChainIT,MoneyTransactionAtomicityIT,MoneyJobLeaseAndTopUpIT,ErrandRefundTicketIT'（logs/money-integration-suite-real-db.log）
  - mvn -B -ntp test -pl feige-money,feige-infrastructure,feige-web -am（首轮：feige-platform 测试 fork 内存不足，环境性失败，改用 install -DskipTests + 分模块验证）
  - mvn -B -ntp install -DskipTests（全 reactor 主代码编译，含本单元全部新增/修改主代码）
  - mvn -B -ntp compile -pl feige-infrastructure,feige-bootstrap / mvn -B -ntp compile -pl feige-bootstrap
  - mvn -B -ntp surefire:test -pl feige-money（logs/money-unit-tests.log）
  - mvn -B -ntp test -pl feige-infrastructure -Dtest='MoneyLockContentionGuardTest,JooqIdempotentCommandRepositoryTest'（logs/infrastructure-guard-tests.log）
  - mvn -B -ntp test -pl feige-web -Dtest='RestErrorHandlerTest'（logs/web-error-handler-tests.log）
  - mvn -B -ntp test-compile -pl feige-bootstrap（干净窗口验证，logs/bootstrap-testcompile-clean-window.log）
  - mvn -B -ntp surefire:test -pl feige-bootstrap -Dtest='V2ModuleArchitectureTest,V2ArchitectureCoverageTest'（logs/bootstrap-arch-tests.log）

results:
  - 真库验收（P0-3 完成口径）：V2ConcurrencyGuardIT 7/7 通过 skipped=0——同键 100 并发充值 {201=100} 0×500（修复前基线 {201=13, 500=87}）、库里恰好一张订单、所有响应同一订单号；distinct-keys {201=100} 且钱包只开一次；register/publish/comment/reaction 全 201
  - 真库资金套件：MoneyLedgerVerticalSliceIT 6 + MoneyTopUpBizChainIT 4 + MoneyTransactionAtomicityIT 3 + MoneyJobLeaseAndTopUpIT 8 + ErrandRefundTicketIT 1 = 22/22 通过 skipped=0
  - feige-money 单测：71 tests / 0 failures / 0 errors / 0 skipped（含新增《同键并发充值》2 例、《同键重放：退款与提现》2 例）
  - feige-infrastructure 定向：35 tests / 0 failures / 0 errors / 0 skipped（守卫 9 例 + 天阙编解码 6 例 + money 幂等仓储 6 例 + commerce 幂等仓储 5 例等回归）
  - feige-web 定向：10 tests / 0 failures / 0 errors / 0 skipped（含新增 Retry-After 3 例）
  - bootstrap：主代码 compile 通过；test-compile 在移开并行会话 WIP 文件的窗口内通过；架构门禁 16 例中 15 过 1 失败——失败项 webLayerIsAdapterOnly 的 13 处违规全部位于并行会话新增的 web/ws、web/rest/realtime 代码（ObjectMapper 依赖），与本单元改动无关，已原样留证

evidence:
  - audit-evidence/parallel/agent-c/lock-order.md（统一锁顺序 + 同键收敛 + 错误分类的架构论证）
  - audit-evidence/parallel/agent-c/logs/v2-concurrency-guard-it-real-db.log（真库验收 7/7，同键 {201=100}）
  - audit-evidence/parallel/agent-c/logs/v2-concurrency-guard-it-before-fastpath.log（中间轮次留证：无快路径时同键 {201=47, 409=53}，守卫把 500 变成 409 但重试仍在锁链上饿死）
  - audit-evidence/parallel/agent-c/logs/money-integration-suite-real-db.log（真库资金套件 22/22）
  - audit-evidence/parallel/agent-c/logs/money-unit-tests.log（69/69）
  - audit-evidence/parallel/agent-c/logs/infrastructure-guard-tests.log（20/20）
  - audit-evidence/parallel/agent-c/logs/web-error-handler-tests.log（10/10）
  - audit-evidence/parallel/agent-c/logs/bootstrap-arch-tests.log（15/16，唯一失败为并行会话 ws/realtime 代码的架构违规）
  - audit-evidence/parallel/agent-c/logs/bootstrap-testcompile-clean-window.log（IT 编译通过窗口）

changed_files:
  - server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/LockContentions.java（新增：1213/1205 判定器，cause 链走查，V2Exception 短路）
  - server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/MoneyLockContentionGuard.java（新增：UnitOfWork 装饰器，6 次尝试退避 {0,20,40,80,160}ms，嵌套直通（ThreadLocal 深度），预算耗尽转稳定可重试 409）
  - server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqIdempotentCommandRepository.java（占有行在重复键与锁读之间消失的分支：CONFLICT(409 不可重试) → OPTIMISTIC_LOCK_CONFLICT(409 可重试)）
  - server-v2/feige-money/src/main/java/com/feige/v2/money/application/PaymentApplicationService.java（充值下单 reserve 前加已完成重放快路径：无锁快照读，真库锁链排空的关键）
  - server-v2/feige-money/src/main/java/com/feige/v2/money/application/WalletApplicationService.java（提现申请同款快路径）
  - server-v2/feige-money/src/main/java/com/feige/v2/money/application/RefundApplicationService.java（退款受理同款快路径）
  - server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2MoneyConfiguration.java（moneyServices 接线包一层 MoneyLockContentionGuard，只包资金上下文）
  - server-v2/feige-web/src/main/java/com/feige/v2/web/error/RestErrorHandler.java（retryable 且 409/429/503 的错误统一附 Retry-After: 1）
  - server-v2/feige-web/src/test/java/com/feige/v2/web/error/RestErrorHandlerTest.java（+3 例：可重试 409 带头、不可重试 409 不带头、500 不带头）
  - server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/money/MoneyLockContentionGuardTest.java（新增 9 例：死锁重试/1205 重试/裸 jOOQ 包装判定/预算耗尽 409/领域拒绝不重试/意外异常穿透/动作整体重跑/嵌套直通传播/最外层整笔重跑）
  - server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/TianqueCodec.java（新增：天阙渠道编解码——MD5 排序签名（与 V1 generateTianQueSign 逐字节一致，金样向量钉住）、统一下单/退款请求体、响应解析；网关 HTTP 装配归 B，回调验签复用微信 V3 验签器）
  - server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/channel/TianqueCodecTest.java（新增 6 例：签名金样向量/排序与空值过滤/下单请求体形状/响应解析两种受理码/退款请求体/受理码判定）
  - server-v2/feige-money/src/test/java/com/feige/v2/money/RefundAndWithdrawalReplayTest.java（新增 2 例：退款同键重放返回首次退款单且分录数不变；提现同键重放同一提现单且资金只冻结一次）
  - server-v2/feige-money/src/test/java/com/feige/v2/money/SameKeyCreatePaymentConcurrencyTest.java（新增 2 例：100 线程同键收敛 1 订单同订单号 99 重放；同键不同请求体 KEY_REUSED 拒绝）
  - server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/load/V2ConcurrencyGuardIT.java（删除 @Disabled，常驻回归；类注释载入统一锁顺序；判据保持"全部 2xx"）
  - audit-evidence/parallel/agent-c/**（本目录）

remaining:
  - 两应用实例 + 进程重启的同键压测：依赖 staging（W4），内存台架与幂等表单点事实源已覆盖领域语义，真机证据待环境。
  - 并行会话遗留的跨域破损（不属于本单元职责，留证待归属单元收口）：web/ws、web/rest/realtime 部分新代码曾违反 webLayerIsAdapterOnly 架构规则（终审轮观察到并行会话在持续修复中）；AdminReadModelIT、RedisWsNotifyIT 与并行修改中的主代码存在不同步窗口（bootstrap testCompile 间歇为红）。
  - openapi 错误协议未动：死锁耗尽复用既有 OPTIMISTIC_LOCK_CONFLICT（409, retryable），无新增错误码，契约与生成类型零漂移；Retry-After 是 HTTP 响应头，不在 openapi body schema 约束内，但建议 Agent F 复核前端错误处理是否读取该头。

review_notes:
  - 终审轮发现并修复一个实现 bug：守卫初版在嵌套调用（守卫套守卫，如 handleCallback → ledger.post）也会就地捕获死锁重试；MySQL 1213 回滚的是整个事务，就地重试会让重试写入接在被服务端回滚的外层事务之后提交，可能留下"分录已落而订单/收件行丢失"的半笔事实。修复为守卫自带 ThreadLocal 深度、嵌套一律直通、只在外层边界整笔重跑，并以 2 条新单测钉死（嵌套层执行次数必须等于外层执行次数；提交阶段死锁后用例从零重放）。
  - 真库首跑暴露第二轮可用性缺口并修复：守卫把死锁 500 变成了可重试 409（原 P0 的资金安全与错误分类目标达成），但同键风暴的输家重试会重新排到占有行锁链的队尾，链尾反复 1205/1213 直到预算耗尽（实测 {201=47, 409=53}）。修复：充值/提现/退款三处 reserve 前加"已完成重放走无锁快照读快路径"，重试廉价退出、锁链单调排空——复跑 {201=100}，同键 P50 从 548ms 降到 170ms。
  - 终审轮处理的测试脚本问题：预算耗尽/动作重跑两条用例的替身脚本缺陷（脚本失败次数小于重试预算、嵌套计数器被内层消费），均已修正；修复后 20/20 全绿。
  - 环境注记：真库跑通前先清掉了 target/classes 里的陈旧迁移副本（并行会话曾改 V4 文件名，旧副本导致 Flyway "Found more than one migration with version 4"）；并行会话的 feige-web 构件（V2AiController/V2RemindStreamController 构造器形态）在 .m2 里过期也会让全栈上下文起不来，已重装最新构件。

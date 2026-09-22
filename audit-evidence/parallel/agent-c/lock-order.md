# 资金写路径统一锁顺序与同键并发收敛（Agent C 架构证据）

对应：V2-DELIVERY-AUDIT-2026-09-22 §6.2 Agent C 执行步骤 1、2、3（P0-3）。
代码落点：`MoneyLockContentionGuard`（`server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/`）类注释持有同款顺序表，本文是展开版。

## 1. 统一锁顺序

资金上下文内所有多步写事务（充值下单、渠道回调入账、退款、提现冻结/出款、对账补偿）按以下全序加锁；跨用例不出现反序，因此任意两个资金事务不会构造出锁环：

```
 1. idempotency_record            幂等占有（唯一键竞争：先 INSERT 撞 1062，再 FOR UPDATE 当前读判重）
 2. callback_inbox                渠道回调收件行（recordIfAbsent 先落"渠道说过什么"）
    payment_order / refund_order / settlement_record / compensation_case   业务单据
 3. money_ledger_entry            分录追加（append-only，只 INSERT）
 4. ledger_account                余额检查点 CAS（平台备付金科目在前，用户/担保科目在后；
                                   一行一列 version 同时撑 AVAILABLE/FROZEN 两个槽位）
 5. wallet_projection_receipt
    + wallet_account              钱包读模型投影（firstTimeMutation 回执去重）
 6. durable_job / outbox / audit  任务、事件与留痕（最后写，失败可重放）
```

顺序纪律的三个落点：

- **占有最先、留痕最后**：幂等占有在第 1 步拿到"唯一赢家"资格，同键的其余请求在最前面就被
  收敛成重放（同一个订单号），根本走不到账本——这是"100 并发恰好 1 张订单、1 条资金事实"的
  结构性来源；outbox/audit 放最后是因为它们可重放，锁持有时间最短。
- **已完成重放走无锁快路径**：充值下单/提现申请/退款受理在 reserve 之前先做一次快照读
  （`idempotency.find`），命中已完成记录直接重放，不去排占有行的行锁。真库实测（真 MySQL +
  100 并发同键）证明这是可用性的关键：没有它，锁链尾部的重试者反复 1205/1213 直到守卫预算
  耗尽（{201=47, 409=53}）；有了它，重试廉价退出、锁链单调排空（{201=100}，P50 从 548ms 降到 170ms）。
- **账本内部固定"平台科目 → 用户科目"**：所有用例的 LedgerLeg 给出顺序都遵守它
  （`PaymentApplicationService#postCaptureFact`：先 cash 后 payee；退款红冲同序），
  反序路径不存在，同表多行的加锁次序因此确定。
- **检查点 CAS 是兜底不是依赖**：即使将来某条新路径把 4/5 两步写反（理论锁环），
  检查点条件更新只会以 `OPTIMISTIC_LOCK_CONFLICT`（0 行受影响）失败并触发重读重算，
  加上本守卫对残余 1213/1205 的有界重试，顺序纪律不必依赖"零失误"。

## 2. 同键并发收敛（唯一键竞争，不是先查后插）

`JooqIdempotentCommandRepository.reserve` 的占有动作是单一入口：

1. 直接 `INSERT`（正常 INSERT，不用 INSERT IGNORE——真 bug 必须照抛）；
2. 撞唯一键（1062）后做 `SELECT … FOR UPDATE` 当前读：可重复读快照看不见对方刚提交的行，
   锁读等对方事务结束后必然能看见；
3. 同请求指纹 → 重放既有记录（同订单号）；不同指纹 → `IDEMPOTENT_KEY_REUSED`（409）；
4. 占有行在重复键与锁读之间被并发清掉（过期接管/回滚窗口）→ `OPTIMISTIC_LOCK_CONFLICT`
   （可重试 409，本次整改从不可重试的 `CONFLICT` 改正）。

先查后插（`SELECT FOR UPDATE` 空行 + INSERT）在 RR 下会对间隙加 GAP 锁，100 路同键时
互相阻塞在对方 GAP 锁上形成经典死锁——这就是 P0-3 记录的 {201=13, 500=87} 的根因。
INSERT-first 全程只碰记录锁，没有 GAP 锁，从结构上消除了这一死锁形态。

## 3. 残余 1213/1205 的有界重试与错误分类

- `MoneyLockContentionGuard implements UnitOfWork` 包住资金侧唯一的 `JooqUnitOfWork`
  （接线点：`V2MoneyConfiguration#moneyServices`，只包资金上下文）。
- **嵌套直通**：守卫用 ThreadLocal 深度识别"守卫套守卫"的嵌套调用（`handleCallback` →
  `ledger.post` 等用例套用例是常态）并直通不捕获——MySQL 1213 回滚的是整个事务，
  若在嵌套层就地重试，重试写入会接在被服务端回滚掉的外层事务之后提交，
  留下"分录已落而订单/收件行丢失"的不同步半笔事实；争用异常必须一路抛到最外层守卫，
  由它回滚整笔、完整重跑用例。该语义有专属单测钉住
  （`nestedContentionPropagatesToOuterBoundary` / `outerRetryReRunsEntireUseCaseAfterCommitDeadlock`）。
- 判定（`LockContentions.isLockContention`，沿 cause 链）：Spring 翻译的
  `PessimisticLockingFailureException`（1213→DeadlockLoser、1205→CannotAcquireLock 的公共父类）、
  裸 `SQLException` 错误号 1213/1205、消息文案兜底；`V2Exception` 短路返回 false（领域拒绝不重试）。
- 重试：默认 6 次尝试，退避 {0,20,40,80,160}ms；争用失败时事务已整笔回滚，重跑即完整重放用例，
  幂等占有把重跑收敛到同一张订单。
- 预算耗尽：抛 `OPTIMISTIC_LOCK_CONFLICT`（稳定 409，`retryable=true`），原始死锁作为 cause 保留
  供日志排障；绝不翻成 500。
- HTTP 层：`RestErrorHandler` 对 retryable 且状态 ∈ {409,429,503} 的错误统一附 `Retry-After: 1`。
- 上游协作者行为（已核对，无需改动）：`LedgerApplicationService.post` 把 409 冲突当作 CAS 冲突
  继续自己的 5 次重读重算循环；`PaymentApplicationService.invokeChannelCreate` 捕获 409 后按
  最新订单状态返回并跳过；`MoneyDurableJobWorker` 对失败任务做退避重投——三类调用方都不把
  409 透传成故障。

## 4. 已知边界（如实记录）

- 100 路同键风暴中，若赢家的事务在提交阶段连续 6 次被选为死锁受害者（未观测到的极端形态），
  输家最终收到可重试 409 而不是 201——资金安全不受影响（无重复订单/无重复资金事实），
  客户端带同一把键重放即收敛；可用性由 `V2ConcurrencyGuardIT` 的全 2xx 断言在真库上盯防。
- 多应用实例、进程重启、RabbitMQ 事件链路的同键语义依赖幂等表是唯一事实源（Redis 不参与判定），
  结构上跨实例成立；真机两实例压测属 staging 证据，本机无 Docker，登记为 remaining。

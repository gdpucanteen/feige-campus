# W2-1 ConcurrentRefundTest 偶发翻红：取证与收口（2026-09-21，工程师 W2）

## 结论
不是生产竞态，也不是 awaitAll 超时，而是**断言钉住了调度结果**：
`concurrentIdenticalSettlementSettlesOnce` 要求"至少有一个调用方失败"
（`.filteredOn(!succeeded).isNotEmpty()`），而 `SettlementApplicationService#settleInTx`
的首查分支是——命中已结算记录就**原样返回首次结果**（成功，ledgerReplayed=true、0 分录），
不抛错。赢家若在其余三个调用方读到快照之前完成提交，四个调用方全部以"重放成功"返回，
失败集为空 ⇒ 断言红。原用例自己的注释已经写对了这一点（"落败方有两种合法表现"），
断言却把其中一种当成了必须。

## 复现（改前）
负载条件：30 个 CPU 忙等进程 / 24 核，`mvn -o test -pl feige-money -am -Dtest=ConcurrentRefundTest`
- ITER=1 RED：`ConcurrentRefundTest.concurrentIdenticalSettlementSettlesOnce:169
  [落败方只能是"已有一路在处理"的两种表现…] Expecting actual not to be empty`
- ITER=2..6 green —— 与 §20.4 "偶发翻红、单跑 3/3 绿" 的现象一致（本机 1/6 命中率）。

排除掉的两个假设（都做过实证，不是推断）：
1. `surefire:test` 不带 `-am` 的 4/4 Error 是**加载了本地仓库里旧的 feige-contracts jar**
   （`NoClassDefFoundError: PaymentBizType`），与本缺陷无关，实验作废重做。
2. "内存台架多语句不原子 ⇒ 超额退款"这个更吓人的猜测不成立：40 轮 ×2 场景的压力探针
   `reds=0/40`——`ledger.post` 的检查点 CAS + 边界外重试把"总额不超付"守住了，探针已删除。
   （第一次想用 `-Djunit.jupiter.testinvocation.count=60` 复现是无效的：该参数只作用于
   `@TestTemplate`，对普通 `@Test` 不起作用——探针因此才改成手写循环。）

## 修法
1. 断言改为与调度无关的不变量：四个调用方都有结论 + 恰好一个 `fundsMovedNow()` +
   报错者只能落在 {SETTLEMENT_ALREADY_DONE, OPTIMISTIC_LOCK_CONFLICT}（去掉 isNotEmpty）。
2. 新增确定用例 `lateCallerReplaysFirstSettlementResult`：把"赢家提交后后来者原样重放"
   这一极钉成确定事实（同一 settlementId、entryCount=0、卖家余额只推一次、SETTLEMENT_SUCCEEDED 事件 1 条），
   使"重放成功"不再是并发用例里的运气分支。

## 改后验证
- 同一负载条件连跑 6 次：6/6 green。
- 负载下整模块：feige-money 全绿、feige-commerce 全绿。

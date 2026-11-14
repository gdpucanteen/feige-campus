# GAP2-b14 测试与前端共享模块逐行审查报告（L1）
> 审查范围：GAP2-b14 清单 45 文件 / ~9,550 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0（文件 8/15 按清单 start=80 分配 81-末行，已读满），未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 3；A 3 / B 0 / C 0
- 一句话判断：本切片以测试文件为主（43/45），两个生产源码文件（error-reporter.ts、pull-refresh-gesture.ts）整体健壮，3 条 P3 均为整洁度/边缘场景问题，不阻断上线。

## 2. 最致命的 3 条
本切片无 P0/P1。3 条 P3 按严重度排列：
1. GAP2-P3-002 `apps/mini-program/src/v2/shared/error-reporter.ts:132-153` — flushPendingReports 并发无锁，短时间多错误可能导致本地队列覆盖
2. GAP2-P3-001 `apps/mini-program/src/v2/shared/pull-refresh-gesture.ts:86-90` — 多回调包装不 await，H5 下拉刷新指示条提前消失
3. GAP2-P3-003 `server-v2/feige-infrastructure/src/test/java/.../RecordingDatabase.java:57` — SELECT 检测漏 WITH/CTE 前缀

## 3. 逻辑正确性判读
- **状态机**：本切片以测试文件为主，不涉及生产状态机。测试中钉住的状态迁移（SecondhandRefundNegotiation、ErrandLocationSweep、MoneyDurableJobWorker）与生产契约一致。
- **并发/幂等/事务**：测试文件验证了 CAS（compareAndSet 期望版本）、幂等键（Idempotency-Key 400 校验）、事件 outbox 复用等关键路径。生产源码 error-reporter.ts 的防抖（30s 同页同错一次）和失败队列（max 20）设计合理。
- **金额账务**：MoneyReadPathsIT 在真 MySQL 上验证了支付列表/提现列表的租户隔离和游标方向；金额用 Money.ofCnyMinor(long minor)，无裸 BigDecimal。
- **租户越权**：Controller 测试（V2AdminErrandProfile、V2AddressBook、V2ErrandHandoff、V2AdminApproval）均验证 tenantId 取自令牌而非请求体；跨账号 404 测试到位。
- **失败态降级**：error-reporter.ts 所有内部异常 catch 后静默（不抛给业务）；pull-refresh-gesture.ts 回调 reject 不影响指示条收起；Gauge 测试验证探针异常保留上次快照。
- **契约一致性**：Controller 测试断言 JSON 形状（non_null 缺键、脱敏字段、租户/账号键缺席）；前端 spec 断言 URL/方法/skipRetry 透传。
- **可观测性**：CommerceAnomalyGaugesTest、EventBacklogGaugesTest、EventBacklogGaugesTest 验证了 Gauge 名字、label、排空归零、探针独立失败。

## 4. 功能完备性缺口
本切片为测试+前端共享工具，不涉及新业务功能。无上线前必须补齐项。

## 5. findings 明细
### GAP2-P3-001（A，P3）
- 位置：`apps/mini-program/src/v2/shared/pull-refresh-gesture.ts:86-90`
- 问题：`resolvePagePullDownHandler` 在数组形态时 `return () => fns.forEach((fn) => fn())`，返回 undefined。
- 影响：H5 页面若注册多个 `onPullDownRefresh` 钩子，`onTouchEnd` 拿到 undefined 后 `Promise.resolve(undefined).finally()` 一个微任务就重置 refreshing 指示条，用户看不到刷新中状态。
- 证据：`return () => fns.forEach((fn) => fn())`
- 建议：改为 `return () => Promise.all(fns.map(fn => fn()))`。

### GAP2-P3-002（A，P3）
- 位置：`apps/mini-program/src/v2/shared/error-reporter.ts:132-134, 141-153`
- 问题：`dispatch` 成功后 `void flushPendingReports()` 无并发守卫。短时间多个 JS 错误可触发多个并发 flush，各自读同一 pending 列表、各自上传、各自 `savePending`，后写覆盖先写的 survivors。
- 影响：最坏情况已上传成功的条目未从本地队列移除（重复上报），或未上传条目被误清。
- 证据：`void flushPendingReports()`
- 建议：加 `isFlushing` 标志防重入。

### GAP2-P3-003（A，P3）
- 位置：`server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/money/RecordingDatabase.java:57-58`
- 问题：`probing` 判断用 `regionMatches(true, 0, "select", 0, 6)`，jOOQ 生成 `WITH ... SELECT`（CTE）时不以 select 开头，被误判为 DML，会从 failures 队列吞掉一条本不该消费的失败注入。
- 影响：若仓储改用 CTE，失败注入测试可能因队列错位而误报。
- 证据：`boolean probing = context.sql().trim().regionMatches(true, 0, "select", 0, 6);`
- 建议：扩展为同时识别 "with" 前缀（大小写不敏感）。

## 6. 覆盖账本摘要
45 文件全部完整读。异常项：无。详见 ledger.csv。

## 7. 旧结论复核
本切片未涉及旧报告结论，不适用。

## 8. 死代码与半成品清单
本切片无生产源码死代码。两个生产文件（error-reporter.ts、pull-refresh-gesture.ts）均有对应测试（offline-banner.spec.ts、pull-refresh-gesture.spec.ts）和注入点（installErrorReporter、installH5PullRefresh），非半成品。

## 9. 本次审不出结论的问题
- error-reporter.ts 的 `context.requestPath` 是否包含 query string（潜在 PII）：需读 client.ts 确认，超出本切片范围。
- 真 ES/真 MySQL 上 IT 的实际运行结果（skipped 数、docker daemon 可用性）：L3 运行时验证负责。

## 10. 自检
- 抽 3 条 finding 回读：
  1. GAP2-P3-001：回读 pull-refresh-gesture.ts:89，确认为 `return () => fns.forEach((fn) => fn())`，成立。
  2. GAP2-P3-002：回读 error-reporter.ts:134，确认为 `void flushPendingReports()`，且 141-153 无锁，成立。
  3. GAP2-P3-003：回读 RecordingDatabase.java:57，确认为 `regionMatches(true, 0, "select", 0, 6)`，不识别 with，成立。
- ledger 45 行 = 清单 45 行，文件数一致。
- 无"读目录当读文件"。

# GAP2-b12 测试与夹具层逐行审查报告（L1）
> 审查范围：清单 23 个文件（server-v2 单测/真库 IT + mini-program v2 测试与样式令牌），约 11.5k 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 23 文件，完整读 23，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 1；A 1 / B 0 / C 0
- 一句话判断：本切片全部是测试与夹具资产，断言密度高、夹具与聚合语义对齐（真库 IT 普遍含"种子必须真落库"自证与装配边界自证），无阻断上线问题；仅 1 条遗留调试输出需清理。

## 2. 最致命的 3 条
本切片无 P0/P1/P2。唯一 finding：
1. [GAP2-P3-001] `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/events/EventDeliveryIT.java:280-285` — DLX 用例里残留 3 处 `System.out.println("[DIAG] ...")` 调试输出，应删或换日志。

## 3. 逻辑正确性判读
- **测试质量（3.1-8 重点）**：23 个文件无一 `@Disabled`、无假设跳过；真库 IT（PaymentBizRefIT / MoneyJobLeaseAndTopUpIT / CommercePartyPagingCursorIT / NotificationOutboxIdentityIT / SocialCommentRollbackIT / EventBacklogProbeIT / EventDeliveryIT / MoneyLedgerVerticalSliceIT / SecondhandArbitrationSettlementIT / CommerceV18AdaptersIT）均使用 Testcontainers MySQL 8.4，且普遍带"Flyway 必须真跑过""种子行 count= 自证""DSL 装配必须带 ThreadLocalTransactionProvider"等防空转断言；多为注释说明改坏后会真红的形状，不属于"mock 掉被测逻辑"。
- **并发/幂等测试**：PaymentBizRefIT V96 担保 live 唯一用真库双线程 CountDownLatch 对插（只许 1 成功、输家 409 非 500）；MoneyJobLeaseAndTopUpIT 租约/接管/退避/预算耗尽 FAILED 全用显式时刻入参复现；MoneyLedgerVerticalSliceIT 12 线程钱包扣减"恰好 10 成 2 不足、余额归零不超卖"、3 线程并发冻结"每笔都是新事实"——判据与资金不变量一致。
- **金额**：测试内金额均为 `Money.ofCnyMinor(...)` 直造，无裸 double 参与断言计算。
- **租户/越权测试**：管理端 controller 测试（Read/Moderation/Order/Secondhand/Campus）逐用例钉"未认证 401、非学生 403、跨租户 404、参数只信身份上下文"，IDOR 方向覆盖到位。
- **失败态**：CommerceTimeoutDispatcherTest 把失败账记账/退避/死信/fail-open 读数故障逐分支钉死；CommerceSettlementWorkerTest 钉"先路由后标记、标记被抢回执仍送达、重放按已终态吸收"。
- **可观测性**：EventBacklogProbeIT 整类就是为指标读数在真 schema 上补的证据（列名写错即抛、空表读数口径、最老年龄取 MAX 而非第一行）。

## 4. 功能完备性缺口
无（本切片为测试资产，不承载生产功能）。

## 5. findings 明细
- **GAP2-P3-001**（A）：位置 `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/events/EventDeliveryIT.java:280-285`。问题：`malformedMessageGoesToDlx` 内残留 `System.out.println("[DIAG] t=... work=... dlq=...")` 与 `"[DIAG] DLQ got message at probe ..."` 调试输出，测试通过时也往 CI 日志打噪声。影响：无功能影响，仅整洁度。建议：删除三处 println，诊断失败已由末尾 `fail("DLQ 空，work=..., dlq=...")` 承担。证据：`System.out.println("[DIAG] t=" + i + " work=" + workState.getMessageCount() + " dlq=" + dlqState.getMessageCount());`。

## 6. 覆盖账本摘要
异常项：仅 `design-tokens.scss` 清单行数 555 与实际文件末行 592 不符（以实际 592 行完整读完，内容为 SCSS 设计令牌，无问题）。其余 22 个文件清单行数与实际末行一致。明细见 ledger csv。

## 7. 旧结论复核
本切片未携带需复核的旧结论条目。

## 8. 死代码与半成品清单
无。23 个文件全部为测试/夹具资产，被 `pnpm test` / Maven Surefire 正常引用。

## 9. 本次审不出结论的问题
- 全部 `@Tag("integration")` 真库 IT（10 个）本轮仅静态阅读，未执行；其断言真实性需 CI/真 Docker 环境验证（C 类，本切片不跑命令）。
- 跨切片线索排除：trade.spec.ts 多处断言 URL 为 `http://localhost:8092`（如 trade.spec.ts:130）。已顺藤核实 `apps/mini-program/src/v2/services/api/client.ts:84-89`：生产（非 H5）未注入 `TARO_APP_API` 时第 86-88 行直接 throw fail-closed，localhost 仅 dev 兜底，故 spec 锁的是 dev 契约，**不成立为缺陷**，记录在此供前端 api-client 切片知悉。

## 10. 自检
- 抽 3 条回读核对：
  1. GAP2-P3-001 → EventDeliveryIT.java 第 280-281、285 行确有 `System.out.println("[DIAG]...")`，成立。
  2. MoneyLedgerVerticalSliceIT:260 断言 `rowVersion == 2L`，重算：开户 0 → seed 注资推到 1 → 冻结推到 2，成立。
  3. SocialCommentRollbackIT:138 断言 `countComments()==1`：种子父评论 1 行 + 失败子评论随事务回滚 = 1，与对照组 :154 `==2` 闭环，成立。
- ledger 23 行 = 清单 23 行，逐一对应；无"读目录当读文件"。

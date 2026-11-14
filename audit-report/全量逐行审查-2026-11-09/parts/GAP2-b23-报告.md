# GAP2-b23 测试代码补读批（L1）
> 审查范围：server-v2 测试源码 45 文件 / 约 11341 行（含 feige-platform/pom.xml）；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）
> 本批全部为 `src/test/**` 测试代码 + 一个 pom，不审生产逻辑；按 3.1-8「测试质量」口径判定。

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0；read_to_line 全部 = 文件末行（与 inventory 末列一致）。
- 发现：P0 0 / P1 0 / P2 0 / P3 2；A 2 / B 0 / C 0。
- 一句话判断：本批测试整体质量高（真实状态机 + fakes、并发/幂等/CAS/越权/错误码断言齐全），不构成上线阻断；仅 2 处测试整洁度问题。

## 2. 最致命的 3 条
无 P0/P1/P2。最低优先级 2 条：
1. [GAP2-P3-001] V2SecondhandPolicyControllerTest.java:76-77,90-91 — 毕业季标题写作 `\\uXXXX` 字面量，运行期是 ASCII 转义串而非中文，中文 JSON 往返从未被真验证。
2. [GAP2-P3-002] JooqContentReportRepositoryTest.java:106-107 — `open().open() ? ... : open()` 三元永真，`: open()` 为死分支。

## 3. 逻辑正确性判读（测试质量视角）
- 状态机：ErrandV4FulfillmentFlowTest / ErrandSettlementIdempotencyTest 用真实 ErrandApplicationService + in-memory fakes，覆盖同意定位闸、证据两阶段、收货码锁定/重生成、三种完成方式（收货码/自动/管理员）、异议阻断、售后退款、超时谓词分流、并发抢单(8 骑手)与并发完成(16 线程)。终态迁移拒绝、幂等键 `<orderId>:RIDER_EARNING` 单条命令、OPTIMISTIC_LOCK_CONFLICT 落败方向均有断言。
- 金额：断言金额与拍脑袋核对一致——¥15/3% 抽成=1455 分(V4:309)、¥20/3%=1940 分(Idem:175)、10% 快照抽成 1500×0.9=1350(V4:892)、违约扣款 ¥2=200 分(Idem:594)、快照比例 0 时 riderDebit=0 且照退款(V4:908)。分单位与 long minor 一致，无裸 double 入账断言。
- 幂等/并发：同键不同体重放拒 IDEMPOTENT_KEY_REUSED(V4:595)；在途退款不被二次换工单重复出账(Idem:615)；SETTLEMENT_SUBMIT 按订单事实分流不串道(Idem:558)。fakes 用 ConcurrentHashMap 且 V4:458 显式按 aggregateId 过滤取命令，避免 `.get(0)` 取错——作者意识到了并发集合顺序问题。
- 租户/越权：控制器测试断言 tenantId 取自签名态而非请求体；陌生人/发布者/骑手对收货码提交与重放的 ACCESS_DENIED 方向明确(Idem:223)；跨校作者 403、作者不存在 404 分开答(Interaction:285)。
- 失败态/降级：渠道未装配 503 fail-closed(Policy:220)；SLA 服务未注入抛 INTERNAL_ERROR 而非静默(V4:811)；空学校名单=不发 SQL(CrossTenant:42)。无「伪装成功」。
- 可观测/契约：JOOQ 测试用 RecordingDatabase 断言 WHERE/CAS version/唯一键 1062/键集翻页/SQL 侧 GROUP BY，不读密文正文(Rating:179)。控制器测试断言 JSON 形状、缺幂等键 400、401/403/404 码值。
- 未发现 `@Disabled`、`Assumptions` 跳过或 mock 掉被测逻辑本身的情况。

## 4. 功能完备性缺口
本批为测试代码，无生产功能缺口需补。上线前必须项：0。

## 5. findings 明细
- **GAP2-P3-001（A）** V2SecondhandPolicyControllerTest.java:76-77,90-91：`okDecision()` 与 jsonPath 期望均用 `"\\u6BD5\\u4E1A\\u5B63\\u6E05\\u4ED3"` 形式 Java 字面量，运行期值为 ASCII `\u6BD5...` 而非中文「毕业季清仓」；stub 与断言同值故自洽通过，但中文毕业季标题的 JSON 往返从未被真正打到。建议改直接中文字符串。
- **GAP2-P3-002（A）** JooqContentReportRepositoryTest.java:106-107：`open().open() ? new Report(...UPHELD...) : open()` 恒取左支，`: open()` 不可达且二次新建行，易误读。建议删三元直造 UPHELD 行。

## 6. 覆盖账本摘要
45 行 ledger 全部「完整读 / read_to_line=末行」，与 inventory 45 行一一对应，无异常项。明细见 GAP2-b23-ledger.csv。

## 7. 旧结论复核
本批为补读新分配，无对应旧结论。

## 8. 死代码与半成品清单
本批均为被 Maven Surefire 编译/运行的测试类，无孤立死代码。`InMemoryErrandAppealStore` 是 web 测试装配的内存仓储（注释声明与生产 jOOQ 语义对齐），属测试夹具，非生产死代码。

## 9. 本次审不出结论的问题
- 这些测试是否真在 CI 全绿：本轮只读未跑 `mvn test`（只读铁律），skipped 数与编译结果未验证。
- 金额/状态机的生产实现正确性：测试断言成立不代表生产无 bug，需 L2 跨文件数据流与 L3 真库联调复核。

## 10. 自检
抽 3 条回读源码核对行号：
1. GAP2-P3-001 行号 76-77/90-91 —— 重读 V2SecondhandPolicyControllerTest:74-93，字面量与行号吻合，成立。
2. GAP2-P3-002 行号 106-107 —— 重读 JooqContentReportRepositoryTest:103-119，三元与行号吻合，成立。
3. 覆盖核对 —— 重读 ErrandSettlementIdempotencyTest 末行 827 = inventory 末列 827，文件末行吻合；ledger 45 行 vs 清单 45 行一致。
无「读目录当读文件」。

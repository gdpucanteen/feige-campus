# GAPC9 feige-infrastructure 仓储层测试（money/platform/social）逐行审查报告（L1）

> 审查范围：`server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/{money,platform,social}`，45 文件 / 7,576 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要

- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 2；A 2 / B 0 / C 0
- 一句话判断：本切片是 jOOQ 仓储层的「SQL 形状 + 绑定值」断言测试集，全部基于 `RecordingDatabase` mock 连接；测试本身写得严谨（CAS 绑期望版本、唯一键按索引名翻译、租户谓词下推、AAD 密文、键集翻页、LIKE 转义、append-only 审计均被钉死），未发现测试缺陷或被测试仓储的隐藏 bug；唯一可改进项是测试替身（RecordingDatabase）在 platform/social 两个包各拷一份。

## 2. 最致命的 3 条

无 P0/P1。下列为 P3：

1. `GAPC9-P3-001` `db/platform/RecordingDatabase.java:28` 与 `db/social/RecordingDatabase.java`（174 行，不在本切片清单内）是同一份 mock 的两份拷贝，social 版多了 `enqueueEmptySelect()` / `enqueueExists()` / `statementCount()`。两份漂移后任何一边加新方法另一边不会报错，长期会腐烂。
2. `GAPC9-P3-002` 本切片 45 个文件全部走 `RecordingDatabase` mock，不发真 SQL；方言行为（DATETIME 比较、`ON DUPLICATE KEY UPDATE` 歧义列、`FOR UPDATE SKIP LOCKED` 真库行为）只能靠 integration test 兜底——测试注释自己也写明了（如 `OutboxRepositoryJooqPurgeTest.java:21`）。这是已知缺口而非缺陷，需在 wave2/L3 用真库 IT 复核。

## 3. 逻辑正确性判读（按 3.1 逐项）

本切片是**测试代码**，判读对象是「这些测试是否真的断言了生产仓储的关键不变量」。

- **状态机 / 并发幂等事务**：CAS 谓词绑期望版本（而非对象自身版本）被多处钉死——
  - `JooqApprovalRepositoryTest.java:96-99`：`WHERE` 绑 `current.version()=0L` 而非推进后的 `approved.version()=1L`；
  - `JooqDurableJobRepositoryTest.java:160-177`：版本不连续适配器直接拒绝（`hasMessageContaining("乐观锁版本不连续")`）；
  - `JooqPaymentOrderRepositoryTest.java:88-102` / `JooqRefundOrderRepositoryTest.java:79-94` / `JooqSettlementRepositoryTest.java:68-82` / `JooqWalletRepositoryTest.java:44-66`：0 行受影响一律抛 `OPTIMISTIC_LOCK_CONFLICT`。
  - 唯一键按索引名分流：`uk_payment_out_trade_no`→CONFLICT、`uk_payment_escrow_live`→PAYMENT_STATE_TRANSITION_DENIED、`uk_refund_inflight`→PAYMENT_STATE_TRANSITION_DENIED、`uk_settlement_event/scope`→SETTLEMENT_ALREADY_DONE、`uk_activity_signup`→false、`uk_content_report_dedup`→false、`uk_moderation_open`→false、`uk_notification_dedupe`→false、`uk_feedback_idem`→重放返回既有工单；PRIMARY 一律抛 CONFLICT 不翻译。
- **金额账务**：`Money.ofCnyMinor(...)` 在所有测试里以 long minor 出现（2500/800/150/8800），未在测试里出现 BigDecimal 金额计算；`JooqCourseRatingRepositoryTest.java:42,83` 用 BigDecimal 是课程评分 1-5 分，非金额；`JooqSearchMirrorStoreTest.java:290` 用 BigDecimal 是 `SUM(hits)` 聚合返回类型，非金额。无金额绕过。
- **租户与越权**：所有 list/page/find 测试都钉死 `tenant_id = ?` 或 `tenant_id in (...)`；平台级任务显式 `tenant_id is null`（`JooqAdminExportJobRepositoryTest.java:131-138`）；跨校审批单与不存在同形空返回（`JooqApprovalRepositoryTest.java:166-177`）；`JooqContentAccessGatewayTest.java` 三档策略（OFF/VERIFIED_ONLY/VERIFIED_SAME_SCHOOL）+ PRIVATE/FRIENDS_ONLY 恒拒 + owner 直通 + 匿名别名。
- **失败态与降级**：`UnconfiguredNotificationChannelAdapterTest.java:32-46` 未配置渠道显式 `CAPABILITY_NOT_CONFIGURED` 不可重试；`JooqNotificationPreferenceGatewayTest.java:72-80` 缺行 = 全部开启（缺配置不等于禁言）；`JooqAiRecordStoreTest.java:274-278` `schoolContextEnabled` 读不到会话默认 false（fail-closed RAG 范围）。
- **契约一致性**：`JooqAdminReadGatewayTest.java:218-223` LIKE 元字符 `%` `_` 转义；`:248-265` 无事实源的分量（masked 列 LIKE、content 按 bizType、announcement 按 reviewOnly、content 按 verified）一律打库前拒绝；`:278-292` user 的认证状态走 coalesce 子表达式且 `sv.tenant_id = account.home_school_id` 跨校隔离。
- **可观测性**：`JooqOperationAuditGatewayTest.java:172-187` append-only（全文件无 UPDATE/DELETE）；`:160-168` outcome 为 null 拒绝写入；`JooqAuditTrailVocabularyTest.java:59-101` 两套动作词汇（身份侧点号小写 / 平台侧大写下划线）边界钉死。
- **测试质量**：无 `@Disabled`、无 `@EnabledIfSystemProperty` 跳过；无被 mock 掉被测逻辑本身的情况；每条用例都有 `@DisplayName` 中文说明它在防哪种退化。

## 4. 功能完备性缺口

本切片是测试，不直接面对业务。无功能缺口需补齐。

## 5. findings 明细

见 `GAPC9-findings.csv`。

## 6. 覆盖账本摘要

45 文件全部完整读至末行，无异常。详见 `GAPC9-ledger.csv`。

## 7. 旧结论复核

本切片无旧报告条目需复核。

## 8. 死代码与半成品清单

- `db/social/RecordingDatabase.java`（174 行，不在本切片清单内）是 `db/platform/RecordingDatabase.java` 的第二份拷贝，多了 `enqueueEmptySelect()` / `enqueueExists()` / `statementCount()`。属于测试替身重复，非生产死代码。
- 其余 45 个测试文件均被生产代码调用（`mvn test` 会跑），无死代码。

## 9. 本次审不出结论的问题

- 所有 SQL 形状断言基于 mock，真库 MySQL 8.4 上 jOOQ 渲染出的实际 SQL 文本是否与断言一致（特别是 `ON DUPLICATE KEY UPDATE` 的 `as excluded` 别名歧义、`FOR UPDATE SKIP LOCKED` 真锁行为、DATETIME(6) 绑定）需 L3 真库 IT 验证。
- 测试里构造的夹具列顺序是否与生产 `COLUMNS` 同步（如 `JooqSettlementRepositoryTest.java:37-42` 注释提到 LED-02 扩列后夹具同步）——单测能防夹具漂移，但夹具本身错了 mock 不会发现。

## 10. 自检

抽 3 条回读核对行号：
1. `JooqApprovalRepositoryTest.java:96-99`：WHERE 绑定期望版本 0L 而非推进版本 1L —— 回读确认原文为 `assertThat(bindings[6]).isEqualTo(current.version()); assertThat(bindings[6]).isEqualTo(0L);` ✅
2. `JooqInboxRepositoryTest.java:117`：`assertThat(db.wherePart()).contains("`attempts` = ?");` —— 初读时 Read 渲染丢了一个右括号，用 PowerShell `Get-Content -Skip 115 -First 5` 复核原文确为完整语句 ✅
3. `JooqSearchMirrorStoreTest.java:279`：`assertThat(db.lastSql()).contains("`hits` = (`search_hot_word`.`hits` + ?)");` —— 回读确认 ✅

ledger 与清单文件数比对：清单 45 行，ledger 45 行，一一对应。

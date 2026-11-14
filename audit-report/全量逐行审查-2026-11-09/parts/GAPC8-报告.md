# GAPC8 feige-infrastructure db 层单元测试（commerce/content/identity/money/misc）逐行审查报告（L1）
> 审查范围：`server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/**`，45 文件 / 8,012 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 4；A 4 / B 0 / C 0
- 一句话判断：本切片是仓储层 jOOQ MockConnection 单测集，断言质量整体很高（绑定值、CAS 谓词位置、AAD 行绑定、唯一键分类均被真断言锁住），不阻塞上线；4 条 P3 均为测试夹具保真度/断言强度小改进。

## 2. 最致命的 3 条
本切片无 P0/P1。最值得改的三条 P3：
1. [GAPC8-P3-001] `db/JooqRateLimitStoreTest.java:238-242` 手工造的唯一键异常是旧短消息形状，未走 `DuplicateKeyFault.of()`，不 exercise `DuplicateKeys.conflictingIndexName` 的生产消息解析路径。
2. [GAPC8-P3-002] `db/identity/JooqGrowthRepositoryTest.java:45-53` 用"绑定里是否有含 `:content:` 的字符串"启发式检测 business_event 键，而非按绑定位/精确前缀断言，断言偏软。
3. [GAPC8-P3-003] `db/{commerce,content,identity}/RecordingDatabase.java` 三份克隆已漂移（content 版多 at()/reset()，另两份没有），修一处易漏两处。

## 3. 逻辑正确性判读（按 3.1 逐项）
本切片全部为**测试代码**，按 3.1.8「测试：是否真断言、是否被 @Disabled、是否 mock 掉被测逻辑本身」判读：
- **真断言**：是。所有用例断言落在 SQL 形状 + 绑定值本身（CAS 期望版本绑在 WHERE 末位、密文可按行 AAD 解回原文、HMAC 索引列参与谓词、`for update`/`skip locked` 关键字、keyset 游标谓词）。未发现 `assertTrue(true)` 式空断言。
- **@Disabled/跳过**：45 文件全文检索未见 `@Disabled`、`Assume`、`@EnabledIf` 跳过分支。
- **mock 掉被测逻辑**：MockConnection 只模拟数据库连接，被测的仓储 SQL 构造与绑定逻辑全部真实执行；聚合（Account/ContentRecord/StudentVerification 等）走真实工厂方法，未 mock。
- **重复键分类**：`DuplicateKeysTest` 覆盖长 SQL 前缀截断窗口、cause 链、自引用 cause、裸名精确匹配、文案兜底；`IdentityValuesDuplicateKeyTest` 覆盖 1062/23000 与 Spring DuplicateKeyException 两层包装、列宽溢出不得伪装冲突。口径完整。
- **事务边界**：`JooqUnitOfWorkTest` 验动作内语句同连接执行、领域异常原样穿透、afterCommit 隔离与回滚丢弃；注释明确「物理回滚由 RegisterAtomicityVerticalSliceIT 证明」——真库回滚不在本切片 coverage 内，属已登记缺口（C 类，非缺陷）。
- **金额相关**：money 包 5 个测试全部以 `Money.ofCnyMinor(long)` 构造金额、断言 minor 列绑定 long，未见裸 BigDecimal 进入断言（DECIMAL(10,4) 令牌桶除外，那是限流令牌不是金额）。

## 4. 功能完备性缺口
测试切片无「上线做生意」功能缺口。测试覆盖缺口：
- 限流桶的唯一键重试路径未在生产形状异常下验证（GAPC8-P3-001）；人日约 0.2。
- dead_letter append 的重复键/失败传播无失败注入用例（GAPC8-P3-004）；人日约 0.2。
均不阻塞上线。

## 5. findings 明细
- **GAPC8-P3-001** A：`db/JooqRateLimitStoreTest.java:238-242`。问题：`ScriptedDatabase.enqueueDuplicateKey` 手工构造 `new DataAccessException("DML failed", new SQLIntegrityConstraintViolationException("Duplicate entry for key 'uk_bucket'",...))`，消息无 `SQL [insert…]` 前缀、无表限定；而同仓 `DuplicateKeyFault.of()`（db/DuplicateKeyFault.java:49-55）正是为模拟生产 MySQL 8 长消息形状而建，`DuplicateKeysTest` 注释（db/DuplicateKeysTest.java:13-19）明确指出旧短形状「量的是另一个形状」。若 `JooqRateLimitStore` 的 insert→CAS 重试分支依赖 `DuplicateKeys.conflictingIndexName` 解析，本测试不 exercise 该解析。影响：未来该 store 复用 DuplicateKeys 分类时无回归护栏。建议：改用 `DuplicateKeyFault.of(sql, indexName)`。证据：`"Duplicate entry for key '" + indexName + "'", "23000", 1062`。
- **GAPC8-P3-002** A：`db/identity/JooqGrowthRepositoryTest.java:45-53`。问题：`logInsertCarriesBusinessEvent()` 扫描全部绑定找「既含 `:` 又含 `:content:`」的字符串来判定流水 INSERT 带了 business_event 键，而非断言绑定位/精确前缀（如 `POST:content:`）。任何含 `:content:` 的游离绑定都会误判通过；键缺失也只会间接失败。影响：断言偏软，键格式微调可能漏红。建议：改为对首条 INSERT 绑定做精确前缀断言。证据：`value.contains(":") && value.contains(":content:")`。
- **GAPC8-P3-003** A：`db/commerce/RecordingDatabase.java`（203 行）、`db/content/RecordingDatabase.java`（235 行）、`db/identity/RecordingDatabase.java`（200 行）三份克隆已漂移：content 版多出 `at(int)/sqlAt/bindingsAt/wherePartAt/reset()`（content/RecordingDatabase.java:114-136），commerce/identity 版没有。注释说明是包可见性刻意复制，但三处修同一 bug（如 Timestamp normalize、SELECT 默认空集形状）需人工同步三处。影响：测试夹具漂移风险。建议：长期提公共 test-jar，或至少在三份文件互加「另两份在此」指针。证据：commerce 版无 at() 方法而 content 版有。
- **GAPC8-P3-004** A：`db/JooqDeadLetterRepositoryTest.java:36-45`。问题：自建极简脚本 mock 无失败注入通道（provider 只 poll MockResult，从不抛）；`append` 唯一键冲突、连接失败传播零用例，`update` 只测正常 CAS 与 version>2 参数拒绝。影响：死信落库的错误翻译路径无回归护栏。建议：补 enqueueFailure 与 append 冲突用例。证据：`return new MockResult[] {next == null ? new MockResult(1) : next};`。

## 6. 覆盖账本摘要
45/45 完整读，无部分读、无未读。异常项：无。明细见 `GAPC8-ledger.csv`。

## 7. 旧结论复核
本切片为补缺批次（GAP），无指定旧结论待复核。

## 8. 死代码与半成品清单
测试代码无业务死代码概念。三份 RecordingDatabase 克隆中，commerce 版 `setPart()`（commerce/RecordingDatabase.java:124-129）与 content 版同语义但独立维护，已并入 GAPC8-P3-003。

## 9. 本次审不出结论的问题
- 全部断言基于 MockConnection，方言行为（真 1062 消息文本、三值逻辑、DATETIME(6) 精度、SKIP LOCKED 实际行为）由 Docker 集成测试负责——本切片不验证，归 C 类运行时证据。
- `JooqRateLimitStore` 生产类是否真的调用 `DuplicateKeys.conflictingIndexName` 未在本切片文件内（生产类不在清单），P3-001 的严重度上限因此只能判 P3。

## 10. 自检
- 抽 3 条 finding 回读：
  1. P3-001 → 重读 JooqRateLimitStoreTest.java:238-242，确为手写短形状异常，与 DuplicateKeyFault 生产形状不同。成立。
  2. P3-002 → 重读 JooqGrowthRepositoryTest.java:45-53，确为子串启发式扫描。成立。
  3. P3-003 → 对比三份 RecordingDatabase：commerce 版无 at()/reset()（commerce/RecordingDatabase.java 全文仅到 line 202），content 版 line 114-136 有。成立。
- ledger 行数比对：45 行 = 清单 45 行（PowerShell 已逐行对应）。
- 无「读目录当读文件」：每文件均 Read 到 `[End of file.]`。

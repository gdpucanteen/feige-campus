# FIX-56 (R-56) feed N+1 修复证据——作者批量取数

- 时间：2026-10-20（Asia/Shanghai）
- 基线 HEAD：ec86f014；修复提交 hash 见本目录 README 尾部（提交后回填）
- 复现来源：deepdive/19-性能容量-深挖.md「新发现H-1」

## 1. 问题口径

feed 列表出口 `ContentOutletService.toItems()` 逐帖调 `realHandleOf` → `authors.findAuthor(authorId)`。
生产适配器 `JooqAuthorQueryAdapter.findAuthor` = 2 条 SQL（account PK 点查 + student_verification 最新一条）。

## 2. 修复前后 SQL 数对比

| 口径 | 修复前 | 修复后 |
|---|---|---|
| 一页 N 帖（作者均不同、均放行非匿名）作者相关 SQL | **2N 条**（N=20 → 40 条） | **2 条**（1 条 account IN + 1 条认证批量，与 N 无关） |
| 空列表 / 全部匿名或被拒 | 0 | 0（提前短路） |
| 缺失作者（账号不存在） | 逐帖各 1 条 account 查询然后落空 | 不查、缺席返回集，出口按 null 句柄处理（同语义） |

复现测试（服务层）：`ContentOutletAuthorBatchingTest`
- 修复前（红，2026-10-20 15:05:01 surefire 记录）：
  `expected: 1 but was: 0` at `ContentOutletAuthorBatchingTest.java:49`（`findAuthorsCalls`=0，即服务层从不走批量口）
- 修复后（绿，15:14:28）：Tests run: 2, Failures: 0。

复现测试（适配器层）：`JooqAuthorQueryAdapterTest#findAuthorsBatchesIntoTwoStatements`
- N=2 作者断言 `statementCount()==2`（修复前默认方法循环 = 4 条，红）；空入参 0 查询。
- 修复后（绿，15:14:43）：Tests run: 7, Failures: 0。

## 3. 行为一致性核对（与 findAuthor 同口径）

- 账号行不存在 → 缺席（原：Optional.empty → 句柄 null）；
- home_school 为 null → 认证 UNVERIFIED 且不查认证表；
- 认证只认 `tenant_id == home_school_id` 的记录、按 applied_at desc 取最新（客户端过滤+排序后 putIfAbsent）；
- `status <> ACTIVE` → disabled；muted_until/mute_reason 原样透传；
- 匿名帖子 / 被拒条目 → 不参与句柄解析（与 realHandleOf 判定一致）。

## 4. 测试结果

- feige-content 全模块：Tests run: 153, Failures: 0, Errors: 0, Skipped: 0（15:15:00 BUILD SUCCESS）
- feige-infrastructure JooqAuthorQueryAdapterTest：Tests run: 7, Failures: 0
- 测试均经 scripts/v2/mvn-lock.ps1 互斥执行（期间两个并发 mvn 排队等待，未并行）。

## 5. 改动文件

- `feige-content/.../application/ContentOutletService.java`（toItems 批量句柄 + resolveHandles/resolveHandle 辅助）
- `feige-infrastructure/.../db/content/JooqAuthorQueryAdapter.java`（覆盖 findAuthors：account IN + 认证批量）
- `feige-content/src/test/.../ContentFixtures.java`（InMemoryAuthorPort 计数 + 批量覆盖）
- `feige-content/src/test/.../ContentOutletAuthorBatchingTest.java`（新增）
- `feige-infrastructure/src/test/.../JooqAuthorQueryAdapterTest.java`（新增 2 例）

# VC-170 · Task 3 尾巴 —— V2 空库安装与结构不变量的真实复跑

- 运行时与树身份：`Temurin 21.0.11` / `Maven 3.9.16` / `Docker 29.8.0`（守护进程真实在跑，
  `docker info` 可查）；隔离工作树 `C:/Users/Admin/AppData/Local/Temp/fg-L8`，
  分支 `qoder/L8-0921`，基线 `234e3f5b`（`codex/v2-foundation`）+ 本会话改动。
- 原始输出：本目录 `install-r1..3.txt`、`baseline-r1..3.txt`、`neighbor-moneyledger.txt`、
  `baseline-selected-zero-under-integration.txt`、`m2-cross-contamination.txt`、`flagtypo-run1.txt`。

## 一 缺陷实况

台账 §1 第 3 行长期写着：`V2SchemaInstallIT` 需 Docker、`FlywayBaselineTest` 7 项静态断言
"尚未真实跑过"。本轮 Docker 可用，于是去跑 —— 跑出来三件事：

1. 两个类**从来没有被同一条命令覆盖到**。`-Pintegration` 这个 profile 同时做两件事：
   清空 `excludedGroups` 并把 `<groups>` 设成 `integration`。
   `FlywayBaselineTest` 没打标签 ⇒ 在该 profile 下**一条都不选**，而 surefire 仍然
   `BUILD SUCCESS`（`-Dsurefire.failIfNoSpecifiedTests=false` 时）。
   这正是该 profile 自己在 pom 注释里警告过的形状（"`*IT` 不在默认 includes 里，
   不显式加进来就会 0 选中还报 BUILD SUCCESS"），只不过那次踩的是另一个方向。
   **机器实证**（`baseline-selected-zero-under-integration.txt`）：
   `mvn -Pintegration -Dtest='FlywayBaselineTest'` → `Tests run: 0, Failures: 0, Errors: 0` + `BUILD SUCCESS`。
   ⇒ **要同时拿到两者的证据必须跑两条命令**：`-Pintegration` 跑 IT，不带 profile 跑 baseline。
   对照：`install-r*.txt` 每次 5 例、`baseline-r*.txt` 每次 6 例。
2. 卡面写的"`FlywayBaselineTest` 7 项"与代码不符：**实为 6 个 `@Test`**
   （版本连续 / 主键且禁自增 / BINARY(16) 列名 / 金额禁浮点 / 时间列 DATETIME(6) / 回滚脚本一一对应）。
   按实测登记，不改代码去凑 7。
3. 我自己的第一条命令就写错了 surefire 开关（`-DfailIfNoSpecifiedTests` 少了 `surefire.` 前缀），
   退出码 1、失败信息是 "No tests matching pattern"。留了 `flagtypo-run1.txt` 做记录：
   外层 `| tee` 会把退出码洗成 0，**只看管道退出码会把这读成一次成功**。

## 二 真实依赖复跑（三态 + 连跑三次）

```
$ mvn -B -ntp test -Pintegration -pl feige-bootstrap -am -Dtest='V2SchemaInstallIT' -Dsurefire.failIfNoSpecifiedTests=false
run1: Tests run: 5, Failures: 0, Errors: 0, Skipped: 0   (32.29 s)  BUILD SUCCESS
run2: Tests run: 5, ... 0                                 BUILD SUCCESS
run3: Tests run: 5, ... 0                                 BUILD SUCCESS

$ mvn -B -ntp test -pl feige-bootstrap -am -Dtest='FlywayBaselineTest' -Dsurefire.failIfNoSpecifiedTests=false
run1/2/3: Tests run: 6, Failures: 0, Errors: 0, Skipped: 0  BUILD SUCCESS  ×3
```

一次性 `mysql:8.4` Testcontainers 容器，三态都覆盖在断言里而不是靠人工：
表不存在 → `installsEveryTableAndRegistersAllOfThem` 要求 `information_schema` 实际表数
= `schema_catalog` 登记数 + 2（只容许 `flyway_schema_history` 与自身）；
重复执行 → `secondMigrationRunIsANoOp` 要求第二次 `migrationsExecuted == 0`；
脏数据/唯一键 → `ledgerRejectsDuplicateBusinessEvent` 要求同事件同方向第二条抛
`SQLIntegrityConstraintViolationException` 且**指名 `uk_ledger_business_event`**，
同时断言"同一事件的另一条腿必须仍可插入"——否则等于没测到过度约束那一侧。

期望值取自迁移目录本身（`classpath*:db/migration/V*__*.sql` 的资源数），
所以新增一支迁移不会把这条证据降级成假失败 —— 这一点在 `V2SchemaInstallIT` 的注释里有先例记录（V8 踩过）。

邻居回归：同目录 `MoneyLedgerVerticalSliceIT` 真容器 **4/4 绿**（`neighbor-moneyledger.txt`）。

## 三 一条环境事实，影响后续每一轮

`m2-cross-contamination.txt` 记录了一次**与代码无关的失败**：同一棵隔离树、同一条命令，
前一次绿、几秒后的下一次编译不过 ——
`EventConsumerTestSupport.InMemoryInbox` 未实现 `InboxRepository.resetForReplay(String,String)`，
而本树的 `InboxRepository.java` 里根本没有这个方法。

根因：`~/.m2` 是 8 个会话共用的，`com/feige/v2/feige-platform/2.0.0/feige-platform-2.0.0.jar`
的落地时间戳就卡在 run1 与 run2 之间。`mvn -pl <单模块>`（不带 `-am`）的兄弟模块来自这个
**会被别人推进的移动缓存**，不是本树源码。

⇒ 本轮之后，本仓所有模块级复跑一律带 `-am`（本卡全部数字都是 `-am` 下重跑的，即本目录的
`install-r*.txt` / `baseline-r*.txt` / `neighbor-moneyledger.txt`；未带 `-am` 的那次失败留在
`m2-cross-contamination.txt` 作证据）。
这也解释了台账 §1 第 1 行"被并行实现中的 feige-identity 编译错误阻断"那一类现象的机制。

## 七 兼容矩阵

| 面 | 结论 |
|---|---|
| canonical 迁移链（V1~V23） | 空库可安装、重复执行零变更 —— **已实证** |
| 回滚脚本 U1~U23 | 与迁移一一对应且逐表 DROP —— 由 `FlywayBaselineTest#rollbackFilesCoverEveryMigration` 静态实证；**未做过真实回滚演练**（Task 15 待环境） |
| legacy 链 | 本卡不涉及。两条链的形状分叉是 L3 的 NEW-43/46 口径问题，不在 L8 号段 |

## 八 回滚

本卡**不改生产代码**（只新增本目录证据文件 + 台账一行）。
若未来把 `-Pintegration` 改成"同时跑未打标签的用例"，会让 `mvn -Pintegration` 的
测试计数与历史台账（63/63 等）不可比 —— 那属于门禁判据变更，须由 L1 统一改口径，
L8 只是把现状登记清楚。

## 九 怎么复跑

```bash
export PATH="/c/Users/Admin/node22/node-v22.18.0-win-x64:$PATH"
cd /c/Users/Admin/AppData/Local/Temp/fg-L8/server-v2
# 两条命令，不是一条：
mvn -B -ntp test -Pintegration -pl feige-bootstrap -am -Dtest='V2SchemaInstallIT'   -Dsurefire.failIfNoSpecifiedTests=false
mvn -B -ntp test               -pl feige-bootstrap -am -Dtest='FlywayBaselineTest'   -Dsurefire.failIfNoSpecifiedTests=false
```

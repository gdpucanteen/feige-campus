# PMX-P0-01 真库一翼：`ContentScheduledPublishIT`（2026-11-04）

- 卡：`#48`（定时发布帖编辑后绕过重审）。领域级守卫的变异读数见 §108.1 与
  `server-v2/feige-content/src/test/java/com/feige/v2/content/ContentScheduledEditReviewTest.java`；
  本目录只记**真库那一半**：三列在 InnoDB 物理行上是否真的被清成 NULL。
- 结论：2/2 绿；四条生产变异各自红，且第一红因都能点名到被变异那一列。

## 环境

- MySQL 8.4（Testcontainers，`V2TestSchemas.mysql()`），Flyway 真跑（`migrate(...)` 返回值 > 0 由测试自己断言）。
- 一次性整树快照副本 `%TEMP%/feige-it58`（主树只读，未落任何变异），命令口径：

```bash
mvn -o -B -ntp -Pintegration -pl feige-bootstrap -am \
  -Dtest=ContentScheduledPublishIT -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true test
```

只认 bootstrap 那一行 `Running P0-01 定时帖编辑重审（真库）` 后面的 `Tests run`，不认聚合的 BUILD SUCCESS
（`-Dsurefire.failIfNoSpecifiedTests=false` 会让"空选中"也报绿，见台账 §105.3 第 1 条）。

## 读数（`readings.txt` 是原始摘录，`*.txt` 是**变异全部还原后**复跑那一轮的 surefire 报告）

| 探针 | 变异（只打在副本里） | 读数 | 第一红因 |
|---|---|---|---|
| 基线 | 无 | `Tests run: 2, Failures: 0, Errors: 0` | — |
| 还原复跑 | 无（四刀都退回后） | `Tests run: 2, Failures: 0, Errors: 0`，`Time elapsed: 30.63 s` | — |
| M1 | `JooqContentRepository.update` 整列不写 `publish_at` | 1 红 | `:169 [重审通过仍按原定时时刻持有] expected 2026-10-01T12:00:00Z but was null` |
| M2 | `update` 整列不写 `review_outcome` | 2 红 | `:133 [没有审核结论不得保留发布时刻] expected null but was 2026-10-01T11:00`；另 `:172` 到期扫描捞不到该帖（`[]` 不含其 id） |
| M3 | `update` 把 `publish_at` 写成 `scheduled_at`（领域清了、库里没清） | 1 红 | `:133` 同上，`but was 2026-10-01T11:00` |
| M4 | `update` 整列不写 `machine_decision` | 2 红 | `:124/:150 -> approvedScheduledHold:96 [机审结论必须先真的写进行里] expected "PASS" but was null` |

红不串门：M1/M3 各只红一条，M2/M4 红的那两条都能由被变异列直接解释。

## 两条必须一起读的自己的账

1. **M1 抓不到 case 1**：`publish_at` 的库内前态本来就是 NULL（插入时尚未过审），所以"整列不写"
   在"编辑后应为 NULL"这条断言上是空判——它由 case 2 的"重审通过应重新持有原时刻"抓到。
   要把"清空"这一面钉死，得靠 M3（把旧值原样写回去）那种变异，M3 确实红了 `:133`。
2. **M4 一开始是绿的**：原版 IT 里 `machine_decision` 只有"编辑后应为 NULL"这一条断言，
   而该列在任何 UPDATE 都不写它时同样恒为 NULL，于是变异探针 m4 整轮通过（`exit=0`）。
   现在补了夹具前置 `approvedScheduledHold:96`——机审结论必须先真的落到行上，
   随后的 NULL 断言才是"清空"而不是"从来没写过"。这条改动是 M4 读数从"绿"变"红"的唯一原因。

## 还原对账

副本 `JooqContentRepository.java` 每轮变异前都从 `%TEMP%/feige-it58-JCR.orig` 整只覆盖回去，
最后一轮结束后与主树同名文件、与 pristine 三者 sha256 逐字相同（`d9f95d6ad2e619b7`）；
主树 `Content.java` 仍为 `bd1a2f289118d619`（与 §108.1 记录的同一枚 sha）——本轮没有任何一字节变异落在主树。

## 未验证

- 真机/真实调度器到点发布（本 IT 直接调 `dueScheduledPublish` + `publishIfDue`，不经过 `MoneyDurableJobWorker` 那类调度外壳）。
- staging 库上的历史数据回填（编辑过的存量定时帖在上线前是否已带脏 `publish_at`）。

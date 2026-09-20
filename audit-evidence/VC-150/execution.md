# VC-150 execution —— errand_order.rider_income_minor 与聚合"NULL=未固化"契约冲突

负责人：L6/zcode（八人并行，approval 执行文档 2026-09-20 §5 L6 表 P0 第一行）
状态：**材料包 + 先红实证交付，修复待 §7 拍板**（本卡面不关）

## 一 缺陷实况（含"为什么一直没被抓住"）

见 `decision-brief.md` §一（机制三方引证表 + 影响面"整条生命周期写死"定性 + 三个"没被抓住"的原因）。
卡面原话："`errand_order.rider_income_minor BIGINT NOT NULL DEFAULT 0`（V1:430）与聚合'NULL=未固化'
契约冲突 ⇒ 非完成态跑腿单读写同死"——本轮逐行核为准确，且实际影响比卡面更重：
非完成态覆盖**所有**新建跑腿单，v2 上目前无法产生任何一行真库跑腿数据。

## 二 先红与判定力

- 先红：`red-before-fix.txt`——真 MySQL（Testcontainers mysql:8.4，Flyway V1..V23）上
  `ErrandRiderIncomeNullContractIT` 读/写各一条红（`Tests run: 3, Errors: 2`），
  完成态对照绿证明台架有效。
- 判定力：`mutate-check.txt`——候选迁移（列改 NULLable）临时入链后同一 IT 全绿
  （`Tests run: 3, Failures: 0`）。一红一绿证明用例真判得动，且候选 DDL 真修得好。
- 判定用例已随本卡提交：`server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/commerce/ErrandRiderIncomeNullContractIT.java`
  （两条挂起 = 修复验收标准；对照用例常绿 = 该列契约金丝雀）。

## 三 实现

本卡**无 schema/生产代码改动**——修复是"一条 ALTER + 一次拍板"，属执行文档 §7 第 14 项
（schema 语义变更，拍板前禁止顺手修）。交付物：
1. 判定用例（新文件，见上）；
2. `decision-brief.md`（方案 A/B/C 对比、回填 B1/B2/B3 对比、影响面盘点、拍板后执行清单、例外清单）；
3. 两份 transcript。

## 四 真实依赖复验

真 MySQL 8.4 容器（非 H2、非 mock），Flyway 真迁移后判定；复跑入口见两份 transcript 头部命令行。
变异对照跑（含临时 V24）与先红跑各一次，全部在同一容器生命周期内完成 SQL 传播验证。
注：`.mjs` 直发 SQL 的可执行性探针对本卡无增益——缺陷不在连接/SQL 层，在"列约束 × 聚合不变量"语义层，
jOOQ 判定用例即最贴近真实调用点的探针（`findById`/`insert` 全走生产 COLUMNS 投影）。

## 五 门禁

- 判定用例随 `-Pintegration` 套件运行（两条挂起不计数、对照常绿）；
- 本卡不改迁移链/契约/表分类 ⇒ `check-schema-catalog`（23/110/0）、`check-contract-sync`（棘轮 110/3）、
  `assert-v2-only`（hits=0）、migration-consistency 读数全部与本轮开工基线一致（见 EXECUTION-STATUS §1 重写）；
- 全量单测/IT/spotbugs 复跑见本轮收口提交说明（运行时与树身份随附）。

## 六 同族清扫

对"NOT NULL DEFAULT 0 金额列 × 聚合可空金额语义"同形状做了点名扫描：
- `platform_fee_minor`（V1:431）：同表同形状，但聚合不投影、无读方，当前无害——已在 decision-brief §五存档；
- `errand_order` 其余金额列（fee/paid/refunded）：聚合 Funds 前三参非空 Money，与 NOT NULL 契约一致，无冲突；
- `secondhand_order` 同名金额列：聚合侧无"可空金额"语义（二手下单即固化），无冲突；
- `rider_debit_minor`：V14 起即 NULLable + "NULL=未声明"，是本卡方案 A 的在库先例。
更广的全仓"可空金额列"枚举留给后续清扫轮（本卡结论只打在真实调用点上，未外推到无读方的列）。

## 七 兼容矩阵

- v1（legacy server/）不受影响：本卡不改任何 v1 链文件；`check-migration-consistency` 扫 v1 链，读数不变。
- v2 内部：聚合/仓储/事件负载三处对"未固化"的表达已经统一为 null，本卡修复只把 schema 拉齐到代码现状，
  不存在"两边都对、互相打架"的第三形状；ETL（Task 14）的映射规则已写进 decision-brief §四作前置约束。
- 契约/前端：openapi.yaml 无 riderIncome 字段，B 侧零影响（本轮 grep 实测）。

## 八 回滚

- 本卡提交物只有测试与文档，回滚 = revert 对应提交，无数据、无 schema 后果。
- 修复（候选 V24）的回滚写在 decision-brief §五末行：U24 仅当表内无 NULL 行可执行，
  且回滚即恢复 P0 缺陷态（跑腿单读写全死），必须随跑腿下单入口下线——回滚不是回到正常态。

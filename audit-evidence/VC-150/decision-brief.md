# VC-150 拍板材料包：`errand_order.rider_income_minor` 列语义（八人执行文档 §7 第 14 项）

> 状态：**待 PM 拍板，未修**。拍板前本卡只交材料与先红实证，不改迁移链（§7 纪律：拍板前允许做的只有出材料包）。
> 拍板通过后由 L6（或接任者）以"候选 DDL"原样提迁移 V24（或当时顺延的版本号）+ U24 回滚，并解除两条挂起用例。
> 实测环境：Maven 3.9.16 / Java 21.0.11 (Temurin) / Docker 29.8.0 / Testcontainers mysql:8.4；
> 树 `fg-L6-campus`（qoder/L6-0921，基 HEAD=234e3f5b）。先红与变异对照 transcript 同目录
> `red-before-fix.txt`、`mutate-check.txt`（各含运行时、树身份、完整命令与 mvn 原始输出）。

## 一、缺陷实况（一句话版）

`errand_order.rider_income_minor BIGINT NOT NULL DEFAULT 0`（`V1__v2_baseline.sql:430`）与聚合的
**"NULL=未固化"** 契约互斥：非完成态跑腿单**写不进**（insert 显式写 NULL 被 1048 拒绝）、
**读不出**（任何落了默认 0 的非完成态行在聚合重构时被不变量拒绝）——且因为**所有**跑腿单都从
非完成态起步，这不是"部分行受影响"，而是 **v2 上跑腿单整条生命周期当前无法产生一行真库数据**。

### 机制三方引证

| 侧 | 位置 | 内容 |
|---|---|---|
| schema | `V1__v2_baseline.sql:430` | `rider_income_minor BIGINT NOT NULL DEFAULT 0` |
| 聚合契约 | `feige-commerce/.../errand/ErrandOrder.java:625` | 完成态必须"已固化**正的**骑手收益"（`isPositive`） |
| 聚合契约 | `ErrandOrder.java:634` | `riderEarning != null && orderState != COMPLETED` → 抛"只有完成订单可以固化骑手收益" ⇒ 非完成态必须为 null |
| 聚合工厂 | `ErrandOrder.java:171`（`open`） | 新单 Funds 第 4 参 = `null`（收益未固化） |
| 写路径 | `feige-infrastructure/.../JooqErrandOrderRepository.java:164,199` | `insert`/`compareAndSet`：`riderEarning()==null` 时显式写 NULL ⇒ 被 NOT NULL 拒（先红 `:105`） |
| 读路径 | `JooqErrandOrderRepository.java:368`（`minor`，javadoc："NULL 是'未固化'……不得折算成 0 元事实"） | 非 NULL（含默认 0）一律折成 Money 事实 ⇒ 聚合不变量当场抛（先红 `:85`） |

### 为什么一直没被抓住

- 跑腿聚合的单元测试全走 fakes（不经 jOOQ、不经真库），列形状缺陷在单测层不可见；
- 真库 IT 此前只盖二手侧与读网关，跑腿单真库读写零覆盖；
- 第一条真库用例 `CommercePartyPagingCursorIT.errandPartyPagingWalksCursorWithoutDupOrLoss`
  真跑时先撞上 paid_at 缺列（1054，已由 V21 修复），推进到聚合重构段才暴露本列（随即按纪律挂起）；
  挂起注解里的诊断与本材料包机制一致，已由本轮先红+变异对照定量坐实。

## 二、先红实证与判定力（判据①②）

| 步骤 | 结果 | 文件 |
|---|---|---|
| 先红（V1..V23，无候选迁移） | `Tests run: 3, Failures: 0, Errors: 2`：读死 `:85`（V2Exception）、写死 `:105`（1048）；对照用例（完成态正收益往返）绿 ⇒ 台架有效、死因特定 | `red-before-fix.txt` |
| 变异对照（临时放入候选 V24：列改 NULLable） | `Tests run: 3, Failures: 0, Errors: 0`，BUILD SUCCESS ⇒ 判定用例真能检出缺陷（一红一绿），且候选 DDL 真的修复它 | `mutate-check.txt` |

判定用例：`server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/commerce/ErrandRiderIncomeNullContractIT.java`
（两条随卡挂起 `@Disabled`，即日后修复的验收标准；对照用例常绿，作为该列契约的活体金丝雀。）

## 三、拍板项 1：列怎么改

### 方案 A（推荐）：列改 NULLable，默认值清空

```sql
ALTER TABLE errand_order
    MODIFY COLUMN rider_income_minor BIGINT NULL DEFAULT NULL
    COMMENT '骑手实收；NULL=未固化（仅完成态可携带正收益事实）';
```

理由（全部是本仓既有事实，不是偏好）：

1. **聚合契约已经这样设计了**：两条不变量 + `open()` 工厂 + 事件负载 `SettlementDuePayload`
   只在完成态携带收益——代码层没有任何一处需要"0=未固化"这个表达。
2. **同表兄弟列已经立了同样的规矩**：V14 给 `rider_debit_minor` 的定义就是
   `BIGINT NULL COMMENT '骑手违约扣回金额；NULL 表示未声明违约'`（`V14:46`）——
   同一对金额语义（收益/扣回、固化/未声明），V1 时代只有本列用了 NOT NULL DEFAULT 0，
   属基线期的形状遗留而非设计选择。
3. **V21 已确立"事实列 NULLable、不编造回填值"的先例**（`V21__errand_order_paid_at.sql`
   注释引 V15 教训："新列一律 NULLable 使历史行保持可读，不设非空约束"）。
4. **仓储层零改动**：写侧已按 null 写、读侧已按 null 折算（`minor()` javadoc 就是本方案）。
5. 资金真值另有 **append-only 的 `errand_settlement_fact`**（`V1:462`，`(order_id, settlement_type)`
   唯一键防重复入账）——订单表上的收益列是展示/重构用的反规范化镜像，让它表达"尚未发生"
   比编造 0 更符合资金语义。

### 方案 B（否决展示）：聚合契约改"0=未固化"

要改 `ErrandOrder` 两条不变量 + `complete()` 语义，且"已固化 0 元"与"未固化"从此同形：
逐单对账、`SETTLEMENT_NOT_ELIGIBLE` 判定、漏结算检测全部失去区分度；完成态收益恒为正
（`isPositive` 已拍）意味着 0 在完成态同样是非法值，B 方案救不了任何一行。
改动面比 A 大、语义比 A 差，**不建议**。

### 方案 C（否决展示）：哨兵默认值（-1 之类）

金额列进哨兵值会污染一切 `SUM`/对账 SQL，必须处处 COALESCE 或排除，且违反
`check:mojibake` 之外本仓另一条不成文纪律——"列里只放真值"。**不建议**。

## 四、拍板项 2：既有 0 值是否回填

事实前提：**当前 v2 真库不可能存在经聚合写路径产生的跑腿单行**（写路径全死，见 §一）。
因此"既有 0 值"只可能来自：① 手工 SQL / 测试夹具；② 未来 Task 14 ETL 从 V1 导入的历史数据（尚未发生）。

| 选项 | 内容 | 评价 |
|---|---|---|
| **B1（推荐）** | 候选迁移内同步清洗：`UPDATE errand_order SET rider_income_minor = NULL WHERE rider_income_minor = 0 AND order_state <> 'COMPLETED';` | 把历史 0 恢复为"未固化"真值，行恢复可重构；完成态行**不**批量改——完成态 0 收益违反 `isPositive` 不变量，属需逐行核对的资金脏数据，一条 UPDATE 掩盖不住也不该掩盖（改判口径与 approval 仓 E-4 双表清扫同理由） |
| B2 | 不回填，历史 0 值行保持原样 | 这批行**永远读不出来**（聚合重构即抛），等于留一批"库里躺着但系统里不存在"的订单；列出仅为完整 |
| B3 | 全量回填 NULL（含完成态） | 会把完成态行可能存在的真实收益一并抹掉（虽然按不变量完成态不可能有合法 0，但"完成态 + 0"本身是需要人看的异常，不该静默消失） |

**Task 14 ETL 配套要求**（拍板后写入导入器与逐表校验器的验收标准）：
未完成单映射为 NULL；校验器加一条断言——`order_state <> 'COMPLETED' ⇔ rider_income_minor IS NULL`
（完成态 ⇔ IS NOT NULL 且 > 0）。该校验器可在无源库时用夹具先行驱动，但不得声称已做过 ETL（L8 Task 14 红线口径）。

## 五、影响面盘点（全部现查，非记忆）

| 触点 | 结论 | 依据 |
|---|---|---|
| `JooqErrandOrderRepository.insert/compareAndSet` | 零改动（已按 null 写） | `:164,:199` |
| `JooqErrandOrderRepository.minor` 读折算 | 零改动（已按 null 折算） | `:368` |
| `ErrandOrder` 聚合与不变量 | 零改动 | `:625,:634,:271` |
| `errand_settlement_fact` | 不触碰（独立事实表，append-only） | `V1:462` |
| `feige-money` 模块 | 全模块 grep `rider_income/RIDER_INCOME` = 0 命中，对账 job 不读本列 | 本轮实测 |
| `packages/api-contract/openapi.yaml` | 无 `riderIncome` 契约字段（grep 0 命中）⇒ B 侧/前端零影响 | 本轮实测 |
| `check-schema-catalog` | 无新表/无登记变更 ⇒ problems=0 不变（列级不在其判据内） | 22 迁移/110 表/0 实测 |
| `check-migration-consistency` | 扫的是 V1 链（`server/feige-web/.../db/migration`），与 v2 链无关 ⇒ 不受影响 | 脚本 `:5-31` 本轮复核 |
| `platform_fee_minor BIGINT NOT NULL DEFAULT 0`（`V1:431`） | 同表同形状相邻列，但聚合 COLUMNS 不投影它、无读方 ⇒ 当前无害；**点名存档**，若未来接契约/读模型须一并按本卡口径处理 | 本轮 grep |
| 回滚 U24 | `MODIFY COLUMN ... NOT NULL DEFAULT 0` 仅当表内无 NULL 行才可执行；且回滚 = 恢复"跑腿单读写全死"P0 缺陷态，须同时下线跑腿下单入口——**回滚不是回到正常态**，这条要写进迁移头注释 | 本段 |

## 六、拍板通过后的执行清单（一次说完，避免二次跑偏）

1. 以 §三方案 A 的 DDL 提 `V24__errand_rider_income_nullable.sql`（头注释含本卡号与本文件路径）+
   `rollback/U24__errand_rider_income_nullable.sql`（含 §五回滚前提）；若选 B1，UPDATE 一并进 V24。
2. 解除 `ErrandRiderIncomeNullContractIT` 两条 `@Disabled`，复跑 `-Pintegration` 全绿；
   同步解除 `CommercePartyPagingCursorIT.errandPartyPagingWalksCursorWithoutDupOrLoss`（Task 8 收口），
   若夹具 `rider_income_minor=1000` 与聚合"非完成态必须 null"冲突，夹具改 NULL（行语义对齐，不是断言放宽）。
3. `check-schema-catalog` 复跑 problems=0；契约棘轮 3 不得涨（本变更不触契约）。
4. 台账回写：EXECUTION-STATUS §1 Task 8 行、HANDOFF 新增一节（带本文件路径）。

## 七、例外清单（§9 口径）

- 缺什么：PM 对 §三（列改 NULLable）与 §四（回填选 B1）的签字。
- 谁能给：PM（执行文档 §7 第 14 项登记人）。
- 不给的后果：v2 跑腿单功能在真库上持续不可用（下单/接单/完成/结算全链），
  `CommercePartyPagingCursorIT` 跑腿半区与 `ErrandRiderIncomeNullContractIT` 两条用例维持挂起，
  Task 8 出口判据（真库游标分页 IT）无法闭环；Task 14 ETL 导入器缺"NULL 映射"验收标准。

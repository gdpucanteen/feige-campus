# VC-172 · Task 14 预备 —— 逐表导入校验器（夹具驱动，未做 ETL）

- 运行时与树身份：`Node v22.18.0`；隔离工作树 `C:/Users/Admin/AppData/Local/Temp/fg-L8`，
  分支 `qoder/L8-0921`，基线 `234e3f5b` + 本会话改动。
- 交付物：`scripts/v2/verify-import-parity.mjs` + 两份夹具
  （`scripts/v2/fixtures/import-parity-sample.json` / `import-parity-bad-sample.json`）。

## 一 边界（先说清，别让下一人误读）

**本卡不含导入器，也不声称做过 ETL。** 执行文档 §5 对这张卡的口径是：
"历史数据导入器 + 逐表校验器 …… 校验器本身可在无源库时用夹具驱动，**但不得声称已做过 ETL**"。
本机没有 V1 生产/演练源库（`EXECUTION-STATUS.md` §0、§3 第 2 条），
所以这里交付的是**判据**，不是**对账结果**。导入器本体要等源库形状实测后由 Task 14 落地。

这个顺序是刻意的：判据先于数据定下来，才不会退化成"先看数据长什么样、再倒推什么算对"。

## 二 七类判定与可执行样例

`ROW_COUNT / PK_MAP / AMOUNT_SUM / LEDGER_BALANCE / STATUS_DIST(+STATUS_MAP) / PII_LEAK / ORPHAN_FK`

```
$ node scripts/v2/verify-import-parity.mjs scripts/v2/fixtures/import-parity-sample.json   → 退出码 0
$ node scripts/v2/verify-import-parity.mjs scripts/v2/fixtures/import-parity-bad-sample.json → 退出码 1
  ✗ ORPHAN_FK      [bbs_content -> content] authorId=ghost-author 在父表 account 中不存在
  ✗ LEDGER_BALANCE [money_ledger_entry] 借 1000 != 贷 1200（分）—— 复式记账不平
  ✗ LEDGER_BALANCE [money_ledger_entry] 账户 acct-1 第 1 条 balance_after 与上一条不连续（999，应为 200）
  ✗ PII_LEAK       [money_ledger_entry] 目标列 ownerPhone 含疑似明文手机号
```

金额全程 `BigInt`（分），不引入浮点：`amountMinor` 非整数直接抛，而不是悄悄四舍五入。

## 三 判定力（`--selftest`）

```
$ node scripts/v2/verify-import-parity.mjs --selftest
[verify-import-parity] --selftest 通过：16 条坏样本全部判红、2 条干净样本全绿（7 类判定各有可失败的用例）
```

坏样本按类：`ROW_COUNT` 2（缺行 / **声明的过滤行根本不存在**）、`PK_MAP` 4（无映射 / 一对多 /
指向不存在的目标 / 目标凭空多出）、`AMOUNT_SUM` 2（金额不等 / 币种只有一侧有）、
`LEDGER_BALANCE` 2（借贷不平 / 余额链断裂）、`STATUS_DIST` 1 + `STATUS_MAP` 1、`PII_LEAK` 2、
`ORPHAN_FK` 2（孤儿 / **父表没给行集**）。两条干净样本保证它不是"一律判红"的假严格。

三条设计选择，都是为了不把校验器写成橡皮图章：

1. **"没有表可校验"与"校验了 0 项差异"必须能区分** —— 清单缺 `tables` 数组或数组为空时直接抛错。
   写这条之前，`--selftest` 就因为漏包一层 `{tables:[...]}` 而拿到 0 张表，
   于是 16 条坏样本**全部"通过"** —— 一次教科书级的自检假绿，靠"干净样本必须全绿 vs 坏样本必须判红"
   对撞才暴露。见 `verify()` 开头那段注释。
2. **父表未提供行集 ⇒ 判红而不是跳过**：静默跳过会让"忘了配父表"看起来像"没有孤儿"。
3. **`skippedSourceIds` 是唯一的过滤口径**，行数差由它解释、且每个被声明的源行必须真实存在，
   同时它从金额/状态/借贷的**源侧投影里一并剔除**。
   前一条防"把丢行藏进过滤声明"，后一条防"每声明一条软删就凭空多出一笔差异"——
   后者真实存在过：坏夹具里的 `c3`(DELETED) 一度同时触发 `STATUS_MAP` 与 `STATUS_DIST`，
   这就是对账被推着走向"差不多就行"的机制。

## 六 同族与范围证据

逐表校验的**范围**不是估的：`V1_TABLE_NOT_IN_V2 = 127/127`（VC-174 实测，
`grep -ic "bbs_" server-v2/**/db/migration/*.sql` 单独核实为 0 命中）。
⇒ 127 张表每张都要一份 `name + idMap + 校验断言` 的清单条目，零张可以整体跳过。
`--selftest` 用的是形状夹具，不冒充这 127 张表的真实字段。

## 七 兼容矩阵

| 面 | V1 (MySQL, `bbs_*`) | V2 (`feige_campus_v2`, 语义名) | 本校验器怎么对待差异 |
|---|---|---|---|
| 主键 | 自增 BIGINT | `BINARY(16)` UUIDv7 | 只经 `idMap` 比对，**绝不按值相等直比** |
| 金额 | 混用 DECIMAL/分 | `*_minor` 整数分 | 要求输入已是整数分；非整数抛错 |
| 状态 | 字符串/数字混用 | 收敛枚举 | 必须显式 `statusMap`，缺项单判 `STATUS_MAP` |
| 软删 | `deleted_at` | 部分表无该列 | 由 `skippedSourceIds` 声明，并要求逐项真实存在 |

## 八 回滚

新增 1 个脚本 + 2 个 JSON 夹具，不改任何生产码与既有门禁，回滚 = 删三个文件。
若连同 `EXECUTION-STATUS.md` 一起回滚，要记得一并撤掉对它的引用行。

## 九 下一人怎么接手（可执行清单）

1. 拿到源库后，按 `import-parity-sample.json` 的形状导出每张表的行集（`idMap` 来自
   `historical_id_map` 表，Task 14 的迁移里已有该表）；
2. 逐表把 `verify-import-parity.mjs` 接进导入作业尾部，**任一判定红就不许翻批次状态**；
3. 缺的两件必须由 Task 14 补：导入器本体、以及"索引/外键"这一类 DDL 级校验
   （本卡刻意没做 —— 它已经在 `check-schema-catalog.mjs` 的登记面里，重复实现会分叉出两套判据）。

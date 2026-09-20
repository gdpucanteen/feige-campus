# VC-174 · Task 17 预演 —— V1 兼容面命中计数（只读，不删 V1）

- 运行时与树身份：`Node v22.18.0`；隔离工作树 `C:/Users/Admin/AppData/Local/Temp/fg-L8`，
  分支 `qoder/L8-0921`，基线 `234e3f5b`（`codex/v2-foundation`）+ 本会话改动。
- 交付物：`scripts/v2/v1-blast-radius.mjs`（含 `--selftest` / `--json` / `--gate`）。

## 一 这条卡要解决的到底是什么

Task 17 的正身是"把 `server/` 从默认分支删掉、`server-v2` 目录收敛为 `server`"。
执行文档 §5 对 L8 的要求写得很死：**不得删除 V1 代码**（前置 Task 14~16 未满足时删 V1 =
不可逆摧毁在用系统的唯一来源），本轮只做静态门禁。

所以本卡的产出不是"能不能删"的结论，而是**把"删下去会连带什么"变成有分母的数字**。
没有分母的删除计划，评审时只能靠"差不多了"的感觉 —— 那正是本仓历史上 P0 的常见前戏。

## 二 实测数字（2026-09-21，本轮）

```
V1_CODE            998 / 998     server/ 下 Java 文件（删除体量）
V1_ROUTE           118 / 998     server/ 里出现的 /v1 业务路由（去重）
V1_CLIENT_CALL     109 / 1100    V1/V2 交付面之外含 /v1 字面量的文件
V1_BUILD_REF         7 / 1100    仍指向 server/ 的构建描述符
V1_TABLE_NOT_IN_V2 127 / 127     V1 清点表在 V2 schema 中无同名表
```

逐条读法与已核实的部分：

* `V1_BUILD_REF` 的 7 条命中清单：`.github/workflows/ci.yml`、
  `apps/mini-program/src/services/api/payment.ts`、`scripts/check-api-route-sync.mjs`、
  `scripts/check-env-consistency.sh`、`scripts/check-pii-masking.mjs`、
  `scripts/perf/lib/helpers.js`、`scripts/regression-guard.mjs`。
  **删 `server/` 会先把 5 个公共质量门禁和 CI 打断** —— 这一格是 Task 17 真正的连带面，
  不是"删完再修"级别的小事。
* `V1_TABLE_NOT_IN_V2 = 127/127`：不是解析器没数到 V2 表名（同一次扫描从 23 支迁移里认出了
  `content / account / money_ledger_entry / ...` 等表）。真实原因是 **V1 全线 `bbs_*` 前缀、
  V2 用语义名**，已用 `grep -ic "bbs_" server-v2/**/db/migration/*.sql → 0 命中` 单独核实。
  ⇒ 对 Task 14 的直接含义：**没有一张表能靠改名糊过去**，每张都要显式字段映射 + 校验断言。
  这个数就是 VC-172 逐表校验器存在的理由。
* `V1_CLIENT_CALL` 刻意**不做文件名豁免**：`scripts/v2/assert-v2-only.mjs` 这类门禁脚本以 `/v1`
  为搜索词，会被算进来。豁免表本身会成为下一个"看起来干净"的假绿，所以保留命中、交人工分诊，
  并在脚本头写明。这条选择比"数字小一点"重要。

## 三 判定力（`--selftest` 必须能失败）

```
$ node scripts/v2/v1-blast-radius.mjs --selftest
  V1_CODE              命中 2 / 分母 2
  V1_ROUTE             命中 3 / 分母 2
  V1_CLIENT_CALL       命中 2 / 分母 4
  V1_BUILD_REF         命中 2 / 分母 4
  V1_TABLE_NOT_IN_V2   命中 0 / 分母 2
[v1-blast-radius] --selftest 通过：5 类计数与分母均可失败，2 条反向用例已验扫描面绑定
```

夹具是一份已知答案的最小树，五类计数**各自断言命中数与分母**。断分母不是洁癖：
只断言命中的话，"命中 0 / 分母 0"也算通过，而那是扫描面整个失效的样子。

两条反向用例：删掉夹具的 `server/` 后 `V1_ROUTE` 必须归零；删掉 `inventory/` 后
`V1_TABLE_NOT_IN_V2` 分母必须归零。它们保证命中数是**从该数的地方数出来的**。

**这条自检已经抓到一次真 bug**：第一版 `BUILD_REF` 的前置字符类漏了 `/`，
于是 compose 里最常见的 `build: ../server/feige-web` 整个不被计数 ——
修好前真仓跑出来的是 `V1_BUILD_REF 6 / 1100`（少一条），是 `--selftest` 报"期望 2 实得 1"
才把它逼出来的。那个 6 没有进过任何结论或台账，发现即作废。

## 四 与既有门禁的关系

`assert-v2-only.mjs` 回答的是"**V2 侧**有没有混进 V1 形状"（要求 0 命中，今天成立）。
本卡回答的是反向问题："**从 V2 之外**还有多少东西压在 V1 上"。两者不重叠，
也没有把任何既有判据放宽 —— 没动棘轮、没加豁免、没改 `assert-v2-only`。

## 七 兼容矩阵

| 形态 | V1 是否仍在线 | 本脚本的作用 |
|---|---|---|
| 今天（approval/campus 双轨） | 是 | 只读清点，退出码 0，不阻塞任何人 |
| Task 16 完成后 | 否 | `--gate` 模式：`V1_CLIENT_CALL` 或 `V1_BUILD_REF` 未清零即退出码 1 |
| Task 17 目录合并 | 必须先满足 `--gate` | 把"感觉可以删了"换成一份可复核的 0 清单 |

## 八 回滚

新增单文件 + 一个空 `fixtures/` 用法，不改任何生产码、不改任何既有门禁。
回滚 = 删该文件；连带面为零。唯一要一起删的是本文与 `EXECUTION-STATUS.md` 里引用它的两行，
否则台账会指向一个不存在的脚本。

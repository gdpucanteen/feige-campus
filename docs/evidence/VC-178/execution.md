# VC-178 · X-11 收口 —— 门禁判据 C8：文档承诺的"关写入口"必须在 k8s 形态真的存在

- 卡号：VC-178（号段 VC-170~179，接续 VC-177）
- 泳道：L8，仓 `feige-campus`，分支 `qoder/L8-0921`，基线 `76231f27`（VC-177）
- 运行时：node v26.4.0（本卡**零 Java 改动**，故未跑 maven —— 见第五节"没跑什么"）

## 一 缺陷：文档说"承载=是的那批"，实测 7 条里只有 4 条在

`OBSERVABILITY.md` 第 4 节引言原话是 `service-monitor.yaml` 的 `PrometheusRule`
"目前只承载**切换门禁子集**（表中标注'是否关写入口=是'的项）"。逐行数：

| 第 4 节标"是"的行 | 点名告警 | k8s 侧 |
|---|---|---|
| V2LedgerImbalance | 1 | `V2GateLedgerImbalance` ✅ |
| V2OutboxOldestAgeExceedsRPO | 1 | `V2GateOutboxRpo` ✅ |
| V2PaymentCallbackSignatureFailure | 1 | `V2GateCallbackSignature` ✅ |
| V2TenantMismatchRate | 1 | `V2GateTenantMismatch` ✅ |
| V2DeadLetterOpen / V2DlqNotEmpty | **2** | ❌❌ |
| V2InboxPayloadConflict | 1 | ❌ |

⇒ **6 行 / 7 条告警，k8s 只有 4 条**。缺的三条里 `V2InboxPayloadConflict` 是
"同 eventId 不同 payload = 重放被篡改"的 critical 判据。切换时真正执行的是 k8s 那一份，
所以**在该形态下这三道闸根本不存在**，而文档说它们存在。

与 VC-171 的 B、VC-175 的 B-1、VC-176 的 B-2 同一形状，是这一族的第四个引用面。

**为什么一直没被抓住**：两边**刻意不同名**（`V2TenantMismatchRate` ↔ `V2GateTenantMismatch`），
所以任何按名字的核对都发现不了少一条；而且 `service-monitor.yaml` 里 grep
`inbox|dead_letter|dlq` **命中 0**，也没有报错。

## 二 交付：C8 按"判据身份"对齐，不按名字

`scripts/v2/check-metrics-contract.mjs` 新增：

- `parseAlertExprs()` 一次解析，C7/C8 共用（避免两处各写一套 YAML 读法而漂移），
  支持 `expr: |` 块与 `expr: 单行`。
- **判据身份 = 指标集合 + 比较符 + 阈值**，聚合包裹（`sum()` / `max()`）不算身份 ——
  这正是两边改名的情况下唯一还成立的对齐方式。
- 正向：第 4 节标"是"的每条告警，k8s 侧必须有同身份的判据，否则红。
- 反向：k8s 侧每条判据也要在 docker 规则里对得上，否则红（孤儿门禁）。
  **不按 `V2Gate` 前缀筛**——改个名就绕过去，而"改名只发生在一边"恰是本判据要防的。
- 缺口允许**点名豁免**：`K8S_GATE_EXEMPTIONS` 里逐条写告警名 + 理由（形状照
  `v2-spotbugs-excludes.xml`）。豁免本身受三条约束：指向的告警已不在"是"清单里 ⇒ 红；
  无理由/理由过短 ⇒ 红；其实已经被覆盖 ⇒ 红（"补了规则却留着豁免"也要被看见）。
- `REAL_TREE_MARKED_GATE_ALERTS = 7` + "对账条目数 ≥ 标'是'条数"两条非空转断言：
  那一列一改排版，C8 会报"读不出门禁告警"而不是静默读成 0 条。

真仓结果：**7 条对账，4 条 k8s 承载，3 条已声明豁免，PASS**。

## 三 本卡自己被抓到的三处（都是先红后绿的过程）

| | 经过 |
|---|---|
| `null` 当"不关心" | 夹具里给 `expectCovered` 传 `null`，helper 判的是"应等于 null"⇒ 自证当场红。**哨兵值用错**，改成 `undefined` |
| 裸 `includes` 把改名洗成"还是原来那条" | 夹具 `V2AlphaSeen` → `V2AlphaSeenTypo` 时 C8 **没报红**：`'V2AlphaSeenTypo'.includes('V2AlphaSeen')` 为真。⇒ 匹配改成**定界**（前后必须是非单词字符）。这条是本卡最有价值的一处：**判据以为自己会抓改名，实际它把改名吞了** |
| 豁免集读常量不读入参 | `exempted` 取的是模块常量而非注入的 `exemptions` ⇒ 夹具传什么豁免都不生效，"其实已覆盖却挂着豁免"那条**永不触发**。改完立刻红出来 |
| 一次 Edit 少写一行 | 把 `analyze()` 的整个 return 对象替换成了 `return {`（语法当场坏）。按记忆里那条"批量文本编辑要防自伤"回看才发现并补回 |

## 四 判定力

- 门禁自证 15 项 → **20 项**（C8 五条：删判据、改阈值、第 4 节单边改名、豁免指向不存在的、
  无理由豁免、已覆盖仍豁免 —— 后两条在一个用例里连测，另加"只改 k8s 名字必须仍绿"这一条**反向钉住设计**）。
- 变异 **G8**（把"是否关写入口"列读成恒不标是）、**G9**（豁免失效不报）均被门禁自身 `--selftest` 检出。
  两者都记 `检出`，探针失效/未还原 0；harness 回显的 gate sha256 与提交时一致。
- 新增一条**正向**夹具："只改 k8s 侧告警名不影响对齐"必须**保持绿** ——
  它不是在找红，是在钉住"身份不是名字"这个决定，防止后人顺手改成按名字匹配。

## 五 没跑什么（如实）

- **没跑 maven**：本卡零 Java 改动（`git status` 只有 `scripts/v2/`、`docs/`）。
  B 系列变异依赖的 Java 源文件与 VC-177 提交时逐字节相同，故未重跑 reactor。
- **没起进程 / 没抓 `/actuator/prometheus`**：B-3 仍开着。
- 跑了：`check-metrics-contract`（PASS）、其 `--selftest`（20 项）、`assert-v2-only`、
  `check-schema-catalog`、`check-citations`（50/50）、`verify-deploy.ps1 -Environment staging`
  （**60 PASS / 0 FAIL**，本卡没改清单，跑它是为了"提交时门禁全绿"这句话完整）。
  记录在 `pre-commit-gates.txt`。本树 `.husky/_` 不存在 ⇒ 钩子不执行，以上全部手工跑（X-10）。

## 六 越界与回滚

- 改的都在 L8 名下：`scripts/v2/check-metrics-contract.mjs`、`docs/architecture-v2/OBSERVABILITY.md`
  第 4 节引言、`docs/evidence/**`。**没有往 `service-monitor.yaml` 加任何规则** ——
  那等于给生产加一个会关写入口的自动动作，属对外语义变更，需 L6/告警 owner 拍板（X-11 已给三条的
  各自理由与"补/不补"的后果）。文档只把承诺改成与实际一致，不替谁决定该不该补。
- 回滚本卡 = 文档承诺退回那句假话 + C8 消失。⇒ 连 `check-metrics-contract.mjs` 的 C8 段一起回滚，
  否则第 4 节新写的 7 条对账文字没人核对，而 `REAL_TREE_MARKED_GATE_ALERTS` 会随文档形状漂移变成哑判据。

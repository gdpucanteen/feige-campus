# VC-177 · 比率类告警"缺哪一半"变成门禁判据（并更正 VC-176 我自己的一处过度声明）

- 卡号：VC-177（号段 VC-170~179，接续 VC-176）
- 泳道：L8（交付面 / 配置与发布 / 观测），仓 `feige-campus`，分支 `qoder/L8-0921`，基线 `1e795516`（VC-176）
- 运行时：Temurin OpenJDK 21.0.11+10-LTS / Maven 3.9.16（离线 `-o`）/ node v26.4.0
- 树上实测：reactor `verify -Pci` **1576 tests / 0 failures**、11 模块 `BugInstance size is 0`
  （`mvn-reactor.txt`，02:04 min；本卡未新增用例，Java 侧只改注释与断言文案，但仍旧全量复跑一次以证明没改坏）
- 未做的事：没有起进程，没有真抓取 `/actuator/prometheus`（B-3 仍开着）

## 一 这卡的起因是我自己上一卡写错了一句

`V2MetricsFilter` 的 javadoc 写着"它存在的理由……是那三条命中率类告警的分母：
`V2TenantMismatchRate`、`V2ContentVisibilityDeniedRate`、`V2PaymentCallbackSignatureFailure`
都是分子 ÷ 本指标"。**这句是照"命中率类告警"这个统称写的，没去 `v2-alerts.yml` 逐条读 expr**。实测：

| 告警 | 分子 | 分母 | 今天的状态 |
|---|---|---|---|
| `V2TenantMismatchRate` | `feige_v2_tenant_mismatch_total` | **`feige_v2_http_requests_total`** | 缺分子（分母 VC-176 已注册） |
| `V2PaymentCallbackSignatureFailure` | `feige_v2_payment_callback_signature_failure_total` | `feige_v2_payment_callback_received_total` | **两端都缺** |
| `V2ContentVisibilityDeniedRate` | `feige_v2_content_visibility_denied_total` | `feige_v2_content_reads_total` | **两端都缺** |

三条比率告警里只有**一条**除本指标。所以对告警面 VC-176 的净效果要说小一档：
它让 `V2TenantMismatchRate` 不再会在分母上被 `clamp_min(..., 1)` 钉成 1，
但那条 critical 告警今天**仍然恒不响**（分子没打点），另两条连分母都还没接。

第 7 节原先只写"某指标待补"，不写它是**哪条告警的哪一端**——这正是"接了分母就救了三条"这种误判能长出来的形状。
所以本卡的交付物不是把注释改对，而是**让这件事不能再靠散文记住**。

## 二 门禁新增判据 C7

`scripts/v2/check-metrics-contract.mjs`：

- `parseRatioAlerts()` 从 `expr: |` 块与 `expr: 单行` 两种写法里读比率式，只认
  "恰好一次除法 + 恰好两个 `feige_v2_*` 名字"。
- **掺进 1 个或 3 个以上本仓名字 ⇒ 记 `unparsed` ⇒ C7 报红**，而不是跳过。
  这一条是判据自己的分母：如果哪天有人把式子改成 `A / B / C`，C7 不能静默变成"本仓没有比率告警"。
- 一个本仓名字都没有的除法（`jvm_memory_used_bytes / jvm_memory_max_bytes`、
  `node_filesystem_avail_bytes / node_filesystem_size_bytes` 这两条实测存在）**不归本判据管** ——
  这是范围边界，不是漏检；写进代码注释里，避免下一个人以为解析坏了。
- C7 对比率两端各自要求：要么**已注册**，要么第 7 节那一行**点名消费它的告警**。
- `--selftest` 里加了非空转自证：好样本必须**确实解析出 1 条比率**且 `unparsed=0`，
  否则"0 失败"是空转出来的。真仓侧加 `REAL_TREE_RATIO_ALERTS = 3` 下限。

自证从 11 项 → **15 项**（新增 C7 三条坏样本 + 一条非空转断言）。

## 三 先红与判定力

| 证据 | 内容 |
|---|---|
| 本卡第一次跑 C7（真仓） | **FAIL 5 项**：5 个比率端已登记为缺口但第 7 节那行没点名消费它的告警。红的内容就是把第一节那张表逐行读出来 |
| 同一次跑出的两条"认不出" | `V2ProcessJvmHeapHigh`、`V2BackupVolumeAlmostFull` —— 我最初把"任何含 `/` 的式子"都当比率候选，这两条 exporter 自身口径的比率被误报。**范围判据打在真实样本上才发现的**，改成"本仓名字数为 0 才跳过" |
| `gate-c7-real-tree.txt` | 修完第 7 节 6 行 + 范围判据后 PASS，比率三条逐端状态打印 |
| `selftest-15.txt` | 15 项全过 |
| `mutation-c7.txt` | **G6**（把 `for (const ratio of ratios)` 改成 `of []`）、**G7**（把"形状认不出就报红"的门改成 `if (false)`）两条变异都被门禁自己的 `--selftest` 检出 |

## 四 同族清扫：顺手撞到两处更大的

1. **文档节号引用错**：我在 §3 那行新写的注解原本写"第 6 节三条比率告警"，实测告警表在**第 4 节**
   （`## 4. 告警阈值 ↔ RPO/RTO 对应关系`），第 6 节是"分层限流的可观测口径"。已改。
   （X-5 引 `{layer="edge"}` 那一行确实在第 6 节，是对的。）
2. **X-11（新发现，未在本卡擅自修）**：第 4 节引言承诺 `service-monitor.yaml` 的 `PrometheusRule`
   承载"表中标注'是否关写入口=是'的项"，实测表里标"是"的有 **6 条**，k8s 侧只有 **4 条** `V2Gate*`，
   缺的是 **`V2InboxPayloadConflict`**（同 eventId 不同 payload = 重放被篡改，critical）与
   **`V2DeadLetterOpen / V2DlqNotEmpty`**（资金类）——该文件里 grep `inbox|dead_letter|dlq` **命中 0**。
   两边还刻意改了名（`V2TenantMismatchRate` vs `V2GateTenantMismatch`），所以没有任何机器判据能发现少一条。
   **没顺手加规则**：往 k8s 加一条"会关写入口"的自动动作是对外语义变更，要拍板；
   登记见 `docs/evidence/L8-exceptions-2026-09-21.md` X-11，本卡按"下一张卡做 C8（按 expr 的指标集合对齐，
   缺则红；已声明豁免要带理由且失效时报红）"排。

## 五 又踩一次自己记过的坑

第一次复跑用了 `-Dtest=A+B+C`（`+` 分隔）——**surefire 一条都没选中，却 `BUILD SUCCESS`**。
这正是 VC-175 证据里记过的同一枚假绿，本轮我自己原地复现了一次。改用逗号后 `Tests run: 23`。
区别只在于：maven 那一步我这次是先看到"surefire 段落后面直接跟 Reactor Summary、中间没有 Tests run 行"
才回查的。⇒ 这条不该再靠"我记得"，任何单模块复跑都以 `Tests run:` 行为准。

## 六 兼容与回滚

- Java 侧只改注释与一处断言文案（`V2MetricExpositionTest` 的 `.as(...)`），无签名变更、无行为变更。
- 第 7 节 6 行加了"消费方 <alert>"字样；第 3 节 1 行加了分母/消费方说明。纯文档，回滚不影响实现。
- 门禁 C7 与 `--selftest` 同卡生效：**回滚本卡要连 `check-metrics-contract.mjs` 的 C7 段一起回**，
  否则第 7 节那 6 行的点名文字与门禁互相缺失（缺 C7 ⇒ 点名变成没人核对的散文）。
- 不动 V1：本卡全部落在 `server-v2/`、`scripts/v2/`、`docs/`。

## 七 待办（不在本卡）

- VC-178 = 门禁 C8（第 4 节"关写入口=是" ↔ `service-monitor.yaml` 的 `V2Gate*` 按指标集合对齐）+ X-11 拍板材料。
- B-2 剩下的 13 条注册仍按第 7 节"模块"列交 L1 分派；比率类那 5 端现在有了"缺哪一半"的机器读数。
- B-3 需真进程；需真环境的四条动作仍列在 `L8-exceptions-2026-09-21.md` 末节。

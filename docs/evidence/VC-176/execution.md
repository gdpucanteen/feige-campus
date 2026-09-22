# VC-176 · 台账 B-2 —— 指标从"0/14 且没人知道少的是哪几条"变成可判定

- 卡号：VC-176（号段 VC-170~179，接续 VC-175）
- 泳道：L8（交付面 / 配置与发布 / 观测），仓 `feige-campus`，分支 `qoder/L8-0921`，基线 `fb747933`（VC-175）
- 运行时：Temurin OpenJDK 21.0.11+10-LTS / Maven 3.9.16（离线 `-o`）/ Micrometer 1.15.12 / node v26.4.0
- 树上实测：reactor `verify -Pci` **1576 tests / 0 failures**（VC-175 的 1570 + 本卡 6），
  `BugInstance size is 0` × 11 模块；每条门禁的复跑结果见第五节
- 未做的事：没有起过进程，没有真抓取过一次 `/actuator/prometheus`。本卡的"暴露名对"是在
  真导出器上证的，不是在真进程上证的。

## 一 缺陷实况（含"为什么一直没被抓住"）

B-2 的原始形状是：`v2-alerts.yml` 引用 14 个 `feige_v2_*` 指标名，Java 侧注册数为 0。
这和 VC-171 的 B（`/api/v2/health/ready` 被三处产物引用却没人实现）、VC-175 的 B-1 是**同一个形状的第三个引用面**：
一个产物引用另一个产物的东西，没有人核对对方是否真的提供。

指标这一面比端点那一面多一层坑，而且更隐蔽：

| 失败方式 | 表现 | 现有工具能否看见 |
|---|---|---|
| 完全没注册 | 规则查询返回空；`absent()` 类告警会误报"链路停摆" | 只有人去 grep |
| 注册名与契约差一个后缀 | 指标**有数据**、规则**存在**，但 `increase(...)` 匹配不到 → critical 告警静默失效 | 看不见 |
| 类型标错（文档 Gauge / 代码 Counter） | 序列存在、查询成功，但 `rate()` 语义变了，阈值静默换含义 | 看不见 |
| 接线被拆（有人删了注册） | 回到上一行 | 看不见 |

所以这一卡的主交付物不是"多打几个点"，而是**让这四行都能变红**的门禁。

## 二 先红与判定力

| 证据 | 内容 |
|---|---|
| `gate-run1.txt` | 门禁第一次跑真仓：**FAIL 1 项（C6）**，并逐个点名 13 条"被告警引用未注册且没登记"。这一条红不是bug，是它要求我把缺口写成带归属的清单——写完才绿 |
| `ci-gates.txt` | **我自己上卡引入的 CI 红**：`assert-v2-only.mjs` 4 条 `V1_ROUTE` 命中，全部来自 VC-174 那个 `v1-blast-radius.mjs` 的 `--selftest` 夹具。也就是说 `ci-v2.yml` 的"V2-only 静态门禁"作业自 `db93eb45` 起就是红的，而上卡一次都没跑过那三条 node 门禁 |
| `mvn-metrics-run1.txt` | 第一次编译失败：跨包调用包私有 `@Bean`（本仓 @Bean 刻意包私有），改测试所在包而不是改可见性 |
| `selftest-run1.txt` | 夹具父目录不存在（`ENOENT`）—— 自建夹具也要按真仓形状建目录 |
| `selftest-run2.txt` | 11 项自证全过，其中**真仓规模断言**抓到一个真问题：注册命中契约的只有 2 条而不是 3 条 → 根因是第 6 节把指标写成 `` `name{label=...}` ``，反引号内不是纯名字，契约解析漏了它。修解析器 + 给夹具补一条同名形状的用例，让它从此有回归保护 |
| `mutation-run1.txt` → `mutation-run2-all-green.txt` → `mutation-run3-current-tree.txt` | 变异 **11/11 检出**：B1–B6 是注册的鉴别力（跑真用例），G1–G5 是**门禁自身的鉴别力**（变异门禁脚本再跑它的 `--selftest`）。run3 是在"改完过滤器次序"之后重跑的，脚本回显的四个 sha256 与本节末提交时的树一致；run2 的哈希属于改次序之前的文件 |
| `citations-run1.txt` | 第 7 节表里 50 条"文件:行号"引用全部自检命中（±4 行窗口） |

## 三 实现

注册了三条**归属明确在交付层**的指标：

| 契约名 | 注册处 | 为什么是这条形状 |
|---|---|---|
| `feige_v2_http_requests_total{route,method,status,errorCode}` | `web/observability/V2MetricsFilter`，`HIGHEST_PRECEDENCE + 1` | 比率类告警的分母之一（**VC-177 更正**：原先这里写"三条命中率类 critical 告警的分母"，按 `v2-alerts.yml` 实测只有 `V2TenantMismatchRate` 一条除本指标）。`route` 取 Spring 的路径模板，未映射记 `UNMAPPED`（404 恰恰是本轮两个缺陷的表现形式） |
| `feige_v2_write_frozen` | `V2WebConfiguration#writeFrozenGauge` | 切换窗口四块看板之一。绑 `WriteGate#frozen()` 而不是"变更时 set 一下"，避免第二个真相 |
| `feige_v2_rate_limit_rejected_total{scope}` | `V2RateLimitFilter#reject` | 契约要求按档位分；`scope` 用规则原文不归一化，写错的档位要能以"陌生的 scope"现身 |

`errorCode` 这个 label 需要一个真正的接缝：全仓错误信封有 **4 个产生点**（`RestErrorHandler#envelope` 与
三个安全过滤器各自 `respond/reject`），没有一处把结论留给外层。本卡加了一条请求属性
`V2MetricsFilter.recordErrorCode(...)`，4 个点各写一次 —— 这是让"分母与分子来自同一次计数"的最小改动。

门禁 `scripts/v2/check-metrics-contract.mjs` 的六条判据见脚本头注释；`--selftest` 是它的准入门槛（本仓纪律）。
下限 `REGISTERED_MINIMUM = 3` **只准上调**，脚本里写明了这一条。

## 四 真实依赖复验（以及它不能证明什么）

| 环节 | 是否真实 | 说明 |
|---|---|---|
| Prometheus 暴露名 | ✅ 真 `PrometheusMeterRegistry` + 真 `scrape()` | 关键：注册名 ≠ 契约名。测试钉的是"告警规则那一行能不能匹配上"，不是脚本自己猜的归一化规则 |
| route 模板 | ✅ 真 `MockMvc` + 真 `RequestMappingHandlerMapping` | 断言 `route="/api/v2/__probe/{id}"` 且暴露文本里**不含**真实路径参数 —— 基数失控这条有了负对照 |
| errorCode | ✅ 真 `RestErrorHandler` 作 controller advice | 走的是生产那条 `envelope()` 接缝，不是测试自设属性 |
| 闸门拒掉的请求 | ✅ 真 `V2GatewayGateFilter` 串在指标过滤器之后 | 426 + `errorCode="CLIENT_UPGRADE_REQUIRED"` 确实进了分母 |
| MeterRegistry 注入 | ✅ 真 bean 工厂的 `ObjectProvider`/`getBeanProvider` | — |
| 进程 / 真抓取 | ❌ 未做 | 见移交清单第四节 |

**这套东西不能证明**：`/actuator/prometheus` 在真进程里真的能被抓到（B-3 未关）；
`feige_v2_write_frozen` 在 ServiceMonitor 的 15s 抓取周期下读盘开销是否可忽略（推断可忽略，未量）；
`V2MetricsFilter` 与 Boot 字符集过滤器的相对次序只做到了"不并列"，没做到真容器实测。

一处刻意没做：`/api/v2/health/ready` 会被计入分母（`blue-green-deploy.ps1` 每 5s、上限 300s ⇒ 每次切换 ≤60 次）。
k8s 三探针走 `/actuator/**`，所以没有常态稀释。**排除判据路径**是一个口径改动（文档说这个计数器是"分母"），
不在本卡擅改，登记在移交清单 X-8。

## 五 门禁

| 门禁 | 结果 |
|---|---|
| `node scripts/v2/check-metrics-contract.mjs` | **PASS**：契约 35 条（带类型 33）/ 规则引用 14 条 / 注册命中 3 条；13 条"引用未注册"全部已在第 7 节逐名登记 |
| `node scripts/v2/check-metrics-contract.mjs --selftest` | 11 项自证全过（含真仓规模断言） |
| `node scripts/v2/assert-v2-only.mjs` | 修复前 `hits=4`（我上卡引入）→ 修复后 `hits=0 exempted=11` |
| `node scripts/v2/check-schema-catalog.mjs` | 通过（23 迁移 / 110 表 / 0 problems） |
| `node scripts/v2/check-contract-sync.mjs` | **本树不可判定**：缺 `node_modules`，在解析 YAML 前就抛。上卡转述的 B-5 结论因此没有本树实测支撑 → 登记 X-2 |
| `powershell scripts/v2/verify-deploy.ps1 -Environment staging` | **60 PASS / 0 FAIL**（提交前复跑；与 VC-175 后同数，本卡未新增清单判据） |
| `mvn -B -ntp -o verify -Pci` | 1576 tests / 0 failures，11 模块 `BugInstance size is 0`（`mvn-full-reactor-final.txt`，02:03 min；这是过滤器次序改完后的那一次） |

SpotBugs 第一次跑是 **1 条 `EI_EXPOSE_REP2`**（`V2MetricsFilter(MeterRegistry)`）。
处理方式不是改代码：`MeterRegistry` 必须是被抓取的那一个实例，防御性拷贝会让计数写进没人抓取的副本，
那正是 B-2 的事故形状。所以在 `v2-spotbugs-excludes.xml` 里**只点名这一个类**加了带理由的排除，
没有扩成 `web.observability.*` 通配。

## 六 同族清扫（含越界说明）

同族 = "文档/规则引用了一个东西，没人核对对方提不提供"。这轮扫到的都在自己名下：

1. **探针语义写宽了两处**：`k8s-v2/README.md` 第 4 节说 readiness 含"迁移已到 head"、
   说 `/api/v2/health/ready` 含"迁移版本一致 + outbox 心跳 + 账本自检"；同一句"迁移已到 head"在
   `backend-deployment.yaml` 的 readiness 注释里又抄了一遍。实现里一件都没有
   （分组实测 `readinessState,db,redis,rabbit`；后两件事全仓无实现）。两处都按实现改掉并补了
   `/api/v2/health/migrations` 这一行；但"是文档写宽了还是实现缩了"要 L6/W1 认 → 登记 X-6。
   **同族扫到第二处的原因**：我最初只对着 README 核，是 X-8 引 `backend-deployment.yaml` 行号时才看见同一句话。
2. **`WriteGate.source()`**：上卡留下的死代码，javadoc 还声称"供 /api/v2/health/ready 下发"。
   已删（X-7）。
3. **上卡 A13 变异的理由文案**写着"kubelet 探针发不出 X-Client-Version，删掉豁免 → Pod 永远 NotReady"。
   实测 k8s 三探针全走 `/actuator/**`，删掉 `/api/v2/health/` 豁免影响的是**发布机能不能读到判据**，
   不是副本 Ready。已改测试注释与变异文案（断言本身有效，只是理由说过头了）。
4. **第 7 节 50 条行号引用**：全部由 `check-citations.mjs` 自检命中。过程中修掉 4 处失准
   （`OutboxPublisher` 成功点不是 :72 而是 :54；两个 `*JobDispatcher` 的包路径我按前缀猜错过；
   `InMemoryRealtimeDelivery` 的 `ROUTED_REMOTE` 其实只是类注释里的预留语义，跨实例今天不转发）。

**没做也不该在这里做的**：第 7 节 23 条"待补"按"模块"列分布是 infrastructure 8 / platform 6（其中 1 条
跨 platform+commerce）/ money 4 / content 2 / web 1 / kernel→调用方 1 / "三域各一处"1，
跨了泳道边界；把它们一次铺开会让回滚半径变成十件事，且每一条都要动别人名下类的构造器。
按本仓纪律登记 + 交 L1 分派（X-3）。

## 七 兼容矩阵

| 对端 | 依赖的形状 | 本卡如何对齐 | 版本相关事实（升级须复核） |
|---|---|---|---|
| 告警规则 | 字面 `feige_v2_<name>` | 真导出器实测 + 门禁 C1/C3 | Micrometer 1.15.12 的 Prometheus 命名：点转下划线，Counter 补 `_total`，Timer 补 `_seconds` |
| `service-monitor.yaml` | 抓 `/actuator/prometheus` | 未改；三条序列都经同一 registry | Boot 3.5.16 actuator exposure 含 `prometheus` |
| `V2RateLimitFilter` 构造器 | 7 参 | 唯一生产调用点 + 唯一测试台架同步改；测试断言按 scope 分开计数 | — |
| OBSERVABILITY 第 3/6 节 | 反引号里的契约名 | 门禁解析容忍 `` `name{label}` `` 形状（第 6 节就这么写） | 形状若再变（例如改成链接），C0 会报"解析不出类型行"而不是静默空转 |
| FilterRegistrationBean 次序 | traceId 必须最先 | 指标放 `+1`；不占 `HIGHEST_PRECEDENCE`（Boot 字符集过滤器默认就在那） | Boot `server.servlet.encoding.order` 默认值变了也不并列 |

## 八 回滚

- 回滚单位是单个提交。代码侧：删 `V2MetricsFilter`、撤回 `V2WebConfiguration` 两个 bean 与
  `V2RateLimitFilter` 的构造器参数（连带 `V2RateLimitFilterConfiguration`、`RateLimitFilterTest`）。
- 门禁侧：`check-metrics-contract.mjs` 与 `ci-v2.yml` 的两行、`v2-spotbugs-excludes.xml` 的一条排除同时消失，
  `REGISTERED_MINIMUM` 回到未定义 —— 即"回到看不见"，因此**回滚必须连门禁一起回**，否则会留下
  一条永远红或永远 0 下限的门禁。
- 文档侧：第 7 节的逐名表即使代码回滚也应当保留（它记录的是"哪里该打点"，与有没有打点无关）。
- 不动 V1：本卡全部落在 `server-v2/`、`scripts/v2/`、`docs/`、`k8s-v2/`，`server/`、`src/`、`taro-app/` 零改动。

## 九 本卡自己的一处过度声明（由 VC-177 更正）

第三节那行"三条命中率类 critical 告警的分母"是**照统称写的，没去 `v2-alerts.yml` 逐条读 expr**。实测比率形状的告警只有三条，
除 `feige_v2_http_requests_total` 的只有一条：

| 告警 | 分子 | 分母 | 今天的状态 |
|---|---|---|---|
| `V2TenantMismatchRate` | `tenant_mismatch_total` | **`http_requests_total`** | 缺分子（分母本卡已注册） |
| `V2PaymentCallbackSignatureFailure` | `payment_callback_signature_failure_total` | `payment_callback_received_total` | 两端都缺 |
| `V2ContentVisibilityDeniedRate` | `content_visibility_denied_total` | `content_reads_total` | 两端都缺 |

所以本卡对告警面的**净效果要说小一档**：它让 `V2TenantMismatchRate` 不再会在分母上被 `clamp_min(...,1)` 钉成 1，
但那条 critical 告警今天**仍然恒不响**（分子没打点），另两条连分母都还没接。
第 7 节原先只说"某指标待补"，没说它是哪条告警的哪一端——这正是让人误以为"接了分母就救了三条"的形状。
VC-177 因此加了门禁判据 C7（比率两端要么已注册、要么在第 7 节点名消费它的告警），把这件事从散文挪到机器判定。

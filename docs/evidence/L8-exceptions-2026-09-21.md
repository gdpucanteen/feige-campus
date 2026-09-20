# L8 本轮移交清单（2026-09-21，VC-175 + VC-176）→ 交 L1 入台账

用途：这两张卡做过程中发现的、**不由 L8 擅改或无法由 L8 单方面了结**的事项，逐条给证据、归属与建议处置。
"阻塞切换"列的是生产切换窗口是否被这条卡住；不阻塞不等于可以放着。

| # | 事项 | 证据（可复跑） | 归属 | 建议处置 | 阻塞切换？ |
|---|---|---|---|---|---|
| X-1 | 上卡（`db93eb45`，VC-174）由我引入一次 **CI 红**：`scripts/v2/v1-blast-radius.mjs` 的 `--selftest` 夹具里带 `/v1/...` 字面量，被同一 CI 作业里的 `assert-v2-only.mjs` 判成 `V1_ROUTE` 命中 → "V2-only 静态门禁"作业自那次提交起就是红的。我上卡只跑了 `verify-deploy.ps1` 与 maven，**没跑 ci-v2.yml 里另外三个 node 门禁** | `docs/evidence/VC-176/ci-gates.txt`（修复前 4 hits）、`docs/evidence/VC-176/assert-v2-only-after.txt`（修复后 hits=0 / exempted=11） | L8 自查自纠（已修） | 本卡在 `assert-v2-only.mjs` 加一条只点名该文件、只豁免 `V1_ROUTE` 的白名单（带理由，且豁免数量照旧打印）。**流程侧请 L1 记一笔**：改 `scripts/v2/**` 的人必须在提交前把该 CI 作业的每一步都跑一遍（本卡之后是 5 步：`assert-v2-only`、`check-schema-catalog`、`check-contract-sync`、`check-metrics-contract` 及其 `--selftest`），而不是只跑自己那条 | 否（但 CI 红灯会训练人忽略红灯） |
| X-2 | `check-contract-sync.mjs` 的旧结论 **本工作树无法复跑**：`node_modules` 不存在，它在解析 YAML 前就抛"请先在仓库根执行 pnpm install"。因此上卡登记的"HEAD 上即红（`RESPONSE_DRIFT_MAXIMUM` 该同步到 0）"这一条，**在 L8 的树里没有实测支撑**，只有主树那一次 | `docs/evidence/VC-176/ci-gates.txt` 末段 | L1（环境）+ L7（原卡 B-5） | 泳道工作树创建步骤里补一次依赖安装，否则这条门禁在并行 worktree 中恒不可判定；L7 的结论请回主树复跑后再入账，别沿用我上卡的转述 | 否 |
| X-3 | 指标契约缺口：第 3/6 节契约共 **35 个指标名**，Java 侧注册 **3 条**；`v2-alerts.yml` 引用 14 个名字里只有 **1 个**（`http_requests_total`）已注册，**13 条待补**。第 7 节按状态数是 **3 已注册 / 23 待补 / 9 待实现**——"待实现"指本仓当前**没有可打的位置**，要先有新查询或新机制：`outbox_oldest_pending_seconds`、`dlq_open_count`、`durable_job_duration_seconds`、`payment_callback_unresolved_count`、`compensation_case_open`、`access_policy_cache_hit_total`、`ws_delivery_p99_seconds`、`ws_relay_cross_instance_total`、`external_call_circuit_open`（最后一条的 resilience4j 依赖已声明但全仓 0 使用） | `node scripts/v2/check-metrics-contract.mjs`；逐名带行号见 `docs/architecture-v2/OBSERVABILITY.md` 第 7 节，行号本身由 `node docs/evidence/VC-176/check-citations.mjs` 自检（50/50） | 按第 7 节"模块"列分派（L1 定泳道） | 排期时把"待实现"与"待补"分开估：前者含新增 SQL / 新增机制。被告警引用的 13 条里有 2 条属于"待实现"，其中 `outbox_oldest_pending_seconds` 是 **critical 且会关写入口** 的判据，现在这条告警恒无数据 | 否（但"关写入口"类告警此刻只有形没有实） |
| X-4 | 口径待定：`feige_v2_tenant_mismatch_total{domain}`。content / commerce / identity 三域各有一处真实判定点，没有单一漏斗；若在 `RestErrorHandler#onDomain` 单点打，`domain` label 只能从 route 反推。两种实现给出的可观测性不同 | `OBSERVABILITY.md` 第 7.2 节该行（三处行号已自检） | 观测口径 owner（建议 L6 会同 content/commerce/identity 三方） | 先定口径再实现，否则第 7 节的行号会变成两处实现各写一半 | 否 |
| X-5 | 口径待定：`OBSERVABILITY.md` 第 6 节边缘层写的是 `feige_v2_http_requests_total{status="429",layer="edge"}`。nginx `limit_req` 不产 Prometheus 序列，`layer` 也不在第 3 节的 label 列表里 → 这一行按现写法在 Java 侧永远无法满足 | 本节文档自证；门禁不报它是因为它不构成"引用了未注册"（`layer` 只是 label） | 文档/告警 owner（L6） | 要么改告警去用 nginx exporter 的指标名，要么把这条从契约里改掉。本卡只登记，未擅改 | 否 |
| X-6 | 探针语义被写宽了**两处**：`k8s-v2/README.md` 第 4 节说 readiness 含"迁移已到 head"、说 `/api/v2/health/ready` 含"迁移版本一致 + outbox 心跳 + 账本自检"；同一句"迁移已到 head"也写在 `k8s-v2/base/backend-deployment.yaml:90` 的注释里。**实现里三件都没有**（分组实测 `readinessState,db,redis,rabbit`，见 `application.yml:99`）。两处已按实现改掉 | 改前后对照见本卡提交的 `k8s-v2/README.md` 与 `backend-deployment.yaml` diff；实现面见 `V2ReadinessController` 与 `application.yml:98-99` | L6/W1 复核 | 请确认是"文档写宽了"还是"实现缩了"。若是后者，`readiness` 分组要不要加 Flyway/迁移贡献者是一个真实决定 | 否（但影响"谁能判定可以开写"） |
| X-7 | 我上卡的 `WriteGate.source()` 是死代码，且 javadoc 声称"供 /api/v2/health/ready 如实下发"，而控制器为了不在免鉴权路径泄露文件路径刻意没用它 | 全仓 grep `source()` 无消费者；`WriteGateTest` 也不测它 | L8（已删） | 已在本卡删除。登记是为了说明：上卡的"实现完成度"里有这一格虚的 | 否 |
| X-8 | 新计数指标的已知副作用：`/api/v2/health/ready` 落在 `/api/v2/*` 里，会被计入 `feige_v2_http_requests_total` 这个分母。当前只有 `blue-green-deploy.ps1` 每 5s 轮询、上限 300s ⇒ 每次切换 ≤60 次；k8s 三探针走 `/actuator/**`，所以**没有**常态探针灌满分母的问题 | 轮询节奏 `scripts/v2/blue-green-deploy.ps1:308-315`；探针路径 `k8s-v2/base/backend-deployment.yaml:77-95` | 记录即可 | 若以后有人把 k8s `readinessProbe` 改指到 `/api/v2/health/ready`，分母会被每副本每 10s 一次的探针长期灌满，**`V2TenantMismatchRate` 会系统性迟钝**（按规则文件实测：三条比率告警里只有它除本指标，另两条除的是自己的 `payment_callback_received_total` / `content_reads_total`，不受影响）。改探针路径时请连带评估这一条 | 否（但影响"关写入口"那一条 critical 的灵敏度） |
| X-9 | `EXECUTION-STATUS.md` 第 0 节"本机 Docker 未运行 / MySQL 均未监听"已被 VC-170 的 Testcontainers 真容器实测推翻，§0/§1 仍待重写 | `docs/evidence/VC-170/execution.md` | L6（B-6 未关） | 状态文件的这一格仍会误导下一个开工的人先去找 Docker 问题 | 否 |
| X-11 | **k8s 形态的"关写入口"门禁比文档承诺的少三条（分布在两行）**：`OBSERVABILITY.md` 第 4 节的引言说 `service-monitor.yaml` 的 `PrometheusRule` 承载"表中标注'是否关写入口=是'的项"，实测表里有 **6 行**标"是"（含"资金类：是"与"是（评估）"），而 `service-monitor.yaml` 只有 **4 条** `V2Gate*`：`LedgerImbalance / OutboxRpo / TenantMismatch / CallbackSignature`。缺的是 **3 条**（6 行标"是"里有 4 条被承载）：**`V2InboxPayloadConflict`（同 eventId 不同 payload = 重放被篡改，critical）** 与 **`V2DeadLetterOpen / V2DlqNotEmpty`（资金类）** —— 在该文件里 grep `inbox|dead_letter|dlq` **命中 0**。名字还两边不同（`V2TenantMismatchRate` vs `V2GateTenantMismatch`），所以没有任何机器判据能发现少了一条 |
| `awk '/^## 4./,/^## 5./' docs/architecture-v2/OBSERVABILITY.md | grep -E "^| V2"` 取"是"的 6 行；`grep -o "alert: V2Gate[A-Za-z]*" k8s-v2/base/service-monitor.yaml` 取 4 行；两条 expr 与 rules 文件逐字比对（分子分母/阈值/for 均一致，只是改名） | L8（下一张卡做门禁判据 C8：按 expr 的指标集合而非名字对齐，缺则红；已声明的豁免要带理由且失效时报红）+ **告警 owner/L6 拍板**：这两条到底该不该在 k8s 形态关写入口 | **不要顺手往 `service-monitor.yaml` 加规则**——加一条就是给生产加一个"会关写入口"的自动动作，属于对外语义变更，需拍板。在拍板前它是"文档承诺 > 实际门禁"的静默差异 | 是（对这两条而言：k8s 形态下它们根本不关写入口，而文档说关） |
| X-10 | **并行泳道的"提交即过门禁"这句话在 worktree 里不成立**：`fg-L8` 树 `core.hooksPath = .husky/_`，而 `.husky/_` 与 `node_modules` 都是未跟踪的运行时目录、只存在于主树 ⇒ git 在本树找不到 `pre-commit`，`pnpm lint-staged` + `pnpm check:bugs` **静默不执行**（提交照样成功）。这不是"我绕过了钩子"，是钩子根本不存在 | `docs/evidence/VC-176/pre-commit-env.txt`（实测 `git config core.hooksPath` + 两个目录存在性） | L1（泳道建树步骤） | `lane-worktree.mjs add` 之后补一步"复制 `.husky/_` + 建 `node_modules` junction"，并在建树时断言；否则每条泳道的提交都少跑两道全仓门禁。过渡做法：从工作树提交前手工跑等价门禁并在提交说明里写明跑了哪些（本卡即如此） | 否（但它让"门禁绿了"在八条泳道里同时失真） |

## 需要真环境才能收口的项（可直接执行，别用 mock 顶替）

```bash
# 1. 起进程后确认三条新序列真的出现在抓取端点上（本卡只证到"真导出器写出的名字对"）
curl -s http://127.0.0.1:8080/actuator/prometheus | grep -E '^feige_v2_(write_frozen|http_requests_total|rate_limit_rejected_total)'
# 2. 停写时再抓一次：期望 feige_v2_write_frozen 1，且 /api/v2/health/migrations 仍可读
# 3. 制造一次限流 429（对 /api/v2/auth/login 连打），期望 feige_v2_rate_limit_rejected_total{scope="login"} 递增
# 4. 426 一次（不带 X-Client-Version 打业务路径），确认它进的是 http_requests_total 而不是凭空消失
curl -s http://127.0.0.1:8080/api/v2/content/feed | head -c 200
curl -s http://127.0.0.1:8080/actuator/prometheus | grep 'errorCode="CLIENT_UPGRADE_REQUIRED"'
```

以上四条在 2026-09-21 的 L8 工作树里**一条都没执行过**（B-3：至今没有任何进程级证据）。

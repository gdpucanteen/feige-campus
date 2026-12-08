# scripts/v2 —— V2 发布与灾备脚本（Task 13）

## Payment sandbox acceptance harness

Run the payment acceptance harness only against an explicitly supplied sandbox or
staging endpoint. It writes `manifest.json` and redacted `evidence.json` under
the requested evidence directory:

```powershell
node scripts/v2/payment-sandbox-harness.mjs --base-url $env:FEIGE_PAYMENT_SANDBOX_URL `
  --scenario all --environment sandbox --evidence-dir audit-evidence/payment/<timestamp>
```

HTTP mode requires a non-placeholder value in `FEIGE_PAYMENT_SANDBOX_TOKEN`,
`PAYMENT_SANDBOX_CREDENTIAL`, `WECHAT_PAY_API_V3_KEY`, or
`TIANQUE_SANDBOX_TOKEN`. Signature checks also require certificate metadata:
`FEIGE_PAYMENT_SANDBOX_CERT_SERIAL` plus either
`FEIGE_PAYMENT_SANDBOX_CERT_ROTATED_AT` or
`FEIGE_PAYMENT_SANDBOX_PREVIOUS_CERT_SERIAL`. Secrets and callback payload
material are redacted before evidence is written.

Use `--fixture` for deterministic local ordering/idempotency checks. Fixture
results are always labelled `PASS_FIXTURE_ONLY`, set `externalVerified=false`
and `productionReady=false`; they are not provider, network, ledger, or
production evidence. Missing endpoint or real credential markers returns exit
code `2` with `UNVERIFIED_EXTERNAL_DEPENDENCY`. A failed external assertion
returns exit code `1`; successful HTTP runs use `PASS_EXTERNAL` and only a
production-targeted run with all required external evidence can set
`productionReady=true`.

## 低代码首屏性能测量

`measure-lowcode-perf.mjs` 内置 gzip 静态服务、真实 `/api/v2/**` 代理和编辑器健康 mock，避免用 Vite `preview`（不压缩）或全 500 mock 测出失真 LCP：

```powershell
node scripts/v2/measure-lowcode-perf.mjs --mode=editor --dist=apps/admin/dist
node scripts/v2/measure-lowcode-perf.mjs --mode=h5 --dist=apps/mini-program/dist `
  --api=http://127.0.0.1:8082 --token-file=apps/admin/tmp-token.txt --runs=20
```

`--token-file` 只读 staging accessToken，按 Taro H5 的 `{data: token}` 包装写入 localStorage，不打印密码或 token。测量结果含 LCP/FCP/传输字节/长任务和资源明细，可加 `--out` 落 JSON。`--runs>1` 输出成功次数与 pageerror；`--block-locale` 可模拟语言包被阻断，仅用于定位瓶颈。

本目录主要放 **Task 13 范围**（观测、限流、配置、发布平台）的脚本；另有 Task 3 的只读历史匿名内容盘点查询：
`audit-legacy-anonymous-content.sql`。该 SQL 只输出学校/类型/状态聚合计数，不修改数据库，也不盘点搜索、缓存、对象存储和备份副本。
Task 14/15 的 `export-historical-snapshot.ps1`、`transform-historical-snapshot.ps1`、
`import-v2.ps1`、`verify-import.ps1`、`compare-read-results.mjs` 不在本次交付内。

## Maven 互斥（R-22，2026-10-20）

同一工作树并发跑两个 mvn（尤其都带 `clean`）会互删 `target/` 产物、污染 surefire 报告。审计期间已实证产生过假红。跑后端生命周期优先用包装器：

```powershell
pwsh -File scripts/v2/mvn-lock.ps1 -B -ntp -pl feige-money test
pwsh -File scripts/v2/mvn-lock.ps1 -Status   # 只查锁与运行中的 Maven，不构建
```

包装器会先扫描运行中的 Maven 进程再创建 `server-v2/.mvn-lock` 目录锁；持锁进程消失后会自动清理过期锁；退出码透传 mvn。

## 编码约束（先读，否则脚本会"语法正常但全是乱码报错"）

所有 `.ps1` 必须以 **UTF-8 with BOM** 保存。Windows PowerShell 5.1 读取无 BOM 的
UTF-8 脚本时按系统 ANSI 代码页解码，中文注释里的字节会被吞成引号/括号，
表现为"莫名其妙缺 `)`"的解析错误。改完脚本请执行：

```powershell
$bom = New-Object System.Text.UTF8Encoding($true)
$no  = New-Object System.Text.UTF8Encoding($false)
$p   = "C:\path\to\scripts\v2\verify-deploy.ps1"
[System.IO.File]::WriteAllText($p, [System.IO.File]::ReadAllText($p, $no), $bom)
```

## 脚本

| 脚本 | 作用 | 会不会改环境 |
|---|---|---|
| `verify-deploy.ps1` | 清单门禁：compose 渲染 + kustomize 渲染 + 关键配置项断言 + 队列契约 + 旧环境残留扫描 | 否（纯读） |
| `blue-green-deploy.ps1` | **V2 一次性切换编排**：镜像校验 → 停写 → 迁移校验 → 只读健康检查 → 开写 → 观察窗口 → 失败关写入口 | 是（切换窗口内） |
| `restore-drill.ps1` | 恢复演练：取快照 → 校验 sha256 → 导入**隔离库** → 账本/租户/内容只读对账 → 出报告 | 只写隔离库 |
| `backup-v2.sh` | 全量备份 + binlog/GTID 位点 + sha256 + manifest + 跨故障域上传 + Pushgateway 时效指标 | 只读业务库，写备份卷/对象存储 |
| `check-schema-catalog.mjs` | （Task 3 交付）解析迁移 SQL 校验 schema_catalog 登记完整性 | 否 |
| `check-contract-sync.mjs` | 契约双向门禁，逐段各管一种"三端都在却互不认账"的形状：**A** = `packages/api-contract/openapi.yaml`（唯一权威路由表）↔ 前端 `src/v2` 实调路径（断链、契约声明而无人调、字面量兜底）；**B/B2** = 后端 `@*Mapping` 存在性，分母是契约全部操作（不看前端调不调），缺口走 `BACKEND_MISSING_WITH_REASON` 登记 + 棘轮上限；**C** = `tenantId` 线格式（视图记录里出现 `long/Long tenantId` 即红，契约是十进制字符串，BIGINT 过 2^53 会在 `JSON.parse` 静失真而 MockMvc 把 101 与 "101" 判等）；**D** = 请求体分量对账；**E** = 响应体分量对账 + 漂移棘轮 `RESPONSE_DRIFT_MAXIMUM`（只许降，降了要同步改小）；**F** = 管理端筛选**取值域**三方对账（契约枚举 ⇄ `format.ts` 的下拉数组 ⇄ 行 schema，含"不叫 state 的枚举入参"与两条派生分母：带 state 参数的路由数、`Admin*State` 枚数）；**G** = 管理端查询参数**有没有被真读**（不看形状，只看读没读 ⇒ 一枚退回裸 string 的 `state` 躲得过 F 却躲不过 G，两段互为补集）——正向要求每枚契约参数要么被处理器方法体读到、要么在 `apps/admin/.../capability.ts` 登记成 `kind: 'filter'`（反向三条：登记指向契约已删的参数 = `QUERY_GAP_STALE`、登记说"不参与"而服务端其实在读 = `QUERY_GAP_DEAD`、处理器声明了契约说不出来的参数 = `QUERY_PARAM_UNDOCUMENTED`）。G 段还有三道"尺子断了不许当通过"的闸：登记表 `key+kind` 配对数 ≠ 文件里 `key:` 数 / 一个 GET 处理器都没解析出来 / 反向半个扫不到处理器（`QUERY_REVERSE_EMPTY`），任一命中都整段 SKIP 或红，**绝不把"0 条违规"当成通过**；**H** = 管理端**出参**枚举格三向对账（分母派生自契约：`/api/v2/admin/**` 全部 2xx 响应行 schema 的每一枚枚举属性，含写回执）⇄ `AdminStateVocabulary.EMITTED` 登记 ⇄ `rest/admin` 调用点 ⇄ `capability.ts` 的 `field` 缺口。出口模式不许手工挑：契约 `required` 的格只能 `requireEmitted`（域外 ⇒ 500 点名行），非 required 的格只能 `emitOrOmit`（域外 ⇒ 省略）；"登记成不发"那条退路**只对可选格开**（否则既有的请求体字段登记会被误读成响应格不发——本轮实测出来的假红就是这么切的）。另有 `EMIT_CELL_NO_CALLSITE`（登记了没接线）、`EMIT_CALLSITE_UNREGISTERED`（键拼错：运行时必 500 而门禁全绿）、`EMIT_CELL_STALE`、`EMIT_DOMAIN_DRIFT`、`EMIT_SCHEMA_UNNAMED`（响应行内联到没名字可对坐标）与两条"分母塌了必须红"（`EMIT_CELLS_EMPTY` / `EMIT_REGISTRY_UNPARSEABLE` ⇒ SKIP + **不得视为通过**） | 否 |
| `check-sql-shape.mjs` | jOOQ 语句形状门禁：`ON DUPLICATE KEY UPDATE` 里**不限定的自引用列**（MySQL 8.0.19+ 因 jOOQ 的 `AS excluded` 行别名报 ERROR 1052，而 MockConnection 形状断言看不出）；`--self-test` 跑 fixtures 自证判别力 | 否 |
| `check-metric-emission.mjs` | 指标名 ↔ 发射点对账门禁：把 OBSERVABILITY 正文、`docker-v2/` 告警与看板、`k8s-v2/` 的 PrometheusRule、`lib/observe-gates.ps1` 门禁表里点名的每个 `feige_v2_*`/`rabbitmq_*` 名字，逐个回扫 `server-v2` 生产码的 Micrometer 注册点与 Pushgateway 脚本。R4 双向棘轮（清单外新缺口 / 基线过期）、R5（OBSERVABILITY §7 的逐名表 ↔ 基线）、R6（引用缺口的告警规则必须挂 `# INERT`，反之必须删标记）、R7（Grafana 看板每条查询引用的 `datasource.uid` 必须在 provisioning 里显式声明——文件供给的数据源不写 uid 时 Grafana 随机发号，看板全报 "Data source not found"）、R8（`prometheus.yml` 的抓取目标主机名/端口、`rule_files` glob、Grafana 的 provider path 与数据源 url，逐条对上 `docker-v2/docker-compose.yml` 的服务与挂载——这类断裂不会让 promtool 或 `/-/ready` 报错）、R9（引用空白指标的面板必须在 `description` 里挂 INERT 并逐个点名，缺口补了发射点后说明还留着也红）、R10（本表 `lib/observe-gates.ps1` 每行的 `Max` 必须与引用同一指标的告警规则用的常数一致——挡发布和喊人必须是同一个数；配不上数的两类只提示不判红）、R11（OBSERVABILITY §4 处置表第一格的每个告警名必须在 `docker-v2/monitoring` 或 `k8s-v2` 的规则里真实存在——本轮抓到死名字 `V2JvmHeapHigh`，真名 `V2ProcessJvmHeapHigh`；反向"规则会响、表里第一格没名字"逐条打印不判红，k8s 的 `V2Gate*` 在 §4 的映射表里写明共用哪一行）、R12（每条规则的 `annotations.runbook_url` 必须走得通：路径存在、锚点解析得到（显式 `<a id>` 或标题 slug）、**落点那一节逐字点名这条规则**——此前全仓 28 条规则只有 1 条带 runbook，且那条指向文档里从来没有的 `#41-资金类`）、R13（`docker-v2/monitoring/alertmanager.yml` 的语义核对：路由引用的接收器必须声明过、匹配器点名的 `alertname` 与用的 `severity` 值必须落在规则面上——三档红；webhook 主机不在 compose 里只打印，因为 `alertbridge` 按设计不进仓，但那等于"告警不会落到任何人手上"）、R14（同一个阈值在仓里抄了四处：规则表达式、发布门禁 `Max`（R10 钉这两处）、OBSERVABILITY §5 的读数单、看板面板的 `thresholds.steps`；这一条钉后两处——§5 点名的指标必须有带档位的面板、档位数字集合与 §5 逐字相等（双向红）、§5 标"红"的数要能在引用同一指标的规则常数里找到（`> 0` 型整数允许看板用下一档 1）；该指标无规则时只提示）、外加**第五份抄本**——面板标题里的比较号必须在本面板档位 ∪ §5 同指标读数 ∪ 该指标规则常数里有出处（按面板各自配对）；再加两档钉**这条判据自己的分母**（分母来自 §5 的文档遍历，两种失效方式各钉一档）：`unparsed` 管"编号行里读不出档位数字"（实测：给 §5 加一条散文读数，旧判据报"4 条全部相等"exit 0，新判据报"有 5 条、这条读不出来"exit 1），`unshaped` 管"读数不在编号行上"（实测：把 §5 四条一字不改、只把 `1.` 换成 `-` 或整节改成表格行，旧判据读出 `4/0 条编号读数全部读进` 还 exit 0——五种比较全过，但分母从此数不到读数；新判据 4 条红 exit 1，只换第 4 条时精确报 1 条）。`--dump` 逐名打印三个集合及出处；`--self-test` 在 `os.tmpdir()` 里造假仓自证每条规则都有牙（含"改发射名""删数据源 uid 行""摘面板 description""改门禁 Max""改处置表告警名""改 runbook 锚点""改 alertname 匹配器""改看板档位与 §5 的数""改面板标题里的比较号""给 §5 加一条读不进来的编号读数""把 §5 那条编号读数换成 `-` 项目符号"十二类变异自证） | 否 |
| `extract-k8s-rules.mjs` | 把 `k8s-v2/base/service-monitor.yaml`（`PrometheusRule` CRD）里的 `spec.groups` 抬成 promtool 能直接吃的规则文件 —— CRD 整份喂给 promtool 会报 `field apiVersion not found in type rulefmt.RuleGroups`，所以 CI 那三条 promtool 判据一条都盖不到里面的 4 条 `V2Gate*`（那 4 条就是开写/关写门禁本身）。抬完回读比对告警名集合，不一致就红且不产出文件；`--self-test` 用四种形状自证判别力（正常抬升 / 没有 groups / 抬完 0 条 / spec 的兄弟键不许混进来）。CI 步骤 `k8s 门禁那 4 条规则也要过 promtool` 用它 + `grep 'SUCCESS: [1-9][0-9]* rules found'`（0 条不算通过） | 只写 `--out` 指定的临时文件 |
| `prove-alert-delivery.mjs` | 告警投递面真跑一遍（OBSERVABILITY §8 那句"留一次真实投递证据"的**可重跑**版本）：起一个只记账的 `alertbridge` 替身容器 + 一个吃 `docker-v2/monitoring/alertmanager.yml` 原件的 `prom/alertmanager:v0.27.0`，POST 两条真标签告警后轮询收条，断言 ①配置真被装载（`/api/v2/receivers` 与文件里声明的集合相等——**不能比 `config.original` 字节**，它是补全默认值并脱敏后的再序列化，实测 `url:` 显示成 `<secret>`）②severity 分流确实落到不同 webhook 路径 ③R12 的 `runbook_url` 跟着告警走到出口 ④`inhibit_rules` 的 `equal: []` 真的会抑制所有 warning（无关 warning 变 `suppressed`，同一条 critical 不变）。三发变异实证判别力：断掉 critical 出口主机 ⇒ 4 处红；不发 runbook ⇒ 1 处红；收窄成 `equal: [alertname]` ⇒ 只有抑制那处红。仍不证明真 IM 收到（替身不带 token）与 Prometheus 侧 `external_labels`。CI `v2-purity` 末步常驻 | **是**：起停自己的 `w7-alertmanager` / `w7-alertbridge` 容器与 `w7-am-net` 网络（跑完自清并断言残留 0），不碰共享的 `feige-v2-*` 栈；`W7_AM_FILE` 可指向配置副本做变异 |
| `lib/observe-gates.ps1` | 观察窗口门禁表（6 条 PromQL）+ 三态判据 `Resolve-V2ObservationSample`：PASS / FAIL / **NODATA**（空向量、缺 `data`、非有限数都算 NODATA，不再当作通过）；`-SelfTest` 用 8 个样本自证 | 否 |

### check-contract-sync.mjs 的 F/G/H 段：值域的三条腿（进来的、没收到的、发出去的）

链条是 **领域常量 → `AdminStateVocabulary` → 契约 → `format.ts` 的 DOMAIN 数组 → 页面下拉**，
F 段钉中间三跳的值域，G 段钉"参数到底有没有参与查询"，H 段钉反方向那一跳：
**契约在响应里承诺的每一枚枚举格，服务端发不发、发之前判不判**。日常只记四件事：

```bash
node scripts/v2/check-contract-sync.mjs --list-query      # 逐格打印判定（谁读了、谁没读、谁登记了）
node scripts/v2/check-contract-sync.mjs --list-emit       # 逐格打印 H 段判定（谁过闸、走哪个出口、谁登记不发）
node scripts/v2/check-contract-sync.mjs --probe-nonadmin  # 另附非管理端 GET 的"只测量不判分"读数
node scripts/v2/check-contract-sync.mjs --json            # stdout 是纯 JSON（人读收尾行走 stderr）
```

G 段报红时只有三条出路，**没有第四条**：

1. 接进查询——处理器真的把它带到网关/SQL 上；
2. 在 `apps/admin/src/v2/views/shared/capability.ts` 登记一条 `kind: 'filter'`（键
   `GET <路由>#<参数>`，`notice` 写清"传了会怎样 + 为什么不做"，`evidence` 写**读到的代码位置**），
   并且这条登记必须同时被 `local-filter-gating.spec` 的 `PAGE_GAPS`（有页面挂本地开关）
   或 `UNCLAIMED_FILTER_GAPS`（写清为什么连页面都没有）认领——两边都不写也是红；
3. 把参数从契约里撤掉——只有当它本来就不该存在时才允许，撤完记得同步生成类型。

把 `@RequestParam` 改名而契约不动（`QUERY_PARAM_NOT_DECLARED`）、或反过来在处理器里多留一枚
契约说不出来的参数（`QUERY_PARAM_UNDOCUMENTED`），都会当场红：后者是一个未文档化的输入面，
客户端能传、Spring 会绑，但契约、生成类型和导出口径都不知道它存在。

同一趟还判**路径变量与 URI 模板**是否互相对得上（这一格完全不需要读契约——URL 按位置匹配，
契约里变量叫什么只影响客户端标签）：模板有 `{id}` 而方法没绑（`PATH_VAR_UNBOUND`）、绑了却没任何
分量用它（`PATH_VAR_UNUSED`）、或绑了模板里没有的名字（`PATH_VAR_NOT_IN_TEMPLATE`，真打过来是
Spring 的 500 MissingPathVariable）。管理端今天 5 个带路径变量的处理器（approve/reject/revoke +
access-policy 读写）全部合上，0 处不合。**为什么这一格值得判**：`POST /admin/verifications/{id}/revoke`
里那个 id 是"撤销哪一个人的认证"，收了不用的后果是事实打在错的人身上——与查询参数不参与查询
不是同一个量级的错。

判据自身的判别力靠变异自证，跑法与逐条结果见
`audit-evidence/task-11/w1-mut-72.cjs` / `w1-mut-72-readings.txt`（14 条变异、12 枚不同判据码，
各配它该抓的那一枚；只在 `git worktree add --detach` 出来的隔离树里跑，
不在共享主工作树里改写被跟踪文件——变异那几秒别人跑 `check:all` 会读到一次复现不了的红）。

#### H 段：管理端出参枚举格（台账 §74 / §75）

分母**派生自契约**：`/api/v2/admin/**` 全部 2xx 响应里，行 schema 的每一枚枚举属性
（列表行与单资源行都算，写回执也算——它们复用的就是同一批行 schema；§75 起还含**行内一层 `$ref`**
指出去的那个子对象，否则"外层全过闸、内层原样透"就是漏点）。今天 28 枚，覆盖 18 张带枚举的行 schema。
每一枚只有两种合法去处：

1. **过闸下发**——在 `AdminStateVocabulary.EMITTED` 登记值域（键是 `契约行 schema.属性名`，
   值指向一枚有事实源的常量），并在 `rest/admin` 的发射点调用它。出口**不许手工挑**：
   契约写进 `required` 的格只能 `requireEmitted`（域外 ⇒ 500 并点名哪一行），
   没写进去的格只能 `emitOrOmit`（域外 ⇒ 省略这一格）。理由不对称：必发格省略等于替管理员
   抹掉一列事实，可选格报错等于让一行历史脏数据获得打死整页的能力。
2. **登记"根本不发"**——`capability.ts` 里一条 `kind: 'field'`（键 `GET <路由>#<属性>`）。
   这条退路**只对可选格开**：契约既然把某一格写进 `required`，就没有一条登记表条目能按住它
   （第一轮实测就是这条规矩把一枚假红切开的——既有的 `POST /admin/feedback#state` 说的是
   **请求体**那枚 state，而 H 按"路由 + 属性名"去配，差点把它读成响应行 `Feedback.state` 不发）。

H 有**三刀**，因为要问的有三件事：

- 第一刀按**格**问"这一格有人判吗"（登记 ⇄ 调用点 ⇄ 出口模式 ⇄ 前端"不发"登记）；
- 第二刀（§75）按**发射点**问"每一处发它的地方都判了吗"。只问第一刀时，"同一枚格在两处视图里
  只接一处闸"是全绿的——一处接闸 + 一处裸发，键仍在册。第二刀要把契约行反查到 Java 的发射形状上，
  用的是**分量集 ⊆ 行属性集**（视图记录只发契约声明的一部分：`AdminUserRecord` 声明 10 格、
  `AdminUserView` 只有 8 格），而**不是类名**——`ActionReceipt` / `AnnouncementView` / `RatingView` /
  `FeedbackView` 各在两个控制器里重名而形状不同，只按名字 join 会把 A 文件的构造点算到 B 文件头上。
  形状身份因此是 `(声明所在文件, 记录名)`；跨文件构造实测 0 处。
- 第三刀（§76）问的是另一件事：**分量在场 ≠ 值到场**。它换回契约的 `required` 清单当分母、只看**非枚举**
  格（枚举那几格由前两刀守着），逐处问"这一格的槽位上写的是不是一句自承可空的读法"。之所以要有它：
  `non_null` 序列化下 null 会让**整枚键消失**，于是"契约说必有、响应里没这格"是响应体自己在违约，
  而值域判据对这种形状全盲（§75 那枚 `author:{authorId}` 空壳就是这么被真库 IT 抓出来的）。
  判"自承可空"取两支撑：① 按**形状**认（`field(row, …)` / `instant(row, …)` / `? null :` / `.orElse(null)`）；
  ② 按**声明体**认（本文件里声明体写着可能返回 null 的静态 helper，与名字无关——把 `field` 改名成
  `maybeField` 躲得过①，躲不过②）；③ 槽位是一枚**裸标识符**时回看它在同文件里最近一次赋值的右侧
  （把可空读法提成一行局部变量再传名字，是①②都躲得过的第三条路，实测就是它藏住了 `Rating.scoreBps`）。
  出路只有两条，且判据不许人替它挑：列本就 `NOT NULL` ⇒ 接 `requirePresent`（读到 null 是读模型在说谎，
  500 点名行）；列本来可为 `NULL` ⇒ 把这一格从契约 `required` 里拿掉（别替没发生过的事出值）。
  反半格 `PRESENT_CELL_NOT_REQUIRED` 钉住后一条：给契约里可选的格接 `requirePresent`，等于把
  "这一格可以没有"那句话收回，当场红。
  最后一格读数是 **定位不到构造点 N 枚**（某一枚必发格连"契约行 ⇄ Java 形状 ⇄ 构造点"这条链都接不上）：
  它不判红——形状归属要靠猜就等于假绿——但必须把枚数打印出来，否则"判不了 56 处"会被读成"60 枚都判过了"。
  今天 N=0，且那 60 枚的清单与独立探针算出的契约分母逐格相同（`w1-probe-76-cells.txt`）。
- 第四刀（§78）问的是**倍率**：`值域判得出"越界没有"，判不出"两处同不同"`。三面事实源必须给出同一个数——
  ① 契约 `description` 里写的 `×N`（`评分×1000 的整数表示`）；② 发射槽位解析到的 `V2Wire.<m>()`，
  其**方法体**里的 `movePointRight(k)` ⇒ 实际倍率 `10^k`（取体不取注释：`stripComments` 先过，
  否则 javadoc 里那句"曾经写成 ×10000"会被读成现在就是）；③ 页面 `formatBps(<格>, 除数)` 的除数。
  三对判据：`SCALE_MULTIPLIER_MISMATCH`（服务端 ⇄ 契约）、`SCALE_PAGE_MISMATCH`（页面 ⇄ 契约）、
  `SCALE_INLINE_CONVERSION`（视图里自己写 `movePoint*` ⇒ 折算必须收进 `V2Wire` 的单一出处）。
  另有 `SCALE_WIRE_METHOD_UNREADABLE`（代码编得过而方法体读不出 = 量具坏了）与
  `SCALE_CUT_INERT`（一枚都没比上 = "0 项红"不作数）。
  **为什么通过行要把"认出几处 / 比上几处"两个数一起打**：本轮实测过，页面正则从 `[^,]*?` 收窄成
  `[^,()]*?` 时三处只认出一处（`formatBps(asRow(row).creditBps, 100)` 里带括号），而 `inert` 哨兵
  只要求"至少比上一枚"——它照样绿。所以这一格退化不靠判红发现，靠读数发现（证据见变异 S7）。
  今天：服务端比对成功 2 处、页面认出 3 处并 3 处全部比上、内联折算 0 处；
  **名字带倍率后缀而契约没声明 `×N` 的 5 枚**（管理端响应里的 `*Minor` 那几枚）只打印不判红——
  那是契约侧的欠账，补齐要动共享契约与生成类型，不在本刀里顺手做。

一条明确的边界：闸门必须**长在构造表达式的实参里**。"先算好值再传进来"的写法会被判成没接线——
而第三刀对同一形状的**局部变量提法**只对红负责：回看赋值右侧是为了认出可空，认出"必然非空"它做不到
（解析不出来就退回"判不了"的提示，不计入通过）。门禁证明不了那枚值真进了这一次构造时，
它只能说没看见，而不是猜看见了。

报红的其余形状：登记了却没调用点（`EMIT_CELL_NO_CALLSITE`，闸是空的）、调用点用了登记里没有的键
（`EMIT_CALLSITE_UNREGISTERED`，运行时必然 500 而门禁全绿）、键与契约不再对上（`EMIT_CELL_STALE`）、
登记的域值与契约不等（`EMIT_DOMAIN_DRIFT`）、登记表形状读不出（`EMIT_REGISTRY_UNPARSEABLE` ⇒ 整段
SKIP 并打印 **不得视为通过**）、契约分母读成 0（`EMIT_CELLS_EMPTY`，同上）、响应行 schema 内联到
没有名字可对齐（`EMIT_SCHEMA_UNNAMED`）。第二刀另加五条：某一处发射没过闸（`EMIT_SITE_NO_GATE`，
读数按"几/几处"给分母）、一枚形状同时是两张行的载体（`EMIT_SHAPE_AMBIGUOUS`——归属无解时判红，
而不是替人挑一张）、契约行找不到任何载体形状（`EMIT_ROW_NO_SHAPE`，逐点判据在它上面空转）、
闸只落在别人的构造上（`EMIT_GATE_NOT_ON_SHAPE`）、record 头或构造表达式括号读不出
（`EMIT_SHAPE_UNPARSEABLE`）。

值集比对只覆盖"常量是字面量 `List.of(\"A\", ...)`"的那些格；写成 `names(Xxx.values())` 或引用
别类字符串常量的，值域由 `AdminStateVocabularyTest` 反射钉——读不懂不等于没人管，
所以这些格仍按键与出口模式对账，只是跳过值比对。

H 段判据的判别力：`audit-evidence/task-11/w1-mut-74.cjs` / `w1-mut-74-readings.txt`
（第一刀 13 条变异含 1 条合成，11 枚不同判据码）、`w1-mut-75.cjs` / `w1-mut-75-readings.txt`
（第二刀 11 条：K1/K2 带 **forbid**——同一枚变异必须**不被**第一刀抓到，否则新判据什么也没证明；
K7a/K7b 成对——把闸调用挪进内层构造后必须红，再单独让"扣掉内层区间"失效则必须复绿）、
`w1-mut-76.cjs` / `w1-mut-76-readings.txt`（第三刀 12 条：L1/L2/L3/L4 各钉一条"认自承可空"的支撑，
L5/L6 成对钉住"可选格既不许多接闸也不许多列进 required"，L7/L8/L11 是量具的量具——摘掉豁免、
断掉扫描、拆掉形状匹配都必须当场看见，L9 钉拼错的键不得借"到场闸不进登记表"躲过去）。

静态判据只回答"这一格接没接闸"，答不了"接了闸的整条链真取回值吗"。后者由真库 E2E 钉：
`V2AdminRequiredCellPresenceE2EIT`（十一条管理端列表路由逐页判：先证明有行，再证明契约 `required`
的每一格到场且不是 null），它的负控在 `audit-evidence/task-11/w1-mut-77.cjs` /
`w1-mut-77-readings.txt`（P0 是绿树基线，不成立就停跑后面所有变异；P1 改投影别名、P2 不种行级事实、
P3 抽掉契约的 required 行、P4 把 UNION 的一支种到隔壁学校、P5 把契约读取器换回按 `\n` 切行）。
判据设计前先量映射：`w1-probe-75.mjs`（按"分量集全等"只能定位 6/18 张 ⇒ 换子集）、
`w1-probe-75b.mjs`（子集下 22 个形状 0 歧义 0 跨文件，并当场抓出作者快照那处裸发）、
`w1-probe-75c.mjs`（闸键 0 枚只长在构造表达式之外、嵌套构造 1 处 ⇒ span 扣除有对象可守）、
`w1-probe-76.mjs` + `w1-probe-76-cells.txt`（契约 required 非枚举格 62 枚候选面，其中 13 枚自承可空；
门禁与探针在收口后给出同一批 60 枚，逐格 diff 为空）。

### blue-green-deploy.ps1 的真实语义

文件名沿用执行计划里的 `blue-green-deploy.ps1`，但脚本第一行就会声明并执行：
**不实现蓝绿、不实现灰度、不实现影子流量、不实现回切旧运行环境。**
唯一失败处置是「保持/恢复关闭 V2 写入口」+「按经账本校验的 V2 快照恢复」（转 `restore-drill.ps1`）。

停写/开写的落点随拓扑不同：

* `-Topology compose`：删/建 `docker-v2/nginx/gate/write-enabled` + `nginx -s reload`（边缘闸门，读路径不受影响）。
* `-Topology k8s`：`kubectl patch configmap feige-v2-write-gate` → 应用侧读挂载文件后拒绝写方法（503 + 10007）。
  这条路径依赖 Java 侧闸门实现，未实现前 k8s 形态不能停写（见 `k8s-v2/README.md` 第 6 节）。

停写是否真的生效，用**写探测**判定（`POST /api/v2/__cutover_write_probe`：503=已冻结，404/405=已开放），
不靠"我改了配置所以应该生效了"。

观察窗口默认 120 分钟，按 `lib/observe-gates.ps1` 的 6 条 PromQL（对应 OBSERVABILITY.md 第 4 节）轮询：
账本不平、outbox 最老未投递、TENANT_MISMATCH 命中率、回调验签失败率、死信新增、游标解码失败速率。
判定是**三态**，不是"没报警就算绿"：

* **FAIL**（读到样本且越界）→ 立即关写入口，退出码 17；
* **NODATA**（空向量 / 响应缺 `data` / 值不是有限数 / HTTP 非 2xx）→ 默认**同样关写入口 + 退出码 17**，
  因为"取不到样本"恰恰是原来最危险的一种通过：6 条里有 4 条点名的指标从来没有人发射，
  空向量和"一切正常"在旧代码里是同一行日志。确实要带着这个已知空白继续切换，必须显式加
  `-AllowMissingMetrics`，且该决定会作为 WARN 落进证据日志；
* **PASS** → 继续。

窗口开始前还先跑一轮**门禁自检**（同样 6 条查询，逐条打印三态）：自检里 NODATA 只报 WARN 不阻断，
FAIL 则直接关写入口——目的是让人在停写之前就看见"哪几条门禁是空的"，而不是在窗口结束后才发现。

```powershell
# 只做计划与门禁，不碰环境
powershell -File scripts/v2/blue-green-deploy.ps1 -Environment staging -DryRun `
    -Image feige-campus-v2-backend:v2.0.0 -EvidenceRoot "$env:TEMP\v2-cutover"
```

### restore-drill.ps1 的安全属性

* 目标库强制 `feige_campus_v2_drill*` 前缀，否则退出码 1；production 还需 `-AllowProduction` + 隔离主机名。
* 隔离导入三道闸门（OPS-01，2026-11-02 收口；判据对象是"改写产物里实际写了什么"）：
  入口校验 `manifest.database` 非空且与 dump 头部 `CREATE DATABASE` 点名字面一致；改写后按库名
  白名单断言 —— 产物里所有 `USE` 的库名全集必须等于隔离库（空集/异名/大小写不同都拒绝导入）；
  「改写命中 N / 残留 0 / USE 全集」在成功路径也落 `reconcile.tsv`，守卫拦截时把
  `classification=FAILED` 封进证据 manifest（不留 RUNNING 半成品）。
* 15 条对账 SQL 全部在执行前过 `Assert-ReadOnlySql`；两类护栏都有反向自检：

```powershell
powershell -File scripts/v2/restore-drill.ps1 -SelfTest
# 4/4 条写语句必须被拒绝；隔离护栏的变异对照（注入第二个库名 / manifest 异名 /
# 空 database / 头部无名 / 台账 A-D 四发场景）必须全部按预期变红，正常路径必须绿
```

* 差异不自动抹平，报告只列事实与后续人工动作（反向分录、`event_replay_request` 授权重放）。

## 已执行过的验证（2026-09-19，本机 Windows PowerShell 5.1）

| 命令 | 结果 |
|---|---|
| `powershell -NoProfile -Command "[PSParser]::Tokenize(...verify-deploy.ps1...)"` | errors=0 |
| `powershell -NoProfile -Command "[PSParser]::Tokenize(...blue-green-deploy.ps1...)"` | errors=0 |
| `powershell -NoProfile -Command "[PSParser]::Tokenize(...restore-drill.ps1...)"` | errors=0 |
| `Language.Parser::ParseFile` 三个脚本 | ParserErrors=0（比 Tokenize 更严） |
| `powershell -File scripts/v2/verify-deploy.ps1 -Environment staging` | **PASS**，52 项通过，退出码 0 |
| `powershell -File scripts/v2/verify-deploy.ps1 -Environment production` | **FAIL（预期）**：缺少真实生产凭据或仍含占位符时 fail-closed；替换全部凭据、代理范围和支付回调 CIDR 后才允许退出码 0 |
| `powershell -File scripts/v2/blue-green-deploy.ps1 -Environment staging -DryRun` | 8 步全打印，退出码 0 |
| `powershell -File scripts/v2/restore-drill.ps1 -Environment staging -DryRun` | 15 条对账 SQL 只读自检通过，退出码 0 |
| `powershell -File scripts/v2/restore-drill.ps1 -SelfTest` | 4/4 写语句被拒绝，退出码 0 |
| `bash -n scripts/v2/backup-v2.sh` | 语法通过（见下节：未运行时验证） |

**未验证项（不得当作已交付事实）**：`blue-green-deploy.ps1` 与 `restore-drill.ps1` 的**真实切换/恢复路径**
需要可用环境（nginx/后端端点/隔离 MySQL 实例/对象存储凭据）。本机 Docker 守护进程未运行、
无 MySQL 演练实例、V2 健康检查端点尚未实现，因此三条链路必须在 Task 15 的 staging 全量演练中补齐证据。

## V2 closure gates (current contract)

Run the aggregate gate from the repository root:

```text
node scripts/v2/run-closure-gates.mjs --json
```

Exit status `0` means every configured gate passed. Status `1` is a repository or
runtime failure and blocks release. Status `2` is `BLOCKED_EXTERNAL`: the gate
requires a real external dependency that is not available on the runner. A
blocked gate is not a pass and must remain in the release evidence.

The aggregate gate currently covers strict production configuration, contract and
metric checks, alert delivery, payment sandbox acceptance, Docker-backed recovery,
and product acceptance. It writes `closure-summary.json` below
`audit-evidence/closure/<UTC timestamp>/`.

The alert proof deliberately returns exit `2` after a successful local routing
check because its `alertbridge` is a recording sink, not a real IM/SMS/email
provider. Recovery manifests include `rto_ms`, `rpo_seconds`, and a validation
object; missing fields, stale snapshots, or a PITR target that was not reached
are hard evidence failures. A dry run or missing Docker dependency remains
`BLOCKED_EXTERNAL_DEPENDENCY` and cannot be promoted to `VERIFIED`.

### Payment acceptance

```text
node scripts/v2/payment-sandbox-harness.mjs --fixture
node scripts/v2/payment-sandbox-harness.mjs --base-url https://<sandbox-host> --scenario all --environment sandbox
```

Fixture mode is a deterministic local substitute and is explicitly marked
`PASS_FIXTURE_ONLY`; it never proves a provider, callback signature, ledger, or
settlement. HTTP mode requires `V2_PAYMENT_BASE_URL` (through the aggregate gate),
a non-placeholder credential (`FEIGE_PAYMENT_SANDBOX_TOKEN` or an explicitly
selected credential variable), and a provider callback fixture for replay tests.
Evidence is redacted before writing `manifest.json` and `evidence.json`.

### Product acceptance

`product-acceptance.mjs` checks the machine-verifiable search, messaging, tenant
scope, and student-verification invariants. Device, weak-network, OS/version,
permission-matrix, timezone, and language cases remain an explicit manual matrix.
Without an authenticated staging fixture the result is `BLOCKED_EXTERNAL`, never
a product pass.

### Production configuration

`verify-deploy.ps1 -Environment production` is fail-closed. It rejects missing or
placeholder secrets, `TRUSTED_PROXY_PREFIXES`, and
`PAYMENT_CALLBACK_IP_WHITELIST`. The example Secret manifests may retain template
placeholders; the production process environment must receive real values from
KMS/ExternalSecret before the command can pass.

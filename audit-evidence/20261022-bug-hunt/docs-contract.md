# 文档/契约/发布闸门漂移穷尽排查（task-46 · docs-contract）

- 执行人：release-docs（只读调查员）
- 执行时间：2026-10-22 05:19–05:30（Asia/Shanghai，UTC+8）
- 仓库：`C:\Users\Admin\Desktop\feige-campus`，分支 `main`
- 审计起点 HEAD：`776d0ac4`；**写入本报告时 HEAD 已推进到 `e5afb383`**（2026-10-22 05:26:03，并行会话提交）
- 工作区状态（写入时）：`git status --porcelain` **36 项**（含并行 WIP 的 Jooq 二手仓储文件、20+ 未跟踪证据目录/文件，以及 05:27 仍在被并行会话编辑的 `cd-v2.yml`/`ci-v2.yml`/`verify-deploy.ps1`）；本报告未修改任何 tracked 文件、未 git 操作
- 并发编辑告警：`cd-v2.yml`、`ci-v2.yml`、`verify-deploy.ps1` 在读取后（05:27）又被并行会话修改；本报告引用的行号/参数以 **05:19–05:27 读取时**为准，`cd-v2` 相关结论（缺少 blue-green 编排调用、release-signoff 在 deploy 之后生成 `__待签__` 模板）按最新文件复核仍成立，但细节数字请以最新版本重读为准。
- 方法：只读文件检查 + 运行只读门禁脚本（`node scripts/v2/check-*.mjs`/`assert-*.mjs`）+ 独立重算（openapi/EventKind/引用/链接/数字），不跑 `pnpm test`、不跑 `mvn`（避免与并行构建/在途 Jooq 改动互踩），不写任何 tracked 文件
- 本报告自身的证据边界：所有读到/跑到的数字都带"读取时"语义；并行会话仍在提交，若行号/数字随后变化，以对应命令现跑为准。下文 P0/P1/P2/P3 为**只读审计分级**，不是发布许可。

## 0. 结论速览

| 级别 | 数量 | 最高风险一句话 |
|---|---|---|
| P0 | **0** | 未发现"无需任何外部条件、当前即可造成错误发布/数据损坏"的确定性缺陷；本报告未覆盖运行时漏洞（见 §4 边界） |
| P1 | **5** | ①`cd-v2` 部署/签核可绕过停写/迁移校验/观察窗口与五角色签核；②契约门禁"后端覆盖下限 110"与现状 289 差距过大，可放过交付面收缩；③最终报告/台账数字自相矛盾且 HEAD 过期；④契约绿依赖 24 条前端未接入豁免（含 P0 活动报名/课程评分）；⑤证据 7 天失效规则零执行，31 天前的性能基线仍被当现行闸门 |
| P2 | **14** | 文档计数/行号/索引/权威报告版本漂移；闸门覆盖盲区（gate-runtime 只扫 ci-v2、selftest-only 计入覆盖）；CI 路径过滤不覆盖文档/其他 workflow；verify-deploy 的 SKIP 不阻断；cd-v2 镜像默认值错误 |
| P3 | **3** | 小程序/根 README 的 AGENTS 指引过期；`check-ledger-intact` 单提交窗口（已自认）；证据规范模板自身有坏样例/坏链接 |

**Top 5（交接优先）**：DC-01（cd-v2 绕过切换编排/签核）→ DC-02（契约覆盖下限过松）→ DC-03（FINAL-REPORT/台账过期且矛盾）→ DC-04（24 条契约豁免掩盖未闭环 P0 功能）→ DC-05（证据失效规则未执行）。

---

## 1. P1 发现（5）

### DC-01【P1 · 高置信】`cd-v2` 的 deploy/release-signoff 绕过 V2 切换编排与五角色签核
- 证据：
  - `.github/workflows/cd-v2.yml:113-260` deploy job 只做 `verify-deploy` → `kubectl apply -k`（L227-231）→ `kubectl set image`（L241）→ `rollout status`（L249）；
  - 全仓 workflow 中没有 `blue-green-deploy.ps1` 调用（`grep -R blue-green .github/workflows` 仅命中注释）；而 `scripts/v2/blue-green-deploy.ps1:10-18` 定义的切换编排才包含 **停写闸门 → 迁移 head 校验 → 只读健康 → 开写 → 观察窗口 → 证据落盘**；
  - `.github/workflows/cd-v2.yml:284-315` `release-signoff` job 在 deploy **之后**生成模板，正文是 `后端 / 资金 / 运维 / 前端 / 测试 结论: __待签__`（L304），却声称"替换 RELEASE-CHECKLIST §10 那张手写空白表"（L284）。
  - （读取后该文件在 05:27 又被修改：deploy 的 verify-deploy 调用新增 `-SkipProcessEnv -Strict`；上述"未调用 blue-green + 签核模板在 deploy 后"两个结构性事实未变，行号以最新文件为准。）
- 影响：一旦仓库所有者打开 `V2_DEPLOY_ENABLED` 并用该 workflow 发生产，**可以在未执行停写/迁移校验/观察窗口、也没有五角色签署的情况下完成 apply+rollout**；事后生成的"签核记录"只有一条 Environment 审批，五个角色栏仍为空。这是发布闸门级的可绕过路径，不只是文案问题。
- 置信度：高（结构事实；workflow 自述"从未在 runner 执行过"，但路径存在即风险）。
- 建议：deploy job 必须调用 `blue-green-deploy.ps1`（或逐步复刻其 1–6 步并以 exit code 阻断）；`release-signoff` 改为 **五角色证据包检查前置 job**，缺证据即 fail，不允许生成 `__待签__` 记录冒充签核；`V2_DEPLOY_ENABLED` 打开前在 `docs/operations/V2-EXTERNAL-BLOCKERS.md §1` 写明该约束。

### DC-02【P1 · 高置信】契约门禁的后端覆盖下限 110 远低于现状 289，交付面可收缩 179 条仍绿
- 证据：`scripts/v2/check-contract-sync.mjs:86` `const BACKEND_COVERAGE_MINIMUM = 110`；`:2796-2800` 只在 `implemented < 110` 时 fail，**没有"现读 289 高于下限时要求上调"的反向棘轮**（对比同脚本 `RESPONSE_DRIFT_MAXIMUM`/`CLIENT_UNRESOLVED_MAXIMUM` 都有"降了就要求改小"的分支）。
- 当前读数：`node scripts/v2/check-contract-sync.mjs` → "B 后端：OK —— 69 个 Controller 文件，313 个 `@*Mapping` 已比对，前端在调的 **289 条已实现 289 条（下限 110）**"。
- 影响：未来一次 Controller 拆分/路由改名/反射失效，即使让 179 条前端在调路由失去后端实现，门禁仍然绿（现有 B2 只保证"契约声明的 313 条有处理器"，不保证"前端在调的 289 条不丢"——B2 与 B 段是不同分母）。发布材料若引用"契约门禁绿"会高估交付完整性。
- 建议：把 `BACKEND_COVERAGE_MINIMUM` 提到当前实测值（289）并在低于现读时要求同步；最好做成"低于上次读数即红 + 高于时提示上调"的棘轮。

### DC-03【P1 · 高置信】`FINAL-REPORT.md`/台账数字过期且自相矛盾，不能作为发布依据
- 证据（`audit-evidence/20261020-remediation-ledger/FINAL-REPORT.md`）：
  - L4 写"当前仓库 HEAD：`3461f5e8`（2026-10-20 16:07）"，但审计起点 HEAD 已是 `776d0ac4`、写入时 `e5afb383`（至少落后 6 个提交/2 天）；
  - L5 写"未提交工作树 **230 项改动**"，L165 又写"**232 项**修复未提交"；实际写入时 `git status --porcelain` 为 **24 项**（20 未跟踪）；
  - 小程序测试数三处不同：L34/L70/L90 `1477 tests`、L56 `1454 tests`、L109 `1453 tests`；i18n 键数 L56/L64 `1826 键`、L109 `546 键`（台账 README:76 另有 `745 键`）；
  - R-14/R-15 在 L30/L64 写"**已结案**"，L169 又写"后续分批项（**第一刀已落地**）"——同一文档结论相反。
- 旁证：`audit-evidence/20261020-remediation-ledger/README.md:4-5` 同样把 HEAD 固化在 `3461f5e8`、工作树描述为未提交修复期状态；两份文件 mtime 都是 2026-10-22 05:16，落后于 05:17/05:26 的新提交。
- 影响：这是发布评审要引用的"最终报告"，过期 HEAD + 内部矛盾数字会直接污染发布说明与审计追溯；"230 项未提交"与现状差异巨大，读者无法判断哪些已落库。
- 建议：每次 HEAD 变化后由脚本重生成"HEAD/工作树计数/测试数"三行；或在文件头标注 `SUPERSEDED BY` 并冻结不可作为发布材料；把 R-14/R-15 的结案口径统一为"已结案（含残余 backlog 见 §…）"。

### DC-04【P1 · 中高置信】契约门禁绿依赖 24 条"前端接入排期"豁免，其中含 P0 用户端闭环
- 证据：`scripts/v2/check-contract-sync.mjs:166-218` `CONTRACT_ONLY_WITH_REASON` 仍有 **24 条**，含：
  - 6 条活动报名/签到（`POST /activities/{id}/signups` 等，标注 V94/CT-A1 "前端接入排期"）；
  - 5 条课程/评分（`GET /courses`、`POST /courses/{id}/ratings` 等，CT-A2 "前端接入排期"）；
  - 4 条骑手交接、SSE 审核推送、admin 骑手证件等。
  当前 gate 输出明确打印"A 前端：94 个文件、335 个调用点、绑定 289 条契约路由、**登记未调用 24 条**"；并行会话的 10-22 证据 `audit-evidence/20261022-pre-launch-audit/gates-20261022.txt:190` 也是同一读数。
- 影响：契约门禁 `PASS` 的语义是"没有未登记差异"，**不是"没有未闭环功能"**。24 条中有 P0 活动报名和课程评分入口——若发布材料/整改报告用"契约门禁绿"为这些 P0 背书，就是把"前端接入排期"当成"已交付"。
- 建议：发布判据显式要求这 24 条零豁免或列出"本次允许不接"的书面决策；`check-contract-sync` 输出把该数字升级为 summary 字段（而非仅人读输出），并禁止在 `RESPONSE_DRIFT` 等叙述里用"契约绿"概括。

### DC-05【P1 · 高置信】证据"7 天失效"规则零执行；31 天前性能基线仍当现行闸门；测试红绿证据未对账
- 证据：
  - `docs/operations/V2-EVIDENCE-POLICY.md:14` 规定 closure 类证据距引用 HEAD 超 **7 天**即判据不成立，须复跑；
  - 全仓 `scripts/`、`.github/` 中 **无任何脚本/工作流引用该规范或实现 7 天检查**（`Select-String -Pattern 'EVIDENCE-POLICY|7 ?day|七天'` 在 scripts/.github 下零命中）；
  - `scripts/v2/check-baseline-table.mjs:2` 固定拿 `audit-evidence/w8/v2-load-report.json`（`PERFORMANCE-BASELINE.md:27` 记录 `recordedAt=2026-09-21T03:19:36Z`）逐格核对——**31 天前的性能基线**在 2026-10-22 仍作为 `v2-purity` 常驻门禁且绿；
  - 并行会话 10-22 04:44 归档的 `audit-evidence/20261022-pre-launch-audit/vitest-admin-33e6eeeb.log` 显示 `Test Files 3 failed | 68 passed (71)`、`vitest-mini-33e6eeeb.log` 显示 `1 failed | 101 passed`；而 FINAL-REPORT L56/L90 写"前端测试全绿"，两者未做对账（可能已被后续提交修复，但没有新证据取代旧日志、也没有 `SUPERSEDED` 标记）。
- 影响：证据规范只写在文档里，没有机器闸；旧证据（含旧基线、旧测试红）可以被继续引用为"当前绿"，与 `V2-EVIDENCE-POLICY` 的"禁止冒充"条款直接冲突。
- 建议：新增 `check-evidence-freshness.mjs`（扫描引用证据的时间/HEAD 与 7 天线）并接入 CI；性能基线换时点必须重录并在旧文档标 SUPERSEDED；对 10-22 的 vitest 失败日志给出"已被哪个 HEAD 的哪次运行取代"的明确记录。

---

## 2. P2 发现（14）

| ID | 置信度 | 证据（file:line / 命令输出） | 问题 | 影响 | 建议 |
|---|---|---|---|---|---|
| DC-06 | 高 | `packages/api-contract/README.md:11` "91 条 `x-error-catalog`"；实际 openapi.yaml 当前 **92** 条（与 `ErrorCode.java` 92 常量对齐，gate C 通过）；L52-53 写"每个键名是 `name@version`（如 settlement.succeeded@1）…28 个事件" | 契约统计/事件模型描述过期：实际 events/*.yaml 键名是 `eventType` 名（版本在 `eventVersion` 字段），Java/YAML 事件均为 **36** 条 | 新人照 README 写事件契约会按错误键名建模；错误码计数误导审计 | 更新为 92 条、36 事件、键名=eventType+eventVersion（测试已断言 36/36，见 §3） |
| DC-07 | 高 | 当前 docs/audit-findings 中 `feige-campus-全维度审查报告-2026-10-20.html`/`report-source.md`（v1）引用 **7 处**，`-v2/-v3` **0 处**；`audit-report/` 已有 `...-v2.html`（10-20 09:23）、**`...-v3.html`（10-20 16:17）** 与 `report-source-v3.md`（16:11）；`docs/README.md:62`、`V2-EXTERNAL-BLOCKERS.md:864` 均指向 v1 | 权威审计报告版本漂移：较新的 v2/v3 没有"当前"指针，v1 仍被标为"当前权威" | 发布/整改引用可能引用旧结论；v3 的修订无人索引 | 明确 latest=v3（或标注 v1/v2 为历史），在 docs/README、R-11 横幅、EXTERNAL-BLOCKERS 统一指向最新；旧报告加 `SUPERSEDED` 行 |
| DC-08 | 高 | `docs/README.md:9-25` §1 当前事实索引不含 `V2-EVIDENCE-POLICY.md`、`V2-EXTERNAL-BLOCKERS.md`、`MONITORING-VERSION-ALIGNMENT.md`（文件均在 `docs/operations|architecture-v2/` 存在，`grep -c` 均为 0） | 3 份现行文档未入索引 | 运维/审计按索引找不到证据规范与外部阻断手册 | 补 §1 三行（含维护约定） |
| DC-09 | 高 | `docs/architecture-v2/REALTIME.md:5` 链接 `../../../packages/api-contract/events/notification.yaml`（上跳 3 级到仓库外）；`OBSERVABILITY.md:613` 引 `feige-infrastructure/pom.xml:80-86`（缺 `server-v2/` 前缀，目标不存在）；`V2-EVIDENCE-POLICY.md:7,21` 例证 `audit-evidence/w8/recovery-drill-20261020.txt` 不存在，模板 `[...](路径)` 是坏链接占位 | 现行文档存在坏引用/错误路径（链接扫描：35 份现行文档 113 链接中 2 处坏链接、29 处行号引用 1 处坏路径） | 按文档操作会找不到文件；审计引用断链 | 修相对路径为 `../../packages/...`、`server-v2/feige-infrastructure/pom.xml`；证据例改为真实存在的 `audit-evidence/w8/recovery-drill.txt`（并注明未按新规范命名的历史例外） |
| DC-10 | 高 | `V2-RELEASE-CHECKLIST.md:100` "ci-v2.yml 里现在有 **8 道门禁**"；当前 gate-runtime `gatesChecked=**14**`（11 check + 2 assert + verify-import-parity）、v2-purity 调用 node 门禁 **27 次**；§2.1 表只列 8 行，缺 `check-env-tracking`、`check-monitoring-version-alignment`、`verify-import-parity`、`prove-alert-delivery`、`extract-k8s-rules`、`check-gate-runtime` 自身；L108 写 E 段"未判分 6 条"，现读 **3 条** | CI 接线表过期：发布清单的"哪道门禁真在跑"与现实不符 | 审计/发布按表判断会漏掉新增门禁；"8 道"给人覆盖更全/更窄的错觉 | 重生成 §2.1 行（14 门禁/27 调用）并把 E 段数字与 `check-contract-sync` 现读绑定 |
| DC-11 | 高 | `V2-RELEASE-CHECKLIST.md:155` 引 `<excludedGroups>` 在 `server-v2/pom.xml:223`；当前 L223 是 dependency-check 注释，`<excludedGroups>` 实际在 **L265**、属性定义在 **L38**（R-31/R-33 的 pom 改动把行号推后） | 行号级引用漂移（这是同一引用第二次过期） | 运维/审计按行号找不到判据 | 改为符号定位（`pom.xml` 的 `<excludedGroups>` 节点/属性名）并加行号失效检测（R-21 建议未落地） |
| DC-12 | 高 | `V2-RELEASE-CHECKLIST.md:369` 仍写 `Docker is unavailable` 作为 closure 当前本地运行的阻断原因；但 `audit-evidence/closure/20261020-r08-rerun/README.md` 明确记录 **Docker 29.8.0 可用**并跑通 recovery-drill（D1–D4） | 环境事实过期 | 读者会以为 Docker 仍是外部阻断；掩盖真正缺的是凭据/staging | 改为"当前阻断为生产变量未注入/staging 凭据缺失；Docker 已可用（2026-10-20 复跑证据）" |
| DC-13 | 高 | `V2-EXTERNAL-BLOCKERS.md:399-401` 说 R-04"已实测 local backend；未完成真实 S3/OSS（local backend 代替）"；但 `audit-evidence/20261020-r04-object-storage/README.md` 记录 **rclone serve s3 的 S3 协议上传+回读 sha256 四方一致、upload_state=ok**（2026-10-20 08:48–08:51，执行者 data-config-audit-2）；FINAL-REPORT L43 也写"本地 rclone + `rclone serve s3` S3 协议链路" | 外部阻断手册 R-04 现状过期，把"已做 S3 协议本地验证"降级成"只做 local backend" | 外部执行人重复做已完成的验证；或低估既有证据 | 改为"S3 协议本地端点验证已通过；真实云厂商桶/跨区域/WORM 未验证" |
| DC-14 | 高 | `V2-EXTERNAL-BLOCKERS.md:257-281` R-02 只写人工签核会；未提 `.github/workflows/cd-v2.yml:272-303` 的 `release-signoff` 自动化（该 job 生成 `__待签__` 模板并声称"替换 §10"） | 文档与实际流水线口径冲突 | 会误以为签核已由流水线留痕；与 DC-01 叠加放大 | R-02 增加"cd-v2 只生成空模板，不构成签核；五角色证据包仍需人工"的显式说明，或先移除该 job |
| DC-15 | 高 | `scripts/v2/check-gate-runtime.mjs:28` 硬编码 `WORKFLOW='.github/workflows/ci-v2.yml'`；`:193-216` G2/G3 只要求门禁"被某 job 调用"且"存在 --selftest 且 CI 跑过 selftest"，不要求真实模式被调用。结果：`verify-import-parity.mjs` 在 CI 只有 `--selftest`（`ci-v2.yml:119`），真实对账需要 manifest（`verify-import-parity.mjs:20-21`）却从未在 CI 运行；`cd-v2.yml`/`e2e.yml`/`zap-scan.yml`/`v2-deploy-check.yml` 完全不在 gate-runtime 扫描面 | 门禁覆盖对账的"覆盖"定义过窄：selftest-only 也算覆盖；release pipeline 文件无人对账 | 新 workflow/新门禁可以静默漂移；Task 14 import 对账的真实执行被误认为已接线 | 扩展 WORKFLOW 列表（至少扫描 `.github/workflows/**.yml`）；G3 增加"真实模式 invocation"要求或明确 `MANUAL_ONLY_WITH_REASON`；对 selftest-only 门禁显式豁免并登记 |
| DC-16 | 高 | `ci-v2.yml:15-29` push paths / `:31-39` PR paths 不含 `docs/operations/**`、`AGENTS.md`、`README.md`、`audit-findings/**`、`apps/*/AGENTS.md`，也不含其他 workflow 文件（只含 `ci-v2.yml` 自身）；而本报告的大部分漂移（手册/门禁接线/工作流）恰好落在这些路径 | 文档与发布手册改动不触发 CI；其他 workflow 改动不触发任何门禁校验 | 本报告这类漂移可持续提交而 CI 全绿；与"文档也是发布面"的仓库纪律冲突 | 至少把 `docs/operations/**`、`AGENTS.md`、根 `README.md`、`.github/workflows/**` 加入 paths（可只跑轻量 doc/lint 门禁） |
| DC-17 | 高 | `scripts/v2/check-baseline-table.mjs:2` 固定对 `audit-evidence/w8/v2-load-report.json`；`PERFORMANCE-BASELINE.md:27` 记录该基线 `recordedAt=2026-09-21T03:19:36Z`、HEAD=`7d9155b3`；文档 L33 自述"换时点重立基线"但无任何触发/门禁 | 31 天前的性能基线仍被当"现行基线"逐格核对；期间经历 R-14/R-15 大重构、依赖升级、测试数 3249 | 基线绿不代表当前性能未退化；重构后若未重测，发布材料引用"性能基线不劣化"缺证据 | 每次主链发布/大重构后重录 w8 JSON 并更新表；门禁检查 baseline HEAD 距今是否超过阈值（如 14 天） |
| DC-18 | 高 | `scripts/v2/verify-deploy.ps1` 仅当 `$script:Failed>0` 才 exit 1（L796-801），**SKIP 不影响退出码**；`:209` 无 docker 时 compose config 直接记 SKIP；`.github/workflows/v2-deploy-check.yml:19-25` 用 `windows-latest`（无 Docker），因此该每日门禁的 compose 校验实际永远 SKIP；`audit-evidence/20261022-pre-launch-audit/verify-deploy-staging.txt` 结论 PASS 同时含 **SKIP 1**。另：cd-v2 在 05:27 的并行修改里给 verify-deploy 加了 `-SkipProcessEnv -Strict`（L208），方向更严，但 SKIP 不阻断问题仍在 | "verify-deploy PASS"容易被读成全部清单校验通过，实际关键渲染检查在无 Docker 环境被降级跳过 | 发布证据可能引用带 SKIP 的 PASS；真实 compose 校验缺口无人注意 | 对生产/切换门禁把必需 SKIP 升为 FAIL（或要求本地/CI 提供 docker）；证据首行打印 PASS/FAIL/INFO/SKIP 分项并要求 SKIP=0（除已登记豁免） |
| DC-19 | 高 | CI 推送名 `ghcr.io/${{ github.repository }}/v2-backend`（`ci-v2.yml:289`）= `ghcr.io/gdpucanteen/feige-campus/v2-backend`；k8s 两 overlay 仍写 `newName: ghcr.io/feige/feige-campus-v2-backend`（`overlays/staging|production/kustomization.yaml:21-24`）；`cd-v2.yml:62` 的 `image` 默认值也是 `ghcr.io/feige/feige-campus-v2-backend`（L28-30 注释已自认不一致） | 镜像仓库名三处不一致，且 release workflow 的默认输入是错的 | 用默认值/直接用 overlay apply 会 ImagePullBackOff；R-01 闭环时容易踩 | 统一 image 名（CI 推送名作准），把 cd-v2 `image` 改为 required 无默认；overlay 用 digest 或更新 newName；在 EXTERNAL-BLOCKERS §1 加"启用前先核对 image 名"的硬前置 |

> 行号说明：以上行号读取自 2026-10-22 05:19–05:30 的工作区；`V2-RELEASE-CHECKLIST.md`/`V2-EXTERNAL-BLOCKERS.md` mtime 为 10-22 03:52，`FINAL-REPORT.md`/台账 README 为 05:16，均可能随并行会话变化，引用前请重跑同一命令。

---

## 3. P3 发现（3）

| ID | 证据 | 问题 | 建议 |
|---|---|---|---|
| DC-20 | `apps/mini-program/AGENTS.md:5` "Taro 4.2"，实际 `apps/mini-program/package.json` `@tarojs/taro: 4.3.0`（根 AGENTS 也写 Taro 4.3）；L40 "21 个主包页面"，实际 `src/v2/pages` 15 个 `index.vue`、`app.config.ts` 37 条路由/页面条目 | 小程序开发指引版本与页面规模过期 | 更新版本、页面数与目录说明；把"页面清单"改为引用 `app.config.ts` 现读 |
| DC-21 | `README.md:117-126` Release Gates 只列 10 条命令；当前 gate-runtime 登记 **14 个门禁**（新增 `check-env-tracking`、`check-monitoring-version-alignment`、`verify-import-parity`、`check-gate-runtime` 等未列入） | 根 README 发布门禁清单不完整 | 与 `AGENTS.md`/ci-v2 同步为完整清单或改为指向 `docs/operations/V2-RELEASE-CHECKLIST.md §2.1` |
| DC-22 | `ci-v2.yml:113` `check-ledger-intact.mjs --against=HEAD^`（fetch-depth 2）；脚本/清单 §2.1 自述"一次 push 第 3 笔造成的截断看不到"（`V2-RELEASE-CHECKLIST.md:144-148`） | 共享台账完整性检查只有单提交窗口（已自认的已知边界） | 在 CI 改为 `--against=$(git rev-list --max-count=N HEAD)` 或要求合并前本地跑工作树 vs HEAD；至少在发布判据里把它标为"非全窗口" |

---

## 4. 核实无问题（明确排除的项）

1. **OpenAPI 规模/路由对账**：`check-contract-sync --json` 读取时 `PASS`，`contractOperations=313`、`contractPaths=253`；独立重算 openapi 同为 **313 ops / 253 paths / 436 schemas / 112 处 `x-list: true`**；B 段 69 个 Controller、313 条 `@*Mapping` 已比对，前端在调 289 条已实现 289 条；B2 无处理器 0 条。
2. **事件契约对齐**：独立解析 `EventKind.java` 36 个事件常量与 `events/*.yaml` 36 个事件名（修复 regex 后）**双向零差集**；`contract.spec.ts:1374-1401` 是 36=36 的双向断言（含 category/queue/priority/aggregateType），`packages/api-contract/README.md` 的"28 个事件/name@version"是描述过期（见 DC-06），不是契约本体不一致。
3. **生成物同步**：`openapi.yaml` 与 `generated/typescript/schema.d.ts` 最后一次提交同为 `10f1dc3f`（2026-10-21 05:22），无"只改契约未重生成"的漂移信号（contract.spec.ts 也有路径覆盖断言）。
4. **关键行号引用内容核对**：`PaymentCallbackController.java:55/67` 确实是 wechat/tianque 回调 `@PostMapping`；`V2EventConsumerConfiguration.java:125` 确实是 `setAcknowledgeMode(MANUAL)`；`v2-alerts.yml:173` 确实是 `V2DlqNotEmpty`；`application.yml:112` 是 `port: ${V2_SERVER_PORT:8092}`——这四处引用未漂移（漂移的是 pom 引用，见 DC-11）。
5. **FINAL-REPORT 的证据路径**：报告中 17 条 `../2026…/…` 证据引用（含 `20261020-final-gates/`、`20261020-r06-r16-integration/`、`20261022-r14-wave-verification/` 等）**全部存在**（`Test-Path` 17/17 OK）——文档数字过期，但证据路径未断（除 DC-03 的数字矛盾）。
6. **R-13 回调白名单接线**：`k8s-v2/overlays/production/callbacks-ingress.yaml` 与 `verify-deploy.ps1` 的 R-13b 判据存在；`20261022-pre-launch-audit/verify-deploy-production.txt` 明确 FAIL 在"R-13b placeholder / 生产变量缺失"，说明生产配置没有被误判为 PASS（负例有效）。
7. **V2 门禁电池**：读取时串行执行 10 个 `node scripts/v2/check-*.mjs`/`assert-*.mjs` 全部 exit 0（`assert-v2-only`: 2215 文件/hits=0/exempted=23；`check-v2-migrations`: 95 V/95 U/latest V95；`check-metric-emission`: 74/51/22；`check-metrics-contract`: 62/46/45/3；其余见 §5 附录）。
8. **现状测试读数（仅工作区，不代表 CI）**：`server-v2/**/target/surefire-reports` 403 份报告合计 **3249 tests / 0 failures / 0 errors / 0 skipped**（最新 mtime 2026-10-22 05:16）；`IT 源文件 61 个`，与 10-22 并行证据的 61 IT/285 tests 量级一致（是否为同一轮报告无法从 mtime 完全归因，见边界）。

---

## 5. 复现命令与读取时读数（附录）

```bash
# 门禁电池（全部 exit 0；只读）
node scripts/v2/assert-v2-only.mjs
node scripts/v2/check-schema-catalog.mjs
node scripts/v2/check-contract-sync.mjs --json
node scripts/v2/check-sql-shape.mjs
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-baseline-table.mjs
node scripts/v2/check-ledger-intact.mjs
node scripts/v2/check-metric-emission.mjs
node scripts/v2/check-metrics-contract.mjs
node scripts/v2/check-gate-runtime.mjs --json
```

读取时关键输出（原文摘要）：
- `[assert-v2-only] mode=v2-tree files_scanned=2215 hits=0 exempted=23`，exit 0
- `[check-schema-catalog] {"migrations":95,"tables":133,"catalogRows":132,"orphanTables":0...}`，exit 0
- `[check-contract-sync] 通过：A 侧无断链，未登记差异 0；backend=OK shape=OK、B2 无处理器 0 条（上限 0）`；summary `PASS / 313 ops / 253 paths / 94 client files / 335 calls / 289 bound / 10 unresolved`
- `[check-v2-migrations] {"migrations":95,"rollbacks":95,"latest":"V95","ignoredMigrations":0,"ignoredRollbacks":0,"problems":0}`，exit 0
- `[check-metric-emission] 消费面点名 74 个 · 发射面 51 个名字（904 个 src/main java 里有 13 个碰 Micrometer） · 基线登记 31 个已知缺口 · 现读缺口 22 个`，exit 0
- `[check-metrics-contract] 契约条目 62 条（带类型 60）/ 告警引用 Micrometer 28 / Java 注册点 45 / 外源发射 3`，exit 0
- `[check-gate-runtime] gatesChecked=14 gateFiles=32 invokedCount=33`，问题 0，exit 0
- `check-baseline-table`: `§2 表格 7 行 × 9 列与 2026-09-21T03:19:36Z 那份 JSON 逐格一致`，exit 0
- surefire：`403` 报告、`3249 tests / 0 fail / 0 err / 0 skip`（最新 2026-10-22 05:16）
- 引用扫描（只读 node 脚本，针对 35 份现行文档）：`links=113, missing=2`（REALTIME.md、EVIDENCE-POLICY 模板）；`lineRefs=29, broken=1`（OBSERVABILITY 的 pom 路径）；`evidence=84, missing=7`（`V2-EXTERNAL-BLOCKERS` 的 6 个"待执行证据目录"占位 + `V2-EVIDENCE-POLICY` 的 1 个不存在示例）
- 证据路径：FINAL-REPORT 的 17 条相对证据引用 `Test-Path` 全部 OK
- 事件对齐：YAML 36 / Java 36 / 差集 0（独立脚本）

边界与未验证：
1. 本报告未运行 `pnpm test`/`mvn`（并行 WIP 与构建互斥，避免污染/被污染），因此"当前 HEAD 的测试/契约测试实际红绿"未在本报告内复核；只读门禁全绿不等于测试套件绿。
2. 未访问 GitHub Actions 运行记录（无网络/凭据）；"CI 是否真的绿"只能从仓库侧接线与本地证据推断，不能作为外部实测。
3. `audit-evidence/20261022-pre-launch-audit/` 是并行会话（另一 bug-hunt/Lead）正在写的未跟踪证据，引用时仅作交叉核对，不代表本报告执行。
4. 工作区始终有 4 个并行 WIP 的 `JooqSecondhand*` 修改与 20 个未跟踪证据；本报告未触碰它们；HEAD 在审计期间从 `776d0ac4` 推进到 `e5afb383`，文档行号/数字可能随提交继续变化。
5. 本报告只覆盖"文档/契约/发布闸门漂移"面；运行时漏洞、业务逻辑、安全渗透不在本报告范围（对应其他 task）。

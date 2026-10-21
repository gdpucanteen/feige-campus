# 2026-10-20 权威审计整改最终报告（Lead 汇总，2026-10-22 更新）

- 审计依据：`audit-report/report-source.md`（11 单元并行只读审计，基线 HEAD `2962adcd`）
- 当前仓库 HEAD：**以 `git log -1` 为准**（2026-10-22 穷尽 bug hunt 修复后持续推进；本报告不固化短哈希，避免过期）
- 工作树：本会话（R-31~R-35）仓库侧修复均已提交；剩余仅为并行会话的未跟踪证据/在途文件（以 `git status` 为准）

### 并行会话追加提交（历史节点截至 HEAD `3461f5e8`，非本会话提交）

- `ec86f014` chore(audit): 治理固化（env 解除跟踪/历史报告归档/证据规范/AGENTS 修订）→ R-10/R-11/R-23 部分入库
- `24214ba2` fix(deps): R-118 前端 7 键 overrides（audit 87→24）
- `1c827807` fix(deps): R-109/R-118 tomcat 11.0.27 / java-jwt 4.6.2（解除 CVE）
- `cb992ea4` fix(perf): R-56 feed N+1（作者批量取数）
- `1337e3b1` fix(social): R-82 私信敏感词扫描（DM 写路径 422 / 端口未装配 fail-open）
- `9efb1cc8` feat(obs): R-115 死信积压告警 + runbook §2.6（本会话曾复核并恢复其工作树文档竞态）
- `52ecd347` fix(ratelimit): R-114 限流 20 条档位实装 + 压测 429
- `d7aa6342` feat(ci): R-01/R-02 cd-v2.yml 骨架（staging 部署+生产人工审批+release-signoff）
- `3461f5e8` test(ops): R-04 本地 MinIO 备份演练闭环（上传/比对/恢复验证）
- 证据边界：本报告是**仓库内可验证**的整改汇总；staging/生产、真实外部渠道、k8s 集群、HA 中间件、
  人工签核/凭据轮换**未实测或未执行**，一律按 `BLOCKED_EXTERNAL`/未验证登记，不构成发布许可。

## 一、结论

1. **仓库侧可修复的审计缺陷已全部处理并带证据**：安全端点细粒度权限与审计、XFF 信任链、V94 占座泄漏、
   V95 二次退款工单、平台佣金入收入、提现竞态、备份镜像与失败语义、R-07 幽灵键、R-10 env 跟踪、R-11 报告归档、
   R-12 小程序 i18n、R-13 安全三项+运行时、R-16 覆盖率闸、R-17 CI 接线、R-18 版本漂移+防漂移门禁、
   R-22 Maven 互斥、R-24/29/30 文档/CI 卫生；并**新发现并修复 R-31（CI SpotBugs 红，30 个问题/6 模块）、
   R-32（BUG-4 基线绝对路径导致 CI/异路径工作树必然红）、R-33（前端生产依赖 critical 漏洞 + CI 审计缺口）、
   R-34（CD 发布链路依赖/preflight/严格模式/备份配置等发布链路缺陷）、R-35（穷尽 bug hunt 的 P0 公开退款
   资损 + P1 资金重复受理/身份多写事务/私信跨租户/白名单 fail-open/前端竞态等）、R-36（契约下限/blue-green
   前置/文档版本与计数漂移）**。
2. **发布仍为 NO-GO**：P0 中 R-01 部署/审批、R-02 签核、R-03 数据层 HA、R-05 外部能力仍依赖仓库外环境，
   外加 R-04 真实云桶、R-09 凭据轮换、GitHub Actions 提交态绿证据不可在仓库内闭环。
3. **结构性 P2（R-14/R-15）已结案**（行为不变、可回滚）：R-14 五刀——Trade 读/写拆分
   （1219→473 行）、Errand 五簇（1624→618 行）、管理端 Controller 拆分（1276 行→4 控制器、27 端点
   逐字段 diff 空）、Identity（1175→461 行 + 4 新类、public 47=47）；重构后集成泳道
   **61 IT/285 tests/0/0/0**。R-15 三刀+收尾——Pinia session/locale/draft store、token 生命周期、
   chat 迁移、viewer 回填（mini 103 文件/1477 tests）；可选 backlog 见 `P2-STRUCTURAL-DECISIONS.md`。
   R-12 剩余为登记例外与 en/ja 母语文案 backlog（见 `remaining-hardcoded.md`）。

## 二、逐项状态（R-01 ~ R-36）

- **R-01**：构建半截已提交（ci-v2 `v2-image` build+push GHCR）；部署/审批骨架已加（`cd-v2.yml`，默认关闭、
  environment 审批、digest 固定、dry-run 默认 true）——**真实集群 apply/rollout/审批未执行**。
- **R-02**：五角色签核模板/前置证据清单/执行手册已就绪，**签核需人，未代签**。
- **R-03**：HA-1~HA-5 待决矩阵与验收命令已登记（RPO-RTO §3.1 / k8s README），**无任何数据层 HA 证据**。
- **R-04**：镜像构建修复、本地 rclone + `rclone serve s3` S3 协议链路、失败路径语义修复（exit 3 + `upload_state=failed`
  + 不推 last_success）均已实测；**真实云厂商桶/跨区域/WORM/独立恢复凭据未验证**。
- **R-05**：真实支付/通知/OSS/k8s 零实证；closure 复跑严格标记 blocked；执行手册 §5 给出命令与判据。
- **R-06**：隔离副本 + 共享树单元面（3206 tests）+ 共享树集成泳道（61 IT/285 tests/0/0/0）三重证据；
  **GitHub Actions 提交态绿证据仍缺**。
- **R-07**：两 overlay 幽灵键清理（工作树修复，HEAD `ec86f014` 未含；提交时须带上）。
- **R-08**：以当前 HEAD 复跑 closure 并归档；recovery-drill PASS（V95/95、133 表、D1–D4），
  strict-config 因生产变量未注入 FAIL、外部 3 门 blocked——**证据漂移已闭合，release gate 仍 FAIL/BLOCKED**。
- **R-09**：staging 凭据轮换清单/顺序/验证/吊销步骤已成文，**需人工执行**。
- **R-10**：已修复并提交（HEAD `ec86f014`：5 个本地 env/settings 解除跟踪、.gitignore 兜底、CI 门禁接入）。
- **R-11/R-21/R-23/R-24/R-29/R-30**：均已修复（历史报告归档+索引、行号/证据引用纠偏、AGENTS 金额表述、
  契约统计、手册索引/快照、ZAP V2 边界）；R-11/23/部分 R-29 已在 `ec86f014` 提交。
- **R-12**：**已结案**——40 个 .vue 全接入 i18n、页面目录 .ts 零中文、模板段 523→**0**、脚本代码级
  903→**3**（仅 2 条协议正则 + 1 条中文分类数据值，逐条登记）、四语言 1826 键、零债务门禁、mini 全量 1477 tests、
  i18n 8 门禁（参数比对 17412 键）；头像回退亦已迁 key；backlog 仅 en 母语审校/ja 母语翻译；
  平台标题 25/服务层 53 登记例外。
- **R-13**：代码+部署接线+运行时实测通过（空表白名单拒绝启动、播种后启动、回调 403→放行/不命中 403），
  启动失败文案的 id/UUIDv7 缺陷已修；**2026-10-22 补**：k8s 回调专用 Ingress
  `feige-v2-callbacks` + `whitelist-source-range` 占位已接线，`verify-deploy` 新增 R-13b 判据
  （占位/缺注解/全站路径 FAIL，本机正负例验证）；**真实渠道 CIDR 注入、真集群生效与真实客户端 IP 链
  仍需外部执行**，nginx `callback-ip.inc` 仍为 `deny all` 占位。
- **R-14/R-15**：结构性 P2，**已结案（2026-10-22，行为不变）**：R-14 五刀——Trade 读模型+写路径
  （1219→473 行）、Errand 五簇（1624→618 行 + 6 新类、113 成员等价检查 0 差异）、管理端 Controller
  拆分（1276 行→4 控制器、27 端点逐字段 diff 空）、Identity（1175→461 行 + 4 新类、public 47=47）；
  commerce 329/0/0/0、web 912/0/0/0、identity 152/0/0/0、CI/ArchUnit/门禁绿，**重构后集成泳道
  BUILD SUCCESS（61 IT/285 tests/0/0/0）**。R-15 三刀+收尾——Pinia session/locale/draft store、
  token 生命周期/登录登出 session、chat 页迁移、`session.viewer` 由既有 me() 回填（零额外请求）、
  全仓无页面在 store 外直判登录态；mini 103 文件/1477 tests。可选 backlog：R-14 Bean 化/record 迁移窗口、
  R-15 draftStore 第二消费方（待发布预览页）——均已在决策文档登记。
- **R-16**：JaCoCo 集成泳道闸（阈值 0.55=实测 61.45%-6.45pp），正例/负例实跑通过。
- **R-17**：`v2-deploy-check.yml` 每日调度（windows-latest + kustomize 渲染 + .ps1 BOM 解析预检），本机验证通过；
  **首次 GitHub runner 运行未发生**。
- **R-18**：CI 校验镜像对齐运行版本 + `check-monitoring-version-alignment` 防漂移门禁接入 v2-purity；
  runner 拉取/执行未发生。
- **R-19**：核验为陈旧结论（6 条发布门禁指标已有发射点，门禁 74/51/22 exit 0），无需改代码。
- **R-20/R-25**：V59 不可逆删列、字符集/collation 环境检查已写入发布清单 §3.2。
- **R-22**：`mvn-lock.ps1`（目录锁+PID 检测+过期清理）经真实并发场景验证（拒绝 PID 44612）。
- **R-26**：AGENTS 措辞已修订（本地残留可手动清理）；空壳目录删除未执行（工具策略拒绝）。
- **R-27**：admin ECharts manualChunks 拆分（最大 chunk -33.6%、零 chunk-size 警告）；根 env 误导项并入 R-10 处理。
- **R-28**：closure alert-delivery 实跑（替身 sink 断言全绿、真实 IM 未接 → BLOCKED_EXTERNAL）。
- **R-31（新发现）**：CI 静态档 SpotBugs 在 HEAD 为红（30 个 Medium/High，6 模块）→ 代码修复 + 2 处逐类豁免，
  `-Pci verify -DskipTests` 与全量单元测试均 BUILD SUCCESS。
- **R-32（新发现，上线前审查）**：BUG-4 硬编码文案基线存 Windows 绝对路径，换 worktree/CI(ubuntu) 必然红 →
  基线键改仓库相对正斜杠路径并重生成；主工作树与异路径 worktree 双验证 `check-hardcoded-ui-text` /
  `check-frontend-bugs` 均 EXIT=0。证据：`../20261022-bug4-portable-baseline/`。
- **R-33（新发现，上线前审查）**：前端生产依赖 18 漏洞（2 critical/8 high）且 CI 无审计 → `pnpm.overrides`
  修复全部有补丁项，`pnpm audit --prod` **18→1（仅 braces high）**、critical=0；CI 加 critical 审计步骤；
  braces（GHSA-vfj7-8cjw-p6xm，无 patched 版本，构建链）登记跟踪；依赖覆盖后 mini 1477 tests/双向构建全绿。
  证据：`../20261022-security-audit/`。
- **R-34（穷尽 bug hunt，发布链路）**：CD-V2 preflight 缺 pnpm 依赖（启用即挂）、k8s 自动发布无严格模式、
  `BACKUP_INTERVAL_SECONDS` 死旋钮/backup 双层循环/README rclone 过期、nginx/k8s/verify-deploy 旧键旧注释、
  `v2-image` 门禁依赖不足、本地 audit 阈值与 CI 不一致 → 已修；staging verify PASS，production 严格模式
  仅剩外部占位（CIDR/凭据）FAIL。证据：`../20261022-bug-hunt/fixes/data-config-P1.md`。
- **R-35（穷尽 bug hunt，五面只读）**：P0 公开退款可退已放款担保单 → 公开退款拒绝担保型支付；P1 修复
  担保支付重复受理竞态（V96 + 409 + 真库并发 8/8）、身份高风险多写事务化（identity 162 tests）、私信
  跨租户写、Admin IP 白名单 fail-open/删最后一条、前端正文抽屉竞态与 postMessage origin、契约覆盖下限
  110→289。证据：`../20261022-bug-hunt/`（security/backend/frontend/data-config/docs-contract + fixes/）。
  未修项（admin 资金 MFA、viewScope 写、WS 帧复验、PII reveal、契约豁免、证据 7 天、blue-green 切换编排）
  见各报告，仍属发布前/后续窗口。
- **R-36（穷尽 bug hunt，文档/契约/发布闸门）**：契约覆盖下限 110→289（防丢 179 条路由假绿）；
  cd-v2 production 增加人工 blue-green 切换前置；FINAL/台账过期 HEAD/测试数/键数/状态矛盾修正；
  契约 README 错误码 91→92/事件 28→36、mini AGENTS Taro 4.2→4.3/21→15 页/i18n 现状、CHECKLIST
  门禁 8→14/迁移 95→96/E 段 6→3。保留：24 条契约豁免、证据 7 天规则、blue-green 全自动编排。
  证据：`../20261022-bug-hunt/fixes/docs-contract-P1.md`。

## 三、最终验证读数（2026-10-20 15:00 前后，HEAD `ec86f014` + 工作树）

| 检查 | 结果 | 证据 |
|---|---|---|
| V2 门禁电池（14 道，含新增监控版本门禁） | **14/14 EXIT=0** | `../20261020-final-gates/gates-battery-20261020-150020.log` |
| `verify-deploy.ps1 -Environment staging` | **PASS 62 / FAIL 0 / INFO 1** | `../20261020-final-gates/verify-deploy-staging-20261020-150020.log` |
| 共享树单元测试 `mvn -B -ntp test` | **BUILD SUCCESS**（1:39） | `../20261020-spotbugs-ci-fixes/mvn-unit-tests-final.log` |
| 共享树 CI 静态档 `-Pci verify -DskipTests` | 曾在 HEAD `ec86f014` 为 BUILD SUCCESS；HEAD `3461f5e8`（并行提交后）首跑发现 1 个新 SpotBugs（`JooqAuthorQueryAdapter` 死值）→ 修复后 **BUILD SUCCESS**（12 模块，1:26） | `../20261020-final-verification-head-3461f5e8/README.md` |
| 当前 HEAD 全量单元测试 | **BUILD SUCCESS**（1:40，全模块） | `../20261020-final-verification-head-3461f5e8/mvn-unit-tests-after-fix.log` |
| 共享树集成泳道 `-Pintegration clean test` | **BUILD SUCCESS**（21:01；61 IT/285 tests/0/0/0） | `../20261020-shared-tree-integration/README.md` |
| 隔离副本集成泳道 | **BUILD SUCCESS**（61 IT/284 tests/0/0/0；assert EXIT=0） | `../20261020-r06-r16-integration/README.md` |
| R-14/R-15 结构重构后集成泳道（HEAD `33e6eeeb` + 重构工作树） | **BUILD SUCCESS**（23:44；61 IT/285 tests/0/0/0；assert-surefire EXIT=0） | `../20261022-r14-wave-verification/` |
| closure 复跑 | recovery PASS / contract PASS / metric PASS；strict-config+外部 blocked | `../closure/20261020-r08-rerun/README.md` |
| 限流/XFF 真进程 E2E | **2/2 绿**（429 + 伪造 XFF 不能换桶） | `../20261020-rate-limit-xff-runtime/README.md` |
| R-04 备份镜像/S3/失败路径 | 成功/失败/未配置三路径 0/3/3 + `ok/failed/skipped` | `../20261020-r04-backup-image/`、`../20261020-r04-object-storage/`、`../20261020-r04-failure-path/` |
| R-13 安全运行时 | 空表拒绝启动/播种后启动/回调 403→放行 | `../20261020-r13-runtime/README.md` |
| 小程序 i18n | 1826 键；mini 1477 tests（历史时点）；i18n 8 门禁绿 | `apps/mini-program/src/v2/i18n/remaining-hardcoded.md` |

### 2026-10-22 穷尽 bug hunt 后复跑读数（本会话最终）

| 检查 | 结果 | 证据 |
|---|---|---|
| V2 门禁电池（14 道） | **14/14 EXIT=0** | `../20261022-bug-hunt/logs/gates-final-*.log` |
| `verify-deploy -Environment staging` | **PASS 62 / FAIL 0 / INFO 1** | `../20261022-bug-hunt/logs/verify-deploy-staging-final-*.log` |
| 全后端单元测试（12 模块） | **BUILD SUCCESS** | `../20261022-bug-hunt/logs/backend-unit-all.log` |
| 后端 CI 静态档 `-Pci verify -DskipTests` | **BUILD SUCCESS，SpotBugs BugInstance 0** | `../20261022-bug-hunt/logs/backend-ci-verify.log` |
| 干净全量集成泳道 `-Pintegration clean test` | **BUILD SUCCESS**（20:34；61 IT / 288 tests / 0/0/0；`assert-surefire` EXIT=0） | `../20261022-bug-hunt/logs/mvn-integration-clean-rerun.log`、`assert-surefire-integration-clean.log` |
| admin 单测 | **72 files / 1092 tests 全绿** | `../20261022-bug-hunt/logs/admin-vitest-final.log` |
| mini 单测 | **104 files / 1482 tests 全绿** | `../20261022-bug-hunt/logs/mini-vitest-final.log` |
| 生产依赖审计 | `--audit-level=critical` **exit 0**（残留 1 个无补丁 braces high 已登记） | `../20261022-security-audit/` |
| 契约覆盖 | 前端在调 **289/289**（下限 289） | `check-contract-sync` 现读 |
| 迁移 | **96 V / 96 U**，连续/回滚一对一 | `check-v2-migrations` 现读 |

> 首轮全量 integration 与**外部并行 Maven**（另一会话 `-Pintegration test -pl feige-bootstrap -am`，PID 3144，
> 违反 R-22）重叠：`V2ConcurrencyGuardIT` 在 Hikari 池饱和下 9/100 注册请求 500（超时），记为**并行构建导致的
> 假红窗口**；该进程结束后定向复跑 **7/7 全绿**（`V2ConcurrencyGuardIT-rerun3.log`），随后干净全量 integration
> **BUILD SUCCESS**。不需要修改产品代码；但 R-22 的"启动时检查一次"仍会漏掉"运行中才启动的并发 Maven"，
> 多会话并发时须由调度方保证。

## 四、仍不可闭环（必须保留在发布阻断清单）

1. **环境/凭据类**：目标 k8s 集群与 kubeconfig、GitHub Environments required reviewers、staging 真支付凭据与
   回调公网 URL、真实 S3/OSS 桶、托管 HA 中间件（MySQL/Redis/RabbitMQ/ES）、真实 IM/告警送达。
2. **人工类**：R-02 五角色签核、R-09 凭据轮换与旧值吊销、R-03 "接受单点或补 HA"的书面决策。
3. **仓库外证据类**：GitHub Actions 提交态全绿、runner 首次 v2-image/cd-v2/监控镜像拉取、生产 HA/回滚演练。
4. **已登记可选 backlog**：R-14 Bean 化/record 迁移窗口/逐簇回放、R-15 draftStore 第二消费方、
   R-12 登记例外与 en/ja 母语文案、R-13 真实回调 CIDR/真集群 ingress 生效（清单与 R-13b 判据已就绪）、
   R-18 runner 实测、R-26 本地空壳残留。
5. **提交动作**：本会话的结构性改动（R-14/R-15 五刀/三刀+收尾）已提交（HEAD `0aa05e5f` 之后见 git log）；
   工作树只剩**另一并行 AI 的未跟踪上线前审查证据**（`audit-evidence/20261022-pre-launch-audit/` 等，未触碰）。
   GitHub Actions 提交态绿证据仍需真实 runner 跑后归档（工作区/本地绿 ≠ 提交态绿）。

## 五、复现入口

```bash
# 门禁（14 道）
cd C:\Users\Admin\Desktop\feige-campus
for f in assert-v2-only check-schema-catalog check-contract-sync check-v2-migrations \
         check-baseline-table check-ledger-intact check-metric-emission check-metrics-contract \
         check-gate-runtime check-env-tracking check-monitoring-version-alignment; do
  node scripts/v2/$f.mjs >/dev/null || echo "FAIL $f"
done

# 后端（共享树，经互斥锁）
pwsh -File scripts/v2/mvn-lock.ps1 -B -ntp test
pwsh -File scripts/v2/mvn-lock.ps1 -B -ntp -Pci verify -DskipTests
pwsh -File scripts/v2/mvn-lock.ps1 -B -ntp -Pintegration clean test
node scripts/v2/assert-surefire-ran.mjs --only=feige-bootstrap --require-suffix=IT \
  --min-suffix=30 --require-each=IT --min-tests=150 --max-skipped=0

# 部署清单
pwsh -File scripts/v2/verify-deploy.ps1 -Environment staging
```

**最终声明**：仓库内可修复项已完成并附证据；**当前不满足生产放行条件**，外部/人工项按
`docs/operations/V2-EXTERNAL-BLOCKERS.md` 执行并回填台账后才能改变结论。不得用本报告的"绿"替代 staging/生产证据。

## 十、最终裁定（2026-10-20 16:45，目标第 10/10 轮）

**目标状态：BLOCKED（外部环境/人工依赖不可用），不是 COMPLETE。**

1. **仓库侧可修复项已完成并验证**：
   - 14 道 V2 门禁 **14/14 EXIT=0**（20:30 复跑：`../20261020-final-gates/gates-battery-20261020-203042.log`）；
   - `verify-deploy staging` **PASS 62 / FAIL 0 / INFO 1**；
   - HEAD `3461f5e8` + 工作树：`-Pci verify -DskipTests` **BUILD SUCCESS**（12 模块）、`mvn test` **BUILD SUCCESS**；
   - 集成：共享树 61 IT/285 tests/0/0/0；隔离副本 61 IT/284 tests/0/0/0；
   - R-04：镜像/S3 协议/失败语义/自动回归/失败检测提速全部有实测证据。
2. **阻断条件（跨 10 轮持续存在，且均不在仓库内可闭环）**：
   - 无目标 Kubernetes 集群、kubeconfig、GitHub Environments required reviewers → R-01 部署/审批无法执行；
   - 无 staging 真实支付商户凭据/回调公网 URL、真实 IM webhook、对象存储桶 → R-05/R-09/R-04 真实外部链路无法验证；
   - 无托管 HA 中间件（MySQL/Redis/RabbitMQ/ES）→ R-03 数据层 HA 无证据；
   - 五角色发布签核、staging 凭据轮换与旧值吊销必须由人执行 → R-02/R-09；
   - GitHub Actions 提交态绿证据只能在真实 runner 产生；
   - 工作树剩余改动仅为并行会话的未跟踪证据/在途文件（以 `git status` 为准）；本会话仓库侧修复均已提交。
3. **解除阻断方式**：按 `docs/operations/V2-EXTERNAL-BLOCKERS.md` 逐项执行（每项含精确命令/验收判据/证据归档/台账回填），
   执行完成后把证据放入 `audit-evidence/` 并更新本报告与 `README.md` 对应行；在此之前发布材料必须保持
   `BLOCKED_EXTERNAL` 口径，不得宣称生产就绪。
4. **后续分批项（已登记）**：R-14/R-15 已结案，剩余为可选规范化 backlog（方案/验收门见 `P2-STRUCTURAL-DECISIONS.md`）、
   R-12 登记例外（3 条协议/数据 + 平台 `.config.ts` 25 + 非页面 `.ts` 53）与 en/ja 母语文案 backlog。

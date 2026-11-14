# W3-D 门禁实跑复核（wave3，未参与 wave1）

> 范围：AGENTS.md 列出的 11 条 V2 门禁真跑 + 孤儿门禁差集 + CI 工作流现状
> 基准：工作树现状（git HEAD cc65c494c + 未提交改动）；时间 2026-11-09；本机 Windows / PowerShell
> 方法：每条命令真跑、记录真实退出码；不连 DB、不起后端、不跑 mvn test、不装依赖
> 旧结论复核对象：wave1 W1-12「11 个门禁 9/11 过、check-contract-sync 红、check-ui-tokens 是孤儿门禁」

## 1. 11 条 AGENTS.md 门禁真跑结果

| # | 脚本 | 命令 | 退出码 | 输出摘要 | 判定 |
|---|------|------|--------|----------|------|
| 1 | assert-v2-only.mjs | `node scripts/v2/assert-v2-only.mjs` | 0 | `mode=v2-tree files_scanned=2944 hits=0 exempted=23` 通过 | 绿 |
| 2 | assert-v2-only.mjs | `node scripts/v2/assert-v2-only.mjs --selftest` | 0 | 26 项断言（坏样本 12 + 干净对照 11 + 规则覆盖 1 + 豁免面 1）全 OK | 绿 |
| 3 | check-schema-catalog.mjs | `node scripts/v2/check-schema-catalog.mjs` | 0 | migrations=161 tables=165 catalogRows=164 orphanTables=0 tenantOwned=118 global=34 userOwned=11 readModel=1 appendOnly=27 problems=0 | 绿 |
| 4 | check-contract-sync.mjs | `node scripts/v2/check-contract-sync.mjs` | 0 | 契约 478 操作/394 路径；A 前端 154 文件 531 调用点绑 470；B 后端 111 Controller 478 @*Mapping 已比对、470/470 已实现；B2 无处理器 0 条；C 线格式 0；D 172/174（2 条显式回调豁免）；E 漂移 0/0；F 64/64；G 68/70（2 条登记缺口）；H 103/106 过闸；**未登记差异 0** | **绿（旧结论红被推翻）** |
| 5 | check-v2-migrations.mjs | `node scripts/v2/check-v2-migrations.mjs` | 0 | 工作树 V1..V161 连续、rollbacks=161 一对一、无 BOM；HEAD 链 V1..V159 连续、chainProblems=0 | 绿 |
| 6 | check-baseline-table.mjs | `node scripts/v2/check-baseline-table.mjs` | 0 | §2 表格 7 行×9 列与 2026-09-21T03:19:36Z JSON 逐格一致 | 绿 |
| 7 | check-ledger-intact.mjs | `node scripts/v2/check-ledger-intact.mjs` | 0 | HANDOFF-2026-09-19.md R1=11910/R2=115/R3=560 全 100%；EXECUTION-STATUS.md R1=1456/R2=39 全 100%；判了 2 文件上膛 R0/R1/R2 无"少了" | 绿 |
| 8 | check-docs-index.mjs | `node scripts/v2/check-docs-index.mjs` | 0 | docs/ 下 136 份 .md 全部被 docs/README.md 登记 | 绿 |
| 9 | check-metric-emission.mjs | `node scripts/v2/check-metric-emission.mjs` | 0 | 消费面 76 名/发射面 75 名/基线登记 0/现读缺口 0；44 条告警规则逐条核过；看板 11 面板 0 空白指标；R10/R11/R12/R13/R14/R8 全过 | 绿 |
| 10 | check-metrics-contract.mjs | `node scripts/v2/check-metrics-contract.mjs` | 0 | 契约 70 条（带类型 68）/告警引用 31/Java 注册 69/外源 3 条；被告警引用但未注册 0；比率类 6 条两端均注册；关写入口 7 条 ↔ k8s 7 条对账；PASS | 绿 |
| 11 | check-gate-runtime.mjs | `node scripts/v2/check-gate-runtime.mjs --json` | **1** | gatesChecked=18 invokedCount=39；**problems 2 条，全部指向同一文件**：①G2 `scripts/v2/check-page-skin-coverage.mjs` 形似门禁却无任何 CI 作业调用、也没写 MANUAL_ONLY_WITH_REASON；②G3 同文件是 check-* 前缀门禁却不解析 --selftest（带上等于不带） | **红** |

**合计：绿 10 / 红 1。**

## 2. 红项定位（check-gate-runtime.mjs --json 退出 1）

两条 problem 都指向同一个文件 `scripts/v2/check-page-skin-coverage.mjs`：

- **G2 孤儿门禁**：`GATE_PATTERN = /^(check|assert|verify)-[a-z0-9-]*\.mjs$/`（check-gate-runtime.mjs:33），扫 `scripts/v2/` 下所有 .mjs；`ci-v2.yml` 里没有任何 step 调用它；`MANUAL_ONLY_WITH_REASON`（check-gate-runtime.mjs:44-49）也没收它。
- **G3 无真自证**：源码 grep `--selftest` / `--self-test` 均为 0 命中；check-gate-runtime.mjs:212 的判别式 `/(?:process\.argv|\bargv\b|\bargs\b|\bflags\b|\boptions\b)[\s\S]{0,160}--self(?:test|-test)\b/` 不命中。

**不是契约外端点问题**。本轮 check-contract-sync.mjs 实跑退出 0、B2 无处理器 0 条、未登记差异 0，与 wave1 记的"红"不符——见 §5 旧结论复核。

## 3. 孤儿门禁差集（我自己重算，不只信门禁自报）

### 3.1 扫描面

- `scripts/v2/` 下形如 `check-*/assert-*/verify-*.mjs` 的门禁（非 .spec.mjs）共 **17 个**：
  assert-surefire-ran、assert-v2-only、check-baseline-table、check-committed-tree-imports、check-contract-sync、check-docs-index、check-env-tracking、check-gate-runtime、check-ledger-intact、check-metric-emission、check-metrics-contract、check-monitoring-version-alignment、**check-page-skin-coverage**、check-schema-catalog、check-sql-shape、check-ui-tokens、check-v2-migrations。
- `.github/workflows/ci-v2.yml` 中被 step `run: node ...` 调用的门禁（check-gate-runtime 口径，它只看这一个 workflow）共 **16 个**，除 check-page-skin-coverage 外全部在册。

### 3.2 差集结果

| 差集 | 数量 | 文件名 |
|------|------|--------|
| 真孤儿（ci-v2.yml 不调 + 不在 MANUAL_ONLY_WITH_REASON） | **1** | `scripts/v2/check-page-skin-coverage.mjs` |
| 跨所有 6 个 workflow grep 也无人调用 | 1 | 同上（`Select-String check-page-skin-coverage .github\workflows\*.yml` 零命中） |

### 3.3 每个门禁 --selftest 支持情况（实读源码 grep，两种拼法都查）

| 门禁 | --selftest | --self-test | CI 是否真跑自证 |
|------|-----------|-------------|------------------|
| assert-surefire-ran | 是 | 是 | 是（ci-v2.yml:128 `--self-test`） |
| assert-v2-only | 是 | — | 是（ci-v2.yml:74） |
| check-baseline-table | 是 | 是 | 是（ci-v2.yml:109） |
| check-committed-tree-imports | 是 | — | 是（ci-v2.yml:153） |
| check-contract-sync | 是 | 是 | 是（ci-v2.yml:89） |
| check-docs-index | 是 | — | 是（ci-v2.yml:121） |
| check-env-tracking | 是 | — | 是（ci-v2.yml:81） |
| check-gate-runtime | 是 | — | 是（ci-v2.yml:105） |
| check-ledger-intact | — | 是 | 是（ci-v2.yml:115 `--self-test`） |
| check-metric-emission | — | 是 | 是（ci-v2.yml:157 `--self-test`） |
| check-metrics-contract | 是 | — | 是（ci-v2.yml:223） |
| check-monitoring-version-alignment | 是 | — | 是（ci-v2.yml:210） |
| **check-page-skin-coverage** | **否** | **否** | **否（也无人调）** |
| check-schema-catalog | 是 | — | 是（ci-v2.yml:85） |
| check-sql-shape | — | 是 | 是（ci-v2.yml:95 `--self-test`） |
| check-ui-tokens | 是 | — | 是（ci-v2.yml:126） |
| check-v2-migrations | — | 是 | 是（ci-v2.yml:99 `--self-test`） |

注：17 个门禁用两种拼法（`--selftest` / `--self-test`）grep 源码，仅 check-page-skin-coverage 两者皆无。其余 16 个都被 ci-v2.yml 真跑一次自证。

## 4. CI 工作流现状（6 个文件逐个看）

| 文件 | 触发 | fail-closed 形状 | 是否引用 V1 已删路径 | 备注 |
|------|------|------------------|----------------------|------|
| ci-v2.yml | push(main + codex/v2-foundation + codex/lowcode-platform-foundation，paths 限定) + PR(paths) + workflow_dispatch | 是：7 个 job 串联（v2-purity / v2-backend-unit / v2-backend-integration / v2-image / v2-dependency-check / v2-frontend / evidence）；门禁红即挂；evidence job `if: always()` 只归档不通过门禁 | **否**：grep 命中的 docker/k8s 字样全部是 `docker-v2/`、`k8s-v2/`、`docker/setup-buildx-action@v3` 这类 V2 路径或官方 Action，无 `docker/`、`k8s/`、`scripts/blue-green-*`、根 `docker-compose*.yml` 引用 | v2-image `if: push && ref==main`；v2-backend-integration `runs-on: [self-hosted, linux, docker]` 需真 runner |
| cd-v2.yml | 仅 workflow_dispatch（environment/image/image_digest/dry_run 四个 input） | 是：preflight job 跑 6 条静态门禁；deploy job `if: vars.V2_DEPLOY_ENABLED == 'true'` 默认关闭；production 还要求 `V2_PRODUCTION_SWITCH_APPROVED == 'true'`；缺 secret 即 throw | **否**：引用 `k8s-v2/overlays/staging`、`k8s-v2/overlays/production`、`scripts/v2/verify-deploy.ps1`、`scripts/v2/blue-green-deploy.ps1`（人工台本，已在 MANUAL_ONLY_WITH_REASON） | 文件头自述「从未在 GitHub runner 上真实执行过」「无目标集群/kubeconfig/Environments」——属于骨架，不是已验证部署能力 |
| ci.yml | 仅 workflow_dispatch | 是：唯一 step `echo "::error::...Use CI-V2..." && exit 1`，被触发即红 | 否 | 名字叫 CI 但已 retired，fail-closed 形状正确（不接 push/PR，避免误跑） |
| e2e.yml | PR(paths: apps/admin/**) + workflow_dispatch | 是：`pnpm install --frozen-lockfile` → `pnpm --filter @feige/admin build` → playwright install → `pnpm --filter @feige/admin e2e`；任一步失败即挂 | 否：只引 `apps/admin/` | 只覆盖 admin 端，不覆盖小程序；timeout 30min |
| v2-deploy-check.yml | schedule(cron `0 2 * * *` UTC) + workflow_dispatch | 是：Windows runner 跑 `scripts/v2/verify-deploy.ps1 -Environment staging`；先做 .ps1 解析预检（ParseFile 有错即 throw）；verify-deploy 非零即挂 | 否：引 `k8s-v2/overlays/staging`、`docker-v2/docker-compose.yml`、`scripts/v2/verify-deploy.ps1` | 文件头自述「观察期：连续 3 次每日调度绿后再评估是否升级为 PR 阻塞」——目前不阻塞 PR |
| zap-scan.yml | schedule(cron `0 18 * * *` UTC) + workflow_dispatch {} | **否（显式豁免）**：文件头注释 R-30 自述「扫描失败不作为 CI 硬门禁（保持 workflow 不中断、报告照常归档）」「绿/红都不构成发布通过证据」 | 否：无 V1 路径 | 依赖 secret `ZAP_TARGET_URL`；未配 secret 时该 workflow 实际行为未在本轮验证（未起 GitHub runner） |

### 4.1 V1 路径引用专项 grep

`Select-String .github\workflows\*.yml -Pattern '(^|\s)(docker|k8s|scripts/blue-green|docker-compose|cd\.yml|ci-k8s\.yml)(\s|/|:|$)'` 命中行全部是注释或 V2 路径（`docker-v2/monitoring`、`k8s-v2/...`、`docker/setup-buildx-action@v3` 官方 Action），**没有任何 step 引用已删的 V1 目录**（`docker/`、`k8s/`、根 `docker-compose*.yml`、`scripts/blue-green-*.sh`、`cd.yml`、`ci-k8s.yml`）。

## 5. 旧结论复核（wave1 W1-12 三条）

| wave1 旧结论 | 本轮实跑 | 判定 |
|--------------|----------|------|
| 「11 个 V2 门禁通过 9/11」 | 实跑 **10 绿 / 1 红**（红的是 check-gate-runtime 自报 check-page-skin-coverage 孤儿） | **旧结论被推翻**：通过率 10/11 而非 9/11 |
| 「check-contract-sync 红」 | 实跑退出 0，输出「通过：A 侧无断链，未登记差异 0；backend=OK shape=OK、B2 无处理器 0 条」 | **旧结论被推翻**：本轮绿。可能 wave1 跑在更早的工作树状态，或把输出里的"未解析 10 处 / D 未对账 2 条 / E 判不了 514 处"误读为红——这些都是带豁免说明的在册项，不是失败 |
| 「check-ui-tokens 是孤儿门禁」 | 实跑退出 0（93 个样式文件、裸 hex 未超基线）；ci-v2.yml:124 `run: node scripts/v2/check-ui-tokens.mjs`、:126 `... --selftest` 真调用 | **旧结论被推翻**：已接入 ci-v2 的 v2-purity job 并跑自证。真孤儿是 check-page-skin-coverage |

## 6. 本次审不出结论的问题

- CI 真实绿灯率：本轮只在本机跑静态门禁，未起 GitHub Actions runner，无法验证 v2-backend-integration（self-hosted docker runner）、v2-image（GHCR push）、v2-dependency-check（NVD_API_KEY）、e2e（playwright）、zap-scan（外部 staging）在真实 runner 上是否真的绿。这些归 C 类。
- check-page-skin-coverage.mjs 内容本身是否有判别力：本轮只读了它"没有 --selftest、无人调用"这一事实，未逐行审它的判据本身是否正确（那是 L1 逐行切片的事）。
- check-contract-sync 为什么 wave1 红而本轮绿：未回 git 历史比对 wave1 跑时的工作树 SHA（本任务只读、不做 git 写，但 git log 未跑；如需可后续补 `git log --oneline -5 -- scripts/v2/check-contract-sync.mjs packages/api-contract/openapi.yaml`）。

## 7. 自检

- 11 条门禁每条都贴了真实命令与退出码；check-gate-runtime 红的两条 problem 原文照抄自 `--json` 输出。
- 孤儿差集用两套方法交叉验证：①check-gate-runtime.mjs 自报；②我自己 `Select-String` 扫全部 6 个 workflow。两者一致指向 check-page-skin-coverage.mjs。
- --selftest 支持情况用两种拼法（`--selftest` / `--self-test`）grep 源码，避免把 ci-v2.yml 里 `--self-test` 带连字符的调用误判为"不支持"。
- 未修改任何业务文件、未跑 git 写操作、未装依赖；唯一写操作是本文件与 findings.csv。

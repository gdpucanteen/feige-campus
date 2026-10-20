# R-10 / R-22 整改证据（2026-10-20）

依据：`audit-report/report-source.md` 风险登记表 R-10（env 文件「已跟踪 vs .gitignore 忽略」矛盾）
与 R-22（本机并发 Maven 互踩），以及 `audit-report/deepdive/01-仓库卫生-深挖.md`、
`audit-report/deepdive/06-测试与集成-深挖.md` 的修复方案。

**证据边界（必须同时读）**：本目录是**本地工作区**的静态门禁与脚本行为读数，
不是 staging/生产可用性证据。真实支付/通知/OSS/集群/HA 仍未验证（见 R-05/R-03）。
工作区绿 ≠ 提交态绿：HEAD 之后的改动尚未提交。

## 1. R-10：本地 env/settings 解除跟踪 + 防回潮门禁

### 改动

- `git rm --cached .env.development .env.production .mvn-settings-local.xml`
  与 `git rm --cached apps/admin/.env.production`（**只解除跟踪，本地文件保留**）。
  `apps/admin/.env.production` 是 2026-09-21 全量扫描已登记、R-10 清单漏列的同类文件，
  本次一并解除；生产 Sentry DSN 由 `apps/admin/.env.example` 模板复制，本文件内容为空占位。
- `.gitignore`：保留原有三条精确规则，追加兜底 `**/.env`、`**/.env.local`、`.mvn-lock/`。
- 新增 `scripts/v2/check-env-tracking.mjs`：只读 `git ls-files`，拒绝被跟踪的
  `.env` / `.env.<后缀>` / `.mvn-settings-local.xml`，放行 `*.example/*.sample/*.template`。
  带 `--selftest`（11 项断言，覆盖模板/嵌套/本地三态）。
- `scripts/v2/check-gate-runtime.mjs`：把该门禁登记为 `MANUAL_ONLY_WITH_REASON`
  （判定对象是开发者本机 git index；CI 干净检出只能看到提交态），待 ci-v2 步骤负载
  改造后再排期接入 CI。

### 实测

| 命令 | 结果 |
|---|---|
| `git rm --cached`（5 个文件） | 成功；工作区文件仍在（`Test-Path` 全 True） |
| `git ls-files` 过滤 env/settings | 仅剩 `apps/admin/.env.example`、`docker-v2/.env.example` 两个模板 |
| `node scripts/v2/check-env-tracking.mjs` | exit 0：git index 无本地 env/settings |
| `node scripts/v2/check-env-tracking.mjs --selftest` | exit 0：11 项断言通过 |
| `node scripts/v2/check-gate-runtime.mjs --json` | exit 0：`problems: []` |

原始输出：`env-gate-run-20261020-065813.log`、`env-gate-selftest-20261020-065813.log`、
`gate-runtime-rerun-20261020-065813.json`、`git-status-20261020-065813.txt`。

## 2. R-22：Maven 工作树互斥包装器

### 改动

- 新增 `scripts/v2/mvn-lock.ps1`（UTF-8 with BOM，已按 `scripts/v2/README.md` 编码约束验证
  前三字节 `EF BB BF`）：
  1. 启动前扫描其它 java Maven 进程（覆盖不经包装器直接跑的 mvn）；
  2. `server-v2/.mvn-lock` 目录锁（原子创建，锁内记 PID + UTC 开始时间）；
  3. 持锁进程消失自动清理过期锁；
  4. 退出码透传 mvn；`-Status` 只读诊断。
- `.gitignore` 增加 `.mvn-lock/`；`scripts/v2/README.md` 增加使用说明。

### 实测

| 命令 | 结果 |
|---|---|
| UTF-8 BOM 校验 | 前三字节 `EF BB BF` |
| `mvn-lock.ps1 -Status`（当时另一会话的 `mvn -Psecurity verify` 正在跑） | exit 0，输出 `运行中的 Maven 进程: PID=3952` |
| `mvn-lock.ps1 -B -ntp -version`（期望被拒绝） | 非 0，输出「拒绝并发 Maven：检测到运行中的 Maven 进程 (PID=3952)」 |

原始输出：`mvn-lock-status-20261020-065813.log`、`mvn-lock-refusal-20261020-065813.log`、
`mvn-lock-bom-20261020-065813.txt`。

## 3. 门禁复跑（12 道，含新门禁）

`gates-battery-rerun-20261020-065813.log`：**12/12 EXIT=0**
（assert-v2-only / --selftest、check-schema-catalog、check-contract-sync、
check-v2-migrations、check-baseline-table、check-ledger-intact、check-metric-emission、
check-metrics-contract、check-gate-runtime --json、check-env-tracking / --selftest）。

另：`verify-deploy.ps1 -Environment staging` → **PASS 61 / FAIL 0 / INFO 1**
（清单层门禁；运行时证据仍需 staging 演练补交）。原始输出：
`verify-deploy-staging-20261020-065813.log`。

## 4. 未完成 / 边界

- CI 尚未调用 `check-env-tracking.mjs`（`ci-v2.yml` 正被另一并发会话改造；已登记 manual-only 理由）。
- 本机 Maven 互斥只覆盖"经过包装器/在本机检测到 java 进程"的路径；CI 侧互斥由 workflow
  `concurrency` 负责（既有）。第三方工具直接起 mvn 且不复用本包装器时仍可能互踩，需团队 SOP。
- 本次没有删除任何本地 env 文件，也没有提交任何 git 变更；暂存区里可见两条 `git rm --cached`
  的删除记录，最终由仓库所有者统一提交。

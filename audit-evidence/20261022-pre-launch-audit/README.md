# 2026-10-22 上线前权威审查 · 证据包

- 被审提交：`33e6eeeb82903989aadb08f7b7960631b7653ae2`（审计开始时的 HEAD 为 `32de7845`，审查期间并行会话推进；本证据包统一钉 `33e6eeeb`）
- 基线漂移：审计收尾时 HEAD 已到 `11d014e0`（跨校二手读投影修复），主工作树另有 `V97/U97__seed_platform_revenue_account.sql`、`V98__errand_config_fee_bounds_and_schedule.sql`、`PlatformRevenueSeedIT` 等未提交改动；都未纳入本证据包读数。V97 播的是 `PLATFORM_REVENUE`，不是 P0-A 缺的 `USER_WALLET/ASSET` 平台现金户。
- 审计工作树：`C:\Users\Admin\Desktop\feige-audit-33e6eeeb`（detached worktree，`git status` 为 0）
- 主工作树：`C:\Users\Admin\Desktop\feige-campus`，当时含并行会话未提交的 R-14/R-15 改动；**本证据包不把 WIP 当作发布内容**
- 工具链：Java 21.0.11 / Maven 3.9.16 / Node 22.23.3 / pnpm 10.0.0 / Docker 29.8.0
- 审查方式：只读代码 + 现跑门禁/测试 + 静态清单对账；未修改业务代码，未 apply 任何集群，未调用真实支付/微信/对象存储

## 命令与结果索引

| 证据文件 | 命令 | 结果 |
|---|---|---|
| `gates-20261022.txt` | `bash run-gates.sh` | 26 条 exit 0；`prove-alert-delivery` 当时 exit 2（Docker 未启动） |
| `alert-delivery-20261022.txt` | `node scripts/v2/prove-alert-delivery.mjs` | exit 0；路由/抑制/本地 sink 实测通过；manifest 仍为 `BLOCKED_EXTERNAL_DEPENDENCY`（未接真实 IM/SMS/Email） |
| `backend-unit-33e6eeeb.log` | `mvn -B -ntp test`（干净工作树） | BUILD SUCCESS；3218 tests / 0 failures / 0 errors / 0 skipped；397 份 surefire 报告 |
| `backend-it-critical-33e6eeeb.log` | `mvn -B -ntp -Pintegration test -Dtest=V2SchemaInstallIT,MoneyTransactionAtomicityIT,ConcurrentSettlementIT,PaymentBizRefIT` | 测试 15/15 通过；**BUILD FAILURE 仅因 JaCoCo 对子集强制执行覆盖率下限**（不是测试失败） |
| `backend-it-full-33e6eeeb.log` | `mvn -B -ntp -Pintegration test`（全量） | **BUILD SUCCESS；570 tests / 0 failures / 0 errors / 0 skipped**；JaCoCo 覆盖率下限通过 |
| `coverage-mini-33e6eeeb.log` / `coverage-admin-33e6eeeb.log` | `vitest run --coverage`（LF 归一化 / 30s 超时） | 小程序 1469/1469，Stmts 87.34 / Branch 80.98 / Funcs 80.74 / Lines 90.01（通过）；后台 1085/1085，78.59 / 70.77 / 70.54 / 82.84（通过） |
| `test-api-contract-33e6eeeb.log` / `test-api-core-33e6eeeb.log` / `test-i18n-33e6eeeb.log` / `test-ui-33e6eeeb.log` | 各 package `pnpm test` | api-contract 183/183；api-core 98.52/96.96/100/98.21；i18n 8 道门禁通过；**ui 50/50 测试通过但 Branch 92.72% < 93%，exit 1** |
| `eslint-mini-33e6eeeb.txt` / `eslint-admin-33e6eeeb.txt` | `eslint . --max-warnings=0` | 均 exit 0 |
| `spotbugs-full-33e6eeeb.log` | `mvn -B -ntp -Pci verify -DskipTests`（全 reactor） | BUILD SUCCESS；各模块 `BugInstance size is 0` |
| `typecheck-mini-33e6eeeb.txt` / `typecheck-admin-33e6eeeb.txt` | `vue-tsc --noEmit` | 均 exit 0 |
| `vitest-mini-33e6eeeb.log` | `vitest run`（干净工作树） | 原始 1469/1 red：`pull-refresh-gesture.ts` 的 CRLF 尾注释被 i18n 注释剥离正则误判；LF 归一化后 `coverage-mini` 为 1469/1469（Windows 本地；CI Linux 不受影响） |
| `vitest-admin-33e6eeeb.log` | `vitest run`（与后端 IT 并发） | 1085 tests / 4 failed，全部是 5s 超时；`vitest-admin-rerun-33e6eeeb.log` 单独复跑 43/43 通过；覆盖率轮 30s 下 1085/1085 通过 |
| `verify-deploy-staging.txt` | `verify-deploy.ps1 -Environment staging -SkipDocker` | PASS 61 / INFO 1 / SKIP 1 |
| `verify-deploy-production.txt` | `verify-deploy.ps1 -Environment production -SkipDocker` | PASS 60 / FAIL 3（22 个生产变量缺失、1 处占位符、回调 CIDR 占位） |
| `pnpm-audit-20261022.txt` / `.json` | `pnpm audit --prod --audit-level=high` | 18 个漏洞：2 critical / 8 high / 7 moderate / 1 low；critical 与多数 high 在 Taro/webpack-dev-server 开发链；CI 无前端 audit 步骤 |
| `static-audit.json` / `static-audit.md` | `node static-audit.mjs`（干净 33e6eeeb 树） | **2,206 文件 / 496,215 行**逐行过 35 条规则；0 @Disabled、0 裸 SQL 拼接、0 exec、0 @Async、0 生产 v-html/eval/console；27 个 @Scheduled 全带 @SchedulerLock；命中项逐条人工看上下文 |
| `file-coverage-ledger.csv` / `file-coverage-summary.md/json` | `node coverage-ledger.mjs` | 2,206 文件逐文件列出；报告引用（人工核对到调用点）78 文件/43,952 行（约 8.9%），仅规则扫描 2,128 文件/452,263 行；`feige-content` 已有少量引用；kernel/contracts 已首轮手读 |
| `hardcoded-ui-text-main-tree.txt` / `frontend-bugs-main-tree.txt` | 原路径主工作树跑前端 BUG-4 门禁 | 均 exit 0（基线路径与主树绝对路径一致） |
| `hardcoded-ui-text-33e6eeeb.txt` / `frontend-bugs-33e6eeeb.txt` | 干净工作树（不同路径）跑同一门禁 | 均 exit 1：`bug4-baseline.json` 存的是主树绝对 Windows 路径，换路径后所有基线文件被判“已不在扫描范围” |
| `build-mini-weapp-33e6eeeb.log` / `build-admin-33e6eeeb.log` | `pnpm build:weapp` / `pnpm build` | 均 exit 0；管理后台 `vite build` 1.96s；小程序 `Compiled successfully in 31.15s`，有 `common.js` 719KiB 体积警告 |

## 2026-10-23 第三轮补编（手读批次 6–10）

- 补读范围：小程序 auth/publish/chat/content-detail/feed/settings/search、交易页（二手订单/跑腿订单/钱包/会员/发布）、`feige-infrastructure` 资金/对账/媒体仓储、`feige-web` 若干公开 Controller。
- 新发现：P1-28（跑腿支付不调起收银台）、P1-29（私信 REST/WS 幂等键不一致）、P1-30（二手确认后无自动放款）、P1-31（跑腿终态迟到支付无记录）、P1-32（隐私设置开关基本无执行点）、P1-33（PENDING_UPLOAD 占配额且无回收）、P1-34（安全策略/IP 白名单变更无 MFA）；P2-29..P2-37、P3-25..P3-30（含钱包最小充值额、导出同步全表预扫、360° 档案私信正文、切校失败不 reLaunch）。
- 边界：本轮仍是人工抽样/高风险路径手读，不声称 49.6 万行全部逐行；文件级分母见 `file-coverage-summary.md`。

## 证据边界

- 未在 GitHub Actions 上真跑整条 CI；但 BUG-4 基线路径与 `@feige/ui` 覆盖率门槛是确定性的：CI 的 `v2-frontend` 跑在 `ubuntu-latest`，基线键是 `C:\Users\Admin\Desktop\feige-campus\...`，必然全部判缺失；`@feige/ui` 的 50 个测试全绿但 Branch 92.72% < 93，`pnpm test` 会失败。
- `@feige/ui` 覆盖率在“当前已安装依赖树（与 lockfile 的 Vue 3.5.40 对齐）”上测得；未在独立 `pnpm install --frozen-lockfile` 环境复跑，发布前应复跑确认。
- 未在真实 Kubernetes 集群 apply；`verify-deploy -SkipDocker` 只覆盖清单层。
- 未接真实微信支付/天阙/对象存储/短信/推送；`prove-alert-delivery` 只到本地 sink。
- 未在真机/微信开发者工具做完整验收；小程序构建只证明可编译，不证明平台审核与真机行为。
- 未接真实生产数据；恢复演练证据来自仓库内 2026-10-20 快照（该快照最大迁移 V78，当前 HEAD 为 V95）。
- 为测覆盖率，仅在 detached 审计工作树把 `pull-refresh-gesture.ts` 的 CRLF 归一化为 LF；主工作树与提交内容未改。

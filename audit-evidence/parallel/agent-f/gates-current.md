# 前端三件套门禁当前真实状态快照 (agent-f)

- 采集时间: 2026-09-22 (本机时间下午, 单次连续会话内完成)
- 仓库根: `C:\Users\Admin\Desktop\feige-campus`
- Git HEAD: `44922e048700e5a13e352f554dee13bbb15f53ae` (2026-09-22 07:24 +0800, "test(v2): Agent E 终验……")
- 工作树状态: **非干净** — `git status --porcelain` 共 170 条 (114 M + 56 ??)。所有门禁结果反映的是**当前工作树内容**（turbo 按文件内容哈希缓存，实跑验证了缓存有效性）。未做任何 git commit。
- 结论先行: **六条命令全部退出码 0，前端三件套（type-check / test / build）+ check-frontend-bugs 当前全绿。**

---

## 0. pnpm/corepack 可用性（此前会话失败点的澄清）

| 环节 | 事实 |
| --- | --- |
| Node | `v26.4.0`（`C:\Program Files\nodejs`）。**Node 25+ 不再捆绑 corepack**，`corepack` 命令本身不存在 |
| 已有 pnpm | `C:\Users\Admin\AppData\Roaming\npm\pnpm`（npm 全局安装），`pnpm --version` = **10.0.0**，与 `package.json` 的 `packageManager: pnpm@10.0.0` 完全一致 |
| corepack 安装 | `npm install -g corepack` 因 EEXIST 冲突失败（corepack 自带 pnpm shim 与现有全局 pnpm shim 撞名）→ 改用隔离前缀 `npm install --prefix ~/.corepack-cli corepack`，装得 **corepack 0.36.0** |
| corepack enable | `corepack enable --install-directory ~/bin` 退出码 0，在 `C:\Users\Admin\bin`（PATH 首位）生成 pnpm/pnpx/yarn shim |
| corepack pnpm 验证 | `corepack pnpm --version` → **10.0.0**（退出码 0）。后续所有命令经 `node ~/.corepack-cli/node_modules/corepack/dist/corepack.js pnpm …` 调用（即 corepack 托管的 pnpm 10.0.0） |
| 环境变量 | 全程 `COREPACK_ENABLE_DOWNLOAD_PROMPT=0`（防 corepack 首次下载交互挂起） |

**结论: pnpm 可用**。无需 `corepack prepare pnpm@10 --activate`（corepack 按 packageManager 字段自动取 10.0.0）。此前会话"pnpm 路径问题"在本机现状态下不复现。

## 1. `corepack pnpm install --frozen-lockfile`

- 退出码: **0**，耗时 4s（含 corepack 启动；pnpm 本体 `Done in 161ms`）
- 输出关键行: `Scope: all 9 workspace projects` / `Already up to date` / `Lockfile is up to date, resolution step is skipped`
- 附带噪音: pnpm 10.0.0→12.5.1 升级提示（横幅）、Node 26 的 `DEP0169 url.parse` 弃用警告（来自 corepack 自身），均不影响退出码

## 2. `corepack pnpm type-check`（turbo type-check, 依赖 ^build）

- 退出码: **0**，turbo 汇总 `Tasks: 9 successful, 9 total` / `Cached: 5 cached, 9 total` / `Time: 6.474s`
- 实跑（cache miss）: `@feige/admin`、`@feige/mini-program`、`@feige/ui`（均为 vue-tsc --noEmit，无任何 `error TS` 行，全 log grep 计 0 处）
- 缓存命中: api-core / page-renderer-schema / shared-types / api-contract / i18n(type-check) 及依赖 `@feige/i18n:build`（tsc，replay 日志）
- 错误明细: **无**

## 3. `corepack pnpm test`（turbo test, 依赖 ^build）

### 3a. 标准 run（按 turbo 缓存正常判定）
- 退出码: **0**，`Tasks: 8 successful, 8 total` / `Cached: 8 cached, 8 total` / `Time: 236ms (FULL TURBO)`

### 3b. 实跑复核（`TURBO_FORCE=true corepack pnpm test`，0 缓存）
- 退出码: **0**，`Tasks: 8 successful, 8 total` / `Cached: 0 cached, 8 total` / `Time: 16.717s`（wall 19s）
- 各包结果汇总（全部实跑，Vitest 3.2.7）:

| 包 | Test Files | Tests | 结果 |
| --- | --- | --- | --- |
| @feige/admin | 101 passed (101) | **1600 passed (1600)** | 绿 |
| @feige/mini-program | 133 passed (133) | **1253 passed (1253)** | 绿（含 coverage 表，全部包级覆盖率 ≥80% 主体） |
| @feige/api-contract | 1 passed (1) | 34 passed (34) | 绿 |
| @feige/page-renderer-schema | 4 passed (4) | 70 passed (70) | 绿 |
| @feige/api-core | 1 passed (1) | 31 passed (31) | 绿 |
| @feige/shared-types | 1 passed (1) | 11 passed (11) | 绿 |
| @feige/ui | 1 passed (1) | 10 passed (10) | 绿 |
| **合计** | 242 files | **3009 passed / 0 failed / 0 skipped** | **全绿** |

- turbo 附带 WARNING（非错误）: `no output files found for task @feige/api-contract#test. Please check your outputs key in turbo.json` — 该包 test 未声明 outputs（coverage 目录），不影响退出码，仅影响该任务的缓存产物

### 3c. 踩坑记录（勿复现，非门禁失败）
- `corepack pnpm test -- --force` → 退出码 1：pnpm 10 不吞 `--`，turbo 2.10.7 把字面量 `"--" "--force"` 透传给各包 script，vitest 3.2.7 已移除 `--force` CLI 选项，报 `CACError: Unknown option --force`。**这是调用方式错误，不是测试失败**；强制绕缓存应使用环境变量 `TURBO_FORCE=true`（本次 3b 即用此法）。

## 4. `corepack pnpm build`（turbo build）

### 4a. 标准 run
- 退出码: **0**，`Tasks: 3 successful, 3 total` / `Cached: 3 cached, 3 total` / `Time: 134ms (FULL TURBO)`

### 4b. 实跑复核（`TURBO_FORCE=true`，0 缓存）
- 退出码: **0**，`Tasks: 3 successful, 3 total` / `Cached: 0 cached, 3 total` / `Time: 20.05s`（wall 21s）
- `@feige/admin:build`（vite）: `✓ built in 11.18s`，产物 `apps/admin/dist/`（含 index.html）
- `@feige/mini-program:build`（webpack/Taro）: `Compiled successfully in 14.12s`，无 `ERROR in` / 无 `WARNING in`，产物 `apps/mini-program/dist/`
- `@feige/i18n:build`（tsc）: 成功
- 错误明细: **无**

## 5. `node scripts/check-frontend-bugs.mjs`

- 退出码: **0**（该脚本仅 errors>0 才非零；提示不计入退出码）
- 汇总行: `结果: 0 个错误, 66 个提示`
- 分节: BUG-1 PropType 覆盖 13 类型/8 registry 文件 → 0 提示；BUG-2 XSS sanitize → 0；BUG-3 CSS content t() → 0；**BUG-4 硬编码中文 → 66 条提示（全部提示来源）**；BUG-5 Number() 转换（69 个 .vue）→ 0
- BUG-4 抽样（脚本仅打印前 20 条；按文件计数 top 文件，均位于 `apps/admin/src/views/page-builder/`）:

| # | 文件（page-builder 下） | 提示数（打印样本内） |
| --- | --- | --- |
| 1 | `renderers/ActivitySignupListBlock.vue` (L10/11×3/13) | 5 |
| 2 | `renderers/ErrandListBlock.vue` (L10/11/13×2) | 4 |
| 3 | `renderers/AiChatEntryBlock.vue` (L5/6×2) | 3 |
| 4 | `renderers/ClockInCalendarBlock.vue` (L3/12) | 2 |
| 5 | `renderers/ChatEntryBlock.vue` (L8/11) | 2 |
| 6 | `preview.vue` (L18 "已发布") | 1 |
| 7 | `renderers/ActivityCardBlock.vue` (L24 "已报名") | 1 |
| 8 | `renderers/ContactCardBlock.vue` (L28 "拨打电话") | 1 |
| 9 | `renderers/ExchangeGridBlock.vue` (L11 "兑换商品") | 1 |

  样本典型文案: "活动报名"、"校园歌手大赛"、"社团招新"、"志愿活动"、"已报名"、"助手"、"智能问答"、"随时为你服务"、"私信"、"暂无新消息"、"打卡日历"、"连续打卡"、"跑腿订单"、"待接单"、"代取快递"、"代买奶茶"、"兑换商品"。剩余 46 条提示脚本未打印（`... 还有 46 个提示`），全部集中在 BUG-4 同类（page-builder 渲染器）。

## 6. 最终汇总表

| # | 命令 | 退出码 | 关键结论 |
| --- | --- | --- | --- |
| 1 | `corepack pnpm --version`（前置可用性） | 0 | pnpm 10.0.0（= packageManager 钉版） |
| 2 | `corepack pnpm install --frozen-lockfile` | 0 | 9 workspace，Already up to date，4s |
| 3 | `corepack pnpm type-check` | 0 | 9/9 任务成功（3 实跑 + 5 缓存 + i18n:build），0 错误 |
| 4 | `corepack pnpm test` | 0 | 8/8 成功；实跑复核 3009/3009 通过，0 失败 0 跳过 |
| 5 | `corepack pnpm build` | 0 | 3/3 成功；实跑复核 20.05s（admin vite ✓ / mini webpack ✓ / i18n tsc ✓） |
| 6 | `node scripts/check-frontend-bugs.mjs` | 0 | 0 错误 / 66 提示（全部为 BUG-4 硬编码中文提示，不阻断） |

**总结论: 前端三件套门禁在当前工作树（HEAD 44922e0 + 170 条未提交改动）全绿；pnpm 经 corepack 可用，此前失败点已排除。** 无失败明细需要修复；唯一非阻断噪音为 BUG-4 的 66 条国际化提示与 turbo 对 api-contract#test 的 outputs WARNING。

### 证据原始日志（/tmp，本机）
- `/tmp/f-install.log`、`/tmp/f-typecheck.log`、`/tmp/f-test.log`（缓存）、`/tmp/f-test-live.log`（实跑）、`/tmp/f-test-force.log`（3c 踩坑样本）、`/tmp/f-build.log`、`/tmp/f-build-live.log`、`/tmp/f-bugs.log`；退出码文件 `*.exit`

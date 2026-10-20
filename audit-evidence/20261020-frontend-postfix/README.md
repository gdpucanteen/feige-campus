# 前端修复后运行证据（2026-10-20）

> 目的：为 10-18 第二轮审计的 3 项前端修复 + R-12 小程序 i18n 门禁补齐**修复后实跑证据**
> （此前矩阵只有代码 + spec 静态检查，没有运行日志）。本目录只放证据，不改源码。

## 元信息

| 项 | 值 |
|---|---|
| 采集时间 (Asia/Shanghai) | 2026-10-20 09:10:30 ~ 09:10:49 |
| 仓库 HEAD | `bf3f92fca3dcf0038dc96dfd994925579cb26199`（`bf3f92fc` 2026-10-20 06:55:13 +0800 `feat(ci,ops): 发布流水线第一截 + 备份镜像工具链 + 小程序 i18n 债务登记`） |
| 运行环境 | Windows / PowerShell 7；Node `v26.4.0`；pnpm `10.0.0`；Vitest `v4.1.11` |
| 工作树状态（运行时刻） | 脏：`git status --porcelain` 共 **159** 项；其中 `apps/admin` 仅 2 项（`vite.config.ts` 由 R-27 改动、`.env.production` 删除由其它会话产生）；`apps/mini-program/src` + `packages/i18n` 共 63 项（R-12 i18n 未提交改动） |
| 3 项修复的目标代码/spec 路径 | `git status --porcelain -- <目标路径>` = **0**，即目标修复代码与 spec 都在 HEAD 中、工作树里未被改动 |

> 说明：admin 证据对应"HEAD 已提交代码"；mini 证据对应"HEAD + 未提交的 R-12 i18n 工作树改动"（当前 1442 tests / 462 键为该工作树状态）。所有日志为命令原始输出（stdout+stderr 合并），未裁剪；PowerShell 会把 stderr 记录渲染成 `node.exe : ...` 形式，这是原样输出的一部分。

## 运行结果总览

| # | 目标 | 命令（仓库根目录） | 原始日志 | 退出码 | 结果 |
|---|---|---|---|---|---|
| 1 | 登录日志 success 三态 | `pnpm --filter @feige/admin exec vitest run src/v2/views/security/login-logs/index.spec.ts` | `admin-login-logs.spec.log` | 0 | **Test Files 1 passed / Tests 4 passed (4)** |
| 2 | 安全策略页 dirty + GET 失败 | `pnpm --filter @feige/admin exec vitest run src/v2/views/security/policy/index.spec.ts` | `admin-policy.spec.log` | 0 | **Test Files 1 passed / Tests 5 passed (5)** |
| 3 | 审核 SSE 401 处理 | `pnpm --filter @feige/admin exec vitest run src/v2/shared/reviewNotifications.spec.ts` | `admin-reviewNotifications-sse401.spec.log` | 0 | **Test Files 1 passed / Tests 4 passed (4)** |
| 4 | 小程序全量 | `pnpm --filter @feige/mini-program exec vitest run` | `mini-program-full-vitest.log` | 0 | **Test Files 99 passed / Tests 1442 passed (1442)** |
| 5 | i18n 8 项门禁 | `pnpm --filter @feige/i18n test` | `i18n-8-gates.log` | 0 | **8 项 ✅**（详见下表） |

admin 合计 **13 tests 全过（0 failures）**；mini 全量 **1442 tests 全过（0 failures）**。

## 三项修复逐条证据

### 1) 登录日志 success 三态（默认全部 / 仅失败 / 仅成功）

- 修复要点：登录日志默认 `success` 不传（服务端 `null` = 全部），三态切换时显式传布尔值；筛选与结果条件叠加。
- spec：`apps/admin/src/v2/views/security/login-logs/index.spec.ts`（4 tests）
- 本次运行到的用例（原始日志 `admin-login-logs.spec.log`）：
  1. `默认"全部"：不传 success（服务端 null=全部），页面同时渲染三态选项`
  2. `成功 / 失败 / 全部三态切换时显式传 success 布尔值`
  3. `异常筛选与结果筛选叠加：两个参数同时进查询串`
  4. `行数据取自契约字段：identifier / ipPrefix / success 原样进入列表状态`
- 结论：三态行为有组件级运行证据；**未验证**真实后端查询语义与浏览器交互。

### 2) 安全策略页 dirty 保存 + GET 失败回滚

- 修复要点：GET 失败禁止保存（默认值不回写线上）；只提交 dirty 键；未修改不发 PUT；移除不可持久化的伪阈值控件。
- spec：`apps/admin/src/v2/views/security/policy/index.spec.ts`（5 tests）
- 本次运行到的用例（原始日志 `admin-policy.spec.log`）：
  1. `GET 失败：渲染错误态、保存入口不可达，onSave 不发 PUT（默认值绝不回写线上）`
  2. `只提交 dirty 键：改一个字段只 PUT 那一个键（不再整包 11 键）`
  3. `业务阈值变更也只提交对应键，布尔值按服务端字符串承载`
  4. `未修改时不发任何 PUT（按钮禁用 + onSave 二次守卫）`
  5. `未开通的"新设备/新 IP 连续 N 次阈值"伪控件已移除（不再展示不可持久化的设置）`
- 结论：dirty 语义与 GET 失败保护有组件级运行证据；**未验证**真实 PUT 请求体在真实后端/浏览器环境下的行为。

### 3) 审核 SSE 401（停止静默重连/触发刷新/状态暴露）

- 修复要点：401 停止退避空转、报告 auth-failed；`onAuthError→true` 时换令牌重连；显式 stop 状态。
- spec：`apps/admin/src/v2/shared/reviewNotifications.spec.ts`（4 tests）
- 本次运行到的用例（原始日志 `admin-reviewNotifications-sse401.spec.log`）：
  1. `SSE 帧解析：合法 review-queue 帧回调 onEvent，状态 open`
  2. `401：停止重连、报告 auth-failed，不再按退避空转`
  3. `401 且刷新成功（onAuthError→true）：换新令牌自动重连并恢复推送`
  4. `stop() 关闭连接并把状态置为 stopped`
- 结论：401 分支逻辑有组件级运行证据（连接为测试桩）；**未验证**浏览器 EventSource/真实 SSE 长连接与真实 401 刷新链路。

## i18n 8 项门禁明细（RUN 5）

`pnpm --filter @feige/i18n test` 依次执行 aggregate + 8 个检查脚本，全部 ✅：

1. ✅ 所有语言包 key 一致，无缺失
2. ✅ 所有语言模块文件 key 一致，无缺失
3. ✅ 未检测到翻译占位（en-US 无 CJK；ja-JP 无整句中文残留；zh-TW 无简体字残留）
4. ✅ 插值参数一致（比对 13320 个字符串键 × 3 语言，882 个带参数，无差异）
5. ✅ 注册表派生标签一致（129 键 × 4 语言）
6. ✅ 源码引用的 i18n 键全部存在（2156 个唯一键/前缀 × 4 语言）
7. ✅ 发布校验消息一致（契约 140 个站点 × 4 语言）
8. ✅（+ aggregate）12 模块聚合成功（zh-CN/en-US/zh-TW/ja-JP）

## 已知噪音与非致命告警（如实记录）

- **Node 26 `ExperimentalWarning: localStorage is not available because --localstorage-file was not provided`**：每个 vitest worker 进程都会打印，属运行环境告警；CI 标称 Node 22 无此噪音。不影响结果。
- **jsdom `HTMLCanvasElement.prototype.getContext` not implemented**：feed 海报测试主动走"canvas 不可用"的失败分支（测试断言的是失败提示），非失败。
- **Vue warn `Failed to resolve component: page-meta/scroll-view/swiper...`**：Taro 原生组件在 jsdom 下未注册，属测试台噪音；相关组件测试均通过。
- **`⚠️ ja-JP/mini.json 缺少 @review 标记`**（RUN 5 stderr）：`check-modules.mjs` 对模块文件的提醒——ja-JP 目前是英文占位、尚无母语审校标记；门禁**只告警不失败**（exit 0），已在 R-12 台账登记为待母语审校。

## 结论（边界）

- 结论：3 项前端修复 + mini i18n 门禁在**组件/单元测试层面**全部通过，有可复现的原始运行日志。
- **仍缺**：
  1. 浏览器端 E2E（真实点击/路由/表单提交/SSE EventSource 长连接、视觉与交互回归）；
  2. 真实后端联调（真实登录日志接口三态查询、策略 GET/PUT 与权限错误、真实 401 刷新链路、真实 SSE 推送）；
  3. 覆盖率与全量构建验证（本次未跑 coverage / build）；
  4. 生产/staging 环境验证。
- 本次未改任何源码，未运行 mvn，未 git commit；仅在本目录新增证据文件。

## 复现

```bash
# 仓库根目录，HEAD bf3f92fc + 当前工作树
pnpm --filter @feige/admin exec vitest run src/v2/views/security/login-logs/index.spec.ts
pnpm --filter @feige/admin exec vitest run src/v2/views/security/policy/index.spec.ts
pnpm --filter @feige/admin exec vitest run src/v2/shared/reviewNotifications.spec.ts
pnpm --filter @feige/mini-program exec vitest run
pnpm --filter @feige/i18n test
```

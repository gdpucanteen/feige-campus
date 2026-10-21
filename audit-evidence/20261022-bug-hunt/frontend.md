# 前端穷尽 Bug 猎杀（只读）— admin / mini / api-core / api-contract / i18n

- 日期：2026-10-22
- 执行：frontend-contract（Lead 指派 task-45）
- 方式：**只读**静态审计 + 只读门禁（不修改源码/测试/配置；不 git；无 tracked 产物写入）。
  运行过的只读命令：`pnpm --filter @feige/api-contract api:check`（exit 0、git 无变化）、
  `node packages/i18n/scripts/check-missing.mjs`（✅）、`check-source-keys.mjs`（✅），
  以及 `git ls-files`/`Select-String`/只读 node 扫描脚本（输出仅进 `$TEMP`）。
- 范围：`apps/admin/src`（147 文件）、`apps/mini-program/src`（254 文件）、`packages/api-core`、
  `packages/api-contract`、`packages/i18n`（含 scripts）；前端 spec 共 **186** 个。

## 0. 结论摘要

| 级别 | 数量 | 说明 |
|---|---:|---|
| **P0** | **0** | 未发现可稳定触发的资金/数据破坏级前端缺陷 |
| **P1** | **2** | ① PII「查看真实身份」仅前端 UI 展开、无独立服务端审计（代码自认缺口）；② 管理端正文抽屉详情请求竞态（无请求代次），可展示/揭示错行内容 |
| P2 | 9 | 详见 §2（安全 3、状态/错误 2、i18n/契约 2、测试真实性 1、流程门禁 1） |
| P3 | 6 | 详见 §3（可维护性/低风险） |
| 已核实非缺陷 | 8 项 | 详见 §4（竞态代次、缓存租户隔离、SSE、契约同步等先前审计风险点已被正确处理） |

本次未复跑全量单测（只读约束下避免 coverage 产物）；源码零改动（见文末 `git status`）。

## 1. P1 详情（file:line / 触发 / 影响 / 置信度 / 建议）

### P1-1 匿名内容「查看真实身份」揭示无服务端审计、PII 随详情提前下发（合规/审计）
- 位置：`apps/admin/src/v2/views/content-review/index.vue:595-622`（revealRealIdentity 仅 `realIdentityVisible=true`）、
  模板 `:204-213`（`bodyRow.author.realName/studentNo` 直接渲染）；代码注释自认：
  「当前后端随详情按需下发 PII，揭示动作本身尚未产生独立审计行——这是已知缺口」。
- 触发：任一有内容审核权限的管理员打开任意内容详情 → 「查看真实身份」只是展开已到手的字段；
  无需二次鉴权、无 operation_audit 行、无频率限制。
- 影响：匿名发帖人真实姓名/学号可被静默查看，治理审计链条缺失（与平台匿名承诺冲突）；
  若详情接口被普通运营角色调用（前端按菜单权限显示，但接口是否强制 RBAC 需后端复核），扩散面更大。
- 置信度：高（代码事实 + 注释自认）；建议：由服务端提供独立 reveal 端点并落 operation_audit、
  详情默认不回传 PII（前端仅展示 masked 字段），前端按钮改为调用该端点后再展示。
- 关联：前端权限过滤只是显隐，强制在服务端（`permissions.ts:9-12` 注释），需后端确认 reveal/详情 RBAC。

### P1-2 管理端正文抽屉 `openBody` 无请求代次/取消 → 快速切行/深链竞态展示错行详情
- 位置：`apps/admin/src/v2/views/content-review/index.vue:625-638`（`openBody` 直接 `bodyRow.value = await getAdminContent(...)`，
  无 generation/abort），触发入口：表格「查看正文」、`route.query.contentId` 深链 watcher `:657-658`、运营概况深链。
- 触发：管理员快速点 A 行再点 B 行（或深链连续变化），若 A 的响应晚于 B 返回：
  `bodyRow` 被 A 覆盖，但抽屉标题/排队语义已是 B → 展示 A 的正文/作者/PII；对 B 执行"查看真实身份"会展开 A 的身份。
- 影响：只读抽屉本身无写操作（处置动作走 `activeRow` 弹窗，故未定为 P0），但会造成
  **看错内容/看错 PII** 的审核误判，且匿名身份揭示与错误内容绑定 → 中等严重度。
- 置信度：高（无代次/取消，类 `useCursorList` 已在列表层修复同类错误，此详情路径未迁移）。
- 建议：给 openBody 加请求代次（或 AbortController），响应仅在 `contentId===当前` 时落状态；
  与 `useCursorList` 的 generation 模式统一。

## 2. P2 清单

1. **H5 低代码预览/编辑器 postMessage 缺少 origin 校验（降级分支 accept 任意 source）**
   - mini：`pages/editor-preview-v3/index.vue:277-282`（`window.opener` 存在时校验 source，**无 opener 时不校验**）；
     `:166-269` 向 opener 发送消息已带 origin，收方向缺失。
   - admin：`views/page-editor-v3/index.vue:1669-1673`（`previewWindow` 为空时"放宽 source 校验"）、
     `:3825-3826` 监听 message 未校验 `event.origin`；`preview-sync.ts:39-44` postMessage 的 targetOrigin 可选。
   - 影响：任意页面若取得窗口引用/嵌入预览页，可注入伪造 lowcode schema（含跳转/弹窗/图片）或向编辑器推画布消息；
     预览页在 feige 同源渲染 → 内容欺骗/钓鱼面。置信度：中（利用需 opener/iframe 关系）。
   - 建议：接收侧固定校验 `event.origin === location.origin`（或白名单）且 `event.source` 匹配；跨文档通道保留 sourceId 会话校验。

2. **管理端 refreshToken 存 localStorage（accessToken 存 sessionStorage）**
   - `apps/admin/src/v2/api/session.ts:30-46`；设计目的是跨 tab 共享刷新令牌（`client.ts:410-427` Web Locks 协调）。
   - 影响：任一 XSS 可长期窃取 refreshToken（跨标签/重启持久），比 accessToken 风险更高；
     同源任何脚本、第三方依赖都可读。置信度：高（设计事实）；建议：评估 httpOnly cookie/短 TTL refreshToken +
     轮换绑定，或至少 CSP 收紧与依赖审计加严（见 P2-8）。

3. **admin 启动 i18n 模块懒加载失败仅 `console.warn`，无降级/遥测**
   - `apps/admin/src/main.ts:6,38-39`（`initLocaleModules().catch(err => console.warn(...))`）。
   - 触发：chunk 加载失败/离线/部署缺文件 → vue-i18n 缺模块，页面直接渲染 `admin.v2.xxx` 原始 key。
   - 影响：管理端大面积不可读（仍可操作，风险放大）；无 Sentry 事件、无重试。置信度：高；
     建议：失败重试 + fallbackLocale('zh-CN') 已加载 common + Sentry captureMessage + 顶部全局提示。

4. **`packages/i18n` 运行时入口指向 tracked `dist/`，且 turbo `dev` 不依赖 `^build`**
   - `packages/i18n/package.json`：`main: dist/index.js`；admin `main.ts` 直接 `import '@feige/i18n'`。
   - `git ls-files packages/i18n/dist` = **54 个被跟踪构建产物**；`.gitignore` 显式 `!packages/*/dist/`。
   - 当前 dist 与 src 的 key 集合一致（admin 3555/mini 1826 均 0 missing），但按格式化/顺序 sha 不同；
     `turbo.json` 的 `dev` 任务无 `dependsOn: ["^build"]`，`pnpm dev:admin` 在干净工作树可能吃到旧 dist。
   - 影响：未来 src/locales 改动后 dev/部署若未先 build，admin 显示缺键；tracked 产物制造 review/评审噪音。
     置信度：中；建议：dist 不跟踪（或 CI `git diff --exit-code dist` 校验）+ `dev` 增加 `^build`。

5. **CI 依赖漏洞门槛与仓库脚本不一致**
   - `.github/workflows/ci-v2.yml:358`：`pnpm audit --prod --audit-level=critical`；
     根 `package.json`：`security:audit` = `pnpm audit --prod --audit-level=high`。
   - 影响：CI 只拦 critical，high 漏洞（含前端供应链）不阻断；门禁名义 vs 实际漂移。置信度：高；
     建议：CI 与脚本统一为 high（或风险评估后明确豁免矩阵）。

6. **测试真实性：真实计时器 sleep 10 处，存在慢/抖动风险**
   - `apps/mini-program/src/v2/pages/feed/index.spec.ts:734`（760ms）、`:741`（320ms）、`:835,841`（setTimeout 0）；
     `pages/chat/index.spec.ts:483`（3400ms）；`pages/publish/index.spec.ts:823`（600ms）；
     `apps/admin/src/v2/views/overview/index.spec.ts:396`（500ms）；`views/page-editor-v3/index.spec.ts:1533,1568`（10ms）；
     `shared/reviewNotifications.spec.ts:78`（40ms）。
   - 影响：CI 变慢、弱机/并发抖动概率性失败（本仓已出现过全量偶发失败案例记录）；置信度：高；
     建议：vitest fake timers + `vi.advanceTimersByTimeAsync` 替代真实等待，await 明确 promise。

7. **注释型空 catch 41 处（口径：无业务日志）**
   - 抽查：`app.ts:300,358`（H5 DOM/展示兜底）、`pages-trade/search:236,260`、`errand-order:657,673,773,1369,1494`、
     `favorites:165`、`listing-publish:325`、`shared/preview-sync.ts:45`、`admin/page-editor-v3` 多处 localStorage 兜底、
     `admin/api/admin.ts:751`（SSE 半帧解析）、`reviewNotifications.ts:185`（脏帧）等；均带注释且多为"尽力而为"。
   - 风险：静默降级不可观测（如搜索/列表空态被伪装）；本轮未发现吞关键写操作的确证，但建议统一
     `reportFrontendError()`（Sentry/自建缓冲）后再吞，别只靠注释。置信度：中（模式级）。

8. **管理端权限缓存 fail-open（有意设计，但风险需登记）**
   - `apps/admin/src/v2/shared/permissions.ts:9-12,33-49,71-75`：未加载/拉取失败时菜单按"可见"渲染，权限点 `has()` 恒 true。
   - 影响：后端遗漏鉴权的端点会被前端"不拦"放大暴露面；设计注释已声明"强制在服务端"。
     置信度：高（设计事实）；建议：后端接口层 RBAC 覆盖审计（本任务范围外，登记给后端排查）。

9. **用户管理「禁言/拉黑」仍是 TODO 桩（能力缺口，非假成功）**
   - `apps/admin/src/v2/views/users/index.vue:173-174,303-307`：对话框提交打到 `admin.ts` TODO 桩，
     文案如实提示「接口待接通」，**不发假请求**（比假成功好）。
   - 影响：管理员会认为平台上已有处置能力（实际未接通）；置信度：高（代码事实）；
     建议：后端端点接通前在菜单/文档标注"未接通"，避免运营按不存在能力写 SOP。

## 3. P3 清单

1. `apps/mini-program/src/app.ts` H5 分支 9 处 `addEventListener` 无 remove（app 生命周期常驻，属可接受；建议注释声明）。
2. `stores/pinia.ts` 模块级 `setActivePinia(appPinia)` 为全局副作用（R-15 引入）：测试多模块图/多 app 实例有污染风险，建议测试统一 `setActivePinia(createPinia())`（现有 store spec 已如此，页面 spec 共享 appPinia）。
3. `stores/session.ts` viewer 无 TTL/失效：服务端角色/昵称变更后，除非 401/登出，缓存到 actions 触发；当前由页面 me() 兜底，风险低。
4. `hasV2SessionToken()`（admin session.ts:54-57）仅判存在不判过期，过期页先渲染再 401 刷新（注释已声明，属体验级）。
5. `packages/api-core` 的 `RequestConfig.method` 无 `PATCH`（`src/index.ts:110-120`），与两端 V2 client 的 PATCH 支持不一致；当前两端未用该类型，属死配置漂移风险。
6. `reviewNotifications` 停止时若正处于退避 sleep，`setTimeout` 仍挂最长 30s 后才因 stopped 退出（无状态泄漏，仅延迟释放）；建议 stop 时 `clearTimeout`/AbortSignal.timeout 合并。

## 4. 已核实"非缺陷/先前风险已被处理"（正面结论）

1. **列表竞态已被代次保护**：`apps/admin/src/v2/views/shared/useCursorList.ts:96-170` 有 generation 校验，
   reload/loadMore 乱序丢弃、旧游标不污染；11 个列表页均走该 composable（扫描命中的 20 个"可疑竞态文件"实为误报）。
2. **小程序搜索竞态已保护**：`pages-trade/search/index.vue:300-402` 有 `searchGeneration` 全分支校验。
3. **双端 token 刷新单飞**：mini `client.ts:604,731-739`（含跨 tab localStorage 租约 `refresh-lease.ts` 的
   rotated/cleared/lease-freed/unavailable 四态 + 心跳续期）；admin `client.ts:423-427,539,667-717`（Web Locks 跨 tab）。
4. **缓存按账号+租户隔离**：admin `client.ts:565` / mini `client.ts:633` `cacheKey = fingerprint:tenantScope|...`；
   写操作后 `invalidateScope`；SSE/WS 不缓存。
5. **admin SSE 通知**：`shared/reviewNotifications.ts` 有指数退避+抖动、401 onAuthError 恢复、stop abort、
   状态机 connecting/open/reconnecting/auth-failed/stopped，未见重连风暴。
6. **契约同步**：`api:check` exit 0（生成物与 openapi.yaml 一致）；源码 `/api/v2/**` 字面路径扫描与 OpenAPI 声明
   仅多出 1 条前缀型/拼接型字面量（`/api/v2/auth`，未在非 spec 源码用引号直写定位到具体端点，判定非未声明端点）；
   类型经 `@api-schema` 生成物，非 spec 源码 `any` = **0**、`as unknown as` 仅 18 处。
7. **i18n 门禁**：check-missing / check-source-keys 通过；四语言 key 一致、mini 参数一致（此前全量门禁 8 项已验证）。
8. **测试卫生（结构面）**：186 个前端 spec 中 tracked 文件无 `.skip/.only/.todo`、无 snapshot 断言、
   无"mock 被测模块自身"；router spec 对页面组件做 lazy mock 属合理。真实计时器 sleep 见 P2-6。

## 5. 竞态/状态/泄漏：扫描数据与判定

| 扫描项 | 结果 |
|---|---|
| timer/listener 配对（tracked 源码） | admin `utils/frontend-helpers.ts` add=2 remove=0（工具封装，调用方责任）；mini `app.ts` add=9 remove=0（app 常驻）；`shell-events.ts` setInterval=2 但为函数内计时器且 dispose 清理（误报） |
| 空 catch（真·零语句） | 0（2 处命中实为注释文本） |
| 注释型空 catch | 41（抽样 15 处均带意图注释；见 P2-7） |
| async 触发+suspected 无代次 | 22 文件命中，人工核对：列表类由 useCursorList 统一保护；**未受保护的详情流 1 处**（P1-2） |
| v-html/innerHTML/eval | 源码 0（仅 spec 测试 H5 场景） |
| postMessage 监听 | 4 处（admin 2 / mini 2），**无 origin 校验**（P2-1） |

## 6. 测试真实性：抽查结论

- 正面：结构面干净（见 §4-8）；路由守卫/列表 composable/refresh lease 均有针对性 spec；
  `check:bugs`（BUG-1~6）排在 type-check/test 之前（CI `ci-v2.yml:359-371`），BUG-4 以 151 条基线棘轮防文案回潮。
- 风险：真实计时器 sleep 10 处（P2-6）；部分页面用例用 `as unknown as` 访问 vm（mini 源码 10 处、admin 5 处，均在 spec）；
  e2e 在独立 workflow（`.github/workflows/e2e.yml`）运行，`v2-frontend` job 不跑 Playwright，需确认 e2e 是否必需 check。
- 未发现：`expect(true)`、只断言 mock 调用而不断言行为的高危模式（本轮人工抽查 10 个代表性 spec 未命中）。

## 7. 修复优先级建议

1. P1-1（PII 审计）→ 后端/安全窗口，前端配合改 reveal 流程。
2. P1-2（详情竞态）→ 半小时级小改：加 generation/abort，可复刻 useCursorList 模式。
3. P2-1 origin 校验（低改动、高收益）→ 前端即可。
4. P2-2/P2-3/P2-4（admin token 存储/i18n 降级/dist 跟踪）→ 发布前评估。
5. P2-5/P2-6/P2-7/P2-8/P2-9 → 流程与债务项。

## 8. 附：只读命令与零改动证明

```text
pnpm --filter @feige/api-contract api:check        # exit 0（--check 模式，无写盘）
node packages/i18n/scripts/check-missing.mjs       # ✅ 所有语言包 key 一致
node packages/i18n/scripts/check-source-keys.mjs   # ✅ 2156 键引用全存在
git status --porcelain apps packages               # 空（扫描/门禁前后一致）
```

（本报告为 `audit-evidence/20261022-bug-hunt/frontend.md`，属任务允许的证据产物；未改源码/测试/配置，未 git add/commit。）

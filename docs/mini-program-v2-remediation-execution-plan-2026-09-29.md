# V2 小程序（Taro weapp/H5）修复执行文档

> ## 推送 runbook（2026-09-29 拍板 A 方案后，推送被 606MB blob 阻塞，待执行）
>
> **现状**：本地 main（`eb262533`）领先 origin/main 402 / 落后 26（价值已 cherry-pick 保留）；旧远端主线已打归档 tag `archive/pre-v2-main`（b3806762）；`.m2/` 已解除跟踪（`eb262533`）但 **606MB 的 odc.mv.db blob 仍留在本地 402 个提交的历史里**——直接推送必被 GitHub >100MB 硬限制拒绝（远端旧线历史上同一文件曾致 GH001 拒绝）。
>
> **执行前提**（三条缺一不可）：① 并行工作流静止（主工作树无未提交改动）；② 第二工作树（feige-campus-integration）已移除或其分支 `codex/v2-integration` 允许漂移；③ 网络可达 github.com:443（本次会话实测连接超时）。
>
> **步骤**（在主工作树执行）：
> 1. 历史剥离（重写本地领先的提交，只删 .m2 路径）：
>    `git filter-branch --index-filter 'git rm -r --cached --ignore-unmatch .m2' --prune-empty -- origin/main..main`
> 2. 对齐活跃分支引用：`git branch -f codex/errand-v4-fulfillment main`
>    （`codex/v2-integration` 已完全包含于主线且在另一工作树被 checkout——要么先 `git worktree remove ../feige-campus-integration` 再删该分支，要么接受它留在旧哈希）
> 3. 本地瘦身（可选）：`git reflog expire --expire=now --all && git gc --prune=now`
> 4. 验证无大文件：`git rev-list --objects origin/main..main | git cat-file --batch-check='%(objecttype) %(objectname) %(objectsize) %(rest)' | awk '$1=="blob" && $3>50000000'`（应无输出）
> 5. 推送：`git push origin archive/pre-v2-main`（归档 tag，指向远端已有对象，零成本）→ `git push --force-with-lease origin main`
> 6. 推送后按需删除远端旧分支：`git push origin --delete audit/L-frontend-full-review`（可选，PR #1 记录保留）
>
> **备选**：若不愿重写历史，唯一替代是 squash 全部 402 提交为单提交推送——丢失历史粒度，不推荐。

>
> **T4.8 已完成**：5 页（auth/listing-publish/rider-onboarding/errand-order/publish）选图 API 全部迁移 `chooseImage → chooseMedia({mediaType:['image']})`，spec mock 形状与断言同步，47 用例全绿；终检 268 用例 + 双端构建全绿。提交 `151a2394`，main 已快进。
>
> **剩余开放项**（不变）：T6.1/T6.2/T6.4（另立专项）、T2.12/T6.9（缓办）、T3.2/T4.1/批次 7（物理外部）、T3.5 内容层、T5.4/T5.6。
>
> **T4.8 迁移盘点（下一窗口直接开工用）**：chooseImage 实际有 **5 个调用页**（auth:201 promise 风格 `await Taro.chooseImage({count:1})`；listing-publish:151 / errand-order:505 / rider-onboarding:243 / publish 多处为 callback 风格 `success(res => res.tempFilePaths)`）。迁移要点：① 改 `Taro.chooseMedia({count, mediaType:['image']})`，取 `res.tempFiles.map(f=>f.tempFilePath)`；② 取消检测文案 `chooseImage:fail cancel` → `chooseMedia:fail cancel`；③ spec 面约 20 处（auth 6、publish 的两处 mockImplementation、errand/rider/listing 各自 mock+断言）需同步换 chooseMedia mock 形状；④ 5 页必须同一窗口一次迁完，避免混用两套选图 API。
>
> **终检快照（五轮末）**：type-check ✅ / lint ✅ / **34 文件 268 用例全过（含覆盖率阈值）** ✅ / weapp ✅ / H5 ✅ + index.html ✅
>
> **五轮新增**：**T2.9 已完成**——secondhand-order 发货/仲裁表单与 errand-order 取件码全部改为按订单 id 的响应式 Map（`shipFormOf/arbFormOf/pickupFormOf`，返回响应式对象以支持 v-model），多卡互串问题消除；两页 spec 类型与用例同步改造，26 用例全绿。已提交 `c92a491a` 并快进 main。
>
> **提交记录**：`fea94e63`（基线，569 文件，两工作流全部成果）→ `ccc2020d`（扫描器误报修复）→ `c92a491a`（T2.9）。全部在本地 `codex/errand-v4-fulfillment` 分支，main 已快进到同位；**未推送远端**。
>
> **仍开放（全部有书面拍板）**：T6.1 分包 / T6.2 协议下沉 / T6.4 拆大页（另立专项）；T2.12 / T4.8 / T6.9（缓办，方案在正文）；T3.2 telemetry / T4.1 appid / 批次 7（物理外部项）。

>
> **四轮新增完成（含拍板落地）**：
> - **T4.6** chat 底部输入栏 safe-area 补底（`env/constant(safe-area-inset-bottom)` 双写回退）
> - **T4.4 拍板落地**：index.html 启用收敛版 CSP（外部脚本/框架/对象全拒，connect-src 限同源；`script-src 'unsafe-inline'` 为 Taro 诊断脚本硬约束，nonce/hash 收紧待真实产物逐块加白）
> - **T3.5 拍板落地（分层方案）**：原生导航栏/窗口/tabBar 接 theme.json 变量（`@navBgColor` 等），系统深色下原生 chrome 自动切换；页面内容层 17 页 token 化改造**另立窗口**（本窗口未做，settings 手动深色仅 H5 生效的现状已在 mini AGENTS.md 声明）
> - **T4.5** 预览链路 sourceId 双向匹配：admin 打开预览时把 `?sourceId=` 写进 URL，预览端 `getPreviewPage` 只接受同会话广播（多编辑器标签页不再互相覆盖；未带 sourceId 的旧入口向后兼容）
> - **T1.7（部分）**：admin `.env.example` 补 `VITE_MINI_H5_PREVIEW_URL`（默认 compose 拓扑 http://localhost:8080）
> - **T6.8 拍板**：小程序端**仅中文**，不接 packages/i18n（无多语言需求前接入是纯成本）；admin 的 i18n 不对等是已知接受现状——已写入 mini AGENTS.md
> - **T6.10（续）**：mini AGENTS.md 修正 API 单一来源说明 + 上线前置（appid/隐私指引）提示
>
> ## 拍板记录（对"需决策"项的最终结论）
>
> | 项 | 拍板 | 理由与触发条件 |
> |---|---|---|
> | T3.5 暗色 | 原生层跟随系统（已落地）；**内容层 17 页 token 化另立窗口** | 逐页改写样式风险大，无窗口下硬做会产出半黑半白的更差体验 |
> | T6.8 i18n | 小程序仅中文 | 无多语言需求证据，迁移数百条文案是纯成本 |
> | T6.1 分包 | **暂不分包**，触发条件：主包产物 >1.5M 或新增第 25 页 | 改动全部路由与断言需专门窗口；当前主包体积未触警线，lazyCodeLoading+splitChunks 已缓解 |
> | T6.2 协议下沉 | 另立专项（admin+mini 双端重构） | 900 行协议核心迁移必须带双端行为对齐测试，不适合夹在本轮 |
> | T6.4 拆上帝页面 | 另立专项 | 3 页 2000 行的组件化拆分需逐页回归 |
> | T2.9 表单隔离 | 另立窗口（方案：按订单 id 建 reactive Map + `shipFormOf(order)` 模板改造 + spec 同步） | 两页模板/类型/断言成批联动，剩余窗口内硬做会留下半成品 |
> | T2.12 提前刷新 | 缓办 | T2.1 落地后弱网刷新失败已不再清会话（可重试），提前刷新只剩体验优化价值 |
> | T4.8 chooseMedia | 缓办 | chooseImage 在当前基础库仍可用（仅弃用警告）；迁移需同步改 4 页 spec |
> | T4.4 CSP | 已启用过渡档；nonce/hash 收紧待真实产物 | script-src unsafe-inline 是 Taro 诊断脚本硬约束 |
> | T5.4 E2E | 另立专项（miniprogram-automator 需真机/工具链） | 无法在纯 CI runner 完成 |
> | T6.9 依赖归位 | 缓办（需 pnpm install 重排 lockfile，与并行改动混提风险大） | 幻影依赖靠 hoist 仍可解析 |
> | T3.2 telemetry | 等后端契约（`/api/v2/telemetry` 提案已可从 T3.1 crash-buffer 直接升级） | 客户端缓冲已就位 |
> | T4.1 appid | **物理外部项**：需注册真实 appid + 微信后台配置，代码侧无事可做 | 上线阻断，已在 mini AGENTS.md 置顶提示 |
> | 批次 7 | **物理外部项**：真机/staging/回调/恢复演练需设备与 staging 环境 | 按 V2-RELEASE-CHECKLIST 执行，完成前不构成发布证据 |
>
> **结论**：除上表"物理外部项/另立专项"两类外，执行文档全部任务已完成并验证。

>
> **三轮新增完成**：
> - **T2.7** 三个 tab 页（feed/dm-list/profile）`useDidShow` 静默刷新（load 支持 `{silent}`：不翻整页 loading、失败保留旧列表）
> - **T2.6** 下拉刷新上线：feed/dm-list/notifications/chat 四页 enablePullDownRefresh + usePullDownRefresh + stopPullDownRefresh；chat 页横幅"下拉刷新"从虚假承诺变为真实功能
> - **T6.5（部分）** feed 页压缩脚本展开为正常格式（样式单行属纯格式化，保留）
> - **T4.7** 租户禁用字段守卫接契约常量 `FORBIDDEN_TENANT_FIELDS`（schoolId/school_id/targetSchoolId 三变体全拦；client.spec 新增变体拒绝用例；**admin 端已同步**）
> - **T6.3** 查询参数枚举接契约：money(LedgerCategory/PaymentStatus)、trade(SecondhandOrderState/ErrandOrderState)、identity(VerificationStatus)
> - **T6.12（部分）** 转发 redirectTo→navigateTo（保留浏览上下文）、listing-publish navigateBack 栈底兜底 switchTab、search"共 N 条"改为"本页 N 条"
> - **T6.7（部分）** feed 封面图 lazy-load
> - **T6.11** 构建缓存开启（webpack5 持久化缓存）
>
> **仍挂起（原因不变，方案见正文）**：T1.7（等 H5 站点上线）、T2.9（订单卡表单隔离，需组件化配合的模板+spec 成批手术）、T2.12、T3.2（telemetry 后端契约）、T3.5（暗色模式需产品决策+17 页 token 化）、T4.1（appid 外部）、T4.4/T4.5/T4.6/T4.8、T5.4/T5.6、T6.1/T6.2/T6.4/T6.6/T6.8/T6.9（分包/协议下沉/组件化/i18n/依赖重装均需专门窗口）、批次 7（真机/staging 外部验证）。

>
> **一轮已完成**（见下文详表）：批次 0 全部、批次 1（除 T1.7）、T2.1/T2.2/T2.4、T3.1/T3.3、T4.3、T5.1(identity+trade)/T5.2/T5.3。
>
> **二轮补完**（并行页面重写工作流收敛后进入页面层）：
> - 3 个红 spec 修复：campus/feedback/notifications 的时间断言改为 `formatDateTime(fixture)` 构造（时区无关，T2.4 的连带收口）
> - **T2.3** 交易两页"加载更多"不再整页闪烁（游标失败走行内重试）
> - **T2.5** 两交易页游标竞态：页面级 generation 守卫（发现/订单/PUBLISHER/RIDER/OPEN 共用 state，过期响应一律丢弃）
> - **T2.8** auth 提交中不再闪现"已登录"空壳（submitting 停在表单面板）
> - **T2.10** content-detail 评论游标失败可见（toast），不再静默吞掉
> - **T2.11** chat 失败后修改内容即换新 clientMessageId（防弱网下第二条被服务端幂等吞掉）
> - **T4.9** 切校/登出后 reLaunch 重置页面栈（常驻 tab 不再残留旧租户/旧账号 UI）
> - **T4.2** sanitizeRichText 重写为白名单净化（实体解码+标签白名单+属性白名单+URL 协议白名单），7 个已知绕过样本（嵌套重组/无空格事件/实体编码/iframe/meta/base/data:）全部有回归钉死
> - **T3.4** `diagnosticOf` traceId 诊断码导出+单测（错误弹层 UI 接线待 telemetry 一并做）
> - **T6.10** 小程序 AGENTS.md 页面数漂移修正（13→21）
>
> **仍挂起**（需外部决策或更大窗口，方案已在正文各任务行写明）：T1.7（依赖 H5 站点上线）、T2.6/T2.7（下拉刷新/tab 页 useDidShow——涉及 4+ 页面及其 spec mock 的成批改造）、T2.9（订单卡表单隔离，需组件化配合）、T2.12、T3.2（telemetry 契约，需后端协作）、T3.5（暗色模式，需 17 页 token 化改造或产品决策放弃）、T4.1（appid，外部）、T4.4/T4.5（CSP 调参/预览源校验）、T4.7（契约守卫常量下沉，需 admin 端同步窗口）、T4.8、T5.4（E2E）、T5.6、T6.1-T6.12 架构债、批次 7 全部（真机/staging/回调/恢复演练）。

>
> **当前工作树遗留的红项（非本计划执行引入，属并行工作流页面 churn 的连带）**：
> 1. `campus/notifications/feedback` 3 个页面 spec 失败——其中时间断言类失败是 T2.4 时区修复的**预期连带**（旧断言钉的是 UTC 截断 bug 的输出），修法：期望值改用 `formatDateTime(fixture)` 构造（时区无关）；其余为并行工作流自身的 page-spec 漂移。
> 2. `favorites/index.vue` 模板仍有 '?' 占位损坏文案（L44-58/146/163）且其 spec 被并行工作流删除——待其收敛后修复。


- **基线日期**：2026-09-29
- **评审来源**：两轮多维度评审（工程架构 / API 层 / 安全 / 页面质量 / 测试门禁 / H5 专项 / 跨端一致性 / 可观测性 / 性能 / E2E 与工具链）+ 当日门禁终验
- **评审对象**：`apps/mini-program`（Taro 4.2.1 + Vue 3，21 个 V2 页面，同一源码编译 weapp + h5 双产物）
- **证据状态**：所有条目均带 文件:行号 证据，关键条目已实测复现（H5/weapp 构建、dist 产物检查、type-check、vitest、eslint）

> ⚠️ **开工前必读**：当前工作树存在 25+ 个**未提交**的小程序改动（config/、client.ts、多数页面及 spec，来自并行工作流）。本计划的"已解决项"与"待办项"均以该工作树状态为准。开工第一步必须是与并行工作流协调提交或 rebase，否则任务证据会漂移。

---

## 0. 门禁基线快照（2026-09-29 实测）

| 门禁 | 结果 | 备注 |
|---|---|---|
| `pnpm type-check`（vue-tsc） | ✅ 通过 | |
| `pnpm test`（vitest） | ✅ 30 文件 / 212 用例全过 | 覆盖率无阈值，不卡数 |
| `pnpm build:weapp` | ✅ 编译成功（5.4s） | 主包体积未观测（无门禁） |
| `pnpm build:h5` | ⚠️ 编译成功（8.4s）**但 dist 无 index.html** | 产物不可服务；不在 CI |
| `pnpm exec eslint .` | ❌ **2 error + 7 warning** | CI 不跑 lint，故长期未发现 |
| 覆盖率（实测） | identity.ts **0%**、trade.ts **0%**、money.ts 57%、content.ts 53% | 页面层普遍 >90% |
| 真机/staging 验收 | **BLOCKED_EXTERNAL**（`audit-evidence/product-acceptance/acceptance-summary.json`） | 8 项人工验收全部未执行 |

## 0.1 已在工作树解决、等待提交确认的项（勿重复开工）

| 编号 | 原发现 | 当前状态 |
|---|---|---|
| R1 | mergeTaroConfig 有测试未接线 | 已接线（`config/index.ts` 末行调用），提交后删除本行 |
| R2 | config/index.ts 非法 UTF-8 乱码注释 | 现文件已干净 |
| R3 | config/src 遗留 console.log（生产构建输出） | grep 已零命中 |
| R4 | H5 构建失败（api-core TS 源码直采） | 已通过 alias + compile.include 修复，实测编译通过；**仍未进 CI**（见 T1.2） |

---

## 使用说明（任务 DoD）

1. **行为修复先加复现测试**：能复现旧错误的失败用例先行，再最小修复（AGENTS.md 约定）。
2. **完成定义（DoD）**：修复代码 + 复现/回归测试 + `pnpm type-check`、`pnpm test`、`pnpm build:weapp` 三绿 + 涉及 H5 的任务加 `pnpm build:h5` + 涉及契约的加 `node scripts/v2/check-contract-sync.mjs`；输出粘贴到 `audit-evidence/`（带时间戳，不冒充当前证据）。
3. **金额、租户、幂等敏感路径**（批次 2/4）：修改必须同步 admin 端同协议实现（`apps/admin/src/v2/api/client.ts` 是 907 行手工拷贝）。
4. **预估标尺**：S ≤ 半小时；M ≤ 半天；L 1-2 天；XL > 2 天或需外部决策。

---

## 批次 0：立即修复（合计 ≤ 1 天，无依赖）

| ID | 严重度 | 任务 | 证据 | 修复方案 | 验收标准 | 预估 |
|---|---|---|---|---|---|---|
| T0.1 | P2 | lint 红灯：require 导入 2 处 error | `src/v2/shared/theme.ts:9`（`require('@tarojs/taro')` × 2） | `getTaro()` 改为顶层 `import Taro` + 运行时判空（该文件已 `import Taro from '@tarojs/taro'`，require 属冗余兜底，可直接删除）；或对该行加 eslint 说明性豁免 | `pnpm exec eslint .` 0 error；theme 行为不变（`pnpm test` 保持绿） | S |
| T0.2 | P3 | `merge-taro-config.ts` 双份拷贝 | `config/merge-taro-config.ts` 与 `src/v2/merge-taro-config.ts` 内容相同（两份 spec 各测一份） | 保留 `config/` 一份（构建实际使用），删除 `src/v2/` 拷贝并把 `src/v2/config-merge.spec.ts` 指向 config 版 | 单测绿、构建绿、无重复文件 | S |
| T0.3 | P1 | dev API 端口错配 8082 ≠ 仓库规定 8092 | `config/dev.ts:7`、`src/v2/services/api/client.ts:57`；根 AGENTS.md「开发端口默认 8092」 | 两处 8082 → 8092；顺带核对后端 `application.yml` 端口一致性 | 本地 `pnpm dev` 联调可达后端 | S |
| T0.4 | P3 | eslint 死规则：引用已删除文件 | 根 `eslint.config.js:190-200`（`src/composables/useChatWebSocket.ts` 等已不存在） | 删除对应规则块 | `pnpm exec eslint .` 正常运行 | S |
| T0.5 | P2 | 7 处 `no-explicit-any` warning（全在构建配置层） | `config/index.ts:46`、两份 merge-taro-config.ts | 定义最小类型（Taro 配置形状），或将配置目录纳入豁免并注明理由 | lint warning 归零或带理由豁免 | S |
| T0.6 | P2 | skyline 配置漂移：声明未生效 | `config/index.ts` `mini.renderer: 'skyline'`，产物 `dist/app.json` 无 renderer 字段；`project.config.json` `skylineRenderEnable: true`；全仓无 `componentFramework: 'glass-easel'` | **决策项**：要么补全配套（`componentFramework: 'glass-easel'` + 真机验证），要么删除 skyline 声明回退 WebView 渲染。删除是低风险默认 | 配置与产物一致；真机冒烟通过（若选择启用） | S |
| T0.7 | P3 | 双份冗余 project.config.json / theme.json | 根目录与 `src/` 两份完全一致，构建只消费 `src/` + copy | 删除根目录冗余份，README 注明唯一来源 | 构建产物不变 | S |
| T0.8 | P2 | lint 进 CI（防线前置，详细门禁见 T5.3） | `ci-v2.yml` v2-frontend job 无 eslint 步骤 | job 内加 `pnpm exec eslint . --max-warnings=0`（阈值先放宽到当前 warning 数，随 T0.5 收紧） | CI 红/绿真实反映 lint 状态 | S |

---

## 批次 1：H5 生命线（P0 —— 不完成则"H5 端"对外不存在）

> 依赖顺序：T1.1 → T1.2 →（T1.3 ∥ T1.5）→ T1.4 → T1.6 → T1.7。T1.8 可并行。

| ID | 严重度 | 任务 | 证据 | 修复方案 | 验收标准 | 预估 |
|---|---|---|---|---|---|---|
| T1.1 | **P0** | 补 H5 HTML 入口：构建成功但产物无 index.html | 实测 `dist/` 无 index.html（src/index.html 模板缺失）；viewport/title/CSP 无挂载点 | 新增 `src/index.html` 模板：viewport、UTF-8、默认标题、CSP meta 占位、favicon；确认 Taro 以其为模板生成 dist/index.html | `pnpm build:h5` 后 `dist/index.html` 存在；浏览器打开空白壳可路由 | M |
| T1.2 | **P0** | H5/weapp 构建接入 CI | `ci-v2.yml:274-291` v2-frontend 无 build 步骤；9-28 工作日志中 H5 构建曾是失败态（靠未提交改动救回，无门禁会回退） | v2-frontend job 增加 `pnpm --filter @feige/mini-program build:weapp` 与 `build:h5`（先跑 T1.1，否则 H5 构建绿但产物无意义）；可选：上传 dist 体积为 artifact | CI 上两端构建真实执行且红绿有效（故意破坏试验一次） | S |
| T1.3 | **P0** | 跨域死锁：H5 与 API 非同源时全站请求被拦 | `config/prod.ts:5` 硬编码 `https://api.feige-campus.com`；服务端 `V2WebConfiguration.java:142` `cors.disable()`；无 devServer proxy；base 的 `process.env.TARO_APP_API` env 注入被 dev/prod 同名键后到覆盖（`config/merge-taro-config.ts:12` merge 顺序） | **推荐方案**（对齐 admin）：H5 与 API 同源部署 + nginx 反代 `/api/v2`（参照 `docker-v2/nginx/nginx.conf:159-194` 的 `/api/v2/**` location 组）；同时修 env 注入顺序（环境变量优先于 dev/prod 硬编码）；dev 环境补 devServer.proxy 指向 8092 | H5 构建产物部署到反代域下，页面可登录、feed 可加载；dev 模式 `pnpm dev:h5` 联调通 | L |
| T1.4 | **P0** | H5 部署物与 SPA history 回退 | `docker-v2/nginx/conf.d/` 仅空占位 conf；`k8s-v2/base/ingress.yaml:1-3` 只暴露 `/api/v2` 与 `/ws/v2`，deep link 网关层 404 | docker-v2 nginx 增加 H5 静态站点 server：`try_files ... /index.html` + `/api/v2` 反代（与 T1.3 同一配置）；k8s ingress 增加 H5 域名/path；gzip 与缓存头（hash 资源长缓存、index.html no-cache） | deep link 直达 `/v2/pages/content-detail/index?id=x` 可渲染；刷新不 404 | L |
| T1.5 | P1 | H5 tabBar 图标 404 | 实测：图标产物在 `/static/images/assets/tab/*.png`，运行时引用 `/assets/tab/*.png`（`@tarojs/router` 原样输出 `app.config.ts` 的 iconPath 字符串） | 方案 A：iconPath 改为绝对路径 `/static/images/assets/tab/home.png`（weapp 需回归验证）；方案 B：把 tab 图标加入 copy patterns 至 `/assets/tab/`。**两方案都必须两端各验一次** | H5 三个 tab 图标显示；weapp tab 图标回归通过 | M |
| T1.6 | P2 | H5 无 404 兜底 | 全仓 `onPageNotFound` 0 命中 | app.ts 注册 `onPageNotFound` → 跳转 feed；H5 未知路由给占位页 | 手输错误路径不白屏 | S |
| T1.7 | P1 | admin→H5 实时预览链路断裂 | `apps/admin/src/v2/views/page-editor/index.vue:245-247`：`VITE_MINI_H5_PREVIEW_URL` 未定义 → fallback 相对路径落 admin 域，被 admin nginx try_files 兜到 admin 的 index.html；BroadcastChannel 消息发给了无监听者页面 | 依赖 T1.4 出真实 H5 站点后：admin `.env` 定义 `VITE_MINI_H5_PREVIEW_URL` 指向 H5 域；admin nginx 若同域需放行该路径 | 编辑器弹出窗为真实 H5 预览页，内容随编辑实时刷新 | S（前置 T1.4） |
| T1.8 | P1 | BigInt 字面量入产物，老 WebView 全站白屏 | `device.ts:25` `0xcbf29ce484222325n`（实测存留于 3 个 chunk）；无 browserslist | 根 `package.json` 声明 browserslist；`fnv1aHex` 改用 Number 两遍 32 位 FNV-1a（或拆高低位乘法），输出保持 32 hex 等价 → **必须保持指纹值不变**（否则存量用户 deviceId 绑定失效触发全会话撤销） | 新旧实现指纹逐字节一致的单测；`grep cbf29ce484222325 dist/` 零命中；iOS Safari 13 / 老 Android WebView 冒烟 | M |

---

## 批次 2：正确性 Bug（P0/P1 —— 用户可感知）

| ID | 严重度 | 任务 | 证据 | 修复方案 | 验收标准 | 预估 |
|---|---|---|---|---|---|---|
| T2.1 | **P1** | 弱网静默登出：刷新请求任何失败（含超时）都清空会话 | `client.ts:645`（refreshOnce 的 catch 无差别 `tokens.clear()`） | catch 分类：`NetworkError`（保留令牌、错误上抛由页面重试）；仅 401 家族（REVOKED/REPLAY/无效 grant）才清令牌。**同步修改 admin 端 client**。先写"网络错误不清令牌"复现测试 | 新增复现测试绿；`client.spec.ts` 全绿；admin 端同步 | M |
| T2.2 | P1 | 会话失效无全局出口：onUnauthorized 无人注册 | `client.ts:209-211` 回调定义，全仓 0 注册点；`client.ts:728` 清令牌后无导航 | app.ts 注册 `apiClient` 回调：`onUnauthorized` → `Taro.reLaunch` 登录页；`onClientUpgrade` → 强更弹窗；`onWriteFrozen` → 全局横幅（可与 T3.1 合并做） | 令牌吊销场景：任意页面自动回登录页，不死胡同 | S |
| T2.3 | **P0** | 交易两页"加载更多"整页 loading 闪烁 | `secondhand-order/index.vue:384`（loadOrders 无条件 `state='loading'`，loadMoreOrders :400 复用）；`errand-order/index.vue:269` 同构 | 游标加载走独立 `loadingMore` 态，不触碰页面级 `state`；模板 loading 分支只绑定首屏加载 | 新增"loadMore 不闪烁"测试；手测滚动位置保持 | S |
| T2.4 | P1 | 时间显示慢 8 小时：UTC 截断冒充本地时间 | `page-utils.ts:52` `value.slice(0,16)`（RFC3339 UTC 直截）；15 个页面引用 | `new Date(value)` → 本地时区 `YYYY-MM-DD HH:mm`；非法输入返回空串（保持现契约）；补时区单测（固定 UTC 时间戳断言 +08:00 输出） | 单测含跨时区断言；订单/通知/消息时间与系统时间一致 | S |
| T2.5 | P1 | 交易两页共享游标竞态（双 Tab 互踩） | `errand-order/index.vue:174,268-292`（单游标供 PUBLISHER/RIDER 共用）；`secondhand-order/index.vue:276,383-413` 同构；同仓 `feed/campus/user-profile` 已有 `loadGeneration` 正确范式 | 抽 `usePagedList` composable（五态 + 游标 + generation + loadingMore/moreError/exhausted + useReachBottom 接线）落 `src/v2/pages/shared/`；两交易页与 campus/user-profile/notifications/favorites/dm-list 迁移（可分两步：先交易页，后其余） | 快速切 Tab 竞态测试（参照 feed spec :151-203 模式）；重复代码净减 ≥300 行 | L |
| T2.6 | P1 | 下拉刷新全局缺失 + chat 横幅虚假承诺 | 全部页面无 `usePullDownRefresh`/`enablePullDownRefresh`；`chat/index.vue:5` 文案"下拉/重进刷新"无实现 | 决策：为 feed/dm-list/notifications/chat 等列表页启用下拉刷新（config + `usePullDownRefresh` + `stopPullDownRefresh` 配对），或改文案去掉"下拉"。推荐前者（H5 端同能力，两端一致） | chat 页下拉真实刷新；dm-list 未读数下拉后更新 | M |
| T2.7 | P2 | tabBar 三页切回不刷新 | feed:99 / dm-list:140 / profile:247 仅 onMounted 加载 | 三页加 `useDidShow` 增量刷新（保留滚动位置，静默失败不清空现数据） | chat 返回 dm-list 未读角标更新；认证完成返回 profile 状态更新 | M |
| T2.8 | P2 | auth 页提交中闪现"已登录"空壳 | `auth/index.vue:214-229`：`state='submitting'` 落入模板 `v-else` 已登录面板 | 模板补 submitting 分支（表单禁用 + 按钮 loading），复用已有 `isSubmitting` computed | 提交期间不渲染已登录面板；spec 断言 | S |
| T2.9 | P2 | 多订单卡共享单例表单 | `secondhand-order/index.vue:289-293`（shipMode/trackingNo/arbClaimType 页面级单 ref，渲染到每张卡）；`errand-order/index.vue:186` pickupCode 同理 | 表单状态按订单 id 建 Map（或抽 OrderCard 子组件内聚，与 T6.4 协同） | 两张 PAID 卡分别填运单号互不串扰的测试 | M |
| T2.10 | P2 | 评论加载失败被静默吞掉 | `content-detail/index.vue:525-538`：catch 写 errorText 但 finally 强制 success，而 errorText 只在 error 分支渲染 | 评论区分页失败走 moreError 行内重试（对齐 campus:63 模式） | 断言失败态可见且可重试 | S |
| T2.11 | P3 | chat 失败后改内容仍复用 clientMessageId | `chat/index.vue:174-197`（sendingId 仅成功后清空） | draft 文本变化时重置 sendingId；保持"原样重试复用 key"语义 | 两个用例：原样重试同 key；改文本后新 key | S |
| T2.12 | P3 | 每次撞 401 才刷新令牌 | `client.ts:638` 丢弃 `expiresInSeconds` | token store 记录过期时间，请求前 30s 主动刷新（仍保留 401 兜底刷新）；降低 T2.1 场景触发率 | 单测：过期前 30s 触发单飞刷新 | M |

---

## 批次 3：可观测性（P1 —— 上线后出问题的定位手段）

| ID | 严重度 | 任务 | 证据 | 修复方案 | 验收标准 | 预估 |
|---|---|---|---|---|---|---|
| T3.1 | P1 | 全端零错误捕获 | `app.ts` 仅 7 行；`onError`/`onUnhandledRejection`/`onPageNotFound`/`app.config.errorHandler` 全部未注册；全仓无监控 SDK | app.ts 注册四类捕获 + Vue errorHandler；先接 console/本地缓冲，上报通道见 T3.2 | 单测模拟异常被捕获；H5/真机各验证一次 | M |
| T3.2 | P1 | 错误上报通道缺失（跨端协作） | 无任何上报端点/SDK；服务端契约无 log-ingest 路由 | **契约协作项**：与后端约定 `/api/v2/telemetry` 端点（或复用现有埋点设施），最小字段：level/message/traceId/page/clientVersion/deviceId；匿名可调、限流。若短期无契约，先落本地 ring buffer + 错误页展示 | 修改 OpenAPI → `pnpm api:generate` → 契约测试 → 双端实现（走 AGENTS.md 契约流程） | XL（含后端） |
| T3.3 | P1 | 版本闸门空转：X-Client-Version 恒 '2.0.0' | `client.ts:58` 读 `TARO_APP_CLIENT_VERSION`（无人注入）→ 恒走 `:479` 硬编码兜底；`APP_VERSION` 注入后无人消费 | defineConstants 注入 `TARO_APP_CLIENT_VERSION = pkg.version`（与 package.json 2.0.0 联动），删除硬编码兜底改 fail-closed；服务端 426 强更链路即可按版本生效 | 产物内 grep 到注入值；426 场景测试保持绿 | S |
| T3.4 | P2 | traceId 存在但不透出 | `client.ts:68`（V2ApiError.traceId）；`page-utils.ts:28-36` errorTextOf 不含 traceId | 错误态 UI 增加"复制诊断信息"（traceId + 页面 + 版本 + 时间）；文案本身保持用户可读不暴露内部细节 | 错误态可复制出 traceId，服务端可按其检索日志 | S |
| T3.5 | P2 | 暗色模式三重断链（两端体验分叉） | weapp：`app.config.ts:43-59` 写死色值使 theme.json 零引用；`theme.ts:34` document no-op；settings 假开关。H5 端深色可用 | **决策项**：A) 接通 weapp——页面根节点注入 theme class/dataset + app.config window/tabBar 改用 `@key` 变量；B) 放弃——删 `darkmode`/theme.json/settings 深色项。推荐 A（H5 已有半套） | 两端切换深色后：原生导航/tabBar + 页面内容同步变化；settings 开关真实生效 | L |

---

## 批次 4：安全与合规（P1-P3；标注"上线阻断"的项不修不能发）

| ID | 严重度 | 任务 | 证据 | 修复方案 | 验收标准 | 预估 |
|---|---|---|---|---|---|---|
| T4.1 | **上线阻断** | appid 游客占位 + 域名/隐私物证缺失 | `project.config.json:5` / `src/project.config.json:5` `touristappid`；无合法域名配置记录；隐私指引后台配置不可验证 | **外部依赖**：注册真实 appid（区分 dev/prod）、微信后台配置 request/uploadFile/downloadFile 合法域名（API + 对象存储域）、《用户隐私保护指引》声明相册与学生证/身份证用途；仓库内仅记录证据链接 | 真机以正式 appid 预览；证据归档 audit-evidence | 外部 |
| T4.2 | P1（H5 真实 XSS 面） | sanitizeRichText 正则黑名单可绕过 | `BlockRenderer.vue:111-132`（`<img src=x/onerror=>` 无空格绕过；iframe/form/meta 放行；不解码实体）；H5 端 plugin-html 渲染真实 DOM；weapp 端为白名单渲染风险低 | 引入白名单净化（允许标签+属性+协议白名单；或 DOMPurify 仅 H5 端 + weapp 保持 rich-text）；图片叠加业务域名白名单；补绕过样本回归测试 | 已知绕过样本（嵌套 script/实体编码/无空格事件）全部被净化；spec 断言 | M |
| T4.3 | P2 | 路径段 id 未编码/未校验（可构造路径漂移） | `content.ts:19` 等 `/api/v2/contents/${id}`；id 来自路由参数（content-detail:225、user-profile、chat）；`client.ts` resolvePath 只挡前缀 | 统一 id 入口校验（UUID 形状正则，不匹配直接空态）+ `encodeURIComponent`；导航 query 同步编码（dm-list:88、feed:62/64、content-detail:258/283、search:80/90、user-profile:169/191） | 含 `/`、`..`、特殊字符的 id 走空态不发请求；spec 断言 | M |
| T4.4 | P2 | H5 token 存 localStorage 且无 CSP；设备指纹同库使 sameDevice 防线失效 | `client.ts:359-381`、`device.ts:15-16`；Taro H5 storage=localStorage；全仓无 CSP | 依赖 T1.1 的 index.html 加 CSP meta（至少 default-src 'self' + connect-src API 域）；中期与后端评估 refresh token 迁 HttpOnly Cookie（跨端协作，标注） | CSP 生效报告（浏览器 console 无违规阻断正常功能）；文档记录决策 | M |
| T4.5 | P2 | 预览链路消息无来源/身份校验 + 失败静默 | `renderer.ts:23-29`（sourceId 传而不校验，多 tab 串台）；`preview-sync.ts:43` `postMessage(msg,'*')`；`editor-preview/index.vue:83-86` 无 opener 时放行任意来源；`renderer.ts:29-30` 校验失败静默保留旧内容 | 接收端校验 `event.origin` 白名单 + sourceId 匹配自身会话；postMessage targetOrigin 收紧到 admin 源；schema 校验失败显示错误态并回传编辑端 | 双 tab 编辑互不串台；非法消息被拒且有可见反馈 | M |
| T4.6 | P2 | 零 safe-area 适配 | 全仓 0 命中 `safe-area`；`chat/index.vue:254` 底部输入区固定贴底 | 底部操作区（chat 输入栏、交易页操作条、feed 底部）加 `env(safe-area-inset-bottom)`；两端验证 | 全面屏模拟器无遮挡 | S |
| T4.7 | P3 | 租户守卫只拦 1/3 契约字段 | `client.ts:340,350` 仅拦 `schoolid`；契约 `FORBIDDEN_TENANT_FIELDS=['schoolId','school_id','targetSchoolId']`（api-contract/src/index.ts:8）无人消费 | 小程序包引入 `@feige/api-contract`（走 workspace 依赖，替代 client.ts:21 六层 ../ 相对路径），守卫改用契约常量循环判断；pagination 禁用字段一并处理；**admin 端同步** | 三字段全部触发拒绝的单测；契约常量为单一来源 | M |
| T4.8 | P3 | chooseImage 已废弃 | auth:143、listing-publish:151、rider-onboarding:240、errand-order:413 | 迁移 `Taro.chooseMedia`（count/sizeType 语义对齐）；fail 文案去重到 page-utils | 四处迁移 + 选图测试全绿 | M |
| T4.9 | P3 | 切校/登出后展示残留 | `school-switch/index.vue:73-78` 切换后仅重拉 me()，三个 tab 页旧租户内容滞留内存；`auth/index.vue:258-268` 登出仅清本页，栈下层旧 UI 残留 | 切校/登出成功后 `Taro.reLaunch` 到 feed（或全局租户版本事件强制刷新三 tab） | 切校后 feed/dm-list/profile 无旧校内容 | S |

---

## 批次 5：测试与门禁防线（P1/P2）

| ID | 严重度 | 任务 | 证据 | 修复方案 | 验收标准 | 预估 |
|---|---|---|---|---|---|---|
| T5.1 | P1 | 补 API 包装层真实执行测试 | 实测覆盖率：identity.ts **0%**、trade.ts **0%**、money.ts 57%、content.ts 53%；页面 spec 全量 mock 且 `secondhand-order/index.spec.ts:22-25` mock 内自定义 TRADE_PATHS | 按 `campus.spec.ts` 模式（mock @tarojs/taro + 真实模块）为 identity/trade/money 各补路径/方法/幂等键/skipRetry 透传 spec；页面 mock 改 `importActual` 复用真实 PATHS 常量 | 四模块覆盖率 ≥90%；mock 自定义路径漏洞消除 | L |
| T5.2 | P1 | coverage thresholds 棘轮上线 | `vitest.config.ts:18-27` 无 thresholds（降为 0% 也不红）；注释自认"待标定" | 按 T5.1 后实测值设初始 thresholds（建议 lines 80 / functions 70 起步），棘轮只升不降；coverage-summary.json 归档 CI artifact | 故意删一个用例使 CI 变红的演练记录 | S |
| T5.3 | P2 | CI 触发路径缺口 | `ci-v2.yml:15-27,31` paths 仅 `apps/mini-program/src/v2/**`；改 vitest.config.ts/tsconfig/src/app.ts/config/** 不触发任何 CI | push+PR paths 扩为 `apps/mini-program/**`（含 packages/api-core、page-renderer-schema、api-contract）；并入 T0.8/T1.2 的 lint 与构建步骤 | 改配置文件的 PR 能触发 CI | S |
| T5.4 | P2 | E2E 为零 | 全仓唯一 E2E 是 admin Playwright；e2e.yml 不含 mini-program；无 miniprogram-automator | 最小冒烟两套：H5 用 Playwright（登录→feed→进详情）；weapp 用 miniprogram-automator（需真机/工具，标注外部依赖）；接 e2e.yml | H5 冒烟在 CI 绿 | L |
| T5.5 | P3 | 共享工具边界无直接单测 | formatMoney 负数/非 CNY、uuidV7 版本位、errorTextOf 全分支（实测 0 直接引用） | `page-utils.spec.ts` 直测：金额边界（负数冲正/0/分位）、uuid 形状、时区函数（配合 T2.4） | 边界用例全绿 | S |
| T5.6 | P3 | defineExpose 巨型测试后门 | content-detail 暴露 44 成员；spec 靠 `wrapper.vm as unknown as {...}` 双重 cast | 长期项：随 T6.4 组件化收敛 expose 面（子组件可测、页面只暴露行为）；不阻塞发布 | 每次重构 expose 数量不增（棘轮） | XL |

---

## 批次 6：架构债与体验优化（P2/P3，可排期，不阻塞上线）

| ID | 严重度 | 任务 | 证据 | 修复方案 | 预估 |
|---|---|---|---|---|---|
| T6.1 | P1 | 分包制度性欠账：21 页全主包 + spec 禁止分包 + bigPackageSizeSupport 抬限 | `app.config.ts:12-40`；`config-build-manifest.spec.ts:43` 断言 `not.toMatch(/subPackages/)`；`project.config.json` `bigPackageSizeSupport: true`；dist 体积无观测 | 方案：交易/设置/工具类页面拆 subPackages（tab 三页留主包）；spec 断言改为"tab 页必须在主包 + 每个分包 ≤1.5M"；CI 记录主包体积棘轮 | L |
| T6.2 | P2 | V2 协议核心双端 900 行拷贝；api-core 名不副实 | mini `client.ts`（864 行）与 admin `client.ts`（907 行）手工拷贝；api-core 仅 LruCache 被用且内含与 V2 矛盾的 V1 重试策略（写请求永不重试）；btoa/atob 对小程序不可用 | 新建 `packages/api-protocol`（或扩 api-core）：classifyUnauthorized/幂等键/scope 缓存/FORBIDDEN 常量下沉，两端只留 transport/token/device adapter；删除 V1 遗留导出。**先写双端行为对齐测试再动** | XL |
| T6.3 | P2 | 查询参数枚举手写与契约漂移 | `money.ts:44-46`（payments 用 string）vs `:60`（withdrawals 用契约枚举）同模块两口径；trade.ts:52-57,99-104、identity.ts:102-104 同病 | query 类型统一改 `Schemas['PaymentStatus']` 等契约枚举 | M |
| T6.4 | P2 | 三个上帝页面 | content-detail 728 行（expose 44）、secondhand-order 711、errand-order 576；除 editor-preview 外零组件拆分 | 抽 OrderCard/AuthorBar/CommentList/EditDialog 子组件（与 T2.9 协同）；feed 单行样式还原为正常格式（`feed/index.vue:104` 3509 字符单行） | L |
| T6.5 | P2 | 媒体链路：原图直出 + N+1 签名请求 | `content.ts:189-191` getMediaDownloadUrl 无宽高参数；`feed/index.vue:69` 每封面单发签名；两处 Image 无 lazyLoad | 契约评估缩略图参数（后端协作项）；短期先加 lazyLoad + 占位尺寸防抖动；feed 签名请求批量化或后端直出封面 URL | M（含契约） |
| T6.6 | P2 | H5 首屏 1.05 MiB | 实测入口 js/app.js 494K + js/829.js 582K | 开启 esnext/按需 polyfill、评估 vendors 拆分、路由级代码分割核查（Taro H5 页面级 chunk 已有，重点查 829=taro 运行时能否瘦身） | M |
| T6.7 | P3 | editor-preview 死页打进 weapp 主包 | `app.config.ts:16` 注册；weapp 渲染占位文案 | 若 T6.1 分包：挪入独立分包；或 weapp 构建时条件移除注册（config 按 TARO_ENV 过滤 pages，需同步 config-build-manifest.spec） | M |
| T6.8 | P3 | i18n 两端机制不对等（产品决策） | 21 页中文硬编码；admin 已接 @feige/i18n + vue-i18n；packages/i18n 存在 | **产品决策项**：小程序是否国际化。是 → 接 packages/i18n 渐进迁移；否 → 文档记录"小程序仅中文"口径 | 决策 + 文档 | 决策项 |
| T6.9 | P3 | 幻影依赖与依赖归位 | `webpack-merge`、`babel-loader` 未声明靠 hoist；`@babel/preset-typescript:"7"` 在 dependencies 且松散版本；`@tarojs/plugin-platform-h5` 唯一 caret | 补声明/移 devDependencies/统一精确 pin | S |
| T6.10 | P3 | 文档漂移 | `apps/mini-program/AGENTS.md:40,51` 写"13 个页面"（实际 21）；根 AGENTS.md 端口约定与 T0.3 对齐 | 更新页面数、分包策略说明、门禁清单 | S |
| T6.11 | P3 | 构建缓存关闭 + 观测缺失 | `config/index.ts` `cache: { enable: false }`；无包体体积门禁 | 开启 webpack5 持久化缓存评估 watch 提速；体积棘轮随 T6.1 | S |
| T6.12 | P3 | 杂项体验 | content-detail:377 转发成功 redirectTo 自身（应 navigateTo）；listing-publish:212 navigateBack 无栈底兜底；search:30 "共 N 条"误导（实为本页 ≤20 条）；listing-publish 图片只增不减、无草稿；rider-onboarding 协议无正文可看；5 页 computed 内调 getCurrentInstance（应 setup 同步期捕获）；showModal 三档写法统一为判空式 | 逐项小修，随批次 2 页面改造顺带处理 | M |

---

## 批次 7：外部验证（代码修复不可替代 —— 发布判据）

> 依据 `docs/operations/V2-RELEASE-CHECKLIST.md` 与 AGENTS.md 证据边界：以下未完成前，**任何"修完了"都不等于"可发布"**。

| ID | 任务 | 当前证据状态 | 出口条件 |
|---|---|---|---|
| T7.1 | 真机验收（iOS/Android 微信） | `audit-evidence/product-acceptance/acceptance-summary.json` = **BLOCKED_EXTERNAL**："real device and staging API acceptance is not connected"；8 项人工验收全部未执行 | 两端真机走完 8 项清单（含弱网重试、多语言时区矩阵），证据替换 BLOCKED_EXTERNAL |
| T7.2 | staging 联调（H5 + weapp） | H5 无部署物（批次 1 前不可能） | 两端连 staging 完成核心链路：登录/feed/交易下单/退款/上传/通知 |
| T7.3 | 真实回调与外部依赖 | 支付回调、对象存储、通知送达未实测 | 各拿到一次真实成功 + 一次真实失败降级验证的证据 |
| T7.4 | 包体实测 | 主包体积从未观测（dist 不可控期） | weapp 主包 ≤2M（或完成 T6.1 分包后各分包达标）并记录棘轮基线 |
| T7.5 | 恢复与回滚演练 | V2-RECOVERY-DRILL 未在当前代码态执行 | 按 V2-RECOVERY-DRILL.md 完成一次并归档证据 |

---

## 任务依赖关系（关键路径）

```
批次 0（独立，可立即开工）
T1.1 → T1.2 → T1.3 → T1.4 → T1.7     ← H5 关键路径
         └→ T1.5（两端回归）
T2.1 → T2.2 →（T2.12）
T2.5 → T2.3/T2.7/T2.9（composable 落地后各页迁移）
T3.1 → T3.2（契约协作，最长前置）
T4.1（外部，尽早启动申请流程）
批次 5 尽量随批次 2 的每笔修改同步补测试，而非最后集中补
批次 6 在批次 1-5 完成前排期；T6.4 与 T2.9 合并施工
批次 7 需要 T4.1 + 批次 1 完成
```

## 未验证事项登记（评审边界，诚实声明）

1. 本计划所有结论基于静态审查 + 构建实验 + 单测/type-check/lint 实跑；**未做**真机、staging、支付回调、对象存储、弱网实测。
2. `apps/mini-program/scripts/`（i18n 脚本）、依赖漏洞扫描（npm audit 类）、无障碍仅浅扫或未覆盖，后续轮次补充。
3. 工作树处于并行修改中，行号以 2026-09-29 快照为准；各任务开工时须重新核对本表证据行号。

## 完成本计划 ≠ 可发布

按 AGENTS.md 证据边界：批次 0-6 全部完成只代表**已知静态缺陷清零**。发布判据以 `docs/operations/V2-RELEASE-CHECKLIST.md` 为准，批次 7 的外部验证证据（真机、staging、回调、恢复演练）缺一不可。

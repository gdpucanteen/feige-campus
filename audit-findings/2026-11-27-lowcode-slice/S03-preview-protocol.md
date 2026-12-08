# S03 画布与预览协议（iframe / postMessage / 草稿预览 / 设备预设 / 预览性能）

- 审查日期：2026-11-27
- 审查方式：逐文件静态审读 + 实跑相关测试子集 + Node 微基准 + 全仓 grep 取证；未做真机/浏览器人工走查，未接 staging 复测（见"未能验证"）。
- 审查入口：`apps/admin/src/v2/views/page-editor-v3/index.vue`、`preview-sync.ts`、`preview-message-guard.ts`、`packages/api-contract/src/lowcode/preview-channel-v3.ts`、`apps/mini-program/src/v2/pages/editor-preview-v3/*`、`apps/mini-program/src/v2/pages/lowcode/index.vue`、路由/nginx/构建配置。
- 基线对照：`audit-findings/2026-11-27-lowcode-editor-review.md` P2-1（只能 H5 预览、设备预设只改宽度）、P2-8（同源 iframe 残留风险）。本片对两条均做了协议层深化/部分修正。

## 摘要块

- 切片：S03 画布与预览协议
- 结论一句话：协议链路工程闭环（双通道路由、origin/source 守卫、revision 单调拒收、类型守卫齐全、34 个相关用例全绿），但**缺握手/ack/重传、命令通道无幂等键、同源 iframe 共享凭据域、预览与真机在数据/外壳/字体/安全区上存在系统性所见非所得**；未发现可直接利用的注入点，不判 P0。
- 发现计数：P0 × 0，P1 × 4，P2 × 14；其中新发现 16 条，修正/深化旧结论 2 条（P2-1、P2-8）
- Top3 必须修的：
  1. S03-09 卸载时 `window.addEventListener('message', ...)` 未改 removeEventListener，监听器随路由往返泄漏
  2. S03-01 协议无 ready/ack/版本号与断线重放，预览晚挂载或中途失联即空态/停帧，无基线拉取
  3. S03-03 同源 iframe 共享凭据域：refreshToken 落 localStorage 对画布脚本可读，渲染层一旦出注入即整族失守
- 跨片线索：与 S04（渲染器一致性：editor-shell 分支、render-issue 上报）、S05（草稿/鉴权与令牌存储）、S12（门禁与构建产物剥离）互相影响；同源 iframe 凭据域结论依赖 S05 对令牌存放事实的核对。

### 自检表（规范 §3）

| 硬指标 | 达成 |
| --- | --- |
| 发现 ≥15 | 18 条（P1×4，P2×14） |
| 新发现/实质修正 ≥8 | 新 16 + 修正 2（编号见各条 `[新]`/`[修正]`） |
| 可执行证据 ≥5 | 6 组：三测试子集实跑、Node 微基准、全仓 grep（postMessage/sandbox/version/ready）、行号核验、路由与 nginx 配置核验、CSS 几何核验 |
| 矩阵/清单 | 见 §1 消息协议矩阵 |
| 未能验证一节 | 见 §6 |
| 本片验收标准 | 见 §7 |

---

## 1. 消息协议全貌（矩阵 + 逐条结论）

### 1.1 消息类型矩阵（发送方 → 接收方 → 通道 → 校验 → 失败处理）

| 消息 type | 方向 | 传输通道 | 接收侧校验 | 失败/拒收处理 | 幂等/顺序 |
| --- | --- | --- | --- | --- | --- |
| `lowcode-v3-document` | 编辑器 → 预览 | BroadcastChannel + popup `window.postMessage`（`preview-sync.ts:39,44`） | `isLowcodePreviewMessage`：type/global/pageKey/theme/sourceId/revision 类型 + 全量 `validateLowcodePageSchema` + pageKey 一致；`getLowcodePreviewState` 再校 sourceId 与 `revision > currentRevision`（`preview-channel-v3.ts:58-85`） | 校验不过 `return null`，预览停留上一帧；旧 revision 拒收 | revision 单调递增防旧帧覆盖；无消息序号；同通道 FIFO |
| `lowcode-v3-select` | 编辑器 → 预览 | 同上 | 类型守卫 + sourceId 匹配（`index.vue:171-175`） | 不匹配 sourceId 静默忽略 | 无 revision；后到先得 |
| `lowcode-v3-arm-insert` | 编辑器 → 预览 | 同上 | 类型守卫 + sourceId；componentType/Version 必须成对 null 或成对非空（`preview-channel-v3.ts:306-317`） | 半设置状态拒收 | 一次性预备，drop 后清空（`index.vue:205-207`） |
| `lowcode-v3-tap` | 预览 → 编辑器 | BroadcastChannel + `window.opener.postMessage`（`editor-preview-v3/index.vue:181-182`；noopener 下 opener 分支休眠） | window 通道：origin 精确相等 + 有句柄时校 source（`preview-message-guard.ts:23-31`）；channel 通道：sourceId 比对（`index.vue:1864`） | 不可信来源不进 `acceptCanvasTap` | 非幂等（触发选区变更）；无 messageId 去重，见 S03-02 |
| `lowcode-v3-move` | 预览 → 编辑器 | 同上 | 守卫：sourceId/nodeId/targetParentId 非空，beforeNodeId null 或非空串（`:218-224`）；编辑器再 sourceId（`:1871`） | 拒收；移动失败弹 warning | 非幂等；无去重键，见 S03-02 |
| `lowcode-v3-insert` | 预览 → 编辑器 | 同上 | 守卫：sourceId/componentType/componentVersion/targetParentId 非空（`:319-326`）；编辑器 sourceId（`:1879`） | 拒收；addNode 失败弹 warning | **非幂等**；无去重键，见 S03-02 |
| `lowcode-v3-resize` | 预览 → 编辑器 | 同上 | 守卫：px 正则 `^\d{1,5}px$`，至少一维非 null（`:226-236`）；编辑器 sourceId（`:1891`） | 拒收 | 样式写值重复投递结果相同（自然幂等） |
| `lowcode-v3-absolute-move` | 预览 → 编辑器 | 同上 | 同 resize（`:238-246`）；编辑器 sourceId（`:1898`） | 拒收 | 同上 |

### 1.2 协议要素核对（对应必答问题 1）

- **版本字段**：无。消息体（`preview-channel-v3.ts:7-15`）不含 `version`/`protocol`；全文件 grep `version|ready|ack|handshake|timeout|retry|sequence|idempot` 命中 0 处。
- **握手（ready/ack）**：无显式握手类型。编辑器侧"存活"靠两类间接信号：画布回传的 tap/move/resize/absolute-move/insert 任一消息，或同源 DOM 探针查到 `.lowcode-preview-v3` 根节点（`fallback-canvas.ts:20-34`、`index.vue:1786-1806`）。预览侧从不发 ready/hello。
- **超时**：存活探测固定 `CANVAS_READY_TIMEOUT_MS = 3500`（`fallback-canvas.ts:20`）；消息发送本身无超时、无 ack 等待。
- **重试**：仅挂载/打开弹窗/重载三处固定延迟补发文档：`250ms`、`800ms`（`index.vue:3991-3993`）、`250/900ms`（`:1827-1828`）；无指数退避、无 ack 驱动重传。
- **顺序保证**：BroadcastChannel 与 postMessage 各自 FIFO；跨通道（BC + window）之间无序号对齐；文档消息靠 `revision` 单调拒收旧帧（`:75`），命令类消息无序号。
- **幂等**：仅文档/选择/预备消息设计为可重复；tap/move/insert 命令无 messageId、无去重窗口（见 S03-02）。
- **未知消息处理**：三个接收函数各自守卫失败即 `return`，编辑器 `acceptCanvasTap` 未匹配类型也静默退出；无未知类型计数、无上报（见 S03-12）。

---

## 2. 发现清单（按严重度）

### P1 — 结构性缺口 / 真实风险

#### S03-01 协议无握手、无 ack、无断线重放，预览晚挂载即空态停留 `[新]`
- 严重度：P1
- 位置：
  - `packages/api-contract/src/lowcode/preview-channel-v3.ts:7-15`（消息体无 ready/ack/version）
  - `apps/admin/src/v2/views/page-editor-v3/index.vue:3991-3993`（openH5Preview 固定 250/800ms 补发）
  - `apps/admin/src/v2/views/page-editor-v3/index.vue:1827-1829`（重载画布 250/900ms 补发）
  - `apps/mini-program/src/v2/pages/editor-preview-v3/index.vue:161-169`（只收消息，无上线后主动拉取基线）
- 触发条件：H5 预览宿主冷启动慢于补发窗口（弱网/staging 首次加载大 bundle、iframe 重挂后 JS 解析延迟），或画布中途崩溃后被浏览器恢复/用户手动刷新 iframe。
- 实际后果：预览页停在通用空态占位（`index.vue:45-49`），运营看到空白画布且无"等待连接"提示；只能等下一次属性编辑触发 300ms 去抖补发，或手动点"重载画布"。预览页自重载后也不会向编辑器请求重发当前文档（无 baseline 请求通道）。
- 证据：
  - 契约文件 grep `ready|ack|handshake|version|retry` → 0 命中。
  - 代码路径：编辑器 publish 是单向 push；预览侧 `acceptMessage` 不触发任何回传；`preview-server.mjs`/nginx 均无会话恢复语义。
- 修复建议：协议增加两枚轻量消息：预览上线后发 `lowcode-v3-ready`（带 sourceId），编辑器收到后立即补发当前文档；文档消息带 `protocol` 版本字段；预览侧在收到首条文档前展示"等待编辑器连接"而非通用空态。取舍：ready 消息需纳入现有 origin/sourceId 守卫，勿开新通道。
- 工作量：1d
- 置信度：已核实（代码路径完整；慢于 900ms 的真机概率未实测）

#### S03-02 双通道设计无幂等键；当前 noopener 拓扑下 opener 分支休眠，一旦恢复句柄即重复处理命令 `[新]`
- 严重度：P2
- 位置：
  - `apps/mini-program/src/v2/pages/editor-preview-v3/index.vue:181-182,215-216,249-250,268-269,275-276,283-284`（每条回传消息同时发 BroadcastChannel 与 `window.opener.postMessage`）
  - `apps/admin/src/v2/views/page-editor-v3/index.vue:1907-1919`（channel 监听器与 window 监听器都进入 `acceptCanvasTap`，无去重）
  - 拓扑事实：`index.vue:3990` popup 带 `noopener`，`window.open` 返回 null、预览侧 `window.opener` 为 null
- 触发条件：当前拓扑下不触发——noopener 使 opener 句柄两端皆空，预览侧 `if (isH5 && window.opener)` 为假，opener postMessage 分支休眠，命令只走 BroadcastChannel。风险是**潜伏**的：将来若为补 source 校验而去掉 noopener、或嵌入场景出现可回传的父窗句柄，两条通道同时存活，同一条命令会被两个监听器各处理一次。
- 实际后果（条件触发后）：`lowcode-v3-insert` 第二次可能再插一个同型节点；`move` 第二次多为空操作；`resize/absolute-move` 写同值自然幂等；`tap` 重复选区危害低。消息体（`preview-channel-v3.ts:267-274`）无 `messageId`/`clientSeq`，编辑器无去重窗口。
- 证据：
  - `index.vue:1907` `onChannelMessage` → `acceptCanvasTap`；`:1911` `onEditorWindowMessage` → 守卫通过后同样 `acceptCanvasTap`。
  - 全仓 grep `window.open`：预览弹窗是唯一低代码预览开窗，features 串含 noopener（spec `index.spec.ts:436-441` 钉住）。
  - 现有 spec 只断言单通道消息形状，未覆盖双通道并收。
- 修复建议：命令类消息补单调 `clientSeq`/messageId，编辑器维护最近 N 条命令指纹短窗去重（同时获得重放防御）；在去掉 noopener 之前，明确注释 opener 分支为休眠路径，避免后续误开。
- 工作量：1d
- 置信度：已核实（双通道并收代码路径 + noopener 事实）；重复投递的实际后果未在浏览器复现

#### S03-03 同源 iframe 无 sandbox，刷新令牌在 localStorage 对画布脚本可读，攻击链比基线记录的更具体 `[修正/深化旧 P2-8]`
- 严重度：P1
- 位置：
  - `apps/admin/src/v2/views/page-editor-v3/index.vue:372-389`（刻意不加 sandbox 的取舍注释）
  - `apps/admin/src/v2/api/session.ts:30-47`（access 落 sessionStorage，**refresh 落 localStorage**）
  - `apps/mini-program/src/v2/services/api/lowcode.ts:37`（画布资产解析复用 `currentAccessToken()`）
  - iframe 标签：`index.vue:426-435`（无 `sandbox`、无 `referrerpolicy`、无 `allow` 白名单）
- 触发条件：画布渲染内容链路中出现任何可执行注入（当前仓内未发现活跃注入点，见下"现状"）；同源 iframe 脚本即可访问宿主 Web Storage。
- 实际后果：localStorage 中的 `v2_refresh_token` 对同源 iframe 脚本必然可读可读可写；sessionStorage 在同一顶层浏览上下文内由同源 iframe 共享（标准行为，浏览器兼容差异见未能验证）。拿到 refresh token 即可走刷新链换出完整管理员会话。基线 P2-8 已承认该残留风险，本片补充的事实是：**可被窃取的不止 access token，长效 refresh token 落在 localStorage，跨标签/跨 iframe 共享面更大**；且画布并非纯静态——它经 `resolveLowcodeAsset` 走带令牌的素材接口，组件 props/文案虽由运营 schema 决定，但业务组件会渲染数据源返回的学生侧内容。
- 现状（克制定级）：全仓 grep `v-html|innerHTML|eval(|new Function|document.write`，业务代码仅 `chat/index.vue:264` 一处 v-html，且 `:1213` 注释与实现为先 HTML 实体转义再拼高亮；低代码渲染树无 v-html/eval。故当前无已知可直接触发的注入点，不升 P0；但这条链是"一旦渲染层出一个 XSS 即整族失守"的结构性依赖。
- 证据：
  - `session.ts:36-37`：`getRefreshToken()` 读 `localStorage`；`:34` access 读 sessionStorage。
  - `index.vue:379-381` 注释自承"iframe 与管理端同源，其中脚本可读 parent 的 Web Storage"。
  - 全仓无 `sandbox=` 属性（grep 0 命中）。
- 修复建议：按注释两条治本路线推进：① 预览宿主迁独立 origin，跨源 iframe 天然隔离存储，配套 CORS 白名单；② refreshToken 改 HttpOnly+Secure+SameSite cookie，JS（含同源 iframe）不可读。短期可在 iframe 标签补 `referrerpolicy="no-referrer"` 与最小化 `allow` 白名单作为止血。
- 工作量：独立 origin 约 1w（含后端/CORS/部署）；HttpOnly cookie 改造约 1~2w（含刷新链、多端兼容）
- 置信度：已核实（存储位置/代码注释/无 sandbox 均已核）；iframe 对 sessionStorage 的共享在各浏览器的实际行为标注未验证

#### S03-06 预览与真机渲染存在系统性一致性缺口：数据、字体、外壳、安全区、字号缩放 `[新]`
- 严重度：P1
- 位置：
  - 渲染器共用：`editor-preview-v3/index.vue:70` 与 `lowcode/index.vue:68` 都引 `../../lowcode/render/LowcodeNode.vue`（好的一面）
  - 数据链缺失：预览宿主未注入 data transport / action platform（对比 `lowcode/index.vue:97-102` 的 `useLowcodePage` 三 transport）
  - 字体强覆写：`index.vue:3967` 与 `editor-preview-v3/index.vue:138-140` 固定 `Inter, -apple-system, "Segoe UI", sans-serif`
  - 安全区：运行时 `lowcode/index.vue:252` `padding-bottom: calc(28rpx + env(safe-area-inset-bottom))`；预览 `.preview-content` 固定 `padding: 24px 20px 72px`（`editor-preview-v3/index.vue:338`），无 safe-area
  - 字号缩放：运行时 weapp 走 `page-meta` 注入 `--feige-font-scale`（`lowcode/index.vue:2,81`、`theme.ts:85-90`）；预览页未调 `useFontScale`，仅靠 SPA 启动时 `initFontScale()` 写到 documentElement 的初值（`app.ts:43`、`theme.ts:98-100`）
- 触发条件：运营在画布中查看含列表/卡片/业务入口的页面；或页面使用了主题字体、底部固定按钮、无障碍大字号、刘海屏机型。
- 实际后果：
  1. 预览中数据驱动组件取数为空，展示占位/空态，运营看不到真实数据下的文案换行、价格省略、图片缺失状态；
  2. 预览字体固定桌面栈，与小程序 weapp 系统字体排版宽度不同，长文案折行位置可能不一致；
  3. 底部安全区、导航栏、tabBar 在预览中完全不存在（见 S03-05）；
  4. 预览会话中途切换无障碍字号，画布不跟随重算。
- 证据：
  - 预览模板事件绑定（`editor-preview-v3/index.vue:35-41`）只有 action/shell-* 系列，无数据加载/load-more 接线；`useLowcodePage` 仅被运行时宿主引用（grep 确认预览页未 import）。
  - `theme.ts:83` 注释：H5 无 page-meta，每个页面 setup 时写 documentElement；预览页 setup 未调 `useFontScale()`。
- 修复建议：中期在预览宿主接入只读数据源 transport（与运行时同一注册表白名单，匿名/编辑器身份取数）；字体回退到页面主题声明而非桌面栈；外壳模拟见 S03-05；预览页 setup 调用 `useFontScale()` 并订阅变化。
- 工作量：3d（数据只读接入 2d；字体/字号 1d）
- 置信度：已核实（代码引用与绑定关系）；真机折行/溢出差异未截图比对，标未验证

#### S03-09 卸载时 message 监听器解绑写成 addEventListener，监听器随路由往返泄漏 `[新]`
- 严重度：P1
- 位置：`apps/admin/src/v2/views/page-editor-v3/index.vue:4451`
- 触发条件：管理员进入编辑器 → 离开路由 → 再进入，反复多次。
- 实际后果：`onBeforeUnmount` 中 `window.addEventListener('message', onEditorWindowMessage)` 应为 `removeEventListener`（上一行 `:4450` channel 解绑写法正确，可对照）。每次组件卸载都漏摘一条 window message 监听器；旧闭包持有旧实例的 `previewWindow`/`previewSourceId`。再次进入后，同一条 postMessage 会被 N 个旧监听器 + 1 个新监听器重复执行：旧实例守卫里的 `expectedSource` 是旧句柄（多为 null，退化为 origin 校验），旧闭包的 `acceptCanvasTap` 操作已销毁的文档状态，表现为选区/移动偶发串扰，且内存逐次增长。
- 证据：
  - 实读 `index.vue:4446-4452`：
    ```
    window.removeEventListener('beforeunload', onBeforeUnload)
    previewChannel?.removeEventListener('message', onChannelMessage)
    window.addEventListener('message', onEditorWindowMessage)   // ← 应为 removeEventListener
    ```
  - 挂载侧 `:4428` 为 `window.addEventListener('message', onEditorWindowMessage)`，配对关系明确。
- 修复建议：改为 `window.removeEventListener('message', onEditorWindowMessage)`；补一条组件卸载后再派发消息、断言旧闭包不被调用的回归用例。
- 工作量：0.5d
- 置信度：已核实（行级代码；泄漏累积效应未在浏览器实测）

### P2 — 可用性 / 工程卫生 / 一致性

#### S03-04 嵌入态守卫只校验 origin，跳过 source，且不核对画布帧句柄 `[新]`
- 严重度：P2
- 位置：
  - `apps/admin/src/v2/views/page-editor-v3/preview-message-guard.ts:23-31`
  - `apps/mini-program/src/v2/pages/editor-preview-v3/preview-message-guard.ts:19-27`
  - 编辑器侧 `index.vue:1914-1917`（`expectedSource: previewWindow.value`，iframe 场景该值为 null）
  - 预览侧 `editor-preview-v3/index.vue:295-298`（`expectedSource: window.opener`，iframe 场景为 null）
- 触发条件：iframe 嵌入（主画布路径）。此时 opener/句柄均为 null，守卫退化为仅 origin 精确匹配。
- 实际后果：任何与本页同源、且能拿到目标窗口引用的文档（被 XSS 的同源页面、另一个同源 iframe）都能向编辑器或预览页投递消息；第二道闸是 body 内 `sourceId` 比对，但 sourceId 明文出现在 iframe URL（`index.vue:1700`），同源脚本读 `location` 即可获得，不构成秘密。跨源伪造已被 origin 守卫挡住（有 spec 钉住：`index.spec.ts:321-342`）。
- 证据：守卫实现 `if (options.expectedSource && event.source !== options.expectedSource) return false`——null 短路通过。
- 修复建议：iframe 场景编辑器侧把 `expectedSource` 改为 `canvasFrameRef.value?.contentWindow`，挂载后回填；预览侧 iframe 拿不到 parent 句柄属平台限制，可在消息体增加一次性会话 challenge（编辑器生成、URL 携带、回传校验）作为补强。
- 工作量：0.5d（句柄回填）；challenge 方案 1d
- 置信度：已核实

#### S03-05 设备预设只改宽度，手机外壳几何/高度/DPR/安全区/tabBar 全部不随预设变化 `[修正/深化旧 P2-1]`
- 严重度：P2
- 位置：
  - 预设值：`index.vue:1735-1739`（desktop 1280 / tablet 768 / mobile 390）
  - 帧样式：`index.vue:1741-1744`（仅内联 `width` + `maxWidth:100%`）
  - 外壳 CSS：`index.vue:4547-4555`（stage 高度 `min(72vh,812px)+20px`；frame 固定 `height: calc(min(72vh,812px)+20px)`、`border:10px`、`border-radius:36px` 手机圆角）
  - 预览页无安全区：`editor-preview-v3/index.vue:338,343`
- 触发条件：运营切换桌面/平板/手机任一预设。
- 实际后果：
  1. **高度**：三档预设都用同一个视口高度，长页面只能滚动预览，看不到真机一屏容量；
  2. **外壳**：切到 1280 桌面档仍套 10px 边框 + 36px 圆角的手机壳造型；
  3. **DPR**：无设备像素比模拟，字体/线条粗细与真机 Retina 屏不可比；
  4. **安全区/状态栏/导航栏/tabBar**：均不模拟（预览页头仅非嵌入模式显示，`index.vue:9`）；
  5. rpx 基准随 iframe CSS 宽度换算，390px 档接近真机，但 768/1280 档下 rpx 按宽屏基准膨胀，布局表现与小程序真机无对应关系。
- 证据：CSS 实读 `:4555`；预设 computed 实读 `:1741-1744`；全文件 grep `safe-area|devicePixelRatio|status-bar|tabBar` 在编辑器视图 0 命中。
- 与旧结论关系：旧 P2-1"设备预设只改宽度"方向成立，本片深化为：**不只是宽度字段，整套机身几何（高/圆角/边框/高度上限）写死在 CSS 里，预设换不动；且缺 DPR/安全区/导航/tabBar 四层外壳模拟**。
- 修复建议：预设表扩展 `{ width, height, dpr?, notch?, chrome: 'phone'|'tablet'|'desktop' }`；frame 样式按预设出高度与圆角；中期补真机/体验版二维码通道（基线路线图第 18 项）。
- 工作量：2d
- 置信度：已核实（CSS 几何）；rpx 在 H5 iframe 内的实测换算比例未在浏览器复现，标未验证

#### S03-07 预览宿主不接运行时取数链，数据组件在画布中恒为空态 `[新]`
- 严重度：P2
- 位置：`editor-preview-v3/index.vue:70-75`（仅引渲染节点与资产解析，未引 `useLowcodePage`/data transport）；对比 `lowcode/index.vue:97-102`
- 触发条件：画布页面含 `data-list`/`data-card`/业务入口等数据源组件。
- 实际后果：预览里这些组件按空数据占位渲染，运营无法在发布前看到真实列表长度、空字段、价格/标题溢出；"所见"的只是静态骨架。动作链在预览中也只弹 toast（`index.vue:303-307`），不真实跳转。
- 证据：预览页 import 清单实读（`:57-77`）无 `use-lowcode-page`、无 `taroDataSourceTransport`；grep 预览目录 `fetchLowcodeRuntimePage` 0 命中。
- 修复建议：与 S03-06 合并实施：预览宿主挂只读数据源 transport（复用注册表白名单字段，身份用编辑器会话），或在空态占位上明确标注"预览无真实数据"。
- 工作量：2d
- 置信度：已核实

#### S03-08 画布中途失联无心跳复测，崩溃/白屏后编辑器停留在最后一帧 `[新]`
- 严重度：P2
- 位置：`index.vue:1797-1806`（armCanvasProbe 单次 3500ms 超时）、`:1926-1928`（仅 `page/canvasNonce` 变化时重新武装）；`fallback-canvas.ts:26-34`
- 触发条件：iframe 加载成功后中途崩溃、H5 bundle 运行时异常、通道被浏览器回收；或预览标签/弹窗被外部关闭。
- 实际后果：存活探测只在挂载与重挂时跑一次；中途失联后编辑器不会再判定 fallback，画布静默停在上一帧，属性面板/点选仍按旧帧交互，运营误以为页面正常。预览侧崩溃也没有任何错误信号回传编辑器。
- 证据：`armCanvasProbe` 内 `canvasProbeTimer = setTimeout(...)` 单次触发后 `canvasProbeTimer = undefined`；无周期心跳定时器；`markCanvasAlive` 只在收到回传消息时置位。
- 修复建议：增加低频心跳（预览每 2~3s 发一次 `lowcode-v3-ping`，编辑器超时未收到即标记失联并提示重连）；或周期复用 DOM 探针。
- 工作量：1d
- 置信度：已核实（定时器生命周期代码在）；真实浏览器中 iframe 崩溃事件可达性未验证

#### S03-10 无会话（无 sourceId）预览页接受任意会话文档，生产 H5 别名公开可达 `[新]`
- 严重度：P2
- 位置：
  - `preview-channel-v3.ts:74`（`expectedSourceId !== undefined` 才比对 sourceId）
  - `editor-preview-v3/index.vue:104,120-122`（sourceId 缺省为 undefined）
  - 路由暴露：`config/h5-routes.ts:24`、`config/index.ts:221`、`docker-v2/nginx/conf.d/mini-h5.conf:129-143`
- 触发条件：任何人直接访问 H5 域名 `/#/editor-preview-v3`（无 `?sourceId=`）。
- 实际后果：该页不绑会话，文档消息的 sourceId 校验被跳过；同一 origin 内另一个正在运行的编辑器标签页经 BroadcastChannel 广播的 schema，可被这个匿名预览页接收并渲染。消息体不含 C 端隐私数据（schema 是运营编辑内容），故不判越权；但跨会话串屏成立，且预览宿主协议面随 C 端 H5 包体公开分发。window 通道侧还有 origin 守卫兜底，跨站注入被挡。
- 证据：契约 `:74` 条件跳过；nginx 两个 location 无鉴权 include，直接 return 引导页；`prod.ts` 无按环境剥离路由逻辑。
- 修复建议：无 sourceId 时预览页不订阅文档消息（只展示"需从编辑器打开"空态）；生产构建或 nginx 层对 `/editor-preview-v3` 限定来源（管理端域/内网），不向公网 H5 包暴露。
- 工作量：0.5d（前端收紧）；nginx 来源限制 0.5d
- 置信度：已核实（代码 + 配置）；公网实际暴露面取决于部署拓扑，见未能验证

#### S03-11 草稿预览鉴权事实：不取草稿、不持独立预览令牌，租户隔离完全依赖宿主会话 `[新]`
- 严重度：P2
- 位置：
  - 预览入口 URL：`index.vue:1700`（仅 `sourceId` + `embed`，无 pageId/token）
  - 预览取数：`editor-preview-v3/index.vue` 全文无草稿/runtime 拉取；资产解析 `lowcode.ts:32-59`
  - 令牌存放：admin `session.ts:31-47`；mini `client.ts:424-433`
- 触发条件：梳理"预览草稿如何鉴权"时逐条核对。
- 实际后果（事实记录）：
  1. **草稿不经 HTTP 下发预览页**：schema 由编辑器内存经 BC/postMessage 推送，预览页不调草稿接口，因此不存在"预览链接带草稿 token"的重放/泄露面；URL 中只有随机 UUID sourceId，无令牌、不落日志、不经 referrer 传递令牌；
  2. **预览页复用宿主存储的访问令牌**做素材签名地址解析（`currentAccessToken()` 为空则回落空源，`lowcode.ts:37`）；
  3. **消息体不带租户声明**，跨租户隔离完全依赖"宿主已登录 + 同源边界 + sourceId"；协议层没有租户/学校 scope 字段可校验；
  4. 无独立预览令牌概念：没有免登录分享预览链接、没有预览链接有效期、不可对非管理员开放。
- 证据：grep 预览目录 `draft|token|Authorization|pageId`，仅命中资产解析；`canvasUrl` computed 实读。
- 修复建议：若未来要做"分享草稿预览给审批人"，需引入带短 TTL、绑定租户与 pageKey 的预览令牌（服务端签发、URL 携带、一次性/可撤销），并在协议消息体带 tenant 校验；当前无此需求则在文档中写明"预览仅管理员同源会话内可用"。
- 工作量：现状记录 0d；新令牌方案 2~3d
- 置信度：已核实（链路代码）；H5 Taro storage 与 admin sessionStorage/localStorage 在部署拓扑下是否同分区，未验证

#### S03-12 未知/损坏消息静默丢弃，无计数与上报 `[新]`
- 严重度：P2
- 位置：`editor-preview-v3/index.vue:161-201,287-302`；`index.vue:1862-1905`
- 触发条件：协议版本漂移、旧 bundle 缓存、消息体被部分篡改、未来新增类型未同步到某一端。
- 实际后果：未匹配类型/守卫失败的消息全部静默 return；编辑器与预览两侧都没有"收到未知 type"的计数、日志或上报。排查"画布为什么没反应"时只能靠人工开控制台；版本漂移问题在运行时不可见。
- 证据：各 `isXxxMessage` 失败后调用方均无 else 分支；grep 预览/编辑器视图无 `reportIssue`/埋点挂在消息拒收路径。
- 修复建议：守卫失败路径按 type 计数上报（复用现有 render-issue/数据错误上报通道）；未知 type 单独记一类指标。
- 工作量：0.5d
- 置信度：已核实

#### S03-13 协议无版本字段，新旧 bundle 混搭时只能静默错渲染 `[新]`
- 严重度：P2
- 位置：`preview-channel-v3.ts:7-15,95-121,138-145,181-188,256-274`
- 触发条件：H5 入口 HTML no-cache 但指纹 JS 长缓存（`preview-server.mjs:81-85`），管理员浏览器持有旧版预览 bundle，而编辑器已升级到新协议；或反之。
- 实际后果：消息形状新增/改字段后，旧端按旧守卫拒收（静默空态）或按旧结构解析新字段（错渲染）；两端没有 `protocol`/`schemaVersion` 字段互相识别并提示"版本不匹配，请刷新"。
- 证据：消息接口与工厂函数均无 version 字段；契约测试（`preview-channel-v3.spec.ts` 15 例）只测同形状往返。
- 修复建议：文档消息头加 `protocol: 3` 字段；两端 major 不一致时预览页显示"编辑器版本过旧，请刷新"占位。
- 工作量：0.5d
- 置信度：已核实

#### S03-14 切换草稿/pageKey 后旧帧与旧选择状态残留，无"清空画布"消息 `[新]`
- 严重度：P2
- 位置：`index.vue:4148-4153`（pageId 切换 watch）、`:4145`（文档 deep watch 300ms 去抖补发）、`:1699`（canvasNonce 仅重载/回切时 +1）
- 触发条件：编辑器内从 A 草稿切换到 B 草稿（路由带 pageId 或列表重选）。
- 实际后果：iframe 不随草稿切换重挂；补发文档受 300ms 去抖约束，期间画布仍显示 A 的页面；预览页内 `selectedNodeId`、`armedInsert` 等内存状态不随换页清空；协议无 `reset/clear` 类型，旧高亮/旧预备可能挂到新页面的同 id 节点上。
- 证据：`canvasNonce` 自增点仅 `:1817,1825`；预览侧无清状态入口（`index.vue:103,193`）。
- 修复建议：换页时先发一枚 `lowcode-v3-reset` 清空选择/预备，再补发文档；或切换 pageKey 时 `canvasNonce+1` 重挂 iframe。
- 工作量：0.5d
- 置信度：已核实

#### S03-15 预览页错误不可见：render-issue 未接线，空态不区分等待/断开/报错 `[新]`
- 严重度：P2
- 位置：
  - 预览模板：`editor-preview-v3/index.vue:25-41`（未监听 `@render-issue`）
  - 运行时对照：`lowcode/index.vue:41` `@render-issue="onRenderIssue"` → `page.reportRenderIssue`
  - 节点报错来源：`LowcodeNode.vue:1188,1191,1480` 会 emit `render-issue`
  - 空态：`editor-preview-v3/index.vue:45-49`
- 触发条件：画布中某组件解析失败、样式令牌缺失、资产解析失败。
- 实际后果：这些问题在预览画布上不显示任何错误标记或上报，运营看到的是静默占位；预览页自身 JS 异常也不回传编辑器。空态文案不区分"尚未连接""已断开""渲染报错"三种相位。
- 证据：模板事件清单实读；LowcodeNode emit 点 grep 命中 3 处。
- 修复建议：预览宿主接 `@render-issue`，在画布内展示受控占位（复用运行时降级样式）并经通道回传编辑器；空态按连接相位拆分文案。
- 工作量：1d
- 置信度：已核实

#### S03-16 生产 H5 构建真实包含预览路由，且无环境剥离/访问限制 `[新]`
- 严重度：P2
- 位置：`app.config.ts:40`（pages 注册）、`config/index.ts:221`（customRoutes 别名）、`config/prod.ts`（空差异，无路由剥离）、`mini-h5.conf:129-143`（公开伺服）
- 触发条件：H5 生产构建发布。
- 实际后果：编辑器专用宿主页面（含壳层拖拽协议、全部 LowcodeNode 编辑器分支）进入 C 端 H5 包体，增大首屏体积；别名可被直接访问（虽空态无害，见 S03-10）。仓内未见按 `TARO_ENV`/环境变量剔除该页面或 nginx 限制来源的配置。
- 证据：`prod.ts:6-8` 导出空对象；grep k8s/docker 无预览路径鉴权 location。
- 修复建议：构建期按环境条件注册预览页（仅 admin 联调/staging 打包），或 nginx 对该别名限制为管理端来源 IP/域；至少在文档登记"该路由为内部宿主，非 C 端入口"。
- 工作量：1d
- 置信度：已核实（仓内配置）；生产实际部署是否另有边缘访问控制，未验证

#### S03-17 每次编辑全量克隆 + 全量校验，微基准：往返 1.47ms/拍（300 节点），无增量 `[新]`
- 严重度：P2
- 位置：`preview-channel-v3.ts:41-46,76-84`（两端各一次 JSON 深克隆 + 校验）；`index.vue:3971-3976`（300ms 去抖）
- 触发条件：属性连续编辑（取色器拖动、数字步进）后停顿；或文档节点数向硬上限 1000 增长。
- 实际后果：每拍 publish 克隆 schema+global 一次，预览 accept 再克隆一次并跑全量 `validateLowcodePageSchema`；通道为内存 BC/同源 postMessage，无 HTTP 往返。300ms 去抖避免了拖拽中每帧回推，但单次拍的克隆/校验是全量 O(n)。
- 证据（本机 Node 22.23.2 微基准，脚本在 agent 工作目录 `bench-preview-clone.mjs`，300 节点合成消息 162.8 KB）：
  - JSON 深克隆（契约 `clone` 路径）：**0.832 ms/次**（200 轮）
  - `structuredClone` 对照：**0.917 ms/次**
  - `JSON.stringify`：**0.445 ms/次**
  - 往返 2×JSON 深克隆：**1.473 ms/次**
  - 注：浏览器 postMessage/BC 传输还会再做一次结构化克隆，基准未含浏览器序列化；合成 props 偏丰满，真实 126 KB 文档开销应更低。
- 修复建议：短期维持 300ms 去抖；中期做增量协议（脏节点路径 + 结构哈希），或至少把 accept 侧全量校验降级为"编辑器已校验、预览只做形状守卫"。
- 工作量：增量协议 3d；校验降级 0.5d
- 置信度：已核实（本机基准）；浏览器端含传输克隆的真实主线程占用未实测

#### S03-18 BroadcastChannel 传输层无会话隔离，同 origin 全部标签页/弹窗互相穿透 `[新]`
- 严重度：P2
- 位置：`preview-channel-v3.ts:339-341`（频道名固定 `feige-lowcode-v3-preview`）；`editor-preview-v3/index.vue:85,311`；`index.vue:1691,4427`
- 触发条件：同一浏览器同 origin 打开两个编辑器标签页，或编辑器 + 多个预览弹窗并存。
- 实际后果：频道消息广播给所有同源上下文；文档/选择/预备消息靠应用层 sourceId 过滤（已实现），但传输层本身不隔离；任一旧标签页未卸载，其频道监听仍在收消息。standalone 预览页跳过 sourceId 的场景见 S03-10。频道名固定，无按会话分频道。
- 证据：`LOWCODE_PREVIEW_CHANNEL_NAME = 'feige-lowcode-v3-preview'`（`:4`），工厂无参数化。
- 修复建议：频道名按 sourceId 派生（`feige-lowcode-v3-preview:<sourceId>`），传输层即隔离；卸载时已 `close()`（预览 `:323`、编辑器 `:4460`），保留。
- 工作量：0.5d
- 置信度：已核实

---

## 3. 对基线结论的核实与修正

| 基线条目 | 本片核实结果 |
| --- | --- |
| P2-1 "只能 H5 预览" | **成立并深化**：预览宿主仅注册 H5 别名路由；weapp 下 `BroadcastChannel`/`window` 不存在（`index.vue:84-85` `isH5` 判定），频道为 null，且无任何 `navigateTo` 入口指向该页（全仓 external_callers=0，历史台账亦载）。真机预览通道缺失的结论不变，本片补充协议层证据：消息协议本身只设计了 BC/postMessage 两种 H5 传输，没有 weapp 通道适配。 |
| P2-1 "设备预设只改宽度" | **方向成立，表述偏浅**：见 S03-05。除宽度字段外，高度/圆角/边框/DPR/安全区/导航栏/tabBar 全部写死或缺失；预设 390 宽度与 CSS 手机壳 395px 内容区（:4555，10px 边框）也不一致。 |
| P2-8 "同源 iframe 残留风险已被承认" | **深化**：见 S03-03。补充 refreshToken 落 localStorage（长效、跨标签共享）这一更大的窃取面；当前仓内未发现活跃 HTML 注入点，故维持结构性风险定级，未升 P0。 |

## 4. 已执行的取证记录

1. 测试子集实跑（PowerShell 7，仓库根）：
   - `apps/admin`: `npx vitest run src/v2/views/page-editor-v3/preview-sync.spec.ts src/v2/views/page-editor-v3/preview-message-guard.spec.ts` → **2 files / 9 tests passed**（preview-sync 4，guard 5）。
   - `apps/mini-program`: `npx vitest run src/v2/pages/editor-preview-v3` → **2 files / 20 tests passed**（index 16，guard 4）。
   - `packages/api-contract`: `npx vitest run tests/preview-channel-v3.spec.ts --cache=false` → **1 file / 15 tests passed**。
2. Node 微基准：`bench-preview-clone.mjs`（agent 工作目录），300 节点 / 162.8 KB 消息，数字见 S03-17。
3. 全仓 grep 矩阵：
   - `postMessage\(|targetOrigin|sandbox=|addEventListener\(['"]message|BroadcastChannel|window\.opener` → 43 命中，无一处 `targetOrigin: '*'`，无一处 `sandbox=` 属性。
   - 契约内 `version|ready|ack|handshake|timeout|retry|sequence` → 0 命中。
   - `v-html|innerHTML|eval(|new Function|document.write` → 业务代码仅 chat 搜索高亮一处 v-html，且先转义。
4. 路由/配置核验：`app.config.ts:36,40`、`config/h5-routes.ts:14-24`、`config/index.ts:220-221`、`docker-v2/nginx/conf.d/mini-h5.conf:129-143`、`apps/admin/vite.config.ts:54-72`。

## 5. 必答问题速查（对应任务清单 1~9）

1. **协议全貌**：8 类消息（document/select/arm-insert/tap/move/insert/resize/absolute-move）；无版本字段、无 ready/ack 握手；超时仅 3500ms 存活探测；重试为固定延迟补发；顺序靠通道 FIFO + revision 单调；幂等仅文档/选择类；未知消息静默丢弃。详见 §1 矩阵。
2. **origin/source 校验**：window 通道两端均有精确 origin 校验 + 句柄 source 校验（有句柄时）；BC 通道同源免 origin；嵌入态 source 校验短路（S03-04）；全仓无 `*` targetOrigin；第三方伪造跨源已被 spec 钉住。
3. **同源 iframe 未 sandbox 后果**：见 S03-03。可利用路径：渲染层一旦出现注入 → 画布脚本读 localStorage refreshToken → 刷新链换管理员会话。当前无已知注入点；缓解：独立 origin / HttpOnly cookie / iframe 最小 allow 与 referrerpolicy。
4. **草稿预览鉴权**：见 S03-11。草稿不经 HTTP 到预览页；URL 仅 sourceId UUID；令牌不在 URL/日志/referrer；预览复用宿主存储令牌做素材解析；无预览令牌 TTL/重放/跨租户概念。
5. **设备预设**：见 S03-05。只改 iframe CSS 宽度；高度/DPR/安全区/状态栏/tabBar 均不模拟；预设值 1280/768/390 与真机差异未截图实测。
6. **渲染一致性**：见 S03-06/S03-07。渲染器组件同源共用；差异在数据链、字体栈、安全区、字号缩放、外壳 chrome、editor-shell 手柄轮廓。
7. **刷新策略与开销**：300ms 去抖全量 push（选择高亮独立通道不走去抖）；微基准往返克隆 1.47ms/拍，无增量；浏览器传输结构化克隆未计入。
8. **异常处理**：挂载期不可达有 3500ms 探测 + fallback 画布 + 横幅 + 手动重载；中途失联无复测（S03-08）；切草稿旧帧残留（S03-14）；预览报错不上报（S03-15）。
9. **H5 路由可达性**：真实存在并注册进生产 H5 构建；nginx 公开伺服别名；无构建期剥离、无路径鉴权（S03-16/S03-10）。

## 6. 本片未能验证的部分

- **真机/微信开发者工具**：预览在 weapp 下的实际表现、rpx 在真机宽度基准下的换算、字体折行、安全区与状态栏叠放，均未实测。
- **浏览器内双通道并收的重复投递后果**：S03-02 的重复 insert 节点数未在真实浏览器跑通复现；结论基于两条监听路径代码并读。
- **sessionStorage 在同源 iframe 的共享行为**：标准上按顶层浏览上下文分区，主流浏览器同源 iframe 共享；未逐浏览器验证。
- **生产/staging 部署拓扑**：k8s ingress 仅暴露 `/api/v2`（`k8s-v2/README.md:27`），admin SPA 与 H5 静态站点的实际服务域、预览别名是否在公网边缘受限，仓内清单不足以下结论；S03-10/S03-16 的"公开可达"按仓内 nginx 配置推断。
- **浏览器 postMessage/BC 结构化克隆的主线程开销**：S03-17 基准为 Node 侧克隆/序列化，未含浏览器传输克隆与 Vue 响应式代理开销。
- **H5 启动期是否用宿主令牌调接口**：预览宿主挂载完整 SPA 外壳，静默登录在 H5 未注册（`app.ts:105` 注释），但启动期其余只读接口行为未逐请求核对。

## 7. 本片验收标准（改完怎么算好）

- [ ] 协议消息体含 `protocol` 版本号；预览收到 major 不匹配时展示明确占位而非空态。
- [ ] 命令类消息带 `clientSeq`/messageId，编辑器侧有短窗去重；补一条双通道并收不重复 insert 的集成用例。
- [ ] 卸载路径 `removeEventListener('message', ...)` 与挂载配对；补卸载后旧闭包不被调用的回归用例。
- [ ] 预览上线后发 ready 信号，编辑器收到即补发文档；预览空态区分"等待连接/已断开/报错"三相位。
- [ ] 编辑器 `preview-message-guard` 在 iframe 场景回填 `contentWindow` 句柄校验；无 sourceId 的 standalone 预览不订阅文档消息。
- [ ] 设备预设表含高度/外壳类型；桌面/平板档不再套手机圆角边框；画布展示安全区与 tabBar/导航栏占位（或文档明确标注不模拟的范围）。
- [ ] 预览宿主接入只读数据源 transport 或在空态标注"无真实数据"；`render-issue` 事件接线并回传。
- [ ] 生产 H5 构建不含预览宿主路由，或 nginx 对 `/editor-preview-v3` 限定来源；补一条构建产物扫描断言。
- [ ] 回归测试：`preview-sync.spec`、`preview-message-guard.spec`（admin + mini）、`editor-preview-v3/index.spec` 全绿；新增用例覆盖上述去重、ready、reset、版本不匹配四条路径。

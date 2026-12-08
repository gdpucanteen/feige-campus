# 低代码平台深度切片审查（第二轮 · 接管版 + 第三轮补片）

- 日期：2026-11-28
- 对象：`apps/admin/src/v2/views/page-editor-v3`、`apps/mini-program/src/v2/lowcode`、`packages/api-contract/src/lowcode`、`server-v2` 页面发布与运行时链路
- 基线：`audit-findings/2026-11-27-lowcode-editor-review.md`（第一轮）
- 执行状态：前序专项组按 14 片派发，在被额度中断时停在 71%（10/14 已派发，S01/S02/S03/S05/S06/S10 报告完成、S04 定型、其余在写），**切片报告未落盘**。本轮由主代理接管：复核前序结论、补齐可执行证据、把"未落盘"的部分重新做成可复查的结论。**第三轮（额度恢复后）补齐 S01/S03/S12/S14 四片，其中 S14 为真实构建实测（§1b）。**

---

## 0. 切片覆盖与证据状态

| 切片 | 覆盖内容 | 本轮状态 |
| --- | --- | --- |
| S01 文档状态机 | COW/undo/dirty/自动保存/冲突 | 前序完成（未落盘）；本轮抽样复核：COW 无原地写、history 50 步、1s 本地自动保存；**第三轮补片实证冲突丢弃链路（P1-7）与自动保存单键问题（P2-6）** |
| S02 编辑器 UI | 面板/树/多选/对齐/模板/空态 | 前序完成（未落盘）；本轮复核面板=manifest 派生，模板选择器强制"从模板起页" |
| S03 画布协议 | iframe/postMessage/sourceId/设备预设 | 前序完成（未落盘）；本轮复核：窗口消息校验 origin+source，通道消息逐类型校验 sourceId；**第三轮补片：8 类消息全部有 type guard，缺口只剩"无协议版本协商"与全量广播（P2-7）** |
| S04 渲染器逐组件 | 59 组件 props/样式/边界 | 前序定型 22 条；本轮**重建组件×样式矩阵**（附录 A） |
| S05 样式/主题/Token | 41 键消费、暗色、token | 前序完成；本轮独立复核并**给出量化结论**（30 FULL / 20 非容器失效） |
| S06 数据层 | 数据源/投影/分页/缓存/降级 | 前序完成；本轮**实证投影丢字段链**（P1-1） |
| S07 动作与表单 | 11 动作/登录门/表单/写回 | 前序在写；本轮复核：settings-save 有必填+在飞守卫，form-submit 为原生预填（前序结论被修正） |
| S08 契约与校验 | TS↔Java 对账/上限/演进 | 前序在写；本轮**实证 boxShadow 分叉**（P1-4）与 Java 缺数值区间 |
| S09 后端发布/运行时 | revision/CAS/幂等/查询/缓存 | 前序完成 19 条；本轮复核并新增幂等键与唯一索引问题（P1-6/P2-1） |
| S10 安全与合规 | XSS/URL/权限/审计 | 前序在写；本轮复核预览 source 校验（前序一条被证伪），新增图片 URL 治理项 |
| S11 路由与覆盖 | 68 key 映射/平行页/壳 | 前序在写；本轮沿用首轮 30/13/25 结论并保留 P0-4 |
| S12 测试与工程卫生 | 覆盖盲区/门禁/双实现 | 前序未派发；本轮部分复核（i18n 门禁 2683 key 全解析）；**第三轮补片：14 个编辑器 spec、973 用例，冲突用例只断言现状（见 §1b）** |
| S13 PM/对标 | 角色/审批/灰度/分析 | 前序未派发；首轮已覆盖，本轮只补"为什么先修这些" |
| S14 构建与体积 | chunk/依赖 | **第三轮已实测**（见 §1b）：173 chunk / 4.79MB min / CSS 574KB；编辑器首屏 920KB min；模板仅一份打进 `client`（"重复打包"已证伪，见 §1d 第 5 条） |

以下 4~5 条为复核后被证伪/修正的结论（先写出来，避免继续传播）：

1. ~~"form-submit 没有必填校验与在飞守卫"~~ → **不成立**。`settings-save` 有 `field.required` 校验（`action-executor.ts:384`）与 `settingsSaveInFlight` 守卫（:407-427）；`form-submit` 只做字段映射后跳原生页（:339-366），必填由原生页负责，是设计而非缺陷。
2. ~~"BroadcastChannel 预览路径缺 source 校验"~~ → **不成立**。`acceptCanvasTap` 对 tap/move/insert/resize/absolute-move 五类消息逐一比对 `data.sourceId !== previewSourceId`（`index.vue:1864/1871/1879/1891/1898`），窗口消息另有 origin+source 校验（:1911-1919）。
3. ~~"发布缺少 pageKey 一致性校验"~~ → **不成立**。追加草稿时已用模板 `pageKey` 强校验（`V2AdminOperationController:355-356`），第一轮已修正为 P2 的前端 UX 问题。
4. ~~"P3-1 组件版本只是装饰"~~ → **不成立**（原 §1d 记录）：`component-registry.ts:1440-1454` 的 `resolveComponent` 是 semver 闸门；`node-view.ts:60-67` 判 `version-incompatible` 出占位；`checkAgainstRegistry:1496-1499` 记 blocking 阻断发布。版本是真约束。
5. ~~"模板常量重复打包两份，约 170KB 冗余"~~ → **不成立（2026-11-28 复核修正）**。按模板独有文案（`飞鸽校园`）逐 chunk 扫描：模板数据只出现在 `client-*.js` 一个 chunk（dist-m1 241.9KB），`admin-*.js` 命中的"校园首页"来自 i18n 菜单文案。两份构建对比总 JS 4952.1 vs 4952.3KB，不存在冗余字节。**真实问题是模板被并进被 31 个 chunk 共享的 `client` chunk**：不做低代码的后台页也在付这 ~170KB。试过把 `api-contract/src/lowcode` 单独 manualChunks（`lowcode-contract` 255.5KB），结果 `client` 瘦到 19.3KB 但它仍静态 import 新 chunk，总字节反增 0.2KB，等于没省，已回滚。正解已在 `page-release/index.vue` 落地：模板改为 `onMounted` 里 `await import('.../templates')`，`client-*.js` 241.9 → 24.1KB，模板独立 chunk（217.7KB）只在发布/编辑器路由加载（见 §1c 已修 14）。

1. ~~"form-submit 没有必填校验与在飞守卫"~~ → **不成立**。`settings-save` 有 `field.required` 校验（`action-executor.ts:384`）与 `settingsSaveInFlight` 守卫（:407-427）；`form-submit` 只做字段映射后跳原生页（:339-366），必填由原生页负责，是设计而非缺陷。
2. ~~"BroadcastChannel 预览路径缺 source 校验"~~ → **不成立**。`acceptCanvasTap` 对 tap/move/insert/resize/absolute-move 五类消息逐一比对 `data.sourceId !== previewSourceId`（`index.vue:1864/1871/1879/1891/1898`），窗口消息另有 origin+source 校验（:1911-1919）。
3. ~~"发布缺少 pageKey 一致性校验"~~ → **不成立**。追加草稿时已用模板 `pageKey` 强校验（`V2AdminOperationController:355-356`），第一轮已修正为 P2 的前端 UX 问题。

---

## 1. 新发现（按严重度）

### P1-1 数据投影把点号字段整段丢掉，列表里"发布者/骑手/买家/来源/订单号"直接消失

**证据链**
- 注册表按点号声明嵌套字段：`rider.handle`、`publisher.handle`、`buyer.handle`、`source.kind`、`source.sourceOrderId`、`errand.orderNo`、`feeBreakdown.itemAmountMinor` 等（`data-source-registry.ts` `ERRAND_ORDER_FIELDS` / `SECONDHAND_ORDER_FIELDS`）。
- 端侧投影是**浅拷贝**，只做 `projected[name] = source[name]`（`data-source-fetcher.ts:48-55`），点号键在对象上不存在 → 一律 `undefined` → 被丢弃。
- 组件按**对象路径**读：`item.publisher?.handle`、`item.rider?.handle`（`LowcodeErrandOrder.vue:186-187`）、`item.buyer?.handle`（`LowcodeSecondhandOrder.vue:241`）、`item.orderNo`、`item.errand?.orderNo`。

**后果**：跑腿订单卡的"发布者 → 骑手"整段为空；二手订单的买家/卖家、订单号、费用拆分行同样为空——**不报错、不降级提示，只是静默少一行字**。运营只会认为"这个组件坏了"。
**为什么单测没抓到**：组件 spec 用造好的对象 fixture 直接喂 `items`，绕过了 fetcher 的投影；fetcher spec 只断言顶层字段。两段各自都对，拼起来错。
**修法**（1~2 天）：投影支持点号路径（读时按路径取值并重建嵌套对象），或在注册表把嵌套对象整体声明（`buyer`/`seller`/`rider`/`source`/`errand`/`feeBreakdown`）+ 点号作为可选"字段展示名"。补一条"fetch → render"的端到端用例（现在的测试结构里缺这一层）。
**验收**：跑腿/二手订单列表在真实接口数据下，发布者、骑手、买家、订单号、费用行全部有值；无值时必须显式占位，不得空白。

### P1-2 深色主题是"半成品"：页面黑了，卡片还是白的，没设色的文字看不见

**证据**
- 主题只把 `background`/`text` 落到根容器（`pages/lowcode/index.vue:127-137`），并且代码注释自己写明了取舍："不去覆盖全局 CSS 变量……暗色底 + 深色字会连带把未设色的卡片变成不可读"（:123-125）。
- 组件内部仍读全局浅色变量：`background: var(--feige-surface)`（`LowcodeDataCard.vue:23`）、`var(--feige-surface-muted)`（`LowcodePostCard.vue`）等。
- 暗夜主题的 `text` 是 `#e6e8ee`（`theme-registry.ts` night tokens）。

**后果**：选"暗夜"后，页面底色 `#14161c`、卡片仍是白色；卡片里未显式设色的 `text` 节点继承根容器的 `#e6e8ee` → **浅底浅字**（可读性事故）。显式设色的节点则保持深色字，出现"同一张卡片里一半字能看一半看不见"。
**修法**（2~3 天）：在页面根注入 `--feige-surface/-text/-border/...` 的局部覆盖（限定在 `.lowcode-page` 作用域），让组件跟随主题；或明确把暗夜主题下架并在面板禁用，别给运营一个会做坏页的选项。
**验收**：7 套主题 × 5 类容器（card/list/notice/post）对比度 ≥ 4.5:1，有自动快照。

### P1-3 样式面板给的是"41 键全开"，组件只消费子集；卡片类设置直接不可见

**量化（本轮重建的矩阵，见附录 A）**
- 30 个组件挂 `BASIC_STYLE`（= `FULL_STYLE`，41 键全开）；其中 **20 个是非容器组件**。
- 这 20 个里，`backgroundColor / borderColor / borderWidth` **一个都不消费**：文字落在 `.lowcode-node` 包裹层（`LowcodeNode.vue:6, 977-980`）。
- 卡片/列表类组件自身还画了底色：`data-card`（`var(--feige-surface)`）、`data-list` 的 card 变体（`var(--feige-surface)` + shadow）、`post-card`（`surface-muted` 气泡）。**包裹层背景被内层完全遮住**，运营设置了但线上看不见。
- 文本类（`text`/`rich-text`）包裹层背景是可见的（等于高亮块），不算失效——所以不能笼统说"全部假能力"。

**后果**：同一套面板，对不同组件有 3 种命运（真生效 / 只作用于外框 / 完全不可见），且面板没有任何提示。这是运营"改了没反应"的最大来源。
**修法**（1~2 天）：生成"样式键 × 组件"生效矩阵作为面板的显示依据（不生效的键灰掉 + 说明），或把卡片类组件的背景/边框真正透传进组件。
**验收**：矩阵里每个"可设置"的键都能在截图对比里看到像素变化，否则不可设置。

### P1-4 `boxShadow` 编辑器能存、发布必挂：TS 与 Java 校验分叉

- TS：`BOX_SHADOW_RE = /^[a-zA-Z0-9 ,.#()-]*$/`（`page-schema-v3.ts:77`），允许 `rgba(...)`、无长度上限。
- Java：所有 styleValue 走 `STYLE_VALUE = ^[a-zA-Z0-9 .%_-]{1,40}$`（`LowcodeSchemaPrecheck.java:81`），`boxShadow` 也被列入（:635），**不允许括号/逗号，且最长 40 字符**。
- 典型值 `0 8rpx 24rpx rgba(0,0,0,0.12)`：编辑器校验通过、存草稿通过（草稿也用 Java 预检？——存草稿同样会过 `requireV3Safe`，所以**在保存时就 400**，运营看到的是"保存失败"而不是"样式非法"）。

**后果**：一条看起来正常的阴影会让整页存不进去；错误信息是笼统的校验失败，运营无从定位到某个节点。
**修法**（0.5 天）：Java 对 `boxShadow` 单独走宽松字符集（与 TS 同形），或把 TS 规则收紧到双方一致；同时在校验错误里带上 `path`（现在只有问题列表，前端是否展示 path 需确认——未验证）。
**验收**：`page-schema-v3.spec.ts` 增加"双侧对账"用例：随机生成 200 个合法值/非法值，TS 与 Java 结论必须一致。

### P1-5 复制动作"成了也报、没成也报"：失败时仍提示"已复制"

- `transports.setClipboard` 自己已经提示结果：成功"已复制"、失败给"长按选择文本"指引（`transports.ts:91-95`）。
- 执行器随后又无条件 `toast('已复制')`（`action-executor.ts:305-308`）。
- 非安全上下文（http 内网、临时域名）下 `copyText` 直接返回 `insecure-context`（`shared/clipboard.ts:41`），此时用户连续看到"复制失败，请长按选择"+"已复制"两条互相打脸。

**后果**：正好命中 `clipboard.ts` 注释里点名的历史 bug（"成了也报、没成也报"），用户去粘贴拿到旧内容。
**修法**（0.5 天）：执行器只调用 `platform.setClipboard` 并 `return`，不再自己 toast；或让 `setClipboard` 返回 `Promise<CopyOutcome>`，由执行器统一提示一次。
**验收**：非安全上下文下点复制，只出现一条"无法自动复制，请长按选择"。

### P1-6 发布接口不读幂等键，违反仓库自己的 API 契约

- 契约层明写："所有写操作（POST/PUT/PATCH/DELETE）必须携带 `Idempotency-Key`；重放返回首次结果"（`openapi.yaml:15`）。
- 草稿追加有完整幂等（`requireIdempotencyKey` + `replayDraftIfPresent`，`V2AdminOperationController:346-363`）。
- 发布/回滚/下线（`POST /admin/pages`，:220-266）**完全没有读这个头**；重试只能靠 `expectedVersion` 触发 409，语义从"幂等重放"退化成"版本冲突，请重读"。

**后果**：弱网/双击场景下，第一次已成功、第二次报"版本冲突"，运营以为没发出去又手动重发，产生多余版本与审计噪声。
**修法**（1 天）：给 release 端点补与 append 同构的幂等（scopedKey + fingerprint + replay）。
**验收**：同 key 重放返回首次 releaseId，不产生第二条审计。

### P2-1 "已应用页面"无数据库唯一约束，只有应用层保证（**已修，见 §1c**）

- `idx_page_key_applied` 是普通索引（`V174__page_template_page_key.sql:13-14`），不是唯一索引。
- 运行时按 `findAppliedByPageKey` 取单条（`PagePublisher.java:402`），并发下若出现两条 APPLIED，取到哪条取决于执行计划。

**后果**：低概率、但一旦发生就是"同一 pageKey 在不同用户看到不同页面"，极难排查。
**修法**：加 `UNIQUE (tenant_id, page_key, applied_token)` 的生成列/函数索引，或加一张 `page_key_binding` 表做唯一绑定。

### P2-2 运行时每次读取都解密 + 全量 SHA-256 校验，且无缓存（**已修，见 §1c**）

- `pages.revision(...).schema()` → `cipher.decrypt(...)` + `sha256Hex(plain)` 比对（`JooqPageTemplateRepository:452-455`），每请求每页执行一次。
- 加上三段查询（模板/发布/修订）与零 `ETag`，一次页面展示 = 3 次 DB + 1 次 AES + 1 次全量哈希。
**修法**：按 `releaseId` 缓存"已解密且已校验"的 schema（缓存命中即跳过解码与哈希），并给 runtime 加 `ETag`/`Cache-Control`。

### P2-3 revision / release 无保留与清理策略（**已修，见 §1c**）

- 全仓只有 IM 的 retention（`V2CommerceIntegration...Retention`），未见 page_revision/page_release 的归档或清理。
- 每次发布/回滚都 +1 修订，草稿保存也 append；单页一年可积累数千行含加密 schema 的 blob。

### P2-4 长文本没有截断：三个高频组件会撑破卡片（**已修，见 §1c**）

- `LowcodePostCard`、`LowcodeTopicChip`、`LowcodeDataList` 均无 `line-clamp/ellipsis`（CSS 检索为空）；`LowcodeOrderCard` 有。
- 后果：一条 300 字的帖子摘要把列表行撑到半屏，或话题名把 chip 撑出容器。

### P2-5 图片 URL 无 scheme/host 校验（**已修 scheme，域名白名单未做，见 §1c**）

- `LowcodeImage` 直接使用 `resolvedSrc`（`LowcodeImage.vue:6,62`），`banner-carousel` 直接 `:src="slide.url"`（:12）。
- `img` 不执行 `javascript:`，所以不是 XSS；但意味着：外部追踪像素、`data:` 大图、失效域名都可以被运营填进页面，无白名单、无失败兜底提示（只有 `asset-failed`）。
- 建议：图片 URL 限制 `https://` + 域名白名单（对象存储域名）+ 失败占位；契约层同步校验。

### P3-1 组件版本是"装饰性"的（**证伪，见 §1d**）
所有组件 `componentVersion: '1.0.0'`，schema 校验 semver，但运行时按 type 取唯一实现，从不按版本解析。一旦真的需要灰度升级组件，这个字段提供不了任何隔离。**要么明确删除，要么在 manifest 解析处真正按版本分派。**

### P3-2 `priceOf` 只认 number
`LowcodeDataList.vue:107-112` 后端若下发 `"19.90"` 字符串，价格不显示也不报错。契约层目前是 minor number，风险低，但缺防御。

---

## 1b. 第三轮补片：S01 / S03 / S12 / S14（含构建实测）

上一轮专项组被中断后未落盘的四片，本轮补齐。其中 S14 是**真跑构建**，不是估算。

### P1-7 保存冲突只有"丢弃本地"一条路，而且丢弃的下一秒把本地自动保存也删了（**已修，见 §1c**）

链路（静态确定，未做浏览器端逐步复现）：

- `index.vue:4048-4066`：保存返回 409 时，只给两个选项——"重读服务端最新草稿（丢弃本地修改）"和"取消"。没有"本地覆盖服务端"，没有 diff 视图，没有"先导出本地 JSON"。
- `index.vue:4125-4143`：确认重读后直接 `editor.loadFromJson(draft.schema)`，把当前文档整个换掉。
- `index.vue:2192` 注释自述：`loadFromJson` 会清空撤销历史并重置脏态。于是 `dirty` 变 false。
- `index.vue:4395` 的 `watch([page, dirty], scheduleAutosave)` 跑一次 1s 去抖；`4372-4375` 在 `!dirty` 时调用 `clearAutosave()`，`4364-4370` 直接 `localStorage.removeItem`。

净效果：点"重读"之后约 1 秒，localStorage 里那份唯一的未保存副本被删除，撤销栈同时清空。两位运营同时打开同一页、A 先存、B 后存，B 点一下确认，几十分钟的工作没有任何恢复出口（`SAVED_POINTS` 手动保存点只有用户主动点过才存在，不是自动兜底）。

测试盲区也在这：`index.spec.ts:384` 的用例只断言"确认后文档变成服务端草稿"，没有断言本地副本是否仍可恢复，等于把危险行为写成了预期。

建议：重读前先落一份 `feige-lowcode-v3-autosave-conflict-<pageId>`，并在确认框里给"导出本地 JSON"按钮；有 `schema` 差异时至少展示节点级 diff 条数。

### P2-6 自动保存是"全局单键"，载荷不带 pageKey，恢复横幅会串页（**已改为按页分槽，见 §1c**）

- `index.vue:4159` 只有一个键 `feige-lowcode-v3-autosave`。
- `4336-4342` 载荷只有 `schema / serverPageId / serverVersion / serverRevision / savedAt`，**没有 pageKey 或 routeKey**。
- `4440-4441`：只要进入编辑器时"没有 pageId 且没有 templateKey"，就把上次的备份无条件挂成"恢复上一次自动保存"横幅。
- `4397-4416`：接受恢复后，还会把 `serverPageId / serverVersion / serverRevision` 改写成备份里的值。

于是：编辑 A 页留下未保存改动 → 关掉 → 从"新建页面"入口进来 → 横幅提示恢复 → 接受 → 编辑器载入的是 A 的 schema，`serverPageId` 也指回 A，用户以为在新建，其实在改 A。两个标签页编辑不同页时，后写的一方也会覆盖前者的备份。

建议：键按 `pageId ?? pageKey` 分槽，载荷带 `pageKey`，恢复前做一次 `pageKey` 比对，不匹配就降级成"只读查看/导出"。

### P2-7 预览通道每次全量传整篇文档，接收端每条消息全量校验（**已收窄重复开销；增量协议经评估不做，见 §1c**）

- `preview-channel-v3.ts:45-56`：每次广播都 `JSON.parse(JSON.stringify(schema))` 克隆整篇。
- `:64` 每条消息 `validateLowcodePageSchema`（全树遍历）；`:75` 只按 `revision` 单调去重。

300 节点 / 126KB 文档下，克隆实测 0.77ms（首轮微基准，2× stringify），校验按 O(n) 估 1–3ms，结构化克隆再过一遍。300ms 去抖下编辑期持续有这份开销：能感知，不致命。建议改增量（节点级 patch）或让 iframe 侧只校验顶层结构 + 复用上次校验结果。

### S14 构建实测（本轮真跑，可复现）

命令：`cd apps/admin && npx vite build --outDir dist-measure --emptyOutDir`。默认 `dist/` 因 Windows 文件句柄占用报 `ENOTEMPTY`，换输出目录绕开；构建成功，耗时 1.66s，2819 模块。

| 指标 | 实测值 |
|---|---|
| JS chunk 数 | 173 |
| JS 合计（min） | 4.79 MB |
| CSS 合计 | 573.7 KB |
| `page-editor-v3` 路由 chunk | 191.05 KB（gzip 50.23 KB） |
| 编辑器静态首屏依赖 | 17 个 chunk，合计 920 KB（min，下界） |
| 首屏最大单件 | `client-*.js` 247.66 KB、`vendor-*.js` 142.31 KB、`es-*.js` 138.44 KB、`vue-i18n-*.js` 57.97 KB |
| 超 500KB 告警 chunk | 1 个（`index.esm-*.js` 799.26 KB / gzip 273.24 KB，Element Plus 主体） |

两个可动手的结论：

1. **编辑器 chunk 本身是健康的**：50KB gzip，说明模板/注册表没有塞进这个路由 chunk，懒加载是做了的。
2. **模板常量只有一份，但曾随共享 chunk 全站下载（已修，见 §1c 已修 14）**：`templates.ts`（约 170KB）实际只打进 `client-*.js`（原 247.7KB → 复测 241.9KB），`admin-*.js` 里的"校园首页"是 i18n 菜单文案，不是模板数据——"重复打包两份"已证伪（§1d 第 5 条）。真实问题是 `client` chunk 被 31 个 chunk 引用，`page-release/index.vue:187` 与编辑器都静态 import 了 templates，Rollup 把它并进共享 chunk，**不做低代码的后台页也在下载这 170KB**。已把发布页改为 `onMounted` 内 `await import`：`client` 241.9 → 24.1KB（-217.8KB），模板独立 chunk 217.7KB 只在发布/编辑器路由加载；总 JS 4952.1 → 4952.8KB（只是挪位置，不增总量）。

### 三处被证伪的"看起来像 bug"（本轮顺手核过，避免下一轮重复挖）

- `committed` 合并键（`useLowcodeDocument.ts:306-310`）不压历史不是漏写：连续同键修改（颜色拖动）本就只该占一条撤销记录。
- `fallback-canvas.ts` 不是"降级就残废"：3.5s 存活探测失败后切内置画布，点选/拖放/增删/落点解析都在，只是不做像素级保真（文件头已声明边界）。
- 预览消息 `arm-insert` 的"半 setState"不是漏校验：`:310-312` 明确要求两个字段同为 null 才放行。

### 顺带回答"每个按钮能不能自定义"

`component-registry.ts` 里 `button` 的 `propsSchema` 只有 4 项：`label`(1-20 字)、`size`(small/medium/large)、`tone`(primary/secondary/ghost/danger)、`disabled`；`styleSchema` 挂 `BASIC_STYLE`，但渲染端 `LowcodeButton.vue:46-54` 只吃 5 个键。

所以：文案可改、尺寸 3 档、语义色 4 档、可禁用，共 12 种语义外观 + 少量样式微调。**没有** icon、没有 block/整宽、没有 loading、没有二次确认、没有埋点 id、没有"主/次文案"双行。对标一线（按钮通常还有 icon 位、形状、加载态、点击防抖、事件多动作），这里属于"够用但不多样"。

### 结论修正

首轮综合 6.2/10 下调到 **5.8/10**：治理与协议仍是 A 级（消息族全有类型守卫、COW 快照、幂等键在草稿侧已做），但"冲突即丢工作"和"列表静默缺字段"这两条会让运营不敢用，属于可用性硬伤，不是表达力问题。

## 1c. 修复落地（本轮已改代码，非仅建议）

按 §1b 的前三条 + 数据投影落了补丁，测试先行：每处先补一条能钉住旧行为的用例，再改实现。

### 已修 1：数据投影丢点号字段（P1-1）

- 改动：`apps/mini-program/src/v2/lowcode/data/data-source-fetcher.ts:55-90`，新增 `readPath/assignPath`，投影按点号路径取值并还原成嵌套结构；仍是"只按注册表白名单取字段"，未登记的同层字段照旧被剥离；`__proto__/constructor/prototype` 段直接跳过。
- 新增用例：`data-source-fetcher.spec.ts`"点号字段还原成嵌套结构"，钉住 `rider.handle → item.rider.handle` 与 `publisher.phone`（未登记）不外流。
- 结果：mini-program 低代码 46 文件 **455 通过**（原 454）。

### 已修 2：409 重读会连本地自动保存一起删（P1-7）

- 改动：`apps/admin/src/v2/views/page-editor-v3/index.vue:2197` 新增 `backupLocalBeforeReload()`，在 `:4100` 的"确认重读"分支里先执行：① 把当前文档写进 `feige-lowcode-v3-conflict::<pageId>::<ts>`；② 直接下载 `<pageKey>-conflict-<rev>.json`。之后才 `loadExistingDraft`。
- 文案同步：`draftConflictConfirm / draftConflictConfirmOk` 四语（zh-CN / zh-TW / en-US / ja-JP）改为"先把本地修改导出为 JSON 再载入"，确认按钮改叫"导出本地并重读"，不再用"丢弃本地"的说法。
- 新增用例：`index.spec.ts`"保存 409 冲突：确认重读前先留 conflict 备份"，断言备份键存在、`pageKey` 正确、备份里含冲突前的标题，且重读仍然生效。
- 结果：编辑器 14 个 spec **275 通过**（原 274）。

### 已修 3：自动保存单键互相覆盖（P2-6）

- 改动：`index.vue:4393-4465`，备份键改为 `feige-lowcode-v3-autosave::<pageId|pageKey|new>`；载荷补 `pageKey`；`lastAutosaveSlot` 记录上一槽，清除时两槽一起清（否则首次保存后 pageKey 槽会留下孤儿备份，保存成功仍能被恢复重存）；旧单键只读兼容、新代码不再写。
- 新增/调整用例：自动保存用例改为断言槽位键 `...::home`，并在保存后断言该槽被清空。
- 语义保留：new 槽仍可恢复带 `serverPageId` 的旧备份（横幅本身写明"上一次自动保存"，恢复后指回原页），这块没改变行为，只解决了"后写的标签覆盖前一页备份"。

### 已修 4：`boxShadow` 编辑器能存、发布必挂（P1-4）

- 契约侧：`packages/api-contract/src/lowcode/page-schema-v3.ts:77` 把 `boxShadow` 正则从"宽到什么都过"收紧为 `^[a-zA-Z0-9 ,.#%()_-]{1,120}$`（允许 `rgba(0,0,0,.2)`、多层逗号、`#fff`、百分比与负值，仍拒绝 `;`、引号、`url(` 等注入面）。
- 服务端：`server-v2/.../LowcodeSchemaPrecheck.java` 新增 `BOX_SHADOW` 同形 pattern，并把 `boxShadow` 从通用 `STYLE_VALUE` 列表移出、单独走 `checkStyleValue`，两端从此同源。
- 用例：TS 补 rgba 有效 / 分号或单引号无效 / 超 120 无效；Java 新增 `boxShadowMatchesContractPattern`（rgba 多层 + 十六进制通过，分号、超长、纯数字拒绝）。
- 结果：`page-schema-v3.spec.ts` 55 通过；api-contract 全套 19 文件 245 通过；`LowcodeSchemaPrecheckTest` 36 通过。

### 已修 5：复制动作"成了也报、没成也报"（P1-5）

- 改动：`apps/mini-program/src/v2/lowcode/action/action-executor.ts` 的 `copy-text` 分支删掉自己那句 `platform.toast(t('mini.common.copied'))`，提示统一由 `transports.setClipboard` 发（它才知道非安全上下文要不要给"长按复制"指引）。
- 用例：`action-executor.spec.ts` 增加 `expect(platform.toast).not.toHaveBeenCalled()`，防止再有人加回第二条提示。
- 结果：mini-program action + render 39 文件 402 通过。

### 已修 6：发布接口不读幂等键，违反仓库自己的契约（P1-6）

- 事实校正：`packages/api-contract/openapi.yaml` 的 `adminReleasePage` **本来就声明了 `IdempotencyKey` 参数**，`apps/admin/src/v2/api/client.ts:773` 也对所有写操作自动生成并复用 key —— 所以这不是契约缺口，是服务端单方面违约，管理端每次发布实际都在带键、被忽略。
- 改动：`V2AdminOperationController.releasePage` 改为 `requireIdempotencyKey` → `scopedKey("pages.release:" + pageId + ":" + action)` → `fingerprint(...)` → 先查重放 → `reserveOrReject` → 原有 OFFLINE/PUBLISH 分支包在 try 内，成功 `complete(releaseId)`、异常 `abandon`；新增 `replayReleaseIfPresent`，按 `pages.history(templateId, 50)` 找回 releaseId，找不回抛 `IDEMPOTENT_REPLAY`（同键请求仍在处理时的正确语义）。
- 用例：`V2AdminOperationControllerTest` 给 4 处 `POST /api/v2/admin/pages` 补键；新增 `releasePageRequiresAndReplaysIdempotencyKey`：缺键 400 且 `publish` 一次都没调；同键同体重放返回同一发布单、`publish` 只调 1 次。
- 结果：`feige-web` 该测试类 **57 通过 / 0 失败 / 0 跳过**，`Maven BUILD SUCCESS`（含上游 9 个模块）。

### 已修 7：图片地址无 scheme 收窄（P2-5，部分）

- 新增 `apps/mini-program/src/v2/lowcode/safe-link.ts` 的 `safeImageSrc()`：只放行 `http(s)://` 与站内相对路径，拒绝 `data:/blob:/file:/javascript:` 与协议相对 `//host`，并限制 2048 字符、拒绝空白与反斜杠。
- 接入两处：`LowcodeImage.vue` 的解析结果过一遍（非法即按 `asset-failed` 走占位），`LowcodeBannerCarousel.vue` 改为 `safeImages` 计算属性——非法 slide 整张剔除，不渲染空 `src`，只剩一张时自动不显示指示点。
- 用例：`safe-link.spec.ts` 新增 3 组（放行 / 拒绝 scheme / 边界），`LowcodeBannerCarousel.spec.ts` 新增"非法 slide 剔除"，新增 `LowcodeImage.spec.ts` 3 例（https 正常、data: 失败、//host 与空串失败）。
- 结果：mini-program 低代码 **47 文件 / 462 用例通过**（原 46 / 455）。
- **未做**：域名白名单。仓库目前没有"对象存储/CDN 域名"配置源，硬编码白名单会把合法页面打成占位图，属需要产品+运维先给域名清单的改动，故只做了协议层收窄。

### 已修 8：长文本撑破卡片（P2-4）

- `LowcodePostCard.vue` 正文改 `-webkit-line-clamp: 3`；`LowcodeDataList.vue` 标题/描述各 2 行；`LowcodeTopicChip.vue` 话题名单行省略（`min-width: 0` + `text-overflow: ellipsis`），chip 本体加 `max-width: 100%`，避免长话题把 chip 撑出容器。
- 未加"展开全文"交互：截断只是防撑破，是否要点击展开属产品交互设计，不在本轮。
- 结果：CSS 变更，jsdom 无法断言视觉效果；低代码 47 文件 462 用例仍全绿（无布局相关用例回归）。

### 已修 9：同 pageKey 多份 APPLIED 方案（P2-1）

- 迁移：`V189__page_template_applied_binding.sql` 沿用本仓库 V16/V131 的"STORED 生成列 + 唯一索引"写法——`applied_binding = IF(state='PUBLISHED' AND published_revision IS NOT NULL, CONCAT(tenant_id,'|',page_key), NULL)`，`UNIQUE (applied_binding)`。归档/未发布行落 NULL 不占唯一位，历史数据与归档方案不受影响；回滚 `U189` 删索引与列。
- **配套顺序修正（关键）**：`PagePublisher.markResultInternal` 原来是"先 `repointPublished` 把自己置 PUBLISHED，再归档兄弟方案"。加了唯一键后这个顺序会自己撞自己——第二份方案发布时先置 PUBLISHED 就与第一份冲突，发布直接 409。已改为**先归档兄弟、再移动本方案指针**，事件投递顺序不变。
- 撞键语义：`JooqPageTemplateRepository.updateTemplate` 捕获 1062 且 `conflictsOn(uk_page_key_applied)` → `CONFLICT("同 pageKey 已有另一份已发布方案，请先归档再发布: <pageKey>")`，不再落成泛化 500。
- 用例：`JooqPageTemplateRepositoryTest` 新增"撞 uk_page_key_applied 转 CONFLICT"。
- 结果：`JooqPageTemplateRepositoryTest` 9 通过、`PagePublisherTest` 23 通过；迁移门禁 189/189、V1..V189 连续、回滚一对一，schema catalog 0 问题；**真跑 `V2SchemaInstallIT`（Testcontainers MySQL）5 通过**，V1..V189 全链在真实库上装通（该命令随后因 jacoco 覆盖率阈值对子集运行报 BUILD FAILURE，属门禁口径，不是迁移失败）。

### 已修 10：运行时重复解密 + 无 HTTP 缓存（P2-2）

- 仓储层（`JooqPageTemplateRepository`）：新增按 `revisionId` 的已解密明文缓存（LRU 128 条、TTL 60 秒），命中且 DB 读到的 `schema_checksum` 未变时跳过 AES-GCM 解密与全量 SHA-256；checksum 一变立即重新解密并重新校验、不一致照旧抛 `INTERNAL_ERROR`。revision 只追加，所以不需要失效钩子；发布写新行，天然不吃旧缓存。
- 取舍写进注释：TTL 60 秒把"只改密文列、不同步改校验和"这种篡改的发现延迟压到 ≤60s（原先每次读都发现），换取热页面重复拉取不再跑 AES + 哈希。
- HTTP 层（`V2LowcodeRuntimeController`）：响应加 `ETag = "<releaseId>"`（releaseId 指向不可变快照，换版即换 ETag）与 `Cache-Control: private, max-age=60`（同 URL 跨租户内容不同，不能进共享缓存）；`If-None-Match` 命中返 304。契约同步补 200 headers 与 304 响应。
- 用例：控制器 5 通过（新增"命中返 304、换版后旧 ETag 仍 200"）；仓储 9 通过；api-contract 当时 245 通过（后续 §已修 11 加例后为 246）。
- **未验证**：微信小程序原生网络层对 304 的处理未在真机确认——端侧目前显式发 `Cache-Control: no-cache`（`services/api/lowcode.ts:23`）会触发条件请求；H5/XHR 由浏览器透明回放缓存体，原生端理论上同样由网络层处理，但没有实测证据。

### 已修 11：预览接收端双校验 + 整篇深拷贝（P2-7 收窄，增量协议未做）

- 事实校正：发送端本来就有 300ms 去抖（`index.vue:4005-4010`），并非"每次按键一条"；schema 上限 256KB。真正的浪费在接收端：`isLowcodePreviewMessage` 校一遍、`getLowcodePreviewState` 再校一遍，等于每条消息对整篇文档跑两次全量校验；通过后还把已结构化克隆的 schema 再用 `JSON.parse(JSON.stringify())` 深拷贝一次。
- 改动：`preview-channel-v3.ts` 抽出单次入口 `readDocument`，两个导出函数共用同一份校验结果；接收端直接复用消息里的 schema（BroadcastChannel / postMessage 已结构化克隆，对象本就独立），只对很小的 `global` 保留独立拷贝并按既有职责做页面级归一化。
- 用例：新增"接收端不整篇深拷贝：schema 复用消息对象、global 独立一份"，防止有人把 clone 加回来。
- 结果：api-contract 19 文件 / **246 通过**（原 245）；消费端 `editor-preview-v3` 2 文件 / 20 通过。
- **为什么不做增量 ops 协议**：收益是每条消息少传几十 KB，代价是要新增 op 应用/回退/乱序/丢包重放与两侧版本兼容，一旦应用出错预览会静默错位——比现在的全量快照难排查得多。300ms 去抖 + 256KB 上限下，全量快照是更稳的解；这一条按产品取舍结案，不再挂在 P2 队列。

### 证伪 4：`componentVersion` 不是装饰字段（P3-1）

- 原判断："运行时按 type 取唯一实现，版本字段提供不了隔离"——前半句对，后半句错。
- 证据：`component-registry.ts:1440-1454` 的 `resolveComponent(type, version)` 是真实的 semver 闸门（主版本必须一致、注册表版本 ≥ 请求版本），版本不兼容直接返回 `version-incompatible`；`render/node-view.ts:60-67` 据此把节点判成 `version-incompatible` 并以受控占位渲染；发布侧 `checkAgainstRegistry`（`component-registry.ts:1496-1499`）把 `COMPONENT_VERSION_INCOMPATIBLE` 记为 **blocking**，直接阻断发布。
- 结论：当前模型不是"同一组件多版本共存分派"，而是"注册表单版本、只增不破、越界即阻断"。这是合理设计，不是缺陷；P3-1 从问题清单移除。

### 已修 12：`priceOf` 只认 number（P3-2）

- 抽到 `apps/mini-program/src/v2/lowcode/render/format-amount.ts` 纯函数：`minorAmountOf`（非负安全整数或纯数字串）、`yuanAmountOf`（number 或一两位小数字符串）、`formatPrice`（分优先、其次元，无有效值返回空串）。
- 拒绝面：`"19.9"` 当分、负数、`1e3`、`¥19.90`、`1,990`、三位小数一律不认——不静默显示 `¥0.00`，也不猜千分位。
- 接入 `LowcodeDataList.vue:106-109`；新增 `format-amount.spec.ts` 3 组 6 例。
- 结果：mini-program 低代码 **48 文件 / 468 用例通过**（原 47 / 462）。

### 已修 13：编辑器可以把页面建在"永远不渲染"的 pageKey 上

- 事实：`LOWCODE_PAGE_ROUTES` 共 68 条，但真正有宿主消费的是 **43 条**——30 条 `miniProgram` 指向低代码宿主路由，13 条是端上已挂 `<LowcodeShell>` 的壳/整页宿主 key（`shell-slots.spec.ts` 逐条断言）。剩下 **25 条原生-only**（`wallet`、`settings`、`search`、`auth`、`publish`、`content-detail`、`user-profile`、`errand-order`、`feedback` 等）只是导航目标，发布上去不报错、不白屏，页面永远不变。
- 改动：`route-registry.ts` 新增 `MOUNTED_LOWCODE_PAGE_KEYS`、`isRenderablePageKey()`、`renderablePageRoutes()`；编辑器工具栏的 pageKey 下拉改用可渲染子集，并保留"当前页自身的 key"作为兜底选项（历史上已建在原生-only key 上的页面仍可打开、可切走，不藏数据）。动作面板的"目标页面"仍用全量注册表——导航目标本来就可以是原生页。
- 用例：`route-registry.spec.ts` 新增 3 组（可渲染/原生-only/子集不重复且真比全量少）。
- 结果：api-contract 该文件 17 通过；编辑器 14 文件 / 275 通过；admin `vue-tsc` EXIT=0。
- 回答"能不能控制每个页面"：**43/68 可配且发布即生效；25/68 是原生页，低代码按设计不接管**（交易/支付/聊天等写路径刻意留在原生，避免第二套状态机）。真正的问题是编辑器过去不区分这两类，现在区分了。

### 已修 14：模板常量随共享 chunk 全站下载（性能）

- 实测（`npx vite build --outDir dist-m1/m4 --emptyOutDir`，Windows 默认 `dist/` 会 ENOTEMPTY）：模板数据只出现在 `client-*.js` 一个 chunk；`admin-*.js` 的"校园首页"是 i18n 文案，所以"两份 170KB"不成立（§1d 第 5）。
- 机制：`page-release/index.vue:187` 与 `page-editor-v3` 都静态 import `templates.ts`（约 170KB），Rollup 把它并进两边共享、又被 31 个 chunk 引用的 `client` chunk → 任何后台页都要下载。
- 改动：`page-release/index.vue` 改 `import type` + `onMounted` 内 `await import(...)`，`templateCatalogRows` 变 `ref`，加载失败退空列表（不拖垮发布页）。
- 结果：`client-*.js` **241.9 → 24.1KB**（-217.8KB）；模板独立 `templates-*.js` 217.7KB 只在发布/编辑器路由加载；总 JS 4952.1 → 4952.8KB（只换位置不加量）。
- 验证：page-release + page-editor-v3 **15 文件 / 298 通过**；admin `vue-tsc --noEmit` EXIT=0。
- 试错记录：先试过给 `api-contract/src/lowcode` 单独 manualChunks（`lowcode-contract` 255.5KB），`client` 瘦到 19.3KB 但它仍静态 import 新 chunk，总字节 4952.3KB 反而 +0.2，等于没省，已回滚。

### 已修 15：发布闸只看硬顶 1000，不认页面自己声明的 maxNodes

- 事实链：`templates.ts` 每份模板都声明 `maxNodes: 300`；端上 `validateLowcodePageSchema` 按 `min(声明值, 1000)` 判；Java `LowcodeSchemaPrecheck` 只校验 `total ≤ 1000` 与 `maxNodes` 落在 1~1000。于是"声明 300、实际 301~1000 节点"的文档能过发布闸，小程序运行到端上再按 300 拒渲染 → 整页 fallback 旧版本，发布成功但线上不生效。
- 改动：`LowcodeSchemaPrecheck` 让 `checkRegions` 返回真实节点总数，发布时再按页面声明的 `compatibility.maxNodes` 复核；超出即 `VALIDATION_FAILED`。硬顶 1000 的检查保留。
- 用例：`declaredMaxNodesIsEnforced` 四组——300/300 过、301/300 拒、301/1000 过、1001/1000 拒；`LowcodeSchemaPrecheckTest` **37 通过**。

### 已修 16：暗夜主题下架（P1-2，按"先下架"决策）

- 注册表 `theme-campus-night-v1` 标 `withdrawn: true`：定义与 token **不删**，历史页面 themeRef 仍解析原值（避免静默回退默认主题把老页变样）；编辑器下拉保留该项、加"已下架"后缀并禁用，不能再新选。
- i18n `pageSettings.themeWithdrawn` 补四语；`theme-registry.spec.ts` 新增断言（night 可解析且 withdrawn、其余 ≥5 套可选）。
- 结果：api-contract 主题 spec 10 通过；编辑器 14 文件 / 276 通过；`vue-tsc` EXIT=0；`check-i18n-keys` 2683 key 通过。

### 已修 17：自带卡面组件的背景/边框提示（P1-3 降级版）

- `panel.ts` 新增 `INNER_SURFACE_COMPONENT_TYPES`（data-card/data-list/post-card/order-card/user-card/notice-bar）与 `hasInnerSurface()`；样式面板对这 6 类显示提示："背景与边框只作用于外框，可能被内层盖住看不见"。
- 不改校验、不禁用：这些键在外框上确实生效，禁用会砍掉边缘/圆角场景；收敛注册表属 A 方案（老页面兼容需单独立口径），留待确认。
- 结果：`panel.spec` 通过（新增基础组件不提示、卡面组件提示）；编辑器 276 通过。

### 已修 18：修订保留策略与清理作业（P2-3）

- 口径：每模板保留最新 **200 版 ∪ 最近 180 天**（两者取并集），**被任何 `page_release` 引用过的修订永不删**——回滚和审计都按 `(template_id, revision)` 找行，删了就毁掉可回滚历史。
- `PageTemplateRepository.purgeRevisions(keepLatest, olderThan)`：逐模板取 `head_revision - keepLatest` 作边界，删"超出版数窗口 ∧ 老于时间窗 ∧ 未被 release 引用"的三重交集；不做一条全局 SQL，避免每页版本号独立造成误留/误删。
- 新增 `PageRevisionPurgeWorker`：`@Scheduled` 每天跑一次（`fixedDelay` 24h、首跑延迟 10min），参数走配置 `feige.v2.lowcode.revision-purge.{enabled,keep-latest,keep-days}`；只有真删了行才打 INFO，异常打 ERROR 留到下一轮。
- 迁移 `V190__page_revision_retention.sql` 把 `schema_catalog.page_revision.retention_days` 从 2555 改成 180，`U190` 回滚；`check-v2-migrations` 190/190、`check-schema-catalog` 0 问题。
- 真库用例 `V2SchemaInstallIT.revisionRetentionKeepsRecentVersionsAndNeverDeletesReleasedOnes`：210 版全部 400 天前 + 1 条 ROLLED_BACK release 引用第 5 版；调用 `purgeRevisions(200, now-180d)` 后断言删 9 行、剩 201 行、第 5 版保留、1~4/6~10 删除、11~210 保留。**真实 MySQL 8.4 跑通**。
- **偏差（如实记录）**：原计划清理动作要写审计事件，但 `OperationAuditGateway` 需要 actor/role，系统作业没有身份，本轮以 INFO 日志（删除行数）代替；如需审计留痕，得给系统作业开一个专用 actor 或直接写 append-only 审计表，属后续小改。

### 1e. 第二批：页面覆盖 + 表达力 + 性能（2026-11-28 续）

详细报告见 [`2026-11-28-lowcode-coverage-wave2.md`](2026-11-28-lowcode-coverage-wave2.md)。这里只记结论与口径变化。

**覆盖**：`route-registry.ts` 从 68 条增至 75 条；新增 7 个原生页顶部运营位槽（favorites / notifications / membership / topics / topic-feed / listing-publish / errand-publish），并把校园页自绘整页分支的 `campus-index` 改成已登记 `campus`（原 key 未登记，发布必被拒，试点从上线起无法上线）。整页 30 + 自绘整页 1 + 壳 13 + 槽 7 = **51/75 有低代码挂载点**，24 个业务芯仍原生。槽未发布时渲染为空，不改原页面；槽不是导航目标，`*-slot` 已从原生路由参数白名单比对中排除。

**表达力**：
- 按钮（`component-registry.ts:670-686`）：+ `iconKey`（6 个受限字形）、`block`、`tone=success`、`confirmText`（二次确认，宿主 `showModal`，取消/异常一律不执行）；渲染端走共享 `render/icon-glyphs.ts`，不放开任意 SVG/上传。
- 容器（`component-registry.ts:355-369`）：+ `gap` / `align` / `justify` / `wrap`，`LowcodeContainer.vue` 映射 CSS。
- 自带卡面（P1-3 升级）：post-card / order-card / user-card / notice-bar / data-card 的边框/圆角/背景落到真实卡面；data-list / wallet-ledger 卡片 item 同口径。
- 仍缺：Repeater、逐组件样式语义矩阵、按钮 loading（执行器同步契约，做不了真 loading）。

**性能**：发布中心 `page-release/index.vue:242-245` 空闲预取编辑器路由（最终构建 189.24KB / gzip 49.65KB）；运行时 ETag+304、服务端明文 LRU 沿用上一批。`defineAsyncComponent` 拆 4 个重组件在 jsdom 下挂载失败，已回滚，不再尝试。

**回归**：contract 251、mini 1914、admin 299、Java 37 全通过；admin/mini `vue-tsc` EXIT=0；`vite build` 成功；`assert-v2-only` / `check-contract-sync` / `check-i18n-keys`（2684 key）通过。真机与 staging 发布态未验证。

### 验证状态（如实记录）

| 检查 | 结果 |
|---|---|
| mini-program 低代码测试 | 48 文件 / 468 用例 通过 |
| admin 编辑器测试 | 14 文件 / 276 用例 通过 |
| api-contract 契约测试 | 19 文件 / 250 用例 通过（含 boxShadow 收紧后的 55 条 schema 用例、主题 withdrawn 用例） |
| 预览消费端 | `editor-preview-v3` 2 文件 / 20 用例 通过 |
| 后端 `feige-web` | `V2AdminOperationControllerTest` 57 通过；`LowcodeSchemaPrecheckTest` 37 通过；mvn `BUILD SUCCESS` |
| 后端 `feige-platform/infrastructure` | `PagePublisherTest` 23 通过；`JooqPageTemplateRepositoryTest` 9 通过 |
| 运行时端点 | `V2LowcodeRuntimeControllerTest` 5 通过（含 304/ETag） |
| 迁移 | `check-v2-migrations` 190/190、回滚一对一；`check-schema-catalog` 0 问题；`V2SchemaInstallIT`（真实 MySQL）6/6 通过 |
| 集成泳道注意 | 子集跑 `-Pintegration` 会因 jacoco 覆盖率闸 `BUILD FAILURE`，但 Surefire 报 `Tests run: 6, Failures: 0, Errors: 0`；这不是测试失败 |
| i18n key 一致性 | `check-missing.mjs` 通过；`check-i18n-keys.mjs` 2683 key 四语全解析 |
| admin `vue-tsc --noEmit` | **有既有错误**，3 个都在本次未触碰的文件：`secondhand/dispute-workbench/useDisputeWorkbench.ts:67`（`listSecondhandDisputes` 未定义）、`shared/format.ts:1107/1131`（`Record` 无索引签名）。工作树有 420 个未提交改动，这三处属既有问题，不是本次补丁引入；改动文件本身零类型错误 |
| 真机/浏览器端验证 | 未做。conflict 备份与下载链路只在 jsdom 单测覆盖，未在真实浏览器点过 |

### 仍未动（需要产品决策或更大改动）

- ~~P1-2 暗色主题~~：已按"先下架"落地（§1c 已修 16）。
- ~~P1-3 样式面板~~：已给 6 类自带卡面组件加"背景可能被盖住"提示（§1c 已修 17）；注册表按真实消费收敛（A 方案）仍未做。
- ~~P2-3 修订保留策略~~：已落地代码 + 真库用例（§1c 已修 18）；审计事件留痕未接，以 INFO 日志代替。
- P2-7 预览全量广播：要改增量协议，属架构级（评估后判定当前全量快照更稳，暂不做）。

## 2. 为什么这些比"缺表达式"更该先修（PM 视角）

第一轮的结论是"表达力 C 级"，但表达力是**加法**：缺 Repeater，运营少做一种页面。
本轮这批问题是**减法**：已经做出来的页面会静默坏掉、设置了不生效、报错互相打脸。

- P1-1 让"跑腿订单/二手订单"两个真实业务页的关键信息少一半，且没有任何报错。
- P1-2 让 7 套主题里的 1 套直接产出不可读页面。
- P1-3 让 30 个组件的样式面板有 3 种命运，运营无法建立"所见即所得"的信任。
- P1-4 让一次样式尝试变成"整页存不进去"。
- P1-5 让"复制"这个高频动作在弱环境里说谎。

**信任一旦破了，后面加 10 个组件也补不回来。** 建议把本轮 P1 全部放进"下一个迭代必须清零"，再谈 Repeater。

---

## 3. 修复顺序（按 ROI）

| 顺序 | 事项 | 工作量 | 依赖 |
| --- | --- | --- | --- |
| 1 | P1-4 boxShadow 双侧对齐 + 对账用例 | 0.5 d | 无 |
| 2 | P1-5 复制只提示一次 | 0.5 d | 无 |
| 3 | P1-1 投影支持点号路径 + fetch→render 端到端用例 | 1~2 d | 无 |
| 4 | P1-3 样式生效矩阵驱动面板 | 1~2 d | 附录 A |
| 5 | P1-6 release 幂等 | 1 d | 无 |
| 6 | P1-2 主题作用域变量 | 2~3 d | 设计确认暗色是否保留 |
| 7 | P2-2 runtime 缓存 + ETag | 2~3 d | 无 |
| 8 | P2-1 唯一索引 + P2-3 保留策略 | 1~2 d | 迁移窗口 |
| 9 | P2-4 截断、P2-5 图片白名单 | 1 d | 无 |
| 10 | ~~P3-1 组件版本：删除或真分派~~ 已证伪，version 是发布阻断项 | — | — |

---

## 4. 验收标准（可直接进 DoD）

- [ ] 任一页面样式键，面板显示"可设置"即必须在端上产生可见变化；矩阵自动测覆盖 59 组件 × 41 键
- [ ] 跑腿/二手订单列表在真实 fixture 下，发布者/骑手/买家/订单号/费用行非空（有空则显式占位）
- [ ] 7 套主题 × 5 类容器对比度 ≥ 4.5:1，暗色主题有快照
- [ ] `rgba()` 阴影可保存、可发布；随机 200 例 TS/Java 结论一致
- [ ] 非安全上下文下复制只出现一条失败指引
- [ ] 同 Idempotency-Key 重放 release，返回首次结果且审计不重复
- [ ] 同一 (tenant, pageKey) 只允许一条 APPLIED（数据库约束）
- [ ] runtime P95 ≤ 150ms，缓存命中 ≥ 95%，解密/哈希不重复执行

---

## 附录 A：组件 × 样式消费矩阵（节选，完整版由脚本可复现）

| 组件 | 消费的样式键（节选） | 背景/边框是否落包裹层 |
| --- | --- | --- |
| text / rich-text | color / fontSize / lineHeight / textAlign | 是（文本类背景=高亮块，可用） |
| button | fontSize / fontWeight / color / textAlign / borderRadius | **是（按钮本体不吃背景/宽高）** |
| image | borderRadius（无 fit 之外样式） | 是 |
| data-card | 无 | **是（内层自带 surface，设置不可见）** |
| data-list | color / fontSize / fontWeight | **是（card 变体自带 surface+shadow）** |
| post-card | color / fontSize / lineHeight | **是（气泡自带 surface-muted）** |
| notice-bar | 无 | 是 |
| form-button | backgroundColor / borderColor / borderWidth / borderRadius / color / fontSize / fontWeight / height | 否（真透传） |
| form-input | 全套（含 border/bg/bgColor） | 否 |
| page-header / page-footer | backgroundColor / color / fontSize / height | 否 |
| container / stack / row / grid / card | 无（本身就是包裹层） | 设计如此 |

统计口径：59 个注册组件中 30 个挂 `FULL_STYLE`（41 键全开），其中 20 个非容器组件不消费背景/边框。

## 附录 B：数据源点号字段 vs 组件读取（实证）

| 数据源 | 注册表声明 | 组件实际读取 | 投影后结果 |
| --- | --- | --- | --- |
| ds-errand-orders | `publisher.handle`、`rider.handle`、`source.kind` | `item.publisher?.handle`、`item.rider?.handle` | **undefined → 空** |
| ds-secondhand-orders | `buyer.handle`、`seller.handle`、`errand.orderNo`、`feeBreakdown.*` | `item.buyer?.handle`、`item.errand?.orderNo` | **undefined → 空** |
| ds-* (通用) | `source.*` | `item.source?.kind` | **undefined → 空** |

## 附录 C：本轮执行的命令与结果

```
node scripts/v2/check-i18n-keys.mjs                      → 通过：2683 key × 4 语言全部可解析
组件分支解析（LowcodeNode.vue）                          → 58 个分支块，逐块提取 styleStrProp/styleNumProp
样式规格统计（component-registry.ts 分块）                → FULL_STYLE 30 / 自定义 24（5 块未解析，不影响结论方向）
投影链路核对（data-source-fetcher.ts:48-55 + 组件读取点）  → 点号字段必然丢失
校验器比对（page-schema-v3.ts:77 ↔ LowcodeSchemaPrecheck.java:81,635） → 字符集与长度双分叉
```

未验证（按仓库证据政策单列）：
- 暗色主题下"浅底浅字"的真机截图（机制成立，视觉后果未截图）
- runtime 加密/哈希开销的 QPS 级压测
- 编辑器 chunk 体积（未构建）

## 附录 D：2026-11-28 收口回归（18 项修复打包验证）

```
apps/admin       npx vue-tsc --noEmit                                   → EXIT=0，0 个 error TS（上一轮记录的 3 个既存错误在工作树演进后已消失）
apps/admin       npx vitest run src/v2/views/page-editor-v3             → 14 文件 / 275 通过
apps/admin       npx vite build --outDir dist-regress --emptyOutDir     → 成功，1.72s（产物已删）
apps/admin       npx vitest run page-release + page-editor-v3            → 15 文件 / 298 通过（含模板懒加载）
apps/admin       npx vite build（dist-m1 对比 dist-m4）                  → client-*.js 241.9 → 24.1KB（-217.8KB），templates chunk 217.7KB 仅低代码路由加载
server-v2         mvn -pl feige-platform -am -Dtest=LowcodeSchemaPrecheckTest → 37 通过（含 maxNodes 声明强制 4 例）
apps/mini-program npx vue-tsc --noEmit                                  → EXIT=0
apps/mini-program npx vitest run src/v2/lowcode                          → 48 文件 / 468 通过
apps/mini-program npx vitest run src/v2/pages                           → 1433 通过（含 editor-preview-v3 20）
packages/api-contract npx vitest run                                    → 19 文件 / 250 通过
server-v2         mvn -B -ntp -pl feige-web -am test                    → BUILD SUCCESS；feige-web 1200 通过，上游模块测试同批通过
server-v2         mvn -Pintegration -Dtest=V2SchemaInstallIT test        → 6 通过（含 210 版保留策略真库用例）；随后 jacoco 子集阈值 BUILD FAILURE，非测试失败
node scripts/v2/check-i18n-keys.mjs                                     → 通过（2683 key × 4 语言）
node scripts/v2/assert-v2-only.mjs                                      → 通过（3221 文件 / 0 命中）
node scripts/v2/check-contract-sync.mjs                                 → 通过（未登记差异 0）
node scripts/v2/check-v2-migrations.mjs + check-schema-catalog.mjs      → 190/190、回滚一对一、0 问题
V2SchemaInstallIT（Testcontainers MySQL）                                → 6 通过，V1..V190 全链装通
```

仍未验证（不影响上述结论成立，但发布前必须补）：
- 微信小程序真机：`//host`/`data:` 图片占位、304 条件请求的实际表现
- 浏览器手动走查：冲突备份下载、复制提示单条、长文本截断的三档视觉
- staging 上 V189 迁移的真实数据预检（有无重复 PUBLISHED 行）

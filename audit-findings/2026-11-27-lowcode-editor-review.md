# 低代码编辑器（页面装修平台 v3）评估报告

- 审查对象：`apps/admin/src/v2/views/page-editor-v3`、`apps/mini-program/src/v2/lowcode`、`packages/api-contract/src/lowcode`、`server-v2` 页面发布链路
- 审查日期：2026-11-27
- 审查方式：静态逐文件审读 + 注册表/路由/组件覆盖统计 + 实际跑测试与门禁 + 编辑提交开销微基准
- 后续：第二轮深度切片审查见 `audit-findings/2026-11-28-lowcode-deep-slice-review.md`（含本报告 3 条结论的修正与 6 条新增 P1）
- 证据边界：未做真机（微信开发者工具）与浏览器人工走查，未接 staging 复测发布；性能数字来自本机 Node 微基准与代码路径分析，不等于端上实测。凡"未验证"的结论在下文单独标注。

---

## 0. 结论摘要（先回答四个问题）

| 问题 | 结论 | 评分 |
| --- | --- | --- |
| 这套编辑器整体怎么样 | **成熟的"受控装修型"低代码，工程纪律强于表达力**。契约、校验、发布、回滚、降级链条完整，测试厚；但它本质是"页面装修 + 只读数据展示"，不是通用低代码平台。 | 综合 **6.2 / 10** |
| 能不能控制每个页面 | **不能**。68 个 pageKey 里，30 个可整页编排、13 个只交出页头/页脚条带、其余 25 个原生核心页完全不可编排；tabBar 三个入口（广场/消息/我的）仍是原生页，且 `profile` 这类 key 在编辑器里改的是"平行页"，线上 tab 不受影响。 | 覆盖 **4 / 10** |
| 性能如何 | 编辑器在 300 节点上限内可用（本机实测单次编辑簿记约 1~2 ms，最坏 3~4 ms）；**真正的瓶颈在服务端与端侧取数链**：每次页面展示 3 次 DB 查询、零缓存、端侧全量重拉+重校验。 | **7 / 10** |
| 完善度 / 每个按钮是否都能自定义 | **不是**。样式 41 项但组件只消费子集；`button` 的背景/边框/宽高落在包裹层而非按钮本体；业务组件内按钮文案写死在词典；`share` 动作只弹提示不分享；写操作只有 1 个。 | 完善度 **5.5 / 10** |

一句话定位：**它是一套"很规矩的小程序页面 CMS"，离"一线低代码平台"差三件事——表达式、可复用模板（Repeater）、写入与流程编排。**

---

## 1. 这套平台现在是什么（实测规模）

| 维度 | 数量 | 出处 |
| --- | --- | --- |
| 注册组件 | 59（basic / layout / data / business 四类） | `component-registry.ts` |
| 运行时已实现组件 | 59（无登记未实现项） | `render/node-view.ts` `IMPLEMENTED_COMPONENT_TYPES` |
| 页面模板 | 42（`*-shell-v1` 12 个 + 整页 30 个） | `templates.ts` |
| 注册 pageKey | 68 | `route-registry.ts` |
| 整页低代码 pageKey | 30 | 同上（`miniProgram=/v2/pages/lowcode/index`） |
| 壳（页头/页脚条带）pageKey | 13 | `LowcodeShell page-key=...` 挂载点 |
| 原生独占 pageKey | 25 | 差集 |
| 数据源 | 31，全部 GET，字段白名单 + 租户由服务端上下文决定 | `data-source-registry.ts` |
| 动作类型 | 11（navigate/back/login-gate/open-modal/copy-text/call-phone/share/track-event/native-business-action/form-submit/settings-save） | `action-registry.ts` |
| 原生业务动作 | 13（登录、发帖、下单、私信、报名…） | `native-actions.ts` |
| 可写操作（页面内提交） | **1**（`profile-privacy`） | `settings-operations.ts` |
| 样式键 | 41（含四边边框、四角圆角、逐向间距） | `style-spec.ts` |
| 主题 | 7 | `theme-registry.ts` |
| 编辑历史 | 50 步（带可读步骤名、可跳转） | `useLowcodeDocument.ts:38` |
| 源码体量 | 编辑器 `index.vue` 4448 行 + 文档核心 1708 行 + 组件分发 1479 行；注册表 96 KB、模板 170 KB | `wc -l` |

技术架构判断：**"契约即唯一真相"做得比多数自研低代码好**——组件/动作/数据源/路由/主题全部登记在 `packages/api-contract`，前后端与两端共用，校验器、面板、渲染器同源。这是这套系统最值钱的资产。

---

## 2. 好的部分（有证据，不是客套）

1. **五层校验闭环**：编辑器实时校验（`page-schema-v3.ts`）→ 存草稿 fail-fast（`V2AdminOperationController.createPageDraft`）→ 发布/回滚红线预检（`requireV3Safe`）→ 端侧拉取后再次校验（`runtime-page-store.ts:84-92`）→ 渲染上限截断（`use-lowcode-page.ts:58-113`）。脏 schema 无法上线的概率很低。
2. **发布模型正确**：修订 append-only + SHA-256 checksum + 模板头乐观锁 CAS + 回滚/下线 + 审计写入（`PagePublisher` / `V2AdminOperationController:220-266`）。发布是"不可变快照"，不是原地改行——比大多数活动页系统严谨。草稿写入时还强制 `schema.pageKey === 模板 pageKey`（`V2AdminOperationController:355-356`），身份漂移在落库前就被挡住。
3. **安全边界清楚**：无 `v-html`/`eval`；外链白名单；导航参数禁注入 `tenantId/schoolId`（`action-executor.ts:64`）；原生动作只命中注册表；低代码运行时不接受任意 path/URL。这是"运营可编辑"场景的必要前提。
4. **降级设计分级且可见**：交易入口在身份数据取不到时降级为不可用（不给"能点的假按钮"），装饰数据失败只留空；`unknown-type / invalid-props / not-implemented` 都有受控占位与上报，不白屏。
5. **测试真的厚**：本次实跑 **973 个用例全绿**（契约 245 / 编辑器 274 / 小程序低代码 454，46+43+19 个文件）；`vue-tsc --noEmit`（admin）零错误；`check-contract-sync.mjs` 通过。
6. **编辑器交互已对齐主流**：多选 + 对齐/分布、Ctrl+C/V/D/A/S/Z/Y、方向键 nudge、右键菜单、可读历史面板、修订 diff、JSON 导入导出、组件搜索/收藏/最近使用、画布失活自动回退、自动保存恢复、快捷键帮助。这些不是在"能改就行"的水平上。
7. **性能预算被写进契约**：schema 256 KB、30 区域、100/区域、总 300（硬 1000）、深 4 层、64 动作、32 绑定，组件还有 `sizeBudgetKb`。有预算的项目才谈得上性能治理。
8. **可观测性意识**：render-issue、data error、action rejected 都有上报通道，失败不静默。

---

## 3. 逐行审查：发现清单（按严重度）

> 说明：4448 行的编辑器不可能逐字复述；下表是对**每个关键文件的高风险行段**逐段核对后的结论，行号可复查。

### P0 — 会误导运营或造成线上坏页

**P0-1 `button` 的背景/边框/宽高是"假能力"**
- `LowcodeNode.vue:53-66` 只给按钮传 `fontSize/fontWeight/color/textAlign/borderRadius`；`LowcodeButton.vue:46-54` 也只消费这五项。
- 其余样式（`backgroundColor/borderWidth/borderColor/width/height`）由 `rootStyle`（`LowcodeNode.vue:6,977-980`）落到 `.lowcode-node` **包裹层**，而包裹层没有独立 CSS 规则、按 web/weapp 的 `view` 语义是块级。
- 后果：运营在面板里设"按钮背景 #1f6feb"，端上出现的是**整行宽的色带 + 中间一个小胶囊**；设"宽度 200rpx"，变的是包裹层宽，按钮本体尺寸不变。而 `button` 的 `styleSchema` 是 `FULL_STYLE`（`component-registry.ts:674`，41 项全开），面板会如实展示所有这些项 → 承诺远大于实现。
- 对比：`form-button`（`LowcodeFormButton.vue:21-49`）拿到了 bg/text/border/radius/height/font，是真能力。**两个按钮组件两种能力集，运营无从判断该用哪个。**
- 修法（1 天）：把背景/边框/宽高/内距显式透传给 `LowcodeButton`；或把按钮样式白名单收窄到真实支持的 5 项，并在面板标注"按钮本体样式 vs 容器样式"。同时统一两个按钮组件的能力集。

**P0-2 `share` 动作不是分享**
- `transports.ts:106-108`：`sharePage()` 只弹一句"请使用右上角分享"的 toast。
- 小程序自 2021 起分享必须由 `button open-type="share"` 触发，`view` 上抛的 tap 无法直接拉起分享面板——这是平台约束，不是 bug，但**产品上呈现为一个"分享按钮"，点下去不分享**。
- 修法（1~2 天）：`share` 动作渲染为带 `open-type="share"` 的真按钮（需要一个专用渲染分支），或在编辑器里明确标注"引导文案"并改名"提示分享"，避免运营误配到主 CTA。

**P0-3 列表组件写死四个槽位 + 字段靠猜**
- `LowcodeDataList.vue:12-17`：只渲染 title / description / price / status 四个文本；无缩略图、无标签、无行内按钮、无自定义字段顺序。
- `titleOf`（:88-96）按 `title→name→pointName→peerHandle→handle→body` 顺序猜；**`body` 被当作标题的兜底**，长正文会被 clamp 成一行标题，语义错误且不可控。
- `priceOf`（:107-112）只认 number；后端若下发 `"19.90"` 字符串，价格直接不显示（不报错、不兜底）。
- 这决定了：**"每个列表的每一行长什么样"不可编排**。对标一线，这是 Repeater/子模板能力缺失，属于表达力天花板问题，不是补几个字段能解决的。

**P0-4 「模板生效页」与「用户实际进入页」错配，且编辑器不提示**
- `route-registry.ts` 把 `profile` 指向 `/v2/pages/lowcode/index`；但 `app.config.ts` 的 tabBar/主包入口是 `v2/pages/profile/index`（原生），且该页只挂了 `user-profile-shell` 之类的局部壳，没有整页低代码。
- 同类的还有 `home`、`forum-home`：除低代码动作内部跳转外，未见原生页面直接跳转到这两个宿主路由，基本属于"平行页面"。
- 后果：运营在编辑器里选 `profile` 改版式、发布成功、线上"我的"页纹丝不动；编辑器里也没有任何标记告诉运营"这个 pageKey 当前线上由谁渲染、是否真的可达"。这是"改了没生效"类投诉的第一来源，比缺组件更伤信任。
- 修法（1 天）：在方案选择器/画布头部标注"线上渲染者：低代码宿主 / 原生页（不可编排） / 未接入"；对不可编排的 key 直接禁用或在发布时警告。中期把 route-registry 的 `miniProgram` 与实际 `app.config` 路由做一致性门禁。

### P1 — 表达力与性能的结构性缺口

**P1-1 没有表达式/插值，内容是"死"的**
- `LowcodeText.vue:1-6` 只渲染字符串；`LowcodeRichText.vue:31-41` 只识别 `#/##/###/-` 三种块。
- 不能写"你好，{{nickname}}"、不能格式化日期/金额/单位、不能做 `price*0.8` 这类计算、不能拼 `第 N 期`。
- 后果：所有"个性化文案"必须做成独立组件或回原生。对标：Retool/Appsmith 的 `{{ }}`、宜搭的公式字段、有赞的"动态字段绑定"都在这一层。

**P1-2 条件只有一条，动作只有一步**
- 条件：`visibleWhen` 单条，算子 `eq/ne/exists/not_exists`（`page-schema-v3.ts`），无 AND/OR、无大小比较、无"当前用户角色/登录态"系统条件（登录态靠 `login-gate` 组件间接表达）。
- 动作：一次点击 = 一个动作；除 `login-gate` 的 `continueActionId` 与 `navigate` 参数映射外，**没有动作链、没有分支、没有循环**（`action-registry.ts` 11 类动作的 config 字段可证）。
- 后果：典型场景"提交成功后关闭弹窗→刷新列表→跳详情"要拆成三个按钮或回原生。

**P1-3 页面内写操作只有 1 个**
- `settings-operations.ts:44-54` 只登记 `profile-privacy`（PUT 隐私设置）。
- `data-source-registry` 31 个数据源**全部是 GET**（注册表类型 `method: 'get'` 写死）。
- 结论：平台能"陈列"，不能"录入"。发帖、下单、报名、评价、上传都必须走 `native-business-action` 跳原生页——这让低代码页只能做"入口页/展示页"。

**P1-4 服务端运行时零缓存，每次展示 3 次 DB 查询**
- `V2LowcodeRuntimeController.java:35-44` 无 `ETag`/`Cache-Control`/服务端缓存。
- `PagePublisher.java:402-409` 顺序查 3 次：模板 → 发布版本 → 修订 schema。
- 端侧 `runtime-page-store.ts:64-104`：**每次 `didShow` 都重新拉取**，即使 `releaseId` 没变；拉取后还要跑完整 `validateLowcodePageSchema` + `checkSchemaAgainstRegistry`；结果只存内存，冷启动无磁盘缓存 → 离线只能 fallback。
- 量化：按小程序日活 1 万、人均 8 次页面展示估算，单这一条链路 ≈ 24 万次 DB 查询/日，全部可被一次 10 分钟级缓存或 ETag 304 消掉。这是**性价比最高的性能修复**。

**P1-5 编辑器每次编辑做 2~3 次全文档序列化**
- `commit()`：`cloneDocForEdit` + `sameJsonValue`（两次 `JSON.stringify` 全文档）`useLowcodeDocument.ts:160-162,300-305`；`byteSize` 再算一次（:1720）；`validationReport` 每次变更全量复检。
- 自动保存：`watch([page, dirty], deep: true)` + 1s 防抖写 localStorage（`index.vue:4390-4395`），300 节点文档约 126 KB，**每秒一次同步写 126 KB**。
- 本机实测（126 KB / 300 节点 / 60 动作，Node 22，非浏览器）：2×stringify **0.77 ms**、全文档深扫 **0.27 ms**、COW 克隆 **0.016 ms**。叠加 Vue 深响应代理与手写/渲染，实测路径粗估 **2~4 ms/次编辑**。
- 判断：**在 300 节点上限内不构成卡顿**，但这是"线性 O(n)"设计：若放开到服务端允许的 1000 节点，单次编辑 ~10 ms，拖拽属性会开始掉帧。应做增量：dirty 标记 + 结构哈希缓存，或在 coalesce 期间跳过全量比较。

**P1-6 覆盖面：核心页仍原生，低代码是"平行路由"**
- `app.config.ts` tabBar 三入口是 `feed / dm-list / profile` 原生页；`home`、`forum-home`、`profile` 的整页低代码版本是 `/v2/pages/lowcode/index?pageKey=...`，只能由低代码动作或 H5 别名进入。
- 25 个原生独占页包含：auth、campus、publish、feed、wallet 系列（提现/流水/支付）、address-book、membership、notifications、search、security、settings、topics、content-detail、user-profile、errand-order 等。
- 也就是说：**运营能改"装修层"，改不了"交易与身份层"**。这与"控制每个页面"的期望有实质差距。

**P1-7 双份校验器（TS 998 行 / Java 866 行）**
- `page-schema-v3.ts` 与 `LowcodeSchemaPrecheck.java` 是同一套规则的两份实现，靠对账测试与"逐字同步"注释维持。任何一侧先改，另一侧靠人肉记得。
- 风险：漂移时表现是"编辑器能存、发布被拒"或反之，最难排查。建议中期收敛为"Java 侧只做尺寸/白名单红线，结构校验以 TS 生成的 JSON Schema 为准"。

**P1-8 业务组件内部文案写死，运营改不了**
- 组件内 `t('mini.…')` 统计：RiderOnboarding 23 处、SettingsAccount 21、SettingsAppearance 20、SettingsNotification 15、SecondhandOrder 12、InviteTier 12…
- 这些是**按钮与标题文案**，只能改四语言词典（需改代码）。运营想把这页的"立即接单"改成"去抢单"，做不到。
- 与"每个按钮都能自定义"直接冲突。

**P1-9 治理：一个权限同时管编辑与发布，无审批/灰度/环境**
- `AdminPermissionCatalog.java:125` 注释明确：`miniapp.pages` 只读，发布需 `miniapp.editor`——**编辑与发布同一枚权限**。
- 发布即 100% 线上（`PagePublisher.publish`）：发布接口直接落 PUBLISHED，未见审批前置（审批域目前服务于交易/二手仲裁）；无灰度比例、无定时发布、无 dev/staging 环境分层（只有一个 runtime 端点）。
- 双人同时编辑：无锁、无合并，后保存者 409 后只能"重读丢弃本地"，等于强制线性化。
- 好的一面：每次发布/回滚/下线都落 `operation_audit`，可追责。

### P2 — 体验与工程卫生

| 编号 | 发现 | 证据 | 影响 |
| --- | --- | --- | --- |
| P2-1 | 编辑器只能 H5 预览 | `index.vue:370-390,426`（同源 iframe，刻意不加 sandbox 的取舍已写在注释）；设备预设只改宽度（:1735-1740） | 导航栏、安全区、tabBar、小程序字体渲染差异看不到，"所见即所得"打折 |
| P2-2 | 模板全量静态打包进编辑器 | `import { LOWCODE_TEMPLATES }`（`index.vue` imports） | 170 KB 源码进 chunk，只为选择器展示标题/节点数 |
| P2-3 | 42 个模板是代码常量 | `templates.ts` | 运营不能沉淀团队模板；"另存为模板"只落本机 localStorage（`user-templates.ts`） |
| P2-4 | 无断点/响应式 | 一套 style，无 media/breakpoint 概念 | 桌面/平板预览只是"拉宽"，布局不会自适应 |
| P2-5 | 无页面级分析 | `track-event` 只 `Taro.reportEvent`（`transports.ts:109-129`），admin 无低代码看板 | 改了页面不知道转化变化，运营只能凭感觉 |
| P2-6 | 无障碍只有语义，没有约束 | `aria-role` 有；但字号可设到 12rpx、颜色任意、无对比度校验 | 老人/弱视用户可读性无保障 |
| P2-7 | 两个巨石文件 | `index.vue` 4448 行 / `LowcodeNode.vue` 1479 行手工透传 | 新增组件或样式键要改多处，回归面大；新人上手成本高 |
| P2-8 | 同源 iframe 的残留风险已被承认 | `index.vue:372-387` 注释：sandbox 在此拓扑下不可用 | 管理端被 XSS 时可读父窗口存储；建议独立预览域 + CORS 白名单 |
| P2-9 | 已有草稿仍可改 pageKey，但服务端必然拒绝 | `index.vue` `onPageKeyChange()`；`V2AdminOperationController:355-356` 用 `headDraft(...).template().pageKey()` 强校验 | 数据没风险（服务端拦住了），但运营会看到一次莫名的保存失败；下拉在已有草稿时应当只读，或改为"另存为新方案" |

---

## 4. PM 审查（从"能不能交给运营用"看）

### 4.1 能力地图（运营视角）

| 运营诉求 | 现在能做到吗 | 缺口 |
| --- | --- | --- |
| 改首页/论坛/活动页的版式和文案 | 能（整页低代码 30 个 key，其中部分为平行页） | 只能改"展示层"，列表行样式固定；tab 三入口的"我的"改不到（P0-4） |
| 改某个原生页的页头/页脚 | 能（13 个 shell） | 只能换条带，业务芯不能动 |
| 新建一个活动落地页 | 能（42 模板之一 + 页面级设置） | **不能空白起页**；模板是开发资产 |
| 做"报名/购买"闭环 | 半能（`signup-entry`/`product-purchase-entry` + 原生动作） | 表单提交后无后续编排；写操作仅 1 个 |
| 按用户分层展示不同内容 | 弱（单条件 4 算子） | 无 AND/OR、无角色/人群条件、无 A/B |
| 改按钮文案/颜色/尺寸 | 部分（`button` 文案可以，背景/边框假能力；业务组件内文案不能） | 见 P0-1、P1-8 |
| 改完先灰度再全量 | **不能** | 无灰度、无审批、无定时 |
| 出问题一键回滚 | **能**（修订 + ROLLBACK + 审计） | 这是本平台最强的一环 |
| 看改版效果 | **不能** | 无曝光/点击/转化看板 |

### 4.2 角色与流程

- 现在只有两种角色事实：**能进编辑器（=能编辑+能发布）** 和 不能进。
- 缺"设计/审核/发布"三段式；缺页面级负责人（谁能改 home、谁能改 wallet 无区分）。
- 缺"草稿预览链接"给非管理员看（预览需 admin 登录态，同源 iframe + 草稿接口）。
- 缺"变更说明"强制填写（发布 `reason` 可选）。

### 4.3 运营体验判断

编辑器本身的"手感"是合格的（多选、对齐、快捷键、历史、diff、收藏），但**认知负担集中在两处**：
1. 面板对每个组件都展示 41 项样式，而组件实际只吃一部分 → 运营反复试错，最后得出"这个编辑器不管用"的结论（P0-1 就是最典型的一例）。
2. 组件命名与职责重叠（`button` vs `form-button`、`data-list` vs `data-card` vs `post-card`），没有"什么时候用哪个"的引导。

这两点比"少 10 个组件"更伤 adoption。

---

## 5. 对标一线低代码平台

对标对象分三类，因为它们的"一线"标准不同：
- 通用企业低代码：Retool、Appsmith
- 国内表单/流程低代码：阿里宜搭、腾讯微搭
- 小程序页面装修：有赞微页面、微盟

| 能力 | 本平台 | Retool/Appsmith | 宜搭/微搭 | 有赞/微盟 | 判断 |
| --- | --- | --- | --- | --- | --- |
| 组件模型 | 59 个固定组件，强类型 props | 组件 + 自定义 React 组件 | 组件 + 自定义 | 装修组件库（更偏营销） | 数量不输，**扩展性输**（无自定义组件） |
| 数据绑定 | 31 个 GET 数据源，字段白名单 | 任意 SQL/REST/GraphQL，可写 | 数据模型 + 连接器 | 商品/订单/会员域数据 | **最弱一环**：只读、白名单、无自定义 API |
| 表达式/公式 | 无 | `{{ }}` 全量 JS | 公式字段 | 动态字段/条件 | **结构性缺失** |
| 条件逻辑 | 单条 4 算子 | 任意 JS | 规则引擎 | 条件展示 | 落后 |
| 动作编排 | 11 类单步动作 | 事件 → 多步查询/脚本 | 流程/审批 | 营销动作 | 落后（无链、无分支） |
| 列表/表格 | 固定四槽 + 字段猜测 | 表格/列表列自定义 | 明细表自定义 | 商品卡自定义 | **差距最大**（无 Repeater） |
| 写回/流程 | 1 个写操作 | 全量 | 表单 + 审批流 | 交易闭环 | 落后 |
| 页面覆盖 | 30 整页 + 13 壳 / 68 key | 全应用 | 全应用 | 店铺页全量 | 半覆盖 |
| 版本/回滚 | **修订 + checksum + CAS + 回滚 + 审计** | 环境/版本 | 版本 | 版本 | **本平台达到一线** |
| 环境/审批/灰度 | 无 | 有（dev/prod、权限） | 有（发布审批） | 有（灰度/AB） | 落后 |
| 协同编辑 | 无（409 手工重读） | 多人 | 多人 | 多人 | 落后 |
| 性能（读路径） | 无缓存、3 查/次 | 查询缓存/物化 | 缓存 | CDN + 缓存 | 落后 |
| 多端预览 | 仅 H5 | Web | Web/移动 | 小程序真机预览 | 落后 |
| 安全/合规 | **白名单 + 无 eval + 租户隔离 + 审计** | 中 | 中 | 中 | **本平台更强**（受控是它的设计哲学） |

**结论**：在一线平台的评分表上，这套系统是"**治理与安全 A 级、表达力 C 级**"。它用"白名单 + 注册表 + 多层校验"换来了运营不可越界的安全，也为此付出了表达力。这不是失败，而是定位选择——但如果目标是"让运营自己搭页面"，现在的表达力撑不住。

对标一句话：
> 它像"有赞微页面"的骨架 + "Retool"的发布严谨度，但缺"Retool 的数据/表达式"和"有赞的组件深度"。

---

## 6. 性能专项

### 6.1 三个面分别看

| 面 | 现状 | 实测/推算 | 结论 |
| --- | --- | --- | --- |
| 编辑器交互 | 每次 commit 2 次全量 stringify + 1 次全量校验 + 1 次 byteSize；变更 1s 后 deep watch 写 localStorage | 126 KB/300 节点：stringify 0.77 ms、深扫 0.27 ms、COW 0.016 ms；叠加代理/渲染粗估 2~4 ms/次 | 300 节点内**可用**；1000 节点会掉帧；需增量化 |
| 编辑器首屏 | 全量注册表 96 KB + 42 模板 170 KB 静态入包；画布是 iframe 另起 H5 | 未实测构建产物体积（未验证） | 中等偏重，模板应懒加载 |
| 运行时读路径 | 每次 didShow 全量拉取 + 全量校验；服务端 3 次 DB 查询、无缓存、无 ETag | 单页展示 ≈ 1 次 HTTP + 3 次 DB + 端侧一次全量校验 | **主要瓶颈**，且是最容易修的 |

### 6.2 建议的预算（可直接写进验收）

- 编辑器：单次编辑主线程 ≤ 8 ms（300 节点）；首屏可交互 ≤ 2 s；编辑器 chunk（gzip）≤ 250 KB。
- 运行时：页面 schema 拉取 P95 ≤ 150 ms；缓存命中率 ≥ 95%；单页展示额外请求 ≤ 1（不含业务数据源）。
- 数据源：单页并发数据源 ≤ 4，单源 P95 ≤ 300 ms；失败必须落 degrade，不阻塞首屏。

### 6.3 三个高性价比动作

1. **runtime 加 ETag + Redis 缓存（按 tenant+pageKey+releaseId）**：3 查变 0 查，预计读路径 DB 负载降 95%+，改动 1~2 天。
2. **端侧 releaseId 短路**：`releaseId` 未变则复用已校验页面，跳过二次校验（`runtime-page-store.ts:99-104`），改动 0.5 天。
3. **落盘最近一次有效 schema**：冷启动/弱网直接 stale 渲染，而不是 fallback 空页；改 1 天（注意按租户+pageKey 隔离与版本失效）。

---

## 7. "每个按钮都能自定义、多样化" 专项结论

分四层看，结论逐层收紧：

| 层 | 能否自定义 | 证据 |
| --- | --- | --- |
| 独立 `button` 文案/尺寸/语义色/字号/字重/文字色/对齐/圆角 | 能 | `button` props + `LowcodeButton` |
| 独立 `button` 背景色/边框/宽高（内距落到包裹） | **不能（落到包裹层）** | P0-1 |
| `form-button`（提交类）全套视觉 | 能 | `LowcodeFormButton.vue:21-49` |
| `page-footer` 的按钮组 / 快捷入口 / 运营位 | 能（数组结构化编辑） | `panel.ts` itemProperties |
| 业务组件内部按钮（帖子点赞/评论、订单操作、接单、邀请档位…）文案与视觉 | **不能**（写死词典 + 组件内固定样式） | P1-8 统计 |
| 按钮的显示条件 | 单条 4 算子 | P1-2 |
| 按钮点击后的行为链 | 单步（+登录续跳） | P1-2 |
| 分享按钮 | 只弹提示 | P0-2 |

所以准确表述是：
> **"通用按钮能做到 7 成自定义，业务按钮基本不能；行为编排只有 1 步。"** "每个按钮都多样化"目前不成立。

---

## 8. 修复路线（按 ROI）

### 第一阶段：先止血（1 周内，约 5 人日）
1. P2-9 已有草稿的 pageKey 下拉改为只读并给可读提示（服务端校验已到位，0.5 d）
2. P0-1 按钮样式透传或白名单收窄 + 两个按钮组件能力对齐（1 d）
3. P0-2 分享动作改为真 `open-type=share` 按钮，或明确改名"提示分享"（1 d）
4. P1-4 第 2 条：端侧 releaseId 短路（0.5 d）
5. P0-4 页面选择器标注"线上渲染者/是否可达"，不可编排的 key 禁用（1 d）
6. 文档/面板标注：哪些样式项对哪些组件生效（0.5 d，避免运营继续踩坑）

### 第二阶段：性能与稳定（2~3 周）
7. runtime ETag + Redis 缓存 + 落盘 stale（3 d）
8. 编辑器增量校验/结构化 diff（3 d）
9. 模板懒加载 + 编辑器 chunk 拆分（1 d）
10. 双校验器收敛方案（先加"同源对账用例生成"，2 d）

### 第三阶段：表达力（1~2 个月，决定平台上限）
11. **Repeater / 子模板**：列表行可放任意组件（这是最重要的一步，约 2 周）
12. 表达式与插值（文本/金额/日期）+ 条件组（AND/OR）（2 周）
13. 动作链（多步、成功/失败分支）（1~2 周）
14. 写操作注册表扩展（表单提交类 3~5 个：反馈、报名、评价、地址）（2 周）

### 第四阶段：治理与产品化
15. 权限三分（编辑/审核/发布）+ 页面级负责人（1 周）
16. 灰度发布（比例/白名单）+ 定时发布（1~2 周）
17. 页面分析看板（曝光/点击/转化）（1 周）
18. 小程序真机预览通道（体验版二维码/开发者工具）（1 周）
19. 团队模板库（服务端存储 + 版本）（1 周）

---

## 9. 验收清单（改完怎么算好）

- [ ] 任意组件在面板里出现的样式项，端上 100% 生效（用一张"样式项 × 组件"矩阵自动测）
- [ ] 编辑器侧禁止已有草稿改 pageKey（服务端 `requireV3Safe(schema, template.pageKey)` 已有，补前端约束与回归用例）
- [ ] 列表可放置自定义行内组件（Repeater 用例：图文 + 两个按钮）
- [ ] 文本支持 `{{ }}` 三种数据形态（字符串/数字金额/日期）
- [ ] 条件支持 AND/OR 与"已登录/角色"系统条件
- [ ] 动作支持至少"关闭弹窗→刷新→跳转"三步链
- [ ] runtime P95 ≤ 150 ms，缓存命中 ≥ 95%
- [ ] 1000 节点页面编辑器单次编辑 ≤ 10 ms
- [ ] 编辑/审核/发布三权限可分离，发布可灰度
- [ ] 页面级曝光/点击看板可用

---

## 附录：本次实际执行的验证

```
packages/api-contract: npx vitest run        → 19 files / 245 tests passed (3.8s)
apps/admin: npx vitest run src/v2/views/page-editor-v3 → 43 files / 274 tests passed
apps/mini-program: npx vitest run src/v2/lowcode       → 46 files / 454 tests passed
apps/admin: npx vue-tsc --noEmit             → exit 0（无错误输出）
node scripts/v2/check-contract-sync.mjs       → 通过
微基准（126 KB / 300 节点）：2×JSON.stringify 0.77 ms；全文档深扫 0.27 ms；COW 克隆 0.016 ms
```

未验证项（按仓库证据政策单列）：
- 微信真机上的渲染与性能
- staging 环境的 runtime 读路径实测与缓存收益
- `button` 包裹层样式错位的真机视觉确认（结论来自样式落点推导，未在设备上截图比对）







# 页面装修编辑器（page-builder）世界一流水平差距审查

> 审查人视角：低代码/页面搭建平台架构师（对标 Notion 块编辑、微搭/宜搭/易维斯搭建器、Figma 交互细节）
> 审查日期：2026-09-09
> 性质：只读审查，本文档为唯一产出

---

## 0. 审查范围

| 端 | 路径 | 说明 |
|---|---|---|
| Admin 编辑器 | `apps/admin/src/views/page-builder/editor.vue`（主界面，路由 `/page-builder/editor/:id` 与 `/page-builder/create`，`router/index.ts:271,277`） | 编辑器本体 |
| Admin 入口列表 | `apps/admin/src/views/mini-program/decoration.vue`（"前端装修"）+ `apps/admin/src/views/page-builder/list.vue`（标题误写为"PC端装修"） | 两个职能重叠的列表页 |
| 编辑器核心 | `composables/usePageEditor.ts`（533 行）、`composables/useEditorHistory.ts` | 状态/持久化/历史 |
| 组件注册表 | `registry/`（index/basic/media/layout/business/advanced/utility/common-props/types） | 57 种块 |
| 画布渲染器 | `block-renderers.vue`（1551 行巨型单文件）；`renderers/*.vue` 分文件版**未被任何非测试代码引用（死代码）** | 所见即所得 |
| 属性面板 | `components/PropsPanel.vue`、`list-editor.vue`、`icon-picker.vue`、`link-picker.vue`、`rich-text-editor.vue` | |
| Schema 包 | `packages/page-renderer-schema/src/{types,styles,units,defaults,validation}.ts` | 双端 SSOT |
| 小程序渲染端 | `apps/mini-program/src/pages/dynamic/index.vue` + `renderers/`（56 个渲染器 + rendererMap + composables） | 消费端 |
| 共享 UI | `packages/ui/src`（Skeleton/LoadingButton/EmptyState/ErrorBoundary/LanguageSwitcher） | |

说明：任务书中的 `decoration.vue` 实际是"前端装修"列表页（`views/mini-program/decoration.vue`），编辑器主界面为 `views/page-builder/editor.vue`，两者通过路由跳转衔接。

---

## 1. 现状地图与评级

**综合评分：2.8 / 5**（七维均分）。定位：功能覆盖面广、健壮性意识强的"型麦平台早期形态"——块数量已达一线水准，但画布交互、属性面板深度、模板资产体系、渲染一致性距离微搭/宜搭有明显代差。

| # | 维度 | 评分 | 一句话结论 |
|---|------|------|-----------|
| 1 | 块能力 | 3.0 | 57 种块广度达标，但"嵌套"是假的、数据绑定是手填 ID |
| 2 | 画布交互 | 2.5 | 有 hover/选中/拖拽基本盘；缩放存在双重缩放 bug，快捷键仅 3 个 |
| 3 | 属性面板 | 2.5 | 分组折叠+滑杆/色板齐全；无搜索、无批量、advanced 字段是死配置 |
| 4 | 历史与协同 | 3.0 | 快照栈+乐观锁+自动保存扎实；无历史面板、无冲突解决 UI |
| 5 | 模板与效率 | 2.0 | 仅 6 个代码内置模板；无自定义模板库/收藏/复制/导入导出 |
| 6 | 预览与发布 | 3.0 | 版本+回滚完整；无真机预览、无 diff、无预览环境 |
| 7 | 健壮性 | 3.5 | parsePageSchema 双端校验优秀；但**编辑器保存前不校验**是链路漏洞 |

### 1.1 块能力 — 3.0/5

依据：
- 广度：`registry/index.ts:12-19` 合并 6 类共 **57 种块**（basic 4 / media 4 / layout 6 / business 29 / advanced 5 / utility 9），标题/图片/商品/帖子列表/搜索栏/轮播/公告/活动/打卡日历/课表/抽奖等业务块全部在列；小程序端 `renderers/rendererMap.ts:13-71` 一一对应注册，`validation.ts:35-92` 的 BLOCK_TYPES 全量登记——**两端类型对齐做得好**。
- 属性完整度：`registry/types.ts:18-43` 配置驱动（group/advanced/itemFields），每块普遍有 内容/样式/交互/数据 分组（如 `business-components.ts:8-14,32-40`）。
- **数据绑定薄弱**：`post-list` 的 plateId 是手填文本框（`business-components.ts:33`），无板块选择器；20 个动态业务块在画布中只渲染硬编码假数据 + "示例数据"徽标（`block-renderers.vue:1246-1252`，诚实但无法预判真实效果）。
- **嵌套是假的**：`flex` 的 children 是 `{text,bgColor,flex}` 素项列表而非 BlockData（`registry/layout-components.ts:85-92`、schema `types.ts:229-235`）；`card` 的 content 是纯字符串（`types.ts:219-226`）。没有"子块是真 Block、可在容器内拖拽增删"的栅格/自由布局容器。`validation.ts:6` 的 `MAX_NESTING_DEPTH=8` 已为真嵌套预留但从未被用到。

### 1.2 画布交互 — 2.5/5

依据：
- 已有：hover 态 `editor.vue:303`、选中态+浮动工具栏+类型徽标 `editor.vue:77-143,302-348`、vuedraggable handle 拖拽 `editor.vue:63-74`、隐藏块置灰 `editor.vue:305`、空态引导 `editor.vue:155-173`。
- **BUG｜缩放双重缩放**：`editor.vue:44-48` 同时施加 `width: 375*zoom px` **和** `transform: scale(zoom)`，120% 时视觉宽度 = 375×1.2×1.2 = 540px，且 scale 不改变布局占位导致滚动区计算错误。
- **快捷键只有 3 个**：`usePageEditor.ts:158-164` 仅 Ctrl+Z / Ctrl+Y(Shift+Z) / Ctrl+S。无 Delete 删除、无 Esc 取消选中、无 Ctrl+D 复制、无方向键移序、无 Ctrl+C/V。
- 无多选（shift/框选）、无对齐辅助线/吸附、无标尺；拖入新块永远 append 到末尾（`usePageEditor.ts:186-199`，drop 无法按落点插入）。
- 设备切换只换宽度 375/768（`editor.vue:45`），无机型边框/状态栏差异、无平板密度适配；无桌面端预览。
- 选中块工具栏 `top:-28px`（`editor.vue:311-317`）未做首块边缘 clamp，第一个块的浮动条会被画布顶部裁切。
- 复制粘贴：仅工具栏"复制"按钮（`usePageEditor.ts:223-231`），无系统剪贴板/跨页粘贴。

### 1.3 属性面板 — 2.5/5

依据：
- 已有：按 group 分组折叠（`PropsPanel.vue:279-292`）、滑杆带输入框（:81-91）、颜色选择器+HEX 输入（:92-108）、图片上传直传 OSS（:139-155）、list/icon/link/rich-text/datetime 七种复合编辑器（:156-193）、组件可见性开关（:33-41）。
- **`advanced` 字段是死配置**：`registry/types.ts:32` 定义了 `advanced?: boolean`（"是否高级设置（默认折叠）"），但 `PropsPanel.vue` 的 groupedProps 从未消费它——所有 advanced 项与普通项混排。
- 无属性搜索；无数值单位展示；四边距是四个独立滑杆，无联动锁；无"存为默认样式"、无跨块批量应用。
- `updateProp` 直接 mutate `props.selectedBlock.props` 且文件头 `eslint-disable vue/no-mutating-props`（`PropsPanel.vue:243,294-298`）——依赖父级 deep watcher 兜底，能跑但脆弱。
- **页面设置不落库**：页面背景色只是编辑器内存态 `pageBgColor`（`usePageEditor.ts:57`），保存 payload 只含 `id/pageName/pageKey/pageType/schema`（`usePageEditor.ts:123-129,300-307`）→ 运营在编辑器里设置的背景色**发布后完全不生效**（小程序端固定 `#f5f5f5`，`dynamic/index.vue:184`）。

### 1.4 历史与协同 — 3.0/5

依据：
- 已有：50 步快照栈 + 栈顶去重（`useEditorHistory.ts:15,48-62`）、sessionStorage 按 pageId 持久化（:29-46）、属性连续输入 500ms 防抖入栈（:96-101）、加载以服务端为准初始化（:87-93）。
- 乐观锁完整：saveDraft/publishVersion/rollback 均带 expectedVersion（`api/modules.ts:485-508`），409 识别（`usePageEditor.ts:504-507`），手动/自动保存串行化 + 20s 有界等待（`usePageEditor.ts:99-114`），发布后清历史（:407）。
- 自动保存：变更后 3s 触发，在途顺延（`usePageEditor.ts:117-145`）。
- 缺口：无历史面板（无法看到/跳转任意快照，只有撤销重做按钮 `EditorToolbar.vue:55-70`）；`pageName/pageKey` 修改不入历史（仅 blocks 入栈，`usePageEditor.ts:138-145` vs :147-155）；**冲突后没有解决 UI**——自动保存冲突静默失败（`handleSaveError(e, true)` 不提示，:497-502），用户继续编辑会在旧版本上叠加；无 beforeunload / 路由离开守卫，3s 自动保存窗口内的改动关页即丢。

### 1.5 模板与效率 — 2.0/5

依据：
- 仅 6 个**代码内置**页面模板，无缩略图（图标代替）、应用即整页清空（`registry/index.ts:40-62`、`usePageEditor.ts:238-255`、`editor.vue:211-229`）。
- 无：保存当前页为模板、用户模板库、块收藏、页面复制（两个列表页都没有）、JSON 导入/导出、AI 生成。
- 入口混乱：`decoration.vue`（前端装修）与 `page-builder/list.vue` 职能重叠，后者标题写死"PC端装修"（`list.vue:3`）但发布对象是小程序——命名误导运营。

### 1.6 预览与发布 — 3.0/5

依据：
- 已有：编辑器内弹窗预览（`editor.vue:189-208`，preview=false 时轮播/标签页可交互，`block-renderers.vue:1241-1242`）；版本列表（草稿/已发布双徽标）+ 一键回滚为草稿（`VersionHistoryDialog.vue:8-33`、`usePageEditor.ts:417-453`）；发布走 publishVersion+乐观锁+revisionId（`modules.ts:496-501`）；列表页有草稿/已发布状态标签（`list.vue:30-37`）。
- 缺口：无真机预览（无二维码、无"预览版"下发通道）；版本详情 API 已存在但未使用（`modules.ts:506` pageBuilderApi.version）→ 无版本内容查看、无版本间 diff；无定时发布/灰度；发布确认文案写"小程序将立即生效"但没有真机验证环节。

### 1.7 健壮性 — 3.5/5

依据：
- 强项：`validation.ts` 是亮点——500KB 上限、100 块上限、8 层深度、未知类型、循环引用、URL 安全（javascript:/data:/协议相对路径全拦，:94-109,225-256）、legacy 数组 schema 一次性归一（:112-136）；双端加载均走 parsePageSchema（`usePageEditor.ts:273`、`dynamic/index.vue:96`）；小程序端 toNumber/parseJson 全兜底 + LRU 缓存（`composables.ts:11-51`）；UnknownBlock 兜底渲染（`rendererMap.ts:74-81`）；示例数据徽标防运营误判（`block-renderers.vue:1246-1252`）。
- **漏洞｜保存前零校验**：编辑器保存/发布直接 `JSON.stringify(blocks.value)`（`usePageEditor.ts:128,305`）——不写 schemaVersion、不跑 parsePageSchema。运营可存入 >100 块或 >500KB 的 schema，小程序端 parse 失败后**整页报错不可用**（`dynamic/index.vue:97-100`），且已发布版本无法自愈。这是发布链路上唯一能造成线上事故的缺口。
- 渲染树三头分叉：admin 巨型 `block-renderers.vue:1469-1510` 手写 wrapperStyle/textStyle、`schema/styles.ts:19-116` computeWrapperStyle（本该是 SSOT）、小程序 `composables.ts:147-176` 再手写一份 *2rpx——已经出现漂移（如 mini `getTextStyle:141` 给文本硬编码 `padding: 8*2rpx + 24rpx` 横向 24rpx，admin `textStyle:1482-1490` 无此 padding，两端同 schema 渲染不同）。
- `renderers/` 下 5 个分文件渲染器 + 7 个 spec 只被测试引用，生产走巨型单文件——死代码掩盖真实链路。
- 画布无 ErrorBoundary（`packages/ui` 已有现成 ErrorBoundary 未接入），单个渲染器抛错会白屏整个画布。

---

## 2. 差距清单（P0 = 一线基本盘 / P1 = 一流 / P2 = 锦上添花）

工作量：S ≤ 2 天，M ≈ 3-5 天，L ≥ 1-2 周（含测试）。

### P0 — 达到一线平台的基本盘（8 项）

**P0-1 修复画布缩放双重缩放 bug** 【S】
- 现状：`editor.vue:44-48` width 与 transform 同时乘 zoom。
- 方案：外层 wrapper div 承担布局尺寸（width = 375×zoom），内层 frame 固定 375px 只做 `transform: scale(zoom)`；缩放范围扩至 0.5–2.0 并支持 Ctrl+滚轮缩放画布（以光标为中心）。补一条 spec 断言 computed width。

**P0-2 保存/发布链路 schema 校验闭环** 【M】
- 现状：见 §1.7 漏洞。这是全部清单中唯一可能造成"已发布页面打不开"的问题。
- 方案：
  1. `saveDraftRequest`/`publishRequest` 前统一调 `parsePageSchema(JSON.stringify(blocks))`；`ok=false` 时阻断保存，把 `issues` 按路径映射为"第 N 个块：原因"的 ElMessage 列表 + 画布内对应块高亮红框（复用 canvas-block--active 样式）。
  2. 保存 payload 写为 `{ schemaVersion: CURRENT_SCHEMA_VERSION, blocks }`（读取端 `normalizeLegacySchema` 已兼容两种形态，向后兼容无需迁移）。
  3. 超限（100 块/500KB）在 UI 提前预警（block-count 已在工具栏显示，加阈值变色）。

**P0-3 核心快捷键补全** 【S~M】
- 现状：`usePageEditor.ts:158-164` 仅 3 个组合键，且 window 级监听在输入框聚焦时也会拦截（需判断 event.target 是否 input/textarea/contenteditable）。
- 快捷键表（写入编辑器"?"帮助浮层）：

| 按键 | 行为 | 备注 |
|---|---|---|
| Delete / Backspace | 删除选中块 | 输入框聚焦时跳过 |
| Esc | 取消选中 / 关闭浮层 | |
| Ctrl/Cmd + D | 复制选中块（等效 duplicateBlock） | preventDefault |
| Ctrl/Cmd + C / V | 内部剪贴板复制/粘贴块（含样式） | 存 pinia内存 + sessionStorage |
| Ctrl/Cmd + Z / Shift+Z / Y | 撤销 / 重做 | 已有，补 target 守卫 |
| Ctrl/Cmd + S | 保存 | 已有，补守卫 |
| ↑ / ↓（选中块时） | 上移 / 下移一位 | Alt+↑↓ 移到顶/底 |
| +/- | 画布缩放；Ctrl+0 重置 | |
| ? | 快捷键帮助浮层 | |

**P0-4 页面级设置落库（背景色/导航标题）** 【M，含 schema 扩展】
- 现状：`pageBgColor` 纯内存态，见 §1.3。
- 方案：PageSchema 增加可选 `settings` 节（见 §3-E1），PropsPanel"页面设置"分组绑定它；保存时随 schema 持久化；小程序 `dynamic/index.vue:184` 的 `.dynamic-page` 背景改为 `settings.bgColor ?? '#f5f5f5'`。旧数据无 settings 字段 → 行为不变，天然向后兼容。

**P0-5 拖拽落点插入 + 点击组件插入位置策略** 【M】
- 现状：drop 与侧栏点击均 append（`usePageEditor.ts:186-199`）。
- 方案：给 draggable 增加落点指示线（vuedraggable 的 `@change` 已提供 newIndex；侧栏拖入时在 dragover 记录插入 index，`onDrop` 改为 `splice(index, 0, block)`）；CSS 画 `.drop-indicator`（2px 主色线 + 小圆点，对齐微搭）。

**P0-6 脏数据离开守卫** 【S】
- 方案：`hasUnsavedChanges` 为真时：window `beforeunload` 阻断提示（`usePageEditor` onMounted 注册/onUnmounted 注销）；`onBeforeRouteLeave` 弹"未保存更改：保存并离开 / 直接离开 / 取消"。自动保存成功即清除标志（已有）。

**P0-7 冲突解决 UI** 【M】
- 现状：冲突只显示一个 tag（`EditorToolbar.vue:114-116`），自动保存静默失败。
- 方案：`editorState === 'conflict'` 时弹非模态告警条 + 对话框三选一：「加载服务端最新（丢弃本地）」→ `detail()` 重载并 initHistory；「以我的版本覆盖」→ 带 version+1 重试一次（或提示刷新后重试，遵守服务端语义）；「继续编辑（离线模式）」→ 暂停自动保存直到用户选择。自动保存遇 409 退避至 30s 并置 conflict 态，不再无限 3s 重试打服务端。

**P0-8 渲染树收敛 + 死代码清理** 【M】
- 现状：admin 巨型 block-renderers.vue、renderers/*.vue 死代码、mini composables.ts 三处各写一份样式（§1.7），已发生实际漂移。
- 方案（保真度根因工程）：
  1. 删除 `renderers/*.vue` 死代码及其 spec（或反向接线后删除巨型文件，二选一，推荐前者省工时）。
  2. wrapper/文本/按钮/图片等**通用样式**全部改调 `schema/styles.ts` 的 compute*Style('admin')，admin 端禁止再手写 px 字面量；mini 端分批把 composables 的 getXxxStyle 换成 compute*Style('mini')（styles.ts 已按 platform 输出 px/rpx，功能等价）。
  3. 建立"漂移哨兵"测试：同一组 props 断言 admin/mini 两侧关键样式输出一致（units.ts 的 verifyConsistency 思路扩展到样式层）。
  4. 画布外层包 `@feige/ui` 的 ErrorBoundary（现成组件，`packages/ui/src/index.ts`）。

### P1 — 一流平台体验（10 项）

**P1-1 真容器块：children 嵌套体系** 【L，含 schema 扩展，最高价值】
- schema：`BlockData` 增加可选 `children?: BlockData[]`（见 §3-E2）。
- 编辑器：新增「容器」块类（栅格容器 row/col、自由容器先不做）；画布递归渲染 + 嵌套选中（点击冒泡选最内层，再点选父层，面包屑显示层级）；容器内拖拽用嵌套 draggable（group 同名互拖）；属性面板顶部面包屑（容器 > 子块）。
- 复制/历史天然支持（深拷贝需递归重生成子块 id，改 `registry/index.ts:29-37` createDefaultBlock 与 duplicateBlock）。
- 小程序：`LayoutRenderer.vue` 递归自渲染；`FlexBlock.vue`/`CardBlock.vue` 接收 children 走 LayoutRenderer；index.vue 外层循环不变。
- 迁移：旧 flex 的 children 素项列表**保持原样不迁移**（字段名区分：flex 继续用 props.children 素项？——为避免冲突，新容器块 children 放 BlockData 顶层 `block.children`，flex 素项仍在 `props.children`，两字段不冲突，旧数据零迁移）。

**P1-2 图层面板（大纲树）** 【M】
- 右侧或左侧第三个 tab：按 blocks 顺序渲染树（P1-1 后支持层级），支持：点击选中、拖拽排序（同 draggable）、显隐/锁定（`_locked`，见 §3-E4）、重命名（`_name`）。选中态与画布双向同步（selectedBlockId 已是单一来源，`usePageEditor.ts:95`）。

**P1-3 多选与批量操作** 【M】
- Shift+点击追加选中、画布空白处框选（mousedown 判断 target）；批量：对齐分布（P1-1 容器内）、批量删除/隐藏、批量改边距/背景色（属性面板选中多块时仅显示共有 key 的交集编辑器，改动广播到各块并 push 一次历史）。数据结构：`selectedBlockId: string|null` → `selectedIds: Set<string>`，selectedBlock 变 selectedBlocks，属性面板写值时遍历（`usePageEditor.ts:95-96`、`PropsPanel.vue:294-298` 为主要改动点）。

**P1-4 历史面板可视化 + 状态标注** 【M】
- useEditorHistory 已存全量快照栈（`useEditorHistory.ts:18`），只需 UI：工具栏历史图标 → 抽屉列出每步「序号 + 操作摘要 + 时间」；点击跳转任意快照（复用 undo/redo 的恢复逻辑抽成 `restoreTo(index)`）；操作摘要由各 mutation 传入（addBlock 传"添加 文本"等，pushHistory 加可选 label 参数）。注意跳转后截断 redo 分支需二次确认（当前 slice 截断行为 `useEditorHistory.ts:54`）。

**P1-5 属性面板专业化** 【M】
- 顶部属性搜索框（过滤 propsConfig key+label）；`advanced: true` 的项归入"高级设置"折叠组默认收起（消费现有死字段）；四边距/圆角增加「联动锁」图标（锁上时改一个四边同步）；每组右上角「存为我的默认」（localStorage per type，createDefaultBlock 时 merge）；「应用到所有同类块」按钮（遍历 blocks 同 type 浅 merge 样式 key，push 一次历史）。数值输入统一带单位后缀（px）。

**P1-6 用户模板库 + 页面复制 + JSON 导入导出** 【M~L，需少量后端】
- 模板库：新增 `page_template` 表（id/name/thumbnail/schema/createdAt/creator，schema 复用现有 PageSchema 校验）；编辑器「保存为模板」= 缩略图（html2canvas 截画布 frame）+ schema 入库；「从模板创建」弹模板库（缩略图网格 + 搜索 + 系统模板/我的模板两个 tab）；应用模板从"整页清空"升级为「替换 / 追加到末尾」二选一。页面复制：list.vue/decoration.vue 操作列加「复制」（读 detail schema → saveDraft 新页，name 加"副本"）。JSON 导出 = 下载 `{schemaVersion, blocks}` 文件；导入 = 上传后走 parsePageSchema 校验再载入（与 P0-2 同一入口，天然安全）。

**P1-7 真机预览** 【M，需后端预览端点】
- 方案：后端新增 `GET /v1/page-builder/:id/preview-schema`（返回当前草稿，登录态校验）→ 编辑器「真机预览」按钮生成带 token 的临时二维码 → 微信开发者工具/真机打开 `pages/dynamic/index?key=<pageKey>&preview=1`，小程序端检测 preview 参数走 preview 端点（发布链路零改动）。兜底方案：无后端改造时，用「版本详情 API（modules.ts:506 已存在）+ 临时发布到隐藏 pageKey」。

**P1-8 数据绑定升级：资源选择器 + 真实数据预览** 【L】
- plateId/contentId 等手填 ID 全部换为「资源选择器」组件（远程搜索下拉：板块/商品/活动/抽奖，走现有业务 API，选中回填 id 并冗余 `_name` 便于图层面板显示）；画布加「示例数据 / 真实数据」切换开关——真实数据模式下 20 个动态块走只读接口拉前 3 条渲染（复用小程序 `dynamic/index.vue:104-131` 的请求编排逻辑，admin 端用同一 API）。SAMPLE_BUSINESS_TYPES 徽标在真实数据模式下隐藏。

**P1-9 版本 diff 与版本预览** 【M】
- 版本列表行加「查看」：弹窗用 version API 渲染该版本 schema 只读预览（复用预览弹窗）；「对比当前」：块级 diff（按 block.id 对齐，新增绿/删除红/props 变更黄列出 key 级差异），纯前端实现即可（revisions 已存全量 schema）。

**P1-10 列表页整合与信息架构** 【S】
- `page-builder/list.vue` 与 `mini-program/decoration.vue` 合并为一个「页面装修」入口：统一列表（缩略图列、pageKey、状态、更新人/时间、操作：编辑/复制/发布/版本/删除/导出），预设页面保留为顶部快捷卡；修正"PC端装修"文案（`list.vue:3`）。路由 `/page-builder/decoration` 与 `/page-builder/list` 二选一保留，另一个 301。

### P2 — 锦上添花（7 项）

**P2-1 自由布局块** 【L】绝对定位画布块（x/y/w/h 存 props），拖拽移动 + 8 向 resize 手柄 + 对齐辅助线（同级块边缘/中心线，阈值 4px 吸附）+ 等比缩放；schema 用 `children` + 每子块 `_layout: {x,y,w,h}`（§3-E2/E4 附带）；小程序端 style 绑定 left/top（rpx 换算走 units.ts），性能注意 smalltask 数据量。
**P2-2 AI 生成页面（加分项）** 【M】自然语言 → 块编排 JSON（复用现有 ai 领域后端），生成结果走 parsePageSchema 校验后以「追加到画布」呈现，每块可再编辑；prompt 内嵌 BLOCK_TYPES + propsConfig 摘要约束输出。
**P2-3 块级协同增强** 【M~L】先做轻量：块锁定（`_locked`，防误编辑）+ 编辑者头像占用标识（websocket 已有 RemindWebSocketHandler 基建可复用心跳广播）；CRDT 实时协同列为远期（当前乐观锁+版本已满足校园运营场景）。
**P2-4 入场动效属性** 【S~M】commonAdvancedProps 增加 `animation?: 'none'|'fade-in'|'slide-up'|...` + `animationDuration`；admin 画布 CSS animation 预览，mini 端进入视口（IntersectionObserver，Taro createIntersectionObserver）触发。
**P2-5 暗色模式适配属性** 【M】settings 增加 `darkBgColor` 等；小程序 `dynamic/index.vue:201` 已有 prefers-color-scheme 媒体查询基础。
**P2-6 撤销粒度优化** 【S】富文本/长文本编辑入栈改为 blur 时一次性 push（现 500ms 防抖已可用，blur-push 语义更符合直觉）；image 上传成功单独 push（现经 updateProp 走防抖）。
**P2-7 发布增强** 【M】定时发布（后端 job）、页面级 SEO/分享卡（settings 扩展 title/description/image，mini 端 onShareAppMessage 读取）。

---

## 3. page-renderer-schema 扩展清单（全部向后兼容）与小程序同步点

原则：**只增不改**——新增字段全部 optional；旧 schema（裸数组 / 无新字段对象）经 `normalizeLegacySchema`（validation.ts:112-136）与各端 optional 链保持原渲染；`schemaVersion` 保持 1（无破坏性变更则不 bump，bump 时 parsePageSchema 的 unsupported 分支需先加"宽容读取旧版本"逻辑再收紧）。

| # | 扩展 | 类型定义位置 | 支撑的差距项 | 小程序同步改造点 | 迁移说明 |
|---|------|------------|------------|----------------|---------|
| E1 | `PageSchema.settings?: { bgColor?: string; navTitle?: string; shareTitle?: string; shareImage?: string }` | `types.ts:699-705` | P0-4、P2-7 | `dynamic/index.vue` 背景色/navTitle(自定义导航)/分享配置读取，全部 `\|\|` 缺省回退现状 | 无需迁移，缺字段=现状 |
| E2 | `BlockData.children?: BlockData[]`（顶层字段，与 props.children 素项并存不冲突） | `types.ts:691-696` | P1-1、P2-1 | `LayoutRenderer.vue` 改递归（有 children 时渲染子 LayoutRenderer）；`FlexBlock/CardBlock` 及新容器块接入；`rendererMap.ts` 新增容器类型 | 无需迁移；validation 的 `inspectValue` 已递归、MAX_NESTING_DEPTH=8 直接生效 |
| E3 | 保存端写入 `schemaVersion: CURRENT_SCHEMA_VERSION` | 无类型改动（PageSchema 已有字段 `types.ts:701`） | P0-2 | 无（mini 已兼容两种形态） | 读取端 normalizeLegacySchema 已归一，零风险 |
| E4 | 块元数据：`_name?: string`（图层名/资源选择器冗余名）、`_locked?: boolean` | `types.ts:691-696` BlockData 增 optional 字段 | P1-2、P1-8、P2-3 | 渲染端忽略 `_` 前缀字段即可（`validation.ts:202` 已特判 `_hidden`，同模式把 `_locked` 加入白名单透传） | 无需迁移 |
| E5 | 动效：`WrapperProps.animation?: string; animationDuration?: number` | `types.ts:68-80` | P2-4 | 各渲染器外层 view class 绑定 + createIntersectionObserver 触发（集中在 LayoutRenderer 外层做一次，避免 56 个渲染器都改） | 缺省 none |
| E6 | 每新增业务 props（P1-8 资源选择器冗余字段等） | 对应 XxxBlockProps | P1-8 | `defaults.ts` BLOCK_DEFAULTS 同步默认值 + 对应 mini 渲染器消费 | 缺省回退 |

**样式 SSOT 收编（无 schema 改动，但属 schema 包改造）**：P0-8 要求 admin/mini 通用样式统一走 `styles.ts` compute*；需补齐 styles.ts 中缺失的 compute 函数（tabs/stat-card/tag 等目前只有 mini 手写版），并让 admin 端巨型渲染器与 mini composables 都只做"调 compute + 平台参数"。这是两端保真度一致性的长期机制。

**小程序端渲染器同步改造总账**：E1（index.vue 1 处）、E2（LayoutRenderer 递归 + 2~3 个容器渲染器）、E5（LayoutRenderer 外层 1 处）、E4/E6（validation 白名单 + defaults + 少量渲染器）。不扩展时小程序端零改动。

---

## 4. 建议实施顺序（两个迭代收束 P0）

1. **迭代 1（止血 + 基本盘）**：P0-2 校验闭环 → P0-1 缩放 bug → P0-6 离开守卫 → P0-3 快捷键 → P0-5 拖拽落点 → P0-4 settings 落库。
2. **迭代 2（一致性 + 协作）**：P0-8 渲染收敛（与 P1-11 样式 SSOT 同批）→ P0-7 冲突 UI → P1-10 列表整合 → P1-5 属性面板。
3. **迭代 3+（拉开差距）**：P1-1 容器块（最大单项价值，牵动 E2/E4）→ P1-6 模板库 → P1-2 图层 → P1-7 真机预览 → P1-8 数据绑定。

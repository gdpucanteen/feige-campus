# S04 渲染器切片：分发 + 基础/布局/数据组件

> 切片范围：`apps/mini-program/src/v2/lowcode/render/` 下的分发器 `LowcodeNode.vue`、视图归一化 `node-view.ts`、页面组合 `use-lowcode-page.ts`、样式归一化 `normalize-style.ts`、`region-style.ts / theme.ts / tokens.ts / taro-lazy.ts`、`transports.ts`，以及 `render/components/` 下基础/布局/数据类组件。业务组件（Settings*/Secondhand/Errand/Rider/Invite/Wallet/Feedback/HelpFaq 等）归 S05，本片不重复统计。

## 摘要块

- 切片：S04 渲染器逐组件（分发 + 基础/布局/数据组件）
- 结论一句话：渲染骨架与降级链路基本完整（未知类型/版本不兼容/props 非法/未实现均有受控占位与 render-issue 上报，4 个渲染用例文件 134 项全绿），但**面板声明与组件实际消费之间存在多处"假能力"**：6 处声明 props/子字段被透传后组件内部零消费，2 个跳转链接声明后不执行，tabs 切换不切内容；样式/颜色/数值三条透传通道各有静默丢弃。
- 发现计数：P0 × 0，P1 × 4，P2 × 13，P3 × 5；其中 19 条为新发现，2 条为对旧结论的部分修正（修正条目同时计入 F 编号，见 §4）。
- Top3 必须修的：
  1. **S04-F01 tabs 选项卡切换不切内容**：高亮本地态切换，body 平铺全部子节点；且 registry 未声明 `supportsChildren`，渲染端能力超前契约。
  2. **S04-F02/F03/F04 死 props 与死链接**：`product-gallery.showThumbs/autoplay`、`data-card.padded` 组件内零引用；`operation-slot.link`、`banner-carousel` 单图 `link` 解析后不跳转。
  3. **S04-F08/F12 静默丢弃通道**：一批背景/文字色 props 未走 token 解析原样注入；价格/计数严格只认 number，字符串值静默变空/¥0，无 render-issue。
- 跨片线索：面板假能力的上游是 S01 编辑器面板按 registry 全量展示；契约漂移（tabs/collapse 子节点、product-gallery 事件声明）需 S11 契约对账；`share` 动作仍只弹 toast（transports.ts:106-108）归 S06 动作层；业务卡片同类透传问题在 S05 复核。

## 0. 自检表（对照 SPEC §3 深度硬指标）

| 硬指标 | 本片达成 |
| --- | --- |
| 发现数 ≥ 15 | 22 条（F01–F22） |
| 新发现/实质修正 ≥ 8 | 19 条新发现 + 2 条对旧结论的部分修正（修正条目计入 F 编号） |
| 可执行证据 ≥ 5 | E1 测试子集实跑（134 passed）；E2 Node 扫描脚本 + 输出 JSON；E3 行号 grep 矩阵；E4 registry 逐字段对照；E5 i18n 四语言键核验；E6 样式归一化静态核对 |
| 矩阵 ≥ 1 | 矩阵 A（props 声明 × 透传 × 消费）、矩阵 B（41 样式键 × 组件消费位置） |
| 未能验证一节 | 见 §5 |
| 验收标准一节 | 见 §6 |

## 1. 审查方法与取证

### 1.1 阅读入口

- 分发器：`render/LowcodeNode.vue`（1479 行，模板分支 + 访问器 + 事件/样式组合式）
- 纯函数：`render/node-view.ts`（状态判定）、`render/normalize-style.ts`（41 样式键归一）、`render/apply-overlays.ts`（visibleWhen 求值位置）、`render/transports.ts`（平台适配）、`render/region-style.ts`、`render/theme.ts`、`render/tokens.ts`、`render/components/taro-lazy.ts`（Taro 运行时懒加载辅助）
- 组合式：`render/use-lowcode-page.ts`（取数/overlay/截断/动作）
- 组件：`render/components/` 下本片范围内基础/布局/数据类 `.vue`（Text/RichText/Image/Icon/Button/Badge/Divider/Spacer/Container/PageHeader/PageFooter/QuickEntryGrid/OperationSlot/NoticeBar/SwiperBanner/BannerCarousel/DataList/DataCard/PostCard/OrderCard/UserCard/TopicChip/StatsRow/PriceTag/StatusPill/ProductInfo/ProductGallery/ActivityCountdown/AddressPicker）；stack/row/grid/card/tabs/collapse/empty/loading/error/load-more 为 `LowcodeNode.vue` 内联分支，一并核对。业务组件（Settings*/Secondhand/Errand/Rider/Invite/Wallet/Feedback/HelpFaq 等）归 S05。
- 契约对照：`packages/api-contract/src/lowcode/component-registry.ts`（1526 行）、`page-schema-v3.ts` 限制常量、`style-spec`/registry `STYLE_FIELD_KEYS`（41 键）

### 1.2 可执行证据

**E1 测试子集实跑**（命令在 `apps/mini-program/` 下）：

```
npx vitest run src/v2/lowcode/render/__tests__/render-engine.spec.ts \
  src/v2/lowcode/render/__tests__/render-consumption.spec.ts \
  src/v2/lowcode/render/__tests__/transports.spec.ts \
  src/v2/lowcode/render/__tests__/LowcodeNode.spec.ts
```

结果：`Test Files 4 passed (4)`，`Tests 134 passed (134)`，Duration 2.80s。输出留存于本片代理工作目录 `work/render-tests.txt`。

**E2 扫描脚本**：Node 脚本解析 registry manifest 块（props 键 / styleSchema / eventSchema / binding）、LowcodeNode 分支访问器、组件 `defineProps` 键，输出三方对照 JSON（代理工作目录 `work/scan.js`、`work/props-matrix.json`）。脚本仅读仓库文件，未写入仓库。注：脚本为静态正则提取，分支内 computed 容器名（items/slides/buttons 等）需人工复核，本表结论以人工逐文件阅读为准。

**E3 行号核验**：所有"位置"均来自实际 `Read` / `Select-String` 输出；关键证据行号见各发现条目。

**E5 i18n 核验**：本片组件引用的 `imageLoadFailed / assetResolveFailed / assetLoadFailed / galleryEmpty / projectFallback / emptyData / ended / requireVerifiedLabel` 等键，在 `packages/i18n/src/locales/{zh-CN,zh-TW,en-US,ja-JP}/mini.json` 四语言各命中 9 处，无缺键。

### 1.3 总体链路确认（合规部分，不计入发现）

- 未知类型 / 版本不兼容 / props 非法 / 已登记未实现：`node-view.ts:60-93` 分别落 `unknown-type / version-incompatible / invalid-props / not-implemented`，模板受控占位并经 `render-issue` 上报（`LowcodeNode.vue:1184-1196`）。
- props 顶层未知键被 schema 拒绝：`propsSchemaOf` 固定 `additionalProperties: false`（`component-registry.ts:229-231`），非法值 → 整节点 invalid-props 占位，不做部分字段修补。
- 本片 S04 组件内**零** `apiClient`/store/Taro 写调用（grep `apiClient|services/api|setStorage|pinia|useStore` 命中全部在 S05 的 Settings*/业务组件），渲染层未越界写业务状态。
- visibleWhen 在预渲染 overlay 遍历中一次性求值（`apply-overlays.ts:75-104`），不在组件 render 内重复计算；无 overlay 时默认 fail-open，仅 `onMissing:'hide'` 的能力门 fail-closed；交易关键组件不参与剔除。

## 2. 矩阵

### 矩阵 A：props 声明 × 节点透传 × 组件消费（抽样 5 + 全量丢弃清单）

取值口径：声明来自 registry `propsSchemaOf` 键；透传来自 `LowcodeNode.vue` 分支绑定；消费来自组件 `<template>` + `<script setup>` 中对该 prop 的读取。

| 组件 | registry 声明 props | 节点透传 | 组件内部消费 | 差异结论 |
| --- | --- | --- | --- | --- |
| `image` | `asset{assetId,alt,widthRatio}`、`fit`、`lazy` | assetProp()、fit、lazy、radius、resolveAsset | assetId/alt、fit、lazy、radius | **`asset.widthRatio` 被丢弃**：`assetProp()`（LowcodeNode.vue:1303-1307）只保留 assetId/alt；`lazy` 经 `boolProp` 严格 `===true`，未下发时为 `false`，覆盖了组件"默认懒加载开"的设计（LowcodeImage.vue:42） |
| `button` | `label/size/tone/disabled` + `FULL_STYLE`(41 键) | label/size/tone/disabled + fontSize/fontWeight/color/textAlign/radius | 仅 fontSize/fontWeight/color/textAlign/radius（LowcodeButton.vue:46-54） | 背景/边框/宽高/内距/阴影/透明度/left/top 落外层 `.lowcode-node` 包裹盒，按钮本体不继承；`color` 透传未走 token 解析（LowcodeNode.vue:61） |
| `data-list` | `itemLayout/showDivider/items` + 标题/描述/价格/状态样式组 + `emptyText/clickable` | 全部绑定（LowcodeNode.vue:401-421） | 样式组消费；`priceOf` 只认 number | 槽位固定四槽；字段顺序不可配；价格字符串被静默丢弃（见 F12/F15/F21） |
| `product-gallery` | `showThumbs`、`autoplay`、`images` | 三者均绑定（LowcodeNode.vue:681-687） | **仅 images 被读取**；showThumbs/autoplay 只出现在 defineProps 默认值（LowcodeProductGallery.vue:15,17），模板/脚本零引用；且 registry 声明 `eventSchema:[tap]`（component-registry.ts:1242），组件不 emit tap | 两个面板开关是假能力；声明的点击事件无实现通道 |
| `operation-slot` | `title/subtitle/bgColor/link/radius` | 全部绑定（LowcodeNode.vue:383-390） | title/subtitle/bgColor/radius；**`link` 仅在 defineProps 声明，onTap 不读取、不做 safe-link 校验、不上抛 navigate**（LowcodeOperationSlot.vue:22,35） | 链接死配置；与 quick-entry-grid 形成能力反差（后者单格 link 经 `safeMiniProgramLink` 上抛 navigate，LowcodeNode.vue:1456-1458） |

**本片范围内"声明了但组件内部未消费"的 props 全量清单**（已逐组件 grep 复核）：

| 组件 | 丢弃/未消费 props | 证据 |
| --- | --- | --- |
| `product-gallery` | `showThumbs`、`autoplay` | LowcodeProductGallery.vue:15（声明）/:17（images 外无读取） |
| `data-card` | `padded` | LowcodeDataCard.vue:14（声明），模板 :2-6 与 computed :15-19 均未读 |
| `operation-slot` | `link` | LowcodeOperationSlot.vue:22 声明，:35 onTap 未用 |
| `banner-carousel` | 单图 `images[].link` | LowcodeNode.vue:1326-1328 解析保留；LowcodeBannerCarousel.vue:11,70 onTap 只 emit 整块 tap |
| `image` | `asset.widthRatio` | LowcodeNode.vue:1303-1307 |
| `page-header` | `rightIcon`（值被硬编码箭头忽略）；`backIcon` 仅识别 `close`，其余静默回退 `‹` | LowcodePageHeader.vue:48-49 |

### 矩阵 B：41 样式键 × 组件消费位置

口径：41 键 = registry `STYLE_FIELD_KEYS`（component-registry.ts:203-215）。所有键先经 `normalizeLowcodeStyle`（normalize-style.ts:54-140）写入根包裹层 `rootStyle`；下表标注键在**组件本体**是否再消费。`根` = 落包裹层、靠继承/块级布局生效；`本体` = 组件行内样式显式注入；`—` = 组件未读取该键。

| 样式键组 | text/rich-text | button | badge/icon | 卡片族(post/order/user/operation/notice/topic/stats/price/status) | 容器/布局(container/stack/row/grid/card) | 列表 data-list |
| --- | --- | --- | --- | --- | --- | --- |
| `width/height/left/top` | 根 | 根（本体不继承宽高） | 根 | 根 | 根（container 另吃 props.minHeight） | 根 |
| `padding/margin` + 四向间距 | 根 | 根 | 根（margin 类） | 部分本体（props.padding 行内，raw） | container 本体（props.padding/margin raw） | card 本体（cardPadding 行内） |
| `backgroundColor` | 根 | 根（本体不继承背景） | 根 | 部分本体（props.bgColor 行内，raw 未解析 token） | container 本体（raw） | card 本体（cardBackground 已解析） |
| `color` | 根→文字继承 | 本体（textColor，raw） | badge 根；icon 继承 | 部分本体（名称/正文/价格色，多数已 nodeStyleColor；部分 raw） | 根 | 分项色本体（已解析） |
| `fontSize` | 本体/根双通道 | 本体 | badge 本体；icon 按 size | 本体（各 *Size props 回退 style.fontSize） | 根（标题 layoutTitleStyle） | 分项本体 |
| `fontWeight` | 根 | 本体 | 根 | 部分本体（priceWeight/valueWeight） | 标题本体 | 标题/价格本体 |
| `textAlign` | 本体/根 | 本体 | — | — | 根 | — |
| `lineHeight` | 本体(rich-text)/根 | — | — | post-card 本体(contentLineHeight) | 根 | — |
| `letterSpacing/fontFamily` | 根（组件不读） | 根 | 根 | 根 | 根 | 根 |
| `borderRadius` | 根 | 本体(radius) | badge 根 | 部分本体(props.radius) | container 本体(props.radius) | card 本体(cardRadius) |
| `borderWidth/borderColor` + 逐边 | 根 | 根（本体不继承边框） | 根 | 部分本体(statusBgColor 等 raw) | container 本体(props.borderWidth/borderColor raw) | — |
| `borderStyle` | 根 | 根 | 根 | 根 | 根 | — |
| `boxShadow` | 根 | 根 | 根 | 根 | container 本体(props.shadow 布尔) | card class 固定阴影 |
| `opacity` | 根 | 根 | 根 | 根 | 根 | 根 |
| `overflow` | 根 | 根 | 根 | 根 | 根 | 根 |

矩阵读法：除"本体"列标注的键外，其余样式项只作用于外层包裹 `.lowcode-node`；包裹层在 weapp/H5 为块级 view，不把背景/边框/宽高传给内联胶囊/文本本体——这就是"面板假能力"的通用落点。

## 3. 发现清单

### P1 — 结构性能力缺口（承诺与实现不符且无替代路径）

#### S04-F01 tabs 选项卡切换不切内容；子节点契约未登记
- 严重度：P1
- 位置：`render/LowcodeNode.vue:267-330`；契约 `component-registry.ts:811-820`
- 触发条件：页面使用 `tabs` 组件，`props.items` 配置多个标签，子节点挂在 `nodes` 下；用户点击不同标签。
- 实际后果：点击只改本地 `tabActiveKeyDraft` 高亮（:274），body 在 `v-else-if="type !== 'collapse'"` 分支（:307-330）把**全部子节点平铺渲染**，不按激活项过滤；切标签只换高亮条，内容不变。契约侧 `tabs`/`collapse` 均未声明 `supportsChildren: true`（registry 仅 container/stack/row/grid/card 登记：:367,:775,:786,:795,:806），发布门禁会对子节点报 `COMPONENT_CHILDREN_FORBIDDEN`；渲染端却先按可承载子节点实现，属于契约与双实现漂移。
- 证据：`LowcodeNode.vue:266` 注释写"子节点即当前激活页内容"，但 :307-330 无任何 `v-if="key === tabActiveKey"` 过滤；`checkSchemaAgainstRegistry` 对子节点校验 `manifest.supportsChildren === true`（component-registry.ts:1526-1530）。
- 修复建议：二选一——(a) 契约把 tabs 子节点建模为"每标签一组节点"（items 带 childrenRef 或 nodes 按 item.key 分组），渲染端按 `tabActiveKey` 过滤渲染；(b) 若本期只做标签条展示，则移除 tabs 的子节点渲染分支并在面板标注。同时在 registry 补登/移除 `supportsChildren`，两端对齐。
- 工作量：1.5d
- 置信度：已核实（模板与契约双侧读过；未在真机多点切换复测）

#### S04-F02 product-gallery 两个声明开关零消费，且声明的 tap 事件无实现
- 严重度：P1
- 位置：`render/components/LowcodeProductGallery.vue:15,17`；透传 `LowcodeNode.vue:681-687`；契约 `component-registry.ts:1232-1243`
- 触发条件：运营在面板关闭"缩略图栏"或"自动轮播"，或给图集配 tap 动作。
- 实际后果：`showThumbs`、`autoplay` 进入 defineProps 后模板/脚本零读取——图集恒为 2 列静态网格（:21），无缩略图栏、无轮播；开关改动端上不可见。registry `eventSchema:[tap]` 但组件不 emit 任何事件，配了图集点击动作不会触发。
- 证据：`grep showThumbs|autoplay` 组件内仅 :15 一处；组件 `defineEmits` 仅 `asset-failed`（:16），无 tap 事件；registry :1242 声明 tap 能力。
- 修复建议：补齐缩略图栏与轮播实现，或先从 registry 收窄 `showThumbs/autoplay` 与 tap 事件声明；事件通道与 LowcodeNode 其他卡片对齐（emit tap → onShellZoneTap）。
- 工作量：1d（补实现）/ 0.5d（收窄声明）
- 置信度：已核实

#### S04-F03 operation-slot.link 声明后不跳转
- 严重度：P1
- 位置：`render/components/LowcodeOperationSlot.vue:22,35`；透传 `LowcodeNode.vue:388`；契约 `component-registry.ts:744-750`
- 触发条件：运营给运营位插槽配置站内/外链 `link`，点击卡片。
- 实际后果：onTap 只 `emit('tap')` 走节点级 tap 动作；`link` 既未过 `safeMiniProgramLink` 收窄，也未上抛 `navigate`。链接配置死写在数据里，端上点击不会跳转；与同页 `quick-entry-grid` 单格可跳转形成能力反差。
- 证据：对照 `LowcodeQuickEntryGrid.vue:53-61` 与 `LowcodeNode.vue:1456-1458`（entry-tap → navigate）；OperationSlot 无对应分支。
- 修复建议：复用 quick-entry 通道：onTap 内 `safeMiniProgramLink(props.link)`，合法则 emit navigate，否则回落节点 tap；或从 registry 移除 `link` 字段。
- 工作量：0.5d
- 置信度：已核实

#### S04-F04 banner-carousel 单图 link 解析后丢弃
- 严重度：P1
- 位置：`render/LowcodeNode.vue:1322-1329`；`render/components/LowcodeBannerCarousel.vue:11,70`；契约 `component-registry.ts:851-856`
- 触发条件：轮播每图配置不同跳转链接，点击某一张 Banner。
- 实际后果：`bannerImages` 归一化保留了 `link`，但组件 `swiper-item @tap.stop="onTap"` 的 onTap 无参，只整块 emit tap；单图链接不参与跳转。运营配的逐图落地页全部失效，只能整块一个动作。
- 证据：组件 `BannerImage` 接口含 `link?: string`（:36），模板 :11 与 :70 均未读 link。
- 修复建议：onTap 携带当前 slide.link，节点侧仿 `onQuickEntryTap` 上抛 navigate；非法链接回落整块 tap。
- 工作量：0.5d
- 置信度：已核实

### P2 — 可用性/工程卫生，有低成本改进路径

#### S04-F05 data-card.padded 透传后未使用
- 严重度：P2
- 位置：`render/components/LowcodeDataCard.vue:14`；透传 `LowcodeNode.vue:635`；契约 `component-registry.ts:1147`
- 触发条件：运营切换数据卡片"去内距"开关。
- 实际后果：`padded` 进入组件后模板与 computed 均未读取，卡片恒按 class `--feige-card-pad` 内距（:23）；开关无效果。
- 证据：grep `padded` 组件内仅 :14 一处。
- 修复建议：模板根样式按 `props.padded === false` 置 padding 0（与 card 布局分支 `LowcodeNode.vue:945-947` 同口径），或移除声明。
- 工作量：0.25d
- 置信度：已核实

#### S04-F06 image.asset.widthRatio 子字段被丢弃
- 严重度：P2
- 位置：`render/LowcodeNode.vue:1303-1307`；契约 `component-registry.ts:403`
- 触发条件：素材对象携带 `widthRatio`（0-100）控制图宽。
- 实际后果：assetProp 只挑 `assetId/alt`，`widthRatio` 静默丢弃；图片宽度只能靠外层 style.width，面板上的宽比配置不生效。
- 证据：registry :403 `obj({ assetId, alt, widthRatio: num(0,100) }, 8)`；组件 `LowcodeImage.vue:24` 也未声明该 prop。
- 修复建议：assetProp 透传 widthRatio，组件按比例换算宽度；或从契约移除该子字段。
- 工作量：0.25d
- 置信度：已核实

#### S04-F07 page-header 图标 key 半映射，rightIcon 被硬编码箭头忽略
- 严重度：P2
- 位置：`render/components/LowcodePageHeader.vue:48-49`；契约 `component-registry.ts:690,692`
- 触发条件：运营配置 `backIcon` 为非 `close` 值，或配置 `rightIcon`。
- 实际后果：`backGlyph` 仅 `close → ×`，其余任意值静默回退 `‹`；`rightGlyph` 硬编码 `›`，`rightIcon` 值完全不参与字形选择。面板图标选项在端上不可区分。
- 证据：:48 `const backGlyph = props.backIcon === 'close' ? '×' : '‹'`；:49 `const rightGlyph = '›'`。
- 修复建议：与 `LowcodeIcon.vue:9-16` 同一受限字形表做 key→glyph 映射；无映射时回退默认并在面板标注可用 key。
- 工作量：0.25d
- 置信度：已核实

#### S04-F08 颜色 token 解析通道不一致：一批背景/文字色 props 原样注入 CSS
- 严重度：P2
- 位置：`render/LowcodeNode.vue` 原始透传点：container :228/:231、operation-slot :387、notice-bar :397/:398、post-card :720、order-card :731/:735、user-card :749/:752/:754/:755/:756、topic-chip :765、stats-row :779/:781、price-tag :792/:793、status-pill :800、button :61；对照已解析通道 `nodeStyleColor`（:1405-1409）
- 触发条件：面板/数据绑定下发 `token:xxx` 形式的颜色（契约多处描述"CSS 颜色或 token 引用"）。
- 实际后果：已解析通道先 `resolveTokenValue` 把 token 换成主题实色；未解析通道把 `token:xxx` 原样写进 `background/color`，CSS 声明非法被浏览器/weapp 丢弃，该配色静默失效（无 style issue 上报）。同族组件一半走解析、一半走 raw，行为不可预期。
- 证据：grep 上述分支 `:bg-color="strProp('bgColor')"` 与 `:name-color="nodeStyleColor(...)"` 并存；`resolveColor` 在 AddressPicker 对 token 值是丢弃而非解析（LowcodeAddressPicker.vue:85-87）。
- 修复建议：所有颜色 props 统一过 `nodeStyleColor`；AddressPicker 同样接入主题解析；令牌解析失败时产出 style issue（复用 normalize-style 的 issues 通道）。
- 工作量：1d
- 置信度：已核实（代码路径确定；面板实际写入 hex 还是 token 需 S01/S11 复核，见 §5）

#### S04-F09 直出 URL 图片无白名单/失败兜底/协议校验
- 严重度：P2
- 位置：`LowcodePostCard.vue:4-10,20-26`、`LowcodeUserCard.vue:3-9`、`LowcodeBannerCarousel.vue:12`；契约 `component-registry.ts:1285,1287,1331,853`
- 触发条件：数据绑定/运营配置外链头像、封面、Banner 图；URL 失效、为 http、或超大图。
- 实际后果：三个位置直接 `<image :src>`：无 `@error` 兜底（头像有首字符占位，但封面图失败只留灰块）；无协议/域名校验；`mode="widthFix"` 的帖子大图无最大高度约束，超长图会撑开整页。对比素材库路径走 `resolveAsset` 契约解析 + 失败占位（LowcodeImage.vue:48-74），两条图片通道健壮性不对称。
- 证据：PostCard :20-26 图片标签无 error 监听；UserCard :3-9 同；BannerCarousel :12 同；registry 这些字段类型为 `str(0,500)` URL。
- 修复建议：统一图片通道：直出 URL 走协议校验（https 白名单/拦截 http）、加 `@error` 占位、封面图加 max-height 与裁剪模式；与素材库失败占位复用同一组件。
- 工作量：1d
- 置信度：已核实（jsdom 不校验 weapp 域名白名单，真机表现见 §5）

#### S04-F10 data-list 兜底标题 i18n 序号硬编码 1
- 严重度：P2
- 位置：`render/components/LowcodeDataList.vue:95`；词典 `packages/i18n/src/locales/zh-CN/mini.json:1488`
- 触发条件：某行数据 title/name/pointName/peerHandle/handle/body 全部缺失，走兜底标题。
- 实际后果：`t('mini.lowcode.projectFallback', { index: 1 })` 行号写死，所有兜底行都显示"项目 1"，第 2、3 行无法区分；i18n 键本身带 `{index}` 插值位（四语言齐备），是调用方传参错误。
- 证据：:95 `|| t('mini.lowcode.projectFallback', { index: 1 })`；v-for 已有 `index`（:4）未传入。
- 修复建议：`titleOf(item, index)` 传 `index + 1`；无行号上下文的调用点另给不带序号的兜底键。
- 工作量：0.25d
- 置信度：已核实

#### S04-F11 长文本：列表/卡片标题与正文无截断配置，超长内容整段铺开
- 严重度：P2
- 位置：`LowcodeDataList.vue:12-13,159-160`、`LowcodeOrderCard.vue:7,88-93`、`LowcodePostCard.vue:19,143-146`、`LowcodeUserCard.vue:18,144-147`、`LowcodeTopicChip.vue:3`；契约 data-list 无 `titleLines/descriptionLines` 字段（registry:870-896 范围）
- 触发条件：数据源下发超长标题/正文/简介（schema 上限 2000 字）。
- 实际后果：data-list 标题/描述（:159-160）、order-card 商品标题（:88-93，仅订单号 :73-81 有单行省略）、post-card 昵称/正文（:136-146）、user-card 昵称/简介（:129-147）的 CSS 均无 `-webkit-line-clamp`/ellipsis，长文本全量换行撑高卡片；registry 也未暴露行数配置。对比 text/product-info 有 `lines/titleLines` 截断能力，展示族组件能力不齐。
- 证据：grep `line-clamp|WebkitLineClamp|ellipsis` 命中仅 text、product-info、quick-entry label、orderNo、page-header title；data-list/order/post/user 正文槽位均未命中。
- 修复建议：registry 为标题/正文槽补 `titleLines/descriptionLines`（1-3），组件按 ProductInfo 同款 clampStyle 实现；超长标签维持单行省略。
- 补充：quick-entry label（QuickEntryGrid.vue:81-88）、orderNo（OrderCard.vue:73-81）、address-picker 选中值（AddressPicker.vue:118-129）已有单行省略；topic-chip 名称（TopicChip.vue:3）与上述卡片正文槽位没有。
- 工作量：1d
- 置信度：已核实

#### S04-F12 数值 props 严格 number：字符串价格/计数静默丢弃，无上报
- 严重度：P2
- 位置：访问器 `LowcodeNode.vue:1234-1237`（numProp 仅 `typeof === 'number'`）；消费点 `LowcodeDataList.vue:107-113`、`LowcodeOrderCard.vue:9`（分支 `LowcodeNode.vue:729`）、`LowcodePriceTag.vue:4`（分支 `LowcodeNode.vue:786-787`）、`LowcodeTopicChip.vue:4`（分支 `LowcodeNode.vue:764`）、`LowcodeStatsRow.vue:37`
- 触发条件：数据源把价格/计数下发为字符串（如 `"19.90"`、`"128"`）。
- 实际后果：numProp 返回 undefined；价格行不渲染（data-list）或兜底 ¥0（order-card/price-tag），计数不显示，统计值落空串；全程无 render-issue。字符串是后端 JSON 常见形态，绑定联调期容易静默丢数据。
- 证据：`priceOf` :110-111 仅 `typeof minor/amount === 'number'`；order-card 分支 `:price="numProp('price') ?? 0"`（LowcodeNode.vue:729）。
- 修复建议：访问器层对纯数字字符串做 `Number()` 归一（保留 NaN/负数拒绝语义），或在丢弃时经 reportRenderIssue 可见上报；价格槽统一 minor/元口径。
- 工作量：0.5d
- 置信度：已核实

#### S04-F13 渲染上限与 schema 上限不一致；超限子树静默不可见；节点 key 依赖 id 唯一
- 严重度：P2
- 位置：`use-lowcode-page.ts:58-63,90-113,395-399`；schema 常量 `page-schema-v3.ts:41-53`
- 触发条件：校验被绕过/脏数据/被篡改的超限 schema 到达运行时。
- 实际后果：schema 校验上限为单区域 100、总数 300（硬 1000）、深度 4；渲染端兜底为 500 节点 / 8 层。超限有埋点 `lowcode.render.over-limit` 和一条 `[RENDER_OVER_LIMIT]` issue 文案（:397-398），但被 `prune` 裁掉的子树无逐节点提示，页面上表现为"内容少了一块"。v-for key 一律 `String(child.id)`（:286,:310），重复 id 会造成 Vue key 碰撞与复用错乱；id 唯一性依赖 schema 校验，运行时脏数据无二次防护。
- 证据：`MAX_RENDER_NODES=500 / MAX_RENDER_DEPTH=8`；prune 超限 `return []`（:93）。
- 修复建议：超限 issue 中给出被裁节点数/层级；渲染端对重复 id 做 key 去重（id 冲突回退 index）；在渲染侧再核一次 id 唯一性并上报。
- 工作量：0.5d
- 置信度：已核实（真机大页面性能未压测，见 §5）

#### S04-F14 空态覆盖不均：部分组件空数据渲染空壳
- 严重度：P2
- 位置：`LowcodeStatsRow.vue:33-39`、`LowcodeBannerCarousel.vue:2-13`、`LowcodeAddressPicker.vue:77-82`、`LowcodeOrderCard.vue:4-7`、`LowcodeUserCard.vue:21`
- 触发条件：stats 空数组；轮播 images 空；picker options 空；订单/用户卡片必填文案缺失；followStatus 空串。
- 实际后果：stats-row 空数组渲染一个空 flex 行无占位；banner 空 images 留 300rpx 空白 swiper 区；address-picker 空 options 打开原生空选择器、无"暂无可选项"提示；order-card 空 orderNo/status/title 留三个空槽位；user-card followStatus 为空仍渲染一个可点空胶囊。对照 data-list/product-gallery/empty-state 有明确空态文案，覆盖不齐。
- 证据：StatsRow 无 empty 分支；BannerCarousel 空 images 仍渲染 swiper 容器；AddressPicker `labelList=[]` 无空态判断。
- 修复建议：各列表/卡片组件补空态分支（复用 i18n emptyData/galleryEmpty 词典）；空动作按钮不渲染可点壳。
- 工作量：1d
- 置信度：已核实

#### S04-F15 列表/图集 key 稳定性：重复 id/assetId/文本导致 key 碰撞
- 严重度：P2
- 位置：`LowcodeDataList.vue:5`、`LowcodeProductGallery.vue:3`、`LowcodeQuickEntryGrid.vue:5`、`LowcodePageFooter.vue:9`、`LowcodeProductInfo.vue:5`
- 触发条件：数据源返回重复 id；图集重复 assetId；卖点文本重复。
- 实际后果：data-list key `item.id ?? index`，同 id 多行时 key 碰撞；product-gallery key 纯 `assetId`；quick-entry/footer 用 index；卖点 key 用字符串 point。重复键在增删/刷新时可能复用错节点状态。
- 证据：上述模板 v-for `:key` 表达式逐一读过。
- 修复建议：列表 key 统一 `id + index` 兜底；文本类卖点用 index；节点树 key 在渲染端做唯一性校验上报（并入 F13）。
- 工作量：0.5d
- 置信度：已核实

#### S04-F16 可访问性覆盖薄弱：可点卡片无 aria-label，直出图片无 alt
- 严重度：P3
- 位置：`LowcodeNode.vue:1200`（仅 rootTapActionId 时 role=button）；`LowcodePostCard.vue:4-10,20-26`、`LowcodeUserCard.vue:3-9`、`LowcodeBannerCarousel.vue:12`
- 触发条件：读屏/无障碍场景；可点卡片/标签/轮播。
- 实际后果：仅节点根按是否有 tap 动作给 `role=button`；post-card/order-card/user-card/topic-chip/operation-slot 等可点壳层无 `aria-label`；直出 URL 的头像/封面/轮播图无 alt（素材库 image 组件透传了 alt）。
- 证据：grep `aria|role` 渲染目录仅 root role 与 image alt 两处；直出 image 标签无 aria-label。
- 修复建议：可点壳层补 aria-label（取标题/名称/文案）；直出图片补 alt 透传；按钮保持 aria-disabled。
- 工作量：0.5d
- 置信度：已核实（端上读屏实际表现未验证）

#### S04-F17 badge tone 缺枚举兜底，与 status-pill 防御不一致
- 严重度：P3
- 位置：`LowcodeBadge.vue:2,11`；对照 `LowcodeStatusPill.vue:26-29`；契约 `component-registry.ts:659`
- 触发条件：运行时 overlay/脏数据下发非枚举 tone。
- 实际后果：status-pill 对 tone 做白名单兜底 neutral；badge 直接拼类名 `lowcode-badge--${tone}`，失配后落到无背景/无文字色的基类，显示为透明裸文本。schema 层枚举校验可拦截发布文档，但运行时绑定/脏数据路径防御不对称。
- 证据：Badge 无 computed 白名单；StatusPill `['success','warning','danger','info','neutral'].includes(t)`。
- 修复建议：badge 同款白名单兜底；非法 tone 计 style/prop issue。
- 工作量：0.25d
- 置信度：已核实

#### S04-F18 倒计时：非法时间戳回退 ended，>24h 不归一，多实例各自计时
- 严重度：P3
- 位置：`render/components/LowcodeActivityCountdown.vue:10-18`
- 触发条件：`endsAt` 非法串；倒计时超过 24 小时；页面多个倒计时实例。
- 实际后果：`Date.parse` 得 NaN 时 `Math.max(0,NaN)=NaN`，`NaN > 0` 为 false 落 ended 文案（行为可接受但分支靠 NaN 隐式兜底）；小时数不归一，72h 显示 `72:00:00`；每个实例独立 `setInterval`（卸载有 `onBeforeUnmount` 清理，无泄漏），多实例时无统一节拍。
- 证据：:11-15 计算式；:17-18 定时器生命周期。
- 修复建议：显式判 NaN 走 ended；>24h 换算天/时；多实例评估共享节拍器。
- 工作量：0.25d
- 置信度：已核实

#### S04-F19 user-card 关注按钮与卡片本体共用同一动作通道，空文案仍可点
- 严重度：P2
- 位置：`render/components/LowcodeUserCard.vue:21,91`；透传 `LowcodeNode.vue:758-759`；契约 `component-registry.ts:1334`
- 触发条件：用户卡片配置关注动作；`followStatus` 为空串。
- 实际后果：`follow-tap` 事件在分发器映射到与卡片 tap 同一个 `onShellZoneTap`（rootTapActionId），没有独立的关注/私信 actionId 通道；按钮与卡片点的是同一动作。followStatus 为空时按钮仍渲染为可点空胶囊（:21）。
- 证据：:91 `emit('follow-tap')`；LowcodeNode :759 `@follow-tap="onShellZoneTap"`。
- 修复建议：registry 为 follow 事件单独声明 actionId 映射，或组件按钮在无文案时不渲染；动作执行器区分卡片/按钮两个事件。
- 工作量：0.5d
- 置信度：已核实

#### S04-F20 事件映射：合同事件仅 tap/long-press；change 不上抛为合同事件
- 严重度：P3
- 位置：`LowcodeNode.vue:1439-1450`；契约事件名注册表；`LowcodeAddressPicker.vue:138-149`
- 触发条件：地址选择器变更；表单类组件提交。
- 实际后果：`fire()` 先校验 manifest `eventSchema`，合同事件仅 `tap/long-press`；address-picker 的 `change` 只走内部 `form-field` 上抛收集表单值，不是可编排动作事件。组件内未发现冒泡以外的重复触发；可点 S04 组件根均带 `.stop`（button/quick-entry item/footer 按钮/卡片/标签/公告/运营位/数据行/页头双侧），冒泡到根 wrapper 的二次 action 被阻断；`fire()` 本身无去重，若后续新组件漏写 `.stop` 会双触发（见 §5）。
- 证据：grep `@tap` 组件清单：S04 可点组件根均 `@tap.stop`；仅 load-more 在节点侧注释说明 stop 必要性（LowcodeNode.vue:1461-1463）。
- 修复建议：在分发器层加同一 actionId 的短窗口去重作为兜底；面板事件选择器与 eventSchema 对齐展示。
- 工作量：0.5d
- 置信度：部分核实（双触发未在包装层级复测，见 §5）

#### S04-F21 data-list 行结构固定四槽，字段顺序不可配；同名字段可重复错位
- 严重度：P2
- 位置：`render/components/LowcodeDataList.vue:12-16,88-120`；契约 `component-registry.ts:870-896`
- 触发条件：列表项需要缩略图、标签、行内按钮，或需要调整字段先后。
- 实际后果：恒为 标题→描述→价格→状态 四槽；无缩略图/标签/操作位；字段顺序写死。`titleOf` 与 `descriptionOf` 字段桶互不重叠，但当数据仅有 `body` 时标题取 body、描述为空；仅 `content` 时描述取 content、标题落兜底——字段猜测顺序跨槽位语义不可控。行点击仅在节点配 tap 动作时整行可点（:60-63），无行内独立按钮动作。
- 证据：模板 :12-16 四文本；titleOf :89-95 含 body；descriptionOf :98-105 不含 body。
- 修复建议：中期引入可配行模板（字段槽位 + 可选缩略图/标签）；短期明确各桶字段语义并在面板标注；字段缺失时给出空槽而非猜下一桶。
- 工作量：3d（中期模板能力）；0.5d（短期语义收窄）
- 置信度：已核实

#### S04-F22 image 懒加载默认值在节点层被覆盖
- 严重度：P3
- 位置：`LowcodeNode.vue:37`（`boolProp('lazy')`）；`LowcodeImage.vue:42`（`lazy !== false` 才关闭）
- 触发条件：运营/文档未显式配置 `lazy`。
- 实际后果：组件设计为"默认懒加载开，显式 false 才关"；节点层 `boolProp` 严格 `=== true`，未下发时为 false，把默认值关掉。与 boolPropOn 的"缺省 true"语义不一致（LowcodeNode.vue:1289-1292）。
- 证据：两处默认口径对照读过。
- 修复建议：image 分支改用 `boolPropOn('lazy')`，或组件默认值与访问器口径统一。
- 工作量：0.1d
- 置信度：已核实

## 4. 对基线旧结论的修正 / 推翻

### 4.1 修正旧 P0-1（button 背景/边框/宽高假能力）：部分成立，圆角一项已修复
- 旧结论（基线 :66-71）：button 只传 fontSize/fontWeight/color/textAlign/borderRadius，背景/边框/宽高落包裹层。
- 本片核实：圆角**已透传按钮本体**（`LowcodeButton.vue:52`、`LowcodeNode.vue:63`），旧结论中"圆角假能力"部分已不成立。
- 仍成立的部分：`backgroundColor/borderWidth/borderColor/width/height/padding/boxShadow/opacity/left/top` 仍落外层 `.lowcode-node` 包裹盒（registry `FULL_STYLE` 41 键，component-registry.ts:674），按钮本体是 `inline-flex` 胶囊，不继承包裹盒的背景/宽高；运营设背景色得到的仍是包裹盒色带。`color` 透传还未走 token 解析（LowcodeNode.vue:61，见 F08）。
- 定级修正：从 P0 降为 P1/P2 之间的样式透传缺口——不造成线上坏页，但面板承诺大于实现。

### 4.2 修正旧 P0-3（data-list body 当标题、priceOf 只认 number）：主体成立，截断描述不准确，另发现序号硬编码
- 旧结论（基线 :78-81）：四槽写死、titleOf 猜字段含 body、priceOf 只认 number；并称"长正文会被 clamp 成一行标题"。
- 本片核实：四槽写死、body 兜底标题、priceOf 仅 number 三条**成立**（DataList.vue:88-113）。
- 修正点 1：标题槽**没有** line-clamp/ellipsis（:159-160），长 body 不是"clamp 成一行"，而是整段换行铺开撑高行高；旧结论对截断形态的描述不准确。
- 修正点 2：旧结论未覆盖的更深问题——兜底标题序号硬编码 1（F10）；标题/描述无行数配置（F11）；key 碰撞（F15）；字符串价格静默丢（F12）。
- 定级：表达力天花板判断成立，但属编排能力缺口，不是线上错误页。

### 4.3 邻近确认（不本片定性）
- 旧 P0-2 `share` 动作只弹 toast：本片复核 `transports.ts:106-108` 仍是 `feigeToast(shareMenuHint)`，未接 `open-type="share"`。归 S06 动作切片定性，本片仅登记跨片线索。

## 5. 本片未能验证的部分

1. **真机/weapp 域名白名单**：直出 URL 图片（F09）在小程序端是否被域名白名单拦截、http 图在 https 页是否报错，jsdom 测试不覆盖；需 weapp 开发者工具/真机预览确认。
2. **双动作触发复测**：本片静态核对可点组件根均 `.stop`，但未在"LowcodeNode 包装层级 + 原生冒泡"下构造用例复测；`fire()` 无去重，H5/weapp 事件冒泡差异需真机验证（F20）。
3. **面板实际写入颜色形态**：F08 按代码路径推断 token 未解析即失效；面板/绑定层实际写 hex 还是 `token:xxx` 需 S01 编辑器与 S11 契约对账确认。
4. **大数据量渲染性能**：500 节点 / 8 层截断为静态核对；300+ 节点、长列表 + 多轮播在真机的帧耗时、内存未压测。
5. **picker/swiper 原生行为**：address-picker 空选项、banner 空轮播在 weapp 原生组件下的占位表现，jsdom 不渲染原生 picker/swiper。
6. **数据绑定注入后的脏值场景**：字符串价格、非法枚举、空对象等运行时 overlay 数据未构造端到端用例；现有 spec 以手工 props 为主。
7. **编辑器壳层（editorShell）**：拖拽/缩放/绝对定位手柄行为不在运行时渲染结论内，归编辑器切片。

## 6. 本片验收标准（改完怎么算好）

1. **死 props 清零**：对 F02/F03/F04/F05/F06/F07/F10/F22，逐条可自动断言——registry 声明的每个 props 键在组件模板/脚本中有读取引用；新增一个扫描门禁（类似 `render-consumption.spec.ts` 的字符串存在性检查，但升级为"组件内真实引用"校验），CI 失败即阻断。
2. **样式通道一致**：所有颜色 props 经同一 `nodeStyleColor`/主题解析函数；token 解析失败产出 style issue；矩阵 B 中"本体未消费"的样式键要么透传到本体，要么从对应组件 styleSchema 白名单收窄。
3. **数值归一可见**：价格/计数类访问器对纯数字字符串归一，丢弃路径产出 render-issue；spec 覆盖 `"19.90"`、`"128"` 字符串入参。
4. **空态与长文本**：F14 清单内组件均有空态分支；标题/正文槽支持行数截断或明确全量换行策略；spec 覆盖空数组、全空对象、2000 字长文本。
5. **事件与 key**：可点组件事件映射有白名单断言；列表 key 唯一性有测试；动作执行器有短窗口去重兜底（可选）。
6. **回归基线**：`render-engine.spec / render-consumption.spec / transports.spec / LowcodeNode.spec` 及 `lowcode-render-components.spec` 全绿；`node scripts/v2/check-contract-sync.mjs` 通过；契约补登/移除 supportsChildren 后两端一致。

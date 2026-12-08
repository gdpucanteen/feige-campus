# S02 编辑器 UI / 交互与可用性（面板 · 组件树 · 多选对齐 · 快捷键 · 右键菜单 · 模板库 · i18n · a11y · 响应式）

- 审查日期：2026-11-27
- 审查方式：逐文件/逐函数静态审读 + 实跑本片测试子集 + Node 微脚本（样式矩阵、i18n 键解析、中文/英文字面量扫描）+ Select-String 行号核验；未做浏览器真机走查、未跑生产构建（见 §6 未能验证）。
- 审查入口：`apps/admin/src/v2/views/page-editor-v3/index.vue`（实测 4707 行）、`panel.ts`(345)、`panel.spec.ts`(248)、`ColorPicker.vue`(204)、`SizeInput.vue`(267)、`FontControls.vue`(108)、`FallbackCanvas.vue`(75)、`FallbackNode.vue`(134)、`fallback-canvas.ts`(191)、`context-menu.ts`(164)、`user-templates.ts`(97)、`registry-descs.spec.ts`、`registry-labels.spec.ts`、`composables/useLowcodeDocument.ts`、`composables/selection.spec.ts`、`packages/api-contract/src/lowcode/{component-registry,style-spec,templates}.ts`、`scripts/v2/check-i18n-keys.mjs`、admin 四语言词典。
- 基线对照：`audit-findings/2026-11-27-lowcode-editor-review.md` P2-7（巨石文件）、L17/L69/L181（41 项样式承诺大于实现）、L226（模板静态入包）。本片对 P2-7 给出可量化耦合点，对"41 项无条件展示"做了机制修正；运行时样式是否真正生效属 S04/S06 边界，本片只记线索。

## 摘要块

- 切片：S02 编辑器 UI/交互与可用性
- 结论一句话：面板/树/菜单/快捷键/草稿拦截的主链路闭环，本片 14 个 spec 文件 274 用例全绿；可用性短板集中在**无虚拟滚动的大树、对齐/分布的几何边界缺口、自定义浮层的键盘可达性、admin 侧 i18n 不受门禁约束、模板静态打包且应用后不可撤销**；未发现 P0 级坏页或越界操作。
- 发现计数：P0 × 0，P1 × 0，P2 × 17；其中新发现 15 条，修正/深化旧结论 2 条（P2-7、基线 L181）
- Top3 必须修的：
  1. S02-05 页面树无虚拟滚动、多次全量遍历，300+ 节点全展开时 DOM 与重算成本无护栏，缺长树性能用例
  2. S02-12 admin 编辑器 i18n 不在 `check-i18n-keys.mjs` 扫描范围，新键漏译无门禁拦截；本片已手工核验 335 个静态键四语言可解析
  3. S02-08 42 个整页模板（166.2 KB / 2979 行）静态打入 admin chunk，应用模板清空撤销历史、不可 undo，深链入口静默清掉待恢复草稿
- 跨片线索：样式键"面板可见 ≠ 端上生效"的核对在 S04（渲染器落点）/S06（契约校验与白名单）；iframe 画布内命中测试/吸附/缩放锚点/最小尺寸属 S03；模板与 pageKey/路由注册一致性与 S04 模板自检、S12 构建剥离互相影响。

### 自检表（规范 §3）

| 硬指标 | 达成 |
| --- | --- |
| 发现 ≥15 | 17 条（P2×17） |
| 新发现/实质修正 ≥8 | 新 15 + 修正 2（编号见各条 `[新]`/`[修正]`） |
| 可执行证据 ≥5 | 7 组：本片 vitest 全量子集实跑（14 文件/274 用例）、`check-i18n-keys.mjs` 实跑 + selftest、Node 样式矩阵脚本、Node i18n 键解析脚本、CJK/英文字面量扫描脚本、locale 键数统计、Select-String 行号核验 |
| 矩阵/清单 | 见 §2 面板字段 × 组件抽样矩阵 |
| 未能验证一节 | 见 §6 |
| 本片验收标准 | 见 §7 |

---

## 1. 测试与门禁取证记录

### 1.1 本片单测实跑（admin vitest，环境 `apps/admin`）

命令：`npx vitest run src/v2/views/page-editor-v3`

- 结果：**Test Files 14 passed (14)，Tests 274 passed (274)**，无 skipped 标记。
- 分文件：`index.spec.ts` 90、`useLowcodeDocument.spec.ts` 76、`panel.spec.ts` 25、`selection.spec.ts` 19、`fallback-canvas.spec.ts` 15、`context-menu.spec.ts` 15、`index.deep.spec.ts` 3、`registry-labels.spec.ts` 3、`registry-descs.spec.ts` 2、`SizeInput.spec.ts` 2、`user-templates.spec.ts` 7、`diff.spec.ts` 8、`preview-message-guard.spec.ts` 5、`preview-sync.spec.ts` 4。
- 定点子集复跑：`panel.spec.ts / registry-descs / registry-labels / context-menu / fallback-canvas / SizeInput / user-templates` 共 69 用例全绿；`index.deep.spec.ts + selection.spec.ts` 共 22 用例全绿。

### 1.2 i18n 门禁实跑

命令：`node scripts/v2/check-i18n-keys.mjs` → `通过：2683 个字面量 key 在 zh-CN/en-US/zh-TW/ja-JP 四种语言里全部可解析`；`--selftest` 通过（正确路径放行、错命名空间被抓、修好转绿、单语言缺词条被抓）。

**关键取证**：该脚本 `SRC_DIR = join(REPO, 'apps', 'mini-program', 'src', 'v2')`（`check-i18n-keys.mjs:28`），只扫小程序端；admin 编辑器 `pe()/t()` 键**不在门禁内**（详见 S02-12）。

### 1.3 静态统计（Node 微脚本，脚本位于本代理工作目录，未写入仓库）

- 样式规格字段：`style-spec.ts` 共 **41** 个 style key（基线"41 项"口径正确）。
- 注册表 manifest：**59** 个组件类型（基线 L161"30 个 key"、L226"96 KB 注册表"均已过时；实测 `component-registry.ts` 93.6 KB / 1563 行）。
- 白名单分布：**36** 个 manifest 用 `FULL_STYLE/BASIC_STYLE`（41 键全开），**23** 个用 `styleAllowing(...)` 受限（4–12 键）。
- 模板：`templates.ts` **42** 个唯一 `templateKey`（含 `LOWCODE_SHELL_TEMPLATES` 壳模板引用），2979 行 / **166.2 KB**（基线"42 模板 170 KB"基本吻合）。
- i18n：本片静态提取 `pe()/t()` 键 **335** 个，四语言全部可解析；四语言 `admin.v2.pageEditor` 叶子键各 **1378** 个，数量平衡。
- 中文/英文字面量扫描：剔除注释后 `index.vue` 模板/脚本内 CJK 硬编码 UI 字面量为 **0**；遗留硬编码见 S02-12。

---

## 2. 面板字段 × 组件抽样矩阵

> 口径："面板允许"= 注册表 `styleSchema` 白名单 ∩ `style-spec`（`panel.ts:258-261`）；"锁定禁用行"= 白名单外的 spec 键（`panel.ts:268-271`，`index.vue:944-952` 渲染为划线禁用输入）。"端上是否真实消费"属 S04 渲染器 / S06 契约校验边界，本片只标线索，不下结论。

| 组件 type | 类目 | 容器 | 面板允许样式/41 | 受限键（锁定行抽样） | 端上消费 |
| --- | --- | --- | --- | --- | --- |
| `text` | basic | 否 | 41/41（FULL_STYLE） | 无 | 待 S04 核 |
| `button` | basic | 否 | 41/41（FULL_STYLE） | 无；基线 L69 称背景/宽高落包裹层，待 S04 复核落点 | 待 S04 核 |
| `image` | basic | 否 | 41/41（FULL_STYLE） | 无 | 待 S04 核 |
| `container` | layout | 是 | 41/41（FULL_STYLE） | 无 | 待 S04 核 |
| `card` | layout | 是 | 41/41（FULL_STYLE） | 无 | 待 S04 核 |
| `data-list` | data | 否 | 41/41（FULL_STYLE） | 无 | 待 S06 核数据态 |
| `icon` | basic | 否 | 7/41：`color, margin, marginTop, marginBottom, opacity, left, top` | width/height/ 全部 box/color-border/text/decoration 键锁定 | 待 S04 核 |
| `divider` | basic | 否 | 7/41：`margin, marginTop, marginBottom, backgroundColor, opacity, left, top` | 文字类、圆角、边框逐向键锁定 | 待 S04 核 |
| `badge` | basic | 否 | 7/41：`margin, marginTop, marginBottom, fontSize, borderRadius, left, top` | 宽高/内距/文字色/边框/阴影锁定 | 待 S04 核 |
| `form-button` | basic | 否 | 7/41：`margin, marginTop, marginBottom, padding, left, top, width` | 高度/颜色/文字/圆角/边框锁定 | 待 S04 核 |
| `tabs` | layout | 否 | 8/41：`backgroundColor, color, fontSize, margin, marginTop, marginBottom, left, top` | 宽高/内距/边框/圆角/阴影/透明度锁定 | 待 S04 核 |
| `loading-state` | data | 否 | 7/41：`height, margin, marginTop, marginBottom, color, left, top` | 其余 34 键锁定 | 待 S04 核 |
| `topic-chip` | basic | 否 | 4/41：`margin, opacity, left, top` | 37 键锁定 | 待 S04 核 |
| `status-pill` | basic | 否 | 4/41：`margin, opacity, left, top` | 37 键锁定 | 待 S04 核 |

补充清单（23 个受限组件的允许键数）：icon 7、divider 7、spacer 7、form-input 10、switch-row 12、radio-group 12、settings-appearance 7、settings-notification 7、settings-consent 7、settings-account 7、form-button 7、address-picker 7、badge 7、tabs 8、loading-state 7、load-more 8、activity-countdown 7、signup-entry 9、product-gallery 7、product-purchase-entry 8、topic-chip 4、price-tag 7、status-pill 4。

---

## 3. 发现明细（按严重度）

### S02-01 [修正] 样式面板并非"41 项无条件展示给所有组件"：启用行按白名单，白名单外渲染为禁用锁定行

- 严重度：P2
- 位置：`apps/admin/src/v2/views/page-editor-v3/panel.ts:258-271`；`index.vue:3059-3065, 944-952`；`packages/api-contract/src/lowcode/component-registry.ts:227,344`
- 触发条件：运营在右侧属性面板选中任意组件，查看"样式"分组。
- 实际后果：基线 L181 称"面板对每个组件都展示 41 项样式，而组件实际只吃一部分"，表述不精确。实际机制是两层：`styleFieldDescriptors` = 注册表白名单 ∩ style-spec（启用控件）；`lockedStyleDescriptors` = spec 内、本组件白名单外的键，渲染为 `pe3__locked` 禁用行（标签划线、`el-input disabled`、空值）。36/59 组件为 FULL_STYLE（41 行全启用），23/59 为受限（启用 4–12 行 + 其余锁定行）。面板仍为每个选中组件渲染全部 41 行 DOM，只是部分置灰。
- 证据：矩阵脚本输出"全量样式 36；受限 23"；`index.vue:945` `v-for="field in lockedStyleFields"`，`:model-value="''"` 禁用输入；`panel.spec.ts` 25 用例覆盖白名单交集与锁定派生。
- 修复建议：维持现有两层结构；若要压缩 DOM，可把锁定行收进"本组件不支持的样式"折叠区（默认收起），减少 41 行/选中组件的常驻渲染。取舍：展开可见性是有意设计（"不吃这条样式"看得见，见 `panel.ts:264-266` 注释），折叠需保留悬浮说明。
- 工作量：0.5d
- 置信度：已核实

### S02-02 [修正] P2-7"巨石文件"耦合点量化：新增一个样式键/组件需要改 6 处，最易漏受限白名单与四语言 hint

- 严重度：P2
- 位置：`index.vue`（4707 行，基线记 4448 行已过时）；`panel.ts:190-227,258-271`；`component-registry.ts`；`style-spec.ts`；`index.vue:860-939`（控件 kind 分支）
- 触发条件：平台要新增一个样式键（如新 `boxShadowColor`）或一个新组件类型。
- 实际后果：基线 P2-7 只定性说"巨石文件、改多处"。本片量化新增样式键的改动链路：
  1. `style-spec.ts`：登记字段规格（key/kind/min/max/enum/group/hint）；
  2. `component-registry.ts`：36 个 FULL_STYLE 组件自动继承；**23 个受限组件必须逐一手加白名单**（最易漏）；
  3. `index.vue:860-939`：按 `kind` 分派控件（color/number/radius/font enum/length），新 kind 要在此加分支；
  4. 运行时渲染消费（S04 边界，本片未核）；
  5. 四语言词典 `styleLabels.<key>` / `styleHints.<key>`（hint 缺键回退中文，见 S02-12）；
  6. 对应 spec/门禁（panel.spec、registry-labels/descs、模板自检）。
  新增组件的链路：注册表 manifest（propsSchema/styleSchema/eventSchema/fallback/capabilities）→ 面板分组自动派生（无需改 index.vue 清单）→ 四语言 displayName/desc 键（registry-descs/labels spec 钉基准）→ 运行时分发与降级 → `validateLowcodeTemplates` 模板自检。
- 证据：`panel.ts:251-256` 注释记录了旧编辑器自抄 11 键清单导致 6 枚样式长期无控件的历史；`index.vue:870-934` 控件分支按 `field.kind + field.key` 双重判断。
- 修复建议：把"样式键 → 控件 kind"的映射从 `index.vue` 分支表下沉到 `style-spec.ts`（规格自带控件类型），index.vue 只按规格渲染；为 23 个受限组件生成一张"白名单缺口表"纳入 CI（新键默认 FULL，受限组件需显式勾选）。
- 工作量：1d
- 置信度：已核实（改动链路静态清点；运行时消费点待 S04 复核）

### S02-03 [新] 对齐/分布几何边界：未设宽高按 0 参与右/下对齐；无右/上越界钳制；重叠节点分布步长可为非正

- 严重度：P2
- 位置：`composables/useLowcodeDocument.ts:1515-1533`（selectionGeometry）、`1564-1570`（geometrySiblings）、`1573-1596`（alignSelected）、`1599-1616`（distributeSelected）、`1619-1627`（nudgeSelected）
- 触发条件：多选 ≥2 个同父绝对定位节点执行右对齐/下对齐/水平垂直分布；或节点未显式设置 width/height。
- 实际后果：
  - `readLength` 读不出宽/高时回退 `0`（`1527-1528`）；右对齐 `left = maxRight - entry.width`、下对齐 `top = maxBottom - entry.height` 按 0 宽/高计算，未设宽高的节点会被贴到包围盒最左/最上，而非其真实右/下边缘。
  - 对齐/分布只保证同父 + 绝对定位子集；**没有容器右界/下界钳制**：`nudgeSelected` 只在下界兜 0（`1625`），对齐与分布可把节点写到容器外右侧/下侧。
  - `distributeSelected` 首尾不动、中间均分；若中间节点互相重叠或 span 异常，`step` 可 ≤0，中间节点落点可能相同或反向，代码无守卫。
  - 已正确守卫的边界：混合父级、流式（非 absolute）、空选区、单选（<2）一律禁用不产生撤销记录；2 节点不分布。
- 证据：`selection.spec.ts` 19 用例：覆盖同父/混合父级禁用、left 对齐、right 对齐（已设宽高）、2 节点不分布、nudge 负向下界兜 0、零位移不产生变更；**未覆盖**宽高缺失的 right/bottom 对齐、越界分布、负 span。
- 修复建议：右/下对齐在 width/height 缺失时退回按 left/top 对齐或在面板提示"尺寸未设置"；对齐/分布后按容器几何做右/上界钳制（与 nudge 下界对称）；分布前校验 `span > 0`，否则禁用并提示。
- 工作量：1d
- 置信度：已核实（算法分支静态清点；真实画布越界表现待 S03/S04 真机复核）

### S02-04 [新] 批量样式候选为白名单并集，控件只按首节点规格渲染，异构选区存在 kind 错配线索

- 严重度：P2
- 位置：`index.vue:957-1013`（batchStyleKeyOptions / batchStyleSpec / 批量控件）；`useLowcodeDocument.ts:1041`（applyStyleToSelection）
- 触发条件：多选 ≥2 个不同类组件，在右侧"批量样式"分组选一个键写值。
- 实际后果：候选键 = 各组件白名单并集（按支持数降序，完全不支持不入列）；不支持的节点在核心层计入"跳过"（`index.spec.ts:1654` 用例覆盖）。线索：批量 enum/color/number/length 控件按 `batchStyleSpec`（首匹配规格）渲染，当同一键在不同节点规格一致时无问题；若后续出现同键不同 kind 的组件，控件形态与部分节点不匹配。本片未发现现存同键异 kind 实例。
- 证据：`index.vue:971-1000` 批量控件链 `v-if="batchStyleSpec?.kind === 'color'|'number'|'enum'|'length'"`；`index.spec.ts:1606,1654` 两条批量样式用例。
- 修复建议：批量写回前校验候选节点规格一致，不一致时禁用该键并在选项中标注；或按节点分别提示跳过清单。
- 工作量：0.5d
- 置信度：未验证（同键异 kind 现存实例未检出；行为依赖 S04/S06 的规格一致性核对）

### S02-05 [新] 页面树无虚拟滚动，全量遍历多次；300+ 节点规模无性能护栏与长树用例

- 严重度：P2
- 位置：`index.vue:2555-2572`（treeRows）、`2580-2594`（siblingPosition）、`2637-2641`（childParentIds）、`2644-2658`（selectedAncestorIds）、`2673-2693`（visibleTreeRows）、`2715-2746`（treeRenderRows/rowsByRegion）
- 触发条件：页面节点数达数百（模板嵌套容器 + 列表/卡片子树），且容器被逐层展开；或树搜索打字期间。
- 实际后果：
  - 无虚拟滚动：可见行直接 `v-for` 挂载 DOM；默认仅第一层展开，深层容器点开后其子树全部入 DOM。
  - 一次树变化触发多轮全量遍历：`treeRows` 全量扁平化 → `siblingPosition` 再按 parentId 分组 → `childParentIds` 全量收集 → `selectedAncestorIds` 沿父链 `treeRows.find()` 逐层查找 → `visibleTreeRows` 再走一遍递归 → `rowsByRegion` 再分组。选中态/搜索/拖拽任一变化都会重算。
  - 搜索绕开折叠在全量 `treeRows` 上过滤（`2718`），大树下每次按键全表扫描。
  - 同名节点靠标签后缀 `<componentName> · <uuid>` 区分（`2700-2702`），可区分但 UUID 占宽、可读性差。
- 证据：静态清点上述 computed 链；`index.spec.ts:446` 只回归"每区域一行区域头"，无 300 节点长树 fixture 与渲染时长断言。
- 修复建议：长树引入虚拟列表（仅渲染可视区行）；`selectedAncestorIds` 的父链查找用 `Map<id,row>` 代替逐层 `find`；搜索结果做去抖。补一条 300 节点树的渲染/重渲染时长用例作为基线。
- 工作量：2d
- 置信度：未验证（真实帧率/节点上限需浏览器实测；结构缺口已核实）

### S02-06 [新] 树/面板拖拽：内部负载与自子树守卫齐全；缺吸附、键盘拖拽替代与拖拽中点击抑制

- 严重度：P2
- 位置：`index.vue:2769-2851`（dragPayload/dropHint/onNodeDragStart/onRowDragOver/onDropInto）；`FallbackNode.vue:60-63`
- 触发条件：运营从组件面板拖入、在树内拖动排序、拖进容器；或用键盘操作树行。
- 实际后果：
  - 已有守卫：只接受编辑器内部 `dragstart` 设置的负载，外部文本拖入忽略（`index.spec.ts:735` 用例）；容器行下半部落入容器末尾；移入自身子树被核心层拦截并告警（`index.vue:2844-2847`，`index.spec.ts:1520` 用例）；同落点 dragover 不重写 hint，避免占位闪烁。
  - 缺口：无吸附（snap）对齐辅助；树行 `draggable="true"` 只支持鼠标，无键盘拖拽（Enter 进入拖拽模式 / 方向键落点）；拖拽过程中未抑制行点击事件，快速拖放可能误触选中；内置回退画布节点只有复制/删除两个行内动作（`FallbackNode.vue:60-63`），无拖拽手柄之外的可达性入口。
  - 画布内命中测试、缩放锚点、最小尺寸不在本片（走 iframe 消息，S03 边界）。
- 证据：`index.vue:2772-2797` 拖拽负载设置；`2803-2821` 落点解析；`index.spec.ts:1468,1520,1963` 嵌套容器/自子树/回退画布拖入用例。
- 修复建议：为树行补键盘可达（role=treeitem + Enter/Space 激活，见 S02-13）；吸附规则在对齐几何成熟后再引入；拖拽起止间加点击抑制标志。
- 工作量：1d
- 置信度：已核实（守卫链路）；未验证（iframe 画布内拖拽手感，属 S03）

### S02-07 [新] 右键菜单 16 项动作全部有实现、禁用态由能力位派生；但菜单只能鼠标唤起，无焦点迁入与方向键导航

- 严重度：P2
- 位置：`context-menu.ts:82-118`（CONTEXT_MENU_SPECS/buildContextMenu）；`index.vue:2393-2434`（openContextMenu）、`2436-2498`（runContextAction）、`146-166`（菜单浮层模板）
- 触发条件：运营在树/画布节点或区域上右击；或键盘用户想调出上下文菜单。
- 实际后果：
  - 16 个动作 id（copy/paste/duplicate/remove/move-up/down/top/bottom/align-left/right/top/bottom/distribute-h/v/select-parent/select-region）在 `runContextAction` switch 中**全覆盖**，无空实现；不可用项 `disabled: true` 置灰，菜单结构恒定（`context-menu.ts:101-104`）。
  - 一致性：复制/粘贴/副本/删除有快捷键；移动排序/对齐/分布/选父级/选区域仅菜单入口，快捷键帮助（`index.vue:1765-1779`）未列出这些菜单项。
  - 可达性缺口：菜单仅由 `contextmenu` 鼠标事件唤起，无 Shift+F10/菜单键唤起；浮层是 `div` + `button` 列表，打开后焦点不迁入菜单，无 `role=menu/menuitem`、无方向键上下导航；关闭靠 backdrop 点击/Esc。
- 证据：`context-menu.spec.ts` 15 用例覆盖能力位派生与定位翻转；`index.vue:154-165` 菜单项模板无 role/tabindex。
- 修复建议：补键盘唤起（菜单键/Shift+F10）；菜单打开时焦点落到首可用项，方向键循环导航，Esc 归还焦点；补 `role=menu/menuitem`。
- 工作量：1d
- 置信度：已核实

### S02-08 [新] 模板库：42 模板静态打包、选择器无搜索、应用后清空撤销历史不可 undo、深链静默清待恢复草稿

- 严重度：P2
- 位置：`index.vue:1342`（静态 import `LOWCODE_TEMPLATES`）、`2205-2217`（onPickTemplate）、`composables/useLowcodeDocument.ts:414-425`（instantiateFromTemplate）；`templates.ts:2950-2963`（instantiateTemplate）
- 触发条件：首屏选模板；从发布中心 `?templateKey=` 深链进入；运营在已带自动保存草稿的浏览器里打开深链。
- 实际后果：
  - 42 个整页模板（166.2 KB / 2979 行）经静态 ESM import 打入 admin 前端包，无懒加载/分包（基线 L226 已提示，本片量化为 166.2 KB 源码）。
  - 模板选择器是全量 `grid` 平铺（`index.vue:23-41`），**无搜索框**（组件面板有搜索，模板卡没有）；42 张卡首屏全渲染。
  - 应用模板时 `instantiateFromTemplate` 把 `history = []`、`future = []` 清空（`useLowcodeDocument.ts:416-419`），即**模板应用不在撤销栈内，不可 Ctrl+Z 回退**；状态标签记为"从模板新建"。
  - `onPickTemplate` 不传 overrides，模板自带固定 `pageKey`；选中模板即 `pendingRestore = null` + `clearAutosave()`（`index.vue:2211-2212`），待恢复的本地草稿被静默丢弃，无确认弹窗。选择器本身只在"未建页"分支渲染（`index.vue:6`），工作台内没有"换基础模板"入口。
- 证据：文件体积/行数实测（§1.3）；`useLowcodeDocument.ts:416` `history.value = []`；`index.vue:4437-4438` 深链直接调 `onPickTemplate`；`index.spec.ts:226` 覆盖首屏选模板进工作台。
- 修复建议：模板 schema 改为按需动态 import（或独立 chunk，选模板时才拉取）；选择器补关键词过滤；模板应用前若存在待恢复 autosave/脏文档，走 `confirmDiscardChanges`；评估把模板实例化作为一条可撤销初始步骤（或在历史面板标注"不可撤销"）。
- 工作量：2d
- 置信度：已核实（打包形式与历史清空）；未验证（生产 chunk 实际 gzip 体积，需 build 实测）

### S02-09 [新] 收藏/最近使用/用户模板均落 localStorage：单浏览器、跨设备不同步、下线组件的孤儿键不主动清理

- 严重度：P2
- 位置：`index.vue:1553-1592`（FAVORITE_COMPONENTS_KEY / RECENT_COMPONENTS_KEY）；`panel.ts:282-319`；`user-templates.ts:26,28,40-56`
- 触发条件：运营收藏组件、高频使用组件、存组件级用户模板；之后组件在下一版注册表下线或换端。
- 实际后果：
  - 三类效率数据 + autosave/保存点全部 `window.localStorage`，按浏览器隔离，**跨设备/跨不同步浏览器不保留**；无租户/学校维度隔离键。
  - 最近使用限 8 条（`RECENT_COMPONENT_LIMIT`），用户模板限 24 条（`USER_TEMPLATE_LIMIT`）；**收藏列表无条数上限**。
  - 已下线/不支持当前投放端的类型在读取时被 `panelItemsForTypes` 静默过滤（幽灵项不渲染），但原始 key 仍留在 localStorage；无主动清理入口。
  - 存储不可用/隐私模式/配额满时静默降级为会话内存态（`index.vue:1567-1569`、`user-templates.ts:62-64`），不阻塞编辑。
- 证据：`index.vue:1556-1570` 读写与 try/catch；`panel.ts:300-319` 过滤逻辑；`user-templates.spec.ts` 7 用例。
- 修复建议：收藏加上限与"已下线组件"批量清理（面板提供整理入口，或读取时回写裁剪）；若产品要求跨设备收藏，需后端字典接口（当前明确为本机便利功能）。
- 工作量：0.5d
- 置信度：已核实

### S02-10 [新] 状态完备性：加载/错误/空态基本齐备；缺整体只读模式、保存中视觉态、持久化保存失败条与整页草稿加载失败态

- 严重度：P2
- 位置：`index.vue:4`（loadingExisting）、`16-21`（autosave 恢复横幅）、`1280`（serverRevisionsError）、`89`（save-draft disabled）、`3996-4073`（persistDraft）、`4126-4142`（loadExistingDraft）
- 触发条件：打开已有草稿；保存中重复点击；保存/发布失败；草稿拉取失败；以只读身份打开他人页面。
- 实际后果：
  - 已有：草稿加载中横幅（`loadingExisting`）、画布探测失败回退内置画布、素材选择器/修订列表加载失败可读提示、校验问题面板、空选区右侧面包屑空态、autosave 恢复横幅。
  - 缺口 1：**无只读模式**——本片代码与注册表 capability 中未发现 readonly/disabled 整体态；若后端按角色返回只读草稿，编辑器仍可编辑（产品是否承诺只读未在本片核实）。
  - 缺口 2：保存中仅按钮 `disabled`，无 spinner/"保存中"文案；`saving` 态不阻止 Ctrl+S 之外的入口（快捷键 1991-1996 有 `saving` 守卫）。
  - 缺口 3：保存失败走 `ElMessage.error` 瞬时提示，无持久错误条/一键重试；本地修改保留供修复（`4075-4082`）。
  - 缺口 4：`loadExistingDraft` 失败仅 `ElMessage.error`（`4137`），停留当前/空页，无整页错误态与"重试"按钮。
- 证据：`index.vue:89,99` 按钮 disabled 绑定；`4043-4069` 409/通用失败分支；`4136-4139` catch；全片 grep `readonly|readOnly|read-only` 无整体只读态命中。
- 修复建议：补只读态（ capability 或页面级标志驱动面板/树/画布控件 disabled）；保存中加按钮 loading；草稿加载失败整页错误卡 + 重试；保存失败在工具条留持久错误提示直到下次成功。
- 工作量：2d
- 置信度：已核实（缺口静态清点）；未验证（产品是否要求只读/重试，需对照需求与 S05 鉴权结论）

### S02-11 [新] 未保存离开拦截三层齐备；模板深链与 autosave 恢复路径缺 dirty 守卫

- 严重度：P2
- 位置：`index.vue:2127-2131`（beforeunload）、`4156`（onBeforeRouteLeave）、`1952-1964`（confirmDiscardChanges）、`1966-1970 / 2193 / 4151 / 4252 / 4322`（各载入前确认）、`2205-2217`（onPickTemplate）
- 触发条件：编辑中刷新/关页、应用内路由切换、切已有草稿、JSON 导入、载回历史修订/保存点、模板深链。
- 实际后果：
  - 已闭环：`beforeunload` + 路由守卫 + 五个载入动作前 `confirmDiscardChanges()`；取消则保留本地修改。
  - 缺口：`onPickTemplate` 不经过 dirty 确认；正常首屏场景（无 page）可接受，但 `?templateKey=` 深链在已有 autosave 待恢复时直接清空 `pendingRestore` 与 localStorage autosave（`2211-2212`），用户未被告知即放弃未保存工作。
- 证据：`index.spec.ts:693,716` 覆盖切 pageId/路由离开确认；`4437-4438` 深链路径无确认调用。
- 修复建议：深链进模板前若检测到待恢复 autosave，先弹确认（放弃/恢复）；`onPickTemplate` 复用 `confirmDiscardChanges`。
- 工作量：0.5d
- 置信度：已核实

### S02-12 [新] i18n：admin 编辑器不在 i18n 门禁扫描范围；遗留 2 个英文 placeholder、1 处中文占位、中文 fallback message 链

- 严重度：P2
- 位置：`scripts/v2/check-i18n-keys.mjs:28`（SRC_DIR 仅 mini-program）；`index.vue:1026`（`placeholder="'state'"`）、`1044`（`placeholder="'PUBLISHED'"`）；`FallbackNode.vue:28`（`图 {{ assetId }}`）；`panel.ts:36-41`（类目中文兜底表）；`composables/useLowcodeDocument.ts`（43 条 code 配对的中文 fallback message）
- 触发条件：新增 admin 编辑器文案键；切 en-US/zh-TW/ja-JP 语言；词典缺键。
- 实际后果：
  - 门禁盲区：`check-i18n-keys.mjs` 只扫 `apps/mini-program/src/v2`，admin 侧 `pe()/t()` 键漏译不会被 CI 拦截。本片手工脚本核验 335 个静态键四语言可解析，动态键（contextMenu.*/canvas.device*/pageSettings.target*/panel.recent/favorites/shortcutMultiSelectKeys）可解析；四语言 pageEditor 叶子键各 1378 个。
  - `styleHints.<key>` 25 个键四语言均缺（设计可选），`styleTitleOf` 回退 style-spec 中文 hint（`index.vue:1467-1469`），非中文界面悬浮提示可能漏中文。
  - 硬编码遗留：`index.vue:1026` placeholder `state`、`1044` placeholder `PUBLISHED`（英文协议值直渲）；`FallbackNode.vue:28` 占位文案"图"硬编码中文；`panel.ts:36-41` 类目兜底中文表（纯函数单测/非 Vue 消费方用，编辑器经 `componentCategoryOf` 注入 i18n）；`useLowcodeDocument.ts` 43 条结果对象带中文 `message` 兜底，code 缺键时 `coreMsg` 回退中文漏到非中文界面。
- 证据：§1.2 门禁实跑；§1.3 键解析脚本；CJK 扫描脚本剔除注释后 `index.vue` UI 中文字面量 0；locale 键数统计 1378/1378/1378/1378。
- 修复建议：把 admin `src/v2` 纳入 `check-i18n-keys.mjs` 扫描（或新增对称门禁）；两个 placeholder 与"图"占位改 i18n 键；补齐 25 条 styleHints 或在规格标注"无 hint"；为 core message 兜底补四语言基准值。
- 工作量：1d
- 置信度：已核实（存在性与扫描范围）；未验证（1378 条译文质量/术语一致性，需语言走查）

### S02-13 [新] a11y：自定义树/菜单/浮层缺角色、焦点管理与键盘激活；仅取色/字体控件有少量 aria 标记

- 严重度：P2
- 位置：`index.vue:313-347`（树行 div+click）、`335-341`（折叠箭头）、`146-166`（右键菜单）、`103-130`（帮助/历史浮层）、`apps/admin/src/v2/shared/dialog-focus.ts`；`ColorPicker.vue:34,56`、`FontControls.vue:2,11`
- 触发条件：键盘用户（仅 Tab/方向键/Enter）操作编辑器；屏幕阅读器读取面板。
- 实际后果：
  - 树行是 `div` + `@click`，无 `role=tree/treeitem`、无 `tabindex`、Enter/Space 不激活；折叠箭头是 button 但无 `aria-expanded`；选中态只靠 CSS outline/竖条，未暴露 `aria-selected`。
  - 右键菜单无 `role=menu/menuitem`、焦点不迁入（见 S02-07）。
  - 帮助/历史浮层是普通 div，打开不聚焦、无焦点陷阱、无 aria-label；`dialog-focus.ts` 只做关闭后焦点归还，不做打开陷阱（EP `el-dialog` 自带 trap，自研浮层没有）。
  - 已有正面项：ColorPicker 色板 `aria-pressed` + `role=alert` 错误区；FontControls `role=group` + `aria-pressed`。
  - 对比度/字号：辅助文本多为 11–12px（`index.vue:4613,4634,4692` 等），色弱对比度与真机可读性未实测（§6）。
- 证据：全片 grep `aria-|role=|tabindex|focus-trap` 仅命中 ColorPicker/FontControls 三处；`index.vue:1757-1763` 浮层仅做点外部关闭，无 `focus()` 调用。
- 修复建议：树补 `role=tree/treeitem`/`tabindex`/键盘激活/`aria-expanded`/`aria-selected`；自研浮层补焦点陷阱与打开聚焦；菜单补角色与导航；对比度按设计令牌走查。
- 工作量：2d
- 置信度：已核实（标记缺失静态清点）；未验证（实际屏幕阅读器表现与对比度数值，需浏览器/AT 实测）

### S02-14 [新] 响应式：仅一条 1280px 断点；1281–1440 三栏中间栏偏窄，1440/1920 无专门布局

- 严重度：P2
- 位置：`index.vue:4519`（`.pe3__columns: 300px minmax(360px,1fr) 360px`）、`4522-4526`（`@media max-width:1280px` 两栏回落）、`4529-4531`（树 52vh / 属性栏 80vh 独立滚动）
- 触发条件：运营在 1280 / 1366 / 1440 / 1920 宽度显示器上打开编辑器。
- 实际后果：三栏固定 300 + 360 + 两个 12px gap，中间画布栏 = 视口 − 684px；1366 宽时中间约 680px，1281–1440 区间无中间断点；≤1280 属性栏整行落到画布下方。未发现 1440/1920 增强布局（画布居中/最大宽度限制）；面板宽度均为固定值，无流式收紧。
- 证据：样式段 grep `@media` 仅 1 处；`4523` 回落为 `240px minmax(0,1fr)`，属性栏 `grid-column: 1 / -1`。
- 修复建议：补 1440 档断点（画布栏最大宽度 + 居中）；核对 1366 常见宽屏下属性栏 360px 不挤压画布；真机三宽度走查横向滚动。
- 工作量：0.5d
- 置信度：已核实（CSS 静态清点）；未验证（各宽度实际溢出/换行表现，需浏览器实测）

### S02-15 [新] 属性面板字段标签直渲 camelCase 协议键，枚举选项直渲协议值；非中文运营看不到本地化字段名

- 严重度：P2
- 位置：`index.vue:645-653`（`{{ field.key }}`）、`661`（`el-option :label="String(opt)"`）、`2946-2958`（resolveDesc 只本地化 desc）
- 触发条件：选中任一组件，查看右侧属性表单；字段含子属性/枚举。
- 实际后果：字段标签是注册表 propsSchema 的英文 camelCase key（如 `entryActionKey`、`fieldMapping`），本地化只进 `?` 悬浮 desc；枚举选项 label 直渲协议值（如 `eq/ne/exists`、`cover/contain/fill`）。en/ja/tw 界面下运营首先读到的是协议键而非业务名。
- 证据：`index.vue:647` 模板 `{{ field.key }}<em v-if="field.required">`；`661` 选项 label；`panel.ts:218-227` 描述解析器只返回 desc。
- 修复建议：为 props 字段名与常用枚举值补本地化键（`propFieldNames.<component>.<key>`、`enumLabels.<key>.<value>`），label 优先取本地化、缺失回退 key。
- 工作量：1d
- 置信度：已核实

### S02-16 [新] 面板无条件展示全部 propsSchema 字段，无字段级联动/条件显隐；必填骨架默认值按类型填充，枚举无默认选中

- 严重度：P2
- 位置：`panel.ts:190-241`（descriptorFromSchema/defaultPropsFor）；`index.vue:645-818`（属性控件渲染）
- 触发条件：插入组件；查看条件字段（如导航样式 custom 才出现的子项）。
- 实际后果：
  - propsSchema 不含字段级条件/联动声明，面板把所有属性无条件渲染；面板侧没有"选 A=X 才显示 B"的机制。文档级 `visibleWhen` 是节点运行时显隐条件（`index.vue:1015-1053`），与面板字段联动不是一回事。
  - 必填骨架默认值：string→`''`、number→`minimum ?? 0`、boolean→`false`、array→`[]`、object→`{}`（`panel.ts:230-241`）；枚举必填项无默认选中值，留空由校验面板引导。
  - 页面设置内有少量硬编码联动（`index.vue:540` navigationStyleDraft==='custom' 才渲染子项），属页面外壳特例，未抽象成 schema 能力。
- 证据：`panel.ts:232-239` 默认值分支；`index.vue:655-661` enum 控件无默认值回填。
- 修复建议：若产品需要条件字段，在 propsSchema 增加 `visibleWhen`/`dependentOn` 描述并在面板派生；当前至少在字段 desc 中注明依赖关系。
- 工作量：1d（能力）/ 0.5d（文档标注）
- 置信度：已核实

### S02-17 [新] JSON 导入：校验门禁与 dirty 守卫齐备，但导入同样清空撤销历史，pageKey 冲突留到保存期 409 暴露

- 严重度：P2
- 位置：`index.vue:2167-2203`（onExportJson/onImportJson）；`useLowcodeDocument.ts:1728-1748`（loadFromJson）
- 触发条件：运营粘贴跨环境草稿 JSON 导入；导入文档的 pageKey 与当前已注册路由冲突。
- 实际后果：
  - 导出 Blob 下载；导入经 `loadFromJson` 的 `validateLowcodePageSchema` 门禁，坏 JSON/类型错误拒绝且保留对话框；dirty 状态下先确认放弃修改。
  - `loadFromJson` 同样 `history=[]`、`future=[]`（`1739-1743`），导入结果不可撤销。
  - 导入文档自带 pageKey/路由；面板不二次校验该标识是否在当前 `pageRoutes` 注册，冲突留到 `persistDraft` 的"页面标识未注册/409"分支暴露。
- 证据：`index.spec.ts:2012` 导入非法 JSON 拒绝 + 合法载入；`useLowcodeDocument.ts:1739-1741` 历史清空。
- 修复建议：导入后对文档 pageKey 跑一次路由注册校验，未注册即就地告警并给"更换标识"入口；把导入作为历史初始步或在确认文案注明"不可撤销"。
- 工作量：0.5d
- 置信度：已核实

---

## 4. 问题清单与 S04/S06 交接线索

1. 样式"面板可见 ≠ 端上生效"：本片矩阵（§2）已给出 59 组件白名单分布；端上是否消费各键、是否落包裹层（基线 L68-69 按钮案例），由 S04 渲染器逐组件核对，S06 校验白名单复核。
2. 23 个受限组件的锁定行在面板上可见但不可编辑；若运行时实际消费了白名单外键（反向漂移），归 S06 契约校验发现。
3. 批量样式异构选区 kind 错配线索（S02-04）待 S04 确认是否存在同键异 kind 实例。
4. 画布内命中测试、吸附、缩放锚点、最小尺寸、容器内拖拽手感：本片只看到消息落库（`resize`/`absolute-move`/`move`），实现细节在 S03/S04。
5. 模板与 pageKey/路由一致性：`validateLowcodeTemplates` 四重自检在契约侧；编辑器应用模板/导入草稿时的二次校验缺口见 S02-08/S02-17。

## 5. 本片测试覆盖矩阵（代码路径 × 用例）

| 路径 | 覆盖用例 | 本片观察到的缺口 |
| --- | --- | --- |
| 面板派生（分组/搜索/白名单/锁定/默认值） | `panel.spec.ts` 25 | 受限组件与 FULL 混合分组无快照用例 |
| 注册表标签/描述本地化基准 | `registry-labels.spec.ts` 3、`registry-descs.spec.ts` 2 | 仅钉 zh-CN 基准，其他三语言无对等断言 |
| 右键菜单能力位/定位 | `context-menu.spec.ts` 15 | 无键盘唤起/焦点导航用例 |
| 回退画布结构/点选/拖放 | `fallback-canvas.spec.ts` 15 | 回退画布无缩放/尺寸控件（设计如此） |
| 间距/尺寸配置器 | `SizeInput.spec.ts` 2 | 单位非法值、四角独立键回包形状用例少 |
| 用户组件模板存取 | `user-templates.spec.ts` 7 | 跨设备/孤儿键清理无在用例 |
| 多选/对齐/分布/微调/批量删复制 | `selection.spec.ts` 19 | 宽高缺失对齐、越界分布、负 span 未覆盖（S02-03） |
| 编辑器集成（快捷键/草稿/冲突/模板/绑定/树/批量样式/回退探测） | `index.spec.ts` 90、`index.deep.spec.ts` 3 | 无 300 节点长树性能用例；无只读态用例 |
| 文档核心（增删改/历史/绑定/序列化） | `useLowcodeDocument.spec.ts` 76 | — |
| 预览通道/消息守卫 | `preview-sync.spec.ts` 4、`preview-message-guard.spec.ts` 5 | 属 S03 深化 |
| 修订 diff | `diff.spec.ts` 8 | — |

## 6. 本片未能验证的部分

1. **大尺寸树/画布真实性能**：300+ 节点全展开的 DOM 节点数、重渲染帧率、内存占用未在浏览器实测；本片只核实了无虚拟滚动与多轮全量遍历的结构（S02-05）。
2. **iframe 画布内交互细节**：命中测试热区、吸附、缩放锚点、最小尺寸约束、容器内拖拽边界，运行在 `/editor-preview-v3` 预览端，本片未深入（S03/S04 边界）。
3. **暗色/色弱对比度与字号可读性**：11–12px 辅助文本、二级色文本在暗色主题下的对比度数值未用工具实测；仅静态看到令牌变量链。
4. **四语言译文质量**：只核验键存在性与数量平衡（1378 叶子键/语言），未核对翻译准确性、术语一致性与插值漏译。
5. **运行时样式真实消费**：面板白名单与端上渲染落点是否一致（包裹层 vs 本体），属 S04/S06；本片矩阵"端上消费"列留空待核。
6. **生产构建产物体积**：templates.ts 166.2 KB 源码、registry 93.6 KB 源码的实际 gzip/chunk 归属未跑 `pnpm build` 实测；是否被拆包需 S12 构建核对。
7. **只读/鉴权模式需求**：产品是否要求按角色只读、后端是否下发只读标志，本片未对照需求与 S05 鉴权结论。
8. **真机 H5/小程序所见即所得**：预览 iframe 与端上在数据、外壳、字体、安全区上的一致性，本片不做判断（S03 已列专项）。

## 7. 本片验收标准（改完怎么算好）

1. **面板一致性**：新增一条自动化断言——任一组件在面板出现的每个启用样式键，都在其 `styleSchema.properties` 白名单内；锁定行仅用于白名单外 spec 键（现有 panel.spec 思路扩展到全量 59 manifest）。
2. **几何边界**：对齐/分布用例补齐：未设宽高节点的 right/bottom 对齐、越界右/上界钳制、span ≤0 的分布禁用；`selection.spec.ts` 全绿。
3. **大树性能**：补 300 节点 fixture，断言可见 DOM 行数 ≤ 可视区阈值（虚拟列表落地后），或记录当前渲染时长基线并设上限；`selectedAncestorIds` 父链查找改 Map O(1)。
4. **i18n 门禁覆盖 admin**：`check-i18n-keys.mjs`（或对称脚本）扫描 `apps/admin/src/v2`，本片 335 个静态键 + 动态键在四语言可解析；遗留 placeholder/中文占位清零。
5. **键盘可达**：树行/菜单/浮层具备 role、tabindex、Enter/Space 激活、焦点迁入/归还；补一条键盘走查用例（Tab 可到达树首行 → Enter 选中 → 菜单键唤起右键菜单）。
6. **模板与导入可撤销/有守卫**：模板应用与 JSON 导入在有 dirty/待恢复草稿时弹确认；历史清空行为在 UI 文案明示；模板 chunk 拆分方案在构建产物中可验证。
7. **状态完备**：只读态（如产品确认需要）、保存中 loading、持久化保存失败提示、草稿加载失败整页错误卡四态有对应用例或显式降级说明。

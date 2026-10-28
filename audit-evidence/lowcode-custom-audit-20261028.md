# 低代码编辑器自定义能力深度审查报告

- 日期：2026-10-28
- 范围：`apps/admin/src/v2/views/page-editor-v3/`（编辑器）+ `apps/mini-program/src/v2/lowcode/render/`（渲染）+ `packages/api-contract/src/lowcode/`（契约）
- 方法：逐文件读源码核验（面板派生 / 校验分派 / 样式归一 / 编辑器拖拽接线），非文档推断
- 用户初心：**每个页面都能高度自定义——按钮 / 圆角 / 边角 / 拖拽 / 距前一行间隔 / 后面空行 / 间距 / 字体**

---

## 一、总体结论

样式通道是「单一出处」架构：`style-spec.ts` 键池 → `page-schema-v3.ts` 按 kind 校验 →
`component-registry.ts` 每组件 styleSchema 白名单 → 编辑器面板按白名单渲染控件 →
`normalize-style.ts` 统一归一为 CSS → `LowcodeNode` 根节点 `rootStyle` 包裹层内联应用。
另有双通道守护（`render-consumption.spec.ts`：注册表声明的每个 style 键必须在 normalize
源码里出现 `style.${key}`，否则判"假能力"当场红）。

**结论：架构健康、面板无"有 prop 无控件"缺口；缺口全部集中在 style-spec 键池本身——
用户点名的四向间距、四角圆角、字体族/字距/行高在协议层就不存在，属于"协议级缺口"。**

---

## 二、六维逐项核验（诉求 × 现状 × 缺口）

### 维度 1：组件间距 / 留白（距前一行间隔、后面空行、四向 margin、组件间 gap）

| 项 | 现状 | 判定 |
|---|---|---|
| margin（简写） | `style.margin = {value, unit}` 一体四向同值，normalize → CSS `margin` 简写 | 有 |
| padding（简写） | 同上 | 有 |
| **距前一行间隔（marginTop）** | **协议无此键**——四边只能同值，无法"上 24、下 0" | **缺** |
| **后面空行（marginBottom）** | **协议无此键** | **缺** |
| 左/右外边距独立 | 协议无 marginTop/Right/Bottom/Left | **缺** |
| 内边距四向独立 | 协议无 paddingTop/Right/Bottom/Left | **缺** |
| 组件间 gap | 仅布局族 stack/row/grid 的 `props.gap`（布局组件自身 props，非节点级 style） | 部分 |
| Spacer 占位组件 | `lowcode-spacer` 已实现（styleAllowing height/width/margin/left/top） | 有 |
| SizeInput 四边 UI | `si__sides` 四格输入**全部同绑一个 value**（组件注释明说"四边同绑"），属可视化示意 | 装饰性 |

**证据**：`style-spec.ts` 仅 `padding`/`margin` 两枚 length 键；`normalize-style.ts:61-62` 直接简写；
`SizeInput.vue:189-191` 四边回包同一个 `{value, unit}`。

**补齐**：新增 `marginTop/marginRight/marginBottom/marginLeft` + `paddingTop/paddingRight/paddingBottom/paddingLeft`
共 8 枚 length 键（与 padding/margin 同形 `{value, unit}`，同校验器）。

### 维度 2：圆角 / 边角（每组件 radius、每角独立圆角、按钮/卡片/输入框/图片覆盖）

| 项 | 现状 | 判定 |
|---|---|---|
| borderRadius 单值 | 0~200 rpx，统一层归一 → `border-radius` | 有 |
| **四角独立（tl/tr/br/bl）** | **协议无此键**；SizeInput `si__corners` 四格同样同绑一个值（注释："协议没有 4 个槽位，写不出发不出去的四角各异值"） | **缺** |
| 按钮 pill 圆角 | `.lowcode-button` CSS 写死 `var(--feige-radius-full)`；节点 style borderRadius 只落在**包裹层**，pill 本身不变 | **假能力** |
| 图片圆角 | `LowcodeImage :radius="styleNumProp('borderRadius')"` 真透传 | 有（单值） |
| 输入框圆角 | props.radius ?? style.borderRadius 双通道 | 有（单值） |
| 卡片/容器 | 统一层包裹层 radius | 有（单值） |

**补齐**：新增 `borderTopLeftRadius/borderTopRightRadius/borderBottomLeftRadius/borderBottomRightRadius`
4 枚 number 键（0~200）；并把 button 的 node style borderRadius 接入 pill inline override（消灭按钮假能力）。

### 维度 3：字体自定义（fontFamily、letterSpacing、lineHeight）

| 项 | 现状 | 判定 |
|---|---|---|
| 字号 fontSize | 统一层 calc(Nrpx × var(--feige-font-scale,1))，跟随全局字体缩放 | 有 |
| 字重 fontWeight | normal/bold 枚举，FontControls 分段控件 | 有 |
| 文字色 color / 对齐 textAlign | 有（FontControls 对齐三档） | 有 |
| **lineHeight** | **渲染端已读**：`LowcodeNode.vue:29` rich-text `styleNumProp('lineHeight')`、`:396` post-card 同读；但 **style-spec 无此键 → 发布校验 rejectUnknownFields 判 STYLE_INVALID** | **假能力（协议层被拒）** |
| **letterSpacing 字间距** | 协议/渲染均无 | **缺** |
| **fontFamily 字体族** | 协议/渲染/控件均无 | **缺** |

**补齐**：新增 `lineHeight`（number 0.8~3，无单位倍数）、`letterSpacing`（number -10~40 rpx）、
`fontFamily`（styleValue 受限字符串，单字体族名）3 键。

### 维度 4：拖拽能力（节点排序 / 调大小 / 画布选中移动）

| 拖拽场景 | 现状 | 证据 |
|---|---|---|
| 节点树序拖拽排序 | ✅ 已实现：壳层 dragstart/dragover/drop → preview move 消息 → `moveNodeTo`（等价位置/子树守卫在文档核心） | `LowcodeNode.vue:766-794`、`index.vue:1757-1764`、`useLowcodeDocument.ts:790` |
| 素材库拖入画布 | ✅ 已实现：insert 消息 → `addNode`（支持落入容器末尾/锚点前） | `index.vue:1766-1775` |
| 拖拽调整大小 | ✅ 已实现：右下角手柄 → shell-resize → `style.width/height`（px 字符串过消息守卫） | `LowcodeNode.vue:709-750`、`index.vue:1777-1783` |
| 自由坐标移动 | ✅ 已实现：absolute 容器内整节点按住即拖 → `style.left/top`（3.2） | `LowcodeNode.vue:656-707`、`index.vue:1785-1790` |
| 画布点选/高亮 | ✅ 已实现：shell-tap → selectNode，选中态 class | `index.vue:1750-1756` |
| 拖拽调间距/圆角 | ❌ 不存在 | 面板数值输入已覆盖且更精确——**评估不补**（避免引入手感/对齐吸附复杂度，记录为有意决策） |

**结论：拖拽五场景全绿，无需补齐；未触碰 useLowcodeDocument 状态模型。**

### 维度 5：按钮 / 交互组件自定义覆盖

| 项 | LowcodeButton | LowcodeFormButton |
|---|---|---|
| 文字 | props.label ✅ | props.label ✅ |
| 尺寸 | props.size 三档（small/medium/large）✅ | props.height + fontSize ✅ |
| 配色 | props.tone 四语义（primary/secondary/ghost/danger）+ node style 文字色 inline ✅ | props.bgColor/textColor ✅ |
| 圆角 | ❌ pill 写死 full；node borderRadius 只在包裹层（**假能力**） | props.radius ✅ |
| 字重/字号/对齐 | node style inline override ✅ | props + node style 双通道 ✅ |
| 图标 | ❌ 无 icon prop（页面底栏按钮族有 icon，通用 button 没有） | 无 |
| 间距 | node style margin/padding ✅（包裹层） | node style margin ✅ |

**补齐**：button 接收 node style borderRadius → pill inline `border-radius`（真生效）。
通用 button 加 icon prop 涉及 propsSchema/契约/组件三层且低频次——记录为后续项，本轮不做。

### 维度 6：属性面板完整性（"有 prop 但面板没有控件"缺口）

- 面板派生架构：`styleFieldDescriptors = 注册表白名单 ∩ style-spec`，`lockedStyleDescriptors`
  把"协议有但本组件不开放的键"渲染成**禁用行**（`index.vue:881-889`）——面板层不会悄悄少控件。
- props 侧：`render-consumption.spec.ts` 矩阵守护"注册表每个顶层 prop 都被 LowcodeNode 消费或数据绑定注入"，
  假能力当场红。
- **结论：面板架构无缺口；"面板没控件"的全部根源 = style-spec 键池缺键（即维度 1/2/3 的协议级缺口）。**

---

## 三、补齐清单（本轮实施）

| # | 键 | kind | 值域 | 落点 |
|---|---|---|---|---|
| 1 | marginTop / marginRight / marginBottom / marginLeft | length {value,unit} | rpx/px/percent | style-spec + openapi + normalize(margin-*) + 编辑器单格间距控件 |
| 2 | paddingTop / paddingRight / paddingBottom / paddingLeft | length {value,unit} | 同上 | 同上 |
| 3 | borderTopLeftRadius / borderTopRightRadius / borderBottomLeftRadius / borderBottomRightRadius | number | 0~200 rpx | style-spec + openapi + normalize(border-*-radius) + 编辑器单角控件 |
| 4 | lineHeight | number | 0.8~3（无单位倍数） | style-spec + openapi + normalize(line-height)（同时消灭 rich-text/post-card 假能力） |
| 5 | letterSpacing | number | -10~40 rpx | style-spec + openapi + normalize(letter-spacing) |
| 6 | fontFamily | styleValue | 受限字符串 | style-spec + openapi + normalize(font-family)（面板走文本框） |

配套：
- `component-registry.ts`：STYLE_FIELD_KEYS 同步追加；BASIC_STYLE（FULL_STYLE）自动覆盖 ~30 个组件；
  刻意精简白名单的组件（icon/divider/spacer/form-input 等 14 处 styleAllowing）凡已开放 `margin` 者，
  追加 `marginTop/marginBottom`（兑现"每个组件都能设距前一行/后面空行"）。
- `LowcodeButton.vue`：新增 radius prop，node style borderRadius → pill inline（消灭按钮圆角假能力）。
- `SizeInput.vue`：spacing/radius 模式新增 `side`/`corner` 单值模式（断开联动时的每向/每角独立输入）。
- `index.vue`：per-side length / per-corner radius 控件分支；其余 kind（number/text）自动复用既有分支。
- 同步更新硬编码探针：`page-schema-v3.spec.ts:524`（openapi 键清单）、`:650`（length 键清单）、`:687`（styleValue 键清单）。

## 四、兼容性纪律

- 全部新键 optional；`LowcodeStyle.additionalProperties:false` 白名单**追加不删除**——
  已配置页面（不含新键）校验/渲染零变化、零回退。
- 不引入新 kind（复用 number/length/styleValue 三类现有校验分派），checkStyle 零分支改动。
- 旧 `margin`/`padding` 简写与新 per-side 键共存时：normalize 先写简写、后写 per-side，CSS 级联 per-side 胜出，语义与 Web 一致。

---

## 五、实施与验证结果（同日落地）

### 改动清单（全部 V2 目录内）

| 层 | 文件 | 改动 |
|---|---|---|
| 契约 | `packages/api-contract/src/lowcode/style-spec.ts` | 键池 17 → 32：+8 单向间距、+4 四角圆角、+lineHeight/letterSpacing/fontFamily |
| 契约 | `packages/api-contract/src/lowcode/component-registry.ts` | STYLE_FIELD_KEYS 同步 32 键；14 处已开放 `margin` 的精简白名单 manifest（icon/divider/spacer/form-input/form-button/address-picker/badge 等）追加 marginTop/marginBottom |
| 契约 | `packages/api-contract/openapi.yaml` | LowcodeStyle properties 同步 15 枚新键（additionalProperties 仍 false） |
| 契约 | `packages/api-contract/generated/typescript/schema.d.ts` | `pnpm api:generate` 重生成（api:check 通过） |
| 渲染 | `apps/mini-program/src/v2/lowcode/render/normalize-style.ts` | 15 键全量注入 CSS（margin-*/padding-*、border-*-radius、line-height、letter-spacing、font-family） |
| 渲染 | `components/LowcodeButton.vue` + `LowcodeNode.vue` | 新增 radius prop：节点 style.borderRadius → pill 行内圆角（消灭按钮圆角假能力） |
| 编辑器 | `page-editor-v3/SizeInput.vue` | spacing/radius 模式新增 `side`/`corner` props：单向/单角独立输入，回包形状不变 |
| 编辑器 | `page-editor-v3/index.vue` | per-side length / per-corner radius 控件分支 + sideOfKey/cornerOfKey 映射 |
| 测试 | `normalize-style.spec.ts` | +4 组"改配置真生效"断言（四向间距/简写覆盖/四角圆角/字体三键） |
| 测试 | `components/LowcodeButton.spec.ts`（新建） | +4 断言（override 生效、radius 真生效、缺省回退） |
| 探针 | `page-schema-v3.spec.ts` / `component-registry.spec.ts` / `panel.spec.ts` | 硬编码键清单同步更新 |

### 验证结果

- **小程序低代码全量**：27 文件 / 310 测试全绿（含 render-consumption 假能力守护：32 枚 style 键全部被 normalize 消费）
- **编辑器 page-editor-v3 全量**：12 文件 / 249 测试全绿
- **契约包**：本域（component-registry / page-schema-v3 表驱动探针）全绿；`pnpm api:check` 生成物同步通过
- **type-check**：api-contract / admin / mini-program 三包全绿
- **V2 门禁**：assert-v2-only、check-schema-catalog 通过（静默即过）
- **既有页面兼容**：新键 optional + 白名单追加不删除，旧页面配置零回退
- **遗留红（非本域）**：contract.spec.ts（4）/ generated-sync.spec.ts（2）失败于 errand-order 路由表与生成物漂移——
  系并行 agent（后端域）在飞的 openapi.yaml 工作，与本次 lowcode 改动无关，未触碰。


# S06 样式 / 主题 / Design Token 切片

> 切片范围：`packages/api-contract/src/lowcode/style-spec.ts`（41 键）、`theme-registry.ts`（7 套主题）；小程序渲染层 `render/normalize-style.ts`、`region-style.ts`、`theme.ts`、`tokens.ts`、`LowcodeNode.vue` 中 rootStyle/样式合并段；管理后台 `views/page-skin/`（`index.vue`、`token-groups.ts`、`page-catalog.ts`）与 `page-editor-v3` 的 `ColorPicker.vue / SizeInput.vue / FontControls.vue`（只看取值语义，控件交互归 S02）。基线报告 `2026-11-27-lowcode-editor-review.md` 只对照/推翻，不复述。

## 摘要块

- 切片：S06 样式 / 主题 / Design Token
- 结论一句话：41 键契约、双端校验与 token 解析链路完整（normalize 14 + render-engine 17 共 31 用例全绿，主题/编辑器/端侧共用同一份契约注册表），但**"声明 41 项 ≠ 组件吃到 41 项"**：59 个组件共声明约 1649 个样式键位实例，模板 prop 通道直透本体的仅 115 个（≈7.0%），23 个组件模板通道零直透（其中 card/tabs/collapse/load-more/状态类另走 layoutTitleStyle 标题计算属性）；暗色主题只落地根容器背景/文字，组件默认 CSS 变量不跟随；两套皮肤体系（低代码主题 token × 原生页 PageSkinTokens）并存且键名不互通。
- 发现计数：P0 × 0，P1 × 3，P2 × 14；其中新发现 15 条，实质修正旧结论 2 条（F01 深化旧 P0-1、F12 修正旧 P2-6）。
- Top3 必须修的：
  1. **S06-F01 包裹层落点泛化（旧 P0-1 不止 button）**：盒模型/背景/边框/阴影/透明度对多数 FULL_STYLE 组件都落到匿名 `.lowcode-node` 包裹层，按钮本体只吃 5 键；需逐组件补透传或收窄白名单。
  2. **S06-F03 暗夜主题半套生效**：`theme-campus-night-v1` 只把 `background/text` 写到根内联，卡片/输入/按钮默认仍读浅色 `var(--feige-*)`，且不切换 `html.dark`；主题 11 枚 token 覆盖不到组件实际消费的 ~40 枚 CSS 变量。
  3. **S06-F04 TS/Java 双校验器 boxShadow 字符集漂移**：TS `BOX_SHADOW_RE` 允许 `( ) , #`，Java `STYLE_VALUE` 只允许字母数字空格 `.%_-`；`rgba(0,0,0,0.08)` 一类阴影 TS 过、发布预检 400，属于"编辑器能存、发布被拒"的最难排查类型。
- 跨片线索：面板"声明键 vs 实际消费"的上游展示在 S01/S02；组件本体死 props/死样式透传与 S04/S05 交叉；双校验器漂移与 S11 契约对账、S12 门禁相关；主题 CSS 变量与 design-tokens 深/浅档位在 shared 层。

## 0. 自检表（对照 SPEC §3 深度硬指标）

| 硬指标 | 本片达成 |
| --- | --- |
| 发现数 ≥ 15 | 17 条（F01–F17） |
| 新发现/实质修正 ≥ 8 | 15 条新发现 + 2 条实质修正（F01 深化旧 P0-1；F12 修正旧 P2-6 的字号下限并补对比度硬证据） |
| 可执行证据 ≥ 5 | E1 测试子集实跑 31 passed；E2 Node 扫描脚本生成 58 组件 × 键位落点矩阵（JSON + MD）；E3 主题解析 + 对比度脚本；E4 正则/注入字符集取证脚本；E5 契约校验器逐分支静态核对；E6 两套皮肤体系 import/契约 grep 对账 |
| 矩阵 ≥ 1 | 矩阵 A：组件 × 样式键 × 落点；矩阵 B：7 主题 × 11 token 暗色覆盖；矩阵 C：低代码主题 token × PageSkinTokens 同源对照 |
| 未能验证一节 | 见 §8 |
| 验收标准一节 | 见 §9 |

## 1. 审查方法与取证

### 1.1 阅读入口

- 契约：`packages/api-contract/src/lowcode/style-spec.ts:55-104`（41 键 kind/值域/枚举）、`theme-registry.ts:28-178`（11 token × 7 主题）、`page-schema-v3.ts:371-449`（checkStyle 分派）、`component-registry.ts:203-227,1471-1524`（styleSchema 白名单与交叉校验）。
- 运行时：`render/normalize-style.ts:28-137`、`render/node-view.ts:76-83`、`render/region-style.ts:13-22`、`render/tokens.ts:18-26`、`render/theme.ts:8-19`、`render/LowcodeNode.vue`（模板透传 19-105/342-356/796-805；rootStyle 977-980；访问器 1257-1266；标题样式 1405-1433）。
- 后台：`apps/admin/src/v2/views/page-skin/{index.vue,token-groups.ts,page-catalog.ts}`、`apps/admin/src/v2/views/page-editor-v3/{ColorPicker.vue,SizeInput.vue,FontControls.vue,panel.ts:243-271}`。
- 服务端：`server-v2/.../lowcode/LowcodeSchemaPrecheck.java:622-656`。

### 1.2 可执行证据

**E1 测试子集实跑**（`apps/mini-program/` 下）：

```
npx vitest run src/v2/lowcode/render/normalize-style.spec.ts \
  src/v2/lowcode/render/__tests__/render-engine.spec.ts
→ Test Files 2 passed；Tests 31 passed (31)（normalize-style 14 / render-engine 17）
```

**E2 消费矩阵扫描**（临时脚本在 agent 工作目录，未写入仓库）：解析 `style-spec.ts` 键集、`component-registry.ts` 每个 manifest 的 styleSchema（FULL_STYLE/BASIC_STYLE 或显式子集）、`LowcodeNode.vue` 模板各 `v-else-if="type === ..."` 块内 `styleNumProp/styleStrProp/nodeStyleColor` 引用。输出：58/59 manifest 解析成功（`status-pill` 块格式未被正则命中，手工补录）；36 个 FULL_STYLE、23 个子集；声明键位实例 1645（手工补 status-pill 4 后 ≈1649）；本体直透 113（补 status-pill 2 后 115），占比 ≈7.0%；本体零消费组件 23 个。

**E3 主题/对比度脚本**：解析 7 套主题 token 完整性（每套 11/11，缺名 0），并按 WCAG 相对亮度公式算 text/secondary/tertiary 对 background/surface 的对比度（结果见 F12）。

**E4 注入字符集取证**：对 `COLOR_RE / STYLE_STRING_RE / BOX_SHADOW_RE` 跑载荷集（`;background:red`、`url(x.png)`、`expression(alert(1))`、`</style>`、`rgb(1,2,3)`、`#fff;`、`0 4rpx 12rpx rgba(...)`、`auto`、`50%`、`200rpx`、空串），结果见 §5。

**E5 校验分支核对**：逐条读 `checkStyle`（number/styleValue/length/color/enum/pattern）与 Java `checkStyle/checkStyleValue/checkLengthValue`，差异见 F04/F08/F15。

**E6 同源对账**：grep 编辑器与端侧对 `theme-registry` 的 import、page-skin 本地表与 OpenAPI `PageSkinTokens` 的键名集合，见矩阵 C。

## 2. 41 键 → CSS 属性映射完整表（问题 1）

归一化出口：`normalizeLowcodeStyle` → `Record<string,string>`，经 `node-view.ts:76-83` 挂到 `view.style`，再由 `LowcodeNode.vue:977-980` `rootStyle` 绑到外层 `.lowcode-node`。

单位基准：**数字一律 rpx**；length `unit=percent` → `%`，`rpx/px` 原样保留（不做 px→rpx 折算）；styleValue 字符串原样放行（字符集由校验器管）；`fontSize` 额外包 `calc(Nrpx * var(--feige-font-scale, 1))`；`lineHeight` 输出无单位倍数。

| 键 | kind | 校验要点（TS 校验器） | normalize 出口 CSS 属性 | 负值 | 百分比 | auto | 零值 | 小数 | 超大值 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| width | styleValue | 数字有限 / 受限串 `[A-Za-z0-9 .%_-]{1,40}` | `width`：数字→`Nrpx`；串→原样；token:xxx 解析 | 串可含 `-` | 串 `50%` 过 | `auto` 串过 | — | 串保留 | 串无数字上限 |
| height | styleValue | 同上 | `height` | 同上 | 同上 | 同上 | — | 同上 | 同上 |
| left | styleValue | 同上；出现即 `position:absolute`（normalize:64-68） | `left` + `position` | 同上 | 同上 | 不支持 | — | 同上 | 同上 |
| top | styleValue | 同上 | `top` + `position` | 同上 | 同上 | 不支持 | — | 同上 | 同上 |
| padding | length | `{value 有限, unit∈rpx/px/percent}` | `padding`：percent→`%`，否则 `{value}{unit}` | **校验不拦负值** | 支持 | — | 0 输出 `0rpx/0px/0%` | value 允许小数 | **无上限** |
| margin | length | 同上 | `margin` | 同上 | 支持 | — | 0 | 允许 | 无上限 |
| marginTop/Right/Bottom/Left | length | 同上 | `margin-top/right/bottom/left`（简写之后逐向覆盖） | 同上 | 支持 | — | 0 | 允许 | 无上限 |
| paddingTop/Right/Bottom/Left | length | 同上 | `padding-top/right/bottom/left` | 同上 | 支持 | — | 0 | 允许 | 无上限 |
| backgroundColor | color | `#RGB/#RRGGBB/#RRGGBBAA` 或 `token:xxx` | `background` | — | — | — | — | — | — |
| color | color | 同上 | `color` | — | — | — | — | — | — |
| borderColor | color | 同上 | 仅在 `borderWidth>0` 时并入 `border` 简写；否则只写 `border-color` | — | — | — | — | — | — |
| fontSize | number | 8–96 有限数 | `font-size: calc(Nrpx * var(--feige-font-scale,1))` | min 8 拦负 | — | — | — | 允许小数 | max 96 拦 |
| fontWeight | enum | `normal/bold` | `font-weight` 原样串 | — | — | — | — | — | — |
| textAlign | enum | `left/center/right` | `text-align` 原样 | — | — | — | — | — | — |
| lineHeight | number | 0.8–3，step 0.1 | `line-height` **无单位倍数**（normalize:95，非 rpx） | min 0.8 | — | — | — | 允许 | max 3 拦 |
| letterSpacing | number | -10–40 | `letter-spacing: Nrpx` | 允许 -10 | — | — | — | 允许 | max 40 拦 |
| fontFamily | styleValue | 受限串（无引号/逗号） | `font-family` 原样 | — | — | — | — | — | 40 字符上限 |
| borderRadius | number | 0–200 | `border-radius: Nrpx` | min 0 | — | — | 0→`0rpx` | 允许 | max 200 拦 |
| 四角独立半径 | number | 0–200 | `border-{tl/tr/bl/br}-radius`，逐角覆盖简写 | min 0 | — | — | 0 | 允许 | max 200 拦 |
| borderWidth | number | 0–20 | `0` 跳过边框；>0 并入 `border` 简写 | min 0 | — | — | 0 不写边框 | 允许 | max 20 拦 |
| borderStyle | enum | `solid/dashed/dotted` | 并入简写/单边边框；缺省 `solid`（normalize:105） | — | — | — | — | — | — |
| 四边独立宽度 | number | 0–20 | 0→`border-x-width:0` + `border-x-style:none`；>0 写 `border-x` 简写 | min 0 | — | — | 0 显式拆边 | 允许 | max 20 拦 |
| 四边独立颜色 | color | HEX 或 token | `border-x-color`；可回退主 `borderColor` | — | — | — | — | — | — |
| boxShadow | pattern | `^[A-Za-z0-9 ,.#()-]*$`（空串也过） | `box-shadow` 原样透传（normalize:135） | — | 正则不含 `%` | — | 空串可过 | — | 40 字符内未限 |
| opacity | number | 0–1，step 0.05 | `opacity` 字符串 | min 0 | — | — | 0 输出 | 允许 0.05 | max 1 拦 |
| overflow | enum | `visible/hidden` | `overflow` 原样 | — | — | — | — | — | — |

## 3. 无效值处理（问题 2）

分层结论：**合法性由两道 schema 闸（编辑器 TS 校验、发布 Java 预检）+ 端侧拉取复核（`runtime-page-store.ts:84-92`）把关；normalize 本身不做二次合法性校验，只做形状分派与 token 解析。**

| 输入 | TS 校验器 | Java 预检 | 运行时 normalize（假设已过闸） |
| --- | --- | --- | --- |
| NaN / 非有限数 | number 键 `!Number.isFinite` → STYLE_INVALID（page-schema-v3.ts:417,375-386） | 仅 `isNumber()`，**未查 finite**（Java:647） | 不查 finite；若绕过闸口，数字分支会拼出 `NaNrpx`（normalize:35） |
| 空串 | color/enum/串键：正则或 enum 不含空 → 拒；styleValue `{1,40}` 拒空 | 串键正则 `{1,40}` 拒空 | color 空串：`colorToCss` 不拦截，结果对象留 `color: ''`（normalize:44-52）；串空串原样进结果 |
| 非法颜色（`red`/`rgb()`/`#12`） | COLOR_RE 不匹配 → STYLE_INVALID（:429-431） | 同 COLOR 正则（Java:42,638） | token 未解析/非 `token:` 前缀 → 原样回显；非法 HEX 由下游 CSS 丢弃 |
| 非法枚举（`bold` 外的 `500`、`justify`） | enum 白名单不含 → 拒（:434-438） | 同枚举集合（Java:639-642） | 原样输出；组件再按自身 props 过滤 |
| 未定义 token（`token:primary` 但主题缺该键） | 校验器不查 token 名是否存在于当前主题 | 不查 | 解析失败 → **丢弃该属性 + 产 issue**（tokens.ts:22-25；normalize 对应 issue 路径），不兜底色冒充 |
| 未知样式键 | `rejectUnknownFields(style, STYLE_FIELDS)` 拒；且 registry 交叉校验 `additionalProperties:false` → COMPONENT_STYLE_INVALID（component-registry.ts:130-143,1521-1524） | 同 STYLE_FIELDS 白名单（Java:630） | 不进入 41 分支，自然丢弃 |
| 长度结构错误（缺 unit/unit 非法） | checkLengthValue 拒（:371-382） | 同结构校验（Java:622-625） | `lengthToCss` 假定 `{value,unit}` 形状，缺字段会取到 `undefined`（`undefinedrpx`），靠上游闸口挡住 |

补充：`nodeStyleColor`（LowcodeNode.vue:1405-1409）与 normalize 的 token 解析同源；解析失败在组件 prop 通道静默返回 `undefined`，不上报 issue（区别于 wrapper 通道的 issue 上报）。

## 4. 主题解析顺序、覆盖关系与暗色矩阵（问题 3）

### 4.1 解析顺序

1. `use-lowcode-page.ts:127`：`resolveThemeTokens(deps.themeRef ?? page.themeRef)`；`theme-registry.ts:208-210`：查不到 ref **静默回落默认主题** `theme-campus-default-v1`（无 advisory）。
2. 节点显式样式优先于主题：节点 style 写死 HEX → 直接用；只有 `token:xxx` 引用才查主题表。内联样式 > CSS 变量继承。
3. 页面根背景/文字优先级（`pages/lowcode/index.vue:127-134`）：`pageMeta.pageBackground`（手填 HEX，HEX_COLOR_RE 不允许 token）> `theme.background` > CSS 兜底；正文色取 `theme.text`。
4. 主题表是契约唯一出处：编辑器下拉 `LOWCODE_THEME_DEFINITIONS`（editor index.vue:1349,1441）与端侧 `./theme` 转出（theme.ts:8-19）同源，无第二份拷贝。

### 4.2 七套主题 × 11 token 矩阵（E3 脚本取证，缺名 0）

| 主题 ref | 背景 | 正文 | 次正文 | 弱化正文 | 主色 | CTA | 边框 | 面 | 警告 | 成功 | 危险 | 暗色? |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| theme-campus-default-v1 | #f5f6fa | #1f2329 | #909399 | #c0c4cc | #1677ff | #1677ff | #d9d9d9 | #ffffff | #d48806 | #52c41a | #ff4d4f | 否 |
| theme-campus-ocean-v1 | #eef4fb | #1a2b3c | #7b8794 | #a7b2be | #0f5ea8 | #0f5ea8 | #d0d7de | #ffffff | #d48806 | #2f9e44 | #e03131 | 否 |
| theme-campus-vitality-v1 | #fff7e6 | #262626 | #8c8c8c | #c4b4a0 | #fa8c16 | #fa8c16 | #f0d9b5 | #ffffff | #d48806 | #52c41a | #ff4d4f | 否 |
| theme-campus-forest-v1 | #f2f9ef | #1f2b1a | #7d8c7a | #b3c0ae | #237804 | #237804 | #d9e6d2 | #ffffff | #d48806 | #52c41a | #cf1322 | 否 |
| theme-campus-night-v1 | #14161c | #e6e8ee | #8b93a7 | #5f6673 | #4c8dff | #4c8dff | #3a4252 | #1f2530 | #e6a23c | #49aa19 | #ff6b6b | **是（唯一）** |
| theme-campus-minimal-v1 | #f9fafb | #1f2937 | #9ca3af | #c6ccd6 | #4b5563 | #4b5563 | #e5e7eb | #ffffff | #b45309 | #15803d | #b91c1c | 否 |
| theme-campus-feige-v1 | #fdf6ef | #3a2e26 | #9a8d84 | #c8b8aa | #f25d27 | #f25d27 | #f0dfd0 | #ffffff | #d48806 | #2f9e44 | #e03131 | 否 |

### 4.3 暗色缺口（详见 F03）

- 11 枚主题 token 之外，组件实际消费的 CSS 变量（`--feige-surface-muted / --feige-primary-soft / --feige-success-bg / --feige-warning-bg / --feige-danger-bg / --feige-field-bg / --feige-radius-* / --feige-card-pad / --feige-btn-*` 等，见 design-tokens.scss 与各组件 `<style>`）**不在主题表内**，主题换不了这些面。
- 选中暗夜主题不切换 `html.dark` 档位（grep 低代码目录无 `dark/night/classList` 联动；`shared/theme.ts` 的暗色模式是另一套应用级开关）。
- 主题 `surface` 只在节点显式写 `token:surface` 时才解析；组件卡面默认 `var(--feige-surface)`，跟随 page-skin/design-tokens，不跟随主题。

## 5. 注入面与 normalize 覆盖（问题 5）

### 5.1 拼接方式

- 所有样式经 `normalizeLowcodeStyle` 产出**固定键名的对象**（CSS 属性名在代码里写死，键不可被 schema 控制），再 `:style="rootStyle"` 绑定；值是字符串拼接。组件 prop 通道同理（`nodeStyleColor/numProp/strProp` 取值后写进组件自身 style 对象）。
- 全仓库低代码渲染层无 `v-html`/`eval`/`<style>` 字符串注入（与基线安全结论一致，本片未发现新的模板拼接样式表路径）。

### 5.2 载荷取证（E4）

| 载荷 | COLOR_RE | STYLE_STRING_RE | BOX_SHADOW_RE |
| --- | --- | --- | --- |
| `;background:red` | 拒 | 拒 | 拒 |
| `url(x.png)` | 拒 | 拒 | **过** |
| `expression(alert(1))` | 拒 | 拒 | **过** |
| `</style>` | 拒 | 拒 | 拒 |
| `100%;width:0` | 拒 | 拒 | 拒 |
| `rgb(1,2,3)` | 拒 | 拒 | **过** |
| `#fff;` | 拒 | 拒 | 拒 |
| `0 4rpx 12rpx rgba(0,0,0,0.08)` | 拒 | 拒 | **过** |
| `auto` | 拒 | 过 | 过 |
| `50%` | 拒 | 过 | 拒（无 `%`） |
| `200rpx` | 拒 | 过 | 过 |
| 空串 | 拒 | 拒 | **过** |

结论：声明分隔符 `;`、样式闭合 `</style>`、冒号在两道受限串里都被拦；boxShadow 正则偏宽（见 F09）。当前 weapp/H5 下 `url()/expression()` 不构成脚本执行面，但字符集与契约提示文案不符，属纵深缺口。

### 5.3 入口覆盖

- 节点 style：唯一归一入口 `node-view.ts:76`，所有组件走同一 `normalizeLowcodeStyle`；`rootStyle`（LowcodeNode.vue:977-980）即该结果。
- region style：`region-style.ts:13-22` 只管 flex 方向/gap/列数，无自由表单值；gap 走 LengthValue 换算。
- 布局内联样式：`childrenLayoutStyle`（LowcodeNode.vue:933-945）写 gap/align-items/justify-content/flex-wrap/grid-template-columns；`align/justify` 未命中映射表时**原始串兜底透传**（F11）。
- 未发现绕过 normalize 的第二条节点样式拼接路径。

## 6. 盒模型与包裹层落点矩阵（问题 6）

### 6.1 落点判定口径

- **本体**：样式键经 `styleNumProp/styleStrProp/nodeStyleColor` 透传到组件 prop，并在组件自身 `overrideStyle/xxxStyle` 行内样式中消费（已逐组件源码核对代表项）。
- **包裹**：键经 normalize 落到外层匿名 `.lowcode-node`（该层无基础 CSS 规则，仅 flex 子项覆盖，LowcodeNode.vue:1503-1509）。
- **无效/死路**：白名单声明了，但组件本体不消费、包裹层语义也接不住（如 button 的背景色被本体 `var(--feige-cta)` 盖住）。

### 6.2 矩阵 A：代表组件 × 样式键 × 落点（E2 扫描 + 源码复核）

| 组件 | 声明 | 本体直透键（已核对出口） | 包裹层承接 | 重点无效/错位 |
| --- | --- | --- | --- | --- |
| button | FULL_STYLE 41 | fontSize, fontWeight, color, textAlign, borderRadius（LowcodeNode.vue:59-63；LowcodeButton.vue:48-52） | width/height/padding/margin/背景/边框/阴影/opacity/overflow/字距/行高/字体族/四边边框 | **backgroundColor/borderWidth/borderColor/width/height 落包裹层**；primary/danger 本体背景 var 盖住包裹底色（旧 P0-1 确认，见 F01） |
| form-button | 子集 7 | backgroundColor, color, borderRadius, height, fontSize, fontWeight, borderColor, borderWidth（LowcodeFormButton.vue:35-47） | margin/left/top/width（本体 width:100% 填包裹） | 与 button 能力集不对齐（F01 对照项） |
| text | FULL_STYLE 41 | 无直透 prop（LowcodeNode.vue:19-24） | 全部；font-size/color/font-weight/text-align/line-height/letter-spacing/font-family 经包裹层**继承**到 `<text>`（CSS 继承语义，未真机核验 weapp 继承） | 盒模型键（padding/margin/背景/边框/圆角/宽高）落包裹 |
| rich-text | FULL_STYLE 41 | fontSize, lineHeight, color, textAlign（:28-31） | 其余键落包裹 | — |
| image | FULL_STYLE 41 | borderRadius（LowcodeImage.vue:45） | width/height 控制包裹盒（本体 100%×100%，:83-86）；背景/边框/圆角外的键落包裹 | 包裹无显式高度时图片高度基准见 F13 |
| icon | 子集 7 | fontSize（被借作 size，:45） | color/margin/opacity/left/top | 白名单未声明 fontSize，运行时却读（F02/F16） |
| badge | 子集 7 | fontSize（LowcodeBadge.vue:16-18） | margin/left/top；**borderRadius 已声明但本体不消费**，落包裹 | 圆角假能力 |
| divider | 子集 7 | color, borderWidth（:70-71，props 通道为主） | margin/left/top/opacity | 运行时读的 color/borderWidth 不在白名单（F02）；白名单 backgroundColor 本体不用 |
| form-input | 子集 10 | backgroundColor, borderRadius, color, height, fontSize, borderColor, borderWidth, borderStyle, textAlign（:83-91） | margin/padding/left/top/width | 白名单键与运行时回退键不一致（F02） |
| card / stack / row / grid / tabs / collapse | FULL_STYLE（内联布局分支） | 仅标题文字样式走 layoutTitleStyle（fontSize/color/fontWeight，:1414-1424） | 节点盒模型/背景/边框/圆角全落包裹 | 卡片本体面/边框来自 `.lowcode-layout` 固定 var，节点 backgroundColor 落在包裹层 |
| data-card | FULL_STYLE 41 | **无**（LowcodeDataCard.vue 全固定 var 样式，:23-26） | 全部落包裹 | 41 项声明对本体零消费的典型 |
| data-list | FULL_STYLE 41 | fontSize, color, fontWeight（标题/描述/价格/状态分项） | 其余落包裹 | — |
| post-card / order-card / user-card / product-info / 各业务列表卡 | FULL_STYLE 41 | fontSize, color（部分 +lineHeight/fontWeight） | 其余落包裹 | 卡片背景/边框/圆角不由节点 style 控制 |
| page-header | FULL_STYLE 41 | color, fontSize, backgroundColor, height（:345-352） | 其余落包裹 | — |
| page-footer | FULL_STYLE 41 | backgroundColor（:360） | 其余落包裹 | — |
| stats-row | FULL_STYLE 41 | fontSize, color, fontWeight（值/标签分项） | 其余落包裹 | — |
| price-tag | 子集 7 | fontSize, color, fontWeight | margin/left/top | — |
| topic-chip | 子集 4 | fontSize, color | margin/left/top | — |
| status-pill | 子集 4（margin/opacity/left/top） | 运行时回退读 fontSize, color（:802-803） | 白名单键落包裹 | 回退键不在白名单（F02） |
| spacer / notice-bar / empty-state / loading-state / error-state / load-more / activity-entry / activity-countdown / signup-entry / product-gallery / product-purchase-entry / login-gate / native-order-status / container / operation-slot | FULL_STYLE 或子集 | 模板 prop 通道零直透（E2 zeroBound 23 项）；load-more/状态类另走 `layoutTitleStyle` 标题通道 | 盒模型/背景/边框全部落包裹或不参与视觉 | 面板可见的样式项对这些组件基本不产生本体效果 |

### 6.3 总量口径（问题 9）

- 注册表 59 个 manifest：36 个 `BASIC_STYLE/FULL_STYLE`（=41 键全开），23 个显式子集。
- 声明键位实例 ≈1649；模板 prop 通道直透本体的键位实例 ≈115，**本体直透占比 ≈7.0%**；其余 93% 经包裹层归一化输出（其中文字类键可经 CSS 继承到达文本子节点，盒模型/背景/边框类键落在匿名包裹层；card/tabs/collapse/load-more/状态类标题另经 `layoutTitleStyle` 计算属性消费 fontSize/color/fontWeight，未计入 115）。
- 注意：`propsSchema` 通道另有一批视觉键（bgColor/textColor/radius/height…）由 props 供给、style 作回退，不计入上面的 style 直透比例；两条通道在 F02 存在白名单错位。

## 7. 继承与布局（问题 7）

- **宽度百分比**：包裹层是 region flex 列容器的子项，`width: 50%` 相对 region 内容宽度；region 宽度 100%（region-style.ts 默认列方向）。
- **高度百分比**：region/父链高度为 auto（未见固定高度规则），`height: 50%` 的解析基准高度不确定；H5 CSS 下 auto 父级的百分比高度按 auto 处理，weapp 表现未真机验证（§8）。
- **margin 折叠**：region 与容器均为 flex 布局（region-style.ts:21；container 分支），flex item 之间不发生块级 margin 折叠；逐向 margin 按 flex 间距生效。
- **flex 容器内表现**：横向容器子项受 `.lowcode-node` flex 规则约束（:1503 `flex:1 1 0; min-width:0`）；绝对定位子项 `flex:none`（:1506）。
- **溢出裁切**：`overflow` 枚举写到包裹层；组件内部文本截断由各组件自身 `clamp/ellipsis` 处理，包裹层 overflow 不替代组件内裁切。
- **自由坐标**：`left/top` 任一出现即给包裹层 `position:absolute`（normalize:68），相对最近 absolute 容器。

## 8. 可访问性（问题 8，修正旧 P2-6）

### 8.1 字号下限（修正基线数字）

- 基线 P2-6 写"字号可设到 12rpx"；**实测契约下限是 8rpx**（style-spec.ts:76 `minimum: 8`）。8rpx 在 750rpx 设计宽 / 375pt 屏 ≈ 4px 物理字高，低于常规可读下限；propsSchema 内部分组件字号下限更高（如 status-pill 18、page-header 12），但 style 通道 8rpx 可写入。
- SizeInput 控件按 spec `minimum/maximum` 钳制（SizeInput.vue:210-219），不另设可读下限。

### 8.2 对比度硬证据（E3，WCAG 相对亮度公式，未做真机取色）

| 主题 | 正文/底 | 次正文/底 | 弱化正文/底 | 次正文/卡面 | 弱化正文/卡面 |
| --- | --- | --- | --- | --- | --- |
| default | 14.61 | 2.85 | 1.62 | 3.08 | 1.75 |
| ocean | 13.04 | 3.31 | 1.94 | 3.66 | 2.15 |
| vitality | 14.20 | 3.15 | 1.90 | 3.36 | 2.02 |
| forest | 13.80 | 3.31 | 1.77 | 3.56 | 1.90 |
| night | 14.76 | 5.88 | 3.13 | 5.00 | 2.66 |
| minimal | 14.05 | 2.43 | 1.54 | 2.54 | 1.61 |
| feige | 12.26 | 3.01 | 1.80 | 3.22 | 1.93 |

- 正文色全部 ≥12:1，达标；**次正文 2.43–3.31、弱化正文 1.54–2.15（浅色主题）与 2.66–3.13（night 卡面）普遍低于 WCAG AA 正文 4.5:1**；night 弱化正文在卡面上仅 2.66:1。
- 契约/编辑器/服务端**均无对比度校验**（grep 无 contrast/ratio 门禁）；无色弱（色觉障碍）配色替代；暗色下弱化正文对比最弱。
- 语义色（warning/success/danger）与底色的对比未纳入主题表校验。

## 9. 发现清单

### P1

#### S06-F01 包裹层落点泛化：旧 P0-1 不止 button，23 个组件模板通道零直透
- 严重度：P1
- 位置：`LowcodeNode.vue:53-66`（button 透传）、`render/components/LowcodeButton.vue:46-54`（本体只吃 5 键）、`component-registry.ts:674`（button = BASIC_STYLE 41 全开）；E2 扫描模板通道 zeroBound 23 项。
- 触发条件：运营在面板为 button / data-card / 各业务卡片 / 布局组件配置背景、边框、宽高、内距、阴影、透明度。
- 实际后果：盒模型与背景/边框/阴影写到匿名 `.lowcode-node` 包裹层；button 本体 tone 背景 var 盖住包裹底色，出现"整行色带 + 中间小胶囊"；宽高改的是包裹尺寸，本体尺寸不变。data-card 等组件模板通道对本体零消费（card/tabs/collapse/load-more/状态类另有 `layoutTitleStyle` 计算属性消费标题字号/颜色/字重，见 :1414-1436；盒模型与背景键仍落包裹层）。对照：form-button 背景/边框/高度/字号真落到本体（LowcodeFormButton.vue:35-47），两个按钮能力集不对齐，运营无从判断。
- 证据：E2 扫描 JSON（full 36 / subset 23 / 本体直透 115 / zeroBound 23）；`LowcodeButton.vue:63-102` 背景来自 tone class；`LowcodeDataCard.vue:23-26` 全固定 var。
- 修复建议：二选一——(a) 把盒模型/背景/边框/宽高显式透传给对应组件本体；(b) 把各组件 styleSchema 收窄到真实消费键，并在面板区分"本体样式 / 容器样式"。优先先做 button 与 FULL_STYLE 卡片族；两个按钮组件能力集对齐。
- 工作量：3d（逐组件补透传或收窄白名单 + 回归用例）
- 置信度：已核实（落点由模板绑定 + 组件源码双向核对；真机视觉错位未截图，见 §8）

#### S06-F03 暗夜主题半套生效：只改根容器，组件默认变量不跟随、不切暗色档
- 严重度：P1
- 位置：`pages/lowcode/index.vue:117-134`（只写 root background/text）；`theme-registry.ts:128-140`（night 11 token）；组件 `<style>` 固定 `var(--feige-surface/field-bg/...)`（如 LowcodeDataCard.vue:23、LowcodeButton.vue:85-101）。
- 触发条件：页面 `themeRef = theme-campus-night-v1`，子节点未逐个显式设色。
- 实际后果：根底变暗、根文字变亮，但卡片/输入框/按钮默认仍取浅色 `--feige-*`；页面出现深底上的浅色卡、深色字混排；主题表 11 token 不含 surface-muted/primary-soft/语义 bg/圆角/输入底面等组件实际消费变量，运营选"夜间浏览"得不到完整暗色界面。未切换应用级 `html.dark`（`shared/theme.ts` 暗色档未与 themeRef 联动）。
- 证据：grep 低代码目录无 night/dark classList 联动；index.vue 注释 123-125 明确"只改根容器、不覆盖全局变量"是当前取舍；design-tokens.scss:189-229 深色变量需 html.dark 档位才生效。
- 修复建议：中期方案二选一——(a) 主题解析时把主题 token 写入页面作用域 CSS 变量（含 surface/边框/语义色映射到组件消费的 var 名），并在 night 主题下挂暗色档；(b) 收窄主题承诺，面板标注"仅根背景/文字随主题"。补一套暗色快照对比用例。
- 工作量：3d
- 置信度：已核实（代码路径可证）；真机暗色混排观感未截图（§8）

#### S06-F04 TS/Java 双校验器 boxShadow 字符集漂移，可致"编辑器能存、发布被拒"
- 严重度：P1
- 位置：TS `page-schema-v3.ts:77` `BOX_SHADOW_RE = /^[A-Za-z0-9 ,.#()-]*$/`；Java `LowcodeSchemaPrecheck.java:81` `STYLE_VALUE = ^[a-zA-Z0-9 .%_-]{1,40}$`，boxShadow 经 `Java:635-636` 走 checkStyleValue。
- 触发条件：schema 的 `boxShadow` 写 `0 4rpx 12rpx rgba(0,0,0,0.08)`（TS 校验与 normalize 用例 :118-121 认可）。
- 实际后果：TS 侧（编辑器/端侧复核）判合法，Java 发布预检遇 `( ) ,` 不在字符集 → 400 拒绝发布；两侧规则无自动对账用例钉住 boxShadow 这一条目。反向漂移：TS 允许的空串/括号在 Java 也可能不同步。
- 证据：E4 载荷 `0 4rpx 12rpx rgba(0,0,0,0.08)` TS BOX_SHADOW 过；Java 正则不含 `(`,`)`,`,`。基线 P1-7 已指出双实现风险，本片定位到具体漂移字段。
- 修复建议：把 boxShadow 字符集抽成契约单一事实（OpenAPI pattern 或共享 JSON Schema），Java/TS 同读；或 Java 侧为 boxShadow 单设与 TS 同形正则，并加双实现对账快照用例。
- 工作量：1d
- 置信度：已核实（两侧正则文本逐字核对；未在 staging 实跑一次发布 400）

### P2

#### S06-F02 注册表 styleSchema 白名单与运行时 style 回退键错位（含死回退路径）
- 严重度：P2
- 位置：divider 白名单 `component-registry.ts:432` vs 运行时 `LowcodeNode.vue:70-71`（读 style.color/borderWidth）；status-pill 白名单 `:1418` vs `:802-803`（读 style.fontSize/color）；form-button 白名单 `:624`（7 键）vs `:97-104`（回退读 8 键）；form-input 白名单 `:461` vs `:83-91`；icon 白名单 `:417` 不含 fontSize vs `:45`。
- 触发条件：模板/JSON 给上述组件写入运行时回退读取、但不在白名单的 style 键。
- 实际后果：registry 交叉校验 `additionalProperties:false` 会以 COMPONENT_STYLE_INVALID 阻断（component-registry.ts:130-143,1521-1524），合法 schema 根本带不进这些键；运行时对应 `?? styleNumProp(...)` 回退成为不可达死代码。反之白名单里部分键（divider backgroundColor/badge borderRadius）组件本体不消费，落包裹层。
- 证据：E2 扫描逐组件 declared vs bound 对照；registry 校验分支源码。
- 修复建议：以运行时实际读取键为准校正各 manifest styleSchema；同时删除不可达回退或补齐白名单；加一条门禁：styleSchema 键集 ⊇ 运行时 style 回退读取键集（反向：本体不消费的键标注为容器样式）。
- 工作量：1d
- 置信度：已核实

#### S06-F05 两套皮肤体系并存，键名不互通且无映射对账
- 严重度：P2
- 位置：低代码主题 `theme-registry.ts:28-31`（kebab，11 键，token:xxx 内联）；原生页皮肤 OpenAPI `PageSkinTokens`（openapi.yaml:17937-17985，camelCase 48 键，写 `--feige-*` CSS 变量）；端侧 `shared/page-skin.ts:22-45,79-91`；后台 `page-skin/token-groups.ts:25-123`、`page-catalog.ts:29`（低代码宿主也按 query.pageKey 配皮肤）。
- 触发条件：同一低代码页既被 page-skin 按 pageKey 配了皮肤，schema 又选了 themeRef；或运营在两套后台分别改色。
- 实际后果：组件默认 `var(--feige-*)` 跟随 page-skin/design-tokens；主题 token 只在节点显式 `token:xxx` 引用时生效。两套键名仅 7 个语义同名（primary/text/warning/success/danger/border/surface/cta），命名不同（skin `textSecondary` ↔ theme `text-secondary`；skin `bg` ↔ theme `background`；skin 有 btn/card/field 系列，theme 无）。低代码宿主同时被两条通道覆盖，内联样式优先于 CSS 变量，叠加顺序无文档说明。
- 证据：E6 import grep（page-skin 不引用 theme-registry；editor 直接引 theme-registry）；矩阵 C。
- 修复建议：在文档/面板说明两条通道的优先级与覆盖范围；中期收敛 token 命名（或在契约层加一张映射表 + 对账门禁 `check-ui-tokens.mjs` 扩展覆盖）。
- 工作量：1d（文档）/ 3d（收敛映射）
- 置信度：已核实

#### S06-F06 fontWeight 枚举在布局标题路径被静默丢弃
- 严重度：P2
- 位置：`LowcodeNode.vue:1410-1413` `nodeStyleWeight` 只认 400–900 有限数字；`style-spec.ts:77` 枚举仅 `normal/bold`；消费点 `:1421`（collapse/tabs/card/state/load-more 标题）。
- 触发条件：布局类组件节点 style 设 `fontWeight: 'bold'`。
- 实际后果：`parseFloat('bold') = NaN` → 返回 undefined → 标题回落默认 600（`:1425`），运营设的加粗不生效，无 render-issue 上报。button 通道（`:60` 直传 styleStrProp）则保留原串，两条通道对同一枚举口径不一致。
- 证据：函数源码逐行核对；枚举值来自 style-spec。
- 修复建议：`nodeStyleWeight` 增加枚举映射 `normal→400 / bold→700`，与按钮通道统一；丢弃时上抛 style-token issue。
- 工作量：0.5d
- 置信度：已核实

#### S06-F07 normalize 层缺纵深校验：不查 finite/空串/形状，全靠上游闸口
- 严重度：P2
- 位置：`normalize-style.ts:35`（数字直拼 rpx）、`:44-52`（颜色不剔空串）、`:28-31`（长度假定对象形状）。
- 触发条件：schema 因任何路径绕过 TS/Java 校验进入端侧（历史草稿、直改库、未来新入口）。
- 实际后果：NaN 拼成 `NaNrpx`；空串颜色留下空声明；长度对象缺字段拼成 `undefinedrpx`。当前三道闸（编辑器、Java 预检、端侧拉取复核 runtime-page-store.ts:84-92）挡住正常路径，故不定 P1。
- 证据：normalize 分支源码核对；校验器 finite 检查在 page-schema-v3.ts:375,386。
- 修复建议：normalize 出口前补 `Number.isFinite`、空串剔除、长度形状兜底；token 解析失败已丢弃（好范例），其余值对齐同一降级口径。
- 工作量：0.5d
- 置信度：已核实（绕过闸口的实际攻击路径未验证，§8）

#### S06-F08 长度值（padding/margin）无符号、上限与量级约束
- 严重度：P2
- 位置：`page-schema-v3.ts:371-382`（只查 finite + unit）；`normalize-style.ts:69-80` 原样拼。
- 触发条件：length `{value: -40, unit: 'rpx'}` 或 `{value: 999999, unit: 'rpx'}`。
- 实际后果：负边距/内边距、超大间距通过校验并上屏，可造成布局溢出/元素挤出可视区；样式串通道同理无数字上限。
- 证据：checkLengthValue 分支无 min/max；lengthToCss 无钳制。
- 修复建议：length value 补 0–2000 量级与非负约束（letterSpacing 例外允许负）；或 normalize 出口钳制。
- 工作量：0.5d
- 置信度：已核实

#### S06-F09 boxShadow 正则过宽：放行 url()/expression()/rgb()，且与提示文案不符
- 严重度：P2
- 位置：`page-schema-v3.ts:77` `BOX_SHADOW_RE`；`normalize-style.ts:135` 原样透传；spec 提示文案 `style-spec.ts:102` 称"只允许字母/数字/空格与 . % _ -"。
- 触发条件：boxShadow 写入 `url(x.png)`、`expression(alert(1))`、`rgb(1,2,3)`。
- 实际后果：E4 取证三者均过正则；当前无 `;`/`</style>` 不能脱出单条声明，weapp/H5 现代内联样式下 url/expression 不构成脚本执行；但字符集比契约提示宽，留下未来样式表通道被滥用的口子。空串也被 `*` 放行。
- 证据：E4 载荷表（§5.2）。
- 修复建议：收紧为阴影合法字符集（数字、字母、空格、`.`,`,`,`#`,`%`,`-`，去掉 `(` `)` 或仅允许 rgba() 形态白名单）；同步修正 spec hint 文案；空串按未设置处理。
- 工作量：0.5d
- 置信度：已核实（执行面未验证，§8）

#### S06-F10 编辑器颜色面板无法产出 `token:xxx` 主题引用
- 严重度：P2
- 位置：`ColorPicker.vue:77,92-98`（HEX_RE 只认 HEX，normalizeHex 拒收 token）；面板绑定 `index.vue:860-864`；主题 token 仅模板/JSON 带出。
- 触发条件：运营想在面板把某文字/背景绑到主题 `token:primary` 以便换肤联动。
- 实际后果：面板只能选 HEX；已存在的 token 引用可回显（displayHex 显示 token 串）但不可从色板改选；主题联动配色在编辑面不可编排，降低主题体系可用性。
- 证据：ColorPicker 源码；themeSwatches 只展示当前主题色板（index.vue:1450-1456），不写入节点。
- 修复建议：颜色控件增加"主题 token"分组（取自 LOWCODE_THEME_TOKEN_NAMES），输出 `token:xxx`。
- 工作量：1d
- 置信度：已核实

#### S06-F11 布局对齐/justify 未命中枚举时原始串兜底透传
- 严重度：P2
- 位置：`LowcodeNode.vue:937` `STACK_ALIGN_TO_CSS[align] ?? align`、`:940` `ROW_JUSTIFY_TO_CSS[justify] ?? justify`。
- 触发条件：props.align/justify 传入非枚举值且未被 propsSchema 校验拦住。
- 实际后果：未映射字符串直接写进 `align-items/justify-content`，非法值由 CSS 忽略；渲染层无白名单兜底，依赖上游枚举校验。
- 证据：模板/计算属性源码。
- 修复建议：未命中映射时丢弃该属性（或回退默认），不原样透传。
- 工作量：0.5d
- 置信度：已核实

#### S06-F12 对比度无门禁，主题默认次/弱化文字低于 AA（修正旧 P2-6）
- 严重度：P2
- 位置：`theme-registry.ts:56-176`；校验器无 contrast 规则（grep 无命中）；字号下限 `style-spec.ts:76` = 8。
- 触发条件：使用任一浅色主题（次/弱化文字）或 night 卡面弱化文字；字号取 8rpx。
- 实际后果：见 §8.2 表：浅色主题次正文 2.43–3.31、弱化 1.54–2.15；night 弱化/卡面 2.66–3.13，均低于 AA 4.5:1；8rpx ≈ 4px 字高。基线 P2-6 的"12rpx"更正为 8rpx；旧结论"无对比度校验"成立，本片补了量化证据。
- 证据：E3 对比度脚本输出（§8.2）。
- 修复建议：主题表增加次/弱化文字对比度下限校验（≥4.5:1 正文 / ≥3:1 大字）；style fontSize 下限提到 12rpx；面板对低对比组合给出告警。
- 工作量：1d
- 置信度：已核实（静态亮度计算；真机字体渲染对比度未测，§8）

#### S06-F13 百分比高度基准不确定：auto 父级下 height:50% 可能塌缩
- 严重度：P2
- 位置：`normalize-style.ts:61-62`；region/容器无固定高度规则（region-style.ts、LowcodeNode.vue 布局段）。
- 触发条件：节点 `height: {value:50, unit:'percent'}`，父链高度 auto。
- 实际后果：按 CSS 规范，auto 高度父级的百分比高度解析为 auto；端上表现可能是高度塌缩或按内容撑开，与运营"半高"预期不符。宽度百分比基准明确（region 宽）。
- 证据：CSS 继承/百分比规则静态推导；weapp 实测未做（§8）。
- 修复建议：文档明确"百分比高度仅在固定高度容器内有效"；或运行时对 auto 父级的百分比高度给告警 issue。
- 工作量：0.5d
- 置信度：未验证（需真机/H5 渲染确认）

#### S06-F14 page-skin 预览缺省值是黑白占位，与注释声称的 design-tokens 真实值不符
- 严重度：P2
- 位置：`token-groups.ts:6-8`（注释称"缺省值取 design-tokens 浅/深两档真实值"）vs `:30-35` 等实际 light/dark 全为 `#000000/#ffffff`。
- 触发条件：后台皮肤面板在某 token 未覆盖时展示预览基线。
- 实际后果：预览色块与端上 design-tokens 真实浅/深值漂移，运营据黑白占位判断配色会失真。
- 证据：token-groups 逐行核对。
- 修复建议：回填真实缺省值，或修正注释并把占位语义写明；门禁比对 design-tokens.scss 缺省值。
- 工作量：0.5d
- 置信度：已核实

#### S06-F15 Java 预检数字键未复算 finite/min/max，与 TS 范围约束不对齐
- 严重度：P2
- 位置：`LowcodeSchemaPrecheck.java:643-648`（仅 `isNumber()`）；TS `page-schema-v3.ts:417`（finite + min + max）；Java 长度 `:623`（未查 finite）。
- 触发条件：数字键传 NaN（JSON 不支持，实际多为超范围/负数值由其他入口写入）或长度非有限值。
- 实际后果：两侧范围/有限性约束不对称；TS 拦的越界值若由 Java 单通道放行，运行时按裸值拼接。当前端侧拉取还有 TS 复核兜底。
- 证据：两段校验源码对照。
- 修复建议：Java 数字分支补 finite/min/max（与 style-spec 表同读一份值域）；纳入双实现对账用例。
- 工作量：1d
- 置信度：已核实

#### S06-F16 icon 借用 fontSize 样式键作尺寸，语义混用
- 严重度：P2
- 位置：`LowcodeNode.vue:45` `:size="numProp('size') || styleNumProp('fontSize')"`；icon 白名单 `component-registry.ts:417` 无 fontSize。
- 触发条件：运营在面板（若出现字号键）改 icon 大小。
- 实际后果：样式键"字号"实际控制图标尺寸；白名单与运行时通道错位（并入 F02 跟踪），面板标签语义误导。
- 证据：模板绑定 + 注册表白名单。
- 修复建议：为 icon 单设尺寸 style 键或明确复用语义；白名单补齐/面板标注。
- 工作量：0.5d
- 置信度：已核实

#### S06-F17 未登记 themeRef 静默回落默认主题，无 advisory
- 严重度：P2
- 位置：`theme-registry.ts:208-210`；形态校验 `page-schema-v3.ts:790-791`（只查 THEME_REF_RE 形状，不查是否在注册表内）。
- 触发条件：schema 引用已下线/拼错的主题 ref（导入旧 schema、手工 JSON）。
- 实际后果：端侧静默换默认主题，运营/排查方看不到"主题已失效"提示；registry 交叉校验不覆盖 themeRef 一致性。
- 证据：校验分支 + 解析函数源码。
- 修复建议：发布前/端侧解析时对未登记 ref 产出 advisory（非阻断），面板下拉之外的来源可见化。
- 工作量：0.5d
- 置信度：已核实

### 矩阵 C：低代码主题 token × PageSkinTokens 同源对照

| 维度 | 低代码主题（theme-registry） | 原生页皮肤（PageSkinTokens / token-groups） |
| --- | --- | --- |
| 契约出处 | `theme-registry.ts` 硬编码 7 套定义 | OpenAPI `PageSkinTokens`（openapi.yaml:17937-17985）+ 服务端白名单 |
| 键命名 | kebab 11 键（`text-secondary`、`background`、`text-tertiary`） | camelCase 48 键（`textSecondary`、`bg`、`textTertiary`…） |
| 生效方式 | `token:xxx` 内联解析 + 根容器背景/文字 | 写 `--feige-*` CSS 变量（page-meta / documentElement） |
| 持久化 | schema 快照内 themeRef | 服务端按 pageKey 全量替换 + 乐观锁，端上 10s 缓存 |
| 编辑器入口 | 页面主题下拉（editor index.vue:1441） | page-skin 后台分组面板 |
| 同名语义键 | primary, text, warning, success, danger, border, surface, cta | 同名 7 个；另有 btn/card/field/radius 系列 skin 独有；theme 的 background/text-secondary/text-tertiary 在 skin 侧改名 bg/textSecondary/textTertiary |
| 对账门禁 | 主题表自检（token 名齐全） | `check-ui-tokens.mjs` + 单测钉 skinCssVar 映射；**两套之间无跨表映射/对账** |

## 8. 本片未能验证的部分

1. **真机/H5 渲染观感**：button 包裹层错位、暗夜主题深浅混排、百分比高度塌缩、8rpx 可读性，均来自代码路径与 CSS 规则推导；未在微信开发者工具、真机或浏览器截图比对（基线 §9 同一边界）。
2. **绕过校验的注入面**：normalize 缺纵深校验的实际可达性，取决于是否存在绕过 TS/Java/端侧复核的 schema 写入路径；本片未发现该路径，未做恶意 schema 端侧注入实测。
3. **发布链路 400 实测**：F04 的 boxShadow 漂移未在 staging 跑一次真实发布预检；结论基于两侧正则文本对照。
4. **对比度真机取值**：F12 对比度为静态 HEX 亮度计算，未计字体渲染抗锯齿、屏宽、品牌图叠加背景；深色模式下语义色（warning/success/danger）对比未逐色核算。
5. **组件本体消费的逐行全覆盖**：E2 扫描覆盖 58/59 manifest 的模板绑定；少量业务组件内部 props 是否二次转 style 未逐个读源码（S05 复核业务卡片区）。
6. **page-skin 服务端白名单**：`PageSkinService.COLOR_TOKENS/LENGTH_TOKENS` 未逐枚核对，仅以 OpenAPI 与端侧 skinCssVar 为准。

## 9. 本片验收标准（改完怎么算好）

- [ ] 自动生成的"样式键 × 组件 × 落点"矩阵纳入门禁：每个在 styleSchema 声明的键，要么有本体透传链路（测试断言组件 style 收到），要么在面板明确标注"容器样式"；不存在白名单声明但两端都不消费的键。
- [ ] registry styleSchema 键集 ⊇ 运行时 style 回退读取键集（F02 门禁断言）；死回退路径清零。
- [ ] boxShadow 字符集 TS/Java 同一份契约定义，双实现对账快照用例通过；`url(/expression(/(` 被拒。
- [ ] 暗夜主题在快照用例中：卡面/输入/按钮底色与文字随主题档位切换，或面板明确标注主题可控范围；未登记 themeRef 产出可见 advisory。
- [ ] 主题表次/弱化文字对比度 ≥ 契约阈值（AA 4.5:1 / 大字 3:1），校验器或门禁可拦截低对比组合；fontSize 下限 ≥ 12rpx。
- [ ] normalize 出口补 finite/空串/形状兜底；长度值有量级与非负约束；未命中的 align/justify 不透传。
- [ ] 复跑证据子集：`npx vitest run src/v2/lowcode/render/normalize-style.spec.ts src/v2/lowcode/render/__tests__/render-engine.spec.ts` 全绿；`node scripts/v2/check-contract-sync.mjs`、`node scripts/v2/check-ui-tokens.mjs` 通过。

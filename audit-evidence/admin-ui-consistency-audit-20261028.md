# 管理后台 UI 细粒度一致性专项审查报告（admin V2）

- 日期：2026-10-28
- 范围：`apps/admin/src/styles/index.css`（设计令牌体系）+ `apps/admin/src/v2/views/` 全页面
- 用户点名：框大框小、输入框底色不一致（focus 态重点）
- 纪律：能收敛到全局令牌的收敛（改样式不改结构/逻辑）；不引入新视觉系统。

## 一、设计令牌现状（基线）

`src/styles/index.css` 已建立完整 `--feige-*` 令牌体系（品牌色/语义色/圆角/间距/阴影/暗色模式），并覆盖 Element Plus 令牌（`--el-color-primary`、`--el-border-radius-*`、`--el-fill-color-*`、字号、边框色）。

输入框全局处理（原 :390-403）：
- `.el-input__wrapper`：圆角 10px、`box-shadow: 0 0 0 1px var(--feige-border-color-strong)` 描边
- hover：`0 0 0 1px rgba(primary,0.30)` 靛蓝边
- focus：`0 0 0 1px primary, 0 0 0 3px rgba(primary,0.10)` 靛蓝边 + 3px 外光晕

## 二、发现与处置

### UI-1（用户点名主问题）：Select 未纳入全局输入框体系 —— 已修

**证据**：Element Plus 2.14.7（package.json）。查 `node_modules/element-plus/dist/index.css`：
- `.el-select` 渲染的是 `.el-select__wrapper`，**不是** `.el-input__wrapper`——全局输入框规则根本不命中它。
- EP 默认：hover = `.is-hovering:not(.is-focused)` 灰边（`--el-border-color-hover`）；focus = `.is-focused` 仅 `0 0 0 1px primary inset`，**无 3px 外光晕**。
- 结果：同一筛选栏里 `[el-select][el-select][el-input][按钮]`——hover 下拉框是灰边、输入框是靛蓝边；focus 下拉框只有 1px 实线、输入框有光晕。**这就是"框手感不一致/focus 态不一致"的根因**。
- 暗色下另有底色差：全局暗块给 `.el-input__wrapper` 底色 `rgba(255,255,255,0.05)`，select 走 EP 暗色 token `0.03`。

**修复**（`src/styles/index.css`，纯样式）：
- 新增 `.el-select__wrapper` 三态规则，与 input 同款描边（hover 靛蓝 30%、focus 1px 边 + 3px 光晕，inset 形式贴合 EP wrapper 模型）；圆角经 `--el-border-radius-base` 本就同源，未重复写死。
- 新增暗色对应块：同描边三态 + 同底色 `rgba(255,255,255,0.05)`。
- 未动 disabled/error 态（EP 既有语义保持）。

### UI-2：低代码编辑器品牌蓝漂移（#1677ff Ant 蓝 vs 品牌 #4f46e5 靛蓝）—— 已修

**证据**：`page-editor-v3/index.vue` 17 处 `#1677ff`（选区 outline、拖拽指示条、链接按钮、hover 色）+ 1 处 `#e8f1ff` 选区底色；同文件其余位置已用 `#4f46e5`/`var(--feige-primary)`——两套蓝并存。

**修复**：`#1677ff` → `var(--feige-primary)`（17 处）；选区底色 `#e8f1ff` → `var(--feige-primary-8)`。

### UI-3：nav-config 页整页 EP 旧色板（#409eff 旧蓝）—— 已修

**证据**：`nav-config/index.vue` 真实管理 UI 用 EP 2.x 遗留色：分组条 `#409eff`、序号徽章 `#409eff`、图标选中 `#409eff`+`#ecf5ff`、正文 `#303133`、提示 `#909399`、错误 `#f56c6c`、卡片边 `#e4e7ed`。

**修复**（仅真实管理 UI）：
- 分组条/序号徽章/图标选中边 → `var(--feige-primary)`；选中底 → `var(--feige-primary-5)`
- 正文 → `var(--feige-text-primary)`；提示 → `var(--feige-text-secondary)`；错误 → `var(--feige-danger)`
- 卡片边 → `var(--feige-border-color-strong)`；图标格文字 → `var(--feige-text-regular)`；hover/预览占位底 → `var(--el-fill-color-light)`

**保留（设计理由）**：手机壳 mock 色——边框 `#1f2329`、深色屏 `#141414`/`#1f2329`、屏内占位 `#c0c4cc`、通知红点 `#e5484d`、抬升栏 `#ffffff`。这些模拟的是小程序端真实手机环境，必须保持中性设备壳色，收敛到令牌反而失真。

### 其余扫描结论（无问题项）

- 页面级 el-input 内部覆盖全 v2 仅 1 处：编辑器 JSON 域 `.el-textarea__inner` 等宽字体（`page-editor-v3/index.vue:4311`）——功能域合理，保留。
- 按钮尺寸：行内操作按钮全 v2 统一 `size="small"`（160+ 处一致），工具栏按钮默认尺寸——刻意的两级密度，一致。
- 输入框尺寸：无全局 `el-config-provider :size`（App.vue 仅 locale/namespace），全部默认 32px；secondhand/settings 表格内 `size="small"` 与表格密度一致。**无"框大框小"页面级写死高度**。
- el-date-picker / el-input-number 内部走 `.el-input__wrapper`，自动继承全局样式。

## 三、未实施项与理由

1. **历史中性灰全量 sweep**（#909399/#303133/#ebeef5/#e5e7eb/#dcdfe6 等，散在 content-review/errand/page-release/orders/users 等 11 文件约 20 处）：均为 EP 遗留中性灰，与令牌视觉差 <5%，无品牌色漂移；逐文件替换需逐页视觉回归，收益不抵本轮风险。列入后续统一令牌 sweep 候选。
2. **`#20a05c` 成功绿**（page-release 发布态、编辑器 diff-add）：语义=成功/新增，对应 success 语义色而非品牌色；与 `--feige-success #10b981` 存在色差但属状态色体系内自定义，本轮不动。
3. 未引入任何新视觉系统；未改任何结构/逻辑/文案。

## 四、验证

- `pnpm --filter @feige/admin type-check`：通过（exit 0）。
- `npx vitest run src/v2/views/page-editor-v3 src/v2/views/nav-config src/v2/views/shared/style-order.spec.ts`：**15 文件 267 测试全过**（含 style-order 样式门禁 2 测试）。
- `node scripts/v2/assert-v2-only.mjs`：通过。
- `node scripts/v2/check-contract-sync.mjs`：通过。
- **视觉回归：未在浏览器实测**——CSS 级收敛，建议人工过一遍 orders/筛选栏 focus 态与 nav-config 页确认观感。

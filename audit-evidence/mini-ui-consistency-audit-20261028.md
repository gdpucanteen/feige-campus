# 小程序 V2 UI 细粒度一致性审查报告

- 日期：2026-10-28
- 范围：`apps/mini-program/src/v2/`
- 基准令牌：`shared/design-tokens.scss`（`--feige-*` 色板/字号/间距/圆角/阴影 + `.feige-input/.feige-button` 组件类）
- 用户点名：输入框"框大框小、底色不一致"。

---

## 0. 基线结论

扫描全部 `.vue` 页面后确认：**令牌体系本身完整，但 `.feige-input` 组件类零调用**（仅 `.feige-textarea` 在 feed/详情复用），每个页面自写输入框，由此产生了 4 种高度、3 种底色、2 种圆角的"同一组件"。用户点名问题属实，本轮已收敛。

---

## 1. 输入框家族扫描表（令牌基准 = `.feige-input`：高 84rpx / padding 0 28rpx / `--feige-surface-muted` 底 / 圆角 md / 字号 28rpx）

| 页面/类 | 原高度 | 原底色 | 原圆角 | 原字号 | 处置 |
|---|---|---|---|---|---|
| rider-onboarding `&__input` | 84 | muted | md | 28 | ✅ 本就合令牌，不动 |
| errand-order `&__input` | 80 | muted | **full** | **27** | ✅ 收敛 84/md/28 |
| secondhand-order `&__input` | 80 | **白底+1rpx 描边** | md | **27** | ✅ 收敛 muted/去描边/84/28 |
| wallet `&__topup-input` | 84 | muted | **full** | 28 | ✅ 收敛 md |
| dm-new `&__input` | **76** | muted | **full** | 28 | ✅ 收敛 84/md |
| content-detail `&__editor-input` | 80 | muted | md | 28 | ✅ 收敛 84 |
| wallet-withdraw `&__input` | 88 | 透明 | - | 48 粗体 | ⏸ 大金额语义位，保留 |
| auth/security/address-book/school-switch `&__input` | 80/min-80 | **透明下划线** | 0 | 28 | ⏸ 见 §3 设计理由 |
| publish/errand-publish/listing-publish `&__input` | 流式 | **透明无边框** | - | 30 | ⏸ Threads 创作 composer 口径，见 §3 |
| dm-list/search/secondhand-order 搜索框 | 76 | 容器胶囊 | - | 27-28 | ⏸ 搜索胶囊家族内部一致，保留 |

**用户点名问题对应修复**：
- "框大框小"：muted 表单族高度从 76/80/84 三种统一为 **84rpx**。
- "底色不一致"：secondhand-order 白底描边框 → muted 灰底；muted 族圆角 full/md 混杂 → 统一 **md**；全族字号统一 **28rpx**。

## 2. 跨页硬编码色收敛（令牌已有同义语义色）

| 位置 | 原值 | 收敛为 | 理由 |
|---|---|---|---|
| errand-order 星级 `&--on` | `#f5a623` | `var(--feige-gold)` | 令牌已有金色，手写 amber 不一致 |
| errand-order 评价按钮 `--on/--bad--on` | `#f0fdf4`/`#fef2f2` + 过期 fallback `#16a34a/#dc2626` | `var(--feige-success-bg/success)`、`danger-bg/danger` | 手写色与令牌 success `#059669` 并不相同；收敛后暗色模式自动正确 |
| feed / content-detail / profile / growth 管理黄条 | `#fef3c7`/`#92400e` | `var(--feige-warning-bg/warning)` | 四处手写同色靠注释"同色口径"维护，令牌化后自动同步；顺手修暗色模式白底 bug |
| profile 管理开关 `&--on` | `#f59e0b` | `var(--feige-warning)` | 与黄条同语义 |
| profile 受限卡拉黑态 | `#fee2e2`/`#b91c1c` | `var(--feige-danger-bg/danger)` | 同上 |

## 3. 明确不收敛项（设计理由）

1. **透明下划线输入族（auth / security / address-book / school-switch）**：四页内部口径完全一致（hairline 下划线 + 透明底 + 80rpx），属登录/设置页的 Threads 扁平表单语言，跨页自洽；翻转为灰底框等于重做登录页视觉，超出"改样式不改结构/逻辑"边界。
2. **透明 composer 输入族（publish / errand-publish / listing-publish）**：三页注释明确标注"Threads composer 口径"，创作场景要求与正文同排版、无框感，属刻意设计语言。
3. **搜索胶囊（dm-list / search / secondhand-order）**：76rpx 矮胶囊是搜索控件家族，三页一致，高于/矮于普通框是语义区分。
4. **WeChat 品牌绿 `#07c160`（auth 登录按钮）**：微信原生品牌色，不可替换。
5. **低代码渲染层调色板（Element 系 `#909399/#1677ff` 等）**：那是低代码预览渲染引擎按管理端配置还原的独立组件体系，不属于 C 端令牌管辖。
6. **`--feige-price/--feige-badge` 内的 `#ef4444`**：价格红/交易角标红，语义色设计如此。

## 4. 本轮修改清单（9 文件，全部仅样式层）

| 文件 | 改动 |
|---|---|
| `pages-trade/errand-order/index.vue` | `&__input` 80/full/27 → 84/md/28；星级 `#f5a623`→gold；评价按钮手写绿/红 → success/danger 令牌 |
| `pages-trade/secondhand-order/index.vue` | `&__input` 白底描边/80/27 → muted/84/md/28 |
| `pages-trade/wallet/index.vue` | 充值输入框圆角 full → md |
| `pages-trade/dm-new/index.vue` | 输入框 76/full → 84/md |
| `pages/content-detail/index.vue` | composer 输入框 80 → 84；管理黄条 → warning 令牌 |
| `pages/feed/index.vue` | 管理黄条 → warning 令牌 |
| `pages/profile/index.vue` | 黄条/开关/受限卡手写琥珀红 → warning/danger 令牌 |
| `pages/growth/index.vue` | 等级徽章 → warning 令牌 |

（性能专项另改 `pages/chat/index.vue`、`pages-trade/secondhand-order/index.vue` 的脚本链，见 mini-performance-audit-20261028.md。）

## 5. 验证

- `vue-tsc --noEmit`：通过。
- 受影响页面单测 11 文件 407 tests 全过；页面级 SCSS 无测试断言（样式断言仅存在于低代码渲染组件 inline-style 测试，未触碰）。
- **未做**：视觉走查截图对比（无渲染环境）；以上为静态令牌对照结论。

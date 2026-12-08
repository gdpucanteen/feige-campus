# 小程序 i18n 剩余硬编码清单（R-12 结案 · 2026-10-22）

本文件是 **R-12 权威审计整改**的结案台账。统计口径：
「含中文的可展示源码行数」= 去掉注释（`<!-- -->`、`/* */`、整行 `//`、行尾 ` // …`）后
仍含中日韩汉字的行；`.vue` 分模板段 / 脚本段统计。

## R-12 结案结论：.vue 中文清零（仅 3 条协议/数据例外）

| 分项 | 第十批末 | 本轮（第十一批）末 | 结果 |
|---|---:|---:|---|
| **模板段（`.vue` `<template>`）** | 18 | **0** | ✅ 全部清零（头像首字回退已迁 key，zh 渲染逐字不变） |
| **脚本代码级（.vue script，去注释后）** | 384 | **3（全部登记例外）** | ✅ 其余 0；3 条为协议正则/数据值，非展示文案 |
| 脚本含注释行（信息性上限） | 517 | 25 = 22 注释行 + 3 例外 | ✅ 注释不计债 |
| 页面目录 `.ts` | 0 | 0 | ✅ 保持零债务 |
| 平台 `.config.ts` 静态标题 | 25 | 25 | ✅ **已结案（2026-11-14 UI 深度优化批次）**：50 页接入运行期 `usePageTitle()`，config 标题保留作首屏兜底，见下 |
| 非页面 `.ts` 内部报障 | 53 | 53 | 登记例外（见下） |

**语言包**：`packages/i18n/src/locales/<lang>/mini.json` 现 **1826 键 × 4 语言**
（zh 源 / en 人工（本轮批量新增，待母语审校打磨）/ zh-TW OpenCC / ja 英文占位），
其中 `mini.tpl.*` 1099 键、`mini.enums.data.*` 168 键；参数占位一致性由 `check-params` 门禁复核。

## 第十一批完成内容（清零）

- 新增 3 份翻译字典（auth/content/feed/publish/listing/security/rider 考试与条款等）共
  **≈417 条 untranslated 字面量**：script 整串替换 371 处、带 `${}` 模板串参数化 56 处、
  模板复杂混排/内嵌表达式特例 22 处；单字头像/地址首字回退（同/卖/匿/址）迁
  `mini.tpl.avatar-fallback*`（zh 原样、en 首字母）。
- 证据：mini 全量 **99 文件 / 1454 tests** 全绿，zh 输出逐字不变；`vue-tsc --noEmit` 0；
  `pnpm --filter @feige/i18n test` 8 项全 ✅。
- 过程中修复：自动替换引入的 `t` 局部遮蔽（errand-order `formatRelativeTime`）、
  `listing-publish` 语法破坏（回滚+复验，当前该页中文=0）。

## 登记例外清单（不可翻译/非展示文案）

1. **`apps/mini-program/src/v2/pages-trade/errand-order/index.vue`**
   - `/已关闭在线接单/.test(cause.message ?? '')`：协议正则，匹配服务端中文原话后映射到 i18n 文案；
     正则源必须保持中文，否则匹配失败。
   - `/剩余\s*(\d+)\s*次/.exec(...)`：同上，解析服务端"剩余 N 次"原话。
2. **`apps/mini-program/src/v2/pages-trade/listing-publish/index.vue`**
   - `const CATEGORY_PRESETS = ['教材教辅', …] as const`：中文分类是**数据值**（随商品提交/存储），
     不是展示文案；展示层另有 i18n key。
3. **`.config.ts` 25 个页面标题**：✅ **已结案（2026-11-14 UI 深度优化批次）**——新铺 `v2/shared/use-page-title.ts`
   （onMounted `setNavigationBarTitle` + `watch(locale)` 语言切换重设 + 卸载停 watch；weapp 走 wx API、
   H5 写 document.title），50 页接入（主包 21 + 分包 29；auth/chat/topic-feed/topics/search 五页 config
   已是编译期 t() 化先例不接）。config.ts 静态标题保留作首屏/无 JS 兜底；新增键复用既有命名空间 +
   `mini.*` 12 键四语言同步。证据：i18n 门禁 8 项全绿、mini 全量绿。
4. **非页面 `.ts` 内部报障/校验信息**（`services/api/*`、`lowcode/{data,runtime,render}`）：仅进日志/控制台/测试；
   维持第七批"保留中文排障原文"决策。`lowcode/action/action-executor.ts` 例外——它的 reject 消息会直接
   `platform.toast` 上屏，2026-11-27 已全部迁 `mini.lowcode.action.*`（25 键 × 四语 × 根聚合/分册两套）。
5. **注释**：口径明确不计债（含行尾 ` // 中文`）。
6. **语言名/端口等原生数据**：语言自称已迁 `mini.tpl.text/text-2/text-3`（zh 保持简体中文/繁體中文/日本語，
   en/tw/ja 用 English 名称）；商品分类等数据值保持原值，不进入 UI 文案迁移。

## 验收命令（门禁已闭环）

```bash
pnpm --filter @feige/mini-program exec vitest run          # 99 文件 / 1454 tests
pnpm --filter @feige/mini-program exec vue-tsc --noEmit
pnpm --filter @feige/i18n test                              # 8 项 i18n 门禁（1826 键，mini 全量覆盖）
```

`i18n.spec.ts` 收尾门禁（已加）：
- 模板段中文 **=0**；
- `.vue` 脚本去注释后中文**全部命中 3 条登记例外**（未登记即失败）；
- 脚本含注释原始行数 ≤30（防注释爆炸掩盖回归）；
- 参数化 key 四语言存在（`answer-placeholder`/`option-placeholder`/`remaining-time`/`payment-summary`）；
- 四语言 key 对齐/占位/参数门禁（i18n 8 项）+ 页面目录 `.ts` 零中文 + 未迁 `.vue` 零中文 + 迁移页旧文案不残留。

## 残余 backlog（不阻塞发布）

- **en-US 质量打磨**：本轮英文为工程人工翻译（按上下文逐条），建议母语审校走查长句/术语
  （尤其骑手协议、考试题、支付/仲裁文案）；ja-JP 仍为英文占位，待母语翻译。
- **3 条协议/数据例外**：若后端错误码协议化（不再回中文原话）或分类改为 code 值，可同步清除。
- ~~`.config.ts` 标题运行期化：25 页统一 `usePageTitle()`~~ ✅ 已结案（2026-11-14，50 页接入，见例外清单第 3 条）。

**结论：R-12 结构整改完成、`.vue` 中文清零、门禁闭环，按本台账结案。**

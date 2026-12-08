# 低代码修复交付说明与待决策项（2026-11-28）

本文件是 `2026-11-28-lowcode-deep-slice-review.md` 的配套交付件：只写"改了什么、证据在哪、还差谁拍板"，不重复审查正文。

## 1. 本次落地的 18 项

| # | 问题 | 主要改动文件 | 证据 |
| --- | --- | --- | --- |
| 1 | P1-1 数据投影丢点号路径 | `apps/mini-program/src/v2/lowcode/data/data-source-fetcher.ts`（+ spec） | 低代码 48 文件 / 468 通过 |
| 2 | P1-7 409 冲突只有"丢弃本地" | `apps/admin/.../page-editor-v3/index.vue`（+ `index.spec.ts`） | 编辑器 14 / 275 通过 |
| 3 | P2-6 自动保存单键覆盖 | 同上 | 同上 |
| 4 | P1-4 `boxShadow` TS/Java 分叉 | `packages/api-contract/src/lowcode/page-schema-v3.ts`、`server-v2/.../LowcodeSchemaPrecheck.java`（+ 两侧测试） | api-contract 246；Precheck 36 |
| 5 | P1-5 复制动作双 toast | `apps/mini-program/.../action/action-executor.ts`（+ spec） | 468 通过 |
| 6 | P1-6 发布不读幂等键 | `server-v2/.../admin/V2AdminOperationController.java`（+ test） | `V2AdminOperationControllerTest` 57 通过 |
| 7 | P2-5 图片地址无 scheme 收窄 | `apps/mini-program/src/v2/lowcode/safe-link.ts`、`LowcodeImage.vue`、`LowcodeBannerCarousel.vue`（+ 3 个 spec） | 468 通过 |
| 8 | P2-4 长文本撑破卡片 | `LowcodePostCard.vue`、`LowcodeDataList.vue`、`LowcodeTopicChip.vue` | 468 通过（CSS 无 jsdom 断言） |
| 9 | P2-1 同 pageKey 可出多份 PUBLISHED | `V189__page_template_applied_binding.sql`、`U189`、`PagePublisher.java`、`JooqPageTemplateRepository.java`（+ test） | 迁移 189/189；`V2SchemaInstallIT` 5 通过；仓储 9、发布器 23 |
| 10 | P2-2 运行时重复解密、无 HTTP 缓存 | `JooqPageTemplateRepository.java`、`V2LowcodeRuntimeController.java`、`openapi.yaml`、生成的 `schema.d.ts` | 控制器 5 通过；contract 246 |
| 11 | P2-7 预览接收端双校验 + 整篇深拷贝 | `packages/api-contract/src/lowcode/preview-channel-v3.ts`（+ spec） | 246 通过；消费端 20 通过 |
| 12 | P3-2 `priceOf` 只认 number | 新增 `apps/mini-program/src/v2/lowcode/render/format-amount.ts`（+ spec），`LowcodeDataList.vue` 接入 | 468 通过 |
| 13 | 编辑器可把页面建在永不渲染的 pageKey 上 | `packages/api-contract/src/lowcode/route-registry.ts`、`apps/admin/.../page-editor-v3/index.vue`（+ `route-registry.spec.ts`） | route 17 通过；编辑器 275；api-contract 249 |
| 14 | 模板常量被共享 chunk 拖着全站下载 | `apps/admin/src/v2/views/page-release/index.vue`（静态 import 改 `onMounted` 里 `await import`） | `client-*.js` 241.9KB → 24.1KB（-217.8KB）；模板独立 chunk 217.7KB 只在发布/编辑器路由加载；page-release + 编辑器 298 通过；`vue-tsc` EXIT=0；总 JS 4952.1→4952.8KB（不增总量，只挪位置） |
| 15 | 发布闸不认页面声明的 maxNodes | `server-v2/.../LowcodeSchemaPrecheck.java`（+ test） | 301 节点 / 声明 300 由"过闸但端上拒渲染"改为发布即拒；`LowcodeSchemaPrecheckTest` 37 通过 |
| 16 | P1-2 暗夜主题产出浅底浅字 | `theme-registry.ts`（`withdrawn`）、`page-editor-v3/index.vue` 下拉禁用 + 标注、i18n 4 语 | night 定义保留可解析、编辑器不可新选；主题 spec 10 通过；编辑器 276；i18n 2683 通过 |
| 17 | P1-3 自带卡面组件设了背景看不见 | `panel.ts` 提示；`LowcodeNode.vue` 与 PostCard/OrderCard/UserCard/NoticeBar/DataCard/DataList/WalletLedger 的样式路由 | 6 类内层卡面的背景/边框/圆角真落到卡面；`LowcodeNode.spec` 断言节点背景出现在卡面内联样式；低代码 482 通过；`vue-tsc` EXIT=0 |
| 18 | P2-3 修订无保留策略 | `PageTemplateRepository#purgeRevisions`、`JooqPageTemplateRepository`、新增 `PageRevisionPurgeWorker`、`V2PlatformConfiguration`、`V190`/`U190`、`V2SchemaInstallIT` | 真库 MySQL 8.4：210 版造数后删 9 行、剩 201、被 release 引用的第 5 版保留；迁移 190/190；catalog 0 问题；IT 6/6 通过 |

证伪两条：P3-1"组件版本装饰性"不成立（`resolveComponent` 是发布阻断闸门）；"模板常量重复打包两份、约 170KB 冗余"不成立（逐 chunk 按模板独有文案扫描只有一份，详见审查报告 §1d 第 4、5 条）。

## 2. 提交时的注意点

工作树本来就有大量他人未提交改动（`git diff --stat` 在这些目录里合计 85 文件 / +3546 −817），**不能按目录整包提交**。建议按下面三组、逐 hunk 挑拣：

1. 后端发布/运行时：`V189`、`U189`、`V190`、`U190`、`PagePublisher`、`JooqPageTemplateRepository`、`PageRevisionPurgeWorker`、`V2PlatformConfiguration`、`V2LowcodeRuntimeController`、`LowcodeSchemaPrecheck` 及其测试，`openapi.yaml` 的 runtime headers/304 段。
2. 契约与编辑器：`page-schema-v3.ts`、`preview-channel-v3.ts` 及其测试、`page-editor-v3/index.vue` 的三个改动块（409 备份、自动保存分槽、`downloadJson` 抽取）。
3. 小程序渲染：`safe-link.ts`、`format-amount.ts`、三个组件、`data-source-fetcher`、`action-executor` 及其 spec。

两个"看起来很大"的文件要先说清楚：
- `packages/i18n/src/locales/**` 与聚合 json：我只改了 4 个语言各 2 条 key，但聚合脚本把工作树里既有模块翻译一并合并，diff 远大于实际改动。
- `packages/api-contract/generated/typescript/schema.d.ts`：重生成时把既有未提交的契约变更一并带出（+462/−51），不是本次 headers/304 造成的。

## 3. 三个原待决策项（均已按建议落地）

### P1-2 暗色主题（已按 B 落地）

- 状态：**已下架**。`theme-campus-night-v1` 在注册表标 `withdrawn: true`，编辑器下拉保留该行但带"已下架"并禁用；定义与 token 不删，历史页面 themeRef 仍能解析（不会静默回退默认主题把老页面变样）。
- 证据：`theme-registry.spec.ts` 断言 night 仍可解析且带 withdrawn、其余 ≥5 套可选；编辑器 276 通过、`vue-tsc` EXIT=0、i18n 2683 key 通过。
- 后续：主题体系重做（补作用域变量、对比度快照）后再决定是否恢复。

### P1-3 样式面板（已按 B+ 落地：先提示，后真生效）

- 现状：面板本来就按 `manifest.styleSchema` 渲染并对白名单外的键禁用；真正的问题是**注册表把背景/边框声明给了自带内层卡面的组件**，设了也看不见。
- 已做两层：
  1. `panel.ts` 的 `INNER_SURFACE_COMPONENT_TYPES` / `hasInnerSurface()` 保留提示（6 类）。
  2. 不再只提示：`post-card` / `order-card` / `user-card` / `notice-bar` / `data-card` 的 `backgroundColor` / `border` / `borderRadius` 直接落到卡面本体；`data-list` / `wallet-ledger` 的卡片 item 同步支持边框。外层节点对这 5 个单卡组件剥掉重复的背景/边框/圆角，避免双层边框。
- 证据：`LowcodeNode.spec.ts` 新增 post-card 用例，断言节点 `backgroundColor` 出现在 `.lowcode-post-card` 内联样式；低代码 482 通过；`vue-tsc` EXIT=0。
- 仍未做：每个组件 × 每个样式键的完整语义矩阵（如文本颜色该不该落到子文本、分割线颜色）。这需要逐组件定语义，不能再靠"外框生效"糊过去。

### P2-3 修订保留策略（已落地）

- 结论：方案 A（每模板最新 200 版 ∪ 最近 180 天，且跳过被任何 `page_release` 引用的修订）已实现；`PageRevisionPurgeWorker` 每天扫一次，参数 `feige.v2.lowcode.revision-purge.{enabled,keep-latest,keep-days}`，默认开启但首跑延迟 10 分钟。
- 证据：`V2SchemaInstallIT.revisionRetentionKeepsRecentVersionsAndNeverDeletesReleasedOnes` 在真实 MySQL 8.4 造 210 版（全部 400 天前）+ 1 条 ROLLED_BACK release 引用第 5 版，断言删 9 行、剩 201 行、第 5 版保留、1~4/6~10 删除、11~210 保留；`Tests run: 6, Errors: 0`。
- **偏差**：审计事件没接——`OperationAuditGateway` 需要 actor/role，系统作业没有身份，当前只打 INFO（删除行数）。若要审计留痕，需给系统作业专用 actor 或直写 append-only 审计表。

## 4. 发布前仍未验证（按仓库证据政策单列）

- 微信真机：非法图片 scheme 的占位表现、304 条件请求是否被原生网络层透明回放。
- 浏览器手动走查：冲突备份下载、复制提示单条、长文本三档截断。
- staging 数据预检：`page_template` 是否存在同租户同 `page_key` 多份 `PUBLISHED` 行（有则 V189 会 fail-closed）。
- 压测：仓储明文缓存与 304 对 runtime QPS 的实际收益（未跑）。
- 保留策略首跑：staging 真实库上 `purgeRevisions` 一次会删多少行、耗时多久（未跑）；建议先 `enabled=false` 起一轮、手工 SELECT 估算再开。

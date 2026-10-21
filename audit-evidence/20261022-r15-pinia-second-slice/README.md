# R-15 第二刀证据：draftStore + 发布跨页草稿 + session 只读消费

- 日期：2026-10-22
- 执行：frontend-contract（Lead 指派）
- 任务：`task-36`（R-15 第二刀）
- 前置：第一刀证据 `audit-evidence/20261022-r15-pinia-first-slice/README.md`

## 1. 新增 store：`src/v2/stores/draft.ts`

- 单一状态源：页面不再直接读写草稿 storage；`useDraftStore` 独占**既有** key 体系
  （`v2_publish_draft_v2` / `v2_publish_draft_media_v2`），**不新增第二个 key 体系**、不双写。
- API：`readFormDraft()`（JSON 损坏才清 key）、`writeFormDraft(envelope)`、`readMediaDraft(limit)`
  （过滤非 `{key,mediaId}`/空 mediaId）、`writeMediaDraft(items)`（空列表删 key）、`clearDraft()`。
- 序列化与既有信封逐字兼容（`form` + `topicIds/pollOptions/scheduledAt/threadRootId`），
  旧扁平草稿仍可被页面按原逻辑解释。

## 2. 页面接入：`src/v2/pages/publish/index.vue`

把原页面内所有草稿 storage 读写迁到 store（行为/文案/防抖/闪烁提示均不变）：
- `writeFormDraft`/`writeMediaDraft`：页面只决定"哪些字段入草稿"，落盘 key/JSON/空列表删除由 store 负责；
- `restoreDraft`：改用 `readFormDraft()`（保留旧扁平草稿分支）；`restoreDraftMedia` 改用 `readMediaDraft(MAX_MEDIA_COUNT)`；
- 发布成功 / 放弃草稿 / 一键清除恢复三处统一 `clearDraft()`；
- `DRAFT_KEY` 仅保留为 `PUBLISH_DRAFT_KEY` 的别名用于 defineExpose（用例断言用），无第二套 key。
- 既有 48 个 publish 用例全绿（含"草稿保留/不清 storage/防抖冲刷"逐条断言）。

## 3. editor-preview-v3 复核结论（任务前提与代码事实不一致，如实记录）

任务描述为"publish ↔ editor-preview-v3 靠 props/event bus 传递草稿"。**代码事实**：

- `editor-preview-v3` 是 **lowcode 页面 Schema 预览**：入口 `?sourceId=&embed=1`（`readQuery`），
  通过 `postMessage`（`lowcode-v3-select/tap/move/insert/resize`）与编辑器通信；
- 全仓搜索：`editor-preview-v3` 只出现在 `app.config.ts` 路由、`app.h5.spec.ts`、`build/h5-routes.spec.ts`、
  自身 spec 与 i18n 配额表；**没有从 publish 跳转到它的代码**；
- 全仓搜索 `v2_publish_draft*`：只出现在 publish 页与其 spec；editor-preview-v3 不读任何草稿 key；
- publish 页与 editor-preview-v3 之间**不存在 props/event bus 草稿传递**（publish 无该路由跳转，
  editor-preview-v3 只有 sourceId/postMessage 通道）。

因此未对 editor-preview-v3 伪造"草稿读取"接入；本刀把 publish 草稿统一到 draftStore（单一状态源），
跨页恢复由 storage 共享 + store 单点读写保证（spec 用"页面 A 写入 → 新 Pinia 页面 B 读回"验证）。
**建议**：若产品需要"发布前预览页"，新增预览页时直接消费 `useDraftStore()`（store API 已就绪）；
在此之前 editor-preview-v3 保持与草稿无关，避免引入无来源的耦合。

## 4. session store 只读消费（2 页）

- `pages/feed/index.vue`：weapp 自定义 tabBar 未读红点的 `useDidShow` 中先 `syncFromStorage()`，
  未登录直接 return（不再发注定 401 的 `listNotifications`；红点口径不变）。
- `pages/profile/index.vue`：`load()` 中 `syncFromStorage()` 后，仅已登录才调用
  `alertAccountRestrictionOnEnter()`（受限弹窗只对已登录用户有意义；me() 主态/数据获取逻辑未改）。
- 两页均**只读**：不写 storage、不写 store 状态；`session.spec.ts` 已钉住"同步/查看器操作不写 storage"。

## 5. 验证（2026-10-22）

```bash
pnpm --filter @feige/mini-program exec vitest run   # 102 files / 1469 tests 全绿（基线 101/1463，+1 文件/6 tests）
pnpm --filter @feige/mini-program exec vue-tsc --noEmit   # exit 0
pnpm --filter @feige/i18n test                       # 8 项全 ✅
node scripts/check-frontend-bugs.mjs                 # 0 errors / 0 hints；BUG-4 基线 ui=151 未变
```

新增 `src/v2/stores/draft.spec.ts`（6 tests）：key 体系单一、跨页恢复、损坏清理、附件过滤/limit、
旧扁平草稿可读、空列表删 key + clearDraft 双删。

## 6. 下一批建议

1. auth 页登录成功/401 后调用 `sessionStore.markViewer/syncFromStorage/reset`（session 的**写入方**）；
2. 其余页面（dm-list/其余列表页）只读迁移；每页独立 spec，禁止页面 ref 与 store 双写；
3. 若新增发布预览页/低代码编辑器接入发布流，再接 draftStore 第二个消费方；
4. `draftStore` 后续可补"跨设备/跨版本迁移策略"（当前沿用既有 key，不做版本迁移）。

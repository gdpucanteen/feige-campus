# Bug 修复证据：前端 P1-2（正文抽屉竞态）+ P2-1（postMessage origin 校验）

- 日期：2026-10-22
- 执行：frontend-contract（Lead 指派 task-49）
- 来源：`audit-evidence/20261022-bug-hunt/frontend.md` P1-2 / P2-1
- 约束：不 git commit；只改 admin/mini 相关文件与 spec、本证据目录；未触碰 i18n/locale/后端。

## A. P1-2 修复：content-review `openBody` 请求代次

**问题**：`openBody` 直接 `bodyRow.value = await getAdminContent(...)`，无代次/取消；
快速切行或 `route.query.contentId` 深链连续变化时，先发后到的旧响应会覆盖当前行 →
抽屉展示/揭示错行的正文与 PII。

**改动**（`apps/admin/src/v2/views/content-review/index.vue:598-660`）：
- 新增 `bodyRequestSeq` 请求代次：每次 `openBody` 先 `++bodyRequestSeq` 并捕获 `seq`；
- 响应仅在 `seq === bodyRequestSeq` 时落 `bodyRow` / `bodyError`；旧响应**整包丢弃**；
- `finally` 只有最新代次才收起 `bodyLoading`（旧代次不得动新请求加载态）；
- 与 `useCursorList` 的 generation 模式一致（详情路径此前未迁移）。

**回归 spec**（`apps/admin/src/v2/views/content-review/index.spec.ts` 新增 1 test）：
- 两个手动 `deferred` 详情 promise，先 `openBody(A)` 再 `openBody(B)`；
- 先 resolve B → 展示 B；后 resolve A → **仍展示 B**、`bodyRow.body` 为 B、`bodyLoading=false`。

## B. P2-1 修复：低代码预览 postMessage 接收侧 origin/source 校验

**问题**：
- mini `editor-preview-v3`：`if (window.opener && event.source !== window.opener) return` ——
  无 opener（同源 iframe 嵌入/直接打开）时不校验任何来源，任意拿到窗口引用的页面可注入伪造 schema；
- admin `page-editor-v3`：`if (previewWindow.value && event.source !== previewWindow.value) return` ——
  noopener popup 无句柄时同样不校验 origin，跨源窗口可推 canvas 消息（insert/resize/move/tap）篡改文档；
- 发送侧 `preview-sync.ts` 已固定精确 `targetOrigin`（默认 `window.location.origin`，从不使用 `*`），
  mini 发送侧亦为 `window.location.origin`——本轮补的是接收侧。

**新增 helper（可测纯函数，两端各一份，应用彼此独立不新增依赖）**：
- `apps/admin/src/v2/views/page-editor-v3/preview-message-guard.ts`：
  `isTrustedPreviewMessageEvent(event, { expectedOrigin, expectedSource? })` +
  `resolvePreviewTargetOrigin(explicit?)`；
- `apps/mini-program/src/v2/pages/editor-preview-v3/preview-message-guard.ts`：
  `isTrustedPreviewWindowMessage(event, { expectedOrigin, expectedSource? })`。
- 规则：`origin` 精确等于期望 origin（**空串拒绝一切**，禁止"未配置即放行"）；
  能拿到期望窗口句柄时再校验 `event.source`；绝不使用通配 origin。

**接线**：
- admin `onEditorWindowMessage`：`expectedOrigin = window.location.origin`、
  `expectedSource = previewWindow.value`（noopener 时仅 origin 兜底），通过后才 `acceptCanvasTap`；
  BroadcastChannel 通道天然同源、不经过该 helper（保持不变）；
- mini `onWindowMessage`：`expectedOrigin = window.location.origin`、
  `expectedSource = window.opener`，通过后才 `acceptMessage/acceptSelection/acceptArmInsert`；
- 消息协议/消息体/业务行为零改动，只过滤不可信事件。

**回归 spec**：
- helper 单测：admin `preview-message-guard.spec.ts` 5 tests；mini `preview-message-guard.spec.ts` 4 tests
  （同源 allow、跨源 deny、空 origin deny、错误 source deny、targetOrigin 精确回退）；
- 组件行为：
  - admin `page-editor-v3/index.spec.ts`：所有入站 `MessageEvent` 补 `origin: window.location.origin`，
    并新增「跨源 window 消息不得驱动画布（origin 校验）」用例；
  - mini `editor-preview-v3/index.spec.ts`：新增「跨源伪造被拒，同源消息正常生效（P2-1）」用例
    （跨源 dark 主题消息被丢弃、同源消息正常渲染）。

## C. 验证（2026-10-22）

```text
pnpm --filter @feige/admin exec vitest run \
  src/v2/views/content-review/index.spec.ts \
  src/v2/views/page-editor-v3/index.spec.ts \
  src/v2/views/page-editor-v3/preview-message-guard.spec.ts
# 3 files / 107 tests passed

pnpm --filter @feige/mini-program exec vitest run src/v2/pages/editor-preview-v3
# 2 files / 13 tests passed

pnpm --filter @feige/admin exec vue-tsc --noEmit   # exit 0
pnpm --filter @feige/mini-program exec vue-tsc --noEmit   # exit 0
node scripts/check-frontend-bugs.mjs               # 0 errors / 0 hints
```

## D. 残余与边界

1. origin 白名单当前为**同源**：预览页与编辑器在部署上同源（iframe src 相对路径
   `/editor-preview-v3`；popup 同源打开）。若未来预览宿主迁到独立 origin，需要把
   `expectedOrigin` 改成显式白名单（helper 已支持传入，但需要配置来源）；
2. BroadcastChannel 通道不带 origin 概念（浏览器规范保证同源），无需也不能做此校验；
3. mini `window.opener` 在 noopener popup 下为 null，仅 origin 校验；同源 iframe 场景同样安全；
4. 本次未改服务端 PII 审计缺口（frontend.md P1-1，归后端/安全窗口）；
5. 既有限制（本次未改语义）：admin 编辑器若**同时**打开 iframe 画布与 popup 预览，
   原代码就用 `previewWindow` 作为唯一 source 校验 ⇒ iframe 回传消息会被 source 校验拒绝；
   本轮保持原行为（未放宽，避免改变业务语义），已在审计报告与本证据登记，可在后续把
   expectedSource 改为「popup 或 iframe contentWindow 任一」时一并解决。

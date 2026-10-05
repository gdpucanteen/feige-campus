# Lowcode Platform Acceptance Remediation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task with verification checkpoints.

**Goal:** 让低代码首期技术验证达到可编译、可测试、路由可进入、模板组件不再静默降级、资源可解析、编辑器可加载并追加保存草稿的交付标准。

**Architecture:** 保留现有 V2 Schema、组件注册表、运行时宿主和发布 API；不重写平台。先修复回归测试，再以统一 `/v2/pages/lowcode/index?pageKey=...` 作为三个低代码页面的真实宿主，组件渲染采用显式组件映射，资源解析通过运行时 asset URL 解析接口注入，编辑器按新建 POST/已有 PUT + expectedVersion 分流。

**Tech Stack:** Taro 4.2、Vue 3、TypeScript、Vitest、OpenAPI generated types、Spring Boot V2 APIs。

## Global Constraints

- 仅修改 V2 目录和当前低代码相关文件；不恢复 V1 路由或旧后端。
- 保留工作树中与本任务无关的未提交改动，不执行 reset、clean 或覆盖。
- 新增行为先写失败测试，再写最小实现；每个阶段运行相关测试。
- 真实 staging、微信真机、对象存储和 Lighthouse 证据不伪造；代码未验证的部分在最终报告中明确标记。

---

### Task 1: 修复当前阻断的 TypeScript 与测试回归

**Files:**
- Modify: `apps/mini-program/src/v2/pages/content-detail/index.spec.ts`
- Modify: `apps/mini-program/src/app.spec.ts` 或 `apps/mini-program/src/app.ts`（以现有根组件契约为准）
- Modify: `apps/mini-program/src/v2/pages/publish/index.spec.ts` 或对应 `index.vue`（以页面真实产品行为为准）

**Interfaces:** 保持现有页面 API，不改变 V2 契约。

- [ ] 重现并定位三个失败测试的根因，确认不是通过放宽断言掩盖产品行为。
- [ ] 对 `listCommentReplies` 的 mock 补齐当前函数签名要求的第二参数，并保留并发加载语义。
- [ ] 让 app 根组件测试断言当前 Taro Vue3 入口真实组件形状，或恢复一个合理且无副作用的 `name` 字段。
- [ ] 让发布页图片区域和实现/测试契约一致，保留真实选择媒体和上传流程。
- [ ] 运行 `pnpm --filter @feige/mini-program type-check` 和相关 Vitest 文件，确认先红后绿。

### Task 2: 统一三页面低代码宿主路由

**Files:**
- Modify: `packages/api-contract/src/lowcode/route-registry.ts`
- Modify: `apps/mini-program/src/app.config.ts`（如需新增真实别名页，仅在确认方案后修改）
- Modify: `apps/mini-program/src/v2/lowcode/action/action-executor.spec.ts`
- Modify/Create: `apps/mini-program/src/v2/pages/lowcode/index.spec.ts`
- Modify: `docs/lowcode-platform-three-pages-validation-2026-09-30.md`

**Interfaces:** `findPageRoute`、动作执行器和低代码宿主继续通过 `pageKey` 传递页面上下文。

- [ ] 先新增失败测试：home/activity-detail/product-detail 的小程序目标必须是已登记的 lowcode 宿主并保留 `activityId/listingId` 白名单。
- [ ] 修改注册表，使三个 pageKey 生成 `/v2/pages/lowcode/index?pageKey=...`，H5 路由继续提供稳定的外部路径。
- [ ] 修改动作执行器期望值并验证参数白名单、租户参数拒绝和详情页上下文传递。
- [ ] 增加宿主页面对 `pageKey`、`activityId`、`listingId` 的路由上下文测试。
- [ ] 运行 route-registry、action-executor 和 lowcode page 测试。

### Task 3: 让首期模板组件全部具有真实运行时映射

**Files:**
- Modify: `apps/mini-program/src/v2/lowcode/render/LowcodeNode.vue`
- Modify: `apps/mini-program/src/v2/lowcode/render/node-view.ts`
- Create/Modify: `apps/mini-program/src/v2/lowcode/render/components/LowcodeSwiperBanner.vue`
- Create/Modify: `apps/mini-program/src/v2/lowcode/render/components/LowcodeDataList.vue`
- Create/Modify: `apps/mini-program/src/v2/lowcode/render/components/LowcodeDataCard.vue`
- Create/Modify: `apps/mini-program/src/v2/lowcode/render/components/LowcodeBusinessEntry.vue`（按 manifest 的受控组件字段复用）
- Modify: `apps/mini-program/src/v2/lowcode/render/__tests__/render-engine.spec.ts`
- Modify: `apps/mini-program/src/v2/lowcode/render/__tests__/LowcodeNode.spec.ts`

**Interfaces:** 组件输入必须来自注册表 props；未登记或未支持版本继续 fallback；首期模板使用的组件不得返回 `not-implemented`。

- [ ] 从模板清单提取实际使用的 componentType，先为每个首期类型写渲染状态测试。
- [ ] 实现基础列表、轮播、数据卡片、活动/商品受控入口的最小真实 UI；所有组件支持 H5 和 mini-program 的同构 props。
- [ ] 将 `IMPLEMENTED_COMPONENT_TYPES` 与显式模板映射保持同源，防止“登记为已实现但没有分支”。
- [ ] 保留 loading/empty/error 的可见状态，不允许静默空白。
- [ ] 运行低代码渲染测试和小程序类型检查。

### Task 4: 接通 assetId 到 URL 的运行时解析

**Files:**
- Modify: `apps/mini-program/src/v2/services/api/lowcode.ts`
- Modify: `apps/mini-program/src/v2/lowcode/render/transports.ts`
- Modify: `apps/mini-program/src/v2/pages/lowcode/index.vue`
- Modify: `apps/mini-program/src/v2/lowcode/render/components/LowcodeImage.vue`
- Modify/Create: corresponding lowcode transport/image tests

**Interfaces:** `resolveAsset(assetId: string): string | Promise<string>` 的结果必须能被图片组件消费；失败必须进入显式占位和埋点。

- [ ] 先写失败测试：已知 assetId 解析为 URL，未知 assetId 返回空并触发失败状态。
- [ ] 对接已有 V2 资源接口或在契约中使用现有 media URL 字段，禁止伪造成功 URL。
- [ ] 将解析器注入宿主和图片组件，并覆盖缓存/重复请求的最小行为。
- [ ] 运行资源、图片和页面宿主测试。

### Task 5: 补齐 V3 编辑器既有草稿加载和追加保存

**Files:**
- Modify: `apps/admin/src/v2/views/page-editor-v3/index.vue`
- Modify: `apps/admin/src/v2/views/page-editor-v3/composables/useLowcodeDocument.ts`
- Modify: `apps/admin/src/v2/api/admin.ts`（仅在现有函数不满足时）
- Modify: `apps/admin/src/v2/views/page-editor-v3/index.spec.ts`

**Interfaces:**
- 新建：`POST /api/v2/admin/pages/drafts`
- 已有页面：`GET /api/v2/admin/pages/{pageId}/drafts` + `PUT /api/v2/admin/pages/{pageId}/drafts`，PUT body 带 `expectedVersion`。

- [ ] 先写失败测试：新建使用 POST；已有页面加载后使用 PUT；409 显示冲突并保留 dirty 状态。
- [ ] 在编辑器状态中记录 `serverPageId`、`expectedVersion`、`revision`，打开页面时加载 head 草稿。
- [ ] 保存时按是否存在 `serverPageId` 分流；成功后更新版本并清除 dirty。
- [ ] 增加页面加载入口参数和模板初始化不覆盖已有页面的测试。
- [ ] 运行编辑器单测、admin type-check 和 admin build。

### Task 6: 全量门禁与交付证据整理

**Files:**
- Modify: `docs/lowcode-platform-three-pages-validation-2026-09-30.md`
- Create: `audit-evidence/lowcode-acceptance-2026-10-01.txt`（仅保存本轮命令输出摘要，不放敏感数据）

- [ ] 运行 `pnpm type-check`。
- [ ] 运行 `pnpm test`。
- [ ] 运行 `pnpm exec turbo build --force`。
- [ ] 运行全部 V2 门禁。
- [ ] 检查 `git diff --stat` 和 `git status --short`，确认没有覆盖无关改动。
- [ ] 文档明确区分“代码验证通过”和“需要 staging/真机才能验证”的项目。

---

## Verification Commands

```powershell
pnpm --filter @feige/mini-program type-check
pnpm --filter @feige/mini-program test -- --runInBand
pnpm --filter @feige/admin type-check
pnpm --filter @feige/admin test
pnpm type-check
pnpm test
pnpm exec turbo build --force
node scripts/v2/assert-v2-only.mjs
node scripts/v2/check-schema-catalog.mjs
node scripts/v2/check-contract-sync.mjs
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-baseline-table.mjs
node scripts/v2/check-ledger-intact.mjs
node scripts/v2/check-metric-emission.mjs
node scripts/v2/check-metrics-contract.mjs
node scripts/v2/check-gate-runtime.mjs --json
```

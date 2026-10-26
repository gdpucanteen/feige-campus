# 低代码编辑器深度评估与补全报告（管理后台）

- 日期：2026-10-25
- 范围：`apps/admin/src/v2/views/page-editor-v3/`、`apps/admin/src/v2/views/page-release/`、`packages/i18n`
- 边界：仅前端 V2；后端接口（`listPageRevisions` / `getPageRevision` / `releasePage`）为既有契约，未改后端。

## 一、现状评估结论

| 能力 | 现状 | 证据 |
| --- | --- | --- |
| 拖拽添加/移动组件 | ✅ 已完整 | 组件面板 `@dragstart` + 区域 `@drop`（onComponentDragStart/onDropInto）；页面树行内拖拽重排（onNodeDragStart/onRowDragOver）；容器内落点（dropHint parentId/beforeNodeId）；FallbackCanvas 画布拖拽（onFallbackNodeDragStart/onFallbackDropAt） |
| 本地撤销/重做 | ✅ 已完整 | `useLowcodeDocument` history/future 栈（COW 引用交换，MAX_HISTORY=50）；工具栏撤销/重做按钮；历史面板点击任意步跳回（historyEntries+restoreTo） |
| 发布流程 | ✅ 已完整 | 保存草稿（appendPageDraft）、保存并发布（saveAndPublish）；page-release 卡片式 PUBLISH / ROLLBACK / OFFLINE，乐观锁 expectedVersion，202 受理与生效文案分离 |
| 组件复制/删除快捷键 | ✅ 已存在 | Ctrl/Cmd+D（duplicate）、Delete/Backspace（remove）、Ctrl/Cmd+C/V（内部剪贴板，子树 id 重生成+绑定搬运）；右键菜单 copy/paste/duplicate/remove |
| 服务端修订列表 | ⚠️ 半成 | 编辑器内 `serverRevisions` 已拉取并展示 r{n}+时间+载入按钮；但**操作人 createdBy 取了未渲染**，且 **diff 模块是孤儿** |
| 数据绑定 | ✅ 已存在 | upsertDataBinding/removeDataBinding；绑定面板（source select + 字段映射）；data-source-registry 白名单字段 |

### 发现的真实缺口（本次补齐）

1. **`diff.ts` 孤儿模块**：`diffPageSchemas`/`isEmptyDiff` 已写好且有 `diff.spec.ts`（7 用例），但全仓仅自身 spec 引用，UI 从未接入——运营只能"载入"历史修订，看不到与当前文档的差异。
2. **修订列表不显示操作人**：`createdBy` UUID 已取到视图层，模板只渲染了修订号+时间。
3. **page-release 回滚盲填**：ROLLBACK 对话框要求手输修订号整数，后端 `listPageRevisions` 列表接口已就绪却未用于点选。
4. **工具栏无复制/删除/存为模板按钮**：快捷键存在但工具栏只有撤销/重做，选中态结构操作无同位入口。
5. **无"存为组件模板"**：整页级 LOWCODE_TEMPLATES 存在，但选中组件存为本机复用模板（对标微搭/宜搭）缺失。

## 二、本次改动清单

### 1. 修订差异预览接线（接活孤儿 diff.ts）
- `page-editor-v3/index.vue`：新增 `revisionDiffRevision` / `revisionDiffLoading` / `revisionDiff` 状态与 `onPreviewRevisionDiff(revision)`——拉 `getPageRevision` → `diffPageSchemas(历史, 当前)` → 只读展示 新增/删除/修改节点 + 页面设置变化项；同条再点收起。
- 修订行新增"差异"按钮（`data-test="server-revision-diff-{n}"`）与差异面板（`revision-diff-panel-{n}`）。
- 修订行补操作人缩显（`shortActorId`，UUID 前 8 位 + title 完整 id）。

### 2. page-release 回滚目标版本列表
- `page-release/index.vue`：打开 ROLLBACK 时 `loadRollbackRevisions(pageId)` 拉修订线（最新在前），点选 `pickRollbackRevision` 回填 `targetVersion`；拉取失败仅置错误标记、不阻塞手输兜底。
- 对话框新增 `.v2-pages__revlist` 列表（r{n} + RFC3339 时间，当前选中高亮）。

### 3. 工具栏选中态结构操作
- `index.vue` 工具栏新增 `toolbar-duplicate` / `toolbar-remove` / `toolbar-save-template` 按钮（无选中时 disabled），分别走 `duplicateSelected/duplicateNode`、`removeSelected/removeNode`，与快捷键同径。

### 4. 存为用户模板 + 我的模板分组
- 新文件 `page-editor-v3/user-templates.ts`（纯函数，localStorage `feige-lowcode-v3-user-templates`，上限 24，形状守卫脏数据不炸面板，同名覆盖最新置前）。
- `useLowcodeDocument.ts` 新增导出 `insertNodeSnapshot(snapshot, parentId?, beforeNodeId?, regionId?)`——复用 pasteNode 的 COW/子树 id 重写/区域解析，模板快照不携带页面级数据绑定。
- 组件面板新增"我的模板"分组（`panel-group-user-templates`）：点击插入、✕ 删除；选中节点经 ElMessageBox 命名后 `upsertUserTemplate`。

### 5. i18n（zh-CN / zh-TW / en-US / ja-JP 四语言对齐）
- `pageEditor.revisions.*`：by / byTitle / diff / diffClose / diffTitle / diffHint / diffLoading / diffEmpty / diffAdded / diffRemoved / diffChanged / diffSettings / diffFailed。
- `pageEditor.toolbar.*`：duplicate / remove。
- `pageEditor.panel.*`：saveAsTemplate(Title/Prompt/Confirm/Invalid/Saved) / myTemplates(Hint/Remove)。
- `pageRelease.*`：rollbackRevisionsTitle / Loading / Error / Empty。

### 6. 测试
- 新增 `user-templates.spec.ts`（7 用例：空存储/深拷贝/同名覆盖/空白名/删除/上限裁剪/脏数据守卫）。
- `page-release/index.spec.ts` 新增 2 用例：回滚列表点选回填 targetVersion 并发请求；列表拉取失败降级手输。

## 三、验证结果

- `pnpm type-check --filter=@feige/admin`：✅ 3/3 通过（i18n build、admin build、vue-tsc --noEmit）。
- 受影响 vitest：✅ 256 → 265 通过（page-editor-v3 全量 + page-release 18 + user-templates 7）。
- `packages/i18n` verify-all：✅ 四语言 key 一致、插值参数一致（18516 键×3 语言）、源码引用键全部命中（pe() 341 处）。

## 四、未验证 / 边界记录

- 浏览器真机拖拽、H5 预览联动未手工点验（仅 vitest + 构建门禁）。
- 用户模板为**本机 localStorage**，不跨设备/跨账号同步（后端无组件模板 API，本阶段刻意不造服务端持久化）。
- 修订差异是 id 级节点比对（diff.ts 设计如此），不做字段级 diff——与既有注释一致。
- `ja-JP/mini.json 缺少 @review 标记` 为既有警告，与本次改动无关。

# R12 审查报告 — apps/admin/src/views（mini-program / page-builder / settings / share-config / user / users）

审查范围：上述 6 个子目录全部 .vue/.ts 文件（含全部 spec 文件），共 61 个。
审查方式：逐文件完整阅读，并对照 `apps/admin/src/api/core.ts`、`api/modules.ts`、`api/types.ts` 及后端
`PageBuilderController` / `PayConfigController` / `MiniAppController` / `CommonApiController` / `OperationController` /
`AdminCertificationController` / `AdminBadgeController` / `BbsConfigServiceImpl` / `PageTemplateServiceImpl` 交叉验证。
以下每条均已在代码与 API 层双向证实，非风格问题。

---

### BUG-1 [P1] 前端装修新建页面时 route query 被完全忽略，新建页面永远不出现在装修列表中
- 文件/行号：
  - `apps/admin/src/views/mini-program/decoration.vue:159-174`（`goEditor`/`goPresetEditor`，push `?from=mini&pageType=mini&pageKey=xxx`）
  - `apps/admin/src/views/page-builder/composables/usePageEditor.ts:36-71`（仅读 `route.params.id`，`pageInfo.pageType` 硬编码初始 0，全文件无任何 `route.query` 读取）
  - `apps/admin/src/views/page-builder/composables/usePageEditor.ts:96/266/294`（保存时提交 `pageType: pageInfo.pageType` = 0）
- 现有代码片段：
  ```ts
  // decoration.vue
  router.push('/page-builder/create?from=mini&pageType=mini&pageKey=${key}')
  // usePageEditor.ts
  const pageInfo = reactive({ id: route.params.id as string || '', ..., pageType: 0, ... })
  ```
- 问题（机制+触发+后果）：
  1. 从「前端装修」点“新建页面”或预设页（如“首页”）进入 `/page-builder/create`，query 中的 `pageType=mini`、`pageKey=xxx` 无任何代码消费（已全局 grep，仅 `usePageEditor` 使用 `useRoute()` 且只取 `params.id`）。
  2. 新页面保存时提交 `pageType: 0`（后端 `PageTemplateServiceImpl:129` 原样落库）。
  3. decoration.vue:149 用 `p.pageType === 'mini' || p.pageType === 2` 过滤列表（pageType 在后端是 Integer，`'mini'` 永远不匹配）。结果：刚创建的 pageType=0 页面不出现在“前端装修”列表中，但出现在“PC端装修”(list.vue) 里——用户以为创建失败；预设页的 `pageKey` 也未生效，`isPageExists`（按 pageKey 判断“已创建”）随之失真。
  4. 另注：EditorToolbar.vue:39-50 中 pageType=2 的语义是“活动页”，与 decoration.vue 把 2 当“小程序页面”的过滤口径互相冲突。
- 修复：
  在 `usePageEditor` 初始化时消费 query，例如：
  ```ts
  const q = route.query
  if (!pageInfo.id) {
    pageInfo.pageType = q.pageType === 'mini' ? 2 : Number(q.pageType ?? 0) || 0
    if (typeof q.pageKey === 'string') pageInfo.pageKey = q.pageKey
  }
  ```
  并统一装饰列表过滤口径（`p.pageType === 2` 或后端为 list 增加 pageType 过滤参数）。

### BUG-2 [P1] 学生认证审核页 3 个列字段名与后端实体不匹配：证件照永远不显示、学号/提交时间恒为空
- 文件/行号：`apps/admin/src/views/users/verification-review.vue:152-176`
- 现有代码片段：
  ```html
  <el-table-column prop="studentId" :label="t('学号')" ... />
  <el-table-column prop="idCardImage" :label="t('证件照')" ...>
    <template #default="{ row }"><el-image v-if="row.idCardImage" :src="row.idCardImage" ... />
  <el-table-column prop="submitTime" :label="t('提交时间')" ... />
  ```
- 问题：后端 `GET /v1/admin/certification/list` 返回 `PageResult<UserSchool>`（`AdminCertificationController:42-48`），`UserSchool` 实体字段为 `stuNum`、`idCardUrl`、`createTime`（见 `server/.../user/entity/UserSchool.java:29/36/44`），无 `studentId`/`idCardImage`/`submitTime`。因此“学号”“提交时间”两列恒为空；“证件照”`row.idCardImage` 恒 undefined 走 `<span>-</span>` 分支——审核员**永远看不到申请人上传的证件照**，而这是人工审核的核心依据。
- 修复：改为 `prop="stuNum"`、`row.idCardUrl`（含 `:preview-src-list="[row.idCardUrl]"`）、`prop="createTime"`。

### BUG-3 [P1] 操作日志页永远为空：后端返回 MyBatis-Plus Page 对象被当数组丢弃，且分页参数名不匹配
- 文件/行号：
  - `apps/admin/src/views/settings/logs.vue:154-162`
  - `apps/admin/src/api/modules.ts:580-583`（logApi.list）
  - 后端 `OperationController.java:240-251`（`/v1/operation/record/list`）
- 现有代码片段：
  ```ts
  // modules.ts
  list: (params?) => request<unknown[]>({ url: '/v1/operation/record/list',
    params: { pageNum: params?.page || 1, pageSize: ..., schoolId: ... } })   // ← 参数名 pageNum
  // logs.vue
  const res = await logApi.list({ page: page.value, pageSize: pageSize.value })
  const list = Array.isArray(res) ? res : []   // ← res 是 Page 对象，永远 false
  total.value = list.length
  ```
- 问题（机制+触发+后果）：
  1. 后端返回 `CommonResult<Page<OperationRecord>>`（`operationManagementService.getOperationRecords` 返回 MyBatis-Plus `Page`，序列化为 `{records:[...],total,...}` 对象，无自定义 Page 序列化器）。`Array.isArray(res)` 恒 false → `tableData` 恒 `[]`，页面永远显示“暂无操作日志”。
  2. 前端发送 `pageNum`，后端绑定的是 `@RequestParam page` → 翻页参数被忽略，永远第 1 页。
  3. `total = list.length` ≤ pageSize，即使前两点修复，分页器也最多 1 页。
  三者叠加：操作日志功能完全不可用。
- 修复：`logApi.list` 改传 `page`/`pageSize`（去掉自作主张的 `pageNum` 与 schoolId——后端 SEC-REC-01 已从 JWT 取）；logs.vue 兼容 `{records,total}`：`tableData = res.records ?? [] ; total = res.total ?? 0`。

### BUG-4 [P1] 编辑器每次变更推入两条相同历史快照，撤销一次“无效”
- 文件/行号：
  - `apps/admin/src/views/page-builder/composables/usePageEditor.ts:88-110`（deep watch → `debouncePushHistory()`）
  - `usePageEditor.ts:149/156-201`（`onDragEnd`/`addBlock`/`deleteBlock`/`moveUp`/`moveDown`/`duplicateBlock`/`toggleBlockVisibility` 等同时立即 `pushHistory()`）
  - `apps/admin/src/views/page-builder/composables/useEditorHistory.ts:42-53`（pushHistory 无去重）
- 问题（机制+触发+后果）：任一区块操作触发两条路径：操作函数内的立即 `pushHistory()`（快照 S）与 deep watch 的 `debouncePushHistory()`（500ms 后再次 push 相同的 S）。历史栈变为 `[init, S, S]`。用户按一次 Ctrl+Z 恢复到的还是 S，画面无任何变化，需按两次才能回退一步——撤销/重做这一编辑器核心功能实际失灵；`PropsPanel @change="pushHistory"`（editor.vue:183）与 debounce 叠加同样产生重复项。
- 修复（任选其一）：
  - 去掉操作函数内的立即 `pushHistory()`，统一只走防抖路径（拖拽排序保留 `onDragEnd` 内的一次）；
  - 或在 `pushHistory` 中加入与栈顶快照的比较：`if (JSON.stringify(snapshot) === JSON.stringify(history.value[historyIndex.value])) return`。

### BUG-5 [P1] 系统配置保存是整体替换语义，AI API Key“留空=不修改”契约未实现：清空后保存会直接删除已存密钥
- 文件/行号：`apps/admin/src/views/settings/config.vue:341-353`（loadConfig 回填）、`384-399`（handleSave）、`103-111`（占位符“留空表示不修改当前Key”）
- 对照 API：`configApi.save`（modules.ts:535-539）= `bbsConfigApi.save({configKey:'__system_config', configValue: JSON.stringify(全部字段)})`；后端 `BbsConfigServiceImpl.saveOrUpdateConfig:126-147` **整体替换** configValue（`decodeEncryptedFields` 只处理新值里 `enc:` 前缀的字段，缺键即落库缺失）。
- 问题（机制+触发+后果）：
  1. `handleSave` 中 `if (!submitData.aiApiKey) delete submitData.aiApiKey`——在整体替换语义下，删除该键意味着新配置中不再含 `aiApiKey`，已存密钥被**静默清除**。
  2. 触发路径 A：`loadConfig` 请求失败（catch 只 console.warn）后表单为空，管理员仅改“系统名称”并保存 → 密钥丢失，AI 功能故障且无任何告警。
  3. 触发路径 B：管理员看到占位符“留空表示不修改当前Key”而手动清空输入框再保存——按 UI 承诺应“不修改”，实际删除密钥。
  4. 附带事实：后端 `decodeEncryptedFields` 落库明文且 GET 原样返回（BbsConfigServiceImpl:127-131），`loadConfig` 会把明文 key 回填进表单并随每次保存重新提交（并发编辑时可回滚他人已轮换的 key），与页面文案“API Key 将加密传输，不会以明文保存”直接矛盾。
- 修复：加载时**不回填** `aiApiKey`（跳过该键），保存时字段为空则不下发该键并让后端保留旧值（需后端配合按键合并，或前端先 GET 旧值合并后再 PUT）；同时修正页面文案。

### BUG-6 [P2] 发布/提审/回退确认框取消时产生未处理的 Promise 拒绝
- 文件/行号：
  - `apps/admin/src/views/page-builder/composables/usePageEditor.ts:353`（`handlePublish` 中 `await ElMessageBox.confirm(...)` 无 catch；对比 `handleApplyMini:313-319`、`handleApplyH5:334-339` 都有 `try/catch { return }`）
  - `apps/admin/src/views/mini-program/settings.vue:324、335、346`（`handleSubmitAudit`/`handleRelease`/`handleRevert`）
- 问题：用户点击取消/关闭时 confirm 以 'cancel' reject，事件回调 Promise 被拒绝，Vue 每次都会走 errorHandler 打印 "Unhandled error during execution of native event handler"（console 报错噪音，属高频常规操作）。
- 修复：统一包一层 `try { await ElMessageBox.confirm(...) } catch { return }`（与 handleApplyMini 的既有写法一致）。

### BUG-7 [P2] 手动保存与自动保存可并发携带相同 expectedVersion，必然一方 409，误报“页面已被其他管理员修改”
- 文件/行号：`apps/admin/src/views/page-builder/composables/usePageEditor.ts:87-110`（watch 中保存期间仍会重设 autoSaveTimer）、`253-277`（handleSave 只清 timer，不能撤回已在途的自动保存请求）、`447-452`（handleSaveError）
- 问题：自动保存请求在途时用户点保存（或反向），两个 `saveDraft` 携带同一 `expectedVersion` 并发到达，乐观锁必拒绝其一；被拒的自动保存走 `handleSaveError(e, true)`，把 `editorState` 置为 `save_failed/conflict` 并弹“页面已被其他管理员修改，请刷新后重试”，纯属误报。无任何 in-flight 去重/串行化守卫。
- 修复：引入 `saveInFlight` 标志或在发起保存前 `if (saving.value) return`，自动保存回调检测到手动保存在途时仅重置定时器。

### BUG-8 [P2] useEditorHistory 的持久化 key 在 setup 时固化，新建页面保存获得真实 id 后历史持久化始终失效
- 文件/行号：`apps/admin/src/views/page-builder/composables/useEditorHistory.ts:15-21`；调用方 `usePageEditor.ts:77-80`（`useEditorHistory(blocks, pageInfo.id)`，此时新建页 `pageInfo.id === ''`）；`usePageEditor.ts:423-445`（applySaveResult 只更新 `pageInfo.id`，不会更新 storageKey）
- 问题：`storageKey` 为空时 `persistHistory`/`clearPersistedHistory` 全部 no-op。新建页面首次保存后拿到真实 id，但 key 仍是 `''` → A7 修复声称的“历史栈持久化到 sessionStorage，刷新后不丢”对新建页面完全无效（且发布后 `clearPersistedHistory` 也无法清理）。
- 修复：将 `storageKey` 改为 computed：`const storageKey = computed(() => pageIdGetter?.() ? prefix + pageIdGetter() : '')`，或在 applySaveResult 更新 id 后重建 storageKey。

### BUG-9 [P2] loadVersions 无 catch：版本列表接口失败产生未处理拒绝，且对话框空数据无提示
- 文件/行号：`apps/admin/src/views/page-builder/composables/usePageEditor.ts:375-389`
- 问题：`loadVersions` 只有 `try/finally` 没有 catch，`pageBuilderApi.versions` 失败时 rejection 沿 `openVersionHistory`（@version-history 事件）抛出；对话框已 `versionHistoryVisible = true`，用户看到“暂无版本记录”假象，无错误提示、控制台未处理拒绝。
- 修复：`try { versions.value = result.list || [] } catch { ElMessage.error(t('加载版本失败')) } finally { versionsLoading.value = false }`。

### BUG-10 [P2] 用户列表“禁言/解除禁言”无确认框且无错误处理，失败静默
- 文件/行号：`apps/admin/src/views/users/index.vue:134-139`
- 现有代码片段：
  ```ts
  const handleMute = async (row: TableRecord) => {
    const newState = row.userState === 1 ? 0 : 1
    await adminApi.updateUserState(String(row.userId), newState)   // 无 try/catch
    ElMessage.success(t('操作成功'))
    crudRef.value?.refresh()
  }
  ```
- 问题：与同文件 `handleStateChange`（有确认+catch）不对称。封禁有二次确认而禁言（同样是处罚性操作）没有；接口失败时 rejection 未捕获（Vue errorHandler 报错），页面无任何失败反馈，用户误以为已禁言。
- 修复：补 ElMessageBox.confirm 与 try/catch（catch 中 `e !== 'cancel'` 时 `ElMessage.error(t('操作失败'))`），失败不刷新列表。

### BUG-11 [P2] 富文本工具栏“文字颜色/对齐”按钮全部无效：其产物被 sanitize 白名单剥除
- 文件/行号：`apps/admin/src/views/page-builder/rich-text-editor.vue:85-93`（foreColor）、`33-53`（justify*）、`176-183`（onInput 立即 sanitize 重写 innerHTML）；`renderers/shared.ts:30-33`（ALLOWED_TAGS 无 `font`、ALLOWED_ATTR 无 `style`）
- 问题：`execCommand('foreColor')` 产生 `<font color>`、`justifyLeft/Center/Right` 产生 `style="text-align:..."`，二者均不在 DOMPurify 白名单内。每次输入/失焦 `onInput` 都会用净化结果重写 `editorRef.innerHTML`，颜色标签被剥（只剩文字）、对齐样式被删——三个对齐按钮和调色板按下后毫无效果，且 innerHTML 重写导致光标位置重置。注意富文本正是通过此编辑器写入公告与装修页，属真实功能缺陷而非风格问题。
- 修复：将 `foreColor` 改为 `formatBlock`/class 方案（如包一层 `<span class="c-xxx">` 并把 `class` 保留在白名单），或把对齐信息落到允许的属性/标签（如 `<div align>` 或预定义 class），保证“编辑器产出 ⊆ sanitize 白名单”。

### BUG-12 [P2] 勋章保存/颁发/撤销无防重复提交，双击造成重复创建与重复颁发
- 文件/行号：`apps/admin/src/views/user/badges.vue:229-247`（handleSave 无 saving 守卫，创建勋章可双击两条）、`275-298`（handleAward/handleRevoke 无 loading，快速连点多次调用 `awardBadge`）
- 问题：三处均为 async 请求但按钮无 `:loading`、函数无 in-flight 标志；后端 award 未承诺幂等（`POST /v1/admin/badges/award`），重复点击可能给用户重复颁发/重复创建同名勋章。
- 修复：增加 `saving/awarding` ref，进入时置位、finally 复位，按钮 `:loading`；或对点击做节流。

### BUG-13 [P2] 认证审核页“搜索姓名/学号”完全无效：keyword 参数后端不存在
- 文件/行号：`apps/admin/src/views/users/verification-review.vue:38-43`；后端 `AdminCertificationController.list:41-49`（仅声明 `page/pageSize/schoolId/state`，无 `keyword`）
- 问题：前端把 `keyword` 拼进 query，后端 `@RequestParam` 未声明该参数直接忽略（Spring 对未知参数不报错），请求“成功”返回未过滤列表。用户输入学号点“查询”以为已筛选，实际全部数据照旧展示，极易据此做出错误审核判断。
- 修复：前端先做客户端过滤（对已加载页的 `realName/stuNum` 过滤并明示“本页筛选”），或后端 `/list` 增加 keyword 支持；两者择一，至少去掉无效交互。

### BUG-14 [P2] decoration 预览直接 `JSON.parse(schema)`，未走 parsePageSchema，对象格式/非法 schema 时预览错乱
- 文件/行号：`apps/admin/src/views/mini-program/decoration.vue:178-184`
- 现有代码片段：
  ```ts
  previewBlocks.value = res.schema ? JSON.parse(res.schema) : []
  ```
- 问题：编辑器加载路径（usePageEditor.loadPage:238-241）统一使用 `parsePageSchema`（可处理 `{schemaVersion,blocks}` 对象格式与非法 JSON，`packages/page-renderer-schema/src/validation.ts:112-219`），而 decoration 预览裸 `JSON.parse`。当 schema 为对象格式（该格式是 schema 包显式支持的存量格式）时 `previewBlocks` 变成对象，`v-for` 遍历其属性值，`block.type` 为数字/数组，BlockRenderers 落入“未知组件”分支渲染乱码；schema 为非法 JSON 时虽被 catch 但只能整单报错。同一份数据两条解析路径行为不一致。
- 修复：与编辑器保持一致：
  ```ts
  const parsed = parsePageSchema(res.schema || '[]')
  previewBlocks.value = parsed.ok ? parsed.schema!.blocks : []
  if (!parsed.ok) ElMessage.warning(t('页面数据格式异常'))
  ```

### BUG-15 [P2] 删除配置/勋章的 catch 吞掉真实接口错误，删除失败无任何提示
- 文件/行号：
  - `apps/admin/src/views/settings/config.vue:460-468`（`deleteBbsConfig`：`catch { /* cancelled */ }`）
  - `apps/admin/src/views/user/badges.vue:259-267`（`handleDelete`：`catch { /* cancelled */ }`）
- 问题：ElMessageBox 取消与 `bbsConfigApi.delete/deleteBadge` 的真实失败（403、404、网络错误）走同一个 catch 且不区分。删除失败时无任何报错、列表也不刷新，管理员以为删掉了，敏感配置/勋章实际仍生效。
- 修复：参照同目录 `schools.vue:220-222` 的写法：
  ```ts
  } catch (e) { if (e !== 'cancel' && e !== 'close') ElMessage.error(t('删除失败')) }
  ```

---

## 复核说明（自证要点）
- BUG-3/BUG-13/BUG-5 均以 `api/modules.ts` 的实际 URL/参数与后端 Controller 签名逐字段比对确认。
- BUG-2 以 `UserSchool` 实体（stuNum/idCardUrl/createTime）与前端 prop 一一比对确认。
- BUG-4 的双路径推历史（立即 push + deep-watch 防抖 push）在 `usePageEditor.ts` 与 `useEditorHistory.ts` 源码中均有直接证据，且 pushHistory 无去重。
- 已排除的疑似项（避免误报）：pay-config.vue 敏感字段 `****` 回填会被后端 `contains("****")` 过滤，不构成覆盖；Element Plus 2.14.3 未开启 `distinguishCancelAndClose` 时 cancel/close 都 reject 'cancel'，故 `e !== 'cancel'` 判断（list.vue/announcements.vue/users index.vue）不误报；operation-config 的 `formRef.validate(cb)` 在带回调时不会 reject（已核对安装版 element-plus 源码）；el-select clearable 清空值为 `undefined`，operation-config 校区筛选不受影响；badges.vue state 0=启用与后端 `Badge::getState, 0` 口径一致。

## 已覆盖文件清单
mini-program：decoration.vue、pay-config.vue、settings.vue、mini-program-views.spec.ts
page-builder：block-renderers.vue、editor.vue、icon-picker.vue、link-picker.vue、list-editor.vue、list.vue、rich-text-editor.vue、components/ComponentSidebar.vue、components/EditorToolbar.vue、components/PropsPanel.vue、components/VersionHistoryDialog.vue、composables/useEditorHistory.ts、composables/usePageEditor.ts、registry/advanced-components.ts、registry/basic-components.ts、registry/business-components.ts、registry/common-props.ts、registry/index.ts、registry/layout-components.ts、registry/media-components.ts、registry/types.ts、registry/utility-components.ts、renderers/CardBlocks.vue、renderers/LayoutBlocks.vue、renderers/ListBlocks.vue、renderers/MediaBlocks.vue、renderers/TextBlocks.vue、renderers/shared.ts、block-renderers.spec.ts、block-renderers-supplement.spec.ts、editor-views.spec.ts、list-editor.spec.ts、page-builder-views.spec.ts、props-panel-coverage.spec.ts、rich-text-editor-coverage.spec.ts、components/PropsPanel.spec.ts、composables/useEditorHistory.spec.ts、composables/usePageEditorDeep.spec.ts、composables/usePageEditorSupplement.spec.ts、registry/registry.spec.ts、renderers/CardBlocks.spec.ts、renderers/LayoutBlocks.spec.ts、renderers/ListBlocks.spec.ts、renderers/MediaBlocks.spec.ts、renderers/TextBlocks.spec.ts、renderers/shared.spec.ts
settings：announcements.vue、config.vue、logs.vue、operation-config.vue、schools.vue、announcements-views.spec.ts、operation-config-coverage.spec.ts、operation-config-views.spec.ts、schools-coverage.spec.ts、settings-views.spec.ts
share-config：index.vue、share-config-views.spec.ts
user：badges.vue、badges-interactions.spec.ts
users：index.vue、roles.vue、verification-review.vue、other-views.spec.ts、users-views.spec.ts
（共 61 个文件，全部逐一完整阅读）

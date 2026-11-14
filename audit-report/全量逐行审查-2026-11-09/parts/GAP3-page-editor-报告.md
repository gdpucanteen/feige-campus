# GAP3 page-editor 低代码编辑器逐行审查报告（L1）
> 审查范围：`apps/admin/src/v2/views/page-editor-v3/index.vue`、`.../index.spec.ts`、`apps/admin/src/v2/views/login/index.vue`；3 文件 / 7231 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 3 文件，完整读 3，部分读 0，未读 0
  - `index.vue`：4434 行（实读至末行 `</style>`，read_to_line=4434）
  - `index.spec.ts`：2035 行（实读至末行 describe 闭合，read_to_line=2035）
  - `login/index.vue`：762 行（实读至末行 `</style>`，read_to_line=762）
  - 三文件合计 7231 行，本单元实读至末行，缺口 0
- 发现：P0 0 / P1 0 / P2 3 / P3 3；A 3 / B 1 / C 2
- 一句话判断：编辑器主链路（草稿/发布/乐观锁/409/修订回载/素材上传）闭环扎实、测试覆盖密；但存在两处重复提交窗口（发布在途按钮可点、登录 Enter 可绕过禁用），以及一处已自曝的同源 iframe 令牌读取残留风险，上线前需补守卫。

## 2. 最致命的 3 条（带 file:line）
1. **[GAP3-P2-003]** `page-editor-v3/index.vue:353-374,410-419` — 画布 iframe 与管理端同源、不加 sandbox，H5 预览产物中可被学生侧输入影响的脚本可读 parent sessionStorage 里的 `v2_access_token`/`v2_refresh_token`。代码注释已明确承认该残留风险并列出两条治本路径（独立 origin / HttpOnly Cookie），但当前仍暴露。
2. **[GAP3-P2-001]** `page-editor-v3/index.vue:3831,3845-3866` — `persistDraft()` 的 `finally` 在 3831 行已把 `saving=false`，但 `saveAndPublish()` 随后才在 3861 行 `await releasePage(...)`；这期间发布按钮 `:disabled="saving"`（93 行）已点亮，连点/Ctrl+S 会再走一遍 persistDraft → 多 append 一条草稿修订并重复发布。
3. **[GAP3-P2-002]** `login/index.vue:89,139,438-449` — `signIn()` 顶部无 `if (phase==='submitting') return`；按钮虽 disabled（139 行），但验证码框 `@keyup.enter="signIn"`（89 行）与表单 `@submit.prevent`（61 行）在 submitting 相位仍可触发并发登录请求，提前消耗一次性验证码并可能放大 LOGIN_LOCKED。

## 3. 逻辑正确性判读

### 状态机 / 并发幂等
- **草稿保存**：`saveDraft()`（3835）顶部 `if (!page.value || saving.value) return`；`persistDraft()`（3769）二次校验 `saving`；按钮 `:disabled="saving || !selectedPageRoute"`（89）。create→append 两阶段正确，`expectedVersion` 用 `serverVersion`（模板头乐观锁）而非 `revision`（草稿修订号），注释 3795-3798 明确区分两条计数线，测试 284-299 钉住"version 缺位不拿 revision 顶替"。
- **409 冲突**：3815-3827 弹确认框，确认则 `loadExistingDraft` 重读 head，取消则保留本地修改。测试 356-407 双分支覆盖。
- **发布**：`saveAndPublish()`（3845）先 `persistDraft({requireValid:true})`，校验错误阻断发布（测试 301-319）；`draft.version===null` 时不发布只 warning（3856-3859，测试 284-299）。**但存在 P2-001 所述的在途窗口**。
- **回滚/载入修订**：`onLoadServerRevision`（4000）与 `onLoadSavedPoint`（4063）都走 `loadFromJson` → 置 dirty → 需再保存才落库，不静默覆盖；`serverVersion` 载为历史 revision 的 version，再保存时若 head 已前移会吃 409。设计正确。
- **删除**：本编辑器无删除/下架/归档入口（见 P3-001）。

### 金额账务
- 本切片不涉及金额。

### 租户越权
- 管理端编辑器本身需登录态；`form-submit` 字段映射在 3556-3558 行用 `FORBIDDEN_PARAM_NAMES` 前端即时拒绝 `schoolId` 等租户上下文字段（测试 940-956），与服务端 `checkAction` 同名。前端拒绝不替代后端，但已做早暴露。
- 画布消息事件全部经 `isTrustedPreviewMessageEvent` 校验 origin + source（1810-1818），测试 781-795 钉住跨源消息被丢弃；`acceptCanvasTap` 内每个消息分支再校 `data.sourceId !== previewSourceId`（1763/1770/1777/1789/1796）。

### 失败态与降级
- **画布存活探测**：1696-1705 超时切 fallback 画布，显式横幅提示"预览服务未连接"，保存/发布不受影响；回切后自动补发文档与选中（1708-1719）。测试 1709-1781 覆盖。
- **listPages 失败**：1843-1847 不静默清空，ElMessage.warning（测试 646-654）。
- **素材库加载失败**：3248-3249 显示"素材库载入失败"；预览 404/409 分别给可读文案（3188-3191）。
- **localStorage 配额/隐私模式**：收藏/最近/自动保存/保存点全部 try-catch 静默降级（1499-1508、3946-3948、4128-4130），不阻塞编辑。
- **登录登出失败**：signOut 即使 API 失败也清本地令牌（493-498），避免残留废令牌。

### 契约一致性
- 视图层调用：`createPageDraft({slug,name,schema})`、`appendPageDraft(id,{schema,expectedVersion})`、`releasePage({pageId,action:'PUBLISH',targetVersion:revision,expectedVersion:version})`、`createMedia({fileName,mimeType,sizeBytes,checksumSha256,purpose:'CONTENT_IMAGE'})`。字段命名与测试断言（251-254、275-278、1663-1668、1617-1622）一致。
- 是否与 `packages/api-contract/openapi.yaml` 逐字段一致属跨文件对账（L2/契约切片），本切片只确认视图层未自行杜撰字段名、未 mass-assignment（props 写入走 `updateNodeProps(key,value)` 单键）。

### 可观测性
- 关键失败均有 ElMessage；发布失败带 reason（3870-3872）；409 有确认框。无 console.log 调试残留。

### 测试质量
- 2035 行 spec，约 60+ 用例，覆盖模板新建/插入/保存/409/发布失败/pageId 载入/快捷键/iframe origin 校验/no_opener/JSON 导入/结构化数组/i18n 回退/素材预览与上传/审核模式/visibleWhen/数据绑定/保存点裁剪/服务端修订/批量样式/画布 fallback/历史回退。断言落到 data-test 钩子与 mock 调用参数，非空跑。
- **测试盲区**：无针对"发布在途 saving=false 窗口"的用例；无登录页 Enter 键并发用例（登录页本切片无 spec）；无上传文件大小/类型拒绝用例。

## 4. 功能完备性缺口
| # | 缺口 | 工作量 | 上线前必须 |
|---|------|--------|-----------|
| 1 | 发布在途重复提交窗口（P2-001） | 0.5 人日（把 saving 锁延到 releasePage finally + 补测试） | 是 |
| 2 | 登录 Enter 绕过 disabled（P2-002） | 0.2 人日（signIn 顶部加守卫） | 是 |
| 3 | 同源 iframe 令牌读取（P2-003） | 需后端/架构：独立预览 origin 或 refreshToken HttpOnly Cookie，估 3-5 人日 | 上线前需有临时缓解（如预览 origin 隔离），否则管理端令牌可被 C 端内容脚本窃 |
| 4 | 无下架/归档/删除页面（P3-001） | 需 PM 拍板是否需要；如需要 releasePage 加 UNPUBLISH + 二次确认按钮，1-2 人日 | 否（初期可手工下架） |
| 5 | 上传前端无大小/MIME 硬校验（P3-002） | 0.5 人日 | 否（后端应兜底） |

## 5. findings 明细
见 `GAP3-page-editor-findings.csv`。

## 6. 覆盖账本摘要
三文件全部完整读至末行，无部分读、无未读。详见 `GAP3-page-editor-ledger.csv`。

## 7. 旧结论复核
本切片未携带旧报告条目；代码注释中自陈的 P2-1（跨源消息校验）、P3-2（version 不拿 revision 顶替）、P3-3（listPages 失败不静默）均已回码验证成立，对应测试存在。

## 8. 死代码与半成品清单
- 本切片三文件均有明确路由/挂载路径（编辑器路由 /v2/page-editor-v3、登录路由 /v2/session），无死代码。
- `styleSwatch`（2021）与 `colorSwatchOf`（2933）是同一函数的两个名字，后者仅一行转调前者——轻微重复，P3 整洁度，不报 finding。

## 9. 本次审不出结论的问题
- **undo/redo 栈是否封顶**：视图层 `historyEntries` 来自 `useLowcodeDocument`（`composables/useLowcodeDocument.ts`，本切片范围外），是否有 MAX_HISTORY 裁剪未能在本切片确认。长会话内存增长风险需切到该 composable 复核。
- **schemaVersion 迁移**：`loadFromJson` 的版本迁移/向后兼容逻辑同在 composable 内；视图层只断言 `schemaVersion==='3.0'`（测试 254）。旧版本草稿（如未来 3.1）是否自动迁移未能在本切片确认。
- **上传文件的后端校验**：前端无大小/MIME 硬校验是否被后端 createMedia 严格兜底，需后端切片/C 类环境验证。
- **同源 iframe 风险的真实可利用性**：取决于 C 端 H5 渲染管线是否对富文本/图片 alt/JSON 内容做转义，需 L3 运行时与 L4 对抗复验。

## 10. 自检（抽 3 条 finding 回读核对行号）
1. **GAP3-P2-001**：回读 3830-3832 `} finally { saving.value = false }` 与 3860-3866 `try { const receipt = await releasePage({...`，确认 saving 在 releasePage 在途已释放。成立。
2. **GAP3-P2-002**：回读 89 `@keyup.enter="signIn"`、139 `:disabled="phase === 'submitting' || lockSecondsLeft > 0"`、438-449 signIn 顶部无 submitting 守卫。成立。
3. **GAP3-P3-002**：回读 3276 `const UPLOAD_ACCEPT = 'image/png,image/jpeg,image/webp'`、3278-3318 onUploadFileChange 全文，确认无 `file.size` 上限判断、无 `file.type` 与 UPLOAD_ACCEPT 的程序比对。成立。

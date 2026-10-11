# 低代码页面编辑器（V3）

> 定位：管理端（`/editor-v3`，路由 `V2PageEditorV3`）的低代码页面搭建器。模板实例化 → 页面树/画布/属性/校验 → 事件动作与数据绑定编排 → 草稿乐观锁保存 → 页面发布(V2)发布。
> 本文只描述当前事实与已登记缺口；未在 staging 实测的能力显式标注。

## 1. 能力总览

| 能力 | 入口/位置 | 说明 |
|---|---|---|
| 模板实例化 | 新建页 | 只能从版本化模板创建（冻结快照，不随模板演进隐式变化）；不允许空白页 |
| 页面树 / 组件面板 / 属性面板 | 工作台三列 | 完全由 `component-registry` 派生（33 组件 × 分类/目标端/propsSchema/styleSchema/eventSchema），无协议外硬编码表单 |
| 结构化数组编辑器 | 属性面板 | itemSchema 为扁平标量对象的数组字段（slides/items/images）逐项增删排序；looseObj 数组与 object 字段走 JSON textarea（坏 JSON 拒绝、保留用户输入） |
| 字段描述 | 属性面板"？"标 | `LowcodeJsonSchemaNode.description` 运营注记，悬浮透出（字段级 + 条目级） |
| 事件与动作编排 | 属性面板（选中节点） | 8 种注册动作；表单由 `action-registry` 派生（navigate 按 target 联动裁剪字段、action-ref 排除 login-gate 续链）；引用已有动作不改本体；删除被引用动作被拦截；新建+绑定单条撤销 |
| 数据绑定 | 属性面板"数据绑定" | 4 个白名单数据源（`data-source-registry`）；来源字段/写入目标双向白名单（组件 `fieldMappingTargets`）；逐节点唯一，再存即覆盖 |
| 嵌套布局（3.1） | 组件面板"容器" + 页面树 | `container` 组件携带递归 `nodes`（schemaVersion 3.1，深度上限 4 层、子节点计入总量上限）；树缩进渲染、面板点击默认插入选中容器、树/画布双端拖拽（树：行上半=行前/下半=入容器；画布：同语义，落点经 `lowcode-v3-move` 消息由编辑器核心执行，子树守卫拦截非法移动）；容器不可移入自身子树；渲染端递归渲染（vertical/horizontal） |
| 画布可视化缩放 | 画布选中节点右下角手柄 | 仅当组件 styleSchema 允许 width/height 时出现；拖拽实时预览，松手经 `lowcode-v3-resize` 消息（px，守卫校验）写入 style.width/height——与属性面板同一条校验链 |
| 素材 ID 预览 | 结构化编辑器 assetId 字段 | 调 `GET /api/v2/media/{id}/download-url` 换签名地址渲染缩略图，验证 ID 存在性（404/403 可读提示）。**注意：admin token 对该端点的授权未在 staging 实测** |
| 素材库选择器 | 结构化编辑器 assetId 字段"素材库" | `GET /api/v2/admin/media`（本租户 APPROVED、未隔离、未删除的元数据，游标分页）点选回填 assetId；**支持编辑器内直传新素材**（createMedia → MinIO PUT → complete，过审后进列表；staging 全生命周期已实测） |
| 服务端修订历史 | 属性面板"服务端修订" | `GET /api/v2/admin/pages/{pageId}/revisions`（修订线元数据，最新在前）+ `GET .../revisions/{revision}`（按修订读取含 schema）；载回后置脏，响应的 version 是当前模板头乐观锁，保存即干净追加新修订。**staging 未实测** |
| 画布 | 工作台中列 | 同源 iframe 复用小程序 H5 预览渲染器（`embed=1` 紧凑模式）；点击节点回传选中（`lowcode-v3-tap`），选中变化回推高亮（`lowcode-v3-select`）；通道为 BroadcastChannel + popup window postMessage（targetOrigin 同源，消息接收端做 schema 重校验 + sourceId 门禁 + revision 单调） |
| 校验闸门 | 校验面板 + 保存 | `validateLowcodePageSchema`（语义/危险内容深扫/体积）+ `checkSchemaAgainstRegistry`（组件/事件/绑定面交叉）双校验；有错误阻断保存 |
| 撤销/重做 | 工具栏 / Ctrl+Z·Y | 结构共享（copy-on-write）历史：撤销栈存对象引用，undo/redo O(1)；同键连续修改（如颜色拖动）合并为一条记录；上限 50 |
| 自动保存 | 全局 | 编辑去抖 1s 写 localStorage（含服务端乐观锁版本），保存成功即清除；重新打开可恢复（置脏） |
| 本地保存点 | 属性面板"保存点（本机）" | 每次保存留快照（revision/version/时间/schema），每页 10 条；载回后置脏，再保存即新修订（append-only）；携带快照时乐观锁版本，head 前移则 409。**仅本机浏览器有效** |
| 保存 / 发布 | 工具栏 | 草稿乐观锁（`PUT .../drafts` expectedVersion，409 提供一键重读）；发布复用 `releasePage`（PUBLISH 指向草稿 revision） |
| 快捷键 | 全局 | Ctrl/Cmd+Z 撤销、Shift+Z / Ctrl+Y 重做、Ctrl/Cmd+S 保存、Ctrl/Cmd+D 复制、Delete/Backspace 删除选中 |

## 2. 协议件与同步测试（`packages/api-contract`）

| 件 | 权威约束 | 同步守卫 |
|---|---|---|
| `page-schema-v3.ts` | Page Schema v3 语义校验（红线：脚本/SQL/任意 URL/租户覆盖永不入 Schema） | `tests/page-schema-v3.spec.ts` 与 openapi 双向同步用例 |
| `component-registry.ts` | 33 组件 manifest；`LowcodeJsonSchemaNode`（含运营 `description`，纯展示元数据） | `tests/component-registry.spec.ts`（关键字段 description 不允许清空） |
| `action-registry.ts` | 8 种动作表单描述 | `tests/action-registry.spec.ts` 与校验器 `ACTION_TYPES/ACTION_RULES` 集合/必填/允许字段逐一比对 |
| `data-source-registry.ts` | 4 数据源白名单（仅 GET `/api/v2/**`，租户面由服务端身份上下文决定） | `validateSchemaDataSources` + 模板自检 |
| `preview-channel-v3.ts` | 文档消息 + select/tap 控制消息 | `tests/preview-channel-v3.spec.ts` |

编辑器改动协议消费方式时必须先跑契约包全套（`packages/api-contract` vitest）。

## 3. 开发与调试

- 管理端 dev：`pnpm dev:admin`（3100）。画布/预览宿主页 `/editor-preview-v3` 由小程序 H5 dev server（Taro 默认 10086）提供，admin vite 已代理，目标可用 `V2_LOWCODE_PREVIEW_TARGET` 覆盖；staging 由 nginx 同域路由。
- 预览通道同源假设：编辑器以相对路径打开弹窗/iframe，BroadcastChannel 天然同源；跨源部署形态不被支持（接收端会拒绝）。
- 测试：`apps/admin` 内 `npx vitest run src/v2/views/page-editor-v3`（文档核心 20+ / 视图 / 面板 / 预览同步）；协议包在 `packages/api-contract` 内全套 vitest。门禁：`assert-v2-only`、`check-contract-sync`。

## 4. 已知边界与缺口台账

| 缺口 | 现状 | 需要什么 |
|---|---|---|
| 素材预览授权（已闭环 + 审核通道已拍板落地） | `GET /api/v2/admin/media/{mediaId}/download-url`（SCHOOL_ADMIN/PLATFORM_ADMIN + 本租户 + 仅 APPROVED，编辑器普通预览）不变；**2026-10-08 产品拍板新增审核通道** `GET /api/v2/admin/media/{mediaId}/audit-url`：不限 APPROVED（待审/已拒/隔离可看），每次签发写 `operation_audit`（动作码 `media.audit-preview`，含媒体当时审核态，拒绝也留痕），响应回带 `moderationState`；编辑器素材行新增"审核模式"开关分流两通道，响应过 `AdminStateVocabulary` 出参闸并登记值域。staging 实测：未接 OSS 时两通道均 fail-closed 503（降级语义正确） | 无剩余工程项；签名成功路径待 staging 接线 OSS profile |
| 画布自由定位（已闭环，schema 3.2） | 2026-10-08 落地并 **staging 端到端实测通过**：3.2 absolute 草稿过 v3 发布预检落库（r6）→ PUBLISH 受理 → runtime 返回 `schemaVersion=3.2 + direction:absolute + left/top` → 恢复原发布（r2/3.0）；五层同步（TS 校验器/注册表/openapi/Java 预检/渲染端/编辑器），`upgradeSchemaVersion` 逐级升版，纯 3.0/3.1 文档零影响。证据：`audit-evidence/lowcode-editor-20261008/RESULTS.md` | 无剩余工程项 |
| 条件显隐（visibleWhen 闭环，2026-10-08） | Schema 冻结件预留的能力补齐端到端：契约包新增双端共享求值器 `visible-when.ts`（缺席语义：eq/ne 判不成立、not_exists 判成立）；运行时 `buildRegions` 对**有数据 overlay** 的节点按条件剔除（fail-open：数据未达/绑定失败/未绑定一律保留，数据故障不放大成内容缺失；字段路径限组件绑定面）；编辑器属性面板新增"显示条件"编辑器（字段路径/判定/比较值，`updateNodeVisibleWhen` 白名单守卫），核心层可撤销。测试：契约 4 例 + mini 1 例（剔除/fail-open）+ 核心层 1 例 + 面板 1 例全绿 | 运维提示：字段路径受组件绑定面白名单约束（如 data-list 仅 `props.items`） |
| 全组件自由选中与拖拽（2026-10-08） | **选中**：画布内全部组件节点（含受控业务组件、嵌套子节点、数据组件）点选/树选双通道；**拖拽**：流式容器内 HTML5 拖排序 + 拖入容器（含嵌套），absolute 容器内**整节点指针自由拖拽**（按住任意位置，不限移动手柄；纯点按仍走选中链路，嵌套时最内层节点接管）；11 个窄 styleSchema 组件（icon/divider/spacer/badge/tabs/loading-state/load-more/activity-countdown/signup-entry/product-gallery/product-purchase-entry）补齐 `left/top`，契约级断言钉住"全部登记组件 styleSchema 必含 left/top" | 无剩余工程项 |
| 发布后立即生效（实测闭环，2026-10-08） | 服务端 runtime 端点**直查库无缓存**（template → publishedRelease → revision），发布落库后下一次 GET 即返回新 releaseId/schema；mini 端 `useDidShow` 每次显示刷新 + 以 **releaseId**（不可变发布单 ID）为换版键。**本地栈实测**：append r9 → PUBLISH → 同秒级 GET runtime 返回 revision=9 且含标记节点 → 恢复 r8 后 runtime 复原。证据：`audit-evidence/lowcode-effective-20261008/RESULTS.md` | 无剩余工程项（已在页面内的用户于下次 didShow 感知换版，无推送通道属既有边界） |
| 旧运行时兼容 | staging 实测证据按镜像代际区分：20261005 旧 tag 镜像对 3.1 fail-closed（端到端实证）；现行 local 镜像（20261007 树构建）接受 3.1/3.2（3.2 端到端通过，2026-10-08） | 运行时随小程序发版后自然收窄；发布前确认目标端版本 |
| i18n（已闭环） | 2026-10-08 完成：脚本侧 ElMessage/ElMessageBox/校验消息全部替换为 `pe('messages.*')`，locale `admin.v2.pageEditor.messages` 键位（zh-CN 权威 + en-US 对齐），zh/en 键位 parity 校验通过。**2026-10-12 追加两轮**：①核心层 `useLowcodeDocument` 全部返回补 `code`（+`params`），视图经 `coreMsg()` 按键翻译（原 `message` 保留以兼容既有断言），服务端消息仍为中文权威；②`zh-TW` 全包（11 模块）简体残留清零（OpenCC `s2twp` + 术语回正），占位门禁扩展为四语言（en-US 无 CJK / ja-JP 无整句中文 / zh-TW 无简体残留），并接入 `turbo test` | 无 |
| Element Plus 视觉统一（已切换） | 2026-10-08 一次性完成：约 64 处表单控件切 EP（el-button/el-select/el-input/el-input-number/el-switch/el-color-picker + type=textarea），事件模型改 `:model-value` + 类型化 `@change`；模板卡片/素材卡片/隐藏文件输入按选型保留原生；画布 iframe 零 EP。测试以编辑器局部高保真 stub 保真 value 绑定与类型化事件，84/84 + admin 全量 593/593 + vue-tsc/eslint 零错误 | 视觉走查（真实浏览器目检）待随下次发版一并做 |

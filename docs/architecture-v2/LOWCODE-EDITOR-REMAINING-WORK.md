# 低代码编辑器 · 剩余工作执行文档

> 生成：2026-10-07。面向接手人：不需要了解本文件的产出历史，每项任务自包含。
> 前置：读 `docs/architecture-v2/LOWCODE-EDITOR.md` 了解能力总览与台账；读 `server-v2/feige-bootstrap/src/main/resources/db/migration/V7__community_operation_course_ai.sql` 了解 page_* 三表。
>
> 全部路径相对于仓库根目录。

## 执行状态（2026-10-08 第五轮更新 · 全组件自由选中与拖拽）

**全组件自由选中与拖拽（本轮交付）**：
- **选 中**：画布全部组件节点（含受控业务组件/嵌套子节点/数据组件）点选 + 页面树选双通道，审计确认无死角。
- **拖 拽**：流式容器 HTML5 拖排序/拖入容器（含嵌套）；absolute 容器升级为**整节点指针自由拖拽**——按住节点任意位置即可移动（不再限于移动手柄；`stopPropagation` 保证嵌套时最内层接管；不 preventDefault 使纯点按仍走选中链路，拖拽与点选互不挤占）。移动手柄保留为视觉锚点。
- **能力面**：11 个窄 styleSchema 组件（icon/divider/spacer/badge/tabs/loading-state/load-more/activity-countdown/signup-entry/product-gallery/product-purchase-entry）补齐 `left/top`，**契约级断言**钉住"全部登记组件 styleSchema 必含 left/top"——absolute 容器内任意组件可自由定位、样式面板全组件带坐标字段。
- 验证：契约 25/25（+1 全组件 left/top 断言）、mini lowcode 77/77（+1 整节点拖拽/点选互斥用例）、admin 87/87（panel 白名单断言随行为更新）、tsc/eslint 零错误。

**受控审计结论（控制链全闸闭合）**：编辑期每个变更操作自带白名单守卫（组件登记/事件白名单/动作类型登记/数据源与字段映射白名单）；保存闸 = `validateLowcodePageSchema`（结构/危险内容/预算/引用完整性）+ `checkSchemaAgainstRegistry`（组件登记/版本兼容/端红线/事件/propsSchema/styleSchema/children）errors 阻断；服务端闸 = 草稿追加与发布两次 `LowcodeSchemaPrecheck.requireV3Safe`（含 slug 一致性）；运行时未知版本/组件 fail-closed 走 fallback。失控注入（未知样式键/未登记事件/非法 props）在编辑器测试与 Java 预检测试中均有阻断断言。

**自定义能力补齐：visibleWhen 条件显隐端到端闭环**（Schema 冻结件预留、此前渲染端与编辑器双缺失）：
- 契约包新增双端共享求值器 `visible-when.ts`（缺席语义：eq/ne 判不成立、not_exists 判成立、未知 operator 保守 false；单测 4 例）；
- 运行时 `buildRegions` 对**有数据 overlay** 的节点按条件剔除——fail-open 边界：数据未达/绑定失败/未绑定一律保留（数据故障不放大成内容缺失）；字段路径受组件**绑定面白名单**约束（mini 用例 1：eq 状态门剔除 + fail-open 保留）；
- 编辑器属性面板新增"显示条件"编辑器（字段路径/判定四选/比较值；`updateNodeVisibleWhen` 白名单守卫：operator 枚举、eq/ne 必带值、exists/not_exists 禁值、fieldPath 受限形态；可撤销；核心层用例 1：守卫拒绝/落档/清除）；面板用例 1（添加→应用→保存携带→清除→保存归 null）。
- 验证：api-contract 145/145（+4）、mini lowcode 76/76（+1）、admin 87/87（+2）、vue-tsc/eslint 零错误、zh/en locale parity 1362 键对齐（visibleWhen 12 键 + audit 双通道后总量）。

| 任务 | 状态 | 证据 |
|---|---|---|
| 一 i18n 收尾 | **已完成（2026-10-12 追加收口，见下注）** | `messages` 66 键（zh-CN 权威 + en-US 对齐，zh/en parity 校验通过）；index.vue 脚本侧 ElMessage/ElMessageBox/校验消息/面板标题全部替换为 `pe('messages.*')`；doc 清单遗漏的 19 条 UI 字符串（未保存确认框、动作/绑定面板标题、params 校验、素材 409 等）一并补键收口。测试全绿，vue-tsc/eslint 零错误 |
| 二 自由坐标 3.2 | **已完成（含 staging 端到端 + Java 全量验收）** | 五层落地 + **staging 实测**：3.2 absolute 草稿过 v3 发布预检落库（r6）→ PUBLISH 受理 → runtime 返回 3.2/absolute/left-top → 已恢复原发布（r2/3.0）。**`mvn -B -ntp test -pl feige-web -am` 全量 1566 例全绿（0 失败 0 错误 0 跳过，2026-10-08，判据 740+）**。api-contract 契约测试全绿、admin 全量 593/593、mini 80/80。证据：`audit-evidence/lowcode-editor-20261008/RESULTS.md` |
| 三 素材预览授权 | **已完成（2026-10-08 产品拍板，审核通道落地）** | 新端点 `GET /api/v2/admin/media/{mediaId}/audit-url`：不限 APPROVED（待审/已拒/隔离可看），每次签发写 `operation_audit`（`media.audit-preview`，含当刻审核态，拒绝也留痕），响应回带 `moderationState` 并过 `AdminStateVocabulary` 出参闸（值域已登记）；编辑器素材行"审核模式"开关分流普通/审核两通道，回显审核态徽标；openapi + 生成类型 + contract.spec 路由/计数登记齐全。验证：contract.spec 35/35、api-contract 全包 141/141、check-contract-sync 通过（A 侧无断链差 0）、feige-platform 定向 19/19、admin 85/85 + vue-tsc/eslint 零错误。签名成功路径待 staging 接线 OSS profile（两通道现行均 fail-closed 503，语义正确） |
| 四 Element Plus | **已完成（一次性切换 + 真实浏览器走查）** | 约 64 处表单控件切 EP（含 `type="primary"` 主操作、`:model-value` + 类型化 `@change` 事件模型）；模板卡片/素材卡片/隐藏文件输入按选型保留原生；画布 iframe 零 EP。测试以编辑器局部高保真 stub（value 绑定 + 类型化 change）重写 DOM 断言，85/85 + admin 全量 593/593 全绿，vue-tsc/eslint 零错误。**视觉走查（真实浏览器，2026-10-08）**：生产构建 EP 按需解析正常（chunk 独立分包）；暗色主题下白底面板的文字对比度问题修复（`.pe3` 作用域固定 EP light 变量 + 工具栏白底面板化 + disabled 按钮直接色值覆盖）；el-select/el-input/el-input-number/el-switch/el-color-picker/left-top 字段全部实测渲染；en-US locale 实测生效。**本地画布联调的 mini 工具链适配（wds5 安全升级批次收尾）**：`pnpm patch` 修复 `@tarojs/webpack5-runner` 写死的 `https:false`（wds5 schema 拒绝，dev server 曾无法启动）；config 改 `compiler:{type:'webpack5',prebundle:{enable:false}}` 关闭产出坏 ESM 的依赖预打包；**剩余一项已于 2026-10-09 定位并修复**（原 2026-10-08 挂账已关闭）：prebundle 关闭后 watch 编译全绿、三个 bundle（runtime 51KB / taro 3MB / app 5.7MB）均正常服务，但 H5 运行时不挂载（`#app` innerHTML 恒空、`Taro` 全局未定义）。**根因**：Taro H5 默认 devtool 是 eval 系，而 `src/index.html` 的收敛 CSP（`script-src 'self' 'unsafe-inline'`，**不含 `'unsafe-eval'`**）会拦掉 webpack runtime 的 eval，且**无任何可见报错**（故此前误判为"内核运行时不兼容"）。**修复**：`config/index.ts` 的 `h5.webpackChain` 在 dev 下改 `chain.devtool('source-map')`——产物不内联 eval，CSP 不放宽，生产构建不受影响。原诊断里"Taro 4.3 内核与 webpack 5.104 / wds 5.2.6 运行时不兼容"的定性**不成立**，无需 wds 降级 override。**staging 同源形态本就不受影响**（nginx 服务 `pnpm build:h5` 产物） |
| 五 staging 复验 | **已完成** | 3.2 absolute 冒烟全链路（创建→预检→发布→runtime→恢复原发布→清理）+ 素材端点实测 + 账号三表清理，全部归档 `audit-evidence/lowcode-editor-20261008/`。运维发现（MembershipSelection STUDENT 优先、membership id v7/swap 口径）记入 RESULTS |

---

## 任务一：i18n 收尾（脚本侧 ElMessage 字符串替换）

### 背景

编辑器壳层 i18n 的**模板侧已全部替换完毕**（83/83 测试全绿），locale 键位已注入 `packages/i18n/src/locales/zh-CN/admin.json` 和 `en-US/admin.json`（命名空间 `admin.v2.pageEditor`，97 键）。剩余工作仅脚本侧 `ElMessage` / `ElMessageBox.confirm` / 校验消息中的中文硬编码。

### 现状

- 组件：`apps/admin/src/v2/views/page-editor-v3/index.vue`
- 已有：`const { t } = useI18n()` 和 `pe()` 快捷函数（省略 `admin.v2.pageEditor.` 前缀）
- locale：`packages/i18n/src/locales/zh-CN/admin.json` 路径 `admin.v2.pageEditor`（97 键已就位）
- 测试 mock：`index.spec.ts` 已 mock `vue-i18n` 用真实 zh-CN 消息解析（中文断言不漂移）

### 操作

1. 在 `packages/i18n/src/locales/zh-CN/admin.json` 的 `admin.v2.pageEditor` 下新增 `messages` 子对象：

```json
"messages": {
  "inserted": "已插入 {id}",
  "insertFailed": "插入失败：目标不存在",
  "noRegion": "没有可插入的区域",
  "noTemplate": "请先从模板新建页面",
  "unregistered": "组件 {type} 不在注册表或版本不兼容",
  "eventNotAllowed": "事件 {event} 不在该组件声明的事件白名单内",
  "actionTypeUnregistered": "动作类型 {type} 未登记",
  "actionNotFound": "动作 {id} 不存在",
  "actionReferenced": "动作 {id} 仍被引用，请先解绑事件",
  "actionDeleted": "动作 {id} 已删除",
  "actionCreated": "已创建动作 {id}",
  "actionUpdated": "动作 {id} 已更新",
  "bound": "已绑定 {event} → {actionId}",
  "bindingSaved": "已绑定 {node} ← {source}",
  "bindingRemoved": "已解除 {node} 的数据绑定",
  "bindingNoMapping": "至少需要一条字段映射",
  "bindingFieldForbidden": "字段 \"{field}\" 不在数据源 {source} 白名单内",
  "bindingTargetInvalid": "写入目标 \"{target}\" 不在组件声明的绑定面 [{targets}] 内",
  "bindingNoEligibleNode": "页面中没有支持数据绑定的组件",
  "nodeMoved": "该目标位置不可用（如移入自身子树），已保持原状",
  "uploadSuccess": "上传成功，素材已可用",
  "uploadPendingReview": "上传成功（{state}）：审核通过后会出现在列表中",
  "uploadFailed": "上传失败，请稍后重试",
  "uploadFailedWithReason": "上传失败：{reason}",
  "assetPreviewNoId": "先填写素材 ID 再预览",
  "assetPreviewFailed": "素材地址解析失败，请稍后重试",
  "assetNotFound404": "素材不存在（404）",
  "assetForbidden403": "无权访问该素材（403）",
  "assetLibraryLoadFailed": "素材库载入失败，请稍后重试",
  "jsonInvalid": "不是合法 JSON：{reason}",
  "validationBlocked": "存在 {n} 个校验错误，保存被阻断；请先处理校验面板",
  "draftSaveFailed": "草稿保存失败，请稍后重试",
  "draftConflict409": "草稿版本冲突（409）：本地修改仍保留",
  "draftConflictConfirm": "服务端已有更新的草稿版本。重新载入将丢弃本地修改，是否重读？",
  "draftConflictConfirmTitle": "版本冲突",
  "draftConflictConfirmOk": "重读最新草稿",
  "draftConflictConfirmCancel": "保留本地修改",
  "draftSaved": "草稿已保存（revision {revision}）；发布请使用「保存并发布」或页面发布(V2)",
  "pageKeyNotRegistered": "页面标识不在服务端路由注册表中，无法保存",
  "pageKeyNotRegisteredShort": "页面标识未注册，不能保存",
  "publishAccepted": "发布已受理（revision {revision}，状态 {state}）；运行时将按发布事件切换",
  "revisionLoadSuccess": "已载入修订 r{revision}，保存后将作为新修订",
  "revisionLoadFailed": "修订载入失败",
  "revisionSchemaMissing": "修订响应缺少 schema",
  "restoreSuccess": "已载入保存点 r{revision}，保存后将作为新修订",
  "restoreDiscarded": "已丢弃本地自动保存",
  "pageKeyMismatch": "页面标识与页面 slug 不一致"
}
```

2. 在 `index.vue` 的 `<script setup>` 中逐条替换（每条都给出精确的 old → new）：

| # | 原始 | 替换后 |
|---|---|---|
| 1 | `ElMessage.warning(result.message)` （insert 函数内） | 不改（result.message 来自核心层，中文权威） |
| 2 | `ElMessage.success(result.message)` （bindNodeEvent 成功路径） | 不改（同上） |
| 3 | `ElMessage.warning(result.message)` （bindNodeEvent 失败路径） | 不改 |
| 4 | 所有 `ElMessage.success(result.message)` / `ElMessage.warning(result.message)` | 不改（消息来自服务端/核心层，中文权威） |
| 5 | `ElMessage.error(\`存在 ${reportNow.errors.length} 个校验错误，保存被阻断；请先处理校验面板\`)` | `ElMessage.error(pe('messages.validationBlocked', { n: reportNow.errors.length }))` |
| 6 | `ElMessage.error('草稿保存失败，请稍后重试')` | `ElMessage.error(pe('messages.draftSaveFailed'))` |
| 7 | `ElMessage.error('草稿版本冲突（409）：本地修改仍保留')` | `ElMessage.error(pe('messages.draftConflict409'))` |
| 8 | `ElMessageBox.confirm('服务端已有更新的草稿版本。重新载入将丢弃本地修改，是否重读？', '版本冲突', {...})` | `ElMessageBox.confirm(pe('messages.draftConflictConfirm'), pe('messages.draftConflictConfirmTitle'), { type: 'warning', confirmButtonText: pe('messages.draftConflictConfirmOk'), cancelButtonText: pe('messages.draftConflictConfirmCancel') })` |
| 9 | `ElMessage.warning('页面标识不在服务端路由注册表中，无法保存')` | `ElMessage.warning(pe('messages.pageKeyNotRegistered'))` |
| 10 | `ElMessage.warning('页面标识未注册，不能保存')` | `ElMessage.warning(pe('messages.pageKeyNotRegisteredShort'))` |
| 11 | `ElMessage.success(\`发布已受理（revision …）…\`)` | 保持原样（来自服务端 receipt，中文权威） |

3. **不翻译的**：`ElMessage.error(loaded.message)` / `ElMessage.warning(result.message)` 等来自服务端或文档核心的消息（中文权威，见台账 i18n 行）。

> **后续更新（2026-10-12）**：上表第 1–4 项"不改"的两个来源已拆分处理——**文档核心层**的 `useLowcodeDocument` 返回已全部补 `code`（+`params`），视图侧统一经 `coreMsg()`（`code` 优先、无 `code` 回退 `message`）按键翻译；**服务端**消息仍保持中文权威不翻译。原 `message` 字段保留以兼容既有核心断言。另：`zh-TW` 全包简体残留已清零，占位门禁扩为四语言并接入 `turbo test`。详见 `audit-findings/pm-editor-v3-deep-audit-2026-10-12.md` §9/§10。

### 验收

```bash
cd apps/admin && npx vitest run src/v2/views/page-editor-v3 --coverage.enabled=false
# 期望：83/83 全绿（当前基线）
npx vue-tsc --noEmit   # 零错误
npx eslint src/v2/views/page-editor-v3/  # 零 error
```

---

## 任务二：自由坐标定位（schema 3.2）

### 设计

在现有流式布局（stack/row）基础上，新增**容器级绝对定位模式**：

- 容器 props 增加 `layout: 'absolute'`（与 direction 互斥：direction 仅在 flow 模式下生效）
- 子节点 style 新增 `left` / `top` 字段（数值或 px 字符串，语义为**相对容器左上角的偏移**）
- schemaVersion 升至 **3.2**：含 `layout: 'absolute'` 容器或子节点 `style.left/top` 的文档必须声明 3.2
- 渲染端：absolute 容器设置 `position: relative`，子节点设置 `position: absolute; left: {left}; top: {top}`
- 编辑器：画布拖拽在 absolute 容器内改写子节点的 `style.left/top`（而非树序重排）

### 影响面（按层）

| 层 | 文件 | 改动 |
|---|---|---|
| TS 校验器 | `packages/api-contract/src/lowcode/page-schema-v3.ts` | `STYLE_FIELDS` += `'left','top'`；`LOWCODE_SCHEMA_VERSIONS` += `'3.2'`；升版判据函数扩展 |
| 注册表 | `packages/api-contract/src/lowcode/component-registry.ts` | container `propsSchema.direction` 枚举 += `'absolute'` |
| openapi | `packages/api-contract/openapi.yaml` | `LowcodeStyle.properties` += `left` / `top`；`schemaVersion.enum` += `'3.2'` |
| Java 预检 | `server-v2/feige-platform/src/main/java/com/feige/v2/platform/lowcode/LowcodeSchemaPrecheck.java` | `STYLE_FIELDS` += left/top；`SUPPORTED_VERSIONS` += 3.2 |
| 渲染端 | `apps/mini-program/src/v2/lowcode/render/LowcodeNode.vue` + `normalize-style.ts` | absolute 容器 + 子节点 position:absolute |
| 编辑器 | `apps/admin/src/v2/views/page-editor-v3/index.vue` | 属性面板自动出现 left/top（styleFieldKeys 已从 manifest 派生）；画布拖拽 absolute 模式写 left/top |

### 执行步骤

1. **TS schema**：`page-schema-v3.ts` 三处改动 + `upgradeSchemaVersion` 判据扩展（含 absolute 容器或子节点有 style.left → 3.2）
2. **注册表**：container propsSchema direction 枚举 += `'absolute'`
3. **openapi**：`LowcodeStyle` + `LowcodePageSchemaV3.schemaVersion` 同步
4. **Java 预检**：三处同步
5. **渲染器**：`normalize-style.ts` — 当 `left` 或 `top` 存在时自动注入 `position: absolute`；`LowcodeNode.vue` — 容器 branch 处理 absolute 模式
6. **编辑器**：属性面板（自动，无需改）；画布拖拽 absolute 模式
7. **测试**：五层全写

### 红线

- 纯 3.0/3.1 文档不受影响（无 left/top 即不受影响）
- 绝对定位仅在 `direction: 'absolute'` 的容器内生效，不允许在 stack/row 容器内混用
- `left`/`top` 取值域与 `width`/`height` 相同（数值或受限字符串），复用 `checkStyleValue`

### 验收

```bash
cd packages/api-contract && npx vitest run --coverage.enabled=false   # 136+ 全绿
cd server-v2 && mvn -B -ntp test -pl feige-web -am                      # 740+ 全绿
cd apps/admin && npx vitest run src/v2/views/page-editor-v3 --coverage.enabled=false  # 83+ 全绿
cd apps/mini-program && npx vitest run src/v2/lowcode --coverage.enabled=false       # 全绿
```

---

## 任务三：素材预览授权（管理端读学生媒体）

### 背景

`GET /api/v2/media/{id}/download-url` 的授权语义是**属主 + 内容可见性**（`MediaApplicationService.issueDownloadUrl`）。编辑器素材预览走的是新增的管理端端点 `GET /api/v2/admin/media/{mediaId}/download-url`（`issueAdminPreviewUrl`），仅要求 APPROVED + 本租户。

**当前已可用**：编辑器上传入口创建的媒体（属主 = 上传的管理员）→ `issueAdminPreviewUrl` 可正常签发。

**剩余缺口**：如果产品要求编辑器可以引用**学生上传的媒体**（如学生投稿的图片用于活动页），则当前 `issueAdminPreviewUrl` 已经可以签发（只要媒体是 APPROVED 且在本租户内），**无需额外后端改动**。

**需要产品决策的**：是否允许管理端预览/引用**非 APPROVED** 的学生媒体（如待审或已拒绝的）。如果允许，需要新增管理端审核预览通道（绕过 APPROVED 门槛但加审计日志）。

### 操作

1. **产品确认**：编辑器素材库是否需要展示非 APPROVED 媒体。
2. 如果需要：
   - `MediaApplicationService` 新增 `issueAdminAuditUrl(admin, mediaId)`：不限 APPROVED，但要求 SCHOOL_ADMIN + 本租户 + 写审计日志
   - openapi 新增 `GET /api/v2/admin/media/{mediaId}/audit-url`
   - 编辑器素材选择器增加审核模式切换

3. 如果不需要（仅 APPROVED 可用）：**当前实现已完整闭环**，无需改动。台账标注"产品确认不需要"即可。

---

## 任务四：Element Plus 视觉统一

### 背景

编辑器当前使用原生 HTML 控件（button/select/input/textarea），全站其余管理页使用 Element Plus。视觉不一致是唯一遗留的 UI 债。

### 风险

83 个测试中大量断言依赖 DOM 结构（`.pe3__node-row`、`[data-test="..."]`、`.pe3__field input[type="text"]` 等）。Element Plus 组件渲染出的 DOM 结构与原生元素不同，改动会波及几乎每一条 DOM 断言。

### 建议

1. **先做设计**：确定哪些控件用 Element Plus、哪些保留原生（画布 iframe 内不用 EP）
2. **一次性完成**：所有控件同批切换，不做渐进式（避免新旧混搭更不一致）
3. **测试重写**：DOM 断言全部跟着改，不改数据层断言（核心/契约/mock 不变）

### 组件映射建议

| 原生 | Element Plus |
|---|---|
| `<button>` | `<el-button size="small">` |
| `<select>` | `<el-select>` |
| `<input type="text">` | `<el-input>` |
| `<input type="number">` | `<el-input-number>` |
| `<input type="checkbox">` | `<el-switch>` |
| `<textarea>` | `<el-input type="textarea">` |
| `<input type="color">` | `<el-color-picker>` |

### 注意

- `data-test` 属性全部保留
- 样式类名 `.pe3__*` 保留（布局用），仅控件壳层换 EP
- 事件模型变化：`@change` → `@change`（EP 组件参数不同，需逐个适配）

### 设计选型（2026-10-08 定稿）

**前提事实**：admin 已全局配置 EP（`main.ts` 引入全套 css，`vite.config.ts` 走 `ElementPlusResolver` 按需自动引入，无全局 `app.use`）；编辑器已直接使用 `ElMessage`/`ElMessageBox`，EP 是既有依赖。index.vue 现有原生控件约 68 处、`data-test` 钩子 81 个、`.pe3__*` 布局类 206 处。

**选型表（82 条模板断言的改写口径随映射给出）**：

| 原生 | 替换为 | 断言改写口径 |
|---|---|---|
| `<button>` | `<el-button size="small">` | `wrapper.find('button')` 仍命中（EP 渲染真实 `<button>`），多数断言零改动；disabled 态改查 `.is-disabled` |
| `<select>` | `<el-select>`（选项 `<el-option>`） | EP 渲染 input+浮层，`findAll('option')` 类断言全部重写为触发 dropdown 后查 `.el-select-dropdown__item`；jsdom 下需 stub `createPopper` 或用 `:teleported="false"` |
| `<input type="text">` | `<el-input>` | EP 渲染 `<input class="el-input__inner">` 但**默认不带 `type="text"` 属性**——`input[type="text"]` 选择器改为 `.el-input__inner`（约 40+ 处断言受影响） |
| `<input type="number">` | `<el-input-number>` | 同上；值语义改 `@update:model-value`，min/max 从 propFieldDescriptors 映射 |
| `<input type="checkbox">` | `<el-switch>` | DOM 断言改查 `.el-switch` 与 `.is-checked`；`@change` 布尔参数语义一致 |
| `<textarea>` | `<el-input type="textarea">` | `textarea` 标签仍存在（`.el-textarea__inner`），text 断言基本零改动 |
| `<input type="color">` | `<el-color-picker>` | 触发器断言改查 `.el-color-picker__trigger`；色值写入时机改为 `@update:model-value` |

**批次纪律**：
1. 同一提交内完成全部控件替换 + 84 条 DOM 断言重写，不留混搭中间态；
2. 数据层断言（文档核心/契约/mock API 调用断言）不动；
3. `index.vue` 的 `pe3__` 布局类、`data-test` 钩子、`pe()` i18n 键位全部保留；
4. 画布 iframe（mini-program `editor-preview-v3` + `LowcodeNode.vue`）**不引入 EP**，保持原生（运行时零依赖 EP）；
5. 前置条件：与并行工作流的共用工作树错峰执行（切换涉及 ~2000 行模板 + 测试文件的大面积重写，避免与在途编辑互相踩踏）。

---

## 任务五：staging 端到端复验（i18n / 自由定位完成后）

### 前提

任务二（自由定位）完成后，新端到端冒烟需覆盖 absolute 模式。

### 操作

参照 `audit-evidence/lowcode-editor-20261007/RUNBOOK.md` 的流程，增加：

1. 创建含 absolute 容器的 3.2 页面草稿
2. 验证预览签名地址（i18n 完成后验证 en-US 切换）
3. 归档证据至 `audit-evidence/lowcode-editor-YYYYMMDD/`

---

## 完成判据总表

| 任务 | 完成判据 |
|---|---|
| i18n 收尾 | 83/83 测试全绿；`grep -cP '[\x{4e00}-\x{9fff}]' index.vue` 中 script 区仅剩注释/协议消息 |
| 自由定位 | 五层测试全绿；staging 创建含 absolute 容器的页面并通过发布预检 |
| 素材预览 | 产品确认后关闭（可能不需要改动） |
| Element Plus | 设计选型 → 一次性切换 → 83 测试全部重写并通过 |
| staging 复验 | 新增能力全部有归档证据 |

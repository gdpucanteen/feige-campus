# 低代码页面编辑器 V3 — 全维度深度检查 · PM 审查 · 优化记录

- **审查对象**：`apps/admin/src/v2/views/page-editor-v3/`
- **审查日期**：2026-10-12
- **审查范围**：功能完整性、健壮性/边界、国际化、交互体验（对标同类顶尖编辑器）、可测性
- **结论**：核心链路扎实；本轮补齐了 i18n 收口、若干真实缺陷与一批“顶尖编辑器该有”的体验缺口，全部通过门禁验证。

---

## 1. 审查方法与基线

| 维度 | 手段 |
| --- | --- |
| 静态 | 通读 `index.vue` / `useLowcodeDocument.ts` / `panel.ts` / `fallback-canvas.ts` / `preview-sync.ts` |
| 契约 | 对照 `packages/api-contract/src/lowcode/{page-schema-v3,component-registry,templates}.ts` |
| 文档 | `docs/architecture-v2/LOWCODE-EDITOR.md`、`LOWCODE-EDITOR-REMAINING-WORK.md` |
| 动态 | `vitest`、`vue-tsc --noEmit`、`eslint`、i18n parity 门禁 |

基线与终态（编辑器套件）：

| 指标 | 本轮开始 | 本轮结束 |
| --- | --- | --- |
| 编辑器测试用例 | 122 | **126** |
| admin 全量用例 | — | **741 / 54 文件全绿** |
| i18n 键一致（4 语言） | 通过 | **通过（新增 4 键已对齐）** |
| vue-tsc / eslint | 通过 | **通过** |

---

## 2. 发现的问题（按严重度）

### P0 — 功能性缺陷（阻断或误导用户）

| # | 问题 | 影响 | 状态 |
| --- | --- | --- | --- |
| 1 | **JSON 导入对话框缺失**：脚本定义了 `jsonImportOpen/jsonImportText/onImportJson`，工具栏按钮也接了 `jsonImportOpen = true`，但模板里**没有对应 `el-dialog`** ⇒ `onImportJson` 悬空、导入功能完全不可达 | 宣称的“导入 JSON”是死功能 | ✅ 已修复 |
| 2 | **复制容器节点产生重复子 id**：`duplicateNode` 只给根节点换 id，子树 id 原样复制 ⇒ 容器副本与源子树 id 冲突，后续定位/绑定错乱 | 结构损坏 | ✅ 已修复（`regenSubtreeIds` 全量重生成，供 `duplicateNode` 与 `pasteCloneTree` 共用）|

### P1 — 健壮性 / 数据正确性

| # | 问题 | 影响 | 状态 |
| --- | --- | --- | --- |
| 3 | 素材库“加载更多”空 cursor 也走追加 ⇒ 上传后刷新把第一页再拼一遍（列表重复） | 列表脏数据 | ✅ 已修复（空 cursor 视为“从头拉取并重置”）|
| 4 | 时间戳直接切 UTC ISO 串展示（非本地时间） | 运营困惑 | ✅ 已修复（`formatLocalTime` 按本机时区）|
| 5 | 本地保存点按“每页 10 条”裁剪，但**页面数无上限** ⇒ 长期使用吃满 5MB 配额，写入静默失败、保存点整体失效 | 功能慢性失效 | ✅ 已修复（`pruneSavedPointPages` 按最近编辑时间淘汰旧页面）|
| 6 | 校验错误**只能看不能跳**：报错节点在深层容器里时无法定位 | 排障成本高 | ✅ 已修复（新增“定位”按钮，见 §3.3）|
| 7 | `iframe` 的 `title` 为字面量（无障碍/工具提示） | a11y | ✅ 已修复（改用 `pe('canvas.aria')`）|

### P2 — 国际化（视图层硬编码中文）

| # | 问题 | 影响 | 状态 |
| --- | --- | --- | --- |
| 8 | 视图层约 40+ 处硬编码中文（面板标题、按钮、placeholder、提示、动作/绑定/修订/保存点区块等） | 非中文用户界面混杂中文 | ✅ 已修复（全部走 `pe()`）|
| 9 | 散落字面量：模板卡统计 `N 个区域 · M 个组件`、面包屑 `区域 · id`、动作名兜底 `（未定义）`、事件兜底 `（无）` | 同上 | ✅ 已修复（新增 `picker.stats`/`tree.regionCrumb`/`pageActions.undefinedAction`/`events.none`）|
| 10 | 发布成功提示是内联中文字符串（未走键） | 同上 | ✅ 已修复（改用 `messages.publishAccepted`）|

### P3 — 体验缺口（对比同类顶尖编辑器）

| # | 缺口 | 说明 | 状态 |
| --- | --- | --- | --- |
| 11 | 快捷键不全 | 缺 Ctrl+C、智能落点 Ctrl+V、Esc、↑↓、Alt+↑↓、`?` | ✅ 已补齐 |
| 12 | 无画布缩放 | 大页面/精细对齐不可用 | ✅ 已加（0.5×–2×，外层布局 + 内层 scale 分离，避免双重缩放）|
| 13 | 无编辑历史面板 | 只能撤销，不能“跳回某一步” | ✅ 已加（含“当前”标记与任意步跳转）|
| 14 | 无草稿 JSON 导入导出 | 跨环境迁移/手工备份无处可做 | ✅ 已加（导入走 Schema 门禁）|
| 15 | 属性面板无搜索 | 字段多的组件要滚动找 | ✅ 已加 |
| 16 | `image.asset` 等对象字段要手写 JSON | 选图是最高频操作 | ✅ 已加（对象字段按“单行”走素材库选择 + 预览）|

---

## 3. 本轮实施的修复与优化（逐条）

### 3.1 i18n 收口（`index.vue` 模板 + 脚本）

- 事件区：`events.empty/unbind/selectEvent/newAction/refAction/next/allBound/none`
- 页面动作区：`pageActions.selectPage/paramsLabel/save/cancel/edit/undefinedAction`
- 数据绑定区：`bindings.targetNode/selectNode/source/selectSource/fieldWhitelist/fromPlaceholder/toPlaceholder/save/cancel/mappingCount`
- 服务端修订 / 保存点：`revisions.*`、`savedPoints.*`
- 校验计数：`validation.errors/warnings`（带 `{n}` 插值）
- 模板卡统计 `picker.stats`、面包屑 `tree.regionCrumb`、发布提示 `messages.publishAccepted`

四语言（zh-CN / en-US / ja-JP / zh-TW）同步新增 4 键，并在 `packages/i18n` 重新聚合 + 重建 `dist`。

### 3.2 JSON 导入对话框补全（`index.vue`）

新增 `el-dialog`（`data-test="json-import-dialog"`），textarea 绑定 `jsonImportText`，footer 的“导入/取消”分别调用 `onImportJson` / 关闭。导入路径沿用 `editor.loadFromJson(text)` 的 **Schema 校验门禁**：非法输入报错且**对话框不关**（可改后重试），合法输入成功提示并关闭。

### 3.3 校验问题一键定位（`index.vue`）

新增 `resolveIssueLocation / nodeIdFromIssuePath / locateIssue`：

- 两个校验器（`validateLowcodePageSchema` 与 `checkSchemaAgainstRegistry`）的 `path` **统一是数组下标**（`regions[0].nodes[1].props.x`），**不含节点 id**；
- 按同一套下标逐层走当前 schema，解析出问题所在**区域**与**最深节点** id（区域靠 `layout` 标识、节点靠 `componentType` 标识）；
- 解析得出节点才渲染“定位”按钮，点击即 `selectNode(regionId, nodeId)`，属性面板直接落到问题处；**解析不出就不给按钮**——不猜、不误跳。

### 3.4 交互与结构能力（承前，本轮验证）

- 快捷键：撤销/重做/保存/复制/粘贴（智能落点：选中节点之后，否则区域末尾）/删除/Esc 取消选中/↑↓ 移序/Alt+↑↓ 到首末/`?` 帮助浮层；
- 画布缩放控件（`--pe3-zoom`，外层 stage 承担布局尺寸、内层 scaler 只做 `transform: scale`）；
- 编辑历史面板（`historyEntries` + `restoreTo`，跳过的变更转重做栈）；
- 属性搜索（`propsSearch` / `filteredPropFields`）。

---

## 4. 验证证据（全部为当轮命令输出）

| 门禁 | 命令 | 结果 |
| --- | --- | --- |
| 编辑器测试 | `vitest run src/v2/views/page-editor-v3` | **126 passed (5 files)** |
| admin 全量 | `vitest run`（apps/admin） | **741 passed (54 files)** |
| 类型 | `vue-tsc --noEmit`（apps/admin） | 无错误 |
| 规范 | `eslint src/v2/views/page-editor-v3/` | 无告警/错误 |
| i18n 键一致性 | `node packages/i18n/scripts/check-missing.mjs` | ✅ 所有语言包 key 一致 |
| i18n 模块一致性 | `node packages/i18n/scripts/check-modules.mjs` | ✅ 所有语言模块文件 key 一致 |

本轮新增测试（4 例）：

1. `草稿 JSON 导入：非法 JSON 拒绝且对话框保留，合法草稿过 Schema 门禁载入文档`
2. `校验问题定位：节点级错误渲染「定位」按钮，点击选中出错节点`
3. `编辑历史：点击较早一步回退文档（跳过的变更转重做栈）`
4. `复制容器节点：子树 id 全量重生成，不与源子树冲突（回归）`

---

## 5. PM 对标分析（vs 同类顶尖低代码编辑器）

| 能力 | 同类顶尖产品 | 本编辑器（本轮后） |
| --- | --- | --- |
| 拖动/嵌套容器/自由坐标 | ✅ | ✅（3.1 嵌套、3.2 absolute）|
| 撤销/重做 + **历史跳转** | ✅ | ✅（含幂等合并键，历史面板可跳任意步）|
| 复制/粘贴（智能落点） | ✅ | ✅ |
| 画布缩放 | ✅ | ✅ |
| 校验 + **问题定位** | ✅ | ✅ |
| 素材选择 + 预览（含审核态） | ✅ | ✅（含 audit-url 审核模式）|
| 草稿乐观锁 / 自动保存 / 保存点 / 服务端修订线 | 部分 | ✅（全具备，append-only 修订线明确）|
| 事件-动作编排 + 数据绑定（注册表驱动） | ✅ | ✅（表单完全由注册表派生，无协议外硬编码表单）|
| 多语言 | ✅ | ✅ 视图层已收口（见 §6 遗留）|

**产品判断**：编辑器“能做的事”已对齐同类顶尖水平；主要差距落在**翻译资源的完整度**（属 §6 的工程化收尾，不影响功能正确性），核心层与视图层文案均已键化收口。

---

## 6. 剩余工作 / 已知债务（诚实边界）

1. ~~ja-JP / zh-TW 的 `pageEditor` 值仍有 zh-CN 占位（预存在）~~ —— **已修复（见 §8）**；`zh-TW` **非编辑器**命名空间的简体残留也已全量清掉（见 §10）。`ja-JP` 179 键、`zh-TW` 185 键已补规范译文；en-US 本就完整（0 处 CJK）。**占位门禁自身的两处盲区也已补上**：ja-JP 判据原放过 8 处「X成功」动补结构（见 §11）、且抓不到「含假名的中文词残留」（见 §12）。

2. ~~核心组合式函数 `useLowcodeDocument` 的 `result.message` 仍返回原始中文~~ —— **已修复（见 §9）**。核心所有返回已带 `code`（+可选 `params`），视图层经 `coreMsg()` 统一按键翻译；脆弱的“剪贴板为空”字符串比较已改为按 `code` 判定。

3. **保存点 / 自动保存为本机 localStorage 语义**：只在本浏览器有效、不跨设备（UI 已在文案中明示）；跨设备恢复依赖“服务端修订线”，二者职责已在界面上区分。

4. `docker-v2` 单副本、k8s staging/production 等**部署与运行环境证据不在本轮范围**；本报告只覆盖编辑器前后端代码与门禁，不构成 staging/生产可用性结论。

---

## 7. 变更文件清单

```
apps/admin/src/v2/views/page-editor-v3/index.vue                 # i18n 收口、JSON 导入对话框、校验定位、发布提示键化
apps/admin/src/v2/views/page-editor-v3/index.spec.ts             # +3 用例、新增 ElDialog 局部桩
apps/admin/src/v2/views/page-editor-v3/composables/useLowcodeDocument.spec.ts  # +1 容器复制 id 回归用例
packages/i18n/src/locales/{zh-CN,en-US,ja-JP,zh-TW}/admin.json   # +4 键（events.none / picker.stats / tree.regionCrumb / pageActions.undefinedAction）
packages/i18n/src/locales/{zh-CN,en-US,ja-JP,zh-TW}.json         # aggregate-locales 同步
packages/i18n/dist/locales/**                                    # tsc 重建（运行时由 dist 加载）
```

> 承前（同一轮早期，已在工作树）：`useLowcodeDocument.ts`（`regenSubtreeIds`、历史标签体系、`restoreTo/locateNode`）、`panel.ts`（`objectPropertiesFromSchema`）。

---

## 8. 第二轮：i18n 占位治理（编辑器命名空间全量翻译）

**问题定位方法**：写脚本对 `zh-CN` 与各语言做逐键比对，用“值是否**一字不差等于** zh-CN”判定占位；并区分“英文含 CJK”与“日语整句与中文相同”两类信号。

**结论（改动前）**：

| 语言 | 编辑器命名空间占位 | 说明 |
| --- | --- | --- |
| en-US | **0** | 英文本就完整译好（用“含 CJK”判定）|
| ja-JP | **179** | 全部落在 `admin.v2.pageEditor.*`（含 `messages` 66）|
| zh-TW | **185** | 同上（繁简共用汉字，“相同”需人工判别，不能直接当占位）|

**已实施**：

1. **ja-JP 179 键 / zh-TW 185 键补规范译文**（`toolbar / picker / tree / panel / props / events / canvas / validation / pageActions / bindings / savedPoints / assetPicker / common / messages / revisions / history / shortcuts / json`）。术语按目标语言习惯（日：コンポーネント/バインディング/リビジョン…；繁中：元件/綁定/修訂…），占位变量 `{id}/{n}/{event}` 原样保留。
2. **顺带修掉 ja-JP 的 3 处编辑器外占位**：`admin.v2.riders.profileStatsValue`、`profileRecentHint`（跑腿档案统计与提示）——由新门禁发现。
3. **新增翻译占位门禁** `packages/i18n/scripts/check-translation-placeholders.mjs`（补 `check-missing` 只看键、不看值的盲区），规则：
   - **en-US**：值里出现 CJK ⇒ 报错（英文译文不该有汉字/假名/谚文）；
   - **ja-JP**：值与 zh-CN **完全相同**、含汉字、**不含假名**、且**汉字数 ≥ 6** ⇒ 报错（整句没翻）；
   - **zh-TW**：不判定（繁简共用汉字，“相同”非诊断信号，判定会大量误报）——在输出里显式说明。**（第四轮变更：改用「s2tw 不动点」判定 zh-TW 简体残留，见 §10。）**
   - 已接入 `packages/i18n` 的 `verify-all` 与独立 `check-placeholders` 脚本。
4. 重新 `aggregate-locales` + `tsc` 重建 `dist`。

**验证**：三条 i18n 门禁（`check-missing` / `check-modules` / `check-translation-placeholders`）全绿；admin 全量测试无回归。

> 说明：ja-JP 译后仍有 6 处、zh-TW 仍有 24 处“与 zh-CN 相同”，均为**合法同形**（如日语 `保存/判定/未保存`、繁中 `重做/深色/容器`），非占位——这正是门禁采用“汉字数 + 假名 + 语言分级”而非粗暴等值判定的原因。

---

## 9. 第三轮：核心层 `result.message` 键化（彻底 i18n）

**动机**：视图层模板早已 i18n 化，但文档核心 `useLowcodeDocument` 的返回仍是硬编码中文 `message`，切到 en/ja/繁中时操作提示（复制/粘贴/绑定/条件/草稿校验…）仍显示中文——这是编辑器多语言的最后一块“漏网”。

**实施（双轨、零回归）**：

1. **核心层结果类型扩展**：所有 `{ ok, message }` 结果类型增加 `code?: string`、`params?: Record<string, unknown>`；`actionId` / `nodeId` 变体同步扩展。
2. **核心层批量补 `code`（+`params`）**：脚本对 `useLowcodeDocument.ts` 的 **45 处**返回逐一加 `code: 'messages.xxx'`，带参的补 `params`（如 `{ event, actionId }`、`{ node }`、`{ max }`、`{ n }`…）。**保留原 `message` 中文串**以兼容既有 34 条核心断言（双轨：既有断言不受影响，运行时优先走 `code`）。
3. **四语言各 +26 个 `admin.v2.pageEditor.messages.*` 核心键**（nodeNotFound / clipboardEmpty / pasted / condition* / bindFailed / actionSaveFailed / binding* / draft* …）；连同既有键，核心实际用到 **40 个 code**，逐键比对确认四语言 **0 缺失**、**全部带参键的占位符四语言一致**。
4. **视图层收口**：`index.vue` 新增
   ```ts
   const coreMsg = (result: { code?: string; params?: Record<string, unknown>; message: string }): string =>
     result.code ? pe(result.code, result.params ?? {}) : result.message
   ```
   并将全部 **22 处** `ElMessage.*(result.message)` / `visibleWhenError.value = result.message` 改为 `coreMsg(result)`。
5. **消除脆弱耦合**：`pasteAtAnchor` 里“剪贴板为空静音”的判断由
   `result.message !== '剪贴板为空：请先复制节点'` 改为 `result.code !== 'messages.clipboardEmpty'`——文案可改、可翻译，逻辑不再被文案绑死。

**验证（全部当轮实测）**：

| 项 | 结果 |
| --- | --- |
| 核心 code ↔ 四语言键一致性脚本 | 40 code × 4 语言，缺失 0 |
| 带参占位符一致性脚本 | 四语言全一致 |
| i18n `aggregate` + 三闸 | 全绿 |
| i18n `dist` 重建（tsc） | 成功，`messages` 92 键 |
| 编辑器测试 `page-editor-v3` | **126 passed**（5 文件）|
| admin 全量测试 | **741 passed**（54 文件）|
| `vue-tsc --noEmit` | 干净（exit 0）|
| `eslint src/v2/views/page-editor-v3` | 干净（exit 0）|

**变更文件（第三轮新增）**：
```
apps/admin/src/v2/views/page-editor-v3/composables/useLowcodeDocument.ts   # 结果类型 + code/params（45 处）
apps/admin/src/v2/views/page-editor-v3/index.vue                          # coreMsg() + 22 处收口 + 按 code 静音
packages/i18n/src/locales/{zh-CN,en-US,ja-JP,zh-TW}/admin.json            # messages.* 核心键
packages/i18n/{src,dist}/locales/**                                       # aggregate + tsc 重建
```

---

## 10. 第四轮：zh-TW 全包简体残留清理 + 繁体门禁

**问题定位（比预想更严重）**：第三轮后编辑器命名空间已干净，但 `zh-TW` 的**非编辑器**命名空间仍是大面积问题——不只是"整键等于 zh-CN"，而是**半简半繁的混合串**（例：`请輸入用戶名`、`须在 8–72 个字符之间`、`系统资源的告警`）。这类串既与 zh-CN 不同、又含简体字，界面在繁中下会中英/简繁混杂。

**量化（脚本扫描 11 个模块）**：

| 指标 | 数值 |
| --- | --- |
| zh-TW 与 zh-CN 完全相同的键 | 738（其中含简体字、可修 **444**）|
| 半简半繁（≠ zh-CN 但含简体字） | 约 **364** |
| 合计需转换 | **约 808 键** |

**实施**：

1. **引入 OpenCC**（`opencc-js`，作为 `@feige/i18n` 的 devDependency）做简体→台湾繁体（`s2twp`）转换。
2. **全量归一化** zh-TW 的 11 个模块文件：对每个值跑 `s2twp`，一步同时修好"整键未翻"与"半简半繁"两类。
3. **定点回正 OpenCC 的三处不当映射**（`s2twp` 在若干术语上不符台湾习惯）：
   - `許可權 → 權限`（permission：台湾标准作「權限」）
   - `釋出 → 發佈`（publish：台湾多用「發佈」，`釋出` 仅用于软件发布语境）
   - `稽核 → 審核`（内容审核场景作「審核」）
4. **手工兜底一处 OpenCC 边界漏网**：`服務端沒有向用戶投遞…`（`向用戶` 未被短语表命中）→ 改为 `向使用者`。

**结果（脚本验证）**：

| 校验 | 结果 |
| --- | --- |
| zh-TW 含简体字的键 | **0** |
| zh-TW 与 zh-CN 相同但含简体字（真占位） | **0**（剩余 294 个"相同"键均为简繁同形，如「草稿/取消/文本」，属正常）|
| 术语一致性 | `權限` 27 / `許可權` 0；`發佈` 44 / `釋出` 0；`審核` 37 / `稽核` 0；`使用者` 39 / `用戶` 0；`元件` 37 / `組件` 0 |

**新增回归门禁**：扩写 `check-translation-placeholders.mjs`，为 zh-TW 增加"**s2tw 不动点**"判定——任何值若经 `s2tw` 后发生变化，即含简体字残留，判为占位。因 `s2tw` 是上下文感知的，`准入/批准/公里/平台` 等简繁同形词不会被误伤（负向测试已确认：注入 `退出登录` 即报错 exit 1，还原后 exit 0）。至此四语言占位均有门禁（en-US：无 CJK；ja-JP：无整句中文；zh-TW：无简体残留）。

**接入 CI**：三条 i18n 门禁此前**不在 CI 里**（只在包内手动脚本）。本轮给 `@feige/i18n` 补 `test` 脚本（= aggregate + 三闸），使根 `pnpm test` → `turbo test` 会自动执行；并加 `packages/i18n/turbo.json`（`outputs: []`）消除 turbo 的 "no output files" 告警（仿 `packages/api-contract/turbo.json` 先例）。`turbo run test --filter=@feige/i18n` 实测执行且 exit 0。

**验证**：`pnpm --filter @feige/i18n verify-all` 全绿；`tsc` 重建 dist；admin 全量 **741 passed**；mini-program 全量 **767 passed**。

**变更文件**：
```
packages/i18n/src/locales/zh-TW/{11 个模块}.json      # s2twp 全量归一化（约 808 键）+ 3 处术语回正
packages/i18n/src/locales/zh-TW.json                  # aggregate 同步
packages/i18n/dist/locales/**                         # tsc 重建
packages/i18n/scripts/check-translation-placeholders.mjs  # + zh-TW「s2tw 不动点」规则
packages/i18n/scripts/translate-ja-missing.cjs            # 顺带修掉遗留 eslint 红（未用变量 + 分号风格）
packages/i18n/package.json                            # + devDependency opencc-js、+ test 脚本
packages/i18n/turbo.json                              # 新增（test.outputs=[]）
pnpm-lock.yaml                                        # 锁文件同步
```

---

## 11. 第五轮：占位门禁补盲（ja-JP 动补结构漏网）

**来源**：第十九轮审计（PC 后台全维度）对 `check-translation-placeholders.mjs` 提出 P3——ja-JP 判据的 `汉字数 ≥ 6` 阈值放过了 **8 处「X成功」动补结构**（多为 4 字），它们与 zh-CN **逐字相同**、无假名，却没被判定。危害=界面不地道（非错语言）。

**根因**：该阈值本意是豁免「保存 / 判定 / 未保存」这类**中日同形的短名词**——短词做不出可靠判别。但「操作成功 / 保存成功 / 更新成功」不是名词，而是中文的**「动 + 结果」补结构**，日语不这样表达（应作「保存しました」「更新に失敗しました」）。动补结构无论多短都是漏译，不该享受短词豁免。

**实施**：

1. **加严 ja-JP 规则**：`tv === zh-CN && 含汉字 && 无假名` 且满足其一即判占位——(a) 汉字数 ≥ 6（原规则）；(b) **以「成功 / 失败 / 完成」结尾且汉字数 ≥ 3**（新增）。`≥ 3` 下限用于保护单字词（如「成功」本身是合法日语词）。
2. **定向修正 8 处 ja-JP 译文**为地道日语（与编辑器 `messages` 既有「〜しました」文风一致）：

   | 键 | 原（= zh-CN） | 现（ja-JP） |
   | --- | --- | --- |
   | `common.success` | 操作成功 | 操作が完了しました |
   | `common.saveSuccess` | 保存成功 | 保存しました |
   | `common.updateSuccess` | 更新成功 | 更新しました |
   | `common.operationSuccess` | 操作成功 | 操作が完了しました |
   | `user.banSuccess` | 操作成功 | 操作が完了しました |
   | `admin.announcement.updateSuccess` | 更新成功 | 更新しました |
   | `admin.config.saveSuccess` | 保存成功 | 保存しました |
   | `admin.school.updateSuccess` | 更新成功 | 更新しました |

**刻意未动**（避免"过度统一"）：全包另有 **28 个以 成功 结尾、34 个以 失敗 结尾**的 ja 值，但其构词为 `ログイン成功 / 支払い成功 / 削除失敗 / 読み込み失敗`——**用繁体「敗」或含假名，与 zh-CN 不同形**，是地道日语复合词，非漏译。门禁只命中「与 zh-CN 逐字相同」的 8 处，正是这一区分生效的证明。

**验证（当轮实测）**：

| 项 | 结果 |
| --- | --- |
| 门禁负向验证（改规则后、改译文前） | 精确报出 8 处、**零误伤**，exit 1 |
| 定向修正脚本 | 8 处写入；含"值不匹配即拒绝误改"守卫 |
| `git diff --stat` 改动面 | **8 行**（+8/-8），无任何无关 diff（靠 `JSON.stringify(...,2)+'\n'` 往返一致）|
| `aggregate-locales` + `tsc` 重建 dist | 成功，`src` 与 `dist` 三文件校验 SAME |
| i18n 三闸（missing / modules / placeholders） | **全绿** |
| `eslint` 门禁脚本 | 干净（exit 0）|
| admin 全量测试 | **749 passed**（55 文件，含并行会话新增用例）|

**变更文件（第五轮）**：
```
packages/i18n/scripts/check-translation-placeholders.mjs   # ja-JP 判据 + 动补结构尾（VERB_RESULT_TAIL）
packages/i18n/src/locales/ja-JP/{common,user,admin}.json   # 8 处译文修正
packages/i18n/src/locales/ja-JP.json                       # aggregate 同步
packages/i18n/dist/locales/ja-JP/**                        # tsc 重建
```

---

## 12. 第六轮：ja-JP 中文词残留清理 + 「简体专有字」门禁

**动机**：§11 之后 ja-JP 的门禁有两条判据（与 zh-CN 逐字相同 / 无假名长串），但两者都要求**不含假名**。于是「含假名、与 zh-CN 并非逐字相同、却夹带中文词」的漏译可以完全绕过——例如 `跑腿配達`（`跑腿` 是中文词，日语该作「お使い／代行」）、`権限セットごとに分组`。

**定位过程（含一次方法纠偏）**：先用 OpenCC `s2jp` 做全量扫描，得 33 处。但逐字符对账后确认 **`s2jp` 并不可靠**——它把日语**标准字形**也改了：

| s2jp 报的改动 | 出现 | 判定 |
| --- | --- | --- |
| `注→註` | 31 | **假阳性**：`注文` 是日语标准写法 |
| `携→攜` | 2 | **假阳性**：`連携` 是日语标准写法 |
| `布→佈` | 1 | **假阳性**：`分布` 是日语标准写法 |
| `组→組` | 1 | **真阳性**：`分组` 是中文词 |

⇒ 结论：`s2jp` 是「简体→繁体（含少量日式字形）」而非「简体→日语汉字集」，**不能当不动点判据**。改用 **人工核验过的「简体专有字」表**（日语另有标准字形、或该字不见于日语汉字表）作探针，并**以语料反证**剔除假阳性字（首轮即剔除了 `称`——`名称` 是日语标准词）。

**结果（脚本验证）**：真阳性共 **10 处**（9 处 `跑腿` + 1 处 `分组`），已全部修正：

| 键 | 原（中文词残留） | 现 |
| --- | --- | --- |
| `admin.menu.group_errand` | 跑腿配達 | お使い配送 |
| `admin.menu.errandSettings` | 跑腿設定 | お使い設定 |
| `admin.v2.overview.queueRescue` | 跑腿救援キュー | お使い救援キュー |
| `admin.v2.overview.scOrdersDesc` | 中古・跑腿注文の照会と処理 | 中古・お使い注文の照会と処理 |
| `admin.v2.roles.roleDesc_FINANCE_OPERATOR` | …注文処理、跑腿財務、… | …注文処理、お使いの財務、… |
| `admin.v2.roles.dom_errand` | 跑腿ワークベンチと設定 | お使いワークベンチと設定 |
| `admin.v2.riders.profileTitle` | ユーザー跑腿プロファイル… | ユーザーのお使いプロファイル… |
| `admin.v2.riders.profileStats` | 跑腿統計（累計） | お使い統計（累計） |
| `admin.v2.riders.profileRecentHint` | …「跑腿ワークベンチ」で… | …「お使いワークベンチ」で… |
| `admin.v2.security.rbac.catalogNote` | …権限セットごとに分组… | …権限セットごとに分類… |

> **术语依据**：ja 中该业务域既有称法是 **「お使い」**（`errand.*` 8 处 + `admin.menu.errand = "お使い物デスク"`），en-US 亦统一译作 *errand*（`Errands` / `Errand settings`）；故采「お使い」而非「代行」，与既有语料一致。

**门禁加严（第三道探针）**：`check-translation-placeholders.mjs` 新增
```js
const cnOnly = [...new Set(tv.split('').filter((c) => SIMPLIFIED_ONLY_CHARS.has(c)))]
if (cnOnly.length > 0) { /* 报错并**指名**具体字，如「跑腿」「组」 */ }
```
`SIMPLIFIED_ONLY_CHARS` 为**经验性高置信表**，脚本注释写明维护约定：新增条目后必须跑门禁确认对现存语料零误报。

**验证（当轮实测）**：

| 项 | 结果 |
| --- | --- |
| 门禁负向验证（注入 `跑腿統計（累計）`） | exit 1，且**精确指名**「跑腿」；还原后 exit 0 |
| `git diff` 值改动面 | ja-JP 三模块 **18 处**（4+1+13），零无关 diff |
| `aggregate-locales` + `tsc` 重建 dist | 成功，src/dist 校验 SAME |
| i18n 三闸 | 全绿 |
| `eslint` 门禁脚本 | 干净（exit 0）|
| admin 全量测试 | **755 passed**（55 文件）|
| 小程序全量测试 | **794 passed**（69 文件）|
| `node scripts/check-frontend-bugs.mjs` | exit 0 |

**变更文件（第六轮）**：
```
packages/i18n/scripts/check-translation-placeholders.mjs   # + SIMPLIFIED_ONLY_CHARS + 第三道探针
packages/i18n/src/locales/ja-JP/admin.json                 # 10 处中文词修正（+13 行含 §11 的 3 处）
packages/i18n/src/locales/ja-JP.json                       # aggregate 同步
packages/i18n/dist/locales/ja-JP/**                        # tsc 重建
```

**方法教训**：用第三方转换器（OpenCC `s2jp`）当"译语纯度"判据前，**必须先验证它对目标语言是幂等的**——它对 `注文`/`連携`/`分布` 的改写证明它实为「简体→繁体+少量日式字形」，直接当判据会制造 34 处假阳性、淹没 1 处真阳性。**任何自动判据上门前都要先做「负向 + 正向」双向抽验。**

---

## 13. 第七轮：新增「插值参数一致性」门禁（`check-params.mjs`）

**缺口**：现有三道门禁都不看**值里的插值参数**——
`check-missing` 看键是否齐全、`check-modules` 看模块是否齐全、`check-translation-placeholders` 看值是否真的是译文。
于是「中文 `已绑定 {event} → {actionId}` / 英文 `Bound {events} → {actionId}`」这类缺陷可以**全绿通过**：英文界面会把 `{events}` 原样渲染（vue-i18n 找不到该参数）或报缺失参数；漏写一个参数则信息缺失。§9 刚把核心消息全部键化（40 个 code、222 个带参键），正是这类风险的高发区。

**实现（新脚本 `packages/i18n/scripts/check-params.mjs`）**：

- 以 **zh-CN 为基准**，同键在 en-US / ja-JP / zh-TW 中的**命名参数集合必须完全相同**（顺序无关、大小写敏感：`{Id}` ≠ `{id}`）。
- 「译文多出参数」同样判缺陷（多半是改了参数名却没改全）。
- 只认 `{字母数字下划线}`；字面量转义 `{'{'}`、链接消息 `@:key` 天然不匹配，不会被误收。
- 报错时**同时打印两侧参数集合**，并指明「缺少 / 多出」哪些参数。

**接线**：`package.json` 新增 `check-params`，并追加进 `verify-all` 与 `test`（故根 `pnpm test` → turbo → i18n 包会执行它，无需另配 CI）。

**验证（当轮实测）**：

| 项 | 结果 |
| --- | --- |
| 正向全量 | 比对 **5880 个字符串键 × 3 语言**，其中 **222 个带参**，**0 处不一致** |
| 负向验证（注入 en-US `Inserted {Id}`） | exit 1，精确报出「缺少 `{id}`；多出 `{Id}`」；还原后 exit 0 |
| 四道门禁串联 | 全绿 |
| `eslint scripts/check-params.mjs` | 干净（exit 0）|
| `package.json` | JSON 合法 |

> 还原方式刻意改为**文件备份 + `cp`**，不再用 `git checkout --`——见 §12 的教训。

**附带排查结论（非遗留缺陷，已核销）**：
- 全包 **3 处空串**（`en-US`×2、`ja-JP`×1，均位于 `admin.pageBuilder.blocks.samples`）经核查是**有意为之**——英/日语序把量词并进了后缀（`en.participantSuffix = "people have joined"`、`ja.participantSuffix = "人が参加済み"`），故前缀留空。**因此不设「空串门禁」**（会是假阳性）。
- `en.social.to = "to"`、`en.admin.dashboard.to = "to"` 是英文区间连接词，非漏译。

**已登记、未处置（越界，交对应审计线）**：`admin.pageBuilder.*` 约 **233 键**（blocks 157 / editor 34 / list 23 / components 19）在 V1 后台移除后已**无任何引用**（全前端 `grep pageBuilder` 仅命中一处 spec 字符串；`router/index.spec.ts` 有「不得再出现任何 V1 路由家族」断言）。属**死键清理**，应归 `audit-findings/dead-code.md` 那条线处置（其方法论已含 i18n key 反查），本轮不越界删除——删除 233×4 项收益是"语言包瘦身"，但风险是与在途的 V1 清理相互踩踏。

**变更文件（第七轮）**：
```
packages/i18n/scripts/check-params.mjs      # 新增：插值参数一致性门禁
packages/i18n/package.json                  # + check-params、verify-all/test 追加该闸
```




---

## 14. 第八轮：注册表派生标签本地化 + 第五道门禁（`check-registry-labels.mjs`）

### 14.1 缺口

前七轮把**编辑器自己写的文案**全部键化了（`pe('…')`），但有一类字串不在编辑器里、却**直接渲染在编辑器 UI 上**——
它们由 `packages/api-contract/src/lowcode/*` 的注册表携带，全部是**硬编码中文**：

| 出处 | 条目 | 渲染在哪里 |
| --- | --- | --- |
| `component-registry.ts` | 30 个 `displayName` | 组件面板项名、面板悬浮提示、`FallbackNode` 类型 chip |
| `panel.ts` `CATEGORY_LABELS` | 4 个类目标签 | 组件面板分组标题 |
| `action-registry.ts` | 8 个 `displayName` + 8 条 `description` + 12 个字段 `label` | 动作类型下拉、类型说明行、动作表单字段标签 |
| `data-source-registry.ts` | 4 个 `displayName` | 数据源下拉、绑定行 |
| `templates.ts` | 3 个 `displayName` + 3 条 `description` | 模板卡片 |
| `style-spec.ts` | 17 个 `label` + 7 条 `hint` | 样式面板 label 的悬浮提示 |

**合计 96 条**。en-US / ja-JP / zh-TW 下它们一律显示简体中文——键门禁全绿，用户却看到错语言。
这是 i18n 线**唯一一类系统性缺口**：不是"某个键没翻"，而是"整类字串压根没进语言包"。

### 14.2 分层决策（先划边界，再动手）

注册表里的中文有两类，处置方式**必须分开**，否则会把契约搞坏：

| 层 | 内容 | 处置 | 理由 |
| --- | --- | --- | --- |
| **A 选择名 / 控件标签** | 组件名、类目、动作名与说明、数据源名、模板名与描述、样式标签与提示 | **本轮本地化（96 键）** | 运营**按名字点选**；语言不对就点错 |
| **B 撰写态散文** | `propsSchema.description`（属性面板 `?` 悬浮提示）、动作/数据源字段 `description`、发布校验消息 | **保留中文，另立卡** | 这些是**契约注记**（发布校验器、运行时降级文案共用同一出处），按语言分叉会让"同一约束的两种表述"并存；且量大（数百条），草率机翻**比准确的中文注记更糟**——与本项目"宁可中文，不要假译文"的门禁哲学冲突 |

层 A 的 zh-CN 值**逐字等于注册表原文**，因此既有中文断言一行不漂（实测 130 个编辑器用例零改动即绿）。

### 14.3 实现

**`index.vue`**：新增 `registryLabel(key, fallback)`——`te()` 命中则取译文，否则回退注册表原文
（历史草稿可能含未登记键 / 新增组件未同步 i18n 时不把 `componentNames.xxx` 裸键漏到界面）。
其上派生 9 个出口：`componentNameOf` / `componentCategoryOf` / `actionNameOf` / `actionDescOf` /
`actionFieldLabelOf` / `dataSourceNameOf` / `templateNameOf` / `templateDescOf` / `styleTitleOf`。
`FallbackNode.vue` 的 chip 同口径（键缺失回退 `fallbackDisplayName`）。

**`panel.ts`**：`componentPanelGroups(targets, labelOf?)` 新增类目标签解析器参数——纯函数不依赖 i18n，
由调用方注入（编辑器传 i18n，单测/脚本用默认中文）。`searchPanelItems` 不再回头查模块内的中文兜底表，
改为匹配 `group.category`（协议 key，语言无关）**与** `group.label`（已本地化）双路——
于是「布局」与 `layout` 两种输入都能命中；日文/英文界面下输入本地化类目名也能命中整组。

**`style-spec.ts`**：`padding` / `margin` 的 hint 由 `'{值, 单位} 两段都要填'` 改为 `'数值与单位两段都要填'`。
原写法里的 `{值, 单位}` 会**与 vue-i18n 的插值语法撞车**（被当作插值占位符编译）——
这个隐患只在"字串要进语言包"之后才暴露，留在契约里不进 i18n 时看不出来。

**键位**（`admin.v2.pageEditor.*`）：`componentNames.<type>`、`componentCategories.<category>`、
`actionNames.<type>`、`actionDescs.<type>`、`actionFieldLabels.<type>.<field>`（字段 key 仅在动作内唯一，故按动作限定）、
`dataSources.<sourceId>`、`templateNames.<key>`、`templateDescs.<key>`、`styleLabels.<key>`、`styleHints.<key>`。

### 14.4 第五道门禁：`check-registry-labels.mjs`

键加了，还会有**下一次**"注册表新增组件、i18n 没跟上"。所以补一道**双向钉住**的门禁：

- (a) 注册表里的每条标签，在**四语言** `admin.json` 的 `admin.v2.pageEditor.<键>` 都必须存在；
- (b) **zh-CN 的值必须与注册表中文逐字相同**——中文只能改注册表一处，改完本门禁要求同步 i18n；
  反向（只改 i18n 不改注册表）同样当场判红。
- en/ja/tw 的"是否真译"仍由 `check-translation-placeholders` 负责，两道门禁职责不重叠。
- **六类分母自检**：组件 30 / 动作 8 / 数据源 4 / 模板 3 / 样式 17 / 类目 4，任何一类抽不到预期条数即报错——
  防止正则解析规则悄悄失效后"空转全绿"。
- 用正则读 `.ts` 源码（不引入编译器依赖），按「起始标记切块」解析，跨行书写也不会把相邻对象串起来。

接线：`package.json` 新增 `check-registry-labels`，并追加进 `verify-all` 与 `test`。

### 14.5 验证（当轮实测）

| 项 | 结果 |
| --- | --- |
| 五道 i18n 门禁串联 | 全绿（键一致 / 模块一致 / 无占位 / 参数一致 / **96 键 × 4 语言逐字对齐**）|
| 编辑器测试 | **130 passed**（6 文件，含新增 4 例）|
| admin 全量测试 | **780 passed / 2 failed**（详见 14.7）|
| `vue-tsc --noEmit` | exit 0 |
| `eslint`（改动的 12 个文件）| exit 0 |
| `aggregate-locales` + `tsc` 重建 dist | 成功，`dist/locales/*/admin.json` 抽查四语言均已生效 |
| `check-frontend-bugs` BUG-4 | 编辑器目录 **0 处**（全仓 58 → 53，清掉的正是编辑器这 5 处）|

**负向验证（三例，全部 exit 1，还原后 exit 0）**：

| 注入 | 门禁输出 |
| --- | --- |
| zh-CN `componentNames.container` 改为 `容器X` | 「与注册表不一致 → i18n「容器X」≠ 注册表「容器」」 |
| en-US 删掉 `actionNames.share` 与 `styleHints.margin` | 两行「缺键」 |
| 注册表 `原生订单状态` 改为 `原生订单状态（新）` | 「i18n「原生订单状态」≠ 注册表「原生订单状态（新）」」 |

> 还原方式沿用 §12 教训：**文件备份 + `cp`**，不用 `git checkout --`。

**新增测试**：

- `registry-labels.spec.ts`（新文件，3 例）：把 vue-i18n 替身换成「可切换键存在性 + 可辨识返回值」的探针，
  钉住两条接线——键存在时取译文（不夹带注册表中文）；键缺失时**回退注册表原文**，
  断言文本**不含 `componentNames`**（裸键漏渲染是本轮引入的真实风险，必须有牙）；未登记类型回退类型 key 本身。
- `panel.spec.ts` +1 例：类目标签由调用方注入（`labelOf` 生效），且搜索对「注入后的本地化标签」
  与「语言无关的协议 key」**双路命中**。

### 14.6 附加修复：`te` 缺失导致冒烟测试红

`index.vue` / `FallbackNode.vue` 开始用 `te()`，而三处 vue-i18n 替身只提供了 `t`：
`routes-smoke.spec.ts` 挂载编辑器即 `te is not a function`。已给三处替身补 `te`
（`routes-smoke` / `layout-interactions` / `layout-views`；后两处为同类加固——它们的替身也无 `te`）。
另给 `index.spec.ts` 的替身补 `te`（用真实 zh-CN 判定键存在性）。

### 14.7 已登记、未处置（越界 / 在途冲突，交对应线）

1. **层 B 散文**（见 14.2 表）：`propsSchema.description`、动作/数据源字段 `description`、发布校验消息。
   量数百条，需与契约侧一起定"是否按语言分叉"的策略，不是纯前端能拍的板。
2. **其余 53 处硬编码中文**（BUG-4）：分布在 `errand/*`、`dashboard`、`users`、`orders`、`feedback` 等**其他 v2 视图**。
   其中多数文件（`errand/index.vue`、`errand/settings.vue`、`errand/zones.vue`、`secondhand/user-profile.vue` 等）
   **当前工作区已有未提交的在途改动**，本轮再动会与那条线相互踩踏；且共享 `mount-helper` 把 `t` 替身为恒等函数
   （`t: (s) => s`），一并改造会波及约 150 个既有用例的中文断言。**先不动，交该视图的本地化线。**
3. **本轮实测中不属于本线的既有失败**（与我无关，录此备查）：
   - `packages/api-contract` `tests/contract.spec.ts` 4 例（`adminOps` 92≠88 等）——
     成因是工作区里 `openapi.yaml` / `generated/schema.d.ts` / `contract.spec.ts` 已被另一条在途改动改过；
   - `apps/admin` 2 例（`errand/index.spec.ts` 争议裁决路由、`secondhand/user-profile.spec.ts` 案号 UUID 数据漂移）——
     对应 `.vue` 与 spec 均属在途改动；`access-policy/index.spec.ts` 的乐观锁重读用例**间歇性失败**（单跑通过）。

**变更文件（第八轮）**：

```
packages/i18n/scripts/check-registry-labels.mjs               # 新增：注册表派生标签一致性门禁（第五道）
packages/i18n/package.json                                    # + check-registry-labels、verify-all/test 追加该闸
packages/i18n/src/locales/{zh-CN,en-US,ja-JP,zh-TW}/admin.json  # + 96 键 × 4 语言
packages/i18n/src/locales/{zh-CN,en-US,ja-JP,zh-TW}.json      # aggregate 同步
packages/i18n/dist/locales/**                                 # tsc 重建
packages/api-contract/src/lowcode/style-spec.ts                # padding/margin hint 去花括号（i18n 插值冲突）
apps/admin/src/v2/views/page-editor-v3/index.vue               # registryLabel + 9 个出口 + 8 处接入
apps/admin/src/v2/views/page-editor-v3/FallbackNode.vue        # chip 走 i18n，键缺失回退注册表
apps/admin/src/v2/views/page-editor-v3/panel.ts                # labelOf 注入；搜索双路匹配
apps/admin/src/v2/views/page-editor-v3/panel.spec.ts           # +1 例（注入与双路命中）
apps/admin/src/v2/views/page-editor-v3/registry-labels.spec.ts # 新增：接线/回退探针 3 例
apps/admin/src/v2/views/page-editor-v3/index.spec.ts           # 替身补 te
apps/admin/src/router/routes-smoke.spec.ts                     # 替身补 te
apps/admin/src/layout/layout-interactions.spec.ts              # 替身补 te（加固）
apps/admin/src/layout/layout-views.spec.ts                     # 替身补 te（加固）
audit-findings/pm-editor-v3-deep-audit-2026-10-12.md           # 本文 §14
```

---

## 15. 第九轮：编辑历史步骤标签本地化 + 第六道门禁（`check-editor-keys.mjs`）

### 15.1 缺口：§9 键化了「操作结果」，漏了「历史步骤」

收尾时对编辑器目录做了一次**源码侧**扫描（模板区 + 脚本区的中文字符串字面量），
发现最后一类漏网：**编辑历史面板的步骤标签**。

`useLowcodeDocument` 的 `stateLabels` 直接写死中文——`'编辑'`、`'初始状态'`、
`` `步骤 ${i + 1}` ``、`'删除节点'`、`'复制节点'`、`'移动节点'`、
`` `修改属性 ${key}` ``、`'载入草稿'` 等共 **23 条**，经 `historyEntries` 渲染到
"编辑历史：点击任意一步跳回该状态"面板（index.vue）。en/ja/tw 下整列历史显示简体中文。

为什么前八轮没抓到：§9 只把**操作结果的 `message`** 键化了（`code` + `params`），
而 `commit()` 的第三个参数 `label` 是另一族字串——它长得像"内部摘要"，实则**直接进 UI**。

### 15.2 实现

沿用 §9 已确立的口径（**核心层只带键，视图层按键解析**），不另起一套：

- `useLowcodeDocument` 新增 `HistoryStepLabel = { code, params?, text }`
  ——与操作结果的 `code`/`params`/`message` 三元组同构：`code` 是 i18n 键，
  `text` 是键未命中时的回退原文（历史标签不像注册表标签有契约原文可兜，故由核心层随标签给出）。
- 23 条标签改为 `STEP_LABEL.*` 常量 / `stepLabel(code, text, params)` 调用（18 处 `commit` 接入点）。
- `historyEntries` 暴露 `label: HistoryStepLabel`；`index.vue` 新增 `historyLabelOf()`
  按 `te()` 判定后取译文，否则回退 `label.text`。
- 参数值一律是**协议 key**（componentType / props key / style key / 事件名），语言无关，
  与页面树按 `row.componentType` 显示是同一取舍，不再二次本地化。
- zh-CN 值与原中文**逐字一致** ⇒ 既有断言不漂移。

**键位**：`admin.v2.pageEditor.historySteps.*`（23 键 × 4 语言）。

### 15.3 第六道门禁：`check-editor-keys.mjs`（从源码出发）

前五道门禁全部是**从语言包出发**检查（键齐不齐、有没有真译、参数一不一致、注册表对不对齐），
**没有一道从源码出发**——于是"源码引用了一个不存在的键"可以全绿通过：
`pe('history.removeNode')`（真实键是 `historySteps.remove`）时，`te()` 判定为假、
回退到中文原文，结果是 en/ja/tw 静默显示中文，且**现象上与"真的没翻"无法区分**，没有任何东西报错。

新门禁补上这个方向：扫描编辑器目录源码里的**静态键引用**——
`pe('<key>'`、`code: '<key>'`（核心层结果码，同命名空间）、`stepLabel('<key>'`——
逐一断言 `admin.v2.pageEditor.<key>` 在**四语言**都存在。带三类命中数的分母自检
（pe ≥ 150 / code ≥ 50 / stepLabel ≥ 5），防止扫描规则或目录路径失效后空转全绿。
动态拼键（`registryLabel(\`componentNames.${type}\`)`）不归它管，由 `check-registry-labels` 从注册表侧反向钉住。

### 15.4 门禁当场咬出的真实缺陷（不是自查出来的，是跑出来的）

`pageActions.selectAction`：index.vue **两处** `el-select` 的 `:placeholder`
（`event-add-existing` 的下拉、`action-ref` 类型动作字段的下拉）引用了该键，
而四语言**都不存在**。后果不是"漏译"，而是 **vue-i18n 返回完整键路径、界面显示
`admin.v2.pageEditor.pageActions.selectAction`**——**包括 zh-CN 在内全部语言**，
是用户看得见的坏界面。已补键（zh「选择动作…」/ en「Select an action…」/ ja「アクションを選択…」/ tw「選擇動作…」）。

> 这条缺陷存在的时长无法从 git 追溯（键从未存在过），但它是"从源码出发"这一方向
> 曾经**完全缺失**的直接证据——语言包侧的门禁再多，也照不出它。

### 15.5 验证（当轮实测）

| 项 | 结果 |
| --- | --- |
| 六道 i18n 门禁串联 | 全绿（键一致 / 模块一致 / 无占位 / 参数一致 / 注册表 96 键对齐 / **源码 275 个唯一键全部存在**）|
| 编辑器测试 | **131 passed**（6 文件，新增 2 例）|
| admin 全量测试 | **786 passed / 0 failed**（57 文件）|
| `vue-tsc --noEmit` | exit 0 |
| `eslint`（改动的 4 个文件 + 新门禁脚本）| exit 0 |
| `aggregate-locales` + `tsc` 重建 dist | 成功 |

**负向验证（`check-editor-keys`，两例全 exit 1，还原后 exit 0）**：

| 注入 | 门禁输出 |
| --- | --- |
| 源码 `pe('canvas.reloadTitle')` 改成 `…reloadTitleTypo` | 四语言各一行「源码引用了不存在的键（index.vue）」 |
| 删掉 en-US `historySteps.remove`（源码仍引用） | `[en-US] … 源码引用了不存在的键（composables\useLowcodeDocument.ts）` |

> 还原依旧用**文件备份 + `cp`**。另做了一次键序复原（删除再写回会把键挪到对象末尾）。

**新增测试**：

- `useLowcodeDocument.spec.ts` +1 例：历史步骤标签**携带 i18n 键而非定稿中文**——
  每条都有 `historySteps.*` 键、参数化标签的 `params` 正确（`{ type: 'badge' }`）、
  回退 `text` 仍在（`'删除节点'`）。
- `index.spec.ts` 历史用例补断言：面板渲染的是**解析后的文案**（`['插入 badge', '从模板新建']`），
  且**不含 `historySteps`**（裸键漏渲染 = 本轮改造引入的真实风险）。

### 15.6 剩余（与 §14.7 同一批，未变）

层 B 撰写态散文、其余 53 处硬编码中文（他线在途文件）、
`check-editor-keys` 目前只覆盖编辑器目录（推广到整个 admin 是下一步，
需先确认其它视图的键引用写法是否同样规整）。

**变更文件（第九轮）**：
```
packages/i18n/scripts/check-editor-keys.mjs                    # 新增：源码引用的键必须存在（第六道）
packages/i18n/package.json                                     # + check-editor-keys，verify-all/test 追加
packages/i18n/src/locales/{zh-CN,en-US,ja-JP,zh-TW}/admin.json  # + historySteps.* 23 键、+ pageActions.selectAction
packages/i18n/src/locales/{zh-CN,en-US,ja-JP,zh-TW}.json       # aggregate 同步
packages/i18n/dist/locales/**                                  # tsc 重建
apps/admin/src/v2/views/page-editor-v3/composables/useLowcodeDocument.ts     # HistoryStepLabel + 18 处接入
apps/admin/src/v2/views/page-editor-v3/composables/useLowcodeDocument.spec.ts # +1 例（标签带键）
apps/admin/src/v2/views/page-editor-v3/index.vue                # historyLabelOf + 类型导入
apps/admin/src/v2/views/page-editor-v3/index.spec.ts            # 历史面板标签断言
audit-findings/pm-editor-v3-deep-audit-2026-10-12.md            # 本文 §15
```

---

## 16. 第十轮：操作结果 `code` 契约回归测试 + 变异验证（§9 收尾）

### 16.1 缺口：键化了 45 处 `code`，却没有测试钉住它

§9 把核心层 45 处操作结果加上了 `code`/`params`，视图层 `coreMsg()` 依赖 `result.code`
本地化。但**没有任何测试断言过 `code` 本身**——将来若有人重构时丢了某个站点的
`code`（或键名拼错），现象是 `coreMsg` 静默回退到中文 `message`：en/ja/tw 显示中文，
**无测试红、无门禁报**（`check-editor-keys` 只查源码里静态键引用存在，不查运行时真的带码）。
双轨里"旧轨"（中文 message 断言）全绿，恰恰说明它在保护旧轨、没人保护新轨。

### 16.2 实施

`useLowcodeDocument.spec.ts` 新增 1 例「成败路径都带 `messages.*` 键与语言中立参数」，
选 **11 类代表路径**做精确断言（不是抽检）：

| 路径 | 断言 |
| --- | --- |
| 未建页 addNode | `code === 'messages.noTemplate'` |
| 未登记组件 | `messages.unregistered` + `params: { type: 'ghost-widget' }` |
| 空剪贴板粘贴 | `messages.clipboardEmpty`（即 §9 修掉的脆弱比较所依赖的码）|
| 复制 / 粘贴成功 | `messages.nodeCopied` / `messages.pasted` + `params: { id: 新副本 id }` |
| 事件白名单拒绝 | `messages.eventNotAllowed` + `params: { event: 'long-press' }` |
| 条件显隐非法 operator | `messages.conditionOperatorInvalid` + `params: { ops: 'eq/ne/exists/not_exists' }` |
| 数据绑定白名单外来源 | `messages.bindingSourceUnknown` + `params: { source: 'ds-ghost' }` |
| 草稿 JSON 三态 | `draftNotJson` / `draftSchemaRejected`（`params.n` 为数字）/ `draftLoaded` |

参数值全部是**语言中立**的协议标识（组件类型 / 节点 id / 事件名 / 操作符表 / 数据源 id），
与 §15 历史标签的参数口径一致。

### 16.3 变异验证（新回归用例必须过变异，否则只是摆设）

按工程纪律临时把缺陷改回去，证明用例会红：

| 步骤 | 结果 |
| --- | --- |
| 移除 `clipboardEmpty` 站点的 `code`（sed 精确替换） | 核心套件 **36 tests \| 1 failed**——仅新用例红，其余 35 绿 |
| 备份还原（`cp` 回写） | 复跑全绿 |

精准红、不误伤，说明这条用例确实在守 `code` 契约。

### 16.4 验证（全部当轮实测）

| 项 | 结果 |
| --- | --- |
| i18n `aggregate` + 六道门禁 | 全绿（源码反查 **68 个 `code:` 静态键**全部命中四语言）|
| i18n `dist` 重建（tsc） | 成功，新键抽查 26/26 |
| 编辑器测试 `page-editor-v3` | **132 passed**（6 文件；较 §15.5 的 131 = 本轮 +1）|
| admin 全量测试 | **789 passed**（57 文件；较 §15.5 的 786 为并行会话持续新增）|
| `vue-tsc --noEmit` | exit 0 |
| `eslint src/v2/views/page-editor-v3` | exit 0 |

> 读数说明：本仓多会话共用，admin 全量计数每轮都在涨（741 → 786 → 789），
> 非本轮改动所致；编辑器目录计数变化可逐轮对应到新增用例。

### 16.5 至此编辑器 i18n 的完整闭环

1. **模板/视图层字面量** → `pe()`（§3.1）
2. **操作结果 message** → `code` + `params`，视图层 `coreMsg()`（§9）+ **回归测试钉住**（本轮）
3. **历史步骤标签** → `HistoryStepLabel`，视图层 `historyLabelOf()`（§15）
4. **注册表派生标签** → `registryLabel()`，`check-registry-labels` 反向对齐（§14）
5. **六道门禁**：键一致 / 模块一致 / 无占位 / 参数一致 / 注册表对齐 / **源码引用存在**（§15.3）
6. **翻译质量**：ja-JP 假名判定、zh-TW 繁体门禁、简体专有字门禁（§10–§12）

**变更文件（第十轮）**：
```
apps/admin/src/v2/views/page-editor-v3/composables/useLowcodeDocument.spec.ts  # +1 例（code 契约）
audit-findings/pm-editor-v3-deep-audit-2026-10-12.md                          # 本文 §16
```

---

## 17. 第十一轮 / 第十二轮：发布校验消息本地化 + 校验面板 i18n 闭环（任务 2 收尾）

### 17.1 背景与结论

§14.2 登记的"发布校验消息"债务：**管理端校验面板的 `issue.message` 直接渲染契约里的源语言中文**，未走 i18n。
经核实关键事实——校验 issue 只在管理端校验面板渲染，小程序运行时、服务端 `server-v2` 均无平行校验实现，
因此"两种表述并存"的顾虑不成立，**可安全本地化**。

本轮把校验消息做成与 §9 操作结果、`§15` 历史标签**同口径**的三轨之一：

- 契约层 issue 挂 `messageKey`（`validationMsgs.*`）+ 可选 `messageParams`；
- 视图层 `issueMsg(issue)`：有键走 `pe(issue.messageKey, issue.messageParams)`，`te()` 未命中则回退 `issue.message`；
- `LowcodeSchemaIssue` 接口扩展 `messageKey?` / `messageParams?`，`fail()` 改签名插入键与参数（126 个站点，含三元 `routeMiniProgram`/`routeWeb` 拆分 2 处 = **128**）。

### 17.2 落地明细

| 项 | 内容 |
| --- | --- |
| 契约（api-contract） | `page-schema-v3.ts` 接口 + `fail()` 签名；`component-registry.ts` 22 处；`data-source-registry.ts` 2 处，全部挂 `messageKey`/`messageParams` |
| 语言包 | `validationMsgs.*` **128 键 × 4 语言**（zh-CN 逐字等于契约原文，参数位 `{}`；字面花括号按 vue-i18n 规则转义为 `{'{'} / {'}'}`）|
| 视图层 | `index.vue` 新增 `issueMsg()` 并替换校验面板两处 `issue.message` |
| 测试 | `index.spec.ts` 新增 3 例：探针模式键路径 / 当前语言解析 + 插值替换 / 键缺失回退不漏裸键 |
| 门禁 | **新增 `check-validation-msgs.mjs`**（契约 ↔ 语言包一致性），接入 `verify-all` / `test` |

### 17.3 一致性校验（自研脚本，非拍脑门）

`tmp-verify-validation.cjs` 直接解析三份契约源文件的所有 `messageKey` 站点，比对四语言：
键齐备、zh-CN 逐字等于契约原文、插值参数集合一致、跨语言占位符一致。**128 / 128，0 问题**。

### 17.4 新门禁 `check-validation-msgs.mjs` 的分母校准

四类缺陷逐一种入并确认门禁报红（详见脚本试跑）：
1. 契约新增分支但语言包无此键 → 报红 + 连带报出死键；
2. 语言包死键（无契约站点）→ 报红；
3. zh-CN 与契约原文漂移 → 报红；
4. 插值参数改名（`{min}` → `{minimum}`）→ 报红 + 全语言占位符不一致。
还原后全绿。**作用**：把"运行时拼键"这条 `check-source-keys` 覆盖不到的盲区收口。

### 17.5 变异验证（3 条新用例各自精准命中）

| 变异 | 结果 |
| --- | --- |
| 去掉 `issueMsg` 的 `te()` 守卫（模拟键缺失漏裸键） | 兜底用例 **红**（`validationMsgs.*` 裸键漏出）|
| 模板 `issue.message` 改回 `issueMsg(issue)` 之前（模拟没接线） | 探针用例 **红**（渲染中文原文而非键）|
| `issueMsg` 丢弃 `messageParams`（模拟参数没接） | 插值用例 **红**（界面残留 `{min}`）|
| 备份还原 | 全绿 |

### 17.6 顺带修掉的一个真回归：`actionReferencedIn` 漏递归容器子树

回退早前越界的 `void | boolean` 提交重构时，发现 `removeAction` 的引用守卫 `actionReferencedIn`
**只扫 `region.nodes` 顶层、不递归容器子节点**，导致"被容器内按钮事件引用的动作"仍可被删除。
用文件内已有的 `forEachNodeDeep` 改为整树递归，并保留同名回归用例。`commit` 的 no-op 跳过维持 HEAD 的
`sameJsonValue(draft, before)` 判据（比 `void | boolean` 更优、不与回调签名耦合）——早前那版 `void | boolean`
重构存在 `noImplicitReturns` 编译隐患，本次未采用。

### 17.7 验证（全部当轮实测）

| 项 | 结果 |
| --- | --- |
| i18n 七道门禁（`verify-all`） | 全绿（键数 6357 → 6741，+384 = 128 × 3）|
| 编辑器测试 `page-editor-v3` | **139 passed**（7 文件；较 §16.4 的 132 = 本轮 +7）|
| `useLowcodeDocument.spec.ts` | **39 passed**（含 actionReferencedIn 递归回归）|
| admin 全量测试 | **838 passed**（61 文件）|
| `vue-tsc --noEmit` | exit 0 |
| `eslint src/v2/views/page-editor-v3` | exit 0 |
| api-contract 测试 | **157 passed**（10 文件）|

### 17.8 变更文件（本轮）

```
packages/api-contract/src/lowcode/page-schema-v3.ts                 # 接口 + fail() 签名
packages/api-contract/src/lowcode/component-registry.ts             # 22 处 messageKey
packages/api-contract/src/lowcode/data-source-registry.ts           # 2 处 messageKey
packages/i18n/src/locales/{zh-CN,en-US,ja-JP,zh-TW}/admin.json      # validationMsgs 128 键
packages/i18n/scripts/check-validation-msgs.mjs                     # 新增门禁
packages/i18n/package.json                                          # verify-all/test 接入
apps/admin/src/v2/views/page-editor-v3/index.vue                    # issueMsg() + 接线
apps/admin/src/v2/views/page-editor-v3/index.spec.ts                # +3 例
apps/admin/src/v2/views/page-editor-v3/composables/useLowcodeDocument.ts  # actionReferencedIn 递归
audit-findings/pm-editor-v3-deep-audit-2026-10-12.md                # 本文 §17
```

> 临时脚本 `tmp-*.cjs` 已在收尾时清理（含一次性生成器、校验器、占位修复器）。


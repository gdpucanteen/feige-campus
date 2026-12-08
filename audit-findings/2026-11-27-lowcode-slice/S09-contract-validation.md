# S09 契约与校验切片报告 — schema v3、TS/Java 双校验器对账、限额、版本演进

> 切片：S09｜审查日期：2026-11-27｜模式：只读（未改业务代码/配置/测试，未做 git 写操作）
> 对照基线：`audit-findings/2026-11-27-lowcode-editor-review.md`（只对照/推翻，不复述）

## 摘要块

- 本片覆盖 TS 结构校验器 `packages/api-contract/src/lowcode/page-schema-v3.ts`（1049 行）、Java 对账实现 `server-v2/feige-platform/.../LowcodeSchemaPrecheck.java`（920 行）、visibleWhen、三份注册表校验相关面、OpenAPI lowcode schema、两条 v2 门禁与 V174 迁移。
- 校验实际分四层：TS 核心结构校验；TS 注册表交叉校验（component-registry）；TS 路由/数据源/登录链辅助校验（route-registry / data-source-registry）；Java 发布前预检（内嵌三份注册表副本）。编辑器与小程序运行时只跑前两层；第三层只被内置模板自检复用；发布闸靠 Java 内嵌副本。
- **基线 P1-7 修正/推翻**：旧结论称两份实现"靠人肉同步、缺自动对账"。本片取证证明：当前**已存在实质性规则分歧**（非"将来可能漂移"），清单见 F1–F7、F11–F19；真正做 Java⇄TS 文本解析对账的只有路由表、原生动作表、样式表三类注册表，**结构规则（限额/必填/正则/枚举/条件/引用）零自动对账**。
- 实跑：`check-contract-sync.mjs` exit 0；`check-schema-catalog.mjs` exit 0；api-contract 5 个测试文件 62 用例全绿。边界探针（300/301/400/1001 节点、255/257KB 含中文、深 4/5 层、20 条规则样例）在 TS 侧纯函数跑通；Java 侧本轮未编译运行，判定均为静态比对并在"未能验证"节标注。
- 发现计数：**P0 = 0，P1 = 10，P2 = 13**（合计 23 条）；其中新发现或对基线的实质修正 15 条；可执行证据 6 组；对账矩阵 1 张（§4）。
- 最需汇总方注意：① 节点总数上限 TS 300 / Java 1000 不一致，301–1000 节点文档可过 Java 发布闸但被端侧校验拒；② Java 条件校验缺算子枚举与 value 规则、事件 actionId 悬空不查、region id 重复不查、props 字段数不查；③ `templateKey`/`themeRef` 在 OpenAPI/TS 可选而 Java 必填，契约三向不一致。
- 本片未验证：Java 预检测试未在本机编译运行；编辑期预览条件上下文与运行时是否同口径未差分；存量 v1/v2 文档运行时降级未实测；staging/prod 真实链路未验证。

---

## 1. 审查范围、取证与方法

### 1.1 入口文件

| 面 | 文件 |
|---|---|
| TS 核心校验器 | `packages/api-contract/src/lowcode/page-schema-v3.ts` |
| visibleWhen 类型/算子 | `packages/api-contract/src/lowcode/visible-when.ts` |
| 注册表（校验相关面） | `component-registry.ts`、`action-registry.ts`、`data-source-registry.ts`、`style-spec.ts`、`route-registry.ts`、`settings-operations.ts`、`native-actions.ts`、`i18n-key-spec.ts` |
| Java 对账实现 | `server-v2/feige-platform/src/main/java/com/feige/v2/platform/lowcode/LowcodeSchemaPrecheck.java` |
| Java 测试 | `LowcodeSchemaPrecheckTest.java`（69 个 @Test）；`feige-bootstrap/.../PageLowcodeAdaptersIT.java`（不涉及预检规则） |
| 契约 | `packages/api-contract/openapi.yaml`（20018–20330 行 Lowcode* 段）；生成类型 `generated/typescript/schema.d.ts`（1,875,578 字节，存在） |
| 门禁 | `scripts/v2/check-contract-sync.mjs`、`check-schema-catalog.mjs` |
| 迁移 | `V174__page_template_page_key.sql` |
| 调用点 | `apps/admin/.../useLowcodeDocument.ts:1713-1739`；`apps/mini-program/.../runtime/runtime-page-store.ts:84-103`；`feige-web/.../V2AdminOperationController.java:240-360`；`PagePublisher.java:228-247` |

### 1.2 实跑证据

| # | 命令/动作 | 结果 |
|---|---|---|
| E1 | `node scripts/v2/check-contract-sync.mjs` | exit 0（无 problem 输出） |
| E2 | `node scripts/v2/check-schema-catalog.mjs` | exit 0：188 迁移 / 177 建表 / 175 存活 / 孤儿表 0 / problems 0 |
| E3 | `npx vitest run tests/page-schema-v3.spec.ts tests/visible-when.spec.ts tests/route-registry-java-parity.spec.ts tests/native-actions-java-parity.spec.ts tests/style-spec-java-parity.spec.ts` | 5 文件 62 用例全绿（636ms） |
| E4 | esbuild 打包 `page-schema-v3.ts` → 工作区 `schema-v3.bundle.mjs`；`probe.mjs` 跑边界文档与规则探针 | 见 §5、附录 A |
| E5 | 两侧注册表计数比对（PowerShell 正则） | 组件 59=59；数据源 31=31；原生动作 8=8 |
| E6 | 字节口径计算（probe.mjs） | 紧凑 JSON：TS `utf8ByteLength` == Node `Buffer.byteLength(utf8)`（260283==260283）；美化缩进 +345 字节；UTF-16 code unit 数 87179 |

> 临时产物（bundle、probe）位于本代理工作目录，未写入仓库；本轮未执行任何 Maven 构建。

### 1.3 校验链路分层（取证自调用点）

1. **TS 核心** `validateLowcodePageSchema`：结构、限额、枚举、必填、条件形态、动作形态、绑定存在性、未知字段。编辑器 `useLowcodeDocument.ts:1713`、草稿导入 `:1735`、小程序运行时 `runtime-page-store.ts:84` 调用。
2. **TS 注册表交叉** `checkSchemaAgainstRegistry`：组件登记、propsSchema/styleSchema、每组件允许事件、容器承重、绑定目标面。编辑器 `:1715`、运行时 `:87` 调用。
3. **TS 辅助校验**：`validateSchemaRoutes`（路由/参数白名单、外链域名、原生动作登记、登录链成环与开放重定向，`route-registry.ts:351`）；`validateSchemaDataSources`（sourceId 登记、`from` 字段白名单，`data-source-registry.ts:836`）。**两者仅被 `templates.ts:2970-2975` 内置模板自检调用**；编辑器与运行时均未调用（grep `validateSchemaRoutes`/`validateSchemaDataSources` 在 `apps/` 下 0 命中）。
4. **Java 预检** `LowcodeSchemaPrecheck.requireV3Safe`：草稿新建/追加、发布、回滚统一调用（控制器 247/303/320/356；`PagePublisher.java:239`），内嵌组件/路由/数据源/原生动作/设置操作五份白名单副本。

---

## 2. schema v3 的完整形状与不变量

### 2.1 顶层形状（TS `LowcodePageSchemaV3`，page-schema-v3.ts:275-286；OpenAPI 20284-20315）

```
schemaVersion      '3.0' | '3.1' | '3.2'（冻结枚举；未知版本拒）
pageKey            标识符（^[a-z0-9](?:[a-z0-9_-]{0,30}[a-z0-9])?$）
target             非空数组 ⊆ {h5, mini-program}
pageMeta           { title 1..60, route{h5, miniProgram}, templateKey?, description? }
themeRef?          主题标识（TS 可选；Java 必填，见 F6）
regions[]          { id, layout{type}, nodes[], slots? }
actions[]          { id, actionType, config }
dataBindings[]     { sourceId, targetNodeId, fieldMapping[{from,to}] }
compatibility      { minSupportedVersion semver, supportedTargets[], maxNodes?, maxSchemaBytes? }
fallback           { mode, message 1..120 }
releaseMeta?       { createdBy, createdAt ISO8601 }（草稿不填；发布由服务端补）
releaseId?         rel_ 前缀形态；草稿留空
```

### 2.2 节点形状（page-schema-v3.ts:265-273）

```
{ id, componentType, componentVersion, props{}, style{}, events[{event, actionId}], visibleWhen? }
```

- **不变量（两侧一致部分）**：id 全站唯一（节点/区域/动作/绑定目标分别查重）；组件类型在白名单；版本语义；props/style 为对象；事件 ∈ {tap, long-press}；动作 id 被事件引用必须存在；绑定 targetNodeId 必须存在；未知字段两侧均拒绝（见 §6）。
- **版本特性**：3.1 允许容器 `nodes` 嵌套；3.2 允许绝对定位（left/top/width/height）与槽位；`upgradeSchemaVersion` 按内容升版（编辑器 `useLowcodeDocument.ts:1725`）。
- **交易红线**：`TRANSACTION_CRITICAL_COMPONENTS`（下单/付款/确认/评价入口）不得挂 visibleWhen；身份来源绑定节点不得被条件剔除；租户上下文字段（tenantId/schoolId 等）禁止经导航参数/表单映射传递。

### 2.3 限额常量对照（TS:40-54 ↔ Java:24-35）

| 限额 | TS | Java | 一致 |
|---|---|---|---|
| Schema 体积 | 262144 字节 | 262144 字节 | 口径不同，见 §5 |
| 单区域节点 | 100 | 100 | ✅ |
| 节点总数 | 300（硬顶 1000） | **1000** | ❌ F1 |
| 区域数 | 30 | 30 | ✅ |
| 嵌套深度 | 4 | 4 | ✅ |
| 动作数 | 64（:45/:800） | 64（:28/:660） | ✅ |
| 每节点事件 | 8（:47/:674） | 8（:578 硬编码） | ✅ |
| 每动作参数 | 16（:49/:487） | 16（:784 硬编码） | ✅ |
| 绑定数 | 32（:46/:890） | 32（:29/:833） | ✅ |
| 映射条数 | 16 | 16 | ✅（绑定映射两侧都查；动作映射条数见 F15） |
| 每节点 props 字段 | 32（:50/:668） | **未检查** | ❌ F5 |

---

## 3. 分层校验与发布闸（草稿 vs 发布）

### 3.1 服务端调用事实（控制器静态阅读，Java 测试未运行）

| 路径 | 代码位置 | 预检 | expectedPageKey |
|---|---|---|---|
| 发布 | `V2AdminOperationController.java:247-249` | `requireV3Safe(schema)` | 不传 |
| 草稿新建 | `:319-321` | `requireV3Safe(body.schema(), declaredPageKey(body.schema()))` | **schema 自身 pageKey（自比，永不触发不一致）** |
| 草稿追加 | `:355-356` | `requireV3Safe(..., 模板头草稿 pageKey)` | 模板头草稿 |
| 回滚 | `:360-361` | `requireV3Safe` | 模板头草稿 |
| 领域发布 | `PagePublisher.java:238-247` | `requireV3Safe` + checksum/修订号匹配 | — |

### 3.2 结论：哪些规则只在发布时跑

- **schema 结构规则在草稿与发布是同一个 Java `requireV3Safe`**：不存在"草稿存得进、发布必拒"的纯结构规则分叉。
- 发布额外闸：checksum 与当前草稿匹配、修订号存在（`PagePublisher.java:235-237`）；运行时拉取后再跑 TS 核心 + 注册表交叉校验（`runtime-page-store.ts:84-92`），失败走 stale 降级。
- **真正的"能存/不能存"分叉在端侧与服务端之间**：TS 编辑器放行但 Java 服务端拒存的组合（见 F6、F13、F17），以及 Java 放行但 TS 运行时拒渲染的组合（F1、F14、F15）。具体样例：
  - 样例 A（编辑器放行、服务端拒存）：文档不带 `pageMeta.templateKey` 且不带 `themeRef`——TS 核心校验通过（probe `缺 templateKey` ok=true、`缺 themeRef` ok=true），Java `:418`/`:376` 拒。
  - 样例 B（服务端放行、端侧拒渲染）：400 节点分摊到 4 个区域——Java 总数闸 1000 放行；TS 总数闸 300 拒（probe `nodes=400` ok=false, `NODE_LIMIT_EXCEEDED`）。运行时拉到该文档会走 stale 降级。
  - 样例 C（契约合法、服务端拒存）：按 OpenAPI `LowcodePageMeta`（required 仅 title）构造的文档缺 `templateKey`，Java 400。
- 草稿新建的 slug 一致性检查是自比（`expectedPageKey` 取自 schema 自身），与模板 slug 的对账只在追加路径生效；新建路径不校验 schema.pageKey 与模板 slug 是否一致。

---

## 4. 逐规则对账矩阵（核心）

图例：✅ 一致；⚠️ 单侧实现/口径不同；❌ 已实测或静态确认不一致。行号为本轮阅读时所在文件行。TS = `page-schema-v3.ts`（除注明）；Java = `LowcodeSchemaPrecheck.java`。

### 4.1 顶层与形状

| # | 规则 | TS 位置/判据 | Java 位置/判据 | 判定 |
|---|---|---|---|---|
| R1 | schemaVersion 枚举 3.0/3.1/3.2 | :724 `LOWCODE_SCHEMA_VERSIONS` 外 → `SCHEMA_VERSION_UNSUPPORTED` | :363 不在集合 → 拒 | ✅ |
| R2 | pageKey 标识符形态 | :726 `ID_RE` | :366-367 `PAGE_KEY` 正则 | ✅ 形态 |
| R3 | pageKey 必须在路由注册表 | 核心层不查；`validateSchemaRoutes`（route-registry.ts:297）只查动作引用，不查根 pageKey | **:367 根 pageKey 必须在 `PAGE_ROUTES`** | ⚠️ Java 单侧加强：TS 编辑器/运行时不校验根 pageKey 登记 |
| R4 | target 非空、元素枚举、去重 | :736-741（内部 Set 去重） | :398-407（不去重） | ⚠️ 去重行为差异，无安全后果 |
| R5 | pageMeta 对象 + title 1..60 | :750-751 | :416 仅 `textPresent`，**无长度上限** | ❌ F12 |
| R6 | pageMeta.templateKey 形态 | :782-783 可选；填了才校验 | :418 **必填** | ❌ F6 |
| R7 | route 形态（h5 / miniProgram） | :754-774 按 target 校验路由正则 | :424-432 按注册路由逐端匹配 | ⚠️ Java 同时核对登记路由；TS 核心只查形态 |
| R8 | themeRef 存在性与形态 | :790-791 可选 | :376 **必填**，再正则 | ❌ F6 |
| R9 | 未知根字段拒绝 | :721 `rejectUnknownFields`（helper :183-192） | :360 `rejectUnknown` | ✅（均拒绝，不剥离，见 §6） |
| R10 | compatibility 对象、minSupportedVersion semver、supportedTargets 非空 | :970-984 | :865-876 | ✅ |
| R11 | compatibility.maxNodes 范围 1..硬顶 | :985-989（上限 1000） | :872 1..1000 | ✅ 范围；**实际闸口不同**（F1） |
| R12 | compatibility.maxSchemaBytes 范围 | :991-995（≤262144） | :873 范围校验；**字节闸未采用该覆盖值** | ❌ F16 |
| R13 | fallback 对象 + mode 枚举 + message 1..120 | :999-1013 | :877-880 | ✅ |
| R14 | releaseMeta createdAt RFC3339、createdBy 非空 | :1016-1030 | :885-888 | ✅ |
| R15 | releaseId 形态 `rel_` 前缀 | :729-731 `RELEASE_ID_RE` | 无正则（仅未知字段白名单） | ❌ F18 |

### 4.2 区域 / 节点 / 限额

| # | 规则 | TS | Java | 判定 |
|---|---|---|---|---|
| R16 | 区域数 ≤ 30 | :828 | :520 | ✅ |
| R17 | 区域 id 形态 | :845 `ID_RE` | :532 `validId` | ✅ |
| R18 | 区域 id 唯一 | :847-848 `Set` 查重 → `ID_DUPLICATED` | **无查重** | ❌ F4 |
| R19 | 区域至少一个节点 | :878-879 | :534-539 | ✅ |
| R20 | 单区域节点 ≤ 100 | :871 | :536 | ✅ |
| R21 | 节点总数 ≤ 上限 | :881-882 软 300（可被 compatibility 抬到硬 1000） | :543 固定 1000 | ❌ F1 |
| R22 | 节点 id 形态 + 全站唯一 | :652-657 | :568-570 | ✅ |
| R23 | componentType 白名单 | 核心层仅正则 :659；注册表交叉层 59 项 | :572 硬编码 59 项 | ✅（数量 E5 取证 59=59）；注册表内容漂移见 F8 |
| R24 | componentVersion | :662 semver 正则；注册表层主版本一致且 ≤ 注册版本 | :573 **硬编码 equals "1.0.0"** | ❌ F13 |
| R25 | props 为对象 | :666 | :574 | ✅ |
| R26 | props 字段数 ≤ 32 | :668-670 | **无计数** | ❌ F5 |
| R27 | events 数组 ≤ 8 | :674 | :578 | ✅ |
| R28 | event 枚举 tap/long-press | :684 | :583 | ✅ |
| R29 | event.actionId 形态 | :687 | :583 `validId` | ✅ 形态 |
| R30 | event.actionId 引用存在 | :687 `actionIds.has(...)` → `EVENT_ACTION_UNKNOWN` | **不查存在性** | ❌ F3 |
| R31 | style 对象 + 键白名单/值类型/枚举/数值区间 | :672 委托 `checkStyle` :402-450 区间来自 style-spec | :575/:628-650 键与枚举硬编码；数值仅 `isNumber`，**无 min/max** | ❌ F19 |
| R32 | visibleWhen 形态（见 §7） | :693-697 调用 + `checkCondition` :451-476（算子/value/类型/未知键） | :590 调用 + `checkCondition` :611-620（仅 fieldPath + onMissing） | ❌ F2 |
| R33 | 仅容器/布局类可携带 children | 核心层不查；注册表交叉层 `supportsChildren` | :599 `CHILD_BEARING_TYPES` | ⚠️ TS 依赖第二层；编辑器/运行时会跑第二层，Java 自查 |
| R34 | 嵌套深度 ≤ 4 | :704-705 | :602 | ✅（probe：深 4 过、深 5 拒） |
| R35 | 非容器带 children 拒绝 | :701-703 | :600 | ✅（Java 测试 `nodesOnNonContainerRejected`） |

### 4.3 动作

| # | 规则 | TS | Java | 判定 |
|---|---|---|---|---|
| R36 | 动作数 ≤ 64 | :800 | :660 | ✅ |
| R37 | 动作 id 形态 + 唯一 | :531 / :622-625 | :666-668 | ✅ |
| R38 | actionType 枚举（11 类） | :535 `ACTION_TYPES` | :669 `ACTION_TYPES` | ✅ |
| R39 | config 对象 | :539 | :670-671 | ✅ |
| R40 | params 条数 ≤ 16 | :487 | :784 | ✅ |
| R41 | params 键/值类型、值 ≤ 256 | :490-514 | :782-790 `checkParams` | ✅ |
| R42 | navigate.target 枚举 | :575 | :689 | ✅ |
| R43 | internal-page：pageKey 登记 + 参数白名单 | 核心层不查；`validateSchemaRoutes` route-registry.ts:296-303 | :691-694 | ⚠️ TS 第三层未接闸门（F9） |
| R44 | mini-program-route / h5-route：route 登记 + 参数白名单 | 第三层 :305-313 | :695-703 | ⚠️ 同 F9 |
| R45 | external-link：https 形态 | :568 `EXTERNAL_URL_RE` | :705 | ✅ 形态 |
| R46 | external-link：域名白名单 feige.com/.feige.com | 第三层 :316-318；核心层注释"发布前校验" | :706 内联 `allowedExternalUrl` :891-897 | ⚠️ TS 核心不查域名；端侧纵深见 F9 |
| R47 | track-event.eventKey 非空 | :577 | :712 `textPresent` | ✅ 存在性 |
| R48 | track-event.eventKey 正则 `[a-z0-9_.-]{1,64}` | :586-588 | **无正则** | ❌ F11 |
| R49 | call-phone.phoneNumber 非空 | :581 | :727 `textPresent` | ✅ 存在性 |
| R50 | call-phone.phoneNumber 正则 `[0-9+()-]{5,20}` | :582-584 | **无正则** | ❌ F11 |
| R51 | open-modal：title/content 至少一个 | **规则表 required=[]（均可空）** :169 | :729 至少一个必填 | ❌ F17 |
| R52 | copy-text.text 必填 | :176 | :728 | ✅ |
| R53 | native-business-action：nativeActionKey 登记 | 核心层仅 `NATIVE_ACTION_RE`；第三层 :257-265 | :715-723 查 `NATIVE_ACTIONS` | ⚠️ F9 |
| R54 | form-submit：nativeActionKey 登记 | 第三层 :267-288；核心层仅形态 :596-599 | :749-757 | ⚠️ F9 |
| R55 | form-submit：fieldMapping 参数白名单 + 禁列租户键 + fieldKey ≤64 | 第三层 :279-287；核心层 :605-611 查禁列与 fieldKey 形态 | :764-772 | ⚠️ 登记面靠 F9；禁列/形态两侧一致 |
| R56 | form-submit：fieldMapping 条数 ≤ 16 | **核心层无条数检查** :602-613 | :759-761 `MAX_FIELD_MAPPINGS` | ❌ F15 |
| R57 | settings-save：operationKey 登记 | :615-618 `findSettingsOperation` | :735-741 | ✅ |
| R58 | login-gate.continueActionId 引用存在且非 login-gate | :815-818 | :710 形态 + :817-826 链上存在性/类型 | ✅ 表层 |
| R59 | login-gate 链成环检测 | 第三层 `checkLoginChains` :326-348；核心层不查 | :817-821 | ⚠️ F7 |
| R60 | login-gate 链禁止落到 external-link | 第三层 :339-341；核心层不拦 | :825 | ❌ F7 |
| R61 | 动作 config 键白名单 | :542/:549-552 `ACTION_ALLOWED_CONFIG_KEYS` | :672-673 | ✅ |

### 4.4 绑定 / 引用完整性

| # | 规则 | TS | Java | 判定 |
|---|---|---|---|---|
| R62 | 绑定数 ≤ 32 | :890 | :833 | ✅ |
| R63 | sourceId 标识符形态 | :925 `SOURCE_ID_RE` | :840 `SOURCE` 正则 | ✅ 形态 |
| R64 | sourceId 数据源登记 | 第三层 `validateSchemaDataSources` :841-845 | :840 `DATA_FIELDS.containsKey` | ⚠️ TS 第三层未接闸门（F9）；字段集对账无守卫（F8） |
| R65 | targetNodeId 存在 | :928-929 | :841 | ✅ |
| R66 | mapping.from 字段白名单 | 第三层 :847-855；核心层 :943 形态 | :858 | ⚠️ F9/F8 |
| R67 | mapping.to 路径形态 | :943 `FIELD_PATH_RE` | :860 **强制 `props.` 前缀** | ❌ F14 |
| R68 | mapping 条数 ≤ 16 | :931 | :851 | ✅ |
| R69 | 悬空动作 id（被事件/链引用） | R30 / R58 | R30 不查；R58 查 | ❌ F3 |
| R70 | pageKey 与模板不一致 | 追加路径由控制器比对；核心层不查 | 控制器 :355-356 比对；预检 `expectedPageKey` :370 | ⚠️ 新建路径自比（§3.2） |
| R71 | 重复 nodeId | :663 查重 | :565 查重 | ✅ |

### 4.5 扫描与输出

| # | 规则 | TS | Java | 判定 |
|---|---|---|---|---|
| R72 | 危险串扫描（javascript:/vbscript:/data:text/html/<script） | :346-366 先 `toLowerCase` 再子串匹配 | :899-906 同四枚、同样 `toLowerCase(Locale.ROOT)` | ✅ |
| R73 | 问题条数截断 | 全量返回 | :36 上限 12 条后追加汇总 | ⚠️ 观测差异（F20） |
| R74 | 问题结构 | `{code,path,message,messageKey,messageParams}` | 拼接中文字符串，单一 `VALIDATION_FAILED` | ❌ F20 |

---

## 5. 限额实现细节：256KB 口径取证

### 5.1 两侧口径

- **TS**（page-schema-v3.ts:1036）：`utf8ByteLength(JSON.stringify(input))`——校验入口先解析为对象（:714 起），对解析后对象重新序列化，再按 UTF-8 字节计数；额度取 `compatibility.maxSchemaBytes` 与硬顶的较小值（:1040-1042）。编辑器侧 `useLowcodeDocument.ts:1720` 同口径。
- **Java**（LowcodeSchemaPrecheck.java:344-347）：`schema.getBytes(StandardCharsets.UTF_8).length`——对**收到的原始请求字符串**直接按 UTF-8 编码计数，发生在 JSON 解析之前。

### 5.2 实测数据（E4/E6，含中文文档）

| 文档 | UTF-8 字节（TS 口径 = 紧凑 JSON UTF-8） | 美化缩进 2 空格 UTF-8 | UTF-16 code units | TS 判定 |
|---|---|---|---|---|
| 中文 86,540 字 | 260,283 | 260,628（+345，+0.13%） | 87,179 | ok |
| 中文 87,222 字 | 262,329 | 262,674 | 87,861 | 拒 `SCHEMA_BYTES_EXCEEDED` |

- 单中文字 = 3 UTF-8 字节 / 1 UTF-16 unit；🚀 = 4 UTF-8 字节 / 2 UTF-16 units（probe 口径对比行）。
- **结论**：两侧都不是按 UTF-16 或字符数算；紧凑 JSON 下两侧数值相等（260,283==260,283 实测）。口径分叉点：
  1. 原始串含缩进/空白：Java 计原始串（更大），TS 计归一化序列化；
  2. 重复 JSON 键：TS 序列化保留最后一个值，Java 原始串包含两份；
  3. 解析失败：Java 先过字节闸再解析；TS 先解析再计字节；
  4. `compatibility.maxSchemaBytes` 下调：TS :1040-1042 实际采用；Java :344 字节闸只用常量，:873 仅校验取值范围——**Java 忽略文档自报的下调额度**（F16）。
- OpenAPI 侧：草稿/发布 schema 串 `maxLength: 262144`（19937/19943/19957）；运行时响应 schema `maxLength: 524288`（20328，512KB 历史遗留口）。

---

## 6. 未知字段：拒绝还是剥离

- **两侧均拒绝，不剥离**。TS :721 `rejectUnknownFields`（helper :183-192）命中即 `UNKNOWN_FIELD`；Java :360 `rejectUnknown` 命中即收集进 issues。白名单分别维护在 `ROOT_FIELDS`（TS :79）与 Java 顶层白名单（:361）。
- 影响：旧草稿若带 v1/v2 时代的额外键，编辑器导入 `loadFromJson` 直接拒载（`useLowcodeDocument.ts:1735-1738`），服务端保存同样拒；**没有"剥离未知字段后保留"的升级路径**。3.0→3.1→3.2 的字段演进靠 `upgradeSchemaVersion` 按内容升版，不做未知键清洗。
- 两侧白名单是否逐项一致：本轮未做键级 diff（见未能验证）；矩阵 R9/R61 仅覆盖根级与动作 config 级。

---

## 7. visibleWhen 条件分析

### 7.1 算子语义（TS visible-when.ts:17 枚举；求值 :43-55；page-schema-v3.ts:451-476 形态校验）

| 算子 | 语义 | value | 类型约束 |
|---|---|---|---|
| `eq` | 相等 | 必填 | string/number/boolean |
| `ne` | 不等 | 必填 | string/number/boolean |
| `exists` | 字段存在 | **禁带** | — |
| `not_exists` | 字段不存在 | **禁带** | — |

`onMissing` ∈ {`show`, `hide`}；缺省 fail-open（apply-overlays.ts:10-12）。

### 7.2 缺失字段 / 类型不匹配（TS 实测）

- 缺 `fieldPath` → `CONDITION_INVALID`；算子非法（probe `operator=gt`）→ 拒；`eq` 缺 value（probe）→ 拒；`exists` 带 value（probe）→ 拒；value 为对象/数组 → 拒；`onMissing` 非法 → 拒。
- **Java `checkCondition`（:611-620）只校验 fieldPath 正则与 onMissing，不校验算子枚举、value 必填/禁带、value 类型**——F2。静态阅读未运行 Java，标记未执行验证。

### 7.3 安全：字段路径能否越界到非绑定数据

- **求值器已定位**：`isConditionMet`（visible-when.ts:40-55），上下文固定为该节点 overlay 合并后的 `merged.props`（apply-overlays.ts:87、:91），**不跨节点、不读全局状态**；`readPath`（:30-37）按 `.` 分段索引对象自有键，中段非对象即返回 undefined。
- 残留面：条件校验器只约束 `fieldPath` 形态（`^[a-zA-Z0-9_.]{1,64}$`），不把路径段与该节点绑定数据源的字段白名单对账；可引用 props 中编辑器/组件自带键与绑定键混合段。`__proto__`/`constructor` 类段在 plain object 上读到的是原型方法（非用户数据），未发现可跨绑定源取值的路径；编辑期预览上下文是否与运行时同口径，记未能验证。
- 租户上下文字段（tenantId/schoolId 等）在导航参数与表单映射层禁列（route-registry.ts:195；Java :764-767）；条件 fieldPath 无对应禁列清单。

---

## 8. 引用完整性

| 场景 | TS | Java | 判定 |
|---|---|---|---|
| 动作 id 悬空（事件引用） | :687 存在性校验 | :583 仅形态 | ❌ F3 |
| 动作 id 悬空（login-gate continueActionId） | :815-818 存在 + 非 login-gate | :817-826 同 | ✅ |
| 数据源不存在 | 第三层 :841 登记校验（未接闸门） | :840 白名单 | ⚠️ F9 |
| pageKey 与模板不一致 | 追加路径控制器比对 | :366-371 + 控制器 :356 | ⚠️ 新建自比（§3.2） |
| 重复 nodeId | :655 查重 | :568-570 查重 | ✅ |
| 区域 id 重复 | :847-848 查重 | 无 | ❌ F4 |
| 绑定 targetNodeId 悬空 | :928 | :841 | ✅ |
| 表单映射参数不在原生动作白名单 | 第三层 :284 | :768 | ⚠️ F9 |

---

## 9. 版本演进

- **schemaVersion**：冻结枚举 3.0/3.1/3.2（TS :724；Java :363；OpenAPI :20294 enum 三处一致）。未知版本两侧拒；缺字段两侧拒。
- **v1/v2 旧文档**：`declaresSchemaVersion`（Java :905-910）/ TS 侧 `LOWCODE_SCHEMA_VERSION` 判定：**缺 schemaVersion 的旧文档整体跳过 v3 预检**，草稿与发布链路均走该旁路（控制器 :303/:320 先判 `declaresSchemaVersion`）。仓库内未发现 v1/v2 块模型 → v3 文档的迁移器；存量旧文档的运行时降级表现未实测（未能验证）。
- **兼容声明**：`compatibility.minSupportedVersion`（semver）+ `supportedTargets`；`maxNodes`/`maxSchemaBytes` 为文档自报额度，TS 夹到硬顶，Java 仅校验范围。
- **升版辅助**：`upgradeSchemaVersion`（编辑器序列化前）按容器/绝对定位内容把 3.0 抬到 3.1/3.2；纯 3.0 文档保持原版本字节兼容。
- 版本号与注册表 `componentVersion` 是两套语义，勿混（F13）。

---

## 10. 错误码 / 错误信息定位

- **TS**：每条 issue 带 `code`（如 `NODE_LIMIT_EXCEEDED`、`EVENT_ACTION_UNKNOWN`）、`path`（如 `regions[0].nodes[3].events[0].actionId`）、`message`、`messageKey`（i18n 词典键）、`messageParams`。编辑器/运行时可逐节点定位。
- **Java**：预检失败统一抛 `ErrorCode.VALIDATION_FAILED(10_001, 400, "请求参数校验失败")`（ErrorCode.java:13），message 为最多 12 条问题的中文拼接串（:36、:337-340）；不回传结构化 code/path。部分 Java 消息内联了字段名或路径片段（如 `actions[i].config.phoneNumber`），但条件类/顶层类消息常无节点定位。
- **运营视角**：服务端 400 响应只能看到"请求参数校验失败：……拼接文案"，无法按错误码分组、无法精确定位到第几个节点；与端侧 i18n messageKey 体系不对齐（F20）。

---

## 11. 对账测试有效性与盲区

### 11.1 现有测试

- TS：`page-schema-v3.spec.ts` 55 用例（结构/限额/条件/动作/绑定/版本/未知字段/契约冻结值）；`visible-when.spec.ts` 4；三份 Java 文本解析 parity：路由表、原生动作、样式表；`data-source-registry.spec.ts` 31 源登记面与契约 DTO 对齐。
- Java：69 个 @Test，覆盖 slug 一致性、注册表组件/页面键/数据源全量放行、动作红线、表单/原生/设置操作、路由参数、per-action 键、体积与 1001 节点、3.1/3.2、承重容器、深度、样式键、交易关键组件条件、身份来源、页面外观、i18n 键、分享、钱包/邀请/反馈数据源。

### 11.2 覆盖盲区（两侧共同或单侧）

**Java 侧无对应用例**（静态阅读测试文件确认）：条件算子枚举/value 必填/禁带/类型；事件 actionId 存在性；region id 重复；props 字段数 32；phoneNumber/eventKey 正则；pageMeta.title 长度；绑定 `to` 的 `props.` 前缀；form-submit mapping 条数；open-modal 至少一项；login-gate 链开放重定向（仅有自环成环用例）；`compatibility.maxNodes/maxSchemaBytes` 覆盖值；releaseId 形态；样式数值 min/max 区间；navigation.title / description / share.description 长度；target 重复去重。动作 64 / 事件 8 / 参数 16 / 绑定 32 / 映射 16 等数量限额两侧常量一致（§2.3），Java 测试 `limitsRejected` 仅覆盖体积与 1001 节点，其余数量上限也无负样例。

**TS 侧盲区**：open-modal 空 config、缺 templateKey/themeRef 的可选性、form-submit mapping 条数、binding `to` 非 props 前缀、componentVersion 兼容区间、外链域名白名单（第三层单测在 route-registry.spec.ts，但未接闸门）。

**对账机制盲区**：
- `check-contract-sync.mjs` 只做 OpenAPI ↔ 前端调用点、数据源 provider.path 契约背书（:2846-2860），**不解析两份校验器的规则**；
- 三份 parity spec 只解析 Java 源码里的注册表集合（路由/原生动作/样式），**结构规则（限额、必填、正则、枚举、条件、引用）没有任何自动对账**；
- 数据源 `DATA_FIELDS` 字段集合（Java :256 起）与 TS `fields` 白名单之间无 parity 测试（F8）；
- `PageLowcodeAdaptersIT.java` 为仓储往返用例，`REVISION_SCHEMA` 直接落库，**不经过预检**，不能作为校验有效性证据。

---

## 12. 发现清单

> 严重度按 SPEC §3：P0 资金/越权/未授权写入；P1 安全兜底缺口、契约三向不一致、必然漂移；P2 健壮性/观测/测试缺口。

### P1

**F1 节点总数上限两侧不一致：TS 软 300 / Java 固定 1000。**
TS :43 `MAX_NODES_TOTAL=300`、:44 硬顶 1000、:881-882 按 `min(maxNodes, 1000)` 判；OpenAPI `maxNodes` default 300、上限 1000（:20207）；Java :27 `MAX_NODES_TOTAL=1000`、:543 固定 1000。probe 实测：300 节点过、301/400/1001 节点 TS 拒；301–1000 节点文档可过 Java 发布闸，但 TS 运行时 `runtime-page-store.ts:84` 拒渲染走 stale 降级。建议：两侧统一为 300 软上限 + 同一硬顶，并加 parity 测试。

**F2 Java 条件校验缺算子枚举、value 必填/禁带、value 类型规则。**
Java `checkCondition` :611-620 仅查 fieldPath 与 onMissing；TS :451-476 查 4 算子、eq/ne 必填 value、exists/not_exists 禁带 value、value 标量类型与条件未知键。probe 实测 TS 拒 `gt`、拒 eq 缺 value、拒 exists 带 value；Java 判定未运行验证。建议：Java 补齐同套条件规则或抽共享断言样例。

**F3 Java 不校验事件 actionId 是否在 actions 中定义。**
Java :583 仅 `validId` 形态；TS :687 `actionIds.has(...)` 悬空即 `EVENT_ACTION_UNKNOWN`。probe `event actionId 悬空` TS 拒。Java 因先查区域后查动作，未做二次存在性回查。建议：动作表构建后回扫事件引用。

**F4 Java 不查重区域 id。**
Java :532 仅形态校验；TS :847-848 Set 查重。probe `region id 重复` TS 拒 `ID_DUPLICATED`。重复区域 id 会导致选区/状态归属歧义。

**F5 Java 不校验每节点 props 字段数上限（32）。**
TS :668-670；Java :574 仅判对象。probe `props=33` TS 拒。超限 props 可在 Java 闸下入库。

**F6 契约三向不一致：templateKey / themeRef 必填性。**
OpenAPI `LowcodePageMeta.required` 仅 title（:20230），`themeRef` 根级可选（:20299）；TS :782-783/:790-791 可选；Java :418 templateKey 必填、:376 themeRef 必填。probe 实测 TS 放行两者缺失。按 OpenAPI 合法构造的文档会被服务端 400。建议：以契约为准统一必填面，或在 OpenAPI 补 required。

**F7 login-gate 继续链的开放重定向/成环检查在 TS 核心层缺失，第三层未接闸门。**
Java :815-830 查成环 + 禁落 external-link；TS 仅 `validateSchemaRoutes`（route-registry.ts:326-348）实现，而该函数未被编辑器/运行时调用（F9）。probe `login-gate -> external-link` 在 TS 核心校验放行。Java 发布闸兜底，但端侧纵深缺失。

**F8 数据源字段白名单无 Java⇄TS 对账守卫。**
parity spec 只覆盖路由表、原生动作、样式；Java `DATA_FIELDS`（:256 起，31 源字段集）与 TS `LOWCODE_DATA_SOURCES[].fields` 字段集可静默漂移（一侧放行字段、另一侧拒），无测试发现。

**F9 TS 辅助校验器（路由/数据源/原生动作/登录链）未接入编辑器与运行时闸门。**
`validateSchemaRoutes`、`validateSchemaDataSources` 仅被 `templates.ts:2970-2975` 模板自检调用；编辑器 `useLowcodeDocument.ts:1713-1717`、运行时 `runtime-page-store.ts:84-89` 只跑核心 + 注册表交叉。发布前一致性完全依赖 Java 内嵌副本；端侧纵深与发布闸之间存在校验面空档。

**F10 Java 预检测试存在规则级盲区（清单见 §11.2）。**
69 个用例以注册表全量放行与红线样例为主，条件规则、悬空引用、重复 id、props 数、正则形态、长度上限、映射条数等均无负样例；测试不能证明两侧规则对齐。

### P2

**F11 phoneNumber / eventKey 正则 Java 未强制。** Java :727/:712 仅 `textPresent`；TS :582-584/:587-588 有形态正则。probe 实测 TS 拒 `abc-def`、`Bad Key!`。

**F12 pageMeta.title 长度 60 Java 未强制。** Java :416 仅非空；TS :750-751 1..60。probe `title=61 字` TS 拒。

**F13 componentVersion 校验语义不同：TS semver 兼容区间，Java 硬编码 1.0.0 等值。** TS :662 形态 + 注册表层主版本一致且 ≤ 注册版本（component-registry.ts:1437-1452 `resolveComponent`）；Java :573 `"1.0.0".equals(...)`。当前 59 个清单组件均为 1.0.0，行为重合；一旦某组件清单升 1.1.0，两侧立即分叉。

**F14 绑定 `to` 路径前缀规则单侧实现。** Java :860 强制 `props.` 前缀；TS :943 仅字段路径正则。probe `binding to 非 props.*` TS 放行。

**F15 form-submit fieldMapping 条数 TS 核心层不查。** Java :759-761 >16 拒；TS :602-613 无条数（16 上限只用于 dataBinding mapping）。probe `form-submit mapping=17` TS 放行。

**F16 字节限额口径与兼容性覆盖值：两侧口径不同源；Java 忽略 maxSchemaBytes 下调。** 详见 §5.2。Java :344 原始串 UTF-8；TS :1036 归一化序列化 UTF-8；Java :873 校验 maxSchemaBytes 范围但 :344 闸口未采用。

**F17 open-modal 必填规则两侧相反。** TS :169 required=[]（title/content 均可空）；Java :729 至少一项。probe `open-modal 空 config` TS 放行。

**F18 releaseId 形态 Java 不校验。** TS :729-731 `RELEASE_ID_RE`（`rel_` 前缀）；Java 仅白名单字段，无形态检查。

**F19 样式数值 min/max 区间 Java 未校验。** Java :643-648 数值仅 `isNumber`；TS 按 style-spec 的 num(0,80) 等区间判。字号/内边距越界值可过 Java 闸。

**F20 错误呈现粒度两侧不对齐。** Java 统一 `VALIDATION_FAILED(10001)` + ≤12 条拼接中文；TS 结构化 code/path/messageKey/params。运营无法按码分组或定位节点（§10）。

**F21 版本演进无旧文档迁移器，缺版本号文档整体旁路 v3 闸。** 见 §9；存量 v1/v2 文档的降级路径未实测。

**F22 根 pageKey 登记校验仅 Java 单侧实现。** Java :367 要求根 `pageKey` 命中 `PAGE_ROUTES`，:430-432 还把 route 与登记路由逐端匹配；TS 核心校验只判形态，`validateSchemaRoutes` 也只校验动作导航引用、不回看根 pageKey。编辑器可产生登记面之外的 pageKey 草稿，服务端保存时才拒。

**F23 限额常量两侧一致项已逐项核对**：区域 30、单区域 100、深度 4、动作 64、事件 8、参数 16、绑定 32、映射 16、体积 262144；唯一 Java 侧缺失的数量校验是 props 字段数（F5），唯一数值分叉是节点总数（F1）。本条为对账记录，非缺陷。

### 对基线结论的修正

- **修正基线 P1-7**（"两份实现靠人肉同步，缺自动对账"）：本片进一步给出**当前已不一致的规则清单**——F1（节点上限）、F2（条件规则）、F3（事件悬空）、F4（区域重复）、F5（props 数）、F6（必填三向）、F7（登录链开放重定向）、F11（电话/事件键正则）、F12（标题长度）、F13（版本语义）、F14（to 前缀）、F15（动作映射条数）、F17（open-modal 必填）、F18（releaseId）、F19（样式区间）；并明确真正自动对账的仅三类注册表，结构规则零守卫（F8/F9/F10）。
- 基线未提：字节口径分叉（F16）、错误码粒度（F20）、辅助校验器未接闸门（F9）、新建草稿 slug 自比（§3.2）。

---

## 13. 未能验证

1. **Java 预检未编译运行**：本机 `server-v2` 无 `target/` 产物，本轮未执行 `mvn test`；所有 Java 侧"放行/拒绝"判定均为静态阅读比对，未在 JVM 上复现。F1–F19 中 Java 单侧结论需补跑 `LowcodeSchemaPrecheckTest` 及针对探针样例的负样例后确认。
2. **条件求值上下文口径**：求值器已定位（visible-when.ts:40-55；apply-overlays.ts:85-97，上下文为节点 `merged.props`）；但编辑期预览构造的上下文键集、overlay 注入键与绑定字段白名单是否完全一致，未做差分核对。
3. **存量 v1/v2 文档**：缺 schemaVersion 的旧草稿在运行时如何降级、是否有历史脏数据命中旁路，未实测数据库与线上缓存。
4. **OpenAPI ↔ TS/Java 字段级白名单 diff**：未知字段白名单逐项一致性（R9/R61 之外的嵌套层）未做机器比对。
5. **staging/production 真实发布链路**：按 AGENTS.md 证据边界，真实通知/支付回调、对象存储、目标集群未实测；本片结论仅限本机静态阅读与纯函数探针。
6. **V174 迁移**：`page_key` 列与低代码模板表结构已读；历史行回填、唯一约束与存量数据兼容未在本机 MySQL 验证。

## 14. 本片验收标准对照（SPEC §4 S09）

| 验收项 | 落点 |
|---|---|
| schema v3 完整形状与不变量 | §2 |
| 逐规则对账表（尺寸/节点/区域/深度/动作/绑定/枚举/唯一性/引用/必填/类型/未知字段） | §4 矩阵 R1–R74 |
| 256KB 口径与中文/emoji 差值证据 | §5 + E6 |
| 未知字段拒绝/剥离与升级影响 | §6 |
| visibleWhen 算子/缺失/类型/越界 | §7 |
| 引用完整性六类场景 | §8 |
| 版本演进与未知版本处理 | §9 |
| 发布红线 vs 草稿校验差异与组合样例 | §3 |
| 错误码/文案/定位 | §10 |
| 对账测试有效性与盲区 | §11 |
| ≥15 发现 / ≥8 新发现或修正 / ≥5 证据 / ≥1 矩阵 / 未能验证节 | 23 条；15 条；6 组；§4；§13 |

## 附录 A：边界探针实测输出（TS 侧，节选）

```
[nodes=300 (分摊多区域)] ok=true
[nodes=301 (分摊多区域)] ok=false NODE_LIMIT_EXCEEDED 节点总数 301 超过上限 300
[nodes=400 (分摊多区域)] ok=false NODE_LIMIT_EXCEEDED 节点总数 400 超过上限 300
[nodes=1001 (分摊多区域)] ok=false NODE_LIMIT_EXCEEDED 节点总数 1001 超过上限 300
[bytes≈255KB]  中文=86540 TS_utf8=260283 compact=260283 pretty=260628 utf16=87179 ok=true
[bytes≈257KB]  中文=87222 TS_utf8=262329 compact=262329 pretty=262674 utf16=87861 ok=false SCHEMA_BYTES_EXCEEDED
[depth=4] ok=true    [depth=5] ok=false NODE_DEPTH_EXCEEDED
[condition operator=gt]  CONDITION_INVALID（算子只允许 eq/ne/exists/not_exists）
[event actionId 悬空]    EVENT_ACTION_UNKNOWN
[region id 重复]         ID_DUPLICATED
[props=33]               NODE_STRUCTURE_INVALID（props 最多 32 个字段）
[open-modal 空 config]    ok=true（Java 侧至少一项必填 → F17）
[缺 templateKey]         ok=true（Java 必填 → F6）
[缺 themeRef]            ok=true（Java 必填 → F6）
[phoneNumber 非法字符]    ACTION_CONFIG_INVALID
[eventKey 非法形态]       ACTION_CONFIG_INVALID
[componentVersion=2.0.0] ok=true（Java 仅认 1.0.0 → F13）
[form-submit mapping=17] ok=true（Java >16 拒 → F15）
[binding to 非 props.*]  ok=true（Java 强制 props. 前缀 → F14）
[title=61 字]            MISSING_REQUIRED_FIELD
[releaseId 非法]         RELEASE_ID_INVALID
[根级未知字段]            UNKNOWN_FIELD
[eq 缺 value]            CONDITION_INVALID
[exists 带 value]        CONDITION_INVALID
[login-gate -> external-link] ok=true（Java 拒 → F7）
[maxSchemaBytes=1024 基线] ok=true
口径对比: "中文混合 emoji 🚀 数字123" utf8=33 utf16=19；中文字=3 字节；🚀=4 字节
```

探针脚本与打包产物位于本代理工作目录（未入仓库）：`probe.mjs`、`schema-v3.bundle.mjs`。

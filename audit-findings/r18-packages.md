# R18 — packages 共享包审查报告（i18n / page-renderer-schema / shared-types / ui / api-core）

- 审查日期：2026-09-08
- 范围：`C:/Users/Admin/Desktop/feige-campus/packages` 下全部源码（排除 node_modules、dist 构建产物内容、coverage 报告）。实际覆盖 5 个包（任务点名的 4 个 + `api-core`）。
- 方法：全量逐行 Read + 跨语言 locale key/占位符程序化比对（4 locale × 11 模块 + 4 个聚合文件，0 差异）+ 全部单测运行（106 个用例全部通过：page-renderer-schema 50、api-core 31、shared-types 20、ui 5）+ i18n/page-renderer-schema tsc --noEmit 通过 + 调用方核查（apps/admin、apps/mini-program 全量 grep）。
- 结论：**未发现 P0/P1 级真实缺陷**。i18n 四语言 key 与插值占位符完全一致；page-renderer-schema 校验/样式/默认值经编译期 `Record<BlockType,...>` 约束完整；api-core 的 LRU/重试/编解码逻辑正确且被双端实际消费；ui 组件逻辑正确且被 admin 实际使用（ErrorBoundary、LanguageSwitcher）。以下为 4 个 P2 级内部一致性/边缘缺陷。

---

### BUG-1 [P2] progress-bar/progress-ring 样式计算绕过 BLOCK_DEFAULTS，value 默认值（60/75）成为死配置
- 文件：`C:/Users/Admin/Desktop/feige-campus/packages/page-renderer-schema/src/styles.ts` 行 208、234；对照 `src/defaults.ts` 行 192-193、206-207
- 现有代码：
  ```ts
  // styles.ts computeProgressBarStyle (行 208)
  const percent = Math.min(100, Math.max(0, ((Number(props.value) || 0) / (Number(props.max) || 100)) * 100))
  // styles.ts computeProgressRingStyle (行 234)
  const percent = Math.min(100, Math.max(0, ((Number(props.value) || 0) / (Number(props.max) || 100)) * 100))
  ```
  ```ts
  // defaults.ts
  'progress-bar': { value: 60, max: 100, ... },
  'progress-ring': { value: 75, max: 100, ... },
  ```
- 问题：同文件中所有其他 compute* 函数（computeTextStyle、computeImageStyle、computeDividerStyle 等）统一通过 `getProp(props, key, type)` 读取值以应用 BLOCK_DEFAULTS，唯独 progress-bar / progress-ring 直接读 `Number(props.value) || 0`。机制：`Number(undefined)` 为 `NaN`，`|| 0` 使缺省 value 固定回退到 0，`BLOCK_DEFAULTS` 声明的 60/75 永远不会被应用；触发条件为合法已发布的 schema 中 value 字段缺失（`parsePageSchema` 不注入默认值，`{type:'progress-bar', props:{}}` 即可触发）。后果：条形/圆环渲染为 0%（不可见），与 Admin 注册表中声明的默认值（utility-components.ts value/max default 60/100）表现不一致，破坏该包"Single Source of Truth"契约。
- 影响核实：当前两端渲染器（`apps/mini-program/src/pages/dynamic/renderers/composables.ts` 的 `getProgressPercent` 同样回退 0，admin 渲染器使用本地实现）均未调用这两个导出函数，故无线上可见故障，属包内部契约矛盾（P2）。
- 修复：与其他 compute* 保持一致，改用 getProp：
  ```ts
  const value = getProp<number>(props, 'value', type)
  const max = getProp<number>(props, 'max', type)
  const percent = Math.min(100, Math.max(0, (Number(value) / (Number(max) || 100)) * 100))
  ```
  （computeProgressRingStyle 同理；若判定 0 回退是有意设计，则应删除 BLOCK_DEFAULTS 中 value:60/75 两个死默认值并在注释中说明。）

### BUG-2 [P2] parsePageSchema 对任意含 blocks 的对象 schema 一律返回 migrated=true，迁移标记失真
- 文件：`C:/Users/Admin/Desktop/feige-campus/packages/page-renderer-schema/src/validation.ts` 行 112-132、150-151
- 现有代码：
  ```ts
  const normalized = normalizeLegacySchema(parsed)
  migrated = normalized !== parsed || Array.isArray(parsed)
  ```
  而 `normalizeLegacySchema` 对任何含 `blocks`（或 `components`）的对象都执行 `return { ...input, schemaVersion: ..., blocks }`，即使输入已是规范形状 `{ schemaVersion: 1, blocks: [...] }` 也会新建对象。
- 问题：`SchemaParseResult.migrated` 的语义是"schema 是否经过了一次遗留格式迁移"，但只要是对象（非顶层数组）且含 blocks，引用必然改变，`normalized !== parsed` 恒为 true。机制 + 触发条件：`parsePageSchema({ schemaVersion: 1, blocks: [...] })`（完全规范的 schema）→ `migrated === true`。后果：任何依赖 `migrated` 做"迁移后需回写/提示用户重新保存"判断的调用方会对每个正常页面误判。当前核实 apps/admin `usePageEditor.ts`（行 238、396）与 apps/mini-program `dynamic/index.vue`（行 96）只读取 `ok`/`schema`，未读 `migrated`，故为潜伏的 API 契约缺陷（P2）。
- 修复：改为比较语义等价性，仅在实际改变形状时置位：
  ```ts
  const normalized = normalizeLegacySchema(parsed)
  const wasArray = Array.isArray(parsed)
  const hadBlocks = isRecord(parsed) && Array.isArray((parsed as JsonRecord).blocks)
  migrated = wasArray || (isRecord(parsed) && Array.isArray((parsed as JsonRecord).components)) || (wasArray === false && hadBlocks === false && isRecord(normalized) && Array.isArray(normalized.blocks))
  ```
  或最简：让 `normalizeLegacySchema` 在无需迁移时返回原引用（`if (isRecord(input) && Array.isArray(input.blocks) && input.schemaVersion === CURRENT_SCHEMA_VERSION) return input`），`migrated` 判定即可保持不变且正确。

### BUG-3 [P2] MAX_SCHEMA_BYTES 以 UTF-16 字符数而非字节数校验，"500KB"上限实际可达约 2MB
- 文件：`C:/Users/Admin/Desktop/feige-campus/packages/page-renderer-schema/src/validation.ts` 行 4、140-142、202-210
- 现有代码：
  ```ts
  export const MAX_SCHEMA_BYTES = 500_000
  ...
  if (input.length > MAX_SCHEMA_BYTES) {   // input.length = UTF-16 code units
  ...
  serializedSize = JSON.stringify({ schemaVersion: CURRENT_SCHEMA_VERSION, blocks }).length   // 同样是字符数
  ```
- 问题：常量名与报错信息（"schema exceeds 500KB"）承诺按字节限制，实际按 UTF-16 码元计数。机制：中文/emoji 每字符序列化为 3-4 字节 UTF-8，一个 499,999 个汉字的 schema（约 1.5MB）能通过本包校验。触发条件：CJK 内容为主的大页面 schema。后果：包校验通过的 schema 在传输层被拒（Nginx 默认 `client_max_body_size 1m` 返回 413）或超出后端列宽/`max_allowed_packet`，前端得到与"schema 过大"提示相矛盾的失败，大小护栏形同虚设。
- 修复：用字节长度校验（`TextEncoder` 在所有目标环境可用）：
  ```ts
  const byteLen = (s: string) => new TextEncoder().encode(s).encode ? new TextEncoder().encode(s).length : s.length
  // 或缓存 encoder 实例：
  const encoder = new TextEncoder()
  if (encoder.encode(input).length > MAX_SCHEMA_BYTES) { ... }
  // 末尾同理：serializedSize = encoder.encode(JSON.stringify({...})).length
  ```

### BUG-4 [P2] LoadingButton 声明的 icon prop 从未渲染，传入静默无效
- 文件：`C:/Users/Admin/Desktop/feige-campus/packages/ui/src/types.ts` 行 26；`packages/ui/src/LoadingButton.vue` 行 1-30
- 现有代码：
  ```ts
  // types.ts LoadingButtonProps
  /** 图标 */
  icon?: string
  ```
  ```vue
  <!-- LoadingButton.vue template -->
  <span v-if="loading" class="btn-spinner" />
  <slot>{{ text }}</slot>
  ```
- 问题：`LoadingButtonProps` 公开声明 `icon?: string`，但组件模板/setup 完全未读取该 prop，也未解构到 `withDefaults`。机制 + 触发条件：任何调用方按类型提示写 `<LoadingButton icon="..." />` 都不会报错却看不到图标。后果：类型契约欺骗（declared-but-unused prop），图标功能缺失。当前核实 apps 中尚无 `LoadingButton` 使用点（admin 仅使用 ErrorBoundary、LanguageSwitcher），故无线上可见故障（P2）。
- 修复：渲染该 prop，例如：
  ```vue
  <span v-if="icon && !loading" class="btn-icon">{{ icon }}</span>
  <span v-if="loading" class="btn-spinner" />
  <slot>{{ text }}</slot>
  ```
  若确定不支持图标，则从 `LoadingButtonProps` 中删除 `icon` 字段，避免误导调用方。

---

## 重点排查过且确认无问题的项（防误报说明）

1. **i18n key 缺失/中英不一致**：程序化比对 zh-CN/en-US/zh-TW/ja-JP × 11 模块的全部扁平 key（缺失/多余）与 `{xxx}` 插值占位符集合，**0 差异**；4 个顶层聚合 JSON 与模块文件完全同步；ja-JP 的 `@review` 为刻意的审校标记。
2. **语言切换响应式**：`legacy:false` 下 `i18n.global.locale` 为 WritableComputedRef，`changeLocale` 赋值触发全局响应；`changeLocale` 先置 locale 再异步加载模块仅造成短暂回退（fallbackLocale zh-CN），属 I18N-002 设计权衡，非缺陷。
3. **page-renderer-schema 递归终止**：`inspectValue` 有 `depth > MAX_NESTING_DEPTH` 上限 + WeakSet 环检测，循环引用与过深嵌套均被拦截（spec 覆盖）。
4. **validateActionUrl**：对 `javascript:`/`data:`/`file:`/协议相对 `//`/非受信 https 主机均正确拒绝；`https://feige.com@evil.com`、`feige.com.evil.com` 等绕过路径已逐一验证被拒。
5. **shared-types 类型矛盾**：`UserVO.nickName/avatarUrl/gender` 与弃用别名的 fallback 工具函数语义自洽；`ErrandStatus` 缺 `PAID=1` 但全仓无消费点引用该缺失值，且现有值与 Java `ErrandOrderState`（0/2/5/7/10）逐一对齐。
6. **ui 组件**：ErrorBoundary（App.vue 全局使用）的 onErrorCaptured + v-if 重试路径经 Vue 3 slot 语义核实可重新挂载子树；LanguageSwitcher 下拉点击冒泡经 `.stop` 正确隔离；LoadingButton 对 loading/disabled 双重防重复提交正确。
7. **构建配置**：`@feige/i18n` main/types 指向 dist 且 dist 已入库并与 src 同 commit 同步，动态 import 的 JSON 均已随 tsc 产出到 dist/locales；其余包 main/types 指向 src/index.ts（monorepo 源码直引，一致约定）；`ui` 的 LanguageSwitcher 动态 `import('@feige/i18n')` 与 admin main.ts 静态导入解析到同一模块实例，无双实例风险。
8. **api-core**：LRU 淘汰顺序、falsy 值命中、指数退避、写请求 401 不重试、Base64+UTF-8 往返均正确且有测试；admin/mini 两端 core.ts 实际消费。

## 已覆盖文件清单

**i18n（52 文件）**
- packages/i18n/package.json、tsconfig.json
- packages/i18n/src/index.ts
- packages/i18n/src/locales/{zh-CN,en-US,zh-TW,ja-JP}/{common,content,user,errand,trade,social,payment,course,ai,validation,admin}.json（44 个，程序化全量比对）
- packages/i18n/src/locales/{zh-CN,en-US,zh-TW,ja-JP}.json（4 个聚合文件，程序化比对）
- packages/i18n/scripts/aggregate-locales.cjs、split-locales.cjs、check-missing.mjs、check-modules.mjs、mark-ja-review.cjs

**page-renderer-schema（12 文件）**
- package.json、tsconfig.json、vitest.config.ts
- src/index.ts、types.ts、defaults.ts、units.ts、styles.ts、validation.ts
- src/index.spec.ts、styles.spec.ts、validation.spec.ts

**shared-types（5 文件）**
- package.json、tsconfig.json、vitest.config.ts、src/index.ts、src/index.spec.ts

**ui（11 文件）**
- package.json、tsconfig.json、vitest.config.ts
- src/index.ts、types.ts、Skeleton.vue、LoadingButton.vue、EmptyState.vue、ErrorBoundary.vue、LanguageSwitcher.vue、index.spec.ts

**api-core（5 文件）**
- package.json、tsconfig.json、vitest.config.ts、src/index.ts、src/index.spec.ts

**调用方核查（自证用）**
- apps/admin/src/views/page-builder/composables/usePageEditor.ts（parsePageSchema 调用点）
- apps/admin/src/views/page-builder/editor.vue、registry/*（_hidden、width、value/max 默认值来源）
- apps/mini-program/src/pages/dynamic/index.vue、renderers/rendererMap.ts、renderers/composables.ts、renderers/ProgressBarBlock.vue
- apps/admin/src/App.vue、apps/admin/src/layout/index.vue（ErrorBoundary / LanguageSwitcher 消费点）
- apps/admin/src/main.ts、apps/mini-program/src/app.ts（initLocaleModules / syncLocaleToBackend / app.use(i18n)）
- apps/admin/src/api/core.ts、apps/mini-program/src/services/api/core.ts（api-core 消费点）
- server/feige-common/.../enums/ErrandOrderState.java（枚举对齐核实）
- packages/i18n/dist/*（构建产物与 src 同步性核实，git 历史/内容标记比对）

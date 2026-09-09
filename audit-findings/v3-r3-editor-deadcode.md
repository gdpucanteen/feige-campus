# V3-R3 编辑器升级+死代码删除复审报告（page-builder / page-renderer-schema / ui / mini-dynamic / ErrorCode / 实体 / saga / api）

- 审查对象:
  - 对象A: `git diff d012df4..HEAD -- apps/admin/src/views/page-builder packages/page-renderer-schema packages/ui apps/mini-program/src/pages/dynamic`（d48aefb 编辑器升级：保存校验闭环/缩放/快捷键/落点插入/页面设置落库/模板库/渲染树拆分/漂移哨兵）
  - 对象B: 死代码删除（d48aefb 前端死文件+admin api 123 方法+store 死导出；0ca2815 ErrorCode 35 项/4 实体/saga 包）
- 审查方式: 只读。渲染器逐个与 `git show d012df4:block-renderers.vue`（1550 行基线）做行为等价对比；rendererMap 与 schema BlockType 联合类型脚本化逐一比对；被删符号全仓 grep（java/ts/vue/xml/sql/md，排除 target/node_modules）。
- 审查日期: 2026-09-09

---

## 一、渲染器拆分等价性（任务项 1）

**结论: PASS（覆盖完整），8 个抽查渲染器等价可接受，含 4 处显式低危行为变化（V3-R3-6 等）。**

### 覆盖核对（脚本化比对，非人工目测）

- schema `BlockType` 联合类型实际为 **56 种**（任务书写的 57 不准确；`packages/page-renderer-schema/src/types.ts` L7-65 逐行计数 = 56）。
- admin `apps/admin/src/views/page-builder/renderers/rendererMap.ts`：56 个 key，与联合类型**差集为空**（无缺失、无多余）。
- mini `apps/mini-program/src/pages/dynamic/renderers/rendererMap.ts`：56 个 key，差集同样为空。
- 校验侧 `validation.ts BLOCK_TYPES` 记录亦为 56 项，三处一致。缺失类型才会落"未知组件"兜底——当前无缺失，不存在线上降级路径；mini 侧兜底为 `UnknownBlock.vue` 组件，admin 侧为内联"未知组件"文案（与拆分前一致）。

### 8 个代表性渲染器与 d012df4 基线对比

抽查：text / button / carousel / grid / countdown / weather / product-card / flex（覆盖基础、交互有状态、列表解析、业务示例四类）。

| 渲染器 | 结论 |
|---|---|
| TextBlock | 样式走 `computeTextStyle('admin')`；**新增 `padding: 8px 12px`**（styles.ts 注释明示"admin 画布同步补齐，消除两端文本块留白漂移"，有意变更，见 V3-R3-6 备注） |
| ButtonBlock | `computeButtonStyle` 后本地补回 `cursor:'pointer'`（compute 里删了、组件里加了，最终行为保持）；**新增默认色 #4f46e5/#fff**（见 V3-R3-6） |
| CarouselBlock | 定时器/指示器/preview 禁交互逻辑逐行等价；watch 迁移为 `parsedImages` immediate，行为等价（组件按类型挂载，无旧版 type-watch 语义差异） |
| GridBlock | 容器背景/循环项样式逐字等价；gridStyle 走 compute（脏值语义差异见 V3-R3-6） |
| CountdownBlock | 计时算法、格式化、定时器清理逐行等价；watch 从 type 维度改为 endTime 维度（immediate），行为等价且更精确 |
| WeatherBlock | 5 个 variant 模板逐字等价；外层样式走 `computeWeatherStyle`，与旧 weatherStyle 数值一致（admin 下 u()=px） |
| ProductCardBlock | 模板与样式逐字等价（含 el-tag、📦 占位） |
| FlexBlock | flexChildStyle（#133 修复的 flex/width/height/align 逻辑）逐字保留 |

- 公共行为核对：示例数据角标 `SAMPLE_BUSINESS_TYPES`（20 个业务块）在 dispatcher `block-renderers.vue` 中原集合保留；`computeWrapperStyle` 与旧 wrapperStyle 数值语义一致（admin px、border 拼接、transparent 处理、overflow:hidden 全部保持）；ErrorBoundary 按 type 重新挂载接入（新增增强）。
- 未发现 props 丢失、示例数据丢失、样式计算错误等破坏性漂移。

### V3-R3-1 [P3] styles.ts `numProp` 脏值语义与拆分前不一致：脏字符串/NaN 从"回退类型默认值"变为"归零"

- 文件: `packages/page-renderer-schema/src/styles.ts` L29-33（`numProp`：缺失→BLOCK_DEFAULTS，脏值→`num(raw, 0)`）；对照拆分前 `toNumber(data.columns, 4)` 等调用（脏值→4）。
- 问题: 旧 schema 中数值字段若为无法解析的字符串（如 `columns: "abc"`），拆分前渲染回退默认 4 列，拆分后 admin 端得到 `repeat(0, 1fr)`（宫格不可见）。仅影响存量脏数据（新编辑器产出的均为数值），故定 P3。
- 建议: `numProp` 脏值分支也回退 `getBlockDefaultNumber` 而不是 0，一行修改即可消除语义分叉。

### V3-R3-2 [P3] `computeButtonStyle` 新增默认色 + `computeDividerStyle` 虚线渲染变化——存量已发布页面外观会变

- 文件: `packages/page-renderer-schema/src/defaults.ts`（本次 diff 新增 button `bgColor:'#4f46e5'`/`textColor:'#fff'` 两行）；`styles.ts` L105-118/L123-133。
- 问题: ① 拆分前未设置颜色的按钮渲染为透明底/系统字色，现在 admin/mini 两端统一渲染为靛蓝底白字（defaults 收编的有意结果，但存量页面外观漂移无人知晓）；② 虚线分割线旧实现是 background 实线 + dashed border 叠加（双线），新实现 `background:'none'` 仅保留虚线——属修正确认，但同为存量视觉变化。
- 建议: 在发布说明/已知问题文档记录这两处存量渲染差异即可，无需改码。

---

## 二、schema 向后兼容（任务项 2）

**结论: PASS。**

- `PageSchema.settings` 全字段可选（types.ts L702-718，注释明示兼容策略）。`parsePageSchema` 对 settings 仅做形态收敛：缺省→undefined；对象→仅取 string 类型的 bgColor/navTitle（非字符串静默置 undefined，不 fail 页面，validation.spec.ts 有专门用例）；非对象→报 issue。**d012df4..HEAD 对 validation.ts 的改动仅有 settings 透传两段（diff 已核对），URL 白名单/MAX_BLOCKS/未知类型等严格校验全部在 d012df4 已存在**，因此本提交未新增任何"老页面被拒"的兼容风险。
- 旧 schema 样本推演（用 d012df4 的注册表预置块作代表性旧数据）：数组形态 schema → `normalizeLegacySchema` 包裹（migrated 标记）；`version:1` 字段 → 回退读取；预置块含 `https://img.zcool.cn/...`（src 类键，https 外链放行）与 `https://feige.com`（actionUrl 受信主机放行）——均通过。admin `loadPage`/`rollbackToVersion` 与 mini `loadPage` 在 d012df4 就已走 `parsePageSchema`，本次仅在成功分支新增 settings 读取（`parsed.schema?.settings ? {...} : {}`），旧数据自然回退空对象。
- styles.ts compute 缺省回退：`getProp`→BLOCK_DEFAULTS（56 类型逐块登记）、`num()` 对 NaN/脏串安全归一（styles-consistency.spec 的 NaN 用例覆盖）、`computeProgressRingInnerStyle` 的 bgColor 回退 `#f5f5f5`、wrapper 的 transparent 处理均与旧行为一致。
- mini dynamic 读 bgColor 回退链（`apps/mini-program/src/pages/dynamic/index.vue` L4/L60-62）：`schema.settings.bgColor`（string 才被保留）→ 内联 style → CSS `.dynamic-page { background:#f5f5f5 }` → 暗色模式 `#121212`。链路完整。备注（INFO）：设置显式 bgColor 后内联样式优先级高于 `@media (prefers-color-scheme: dark)`，暗色用户看到亮色自定义背景——符合"运营指定优先"语义，仅需知晓。

---

## 三、保存校验闭环（任务项 3）

**结论: PASS（三条路径闭环成立），附 2 条低危提示。**

- 手动 `handleSave`：`prepareSavePayload → buildSchemaPayload → parsePageSchema` 全量校验（JSON/版本/500KB/100 块/未知类型/URL 安全/环引用/嵌套深度）；不通过→`warnValidationBlocked`（头部 warning + 最多 5 条块级错误 + 溢出条数提示）+ 块红框（`invalidBlockIds`→`canvas-block--invalid`）+ `editorState='dirty'`，请求不发出。
- 自动保存 `autoSaveTick`：同样先 `buildSchemaPayload`，不通过→`markInvalidBlocks` 后静默 return（红框+dirty 保持，坏数据不入库）。
- `ensureSaved`（应用到小程序/H5 的前置）：走同一 `prepareSavePayload`，校验失败返回 false 中断发布链路。三条路径确认全部过校验，无旁路（`saveDraftRequest` 只被这三个入口调用）。
- dirty/UI：校验阻断后 `hasUnsavedChanges` 保持 true，工具栏常驻"有未保存修改"黄色 tag（EditorToolbar L118-119），路由离开/`beforeunload` 守卫持续生效。

### V3-R3-3 [P3] 自动保存被阻断时，页面级问题（非块级）无任何 UI 提示

- 文件: `usePageEditor.ts` L223-225。
- 问题: `markInvalidBlocks` 只映射 `$.blocks[n]` 路径；若 issue 为页面级（如 schema 超 500KB、版本不支持），`invalidBlockIds` 被置空——既无红框也无 toast（自动保存路径刻意静默），用户只能看到"有未保存修改"常驻，无法得知自动保存已停摆及原因。手动保存才有完整错误文案。
- 建议: 自动保存阻断时对页面级 issue 至少提示一次（或复用 warnValidationBlocked 的节流版）。

### V3-R3-4 [P3] 100 块上限计数口径 = 顶层 blocks 数组（嵌套不计入）；复制/粘贴/导模板/JSON 导入不预检

- 口径: `addBlock` 守卫与 `parsePageSchema` 的 `rawBlocks.length > MAX_BLOCKS(100)` 口径一致——均只数顶层块；flex/tabs 等的 children 是 props 内嵌数组，不计入（校验另由 MAX_NESTING_DEPTH=8 与 500KB 字节上限兜底）。工具栏计数 `组件: n/100`（≥90 变黄、≥100 变红）口径一致。
- 漏斗点: `duplicateBlock`/`pasteBlock`/`applyTemplate`/`applyUserTemplate`/`handleImportJson` 均不预检上限，可把画布加到 >100 块，直到保存时被 `too_many_blocks` 阻断（此时闭环仍未漏——坏数据进不了库），但用户要到保存才发现。建议这几个入口复用 addBlock 的守卫文案。

---

## 四、快捷键（任务项 4）

**结论: PASS，附 1 条低危。**

- 输入守卫 `isEditableTarget`（usePageEditor.ts L384-388）：`INPUT / TEXTAREA / SELECT / target.isContentEditable` 四类全覆盖（contenteditable 由后者命中），且守卫位于所有编辑类快捷键之前；Esc 分支例外（见下）。
- 浏览器默认行为冲突：Ctrl+D `preventDefault()` 后 `duplicateBlock`（L428）——**不会加书签** ✓；Ctrl+S/Z/Y/0 均先 preventDefault ✓；Delete/Backspace 仅在有选中块时 preventDefault+删块（无选中时不拦截，且守卫已排除输入框，Backspace 回退历史页面的风险已被 input 守卫+选中判断双重规避）✓；`@wheel` Ctrl+滚轮缩放在画布元素上 preventDefault（Vue 元素级监听非 passive，可生效）✓。缩放范围 ZOOM_MIN=0.5 / ZOOM_MAX=2.0，与宣称一致；"双重缩放"修复属实（外层 viewport 承担 `基准宽×zoom` 布局宽度，内层 frame 固定基准宽仅 transform:scale）。

### V3-R3-5 [P3] Escape 分支位于输入守卫之前

- 文件: `usePageEditor.ts` L417-420。
- 问题: 焦点在输入框/textarea/contenteditable 内按 Esc 会先命中全局 Esc 分支：清除画布选中并 `preventDefault`。当前主要副作用是与弹层（ElMessageBox/el-dialog）自身的 Esc 关闭语义叠加时序耦合，且选中态在输入场景被意外清除。低危（Esc 在输入框无原生默认行为）。
- 建议: Esc 分支也加 `if (isEditableTarget(e.target)) return`，或仅在没有弹层打开时处理。

---

## 五、模板库 localStorage（任务项 5）

**结论: PASS（校验链路真实有效），1 条 P2。**

- JSON 注入/导入校验：导入文件链路为 `el-upload(:auto-upload=false) → FileReader → emit('import-json') → handleImportJson → importSchemaText → validateSchemaText → JSON.parse + parsePageSchema`——**确实走 parsePageSchema 全量校验**（未知类型/URL/500KB/100 块），文件读取失败也有错误提示。存为模板 `saveAsTemplate` 同样先校验；应用模板 `applyUserTemplate` 对 localStorage 中取出的 schema 再走一次 `validateSchemaText`（防篡改）✓。块收藏（ComponentSidebar `pb_favorite_blocks`）只存类型名字符串数组，读写均有 try/catch ✓。
- schemaVersion：模板固定写 `schemaVersion:1`；`parsePageSchema` 强制 `=== CURRENT_SCHEMA_VERSION(1)`——跨版本/未来版本模板导入会被 `unsupported_schema_version` 阻断，语义正确 ✓。

### V3-R3-6 [P2] 模板持久化吞掉 QuotaExceededError：失败仍提示「已保存为模板」，刷新后静默丢失

- 文件: `apps/admin/src/views/page-builder/composables/usePageTemplates.ts` L48-50（`persistTemplates` catch 空处理）+ L96-103（unshift 后无条件 ElMessage.success）。
- 问题: localStorage 约 5MB 配额；模板存的是整页 schema 字符串且无数量/单模板体积限制，`setItem` 抛 QuotaExceededError 时被吞，用户看到成功提示，内存态 `userTemplates` 里也有——刷新后模板消失，无任何线索。同文件读路径（L37-46）已防 JSON 损坏，写路径是缺口。
- 建议: `persistTemplates` 返回 boolean，失败时 warning「存储空间不足，模板仅本次会话有效」；或持久化失败时从 `userTemplates` 回滚该条。

---

## 六、漂移哨兵（任务项 6）

### V3-R3-7 [P2] 漂移哨兵为真实护栏但覆盖减半：20 个 compute* 仅断言 10 个，手工字面量样式完全在哨兵之外

- 文件: `packages/page-renderer-schema/src/styles-consistency.spec.ts`（117 行）。
- 断言内容核实: ① admin(px) 与 mini(rpx) 同 props 输出严格 2 倍关系（数值解析+单位后缀双断言）；② wrapper border/text padding/按钮底色/tabs 三形态颜色值跨端相等；③ 脏值不产生 NaN 单位（含 lineHeight 回退 1.6）。这些断言确实能在 `toUnit` 回归或被覆盖的 compute 函数单端漂移时失败——护栏为真。
- 覆盖面缺口（对照 styles.ts 全部导出）: 已覆盖 wrapper/text/button/image/tabsContainer/tabItem/weather/progressBar/progressRingInner/statCard 共 10 个；**未覆盖 computeDividerStyle / computeSpacerStyle / computeCardBodyPadding / computeNoticeStyle / computeSearchBarStyle / computeGridStyle / computeImageGroupGridStyle / computeProgressRingStyle(外环) / computeTagStyle / computeFloatButtonStyle 共 10 个**。另外三端仍保留大量手工字面量（admin 各渲染器 variant 模板、mini composables 的 getPostItemStyle、WeatherBlock 5 变体等），哨兵对它们不可见——例如 V3-R3-2 的按钮默认色漂移哨兵就测不到（只断言了 fontSize/background 相等，background 相等恰好因两端同走 compute，若一端回退手写即漏）。"三端样式统一收编+漂移哨兵"的宣称应理解为"核心 10 函数已收编"。
- 建议: 补齐其余 10 个 compute 的 parity 用例（模板已现成，成本低）；对仍手写的样式建立清单并逐步收编。

---

## 七、死代码删除（任务项 7-10）

### V3-R3-8 [P3] ErrorCode 删 35 项后：HTTP_STATUS_MAP 残留 4 条死映射（含注释）

- 文件: `server/feige-common/src/main/java/com/feige/common/exception/GlobalExceptionHandler.java` L99-113。
- 证据: 删除清单（0ca2815，实际恰 35 项）：USER_ALREADY_EXISTS(10002)/PASSWORD_INCORRECT(10003)/USER_MUTED(10005)/USER_NOT_VERIFIED(10006)/TOKEN_EXPIRED(10008)/LOGIN_FAILED(10010)/PHONE_ALREADY_BOUND(10011)/SCHOOL_NOT_SELECTED(10015)/CONTENT_SENSITIVE(20004)/CONTENT_FOLD_REQUIRED(20005)/PLATE_NOT_FOUND(20006)/PLATE_CLOSED(20007)/COMMENT_NOT_FOUND(30001)/COMMENT_TOO_LONG(30002)/COMMENT_SENSITIVE(30003)/ORDER_ALREADY_CANCELLED(40003)/ORDER_EXPIRED(40004)/REFUND_FAILED(40007)/WITHDRAW_PENDING(40009)/AI_SERVICE_UNAVAILABLE(70002)/AI_QUERY_TOO_LONG(70003)/RATE_LIMIT_PUBLISH~API(90001-90008)/WS_AUTH_FAILED~WS_MESSAGE_INVALID(100001-100006)。
- 残留: `HTTP_STATUS_MAP` 仍保留 `10005 //USER_MUTED`、`10008 //TOKEN_EXPIRED`、`20006 //PLATE_NOT_FOUND`、`30001 //COMMENT_NOT_FOUND` 四个 entry——这些 code 已不可能由任何 ErrorCode 产生（`fromCode` 对其回退 SYSTEM_ERROR），属死配置+死注释。全仓 grep 35 个枚举名：除上述 4 处外**零残留**（前端/文档/测试/迁移均干净）；前端无任何 `code === 被删数字` 的数值分支（grep 9000x/10000x/10002 等全部为空）；限流现走 `ErrorCode.TOO_MANY_REQUESTS`（RateLimitAspect L95），删除成立。
- 建议: 删 4 个 Map.entry 即可，纯清理。

### V3-R3-9 [P3] messages_*.properties 的 35 个 key 全部未删（4 语言 × 35 = 140 条孤儿 key）；反向确认无误删

- 文件: `server/feige-common/src/main/resources/i18n/messages{,_en_US,_ja_JP,_zh_TW}.properties`。
- 证据: `git diff d012df4..HEAD -- .../i18n/` 为空——properties 完全未动。逐 key grep 确认 35 个被删枚举的 messageKey（user.already_exists … ws.message_invalid）在 4 个语言文件中全部仍存在。
- 影响: 正向（任务问的"是否误删存活枚举的 key"）——**没有**，存活枚举的 key 一个没动，无 MissingMessage 回退风险；负向——140 条孤儿 key 成为i18n 死负载。性质与上条相同，均为"删枚举未同步下游"，建议一并清理（可用脚本按 ErrorCode.messageKey 反推白名单）。

### V3-R3-10 [P3→更正] 被删 4 实体：无 XML/注解 SQL 残留；但任务书前提有误——4 张表在 db/migration 与 docker/mysql/init 中**均不存在**

- 证据: CourseSchedule/UserCourseConfig/UserCourseRemind/RatingStatistics 于 0ca2815 删除；全仓 grep 类名与表名（course_schedule/user_course_config/user_course_remind/rating_statistics）：**零** XML mapper、零注解 SQL、零残留引用；course/rating 域现存实体为 CourseTable 与 RatingCategory/RatingLike/RatingObject，mapper 与实体一一对应。MyBatis-Plus 只按现存 mapper 接口扫描，不会因实体缺失报错——启动安全确认。
- **前提更正**: `server/feige-web/src/main/resources/db/migration/`（V1–V35 全量列举核对）与 `docker/mysql/init/`（01–07 全量 grep）中**均无这 4 张表的 CREATE TABLE**——它们从未被本仓库 DDL 管理（仅 docs/P3-长期架构演进方案.md 提及）。因此不存在"删实体留孤儿表"的仓库内证据；若某环境手工建过表，现在只是无人访问的闲置表，是否 DROP 需 DBA 核对线上（本报告仅记录）。

### V3-R3-11 [INFO] saga 包删除未产生孤儿队列声明；但 AIMqConfig 存在 2 个与 saga 无关的既有无消费者队列

- 证据: saga 包（SagaOrchestrator/ErrandOrderSaga/SagaResult/SagaStep + 4 个测试）删除于 0ca2815，纯 Java 编排类，**未声明任何队列/交换机**；`PaymentServiceImpl` L228 注释亦自证"此前全仓只有未接线的 Saga 写过该字段"。RabbitMQConfig/AIMqConfig 中的 SVC-SAGA-03 注释仅指 DLX Fanout 化改造，与 saga 包无耦合。
- 队列盘点（声明 vs @RabbitListener）:
  - `feige.notification.queue` / `feige.es.index.queue` / `feige.payment.callback.queue` / `feige.dlx.queue` / `feige.ai.content.moderation.queue` —— 均有消费者 ✓
  - **`feige.ai.recommendation.queue`（TTL 10min）、`feige.ai.customer.service.queue`（TTL 30min）—— 全仓无 @RabbitListener 也无生产者**（仅 WebConfigCoverageTest 断言 Binding 存在）。启动即声明空队列，属既有孤儿声明（非本次删除引入）。评估: 无消息流入，无积压风险，清理与否取决于 AI 推荐/客服规划；若短期不接线建议删除 Bean 或加 `@ConditionalOnProperty` 开关（仅报告，未改动）。

### V3-R3-12 [INFO] 被删 admin api 123 方法 / mini 55 方法：字符串级引用扫描全部干净

- admin: 从 `git diff d012df4..HEAD -- apps/admin/src/api/modules.ts` 提取被删方法名恰 **123 个**，对 `apps/admin/src`、`apps/admin/e2e`、`apps/admin/tests` 全量 grep `Api.<name>(` 形态——**零残留**。e2e（no-ghost-endpoints 等 10 个 spec）走 Playwright 网络层 mock/404 监听，不引用 api 模块符号；`docs/admin-api.md` 为后端 23 个 Controller 端点清单（113 条路由记录），与前端方法名无耦合，无影响。
- mini: 同法提取被删方法 **55 个**（任务书写 56，按 `name: (` 签名口径实为 55，差异为签名格式统计口径），对 `apps/mini-program/src` 全量 grep——**零残留调用点**。
- store: auth.ts 删 `refreshAccessToken`（刷新逻辑早已委托 api/core.ts，core.ts 有同名自有函数，运行时无影响）；`apps/admin/src/stores/auth.spec.ts` L3 头注释仍列 refreshAccessToken 为覆盖项，纯注释漂移（TRIVIAL）。
- i18n: 语言包为中文文案 key，与 api 方法名无字符串交集，扫描无命中。

### V3-R3-13 [INFO] 两处文档性漂移（不改码，记录备查）

- `apps/mini-program/src/pages/dynamic/renderers/rendererMap.ts` L7-8 注释"共 36 种 BlockType + 1 UnknownBlock = 37"已过时（实际 56 + Unknown = 57 组件）。
- `block-renderers.vue` 旧 1551 行 → 77 行 dispatcher + 56 个单块渲染器 + shared/rendererMap，"拆 56 文件"宣称与实际相符（renderers/ 下 56 个 Block*.vue）。

---

## 通过项汇总（无发现、确认成立）

| 任务项 | 结论 |
|---|---|
| 1 渲染器拆分等价性 | 56/56 覆盖（admin+mini+校验表三方一致）；8 抽查等价，无 props/示例数据丢失 |
| 2 schema 向后兼容 | settings 可选 + 旧 schema（数组/version 字段/无 settings/预置 URL）推演全部通过；mini bgColor 四级回退链完整；本范围 validation 唯一改动是 settings 透传 |
| 3 保存校验闭环 | 手动/自动/ensureSaved 三路径均过 parsePageSchema，坏 schema 三个入口都进不了库；100 块口径两端一致（顶层块计数） |
| 4 快捷键 | INPUT/TEXTAREA/SELECT/contenteditable 四类守卫齐全；Ctrl+D/S/Z/Y/0 均 preventDefault，不加书签不丢编辑 |
| 5 模板库 | 导入/存模板/应用模板三链路都真走 parsePageSchema；schemaVersion 钉死为 1，未来版本被阻断 |
| B7 前端/测试残留 | 35 个枚举名全仓零代码残留（仅 HTTP_STATUS_MAP 4 条死映射） |
| B8 实体删除 | 无 XML/注解 SQL 残留，MyBatis-Plus 启动无风险（且任务书"表在 migration/init 中"的前提本身不成立） |
| B10 api 删除 | admin 123 / mini 55 个被删方法零残留引用；e2e/i18n/docs 均无字符串级耦合 |

---

统计：复审任务项 10/10 完成；发现 **P2 × 2**（V3-R3-6 模板库静默丢数据、V3-R3-7 哨兵覆盖减半）；**P3 × 7**（V3-R3-1/2/3/4/5/8/9，其中 8/9 为"删枚举未同步下游"同源清理项）；**更正/备注 INFO × 4**（V3-R3-10 前提更正、V3-R3-11、V3-R3-12、V3-R3-13）；阻断性缺陷 0；死代码删除整体判定为安全（编译期与运行期引用均已核实清零）。

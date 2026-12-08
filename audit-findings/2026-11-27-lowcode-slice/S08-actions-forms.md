# S08 动作与表单切片报告

- 切片：11 类动作执行链（登录门 / 弹窗 / 表单校验提交 / 唯一写操作 / 幂等 / 重入 / 连续动作）、动作注册表、传输层、表单组件与 admin 动作配置面板
- 审查模式：只读（未改业务代码 / 配置 / 测试，未做 git 写操作，未删除或覆盖既有文件）；未在本片创建临时脚本，取证以 vitest 定向跑测 + 逐行精读 + grep 为主
- 对照基线：`audit-findings/2026-11-27-lowcode-editor-review.md`（只对照 / 推翻，不复述）
- 日期：2026-11-27；环境：Windows 本机 / PowerShell 7 / Node 22 / vitest 5.1.0

## 摘要块

1. 本片 11 类动作在执行器 `action-executor.ts`（442 行）逐分支读完；定向跑测 **258 例全绿**（小程序侧 181 例：executor 31、token-matrix 3、settings-i18n 3、transports 17、表单与节点组件 127；契约侧 77 例：action-registry 15、native-actions-sync 3、settings-operations 4、page-schema-v3 55）。
2. 动作重入保护**只有 settings-save 一处**（`settingsSaveInFlight`，executor 122/407-411）；navigate / back / native-business-action / form-submit / open-modal / call-phone 均无在飞锁、无防抖、无提交态。
3. form-submit **无必填、无类型、无长度校验**：未填字段静默省略（executor 356），空表单直接跳原生页；按钮组件 schema 无 `disabled` / `loading` 属性；双击可两次入栈（真机未验证）。
4. 登录门是全链唯一的二跳：未登录时跳登录页，**续跑动作不排队、不自动恢复**；`returnPath` 传给了传输层但被 `navigateToLogin()` 形参忽略（transports 70-76）；登录成功返回后用户必须再次点击，原列表行 `item` 上下文需重取。
5. 唯一写操作 settings-save（profile-privacy）：端上按"全量必填"整单校验，服务端实际是**读现值合并 null 分量的 patch**（`ProfilePrivacyApplicationService` 120-130）；失败后本地控件不回滚、不回读服务端值；CAS 冲突被降级成普通失败文案，无重读重试。
6. 基线 P0-2「share 只弹提示」**核实成立**，但严重度建议降为 P1：页面级 `useShareAppMessage` 已正常注册走右上角菜单，动作按钮点下去只 toast 引导；动作配置的 `title` 只进 toast，不进分享卡片。
7. 基线 P1-2「动作单步」**实质修正**：登录门存在一跳续链，但中断后断点不续；且除登录门外没有任何动作链、失败后无重试动作、form-submit 成功后无后续动作分支。
8. copy-text 存在**双 toast**：执行器调完异步剪贴板后无条件 toast「已复制」，传输层 `setClipboard` 内部又按结局 toast；失败时先弹「已复制」再弹失败指引，文案自相矛盾。
9. 观测缺口：`reject()` 上报 `lowcode.action.rejected` 只带 `code` + `actionMessage`，**不带 actionId / actionType / nodeId / pageKey**；导航 / 原生动作跳转失败在平台层被 catch 消化，执行器侧记录为成功，线上无法定位坏按钮。
10. track-event 载荷可把行标识（`userId` 等）或路由字段带进分析流，无 PII / 标识符脱敏清单；上报失败仅 `console.warn` 静默。
11. address-picker 收集的是**展示 label 而非枚举 value**（LowcodeNode 221；LowcodeNode.spec 623-639 钉死该行为）；选项 code 永不进入提交参数，多语言下查询参数不稳定。
12. 本片登记发现 **18** 条：P1×5、P2×13、P0×0；其中新发现或对基线实质修正 **15** 条；可执行证据 **7** 条。
13. 未能验证：真机双击是否压入两个原生页栈、weapp 弹框叠加行为、reportEvent 实际投递与落库、CAS 冲突真实发生、H5 剪贴板降级、登录后返回低代码页的页面状态（见末节）。

---

## 1. 范围与方法

### 1.1 文件清单（实测行数）

| 路径 | 职责 |
| --- | --- |
| `apps/mini-program/src/v2/lowcode/action/action-executor.ts` | 11 类动作分发、参数解析、登录门续链、写操作在飞锁、拒绝上报（442 行） |
| `apps/mini-program/src/v2/lowcode/action/action-executor.spec.ts` | 执行器 31 例分支测试 |
| `apps/mini-program/src/v2/lowcode/action/action-token-matrix.spec.ts` | 原生动作注册表 ↔ app.config 路由钉住（3 例） |
| `apps/mini-program/src/v2/lowcode/action/settings-operation-i18n.spec.ts` | 设置操作枚举四语文案对齐（3 例） |
| `packages/api-contract/src/lowcode/action-registry.ts` | 11 类动作元数据：必填集、允许字段、supportsParams、target 联动 |
| `packages/api-contract/src/lowcode/native-actions.ts` | 12 个原生动作白名单 + 允许 query 键 |
| `packages/api-contract/src/lowcode/settings-operations.ts` | profile-privacy 唯一写操作的 6 个必填字段 |
| `apps/mini-program/src/v2/lowcode/render/transports.ts` | 平台能力薄封装（导航 / 剪贴板 / 拨号 / 分享 / 埋点 / 设置保存，154 行） |
| `apps/mini-program/src/v2/lowcode/render/transports.spec.ts` | 传输层 17 例 |
| `apps/mini-program/src/v2/lowcode/render/LowcodeNode.vue` | 事件→动作接线、form-field 收集转发、冒泡/停止策略 |
| 表单组件 | `LowcodeFormInput.vue`(125)、`LowcodeFormButton.vue`(65)、`LowcodeRadioGroup.vue`(139)、`LowcodeSwitchRow.vue`(120)、`LowcodeAddressPicker.vue`(156) |
| admin 面板 | `apps/admin/src/v2/views/page-editor-v3/index.vue`（动作下拉、fieldMapping 候选、引用校验删除）、`composables/useLowcodeDocument.ts` |

### 1.2 取证命令与结果

| # | 命令（仓库根 / 对应包目录） | 结果 |
| --- | --- | --- |
| E1 | `npx vitest run src/v2/lowcode/action/action-executor.spec.ts src/v2/lowcode/action/action-token-matrix.spec.ts src/v2/lowcode/action/settings-operation-i18n.spec.ts`（apps/mini-program） | 3 文件 / **37 passed** |
| E2 | `npx vitest run src/v2/lowcode/render/transports.spec.ts src/v2/lowcode/render/components/LowcodeFormInput.spec.ts LowcodeFormButton.spec.ts LowcodeRadioGroup.spec.ts LowcodeSwitchRow.spec.ts` | 5 文件 / **37 passed** |
| E3 | `npx vitest run src/v2/lowcode/render/__tests__/LowcodeNode.spec.ts components/lowcode-core-components.spec.ts components/lowcode-input-surface.spec.ts` | 3 文件 / **107 passed** |
| E4 | `npx vitest run --no-cache tests/action-registry.spec.ts tests/native-actions-sync.spec.ts tests/settings-operations.spec.ts tests/page-schema-v3.spec.ts`（packages/api-contract） | 4 文件 / **77 passed** |
| E5 | 逐行精读 executor 231-431 全部 11 个 case；grep `case '|settingsSaveInFlight|resolveParams|reject|runById` | 分支清单见 §2 |
| E6 | 后端对照：`V2ProfilePrivacyController.java`、`ProfilePrivacyApplicationService.java`、`JooqProfilePrivacySettingsAdapter.java` | 服务端 patch 合并 + version CAS（136-158） |
| E7 | 接线取证：LowcodeNode.vue 根视图 11-12、表单控件 77-134/204-222、`onFormFieldInput/Change` 1224-1233、`fire` 1439-1443；host `lowcode/index.vue` onAction 207-210 | 无重入锁、无结果回传 |

测试覆盖盲区（本片对照 spec 逐分支核对）：copy-text 双 toast、call-phone 空号 / 非法号、form-submit 必填校验与双击、settings-save CAS 冲突与失败回滚、login-gate 续跑与 returnPath 落地、navigate 异步失败埋点——**均无断言**。

---

## 2. 11 类动作逐类结论（对应问题 1）

执行器入口 `run(actionType, config, context)` → 类型白名单 `resolveActionType` → `runById`；参数解析 `resolveParams`（literal / item / route 三类来源，租户四键 `tenantId/schoolId/school_id/targetSchoolId` 禁入，executor 64/150/173/212）。

| # | 动作 | 参数校验 | 成功路径 | 失败路径与用户反馈 | 配置了不生效 / 静默失败风险 |
| --- | --- | --- | --- | --- | --- |
| 1 | `navigate` | internal-page：pageKey 注册校验（238）；route：注册校验（259）；external：host 白名单（270）；参数禁键 + 白名单（241/262） | `navigateTo` / `switchTab`；未登录且 `requiresAuth` 先走登录（227） | 未注册页 / 禁参 / 外链主机拒绝 → `reject` + toast + 埋点；平台层 `navigateTo` reject 在 transports 56-60 被 catch 成 `pageOpenFailed` toast，但**执行器不感知失败**（见 F17） | 低：四类 target 与注册表联动；H5 路由缺省回落 `/v2/lowcode/home` |
| 2 | `back` | 无参数 | `navigateBack`；栈空回落 feed 主页（transports 61-68） | 返回失败仅 `console.warn`，无 toast、无埋点 | 低 |
| 3 | `login-gate` | `continueActionId` 存在性校验（292）；续跳目标若是 `navigate/external-link` 被拦（294）；深度上限 4（281） | 已登录 → `runById(continueId, depth+1, context)` 续跑一跳 | 未登录 → `navigateToLogin(currentPath())`，返回 `LOGIN_REQUIRED`（不 reject、不 toast）；链过深 / 开放跳转 → reject + toast | **中**：登录中断后续跑不恢复、returnPath 被丢弃（F1）；续链只支持一跳，continue 目标不能再挂后续链 |
| 4 | `open-modal` | 无必填校验（registry 67-77 均 `required:false`）；不支持参数映射 | `showModal(title, content)`，结果 Promise 被 `void` 丢弃（303） | 平台弹框失败无反馈；空标题 / 空正文仍弹框 | **中**：内容不能带 item/route 字段；弹窗内不能挂动作；关闭后无后续分支（F8） |
| 5 | `copy-text` | 无运行时校验；不支持参数映射（registry 79-86） | `setClipboard(text)` 后**执行器立即** toast「已复制」（307-308） | 剪贴板失败由传输层 toast 失败指引（transports 91-95），但先弹了「已复制」 | **中**：双 toast / 文案矛盾（F5）；静态文案，不能复制列表行动态值（F6） |
| 6 | `call-phone` | 发布期 schema 校验 `PHONE_RE`（page-schema-v3 75/581-585）；**运行时不校验**，空串直通 | 确认框确认 → `makePhoneCall`；取消静默 | 拨号拒绝 → `dialFailed` toast（transports 96-100） | **中**：脏 schema / 旧草稿下空号也会先弹确认框（F18）；静态号码，不能拨打行内字段（F6） |
| 7 | `share` | 无参数校验；不支持参数映射 | 仅 `shareMenuHint({ title })` toast 引导（316-318，transports 106-108） | 无失败分支；无微信 `open-type="share"` 渲染路径 | **高（能力缺口）**：动作按钮无法拉起分享面板；配置 title 不进分享卡片（F16） |
| 8 | `track-event` | `eventKey` 形状发布期校验；payload 键值白名单只禁租户四键；值 ≤256 字符（executor 139-204） | `platform.track(eventKey, params)` | 上报缺失 / 抛错 → `console.warn` 静默（transports 117-129）；空 eventKey 丢弃 | **中**：行标识 / 路由字段可入分析流，无 PII 脱敏（F7） |
| 9 | `native-business-action` | 注册表白名单（329）；参数白名单 + 禁键（334）；未登录 `requiresAuth` 先登录（227） | `navigateTo` 注册路径 + 白名单 query | 未注册动作 → reject toast；跳转失败平台层 catch toast `pageOpenFailed` | 低-中：目标页在 app.config 不存在由 token-matrix 静态钉住；运行时失败不上报埋点（F17） |
| 10 | `form-submit` | `fieldMapping` 非空（350）；目标原生动作白名单（346）；映射值来自 formValues；参数禁键（363） | 映射拼装 query → 跳原生页预填 | 映射缺失 / 非法 / 未注册 / 禁参 → reject toast；**空值字段静默省略不报错**（356） | **高**：无必填 / 类型 / 长度校验、无提交态、无防重、无成功后链（F2）；映射 fieldKey 无控件存在性校验（F13） |
| 11 | `settings-save` | 操作枚举校验（374）；六个必填字段逐项取值（385/394）；布尔归一化；在飞锁（407-411） | PUT 成功 → toast 保存成功 + `settings.saved` 埋点；本地不改服务端回读值 | 缺字段 / 平台不可用 / PUT 失败 → reject toast 重试文案；在飞重复点击被挡 | **中**：失败不回滚本地态、CAS 冲突降级无重试（F4）；端上全量假设与服务端 patch 语义错位（F15） |

### 2.1 回答问题 2：login-gate 循环 / 自引用与参数丢失

- **循环防护**：`runById` 携带 `depth`，`MAX_LOGIN_CHAIN_DEPTH = 4`，超过即 `LOGIN_CHAIN_TOO_DEEP`（280-281）。自引用 g→g 或 g1→g2→g1 最坏走到深度 5 拒绝，不会死循环；校验器另在发布期禁止 gate→gate（page-schema-v3 817-818），属双层防御。
- **参数与上下文**：续链调用 `runById(continueId, depth+1, context)`，`context`（item / routeContext）在同一次点击内保留；未登录分支直接 `navigateToLogin(platform.currentPath())`（297），**不排队待续动作**。传输层 `navigateToLogin()` 形参未使用，URL 写死 `/v2/pages/auth/index`（transports 70-76），returnPath 实际丢失。
- **登录后行为**：auth 页登录成功按栈深 `navigateBack` / 否则 `switchTab` 回首页（`pages/auth/wechat.spec.ts` M17）；回到低代码页后原点击动作**不会自动重放**，列表行 `item` 需用户再次点击重新取数。若续跳目标是 external-link，被开放跳转检查拦截（293-294）。

### 2.2 回答问题 3：open-modal 嵌套 / 状态 / 弹窗内动作 / 开销

- 无嵌套深度管理：每次点击独立调 `showModal`，不维护打开栈；weapp 连续弹框是叠加还是覆盖本片未在真机验证（见未能验证）。
- 关闭后无后续动作分支：`showModal` 返回的 confirm/cancel 结果被 `void` 丢弃（303），不能按"确认/取消"分叉。
- 弹窗内不能挂动作；标题 / 正文均为静态串，不支持 `item` / `route` 参数（registry `supportsParams:false`）。
- 开销：仅一次平台弹框调用，无动画 / 订阅残留；空标题空正文仍会弹框（F8）。

### 2.3 回答问题 4：copy-text / call-phone / share 平台限制

- **copy-text**：H5 受剪贴板权限限制，`copyText` 已捕获失败并 toast 指引（clipboard.ts）；小程序端 `setClipboard` 为异步，执行器未 await 结局（F5）。
- **call-phone**：`makePhoneCall` 需用户确认；号码形态仅发布期校验，运行时直通（F18）。
- **share**：小程序 view 组件无法主动拉起分享面板，必须 `open-type="share"` 或右上角菜单；低代码动作体系内无该渲染分支（基线 P0-2 核实，F16）。页面级 `useShareAppMessage` 在 `lowcode/index.vue` 184-200 注册，卡片标题 / 图来自 `pageMeta`，动作配置的 `title` 不参与卡片组装。

### 2.4 回答问题 5：track-event 载荷注入与 PII

- 载荷键由运营在 schema 内配置，值可来自 `literal` / `item.<字段>` / `route.<字段>`；禁键清单只有 `tenantId/schoolId/school_id/targetSchoolId`（executor 64，item 分支 150、route 分支 173、拼装后 212），**`userId` 不在禁键内**；数据源字段表含 `userId`、`phoneMasked` 等标识类字段（data-source-registry 199/216/236），配置 `item.userId` 即可把稳定标识带进分析流，**无脱敏 / 白名单二次过滤**（F7）。
- 失败静默：`track` 内部 try/catch，异常仅 `console.warn`（transports 117-129），对埋点可接受，但无失败计数上报。

### 2.5 回答问题 6：native-business-action 白名单与参数注入

- 白名单：`NATIVE_ACTIONS` 12 项，每项固定 `route` + `allowedParams`（native-actions.ts 18-30）；路径来自注册表常量，不接收用户传入 path。
- 参数：query 键必须在 `allowedParams` 内，且过租户禁键；值经 `resolveParams` 限长 256。未注册 key → `NATIVE_ACTION_NOT_REGISTERED` reject toast。
- 目标页不存在：注册表 ↔ app.config 由 `action-token-matrix.spec` 静态钉住；运行时若路由缺失，`navigateTo` reject → 传输层 toast `pageOpenFailed`，但失败不上报埋点（F17）。

### 2.6 回答问题 7：form-submit 校验、提交态、幂等、后续链

- **校验规则**：无 required 标记位、无类型校验、无长度 / 格式校验；空字符串字段直接省略（356）；`form-input` 的 `type:number` 仍以字符串收集（FormInput.vue 全文件）。
- **提交态**：`LowcodeFormButton` schema 无 `disabled` / `loading` 属性（component-registry 613-623），组件内无在飞态；点击冒泡到根节点 `onRootTap`（FormButton.vue 17-19 注释明确不 stop）。
- **重复提交 / 幂等键**：无防重锁、无幂等键、无防抖；快速双击会两次走 `navigateTo` 预填原生页（真机栈行为未验证，F3）。
- **成功 / 失败分支**：成功即跳转，无成功回调动作；失败只在映射 / 白名单层 reject，平台跳转失败在传输层消化。原生页自身再做必填校验（errand-publish 587 `dropoffRequired`），低代码侧不预校验。
- **结构性缺口**：成功后无后续动作链（不能"提交成功 → 弹 toast → 刷新列表"）；表单值不回读、不清空（F12）。

### 2.7 回答问题 8：settings-save 幂等 / 并发 / 回滚 / 乐观更新

- **PUT 幂等**：服务端按 `operationKey` upsert，body 为部分可选；适配器带 `version` CAS（JooqProfilePrivacySettingsAdapter 136-158）。
- **并发覆盖**：同页内 `settingsSaveInFlight` 挡住双击；跨设备 / 跨标签并发由服务端 CAS 兜底，冲突码在端上被包成 `SETTINGS_SAVE_FAILED`（transports 133-152），**不识别 CAS 冲突、不重读合并、不重试**（F4）。
- **失败回滚 / 乐观更新**：端上不做本地乐观写入——开关 / 单选值是控件本地态，formValues 是收集副本；PUT 失败后控件仍显示用户刚改的值，与服务端事实不一致，且不回读服务端值纠正（F4）。
- **语义错位**：执行器注释称"隐私接口是全量 upsert，半个 body 会静默把缺项改回默认"（368-371），但服务端 `patch.applyTo(current)` 对 null 分量保留现值（ProfilePrivacyApplicationService 120-130）；端上为凑齐必填项依赖 hydrate 回填，回填缺失即整单 reject（F15）。

### 2.8 回答问题 9：动作重入（双击 / 长按 / 冒泡）

- 双击：除 settings-save 外全部无在飞锁；host `onAction` 直接调 `runner.runAction`（lowcode/index.vue 207-210），无节流。
- 长按：`long-press` 事件由 manifest `eventSchema` 门控（node-view.ts 87）；长按与 tap 是否连触发，组件层未去重。
- 冒泡：`LowcodeButton` / RadioGroup / SwitchRow / load-more 自行 `@tap.stop`；`form-button` 不 stop，根视图 `@tap="onRootTap"` 也无 `.stop`（LowcodeNode.vue 11）；嵌套容器父子节点都挂 tap 动作时存在双触发可能（F14，真机冒泡语义未验证）。
- 支付类：本片 11 类动作内**没有直接支付动作**；交易前置入口是 native-business-action / form-submit 跳原生页，重复进入原生页的服务端幂等不在本片范围。

### 2.9 回答问题 10：动作 ID 悬空

- 发布期：schema 校验器检查事件 `actionId` 存在于动作集合（page-schema-v3 687-688）；login-gate `continueActionId` 存在性 + 不得指向另一个 gate（815-818）。
- admin：`removeAction` 被引用时拒绝删除（useLowcodeDocument 1327-1334，`isActionReferenced` 1212-1226）；动作下拉只列现存动作（index.vue 3609-3617）。
- 运行时：脏 schema / 旧草稿 / 手工改 JSON 绕过校验时，`runById` 找不到动作 → `ACTION_NOT_FOUND` reject + toast（280）；续链悬空 → `continueActionNotFound`（292）。
- 缺口：拒绝上报不带 actionId 以外的定位信息（见 F9）；事件面板对失效引用只显示"未定义动作"标签，无红色警告态在编辑态列表聚合。

### 2.10 回答问题 11：可观测性与用户可读文案

- 拒绝上报：`lowcode.action.rejected`，载荷 `{ code, actionMessage }`（executor 124-128）；无 actionId / actionType / nodeId / pageKey，无采样率配置（F9）。
- 成功路径：导航 / 原生跳转 / 弹窗 / 复制 / 拨号成功均不埋点；`settings.saved` 带 `operationKey`；track-event 自身即埋点。
- 用户文案：25 个动作键 × 四语在 `packages/i18n/src/locales/*/mini.json` 齐全（zh-CN 1522-1530 抽查命中）；缺键回退 zh-CN 再回退 key 原文，不会静默消失。
- 导航 / 拨号 / 保存失败均有 toast；登录跳走、弹窗取消、track 失败、back 栈空为静默分支。

---

## 3. 动作 × 校验 × 反馈 × 幂等 × 可配置 矩阵

| 动作 | 运行时参数校验 | 成功反馈 | 失败反馈 | 重入 / 幂等保护 | 可配置性 | 测试覆盖 |
| --- | --- | --- | --- | --- | --- | --- |
| navigate | 注册校验 + 禁参 + 外链白名单 | 无 toast，直接跳转 | reject toast + 埋点；平台层失败 toast | 无锁 | target 四档联动 pageKey/route/externalUrl；params 可绑定 item/route | 内部 / route / h5 / 外链 / 未注册 / 禁参 / 未登录均有例 |
| back | 无 | 无 | 栈空回落 feed；失败仅 warn | 无锁 | 无参数 | 有例 |
| login-gate | 续链存在性 + 开放跳转拦截 + 深度 4 | 续跑一跳 | reject toast；未登录跳登录页 | 深度计数防循环 | continueActionId；无参数映射 | 未登录 / 已登录 / 悬空 / 过深 / 开放跳转有例；**续跑恢复 / returnPath 无例** |
| open-modal | 无 | 无（弹框本身即反馈） | 无失败反馈 | 无锁 | 静态 title/content；不可绑定参数 | 仅 showModal 被调一例 |
| copy-text | 无 | 执行器 toast「已复制」（双发） | 传输层 toast 失败指引 | 无锁 | 静态 text；不可绑定参数 | setClipboard 被调一例；**双 toast / 失败矛盾无例** |
| call-phone | 发布期正则，运行时无 | 拨号面板 | reject / dialFailed toast | 无锁 | 静态 phoneNumber；不可绑定参数 | 取消路径一例；**空号 / 非法号无例** |
| share | 无 | toast 分享引导 | 无失败分支 | 无锁 | 静态 title；卡片配置不可达 | toast 调用一例 |
| track-event | 键值白名单 + 禁租户键 + 限长 | 无 | 静默 warn | 天然幂等 | eventKey + params 可绑定 item/route | 成功 / 空 key 丢弃有例；**PII 过滤无例** |
| native-business-action | 注册表白名单 + 参数白名单 + 禁键 | 无 toast，直接跳转 | reject toast；平台失败 toast | 无锁 | 12 项固定动作 + allowedParams | 白名单 / 未注册 / 禁参 / 未登录有例 |
| form-submit | 仅映射形状与白名单；无必填 / 类型 / 长度 | 无 toast，跳转原生页 | reject toast；空值静默省略 | **无锁、无提交态、无幂等键** | nativeActionKey + fieldMapping；候选下拉漏开关 / 单选（F13） | 映射 / 空表单 / 未注册 / 禁参 / 未登录有例；**必填 / 双击 / 成功链无例** |
| settings-save | 枚举 + 六必填 + 布尔归一化 | toast 成功 + 埋点 | reject toast 重试文案；在飞挡重复 | **本片唯一在飞锁**；服务端 CAS | operationKey 枚举固定 profile-privacy | 未知 / 缺字段 / 非法值 / 成功 / 失败 / 在飞有例；**CAS 冲突 / 回滚无例** |

---

## 4. 发现清单

### P1

**F1（P1）登录门中断后断点不续，returnPath 被传输层丢弃，原点击上下文不保留**
- 证据：executor 289-301（未登录 → `navigateToLogin(currentPath())` 后返回 `LOGIN_REQUIRED`，不排队待续动作）；transports 70-76（`navigateToLogin()` 形参忽略，URL 写死）；executor.spec 108-124 未断言续跑或回跳参数。
- 触发：未登录用户点登录门包裹的报名 / 私信 / 下单 CTA。
- 后果：跳登录 → 登录成功 navigateBack 回低代码页后，目标动作不会自动重放；用户需再次点击；列表行 `item` 需重新取数，页面若已刷新行数据可能变化。
- 修正基线 P1-2：不止"动作单步"——唯一链 hop 在中断后是断点不续，参数映射在重试前不保留。
- 建议：登录跳转携带 `continueActionId` + 上下文快照（或待续动作队列）；auth 成功后按回跳参数恢复；至少在登录返回后 toast 提示"请再次点击"。工作量 1d。

**F2（P1）form-submit 无必填 / 类型 / 长度校验，无提交态与防重，空表单直达原生页**
- 证据：executor 339-367（空值 356 静默省略；无 required 判定）；component-registry 613-623（form-button 无 disabled/loading 字段）；FormButton.vue 无状态；executor.spec 259-273 钉住"空表单不报错直接跳转"；原生页 errand-publish 287/587 在目标侧再做截断与必填校验。
- 后果：用户未填地址直接点按钮跳到原生页再被原生拦截；数字 / 金额字段可传任意文本；双击两次进入原生预填页。
- 建议：注册表为 fieldMapping 增加 required / type / maxLength 元数据；执行器提交前集中校验并 toast 首个缺字段；按钮进入 in-flight 置灰。工作量 2d。

**F3（P1）除 settings-save 外全部动作无重入 / 防抖锁，导航类双击可重复入栈**
- 证据：executor 122/407-411 仅 settings 有在飞标记；navigate 231-276、native 325-338、form-submit 339-367、back 286 均无锁；host `onAction`（lowcode/index.vue 207-210）直调 `runAction`，无节流 / 去重。
- 后果：快速双击 CTA 触发两次 `navigateTo`；交易前置入口（errand/secondhand create）可能压入两个原生页栈实例。真机重复入栈未验证（见未能验证）。
- 建议：动作执行器增加按 actionId 的短窗防抖（300ms）或导航类 in-flight 标记；提交类动作提交后锁死按钮。工作量 1d。

**F4（P1）settings-save 失败后本地控件不回滚、不回读服务端值；CAS 冲突降级为普通失败，无重读重试**
- 证据：executor 415-429（catch → toast failedRetry；不写回 formValues、不重拉 GET）；transports 133-152（冲突 / 网络错误统一包 `SETTINGS_SAVE_FAILED`）；后端适配器 136-158 存在 version CAS。
- 后果：保存失败时开关 / 单选仍显示刚改的值，呈现"已保存"假象；跨端并发撞 CAS 时用户只看到泛化失败文案，无合并 / 重试路径。
- 建议：失败分支回读隐私偏好数据源刷新控件态；识别冲突码并提供"重新加载后重试"；toast 区分网络失败与并发冲突。工作量 1.5d。

**F15（P1，语义错位）端上按全量必填校验 settings-save，服务端实际是 patch 部分合并；注释与实现漂移**
- 证据：executor 368-371 注释"全量 upsert，半个 body 会静默改默认值"；385-394 缺任一必填整单 reject；`ProfilePrivacyApplicationService` 120-130 `patch.applyTo(current)` 保留 null 分量现值；Controller 51-59 六字段全可选；Jooq 适配器 136-158。
- 后果：文档假设误导后续维护；端上为凑齐必填依赖 hydrate 回填（use-lowcode-page 179-204 仅回填 switch-row / radio-group），回填缺失即整单失败，而服务端本支持部分更新。
- 修正基线 P1-3：基线只指出"写操作仅 1 个"，未指出端上全量假设与服务端 patch 语义错位。
- 建议：对齐注释与实现——要么端上改部分提交（只带触碰过的字段），要么在契约层写明全量语义并补回填保证。工作量 1d。

### P2

**F5（P2）copy-text 成功提示与传输层双发；失败时先弹「已复制」再弹失败指引，文案自相矛盾**
- 证据：executor 305-308（调 `setClipboard` 后立即 toast「已复制」，未 await 结局）；transports 91-95（`setClipboard` 内部 await `copyText` 后再按结局 toast copied / 失败指引）；transports.spec 142-158 钉住传输层自身成功 / 失败两次 toast；executor.spec 158-159 只断言 `setClipboard` 被调，**未断言执行器侧 toast，双发行为无回归测试**。
- 后果：成功时两次「已复制」toast；失败时先弹「已复制」后弹「复制失败请长按」，用户困惑。
- 建议：执行器去掉无条件 toast，结局反馈统一由传输层上报；或平台接口改为返回 outcome 布尔。工作量 0.5d。

**F6（P2）copy-text / call-phone / share 不支持参数映射，动态值不可用**
- 证据：action-registry 79-107 三者 `supportsParams:false`；executor 305-318 只读静态 config。
- 后果：列表页无法复制该行标题 / 标识、无法拨打行内电话、分享卡片无法带行动态标题。
- 建议：评估安全边界后开放 item 绑定（电话仅允许脱敏字段）；工作量 1d。

**F7（P2）track-event 载荷可携带行标识 / 路由字段，无 PII 脱敏清单；失败静默**
- 证据：executor 64 禁键仅租户 / 学校四键（`userId` 未列入）；139-204 item/route 任意字段可入 params；transports 109-129 原样上报、异常 warn；data-source-registry 199/216/236 含 phoneMasked / userId 字段。
- 后果：运营可把 `item.userId` 等稳定标识配进分析流；无二次敏感键过滤；上报失败无计数。
- 建议：埋点参数增加敏感键（phone/email/idCard/token…）过滤与标识字段白名单；工作量 1d。

**F8（P2）open-modal 空标题 / 正文可发布，不支持参数；连点无开合状态；弹窗内无动作**
- 证据：executor 302-304；registry 67-77 required 全 false、supportsParams false；showModal 结果被 `void` 丢弃。
- 建议：至少在发布期校验 title/content 非空；明确"弹框仅提示"的产品边界；工作量 0.5d。

**F9（P2）悬空动作运行时只 toast；拒绝上报缺 actionId / actionType / nodeId / pageKey 定位字段**
- 证据：executor 278-280、124-128；校验器 687-688/815-818 与 admin 删除防护（useLowcodeDocument 1327-1334）已挡住正常路径，剩余脏 schema / 旧草稿路径。
- 后果：线上坏按钮无法从埋点反查是哪个节点 / 哪页配置失效。
- 建议：reject 上报补 actionId、actionType、nodeId、pageKey；工作量 0.5d。

**F10（P2）address-picker 收集 label 而非枚举 value，选项 code 永不进提交参数**
- 证据：LowcodeNode.vue 221 `String(label || value)`；LowcodeNode.spec.ts 623-639 钉死该行为；templates 651-652 选项 value 为 `dorm-a` 等 code、label 为中文地址。
- 后果：当前原生跑腿页接受自由文本短期可用；一旦目标页需要 code（枚举 / 字典 ID），低代码侧无声发错值；多语言环境下 label 随语言漂移，query 参数不稳定。
- 建议：控件增加"提交值模式"（value / label），或映射层显式选择；工作量 0.5d。

**F11（P2）form-input 无 maxlength / 类型 / 格式校验；number 类型仍以字符串收集**
- 证据：FormInput.vue 全文件；registry 447-459 无 maxLength；executor form-submit 路径不做类型校验；item/route 绑定值限 256，formValues 路径未限长。
- 后果：金额 / 数量字段可填任意文本与超长串进入原生页 query。
- 建议：schema 增加 maxLength / pattern；执行器按类型归一化与截断；工作量 1d。

**F12（P2）formValues 页面实例内不重置，返回再进入残留旧输入；同 fieldKey 后写覆盖无告警**
- 证据：use-lowcode-page 130/147-158；`refresh()` 不清 formValues；didShow 重拉 schema 后保留。
- 后果：上一次输入的地址 / 文案二次进入仍在；settings 场景残留旧值参与全量必填校验；两个控件撞 fieldKey 静默后者覆盖。
- 建议：schema 重载 / 页面 onHide 时按 fieldKey 集合清理；重复 fieldKey 在校验期告警；工作量 0.5d。

**F13（P2）admin fieldMapping 候选只列 form-input / address-picker，漏 switch-row / radio-group；不校验映射 fieldKey 存在性**
- 证据：index.vue 3711-3721；校验器 605-611 只查字符串形状；executor 356 缺值静默省略。
- 后果：把开关 / 单选值提交到原生页只能手敲；映射到不存在的控件字段，发布期无警告，运行时静默丢参。
- 建议：候选合并三类输入控件；校验期交叉核对 fieldKey 与页面控件；工作量 0.5d。

**F14（P2）事件冒泡缺统一停止策略：form-button 与容器子节点不 stop，父子双挂 tap 可能双触发**
- 证据：FormButton.vue 17-19 注释明确不 stop；LowcodeNode.vue 11 根视图无 `.stop`；RadioGroup 14 / SwitchRow 6 / Button 10 自行 stop；1454/1462 等特例补 stop。
- 后果：嵌套容器中父子节点均配 tap 动作时，子节点点击冒泡触发父动作（真机冒泡语义未验证）。
- 建议：交互类控件统一在根节点 stop，或容器事件做最近节点归属；工作量 1d。

**F16（P2，对基线 P0-2 的修正）share 动作仅 toast 引导，title 不进分享卡片；严重度建议 P0 → P1**
- 证据：transports 106-108；executor 316-318；registry 99-107；lowcode/index.vue 184-200 页面级分享只取 pageMeta。
- 核实结论：基线"只弹提示"成立；补充两点深化——(a) 页面右上角菜单分享链路已存在，按钮是冗余引导而非唯一分享路径；(b) 动作配置的 `title` 只进 toast 文案，不参与卡片标题 / 路径 / 图片组装。平台约束（view 不可主动拉起分享面板）不是实现 bug，故定 P1；若产品要求按钮级分享，需引入 `button open-type="share"` 渲染分支。
- 工作量：0.5d（产品决策后补分支 1d）。

**F17（P2）导航 / 原生动作跳转失败在平台层被消化，执行器侧记为成功，失败不上报埋点**
- 证据：transports 56-60 `catch → toast`，无 track；executor navigate/native 分支拿到的是平台层已消化的结果。
- 后果：路由被移除 / 跳转被宿主拒绝时，动作观测里仍是"成功"，线上排障看不到失败。
- 建议：传输层失败回调携带错误码，执行器统一 `reject` 上报；工作量 0.5d。

**F18（P2）call-phone 运行时不校验号码形态，空串 / 非法号经确认框后才拨号失败**
- 证据：executor 309-315 无校验；发布期 PHONE_RE 在 page-schema-v3 75/581-585；transports 96-100 拨号拒绝 toast。
- 后果：脏 schema / 旧草稿下空号码先弹确认框，确认后才失败，多一步无效交互。
- 建议：运行时复用同一正则前置拦截；工作量 0.5d。

---

## 5. 对基线报告的修正 / 推翻记录

| 基线条目 | 本片核实结论 |
| --- | --- |
| P0-2「share 只弹提示，不可真正分享」 | **成立但降级 P1**：补充页面级 `useShareAppMessage` 已覆盖右上角菜单；动作 title 不进卡片；缺 `open-type=share` 渲染分支（F16） |
| P1-2「动作单步、无动作链」 | **实质修正**：login-gate 存在一跳续链（278-301），但中断后断点不续、returnPath 丢弃、上下文需重取；其余动作确为单步，失败后无重试、成功后无后续链（F1/F2） |
| P1-3「写操作仅 settings-save 一个」 | **成立并补充错位**：服务端是 patch 合并 + CAS，端上却按全量必填实现，注释语义漂移（F15/F4） |
| P2-5「track-event 只 reportEvent，admin 无看板」 | **深化**：除看板缺口外，载荷无 PII / 标识符脱敏、失败静默无计数（F7） |
| 未覆盖：剪贴板双 toast、表单校验缺口、重入锁、冒泡策略、address-picker label/value 漂移、admin 映射候选缺口、观测字段缺失 | 本片新发现 F3、F5、F6、F8-F14、F17、F18 |

## 6. 未能验证

1. **真机双击入栈**：weapp / H5 快速双击 CTA 是否压入两个原生页栈实例、Taro `navigateTo` 是否有内置去重——本片仅静态读到无锁实现，未真机实测。
2. **弹框叠加行为**：open-modal 连续点击时 weapp `showModal` 是队列叠加还是覆盖，未真机验证。
3. **埋点投递**：`reportEvent` / `reportAnalytics` 实际落库、字段长度截断与采样策略未在 staging 实测；track 失败静默路径无线上证据。
4. **CAS 冲突真实发生**：服务端 version 冲突分支有代码与适配器实现，但本片未跑并发保存集成用例；端上冲突码识别缺口为代码层结论。
5. **H5 剪贴板 / 拨号降级**：`copyText` 非安全上下文、H5 拨号链接行为未在浏览器实测。
6. **登录后页面状态**：auth 页 navigateBack 返回低代码页时，formValues / 滚动位置 / 列表刷新时序未真机走查。
7. **admin 面板实况**：动作编辑弹窗的下拉枚举、自由输入校验、失效引用警告态仅读代码推断，未打开面板操作确认。
8. **原生交易页幂等**：errand / secondhand 发布页服务端去重与重复预填单影响面，属交易片范围，本片不结论。

## 7. 本片验收标准（供汇总方复核）

1. 11 类动作在执行器均有可追溯分支行号；每类给出参数校验、成功路径、失败反馈、重入保护、可配置性结论（§2、§3 矩阵）。
2. 定向测试 258 例全绿（E1-E4）；测试盲区已在 §1.2 与矩阵末列标注。
3. 发现 18 条（P1×5 / P2×13 / P0×0），新发现或实质修正 15 条；可执行证据 7 条（E1-E7）；含 1 张动作矩阵、1 节未能验证。
4. 对基线 P0-2、P1-2、P1-3、P2-5 逐条给出核实 / 修正结论（§5）。
5. 只读合规：未修改业务代码 / 配置 / 测试，未执行 git 写操作，未删除或覆盖既有文件；本片唯一新文件即本报告。

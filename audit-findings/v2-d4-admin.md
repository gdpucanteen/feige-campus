# V2-D4 — 管理后台+共享包修复diff交叉复审报告

审查对象：`git diff a770ade..HEAD -- apps/admin packages ':!*.tsbuildinfo' ':!**/.mimosa'`（93 文件，+4375/−1172，提交 f1f3611/3e613af/cd29d5a 等 6 个 commit 中涉及 admin/packages 的修复改动）。

复审方法：逐文件读 diff；对每条"字段对齐/契约修复"均打开后端对应 Controller/Entity/Service（HEAD 版本，`git show HEAD:` 复核）逐字段比对；对关键修复（401 刷新时序、saveInFlight、requestSeq、DOMPurify hook）按单线程事件循环语义推演；packages/ui 的 icon 修复实际运行了 `vue-tsc --noEmit` 与 `vitest run` 验证。以下仅收录经自我验证确认的问题；已验证无问题的修复项见文末清单。

---

### V2-1 [中] task-order.vue 状态修复不完整：仍读取 `row.state`，而后端字段名是 `orderState`，状态列恒"未知"、完成/取消按钮永不渲染
- 文件：`apps/admin/src/views/business/task-order.vue:58`（`prop="state"`）、`:63-64`（`stateText(row.state)`）、`:80-89`（按钮 `v-if="Number(row.state) === 1"` 等）、`:120-126`（状态映射）
- 证据（HEAD 后端契约）：
  - `taskOrderApi.list` → `GET /v1/task-order/list`，`TaskOrderController.getOrderList` 返回 `CommonResult<PageResult<TaskOrder>>`（TaskOrderController.java:62-82）。
  - `TaskOrder` 实体字段为 `orderId`/`orderState`/`orderCost`/`orderContent`（TaskOrder.java:21,30,33,55），`@Data` 无 `state`/`title`/`amount` 别名 getter。
- 问题：本轮 BUG-6 修复把状态**值**映射改正为 0待接单/1进行中/3已完成/10已取消（与 `TaskOrderState` 枚举一致，这部分正确），但**字段名**仍是 `row.state`，后端 JSON 里只有 `orderState`。结果：`Number(undefined)` 恒 NaN → 状态列永远显示"未知"，"完成"（state===1）与"取消"（state===0||1）按钮永远不渲染——修复声称解决的页面功能依旧失效。同页 `title`/`publisherName`/`accepterName`/`amount` 四列同样不在实体上（遗留问题，非本轮声明范围，但建议一并对齐为 `orderContent`/`orderCost` 或后端补管理端 VO）。
- 建议：状态相关全部改为 `row.orderState`（`prop="orderState"`、`stateTagType(row.orderState)`、按钮判断）；如后端补管理端 VO（工作区已有未提交的 `AdminTaskOrderController`），以 VO 字段为准并同步。

---

### V2-2 [低] buildRequestBody 对空字符串 body 返回 undefined，且 rawRequest 未统一走该函数
- 文件：`apps/admin/src/api/core.ts:169-174`（`if (!data) return undefined`）、`:191`（rawRequest 仍用旧内联三元）
- 问题：
  1. `data === ''` 时 `!data` 为真 → 不发送 body，但请求头仍带 `Content-Type: application/json`。对后端 `@RequestBody String`（required）会 400 "Required request body is missing"。当前调用方（courseImportApi.importJson、ragApi.uploadDocument）均传非空串，无实际触发路径，属边界防御缺口。
  2. `rawRequest` 的 body 构建未替换为 `buildRequestBody`（当前仅 auth refresh 以对象载荷使用，无行为差异），两套逻辑并存易在后续演进中再次分叉。
- 建议：空串显式返回 `''`（发送空 body）或在 request() 入口拒绝空串；rawRequest 统一复用 buildRequestBody。

---

### V2-3 [低] refreshToken 轮换在多标签页下的互踩残留（BUG-1 修复未覆盖的尾部）
- 文件：`apps/admin/src/api/core.ts:109-139,141-158`；`apps/admin/src/stores/auth.ts:150-173`
- 验证结论：**单标签页内**写时序正确——`ensureValidToken` 用 `isRefreshing + refreshPromise + waitQueue` 串行化，同一时刻只有一个 `refreshAccessToken` 在飞，新 refreshToken 只会由唯一在飞请求写入，不存在互相覆盖旧值的问题；后端 `RefreshResponse(accessToken, refreshToken)` 契约匹配（AuthController.java:127-129,447）。
- 残留风险：浏览器双标签页同时 401 → 各自携带同一旧 RT 发起刷新（localStorage 共享，但两个请求都在飞时后读方已写新值）→ 后端 `UserServiceImpl.refreshToken` 校验 `!refreshToken.equals(cached)` 拒绝后到者 → 后到方走 `authEvents.emit` → authStore `logout()` **清掉 localStorage.admin_refresh_token**（此时其中已是先到方刚写入的新 RT）→ 两页双双登出。这是跨标签页固有局限，本轮修复范围外，如需解决需 BroadcastChannel/storage 事件协调（刷新前读最新 storage、失败时先比对再决定是否登出）。

---

### V2-4 [低] waitForSaveIdle 有界轮询上限（10s）小于请求超时（15s），长尾下 BUG-7 场景仍可复现
- 文件：`apps/admin/src/views/page-builder/composables/usePageEditor.ts:105-109`
- 问题：`for (let i = 0; saveInFlight && i < 200; i++) setTimeout(50)` 最多等 10s；而 `request()` 的 AbortController 超时为 15s（core.ts REQUEST_TIMEOUT）。保存请求悬挂 10~15s 期间，手动保存（handleSave/ensureSaved）会在在途请求尚未落定时发起，两个保存携带同一 expectedVersion 并发到达——正是 BUG-7 描述的乐观锁互拒场景（后果仅是一次"页面已被其他管理员修改"误报，被拒方走 handleSaveError，无数据损坏）。
- 建议：轮询上限 ≥ REQUEST_TIMEOUT(15s)+余量，或让 saveDraftRequest 复用/暴露在途 Promise 供 await（共享 Promise 模式更确定）。
- 附：saveInFlight 的 check→set 间隙推演为安全——`waitForSaveIdle` resolve 与 `saveDraftRequest` 内 `saveInFlight = true` 之间全部为微任务连续执行，3s 的 autoSaveTick 宏任务无法插入；autoSaveTick 自身也有 saveInFlight 前置检查 + 3s 顺延，互斥成立。

---

### V2-5 [低] seven-day.vue 本轮被写入 UTF-8 BOM
- 文件：`apps/admin/src/views/business/seven-day.vue:1`
- 证据：`git show a770ade:...seven-day.vue | head -c 10 | xxd` 无 BOM；工作区 HEAD 版本开头为 `EF BB BF 3C 74 ...`（`<template>` 前带 BOM）。
- 影响：Vite/Vue SFC 编译可容忍，但部分工具（基于行首正则的脚本、文件拼接、某些 lint/格式化规则、跨平台 diff）会受影响，且与仓库其他文件不一致。建议去 BOM 重存。

---

### V2-6 [信息] pageType=2 的语义两端自洽但与后端实体注释相悖
- 文件：`apps/admin/src/views/mini-program/decoration.vue:149-157`、`usePageEditor.ts:72-83` vs `server/feige-service/.../PageTemplate.java:29`
- 说明：后端 `@Schema(description = "页面类型: 0-首页, 1-自定义页, 2-活动页")`；本轮 admin 侧统一口径为"2=小程序/装修页"（decoration 过滤 `Number(pageType)===2`，编辑器将 `?pageType=mini` 映射为 2 落库，默认值改为 1 而非 0）。admin 内部（列表过滤↔编辑器写入）自洽，功能正确；仅后端注释若被后来者当真（"2=活动页"）可能改出回归。建议后端补一行注释注明"2 同时被 admin 装修页使用"或统一术语。

### V2-7 [信息] "待主控处理"标注在 HEAD 时点属实；工作区已有未提交后端跟进，落地后需回补前端
- HEAD 上核实：无 `/v1/admin/invite-code/**` 路由（invite-lottery BUG-10 的前提成立）、无管理端 task-order 状态接口、AdminRewardController 无管理员强制结赏接口（reward.vue 注释如实）、无按用户 AI 用量接口（ai.vue 假表格移除正确）。
- 注意：当前工作树存在**未提交**的后端新文件 `AdminTaskOrderController.java`、`AdminPartyController.java` 及 AdminRewardController/AdminSecondhandController 等改动（另一工作流产物，不在本次 diff 范围）。这些落地后，task-order/party 的管理员操作 403 注释与 V2-1 的字段对齐需一并回补前端。

### V2-8 [信息] rich-text-editor sanitize：style/color 白名单钩子未发现绕过面；注意其全局生效范围
- 文件：`apps/admin/src/views/page-builder/renderers/shared.ts:31-92`
- 验证：
  - `sanitizeStyleAttr` 先按 `;` 拆声明，属性名白名单只剩 `color`/`text-align`，其余（background、behavior、-moz-binding 等）一律丢弃；值层面再全量拒绝 `url(`、`expression(`、`javascript:`、`@import`，且 `color` 值必须匹配 `SAFE_COLOR_VALUE`（hex 3-8 位 / rgba? / hsla?（括号内仅数字逗号空格百分号）/ 3-20 位字母关键字）、`text-align` 值必须匹配纯字母枚举——注入 `url()`、嵌套括号、反斜杠、分号逃逸均无匹配空间。`<font color>` 经 `sanitizeColorAttr` 同规则白名单化。
  - `addHook('uponSanitizeAttribute')` 是 DOMPurify 实例级全局钩子：admin 应用内今后任何 `DOMPurify.sanitize` 调用都会隐式继承该净化。当前全仓仅 shared.ts 一个 sanitize 入口（grep 核实），方向偏严、安全，但新增使用方时需知晓。`font` 标签放行后其 `size`/`face` 属性不在 ALLOWED_ATTR，仍被剥除，无新增面。
  - 未构造出可行绕过；S6 原有语义（不放宽任意 CSS）保持。

---

## 已验证无问题的修复项（抽样对照后端逐字段核对）

| # | 修复 | 核对结论 |
|---|------|----------|
| 1 | BUG-1 401 刷新持久化轮换 RT | 后端 RefreshResponse 双字段匹配；单 tab 串行化正确（残留见 V2-3） |
| 2 | BUG-3 buildRequestBody 三分支 | string 原样（CourseImportController `@RequestBody String` 契约核实）/FormData 透传/对象 stringify，正确（边界见 V2-2） |
| 3 | BUG-4 paymentForSecondHand 发 amount | CreatePaymentRequest 有 amount 字段；SECONDHAND 服务端按商品表计价忽略该值，多发无害；不传 orderNum 与"订单号服务端生成"一致 |
| 4 | BUG-3 logApi 解包 | 后端读 `page/pageSize`、schoolId 从 JWT（OperationController:240-253）、MP Page 序列化 `{records,total}`，logs.vue 消费与 total 取值正确 |
| 5 | BUG-8 reward adminAudit | `PUT /v1/admin/reward/{id}/audit?approved=`（@RequestParam boolean，query 传参正确）；rewardState 0/1/2/3 与 RewardServiceImpl CAS 链一致；实体字段 id/contentId/userId/answerId/endTime 匹配 |
| 6 | BUG-3 signupList page 参数 | 后端 `@RequestParam page`（默认1）；ActivityCreateDTO（title/content/kind/alumniOnly/quota/deadline）匹配，多传 schoolId 被 Spring Boot 宽松 JSON 忽略；participants→SignUpInfoVO(name/maskedPhone/createTime/state) 匹配 |
| 7 | BUG-1 payment.vue 字段 | PayRecord: orderNum/payType/payState/orderType/createTime 全匹配；PayState 枚举 0/1/3/4/5 与前端映射一致 |
| 8 | BUG-4 clock-in.vue 换数据源 | `/v1/clock-in/activity/list` 返回 List<ClockInActivity>（state 0未开始/1进行中/2已结束），PUT state=2 结束，实体字段 totalDays/rewardAmount/createTime 匹配 |
| 9 | BUG-5 ad-manage 双字段载荷 | AdvDTO 已含 imageUrl/sort/state 别名 + imageUrls/advOrder/advState，applyDto 双向映射；实体读侧别名 getter 存在 |
| 10 | BUG-7 party 状态 1/2/0 | PartyServiceImpl 创建 setStatus(1)、updatePartyStatus 支持 2=已结束、autoEnd 以 status=1 为进行中，全部匹配 |
| 11 | BUG-15 errand 状态枚举 | ErrandOrderState 0待支付/1已支付/2已接单/5已完成/7申诉中/10已取消/99异常，完全一致 |
| 12 | BUG-13 secondhand | `PUT /{id}/status` 仅接受 0-3（删除按钮移除正确）；仲裁接口确读 `@RequestParam size` |
| 13 | BUG-26 lottery prizes | getPrizes 返回 List\<LotteryPrize\>（prizeName/prizeLevel/currentWinnerCount/winnerCount）匹配 |
| 14 | BUG-9 score 字段 | ScoreRecord(actionType/changeNum/newScore/relatedId) + SCORE_RULES 1发帖/2评论/3被赞/4活跃/5被关注/6签到/8支付返/9邀请，一致 |
| 15 | BUG-12 wallet changeType | WalletServiceImpl 写死 1接单收入/2提现/3退款扣除/4管理员调整/6提现失败退回；isIncome={1,6} 修正了原 `>=0` 恒真 |
| 16 | BUG-2 activity.vue | SignUpActivity(id/title/ownerId/currentCount/quota/deadline/state 0/1/2) 匹配；cancel 实为 DELETE，按钮语义改"删除"正确 |
| 17 | content index/review 状态码 | ContentState 0正常/1折叠/2待审核/3已下架（枚举核实）；驳回改置 3 合理；i18n 键 reportHandleConfirm/reviewPassConfirm 等已补齐 4 个语言包 |
| 18 | BUG-2 verification-review | UserSchool(stuNum/realName/idCardUrl/createTime) 匹配，原 studentId/idCardImage/submitTime 恒空属实 |
| 19 | BUG-5 clearRequestCache | 登录（auth.ts:136）与登出（auth.ts:153）两个调用点正确；缓存键含 schoolId，同校换号快照泄漏场景已封堵 |
| 20 | BUG-6 主题生命周期 | initTheme 归 App.vue（根组件只挂载一次），layout 卸载不再 destroyTheme；登录页直接刷新（App.vue 常驻）场景正常 |
| 21 | BUG-4/8 useEditorHistory | storageKey computed + getter（新建页保存后 id undefined→有值即生效）；pushHistory 栈顶快照去重正确；MAX_HISTORY 溢出 shift+index-- 正确 |
| 22 | BUG-28 requestSeq 模式 | 15+ 视图与 usePagination：模块级 `let seq`、`++seq` 先于请求、成功/失败/finally 三路先比对、loading 仅最新请求复位——模式一致正确；refresh 不再委托 loadMore 绕过 loading 门禁，正确 |
| 23 | packages validation.ts | utf8Length（TextEncoder + 代理对 4 字节/孤立代理 3 字节手写兜底）正确；normalizeLegacySchema canonical 早退保持引用相等，migrated 判定修复正确 |
| 24 | packages styles.ts | progress-bar/ring 改走 getProp 统一默认值解析，Number 兜底保留，无回归 |
| 25 | packages/ui LoadingButton icon | **实际运行验证**：`vue-tsc --noEmit` 零错误、`vitest run src/index.spec.ts` 10/10 通过（含 icon 渲染/隐藏/缺省三态） |
| 26 | Dockerfile | 补齐 mini-program/api-core/page-renderer-schema 的 importer package.json，`--frozen-lockfile` 前提成立 |

---

统计：**V2-1 ~ V2-8 共 8 条（中 1 / 低 4 / 信息 3）；另确认 26 项修复经后端契约逐字段核对无问题。**未发现修复引入的安全漏洞；1 项修复不完整（V2-1 task-order 字段名）需回补。

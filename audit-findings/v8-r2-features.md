# V8-R2 四功能复审报告（第六轮复审 · features 前后端契约专项）

- 审查对象：`git diff 7d6d10a..HEAD -- apps/`（四功能前端：v7-r2 修复批次 8 文件，+547/-10）+ `git diff 7d6d10a..HEAD -- server/` 对应后端（CourseTableServiceImpl / LotteryServiceImpl / PageBuilderTemplate 实体等）+ 四功能当前 HEAD 全量源码与后端 Controller/DTO/实体交叉核对
- 审查范围：课表编辑/删除交互、抽奖核销码卡片与开奖状态条/截止禁用、跑腿凭证上传/预览/双向评价入口/useDidShow 刷新、编辑器云端模板 tab/保存失败保留表单；四功能请求参数/响应字段逐字段契约核对；新增 spec 断言真实性抽检
- 方法：只读静态审查（未实跑测试，遵守只读约束），全部结论基于 HEAD 提交（7e6108a）源码；工作区存在后续未提交批次（V43~V46 等）不属本次范围，涉及时已注明
- 前置说明：四功能本体在 7d6d10a 引入，`7d6d10a..HEAD` 差集为 v7-r2 修复（M-1/L-1/L-2/L-3），本报告先复核修复，再按六个专项逐项复审
- 日期：2026-09-16

---

## 0. v7-r2 修复复核 — 4/4 确认修复

| 编号 | 修复内容 | 复核结论 |
|---|---|---|
| M-1 | errand-detail / my-orders 增加 useDidShow 返回刷新 | ✅ errand-detail/index.vue:192（`orderId && !loading` 守卫，首次 show 与 useLoad 重叠天然去重）；my-orders/index.vue:168-170（`loadData(1)`，loading 守卫在函数首行）；各配 2~3 个真实挂载用例 |
| L-1 | lottery prizes() 独立降级 | ✅ index.vue:199-202 `.catch(() => [] + toast)`，不再拖垮 Promise.all |
| L-2 | deadline 截止窗口禁用 + 点击提示 | ✅ isExpired（:141-146）纳入 canParticipate（:148-149）；不可参与时精确分支 toast「活动已截止」（:228-233），已参与/已开奖/已取消仍静默 |
| L-3 | 云端模板保存表单失败保留 | ✅ TemplateLibraryDialog.vue:269-290 cloudSaving true→false 边沿 + 列表快照判定成功才清空；本地校验失败无 false 边沿同样保留 |

---

## 1. 课表编辑（专项 1）

### 1.1 `?id=` 回填数据源与字段完整性 — 通过

- 数据源：`operationApi.courseList(auth.schoolId)`（GET /v1/operation/course/list）与课表页同接口，按 id 定位（add/index.vue:118-145）。后端 `getUserCourses` 按 JWT userId+schoolId 过滤（OperationController.java:133-144），跨用户 id 查不到 → toast「课程不存在」且不提交。
- 字段映射：courseName/teacherName/location/classroom/courseColor/weekDay-1→dayIndex（Math.max 钳制）/sectionStart/sectionEnd/startWeek/endWeek（`?? 1 / ?? 16` 缺省与添加页口径一致）——与后端 CourseTable 实体全量行返回字段一一对应，回填完整。
- 继承风险（上轮 P-2，仍未修，add/index.vue:43-56）：picker `e.detail.value` 微信端为字符串，`s.startPeriod = e.detail.value + 1` 存在 `"2"+1="21"` 拼接风险，TS interface 不约束运行时。真机回归重点。

### 1.2 多时间段课程的行数语义 — 既有登记项复核（仍成立，建议产品定夺）

- 回填仅回填**被点击的那一行**（`list.find(id)`），同课程兄弟行（同一门课的多时间段，即多行）在编辑页不可见、不可编辑。
- 保存语义（add/index.vue:201-212）：N 个时间段 = 第 1 行 `PUT /v1/operation/course/{id}` 更新本行 + 其余 N-1 行 `POST /course/add` 落**新行**（同课程名不同时段，与添加页同语义）。
- 后果（v7-r2 I-3 复核仍在）：①课程级字段（名称/教师/教室/颜色）只更新被编辑行，兄弟行保持旧值 → 网格中同一课程以两个名称/教师重复展示；②编辑页无法删减已有时间段（只能回 schedule 长按逐行删除）；③循环中 PUT 成功后某 POST 失败 → 半保存状态，catch 只 toast 不回滚、无部分成功提示。
- 冲突检测：`excludeCourseId=editId` 只排除被编辑行自身（conflict.ts:67）；把 A 行改到与兄弟行同槽位时会正确弹冲突确认（时间上确实冲突），语义无误。
- 建议（同上轮）：产品确认"按行"还是"按课程"编辑；若按行，课程级字段变更需同步兄弟行（同 courseName+userId 批量 PUT），或编辑页聚合展示同课程全部行。

### 1.3 PUT 后 schedule 页刷新 — 通过

- add 页 toast 后 `setTimeout(navigateBack, 1000)`（:214）→ schedule 页 useDidShow 每次显示都 `loadCourses()`（schedule/index.vue:216-223），必然重拉，无竞态。schedule 页双重 `usePullDownRefresh` 注册（:124/:224，上轮 P-1）仍未修，多浪费一次请求。

### 1.4 删除确认链 — 通过

- 长按 ActionSheet「编辑/删除」→ showModal 二次确认「删除「课程名」？」→ `courseDelete`（DELETE /v1/operation/course/{id}，后端 IDOR 归属校验 FORBIDDEN）→ 成功 `loadCourses()` 重拉，失败仅 toast。点击格子弹详情（confirm=编辑 / cancel=关闭），删除不再藏在 cancel 键。

---

## 2. 抽奖（专项 2）

### 2.1 verifyCode 展示条件 — 通过（端到端）

- 前端：`v-if="myResult?.isWinner && myResult?.verifyCode"`（lottery/index.vue:36），数据源唯一为 GET /v1/lottery/my-result。
- 后端 `getMyResult`（LotteryServiceImpl.java:503-556）：verifyCode 仅在 `isWinner==1` 分支返回（本人记录懒生成，CAS `isNull(verify_code)` 防覆盖 + 撞码重读）；非中奖/未参与分支提前 return，无该字段。配合 `default-property-inclusion: non_null`，任何入口拿不到他人核销码。`getWinners` 显式不回传码（:593）。前端双条件展示正确。

### 2.2 winners 列表 recordId 与核销入参对齐 — 通过

- `getWinners` 逐项 `item.put("recordId", w.getId())`（:586），recordId=LotteryParticipant 主键（参与时 `IdUtils.generateOrderedId()` 生成，String）。
- 前端 `:key="w.recordId"`、`startVerify(w)` 取 `w.recordId` → `verifyPrize(recordId, code)` → POST /v1/lottery/prize/{recordId}/verify body `{code}`（LotteryController.java:136-145，`@NotBlank code`）→ 后端 `selectById(recordId)`。前端接口类型 `LotteryWinnerItem.recordId: string` 与实体一致，无 Long 精度问题。
- 核销服务端：6 位数字正则 → 码精确比对 → 创建者/ADMIN 权限 → CAS（prize_claimed NULL/0→1）防重复核销 → 返回 recordId/lotteryId/lotteryTitle/userId/prizeClaimed/claimedTime，与前端 `LotteryVerifyResult` 全对齐。核销成功后前端同时重拉 winners + 本人 myResult（:287），名单与卡片即时翻转。

### 2.3 deadline 时区与格式 — 通过（1 处假设登记）

- 后端实际序列化：`LocalDateTime` 走 JavaTimeModule 默认 ISO **带 T**（`spring.jackson.date-format: yyyy-MM-dd HH:mm:ss` 仅作用于 java.util.Date，不影响 JSR310 序列化器；无自定义 serializer/@JsonFormat）。前端 isExpired `dl.includes('T') ? dl : dl.replace(' ', 'T')` 双格式兼容 ✓；iOS 对空格格式 Invalid Date 的坑已通过 replace 规避 ✓；解析失败 `Number.isNaN` 回退未截止，由后端 participate 的 `deadline` 硬校验（LotteryServiceImpl.java:158-160「抽奖已截止」）兜底 ✓。
- 假设登记（P3）：`new Date('yyyy-MM-ddTHH:mm:ss')` 按客户端本地时区解析，服务端按 Asia/Shanghai 计算截止；海外设备窗口边界会有偏移。当前主投国内校园场景，后端兜底存在，不阻断。

### 2.4 自动开奖后参与入口禁用 — 通过

- 到点已开奖：`activityState=1` → isDrawn → canParticipate=false，指针「已开奖」、提示「已开奖，结果见中奖名单」，且 participate 的提示分支要求 `!isDrawn` 才 toast，不发请求（状态优先级 participated > isDrawn > isCancelled > isExpired，spec 用例 4 覆盖）。
- 截止后开奖任务未跑窗口（任务每分钟扫描，LotteryScheduledTasks.java:35，ShedLock）：isExpired 禁用 + 「已截止/活动已截止，等待开奖」，点击 toast 不发请求；后端同口径拒绝。取消态 isCancelled 同链路禁用。
- 备注：myResult 拉取失败但 checkParticipated 命中时，前端合成 `{activityState:0, participated:true}`（:216-219）保持禁用，不误开放参与 ✓。

---

## 3. 跑腿凭证（专项 3）

### 3.1 uploadEvidence type 与状态白名单 — 前后端一致

- 后端 `ErrandEvidenceDTO`：`@Pattern("pickup|deliver")` + `photoUrl` 非空/https/≤512；服务 `uploadEvidence`（ErrandOrderServiceImpl.java:991-1041）五层校验：type 白名单 → URL → 登录 → 仅本单骑手（applicantId）→ 状态白名单 **ACCEPTED(2)/FINISHED(5)** → CAS（WHERE order_state=校验时状态）防并发窗口，允许重传覆盖。
- 前端：`ErrandEvidenceType = 'pickup' | 'deliver'`（errand.ts:20）、body `{type, photoUrl}`（:64-65）逐字段一致；纯函数 `canUploadEvidence = rider && (state===2 || state===5)`（evidence.ts:37-38）与后端白名单枚举一致，上传按钮 `v-if="isRider && canUploadEvidence"`（detail/index.vue:58,75）按此收敛，后端为权威。
- 链路：chooseImage → ossApi.uploadImage（/v1/upload/image）→ 仅回传 URL；OSS `getPublicUrl` 为 cdnDomain 拼接，若生产 cdnDomain 非 https 会在服务端被「必须为 https」拦截（配置依赖，登记）。

### 3.2 previewImage 权限（非双方不可见）— 通过（双保险）

- 后端：ErrandController.maskSensitiveFields（:122-135）对非双方将 pickupPhotoUrl/deliverPhotoUrl 置 null（连同 orderContact 脱敏、orderPayNumber 置空），detail 与大厅 list 双入口同策略。
- 前端：`canSeeEvidence`（publisher/rider 才渲染整个凭证区块）+ 每个 image `v-if="detail.pickupPhotoUrl"` 才渲染、否则「未上传」文本——后端置空后前端**不显示空图**，且 previewImage 只能从已渲染的缩略图触发（urls 单图）。三层（后端脱敏/区块隐藏/URL 存在性）一致。
- 说明：GET /v1/errand/my（我的订单列表）不做脱敏，但 role 语义下列表条目必然是本人为发布者或骑手的订单，双方可见凭证符合口径，无泄露面。

### 3.3 骑手评发布者入口可见条件 — 通过（1 处设计内登记）

- 详情页：`state===5 && isRider && !hasRated`（detail/index.vue:105），hasRated 基于 ratings 的 `raterId === 本人`；方向跳转 `role=rider`，errand-rate 页方向仅影响文案/标签集，鉴权由后端 `rateErrand` 按身份推断（publisherId/applicantId 之外拒绝，ErrandOrderServiceImpl.java:884-891）+ FINISHED 校验 + Redis SETNX/事务回滚归还 + DB 查重三层幂等。
- my-orders 页入口仅 `currentTab===1 && orderState===5`（:70），**无已评判断**——列表接口无 rated 标记，重复进入由 rate 页「您已评价过此订单」只读态兜底，注释明示为设计内（P3 登记）。
- my-orders 的 useDidShow 已修复返回陈旧问题（见 §0 M-1）；评价返回后两页均能即时收敛入口与评价区块。
- 契约：rate body `{score, tags?, content?}` 与 ErrandRateDTO（@Min1 @Max5 / ≤200 / ≤500）一致；ratings 返回 ErrandRating{id,orderId,raterId,rateeId,score,tags,content,createTime} 与前端 ErrandRatingVO 全对齐。

---

## 4. 云端模板（专项 4）

### 4.1 应用云端模板的 schema 与 100 块预检链路 — 通过

- editor.vue applyCloudTemplate（:354-375）：ElMessageBox 确认 → `validateSchemaText(tpl.schema)`（parsePageSchema：schemaVersion/块类型白名单/id 唯一/深度≤8/URL 安全，MAX_BLOCKS=100，packages/page-renderer-schema/src/validation.ts:5）→ `checkBlockCapacity(blocks.length, replacing=true)` 整页替换口径二次预检 → 失败 ElMessage 取消，不污染当前画布 → 通过后重置 `_hidden`、整页替换 blocks+settings、pushHistory。
- 双端拦截闭环：保存到云端时前端同样先 `validateSchemaText`（useCloudTemplates.saveAsCloudTemplate）才发请求；服务端 save 再过 `pageTemplateService.validateSchema`（=canonicalSchema：≤500KB/≤100 块/等价校验，PageTemplateLibraryServiceImpl.java:79）+ Controller 500KB 前置（PageTemplateLibraryController.java:57）。应用侧读到的 schema 均为服务端 canonical 形态。

### 4.2 删除他人模板 403 的前端展示 — 逻辑正确但入口不可达（本报告唯一 P1）

- 服务端裁决：`deleteTemplate` 仅创建者或平台管理员（JWT schoolId=0/空），否则 FORBIDDEN「仅模板创建者或平台管理员可删除」（PageTemplateLibraryServiceImpl.java:97-108）；前端 `removeCloudTemplate` catch 将 `e.message` 原样 ElMessage.error 且失败保留列表（useCloudTemplates.ts:88-101），文案链路正确、有 spec 断言。
- **但 UI 入口永不渲染**：删除按钮 `v-if="isMine(tpl)"`（TemplateLibraryDialog.vue 模板「我的」tag 同条件），`isMine = Boolean(currentActor) && creatorId===currentActor`，而 `currentActor` 初始 `''` 后**全仓无任何生产赋值点**（git grep HEAD 仅 useCloudTemplates.ts:23 初始化与自身 spec；editor.vue 解构甚至未取 currentActor）→ isMine 恒 false → 本人模板的「删除」按钮与「我的」标记永不出现，403 分支在 UI 上不可达（按钮根本不给非本人渲染）。后端删除能力（含创建者删自己的模板）前端完全不可用，只能靠 API 直调。useCloudTemplates.spec:116 用例「未设置 currentActor 时恒为 false」恰恰证明团队知道默认值，却无人接线。
- 修复建议：editor.vue 打开弹窗时从 auth store（或 /v1/auth/me 的管理员账号标识）注入 `currentActor.value`，与后端 actorId（userPrincipal.name）同一来源。

### 4.3 列表分页与 keyword — 通过（1 处容量登记）

- 前端 `loadCloudTemplates(keyword)` 固定 `{page:1, pageSize:100, keyword}`（useCloudTemplates.ts:31-36）；后端 list `@PreAuthorize ADMIN` + 分页夹紧（page≥1，pageSize≤100）+ 可见范围（官方 + schoolId=0 全局 + 本校 + 本人创建，:111-121）+ `keyword` 对 name/description 双 LIKE（:48-51）——前端搜索框 `@change` 与刷新按钮均透传 keyword ✓，弹窗懒加载 tab 首开由 editor watch(showTemplates) 触发 ✓。
- 登记（P3）：固定 page=1/pageSize=100 无翻页 UI，模板 >100 条时旧模板不可达；搜索会整体替换列表（若与挂起中的 L-3 保存判定并发，快照判定可能误保留表单——仅体验层）。
- 类型备注（P3）：后端 `PageBuilderTemplate.id` 为 Long AUTO，前端 `BaseEntity.id: string` 声明与 JSON number 运行时不符；当前仅用于 key/URL 拼接，未踩精度与严格相等坑。

---

## 5. 前后端契约逐字段核对（专项 5）

### 5.1 课表（PUT /v1/operation/course/{courseId}，CourseTableCreateDTO）

| 方向 | 字段 | 后端 | 前端 | 结论 |
|---|---|---|---|---|
| 请求 | courseName* | @NotBlank | toCourseParams ✓ | ✅ |
| 请求 | teacherName/location/courseColor | DTO ✓ | ✓（BUG-4 修复后不再发 teacher） | ✅ |
| 请求 | weekDay 1-7 / sectionStart·End 1-30 / startWeek·endWeek 1-30 | @Min/@Max ✓ | dayMap 映射 / picker / parseInt 兜底 | ✅ |
| 请求 | schoolId | DTO **无此字段**（服务端强制 JWT） | CourseAddParams 附带 `schoolId` | ⚠ 死参数（Spring 默认忽略未知字段，无风险） |
| 响应 | CourseTable：id/courseName/courseCode/teacherName/credits/courseType/courseColor/remark/weekDay/sectionStart/sectionEnd/startWeek/endWeek/location | 实体 ✓ | schedule 页 Course 接口 + conflict.ts ExistingCourse 全对齐 | ✅ |
| 路由 | PUT/DELETE /course/{id}、GET /course/list、POST /course/add | ✓ | operation.ts:39-47 | ✅ |

updateCourse 归属校验（IDOR→FORBIDDEN）+ 白名单字段拷贝 + 并发守卫（影响 0 行区分 NOT_FOUND/CONFLICT）✓；前端未发的 courseCode/credits/courseType/remark 因 MyBatis-Plus 默认 NOT_NULL update 策略不被 null 覆盖（全仓无 update-strategy 覆盖）✓。

### 5.2 抽奖（LotteryController 7+3 端点）

| 接口 | 前端调用 | 响应字段核对 | 结论 |
|---|---|---|---|
| POST /participate?lotteryId | params ✓ | Void +「已参与过此抽奖」幂等（前端按 message 翻转） | ✅ |
| GET /checkParticipated?lotteryId | ✓ | `{participated}` HashMap ✓ | ✅ |
| GET /prizes?lotteryId | ✓ | LotteryPrize：前端消费 prizeName/prizeImage（V2-10 修复后字段名正确） | ✅ |
| GET /my-result?lotteryId | ✓ | lotteryId/activityState/drawTime/deadline/totalWinnerCount/isCreator/participated/isWinner[/recordId/prizeLevel/prizeClaimed/claimedTime/winTime/prizeName/verifyCode] 与 LotteryMyResult 15 字段逐一对齐；verifyCode 仅 winner 分支 | ✅ |
| GET /{lotteryId}/winners | GET path 参数同名 ✓ | recordId/userId/prizeId/prizeName/prizeLevel/prizeClaimed/claimedTime = LotteryWinnerItem ✓（无核销码） | ✅ |
| POST /prize/{recordId}/verify | body {code} ✓ | recordId/lotteryId/lotteryTitle/userId/prizeClaimed/claimedTime = LotteryVerifyResult ✓ | ✅ |

### 5.3 跑腿（ErrandController）

| 接口 | 核对 | 结论 |
|---|---|---|
| POST /{id}/evidence | body {type: pickup\|deliver, photoUrl}；ErrandEvidenceDTO @Pattern/@Size/@Pattern(https) 与前端枚举/oss 链路一致；状态白名单 2/5 双端一致 | ✅ |
| POST /{id}/rate | body {score 1-5, tags≤200, content≤500} = ErrandRateDTO；返回 ErrandRating | ✅ |
| GET /{id}/ratings | ErrandRating 8 字段 = ErrandRatingVO 逐字段 ✓ | ✅ |
| GET /{id} | ErrandOrder ↔ 前端 ErrandDetail 18 字段（id/publisherId/applicantId/orderTitle/orderCost/orderState/orderContent/orderStartPlace/orderEndPlace/orderContact/orderDeadline/appealReason/appealTime/createTime/startTime/finishTime/pickupPhotoUrl/deliverPhotoUrl）全对齐；非双方凭证置空 | ✅ |
| GET /my | page/pageSize/role ✓；前端多传 schoolId（后端无此 @RequestParam，忽略） | ⚠ 死参数 |
| POST /{id}/appeal | reason @RequestParam（前端 params 传参 ✓） | ✅ |

### 5.4 云端模板 + 预览（PageTemplateLibraryController / PageBuilderController）

| 接口 | 核对 | 结论 |
|---|---|---|
| GET /v1/page-builder/templates | page/pageSize/keyword ✓；返回 PageResult（前端取 .list ✓）；PageBuilderTemplate{id/name/description/schema/thumbUrl/creatorId/schoolId/isOfficial} = 前端类型 ✓（id Long vs string 类型声明瑕疵） | ✅/⚠ |
| POST /templates | {name≤60*, description≤255, schema≤500KB*, thumbUrl≤500} = SaveTemplateRequest ✓ | ✅ |
| DELETE /templates/{id} | ✓（UI 入口见 §4.2 P1） | ⚠ 入口 |
| GET /{id}/preview-schema | PagePreviewSchema{pageId,pageName,pageKey,source,revisionId,schema} 与 admin 类型对齐；但 `pageBuilderApi.previewSchema` 绑定**无任何消费方**（真机预览未闭环，后端 draft→published→legacy 三级回退已就绪） | ⚠ 死绑定 |

**核对结论**：四功能 28 组请求/响应字段逐一对照 Controller/DTO/实体源码，**0 处名称漂移、0 处类型断裂**；仅 3 处前端死参数/死绑定与 1 处 Long/string 声明瑕疵（均无运行时风险）。

---

## 6. 新增 spec 断言真实性抽检（专项 6，6 项，静态核对）

抽检范围：7d6d10a..HEAD 新增 4 个 spec（TemplateLibraryDialog.spec / errand-detail/index.spec / my-orders/index.spec / lottery/index.spec）。遵守只读约束**未实跑**，以下为断言与实现/契约的逐条源码核对。

| # | 用例断言 | 核对结论 |
|---|---|---|
| 1 | TemplateLibraryDialog t2「cloudSaving true→false 且列表出现新模板 → 表单清空」 | **真实**。watch(prev===true && saving===false) + snapshotIds 判定（Dialog.vue:280-289）；setProps 两步驱动与实现边沿一致 |
| 2 | TemplateLibraryDialog t4「本地校验失败（父级不置 cloudSaving）→ 无 false 边沿，表单保留」 | **真实**。watch 首行 `!pending || prev!==true || saving!==false` return；他动列表（同 id 集合）不清空。用例输入索引 [1]/[2] 依赖 ElTabs stub 渲染全部 pane（mount-helper.ts:109 `<slot/>`），成立 |
| 3 | errand-detail t1「首次 show 与 useLoad 重叠，loading 守卫去重 → detail/ratings 各 1 次」 | **真实**。useLoad 后 loading 仍 true（首个请求未 resolve）→ useDidShow `!loading` 跳过；与微信端 onShow 紧跟 onLoad 的同步时序一致。注意：该守卫仅保护首次重叠（loadDetail 内部不复位 loading=true），后续并发 show 会双发 GET——幂等无害 |
| 4 | my-orders t2「评价返回（再次 show）重拉 {role:1, page:1}」 | **真实**。loadData 首行守卫 + `p===1` 整表替换；断言 objectContaining 与真实调用参数（page/pageSize/role/schoolId）兼容 |
| 5 | lottery t2「已过截止：指针『已截止』、点击 toast『活动已截止』、不发 participate」 | **真实**。isExpired（2020 硬编码过期）→ canParticipate=false → participate 分支精确 toast（需 !participated && !isDrawn && !isCancelled）；mockMyResult 形状与 my-result 契约一致（RESULT_BASE 缺省 prizeClaimed → isClaimed=false 不误显） |
| 6 | lottery t4「已开奖优先于已截止：deadline 已过也不提示截止」 | **真实**。pointerText 优先级 participated>isDrawn>isCancelled>isExpired，提示分支 `!isDrawn` 拦截 toast；验证了状态优先级这一真实分支而非恒真 |

**真实性评定**：6/6 断言与实现逐条对应，无同义反复、无断言注释、mock 与真实 API 形状一致（myResult/winners/detail 均按后端字段造数）。1 处注释过度声明：my-orders t3 注释「show 已被守卫去重」——该用例实际只触发 pull 未触发 show，断言本身真实（证明下拉刷新独立可用），但注释声称的"并存去重"未被该用例证明，属注释措辞问题非造假。

---

## 7. 发现汇总

| 编号 | 级别 | 位置 | 摘要 |
|---|---|---|---|
| F-1 | **P1** | admin useCloudTemplates.ts:23,103 + editor.vue（未接线） | currentActor 全仓无生产赋值点 → isMine 恒 false → 云端模板「删除」按钮与「我的」标记**永不渲染**，后端创建者/平台管理员删除能力与 403 文案链路在 UI 层完全不可达（保存/应用不受影响）。建议从 auth store 注入与后端 actorId 同源的标识 |
| F-2 | P2（复核） | mini add/index.vue:118-145,201-212 | 多时间段编辑行语义（上轮 v7-r2 I-3 登记复核仍在）：仅回填所点行、首行 PUT 余行 POST 新行、兄弟行课程级字段不联动、编辑页不能删减时间段、循环部分失败无部分成功提示。建议产品定夺按行/按课程口径 |
| F-3 | P3 | lottery/index.vue:132 | contentId 入口不解析 lotteryId（detailByContent API 已存在未用，prizes/myResult/checkParticipated 全降级为空页，注释自认）；且全 app 无导航入口指向 lottery 页（仅分享/二维码可达） |
| F-4 | P3 | my-orders/index.vue:70 | 骑手「评价发布者」入口无已评标记（列表无 rated 字段），重复进入由 rate 页只读已评态兜底（设计内） |
| F-5 | P3 | lottery/index.vue:141-146 | isExpired 按客户端本地时区解析（服务端 Asia/Shanghai），海外设备截止窗口偏移；双格式兼容 + 解析失败回退 + 后端硬校验兜底齐备 |
| F-6 | P3 | lottery/index.vue:57,124-128 | 核销面板展示原始 userId（无昵称/头像，对账可用性弱）；drawTimer/onUnmounted 死代码残留 |
| F-7 | P3 | TemplateLibraryDialog.vue handleSaveAsTemplate | 本地模板保存仍 emit 后立即清空名称（父级 saveAsTemplate 同步返回 boolean 被忽略），quota 失败输入丢失——L-3 修复未覆盖本地 tab，同类不一致 |
| F-8 | P3 | operation.ts:39 / errand.ts myOrders 调用点 | 前端附带 schoolId 死参数（后端 JWT 权威/无此参数），契约噪音 |
| F-9 | P3 | useCloudTemplates.ts:31-36 | 云端模板列表固定 page=1/pageSize=100 无翻页，>100 条不可达；搜索整体替换列表与 L-3 挂起判定的并发边缘 |
| F-10 | P3 | PageBuilderTemplate(Long AUTO) vs BaseEntity.id(string) | id 类型声明与运行时 JSON number 不符（当前用法未踩坑） |
| F-11 | P3 | admin modules.ts:382-383 | previewSchema 绑定无消费方，真机预览链路未闭环（后端已就绪） |
| F-12 | P3 | errand-detail/index.vue:15 | orderDeadline 以 ISO 带 T 原文展示（如 2026-01-01T12:00:00），未走 formatTime |
| 继承 | 预登记 | schedule/index.vue:124,224；add/index.vue:43-56 | 双重 usePullDownRefresh 注册；picker e.detail.value 字符串 `"2"+1` 风险（上轮 P-1/P-2，均未修，非本批引入） |

**已核实通过的关键链路**：核销码端到端仅中奖者本人可见 + winners 不回传码 + recordId 与核销入参同源对齐 + CAS 防重复核销；deadline 双格式解析与参与禁用优先级链（含自动开奖窗口与到点后禁用）；凭证 type/状态白名单前后端同枚举 + 非双方三层不可见；云端模板应用「确认→parsePageSchema→100 块预检→整页替换」与保存双端 canonicalSchema 拦截闭环；updateCourse 归属校验/白名单/并发守卫；双向评价方向推断与三层幂等；M-1/L-1/L-2/L-3 四项修复全部生效。

---

统计：专项核查 6/6 完成（课表 4 子项 / 抽奖 4 子项 / 跑腿 3 子项 / 云端模板 3 子项 / 契约逐字段 4 功能 28 组 0 漂移 / spec 抽检 6/6 真实 0 造假）；v7-r2 修复复核 4/4 确认生效；发现 P1=1、P2=1（上轮登记复核）、P3=12（含继承预登记 2）；实跑测试 0（只读约束，静态核对替代）；阻断发布问题 0（F-1 为功能缺口，建议下一批次接线 currentActor 后补「删除他人模板 403 文案」UI 回归）。

# V7-R2 前端规范报告（第七轮终审 · mini/admin 前端专项）

- 审查对象：`git show 7d6d10a -- apps/`（HEAD 即 7d6d10a，工作区干净，文件读取 = 提交内容）
- 审查范围：课表编辑入口/删除、抽奖核销码卡片与开奖状态条、跑腿凭证上传/预览/双向评价入口、编辑器云端模板 tab、config 注册、spec 真实性抽检
- 方法：只读静态审查 + 关键后端契约交叉核对（LotteryServiceImpl / ErrandOrderServiceImpl / CourseTableServiceImpl / PageBuilderController）+ 抽检 spec 实跑复现
- 日期：2026-09-10

---

## 1. 课表 schedule 页（P1-7 编辑/删除）

### 1.1 长按 ActionSheet 与点击详情弹窗的事件冲突 — 通过

- 同一格子同时绑定 `@tap="goCourseDetail"` 与 `@longpress="onCourseActions"`（apps/mini-program/src/package_schedule/pages/schedule/index.vue:45-46）。
- 微信小程序平台契约：longpress 触发（350ms）后手指抬起**不再派发 tap**，二者互斥，不会出现"长按先弹 ActionSheet、抬起又弹详情"的双弹窗。代码两个 handler 均独立 `getCourse(day, section)` 重查后判空返回，即使极端双触发也只是重复判空退出，无副作用。
- 注：H5 端 Taro 合成事件的 tap/longpress 互斥性弱于微信原生（部分版本长按抬起仍会触发 tap），当前项目主投微信端，登记为平台差异提示，不构成缺陷。

### 1.2 编辑跳转 `?id=` 回填数据源 — 通过（类型安全已核实）

- `goEditCourse` → `/package_schedule/pages/add/index?id=${courseId}`；add 页 `useLoad` 用 `operationApi.courseList(auth.schoolId)` 拉列表按 id 定位回填（add/index.vue:118-145）——与课表页同接口同数据源，一致。
- id 类型：后端 `CourseTable.id` 为 `String`（`IdType.ASSIGN_UUID`，CourseTable.java:16-18），前端严格相等 `(c as {id?:string}).id === id` 无 number/string 失配，无雪花精度问题。
- 回填映射：`weekDay-1 → dayIndex`（`Math.max(0, ...)` 钳制）、`location → classroom`、`courseColor` 优先回填、周次 `?? 1 / ?? 16` 与添加页默认口径一致。id 查不到时 toast"课程不存在"且不提交（有 spec 覆盖）。
- 提交链路：编辑模式第一个时间段 `PUT /v1/operation/course/{id}`、其余时间段 `courseAdd` 落新行（add/index.vue:202-212）；后端 `CourseTableServiceImpl.updateCourse` 归属校验（IDOR，FORBIDDEN"无权修改他人课程"）+ 白名单字段拷贝，**userId/schoolId/createTime 不在可编辑范围**——前端 body 里附带的 `schoolId: auth.schoolId` 会被服务端忽略，无跨校写入。冲突检测 `findConflicts(..., excludeCourseId=editId)` 排除自身（conflict.ts:67），有正反用例。

### 1.3 删除后列表刷新 — 通过

- ActionSheet 删除 → showModal 二次确认 → `courseDelete` 成功后 `loadCourses()` 重拉（schedule/index.vue:247-261）；失败仅 toast 不改本地。无乐观删除、无脏状态。

### 1.4 useDidShow 与编辑返回刷新时序 — 通过

- `useDidShow` 每次显示都 `loadCourses()`（schedule/index.vue:216-223）：编辑保存 → add 页 `setTimeout(navigateBack, 1000)` → 返回课表触发 useDidShow → 必然重拉，时序无竞态（保存完成后才返回）。
- 附带行为（非本批引入）：useDidShow 同时把 `currentWeek` 重置为当前周（BUG-26 修复行为），编辑返回后用户浏览的周次会被拉回本周；且 `loadCourses` 置 `loading=true` 会闪 skeleton。属既有 UX 取舍，登记不阻断。

### 1.5 预登记（非本批引入）

- **P-1**：schedule/index.vue 存在**两次** `usePullDownRefresh(() => loadCourses())` 注册（:124 与 :224，本批 diff 上下文行未改动）。Taro 会注册两个回调，重复执行 `loadCourses` + `stopPullDownRefresh`，浪费一次请求，建议合并为一处。
- **P-2**：add 页 picker `@change` 将 `e.detail.value` 直接赋给 `dayIndex/startPeriod/endPeriod`（add/index.vue:43-57，本批未改动）。微信原生 picker 的 `detail.value` 是**字符串**：`dayMap["2"]` 靠 JS 隐式转换碰巧正确，但 `s.startPeriod = e.detail.value + 1` 存在 `"2"+1="21"` 字符串拼接风险（页面内 `interface PickerChangeDetail { value: number }` 仅为 TS 声明，不约束运行时）。建议改为 `Number(e.detail.value)`。真机回归时重点验证"节次选择"。

---

## 2. 抽奖 lottery 页（V41 核销码卡片 / 开奖状态条）

### 2.1 核销码大字卡片仅中奖者本人可见 — 通过（端到端核实）

- 前端：`v-if="myResult?.isWinner && myResult?.verifyCode"`（lottery/index.vue:36-44），数据源唯一为 `GET /v1/lottery/my-result`。
- 后端：`LotteryServiceImpl.getMyResult`（:504-561）按 `lotteryId + 当前 userId` 查本人参与记录，verifyCode 仅在本人记录上懒生成回写；`getWinners`（:564-602）**显式不回传核销码**（注释"只允许中奖者本人出示"）。创建者视角（核销面板）只能看到 recordId/userId/prizeClaimed，**任何入口都拿不到他人核销码**。核销 `verifyPrizeByCode` 按码精确比对 + 创建者/ADMIN 校验 + CAS（prize_claimed NULL/0→1）防并发重复核销，闭环成立。
- 存量兼容：V41 前中奖记录无码，本人查询时懒生成（`isNull(verifyCode)` CAS 写入 + 失败重读），前端仅本人可见——口径正确。

### 2.2 开奖状态条 drawTime/deadline 展示逻辑 — 通过（1 处展示语义备注）

- `statusTimeText`（:168-178）：已开奖且有 drawTime → "开奖时间：YYYY-MM-DD HH:mm"；否则有 deadline → "预定开奖时间：…"。`formatTime` slice(0,16)+replace('T',' ')，与 Spring Boot 默认 ISO LocalDateTime 序列化匹配。
- 备注：已开奖但 drawTime 为空时回退展示"预定开奖时间"（:174 不区分 isDrawn），标签语义略偏差（已开奖却显示"预定"）；数据上 drawLottery 会写 drawTime，该分支几乎不可达，登记 L 级以下展示项。

### 2.3 "已领取"态来源 — 通过

- `isClaimed = myResult?.prizeClaimed === 1`，来源 my-result 接口的本人记录（LotteryServiceImpl :535）；核销成功后 `handleVerify` 同时重拉 winners + 本人 myResult（lottery/index.vue:261），创建者本人兼中奖的少见场景也能即时翻转。

### 2.4 参与按钮禁用链路 — 基本通过（2 处 L 级缺口）

- 链路：`canParticipate = !isDrawn && !isCancelled && !participated`；`participate()` 首行 `if (joining.value || !canParticipate.value) return` 防重入；文案三态（已参与/已开奖/已取消）正确；后端幂等（"已参与过此抽奖"）前端按文案匹配翻转参与态。
- **L-2a**：禁用条件**不含 deadline 已过**。后端 participate 校验截止时间（LotteryServiceImpl :158-160"抽奖已截止"），且 V41 到点自动开奖任务兜底，但在 deadline 已过、定时任务尚未执行的窗口内，前端仍显示"参与抽奖"可点击，点击后收到报错 toast（功能安全，纯体验缺口）。
- **L-2b**：不可参与时点击指针**静默 return**（无 toast、无禁用视觉），用户无反馈。建议给 pointer 加禁用态样式或兜底提示。
- 附注：participate 成功后仅置 `participated=true`，若首次 `myResult` 加载失败为 null，状态条不会因参与成功而出现（兜底分支 :199-202 只在 loadLottery 内生效）；影响极小。

### 2.5 **L-1** contentId 降级防御只做了一半

- `useLoad` 接受 `options?.lotteryId || options?.contentId`；`loadLottery` 中仅 `checkParticipated` 与 `myResult` 挂了 `.catch`，**`lotteryApi.prizes(lotteryId)` 未挂**（:184-189）。若以 contentId 进入（myResult 的 catch 注释明示考虑了该场景），prizes() 同样会失败 → `Promise.all` 整体 reject → 外层 catch 吞掉后**奖品列表/参与态/结果全部为空**，与"结果接口失败不阻断页面其余内容"的防御意图自相矛盾。当前仓内无任何导航以 contentId 进入该页（LotteryWheelBlock 渲染器走 `detailByContent` 后用真实 lotteryId），故为潜伏缺口，建议 prizes() 补 `.catch(() => [])` 并对 Promise.all 各项独立降级。

---

## 3. errand-detail 凭证区块（V40）

### 3.1 上传按钮仅骑手可见 — 通过

- `v-if="isRider && canUploadEvidence"`：`isRider = resolveEvidenceRole(...)==='rider'`（applicantId===当前用户），`canUploadEvidence = rider && (state===2 || state===5)`（evidence.ts:37-38）。状态白名单与后端 `ErrandOrderServiceImpl.uploadEvidence`（:991-1046，type 白名单 → https/≤512 → 本人骑手 → 状态白名单 → CAS 带 state 条件更新）逐条对齐。凭证区块本身 `v-if="canSeeEvidence"` 仅订单双方可见；后端 `maskSensitiveFields` 对非双方将 pickup/deliver URL 置空（ErrandController :104-130 注释与实现核实），双保险。

### 3.2 previewImage URL 来源 — 通过

- `previewEvidence(url)` → `Taro.previewImage({ urls: [url] })`，url 来自 detail 接口的 `pickupPhotoUrl/deliverPhotoUrl`（v-if 非空 + 非空断言），即服务端已按查看者身份裁剪后的合法 https URL，无本地拼接。
- 备注（体验项）：仅预览点击的单张，未聚合取件+送达两张支持左右滑动，属可选优化。

### 3.3 上传中重复点击防护 — 通过（三层）

- handler 首行 `if (uploading.value) return` + 按钮 `:disabled="uploading"`（禁用态有样式）+ `showLoading({ mask: true })`。`uploading` 在选图 success 回调内置位、finally 复位；选图器打开期间原生界面天然阻塞。成功后 `loadDetail()` 重拉详情刷新缩略图。

### 3.4 上传失败回滚 — 通过（前端无脏状态）

- 全程无乐观本地更新：OSS 上传或 uploadEvidence 任一步失败 → hideLoading + 错误 toast（透出后端文案如"订单状态已变更，请刷新后重试"）→ finally 复位 uploading，详情数据未动，无回滚需求。
- 登记运维项：`ossApi.uploadImage` 成功但 `errandApi.uploadEvidence` 失败时，OSS 对象残留（服务端不回收存储）。前端无影响，建议在 KNOWN-ISSUES 运维簿登记或后端补偿清理。

---

## 4. errand-rate 双向评价（role=rider）

### 4.1 入口传参 — 通过

- 详情页：`goRate('rider')` → `/package_errand/pages/errand-rate/index?id={orderId}&role=rider`（state=5 && isRider && !hasRated，errand-detail/index.vue:105,208-209）。
- 我的接取列表：tab=1（"我的接取"）+ orderState===5 显示"评价发布者"，`@tap.stop` 防误触卡片，携带 `role=rider`（my-orders/index.vue:69-74,316-319）。
- 评价页 `useLoad` 白名单解析 role（非法值回退 publisher），role 仅影响文案与标签；**方向鉴权由后端按身份推断**（rateErrand：publisherId→评骑手 / applicantId→评发布者 / 非双方 FORBIDDEN，ErrandOrderServiceImpl:877-891），前端伪造 role 无权限收益，设计正确。标签集：role=rider → 描述相符/沟通愉快/准时/取件顺利（对发布者的标签），与注释一致（常量按"被评方"命名，命名易读反但逻辑正确）。
- 已评价态：加载 ratings 找 `raterId===me` 展示只读卡片，与后端"每人每单仅一条"幂等对齐。

### 4.2 标签切换 — 通过

- `toggleTag` 不可变数组增删，选中态 class 正确；tags 提交前 JSON.stringify、空数组传 undefined；内容 trim 后空传 undefined。

### 4.3 提交后返回刷新 — **M-1（本批唯一 M 级）**

- `submit` 成功 → `setTimeout(navigateBack, 800)`。但 **errand-detail 与 my-orders 均未注册 `useDidShow`**（errand-detail 仅 useLoad/useShareAppMessage/useShareTimeline；my-orders 仅 useLoad/usePullDownRefresh）：
  - 返回详情页后 `ratings` 不重拉 → "评价骑手/评价发布者"按钮（`hasRated` 基于陈旧 ratings）仍显示，评价区块也不展示刚提交的评价；
  - 返回 my-orders 列表同样不刷新（仅下拉刷新可救）。
- 缓解因素：再次点进评价页会命中"您已评价过此订单"只读态，后端亦有幂等兜底，**不产生脏数据，属纯 UI 陈旧**。建议两页补 `useDidShow(() => loadRatings()) / loadDetail()` 与列表重拉，或评价页提交前通过事件/存储标记通知上一页。

---

## 5. 编辑器 TemplateLibraryDialog / useCloudTemplates（V42）

### 5.1 云端模板应用前确认 + 100 块预检 — 通过

- `applyCloudTemplate`（editor.vue）：ElMessageBox.confirm（"将替换当前页面内容"）→ `validateSchemaText(tpl.schema)`（与本地模板/JSON 导入同源 parsePageSchema）→ `checkBlockCapacity(n, true)` → 整页替换 + 清选中 + 关弹窗 + pushHistory。
- 100 块预检为**双层**：`packages/page-renderer-schema/src/validation.ts:5` `MAX_BLOCKS = 100`（parse 阶段 too_many_blocks）+ `usePageEditor.ts:316-325`（replacing=true 时 total=count>100 拦截，提示文案与 addBlock/导入同口径）。与 `applyUserTemplate` 逐行同链路，云端/本地无双标。

### 5.2 保存到云端失败回滚 — 通过

- `saveAsCloudTemplate`（useCloudTemplates.ts:48-86）：本地校验不过不发请求（返回 null）；请求失败 catch → ElMessage 透出后端校验文案 → 返回 null，**仅成功才 `cloudTemplates.unshift`**，无乐观写入、无可回滚状态。spec 有"失败返回 null 且不破坏列表"用例。
- **L-3**：TemplateLibraryDialog 侧 `handleSaveAsCloudTemplate` 在 emit 后**立即清空** cloudName/cloudDescription（TemplateLibraryDialog.vue:268-274），父级保存是异步的——失败（名称重复/超限/schema 非法/网络）后用户输入的名称与描述已丢失需重输。建议改为 await 结果成功后再清空。

### 5.3 本地/云端 tab 切换状态残留 — 通过（2 处低风险登记）

- 各 tab 表单状态独立（templateName / cloudName+cloudDescription / cloudKeyword 互不串扰）；云端 tab `lazy` 首次激活才渲染；editor 侧 `watch(showTemplates)` 仅首次打开拉取（cloudLoaded 守卫）。
- 登记（不构成缺陷）：el-dialog 未设 destroy-on-close，`activeTab/cloudKeyword/cloudTemplates` 跨开关保留——重开弹窗停留在上次 tab、列表保持上次关键词过滤（输入框与列表一致，非错位）；且 cloudLoaded 守卫使二次打开不刷新，他人新增的云端模板需手动"刷新"。体验取舍，可接受。

### 5.4 API 契约 — 通过

- `pageBuilderApi.templates/templateDetail/createTemplate/deleteTemplate` 与 `PageBuilderController`（`/v1/page-builder/templates*`、`/{id}/preview-schema`，后者限流 30/min）路由对齐；`PageBuilderTemplate`（creatorId/isOfficial/schoolId）与对话框 isOfficial=1"官方"tag、isMine"我的"tag（体验性预判，权限后端裁决）渲染一致。previewSchema 为 mini 侧后续预留，本批无消费方，无死链风险。

---

## 6. config 注册一致性

程序化比对 + 磁盘核验（app.config.ts 全量 86 条 vs config/index.ts mini.subPackages 72 条，主包页面仅存在于 app.config.ts，属 Taro 正常分工）：

| 检查项 | 结果 |
|---|---|
| 7 个分包 subPackages 双清单逐条一致 | **一致**（errand 7 / trade 15 / ai 1 / schedule 8 / rating 4 / cross 5 / misc 29） |
| 新增页 activity-verify / errand-rate / rider-apply 双注册 | **均注册**（package_misc / package_errand） |
| 全部注册页在磁盘存在（src/<root>/<page>.vue） | **0 缺失** |
| 物理存在 index.vue 但未注册的孤儿页 | **0 孤儿** |
| 本批新代码 navigateTo 的目标页（add/errand-rate/rider-apply/edu-system） | 均已注册，无断链 |

结论：**无双清单漂移、无孤儿页、无误报**。

---

## 7. spec 真实性抽检（7 个文件全读 + 实跑）

抽检清单（本批新增/修改 spec）：useCloudTemplates.spec.ts（admin，新）、evidence.spec.ts（新）、conflict.spec.ts（新）、schedule/index.spec.ts（改）、add/index.spec.ts（改）、lottery.spec.ts（改）、operation.spec.ts（改）。

**实跑结果：mini 6 个文件 46 用例全绿 + admin 1 个文件 8 用例全绿（本次审查现场执行，非引用提交信息）。**

真实性评定：

- **高保真（组件级真实挂载 + 事件驱动 + 契约断言）**：schedule/index.spec（真实 mount 课表页，分别触发 tap/longpress，断言 showModal 按钮文案由"cancel=删除"变为"confirm=编辑"、navigateTo 带 id、删除后 courseList 重拉次数≥2）；add/index.spec（回填值断言 input element value、编辑排除自身正反例、id 不存在不提交、倒置周次拒绝）；conflict.spec（区间/周次/排除自身含边界 16 周、倒置节次规范化）——用例与实现逐条对应，无同义反复。
- **中保真（纯函数 + mock 契约）**：evidence.spec（角色/可见性/状态白名单 0/1/2/5/7/10 全枚举，与后端 ErrandOrderState 对齐）；useCloudTemplates.spec（校验拦截不发请求、失败不清列表、isMine 未设置 currentActor 恒 false——对应实现真实分支，非恒真断言）。
- **低价值但真实（契约镜像）**：lottery.spec / operation.spec 仅断言 url/method/params 与实现字符串一致（mock request 回显式），属"改 URL 必改测试"的防回归网，无行为覆盖；如实反映 API 层，**无造假**（无永远通过的空 it、无断言被注释、mock 与被测路径一致）。
- 注：schedule/index.spec 中 tap/longpress 在 jsdom 中分别手动 trigger，无法证明微信端"longpress 后抑制 tap"的平台契约（该契约由平台文档保证，见 §1.1），非 spec 缺陷。

---

## 发现汇总

| 编号 | 级别 | 位置 | 摘要 |
|---|---|---|---|
| M-1 | M | package_errand/errand-detail & my-orders | 双向评价提交返回后两页均无 useDidShow 刷新，评价按钮/评价区/列表陈旧（后端幂等兜底，无脏数据） |
| L-1 | L | package_misc/lottery/index.vue:184-189 | contentId 场景防御只做一半：prizes() 未挂 catch，Promise.all 整体失败导致页面全空（当前无 contentId 入口，潜伏） |
| L-2 | L | package_misc/lottery/index.vue:139-154,206-207 | 参与禁用链路不含 deadline 窗口、不可参与时点击静默无反馈（后端校验兜底，纯体验） |
| L-3 | L | admin TemplateLibraryDialog.vue:268-274 | 云端模板保存表单在异步结果前清空，失败后名称/描述丢失需重输 |
| I-1~I-4 | I | lottery 状态条 drawTime 空回退标签 / evidence 预览未聚合双图 / add 编辑多时间段"首行 PUT 余行新增"语义 + 仅回填所点行 / OSS 凭证孤儿对象 | 登记不阻断 |
| P-1~P-2 | 预登记 | schedule 双重 usePullDownRefresh；add picker e.detail.value 字符串风险（`"2"+1`） | 均非本批引入，真机回归建议一并验证 |

**已核实通过的关键链路**：核销码端到端仅本人可见（my-result 自查询 + winners 不回传码 + CAS 核销）；凭证上传四层校验前后端对齐 + 三层防重 + 无乐观状态；云端模板确认→schema→100 块双层预检→整页替换链路与本地模板同源；updateCourse 白名单忽略客户端 schoolId；config 双清单 0 漂移 0 孤儿。

---

统计：专项核查 7/7 完成；发现 M=1、L=3、I=4、预登记=2；后端契约交叉核实 6 处（lottery 核销链 / errand 凭证链 / rateErrand 方向推断 / updateCourse 白名单 / PUT 路由 / MAX_BLOCKS=100）；config 比对 0 差异 0 孤儿；spec 抽检 7 文件（要求 6）实跑 54 用例全绿、0 造假；阻断发布问题 0。

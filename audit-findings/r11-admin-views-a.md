# R11 — 管理后台 views 审查报告（business / content / dashboard / data / error / login）

审查范围：`apps/admin/src/views/{business,content,dashboard,data,error,login}` 下全部 62 个文件（30 个 .vue + 32 个 .spec.ts），逐文件完整阅读；所有字段名/接口语义均已对照 `apps/admin/src/api/{core,modules,types}.ts` 与后端 Controller/Service/Entity（feige-web / feige-service / feige-common）逐一核实。共发现 **28 个真实 bug（P0=0，P1=15，P2=13）**。

---

### BUG-1 [P1] payment.vue 支付列表三个核心字段全部错位，状态恒显示"待支付"
- 文件/行号：`apps/admin/src/views/business/payment.vue:51-91`（列定义）、`:160-167`（exportCsv）、`:82-84`（状态标签）
- 现有代码：
  ```html
  <el-table-column prop="orderNumber" :label="t('订单号')" ... />
  <el-table-column prop="title" :label="t('商品')" ... />
  {{ row.state === 1 ? t('已支付') : t('待支付') }}
  ```
- 问题：后端 `GET /v1/admin/payments`（AdminPaymentController.getPayments）直接返回 `PayRecord` 实体，字段为 `orderNum / payState / amount / payKind ...`，**没有 `orderNumber`、`title`、`state`**（PayState 真实取值 0待支付/1已支付/3退款中/4已退款/5已提现）。因此：订单号列恒为空、商品列恒为空、状态列因 `row.state === undefined !== 1` **对所有已支付/退款订单都显示"待支付"**；导出 CSV 的订单号/状态同样是错值。触发条件：打开支付/财务页即可复现。后果：财务页展示与导出的数据失真，可能误导对账。
- 修复：
  ```html
  <el-table-column prop="orderNum" :label="t('订单号')" ... />
  <!-- 商品列：PayRecord 无 title，改用 orderType/payKind -->
  <el-table-column prop="orderType" :label="t('类型')" ... />
  {{ row.payState === 1 ? t('已支付') : row.payState === 3 ? t('退款中') : row.payState === 4 ? t('已退款') : row.payState === 5 ? t('已提现') : t('待支付') }}
  ```
  exportCsv 中 `row.orderNumber→row.orderNum`、`row.state→row.payState` 同步修改。

### BUG-2 [P1] activity.vue 全部字段名与后端实体不匹配，详情/参与者/取消按钮全部失效
- 文件/行号：`apps/admin/src/views/business/activity.vue:76,88,106`（row.activityId）、`:141-167`（列）、`:187-197`（详情）、`:204-212`（参与者）
- 现有代码：
  ```ts
  const res = await activityApi.detail(row.activityId)      // row.activityId === undefined
  await activityApi.getParticipants(row.activityId, {...})
  const targetRow = tableData.value.find(r => r.activityId === activityId)
  ```
- 问题：`GET /v1/activity/admin/list`（ActivityController.getAdminActivityList → toCompatPage）返回的是 `SignUpActivity` 原始实体：主键字段是 **`id`**（不是 `activityId`），其余字段为 `title / ownerId / currentCount / quota / deadline / createTime`，**不存在** `activityId / activityName / ownerName / joinNum / maxNum / startTime / endTime / location / activityDesc`。参与者接口返回 `SignUpInfoVO`：字段为 `name / maskedPhone / state / createTime`，**不存在** `phone / signupTime / checkInState`。后果：
  1. 三个按钮全部请求 `/v1/activity/undefined` 或 `DELETE /v1/operation/signup/undefined` → 详情/参与者永远走 catch 兜底、**"取消活动"永远失败**（后端 NOT_FOUND）；
  2. 表格/详情弹窗大部分列恒空（报名人数、人数上限、开始/结束时间、地点全空）；
  3. 参与者弹窗手机号、报名时间恒空，签到状态恒"未签到"；
  4. 另外 `activityApi.cancel` 实际映射为 `DELETE /v1/operation/signup/{id}`（删除接口），"取消"语义实为**删除活动**，即使修复 activityId 也会造成数据被删而非置为已取消。
- 修复：列表/操作全部改用 `row.id`；列绑定改为 `title / ownerId / currentCount / quota / deadline / createTime`；参与者列改为 `name / maskedPhone / createTime / state`；"取消"需求应新增后端 `PUT /v1/activity/{id}/cancel`（置 state=2），不要复用删除接口。

### BUG-3 [P1] signup.vue 列表永远为空（Page.records vs list）+ 翻页失效 + 报名名单永远为空 + 创建字段被后端丢弃
- 文件/行号：`apps/admin/src/views/business/signup.vue:300`（list 取值）、`:297`（pageNum）、`:69-88`（列）、`:352`（viewSignups）、`:326-336`（handleCreate）
- 现有代码：
  ```ts
  tableData.value = Array.isArray(res?.list) ? res.list : (Array.isArray(res) ? res : [])
  // loadData 参数: pageNum: page.value
  signupList.value = res.signups || res.signupList || []
  ```
- 问题（4 个独立缺陷，同一页面）：
  1. `GET /v1/operation/signup/list` 返回 MyBatis-Plus 原生 `Page`（序列化为 `records/total/size/current`，**没有 `list`**；项目专门写的 CompatPage 只用于 ActivityController）。`res.list` 恒 undefined → `tableData` 恒 `[]`，**报名活动管理页永远显示"暂无报名活动"**；
  2. 翻页参数名错误：后端 `@RequestParam(defaultValue="1") int page`，前端发 `pageNum` 被忽略，即使修复 1，**点第 2 页仍返回第 1 页数据**；
  3. 表格列 `signupCount/ownerName/startTime/endTime` 在 SignUpActivity 实体中不存在（应为 `currentCount/ownerId/deadline`），恒空；`viewSignups` 读取的 `res.signups/res.signupList` 在 `signupDetail`（返回活动实体本身）中也不存在 → **报名名单弹窗永远为空**；
  4. `handleCreate` 提交的 `startTime/endTime/location/maxCount` 均不在后端 `ActivityCreateDTO`（title/content/image/kind/alumniOnly/link/deposit/quota/deadline）中，被 Jackson 静默丢弃 → 创建的活动**没有名额上限（quota）与截止时间（deadline）、没有地点**，且 UI 谎称已保存。
- 修复：
  ```ts
  const data = (res?.list ?? res?.records ?? []) as TableRecord[]
  tableData.value = data
  total.value = res?.total || data.length
  // 参数改 page: page.value
  // 列改 currentCount/ownerId/deadline；报名名单需后端在 signupDetail 返回 signups 列表或新增 /signups 分页接口
  // handleCreate 改传 quota: form.maxCount, deadline: form.dateRange?.[0]
  ```

### BUG-4 [P1] clock-in.vue 查询条件与数据源双重错误，页面永远为空；"结束"实为删除
- 文件/行号：`apps/admin/src/views/business/clock-in.vue:63`（kind:98 + pageNum + list 取值）、`:77`（handleEnd）、`:54`（stateText）
- 现有代码：
  ```ts
  const res = await operationApi.signupList({ kind: 98, pageNum: page.value, pageSize: pageSize.value })
  tableData.value = (res as TableRecord)?.list || (Array.isArray(res) ? res : [])
  await operationApi.signupDelete(activityId)   // “结束”按钮
  ```
- 问题：
  1. 与 BUG-3 相同，返回的是原生 `Page`（`records`），`res.list` 恒 undefined → **打卡管理页永远为空**；
  2. `kind: 98` 不存在：sign_up_activity 的 kind 取值为 0=报名/1=打卡/99=公告（activity.vue 自己的映射、signup.vue 0/99 选项可证），**没有任何记录 kind=98**；真实打卡活动是独立表 `bbs_clock_in_activity`（ClockInActivity），对应接口为 `clockInApi.getList → GET /v1/clock-in/activity/list`，本页完全没有使用；
  3. `pageNum` 参数名错误（后端读 `page`），翻页失效；
  4. "结束"按钮调用 `signupDelete`（DELETE /v1/operation/signup/{id}，removeById 逻辑删除）——即使数据出现，点击"结束"会**删除活动而非结束**；
  5. `stateText`（0进行中/1已结束/2已取消）与 ClockInActivity 状态（0未开始/1进行中/2已结束）不符。
- 修复：改用 `clockInApi.getList({ page, pageSize })`（PageResult 有 list/total），字段对齐 `activityName/schoolId/state(0/1/2)`；"结束"改用 `clockInApi.update(id, { state: 2 })`；状态文案改 0未开始/1进行中/2已结束。

### BUG-5 [P1] ad-manage.vue 提交/展示字段与 AdvDTO/Advertisement 全面错位，保存丢字段、启停开关无效
- 文件/行号：`apps/admin/src/views/business/ad-manage.vue:18-55`（列）、`:141-150`（form）、`:218-250`（handleSave payload）、`:244-255`（handleToggleState）
- 现有代码：
  ```ts
  const payload = { title, imageUrl, linkUrl, showPosition, sort, startTime, endTime, state, schoolId }
  await advertisementApi.update(String(row.id), { ...row, state: row.state === 1 ? 0 : 1 })
  ```
- 问题：后端 `POST/PUT /v1/admin/adv` 接收 `AdvDTO`（kind/showPosition/imageUrls/title/content/schoolId/advOrder/isShow/advState），实体 `Advertisement` 字段为 `imageUrls / advOrder / advState / isShow`，**没有 imageUrl/linkUrl/sort/state/startTime/endTime**（linkUrl、起止时间连实体都没有）。后果：
  1. 新增/编辑只保存 title/showPosition/schoolId，图片、排序、状态、时间**全部静默丢弃**；
  2. 表格 `广告图片(row.imageUrl)/跳转链接(row.linkUrl)/排序(row.sort)` 恒空，`row.state===1` 恒 false → **所有广告恒显示"禁用"**；
  3. "启用/禁用"按钮提交的 `state` 被 DTO 丢弃 → 切换后提示"操作成功"但 `advState/isShow` 毫无变化。
- 修复：payload 改为 `{ title, imageUrls: form.imageUrl, showPosition, advOrder: form.sort, advState: form.state, isShow: form.state, schoolId }`；列绑定 `imageUrls/advOrder/advState`；时间范围列如需保留须后端补字段；切换用 `advState`（或 `isShow`）。

### BUG-6 [P1] task-order.vue 状态映射错误（已完成显示"已取消"）且完成/取消调用用户端接口，管理员恒 403
- 文件/行号：`apps/admin/src/views/business/task-order.vue:121-122`（映射）、`:133-153`（handleFinish/handleCancel）
- 现有代码：
  ```ts
  const stateText = (s) => ({ 0: '待接单', 1: '进行中', 2: '已完成', 3: '已取消' }[s] || '未知')
  await taskOrderApi.finish(orderId)   // POST /v1/task-order/{id}/finish
  ```
- 问题：后端 `TaskOrderState` 为 0=待接单(PENDING)、1=已接取(APPLIED)、3=已完成(FINISHED)、10=已取消(CANCELLED)。前端把 2 当"已完成"（实际不存在该状态）、**把 3（已完成）显示为"已取消"danger 红标**、10（已取消）显示"未知"。且 `finish/cancel` 是用户端接口，后端 `TaskOrderServiceImpl.finishOrder/cancelOrder` 强制校验 `order.publisherId == JWT userId` → **管理员点击"完成/取消"恒返回 403"无权操作他人订单"**，功能完全不可用。
- 修复：映射改 `{0:'待接单',1:'进行中',3:'已完成',10:'已取消'}`、tag `{0:'info',1:'success',3:'warning',10:'danger'}`、按钮条件 `state===1`（完成）/`state===0||state===1`（取消）；操作应走新的管理端接口（如 `PUT /v1/admin/task-order/{id}/state`），或在后端为这两端点放行 ROLE_ADMIN。

### BUG-7 [P1] party.vue 管理员"关闭组局"恒 403（后端仅允许创建者本人操作）
- 文件/行号：`apps/admin/src/views/business/party.vue:166`
- 现有代码：`await partyApi.updateStatus(id, 1)   // PUT /v1/party/{id}/status`
- 问题：后端 `PartyServiceImpl.updatePartyStatus(partyId, status, operatorId)` 校验 `party.getUserId() == operatorId`（组局创建者），否则抛 403"无权修改此组局状态"。管理员 JWT 的 userId 不是组局创建者 → **"关闭"按钮对所有用户创建的组局必定失败**（提示"操作失败"）。另后端注释明确 status=2 为"已结束"（与 autoEndExpiredParties 一致），前端传 1 并映射 1=已结束 也有语义偏差。
- 修复：管理端关闭应走专用管理接口（如 `PUT /v1/admin/party/{id}/status`，服务端跳过创建者校验），或后端为该端点增加 `SecurityUtils.isAdmin()` 放行；status 值与 Party 状态定义对齐后传参。

### BUG-8 [P1] reward.vue 管理员"完成悬赏"恒 403（调用了悬赏发布者的用户端接口）
- 文件/行号：`apps/admin/src/views/business/reward.vue:80`
- 现有代码：`await rewardApi.finish(rewardId)   // POST /v1/reward/{rewardId}/finish`
- 问题：`POST /v1/reward/{id}/finish` 是用户端接口，`RewardServiceImpl.finishReward` 校验 `reward.getUserId() == userId`（悬赏发布者），否则 403"无权操作"。管理员几乎从不悬赏发布者 → **"完成"按钮必定失败**。管理端 AdminRewardController 实际提供的是 `PUT /v1/admin/reward/{id}/audit`（state 审核）与 `/{id}/cancel`，前端 API 层根本没封装 audit。
- 修复：在 `api/modules.ts` 的 rewardApi 增加 `adminAudit: (id, state) => PUT /v1/admin/reward/${id}/audit`，reward.vue 改用之；或后端为 finish 增加 admin 放行。

### BUG-9 [P1] score.vue 数据被限定为管理员本人 + 列字段大面积错位
- 文件/行号：`apps/admin/src/views/business/score.vue:57`（接口）、`:8-20`（列）
- 现有代码：
  ```ts
  const res = await scoreApi.records({ page: page.value, pageSize: pageSize.value })  // GET /v1/score/records
  ```
- 问题：`GET /v1/score/records`（ScoreRecordController）按 **JWT 当前用户** 过滤：`scoreRecordService.pageScoreRecords(page, pageSize, userId)`。管理员打开页面只会看到**管理员账号自己的积分流水**（通常为空），永远无法管理全量积分。此外返回的 `ScoreRecord` 字段为 `actionType / changeNum / newScore`，前端列绑定的 `changeType / score / balance / description / nickName` 均不存在 → 变动类型标签 `row.changeType >= 0` 恒 false，**所有记录恒显示"消耗"danger**，积分变动/当前积分/描述/昵称列恒空。
- 修复：后端提供管理端积分流水接口（带 userId 筛选、支持全量分页）；前端列改绑 `actionType / changeNum / newScore`，增加/消耗用 `changeNum >= 0` 判断。

### BUG-10 [P1] invite-lottery.vue 数据源错误，参与人数/中奖人数恒 0、表格恒空
- 文件/行号：`apps/admin/src/views/business/invite-lottery.vue:73-81`、`:12-17`
- 现有代码：
  ```ts
  const info = await socialFeatureApi.inviteCodeInfo()   // GET /v1/social/invite-code/info
  const participants = (info?.participants || info?.list || []) as TableRecord[]
  ```
- 问题：`/v1/social/invite-code/info` 是**用户端**接口（SocialFeatureController.inviteLotteryGetInfo），按当前 JWT 用户返回 `{ hasLottery, lottery, participant }` —— `participant` 是管理员自己那一条参与记录，**没有 `participants`/`list` 数组，也没有顶层 `participantCount/winnerCount/state`**。因此活动状态恒显示"已结束"、参与/中奖人数恒 0、参与记录表格恒空；分页、handleFilter 全部空转。后端不存在邀请码抽奖的管理端名单接口。
- 修复：后端新增管理端接口（如 `GET /v1/admin/invite-code/list`，按 lotteryId 分页返回全部参与者及中奖标记）；前端在此前不应把用户级 info 当作全量数据源展示。

### BUG-11 [P1] dashboard/index.vue contentState 2/3 状态文案与颜色完全颠倒
- 文件/行号：`apps/admin/src/views/dashboard/index.vue:305-306`
- 现有代码：
  ```ts
  const stateTagType = (state) => ({ 0: 'success', 1: 'warning', 2: 'danger', 3: 'info' }[state] || 'info')
  const stateText = (state) => ({ 0: stateNormal, 1: stateFolded, 2: stateOffline, 3: statePending }[state] || ...)
  ```
- 问题：后端 `ContentState` 枚举为 0=正常、1=折叠、**2=待审核(PENDING_REVIEW)、3=已下架(TAKEN_DOWN)**（content/index.vue:129 注释与 AdminContentController 校验均可证；zh-CN.json `stateOffline:"下架"`、`statePending:"待审"`）。仪表盘"最新帖子"表把待审核帖显示为红色"下架"、把已下架帖显示为灰色"待审核"，运营一眼即被误导。同文件其余视图（content/index.vue、review.vue）映射是对的，仅此处颠倒。
- 修复：
  ```ts
  const stateTagType = (state) => ({ 0: 'success', 1: 'warning', 2: 'warning', 3: 'danger' }[state] || 'info')
  const stateText = (state) => ({ 0: stateNormal, 1: stateFolded, 2: statePending, 3: stateOffline }[state] || stateUnknown)
  ```

### BUG-12 [P1] wallet.vue 收入/支出判断错误：所有钱包流水恒显示"收入"，支出筛选永远为空
- 文件/行号：`apps/admin/src/views/business/wallet.vue:34-37`（标签）、`:89-96`（isIncome）
- 现有代码：
  ```ts
  const isIncome = (changeType) => {
    if (typeof changeType === 'number') return changeType >= 0   // 1/2/3/4 全部 >= 0 → 全是收入
    ...
  }
  ```
- 问题：`GET /v1/wallet/records` 返回 `RiderBalanceRecord`，后端写死的 changeType：**1=接单收入、2=提现、3=退款扣除、4=管理员调整**（WalletServiceImpl:99/211/412，rider.vue:195 自己的映射也如此）。`changeType >= 0` 对 1/2/3/4 全部为 true → 每条流水都打绿色"收入"标签，"支出"筛选（`searchChangeType==='expense'` 时取 `!income`）**结果永远为空**。提现/退款扣款被展示为收入，金额方向完全失真。
- 修复：
  ```ts
  if (typeof changeType === 'number') return changeType === 1   // 1=收入；2/3=支出；4=调整按业务另议
  ```
  或与 rider.vue 统一抽成共享映射常量。

### BUG-13 [P1] secondhand.vue 删除商品传 status=4，后端仅允许 0-3，删除功能恒失败
- 文件/行号：`apps/admin/src/views/business/secondhand.vue:244`
- 现有代码：`await secondhandApi.updateStatus(orderId, 4) // 状态4=已删除`
- 问题：`PUT /v1/admin/secondhand/{id}/status` 后端校验 `if (status < 0 || status > 3) throw BusinessException("无效状态码: 4")`（AdminSecondhandController.updateStatus）。**"删除"按钮每次点击都必然 400**，仅提示"删除失败"，功能从未可用。
- 修复：与后端对齐——要么后端扩展 status=4（逻辑删除），要么前端改调真正的删除接口（如新增 `DELETE /v1/admin/secondhand/{id}`）；在补齐前移除该按钮，避免假功能。

### BUG-14 [P1] rating.vue 硬编码 schoolId:0 与 JWT 校验冲突，学校管理员打开页面恒 403
- 文件/行号：`apps/admin/src/views/business/rating.vue:32`（objectList）、`:51`（categoryList）
- 现有代码：
  ```ts
  const res = await ratingApi.objectList({ schoolId: 0, ... })
  const res = await ratingApi.categoryList(0)
  ```
- 问题：RatingController 对 `category/list` 与 `object/list` 均有租户校验：`if (jwtSchoolId != null && schoolId != null && schoolId != toSchoolId(jwtSchoolId)) throw 403 "无权访问其他学校的数据"`。管理员登录时 JWT 写入 `schoolId = user.schoolId ?? 0`（AuthController.generateAndReturnTokens）。凡 schoolId>0 的学校管理员，前端传 0 ≠ JWT 1 → **分类与列表两个请求全部 403**，页面只报"加载失败"，功能完全不可用；仅平台超管（schoolId=0）能正常使用。
- 修复：`api/core.ts` 已有 `getCurrentSchoolId()`，改为：
  ```ts
  import { getCurrentSchoolId } from '@/api'
  ratingApi.objectList({ schoolId: getCurrentSchoolId(), ... })
  ratingApi.categoryList(getCurrentSchoolId())
  ```

### BUG-15 [P1] errand.vue 订单状态文案与后端 ErrandOrderState 完全错位
- 文件/行号：`apps/admin/src/views/business/errand.vue:128`
- 现有代码：
  ```ts
  const orderStateText = (s) => ({ 0:'待接单', 1:'已接单', 2:'进行中', 3:'已完成', 4:'已取消', 5:'申诉中' }[s] || '未知')
  ```
- 问题：后端枚举 `ErrandOrderState`：0=待支付、1=已支付、2=已接单、5=已完成、7=申诉中、10=已取消、99=异常（AdminErrandController 白名单即按此）。前端映射导致：**已完成订单(5)显示"申诉中"、已取消订单(10)显示"未知"、已支付(1)显示"已接单"、已接单(2)显示"进行中"、待支付(0)显示"待接单"**。跑腿订单状态在管理端全面失真，影响客服/风控判断。
- 修复：
  ```ts
  const orderStateText = (s) => ({ 0:'待支付', 1:'已支付', 2:'已接单', 5:'已完成', 7:'申诉中', 10:'已取消', 99:'异常' }[s] || '未知')
  ```

### BUG-16 [P2] errand.vue 关键词搜索不重置页码
- 文件/行号：`apps/admin/src/views/business/errand.vue:5-19`（搜索框）、`:129-136`（loadData）
- 现有代码：`@keyup.enter="loadData"` / `@click="loadData"`（无 page 重置）
- 问题：停在例如第 5 页时输入关键词搜索，会请求新关键词的第 5 页（多数关键词结果不足 5 页）→ 列表为空但 total 显示有数据，用户误以为搜索不到。触发条件：先翻页后搜索。后果：搜索结果错位/误判为空。
- 修复：新增 `handleSearch = () => { page.value = 1; loadData() }` 并绑定到 enter/clear/搜索按钮。

### BUG-17 [P2] secondhand.vue 状态筛选/关键词搜索不重置页码；仲裁列表参数名错误
- 文件/行号：`apps/admin/src/views/business/secondhand.vue:17`（`@change="loadData"`）、`:24`（keyup.enter）、`:273`（getArbitrationList 参数）
- 现有代码：
  ```ts
  const res = await secondhandApi.getArbitrationList({ page: arbPage.value, pageSize: arbPageSize.value })
  ```
- 问题：商品列表在非第 1 页切换筛选/搜索时请求新条件的旧页码，结果错位或为空。仲裁接口后端读 `@RequestParam size`（AdminSecondhandController.arbitrationList），传 `pageSize` 被忽略（当前恰好默认值同为 10 才未暴露，一旦前端改 arbPageSize 即错页）。商品列表接口注释已自证该坑（list 用 `size`），仲裁漏改。
- 修复：筛选/搜索统一 `page.value = 1` 后再 loadData；仲裁调用改传 `{ page, size: arbPageSize.value }`。

### BUG-18 [P2] course.vue 分页控件纯装饰：数据不分片、页码/条数变化无任何效果
- 文件/行号：`apps/admin/src/views/business/course.vue:17`（handleFilter 不 loadData）、`:111-112`（查询按钮）、`:150-157`（分页）
- 现有代码：
  ```ts
  const handleFilter = () => { page.value = 1 }        // 不触发 loadData
  <el-pagination v-model:current-page="page" :total="filteredData.length" ... />  // 无 current-change/size-change 处理
  ```
- 问题：loadData 固定 `{ page: 1, pageSize: 100 }` 一次拉 100 条，`filteredData` 全量渲染，分页器只改 `page` 变量但表格数据从不切片、也没有 @current-change/@size-change 处理 → **点页码/改条数毫无反应**；课程超过 100 门时后 100 条永远不可见；"查询"按钮只把页码归 1，不重新请求服务端。
- 修复：`filteredData` 增加 slice(start, start+pageSize) 真分页；或改为服务端分页（page/pageSize 传后端并监听 current-change/size-change 调 loadData）；查询按钮绑定 `page=1; loadData()`。

### BUG-19 [P2] comments.vue 下架/恢复/删除操作无错误处理：失败静默、未处理 Promise 拒绝
- 文件/行号：`apps/admin/src/views/content/comments.vue:112-123`
- 现有代码：
  ```ts
  const handleUpdateState = async (row, state) => {
    await adminApi.updateCommentState(row.commentId, state)   // 无 try/catch
    ElMessage.success(t('操作成功')); crudRef.value?.refresh()
  }
  ```
- 问题：接口失败时异常向上抛成 unhandledrejection（作为事件处理器调用），用户看不到任何错误提示，误以为下架/删除成功但列表未变化。删除虽有确认框但同样无 catch。
- 修复：包一层 `try { ... } catch { ElMessage.error(t('操作失败')) }`。

### BUG-20 [P2] content/index.vue 置顶/加精无错误处理
- 文件/行号：`apps/admin/src/views/content/index.vue:176-189`
- 现有代码：`await adminApi.toggleTop(row.contentId, isTop); ElMessage.success(...)`（无 try/catch）
- 问题：与 BUG-19 同类——toggleTop/toggleSpecial 失败（如后端限流、鉴权失败）时静默无提示且产生 unhandledrejection。同文件 handleFold/handleState 已有完整 try/catch，仅这两个遗漏。
- 修复：补 try/catch 并 `ElMessage.error(t('操作失败'))`。

### BUG-21 [P2] rider.vue handleBan 空 catch 吞掉接口异常，封禁/解封失败无任何提示
- 文件/行号：`apps/admin/src/views/business/rider.vue:288-296`
- 现有代码：
  ```ts
  await riderApi.toggleBan(row.id)
  ElMessage.success(t('操作成功')); loadData()
  } catch { // 用户取消封禁/解封操作，静默处理
  }
  ```
- 问题：catch 本意是吞掉 ElMessageBox 的 'cancel'，但**同时吞掉了 toggleBan 的真实失败**（网络/权限/后端校验），管理员点"封禁"后即使失败也只看到弹窗消失，无成功也无失败提示，且列表不会变化，极易误判封禁成功——对风控操作是危险的。
- 修复：
  ```ts
  } catch (e) { if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('操作失败')) }
  ```

### BUG-22 [P2] login/index.vue 回车键绕过 loading 防重复提交，可并发发起多次登录
- 文件/行号：`apps/admin/src/views/login/index.vue:26`、`:95-112`
- 现有代码：
  ```html
  <el-form ... @keyup.enter="handleLogin">
  <el-button ... :loading="loading" :disabled="!keyLoaded" @click="handleLogin">
  ```
- 问题：按钮用 `:loading` 防重复点击，但表单的 `@keyup.enter` 直接调用 handleLogin，函数体内没有 `if (loading.value) return` 守卫 → 登录请求进行中再按回车会**并发提交第二次登录请求**（后端有登录限流时还可能触发 429 把第一次请求的提示顶掉）。
- 修复：handleLogin 开头加 `if (loading.value) return`。

### BUG-23 [P2] reports.vue / review.vue 确认框 i18n 键不存在，占位符按字面显示
- 文件/行号：`apps/admin/src/views/content/reports.vue:52`、`apps/admin/src/views/content/review.vue:108,120`
- 现有代码：
  ```ts
  ElMessageBox.confirm(t('确定要{action}此举报吗？', { action }), ...)
  ElMessageBox.confirm(t('确定通过帖子「{title}」的审核吗？', { title: ... }), ...)
  ```
- 问题：项目 i18n（vue-i18n Composer，@feige/i18n createI18n）中不存在以整句中文为键、含 `{param}` 的消息（语言包使用结构化键如 `admin.reviewPassConfirm`）。键缺失时 vue-i18n 原样返回键字符串且**不做插值** → 弹窗实际显示 `确定要{action}此举报吗？`、`确定通过帖子「{title}」的审核吗？`，带原始花括号占位符。功能性可继续，但文案明显破损且 review.vue 精心传入的 escapeHtml(title) 根本不会被展示。
- 修复：改用语言包已有键：`t('admin.reviewPassConfirm', { title })`（zh-CN.json:89 已含该键），reports.vue 在 admin 命名空间补一条 `reportHandleConfirm: '确定要{action}此举报吗？'` 并引用；或在语言包中补齐这两个整句键。

### BUG-24 [P2] ai.vue 表格绑定错误数据源：所列字段在 User 实体中不存在，整表空白且语义误导
- 文件/行号：`apps/admin/src/views/business/ai.vue:34-41`（列）、`:84-86`（数据源）
- 现有代码：
  ```ts
  // AI Token 统计接口返回汇总数据，列表暂用 admin users 接口展示
  const usersRes = await adminApi.getUsers({ page, pageSize })
  ```
- 问题：`GET /v1/admin/users` 返回 `User` 实体（userId/nickName/scores/userState...）。表格列 `nickname`（User 实际是 `nickName`，大小写不符恒空）、`totalTokens/usedTokens/remainingTokens/callCount`（User 无这些字段，恒空）→ **AI 管理页表格是全空列的用户列表**，却顶着"总额/已用/剩余/调用次数"表头，管理员会误以为系统无 AI 使用数据。
- 修复：后端提供 AI Token 按用户统计接口（如 `/v1/admin/ai-token/usage?page=`），前端对齐字段；短期应把错误表头移除，仅保留汇总卡片。

### BUG-25 [P2] seven-day.vue 用邀请码抽奖接口冒充七日情侣数据，列字段均无来源
- 文件/行号：`apps/admin/src/views/business/seven-day.vue:60-66`、`:31-41`
- 现有代码：
  ```ts
  const info = await socialFeatureApi.inviteCodeInfo()
  tableData.value = (info?.participants || info?.list || []) as TableRecord[]
  // 列: row.gender / education / likeNum / likedNum
  ```
- 问题：页面自认"后端管理端接口待补充"，但当前实现把邀请码抽奖的用户级 info 当数据源（无 participants），批次号/心动配对数等也取自无关接口；且性别列读取 `row.gender`，后端报名参数/用户字段为 `sex`（socialFeatureApi.sevenDaySignup 参数名即 sex），即使将来接通也拿不到 gender。所有列恒空、性别恒"女"（undefined !== 1）。
- 修复：等待后端管理端接口时，页面应明确禁用/隐藏数据区，或改调 `sevenDayInfo(batchNum)` 并对齐 `sex` 字段，避免展示全空的假表。

### BUG-26 [P2] lottery.vue 查看奖项弹窗"中奖者/中奖时间"列字段不存在，恒为空
- 文件/行号：`apps/admin/src/views/business/lottery.vue:37-40`
- 现有代码：
  ```html
  <el-table-column prop="winnerName" :label="t('中奖者')" />
  <el-table-column prop="winTime" :label="t('中奖时间')" />
  ```
- 问题：`GET /v1/lottery/prizes` 返回 `LotteryPrize` 实体列表（prizeId/prizeName/prizeLevel/winnerCount/currentWinnerCount/...），**没有 winnerName/winTime** → 弹窗只有奖项名列有值。中奖者明细需 lotteryService 的中奖记录数据，当前接口根本不含。
- 修复：改列绑定 `prizeName/currentWinnerCount/winnerCount`（奖项维度），或后端提供含中奖人昵称与开奖时间的 draw 记录接口后再展示这两列。

### BUG-27 [P2] 多页面"作者/昵称"列绑定 nickName，但对应实体均无该字段，列恒为空
- 文件/行号：
  - `apps/admin/src/views/content/index.vue:14-18`（作者列，Content 无 nickName）
  - `apps/admin/src/views/dashboard/index.vue:110-115`（最新帖子"作者"列）
  - `apps/admin/src/views/content/review.vue:18-22`（发布者列）
  - `apps/admin/src/views/business/wallet.vue:30-31`（昵称列，RiderBalanceRecord 无 nickName）
  - `apps/admin/src/views/business/score.vue:8-9`（昵称列，ScoreRecord 无 nickName）
- 现有代码：`<el-table-column prop="nickName" :label="t('作者')" ... />`
- 问题：`Content`、`ScoreRecord`、`RiderBalanceRecord` 实体均无 `nickName` 字段（Content 只有 userId；昵称需关联 User 表），接口返回的行不含该键 → 上述列全部渲染空白。审核/风控场景看不到发帖人，只能看到裸 userId 缺失，管理效率受损。
- 修复：要么后端列表接口 join 返回 `nickName`（如 ContentServiceImpl.pageContents 填充 transient 字段），要么前端列改显示 `userId` 作为兜底：`{{ row.nickName || row.userId }}`。

### BUG-28 [P2] 各列表页 loadData 无请求序号守卫，快速切换页码/筛选时慢响应会覆盖新响应
- 文件/行号（代表性）：`apps/admin/src/views/business/activity.vue:55-72`、`apps/admin/src/views/business/secondhand.vue:208-217`、`apps/admin/src/views/business/payment.vue:128-152`、`apps/admin/src/views/business/rider.vue:261-277`、`apps/admin/src/views/data/analysis.vue:134-148` 等全部列表页
- 现有代码（模式）：
  ```ts
  const loadData = async () => {
    loading.value = true
    const res = await xxxApi.list({ page: page.value, ... })
    tableData.value = res.list          // 无任何竞态防护
    loading.value = false
  }
  ```
- 问题：core.ts 的 GET 请求带 15 秒超时与失败重试（指数退避），先发请求后到完全可能（例如第 2 页请求超时重试、期间用户已切到第 3 页）→ 迟到的旧响应把 `tableData/total` 覆盖成与当前页码不一致的数据，且 loading 会被提前结束的请求复位。整个 views 目录中只有 `content/sensitive-words.vue:233-257` 实现了 `requestSeq` 守卫，其余页面均缺失。
- 修复：统一抽成 composable（如 `usePagedList`），内部用 `const seq = ++requestSeq; ... if (seq !== requestSeq) return` 模式（照抄 sensitive-words.vue），或用 AbortController 取消旧请求。

---

## 已覆盖文件清单

business/（27 个）：
activity.vue、ad-manage.vue、ai.vue、block.vue、clock-in.vue、course.vue、errand.vue、exam.vue、infocard.vue、invite-lottery.vue、lottery.vue、party.vue、payment.vue、rating.vue、reward.vue、rider.vue、score.vue、secondhand.vue、seven-day.vue、signup.vue、task-order.vue、vip.vue、wallet.vue、activity-views.spec.ts、ai-coverage.spec.ts、block-coverage.spec.ts、business-interactions.spec.ts、business-views.spec.ts、clock-in-views.spec.ts、lottery-views.spec.ts、party-views.spec.ts、rating-views.spec.ts、reward-views.spec.ts、rider-coverage.spec.ts、secondhand-views.spec.ts、signup-views.spec.ts、task-order-views.spec.ts、wallet-coverage.spec.ts

content/（10 个）：
comments.vue、hot-posts.vue、index.vue、plates.vue、reports.vue、review.vue、sensitive-words.vue、content-views.spec.ts、content-index-coverage.spec.ts、hot-posts.spec.ts、plates-views.spec.ts、reports-views.spec.ts、review-views.spec.ts

dashboard/（2 个）：index.vue、index.spec.ts

data/（4 个）：analysis.vue、monitor.vue、data-views.spec.ts、monitor-views.spec.ts

error/（1 个）：404.vue

login/（3 个）：index.vue、login-views.spec.ts、login-error-views.spec.ts

（共 62 个文件全部逐行读完；交叉核对的后端/共享代码：api/core.ts、api/modules.ts、api/types.ts、stores/auth.ts、@feige/i18n、AdminPaymentController、AdminContentController、AdminCommentController、AdminUserController、AdminErrandController、AdminSecondhandController、AdminAdvertisementController、AdminLotteryController、AdminRewardController、AdminVipController、AdminExamineController、AdminBlockController、AdminDashboardController、AdminMonitorController、ActivityController、OperationController、ClockInController、TaskOrderController(+Impl)、PartyServiceImpl、RewardServiceImpl、RatingController、InformController(+Impl)、WalletController(+Impl)、ScoreRecordController、SocialFeatureController(+Impl)、ErrandOrderState、TaskOrderState、ContentState、PayState、PayRecord、SignUpActivity、ActivityCreateDTO、ClockInActivity、LotteryActivity、LotteryPrize、RatingObject、RiderBalanceRecord、ScoreRecord、Content、Comment、User、School、PageResult、application.yml(Jackson)、JwtAuthenticationFilter、AuthController(admin login)。）

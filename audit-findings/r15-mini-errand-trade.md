# R15 小程序审查报告 — package_errand / package_trade（只读审查）

审查范围：`apps/mini-program/src/package_errand/` 与 `apps/mini-program/src/package_trade/` 全部 .vue/.ts 文件，对照后端 `ErrandController/ErrandOrderServiceImpl/ErrandOrderState`、`WalletController/RiderBalanceRecord/ErrandRider`、`SecondhandController/SecondhandServiceImpl/Secondhand`、`PartyController/PartyServiceImpl/Party/PartyJoin/PartyCreateDTO`、`PaymentController/PayState/PaymentResult` 及 `services/api/{core,errand,secondhand,party,payment,wallet,score,oss}.ts`。

结论：**P0 = 0，P1 = 7，P2 = 11，共 18 条**。所有条目均已对照后端实现自证（后端代码片段见各条"佐证"）。

---

### BUG-1 [P1] 跑腿模块前后端字段错位：前端读 `orderId`，后端 JSON 输出 `id`，详情页/订单操作全链路失效
- 文件：
  - `apps/mini-program/src/package_errand/pages/errand-list/index.vue:5,31-39`
  - `apps/mini-program/src/package_errand/pages/my-orders/index.vue:22,120-132,279-284`
  - `apps/mini-program/src/package_errand/pages/errand-detail/index.vue:37`
- 现有代码：
  ```html
  <view v-for="item in list" :key="item.orderId" ... @tap="goDetail(item.orderId)">
  ```
  ```ts
  interface ErrandListItem { orderId: string; ... }   // 全部页面用 orderId
  const updateOrderState = (orderId: string, state: number) => {
    const idx = orders.value.findIndex((o) => o.orderId === orderId)
  ```
- 问题（机制+触发+后果）：后端 `ErrandOrder` 实体主键为 `private String id`（`@TableId(value="id")`，Lombok @Data 序列化为 `"id"`），`ErrandController /list、/my` 直接返回实体分页。前端所有列表项读取 `item.orderId` 恒为 `undefined`：v-for key 全部重复；点卡片跳转 `/package_errand/pages/errand-detail/index?id=undefined` → 详情接口 `GET /v1/errand/undefined` → 后端 getById 为 null 抛 `ERRAND_NOT_FOUND` → 页面恒显示"订单不存在或已被删除"；`handleCancel(item.orderId)`/`handleFinish(item.orderId)` 会请求 `/v1/errand/undefined/cancel` 等必然 404。跑腿"列表→详情/订单操作"整条链路不可用。
- 佐证：`server/feige-service/.../errand/entity/ErrandOrder.java:20-21`（`id` 字段）；`ErrandController.list/my` 返回 `PageResult<ErrandOrder>` 无任何字段改名包装。
- 修复：前端统一改用 `id`：`interface ErrandListItem { id: string; ... }`、`:key="item.id"`、`goDetail(item.id)`、`Order` 类型及 `updateOrderState`/`handleCancel`/`handleFinish`/`goChat` 全部以 `item.id` 传参；errand-detail 的本地接口 `orderId` 字段同样改为 `id`。

---

### BUG-2 [P1] 跑腿"我的订单"role 参数传字符串，后端要求 int，页面永远加载失败
- 文件：`apps/mini-program/src/package_errand/pages/my-orders/index.vue:162-167`
- 现有代码：
  ```ts
  const params = { page: p, pageSize, role: currentTab.value === 0 ? 'publisher' : 'accepter', schoolId: auth.schoolId }
  const res = await errandApi.myOrders(params)
  ```
- 问题：后端 `ErrandController.myOrders` 声明 `@RequestParam(defaultValue = "0") int role`（0=发布 1=接单）。Spring 将 `"publisher"` 转 int 抛 `MethodArgumentTypeMismatchException` → 400 → 前端 catch → `orders=[]` + "加载失败"。两个 Tab（我的发布/我的接取）永远为空，页面完全不可用。
- 佐证：`ErrandController.java` `@GetMapping("/my") ... @RequestParam(defaultValue = "0") int role`；后端 `pageMyErrand` 中 `role == 0` 走发布者分支。
- 修复：`role: currentTab.value === 0 ? 0 : 1`（直接传数字）。

---

### BUG-3 [P1] 跑腿状态机映射整体错位（0/1/2/3/4/5 vs 后端 0/1/2/5/7/10）："确认完成"按钮永远点不成功、申诉入口永不出现、状态文案错误
- 文件：
  - `apps/mini-program/src/package_errand/pages/errand-detail/index.vue:17-18,55`
  - `apps/mini-program/src/package_errand/pages/my-orders/index.vue:44-62,198-215,226,244,272`
- 现有代码：
  ```html
  <button v-if="detail.orderState === 0" ...>接单</button>
  <button v-if="detail.orderState === 1" ...>完成</button>
  ```
  ```ts
  const stateText = (s) => ({ 0:'待接单', 1:'已接单', 2:'进行中', 3:'已完成', 4:'已取消', 5:'申诉中' }[s] || '未知')
  // my-orders: 确认完成/完成配送 在 orderState===1 展示；申诉在 orderState===3 展示；updateOrderState(id, 3/4/5)
  ```
- 问题：后端状态机（`ErrandOrderState`）：`PENDING(0)→PAID(1)→ACCEPTED(2)→FINISHED(5)/APPEALING(7)/CANCELLED(10)`。`confirmFinish` 要求 `orderState == ACCEPTED(2)`（ErrandOrderServiceImpl:143-150），`appealErrand` 要求 `canAppeal()` 即 2 或 5。因此：
  1. 详情页"完成"按钮只在 state===1（已支付）出现，点击必报"订单当前状态不允许确认完成"；真正的已接单 state===2 反而无任何按钮 → 发布者无法完成订单，业务闭环断裂。
  2. stateText 把 2 译为"进行中"、5 译为"申诉中"、10 显示"未知"、3/4 为不存在的状态；my-orders 申诉按钮挂在 state===3 上永不出现。
  3. 操作成功后本地 `updateOrderState(id,3/4/5)` 写入假状态码（真实为 5/10/7），刷新前显示错误文案。
  另外详情页对任何访问者（包括发布者本人）都展示"接单"按钮，发布者点击必报错。
- 佐证：`ErrandOrderState.java`（枚举码与 canFinish/canAppeal 语义）、`ErrandOrderServiceImpl.acceptErrand`（0→2 CAS）、`confirmFinish`（仅 ACCEPTED 可完成）。
- 修复：前端状态表改为 `{0:'待接单', 1:'已支付', 2:'已接单', 5:'已完成', 7:'申诉中', 10:'已取消'}`；"完成/确认完成"按钮条件改 `orderState === 2`（且仅发布者可见，可用 `/my` role=0 列表上下文判断）；申诉按钮条件改 `orderState === 2 || orderState === 5`；操作成功后本地更新为 5/10/7 等真实码。

---

### BUG-4 [P1] 二手支付结果轮询判断 `payState === 2`，后端 PayState.PAID = 1，支付成功也提示"支付处理中"
- 文件：`apps/mini-program/src/package_trade/pages/secondhand/payment.vue:136-151`
- 现有代码：
  ```ts
  const status = await paymentApi.queryStatus(payRes.payNumber) as { payState?: number }
  if (status?.payState === 2) { // PayState.PAID = 2
    confirmed = true; break
  }
  ```
- 问题：`paySearchStatus` 返回 `PayRecord`，其 `payState` 取值来自后端 `PayState` 枚举：`PENDING(0), PAID(1), REFUNDING(3), REFUNDED(4)`；`PaymentServiceImpl.paySearchStatus` 在微信侧查得 SUCCESS 时 `setPayState(PayState.PAID.getCode())` 即 1。前端等 2 → 3 次轮询全部失败 → 用户刚付完钱（`Taro.requestPayment` 已 success）却恒提示"支付处理中，请稍后查看订单"，"支付成功"分支永远不可达。资金实际已扣，属支付结果确认的明确功能错误。
- 佐证：`server/feige-common/.../enums/PayState.java`（PAID=1）；`PaymentServiceImpl.java:992-996`。
- 修复：改为 `if (status?.payState === 1)`（建议引常量 `const PAY_STATE_PAID = 1`）。

---

### BUG-5 [P1] 组局详情/大厅字段与后端 Party 实体不匹配：描述/地点/人数/时间全部显示错误
- 文件：
  - `apps/mini-program/src/package_trade/pages/party-detail/index.vue:6-13`
  - `apps/mini-program/src/package_trade/pages/party-list/index.vue:6-10`
- 现有代码：
  ```html
  <text>{{ detail.partyContent || detail.content }}</text>
  <text>📍 {{ detail.partyPlace || detail.place || t('未知') }}</text>
  <text>👥 {{ detail.joinNum || 0 }}/{{ detail.maxNum || '∞' }}</text>
  <text>⏰ {{ detail.partyTime || detail.createTime }}</text>
  <button ...>{{ detail.joined ? '已加入' : '加入组局' }}</button>
  ```
- 问题：后端 `Party` 实体字段为 `title / detail / address / numJoin / num / time / status`，不存在 `partyTitle/partyContent/content/partyPlace/place/joinNum/maxNum/joined`。后果：活动详情（描述）永远不显示；地点恒显示"未知"；人数恒显示 0/∞；⏰ 回退到 `createTime`，把"发布时间"当"活动时间"展示；`joined` 恒 undefined，已加入用户仍显示"加入组局"，点击后由后端报错"操作失败"。（my-joins/my-posts/search 三页用的是正确字段名，证明详情/大厅两页是漏改。）
- 佐证：`server/.../social/entity/Party.java:32-91`；`PartyController.detail/list` 直接返回实体。
- 修复：两页统一改为 `detail.detail`、`detail.address`、`detail.numJoin`、`detail.num`、`detail.time`；`joined` 如需展示需后端在详情 VO 中返回（或调 my-joins 比对），前端不得臆造字段。

---

### BUG-6 [P1] 组局发布时间格式 `"YYYY-MM-DD HH:mm"` 无法被后端 `LocalDateTime` 反序列化，组局发布必然失败
- 文件：`apps/mini-program/src/package_trade/pages/party/publish/index.vue:224-230,265-273`
- 现有代码：
  ```ts
  form.time = `${tempDate.value} ${tempTime.value}`     // "2026-09-08 20:00"
  ...
  await partyApi.create({ ..., time: form.time, ... })
  ```
- 问题：`PartyCreateDTO.time` 为 `LocalDateTime`，项目未配置任何 java.time 自定义反序列化（全库 grep 无 `Jackson2ObjectMapperBuilderCustomizer/LocalDateTimeDeserializer/@JsonComponent`），Jackson jsr310 默认按 ISO（`yyyy-MM-ddTHH:mm`）解析，空格分隔直接 `DateTimeParseException` → 400 → 前端 catch 提示"发布失败"。`spring.jackson.date-format: yyyy-MM-dd HH:mm:ss`（application.yml:103）只作用于 `java.util.Date`，不影响 `LocalDateTime`。前端自身 `formatTime` 里 `t.replace('T',' ')` 也证明后端 LocalDateTime 实际以 ISO `T` 格式输出。→ 组局发布功能 100% 失败。
- 佐证：`PartyCreateDTO.java:24`（`private LocalDateTime time`）；无任何自定义 ObjectMapper 配置。
- 修复：前端改 `` `${tempDate.value}T${tempTime.value}:00` ``（或在 DTO 字段加 `@JsonFormat(pattern = "yyyy-MM-dd HH:mm")`，二选一，前端改动更可控）。

---

### BUG-7 [P1] 三个发布页均缺少防重复提交守卫，快速双击重复下单/重复发帖
- 文件：
  - `apps/mini-program/src/package_errand/pages/errand-publish/index.vue:32-37`
  - `apps/mini-program/src/package_trade/pages/secondhand/publish.vue:191-225`
  - `apps/mini-program/src/package_trade/pages/party/publish/index.vue:257-283`
- 现有代码（以跑腿为例）：
  ```ts
  const handleSubmit = async () => {
    if (!form.orderTitle) { ...; return }
    submitting.value = true        // 未先判断 submitting，双击两次都会进入
    try { await errandApi.publish(form); ... }
  ```
- 问题：`:loading` 只是视觉态，不会拦截 tap。请求在途时再次点击会并发第二个 POST：跑腿重复订单、二手重复商品、组局重复发布。二手/组局页同理（`handleSubmit` 均无 `if (submitting.value) return`）。附带问题：errand-publish 未校验 `orderCost`（空/0/负数直接提交），只能靠后端 @NotNull/@DecimalMin 拒绝，用户只看到笼统的"发布失败"（secondhand/publish.vue:201-205 已有正确示范）。
- 修复：三个 `handleSubmit` 开头加 `if (submitting.value) return`；errand-publish 在置位前校验 `const cost = parseFloat(String(form.orderCost)); if (isNaN(cost) || cost <= 0) { toast('请输入有效费用'); return }`。

---

### BUG-8 [P2] "删除组局"实为把 status 改成 0（下架），无删除语义；对未开放组局是"假成功"
- 文件：`apps/mini-program/src/package_trade/pages/party/manage/index.vue:117-131`
- 现有代码：
  ```ts
  await partyApi.updateStatus(id.value, 0)
  Taro.showToast({ title: t('删除成功'), ... })
  ```
- 问题：后端 `updatePartyStatus` 仅做 status CAS 更新（合法值 0/1/2，0=关闭，1=开放，2=已结束），无删除逻辑；组局仍存在于"我创建的"列表，且大厅过滤 `status=1`。对已是 status=0 的组局，CAS `eq(status,0)→set 0` 也会成功，提示"删除成功/不可恢复"但什么都没发生。用户预期（不可恢复删除）与实际（仅关闭、可再开启）不符。
- 佐证：`PartyServiceImpl.updatePartyStatus:307-330`（仅状态 CAS）；`pageParties:69`（`eq(status,1)`）。
- 修复：文案改为"关闭组局/下架"；或后端补删除端点（`deleted` 逻辑删除）后前端再调用。

---

### BUG-9 [P2] 跑腿中心收益统计字段全部对不上后端：提现中/已累计提现恒为 0、今日收益用 UTC 日期、累计只扫前 100 条
- 文件：`apps/mini-program/src/package_errand/pages/my-center/index.vue:115-149`
- 现有代码：
  ```ts
  const recordsRes = await walletApi.records(1, 100)
  const today = new Date().toISOString().slice(0, 10)          // UTC 日期
  const type = r.type || r.recordType || ''                     // 后端无此字段
  if (amount > 0 && type !== 'withdraw') { totalIncome += amount; ... }
  if (type === 'withdraw' || r.description?.includes('提现')) {
    if (r.state === 0 || r.state === 'pending') { ... }          // 后端无 state 字段
  ```
- 问题：后端 `RiderBalanceRecord` 字段为 `changeType(Integer)/amount/balanceAfter/orderId/description/createTime`，没有 `type/recordType/state/changeAmount`。因此 `type` 恒为空串：所有正数记录都计入"累计收益"（含管理员调整等）；提现分支仅靠 description 文本兜底，且 `r.state` 恒 undefined → `pendingWithdraw/completedWithdraw` 恒 0，页面"提现中/已累计提现"两栏永远显示 0 元。`new Date().toISOString()` 取 UTC 日期，东八区每天 00:00–07:59 会把当天流水对不上"今日"。`records(1,100)` 超过 100 条后"累计收益"失真。
- 佐证：`server/.../errand/entity/RiderBalanceRecord.java:19-46`；`WalletController.getRecords` 返回该实体分页。
- 修复：按 `changeType` 枚举区分收入/提现，提现中/完成状态后端需要补充字段（或用专门接口）；今日收益改本地日期（`new Date()` 的 getFullYear/getMonth/getDate 拼接）；累计收益改用 `walletApi.incomeTotal()`（后端已有 `/v1/wallet/income-total`）。

---

### BUG-10 [P2] 钱包余额加载失败时降级为积分余额，把积分数值当"可提现金额（元）"展示并可发起提现
- 文件：`apps/mini-program/src/package_errand/pages/my-center/index.vue:104-111`
- 现有代码：
  ```ts
  try { const balance = await walletApi.balance() as number; profitData.canCashOut = balance || 0 }
  catch { const balance = await scoreApi.balance() as number; profitData.canCashOut = balance || 0 }
  ```
- 问题：`scoreApi.balance()`（`/v1/score/balance`）是积分体系，与骑手钱包（元）完全不同量纲。钱包接口失败（如未初始化骑手档案）时页面把积分数值标成"元"，并允许按该数值发起提现（后端会因 rider 校验/余额不足拒绝，但展示金额是错误数据，用户可能据此误解资产）。
- 佐证：`score.ts:7-8`；`WalletServiceImpl.withdraw:128-138`（rider 校验+余额校验，不会真扣错钱，故定 P2）。
- 修复：删除积分降级分支，钱包失败时展示 0 并提示"钱包暂不可用"，不提供提现按钮。

---

### BUG-11 [P2] 跑腿"联系接单人"读取不存在的字段，功能永远提示"暂无接单人"
- 文件：`apps/mini-program/src/package_errand/pages/my-orders/index.vue:290-298`
- 现有代码：`if (!item.accepterId && !item.riderId) { toast('暂无接单人') }`
- 问题：后端 `ErrandOrder` 接单人字段为 `applicantId`（无 `accepterId/riderId/accepterName`），条件恒真，聊天入口永远不可用。
- 佐证：`ErrandOrder.java:91`（`private String applicantId`）。
- 修复：改用 `item.applicantId`；昵称可留空由聊天页自行拉取。

---

### BUG-12 [P2] 二手"一键转卖"把预填数据塞进 URL，但发布页从不读取，转卖等于没转
- 文件：`apps/mini-program/src/package_trade/pages/secondhand/my-center.vue:173-182`；`apps/mini-program/src/package_trade/pages/secondhand/publish.vue`（全文无 useLoad/参数解析）
- 现有代码：
  ```ts
  const data = await secondhandApi.resell(itemId)
  Taro.navigateTo({ url: `/package_trade/pages/secondhand/publish?resellData=${encodeURIComponent(JSON.stringify(data))}` })
  ```
- 问题：publish.vue 没有任何 `useLoad`/`router.params` 处理，`resellData` 被完全忽略，用户点"一键转卖"后落到空白发布表单；且整包 JSON 进 query 有 URL 长度风险（标题+描述+图片可能超限被微信截断）。
- 修复：publish.vue 增加 `useLoad((o) => { if (o?.resellData) { try { Object.assign(form, JSON.parse(decodeURIComponent(o.resellData))) } catch {} } })`；或改用全局事件/存储传递。

---

### BUG-13 [P2] 二手"申请退款/评价"仍用 `showModal editable`，低版本微信 content 拿不到导致流程卡死
- 文件：`apps/mini-program/src/package_trade/pages/secondhand/my-orders.vue:198-219,223-243`
- 现有代码：`Taro.showModal({ title: t('申请退款'), editable: true, placeholderText: ..., success: async (res) => { reason = res.content || '' ... } } as any)`
- 问题：同仓库 errand/my-orders 的 D15 修复注释已明确"`showModal editable`（部分微信版本不兼容）"并改成了自定义弹窗，二手页未跟进。不支持的机型上 `res.content` 恒 undefined → 退款原因校验失败 → 无法提交退款（评价同理空评论提交）。
- 佐证：`my-orders.vue:200-219`（`as any` 绕类型也说明该 API 不在契约内）。
- 修复：复用 errand 页 D15 自定义弹窗组件，或 `editable` 不可用时降级 `Taro.prompt`/独立输入页。

---

### BUG-14 [P2] my-joins / my-posts 触底加载无并发防护：loading 不置位，快速滚动导致同页重复追加或跳页
- 文件：
  - `apps/mini-program/src/package_trade/pages/party/my-joins/index.vue:84-94`
  - `apps/mini-program/src/package_trade/pages/party/my-posts/index.vue:95-105`
- 现有代码：
  ```ts
  const loadData = async (isLoadMore = false) => {
    if (!isLoadMore) { page.value = 1; loading.value = true }   // loadMore 分支不置 loading
    ...
  }
  const loadMore = () => { if (hasMore.value && !loading.value) { page.value++; loadData(true) } }
  ```
- 问题：`loadData(true)` 分支不设置 `loading=true`，`scrolltolower` 连续触发两次时两个请求同时发出：第一次 `page++`→2，第二次 `page++`→3，第 2 页被跳过且若响应乱序会重复/错序追加。对照 secondhand 系列页面（先查 `loading.value` 再请求，loadData 内置卫）是正确写法。
- 修复：loadMore 改为先置 `loading.value = true`（或在 loadData(true) 分支同样置位/finally 复位），并在响应回来时校验请求时记录的页码。

---

### BUG-15 [P2] 4 个页面开启 `enablePullDownRefresh` 却没有 `usePullDownRefresh` 处理，下拉刷新动画无法停止
- 文件：
  - `apps/mini-program/src/package_errand/pages/errand-list/index.config.ts:3`（`enablePullDownRefresh: true`）+ `errand-list/index.vue`（无 usePullDownRefresh）
  - `apps/mini-program/src/package_trade/pages/secondhand/index.config.ts:3` + `secondhand/index.vue`（只用 scroll-view 自定义 refresher）
  - `apps/mini-program/src/package_trade/pages/secondhand/my-orders.config.ts:3` + `my-orders.vue`（无处理）
  - `apps/mini-program/src/package_trade/pages/secondhand/finance-detail.config.ts:3` + `finance-detail.vue`（只用自定义 refresher）
- 问题：页面级下拉刷新开启后未注册 `usePullDownRefresh`/不调用 `Taro.stopPullDownRefresh()`，用户下拉后顶部刷新动画一直转。列表已在 scroll-view 上用 `refresher-enabled` 实现了刷新，页面级配置属重复且有害。
- 修复：这 4 个 config 删除 `enablePullDownRefresh: true`，或补 `usePullDownRefresh(() => { loadData(1).finally(() => Taro.stopPullDownRefresh()) })`。

---

### BUG-16 [P2] 二手详情 `isOwner` 硬编码 false，"擦亮"按钮永不可见（死功能）
- 文件：`apps/mini-program/src/package_trade/pages/secondhand/detail.vue:75-78,259-279`
- 现有代码：
  ```ts
  const isOwner = computed(() => {
    ...
    return false // 安全默认，实际可通过 API 检查
  })
  ```
- 问题：`v-if="isOwner"` 恒 false，`handleBump`/擦亮入口（后端 `PUT /{id}/bump` 已实现）永远不可达。若产品意图是"详情页不暴露 publisherId 则无法判断"，应改由后端在详情中返回 `isOwner` 或用 `/secondhand/my` 比对；当前是功能缺失而非安全措施。
- 修复：后端详情 VO 增加 `isOwner`（或前端用 auth.userId 与 `detail.publisherId` 比对，publisherId 字段后端实际已返回），恢复 `v-if="isOwner"`。
- 备注：后端 `Secondhand` 实体已返回 `publisherId`，前端比对即可：`auth.userId === detail.value?.publisherId`。

---

### BUG-17 [P2] 组局管理"报名人员"列表读取 `nickName/headimgUrl`，后端 PartyJoin 无此字段，页面只能显示"用户+裸ID"
- 文件：`apps/mini-program/src/package_trade/pages/party/manage/index.vue:19-28,46-54`
- 现有代码：`<text class="member-name">{{ item.nickName || t('用户') + item.userId }}</text>`、`<image :src="item.headimgUrl || defaultAvatar" ...>`
- 问题：`GET /v1/party/{id}/applicants` 返回 `List<PartyJoin>`（字段仅 `id/partyId/userId/schoolId/joinTime/state`），`nickName/headimgUrl` 恒 undefined → 管理者看到的全是默认头像+用户ID，无法辨认报名者（搜索昵称功能也永远搜不到）。state===1 显示"确认"、state===2 显示"已确认"与后端 joinParty(置1)/approve(置2)/reject(置0) 一致，该部分无问题。
- 佐证：`PartyJoin.java:17-27`；`PartyController.applicants`。
- 修复：后端 applicants 接口联表返回昵称/头像（或前端拿到 userId 列表后批量调用户接口补齐），前端字段保持。

---

### BUG-18 [P2] 收益排行榜头像字段不存在，榜单永远显示占位头像
- 文件：`apps/mini-program/src/package_errand/pages/my-center/index.vue:158-168`
- 现有代码：`headimgUrl: r.headimgUrl || ''`（注释称"后端返回 ErrandRider(realName/totalIncome)"）
- 问题：`ErrandRider` 实体字段为 `realName/idCard/studentId/qualificationImg/balance/totalIncome...`，没有 `headimgUrl`，头像恒为占位图；且返回的是身份证实名 `realName`，直接作为昵称对外展示在排行榜上有隐私泄露嫌疑（真实姓名全 exposing 给同校用户）。
- 佐证：`ErrandRider.java:21-51`；`WalletController.profitRanking` 返回 `PageResult<ErrandRider>`。
- 修复：后端排行 VO 改为返回脱敏昵称+头像（如"骑手_尾号4位"），前端相应取 `nickName/avatar` 字段；不要输出 `realName` 原文。

---

## 已覆盖文件清单

package_errand（10/10）：
1. components/ProfitRanking.vue
2. pages/errand-detail/index.vue + index.config.ts
3. pages/errand-list/index.vue + index.config.ts
4. pages/errand-publish/index.vue + index.config.ts
5. pages/my-center/index.vue + index.config.ts
6. pages/my-orders/index.vue + index.config.ts

package_trade（33/33）：
7. pages/party-detail/index.vue + index.config.ts
8. pages/party-list/index.vue + index.config.ts
9. pages/party/manage/index.vue + index.config.ts
10. pages/party/my-joins/index.vue + index.config.ts
11. pages/party/my-posts/index.vue + index.config.ts
12. pages/party/publish/index.vue + index.config.ts
13. pages/party/search/index.vue + index.config.ts
14. pages/secondhand/detail.vue + detail.config.ts
15. pages/secondhand/finance-detail.vue + finance-detail.config.ts
16. pages/secondhand/finance-detail.utils.ts
17. pages/secondhand/finance-detail.utils.spec.ts
18. pages/secondhand/index.vue + index.config.ts
19. pages/secondhand/my-center.vue + my-center.config.ts
20. pages/secondhand/my-orders.vue + my-orders.config.ts
21. pages/secondhand/payment.vue + payment.config.ts
22. pages/secondhand/publish.vue + publish.config.ts

对照的服务层/后端参考（非审查范围，仅用于自证）：services/api/{core,errand,secondhand,party,payment,wallet,score,oss}.ts、shared-types ErrandVO、后端 ErrandController/ErrandOrderServiceImpl/ErrandOrderState/ErrandOrder、WalletController/WalletServiceImpl/RiderBalanceRecord/ErrandRider、SecondhandController/SecondhandServiceImpl/Secondhand、PartyController/PartyServiceImpl/Party/PartyJoin/PartyCreateDTO、PaymentController/PaymentServiceImpl/PayState/PaymentService.PaymentResult。

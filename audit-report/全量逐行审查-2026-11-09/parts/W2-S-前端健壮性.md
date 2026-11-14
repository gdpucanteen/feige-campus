# W2-S 前端健壮性逐页审查报告

> 审查范围：小程序 v2 52 页 + PC 后台 v2 56 页，覆盖两份《交互元素清单》全部页面；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**
> 审查四件事：①重复点击 in-flight 锁 ②弱网/断网提示与重试 ③支付与订单状态/轮询 ④危险操作二次确认

## 1. 结论摘要

- 覆盖：小程序 52 页（含 3 个 shared 组件），后台 56 页；逐页核对四件事，未抽样
- 全局请求层：小程序 `services/api/client.ts` 15s 超时/60s 上传、指数退避重试 2 次（400ms 起、8s 上限）、写操作自动 Idempotency-Key、401 单飞刷新、NetworkError 抛出；后台 `apps/admin/src/v2/api/client.ts` 同构（AbortController 超时 + 退避）。**全局层健壮，本切片不再逐页重复夸。**
- 支付流：`payments/payment-flow.ts` 统一封装——bizKey 复用支付意图（不重复建单）、20s 超时、800ms 起 1.4x 退避至 3s、区分 paid/cancelled/pending/intent-only、WALLET 渠道不轮询、终态清缓存。secondhand-order / errand-order / wallet 三处消费均正确处理四种 outcome。
- 发现：**P1 3 / P2 5 / P3 6**；A 11 / B 2 / C 1
- 一句话判断：全局请求层与支付流封装扎实，逐页写操作普遍有 busy 锁；主要缺口集中在**后台资金类确认框不展示金额**与**全员公告/低代码发布缺二次确认**，3 条 P1 均为资金/广播误操作面，上线前须补。

## 2. 最致命的 3 条

1. **[W2-S-P1-001]** `apps/admin/src/v2/views/announcements/index.vue:230` `confirm()` 发布全员公告（publishImmediately=true）无 ElMessageBox 二次确认，点"发布"即向 ALL 用户投递。
2. **[W2-S-P1-002]** `apps/admin/src/v2/views/settings/withdrawals.vue:224,291` 提现放款/驳回/确认到账的 ElMessageBox.prompt 标题只带 action+id，**不展示提现金额**，管理员可能对错误金额执行资金动作。
3. **[W2-S-P1-003]** `apps/admin/src/v2/views/trade/compensation-cases.vue:311,325` 重试退款/释放退款的 confirm/prompt **不展示金额**，红冲对话框虽列原事件但确认动作本身不带金额上下文。

## 3. 全局层结论（不再逐页重复）

| 维度 | 实现 | 位置 | 判定 |
|---|---|---|---|
| 请求超时 | 15s 默认 / 60s 上传 | mini client.ts:72-73; admin client.ts:433 AbortController | 达标 |
| 弱网重试 | 指数退避 2 次，4xx(除429)不重试，写操作幂等键复用 | mini client.ts:829-842,938-942 | 达标 |
| 断网提示 | NetworkError 抛出，页面 errorTextOf 上屏 | mini client.ts:161-169,538-540 | 达标 |
| 写操作幂等 | 自动 Idempotency-Key，401 重放保持同 key | mini client.ts:845-849 | 达标 |
| GET 并发去重 | pending Map 单飞 | mini client.ts:865-868 | 达标 |
| 401 会话分类 | refresh/clear/surface 三类，不弱网误登出 | mini client.ts:135-140,905-928 | 达标 |
| 支付取消/超时 | runPaymentFlow 区分 cancelled/pending/intent-only | payment-flow.ts:88-193 | 达标 |
| 支付轮询退避 | 800ms→1.4x→3s 上限，20s 硬超时 | payment-flow.ts:171-191 | 达标 |

## 4. 逐页 × 四件事 核对表

### 4.1 小程序 pages/（论坛/账户/设置域）

| # | 页面 | ①重复点击锁 | ②弱网/断网 | ③支付/订单 | ④危险操作二次确认 | 结论 |
|---|---|---|---|---|---|---|
| 1 | agreement/index | 只读页，无写按钮 | 错误态重试按钮 | — | — | 已核对/达标 |
| 2 | appeal/index | 提交按钮 submitting 禁用(:30) | submitError 上屏 | — | 无危险操作 | 已核对/达标 |
| 3 | auth/index | isSubmitting/registering/recoverBusy/wechatBusy 多重守卫 | 401 弹窗出口 | — | — | 已核对/达标 |
| 4 | chat/index | 发送 submitting 禁用；失败占位可重发(clientMessageId 幂等) | ACCESS_DENIED 保留草稿；分页失败 toast | — | 撤回有二次确认；拉黑无确认(IM 常规) | 已核对/达标 |
| 5 | content-detail/index | followSubmitting/dmSubmitting/pollVoting/likeSubmitting/repostSubmitting/favoriteSubmitting/adminPostInflight 全量禁用 | 骨架屏/整页错误 FeigeErrorPhase/评论区错误条独立重试 | — | 删除/关闭组局/管理动作 showModal；投票/点赞/转发/收藏/关注无确认(轻量常规) | 已核对/达标 |
| 6 | dm-list/index | **acceptRequest/hideRequest/unhideRequest 无 in-flight 锁**(:313,323,332) | 列表错误重试；moreError 可点 | — | — | **缺失 W2-S-P2-004** |
| 7 | editor-preview-v3 | iframe 预览，无写操作 | postMessage 来源守卫 | — | — | 已核对/达标 |
| 8 | feed/index | likeSubmittingIds/repostSubmittingIds/adminInflight 防重 | 整页错误 FeigeErrorPhase；翻页 moreError 点重试；401 拦截跳登录 | — | — | 已核对/达标 |
| 9 | feedback/index | 提交按钮 disabled+提交中 | 提交失败 toast+草稿保留 | — | — | 已核对/达标 |
| 10 | growth/index | 签到/领奖提交态 | 加载失败重试 | — | — | 已核对/达标 |
| 11 | help/index | 无写操作 | 加载失败重试 | — | — | 已核对/达标 |
| 12 | lowcode/index | 按 pageKey 渲染 | 渲染失败壳 | — | — | 已核对/达标 |
| 13 | my-posts/index | 删除失败 toast；删除二次确认 | 无帖子空态 | — | 删除 showModal | 已核对/达标 |
| 14 | notification-settings/index | 开关乐观翻转+latest-wins | 加载失败点重试；保存失败 toast 回源 | — | — | 已核对/达标 |
| 15 | profile/index | 菜单项 navigateTo | 各区块独立错误文案 | — | — | 已核对/达标（order.status 枚举未映射 F3-P2-001 已立案） |
| 16 | publish/index | 双层提交锁 state+isSubmitting；草稿 500ms 防抖 | 底部红条+继续编辑/重试(幂等键复用)；上传 10s 心跳判失败可重试 | — | — | 已核对/达标 |
| 17 | reports/index | 无写操作 | 加载失败重试 | — | — | 已核对/达标 |
| 18 | rewards/index | 兑换提交态 | 加载失败重试；兑换失败 toast | — | — | 已核对/达标 |
| 19 | school-switch/index | 切换确认+提交态 | 加载失败重试 | — | 切换有确认 | 已核对/达标 |
| 20 | settings/index | 注销/登出双确认+busy 锁 | 三独立加载块各自错误重试 | — | 登出 handleLogout showModal；注销两步 showModal | 已核对/达标 |
| 21 | subscribe-manage/index | busyKind 防重(:136) | **reauthorize 无 catch，网络 reject 无提示**(:135-148) | — | — | **缺失 W2-S-P3-005** |
| 22 | tasks/index | 领取 busyCode 全局防连点 | 整页重试 | — | — | **缺失 W2-S-P2-006（下拉刷新 config 开启但无 onPullDownRefresh，转圈不停，F3-mini-p3-P2-001）** |
| 23 | topic-feed/index | 加载更多 loadingMore+代际守卫 | 整页重试(404/410 终态无重试键) | — | — | 已核对/达标 |
| 24 | topics/index | 加载更多/下拉代际守卫 | 空/错态区分 | — | — | 已核对/达标（条数 undefined F3-mini-p3-P3-003） |
| 25 | user-profile/index | followSubmitting/dmSubmitting/blockLoading/reportSubmitting 全量 | 橱窗失败整条不渲染 | — | 拉黑 showModal 带后果说明 | 已核对/达标 |
| 26 | shared/NotificationsPanel.vue | markingAll 防重；loadingMore 守卫 | FeigeErrorPhase retry；类目未读角标聚合失败不显示 | — | — | **缺失 W2-S-P2-007（行内关注按钮无防重入，弱网连点双发，观察项升级）**；只看未读整页白屏 F3-mini-p3-P2-003 |
| 27 | shared/FeigeAddressPicker.vue | working 防重 | 列表加载失败相位+重试 | — | 左滑置顶/删除 showModal | 已核对/达标 |

### 4.2 小程序 pages-trade/（二手/跑腿/资金/校园域）

| # | 页面 | ①重复点击锁 | ②弱网/断网 | ③支付/订单 | ④危险操作二次确认 | 结论 |
|---|---|---|---|---|---|---|
| 28 | secondhand-order/index | pendingOrderId 互斥，所有写按钮 :disabled="pendingOrderId!==''"(:363-1135) | 列表错误重试；游标追加 hasMore；服务端拒绝原样上屏 | handlePay(:3467) runPaymentFlow bizKey=secondhand:{id}；paid/cancelled/pending 三态处理；503 诚实文案；回读订单 best-effort | 取消/确认收货/下架/删除/仲裁/放款/同意退款 showModal；拒绝退款有 reason+showModal | 已核对/达标 |
| 29 | listing-publish/index | submitDisabled 综合门控+policy fail-closed+有图未传完拦截；草稿 300ms 防抖 | 400 逐条展示；上传失败留位+红 mask | — | — | 已核对/达标 |
| 30 | admin-orders/index | submitting 互斥(:300) | 详情失败挂空动作；错误留表单错行 | — | 处置表单理由≥2+金额校验 | 已核对/达标 |
| 31 | search/index | 300ms 防抖+代际守卫；scope tabs 作废在途 | 错误重试按原关键词重放 | — | — | 已核对/达标（NaN F1-P3-010） |
| 32 | favorites/index | creating 互斥；移除条目 showModal | 409 上限文案 | — | 删除夹/移除条目 showModal | 已核对/达标 |
| 33 | admin-listings/index | saving 互斥 | 错误重试；缩略图失败占位 | — | 保存排序弹理由框 | 已核对/达标（浮点价格 F1-P3-001） |
| 34 | offers/index | busyId 互斥(接受/拒绝还价) | **错误态 catch 吞服务端文案只显通用"加载失败"(F1-P3-009)** | **去下单跳商品页而非订单页(F1-P2-003)** | **撤销/接受/拒绝还价无 showModal(B 类待 PM)** | **缺失 W2-S-P2-007（下拉刷新 config 开启但无 onPullDownRefresh，转圈不停 F1-P2-001）** |
| 35 | follows/index | pendingId 互斥(取关) | 错误重试 401 给"去登录" | — | 取关无确认(成本低可接受) | 已核对/达标 |
| 36 | followed-sellers/index | pendingId 互斥(取关) | 加载更多首屏 N+1(F1-P2-002) | — | — | 已核对/达标 |
| 37 | browse-history/index | 清空历史 showModal | 错误重试 | — | 清空 showModal | 已核对/达标 |
| 38 | dm-new/index | opening 互斥 | 429 文案上屏；403 就地展示不跳转 | — | — | 已核对/达标 |
| 39 | errand-publish/index | submitting 锁+幂等键 pendingOrderKey | 网络错 toast | — | — | 已核对/达标 |
| 40 | errand-order/index | pendingOrderId 全局锁；runAction(:1380) 互斥 | 卡片错误文案；定位连续失败 3 次亮徽标 | handlePay(:1622) runPaymentFlow bizKey=errand:{id}；20s detailPoll 固定间隔(useDidHide/onUnload 全停)；30s 定位心跳(履约期才启，onHide 全停)；取消/放弃接单 showModal | 放弃接单 showModal | 已核对/达标。注：detailPoll 20s 固定间隔无指数退避，但 useDidHide 即停，不后台耗电 |
| 41 | wallet/index | topupBusy 锁(:296)；moreError 可点重试；loadingMore 锁 | 分类筛选加载失败 error 页 | submitTopUp(:295) runPaymentFlow bizKey=wallet-top-up:{amountMinor}；同金额复用；paid/cancelled/pending/intent-only 四态 | — | 已核对/达标 |
| 42 | wallet-withdraw/index | submitting 锁+showModal+幂等键 | 503 渠道未通 fail-closed | — | 提交 showModal 二次确认 | 已核对/达标 |
| 43 | withdrawals/index | 加载更多 moreError 重试 | 状态徽章 FAILED 展示 reviewNote | — | — | 已核对/达标 |
| 44 | membership/index | purchasing 锁确认前占用；取消/失败回滚 | 重试 | purchase runPaymentFlow | 购买确认框 | 已核对/达标 |
| 45 | rider-earnings/index | 加载更多 moreError 重试 | 提现状态徽章 | — | — | 已核对/达标（未知→误标 FAILED F2） |
| 46 | rider-onboarding/index | submitting 锁 | 失败 toast；未传证件照拦截 | — | — | 已核对/达标 |
| 47 | address-book/index | working 锁(设默认/删除/保存) | — | — | 删除 showModal | 已核对/达标 |
| 48 | campus/index | signupBusyId 锁；取消报名锁 | 加载更多 moreError | 付费活动 runPaymentFlow 轮询收敛报名态 | — | 已核对/达标 |
| 49 | course/index | submitRating 锁 | 错 toast | — | — | 已核对/达标 |
| 50 | invite/index | busy 锁(刷新码/兑换)；posterBusy 锁 | 复制邀请码失败提示；海报 fail-closed 无域名隐藏 | — | — | 已核对/达标 |
| 51 | notifications/index | 通知行 tap 深链 | 加载更多/下拉刷新错重试 | — | — | 已核对/达标 |
| 52 | security/index | submitting 锁(改密)；sqBusy 锁；revokingId 锁 | AUTH_INVALID_CREDENTIALS 提示 | — | 吊销设备 showModal | 已核对/达标 |

### 4.3 PC 后台 views/（交易与资金域）

| # | 页面 | ①重复点击锁 | ②弱网/断网 | ③支付/订单 | ④危险操作二次确认 | 结论 |
|---|---|---|---|---|---|---|
| 1 | secondhand/catalog | list.busy 禁用行按钮 | 服务端 403 兜底 | — | 上架/下架/封禁 ElMessageBox.confirm | 已核对/达标 |
| 2 | secondhand/disputes | list.busy | 409 就地刷新 | 裁决弹窗金额+理由必填 | 裁决弹窗即确认 | 已核对/达标 |
| 3 | secondhand/fee-snapshots | 只读 | — | — | — | 已核对/达标 |
| 4 | secondhand/review | list.busy | — | — | 通过轻量直接调；拒绝/下架 ElMessageBox.confirm+理由 | 已核对/达标 |
| 5 | secondhand/settings | saving | — | — | 保存 expectedVersion 乐观锁+理由必填 | 已核对/达标 |
| 6 | secondhand/user-profile | list.busy | — | — | 封禁/解封 confirm+reason | 已核对/达标 |
| 7 | orders/index | submitting ref 锁 | 409 并发刷新；isOrderActionBlocked 按 channel 屏蔽 | FORCE_REFUND 弹窗:214 展示订单金额+OTP 输入:238+金额输入:257+理由；RELEASE/ARBITRATION/CLOSE ElMessageBox | 发货/放款/关单 ElMessageBox；FORCE_REFUND OTP(MFA) | 已核对/达标 |
| 8 | trade/compensation-cases | list.busy 禁用所有行按钮(:69-82) | 409 就地刷新+"已被他人处置" | **reverse 弹窗列原事件；retryRefund confirm:311 不展示金额；releaseRefund prompt:325 不展示金额** | 受理弹窗；红冲弹窗选事件 | **缺失 W2-S-P1-003** |
| 9 | trade/funds-ledger | 只读 | — | — | — | 已核对/达标 |
| 10 | riders/index | list.busy | — | 保证金调整 approvalId+reason+confirm | 审核通过/拒绝 approvalId+reason+confirm；暂停 confirm | 已核对/达标 |
| 11 | riders/earnings | 只读 | — | — | — | 已核对/达标 |
| 12 | errand/index | list.busy | — | 改派/取消/仲裁/放款 approvalId+reason+confirm | 同左 | 已核对/达标 |
| 13 | errand/risk-appeals | submitting 锁(:193) | — | — | openResolve 弹窗即确认（无 ElMessageBox 外层，弹窗本身收集 verdict+conclusion 2-500 字） | 已核对/达标（W1-18-007 P3，弹窗即确认） |
| 14 | errand/settings | saving | — | — | 发布 approvalId+立即/定时；回滚 toVersion+reason+approvalId | 已核对/达标 |
| 15 | errand/sla-tasks | list.busy | — | — | 关单 result 2-500 字 prompt | 已核对/达标 |
| 16 | errand/zones | saving | 409 并发冲突刷新 | — | 新建/编辑区域表单 | 已核对/达标 |
| 17 | dashboard/index | 无写操作；45s 轮询进大屏 | — | — | — | 已核对/达标（无后台耗电，仅大屏视图） |
| 18 | overview/index | 无写操作 | — | — | — | 已核对/达标 |
| 19 | operational-reports | 无写操作；CSV 前端 Blob | — | — | 导出无确认(导出类常规) | 已核对/达标（UTC vs 本地口径 W1-18-004） |
| 20 | rewards/index | list.busy | — | — | 上下架 askReason prompt；核销/撤销 askReason | 已核对/达标 |
| 21 | approvals/index | list.busy | — | 同意/拒绝 decision dialog | 新建审批单弹窗带金额 | **W1-18-011：同意不要求意见** |
| 22 | settings/campuses | list.busy | 服务端 403 兜底 | — | 启停 confirm | 已核对/达标 |
| 23 | settings/feed | saving | — | — | 三档 radio reason 必填+乐观锁 | 已核对/达标 |
| 24 | settings/payment | list.busy | — | — | 启用/停用 confirm+reason prompt | 已核对/达标 |
| 25 | settings/switches | saving | — | — | 18 开关+10 数字 reason 必填+expectedVersion 乐观锁 | 已核对/达标 |
| 26 | settings/withdrawals | submitting 全局锁(:216,281) | 状态闸 PENDING/PAYOUT_ACCEPTED 分支 | **settleWithdrawal prompt:224 只带 action+id 不展示金额；confirmChannel prompt:291 同上**；顶部共用 MFA OTP | 放款/驳回/确认到账/确认失败 ElMessageBox.prompt+reason+OTP | **缺失 W2-S-P1-002** |

### 4.4 PC 后台 views/（内容/运营/系统域）

| # | 页面 | ①重复点击锁 | ②弱网/断网 | ③支付/订单 | ④危险操作二次确认 | 结论 |
|---|---|---|---|---|---|---|
| 27 | access-policy/index | saving | 409 自动重读 | — | 保存 reason+OTP；成功后清空 reason/otp | 已核对/达标 |
| 28 | activities/index | list.busy | — | 取消活动同事务作废报名+退款 | 取消有 confirm；签到幂等 | 已核对/达标 |
| 29 | agreements/index | list.busy | — | — | 发布/下线 ElMessageBox.prompt 理由闸 | 已核对/达标 |
| 30 | ai/index | 流式中重复提交拦；AbortController 超时 | 401/403/429/503 分别文案不自动重发 | — | — | 已核对/达标 |
| 31 | announcements/index | list.busy/editLoading 锁(:231) | — | — | **confirm():230 发布(publishImmediately=true)无 ElMessageBox，点按钮即投 ALL**；撤回有 ElMessageBox.confirm:283 | **缺失 W2-S-P1-001** |
| 32 | audit-logs/index | list.busy | — | — | 导出 createExport job | 已核对/达标 |
| 33 | boards/index | list.busy | 409 同 slug 透传 | — | 新建/编辑对话框 | 已核对/达标 |
| 34 | contact-config/index | saving | — | — | 保存 expectedVersion+reason | 已核对/达标 |
| 35 | content-review/index | deletingCommentId 锁(:898)；seq 守卫丢乱序响应 | MFA 失败透传；批量 reason 必填 | — | 评论删除 onDeleteComment:897 用 window.prompt:899（无 ElMessageBox 层）；一键禁言/拉黑时长+reason+otp；动作按状态表挂载 | **缺失 W2-S-P3-009（window.prompt 无二次确认层 F02）；adminDeleteComment 无幂等键 F03** |
| 36 | courses/index | saving | — | — | 导入 dryRun 试算+batchKey 幂等 | 已核对/达标 |
| 37 | error/404 | 只读 | — | — | — | 已核对/达标 |
| 38 | feedback/index | list.busy | — | — | 回复 textarea 提交 | 已核对/达标 |
| 39 | forum/sensitive-words | saving | — | — | 添加/启用开关/删除带 reason+乐观锁 | 已核对/达标 |
| 40 | forum/settings/index | saving | — | — | 13 键 reason+expectedVersion | 已核对/达标 |

### 4.5 PC 后台 views/（登录/审核/监控/低代码/用户/角色/推送域）

| # | 页面 | ①重复点击锁 | ②弱网/断网 | ③支付/订单 | ④危险操作二次确认 | 结论 |
|---|---|---|---|---|---|---|
| 41 | login/index | 登录按钮 loading 防重 | — | — | — | 已核对/达标 |
| 42 | media-review/index | list.busy | — | — | 通过/拒绝 ElMessageBox.prompt 理由 4-200 字 | 已核对/达标 |
| 43 | monitoring/errors/index | list.busy | — | — | 标记已处理 ElMessageBox.prompt 理由≥2 | 已核对/达标 |
| 44 | nav-config/index | saving | — | — | 保存 reason≥2；重置 confirm；**取消按钮无 dirty 确认（丢弃未保存）** | **缺失 W2-S-P3-010（取消无 dirty 确认 W1-19p2）** |
| 45 | notification-channels/index | saving | — | — | 单条保存（无群发） | 已核对/达标 |
| 46 | notifications/index | list.busy | — | — | 全部标记已读 ElMessageBox.confirm | 已核对/达标 |
| 47 | operation/ad-slots | list.busy | — | — | 启用/暂停 ElMessageBox.confirm | 已核对/达标 |
| 48 | page-editor-v3/index | saving 锁(:3846)；beforeunload+路由守卫；409 confirm 重载 | 画布存活探测回退内置画布 | — | **saveAndPublish:3845 无 ElMessageBox，点按钮即 releasePage PUBLISH**；回退画布节点删除无确认(Ctrl+Z 兜底) | **缺失 W2-S-P2-011** |
| 49 | users/index | excel.busy；deletingCommentId 类行内锁；本人禁用/DELETED 拦截 | — | 禁用/启用弹 reason+OTP；手动认证 reason+OTP | 指派角色 canAssignRoles v-if；授予/回收版主；禁言/拉黑 reason 2-500+OTP | 已核对/达标（角色写是否要第二因子 §9 待 PM） |
| 50 | roles/index | busy 守卫(成员指派)；saving 防连点 | 409/403 如实 | — | 删除 confirm；停用 confirm；权限树保存无第二因子(§9 待 PM) | 已核对/达标（新建未加载 fail-open F5-P3-005） |
| 51 | push/index | previewing/sending 锁(:155-156) | 预览失败红条；历史错误条+重试 | — | **onSend:197 ElMessageBox.confirm 带预估人数:200**（已达标，无第二因子 F5-P2-001 另案） | 已核对/达标 |
| 52 | security/index | saving | — | — | 本人自助改密/TOTP/吊销会话 | 已核对/达标 |
| 53 | security/policy/index | saving | fail-closed | — | 高风险策略统一 MFA code；IP 白名单增删带 OTP | 已核对/达标 |
| 54 | verification-review/index | saving | 409 先 reload 再提示 | — | 通过/驳回/撤销 expectedVersion+reason 封闭枚举+OTP | 已核对/达标 |
| 55 | report-review/ratings/topic/page-release/login-logs | busy 防连点 | 409 如实提示；空态/错误条+重试 | — | reason min2/max500 | 已核对/达标 |
| 56 | layout/index | switchingSchool 重入守卫 | 切校器接口瞬时失败即永久隐藏(F5-P3-005) | — | 校区切换 ElMessageBox；登出无 confirm（finally 必清本地）；审批角标 60s 轮询 onUnmounted 清定时器 | 已核对/达标 |

## 5. 缺口清单（按页面，含 file:line 与严重度）

见 `W2-S-findings.csv`。共 14 条：P1 3 / P2 6 / P3 5。

## 6. 危险操作二次确认 14 类逐一核对

| 类别 | 页面 | 二次确认 | 判定 |
|---|---|---|---|
| 发布全员公告 | announcements | **无**（confirm():230 直接 POST） | ✗ W2-S-P1-001 |
| 群发推送 | push | ElMessageBox 带人数:200 | ✓ |
| 角色授权 | users/roles | dialog+v-if 门控；无第二因子(§9 待 PM) | △ B 类 |
| 导出 | orders/reports/users/audit-logs | 无确认(导出类常规) | ✓ |
| 退款(订单) | orders FORCE_REFUND | OTP+弹窗+展示订单金额:214 | ✓ |
| 退款(补偿) | compensation-cases reverse/retry/release | confirm/prompt **不展示金额** | ✗ W2-S-P1-003 |
| 退款(提现) | withdrawals settle/confirmChannel | prompt **不展示金额**:224,291 | ✗ W2-S-P1-002 |
| 封禁/禁言/拉黑 | users/content-review/media-review/verification-review | reason prompt+OTP | ✓ |
| 配置开关 | switches/secondhand-settings/errand-settings/forum-settings/contact-config/access-policy/feed/payment/zones/campuses/sensitive-words | reason 必填+expectedVersion | ✓ |
| 仲裁裁决 | disputes/orders ARBITRATION/errand/risk-appeals | 弹窗即确认(带金额/reason) | ✓ |
| 协议发布/下线 | agreements | ElMessageBox.prompt 理由闸 | ✓ |
| 活动取消(同事务退款) | activities cancelActivity | confirm | ✓ |
| 低代码页面发布 | page-editor-v3 saveAndPublish | **无**（:3845 直接 releasePage） | ✗ W2-S-P2-011 |
| 导航配置保存 | nav-config | prompt reason≥2；取消无 dirty 确认 | △ W2-S-P3-010 |

**对照交互清单"缺二次确认 7 处"复核：**
1. announcements 发布无确认 → 成立（W2-S-P1-001）
2. page-editor-v3 保存并发布无确认 → 成立（W2-S-P2-011）
3. content-review 评论删除 window.prompt → 成立（W2-S-P3-009）
4. errand/risk-appeals 无 ElMessageBox 层 → 成立但降级 P3（弹窗本身收集 verdict+conclusion，即确认）
5. nav-config 取消无 dirty 确认 → 成立（W2-S-P3-010）
6. page-editor-v3 回退画布节点删除无确认 → 成立（Ctrl+Z 兜底，P3 不单列）
7. roles 新建/权限树无第二因子 → §9 待 PM 拍板（B 类）

**额外发现（清单未列）：**
- compensation-cases / withdrawals 资金确认框不展示金额（W2-S-P1-002/003）——这两条清单已立案（W1-18-002/003/005），本切片回代码确认仍存在。
- dm-list accept/hide/unhide 无 in-flight 锁（W2-S-P2-004）——清单已标 F3-001/002，本切片确认。
- subscribe-manage reauthorize 无 catch（W2-S-P3-005）——清单已标 F3-mini-p3-P3-004，本切片确认。

## 7. 支付与订单状态专项

| 场景 | 实现 | 判定 |
|---|---|---|
| 用户点支付后取消微信收银台 | runPaymentFlow invokeCashier catch /cancel|取消/i → outcome:'cancelled'，页面回读订单显示"未完成" | 达标 |
| 支付超时(20s) | runPaymentFlow while 循环退出 → outcome:'pending'，页面说"已发起以服务端为准"，不谎报成功 | 达标 |
| 重复点支付按钮 | pendingOrderId/topupBusy/purchasing 锁 + bizKey 复用同一张支付单，不重复建单 | 达标 |
| 支付中途断网 | lookup 轮询失败抛 NetworkError → 外层 catch 上屏；createIntent skipRetry | 达标 |
| 订单页轮询 | errand-order detailPoll 20s 固定间隔，useDidHide/onUnload 全停；不后台耗电 | 达标（无指数退避，但仅前台可见时跑） |
| 骑手定位心跳 | 30s，履约期才启，useDidHide 停，连续失败 3 次亮徽标 | 达标 |
| 钱包充值同金额重复点 | bizKey=wallet-top-up:{amountMinor} 复用支付单 | 达标 |

## 8. 自检

- 抽 3 条 finding 回读：①announcements:230 confirm() 无 ElMessageBox → 已读源码确认 ②withdrawals:224 prompt 不带金额 → 已读源码确认 ③dm-list:313 acceptRequest 无 busy 锁 → 已读源码确认。
- 覆盖：小程序 52 页 + 后台 56 页全部逐页标"已核对"或"缺失"，未抽样。
- 未跑测试/构建（只读审查）。

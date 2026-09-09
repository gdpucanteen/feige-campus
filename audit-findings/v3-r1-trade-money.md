# V3-R1 交易/资金专项复审报告

- 复审基线：`git diff d012df4 -- server/`（工作区未提交状态）
- 复审范围：跑腿取消退款/仲裁、二手托管仲裁(3→4)/管理端强退、议价 messageType 新链路、收藏/浏览历史 DB 化、降价、GlobalExceptionHandler、SecurityUtils.isSuperAdmin、V34/V35 迁移与 ES mapping
- 方法：逐 hunk 读完整方法上下文；所有互斥/防双退结论均以实际查询条件与 CAS 语句核实，不采信注释
- 日期：2026-09-09

---

## 发现列表

### V3-R1-1 [P0] adminForceRefund 放开 escrow=4 与支付层校验直接冲突 — 仲裁退款必然失败（资金滞留）
- 文件:行
  - `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java:1396-1402`（adminForceRefund 允许 `{0,3,4}` 并先调渠道退款）
  - `server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java:1023-1031`（validateBusinessStateForRefund 仅放行 escrowState ∈ {0,3}）
- 代码（PaymentServiceImpl）：
  ```java
  if ("SECONDHAND".equals(orderType)) {
      var item = secondhandService.getOne(... eq(OrderPayNumber, record.getOrderNum()) ...);
      if (item != null && item.getEscrowState() != null) {
          if (item.getEscrowState() != 0 && item.getEscrowState() != 3) {
              throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                      "当前担保交易状态不允许退款(escrowState=" + item.getEscrowState() + ")，已放款请走仲裁");
  ```
- 问题：本次 diff 为 adminForceRefund 显式放开 escrow=4（注释称"仲裁单退款走本方法"），但仲裁单(4)带着 orderPayNumber 调用 `paymentService.refundWithOrderNum(...)` 时，支付层 `validateBusinessStateForRefund` 查到同一商品 escrowState=4 立即抛 BusinessException → adminForceRefund `@Transactional` 整体回滚。结果是：P0-9 打通的 3→4 仲裁入口把订单推进 4 后，管理端两条出路中"退款"这条路从未真正可用（放款 adminForceRelease 不经该校验，可用）。纠纷货款在 escrow=4 永久滞留，只能改库人工处理。改动声明的目标功能 dead-on-arrival。
- 建议：`validateBusinessStateForRefund` 的 SECONDHAND 白名单加入 4（仅对管理端强制退款场景放行，可用入参标记区分用户侧/管理侧），或 adminForceRefund 不走 `refundWithOrderNum` 而走独立的管理侧退款通道；补一条 escrow=4 强退的集成测试（现有测试全部 mock paymentService，掩盖了该校验）。

### V3-R1-2 [P0] 议价接受改价 acceptOfferAndUpdatePrice 无金额校验、无在售 CAS — 已售订单改价可放大托管打款（资金超付链）
- 文件:行
  - `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondHandChatServiceImpl.java:177-214`（acceptOfferAndUpdatePrice）
  - `server/feige-web/src/main/java/com/feige/web/controller/SecondHandChatController.java:94-103`（newPrice/itemId 全部来自请求参数）
  - `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java:582-596`（executeEscrowPayment 按 item.getOrderCost() 打款）
- 代码：
  ```java
  // CAS 更新价格 — 无 >0/位数校验，无 orderState=0 条件，不校验 chatId 是否为出价消息
  secondhandService.getBaseMapper().update(null,
          new LambdaUpdateWrapper<Secondhand>()
              .eq(Secondhand::getId, itemId)
              .set(Secondhand::getOrderCost, newPrice));
  ```
- 问题：本次 diff 打通 messageType=2 出价端到端链路后此入口被激活，但 accept 端：
  1. `newPrice` 未做任何校验（0、负数、任意位数/超大值均可落库；同 diff 新增的 `updatePrice` 有 `>0 + scale≤2` 校验，此处完全没有）；
  2. 无 `eq(orderState,0)` 守卫 — 可改**已售出**商品的价格；托管打款（confirmReceipt / autoConfirmEscrow / adminForceRelease→executeEscrowPayment）按 `item.getOrderCost()` 实时取值：买家实付 100 → 卖家用 accept 把已售单 orderCost 改成 99999 → 确认收货/7 天自动确认后平台按 99999 入账卖家钱包，形成超付（合谋可套现）；反向改成 0/负数则打款异常落补偿表、或 adminForceRefund/autoApproveRefund 用 `item.getOrderCost()` 调 `refundWithOrderNum` 因 `amount>total` 返回 0 —— **渠道未退款但 ESC CAS 照样把 escrow 置 2(已退款)**（autoApproveRefund:1017-1025、adminForceRefund:1400-1413 都不检查返回值），货款滞留且状态谎报已退；
  3. `chatId` 不要求是 messageType=2 的出价消息、也不 parse 出价 JSON —— 任意一条普通文本消息（receiverId=自己）即可作为"出价"接受，价格与商品全凭请求参数；
  4. 改价后不重建 ES 索引（对比 updatePrice 有 indexSecondhandQuietly），搜索价格与实际不一致。
  权限面本身正确：`offerMsg.getReceiverId()==sellerId` 且 `item.getPublisherId()==sellerId` 双重校验，出价人（买家）无法自接受。
- 建议：accept 端强制 `OfferMessageCodec.parse(offerMsg.getMessageContent())` 且要求 messageType=2、itemId 与消息内 itemId 一致、newPrice==出价 price（或 ≥）；newPrice 走与 updatePrice 相同的 `>0 + scale≤2` 校验；CAS 加 `eq(orderState, 0)`（在售才可议价改价）+ 改价后重建索引；退款入口检查 `refundWithOrderNum` 返回值，非 1 不得把 escrow 置 2。

### V3-R1-3 [P1] APPEALING 状态可被发布者直接取消并自动退款 — 绕过仲裁且仲裁通道被永久关闭
- 文件:行
  - `server/feige-common/src/main/java/com/feige/common/enums/ErrandOrderState.java:54-56`（canCancel 包含 APPEALING）
  - `server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/ErrandOrderServiceImpl.java:321-338`（cancelErrand 的 wasPaid/riderNeverSettled 判定 + 自动退款）
  - 同文件 arbitrateErrand：仅接受 `orderState == APPEALING`
- 问题：状态机允许 `APPEALING → CANCELLED`（"申诉后取消"），cancelErrand 的守卫只有"finishTime 非空（骑手可能已结算）才拦截自动退款"。骑手在 ACCEPTED 后发起申诉（canAppeal 允许 ACCEPTED）等待仲裁期间，发布者可直接取消订单：finishTime==null → 自动原路退款给发布者，骑手已投入的履约分文未得；且订单进入 CANCELLED 后 `arbitrateErrand` 抛"仅申诉中的订单可仲裁"，该申诉案永久无法裁决。反向场景（FINISHED 后申诉、发布者自取消）守卫生效（finishTime 非空不退款），但同样是"取消压过仲裁"、仲裁案被吞，发布者资金卡在已付状态无处申诉。即申诉后取消没有与仲裁流程互斥的守卫。
- 建议：cancelErrand 对 APPEALING 状态拒绝用户侧取消（提示走仲裁），或取消时若存在未裁决申诉则把订单转入专用仲裁待决状态；至少在 arbitrateErrand 支持对 CANCELLED+有申诉记录的订单补裁。

### V3-R1-4 [P1] retryCancelledRefunds 缺 @SchedulerLock — 违背 #177 多实例定时任务约定
- 文件:行：`server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/ErrandOrderServiceImpl.java:451-455`
- 代码：
  ```java
  @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 1800000) // 30分钟
  public int retryCancelledRefunds() {
  ```
- 问题：项目已有 ShedLock 基础设施（`ShedLockConfig`，`@EnableSchedulerLock`），支付域三个定时任务均加了 `@SchedulerLock`（PaymentScheduledTasks:44/58/74），本次新增的对账重试任务未加。防双退本身不破（见 V3-R1-8 结论 1），多实例只是重复扫描 + 重复打日志 + 微信侧重复查询，但与项目既定约定不一致，且和缺少锁的 `SecondhandServiceImpl.autoApproveRefund`（存量问题）叠加放大。
- 建议：补 `@SchedulerLock(name = "errandRetryCancelledRefunds", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")`；顺手给存量 autoApproveRefund 补锁。

### V3-R1-5 [P2] GlobalExceptionHandler 全量透出 BusinessException.message 后，5 处调用点把下游/技术细节透给用户
- 文件:行：`server/feige-common/src/main/java/com/feige/common/exception/GlobalExceptionHandler.java:84-87`（新逻辑：凡带 message 的业务异常一律原样返回）
- 问题：机制本身符合本次意图（违禁词/校验详情直达前端），抽查全仓 698 处 `new BusinessException` 中 trade/payment/errand/content/controller 域约 50 处，绝大多数为干净的中文用户文案。以下调用点在"message 优先透出"后会把内部信息直接展示给用户：
  1. `PaymentServiceImpl.java:620` — `"虚拟支付下单失败: " + e.getMessage()`（微信/渠道 SDK 异常原文，含签名/请求细节）
  2. `PaymentServiceImpl.java:1004` — `"退款失败: " + e.getMessage()`（渠道退款异常原文；经卖家同意退款/管理端强退端点直达用户）
  3. `SecondhandServiceImpl.java:932` — `"退款失败: " + e.getMessage()`（卖家同意退款路径，同上）
  4. `WeChatController.java:133` — `"生成小程序码失败: " + errorJson`（微信 API 错误 JSON 原文）
  5. `MiniAppController.java:289` — `"发布页面失败: " + e.getMessage()`（管理端页面发布，内部渲染异常）
  6. `WalletServiceImpl.java:129` — 英文文案 `"rider not found"`（非中文用户消息）
  另有 `PaymentServiceImpl.validateBusinessStateForRefund`（1028/1047-1049）把内部状态码 `(escrowState=4)`、`(orderState=1)` 拼进用户消息 — 属低危技术语义透出。
  兼容性核查结论：全仓不存在"message 传 i18n key"的调用用法（无 `,\s*"[a-z]+\.[a-z]` 形态的 message），本次改动不破坏任何调用方；ErrorCode 枚举瘦身（删除 RATE_LIMIT_*/WS_*/COMMENT_* 等）后无残留引用，对应 HTTP_STATUS_MAP 同步删除，i18n 键文件同步清理，`validation.error` 等保留键在 4 个语言包中齐全。
- 建议：上述 5 处改为固定文案 + `e.getMessage()` 仅入日志；或对 `PAYMENT_FAILED` 段保留"i18n 优先"的白名单语义。

### V3-R1-6 [P2] isSuperAdmin 以 schoolId=0 哨兵推断平台超管 — school_id 为 NULL 的普通管理员被动升级为跨校超管
- 文件:行
  - `server/feige-common/src/main/java/com/feige/common/security/SecurityUtils.java:91-96`
  - `server/feige-web/src/main/java/com/feige/web/controller/AuthController.java:365-366`（`adminSchoolId = user.getSchoolId() != null ? user.getSchoolId() : 0`，JWT role 固定 "admin"）
- 问题：签发面收敛核查：ROLE_ADMIN 仅来自 adminLogin（userType==9 或 userType>=3 且命中 @Value 白名单）与普通登录/刷新中的 `resolveRole`（仅 userType==9，`UserServiceImpl.java:745-752`），门槛足够，JWT 经签名不可伪造 schoolId。风险在数据面：任何白名单/内置管理员只要 `users.school_id` 为 NULL（建号时漏配学校是常见数据缺口），登录后即被 `isSuperAdmin()` 判定为平台超管，在 AdminMonitorController:202、AdminScoreController:54、AdminInviteCodeController:44、AdminSevenDayController:44 获得跨校数据视野——权限来自数据缺失而非显式授予，无法审计。反向问题：userType==9 但 school_id>0 的内置管理员反而拿不到跨校视野（超管分支不可达的原问题在部分账号上仍存在）。AdminSchoolController 不受影响（类级 `@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")`，不用 isSuperAdmin；但注意学校增删对普通校级 ADMIN 开放，属存量问题）。
- 建议：平台超管改为显式标记（userType==9 专用或独立布尔列/白名单），schoolId=0 仅作展示兜底；对存量 userType>=3 且 school_id IS NULL 的账号做一次数据巡检。

### V3-R1-7 [P2] 议价 /offer 端点不校验商品存在性/在售/可议价，出价可指向任意商品与任意接收人
- 文件:行：`server/feige-web/src/main/java/com/feige/web/controller/SecondHandChatController.java:73-91`
- 问题：本次补了"出价必须携带 itemId"+服务端构造 JSON+parse 结构校验（防自由文本注入，正确），但 itemId 仅验非空：可对不存在/已售/未开启议价(negotiable=0)的商品出价，也可把出价发给与商品无关的任意用户（receiverId 与 item.publisherId 无关联校验）。伪造面核查：`/send` 通道控制器不透传 messageType（DTO 无该字段），WS 侧 `ChatWebSocketHandler:277` 硬编码 messageType=1，sendMessage 对非 2 值一律归一化为文本并强制 `OfferMessageCodec.parse` —— 客户端无法伪造 type=2 出价卡或借出价夹带文本（该路径已收口）。剩余为业务校验缺口。
- 建议：/offer 校验 itemId 存在且 orderState=0（可加 negotiable==1），receiverId 必须等于商品发布者。

### V3-R1-8 [P2] 取消退款兜底扫描的 7 天窗口 — 窗口外未退成功的款项滑出自动化
- 文件:行：`server/feige-course/../domain/errand/service/impl/ErrandOrderServiceImpl.java:455-459`（`ge(updateTime, now-7d)`）
- 问题：`retryCancelledRefunds` 只扫近 7 天 UPDATE 的 CANCELLED 单；渠道长时间故障（>7 天）恢复后，更早的未退款取消单不再被补退，只能人工。窗口内逻辑正确。
- 建议：窗口延长或对未退全款的 CANCELLED 单改为无限期扫描（数量可控：payState in(PAID,REFUNDING) 才入循环）。

---

## 专项核查结论（正确项一行带过）

1. **跑腿取消退款防双退**：正确。cancelErrand afterCommit → doRefundCancelledOrder 幂等（payState∈{PAID,REFUNDING} 才退、refundAmount>=total 跳过、金额 min(orderCost,剩余可退)），最终收敛到 `refundWithOrderNum` 的 `refundAmount + amount <= amount` DB 级 CAS（PaymentServiceImpl:924-933），afterCommit 与对账任务并发也只可能有一方通过 CAS；渠道调用失败重抛事务回滚（1001-1005），无"假已退"。CAS 取消(321-335)与 confirmFinish CAS(213-218) 状态条件互斥，无取消/完成双嬴。
2. **retryCancelledRefunds 扫描条件**：不会误伤骑手已入账单。骑手入账仅发生在 confirmFinish/arbitrate(继续履行)（均置 FINISHED+finishTime），CANCELLED 单不可能已入账；任务再加 `finishTime != null continue` 双保险。缺锁见 V3-R1-4，窗口见 V3-R1-8。
3. **二手 3→4 与自动退款定时器互斥**：正确。`autoApproveRefund` 实际查询为 `eq(escrowState,3).lt(appealTime,now-3d)`（SecondhandServiceImpl:1000-1006），state=4 被条件排除（非注释层面的排除），requestArbitration 的 CAS `eq(escrowState,3)→4` 与之互斥。但 adminForceRefund 对 4 的"放开"被支付层校验击穿（V3-R1-1）；`adminForceRelease` 对 {0,3,4} 的放款（CAS in(0,3,4)→1 + afterCommit 真实打款 + ESCROW_RELEASE 补偿）自洽正确。
4. **收藏 DB 化**：正确。DB 唯一键 uk(user_id,item_id) 事实源、物理 DELETE 判定转向 + DuplicateKeyException 幂等、favcount Redis 仅 best-effort 计数（全仓已无读取方，不存在脏读面）；isFavorited/pageUserFavorites/countItemFavorites 全走 DB。V34 表结构与 SecondhandFavorite 实体（ASSIGN_ID、无 deleted 列对齐物理删除）一致。
5. **浏览历史 @Async**：正确。调用方为 SecondhandController:72（接口代理调用，无自调用失效问题）；`@EnableAsync` + 默认 `taskExecutor`（CallerRunsPolicy，无静默丢弃）；`ON DUPLICATE KEY UPDATE view_time` 与 V34 唯一键匹配；generateOrderedId 作 PK，ODKU 命中时保留原 id 正确。
6. **相似推荐 SQL 与索引**：正确。`eq(orderKind)+eq(orderState,0)+orderCost BETWEEN` 与 V34 `idx_secondhand_kind_state_cost(order_kind,order_state,order_cost)` 列序完全匹配；LIMIT 经 1-50 整数收敛无注入。orderKind 为空的降级查询无法用该索引前缀（数据量小可接受）。
7. **降价 updatePrice**：正确。发布者校验 + CAS `eq(orderState,0)` + `>0`/scale≤2 收敛 + ES 重建；与购买/下架并发由 CAS 拦截。escrowState 逗号参数解析正确：`Integer::valueOf` 白名单数字，非数字抛 VALIDATION_ERROR(400)，值仅作为预编译 `in` 参数无注入面（未校验枚举范围属可接受的宽松）。
8. **V34/V35 迁移与实体**：一致。两迁移幂等模式正确（information_schema 预检 + PREPARE/EXECUTE），rollback 脚本齐备；实体字段/索引/唯一键全部对齐；MybatisPlusConfig 将 AI 两表移出租户拦截器的理由成立（异步线程无 RequestContextHolder）。ES：`ensureSecondhandIndex` 仅在索引不存在时建显式 mapping，新增 originPrice/negotiable/orderImg 依赖默认 dynamic 映射自动添加（float/long/text+keyword），不会索引失败、无 mapping 冲突；建议后续把三字段纳入显式 mapping（orderImg 会生成 text+keyword 双字段，属噪音而非故障）。

## 统计

| 级别 | 数量 |
|------|------|
| P0 | 2（V3-R1-1 仲裁退款被支付层拒绝、V3-R1-2 议价改价无守卫可致托管超付/退款状态谎报） |
| P1 | 2（V3-R1-3 申诉后取消绕过仲裁、V3-R1-4 对账任务缺 @SchedulerLock） |
| P2 | 4（V3-R1-5 message 透出泄漏点、V3-R1-6 schoolId=0 哨兵推断超管、V3-R1-7 /offer 业务校验缺口、V3-R1-8 退款窗口） |
| 合计 | 8 |

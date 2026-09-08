# R06 深度审查报告 — errand / trade 领域（feige-service/domain/errand + domain/trade）

- 审查范围：`server/feige-service/src/main/java/com/feige/service/domain/errand`（22 个 .java）与 `.../domain/trade`（20 个 .java），全部逐一完整 Read。
- Mapper XML：`server/feige-service/src/main/resources` 下**不存在任何 mapper XML**（仅 application-sharding.yml 与代码模板），全部 SQL 由 MyBatis-Plus Wrapper / `setSql("{0}")` 参数绑定构成，未发现 `${}` 字符串拼接 SQL 注入；唯一动态 SQL 是 `getRecommendations` 的 `wrapper.last("LIMIT " + safeSize)`，`safeSize` 为 int 且经 `Math.min/max` 钳制，安全。
- 结论以调用方核实为准（ErrandController / SecondhandController / PaymentController / PaymentServiceImpl / WalletServiceImpl / PaymentCallbackConsumer / SecurityConfig 均已交叉核对）。

---

### BUG-1 [P0] 跑腿订单无支付闭环：未支付订单可接单、完成后骑手钱包凭空入账（可提现）

- 文件/行号：
  - `server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/ErrandOrderServiceImpl.java:63`（`publishErrand` 置 `PENDING`）
  - 同文件 `:84`（`pageErrandList` 仅列出 `orderState = PENDING(0)`）
  - 同文件 `:114-120`（`acceptErrand` CAS 条件仅 `orderState = PENDING`，直接 `PENDING → ACCEPTED`）
  - 同文件 `:157-173`（`confirmFinish` 完成后 `walletService.addIncome(applicantId, ..., orderCost, ...)` 给骑手钱包入账全额）
- 现有代码片段：
  ```java
  .eq(ErrandOrder::getOrderState, ErrandOrderState.PENDING.getCode())
  .set(ErrandOrder::getOrderState, ErrandOrderState.ACCEPTED.getCode())
  ...
  walletService.addIncome(order.getApplicantId(), order.getId(), order.getOrderCost(), ...);
  ```
- 问题（机制+触发条件+后果）：
  1. 枚举语义 `ErrandOrderState.PENDING(0,"待支付")`、`PAID(1,"已支付")`，注释状态机要求 `PENDING→PAID→ACCEPTED`；但 `acceptErrand` 只要求 `PENDING` 即可接单，完全不校验是否已支付。
  2. 支付链路是死代码：`PaymentServiceImpl.fulfillBusinessOrder` 的 `case "ORDER"`（PaymentServiceImpl.java:1097-1105）靠 `ErrandOrder.orderPayNumber = orderNum` 反查订单，但**没有任何存活代码写入 `ErrandOrder.orderPayNumber`**（`createPayment` 的 `default` 分支不回写业务单号；唯一写入点 `ErrandOrderSaga.java:111` 标注 `@Deprecated` 且无调用方；`/api/internal/**` 被 SecurityConfig:113 `denyAll()`）。因此发布者即使付款也永远无法把订单推进到 `PAID`，实际线上流程＝发布（未付一分钱）→ 大厅可见 → 接单 → 确认完成 → 骑手 `balance/total_income` 直接增加 `orderCost`。
  3. 后果：任何注册用户 A 发布订单、用户 B（另一账号）接单、A 确认完成，B 的骑手钱包即产生真实平台负债（`WalletServiceImpl.addIncome` 直接 `balance = balance + amount`），B 可走 `withdraw` 微信转账提现——**凭空铸造资金**。`commissionAmount/riderIncome` 字段全程未参与。
- 修复：
  1. `createPayment` 为跑腿订单（如 bizType `ORDER/ERRAND`）按 bizId 回写 `orderPayNumber`（参照 SECONDHAND 分支的 CAS 认领写法）；
  2. `acceptErrand` CAS 条件改为 `.eq(orderState, PAID)`（大厅 `pageErrandList` 同步改为列出 `PAID`）；
  3. `confirmFinish` 打款前校验该订单存在已支付 PayRecord（金额一致），否则拒绝完成；
  4. 过渡期至少：`acceptErrand` 拒绝 `PENDING` 未支付订单并下线骑手入账逻辑，防止继续铸币。

### BUG-2 [P1] 二手担保退款全链路自锁：escrowState=3 时一切退款路径必然失败，货款永久滞留

- 文件/行号：
  - `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java:676`（`approveRefund`）、`:762`（`autoApproveRefund` 定时任务）、`:1062`（`adminForceRefund`）
  - `server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java:853-866`（`validateBusinessStateForRefund`）
- 现有代码片段（PaymentServiceImpl）：
  ```java
  if (item != null && item.getEscrowState() != null) {
      if (item.getEscrowState() != 0) {
          throw new BusinessException(..., "当前担保交易状态不允许退款(escrowState=" + item.getEscrowState() + ")...");
      }
  }
  ```
- 问题：退款流程自身要求先 `requestRefund` 把 `escrowState` 0→3（SecondhandServiceImpl:624-633），随后 `approveRefund`/`autoApproveRefund`/`adminForceRefund(3,4)` 才会调用 `paymentService.refundWithOrderNum`；但该方法内的 `validateBusinessStateForRefund` 对 SECONDHAND 订单**仅放行 `escrowState == 0`**，状态为 3/4 时直接抛异常 → `approveRefund` 捕获后转抛 PAYMENT_FAILED（卖家同意退款 100% 失败）；`autoApproveRefund` 每小时重试、每次失败（买家 3 天后永远等不到自动退款）；`adminForceRefund` 对 3/4 状态同样直接抛出。买家的钱在 `escrowState=3` 下无任何可用退款出口（`/v1/payment/refund` 也被同一校验拦截），资金永久滞留。`linkRefundToBusiness`（:873-885）同样只处理 0→2，佐证状态 3 的退款从未被打通。
- 修复：`validateBusinessStateForRefund` 放行 `escrowState in (0, 3)`（退款申请中本就是待退款态），`linkRefundToBusiness` 的 CAS 改为 `.in(escrowState, 0, 3)`；`adminForceRefund` 对 4（仲裁）态同理放行或在 payment 层加仲裁白名单。

### BUG-3 [P1] confirmFinish 同事务吞 addIncome 异常 → rollback-only 提交失败，订单永久卡在“已接单”

- 文件/行号：
  - `server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/ErrandOrderServiceImpl.java:158-173`
  - `server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/WalletServiceImpl.java:71-78`
- 现有代码片段：
  ```java
  try {
      walletService.addIncome(order.getApplicantId(), ...);   // @Transactional(REQUIRED)，加入同一事务
  } catch (Exception e) {
      messageProducer.sendPaymentCallbackMessage(order.getId(), "RIDER_INCOME_COMPENSATE"); // 吞掉异常继续提交
  }
  ```
- 问题：`addIncome` 是独立 Spring 代理 bean 且 `@Transactional(rollbackFor=Exception.class)`、传播级别 REQUIRED，会**加入 confirmFinish 的同一事务**。当接单者没有骑手档案时（`ErrandRider rider = getRiderByUserId(userId); if (rider == null) throw NOT_FOUND`），异常穿过 addIncome 的事务拦截器会把共享事务标记 `rollback-only`；外层 catch 吞掉异常并发出 MQ 补偿消息后正常返回，提交时抛 `UnexpectedRollbackException` → **整个事务回滚**（前面的 CAS 置 FINISHED 一并回滚），发布者收到 500。事后 MQ 补偿 `handleRiderIncomeCompensate`（PaymentCallbackConsumer.java:262）又因订单非 FINISHED 拒绝打款。触发条件（接单者非骑手）在当前代码下必然发生（acceptErrand 无骑手校验，见 BUG-4）：此类订单**永远无法确认完成**，且卡在 ACCEPTED 可被申诉/取消，状态混乱。
- 修复：打款移出主事务（参照 `SecondhandServiceImpl.confirmReceipt` 的 afterCommit 模式），或 `addIncome` 改 `REQUIRES_NEW`；同时对打款失败路径保留补偿消息但把订单推进 FINISHED 的逻辑与事务解耦。

### BUG-4 [P1] acceptErrand/assignRider 不校验骑手资质；addIncome 不校验审核/封禁状态

- 文件/行号：
  - `server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/ErrandOrderServiceImpl.java:104-130`（acceptErrand 仅查 `publisherId != userId`）
  - 同文件 `:277-296`（assignRider 同样不校验）
  - `server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/WalletServiceImpl.java:77-89`（addIncome 仅要求存在 ErrandRider 记录）
- 问题：① 任何普通用户（从未申请骑手）都能接单 → 直接触发 BUG-3 的完成卡死；② 已申请但 `auditState=0`（待审核）甚至 `auditState=2`（被拒绝）、`isBanned=1` 的账号，只要存在 ErrandRider 行，`addIncome` 照常加钱——封禁骑手在接单与结算两个环节都无拦截（withdraw 有封禁校验，收入环节没有）；③ `assignRider`（用户侧不可达，denyAll）与管理端 `AdminErrandController.assignRider` 均不校验 `riderId != publisherId`，管理端把发布者指派为骑手后可自接自付。
- 修复：`acceptErrand` 接单前校验 `ErrandRider.auditState == 1 && isBanned == 0`；`addIncome` 结算时二次校验审核与封禁状态；`assignRider` 增加 `riderId != publisherId` 校验。

### BUG-5 [P1] updateStatus 允许卖家释放“已预订未支付”商品且支付回调不校验付款人，资金错挂他人预订

- 文件/行号：
  - `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java:269-271`（状态机 `case 1 -> to == 0 || to == 2`）、`:221-247`（updateStatus 仅校验 publisher 身份，不清 `orderPayNumber`）
  - `server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java:1141-1157`（回调履约 CAS 只看 `orderState==1 && escrowState null/-1`，不比对付款人）
- 问题（触发时序）：买家 A 下单（orderState=1, applicantId=A），A 创建支付（`orderPayNumber=P_A` 写入商品行，escrowState 仍为 NULL）→ 卖家调用 `PUT /v1/secondhand/{id}/status` 把 1→0（合法转换，但 `orderPayNumber` 未清）→ 买家 B 下单（CAS 0→1 成功，applicantId=B，`orderPayNumber` 仍是 P_A）→ A 完成微信支付，回调 `fulfillBusinessOrder(P_A)`：按 P_A 查到该商品、CAS 命中 B 的预订 → `escrowState=0, orderState=2`，**applicantId 仍是 B**。后果：A 付了钱却既不能 `confirmReceipt`（要求 applicantId==A）也不能 `requestRefund`（同样要求 applicantId==A），而 B 可以对 A 付款的商品确认收货放款给卖家。资金与货权完全错位。
- 修复：① 回调履约 CAS 增加 `.eq(applicantId, record.getUserId())`（付款人必须仍是预订人），不命中时走自动退款；② `createOrder` CAS 释放/重下单时清空残留 `orderPayNumber`；③ `updateStatus` 对 `orderState==1 && orderPayNumber 非空` 的在途预订禁止 1→0（或先走支付关单）。

### BUG-6 [P1] releaseExpiredOrders 与在途支付竞态：释放清空 orderPayNumber，支付回调静默丢单

- 文件/行号：
  - `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java:564-598`（`.eq(orderState,1).isNull(escrowState).lt(startTime, -30min)` → 释放并 `.set(OrderPayNumber, null)`）
  - `server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java:1130-1158`（回调按 `orderPayNumber = orderNum` 反查，查不到则静默跳过）
- 问题：`escrowState` 只在**支付回调**时写入，`createPayment` 创建预支付单时不写。买家在第 29 分钟发起支付、回调在第 31 分钟到达（或用户拉起收银台后慢速支付）时：释放定时任务看到 `orderState=1 && escrowState IS NULL` 成立，CAS 释放回在售并**清空 orderPayNumber/applicantId**；随后回调按 orderNum 反查商品得 `null` → `secondhandItem == null` 分支静默 return，PayRecord 已置 PAID。后果：买家微信扣款成功、商品却回到在售被他人买走、担保关系从未建立，只能靠买家手动拿着 orderNum 调 `/v1/payment/refund` 兜底，普通前端流程无此引导。
- 修复：释放条件排除已有支付单的商品（`.isNull(orderPayNumber)` 加入查询与 CAS）；或释放前查询 PayRecord（orderNum=orderPayNumber 且 PENDING）存在则跳过并缩短/延长相应宽限；回调反查失败时对已支付 PayRecord 自动原路退款而非静默跳过。

### BUG-7 [P1] 二手 ES 索引零写入：ES 可用时搜索恒为空，ES 故障时反而正常

- 文件/行号：
  - `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java:170-176`（`publishSecondhand` 落库后无任何 ES 同步）、`:1079-1092`（`esSearch`）
  - `server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/EsSearchServiceImpl.java:394`（`indexSecondhand`）、`:424`（`deleteSecondhand`）— 全仓库 grep 确认**无任何生产调用方**（`EsIndexConsumer` 只处理内容域索引）
- 问题：`/v1/secondhand/search`（SecondhandController.java:454）走 `secondhandService.esSearch`：`esSearchService.isAvailable()` 为 true 时查询 `feige_secondhand` 索引，但发布、擦亮、售出、下架全程无人写入/删除该索引 → 索引永远为空（或残留手工测试数据），搜索功能在生产（ES 健康）环境恒返回空列表；ES 宕机时降级 DB like 反而能搜到。典型“ES 同步不一致”结构性缺失。
- 修复：`publishSecondhand`/`bumpItem` 后调用 `indexSecondhand(item)`（可经 MQ 异步），`updateStatus` 到 SOLD/REMOVED 及商品删除时调用 `deleteSecondhand(id)`；并补一次全量重建索引的运维任务。

### BUG-8 [P2] 积分兑换每用户限购仍是 count-then-act，并发可突破 limitPerUser

- 文件/行号：`server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/ExchangeServiceImpl.java:67-77`
- 现有代码片段：
  ```java
  // Bug #213修复: 使用CAS原子方式检查并占用兑换名额，消除TOCTOU窗口
  Long userExchangedCount = exchangeRecordMapper.selectCount(...);
  if (item.getLimitPerUser() != null && userExchangedCount >= item.getLimitPerUser()) { throw ...; }
  ```
- 问题：注释声称已用 CAS 消除 TOCTOU，实际仍是先 `selectCount` 再判断的 check-then-act，限购名额并没有被“原子占用”。同一用户并发发起 N 个兑换请求，全部读到 `count=0 < limit`，均可通过校验并完成兑换（库存 CAS 与积分 CAS 只防超卖/超扣，不防限购）。后果：限购形同虚设，热门低成本商品被同一用户超额兑换。
- 修复：为 `bbs_exchange_record(user_id, item_id, seq)` 建唯一约束并用 `limitPerUser` 序号占位；或用 Redis `INCR` 原子计数器先占名额（失败回滚库存/积分），兑换记录落库失败时递减。

### BUG-9 [P2] 跑腿评价功能不可达且与骑手评分脱节；幂等存在并发窗口

- 文件/行号：
  - `server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/ErrandOrderServiceImpl.java:342-382`（`rateErrand`）、`:388-393`
  - `server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/ErrandRiderServiceImpl.java:111-127`（`updateRating`）
- 问题：① `rateErrand/getRatingsByOrderId` 在 feige-web 全部 Controller 中**无任何入口**（grep 零命中），整个“BUG-P2-24 评价系统”对外不可达；② 即使接入，`rateErrand` 只插 `bbs_errand_rating`，从不调用 `ErrandRiderService.updateRating`（该方法全仓库亦无生产调用方），骑手 `rating` 恒为申请时的 5.0，评分体系名存实亡；③ 幂等靠“先 selectOne 后 insert”，并发双击可插入两条同单评价（无唯一索引约束佐证，docker/mysql/init 下无该表 DDL）；④ 一旦接线还需注意 `updateRating` 公式 `(oldRating*totalOrders + rating)/(totalOrders+1)` 与 `addIncome` 中 `total_orders` **先 +1** 的时序存在权重 off-by-one（oldAvg 实际只覆盖 totalOrders-1 单）。
- 修复：Controller 暴露评价接口；`rateErrand` 事务内调用 `updateRating(rider.getId(), score)` 并修正权重为 `totalOrders-1`；`bbs_errand_rating(order_id, rater_id)` 建唯一索引兜底。

### BUG-10 [P2] 二手交易评价无一次性约束，可无限覆盖重评

- 文件/行号：`server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java:852-886`
- 问题：`submitReview` 仅校验 `escrowState==1` 与身份，随后的 UPDATE 直接覆盖 `order_buyer_rating/order_seller_review` 等字段，无“已评价”拦截（`hasReviewed` 只是一个查询接口供前端展示）。任何一方可在交易完成后反复改写评分/评语（例如被差评后协商刷分、或恶意反复改动），`getItemReviews`/`getSellerCredit`（好评率、平均分）随之被操纵。
- 修复：UPDATE 增加 CAS 条件 `.isNull(orderBuyerRating)`（或 `= 0`），影响行数为 0 时抛“已评价过”；确需改评的走独立的有限次修改通道。

### BUG-11 [P2] bumpItem（擦亮）更新 updateTime 但列表按 createTime 排序，功能无效

- 文件/行号：
  - `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java:1160-1174`（注释“更新 updateTime 使其在列表排序中靠前”）
  - 同文件 `:108-115`（`pageSecondhandWithPrice` 默认 `orderByDesc(CreateTime)`，`getRecommendations` 也按 `readNum+createTime` 排序）
- 问题：擦亮只刷新 `update_time`，而商品大厅/推荐排序均不使用 `update_time`，因此消耗 24h 冷却后商品排名纹丝不动——付费/运营语义的“擦亮”是空操作（仅 DB 写放大）。且 `bumpItem` 是“先查后占 Redis 冷却键”，占位成功后若 DB 更新失败，冷却已被消耗（小概率）。
- 修复：排序键改为 `updateTime`（列表与推荐同步），或擦亮直接 `setSql("create_time = NOW()")`；DB 更新放在 Redis 占位成功之后并用事务保证，失败时删除冷却键。

---

## 已覆盖文件清单

**errand 域（22 个，全部逐行 Read）**
1. domain/errand/entity/ErrandOrder.java
2. domain/errand/entity/ErrandRating.java
3. domain/errand/entity/ErrandRider.java
4. domain/errand/entity/RiderBalanceRecord.java
5. domain/errand/entity/TaskChat.java
6. domain/errand/entity/TaskOrder.java
7. domain/errand/entity/TaskOrderApplicant.java
8. domain/errand/mapper/ErrandOrderMapper.java
9. domain/errand/mapper/ErrandRatingMapper.java
10. domain/errand/mapper/ErrandRiderMapper.java
11. domain/errand/mapper/RiderBalanceRecordMapper.java
12. domain/errand/mapper/TaskOrderApplicantMapper.java
13. domain/errand/mapper/TaskOrderMapper.java
14. domain/errand/package-info.java
15. domain/errand/service/ErrandOrderService.java
16. domain/errand/service/ErrandRiderService.java
17. domain/errand/service/RiderBalanceRecordService.java
18. domain/errand/service/TaskOrderService.java
19. domain/errand/service/impl/ErrandOrderServiceImpl.java
20. domain/errand/service/impl/ErrandRiderServiceImpl.java
21. domain/errand/service/impl/RiderBalanceRecordServiceImpl.java
22. domain/errand/service/impl/TaskOrderServiceImpl.java

**trade 域（20 个，全部逐行 Read）**
23. domain/trade/entity/ExchangeItem.java
24. domain/trade/entity/ExchangeRecord.java
25. domain/trade/entity/SecondHandBalanceRecord.java
26. domain/trade/entity/SecondHandChat.java
27. domain/trade/entity/SecondHandRider.java
28. domain/trade/entity/Secondhand.java
29. domain/trade/entity/SecondhandItem.java
30. domain/trade/entity/SecondhandOrder.java
31. domain/trade/entity/UserSecondHand.java
32. domain/trade/mapper/ExchangeItemMapper.java
33. domain/trade/mapper/ExchangeRecordMapper.java
34. domain/trade/mapper/SecondHandChatMapper.java
35. domain/trade/mapper/SecondhandMapper.java
36. domain/trade/package-info.java
37. domain/trade/service/ExchangeService.java
38. domain/trade/service/SecondHandChatService.java
39. domain/trade/service/SecondhandService.java
40. domain/trade/service/impl/ExchangeServiceImpl.java
41. domain/trade/service/impl/SecondHandChatServiceImpl.java
42. domain/trade/service/impl/SecondhandServiceImpl.java

**Mapper XML**：`server/feige-service/src/main/resources`（及全 server 树）不存在 errand/trade 相关 mapper XML；SQL 全部为 MyBatis-Plus Wrapper，未发现 `${}` 注入点。

**交叉核对（非范围文件，仅用于自证）**：ErrandController、SecondhandController、PaymentController、AdminErrandController、ErrandInternalController、SecurityConfig（/api/internal denyAll）、PaymentServiceImpl（createPayment/refundWithOrderNum/validateBusinessStateForRefund/fulfillBusinessOrder/linkRefundToBusiness）、WalletServiceImpl（addIncome）、PaymentCallbackConsumer（handleRiderIncomeCompensate）、ScoreRecordServiceImpl（redeemScore）、ErrandOrderSaga（@Deprecated）、ErrandOrderState/TaskOrderState/SecondhandStatus 枚举、EsSearchServiceImpl（indexSecondhand 零调用方）、ErrandRider 相关测试调用。

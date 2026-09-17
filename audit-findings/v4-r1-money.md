# V4-R1 第四轮交叉复审 — v3 资金链路修复波（server/）

复审对象：`git diff 20ce366..HEAD -- server/`（议价 OfferMessageCodec/messageType 透传、acceptOfferAndUpdatePrice 四重核验、仲裁通道 allowArbitrationEscrow、退款返回值检查、APPEALING 禁取消、retryCancelledRefunds+30天、GlobalExceptionHandler 文案、/offer 前置校验、评分 my-rating、escrowState 参数）。
方法：逐 hunk 读完整方法 + 全仓 Grep 调用方核对。只读复审，未修改任何源文件。

---

### V4-R1-1 [P1] 管理端取消入口可取消 APPEALING 订单，绕过 V3-R1-3 "仲裁唯一出口"不变量
- 文件: `server/feige-web/src/main/java/com/feige/web/controller/admin/AdminErrandController.java:147-162`
- 代码:
```java
boolean success = errandOrderService.update(
        new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, id)
                .ne(ErrandOrder::getOrderState, ErrandOrderState.CANCELLED.getCode())
                .set(ErrandOrder::getOrderState, ErrandOrderState.CANCELLED.getCode()) ...);
```
- 问题: V3-R1-3 在 `cancelErrand`(ErrandOrderServiceImpl.java:320-333) 与 `ErrandOrderState.canCancel()` 中封堵了用户侧 APPEALING→CANCELLED，注释明确 "APPEALING 的唯一出口是仲裁裁决"。但管理端 `/v1/admin/errands/{id}/cancel` 仅做 `ne(orderState, CANCELLED)`，可直接把 APPEALING(7)（以及 FINISHED(5)、EXCEPTION(99)）打成 CANCELLED：① `arbitrateErrand`(ErrandOrderServiceImpl.java:528-530) 随后必抛 "仅申诉中的订单可仲裁"，申诉案被永久吞掉——正是 V3-R1-3 要消灭的场景在管理端复活；② 管理端取消不触发退款、不通知骑手，买家退款只能依赖 30 分钟后的 retryCancelledRefunds 兜底（finishTime==null 且 PAID 时），骑手已投入的履约静默归零，无仲裁判责记录。
- 建议: 管理端取消同样收敛到状态白名单（PENDING/PAID/ACCEPTED，或显式拒绝 APPEALING 并提示走 `/arbitrate`）；APPEALING 单如需强制关闭只能经 arbitrateErrand 裁决出口。FINISHED/EXCEPTION 亦不应被该入口无差别取消。

### V4-R1-2 [P1] retryCancelledRefunds 的 `ORDER BY update_time DESC LIMIT 50` 会饿死更早的未退款取消单，30 天后静默滑出窗口
- 文件: `server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/ErrandOrderServiceImpl.java:474-516`
- 代码:
```java
List<ErrandOrder> cancelledOrders = list(new LambdaQueryWrapper<ErrandOrder>()
        .eq(ErrandOrder::getOrderState, ErrandOrderState.CANCELLED.getCode())
        .ge(ErrandOrder::getUpdateTime, since)
        .orderByDesc(ErrandOrder::getUpdateTime)
        .last("LIMIT 50"));
```
- 问题: V3-R1-8 的注释称"已退全款的单在内存中即跳过"——属实，但跳过不掉数据库排名：退款只更新 PayRecord，不回写 ErrandOrder.updateTime，已退全款的 CANCELLED 单永远留在 30 天扫描集里且按 updateTime DESC 恒排最前。一旦 30 天窗口内 CANCELLED 单超过 50 笔（校园跑腿量级下完全可能），最新 50 笔恒占扫描名额，排名 51+ 的"退款失败待重试"单整窗无人扫描，直到 `ge(updateTime, since)` 边界把它永久踢出——自动化补退从此失效，且跳过路径零日志（仅 doRefundCancelledOrder 失败时打一次 error），完全静默。另注：lockAtMostFor=PT10M，而 50 笔 × 渠道退款调用（每次可达 30s 级超时）最坏 ~25min，锁可能先于执行过期导致多实例并发（资金安全由 CAS 兜底，但与 V3-R1-4 加锁初衷不符）。
- 建议: 排序改 `orderByAsc(updateTime)`（最老的未退优先），或扫描条件追加"未退全款"过滤（与 PayRecord 联表/先查 payState in(PAID,REFUNDING) 的 orderNum 集合）；对跳过/饿死情况输出 warn 日志；lockAtMostFor 覆盖最坏批耗时（或收窄批大小）。

### V4-R1-3 [P2] adminForceRefund 在无支付单号时跳过渠道退款、直接把 escrow 置 2（假退款态）
- 文件: `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java:1446-1468`
- 代码:
```java
if (item.getOrderPayNumber() != null && !item.getOrderPayNumber().isEmpty()) {
    int refundResult = paymentService.refundWithOrderNum(item.getOrderCost(), item.getOrderPayNumber(), true);
    ...
}
// 直接落 CAS in(0,3,4)→2
```
- 问题: orderPayNumber 为空时整段渠道退款被跳过，escrow 仍被 CAS 置 2(已退款)。卖家同意入口 approveRefund 对同一情形是显式拒绝（:924-926 "订单无支付单号，无法退款"），两个入口语义不一致；托管中(0)/仲裁中(4)且缺支付单号的异常数据一经管理员点击"强制退款"即被判已退款，买家货款无从追索。V3 修复只给该 hunk 加了返回值 0 防御，未补这个前置缺口。
- 建议: 与 approveRefund 对齐——escrow in(0,3,4) 且无 orderPayNumber 时抛业务异常转人工，禁止落"已退款"终态。

### V4-R1-4 [P2] 出价消息无"已处理"标记，同一出价可被反复接受
- 文件: `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondHandChatServiceImpl.java:195-239`
- 问题: acceptOfferAndUpdatePrice 四重核验全部通过后不改写出价消息状态（无 consumed/accepted 标记），也不存在撤回出价入口。同一 chatId 在商品仍处 orderState=0 期间可无限次 accept——每次都过四重核验、每次 updatePrice CAS 都命中（设同一价格）、每次都给买家发一条"卖家已接受您的出价"。资金安全：改价是等值 set，无累计效应，买家下单后二次 accept 会被 updatePrice 的 `eq(orderState,0)` 拦下——无超付/双扣面，仅重复通知噪音与语义瑕疵。
- 建议: accept 成功后将出价消息置已处理（如新增 readState 之外的处理位或直接复用 state），重复 accept 返回幂等成功。

### V4-R1-5 [P2] /offer 缺出价上限与收件人校验，且二手聊天三个写入口全部无 @RateLimit
- 文件: `server/feige-web/src/main/java/com/feige/web/controller/SecondHandChatController.java:36-129`
- 问题: ① `/offer` 只校验 `offerPrice > 0`（无上限、无 scale 校验在控制器层——scale 由 sendMessage 内 OfferMessageCodec.parse 兜底，但**上限没有**：买家可发出价 10^9 的卡片，accept 端 validateOfferPrice(≤10000) 保证它永不可被接受，仅制造垃圾卡片）；② `/offer` 不校验 `receiverId == item.publisherId`，可对任意用户发出价消息（sendMessage 仅拦自发自收），构成定向骚扰面；③ `/send`、`/offer`、`/item-card` 均无 `@RateLimit`，而同类端点 ChatController(chat-send 等)与 SecondhandController(/{id}/price) 都有——每次调用落库两行，可被刷库。重复发送相同出价无任何去重。
- 建议: /offer 增加 ≤10000 上限（与 accept 对齐）；校验 receiverId 等于商品发布者；三个写入口补 @RateLimit(MODERATE)；可加"同买家同商品同价未处理出价去重"。

### V4-R1-6 [P2] autoApproveRefund（二手超时自动退款定时任务）缺 @SchedulerLock
- 文件: `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java:1009-1012`
- 问题: `@Scheduled(fixedDelay=1h) + @Transactional`，无 ShedLock。V3-R1-4 给 retryCancelledRefunds 补锁时注释声称"对齐 PaymentScheduledTasks 既有约定"，但同属资金链路的 autoApproveRefund 恰恰没有锁——多实例部署时重复扫描 escrow=3 超时单。资金无双退风险（refundWithOrderNum 内 refundAmount CAS + 渠道幂等），但会产生重复渠道调用、重复订阅消息与日志噪音，且与声称的约定不一致。
- 建议: 补 `@SchedulerLock(name="secondhandAutoApproveRefund", lockAtMostFor="PT10M", lockAtLeastFor="PT1M")`。

### V4-R1-7 [P2] escrowState 参数解析为"任意整数"而非白名单（与修复描述不符）
- 文件: `server/feige-web/src/main/java/com/feige/web/controller/SecondhandController.java:206-218`
- 代码:
```java
.map(Integer::valueOf).toList();  // 无 0-4 白名单
```
- 问题: 注释宣称白名单实现，实际接受任意整数（如 `-1`、`999`、重复值）。注入面为零（Integer 参数化查询），越界值只是空结果页，无资金/越权影响；但非法枚举值静默返回空列表而非 400，排障体验差。空串→null 不过滤、含空格 trim、空片段过滤、"1,,2"容错——均正确。
- 建议: 解析后 `filter(v -> v >= 0 && v <= 4)`，越界值抛 VALIDATION_ERROR（或静默剔除，二选一并写入接口文档）。

---

## 核查为正确的项（一行带过）

1. **OfferMessageCodec 注入面** — build 仅服务端 Jackson 构造（转义保证），parse 校验 type=offer/price>0/scale≤2；`/send` 控制器不拷贝 DTO.messageType（实体 `private int messageType` 默认 0，无 unboxing NPE），type=2 只能由 `/offer` 服务端构造产生，type=10 有独立 sendItemCard 通道——归一化白名单绕过面封闭（SecondHandChatServiceImpl.java:42-45 测试覆盖 type=7→文本）。
2. **渲染侧无 XSS** — 小程序 `pages/chat/index.vue:84,127` 经 `offer.utils.ts parseOfferContent`（仅取 price/itemId，回退原文本）+ `{{ }}` 文本插值渲染，无 rich-text/raw-HTML 节点。
3. **acceptOfferAndUpdatePrice 并发** — 校验与改价之间的商品状态变化由 `updatePrice` 重读 + `eq(orderState,0)` CAS 兜底；该 CAS 与 `createOrder` 的 `eq(orderState,0)` 0→1 CAS 同键互斥（先到先得，败方抛异常整体回滚），"改价瞬间按旧价下单"不成立；无撤回出价入口故"出价被撤"不存在；买家实付金额在 orderState≠0 后不可再变（executeEscrowPayment 取值安全）。
4. **金额上限对齐** — validateOfferPrice 的 10000 与 `WalletServiceImpl.withdraw` 单笔限额 10000（WalletServiceImpl.java:121）一致，注释属实。
5. **allowArbitrationEscrow 调用方核对** — 全仓 Grep：3 参重载唯一调用方 `SecondhandServiceImpl.adminForceRefund:1447`，无误传；其余 8 处（approveRefund:929 / autoApproveRefund:1029 / cancelErrand:435 / retryCancelledRefunds:503 / PaymentController:104 / PaymentInternalController:78 / VipServiceImpl:199 / refundByTianQue 两处降级:1319,1392）全走 2 参（escrow=4 拒绝）。
6. **买家主动退款链畅通** — requestRefund 仅 CAS 0→3；approveRefund/autoApproveRefund 走 2 参重载放行 escrow=3；`/v1/payment/refund` 直退在 escrow=4 被拒、escrow∈{0,3} 放行——封堵仲裁期自助退款的同时未误伤合法退款。
7. **退款返回值分支完备** — 语义 0=未受理/1=成功/2=已全额退；approveRefund（==0 抛回滚，catch(BusinessException) 先于 catch(Exception) 保序）、autoApproveRefund（==0 保持 3 + 落人工补偿 + continue）、adminForceRefund（==0 抛回滚保仲裁态）三分支齐全；1/2 统一落 `in(0,3)→2` CAS + isAlreadyRefunded 幂等放行。
8. **ESCROW_REFUND 一致性** — 手工补偿去重键（orderNum+compType+status=0）合理；`findPending` 的 `notIn(MANUAL_ONLY_COMP_TYPES)`（PaymentCompensationServiceImpl.java:73）自动排除新增的 ESCROW_REFUND，不会挤占 50 条自动补偿批。
9. **APPEALING 其余取消入口** — 用户取消 cancelErrand 显式拦截 + canCancel 双保险；超时任务 cancelExpiredOrders 仅扫 `eq(orderState, PENDING)`（APPEALING 天然不在扫描集）；arbitrateErrand CAS `eq(APPEALING)` 7→5/7→10 唯一出口——除 V4-R1-1 的管理端入口外均正确。
10. **GlobalExceptionHandler** — 删除的 4 个 HTTP_STATUS_MAP 项（10005/10008/20006/30001）与 4 个 i18n 文件 35 键均为死代码：ErrorCode 枚举无这些常量、全仓无 raw-int 抛出、无残留引用（已逐一 Grep 验证）；log.warn 保留异常原文 + traceId（:52-53），resolveI18nMessage 自定义消息优先（:85-87）——运维排障信息无损、用户文案收口。
11. **escrowState 解析安全性** — Integer.valueOf 参数化查询无注入；非法输入 VALIDATION_ERROR(80001)→前缀 8→HTTP 400；空串/缺省→null 不过滤。
12. **retryCancelledRefunds 锁名** — `errandRetryCancelledRefunds` 与全仓既有 7 个锁名（paymentRetryCompensations/paymentErrandReconcile/paymentCloseExpired/syncLikeRecords/pageTemplateReleaseOutbox/expireAllExpiredVips/processPendingDeletions）无冲突；30 天窗口生效（:473）。
13. **/offer 校验顺序与扣费** — 商品存在/在售/negotiable 校验在构造与落库之前（先校验后写入）；议价/聊天全链路无积分扣减调用（全文件无 score/point 触点），"出价失败不扣费"成立。

---

## 统计

| 级别 | 数量 | 编号 |
|---|---|---|
| P0 | 0 | — |
| P1 | 2 | V4-R1-1（管理端取消吞仲裁案）、V4-R1-2（补退任务 LIMIT 50 饿死） |
| P2 | 5 | V4-R1-3 ~ V4-R1-7 |

v3 修复波 9 个专项全部核查：7 项修复本体判定正确（含注入面、并发 CAS、调用方核对、死代码清理），未发现修复本身引入的资金损失级（P0）缺陷；2 个 P1 均为修复未覆盖到的相邻入口/配套缺陷。

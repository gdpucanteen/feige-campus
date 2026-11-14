# B2-commerce 模块静态审查报告（L1 逐行静态）

切片：`server-v2/feige-commerce/src/main`（154 个主源文件，约 21.6k 行）。测试文件不在本切片。
口径：首批四线同开（二手/跑腿/论坛/会员付费），P0 取最严；骑手=自营校内兼职；不做真实扣款/退款打款。
**覆盖：完整读 154 / 部分读 0 / 未读 0。** ledger 逐文件记录 read_to_line；端口接口为契约声明（无实现逻辑），小枚举/值对象已逐一过。

## 1. 业务域边界（本模块承载什么）

```
feige-commerce
├─ trade/（二手闲置）
│   ├─ SecondhandListing   商品：REVIEWING/ON_SALE/LOCKED/SOLD/REMOVED/REJECTED
│   ├─ SecondhandOffer      议价：PENDING→ACCEPTED/REJECTED/CONSUMED/EXPIRED
│   ├─ SecondhandOrder      订单五轴：主流程(TradeOrderState)+付款(PaymentState)+担保(TradeEscrowState)+发货(TradeShippingState)+结算(SettlementState)
│   └─ fee/settlement       佣金快照 SecondhandFeeSnapshot + SecondhandFeeCalculator
├─ errand/（跑腿）
│   ├─ ErrandOrder          单轴主态(ErrandOrderState)+付款/结算轴；RiderProfile/资格/资质
│   ├─ 履约：取货/送达证据、收货码、定位轨迹、SLA 救援、交接、评价、催单、隐私窗口
│   └─ 来源联动 ErrandSource（挂到二手订单）
├─ policy/                  二手全局设置/费率/会员权益/发布决策
├─ support/                 共享枚举、Invariant、StateMove、Supervision、超时策略
├─ port/                    仓储/资金/通知/事件/支付端口（实现模块外）
└─ config/                  CommercePolicy（费率/超时/重试窗）+ 装配
```

**在本模块的能力**：二手发布/编辑/上下架/审核、议价、下单/支付/发货/收货/评价、退款/仲裁/放款、会员购买与权益激活；跑腿下单/抢单/取货/送达/收货码完成/超时自动完结/争议/骑手违约/结算、二手单叫跑腿代取的关联。
**不在本模块**：支付渠道真实扣款退款（SettlementCommandPort 外部资金上下文）、MQ 投递实现、通知渲染、DB SQL/事务传播实现、成长积分（GrowthEventPort 外部）。

## 2. 状态机逐状态审

### 二手主流程 TradeOrderState（domain/trade/TradeOrderState.java）
合法迁移在枚举 `canMoveTo` 内集中声明，聚合方法 `requireConditional` 强校验 `version==expectVersion && state==expectedState && canMoveTo(target)`。
- CREATED→RESERVED/CANCELLED/CLOSED；RESERVED→PAID/CANCELLED；PAID→SHIPPED/CANCELLED；SHIPPED→COMPLETED/CANCELLED；CANCELLED↔PAID（仅用于拒/撤退款）。
- 代码实际允许的迁移与表一致；所有写路径都经 `commit()` 的 `compareAndSet(next, before.orderState(), before.version())`（SecondhandOrderService:830 一带），并发跳态被版本号+期望态双闸拒绝。**未见非法跳态口子。**

### 跑腿 ErrandOrderState（domain/errand/ErrandOrderState.java）
UNPAID→PAID→ACCEPTED→PICKED_UP→AWAITING_CONFIRMATION→COMPLETED；任意资金态可→CANCELLED；POST_COMPLETION_DISPUTE 保留完成事实。`ErrandFulfillmentTransitionPolicy`（369 行）把履约迁移谓词抽成单一真源。CAS 同二手。**未见非法跳态。**

## 3. 库存/超卖

单件模型（SecondhandListing 无 quantity 字段）。串行点是 `ReservationRepository.hold`（SecondhandOrderService:218），hold 失败即关单（:220-226）；支付时 `reservations.consume`（:291）失败即转退款。商品行另由 `lockListingOnReservation` 做 ON_SALE→LOCKED CAS 二次兜底。
- **扣减时机**：下单即预占（非支付扣减），支付时 consume 把预占转实扣。
- **幂等**：hold 带 `scopedKey`（下单幂等键），重复下单同键返回首单。
- **能否负数库存**：本模块层不可能（单件+hold 串行+二次 CAS）；但 hold 的 SQL 原子性在适配器模块，**B2-004 标 C，需核对适配器是否条件更新**。

## 4. 事务边界与幂等

- 创建订单：`tryClaim` 幂等键→insert 订单→hold→reserve CAS→complete 同事务（SecondhandOrderService:182-233）。
- 支付回调：按 `messageId` 占键（:262-274），复核 paymentId/tenant/order/金额四要素（:276-283），CAS 推进；终态迟到支付走 `recordOrphanedPayment` 留痕不复活（TradeApplicationService + SecondhandOrderService:239）。
- 退款：申请/通过/拒绝/撤回/回执五步各带 CAS + 退款回执按 messageId 占键（:444-461）。
- 确认收货/放款：`release()` 先 requestEscrowRelease CAS，再算卖家净额、投平台佣金腿、投放款腿；被拒落 SETTLEMENT_FAILED 可重投（:481-533）。
- **事务里发 MQ/外部 IO**：`settlements.submit`/`ensureSettlementAccount`/`payments.findPayment` 在事务内调用。资金命令以 `<orderId>:<KIND>[:ticket]` 为幂等键，本地事务回滚后资金上下文按同键去重，不双花。佣金腿先于放款腿投递存在短暂账实差窗口（**B2-003 P2**）。

## 5. 金额

- 全程 `Money`（long minor + currency），仅在与外部边界转 BigDecimal；`SecondhandFeeCalculator` 用 HALF_UP 比例切款（domain/policy/SecondhandFeeBreakdown.java），不平账有 invariant。
- 跑腿骑手收益=fee×(1−下单冻结快照 commissionBps)，违约扣款向上取整且不超 fee（CommercePolicy:69-80）。
- **发现 B2-002 P2**：回落路径 `CommercePolicy.netOf` 整除向下截断，与生产 HALF_UP 路径随 feeSnapshots 是否为 null 漂移。
- 二手佣金腿金额=heldBalance−payout，差额全额转平台收入，不留悬空担保负债。

## 6. 越权

所有订单读取均 `findByIdInTenant(orderId, tenantId)`；写操作开头 `actor.requireSameTenant`（ErrandLifecycleService:83、TradeApplicationService:325）；买家/卖家/骑手/管理员角色在聚合方法内二次校验本人（收货码 :172、查看码 :99、议价卖家接受 :246）。**未见只按 orderId 直查而无 tenant/scope 的写路径（B2-012）。**

## 7. 失败态

- 支付渠道未配置/回调抛错：异常传播回滚，不伪装成功（资金上下文 REJECTED 会落 SETTLEMENT_FAILED 并告警）。
- 超时未支付：PAYMENT_TIMEOUT→closeTimeout 关单；接单无人→取消退款；取货超时→骑手违约回退；送达超时→不自动退款，升 CRITICAL SLA 救援队列（ErrandCompletionService:402-412），明确"货可能已送过一遍"不瞎退款。
- **B2-013 P3**：退款回执在非 REFUND_REQUESTED 态被静默 return，未像支付侧那样留孤儿审计。

## 8. 三条跨线交叉点判定

1. **二手商品→跑腿代取**：已实现且自洽（B2-006）。ErrandSource 挂 sourceKind+sourceOrderId+counterpartyId；仅二手单 PAID 状态、仅买卖双方可发起；对手方不能接单；同笔二手单只允许一张在途跑腿；二手失效时 invalidateSource 取消跑腿并退跑腿费。
2. **会员折扣→跑腿计价**：**未见实现（功能缺口，disposition=B，B2-014 正式入账）**。grep `membership|Membership|discount|Discount|coupon|Coupon` 在所有 Errand*.java 中 0 命中。会员费率减免只作用二手买家服务费/卖家佣金；跑腿费由买家悬赏自定，骑手结算按冻结抽成，无任何折扣计算点与折扣成本承担方。四线同开口径下，若会员线承诺跑腿折扣，属能力缺失。
3. **支付分账同时服务二手与跑腿**：本模块层自洽（B2-007）。同一 SettlementCommandPort，但命令种类与收款账户目的不同（二手=WALLET+平台费；跑腿=RIDER_EARNING+RIDER_DEBIT），幂等键以全局唯一 orderId 为前缀不撞车；真实账户隔离在 money 模块（范围外）。

## 9. 结论与优先级

- **P0：0 条**。四线必经链路（下单→支付→履约→放款/退款）在本模块层闭合，无断链/资损/越权硬伤。
- **共 14 条 finding**：P2 4 条（B2-002 舍入漂移、B2-003 佣金/放款投递顺序账实窗口、B2-013 退款回执静默吞、B2-014 跑腿会员折扣缺口/disposition=B）；P3 4 条；B3 4 条（结构自洽）；C 2 条（超卖 SQL 原子性、跨聚合事务传播，均在本模块外，需适配器/UnitOfWork 证据）。
- 补读 ~30 个支撑服务/领域/端口文件后未新增 bug：骑手自助防提权（DTO 无资质字段+CAS 谓词）、评论三闸、区域闸 fail-closed、交接重核当日配额（ER-5）、配置中心版本链均自洽。
- 自营骑手 1–3 校规模下，行锁串行配额与收货码防枚举结构足够；众包化需另审（按口径不判）。

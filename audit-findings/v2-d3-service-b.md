# V2-D3 修复diff交叉复审报告 — payment/trade/errand/AI/MQ/Saga/sharding 域 (b)

审查对象：`git diff a770ade..HEAD -- server/feige-service/src/main/java/com/feige/service/domain/{payment,trade,errand,ai} server/feige-service/src/main/java/com/feige/service/{ai,mq,saga,sharding,templates,config}`（26 文件 +1674/-341）。
本报告只评价"修复本身是否正确、是否引入新问题"，不重复首轮已确认的原有 bug（除非没修对）。

所有结论均经调用方与存储交叉验证：PaymentController（/v1/payment/refund 为用户可调、ownership 校验后直接退）、refundWithOrderNum/refundByTianQue/handleRefundSuccess/handleTransferSuccess 全文、UserWalletServiceImpl.deductBalance（CAS 扣减，与 addBalanceInternal 同写 bbs_user_wallet，无钱包错位）、WalletServiceImpl（afterCommit + rollbackWithdraw REQUIRES_NEW）、SecondhandServiceImpl（approveRefund/autoApproveRefund/adminForceRefund/adminForceRelease/releaseExpiredOrders/confirmReceipt 全文）、ErrandOrderServiceImpl（acceptErrand/confirmFinish/verifyOrderPaid/assignRiderForOrder 全文）、mini-program package_errand（无任何支付调用）、AITokenServiceImpl.rechargeToken、MqIdempotentService/PaymentCallbackConsumer/DeadLetterConsumer、PaymentCompensationServiceImpl.findPending、V1__baseline.sql（bbs_pay_record 列名/列宽）、application-sharding.yml 双份比对、ErrandOrderSaga 调用方（无生产调用点）。

修复验证通过（不再列入）：r05-BUG-3/4/5/6/7/9/11/14/15、r05-BUG-2/8（主体正确，残留见 D3-08）、r05-BUG-10/17（sharding yml 三重错位修复正确，HASH_MOD 对字符串列取模成立，feige-web/feige-service 双份已同步）、r05-BUG-16（@Lazy selfProxy 使 @Async 经代理生效，无代理环境有同步兜底）、r05-BUG-12/13 相关（DLX 有限重投含自定义计数 header + x-death 双保险，消费端异常路径 clearMark 后 NACK，重投可真正重新消费，无循环风险）、r05-BUG-18（乱码已修）、r06-BUG-3/4/5/6/7/8/9/10/11（其中 5/6 见下文残留）、AI 审核 AUTO ACK 专用 containerFactory（与 feige-web RabbitMQConfig 的 Bean 对应）、AIModerationClient 专用超时 RestTemplate（不再占用共享 Bean、不再永久阻塞消费者）。

---

### V2-D3-01 [P1] r06-BUG-2 没修对：escrowState=3 退款自锁原样保留，本轮只加了"已退款幂等返回"，卖家同意/超时自动/管理员强制退款依然 100% 失败

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java` 行 895-909（`validateBusinessStateForRefund`，仍 `if (item.getEscrowState() != 0) throw`）、行 1029-1041（`linkRefundToBusiness` 仍 `.eq(escrowState, 0)`）；`server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java` 行 751-755（approveRefund 新增的"BUG-2修复(幂等)"早退）、行 766（`paymentService.refundWithOrderNum`，此时 escrowState=3）、行 852（autoApproveRefund 同调）、行 1160-1170（adminForceRefund 幂等早退 + 对 {0,3,4} 调同一退款方法）
- 现有代码：
  ```java
  // PaymentServiceImpl.validateBusinessStateForRefund（本轮未改）
  if (item.getEscrowState() != 0) {
      throw new BusinessException(..., "当前担保交易状态不允许退款(escrowState=" + ... + ")，已放款请走仲裁");
  }
  // SecondhandServiceImpl.approveRefund（本轮新增）
  if (item.getEscrowState() != null && item.getEscrowState() == 2) { return; }   // 只处理了"重复调用"
  ...
  paymentService.refundWithOrderNum(item.getOrderCost(), item.getOrderPayNumber()); // escrowState=3 → 上方守卫必抛
  ```
- 问题：r06-BUG-2 指出的是"`requestRefund` 把 escrowState 置 3 后，所有退款入口（approveRefund / autoApproveRefund / adminForceRefund(3,4)）都要经过 `validateBusinessStateForRefund`，而它只放行 0，导致退款全链路自锁"，修复建议是"放行 (0,3)、`linkRefundToBusiness` CAS 改 `in(0,3)`"。本轮 diff 把 BUG-2 理解成了"重复退款幂等"，只加了 escrowState==2 的早退——**核心自锁一处未动**：escrowState=3 时 `refundWithOrderNum` 内校验必抛 → approveRefund catch 后转抛 PAYMENT_FAILED；autoApproveRefund 每小时失败一次（catch 后仅 log，订单永远停在 3）；adminForceRefund 同样抛出。买家一旦进入"退款申请中"，货款永久滞留，无任何自动出口。新增的幂等早退反而证明修复者认为该方法可以正常走通，属于对首轮 finding 的误读。
- 建议：
  1. `validateBusinessStateForRefund` 放行 `Set.of(0, 3)`（3=退款申请中本就是待退款态）；4（仲裁）按业务决定是否加管理员白名单。
  2. `linkRefundToBusiness` 的 CAS 由 `.eq(escrowState, 0)` 改为 `.in(escrowState, 0, 3)`。
  3. 回归用例：requestRefund → approveRefund 成功；requestRefund → 3 天后 autoApproveRefund 成功；adminForceRefund(id, escrow=3) 成功。

### V2-D3-02 [P1] 退款失败回补钱包挂在记录级 REFUNDING→PAID 单一 CAS 上：同一订单两笔在途部分退款、两笔都失败时，第二笔的钱包扣减与可退额度永久丢失（用户资产净损失）

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java` 行 869-873（refundWithOrderNum 发起退款时**无状态守卫**直接 set REFUNDING，且不检查当前已是 REFUNDING）、行 1549-1564（handleRefundSuccess 失败分支：`.eq(payState, REFUNDING)` CAS 命中才 `restoreWalletForFailedRefund`）
- 现有代码：
  ```java
  // 发起侧：只 CAS 了 refundAmount 额度，状态无条件置 REFUNDING（允许多笔在途）
  baseMapper.update(null, new LambdaUpdateWrapper<PayRecord>()
          .eq(PayRecord::getId, record.getId())
          .set(PayRecord::getRefundNum, refundNumJson)
          .set(PayRecord::getPayState, PayState.REFUNDING.getCode()) ...);
  // 失败回调侧：整单级 CAS，只保护"第一笔"失败
  .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
  .set(PayRecord::getPayState, PayState.PAID.getCode()) ...
  if (affected == 0) { log.info("退款回调CAS失败(已被处理)"); }   // 第二笔失败：什么都不回补
  else { restoreWalletForFailedRefund(record, rollbackAmount); }
  ```
- 问题：RECHARGE/ADMIRE 订单支持多笔部分退款（refundNum JSON 追加）。时序：退款 A 发起（钱包扣 A，REFUNDING）→ 退款 B 发起（钱包扣 B，仍 REFUNDING）→ A 失败回调到达，CAS 命中：额度回退 A、钱包回补 A、状态置 PAID → B 失败回调到达，`.eq(REFUNDING)` 不命中 → **B 的钱包扣减不回补、B 的 refundAmount 不回退（额度虚占）**。B 的资金凭空消失且无任何补偿记录；A 成功→REFUNDED 后 B 再失败的变体同理。回补本身幂等性靠状态 CAS 是对的（防回调重投双回补），但"单状态位"无法表达 N 笔在途退款，BUG-1 修复把资金回补绑在一个保护范围不足的 CAS 上。
- 建议：
  1. 退款发起 CAS 追加 `.in(payState, PAID, REFUNDING)` 并引入在途退款计数（或独立退款单表，一单一状态）；
  2. 失败回补的幂等键改为 outRefundNo 粒度（如 `refund:fail:{outRefundNo}` SETNX 或退款流水唯一键），与订单级状态机解耦；
  3. 短期缓解：发起第二笔退款前拒绝（payState==REFUNDING 时返回"有在途退款"），把窗口收敛为串行。

### V2-D3-03 [P1] refundNum 列宽 VARCHAR(64) 装不下两笔退款 JSON：第二笔部分退款在"渠道已受理之后"本地 UPDATE 必然报 Data too long 并整体回滚 → 钱包扣减/额度随事务回退，微信退款照常执行 → 套现与双退窗口（BUG-1 修复被此列宽击穿）

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java` 行 845（`outRefundNo = orderNum + "_R" + seq`）、行 863-873（先 `refundService.create()` 渠道受理，后定向 UPDATE 写 refundNum）；行 1706+（`appendRefundEntry` 拼 JSON 数组）；DDL：`server/feige-web/src/main/resources/db/migration/V1__baseline.sql` 行 336（`` `refundNum` VARCHAR(64) ``）
- 现有代码：
  ```java
  refundService.create(refundRequest);                      // ① 微信已受理
  String refundNumJson = appendRefundEntry(...);            // ② [{"no":"<19位>_R1","amount":x},...]
  baseMapper.update(null, ... .set(PayRecord::getRefundNum, refundNumJson) ...);  // ③ VARCHAR(64) 溢出抛异常 → 事务回滚
  ```
- 问题：雪花 orderNum 为 19 位数字串，单条 JSON 条目 ≈44-46 字符，第一笔尚可（≈46），**第二笔 ≈92 字符必然超出 64**。溢出异常发生在 `refundService.create()` 之后 → catch(Exception) 重抛 → 事务回滚：refundAmount CAS 累加、钱包扣减（BUG-1 新增的 recoverCreditedFundsForRefund）全部撤销，但**微信侧退款已受理并将异步成功**。结果：① 用户拿到微信退款、钱包余额分文未扣——正是 BUG-1 要堵的"充值→退款余额保留"套现，被列宽击穿复活；② refundAmount 已回退，用户可再次发起退款 → 渠道双退；③ 后续 `handleRefundSuccess` 按退款单号 eq/LIKE 反查不到（JSON 从未落库）→ 回调静默丢弃，无法对账。tianque 侧（行 1127-1131 同样直接 set refundNum）同理。该缺陷为存量，但 BUG-1 修复引入的钱包扣减使后果从"额度卡死"升级为"资金净损失"，且修复改造的正是这段写入逻辑，必须一并处理。
- 建议：
  1. 迁移加宽 `refundNum` 为 VARCHAR(512)/TEXT；
  2. 渠道调用**之前**预检拼接后长度，超限走"只存最新单号+笔数"降级格式并告警；
  3. `handleRefundSuccess` 反查失败时按 `orderNum 前缀 + 金额` 兜底落补偿/告警，不要静默 return。

### V2-D3-04 [P1] AI_TOKEN 履约补上了，退款侧漏了：资源点充值可原路退款且不回收积分（CLOCK_IN 加了禁退，AI_TOKEN 落入 default 不回收不禁止）

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java` 行 932-965（`recoverCreditedFundsForRefund`：RECHARGE/ADMIRE 回收、CLOCK_IN 禁退、**无 AI_TOKEN 分支**）、行 1378-1395（本轮新增 AI_TOKEN 履约：1元=100点入账 bbs_ai_token）；入口：`PaymentController.java` 行 88-104（/v1/payment/refund 用户可自助调用，仅 ownership 校验）
- 现有代码：
  ```java
  case "CLOCK_IN" -> throw new BusinessException(..., "打卡订单奖励已发放，不支持退款");
  default -> {
      // SECONDHAND/ORDER/SIGNUP/VIP/SEVEN_DAY 等: 款项未进入钱包，无需回收
      return null;     // AI_TOKEN 落到这里：退了现金，积分照用
  }
  ```
- 问题：本轮刚给 AI_TOKEN 打通履约（付款→积分入账），但 `recoverCreditedFundsForRefund` 未同步覆盖：用户充值 10 元得 1000 资源点后调 /v1/payment/refund，校验只拦 SECONDHAND，微信原路退款成功，资源点保留——资源点可消耗真实 Coze API 成本，等价于 r05-BUG-1 的"退款保留权益"套现，只是标的从钱包余额换成了积分。CLOCK_IN 的处理（权益已发放即禁退）证明修复者意识到该类问题，唯独漏了同一批新增的 AI_TOKEN。VIP/SEVEN_DAY 同在 default，但非消耗型资产，风险低一档。
- 建议：AI_TOKEN 退款前按 `yuanToTokens` 反算并原子扣回 `bbs_ai_token.tokenNum`（余额不足则拒退，或仅允许未消费部分退款）；若暂不做扣回，至少像 CLOCK_IN 一样在 `recoverCreditedFundsForRefund` 显式禁退 AI_TOKEN 并注明理由。

### V2-D3-05 [P1] ERRAND/ORDER 退款无业务状态校验：跑腿订单完成后买家可原路退回货款，骑手劳务费已从平台侧入账且无追回 → 白嫖服务

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java` 行 895-909（validateBusinessStateForRefund 仅处理 SECONDHAND）、行 960-963（recoverCreditedFundsForRefund default 注释"ORDER 等：款项未入任何钱包（担保/跑腿托管），无需回收"——跑腿并非托管模型）；`server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/ErrandOrderServiceImpl.java` 行 203-229（confirmFinish → afterCommit `walletService.addIncome` 骑手入账，与 PayRecord 无对冲）；入口 PaymentController /refund（ownership 通过即可退）
- 问题：BUG-1 修复把 ORDER 当"担保托管、未入钱包"处理，对二手成立（钱在微信侧托管、退款与 escrow 联动），但对跑腿不成立：confirmFinish 后骑手收入是**平台另行入账**的（addIncome 写骑手余额，与那笔 PayRecord 无借贷关系）。时序：买家付 10 元 → 骑手接单交付 → 确认完成（订单 FINISHED、骑手 +10）→ 买家调 /v1/payment/refund → validateBusinessStateForRefund 对 ORDER/ERRAND 无任何校验 → 微信原路退 10 元成功，骑手收入不追回。买家零成本获得跑腿服务，平台净亏。另外 ORDER 类型金额来自 createPayment default 分支的 clientAmount（行 216-221），支付侧不与 orderCost 对账，一致性完全压在 confirmFinish 的 verifyOrderPaid 上（该兜底本身经推演无法被金额伪造绕过——见"已验证"段）。
- 建议：
  1. `validateBusinessStateForRefund` 增加 ORDER/ERRAND 分支：订单已 ACCEPTED/FINISHED 时拒绝退款或转申诉流程；
  2. 完成前退款需联动取消订单（cancelErrand）并停止履约；完成后退款必须同时冲减骑手收入（负向流水）或转人工；
  3. 支付侧对 ORDER 类型按 bizId 反查 orderCost 作为 serverAmount（与 SECONDHAND 同模式）。

### V2-D3-06 [P1] BUG-1 修复把跑腿门槛提到 PAID，但"支付→PAID"链路根本没打通：履约 switch 无 ERRAND 分支 + orderPayNumber 只有未接线的 Saga 写入 + verifyOrderPaid 兜底查错类型 → 线上跑腿大厅将永久为空

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/ErrandOrderServiceImpl.java` 行 103-107（pageErrandList 仅展示 PAID）、行 142（acceptErrand CAS eq PAID）、行 419（assignRiderForOrder 同）、行 218-229（verifyOrderPaid 兜底 `.eq(PayRecord::getOrderType, "ORDER")`）；`server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java` 行 1296-1308（fulfillment `case "ORDER"`，且查 `ErrandOrder::getOrderPayNumber`）、行 216-221（createPayment 保存 orderType=bizType）
- 现有证据链：
  - mini-program `package_errand`（publish/detail 页 + `services/api/errand.ts`）**没有任何支付调用**，发布即 PENDING；
  - 全仓唯一写 `ErrandOrder.orderPayNumber` 的是 `saga/ErrandOrderSaga.java:111`，而 SagaOrchestrator/ErrandOrderSaga 无任何 Controller/消费者调用（纯死代码）；
  - 若经 /v1/payment/create 以 bizType=ERRAND 支付：PayRecord.orderType="ERRAND" → fulfillBusinessOrder switch 无该 case → default 仅打日志，订单永不 PAID；verifyOrderPaid 兜底按 orderType="ORDER" 反查也匹配不上 "ERRAND" 记录。
- 问题：安全方向正确（堵"未支付→接单→完成→凭空入账"），但三条互不相交的断点使 PENDING→PAID 在任何现实路径上都无法发生：修复上线后跑腿模块整体瘫痪（大厅空、无法接单），比原漏洞更明显地不可用。verifyOrderPaid 的反查兜底本身**不可被金额伪造绕过**（须存在 PAID 且 amount==orderCost 的真实支付记录，伪造等价于真付），这点修复是稳的；断点在"谁来产生这笔 PAID 记录并推进订单状态"。
- 建议：
  1. fulfillmentBusinessOrder 增加 `case "ERRAND"`（或下单时统一 bizType=ORDER 并把反查改为 relatedId=orderId 兜底）；
  2. 跑腿下单改为与二手同模式：createPayment CLAIM errand_order.orderPayNumber（CAS 认领防串单）；
  3. 补前端发布后拉起支付流程；verifyOrderPaid 兜底的 orderType 条件与实际落库值对齐（"ERRAND"）。

### V2-D3-07 [P2] 死信落库的 PAYMENT_DLX 补偿记录永不处理也不跳过：积压 50 条后将永久饿死全部真实资金补偿重试

- 文件：`server/feige-service/src/main/java/com/feige/service/mq/DeadLetterConsumer.java` 行 249-275（`persistPaymentDeadLetter` 落 compType=PAYMENT_DLX，注释自述"不参与自动补偿重试"）；`server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java` 行 1436-1478（retryCompensations switch 无该 case、无 default）+ `PaymentCompensationServiceImpl.findPending`（status=0 按 createTime asc 取 limit 50）
- 问题：PAYMENT_DLX 记录 status=0 永久待处理，switch 不命中 → 既不 markCompensated 也不 incrementRetryCount。`findPending(50)` 按 createTime 升序：一旦积压 50 条死信记录（一次 Redis 长时间故障 + DLX 三次重投耗尽即可产生批量），此后每 5 分钟的补偿重放永远只捞出这 50 条、循环空转——RECHARGE 入账补偿、ADMIRE 结算补偿等**真实掉单兜底被整体阻塞**，而它们的产生恰恰集中在故障期间，与死信高发期重叠。
- 建议：`findPending` 过滤 `compType != PAYMENT_DLX`（或查询时排除已标记"仅人工"的类型）；retryCompensations 加 default 分支对未知类型 incrementRetryCount+上限封存；管理端给 PAYMENT_DLX 提供人工复核后关闭的入口。

### V2-D3-08 [P2] afterCommit 化修复（提现转账/骑手打款/担保打款）留下"提交后、执行前崩溃"掉单窗口，且新增的定时任务不覆盖该窗口

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/WalletServiceImpl.java` 行 224-252（提现转账 afterCommit）；`ErrandOrderServiceImpl.java` 行 226-244（settleRiderIncome afterCommit，异常仅发 MQ，崩溃则什么都不剩）；`SecondhandServiceImpl.java` 行 505-517（executeEscrowPayment afterCommit）；新增 `PaymentScheduledTasks.java` 仅重放 bbs_payment_compensation（行 33-40）
- 问题：BUG-2/9/3（r05）与 r06-BUG-3 修复方向正确（远程调用移出事务、失败可回补），但 afterCommit 回调不保证执行——JVM 在事务提交后、转账/打款发起前重启/崩溃：① 提现单停留 REFUNDING、骑手余额保持冻结，无微信回调（转账从未发起）也无补偿记录；② 跑腿订单 FINISHED 但骑手永远收不到钱；③ 担保 escrow=1 但卖家未入账。PaymentScheduledTasks 只重放"已落补偿表"的记录，这三类**从未落表**。现有代码无任何针对"REFUNDING 提现单超时 / FINISHED 未入账"的对账扫描。
- 建议：补两个低频对账任务：① 扫描创建超 N 分钟仍 REFUNDING 的转账明细单，调微信查询转账结果驱动终态或回补；② 扫描 FINISHED 跑腿单/escrow=1 担保单，与钱包/骑手流水比对，缺失则落补偿表（复用 retryCompensations）。

### V2-D3-09 [P2] 提现"迟到成功回调命中已回补记录"的对账分支只打 ERROR 日志，不落任何持久化记录

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java` 行 1590-1597（handleTransferSuccess CAS miss 且 state==PAID 时 log.error("疑似重复支出，需人工对账") 后返回）
- 问题：BUG-3 配套对账意识正确，但日志会随滚动丢失，无工单/补偿表/指标承接。该场景（同步异常回补 + 微信实际转账成功）意味着真实双倍支出，是全链路里最需要人工介入的资金事件，仅靠日志检索发现等同没修完。reconciliation 里也没有金额/批次号以外的可核对线索落库。
- 建议：该分支调用 `paymentCompensationService.recordCompensation(outDetailNo, userId, amount, "TRANSFER_RECONCILE", ...)`（配合 D3-07 的"仅人工类型"机制），并打 BusinessMetrics 计数触发告警。

### V2-D3-10 [P2] rechargeToken 幂等键在"入账可能已成功"的失败路径被删除：补偿重试可对 AI_TOKEN 双倍入账

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/AITokenServiceImpl.java` 行 109-151（SETNX 幂等 → save/`baseMapper.rechargeToken` → catch 中 `redisTemplate.delete(idemKey)` 后 rethrow）；配合 `PaymentServiceImpl` 行 1388-1394（履约失败落补偿）+ 行 1459-1465（补偿重试再次 rechargeToken，同 orderNum）
- 问题：幂等键的删除发生在 catch-all 里。若原子 UPDATE 已在 DB 生效但后续读回（`getAITokenByUserId`）抛异常、或 UPDATE 请求超时但服务端实际已执行——键被删 + 履约侧落补偿 → 5 分钟内定时任务以同一 orderNum 重放 → SETNX 再次成功 → **tokenNum/totalRecharge 双倍增加**。概率低但正值与 BUG-12 修复目标（防重复入账）相悖。Redis 键 24h TTL 过期后的迟到重放同理（该路径概率更低）。
- 建议：幂等键改为三态（处理中/成功），仅在确认"未执行入账"（UPDATE 影响行数=0 或前置 save 失败）时删除；更稳妥的做法是入账同时写一条以 orderNum 为唯一键的流水表（DB 唯一约束兜底，不依赖 Redis）。

### V2-D3-11 [P2] adminForceRelease 把 escrow 置 1（已放款）却不打款：卖家货款永久丢失且无补偿记录（存量缺陷，本轮只在其上叠加了 ES 清理，顺带提出）

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java` 行 1130-1151（CAS `in(0,3,4) → 1` 后仅日志/删 ES 索引，无 addBalanceInternal、无 recordCompensation）；对照 confirmReceipt 行 484-517 / autoConfirmEscrow 行 573-596（均 CAS 后立即打款或落 ESCROW_RELEASE 补偿）
- 问题：确认收货与 7 天自动确认都在 CAS 0→1 后打款给卖家，唯独管理员强制放款只改状态不付钱。escrowState=1 后 autoConfirmEscrow 不再扫描（查询条件 eq 0），该订单永远不会被打款，也无补偿记录可重放。管理员一次点击即造成卖家 orderCost 永久缺失。另外它允许从 3/4 强制放款，与 D3-01 的退款自锁叠加时容易误操作。
- 建议：比照 confirmReceipt 在 CAS 命中后追加 `walletService.addBalanceInternal` + 失败落 ESCROW_RELEASE 补偿（afterCommit 执行）；或前端禁止 3/4 状态走"强制放款"（应走退款）。

### V2-D3-12 [P2] releaseExpiredOrders 对"存在 PENDING 支付单"的商品无限期跳过：买家零成本把在售商品永久锁死在预订态

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java` 行 634-646（orderPayNumber 非空且 PayRecord != REFUNDED 时 continue，注释"等待支付回调或人工处理"）
- 问题：BUG-6 修复方向正确（防止释放后回调反查失败），但 PayRecord 停在 PENDING（拉起收银台后不付）时：无回调、无超时关单、无释放——商品 orderState=1 + applicantId 被占用，30 分钟释放机制对它永久失效。恶意买家可批量"仅创建支付不付款"冻结竞品/热门商品。对比：createPayment 的微信预支付单本身约 2 小时失效，本地却没有任何对应的释放上限。
- 建议：对 PENDING 支付单增加最长等待（如 2 小时）：超时后调微信关单（closeOrder）确认无支付，再按 REFUNDED 分支同款 CAS 释放；或在支付单创建时登记过期时间由定时任务批量关单+释放。

---

## 统计

| 级别 | 数量 | 编号 |
| --- | --- | --- |
| P0 | 0 | — |
| P1 | 6 | V2-D3-01（r06-BUG-2 没修对/退款自锁保留）、02（多笔在途退款失败回补丢失）、03（refundNum 列宽击穿 BUG-1 修复）、04（AI_TOKEN 退款不回收积分）、05（ERRAND 完成后可退款白嫖）、06（跑腿支付闭环未打通/大厅空死锁） |
| P2 | 6 | V2-D3-07（PAYMENT_DLX 饿死补偿队列）、08（afterCommit 崩溃掉单窗口无对账）、09（重复支出仅日志）、10（rechargeToken 补偿重放双入账）、11（adminForceRelease 不打款）、12（PENDING 支付单永久锁死商品） |
| 合计 | 12 | P0×0 / P1×6 / P2×6 |

已验证无需报告的高风险点：verifyOrderPaid 反查兜底无法用伪造金额绕过（须真实 PAID 且金额==orderCost）；deductBalance 与 addBalanceInternal 同写 bbs_user_wallet 无钱包错位；confirmFinish afterCommit+MQ 补偿在存活进程内不会重复打款（订单 CAS + 消费端幂等键 + FINISHED 终态校验三层拦截）；DLX 有限重投不会循环（自定义 header + x-death 双计数），消费端异常路径 clearMark 使重投真实生效；@Lazy selfProxy 的 @Async 修复正确；sharding yml 逻辑表名/HASH_MOD/双文件同步正确；BUG-6 snake_case→camelCase 列名修复与 V1__baseline DDL 一致；BUG-14/15、天阙降级回退（rollbackRefundAmountCas+rollbackWalletRecovery 同事务）逻辑自洽。

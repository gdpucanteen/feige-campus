# R05 支付 / MQ / Saga / 分库分表 只读审查报告

审查范围：`server/feige-service/src/main/java/com/feige/service/domain/payment`（23 文件）、`saga`（4）、`mq`（7）、`sharding`（1），以及 `resources` 下相关配置（application-sharding.yml、V1/V7/V28 迁移、V_sharding_001 分表 DDL）。为核实 bug 同时只读查看了调用方（PaymentController、PaymentInternalController、WalletController、ErrandOrderServiceImpl、RabbitMQConfig、application.yml、DynamicPayConfigManager、PayState、IdUtils、PayCallbackHelper 调用点）。所有结论均经调用方/DDL/配置二次验证。

严重级别：P0=资金/安全/数据损坏/崩溃；P1=明确功能错误；P2=边缘场景。

---

### BUG-1 [P0] 非二手订单退款不扣减钱包/不回收权益，充值→退款可无限套现
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java:764-847`（refundWithOrderNum）、`873-885`（linkRefundToBusiness）；入口 `server/feige-web/src/main/java/com/feige/web/controller/PaymentController.java:87-107`（任意登录用户可调用，仅校验订单归属）。
- 现有代码：
  ```java
  private void linkRefundToBusiness(PayRecord record) {
      ...
      if ("SECONDHAND".equals(orderType)) {   // 仅二手联动，RECHARGE/ADMIRE/CLOCK_IN 无任何联动
  ```
- 问题：`validateBusinessStateForRefund` 只限制 SECONDHAND（escrowState=0 才可退），退款成功回调 `handleRefundSuccess` 也只更新 `payState`。而 RECHARGE 订单在回调时已 `walletService.addBalanceInternal` 入账、ADMIRE 已 `userWalletService.addBalance` 入账。机制+触发：用户充值 100 元（微信付款 100、钱包 +100）后调用 `POST /v1/payment/refund`（orderType=RECHARGE 无任何拦截）→ 微信原路退回 100 元，钱包 100 元保留，`refundAmount` 记账后订单 REFUNDED。净赚 100 元/次，可循环。CLOCK_IN（打卡奖励已发）同理。后果：直接资金损失。
- 修复：按 orderType 白名单放行退款；对 RECHARGE 在发起退款前先做钱包扣减（CAS：`UPDATE bbs_user_wallet SET balance = balance - {refund} WHERE user_id=? AND balance >= {refund}`，不足则拒绝退款或限定可退额度=金额-已入账部分），扣减成功才调微信退款，钱包扣减与 refundAmount CAS 同事务；ADMIRE/CLOCK_IN 同理回收或禁止。

### BUG-2 [P0] 提现在 DB 事务内调用微信转账，异常整体回滚 → 已受理转账变双倍支出且掉单
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/WalletServiceImpl.java:114-245`（withdraw 为 `@Transactional`，222-242 在事务内调 `callWeChatTransfer`，317-364 远程 HTTP 调用）。
- 现有代码：
  ```java
  try {
      callWeChatTransfer(userId, outBatchNo, outDetailNo, amount, rider);   // 事务内的远程调用
      ...
  } catch (Exception e) {
      ...
      throw new BusinessException(ErrorCode.PAYMENT_FAILED, "提现失败: ...");  // 触发整个事务回滚
  }
  ```
- 问题：`initiateBatchTransfer` 是异步受理型远程调用。若微信已受理但响应超时/读响应抛异常 → catch → 抛 BusinessException → 整个事务回滚：余额扣减、`PayRecord`(orderType=WITHDRAW, refundNum=outDetailNo, transferBatchNum=outBatchNo)、骑手流水全部消失，余额被"恢复"；但微信侧转账照常执行 → 用户收到转账且余额分文未少（双倍支出）。之后微信回调 `handleTransferSuccess` 按明细号查不到记录（"提现回调: 未找到明细单号"直接 return）→ 永远无法对账，典型掉单+资金损失。
- 修复：把远程调用移出事务：先在独立事务中提交"冻结扣减 + 提现单(REFUNDING)"，事务提交后再调微信；调用前持久化 outBatchNo/outDetailNo；转账结果完全由异步回调/定时查询驱动（成功→TRANSFERRED，失败→回补余额）。

### BUG-3 [P0] 提现受理即置 TRANSFERRED，微信异步转账失败回调永远无法回补余额
- 文件：`WalletServiceImpl.java:221-234`；`PaymentServiceImpl.java:1335-1385`（handleTransferSuccess 两个分支均 CAS `.eq(PayRecord::getPayState, PayState.REFUNDING)`）。
- 现有代码（withdraw 内，转账 API 刚受理成功）：
  ```java
  // 转账成功: 确认冻结出账
  int confirmAffected = payRecordMapper.update(null, new LambdaUpdateWrapper<PayRecord>()
          .eq(PayRecord::getOrderNum, outDetailNo)
          .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
          .set(PayRecord::getPayState, PayState.TRANSFERRED.getCode()) ...
  ```
- 问题：商家转账 API 返回 200 仅代表受理，真实结果由 `transferStatus=SUCCESS/FAIL` 回调通知。代码受理即置 TRANSFERRED；之后 FAIL 回调进入 `handleTransferSuccess(success=false)`，CAS 条件 `payState=REFUNDING` 永不命中（已是 TRANSFERRED，affected=0 仅打日志）→ `restoreRiderBalance` 不执行。触发：任何一笔被微信风控/收款异常拒掉的转账。后果：用户余额已扣、钱未到账、状态"已提现"，资金永久损失且无对账任务兜底（全项目无该状态的定时核对）。
- 修复：受理后保持 REFUNDING（处理中），由回调驱动 TRANSFERRED/失败回补；若保留同步置 TRANSFERRED，则 `handleTransferSuccess` 失败分支须允许 `payState IN (REFUNDING, TRANSFERRED)` 时回补余额。

### BUG-4 [P0] paySearchStatus 非 CAS 回写 PAID + 无事务重复履约 → 钱包双重入账
- 文件：`PaymentServiceImpl.java:976-1008`（paySearchStatus，无 @Transactional）。
- 现有代码：
  ```java
  PayRecord record = getOne(...eq(PayRecord::getOrderNum, orderNum), false);   // ① 读取
  ...
  Transaction transaction = service.queryOrderByOutTradeNo(queryReq);          // ② 微信 HTTP（数百 ms 窗口）
  if (transaction.getTradeState() == SUCCESS) {
      if (record.getPayState() == null || record.getPayState() != PayState.PAID.getCode()) {  // ③ check
          record.setPayState(PayState.PAID.getCode());
          updateById(record);                                                  // ④ 无条件 act，无 CAS
          fulfillBusinessOrder(orderNum, transaction.getTransactionId(), record);  // ⑤ 重复履约
      }
  }
  ```
- 问题：①与④之间隔一次微信 HTTP 往返。触发一（竞态）：并发微信回调在窗口内完成 CAS+履约后，本方法仍通过 ③ 的旧状态检查，再次 `fulfillBusinessOrder` → RECHARGE/ADMIRE 路径（`UserWalletService.addBalance` 无 relatedId 幂等）钱包二次入账。触发二（确定性与退款叠加）：订单处于 REFUNDING（已发起退款）时，③ 的 `!= PAID` 检查必然通过 → 状态被回写为 PAID 并再次履约（钱包再加一次），且 `handleRefundSuccess` 的 `eq(payState, REFUNDING)` CAS 随后永不命中，退款终态丢失。另：该方法无事务，`fulfillBusinessOrder` 失败分支注册 `TransactionSynchronizationManager.registerSynchronization` 会抛 IllegalStateException（同步未激活），被外层 catch 吞掉 → FULFILL_RETRY MQ 不会发出，掉单。
- 修复：paySearchStatus 改为与 `handlePaySuccess` 完全相同的入口：`@Transactional` + CAS `eq(id).ne(payState, PAID)`（更严：`eq(payState, PENDING)`，见 BUG-5），CAS 命中才履约；状态非 PENDING 时只回查不履约。

### BUG-5 [P1] 支付回调状态机守卫用 ne(PAID)，允许 REFUNDING/REFUNDED/TRANSFERRED 非法跃迁回 PAID
- 文件：`PaymentServiceImpl.java:1046-1052`（handlePaySuccess）、`534-540`（handleVirtualPaySuccess 同样写法）。
- 现有代码：
  ```java
  .eq(PayRecord::getId, record.getId())
  .ne(PayRecord::getPayState, PayState.PAID.getCode())   // 只排除 PAID
  .set(PayRecord::getPayState, PayState.PAID.getCode())
  ```
- 问题：微信回调会重投（直到收到 ACK）。若重投回调在退款已发起（REFUNDING）、已退款（REFUNDED）甚至提现单（WITHDRAW，REFUNDING/TRANSFERRED）之后到达，CAS 均通过 → 状态回跃 PAID 并重新执行 `fulfillBusinessOrder`（RECHARGE/ADMIRE 再次入账，同 BUG-4 后果），并破坏退款/提现流程的终态 CAS。触发条件：回调重投+与退款/提现时序交叠，属可复现的状态机漏洞。
- 修复：守卫改为 `.eq(PayRecord::getPayState, PayState.PENDING.getCode())`（PENDING→PAID 唯一合法跃迁），CAS 未命中直接幂等返回。

### BUG-6 [P1] getPaymentStats 使用 snake_case 列名，与实际 camelCase 列不符 → 统计接口必然 SQL 报错
- 文件：`PaymentServiceImpl.java:1484-1524`；DDL 佐证 `server/feige-web/src/main/resources/db/migration/V1__baseline.sql:323-346`（`bbs_pay_record` 列为 `payState/createTime/refundAmount/updateTime`，注释明确"列名 camelCase"）。
- 现有代码：
  ```java
  .select("COALESCE(SUM(amount), 0) as total")
  .eq("pay_state", PayState.PAID.getCode())
  .ge("create_time", todayStart) ...
  ```
- 问题：物理列是 `payState/createTime/refundAmount/updateTime`，`pay_state` 等列不存在 → 每次调用抛 BadSqlGrammarException（Unknown column）。今日收入/今日退款/本月总收入三段全部失败，仅 pendingRefunds（Lambda 写法）可用。触发：管理后台任何一次支付统计请求。后果：功能完全不可用（500）。
- 修复：字符串列名改为 `payState`/`createTime`/`refundAmount`/`updateTime`，或统一改用 Lambda wrapper + 自定义 select。

### BUG-7 [P1] 资金补偿队列只进不出：retryCompensations 无任何调度器/调用方
- 文件：`PaymentServiceImpl.java:1216-1252`（retryCompensations，接口注释"定时任务调用"）；`PaymentCompensationServiceImpl.java` 全部。全仓 grep（feige-web/feige-service 主源码）无 `@Scheduled` 或 Controller 调用它，仅测试引用；`@Scheduled` 文件清单（FeigeApplication、ClockInServiceImpl、ContentServiceImpl 等）均不含 payment 域。
- 问题：RECHARGE 入账失败、ADMIRE 结算失败、提现退回失败、二手放款失败均写入 `bbs_payment_compensation(status=0)`，但没有任何定时任务/接口重放。`markCompensated`、`incrementRetryCount`（含 10 次上限、status=2 永久失败）全部为死代码。触发：任意一次充值入账异常。后果：用户已扣款（订单 PAID）但钱包永不到账，补偿机制承诺完全失效（掉单）。
- 修复：增加带 ShedLock 的 `@Scheduled(fixedDelay=5min)` 任务调用 `paymentCompensationService`/`paymentService.retryCompensations()`，并配置告警。

### BUG-8 [P1] refundByTianQue 异常降级微信退款：refundAmount 双重占用，可致退款被永久阻断或双重退款
- 文件：`PaymentServiceImpl.java:889-971`（CAS 累加 909-915；catch 967-970 直接 `return refundWithOrderNum(amount, orderNum)` —— 同类自调用，同一事务、无新事务）。
- 现有代码：
  ```java
  int casAffected = baseMapper.update(null, ... .apply("refundAmount + {0} <= amount", amount)
          .setSql("refundAmount = refundAmount + {0}", amount) ...);   // 已累加
  ... HTTP 调用天阙退款 ...
  } catch (Exception e) {
      log.error("天阙退款异常，降级到微信退款...");
      return refundWithOrderNum(amount, orderNum);   // 未回滚上面已累加的 refundAmount
  }
  ```
- 问题：天阙 HTTP 超时抛异常时，catch 内自调用 `refundWithOrderNum`（同事务），重新读到的 `refundAmount` 已含本次金额：① 全额退款场景 `alreadyRefunded + amount > total` → 返回 0，微信退款未发起；事务提交后 `refundAmount=全额` 但实际分文未退 → 用户再次申请返回 2（"已全额退款"），退款被永久阻断；② 部分退款场景且天阙实际已受理（超时后成功）→ 天阙+微信两笔真实退款都出去，双重退款。触发：天阙渠道（DB 启用 tianque）+ 任意退款接口超时。
- 修复：catch 中先按失败分支同样回退 CAS（`refundAmount = refundAmount - {0}`）再降级；或降级改为"抛出异常触发整体回滚 + 外层重新走微信通道"；退款前用 outRefundNo 幂等（天阙+微信共用同一 outRefundNo 前缀校验）。

### BUG-9 [P1] rollbackWithdraw REQUIRES_NEW 更新被外层事务锁住的同一行 → 独立回滚必然锁等待超时
- 文件：`WalletServiceImpl.java:235-241`（catch 中 `AopContext.currentProxy().rollbackWithdraw(...)`；exposeProxy=true 已确认开启）、`276-311`（rollbackWithdraw 第一步 `UPDATE errand_rider SET balance = balance + {0}`）、`179-183`（外层事务已 UPDATE 同一行并持有行 X 锁）。
- 现有代码：
  ```java
  @Transactional(propagation = Propagation.REQUIRES_NEW, ...)
  public void rollbackWithdraw(...) {
      int restoreAffected = errandRiderService.getBaseMapper().update(null,
              new LambdaUpdateWrapper<ErrandRider>().eq(ErrandRider::getId, riderId)
              .setSql("balance = balance + {0}", amount) ...);   // 该行被挂起的外层事务锁定
  ```
- 问题：REQUIRES_NEW 只挂起外层事务，行锁不释放 → 该 UPDATE 必然阻塞至 `innodb_lock_wait_timeout`（默认 50s）后抛 LockWaitTimeoutException → "SEC-M01 独立回滚"永远失败，其后置的提现单状态修正与 Redis 限额回滚（296-308）永远不执行；接口在失败路径挂起约 50 秒后报错。触发：每次微信转账 API 调用失败（该路径 100% 复现）。资金最终由外层回滚兜住，但该机制设计目标（解冻+状态修正+限额回滚）全部落空，且与 BUG-2 叠加放大风险。
- 修复：按 BUG-2 重构（远程调用移出事务）后，回补在新事务中执行即无锁冲突；若保留现结构，应去掉 REQUIRES_NEW 直接依赖外层回滚，Redis 限额回滚移到 `TransactionSynchronization.afterCompletion`（已有）统一处理。

### BUG-10 [P1] 分库分表规则逻辑表名与实体表名系统性不匹配 → sharding 规则永不生效
- 文件：`server/feige-service/src/main/resources/application-sharding.yml:96-210`（pay_record 规则 170-182、算法 207-210）；`PayRecord.java:15`（`@TableName("bbs_pay_record")`）、`:21-22`（`@TableField("userId")`，String 类型）；`server/feige-web/src/main/resources/db/migration/sharding/V_sharding_001__create_shard_tables.sql:99`（`feige_payment.pay_record_i LIKE bbs_feige.bbs_pay_record`）。
- 现有配置：
  ```yaml
  pay_record:
    actualDataNodes: ds_payment.pay_record_${0..7}
    tableStrategy: { standard: { shardingColumn: user_id, ... } }
  ... algorithm-expression: pay_record_${user_id % 8}
  ```
- 问题（三重错位）：① 全部实体表带 `bbs_` 前缀（bbs_content/bbs_pay_record/...），规则逻辑表均无前缀 → 任何 SQL 都不会命中分片规则，`pay_record` 分片形同虚设；② 配了 8 个库但无 default data source，未配置的 `bbs_*` 单表在 sharding profile 下无法路由；③ 分表 DDL `LIKE bbs_pay_record` 复制出的分表列为 camelCase `userId`，而规则 `shardingColumn: user_id`、表达式 `user_id % 8` —— 列不存在，且 `userId` 是字符串（雪花数字串），Groovy `%` 取模对 String 无法计算。触发：启用 `prod,sharding` profile 即触发。后果：分库分表迁移整体失效/启动后业务表查询报错。
- 修复：逻辑表名与 `@TableName` 对齐（如 `bbs_pay_record`），actualDataNodes/DDL 同步；`shardingColumn: userId`，算法改为对雪花数值取模或 hash 取模（HINT/COMPLEX 或自定义 CLASS_BASED）；补 `default-data-source` 或将全部业务表纳入规则。

### BUG-11 [P2] 关键消息 fail-close 被直接 ACK 丢弃，与"进入死信队列"语义相悖
- 文件：`server/feige-service/src/main/java/com/feige/service/mq/PaymentCallbackConsumer.java:89-95`；`MqIdempotentService.java:84-103`。
- 现有代码：
  ```java
  if (!idempotentService.checkAndMark(messageId, true)) {
      log.info("重复支付回调消息已跳过(幂等保护)...");
      channel.basicAck(deliveryTag, false);   // Redis 故障(fail-close 返回 false)时也走这里
      return;
  }
  ```
- 问题：Redis 故障时 `checkAndMark(critical=true)` 返回 false，注释声称"fail-close 的消息会进入死信队列，需人工干预"，实际消费者把降级拒绝当"重复消息"直接 ACK → FULFILL_RETRY/RIDER_INCOME_COMPENSATE 等关键消息在 Redis 故障期间被永久丢弃，且不进 DLQ、无人知晓。触发：消费期间 Redis 不可用。后果：支付履约重试丢失（掉单）。
- 修复：`checkAndMark` 区分"重复"与"降级拒绝"（返回枚举或抛专用异常），降级拒绝时 `basicNack(requeue=false)` 送 DLQ 并告警。

### BUG-12 [P2] 支付回调队列 2h TTL + 死信仅记日志 → 停机期间履约重试消息永久丢失
- 文件：`server/feige-web/src/main/java/com/feige/web/config/RabbitMQConfig.java:126-132`（`x-message-ttl: 7200000`）；`DeadLetterConsumer.java:47-85`（只打日志即 `basicAck`，明确"不做业务重试"）。
- 问题：消费者停机/积压超过 2 小时，队列内 FULFILL_RETRY 到期转 DLX，被 DeadLetterConsumer 记日志后 ACK 丢弃；除 RECHARGE/ADMIRE 有补偿表外（且该表无重放，见 BUG-7），ORDER/SECONDHAND/VIP 履约失败无任何兜底。触发：发布停机、消费阻塞 >2h。后果：已支付订单履约重试丢失（掉单）。
- 修复：支付回调队列去掉（或大幅调大）`x-message-ttl`；DLQ 对 payment.callback 类消息做重投（按 x-death 原始 routing key 重发到 `feige.topic.exchange`）而非仅记日志。

### BUG-13 [P2] RabbitTemplate 配置了 confirm 回调但未启用 publisher confirm → 发送不可靠且回调为死代码
- 文件：`RabbitMQConfig.java:57-72`（`setConfirmCallback`/`setReturnsCallback`）；`server/feige-web/src/main/resources/application.yml:77-105`（spring.rabbitmq 无 `publisher-confirm-type`/`publisher-returns` 配置）；发送方 `MessageProducer.java:65-74`（FULFILL_RETRY/RIDER_INCOME_COMPENSATE 均为 afterCommit 后的尽力而为发送）。
- 问题：未配置 `spring.rabbitmq.publisher-confirm-type: correlated` 时 confirm/returns 回调永不触发，`convertAndSend` 在 broker 拒绝/连接抖动时静默丢失，仅靠调用方 catch 本地异常。触发：broker 短暂不可用时的履约重试/骑手补偿消息。后果：补偿链路消息丢失且无感知。
- 修复：yml 增加 `publisher-confirm-type: correlated` + `publisher-returns: true`，关键消息（FULFILL_RETRY、RIDER_INCOME_COMPENSATE）发送失败时落补偿表/本地消息表重发。

### BUG-14 [P2] 降级幂等 key 成功后不清理且 RECHARGE/ADMIRE 的 bizId 可为 null → 同用户 24h 内第二次充值被误拒
- 文件：`PaymentServiceImpl.java:226-237`。
- 现有代码：
  ```java
  String idempotentKey = "pay:idempotent:" + bizType + ":" + bizId + ":" + userId;  // RECHARGE 时 bizId=null
  Boolean absent = stringRedisTemplate.opsForValue().setIfAbsent(idempotentKey, "1", Duration.ofHours(24));
  ...
  try { return createPayment(...); } catch (Exception e) { delete; throw e; }   // 成功路径不删除
  ```
- 问题：key 在成功后保留 24h；RECHARGE 的 bizId 恒为 null → 同一用户所有充值共享一个 key，24h 内第二次充值抛"订单正在处理中，请勿重复提交"。触发路径：DB PayConfig 启用 tianque（`DynamicPayConfigManager.getActivePayway` 读 DB，已核实）但 `@Value tianque.merchant-key` 为空（ServiceImpl 读 property，两者来源不一致）→ 走降级分支。后果：降级期间正常充值被拒。
- 修复：成功后（afterCommit）删除 key；key 纳入本次生成的 orderNum 或 bizId 为空时用随机串；统一 tianque 配置读取来源。

### BUG-15 [P2] 退款失败回滚 refundAmount 依赖本地 JSON 金额提取，旧格式/降级存储时额度永久虚占
- 文件：`PaymentServiceImpl.java:1289`（`extractRefundAmount` 仅解析 `[{"no":..,"amount":..}]` JSON）、`1315-1329`（失败分支仅当解析金额>0 才 `refundAmount = refundAmount - {0}`）、`1431-1451`（`appendRefundEntry` 异常降级返回纯单号；存量数据 refundNum 为纯单号，V28 迁移亦按"非 `[%`"识别纯单号）。
- 问题：refundNum 为纯单号（历史数据或 JSON 写入失败的降级值）时 `extractRefundAmount` 返回 null → 退款失败回调把 payState 恢复 PAID 但 `refundAmount` 不回退 → 该订单可退额度被本次虚占，用户再次退款时 `alreadyRefunded + amount > total` 返回 0/2，永远无法退款（钱没退、额度却没了）。
- 修复：退款失败回退金额不应依赖本地 JSON：发起退款时把 (outRefundNo, amount) 落独立退款明细（表或 JSON 外的列），失败回调按 outRefundNo 精确回退；或直接以微信回调里的 `amount.refund` 回退。

### BUG-16 [P2] SagaOrchestrator @Async 自调用失效，补偿同步阻塞消费线程
- 文件：`server/feige-service/src/main/java/com/feige/service/saga/SagaOrchestrator.java:70-73`（`compensateAsync(sagaId, ...)` 为 this 调用）、`85-88`（@Async 方法）。
- 问题：同类内部调用不经过代理，`@Async` 不生效（@EnableAsync 已确认开启但不参与自调用）→ 补偿同步执行，每步最多 5 次指数退避（1+2+4+8+16≈31s），阻塞调用线程（设计注释声称防止阻塞 MQ 消费线程）。另注：`ErrandOrderSaga` 已在 Javadoc 声明为无生产调用方的死代码，其内部问题（如 `setPayState(3)` 把"已取消"误标为 REFUNDING=3）暂不影响线上。
- 修复：注入自身代理（exposeProxy 已开启）或把补偿逻辑拆到独立 Bean；启用前须修正 SagaStep-2 中 3→"已取消" 的错误状态码（与 PayState 枚举冲突）。

### BUG-17 [P2] 分表一致性校验旧表名缺 bbs_ 前缀 → 任务每次必然失败
- 文件：`server/feige-service/src/main/java/com/feige/service/sharding/ShardingDataConsistencyChecker.java:50-55`（`checkTableConsistency("pay_record", "feige_payment", ...)` 等）、`76-77`（`SELECT COUNT(*) FROM pay_record`）。
- 问题：实际旧表是 `bbs_pay_record`/`bbs_content`/...，COUNT 的"旧表"不存在 → 每小时抛 SQL 异常被 catch 记 error，校验功能从未工作过；且若在 sharding profile 下运行，无前缀表名恰好命中（未来修正后的）分片规则会把"旧表计数"路由为分片并集，语义完全错误。触发：开启 `sharding.consistency-check.enabled=true`。后果：双写迁移期失去一致性校验能力（该开关默认关闭，故 P2）。
- 修复：旧表名改为 `bbs_*`，并让旧表 COUNT 走独立的非 ShardingSphere 数据源。

### BUG-18 [P2] 两处用户可见错误消息为乱码（二次编码损坏）
- 文件：`PaymentServiceImpl.java:179`（`"璁㈠崟宸叉敮浠樿鍕挎噽澶嶆搷浣?"`，应为"订单已支付，请勿重复操作"）、`WalletServiceImpl.java:157`（`"鎻愮幇闄愰鏈嶅姟涓嶅彲鐢紝璇风◢鍚庨噸璇?"`，应为"提现限额服务不可用，请稍后重试"）。
- 问题：UTF-8 中文被以 GBK 再编码后写死进源码，接口返回给小程序/前端的错误提示为乱码。触发：二手重复支付、Redis 提现限额服务不可用两条路径。
- 修复：替换为正确中文字符串并将两个文件统一保存为 UTF-8。

---

## 已覆盖文件清单（全部逐行 Read）

payment 域（23）：
- entity：PayConfig.java、PayRecord.java、PaymentCompensation.java、UserWallet.java、UserWalletRecord.java
- mapper：PayConfigMapper.java、PayRecordMapper.java、PaymentCompensationMapper.java、UserWalletMapper.java、UserWalletRecordMapper.java
- package-info.java
- service：PayConfigService.java、PayRecordService.java、PaymentCompensationService.java、PaymentService.java、UserWalletService.java、WalletService.java
- service/impl：PayConfigServiceImpl.java、PayRecordServiceImpl.java、PaymentCompensationServiceImpl.java、PaymentServiceImpl.java（1529 行全文）、UserWalletServiceImpl.java、WalletServiceImpl.java

saga（4）：ErrandOrderSaga.java、SagaOrchestrator.java、SagaResult.java、SagaStep.java

mq（7）：PaymentCallbackConsumer.java、MessageProducer.java、MqIdempotentService.java、DeadLetterConsumer.java、EsIndexConsumer.java、NotificationConsumer.java、NotificationMessage.java

sharding（1）：ShardingDataConsistencyChecker.java

相关资源与调用方（验证用，只读）：application-sharding.yml（feige-service 与 feige-web 两份内容一致）、V1__baseline.sql / V7 / V28 / V_sharding_001、RabbitMQConfig.java、PaymentController.java、PaymentInternalController.java、WalletController（withdraw 入口）、ErrandOrderServiceImpl.confirmFinish（RIDER_INCOME_COMPENSATE 生产方）、DynamicPayConfigManager、PayState.java、IdUtils.java、application.yml（rabbitmq 段）、FeigeApplication（exposeProxy/EnableAsync）。

无新增发现的文件：5 个实体、5 个 mapper（纯 BaseMapper）、6 个 service 接口、package-info、PayConfigServiceImpl、PayRecordServiceImpl（CAS 实现正确）、PaymentCompensationServiceImpl（守卫正确，问题在于无人调度，见 BUG-7）、SagaResult/SagaStep、EsIndexConsumer/NotificationConsumer/NotificationMessage/MessageProducer（幂等模板正确，可靠性问题已在 BUG-11/12/13 归并说明）、UserWalletServiceImpl（CAS 正确；缺 relatedId 幂等已作为 BUG-4/5 的放大因素说明）。

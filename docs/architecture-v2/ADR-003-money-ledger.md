# ADR-003 不可变资金账本 + Outbox/Inbox 取代 afterCommit

- 状态：Accepted
- 日期：2026-09-18
- 决策者：后端负责人、DBA、SRE、安全/合规、PM
- 关联：主执行文档 §1.3 不能带病上线条件 1/2/3、附录 A §5.3 / §5.4、附录 B Task 6 / Task 7

## 背景

V1 的支付、提现、骑手入账、二手担保放款依赖事务提交后的进程内回调（`afterCommit`）发起远程调用，
代码注释本身已承认三类崩溃窗口：提现提交后微信转账前崩溃、履约入账事件未执行、担保放款事件未执行。
MQ 幂等靠 `MqIdempotentService` 的 Redis TTL（默认 24 小时），TTL 到期后历史消息可被重复处理。
清点还发现：支付回调 `PAY_SUCCESS/REFUND_SUCCESS/TRANSFER_SUCCESS` 有消费分支但全仓无生产者，
属于不对称账务事实（audit-findings 复核后仍成立的 P0 之一）。

结论：资金事实既不可追溯也不可靠，这属于"不能带病上线"的第 2、3 条。

## 决策

1. `money_ledger_entry` 是唯一资金事实：追加式、`business_event_id` 唯一、记录 `balance_after` 链、
   纠错只能用 `reversal_of` 反向分录。表结构上不存在 `updated_at` / `deleted_at`，
   由 `schema_catalog.append_only = 1` 与 `scripts/v2/check-schema-catalog.mjs` 强制。
2. 余额是派生值：`ledger_account.balance_minor` 与分录同事务 CAS 更新；Redis 只做限流与加速，
   禁止作为最终余额（ArchUnit `redisIsNotFactStore` 阻断内层依赖 `*RedisTemplate`）。
3. 履约触发一律走 Outbox：业务事实与 `outbox_event` 同事务提交；publisher 使用租约 + 批量 +
   指数退避 + 最大重试 + 死信；崩溃在"已发送未落终态"时，租约到期必须可被重新抢占（否则事件永久卡死）。
4. 消费幂等落 DB 事实（`inbox_event` 主键 `(event_id, consumer_group)`），Redis 只做热点去重。
   同 `eventId` 不同 `payloadHash` 视为重放篡改，直接拒绝。
5. 渠道回调先写 `payment_callback_inbox`（保留原始密文），再依次校验签名、商户号、金额、原订单、
   状态迁移；重复 `notificationId` 只登记一次，验签失败保留事实只改状态。
6. 资金/交易事件（`EventKind.requiresDurableDelivery()`）重放必须双人授权：
   审批人不得等于申请人，且不得 `abandon`，只能补偿。对账四方比对（支付订单 / 账本 / 渠道账单 / 业务结算）
   的差异只能生成 `compensation_case`，禁止静默修正余额。
7. `afterCommit` 与 `@TransactionalEventListener` 在 V2 全面禁用（ArchUnit 规则阻断 `money` 包依赖
   `TransactionSynchronization`），外部调用改为 `durable_job`。

## 后果

- 正面：任一笔余额变化可追溯到 `business_event_id` 与来源单据；崩溃窗口的收敛方式可以用测试证明
  （`OutboxCrashRecoveryTest` 三段崩溃各断言净副作用为 1）；对账差异有去处而不被掩盖。
- 负面：写放大（事实 + 分录 + outbox 三处）、每笔资金动作至少一次异步投递，端到端延迟由毫秒级变为
  亚秒级；补偿工单需要人工流程配套。
- 迁移：旧 `PayRecord` 与余额只在一次性 ETL 中逐笔核验并转为 V2 期初分录，不提供旧 API 读路径。

## 拒绝的替代方案

- 继续用 `afterCommit` + 补偿定时任务：崩溃窗口无法穷尽，Redis TTL 也不能作为永久幂等。
- 引入外部事务编排/Saga：核心用例（下单→支付→结算）在同一进程同一库内即可完成，跨服务编排是多余复杂度。
- 用 Redis 记录幂等：TTL 与"历史消息永久可重放"这对矛盾不可调和。

# W2-2 / W2-3 支付业务归属真库往返 + 充值 E2E（2026-09-21 工程师 W2）

新增 `feige-bootstrap/.../money/MoneyTopUpBizChainIT.java`（真 MySQL 8.4 容器，4 例全绿）。
装配走 `MoneyConfiguration.compose(PortBundle, JooqUnitOfWork)`——与生产 Bean 同一构造顺序、同一份端口实例，
不是逐个 new 应用服务（"compose 两次导致状态不共享"这类漂移会在装配期现形）。
台架三件套按 §16.1 配齐：`V2TestSchemas.pooledDataSource`（Hikari + READ COMMITTED）+ ThreadLocalTransactionProvider，
少任何一个"多步写要么全成要么全无"就是假话。

## 覆盖的四条
1. **充值全链路**：`wallets.openWalletAccount` → `createPayment(bizType=WALLET_TOP_UP, bizId=钱包账户)`
   → 断言 `payment_order.biz_type/biz_id` **列上真有值**（BINARY(16) 原样往返）
   → `MoneyDurableJobWorker.drain(CHANNEL_CREATE_PAYMENT)` 领走外呼 → 订单 AUTHORIZED
   → 断言 `checkout_params`（V20）落库且 `clientParams` 未被丢弃（§15.5.2 收口）
   → `handleCallback(PAID, 验签通过)` → 订单 PAID + `TOP_UP` 来源分录恰好一条
   （入账账户=申请人钱包这个等式把来源判成 TOP_UP 而不是 PAYMENT_CAPTURE）
   → 钱包投影 available=5000 → `findForTenant` 回读仍带 bizType/bizId → `PAYMENT_SUCCEEDED` 事件一条。
2. **NULL 语义**：无业务归属的行两列读回 null 且**整行仍可读**（含 `listForUser` 列表路径）——
   防的就是 §12.6 那条 V15 地雷的形状（补列 + 非空校验 = 读路径整行炸）。
3. **幂等**：同键同请求重放返回首次订单、不再建第二行、biz 归属原样；
   **同键换业务归属判 `IDEMPOTENT_KEY_REUSED`**。
4. **枚举边界**：未登记的 `bizType` 在命令构造期 VALIDATION_FAILED，且库里查不到该值（不落脏列）。

## 顺带修掉的一个真实缺陷（P1）
`PaymentApplicationService.CreatePaymentCommand#requestDigest` **原本不含 bizType/bizId**。
后果：同一把幂等键换一个业务对象会被判成"同一笔请求"→ 静默重放**首次那笔订单**，
调用方拿到的是另一笔业务的订单号——比报错更糟，因为它看起来像成功。
充值的 bizId 恒等于钱包账户（已在摘要里）所以那条路径侥幸无碍；
而契约 `POST /payments` 的 bizId 由下单方传入，一旦那条路由转真就是活的。
已把两字段并入摘要。一次性代价（已写进代码注释）：改动前预留的幂等行重放时会报
IDEMPOTENT_KEY_REUSED 而不是重放首次结果——V2 无生产流量，不做兼容分支。

## 变异检验（证明这条 IT 有鉴别力，不是空跑）
只把 `JooqPaymentOrderRepository#map` 的 biz 两分量改成 null（**写路径与列保持不变**）：
`Tests run: 4, Failures: 2` —— 红的正是 `:219`（回读 bizType）与 `:259`（重放后 bizId），
而"列上真有值"的直接 SQL 断言照常绿。说明这两组断言各自测的是不同的东西：
写路径、读映射、幂等重放三处任一坏掉都会红。检验后文件按备份还原（`cmp` 确认字节一致）。

## 仍未闭合（不得当成已完成）
- 渠道是替身：真微信证书/沙箱属 BLOCKED（§6），本 IT 证的是本地链路在真库上闭合。
- ~~`PaymentView.bizType/bizId` 的 JSON 下发只在 MockMvc 台架里断言~~
  **已由 W8 的 `V2MoneyE2EIT` 在真进程上闭合**（b4a7e717，`:70-71`：充值详情回读
  `bizType == "WALLET_TOP_UP"` 且 `bizId` 非空）。本 IT 与它是两层不同的事实：
  本 IT 管"列上有没有值 + 资金动作对不对"，W8 管"交付面真的把字段吐出来"。

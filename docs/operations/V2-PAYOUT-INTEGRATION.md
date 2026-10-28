# 提现真实出款轨道接入指引（V2 PAYOUT）

> 状态：**代码骨架已闭环，真实渠道为外部依赖**。收单（微信支付/天阙）已落地；提现"打款到学生钱包/银行卡"这一步尚未接真实商户/银行渠道。本文件说明接入点、fail-closed 语义与替换步骤。

## 现状

- 提现申请：`WalletApplicationService.requestWithdrawal(...)` —— 冻结用户可用余额，登记 `kind=WITHDRAWAL` 的 PENDING 结算单。
- 管理端放款：`SettlementApplicationService.settlePendingOnly(...)` —— 内部账本把冻结分录过账（冻结→出账），这是**账本事实**。
- **缺口**：账本过账 ≠ 真钱到账。当前没有把钱实际打到学生微信零钱/银行卡的外部调用。

## fail-closed 语义（已落地）

- 端口：`com.feige.v2.money.port.PayoutGateway`。
- 缺省实现：`UnconfiguredPayoutGateway`（在 `V2MoneyConfiguration` 注册并打 WARN）。
  - `configured() = false`；
  - 任何 `payout(...)` 抛 `ErrorCode.CAPABILITY_NOT_CONFIGURED`（HTTP 503）；
  - 503 发生在把结算单推进"已出款"终态**之前**：冻结分录保持冻结，不新增资金去向，配置补齐后以同一 `businessEventId`（商户单号幂等键）重试即自愈。
- 接入点：`SettlementApplicationService.requestRealPayout(SettlementRecord)`，由 `setPayoutGateway(...)` 注入（镜像 `setWithdrawalEnabled` 后置装配范式）。

## 接入真实渠道（替换方法体）

1. 选产品：
   - 微信商家转账到零钱（`cgi-bin/transfer/batch/start` / V3 transfer）——收款人需有微信 openid；
   - 或银行代发/企业付款到银行卡（对公网银/支付渠道服务商）。
2. 在 `feige-infrastructure` 新建适配器 `WechatTransferPayoutGateway implements PayoutGateway`：
   - `payout(...)`：用 `idempotencyKey()` 作商户单号（`out_batch_no`/`out_trade_no`），组装报文，签名后调用渠道；
   - 同步成功 → `PayoutAck.acceptedSync(ref)`；渠道异步受理 → `PayoutAck.acceptedAsync(ref)`；
   - 可重试（限流/网络）与不可重试（收款人信息有误/余额不足）区分抛出，交给 durable job 重放。
3. 在 `V2MoneyConfiguration` 用 `@Primary` 替换 `payoutGateway()` Bean：
   - 建议加 `@ConditionalOnProperty(feige.v2.payout.enabled)`，缺省仍是 `UnconfiguredPayoutGateway`；
   - 配置键（商户私钥、API v3 密钥、回调地址）一律从环境变量注入，进 `docker-v2/.env.example`。
4. 回调：异步到账需要 transfer-notify-url 验签路由（与收单回调同一 `CallbackSignatureVerifier` 收件箱），验签后把对应结算单落到终态。
5. 凭证：商户号需在微信支付商户后台开通"商家转账到零钱"产品并完成人脸/API 安全配置。

## 测试

- `feige-money/.../PayoutGatewaySkeletonTest`：未接渠道 503 且结算单保持 PENDING；换入假渠道后方法体被委托、幂等键 = businessEventId。

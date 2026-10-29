# 提现真实出款轨道接入指引（V2 PAYOUT）

> 状态：**真实出款适配器已落地（微信商家转账到零钱）**。收单（微信支付/天阙）已落地；提现"打款到学生微信零钱"已可由管理端放款动作触发——前提是微信商户号已开通"商家转账到零钱"产品（外部依赖）。本文件说明现状、fail-closed 语义、启用步骤与剩余外部依赖。

## 现状

- 提现申请：`WalletApplicationService.requestWithdrawal(...)` —— 冻结用户可用余额，登记 `kind=WITHDRAWAL` 的 PENDING 结算单。
- 管理端放款：`WalletApplicationService.completeWithdrawal(withdrawalId, operatorId, payeeIdentifier)` ——
  **真实出款渠道接通时，账本落账之前先走渠道出款预检**（渠道拒绝 → 整单中止，PENDING 保留、账本不动）；
  渠道未接通时保持人工打款 + 台账记录的既有口径（payeeIdentifier 传 null，行为与引入前一致）。
- 适配器：`WechatPayoutGateway`（API v3 `/v3/transfer/batches`）—— 复用收单侧 `WechatPayGateway` 的
  商户私钥签名、平台证书响应验签、5xx/429 重试与公网 https 出站闸（`postSignedJson`）。
- 装配：`V2MoneyConfiguration#payoutGateway` —— `wechat.enabled=true` 时自动注入 `WechatPayoutGateway`；
  未启用时注册 `UnconfiguredPayoutGateway`（每笔出款 503，fail-closed）。

## fail-closed 语义

- 端口：`com.feige.v2.money.port.PayoutGateway`。
- 幂等：商户单号 `out_batch_no` 由结算单 `businessEventId`（幂等键）派生——同一结算单重试同号，
  渠道侧防重复打款；账本落账失败后重试，不会打两次款。
- 受理即异步（`ACCEPTED_ASYNC`）：渠道受理时资金已从商户账户扣出，账本同步落 SETTLED；
  单笔明细的最终失败以渠道回调/查询为准（见下方"剩余外部依赖"）。
- 拒绝发生在把结算单推进 SETTLED **之前**还是之后？——预检在账本落账之前：渠道拒绝时
  冻结分录保持冻结、结算单保持 PENDING，配置补齐后以同一幂等键重试即自愈。

## 启用步骤（外部依赖）

1. 微信支付商户后台开通"商家转账到零钱"产品，完成人脸/API 安全配置。
2. 配置（全部已有，随收单侧共用）：商户号、商户私钥、API v3 密钥、平台证书、appId
   （`feige.v2.payment.wechat.*`，经 `docker-v2/.env` 注入）。
3. `feige.v2.payment.wechat.enabled=true` → `WechatPayoutGateway` 自动装配，
   管理端放款即走真实转账；`enabled=false` 时保持人工打款 + 台账记录口径。

## 剩余外部依赖（可选项）

- **transfer 回调路由**：单笔明细转账失败（如用户注销）的逆向对账——商户可主动调
  `/v3/transfer/batches/out-batch-no` 查询接口核对；如需被动回调，需补 transfer-notify-url
  验签路由（与收单回调同一 `CallbackSignatureVerifier` 收件箱）并把失败明细转 REVERSED。
- **银行卡代发**：企业付款到银行卡需另行开通，端口已预留（`payeeIdentifier` 可扩展卡号形态）。

## 测试

- `feige-infrastructure/.../WechatPayoutGatewayTest`：报文形状（appid/out_batch_no/金额分/openid）、
  渠道拒绝抛 `PAYMENT_GATEWAY_UNAVAILABLE`、响应错钥验签拒绝、缺 `batch_id` 协议漂移拒绝。
- `feige-money/.../PayoutGatewaySkeletonTest`：未接渠道 503 且结算单保持 PENDING；幂等键 = businessEventId。
- `feige-money/.../WithdrawalPayoutPreflightTest`：幂等键透传与拒绝式守护钉子。

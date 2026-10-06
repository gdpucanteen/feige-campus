# 支付渠道 fail-closed staging 实测 — 2026-10-06

## 实测（backend-1 容器内，真实 HTTP 栈）

新注册用户携 Idempotency-Key 调 `POST /wallet/top-up`（channel=WECHAT，无商户登记）：

```json
HTTP 503
{"code":"CAPABILITY_NOT_CONFIGURED","number":10008,
 "message":"租户 1 在 WECHAT 渠道上没有登记收单商户号（feige.v2.payment.wechat.tenant-merchants），拒绝猜测"}
```

诚实降级契约验证通过：未配置 → 503 拒绝猜测 → 精确指出配置键，绝不伪装成功。

## 支付测试金字塔（全部既有，盘点确认）

| 层 | 测试 | 覆盖 |
|---|---|---|
| 网关单测 | WechatPayGatewayTest ×13 | SHA256-RSA 签名/重试预算/超时未知/响应验签/状态归一/退款 |
| 回调控制器 | PaymentCallbackControllerTest ×12 | 受理/判重/验签失败 400/405/415/空报文/天阙隔离 |
| 应用层闭环 | CallbackReplayTest ×9 | 重放幂等/伪造签名/商户不符/金额不符/关单后收款补偿/主动查询 |
| 仓储 | JooqCallbackInboxRepositoryTest 等 | 判重/决定语义 |
| E2E | V2MoneyE2EIT | 充值 201/幂等重放/409/缺键 400（-Pintegration） |

## 剩余 = 纯运营动作
见 docs/operations/V2-PAYMENT-GO-LIVE.md 六步 Runbook：
填 6 项微信凭据 → 回调 URL 报备 → 租户映射 → enabled=true → 小额真实支付验证。

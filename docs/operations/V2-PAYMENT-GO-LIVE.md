# 支付托管真渠道接入 Runbook（就绪度：代码 100%，仅差商户凭据）— 2026-10-06

## 现状

代码面已完整交付并有测试覆盖：`WechatPayGateway`（V3 签名）+ `WechatPayV3Crypto`/
`WechatPayV3CallbackVerifier`（回调验签）+ `PaymentOrder/RefundOrder/CallbackInbox`
领域（幂等回调、退款、转账）+ 未配置时拒绝式 `PaymentGatewayPort`（充值/下单一律 503
fail-closed，绝不伪装成功）。

## 开通清单（拿到微信商户资料后照此填写，一次性接通）

1. `docker-v2/.env` 填 6 项微信凭据（占位符 `CHANGE_ME` 全部替换）：
   - `WECHAT_APP_ID` / `WECHAT_APP_SECRET`
   - `WECHAT_MCH_ID`（商户号）
   - `WECHAT_API_V3_KEY`（32 字节 APIv3 密钥）
   - `WECHAT_MCH_SERIAL_NO`（商户证书序列号）
   - `WECHAT_CERT_PATH` / `WECHAT_PRIVATE_KEY_PATH`（证书/私钥挂载路径，
     建议走 docker secrets：`/run/secrets/wechat_cert.pem`、`/run/secrets/wechat_key.pem`）
2. 回调地址三项换成公网域名（必须 HTTPS）：
   - `PAYMENT_CALLBACK_URL`（支付）、`…_REFUND_URL`（退款）、`…_TRANSFER_URL`（转账）
3. 商户↔租户映射（二选一方向，配置键双写都支持）：
   - `feige.v2.payment.wechat.tenant-merchants.<租户ID>=<商户号>`（充值/下单方向）
   - `feige.v2.payment.wechat.merchant-tenants.<商户号>=<租户ID>`（回调方向；
     未登记时回调按无法归属拒收）
4. 打开总开关：`feige.v2.payment.wechat.enabled=true`（不开启时端口保持拒绝式 503）
5. 微信商户平台侧：把第 2 步的三个回调 URL 报备进商户平台，并确认服务器 IP
   （如需白名单：`PAYMENT_CALLBACK_IP_WHITELIST`）
6. 重启 backend（`docker compose up -d --no-deps --build backend`），验证：
   - `GET /actuator/health` UP；
   - 充值下单不再 503（返回预支付单）；
   - 小额真实支付一笔 → 回调进 `payment_callback_inbox` → 订单翻 PAID →
     钱包入账（对账 `money_ledger_entry`）；
   - 退款一笔 → 回调 → 订单 REFUNDED。

## 风险与注意

- 回调必须公网 HTTPS 直达 nginx（本 staging 拓扑目前仅内网，需先暴露回调域名）。
- `PAYMENT_CALLBACK_IP_WHITELIST` 留空 = 不做 IP 校验，只靠 V3 签名验签；
  生产建议填微信回调网段。
- 商户密钥属最高敏级：只进 docker secrets / 环境注入，绝不入库入仓。

## fail-closed 实测（2026-10-06）

未登记商户时 `POST /wallet/top-up` 实测返回 503 CAPABILITY_NOT_CONFIGURED，
报文精确指路本文件的配置键（audit-evidence/payment-failclosed-verification-20261006.md）。
测试金字塔四层齐全（网关 13 / 回调控制器 12 / 应用闭环 9 / E2E），无代码缺口。

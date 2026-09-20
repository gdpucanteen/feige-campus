# W2-6 commerce/money 域响应体漂移归零核验（2026-09-21，工程师 W2）

任务原文："commerce 域剩余响应体漂移归零"。结论：**当前实测 0 条，且交易域 22 条路由全部真的进了
E 段判分**（不是"没量到所以 0"）。本轮不新增主代码改动，交付的是**覆盖面上的核验证据**——
"漂移 = 0" 只有在"该量的都量了"时才有意义。

## 1. 门禁事实（主工作树，2026-09-21 04:1x）

```
$ node scripts/v2/check-contract-sync.mjs
[check-contract-sync] 契约 116 个操作 / 88 条路径
[check-contract-sync] A 前端：30 个文件、197 个调用点、绑定 110 条契约路由、登记未调用 6 条
[check-contract-sync] B 后端：OK —— 29 个 Controller 文件，112 个 @*Mapping 已比对
[check-contract-sync] D 请求体字段：52/57 条有请求体的路由已完成分量对账
[check-contract-sync] E 响应体字段：101 条完成对账，6 条返回类型不是本层记录（未判分）
[check-contract-sync] 通过：A 侧无断链，未登记差异 0；backend=OK
```

棘轮 `RESPONSE_DRIFT_MAXIMUM = 0`（§27 由 W1 收口：最后 3 条是管理动作回执缺 `auditLogId`，
根因是 `operation_audit` 从来没有写入方——不是交易域欠的）。

## 2. 交易域 22 条路由逐条在判分面上（用门禁自己的循环打印，非人工推断）

为排除"0 是因为没量到"，把门禁的 E 段循环复制一份（`scripts/v2/_w2-gate-debug.mjs`，跑完即删，
主干脚本未改），打印它**实际判分**的 key：

```
POST /api/v2/secondhand/listings [ListingView]        GET  /api/v2/secondhand/listings/{} [ListingView]
GET  /api/v2/secondhand/orders [SecondhandOrderPage]  POST /api/v2/secondhand/orders [SecondhandOrderView]
GET  /api/v2/secondhand/orders/{} [SecondhandOrderView]
POST /api/v2/secondhand/orders/{}/ship|confirm|refund|complete|arbitration [SecondhandOrderView]
GET  /api/v2/errand/orders [ErrandOrderPage]          POST /api/v2/errand/orders [ErrandOrderView]
POST /api/v2/errand/orders/{}/accept|pickup|deliver|complete|cancel [ErrandOrderView]
GET  /api/v2/errand/riders/me [RiderProfileView]      PUT  /api/v2/errand/riders/me [RiderProfileView]
GET  /api/v2/errand/riders/me/eligibility [RiderEligibilityView]
PUT  /api/v2/errand/riders/me/eligibility [RiderEligibilityView]
```

资金域同时在判分面上的 7 条：

```
GET  /api/v2/wallet [WalletView]              POST /api/v2/wallet/top-up [TopUpView]
GET  /api/v2/wallet/ledger [LedgerPage]       GET  /api/v2/payments [PaymentPage]
GET  /api/v2/payments/{} [PaymentView]        POST /api/v2/payments/{}/refund [RefundView]
GET  /api/v2/refunds/{} [RefundView]
```

⇒ 交易 + 资金共 **29 条路由逐字段对账，漂移 0**。二手五轴视图（`SecondhandOrderView`）与
`GET /api/v2/payments/{}` 的 `bizType/bizId`（本轮 W2-2 落库的两个字段）都在其中——
即"契约声明了、服务端确实下发了"这一条已有形状对账 + 真库往返（`MoneyTopUpBizChainIT`）双证。

## 3. 三条测量盲区（不是漂移，但会让"0"变得廉价，逐条登记）

1. **`POST /api/v2/payments` 返回类型是 `void` ⇒ E 段"未判分"**（6 条未判分之一）。
   该路由是诚实 503 桩（`V2PaymentController:145`，永远抛 `CAPABILITY_NOT_CONFIGURED`），
   形状无从比是合理的。**但它 javadoc 与异常文案里那句
   "bizType/bizId 也尚未进入支付聚合，收下即丢失"现在已经过时**——W2-2 已把两字段接进
   `CreatePaymentCommand` 与 `payment_order`（V23），真实缺口只剩"没有按 bizType 解析入账账户的用例出口"。
   留一句过时的自辩在桩函数里，会让下一个读到它的人以为字段还没打通。
   `feige-web/rest/money` 不在 W2 名下文件（§24.1 不跨人改），故登记不自行修，请 rest 侧负责人删那半句。
2. **另外 5 条未判分**同样不是交易域：`POST /api/v2/auth/password`、`GET /api/v2/auth/me`、
   `GET /api/v2/reconciliation/runs/{}`、`POST /api/v2/admin/boards`、`POST /api/v2/admin/activities`。
   前两条属 W1 名下，后四条属 W7/看板活动侧。
3. **`CONTRACT_ONLY_WITH_REASON` 6 条**（改密/两个渠道回调/WS/SSE/AI 流式）里没有任何交易或资金路由，
   `RESPONSE_EXEMPTIONS` 也只有 actuator 与 `GET /api/v2/ai/usage` 两条 ⇒ 交易域没有被"豁免"掉的路由。

## 4. 收口口径

W2-6 判定为**已完成**：交易域响应体漂移实测 0，且覆盖面（29 条）逐条打印可复核；
残余风险不写成"已归零"，全部落在上面第 3 节，等 rest 侧一句话修掉过时理由。

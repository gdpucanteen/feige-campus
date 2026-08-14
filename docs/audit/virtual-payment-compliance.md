# 虚拟支付合规接入方案（T2.2）

## 1. 问题

VIP/AI 等虚拟商品走普通微信支付，违反平台规则（已过 2026-04-01 整改期限，随时被下架）。

## 2. 通道选型

| 方案 | 适用场景 | iOS | Android | 备注 |
|------|---------|-----|---------|------|
| 微信虚拟支付 | 虚拟商品（VIP/AI积分/电子券） | ✅ | ✅ | 微信小程序原生支持，需开通虚拟支付类目 |
| 普通微信支付 | 实物商品（二手/跑腿） | ✅ | ✅ | 现有通道，虚拟商品须切走 |

**结论**：虚拟商品（VIP/AI积分/赞赏）全部切换到微信虚拟支付合规通道，普通微信支付仅保留实物商品。

## 3. 接入步骤

1. **开通虚拟支付类目**：在微信小程序后台 → 类目设置 → 添加"虚拟商品"类目
2. **服务端订单改造**：`PaymentServiceImpl` 创建支付时，按 `bizType` 判断虚拟/实物
   - 虚拟商品 → 调用微信虚拟支付下单 API（`/v3/ee/pay/transactions/native`）
   - 实物商品 → 现有普通支付通道（不变）
3. **回调改造**：虚拟支付回调签名/格式与普通支付不同，需新增独立回调端点
4. **小程序端**：虚拟商品购买按钮调用 `wx.requestVirtualPayment`，非 `wx.requestPayment`
5. **不留双轨**：铁律 — 虚拟商品走合规通道，普通支付路径中虚拟商品零残留

## 4. bizType 映射

| bizType | 商品类型 | 支付通道 |
|---------|---------|---------|
| vip | VIP会员 | 虚拟支付 |
| ai_token | AI积分 | 虚拟支付 |
| admire | 赞赏 | 虚拟支付 |
| secondhand | 二手商品 | 普通支付 |
| errand | 跑腿 | 普通支付 |
| party | 组局 | 普通支付 |

## 5. API 契约（通知 P5）

### 虚拟商品下单
```
POST /v1/payment/virtual/create
Request: { "bizType": "vip", "bizId": "vip_month_1" }
Response: { "orderNum": "...", "amount": 1500, "payInfo": { ... } }
```

### 虚拟支付回调
```
POST /v1/payment/virtual/callback
Headers: Wechatpay-Signature
Body: 加密回调体
```

## 6. 验收标准

- 虚拟商品订单 100% 走合规通道
- `grep -r "requestPayment" apps/mini-program/` 中无虚拟商品调用
- 普通微信支付路径中虚拟商品零残留

## 7. 排期

- Day 6: PM 与委托方拍板 → P2 实现服务端通道切换
- Day 7: P5 实现小程序端虚拟支付按钮
- Day 8: 联调 + 验收

# API 契约文档

> 本文件记录接口签名变更，供消费方并行开发。每次接口签名变更须先提交此文件。

---

## P3-T3.6: 二手商品下单接口

| 项 | 值 |
|---|---|
| 路径 | `POST /v1/secondhand/order` |
| 认证 | 需登录（JWT） |
| 限流 | `@RateLimit(key="user", limit=5, window=60)` |
| 归属人 | P3 |

### 请求体

```json
{
  "itemId": "string (必填, 商品ID)"
}
```

**注意**：金额不由客户端传入，服务端从 `Secondhand.orderCost` 获取。

### 响应体

```json
{
  "code": 200,
  "message": "下单成功",
  "data": {
    "id": "string (商品ID/订单ID)",
    "publisherId": "string (卖家ID)",
    "applicantId": "string (买家ID, 即当前登录用户)",
    "orderState": 1,  // 1=已预订(待支付)
    "orderCost": 99.50,  // 金额(服务端为准, BigDecimal)
    "schoolId": 1,
    "orderTitle": "string",
    "orderImg": "string",
    "startTime": "2026-08-12T12:00:00",
    ...
  }
}
```

### 订单状态机

```
在售(0) --[下单]--> 已预订/待支付(1) --[支付成功]--> 已售出(2, escrowState=0)
                                            |
                                            +--[超时未支付]--> 在售(0) (回滚)

已售出(2, escrowState=0) --[买家确认收货]--> 已售出(2, escrowState=1, 已放款)
                        --[退款]--> 已售出(2, escrowState=2, 已退款)
```

### 幂等规则

- 同一商品 + 同一买家，若已有 `orderState=1`（待支付）的订单，直接返回已有订单
- 不同买家对同一商品下单，CAS 保证只有一个成功

### P5 消费方接入说明

1. 二手详情页 `package_trade/pages/secondhand/detail.vue` 添加"立即购买"按钮
2. 点击后调用 `POST /v1/secondhand/order`，传入 `itemId`
3. 下单成功后跳转支付页，支付页只需 `itemId` + `orderCost`（从下单响应获取）
4. 支付调 P1-T1.1 新契约（金额全部服务端返回后展示）

---

## P3-T3.4: 组局创建接口签名变更

| 项 | 值 |
|---|---|
| 路径 | `POST /v1/party/create` |
| 变更 | `price` 字段从 `@NotNull` 改为可空，默认 `0` |
| 归属人 | P3 |

### 变更说明

- `price` 字段不再必填，小程序发布表单可不传 `price`
- 服务端默认设为 `BigDecimal.ZERO`（免费组局）
- 若客户端传入 `price`，仍校验 `@DecimalMin(0.0)`

---

## P3-T3.3: 管理端课程列表查询

| 项 | 值 |
|---|---|
| 服务方法 | `CourseTableService.pageCoursesForAdmin(page, size, schoolId, keyword)` |
| 归属人 | P3 |

### 查询规则

- `schoolId > 0`：按指定学校过滤
- `schoolId` 为空且非超管：按当前用户所在校区过滤
- `schoolId` 为空且是超管：跨校区查询全部
- `keyword` 非空：按 `courseName` LIKE 模糊搜索

### P6 消费方接入说明

admin 课程管理页调用此接口（需 P4 在 OperationController 或新建 AdminCourseController 暴露 HTTP 端点）。

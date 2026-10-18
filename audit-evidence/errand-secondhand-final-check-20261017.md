# 跑腿+二手功能完整度终检 — 改动记录（2026-10-17）

对标：美团跑腿 + 闲鱼。范围：`server-v2` + `apps/mini-program` + `apps/admin` + `packages/api-contract`。

## 一、盘点结论

### 跑腿（对标美团跑腿）

| 环节 | 状态 |
|---|---|
| 用户端发布（取送货地址/物品/费用/时间/备注） | ✅ 已有 `pages-trade/errand-publish` + `POST /api/v2/errand/orders` |
| 实时状态跟踪 | ✅ 已有订单状态轮询/详情 |
| **骑手位置预估（发布者视角）** | ⚠️→✅ **本次补齐**：后端 `ErrandLocationService.summary()` 早已实现但从未暴露 HTTP；发布者看不到骑手位置 |
| 收货码展示 | ✅ 已有 `GET /{id}/receipt-code` + 前端展示 |
| 订单完成后评价 | ❌ 无（无表/无端点/无前端；骑手档案接口已明确标注省略原因） |
| 骑手端接单广场/抢单/到店/取货/送达/完成 | ✅ 已有 OPEN 广场、accept/release/pickup/deliver/receipt-code |
| 骑手收入统计 | ❌ 无（`RiderProfileView.completedCount` 恒 0、注释说明端口未提供计数） |
| 管理端订单/骑手/SLA | ✅ 已有 `admin/errand`、`riders`、`sla-tasks`、`zones`、`settings`，后端 `V2AdminErrandController` 全量 |

### 二手（对标闲鱼）

| 环节 | 状态 |
|---|---|
| 双列瀑布流/价格醒目/成色标签 | ✅ `secondhand-order/index.vue` DISCOVER 双列瀑布 |
| 大图轮播/卖家信息/立即购买 | ✅ swiper + 卖家卡 + 下单 |
| 发布流程（拍照/标题/描述/价格/分类/成色） | ✅ `listing-publish` |
| 订单流 拍下→付款→发货→收货→评价/退款 | ✅ 全链路 + `POST/GET /{id}/rating` |
| 管理端商品审核/纠纷处理 | ✅ `secondhand/review.vue` + `admin/orders` 仲裁/强制退款 |

二手板块前后端闭环完整，无缺口。

## 二、本次改动（最小改动，仅补"后端有 service 但没暴露"的接线缺口）

1. **OpenAPI 契约** `packages/api-contract/openapi.yaml`
   - 新增 `GET /api/v2/errand/orders/{id}/location`（operationId `getErrandLocation`，x-roles STUDENT）
   - 新增 schema `ErrandLocationSummary`（status/anomalyReason/displayLatitude/displayLongitude/lastReportAt/consented/serverNow，坐标展示精度取整、精确坐标不下发）
   - 已跑 `pnpm api:generate` 重生成 `schema.d.ts`

2. **后端控制器** `server-v2/feige-web/.../commerce/V2ErrandOrderController.java`
   - 新增 `@GetMapping("/{id}/location")` 调用既有 `ErrandLocationService.summary(tenantId, orderId, actor)`（参与方/管理员资格在应用服务内判掉）
   - 新增视图记录 `ErrandLocationSummaryView`
   - `mvn -pl feige-web -am compile` 通过（exit 0）

3. **前端服务** `apps/mini-program/src/v2/services/api/trade.ts`
   - 新增 `getErrandLocation(orderId)`

4. **前端页面** `apps/mini-program/src/v2/pages-trade/errand-order/index.vue`
   - 发布者在 ACCEPTED/PICKED_UP 态看到"骑手位置：lat, lng（N 分钟前）"，未同意定位/无轨迹点如实显示占位，不编造地图
   - 接入 `syncFulfillmentPanels`，失败不打断主流程

## 三、验证

- `pnpm api:generate`：OK
- `mvn -pl feige-web -am compile -DskipTests`：BUILD SUCCESS（exit 0）
- `node scripts/v2/check-contract-sync.mjs`：通过（A 侧无断链、漂移 0）
- `pnpm type-check`：本次改动的 `errand-order/index.vue`、`trade.ts` 无任何报错；残留报错均为存量、不在本次改动文件内：
  - `pages-trade/secondhand-order/index.spec.ts`（DOMWrapper/重复标识符等，WIP 测试）
  - `pages/feed/index.vue`（@types/qrcode 默认导出，与本任务无关）

## 四、明确未补（非"接线缺口"，属新建子系统，按最小改动原则不在终检 rush）

- **跑腿订单完成后评价**：需新建 `errand_transaction_rating` 表（V92+U92+schema_catalog）、领域实体、仓储、应用服务、控制器、契约与前端表单，对标 `secondhand_transaction_rating`。骑手档案接口已主动省略，避免把"还没评价"与"好评率 0%"混淆。建议作为独立增量排期，不在终检内建表。
- **骑手收入/完成单统计**：`RiderProfileView.completedCount` 恒 0，需在 `errand_order` 上做完成事实聚合读模型并补契约与前端。同上，建议独立增量。

以上两项在盘点中如实列出，未擅自建表 rush。

# 迁移前端点清单（27 条）与迁移后归属

来源：迁移前 `V2AdminErrandController.java`（HEAD 32de7845，1276 行）逐条解析 + 迁移后 4 个控制器逐条解析。
对比字段：HTTP method、完整 path、handler、方法注解（含 `@ResponseStatus`）、完整签名（含 `@RequestParam/@RequestBody/@Valid`）、
请求体类型、响应类型、幂等头校验、`AdminAuditService.SensitiveAction` 审计动作、`AdminStateVocabulary` 出参闸键、`HttpServletResponse` 头写入、`V2Wire` 折算。
逐字段 diff **全部为空**；端点集合 before=27 / after=27；分组 5+8+4+10=27。

| 迁移后控制器 | 端点数 |
|---|---|
| `V2AdminErrandOrderController` | 5 |
| `V2AdminErrandRiderController` | 8 |
| `V2AdminErrandConfigController` | 4 |
| `V2AdminErrandRiskController` | 10 |

| # | HTTP | path | handler | 迁移前类 | 迁移后类 | 请求体 | 响应 | 状态注解 | 幂等 | 审计动作 | 出参闸 | diff |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1 | GET | `/api/v2/admin/errand/config` | `getErrandConfig` | `V2AdminErrandController` | `V2AdminErrandConfigController` | — | `ErrandConfigBoard` | — | — | — | — | 空 |
| 2 | GET | `/api/v2/admin/errand/orders` | `listAdminErrandOrders` | `V2AdminErrandController` | `V2AdminErrandOrderController` | — | `AdminErrandOrderPage` | — | — | — | — | 空 |
| 3 | GET | `/api/v2/admin/errand/orders/{id}` | `getAdminErrandOrder` | `V2AdminErrandController` | `V2AdminErrandOrderController` | — | `AdminErrandOrderDetail` | — | — | — | `emitOrOmit:AdminErrandOrderRow.itemType` | 空 |
| 4 | GET | `/api/v2/admin/errand/rescue-queue` | `listErrandRescueQueue` | `V2AdminErrandController` | `V2AdminErrandOrderController` | — | `AdminErrandOrderPage` | — | — | — | — | 空 |
| 5 | GET | `/api/v2/admin/errand/riders` | `listAdminRiders` | `V2AdminErrandController` | `V2AdminErrandRiderController` | — | `AdminRiderPage` | — | — | — | `requireState:riders` | 空 |
| 6 | GET | `/api/v2/admin/errand/riders/{id}/documents` | `riderDocuments` | `V2AdminErrandController` | `V2AdminErrandRiderController` | — | `AdminRiderDocumentsView` | — | — | `ERRAND_RIDER_DOCUMENTS_VIEW` | — | 空 |
| 7 | GET | `/api/v2/admin/errand/risk-appeals` | `listErrandRiskAppeals` | `V2AdminErrandController` | `V2AdminErrandRiskController` | — | `ErrandRiskAppealListResponse` | — | — | — | — | 空 |
| 8 | GET | `/api/v2/admin/errand/sla-tasks` | `listErrandSlaTasks` | `V2AdminErrandController` | `V2AdminErrandRiskController` | — | `ErrandSlaTaskPage` | — | — | — | — | 空 |
| 9 | POST | `/api/v2/admin/errand/config/drafts` | `createErrandConfigDraft` | `V2AdminErrandController` | `V2AdminErrandConfigController` | `ErrandConfigDraftRequest` | `ErrandFulfillmentConfigView` | @ResponseStatus(HttpStatus.CREATED) | requireIdempotency | — | — | 空 |
| 10 | POST | `/api/v2/admin/errand/config/drafts/{id}/publish` | `publishErrandConfig` | `V2AdminErrandController` | `V2AdminErrandConfigController` | `ErrandConfigPublishRequest` | `ErrandFulfillmentConfigView` | @ResponseStatus(HttpStatus.CREATED) | requireIdempotency | `CONFIG_PUBLISH` | — | 空 |
| 11 | POST | `/api/v2/admin/errand/config/rollback` | `rollbackErrandConfig` | `V2AdminErrandController` | `V2AdminErrandConfigController` | `ErrandConfigRollbackRequest` | `ErrandFulfillmentConfigView` | @ResponseStatus(HttpStatus.CREATED) | requireIdempotency | `CONFIG_ROLLBACK` | — | 空 |
| 12 | POST | `/api/v2/admin/errand/orders/{id}/contact` | `viewAdminErrandContact` | `V2AdminErrandController` | `V2AdminErrandOrderController` | `AdminContactRequest` | `AdminContactView` | — | — | `ERRAND_CONTACT_VIEW` | — | 空 |
| 13 | POST | `/api/v2/admin/errand/orders/{id}/dispute/resolve` | `resolveErrandDispute` | `V2AdminErrandController` | `V2AdminErrandRiskController` | `ErrandDisputeResolveRequest` | `AdminActionReceipt` | — | requireIdempotency | `ERRAND_DISPUTE_RESOLVE` | `requireEmitted:AdminActionReceipt.state` | 空 |
| 14 | POST | `/api/v2/admin/errand/orders/{id}/post-completion-dispute/resolve` | `resolveErrandPostCompletionDispute` | `V2AdminErrandController` | `V2AdminErrandRiskController` | `ErrandDisputeResolveRequest` | `AdminActionReceipt` | — | requireIdempotency | `ERRAND_DISPUTE_RESOLVE` | `requireEmitted:AdminActionReceipt.state` | 空 |
| 15 | POST | `/api/v2/admin/errand/orders/{id}/receipt-code/reset` | `resetErrandReceiptCode` | `V2AdminErrandController` | `V2AdminErrandOrderController` | `ReceiptResetRequest` | `ResetReceipt` | — | requireIdempotencyKey | `RECEIPT_CODE_RESET` | `requireEmitted:AdminActionReceipt.state` | 空 |
| 16 | POST | `/api/v2/admin/errand/orders/{id}/rider-default` | `declareErrandRiderDefault` | `V2AdminErrandController` | `V2AdminErrandRiskController` | `ErrandRiderDefaultRequest` | `AdminActionReceipt` | — | requireIdempotency | `ERRAND_RIDER_DEFAULT` | `requireEmitted:AdminActionReceipt.state` | 空 |
| 17 | POST | `/api/v2/admin/errand/orders/{id}/risk` | `markErrandRisk` | `V2AdminErrandController` | `V2AdminErrandRiskController` | `ErrandRiskMarkRequest` | `AdminActionReceipt` | — | requireIdempotency | `ERRAND_RISK_MARK` | `requireEmitted:AdminActionReceipt.state` | 空 |
| 18 | POST | `/api/v2/admin/errand/orders/{id}/risk-appeals` | `fileErrandRiskAppeal` | `V2AdminErrandController` | `V2AdminErrandRiskController` | `ErrandRiskAppealFileRequest` | `AdminErrandRiskAppealRow` | @ResponseStatus(HttpStatus.CREATED) | requireIdempotency | — | — | 空 |
| 19 | POST | `/api/v2/admin/errand/orders/{id}/sla-tasks` | `createErrandSlaTask` | `V2AdminErrandController` | `V2AdminErrandRiskController` | `ErrandSlaTaskCreateRequest` | `AdminErrandSlaTaskRow` | @ResponseStatus(HttpStatus.CREATED) | requireIdempotency | — | `requireEmitted:AdminErrandSlaTaskRow.kind`<br>`requireEmitted:AdminErrandSlaTaskRow.layer`<br>`requireEmitted:AdminErrandSlaTaskRow.status` | 空 |
| 20 | POST | `/api/v2/admin/errand/riders/{id}/approve` | `approveErrandRider` | `V2AdminErrandController` | `V2AdminErrandRiderController` | `RiderApprovalRequest` | `AdminActionReceipt` | — | requireIdempotency | `ERRAND_RIDER_APPROVE` | `requireEmitted:AdminActionReceipt.state` | 空 |
| 21 | POST | `/api/v2/admin/errand/riders/{id}/deny` | `denyErrandRider` | `V2AdminErrandController` | `V2AdminErrandRiderController` | `RiderDenialRequest` | `AdminActionReceipt` | — | requireIdempotency | `ERRAND_RIDER_DENY` | `requireEmitted:AdminActionReceipt.state` | 空 |
| 22 | POST | `/api/v2/admin/errand/riders/{id}/qualification` | `setErrandRiderQualification` | `V2AdminErrandController` | `V2AdminErrandRiderController` | `RiderQualificationRequest` | `AdminActionReceipt` | — | requireIdempotency | `ERRAND_RIDER_QUALIFY` | `requireEmitted:AdminActionReceipt.state` | 空 |
| 23 | POST | `/api/v2/admin/errand/riders/{id}/service-window` | `setErrandRiderServiceWindow` | `V2AdminErrandController` | `V2AdminErrandRiderController` | `RiderServiceWindowRequest` | `AdminActionReceipt` | — | requireIdempotency | `ERRAND_RIDER_SERVICE_WINDOW` | `requireEmitted:AdminActionReceipt.state` | 空 |
| 24 | POST | `/api/v2/admin/errand/riders/{id}/service-zone` | `setErrandRiderServiceZone` | `V2AdminErrandController` | `V2AdminErrandRiderController` | `RiderServiceZoneRequest` | `AdminActionReceipt` | — | requireIdempotency | `ERRAND_RIDER_SERVICE_ZONE` | `requireEmitted:AdminActionReceipt.state` | 空 |
| 25 | POST | `/api/v2/admin/errand/riders/{id}/suspend` | `suspendErrandRider` | `V2AdminErrandController` | `V2AdminErrandRiderController` | `RiderSuspensionRequest` | `AdminActionReceipt` | — | requireIdempotency | `ERRAND_RIDER_SUSPEND` | `requireEmitted:AdminActionReceipt.state` | 空 |
| 26 | POST | `/api/v2/admin/errand/risk-appeals/{id}/resolve` | `resolveErrandRiskAppeal` | `V2AdminErrandController` | `V2AdminErrandRiskController` | `ErrandRiskAppealResolveRequest` | `AdminActionReceipt` | — | requireIdempotency | `RISK_APPEAL_RESOLVE` | `requireEmitted:AdminActionReceipt.state` | 空 |
| 27 | POST | `/api/v2/admin/errand/sla-tasks/{id}/close` | `closeErrandSlaTask` | `V2AdminErrandController` | `V2AdminErrandRiskController` | `ErrandSlaTaskCloseRequest` | `AdminActionReceipt` | — | requireIdempotency | `SLA_TASK_CLOSE` | `requireEmitted:AdminActionReceipt.state` | 空 |

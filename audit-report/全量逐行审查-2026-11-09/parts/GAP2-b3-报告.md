# GAP2-b3 尾部控制器/配置/样式 逐行审查报告（L1）
> 审查范围：server-v2 feige-web/feige-bootstrap/feige-commerce 尾部类 + mini-program 尾部样式段 + admin nav-config，45 文件；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 1 / P3 1；A 2 / B 0 / C 0
- 一句话判断：本切片以尾部 helper、CSS 样式段、小型配置类和公开只读端点为主，整体质量良好；唯一实质问题是 V2AdminRoleController 缺 UUID 入参前置校验，与同包其他管理控制器不一致。

## 2. 最致命的 3 条（带 file:line）
1. [GAP2-b3-P2-001] server-v2/feige-web/.../admin/V2AdminRoleController.java:169,178,186,188 — path variable / request body 中的 accountId、roleId 直接传给 PublicId.parse()，无 PublicId.isValid() 前置校验，畸形 UUID 可能落为 500 而非 400。

## 3. 逻辑正确性判读
- **状态机**：本切片不含状态机核心（尾部 helper / 配置 / 样式），不适用。
- **并发/幂等/事务**：V2ErrandUrgeController 强制要求 Idempotency-Key 头但服务端不消费（注释明确说明由催单冷却 CAS 承担去重），设计自洽。V2JooqTransactionConfiguration 用 ThreadLocalTransactionProvider 保证同线程多仓储写共享事务，注释解释了为何不能用 SpringTransactionProvider，与 RegisterAtomicityVerticalSliceIT 教训一致。
- **金额账务**：本切片不含金额计算。V2AdminFundsController 出参用 long amountMinor / balanceAfterMinor（最小分单位），不裸传 BigDecimal，口径正确。
- **租户越权**：所有需登录的端点均调用 V2Requests.tenant(request) 或 V2AdminRequests.administrator(request)，不接受请求体里的租户 ID。V2ErrandCampusController 用 actor.tenantId() 过滤校区目录，不传 campusId 入参。V2ErrandHandoffInboxController 用 viewer.actorId() 限定"只看转给我的单"。V2ContactSupportClientController 匿名可达但只回二维码媒体 ID + 公告，不回管理面元数据。
- **失败态降级**：V2MiniProgramController fail-closed（微信网关未配置抛 503，不下发假 PNG）。PaymentCallbackConfiguration 条件装配，未启用时控制器 ObjectProvider 判空 503。V2OutboxDispatcherConfiguration worker-id 未配置时随机后缀兜底（单机开发场景），生产由 k8s Pod 名注入。
- **契约一致性**：V2NotificationSubscriptionController、V2LowcodeRuntimeController、V2ErrandCampusController 等均用 record 承接响应，字段与注释中标注的契约 schema 同名同形。
- **可观测性**：ErrorEnvelopeWriter 集中写错误信封，过滤器链和流式出口共用同一形状。限流过滤器注册在 security filter 之后（order = DEFAULT_FILTER_ORDER + 10），确保 429 响应带 traceId。

## 4. 功能完备性缺口
本切片无核心业务逻辑，不涉及"能不能上线做生意"的功能缺口。

## 5. findings 明细
### GAP2-b3-P2-001
- **位置**：server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminRoleController.java:169,178,186,188
- **问题**：path variable `accountId`、`roleId` 及 body 中的 `roleId` 直接传入 `PublicId.parse()`，缺少同包其他管理控制器统一使用的 `PublicId.isValid(raw)` 前置校验 + `VALIDATION_FAILED` 抛出。同批次的 V2AdminErrandRiskController、V2AdminErrandOrderController、V2AdminErrandRiderController、V2AdminApprovalController、V2AdminSecondhandReviewController、V2AdminRewardController、V2AdminSecondhandProfileController、V2AdminReportController、V2AdminErrandZoneController、V2AdminSecondhandDisputeController 均有 requireId/requireIdempotency helper，唯独本文件没有。
- **影响**：畸形 UUIDv7 字符串传入时，`PublicId.parse()` 抛 IllegalArgumentException，可能被全局异常处理器映射为 500 而非 400 VALIDATION_FAILED，且错误信息可能暴露内部类名。管理端角色分配/删除是高权限操作，入参校验缺失虽不直接导致越权，但影响输入面一致性。
- **证据原文**：`var view = permissions.assignmentOf(actor, PublicId.parse(accountId));`（line 169）；`permissions.deleteRole(actor, V2Requests.context(request), PublicId.parse(roleId));`（line 178）；`PublicId roleId = body.roleId() == null || body.roleId().isBlank() ? null : PublicId.parse(body.roleId());`（line 186）
- **建议**：补 `requireId(String raw)` static helper（与其他 admin controller 同款），在 4 处 PublicId.parse 前调用。
- **处置**：A（技术缺陷可直接修）

### GAP2-b3-P3-001
- **位置**：server-v2/feige-web/src/main/java/com/feige/v2/web/rest/V2ForumSettingsClientController.java:24
- **问题**：响应类型为 `Map<String, Object>`，内部 key 为字符串字面量 `"values"`。同批次其他只读端点均用 record 承接响应（如 ErrandCampusView、SubscribeConfigResponse、LowcodeRuntimePage），此处用松散 Map 导致 OpenAPI 契约无编译期校验，key 名漂移不会触发类型错误。
- **影响**：契约同步门禁（check-contract-sync）对 Map 结构的校验力度弱于 record；若 key 改名，前端与后端不会同时报错。
- **证据原文**：`return Map.of("values", ForumSettingRegistry.clientView(settings.current().values()));`
- **建议**：改为 `public record ForumSettingsClientView(Map<String,Object> values) {}`，与同包其他端点风格一致。
- **处置**：A

## 6. 覆盖账本摘要
45 文件全部完整读至末行，无异常项。详见 ledger CSV。

## 7. 旧结论复核
本切片为尾部补读批次，未对照旧报告条目。

## 8. 死代码与半成品清单
本切片无死代码/半成品。前端 .vue 文件尾部段纯为 `<style>` 块，模板与脚本部分已在前置批次覆盖。

## 9. 本次审不出结论的问题
- V2AdminRoleController 中 PublicId.parse() 对畸形输入的实际异常类型与全局映射结果，需 L3 运行时发一个畸形 UUID 请求确认返回 400 还是 500。
- 前端 .vue 尾部 CSS 段不涉及交互逻辑，交互元素清单由前置脚本段审查批次覆盖。

## 10. 自检
- 抽 3 条 finding 回读：
  1. GAP2-b3-P2-001 → 回读 V2AdminRoleController.java:163-192，确认 line 169/178/186/188 四处确无 isValid 前置校验，成立。
  2. GAP2-b3-P3-001 → 回读 V2ForumSettingsClientController.java:23-26，确认返回 `Map.of("values", ...)`，成立。
  3. 反向抽查一条"无问题"项 → V2ErrandUrgeController.java:34-46，确认要求 Idempotency-Key 头 + PublicId.isValid 校验 + tenant 鉴权，无遗漏，成立。
- ledger 覆盖清单 45 行，与 inventory 文件数一致。

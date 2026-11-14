# GAP2-b4 尾部补读 逐行审查报告（L1）
> 审查范围：清单 45 个文件尾部段（从 start+1 到末行）；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 1；A 1 / B 0 / C 0
- 一句话判断：本切片均为各文件尾部（DTO record、私有 helper、CSS 收尾、接口定义），未发现阻断性问题；仅 1 处 P3 一致性小瑕疵。

## 2. 最致命的 3 条
本切片无 P0/P1。P3 条目见下。

## 3. 逻辑正确性判读
- **状态机**：尾部段未涉及状态机迁移。
- **并发/幂等/事务**：`DomainEventPublisher`（1-14）接口契约明确要求 outbox 与聚合 CAS 同事务，禁止 afterCommit/内存事件，符合规范。
- **金额账务**：尾部段未涉及金额计算。
- **租户越权**：`V2AdminReviewNotificationController.java:39-42` SSE 订阅用 `actor.tenantId()` 做租户隔离，无 IDOR。各 controller ID 参数均经 `PublicId.isValid()` UUIDv7 校验。
- **失败态降级**：`RestErrorHandler.java:172-180` Retry-After 仅对 retryable 且 httpStatus∈{409,429,503} 返回 1s，500 不发，逻辑正确。
- **契约一致性**：各 record 字段均带 Bean Validation 注解（@Size/@NotBlank/@Pattern/@DecimalMin 等），与 OpenAPI 约束方向一致。
- **可观测性**：尾部段未涉及日志/指标。

## 4. 功能完备性缺口
尾部段均为已有功能的收尾代码，无新功能缺口。

## 5. findings 明细

### GAP2-b4-P3-001（A）
- 位置：`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminDirectMessageController.java:124-128`
- 问题：`requireReason` 仅校验最小长度（≥2 字符），未设上限；同类 controller（如 `V2AdminErrandProfileController.java:137-143`）同时校验 min 与 max（`REASON_MAX_LENGTH`）。
- 影响：管理员查看私信时可提交超长 reason 入审计日志，可能撑大表行/拖慢审计查询；不影响安全，仅一致性与资源边界。
- 证据：`if (reason == null || reason.strip().length() < 2) { throw ... }` —— 无 `> MAX` 判断。
- 建议：补 `reason.strip().length() > REASON_MAX_LENGTH` 上限判断，与兄弟 controller 对齐。
- 处置：A（直接修，加一行长度上限）。

## 6. 覆盖账本摘要
45 文件全部完整读至末行。其中 15 个文件 start 即末行（GAP 段为空，前序审查已读到 EOF），含 9 个 `index.config.ts` 页面配置文件、6 个 repository/config 收尾。异常项：无。详见 ledger.csv。

## 7. 旧结论复核
- `V2AdminRequests.java:82-90` clientIp/XFF 问题：注释自述"没有可信代理白名单"，并指向 `docs/operations/V2-OPERATIONS.md` 第 7 节。属旧结论已记录项，本轮代码确认注释仍在，未修复——但这是已知运维配置问题，不在本切片新增 finding。

## 8. 死代码与半成品清单
本切片尾部段未发现死代码。`DomainEventPublisher` 是端口接口，有实现方（outbox worker），非死代码。

## 9. 本次审不出结论的问题
- `V2AdminForumSettingsController.java:73` `Map<String, Object> overrides`：未类型化 map，无法从尾部段确认 service 层是否对 key 做白名单校验。需读 service 层才能定论（归 wave2 跨文件追踪）。

## 10. 自检
- 抽 3 条回读：
  1. V2AdminDirectMessageController.java:124-128 → 确认 requireReason 无上限，成立。
  2. V2AdminErrandProfileController.java:137-143 → 确认有上下限，对比成立。
  3. V2AdminForumSettingsController.java:70-74 → 确认 overrides 为 Map<String,Object>，成立。
- ledger 覆盖清单 45/45 文件，无遗漏。
- 无"读目录当读文件"。

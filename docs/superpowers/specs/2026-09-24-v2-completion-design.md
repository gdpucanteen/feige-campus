# V2 Completion Design

## Goal

将 Feige Campus V2 从“结构与单元测试基本通过”推进到可验证、可上线的完整系统：先关闭安全和数据正确性阻断，再实现或移除所有未装配能力，最后完成真实基础设施与发布验收。

## Scope and order

1. **Security and correctness:** enforce tenant view scope for student verification and exports; persist Inbox event metadata; fix cursor-list filtering state.
2. **Contract and gate integrity:** make V2-only, route, contract, gate-runtime, metric, and alert checks inspect the V2 tree and fail closed on blind spots.
3. **Business closure:** every `CAPABILITY_NOT_CONFIGURED` endpoint is either implemented with a real adapter and E2E test or removed consistently from OpenAPI and clients.
4. **Operations:** complete metric emission, alert delivery, Docker-backed E2E, migration/rollback, staging cutover, import verification, and production cutover.

## Security invariants

- A platform role is cross-school only when `ActiveTenant.PLATFORM_SCOPE` is present in `viewScope`.
- All read, review, revoke, export, and download paths use `viewScopeAllowed(targetSchoolId)`.
- Inbox rows retain event type, aggregate type, aggregate ID, payload hash, and consumer group exactly as received.

## Completion criteria

- No unauthorized cross-school read or write is possible under the role/scope matrix.
- No production endpoint used by a shipped UI returns a permanent capability placeholder.
- V2 strict scan, all gate scripts, frontend/backend tests, and Docker-backed E2E pass with fresh reports.
- Staging rollback and failure-injection evidence exists before production cutover.

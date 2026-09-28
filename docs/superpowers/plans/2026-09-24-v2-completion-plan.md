# V2 Completion Implementation Plan

> **For agentic workers:** Execute each task with a failing test first, then minimal implementation, then the listed verification command.

**Goal:** Close V2 security, correctness, capability, observability, and release gaps until the repository and real infrastructure meet the V2 completion design.

**Architecture:** Preserve the existing V2 bounded modules and ports. Centralize tenant-scope decisions in `ActiveTenant`; keep transport adapters thin; use integration tests for database, broker, cache, search, storage, and external callbacks. Do not reintroduce V1 compatibility paths.

**Tech Stack:** Java 21, Spring Boot 3.5, jOOQ/MyBatis-Plus, Flyway, RabbitMQ, Redis, Elasticsearch, Vue 3/TypeScript, Vitest, Maven, Docker Testcontainers.

## Global Constraints

- V2-only behavior and `/api/v2/**` contracts are authoritative.
- Money uses `BigDecimal`; all writes remain transactional and idempotent.
- Every production behavior change requires a regression test.
- A capability is either fully implemented and tested or removed from contract and clients.

### Task 1: Tenant scope enforcement

**Files:**
- Modify `server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/StudentVerificationApplicationService.java`
- Modify `server-v2/feige-identity/src/main/java/com/feige/v2/identity/domain/EvidenceReader.java`
- Modify `server-v2/feige-identity/src/main/java/com/feige/v2/identity/domain/EvidenceAccessRule.java`
- Modify `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/AdminQueryService.java`
- Modify `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/AdminExportJobWorker.java`
- Test identity and platform scope matrices.

- [ ] Add failing tests for platform role without `PLATFORM_SCOPE` and with it.
- [ ] Replace role-only checks with `viewScopeAllowed(targetSchoolId)`.
- [ ] Run identity/platform tests and the full V2 Maven suite.

### Task 2: Inbox metadata integrity

**Files:**
- Modify `server-v2/feige-platform/src/main/java/com/feige/v2/platform/event/InboxEvent.java`
- Modify `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqInboxRepository.java`
- Modify `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/platform/JooqInboxRepositoryTest.java`

- [ ] Add a failing round-trip assertion for event and aggregate metadata.
- [ ] Persist and read actual metadata, never placeholders.
- [ ] Run repository tests and the inbox integration test.

### Task 3: Cursor filtering and export correctness

**Files:**
- Modify `apps/admin/src/v2/views/shared/useCursorList.ts`
- Modify `apps/admin/src/v2/views/users/index.vue`
- Modify `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/AdminQueryService.java`
- Modify `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/AdminExportJobWorker.java`

- [ ] Add a failing second-page search test.
- [ ] Preserve a load-more state when local filtering yields zero rows but the server has more pages.
- [ ] Remove or delegate the single-batch export implementation.
- [ ] Add a >500-row export and scope test.

### Task 4: Gate and contract coverage

**Files:**
- Modify `scripts/check-api-route-sync.mjs`
- Modify relevant `scripts/v2/check-*.mjs` and CI workflow files.

- [ ] Add failing fixtures for V2 route discovery, self-tests, dependency installation, and dynamic call sites.
- [ ] Scan `apps/**/src/v2` and `server-v2`.
- [ ] Make unresolved contract response/request fields fail instead of being informational.
- [ ] Make every required gate execute in CI.

### Task 5: Capability closure

- [ ] Build an endpoint inventory from OpenAPI and controllers.
- [ ] For each `CAPABILITY_NOT_CONFIGURED`, implement the adapter/domain path and an E2E test, or remove the endpoint and every client/UI reference.
- [ ] Re-run contract generation and route checks after every domain batch.

### Task 6: Observability and release

- [ ] Register every alert metric or remove its rule.
- [ ] Repair runbooks and Alertmanager delivery.
- [ ] Run Docker-backed E2E, migration/rollback, staging cutover, failure injection, import parity, and production readiness checks.
- [ ] Require `assert-v2-only --strict` and all release gates to pass.

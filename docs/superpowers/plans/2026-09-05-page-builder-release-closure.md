# Page Builder Release Closure Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn the page builder from a single mutable schema row into a validated, versioned, auditable and recoverable release pipeline shared by the Admin editor and Mini Program renderer.

**Architecture:** Keep `bbs_page_template` as the tenant-scoped page aggregate and current draft index. Add immutable revision rows and an outbox-backed release worker; all writes use optimistic locking and all reads select a school-specific published revision before the global fallback. The shared TypeScript schema package owns runtime validation and normalization while each platform keeps its renderer.

**Tech Stack:** Java 21, Spring Boot 3.5, MyBatis-Plus, MySQL/Flyway, Redis, RabbitMQ-compatible outbox worker, Vue 3, TypeScript, Taro 4, Vitest, JUnit 5, Playwright.

## Global Constraints

- Work only inside `C:\Users\Admin\Desktop\feige-campus`.
- Preserve unrelated user changes and do not use destructive git reset/checkout commands.
- Node.js must remain `>=22.0.0`; pnpm must remain `>=10.0.0`.
- New page schemas must reject unknown block types, invalid action URLs, malformed JSON, excessive depth/count/size, and unsafe media protocols.
- Every write endpoint must enforce school scope, admin authorization, optimistic locking, and idempotency where a client mutation id is provided.

### Task 1: Shared Schema Runtime Contract

**Files:**
- Modify: `packages/page-renderer-schema/src/types.ts`
- Modify: `packages/page-renderer-schema/src/index.ts`
- Create: `packages/page-renderer-schema/src/validation.ts`
- Test: `packages/page-renderer-schema/src/validation.spec.ts`

**Interfaces:**
- Produces `CURRENT_SCHEMA_VERSION`, `parsePageSchema(input: unknown): SchemaParseResult`, `normalizeLegacySchema(input: unknown): unknown`, and `validateActionUrl(url: string): boolean` for Admin and Mini Program.

- [ ] Write tests for canonical schemas, legacy block arrays, unknown blocks, malformed JSON, unsafe URLs, depth/size limits, and hidden block normalization.
- [ ] Run the focused Vitest test and confirm the new tests fail before implementation.
- [ ] Implement unknown-safe parsing and normalization without `any`; keep block props typed as `unknown` at the boundary.
- [ ] Export the runtime contract and update both consumers to parse before rendering or saving.
- [ ] Run `pnpm --filter @feige/page-renderer-schema test` and `pnpm --filter @feige/page-renderer-schema type-check`.

### Task 2: Database Revision and Outbox Model

**Files:**
- Create: `server/feige-web/src/main/resources/db/migration/V29__page_template_revisions.sql`
- Create: `server/feige-web/src/main/resources/db/migration/rollback/U29__rollback_page_template_revisions.sql`
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/entity/PageTemplateRevision.java`
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/entity/PageTemplateReleaseOutbox.java`
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/mapper/PageTemplateRevisionMapper.java`
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/mapper/PageTemplateReleaseOutboxMapper.java`
- Modify: `server/feige-service/src/main/java/com/feige/service/domain/operation/entity/PageTemplate.java`

**Interfaces:**
- Revision fields: `id`, `templateId`, `revisionNo`, `schema`, `schemaHash`, `source`, `createdBy`, `createdAt`.
- Outbox fields: `id`, `releaseId`, `templateId`, `revisionId`, `schoolId`, `state`, `attempts`, `nextAttemptAt`, `lastError`, `createdAt`, `processedAt`.

- [ ] Add migration tests that assert V29 is ordered after V28, is idempotent, and backfills one revision per existing template.
- [ ] Implement tables, indexes, foreign-key-safe references, pointer columns, and a unique `(template_id, revision_no)` constraint.
- [ ] Implement MyBatis entities and mappers with the existing logical-delete and timestamp conventions.
- [ ] Run migration consistency checks and Maven compilation.

### Task 3: Versioned Page Template Service

**Files:**
- Modify: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/PageTemplateService.java`
- Modify: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/PageTemplateServiceImpl.java`
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/PageTemplateReleaseOutboxService.java`
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/PageTemplateReleaseOutboxServiceImpl.java`
- Test: `server/feige-service/src/test/java/com/feige/service/PageTemplateServiceVersioningTest.java`

**Interfaces:**
- `saveDraft(PageTemplateDraftCommand command): PageTemplateDraftResult`
- `publish(PageTemplatePublishCommand command): PageTemplateReleaseResult`
- `listVersions(long templateId, int page, int pageSize, int schoolId): PageResult<PageTemplateRevision>`
- `rollback(PageTemplateRollbackCommand command): PageTemplateDraftResult`
- `getPublishedByKey(String pageKey, Integer schoolId): PageTemplatePublishedResult`

- [ ] Add failing tests for stale version conflicts, school-specific precedence, revision immutability, idempotent publish, rollback-as-new-revision, and cache failure isolation.
- [ ] Implement transactional draft save with schema hash, revision increment, expected-version update, and client mutation deduplication.
- [ ] Implement publish pointer switching plus an outbox row in the same transaction; reject a non-current draft revision.
- [ ] Implement revision listing/detail and rollback by copying the selected revision into a new draft revision.
- [ ] Implement deterministic school ordering (`schoolId` exact match before `0`/null) and version-keyed Redis reads/writes.
- [ ] Run focused service tests and Maven module tests.

### Task 4: Controller and API Type Contract

**Files:**
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/PageBuilderController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/MiniAppController.java`
- Modify: `apps/admin/src/api/modules.ts`
- Modify: `apps/admin/src/api/types.ts`
- Modify: `apps/mini-program/src/services/api/pageBuilder.ts`
- Test: `server/feige-web/src/test/java/com/feige/web/controller/PageBuilderControllerTest.java`
- Test: `apps/admin/src/api/modules-supplement.spec.ts`
- Test: `apps/mini-program/src/services/api/pageBuilder.spec.ts`

**Interfaces:**
- Add typed DTOs for `expectedVersion`, `revisionId`, `clientMutationId`, `releaseNote`, release status, version summaries, and validation errors.
- Add `GET /{id}/versions`, `GET /{id}/versions/{revisionId}`, and `POST /{id}/rollback`.

- [ ] Add controller tests for HTTP 409 conflicts, HTTP 422 schema errors, HTTP 403 school violations, and release polling responses.
- [ ] Replace untyped `Record<string, unknown>` page-builder calls with shared interfaces and normalized response envelopes.
- [ ] Keep the existing publish-page endpoint as a thin call to the same service command, with no duplicate release logic.
- [ ] Run API route/type synchronization checks and controller tests.

### Task 5: Admin Editor Release State Machine

**Files:**
- Modify: `apps/admin/src/views/page-builder/composables/usePageEditor.ts`
- Modify: `apps/admin/src/views/page-builder/components/EditorToolbar.vue`
- Modify: `apps/admin/src/views/page-builder/editor.vue`
- Modify: `apps/admin/src/views/page-builder/list.vue`
- Create: `apps/admin/src/views/page-builder/components/VersionHistoryDialog.vue`
- Test: `apps/admin/src/views/page-builder/editor-views.spec.ts`
- Test: `apps/admin/src/views/page-builder/version-history.spec.ts`

**Interfaces:**
- Expose `editorState`, `serverVersion`, `currentRevision`, `releaseId`, `validationIssues`, `retrySave`, `retryPublish`, `loadVersion`, and `rollbackVersion` from `usePageEditor`.

- [ ] Add failing tests for debounced save status, conflict preservation, blocked publish on validation errors, release polling, version preview, and rollback confirmation.
- [ ] Integrate shared schema parsing before save and show actionable field/block errors.
- [ ] Send expected version and client mutation id; handle 409 without discarding local blocks.
- [ ] Add version history, release note, publish progress, cache sync status, retry, and rollback controls.
- [ ] Remove preview `noop` behavior by routing actions through a preview event resolver; remove example post data from production-facing states.
- [ ] Run Admin unit tests, type-check, and ESLint with zero warnings.

### Task 6: Mini Program Renderer/Data/Action Parity

**Files:**
- Modify: `apps/mini-program/src/pages/dynamic/index.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/LayoutRenderer.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/rendererMap.ts`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/SearchBarBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/composables.ts`
- Create: `apps/mini-program/src/pages/dynamic/dataResolver.ts`
- Test: `apps/mini-program/src/pages/dynamic/dataResolver.spec.ts`
- Test: `apps/mini-program/src/pages/dynamic/renderers/action-parity.spec.ts`

**Interfaces:**
- `resolveBlockData(blocks: BlockData[], context: PageRenderContext): Promise<Record<string, unknown>>`
- `handleAction(props: ActionProps, t?: I18nFn): void`

- [ ] Add tests for schema rejection, request deduplication, dynamic block loading errors, allowed/blocked actions, and search-bar navigation.
- [ ] Parse only published canonical schemas and render `UnknownBlock` for unsupported data without crashing.
- [ ] Centralize block data resolution with per-block loading/error state and school context; deduplicate identical requests.
- [ ] Wire all action-capable blocks to the shared action resolver, including search-bar and grid items.
- [ ] Run Mini Program tests, type-check, and build.

### Task 7: Release Worker, Observability, and E2E Gates

**Files:**
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/PageTemplateReleaseWorker.java`
- Modify: `server/feige-service/src/main/java/com/feige/service/config/BusinessMetrics.java`
- Create: `apps/admin/e2e/page-builder-release.spec.ts`
- Modify: `scripts/p0-gate.mjs`
- Modify: `scripts/check-api-types.mjs`

**Interfaces:**
- Worker processes pending outbox rows with bounded exponential backoff, idempotent Redis pointer writes, and terminal failure after the configured retry limit.

- [ ] Add worker tests for success, duplicate delivery, Redis failure, retry exhaustion, and alert metric emission.
- [ ] Implement scheduled/locked outbox processing and metrics for save latency, publish latency, conflict count, validation failures, and cache lag.
- [ ] Add Playwright coverage for create/edit/save/publish, concurrent conflict, version preview, and rollback.
- [ ] Make P0 gate assert renderer/schema/registry parity and page-builder API route synchronization.
- [ ] Run full frontend tests/build/lint/type-check and Maven test/compile; run integration tests when Docker is available.

### Task 8: Verification and Handoff

**Files:**
- Modify: `docs/pm-industry-benchmark-review-2026-09-04.md`
- Create: `docs/page-builder-release-closure-2026-09-05.md`

- [ ] Run `git diff --check` only on files changed in this implementation and record unrelated historical whitespace findings separately.
- [ ] Run `pnpm test`, `pnpm type-check`, `pnpm lint`, `pnpm build`, `pnpm p0:gate`, migration checks, and Maven tests.
- [ ] Record Docker-dependent integration gaps explicitly if middleware is unavailable.
- [ ] Update the PM score with measured evidence, remaining risks, and the next product sub-project.

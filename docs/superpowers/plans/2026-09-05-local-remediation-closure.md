# Local Remediation Closure Plan

> **For agentic workers:** Execute task-by-task with test-first verification. External provider and device checks remain environment-gated.

**Goal:** Close the highest-risk PM findings that can be verified locally without Docker, provider credentials, or a real device.

**Architecture:** Enforce tenant and input invariants at the web/service boundary, make payment session ownership atomic, and serialize analytics through the existing Jackson infrastructure. Preserve existing public response compatibility while adding explicit contract fields.

**Tech Stack:** Java 21, Spring Boot 3.5, MyBatis-Plus, JUnit 5/Mockito, Vue 3, TypeScript, Vitest.

## Global Constraints

- Work only under `C:\Users\Admin\Desktop\feige-campus`.
- Keep Java 21, Node 22+, pnpm 10+, and existing project conventions.
- Do not weaken authorization to satisfy tests.
- Every production behavior change requires a regression test written and observed failing first.
- Do not claim provider, database, or device integration without live evidence.

### Task 1: Payment session atomicity

**Files:** `PaymentServiceImpl.java`, payment service tests, and the relevant secondhand mapper/schema if required.

- Add a failing concurrency/idempotency test showing two pending payments for the same buyer/item cannot replace each other.
- Implement compare-and-set ownership of an empty `orderPayNumber`; reuse the existing pending `PayRecord` for the same buyer/item.
- Cover both WeChat and TianQue entry paths and preserve rollback on provider failure.

### Task 2: Lottery tenant enforcement

**Files:** `LotteryServiceImpl.java`, `LotteryController.java`, lottery service/controller tests.

- Add failing tests for cross-school participation, detail, prize, and participation-status reads.
- Derive school scope from authenticated context at the controller boundary and enforce it again in service methods.
- Keep explicit administrator cross-school access auditable and fail closed for missing school context.

### Task 3: Activity signup input contract

**Files:** `ActivityController.java`, `ActivitySignupListBlock.vue`, corresponding tests.

- Add failing tests for blank/invalid phone values and dynamic-block submissions.
- Validate phone format and length server-side; make the block navigate to the form instead of submitting an empty phone.
- Keep the existing activity state and school checks intact.

### Task 4: Follow/follower page envelope

**Files:** `UserController.java`, mini-program user API/page, controller/API tests.

- Add a failing contract test asserting `list`, `page`, `pageSize`, and `hasMore` are present.
- Return the shared page envelope while retaining `records` for old callers.
- Remove frontend assumptions that can silently render an empty list.

### Task 5: Analytics event serialization

**Files:** `AnalyticsController.java`, controller tests.

- Add a failing test proving stored events are valid JSON with server-owned actor and timestamp fields.
- Use Jackson serialization, validate event name/shape, and preserve bounded batch/TTL behavior.
- Keep ingestion best-effort but expose malformed input as a 400 response instead of silently accepting it.

### Task 6: Verification

- Run focused Java and Vitest tests for each task.
- Run `git diff --check` and the migration consistency gate.
- Run available workspace lint/type/test commands after all changes.
- Record Docker/provider/device blockers without treating static tests as integration evidence.

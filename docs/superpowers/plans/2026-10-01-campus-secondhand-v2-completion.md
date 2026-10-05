# Campus Secondhand V2 Completion Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Complete the V2 campus secondhand flow so only verified Guangdong Pharmaceutical University Zhongshan-campus students can publish, buy, or chat, while the configured quota, membership, IM audit, admin profile, fee, and rating requirements are enforceable end to end.

**Architecture:** Keep V2-only boundaries: `server-v2` is the only backend, new client behavior remains under `apps/*/src/v2/`, and business routes remain `/api/v2/**`. Enforce student admission in application/domain services rather than trusting controllers, expose immutable message read facts, and extend the existing global-settings aggregate and OpenAPI contract instead of adding parallel V1 behavior.

**Tech Stack:** Java 21, Spring Boot 3.5, Maven multi-module, jOOQ/Flyway, Taro/Vue/TypeScript, OpenAPI-generated TypeScript.

## Global Constraints

- No V1 runtime, build, migration, publish, rollback, dual-write, or shadow-traffic dependency.
- Do not delete or overwrite unrelated existing worktree changes.
- Student verification is mandatory for secondhand publishing, purchasing, and item-linked messaging even when the forum-wide verification policy is OFF.
- No deposit feature.
- IM retention is exactly 90 days, automatic destruction is mandatory, export is forbidden.
- Existing default is 4 free online listings; all quota and membership values remain administrator-configurable.
- Run focused tests after each behavior change and all V2 gates before claiming completion.

---

### Task 1: Make secondhand student verification fail-closed

**Files:**
- Modify: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/port/StudentVerificationSnapshotPort.java`
- Modify: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/SecondhandPolicyApplicationService.java` only if needed after tests
- Test: `server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/domain/policy/PublishDecisionTest.java`

- [ ] Write a regression test proving `OFF + UNVERIFIED` cannot publish and `OFF + VERIFIED + matching school` can publish.
- [ ] Run the focused commerce test and observe the old assertion fail.
- [ ] Remove the `verificationRequired` bypass from the secondhand admission predicate; require `VERIFIED` and matching tenant/school always.
- [ ] Update comments and the old test name/assertion to reflect secondhand-specific mandatory certification.
- [ ] Run the focused commerce tests and confirm green.

### Task 2: Require certification at every order entry point

**Files:**
- Modify: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/TradeApplicationService.java`
- Modify: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2SecondhandOrderController.java`
- Test: existing trade controller/application tests plus a new focused regression test in the existing trade test package.

- [ ] Add a failing test for an unverified buyer attempting to create a secondhand order; assert `STUDENT_VERIFICATION_REQUIRED`, no order, and no inventory reservation.
- [ ] Add the student verification port/policy dependency to the application service through the existing commerce configuration wiring.
- [ ] Enforce the check in the application service before idempotency/order mutation so all future order callers are covered.
- [ ] Keep the controller check as an early error response if the current adapter pattern supports it, but never rely on it alone.
- [ ] Run commerce and web trade tests.

### Task 3: Re-check item-linked IM admission when sending messages

**Files:**
- Modify: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/messaging/V2DirectMessageController.java`
- Modify: `server-v2/feige-social/src/main/java/com/feige/v2/social/application/DirectMessageApplicationService.java` or introduce a narrow social port for the item link
- Modify: `server-v2/feige-social/src/main/java/com/feige/v2/social/port/ConversationListingLinkPort.java` if its contract cannot support re-checking
- Test: `server-v2/feige-web/src/test/java/com/feige/v2/web/rest/messaging/V2DirectMessageControllerTest.java` and social tests

- [ ] Add a failing test for a conversation created while certified, then sent after certification becomes invalid; assert denial and no message insertion.
- [ ] Resolve the item link at send time and require current certification for both participants before calling `sendIn`.
- [ ] Preserve ordinary forum IM behavior for conversations with no secondhand link.
- [ ] Run the messaging test suite and WebSocket tests.

### Task 4: Preserve immutable item-to-conversation history

**Files:**
- Modify: `server-v2/feige-social/src/main/java/com/feige/v2/social/port/ConversationListingLinkPort.java`
- Modify: its infrastructure adapter and migrations only if required by the existing schema
- Test: social link/repository tests and messaging endpoint tests

- [ ] Add a regression test showing item A and item B cannot overwrite each other's audit association.
- [ ] Replace the latest-item overwrite semantics with an append-only link/history query or a unique item-scoped conversation context, following existing repository patterns.
- [ ] Ensure item-linked admin lookups can retrieve all historical associations.
- [ ] Run migration and social persistence tests.

### Task 5: Complete message-level read facts and hard retention policy

**Files:**
- Modify: `server-v2/feige-social/src/main/java/com/feige/v2/social/application/DirectMessageApplicationService.java`
- Modify: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/messaging/V2DirectMessageController.java`
- Modify: `packages/api-contract/openapi.yaml`
- Regenerate: `packages/api-contract/generated/typescript/schema.d.ts`
- Modify: admin secondhand settings and retention worker to fix 90-day mandatory behavior
- Test: messaging, contract, worker, and export-denial tests

- [ ] Add a failing contract/controller test asserting every message exposes `readStatus` and `readAt`, with sender messages represented as read and recipient messages as unread until marked.
- [ ] Add the fields to the domain view, REST mapper, OpenAPI, and generated types.
- [ ] Lock IM retention to 90 days, automatic destruction enabled, and no export path; reject settings that attempt other values or disabling destruction.
- [ ] Verify destroyed messages no longer expose body or attachments, while only non-recoverable audit metadata remains.
- [ ] Add/execute a test that `/api/v2/admin/exports` cannot export IM content.

### Task 6: Add service fee, commission, and membership discount configuration

**Files:**
- Modify: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandGlobalSettings.java`
- Modify: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminSecondhandSettingsController.java`
- Modify: infrastructure settings repository and Flyway migration/rollback as required
- Modify: trade/settlement application and money contract types
- Modify: `packages/api-contract/openapi.yaml` and generated TypeScript
- Test: policy, settings endpoint, settlement, and contract tests

- [ ] Add failing policy tests for base service fee/commission and membership discount.
- [ ] Add configurable basis-point fields, validation bounds, and plan-level discount benefits.
- [ ] Calculate buyer total, platform fee/commission, membership discount, seller net amount, and refund splits in one transactionally persisted settlement fact.
- [ ] Preserve idempotency and money precision rules.
- [ ] Run focused commerce/money/web tests and contract sync.

### Task 7: Complete admin 360-degree secondhand user profile

**Files:**
- Modify: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/SecondhandUserProfileApplicationService.java`
- Modify: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminSecondhandProfileController.java`
- Modify: `apps/admin/src/v2/views/secondhand/user-profile.vue` and API client/types
- Modify: OpenAPI/generated types
- Test: profile application/controller/UI tests

- [ ] Add failing tests for phone lookup and full profile sections.
- [ ] Return real identity/admin-only fields, phone, verification, all secondhand listings/orders, errand history, item/order-linked IM sessions, message body/read facts subject to the 90-day destruction rule, ratings, credit score, and audit metadata.
- [ ] Add phone search with tenant-scoped exact matching and explicit ambiguity handling.
- [ ] Add UI sections that make current listings, histories, conversations, ratings, and credit events visible without exposing admin data to students.
- [ ] Run web and admin type/tests.

### Task 8: Add independent secondhand transaction ratings

**Files:**
- Create/modify: secondhand rating domain/application/repository under `server-v2/feige-commerce`
- Modify: order completion flow and admin profile projection
- Modify: mini-program/admin V2 pages and OpenAPI/generated types
- Test: rating domain, order lifecycle, controller, and UI tests

- [ ] Add failing tests for one buyer and one seller rating per completed order, 100-point score validation, dimensions/comment, duplicate prevention, and admin visibility.
- [ ] Persist ratings separately from credit events; define weighted credit changes for completed/cancelled/disputed transactions without allowing users to self-award points.
- [ ] Add student-facing rating display and admin moderation/audit views.
- [ ] Run all focused rating/order tests.

### Task 9: Improve fast camera-to-publish flow

**Files:**
- Modify: `apps/mini-program/src/v2/pages-trade/listing-publish/index.vue`
- Modify/create: V2 publish helpers/tests and API client
- Modify: OpenAPI only if backend endpoints are needed

- [ ] Add failing UI tests for camera-first entry, image compression/sorting, draft recovery, retryable upload failures, one-tap confirmation, and clear review/verification states.
- [ ] Implement the smallest flow that supports photo-first publish while preserving certification and quota gates.
- [ ] Ensure anonymous display never removes the backend-visible identity.
- [ ] Run focused Vitest and root type-check.

### Task 10: Full verification and release evidence

**Files:**
- Modify: `docs/operations/V2-OPERATIONS.md` or current V2 release docs if behavior changed
- Create: timestamped audit evidence only if the repository convention requires it

- [ ] Run all V2 gates from `AGENTS.md`.
- [ ] Run focused and full Maven tests, checking Surefire counts and skipped tests.
- [ ] Run `npm.cmd run type-check`, frontend tests, and contract sync.
- [ ] Run Docker-backed integration/recovery only when Docker is available; otherwise state precisely as unverified.
- [ ] Review `git diff` and confirm no unrelated worktree changes were removed or overwritten.
- [ ] Do not delete V1 audit files.

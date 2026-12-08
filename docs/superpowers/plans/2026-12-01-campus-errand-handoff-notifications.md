# Campus Errand Handoff Notifications Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Notify only the affected campus errand participants when a rider handoff is offered, confirmed, or withdrawn, while deduplicating per handoff record rather than suppressing a later handoff on the same order.

**Architecture:** Reuse the existing `NotificationPort` and `JooqCommerceNotifier`; add an optional internal dedupe discriminator carried in `Notice.params` but excluded from user-visible template rendering. `ErrandHandoffService` emits notices only after the corresponding offer insert or CAS/order transfer succeeds, within the existing `UnitOfWork`. The mini-program continues to use the current `ERRAND_ORDER` route and token-scoped incoming-handoff inbox.

**Tech Stack:** Java 21, Maven multi-module reactor, jOOQ, JUnit 5, AssertJ, Taro/Vue 3 existing notification route tests.

## Global Constraints

- V2-only: backend changes stay in `server-v2`; use only `/api/v2/**`; do not add V1 routes or dual writes.
- Preserve existing `Notice` constructors and existing notification dedupe behavior when no discriminator is supplied.
- Handoff offer notices go only to `toRider`; confirmation notices go only to `publisherId` and the new `toRider`; withdrawal notices go only to `toRider`.
- Never notify a source secondhand counterparty or any user selected from request data as the recipient; recipients come from the persisted handoff/order facts and verified actor context.
- Do not expose `handoffId`, addresses, phones, evidence media, coordinates, or the dedupe discriminator in notification title/body or response data.
- Do not add a migration, endpoint, target type, event queue, external channel configuration, or new mini-program page.
- Run Maven only in `C:\Users\Admin\AppData\Local\Temp\feige-campus-s20-working-20261201\server-v2`; copy the exact task source files there first and verify SHA-256 equality.
- Keep RabbitMQ/staging/production delivery explicitly unverified; local unit tests do not prove external push delivery.

---

### Task 1: Add a hidden per-notice dedupe discriminator

**Files:**
- Modify: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/port/NotificationPort.java`
- Modify: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqCommerceNotifier.java`
- Modify: `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/commerce/JooqCommerceNotifierTest.java`
- Test: `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/commerce/JooqCommerceNotifierTest.java`

**Interfaces:**
- Add `Notice withDedupeDiscriminator(String discriminator)`, returning a copied `Notice` with a reserved internal parameter named `_dedupeDiscriminator`.
- `JooqCommerceNotifier` appends that value to the current `templateKey:targetType:targetId` dedupe key only when present, and removes the reserved parameter from `renderParams` before template rendering.
- With no discriminator, the computed key and rendering behavior remain byte-for-byte equivalent to the existing behavior.

- [x] **Step 1: Write a failing infrastructure test**

Before adding the new helper API, create the notices with the current constructor and reserved internal parameter directly. Send two notices with same recipient/template/order and same discriminator and assert identical `dedupe_key`; send a third with a different discriminator and assert a different key. Decrypt title/body and assert the discriminator text is absent. Keep the existing no-discriminator exact-key test as the compatibility assertion.

```java
@Test
void handoffDiscriminatorScopesDedupeWithoutEnteringRenderedCopy() {
    PublicId orderId = PublicId.random();
    PublicId recipient = PublicId.random();
    var firstNotice = new NotificationPort.Notice(1001L, recipient, "errand.handoff.offered",
            orderId, Map.of("orderNo", "ER-1", "_dedupeDiscriminator", "handoff-a"), T0);
    var replayNotice = new NotificationPort.Notice(1001L, recipient, "errand.handoff.offered",
            orderId, Map.of("orderNo", "ER-1", "_dedupeDiscriminator", "handoff-a"), T0);
    var nextNotice = new NotificationPort.Notice(1001L, recipient, "errand.handoff.offered",
            orderId, Map.of("orderNo", "ER-1", "_dedupeDiscriminator", "handoff-b"), T0);
    notifier.notify(firstNotice);
    Object[] first = db.lastBindings();
    notifier.notify(replayNotice);
    Object[] replay = db.lastBindings();
    notifier.notify(nextNotice);
    Object[] next = db.lastBindings();

    assertThat(first[3]).isEqualTo(replay[3]);
    assertThat(next[3]).isNotEqualTo(first[3]);
    assertThat((String) first[3]).contains("handoff-a");
    String notificationId = UuidBytes.toString((byte[]) first[0]);
    assertThat(new String(cipher.decrypt((byte[]) first[5], JooqCommerceNotifier.aad(notificationId, "title")),
            StandardCharsets.UTF_8)).doesNotContain("handoff-a");
    assertThat(new String(cipher.decrypt((byte[]) first[6], JooqCommerceNotifier.aad(notificationId, "body")),
            StandardCharsets.UTF_8)).doesNotContain("handoff-a");
}
```

Use the existing cipher/AAD fixture in `JooqCommerceNotifierTest`; keep the test within that class so it exercises the real adapter, not a mock.

- [x] **Step 2: Run the exact test and confirm expected RED**

Run from the isolated `server-v2` directory:

```powershell
mvn -B -ntp -pl feige-infrastructure -am '-Dtest=JooqCommerceNotifierTest#handoffDiscriminatorScopesDedupeWithoutEnteringRenderedCopy' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

Expected: compilation/test failure because `Notice.withDedupeDiscriminator` does not exist yet. A compile error is not accepted as the RED; if the test does not compile, fix the test fixture first and rerun until the assertion fails for missing dedupe behavior.

- [x] **Step 3: Implement the smallest compatible change**

Implement `withDedupeDiscriminator` by copying the immutable params map and adding `_dedupeDiscriminator`; require nonblank input with the project invariant helper. In `JooqCommerceNotifier`, append the reserved value to `dedupeKey`, and filter `_dedupeDiscriminator` out of `renderParams`. Preserve the current width check after appending.

- [x] **Step 4: Run the infrastructure regression**

```powershell
mvn -B -ntp -pl feige-infrastructure -am '-Dtest=JooqCommerceNotifierTest,JooqCommerceNotifierKeysTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

Expected: both selected classes have nonzero Surefire tests, zero failures/errors/skips, reactor `BUILD SUCCESS`.

### Task 2: Notify handoff offer, confirmation, and withdrawal

**Files:**
- Modify: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandHandoffService.java`
- Modify: `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2CommerceConfiguration.java`
- Modify constructor call sites: `server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/ErrandHandoffServiceTest.java`, `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/commerce/ErrandHandoffAtomicityIT.java`
- Test: `server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/ErrandHandoffServiceTest.java`

**Interfaces:**
- Inject `NotificationPort` into `ErrandHandoffService` using a required constructor argument; update all production/test constructor call sites.
- Each notice uses `order.orderId()` as `relatedId`, `Map.of("orderNo", order.orderNo())` (use the existing order-number accessor), and `.withDedupeDiscriminator(handoff.id().value())`.
- Template keys: `errand.handoff.offered`, `errand.handoff.confirmed`, `errand.handoff.withdrawn`.

- [x] **Step 1: Add failing service tests before production changes**

In `ErrandHandoffServiceTest`, use the existing in-memory handoff/order fakes and a real `CommerceFakes.Notifications` recorder. Add separate tests asserting:

1. successful offer sends exactly one notice to `toRider`, with the order as target and the created handoff ID as the dedupe discriminator;
2. replaying offer for the same open row does not add a second notice;
3. successful confirmation sends exactly one notice each to publisher and the new rider, not the previous rider or an unrelated user;
4. withdrawal sends exactly one notice to the designated rider, not the initiating rider or publisher;
5. a failed CAS/invalid transition emits no notice.

Illustrative first assertion (adapt fixture names to the existing test class, not production semantics):

```java
assertThat(notifications.all())
        .filteredOn(n -> n.templateKey().equals("errand.handoff.offered"))
        .singleElement()
        .satisfies(n -> {
            assertThat(n.recipientId()).isEqualTo(toRider);
            assertThat(n.relatedId()).isEqualTo(orderId);
            assertThat(n.params().get("_dedupeDiscriminator")).isEqualTo(handoff.id().value());
        });
```

- [x] **Step 2: Run the focused service tests and confirm RED**

```powershell
mvn -B -ntp -pl feige-commerce '-Dtest=ErrandHandoffServiceTest' test
```

Expected: tests compile after constructor fixture updates, then fail because the service currently emits no handoff notices. Do not proceed on an unrelated compile error.

- [x] **Step 3: Wire the required notification port and add send calls**

After persisted offer insert succeeds, notify `toRider`; do not notify on existing-row idempotent return or insert-race loser. After handoff CAS and order transfer both succeed, notify publisher and new rider; do not notify the former rider. After withdrawal CAS succeeds, notify `toRider`. Build recipients only from the persisted `HandoffRow` and loaded `ErrandOrder`. Use the current order number accessor. Keep every call inside the existing `UnitOfWork` and do not publish an unrelated domain event.

- [x] **Step 4: Run Commerce tests**

```powershell
mvn -B -ntp -pl feige-commerce '-Dtest=ErrandHandoffServiceTest,ErrandV4FulfillmentFlowTest,ErrandSettlementIdempotencyTest' test
```

Expected: all named tests execute with zero failure/error/skip and `BUILD SUCCESS`.

### Task 3: Register copy and prove existing notification route remains valid

**Files:**
- Modify: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqCommerceNotifier.java`
- Modify: `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/commerce/JooqCommerceNotifierKeysTest.java`
- Modify: `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/commerce/JooqCommerceNotifierTest.java`
- Test: `apps/mini-program/src/v2/pages/shared/NotificationsPanel.spec.ts` only if the existing generic errand-order route test does not cover the handoff notification case.

**Interfaces:**
- Built-in Chinese copy must distinguish “待确认中转”, “交接完成”, and “交接已撤回”; no promise about payment/refund.
- All three keys must be included in the Commerce errand template-key guard.
- Existing notification API projection maps all `errand.*` order notices to `ERRAND_ORDER`; the mini-program route remains `/v2/pages-trade/errand-order/index?id=<orderId>`.

- [x] **Step 1: Add failing template key/render tests**

Assert the key guard includes all three handoff keys and decrypt the three rendered title/body pairs using the existing `JooqCommerceNotifierTest` fixture. Assert no handoff IDs or reserved discriminator appears in rendered text.

- [x] **Step 2: Run the focused Infrastructure tests and confirm RED**

```powershell
mvn -B -ntp -pl feige-infrastructure -am '-Dtest=JooqCommerceNotifierKeysTest,JooqCommerceNotifierTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

Expected: the key guard or exact template-render assertions fail because the three built-in copies are absent. Confirm the selected classes actually ran.

- [x] **Step 3: Add built-in copy and key guard entries**

Add the three `COPY` entries and all three keys to `notifierDeclaresEveryErrandTemplateActuallySentByCommerce`. Preserve the 32-character template-key limit and the existing admin override fallback behavior.

- [x] **Step 4: Verify backend and client route behavior**

Run the Infrastructure reactor command above and the mini-program notification panel test:

```powershell
pnpm --dir apps/mini-program exec vitest run src/v2/pages/shared/NotificationsPanel.spec.ts
```

Expected: Infra selected tests all pass; the mini test confirms `errand.*` `ERRAND_ORDER` notices route to the existing errand page. If no new client code is needed, record the existing-route test result without changing the mini-program.

### Task 4: Isolated final verification and execution record

**Files:**
- Update: `docs/跑腿工程执行文档-2026-10-13.md`
- Update: `audit-evidence/20261201T1210Z-campus-errand-s20-rider-cert-notifications/README.txt`

- [x] Copy only changed Java sources/tests into `C:\Users\Admin\AppData\Local\Temp\feige-campus-s20-working-20261201\server-v2`; compare SHA-256 for every copied task file before testing.
- [x] Rerun final Commerce and Infrastructure reactor commands from Tasks 1–3 after all edits; count Surefire tests and capture build status.
- [x] Run `git diff --check` on all task-changed paths and `node scripts/v2/check-docs-index.mjs` from repository root.
- [x] Record exact commands, test counts, zero/nonzero skip counts, reactor result, SHA-256 values, and external-delivery limitations in the existing evidence directory and execution document.
- [x] Keep RabbitMQ 4.4 staging/production delivery, WeChat/OS push delivery, recipient device behavior, and failure recovery marked unverified unless separately exercised with current target-environment evidence.

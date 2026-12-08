# 校园二手专题平台补贴实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Each task ends with its own tests.

**Goal:** 为每个二手专题提供受平台已确认收入约束的补贴预算，并打通可配置、签名报价、并发预占、订单快照、内部结算核销、未付款释放及退款冲回。

**Architecture:** 复用学校专题设置 CAS、二手 checkout 签名、订单费用快照、`UnitOfWork` 和 `feige-money` 双式账本。专题预算/买家用量使用锁定投影加追加式分录。平台收入拨入专用补贴负债账户，订单结算在一条幂等资金事实中共同扣减买家担保与补贴负债并确认卖家应收、平台费用。运营配置、学生报价和资金事实使用同一冻结版本。

**Tech Stack:** Java 21、Spring Boot 4.1、jOOQ、Flyway、MySQL 8.4、Vue 3、Element Plus、Taro 4.3、TypeScript、OpenAPI、Vitest、Testcontainers。

## Global Constraints

- 只实现 V2，业务 API 保持 `/api/v2/**`。
- 金额用 `Money` 的最小货币单位计算，输入 DTO 不能绑定持久化实体。
- 每个新迁移新增对应 U 脚本，回滚不得删除业务资金事实，有事实时必须拒绝清除。
- V274 的结算后退款恢复必须以 durable lease/retry job 执行；余额不足时保持待拨，不得预先增加可用预算。
- 平台收入拨款、预算分录、预占/释放/核销、结算和退款冲回具备事务、幂等和并发测试。
- 不接真实支付/退款/出款/渠道账单，不把外部验收写成通过。
- 低代码和 PC 使用现有学校设置权限、CAS、审计与 i18n 注册流程。
- 旧订单不追溯新补贴；未配置或关闭补贴的专题保持原有报价与资金行为。

---

### Task 1：补贴策略领域与旧配置兼容

**Files:**
- Modify `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandCampaignSchedule.java`
- Modify `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandGlobalSettings.java`
- Modify corresponding campaign/domain policy tests under `server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/`
- Modify `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqSecondhandGlobalSettingRepository.java` and its JSON compatibility tests

**Interfaces:** Campaign subsidy fields are nullable/disabled for old settings and contain `enabled`, `totalBudgetMinor`, `discountType` (`FIXED` or `PERCENT_BPS`), `discountValue`, `perOrderCapMinor`, and `perUserCapMinor`. Validate CNY nonnegative limits, percentage basis points 1–10000, single-order cap ≤ item amount at quote time, and zero-valued disabled defaults.

- [x] Write domain tests for fixed amount, percentage floor rounding, per-order cap, disabled default, invalid negative/overflow values, and old campaign JSON without subsidy fields.
- [x] Run the domain and settings codec tests and observe expected failures for missing strategy fields/serialization.
- [x] Implement immutable strategy value object and settings codec compatibility.
- [x] Run the domain and codec test classes to green.

### Task 2：预算、买家额度和追加式预占分录

**Files:**
- Create `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandCampaignSubsidyBudget.java`
- Create ports `SecondhandCampaignSubsidyRepository` and `SecondhandCampaignSubsidyAccountingPort` under `feige-commerce/.../port/`
- Create application service `SecondhandCampaignSubsidyService.java` under `feige-commerce/.../application/`
- Create infrastructure repository `JooqSecondhandCampaignSubsidyRepository.java`
- Create Flyway `V272__secondhand_campaign_subsidy_budget.sql` and `rollback/U272__secondhand_campaign_subsidy_budget.sql`
- Wire repository, accounting port, and application service in `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2CommerceConfiguration.java`

**Interfaces:** `reserve(tenantId,campaignKey,revision,orderId,buyerId,amount,key)` returns a durable reservation ID and exact amount. `release(reservationId,businessEventId)` is idempotent. `redeem(reservationId,businessEventId)` transitions reserved to redeemed once. Refund reversal uses frozen buyer total/subsidy and cumulative successful refund. If the subsidy payout leg is not applied, it releases the already-funded amount directly to campaign available. If payout already applied, it moves redeemed amount to `pendingRestoration`, never to available, until an idempotent worker reallocates confirmed platform revenue to the subsidy liability pool.

- [x] Add service/repository tests for reservation event-key replay, payload mismatch, tenant isolation, fixed/percentage caps, and state transitions.
- [x] Add MySQL tests for locked campaign budget, locked buyer usage, unique reservation per order, append-only entries, and concurrent last-funds reservation.
- [x] Run targeted tests and confirm they fail due to missing repository/service behavior.
- [x] Implement budget projection plus append-only entries in one `UnitOfWork`, with `SELECT ... FOR UPDATE` on campaign and buyer budget rows and unique indexes on business event keys.
- [x] Implement durable release on cancellation/timeout, redemption on successful payment, and cumulative refund reversal only after successful refund receipt. Distinguish pre-settlement refund from post-settlement subsidy already disbursed. Store pending post-settlement restoration separately and exclude it from available budget.
- [x] Add a durable retryable restore job or outbox. It attempts platform-income allocation to `PLATFORM_SUBSIDY` under the ledger’s available-balance check, then atomically decreases pending and increases available. Insufficient income remains pending with backoff and no account overdraft.
- [x] Run real MySQL tests for budget conservation and per-user/campaign caps.
- [x] Add a real-ledger Testcontainers regression proving a post-settlement refund remains successful while confirmed income is depleted, the refund value stays pending and unavailable, later confirmed income restores the exact budget amount, and replay does not duplicate ledger facts.

### Task 3：平台收入拨款与补贴资金科目

**Files:**
- Modify `server-v2/feige-money/src/main/java/com/feige/v2/money/domain/ledger/LedgerAccountType.java`
- Modify platform account provisioning in `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqTenantAccountProvisioning.java`
- Add typed `SecondhandCampaignSubsidyAccountingPort` and `LedgerSecondhandCampaignSubsidyAccounting` adapter under commerce/infrastructure.
- Modify `server-v2/feige-money/src/main/java/com/feige/v2/money/application/LedgerApplicationService.java` so an already committed, byte-equivalent business-event replay is resolved before recalculating account-balance preconditions.
- Add migration-safe provisioning and rollback for the platform subsidy liability account. New school provisioning opens both platform income and subsidy accounts.
- Add money, account provisioning, subsidy accounting and MySQL integration tests.

**Interfaces:** Platform budget allocation and post-settlement restoration post deterministic double-entry transfers from the school `PLATFORM_REVENUE` account to its `PLATFORM_SUBSIDY` liability account. An allocation exceeding available confirmed income is rejected. Reducing a campaign allocation returns only uncommitted funds. The subsidy seller payout is a separate order-bound double-entry ledger transfer from the subsidy liability account to that order seller’s verified wallet. The order waits for the ordinary escrow and platform-fee settlement receipts plus the internal subsidy payout receipt before final completion.

- [x] Add ledger tests for allocation, insufficient revenue, replay, campaign allocation decrease, and subsidy payout balance.
- [x] Observe RED failures for the missing account type and ledger behavior.
- [x] Add account type, migration-safe provisioning, and typed accounting adapter behind `SecondhandCampaignSubsidyAccountingPort`.
- [x] Ensure deterministic event IDs include tenant, campaign/revision or order/reservation and event purpose.
- [x] Run money module tests and settlement ledger integration tests.

### Task 4：报价签名、订单冻结与结算

**Files:**
- Modify `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/SecondhandOrderService.java`
- Modify `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/TradeApplicationService.java`
- Modify `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandFeeSnapshot.java` and `SecondhandFeeBreakdown.java`
- Modify `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqSecondhandFeeSnapshotRepository.java`
- Create `server-v2/feige-bootstrap/src/main/resources/db/migration/V275__secondhand_campaign_subsidy_fee_snapshot.sql` and matching U275 for frozen order discount/campaign facts
- Modify `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2SecondhandOrderController.java`
- Modify `server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/SecondhandOrderServiceTest.java` and relevant commerce ITs

**Interfaces:** `SecondhandCheckoutQuote` returns original item amount, subsidy amount, buyer total, signed quote fingerprint, campaign key/revision when applied, and existing fee/channel fields. `SecondhandFeeSnapshot` freezes original item price, subsidy, buyer payable, seller net, platform revenue, and campaign revision. Checkout fingerprint includes all subsidy facts. Order create atomically reserves the quoted subsidy and persists the snapshot. The escrow-funded payout is the seller net less the remaining subsidy-funded share. A distinct deterministic double-entry ledger transfer pays the subsidy-funded share from `PLATFORM_SUBSIDY` to the order seller’s wallet. The order only becomes settled after escrow, subsidy, and fee facts all apply.

- [x] Add tests for buyer quote amount, signature invalidation, race exhaustion/requote, snapshot immutability, and subsidy-funded seller net.
- [x] Run focused tests that exercise the omitted quote/snapshot subsidy behavior.
- [x] Implement quote calculation using current tenant/campaign schedule, listing ID/category eligibility, per-user remaining limit, and available budget. Reject a budget race with `OPTIMISTIC_LOCK_CONFLICT` so the buyer must requote.
- [x] Implement atomic reservation plus order creation and internal idempotent seller-wallet subsidy transfer.
- [x] Verify the zero-subsidy path and prevent in-place repricing of subsidy-frozen orders; old orders are not retroactively assigned a subsidy.
- [x] Run commerce focused unit tests and real MySQL order-flow IT.

### Task 5：PC 配置、预览、资金来源与审计

**Files:**
- Modify `apps/admin/src/v2/views/secondhand/settings.vue` and `settings.spec.ts`
- Modify `apps/admin/src/v2/api/admin.ts` and `admin.spec.ts` only if a read-only budget preview endpoint is required
- Modify `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminSecondhandSettingsController.java`
- Modify `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminSecondhandCampaignController.java` if current settings endpoint cannot express a campaign preview
- Update `packages/api-contract/openapi.yaml` and generated TypeScript types
- Add four-language keys under `packages/i18n/src/locales/{zh-CN,en-US,zh-TW,ja-JP}` and regenerate dist

**Interfaces:** The campaign editor exposes enablement, budget total, fixed/percentage rule, per-order cap, per-user cap, current allocated/available/reserved/redeemed/refunded totals, and a preview requiring expected settings version and reason. Save uses the existing school settings CAS and audit; insufficient `PLATFORM_REVENUE` returns a conflict with available amount and does not partially save.

- [x] Add component regression tests for legacy campaigns defaulting to disabled CNY subsidy and for displaying allocated, available, reserved, redeemed, disbursed, and pending-restoration budget balances.
- [x] Complete subsidy-specific PC regression cases for invalid-value feedback and preserving the draft after failed saves. A TDD regression first reproduced that a 10,001-basis-point discount was submitted. The settings page now blocks non-CNY/unsafe/negative values, invalid discount types, missing positive enabled-campaign budget/discount/caps, and percentage values above 10,000. Invalid input remains visible and no API request is sent. Failed saves retain subsidy draft, reason, and settings version. Focused settings tests passed 51/51, Admin type-check and ESLint passed, and the four-language i18n checks passed.
- [x] Add contract schemas for settings budget summaries, campaign subsidy rules and checkout discount facts.
- [x] Implement PC form, settings DTO, server validation, live available-revenue and per-campaign budget read models, plus four-language labels.
- [x] Restore Admin workspace files/dependencies and run focused PC tests/type-check. The settings and campaign components passed **51/51**, Admin `vue-tsc` passed, full Admin suite passed **1,933/1,933**, and PC build passed.

### Task 6：小程序确认与失败态

**Files:**
- Modify `apps/mini-program/src/v2/pages-trade/secondhand-order/index.vue` and its `index.spec.ts`
- Modify `apps/mini-program/src/v2/services/api/trade.ts` and `trade.spec.ts`
- Modify `packages/api-contract/openapi.yaml`, generated types, and four-language Mini keys

**Interfaces:** Checkout summary lists商品原价、专题优惠、买家实付 and required fees. Buyer must confirm the signed quote. On 409 after budget reservation contention, refresh the quote and require confirmation again. Never silently reduce the discount or display a seller net that differs from the server snapshot.

- [x] Verify Mini UI/API regression tests for fixed/percentage discount, zero-pay, expiry/requote, budget contention, legacy behavior and buyer reconfirmation in the existing order page test suite.
- [x] Run Mini type-check and package-size gate after restoring workspace dependencies. Turbo type-check passed 9/9 workspace tasks and Mini package budget passed.
- [x] Implement discount display and server-enforced buyer reconfirmation. Reservation races map to `OPTIMISTIC_LOCK_CONFLICT` and trigger a fresh quote.
- [x] Resolve the shared `@feige/ui` coverage run without lowering its 93% branch threshold. A regression now covers the SSR/browser case where `localStorage` is unavailable. Fresh `pnpm --filter @feige/ui exec vitest run --coverage` passed 51/51 tests at 94.54% branch coverage; `pnpm --filter @feige/ui type-check` also passed.

### Task 7：端到端资金矩阵与发布证据

**Files:**
- Extend `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/e2e/V2SecondhandCampaignIT.java`
- Extend or add MySQL integration tests for campaign subsidy reservation/payment/refund/settlement
- Update `docs/superpowers/specs/2026-11-30-campus-secondhand-traceability.md`
- Append results to `docs/superpowers/plans/2026-11-30-campus-secondhand-execution-status.md`
- Create timestamped evidence under `audit-evidence/`

- [x] Add real MySQL tests for two buyers racing for last budget, same buyer competing across orders, duplicate reserve/redeem/release/reversal, settlement amount/account balance, per-user caps, pre/post-settlement refund restoration under insufficient income, and retry after confirmed income is available.
- [x] Add/confirm explicit cancel-vs-paid race, cumulative multiple partial-refund amounts and cross-school budget access in the real MySQL matrix. Post-settlement cumulative partial refunds and same-key cross-school budget/reservation isolation passed in the `SecondhandCampaignSubsidyRestorationIT` class (3/3 in isolated Testcontainers/MySQL). `SecondhandArbitrationChainIT.concurrentCancelAndPaymentConfirmationKeepOrderInventoryAndSubsidyConsistent` passed in isolated Testcontainers/MySQL (1/1), exercising order CAS with subsidy and inventory facts. Its test drives the local payment application path and does not cover `TradePaymentEventHandler`'s orphan-payment auto-refund chain or real provider callbacks. See the two timestamped audit-evidence reports.
- [x] Run the new MySQL tests and verify fail-closed behavior for invalid budget/source. The restoration IT class including cumulative post-settlement partial refunds and cross-school isolation passed 3/3 in an isolated Testcontainers/MySQL copy. Existing domain and ledger regressions reject non-CNY subsidy amounts, insufficient confirmed platform revenue, subsidy-account overdraft and cross-tenant seller-wallet targets without partial ledger facts.
- [x] Run full backend clean tests and report gate. All 11 modules, 5,218 tests, 0 failures/errors/skips; `assert-surefire-ran` effective R1/R3 gates passed.
- [x] Complete the full Docker-backed integration evidence. The completed run has 164 bootstrap IT reports, 796 tests, 0 failures/errors/skips. The original long-running Maven session's terminal exit code was not available to this session, so the record relies on the complete reports plus a fresh bound `mvn -B -ntp -pl feige-bootstrap -Pintegration -DskipTests test` JaCoCo check, which passed at 73.33% instructions against the 55% gate. New post-start matrix tests were separately rerun in isolated MySQL/Testcontainers copies: restoration suite 3/3 and order cancel/payment race 1/1.
- [x] Run `mvn -B -ntp -Pci verify -DskipTests` (BUILD SUCCESS), full workspace `pnpm test` (7/7 tasks), full workspace `pnpm type-check` (9/9 tasks), and the API/setting/i18n/deadline/metric/document/schema/style/editor gates. The combined Surefire R1/R3 report gate passed for all 11 modules, 840 reports and 6,014 tests, 0 failures/errors/skips. R2/R4–R7 are not evaluated by that gate invocation. Git-dependent baseline/ledger/HEAD-chain checks remain unavailable because this workspace has no `.git` directory; `check-gate-runtime` also cannot inspect the absent `.github/workflows/ci-v2.yml`.
- [x] Record actual external gates as `BLOCKED_EXTERNAL` and keep production `no-go` while target cluster, real notifications, live channel, production secrets, capacity and recovery evidence are absent. Real payment/refund/payout/channel-statement closure remains `DEFERRED_BY_OWNER`.

### Task 8：结算后退款的待拨补贴恢复（V274/U274）

**Files:**
- Modify `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandCampaignSubsidyBudget.java`
- Modify `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/SecondhandCampaignSubsidyService.java`
- Modify `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/port/SecondhandCampaignSubsidyRepository.java` and `SecondhandCampaignSubsidyAccountingPort.java`
- Modify `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqSecondhandCampaignSubsidyRepository.java`
- Create a campaign subsidy restoration dispatcher/service/worker under the existing `feige-commerce` port/application and `feige-bootstrap` event packages
- Modify `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2CommerceConfiguration.java` for worker wiring
- Create `V274__secondhand_subsidy_restore.sql` and matching `rollback/U274__secondhand_subsidy_restore.sql` (the migration filename is kept short to fit `schema_catalog.created_by_migration`)
- Extend `SecondhandCampaignSubsidyBudgetIT` for settle/refund/restore/retry concurrency

**Interfaces:** `SecondhandCampaignSubsidyAccountingPort.restoreFromPlatformRevenue(tenantId,campaignKey,eventKey,amount)` returns applied vs insufficient-funds without leaving a partial posting. `SecondhandCampaignSubsidyService.settle(reservationId,eventKey)` moves remaining `redeemed` to `disbursed`. Refund before settlement moves `redeemed` to `available`. Refund after settlement moves `disbursed` to `pending_restoration`, appends an entry, and creates a durable restore job. `restorePending(jobId)` locks budget → buyer usage → reservation → job, posts the deterministic revenue transfer, then atomically decreases pending restoration and increases available. Insufficient revenue reschedules the lease with bounded exponential retry and does not change available.

- [x] Extend RED tests for settled-state and pending-restoration transitions, replay, and budget conservation.
- [x] Verify RED in an isolated Maven copy.
- [x] Add V274 budget/buyer disbursement projection, reservation settlement/pending restoration fields, ledger checkpoints, and a durable restoration job table with unique business event, attempts, due time, lease, and index.
- [x] Extend conservation constraints to include `disbursed` and `pending_restoration`; existing V272 rows default to zero.
- [x] Add idempotent settlement, pre/post-settlement refund, and restore events. The worker claims with `FOR UPDATE SKIP LOCKED`; accounting failures retry with bounded exponential backoff.
- [x] Add U274 fail-closed CHECK constraints and preserve budget/order/entry/job facts on rollback.
- [x] Add real MySQL IT for post-settlement refund, insufficient-income pending state, successful income restoration, replay/idempotency, and no early budget availability.
- [x] Run isolated reactor test-compile, 14 focused domain/quote tests, 4 existing budget MySQL ITs, 1 restoration MySQL IT, and migration/schema gates.

Settings budget synchronization is fail-closed. A requested target below reserved, redeemed, disbursed, or pending-restoration commitments rejects the same settings transaction with a conflict. To disable a campaign with open commitments, retain its total budget and disable new subsidy quotes; after obligations clear, a later settings save may lower the budget to zero. Deleting a campaign while commitments remain also fails atomically, so the budget cannot become an unreachable orphan.

V274 原隔离验证使用 `%TEMP%\\feige-subsidy-v274-build-fresh`。Task 7 记录了全量 Docker integration 和绑定 JaCoCo 门槛。收入不足、真实复式账本新增确认收入、待拨恢复和重放幂等由 `SecondhandCampaignSubsidyRevenueRestorationLedgerIT` 覆盖；生产 `@Scheduled` worker 的真实 MySQL/ledger 自动调度组合回归由 `SecondhandCampaignSubsidyScheduledRestorationIT` 覆盖。共享工作区最新复跑使用 `mvn -B -ntp -Pintegration '-Dtest=SecondhandCampaignSubsidyScheduledRestorationIT' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dv2.coverage.module.skip=true' test`，BUILD SUCCESS，1/1，0 failures/errors/skips。测试在收入不足时等 worker 自动退避重试，确认收入入账并等待退避期后验证 worker 自动恢复预算、完成任务且账本只追加一次。该定向命令跳过 JaCoCo 门槛，不能替代全量覆盖率门禁。staging/production、真实渠道支付/退款/出款和渠道账单按外部验收边界处理。

## Scope decisions

- The owner selected per-campaign budgets, fixed or percentage discounts, per-order caps, and per-user caps.
- The owner selected funding from confirmed platform revenue. Allocations above the current available platform revenue are rejected.
- On 2026-12-07 the owner confirmed that a post-settlement refund must complete while subsidy restoration is pending when confirmed platform revenue is insufficient. Once revenue is available, the restore job must automatically return the exact amount to campaign availability without overdraft or duplicate postings.
- The owner excluded real payment, refund, payout, and channel-statement closure. This plan covers internal accounting and settlement facts only.

### Task 4/6 补充边界：原价付费商品被专题优惠全额覆盖

原价大于零但买家实付为零的订单仍是付费商品而非免费赠品。商品免费属性通过订单现有 `free_gift` 持久事实冻结，不从 `buyerTotal` 推断。此类订单不创建渠道支付单或担保回执，正常完成交付后用冻结的专题补贴快照执行幂等内部卖家拨付并完成订单结算。小程序必须展示原价和优惠、要求确认报价、允许卖家发货且不引导买家补付。

回归已加入订单状态机、付款截止扫描、小程序订单页及真实 MySQL 订单流。详细结果见 `audit-evidence/20261207T0937+0800-secondhand-subsidy-zero-pay-boundary.txt`。此边界的定向验证完成，Task 5 的 PC 最终 workspace/type-check 与 Task 7 的全量/外部发布验收仍按原状态跟踪。

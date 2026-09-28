# V2 Production Closure Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Close every repository-verifiable item in the V2 readiness list while keeping real third-party and production claims fail-closed and evidence-backed.

**Architecture:** Extend the existing V2 deployment verifier with a strict production mode and a shared placeholder scanner. Add deterministic, dependency-aware harnesses for payment callbacks, recovery drills, and alert delivery that emit timestamped evidence without treating local substitutes as production proof. Add contract-level product acceptance checks for search degradation, messaging controls, tenant permissions, and verification evidence visibility.

**Tech Stack:** PowerShell 5.1/7, Node.js ESM scripts, Java 21/Spring Boot 3.5/JUnit 5, Docker Compose, Prometheus/Alertmanager, existing V2 OpenAPI and Maven modules.

## Global Constraints

- Only `server-v2`, `apps/*/src/v2`, `/api/v2/**`, `docker-v2`, `k8s-v2`, `scripts/v2`, and current V2 docs are implementation scope.
- Production configuration must fail closed on `REPLACE_ME_*`, `CHANGE_ME`, `__FROM_KMS__`, empty required secrets, empty callback CIDRs, and non-`rabbit` event transport.
- No test or local substitute may be reported as real payment, notification, object-storage, search, or production recovery evidence.
- Monetary writes remain transactional, idempotent, tenant-scoped, and use `BigDecimal`/minor-unit integers as already defined by V2 contracts.

---

### Task 1: Strict production configuration gate

**Files:**
- Modify: `scripts/v2/verify-deploy.ps1`
- Modify: `scripts/v2/README.md`
- Modify: `k8s-v2/overlays/production/backend-config-patch.yaml`
- Test: `scripts/v2/verify-deploy.spec.ps1` (create)

**Interfaces:** `verify-deploy.ps1 -Environment production -Strict` exits non-zero for any unresolved placeholder or required production value that is absent; staging retains explicit `SKIP` only when not strict.

- [ ] Write tests for unresolved production placeholders, empty callback CIDRs, and valid injected values.
- [ ] Run the focused PowerShell test and confirm failure before implementation.
- [ ] Add a reusable scanner that checks rendered Compose/Kustomize text and supplied environment values; classify unresolved values as `FAIL` in strict production mode.
- [ ] Add startup-blocking documentation and production overlay validation for ingress and payment callback CIDRs.
- [ ] Run strict verifier in offline and rendered modes; confirm the current repository fails for known placeholders rather than passing with `SKIP`.

### Task 2: Payment sandbox/replay acceptance harness

**Files:**
- Create: `scripts/v2/payment-sandbox-harness.mjs`
- Create: `scripts/v2/payment-sandbox-harness.spec.mjs`
- Modify: `scripts/v2/README.md`
- Test: existing `server-v2/feige-money/src/test/java/com/feige/v2/money/CallbackReplayTest.java`

**Interfaces:** `node scripts/v2/payment-sandbox-harness.mjs --base-url ... --scenario all --evidence-dir audit-evidence/payment/<timestamp>` exercises create, signature/IP checks, duplicate/out-of-order callbacks, timeout, refund, withdrawal, reconciliation, compensation, and DLQ recovery; missing real credentials exits `2` with `UNVERIFIED_EXTERNAL_DEPENDENCY`.

- [ ] Write deterministic fixture tests for event ordering and duplicate delivery classification.
- [ ] Run them red before adding the harness.
- [ ] Implement HTTP orchestration with redacted request/response evidence, amount and idempotency assertions, and explicit sandbox-vs-production labeling.
- [ ] Add checks for callback source IP, certificate serial/rotation metadata, exact minor-unit amount, and single ledger posting.
- [ ] Run fixture mode and verify it cannot emit a production-pass status without a real endpoint and credential marker.

### Task 3: Recovery evidence runner

**Files:**
- Modify: `scripts/v2/recovery-drill.mjs`
- Modify: `scripts/v2/restore-drill.ps1`
- Create: `scripts/v2/recovery-evidence.mjs`
- Modify: `docs/operations/V2-RECOVERY-DRILL.md`
- Test: `scripts/v2/recovery-evidence.spec.mjs`

**Interfaces:** every drill writes `manifest.json`, command logs, start/end timestamps, measured RTO/RPO, verification queries, and failure/remediation fields under `audit-evidence/recovery/<timestamp>`; dry-run is never marked `verified=true`.

- [ ] Add tests for missing manifest, stale backup, PITR anchor mismatch, and successful evidence schema.
- [ ] Run red, then implement shared evidence writing and status classification.
- [ ] Wire MySQL full/PITR, Redis AOF, RabbitMQ queue reconstruction, object storage restore, and ES rebuild steps to the shared manifest.
- [ ] Update the recovery runbook with exact commands and external prerequisites.
- [ ] Run available Docker-backed portions and record skipped external portions as blocked with reasons.

### Task 4: Observable alert delivery proof

**Files:**
- Modify: `scripts/v2/prove-alert-delivery.mjs`
- Create: `scripts/v2/prove-alert-delivery.spec.mjs`
- Modify: `docs/architecture-v2/OBSERVABILITY.md`
- Modify: `scripts/v2/README.md`

**Interfaces:** alert proof emits receiver/config parity, severity routing, runbook propagation, inhibition, and external-delivery status; real IM/SMS/email delivery remains `UNVERIFIED_EXTERNAL_DEPENDENCY` until credentials are supplied.

- [ ] Add fixture tests for receiver mismatch, missing runbook, wrong inhibition, and successful local routing.
- [ ] Run red before changing behavior.
- [ ] Add evidence output with redacted webhook destinations and clear local-sink vs external-delivery distinction.
- [ ] Run the Docker-backed proof if Docker is available and archive the result.

### Task 5: Product acceptance gates

**Files:**
- Create: `scripts/v2/product-acceptance.mjs`
- Create: `scripts/v2/product-acceptance.spec.mjs`
- Modify: `docs/operations/V2-RELEASE-CHECKLIST.md`
- Modify: `packages/api-contract/tests/contract.spec.ts`

**Interfaces:** acceptance runner validates search tokenization/correction/no-result/degraded behavior, messaging block/rate/read-sync semantics, tenant role matrix, and verification evidence minimization; real-device scenarios are emitted as explicit manual blockers.

- [ ] Write contract fixtures covering each acceptance invariant and confirm red.
- [ ] Implement deterministic API-level checks against a supplied base URL, with manual-device cases recorded but not auto-passed.
- [ ] Add evidence schema and release checklist mapping for iOS/Android/WeChat tool, weak network, duplicate taps, background restore, timezone/language, and admin role matrix.
- [ ] Run fixture mode and contract tests.

### Task 6: Full V2 gate and evidence verification

**Files:**
- Modify: `scripts/v2/README.md`
- Create: `scripts/v2/run-closure-gates.mjs`
- Test: `scripts/v2/run-closure-gates.spec.mjs`

- [ ] Write gate aggregation tests for pass, blocked external dependency, and hard failure.
- [ ] Implement ordered execution of strict deploy, contract, metric, payment, recovery, alert, and product checks with JSON summary.
- [ ] Run all available V2 gates, Maven tests, frontend checks, and the aggregator; inspect exit codes and evidence contents.
- [ ] Report remaining external blockers with exact prerequisites and do not claim production readiness until those evidence files exist.

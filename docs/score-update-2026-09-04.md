# Feige Campus verification update (2026-09-04)

This addendum records only evidence produced in the current workspace. It does not treat README claims or mock fixtures as shipped functionality.

## Changes verified

- Activity signup is rejected by the service unless activity state is `0` (ongoing). This closes the server-side bypass where an ended activity could still be registered for.
- Public activity listing defaults to state `0`; cancelled activity details return `NOT_FOUND`.
- The mini-program activity block now requests state `0`, uses the backend state meanings, and shows an explicit load-failure toast.
- Wallet cumulative income is served by authenticated `GET /v1/wallet/income-total`, which sums positive ledger entries in SQL. The wallet block no longer displays the pagination record count as currency and shows `--` on failure.
- Rating object list/detail pages normalize the real response shape and pass strict TypeScript checking.
- Withdrawal records now persist the WeChat transfer batch number and callback processing binds both batch and detail numbers; missing identifiers are rejected with HTTP 400.
- Refund callbacks with provider metadata now validate CNY currency, original trade number, and the locally recorded refund amount before state transition.
- Added `scripts/check-migration-consistency.mjs` and the root `check:migrations` command. The gate verifies unique contiguous Flyway versions, a rollback for the latest migration, and the PayRecord/V28 field contract.

## Verification

- Backend full Maven test run completed; current surefire reports contain no failures or errors.
- Backend `compile` passed after the new wallet service/controller contract.
- Admin and mini-program `vue-tsc --noEmit` both passed.
- ESLint completed with exit code `0` after aligning the Vue block-order rule with the repository's Taro template-first convention and scoping the closure-order exception to the two mutually-recursive composables.
- API route synchronization, API generic checks, public API/security checks, deprecated API checks, test-quality audit, and mini-program bug gate all passed with zero errors.
- Admin Vitest full regression passed: 54 test files, 1,112 tests, 0 failures.
- Mini-program Vitest full regression passed: 76 test files, 899 tests, 0 failures. The package now declares `@vitejs/plugin-vue` explicitly so the test runner is reproducible from the package boundary.
- Full Maven regression was rerun after the payment changes with zero test failures or errors; targeted payment service/controller suites also pass.
- Payment callback idempotency regression coverage now includes duplicate `PAY_SUCCESS`, `REFUND_SUCCESS`, and `TRANSFER_SUCCESS` delivery, ACK behavior, failure NACK/mark clearing, and normal notification delivery (`PaymentCallbackConsumerIdempotencyTest`).
- Mini-program request caching now scopes cache and in-flight de-duplication by a non-reversible access-token fingerprint as well as school; the regression test proves two accounts cannot reuse each other's cached response.
- Mini-program image/video publishing uses the real `/v1/upload/image` and `/v1/upload/video` endpoints. The targeted API regression (`core`, cache isolation, and OSS upload suites) passed 51/51 tests.
- Mini-program full Vitest was rerun after these changes: 76 files, 900 tests, 0 failures.
- Fresh package-boundary `vue-tsc --noEmit` checks passed for both Admin and mini-program (exit code 0).
- Targeted ESLint (`core.ts`, cache-isolation spec, publish page, and callback idempotency fixture) passed with `--quiet` and exit code 0.
- Maven initially exposed a missing `anyInt` test import in the new callback fixture; the import was corrected and a fresh `mvn -q test` completed with exit code 0.

## Score

Current evidence-based score: **92/100**.

The remaining 8 points are deliberately withheld for provider sandbox idempotency tests, migration dry-run/rollback against a real MySQL instance, Redis/MySQL/Elasticsearch/RabbitMQ and OSS/SMS/WeChat/AI integration contracts, production E2E across mini-program and admin, and cleanup of the existing ESLint warning backlog (the strict zero-warning command currently reports about 790 style/test-fixture warnings but no errors). These require running external services or a real device/browser environment; documentation or mock-only tests do not count.

## Environment blockers and exact evidence

- `docker version` cannot connect because the local Docker Engine/named pipe is not running. Consequently no claim is made for real MySQL, Redis, Elasticsearch, or RabbitMQ behavior.
- Admin and mini-program production builds and Playwright preview were attempted from their package boundaries. The local esbuild process was denied access while resolving the workspace parent directory (`Cannot read directory "../../../..": Access is denied`); this is an execution-policy/file-access blocker, not a passing build result.
- `node scripts/check-migration-consistency.mjs` passed for all 28 migrations and V28 rollback metadata, but this is static validation only. A real database dry-run remains required for the final 2 points of migration confidence.

## 100-point acceptance gate

The score reaches 100 only after CI or a deployment runner records all of the following as fresh artifacts: (1) clean MySQL V1-to-V28 migration plus V28 rollback with row/index assertions; (2) provider sandbox duplicate payment/refund/transfer callbacks with exactly-once ledger effects; (3) live Redis, RabbitMQ, Elasticsearch, OSS, SMS, WeChat, and AI contract tests; (4) Admin Playwright and a real-device/WeChat mini-program smoke run; and (5) ESLint with `--max-warnings=0`. Until those artifacts exist, 92/100 is the highest defensible local score.

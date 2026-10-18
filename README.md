# Feige Campus V2

Feige Campus is a multi-tenant campus community platform. The repository is
V2-only: the `/api/v2/**` contracts, `server-v2`, V2 frontends and V2 runtime
assets are the only release path. There is no compatibility route, dual-write,
shadow traffic, or rollback to an older application in the release workflow.

## Stack

- Backend: Java 21, Spring Boot 4.1, Maven, jOOQ, Flyway, Spring Security
- Mini program: Taro 4.3, Vue 3, TypeScript
- Admin console: Vue 3, Element Plus, Vite, TypeScript
- Shared contracts: `packages/api-contract` (OpenAPI plus generated types)
- Runtime: MySQL 8.4, Redis 7.4, RabbitMQ 4.3.6 (live on staging), optional Elasticsearch 8.17
- Delivery: Docker Compose for staging, Kubernetes manifests for staging and
  production, Nginx, Prometheus, Grafana and Alertmanager

## Requirements

Install Java 21, Node.js 22, pnpm 10, Maven 3.9+, Docker Engine with Compose,
and (for Kubernetes delivery) `kubectl` and `kustomize`. Real integration
tests require a working Docker daemon. Development credentials belong in local
files or a secret manager; never commit them.

## Quick Start

Install frontend dependencies and start either client:

```bash
pnpm install
pnpm dev:admin       # admin console
pnpm dev:mini        # mini program in the WeChat developer tools
```

Build and test the complete frontend workspace:

```bash
pnpm api:generate
pnpm type-check
pnpm test
pnpm build
```

Build and run the V2 backend from the repository root:

```bash
cd server-v2
mvn -B -ntp clean test
mvn -B -ntp spring-boot:run -pl feige-bootstrap -am
```

The Spring Boot application is `com.feige.v2.bootstrap.FeigeV2Application`.
The default development HTTP port is defined by the V2 application profile;
use the health endpoints exposed by that profile instead of assuming a
production port.

## Repository Layout

```text
server-v2/                 V2 Maven reactor and Spring Boot application
apps/admin/src/v2/         V2 management console
apps/mini-program/src/v2/  V2 mini-program client
packages/api-contract/     OpenAPI source and generated contract types
packages/api-core/         Shared request, cache and refresh primitives
docker-v2/                 Staging Compose topology and observability assets
k8s-v2/                    Kubernetes overlays and runtime policies
scripts/v2/                V2 release, deployment and recovery gates
docs/operations/            Current operational runbooks and release evidence
audit-evidence/             Timestamped command output used for release review
```

## Staging Runtime

Use the V2 Compose topology only after creating a local secret file from the
template. The template contains placeholders; production values must come
from the approved secret manager.

```bash
cp docker-v2/.env.example docker-v2/.env
docker compose -f docker-v2/docker-compose.yml \
  --env-file docker-v2/.env config -q
docker compose -f docker-v2/docker-compose.yml \
  --env-file docker-v2/.env up -d
```

`docker-v2` is the single-replica staging baseline (`backend.deploy.replicas: 1`). Multi-replica
requires removing the backend host mapping `127.0.0.1:8082` first and then using `--scale`;
otherwise the second replica fails with a host port collision (see `docker-v2/README.md` §4.1).
Production HA is the `k8s-v2` topology, not this directory.

Enable Elasticsearch only when the environment is configured for it:

```bash
docker compose -f docker-v2/docker-compose.yml \
  --env-file docker-v2/.env --profile es up -d
```

The Kubernetes manifests are rendered before they are applied:

```bash
kubectl kustomize k8s-v2/overlays/staging
kubectl apply -k k8s-v2/overlays/staging
powershell -File scripts/v2/verify-deploy.ps1 -Environment staging
```

`docker-v2` is a staging topology, not proof of production high availability.
Production requires the external MySQL, Redis and RabbitMQ HA services,
cross-failure-domain backups, real credentials, TLS, alert destinations and a
completed recovery drill.

## Release Gates

Run the V2 gates from the repository root. A skipped test, stale report or
unverified external dependency is not a release pass.

```bash
node scripts/v2/assert-v2-only.mjs
node scripts/v2/assert-v2-only.mjs --selftest
node scripts/v2/check-schema-catalog.mjs
node scripts/v2/check-contract-sync.mjs
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-baseline-table.mjs
node scripts/v2/check-ledger-intact.mjs
node scripts/v2/check-metric-emission.mjs
node scripts/v2/check-metrics-contract.mjs
node scripts/v2/check-gate-runtime.mjs --json
```

For a real release, also run the commands in
[`docs/operations/V2-RELEASE-CHECKLIST.md`](docs/operations/V2-RELEASE-CHECKLIST.md),
including the Docker-backed integration suite, dependency scan, backup and
restore drill, alert delivery proof, staging cutover and failure injection.

## Evidence Boundary

Passing unit tests and static gates prove repository behavior only. They do not
prove that production credentials, external payment callbacks, object storage,
real notification delivery, HA middleware, backup restoration or Kubernetes
cutover work. Each of those must have a timestamped staging or production
evidence record before release approval. The current workspace cannot claim
those checks when Docker or the target infrastructure is unavailable.

## Documentation

- [`docs/operations/V2-RELEASE-CHECKLIST.md`](docs/operations/V2-RELEASE-CHECKLIST.md): release decision gates
- [`docs/operations/V2-OPERATIONS.md`](docs/operations/V2-OPERATIONS.md): symptom-driven V2 operations
- [`docs/operations/V2-RECOVERY-DRILL.md`](docs/operations/V2-RECOVERY-DRILL.md): backup and restore exercise
- [`docs/architecture-v2/OBSERVABILITY.md`](docs/architecture-v2/OBSERVABILITY.md): metrics and alert contracts
- [`docs/README.md`](docs/README.md): current-document index and historical-report labels
- [`AGENTS.md`](AGENTS.md): repository conventions and command reference

Documents that describe the retired application remain for audit history only.
They are not release instructions and must not be used to operate V2.

# Forum Release Report and Gates Implementation Plan

> **For agentic workers:** Execute this plan task-by-task with fresh verification after each task. Do not treat historical audit entries as current evidence.

**Goal:** Turn the forum release report into an auditable execution runbook and make every locally executable release gate match the documented policy.

**Architecture:** Keep the historical report as an audit trail, add a current release dashboard near the top, and make repository gates fail closed. Local checks prove source-level behavior; pre-release checks prove real dependencies, devices, capacity, and recovery.

**Tech Stack:** Markdown, Node.js gate scripts, Bash/Git Bash, Maven, Vitest, TypeScript, Spring Boot.

## Global Constraints

- Forum scope only; do not add office approval workflows.
- Preserve existing user and historical changes; do not reset, delete unknown files, commit, push, or merge.
- Every production behavior change requires a regression test before implementation.
- A green local gate does not certify production readiness without real-environment evidence.

### Task 1: Make the report executable

**Files:**
- Modify: `上线完美度评估与执行报告-2026-09-12.md`
- Modify: `C:\Users\Admin\Desktop\上线完美度评估与执行报告-2026-09-12.md`

- [ ] Add a current release dashboard with status, owner, evidence, and blocking criteria.
- [ ] Separate current facts, historical audit, and environment-only work.
- [ ] Add a single release decision rule and command matrix.
- [ ] Verify both report copies have the same SHA-256 hash.

### Task 2: Close source-level security gate drift

**Files:**
- Modify: `scripts/check-pii-masking.mjs`
- Modify: `scripts/security-gate.sh`

- [ ] Keep request-side password validation out of false-positive results while detecting direct response exposure.
- [ ] Run strict PII mode and the complete Git Bash security gate.
- [ ] Run environment variable consistency validation.

### Task 3: Re-run release regression gates

**Files:**
- No production file changes unless a reproducible failure is found.

- [ ] Run P0 gate, route sync, migration consistency, deprecated API, test-quality, and anti-pattern checks.
- [ ] Run targeted tests for changed security and payment paths.
- [ ] Record exact counts, exit codes, warnings, and unverified external checks in the report.

### Task 4: Handoff boundary

- [ ] Record remaining real-environment evidence: dependency CVEs, MySQL/Redis/RabbitMQ/ES, OSS/CDN, WeChat, devices, load, backup/restore, and rollback.
- [ ] Do not claim zero bugs or production readiness until those artifacts exist.

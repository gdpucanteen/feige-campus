# Full Coverage Closure Implementation Plan

> **For agentic workers:** Execute the tasks inline with test-first verification.

**Goal:** Raise real line and branch coverage across backend and frontend modules to the requested threshold while fixing defects exposed by tests.

**Architecture:** Use existing Vitest and Maven/JUnit suites. Add behavior-level tests beside the owning module, run focused red-green cycles for defects, then regenerate clean aggregate reports before any claim.

**Tech Stack:** Java 21, Spring Boot, JUnit 5, Maven JaCoCo, Vue 3, TypeScript, Vitest, V8 coverage.

## Global Constraints

- Do not modify coverage exclusions or thresholds to inflate results.
- Do not add tests that only assert mocks, call methods without assertions, or use placeholder data.
- Preserve unrelated user changes in the dirty worktree.
- Every production bug fix requires a regression test that demonstrates the behavior.

### Task 1: Stabilize Admin Coverage

**Files:** Existing admin specs and uncovered page-builder sources identified by the latest V8 report.

- [ ] Add assertions for observable behavior on uncovered branches.
- [ ] Run the focused spec and then the full admin coverage command.
- [ ] Keep iterating until the command exits successfully without changing thresholds.

### Task 2: Refresh Backend Baseline

**Files:** Existing backend tests and JaCoCo reports.

- [ ] Run `mvn clean test` with the local offline settings.
- [ ] Parse all module `jacoco.csv` files and rank uncovered production lines.
- [ ] Add focused tests for the highest-risk uncovered behavior, fixing only defects proven by failing tests.

### Task 3: Full Verification

- [ ] Run all frontend coverage suites and quality gates.
- [ ] Run clean backend tests and aggregate coverage parsing.
- [ ] Run anti-pattern audits and type checks.
- [ ] Report exact fresh metrics and any residual gap honestly.

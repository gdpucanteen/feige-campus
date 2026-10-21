#!/usr/bin/env bash
# Pre-launch authoritative audit gate battery.
# Records command, exit code and full output for each V2 gate.
set -u
cd "$(dirname "$0")/../.." || exit 1
OUT="audit-evidence/20261022-pre-launch-audit/gates-20261022.txt"
: > "$OUT"
{
  echo "# Pre-launch gate battery"
  echo "generated_at_utc=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "head=$(git rev-parse HEAD)"
  echo "worktree_status_lines=$(git status --porcelain | wc -l)"
  echo
} >> "$OUT"

run() {
  local name="$1"; shift
  echo "===== ${name} =====" >> "$OUT"
  echo "$ $*" >> "$OUT"
  # capture combined output, preserve real exit code
  "$@" >> "$OUT" 2>&1
  local code=$?
  echo "----- exit=${code} -----" >> "$OUT"
  echo "" >> "$OUT"
  printf '%-52s exit=%s\n' "$name" "$code"
}

run assert-v2-only                 node scripts/v2/assert-v2-only.mjs
run assert-v2-only-selftest        node scripts/v2/assert-v2-only.mjs --selftest
run check-env-tracking             node scripts/v2/check-env-tracking.mjs
run check-env-tracking-selftest    node scripts/v2/check-env-tracking.mjs --selftest
run check-schema-catalog           node scripts/v2/check-schema-catalog.mjs
run check-schema-catalog-selftest  node scripts/v2/check-schema-catalog.mjs --selftest
run check-contract-sync            node scripts/v2/check-contract-sync.mjs
run check-contract-sync-selftest   node scripts/v2/check-contract-sync.mjs --selftest
run check-sql-shape                node scripts/v2/check-sql-shape.mjs
run check-sql-shape-selftest       node scripts/v2/check-sql-shape.mjs --self-test
run check-v2-migrations            node scripts/v2/check-v2-migrations.mjs
run check-v2-migrations-selftest   node scripts/v2/check-v2-migrations.mjs --self-test
run check-gate-runtime             node scripts/v2/check-gate-runtime.mjs --json
run check-gate-runtime-selftest    node scripts/v2/check-gate-runtime.mjs --selftest
run check-baseline-table           node scripts/v2/check-baseline-table.mjs
run check-baseline-table-selftest  node scripts/v2/check-baseline-table.mjs --selftest
run check-ledger-intact            node scripts/v2/check-ledger-intact.mjs
run check-ledger-intact-selftest   node scripts/v2/check-ledger-intact.mjs --self-test
run check-metric-emission          node scripts/v2/check-metric-emission.mjs
run check-metric-emission-selftest node scripts/v2/check-metric-emission.mjs --self-test
run check-metrics-contract         node scripts/v2/check-metrics-contract.mjs
run check-metrics-contract-selftest node scripts/v2/check-metrics-contract.mjs --selftest
run verify-import-parity-selftest  node scripts/v2/verify-import-parity.mjs --selftest
run check-monitoring-version       node scripts/v2/check-monitoring-version-alignment.mjs
run check-monitoring-version-selftest node scripts/v2/check-monitoring-version-alignment.mjs --selftest
run assert-surefire-ran-selftest   node scripts/v2/assert-surefire-ran.mjs --self-test
run prove-alert-delivery           node scripts/v2/prove-alert-delivery.mjs

echo "===== DONE =====" >> "$OUT"

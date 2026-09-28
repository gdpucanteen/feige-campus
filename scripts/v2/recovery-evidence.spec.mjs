import test from 'node:test'
import assert from 'node:assert/strict'

import { classifyRecoveryEvidence, validateRecoveryEvidence } from './recovery-evidence.mjs'

const valid = {
  schema_version: 1,
  kind: 'recovery-drill',
  run_id: '20260926T000000Z',
  started_at: '2026-09-26T00:00:00.000Z',
  ended_at: '2026-09-26T00:01:00.000Z',
  duration_ms: 60000,
  rto_ms: 60000,
  rpo_seconds: 0,
  classification: 'VERIFIED',
  verified: true,
  dry_run: false,
  failures: [],
  remediation: [],
}

test('accepts a complete verified recovery manifest', () => {
  assert.deepEqual(validateRecoveryEvidence(valid), { valid: true, errors: [] })
  assert.equal(classifyRecoveryEvidence(valid), 'VERIFIED')
})

test('rejects a missing manifest shape instead of treating it as a skipped drill', () => {
  const result = validateRecoveryEvidence(null)
  assert.equal(result.valid, false)
  assert.ok(result.errors.includes('manifest must be an object'))
  assert.equal(classifyRecoveryEvidence(null), 'FAILED')
})

test('detects stale backup and PITR anchor mismatches', () => {
  const result = validateRecoveryEvidence({
    ...valid,
    snapshot_created_at: '2026-09-25T00:00:00.000Z',
    pitr_target_at: '2026-09-26T00:00:30.000Z',
    pitr_recovered_at: '2026-09-26T00:00:00.000Z',
  })
  assert.equal(result.valid, false)
  assert.ok(result.errors.includes('snapshot is older than drill start'))
  assert.ok(result.errors.includes('PITR recovery precedes target anchor'))
})

test('dry-run and blocked manifests cannot be classified as verified', () => {
  assert.equal(classifyRecoveryEvidence({ ...valid, dry_run: true }), 'BLOCKED_EXTERNAL_DEPENDENCY')
  assert.equal(classifyRecoveryEvidence({ ...valid, classification: 'BLOCKED_EXTERNAL_DEPENDENCY', verified: false }), 'BLOCKED_EXTERNAL_DEPENDENCY')
})

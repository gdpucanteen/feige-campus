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
  assert.equal(classifyRecoveryEvidence({ ...valid, dry_run: true, classification: 'BLOCKED_EXTERNAL_DEPENDENCY', verified: false }), 'BLOCKED_EXTERNAL_DEPENDENCY')
  assert.equal(classifyRecoveryEvidence({ ...valid, classification: 'BLOCKED_EXTERNAL_DEPENDENCY', verified: false }), 'BLOCKED_EXTERNAL_DEPENDENCY')
})

test('string flags cannot masquerade as verified recovery evidence', () => {
  assert.equal(classifyRecoveryEvidence({ ...valid, verified: 'false' }), 'FAILED')
  assert.equal(validateRecoveryEvidence({ ...valid, dry_run: 'false' }).valid, false)
})

test('a verified manifest cannot contain failed assertions', () => {
  assert.equal(classifyRecoveryEvidence({ ...valid, failures: [{ label: 'restore failed' }] }), 'FAILED')
})

test('failure and remediation evidence must be arrays', () => {
  assert.equal(validateRecoveryEvidence({ ...valid, failures: null }).valid, false)
  assert.equal(validateRecoveryEvidence({ ...valid, remediation: 'none' }).valid, false)
})

test('an actual failed recovery must remain failed instead of becoming blocked', () => {
  assert.equal(classifyRecoveryEvidence({
    ...valid, classification: 'FAILED', verified: false, failures: [{ label: 'restore failed' }],
  }), 'FAILED')
})

test('a positive production failure_count cannot hide behind an empty failures array', () => {
  const manifest = { ...valid, failure_count: 1 }
  assert.equal(validateRecoveryEvidence(manifest).valid, false)
  assert.equal(classifyRecoveryEvidence(manifest), 'FAILED')
})

test('malformed dry-run flags and blocked manifests are validated before classification', () => {
  assert.equal(classifyRecoveryEvidence({ ...valid, dry_run: 'false' }), 'FAILED')
  assert.equal(classifyRecoveryEvidence({ dry_run: true }), 'FAILED')
  assert.equal(classifyRecoveryEvidence({ classification: 'BLOCKED_EXTERNAL_DEPENDENCY' }), 'FAILED')
})

test('real failed assertions take precedence over dry-run or blocked labels', () => {
  const failed = { ...valid, verified: false, failures: [{ label: 'restore failed' }], failure_count: 1 }
  assert.equal(classifyRecoveryEvidence({ ...failed, classification: 'BLOCKED_EXTERNAL_DEPENDENCY' }), 'FAILED')
  assert.equal(classifyRecoveryEvidence({ ...failed, classification: 'FAILED', dry_run: true }), 'FAILED')
})

// Shape written by restore-drill.ps1: failed_checks/checks rather than
// recovery-drill.mjs's failure_count/failures/rto_ms/rpo_seconds.
const restore = {
  schema_version: 1,
  kind: 'restore-drill',
  run_id: valid.run_id,
  started_at: valid.started_at,
  ended_at: valid.ended_at,
  duration_ms: valid.duration_ms,
  classification: 'VERIFIED',
  verified: true,
  dry_run: false,
  verdict: 'PASS',
  failed_checks: 0,
  checks: [{ Name: 'snapshot import', Expected: '0', Actual: '0', Status: 'PASS' }],
  blockers: [],
  // PowerShell's if-expression unwraps an empty result to null.
  remediation: null,
}

test('accepts the actual restore-drill output shape without recovery-only fields', () => {
  assert.deepEqual(validateRecoveryEvidence(restore), { valid: true, errors: [] })
  assert.equal(classifyRecoveryEvidence(restore), 'VERIFIED')
})

test('restore failed_checks must match the actual failed checks', () => {
  const result = validateRecoveryEvidence({ ...restore, failed_checks: 1 })
  assert.equal(result.valid, false)
  assert.ok(result.errors.some((error) => error.includes('failed_checks')))
  assert.equal(classifyRecoveryEvidence({
    ...restore,
    classification: 'FAILED', verified: false, verdict: 'FAIL', failed_checks: 1,
    checks: [{ Name: 'snapshot import', Expected: '0', Actual: '1', Status: 'FAIL' }],
  }), 'FAILED')
})

test('dependency exceptions remain blocked when no recovery assertion failed', () => {
  const manifest = {
    ...valid, classification: 'BLOCKED_EXTERNAL_DEPENDENCY', verified: false,
    failure_count: 0, failures: [{ label: 'BLOCKED_EXTERNAL_DEPENDENCY', actual: 'Docker unavailable' }],
  }
  assert.deepEqual(validateRecoveryEvidence(manifest), { valid: true, errors: [] })
  assert.equal(classifyRecoveryEvidence(manifest), 'BLOCKED_EXTERNAL_DEPENDENCY')
})

test('a dependency-labelled failure cannot be promoted to verified recovery proof', () => {
  const manifest = {
    ...valid, failure_count: 0,
    failures: [{ label: 'BLOCKED_EXTERNAL_DEPENDENCY', actual: 'Docker unavailable' }],
  }
  assert.equal(validateRecoveryEvidence(manifest).valid, false)
  assert.equal(classifyRecoveryEvidence(manifest), 'FAILED')
})

test('accepts a restore remediation string emitted by the PowerShell if-expression', () => {
  assert.deepEqual(validateRecoveryEvidence({
    ...restore,
    classification: 'FAILED', verified: false, verdict: 'FAIL', failed_checks: 1,
    checks: [{ Name: 'snapshot import', Expected: '0', Actual: '1', Status: 'FAIL' }],
    remediation: 'Inspect the failed import and rerun.',
  }), { valid: true, errors: [] })
})

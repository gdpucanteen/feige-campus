const REQUIRED_FIELDS = [
  'schema_version',
  'kind',
  'run_id',
  'started_at',
  'ended_at',
  'duration_ms',
  'rto_ms',
  'rpo_seconds',
  'classification',
  'verified',
  'dry_run',
  'failures',
  'remediation',
]

function isTimestamp(value) {
  return typeof value === 'string' && Number.isFinite(Date.parse(value))
}

function failedRestoreChecks(manifest) {
  return Array.isArray(manifest.checks)
    ? manifest.checks.filter((check) => check?.Status === 'FAIL' && check.Expected !== 'ANY').length
    : 0
}

function hasAssertionFailures(manifest) {
  return manifest.failure_count > 0 || manifest.failed_checks > 0 || failedRestoreChecks(manifest) > 0
    || (Array.isArray(manifest.failures) && manifest.failures.some((failure) =>
      manifest.classification !== 'BLOCKED_EXTERNAL_DEPENDENCY' || failure?.label !== 'BLOCKED_EXTERNAL_DEPENDENCY'))
}

export function validateRecoveryEvidence(manifest) {
  if (!manifest || typeof manifest !== 'object' || Array.isArray(manifest)) {
    return { valid: false, errors: ['manifest must be an object'] }
  }
  const errors = []
  const restore = manifest.kind === 'restore-drill'
  // restore-drill.ps1 emits checks/failed_checks, not the recovery runner's
  // failures/rto_ms/rpo_seconds. Keep each producer's existing evidence shape.
  const required = restore
    ? [...REQUIRED_FIELDS.filter((field) => !['failures', 'rto_ms', 'rpo_seconds'].includes(field)), 'checks', 'failed_checks']
    : REQUIRED_FIELDS
  for (const field of required) {
    if (!(field in manifest)) errors.push(`missing ${field}`)
  }
  if (typeof manifest.verified !== 'boolean') errors.push('verified must be a boolean')
  if (typeof manifest.dry_run !== 'boolean') errors.push('dry_run must be a boolean')
  if ((!restore || 'failures' in manifest) && !Array.isArray(manifest.failures)) errors.push('failures must be an array')
  // PowerShell's remediation = if (...) { @() } else { @('one') }
  // serializes as null or a string; the JS recovery producer always uses arrays.
  if (!Array.isArray(manifest.remediation)
    && !(restore && (manifest.remediation === null || typeof manifest.remediation === 'string'))) {
    errors.push(restore ? 'remediation must be an array, string or null' : 'remediation must be an array')
  }
  if ('failure_count' in manifest) {
    if (!Number.isInteger(manifest.failure_count) || manifest.failure_count < 0) errors.push('failure_count must be a non-negative integer')
    // The recovery runner appends dependency/runtime exceptions separately;
    // failure_count counts failed assertions, so it may be smaller than the list.
    if (Array.isArray(manifest.failures) && manifest.failure_count > manifest.failures.length) errors.push('failure_count exceeds recorded failures')
  }
  if (restore || 'checks' in manifest) {
    if (!Array.isArray(manifest.checks)) errors.push('checks must be an array')
  }
  if (restore || 'failed_checks' in manifest) {
    if (!Number.isInteger(manifest.failed_checks) || manifest.failed_checks < 0) errors.push('failed_checks must be a non-negative integer')
    if (Array.isArray(manifest.checks) && manifest.failed_checks !== failedRestoreChecks(manifest)) errors.push('failed_checks does not match recorded checks')
  }
  if (manifest.classification === 'VERIFIED' && hasAssertionFailures(manifest)) {
    errors.push('VERIFIED cannot contain failures')
  }
  if (manifest.kind !== 'recovery-drill' && manifest.kind !== 'restore-drill') errors.push('kind must be a recovery drill')
  if (!isTimestamp(manifest.started_at)) errors.push('started_at must be an ISO timestamp')
  if (!isTimestamp(manifest.ended_at)) errors.push('ended_at must be an ISO timestamp')
  if (isTimestamp(manifest.started_at) && isTimestamp(manifest.ended_at) && Date.parse(manifest.ended_at) < Date.parse(manifest.started_at)) {
    errors.push('ended_at precedes started_at')
  }
  if (!Number.isFinite(Number(manifest.duration_ms)) || Number(manifest.duration_ms) < 0) errors.push('duration_ms must be non-negative')
  if ((!restore || 'rto_ms' in manifest) && (!Number.isFinite(Number(manifest.rto_ms)) || Number(manifest.rto_ms) < 0)) errors.push('rto_ms must be non-negative')
  if ((!restore || 'rpo_seconds' in manifest) && manifest.rpo_seconds !== null && (!Number.isFinite(Number(manifest.rpo_seconds)) || Number(manifest.rpo_seconds) < 0)) {
    errors.push('rpo_seconds must be non-negative or null')
  }
  if (manifest.verified && manifest.classification !== 'VERIFIED') errors.push('verified requires VERIFIED classification')
  if (manifest.classification === 'VERIFIED' && manifest.dry_run) errors.push('dry_run cannot be VERIFIED')
  if (manifest.snapshot_created_at && isTimestamp(manifest.started_at) && isTimestamp(manifest.snapshot_created_at) && Date.parse(manifest.snapshot_created_at) < Date.parse(manifest.started_at)) {
    errors.push('snapshot is older than drill start')
  }
  if (manifest.pitr_target_at && manifest.pitr_recovered_at && isTimestamp(manifest.pitr_target_at) && isTimestamp(manifest.pitr_recovered_at) && Date.parse(manifest.pitr_recovered_at) < Date.parse(manifest.pitr_target_at)) {
    errors.push('PITR recovery precedes target anchor')
  }
  return { valid: errors.length === 0, errors }
}

export function classifyRecoveryEvidence(manifest) {
  const validation = validateRecoveryEvidence(manifest)
  if (!validation.valid) return 'FAILED'
  if (manifest.classification === 'FAILED' || hasAssertionFailures(manifest)) return 'FAILED'
  if (manifest.dry_run === true || manifest.classification === 'BLOCKED_EXTERNAL_DEPENDENCY') return 'BLOCKED_EXTERNAL_DEPENDENCY'
  if (!manifest.verified) return 'BLOCKED_EXTERNAL_DEPENDENCY'
  return manifest.classification === 'VERIFIED' ? 'VERIFIED' : 'FAILED'
}

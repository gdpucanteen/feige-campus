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

export function validateRecoveryEvidence(manifest) {
  if (!manifest || typeof manifest !== 'object' || Array.isArray(manifest)) {
    return { valid: false, errors: ['manifest must be an object'] }
  }
  const errors = []
  for (const field of REQUIRED_FIELDS) {
    if (!(field in manifest)) errors.push(`missing ${field}`)
  }
  if (manifest.kind !== 'recovery-drill' && manifest.kind !== 'restore-drill') errors.push('kind must be a recovery drill')
  if (!isTimestamp(manifest.started_at)) errors.push('started_at must be an ISO timestamp')
  if (!isTimestamp(manifest.ended_at)) errors.push('ended_at must be an ISO timestamp')
  if (isTimestamp(manifest.started_at) && isTimestamp(manifest.ended_at) && Date.parse(manifest.ended_at) < Date.parse(manifest.started_at)) {
    errors.push('ended_at precedes started_at')
  }
  if (!Number.isFinite(Number(manifest.duration_ms)) || Number(manifest.duration_ms) < 0) errors.push('duration_ms must be non-negative')
  if (!Number.isFinite(Number(manifest.rto_ms)) || Number(manifest.rto_ms) < 0) errors.push('rto_ms must be non-negative')
  if (manifest.rpo_seconds !== null && (!Number.isFinite(Number(manifest.rpo_seconds)) || Number(manifest.rpo_seconds) < 0)) {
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
  if (manifest && typeof manifest === 'object' && (manifest.dry_run || manifest.classification === 'BLOCKED_EXTERNAL_DEPENDENCY')) {
    return 'BLOCKED_EXTERNAL_DEPENDENCY'
  }
  const validation = validateRecoveryEvidence(manifest)
  if (!validation.valid) return 'FAILED'
  if (!manifest.verified) return 'BLOCKED_EXTERNAL_DEPENDENCY'
  return manifest.classification === 'VERIFIED' ? 'VERIFIED' : 'FAILED'
}

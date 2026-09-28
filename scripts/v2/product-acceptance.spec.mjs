import test from 'node:test'
import assert from 'node:assert/strict'

import { classifyAcceptance, evaluateAcceptance, manualDeviceCases } from './product-acceptance.mjs'

const complete = {
  search: { tokenization: true, typoCorrection: true, noResultRecommendation: true, degradedWhenEsDown: true },
  messaging: { blockedUserRejected: true, frequencyLimited: true, readSync: true, retryCompensation: true },
  tenant: { platformCrossSchool: true, schoolAdminCrossSchoolDenied: true, auditorWriteDenied: true },
  verification: { evidenceEncrypted: true, minimalVisible: true, revokeAndExpiry: true, auditTrail: true },
}

test('accepts a complete product fixture and reports no automatic gaps', () => {
  const result = evaluateAcceptance(complete)
  assert.equal(result.status, 'PASS')
  assert.deepEqual(result.failures, [])
})

test('reports missing product invariants without converting them to manual passes', () => {
  const result = evaluateAcceptance({ ...complete, search: { ...complete.search, degradedWhenEsDown: false } })
  assert.equal(result.status, 'FAIL')
  assert.deepEqual(result.failures, ['search.degradedWhenEsDown'])
  assert.ok(result.manual.length > 0)
})

test('manual device matrix is explicit and non-empty', () => {
  assert.ok(manualDeviceCases.length >= 8)
  assert.ok(manualDeviceCases.some((item) => item.includes('weak-network')))
  assert.ok(manualDeviceCases.some((item) => item.includes('iOS')))
})

test('a complete fixture remains blocked until external device provenance is attested', () => {
  const result = evaluateAcceptance(complete)
  const classified = classifyAcceptance(result, { fixture: complete, env: {} })
  assert.equal(classified.status, 'BLOCKED_EXTERNAL')
  assert.equal(classified.verified, false)
  assert.equal(classified.production_proof, false)
})

test('verified product evidence requires explicit provenance and an out-of-band attestation', () => {
  const fixture = {
    ...complete,
    provenance: {
      authenticated: true,
      realDevice: true,
      environment: 'staging',
      productionProof: true,
    },
  }
  const classified = classifyAcceptance(evaluateAcceptance(fixture), {
    fixture,
    env: { V2_PRODUCT_ACCEPTANCE_ATTESTATION: 'staging-attestation-2026-09-26' },
  })
  assert.equal(classified.status, 'VERIFIED')
  assert.equal(classified.verified, true)
  assert.equal(classified.production_proof, false)
})

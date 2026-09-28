import test from 'node:test'
import assert from 'node:assert/strict'

import {
  classifyCallbackDeliveries,
  certificateMetadataFromEnv,
  orderCallbacks,
  redactEvidence,
} from './payment-sandbox-harness.mjs'

test('orders out-of-order callbacks by received sequence without changing delivery evidence', () => {
  const callbacks = [
    { notifyId: 'n-2', sequence: 2, outcome: 'PAID', amountMinor: 1200 },
    { notifyId: 'n-1', sequence: 1, outcome: 'PENDING', amountMinor: 1200 },
  ]

  assert.deepEqual(orderCallbacks(callbacks).map((callback) => callback.notifyId), ['n-1', 'n-2'])
  assert.equal(orderCallbacks(callbacks)[0].outcome, 'PENDING')
})

test('classifies duplicate callbacks and proves only one ledger posting', () => {
  const result = classifyCallbackDeliveries([
    { notifyId: 'n-1', payloadDigest: 'digest-1', outcome: 'PAID', amountMinor: 1200 },
    { notifyId: 'n-1', payloadDigest: 'digest-1', outcome: 'PAID', amountMinor: 1200 },
    { notifyId: 'n-2', payloadDigest: 'digest-2', outcome: 'FAILED', amountMinor: 1200 },
  ])

  assert.deepEqual(result.map((item) => item.disposition), ['ACCEPTED', 'DUPLICATE', 'OUT_OF_ORDER'])
  assert.equal(result.filter((item) => item.ledgerPosted).length, 1)
})

test('redacts credentials and raw callback payloads while retaining evidence metadata', () => {
  const redacted = redactEvidence({
    authorization: 'Bearer secret-token',
    apiKey: 'secret-api-key',
    rawPayload: '{"openid":"sensitive"}',
    status: 'PAID',
    amountMinor: 1200,
  })

  assert.equal(redacted.authorization, '[REDACTED]')
  assert.equal(redacted.apiKey, '[REDACTED]')
  assert.equal(redacted.rawPayload, '[REDACTED]')
  assert.equal(redactEvidence({ credentialMarkerProvided: false }).credentialMarkerProvided, false)
  assert.equal(redacted.status, 'PAID')
  assert.equal(redacted.amountMinor, 1200)
})

test('requires real certificate serial and rotation metadata for external signature evidence', () => {
  assert.deepEqual(certificateMetadataFromEnv({
    FEIGE_PAYMENT_SANDBOX_CERT_SERIAL: 'serial-current',
    FEIGE_PAYMENT_SANDBOX_PREVIOUS_CERT_SERIAL: 'serial-previous',
  }), {
    serial: 'serial-current',
    rotatedAt: null,
    previousSerial: 'serial-previous',
    provided: true,
    rotationProvided: true,
  })
  assert.equal(certificateMetadataFromEnv({
    FEIGE_PAYMENT_SANDBOX_CERT_SERIAL: 'REPLACE_ME_CERT',
  }).provided, false)
})

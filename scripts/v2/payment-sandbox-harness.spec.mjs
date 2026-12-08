import test from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

import {
  classifyCallbackDeliveries,
  certificateMetadataFromEnv,
  orderCallbacks,
  redactEvidence,
  runHarness,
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

async function localHarness(t, responses, options = {}) {
  let calls = 0
  const server = createServer((request, response) => {
    request.resume()
    response.writeHead(200, { 'content-type': 'application/json' })
    response.end(JSON.stringify(responses[Math.min(calls++, responses.length - 1)]))
  })
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve))
  t.after(() => new Promise((resolve) => server.close(resolve)))
  const evidenceDir = await mkdtemp(join(tmpdir(), 'feige-payment-regression-'))
  t.after(() => rm(evidenceDir, { recursive: true, force: true }))
  const result = await runHarness({
    scenario: 'replay',
    baseUrl: `http://127.0.0.1:${server.address().port}`,
    evidenceDir,
    env: {
      FEIGE_PAYMENT_SANDBOX_TOKEN: 'local-test-only',
      FEIGE_PAYMENT_SANDBOX_CALLBACK: JSON.stringify({ id: 'local-test-callback' }),
    },
    ...options,
  })
  return { ...result, fetchCalls: calls }
}

test('replay cannot pass without an observed ledger posting count', async (t) => {
  const result = await localHarness(t, [{ amountMinor: 1200 }])
  assert.equal(result.exitCode, 1)
  assert.equal(result.document.scenarios[0].passed, false)
})

test('replay cannot substitute the expected amount for missing evidence', async (t) => {
  const result = await localHarness(t, [{ ledgerPostings: 1 }])
  assert.equal(result.exitCode, 1)
})

test('replay verifies the ledger count after the duplicate delivery', async (t) => {
  const result = await localHarness(t, [
    { ledgerPostings: 1, amountMinor: 1200 },
    { ledgerPostings: 2, amountMinor: 1200 },
  ])
  assert.equal(result.exitCode, 1)
})

test('one production scenario cannot assert overall production readiness', async (t) => {
  const result = await localHarness(t, [{ ledgerPostings: 1, amountMinor: 1200 }], { environment: 'production' })
  assert.equal(result.exitCode, 0)
  assert.equal(result.document.productionReady, false)
})

test('sending the same callback twice cannot prove out-of-order state transitions', async (t) => {
  const result = await localHarness(t, [{ ledgerPostings: 1, amountMinor: 1200 }], { scenario: 'out-of-order' })
  assert.equal(result.exitCode, 1)
  assert.equal(result.document.scenarios[0].passed, false)
})

test('a failed HTTP scenario cannot claim external verification', async (t) => {
  const result = await localHarness(t, [{ amountMinor: 1200 }])
  assert.ok(result.fetchCalls > 0)
  assert.equal(result.document.scenarios[0].passed, false)
  assert.equal(result.document.scenarios[0].externalVerified, false)
})

test('compensation without any HTTP evidence cannot claim external verification', async (t) => {
  const result = await localHarness(t, [{}], {
    scenario: 'compensation',
    env: {
      FEIGE_PAYMENT_SANDBOX_TOKEN: 'local-test-only',
      FEIGE_PAYMENT_SANDBOX_DURABLE_EVIDENCE: JSON.stringify({ compensation: true, dlq: true }),
    },
  })
  assert.equal(result.fetchCalls, 0)
  assert.deepEqual(result.document.scenarios[0].evidence, [])
  assert.equal(result.document.scenarios[0].passed, false)
  assert.equal(result.document.scenarios[0].externalVerified, false)
})

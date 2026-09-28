import test from 'node:test'
import assert from 'node:assert/strict'

import { aggregateResults, classifyExit, gateDefinitions } from './run-closure-gates.mjs'

test('classifies an external dependency as blocked instead of passed', () => {
  const result = aggregateResults([
    { name: 'strict-config', status: 'PASS' },
    { name: 'wechat-sandbox', status: 'BLOCKED_EXTERNAL', detail: 'missing credential' },
  ])

  assert.equal(result.status, 'BLOCKED_EXTERNAL')
  assert.equal(result.exitCode, 2)
  assert.deepEqual(result.blockers, ['wechat-sandbox'])
})

test('hard failures take precedence over external blockers', () => {
  const result = aggregateResults([
    { name: 'strict-config', status: 'FAIL' },
    { name: 'wechat-sandbox', status: 'BLOCKED_EXTERNAL' },
  ])

  assert.equal(result.status, 'FAIL')
  assert.equal(result.exitCode, 1)
  assert.deepEqual(result.failures, ['strict-config'])
})

test('maps child process status into the closure vocabulary', () => {
  assert.equal(classifyExit(0), 'PASS')
  assert.equal(classifyExit(2), 'BLOCKED_EXTERNAL')
  assert.equal(classifyExit(1), 'FAIL')
  assert.equal(classifyExit(99), 'FAIL')
})

test('passes the configured payment base URL to the payment harness', () => {
  const gates = gateDefinitions({
    strict: true,
    env: { V2_PAYMENT_BASE_URL: 'https://sandbox.example.test' },
  })
  const payment = gates.find((gate) => gate.name === 'payment-sandbox')
  assert.ok(payment)
  const baseUrlIndex = payment.args.indexOf('--base-url')
  assert.ok(baseUrlIndex >= 0)
  assert.equal(payment.args[baseUrlIndex + 1], 'https://sandbox.example.test')
})

test('does not claim production proof from zero exit codes alone', () => {
  const result = aggregateResults([
    { name: 'strict-config', status: 'PASS' },
    { name: 'contract-sync', status: 'PASS' },
    { name: 'payment-sandbox', status: 'PASS', production_proof: false },
    { name: 'product-acceptance', status: 'PASS', production_proof: false },
  ])

  assert.equal(result.status, 'PASS')
  assert.equal(result.verified, true)
  assert.equal(result.production_proof, false)
})

test('fails closed when no closure gates are configured', () => {
  const result = aggregateResults([])

  assert.equal(result.status, 'FAIL')
  assert.equal(result.classification, 'FAILED')
  assert.equal(result.exitCode, 1)
  assert.deepEqual(result.failures, ['no-gates-configured'])
})

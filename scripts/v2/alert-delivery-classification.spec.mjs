import test from 'node:test'
import assert from 'node:assert/strict'

import { classifyAlertDeliveryExit } from './alert-delivery-classification.mjs'

test('local sink assertions never masquerade as external delivery proof', () => {
  assert.equal(classifyAlertDeliveryExit({ assertionsPassed: true, externalVerified: false }), 2)
})

test('failed local routing remains a hard failure', () => {
  assert.equal(classifyAlertDeliveryExit({ assertionsPassed: false, externalVerified: false }), 1)
})

test('only verified external delivery can pass the alert gate', () => {
  assert.equal(classifyAlertDeliveryExit({ assertionsPassed: true, externalVerified: true }), 0)
})

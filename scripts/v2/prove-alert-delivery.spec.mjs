import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

test('local delivery proof runs the Alertmanager image deployed by current Compose', () => {
  const compose = readFileSync(new URL('../../docker-v2/docker-compose.yml', import.meta.url), 'utf8')
  const script = readFileSync(new URL('./prove-alert-delivery.mjs', import.meta.url), 'utf8')
  const deployed = compose.match(/image:\s*(prom\/alertmanager:[^\s]+)/)?.[1]
  const exercised = script.match(/['"](prom\/alertmanager:[^'"\s]+)['"]/)?.[1]
  assert.ok(deployed)
  assert.equal(exercised, deployed)
})

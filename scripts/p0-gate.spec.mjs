import test from 'node:test'
import assert from 'node:assert/strict'

import { DEFAULT_GATES, runGates } from './p0-gate.mjs'

function fakeLogger() {
  const lines = []
  return {
    lines,
    log: (...args) => lines.push(args.join(' ')),
    error: (...args) => lines.push(args.join(' ')),
  }
}

test('P0 gate runs every required check and passes when all checks pass', () => {
  const logger = fakeLogger()
  const calls = []
  const result = runGates({
    logger,
    run: (gate) => {
      calls.push(gate.name)
      return { status: 0, stdout: '', stderr: '' }
    },
  })

  assert.equal(result.exitCode, 0)
  assert.deepEqual(calls, DEFAULT_GATES.map((gate) => gate.name))
  assert.deepEqual(DEFAULT_GATES.at(-1).args.slice(2), ['-pl', 'feige-bootstrap', '-am', '-DskipTests', 'compile'])
  assert.equal(DEFAULT_GATES.at(-1).args[0], '-s')
  assert.match(DEFAULT_GATES.at(-1).cwd, /server-v2(?:[\\/]|$)/)
  for (const gate of DEFAULT_GATES) {
    assert.ok(logger.lines.some((line) => line.includes(gate.name)), `missing output for ${gate.name}`)
  }
})

test('P0 gate fails when route sync exits non-zero and still runs later gates', () => {
  const logger = fakeLogger()
  const calls = []
  const result = runGates({
    logger,
    run: (gate) => {
      calls.push(gate.name)
      return { status: gate.name === 'API route sync' ? 1 : 0, stdout: '', stderr: '' }
    },
  })

  assert.equal(result.exitCode, 1)
  assert.equal(calls.length, DEFAULT_GATES.length)
  assert.ok(logger.lines.some((line) => line.includes('API route sync') && line.includes('FAIL')))
})

test('P0 gate fails when mini-program scan exits non-zero', () => {
  const logger = fakeLogger()
  const result = runGates({
    logger,
    run: (gate) => ({ status: gate.name === 'Mini-program bug scan' ? 2 : 0, stdout: '', stderr: '' }),
  })

  assert.equal(result.exitCode, 1)
  assert.ok(logger.lines.some((line) => line.includes('Mini-program bug scan') && line.includes('FAIL')))
})

test('P0 gate fails when Maven compile exits non-zero', () => {
  const logger = fakeLogger()
  const result = runGates({
    logger,
    run: (gate) => ({ status: gate.name === 'Maven compile' ? 1 : 0, stdout: '', stderr: '' }),
  })

  assert.equal(result.exitCode, 1)
  assert.ok(logger.lines.some((line) => line.includes('Maven compile') && line.includes('FAIL')))
})

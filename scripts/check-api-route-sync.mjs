#!/usr/bin/env node
/**
 * Compatibility entry point for the route-sync gate.
 *
 * V1 route extraction was removed with the V1 application. The authoritative
 * route contract now lives in scripts/v2/check-contract-sync.mjs; keeping this
 * wrapper preserves existing CI and local command invocations without
 * reintroducing a second, stale route scanner.
 */

import { spawnSync } from 'node:child_process'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const contractGate = join(root, 'scripts', 'v2', 'check-contract-sync.mjs')
const args = process.argv.slice(2)

if (args.includes('--selftest') || args.includes('--self-test')) {
  args.splice(0, args.length, '--selftest')
} else {
  args.splice(0, args.length, '--require-backend')
}

const result = spawnSync(process.execPath, [contractGate, ...args], {
  cwd: root,
  stdio: 'inherit',
})

if (result.error) {
  console.error(`[check-api-route-sync] unable to run V2 contract gate: ${result.error.message}`)
  process.exit(2)
}

process.exit(result.status ?? 1)

#!/usr/bin/env node

/**
 * Repeatable P0 release gate.
 *
 * The gate intentionally executes all checks even after one failure so CI output
 * contains the complete failure set in a single run. A non-zero result from any
 * check makes the aggregate result fail.
 */

import { spawnSync } from 'node:child_process'
import { existsSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const scriptDirectory = dirname(fileURLToPath(import.meta.url))
const projectRoot = join(scriptDirectory, '..')
// V2-only repository: the legacy server/ tree is intentionally absent.
const serverRoot = join(projectRoot, 'server-v2')

const node = process.execPath
const maven = process.platform === 'win32' ? 'mvn.cmd' : 'mvn'

/**
 * Commands that constitute the P0 baseline. Keep these paths explicit so a
 * developer can run the same checks locally and CI does not depend on shell
 * aliases or package-manager-specific command resolution.
 */
export const DEFAULT_GATES = [
  {
    name: 'API route sync',
    command: node,
    args: [join(scriptDirectory, 'check-api-route-sync.mjs'), '--strict'],
    cwd: projectRoot,
  },
  {
    name: 'API type check',
    command: node,
    args: [join(scriptDirectory, 'check-api-types.mjs')],
    cwd: projectRoot,
  },
  {
    name: 'Mini-program bug scan',
    command: node,
    args: [join(scriptDirectory, 'check-mini-program-bugs.mjs')],
    cwd: projectRoot,
  },
  {
    name: 'Maven compile',
    command: maven,
    args: ['-s', join(projectRoot, '.mvn-settings-local.xml'), '-pl', 'feige-bootstrap', '-am', '-DskipTests', 'compile'],
    cwd: serverRoot,
  },
]

function executeGate(gate) {
  if (gate.command === node && gate.args[0] && !existsSync(gate.args[0])) {
    return {
      status: 1,
      stdout: '',
      stderr: `Missing gate script: ${gate.args[0]}`,
    }
  }

  // Windows cannot execute a .cmd shim directly with the low-level spawn API
  // in every Node build; invoke it through cmd.exe while preserving arguments.
  const command = process.platform === 'win32' && gate.command.toLowerCase().endsWith('.cmd')
    ? (process.env.ComSpec || 'cmd.exe')
    : gate.command
  const args = command === gate.command
    ? gate.args
    : ['/d', '/s', '/c', [gate.command, ...gate.args].join(' ')]

  const result = spawnSync(command, args, {
    cwd: gate.cwd,
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'pipe'],
    windowsHide: true,
  })

  if (result.error) {
    return {
      status: typeof result.status === 'number' ? result.status : 1,
      stdout: result.stdout ?? '',
      stderr: result.stderr || result.error.message,
    }
  }

  return {
    status: typeof result.status === 'number' ? result.status : 1,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
  }
}

function writeOutput(logger, output) {
  const text = String(output ?? '').trim()
  if (text) logger.log(text)
}

/**
 * Run all P0 checks and return an aggregate result.
 *
 * `run` is injectable to make the orchestration deterministic in unit tests;
 * production callers should use the default executor.
 */
export function runGates({ gates = DEFAULT_GATES, run = executeGate, logger = console } = {}) {
  const results = []

  logger.log(`P0 gate: running ${gates.length} checks`)

  for (const gate of gates) {
    logger.log(`[P0] ${gate.name} ...`)
    let result
    try {
      result = run(gate)
    } catch (error) {
      result = {
        status: 1,
        stdout: '',
        stderr: error instanceof Error ? error.message : String(error),
      }
    }

    const status = typeof result?.status === 'number' ? result.status : 1
    const passed = status === 0
    results.push({ gate, status, passed })
    logger.log(`[P0] ${gate.name}: ${passed ? 'PASS' : 'FAIL'} (exit ${status})`)

    if (!passed) {
      writeOutput(logger, result?.stdout)
      if (result?.stderr) writeOutput(logger, result.stderr)
    }
  }

  const failed = results.filter((result) => !result.passed)
  logger.log(`P0 gate: ${failed.length === 0 ? 'PASS' : `FAIL (${failed.length} failed)`}`)
  return {
    exitCode: failed.length === 0 ? 0 : 1,
    results,
  }
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const result = runGates()
  process.exitCode = result.exitCode
}

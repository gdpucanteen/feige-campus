#!/usr/bin/env node

/**
 * V2 closure gate aggregator.
 *
 * Exit codes are intentionally different from ordinary CI gates:
 *   0 = all requested checks passed
 *   1 = a repository or runtime check failed
 *   2 = an external dependency was not available, so production readiness is blocked
 */
import { existsSync, mkdirSync, writeFileSync } from 'node:fs'
import { spawnSync } from 'node:child_process'
import { join, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..', '..')
const NODE = process.execPath
const POWERSHELL = process.platform === 'win32' ? 'powershell.exe' : 'pwsh'

export function classifyExit(code) {
  if (code === 0) return 'PASS'
  if (code === 2) return 'BLOCKED_EXTERNAL'
  return 'FAIL'
}

export function aggregateResults(results) {
  if (!Array.isArray(results) || results.length === 0) {
    return {
      status: 'FAIL',
      classification: 'FAILED',
      verified: false,
      production_proof: false,
      exitCode: 1,
      failures: ['no-gates-configured'],
      blockers: [],
      results: Array.isArray(results) ? results : [],
    }
  }
  const failures = results.filter((r) => r.status === 'FAIL').map((r) => r.name)
  const blockers = results.filter((r) => r.status === 'BLOCKED_EXTERNAL').map((r) => r.name)
  if (failures.length) return { status: 'FAIL', classification: 'FAILED', verified: false, production_proof: false, exitCode: 1, failures, blockers, results }
  if (blockers.length) return { status: 'BLOCKED_EXTERNAL', classification: 'BLOCKED_EXTERNAL_DEPENDENCY', verified: false, production_proof: false, exitCode: 2, failures, blockers, results }
  const productionProof = results.length > 0 && results.every((result) => result.status === 'PASS' && result.verified === true && result.production_proof === true)
  return {
    status: 'PASS',
    classification: productionProof ? 'VERIFIED' : 'PASS_UNVERIFIED_PRODUCTION',
    verified: true,
    production_proof: productionProof,
    exitCode: 0,
    failures,
    blockers,
    results,
  }
}

function commandExists(command) {
  const probe = process.platform === 'win32' ? 'where.exe' : 'which'
  return spawnSync(probe, [command], { stdio: 'ignore' }).status === 0
}

function run(command, args, cwd = ROOT, env = process.env) {
  const result = spawnSync(command, args, {
    cwd,
    env,
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'pipe'],
    windowsHide: true,
  })
  return {
    code: typeof result.status === 'number' ? result.status : 1,
    output: `${result.stdout || ''}${result.stderr || ''}`.trim(),
  }
}

export function gateDefinitions({ strict, env = process.env, evidenceDir } = {}) {
  const verifyArgs = ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', join(ROOT, 'scripts', 'v2', 'verify-deploy.ps1'), '-Environment', 'production', '-SkipDocker', '-SkipKubectl']
  if (strict) verifyArgs.push('-Strict')
  const paymentArgs = [
    join(ROOT, 'scripts', 'v2', 'payment-sandbox-harness.mjs'),
    '--scenario',
    'all',
    '--environment',
    env.V2_PAYMENT_ENVIRONMENT || 'sandbox',
  ]
  if (env.V2_PAYMENT_BASE_URL) paymentArgs.push('--base-url', env.V2_PAYMENT_BASE_URL)
  const productArgs = [join(ROOT, 'scripts', 'v2', 'product-acceptance.mjs')]
  if (env.V2_BASE_URL) productArgs.push('--base-url', env.V2_BASE_URL)
  if (env.V2_PRODUCT_ACCEPTANCE_FIXTURE) productArgs.push('--fixture', env.V2_PRODUCT_ACCEPTANCE_FIXTURE)
  return [
    { name: 'strict-config', command: POWERSHELL, args: verifyArgs, external: false },
    { name: 'contract-sync', command: NODE, args: [join(ROOT, 'scripts', 'v2', 'check-contract-sync.mjs')], external: false },
    { name: 'metric-emission', command: NODE, args: [join(ROOT, 'scripts', 'v2', 'check-metric-emission.mjs')], external: false },
    { name: 'alert-delivery', command: NODE, args: [join(ROOT, 'scripts', 'v2', 'prove-alert-delivery.mjs')], external: true, requires: 'docker' },
    {
      name: 'payment-sandbox',
      command: NODE,
      args: paymentArgs,
      external: true,
      requiresEnv: 'V2_PAYMENT_BASE_URL',
    },
    { name: 'recovery-drill', command: NODE, args: [join(ROOT, 'scripts', 'v2', 'recovery-drill.mjs')], external: true, requires: 'docker' },
    { name: 'product-acceptance', command: NODE, args: productArgs, external: true, requiresEnv: 'V2_BASE_URL' },
  ]
}

function childEvidenceDirectory(evidenceDir, gateName) {
  return evidenceDir ? join(evidenceDir, gateName) : null
}

function withEvidenceArgs(gate, evidenceDir) {
  if (!evidenceDir || gate.command !== NODE) return gate.args
  if (gate.name !== 'payment-sandbox' && gate.name !== 'product-acceptance') return gate.args
  return [...gate.args, '--evidence-dir', evidenceDir]
}

export function runGates({ gates, logger = console, env = process.env, evidenceDir } = {}) {
  const configuredGates = gates || gateDefinitions({ strict: true, env, evidenceDir })
  const results = []
  for (const gate of configuredGates) {
    const childEvidence = childEvidenceDirectory(evidenceDir, gate.name)
    const scriptPath = gate.command === NODE ? gate.args.find((arg) => arg.endsWith('.mjs')) : undefined
    if (scriptPath && !existsSync(scriptPath)) {
      results.push({ name: gate.name, status: 'FAIL', evidenceDir: childEvidence, detail: `missing script: ${scriptPath}` })
      continue
    }
    if (gate.requires && !commandExists(gate.requires)) {
      results.push({ name: gate.name, status: 'BLOCKED_EXTERNAL', evidenceDir: childEvidence, detail: `missing command: ${gate.requires}` })
      continue
    }
    if (gate.requiresEnv && !env[gate.requiresEnv]) {
      results.push({ name: gate.name, status: 'BLOCKED_EXTERNAL', evidenceDir: childEvidence, detail: `missing environment: ${gate.requiresEnv}` })
      continue
    }
    const childEnv = {
      ...process.env,
      ...env,
      ...(childEvidence && gate.name === 'alert-delivery' ? { V2_ALERT_EVIDENCE_DIR: childEvidence } : {}),
      ...(childEvidence && gate.name === 'recovery-drill' ? { V2_RECOVERY_EVIDENCE_DIR: childEvidence } : {}),
      ...(childEvidence && gate.name === 'product-acceptance' ? { V2_EVIDENCE_DIR: childEvidence } : {}),
    }
    const result = run(gate.command, withEvidenceArgs(gate, childEvidence), ROOT, childEnv)
    results.push({ name: gate.name, status: classifyExit(result.code), exitCode: result.code, evidenceDir: childEvidence, detail: result.output.slice(-4000) })
    logger.log(`[V2 closure] ${gate.name}: ${results.at(-1).status}`)
  }
  return aggregateResults(results)
}

function main() {
  const json = process.argv.includes('--json')
  const explicitEvidenceArg = process.argv.findIndex((arg) => arg.startsWith('--evidence-dir='))
  const explicitEvidence = explicitEvidenceArg >= 0
    ? process.argv[explicitEvidenceArg].slice('--evidence-dir='.length)
    : process.argv.includes('--evidence-dir')
      ? process.argv[process.argv.indexOf('--evidence-dir') + 1]
      : null
  const evidenceDir = explicitEvidence || process.env.V2_EVIDENCE_DIR || join(ROOT, 'audit-evidence', 'closure', new Date().toISOString().replaceAll(':', '').replaceAll('.', ''))
  mkdirSync(evidenceDir, { recursive: true })
  const result = runGates({ logger: json ? { log() {} } : console, evidenceDir })
  const output = { generatedAt: new Date().toISOString(), repository: 'feige-campus-v2', evidenceDir, ...result }
  writeFileSync(join(evidenceDir, 'closure-summary.json'), JSON.stringify(output, null, 2) + '\n', 'utf8')
  if (json) process.stdout.write(JSON.stringify(output) + '\n')
  else console.log(`V2 closure: ${result.status}; evidence=${evidenceDir}`)
  process.exitCode = result.exitCode
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) main()

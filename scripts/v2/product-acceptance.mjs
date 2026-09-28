#!/usr/bin/env node

import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join, dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

/** Cases requiring a real WeChat device/developer-tool run. */
export const manualDeviceCases = [
  'WeChat developer tools: login, student verification, content publish, media upload, private messages, payment, refund, notifications, weak-network retry',
  'iOS WeChat: foreground/background recovery, repeated taps, payment callback waiting, WebSocket reconnect',
  'Android WeChat: low-end memory pressure, image upload, weak-network retry, notification compensation',
  'WeChat version matrix: supported minimum and latest iOS/Android versions',
  'Admin permission matrix: platform admin, school admin, reviewer, finance, operations',
  'Repeated taps and idempotency: order, refund, withdrawal, publish, review actions each submitted twice',
  'Timezone/language matrix: simplified Chinese, traditional Chinese, English, cross-day order and notification display',
  'Background recovery and offline mode: read state, multi-device sync, message compensation, order status recovery',
]

const REQUIREMENTS = {
  search: ['tokenization', 'typoCorrection', 'noResultRecommendation', 'degradedWhenEsDown'],
  messaging: ['blockedUserRejected', 'frequencyLimited', 'readSync', 'retryCompensation'],
  tenant: ['platformCrossSchool', 'schoolAdminCrossSchoolDenied', 'auditorWriteDenied'],
  verification: ['evidenceEncrypted', 'minimalVisible', 'revokeAndExpiry', 'auditTrail'],
}

export function evaluateAcceptance(fixture) {
  const failures = []
  for (const [section, keys] of Object.entries(REQUIREMENTS)) {
    for (const key of keys) {
      if (fixture?.[section]?.[key] !== true) failures.push(`${section}.${key}`)
    }
  }
  return { status: failures.length ? 'FAIL' : 'PASS', failures, manual: manualDeviceCases.slice(), generatedAt: new Date().toISOString() }
}

/**
 * Automatic checks are only a precondition. A product run is verified when
 * its fixture carries authenticated real-device provenance and a separate
 * attestation token. Production proof additionally requires a production
 * provenance declaration; a staging run must never be promoted implicitly.
 */
export function classifyAcceptance(automaticResult, { fixture = {}, env = process.env } = {}) {
  const base = {
    ...automaticResult,
    verified: false,
    production_proof: false,
    productionReady: false,
  }
  if (automaticResult.status !== 'PASS') return { ...base, status: 'FAIL' }
  const provenance = fixture?.provenance || {}
  const attestation = typeof env.V2_PRODUCT_ACCEPTANCE_ATTESTATION === 'string'
    && env.V2_PRODUCT_ACCEPTANCE_ATTESTATION.trim().length > 0
  const verified = provenance.authenticated === true
    && provenance.realDevice === true
    && ['staging', 'production'].includes(provenance.environment)
    && attestation
  const productionProof = verified
    && provenance.environment === 'production'
    && provenance.productionProof === true
  return {
    ...base,
    status: verified ? 'VERIFIED' : 'BLOCKED_EXTERNAL',
    verified,
    production_proof: productionProof,
    productionReady: productionProof,
    blockers: verified ? [] : ['authenticated real-device provenance and out-of-band attestation are required'],
  }
}

function blockedResult(reason) {
  return { status: 'BLOCKED_EXTERNAL', failures: [], blockers: [reason], manual: manualDeviceCases.slice(), generatedAt: new Date().toISOString() }
}

function evidenceDir(env = process.env) {
  return resolve(env.V2_EVIDENCE_DIR || join(dirname(fileURLToPath(import.meta.url)), '..', '..', 'audit-evidence', 'product-acceptance'))
}

function writeEvidence(result, env = process.env) {
  const directory = evidenceDir(env)
  mkdirSync(directory, { recursive: true })
  const document = { schemaVersion: 'product-acceptance-evidence.v1', ...result }
  writeFileSync(join(directory, 'acceptance-summary.json'), `${JSON.stringify(document, null, 2)}\n`, 'utf8')
  const timestamp = document.generatedAt.replace(/[-:.TZ]/g, '').slice(0, 14)
  writeFileSync(join(directory, `manifest-${timestamp}.json`), `${JSON.stringify(document, null, 2)}\n`, 'utf8')
  return { directory, document }
}

export function parseFixtureArgument(argv = process.argv.slice(2)) {
  const index = argv.findIndex((arg) => arg === '--fixture' || arg.startsWith('--fixture='))
  if (index < 0) return null
  return argv[index].startsWith('--fixture=') ? argv[index].slice('--fixture='.length) : argv[index + 1] || null
}

export function main(argv = process.argv.slice(2), env = process.env) {
  const fixtureFile = parseFixtureArgument(argv)
  const baseUrl = env.V2_BASE_URL || argv.find((arg) => arg.startsWith('--base-url='))?.slice('--base-url='.length)
  let result
  if (fixtureFile) {
    if (!existsSync(fixtureFile)) {
      result = { status: 'FAIL', failures: [`fixture:${fixtureFile}`], manual: manualDeviceCases.slice(), generatedAt: new Date().toISOString() }
    } else {
      try {
        const fixture = JSON.parse(readFileSync(fixtureFile, 'utf8'))
        result = classifyAcceptance(evaluateAcceptance(fixture), { fixture, env })
      } catch (error) {
        result = { status: 'FAIL', failures: [`fixture:${fixtureFile}:${error.message}`], manual: manualDeviceCases.slice(), generatedAt: new Date().toISOString() }
      }
    }
  } else if (!baseUrl) {
    result = blockedResult('V2_BASE_URL/--base-url was not provided; real device and staging API acceptance is not connected')
  } else {
    result = blockedResult(`Base URL ${baseUrl} is present, but the authenticated acceptance fixture is missing`)
  }
  const saved = writeEvidence(result, env)
  process.stdout.write(`${JSON.stringify(saved.document)}\n`)
  return ['PASS', 'VERIFIED'].includes(result.status) ? 0 : result.status === 'BLOCKED_EXTERNAL' ? 2 : 1
}

if (process.argv[1] && resolve(fileURLToPath(import.meta.url)) === resolve(process.argv[1])) process.exitCode = main()

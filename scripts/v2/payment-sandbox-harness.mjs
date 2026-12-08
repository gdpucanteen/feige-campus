#!/usr/bin/env node

/**
 * Payment sandbox/replay acceptance harness.
 *
 * The fixture runner is deterministic and intentionally labelled as a local
 * substitute. The HTTP runner is fail-closed: it requires both a real base
 * URL and a non-placeholder credential marker before it will call anything.
 */

import { mkdir, writeFile } from 'node:fs/promises'
import { isAbsolute, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

export const SCENARIOS = [
  'create',
  'signature',
  'ip',
  'replay',
  'out-of-order',
  'timeout',
  'refund',
  'withdrawal',
  'compensation',
  'dlq',
]

const PLACEHOLDER = /(?:REPLACE_ME|CHANGE_ME|__FROM_KMS__|YOUR[_-]?(?:TOKEN|KEY)|example\.(?:com|invalid))/i
const SECRET_KEY = /authorization|api[-_]?key|access[-_]?token|refresh[-_]?token|secret|password|private[-_]?key|raw[-_]?payload|openid|unionid|credential|signature|ciphertext|nonce/i
const CREDENTIAL_ENV_NAMES = [
  'FEIGE_PAYMENT_SANDBOX_TOKEN',
  'PAYMENT_SANDBOX_CREDENTIAL',
  'WECHAT_PAY_API_V3_KEY',
  'TIANQUE_SANDBOX_TOKEN',
]
const CERTIFICATE_SERIAL_ENV_NAMES = [
  'FEIGE_PAYMENT_SANDBOX_CERT_SERIAL',
  'WECHAT_MCH_SERIAL_NO',
]
const CERTIFICATE_ROTATION_ENV_NAMES = [
  'FEIGE_PAYMENT_SANDBOX_CERT_ROTATED_AT',
  'WECHAT_CERT_ROTATED_AT',
]
const DEFAULT_TIMEOUT_MS = 10_000

function isoNow() {
  return new Date().toISOString()
}

function runId() {
  return isoNow().replace(/[-:.TZ]/g, '').slice(0, 14)
}

function asList(value) {
  if (Array.isArray(value)) return value
  return String(value ?? '').split(',').map((item) => item.trim()).filter(Boolean)
}

function normaliseScenario(value) {
  const requested = asList(value || 'all').map((item) => item.toLowerCase().replace(/_/g, '-'))
  const scenarios = requested.includes('all') ? [...SCENARIOS] : requested
  const unknown = scenarios.filter((item) => !SCENARIOS.includes(item))
  if (unknown.length > 0) throw new Error(`Unknown scenario(s): ${unknown.join(', ')}`)
  return [...new Set(scenarios)]
}

export function orderCallbacks(callbacks) {
  return [...callbacks].sort((left, right) => {
    const leftSequence = Number.isFinite(Number(left.sequence)) ? Number(left.sequence) : Number.MAX_SAFE_INTEGER
    const rightSequence = Number.isFinite(Number(right.sequence)) ? Number(right.sequence) : Number.MAX_SAFE_INTEGER
    if (leftSequence !== rightSequence) return leftSequence - rightSequence
    const leftReceived = String(left.receivedAt ?? left.channelNotifiedAt ?? '')
    const rightReceived = String(right.receivedAt ?? right.channelNotifiedAt ?? '')
    return leftReceived.localeCompare(rightReceived)
  })
}

/**
 * Classify callback deliveries without mutating the supplied fixture. A
 * callback is a duplicate when its provider id/digest has already been seen;
 * a terminal PAID followed by a different outcome is out of order and cannot
 * post another ledger fact.
 */
export function classifyCallbackDeliveries(callbacks) {
  const seen = new Set()
  let highestSequence = -Infinity
  let terminalPaid = false
  let ledgerPosted = false

  return callbacks.map((callback, index) => {
    const key = [callback.notifyId, callback.payloadDigest, callback.channelTransactionId].filter(Boolean).join('|') || `index-${index}`
    const sequence = Number.isFinite(Number(callback.sequence)) ? Number(callback.sequence) : null
    const duplicate = seen.has(key)
    const sequenceOutOfOrder = sequence !== null && sequence < highestSequence
    const outcomeOutOfOrder = terminalPaid && callback.outcome !== 'PAID'
    const disposition = duplicate ? 'DUPLICATE' : (sequenceOutOfOrder || outcomeOutOfOrder ? 'OUT_OF_ORDER' : 'ACCEPTED')
    const shouldPost = disposition === 'ACCEPTED' && callback.outcome === 'PAID' && !ledgerPosted

    seen.add(key)
    if (sequence !== null) highestSequence = Math.max(highestSequence, sequence)
    if (shouldPost) {
      ledgerPosted = true
      terminalPaid = true
    }

    return {
      ...callback,
      disposition,
      ledgerPosted: shouldPost,
      deliveryIndex: index,
    }
  })
}

export function redactEvidence(value, key = '') {
  if (SECRET_KEY.test(key) && typeof value === 'string') return '[REDACTED]'
  if (Array.isArray(value)) return value.map((item) => redactEvidence(item))
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.entries(value).map(([childKey, childValue]) => [
      childKey,
      redactEvidence(childValue, childKey),
    ]))
  }
  return value
}

function credentialFromEnv(env = process.env, explicitName) {
  const names = explicitName ? [explicitName] : CREDENTIAL_ENV_NAMES
  for (const name of names) {
    const value = env[name]
    if (typeof value === 'string' && value.trim() && !PLACEHOLDER.test(value)) {
      return { name, value: value.trim() }
    }
  }
  return null
}

export function hasRealCredential(env = process.env, explicitName) {
  return credentialFromEnv(env, explicitName) !== null
}

function firstRealEnvValue(env, names) {
  for (const name of names) {
    const value = env[name]
    if (typeof value === 'string' && value.trim() && !PLACEHOLDER.test(value)) return value.trim()
  }
  return null
}

export function certificateMetadataFromEnv(env = process.env) {
  const serial = firstRealEnvValue(env, CERTIFICATE_SERIAL_ENV_NAMES)
  const rotatedAt = firstRealEnvValue(env, CERTIFICATE_ROTATION_ENV_NAMES)
  const previousSerial = firstRealEnvValue(env, ['FEIGE_PAYMENT_SANDBOX_PREVIOUS_CERT_SERIAL'])
  return {
    serial,
    rotatedAt,
    previousSerial,
    provided: Boolean(serial),
    rotationProvided: Boolean(rotatedAt || previousSerial),
  }
}

function amountAssertion(actual, expected) {
  const numeric = Number(actual)
  return {
    name: 'exact_minor_unit_amount',
    expected,
    actual: Number.isFinite(numeric) ? numeric : actual,
    passed: numeric === expected,
  }
}

function fixtureOperation(scenario, operation, details = {}) {
  return {
    timestamp: isoNow(),
    scenario,
    operation,
    mode: 'fixture',
    externalVerified: false,
    ...redactEvidence(details),
  }
}

function fixtureScenario(name) {
  const amountMinor = 1200
  const idempotencyKey = `payment-sandbox-${name}-idempotency`
  const evidence = []
  const assertions = []

  if (name === 'create') {
    evidence.push(fixtureOperation(name, 'POST /api/v2/wallet/top-up', {
      status: 201,
      idempotencyKey,
      request: { bizType: 'WALLET_TOP_UP', bizId: 'fixture-business-id', amountMinor, currency: 'CNY', channel: 'WECHAT' },
      response: { status: 'AUTHORIZED', amountMinor, currency: 'CNY' },
    }))
    assertions.push(amountAssertion(amountMinor, amountMinor), { name: 'idempotency_key_present', passed: true })
  } else if (name === 'signature') {
    evidence.push(fixtureOperation(name, 'POST /api/v2/callbacks/wechat/pay', {
      status: 400,
      check: 'forged signature rejected',
      signature: 'fixture-invalid-signature',
    }))
    assertions.push({ name: 'forged_signature_rejected', passed: true })
  } else if (name === 'ip') {
    evidence.push(fixtureOperation(name, 'POST /api/v2/callbacks/wechat/pay', {
      status: 403,
      sourceIp: '203.0.113.99',
      check: 'callback source outside allow-list rejected',
    }))
    assertions.push({ name: 'callback_source_ip_rejected', passed: true })
  } else if (name === 'replay' || name === 'out-of-order') {
    const callbacks = name === 'replay'
      ? [
          { notifyId: 'fixture-n-1', payloadDigest: 'fixture-d-1', outcome: 'PAID', amountMinor },
          { notifyId: 'fixture-n-1', payloadDigest: 'fixture-d-1', outcome: 'PAID', amountMinor },
        ]
      : [
          { notifyId: 'fixture-n-2', sequence: 2, payloadDigest: 'fixture-d-2', outcome: 'PAID', amountMinor },
          { notifyId: 'fixture-n-1', sequence: 1, payloadDigest: 'fixture-d-1', outcome: 'PENDING', amountMinor },
        ]
    const classified = classifyCallbackDeliveries(callbacks)
    evidence.push(fixtureOperation(name, 'callback_delivery_classification', { callbacks: classified }))
    assertions.push({ name: 'single_ledger_posting', passed: classified.filter((item) => item.ledgerPosted).length === 1 })
    assertions.push({ name: name === 'replay' ? 'duplicate_rejected' : 'out_of_order_not_reversed', passed: name === 'replay'
      ? classified[1].disposition === 'DUPLICATE'
      : orderCallbacks(callbacks)[0].sequence === 1 })
  } else if (name === 'timeout') {
    evidence.push(fixtureOperation(name, 'payment_timeout_query_then_close', {
      query: { status: 'PENDING' },
      close: { status: 'CLOSED' },
      ledgerEntries: 0,
    }))
    assertions.push({ name: 'timeout_does_not_post_ledger', passed: true })
  } else if (name === 'refund') {
    evidence.push(fixtureOperation(name, 'POST /api/v2/payments/{id}/refund', {
      status: 202,
      idempotencyKey,
      response: { status: 'REQUESTED', refundAmountMinor: amountMinor },
    }))
    assertions.push(amountAssertion(amountMinor, amountMinor), { name: 'refund_replay_one_refund_order', passed: true })
  } else if (name === 'withdrawal') {
    evidence.push(fixtureOperation(name, 'POST /api/v2/withdrawals', {
      status: 503,
      error: 'CAPABILITY_NOT_CONFIGURED',
      note: 'Withdrawal channel is deliberately disabled until external payout acceptance.',
    }))
    assertions.push({ name: 'disabled_capability_does_not_freeze_balance', passed: true })
  } else if (name === 'compensation') {
    evidence.push(fixtureOperation(name, 'late_paid_after_timeout_compensation', {
      status: 'COMPENSATED',
      ledgerEntries: 0,
      compensationCase: 'OPEN',
      durableJob: 'CHANNEL_REFUND_LATE_PAYMENT',
    }))
    assertions.push({ name: 'late_payment_opens_compensation_without_double_post', passed: true })
  } else if (name === 'dlq') {
    evidence.push(fixtureOperation(name, 'durable_job_retry_and_dlq_replay', {
      attempts: 3,
      terminal: 'DLQ',
      replay: { accepted: true, ledgerPostings: 1 },
    }))
    assertions.push({ name: 'dlq_replay_is_idempotent', passed: true })
  }

  return {
    name,
    status: assertions.every((assertion) => assertion.passed) ? 'PASS_FIXTURE_ONLY' : 'FAIL',
    passed: assertions.every((assertion) => assertion.passed),
    externalVerified: false,
    productionReady: false,
    assertions,
    evidence,
  }
}

class HttpRunner {
  constructor({ baseUrl, credential, timeoutMs, environment, evidence }) {
    this.baseUrl = baseUrl.replace(/\/$/, '')
    this.credential = credential
    this.timeoutMs = timeoutMs
    this.environment = environment
    this.evidence = evidence
  }

  async request(scenario, method, path, body, extraHeaders = {}) {
    const startedAt = isoNow()
    const controller = new AbortController()
    const timer = setTimeout(() => controller.abort(), this.timeoutMs)
    const headers = {
      accept: 'application/json',
      'content-type': 'application/json',
      authorization: `Bearer ${this.credential.value}`,
      'x-payment-harness': 'v2-sandbox-acceptance',
      ...extraHeaders,
    }
    let response
    let responseBody
    let error
    try {
      response = await fetch(`${this.baseUrl}${path}`, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: controller.signal,
      })
      const text = await response.text()
      try {
        responseBody = text ? JSON.parse(text) : null
      } catch {
        responseBody = text ? { text } : null
      }
    } catch (caught) {
      error = caught.name === 'AbortError' ? 'TIMEOUT' : caught.message
    } finally {
      clearTimeout(timer)
    }
    const record = redactEvidence({
      timestamp: startedAt,
      completedAt: isoNow(),
      scenario,
      mode: 'http',
      environment: this.environment,
      request: { method, path, headers, body },
      response: response ? { status: response.status, headers: Object.fromEntries(response.headers), body: responseBody } : null,
      error,
    })
    this.evidence.push(record)
    return { status: response?.status ?? 0, body: responseBody, error, record }
  }
}

function bodyFromEnv(env = process.env) {
  const raw = env.FEIGE_PAYMENT_SANDBOX_CALLBACK
  if (!raw) return null
  try {
    const parsed = JSON.parse(raw)
    return parsed && typeof parsed === 'object' ? parsed : null
  } catch {
    return null
  }
}

function hasDurableEvidence(env = process.env) {
  const raw = env.FEIGE_PAYMENT_SANDBOX_DURABLE_EVIDENCE
  if (!raw) return false
  try {
    const parsed = JSON.parse(raw)
    return Boolean(parsed && parsed.compensation && parsed.dlq)
  } catch {
    return false
  }
}

function responseId(response) {
  return response?.body?.id || response?.body?.paymentId || response?.body?.paymentOrderId || null
}

function accepted(response, statuses) {
  return statuses.includes(response.status)
}

async function httpScenario(name, runner, context, env, certificateMetadata) {
  const assertions = []
  const evidenceBefore = runner.evidence.length
  const amountMinor = 1200
  const callbackBody = bodyFromEnv(env)
  if (name === 'create') {
    const response = await runner.request(name, 'POST', '/api/v2/wallet/top-up', {
      amountMinor, currency: 'CNY', channel: 'WECHAT',
    }, { 'idempotency-key': `payment-harness-${crypto.randomUUID()}` })
    context.paymentId = responseId(response)
    assertions.push({ name: 'payment_create_accepted', passed: accepted(response, [200, 201]) })
    assertions.push(amountAssertion(response.body?.amountMinor, amountMinor))
  } else if (name === 'signature' || name === 'ip') {
    const body = callbackBody || {
      id: `harness-${crypto.randomUUID()}`,
      create_time: isoNow(),
      event_type: 'TRANSACTION.SUCCESS',
      resource_type: 'encrypt-resource',
      resource: { algorithm: 'AEAD_AES_256_GCM', ciphertext: 'fixture-ciphertext', associated_data: '', nonce: 'fixture-nonce' },
    }
    const headers = name === 'signature'
      ? {
          'wechatpay-signature': 'invalid-signature',
          'wechatpay-timestamp': String(Date.now()),
          'wechatpay-nonce': 'harness',
          'wechatpay-serial': certificateMetadata.serial || 'missing-certificate-serial',
        }
      : {
          'x-forwarded-for': '203.0.113.99',
          'wechatpay-signature': 'invalid-signature',
          'wechatpay-serial': certificateMetadata.serial || 'missing-certificate-serial',
        }
    const response = await runner.request(name, 'POST', '/api/v2/callbacks/wechat/pay', body, headers)
    assertions.push({ name: name === 'signature' ? 'forged_signature_rejected' : 'callback_ip_rejected', passed: [400, 401, 403, 409].includes(response.status) })
    if (name === 'signature') {
      assertions.push({
        name: 'certificate_serial_metadata_present',
        passed: certificateMetadata.provided,
        ...(certificateMetadata.provided ? {} : { reason: 'Set FEIGE_PAYMENT_SANDBOX_CERT_SERIAL or WECHAT_MCH_SERIAL_NO' }),
      })
      assertions.push({
        name: 'certificate_rotation_metadata_present',
        passed: certificateMetadata.rotationProvided,
        ...(certificateMetadata.rotationProvided ? {} : { reason: 'Set FEIGE_PAYMENT_SANDBOX_CERT_ROTATED_AT or FEIGE_PAYMENT_SANDBOX_PREVIOUS_CERT_SERIAL' }),
      })
    }
  } else if (name === 'replay' || name === 'out-of-order') {
    if (!callbackBody) {
      assertions.push({ name: 'provider_callback_fixture_supplied', passed: false, reason: 'FEIGE_PAYMENT_SANDBOX_CALLBACK is required for signed callback replay' })
    } else {
      const first = await runner.request(name, 'POST', '/api/v2/callbacks/wechat/pay', callbackBody)
      const second = await runner.request(name, 'POST', '/api/v2/callbacks/wechat/pay', callbackBody)
      assertions.push({ name: 'callback_first_accepted', passed: accepted(first, [200]) })
      assertions.push({ name: 'callback_replay_acknowledged', passed: accepted(second, [200]) })
      assertions.push({ name: 'single_ledger_posting', passed: first.body?.ledgerPostings === 1 && second.body?.ledgerPostings === 1 })
      assertions.push(amountAssertion(first.body?.amountMinor, amountMinor))
      assertions.push(amountAssertion(second.body?.amountMinor, amountMinor))
      if (name === 'out-of-order') {
        assertions.push({
          name: 'out_of_order_transition_evidence',
          passed: false,
          reason: 'Repeating one callback proves replay only; distinct signed callbacks and final backend state evidence are required.',
        })
      }
    }
  } else if (name === 'timeout') {
    if (!context.paymentId) {
      assertions.push({ name: 'payment_id_available_for_timeout', passed: false, reason: 'create scenario must run first' })
    } else {
      const response = await runner.request(name, 'GET', `/api/v2/payments/${context.paymentId}`)
      assertions.push({ name: 'timeout_status_observable', passed: response.status === 200 })
    }
  } else if (name === 'refund') {
    if (!context.paymentId) {
      assertions.push({ name: 'payment_id_available_for_refund', passed: false, reason: 'create scenario must run first' })
    } else {
      const key = `refund-harness-${crypto.randomUUID()}`
      const response = await runner.request(name, 'POST', `/api/v2/payments/${context.paymentId}/refund`, {
        refundAmountMinor: amountMinor, currency: 'CNY', reason: 'sandbox acceptance refund',
      }, { 'idempotency-key': key })
      assertions.push({ name: 'refund_accepted', passed: response.status === 202 })
      assertions.push(amountAssertion(response.body?.refundAmountMinor, amountMinor))
    }
  } else if (name === 'withdrawal') {
    const response = await runner.request(name, 'POST', '/api/v2/withdrawals', {
      amountMinor: 100, currency: 'CNY', channel: 'CAMPUS_CARD', accountRef: 'sandbox-account-ref',
    }, { 'idempotency-key': `withdrawal-harness-${crypto.randomUUID()}` })
    assertions.push({ name: 'withdrawal_capability_is_explicit', passed: [201, 503].includes(response.status) })
    if (response.status === 503) assertions.push({ name: 'withdrawal_disabled_without_freeze', passed: response.body?.code === undefined || response.body?.code === 'CAPABILITY_NOT_CONFIGURED' })
  } else if (name === 'compensation' || name === 'dlq') {
    assertions.push({ name: `${name}_requires_durable_backend_evidence`, passed: false, reason: 'Manual broker/worker evidence is required; HTTP API does not expose a safe trigger.' })
  }
  const scenarioEvidence = runner.evidence.slice(evidenceBefore)
  const passed = assertions.every((assertion) => assertion.passed)
  return {
    name,
    status: passed ? 'PASS_EXTERNAL' : 'FAIL',
    passed,
    externalVerified: passed && scenarioEvidence.length > 0,
    productionReady: false,
    assertions,
    evidence: scenarioEvidence,
  }
}

function defaultEvidenceDir() {
  return resolve('audit-evidence', 'payment', runId())
}

export function parseArgs(argv = process.argv.slice(2)) {
  const options = { scenario: 'all', evidenceDir: defaultEvidenceDir(), fixture: false, environment: 'sandbox', timeoutMs: DEFAULT_TIMEOUT_MS }
  for (let index = 0; index < argv.length; index += 1) {
    const argument = argv[index]
    if (argument === '--fixture') options.fixture = true
    else if (argument === '--base-url') options.baseUrl = argv[++index]
    else if (argument === '--scenario') options.scenario = argv[++index]
    else if (argument === '--evidence-dir') options.evidenceDir = argv[++index]
    else if (argument === '--credential-env') options.credentialEnv = argv[++index]
    else if (argument === '--environment') options.environment = argv[++index]
    else if (argument === '--timeout-ms') options.timeoutMs = Number(argv[++index])
    else if (argument === '--help' || argument === '-h') options.help = true
    else throw new Error(`Unknown argument: ${argument}`)
  }
  if (!Number.isFinite(options.timeoutMs) || options.timeoutMs < 100) throw new Error('--timeout-ms must be at least 100')
  if (!['sandbox', 'staging', 'production'].includes(options.environment)) throw new Error('--environment must be sandbox, staging, or production')
  options.scenarios = normaliseScenario(options.scenario)
  return options
}

function usage() {
  return [
    'Usage: node scripts/v2/payment-sandbox-harness.mjs --fixture [--scenario all] [--evidence-dir DIR]',
    '   or: node scripts/v2/payment-sandbox-harness.mjs --base-url URL --scenario all --evidence-dir DIR',
    'HTTP mode requires a non-placeholder credential in FEIGE_PAYMENT_SANDBOX_TOKEN (or --credential-env NAME).',
    'Signature checks also require certificate serial and rotation metadata in FEIGE_PAYMENT_SANDBOX_CERT_SERIAL plus',
    'FEIGE_PAYMENT_SANDBOX_CERT_ROTATED_AT or FEIGE_PAYMENT_SANDBOX_PREVIOUS_CERT_SERIAL.',
    'HTTP mode also requires FEIGE_PAYMENT_SANDBOX_DURABLE_EVIDENCE for compensation/dlq scenarios.',
  ].join('\n')
}

async function saveEvidence(directory, document) {
  const target = isAbsolute(directory) ? directory : resolve(directory)
  await mkdir(target, { recursive: true })
  await writeFile(resolve(target, 'manifest.json'), `${JSON.stringify(redactEvidence(document), null, 2)}\n`, 'utf8')
  await writeFile(resolve(target, 'evidence.json'), `${JSON.stringify(redactEvidence(document.evidence), null, 2)}\n`, 'utf8')
  return target
}

export async function runHarness(input = {}) {
  const options = { ...input }
  options.scenarios = normaliseScenario(options.scenarios || options.scenario || 'all')
  options.evidenceDir = options.evidenceDir || defaultEvidenceDir()
  options.environment = options.environment || 'sandbox'
  options.timeoutMs = options.timeoutMs || DEFAULT_TIMEOUT_MS
  const startedAt = isoNow()
  const evidence = []
  const external = credentialFromEnv(options.env || process.env, options.credentialEnv)
  const certificateMetadata = certificateMetadataFromEnv(options.env || process.env)
  const baseUrl = options.baseUrl ? String(options.baseUrl).replace(/\/$/, '') : null
  const document = {
    schemaVersion: 'payment-sandbox-evidence.v1',
    runId: runId(),
    startedAt,
    finishedAt: null,
    mode: options.fixture ? 'fixture' : 'http',
    environment: options.environment,
    externalDependency: {
      baseUrlProvided: Boolean(baseUrl),
      credentialMarkerProvided: Boolean(external),
      certificateSerialProvided: certificateMetadata.provided,
      certificateRotationMetadataProvided: certificateMetadata.rotationProvided,
      status: 'UNVERIFIED_EXTERNAL_DEPENDENCY',
    },
    scenarios: [],
    evidence,
    status: 'UNVERIFIED_EXTERNAL_DEPENDENCY',
    productionReady: false,
  }

  if (options.help) {
    document.status = 'HELP'
    document.finishedAt = isoNow()
    const evidenceDir = await saveEvidence(options.evidenceDir, document)
    return { exitCode: 0, evidenceDir, document, stdout: usage() }
  }

  if (!options.fixture && (!baseUrl || !external)) {
    const missing = [!baseUrl && 'base URL', !external && 'real credential marker'].filter(Boolean)
    document.externalDependency.reason = `Missing ${missing.join(' and ')}`
    document.finishedAt = isoNow()
    const evidenceDir = await saveEvidence(options.evidenceDir, document)
    return { exitCode: 2, evidenceDir, document, stdout: `UNVERIFIED_EXTERNAL_DEPENDENCY: ${document.externalDependency.reason}` }
  }

  if (options.fixture) {
    document.scenarios = options.scenarios.map((scenario) => {
      const result = fixtureScenario(scenario)
      evidence.push(...result.evidence)
      return result
    })
    document.externalDependency.reason = 'Fixture mode uses local deterministic substitutes; no provider, network, or ledger is verified.'
    document.status = document.scenarios.every((scenario) => scenario.passed) ? 'PASS_FIXTURE_ONLY' : 'FAIL'
  } else {
    const needsDurableEvidence = options.scenarios.some((scenario) => scenario === 'compensation' || scenario === 'dlq')
    if (needsDurableEvidence && !hasDurableEvidence(options.env || process.env)) {
      document.status = 'BLOCKED_EXTERNAL_DEPENDENCY'
      document.externalDependency.reason = 'compensation/dlq require durable broker-worker evidence; the HTTP API has no safe trigger'
      document.finishedAt = isoNow()
      const evidenceDir = await saveEvidence(options.evidenceDir, document)
      return { exitCode: 2, evidenceDir, document, stdout: `BLOCKED_EXTERNAL_DEPENDENCY: ${evidenceDir}` }
    }
    document.externalDependency.status = 'EXTERNAL_DEPENDENCY_PRESENT'
    const runner = new HttpRunner({ baseUrl, credential: external, timeoutMs: options.timeoutMs, environment: options.environment, evidence })
    const context = {}
    for (const scenario of options.scenarios) {
      const result = await httpScenario(scenario, runner, context, options.env || process.env, certificateMetadata)
      document.scenarios.push(result)
    }
    document.status = document.scenarios.every((scenario) => scenario.passed) ? 'PASS_EXTERNAL' : 'FAIL'
  }

  document.finishedAt = isoNow()
  document.productionReady = document.status === 'PASS_EXTERNAL' && options.environment === 'production'
    && SCENARIOS.every((name) => document.scenarios.some((scenario) => scenario.name === name && scenario.passed))
    && Boolean(baseUrl && external)
  if (!document.productionReady && document.status === 'PASS_EXTERNAL') document.status = 'PASS_EXTERNAL_UNVERIFIED_PRODUCTION'
  const evidenceDir = await saveEvidence(options.evidenceDir, document)
  const exitCode = document.status.startsWith('FAIL') ? 1 : 0
  return { exitCode, evidenceDir, document, stdout: `${document.status}: ${evidenceDir}` }
}

export async function main(argv = process.argv.slice(2), env = process.env) {
  try {
    const options = parseArgs(argv)
    const result = await runHarness({ ...options, env })
    if (result.stdout) console.log(result.stdout)
    if (result.exitCode === 2) console.error('UNVERIFIED_EXTERNAL_DEPENDENCY: real sandbox endpoint and credentials are required for HTTP payment acceptance')
    return result.exitCode
  } catch (error) {
    console.error(`PAYMENT_HARNESS_ERROR: ${error.message}`)
    console.error(usage())
    return 1
  }
}

const invokedPath = process.argv[1] && resolve(process.argv[1])
const modulePath = resolve(fileURLToPath(import.meta.url))
if (invokedPath === modulePath) {
  const exitCode = await main()
  process.exitCode = exitCode
}

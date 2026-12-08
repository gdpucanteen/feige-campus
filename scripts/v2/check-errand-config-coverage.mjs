#!/usr/bin/env node
/**
 * 校级跑腿配置 32 字段闭环门禁。
 *
 * 独立核对配置键精确集合，以及 OpenAPI、后端 DTO、jOOQ 持久化、PC 草稿表单和业务消费点。
 * 此门禁不读取全局设置注册表，也不以 check-setting-consumers 的结果替代跑腿配置覆盖。
 *
 * 用法：node scripts/v2/check-errand-config-coverage.mjs [--selftest]
 */
import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const repoRoot = join(dirname(fileURLToPath(import.meta.url)), '..', '..')

const fields = [
  { key: 'pickupEvidenceReq', unit: '枚举', defaultValue: 'REQUIRED', range: 'REQUIRED|OPTIONAL|DISABLED', effect: '新订单快照', consumer: 'ErrandFulfillmentPolicy.java', marker: 'pickupEvidence' },
  { key: 'pickupEvidenceMin', unit: '张', defaultValue: 1, range: '0–9', effect: '新订单快照', consumer: 'ErrandFulfillmentPolicy.java', marker: 'pickupEvidence' },
  { key: 'pickupEvidenceMax', unit: '张', defaultValue: 3, range: '0–9', effect: '新订单快照', consumer: 'ErrandFulfillmentPolicy.java', marker: 'pickupEvidence' },
  { key: 'deliveryEvidenceReq', unit: '枚举', defaultValue: 'REQUIRED', range: 'REQUIRED|OPTIONAL|DISABLED', effect: '新订单快照', consumer: 'ErrandFulfillmentPolicy.java', marker: 'deliveryEvidence' },
  { key: 'deliveryEvidenceMin', unit: '张', defaultValue: 1, range: '0–9', effect: '新订单快照', consumer: 'ErrandFulfillmentPolicy.java', marker: 'deliveryEvidence' },
  { key: 'deliveryEvidenceMax', unit: '张', defaultValue: 3, range: '0–9', effect: '新订单快照', consumer: 'ErrandFulfillmentPolicy.java', marker: 'deliveryEvidence' },
  { key: 'phoneVisibleMinutes', unit: '分钟', defaultValue: 30, range: '0–1440', effect: '新订单快照', consumer: 'ErrandFulfillmentPolicy.java', marker: 'phoneVisibleMinutes' },
  { key: 'autoCompleteHours', unit: '小时', defaultValue: 48, range: '1–720', effect: '新订单快照', consumer: 'ErrandOrder.java', marker: 'autoCompleteHours' },
  { key: 'receiptCodeMaxAttempts', unit: '次', defaultValue: 5, range: '3–10', effect: '新订单快照', consumer: 'ErrandReceiptCodeService.java', marker: 'receiptCodeMaxAttempts' },
  { key: 'evidenceRetentionDays', unit: '天', defaultValue: 180, range: '1–3650', effect: '新订单快照', consumer: 'ErrandEvidenceService.java', marker: 'evidenceRetentionDays' },
  { key: 'postSaleWindowDays', unit: '天', defaultValue: 7, range: '0–30', effect: '新订单快照', consumer: 'ErrandOrder.java', marker: 'postSaleWindowDays' },
  { key: 'riskExempt', unit: '布尔值', defaultValue: false, range: 'true|false', effect: '新订单快照', consumer: 'ErrandOrder.java', marker: 'riskExempt' },
  { key: 'minFeeMinor', unit: '分', defaultValue: 200, range: '1–10000000；不得高于 maxFeeMinor', effect: '发布版报价/创建校验', consumer: 'ErrandFulfillmentConfigService.java', marker: 'minFeeMinor' },
  { key: 'maxFeeMinor', unit: '分', defaultValue: 10000000, range: '1–10000000；不得低于 minFeeMinor', effect: '发布版报价/创建校验', consumer: 'ErrandFulfillmentConfigService.java', marker: 'maxFeeMinor' },
  { key: 'currency', unit: '币种', defaultValue: 'CNY', range: 'CNY', effect: '发布版报价/创建校验', consumer: 'V2AdminErrandConfigController.java', marker: 'CNY', persisted: false },
  { key: 'quoteBaseFeeMinor', unit: '分', defaultValue: 300, range: '0–10000000', effect: '发布版报价/创建校验', consumer: 'ErrandFulfillmentConfigService.java', marker: 'quoteBaseFeeMinor' },
  { key: 'quotePerKmFeeMinor', unit: '分/计费公里', defaultValue: 100, range: '0–10000000', effect: '发布版报价/创建校验', consumer: 'ErrandFulfillmentConfigService.java', marker: 'quotePerKmFeeMinor' },
  { key: 'urgeCooldownMinutes', unit: '分钟', defaultValue: 30, range: '0–1440；0 禁用催单', effect: '催单动作时读取', consumer: 'ErrandUrgeService.java', marker: 'urgeCooldownMinutes' },
  { key: 'urgeMaxPerOrder', unit: '次/单', defaultValue: 0, range: '0–20；0 不限', effect: '催单动作时读取', consumer: 'ErrandUrgeService.java', marker: 'urgeMaxPerOrder' },
  { key: 'acceptWindowMinutes', unit: '分钟', defaultValue: 120, range: '30–2880', effect: '新订单快照', consumer: 'ErrandFulfillmentPolicy.java', marker: 'acceptWindowMinutes' },
  { key: 'pickupWindowMinutes', unit: '分钟', defaultValue: 120, range: '15–2880', effect: '新订单快照', consumer: 'ErrandFulfillmentPolicy.java', marker: 'pickupWindowMinutes' },
  { key: 'deliveryWindowMinutes', unit: '分钟', defaultValue: 240, range: '30–5760', effect: '新订单快照', consumer: 'ErrandFulfillmentPolicy.java', marker: 'deliveryWindowMinutes' },
  { key: 'platformCommissionBps', unit: 'bps', defaultValue: 300, range: '0–1000', effect: '新订单快照', consumer: 'ErrandFulfillmentPolicy.java', marker: 'platformCommissionBps' },
  { key: 'riderDefaultBps', unit: 'bps', defaultValue: 100, range: '0–1000', effect: '新订单快照', consumer: 'ErrandFulfillmentPolicy.java', marker: 'riderDefaultBps' },
  { key: 'riderDefaultEnabled', unit: '布尔值', defaultValue: true, range: 'true|false；关闭时冻结比例为 0', effect: '新订单快照', consumer: 'ErrandOperationSettings.java', marker: 'effectiveRiderDefaultBps' },
  { key: 'riderDailyQuota', unit: '单/日', defaultValue: 20, range: '1–100', effect: '每次接单动作读取并并发复核', consumer: 'JooqRiderEligibility.java', marker: 'riderDailyQuota' },
  { key: 'riderMaxDistanceMeters', unit: '米', defaultValue: 5000, range: '100–50000', effect: '接单动作读取', consumer: 'JooqRiderEligibility.java', marker: 'riderMaxDistanceMeters' },
  { key: 'receiptCodeLockMinutes', unit: '分钟', defaultValue: 30, range: '5–240', effect: '验证动作读取', consumer: 'ErrandReceiptCodeService.java', marker: 'receiptCodeLockMinutes' },
  { key: 'receiptRegenerateCooldownSeconds', unit: '秒', defaultValue: 120, range: '30–3600', effect: '重生成动作读取', consumer: 'ErrandReceiptCodeService.java', marker: 'receiptRegenerateCooldownSeconds' },
  { key: 'locationStaleMinutes', unit: '分钟', defaultValue: 3, range: '1–30', effect: '定位动作读取', consumer: 'ErrandLocationService.java', marker: 'locationStaleMinutes' },
  { key: 'locationJumpMeters', unit: '米', defaultValue: 150, range: '50–1000', effect: '定位动作读取', consumer: 'ErrandLocationService.java', marker: 'locationJumpMeters' },
  { key: 'itemValueCeilingMinor', unit: '分', defaultValue: 500000, range: '0–10000000；0 禁止正数申报', effect: '创建/更新动作读取', consumer: 'ErrandLifecycleService.java', marker: 'itemValueCeiling' },
]

const sources = {
  openapi: read('packages/api-contract/openapi.yaml'),
  adminController: read('server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminErrandConfigController.java'),
  configService: read('server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandFulfillmentConfigService.java'),
  configRepository: read('server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqErrandFulfillmentConfigRepository.java'),
  adminForm: read('apps/admin/src/v2/views/errand/settings.vue'),
}

function read(relativePath) {
  return readFileSync(join(repoRoot, relativePath), 'utf8')
}

function expect(condition, message, failures) {
  if (!condition) failures.push(message)
}

function schemaBlock(openapi, schemaName) {
  const lines = openapi.split(/\r?\n/)
  const start = lines.findIndex((line) => line === `    ${schemaName}:`)
  if (start < 0) return ''
  let end = start + 1
  while (end < lines.length && !/^    [A-Z][A-Za-z0-9]+:\s*$/.test(lines[end])) end += 1
  return lines.slice(start, end).join('\n')
}

function yamlProperties(openapi, schemaName) {
  const block = schemaBlock(openapi, schemaName)
  const properties = block.split(/\r?\n/).filter((line) => /^        [A-Za-z][A-Za-z0-9]*:/.test(line))
  return properties.map((line) => line.trim().split(':', 1)[0])
}

function recordProperties(javaSource, recordName) {
  const start = javaSource.indexOf(`record ${recordName}(`)
  if (start < 0) return []
  const end = javaSource.indexOf(') {', start)
  if (end < 0) return []
  const body = javaSource.slice(start, end)
  return [...body.matchAll(/\b(?:String|Integer|Boolean|Long|PublicId|Instant|java\.util\.UUID|int|long|boolean)\s+(\w+)\b/g)]
    .map((match) => match[1])
}

function check(s = sources) {
  const failures = []
  const keys = fields.map((field) => field.key)
  expect(fields.length === 32, `Registry must contain exactly 32 business fields, found ${fields.length}`, failures)
  expect(new Set(keys).size === 32, 'Registry contains duplicate business keys', failures)

  const expectedWithReason = [...keys, 'changeReason'].sort()
  const responseKeys = yamlProperties(s.openapi, 'ErrandFulfillmentConfigPayload').sort()
  const requestKeys = yamlProperties(s.openapi, 'ErrandConfigDraftRequest').sort()
  const dtoResponseKeys = recordProperties(s.adminController, 'ErrandFulfillmentConfigPayload').sort()
  const dtoRequestKeys = recordProperties(s.adminController, 'ErrandConfigDraftRequest').sort()
  compareKeys('OpenAPI response', responseKeys, keys, failures)
  compareKeys('OpenAPI draft request', requestKeys, expectedWithReason, failures)
  compareKeys('backend response DTO', dtoResponseKeys, keys, failures)
  compareKeys('backend draft request DTO', dtoRequestKeys, expectedWithReason, failures)

  const formDefaults = s.adminForm.match(/function defaultDraftForm\(\)\s*\{([\s\S]*?)\n\}/)?.[1] ?? ''
  for (const field of fields) {
    const { key, consumer, marker } = field
    expect(new RegExp(`\\b${escapeRegExp(key)}\\b`).test(formDefaults), `PC draft defaults missing ${key}`, failures)
    if (field.persisted !== false) {
      expect(new RegExp(`\\b${escapeRegExp(key)}\\b`).test(s.configRepository), `jOOQ config persistence missing ${key}`, failures)
    }
    const serviceMapping = field.persisted === false ? s.adminController : s.configService
    expect(new RegExp(`\\b${escapeRegExp(key)}\\b`).test(serviceMapping), `config service mapping missing ${key}`, failures)
    const consumerSource = read(consumerPath(consumer))
    expect(consumerSource.includes(marker), `Production consumer ${consumer} missing ${key} behavior marker ${marker}`, failures)
    const uiBinding = key === 'itemValueCeilingMinor' ? 'itemValueCeilingYuan'
      : ['minFeeMinor', 'maxFeeMinor', 'quoteBaseFeeMinor', 'quotePerKmFeeMinor'].includes(key)
        ? { minFeeMinor: 'minFeeYuan', maxFeeMinor: 'maxFeeYuan', quoteBaseFeeMinor: 'quoteBaseYuan', quotePerKmFeeMinor: 'quotePerKmYuan' }[key]
        : key
    expect(s.adminForm.includes(`draftForm.${uiBinding}`) || s.adminForm.includes(`draftForm.value.${key}`)
      || key === 'currency' && s.adminForm.includes("currency: 'CNY'"), `PC form binding missing ${key}`, failures)
  }

  return failures
}

function consumerPath(fileName) {
  const locations = {
    'ErrandEvidenceService.java': 'server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/',
    'ErrandFulfillmentPolicy.java': 'server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/',
    'ErrandOrder.java': 'server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/',
    'ErrandReceiptCodeService.java': 'server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/',
    'ErrandFulfillmentConfigService.java': 'server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/',
    'V2AdminErrandConfigController.java': 'server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/',
    'ErrandUrgeService.java': 'server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/',
    'ErrandOperationSettings.java': 'server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/',
    'JooqRiderEligibility.java': 'server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/',
    'ErrandLocationService.java': 'server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/',
    'ErrandLifecycleService.java': 'server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/',
  }
  const directory = locations[fileName]
  if (!directory) throw new Error(`Unknown consumer source: ${fileName}`)
  return `${directory}${fileName}`
}

function compareKeys(label, actual, expected, failures) {
  const missing = expected.filter((key) => !actual.includes(key))
  const extra = actual.filter((key) => !expected.includes(key))
  expect(missing.length === 0 && extra.length === 0,
    `${label} key mismatch; missing=[${missing.join(', ')}], extra=[${extra.join(', ')}]`, failures)
}

function escapeRegExp(value) {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

function runSelfTest() {
  const failures = check()
  if (failures.length > 0) {
    console.error('Baseline configuration coverage is incomplete:')
    for (const failure of failures) console.error(`- ${failure}`)
    process.exitCode = 1
    return
  }

  const missingAdminField = check({ ...sources, adminForm: sources.adminForm.replace('itemValueCeilingMinor: 500000,', '') })
  if (!missingAdminField.some((failure) => failure.includes('PC draft defaults missing itemValueCeilingMinor'))) {
    throw new Error('Selftest failed to detect a missing PC configuration field')
  }

  const missingConsumer = check({ ...sources,
    configService: sources.configService.replaceAll('quotePerKmFeeMinor', 'deletedQuotePerKmFeeMinor'),
  })
  if (!missingConsumer.some((failure) => failure.includes('config service mapping missing quotePerKmFeeMinor'))) {
    throw new Error('Selftest failed to detect a missing field-to-service mapping')
  }

  const extraResponseField = check({ ...sources,
    openapi: sources.openapi.replace('        pickupEvidenceReq: {', '        strayLegacyField: { type: integer }\n        pickupEvidenceReq: {'),
  })
  if (!extraResponseField.some((failure) => failure.includes('OpenAPI response key mismatch'))) {
    throw new Error('Selftest failed to detect an unregistered OpenAPI field')
  }

  console.log('PASS errand config coverage selftest (32 fields, missing PC binding, missing mapping, extra API key)')
}

if (process.argv.includes('--selftest')) {
  runSelfTest()
} else {
  const failures = check()
  if (failures.length > 0) {
    for (const failure of failures) console.error(`FAIL ${failure}`)
    process.exitCode = 1
  } else {
    console.log('PASS errand config coverage (32 exact fields across contract, DTO, persistence, PC form, and production consumers)')
  }
}

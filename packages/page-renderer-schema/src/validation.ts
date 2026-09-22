import type { BlockData, BlockType, PageSchema, PageSettings } from './types'

export const CURRENT_SCHEMA_VERSION = 1
export const MAX_SCHEMA_BYTES = 500_000
export const MAX_BLOCKS = 100
export const MAX_NESTING_DEPTH = 8

export interface SchemaIssue {
  path: string
  code:
  | 'invalid_json'
  | 'invalid_schema'
  | 'unsupported_schema_version'
  | 'invalid_blocks'
  | 'too_many_blocks'
  | 'invalid_block'
  | 'invalid_block_id'
  | 'unknown_block_type'
  | 'invalid_props'
  | 'too_deep'
  | 'unsafe_url'
  | 'schema_too_large'
  message: string
}

export interface SchemaParseResult {
  ok: boolean
  schema?: PageSchema & { schemaVersion: number }
  issues: SchemaIssue[]
  migrated: boolean
}

type JsonRecord = Record<string, unknown>

const BLOCK_TYPES: Record<BlockType, true> = {
  text: true,
  title: true,
  button: true,
  'rich-text': true,
  image: true,
  carousel: true,
  video: true,
  'image-group': true,
  grid: true,
  divider: true,
  spacer: true,
  tabs: true,
  card: true,
  flex: true,
  notice: true,
  'search-bar': true,
  'post-list': true,
  'product-card': true,
  'user-card': true,
  countdown: true,
  coupon: true,
  ranking: true,
  'activity-card': true,
  'float-button': true,
  html: true,
  'ad-banner': true,
  'step-guide': true,
  'data-stats': true,
  weather: true,
  'progress-bar': true,
  'progress-ring': true,
  'stat-card': true,
  'icon-list': true,
  'contact-card': true,
  'tag-cloud': true,
  'gradient-header': true,
  'qrcode-display': true,
  'errand-list': true,
  'lottery-wheel': true,
  'clock-in-calendar': true,
  'rating-card': true,
  'reward-list': true,
  'exchange-grid': true,
  'wallet-card': true,
  'sign-calendar': true,
  'seven-day-entry': true,
  'vip-card': true,
  'invite-poster': true,
  'schedule-table': true,
  'plate-grid': true,
  'chat-entry': true,
  'ai-chat-entry': true,
  'rider-ranking': true,
  'secondhand-list': true,
  'party-list': true,
  'activity-signup-list': true,
}

const URL_KEYS = new Set(['actionUrl', 'url', 'src', 'poster', 'image', 'imageUrl', 'avatar'])
const TRUSTED_HOSTS = new Set(['feige.com', 'www.feige.com', 'mp.feige.com'])

export function validateActionUrl(url: string): boolean {
  const value = url.trim()
  if (!value) return false
  if (value.startsWith('/') && !value.startsWith('//')) return true
  if (/^tel:[\d+\-\s()]+$/i.test(value)) return true
  try {
    const parsed = new URL(value)
    if (parsed.protocol !== 'https:') return false
    return TRUSTED_HOSTS.has(parsed.hostname) || parsed.hostname.endsWith('.feige.com')
  } catch {
    return false
  }
}

/** Convert legacy array schemas once at the boundary instead of in renderers. */
export function normalizeLegacySchema(input: unknown): unknown {
  if (Array.isArray(input)) {
    return { schemaVersion: CURRENT_SCHEMA_VERSION, blocks: input }
  }
  if (!isRecord(input)) return input

  // Already canonical: return the same reference so parsePageSchema's
  // migrated detection (reference inequality) only fires on real migrations.
  if (input.schemaVersion === CURRENT_SCHEMA_VERSION && Array.isArray(input.blocks)) return input

  const blocks = Array.isArray(input.blocks)
    ? input.blocks
    : Array.isArray(input.components)
      ? input.components
      : undefined
  if (!blocks) return input

  return {
    ...input,
    schemaVersion: typeof input.schemaVersion === 'number'
      ? input.schemaVersion
      : CURRENT_SCHEMA_VERSION,
    blocks,
  }
}

export function parsePageSchema(input: unknown): SchemaParseResult {
  const issues: SchemaIssue[] = []
  let parsed: unknown = input
  let migrated = false

  if (typeof input === 'string') {
    if (utf8Length(input) > MAX_SCHEMA_BYTES) {
      return failure([{ path: '$', code: 'schema_too_large', message: 'schema exceeds 500KB' }], false)
    }
    try {
      parsed = JSON.parse(input) as unknown
    } catch {
      return failure([{ path: '$', code: 'invalid_json', message: 'schema is not valid JSON' }], false)
    }
  }

  const normalized = normalizeLegacySchema(parsed)
  migrated = normalized !== parsed || Array.isArray(parsed)
  if (!isRecord(normalized)) {
    return failure([{ path: '$', code: 'invalid_schema', message: 'schema must be an object or block array' }], migrated)
  }

  const schemaVersion = typeof normalized.schemaVersion === 'number'
    ? normalized.schemaVersion
    : typeof normalized.version === 'number'
      ? normalized.version
      : CURRENT_SCHEMA_VERSION
  if (schemaVersion !== CURRENT_SCHEMA_VERSION) {
    issues.push({ path: '$.schemaVersion', code: 'unsupported_schema_version', message: `unsupported schema version: ${schemaVersion}` })
  }

  const rawBlocks = normalized.blocks
  if (!Array.isArray(rawBlocks)) {
    issues.push({ path: '$.blocks', code: 'invalid_blocks', message: 'blocks must be an array' })
    return failure(issues, migrated)
  }
  if (rawBlocks.length > MAX_BLOCKS) {
    issues.push({ path: '$.blocks', code: 'too_many_blocks', message: `blocks cannot exceed ${MAX_BLOCKS}` })
  }

  // E1/P0-4: 页面级设置节。可选字段，缺省即旧行为；仅接受对象形态，其余形态静默丢弃。
  const rawSettings = normalized.settings
  let settings: PageSettings | undefined
  if (rawSettings !== undefined) {
    if (isRecord(rawSettings)) {
      settings = {
        bgColor: typeof rawSettings.bgColor === 'string' ? rawSettings.bgColor : undefined,
        navTitle: typeof rawSettings.navTitle === 'string' ? rawSettings.navTitle : undefined,
        accentColor: typeof rawSettings.accentColor === 'string' ? rawSettings.accentColor : undefined,
      }
    } else {
      issues.push({ path: '$.settings', code: 'invalid_schema', message: 'settings must be an object when present' })
    }
  }

  const blocks: BlockData[] = []
  rawBlocks.forEach((rawBlock, index) => {
    const path = `$.blocks[${index}]`
    if (!isRecord(rawBlock)) {
      issues.push({ path, code: 'invalid_block', message: 'block must be an object' })
      return
    }
    const id = typeof rawBlock.id === 'string' ? rawBlock.id.trim() : ''
    if (!id || id.length > 128) {
      issues.push({ path: `${path}.id`, code: 'invalid_block_id', message: 'block id must be a non-empty string up to 128 characters' })
    }
    const type = typeof rawBlock.type === 'string' ? rawBlock.type : ''
    // 必须查自有键而不是 `in`：后者会沿原型链命中，`type:"toString"`/`"constructor"`/`"valueOf"`/
    // `"__proto__"` 全都会被判成"已登记的块类型"放过去（实测 `('toString' in BLOCK_TYPES) === true`），
    // 于是这份 schema 校验对下游"按 type 查组件表"的调用方承诺了一个根本不存在的注册项。
    if (!Object.prototype.hasOwnProperty.call(BLOCK_TYPES, type)) {
      issues.push({ path: `${path}.type`, code: 'unknown_block_type', message: `block type is not registered: ${type}` })
    }
    const rawProps = rawBlock.props
    if (!isRecord(rawProps)) {
      issues.push({ path: `${path}.props`, code: 'invalid_props', message: 'block props must be an object' })
      return
    }
    inspectValue(rawProps, `${path}.props`, 0, issues)
    blocks.push({
      id,
      type: type as BlockType,
      props: { ...rawProps, _hidden: rawProps._hidden === true },
    })
  })

  let serializedSize = 0
  try {
    serializedSize = utf8Length(JSON.stringify({ schemaVersion: CURRENT_SCHEMA_VERSION, settings, blocks }))
  } catch {
    issues.push({ path: '$', code: 'invalid_schema', message: 'schema cannot be serialized' })
  }
  if (serializedSize > MAX_SCHEMA_BYTES) {
    issues.push({ path: '$', code: 'schema_too_large', message: 'schema exceeds 500KB' })
  }

  if (issues.length > 0) return failure(issues, migrated)
  return {
    ok: true,
    schema: { schemaVersion: CURRENT_SCHEMA_VERSION, ...(settings ? { settings } : {}), blocks },
    issues: [],
    migrated,
  }
}

function inspectValue(value: unknown, path: string, depth: number, issues: SchemaIssue[], seen = new WeakSet<object>()): void {
  if (depth > MAX_NESTING_DEPTH) {
    issues.push({ path, code: 'too_deep', message: `schema nesting cannot exceed ${MAX_NESTING_DEPTH}` })
    return
  }
  if (typeof value === 'string') return
  if (!value || typeof value !== 'object') return
  if (seen.has(value)) {
    issues.push({ path, code: 'invalid_schema', message: 'schema contains a circular reference' })
    return
  }
  seen.add(value)
  if (Array.isArray(value)) {
    value.forEach((item, index) => inspectValue(item, `${path}[${index}]`, depth + 1, issues, seen))
  } else {
    Object.entries(value).forEach(([key, child]) => {
      if (typeof child === 'string' && URL_KEYS.has(key) && child.trim()) {
        const lower = child.trim().toLowerCase()
        const unsafeScheme = /^(javascript|vbscript|data|file):/.test(lower)
        const protocol = /^[a-z][a-z\d+.-]*:/i.test(lower)
        if (key === 'actionUrl' ? !validateActionUrl(child) : unsafeScheme || protocol && !lower.startsWith('https:')) {
          issues.push({ path: `${path}.${key}`, code: 'unsafe_url', message: 'URL is not allowed' })
        }
        if (lower.startsWith('//')) {
          issues.push({ path: `${path}.${key}`, code: 'unsafe_url', message: 'protocol-relative URLs are not allowed' })
        }
      }
      inspectValue(child, `${path}.${key}`, depth + 1, issues, seen)
    })
  }
  seen.delete(value)
}

function isRecord(value: unknown): value is JsonRecord {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

/**
 * Compute the UTF-8 byte length of a string.
 * MAX_SCHEMA_BYTES is a byte limit, but string.length counts UTF-16 code
 * units and undercounts CJK/emoji content by 2-3x. TextEncoder is used when
 * the runtime provides it; the arithmetic fallback covers environments
 * without it (e.g. WeChat mini-program).
 */
function utf8Length(text: string): number {
  if (typeof TextEncoder !== 'undefined') return new TextEncoder().encode(text).length
  let bytes = 0
  for (let i = 0; i < text.length; i += 1) {
    const code = text.charCodeAt(i)
    if (code < 0x80) bytes += 1
    else if (code < 0x800) bytes += 2
    else if (code >= 0xd800 && code <= 0xdbff) {
      const next = i + 1 < text.length ? text.charCodeAt(i + 1) : 0
      if (next >= 0xdc00 && next <= 0xdfff) {
        bytes += 4
        i += 1
      } else {
        bytes += 3
      }
    } else bytes += 3
  }
  return bytes
}

function failure(issues: SchemaIssue[], migrated: boolean): SchemaParseResult {
  return { ok: false, issues, migrated }
}

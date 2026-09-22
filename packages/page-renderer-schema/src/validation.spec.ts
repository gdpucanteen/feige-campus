import { describe, expect, it, vi } from 'vitest'
import {
  CURRENT_SCHEMA_VERSION,
  normalizeLegacySchema,
  parsePageSchema,
  validateActionUrl,
} from './validation'

describe('page renderer schema validation', () => {
  it('accepts a canonical schema and normalizes hidden flags', () => {
    const result = parsePageSchema({
      schemaVersion: CURRENT_SCHEMA_VERSION,
      blocks: [{ id: 'b1', type: 'text', props: { content: 'hello' } }],
    })

    expect(result.ok).toBe(true)
    expect(result.migrated).toBe(false)
    expect(result.schema?.schemaVersion).toBe(CURRENT_SCHEMA_VERSION)
    expect(result.schema?.blocks[0].props._hidden).toBe(false)
  })

  it('marks only real legacy shapes as migrated', () => {
    const canonical = { schemaVersion: CURRENT_SCHEMA_VERSION, blocks: [] }
    expect(normalizeLegacySchema(canonical)).toBe(canonical)
    expect(parsePageSchema(canonical).migrated).toBe(false)
    expect(parsePageSchema({ schemaVersion: CURRENT_SCHEMA_VERSION, blocks: [{ id: 'b1', type: 'text', props: {} }] }).migrated).toBe(false)

    expect(parsePageSchema([{ id: 'b1', type: 'text', props: {} }]).migrated).toBe(true)
    expect(parsePageSchema({ components: [{ id: 'legacy', type: 'text', props: {} }] }).migrated).toBe(true)
    expect(parsePageSchema({ blocks: [{ id: 'b1', type: 'text', props: {} }] }).migrated).toBe(true)
  })

  it('wraps legacy block arrays into the canonical shape', () => {
    expect(normalizeLegacySchema([{ id: 'b1', type: 'text', props: {} }])).toEqual({
      schemaVersion: CURRENT_SCHEMA_VERSION,
      blocks: [{ id: 'b1', type: 'text', props: {} }],
    })
  })

  it('parses JSON strings and rejects malformed JSON', () => {
    expect(parsePageSchema('{"blocks":[]}').ok).toBe(true)
    const result = parsePageSchema('{"blocks":')
    expect(result.ok).toBe(false)
    expect(result.issues.some(issue => issue.code === 'invalid_json')).toBe(true)
  })

  it('rejects unknown block types and invalid block identities', () => {
    const result = parsePageSchema({ blocks: [{ id: '', type: 'not-registered', props: {} }] })
    expect(result.ok).toBe(false)
    expect(result.issues.map(issue => issue.code)).toEqual(expect.arrayContaining(['invalid_block_id', 'unknown_block_type']))
  })

  it('原型链上的键不是块类型（旧实现用 `type in BLOCK_TYPES` 会放行 toString/constructor）', () => {
    // 判别力对照：同一份用例必须同时证明"真注册项仍然通过"，否则整条断言可能是因为
    // 校验器根本不再接受任何东西而变绿。
    expect(parsePageSchema({ blocks: [{ id: 'b1', type: 'text', props: {} }] }).ok).toBe(true)

    for (const inherited of ['toString', 'constructor', 'valueOf', 'hasOwnProperty', '__proto__']) {
      const result = parsePageSchema({ blocks: [{ id: 'b1', type: inherited, props: {} }] })
      expect(result.ok, `type=${inherited} 不该被当成已登记的块类型`).toBe(false)
      expect(result.issues.map(issue => issue.code)).toContain('unknown_block_type')
    }
  })

  it('rejects unsafe action URLs while allowing local and trusted protocols', () => {
    expect(validateActionUrl('/pages/index/index')).toBe(true)
    expect(validateActionUrl('https://feige.com/pages/index')).toBe(true)
    expect(validateActionUrl('javascript:alert(1)')).toBe(false)
    expect(validateActionUrl('//evil.example/path')).toBe(false)
  })

  it('rejects excessive block counts and nesting depth', () => {
    const tooMany = parsePageSchema({ blocks: Array.from({ length: 101 }, (_, i) => ({ id: `b${i}`, type: 'text', props: {} })) })
    expect(tooMany.ok).toBe(false)
    expect(tooMany.issues.some(issue => issue.code === 'too_many_blocks')).toBe(true)

    const deep: Record<string, unknown> = {}
    let cursor = deep
    for (let i = 0; i < 10; i += 1) {
      cursor.child = {}
      cursor = cursor.child as Record<string, unknown>
    }
    const deepResult = parsePageSchema({ blocks: [{ id: 'b1', type: 'text', props: { deep } }] })
    expect(deepResult.ok).toBe(false)
    expect(deepResult.issues.some(issue => issue.code === 'too_deep')).toBe(true)
  })

  it('rejects javascript URLs nested in block props', () => {
    const result = parsePageSchema({
      blocks: [{ id: 'b1', type: 'button', props: { actionType: 'navigate', actionUrl: 'javascript:alert(1)' } }],
    })
    expect(result.ok).toBe(false)
    expect(result.issues.some(issue => issue.code === 'unsafe_url')).toBe(true)
  })

  it('normalizes component-based legacy objects and preserves explicit versions', () => {
    const components = [{ id: 'legacy', type: 'text', props: {} }]
    expect(normalizeLegacySchema({ components })).toEqual({
      components,
      schemaVersion: CURRENT_SCHEMA_VERSION,
      blocks: components,
    })
    expect(normalizeLegacySchema({ schemaVersion: 1, blocks: components })).toEqual({ schemaVersion: 1, blocks: components })
    expect(normalizeLegacySchema({ version: 1, components })).toEqual({ version: 1, components, schemaVersion: 1, blocks: components })
    const untouched = { title: 'no blocks' }
    expect(normalizeLegacySchema(untouched)).toBe(untouched)
    expect(normalizeLegacySchema('not-an-object')).toBe('not-an-object')
  })

  it('reports malformed schema roots, versions, and block payloads', () => {
    expect(parsePageSchema(null).issues[0].code).toBe('invalid_schema')
    expect(parsePageSchema({ schemaVersion: 99, blocks: 'wrong' }).issues.map(issue => issue.code)).toEqual(expect.arrayContaining(['unsupported_schema_version', 'invalid_blocks']))
    const result = parsePageSchema({ blocks: [null, { id: 42, type: 7, props: null }, { id: 'ok', type: 'text', props: {}, _hidden: true }] })
    expect(result.ok).toBe(false)
    expect(result.issues.map(issue => issue.code)).toEqual(expect.arrayContaining(['invalid_block', 'invalid_block_id', 'unknown_block_type', 'invalid_props']))
    const valid = parsePageSchema({ blocks: [{ id: 'ok', type: 'text', props: { _hidden: true } }] })
    expect(valid.schema?.blocks[0].props._hidden).toBe(true)
  })

  it('rejects oversized JSON strings before parsing', () => {
    const result = parsePageSchema('x'.repeat(500_001))
    expect(result).toEqual({ ok: false, issues: [{ path: '$', code: 'schema_too_large', message: 'schema exceeds 500KB' }], migrated: false })
  })

  it('enforces the size limit in UTF-8 bytes rather than UTF-16 units', () => {
    // 200k CJK chars are only 200k UTF-16 code units but ~600KB of UTF-8.
    const multibyte = parsePageSchema(`{"blocks":[],"pad":"${'中'.repeat(200_000)}"}`)
    expect(multibyte.ok).toBe(false)
    expect(multibyte.issues.some(issue => issue.code === 'schema_too_large')).toBe(true)
    expect(parsePageSchema(`{"blocks":[],"pad":"${'中'.repeat(100)}"}`).ok).toBe(true)
  })

  it('counts UTF-8 bytes without TextEncoder via the arithmetic fallback', () => {
    vi.stubGlobal('TextEncoder', undefined)
    try {
      const result = parsePageSchema(`{"blocks":[],"pad":"${'中'.repeat(200_000)}"}`)
      expect(result.ok).toBe(false)
      expect(result.issues.some(issue => issue.code === 'schema_too_large')).toBe(true)
      expect(parsePageSchema('{"blocks":[]}').ok).toBe(true)
    } finally {
      vi.unstubAllGlobals()
    }
  })

  it('checks nested URL schemes and trusted HTTPS hosts', () => {
    expect(validateActionUrl('')).toBe(false)
    expect(validateActionUrl('   ')).toBe(false)
    expect(validateActionUrl('tel:+1 (555) 123-4567')).toBe(true)
    expect(validateActionUrl('tel:abc')).toBe(false)
    expect(validateActionUrl('http://feige.com')).toBe(false)
    expect(validateActionUrl('https://sub.feige.com/path')).toBe(true)
    expect(validateActionUrl('https://evil.com')).toBe(false)
    expect(validateActionUrl('not a url')).toBe(false)

    const result = parsePageSchema({
      blocks: [{ id: 'urls', type: 'text', props: {
        src: 'data:text/plain,unsafe', poster: 'http://evil.com/video', imageUrl: '//evil.com/image',
        url: 'https://feige.com/ok', nested: [{ avatar: 'file:///tmp/a' }], count: 1,
      } }],
    })
    expect(result.ok).toBe(false)
    expect(result.issues.filter(issue => issue.code === 'unsafe_url').map(issue => issue.path)).toEqual(expect.arrayContaining([
      '$.blocks[0].props.src', '$.blocks[0].props.poster', '$.blocks[0].props.imageUrl', '$.blocks[0].props.nested[0].avatar',
    ]))
  })

  it('detects circular references while traversing props', () => {
    const circular: Record<string, unknown> = {}
    circular.self = circular
    const result = parsePageSchema({ blocks: [{ id: 'cycle', type: 'text', props: { circular } }] })
    expect(result.ok).toBe(false)
    expect(result.issues.some(issue => issue.code === 'invalid_schema' && issue.message.includes('circular'))).toBe(true)
  })
})

describe('page settings passthrough (E1 / P0-4)', () => {
  it('preserves settings on canonical schemas', () => {
    const result = parsePageSchema({
      schemaVersion: CURRENT_SCHEMA_VERSION,
      settings: { bgColor: '#eef2ff', navTitle: '校园首页' },
      blocks: [{ id: 'b1', type: 'text', props: {} }],
    })
    expect(result.ok).toBe(true)
    expect(result.schema?.settings).toEqual({ bgColor: '#eef2ff', navTitle: '校园首页' })
  })

  it('keeps legacy array schemas settings-free for default fallback', () => {
    const result = parsePageSchema('[{"id":"b1","type":"text","props":{}}]')
    expect(result.ok).toBe(true)
    expect(result.schema?.settings).toBeUndefined()
  })

  it('drops non-object settings and reports an issue', () => {
    const result = parsePageSchema({
      schemaVersion: CURRENT_SCHEMA_VERSION,
      settings: 'not-an-object',
      blocks: [],
    })
    expect(result.ok).toBe(false)
    expect(result.issues.some(issue => issue.path === '$.settings')).toBe(true)
  })

  it('coerces non-string settings values to undefined instead of failing the page', () => {
    const result = parsePageSchema({
      schemaVersion: CURRENT_SCHEMA_VERSION,
      settings: { bgColor: 42, navTitle: null },
      blocks: [],
    })
    expect(result.ok).toBe(true)
    expect(result.schema?.settings).toEqual({ bgColor: undefined, navTitle: undefined })
  })
})

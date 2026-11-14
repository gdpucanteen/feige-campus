/**
 * 纯函数契约补齐（2026-11-12）：鉴权分类、升级错误、信封判定、租户解析、幂等键与分页归一。
 *
 * 这些函数决定"刷新 / 清号 / 上报"和"租户缓存隔离"这类安全语义，出错不会报错、
 * 只会静默串租户或静默放行，所以逐条把分支钉住。
 */
import { describe, expect, it, vi } from 'vitest'

vi.mock('@tarojs/taro', () => ({ default: {} }))

import {
  ClientUpgradeRequiredError,
  SESSION_DEAD_CODES,
  SESSION_EXPIRED_CODE,
  V2ApiError,
  base64UrlDecode,
  classifyUnauthorized,
  generateIdempotencyKey,
  isErrorEnvelope,
  normalizePage,
  tenantScope,
} from './client'

function error(overrides: Partial<{ code: string; envelope: boolean; details: Record<string, unknown> }> = {}): V2ApiError {
  return new V2ApiError({
    code: overrides.code ?? 'INTERNAL_ERROR',
    number: 10_004,
    httpStatus: 500,
    message: '',
    traceId: 't',
    retryable: false,
    details: overrides.details ?? {},
    envelope: overrides.envelope ?? true,
  })
}

describe('classifyUnauthorized：非信封/过期/死号/其它四条路', () => {
  it('非信封（网关或中间层返回）一律先试刷新，不直接清号', () => {
    expect(classifyUnauthorized(error({ envelope: false }))).toBe('refresh')
  })

  it('AUTH_TOKEN_EXPIRED 走刷新', () => {
    expect(classifyUnauthorized(error({ code: SESSION_EXPIRED_CODE }))).toBe('refresh')
  })

  it('吊销与刷新重放属死号，必须清本地会话', () => {
    for (const code of SESSION_DEAD_CODES) {
      expect(classifyUnauthorized(error({ code }))).toBe('clear')
    }
  })

  it('其它鉴权错误只上报，不乱刷新也不清号', () => {
    expect(classifyUnauthorized(error({ code: 'AUTH_FORBIDDEN' }))).toBe('surface')
  })
})

describe('ClientUpgradeRequiredError：最低版本两个字段名都要认', () => {
  it('优先 details.minimumVersion', () => {
    const e = new ClientUpgradeRequiredError(error({ details: { minimumVersion: '2.4.0' } }))
    expect(e.minimumVersion).toBe('2.4.0')
  })

  it('回落 details.minVersion（历史字段名）', () => {
    const e = new ClientUpgradeRequiredError(error({ details: { minVersion: '2.3.1' } }))
    expect(e.minimumVersion).toBe('2.3.1')
  })

  it('两者都缺或非字符串：空串而不是 undefined（调用方不必再判空）', () => {
    expect(new ClientUpgradeRequiredError(error({ details: {} })).minimumVersion).toBe('')
    expect(new ClientUpgradeRequiredError(error({ details: { minimumVersion: 5 } })).minimumVersion).toBe('')
  })
})

describe('isErrorEnvelope：形状不全不得当信封', () => {
  it('非对象 / 缺 code / 数字字段非 number 都判否', () => {
    expect(isErrorEnvelope(null)).toBe(false)
    expect(isErrorEnvelope('boom')).toBe(false)
    expect(isErrorEnvelope({})).toBe(false)
    expect(isErrorEnvelope({ code: 1, number: 1, httpStatus: 500, message: 'm', traceId: 't', retryable: false, details: {} })).toBe(false)
  })

  it('完整信封判真', () => {
    expect(isErrorEnvelope({ code: 'X', number: 1, httpStatus: 400, message: 'm', traceId: 't', retryable: false, details: {} })).toBe(true)
  })
})

describe('tenantScope：租户缓存隔离的键', () => {
  const seg = (obj: unknown): string => Buffer.from(JSON.stringify(obj)).toString('base64url')

  it('无 token → anon', () => {
    expect(tenantScope(null)).toBe('anon')
    expect(tenantScope('')).toBe('anon')
  })

  it('不是 JWT 形状 → 退回整串指纹（同 token 同键、不同 token 不同键）', () => {
    const key = tenantScope('not-a-jwt')
    expect(key).toBe(tenantScope('not-a-jwt'))
    expect(key).not.toBe(tenantScope('another-token'))
    expect(tenantScope('another-token')).not.toBe('anon')
  })

  it('载荷不是对象 / 缺 tenantId → unknown（不冒充任何租户）', () => {
    expect(tenantScope(`h.${seg('str')}.sig`)).toBe('unknown')
    expect(tenantScope(`h.${seg({})}.sig`)).toBe('unknown')
  })

  it('tenantId 字符串与数字都归一为字符串键', () => {
    expect(tenantScope(`h.${seg({ tenantId: 'school-a' })}.sig`)).toBe('school-a')
    expect(tenantScope(`h.${seg({ tenantId: 42 })}.sig`)).toBe('42')
  })

  it('非法 base64url 字符：解码 fail-closed 抛错，tenantScope 收敛为 malformed', () => {
    expect(() => base64UrlDecode('%')).toThrow('非法 base64url 载荷')
    expect(tenantScope('h.%%.sig')).toBe('malformed')
  })

  it('合法 base64url 往返（含 url-safe 字符与补齐）', () => {
    expect(base64UrlDecode(seg({ a: '汉' }))).toContain('"a"')
    expect(base64UrlDecode('TWFu')).toBe('Man')
  })
})

describe('generateIdempotencyKey：写请求幂等键', () => {
  it('固定 32 字符、限字符集、两次调用不同（不靠时间戳碰撞）', () => {
    const keys = [generateIdempotencyKey(), generateIdempotencyKey()]
    for (const key of keys) {
      expect(key).toHaveLength(32)
      expect(key).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
    }
    expect(keys[0]).not.toBe(keys[1])
    expect(keys[0]).not.toBe(generateIdempotencyKey(() => 0.5))
  })
})

describe('normalizePage：游标分页归一', () => {
  it('缺 items / 非数组 → 抛契约错误（不静默当成空页，避免"假到底"）', () => {
    expect(() => normalizePage(null)).toThrow(V2ApiError)
    expect(() => normalizePage({ items: 'x' })).toThrow(/items/)
  })

  it('保留 nextCursor 与 hasMore，并把 unreadCount/total 透传', () => {
    expect(normalizePage({ items: [1, 2], nextCursor: 'c', hasMore: true, unreadCount: 3, total: 9 })).toEqual({
      items: [1, 2],
      nextCursor: 'c',
      hasMore: true,
      unreadCount: 3,
      total: 9,
    })
  })

  it('非法 nextCursor 归一为 null；负数/非数 unreadCount 不透传', () => {
    expect(normalizePage({ items: [], nextCursor: 12, hasMore: 'yes', unreadCount: -1, total: 'x' })).toEqual({
      items: [],
      nextCursor: null,
      hasMore: false,
    })
  })
})

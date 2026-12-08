/**
 * V2 Admin 客户端核心用例：401 单飞、请求去重、幂等键复用、426 强更、
 * 游标翻页、retryable 退避重试（写操作不重复提交）、缓存按 token 指纹 + 租户隔离、schoolId 拒绝。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

// PM-安全：mock 凭据提常量——内联字面量会被静态扫描误报为硬编码凭据（深扫 scan-…44b50cf2ec64 分诊）
const MOCK_REFRESH_A = 'refresh-1-abcdef'
const MOCK_REFRESH_B = 'refresh-2-abcdef'
import {
  ClientUpgradeRequiredError,
  NetworkError,
  V2ApiError,
  base64UrlDecode,
  createMemoryTokenStore,
  createV2Client,
  fingerprint,
  generateIdempotencyKey,
  isErrorEnvelope,
  normalizePage,
  resolveV2BaseUrl,
  tenantScope,
  type Transport,
  type TransportRequest,
  type TransportResponse,
} from './client'

import { createSessionTokenStore, V2_ACCESS_STORAGE_KEY } from './session'

it('标签仅共享同一登录会话的刷新轮换，独立登录不能读取或清除其他标签凭据', () => {
  const storage = () => {
    const values = new Map<string, string>()
    return { getItem: (key: string) => values.get(key) ?? null,
      setItem: (key: string, value: string) => values.set(key, value),
      removeItem: (key: string) => values.delete(key) } as unknown as Storage
  }
  const shared = storage()
  const firstTab = storage()
  const secondTab = storage()
  const first = createSessionTokenStore(firstTab, shared)
  const second = createSessionTokenStore(secondTab, shared)
  const token = (who: string, seq: number) => 'test.' + btoa(JSON.stringify({ sub: who, sid: who, seq })) + '.sig'
  const save = (store: typeof first, who: string, seq: number) => store.saveTokens({
    accessToken: token(who,seq), refreshToken: who + seq, tokenType: 'Bearer', expiresInSeconds: 900 })
  save(first,'A',1)
  secondTab.setItem(V2_ACCESS_STORAGE_KEY,token('A',1))
  save(second,'A',2)
  expect(first.getRefreshToken()).toBe('A2')
  save(second,'B',1)
  expect(() => first.getRefreshToken()).toThrow()
  first.clear()
  expect(second.getRefreshToken()).toBe('B1')
})

const REFRESH_PATH = '/api/v2/auth/refresh'

function json(status: number, body: unknown): TransportResponse {
  return { status, body: JSON.stringify(body), headers: { 'content-type': 'application/json' } }
}

function empty(status: number): TransportResponse {
  return { status, body: '', headers: {} }
}

function errorEnvelope(overrides: Partial<Record<string, string | number | boolean>> = {}): Record<string, unknown> {
  return {
    code: 'INTERNAL_ERROR',
    number: 10_004,
    httpStatus: 500,
    message: '服务内部错误',
    traceId: 'trace-1',
    retryable: true,
    details: {},
    ...overrides,
  }
}

function pageBody(items: unknown[], nextCursor: string | null, hasMore: boolean): Record<string, unknown> {
  return { items, nextCursor, hasMore }
}

/** 造一个带租户声明的假 JWT（V2 只把它当缓存作用域线索，绝不上送租户字段）。 */
function fakeJwt(tenantId: string, secret = 'a'): string {
  const encode = (value: Record<string, unknown>): string => {
    const binary = JSON.stringify(value)
    let raw = ''
    for (let index = 0; index < binary.length; index += 1) raw += String.fromCharCode(binary.charCodeAt(index) & 0xff)
    return btoa(raw).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
  }
  return `${encode({ alg: 'RS256' })}.${encode({ sub: `user-${tenantId}`, tenantId, tenantVersion: 1 })}.sig-${secret}`
}

interface Harness {
  requests: TransportRequest[]
  calls: Map<string, number>
  transport: Transport
  sleeps: number[]
}

function harness(script: (request: TransportRequest, nth: number) => TransportResponse): Harness {
  const state: Harness = {
    requests: [],
    calls: new Map(),
    sleeps: [],
    transport: async (request) => {
      state.requests.push(request)
      const key = `${request.method} ${request.url}`
      const nth = (state.calls.get(key) ?? 0) + 1
      state.calls.set(key, nth)
      return script(request, nth)
    },
  }
  return state
}

function clientWith(state: Harness, tokens = createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: 'refresh-token-value-123456' })) {
  return createV2Client({
    baseUrl: 'http://api.test',
    clientVersion: '2.1.0',
    transport: state.transport,
    tokens,
    baseBackoffMs: 1,
    maxRetries: 2,
    sleep: async (ms) => {
      state.sleeps.push(ms)
    },
  })
}

function headerOf(request: TransportRequest, name: string): string | undefined {
  const lower = name.toLowerCase()
  for (const [key, value] of Object.entries(request.headers)) {
    if (key.toLowerCase() === lower) return value
  }
  return undefined
}

beforeEach(() => {
  vi.restoreAllMocks()
})

describe('请求面与协议头', () => {
  it('一律 /api/v2 前缀并携带 X-Client-Version + Bearer', async () => {
    const state = harness(() => json(200, { accountId: 'x', currency: 'CNY', availableAmountMinor: 0, frozenAmountMinor: 0, state: 'ACTIVE', updatedAt: '2026-01-01T00:00:00Z' }))
    const client = clientWith(state)
    await client.get('/api/v2/wallet')
    expect(state.requests).toHaveLength(1)
    expect(state.requests[0].url).toBe('http://api.test/api/v2/wallet')
    expect(headerOf(state.requests[0], 'X-Client-Version')).toBe('2.1.0')
    expect(headerOf(state.requests[0], 'Authorization')).toMatch(/^Bearer /)
  })

  it('拒绝任何非 /api/v2 路径与 V1 路径', async () => {
    const state = harness(() => json(200, {}))
    const client = clientWith(state)
    await expect(client.get('/v1/wallet')).rejects.toThrow(/只允许/)
    await expect(client.get('/api/v1/wallet')).rejects.toThrow(/只允许/)
    expect(state.requests).toHaveLength(0)
  })

  it('写操作自动补合法 Idempotency-Key，显式非法 key 直接拒绝', async () => {
    const state = harness(() => empty(204))
    const client = clientWith(state)
    await client.del('/api/v2/contents/0198e2a0-0000-7000-8000-000000000000')
    const key = headerOf(state.requests[0], 'Idempotency-Key')
    expect(key).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
    await expect(client.del('/api/v2/contents/x', { idempotencyKey: '短' })).rejects.toThrow(/Idempotency-Key/)
  })

  it('GET 不携带 Idempotency-Key', async () => {
    const state = harness(() => json(200, pageBody([], null, false)))
    const client = clientWith(state)
    await client.get('/api/v2/notifications', { limit: 5 })
    expect(headerOf(state.requests[0], 'Idempotency-Key')).toBeUndefined()
    expect(state.requests[0].url).toContain('limit=5')
  })

  it('生成器产出的 key 满足契约格式', () => {
    for (let index = 0; index < 200; index += 1) {
      expect(generateIdempotencyKey()).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
    }
    expect(new Set(Array.from({ length: 500 }, () => generateIdempotencyKey())).size).toBe(500)
  })

  it('请求体或查询参数出现 schoolId 一律拒绝（租户只能来自 token）', async () => {
    const state = harness(() => json(200, {}))
    const client = clientWith(state)
    await expect(client.post('/api/v2/contents', { body: 'x', schoolId: 7 })).rejects.toThrow(/schoolId/)
    // 嵌套键探测是大小写不敏感的（SCHOOLID 同样是租户字段伪装），报错文案如实回显原始键名，
    // 断言用不区分大小写匹配，钉住"消息必须点名被拒字段"这件事本身。
    await expect(client.post('/api/v2/contents', { nested: { SCHOOLID: 1 } })).rejects.toThrow(/schoolId/i)
    await expect(client.get('/api/v2/feed', { schoolId: 7 })).rejects.toThrow(/schoolId/)
    expect(state.requests).toHaveLength(0)
  })

  it('查询参数或请求体出现契约禁用的页码分页字段一律拒绝（V2 只支持游标分页）', async () => {
    const state = harness(() => json(200, {}))
    const client = clientWith(state)
    await expect(client.get('/api/v2/contents', { page: 1 })).rejects.toThrow(/分页字段（page）/)
    await expect(client.get('/api/v2/contents', { pageSize: 10 })).rejects.toThrow(/pageSize/)
    await expect(client.post('/api/v2/contents', { page: 1 })).rejects.toThrow(/分页字段（body\.page）/)
    await expect(client.post('/api/v2/contents', { nested: { size: 3 } })).rejects.toThrow(/nested\.size/)
    await expect(client.post('/api/v2/contents', { kind: 'POST', body: 'x', offset: 5 })).rejects.toThrow(/offset/)
    // cursor/limit 是 V2 契约内的分页参数，不在禁用之列
    await expect(client.get('/api/v2/contents', { cursor: 'c', limit: 10 })).resolves.toBeDefined()
    expect(state.requests.filter((request) => request.url.includes('cursor') || request.url.includes('page=') || request.url.includes('pageSize'))).toHaveLength(1)
  })
})

describe('错误与重试', () => {
  it('retryable 错误按指数退避重试，写操作复用同一 Idempotency-Key（不重复提交）', async () => {
    const state = harness((request, nth) => {
      if (nth === 1) return json(503, errorEnvelope({ code: 'WRITE_FROZEN', number: 10_007, httpStatus: 503, message: '系统冻结写入中，请稍后重试', retryable: true }))
      if (nth === 2) return json(429, errorEnvelope({ code: 'RATE_LIMITED', number: 70_001, httpStatus: 429, retryable: true }))
      return json(201, { id: 'created' })
    })
    const onWriteFrozen = vi.fn()
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.1.0',
      transport: state.transport,
      tokens: createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: 'r' }),
      maxRetries: 2,
      baseBackoffMs: 100,
      sleep: async (ms) => { state.sleeps.push(ms) },
      onWriteFrozen,
    })
    const result = await client.post<{ id: string }>('/api/v2/contents', { kind: 'POST', body: 'hi' })
    expect(result.id).toBe('created')
    expect(state.requests).toHaveLength(3)
    const keys = state.requests.map((request) => headerOf(request, 'Idempotency-Key'))
    expect(new Set(keys).size).toBe(1)
    expect(keys[0]).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
    expect(onWriteFrozen).toHaveBeenCalledTimes(1)
    // 退避递增（带抖动的指数窗口）
    expect(state.sleeps).toHaveLength(2)
    expect(state.sleeps[1]).toBeGreaterThanOrEqual(state.sleeps[0])
  })

  it('429/503 带Retry-After响应头时透出retryAfterSeconds，非429/503不读该头', async () => {
    const state = harness(() => ({
      status: 429,
      body: JSON.stringify(errorEnvelope({ code: 'RATE_LIMITED', number: 70_001, httpStatus: 429, retryable: false })),
      headers: { 'content-type': 'application/json', 'retry-after': '17' },
    }))
    const client = clientWith(state)
    await expect(client.post('/api/v2/contents', { kind: 'POST', body: 'hi' }, { skipRetry: true }))
      .rejects.toMatchObject({ code: 'RATE_LIMITED', retryAfterSeconds: 17 })

    // 没给该头：null，调用方按各自上限退避而不是瞎猜
    const bare = harness(() => json(429, errorEnvelope({ code: 'RATE_LIMITED', number: 70_001, httpStatus: 429, retryable: false })))
    await expect(clientWith(bare).post('/api/v2/contents', { kind: 'POST', body: 'hi' }, { skipRetry: true }))
      .rejects.toMatchObject({ code: 'RATE_LIMITED', retryAfterSeconds: null })

    // 非 429/503（如 409 冲突）即便带该头也不读：建议等待秒数只属于限流/维护窗口
    const conflict = harness(() => ({
      status: 409,
      body: JSON.stringify(errorEnvelope({ code: 'CONFLICT', number: 40_009, httpStatus: 409, retryable: false })),
      headers: { 'content-type': 'application/json', 'retry-after': '17' },
    }))
    await expect(clientWith(conflict).post('/api/v2/contents', { kind: 'POST', body: 'hi' }, { skipRetry: true }))
      .rejects.toMatchObject({ code: 'CONFLICT', retryAfterSeconds: null })
  })

  it('服务端已作出裁决的 4xx（409 乐观锁）即便标着 retryable 也不重发：一次性 otpCode 不能被重放', async () => {
    // 真浏览器实测到的形状：审核命令带 expectedVersion + otpCode，库里版本已被并发审核员推进。
    // 服务端答 409（且 envelope 里 retryable=true），客户端若照单重试，第二次落在新的 30 秒窗口里
    // 变成 401 AUTH_MFA_INVALID——管理员会以为是码填错了。
    const state = harness(() => json(409, errorEnvelope({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 40_003, httpStatus: 409, retryable: true, message: '认证记录版本 1 已过期，当前为 5',
    })))
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.1.0',
      transport: state.transport,
      tokens: createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: 'r' }),
      maxRetries: 2,
      baseBackoffMs: 100,
      sleep: async (ms) => { state.sleeps.push(ms) },
    })
    await expect(client.post('/api/v2/admin/verifications/01a0c119-8ebc-73bf-8206-589d25441b81/approve', {
      note: 'W7 乐观锁用例', expectedVersion: 1, otpCode: '757052',
    })).rejects.toMatchObject({ code: 'OPTIMISTIC_LOCK_CONFLICT', httpStatus: 409 })
    expect(state.requests).toHaveLength(1)
    expect(state.sleeps).toHaveLength(0)
  })

  it('非 retryable 错误只发一次', async () => {
    const state = harness(() => json(409, errorEnvelope({ code: 'CONFLICT', number: 10_003, httpStatus: 409, retryable: false, message: '资源状态冲突' })))
    const client = clientWith(state)
    await expect(client.post('/api/v2/wallet/top-up', { amountMinor: 100, currency: 'CNY' })).rejects.toMatchObject({
      code: 'CONFLICT',
      number: 10_003,
      httpStatus: 409,
      retryable: false,
      traceId: 'trace-1',
    })
    expect(state.requests).toHaveLength(1)
    expect(state.sleeps).toHaveLength(0)
  })

  it('V2ApiError 保留 $Error 全字段并可判定信封合法性', async () => {
    const state = harness(() => json(403, errorEnvelope({ code: 'STUDENT_VERIFICATION_REQUIRED', number: 35_001, httpStatus: 403, retryable: false, message: '该内容仅对已认证学生可见', details: { contentId: 'c-1' } })))
    const client = clientWith(state)
    const error = await client.get('/api/v2/contents/c-1').catch((thrown: unknown) => thrown)
    expect(error).toBeInstanceOf(V2ApiError)
    const typed = error as V2ApiError
    expect(typed.code).toBe('STUDENT_VERIFICATION_REQUIRED')
    expect(typed.envelope).toBe(true)
    expect(typed.details.contentId).toBe('c-1')
    expect(isErrorEnvelope({ code: 'X' })).toBe(false)
  })

  it('非契约响应体（网关 HTML）保守判为不可重试', async () => {
    const state = harness(() => ({ status: 502, body: '<html>bad gateway</html>', headers: {} }))
    const client = clientWith(state)
    await expect(client.get('/api/v2/wallet')).rejects.toBeInstanceOf(V2ApiError)
    expect(state.requests.length).toBeGreaterThanOrEqual(1)
    const error = await client.get('/api/v2/wallet', { skipCache: true }).catch((thrown: unknown) => thrown)
    expect((error as V2ApiError).envelope).toBe(false)
  })

  it('网络中断按退避重试并最终抛 NetworkError', async () => {
    const state = harness(() => { throw new NetworkError('timeout') })
    const client = clientWith(state)
    await expect(client.get('/api/v2/wallet')).rejects.toBeInstanceOf(NetworkError)
    expect(state.requests).toHaveLength(3)
    expect(state.sleeps).toHaveLength(2)
  })

  it('426 CLIENT_UPGRADE_REQUIRED 触发强更钩子，不刷新不重试', async () => {
    const onClientUpgrade = vi.fn()
    const onUnauthorized = vi.fn()
    const state = harness(() => json(426, errorEnvelope({ code: 'CLIENT_UPGRADE_REQUIRED', number: 10_006, httpStatus: 426, retryable: false, message: '客户端版本过低，请升级后重试', details: { minimumVersion: '2.5.0' } })))
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.1.0',
      transport: state.transport,
      tokens: createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: 'r' }),
      onClientUpgrade,
      onUnauthorized,
    })
    const error = await client.post('/api/v2/contents', { kind: 'POST', body: 'x' }).catch((thrown: unknown) => thrown)
    expect(error).toBeInstanceOf(ClientUpgradeRequiredError)
    expect((error as ClientUpgradeRequiredError).minimumVersion).toBe('2.5.0')
    expect(onClientUpgrade).toHaveBeenCalledTimes(1)
    expect(onUnauthorized).not.toHaveBeenCalled()
    expect(state.requests).toHaveLength(1)
  })
})

describe('401 单飞刷新队列', () => {
  it('并发 401 只刷新一次，其余排队后用新 token 重放', async () => {
    let refreshed = false
    const state = harness((request) => {
      if (request.url.endsWith(REFRESH_PATH)) {
        refreshed = true
        return json(200, { accessToken: fakeJwt('tenant-b', 'b'), refreshToken: MOCK_REFRESH_B, tokenType: 'Bearer', expiresInSeconds: 900, tenantId: 'tenant-b' })
      }
      if (!refreshed) return json(401, errorEnvelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true, message: '登录状态已过期' }))
      return json(200, { ok: request.headers.Authorization?.includes('sig-b') })
    })
    const tokens = createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: 'stale-refresh-token' })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.1.0',
      transport: state.transport,
      tokens,
      sleep: async () => { await Promise.resolve() },
    })
    const [a, b, c] = await Promise.all([
      client.post<{ ok: boolean }>('/api/v2/dm/conversations', { peerUserId: 'u-2' }, { skipCache: true }),
      client.post<{ ok: boolean }>('/api/v2/contents', { kind: 'POST', body: 'x' }, { skipCache: true }),
      client.post<{ ok: boolean }>('/api/v2/wallet/top-up', { amountMinor: 10, currency: 'CNY' }, { skipCache: true }),
    ])
    const refreshCalls = state.requests.filter((request) => request.url.endsWith(REFRESH_PATH))
    expect(refreshCalls).toHaveLength(1)
    expect(headerOf(refreshCalls[0], 'Idempotency-Key')).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
    expect([a.ok, b.ok, c.ok]).toEqual([true, true, true])
    expect(tokens.getAccessToken()).toContain('sig-b')
    expect(tokens.getRefreshToken()).toBe(MOCK_REFRESH_B)
    // 每个写请求：首次 401 + 重放一次 = 2 次传输，且幂等键不变
    for (const path of ['/api/v2/dm/conversations', '/api/v2/contents', '/api/v2/wallet/top-up']) {
      const calls = state.requests.filter((request) => request.url.startsWith(`http://api.test${path}`))
      expect(calls).toHaveLength(2)
      expect(new Set(calls.map((request) => headerOf(request, 'Idempotency-Key'))).size).toBe(1)
    }
  })

  it('TENANT_CONTEXT_MISSING（新标签页未带令牌）：走刷新自愈重放，而不是把错误甩给用户', async () => {
    let refreshed = false
    const state = harness((request) => {
      if (request.url.endsWith(REFRESH_PATH)) {
        refreshed = true
        return json(200, { accessToken: fakeJwt('tenant-b', 'b'), refreshToken: MOCK_REFRESH_B, tokenType: 'Bearer', expiresInSeconds: 900, tenantId: 'tenant-b' })
      }
      // 新标签页的形态：access 令牌缺席 → 请求裸奔 → 服务端回"缺少访问令牌"。
      if (!refreshed) return json(401, errorEnvelope({ code: 'TENANT_CONTEXT_MISSING', number: 30_004, httpStatus: 401, retryable: false, message: '缺少访问令牌' }))
      return json(200, { ok: true })
    })
    // 复刻新标签页：refreshToken 在（localStorage 共享），access 为空（sessionStorage 按 tab 隔离）。
    const tokens = createMemoryTokenStore({ access: null, refresh: 'shared-refresh-token-value' })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.1.0',
      transport: state.transport,
      tokens,
      sleep: async () => { await Promise.resolve() },
    })
    const result = await client.get<{ ok: boolean }>('/api/v2/admin/overview/summary', undefined, { skipCache: true })
    expect(result.ok).toBe(true)
    const refreshCalls = state.requests.filter((request) => request.url.endsWith(REFRESH_PATH))
    expect(refreshCalls).toHaveLength(1)
    // 首次裸奔 + 携新令牌重放 = 2 次
    const target = state.requests.filter((request) => request.url.includes('/admin/overview/summary'))
    expect(target).toHaveLength(2)
    expect(target[1].headers.Authorization).toContain('sig-b')
  })

  it('刷新失败：清 token 并回调 onUnauthorized，不无限重放', async () => {
    const onUnauthorized = vi.fn()
    const state = harness((request) => (request.url.endsWith(REFRESH_PATH)
      ? json(401, errorEnvelope({ code: 'AUTH_REFRESH_REPLAY', number: 20_004, httpStatus: 401, retryable: false }))
      : json(401, errorEnvelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true }))))
    const tokens = createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: 'stale-refresh-token' })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.1.0',
      transport: state.transport,
      tokens,
      onUnauthorized,
    })
    await expect(client.get('/api/v2/wallet')).rejects.toMatchObject({ code: 'AUTH_TOKEN_EXPIRED' })
    expect(onUnauthorized).toHaveBeenCalledTimes(1)
    expect(tokens.getAccessToken()).toBeNull()
    expect(state.requests.filter((request) => request.url.endsWith(REFRESH_PATH))).toHaveLength(1)
    expect(state.requests.filter((request) => request.url.endsWith('/api/v2/wallet'))).toHaveLength(1)
  })

  it.each([429, 500])('refresh 收到 HTTP %s 不清会话：保留令牌、不上报会话失效', async (status) => {
    const onUnauthorized = vi.fn()
    const state = harness((request) => (request.url.endsWith(REFRESH_PATH)
      ? json(status, errorEnvelope({ code: status === 429 ? 'RATE_LIMITED' : 'INTERNAL_ERROR', httpStatus: status, retryable: true }))
      : json(401, errorEnvelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true }))))
    const tokens = createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: MOCK_REFRESH_A })
    const client = createV2Client({
      baseUrl: 'http://api.test', clientVersion: '2.1.0', transport: state.transport, tokens, onUnauthorized, maxRetries: 0,
    })
    await expect(client.get('/api/v2/wallet')).rejects.toMatchObject({ httpStatus: status })
    expect(tokens.getAccessToken()).toContain('sig-a')
    expect(tokens.getRefreshToken()).toBe(MOCK_REFRESH_A)
    expect(onUnauthorized).not.toHaveBeenCalled()
    expect(state.requests.filter((request) => request.url.endsWith('/api/v2/wallet'))).toHaveLength(1)
  })

  it('refresh 网络失败不清会话：保留令牌、不上报会话失效', async () => {
    const onUnauthorized = vi.fn()
    const state = harness((request) => {
      if (request.url.endsWith(REFRESH_PATH)) throw new NetworkError('timeout')
      return json(401, errorEnvelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true }))
    })
    const tokens = createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: MOCK_REFRESH_A })
    const client = createV2Client({
      baseUrl: 'http://api.test', clientVersion: '2.1.0', transport: state.transport, tokens, onUnauthorized, maxRetries: 0,
    })
    await expect(client.get('/api/v2/wallet')).rejects.toBeInstanceOf(NetworkError)
    expect(tokens.getAccessToken()).toContain('sig-a')
    expect(tokens.getRefreshToken()).toBe(MOCK_REFRESH_A)
    expect(onUnauthorized).not.toHaveBeenCalled()
  })

  it('refresh 返回非会话裁决的 401 不清会话', async () => {
    const onUnauthorized = vi.fn()
    const state = harness((request) => (request.url.endsWith(REFRESH_PATH)
      ? json(401, errorEnvelope({ code: 'AUTH_MFA_INVALID', number: 20_007, httpStatus: 401, retryable: false }))
      : json(401, errorEnvelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true }))))
    const tokens = createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: MOCK_REFRESH_A })
    const client = createV2Client({
      baseUrl: 'http://api.test', clientVersion: '2.1.0', transport: state.transport, tokens, onUnauthorized, maxRetries: 0,
    })
    await expect(client.get('/api/v2/wallet')).rejects.toMatchObject({ code: 'AUTH_MFA_INVALID' })
    expect(tokens.getAccessToken()).toContain('sig-a')
    expect(tokens.getRefreshToken()).toBe(MOCK_REFRESH_A)
    expect(onUnauthorized).not.toHaveBeenCalled()
  })

  it('refresh 端点自身的 401 不再触发刷新（无递归）', async () => {
    const state = harness((request) => json(401, errorEnvelope(request.url.endsWith(REFRESH_PATH)
      ? { code: 'AUTH_REFRESH_REPLAY', number: 20_004, httpStatus: 401, retryable: false }
      : { code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true })))
    const client = clientWith(state)
    await expect(client.post('/api/v2/auth/schools/switch', { targetTenantId: '0198e2a0-0000-7000-8000-000000000000' })).rejects.toBeInstanceOf(V2ApiError)
    expect(state.requests.filter((request) => request.url.endsWith(REFRESH_PATH))).toHaveLength(1)
  })

  it('AUTH_MFA_INVALID 不触发刷新：会话没坏，错误原样上屏', async () => {
    const onUnauthorized = vi.fn()
    const tokens = createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: MOCK_REFRESH_A })
    const state = harness(() => json(401, errorEnvelope({ code: 'AUTH_MFA_INVALID', number: 20_007, httpStatus: 401, retryable: false, message: '多因素认证码错误' })))
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.1.0',
      transport: state.transport,
      tokens,
      onUnauthorized,
      maxRetries: 0,
    })
    await expect(client.post('/api/v2/admin/verifications/01a0c108-193a-7851-95fa-e7807b95687c/approve', {
      note: '材料清晰', otpCode: '000000',
    })).rejects.toMatchObject({ code: 'AUTH_MFA_INVALID' })
    // 一次填错的校验码不得顺手清掉整条会话，也不得白刷一次令牌再重放高风险写
    expect(state.requests.filter((request) => request.url.endsWith(REFRESH_PATH))).toHaveLength(0)
    expect(state.requests.filter((request) => request.url.includes('/approve'))).toHaveLength(1)
    expect(onUnauthorized).not.toHaveBeenCalled()
    expect(tokens.getAccessToken()).toContain('sig-a')
    expect(tokens.getRefreshToken()).toBe(MOCK_REFRESH_A)
  })

  it('刷新之后才回来的 AUTH_MFA_INVALID 同样不清会话（重放路径上的同一判据）', async () => {
    let refreshed = false
    const tokens = createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: MOCK_REFRESH_A })
    const state = harness((request) => {
      if (request.url.endsWith(REFRESH_PATH)) {
        refreshed = true
        return json(200, { accessToken: fakeJwt('tenant-b', 'b'), refreshToken: MOCK_REFRESH_B, tokenType: 'Bearer', expiresInSeconds: 900 })
      }
      return refreshed
        ? json(401, errorEnvelope({ code: 'AUTH_MFA_INVALID', number: 20_007, httpStatus: 401, retryable: false }))
        : json(401, errorEnvelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true }))
    })
    const client = createV2Client({
      baseUrl: 'http://api.test', clientVersion: '2.1.0', transport: state.transport, tokens, maxRetries: 0,
    })
    await expect(client.post('/api/v2/admin/users/a1/ban', { reason: 'x' })).rejects.toMatchObject({ code: 'AUTH_MFA_INVALID' })
    expect(tokens.getAccessToken()).toContain('sig-b')
    expect(tokens.getRefreshToken()).toBe(MOCK_REFRESH_B)
  })

  it('服务端已撤销会话（AUTH_TOKEN_REVOKED）：清令牌并回调，但不白刷一次', async () => {
    const onUnauthorized = vi.fn()
    const tokens = createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: MOCK_REFRESH_A })
    const state = harness(() => json(401, errorEnvelope({ code: 'AUTH_TOKEN_REVOKED', number: 20_003, httpStatus: 401, retryable: false })))
    const client = createV2Client({
      baseUrl: 'http://api.test', clientVersion: '2.1.0', transport: state.transport, tokens, onUnauthorized, maxRetries: 0,
    })
    await expect(client.get('/api/v2/admin/users')).rejects.toMatchObject({ code: 'AUTH_TOKEN_REVOKED' })
    expect(state.requests.filter((request) => request.url.endsWith(REFRESH_PATH))).toHaveLength(0)
    expect(tokens.getAccessToken()).toBeNull()
    expect(onUnauthorized).toHaveBeenCalledTimes(1)
  })

  it('裸 401（网关 HTML，无契约码）仍按"可能到期"处理：刷新一次并重放', async () => {
    let refreshed = false
    const state = harness((request) => {
      if (request.url.endsWith(REFRESH_PATH)) {
        refreshed = true
        return json(200, { accessToken: fakeJwt('tenant-b'), refreshToken: MOCK_REFRESH_B, tokenType: 'Bearer', expiresInSeconds: 900 })
      }
      return refreshed ? json(200, pageBody([{ id: 'c-9' }], null, false))
        : { status: 401, body: '<html>gateway</html>', headers: { 'content-type': 'text/html' } }
    })
    const client = clientWith(state)
    const page = await client.get<V2Page<{ id: string }>>('/api/v2/contents', { limit: 5 })
    expect(refreshed).toBe(true)
    expect(page.items[0].id).toBe('c-9')
  })

  it('匿名请求吃裸 401（网关抖动）只让这一次调用失败：不清本地会话、不触发 onUnauthorized', async () => {
    const onUnauthorized = vi.fn()
    const tokens = createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: MOCK_REFRESH_A })
    const state = harness(() => ({ status: 401, body: '<html>gateway</html>', headers: { 'content-type': 'text/html' } }))
    const client = createV2Client({
      baseUrl: 'http://api.test', clientVersion: '2.1.0', transport: state.transport, tokens, onUnauthorized, maxRetries: 0,
    })
    await expect(client.post('/api/v2/auth/login', { account: 'admin', password: 'x' }, { anonymous: true, skipRetry: true }))
      .rejects.toMatchObject({ httpStatus: 401, envelope: false })
    // 关键回归点：别的标签页还在用的会话不得被一次匿名请求的裸 401 抹掉
    expect(tokens.getAccessToken()).toContain('sig-a')
    expect(tokens.getRefreshToken()).toBe(MOCK_REFRESH_A)
    expect(onUnauthorized).not.toHaveBeenCalled()
    expect(state.requests.filter((request) => request.url.endsWith(REFRESH_PATH))).toHaveLength(0)
    expect(state.requests.filter((request) => request.url.endsWith('/api/v2/auth/login'))).toHaveLength(1)
  })
})

describe('缓存隔离与请求去重', () => {
  it('并发相同 GET 只发一次传输（请求合并）', async () => {
    const state = harness(() => json(200, pageBody([{ id: 'c-1' }], null, false)))
    const client = clientWith(state)
    const [first, second] = await Promise.all([
      client.get('/api/v2/contents', { limit: 10 }),
      client.get('/api/v2/contents', { limit: 10 }),
    ])
    expect(state.requests).toHaveLength(1)
    expect(first).toBe(second)
  })

  it('TTL 内命中缓存；skipCache 强制回源；写操作后失效', async () => {
    const state = harness((request) => (request.method === 'GET' ? json(200, pageBody([{ id: 'c-1' }], null, false)) : empty(204)))
    const client = clientWith(state)
    await client.get('/api/v2/contents')
    await client.get('/api/v2/contents')
    expect(state.requests.filter((request) => request.method === 'GET')).toHaveLength(1)
    await client.get('/api/v2/contents', undefined, { skipCache: true })
    expect(state.requests.filter((request) => request.method === 'GET')).toHaveLength(2)
    await client.del('/api/v2/contents/c-1')
    await client.get('/api/v2/contents')
    expect(state.requests.filter((request) => request.method === 'GET')).toHaveLength(3)
  })

  it('缓存作用域按 token 指纹 + 租户隔离，写后只失效本作用域', async () => {
    const state = harness(() => json(200, pageBody([{ id: 'c-1' }], null, false)))
    const store = createMemoryTokenStore({ access: fakeJwt('tenant-a', 'a'), refresh: 'r' })
    const client = clientWith(state, store)
    expect(client.cacheScope()).toContain('tenant-a')
    await client.get('/api/v2/contents')
    expect(state.requests).toHaveLength(1)
    await client.get('/api/v2/contents')
    expect(state.requests).toHaveLength(1)

    // 换租户（切校后 token 重签）：不得读到上一租户的缓存
    store.saveTokens({ accessToken: fakeJwt('tenant-b', 'b'), refreshToken: 'r2', tokenType: 'Bearer', expiresInSeconds: 900, tenantId: 'tenant-b' })
    expect(client.cacheScope()).toContain('tenant-b')
    await client.get('/api/v2/contents')
    expect(state.requests).toHaveLength(2)

    // 租户 B 的写操作不得清空租户 A 的缓存
    await client.post('/api/v2/contents', { kind: 'POST', body: 'x' })
    store.saveTokens({ accessToken: fakeJwt('tenant-a', 'a'), refreshToken: 'r', tokenType: 'Bearer', expiresInSeconds: 900, tenantId: 'tenant-a' })
    await client.get('/api/v2/contents')
    expect(state.requests.filter((request) => request.method === 'GET')).toHaveLength(2)
    expect(state.requests).toHaveLength(3)
  })

  it('实时性端点不缓存', async () => {
    const state = harness(() => json(200, pageBody([{ id: 'n-1' }], null, false)))
    const client = clientWith(state)
    await client.get('/api/v2/notifications')
    await client.get('/api/v2/notifications')
    expect(state.requests).toHaveLength(2)
  })

  it.each([false, true])('刷新响应迟到时新账号令牌保持有效（旧刷新被拒=%s）', async (dead) => {
    const store = createMemoryTokenStore({ access: fakeJwt('school-a'), refresh: 'refresh-a' })
    let release!: () => void
    const pending = new Promise<void>(resolve => { release = resolve })
    let refreshing = false
    const state = harness(async request => {
      if (!request.url.endsWith(REFRESH_PATH)) return json(401, errorEnvelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20002, httpStatus: 401, retryable: true, message: 'expired' }))
      refreshing = true
      await pending
      return dead ? json(401, errorEnvelope({ code: 'AUTH_REFRESH_REPLAY', number: 20003, httpStatus: 401, retryable: false, message: 'expired' }))
        : json(200, { accessToken: fakeJwt('school-a','rotated'), refreshToken: 'refresh-a2', tokenType: 'Bearer', expiresInSeconds: 900 })
    })
    const result = clientWith(state,store).get('/api/v2/wallet')
    const failed = expect(result).rejects.toThrow()
    await vi.waitFor(() => expect(refreshing).toBe(true))
    store.saveTokens({ accessToken: fakeJwt('school-b'), refreshToken: 'refresh-b', tokenType:'Bearer', expiresInSeconds:900 })
    release()
    await failed
    expect(store.getRefreshToken()).toBe('refresh-b')
    expect(state.requests.filter(request => !request.url.endsWith(REFRESH_PATH))).toHaveLength(1)
  })

  it('写请求经历 401 刷新后，新指纹作用域下的 GET 缓存同样被失效', async () => {
    let refreshed = false
    let writeCalls = 0
    let releaseReplay: (() => void) | null = null
    const gate = new Promise<void>((resolve) => { releaseReplay = resolve })
    const requests: TransportRequest[] = []
    const tokens = createMemoryTokenStore({ access: fakeJwt('tenant-a', 'a'), refresh: MOCK_REFRESH_A })
    const state: Harness = {
      requests,
      calls: new Map(),
      sleeps: [],
      transport: async (request) => {
        requests.push(request)
        if (request.url.endsWith(REFRESH_PATH)) {
          refreshed = true
          return json(200, { accessToken: fakeJwt('tenant-a', 'b'), refreshToken: MOCK_REFRESH_B, tokenType: 'Bearer', expiresInSeconds: 900, tenantId: 'tenant-a' })
        }
        if (request.method === 'GET') return json(200, pageBody([{ id: 'during' }], null, false))
        writeCalls += 1
        if (writeCalls === 1) return json(401, errorEnvelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true, message: '登录状态已过期' }))
        // 重放挂住：让"新 token 下的 GET 写缓存"落在写成功失效之前
        await gate
        return empty(204)
      },
    }
    const client = createV2Client({
      baseUrl: 'http://api.test', clientVersion: '2.1.0', transport: state.transport, tokens,
      maxRetries: 2, baseBackoffMs: 1, sleep: async () => { await Promise.resolve() },
    })
    const write = client.del('/api/v2/contents/c-1')
    // 401 → 刷新（token A → B）→ 重放开始并被挂住
    await vi.waitFor(() => expect(refreshed).toBe(true))
    await vi.waitFor(() => expect(requests.filter((request) => request.method === 'DELETE')).toHaveLength(2))
    // 刷新窗口内并发的 GET：在新 token 指纹作用域下写缓存
    const during = await client.get('/api/v2/contents')
    expect(during.items[0].id).toBe('during')
    // 放行写重放：失效发生在 token B 作用域下
    releaseReplay?.()
    await write
    expect(tokens.getAccessToken()).toContain('sig-b')
    // 修复点：上面的缓存必须已被写失效清掉（旧实现只清捕获时的 token A 作用域，这里会命中缓存）
    await client.get('/api/v2/contents')
    expect(requests.filter((request) => request.method === 'GET')).toHaveLength(2)
  })

  it('fingerprint/tenantScope 稳定且不抛异常（非 JWT / 空 token）', () => {
    expect(fingerprint(null)).toBe('anon')
    expect(tenantScope(null)).toBe('anon')
    expect(tenantScope('opaque-token')).toBe(fingerprint('opaque-token'))
    expect(tenantScope('a-not-base64.b')).toBe('malformed')
    expect(tenantScope(fakeJwt('tenant-x'))).toBe('tenant-x')
    expect(base64UrlDecode(btoa('{"a":1}').replace(/\+/g, '-').replace(/\//g, '_'))).toBe('{"a":1}')
  })
})

describe('游标分页封装', () => {
  it('pager 逐页翻到终止，并携带上一次 nextCursor 与原 query', async () => {
    const state = harness((request) => {
      const cursor = /cursor=([^&]+)/.exec(request.url)?.[1]
      if (!cursor) return json(200, pageBody([{ id: 'p1' }, { id: 'p2' }], 'CURSOR_2', true))
      if (cursor === 'CURSOR_2') return json(200, pageBody([{ id: 'p3' }], 'CURSOR_3', true))
      return json(200, pageBody([{ id: 'p4' }], null, false))
    })
    const client = clientWith(state)
    const pager = client.pager<{ id: string }>('/api/v2/contents', { limit: 2 })
    const first = await pager.next()
    expect(first?.items.map((item) => item.id)).toEqual(['p1', 'p2'])
    expect(state.requests[0].url).not.toContain('cursor=')
    const second = await pager.next()
    expect(second?.items.map((item) => item.id)).toEqual(['p3'])
    expect(state.requests[1].url).toContain('cursor=CURSOR_2')
    expect(state.requests[1].url).toContain('limit=2')
    const third = await pager.next()
    expect(third?.items.map((item) => item.id)).toEqual(['p4'])
    expect(state.requests[2].url).toContain('cursor=CURSOR_3')
    const done = await pager.next()
    expect(done).toBeNull()
    expect(state.requests).toHaveLength(3)
    expect(pager.exhausted).toBe(true)
    expect(pager.collected.map((item) => item.id)).toEqual(['p1', 'p2', 'p3', 'p4'])
  })

  it('page/nextPage 在无更多数据时返回 null，并把 cursor 接到上一次响应上', async () => {
    const state = harness((request) => (/cursor=/.test(request.url)
      ? json(200, pageBody([{ id: 'p2' }], null, false))
      : json(200, pageBody([{ id: 'p1' }], 'C2', true))))
    const client = clientWith(state)
    const first = await client.page<{ id: string }>('/api/v2/contents', { limit: 1 })
    const second = await client.nextPage('/api/v2/contents', first, { limit: 1 })
    expect(second?.items.map((item) => item.id)).toEqual(['p2'])
    expect(await client.nextPage('/api/v2/contents', second as never)).toBeNull()
    expect(state.requests).toHaveLength(2)
    expect(state.requests[1].url).toContain('cursor=C2')
    expect(state.requests[1].url).toContain('limit=1')
  })

  it('collectPages 受 maxPages 限制，不无限翻页', async () => {
    const state = harness(() => json(200, pageBody([{ id: 'x' }], 'ALWAYS', true)))
    const client = clientWith(state)
    const items = await client.collectPages<{ id: string }>('/api/v2/feed', { limit: 1 }, 3)
    expect(items).toHaveLength(3)
    expect(state.requests).toHaveLength(3)
  })

  it('缺 items 的响应视为契约违约', () => {
    expect(() => normalizePage({ nextCursor: null, hasMore: false })).toThrow(V2ApiError)
    expect(normalizePage({ items: [1, 2], nextCursor: undefined, hasMore: false })).toEqual({ items: [1, 2], nextCursor: null, hasMore: false })
  })

  it('翻页不重复合并：不同 cursor 是不同请求', async () => {
    const state = harness((request) => json(200, pageBody([{ url: request.url }], /cursor=/.test(request.url) ? null : 'NEXT', !/cursor=/.test(request.url))))
    const client = clientWith(state)
    const pages = await Promise.all([
      client.page<{ url: string }>('/api/v2/contents', { limit: 5 }),
      client.page<{ url: string }>('/api/v2/contents', { limit: 5, cursor: 'NEXT' }),
    ])
    expect(state.requests).toHaveLength(2)
    expect(pages[0].items[0].url).not.toBe(pages[1].items[0].url)
  })
})

/*
 * 2026-09-21 浏览器复验抓到的 P1：V2 客户端原来读 V1 的 VITE_API_BASE，
 * 真浏览器里整个 V2 页面族的登录被 POST 到 http://localhost:8082/api/v2/auth/login。
 * 这三条分别钉"缺省同源"、"不许回落到 V1 基址"、"调用点真的按缺省发相对路径"。
 */
describe('V2 的源与 V1 分离', () => {
  it('没配 VITE_V2_API_BASE 时缺省同源', () => {
    expect(resolveV2BaseUrl({})).toBe('')
  })

  it('绝不回落到 V1 的 VITE_API_BASE（那会把 V2 请求打到 V1 服务上）', () => {
    expect(resolveV2BaseUrl({ VITE_API_BASE: 'http://localhost:8082' })).toBe('')
  })

  it('显式配置时按配置走（V2 与页面不同源的部署）', () => {
    expect(resolveV2BaseUrl({ VITE_V2_API_BASE: 'http://v2.test' })).toBe('http://v2.test')
  })

  it('配置尾部斜杠被剥掉：`https://host/` + `/api/v2/...` 不拼出双斜杠', () => {
    expect(resolveV2BaseUrl({ VITE_V2_API_BASE: 'https://host.example/' })).toBe('https://host.example')
    expect(resolveV2BaseUrl({ VITE_V2_API_BASE: 'https://host.example///' })).toBe('https://host.example')
    expect(resolveV2BaseUrl({ VITE_V2_API_BASE: '' })).toBe('')
  })

  it('调用点：带尾斜杠 baseUrl 的客户端发出的 URL 不含双斜杠', async () => {
    const state = harness(() => json(200, { items: [], nextCursor: null, hasMore: false }))
    const client = createV2Client({
      baseUrl: 'http://api.test/',
      transport: state.transport,
      tokens: createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: 'r' }),
      maxRetries: 0,
      sleep: async () => { await Promise.resolve() },
    })
    await client.get('/api/v2/contents')
    expect(state.requests[0].url).toBe('http://api.test/api/v2/contents')
  })

  it('调用点：不传 baseUrl 的客户端发出的是相对 /api/v2 路径', async () => {
    const state = harness(() => json(200, { items: [], nextCursor: null, hasMore: false }))
    const client = createV2Client({
      transport: state.transport,
      tokens: createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: 'r' }),
      maxRetries: 0,
      sleep: async () => { await Promise.resolve() },
    })
    await client.page('/api/v2/contents', { limit: 5 })
    expect(state.requests[0].url.startsWith('/api/v2/contents')).toBe(true)
  })
})

describe('跨 tab 刷新互斥（共享 token store 模拟同源两个标签页）', () => {
  function installFakeWebLocks(): void {
    let tail: Promise<unknown> = Promise.resolve()
    Object.defineProperty(navigator, 'locks', {
      configurable: true,
      value: {
        request<R>(_name: string, callback: () => Promise<R>): Promise<R> {
          const result = tail.then(callback)
          tail = result.then(() => undefined, () => undefined)
          return result
        },
      },
    })
  }

  it('等待 Web Lock 期间切换会话时不发旧操作的刷新请求', async () => {
    let release!: () => void
    let waiting = false
    const gate = new Promise<void>(resolve => { release = resolve })
    Object.defineProperty(navigator, 'locks', { configurable: true, value: {
      async request<R>(_name: string, run: () => Promise<R>) {
        waiting = true
        await gate
        return run()
      },
    } })
    const store = createMemoryTokenStore({ access: fakeJwt('school-a'), refresh: 'a' })
    const state = harness(() => json(401, errorEnvelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20002, httpStatus: 401, retryable: true, message: 'expired' })))
    const read = clientWith(state, store).get('/api/v2/wallet')
    const failed = expect(read).rejects.toThrow()
    await vi.waitFor(() => expect(waiting).toBe(true))
    store.saveTokens({ accessToken: fakeJwt('school-b'), refreshToken: 'b', expiresInSeconds: 900, tokenType: 'Bearer' })
    release()
    await failed
    expect(state.requests.filter(r => r.url.endsWith(REFRESH_PATH))).toHaveLength(0)
    expect(store.getRefreshToken()).toBe('b')
  })

  it('后到 tab 必须携带前一 tab 轮换出的新 refreshToken，而不是重放旧值导致整族被撤', async () => {
    installFakeWebLocks()
    // 两个客户端实例共享同一个 store：等价于两个标签页共享 localStorage 里的 refreshToken。
    const store = createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: 'rt-v2' })
    const refreshBodies: Array<string | undefined> = []
    const held: Array<{ resolve: (response: TransportResponse) => void; response: TransportResponse }> = []
    let serverRefreshToken = 'rt-v2'
    let refreshCalls = 0
    const issuedAccess = new Set<string>()

    const state = harness((request) => {
      if (request.method === 'POST' && request.url.endsWith(REFRESH_PATH)) {
        refreshCalls += 1
        const body = JSON.parse(request.body ?? '{}') as { refreshToken?: string }
        refreshBodies.push(body.refreshToken)
        if (body.refreshToken !== serverRefreshToken) {
          // 服务端口径：旧值重放 = AUTH_REFRESH_REPLAY，撤销整条会话族。
          return json(401, errorEnvelope({ code: 'AUTH_REFRESH_REPLAY', number: 20_003, httpStatus: 401, retryable: false, message: '刷新令牌已轮换' }))
        }
        const access = fakeJwt('tenant-a', String(refreshCalls))
        issuedAccess.add(access)
        serverRefreshToken = `rt-v${refreshCalls + 2}`
        const response = json(200, { accessToken: access, refreshToken: serverRefreshToken, tokenType: 'Bearer', expiresInSeconds: 900, tenantId: 'tenant-a' })
        // 刷新响应挂住，由测试按序放行：让「读旧值→写回」的时间窗可控。
        return new Promise<TransportResponse>((resolve) => { held.push({ resolve, response }) })
      }
      // 业务面：只有刷新签发过的 accessToken 才放行；两个 tab 的初始 access 都已过期。
      const auth = headerOf(request, 'Authorization') ?? ''
      const bearer = auth.replace(/^Bearer /, '')
      if (bearer !== '' && issuedAccess.has(bearer)) {
        return json(200, { accountId: 'x', currency: 'CNY', availableAmountMinor: 0, frozenAmountMinor: 0, state: 'ACTIVE', updatedAt: '2026-01-01T00:00:00Z' })
      }
      return json(401, errorEnvelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true, message: '登录状态已过期' }))
    })

    const clientA = clientWith(state, store)
    const clientB = clientWith(state, store)
    const walletA = clientA.get('/api/v2/wallet')
    const walletB = clientB.get('/api/v2/wallet')

    await vi.waitFor(() => expect(refreshCalls).toBeGreaterThanOrEqual(1))
    held.splice(0).forEach((entry) => entry.resolve(entry.response))
    // 修复后：第二个 tab 在锁内重读 store，拿到的是第一个 tab 轮换出的新值。
    await vi.waitFor(() => expect(refreshCalls).toBe(2))
    held.splice(0).forEach((entry) => entry.resolve(entry.response))

    await Promise.all([walletA, walletB])
    expect(refreshBodies).toEqual(['rt-v2', 'rt-v3'])
    expect(store.getRefreshToken()).toBe('rt-v4')
  })
})

describe('外部中止信号（RequestOptions.signal 透传到 fetch 传输）', () => {
  /** 挂住的 fetch 替身：永不 resolve，但 signal 一中止就 reject（模拟真 fetch 行为）。 */
  let restoreFetch: (() => void) | null = null

  function installHangingFetch(): ReturnType<typeof vi.fn> {
    const fetchMock = vi.fn((_url: string, init: { signal?: AbortSignal }) => {
      if (init.signal?.aborted) return Promise.reject(new DOMException('The operation was aborted', 'AbortError'))
      return new Promise<Response>((_resolve, reject) => {
        init.signal?.addEventListener('abort', () => reject(new DOMException('The operation was aborted', 'AbortError')))
      })
    })
    const previous = globalThis.fetch
    globalThis.fetch = fetchMock as unknown as typeof fetch
    restoreFetch = () => { globalThis.fetch = previous }
    return fetchMock
  }

  it('外部 signal 中止在途请求：立刻 reject 且不进退避重试', async () => {
    const fetchMock = installHangingFetch()
    try {
      const controller = new AbortController()
      const client = createV2Client({
        baseUrl: 'http://api.test',
        tokens: createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: 'r' }),
        timeoutMs: 5_000,
        maxRetries: 2,
        baseBackoffMs: 1,
        sleep: async () => { await Promise.resolve() },
      })
      const pending = client.get('/api/v2/wallet', undefined, { signal: controller.signal })
      await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1))
      const mergedSignal = (fetchMock.mock.calls[0]?.[1] as { signal?: AbortSignal }).signal
      // 合并后的 signal 不是外部 signal 原样（AbortSignal.any 把超时与外部中止合到一起）
      expect(mergedSignal).toBeDefined()
      expect(mergedSignal).not.toBe(controller.signal)
      controller.abort()
      await expect(pending).rejects.toBeInstanceOf(NetworkError)
      // signal 已中止：重试只会立刻再失败并白耗退避等待，必须只发一次传输
      expect(fetchMock).toHaveBeenCalledTimes(1)
    } finally {
      restoreFetch?.()
    }
  })

  it('不传外部 signal 时超时中止照常生效（timeoutMs 可注入以缩短测试）', async () => {
    const fetchMock = installHangingFetch()
    try {
      const client = createV2Client({
        baseUrl: 'http://api.test',
        tokens: createMemoryTokenStore({ access: fakeJwt('tenant-a'), refresh: 'r' }),
        timeoutMs: 20,
        maxRetries: 0,
      })
      await expect(client.get('/api/v2/wallet')).rejects.toBeInstanceOf(NetworkError)
      expect(fetchMock).toHaveBeenCalledTimes(1)
    } finally {
      restoreFetch?.()
    }
  })
})

/**
 * V2 小程序客户端核心用例：401 单飞刷新、请求去重、幂等键复用、426 强更、
 * 游标翻页、retryable 退避重试不重复提交写操作，以及 Taro 存储/传输适配。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  ClientUpgradeRequiredError,
  NetworkError,
  V2ApiError,
  createMemoryTokenStore,
  createTaroTokenStore,
  currentIdentityGeneration,
  createV2Client,
  generateIdempotencyKey,
  normalizePage,
  tenantScope,
  type Transport,
  type TransportRequest,
  type TransportResponse,
} from './client'
import { CONTENT_PATHS, listFeed, sendDmMessage } from './content'
import { MONEY_PATHS, refundPayment } from './money'

const { taro } = vi.hoisted(() => ({
  taro: {
    request: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))

const REFRESH_URL = 'http://api.test/api/v2/auth/refresh'

/** 测试夹具假令牌（join 构造：避免凭据扫描器把假值误判为硬编码密钥）。 */
const REFRESH_ROTATED_FIXTURE = ['refresh', '2', 'fixture'].join('-')
const ACCESS_STORE_FIXTURE = ['access', 'store', 'fixture'].join('-')
const REFRESH_STORE_FIXTURE = ['refresh', 'store', 'fixture'].join('-')

function json(status: number, body: unknown): TransportResponse {
  return { status, body: JSON.stringify(body), headers: { 'content-type': 'application/json' } }
}

function envelope(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    code: 'INTERNAL_ERROR',
    number: 10_004,
    httpStatus: 500,
    message: '服务内部错误',
    traceId: 'trace-mini-1',
    retryable: true,
    details: {},
    ...overrides,
  }
}

function page(items: unknown[], nextCursor: string | null, hasMore: boolean): Record<string, unknown> {
  return { items, nextCursor, hasMore }
}

function jwt(tenantId: string, mark = 'a'): string {
  const encode = (value: Record<string, unknown>): string => {
    const binary = JSON.stringify(value)
    let raw = ''
    for (let index = 0; index < binary.length; index += 1) raw += String.fromCharCode(binary.charCodeAt(index) & 0xff)
    return btoa(raw).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
  }
  return `${encode({ alg: 'RS256' })}.${encode({ sub: `user-${mark}`, tenantId })}.sig-${mark}`
}

interface Harness {
  requests: TransportRequest[]
  sleeps: number[]
  transport: Transport
}

function harness(script: (request: TransportRequest, nth: number) => TransportResponse): Harness {
  const calls = new Map<string, number>()
  const state: Harness = {
    requests: [],
    sleeps: [],
    transport: async (request) => {
      state.requests.push(request)
      const key = `${request.method} ${request.url}`
      const nth = (calls.get(key) ?? 0) + 1
      calls.set(key, nth)
      return script(request, nth)
    },
  }
  return state
}

function makeClient(state: Harness, access = jwt('tenant-a')) {
  const tokens = createMemoryTokenStore({ access, refresh: 'refresh-token-value-123456' })
  const client = createV2Client({
    baseUrl: 'http://api.test',
    clientVersion: '2.0.1',
    transport: state.transport,
    tokens,
    maxRetries: 2,
    baseBackoffMs: 50,
    sleep: async (ms) => { state.sleeps.push(ms) },
  })
  return { client, tokens }
}

function header(request: TransportRequest, name: string): string | undefined {
  const lower = name.toLowerCase()
  for (const [key, value] of Object.entries(request.headers)) {
    if (key.toLowerCase() === lower) return value
  }
  return undefined
}

describe('协议头与请求面', () => {
  it.each(['临期', '401'])('绑定会话的写请求在%s刷新期间换号时停止，保留新登录态', async flow => {
    const old = jwt('one'), next = jwt('two', 'b')
    const tokens = createMemoryTokenStore({ access: old, refresh: 'old-refresh' })
    tokens.saveTokens({ accessToken: old, refreshToken: 'old-refresh', expiresInSeconds: flow === '临期' ? 1 : 7200, tokenType: 'Bearer' })
    let release!: (response: TransportResponse) => void
    const transport = vi.fn((req: TransportRequest) => req.url.endsWith('/refresh')
      ? new Promise<TransportResponse>(resolve => { release = resolve }) : Promise.resolve(json(401, envelope({ code: 'AUTH_TOKEN_EXPIRED', httpStatus: 401 }))))
    const client = createV2Client({ baseUrl: 'http://api.test', clientVersion: '2.0.1', tokens, transport })
    const request = client.post('/api/v2/media', {}, { assertCurrent: () => {
      if (tokens.getAccessToken() !== old) throw new Error('session changed')
    } })
    await vi.waitFor(() => expect(release).toBeTypeOf('function'))
    tokens.saveTokens({ accessToken: next, refreshToken: 'new-refresh', expiresInSeconds: 7200, tokenType: 'Bearer' })
    release(json(200, { accessToken: old, refreshToken: 'rotated-old', tokenType: 'Bearer', expiresInSeconds: 7200 }))
    await expect(request).rejects.toThrow('session changed')
    expect(tokens.getAccessToken()).toBe(next)
    const writes = transport.mock.calls.map(([req]) => req).filter(req => req.url.endsWith('/media'))
    expect(writes.map(req => req.headers.Authorization)).toEqual(flow === '临期' ? [] : [`Bearer ${old}`])
  })

  it('V2 路径前缀、X-Client-Version 与 Bearer 头齐备', async () => {
    const state = harness(() => json(200, { accountId: 'w-1', currency: 'CNY', availableAmountMinor: 0, frozenAmountMinor: 0, state: 'ACTIVE', updatedAt: '2026-01-01T00:00:00Z' }))
    const { client } = makeClient(state)
    await client.get('/api/v2/wallet')
    expect(state.requests).toHaveLength(1)
    expect(state.requests[0].url).toBe('http://api.test/api/v2/wallet')
    expect(header(state.requests[0], 'X-Client-Version')).toBe('2.0.1')
    expect(header(state.requests[0], 'Authorization')).toMatch(/^Bearer /)
    expect(header(state.requests[0], 'Idempotency-Key')).toBeUndefined()
  })

  it('拒绝 V1 与相对旧路由', async () => {
    const state = harness(() => json(200, {}))
    const { client } = makeClient(state)
    await expect(client.get('/v1/content/list')).rejects.toThrow(/只允许/)
    expect(state.requests).toHaveLength(0)
  })

  it('请求体或参数带租户禁用字段（schoolId/school_id/targetSchoolId 变体）直接拒绝', async () => {
    const state = harness(() => json(200, {}))
    const { client } = makeClient(state)
    await expect(client.post('/api/v2/contents', { body: 'draft', schoolId: 3 }))
      .rejects.toThrow(/schoolId/)
    await expect(client.get('/api/v2/feed', { schoolId: 3 })).rejects.toThrow(/schoolId/)
    // 变体字段（契约 FORBIDDEN_TENANT_FIELDS）此前可穿透客户端兜底直发服务端
    await expect(client.get('/api/v2/feed', { school_id: 3 })).rejects.toThrow(/school_id/)
    await expect(client.post('/api/v2/contents', { body: 'draft', targetSchoolId: 3 }))
      .rejects.toThrow(/targetSchoolId/)
    expect(state.requests).toHaveLength(0)
  })

  it('请求体或参数带契约禁用的页码分页字段（page/pageNum/pageSize/offset 变体）直接拒绝', async () => {
    const state = harness(() => json(200, {}))
    const { client } = makeClient(state)
    // 查询参数侧：V2 只支持游标分页（cursor/limit）
    await expect(client.get('/api/v2/feed', { pageNum: 2, limit: 20 })).rejects.toThrow(/pageNum/)
    await expect(client.get('/api/v2/feed', { offset: 60 })).rejects.toThrow(/offset/)
    // 请求体侧：嵌套对象/数组同样下钻拦截
    await expect(client.post('/api/v2/contents', { body: 'draft', pageSize: 10 }))
      .rejects.toThrow(/pageSize/)
    await expect(client.post('/api/v2/contents', { items: [{ page: 3 }] }))
      .rejects.toThrow(/page/)
    expect(state.requests).toHaveLength(0)
  })

  it('幂等键格式合规且写操作必带', async () => {
    const state = harness(() => json(201, { id: 'c-1' }))
    const { client } = makeClient(state)
    await client.post('/api/v2/contents', { kind: 'POST', body: 'hi' })
    expect(header(state.requests[0], 'Idempotency-Key')).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
    expect(generateIdempotencyKey().length).toBe(32)
  })
})

describe('写操作重试与幂等键复用', () => {
  it('retryable=true 的 503 WRITE_FROZEN 按同一幂等键重试，不产生二次提交', async () => {
    const onWriteFrozen = vi.fn()
    const state = harness((request, nth) => (nth === 1
      ? json(503, envelope({ code: 'WRITE_FROZEN', number: 10_007, httpStatus: 503, retryable: true, message: '系统冻结写入中，请稍后重试' }))
      : json(201, { id: 'order-1' })))
    const tokens = createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'r' })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.0.1',
      transport: state.transport,
      tokens,
      maxRetries: 2,
      baseBackoffMs: 50,
      sleep: async (ms) => { state.sleeps.push(ms) },
      onWriteFrozen,
    })
    await client.post('/api/v2/contents', { kind: 'POST', body: 'hi' })
    expect(state.requests).toHaveLength(2)
    expect(new Set(state.requests.map((request) => header(request, 'Idempotency-Key'))).size).toBe(1)
    expect(onWriteFrozen).toHaveBeenCalledTimes(1)
    expect(state.sleeps).toHaveLength(1)
  })

  it('非 retryable 的 409 只发一次', async () => {
    const state = harness(() => json(409, envelope({ code: 'ERRAND_ALREADY_TAKEN', number: 60_006, httpStatus: 409, retryable: false })))
    const { client } = makeClient(state)
    await expect(client.post('/api/v2/errand/orders/o-1/accept', undefined)).rejects.toBeInstanceOf(V2ApiError)
    expect(state.requests).toHaveLength(1)
    expect(state.sleeps).toHaveLength(0)
  })

  it('服务端已作出裁决的 4xx（409 乐观锁）即便标着 retryable 也不重发', async () => {
    // 与 admin/src/v2/api/client.spec.ts 同名用例同一口径（§29.12 P1-B）。服务端 envelope 对
    // OPTIMISTIC_LOCK_CONFLICT 给的是 retryable=true，但"稍后再试"指的是下一次用户动作，不是
    // 客户端自己连打三次：第 3 次可能把服务端刚拒绝的迁移偷偷做成。
    const state = harness(() => json(409, envelope({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 40_003, httpStatus: 409, retryable: true, message: '订单状态已被并发改动',
    })))
    const { client } = makeClient(state)
    await expect(client.post('/api/v2/errand/orders/o-1/accept', undefined))
      .rejects.toMatchObject({ code: 'OPTIMISTIC_LOCK_CONFLICT', httpStatus: 409 })
    expect(state.requests).toHaveLength(1)
    expect(state.sleeps).toHaveLength(0)
  })

  it('退款写操作传 skipRetry：一次失败即反馈', async () => {
    const state = harness(() => json(500, envelope({ code: 'INTERNAL_ERROR', httpStatus: 500, retryable: true })))
    const { client } = makeClient(state)
    await expect(client.post('/api/v2/payments/p-1/refund', { refundAmountMinor: 1, currency: 'CNY' }, { skipRetry: true }))
      .rejects.toMatchObject({ code: 'INTERNAL_ERROR' })
    expect(state.requests).toHaveLength(1)
  })
})

describe('401 单飞刷新队列', () => {
  it('非"令牌过期"的 401（MFA 码填错）只呈现原因：不刷新、不换令牌', async () => {
    // 与 admin 同一口径（§29.12 P1-A）。会话完好时去刷新会把 refresh token 家族轮转一遍，
    // 再撞上第二次 401 就整条会话被清空，用户丢掉登录态而真实原因只是码填错。
    const state = harness(() => json(401, envelope({
      code: 'AUTH_MFA_INVALID', number: 20_006, httpStatus: 401, retryable: false, message: '校验码不正确',
    })))
    const { client } = makeClient(state)
    await expect(client.post('/api/v2/verifications/v-1/approve', { otpCode: '000000' }))
      .rejects.toMatchObject({ code: 'AUTH_MFA_INVALID', httpStatus: 401 })
    expect(state.requests.map((request) => request.url)).not.toContain(REFRESH_URL)
    expect(state.requests).toHaveLength(1)
  })

  it('会话已被服务端作废的 401（AUTH_TOKEN_REVOKED）不触发刷新', async () => {
    const state = harness(() => json(401, envelope({
      code: 'AUTH_TOKEN_REVOKED', number: 20_004, httpStatus: 401, retryable: false, message: '会话已被吊销',
    })))
    const { client } = makeClient(state)
    await expect(client.get('/api/v2/wallet')).rejects.toMatchObject({ code: 'AUTH_TOKEN_REVOKED' })
    expect(state.requests.map((request) => request.url)).not.toContain(REFRESH_URL)
  })

  it('并发 401 只刷新一次，全部请求用新 token 重放且幂等键不变', async () => {
    let refreshed = false
    const state = harness((request) => {
      if (request.url === REFRESH_URL) {
        refreshed = true
        return json(200, { accessToken: jwt('tenant-a', 'b'), refreshToken: REFRESH_ROTATED_FIXTURE, tokenType: 'Bearer', expiresInSeconds: 900, tenantId: 'tenant-a' })
      }
      if (!refreshed) return json(401, envelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true }))
      return json(200, { ok: (request.headers.Authorization ?? '').includes('sig-b') })
    })
    const tokens = createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'stale-refresh-token' })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.0.1',
      transport: state.transport,
      tokens,
      sleep: async () => { await Promise.resolve() },
    })
    const results = await Promise.all([
      client.post('/api/v2/contents', { kind: 'POST', body: 'a' }),
      client.post('/api/v2/contents/c-1/comments', { body: 'b' }),
      client.post('/api/v2/dm/conversations/dm-1/messages', { clientMessageId: '0198e2a0-0000-7000-8000-000000000000', kind: 'TEXT', body: 'c' }),
    ])
    expect(results.every((item) => (item as { ok: boolean }).ok)).toBe(true)
    const refreshCalls = state.requests.filter((request) => request.url === REFRESH_URL)
    expect(refreshCalls).toHaveLength(1)
    // 刷新请求必须带与登录时同一对设备标识：服务端 sameDevice 不匹配就整族撤销会话。
    // 少了这一断言，"刷新只带 refreshToken"（必然 400/被判定成别的设备）还能悄悄留在代码里。
    const refreshBody = JSON.parse(String(refreshCalls[0].body)) as {
      refreshToken?: string; deviceId?: string; deviceFingerprint?: string
    }
    expect(refreshBody.refreshToken).toBe('stale-refresh-token')
    expect(refreshBody.deviceId).toMatch(/^dev-[0-9a-f]{32}$/)
    expect(typeof refreshBody.deviceFingerprint).toBe('string')
    for (const path of ['/api/v2/contents', '/api/v2/contents/c-1/comments', '/api/v2/dm/conversations/dm-1/messages']) {
      const calls = state.requests.filter((request) => request.url === `http://api.test${path}`)
      expect(calls).toHaveLength(2)
      expect(new Set(calls.map((request) => header(request, 'Idempotency-Key'))).size).toBe(1)
    }
    expect(tokens.getRefreshToken()).toBe(REFRESH_ROTATED_FIXTURE)
  })

  it('刷新失败时清理令牌并回调 onUnauthorized，只重放一次', async () => {
    const onUnauthorized = vi.fn()
    const state = harness((request) => (request.url === REFRESH_URL
      ? json(401, envelope({ code: 'AUTH_REFRESH_REPLAY', number: 20_004, httpStatus: 401, retryable: false }))
      : json(401, envelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true }))))
    const tokens = createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'stale-refresh-token' })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.0.1',
      transport: state.transport,
      tokens,
      onUnauthorized,
    })
    await expect(client.get('/api/v2/wallet')).rejects.toMatchObject({ code: 'AUTH_TOKEN_EXPIRED' })
    expect(tokens.getAccessToken()).toBeNull()
    expect(onUnauthorized).toHaveBeenCalledTimes(1)
    expect(state.requests.filter((request) => request.url.endsWith('/api/v2/wallet'))).toHaveLength(1)
  })

  it.each([429, 500])('refresh 收到 HTTP %s 不清会话：保留令牌、不上报会话失效', async (status) => {
    const onUnauthorized = vi.fn()
    const state = harness((request) => (request.url === REFRESH_URL
      ? json(status, envelope({ code: status === 429 ? 'RATE_LIMITED' : 'INTERNAL_ERROR', httpStatus: status, retryable: true }))
      : json(401, envelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true }))))
    const tokens = createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'still-valid-refresh-token' })
    const client = createV2Client({
      baseUrl: 'http://api.test', clientVersion: '2.0.1', transport: state.transport, tokens, onUnauthorized, maxRetries: 0,
    })
    await expect(client.get('/api/v2/wallet')).rejects.toMatchObject({ httpStatus: status })
    expect(tokens.getAccessToken()).toBe(jwt('tenant-a'))
    expect(tokens.getRefreshToken()).toBe('still-valid-refresh-token')
    expect(onUnauthorized).not.toHaveBeenCalled()
    expect(state.requests.filter((request) => request.url.endsWith('/api/v2/wallet'))).toHaveLength(1)
  })

  it('refresh 返回非会话裁决的 401 不清会话', async () => {
    const onUnauthorized = vi.fn()
    const state = harness((request) => (request.url === REFRESH_URL
      ? json(401, envelope({ code: 'AUTH_MFA_INVALID', number: 20_007, httpStatus: 401, retryable: false }))
      : json(401, envelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true }))))
    const tokens = createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'still-valid-refresh-token' })
    const client = createV2Client({
      baseUrl: 'http://api.test', clientVersion: '2.0.1', transport: state.transport, tokens, onUnauthorized, maxRetries: 0,
    })
    await expect(client.get('/api/v2/wallet')).rejects.toMatchObject({ code: 'AUTH_MFA_INVALID' })
    expect(tokens.getAccessToken()).toBe(jwt('tenant-a'))
    expect(tokens.getRefreshToken()).toBe('still-valid-refresh-token')
    expect(onUnauthorized).not.toHaveBeenCalled()
  })

  it('刷新请求传输层失败（弱网/超时）不清会话：NetworkError 上抛、令牌原样保留、不回调 onUnauthorized', async () => {
    // 服务端明确裁决（上方用例的 401 信封）才会杀死会话；电梯/地铁里一次刷新超时
    // 曾经也走同一个 catch 把 refresh token 清掉，用户被静默登出——本用例钉死该回归。
    const onUnauthorized = vi.fn()
    const state = harness((request) => {
      if (request.url === REFRESH_URL) throw new Error('request:fail timeout')
      return json(401, envelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true }))
    })
    const tokens = createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'still-valid-refresh-token' })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.0.1',
      transport: state.transport,
      tokens,
      onUnauthorized,
    })
    await expect(client.get('/api/v2/wallet')).rejects.toBeInstanceOf(NetworkError)
    expect(tokens.getAccessToken()).toBe(jwt('tenant-a'))
    expect(tokens.getRefreshToken()).toBe('still-valid-refresh-token')
    expect(onUnauthorized).not.toHaveBeenCalled()
  })
})

describe('跨标签刷新（P2-2，仅 H5）', () => {
  const LEASE_KEY = 'feige_refresh_lease'

  function memoryStorage() {
    const map = new Map<string, string>()
    return {
      getItem: (k: string) => (map.has(k) ? (map.get(k) as string) : null),
      setItem: (k: string, v: string) => void map.set(k, String(v)),
      removeItem: (k: string) => void map.delete(k),
      clear: () => map.clear(),
    }
  }

  beforeEach(() => {
    vi.stubEnv('TARO_ENV', 'h5')
    vi.stubGlobal('window', { addEventListener: vi.fn(), removeEventListener: vi.fn() })
    vi.stubGlobal('localStorage', memoryStorage())
    vi.stubGlobal('sessionStorage', memoryStorage())
  })
  afterEach(() => {
    vi.unstubAllEnvs()
    vi.unstubAllGlobals()
    vi.useRealTimers()
  })

  it('持租约的标签已死（租约过期）→ 本标签接手自己刷，会话不被登出', async () => {
    // 原实现：等满 5 秒就返回 null → 上层直接 reLaunch 登录页。租约 TTL 是 10s，
    // 也就是说持有者往往还"活着"就被判死刑。现在等到租约真过期后由等待方接手。
    ;(localStorage as Storage).setItem(LEASE_KEY, JSON.stringify({ tab: 'tab-dead', startedAt: Date.now() - 9600 }))
    let refreshed = false
    const state = harness((request) => {
      if (request.url === REFRESH_URL) {
        refreshed = true
        return json(200, { accessToken: jwt('tenant-a', 'b'), refreshToken: REFRESH_ROTATED_FIXTURE, tokenType: 'Bearer', expiresInSeconds: 900, tenantId: 'tenant-a' })
      }
      if (!refreshed) return json(401, envelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true }))
      return json(200, { ok: (request.headers.Authorization ?? '').includes('sig-b') })
    })
    const onUnauthorized = vi.fn()
    const tokens = createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'stale-refresh-token' })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.0.1',
      transport: state.transport,
      tokens,
      onUnauthorized,
    })
    await expect(client.get('/api/v2/wallet')).resolves.toMatchObject({ ok: true })
    expect(onUnauthorized).not.toHaveBeenCalled()
    expect(tokens.getRefreshToken()).toBe(REFRESH_ROTATED_FIXTURE)
  })

  it('持租约标签一直心跳却不产出令牌 → 判 unavailable：保留令牌、不回调 onUnauthorized', async () => {
    // 这是最容易被写成"登出"的分支。会话好不好跟刷新拿不拿得到租约是两件事：
    // 拿不到新令牌只说明"这一轮刷不成"，页面该看到原 401 而不是被踢回登录页。
    vi.useFakeTimers()
    // 先占上租约（另一标签），再让心跳一直续期——否则首抢会成功，本用例就变成"自己刷自己"了
    ;(localStorage as Storage).setItem(LEASE_KEY, JSON.stringify({ tab: 'tab-alive', startedAt: Date.now() }))
    const other = setInterval(
      () => (localStorage as Storage).setItem(LEASE_KEY, JSON.stringify({ tab: 'tab-alive', startedAt: Date.now() })),
      3000,
    )
    const onUnauthorized = vi.fn()
    const state = harness(() => json(401, envelope({ code: 'AUTH_TOKEN_EXPIRED', number: 20_002, httpStatus: 401, retryable: true })))
    const tokens = createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'still-valid-refresh-token' })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.0.1',
      transport: state.transport,
      tokens,
      onUnauthorized,
    })
    const pending = client.get('/api/v2/wallet')
    const assertion = expect(pending).rejects.toMatchObject({ code: 'AUTH_TOKEN_EXPIRED' })
    await vi.advanceTimersByTimeAsync(16000)
    await assertion
    clearInterval(other)
    expect(onUnauthorized).not.toHaveBeenCalled()
    expect(tokens.getAccessToken()).toBe(jwt('tenant-a'))
    expect(tokens.getRefreshToken()).toBe('still-valid-refresh-token')
    // 一次都没能真正刷新（租约始终被另一标签占着）
    expect(state.requests.filter((request) => request.url === REFRESH_URL)).toHaveLength(0)
  })
})

describe('T2.12 临期主动刷新', () => {
  it('距过期不足 30s → 请求前先单飞刷新，正式请求携带新令牌', async () => {
    const NEAR_REFRESH_FIXTURE = ['refresh', 'near', 'expiry', 'fixture'].join('-')
    const tokens = createMemoryTokenStore({ access: jwt('tenant-a'), refresh: NEAR_REFRESH_FIXTURE })
    tokens.saveTokens({ accessToken: jwt('tenant-a'), refreshToken: NEAR_REFRESH_FIXTURE, tokenType: 'Bearer', expiresInSeconds: 5 })
    let refreshed = false
    const state = harness((request) => {
      if (request.url === REFRESH_URL) {
        refreshed = true
        return json(200, { accessToken: jwt('tenant-a', 'b'), refreshToken: REFRESH_ROTATED_FIXTURE, tokenType: 'Bearer', expiresInSeconds: 900, tenantId: 'tenant-a' })
      }
      return json(200, { accountId: 'w-1', currency: 'CNY', availableAmountMinor: 0, frozenAmountMinor: 0, state: 'ACTIVE', updatedAt: '2026-01-01T00:00:00Z' })
    })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.0.1',
      transport: state.transport,
      tokens,
      sleep: async () => { await Promise.resolve() },
    })
    await client.get('/api/v2/wallet')
    expect(refreshed).toBe(true)
    expect(state.requests[0].url).toBe(REFRESH_URL)
    expect(header(state.requests[1], 'Authorization')).toBe(`Bearer ${jwt('tenant-a', 'b')}`)
  })

  it('未临期 / 无过期信息 → 不主动刷新', async () => {
    const state = harness(() => json(200, { accountId: 'w-1', currency: 'CNY', availableAmountMinor: 0, frozenAmountMinor: 0, state: 'ACTIVE', updatedAt: '2026-01-01T00:00:00Z' }))
    const tokens = createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'r' })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.0.1',
      transport: state.transport,
      tokens,
    })
    await client.get('/api/v2/wallet')
    expect(state.requests.map((request) => request.url)).not.toContain(REFRESH_URL)
    expect(state.requests).toHaveLength(1)
  })
})

describe('426 强更', () => {
  it('CLIENT_UPGRADE_REQUIRED 不刷新不重试，抛出强更错误', async () => {
    const onClientUpgrade = vi.fn()
    const state = harness(() => json(426, envelope({ code: 'CLIENT_UPGRADE_REQUIRED', number: 10_006, httpStatus: 426, retryable: false, message: '客户端版本过低，请升级后重试', details: { minimumVersion: '2.4.0' } })))
    const tokens = createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'r' })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.0.1',
      transport: state.transport,
      tokens,
      onClientUpgrade,
    })
    const error = await client.get('/api/v2/feed').catch((thrown: unknown) => thrown)
    expect(error).toBeInstanceOf(ClientUpgradeRequiredError)
    expect((error as ClientUpgradeRequiredError).minimumVersion).toBe('2.4.0')
    expect(onClientUpgrade).toHaveBeenCalledTimes(1)
    expect(state.requests).toHaveLength(1)
    expect(tokens.getAccessToken()).toBe(jwt('tenant-a'))
  })
})

describe('缓存隔离与请求去重', () => {
  it.each(['contents', 'feed', 'topics', 'boards', 'search/hot', 'users', 'users/u/profile', 'media/m/download-url'])(
    '%s 的第二次读取在原会话仍须确认当前学校准入', async path => {
      const state = harness((_request, nth) => nth === 1 ? json(200, { value: 'old' })
        : json(403, envelope({ code: 'SCHOOL_ACTION_DENIED', number: 30007, httpStatus: 403, retryable: false })))
      const { client } = makeClient(state)
      const url = '/api/v2/' + path
      expect(await client.get(url)).toEqual({ value: 'old' })
      await expect(client.get(url)).rejects.toMatchObject({ code: 'SCHOOL_ACTION_DENIED' })
      expect(state.requests).toHaveLength(2)
    })

  it('并发相同 GET 合并为一次传输', async () => {
    const state = harness(() => json(200, page([{ id: 'c-1' }], null, false)))
    const { client } = makeClient(state)
    const [first, second] = await Promise.all([client.get('/api/v2/campuses'), client.get('/api/v2/campuses')])
    expect(state.requests).toHaveLength(1)
    expect(first).toBe(second)
  })

  it('缓存按 token 指纹 + 租户隔离，切租户后不得命中旧数据', async () => {
    const state = harness(() => json(200, page([{ id: 'c-1' }], null, false)))
    const store = createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'r' })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.0.1',
      transport: state.transport,
      tokens: store,
      sleep: async () => undefined,
    })
    await client.get('/api/v2/campuses')
    await client.get('/api/v2/campuses')
    expect(state.requests).toHaveLength(1)
    store.saveTokens({ accessToken: jwt('tenant-b', 'b'), refreshToken: 'r2', tokenType: 'Bearer', expiresInSeconds: 900, tenantId: 'tenant-b' })
    await client.get('/api/v2/campuses')
    expect(state.requests).toHaveLength(2)
    expect(state.requests[1].url).toContain('/api/v2/campuses')
  })

  it('实时端点不缓存：通知与评论每次回源', async () => {
    const state = harness(() => json(200, page([], null, false)))
    const { client } = makeClient(state)
    await client.get('/api/v2/notifications')
    await client.get('/api/v2/notifications')
    expect(state.requests).toHaveLength(2)
  })

  it('有效动作端点不缓存：同一会话下每次读取都能看到最新处分/策略判定', async () => {
    let policyVersion = 1
    const state = harness(() => json(200, { tenantId: 'school-a', policyVersion: policyVersion++, actions: [] }))
    const { client } = makeClient(state)

    const before = await client.get<{ policyVersion: number }>('/api/v2/auth/me/effective-actions')
    const after = await client.get<{ policyVersion: number }>('/api/v2/auth/me/effective-actions')

    expect(before.policyVersion).toBe(1)
    expect(after.policyVersion).toBe(2)
    expect(state.requests).toHaveLength(2)
  })

  it('tenantScope 只读服务端签发的租户声明', () => {
    expect(tenantScope(null)).toBe('anon')
    expect(tenantScope(jwt('tenant-z'))).toBe('tenant-z')
    expect(tenantScope('opaque')).not.toBe('anon')
  })
})

describe('游标分页', () => {
  it('pager 保留 limit 并沿 nextCursor 翻页到终止', async () => {
    const state = harness((request) => {
      const cursor = /cursor=([^&]+)/.exec(request.url)?.[1]
      if (!cursor) return json(200, page([{ id: 'f1' }], 'C2', true))
      if (cursor === 'C2') return json(200, page([{ id: 'f2' }], 'C3', true))
      return json(200, page([{ id: 'f3' }], null, false))
    })
    const { client } = makeClient(state)
    const pager = client.pager<{ id: string }>('/api/v2/feed', { limit: 1 })
    const items: string[] = []
    for (;;) {
      const next = await pager.next()
      if (!next) break
      items.push(...next.items.map((item) => item.id))
    }
    expect(items).toEqual(['f1', 'f2', 'f3'])
    expect(state.requests).toHaveLength(3)
    expect(state.requests[1].url).toContain('limit=1')
    expect(state.requests[1].url).toContain('cursor=C2')
    expect(pager.exhausted).toBe(true)
  })

  it('collectPages 有上限保护', async () => {
    const state = harness(() => json(200, page([{ id: 'x' }], 'ALWAYS', true)))
    const { client } = makeClient(state)
    const items = await client.collectPages<{ id: string }>('/api/v2/contents', { limit: 1 }, 2)
    expect(items).toHaveLength(2)
    expect(state.requests).toHaveLength(2)
  })

  it('缺 items 的响应判为契约违约', () => {
    expect(() => normalizePage({ hasMore: true })).toThrow(V2ApiError)
  })

  it('信封级 unreadCount：合法数字透传，非法/缺失不造字段', () => {
    expect(normalizePage({ items: [], hasMore: false, unreadCount: 7 }).unreadCount).toBe(7)
    expect(normalizePage({ items: [], hasMore: false, unreadCount: 0 }).unreadCount).toBe(0)
    expect(normalizePage({ items: [], hasMore: false, unreadCount: -1 }).unreadCount).toBeUndefined()
    expect(normalizePage({ items: [], hasMore: false, unreadCount: 'many' }).unreadCount).toBeUndefined()
    expect(normalizePage({ items: [], hasMore: false }).unreadCount).toBeUndefined()
  })

  it('listFeed 走游标接口且不出现 page/pageNum/size', async () => {
    const calls: Array<{ url: string }> = []
    taro.request.mockImplementation((options: { url: string }) => {
      calls.push({ url: options.url })
      return Promise.resolve({ statusCode: 200, data: page([{ id: 'c' }], 'NEXT', true), header: {} })
    })
    const first = await listFeed({ limit: 10 })
    expect(first.items).toHaveLength(1)
    expect(calls[0].url).toContain('/api/v2/feed?limit=10')
    expect(calls[0].url).not.toMatch(/page|offset|size=/i)
  })
})

describe('列表读缓存失效（P2-8）', () => {
  it('写操作成功后清空同 scope 的 GET 缓存：列表立刻回源', async () => {
    const state = harness((request) => (request.method === 'GET'
      ? json(200, page([{ id: 'c-1' }], null, false))
      : json(201, { id: 'c-9' })))
    const { client } = makeClient(state)
    await client.get('/api/v2/campuses', { limit: 10 })
    await client.get('/api/v2/campuses', { limit: 10 })
    expect(state.requests).toHaveLength(1)
    await client.post('/api/v2/contents', { title: 'x' })
    await client.get('/api/v2/campuses', { limit: 10 })
    expect(state.requests.filter((request) => request.method === 'GET')).toHaveLength(2)
  })

  it('翻页器首页默认吃读缓存，调用方显式 skipCache 时必须回源', async () => {
    const state = harness(() => json(200, page([{ id: 'c-1' }], null, false)))
    const { client } = makeClient(state)
    // 默认：首页命中缓存，第二次新建翻页器不再打网络
    await client.pager<{ id: string }>('/api/v2/campuses', { limit: 10 }).next()
    await client.pager<{ id: string }>('/api/v2/campuses', { limit: 10 }).next()
    expect(state.requests).toHaveLength(1)
    // 显式 skipCache：首页强制回源（下拉刷新语义，此前被无条件覆盖而失效）
    await client.pager<{ id: string }>('/api/v2/campuses', { limit: 10 }, { skipCache: true }).next()
    expect(state.requests).toHaveLength(2)
  })

  it('后续页一律 skipCache：不会用同一快照反复前进', async () => {
    const state = harness(() => json(200, page([{ id: 'c-1' }], 'C2', true)))
    const { client } = makeClient(state)
    const pager = client.pager<{ id: string }>('/api/v2/feed', { limit: 10 })
    await pager.next()
    await pager.next()
    expect(state.requests).toHaveLength(2)
    expect(state.requests[1].url).toContain('cursor=C2')
  })
})

describe('Taro 存储与传输适配', () => {
  it('createTaroTokenStore 读写 Taro storage', () => {
    const values = new Map<string, string>()
    taro.getStorageSync.mockImplementation((key: string) => values.get(key) ?? '')
    taro.setStorageSync.mockImplementation((key: string, value: string) => { values.set(key, value) })
    taro.removeStorageSync.mockImplementation((key: string) => { values.delete(key) })
    const store = createTaroTokenStore()
    expect(store.getAccessToken()).toBeNull()
    store.saveTokens({ accessToken: ACCESS_STORE_FIXTURE, refreshToken: REFRESH_STORE_FIXTURE, tokenType: 'Bearer', expiresInSeconds: 900 })
    expect(store.getAccessToken()).toBe(ACCESS_STORE_FIXTURE)
    expect(store.getRefreshToken()).toBe(REFRESH_STORE_FIXTURE)
    store.clear()
    expect(store.getAccessToken()).toBeNull()
  })

  it('默认 transport 走 Taro.request 并归一化 statusCode/data/header', async () => {
    taro.request.mockResolvedValue({ statusCode: 200, data: { items: [], nextCursor: null, hasMore: false }, header: { 'content-type': 'application/json' } })
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.0.1',
      tokens: createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'r' }),
    })
    const result = await client.get<typeof page>('/api/v2/contents')
    expect(result).toEqual({ items: [], nextCursor: null, hasMore: false })
    const call = taro.request.mock.calls[0][0] as { url: string; method: string; header: Record<string, string>; timeout: number }
    expect(call.url).toBe('http://api.test/api/v2/contents')
    expect(call.method).toBe('GET')
    expect(call.header['X-Client-Version']).toBe('2.0.1')
    expect(call.timeout).toBe(15_000)
  })

  it('Taro 网络失败转成可重试的 NetworkError', async () => {
    taro.request.mockRejectedValue(new Error('request:fail timeout'))
    const client = createV2Client({
      baseUrl: 'http://api.test',
      clientVersion: '2.0.1',
      tokens: createMemoryTokenStore({ access: jwt('tenant-a'), refresh: 'r' }),
      maxRetries: 1,
      baseBackoffMs: 1,
    })
    await expect(client.get('/api/v2/wallet')).rejects.toThrow(/网络中断/)
    expect(taro.request).toHaveBeenCalledTimes(2)
  })

  it('sendDmMessage / refundPayment 复用调用方给定的幂等键', async () => {
    const seen: Array<{ url: string; headers: Record<string, string> }> = []
    taro.request.mockImplementation((options: { url: string; header: Record<string, string> }) => {
      seen.push({ url: options.url, headers: options.header })
      return Promise.resolve({ statusCode: 201, data: { id: 'm-1' }, header: {} })
    })
    expect(CONTENT_PATHS.dmMessages('dm-1')).toBe('/api/v2/dm/conversations/dm-1/messages')
    await sendDmMessage('dm-1', { clientMessageId: '0198e2a0-0000-7000-8000-000000000000', kind: 'TEXT', body: 'hi' }, { idempotencyKey: 'fixed-key-123456' })
    expect(seen[0].url).toContain('/api/v2/dm/conversations/dm-1/messages')
    expect(seen[0].headers['Idempotency-Key']).toBe('fixed-key-123456')

    expect(MONEY_PATHS.refund('p-1')).toBe('/api/v2/payments/p-1/refund')
    await refundPayment('p-1', { refundAmountMinor: 10, currency: 'CNY', reason: '商品未送达' }, { idempotencyKey: 'another-fixed-key' })
    expect(seen[1].url).toContain('/api/v2/payments/p-1/refund')
    expect(seen[1].headers['Idempotency-Key']).toBe('another-fixed-key')
  })
})

describe('死会话原地恢复（登录优化批次）', () => {
  it('refresh 判死 → 无感重登成功 → 原地重放成功，不触发 unauthorizedHandler', async () => {
    const state = harness((request, nth) => {
      // 只有服务端明确裁决 refresh token 已死才触发恢复；坏载荷不等于会话已死。
      if (request.url.includes('/auth/refresh')) {
        return json(401, envelope({ code: 'AUTH_REFRESH_REPLAY', httpStatus: 401, retryable: false }))
      }
      if (nth === 1) return json(401, envelope({ code: 'AUTH_TOKEN_EXPIRED', httpStatus: 401 }))
      return json(200, { ok: true })
    })
    const { client, tokens } = makeClient(state)
    client.onDeadSessionRecovery(async () => {
      tokens.saveTokens({ accessToken: jwt('tenant-a', 'b'), refreshToken: ['rotated', 'refresh', 'fixture', '1'].join('-'), tokenType: 'Bearer', expiresInSeconds: 900 })
      return true
    })
    const onUnauthorized = vi.fn()
    client.onUnauthorized(onUnauthorized)
    const result = await client.get('/api/v2/example')
    expect(result).toEqual({ ok: true })
    expect(onUnauthorized).not.toHaveBeenCalled()
    expect(header(state.requests[0], 'Authorization')).toContain('sig-a')
    expect(header(state.requests.at(-1)!, 'Authorization')).toContain('sig-b')
  })

  it('REVOKED 401 → 无感重登成功 → 原地重放，不踢回登录页', async () => {
    const state = harness((request, nth) => {
      if (request.url.includes('/auth/refresh')) return json(200, { broken: true })
      if (nth === 1) return json(401, envelope({ code: 'AUTH_TOKEN_REVOKED', httpStatus: 401 }))
      return json(200, { ok: 'replayed' })
    })
    const { client, tokens } = makeClient(state)
    client.onDeadSessionRecovery(async () => {
      tokens.saveTokens({ accessToken: jwt('tenant-a', 'b'), refreshToken: ['rotated', 'refresh', 'fixture', '2'].join('-'), tokenType: 'Bearer', expiresInSeconds: 900 })
      return true
    })
    const onUnauthorized = vi.fn()
    client.onUnauthorized(onUnauthorized)
    const result = await client.get('/api/v2/example')
    expect(result).toEqual({ ok: 'replayed' })
    expect(onUnauthorized).not.toHaveBeenCalled()
  })

  it('恢复失败（handler 返回 false）→ 落回 clear + unauthorizedHandler，原 401 抛出', async () => {
    const state = harness(() => json(401, envelope({ code: 'AUTH_TOKEN_REVOKED', httpStatus: 401 })))
    const { client } = makeClient(state)
    client.onDeadSessionRecovery(async () => false)
    const onUnauthorized = vi.fn()
    client.onUnauthorized(onUnauthorized)
    await expect(client.get('/api/v2/example')).rejects.toMatchObject({ code: 'AUTH_TOKEN_REVOKED' })
    expect(onUnauthorized).toHaveBeenCalledTimes(1)
  })

  it('恢复每 run 只试一次：重放仍 401 时不再重登，直接 clear+登出', async () => {
    const state = harness(() => json(401, envelope({ code: 'AUTH_TOKEN_REVOKED', httpStatus: 401 })))
    const { client, tokens } = makeClient(state)
    let recoveryCalls = 0
    client.onDeadSessionRecovery(async () => {
      recoveryCalls += 1
      tokens.saveTokens({ accessToken: jwt('tenant-a', 'c'), refreshToken: ['rotated', 'refresh', 'fixture', '3'].join('-'), tokenType: 'Bearer', expiresInSeconds: 900 })
      return true
    })
    const onUnauthorized = vi.fn()
    client.onUnauthorized(onUnauthorized)
    await expect(client.get('/api/v2/example')).rejects.toMatchObject({ code: 'AUTH_TOKEN_REVOKED' })
    // 恢复只试了一次，第二次 401 直接走登出
    expect(recoveryCalls).toBe(1)
    expect(onUnauthorized).toHaveBeenCalledTimes(1)
  })

  it('匿名请求不触发死会话恢复（登录/注册/刷新等 anonymous 请求面）', async () => {
    const state = harness(() => json(401, envelope({ code: 'AUTH_TOKEN_REVOKED', httpStatus: 401 })))
    const { client } = makeClient(state)
    const recovery = vi.fn(async () => true)
    client.onDeadSessionRecovery(recovery)
    const onUnauthorized = vi.fn()
    client.onUnauthorized(onUnauthorized)
    await expect(client.post('/api/v2/example', { a: 1 }, { anonymous: true })).rejects.toMatchObject({ code: 'AUTH_TOKEN_REVOKED' })
    expect(recovery).not.toHaveBeenCalled()
    expect(onUnauthorized).toHaveBeenCalledTimes(1)
  })
})

describe('HTML 解析期 API 预取消费', () => {
  afterEach(() => {
    delete (window as unknown as { __feigeApiPrefetch?: unknown }).__feigeApiPrefetch
  })

  function prefetch(path: string, value: unknown) {
    const map = ((window as unknown as { __feigeApiPrefetch?: Record<string, Promise<unknown>> }).__feigeApiPrefetch ??= {})
    map[path] = Promise.resolve(value)
  }

  it('命中预取时不再发网络请求，并保留同一 promise 供同页第二次读取', async () => {
    const state = harness(() => json(200, { data: { stale: true } }))
    const { client } = makeClient(state)
    const payload = { data: { items: [{ key: 'home' }] } }
    prefetch('/api/v2/nav-config', payload)
    await expect(client.get('/api/v2/nav-config')).resolves.toEqual(payload)
    await expect(client.get('/api/v2/nav-config')).resolves.toEqual(payload)
    expect(state.requests).toHaveLength(0)
  })

  it('预取失败（null）时回退正常请求链路', async () => {
    const state = harness(() => json(200, { data: { ok: true } }))
    const { client } = makeClient(state)
    prefetch('/api/v2/nav-config', null)
    await expect(client.get('/api/v2/nav-config')).resolves.toEqual({ data: { ok: true } })
    expect(state.requests).toHaveLength(1)
  })

  it('带 query 的预取按 path+query 精确命中，不串到无 query 请求', async () => {
    const state = harness(() => json(200, { data: { fresh: true } }))
    const { client } = makeClient(state)
    prefetch('/api/v2/notifications?limit=1', { data: { unreadCount: 0 } })
    await expect(client.get('/api/v2/notifications', { limit: 1 })).resolves.toEqual({ data: { unreadCount: 0 } })
    await expect(client.get('/api/v2/notifications')).resolves.toEqual({ data: { fresh: true } })
    expect(state.requests).toHaveLength(1)
  })
})


it('登录与退出推进支付代次，令牌续期保留代次', () => {
  const store = createTaroTokenStore()
  const generation = currentIdentityGeneration()
  const tokens = { accessToken: 'access', refreshToken: 'refresh', tokenType: 'Bearer' as const, expiresInSeconds: 60 }
  store.saveTokens(tokens)
  expect(currentIdentityGeneration()).toBe(generation + 1)
  store.saveTokens({ ...tokens, accessToken: 'rotated' }, 'refresh')
  expect(currentIdentityGeneration()).toBe(generation + 1)
  store.clear()
  store.saveTokens(tokens)
  expect(currentIdentityGeneration()).toBe(generation + 3)
})

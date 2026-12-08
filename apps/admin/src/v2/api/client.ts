/**
 * 肥哥校园 **V2** 请求核心 — Admin 端（浏览器 / fetch 传输）
 *
 * 契约来源：`packages/api-contract/openapi.yaml`（唯一权威），类型由 openapi-typescript 生成，
 * 本文件不手写任何 DTO。协议规则落地：
 *  - 一律 `/api/v2` 前缀；不存在 V1 信封（成功响应即业务体本身，HTTP 状态码即语义）。
 *  - 所有写操作自动生成并复用 `Idempotency-Key`（401 重放与退避重试都复用同一个 key，
 *    因此"重试不会二次提交"，这是 V2 相比 V1 客户端可以安全重试写请求的原因）。
 *  - 401 走单飞刷新队列：并发 401 只刷新一次，其余排队等同一结果后重放一次。
 *  - 426 `CLIENT_UPGRADE_REQUIRED` 不重试、不刷新，直接触发强更钩子。
 *  - 只对 `$Error.retryable === true`（或 5xx/429/网络中断）做指数退避重试。
 *  - 响应缓存按 `token 指纹 + 服务端签发的租户` 隔离；写成功后只失效该作用域的读缓存。
 *  - GET 请求合并去重（同 key 的并发请求共用一个 Promise）。
 *  - 游标分页封装：`page / nextPage / collectPages`。
 *  - 任何请求（体/查询参数）出现 `schoolId` 一律抛错——V2 的租户上下文只能来自 access token。
 *
 * 与 `@feige/api-core` 的关系：只复用其公开的 LruCache 实现，
 * 刻意不复用 V1 的 `CommonResult` / `ApiError`（V2 无成功信封，错误体是 `$Error`）。
 */
import { LruCache } from '@feige/api-core'
import { defaultDeviceIdentity, type DeviceIdentity } from './device'
import type { components } from '@api-schema'
import { FORBIDDEN_PAGINATION_FIELDS, FORBIDDEN_TENANT_FIELDS } from '../../../../../packages/api-contract/src/index'

export type V2ErrorEnvelope = components['schemas']['Error']
export type ErrorCode = components['schemas']['ErrorCode']
export type AuthTokens = components['schemas']['AuthTokens']
export type CursorPage<T> = {
  items: T[]
  nextCursor: string | null
  hasMore: boolean
  serverNow?: string
}

export const API_V2_PREFIX = '/api/v2'
/** 单飞刷新使用的路径：客户端内部调用面，也一并登记进契约对账。 */
export const REFRESH_PATH = '/api/v2/auth/refresh'
export const IDEMPOTENCY_KEY_PATTERN = /^[A-Za-z0-9_-]{8,64}$/
export const CLIENT_UPGRADE_REQUIRED_CODE = 'CLIENT_UPGRADE_REQUIRED'
export const WRITE_FROZEN_CODE = 'WRITE_FROZEN'

const DEFAULT_CACHE_TTL_MS = 5_000
const DEFAULT_TIMEOUT_MS = 15_000
const DEFAULT_MAX_RETRIES = 2
const DEFAULT_BASE_BACKOFF_MS = 400
const MAX_BACKOFF_MS = 8_000
/** 这些读取实时性优先，命中缓存反而会看到旧事实（未读数/新消息/评论）。 */
const NO_CACHE_FRAGMENTS = ['/notifications', '/dm/', '/comments', '/replies', '/wallet/ledger', '/verifications/me']

// ==================== 错误类型 ====================

export class V2ApiError extends Error {
  readonly code: string
  readonly number: number
  readonly httpStatus: number
  readonly retryable: boolean
  readonly traceId: string
  readonly details: Record<string, unknown>
  /** false 表示响应体不是合法 $Error（网关 HTML、502 等），只能按状态码保守判定。 */
  readonly envelope: boolean
  /**
   * 服务端 429/503 响应头 Retry-After 的建议等待秒数（仅限流/维护窗口返回）。
   * null 表示本次响应没有给出建议，调用方按各自的上限退避，不要瞎猜。
   */
  readonly retryAfterSeconds: number | null

  constructor(init: {
    code: string
    number: number
    httpStatus: number
    message: string
    traceId: string
    retryable: boolean
    details: Record<string, unknown>
    envelope: boolean
    retryAfterSeconds?: number | null
  }) {
    super(init.message)
    this.name = 'V2ApiError'
    this.code = init.code
    this.number = init.number
    this.httpStatus = init.httpStatus
    this.retryable = init.retryable
    this.traceId = init.traceId
    this.details = init.details
    this.envelope = init.envelope
    this.retryAfterSeconds = init.retryAfterSeconds ?? null
  }
}

/** 只有"访问令牌到期"这一种 401 该刷新后重放；会话已被服务端作废的两条要就地清干净。 */
export const SESSION_EXPIRED_CODE = 'AUTH_TOKEN_EXPIRED'
/** 新标签页/会话存储被清后首请求的形态：没带令牌（access 在 sessionStorage，按 tab 隔离）。 */
export const TOKEN_MISSING_CODE = 'TENANT_CONTEXT_MISSING'
export const SESSION_DEAD_CODES: readonly string[] = ['AUTH_TOKEN_REVOKED', 'AUTH_REFRESH_REPLAY']
export type UnauthorizedAction = 'refresh' | 'clear' | 'surface'

/**
 * 401 分三类处置。把 {@code AUTH_MFA_INVALID}（校验码填错，会话完好）也当成"令牌过期"去刷新重放，
 * 会让一次输错的 MFA 码顺手清掉整条 V2 会话：真浏览器实测到第三个请求只剩
 * "缺少访问令牌（TENANT_CONTEXT_MISSING）"，管理员看不到真正的原因。
 *
 * <p>2026-11-28：{@code TENANT_CONTEXT_MISSING}（请求没带令牌）改判"刷新"——access 令牌在
 * sessionStorage 按 tab 隔离，新开的标签页首请求必然处于这个形态；refreshToken 在 localStorage
 * 共享且未死，单飞刷新一次就能自愈重放。此前它落进 surface，管理员在新标签页里点什么都
 * "缺少访问令牌"，看起来像权限坏了一样。
 */
export function classifyUnauthorized(error: Pick<V2ApiError, 'code' | 'envelope'>): UnauthorizedAction {
  if (!error.envelope) return 'refresh'
  if (error.code === SESSION_EXPIRED_CODE || error.code === TOKEN_MISSING_CODE) return 'refresh'
  if (SESSION_DEAD_CODES.includes(error.code)) return 'clear'
  return 'surface'
}

export class ClientUpgradeRequiredError extends V2ApiError {
  readonly minimumVersion: string

  constructor(error: V2ApiError) {
    super({
      code: error.code,
      number: error.number,
      httpStatus: error.httpStatus,
      message: error.message,
      traceId: error.traceId,
      retryable: false,
      details: error.details,
      envelope: error.envelope,
      retryAfterSeconds: error.retryAfterSeconds,
    })
    this.name = 'ClientUpgradeRequiredError'
    this.minimumVersion = readStringField(error.details, 'minimumVersion') ?? readStringField(error.details, 'minVersion') ?? ''
  }
}

export class NetworkError extends Error {
  readonly httpStatus = 0
  readonly retryable = true

  constructor(message: string, readonly cause?: unknown) {
    super(message)
    this.name = 'NetworkError'
  }
}

// ==================== 类型守卫（禁止 any） ====================

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function readStringField(record: Record<string, unknown>, key: string): string | undefined {
  const value = record[key]
  return typeof value === 'string' ? value : undefined
}

function readNumberField(record: Record<string, unknown>, key: string): number | undefined {
  const value = record[key]
  return typeof value === 'number' && Number.isFinite(value) ? value : undefined
}

function readBooleanField(record: Record<string, unknown>, key: string): boolean | undefined {
  const value = record[key]
  return typeof value === 'boolean' ? value : undefined
}

/** $Error 的最小结构判定：宁可漏判成非信封错误，也不要把 HTML 当成业务错误。 */
export function isErrorEnvelope(value: unknown): value is V2ErrorEnvelope {
  if (!isRecord(value)) return false
  return typeof value.code === 'string'
    && typeof value.number === 'number'
    && typeof value.httpStatus === 'number'
    && typeof value.message === 'string'
    && typeof value.traceId === 'string'
    && typeof value.retryable === 'boolean'
}

// ==================== 可注入依赖 ====================

export interface TokenStore {
  getAccessToken(): string | null
  getRefreshToken(): string | null
  saveTokens(tokens: AuthTokens): void
  clear(): void
}

export interface TransportRequest {
  url: string
  method: V2Method
  headers: Record<string, string>
  body?: string
  timeoutMs: number
  /** 外部中止信号（RequestOptions.signal 透传）；与传输层超时 signal 合并，任一触发即中止。 */
  signal?: AbortSignal
}

export interface TransportResponse {
  status: number
  body: string
  headers: Record<string, string>
}

export type Transport = (request: TransportRequest) => Promise<TransportResponse>
export type V2Method = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'

export interface V2ClientOptions {
  baseUrl?: string
  clientVersion?: string
  transport?: Transport
  tokens?: TokenStore
  /** 设备身份：登录与刷新必须同源，默认落 localStorage。 */
  device?: DeviceIdentity
  cacheTtlMs?: number
  timeoutMs?: number
  maxRetries?: number
  baseBackoffMs?: number
  sleep?: (ms: number) => Promise<void>
  idGenerator?: () => string
  /** 401 且刷新失败（或写操作不允许重放）时调用：跳转登录等。 */
  onUnauthorized?: (error: V2ApiError | NetworkError) => void
  /** 426 时调用：跳应用市场/刷新页面拿新版本。 */
  onClientUpgrade?: (error: ClientUpgradeRequiredError) => void
  /** 切换窗口冻结写入（503 WRITE_FROZEN）时调用，用于展示"稍后自动重试"提示。 */
  onWriteFrozen?: (error: V2ApiError) => void
}

export interface RequestOptions {
  assertCurrent?: () => void
  /** 显式幂等键；未提供时写操作自动生成，并在重试/重放中复用。 */
  idempotencyKey?: string
  /** 跳过响应缓存（下拉刷新、进入页面强制拉新）。 */
  skipCache?: boolean
  /** 关掉退避重试（交互敏感的操作，宁可立刻失败）。 */
  skipRetry?: boolean
  /** 不给该请求带 Authorization（公开路由）。 */
  anonymous?: boolean
  headers?: Record<string, string>
  /** 外部中止信号：触发后请求立刻失败（不进退避重试——signal 已中止，重试只会再失败）。 */
  signal?: AbortSignal
}

export type QueryParams = Record<string, string | number | boolean | null | undefined>

export interface CursorPager<T> {
  /** 取下一页；没有更多数据时返回 null。原始 query（含 limit）在整轮翻页中保持不变。 */
  next(): Promise<CursorPage<T> | null>
  /** 已累计取到的条目 */
  readonly collected: T[]
  readonly exhausted: boolean
  /** 最多取 maxPages 页，用于"下拉加载更多"的兜底上限。 */
  collect(maxPages?: number): Promise<T[]>
}

export interface V2Client {
  readonly options: Required<Pick<V2ClientOptions, 'baseUrl' | 'clientVersion' | 'cacheTtlMs' | 'timeoutMs' | 'maxRetries' | 'baseBackoffMs'>>
  request<T>(method: V2Method, path: string, options?: RequestOptions, query?: QueryParams, body?: unknown): Promise<T>
  get<T>(path: string, query?: QueryParams, options?: RequestOptions): Promise<T>
  post<T>(path: string, body?: unknown, options?: RequestOptions, query?: QueryParams): Promise<T>
  put<T>(path: string, body?: unknown, options?: RequestOptions, query?: QueryParams): Promise<T>
  patch<T>(path: string, body?: unknown, options?: RequestOptions, query?: QueryParams): Promise<T>
  del<T>(path: string, options?: RequestOptions, query?: QueryParams): Promise<T>
  page<T>(path: string, query?: QueryParams, options?: RequestOptions): Promise<CursorPage<T>>
  nextPage<T>(path: string, current: CursorPage<T>, query?: QueryParams): Promise<CursorPage<T> | null>
  pager<T>(path: string, query?: QueryParams, options?: RequestOptions): CursorPager<T>
  collectPages<T>(path: string, query?: QueryParams, maxPages?: number): Promise<T[]>
  currentIdempotencyKey(): string | undefined
  currentAccessToken(): string | null
  clearCache(scope?: string): void
  cacheScope(): string
}

// ==================== 工具 ====================

/** FNV-1a 32 位；只用指纹参与缓存 key，绝不记录/上送 token 原文。 */
export function fingerprint(token: string | null): string {
  if (!token) return 'anon'
  let hash = 0x811c9dc5
  for (let index = 0; index < token.length; index += 1) {
    hash ^= token.charCodeAt(index)
    hash = Math.imul(hash, 0x01000193) >>> 0
  }
  return hash.toString(36)
}

/**
 * 从 access token 的 JWT 载荷取服务端签发的租户声明，仅用于缓存隔离。
 * 取值绝不进入请求体/查询参数/请求头（规则 4）；解不出就退化为 token 指纹。
 */
export function tenantScope(token: string | null): string {
  if (!token) return 'anon'
  const segments = token.split('.')
  if (segments.length < 2) return fingerprint(token)
  try {
    const payload = JSON.parse(base64UrlDecode(segments[1])) as unknown
    if (!isRecord(payload)) return 'unknown'
    const tenant = readStringField(payload, 'tenantId') ?? readNumberField(payload, 'tenantId')
    return tenant === undefined ? 'unknown' : String(tenant)
  } catch {
    return 'malformed'
  }
}

const B64_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

/** 手写 base64url 解码：小程序运行时无 atob，也避免使用已废弃的 escape/unescape。 */
export function base64UrlDecode(input: string): string {
  const normalized = input.replace(/-/g, '+').replace(/_/g, '/')
  const padded = normalized + '='.repeat((4 - (normalized.length % 4)) % 4)
  const bytes: number[] = []
  for (let index = 0; index < padded.length; index += 4) {
    const chunk = [0, 1, 2, 3].map((offset) => {
      const char = padded[index + offset]
      return char === '=' ? 64 : B64_ALPHABET.indexOf(char)
    })
    if (chunk.some((value) => value < 0)) throw new Error('非法 base64url 载荷')
    const [a, b, c, d] = chunk.map((value) => (value === 64 ? 0 : value))
    bytes.push(((a << 2) | (b >> 4)) & 0xff)
    bytes.push(((b << 4) | (c >> 2)) & 0xff)
    bytes.push(((c << 6) | d) & 0xff)
  }
  const trimmed = trimBase64Tail(bytes, padded)
  let binary = ''
  for (const byte of trimmed) binary += String.fromCharCode(byte)
  return decodeUtf8(binary)
}

function trimBase64Tail(bytes: number[], padded: string): number[] {
  const padding = padded.endsWith('==') ? 2 : padded.endsWith('=') ? 1 : 0
  return padding === 0 ? bytes : bytes.slice(0, Math.max(0, bytes.length - padding))
}

function decodeUtf8(binary: string): string {
  const bytes = new Uint8Array(binary.length)
  for (let index = 0; index < binary.length; index += 1) bytes[index] = binary.charCodeAt(index) & 0xff
  if (typeof TextDecoder !== 'undefined') return new TextDecoder('utf-8').decode(bytes)
  return binary
}

const IDEMPOTENCY_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-'

/** 生成 [A-Za-z0-9_-]{8,64}；优先 crypto，小程序无 crypto 时退化到 Math.random + 时间戳。 */
export function generateIdempotencyKey(random?: () => number): string {
  const length = 32
  const cryptoObject = (globalThis as { crypto?: CryptoLike }).crypto
  const bytes = new Uint8Array(length)
  if (cryptoObject && typeof cryptoObject.getRandomValues === 'function') {
    cryptoObject.getRandomValues(bytes)
  } else {
    const generator = random ?? Math.random
    const seed = Date.now()
    for (let index = 0; index < length; index += 1) {
      bytes[index] = Math.floor(generator() * 256) ^ ((seed >> (index % 8)) & 0xff) ^ ((index * 31) & 0xff)
    }
  }
  let value = ''
  for (let index = 0; index < length; index += 1) value += IDEMPOTENCY_ALPHABET[bytes[index] % IDEMPOTENCY_ALPHABET.length]
  return value
}

interface CryptoLike {
  getRandomValues?: (buffer: Uint8Array) => Uint8Array
}

function buildQuery(query?: QueryParams): string {
  if (!query) return ''
  const pairs: string[] = []
  for (const [key, value] of Object.entries(query)) {
    if (value === undefined || value === null) continue
    pairs.push(`${encodeURIComponent(key)}=${encodeURIComponent(String(value))}`)
  }
  return pairs.length > 0 ? `?${pairs.join('&')}` : ''
}

/** 规则 4 的客户端侧兜底：契约禁用租户字段（schoolId/school_id/targetSchoolId）出现在请求面里都直接失败。 */
const FORBIDDEN_TENANT_KEYS: readonly string[] = FORBIDDEN_TENANT_FIELDS.map((field) => field.toLowerCase())
/**
 * V2 只支持游标分页（cursor/limit）：契约禁用的页码分页字段（page/pageNum/pageSize/size/offset/
 * total/pageToken/nextPageToken）出现在请求面里同样直接失败——带着页码参数打 V2 端点，轻则参数
 * 被服务端忽略返回"第一页"，重则被网关当成 V1 风格请求处理，调用方还以为分页成功了。
 */
const FORBIDDEN_PAGINATION_KEYS: readonly string[] = FORBIDDEN_PAGINATION_FIELDS.map((field) => field.toLowerCase())

export function assertNoTenantField(query: QueryParams | undefined, body: unknown): void {
  for (const key of Object.keys(query ?? {})) {
    if (FORBIDDEN_TENANT_KEYS.includes(key.toLowerCase())) throw new Error(`V2 请求不得携带租户字段查询参数（${key}）：租户上下文由 access token 决定`)
    if (FORBIDDEN_PAGINATION_KEYS.includes(key.toLowerCase())) throw new Error(`V2 查询参数不得携带页码分页字段（${key}）：V2 只支持游标分页（cursor/limit）`)
  }
  const walk = (node: unknown, seen: Set<unknown>, trail: string): void => {
    if (Array.isArray(node)) {
      for (const item of node) walk(item, seen, `${trail}[]`)
      return
    }
    if (!isRecord(node) || seen.has(node)) return
    seen.add(node)
    for (const [key, value] of Object.entries(node)) {
      if (FORBIDDEN_TENANT_KEYS.includes(key.toLowerCase())) throw new Error(`V2 请求体不得携带租户字段（${trail}.${key}）：租户上下文由 access token 决定`)
      if (FORBIDDEN_PAGINATION_KEYS.includes(key.toLowerCase())) throw new Error(`V2 请求体不得携带页码分页字段（${trail}.${key}）：V2 只支持游标分页（cursor/limit）`)
      walk(value, seen, `${trail}.${key}`)
    }
  }
  walk(body, new Set<unknown>(), 'body')
}

// ==================== sessionStorage 令牌存储（实现见 ./session.ts） ====================

// 密钥名与探针放在 session.ts：路由守卫只需要"有没有 V2 会话"，
// 不该为了这一个问题把整个客户端（重试/刷新排队/幂等）拉进首屏 chunk。
// 这里是"导入 + 转出"而不是纯 re-export：客户端自己要拿 createSessionTokenStore() 当缺省令牌库。
import { createSessionTokenStore, hasV2SessionToken, stableTokenSession } from './session'

export { createSessionTokenStore, hasV2SessionToken }

export function createMemoryTokenStore(initial?: { access?: string | null; refresh?: string | null }): TokenStore {
  const store: { access: string | null; refresh: string | null } = {
    access: initial?.access ?? null,
    refresh: initial?.refresh ?? null,
  }
  return {
    getAccessToken: () => store.access,
    getRefreshToken: () => store.refresh,
    saveTokens(tokens: AuthTokens) {
      store.access = tokens.accessToken
      store.refresh = tokens.refreshToken
    },
    clear() {
      store.access = null
      store.refresh = null
    },
  }
}

// ==================== 跨 tab 刷新互斥 ====================

interface CrossTabLockManager {
  request<R>(name: string, callback: () => Promise<R>): Promise<R>
}

/**
 * refreshToken 在 localStorage 里被同源所有标签页共享，而轮换是「读旧值 → POST → 写新值」：
 * 两个 tab 在同一窗口内各读到同一份旧值时，后提交者按 AUTH_REFRESH_REPLAY 裁决，服务端
 * 撤销整条会话族——所有 tab 一起被登出。Web Locks 把这段读改写变成跨 tab 原子；等待方
 * 拿到锁后在锁内重读 store，读到的已是前一个 tab 轮换出的新值，天然不会重放。不可用环境
 * （无 Web Locks 的老浏览器/非安全上下文）退化为仅本 tab 单飞，与旧行为一致。
 */
function withCrossTabRefreshLock<T>(body: () => Promise<T>): Promise<T> {
  const locks = (globalThis as { navigator?: { locks?: CrossTabLockManager } }).navigator?.locks
  if (!locks?.request) return body()
  return locks.request('v2-admin-refresh', body)
}

// ==================== 默认传输：fetch ====================

async function fetchTransport(request: TransportRequest): Promise<TransportResponse> {
  if (typeof fetch !== 'function') throw new NetworkError('当前环境没有 fetch，也无法注入自定义 transport')
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), request.timeoutMs)
  // 外部 signal 与超时 signal 合并：任一触发都中止。AbortSignal.any 在现代浏览器 / node ≥ 20 可用；
  // 不可用时退化为"外部 abort 事件驱动内部 controller"，超时与外部中止两条语义都保留。
  let signal: AbortSignal = controller.signal
  const external = request.signal
  if (external) {
    const anyFn = (AbortSignal as unknown as { any?: (signals: AbortSignal[]) => AbortSignal }).any
    if (typeof anyFn === 'function') {
      signal = anyFn([external, controller.signal])
    } else {
      if (external.aborted) controller.abort()
      else external.addEventListener('abort', () => controller.abort(), { once: true })
    }
  }
  try {
    const response = await fetch(request.url, {
      method: request.method,
      headers: request.headers,
      body: request.body,
      signal,
    })
    const headers: Record<string, string> = {}
    response.headers?.forEach?.((value: string, key: string) => {
      headers[key.toLowerCase()] = value
    })
    return { status: response.status, body: await response.text(), headers }
  } catch (cause) {
    throw new NetworkError('网络中断或请求超时', cause)
  } finally {
    clearTimeout(timer)
  }
}

// ==================== 客户端主体 ====================

interface PendingEntry {
  promise: Promise<unknown>
}

/** 游标翻页器：首页带缓存，后续页强制 skipCache，避免用同一快照反复前进。 */
class CursorPagerImpl<T> implements CursorPager<T> {
  private cursor: string | null = null
  private started = false
  private done = false
  private readonly bucket: T[] = []

  constructor(
    private readonly client: V2Client,
    private readonly path: string,
    private readonly query?: QueryParams,
    private readonly options?: RequestOptions,
  ) {}

  get collected(): T[] {
    return this.bucket
  }

  get exhausted(): boolean {
    return this.done
  }

  async next(): Promise<CursorPage<T> | null> {
    if (this.done) return null
    const query = withCursor(this.query, this.started ? this.cursor : undefined)
    const envelope = await this.client.request<unknown>('GET', this.path, { ...this.options, skipCache: this.started }, query)
    const page = normalizePage<T>(envelope)
    this.started = true
    this.bucket.push(...page.items)
    this.cursor = page.nextCursor
    if (!page.hasMore || !page.nextCursor) this.done = true
    return page
  }

  async collect(maxPages = 10): Promise<T[]> {
    for (let index = 0; index < maxPages; index += 1) {
      const page = await this.next()
      if (!page) break
    }
    return this.bucket
  }
}

/**
 * V2 的源用**自己的**环境变量，缺省同源（`''` → 请求打在页面自己的 origin 上的 /api/v2）。
 *
 * 原来这里读的是 `VITE_API_BASE`——那是 V1 的基址（dev 里是 `http://localhost:8082`），
 * 于是整个 V2 页面族在真浏览器里把登录 POST 到 `http://localhost:8082/api/v2/auth/login`，
 * V1 服务没起就是"网络不可达"，起了也是 404：页面族在浏览器里一条都不通。
 * V1/V2 是两个会话域，源也不该共用一个变量。
 */
export function resolveV2BaseUrl(env: Record<string, string | undefined>): string {
  // 去掉尾部斜杠：`https://host/` + `/api/v2/...` 会拼出双斜杠路径，部分网关按两个路径段处理直接 404。
  return (env.VITE_V2_API_BASE ?? '').replace(/\/+$/, '')
}

export function currentV2BaseUrl(): string {
  // node（vitest）里 import.meta.env 不存在，缺省同源即可
  const env = typeof import.meta !== 'undefined' && import.meta.env ? import.meta.env : undefined
  return resolveV2BaseUrl({ VITE_V2_API_BASE: env?.VITE_V2_API_BASE })
}

export function createV2Client(options: V2ClientOptions = {}): V2Client {
  const resolved = {
    // 注入的 baseUrl 同样剥尾斜杠（resolveV2BaseUrl 已处理 env 路径；这里对显式注入兜底）
    baseUrl: (options.baseUrl ?? currentV2BaseUrl()).replace(/\/+$/, ''),
    clientVersion: options.clientVersion ?? '2.0.0',
    cacheTtlMs: options.cacheTtlMs ?? DEFAULT_CACHE_TTL_MS,
    timeoutMs: options.timeoutMs ?? DEFAULT_TIMEOUT_MS,
    maxRetries: options.maxRetries ?? DEFAULT_MAX_RETRIES,
    baseBackoffMs: options.baseBackoffMs ?? DEFAULT_BASE_BACKOFF_MS,
  }
  const tokens = options.tokens ?? createSessionTokenStore()
  const device = options.device ?? defaultDeviceIdentity()
  const transport = options.transport ?? fetchTransport
  const sleep = options.sleep ?? ((ms: number) => new Promise<void>((resolve) => { setTimeout(resolve, ms) }))
  const idGenerator = options.idGenerator ?? (() => generateIdempotencyKey())
  const cache = new LruCache<string, { data: unknown; timestamp: number }>()
  /** 作用域 → 该作用域内的缓存 key，写后只失效自己的数据。 */
  const scopeKeys = new Map<string, Set<string>>()
  const pending = new Map<string, PendingEntry>()
  let refreshInFlight: Promise<string | null> | null = null
  let lastIdempotencyKey: string | undefined

  function remember(scope: string, key: string): void {
    let set = scopeKeys.get(scope)
    if (!set) {
      set = new Set<string>()
      scopeKeys.set(scope, set)
    }
    set.add(key)
    // LRU 淘汰不会回调，这里兜底防止索引无界增长（超限时整体失效，方向是安全的）
    if (set.size > 400) {
      for (const stale of set) cache.delete(stale)
      set.clear()
    }
  }

  function invalidateScope(scope: string): void {
    const keys = scopeKeys.get(scope)
    if (!keys) return
    for (const key of keys) cache.delete(key)
    keys.clear()
  }

  function scope(): string {
    const access = tokens.getAccessToken()
    return `${fingerprint(access)}:${tenantScope(access)}`
  }

  function resolvePath(path: string): string {
    if (!path.startsWith(API_V2_PREFIX)) {
      throw new Error(`V2 客户端只允许 ${API_V2_PREFIX} 前缀路径，收到 ${path}`)
    }
    if (path.includes('/v1/')) throw new Error(`V2 客户端拒绝 V1 路径：${path}`)
    return `${resolved.baseUrl}${path}`
  }

  function headersFor(access: string | null, spec: { method: V2Method; anonymous?: boolean; idempotencyKey?: string; extra?: Record<string, string>; json: boolean }): Record<string, string> {
    const headers: Record<string, string> = {
      Accept: 'application/json',
      'X-Client-Version': resolved.clientVersion,
      ...(spec.extra ?? {}),
    }
    if (spec.json) headers['Content-Type'] = 'application/json'
    if (!spec.anonymous && access) headers.Authorization = `Bearer ${access}`
    if (spec.idempotencyKey) headers['Idempotency-Key'] = spec.idempotencyKey
    return headers
  }

  /** 429/503 才读 Retry-After（HTTP 头名大小写不敏感；非整数/负数一律视为没给建议）。 */
  function retryAfterOf(status: number, headers: Record<string, string> | undefined): number | null {
    if (status !== 429 && status !== 503) return null
    if (!headers) return null
    const key = Object.keys(headers).find((name) => name.toLowerCase() === 'retry-after')
    if (key === undefined) return null
    const seconds = Number.parseInt(String(headers[key]).trim(), 10)
    return Number.isFinite(seconds) && seconds >= 0 ? seconds : null
  }

  function toError(status: number, rawBody: string, headers?: Record<string, string>): V2ApiError {
    const retryAfterSeconds = retryAfterOf(status, headers)
    let parsed: unknown = undefined
    const trimmed = rawBody.trim()
    if (trimmed.startsWith('{') || trimmed.startsWith('[')) {
      try {
        parsed = JSON.parse(trimmed)
      } catch {
        parsed = undefined
      }
    }
    if (isErrorEnvelope(parsed)) {
      const envelope = parsed
      return new V2ApiError({
        code: envelope.code,
        number: envelope.number,
        httpStatus: envelope.httpStatus,
        message: envelope.message,
        traceId: envelope.traceId,
        retryable: envelope.retryable,
        details: isRecord(envelope.details) ? envelope.details : {},
        envelope: true,
        retryAfterSeconds,
      })
    }
    return new V2ApiError({
      code: status === 401 ? 'AUTH_TOKEN_EXPIRED' : 'INTERNAL_ERROR',
      number: 0,
      httpStatus: status,
      message: `网关或旧服务返回了非契约响应体（HTTP ${status}）`,
      traceId: '',
      retryable: status === 429 || status >= 500,
      details: {},
      envelope: false,
      retryAfterSeconds,
    })
  }

  async function rawCall(spec: {
    method: V2Method
    path: string
    query?: QueryParams
    body?: unknown
    access: string | null
    anonymous?: boolean
    idempotencyKey?: string
    extra?: Record<string, string>
    signal?: AbortSignal
  }): Promise<{ status: number; json: unknown | undefined; error?: V2ApiError; raw: string }> {
    const hasBody = spec.body !== undefined && spec.body !== null
    const response = await transport({
      url: `${resolvePath(spec.path)}${buildQuery(spec.query)}`,
      method: spec.method,
      headers: headersFor(spec.access, { method: spec.method, anonymous: spec.anonymous, idempotencyKey: spec.idempotencyKey, extra: spec.extra, json: hasBody }),
      body: hasBody ? JSON.stringify(spec.body) : undefined,
      timeoutMs: resolved.timeoutMs,
      signal: spec.signal,
    })
    if (response.status >= 400) {
      return { status: response.status, json: undefined, error: toError(response.status, response.body, response.headers), raw: response.body }
    }
    const trimmed = response.body.trim()
    if (trimmed === '') return { status: response.status, json: undefined, raw: response.body }
    try {
      return { status: response.status, json: JSON.parse(trimmed) as unknown, raw: response.body }
    } catch (cause) {
      throw new NetworkError(`响应不是合法 JSON（${spec.method} ${spec.path}）`, cause)
    }
  }

  /** 单飞刷新：并发 401 只会真正刷新一次，其余等待同一个 Promise；跨 tab 由 Web Locks 串行化（防重放撤族）。 */
  async function refreshOnce(expectedSession: string): Promise<string | null> {
    if (refreshInFlight) return refreshInFlight
    refreshInFlight = withCrossTabRefreshLock(async () => {
      // refreshToken 必须在锁内重读：等锁期间别的 tab 可能已经轮换过。
      // 轮换过就用新值继续这一轮刷新（旧值重放会被服务端判 AUTH_REFRESH_REPLAY 撤整族）；
      // 这里不能 throw——throw 会让后到 tab 拿着自己那条 401 直接失败。
      if (stableTokenSession(tokens.getAccessToken()) !== expectedSession) throw new NetworkError('Review session changed')
      const refreshToken = tokens.getRefreshToken()
      if (!refreshToken) {
        tokens.clear()
        return null
      }
      try {
        const result = await rawCall({
          method: 'POST',
          path: REFRESH_PATH,
          body: {
            refreshToken,
            // 与签发时同一对设备标识：服务端 sameDevice 不匹配就撤销整条会话族。
            deviceId: device.deviceId(),
            deviceFingerprint: device.deviceFingerprint(),
          } satisfies components['schemas']['AuthRefreshRequest'],
          access: null,
          anonymous: true,
          // 刷新端点自身也必须带幂等键（规则 3）；单飞保证同一轮刷新只发一次。
          idempotencyKey: idGenerator(),
        })
        // 只有服务端明确判定会话已死才清令牌。429/5xx、裸 401、其它 401 信封都只表示
        // “这一轮没刷成”，原样上抛；否则限流或网关故障会把仍可恢复的会话误判成登出。
        if (stableTokenSession(tokens.getAccessToken()) !== expectedSession || tokens.getRefreshToken() !== refreshToken) {
          throw new NetworkError('Review session changed')
        }
        if (result.error) {
          if (result.status === 401 && classifyUnauthorized(result.error) === 'clear') {
            tokens.clear()
            return null
          }
          throw result.error
        }
        const json = result.json
        // 非 2xx 已在上面分流；2xx 但令牌形状不符是契约违约，不能据此推断会话已死。
        if (!isRecord(json) || typeof json.accessToken !== 'string' || typeof json.refreshToken !== 'string'
          || json.tokenType !== 'Bearer') {
          throw new NetworkError('刷新响应缺少有效令牌')
        }
        const rotated: AuthTokens = {
          accessToken: json.accessToken,
          refreshToken: json.refreshToken,
          tokenType: 'Bearer',
          expiresInSeconds: readNumberField(json, 'expiresInSeconds') ?? 0,
          tenantId: readStringField(json, 'tenantId'),
          tenantVersion: readNumberField(json, 'tenantVersion'),
        }
        tokens.saveTokens(rotated)
        return rotated.accessToken
      } catch (cause) {
        // 与小程序端同一口径（两处必须一起改）：传输层失败（弱网/超时）是"这次没刷成"，
        // 不是"会话已死"。保留令牌把 NetworkError 浮出；清会话只发生在服务端明确裁决的分支。
        if (cause instanceof NetworkError || cause instanceof V2ApiError) throw cause
        throw new NetworkError('刷新请求失败', cause)
      }
    }).finally(() => {
      refreshInFlight = null
    })
    return refreshInFlight
  }

  function backoff(attempt: number): number {
    const exponential = resolved.baseBackoffMs * 2 ** attempt
    const capped = Math.min(exponential, MAX_BACKOFF_MS)
    return Math.round(capped / 2 + Math.random() * (capped / 2))
  }

  async function execute<T>(spec: {
    method: V2Method
    path: string
    query?: QueryParams
    body?: unknown
    options?: RequestOptions
  }): Promise<T> {
    // 规则 4 的兜底：放在 async 边界内，违约以 rejected Promise 呈现，不会炸穿调用栈
    assertNoTenantField(spec.query, spec.body)
    const isWrite = spec.method !== 'GET'
    const idempotencyKey = isWrite ? (spec.options?.idempotencyKey ?? idGenerator()) : undefined
    if (isWrite && idempotencyKey && !IDEMPOTENCY_KEY_PATTERN.test(idempotencyKey)) {
      throw new Error(`Idempotency-Key 必须匹配 [A-Za-z0-9_-]{8,64}，收到 "${idempotencyKey}"`)
    }
    if (isWrite) lastIdempotencyKey = idempotencyKey
    const access0 = spec.options?.anonymous ? null : tokens.getAccessToken()
    const cacheable = spec.method === 'GET' && !spec.options?.skipCache && !isWrite
    const currentScope = scope()
    const cacheKey = `${currentScope}|${spec.method}|${resolvePath(spec.path)}${buildQuery(spec.query)}`
    const ttl = NO_CACHE_FRAGMENTS.some((fragment) => spec.path.includes(fragment)) ? 0 : resolved.cacheTtlMs

    if (cacheable && ttl > 0) {
      const hit = cache.get(cacheKey)
      if (hit && Date.now() - hit.timestamp < ttl) return hit.data as T
    }
    if (cacheable) {
      const inflight = pending.get(cacheKey)
      if (inflight) return inflight.promise as Promise<T>
    }

    const run = async (): Promise<T> => {
      let refreshedOnce = false
      let access = access0
      let expectedSession = stableTokenSession(access0)
      const maxAttempts = resolved.maxRetries + 1
      let lastError: V2ApiError | NetworkError | undefined
      for (let attempt = 0; attempt < maxAttempts; attempt += 1) {
        let response: { status: number; json: unknown | undefined; error?: V2ApiError; raw: string }
        try {
          spec.options?.assertCurrent?.()
          response = await rawCall({
            method: spec.method,
            path: spec.path,
            query: spec.query,
            body: spec.body,
            access,
            anonymous: spec.options?.anonymous,
            idempotencyKey,
            extra: spec.options?.headers,
            signal: spec.options?.signal,
          })
        } catch (cause) {
          // 传输层失败：写操作带幂等键，重试同一 key 不会二次提交
          lastError = cause instanceof NetworkError ? cause : new NetworkError('请求失败', cause)
          if (spec.options?.skipRetry || attempt === maxAttempts - 1) throw lastError
          // 外部已中止的请求不进退避重试：signal 保持在 aborted，重试只会立刻再失败并白耗退避等待
          if (spec.options?.signal?.aborted) throw lastError
          await sleep(backoff(attempt))
          continue
        }

        if (response.status === 426) {
          const error = response.error ?? toError(426, response.raw)
          const upgrade = new ClientUpgradeRequiredError(error)
          options.onClientUpgrade?.(upgrade)
          throw upgrade
        }

        if (response.status === 401) {
          const error = response.error ?? toError(401, response.raw)
          spec.options?.assertCurrent?.()
          if (stableTokenSession(tokens.getAccessToken()) !== expectedSession) throw error
          const action = classifyUnauthorized(error)
          if (action === 'surface') throw error
          // 匿名请求（登录/验证码/找回密码）的 401 只说明"这一次匿名调用失败"（口令错、验证码过期、
          // 或网关裸 401 抖动），与本地已存的会话无关：这里若清令牌/触发全局登出回调，会把其他标签页
          // 的在用会话一起抹掉。裸 401 网关后面照常登录即可。刷新端点自身（REFRESH_PATH）除外——
          // 会话确实被判死才走到那，保留"清 + 回调"的原行为。
          if (spec.options?.anonymous && spec.path !== REFRESH_PATH) throw error
          if (action === 'clear' || spec.path === REFRESH_PATH || refreshedOnce) {
            tokens.clear()
            options.onUnauthorized?.(error)
            throw error
          }
          // 单飞刷新；并发 401 的请求都 await 同一个 Promise
          const next = await refreshOnce(expectedSession)
          spec.options?.assertCurrent?.()
          if (!next) {
            options.onUnauthorized?.(error)
            throw error
          }
          refreshedOnce = true
          access = next
          expectedSession = stableTokenSession(next)
          attempt -= 1 // 重放不计入退避重试次数（幂等键保持不变）
          continue
        }

        if (response.error) {
          const error = response.error
          if (error.code === WRITE_FROZEN_CODE) options.onWriteFrozen?.(error)
          lastError = error
          // 4xx（429 除外）是服务端对"这一条命令"作出的裁决：重发同一份请求体不会改变结论。
          // 带一次性 otpCode 的高危写尤其不能盲重试——真浏览器实测到 409 OPTIMISTIC_LOCK_CONFLICT
          // 被自动重放成 401 AUTH_MFA_INVALID，管理员看到的是"校验码错了"，而真实原因是版本过期。
          // 429/5xx 才是"没处理，稍后再试"，那条幂等键保证重发不会二次提交。
          const verdict = error.httpStatus >= 400 && error.httpStatus < 500 && error.httpStatus !== 429
          const mayRetry = error.retryable && !verdict && !spec.options?.skipRetry && attempt < maxAttempts - 1
          if (!mayRetry) throw error
          await sleep(backoff(attempt))
          continue
        }

        const data = response.json as T
        if (isWrite) {
          invalidateScope(currentScope)
          // 写请求经历 401 刷新后令牌已轮换：失效窗口内并发 GET 可能在新指纹作用域下写入缓存，
          // 只清捕获时的旧作用域会漏掉它们（TTL 内读到旧事实）。重算当前作用域，新旧两把一起清。
          const scopeNow = scope()
          if (scopeNow !== currentScope) invalidateScope(scopeNow)
        }
        if (cacheable && ttl > 0) {
          cache.set(cacheKey, { data, timestamp: Date.now() })
          remember(currentScope, cacheKey)
        }
        return data
      }
      throw lastError ?? new NetworkError('请求未成功')
    }

    if (!cacheable) return run()
    const promise = run().finally(() => {
      pending.delete(cacheKey)
    })
    pending.set(cacheKey, { promise })
    return promise as Promise<T>
  }

  const client: V2Client = {
    options: resolved,
    request<T>(method: V2Method, path: string, options?: RequestOptions, query?: QueryParams, body?: unknown) {
      return execute<T>({ method, path, query, body, options })
    },
    get<T>(path: string, query?: QueryParams, options?: RequestOptions) {
      return execute<T>({ method: 'GET', path, query, options })
    },
    post<T>(path: string, body?: unknown, options?: RequestOptions, query?: QueryParams) {
      return execute<T>({ method: 'POST', path, query, body, options })
    },
    put<T>(path: string, body?: unknown, options?: RequestOptions, query?: QueryParams) {
      return execute<T>({ method: 'PUT', path, query, body, options })
    },
    patch<T>(path: string, body?: unknown, options?: RequestOptions, query?: QueryParams) {
      return execute<T>({ method: 'PATCH', path, query, body, options })
    },
    del<T>(path: string, options?: RequestOptions, query?: QueryParams) {
      return execute<T>({ method: 'DELETE', path, query, options })
    },
    page<T>(path: string, query?: QueryParams, options?: RequestOptions): Promise<CursorPage<T>> {
      return client.request<CursorPage<T>>('GET', path, options, { ...(query ?? {}) })
        .then((envelope) => normalizePage<T>(envelope))
    },
    nextPage<T>(path: string, current: CursorPage<T>, query?: QueryParams): Promise<CursorPage<T> | null> {
      if (!current.hasMore || !current.nextCursor) return Promise.resolve(null)
      return client.request<unknown>('GET', path, { skipCache: true }, withCursor(query, current.nextCursor))
        .then((envelope) => normalizePage<T>(envelope))
    },
    pager<T>(path: string, query?: QueryParams, options?: RequestOptions): CursorPager<T> {
      return new CursorPagerImpl<T>(client, path, query, options)
    },
    collectPages<T>(path: string, query?: QueryParams, maxPages = 10): Promise<T[]> {
      return client.pager<T>(path, query).collect(maxPages)
    },
    currentIdempotencyKey() {
      return lastIdempotencyKey
    },
    currentAccessToken() {
      return tokens.getAccessToken()
    },
    clearCache(target?: string) {
      if (target) invalidateScope(target)
      else {
        for (const scopeName of [...scopeKeys.keys()]) invalidateScope(scopeName)
        cache.clear()
      }
    },
    cacheScope() {
      return scope()
    },
  }
  return client
}

function withCursor(query: QueryParams | undefined, cursor: string | null | undefined): QueryParams {
  const merged: QueryParams = { ...(query ?? {}) }
  if (cursor) merged.cursor = cursor
  else delete merged.cursor
  return merged
}

/** 游标信封归一化：契约外字段一律忽略，缺 items 视为契约违约。 */
export function normalizePage<T>(value: unknown): CursorPage<T> {
  if (!isRecord(value) || !Array.isArray(value.items)) {
    throw new V2ApiError({
      code: 'INTERNAL_ERROR',
      number: 10_004,
      httpStatus: 500,
      message: '列表响应缺少 items，违反游标分页契约',
      traceId: '',
      retryable: false,
      details: isRecord(value) ? value : {},
      envelope: false,
      retryAfterSeconds: null,
    })
  }
  const nextCursor = value.nextCursor
  const hasMore = readBooleanField(value, 'hasMore') ?? false
  return {
    items: value.items as T[],
    nextCursor: typeof nextCursor === 'string' ? nextCursor : null,
    hasMore,
    ...(typeof value.serverNow === 'string' ? { serverNow: value.serverNow } : {}),
  }
}

/** 默认客户端（页面直接 import；测试与 SSR 侧用 createV2Client 注入自己的依赖）。 */
export const apiClient = createV2Client()

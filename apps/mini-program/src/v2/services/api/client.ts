/**
 * 肥哥校园 **V2** 请求核心 — 小程序端（Taro 环境 / Taro.request 传输）
 *
 * 与 `apps/admin/src/v2/api/client.ts` 是同一套 V2 协议实现，只有运行环境差异：
 * baseUrl 来自 `config/{dev,prod}.ts` 的 defineConstants（不读 .env）、令牌存 Taro storage、
 * 传输走 Taro.request。协议规则一致：
 *  - 一律 `/api/v2`；无 V1 信封，成功响应即业务体。
 *  - 写操作自动生成并**复用** `Idempotency-Key`（401 重放与退避重试都保持同一 key ⇒ 重试不会二次提交）。
 *  - 401 单飞刷新队列：并发 401 只刷新一次，其余排队重放一次。
 *  - 426 `CLIENT_UPGRADE_REQUIRED` 不重试、不刷新，直接触发强更（小程序走重新进入/升级提示）。
 *  - 只对 `$Error.retryable === true`（或 5xx/429/网络中断）做指数退避重试。
 *  - 响应缓存按 `token 指纹 + 服务端签发的租户` 隔离；写后只失效本作用域。
 *  - GET 并发去重；游标分页用 `pager/page/nextPage/collectPages`。
 *  - 请求体或查询参数出现 `schoolId` 一律拒绝。
 *
 * 只从 `@feige/api-core` 复用公开的 LruCache；刻意不使用 V1 的 `CommonResult`/`ApiError`。
 */
import Taro from '@tarojs/taro'
import { LruCache } from '@feige/api-core'
import { FORBIDDEN_TENANT_FIELDS, FORBIDDEN_PAGINATION_FIELDS } from '../../../../../../packages/api-contract/src/guards'
import { defaultDeviceIdentity, type DeviceIdentity } from './device'
import {
  acquireRefreshLease,
  releaseRefreshLease,
  startRefreshLeaseHeartbeat,
  waitForCrossTabRefresh,
} from './refresh-lease'
import type { components } from '@api-schema'

export type V2ErrorEnvelope = components['schemas']['Error']
export type ErrorCode = components['schemas']['ErrorCode']
export type AuthTokens = components['schemas']['AuthTokens']
export type CursorPage<T> = {
  items: T[]
  nextCursor: string | null
  hasMore: boolean
  /**
   * 信封级附帽数字（来源：GET /notifications 的 unreadCount、GET /follows 的 total）。
   * normalizePage 只透传"确实是有限非负数字"的值；契约没给就不存在该字段，页面不得假装有。
   */
  unreadCount?: number
  /**
   * 关系/集合的真实总数（来源：GET /follows 的 total，论坛 P3-8）。
   * 注意它与 items.length 不是一回事：隐私不可见的人不进 items，但关系仍计入 total。
   */
  total?: number
}

export const API_V2_PREFIX = '/api/v2'
/** 单飞刷新使用的路径：客户端内部调用面，也一并登记进契约对账。 */
export const REFRESH_PATH = '/api/v2/auth/refresh'
export const IDEMPOTENCY_KEY_PATTERN = /^[A-Za-z0-9_-]{8,64}$/
export const CLIENT_UPGRADE_REQUIRED_CODE = 'CLIENT_UPGRADE_REQUIRED'
export const WRITE_FROZEN_CODE = 'WRITE_FROZEN'

/**
 * 一次刷新尝试的结局（P2-2）。
 *  - `ok`          拿到新 access 令牌，调用方重放原请求；
 *  - `dead`        服务端/存储明确判定会话已死（无 refresh token、载荷不合契约、令牌被清）→ 登出；
 *  - `unavailable` 这一轮没刷成（跨标签拿不到租约/持有者不产出）——**会话未死**，
 *                  保留令牌只把原 401 抛出去，绝不 reLaunch 登录页。
 */
export type RefreshOutcome =
  | { kind: 'ok'; accessToken: string }
  | { kind: 'dead' }
  | { kind: 'unavailable' }

/** 跨标签抢租约的最大轮次：每轮含一次"等租约空出"（最长一个 TTL）。 */
export const MAX_REFRESH_LEASE_ATTEMPTS = 3

const DEFAULT_CACHE_TTL_MS = 5_000
const DEFAULT_TIMEOUT_MS = 15_000
const UPLOAD_TIMEOUT_MS = 60_000
const DEFAULT_MAX_RETRIES = 2
const DEFAULT_BASE_BACKOFF_MS = 400
const MAX_BACKOFF_MS = 8_000
/** T2.12：距过期不足该窗口时，请求前先主动刷新（避免撞 401 才换新）。 */
const PROACTIVE_REFRESH_WINDOW_MS = 30_000
// 权限可以在同一 token 有效期内改变。每次独立读取都由服务端重判，包括上一请求尚未完成的时候。
const CURRENT_ACCESS_PATH = /^\/api\/v2\/(?:contents|feed|topics|boards|search|users|media|dm|comments|favorites|notifications|auth\/me\/effective-actions)(?:[/?]|$)/
const NO_CACHE_FRAGMENTS = ['/notifications', '/dm/', '/comments', '/replies', '/wallet/ledger', '/verifications/me']

// MP-001 同源规则：weapp 生产必须显式注入 API 地址（缺配置当场拒绝启动）；
// H5 生产默认 ''（同源部署，/api/v2 由部署侧 nginx 反代），显式注入了地址则照用；
// dev 兜底本机后端（AGENTS.md 规定 8092）。
const injectedBaseUrl = process.env.TARO_APP_API
const IS_H5 = process.env.TARO_ENV === 'h5'
if (!IS_H5 && !injectedBaseUrl && process.env.NODE_ENV === 'production') {
  throw new Error('[v2/api] 生产环境必须在 config 的 defineConstants 中配置 process.env.TARO_APP_API')
}
export const V2_BASE_URL = injectedBaseUrl || (IS_H5 ? '' : 'http://localhost:8092')
const INJECTED_CLIENT_VERSION = process.env.TARO_APP_CLIENT_VERSION

// ==================== 错误类型 ====================

export class V2ApiError extends Error {
  readonly code: string
  readonly number: number
  readonly httpStatus: number
  readonly retryable: boolean
  readonly traceId: string
  readonly details: Record<string, unknown>
  readonly envelope: boolean

  constructor(init: {
    code: string
    number: number
    httpStatus: number
    message: string
    traceId: string
    retryable: boolean
    details: Record<string, unknown>
    envelope: boolean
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
  }
}

/** 只有"访问令牌到期"这一种 401 该刷新后重放；会话已被服务端作废的两条要就地清干净。 */
export const SESSION_EXPIRED_CODE = 'AUTH_TOKEN_EXPIRED'
export const SESSION_DEAD_CODES: readonly string[] = ['AUTH_TOKEN_REVOKED', 'AUTH_REFRESH_REPLAY']
export type UnauthorizedAction = 'refresh' | 'clear' | 'surface'

/**
 * 401 分三类处置（与管理端 `apps/admin/src/v2/api/client.ts` 同一口径，两处必须一起改）。
 * 把 {@code AUTH_MFA_INVALID}（校验码填错，会话完好）也当成"令牌过期"去刷新重放，
 * 会让一次输错的 MFA 码顺手清掉整条 V2 会话；{@code ACCOUNT_DISABLED} 同理。
 */
export function classifyUnauthorized(error: Pick<V2ApiError, 'code' | 'envelope'>): UnauthorizedAction {
  if (!error.envelope) return 'refresh'
  if (error.code === SESSION_EXPIRED_CODE) return 'refresh'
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

// ==================== 类型守卫 ====================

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
  saveTokens(tokens: AuthTokens, reason?: 'refresh'): void
  clear(): void
  /** 可选：access 令牌的过期时刻（epoch ms）。提供后客户端可在临期时主动刷新（T2.12）。 */
  getAccessExpiresAt?(): number | null
}

export interface TransportRequest {
  url: string
  method: V2Method
  headers: Record<string, string>
  /** 请求体：JSON 走字符串；上传类走 ArrayBuffer（Taro H5 request 对非对象体原样交给 fetch）。 */
  body?: string | ArrayBuffer
  timeoutMs: number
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
  /** 设备身份：登录与刷新必须取到同一对 deviceId/指纹，默认走 Taro storage 持久化。 */
  device?: DeviceIdentity
  cacheTtlMs?: number
  timeoutMs?: number
  maxRetries?: number
  baseBackoffMs?: number
  sleep?: (ms: number) => Promise<void>
  idGenerator?: () => string
  onUnauthorized?: (error: V2ApiError | NetworkError) => void
  onClientUpgrade?: (error: ClientUpgradeRequiredError) => void
  onWriteFrozen?: (error: V2ApiError) => void
  /**
   * 死会话原地恢复钩子（登录优化批次）：refresh 判死或服务端吊销（REVOKED/REPLAY）
   * 时、清会话踢回登录页**之前**回调一次；返回 true 表示已在服务端重建会话并落了新
   * 令牌（weapp 由 app.ts 注册无感重登），client 随即原地重放原请求（幂等键不变）。
   * 返回 false/抛错 → 落回既有 clear + unauthorizedHandler 行为。H5 不注册即维持原状。
   */
  onDeadSessionRecovery?: () => Promise<boolean>
  /**
   * API 失败统一上报钩子（V120 客户端错误监控）：一个请求最终失败（网络中断或 5xx）时回调一次。
   * 只报"不是客户端裁决"的失败（NetworkError 或 httpStatus>=500），4xx 业务错误不报；
   * 刷新路径与上报端点自身不回调（避免报错的报错）。由 error-reporter 订阅。
   */
  onRequestError?: (error: V2ApiError | NetworkError, context: { method: V2Method; requestPath: string }) => void
}

export interface RequestOptions {
  /** 检查发起者仍拥有编辑会话。每一次 transport（含续期后的重放）发送前执行。 */
  assertCurrent?: () => void
  idempotencyKey?: string
  skipCache?: boolean
  skipRetry?: boolean
  anonymous?: boolean
  /** 上传类请求单独放宽超时（MP-004 同源规则）。 */
  longRunning?: boolean
  headers?: Record<string, string>
}

export type QueryParams = Record<string, string | number | boolean | null | undefined>

export interface CursorPager<T> {
  next(): Promise<CursorPage<T> | null>
  readonly collected: T[]
  readonly exhausted: boolean
  collect(maxPages?: number): Promise<T[]>
}

export interface V2Client {
  readonly options: Required<Pick<V2ClientOptions, 'baseUrl' | 'clientVersion' | 'cacheTtlMs' | 'timeoutMs' | 'maxRetries' | 'baseBackoffMs'>>
  request<T>(method: V2Method, path: string, options?: RequestOptions, query?: QueryParams, body?: unknown): Promise<T>
  get<T>(path: string, query?: QueryParams, options?: RequestOptions): Promise<T>
  post<T>(path: string, body?: unknown, options?: RequestOptions, query?: QueryParams): Promise<T>
  /** POST 原始字节（上传）：不 JSON 序列化，Content-Type 由 options.headers 指定，仍复用鉴权/刷新/幂等管线。 */
  postBytes<T>(path: string, bytes: ArrayBuffer, options?: RequestOptions, query?: QueryParams): Promise<T>
  put<T>(path: string, body?: unknown, options?: RequestOptions, query?: QueryParams): Promise<T>
  patch<T>(path: string, body?: unknown, options?: RequestOptions, query?: QueryParams): Promise<T>
  del<T>(path: string, options?: RequestOptions, query?: QueryParams): Promise<T>
  page<T>(path: string, query?: QueryParams, options?: RequestOptions): Promise<CursorPage<T>>
  nextPage<T>(path: string, current: CursorPage<T>, query?: QueryParams): Promise<CursorPage<T> | null>
  pager<T>(path: string, query?: QueryParams, options?: RequestOptions): CursorPager<T>
  collectPages<T>(path: string, query?: QueryParams, maxPages?: number): Promise<T[]>
  currentIdempotencyKey(): string | undefined
  clearCache(scope?: string): void
  cacheScope(): string
  /** 应用入口注册全局回调：会话死亡统一送回登录页，强更/写冻结集中提示。 */
  onUnauthorized(handler: (error: V2ApiError | NetworkError) => void): void
  onClientUpgrade(handler: (error: ClientUpgradeRequiredError) => void): void
  onWriteFrozen(handler: (error: V2ApiError) => void): void
  /** 应用入口注册 API 失败统一上报（V120）。 */
  onRequestError(handler: (error: V2ApiError | NetworkError, context: { method: V2Method; requestPath: string }) => void): void
  /** 死会话原地恢复注册（登录优化批次）：成功重建会话返回 true，client 原地重放原请求。 */
  onDeadSessionRecovery(handler: () => Promise<boolean>): void
}

export function fingerprint(token: string | null): string {
  if (!token) return 'anon'
  let hash = 0x811c9dc5
  for (let index = 0; index < token.length; index += 1) {
    hash ^= token.charCodeAt(index)
    hash = Math.imul(hash, 0x01000193) >>> 0
  }
  return hash.toString(36)
}

/** 从 access token 的 JWT 载荷取服务端签发的租户声明，只用于缓存隔离，绝不上送。 */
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
  const padding = padded.endsWith('==') ? 2 : padded.endsWith('=') ? 1 : 0
  const trimmed = padding === 0 ? bytes : bytes.slice(0, Math.max(0, bytes.length - padding))
  let binary = ''
  for (const byte of trimmed) binary += String.fromCharCode(byte)
  if (typeof TextDecoder !== 'undefined') {
    const view = new Uint8Array(binary.length)
    for (let index = 0; index < binary.length; index += 1) view[index] = binary.charCodeAt(index) & 0xff
    return new TextDecoder('utf-8').decode(view)
  }
  return binary
}

const IDEMPOTENCY_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-'

export function generateIdempotencyKey(random?: () => number): string {
  const length = 32
  const bytes = new Uint8Array(length)
  const cryptoObject = (globalThis as { crypto?: { getRandomValues?: (buffer: Uint8Array) => Uint8Array } }).crypto
  if (cryptoObject && typeof cryptoObject.getRandomValues === 'function') {
    cryptoObject.getRandomValues(bytes)
  } else {
    const generator = random ?? Math.random
    const seed = Date.now()
    for (let index = 0; index < length; index += 1) {
      bytes[index] = (Math.floor(generator() * 256) ^ ((seed >> (index % 8)) & 0xff) ^ ((index * 31) & 0xff)) & 0xff
    }
  }
  let value = ''
  for (let index = 0; index < length; index += 1) value += IDEMPOTENCY_ALPHABET[bytes[index] % IDEMPOTENCY_ALPHABET.length]
  return value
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

/** 规则 4 的客户端侧兜底：请求面出现 schoolId 直接失败。 */
// 租户禁用字段的唯一来源是契约常量（含 school_id/targetSchoolId 等变体），
// 不再客户端手抄只拦 schoolid 的弱化版。
const FORBIDDEN_TENANT_KEYS: readonly string[] = FORBIDDEN_TENANT_FIELDS.map((field) => field.toLowerCase())
// V2 只支持游标分页（cursor/limit）：契约禁用的页码分页字段出现在请求面里同样直接失败，
// 与管理端 client 双拦口径对齐。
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

// ==================== 令牌存储（Taro storage / 内存） ====================

const ACCESS_KEY = 'v2_access_token'
const REFRESH_KEY = 'v2_refresh_token'
const EXPIRY_KEY = 'v2_token_expires_at'

/**
 * 当前访问令牌（WS 握手子协议用）：与 apiClient 同源（Taro storage 同一键），
 * 只读不刷新——刷新仍由请求链的 401 单飞负责。
 */
export function currentAccessToken(): string | null {
  const value = Taro.getStorageSync(ACCESS_KEY)
  return typeof value === 'string' && value.length > 0 ? value : null
}

// ==================== 令牌生命周期（R-15 第三刀） ====================
// 只在**既有 token storage 封装**内部发事件（登录 saveTokens / 401 单飞刷新 saveTokens /
// 登出或会话死亡 clear），订阅方（如 session store）只据此同步内存态；
// token 本身仍只写 v2_access_token / v2_refresh_token，不新增第二套存储。

export type TokensLifecycleEvent = 'saved' | 'cleared'
type TokensLifecycleListener = (event: TokensLifecycleEvent) => void
const tokensLifecycleListeners = new Set<TokensLifecycleListener>()

/** 订阅 token 生命周期事件；返回取消订阅函数。监听器抛错不影响 token 写入。 */
export function onTokensLifecycle(listener: TokensLifecycleListener): () => void {
  tokensLifecycleListeners.add(listener)
  return () => {
    tokensLifecycleListeners.delete(listener)
  }
}

function emitTokensLifecycle(event: TokensLifecycleEvent): void {
  for (const listener of tokensLifecycleListeners) {
    try {
      listener(event)
    } catch {
      // 生命周期监听器失败不阻塞认证主流程
    }
  }
}

let identityGeneration = 0
export function currentIdentityGeneration(): number { return identityGeneration }

export function createTaroTokenStore(): TokenStore {
  return {
    getAccessToken() {
      const value = Taro.getStorageSync(ACCESS_KEY)
      return typeof value === 'string' && value.length > 0 ? value : null
    },
    getRefreshToken() {
      const value = Taro.getStorageSync(REFRESH_KEY)
      return typeof value === 'string' && value.length > 0 ? value : null
    },
    saveTokens(tokens: AuthTokens, reason?: 'refresh') {
      if (reason !== 'refresh') identityGeneration++
      Taro.setStorageSync(ACCESS_KEY, tokens.accessToken)
      Taro.setStorageSync(REFRESH_KEY, tokens.refreshToken)
      // 记录过期时刻供临期主动刷新（T2.12）；服务端没给有效期就不写（无提前刷新，401 兜底仍在）
      if (typeof tokens.expiresInSeconds === 'number' && tokens.expiresInSeconds > 0) {
        Taro.setStorageSync(EXPIRY_KEY, Date.now() + tokens.expiresInSeconds * 1000)
      } else {
        Taro.removeStorageSync(EXPIRY_KEY)
      }
      emitTokensLifecycle('saved')
    },
    getAccessExpiresAt() {
      const value = Taro.getStorageSync(EXPIRY_KEY)
      return typeof value === 'number' && Number.isFinite(value) && value > 0 ? value : null
    },
    clear() {
      identityGeneration++
      Taro.removeStorageSync(ACCESS_KEY)
      Taro.removeStorageSync(REFRESH_KEY)
      Taro.removeStorageSync(EXPIRY_KEY)
      emitTokensLifecycle('cleared')
    },
  }
}

export function createMemoryTokenStore(initial?: { access?: string | null; refresh?: string | null }): TokenStore {
  const store: { access: string | null; refresh: string | null; expiresAt: number | null } = {
    access: initial?.access ?? null,
    refresh: initial?.refresh ?? null,
    expiresAt: null,
  }
  return {
    getAccessToken: () => store.access,
    getRefreshToken: () => store.refresh,
    saveTokens(tokens: AuthTokens) {
      store.access = tokens.accessToken
      store.refresh = tokens.refreshToken
      store.expiresAt = typeof tokens.expiresInSeconds === 'number' && tokens.expiresInSeconds > 0
        ? Date.now() + tokens.expiresInSeconds * 1000
        : null
      emitTokensLifecycle('saved')
    },
    getAccessExpiresAt: () => store.expiresAt,
    clear() {
      store.access = null
      store.refresh = null
      store.expiresAt = null
      emitTokensLifecycle('cleared')
    },
  }
}

// ==================== 默认传输：Taro.request ====================

interface TaroRequestResult {
  statusCode: number
  data: unknown
  header?: Record<string, unknown>
  headers?: Record<string, unknown>
}

async function taroTransport(request: TransportRequest): Promise<TransportResponse> {
  try {
    const result = (await Taro.request({
      url: request.url,
      method: request.method as 'GET' | 'POST' | 'PUT' | 'DELETE' | 'PATCH',
      header: request.headers,
      data: request.body,
      timeout: request.timeoutMs,
      dataType: 'other',
      responseType: 'text',
    } as Parameters<typeof Taro.request>[0])) as TaroRequestResult
    const rawHeaders = result.header ?? result.headers ?? {}
    const headers: Record<string, string> = {}
    for (const [key, value] of Object.entries(rawHeaders)) headers[key.toLowerCase()] = String(value)
    const body = typeof result.data === 'string' ? result.data : result.data === undefined ? '' : JSON.stringify(result.data)
    return { status: result.statusCode, body, headers }
  } catch (cause) {
    throw new NetworkError('网络中断或请求超时', cause)
  }
}

// ==================== 客户端主体 ====================

/**
 * 游标翻页器：首页带缓存，后续页强制 skipCache，避免用同一快照反复前进。
 * 调用方可在 options 里声明 `skipCache: true` 让首页也回源（下拉刷新等按需刷新用）。
 */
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
    // 后续页必须 skipCache（同一快照反复前进会翻错页）。但这里此前写成无条件
    // `skipCache: this.started`，把调用方在 options 里显式声明的 skipCache 一并覆盖掉——
    // 于是「下拉刷新」这种按需回源在首页仍会命中 5 秒读缓存，用户看到"刷新了但列表没变"
    // （论坛 P2-8）。显式声明优先，与 request(options) 的语义保持一致。
    const skipCache = this.started || this.options?.skipCache === true
    const envelope = await this.client.request<unknown>('GET', this.path, { ...this.options, skipCache }, withCursor(this.query, this.started ? this.cursor : undefined))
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

export function createV2Client(options: V2ClientOptions = {}): V2Client {
  const resolved = {
    baseUrl: options.baseUrl ?? V2_BASE_URL,
    clientVersion: options.clientVersion ?? INJECTED_CLIENT_VERSION ?? '2.0.0',
    cacheTtlMs: options.cacheTtlMs ?? DEFAULT_CACHE_TTL_MS,
    timeoutMs: options.timeoutMs ?? DEFAULT_TIMEOUT_MS,
    maxRetries: options.maxRetries ?? DEFAULT_MAX_RETRIES,
    baseBackoffMs: options.baseBackoffMs ?? DEFAULT_BASE_BACKOFF_MS,
  }
  const tokens = options.tokens ?? createTaroTokenStore()
  const device = options.device ?? defaultDeviceIdentity()
  const transport = options.transport ?? taroTransport
  const sleep = options.sleep ?? ((ms: number) => new Promise<void>((resolve) => { setTimeout(resolve, ms) }))
  const idGenerator = options.idGenerator ?? (() => generateIdempotencyKey())
  const cache = new LruCache<string, { data: unknown; timestamp: number }>()
  const scopeKeys = new Map<string, Set<string>>()
  const pending = new Map<string, Promise<unknown>>()
  let refreshInFlight: Promise<RefreshOutcome> | null = null
  let lastIdempotencyKey: string | undefined
  // 全局回调槽：默认客户端在应用入口（app.ts）注册，页面不再各自处理 401 死胡同/强更。
  let unauthorizedHandler = options.onUnauthorized
  let clientUpgradeHandler = options.onClientUpgrade
  let writeFrozenHandler = options.onWriteFrozen
  let requestErrorHandler = options.onRequestError
  let deadSessionRecoveryHandler = options.onDeadSessionRecovery ?? null

  function remember(scope: string, key: string): void {
    let set = scopeKeys.get(scope)
    if (!set) {
      set = new Set<string>()
      scopeKeys.set(scope, set)
    }
    set.add(key)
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

  function headersFor(access: string | null, spec: { anonymous?: boolean; idempotencyKey?: string; extra?: Record<string, string>; json: boolean }): Record<string, string> {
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

  function toError(status: number, rawBody: string): V2ApiError {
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
      return new V2ApiError({
        code: parsed.code,
        number: parsed.number,
        httpStatus: parsed.httpStatus,
        message: parsed.message,
        traceId: parsed.traceId,
        retryable: parsed.retryable,
        details: isRecord(parsed.details) ? parsed.details : {},
        envelope: true,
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
    })
  }

  async function rawCall(spec: {
    method: V2Method
    path: string
    query?: QueryParams
    body?: unknown
    /** 二进制体（上传）：优先于 body，且不参与 JSON 序列化 / 不自动补 JSON Content-Type。 */
    binaryBody?: ArrayBuffer
    access: string | null
    anonymous?: boolean
    idempotencyKey?: string
    extra?: Record<string, string>
    timeoutMs: number
  }): Promise<{ status: number; json: unknown | undefined; error?: V2ApiError; raw: string }> {
    const hasBinary = spec.binaryBody !== undefined
    const hasBody = spec.binaryBody !== undefined || (spec.body !== undefined && spec.body !== null)
    const response = await transport({
      url: `${resolvePath(spec.path)}${buildQuery(spec.query)}`,
      method: spec.method,
      headers: headersFor(spec.access, { anonymous: spec.anonymous, idempotencyKey: spec.idempotencyKey, extra: spec.extra, json: hasBody && !hasBinary }),
      body: hasBinary ? spec.binaryBody : hasBody ? JSON.stringify(spec.body) : undefined,
      timeoutMs: spec.timeoutMs,
    })
    if (response.status >= 400) {
      return { status: response.status, json: undefined, error: toError(response.status, response.body), raw: response.body }
    }
    const trimmed = response.body.trim()
    if (trimmed === '') return { status: response.status, json: undefined, raw: response.body }
    try {
      return { status: response.status, json: JSON.parse(trimmed) as unknown, raw: response.body }
    } catch (cause) {
      throw new NetworkError(`响应不是合法 JSON（${spec.method} ${spec.path}）`, cause)
    }
  }

  /** 单飞刷新：并发 401 只真正刷新一次。
   *  跨标签单飞（仅 H5，协调逻辑见 refresh-lease.ts）：双标签同时刷新会触发服务端轮换
   *  吊销整条会话族——用租约让同一时刻只有一个标签真正刷新，其余复用其写入的新令牌。
   *
   *  2026-10-13（P2-2）：返回值区分「会话已死」与「这一轮没刷成」。原先两者都返回 null，
   *  调用方只能一律走登出——于是"另一个标签挂了 → 这个标签被踢"（等 5s 就放弃，而租约
   *  TTL 是 10s，持有者往往还活着）。现在只有服务端/存储明确判定会话死亡才返回 dead。 */
  function refreshOnce(): Promise<RefreshOutcome> {
    if (refreshInFlight) return refreshInFlight
    refreshInFlight = (async () => {
      if (process.env.TARO_ENV === 'h5') return refreshAcrossTabs()
      return doRefresh(null)
    })().finally(() => {
      refreshInFlight = null
    })
    return refreshInFlight
  }

  /** H5 跨标签编排：抢租约 → 自己刷；抢不到 → 等结局，租约空出就接手重试。 */
  async function refreshAcrossTabs(): Promise<RefreshOutcome> {
    for (let attempt = 0; attempt < MAX_REFRESH_LEASE_ATTEMPTS; attempt += 1) {
      const prevAccess = tokens.getAccessToken()
      if (await acquireRefreshLease()) {
        const stopHeartbeat = startRefreshLeaseHeartbeat()
        try {
          return await doRefresh(prevAccess)
        } finally {
          stopHeartbeat()
          releaseRefreshLease()
        }
      }
      const outcome = await waitForCrossTabRefresh({ getAccessToken: () => tokens.getAccessToken() }, prevAccess)
      if (outcome.kind === 'rotated') return { kind: 'ok', accessToken: outcome.accessToken }
      if (outcome.kind === 'cleared') return { kind: 'dead' }
      if (outcome.kind === 'unavailable') return { kind: 'unavailable' }
      // lease-freed：持有者释放/过期了，下一轮抢过来自己刷
    }
    // 连续几轮都被别的标签抢走：这一轮刷不成，但**不是**会话已死——不清会话、不登出。
    return { kind: 'unavailable' }
  }

  /** 真正执行一次刷新请求。prevAccess 用于失败分支的跨标签防误清：若令牌已被
   *  持租约的标签换新，这里不再 clear（否则会清掉别人刚写进来的新会话）。 */
  async function doRefresh(_prevAccess: string | null): Promise<RefreshOutcome> {
    const refreshToken = tokens.getRefreshToken()
    if (!refreshToken) {
      tokens.clear()
      return { kind: 'dead' }
    }
    try {
      const result = await rawCall({
        method: 'POST',
        path: REFRESH_PATH,
        // 刷新必须带上与签发时同一对设备标识：服务端 sameDevice 不匹配就撤销整条会话族。
        body: { refreshToken, deviceId: device.deviceId(), deviceFingerprint: device.deviceFingerprint() },
        access: null,
        anonymous: true,
        idempotencyKey: idGenerator(),
        timeoutMs: resolved.timeoutMs,
      })
      if (tokens.getRefreshToken() !== refreshToken) {
        const current = tokens.getAccessToken()
        return current ? { kind: 'ok', accessToken: current } : { kind: 'dead' }
      }
      // 只有服务端明确判定会话已死才清令牌。429/5xx、裸 401、其它 401 信封都只表示
      // “这一轮没刷成”，保留原会话并把真实错误上抛。
      if (result.error) {
        if (result.status === 401 && classifyUnauthorized(result.error) === 'clear') {
          tokens.clear()
          return { kind: 'dead' }
        }
        throw result.error
      }
      const json = result.json
      // 2xx 但令牌形状不符是契约违约，不能据此推断会话已死。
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
      tokens.saveTokens(rotated, 'refresh')
      return { kind: 'ok', accessToken: rotated.accessToken }
    } catch (cause) {
      // 走到这里只剩传输层失败（弱网/超时/响应不是 JSON）：这是"这一次没刷成"，
      // 不是"会话已死"。保留令牌把 NetworkError 浮出让用户重试；清会话只发生在
      // 服务端明确裁决的分支（上方 401 分类）；令牌形状校验失败也只上抛，否则地铁里
      // 一次刷新超时就会把用户静默登出。
      if (cause instanceof NetworkError || cause instanceof V2ApiError) throw cause
      throw new NetworkError('刷新请求失败', cause)
    }
  }

  /** 临期主动刷新（T2.12）：距过期不足窗口且持有 refresh token 时，请求前先单飞换新。
   *  尽力而为——刷新失败（含弱网）静默放过，不打断本次请求；401 单飞兜底仍在。 */
  async function refreshIfExpiringSoon(): Promise<void> {
    const expiresAt = tokens.getAccessExpiresAt?.() ?? null
    if (expiresAt === null || Date.now() < expiresAt - PROACTIVE_REFRESH_WINDOW_MS) return
    if (!tokens.getRefreshToken()) return
    await refreshOnce().catch(() => undefined)
  }

  /** 死会话原地恢复（登录优化批次）：回调 app 注册的无感重登；返回 true 表示
   *  已重建会话并落了新 access 令牌，调用方据此原地重放原请求。handler 抛错按 false 处理。 */
  async function recoverDeadSession(): Promise<boolean> {
    if (!deadSessionRecoveryHandler) return false
    try {
      const recovered = await deadSessionRecoveryHandler()
      // 两次 getAccessToken() 是两次独立调用，TS 不会把第一次的窄化带到第二次；先取一次再判。
      const access = tokens.getAccessToken()
      return recovered === true && typeof access === 'string' && access.length > 0
    } catch {
      return false
    }
  }

  function backoff(attempt: number): number {
    const capped = Math.min(resolved.baseBackoffMs * 2 ** attempt, MAX_BACKOFF_MS)
    return Math.round(capped / 2 + Math.random() * (capped / 2))
  }

  async function execute<T>(spec: {
    method: V2Method
    path: string
    query?: QueryParams
    body?: unknown
    binaryBody?: ArrayBuffer
    options?: RequestOptions
  }): Promise<T> {
    // async 边界内校验，违约以 rejected Promise 呈现
    spec.options?.assertCurrent?.()
    assertNoTenantField(spec.query, spec.body)
    const isWrite = spec.method !== 'GET'
    const idempotencyKey = isWrite ? (spec.options?.idempotencyKey ?? idGenerator()) : undefined
    if (isWrite && idempotencyKey && !IDEMPOTENCY_KEY_PATTERN.test(idempotencyKey)) {
      throw new Error(`Idempotency-Key 必须匹配 [A-Za-z0-9_-]{8,64}，收到 "${idempotencyKey}"`)
    }
    if (isWrite) lastIdempotencyKey = idempotencyKey
    let initialAccess = spec.options?.anonymous ? null : tokens.getAccessToken()
    // T2.12 临期主动刷新：换新发生在 scope/缓存键计算之前，后续请求自然按新令牌取值
    if (initialAccess !== null) {
      await refreshIfExpiringSoon()
      initialAccess = tokens.getAccessToken() ?? initialAccess
    }
    const cacheable = spec.method === 'GET' && !spec.options?.skipCache && !CURRENT_ACCESS_PATH.test(spec.path)
    const currentScope = scope()
    const cacheKey = `${currentScope}|${spec.method}|${resolvePath(spec.path)}${buildQuery(spec.query)}`
    const ttl = NO_CACHE_FRAGMENTS.some((fragment) => spec.path.includes(fragment)) ? 0 : resolved.cacheTtlMs

    if (cacheable && ttl > 0) {
      const hit = cache.get(cacheKey)
      if (hit && Date.now() - hit.timestamp < ttl) return hit.data as T
    }
    if (cacheable) {
      const inflight = pending.get(cacheKey)
      if (inflight) return inflight as Promise<T>
    }

    const timeoutMs = spec.options?.longRunning ? UPLOAD_TIMEOUT_MS : resolved.timeoutMs

    // HTML 解析阶段预取的只读接口：首屏文案/设置值在 app 执行前已到达，避免等到 2.3s
    // 才发 GET。预取缺 token 或失败时不写缓存，正常请求兜底（含 401 刷新）。
    const prefetchKey = `${spec.path}${buildQuery(spec.query)}`
    const prefetched =
      spec.method === 'GET' && typeof window !== 'undefined'
        ? (window as unknown as Record<string, Record<string, Promise<unknown>> | undefined>).__feigeApiPrefetch?.[
            prefetchKey
          ]
        : undefined
    if (prefetched) {
      if (typeof window !== 'undefined') {
        window.setTimeout(() => {
          const map = (window as unknown as Record<string, Record<string, Promise<unknown> | undefined>>)
            .__feigeApiPrefetch
          if (map?.[prefetchKey] === prefetched) delete map[prefetchKey]
        }, 10_000)
      }
      try {
        const data = (await prefetched) as T | null
        // eslint-disable-next-line eqeqeq -- 同时排除 null/undefined，保留服务端合法 0/false
        if (data != null) {
          if (cacheable && ttl > 0) {
            cache.set(cacheKey, { data, timestamp: Date.now() })
            remember(currentScope, cacheKey)
          }
          return data
        }
      } catch {
        // 预取失败不阻断：继续走带重试/刷新的正常链路
      }
    }

    const run = async (): Promise<T> => {
      let refreshedOnce = false
      // 登录优化批次：本 run 是否已尝试过死会话原地恢复（只试一次，防止循环）
      let recoveredOnce = false
      let access = initialAccess
      const maxAttempts = resolved.maxRetries + 1
      let lastError: V2ApiError | NetworkError | undefined
      for (let attempt = 0; attempt < maxAttempts; attempt += 1) {
        spec.options?.assertCurrent?.()
        let response: { status: number; json: unknown | undefined; error?: V2ApiError; raw: string }
        try {
          response = await rawCall({
            method: spec.method,
            path: spec.path,
            query: spec.query,
            body: spec.body,
            binaryBody: spec.binaryBody,
            access,
            anonymous: spec.options?.anonymous,
            idempotencyKey,
            extra: spec.options?.headers,
            timeoutMs,
          })
        } catch (cause) {
          lastError = cause instanceof NetworkError ? cause : new NetworkError('请求失败', cause)
          if (spec.options?.skipRetry || attempt === maxAttempts - 1) throw lastError
          await sleep(backoff(attempt))
          continue
        }

        spec.options?.assertCurrent?.()
        if (response.status === 426) {
          const upgrade = new ClientUpgradeRequiredError(response.error ?? toError(426, response.raw))
          clientUpgradeHandler?.(upgrade)
          throw upgrade
        }

        if (response.status === 401) {
          const error = response.error ?? toError(401, response.raw)
          const action = classifyUnauthorized(error)
          if (action === 'surface') throw error
          if (action === 'clear' || spec.path === REFRESH_PATH || spec.options?.anonymous || refreshedOnce) {
            // 登录优化批次：死会话先试一次无感重登（weapp 由 app.ts 注册；H5 未注册恒 false）。
            // 成功（已落新令牌）→ 原地重放（幂等键不变），用户停留原地不丢上下文；
            // 失败 → 落回既有 clear + unauthorizedHandler（踢回登录页）。
            if (!recoveredOnce && spec.path !== REFRESH_PATH && !spec.options?.anonymous) {
              recoveredOnce = true
              const recovered = await recoverDeadSession()
              spec.options?.assertCurrent?.()
              if (recovered) {
                access = tokens.getAccessToken()
                attempt -= 1
                continue
              }
            }
            tokens.clear()
            unauthorizedHandler?.(error)
            throw error
          }
          const outcome = await refreshOnce()
          spec.options?.assertCurrent?.()
          // 拿不到新令牌时**先分清**是"会话已死"与"这一轮没刷成"：
          // 后者（跨标签等不到租约、持有者不产出）绝不能把用户踢回登录页——原实现
          // 一律走 unauthorizedHandler，导致"另一个标签卡住 → 这个标签被登出"（P2-2）。
          if (outcome.kind === 'dead') {
            if (!recoveredOnce && !spec.options?.anonymous) {
              recoveredOnce = true
              const recovered = await recoverDeadSession()
              spec.options?.assertCurrent?.()
              if (recovered) {
                access = tokens.getAccessToken()
                attempt -= 1
                continue
              }
            }
            tokens.clear()
            unauthorizedHandler?.(error)
            throw error
          }
          if (outcome.kind === 'unavailable') throw error
          refreshedOnce = true
          access = outcome.accessToken
          attempt -= 1 // 重放不占用退避次数，幂等键保持不变
          continue
        }

        if (response.error) {
          const error = response.error
          if (error.code === WRITE_FROZEN_CODE) writeFrozenHandler?.(error)
          lastError = error
          // 4xx（429 除外）是服务端对"这一条命令"作出的裁决：重发同一份请求体不会改变结论。
          // 骑手接单撞 409 OPTIMISTIC_LOCK_CONFLICT（服务端 envelope 里 retryable=true）时盲重试，
          // 会把一次服务端已拒绝的状态迁移在第三次上偷偷做成；带一次性 otpCode 的高危写更不能重放。
          // 429/5xx 才是"没处理，稍后再试"，那条幂等键保证重发不会二次提交。
          const verdict = error.httpStatus >= 400 && error.httpStatus < 500 && error.httpStatus !== 429
          const mayRetry = error.retryable && !verdict && !spec.options?.skipRetry && attempt < maxAttempts - 1
          if (!mayRetry) throw error
          await sleep(backoff(attempt))
          continue
        }

        const data = response.json as T
        if (isWrite) invalidateScope(currentScope)
        if (cacheable && ttl > 0) {
          cache.set(cacheKey, { data, timestamp: Date.now() })
          remember(currentScope, cacheKey)
        }
        return data
      }
      throw lastError ?? new NetworkError('请求未成功')
    }

    /**
   * V120 API 失败统一上报：只报"不是客户端裁决"的失败——网络中断（status 0）或 5xx。
   * 4xx（除 429）是服务端对这条命令的裁决，报上去只是噪音；刷新路径与上报端点自身不报
   * （否则弱网下会"报错的报错"递归）。回调抛错不影响原请求的失败传播。
   */
  function reportRequestFailure(spec: { method: V2Method; path: string; options?: RequestOptions }, error: unknown): void {
    try {
      if (!requestErrorHandler) return
      if (spec.path === REFRESH_PATH || spec.path === '/api/v2/client/errors') return
      if (spec.options?.anonymous) return
      const status = error instanceof NetworkError ? 0 : error instanceof V2ApiError ? error.httpStatus : -1
      if (status !== 0 && status < 500) return
      requestErrorHandler(error as V2ApiError | NetworkError, { method: spec.method, requestPath: spec.path })
    } catch {
      // 上报回调自身失败绝不影响业务请求的错误传播
    }
  }

  if (!cacheable) {
    return run().catch((error) => {
      reportRequestFailure(spec, error)
      throw error
    })
  }
  const promise = run()
    .catch((error) => {
      reportRequestFailure(spec, error)
      throw error
    })
    .finally(() => {
      pending.delete(cacheKey)
    })
  pending.set(cacheKey, promise)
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
    postBytes<T>(path: string, bytes: ArrayBuffer, options?: RequestOptions, query?: QueryParams) {
      return execute<T>({ method: 'POST', path, query, binaryBody: bytes, options })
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
      return client.request<unknown>('GET', path, options, { ...(query ?? {}) }).then((envelope) => normalizePage<T>(envelope))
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
    onUnauthorized(handler: (error: V2ApiError | NetworkError) => void) {
      unauthorizedHandler = handler
    },
    onClientUpgrade(handler: (error: ClientUpgradeRequiredError) => void) {
      clientUpgradeHandler = handler
    },
    onWriteFrozen(handler: (error: V2ApiError) => void) {
      writeFrozenHandler = handler
    },
    onRequestError(handler: (error: V2ApiError | NetworkError, context: { method: V2Method; requestPath: string }) => void) {
      requestErrorHandler = handler
    },
    /** 死会话原地恢复：weapp 由 app.ts 注册无感重登；H5 不注册即维持既有踢回登录页行为。 */
    onDeadSessionRecovery(handler: () => Promise<boolean>) {
      deadSessionRecoveryHandler = handler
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
    })
  }
  const nextCursor = value.nextCursor
  const unreadCount = value.unreadCount
  const total = value.total
  const page: CursorPage<T> = {
    items: value.items as T[],
    nextCursor: typeof nextCursor === 'string' ? nextCursor : null,
    hasMore: readBooleanField(value, 'hasMore') ?? false,
  }
  if (typeof unreadCount === 'number' && Number.isFinite(unreadCount) && unreadCount >= 0) {
    page.unreadCount = unreadCount
  }
  if (typeof total === 'number' && Number.isFinite(total) && total >= 0) {
    page.total = total
  }
  return page
}

/** 页面直接 import 的默认客户端；测试与特殊环境用 createV2Client 注入依赖。 */
export const apiClient = createV2Client()


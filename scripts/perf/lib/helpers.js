/**
 * 肥哥校园 — k6 性能基准测试公共库
 *
 * 职责:
 *   1. 环境变量解析 (BASE_URL / TEST_USER_TOKEN[S] / TEST_REFRESH_TOKEN[S] / PROFILE)
 *   2. 登录态注入 (Authorization: Bearer <accessToken>；支持 refresh token 换发)
 *   3. 统一请求封装 (业务码校验 / 429 限流单独计数 / 命名 tag 便于分组阈值)
 *   4. smoke / load / stress 三档 profile (stages 阶梯 + thresholds)
 *   5. 思考时间 / 随机数据 / [perf] 可清理数据前缀
 *
 * 端点契约依据 (2026-09 工作树):
 *   - server/feige-web .../controller/ContentController.java      (/v1/content/*)
 *   - server/feige-web .../controller/SecondhandController.java   (/v1/secondhand/*)
 *   - server/feige-web .../controller/PaymentController.java      (/v1/payment/create)
 *   - server/feige-web .../config/SecurityConfig.java             (匿名放行清单)
 *   - docs/admin-api.md                                           (第 4 节用户端接口快照)
 *
 * 认证方式: JWT Bearer。token 须在脚本外预先取得 (小程序开发者工具 /
 * refresh token 换发)，本库不实现完整登录 (手机号登录需 RSA 加密 + 短信验证码，
 * 微信登录需真实 code，均不适合压测脚本内完成)。
 *
 * 限流事实 (服务端 @RateLimit，key=user 除非另注):
 *   GET  /v1/content/home          60/60s   key=ip  ← 匿名压测的主要约束
 *   POST /v1/content/publish        3/300s   key=user
 *   POST /v1/comment/publish       10/60s    key=user
 *   POST /v1/content/{id}/like     30/60s    key=user
 *   POST /v1/secondhand            10/60s    key=user (发布商品)
 *   POST /v1/secondhand/{id}/want  20/60s    key=user
 *   POST /v1/secondhand/order       5/60s    key=user
 *   POST /v1/payment/create         5/60s    key=user
 *   GET  /v1/common/unread-count   30/60s    key=user
 *   GET  /v1/chat/list             30/60s    key=user (RELAXED)
 * 429 由 expectedStatuses 白名单排除在 http_req_failed 之外，单独落
 * perf_rate_limited 指标 —— 限流是服务的自我保护而非故障，但要可见、可控。
 */

import http from 'k6/http'
import { sleep } from 'k6'
import { Rate, Counter } from 'k6/metrics'

// ---------------------------------------------------------------------------
// 全局指标 (模块级 = k6 全局共享；所有场景脚本复用同一组指标名，便于聚合对比)
// ---------------------------------------------------------------------------

/** 服务端限流命中 (HTTP 429) — 有意排除在 http_req_failed 之外，单独观察 */
export const rateLimited = new Rate('perf_rate_limited')
/** 业务失败 (HTTP 2xx 但 body.code !== 200，或非白名单 4xx/5xx) */
export const businessError = new Rate('perf_business_error')
/** 因前置条件不满足而跳过的操作 (无 token / 无可用测试商品 / 单 token 无法自购) */
export const skippedOps = new Counter('perf_skipped_ops')
/** 二手下单的预期业务冲突 ("已被预订/已售出"，压测并发下的正常现象) */
export const orderContention = new Rate('perf_order_contention')
/** token 鉴权失败 (401) — 出现即应中止排查，阈值置 0 */
export const authFailure = new Counter('perf_auth_failures')

/**
 * 响应回调白名单: 2xx/3xx + 429 (限流) 不计入 http_req_failed。
 * 各场景在 import 本模块时即生效；secondhand-flow 追加 400/409 (下单竞争)。
 */
export function installResponseCallback(extraStatuses = []) {
  const allowed = [200, 201, 204, 301, 302, 304, 429].concat(extraStatuses)
  http.setResponseCallback(http.expectedStatuses(...allowed))
}

// ---------------------------------------------------------------------------
// 环境变量
// ---------------------------------------------------------------------------

function envList(name) {
  const raw = __ENV[name]
  if (!raw) return []
  return raw.split(',').map((s) => s.trim()).filter(Boolean)
}

/** 逗号分隔多账号 token；TEST_USER_TOKENS 优先于 TEST_USER_TOKEN */
function accessTokens() {
  const list = envList('TEST_USER_TOKENS')
  if (list.length > 0) return list
  return envList('TEST_USER_TOKEN')
}

function refreshTokens() {
  const list = envList('TEST_REFRESH_TOKENS')
  if (list.length > 0) return list
  return envList('TEST_REFRESH_TOKEN')
}

export const config = {
  baseUrl: (__ENV.BASE_URL || 'http://localhost:8082').replace(/\/+$/, ''),
  profile: __ENV.PROFILE || 'load',
  /** 可直接使用的 access token 列表 (压缩为空串的项剔除) */
  tokens: accessTokens(),
  /** refresh token 列表 — setup 阶段经公开端点 POST /v1/auth/refresh 换发 access token */
  refreshTokens: refreshTokens(),
  get hasAuth() {
    return this.tokens.length > 0
  },
}

/** [perf] 数据前缀 — 所有写操作数据必须携带，便于事后统一清理 */
export function perfTag() {
  return `[perf] ${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
}

/** 普通随机串 (无前缀语义，用于标题序号等) */
export function randomString(len = 6) {
  let s = ''
  const alphabet = 'abcdefghijklmnopqrstuvwxyz0123456789'
  for (let i = 0; i < len; i++) s += alphabet[Math.floor(Math.random() * alphabet.length)]
  return s
}

export function randomInt(min, max) {
  return Math.floor(Math.random() * (max - min + 1)) + min
}

export function randomOf(arr) {
  return arr[Math.floor(Math.random() * arr.length)]
}

/** 思考时间 (秒) — 模拟真实用户操作间隔，默认 1~3s */
export function thinkTime(min = 1, max = 3) {
  sleep(min + Math.random() * (max - min))
}

// ---------------------------------------------------------------------------
// 认证
// ---------------------------------------------------------------------------

/**
 * 组装最终 access token 列表 (在 setup() 中调用):
 *   1. TEST_USER_TOKENS 直接可用
 *   2. 否则尝试 TEST_REFRESH_TOKENS → POST /v1/auth/refresh (PublicApi) 换发
 * 返回 { tokens, source }；source ∈ 'access' | 'refresh' | 'none'
 */
export function resolveTokens() {
  if (config.tokens.length > 0) {
    return { tokens: config.tokens, source: 'access' }
  }
  const rts = config.refreshTokens
  if (rts.length === 0) {
    return { tokens: [], source: 'none' }
  }
  const tokens = []
  for (const rt of rts) {
    const res = http.post(
      `${config.baseUrl}/v1/auth/refresh`,
      JSON.stringify({ refreshToken: rt }),
      { headers: { 'Content-Type': 'application/json' }, tags: { name: 'auth_refresh' } }
    )
    const body = safeJson(res)
    if (res.status === 200 && body && body.code === 200 && body.data && body.data.accessToken) {
      tokens.push(body.data.accessToken)
    } else {
      console.error(`[perf] refresh token 换发失败: status=${res.status} body=${JSON.stringify(body).slice(0, 200)}`)
    }
  }
  return { tokens, source: tokens.length > 0 ? 'refresh' : 'none' }
}

/**
 * 按 VU 轮转取 token — 多账号分摊服务端 user 维度限流桶。
 * k6 每个 VU 独立 JS 运行时，__VU 稳定可用。
 */
export function pickToken(tokens) {
  if (!tokens || tokens.length === 0) return null
  return tokens[(__VU - 1) % tokens.length]
}

// ---------------------------------------------------------------------------
// 请求封装
// ---------------------------------------------------------------------------

export function safeJson(res) {
  try {
    return res.json()
  } catch (e) {
    return null
  }
}

function authHeaders(token) {
  const headers = { 'Content-Type': 'application/json' }
  if (token) headers.Authorization = `Bearer ${token}`
  return headers
}

/**
 * GET 请求。name 作为请求级 tag (用于分组阈值，如 http_req_duration{name:home_p1})。
 * 返回原始 k6 Response；业务校验用 checkBusiness()。
 */
export function apiGet(path, { token = null, name = null, params = null } = {}) {
  let url = `${config.baseUrl}${path}`
  if (params) {
    const qs = Object.entries(params)
      .filter(([, v]) => v !== undefined && v !== null && v !== '')
      .map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(v)}`)
      .join('&')
    if (qs) url += (url.includes('?') ? '&' : '?') + qs
  }
  return http.get(url, { headers: authHeaders(token), tags: { name: name || path, scope: 'business' } })
}

/** POST JSON 请求 */
export function apiPost(path, body = null, { token = null, name = null } = {}) {
  return http.post(
    `${config.baseUrl}${path}`,
    body === null ? null : JSON.stringify(body),
    { headers: authHeaders(token), tags: { name: name || path, scope: 'business' } }
  )
}

/**
 * 统一业务校验 + 指标归类。返回 true 表示"请求成功"(HTTP OK 且 body.code===200)。
 * - 429 → perf_rate_limited，不算失败
 * - 401 → perf_auth_failures 计数 (token 过期/伪造，应人工介入)
 * - 其余非预期状态或 code!==200 → perf_business_error
 */
export function checkBusiness(res, { name = '', expectHttp = null, onBusinessError = null } = {}) {
  const okStatus = expectHttp ? expectHttp.includes(res.status) : res.status >= 200 && res.status < 300
  if (res.status === 429) {
    rateLimited.add(true)
    return false
  }
  if (res.status === 401) {
    authFailure.add(1)
    businessError.add(true)
    console.error(`[perf] 401 @ ${name || 'unknown'} — token 失效，请重新获取 TEST_USER_TOKENS`)
    return false
  }
  const body = safeJson(res)
  const bizOk = body && body.code === 200
  if (!okStatus || !bizOk) {
    businessError.add(true)
    if (onBusinessError) onBusinessError(res, body)
    return false
  }
  rateLimited.add(false)
  businessError.add(false)
  return true
}

// ---------------------------------------------------------------------------
// profile: smoke / load / stress 三档
// ---------------------------------------------------------------------------

/**
 * 阈值约定 (基线，压测目标以 README 执行矩阵为准):
 *   读路径  p95 < 800ms   错误率 < 1%   (smoke/load)；stress 放宽到 p95 < 2000ms / 错误率 < 5% 以观察拐点
 *   写路径  p95 < 1500ms  错误率 < 1%   (smoke/load)；stress 放宽到 p95 < 3000ms / 错误率 < 5%
 *   401 恒为 0 (token 问题属环境故障，不应出现在任何档位)
 *
 * kind: 'read' | 'write'
 * extraThresholds: 场景级补充 (如分组阈值、rate_limited 上限)
 */
export function thresholdsFor(kind, extraThresholds = {}) {
  const isRead = kind === 'read'
  const limit = isRead ? 800 : 1500
  const stressLimit = isRead ? 2000 : 3000
  const base =
    config.profile === 'stress'
      ? {
          'http_req_duration{scope:business}': [`p(95)<${stressLimit}`],
          'http_req_failed{scope:business}': ['rate<0.05'],
          'perf_business_error': ['rate<0.05'],
          'perf_auth_failures': ['count==0'],
        }
      : {
          'http_req_duration{scope:business}': [`p(95)<${limit}`],
          'http_req_failed{scope:business}': ['rate<0.01'],
          'perf_business_error': ['rate<0.01'],
          'perf_auth_failures': ['count==0'],
        }
  return Object.assign(base, extraThresholds)
}

/**
 * 组装 options。所有业务请求必须带 tag `scope:business` (apiGet/apiPost 自动附加)，
 * 连接建立等基础设施耗时不会污染业务阈值。
 *
 * profiles: { smoke: {stages}, load: {stages}, stress: {stages} } — 每档必须给 stages
 */
export function buildOptions({ kind, suite, profiles, extraThresholds = {} }) {
  const profile = config.profile
  const conf = profiles[profile]
  if (!conf) {
    throw new Error(`[perf] 未知 PROFILE "${profile}"，可选: ${Object.keys(profiles).join(' / ')}`)
  }
  return {
    scenarios: {
      default: {
        executor: 'ramping-vus',
        startVUs: 0,
        stages: conf.stages,
        gracefulRampDown: '20s',
        gracefulStop: '20s',
        tags: { suite },
      },
    },
    thresholds: thresholdsFor(kind, extraThresholds),
    tags: { suite },
  }
}

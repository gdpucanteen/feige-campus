/**
 * V2 会话令牌的存放事实：accessToken 只落 sessionStorage（关标签即失效），
 * refreshToken 落 localStorage。
 *
 * 单独成模块的理由不是"整洁"：路由守卫要知道"有没有 V2 会话"，但它不该因此把整个
 * HTTP 客户端（重试、刷新排队、幂等键）拉进首屏 chunk。密钥名只有这一处，
 * 客户端与守卫都从这里读，避免两边各写一份字符串再悄悄分叉。
 */
import type { AuthTokens, TokenStore } from './client'

/** V2 会话页（登录/账号/会话管理）的路由路径；守卫、Layout 与路由表共用这一个字面量。 */
export const V2_SESSION_PATH = '/v2/session'

export const V2_ACCESS_STORAGE_KEY = 'v2_access_token'
export const V2_REFRESH_STORAGE_KEY = 'v2_refresh_token'

function webStorage(name: 'sessionStorage' | 'localStorage'): Storage | null {
  try {
    const value = (globalThis as Record<string, unknown>)[name]
    return isStorage(value) ? value : null
  } catch {
    return null
  }
}

function isStorage(value: unknown): value is Storage {
  return typeof value === 'object' && value !== null && typeof (value as Storage).getItem === 'function'
}

/** Stable across a token refresh, distinct across actor, school, device or permission changes. */
export function verificationSession(): string {
  return stableTokenSession(webStorage('sessionStorage')?.getItem(V2_ACCESS_STORAGE_KEY))
}

export function stableTokenSession(token: string | null | undefined): string {
  if (!token) return ''
  try {
    const encoded = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')
    const claims = JSON.parse(atob(encoded))
    return JSON.stringify([claims.sub, claims.tnl ?? claims.tenantId, claims.sid, claims.tnv ?? claims.tenantVersion, claims.pv, claims.role, claims.dev])
  } catch { return token }
}

/** accessToken 只落 sessionStorage（关闭标签即失效），refreshToken 落 localStorage。 */
export function createSessionTokenStore(tab = webStorage('sessionStorage'), shared = webStorage('localStorage')): TokenStore {
  function boundRefresh(): string | null {
    const raw = shared?.getItem(V2_REFRESH_STORAGE_KEY)
    if (!raw) return null
    let record
    try { record = JSON.parse(raw) } catch { throw new Error('Refresh session requires sign-in') }
    const owner = stableTokenSession(tab?.getItem(V2_ACCESS_STORAGE_KEY))
    if (!record || !owner || record.owner !== owner || typeof record.token !== 'string' || !record.token) {
      throw new Error('Refresh session changed')
    }
    return record.token
  }
  return {
    getAccessToken() {
      return tab?.getItem(V2_ACCESS_STORAGE_KEY) ?? null
    },
    getRefreshToken() {
      return boundRefresh()
    },
    saveTokens(tokens: AuthTokens) {
      tab?.setItem(V2_ACCESS_STORAGE_KEY, tokens.accessToken)
      shared?.setItem(V2_REFRESH_STORAGE_KEY, JSON.stringify({ owner: stableTokenSession(tokens.accessToken), token: tokens.refreshToken }))
    },
    clear() {
      try {
        if (boundRefresh()) shared?.removeItem(V2_REFRESH_STORAGE_KEY)
      } catch { /* 其他标签拥有共享记录，当前标签只退出自己的会话。 */ }
      tab?.removeItem(V2_ACCESS_STORAGE_KEY)
    },
  }
}

/**
 * 路由守卫用的 V2 会话探针：只看 accessToken 在不在，不解析有效期。
 * 过期不当这里是问题——401 会走刷新链，刷新也失败时页面自己落回未登录态并清令牌。
 */
export function hasV2SessionToken(): boolean {
  const value = webStorage('sessionStorage')?.getItem(V2_ACCESS_STORAGE_KEY)
  return value !== undefined && value !== null && value !== ''
}

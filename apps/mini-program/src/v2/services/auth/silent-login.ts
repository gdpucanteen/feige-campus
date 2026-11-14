/**
 * 微信无感登录唯一实现。
 *
 * 此前 V56 的无感登录只活在 auth 页 onMounted：冷启动匿名落在 feed，撞 401 才触发；
 * 会话死亡会把用户 reLaunch 出当前上下文；且 settings/security 登出后没人设抑制标志，
 * auth 页 onMounted 会把用户自动签回（行为缺陷，本批次修复）。
 *
 * 收口为共享服务后，三个触发点共用同一实现与单飞窗口：
 *  - app 启动预登录（app.ts）：老客冷启动即有会话；
 *  - 会话死亡原地恢复（client.ts handler）：死会话先试一次无感重登，成功原地重放；
 *  - auth 页 onMounted：被踢到登录页时仍静默尝试直登。
 */
import Taro from '@tarojs/taro'
import { createTaroTokenStore, V2ApiError, type AuthTokens } from '../api/client'
import { wechatSession } from '../api/identity'
import { useSessionStore } from '../../stores/session'

export type SilentLoginOutcome =
  | 'logged-in'
  | 'need-phone'
  | 'failed'
  | 'suppressed'
  | 'unsupported'
  | 'already'

export type SilentLoginResult = { outcome: SilentLoginOutcome; error?: unknown }

let suppressAutoLogin = false
let inFlight: Promise<SilentLoginResult> | null = null
let tokenStore: ReturnType<typeof createTaroTokenStore> | null = null

function store(): ReturnType<typeof createTaroTokenStore> {
  if (!tokenStore) tokenStore = createTaroTokenStore()
  return tokenStore
}

/** 所有登出路径（auth/settings/security）的唯一出口：设置后所有静默尝试被抑制，
 *  防止登出后被服务端直接签回。模块级标志随小程序生命周期跨 reLaunch 存活。 */
export function markLoggedOut(): void {
  suppressAutoLogin = true
}

/** 登录成功即自清（服务成功路径自清；页面手动登录成功也显式调用）。 */
export function clearLoginSuppression(): void {
  suppressAutoLogin = false
}

export function isLoginSuppressed(): boolean {
  return suppressAutoLogin
}

/** 单飞静默登录：并发调用共享同一次 wx.login → wechat/session 尝试。
 *  结果按 outcome 区分：logged-in 已建会话；need-phone 新客需手机号授权；
 *  failed 渠道/网络失败（error 附原文）；suppressed/unsupported/already 不动作。 */
export function attemptSilentWechatLogin(): Promise<SilentLoginResult> {
  if (process.env.TARO_ENV !== 'weapp') return Promise.resolve({ outcome: 'unsupported' })
  if (suppressAutoLogin) return Promise.resolve({ outcome: 'suppressed' })
  if (store().getAccessToken()) return Promise.resolve({ outcome: 'already' })
  if (inFlight) return inFlight
  inFlight = (async () => {
    try {
      const loginResult = await Taro.login()
      const tokens: AuthTokens = await wechatSession(loginResult.code, undefined, { skipRetry: true })
      store().saveTokens(tokens)
      useSessionStore().syncFromStorage()
      suppressAutoLogin = false
      return { outcome: 'logged-in' as const }
    } catch (cause) {
      if (cause instanceof V2ApiError && cause.code === 'AUTH_WECHAT_NEED_PHONE') {
        return { outcome: 'need-phone' as const, error: cause }
      }
      return { outcome: 'failed' as const, error: cause }
    } finally {
      inFlight = null
    }
  })()
  return inFlight
}

/** 测试复位钩子（与 resetToastDedupeForTest 同套路）：清抑制标志与单飞窗口。 */
export function resetSilentLoginForTest(): void {
  suppressAutoLogin = false
  inFlight = null
  tokenStore = null
}

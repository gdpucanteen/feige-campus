/** Auth API (AuthController - 8端点) */
import { request } from './core'

export interface LoginApiResponse {
  accessToken: string
  refreshToken: string
  userId: string
  nickname: string
  avatarUrl: string | null
  schoolId?: number
  locale?: 'zh-CN' | 'en-US' | 'zh-TW' | 'ja-JP' | null
}

export const authApi = {
  getPublicKey: () => request<string>({ url: '/v1/auth/public-key' }),
  wxLogin: (code: string, schoolAppId?: string, inviteCode?: string) =>
    request<LoginApiResponse>({ url: '/v1/auth/wx-login', method: 'POST', data: { code, schoolAppId, inviteCode } }),
  sendSmsCode: (encryptedPhone: string) =>
    request<void>({ url: '/v1/auth/sms/send', method: 'POST', data: { encryptedPhone } }),
  phoneLogin: (encryptedPhone: string, code: string, inviteCode?: string) =>
    request<LoginApiResponse>({ url: '/v1/auth/phone-login', method: 'POST', data: { encryptedPhone, code, inviteCode } }),
  // E1修复: 登出 — 服务端吊销当前 access token + 删除 refresh token（需携带有效 Bearer Token）
  logout: () => request<void>({ url: '/v1/auth/logout', method: 'POST' }),
  /** P2-7: 邀请排行榜（公开资料+邀请人数，倒序前 N） */
  inviteRank: (limit = 20) =>
    request<Array<{ userId: string; nickName?: string; headimgUrl?: string; isOfficial?: number; inviteCount: number }>>({ url: '/v1/invite/rank', params: { limit } }),
}

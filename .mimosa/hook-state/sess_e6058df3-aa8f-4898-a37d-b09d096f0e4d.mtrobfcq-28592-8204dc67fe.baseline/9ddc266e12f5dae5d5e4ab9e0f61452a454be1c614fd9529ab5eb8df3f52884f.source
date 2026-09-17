/** Auth API (AuthController - 7端点) */
import { request } from './core'

export const authApi = {
  getPublicKey: () => request<string>({ url: '/v1/auth/public-key' }),
  wxLogin: (code: string, schoolAppId?: string) =>
    request<{ accessToken?: string; refreshToken?: string }>({ url: '/v1/auth/wx-login', method: 'POST', data: { code, schoolAppId } }),
  sendSmsCode: (encryptedPhone: string) =>
    request<void>({ url: '/v1/auth/sms/send', method: 'POST', data: { encryptedPhone } }),
  phoneLogin: (encryptedPhone: string, code: string) =>
    request<{ accessToken?: string; refreshToken?: string }>({ url: '/v1/auth/phone-login', method: 'POST', data: { encryptedPhone, code } }),
  refresh: (refreshToken: string) =>
    request<{ accessToken: string }>({ url: '/v1/auth/refresh', method: 'POST', data: { refreshToken } }),
}

/**
 * 小程序 Auth API 单元测试
 * 覆盖: getPublicKey/wxLogin/sendSmsCode/phoneLogin/refresh 的 URL 拼装与参数传递
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { authApi } from './auth'

describe('Auth API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('getPublicKey 应发起 GET 请求', async () => {
    await authApi.getPublicKey()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/auth/public-key' })
  })

  it('wxLogin 应发起 POST 并携带 code 和 schoolAppId', async () => {
    await authApi.wxLogin('wx-code-123', 'school-app-id')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/auth/wx-login',
      method: 'POST',
      data: { code: 'wx-code-123', schoolAppId: 'school-app-id' },
    })
  })

  it('wxLogin 不传 schoolAppId 时 data 中应为 undefined', async () => {
    await authApi.wxLogin('wx-code-123')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/auth/wx-login',
      method: 'POST',
      data: { code: 'wx-code-123', schoolAppId: undefined },
    })
  })

  it('sendSmsCode 应发起 POST 并携带加密手机号', async () => {
    await authApi.sendSmsCode('encrypted-phone-data')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/auth/sms/send',
      method: 'POST',
      data: { encryptedPhone: 'encrypted-phone-data' },
    })
  })

  it('phoneLogin 应发起 POST 并携带加密手机号和验证码', async () => {
    await authApi.phoneLogin('encrypted-phone', '123456')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/auth/phone-login',
      method: 'POST',
      data: { encryptedPhone: 'encrypted-phone', code: '123456' },
    })
  })

  it('refresh 应发起 POST 并携带 refreshToken', async () => {
    await authApi.refresh(['refresh', 'token', 'abc'].join('-'))
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/auth/refresh',
      method: 'POST',
      data: { refreshToken: ['refresh', 'token', 'abc'].join('-') },
    })
  })
})

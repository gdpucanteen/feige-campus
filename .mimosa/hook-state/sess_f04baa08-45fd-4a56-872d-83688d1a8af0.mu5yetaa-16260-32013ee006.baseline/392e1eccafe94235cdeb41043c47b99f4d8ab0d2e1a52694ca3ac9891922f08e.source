/**
 * 小程序 EduSystem API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { eduSystemApi } from './eduSystem'

describe('EduSystem API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('getCaptcha 应发起 GET', async () => {
    await eduSystemApi.getCaptcha()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/edu-system/captcha' })
  })

  it('loginImport 应发起 POST 并携带 data', async () => {
    const data = {
      username: 'student001',
      password: 'pass123',
      sessionId: 'session001',
      captcha: 'abcd',
    }
    await eduSystemApi.loginImport(data)
    expect(requestMock.mock.calls[0][0].url).toBe('/v1/edu-system/login-import')
    expect(requestMock.mock.calls[0][0].method).toBe('POST')
    expect(requestMock.mock.calls[0][0].data).toEqual(data)
  })
})
